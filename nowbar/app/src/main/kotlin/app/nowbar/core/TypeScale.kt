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
    val topPadDp: Float,
    val bottomPadDp: Float,
    val colGapDp: Float,
    val midRowTopDp: Float,
    val bottomRowTopDp: Float,
    val timeStartDp: Float,
    val iconGapDp: Float,
    val homeIconGapDp: Float,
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

    const val TEMP_RATIO = 0.667f
    const val SMALL_RATIO = 0.296f

    // Google Sans Flex: hhea ascent and descent, cap height, and the digits' mean left bearing, in em.
    private const val ASC = 0.966f
    private const val DESC = 0.286f
    private const val CAP = 0.716f
    private const val DIGIT_LSB = 0.08f
    private const val LETTER_LSB = 0.04f
    // Visible gap from a baseline to the next row's cap top, in small-text sizes; the clock needs more air.
    private const val ROW_GAP = 0.6f
    private const val CLOCK_GAP = 0.8f

    // Text outside the font's Latin falls back to fonts with taller lines (CJK about 1.45 em);
    // Android grows the line to fit them, so such a row is budgeted at this extra height.
    private const val FALLBACK_EXTRA = 0.25f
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
        val secondsSp = 0.4f * t
        val iconDp = 0.9f * tempSp * fs
        val homeIconDp = 0.9f * smallSp * fs
        val iconGap = 0.2f * tempSp * fs
        val homeIconGap = 0.3f * smallSp * fs
        val hPad = 0.25f * t
        val vPad = 0.1f * t
        val colGap = 0.33f * t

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
        val tempW = iconDp + iconGap + width(input.tempText, tempSp, fs)
        val dateW = if (v.dateIndex >= 0) width(input.dateLadder[v.dateIndex], smallSp, fs) else 0f
        val homeW = if (v.showHome) {
            homeIconDp + homeIconGap + width(input.homeTime!!, smallSp, fs) +
                if (v.showHomeLabel) 0.3f * smallSp * fs + width(input.homeLabel!!, smallSp, fs) else 0f
        } else 0f

        val availW = input.widthDp - 2 * hPad
        val fitsW = timeW + colGap + tempW <= availW &&
            rowFits(dateW, placeNeed(firstLine, condition != null), availW) &&
            rowFits(homeW, placeNeed(secondLine, false), availW)

        val hasMid = dateW > 0f || firstLine.isNotEmpty()
        val hasBottom = v.showHome || secondLine.isNotEmpty()
        val midTop = CLOCK_GAP * smallSp * fs - (DESC * t + (ASC - CAP) * smallSp) * fs
        val bottomTop = ROW_GAP * smallSp * fs - (DESC + ASC - CAP) * smallSp * fs
        val smallBox = (ASC + DESC) * smallSp * fs
        val extra = FALLBACK_EXTRA * smallSp * fs
        val midText = (if (v.dateIndex >= 0) input.dateLadder[v.dateIndex] else "") + firstLine
        val bottomText = listOfNotNull(
            input.homeTime?.takeIf { v.showHome },
            input.homeLabel?.takeIf { v.showHomeLabel },
            secondLine,
        ).joinToString("")
        var content = (ASC + DESC) * t * fs
        if (hasMid) content += midTop + smallBox + if (inFont(midText)) 0f else extra
        if (hasBottom) content += (if (hasMid) bottomTop else midTop) + smallBox + if (inFont(bottomText)) 0f else extra
        val emptyTop = (ASC - CAP) * t * fs
        val emptyBottom = (if (hasMid || hasBottom) DESC * smallSp else DESC * t) * fs
        val shift = emptyTop - emptyBottom
        val fitsH = content + 2 * vPad + maxOf(shift, 0f) <= input.heightDp

        return LayoutPlan(
            timeSp = t,
            secondsSp = secondsSp,
            tempSp = tempSp,
            smallSp = smallSp,
            homeSp = smallSp,
            iconDp = iconDp,
            homeIconDp = homeIconDp,
            hPadDp = hPad,
            topPadDp = vPad,
            bottomPadDp = vPad + shift,
            colGapDp = colGap,
            midRowTopDp = midTop,
            bottomRowTopDp = if (hasMid) bottomTop else midTop,
            timeStartDp = -(DIGIT_LSB * t - LETTER_LSB * smallSp) * fs,
            iconGapDp = iconGap,
            homeIconGapDp = homeIconGap,
            dateIndex = v.dateIndex,
            placeLines = v.placeLines,
            showCondition = condition != null,
            showHome = v.showHome,
            showHomeLabel = v.showHomeLabel,
            fits = fitsW && fitsH,
        )
    }

    /** Google Sans Flex covers Latin only: no Greek, Cyrillic or anything further. */
    fun inFont(text: String): Boolean = text.all { c ->
        c.code < 0x250 || c.code in 0x1E00..0x1EFF || c.code in 0x2000..0x206F
    }

    fun width(text: String, sp: Float, fontScale: Float): Float = estimateWidthEm(text) * sp * fontScale

    /** Advance widths of Google Sans Flex (Medium, the widest weight used), in em. */
    fun estimateWidthEm(text: String): Float = text.sumOf { c ->
        when {
            c.code >= 0x2E80 -> 1.0 // CJK and other full-width text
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
