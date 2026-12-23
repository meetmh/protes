package com.kinetix.ai.editor.engine.worker

import android.content.Context
import android.net.Uri
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.kinetix.ai.editor.KinetixApp
import com.kinetix.ai.editor.data.model.AspectMode
import com.kinetix.ai.editor.data.model.ExportResolution
import com.kinetix.ai.editor.data.model.ViralClipPlan
import com.kinetix.ai.editor.engine.render.ExportRequest
import com.kinetix.ai.editor.engine.render.KinetixVideoExporter
import kotlinx.serialization.json.Json

class BatchExportWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun doWork(): Result {
        val clipId = inputData.getString(KEY_CLIP_ID) ?: return Result.failure()
        val sourceUriStr = inputData.getString(KEY_SOURCE_URI) ?: return Result.failure()
        val templateId = inputData.getString(KEY_TEMPLATE_ID) ?: return Result.failure()
        val clipPlanJson = inputData.getString(KEY_CLIP_PLAN_JSON) ?: return Result.failure()
        val resolutionName = inputData.getString(KEY_RESOLUTION) ?: ExportResolution.UHD_4K.name

        val app = applicationContext as KinetixApp
        val db = app.database
        val template = db.templateDao().getById(templateId) ?: return Result.failure()
        val plan = json.decodeFromString<ViralClipPlan>(clipPlanJson)
        val resolution = ExportResolution.entries.firstOrNull { it.name == resolutionName }
            ?: ExportResolution.UHD_4K

        db.clipProjectDao().updateExportStatus(clipId, "EXPORTING", null)
        val exporter = KinetixVideoExporter(applicationContext)

        return try {
            val out = exporter.exportVideo(
                ExportRequest(
                    sourceUri = Uri.parse(sourceUriStr),
                    startMs = plan.startMs,
                    endMs = plan.endMs,
                    template = template,
                    aspectMode = AspectMode.REELS_9_16,
                    resolution = resolution,
                    captions = plan.captions,
                    heroKeyword = plan.heroKeyword,
                    sfxCues = plan.sfxCues,
                    watermarkOverride = app.securePrefs.creatorWatermark,
                    outputFileName = "Kinetix_${plan.category}_${plan.clipId}.mp4"
                )
            ) { pct, msg ->
                setProgressAsync(workDataOf("progress" to pct, "status" to msg))
            }

            db.clipProjectDao().updateExportStatus(clipId, "DONE", out.savedDisplayPath)
            Result.success(workDataOf("savedPath" to out.savedDisplayPath))
        } catch (e: Exception) {
            db.clipProjectDao().updateExportStatus(clipId, "FAILED", e.message)
            Result.failure(workDataOf("error" to (e.message ?: "Export failed")))
        }
    }

    companion object {
        const val KEY_CLIP_ID = "clip_id"
        const val KEY_SOURCE_URI = "source_uri"
        const val KEY_TEMPLATE_ID = "template_id"
        const val KEY_CLIP_PLAN_JSON = "clip_plan_json"
        const val KEY_RESOLUTION = "resolution"
    }
}
