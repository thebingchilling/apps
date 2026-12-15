package app.nowbar.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.provider.AlarmClock
import android.text.format.DateFormat
import android.util.SizeF
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import app.nowbar.R
import app.nowbar.config.ConfigActivity
import app.nowbar.core.Condition
import app.nowbar.core.Contrast
import app.nowbar.core.ForecastResolver
import app.nowbar.core.LayoutPlan
import app.nowbar.core.Quality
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

/**
 * Builds the widget's RemoteViews. Everything that ticks (time, seconds, date, home time) is a
 * TextClock, so the launcher keeps it current without waking the app. One RemoteViews is built
 * per size the launcher reports, each with its own type scale.
 */
object WidgetRenderer {

    /** Hierarchy levels: time, temperature, date/city, home time. */
    private const val ALPHA_L1 = 1.0f
    private const val ALPHA_L2 = 1.0f
    private const val ALPHA_L3 = 0.8f
    private const val ALPHA_L4 = 0.7f

    private const val WHITE = 0xFFFFFFFF.toInt()
    private const val BLACK = 0xFF1A1A1A.toInt()

    /** Everything that doesn't depend on the size, worked out once per update. */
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
        val condition: String?,
        val city: String?,
        val hiLo: String?,
        val homeZone: String?,
        val homePattern12: String,
        val homePattern24: String,
        val homeSample: String?,
        val homeLabel: String?,
    )

    fun build(context: Context, widgetId: Int, settings: WidgetSettings, sizes: List<SizeF>): RemoteViews {
        val content = content(context, settings, System.currentTimeMillis())
        if (sizes.size == 1) return buildFor(context, widgetId, content, sizes[0])
        return RemoteViews(sizes.associateWith { buildFor(context, widgetId, content, it) })
    }

    // ------------------------------------------------------------------------------------

    private fun content(context: Context, s: WidgetSettings, now: Long): Content {
        val locale = Locale.getDefault()
        val sample = WallpaperContrast.sample(context)
        val dayTone = Contrast.pickTone(s.textColor, sample, nightMode = false)
        val nightTone = Contrast.pickTone(s.textColor, sample, nightMode = true)

        // Date: a ladder of formats to fall back through when space is short.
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
        // Width samples: the longer of today and tomorrow, so midnight can't overflow it.
        val dateSamples = datePatterns.map { p ->
            val f = runCatching { SimpleDateFormat(p, locale) }.getOrNull()
            if (f == null) p else {
                val today = f.format(Date(now))
                val tomorrow = f.format(Date(now + 86_400_000L))
                if (today.length >= tomorrow.length) today else tomorrow
            }
        }

        val (time12, time24) = when (s.timeFormat) {
            TimeFormat.SYSTEM -> "h:mm" to "HH:mm"
            TimeFormat.H12 -> "h:mm" to "h:mm"
            TimeFormat.H24 -> "HH:mm" to "HH:mm"
        }

        // Weather, resolved from cache (no network here).
        val forecast = ForecastCache.load(context, s.locationKey)
        val deviceFix = if (s.locationKey == WidgetSettings.DEVICE_KEY) TravelStore.latest(context)?.point else null
        val reading = ForecastResolver.resolve(forecast, now, deviceFix)
        val cond = reading.code?.let { WeatherCodes.condition(it) }
        val city = if (!s.showCity) null else {
            if (s.locationMode == LocationMode.FIXED) s.fixedPlace?.name ?: forecast?.place else forecast?.place
        }?.takeIf { it.isNotBlank() }
        val fetchedToday = forecast != null &&
            Instant.ofEpochMilli(forecast.fetchedAtMs).atZone(ZoneId.systemDefault()).toLocalDate() ==
            Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate()
        val hiLo = if (s.showHiLo && fetchedToday && reading.quality != Quality.MISSING &&
            forecast?.todayMaxC != null && forecast.todayMinC != null
        ) {
            context.getString(
                R.string.hi_lo,
                ForecastResolver.convert(forecast.todayMaxC, s.tempUnit),
                ForecastResolver.convert(forecast.todayMinC, s.tempUnit),
            )
        } else null

        // Home time: hidden when off, invalid, or (optionally) the same offset as here.
        val homeZone = s.homeZoneId?.takeIf { s.homeEnabled }?.let { id ->
            runCatching { ZoneId.of(id) }.getOrNull()
        }?.takeIf { zone ->
            val instant = Instant.ofEpochMilli(now)
            !s.hideHomeWhenSame ||
                zone.rules.getOffset(instant) != ZoneId.systemDefault().rules.getOffset(instant)
        }
        val (home12, home24) = when (s.timeFormat) {
            TimeFormat.SYSTEM -> "h:mm EEE" to "HH:mm EEE"
            TimeFormat.H12 -> "h:mm EEE" to "h:mm EEE"
            TimeFormat.H24 -> "HH:mm EEE" to "HH:mm EEE"
        }
        val homeLabel = homeZone?.let { z ->
            s.homeLabel.ifBlank { z.id.substringAfterLast('/').replace('_', ' ') }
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
            condition = cond?.takeIf { s.showCondition }?.let { context.getString(labelFor(it)) },
            city = city,
            hiLo = hiLo,
            homeZone = homeZone?.id,
            homePattern12 = home12,
            homePattern24 = home24,
            homeSample = homeZone?.let { "00:00 Wed" },
            homeLabel = homeLabel,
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
                dateLadder = c.dateSamples,
                tempText = c.tempText,
                city = c.city,
                condition = c.condition,
                hiLo = c.hiLo,
                homeTime = c.homeSample,
                homeLabel = c.homeLabel,
            ),
        )

        val rv = RemoteViews(context.packageName, layoutFor(s.shadow, c.dayTone, c.nightTone))
        val density = context.resources.displayMetrics.density
        fun px(dp: Float) = (dp * density).roundToInt()

        // Spacing
        rv.setViewPadding(R.id.root, px(plan.hPadDp), px(plan.vPadDp), px(plan.hPadDp), px(plan.vPadDp))
        rv.setViewLayoutMargin(R.id.weather_group, RemoteViews.MARGIN_START, plan.colGapDp, TypedValue.COMPLEX_UNIT_DIP)
        rv.setViewLayoutMargin(R.id.home_group, RemoteViews.MARGIN_START, plan.colGapDp, TypedValue.COMPLEX_UNIT_DIP)
        listOf(R.id.cond_line, R.id.hilo, R.id.row_bottom).forEach {
            rv.setViewLayoutMargin(it, RemoteViews.MARGIN_TOP, plan.rowGapDp, TypedValue.COMPLEX_UNIT_DIP)
        }

        // Level 1: time (+ optional seconds)
        rv.setCharSequence(R.id.time, "setFormat12Hour", c.timePattern12)
        rv.setCharSequence(R.id.time, "setFormat24Hour", c.timePattern24)
        rv.setTextViewTextSize(R.id.time, TypedValue.COMPLEX_UNIT_SP, plan.timeSp)
        color(rv, R.id.time, c, ALPHA_L1)
        if (s.showSeconds) {
            rv.setViewVisibility(R.id.seconds, View.VISIBLE)
            rv.setTextViewTextSize(R.id.seconds, TypedValue.COMPLEX_UNIT_SP, plan.secondsSp)
            rv.setViewLayoutMargin(R.id.seconds, RemoteViews.MARGIN_START, 0.15f * plan.timeSp, TypedValue.COMPLEX_UNIT_DIP)
            color(rv, R.id.seconds, c, ALPHA_L3)
        } else {
            rv.setViewVisibility(R.id.seconds, View.GONE)
        }

        // Level 3: date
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

        // Level 2: weather icon + temperature
        if (c.iconRes != null) {
            rv.setViewVisibility(R.id.weather_icon, View.VISIBLE)
            rv.setImageViewResource(R.id.weather_icon, c.iconRes)
            rv.setViewLayoutWidth(R.id.weather_icon, plan.iconDp, TypedValue.COMPLEX_UNIT_DIP)
            rv.setViewLayoutHeight(R.id.weather_icon, plan.iconDp, TypedValue.COMPLEX_UNIT_DIP)
            rv.setViewLayoutMargin(R.id.weather_icon, RemoteViews.MARGIN_END, 0.12f * plan.timeSp, TypedValue.COMPLEX_UNIT_DIP)
            tint(rv, R.id.weather_icon, c, ALPHA_L2)
        } else {
            rv.setViewVisibility(R.id.weather_icon, View.GONE)
        }
        rv.setTextViewText(R.id.temp, c.tempText)
        rv.setTextViewTextSize(R.id.temp, TypedValue.COMPLEX_UNIT_SP, plan.tempSp)
        color(rv, R.id.temp, c, ALPHA_L2)

        // Level 3: condition / city. One row: next to the temperature. Tall: own line.
        val condCity = listOfNotNull(c.condition?.takeIf { plan.showCondition }, plan.city).joinToString(" · ")
        val inline = !plan.tall && condCity.isNotEmpty()
        val ownLine = plan.tall && condCity.isNotEmpty()
        rv.setViewVisibility(R.id.city, if (inline) View.VISIBLE else View.GONE)
        rv.setViewVisibility(R.id.cond_line, if (ownLine) View.VISIBLE else View.GONE)
        if (inline) {
            rv.setTextViewText(R.id.city, condCity)
            rv.setTextViewTextSize(R.id.city, TypedValue.COMPLEX_UNIT_SP, plan.smallSp)
            rv.setViewLayoutMargin(R.id.city, RemoteViews.MARGIN_START, 0.25f * plan.timeSp, TypedValue.COMPLEX_UNIT_DIP)
            color(rv, R.id.city, c, ALPHA_L3)
        }
        if (ownLine) {
            rv.setTextViewText(R.id.cond_line, condCity)
            rv.setTextViewTextSize(R.id.cond_line, TypedValue.COMPLEX_UNIT_SP, plan.smallSp)
            color(rv, R.id.cond_line, c, ALPHA_L3)
        }

        // Level 3: high / low (tall only)
        if (plan.showHiLo && c.hiLo != null) {
            rv.setViewVisibility(R.id.hilo, View.VISIBLE)
            rv.setTextViewText(R.id.hilo, c.hiLo)
            rv.setTextViewTextSize(R.id.hilo, TypedValue.COMPLEX_UNIT_SP, plan.smallSp)
            color(rv, R.id.hilo, c, ALPHA_L3)
        } else {
            rv.setViewVisibility(R.id.hilo, View.GONE)
        }

        // Level 4: home time
        if (plan.showHome && c.homeZone != null) {
            rv.setViewVisibility(R.id.home_group, View.VISIBLE)
            rv.setString(R.id.home_time, "setTimeZone", c.homeZone)
            rv.setCharSequence(R.id.home_time, "setFormat12Hour", c.homePattern12)
            rv.setCharSequence(R.id.home_time, "setFormat24Hour", c.homePattern24)
            rv.setTextViewTextSize(R.id.home_time, TypedValue.COMPLEX_UNIT_SP, plan.homeSp)
            color(rv, R.id.home_time, c, ALPHA_L4)
            rv.setViewLayoutWidth(R.id.home_icon, plan.homeIconDp, TypedValue.COMPLEX_UNIT_DIP)
            rv.setViewLayoutHeight(R.id.home_icon, plan.homeIconDp, TypedValue.COMPLEX_UNIT_DIP)
            rv.setViewLayoutMargin(R.id.home_icon, RemoteViews.MARGIN_END, 0.12f * plan.timeSp, TypedValue.COMPLEX_UNIT_DIP)
            tint(rv, R.id.home_icon, c, ALPHA_L4)
            if (plan.showHomeLabel && c.homeLabel != null) {
                rv.setViewVisibility(R.id.home_label, View.VISIBLE)
                rv.setTextViewText(R.id.home_label, c.homeLabel)
                rv.setTextViewTextSize(R.id.home_label, TypedValue.COMPLEX_UNIT_SP, plan.homeSp)
                rv.setViewLayoutMargin(R.id.home_label, RemoteViews.MARGIN_START, 0.15f * plan.timeSp, TypedValue.COMPLEX_UNIT_DIP)
                color(rv, R.id.home_label, c, ALPHA_L4)
            } else {
                rv.setViewVisibility(R.id.home_label, View.GONE)
            }
        } else {
            rv.setViewVisibility(R.id.home_group, View.GONE)
        }

        // Taps
        rv.setOnClickPendingIntent(R.id.time_group, activity(context, widgetId * 4, Intent(AlarmClock.ACTION_SHOW_ALARMS)))
        rv.setOnClickPendingIntent(
            R.id.date,
            activity(context, widgetId * 4 + 1, Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALENDAR)),
        )
        val refresh = PendingIntent.getBroadcast(
            context, widgetId,
            Intent(context, NowbarWidgetProvider::class.java).setAction(NowbarWidgetProvider.ACTION_REFRESH),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        listOf(R.id.weather_group, R.id.cond_line, R.id.hilo).forEach { rv.setOnClickPendingIntent(it, refresh) }
        rv.setOnClickPendingIntent(
            R.id.home_group,
            activity(
                context, widgetId * 4 + 2,
                Intent(context, ConfigActivity::class.java)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            ),
        )
        return rv
    }

    private fun activity(context: Context, requestCode: Int, intent: Intent): PendingIntent =
        PendingIntent.getActivity(
            context, requestCode, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    /** Text colour for both light and dark mode; the launcher picks the right one instantly. */
    private fun color(rv: RemoteViews, id: Int, c: Content, alpha: Float) =
        rv.setColorInt(id, "setTextColor", toneColor(c.dayTone, alpha), toneColor(c.nightTone, alpha))

    private fun tint(rv: RemoteViews, id: Int, c: Content, alpha: Float) =
        rv.setColorInt(id, "setColorFilter", toneColor(c.dayTone, alpha), toneColor(c.nightTone, alpha))

    fun toneColor(tone: TextTone, alpha: Float): Int {
        val base = if (tone == TextTone.LIGHT) WHITE else BLACK
        val a = (alpha * 255).roundToInt().coerceIn(0, 255)
        return (a shl 24) or (base and 0x00FFFFFF)
    }

    /**
     * Shadows can only be set in XML, so there is one layout per tone and strength (generated by
     * tools/gen_widget_layouts.py). "auto" layouts switch shadow colour with dark mode, for when
     * the text is black in light mode and white in dark mode.
     */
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
