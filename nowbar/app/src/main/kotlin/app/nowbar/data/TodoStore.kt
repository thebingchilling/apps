package app.nowbar.data

import android.content.Context
import androidx.core.content.edit
import app.nowbar.core.Task
import app.nowbar.core.TodoList
import org.json.JSONArray
import org.json.JSONObject

object TodoStore {
    private const val FILE = "nowbar_todo"

    fun load(context: Context, widgetId: Int): TodoList =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(widgetId.toString(), null)
            ?.let { runCatching { decode(it) }.getOrNull() } ?: TodoList()

    fun save(context: Context, widgetId: Int, list: TodoList) =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit { putString(widgetId.toString(), encode(list)) }

    fun delete(context: Context, widgetIds: IntArray) =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit { widgetIds.forEach { remove(it.toString()) } }

    private fun encode(list: TodoList): String = JSONObject().apply {
        put("title", list.title)
        put("tasks", JSONArray().apply {
            list.tasks.forEach { put(JSONObject().put("id", it.id).put("text", it.text).put("done", it.done)) }
        })
    }.toString()

    private fun decode(json: String): TodoList {
        val o = JSONObject(json)
        val tasks = o.getJSONArray("tasks")
        return TodoList(
            title = o.optString("title"),
            tasks = (0 until tasks.length()).map { i ->
                tasks.getJSONObject(i).let { Task(it.getLong("id"), it.getString("text"), it.optBoolean("done")) }
            },
        )
    }
}
