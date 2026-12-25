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
    private lateinit var engine: Engine; private val host get() = engine.host; private val linux get() = engine.linux; private lateinit var panel: LinearLayout; private lateinit var status: TextView; private lateinit var detail: TextView; private lateinit var go: Button; private lateinit var icon: ImageView; private lateinit var spin: ProgressBar
    private var url: String? = null; private var files: ValueCallback<Array<Uri>>? = null; private val asking = ArrayDeque<Pair<Array<String>, (Boolean) -> Unit>>()
    private val d get() = resources.displayMetrics.density

    override fun onCreate(s: Bundle?) { super.onCreate(s); engine = Engine.get(this); url = if (s == null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) link(intent) else null // never replay an old link
        root = FrameLayout(this); val p = (24 * d).toInt()
        panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(p, p, p, p); isClickable = true }
        fun text(size: Float, t: String) = TextView(this).apply { textSize = size; text = t; gravity = Gravity.CENTER; maxWidth = (360 * d).toInt() }
        icon = ImageView(this).apply { setImageResource(R.mipmap.ic_launcher) }; spin = ProgressBar(this).apply { visibility = View.GONE }; status = text(24f, "Claude Desktop on Android"); detail = text(14f, "Unofficial. This downloads Claude Desktop from Anthropic and a small Linux system for Claude Code: about 350 MB to download, 500 MB kept on the phone, and 1.5 GB free while setting up. Use Wi-Fi."); detail.setLineSpacing(0f, 1.2f)
        go = Button(this).apply { isAllCaps = false; stateListAnimator = null; textSize = 14f; typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL); minHeight = 0; minimumHeight = 0; setPadding(p, 0, p, 0) }
        fun add(v: View, w: Int, h: Int, top: Int) = panel.addView(v, LinearLayout.LayoutParams(if (w > 0) (w * d).toInt() else w, if (h > 0) (h * d).toInt() else h).apply { topMargin = (top * d).toInt() })
        add(icon, 72, 72, 0); add(status, -2, -2, 24); add(detail, -2, -2, 8); add(spin, 40, 40, 24); add(go, -2, 48, 24); paint(false); root.addView(panel); setContentView(root); bars(true)
        val old = !WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT) || !WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)
        if (old) { status.text = "Update Android System WebView"; detail.text = "Version ${WebViewCompat.getCurrentWebViewPackage(this)?.versionName} is too old. Update it in the Play Store, then reopen this app."; go.visibility = View.GONE; return }
        able = true; File(filesDir, "shot.webp").delete() // versions up to 17 kept a picture of the last screen
        host.attach(this); if (linux.installed || engine.settingUp) { if (quiet) { if (engine.isReady) { panel.visibility = View.GONE; bars(false) } else boot() }; begin() } else { go.text = "Set up"; paint(true); go.setOnClickListener { askFolders { begin() } } }
        if (s == null) extras(intent)
        runCatching { getSystemService(android.content.pm.ShortcutManager::class.java).dynamicShortcuts = listOf(android.content.pm.ShortcutInfo.Builder(this, "options").setShortLabel("Phone options").setIcon(android.graphics.drawable.Icon.createWithResource(this, R.mipmap.ic_launcher)).setIntent(Intent(this, MainActivity::class.java).setAction(Intent.ACTION_MAIN).putExtra("options", true)).build()) }
    }

    // ---- Material 3 without its library, which would triple the app's size and slow its start: these are its colours, sizes and shapes
    private fun paint(filled: Boolean) { panel.setBackgroundColor(getColor(R.color.surface)); status.setTextColor(getColor(R.color.on_surface)); detail.setTextColor(getColor(R.color.on_surface_variant)); spin.indeterminateTintList = android.content.res.ColorStateList.valueOf(getColor(R.color.primary))
        val ink = getColor(if (filled) R.color.on_primary else R.color.on_tonal); go.setTextColor(ink); val shape = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 20 * d; setColor(getColor(if (filled) R.color.primary else R.color.tonal)) }
        go.background = android.graphics.drawable.InsetDrawable(android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(ink and 0xFFFFFF or 0x1F000000), shape, null), 0, (4 * d).toInt(), 0, (4 * d).toInt()); this.filled = filled }
    private var filled = false
    private fun bars(start: Boolean) { val c = getColor(if (start) R.color.surface else R.color.bg); window.statusBarColor = c; window.navigationBarColor = c; window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(c)) }

    // ---- the start screen, shown until the live page can be used
    private var able = false; private var turn = 0; private val quiet get() = linux.installed && !engine.settingUp
    private fun boot() { turn++; show("Starting Claude", ""); working() }
    private fun working() { spin.visibility = View.VISIBLE; go.visibility = View.VISIBLE; go.text = "Settings"; paint(false); go.setOnClickListener { more() } }
    private fun link(i: Intent?) = i?.data?.takeIf { it.scheme == "claude" }?.toString()
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); link(i)?.let { engine.openUrl(it) }; extras(i) }
    private fun extras(i: Intent) { if (i.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return; i.getStringExtra("notify")?.let { engine.link?.send(msg("notify.click", "id" to it)) }; if (i.getBooleanExtra("options", false)) more(); if (i.getBooleanExtra("install", false)) install() }
    private fun install() { kotlin.concurrent.thread { runCatching { Updates.ask(applicationContext) }.onFailure { engine.line("app update: $it") } } }
    private fun begin() { detail.text = ""; working(); engine.launch(WebSettings.getDefaultUserAgent(this), url); url = null; engine.ui = this; if (quiet) root.post { host.warm() }; if (engine.settingUp) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }

    override fun step(s: String) { status.text = s }
    override fun connected() { status.text = "Opening Claude"; window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    override fun ready() { if (panel.visibility != View.VISIBLE) return; val t = ++turn; val done = { if (t == turn) { turn++; panel.animate().alpha(0f).setDuration(100).withEndAction { panel.visibility = View.GONE; panel.alpha = 1f }; bars(false); engine.usable() } }; host.usable(done); panel.postDelayed(done, 4_000) }
    override fun stopped() { if (engine.resting) { boot(); if (here) wake() } else finishAndRemoveTask() } // Claude quit, so the app closes, as on a computer
    private var here = false
    /** Starts again once the old run is fully over. Off screen, onStart does it when the user returns. */
    private fun again() { root.postDelayed({ if (here && engine.resting) { if (engine.stopped) wake() else again() } }, 300) }
    private fun wake() { engine.resting = false; boot(); begin() }
    override fun failed(s: String) { window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); if (quiet && engine.mayRetry()) { boot(); engine.resting = true; if (here) again(); return }; turn++; show("Something went wrong", s); buttons("Try again") }
    private fun show(a: String, b: String) { panel.animate().cancel(); panel.alpha = 1f; panel.visibility = View.VISIBLE; bars(true); spin.visibility = View.GONE; status.text = a; detail.text = b }

    private fun buttons(t: String) { go.visibility = View.VISIBLE; go.text = t; paint(true); go.setOnClickListener { if (quiet) boot(); begin() }; go.setOnLongClickListener { more(); true }; hint() }
    private fun hint() { detail.setOnClickListener { more() }; detail.append((if (detail.text.isEmpty()) "" else "\n") + "Tap here for shared folders and the log") }
    private fun more() { val l = ArrayList<Pair<String, () -> Unit>>()
        l += "Shared phone folders" to { val was = linux.folders; askFolders { if (linux.folders != was && !engine.stopped && !engine.settingUp) AlertDialog.Builder(this).setMessage("Claude has to restart to use the new folders. Work in progress stops.").setPositiveButton("Restart now") { _, _ -> restart() }.setNegativeButton("Later", null).show() } }
        l += (if (engine.keep) "✓ " else "") + "Always stay reachable in the background" to { engine.keep = !engine.keep }
        if (!getSystemService(android.app.NotificationManager::class.java).areNotificationsEnabled()) l += "Turn on notifications" to { startActivity(Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, packageName)) }
        l += "Restart Claude" to { restart() }
        l += "Check for updates" to { Toast.makeText(this, "Checking for updates", Toast.LENGTH_SHORT).show(); engine.checkForUpdate { Toast.makeText(applicationContext, it, Toast.LENGTH_LONG).show(); if (here) install() } }
        l += "Copy log" to { getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("log", engine.logText())); Toast.makeText(this, "Log copied", Toast.LENGTH_SHORT).show() }
        AlertDialog.Builder(this).setTitle("Phone options").setItems(l.map { it.first }.toTypedArray()) { _, i -> l[i].second() }.show() }
    /** Android cuts sleeping apps off the network unless the user lets them stay. Asked once, when it first matters. */
    @android.annotation.SuppressLint("BatteryLife") override fun reachable() { val p = getSharedPreferences("app", 0); if (!here || p.getBoolean("askedBattery", false) || getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)) return
        p.edit().putBoolean("askedBattery", true).apply(); runCatching { startActivity(Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))) } }
    private fun restart() { if (engine.stopped || engine.settingUp) return; boot(); engine.restart() }

    private fun askFolders(then: () -> Unit) { ask(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE)) { ok -> if (!ok) { then(); return@ask }
        val names = Environment.getExternalStorageDirectory().listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") && it.name != "Android" }?.map { it.name }?.sorted().orEmpty().toTypedArray(); val all = "All phone storage"; val on = linux.folders.toMutableSet()
        AlertDialog.Builder(this).setTitle("Which phone folders can Claude Code use?").setMultiChoiceItems(arrayOf(all) + names, BooleanArray(names.size + 1) { if (it == 0) Linux.ALL in on else names[it - 1] in on }) { _, i, c -> val n = if (i == 0) Linux.ALL else names[i - 1]; if (c) on += n else on -= n }.setPositiveButton("Continue") { _, _ -> linux.folders = on.toSet(); then() }.show() } }
    private fun ask(p: Array<String>, then: (Boolean) -> Unit) { if (may(p)) return then(true); asking += p to then; if (asking.size == 1) next() }
    private fun may(p: Array<String>) = p.all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
    private fun next() { asking.firstOrNull()?.let { requestPermissions(it.first, 7) } }
    fun media(kinds: List<String>, then: (Boolean) -> Unit) = ask(kinds.map { if (it == "camera") Manifest.permission.CAMERA else Manifest.permission.RECORD_AUDIO }.toTypedArray(), then)
    override fun onRequestPermissionsResult(c: Int, p: Array<out String>, r: IntArray) { val (want, then) = asking.removeFirstOrNull() ?: return; val ok = may(want); next()
        if (!ok && r.isNotEmpty() && want.none { shouldShowRequestPermissionRationale(it) }) Toast.makeText(this, "Android blocks this for the app. You can allow it in Settings, Apps, Claude, Permissions.", Toast.LENGTH_LONG).show()
        host.state(false); then(ok) }

    fun chooseFiles(p: WebChromeClient.FileChooserParams, cb: ValueCallback<Array<Uri>>) { files?.onReceiveValue(null); files = cb; val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, p.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE); try { startActivityForResult(i, 8) } catch (e: ActivityNotFoundException) { files = null; cb.onReceiveValue(null) } }
    override fun onActivityResult(q: Int, r: Int, i: Intent?) { if (q != 8) return; val c = i?.clipData; files?.onReceiveValue(if (r != RESULT_OK) null else if (c != null) Array(c.itemCount) { c.getItemAt(it).uri } else i?.data?.let { arrayOf(it) }); files = null }
    fun download(u: String, cd: String?, mime: String?, ua: String?, link: String? = null) { val x = Uri.parse(u); if (x.scheme != "https") { Toast.makeText(this, "This kind of download is not supported yet", Toast.LENGTH_LONG).show(); return }
        val types = MimeTypeMap.getSingleton(); val n = FileName.of(u, cd, link, types.getExtensionFromMimeType(mime)); val q = DownloadManager.Request(x).setMimeType(types.getMimeTypeFromExtension(n.substringAfterLast('.', "").lowercase()) ?: mime).setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED).setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, n); CookieManager.getInstance().getCookie(u)?.let { q.addRequestHeader("Cookie", it) }; if (ua != null) q.addRequestHeader("User-Agent", ua)
        ask(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE)) { ok -> if (ok) { getSystemService(DownloadManager::class.java).enqueue(q); Toast.makeText(this, "Downloading $n", Toast.LENGTH_SHORT).show() } } }

    // ---- files a page made itself (blob: links) arrive in pieces and end up in Downloads
    private val parts = HashMap<String, File>()
    fun saveBlob(m: JSONObject) { val u = m.getString("url"); if (m.has("err")) { parts.remove(u)?.delete(); Toast.makeText(this, "Download failed", Toast.LENGTH_LONG).show(); return }
        try { if (m.getBoolean("first")) parts[u] = File.createTempFile("blob", null, cacheDir); val t = parts[u] ?: return; java.io.FileOutputStream(t, true).use { it.write(android.util.Base64.decode(m.getString("d"), android.util.Base64.DEFAULT)) }; if (!m.getBoolean("last")) return; parts.remove(u)
            val mime = m.optString("mime").substringBefore(';'); val n = FileName.clean(m.optString("name")).ifEmpty { "download" + (MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)?.let { ".$it" } ?: "") }
            ask(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE)) { ok -> if (!ok) { t.delete(); return@ask }; kotlin.concurrent.thread { val r = runCatching { @Suppress("DEPRECATION") val d = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).apply { mkdirs() }; var f = File(d, n); var k = 1; while (f.exists()) f = File(d, n.substringBeforeLast('.') + " (${k++})" + (if ('.' in n) "." + n.substringAfterLast('.') else "")); t.copyTo(f); android.media.MediaScannerConnection.scanFile(applicationContext, arrayOf(f.path), null, null); f.name }; t.delete(); runOnUiThread { Toast.makeText(applicationContext, r.fold({ "Saved to Downloads: $it" }, { "Could not save the file" }), Toast.LENGTH_LONG).show() } } }
        } catch (e: java.io.IOException) { parts.remove(u)?.delete(); Toast.makeText(this, "Could not save the file", Toast.LENGTH_LONG).show() } }

    private var picking: (() -> Unit)? = null
    /** Browses the Linux environment, where projects and shared folders live. */
    fun pick(dir: Boolean, save: Boolean, start: String, name: String?, done: (String?) -> Unit) { var at = start.takeIf { it.startsWith("/root") && linux.real(it).isDirectory } ?: "/root"; var ended = false; val field = EditText(this).apply { setText(name); hint = "File name" }
        fun end(v: String?) { if (!ended) { ended = true; done(v) } }; picking = { end(null) }
        fun show() { val real = linux.real(at); val phone = if (at == "/root/Phone" && Linux.ALL !in linux.folders) linux.folders.sorted().map { "$it/" } else null; val names = phone ?: real.listFiles()?.filter { !it.name.startsWith(".") && (it.isDirectory || !dir) }?.sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))?.map { if (it.isDirectory) it.name + "/" else it.name }.orEmpty(); val l = (if (at != "/root") listOf("‹ Back") else emptyList()) + names; var moved = false
            val b = AlertDialog.Builder(this).setTitle(at.replace("/root", "Home")).setItems(l.toTypedArray()) { _, i -> moved = true; val x = l[i]; when { x == "‹ Back" -> { at = at.substringBeforeLast('/'); show() }; x.endsWith("/") -> { at += "/" + x.dropLast(1); show() }; else -> end("$at/$x") } }.setOnDismissListener { if (!moved) end(null) }.setNegativeButton("Cancel", null)
            if (dir) b.setPositiveButton(if (save) "Save here" else "Use this folder") { _, _ -> if (!save) end(at) else { moved = true; AlertDialog.Builder(this).setTitle("Save as").setView(field).setPositiveButton("Save") { _, _ -> val n = field.text.toString().replace('/', '_'); end(if (n.isBlank() || n == "..") null else "$at/$n") }.setOnDismissListener { end(null) }.show() } }
            if (dir && phone == null) b.setNeutralButton("New folder") { _, _ -> moved = true; val e = EditText(this); AlertDialog.Builder(this).setTitle("New folder").setView(e).setPositiveButton("Create") { _, _ -> val n = e.text.toString().trim().replace('/', '_'); if (n.isNotEmpty() && n != "." && n != ".." && File(real, n).mkdirs()) at += "/$n" }.setOnDismissListener { show() }.show() }
            b.show() }
        show() }

    @Deprecated("Deprecated in Java") override fun onBackPressed() { if (panel.visibility == View.VISIBLE) moveTaskToBack(true) else host.back { moveTaskToBack(true) } }
    override fun onConfigurationChanged(c: android.content.res.Configuration) { super.onConfigurationChanged(c); if (!able) return; paint(filled); bars(panel.visibility == View.VISIBLE); host.configured() }
    override fun onStart() { super.onStart(); here = true; engine.shown(true); if (able && engine.reach) reachable(); if (engine.resting) { boot(); if (engine.stopped) wake() } }
    override fun onStop() { super.onStop(); here = false; engine.shown(false) }
    override fun onDestroy() { if (engine.ui === this) engine.ui = null; host.detach(this); val l = asking.toList(); asking.clear(); l.forEach { it.second(false) }; picking?.invoke(); files?.onReceiveValue(null); files = null; super.onDestroy() }
}
