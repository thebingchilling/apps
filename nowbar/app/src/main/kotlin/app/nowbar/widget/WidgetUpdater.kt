package app.nowbar.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.util.SizeF
import androidx.core.os.BundleCompat
import app.nowbar.data.SettingsStore
import app.nowbar.data.WidgetSettings

object WidgetUpdater {
    fun widgetIds(context: Context): IntArray = AppWidgetManager.getInstance(context)
        .getAppWidgetIds(ComponentName(context, NowbarWidgetProvider::class.java))

    fun settings(context: Context, id: Int): WidgetSettings = SettingsStore.load(context, id)

    fun updateAll(context: Context) {
        val mgr = AppWidgetManager.getInstance(context)
        widgetIds(context).forEach { update(context, mgr, it) }
    }

    fun update(context: Context, mgr: AppWidgetManager, id: Int) {
        val views = WidgetRenderer.build(context, id, settings(context, id), sizes(mgr, id))
        mgr.updateAppWidget(id, views)
    }

    /** The sizes the launcher may show this widget at (portrait and landscape, usually). */
    private fun sizes(mgr: AppWidgetManager, id: Int): List<SizeF> {
        val opts = mgr.getAppWidgetOptions(id)
        val list = BundleCompat.getParcelableArrayList(opts, AppWidgetManager.OPTION_APPWIDGET_SIZES, SizeF::class.java)
        if (!list.isNullOrEmpty()) return list.distinct().take(16)
        val minW = opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)
        val maxW = opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH)
        val minH = opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT)
        val maxH = opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT)
        if (minW == 0 || minH == 0) return listOf(SizeF(290f, 80f))
        return listOf(SizeF(minW.toFloat(), maxH.toFloat()), SizeF(maxW.toFloat(), minH.toFloat())).distinct()
    }
}
