package app.nowbar.widget

import android.app.Activity
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.SpannableString
import android.text.Spanned
import android.text.style.StrikethroughSpan
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import app.nowbar.R
import app.nowbar.config.TodoActivity
import app.nowbar.core.Contrast
import app.nowbar.core.TextTone
import app.nowbar.data.SettingsStore
import app.nowbar.data.ShadowStrength
import app.nowbar.data.TodoStore

class TodoWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, mgr: AppWidgetManager, ids: IntArray) {
        ids.forEach { TodoRenderer.update(context, mgr, it) }
    }

    override fun onDeleted(context: Context, ids: IntArray) = TodoStore.delete(context, ids)
}

// A collection has one click template, and only an activity can open the edit bar; this one has no window.
class TodoTapActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        val task = intent.getLongExtra(EXTRA_TASK, -1)
        if (id != AppWidgetManager.INVALID_APPWIDGET_ID && task >= 0) {
            if (intent.getBooleanExtra(EXTRA_TICK, false)) {
                TodoStore.save(this, id, TodoStore.load(this, id).toggled(task))
                TodoRenderer.update(this, AppWidgetManager.getInstance(this), id)
            } else {
                startActivity(TodoActivity.editIntent(this, id, task))
            }
        }
        finish()
    }

    companion object {
        const val EXTRA_TASK = "app.nowbar.extra.TASK"
        const val EXTRA_TICK = "app.nowbar.extra.TICK"
    }
}

object TodoRenderer {
    private const val MAX_ROWS = 100
    private const val MAX_CHARS = 1_000
    private const val TITLE_SP = 13f
    private const val ITEM_SP = 15f

    fun updateAll(context: Context) {
        val mgr = AppWidgetManager.getInstance(context)
        mgr.getAppWidgetIds(ComponentName(context, TodoWidgetProvider::class.java)).forEach { update(context, mgr, it) }
    }

    fun update(context: Context, mgr: AppWidgetManager, id: Int) {
        val list = TodoStore.load(context, id)
        val settings = SettingsStore.load(context)
        val sample = WallpaperContrast.sample(context)
        val day = Contrast.pickTone(settings.textColor, sample, nightMode = false)
        val night = Contrast.pickTone(settings.textColor, sample, nightMode = true)
        val (layout, itemLayout) = layoutsFor(settings.shadow, day, night)
        val scale = settings.textSize.multiplier
        fun color(rv: RemoteViews, view: Int, alpha: Float) = rv.setColorInt(
            view, "setTextColor", WidgetRenderer.toneColor(day, alpha), WidgetRenderer.toneColor(night, alpha),
        )
        fun tint(rv: RemoteViews, view: Int, alpha: Float) = rv.setColorInt(
            view, "setColorFilter", WidgetRenderer.toneColor(day, alpha), WidgetRenderer.toneColor(night, alpha),
        )

        val rv = RemoteViews(context.packageName, layout)
        rv.setTextViewText(R.id.todo_title, list.title.ifBlank { context.getString(R.string.todo_default_title) }.take(MAX_CHARS))
        rv.setTextViewTextSize(R.id.todo_title, TypedValue.COMPLEX_UNIT_SP, TITLE_SP * scale)
        rv.setTextViewTextSize(R.id.todo_empty, TypedValue.COMPLEX_UNIT_SP, ITEM_SP * scale)
        color(rv, R.id.todo_title, 0.8f)
        tint(rv, R.id.todo_add, 0.8f)
        color(rv, R.id.todo_empty, 0.7f)
        rv.setOnClickPendingIntent(
            R.id.todo_add,
            PendingIntent.getActivity(
                context, id, TodoActivity.addIntent(context, id),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            ),
        )

        val items = RemoteViews.RemoteCollectionItems.Builder().setHasStableIds(true).setViewTypeCount(1)
        // The whole collection goes to the launcher in one binder call, which has a hard size limit.
        list.ordered.take(MAX_ROWS).forEach { task ->
            val row = RemoteViews(context.packageName, itemLayout)
            val shown = if (task.text.length > MAX_CHARS) task.text.take(MAX_CHARS) + "…" else task.text
            val text = if (!task.done) shown else SpannableString(shown).apply {
                setSpan(StrikethroughSpan(), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            row.setTextViewText(R.id.todo_text, text)
            row.setTextViewTextSize(R.id.todo_text, TypedValue.COMPLEX_UNIT_SP, ITEM_SP * scale)
            row.setViewVisibility(R.id.todo_check, View.VISIBLE)
            row.setImageViewResource(R.id.todo_check, if (task.done) R.drawable.ic_task_done else R.drawable.ic_task_open)
            color(row, R.id.todo_text, if (task.done) 0.5f else 1f)
            tint(row, R.id.todo_check, if (task.done) 0.5f else 0.8f)
            row.setContentDescription(
                R.id.todo_check,
                context.getString(if (task.done) R.string.todo_mark_open else R.string.todo_mark_done),
            )
            row.setOnClickFillInIntent(R.id.todo_item, Intent().putExtra(TodoTapActivity.EXTRA_TASK, task.id))
            row.setOnClickFillInIntent(
                R.id.todo_check,
                Intent().putExtra(TodoTapActivity.EXTRA_TASK, task.id).putExtra(TodoTapActivity.EXTRA_TICK, true),
            )
            items.addItem(task.id, row)
        }
        val hidden = list.tasks.size - MAX_ROWS
        if (hidden > 0) {
            val row = RemoteViews(context.packageName, itemLayout)
            row.setTextViewText(R.id.todo_text, context.getString(R.string.todo_more, hidden))
            row.setTextViewTextSize(R.id.todo_text, TypedValue.COMPLEX_UNIT_SP, ITEM_SP * scale)
            color(row, R.id.todo_text, 0.7f)
            row.setViewVisibility(R.id.todo_check, View.INVISIBLE)
            row.setOnClickFillInIntent(R.id.todo_item, Intent()) // clears the task a recycled row still has
            items.addItem(0, row)
        }
        rv.setRemoteAdapter(R.id.todo_list, items.build())
        rv.setEmptyView(R.id.todo_list, R.id.todo_empty)
        // Mutable so each row can fill in its task id; the explicit component keeps it ours.
        rv.setPendingIntentTemplate(
            R.id.todo_list,
            PendingIntent.getActivity(
                context, id,
                Intent(context, TodoTapActivity::class.java)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            ),
        )
        mgr.updateAppWidget(id, rv)
    }

    // Same tone choice as the bar's layoutFor; shadows and the scrollbar colour only come from XML.
    private fun layoutsFor(shadow: ShadowStrength, day: TextTone, night: TextTone): Pair<Int, Int> {
        val tone = when {
            day == night -> day
            day == TextTone.DARK -> null
            else -> TextTone.LIGHT
        }
        return when (tone) {
            TextTone.LIGHT -> when (shadow) {
                ShadowStrength.OFF -> R.layout.todo_light_off to R.layout.todo_item_light_off
                ShadowStrength.SUBTLE -> R.layout.todo_light_subtle to R.layout.todo_item_light_subtle
                ShadowStrength.STRONG -> R.layout.todo_light_strong to R.layout.todo_item_light_strong
            }
            TextTone.DARK -> when (shadow) {
                ShadowStrength.OFF -> R.layout.todo_dark_off to R.layout.todo_item_dark_off
                ShadowStrength.SUBTLE -> R.layout.todo_dark_subtle to R.layout.todo_item_dark_subtle
                ShadowStrength.STRONG -> R.layout.todo_dark_strong to R.layout.todo_item_dark_strong
            }
            null -> when (shadow) {
                ShadowStrength.OFF -> R.layout.todo_auto_off to R.layout.todo_item_auto_off
                ShadowStrength.SUBTLE -> R.layout.todo_auto_subtle to R.layout.todo_item_auto_subtle
                ShadowStrength.STRONG -> R.layout.todo_auto_strong to R.layout.todo_item_auto_strong
            }
        }
    }
}
