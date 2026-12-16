package app.nowbar.core

import kotlin.math.roundToInt

data class ScaleInput(
    val widthDp: Float,
    val heightDp: Float,
    val fontScale: Float = 1f,
    val sizeMultiplier: Float = 1f,
    val timeText: String,
    val showSeconds: Boolean,
    val dateLadder: List<String>,
    val tempText: String,
    val placeLadder: List<String>,
    val condition: String?,
    val homeTime: String?,
    val homeLabel: String?,
)

data class LayoutPlan(
    val timeSp: Float,
    val secondsSp: Float,
    val tempSp: Float,
    val smallSp: Float,
    val homeSp: Float,
    val iconDp: Float,
    val homeIconDp: Float,
    val hPadDp: Float,
    val vPadDp: Float,
    val colGapDp: Float,
    val rowGapDp: Float,
    val homeGapDp: Float,
    val dateIndex: Int,
    val place: String?,
    val showCondition: Boolean,
    val showHome: Boolean,
    val showHomeLabel: Boolean,
    val fits: Boolean,
)

// Ratios, breakpoints and drop order are explained in nowbar/PLAN.md.
object TypeScale {
    const val MIN_TIME_SP = 20f
    const val MIN_SMALL_SP = 11f

    const val TEMP_RATIO = 0.7f
    const val SMALL_RATIO = 0.32f
    const val HOME_RATIO = 0.28f

    private const val LINE_TIME = 1.18f
    private const val LINE_SMALL = 1.3f

    fun plan(input: ScaleInput): LayoutPlan {
        val fs = input.fontScale.coerceAtLeast(0.5f)
        var t = round2((0.46f * input.heightDp).coerceIn(28f, 72f) * input.sizeMultiplier)
        val leftMaxDp = 0.55f * input.widthDp
        val timeChars = estimateWidthEm(input.timeText).coerceAtLeast(2.2f)
        t = minOf(t, round2Down(leftMaxDp / (timeChars * fs)))
        t = t.coerceAtLeast(MIN_TIME_SP)

        val variants = variants(input)
        val start = t
        var last: LayoutPlan? = null
        // A smaller clock beats an empty second row, so that is tried before dropping the date.
        for (keepDate in listOf(input.dateLadder.isNotEmpty(), false)) {
            t = start
            while (true) {
                for (v in variants) {
                    if (keepDate && v.dateIndex < 0) continue
                    val p = build(input, t, v, fs)
                    if (p.fits) return p
                    last = p
                }
                if (t <= MIN_TIME_SP) break
                t = (t - 2f).coerceAtLeast(MIN_TIME_SP)
            }
        }
        return last!!.copy(fits = false)
    }

    private data class Variant(
        val dateIndex: Int,
        val placeIndex: Int, // -1 = hidden
        val placeChars: Int, // shortens the chosen place with "…"
        val showCondition: Boolean,
        val showHome: Boolean,
        val showHomeLabel: Boolean,
    )

    private fun variants(input: ScaleInput): List<Variant> {
        val out = mutableListOf<Variant>()
        val places = input.placeLadder
        val hasHome = input.homeTime != null
        var v = Variant(
            dateIndex = if (input.dateLadder.isEmpty()) -1 else 0,
            placeIndex = if (places.isEmpty()) -1 else 0,
            placeChars = places.firstOrNull()?.length ?: 0,
            showCondition = input.condition != null,
            showHome = hasHome,
            showHomeLabel = hasHome && !input.homeLabel.isNullOrBlank(),
        )
        out += v
        if (v.showCondition) {
            v = v.copy(showCondition = false); out += v
        }
        // The last rung is the numeric date, which reads worse than a shortened place name.
        while (v.dateIndex >= 0 && v.dateIndex < input.dateLadder.size - 2) {
            v = v.copy(dateIndex = v.dateIndex + 1); out += v
        }
        if (v.showHomeLabel) {
            v = v.copy(showHomeLabel = false); out += v
        }
        while (v.placeIndex >= 0 && v.placeIndex < places.size - 1) {
            v = v.copy(placeIndex = v.placeIndex + 1, placeChars = places[v.placeIndex + 1].length); out += v
        }
        if (v.dateIndex >= 0 && v.dateIndex < input.dateLadder.size - 1) {
            v = v.copy(dateIndex = input.dateLadder.size - 1); out += v
        }
        if (v.placeIndex >= 0) {
            var n = places[v.placeIndex].length - 2
            while (n >= 4) {
                v = v.copy(placeChars = n); out += v
                n -= 2
            }
            v = v.copy(placeIndex = -1); out += v
        }
        if (v.showHome) {
            v = v.copy(showHome = false); out += v
        }
        if (v.dateIndex >= 0) {
            v = v.copy(dateIndex = -1); out += v
        }
        return out
    }

    private fun build(input: ScaleInput, t: Float, v: Variant, fs: Float): LayoutPlan {
        val tempSp = TEMP_RATIO * t
        val smallSp = (SMALL_RATIO * t).coerceAtLeast(MIN_SMALL_SP)
        val homeSp = (HOME_RATIO * t).coerceAtLeast(MIN_SMALL_SP)
        val secondsSp = 0.4f * t
        val iconDp = tempSp * fs * 0.95f
        val homeIconDp = homeSp * fs * 0.95f
        val hPad = 0.25f * t
        val vPad = 0.1f * t
        val colGap = 0.33f * t
        val rowGap = 0.08f * t
        val homeGap = 0.3f * t

        val place = if (v.placeIndex >= 0) shorten(input.placeLadder[v.placeIndex], v.placeChars) else null
        val condition = input.condition?.takeIf { v.showCondition }

        val timeW = width(input.timeText, t, fs) +
            if (input.showSeconds) 0.15f * t + width("00", secondsSp, fs) else 0f
        val tempW = iconDp + 0.12f * t + width(input.tempText, tempSp, fs)

        val dateW = if (v.dateIndex >= 0) width(input.dateLadder[v.dateIndex], smallSp, fs) else 0f
        val homeW = if (v.showHome) {
            homeIconDp + 0.12f * t + width(input.homeTime!!, homeSp, fs) +
                if (v.showHomeLabel) 0.15f * t + width(input.homeLabel!!, homeSp, fs) else 0f
        } else 0f
        val bottomLeftW = dateW + (if (dateW > 0 && homeW > 0) homeGap else 0f) + homeW
        val placeLine = listOfNotNull(condition, place).joinToString(" · ")
        val placeW = if (placeLine.isNotEmpty()) width(placeLine, smallSp, fs) else 0f

        val availW = input.widthDp - 2 * hPad
        val fitsW = timeW + colGap + tempW <= availW &&
            bottomLeftW + (if (bottomLeftW > 0 && placeW > 0) colGap else 0f) + placeW <= availW

        var h = maxOf(t, tempSp) * fs * LINE_TIME
        val bottomRowH = maxOf(
            if (dateW > 0f || placeW > 0f) smallSp * fs * LINE_SMALL else 0f,
            if (v.showHome) homeSp * fs * LINE_SMALL else 0f,
        )
        if (bottomRowH > 0f) h += rowGap + bottomRowH
        val fitsH = h <= input.heightDp - 2 * vPad

        return LayoutPlan(
            timeSp = t,
            secondsSp = secondsSp,
            tempSp = tempSp,
            smallSp = smallSp,
            homeSp = homeSp,
            iconDp = iconDp,
            homeIconDp = homeIconDp,
            hPadDp = hPad,
            vPadDp = vPad,
            colGapDp = colGap,
            rowGapDp = rowGap,
            homeGapDp = homeGap,
            dateIndex = v.dateIndex,
            place = place,
            showCondition = condition != null,
            showHome = v.showHome,
            showHomeLabel = v.showHomeLabel,
            fits = fitsW && fitsH,
        )
    }

    private fun shorten(text: String, chars: Int): String? {
        if (text.isBlank() || chars <= 0) return null
        if (chars >= text.length) return text
        return text.take(chars - 1).trimEnd() + "…"
    }

    fun width(text: String, sp: Float, fontScale: Float): Float = estimateWidthEm(text) * sp * fontScale

    /** Advance widths of Google Sans Flex (Medium, the widest weight used), in em. */
    fun estimateWidthEm(text: String): Float = text.sumOf { c ->
        when {
            c.isDigit() -> 0.65
            c == ':' || c == '.' || c == ',' || c == '·' || c == '\'' -> 0.25
            c == ' ' -> 0.23
            c == '°' -> 0.35
            c == '≈' -> 0.57
            c == '…' -> 0.74
            c == 'M' || c == 'W' || c == 'm' || c == 'w' -> 0.9
            c.isUpperCase() -> 0.65
            c == 'i' || c == 'l' || c == 'j' || c == 'I' -> 0.25
            c == 'f' || c == 't' || c == 'r' -> 0.4
            else -> 0.57
        }.toDouble()
    }.toFloat()

    private fun round2(v: Float): Float = ((v / 2f).roundToInt() * 2).toFloat()
    private fun round2Down(v: Float): Float = ((v / 2f).toInt() * 2).toFloat()
}
