package com.kinetix.ai.editor.engine.render

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import com.kinetix.ai.editor.data.model.CaptionWord
import com.kinetix.ai.editor.data.model.StyleTemplate
import kotlin.math.cos
import kotlin.math.sin

/**
 * Renders the visual style of any StyleTemplate (including the two learned reference templates:
 *  - Video 1: Cutout HUD Editorial (@THE.FIGURED.OUT)
 *  - Video 2: Depth Serif Behind-Subject (@PARITOSPHERE_)
 * onto a transparent overlay Bitmap for real-time Media3 Transformer export or live Compose preview.
 */
object TemplateOverlayRenderer {

    fun renderOverlayFrame(
        width: Int,
        height: Int,
        timeMs: Long,
        clipDurationMs: Long,
        template: StyleTemplate,
        captions: List<CaptionWord>,
        heroKeyword: String,
        manualCaptionText: String = "",
        watermarkOverride: String? = null
    ): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        drawOverlayToCanvas(
            canvas = canvas,
            width = width,
            height = height,
            timeMs = timeMs,
            clipDurationMs = clipDurationMs,
            template = template,
            captions = captions,
            heroKeyword = heroKeyword,
            manualCaptionText = manualCaptionText,
            watermarkOverride = watermarkOverride
        )
        return bmp
    }

    fun drawOverlayToCanvas(
        canvas: Canvas,
        width: Int,
        height: Int,
        timeMs: Long,
        clipDurationMs: Long,
        template: StyleTemplate,
        captions: List<CaptionWord>,
        heroKeyword: String,
        manualCaptionText: String = "",
        watermarkOverride: String? = null
    ) {
        val primaryColor = safeParseColor(template.primaryTextColorHex, Color.WHITE)
        val accentColor = safeParseColor(template.accentTextColorHex, Color.parseColor("#E50914"))
        val watermark = watermarkOverride?.takeIf { it.isNotBlank() } ?: template.outroWatermark

        // Outro end-card in final 1.6 seconds
        val outroStartMs = (clipDurationMs - 1600L).coerceAtLeast(clipDurationMs * 3 / 4)
        if (clipDurationMs > 2500L && timeMs >= outroStartMs) {
            val outroProgress = ((timeMs - outroStartMs).toFloat() / 1600f).coerceIn(0f, 1f)
            drawOutroCard(canvas, width, height, template, watermark, accentColor, outroProgress)
            return
        }

        // 1. Computer-vision Motion-Tracker HUD (Learned from Video 1)
        if (template.hudTrackerEnabled && template.hudNodeCount > 0) {
            drawMotionTrackerHud(canvas, width, height, timeMs, template)
        }

        // 2. Active Captions / Typography
        val activeWords = if (captions.isNotEmpty()) {
            captions.filter { timeMs in (it.startMs - 120L)..(it.endMs + 450L) }
                .ifEmpty {
                    // Show latest spoken phrase window
                    captions.filter { it.startMs <= timeMs }.takeLast(4)
                }
        } else if (manualCaptionText.isNotBlank()) {
            buildSyntheticWords(manualCaptionText, clipDurationMs, timeMs)
        } else {
            emptyList()
        }

        when (template.typographyPlacement) {
            "BEHIND_SUBJECT_IMPACT_MIX" -> {
                drawFiguredOutTypography(
                    canvas, width, height, timeMs, heroKeyword, activeWords, primaryColor, accentColor
                )
            }
            "BEHIND_SUBJECT_TOP_SERIF" -> {
                drawParitoshEditorialSerif(
                    canvas, width, height, activeWords, heroKeyword, primaryColor, accentColor
                )
            }
            else -> {
                drawLowerThirdKinetic(canvas, width, height, activeWords, primaryColor, accentColor)
            }
        }

        // Subtle creator watermark
        if (watermark.isNotBlank()) {
            val wmPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(175, 255, 255, 255)
                textSize = width * 0.026f
                typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
                letterSpacing = 0.08f
                textAlign = Paint.Align.RIGHT
            }
            canvas.drawText(watermark, width * 0.94f, height * 0.48f, wmPaint)
        }
    }

    /**
     * Video 1 Style: Animated red/white tracking boxes + dotted vector lines + live (x,y) coordinates.
     */
    private fun drawMotionTrackerHud(
        canvas: Canvas,
        width: Int,
        height: Int,
        timeMs: Long,
        template: StyleTemplate
    ) {
        val t = timeMs / 1000.0
        val boxColor = safeParseColor(template.hudBoxColorHex, Color.parseColor("#E50914"))
        val lineColor = safeParseColor(template.hudLineColorHex, Color.argb(180, 255, 255, 255))

        val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = boxColor
            style = Paint.Style.STROKE
            strokeWidth = (width * 0.0022f).coerceAtLeast(2f)
        }
        val dashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = lineColor
            style = Paint.Style.STROKE
            strokeWidth = (width * 0.0016f).coerceAtLeast(1.5f)
            pathEffect = DashPathEffect(floatArrayOf(10f, 8f), (timeMs / 25f) % 18f)
        }
        val coordPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(225, 245, 245, 245)
            textSize = (width * 0.017f).coerceAtLeast(16f)
            typeface = Typeface.MONOSPACE
        }
        val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }

        val count = template.hudNodeCount.coerceIn(3, 8)
        val nodes = ArrayList<Pair<Float, Float>>(count)
        for (i in 0 until count) {
            val baseX = width * (0.14f + 0.72f * ((i * 37 % 10) / 10f))
            val baseY = height * (0.20f + 0.56f * ((i * 53 % 10) / 10f))
            val nx = (baseX + sin(t * (1.1 + i * 0.25) + i) * width * 0.045f).toFloat()
            val ny = (baseY + cos(t * (0.9 + i * 0.21) + i * 1.4) * height * 0.035f).toFloat()
            nodes.add(nx to ny)
        }

        // Connecting dotted vector web
        for (i in 0 until nodes.size - 1) {
            val (x1, y1) = nodes[i]
            val (x2, y2) = nodes[i + 1]
            canvas.drawLine(x1, y1, x2, y2, dashPaint)
        }
        if (nodes.size >= 3) {
            canvas.drawLine(nodes.first().first, nodes.first().second, nodes.last().first, nodes.last().second, dashPaint)
        }

        // Tracking rectangles + live x/y coordinate readouts
        for ((idx, pt) in nodes.withIndex()) {
            val (nx, ny) = pt
            val bw = width * (if (idx % 2 == 0) 0.085f else 0.055f)
            val bh = bw * 0.72f
            canvas.drawRect(RectF(nx - bw / 2, ny - bh / 2, nx + bw / 2, ny + bh / 2), boxPaint)
            canvas.drawCircle(nx, ny, 3.5f, dotPaint)
            val label = "x: ${nx.toInt()}  y: ${ny.toInt()}"
            canvas.drawText(label, nx - bw / 2, ny - bh / 2 - 8f, coordPaint)
        }
    }

    /**
     * Video 1 Style: Massive crimson condensed hero headline + crisp white sans/script kinetic words.
     */
    private fun drawFiguredOutTypography(
        canvas: Canvas,
        width: Int,
        height: Int,
        timeMs: Long,
        heroKeyword: String,
        activeWords: List<CaptionWord>,
        primaryColor: Int,
        accentColor: Int
    ) {
        val hero = heroKeyword.ifBlank {
            activeWords.firstOrNull { it.isEmphasis }?.word ?: ""
        }.uppercase()

        if (hero.isNotBlank()) {
            val heroPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = accentColor
                typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
                textAlign = Paint.Align.CENTER
                textSize = width * 0.23f
                textScaleX = 0.78f
            }
            // Fit hero word across 92% width
            val measured = heroPaint.measureText(hero)
            if (measured > width * 0.92f) {
                heroPaint.textSize *= (width * 0.92f / measured)
            }
            canvas.drawText(hero, width / 2f, height * 0.44f, heroPaint)
        }

        if (activeWords.isNotEmpty()) {
            val lineText = activeWords.joinToString(" ") { it.word }
            val hasEmphasis = activeWords.any { it.isEmphasis }
            val popScale = 1.0f + (0.04f * sin((timeMs % 350L) / 350.0 * Math.PI)).toFloat()

            val fgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = primaryColor
                typeface = if (hasEmphasis) {
                    Typeface.create("sans-serif", Typeface.BOLD)
                } else {
                    Typeface.create("sans-serif-medium", Typeface.NORMAL)
                }
                textAlign = Paint.Align.CENTER
                textSize = width * (if (hasEmphasis) 0.095f else 0.068f) * popScale
                setShadowLayer(12f, 0f, 4f, Color.argb(200, 0, 0, 0))
            }
            val measured = fgPaint.measureText(lineText)
            if (measured > width * 0.90f) {
                fgPaint.textSize *= (width * 0.90f / measured)
            }
            canvas.drawText(lineText, width / 2f, height * 0.76f, fgPaint)
        }
    }

    /**
     * Video 2 Style (@PARITOSPHERE_): Giant condensed high-contrast editorial serif at top,
     * alternating crisp white and vivid crimson lines.
     */
    private fun drawParitoshEditorialSerif(
        canvas: Canvas,
        width: Int,
        height: Int,
        activeWords: List<CaptionWord>,
        heroKeyword: String,
        primaryColor: Int,
        accentColor: Int
    ) {
        val text = if (activeWords.isNotEmpty()) {
            activeWords.joinToString(" ") { it.word }.uppercase()
        } else {
            heroKeyword.uppercase()
        }
        if (text.isBlank()) return

        val words = text.split(" ").filter { it.isNotBlank() }
        val mid = (words.size + 1) / 2
        val line1 = words.take(mid).joinToString(" ")
        val line2 = words.drop(mid).joinToString(" ")

        val serifTypeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)

        fun drawFittedLine(line: String, y: Float, colorInt: Int) {
            if (line.isBlank()) return
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = colorInt
                typeface = serifTypeface
                textAlign = Paint.Align.CENTER
                textSize = width * 0.145f
                textScaleX = 0.68f // Tall condensed Didone/Bodoni editorial look
                setShadowLayer(8f, 0f, 3f, Color.argb(160, 0, 0, 0))
            }
            val measured = paint.measureText(line)
            if (measured > width * 0.94f) {
                paint.textSize *= (width * 0.94f / measured)
            }
            canvas.drawText(line, width / 2f, y, paint)
        }

        drawFittedLine(line1, height * 0.16f, primaryColor)
        if (line2.isNotBlank()) {
            drawFittedLine(line2, height * 0.27f, accentColor)
        }
    }

    private fun drawLowerThirdKinetic(
        canvas: Canvas,
        width: Int,
        height: Int,
        activeWords: List<CaptionWord>,
        primaryColor: Int,
        accentColor: Int
    ) {
        if (activeWords.isEmpty()) return
        val phrase = activeWords.joinToString(" ") { it.word }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (activeWords.any { it.isEmphasis }) accentColor else primaryColor
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            textAlign = Paint.Align.CENTER
            textSize = width * 0.072f
            setShadowLayer(14f, 0f, 4f, Color.BLACK)
        }
        val measured = paint.measureText(phrase)
        if (measured > width * 0.88f) paint.textSize *= (width * 0.88f / measured)
        canvas.drawText(phrase, width / 2f, height * 0.82f, paint)
    }

    private fun drawOutroCard(
        canvas: Canvas,
        width: Int,
        height: Int,
        template: StyleTemplate,
        watermark: String,
        accentColor: Int,
        progress: Float
    ) {
        val alpha = ((if (progress < 0.75f) 1f else (1f - (progress - 0.75f) / 0.25f)) * 255f)
            .toInt().coerceIn(0, 255)
        canvas.drawColor(Color.argb(alpha, 0, 0, 0))

        if (template.outroStyle == "FILM_SCRATCH_MONO") {
            // 35mm vintage film dust & horizontal scratch lines
            val scratchPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb((alpha * 0.45f).toInt(), 255, 255, 255)
                strokeWidth = 2f
            }
            canvas.drawLine(0f, height * 0.14f, width.toFloat(), height * 0.16f, scratchPaint)
            canvas.drawLine(width * 0.22f, 0f, width * 0.19f, height.toFloat(), scratchPaint)
            val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(alpha, 255, 255, 255)
                typeface = Typeface.MONOSPACE
                letterSpacing = 0.35f
                textSize = width * 0.042f
                textAlign = Paint.Align.CENTER
            }
            canvas.drawText(watermark.removePrefix("@").uppercase(), width / 2f, height * 0.50f, titlePaint)
        } else {
            // Video 2 Crimson Condensed Serif Endcard
            val serifPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(alpha, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))
                typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
                textScaleX = 0.68f
                textSize = width * 0.13f
                textAlign = Paint.Align.CENTER
            }
            val label = watermark.removePrefix("@").uppercase()
            val measured = serifPaint.measureText(label)
            if (measured > width * 0.88f) serifPaint.textSize *= (width * 0.88f / measured)
            canvas.drawText(label, width / 2f, height * 0.52f, serifPaint)
        }
    }

    private fun buildSyntheticWords(text: String, durationMs: Long, currentMs: Long): List<CaptionWord> {
        val tokens = text.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        if (tokens.isEmpty()) return emptyList()
        val windowSize = 4
        val chunks = tokens.chunked(windowSize)
        val chunkDur = (durationMs.coerceAtLeast(1000L) / chunks.size).coerceAtLeast(800L)
        val idx = (currentMs / chunkDur).toInt().coerceIn(0, chunks.lastIndex)
        return chunks[idx].mapIndexed { i, w ->
            CaptionWord(
                word = w,
                startMs = idx * chunkDur,
                endMs = (idx + 1) * chunkDur,
                isEmphasis = (i == chunks[idx].lastIndex)
            )
        }
    }

    private fun safeParseColor(hex: String, fallback: Int): Int =
        runCatching { Color.parseColor(hex) }.getOrDefault(fallback)
}
