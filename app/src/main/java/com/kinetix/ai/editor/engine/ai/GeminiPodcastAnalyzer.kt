package com.kinetix.ai.editor.engine.ai

import com.kinetix.ai.editor.data.model.PodcastAnalysisResponse
import com.kinetix.ai.editor.data.model.StyleTemplate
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
import java.io.IOException
import java.util.concurrent.TimeUnit

class GeminiPodcastAnalyzer {

    private val client = OkHttpClient.Builder()
        .connectTimeout(60, TimeUnit.SECONDS)
        .readTimeout(300, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .build()

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    suspend fun analyzePodcastForViralClips(
        apiKey: String,
        modelName: String,
        uploadedFile: UploadedGeminiFile,
        targetCategories: Set<String>,
        activeTemplate: StyleTemplate,
        maxClips: Int = 12
    ): PodcastAnalysisResponse = withContext(Dispatchers.IO) {
        val categoriesStr = targetCategories.joinToString(", ")

        val systemPrompt = """
            You are an elite viral Instagram Reels / YouTube Shorts editor and retention strategist.
            Deeply analyze the ENTIRE uploaded podcast video from start to finish (every minute, audio tone, pauses, emotional peaks, quotes, debates, and audience-hook moments).
            
            Find EVERY high-retention clip matching these categories: [$categoriesStr].
            Return up to $maxClips standalone clips (each 15 to 60 seconds long) that start with an instant hook and end on a punchline or resolution.
            
            Active visual editing template: "${activeTemplate.name}"
            - Background Mode: ${activeTemplate.backgroundMode}
            - Typography Placement: ${activeTemplate.typographyPlacement}
            - SFX Rhythm: ${activeTemplate.sfxRhythmProfile}
            
            For EACH clip, generate:
            1. Exact startMs and endMs (in milliseconds relative to the full podcast).
            2. viralScore (1-100), category (QUOTE | MOTIVATION | HIGHLIGHT | STORY), title, hookReason, transcript, and a single punchy 1-word heroKeyword (like "ACHIEVE" or "SACRIFICES") to place behind the subject.
            3. Word-level timed captions (startMs & endMs relative to the clip start at 0ms!). Mark high-impact words with isEmphasis=true, depthLayer="BEHIND_SUBJECT" for giant hero/editorial lines and "FOREGROUND" for punch-words, and styleVariant ("PRIMARY", "ACCENT", or "SCRIPT").
            4. Exact sfxCues (timeMs relative to clip start 0ms, type: WHOOSH | BASS_DROP | RISER | GLITCH_CLICK | SUB_HIT, intensity 0.5-1.0) synced to emotional beats and cuts.
            5. Exact zoomKeyframes (timeMs relative to clip start 0ms, scale 1.05-1.15, durationMs 250-500).
            6. A short 1-sentence voiceoverPrompt (optional subtle intro/transition whisper or empty string if speaker audio should stay pure).
            
            Respond ONLY with valid JSON matching this exact schema:
            {
              "podcastSummary": "string",
              "clips": [
                {
                  "clipId": "clip_01",
                  "title": "string",
                  "category": "QUOTE",
                  "startMs": 12000,
                  "endMs": 42000,
                  "viralScore": 95,
                  "hookReason": "string",
                  "transcript": "string",
                  "heroKeyword": "ACHIEVE",
                  "captions": [
                    {"word": "If", "startMs": 0, "endMs": 220, "isEmphasis": false, "depthLayer": "FOREGROUND", "styleVariant": "PRIMARY"}
                  ],
                  "sfxCues": [
                    {"timeMs": 1200, "type": "BASS_DROP", "intensity": 0.9}
                  ],
                  "zoomKeyframes": [
                    {"timeMs": 1200, "scale": 1.08, "durationMs": 350}
                  ],
                  "voiceoverPrompt": ""
                }
              ]
            }
        """.trimIndent()

        val payload = buildJsonObject {
            put("contents", buildJsonArray {
                add(buildJsonObject {
                    put("role", "user")
                    put("parts", buildJsonArray {
                        add(buildJsonObject {
                            put("file_data", buildJsonObject {
                                put("mime_type", uploadedFile.mimeType)
                                put("file_uri", uploadedFile.fileUri)
                            })
                        })
                        add(buildJsonObject {
                            put("text", systemPrompt)
                        })
                    })
                })
            })
            put("generationConfig", buildJsonObject {
                put("temperature", 0.35)
                put("responseMimeType", "application/json")
            })
        }

        val req = Request.Builder()
            .url("https://generativelanguage.googleapis.com/v1beta/models/$modelName:generateContent?key=$apiKey")
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        client.newCall(req).execute().use { resp ->
            val rawBody = resp.body?.string() ?: ""
            if (!resp.isSuccessful) {
                throw IOException("Gemini podcast analysis failed (${resp.code}): $rawBody")
            }
            val root = json.parseToJsonElement(rawBody).jsonObject
            val text = root["candidates"]?.jsonArray?.firstOrNull()
                ?.jsonObject?.get("content")?.jsonObject
                ?.get("parts")?.jsonArray?.firstOrNull()
                ?.jsonObject?.get("text")?.jsonPrimitive?.content
                ?: throw IOException("Empty response from Gemini.")

            val cleaned = text.trim()
                .removePrefix("```json")
                .removePrefix("```")
                .removeSuffix("```")
                .trim()

            json.decodeFromString<PodcastAnalysisResponse>(cleaned)
        }
    }
}
