package dev.deskcompat

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.*
import android.content.pm.PackageManager
import android.net.Uri
import android.os.*
import android.view.Gravity
import android.view.View
import android.webkit.*
import android.widget.*
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONObject
import java.io.File

class MainActivity : Activity(), Engine.Ui {
    lateinit var root: FrameLayout; private set
    private lateinit var engine: Engine; private val host get() = engine.host; private val linux get() = engine.linux; private lateinit var panel: ScrollView; private lateinit var column: LinearLayout; private lateinit var rows: LinearLayout; private lateinit var update: Row; private lateinit var always: Row; private lateinit var folder: Row; private lateinit var direct: Row; private lateinit var status: TextView; private lateinit var detail: TextView; private lateinit var go: Button; private lateinit var icon: ImageView; private lateinit var spin: ProgressBar
    private var url: String? = null; private var files: ValueCallback<Array<Uri>>? = null; private val asking = ArrayDeque<Pair<Array<String>, (Boolean) -> Unit>>()
    private val d get() = resources.displayMetrics.density

    override fun onCreate(s: Bundle?) { super.onCreate(s); engine = Engine.get(this); url = if (s == null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) link(intent) else null // never replay an old link
        if (engine.early(url)) url = null
        root = FrameLayout(this); val p = (24 * d).toInt()
        column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(p, p, p, p); setOnClickListener { close() } }; panel = ScrollView(this).apply { isFillViewport = true; isClickable = true; addView(column, FrameLayout.LayoutParams(-1, -1)) }
        fun text(size: Float, t: String) = TextView(this).apply { textSize = size; text = t; gravity = Gravity.CENTER; maxWidth = (360 * d).toInt() }
        icon = ImageView(this).apply { setImageResource(R.mipmap.ic_launcher) }; spin = ProgressBar(this).apply { visibility = View.GONE }; status = text(24f, "Claude"); detail = text(14f, "Unofficial. This downloads Claude Desktop from Anthropic and a small Linux system for Claude Code: about 350 MB to download, 500 MB kept on the phone, and 1.5 GB free while setting up. Use Wi-Fi."); detail.setLineSpacing(0f, 1.2f)
        go = Button(this).apply { isAllCaps = false; stateListAnimator = null; textSize = 14f; typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL); minHeight = 0; minimumHeight = 0; setPadding(p, 0, p, 0) }
        fun add(v: View, w: Int, h: Int, top: Int) = column.addView(v, LinearLayout.LayoutParams(if (w > 0) (w * d).toInt() else w, if (h > 0) (h * d).toInt() else h).apply { topMargin = (top * d).toInt() })
        rows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        update = Row("Check for updates") { held = true; lookForUpdates() }; always = Row("Always on", true) { held = true; engine.keep = !engine.keep; rowsNow() }; folder = Row("Shared folder") { held = true; share() }
        direct = Row("Direct mode", true) { held = true; linux.direct.trial.run { on = !on }; rowsNow(); if (linux.installed && !engine.settingUp) whenFree("change this") { restart() } }; direct.visibility = if (linux.direct.possible) View.VISIBLE else View.GONE
        for (x in listOf(update, always, folder, direct)) rows.addView(x, LinearLayout.LayoutParams(-1, -2).apply { topMargin = (8 * d).toInt() })
        add(icon, 72, 72, 0); add(status, -2, -2, 16); add(detail, -2, -2, 8); add(spin, 32, 32, 16); add(go, -2, 48, 16); add(rows, minOf(400, (resources.displayMetrics.widthPixels / d).toInt() - 48), -2, 24); paint(); rowsNow(); if (Updates.busy) lookForUpdates(); root.addView(panel); setContentView(root); bars(true)
        icon.setOnLongClickListener { getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("log", engine.logText())); say("Log copied"); true }
        val old = !WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT) || !WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)
        if (old) { status.text = "Update Android System WebView"; detail.text = "Version ${WebViewCompat.getCurrentWebViewPackage(this)?.versionName} is too old. Update it in the Play Store, then reopen this app."; go.visibility = View.GONE; rows.visibility = View.GONE; return }
        able = true; File(filesDir, "shot.webp").delete() // versions up to 17 kept a picture of the last screen
        host.attach(this); if (linux.installed || engine.settingUp) { if (quiet) { if (engine.isReady) { panel.visibility = View.GONE; bars(false) } else boot() }; begin() } else { go.text = "Set up"; go.setOnClickListener { begin() } }
        if (s == null) extras(intent)
        runCatching { getSystemService(android.content.pm.ShortcutManager::class.java).dynamicShortcuts = listOf(android.content.pm.ShortcutInfo.Builder(this, "options").setShortLabel("Settings").setIcon(android.graphics.drawable.Icon.createWithResource(this, R.mipmap.ic_launcher)).setIntent(Intent(this, MainActivity::class.java).setAction(Intent.ACTION_MAIN).putExtra("options", true)).build()) }
    }

    // ---- Material 3 without its library, which would triple the app's size and slow its start: these are its colours, sizes and shapes
    private fun paint() { panel.setBackgroundColor(getColor(R.color.surface)); status.setTextColor(getColor(R.color.on_surface)); detail.setTextColor(getColor(R.color.on_surface_variant)); spin.indeterminateTintList = tint(R.color.primary)
        go.setTextColor(getColor(R.color.on_primary)); go.background = android.graphics.drawable.InsetDrawable(shape(R.color.primary, R.color.on_primary, 20), 0, (4 * d).toInt(), 0, (4 * d).toInt()); for (x in listOf(update, always, folder, direct)) x.paint() }
    private fun tint(c: Int) = android.content.res.ColorStateList.valueOf(getColor(c))
    private fun shape(fill: Int, ink: Int, round: Int) = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(getColor(ink) and 0xFFFFFF or 0x1F000000), android.graphics.drawable.GradientDrawable().apply { cornerRadius = round * d; setColor(getColor(fill)) }, null)
    private inner class Row(name: String, toggles: Boolean = false, run: () -> Unit) : LinearLayout(this@MainActivity) {
        private val title = TextView(context).apply { text = name; textSize = 16f }; val note = TextView(context).apply { textSize = 13f }; val switch = if (toggles) Switch(context).apply { isClickable = false; isFocusable = false } else null
        init { gravity = Gravity.CENTER_VERTICAL; minimumHeight = (64 * d).toInt(); val p = (16 * d).toInt(); setPadding(p, p / 2, p, p / 2); setOnClickListener { run() }; addView(LinearLayout(context).apply { orientation = VERTICAL; addView(title); addView(note) }, LayoutParams(0, -2, 1f)); switch?.let(::addView) }
        fun paint() { background = shape(R.color.tonal, R.color.on_tonal, 16); title.setTextColor(getColor(R.color.on_tonal)); note.setTextColor(getColor(R.color.on_tonal)); note.alpha = 0.8f } }
    private fun rowsNow() { if (!updating) update.note.text = "Downloads and installs what is new, up to 180 MB"; always.switch?.isChecked = engine.keep; always.note.text = "Keeps Claude running, so it opens at once"; direct.switch?.isChecked = linux.direct.trial.on; direct.note.text = "Faster start and commands. Turns itself off if it does not work here"
        folder.note.text = if (linux.folders.isEmpty()) "None" else if (Linux.ALL in linux.folders) ALL else linux.folders.sorted().joinToString(", "); update.isEnabled = !updating && linux.installed && !engine.settingUp; update.alpha = if (update.isEnabled || updating) 1f else 0.5f }
    private fun bars(start: Boolean) { val c = getColor(if (start) R.color.surface else R.color.bg); window.statusBarColor = c; window.navigationBarColor = c; window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(c)) }

    // ---- the start screen, shown until the live page can be used
    private val ALL = "All phone storage"; private var able = false; private var turn = 0; private val quiet get() = linux.installed && !engine.settingUp
    private fun boot() { turn++; show("Starting Claude", ""); working() }
    private fun working() { spin.visibility = View.VISIBLE; go.visibility = View.GONE; rowsNow() }
    /** Touched since it appeared, so it stays until the user is done with it. */
    private var held = false; private var updating = false
    private fun settings() { if (!able) return; held = true; if (engine.isReady) stay(); rowsNow() }
    private fun stay() { turn++; show("Claude is ready", "Tap here to open it"); go.visibility = View.GONE; detail.setOnClickListener { close() }; rowsNow() }
    private fun close() { if (!engine.isReady || updating || panel.visibility != View.VISIBLE) return; held = false; reveal() }
    private fun reveal() { panel.animate().alpha(0f).setDuration(100).withEndAction { panel.visibility = View.GONE; panel.alpha = 1f }; bars(false) }
    private fun say(t: String) = Toast.makeText(applicationContext, t, Toast.LENGTH_LONG).show()
    private fun link(i: Intent?) = i?.data?.takeIf { it.scheme == "claude" }?.toString()
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); link(i)?.let { engine.openUrl(it) }; extras(i) }
    private fun extras(i: Intent) { if (i.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return; i.getStringExtra("notify")?.let { engine.link?.send(msg("notify.click", "id" to it)) }; if (i.getBooleanExtra("options", false)) settings() }
    private fun lookForUpdates() { if (updating) return; updating = true; rowsNow(); update.note.text = "Checking"; window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        Updates.check(applicationContext, linux, { t -> runOnUiThread { update.note.text = t } }, engine::line) { f -> runOnUiThread { updating = false; rowsNow(); update.note.text = f.text; if (!engine.settingUp) window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            if (f.app || linux.versions.waiting) whenFree("install the update") { if (f.app) kotlin.concurrent.thread { runCatching { Updates.install(applicationContext, engine::line) }.onFailure { engine.line("app update: $it"); runOnUiThread { say("The update could not be installed") } } } else restart() } } } }
    private fun share() { val was = linux.folders; askFolders { rowsNow(); if (linux.folders != was && !engine.stopped && !engine.settingUp) whenFree("use the new folders") { restart() } } }
    /** Both need Claude to stop for a moment. Ask first only if that would cut off work. */
    private fun whenFree(why: String, run: () -> Unit) { if (!engine.busy && !host.fleeting()) return run(); if (isDestroyed) return
        AlertDialog.Builder(this).setMessage("Claude has to restart to $why. ${if (engine.busy) "Work in progress stops." else "Your incognito chat closes."}").setPositiveButton("Restart now") { _, _ -> run() }.setNegativeButton("Later", null).show() }
    private fun begin() { detail.text = ""; engine.launch(engine.userAgent(), url); url = null; working(); engine.ui = this; if (quiet) root.post { host.warm() }; if (engine.settingUp) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }

    override fun step(s: String) { status.text = s }
    override fun connected() { status.text = "Opening Claude"; rowsNow(); window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    override fun ready() { if (panel.visibility != View.VISIBLE) return; val t = ++turn; val done = { if (t == turn) { turn++; engine.revealed(); if (held) stay() else reveal(); host.usable { if (it) engine.usable(); host.timing(engine::timed) } } }; host.drawn { done() }; panel.postDelayed(done, 4_000) }
    override fun stopped() { if (engine.resting) { boot(); if (here) wake() } else finishAndRemoveTask() } // Claude quit, so the app closes, as on a computer
    private var here = false
    /** Starts again once the old run is fully over. Off screen, onStart does it when the user returns. */
    private fun again() { root.postDelayed({ if (here && engine.resting) { if (engine.stopped) wake() else again() } }, 300) }
    private fun wake() { engine.resting = false; boot(); begin() }
    override fun failed(s: String) { window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); if (quiet && engine.mayRetry()) { boot(); engine.resting = true; if (here) again(); return }; turn++; show("Something went wrong", s); buttons("Try again") }
    private fun show(a: String, b: String) { detail.setOnClickListener(null); detail.isClickable = false; panel.animate().cancel(); panel.alpha = 1f; panel.visibility = View.VISIBLE; bars(true); spin.visibility = View.GONE; status.text = a; detail.text = b }

    private fun buttons(t: String) { go.visibility = View.VISIBLE; go.text = t; go.setOnClickListener { if (quiet) boot(); begin() }; rowsNow() }
    /** Android cuts sleeping apps off the network unless the user lets them stay. Asked once, when it first matters. */
    @android.annotation.SuppressLint("BatteryLife") override fun reachable() { val p = getSharedPreferences("app", 0); if (!here || p.getBoolean("askedBattery", false) || getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)) return
        p.edit().putBoolean("askedBattery", true).apply(); runCatching { startActivity(Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))) } }
    private fun restart() { if (engine.stopped || engine.settingUp) return; held = false; boot(); engine.restart() }

    private fun askFolders(then: () -> Unit) { ask(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE)) { ok -> if (!ok) return@ask
        val names = Environment.getExternalStorageDirectory().listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") && it.name != "Android" }?.map { it.name }?.sorted().orEmpty().toTypedArray(); val on = linux.folders.toMutableSet()
        AlertDialog.Builder(this).setTitle("Shared folder").setMultiChoiceItems(arrayOf(ALL) + names, BooleanArray(names.size + 1) { if (it == 0) Linux.ALL in on else names[it - 1] in on }) { _, i, c -> val n = if (i == 0) Linux.ALL else names[i - 1]; if (c) on += n else on -= n }.setPositiveButton("Done") { _, _ -> linux.folders = on.toSet(); then() }.setNegativeButton("Cancel", null).show() } }
    private fun ask(p: Array<String>, then: (Boolean) -> Unit) { if (may(p)) return then(true); asking += p to then; if (asking.size == 1) next() }
    private fun may(p: Array<String>) = p.all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
    private fun next() { asking.firstOrNull()?.let { requestPermissions(it.first, 7) } }
    fun media(kinds: List<String>, then: (Boolean) -> Unit) = ask(kinds.map { if (it == "camera") Manifest.permission.CAMERA else Manifest.permission.RECORD_AUDIO }.toTypedArray(), then)
    override fun onRequestPermissionsResult(c: Int, p: Array<out String>, r: IntArray) { val (want, then) = asking.removeFirstOrNull() ?: return; val ok = may(want); next()
        if (!ok && r.isNotEmpty() && want.none { shouldShowRequestPermissionRationale(it) }) Toast.makeText(this, "Android blocks this for the app. You can allow it in Settings, Apps, Claude, Permissions.", Toast.LENGTH_LONG).show()
        host.state(false); then(ok) }

    private var shot: File? = null; private var brought: ((List<Uri>) -> Unit)? = null
    fun chooseFiles(p: WebChromeClient.FileChooserParams, cb: ValueCallback<Array<Uri>>) { files?.onReceiveValue(null); files = cb; val kinds = p.acceptTypes.flatMap { it.split(',') }.map { it.trim().lowercase() }.filter { it.isNotEmpty() }; val types = kinds.map { if (it.startsWith(".")) MimeTypeMap.getSingleton().getMimeTypeFromExtension(it.drop(1)) else it }
        val pictures = types.any { it != null && (it.startsWith("image/") || it == "*/*") } || kinds.isEmpty(); if (pictures && p.isCaptureEnabled) return ask(arrayOf(Manifest.permission.CAMERA)) { pickFiles(types, p, it, it) }
        pickFiles(types, p, pictures && may(arrayOf(Manifest.permission.CAMERA)), false) }
    private fun pickFiles(types: List<String?>, p: WebChromeClient.FileChooserParams, camera: Boolean, only: Boolean) { shot = null
        val pick = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(types.singleOrNull() ?: "*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, p.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE); if (types.size > 1 && null !in types) pick.putExtra(Intent.EXTRA_MIME_TYPES, types.filterNotNull().distinct().toTypedArray())
        val photo = if (camera) { val hand = Handover(this); val f = hand.given("photo-${System.currentTimeMillis()}.jpg"); shot = f; val u = hand.uri(f); Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE).putExtra(android.provider.MediaStore.EXTRA_OUTPUT, u).addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION).apply { clipData = ClipData.newRawUri("", u) } } else null
        try { startActivityForResult(if (photo == null) pick else if (only) photo else Intent.createChooser(pick, "Add a file").putExtra(Intent.EXTRA_INITIAL_INTENTS, arrayOf(photo)), 8) } catch (e: ActivityNotFoundException) { files?.onReceiveValue(null); files = null } }
    override fun onActivityResult(q: Int, r: Int, i: Intent?) { val c = i?.clipData; var l = if (r != RESULT_OK) emptyList() else if (c != null) List(c.itemCount) { c.getItemAt(it).uri } else listOfNotNull(i?.data)
        if (q == 9) { val then = brought; brought = null; then?.invoke(l) }; if (q != 8) return; if (l.isEmpty() && r == RESULT_OK) l = listOfNotNull(shot?.takeIf { it.length() > 0 }?.let { Handover(this).uri(it) }); files?.onReceiveValue(l.takeIf { it.isNotEmpty() }?.toTypedArray()); files = null }
    fun download(u: String, cd: String?, mime: String?, ua: String?, link: String? = null) { val x = Uri.parse(u); val types = MimeTypeMap.getSingleton(); if (x.scheme == "data") return inline(u, cd, mime, link); if (x.scheme != "https" && !(x.scheme == "http" && x.host in setOf("localhost", "127.0.0.1"))) return say("This kind of download is not supported")
        val n = FileName.of(u, cd, link, types.getExtensionFromMimeType(mime)); val q = DownloadManager.Request(x).setMimeType(types.getMimeTypeFromExtension(n.substringAfterLast('.', "").lowercase()) ?: mime).setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED).setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, n); CookieManager.getInstance().getCookie(u)?.let { q.addRequestHeader("Cookie", it) }; if (ua != null) q.addRequestHeader("User-Agent", ua)
        ask(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE)) { ok -> if (ok) { getSystemService(DownloadManager::class.java).enqueue(q); Toast.makeText(this, "Downloading $n", Toast.LENGTH_SHORT).show() } } }

    private fun inline(u: String, cd: String?, mime: String?, link: String?) { val head = u.substringBefore(','); val body = Uri.decode(u.substringAfter(',')); val t = File.createTempFile("data", null, cacheDir); t.writeBytes(if (head.endsWith(";base64")) android.util.Base64.decode(body, android.util.Base64.DEFAULT) else body.toByteArray())
        keep(t, FileName.of("https://file/", cd, link ?: "download", MimeTypeMap.getSingleton().getExtensionFromMimeType(mime ?: head.removePrefix("data:").substringBefore(';'))), true) }
    /** `ours`: a temporary file of this app, to delete afterwards. */
    fun keep(f: File, name: String, ours: Boolean) = ask(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE)) { ok -> if (!ok) { if (ours) f.delete(); return@ask }
        kotlin.concurrent.thread(name = "keep") { val r = runCatching { Handover(applicationContext).download(f, name) }; if (ours) f.delete(); runOnUiThread { say(r.fold({ "Saved to Downloads: $it" }, { "Could not save the file" })) } } }

    // ---- files a page made itself (blob: links) arrive in pieces and end up in Downloads
    private val parts = HashMap<String, File>()
    fun saveBlob(m: JSONObject) { val u = m.getString("url"); if (m.has("err")) { parts.remove(u)?.delete(); return say("Download failed") }
        try { if (m.getBoolean("first")) parts[u] = File.createTempFile("blob", null, cacheDir); val t = parts[u] ?: return; java.io.FileOutputStream(t, true).use { it.write(android.util.Base64.decode(m.getString("d"), android.util.Base64.DEFAULT)) }; if (!m.getBoolean("last")) return; parts.remove(u)
            val mime = m.optString("mime").substringBefore(';'); keep(t, FileName.clean(m.optString("name")).ifEmpty { "download" + (MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)?.let { ".$it" } ?: "") }, true)
        } catch (e: java.io.IOException) { parts.remove(u)?.delete(); say("Could not save the file") } }

    private var picking: (() -> Unit)? = null
    /** Browses the Linux environment, where projects and shared folders live. */
    fun pick(dir: Boolean, save: Boolean, start: String, name: String?, types: List<String> = emptyList(), bring: ((List<Uri>) -> List<String>)? = null, many: Boolean = false, done: (List<String>) -> Unit) { var at = start.takeIf { it.startsWith("/root") && linux.real(it).isDirectory } ?: "/root"; var ended = false; val field = EditText(this).apply { setText(name); hint = "File name" }
        fun finish(v: List<String>) { if (!ended) { ended = true; done(v) } }; fun end(v: String?) { finish(listOfNotNull(v)) }; picking = { end(null) }
        fun show() { val real = linux.real(at); val phone = if (at == "/root/Phone" && Linux.ALL !in linux.folders) linux.folders.sorted().map { "$it/" } else null; val names = phone ?: real.listFiles()?.filter { !it.name.startsWith(".") && (it.isDirectory || !dir && (types.isEmpty() || it.extension.lowercase() in types)) }?.sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))?.map { if (it.isDirectory) it.name + "/" else it.name }.orEmpty(); val l = (if (at != "/root") listOf("‹ Back") else emptyList()) + names; var moved = false
            val b = AlertDialog.Builder(this).setTitle(at.replace("/root", "Home")).setItems(l.toTypedArray()) { _, i -> moved = true; val x = l[i]; when { x == "‹ Back" -> { at = at.substringBeforeLast('/'); show() }; x.endsWith("/") -> { at += "/" + x.dropLast(1); show() }; else -> end("$at/$x") } }.setOnDismissListener { if (!moved) end(null) }.setNegativeButton("Cancel", null)
            if (dir) b.setPositiveButton(if (save) "Save here" else "Use this folder") { _, _ -> if (!save) end(at) else { moved = true; AlertDialog.Builder(this).setTitle("Save as").setView(field).setPositiveButton("Save") { _, _ -> val n = field.text.toString().replace('/', '_'); end(if (n.isBlank() || n == "..") null else "$at/$n") }.setOnDismissListener { end(null) }.show() } }
            if (dir && phone == null) b.setNeutralButton("New folder") { _, _ -> moved = true; val e = EditText(this); AlertDialog.Builder(this).setTitle("New folder").setView(e).setPositiveButton("Create") { _, _ -> val n = e.text.toString().trim().replace('/', '_'); if (n.isNotEmpty() && n != "." && n != ".." && File(real, n).mkdirs()) at += "/$n" }.setOnDismissListener { show() }.show() }
            if (!dir && bring != null) b.setNeutralButton("From phone") { _, _ -> moved = true; brought = { l -> if (l.isEmpty()) end(null) else kotlin.concurrent.thread(name = "bring") { val r = bring(l); runOnUiThread { finish(r) } } }
                try { startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, many), 9) } catch (e: ActivityNotFoundException) { brought = null; end(null) } }
            b.show() }
        show() }

    @Deprecated("Deprecated in Java") override fun onBackPressed() { if (panel.visibility == View.VISIBLE) { if (engine.isReady && !updating) close() else moveTaskToBack(true) } else host.back { moveTaskToBack(true) } }
    override fun onConfigurationChanged(c: android.content.res.Configuration) { super.onConfigurationChanged(c); if (!able) return; paint(); bars(panel.visibility == View.VISIBLE); host.configured() }
    override fun onStart() { super.onStart(); here = true; engine.shown(true); if (able && engine.reach) reachable(); if (engine.resting) { boot(); if (engine.stopped) wake() } }
    override fun onStop() { super.onStop(); here = false; engine.shown(false) }
    override fun onDestroy() { if (engine.ui === this) engine.ui = null; host.detach(this); val l = asking.toList(); asking.clear(); l.forEach { it.second(false) }; picking?.invoke(); files?.onReceiveValue(null); files = null; super.onDestroy() }
}
