package app.larmu.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import app.larmu.ui.contract.LarmuTokens
import kotlin.math.min
import kotlin.math.roundToInt

/** Sky stage (design/final 하늘 단계): the four stops, glow and stars of [token], tied to its own [theme]. */
enum class SkyStage(val token: LarmuTokens.SkyStage) {
    NIGHT(LarmuTokens.Sky.night), DAWN(LarmuTokens.Sky.dawn), DAY(LarmuTokens.Sky.day), DUSK(LarmuTokens.Sky.dusk);

    val theme: SkyTheme get() = if (token.theme == "light") SkyTheme.LIGHT else SkyTheme.DARK

    companion object {
        /** Clockwise path order (tokens.json sky.order). */
        val order: List<SkyStage> = LarmuTokens.Sky.order.map { t -> entries.first { it.token == t } }

        /**
         * Stage at a local wall-clock minute of the day: the last stage whose start (tokens.json `sky.stages.*.from`,
         * 밤 21:00 · 새벽 04:00 · 아침 08:00 · 황혼 17:00) is not after it, wrapping past midnight.
         */
        fun ofMinute(minuteOfDay: Int): SkyStage {
            val m = ((minuteOfDay % 1440) + 1440) % 1440
            val byStart = entries.sortedBy { it.token.fromMinute }
            return byStart.lastOrNull { it.token.fromMinute <= m } ?: byStart.last()
        }

        fun ofHour(hour: Int): SkyStage = ofMinute(hour * 60)
    }
}

enum class SkyTheme { DARK, LIGHT }

/** 설정 > 테마: 하늘 따라(기본) or 항상 어둡게 (night palette at every hour, dark ink; greetings keep the hour's name). */
enum class ThemeMode { FOLLOW_SKY, ALWAYS_DARK }

/** The values the sky animation moves together (tokens.json interpolation.animated): sky stops and the ink/glass of the theme. */
@Immutable
data class SkyColors(
    val s1: Color, val s2: Color, val s3: Color, val s4: Color, val glow: Color, val stars: Float,
    val ink: Color, val ink2: Color, val ink3: Color, val glass: Color, val line: Color,
) {
    companion object {
        fun of(stage: SkyStage, colors: AppColors): SkyColors = with(stage.token) {
            SkyColors(s1, s2, s3, s4, glow, stars, colors.ink, colors.ink2, colors.ink3, colors.glass, colors.line)
        }
    }
}

/** Single place for the design's `LA.skyOf`/`LA.themeOf` rules, the path between stages and the motion lengths. */
object SkyTokens {
    fun skyOf(stage: SkyStage, mode: ThemeMode): SkyStage = if (mode == ThemeMode.ALWAYS_DARK) SkyStage.order.first { it.token == LarmuTokens.Sky.alwaysDark } else stage

    fun themeOf(stage: SkyStage, mode: ThemeMode): SkyTheme = if (mode == ThemeMode.ALWAYS_DARK) SkyTheme.DARK else stage.theme

    /**
     * Stages from [from] to [to] along the ring night → dawn → day → dusk → night (motion.js `pathOf`): [direction] > 0
     * forward, < 0 backward (the dial follows the way it was turned), 0 the shorter way with ties going forward.
     */
    fun path(from: SkyStage, to: SkyStage, direction: Int = 0): List<SkyStage> {
        val order = SkyStage.order
        val i = order.indexOf(from)
        val j = order.indexOf(to)
        if (i == j) return listOf(from, to)
        val forward = (j - i + 4) % 4
        val step = when {
            direction > 0 -> 1
            direction < 0 -> -1
            forward <= 4 - forward -> 1
            else -> -1
        }
        val out = mutableListOf(from)
        var k = i
        while (k != j) {
            k = (k + step + 4) % 4
            out += order[k]
        }
        return out
    }

    /** Sky change: 1100 ms for one step, +450 ms per extra step, at most 2000 ms (README 모션 스펙). */
    fun stageChangeMillis(pathLength: Int): Int = min(2000, 1100 + 450 * (pathLength - 2))

    const val THEME_CHANGE_MILLIS = 420
    const val REDUCED_MILLIS = 200

    /** Sky easing `cubic-bezier(.45,.05,.25,1)`. */
    val easing = androidx.compose.animation.core.CubicBezierEasing(0.45f, 0.05f, 0.25f, 1f)

    /**
     * Value at [fraction] (already eased, 0..1) of evenly spaced keyframes, like WAAPI with one easing for the whole run.
     */
    fun along(frames: List<SkyColors>, fraction: Float): SkyColors {
        if (frames.size == 1 || fraction <= 0f) return frames.first()
        if (fraction >= 1f) return frames.last()
        val position = fraction * (frames.size - 1)
        val index = position.toInt().coerceAtMost(frames.size - 2)
        return mix(frames[index], frames[index + 1], position - index)
    }

    fun mix(a: SkyColors, b: SkyColors, t: Float) = SkyColors(
        mix(a.s1, b.s1, t), mix(a.s2, b.s2, t), mix(a.s3, b.s3, t), mix(a.s4, b.s4, t), mix(a.glow, b.glow, t),
        a.stars + (b.stars - a.stars) * t,
        mix(a.ink, b.ink, t), mix(a.ink2, b.ink2, t), mix(a.ink3, b.ink3, t), mix(a.glass, b.glass, t), mix(a.line, b.line, t),
    )

    /**
     * CSS interpolation of colours: premultiplied sRGB, channels rounded to 8 bits like the browser. Compose's own
     * `lerp(Color, Color, Float)` mixes in Oklab, which would not match the web sky.
     */
    fun mix(a: Color, b: Color, t: Float): Color {
        if (t <= 0f) return a
        if (t >= 1f) return b
        val alpha = a.alpha + (b.alpha - a.alpha) * t
        if (alpha <= 0f) return Color(0f, 0f, 0f, 0f)
        fun channel(x: Float, y: Float) = ((x * a.alpha + (y * b.alpha - x * a.alpha) * t) / alpha * 255f).roundToInt().coerceIn(0, 255)
        return Color(channel(a.red, b.red), channel(a.green, b.green), channel(a.blue, b.blue), (alpha * 255f).roundToInt().coerceIn(0, 255))
    }
}
