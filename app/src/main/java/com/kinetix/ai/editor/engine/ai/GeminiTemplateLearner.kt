package com.kinetix.ai.editor.engine.ai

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
import java.util.UUID
import java.util.concurrent.TimeUnit

class GeminiTemplateLearner {

    private val client = OkHttpClient.Builder()
        .connectTimeout(60, TimeUnit.SECONDS)
        .readTimeout(240, TimeUnit.SECONDS)
        .build()

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    /**
     * Analyzes ANY reference video and reverse-engineers its complete editing style
     * into a reusable offline StyleTemplate stored in Room DB.
     */
    suspend fun learnTemplateFromReferenceVideo(
        apiKey: String,
        modelName: String,
        uploadedFile: UploadedGeminiFile,
        customName: String? = null
    ): StyleTemplate = withContext(Dispatchers.IO) {
        val prompt = """
            You are a master video-editing reverse-engineer.
            Deeply inspect this reference video's visual and audio editing style frame by frame:
            - Does it cut out the speaker onto a pure black background with a white sticker/contour outline? (BLACK_CUTOUT_WITH_WHITE_STROKE)
            - Or does it keep the original footage and composite giant typography BEHIND the speaker using depth/person masking? (ORIGINAL_WITH_DEPTH_TEXT_MASK)
            - Or is it clean unmasked footage with foreground captions? (ORIGINAL_CLEAN)
            - What font styles are used? (CONDENSED_BOLD_SANS, CONDENSED_EDITORIAL_SERIF, CLEAN_GEOMETRIC_SANS, ITALIC_SCRIPT)
            - What are the exact hex colors for primary text and accent emphasis text?
            - Does it use computer-vision motion-tracker HUD bounding boxes, (x,y) coordinates, and dotted vector lines?
            - What are the color grade contrast (0.8-1.5), saturation (0.0-1.5), warmth (0.8-1.2), and vignette (0.0-0.6)?
            - What transition style (HARD_SNAP_ZOOM | CINEMATIC_PUNCH_FADE | SMOOTH_PUSH), zoom punch scale (1.0-1.15), SFX rhythm (HIGH_IMPACT_TECH | CINEMATIC_SUB_PULSE | MINIMAL_WHOOSH), and outro style (FILM_SCRATCH_MONO | CRIMSON_SERIF_ENDCARD | MINIMAL_FADE) are used?
            
            Respond ONLY with valid JSON matching this exact schema:
            {
              "id": "tpl_learned_auto",
              "name": "Creative 2-4 word template name",
              "sourceLabel": "AI Learned from Reference Video",
              "description": "Concise 1-2 sentence technical breakdown of this editing style",
              "backgroundMode": "BLACK_CUTOUT_WITH_WHITE_STROKE",
              "subjectStrokeWidthPx": 5.0,
              "subjectStrokeColorHex": "#FFFFFF",
              "typographyPlacement": "BEHIND_SUBJECT_IMPACT_MIX",
              "primaryFontStyle": "CONDENSED_BOLD_SANS",
              "secondaryFontStyle": "ITALIC_SCRIPT",
              "primaryTextColorHex": "#FFFFFF",
              "accentTextColorHex": "#E50914",
              "textUppercaseHero": true,
              "hudTrackerEnabled": true,
              "hudBoxColorHex": "#E50914",
              "hudLineColorHex": "#CCFFFFFF",
              "hudNodeCount": 6,
              "colorGradeContrast": 1.15,
              "colorGradeSaturation": 1.05,
              "colorGradeWarmth": 1.0,
              "vignetteStrength": 0.2,
              "transitionStyle": "HARD_SNAP_ZOOM",
              "zoomPunchScale": 1.08,
              "sfxRhythmProfile": "HIGH_IMPACT_TECH",
              "outroStyle": "FILM_SCRATCH_MONO",
              "outroWatermark": "@CREATOR",
              "isBuiltIn": false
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
                            put("text", prompt)
                        })
                    })
                })
            })
            put("generationConfig", buildJsonObject {
                put("temperature", 0.2)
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
                throw IOException("Template learning failed (${resp.code}): $rawBody")
            }
            val root = json.parseToJsonElement(rawBody).jsonObject
            val text = root["candidates"]?.jsonArray?.firstOrNull()
                ?.jsonObject?.get("content")?.jsonObject
                ?.get("parts")?.jsonArray?.firstOrNull()
                ?.jsonObject?.get("text")?.jsonPrimitive?.content
                ?: throw IOException("Empty template response from Gemini.")

            val cleaned = text.trim()
                .removePrefix("```json")
                .removePrefix("```")
                .removeSuffix("```")
                .trim()

            val parsed = json.decodeFromString<StyleTemplate>(cleaned)
            parsed.copy(
                id = "tpl_${UUID.randomUUID().toString().take(8)}",
                name = customName?.takeIf { it.isNotBlank() } ?: parsed.name,
                isBuiltIn = false,
                createdAtEpochMs = System.currentTimeMillis()
            )
        }
    }
}
