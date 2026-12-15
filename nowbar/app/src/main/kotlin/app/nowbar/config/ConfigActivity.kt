package app.nowbar.config

import android.Manifest
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.util.SizeF
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.nowbar.core.TempUnit
import app.nowbar.core.TextColorMode
import app.nowbar.data.DateStyle
import app.nowbar.data.FixedPlace
import app.nowbar.data.LocationMode
import app.nowbar.data.LocationTracker
import app.nowbar.data.OpenMeteo
import app.nowbar.data.SettingsStore
import app.nowbar.data.ShadowStrength
import app.nowbar.data.TextSize
import app.nowbar.data.TimeFormat
import app.nowbar.data.WidgetSettings
import app.nowbar.widget.WidgetRenderer
import app.nowbar.widget.WidgetUpdater
import app.nowbar.work.Scheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId

/**
 * The app's only screen: the widget's settings. Opened when the widget is placed, from the
 * widget's long-press menu ("Settings"), or by tapping the home time. There is no launcher icon.
 * The window is transparent over the wallpaper, so the preview shows exactly how it will look.
 */
class ConfigActivity : ComponentActivity() {
    private var resumeTick by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val id = intent?.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            ?: AppWidgetManager.INVALID_APPWIDGET_ID
        val ours = AppWidgetManager.getInstance(this).getAppWidgetInfo(id)?.provider?.packageName == packageName
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID || !ours) {
            finish()
            return
        }
        // Backing out still keeps the widget, with defaults.
        setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))
        setContent {
            val ctx = LocalContext.current
            val scheme = if (isSystemInDarkTheme()) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
            MaterialTheme(colorScheme = scheme) {
                SettingsScreen(id, resumeTick) { finish() }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        resumeTick++ // re-check permissions / battery after returning from system settings
    }

    override fun onStop() {
        super.onStop()
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        if (id != AppWidgetManager.INVALID_APPWIDGET_ID) {
            Scheduler.ensureBackup(this)
            Scheduler.refreshNow(this, "settings")
        }
    }
}

@Composable
private fun SettingsScreen(widgetId: Int, resumeTick: Int, onDone: () -> Unit) {
    val ctx = LocalContext.current
    var s by remember { mutableStateOf(SettingsStore.load(ctx, widgetId)) }
    var dialog by remember { mutableStateOf<String?>(null) }

    // Save and redraw the real widget on every change.
    LaunchedEffect(s) {
        SettingsStore.save(ctx, widgetId, s)
        WidgetUpdater.update(ctx, AppWidgetManager.getInstance(ctx), widgetId)
    }

    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        WidgetPreview(widgetId, s, resumeTick)
        Surface(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        ) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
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
                Toggle("Condition (when there's room)", s.showCondition) { s = s.copy(showCondition = it) }
                Toggle("High / low (taller sizes)", s.showHiLo) { s = s.copy(showHiLo = it) }

                Header("Home time")
                Toggle("Show home time", s.homeEnabled) { s = s.copy(homeEnabled = it) }
                if (s.homeEnabled) {
                    Action("Time zone", s.homeZoneId?.let { zoneLabel(it) } ?: "Choose…") { dialog = "zone" }
                    OutlinedTextField(
                        value = s.homeLabel,
                        onValueChange = { s = s.copy(homeLabel = it) },
                        label = { Text("Label (blank = city)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    )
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

/** The real widget, rendered from the same RemoteViews, over the real wallpaper. */
@Composable
private fun WidgetPreview(widgetId: Int, s: WidgetSettings, resumeTick: Int) {
    val ctx = LocalContext.current
    val opts = AppWidgetManager.getInstance(ctx).getAppWidgetOptions(widgetId)
    val w = opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH).takeIf { it > 0 } ?: 290
    val h = opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT).takeIf { it > 0 } ?: 80
    Box(Modifier.fillMaxWidth().padding(vertical = 24.dp), contentAlignment = Alignment.Center) {
        AndroidView(
            factory = { FrameLayout(it) },
            modifier = Modifier.size(w.dp, h.dp),
            update = { frame ->
                frame.tag = resumeTick // re-render after returning (wallpaper may have changed)
                frame.removeAllViews()
                runCatching {
                    val rv = WidgetRenderer.build(frame.context, widgetId, s, listOf(SizeF(w.toFloat(), h.toFloat())))
                    frame.addView(rv.apply(frame.context, frame))
                }
            },
        )
    }
}

@Composable
private fun LocationAccess(resumeTick: Int) {
    val ctx = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    val askBackground = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { tick++ }
    val askLocation = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) {
            LocationTracker.start(ctx)
            askBackground.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        }
        tick++
    }
    val granted = remember(resumeTick, tick) { LocationTracker.hasLocation(ctx) }
    val always = remember(resumeTick, tick) { LocationTracker.hasBackgroundLocation(ctx) }
    when {
        !granted -> Action("Location access", "Off. Tap to allow (approximate is enough)") {
            askLocation.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
        }
        !always -> Action(
            "Location access",
            "Only while in use. To keep up while you travel, choose \"Allow all the time\"",
        ) { askBackground.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION) }
        else -> Action("Location access", "Allowed all the time (approximate, no GPS)") {}
    }
}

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
            ctx.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null)),
            )
        }
    }
}

@Composable
private fun ZonePicker(onDismiss: () -> Unit, onPick: (String) -> Unit) {
    var query by remember { mutableStateOf("") }
    val zones = remember {
        ZoneId.getAvailableZoneIds()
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
                            "${zoneLabel(id)}  ·  ${offset(id)}",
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
                                .clickable { onPick(FixedPlace(p.name, p.lat, p.lon)) }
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

// ---- small building blocks ----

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
