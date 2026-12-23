package com.kinetix.ai.editor.engine.render

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * On-device ML Kit Person Segmenter for:
 *  - Video 1 style: Pure black background cutout + crisp white silhouette outline stroke
 *  - Video 2 style: Foreground person mask so giant editorial typography renders BEHIND the speaker
 */
class SubjectSegmentationProcessor {

    private val segmenter = Segmentation.getClient(
        SelfieSegmenterOptions.Builder()
            .setDetectorMode(SelfieSegmenterOptions.STREAM_MODE)
            .enableRawSizeMask()
            .build()
    )

    suspend fun extractForegroundMask(sourceBitmap: Bitmap): Bitmap? =
        suspendCancellableCoroutine { cont ->
            val image = InputImage.fromBitmap(sourceBitmap, 0)
            segmenter.process(image)
                .addOnSuccessListener { mask ->
                    val w = mask.width
                    val h = mask.height
                    val buf = mask.buffer
                    buf.rewind()
                    val pixels = IntArray(w * h)
                    for (i in 0 until w * h) {
                        val conf = buf.float
                        val alpha = if (conf > 0.52f) {
                            ((conf - 0.52f) / 0.48f * 255f).toInt().coerceIn(0, 255)
                        } else 0
                        pixels[i] = Color.argb(alpha, 255, 255, 255)
                    }
                    val rawMask = Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
                    val scaled = Bitmap.createScaledBitmap(rawMask, sourceBitmap.width, sourceBitmap.height, true)
                    if (scaled != rawMask) rawMask.recycle()
                    if (cont.isActive) cont.resume(scaled)
                }
                .addOnFailureListener {
                    if (cont.isActive) cont.resume(null)
                }
        }

    /**
     * Composites:
     *   Layer 1: Background (blackout OR raw footage)
     *   Layer 2: Behind-subject editorial typography
     *   Layer 3: Optional white silhouette cutout stroke around subject
     *   Layer 4: Foreground segmented speaker
     */
    fun compositeBehindSubject(
        sourceFrame: Bitmap,
        mask: Bitmap,
        blackoutBackground: Boolean,
        strokeWidthPx: Float,
        strokeColor: Int,
        drawBehindText: (Canvas) -> Unit
    ): Bitmap {
        val w = sourceFrame.width
        val h = sourceFrame.height
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)

        // Layer 1: Background
        if (blackoutBackground) {
            canvas.drawColor(Color.BLACK)
        } else {
            canvas.drawBitmap(sourceFrame, 0f, 0f, null)
        }

        // Layer 2: Giant behind-subject typography
        drawBehindText(canvas)

        // Layer 3: Crisp white paper-cutout contour stroke around foreground silhouette
        if (strokeWidthPx > 0.5f) {
            val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                colorFilter = android.graphics.PorterDuffColorFilter(strokeColor, PorterDuff.Mode.SRC_IN)
            }
            val r = strokeWidthPx
            val offsets = arrayOf(
                -r to 0f, r to 0f, 0f to -r, 0f to r,
                -r * 0.7f to -r * 0.7f, r * 0.7f to -r * 0.7f,
                -r * 0.7f to r * 0.7f, r * 0.7f to r * 0.7f
            )
            for ((dx, dy) in offsets) {
                canvas.drawBitmap(mask, dx, dy, strokePaint)
            }
        }

        // Layer 4: Masked foreground speaker on top of text
        val fgLayer = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val fgCanvas = Canvas(fgLayer)
        fgCanvas.drawBitmap(sourceFrame, 0f, 0f, null)
        val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        }
        fgCanvas.drawBitmap(mask, 0f, 0f, maskPaint)

        canvas.drawBitmap(fgLayer, 0f, 0f, null)
        fgLayer.recycle()
        return out
    }

    fun close() {
        segmenter.close()
    }
}
