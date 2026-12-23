package com.kinetix.ai.editor.engine.ai

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import java.io.IOException
import java.util.concurrent.TimeUnit

data class UploadedGeminiFile(
    val fileName: String,
    val fileUri: String,
    val mimeType: String
)

class GeminiFileApiClient(private val context: Context) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(60, TimeUnit.SECONDS)
        .readTimeout(300, TimeUnit.SECONDS)
        .writeTimeout(300, TimeUnit.SECONDS)
        .build()

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Streams up to 2 GB video files directly from Android ContentResolver in 8 MB chunks
     * using Google's Resumable Upload Protocol (zero OutOfMemoryError).
     */
    suspend fun uploadVideoResumable(
        apiKey: String,
        videoUri: Uri,
        onProgress: (Float, String) -> Unit
    ): UploadedGeminiFile = withContext(Dispatchers.IO) {
        val (displayName, totalBytes, mimeType) = queryFileMeta(videoUri)
        if (totalBytes <= 0L) throw IOException("Unable to determine video size from URI.")

        onProgress(0.02f, "Starting resumable upload ($displayName)...")

        // Step 1: Initiate resumable upload session
        val initBody = """{"file":{"display_name":"${displayName.replace("\"", "")}"}}"""
            .toRequestBody("application/json; charset=utf-8".toMediaType())

        val initReq = Request.Builder()
            .url("https://generativelanguage.googleapis.com/upload/v1beta/files?key=$apiKey")
            .header("X-Goog-Upload-Protocol", "resumable")
            .header("X-Goog-Upload-Command", "start")
            .header("X-Goog-Upload-Header-Content-Length", totalBytes.toString())
            .header("X-Goog-Upload-Header-Content-Type", mimeType)
            .post(initBody)
            .build()

        val uploadUrl = client.newCall(initReq).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IOException("Gemini File API init failed (${resp.code}): ${resp.body?.string()}")
            }
            resp.header("X-Goog-Upload-URL")
                ?: throw IOException("Missing X-Goog-Upload-URL header from Gemini File API.")
        }

        // Step 2: Stream file in 8 MB chunks (required multiple of 256 KB by Google resumable API)
        val chunkSize = 8 * 1024 * 1024 // 8 MB
        var offset = 0L
        var finalJsonResponse = ""

        context.contentResolver.openInputStream(videoUri)?.use { input ->
            val buffer = ByteArray(chunkSize)
            while (offset < totalBytes) {
                val toRead = minOf(chunkSize.toLong(), totalBytes - offset).toInt()
                var bytesRead = 0
                while (bytesRead < toRead) {
                    val r = input.read(buffer, bytesRead, toRead - bytesRead)
                    if (r == -1) break
                    bytesRead += r
                }
                if (bytesRead <= 0) break

                val isLast = (offset + bytesRead) >= totalBytes
                val command = if (isLast) "upload, finalize" else "upload"
                val chunkCopy = buffer.copyOf(bytesRead)

                val chunkBody = object : RequestBody() {
                    override fun contentType() = mimeType.toMediaType()
                    override fun contentLength() = chunkCopy.size.toLong()
                    override fun writeTo(sink: BufferedSink) {
                        sink.write(chunkCopy)
                    }
                }

                val chunkReq = Request.Builder()
                    .url(uploadUrl)
                    .header("X-Goog-Upload-Offset", offset.toString())
                    .header("X-Goog-Upload-Command", command)
                    .post(chunkBody)
                    .build()

                client.newCall(chunkReq).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw IOException("Upload chunk failed at $offset (${resp.code}): ${resp.body?.string()}")
                    }
                    if (isLast) {
                        finalJsonResponse = resp.body?.string() ?: ""
                    }
                }

                offset += bytesRead
                val pct = (offset.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                onProgress(
                    pct * 0.75f,
                    "Uploading ${(offset / (1024 * 1024))} MB / ${(totalBytes / (1024 * 1024))} MB..."
                )
            }
        } ?: throw IOException("Cannot open input stream for video URI.")

        val root = json.parseToJsonElement(finalJsonResponse).jsonObject
        val fileObj = root["file"]?.jsonObject ?: root
        val fileName = fileObj["name"]?.jsonPrimitive?.content
            ?: throw IOException("Missing file.name in Gemini upload response.")
        val fileUri = fileObj["uri"]?.jsonPrimitive?.content
            ?: throw IOException("Missing file.uri in Gemini upload response.")

        // Step 3: Poll until Gemini finishes indexing the video (state == ACTIVE)
        onProgress(0.80f, "Gemini is indexing video frames & audio...")
        var active = false
        for (attempt in 1..120) {
            val statusReq = Request.Builder()
                .url("https://generativelanguage.googleapis.com/v1beta/$fileName?key=$apiKey")
                .get()
                .build()

            val state = client.newCall(statusReq).execute().use { resp ->
                if (!resp.isSuccessful) throw IOException("Poll failed (${resp.code})")
                val body = resp.body?.string() ?: "{}"
                json.parseToJsonElement(body).jsonObject["state"]?.jsonPrimitive?.content ?: "PROCESSING"
            }

            if (state == "ACTIVE") {
                active = true
                break
            } else if (state == "FAILED") {
                throw IOException("Gemini video processing failed on server.")
            }
            onProgress(0.80f + (attempt.coerceAtMost(18) * 0.01f), "Indexing video ($state)...")
            delay(3000)
        }
        if (!active) throw IOException("Timed out waiting for Gemini video indexing.")

        onProgress(1.0f, "Video ready in Gemini.")
        UploadedGeminiFile(fileName = fileName, fileUri = fileUri, mimeType = mimeType)
    }

    private fun queryFileMeta(uri: Uri): Triple<String, Long, String> {
        var name = "video.mp4"
        var size = -1L
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
            if (cursor.moveToFirst()) {
                if (nameIdx >= 0) name = cursor.getString(nameIdx) ?: name
                if (sizeIdx >= 0) size = cursor.getLong(sizeIdx)
            }
        }
        if (size <= 0L) {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                size = afd.length
            }
        }
        val mime = context.contentResolver.getType(uri) ?: "video/mp4"
        return Triple(name, size, mime)
    }
}
