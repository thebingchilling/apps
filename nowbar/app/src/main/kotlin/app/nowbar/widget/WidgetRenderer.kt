package app.nowbar.widget

import android.app.PendingIntent
import android.content.Context
import android.content.res.ColorStateList
import android.text.format.DateFormat
import android.util.SizeF
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import app.nowbar.R
import app.nowbar.core.Condition
import app.nowbar.core.Contrast
import app.nowbar.core.ForecastResolver
import app.nowbar.core.LayoutPlan
import app.nowbar.core.ScaleInput
import app.nowbar.core.TextTone
import app.nowbar.core.TypeScale
import app.nowbar.core.WeatherCodes
import app.nowbar.data.DateStyle
import app.nowbar.data.ForecastCache
import app.nowbar.data.LocationMode
import app.nowbar.data.ShadowStrength
import app.nowbar.data.TimeFormat
import app.nowbar.data.TravelStore
import app.nowbar.data.WidgetSettings
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.ZoneId
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

object WidgetRenderer {
    private const val ALPHA_L1 = 1.0f
    private const val ALPHA_L2 = 1.0f
    private const val ALPHA_L3 = 0.8f
    private const val ALPHA_L4 = 0.7f

    private const val WHITE = 0xFFFFFFFF.toInt()
    private const val BLACK = 0xFF1A1A1A.toInt()

    private class Content(
        val settings: WidgetSettings,
        val dayTone: TextTone,
        val nightTone: TextTone,
        val timePattern12: String,
        val timePattern24: String,
        val datePatterns: List<String>,
        val dateSamples: List<String>,
        val tempText: String,
        val iconRes: Int?,
        val conditionLabel: String?,
        val placeLines: List<String>,
        val placeShort: String?,
        val homeZone: String?,
        val homePattern12: String,
        val homePattern24: String,
        val homeSample: String?,
        val twelveHour: Boolean,
    )

    fun build(context: Context, widgetId: Int, settings: WidgetSettings, sizes: List<SizeF>): RemoteViews {
        val content = content(context, settings, System.currentTimeMillis())
        if (sizes.size == 1) return buildFor(context, widgetId, content, sizes[0])
        return RemoteViews(sizes.associateWith { buildFor(context, widgetId, content, it) })
    }

    private fun content(context: Context, s: WidgetSettings, now: Long): Content {
        val locale = Locale.getDefault()
        val sample = WallpaperContrast.sample(context)
        val dayTone = Contrast.pickTone(s.textColor, sample, nightMode = false)
        val nightTone = Contrast.pickTone(s.textColor, sample, nightMode = true)

        val skeletons = when (s.dateStyle) {
            DateStyle.FULL -> listOf("EEEEdMMMMyyyy", "EEEEdMMMM", "EEEdMMM", "yyMMdd")
            DateStyle.LONG -> listOf("EEEEdMMMM", "EEEdMMM", "yyMMdd")
            DateStyle.MEDIUM -> listOf("EEEdMMM", "yyMMdd")
            DateStyle.SHORT -> listOf("yyMMdd")
            DateStyle.CUSTOM, DateStyle.HIDDEN -> emptyList()
        }
        val datePatterns = when (s.dateStyle) {
            DateStyle.CUSTOM -> listOf(s.customDatePattern.ifBlank { "EEE d MMM" })
            else -> skeletons.map { DateFormat.getBestDateTimePattern(locale, it) }
        }
        val dateSamples = datePatterns.map { p ->
            val f = runCatching { SimpleDateFormat(p, locale) }.getOrNull()
            if (f == null) p else {
                val today = f.format(Date(now))
                val tomorrow = f.format(Date(now + 86_400_000L))
                if (today.length >= tomorrow.length) today else tomorrow
            }
        }

        val twelveHour = when (s.timeFormat) {
            TimeFormat.SYSTEM -> !DateFormat.is24HourFormat(context)
            TimeFormat.H12 -> true
            TimeFormat.H24 -> false
        }
        val (time12, time24) = when (s.timeFormat) {
            TimeFormat.SYSTEM -> "h:mm" to "HH:mm"
            TimeFormat.H12 -> "h:mm" to "h:mm"
            TimeFormat.H24 -> "HH:mm" to "HH:mm"
        }

        val forecast = ForecastCache.load(context, s.locationKey)
        val deviceFix = if (s.locationKey == WidgetSettings.DEVICE_KEY) TravelStore.latest(context)?.point else null
        val reading = ForecastResolver.resolve(forecast, now, deviceFix)
        val cond = reading.code?.let { WeatherCodes.condition(it) }
        val fixed = s.fixedPlace?.takeIf { s.locationMode == LocationMode.FIXED }?.place
        val named = fixed ?: ForecastCache.devicePlace(context)?.second
        val placeFull = if (s.showCity) named?.full ?: forecast?.place else null
        val placeShort = if (s.showCity) named?.short ?: forecast?.placeShort else null
        val placeLines = when {
            placeFull.isNullOrBlank() -> emptyList()
            placeFull != placeShort && ", " in placeFull ->
                listOf(placeFull.substringBefore(", "), placeFull.substringAfter(", "))
            else -> listOf(placeFull)
        }

        val homeZone = s.homeZoneId?.takeIf { s.homeEnabled }?.let { id ->
            runCatching { ZoneId.of(id) }.getOrNull()
        }?.takeIf { zone ->
            val instant = Instant.ofEpochMilli(now)
            !s.hideHomeWhenSame ||
                zone.rules.getOffset(instant) != ZoneId.systemDefault().rules.getOffset(instant)
        }
        val (home12, home24) = when (s.timeFormat) {
            TimeFormat.SYSTEM -> "h:mm a EEE" to "HH:mm EEE"
            TimeFormat.H12 -> "h:mm a EEE" to "h:mm a EEE"
            TimeFormat.H24 -> "HH:mm EEE" to "HH:mm EEE"
        }

        return Content(
            settings = s,
            dayTone = dayTone,
            nightTone = nightTone,
            timePattern12 = time12,
            timePattern24 = time24,
            datePatterns = datePatterns,
            dateSamples = dateSamples,
            tempText = ForecastResolver.format(reading, s.tempUnit),
            iconRes = cond?.let { iconFor(it, reading.isDay) },
            conditionLabel = cond?.let { context.getString(labelFor(it)) },
            placeLines = placeLines,
            placeShort = placeShort,
            homeZone = homeZone?.id,
            homePattern12 = home12,
            homePattern24 = home24,
            homeSample = homeZone?.let { if (twelveHour) "00:00 PM Wed" else "00:00 Wed" },
            twelveHour = twelveHour,
        )
    }

    private fun buildFor(context: Context, widgetId: Int, c: Content, size: SizeF): RemoteViews {
        val s = c.settings
        val fontScale = context.resources.configuration.fontScale
        val plan: LayoutPlan = TypeScale.plan(
            ScaleInput(
                widthDp = size.width,
                heightDp = size.height,
                fontScale = fontScale,
                sizeMultiplier = s.textSize.multiplier,
                timeText = "00:00",
                showSeconds = s.showSeconds,
                showAmPm = c.twelveHour,
                dateLadder = c.dateSamples,
                tempText = c.tempText,
                placeLines = c.placeLines,
                placeShort = c.placeShort,
                homeTime = c.homeSample,
            ),
        )

        val rv = RemoteViews(context.packageName, layoutFor(s.shadow, c.dayTone, c.nightTone))
        val density = context.resources.displayMetrics.density
        fun px(dp: Float) = (dp * density).roundToInt()

        rv.setViewPadding(R.id.root, px(plan.hPadDp), px(plan.topPadDp), px(plan.hPadDp), px(plan.bottomPadDp))
        rv.setViewLayoutMargin(R.id.time_group, RemoteViews.MARGIN_START, plan.timeStartDp, TypedValue.COMPLEX_UNIT_DIP)
        rv.setViewLayoutMargin(R.id.home_group, RemoteViews.MARGIN_START, plan.homeStartDp, TypedValue.COMPLEX_UNIT_DIP)
        rv.setViewLayoutMargin(R.id.weather_group, RemoteViews.MARGIN_START, plan.colGapDp, TypedValue.COMPLEX_UNIT_DIP)
        for (id in listOf(R.id.place, R.id.place_detail)) {
            rv.setViewLayoutMargin(id, RemoteViews.MARGIN_START, plan.colGapDp, TypedValue.COMPLEX_UNIT_DIP)
        }
        rv.setViewLayoutMargin(R.id.row_mid, RemoteViews.MARGIN_TOP, plan.midRowTopDp, TypedValue.COMPLEX_UNIT_DIP)
        rv.setViewLayoutMargin(R.id.row_bottom, RemoteViews.MARGIN_TOP, plan.bottomRowTopDp, TypedValue.COMPLEX_UNIT_DIP)

        rv.setCharSequence(R.id.time, "setFormat12Hour", c.timePattern12)
        rv.setCharSequence(R.id.time, "setFormat24Hour", c.timePattern24)
        rv.setTextViewTextSize(R.id.time, TypedValue.COMPLEX_UNIT_SP, plan.timeSp)
        color(rv, R.id.time, c, ALPHA_L1)
        if (s.showSeconds) {
            rv.setViewVisibility(R.id.seconds, View.VISIBLE)
            rv.setTextViewTextSize(R.id.seconds, TypedValue.COMPLEX_UNIT_SP, plan.secondsSp)
            rv.setViewLayoutMargin(R.id.seconds, RemoteViews.MARGIN_START, TypeScale.AFTER_TIME_GAP * plan.timeSp, TypedValue.COMPLEX_UNIT_DIP)
            color(rv, R.id.seconds, c, ALPHA_L3)
        } else {
            rv.setViewVisibility(R.id.seconds, View.GONE)
        }
        if (c.twelveHour) {
            rv.setViewVisibility(R.id.am_pm, View.VISIBLE)
            rv.setTextViewTextSize(R.id.am_pm, TypedValue.COMPLEX_UNIT_SP, plan.secondsSp)
            rv.setViewLayoutMargin(R.id.am_pm, RemoteViews.MARGIN_START, TypeScale.AFTER_TIME_GAP * plan.timeSp, TypedValue.COMPLEX_UNIT_DIP)
            color(rv, R.id.am_pm, c, ALPHA_L3)
        } else {
            rv.setViewVisibility(R.id.am_pm, View.GONE)
        }

        if (plan.dateIndex >= 0) {
            val p = c.datePatterns[plan.dateIndex]
            rv.setViewVisibility(R.id.date, View.VISIBLE)
            rv.setCharSequence(R.id.date, "setFormat12Hour", p)
            rv.setCharSequence(R.id.date, "setFormat24Hour", p)
            rv.setTextViewTextSize(R.id.date, TypedValue.COMPLEX_UNIT_SP, plan.smallSp)
            color(rv, R.id.date, c, ALPHA_L3)
        } else {
            rv.setViewVisibility(R.id.date, View.GONE)
        }

        val refreshing = RefreshIndicator.isOn(context)
        if (refreshing) {
            rv.setViewVisibility(R.id.weather_progress, View.VISIBLE)
            rv.setViewLayoutWidth(R.id.weather_progress, plan.iconDp, TypedValue.COMPLEX_UNIT_DIP)
            rv.setViewLayoutHeight(R.id.weather_progress, plan.iconDp, TypedValue.COMPLEX_UNIT_DIP)
            rv.setViewLayoutMargin(R.id.weather_progress, RemoteViews.MARGIN_END, plan.iconGapDp, TypedValue.COMPLEX_UNIT_DIP)
            rv.setColorStateList(
                R.id.weather_progress, "setIndeterminateTintList",
                ColorStateList.valueOf(toneColor(c.dayTone, ALPHA_L2)), ColorStateList.valueOf(toneColor(c.nightTone, ALPHA_L2)),
            )
        } else {
            rv.setViewVisibility(R.id.weather_progress, View.GONE)
        }
        if (c.iconRes != null && !refreshing) {
            rv.setViewVisibility(R.id.weather_icon, View.VISIBLE)
            rv.setImageViewResource(R.id.weather_icon, c.iconRes)
            rv.setViewLayoutWidth(R.id.weather_icon, plan.iconDp, TypedValue.COMPLEX_UNIT_DIP)
            rv.setViewLayoutHeight(R.id.weather_icon, plan.iconDp, TypedValue.COMPLEX_UNIT_DIP)
            rv.setViewLayoutMargin(R.id.weather_icon, RemoteViews.MARGIN_END, plan.iconGapDp, TypedValue.COMPLEX_UNIT_DIP)
            tint(rv, R.id.weather_icon, c, ALPHA_L2)
        } else {
            rv.setViewVisibility(R.id.weather_icon, View.GONE)
        }
        rv.setTextViewText(R.id.temp, c.tempText)
        rv.setTextViewTextSize(R.id.temp, TypedValue.COMPLEX_UNIT_SP, plan.tempSp)
        color(rv, R.id.temp, c, ALPHA_L2)

        listOf(R.id.place to plan.placeLines.getOrNull(0).orEmpty(), R.id.place_detail to plan.placeLines.getOrNull(1).orEmpty()).forEach { (id, text) ->
            if (text.isNotEmpty()) {
                rv.setViewVisibility(id, View.VISIBLE)
                rv.setTextViewText(id, text)
                rv.setTextViewTextSize(id, TypedValue.COMPLEX_UNIT_SP, plan.smallSp)
                color(rv, id, c, ALPHA_L3)
            } else {
                rv.setViewVisibility(id, View.GONE)
            }
        }

        if (plan.showHome && c.homeZone != null) {
            rv.setViewVisibility(R.id.home_group, View.VISIBLE)
            rv.setString(R.id.home_time, "setTimeZone", c.homeZone)
            rv.setCharSequence(R.id.home_time, "setFormat12Hour", c.homePattern12)
            rv.setCharSequence(R.id.home_time, "setFormat24Hour", c.homePattern24)
            rv.setTextViewTextSize(R.id.home_time, TypedValue.COMPLEX_UNIT_SP, plan.homeSp)
            color(rv, R.id.home_time, c, ALPHA_L4)
            rv.setViewLayoutWidth(R.id.home_icon, plan.homeIconDp, TypedValue.COMPLEX_UNIT_DIP)
            rv.setViewLayoutHeight(R.id.home_icon, plan.homeIconDp, TypedValue.COMPLEX_UNIT_DIP)
            rv.setViewLayoutMargin(R.id.home_icon, RemoteViews.MARGIN_END, plan.homeIconGapDp, TypedValue.COMPLEX_UNIT_DIP)
            tint(rv, R.id.home_icon, c, ALPHA_L4)
        } else {
            rv.setViewVisibility(R.id.home_group, View.GONE)
        }

        val weatherTap = PendingIntent.getBroadcast(
            context, widgetId, WeatherTapReceiver.intent(context, widgetId),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        rv.setOnClickPendingIntent(R.id.weather_group, weatherTap)
        rv.setContentDescription(R.id.weather_group, listOfNotNull(c.tempText, c.conditionLabel).joinToString(", "))
        return rv
    }

    // Both colours are sent so the launcher switches instantly when dark mode changes.
    private fun color(rv: RemoteViews, id: Int, c: Content, alpha: Float) =
        rv.setColorInt(id, "setTextColor", toneColor(c.dayTone, alpha), toneColor(c.nightTone, alpha))

    private fun tint(rv: RemoteViews, id: Int, c: Content, alpha: Float) =
        rv.setColorInt(id, "setColorFilter", toneColor(c.dayTone, alpha), toneColor(c.nightTone, alpha))

    fun toneColor(tone: TextTone, alpha: Float): Int {
        val base = if (tone == TextTone.LIGHT) WHITE else BLACK
        val a = (alpha * 255).roundToInt().coerceIn(0, 255)
        return (a shl 24) or (base and 0x00FFFFFF)
    }

    // Text shadows can only come from XML, hence one generated layout per tone and strength.
    private fun layoutFor(shadow: ShadowStrength, day: TextTone, night: TextTone): Int = when (shadow) {
        ShadowStrength.OFF -> R.layout.nowbar_off
        ShadowStrength.SUBTLE -> when {
            day == night && day == TextTone.LIGHT -> R.layout.nowbar_light_subtle
            day == night -> R.layout.nowbar_dark_subtle
            day == TextTone.DARK -> R.layout.nowbar_auto_subtle
            else -> R.layout.nowbar_light_subtle
        }
        ShadowStrength.STRONG -> when {
            day == night && day == TextTone.LIGHT -> R.layout.nowbar_light_strong
            day == night -> R.layout.nowbar_dark_strong
            day == TextTone.DARK -> R.layout.nowbar_auto_strong
            else -> R.layout.nowbar_light_strong
        }
    }

    private fun iconFor(c: Condition, day: Boolean): Int = when (c) {
        Condition.CLEAR -> if (day) R.drawable.ic_w_clear_day else R.drawable.ic_w_clear_night
        Condition.PARTLY_CLOUDY -> if (day) R.drawable.ic_w_partly_day else R.drawable.ic_w_partly_night
        Condition.CLOUDY -> R.drawable.ic_w_cloudy
        Condition.FOG -> R.drawable.ic_w_fog
        Condition.DRIZZLE -> R.drawable.ic_w_drizzle
        Condition.RAIN -> R.drawable.ic_w_rain
        Condition.SNOW -> R.drawable.ic_w_snow
        Condition.THUNDER -> R.drawable.ic_w_thunder
    }

    private fun labelFor(c: Condition): Int = when (c) {
        Condition.CLEAR -> R.string.cond_clear
        Condition.PARTLY_CLOUDY -> R.string.cond_partly_cloudy
        Condition.CLOUDY -> R.string.cond_cloudy
        Condition.FOG -> R.string.cond_fog
        Condition.DRIZZLE -> R.string.cond_drizzle
        Condition.RAIN -> R.string.cond_rain
        Condition.SNOW -> R.string.cond_snow
        Condition.THUNDER -> R.string.cond_thunder
    }
}
