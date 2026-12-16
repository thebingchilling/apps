package app.nowbar.config

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import app.nowbar.core.Task
import app.nowbar.core.TodoList
import app.nowbar.data.TodoStore
import app.nowbar.widget.TodoRenderer
import app.nowbar.widget.TodoWidgetProvider

class TodoActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val id = intent?.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            ?: AppWidgetManager.INVALID_APPWIDGET_ID
        val provider = AppWidgetManager.getInstance(this).getAppWidgetInfo(id)?.provider
        if (provider?.packageName != packageName || provider.className != TodoWidgetProvider::class.java.name) {
            finish()
            return
        }
        setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))
        val add = intent.getBooleanExtra(EXTRA_ADD, false)
        setContent {
            val ctx = LocalContext.current
            val scheme = if (isSystemInDarkTheme()) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
            MaterialTheme(colorScheme = scheme) {
                TodoScreen(id, add) { finish() }
            }
        }
    }

    companion object {
        private const val EXTRA_ADD = "app.nowbar.extra.ADD"

        fun intent(context: Context, widgetId: Int, add: Boolean): Intent =
            Intent(context, TodoActivity::class.java)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
                .putExtra(EXTRA_ADD, add)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}

@Composable
private fun TodoScreen(widgetId: Int, focusAdd: Boolean, onDone: () -> Unit) {
    val ctx = LocalContext.current
    var list by remember { mutableStateOf(TodoStore.load(ctx, widgetId)) }
    var title by remember { mutableStateOf(list.title) }
    var draft by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<Task?>(null) }
    val addFocus = remember { FocusRequester() }

    // Reloaded first: the widget may have ticked a task while this sheet was open.
    fun commit(change: (TodoList) -> TodoList) {
        val next = change(TodoStore.load(ctx, widgetId))
        list = next
        TodoStore.save(ctx, widgetId, next)
        TodoRenderer.update(ctx, AppWidgetManager.getInstance(ctx), widgetId)
    }
    fun saveTitle() {
        if (title != list.title) commit { it.copy(title = title) }
    }
    fun close() {
        saveTitle()
        commit { it.added(draft) }
        onDone()
    }
    LaunchedEffect(Unit) { if (focusAdd) addFocus.requestFocus() }
    BackHandler(onBack = ::close)

    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
        Spacer(Modifier.weight(0.25f).fillMaxWidth().clickable(onClick = ::close))
        Surface(Modifier.weight(1f).fillMaxWidth(), shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)) {
            Column(Modifier.padding(16.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("List name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().onFocusChanged { if (!it.isFocused) saveTitle() },
                )
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    label = { Text("Add a task") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = {
                        val text = draft
                        commit { it.added(text) }
                        draft = ""
                    }),
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp).focusRequester(addFocus),
                )
                LazyColumn(Modifier.weight(1f).padding(top = 8.dp)) {
                    items(list.ordered, key = { it.id }) { task ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = task.done, onCheckedChange = { commit { it.toggled(task.id) } })
                            Text(
                                task.text,
                                style = MaterialTheme.typography.bodyLarge,
                                textDecoration = if (task.done) TextDecoration.LineThrough else null,
                                modifier = Modifier.weight(1f).clickable { editing = task }.padding(vertical = 12.dp),
                            )
                        }
                    }
                }
                Row {
                    TextButton(onClick = { commit { it.clearedDone() } }, enabled = list.tasks.any { it.done }) {
                        Text("Clear completed")
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = ::close) { Text("Done") }
                }
            }
        }
    }

    editing?.let { task ->
        var text by remember(task.id) { mutableStateOf(task.text) }
        AlertDialog(
            onDismissRequest = { editing = null },
            text = { OutlinedTextField(value = text, onValueChange = { text = it }, singleLine = true) },
            confirmButton = {
                TextButton(onClick = {
                    commit { it.edited(task.id, text) }
                    editing = null
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = {
                    commit { it.removed(task.id) }
                    editing = null
                }) { Text("Delete") }
            },
        )
    }
}
