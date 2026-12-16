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
    val placeLines: List<String>,
    val placeShort: String?,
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
    val dateIndex: Int,
    val placeLines: List<String>,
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
    private const val MIN_PLACE_EM = 4f
    private const val KEEP_ROWS_SHRINK = 0.8f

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
        val hasDate = input.dateLadder.isNotEmpty()
        val hasHome = input.homeTime != null
        val lineCount = variants.first().placeLines.size
        // A slightly smaller clock beats losing a row, but not so small that the hierarchy flattens.
        val keepFloor = maxOf(MIN_TIME_SP, KEEP_ROWS_SHRINK * start)
        val passes = listOf(
            keepFloor to { v: Variant ->
                (!hasDate || v.dateIndex >= 0) && (!hasHome || v.showHome) && v.placeLines.size == lineCount
            },
            keepFloor to { v: Variant -> !hasDate || v.dateIndex >= 0 },
            MIN_TIME_SP to { _: Variant -> true },
        )
        for ((floor, allowed) in passes) {
            t = start
            while (true) {
                for (v in variants) {
                    if (!allowed(v)) continue
                    val p = build(input, t, v, fs)
                    if (p.fits) return p
                    last = p
                }
                if (t - 2f < floor) break
                t -= 2f
            }
        }
        return last!!.copy(fits = false)
    }

    private data class Variant(
        val dateIndex: Int,
        val placeLines: List<String>,
        val showCondition: Boolean,
        val showHome: Boolean,
        val showHomeLabel: Boolean,
    )

    private fun variants(input: ScaleInput): List<Variant> {
        val out = mutableListOf<Variant>()
        val lines = input.placeLines.filter { it.isNotBlank() }.take(2)
        val hasHome = input.homeTime != null
        var v = Variant(
            dateIndex = if (input.dateLadder.isEmpty()) -1 else 0,
            placeLines = lines,
            showCondition = input.condition != null,
            showHome = hasHome,
            showHomeLabel = hasHome && !input.homeLabel.isNullOrBlank(),
        )
        out += v
        if (v.showCondition) {
            v = v.copy(showCondition = false); out += v
        }
        // The last rung is the numeric date, which reads worse than a one-line place.
        while (v.dateIndex >= 0 && v.dateIndex < input.dateLadder.size - 2) {
            v = v.copy(dateIndex = v.dateIndex + 1); out += v
        }
        if (v.showHomeLabel) {
            v = v.copy(showHomeLabel = false); out += v
        }
        val short = input.placeShort?.takeIf { it.isNotBlank() } ?: lines.lastOrNull()
        if (v.placeLines.size > 1 && short != null) {
            v = v.copy(placeLines = listOf(short)); out += v
        }
        if (v.dateIndex >= 0 && v.dateIndex < input.dateLadder.size - 1) {
            v = v.copy(dateIndex = input.dateLadder.size - 1); out += v
        }
        if (v.showHome) {
            v = v.copy(showHome = false, showHomeLabel = false); out += v
        }
        if (v.placeLines.isNotEmpty()) {
            v = v.copy(placeLines = emptyList()); out += v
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

        val condition = input.condition?.takeIf { v.showCondition }
        val firstLine = listOfNotNull(condition, v.placeLines.getOrNull(0)).joinToString(" · ")
        val secondLine = v.placeLines.getOrNull(1).orEmpty()

        // The condition must fit whole; a place name may be cut short with "…" by its TextView.
        fun placeNeed(text: String, whole: Boolean): Float = when {
            text.isEmpty() -> 0f
            whole -> width(text, smallSp, fs)
            else -> minOf(width(text, smallSp, fs), MIN_PLACE_EM * smallSp * fs)
        }
        fun rowFits(left: Float, right: Float, avail: Float) =
            left + (if (left > 0f && right > 0f) colGap else 0f) + right <= avail

        val timeW = width(input.timeText, t, fs) +
            if (input.showSeconds) 0.15f * t + width("00", secondsSp, fs) else 0f
        val tempW = iconDp + 0.12f * t + width(input.tempText, tempSp, fs)
        val dateW = if (v.dateIndex >= 0) width(input.dateLadder[v.dateIndex], smallSp, fs) else 0f
        val homeW = if (v.showHome) {
            homeIconDp + 0.12f * t + width(input.homeTime!!, homeSp, fs) +
                if (v.showHomeLabel) 0.15f * t + width(input.homeLabel!!, homeSp, fs) else 0f
        } else 0f

        val availW = input.widthDp - 2 * hPad
        val fitsW = timeW + colGap + tempW <= availW &&
            rowFits(dateW, placeNeed(firstLine, condition != null), availW) &&
            rowFits(homeW, placeNeed(secondLine, false), availW)

        val smallLine = smallSp * fs * LINE_SMALL
        var h = maxOf(t, tempSp) * fs * LINE_TIME
        if (dateW > 0f || firstLine.isNotEmpty()) h += rowGap + smallLine
        if (v.showHome || secondLine.isNotEmpty()) {
            h += rowGap + maxOf(if (v.showHome) homeSp * fs * LINE_SMALL else 0f, if (secondLine.isNotEmpty()) smallLine else 0f)
        }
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
            dateIndex = v.dateIndex,
            placeLines = v.placeLines,
            showCondition = condition != null,
            showHome = v.showHome,
            showHomeLabel = v.showHomeLabel,
            fits = fitsW && fitsH,
        )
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
