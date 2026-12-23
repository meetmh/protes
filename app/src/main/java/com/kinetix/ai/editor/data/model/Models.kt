package com.kinetix.ai.editor.data.model

import androidx.room.Entity
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable

@Serializable
@Entity(tableName = "style_templates")
data class StyleTemplate(
    @PrimaryKey val id: String,
    val name: String,
    val sourceLabel: String = "AI Learned Template",
    val description: String = "",
    // BLACK_CUTOUT_WITH_WHITE_STROKE | ORIGINAL_WITH_DEPTH_TEXT_MASK | ORIGINAL_CLEAN
    val backgroundMode: String = "ORIGINAL_WITH_DEPTH_TEXT_MASK",
    val subjectStrokeWidthPx: Float = 0f,
    val subjectStrokeColorHex: String = "#FFFFFF",
    // BEHIND_SUBJECT_IMPACT_MIX | BEHIND_SUBJECT_TOP_SERIF | LOWER_THIRD_KINETIC
    val typographyPlacement: String = "BEHIND_SUBJECT_TOP_SERIF",
    // CONDENSED_BOLD_SANS | CONDENSED_EDITORIAL_SERIF | CLEAN_GEOMETRIC_SANS | ITALIC_SCRIPT
    val primaryFontStyle: String = "CONDENSED_EDITORIAL_SERIF",
    val secondaryFontStyle: String = "ITALIC_SCRIPT",
    val primaryTextColorHex: String = "#FFFFFF",
    val accentTextColorHex: String = "#E50914",
    val textUppercaseHero: Boolean = true,
    val hudTrackerEnabled: Boolean = false,
    val hudBoxColorHex: String = "#E50914",
    val hudLineColorHex: String = "#CCFFFFFF",
    val hudNodeCount: Int = 6,
    val colorGradeContrast: Float = 1.15f,
    val colorGradeSaturation: Float = 1.05f,
    val colorGradeWarmth: Float = 1.00f,
    val vignetteStrength: Float = 0.20f,
    // HARD_SNAP_ZOOM | CINEMATIC_PUNCH_FADE | SMOOTH_PUSH
    val transitionStyle: String = "HARD_SNAP_ZOOM",
    val zoomPunchScale: Float = 1.06f,
    // HIGH_IMPACT_TECH | CINEMATIC_SUB_PULSE | MINIMAL_WHOOSH
    val sfxRhythmProfile: String = "HIGH_IMPACT_TECH",
    // FILM_SCRATCH_MONO | CRIMSON_SERIF_ENDCARD | MINIMAL_FADE
    val outroStyle: String = "FILM_SCRATCH_MONO",
    val outroWatermark: String = "KINETIX AI",
    val isBuiltIn: Boolean = false,
    val createdAtEpochMs: Long = System.currentTimeMillis()
)

@Serializable
data class CaptionWord(
    val word: String,
    val startMs: Long,
    val endMs: Long,
    val isEmphasis: Boolean = false,
    // BEHIND_SUBJECT | FOREGROUND
    val depthLayer: String = "BEHIND_SUBJECT",
    // PRIMARY | ACCENT | SCRIPT
    val styleVariant: String = "PRIMARY"
)

@Serializable
data class SfxCue(
    val timeMs: Long,
    // WHOOSH | BASS_DROP | RISER | GLITCH_CLICK | SUB_HIT
    val type: String,
    val intensity: Float = 0.85f
)

@Serializable
data class ZoomKeyframe(
    val timeMs: Long,
    val scale: Float = 1.08f,
    val durationMs: Long = 350L
)

@Serializable
data class ViralClipPlan(
    val clipId: String,
    val title: String,
    // QUOTE | MOTIVATION | HIGHLIGHT | STORY
    val category: String,
    val startMs: Long,
    val endMs: Long,
    val viralScore: Int,
    val hookReason: String,
    val transcript: String,
    val heroKeyword: String = "",
    val captions: List<CaptionWord> = emptyList(),
    val sfxCues: List<SfxCue> = emptyList(),
    val zoomKeyframes: List<ZoomKeyframe> = emptyList(),
    val voiceoverPrompt: String = ""
)

@Serializable
data class PodcastAnalysisResponse(
    val podcastSummary: String = "",
    val clips: List<ViralClipPlan> = emptyList()
)

@Entity(tableName = "clip_projects")
data class ClipProjectEntity(
    @PrimaryKey val id: String,
    val sourceUri: String,
    val title: String,
    val category: String,
    val startMs: Long,
    val endMs: Long,
    val viralScore: Int,
    val templateId: String,
    val clipPlanJson: String,
    val exportedFilePath: String? = null,
    val exportStatus: String = "READY", // READY | EXPORTING | DONE | FAILED
    val createdAtEpochMs: Long = System.currentTimeMillis()
)

enum class ExportResolution(val label: String, val shortEdge: Int, val longEdge: Int, val bitrateBps: Int) {
    UHD_4K("4K UHD (2160p)", 2160, 3840, 35_000_000),
    FHD_1080P("Full HD (1080p)", 1080, 1920, 14_000_000)
}

enum class AspectMode(val label: String, val ratioWidth: Int, val ratioHeight: Int) {
    REELS_9_16("9:16 Reels", 9, 16),
    YOUTUBE_16_9("16:9 Wide", 16, 9),
    SQUARE_1_1("1:1 Square", 1, 1)
}
