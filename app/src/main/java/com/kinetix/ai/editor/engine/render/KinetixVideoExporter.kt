package com.kinetix.ai.editor.engine.render

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaCodecList
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.OptIn
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.Contrast
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.effect.RgbAdjustment
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import com.kinetix.ai.editor.data.model.AspectMode
import com.kinetix.ai.editor.data.model.CaptionWord
import com.kinetix.ai.editor.data.model.ExportResolution
import com.kinetix.ai.editor.data.model.SfxCue
import com.kinetix.ai.editor.data.model.StyleTemplate
import com.kinetix.ai.editor.engine.audio.GeminiAudioSfxEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class ExportRequest(
    val sourceUri: Uri,
    val startMs: Long,
    val endMs: Long,
    val template: StyleTemplate,
    val aspectMode: AspectMode,
    val resolution: ExportResolution,
    val captions: List<CaptionWord> = emptyList(),
    val heroKeyword: String = "",
    val manualCaptionText: String = "",
    val sfxCues: List<SfxCue> = emptyList(),
    val watermarkOverride: String? = null,
    val outputFileName: String
)

data class ExportOutput(
    val savedDisplayPath: String,
    val actualResolutionLabel: String,
    val usedFallback1080p: Boolean
)

class KinetixVideoExporter(private val context: Context) {

    private val sfxEngine = GeminiAudioSfxEngine(context)

    companion object {
        /**
         * Checks whether this Android device's hardware MediaCodec encoder supports 4K UHD (2160p).
         */
        fun isHardware4KSupported(): Boolean {
            return runCatching {
                val codecList = MediaCodecList(MediaCodecList.REGULAR_CODECS)
                codecList.codecInfos.any { info ->
                    info.isEncoder && info.supportedTypes.any { type ->
                        type.equals(MediaFormat.MIMETYPE_VIDEO_AVC, ignoreCase = true) ||
                            type.equals(MediaFormat.MIMETYPE_VIDEO_HEVC, ignoreCase = true)
                    } && runCatching {
                        val mime = if (info.supportedTypes.any { it.equals(MediaFormat.MIMETYPE_VIDEO_HEVC, true) }) {
                            MediaFormat.MIMETYPE_VIDEO_HEVC
                        } else MediaFormat.MIMETYPE_VIDEO_AVC
                        val caps = info.getCapabilitiesForType(mime).videoCapabilities
                        caps.isSizeSupported(3840, 2160) || caps.isSizeSupported(2160, 3840)
                    }.getOrDefault(false)
                }
            }.getOrDefault(false)
        }
    }

    @OptIn(UnstableApi::class)
    suspend fun exportVideo(
        request: ExportRequest,
        onProgress: (Float, String) -> Unit
    ): ExportOutput {
        val clipDurationMs = (request.endMs - request.startMs).coerceAtLeast(1000L)
        val supports4K = isHardware4KSupported()
        val effectiveRes = if (request.resolution == ExportResolution.UHD_4K && !supports4K) {
            ExportResolution.FHD_1080P
        } else request.resolution

        val (targetW, targetH) = when (request.aspectMode) {
            AspectMode.REELS_9_16 -> effectiveRes.shortEdge to effectiveRes.longEdge
            AspectMode.YOUTUBE_16_9 -> effectiveRes.longEdge to effectiveRes.shortEdge
            AspectMode.SQUARE_1_1 -> effectiveRes.shortEdge to effectiveRes.shortEdge
        }

        // Step 1: Synthesize SFX WAV track if cues exist
        var sfxFile: File? = null
        if (request.sfxCues.isNotEmpty()) {
            onProgress(0.05f, "Synthesizing AI sound effects...")
            val tmpSfx = File(context.cacheDir, "sfx_${System.currentTimeMillis()}.wav")
            sfxFile = sfxEngine.buildSfxTrackWav(clipDurationMs, request.sfxCues, tmpSfx)
        }

        val tempOutFile = File(context.cacheDir, "${request.outputFileName.removeSuffix(".mp4")}_${System.currentTimeMillis()}.mp4")
        if (tempOutFile.exists()) tempOutFile.delete()

        onProgress(0.10f, "Rendering ${effectiveRes.label} (${targetW}x${targetH})...")

        // Step 2: Build Media3 Transformer Effects (4K scaling + color grade + dynamic template overlay)
        val overlayW = (targetW / 2).coerceAtLeast(540)
        val overlayH = (targetH / 2).coerceAtLeast(960)

        val dynamicOverlay = object : BitmapOverlay() {
            private var lastBucket = -1L
            private var cachedBitmap: Bitmap? = null

            override fun getBitmap(presentationTimeUs: Long): Bitmap {
                val timeMs = presentationTimeUs / 1000L
                // 20 fps graphic refresh bucket keeps export ultra-smooth and fast
                val bucket = timeMs / 50L
                val existing = cachedBitmap
                if (existing != null && !existing.isRecycled && bucket == lastBucket) {
                    return existing
                }
                val bmp = TemplateOverlayRenderer.renderOverlayFrame(
                    width = overlayW,
                    height = overlayH,
                    timeMs = timeMs,
                    clipDurationMs = clipDurationMs,
                    template = request.template,
                    captions = request.captions,
                    heroKeyword = request.heroKeyword,
                    manualCaptionText = request.manualCaptionText,
                    watermarkOverride = request.watermarkOverride
                )
                lastBucket = bucket
                cachedBitmap = bmp
                return bmp
            }
        }

        val videoEffects = mutableListOf<Effect>()
        videoEffects += Presentation.createForWidthAndHeight(
            targetW,
            targetH,
            Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP
        )
        // Contrast enhancement from learned template
        val contrastDelta = (request.template.colorGradeContrast - 1.0f).coerceIn(-0.5f, 0.8f)
        if (kotlin.math.abs(contrastDelta) > 0.02f) {
            videoEffects += Contrast(contrastDelta)
        }
        // Subtle warmth color grade
        val warmth = request.template.colorGradeWarmth.coerceIn(0.85f, 1.25f)
        if (kotlin.math.abs(warmth - 1.0f) > 0.02f) {
            videoEffects += RgbAdjustment.Builder()
                .setRedScale(warmth)
                .setBlueScale((2f - warmth).coerceIn(0.75f, 1.25f))
                .build()
        }
        videoEffects += OverlayEffect(listOf(dynamicOverlay))

        val mediaItemBuilder = MediaItem.Builder().setUri(request.sourceUri)
        if (request.endMs > request.startMs) {
            mediaItemBuilder.setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(request.startMs)
                    .setEndPositionMs(request.endMs)
                    .build()
            )
        }

        val mainEdited = EditedMediaItem.Builder(mediaItemBuilder.build())
            .setEffects(Effects(emptyList(), videoEffects))
            .build()

        val sequences = mutableListOf(EditedMediaItemSequence.Builder(mainEdited).build())
        if (sfxFile != null && sfxFile.exists()) {
            val sfxEdited = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(sfxFile)))
                .setRemoveVideo(true)
                .build()
            sequences += EditedMediaItemSequence.Builder(sfxEdited).build()
        }

        val composition = Composition.Builder(sequences).build()

        // Step 3: Run Transformer on Main Looper
        withContext(Dispatchers.Main) {
            suspendCancellableCoroutine<Unit> { cont ->
                val encoderFactory = DefaultEncoderFactory.Builder(context)
                    .setRequestedVideoEncoderSettings(
                        VideoEncoderSettings.Builder()
                            .setBitrate(effectiveRes.bitrateBps)
                            .build()
                    )
                    .build()

                val transformer = Transformer.Builder(context)
                    .setVideoMimeType(
                        if (effectiveRes == ExportResolution.UHD_4K) MimeTypes.VIDEO_H265 else MimeTypes.VIDEO_H264
                    )
                    .setEncoderFactory(encoderFactory)
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                            if (cont.isActive) cont.resume(Unit)
                        }

                        override fun onError(
                            composition: Composition,
                            exportResult: ExportResult,
                            exportException: ExportException
                        ) {
                            if (cont.isActive) cont.resumeWithException(exportException)
                        }
                    })
                    .build()

                transformer.start(composition, tempOutFile.absolutePath)

                // Poll progress cleanly
                val progressHolder = ProgressHolder()
                val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
                val poller = object : Runnable {
                    override fun run() {
                        if (!cont.isActive) return
                        val state = transformer.getProgress(progressHolder)
                        if (state == Transformer.PROGRESS_STATE_AVAILABLE) {
                            val p = 0.12f + (progressHolder.progress / 100f) * 0.82f
                            onProgress(p, "Exporting ${effectiveRes.label}... ${progressHolder.progress}%")
                        }
                        mainHandler.postDelayed(this, 250L)
                    }
                }
                mainHandler.postDelayed(poller, 250L)

                cont.invokeOnCancellation {
                    mainHandler.removeCallbacks(poller)
                    transformer.cancel()
                }
            }
        }

        // Step 4: Save to Android Gallery (Movies/KinetixAI)
        onProgress(0.96f, "Saving to Movies/KinetixAI...")
        val savedPath = saveToMediaStore(tempOutFile, request.outputFileName)
        tempOutFile.delete()
        sfxFile?.delete()

        onProgress(1.0f, "Export complete!")
        return ExportOutput(
            savedDisplayPath = savedPath,
            actualResolutionLabel = effectiveRes.label,
            usedFallback1080p = (request.resolution == ExportResolution.UHD_4K && !supports4K)
        )
    }

    private suspend fun saveToMediaStore(sourceFile: File, displayName: String): String =
        withContext(Dispatchers.IO) {
            val safeName = if (displayName.endsWith(".mp4", true)) displayName else "$displayName.mp4"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, safeName)
                    put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                    put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/KinetixAI")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
                val uri = context.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                    ?: return@withContext sourceFile.absolutePath
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    FileInputStream(sourceFile).use { input -> input.copyTo(out) }
                }
                values.clear()
                values.put(MediaStore.Video.Media.IS_PENDING, 0)
                context.contentResolver.update(uri, values, null, null)
                "Movies/KinetixAI/$safeName"
            } else {
                val dir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES),
                    "KinetixAI"
                ).apply { mkdirs() }
                val dest = File(dir, safeName)
                sourceFile.copyTo(dest, overwrite = true)
                dest.absolutePath
            }
        }
}
