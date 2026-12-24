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

    override fun onCreate(s: Bundle?) { super.onCreate(s); engine = Engine.get(this); url = link(intent)
        root = FrameLayout(this); val p = (28 * d).toInt()
        panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(p, p, p, p); setBackgroundColor(getColor(R.color.bg)); isClickable = true }
        fun text(size: Float, t: String) = TextView(this).apply { textSize = size; text = t; setTextColor(getColor(R.color.fg)); gravity = Gravity.CENTER; setPadding(0, p / 4, 0, p / 4) }
        spin = ProgressBar(this).apply { visibility = View.GONE }; status = text(20f, "Claude Desktop on Android"); detail = text(14f, "Unofficial. This downloads Claude Desktop from Anthropic and a small Linux system for Claude Code: about 350 MB to download and 1.5 GB of space. Use Wi-Fi."); go = Button(this).apply { isAllCaps = false }
        listOf(spin, status, detail, go).forEach { panel.addView(it, LinearLayout.LayoutParams(-2, -2)) }; root.addView(panel); setContentView(root)
        val old = !WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT) || !WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)
        if (old) { status.text = "Update Android System WebView"; detail.text = "Version ${WebViewCompat.getCurrentWebViewPackage(this)?.versionName} is too old. Update it in the Play Store, then reopen this app."; go.visibility = View.GONE; return }
        host.attach(this); branding(); if (linux.installed) begin() else { go.text = "Set up"; go.setOnClickListener { askFolders { begin() } } }
    }
    private fun link(i: Intent?) = i?.data?.takeIf { it.scheme == "claude" }?.toString()
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); link(i)?.let { if (engine.link != null) engine.link!!.send(msg("openUrl", "url" to it)) else url = it }; i.getStringExtra("notify")?.let { engine.link?.send(msg("notify.click", "id" to it)) } }
    private fun begin() { go.visibility = View.GONE; spin.visibility = View.VISIBLE; detail.text = ""; engine.launch(WebSettings.getDefaultUserAgent(this), url); url = null; engine.ui = this }

    override fun step(s: String) { status.text = s }
    override fun connected() { status.text = "Opening Claude" }
    override fun ready() { if (panel.visibility == View.VISIBLE) panel.animate().alpha(0f).setDuration(150).withEndAction { panel.visibility = View.GONE; panel.alpha = 1f }; branding(); offerShortcut() }
    override fun stopped() { show("Claude is closed", ""); buttons("Open") }
    override fun failed(s: String) { show("Something went wrong", s); buttons("Try again") }
    private fun show(a: String, b: String) { panel.animate().cancel(); panel.alpha = 1f; panel.visibility = View.VISIBLE; spin.visibility = View.GONE; status.text = a; detail.text = b }

    // ---- Claude's own icon, read from the package this phone downloaded; this app does not ship a copy
    private fun icon() = android.graphics.BitmapFactory.decodeFile(File(linux.root, "opt/claude/current/resources/icon.png").path)
    private fun branding() { val b = runCatching { icon() }.getOrNull() ?: return; @Suppress("DEPRECATION") setTaskDescription(android.app.ActivityManager.TaskDescription("Claude", b)) }
    private fun offerShortcut(again: Boolean = false) { val p = getSharedPreferences("app", 0); val sm = getSystemService(android.content.pm.ShortcutManager::class.java); if ((!again && p.getBoolean("offered", false)) || !sm.isRequestPinShortcutSupported) return; val b = icon() ?: return; p.edit().putBoolean("offered", true).apply()
        // Launchers crop adaptive icons to the middle two thirds, so fill the edges with the icon's own colour.
        val full = android.graphics.Bitmap.createBitmap(432, 432, android.graphics.Bitmap.Config.ARGB_8888); android.graphics.Canvas(full).apply { drawColor(b.getPixel(b.width / 2, b.height / 25)); drawBitmap(b, null, android.graphics.Rect(66, 66, 366, 366), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)) }
        sm.requestPinShortcut(android.content.pm.ShortcutInfo.Builder(this, "claude").setShortLabel("Claude").setIcon(android.graphics.drawable.Icon.createWithAdaptiveBitmap(full)).setIntent(Intent(this, MainActivity::class.java).setAction(Intent.ACTION_MAIN)).build(), null) }
    private fun buttons(t: String) { go.visibility = View.VISIBLE; go.text = t; go.setOnClickListener { begin() }; go.setOnLongClickListener { more(); true }; detail.setOnClickListener { more() }; detail.append("\nTap here for shared folders, the log and the icon") }
    private fun more() { AlertDialog.Builder(this).setItems(arrayOf("Shared phone folders", "Copy log", "Add Claude to the Home screen")) { _, i -> when (i) { 0 -> askFolders { }; 1 -> getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("log", engine.logText())); else -> offerShortcut(true) } }.show() }

    private fun askFolders(then: () -> Unit) { ask(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE)) { ok -> if (!ok) { linux.folders = emptySet(); then(); return@ask }
        val names = Environment.getExternalStorageDirectory().listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") && it.name != "Android" }?.map { it.name }?.sorted().orEmpty().toTypedArray(); val on = linux.folders.toMutableSet()
        AlertDialog.Builder(this).setTitle("Which phone folders can Claude Code use?").setMultiChoiceItems(names, BooleanArray(names.size) { names[it] in on }) { _, i, c -> if (c) on += names[i] else on -= names[i] }.setPositiveButton("Continue") { _, _ -> linux.folders = on.toSet(); then() }.show() } }
    private fun ask(p: Array<String>, then: (Boolean) -> Unit) { if (p.all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }) then(true) else { after = then; requestPermissions(p, 7) } }
    fun microphone(then: (Boolean) -> Unit) = ask(arrayOf(Manifest.permission.RECORD_AUDIO), then)
    override fun onRequestPermissionsResult(c: Int, p: Array<out String>, r: IntArray) { val f = after; after = null; f?.invoke(r.isNotEmpty() && r.all { it == PackageManager.PERMISSION_GRANTED }) }

    fun chooseFiles(p: WebChromeClient.FileChooserParams, cb: ValueCallback<Array<Uri>>) { files?.onReceiveValue(null); files = cb; val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, p.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE); try { startActivityForResult(i, 8) } catch (e: ActivityNotFoundException) { files = null; cb.onReceiveValue(null) } }
    override fun onActivityResult(q: Int, r: Int, i: Intent?) { if (q != 8) return; val c = i?.clipData; files?.onReceiveValue(if (r != RESULT_OK) null else if (c != null) Array(c.itemCount) { c.getItemAt(it).uri } else i?.data?.let { arrayOf(it) }); files = null }
    fun download(u: String, cd: String?, mime: String?) { val x = Uri.parse(u); if (x.scheme != "https") { Toast.makeText(this, "This kind of download is not supported yet", Toast.LENGTH_LONG).show(); return }
        val n = URLUtil.guessFileName(u, cd, mime); val q = DownloadManager.Request(x).setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED).setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, n); CookieManager.getInstance().getCookie(u)?.let { q.addRequestHeader("Cookie", it) }
        ask(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE)) { ok -> if (ok) { getSystemService(DownloadManager::class.java).enqueue(q); Toast.makeText(this, "Downloading $n", Toast.LENGTH_SHORT).show() } } }

    /** Browses the Linux environment, where projects and shared folders live. */
    fun pick(dir: Boolean, save: Boolean, start: String, name: String?, done: (String?) -> Unit) { var at = start.takeIf { it.startsWith("/root") && linux.real(it).isDirectory } ?: "/root"; var ended = false; val field = EditText(this).apply { setText(name); hint = "File name" }
        fun end(v: String?) { if (!ended) { ended = true; done(v) } }
        fun show() { val real = linux.real(at); val phone = if (at == "/root/Phone") linux.folders.sorted().map { "$it/" } else null; val names = phone ?: real.listFiles()?.filter { !it.name.startsWith(".") && (it.isDirectory || !dir) }?.sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))?.map { if (it.isDirectory) it.name + "/" else it.name }.orEmpty(); val l = (if (at != "/root") listOf("‹ Back") else emptyList()) + names; var moved = false
            val b = AlertDialog.Builder(this).setTitle(at.replace("/root", "Home")).setItems(l.toTypedArray()) { _, i -> moved = true; val x = l[i]; when { x == "‹ Back" -> { at = at.substringBeforeLast('/'); show() }; x.endsWith("/") -> { at += "/" + x.dropLast(1); show() }; else -> end("$at/$x") } }.setOnDismissListener { if (!moved) end(null) }.setNegativeButton("Cancel", null)
            if (dir) b.setPositiveButton(if (save) "Save here" else "Use this folder") { _, _ -> if (!save) end(at) else { moved = true; AlertDialog.Builder(this).setTitle("Save as").setView(field).setPositiveButton("Save") { _, _ -> val n = field.text.toString().replace('/', '_'); end(if (n.isBlank() || n == "..") null else "$at/$n") }.setOnDismissListener { end(null) }.show() } }
            if (dir && at != "/root/Phone") b.setNeutralButton("New folder") { _, _ -> moved = true; val e = EditText(this); AlertDialog.Builder(this).setTitle("New folder").setView(e).setPositiveButton("Create") { _, _ -> val n = e.text.toString().trim().replace('/', '_'); if (n.isNotEmpty() && n != "." && n != ".." && File(real, n).mkdirs()) at += "/$n" }.setOnDismissListener { show() }.show() }
            b.show() }
        show() }

    @Deprecated("Deprecated in Java") override fun onBackPressed() { if (panel.visibility == View.VISIBLE || !host.back()) moveTaskToBack(true) }
    override fun onConfigurationChanged(c: android.content.res.Configuration) { super.onConfigurationChanged(c); host.state() }
    override fun onStart() { super.onStart(); engine.shown(true) }
    override fun onStop() { super.onStop(); engine.shown(false) }
    override fun onDestroy() { if (engine.ui === this) engine.ui = null; host.detach(this); super.onDestroy() }
}
