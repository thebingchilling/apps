package app.nowbar.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.text.SpannableString
import android.text.Spanned
import android.text.style.StrikethroughSpan
import android.widget.RemoteViews
import app.nowbar.R
import app.nowbar.config.TodoActivity
import app.nowbar.core.Contrast
import app.nowbar.core.TextColorMode
import app.nowbar.core.TextTone
import app.nowbar.data.TodoStore

class TodoWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, mgr: AppWidgetManager, ids: IntArray) {
        ids.forEach { TodoRenderer.update(context, mgr, it) }
    }

    override fun onDeleted(context: Context, ids: IntArray) = TodoStore.delete(context, ids)
}

/** Not exported: a tick can only come from the widget's own rows. */
class TodoTapReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        val task = intent.getLongExtra(EXTRA_TASK, -1)
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID || task < 0) return
        TodoStore.save(context, id, TodoStore.load(context, id).toggled(task))
        TodoRenderer.update(context, AppWidgetManager.getInstance(context), id)
    }

    companion object {
        const val EXTRA_TASK = "app.nowbar.extra.TASK"
    }
}

object TodoRenderer {
    private const val MAX_ROWS = 100

    fun update(context: Context, mgr: AppWidgetManager, id: Int) {
        val list = TodoStore.load(context, id)
        val sample = WallpaperContrast.sample(context)
        val day = Contrast.pickTone(TextColorMode.AUTO, sample, nightMode = false)
        val night = Contrast.pickTone(TextColorMode.AUTO, sample, nightMode = true)
        val (layout, itemLayout) = when {
            day == night && day == TextTone.DARK -> R.layout.todo_dark to R.layout.todo_item_dark
            day != night && day == TextTone.DARK -> R.layout.todo_auto to R.layout.todo_item_auto
            else -> R.layout.todo_light to R.layout.todo_item_light
        }
        fun color(rv: RemoteViews, view: Int, alpha: Float) = rv.setColorInt(
            view, "setTextColor", WidgetRenderer.toneColor(day, alpha), WidgetRenderer.toneColor(night, alpha),
        )
        fun tint(rv: RemoteViews, view: Int, alpha: Float) = rv.setColorInt(
            view, "setColorFilter", WidgetRenderer.toneColor(day, alpha), WidgetRenderer.toneColor(night, alpha),
        )

        val rv = RemoteViews(context.packageName, layout)
        rv.setTextViewText(R.id.todo_title, list.title.ifBlank { context.getString(R.string.todo_default_title) })
        color(rv, R.id.todo_title, 0.8f)
        tint(rv, R.id.todo_add, 0.8f)
        color(rv, R.id.todo_empty, 0.7f)
        rv.setOnClickPendingIntent(
            R.id.todo_add,
            PendingIntent.getActivity(
                context, id, TodoActivity.intent(context, id, add = true),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            ),
        )

        val items = RemoteViews.RemoteCollectionItems.Builder().setHasStableIds(true).setViewTypeCount(1)
        // The whole collection goes to the launcher in one binder call, which has a hard size limit.
        list.ordered.take(MAX_ROWS).forEach { task ->
            val row = RemoteViews(context.packageName, itemLayout)
            val text = if (!task.done) task.text else SpannableString(task.text).apply {
                setSpan(StrikethroughSpan(), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            row.setTextViewText(R.id.todo_text, text)
            row.setImageViewResource(R.id.todo_check, if (task.done) R.drawable.ic_task_done else R.drawable.ic_task_open)
            color(row, R.id.todo_text, if (task.done) 0.5f else 1f)
            tint(row, R.id.todo_check, if (task.done) 0.5f else 0.8f)
            row.setOnClickFillInIntent(R.id.todo_item, Intent().putExtra(TodoTapReceiver.EXTRA_TASK, task.id))
            items.addItem(task.id, row)
        }
        rv.setRemoteAdapter(R.id.todo_list, items.build())
        rv.setEmptyView(R.id.todo_list, R.id.todo_empty)
        // Mutable so each row can fill in its task id; the explicit component keeps it ours.
        rv.setPendingIntentTemplate(
            R.id.todo_list,
            PendingIntent.getBroadcast(
                context, id,
                Intent(context, TodoTapReceiver::class.java).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id),
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            ),
        )
        mgr.updateAppWidget(id, rv)
    }
}
