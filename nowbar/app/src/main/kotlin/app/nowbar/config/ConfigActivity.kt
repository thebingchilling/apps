package app.nowbar.config

import android.Manifest
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.util.SizeF
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.nowbar.R
import app.nowbar.core.TempUnit
import app.nowbar.core.TextColorMode
import app.nowbar.core.TodoList
import app.nowbar.data.DateStyle
import app.nowbar.data.FixedPlace
import app.nowbar.data.LocationMode
import app.nowbar.data.LocationTracker
import app.nowbar.data.OpenMeteo
import app.nowbar.data.SettingsStore
import app.nowbar.data.ShadowStrength
import app.nowbar.data.TextSize
import app.nowbar.data.TimeFormat
import app.nowbar.data.TodoStore
import app.nowbar.data.WidgetSettings
import app.nowbar.widget.NowbarWidgetProvider
import app.nowbar.widget.TodoRenderer
import app.nowbar.widget.TodoWidgetProvider
import app.nowbar.widget.WidgetRenderer
import app.nowbar.widget.WidgetUpdater
import app.nowbar.work.RefreshWorker
import app.nowbar.work.Scheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId

class ConfigActivity : ComponentActivity() {
    private var resumeTick by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val id = intent?.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            ?: AppWidgetManager.INVALID_APPWIDGET_ID
        val provider = AppWidgetManager.getInstance(this).getAppWidgetInfo(id)?.provider
        val kind = provider?.className.takeIf { provider?.packageName == packageName }
        val isBar = kind == NowbarWidgetProvider::class.java.name
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID || (!isBar && kind != TodoWidgetProvider::class.java.name)) {
            finish()
            return
        }
        setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))
        setContent {
            val ctx = LocalContext.current
            val scheme = if (isSystemInDarkTheme()) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
            MaterialTheme(colorScheme = scheme) {
                SettingsScreen(id, isBar, resumeTick) { finish() }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        resumeTick++ // re-check permissions / battery after returning from system settings
    }

    override fun onStop() {
        super.onStop()
        if (WidgetUpdater.widgetIds(this).isNotEmpty()) {
            Scheduler.ensureBackup(this)
            Scheduler.refreshNow(this, RefreshWorker.SETTINGS)
        }
    }
}

@Composable
private fun SettingsScreen(widgetId: Int, isBar: Boolean, resumeTick: Int, onDone: () -> Unit) {
    val ctx = LocalContext.current
    var s by remember { mutableStateOf(SettingsStore.load(ctx)) }
    var dialog by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(s) {
        SettingsStore.save(ctx, s)
        WidgetUpdater.updateAll(ctx)
        TodoRenderer.updateAll(ctx)
    }

    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        WidgetPreview(widgetId.takeIf { isBar }, s, resumeTick)
        Surface(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        ) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
                if (!isBar) TodoListSettings(widgetId)

                Header("Time")
                Choice(
                    "Format",
                    listOf(TimeFormat.SYSTEM to "System", TimeFormat.H12 to "12h", TimeFormat.H24 to "24h"),
                    s.timeFormat,
                ) { s = s.copy(timeFormat = it) }
                Toggle("Seconds", s.showSeconds) { s = s.copy(showSeconds = it) }

                Header("Date")
                Choice(
                    "Format",
                    listOf(
                        DateStyle.FULL to "Full", DateStyle.LONG to "Long", DateStyle.MEDIUM to "Medium",
                        DateStyle.SHORT to "Short", DateStyle.CUSTOM to "Custom", DateStyle.HIDDEN to "Off",
                    ),
                    s.dateStyle,
                ) { s = s.copy(dateStyle = it) }
                if (s.dateStyle == DateStyle.CUSTOM) {
                    OutlinedTextField(
                        value = s.customDatePattern,
                        onValueChange = { s = s.copy(customDatePattern = it) },
                        label = { Text("Pattern, e.g. EEE d MMM") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    )
                }

                Header("Weather")
                Choice(
                    "Location",
                    listOf(LocationMode.DEVICE to "Where I am", LocationMode.FIXED to "Fixed place"),
                    s.locationMode,
                ) { s = s.copy(locationMode = it) }
                if (s.locationMode == LocationMode.FIXED) {
                    Action("Place", s.fixedPlace?.name ?: "Choose…") { dialog = "place" }
                } else {
                    LocationAccess(resumeTick)
                }
                Choice("Unit", listOf(TempUnit.CELSIUS to "°C", TempUnit.FAHRENHEIT to "°F"), s.tempUnit) {
                    s = s.copy(tempUnit = it)
                }
                Toggle("Place name", s.showCity) { s = s.copy(showCity = it) }

                Header("Home time")
                Toggle("Show home time", s.homeEnabled) { s = s.copy(homeEnabled = it) }
                if (s.homeEnabled) {
                    Action("Time zone", s.homeZoneId?.let { zoneLabel(it) } ?: "Choose…") { dialog = "zone" }
                    Toggle("Hide when I'm in the same time zone", s.hideHomeWhenSame) {
                        s = s.copy(hideHomeWhenSame = it)
                    }
                }

                Header("Look")
                Choice(
                    "Text colour",
                    listOf(
                        TextColorMode.AUTO to "Auto", TextColorMode.WHITE to "White",
                        TextColorMode.BLACK to "Black", TextColorMode.FOLLOW_DARK_MODE to "Dark mode",
                    ),
                    s.textColor,
                ) { s = s.copy(textColor = it) }
                Choice(
                    "Shadow",
                    listOf(ShadowStrength.OFF to "Off", ShadowStrength.SUBTLE to "Subtle", ShadowStrength.STRONG to "Strong"),
                    s.shadow,
                ) { s = s.copy(shadow = it) }
                Choice(
                    "Text size",
                    listOf(TextSize.COMPACT to "Compact", TextSize.DEFAULT to "Default", TextSize.LARGE to "Large"),
                    s.textSize,
                ) { s = s.copy(textSize = it) }

                BatteryStatus(resumeTick)

                Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDone) { Text("Done") }
                }
            }
        }
    }

    when (dialog) {
        "zone" -> ZonePicker(onDismiss = { dialog = null }) { s = s.copy(homeZoneId = it); dialog = null }
        "place" -> PlacePicker(onDismiss = { dialog = null }) {
            s = s.copy(fixedPlace = it); dialog = null
        }
    }
}

@Composable
private fun WidgetPreview(widgetId: Int?, s: WidgetSettings, resumeTick: Int) {
    val ctx = LocalContext.current
    val opts = widgetId?.let { AppWidgetManager.getInstance(ctx).getAppWidgetOptions(it) }
    val w = opts?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)?.takeIf { it > 0 } ?: 290
    val h = opts?.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT)?.takeIf { it > 0 } ?: 80
    Box(Modifier.fillMaxWidth().padding(vertical = 24.dp), contentAlignment = Alignment.Center) {
        AndroidView(
            factory = { FrameLayout(it) },
            modifier = Modifier.size(w.dp, h.dp),
            update = { frame ->
                frame.tag = resumeTick // re-render after returning (wallpaper may have changed)
                frame.removeAllViews()
                runCatching {
                    val rv = WidgetRenderer.build(
                        frame.context, widgetId ?: AppWidgetManager.INVALID_APPWIDGET_ID, s,
                        listOf(SizeF(w.toFloat(), h.toFloat())),
                    )
                    frame.addView(rv.apply(frame.context, frame))
                }
            },
        )
    }
}

@Composable
private fun TodoListSettings(widgetId: Int) {
    val ctx = LocalContext.current
    var list by remember { mutableStateOf(TodoStore.load(ctx, widgetId)) }

    // Reloaded first: the widget may have ticked a task while settings were open.
    fun commit(change: (TodoList) -> TodoList) {
        list = change(TodoStore.load(ctx, widgetId))
        TodoStore.save(ctx, widgetId, list)
        TodoRenderer.update(ctx, AppWidgetManager.getInstance(ctx), widgetId)
    }

    Header("This list")
    OutlinedTextField(
        value = list.title,
        onValueChange = { name -> commit { it.copy(title = name) } },
        label = { Text("List name") },
        placeholder = { Text(stringResource(R.string.todo_default_title)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
    )
    val done = list.tasks.count { it.done }
    if (done > 0) {
        Action("Clear completed", if (done == 1) "1 ticked task" else "$done ticked tasks") {
            commit { it.clearedDone() }
        }
    }
}

@Composable
private fun LocationAccess(resumeTick: Int) {
    val ctx = LocalContext.current
    val activity = LocalActivity.current
    var tick by remember { mutableIntStateOf(0) }
    val askBackground = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { tick++ }
    val askLocation = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        val precise = LocationTracker.hasPreciseLocation(ctx)
        if (LocationTracker.hasLocation(ctx)) LocationTracker.start(ctx)
        if (result.values.any { it } && !LocationTracker.hasBackgroundLocation(ctx)) {
            askBackground.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        } else if (!precise && activity?.shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION) == false) {
            openAppDetails(ctx) // Android no longer shows its dialog once it's been refused twice
        }
        tick++
    }
    val ask = {
        askLocation.launch(
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
        )
    }
    val precise = remember(resumeTick, tick) { LocationTracker.hasPreciseLocation(ctx) }
    val granted = remember(resumeTick, tick) { LocationTracker.hasLocation(ctx) }
    val always = remember(resumeTick, tick) { LocationTracker.hasBackgroundLocation(ctx) }
    when {
        !granted -> Action("Location access", "Off. Tap to allow (precise shows the right suburb)") { ask() }
        !precise -> Action("Location access", "Approximate, so the area can be wrong. Tap to allow precise") { ask() }
        !always -> Action(
            "Location access",
            "Only while in use. To keep up while you travel, choose \"Allow all the time\"",
        ) { askBackground.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION) }
        else -> Action("Location access", "Allowed all the time (precise)") {}
    }
}

private fun openAppDetails(ctx: Context) = ctx.startActivity(
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null)),
)

@Composable
private fun BatteryStatus(resumeTick: Int) {
    val ctx = LocalContext.current
    val unrestricted = remember(resumeTick) {
        ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)
    }
    if (!unrestricted) {
        Header("Battery")
        Action(
            "Background refresh may be delayed",
            "Samsung can put the app to sleep. Tap, then Battery → Unrestricted. The clock is unaffected.",
        ) {
            openAppDetails(ctx)
        }
    }
}

@Composable
private fun ZonePicker(onDismiss: () -> Unit, onPick: (String) -> Unit) {
    var query by remember { mutableStateOf("") }
    val zones = remember {
        listOf("UTC") + ZoneId.getAvailableZoneIds()
            .filter { '/' in it && !it.startsWith("Etc/") && !it.startsWith("SystemV/") }
            .sorted()
    }
    val shown = zones.filter { zoneLabel(it).contains(query.trim(), ignoreCase = true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        title = { Text("Home time zone") },
        text = {
            Column {
                OutlinedTextField(query, { query = it }, label = { Text("Search") }, singleLine = true)
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(shown) { id ->
                        Text(
                            if (id == "UTC") id else "${zoneLabel(id)}  ·  ${offset(id)}",
                            Modifier.fillMaxWidth().clickable { onPick(id) }.padding(vertical = 10.dp),
                        )
                    }
                }
            }
        },
    )
}

@Composable
private fun PlacePicker(onDismiss: () -> Unit, onPick: (FixedPlace) -> Unit) {
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<OpenMeteo.Place>>(emptyList()) }
    var status by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                status = "Searching…"
                scope.launch {
                    val r = withContext(Dispatchers.IO) { runCatching { OpenMeteo.searchPlaces(query) } }
                    results = r.getOrDefault(emptyList())
                    status = when {
                        r.isFailure -> "Couldn't search (offline?)"
                        results.isEmpty() -> "No matches"
                        else -> ""
                    }
                }
            }) { Text("Search") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        title = { Text("Fixed place") },
        text = {
            Column {
                OutlinedTextField(query, { query = it }, label = { Text("City") }, singleLine = true)
                if (status.isNotEmpty()) Text(status, Modifier.padding(top = 8.dp))
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(results) { p ->
                        Column(
                            Modifier.fillMaxWidth()
                                .clickable { onPick(FixedPlace(p.name, p.lat, p.lon, p.region)) }
                                .padding(vertical = 8.dp),
                        ) {
                            Text(p.name)
                            Text(p.detail, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        },
    )
}

private fun zoneLabel(id: String) = id.replace('_', ' ')

private fun offset(id: String): String {
    val o = ZoneId.of(id).rules.getOffset(Instant.now())
    return if (o.totalSeconds == 0) "UTC" else "UTC${o.id}"
}

@Composable
private fun Header(text: String) = Text(
    text,
    style = MaterialTheme.typography.titleSmall,
    color = MaterialTheme.colorScheme.primary,
    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 4.dp),
)

@Composable
private fun <T> Choice(label: String, options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { (value, name) ->
                FilterChip(selected = value == selected, onClick = { onSelect(value) }, label = { Text(name) })
            }
        }
    }
}

@Composable
private fun Toggle(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun Action(title: String, value: String, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp)) {
        Text(title, style = MaterialTheme.typography.bodyMedium)
        Text(value, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
