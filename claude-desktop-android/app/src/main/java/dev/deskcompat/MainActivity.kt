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
    private lateinit var engine: Engine; private val host get() = engine.host; private val linux get() = engine.linux; private lateinit var panel: LinearLayout; private lateinit var status: TextView; private lateinit var detail: TextView; private lateinit var go: Button; private lateinit var spin: ProgressBar
    private var url: String? = null; private var files: ValueCallback<Array<Uri>>? = null; private var after: ((Boolean) -> Unit)? = null
    private val d get() = resources.displayMetrics.density

    override fun onCreate(s: Bundle?) { super.onCreate(s); engine = Engine.get(this); url = if (s == null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) link(intent) else null // never replay an old link
        root = FrameLayout(this); val p = (28 * d).toInt()
        panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(p, p, p, p); setBackgroundColor(getColor(R.color.bg)); isClickable = true }
        fun text(size: Float, t: String) = TextView(this).apply { textSize = size; text = t; setTextColor(getColor(R.color.fg)); gravity = Gravity.CENTER; setPadding(0, p / 4, 0, p / 4) }
        spin = ProgressBar(this).apply { visibility = View.GONE }; status = text(20f, "Claude Desktop on Android"); detail = text(14f, "Unofficial. This downloads Claude Desktop from Anthropic and a small Linux system for Claude Code: about 350 MB to download, 500 MB kept on the phone, and 1.5 GB free while setting up. Use Wi-Fi."); go = Button(this).apply { isAllCaps = false }
        listOf(spin, status, detail, go).forEach { panel.addView(it, LinearLayout.LayoutParams(-2, -2)) }; root.addView(panel); setContentView(root)
        val old = !WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT) || !WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)
        if (old) { status.text = "Update Android System WebView"; detail.text = "Version ${WebViewCompat.getCurrentWebViewPackage(this)?.versionName} is too old. Update it in the Play Store, then reopen this app."; go.visibility = View.GONE; return }
        able = true; File(filesDir, "shot.webp").delete() // versions up to 17 kept a picture of the last screen
        host.attach(this); if (linux.installed || engine.settingUp) { if (quiet) { if (engine.isReady) panel.visibility = View.GONE else boot() }; begin() } else { go.text = "Set up"; go.setOnClickListener { askFolders { begin() } } }
        if (s == null) extras(intent)
        runCatching { getSystemService(android.content.pm.ShortcutManager::class.java).dynamicShortcuts = listOf(android.content.pm.ShortcutInfo.Builder(this, "options").setShortLabel("Phone options").setIcon(android.graphics.drawable.Icon.createWithResource(this, R.mipmap.ic_launcher)).setIntent(Intent(this, MainActivity::class.java).setAction(Intent.ACTION_MAIN).putExtra("options", true)).build()) }
    }

    // ---- the start screen, shown until the live page can be used
    private var able = false; private var turn = 0; private val quiet get() = linux.installed && !engine.settingUp
    private fun boot() { turn++; show("Starting Claude", ""); working() }
    private fun working() { spin.visibility = View.VISIBLE; go.visibility = View.VISIBLE; go.text = "Settings"; go.setOnClickListener { more() } }
    private fun link(i: Intent?) = i?.data?.takeIf { it.scheme == "claude" }?.toString()
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); link(i)?.let { engine.openUrl(it) }; extras(i) }
    private fun extras(i: Intent) { if (i.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return; i.getStringExtra("notify")?.let { engine.link?.send(msg("notify.click", "id" to it)) }; if (i.getBooleanExtra("options", false)) more() }
    private fun begin() { detail.text = ""; working(); engine.launch(WebSettings.getDefaultUserAgent(this), url); url = null; engine.ui = this; if (quiet) root.post { host.warm() }; if (engine.settingUp) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }

    override fun step(s: String) { status.text = s }
    override fun connected() { status.text = "Opening Claude"; window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    override fun ready() { if (panel.visibility != View.VISIBLE) return; val t = ++turn; val done = { if (t == turn) { turn++; panel.animate().alpha(0f).setDuration(150).withEndAction { panel.visibility = View.GONE; panel.alpha = 1f } } }; host.settled(done); panel.postDelayed(done, 10_000) }
    override fun stopped() { if (engine.resting) { boot(); if (here) wake() } else finishAndRemoveTask() } // Claude quit, so the app closes, as on a computer
    private var here = false
    /** Starts again once the old run is fully over. Off screen, onStart does it when the user returns. */
    private fun again() { root.postDelayed({ if (here && engine.resting) { if (engine.stopped) wake() else again() } }, 300) }
    private fun wake() { engine.resting = false; boot(); begin() }
    override fun failed(s: String) { window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); if (quiet && engine.mayRetry()) { boot(); engine.resting = true; if (here) again(); return }; turn++; show("Something went wrong", s); buttons("Try again") }
    private fun show(a: String, b: String) { panel.animate().cancel(); panel.alpha = 1f; panel.visibility = View.VISIBLE; spin.visibility = View.GONE; status.text = a; detail.text = b }

    private fun buttons(t: String) { go.visibility = View.VISIBLE; go.text = t; go.setOnClickListener { if (quiet) boot(); begin() }; go.setOnLongClickListener { more(); true }; hint() }
    private fun hint() { detail.setOnClickListener { more() }; detail.append((if (detail.text.isEmpty()) "" else "\n") + "Tap here for shared folders and the log") }
    private fun more() { AlertDialog.Builder(this).setTitle("Phone options").setItems(arrayOf("Shared phone folders", "Restart Claude", "Check for updates (about 180 MB)", "Copy log")) { _, i -> when (i) {
        0 -> { val was = linux.folders; askFolders { if (linux.folders != was && !engine.stopped && !engine.settingUp) AlertDialog.Builder(this).setMessage("Claude has to restart to use the new folders. Work in progress stops.").setPositiveButton("Restart now") { _, _ -> restart() }.setNegativeButton("Later", null).show() } }
        1 -> restart(); 2 -> { Toast.makeText(this, "Checking for updates", Toast.LENGTH_SHORT).show(); engine.checkForUpdate { Toast.makeText(applicationContext, it, Toast.LENGTH_LONG).show() } }; else -> { getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("log", engine.logText())); Toast.makeText(this, "Log copied", Toast.LENGTH_SHORT).show() } } }.show() }
    private fun restart() { if (engine.stopped || engine.settingUp) return; boot(); engine.restart() }

    private fun askFolders(then: () -> Unit) { ask(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE)) { ok -> if (!ok) { linux.folders = emptySet(); then(); return@ask }
        val names = Environment.getExternalStorageDirectory().listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") && it.name != "Android" }?.map { it.name }?.sorted().orEmpty().toTypedArray(); val on = linux.folders.toMutableSet()
        AlertDialog.Builder(this).setTitle("Which phone folders can Claude Code use?").setMultiChoiceItems(names, BooleanArray(names.size) { names[it] in on }) { _, i, c -> if (c) on += names[i] else on -= names[i] }.setPositiveButton("Continue") { _, _ -> linux.folders = on.toSet(); then() }.show() } }
    private fun ask(p: Array<String>, then: (Boolean) -> Unit) { if (p.all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }) then(true) else { after = then; requestPermissions(p, 7) } }
    fun microphone(then: (Boolean) -> Unit) = ask(arrayOf(Manifest.permission.RECORD_AUDIO), then)
    override fun onRequestPermissionsResult(c: Int, p: Array<out String>, r: IntArray) { val f = after; after = null; f?.invoke(r.isNotEmpty() && r.all { it == PackageManager.PERMISSION_GRANTED }) }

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

    /** Browses the Linux environment, where projects and shared folders live. */
    fun pick(dir: Boolean, save: Boolean, start: String, name: String?, done: (String?) -> Unit) { var at = start.takeIf { it.startsWith("/root") && linux.real(it).isDirectory } ?: "/root"; var ended = false; val field = EditText(this).apply { setText(name); hint = "File name" }
        fun end(v: String?) { if (!ended) { ended = true; done(v) } }
        fun show() { val real = linux.real(at); val phone = if (at == "/root/Phone") linux.folders.sorted().map { "$it/" } else null; val names = phone ?: real.listFiles()?.filter { !it.name.startsWith(".") && (it.isDirectory || !dir) }?.sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))?.map { if (it.isDirectory) it.name + "/" else it.name }.orEmpty(); val l = (if (at != "/root") listOf("‹ Back") else emptyList()) + names; var moved = false
            val b = AlertDialog.Builder(this).setTitle(at.replace("/root", "Home")).setItems(l.toTypedArray()) { _, i -> moved = true; val x = l[i]; when { x == "‹ Back" -> { at = at.substringBeforeLast('/'); show() }; x.endsWith("/") -> { at += "/" + x.dropLast(1); show() }; else -> end("$at/$x") } }.setOnDismissListener { if (!moved) end(null) }.setNegativeButton("Cancel", null)
            if (dir) b.setPositiveButton(if (save) "Save here" else "Use this folder") { _, _ -> if (!save) end(at) else { moved = true; AlertDialog.Builder(this).setTitle("Save as").setView(field).setPositiveButton("Save") { _, _ -> val n = field.text.toString().replace('/', '_'); end(if (n.isBlank() || n == "..") null else "$at/$n") }.setOnDismissListener { end(null) }.show() } }
            if (dir && at != "/root/Phone") b.setNeutralButton("New folder") { _, _ -> moved = true; val e = EditText(this); AlertDialog.Builder(this).setTitle("New folder").setView(e).setPositiveButton("Create") { _, _ -> val n = e.text.toString().trim().replace('/', '_'); if (n.isNotEmpty() && n != "." && n != ".." && File(real, n).mkdirs()) at += "/$n" }.setOnDismissListener { show() }.show() }
            b.show() }
        show() }

    @Deprecated("Deprecated in Java") override fun onBackPressed() { if (panel.visibility == View.VISIBLE) moveTaskToBack(true) else host.back { moveTaskToBack(true) } }
    override fun onConfigurationChanged(c: android.content.res.Configuration) { super.onConfigurationChanged(c); if (!able) return; val bg = getColor(R.color.bg); window.setBackgroundDrawableResource(R.color.bg); panel.setBackgroundColor(bg); listOf(status, detail).forEach { it.setTextColor(getColor(R.color.fg)) }; host.configured() }
    override fun onStart() { super.onStart(); here = true; engine.shown(true); if (engine.resting) { boot(); if (engine.stopped) wake() } }
    override fun onStop() { super.onStop(); here = false; engine.shown(false) }
    override fun onDestroy() { if (engine.ui === this) engine.ui = null; host.detach(this); super.onDestroy() }
}
