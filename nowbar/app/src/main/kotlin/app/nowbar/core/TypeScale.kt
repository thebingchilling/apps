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
    val city: String?,
    val condition: String?,
    val hiLo: String?,
    val homeTime: String?,
    val homeLabel: String?,
)

data class LayoutPlan(
    val tall: Boolean,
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
    val city: String?,
    val showCondition: Boolean,
    val showHiLo: Boolean,
    val showHome: Boolean,
    val showHomeLabel: Boolean,
    val fits: Boolean,
)

// Ratios, breakpoints and drop order are explained in nowbar/PLAN.md.
object TypeScale {
    const val TALL_MIN_HEIGHT_DP = 110f
    const val MIN_TIME_SP = 20f
    const val MIN_SMALL_SP = 11f

    private const val LINE_TIME = 1.18f
    private const val LINE_SMALL = 1.3f

    fun plan(input: ScaleInput): LayoutPlan {
        val tall = input.heightDp >= TALL_MIN_HEIGHT_DP
        val fs = input.fontScale.coerceAtLeast(0.5f)

        val share = if (tall) 0.30f else 0.46f
        var t = round2((share * input.heightDp).coerceIn(28f, 72f) * input.sizeMultiplier)
        val leftMaxDp = 0.55f * input.widthDp
        val timeChars = estimateWidthEm(input.timeText).coerceAtLeast(2.2f)
        t = minOf(t, round2Down(leftMaxDp / (timeChars * fs)))
        t = t.coerceAtLeast(MIN_TIME_SP)

        val variants = variants(input, tall)
        var last: LayoutPlan? = null
        while (true) {
            for (v in variants) {
                val p = build(input, tall, t, v, fs)
                if (p.fits) return p
                last = p
            }
            if (t <= MIN_TIME_SP) break
            t = (t - 2f).coerceAtLeast(MIN_TIME_SP)
        }
        return last!!.copy(fits = false)
    }

    private data class Variant(
        val dateIndex: Int,
        val cityChars: Int, // 0 = hidden
        val showCondition: Boolean,
        val showHiLo: Boolean,
        val showHome: Boolean,
        val showHomeLabel: Boolean,
    )

    private fun variants(input: ScaleInput, tall: Boolean): List<Variant> {
        val out = mutableListOf<Variant>()
        val cityLen = input.city?.length ?: 0
        val hasHome = input.homeTime != null
        var v = Variant(
            dateIndex = if (input.dateLadder.isEmpty()) -1 else 0,
            cityChars = cityLen,
            showCondition = input.condition != null,
            showHiLo = tall && input.hiLo != null,
            showHome = hasHome,
            showHomeLabel = hasHome && !input.homeLabel.isNullOrBlank(),
        )
        out += v
        if (!tall && v.showCondition) {
            v = v.copy(showCondition = false); out += v
        }
        while (v.dateIndex >= 0 && v.dateIndex < input.dateLadder.size - 1) {
            v = v.copy(dateIndex = v.dateIndex + 1); out += v
        }
        if (v.showHomeLabel) {
            v = v.copy(showHomeLabel = false); out += v
        }
        if (cityLen > 0) {
            var n = cityLen - 2
            while (n >= 4) {
                v = v.copy(cityChars = n); out += v
                n -= 2
            }
            v = v.copy(cityChars = 0); out += v
        }
        if (v.showHome) {
            v = v.copy(showHome = false); out += v
        }
        if (v.showCondition || v.showHiLo) {
            v = v.copy(showCondition = false, showHiLo = false); out += v
        }
        if (v.dateIndex >= 0) {
            v = v.copy(dateIndex = -1); out += v
        }
        return out
    }

    private fun build(input: ScaleInput, tall: Boolean, t: Float, v: Variant, fs: Float): LayoutPlan {
        val tempSp = 0.55f * t
        val smallSp = (0.36f * t).coerceAtLeast(MIN_SMALL_SP)
        val homeSp = (0.32f * t).coerceAtLeast(MIN_SMALL_SP)
        val secondsSp = 0.4f * t
        val iconDp = tempSp * fs * 0.9f
        val homeIconDp = homeSp * fs * 0.95f
        val hPad = 0.25f * t
        val vPad = 0.1f * t
        val colGap = 0.33f * t
        val rowGap = 0.08f * t

        val city = shorten(input.city, v.cityChars)

        val timeW = width(input.timeText, t, fs) +
            if (input.showSeconds) 0.15f * t + width("00", secondsSp, fs) else 0f
        val dateW = if (v.dateIndex >= 0) width(input.dateLadder[v.dateIndex], smallSp, fs) else 0f
        val leftW = maxOf(timeW, dateW)

        val conditionCity = listOfNotNull(
            input.condition?.takeIf { v.showCondition },
            city,
        ).joinToString(" · ")
        val tempRowW = iconDp + 0.2f * t + width(input.tempText, tempSp, fs) +
            if (!tall && conditionCity.isNotEmpty()) 0.25f * t + width(conditionCity, smallSp, fs) else 0f
        val condLineW = if (tall && conditionCity.isNotEmpty()) width(conditionCity, smallSp, fs) else 0f
        val hiLoW = if (v.showHiLo) width(input.hiLo!!, smallSp, fs) else 0f
        val homeW = if (v.showHome) {
            homeIconDp + 0.12f * t + width(input.homeTime!!, homeSp, fs) +
                if (v.showHomeLabel) 0.15f * t + width(input.homeLabel!!, homeSp, fs) else 0f
        } else 0f
        val rightW = maxOf(tempRowW, condLineW, hiLoW, homeW)

        val availW = input.widthDp - 2 * hPad
        val fitsW = timeW + colGap + tempRowW <= availW &&
            dateW + (if (dateW > 0 && homeW > 0) colGap else 0f) + homeW <= availW &&
            maxOf(condLineW, hiLoW) <= availW &&
            leftW <= availW && rightW <= availW

        val topRowH = maxOf(t * fs * LINE_TIME, tempSp * fs * LINE_TIME)
        var h = topRowH
        if (tall && conditionCity.isNotEmpty()) h += rowGap + smallSp * fs * LINE_SMALL
        if (v.showHiLo) h += rowGap + smallSp * fs * LINE_SMALL
        val bottomRowH = maxOf(
            if (v.dateIndex >= 0) smallSp * fs * LINE_SMALL else 0f,
            if (v.showHome) homeSp * fs * LINE_SMALL else 0f,
        )
        if (bottomRowH > 0f) h += rowGap + bottomRowH
        val fitsH = h <= input.heightDp - 2 * vPad

        return LayoutPlan(
            tall = tall,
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
            city = city,
            showCondition = v.showCondition && input.condition != null,
            showHiLo = v.showHiLo,
            showHome = v.showHome,
            showHomeLabel = v.showHomeLabel,
            fits = fitsW && fitsH,
        )
    }

    private fun shorten(city: String?, chars: Int): String? {
        if (city.isNullOrBlank() || chars <= 0) return null
        if (chars >= city.length) return city
        return city.take(chars - 1).trimEnd() + "…"
    }

    fun width(text: String, sp: Float, fontScale: Float): Float = estimateWidthEm(text) * sp * fontScale

    fun estimateWidthEm(text: String): Float = text.sumOf { c ->
        when {
            c.isDigit() -> 0.57
            c == ':' || c == '.' || c == ',' || c == '·' || c == '\'' -> 0.27
            c == ' ' -> 0.26
            c == '°' -> 0.4
            c == '≈' || c == '…' -> 0.6
            c == 'M' || c == 'W' || c == 'm' || c == 'w' -> 0.82
            c.isUpperCase() -> 0.66
            c == 'i' || c == 'l' || c == 'j' || c == 'I' -> 0.24
            c == 'f' || c == 't' || c == 'r' -> 0.35
            else -> 0.53
        }.toDouble()
    }.toFloat()

    private fun round2(v: Float): Float = ((v / 2f).roundToInt() * 2).toFloat()
    private fun round2Down(v: Float): Float = ((v / 2f).toInt() * 2).toFloat()
}
