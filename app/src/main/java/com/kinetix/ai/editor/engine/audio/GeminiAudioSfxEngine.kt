package com.kinetix.ai.editor.engine.audio

import android.content.Context
import android.util.Base64
import com.kinetix.ai.editor.data.model.SfxCue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/**
 * Generates real PCM WAV sound effects on-device (offline-capable) AND
 * optionally synthesizes background voiceovers/vocal cues via Gemini TTS API.
 */
class GeminiAudioSfxEngine(private val context: Context) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .build()

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Synthesizes a complete clip-length stereo/mono 44.1kHz WAV SFX track
     * placing every AI-timed WHOOSH, BASS_DROP, RISER, GLITCH_CLICK, and SUB_HIT
     * at its exact millisecond timestamp.
     */
    suspend fun buildSfxTrackWav(
        clipDurationMs: Long,
        cues: List<SfxCue>,
        outputFile: File
    ): File = withContext(Dispatchers.IO) {
        val sampleRate = 44100
        val totalSamples = ((clipDurationMs.coerceAtLeast(1000L) / 1000.0) * sampleRate).toInt()
        val mix = FloatArray(totalSamples)

        for (cue in cues) {
            val startIdx = ((cue.timeMs / 1000.0) * sampleRate).toInt().coerceIn(0, totalSamples - 1)
            val gain = cue.intensity.coerceIn(0.2f, 1.0f) * 0.55f
            when (cue.type.uppercase()) {
                "BASS_DROP" -> renderBassDrop(mix, startIdx, sampleRate, gain)
                "RISER" -> renderRiser(mix, startIdx, sampleRate, gain)
                "GLITCH_CLICK" -> renderGlitchClick(mix, startIdx, sampleRate, gain)
                "SUB_HIT" -> renderSubHit(mix, startIdx, sampleRate, gain)
                else -> renderWhoosh(mix, startIdx, sampleRate, gain)
            }
        }

        writePcm16Wav(outputFile, mix, sampleRate)
        outputFile
    }

    /**
     * Calls Gemini 2.5 Flash TTS endpoint to generate natural cinematic voiceover audio
     * using the user's Gemini API key. Returns a playable WAV file or null if skipped.
     */
    suspend fun generateGeminiVoiceoverWav(
        apiKey: String,
        scriptText: String,
        voiceName: String = "Fenrir",
        outputFile: File
    ): File? = withContext(Dispatchers.IO) {
        if (apiKey.isBlank() || scriptText.isBlank()) return@withContext null

        val payload = buildJsonObject {
            put("contents", buildJsonArray {
                add(buildJsonObject {
                    put("parts", buildJsonArray {
                        add(buildJsonObject { put("text", scriptText) })
                    })
                })
            })
            put("generationConfig", buildJsonObject {
                put("responseModalities", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive("AUDIO")) })
                put("speechConfig", buildJsonObject {
                    put("voiceConfig", buildJsonObject {
                        put("prebuiltVoiceConfig", buildJsonObject {
                            put("voiceName", voiceName)
                        })
                    })
                })
            })
        }

        val req = Request.Builder()
            .url("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash-preview-tts:generateContent?key=$apiKey")
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        runCatching {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching null
                val body = resp.body?.string() ?: return@runCatching null
                val root = json.parseToJsonElement(body).jsonObject
                val b64 = root["candidates"]?.jsonArray?.firstOrNull()
                    ?.jsonObject?.get("content")?.jsonObject
                    ?.get("parts")?.jsonArray?.firstOrNull()
                    ?.jsonObject?.get("inlineData")?.jsonObject
                    ?.get("data")?.jsonPrimitive?.content ?: return@runCatching null

                val pcmBytes = Base64.decode(b64, Base64.DEFAULT)
                writeRawPcmBytesAsWav(outputFile, pcmBytes, sampleRate = 24000, channels = 1, bitsPerSample = 16)
                outputFile
            }
        }.getOrNull()
    }

    private fun renderBassDrop(mix: FloatArray, start: Int, sr: Int, gain: Float) {
        val len = (0.75 * sr).toInt()
        var phase = 0.0
        for (i in 0 until len) {
            val idx = start + i
            if (idx >= mix.size) break
            val t = i.toDouble() / len
            val freq = 115.0 * exp(-2.4 * t) + 34.0
            phase += 2.0 * PI * freq / sr
            val env = exp(-3.5 * t) * (1.0 - exp(-80.0 * t))
            mix[idx] += (sin(phase) * env * gain).toFloat()
        }
    }

    private fun renderSubHit(mix: FloatArray, start: Int, sr: Int, gain: Float) {
        val len = (0.35 * sr).toInt()
        var phase = 0.0
        for (i in 0 until len) {
            val idx = start + i
            if (idx >= mix.size) break
            val t = i.toDouble() / len
            val freq = 85.0 * exp(-4.0 * t) + 42.0
            phase += 2.0 * PI * freq / sr
            val env = exp(-6.0 * t)
            mix[idx] += (sin(phase) * env * gain).toFloat()
        }
    }

    private fun renderWhoosh(mix: FloatArray, start: Int, sr: Int, gain: Float) {
        val len = (0.45 * sr).toInt()
        var lp = 0.0
        for (i in 0 until len) {
            val idx = start + i
            if (idx >= mix.size) break
            val t = i.toDouble() / len
            val env = sin(PI * t)
            val cutoff = 0.04 + 0.35 * env
            val noise = Random.nextDouble(-1.0, 1.0)
            lp += cutoff * (noise - lp)
            mix[idx] += (lp * env * gain * 1.3).toFloat()
        }
    }

    private fun renderRiser(mix: FloatArray, start: Int, sr: Int, gain: Float) {
        val len = (1.1 * sr).toInt()
        var phase = 0.0
        for (i in 0 until len) {
            val idx = start + i
            if (idx >= mix.size) break
            val t = i.toDouble() / len
            val freq = 140.0 + 780.0 * (t * t)
            phase += 2.0 * PI * freq / sr
            val env = (t * t) * (1.0 - (if (t > 0.94) (t - 0.94) / 0.06 else 0.0))
            mix[idx] += (sin(phase) * env * gain * 0.65).toFloat()
        }
    }

    private fun renderGlitchClick(mix: FloatArray, start: Int, sr: Int, gain: Float) {
        val len = (0.06 * sr).toInt()
        for (i in 0 until len) {
            val idx = start + i
            if (idx >= mix.size) break
            val t = i.toDouble() / len
            val env = exp(-14.0 * t)
            val tone = sin(2.0 * PI * 2400.0 * i / sr) * 0.5 + Random.nextDouble(-0.5, 0.5)
            mix[idx] += (tone * env * gain * 0.7).toFloat()
        }
    }

    private fun writePcm16Wav(file: File, samples: FloatArray, sampleRate: Int) {
        val pcm = ByteArray(samples.size * 2)
        val bb = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN)
        for (s in samples) {
            val clamped = s.coerceIn(-0.98f, 0.98f)
            bb.putShort((clamped * 32767f).toInt().toShort())
        }
        writeRawPcmBytesAsWav(file, pcm, sampleRate, channels = 1, bitsPerSample = 16)
    }

    private fun writeRawPcmBytesAsWav(
        file: File,
        pcmBytes: ByteArray,
        sampleRate: Int,
        channels: Int,
        bitsPerSample: Int
    ) {
        val byteRate = sampleRate * channels * bitsPerSample / 8
        val dataSize = pcmBytes.size
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray())
            putInt(36 + dataSize)
            put("WAVE".toByteArray())
            put("fmt ".toByteArray())
            putInt(16)
            putShort(1) // PCM
            putShort(channels.toShort())
            putInt(sampleRate)
            putInt(byteRate)
            putShort((channels * bitsPerSample / 8).toShort())
            putShort(bitsPerSample.toShort())
            put("data".toByteArray())
            putInt(dataSize)
        }.array()

        FileOutputStream(file).use { out ->
            out.write(header)
            out.write(pcmBytes)
        }
    }
}
