package dev.deskcompat

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.MutableContextWrapper
import android.graphics.Color
import android.net.Uri
import android.os.Message
import android.util.Base64
import android.view.View
import android.webkit.*
import android.widget.FrameLayout
import android.widget.Toast
import androidx.webkit.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.util.concurrent.*

/** Draws Electron's windows: each WebContents is a WebView, placed where Claude Desktop asks. */
@SuppressLint("SetJavaScriptEnabled", "RequiresFeature")
class WindowHost(private val app: Context, private val link: () -> HostLink?, private val linux: Linux) {
    // Views must outlive any one activity, so they get a context whose base can be swapped.
    private val a = MutableContextWrapper(android.view.ContextThemeWrapper(app, R.style.App)); val stage = FrameLayout(a); private val ui = android.os.Handler(android.os.Looper.getMainLooper())
    private var act: MainActivity? = null; private val hand = Handover(app); private val waiting = ArrayList<JSONObject>(); private val prefs = app.getSharedPreferences("app", 0); private var restored = false
    fun attach(x: MainActivity) { act = x; a.baseContext = x; (stage.parent as? android.view.ViewGroup)?.removeView(stage); x.root.addView(stage, 0, FrameLayout.LayoutParams(-1, -1)); val l = waiting.toList(); waiting.clear(); l.forEach(::handle); state() }
    fun detach(x: MainActivity) { if (act !== x) return; act = null; dialogs.forEach { (d, m) -> if (m != null) { d.setOnDismissListener(null); waiting += m }; d.dismiss() }; dialogs.clear(); unfill(); keys(null); (stage.parent as? android.view.ViewGroup)?.removeView(stage); a.baseContext = android.view.ContextThemeWrapper(app, R.style.App) }
    /** Off screen, a page Android removed stays removed: loading it again would only get it removed again. */
    private var visible = true
    fun visible(on: Boolean) { visible = on; if (on) { noticeCookies(); wcs.values.filter { it.gone != null }.forEach(::tellGone) } }
    /** Claude reloads lost pages itself, with its own pauses. Step in only if it has not. */
    private fun tellGone(w: Wc) { val r = w.gone ?: return; w.gone = null; ev(w, "gone", "reason" to r); ui.postDelayed({ if (wcs[w.id] === w && w.web.url == null && w.gone == null) reload(w) }, if (ours(w.url)) 20_000 else 2_000) }
    private fun reload(w: Wc) { w.failed = false; if (w.web.url == null && w.url.isNotEmpty()) w.web.loadUrl(w.url) else w.web.reload() }
    private fun noticeCookies() = claude()?.let { ev(it, "cookies") }
    /** The network is back: reload pages that failed without it. */
    fun online() = wcs.values.filter { it.offline }.forEach { it.offline = false; it.failed = false; it.web.reload() }
    /** Android may end the process any time after this, so put sign-in cookies on disk now. */
    fun saveState() { wcs.values.map { it.partition }.toSet().plus("").forEach { jar(it).flush() } }
    private fun remember(url: String) { val u = Uri.parse(url); if ("incognito" in url.lowercase()) return // leaves no trace, also not here
        if (u.host == "claude.ai" && u.path.orEmpty().length > 1 && !Regex("^/(login|logout|oauth|sso|magic|onboarding|verify|auth|api|new).*").matches(u.path!!)) prefs.edit().putString("page", url).putLong("pageAt", System.currentTimeMillis()).apply() else if (u.path == "/new" || u.path == "/" || u.path == "/logout") prefs.edit().remove("page").apply() }
    /** The slash matters: claude.ai.example.com is someone else. */
    private fun ours(u: String) = u == "https://claude.ai" || u.startsWith("https://claude.ai/")
    private fun claude() = wcs.values.firstOrNull { it.partition.isEmpty() && ours(it.url) }
    /** An open incognito chat exists nowhere else, so stopping would lose it. */
    fun fleeting() = wcs.values.any { it.partition.isEmpty() && "incognito" in it.url.lowercase() }
    fun drawn(then: (Boolean) -> Unit) = await(DRAWN, then); fun usable(then: (Boolean) -> Unit) = await(USABLE, then)
    fun timing(then: (String) -> Unit) { claude()?.web?.evaluateJavascript(TIMING) { then(it.orEmpty().trim('"')) } }
    private fun await(js: String, then: (Boolean) -> Unit) { val end = android.os.SystemClock.uptimeMillis() + 3000
        fun look() { val w = claude(); if (w == null || w.offline || android.os.SystemClock.uptimeMillis() > end) return then(false); w.web.evaluateJavascript(js) { r -> if (r == "true") then(true) else ui.postDelayed(::look, 40) } }
        look() }
    // ---- Claude's page starts loading before Claude asks for it, set up exactly as it was at the last start. What it says is held until
    //      Claude asks for the same page, set up the same way. If anything differs, it is thrown away and the page loads as usual.
    private val kept = java.io.File(app.filesDir, "early.json"); @Volatile private var early: Wc? = null; private val held = ArrayList<JSONObject>(); private var adopted = 0; var note: (String) -> Unit = {}
    private fun openEarly(): Boolean { val s = runCatching { JSONObject(kept.readText()) }.getOrNull() ?: return false; val secret = java.util.UUID.randomUUID().toString() + java.util.UUID.randomUUID()
        val w = Wc(EARLY, JSONObject().put("ua", s.getString("ua")).put("transparent", s.getBoolean("transparent")).put("secret", secret).put("token", java.util.UUID.randomUUID().toString())); w.cfg.put("script", Early.fill(s.getString("script"), secret, w.cfg.getString("token")))
        synchronized(held) { held.clear(); adopted = 0 }; w.start = s.getString("url"); w.web = build(w); w.web.settings.userAgentString = s.getString("agent"); early = w
        stage.addView(w.web, 0, FrameLayout.LayoutParams(-1, -1)); w.web.loadUrl(if (Resume.isHome(w.start)) Resume.at(w.start, page()) else w.start); return true }
    private fun dropEarly(why: String) { val e = early ?: return; early = null; synchronized(held) { adopted = EARLY; held.clear() }; stage.removeView(e.web); e.web.destroy(); note("early page not used: $why") }
    /** True if the page Claude asks for is the one already loading. */
    private fun adopt(w: Wc, url: String): Boolean { if (w.partition.isNotEmpty() || !ours(url)) return false; val agent = w.web.settings.userAgentString; val script = Early.plain(w.cfg.getString("script"), w.cfg.getString("secret")); val clear = w.cfg.optBoolean("transparent")
        if (script != null && Resume.isHome(url)) { val s = JSONObject().put("script", script).put("ua", w.cfg.optString("ua")).put("agent", agent).put("transparent", clear).put("url", url).toString(); kotlin.concurrent.thread(name = "early") { runCatching { val t = java.io.File(app.filesDir, "early.part"); t.writeText(s); t.renameTo(kept) } } }
        val e = early ?: return false
        val why = when { e.failed || e.offline -> "it did not load"; script == null || !Early.same(script, Early.plain(e.cfg.getString("script"), e.cfg.getString("secret"))) -> "Claude changed"; url != e.start -> "another page was asked for"; agent != e.web.settings.userAgentString || clear != e.cfg.optBoolean("transparent") -> "other settings"; else -> null }
        if (why != null) { dropEarly(why); return false }
        early = null; restored = true; e.place = w.place; e.zoom = w.zoom; e.loadId = w.loadId; size(e); val old = w.web; val l = link()
        l?.send(msg("wc.token", "wc" to w.id, "token" to e.cfg.getString("token")))
        synchronized(held) { e.id = w.id; wcs[w.id] = e; adopted = w.id; held.forEach { l?.send(it.put("wc", w.id)) }; held.clear() }
        e.proxy?.let { p -> w.queue.forEach(p::postMessage) } ?: e.queue.addAll(0, w.queue); remember(e.url); jar("").flush(); if (e.place != null) place(e)
        (old.parent as? FrameLayout)?.removeView(old); ui.postDelayed({ old.destroy() }, 3000) // it may still owe Claude an answer
        if (e.done) { send(JSONObject().put("re", e.loadId).put("result", JSONObject())); e.loadId = 0 }; note("early page used"); if (e.drawn) (e.web.webViewClient as Client).shown(); return true }
    private fun page() = prefs.getString("page", null)?.takeIf { System.currentTimeMillis() - prefs.getLong("pageAt", 0) < 7 * 86_400_000L }
    /** On a full start, Claude opens a home page. Go to the page that was open last instead. */
    private fun resume(url: String): String { if (restored || !Resume.isHome(url)) return url; restored = true; return Resume.at(url, page()) }

    private inner class Wc(@Volatile var id: Int, val cfg: JSONObject) { var done = false; var drawn = false; var start = ""; lateinit var web: WebView; var proxy: JavaScriptReplyProxy? = null; val queue = ArrayList<String>(); var url = ""; var ua = cfg.optString("ua"); var place: JSONObject? = null; var loadId = 0; var failed = false; var broken = false; var offline = false; var why = "ERR_FAILED"; var gone: String? = null; var named: Pair<String, String>? = null; var zoom = 1.0; val input = Input({ id }, ::send); val frames = ArrayList<JavaScriptReplyProxy>(); val saving = HashSet<String>(); val secret = cfg.getString("secret"); val partition = cfg.optString("partition"); val direct = cfg.optBoolean("direct") }
    private class Win(val box: FrameLayout, val main: Boolean, var b: JSONObject, var shown: Boolean = false, var sent: String = "")
    private class Fetch { val head = CompletableFuture<JSONObject>(); val body = LinkedBlockingQueue<Any>() }
    private val wcs = ConcurrentHashMap<Int, Wc>(); private val wins = LinkedHashMap<Int, Win>(); private val fetches = ConcurrentHashMap<String, Fetch>(); private val syncs = ConcurrentHashMap<String, CompletableFuture<JSONObject>>(); private val navs = HashMap<String, Pair<Wc, String>>(); private val asks = ConcurrentHashMap<String, CompletableFuture<String>>()
    private val seq = java.util.concurrent.atomic.AtomicInteger(); private val d get() = a.resources.displayMetrics.density; private var healthy = false; var onShown: () -> Unit = {}; private var theme = "system"; private val dialogs = HashMap<AlertDialog, JSONObject?>()
    private fun send(m: JSONObject) { if (m.optInt("wc") == EARLY) synchronized(held) { when (adopted) { 0 -> { held += m; return }; EARLY -> return; else -> m.put("wc", adopted) } }; link()?.send(m) }
    private fun ev(w: Wc, e: String, vararg kv: Pair<String, Any?>) = send(msg("wc.event", "wc" to w.id, "e" to e, *kv))
    private fun hist(v: WebView) = v.copyBackForwardList().let { l -> arrayOf<Pair<String, Any?>>("at" to l.currentIndex, "hist" to JSONArray((0 until l.size).map { l.getItemAtIndex(it) }.map { JSONObject().put("url", unmap(it.url)).put("title", it.title.orEmpty()) })) }
    private fun re(m: JSONObject, r: Any?) = send(JSONObject().put("re", m.getInt("id")).put("result", r ?: JSONObject.NULL))

    init {
        ServiceWorkerController.getInstance().setServiceWorkerClient(object : ServiceWorkerClient() { override fun shouldInterceptRequest(r: WebResourceRequest) = if (r.url.path?.endsWith(SYNC) == true) sync(r) else null })
        stage.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob -> if (r - l != or - ol || b - t != ob - ot) stage.post { wins.values.forEach(::fit); wcs.values.forEach(::place); ui.removeCallbacks(settle); ui.postDelayed(settle, 80); if (keyboard()) ui.postDelayed(::reveal, 200) } }
        // The space for the keyboard, bars and camera cut-out is already taken off this view. New WebViews would take the keyboard off a second time if they heard of it.
        stage.setOnApplyWindowInsetsListener { _, i -> if (android.os.Build.VERSION.SDK_INT >= 30) android.view.WindowInsets.CONSUMED else @Suppress("DEPRECATION") i.consumeSystemWindowInsets().consumeStableInsets().consumeDisplayCutout() }
    }
    /** Sizes pass through odd steps while the phone turns or the keyboard moves; Claude hears only where they end. */
    private val settle = Runnable { sizes() }
    private fun sizes() { state(false); wins.filter { it.value.main }.forEach { (id, w) -> resized(id, w) } }
    /** With little room left, such as sideways, the text box can end up below the edge. Moves nothing that is already in view. */
    private fun reveal() { if (keyboard()) wcs.values.firstOrNull { it.web.hasFocus() }?.web?.evaluateJavascript(REVEAL, null) }
    /** How much the keyboard takes. It shrinks the page directly. Claude's window code, written for computers, never hears about it. */
    @Suppress("DEPRECATION") private fun covered() = stage.rootWindowInsets?.let { (it.systemWindowInsetBottom - it.stableInsetBottom).coerceAtLeast(0) } ?: 0
    private fun keyboard() = covered() > 0
    private fun size() = JSONObject().put("x", 0).put("y", 0).put("width", (stage.width / d).toInt()).put("height", ((stage.height + covered() + (bar?.height ?: 0)) / d).toInt())
    private fun resized(id: Int, w: Win) { if (stage.width == 0) return; val n = size(); if (n.toString() == w.sent) return; w.sent = n.toString(); w.b = n; send(msg("win.resized", "win" to id, "bounds" to w.b)) }
    private fun dark() = when (theme) { "dark" -> true; "light" -> false; else -> a.resources.configuration.uiMode and 48 == 32 }
    @Suppress("DEPRECATION") private fun paint(w: Wc) = paint(w.web)
    @Suppress("DEPRECATION") private fun paint(v: WebView) { if (WebViewFeature.isFeatureSupported(WebViewFeature.FORCE_DARK)) { WebSettingsCompat.setForceDark(v.settings, if (dark()) WebSettingsCompat.FORCE_DARK_ON else WebSettingsCompat.FORCE_DARK_OFF); if (WebViewFeature.isFeatureSupported(WebViewFeature.FORCE_DARK_STRATEGY)) WebSettingsCompat.setForceDarkStrategy(v.settings, WebSettingsCompat.DARK_STRATEGY_WEB_THEME_DARKENING_ONLY) } }
    fun configured() { wcs.values.forEach { paint(it); size(it) }; wins.values.forEach(::fit); wcs.values.forEach(::place); ui.removeCallbacks(settle); ui.postDelayed(settle, 80) }
    /** The phone's text size counts up to 130%: Claude's rows and buttons have fixed heights that cut off anything larger. */
    private fun size(w: Wc, v: WebView = w.web) { v.settings.textZoom = (100 * w.zoom * a.resources.configuration.fontScale.coerceIn(0.85f, 1.3f)).toInt() }
    private var told = ""; private fun may(p: String) = if (app.checkSelfPermission(p) == android.content.pm.PackageManager.PERMISSION_GRANTED) "granted" else "not-determined"
    fun state(again: Boolean = true) { if (stage.width == 0) return; val m = size().apply { remove("x"); remove("y") }.put("scale", d.toDouble()).put("dark", a.resources.configuration.uiMode and 48 == 32).put("media", JSONObject().put("microphone", may(android.Manifest.permission.RECORD_AUDIO)).put("camera", may(android.Manifest.permission.CAMERA))); if (!again && m.toString() == told) return; told = m.toString(); send(msg("state", "state" to m)) }
    fun clear() { dropEarly("Claude stopped"); cool(); unfill(); keys(null); dialogs.keys.forEach { it.setOnDismissListener(null); it.dismiss() }; dialogs.clear(); wcs.values.forEach { it.web.destroy() }; wcs.clear(); wins.clear(); stage.removeAllViews(); fetches.values.forEach { it.head.cancel(true); it.body.put(END) }; syncs.values.forEach { it.cancel(true) }; asks.values.forEach { it.complete("block") }; asks.clear(); fetches.clear(); syncs.clear(); navs.clear(); waiting.clear(); healthy = false; restored = false }

    // ---- custom schemes ride on https hosts that cannot exist, which gives them a proper secure origin
    private fun map(u: String) = Regex("^([a-z][a-z0-9+.-]*)://([^/?#]*)(.*)$", RegexOption.IGNORE_CASE).find(u)?.let { val (s, h, r) = it.destructured; if (s == "https" || s == "http") u else "https://${h.ifEmpty { "local" }}.$s$FAKE${r.ifEmpty { "/" }}" } ?: u
    private fun unmap(u: String) = Regex("^https://(.*)\\.([a-z0-9+-]+)\\.cda\\.invalid(.*)$").find(u)?.let { val (h, s, r) = it.destructured; "$s://${if (h == "local") "" else h}$r" } ?: u
    private fun origin(u: String) = Uri.parse(u).let { "${it.scheme}://${it.encodedAuthority}" }

    /** Called on the link's reader thread. Replies that a blocked thread waits for are completed right here. */
    fun onMessage(m: JSONObject) { when (m.getString("t")) {
        "fetch.head" -> fetches[m.getString("rid")]?.head?.complete(m)
        "fetch.data" -> fetches[m.getString("rid")]?.body?.put(Base64.decode(m.getString("d"), Base64.DEFAULT))
        "fetch.end" -> fetches.remove(m.getString("rid"))?.let { if (!it.head.isDone) it.head.completeExceptionally(java.io.IOException(m.optString("error", "no response"))); it.body.put(END) }
        "request.answer" -> asks.remove(m.getString("rid"))?.complete(m.optString("r"))
        "ipc.reply" -> syncs.remove(m.optString("rid"))?.complete(m) ?: ui.post { wcs[m.getInt("wc")]?.let { post(it, m.put("k", "reply")) } }
        else -> ui.post { try { handle(m) } catch (e: Exception) { android.util.Log.e("cda", "message ${m.optString("t")}", e); if (m.has("id")) send(JSONObject().put("re", m.getInt("id")).put("error", "$e")) } }
    } }
    private fun post(w: Wc, m: JSONObject) { val p = w.proxy; if (p == null) { if (m.optString("k") != "reply") w.queue += m.toString() } else p.postMessage(m.toString()) }

    private val needsScreen = setOf("dialog", "menu", "open", "save", "openExternal", "openPath", "wc.print", "download", "win.minimize", "media.ask")
    private fun handle(m: JSONObject) { if (act == null && m.getString("t") in needsScreen) { waiting += m; return }; val w = if (m.has("wc")) wcs[m.getInt("wc")] else null
        when (m.getString("t")) {
        "wc.create" -> { val n = Wc(m.getInt("wc"), m); n.web = build(n); wcs[n.id] = n }
        "wc.load" -> w?.let { it.loadId = m.getInt("id"); it.failed = false; if (m.optString("ua").isNotEmpty()) it.web.settings.userAgentString = m.getString("ua"); if (m.optString("url") == "about:blank") { it.web.loadUrl("about:blank") } else if (m.getString("url").startsWith("data:") && m.optString("base").isNotEmpty()) it.web.loadDataWithBaseURL(m.getString("base"), Uri.decode(m.getString("url").substringAfter(',')), "text/html", "utf-8", null) else map(m.getString("url")).let { u -> if (!adopt(it, u)) it.web.loadUrl(resume(u)) } } ?: re(m, JSONObject().put("error", "ERR_ABORTED"))
        "wc.post" -> w?.let { post(it, m.getJSONObject("m")) }
        "wc.eval" -> w?.web?.evaluateJavascript(m.getString("code")) { r -> re(m, if (r == null) null else JSONArray("[$r]").get(0)) } ?: send(JSONObject().put("re", m.getInt("id")).put("error", "the page was closed"))
        "wc.css" -> { val k = JSONObject.quote("cda-" + m.getString("key")); w?.web?.evaluateJavascript(if (m.isNull("css")) "document.getElementById($k)?.remove()" else "(()=>{const s=document.createElement('style');s.id=$k;s.textContent=${JSONObject.quote(m.getString("css"))};document.documentElement.append(s)})()", null); re(m, true) }
        "wc.place" -> w?.let { it.place = m; place(it) }
        "wc.go" -> w?.let { it.failed = false; it.web.goBackOrForward(m.getInt("offset")) }; "wc.reload" -> w?.let(::reload); "wc.stop" -> w?.web?.stopLoading(); "wc.focus" -> w?.web?.let { if (!it.hasFocus()) it.requestFocus() }
        "wc.zoom" -> w?.let { it.zoom = m.getDouble("zoom"); size(it) }; "wc.ua" -> w?.web?.settings?.userAgentString = m.getString("ua")
        "wc.find" -> w?.web?.let { if (m.isNull("text")) it.clearMatches() else it.findAllAsync(m.getString("text")) }
        "wc.edit" -> if (m.getString("cmd") == "paste") hand.paste { o -> o.optString("text").takeIf { it.isNotEmpty() }?.let { ui.post { w?.web?.evaluateJavascript("document.execCommand('insertText',false,${JSONObject.quote(it)})", null) } } } else w?.web?.evaluateJavascript("document.execCommand(${JSONObject.quote(m.getString("cmd"))})", null)
        "wc.destroy" -> w?.let { wcs.remove(it.id); (it.web.parent as? FrameLayout)?.removeView(it.web); it.web.destroy() }
        "wc.capture" -> capture(w, m)
        "win.create" -> { val main = m.optBoolean("main"); val box = FrameLayout(a).apply { visibility = View.GONE; if (!main) elevation = 8 * d; if (!m.optBoolean("transparent")) setBackgroundColor(a.getColor(R.color.bg)) }; val n = Win(box, main, m.getJSONObject("bounds")); wins[m.getInt("win")] = n; stage.addView(box); fit(n); if (main) resized(m.getInt("win"), n) }
        "win.show" -> wins[m.getInt("win")]?.let { it.shown = true; it.box.visibility = View.VISIBLE; front(it.box) }; "win.focus" -> wins[m.getInt("win")]?.takeIf { it.shown }?.let { front(it.box) }
        "win.hide" -> wins[m.getInt("win")]?.let { it.shown = false; it.box.visibility = View.GONE }; "win.minimize" -> if (wins[m.getInt("win")]?.main == true) act!!.moveTaskToBack(true)
        "win.bounds" -> wins[m.getInt("win")]?.let { it.b = m.getJSONObject("bounds"); fit(it) }; "win.destroy" -> wins.remove(m.getInt("win"))?.let { stage.removeView(it.box) }
        "answer" -> navs.remove(m.getString("rid"))?.let { (v, u) -> if (m.optBoolean("ok") && wcs[v.id] === v) { v.failed = false; v.web.loadUrl(u) } }
        "cookies.get", "cookies.set", "cookies.remove", "cookies.header", "cookies.store" -> cookies(m)
        "ses.clear" -> { val p = m.optString("partition"); if (p.isEmpty()) { dropEarly("Claude cleared its data"); kept.delete() }; if (m.getString("what") == "cache") wcs.values.firstOrNull { it.partition == p }?.web?.clearCache(true) else clearData(p, strings(m, "kinds"), strings(m, "origins")); if (m.has("id")) re(m, true) }
        "openExternal" -> { val u = Uri.parse(m.getString("url")).normalizeScheme(); if (u.scheme in setOf("https", "http", "mailto", "tel", "sms")) { act!!.startActivity(Intent(Intent.ACTION_VIEW, u).addCategory(Intent.CATEGORY_BROWSABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); re(m, true) } else send(JSONObject().put("re", m.getInt("id")).put("error", "blocked link type")) }
        "openPath" -> { val p = m.getString("path"); val f = linux.real(p); if (!f.exists()) throw java.io.FileNotFoundException("$p does not exist"); hand.open(act!!, f, p, m.optBoolean("show")); if (m.has("id")) re(m, true) }
        "download" -> act!!.download(m.getString("url"), null, null, null)
        "clip" -> hand.copy(m); "clip.read" -> hand.paste { re(m, it) }
        "media.ask" -> act!!.media(listOf(m.optString("kind"))) { re(m, it) }
        "wc.print" -> { w?.let(::print); re(m, w != null) }
        "key.done" -> m.optString("rid").let { k -> wcs.values.forEach { it.input.done(k, m.optBoolean("took")) } }
        "toast", "error" -> Toast.makeText(a, m.optString("text", m.optString("title")), Toast.LENGTH_LONG).show()
        "dialog" -> dialog(m); "menu" -> menu(m, m.getJSONArray("items"))
        "open" -> { val p = m.getJSONArray("properties").toString(); val into = m.optString("into"); val types = m.optJSONArray("filters")?.let { l -> (0 until l.length()).flatMap { i -> l.getJSONObject(i).optJSONArray("extensions").let { e -> List(e?.length() ?: 0) { e!!.getString(it).lowercase() } } } }.orEmpty()
            act!!.pick("openDirectory" in p, false, m.optString("defaultPath"), null, if ("*" in types) emptyList() else types, { l -> hand.bring(l, linux.real(into)).map { into + "/" + it.relativeTo(linux.real(into)).path } }, "multiSelections" in p) { re(m, JSONArray(it)) } }
        "save" -> { val f = m.optString("defaultPath"); act!!.pick(true, true, f.substringBeforeLast('/', ""), f.substringAfterLast('/').ifEmpty { "file" }) { re(m, it.firstOrNull()) } }
        "theme" -> { theme = m.optString("source", "system"); wcs.values.forEach(::paint) }; "relaunch", "app.focus", "ses.ua" -> {}
        else -> if (m.has("id")) re(m, null)
    } }

    private fun print(w: Wc) { val x = act ?: return; val t = w.web.title.orEmpty().ifEmpty { "Claude" }; x.getSystemService(android.print.PrintManager::class.java).print(t, w.web.createPrintDocumentAdapter(t), null) }
    private fun capture(w: Wc?, m: JSONObject) { val v = w?.web; if (v == null || v.width == 0 || v.height == 0) return re(m, null); val o = m.optJSONObject("rect"); fun at(k: String, all: Int) = o?.let { (it.optDouble(k, 0.0) * d).toInt() } ?: all
        val x = at("x", 0).coerceIn(0, v.width - 1); val y = at("y", 0).coerceIn(0, v.height - 1); val b = android.graphics.Bitmap.createBitmap(at("width", v.width).coerceIn(1, v.width - x), at("height", v.height).coerceIn(1, v.height - y), android.graphics.Bitmap.Config.ARGB_8888)
        v.draw(android.graphics.Canvas(b).apply { translate(-(x + v.scrollX).toFloat(), -(y + v.scrollY).toFloat()) }); kotlin.concurrent.thread(name = "capture") { re(m, hand.encode(b)); b.recycle() } }

    private var full: Pair<View, WebChromeClient.CustomViewCallback>? = null
    private fun fill(v: View, cb: WebChromeClient.CustomViewCallback) { unfill(); full = v to cb; v.elevation = 100 * d; v.setBackgroundColor(Color.BLACK); stage.addView(v, FrameLayout.LayoutParams(-1, -1)) }
    private fun unfill(tell: Boolean = true) { val (v, cb) = full ?: return; full = null; stage.removeView(v); if (tell) cb.onCustomViewHidden() }

    // ---- phone keyboards lack the keys a terminal needs, so a row of them stands below the page while one has the cursor
    private var bar: android.widget.LinearLayout? = null; private var typing: Wc? = null
    private fun keys(w: Wc?) { val x = act; typing = w; if (w != null && bar != null) return; bar?.let { (it.parent as? android.view.ViewGroup)?.removeView(it) }; bar = null; room(0)
        if (w == null || x == null || a.resources.configuration.hardKeyboardHidden == android.content.res.Configuration.HARDKEYBOARDHIDDEN_NO) return; val h = (44 * d).toInt()
        bar = android.widget.LinearLayout(x).apply { setBackgroundColor(x.getColor(R.color.surface)); for ((t, code, meta) in Input.TERMINAL) addView(android.widget.TextView(x).apply { text = t; gravity = android.view.Gravity.CENTER; textSize = 15f; setTextColor(x.getColor(R.color.on_surface)); isFocusable = false; isClickable = true; setOnClickListener { typing?.let { it.input.press(it.web, code, meta) } } }, android.widget.LinearLayout.LayoutParams(0, -1, 1f)) }
        x.root.addView(bar, 1, FrameLayout.LayoutParams(-1, h, android.view.Gravity.BOTTOM)); room(h) }
    private fun room(h: Int) { val lp = stage.layoutParams as? FrameLayout.LayoutParams ?: return; if (lp.bottomMargin != h) { lp.bottomMargin = h; stage.layoutParams = lp } }

    private fun strings(m: JSONObject, k: String) = m.optJSONArray(k)?.let { l -> List(l.length()) { l.getString(it) } }
    /** Clears exactly what was asked for: null kinds or origins mean all of them. */
    private fun clearData(p: String, kinds: List<String>?, origins: List<String>?) { if (p.isNotEmpty() && profile(p) == null) return // old WebViews keep one shared store; never clear Claude's own sign-in through it
        val j = jar(p); val s = store(p); val storage = kinds == null || kinds.any { it != "cookies" }; val cookies = kinds == null || "cookies" in kinds
        if (origins == null) { if (cookies) j.removeAllCookies(null); if (storage) s.deleteAllData() } else for (o in origins) { val u = map(o); if (storage) s.deleteOrigin(origin(u)); if (cookies) j.getCookie(u)?.split("; ")?.forEach { expire(j, u, it.substringBefore('=')) } } }
    /** Removes a cookie whether it was set for this host alone or for a parent domain, on any path. */
    private fun expire(j: CookieManager, u: String, name: String, then: () -> Unit = {}) { val h = Uri.parse(u).host.orEmpty(); val l = h.split('.'); val domains = listOf("") + (0..(l.size - 2).coerceAtLeast(-1)).filter { l.size >= 2 }.map { "; Domain=" + l.drop(it).joinToString(".") }
        val paths = (if (WebViewFeature.isFeatureSupported(WebViewFeature.GET_COOKIE_INFO)) CookieManagerCompat.getCookieInfo(j, u).filter { it.substringBefore('=') == name }.mapNotNull { c -> c.split(";").map { it.trim() }.firstOrNull { it.startsWith("Path=", true) }?.substringAfter('=') } else emptyList()) + "/"
        val all = paths.distinct().flatMap { q -> domains.map { "$name=; Path=$q; Max-Age=0$it" + if (u.startsWith("https")) "; Secure" else "" } }; var left = all.size; all.forEach { c -> j.setCookie(u, c) { if (--left == 0) then() } } }

    private fun fit(w: Win) { val sw = stage.width; val sh = stage.height; val lp = FrameLayout.LayoutParams(-1, -1); if (!w.main && sw > 0) { lp.width = minOf((w.b.getInt("width") * d).toInt(), sw); lp.height = minOf((w.b.getInt("height") * d).toInt(), sh); lp.gravity = android.view.Gravity.CENTER }; val was = w.box.layoutParams; if (was == null || was.width != lp.width || was.height != lp.height) w.box.layoutParams = lp }
    private fun place(w: Wc) { val m = w.place ?: return; val old = w.web.parent as? FrameLayout; val win = if (m.isNull("win")) null else wins[m.getInt("win")]; if (win == null) { old?.removeView(w.web); return }
        if (old !== win.box) { old?.removeView(w.web); win.box.addView(w.web) }
        val b = m.getJSONObject("bounds"); val lp = FrameLayout.LayoutParams((b.getDouble("width") * d).toInt(), (b.getDouble("height") * d).toInt()).apply { leftMargin = (b.getDouble("x") * d).toInt(); topMargin = (b.getDouble("y") * d).toInt() }
        // Whole-window views match exactly, so rounding never leaves a hairline gap.
        if (b.getInt("x") == 0 && Math.abs(b.getInt("width") - win.b.getInt("width")) <= 1) lp.width = -1; if (b.getInt("y") + b.getInt("height") >= win.b.getInt("height") - 1) lp.height = -1 // fills what is left below its top margin, also while the keyboard is open
        // A pane that ends above the window's edge, such as a preview, must make room for the keyboard too.
        else if (win.main && covered() > 0 && lp.topMargin + lp.height > stage.height && stage.height - lp.topMargin > 120 * d) lp.height = stage.height - lp.topMargin
        val was = w.web.layoutParams as? FrameLayout.LayoutParams; if (was == null || was.width != lp.width || was.height != lp.height || was.leftMargin != lp.leftMargin || was.topMargin != lp.topMargin) w.web.layoutParams = lp
        val z = m.optInt("z").toFloat(); if (w.web.translationZ != z) w.web.translationZ = z; val vis = if (m.optBoolean("visible", true)) View.VISIBLE else View.INVISIBLE; if (w.web.visibility != vis) w.web.visibility = vis }
    private fun front(b: View) { if (stage.indexOfChild(b) != stage.childCount - 1) b.bringToFront() }

    // ---- web views
    private fun profile(p: String) = if (p.isEmpty() || !WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) null else ProfileStore.getInstance().getOrCreateProfile(p.replace(Regex("[^A-Za-z0-9_-]"), "_").take(40) + "-" + java.util.UUID.nameUUIDFromBytes(p.toByteArray())) // two names must never share a profile
    private fun jar(p: String): CookieManager = profile(p)?.cookieManager ?: CookieManager.getInstance(); private fun store(p: String): WebStorage = profile(p)?.webStorage ?: WebStorage.getInstance()
    private fun build(w: Wc): WebView { val v = WebView(a); profile(w.partition)?.let { WebViewCompat.setProfile(v, it.name) }
        v.settings.apply { javaScriptEnabled = true; domStorageEnabled = true; databaseEnabled = true; useWideViewPort = false; loadWithOverviewMode = false; mediaPlaybackRequiresUserGesture = false; allowFileAccess = false; allowContentAccess = false; javaScriptCanOpenWindowsAutomatically = true; setSupportMultipleWindows(true); setSupportZoom(false); builtInZoomControls = false; // zooming moves the page when a text box gets focus
             // Like Electron: a page is always as wide as its window. Otherwise pages made only for Desktop come out 980 wide.
             mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW; if (w.ua.isNotEmpty()) userAgentString = w.ua }
        paint(v); size(w, v)
        // Keep the page's process important even while the app is in the background, so it has less to catch up on.
        v.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false); v.setBackgroundColor(if (w.cfg.optBoolean("transparent")) Color.TRANSPARENT else a.getColor(R.color.bg)); jar(w.partition).setAcceptThirdPartyCookies(v, true); v.overScrollMode = View.OVER_SCROLL_NEVER; v.isVerticalScrollBarEnabled = false; v.isHorizontalScrollBarEnabled = false
        if (!w.direct) { WebViewCompat.addWebMessageListener(v, "__cdaPost", setOf("*")) { _, message, source, isMain, proxy -> val t = message.data ?: return@addWebMessageListener; if (isMain) fromPage(w, t, source, proxy) else fromFrame(w, t, proxy) }
        WebViewCompat.addDocumentStartJavaScript(v, w.cfg.getString("script"), setOf("*")) }
        v.setDownloadListener { url, ua, cd, mime, _ -> val name = w.named?.takeIf { it.first == url }?.second; if (w.direct) Unit else if (url.startsWith("blob:")) { if (w.partition.isEmpty()) blob(w, url) } else if (Uri.parse(url).host?.endsWith(FAKE) == true) relay(w, url, cd, mime, name) else act?.download(url, cd, mime, ua, name) }
        v.setOnTouchListener { x, e -> w.input.touch(x, e); false }; v.setOnKeyListener { x, _, e -> w.input.key(x, e) }
        v.webViewClient = Client(w); v.webChromeClient = Chrome(w); return v }

    /** Only the page or frame that made a blob: address can read it. */
    private fun blob(w: Wc, url: String) { if (url.startsWith("blob:" + origin(w.url) + "/")) return post(w, msg("", "k" to "blob", "url" to url)); w.saving += url; w.frames.forEach { runCatching { it.postMessage(JSONObject().put("url", url).toString()) } } }
    private fun fromFrame(w: Wc, text: String, proxy: JavaScriptReplyProxy) { val m = runCatching { JSONObject(text) }.getOrNull() ?: return; when (m.optString("t")) {
        "frame" -> { if (w.frames.size >= 64) w.frames.removeAt(0); w.frames += proxy }
        "blob" -> if (m.optString("url") in w.saving) { if (m.has("err") || m.optBoolean("last")) w.saving -= m.getString("url"); act?.saveBlob(m) } } }
    private fun relay(w: Wc, url: String, cd: String?, mime: String?, name: String?) = kotlin.concurrent.thread(name = "relay") { val r = viaMain(w, url, "GET", emptyMap(), "other"); val f = hand.given("relay-${seq.incrementAndGet()}")
        val ok = r.statusCode < 400 && runCatching { r.data.use { i -> f.outputStream().use { i.copyTo(it) } } }.isSuccess; ui.post { if (ok) act?.keep(f, FileName.of(url, cd, name, MimeTypeMap.getSingleton().getExtensionFromMimeType(mime ?: r.mimeType)), true) else { f.delete(); Toast.makeText(app, "Download failed", Toast.LENGTH_LONG).show() } } }

    private fun fromPage(w: Wc, text: String, source: Uri, proxy: JavaScriptReplyProxy) { val m = runCatching { JSONObject(text) }.getOrNull() ?: return; when (m.optString("t")) {
        "blob" -> if (w.partition.isEmpty()) act?.saveBlob(m)
        "open" -> send(msg("wc.open", "wc" to w.id, "url" to unmap(m.getString("url")), "top" to true))
        "print" -> print(w); "terminal" -> if (m.optBoolean("on")) keys(w) else ui.postDelayed({ if (typing === w) w.web.evaluateJavascript("!!document.activeElement?.closest('.xterm')") { if (it != "true" && typing === w) keys(null) } }, 150)
        "clip.write" -> if (w.partition.isEmpty() && ours("$source")) hand.copy(JSONObject().put("image", m.getString("image")))
        "clip.read" -> if (w.partition.isEmpty() && ours("$source")) hand.paste { o -> ui.post { post(w, o.put("k", "clip").put("rid", m.getInt("rid")).put("doc", m.getString("doc"))) } }
        "named" -> w.named = m.getString("url") to m.getString("name")
        "ready" -> { w.proxy = proxy; w.queue.forEach(proxy::postMessage); w.queue.clear(); if (BuildConfig.DEBUG) android.util.Log.i("cda", "page ready ${source} exposes ${m.optJSONArray("exposed")?.length()}") }
        // The origin comes from WebView itself; a page cannot claim to be another site.
        "ipc" -> if (origin(m.optString("href")) == source.toString()) { if (w.proxy == null) w.proxy = proxy; send(m.put("wc", w.id).put("url", unmap(m.getString("href")))) }
        "port", "eval" -> send(m.put("wc", w.id)); "preload-error" -> { w.broken = true; android.util.Log.e("cda", "preload ${m.optString("file")}: ${m.optString("message")}") } } }

    /** Electron's sendSync: the page blocks on a request that never leaves the phone. */
    private fun sync(r: WebResourceRequest): WebResourceResponse { val none = WebResourceResponse("text/plain", "utf-8", 403, "Forbidden", emptyMap(), ByteArrayInputStream(ByteArray(0)))
        val b = runCatching { JSONObject(Uri.decode(r.url.encodedQuery ?: "")) }.getOrNull() ?: return none; val w = (wcs.values + listOfNotNull(early)).firstOrNull { it.secret == b.optString("secret") } ?: return none; if (origin(b.optString("href")) != origin(r.url.toString())) return none
        val rid = "s${seq.incrementAndGet()}"; val f = CompletableFuture<JSONObject>(); syncs[rid] = f; send(msg("ipc", "k" to "sync", "wc" to w.id, "c" to b.get("c"), "a" to b.get("a"), "rid" to rid, "doc" to b.opt("doc"), "url" to unmap(b.getString("href"))))
        val out = try { f.get(20, TimeUnit.SECONDS) } catch (e: Exception) { syncs.remove(rid); JSONObject().put("err", "no answer from the main process") }
        return WebResourceResponse("application/json", "utf-8", 200, "OK", mapOf("Cache-Control" to "no-store"), ByteArrayInputStream(out.toString().toByteArray())) }

    private fun type(r: WebResourceRequest) = if (r.isForMainFrame) "mainFrame" else when (r.requestHeaders["Sec-Fetch-Dest"]) { "iframe" -> "subFrame"; "script" -> "script"; "style" -> "stylesheet"; "image" -> "image"; "font" -> "font"; else -> if (r.requestHeaders["Accept"].orEmpty().startsWith("text/html")) "subFrame" else "xhr" }
    /** Claude's filters decide, then the page loads it itself. No answer means no. */
    private fun direct(w: Wc, r: WebResourceRequest): WebResourceResponse? { val rid = "q${seq.incrementAndGet()}"; val f = CompletableFuture<String>(); asks[rid] = f; send(msg("ask.request", "rid" to rid, "wc" to w.id, "url" to r.url.toString(), "method" to r.method, "headers" to JSONObject(r.requestHeaders as Map<*, *>), "type" to type(r)))
        return when (try { f.get(10, TimeUnit.SECONDS) } catch (e: Exception) { asks.remove(rid); "block" }) { "ok" -> null; "relay" -> viaMain(w, r); else -> WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0))) } }

    private fun viaMain(w: Wc, r: WebResourceRequest) = viaMain(w, r.url.toString(), r.method, r.requestHeaders, type(r))
    private fun viaMain(w: Wc, url: String, method: String, headers: Map<String, String>, type: String): WebResourceResponse { val rid = "f${seq.incrementAndGet()}"; val f = Fetch(); fetches[rid] = f
        send(msg("fetch", "rid" to rid, "wc" to w.id, "url" to unmap(url), "method" to method, "headers" to JSONObject(headers as Map<*, *>), "type" to type))
        val h = try { f.head.get(60, TimeUnit.SECONDS) } catch (e: Exception) { fetches.remove(rid); w.failed = w.failed || type == "mainFrame"; return WebResourceResponse("text/plain", "utf-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0))) }
        val hs = LinkedHashMap<String, String>(); h.getJSONArray("headers").let { l -> for (i in 0 until l.length()) l.getJSONArray(i).let { k -> hs.merge(k.getString(0), k.getString(1)) { x, y -> "$x, $y" } } }
        val ct = hs.entries.firstOrNull { it.key.equals("content-type", true) }?.value ?: "application/octet-stream"; val code = h.getInt("status").let { if (it in 300..399 || it < 200) 404 else it }
        val body = object : InputStream() { var cur = ByteArray(0); var at = 0; var done = false
            fun fill(): Boolean { while (at >= cur.size) { if (done) return false; val x = f.body.take(); if (x === END) { done = true; return false }; cur = x as ByteArray; at = 0 }; return true }
            override fun read() = if (fill()) cur[at++].toInt() and 255 else -1
            override fun read(b: ByteArray, o: Int, n: Int): Int { if (n == 0) return 0; if (!fill()) return -1; val k = minOf(n, cur.size - at); System.arraycopy(cur, at, b, o, k); at += k; return k } }
        return WebResourceResponse(ct.substringBefore(';').trim(), Regex("charset=([\\w-]+)").find(ct)?.groupValues?.get(1), code, h.optString("statusText").ifEmpty { "OK" }, hs, body) }

    private inner class Client(val w: Wc) : WebViewClient() {
        override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse? { val u = r.url; return when { u.path?.endsWith(SYNC) == true -> sync(r); u.host?.endsWith(FAKE) == true -> viaMain(w, r); u.scheme != "https" && u.scheme != "http" && u.scheme != "data" && u.scheme != "blob" -> viaMain(w, r)
            w.direct -> direct(w, r)
            // Side sessions are Claude's locked-down previews: its own request filters must see everything.
            // WebView never hands over what a page sends, so sending is left to the page once the filters agree.
            w.partition.isNotEmpty() -> if (r.method == "GET" || r.method == "HEAD") viaMain(w, r) else direct(w, r); else -> null } }
        override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean { if (!r.isForMainFrame || (r.isRedirect && w.partition.isEmpty())) return false; val rid = "n${seq.incrementAndGet()}"; navs[rid] = w to r.url.toString(); send(msg("ask.navigate", "wc" to w.id, "rid" to rid, "url" to unmap(r.url.toString()), "redirect" to r.isRedirect)); return true }
        override fun onPageStarted(v: WebView, url: String, icon: android.graphics.Bitmap?) { w.url = url; w.offline = false; w.frames.clear(); w.saving.clear(); if (typing === w) keys(null); if (url == "about:blank") w.proxy = null; ev(w, "start", "url" to unmap(url)); ev(w, "commit", "url" to unmap(url)); if (w.partition.isEmpty() && w.id != EARLY) { remember(url); jar("").flush() } }
        override fun doUpdateVisitedHistory(v: WebView, url: String, reload: Boolean) { if (url != w.url) { w.url = url; ev(w, "inpage", "url" to unmap(url), *hist(v)); if (w.partition.isEmpty() && w.id != EARLY) remember(url) } else ev(w, "hist", *hist(v)) }
        override fun onPageCommitVisible(v: WebView, url: String) { ev(w, "dom"); ev(w, "paint"); if (ours(url)) shown() }
        /** Claude's page is on screen, or would be if there were a network. Either way this version works. */
        fun shown() { if (w.id == EARLY) { w.drawn = true; return }; if (healthy) return; healthy = true; cool(); if (!w.broken) send(msg("healthy")); onShown() }
        override fun onPageFinished(v: WebView, url: String) { w.done = true; if (w.offline && ours(url)) shown(); ev(w, if (w.failed) "fail" else "finish", "url" to unmap(url), "code" to (NET[w.why] ?: -2), "desc" to w.why); if (w.loadId != 0) { send(JSONObject().put("re", w.loadId).put("result", JSONObject().apply { if (w.failed) put("error", if (url.contains(FAKE)) "ERR_FILE_NOT_FOUND" else w.why); if (w.failed) put("code", NET[w.why] ?: -2) })); w.loadId = 0 } }
        override fun onReceivedError(v: WebView, r: WebResourceRequest, e: WebResourceError) { if (r.isForMainFrame) { w.failed = true; w.why = e.description?.toString()?.removePrefix("net::")?.takeIf { it in NET } ?: "ERR_FAILED"; if (e.errorCode in setOf(ERROR_HOST_LOOKUP, ERROR_CONNECT, ERROR_TIMEOUT, ERROR_IO)) w.offline = true } }
        override fun onRenderProcessGone(v: WebView, x: RenderProcessGoneDetail): Boolean { if (w === early) { dropEarly("Android ended it"); return true }; (v.parent as? FrameLayout)?.removeView(v); v.destroy(); w.proxy = null; w.web = build(w); place(w); if (w.loadId != 0) { send(JSONObject().put("re", w.loadId).put("result", JSONObject().put("error", "ERR_FAILED"))); w.loadId = 0 }
            w.gone = if (x.didCrash()) "crashed" else "oom"; if (visible) tellGone(w); return true }
    }
    private inner class Chrome(val w: Wc) : WebChromeClient() {
        override fun onConsoleMessage(m: ConsoleMessage): Boolean { ev(w, "console", "level" to if (m.messageLevel() == ConsoleMessage.MessageLevel.ERROR) "error" else "info", "message" to m.message(), "line" to m.lineNumber(), "source" to m.sourceId()); return true }
        override fun onShowCustomView(v: View, cb: CustomViewCallback) = fill(v, cb)
        override fun onHideCustomView() = unfill(false)
        override fun onGeolocationPermissionsShowPrompt(o: String, cb: GeolocationPermissions.Callback) = cb.invoke(o, false, false)
        override fun onReceivedTitle(v: WebView, t: String) = ev(w, "title", "title" to t)
        override fun onCreateWindow(v: WebView, dialog: Boolean, gesture: Boolean, res: Message): Boolean { if (!gesture) return false; val t = WebView(a); (res.obj as WebView.WebViewTransport).webView = t.also { it.webViewClient = NewWindow(w, it) }; res.sendToTarget(); return true }
        override fun onShowFileChooser(v: WebView, cb: ValueCallback<Array<Uri>>, p: FileChooserParams): Boolean { val x = act ?: return false; x.chooseFiles(p, cb); return true }
        override fun onPermissionRequest(r: PermissionRequest) { val names = mapOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE to "microphone", PermissionRequest.RESOURCE_VIDEO_CAPTURE to "camera"); val kinds = r.resources.mapNotNull { names[it] }; if (kinds.isEmpty() || kinds.size != r.resources.size) return r.deny()
            val from = r.origin.toString().trimEnd('/'); fun ask() { act?.media(kinds) { if (it) r.grant(r.resources) else r.deny() } ?: r.deny() }; if (from == "https://claude.ai" && kinds == listOf("microphone")) return ask()
            val rid = "p${seq.incrementAndGet()}"; val f = CompletableFuture<String>(); asks[rid] = f; f.thenAccept { x -> ui.post { if (x == "ok") ask() else r.deny() } }
            send(msg("ask.permission", "wc" to w.id, "rid" to rid, "origin" to from, "main" to (origin(w.url) == from), "kinds" to JSONArray(kinds.map { if (it == "camera") "video" else "audio" }))) }
    }

    private fun cookies(m: JSONObject) { if (early != null && m.getString("t") in setOf("cookies.set", "cookies.remove") && m.optString("partition").isEmpty()) dropEarly("Claude changed a cookie"); val j = jar(m.optString("partition")); when (m.getString("t")) {
        "cookies.header" -> re(m, j.getCookie(m.getString("url")) ?: "")
        "cookies.store" -> m.getJSONArray("set").let { for (i in 0 until it.length()) j.setCookie(m.getString("url"), it.getString(i)) }
        "cookies.set" -> { val c = m.getJSONObject("cookie"); val exp = c.optDouble("expirationDate", 0.0); j.setCookie(c.getString("url"), "${c.optString("name")}=${c.optString("value")}; Path=${c.optString("path", "/")}" + (if (c.has("domain")) "; Domain=${c.getString("domain")}" else "") + (if (c.optBoolean("secure")) "; Secure" else "") + (if (c.optBoolean("httpOnly")) "; HttpOnly" else "") + (when (c.optString("sameSite")) { "no_restriction" -> "; SameSite=None"; "lax" -> "; SameSite=Lax"; "strict" -> "; SameSite=Strict"; else -> "" }) + (if (exp > 0) "; Max-Age=${(exp - System.currentTimeMillis() / 1000).toLong()}" else "")) { ok -> if (ok) re(m, true) else send(JSONObject().put("re", m.getInt("id")).put("error", "Failed to set cookie")) } }
        "cookies.remove" -> expire(j, m.getString("url"), m.getString("name")) { re(m, true) }
        else -> { val f = m.getJSONObject("filter"); val want = f.optString("domain").trimStart('.'); val u = f.optString("url").ifEmpty { "https://" + want.ifEmpty { "claude.ai" } }; val host = Uri.parse(u).host.orEmpty(); val out = JSONArray(); val now = System.currentTimeMillis() / 1000.0
            val full = WebViewFeature.isFeatureSupported(WebViewFeature.GET_COOKIE_INFO); val list = if (full) CookieManagerCompat.getCookieInfo(j, u) else j.getCookie(u)?.split("; ").orEmpty()
            for (c in list) { val parts = c.split(";").map { it.trim() }; val n = parts[0].substringBefore('='); if (n.isEmpty() || (f.has("name") && f.getString("name") != n)) continue
                val at = parts.drop(1).associate { it.substringBefore('=').lowercase() to it.substringAfter('=', "") }; val dom = at["domain"].orEmpty(); if (want.isNotEmpty() && dom.trimStart('.').let { it.isNotEmpty() && it != want && !it.endsWith(".$want") }) continue
                val exp = at["expires"]?.let { e -> runCatching { java.text.SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", java.util.Locale.US).parse(e.replace('-', ' '))!!.time / 1000.0 }.getOrNull() } ?: at["max-age"]?.toDoubleOrNull()?.let { now + it }
                // Old WebViews hide the attributes. Claude's sign-in cookies are always secure and httpOnly, so say that for them only.
                val login = n.startsWith("sessionKey"); val o = JSONObject().put("name", n).put("value", parts[0].substringAfter('=', "")).put("domain", dom.ifEmpty { host }).put("hostOnly", dom.isEmpty()).put("path", at["path"] ?: "/").put("secure", if (full) "secure" in at else u.startsWith("https")).put("httpOnly", if (full) "httponly" in at else login).put("session", full && exp == null).put("sameSite", when (at["samesite"]?.lowercase()) { "none" -> "no_restriction"; "strict" -> "strict"; "lax" -> "lax"; else -> "unspecified" })
                if (exp != null) o.put("expirationDate", exp); out.put(o) }; re(m, out) } } }

    private fun dialog(m: JSONObject) { val b = m.getJSONArray("buttons").let { l -> List(l.length()) { l.getString(it).replace("&", "") } }; val cancel = m.optInt("cancelId", -1); var checked = m.optBoolean("checked"); var done = false; val must = cancel < 0 && b.size > 1
        fun end(i: Int) { if (!done) { done = true; re(m, JSONObject().put("response", i).put("checked", checked)) } }
        val box = android.widget.LinearLayout(a).apply { orientation = android.widget.LinearLayout.VERTICAL; val p = (20 * d).toInt(); setPadding(p, p / 2, p, 0) }; val dl = AlertDialog.Builder(a).setTitle(m.optString("message").take(200)).setView(android.widget.ScrollView(a).apply { addView(box) }).setOnDismissListener { end(cancel.coerceAtLeast(0)) }.setCancelable(!must).create()
        if (!m.isNull("detail") && m.optString("detail").isNotEmpty()) box.addView(android.widget.TextView(a).apply { text = m.getString("detail"); setTextIsSelectable(true) })
        if (!m.isNull("checkbox") && m.optString("checkbox").isNotEmpty()) box.addView(android.widget.CheckBox(a).apply { text = m.getString("checkbox"); isChecked = checked; setOnCheckedChangeListener { _, c -> checked = c } })
        b.forEachIndexed { i, t -> box.addView(android.widget.Button(a).apply { text = t; isAllCaps = false; setOnClickListener { end(i); dl.dismiss() } }) }; open(dl, m) }
    private fun menu(m: JSONObject, items: JSONArray, root: Boolean = true) { val l = List(items.length()) { items.getJSONObject(it) }.filter { it.optString("type") != "separator" && it.optString("label").isNotEmpty() }; if (l.isEmpty()) { re(m, null); return }; var chosen = false
        AlertDialog.Builder(a).setItems(l.map { (if (it.optBoolean("checked")) "✓ " else "") + it.getString("label") + if (it.has("sub")) " ›" else "" }.toTypedArray()) { _, i -> chosen = true; val x = l[i]; if (x.has("sub")) menu(m, x.getJSONArray("sub"), false) else re(m, if (x.optBoolean("enabled", true)) x.getInt("id") else null) }.setOnDismissListener { if (!chosen) re(m, null) }.create().let { open(it) } }
    private fun open(d: AlertDialog, question: JSONObject? = null) { dialogs.keys.removeAll { !it.isShowing }; dialogs[d] = question; d.show() }

    /** Back closes a window, then whatever lies open on the page, then goes a page back. `none` runs if there was nothing. */
    fun back(none: () -> Unit) { if (full != null) return unfill(); wins.entries.lastOrNull { !it.value.main && it.value.shown }?.let { send(msg("win.close", "win" to it.key)); return }
        val w = wcs.values.filter { it.place?.optBoolean("visible") == true && ours(it.url) }.maxByOrNull { it.place!!.optInt("z") } ?: return none()
        var done = false; fun end(r: String?) { if (done) return; done = true; if (r == "true" || wcs[w.id] !== w) Unit else if (r != null && w.web.canGoBack()) w.web.goBack() else none() }
        w.web.evaluateJavascript("window.__cdaBack?.()") { end(it ?: "null") }; ui.postDelayed({ end(null) }, 1000) } // a page that hangs never answers, and back must still leave the app
    /** While Claude's main part starts, get the browser part going too: its process and a connection to claude.ai. */
    private var spare: WebView? = null
    fun warm() { if (spare != null || early != null || wcs.isNotEmpty() || runCatching { openEarly() }.getOrDefault(false)) return; runCatching { spare = WebView(a).apply { webViewClient = Passing(::cool); loadDataWithBaseURL("https://claude.ai/", "<link rel=preconnect href=https://claude.ai><link rel=preconnect href=https://claude.ai crossorigin>", "text/html", "utf-8", null) } } }
    /** A link that wants a window of its own: only its address is needed, and Claude decides what opens it. Android asks about the address
     *  only if the new window knows its opener. Links in chats hide that, so also take it from the first request, which is not sent. */
    private inner class NewWindow(val w: Wc, val t: WebView) : Passing({}) { private val got = java.util.concurrent.atomic.AtomicBoolean(); private var over = false
        init { ui.postDelayed(::finish, 30_000) }
        private fun finish() { if (!over) { over = true; t.destroy() } }
        private fun take(u: String) { if (u.isNotEmpty() && !u.startsWith("about:") && got.compareAndSet(false, true)) ui.post { send(msg("wc.open", "wc" to w.id, "url" to unmap(u))); finish() } }
        override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean { take(r.url.toString()); return true }
        override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse { if (r.isForMainFrame) take(r.url.toString()); return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0))) }
        override fun onPageStarted(v: WebView, url: String, icon: android.graphics.Bitmap?) = take(url)
        override fun onRenderProcessGone(v: WebView, x: RenderProcessGoneDetail): Boolean { finish(); return true } }
    /** For pages of no importance. Without an answer here, Android ends the whole app when it removes a page's process. */
    private open class Passing(val end: () -> Unit) : WebViewClient() { override fun onRenderProcessGone(v: WebView, x: RenderProcessGoneDetail): Boolean { end(); return true } }
    private fun cool() { spare?.destroy(); spare = null }
    companion object {
        /** Chromium's own error numbers: Claude decides by them whether trying again makes sense. */
        val NET = mapOf("ERR_FAILED" to -2, "ERR_TIMED_OUT" to -7, "ERR_NETWORK_CHANGED" to -21, "ERR_CONNECTION_CLOSED" to -100, "ERR_CONNECTION_RESET" to -101, "ERR_CONNECTION_REFUSED" to -102, "ERR_CONNECTION_ABORTED" to -103, "ERR_CONNECTION_FAILED" to -104, "ERR_NAME_NOT_RESOLVED" to -105, "ERR_INTERNET_DISCONNECTED" to -106, "ERR_ADDRESS_UNREACHABLE" to -109, "ERR_CONNECTION_TIMED_OUT" to -118, "ERR_PROXY_CONNECTION_FAILED" to -130, "ERR_NAME_RESOLUTION_FAILED" to -137, "ERR_EMPTY_RESPONSE" to -324)
        const val EARLY = -1; const val SYNC = "/__cda_sync__"; const val FAKE = ".cda.invalid"; val END = Any()
        /** Where a page's start went, in milliseconds since it was asked for. Numbers only, as people paste the log. */
        const val TIMING = "(()=>{const P=performance,n=P.getEntriesByType('navigation')[0]||{},f=P.getEntriesByName('first-contentful-paint')[0]?.startTime||1e9,r=P.getEntriesByType('resource').filter((e)=>e.startTime<f),y=r.filter((e)=>e.name.endsWith('$SYNC')),s=r.filter((e)=>/[.]js([?]|${'$'})/.test(e.name)),d=r.filter((e)=>['fetch','xmlhttprequest'].includes(e.initiatorType)&&!y.includes(e)),R=Math.round,last=(l)=>R(Math.max(0,...l.map((e)=>e.responseEnd)));return 'first byte '+R(n.responseStart)+', html '+R(n.responseEnd)+', '+s.length+' scripts by '+last(s)+' ('+s.filter((e)=>e.duration>50).length+' slow, '+R(s.reduce((a,e)=>a+e.transferSize,0)/1024)+' KB new), parsed '+R(n.domInteractive)+', '+d.length+' data requests by '+last(d)+', waited for Claude '+y.length+' times for '+R(y.reduce((a,e)=>a+e.duration,0))+', drawn '+R(f)})()"
        const val DRAWN = "performance.getEntriesByName('first-contentful-paint').length>0" // a page counts as shown while it is still blank
        const val USABLE = "(()=>{const v=(q)=>[...document.querySelectorAll(q)].some((e)=>e.checkVisibility({opacityProperty:true,visibilityProperty:true})&&e.getBoundingClientRect().height>0);return v('textarea,[contenteditable=true],input:not([type=hidden])')||document.readyState==='complete'&&v('button')&&!v('[aria-busy=true],.animate-pulse,.cds-skeleton,[data-skeleton]')})()"
        const val REVEAL = "(()=>{const e=document.activeElement;if(!e||!(e.isContentEditable||/^(INPUT|TEXTAREA)$/.test(e.tagName)))return;const r=e.getBoundingClientRect();if(r.height<innerHeight&&(r.top<0||r.bottom>innerHeight))e.scrollIntoView({block:'center'})})()" }
}
