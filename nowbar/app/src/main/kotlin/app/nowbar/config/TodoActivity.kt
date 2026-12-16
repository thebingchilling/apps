package app.nowbar.config

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import app.nowbar.R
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
        val mode = when {
            intent.getBooleanExtra(EXTRA_ADD, false) -> Mode.Add
            intent.hasExtra(EXTRA_TASK) -> Mode.Edit(intent.getLongExtra(EXTRA_TASK, -1))
            else -> Mode.Settings
        }
        setContent {
            val ctx = LocalContext.current
            val scheme = if (isSystemInDarkTheme()) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
            MaterialTheme(colorScheme = scheme) {
                TodoPopup(id, mode) { finish() }
            }
        }
    }

    companion object {
        private const val EXTRA_ADD = "app.nowbar.extra.ADD"
        private const val EXTRA_TASK = "app.nowbar.extra.EDIT_TASK"

        fun addIntent(context: Context, widgetId: Int): Intent =
            base(context, widgetId).putExtra(EXTRA_ADD, true)

        fun editIntent(context: Context, widgetId: Int, taskId: Long): Intent =
            base(context, widgetId).putExtra(EXTRA_TASK, taskId)

        private fun base(context: Context, widgetId: Int) = Intent(context, TodoActivity::class.java)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}

private sealed interface Mode {
    data object Add : Mode
    data class Edit(val taskId: Long) : Mode
    data object Settings : Mode
}

@Composable
private fun TodoPopup(widgetId: Int, mode: Mode, onDone: () -> Unit) {
    val ctx = LocalContext.current
    var list by remember { mutableStateOf(TodoStore.load(ctx, widgetId)) }

    // Reloaded first: the widget may have ticked a task while this popup was open.
    fun commit(change: (TodoList) -> TodoList) {
        val next = change(TodoStore.load(ctx, widgetId))
        list = next
        TodoStore.save(ctx, widgetId, next)
        TodoRenderer.update(ctx, AppWidgetManager.getInstance(ctx), widgetId)
    }

    val initial = when (mode) {
        is Mode.Edit -> list.tasks.firstOrNull { it.id == mode.taskId }?.text
        Mode.Add -> ""
        Mode.Settings -> list.title
    }
    if (initial == null) {
        LaunchedEffect(Unit) { onDone() }
        return
    }
    var field by remember { mutableStateOf(TextFieldValue(initial, TextRange(initial.length))) }
    val text = field.text

    fun save() {
        when (mode) {
            Mode.Add -> commit { it.added(text) }
            is Mode.Edit -> if (text != initial) commit { it.edited(mode.taskId, text) }
            Mode.Settings -> if (text != list.title) commit { it.copy(title = text) }
        }
        onDone()
    }
    BackHandler(onBack = ::save)

    Box(
        Modifier.fillMaxSize()
            .background(Color.Black.copy(alpha = 0.25f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = ::save),
    ) {
        Bar {
            val focus = remember { FocusRequester() }
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextField(
                    value = field,
                    onValueChange = { field = it },
                    placeholder = { Text(if (mode == Mode.Settings) "List name" else "New task") },
                    singleLine = mode == Mode.Settings,
                    maxLines = if (mode == Mode.Settings) 1 else 6,
                    textStyle = MaterialTheme.typography.bodyLarge,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Sentences,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = {
                        if (mode == Mode.Add && text.isNotBlank()) {
                            commit { it.added(text) }
                            field = TextFieldValue("")
                        } else save()
                    }),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                    ),
                    modifier = Modifier.weight(1f).focusRequester(focus),
                )
                if (mode is Mode.Edit) {
                    IconButton(
                        onClick = {
                            commit { it.removed(mode.taskId) }
                            onDone()
                        },
                        colors = IconButtonDefaults.iconButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    ) {
                        Icon(painterResource(R.drawable.ic_bar_delete), contentDescription = "Delete")
                    }
                }
                FilledIconButton(onClick = ::save, enabled = mode == Mode.Settings || text.isNotBlank()) {
                    Icon(
                        painterResource(R.drawable.ic_bar_done),
                        contentDescription = if (mode is Mode.Edit) "Save" else "Done",
                    )
                }
            }
            if (mode == Mode.Settings && list.tasks.any { it.done }) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { commit { it.clearedDone() } }) { Text("Clear completed") }
                }
            }
            LaunchedEffect(Unit) { focus.requestFocus() }
        }
    }
}

@Composable
private fun BoxScope.Bar(content: @Composable () -> Unit) {
    Surface(
        Modifier.align(Alignment.BottomCenter)
            .navigationBarsPadding()
            .imePadding()
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 8.dp,
    ) {
        Column(Modifier.padding(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 4.dp)) { content() }
    }
}
