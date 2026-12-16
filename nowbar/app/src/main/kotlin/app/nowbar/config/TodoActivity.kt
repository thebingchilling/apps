package app.nowbar.config

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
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
        val start = when {
            intent.getBooleanExtra(EXTRA_ADD, false) -> Popup.Add
            intent.hasExtra(EXTRA_TASK) -> Popup.Menu(intent.getLongExtra(EXTRA_TASK, -1), intent.sourceBounds)
            else -> Popup.Settings
        }
        setContent {
            val ctx = LocalContext.current
            val scheme = if (isSystemInDarkTheme()) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
            MaterialTheme(colorScheme = scheme) {
                TodoPopup(id, start) { finish() }
            }
        }
    }

    companion object {
        private const val EXTRA_ADD = "app.nowbar.extra.ADD"
        private const val EXTRA_TASK = "app.nowbar.extra.MENU_TASK"

        fun addIntent(context: Context, widgetId: Int): Intent =
            base(context, widgetId).putExtra(EXTRA_ADD, true)

        fun menuIntent(context: Context, widgetId: Int, taskId: Long, bounds: Rect?): Intent =
            base(context, widgetId).putExtra(EXTRA_TASK, taskId).apply { sourceBounds = bounds }

        private fun base(context: Context, widgetId: Int) = Intent(context, TodoActivity::class.java)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}

private sealed interface Popup {
    data object Add : Popup
    data class Menu(val taskId: Long, val anchor: Rect?) : Popup
    data class Edit(val taskId: Long) : Popup
    data object Settings : Popup
}

@Composable
private fun TodoPopup(widgetId: Int, start: Popup, onDone: () -> Unit) {
    val ctx = LocalContext.current
    var popup by remember { mutableStateOf(start) }
    var list by remember { mutableStateOf(TodoStore.load(ctx, widgetId)) }

    // Reloaded first: the widget may have ticked a task while this popup was open.
    fun commit(change: (TodoList) -> TodoList) {
        val next = change(TodoStore.load(ctx, widgetId))
        list = next
        TodoStore.save(ctx, widgetId, next)
        TodoRenderer.update(ctx, AppWidgetManager.getInstance(ctx), widgetId)
    }

    var draft by remember { mutableStateOf("") }
    var title by remember { mutableStateOf(list.title) }
    fun close() {
        when (val p = popup) {
            Popup.Add -> commit { it.added(draft) }
            is Popup.Edit -> commit { it.edited(p.taskId, draft) }
            Popup.Settings -> if (title != list.title) commit { it.copy(title = title) }
            is Popup.Menu -> Unit
        }
        onDone()
    }
    BackHandler(onBack = ::close)

    Box(
        Modifier.fillMaxSize()
            .background(Color.Black.copy(alpha = 0.2f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = ::close),
    ) {
        val card = Modifier.clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
        when (val p = popup) {
            is Popup.Menu -> {
                val task = list.tasks.firstOrNull { it.id == p.taskId }
                if (task == null) {
                    LaunchedEffect(Unit) { onDone() }
                    return@Box
                }
                Surface(
                    Modifier.anchoredTo(p.anchor).then(card).width(180.dp),
                    shape = RoundedCornerShape(16.dp),
                    tonalElevation = 3.dp,
                    shadowElevation = 6.dp,
                ) {
                    Column(Modifier.padding(vertical = 6.dp)) {
                        MenuItem("Edit") {
                            draft = task.text
                            popup = Popup.Edit(task.id)
                        }
                        MenuItem("Delete") {
                            commit { it.removed(task.id) }
                            onDone()
                        }
                    }
                }
            }
            Popup.Add, is Popup.Edit -> FieldCard(card) {
                val focus = remember { FocusRequester() }
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    placeholder = { Text("Add a task") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = {
                        if (popup == Popup.Add && draft.isNotBlank()) {
                            commit { it.added(draft) }
                            draft = ""
                        } else close()
                    }),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
                LaunchedEffect(Unit) { focus.requestFocus() }
            }
            Popup.Settings -> FieldCard(card) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("List name") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { close() }),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (list.tasks.any { it.done }) {
                    MenuItem("Clear completed") { commit { it.clearedDone() } }
                }
            }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.BoxScope.FieldCard(
    modifier: Modifier,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier.align(Alignment.BottomCenter).navigationBarsPadding().imePadding().fillMaxWidth().padding(12.dp),
        shape = RoundedCornerShape(24.dp),
        tonalElevation = 3.dp,
        shadowElevation = 6.dp,
    ) {
        Column(Modifier.padding(12.dp)) { content() }
    }
}

@Composable
private fun MenuItem(label: String, onClick: () -> Unit) {
    Text(
        label,
        style = MaterialTheme.typography.bodyLarge,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 14.dp),
    )
}

// Bounds are screen pixels, valid here because this window is full-screen; some launchers send none.
private fun Modifier.anchoredTo(anchor: Rect?): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(Constraints())
    val w = constraints.maxWidth
    val h = constraints.maxHeight
    layout(w, h) {
        if (anchor == null) {
            placeable.place((w - placeable.width) / 2, (h - placeable.height) / 2)
        } else {
            val x = anchor.left.coerceIn(0, (w - placeable.width).coerceAtLeast(0))
            val y = if (anchor.bottom + placeable.height <= h) anchor.bottom else anchor.top - placeable.height
            placeable.place(x, y.coerceIn(0, (h - placeable.height).coerceAtLeast(0)))
        }
    }
}
