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
    private var act: MainActivity? = null; private val waiting = ArrayList<JSONObject>(); private val prefs = app.getSharedPreferences("app", 0); private var restored = false
    fun attach(x: MainActivity) { act = x; a.baseContext = x; (stage.parent as? android.view.ViewGroup)?.removeView(stage); x.root.addView(stage, 0); val l = waiting.toList(); waiting.clear(); l.forEach(::handle); state() }
    fun detach(x: MainActivity) { if (act !== x) return; act = null; (stage.parent as? android.view.ViewGroup)?.removeView(stage); a.baseContext = android.view.ContextThemeWrapper(app, R.style.App) }
    /** Android may end the process any time after this, so put sign-in cookies on disk now. */
    fun saveState() { wcs.values.map { it.partition }.toSet().plus("").forEach { jar(it).flush() } }
    private fun remember(url: String) { val u = Uri.parse(url); if (u.host == "claude.ai" && u.path.orEmpty().length > 1 && !Regex("^/(login|logout|oauth|sso|magic|onboarding|verify|auth|api|new).*").matches(u.path!!)) prefs.edit().putString("page", url).putLong("pageAt", System.currentTimeMillis()).apply() else if (u.path == "/new" || u.path == "/" || u.path == "/logout") prefs.edit().remove("page").apply() }
    /** On a full start, Claude opens its home page. Go to the page that was open last instead. */
    private fun resume(url: String): String { if (restored || Uri.parse(url).let { it.host != "claude.ai" || it.path.orEmpty().length > 1 || it.query != null }) return url; restored = true; return prefs.getString("page", null)?.takeIf { System.currentTimeMillis() - prefs.getLong("pageAt", 0) < 7 * 86_400_000L } ?: url }

    private inner class Wc(val id: Int, val cfg: JSONObject) { lateinit var web: WebView; var proxy: JavaScriptReplyProxy? = null; val queue = ArrayList<String>(); var url = ""; var ua = cfg.optString("ua"); var place: JSONObject? = null; var loadId = 0; var failed = false; var broken = false; val secret = cfg.getString("secret"); val partition = cfg.optString("partition") }
    private class Win(val box: FrameLayout, val main: Boolean, var b: JSONObject, var shown: Boolean = false, var sent: String = "")
    private class Fetch { val head = CompletableFuture<JSONObject>(); val body = LinkedBlockingQueue<Any>() }
    private val wcs = ConcurrentHashMap<Int, Wc>(); private val wins = LinkedHashMap<Int, Win>(); private val fetches = ConcurrentHashMap<String, Fetch>(); private val syncs = ConcurrentHashMap<String, CompletableFuture<JSONObject>>(); private val navs = HashMap<String, Pair<Wc, String>>()
    private val seq = java.util.concurrent.atomic.AtomicInteger(); private val d get() = a.resources.displayMetrics.density; private var healthy = false; var onHealthy: () -> Unit = {}
    private fun send(m: JSONObject) { link()?.send(m) }
    private fun ev(w: Wc, e: String, vararg kv: Pair<String, Any?>) = send(msg("wc.event", "wc" to w.id, "e" to e, *kv))
    private fun re(m: JSONObject, r: Any?) = send(JSONObject().put("re", m.getInt("id")).put("result", r ?: JSONObject.NULL))

    init {
        ServiceWorkerController.getInstance().setServiceWorkerClient(object : ServiceWorkerClient() { override fun shouldInterceptRequest(r: WebResourceRequest) = if (r.url.path?.endsWith(SYNC) == true) sync(r) else null })
        stage.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob -> if (r - l != or - ol || b - t != ob - ot) stage.post { if (!keyboard()) { wins.filter { it.value.main }.forEach { (id, w) -> resized(id, w) }; state() } } }
    }
    /** The keyboard shrinks the page directly. Claude's window code, written for computers, never hears about it. */
    @Suppress("DEPRECATION") private fun keyboard() = stage.rootWindowInsets?.let { it.systemWindowInsetBottom > it.stableInsetBottom } ?: false
    private fun size() = JSONObject().put("x", 0).put("y", 0).put("width", (stage.width / d).toInt()).put("height", (stage.height / d).toInt())
    private fun resized(id: Int, w: Win) { if (stage.width == 0) return; val n = size(); if (n.toString() == w.sent) return; w.sent = n.toString(); w.b = n; send(msg("win.resized", "win" to id, "bounds" to w.b)) }
    fun state() { if (stage.width > 0 && !keyboard()) send(msg("state", "state" to size().apply { remove("x"); remove("y") }.put("scale", d.toDouble()).put("dark", a.resources.configuration.uiMode and 48 == 32))) }
    fun clear() { wcs.values.forEach { it.web.destroy() }; wcs.clear(); wins.clear(); stage.removeAllViews(); fetches.values.forEach { it.head.cancel(true); it.body.put(END) }; syncs.values.forEach { it.cancel(true) }; fetches.clear(); syncs.clear(); navs.clear(); waiting.clear(); healthy = false; restored = false }

    // ---- custom schemes ride on https hosts that cannot exist, which gives them a proper secure origin
    private fun map(u: String) = Regex("^([a-z][a-z0-9+.-]*)://([^/?#]*)(.*)$", RegexOption.IGNORE_CASE).find(u)?.let { val (s, h, r) = it.destructured; if (s == "https" || s == "http") u else "https://${h.ifEmpty { "local" }}.$s$FAKE${r.ifEmpty { "/" }}" } ?: u
    private fun unmap(u: String) = Regex("^https://(.*)\\.([a-z0-9+-]+)\\.cda\\.invalid(.*)$").find(u)?.let { val (h, s, r) = it.destructured; "$s://${if (h == "local") "" else h}$r" } ?: u
    private fun origin(u: String) = Uri.parse(u).let { "${it.scheme}://${it.encodedAuthority}" }

    /** Called on the link's reader thread. Replies that a blocked thread waits for are completed right here. */
    fun onMessage(m: JSONObject) { when (m.getString("t")) {
        "fetch.head" -> fetches[m.getString("rid")]?.head?.complete(m)
        "fetch.data" -> fetches[m.getString("rid")]?.body?.put(Base64.decode(m.getString("d"), Base64.DEFAULT))
        "fetch.end" -> fetches.remove(m.getString("rid"))?.let { if (!it.head.isDone) it.head.completeExceptionally(java.io.IOException(m.optString("error", "no response"))); it.body.put(END) }
        "ipc.reply" -> syncs.remove(m.optString("rid"))?.complete(m) ?: ui.post { wcs[m.getInt("wc")]?.let { post(it, m.put("k", "reply")) } }
        else -> ui.post { try { handle(m) } catch (e: Exception) { android.util.Log.e("cda", "message ${m.optString("t")}", e); if (m.has("id")) send(JSONObject().put("re", m.getInt("id")).put("error", "$e")) } }
    } }
    private fun post(w: Wc, m: JSONObject) { val p = w.proxy; if (p == null) { if (m.optString("k") != "reply") w.queue += m.toString() } else p.postMessage(m.toString()) }

    private val needsScreen = setOf("dialog", "menu", "open", "save", "openExternal", "download", "win.minimize")
    private fun handle(m: JSONObject) { if (act == null && m.getString("t") in needsScreen) { waiting += m; return }; val w = if (m.has("wc")) wcs[m.getInt("wc")] else null
        when (m.getString("t")) {
        "wc.create" -> { val n = Wc(m.getInt("wc"), m); n.web = build(n); wcs[n.id] = n }
        "wc.load" -> w?.let { it.loadId = m.getInt("id"); it.failed = false; if (m.optString("ua").isNotEmpty()) it.web.settings.userAgentString = m.getString("ua"); if (m.optString("url") == "about:blank") { it.web.loadUrl("about:blank") } else if (m.getString("url").startsWith("data:") && m.optString("base").isNotEmpty()) it.web.loadDataWithBaseURL(m.getString("base"), Uri.decode(m.getString("url").substringAfter(',')), "text/html", "utf-8", null) else it.web.loadUrl(resume(map(m.getString("url")))) } ?: re(m, JSONObject().put("error", "ERR_ABORTED"))
        "wc.post" -> w?.let { post(it, m.getJSONObject("m")) }
        "wc.eval" -> w?.web?.evaluateJavascript(m.getString("code")) { r -> re(m, if (r == null) null else JSONArray("[$r]").get(0)) }
        "wc.css" -> { val k = JSONObject.quote("cda-" + m.getString("key")); w?.web?.evaluateJavascript(if (m.isNull("css")) "document.getElementById($k)?.remove()" else "(()=>{const s=document.createElement('style');s.id=$k;s.textContent=${JSONObject.quote(m.getString("css"))};document.documentElement.append(s)})()", null); re(m, true) }
        "wc.place" -> w?.let { it.place = m; place(it) }
        "wc.go" -> w?.web?.goBackOrForward(m.getInt("offset")); "wc.reload" -> w?.web?.reload(); "wc.stop" -> w?.web?.stopLoading(); "wc.focus" -> w?.web?.let { if (!it.hasFocus()) it.requestFocus() }
        "wc.zoom" -> w?.web?.settings?.textZoom = (m.getDouble("zoom") * 100).toInt(); "wc.ua" -> w?.web?.settings?.userAgentString = m.getString("ua")
        "wc.find" -> w?.web?.let { if (m.isNull("text")) it.clearMatches() else it.findAllAsync(m.getString("text")) }
        "wc.edit" -> w?.web?.evaluateJavascript("document.execCommand(${JSONObject.quote(m.getString("cmd"))})", null)
        "wc.destroy" -> w?.let { wcs.remove(it.id); (it.web.parent as? FrameLayout)?.removeView(it.web); it.web.destroy() }
        "wc.capture" -> re(m, null)
        "win.create" -> { val main = m.optBoolean("main"); val box = FrameLayout(a).apply { visibility = View.GONE; if (!main) elevation = 8 * d; if (!m.optBoolean("transparent")) setBackgroundColor(a.getColor(R.color.bg)) }; val n = Win(box, main, m.getJSONObject("bounds")); wins[m.getInt("win")] = n; stage.addView(box); fit(n); if (main) resized(m.getInt("win"), n) }
        "win.show" -> wins[m.getInt("win")]?.let { it.shown = true; it.box.visibility = View.VISIBLE; front(it.box) }; "win.focus" -> wins[m.getInt("win")]?.takeIf { it.shown }?.let { front(it.box) }
        "win.hide" -> wins[m.getInt("win")]?.let { it.shown = false; it.box.visibility = View.GONE }; "win.minimize" -> if (wins[m.getInt("win")]?.main == true) act!!.moveTaskToBack(true)
        "win.bounds" -> wins[m.getInt("win")]?.let { it.b = m.getJSONObject("bounds"); fit(it) }; "win.destroy" -> wins.remove(m.getInt("win"))?.let { stage.removeView(it.box) }
        "answer" -> navs.remove(m.getString("rid"))?.let { (v, u) -> if (m.optBoolean("ok") && wcs[v.id] === v) v.web.loadUrl(u) }
        "cookies.get", "cookies.set", "cookies.remove", "cookies.header", "cookies.store" -> cookies(m)
        "ses.clear" -> { val o = m.optJSONObject("options"); if (m.getString("what") == "cache") wcs.values.firstOrNull { it.partition == m.optString("partition") }?.web?.clearCache(true) else { val org = o?.optString("origin").orEmpty(); if (org.isNotEmpty()) store(m.optString("partition")).deleteOrigin(map(org)) else { val kinds = o?.optJSONArray("storages")?.let { s -> List(s.length()) { s.getString(it) } }; if (kinds == null || "cookies" in kinds) jar(m.optString("partition")).removeAllCookies(null); if (kinds == null || "localstorage" in kinds || "indexdb" in kinds) store(m.optString("partition")).deleteAllData() } }; if (m.has("id")) re(m, true) }
        "openExternal" -> { val u = Uri.parse(m.getString("url")); if (u.scheme in setOf("https", "http", "mailto")) { act!!.startActivity(Intent(Intent.ACTION_VIEW, u).addCategory(Intent.CATEGORY_BROWSABLE)); re(m, true) } else send(JSONObject().put("re", m.getInt("id")).put("error", "blocked link type")) }
        "openPath" -> { Toast.makeText(a, "Saved in ${m.getString("path")}", Toast.LENGTH_LONG).show(); if (m.has("id")) re(m, true) }
        "download" -> act!!.download(m.getString("url"), null, null)
        "clip" -> a.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("", m.getString("text")))
        "toast", "error" -> Toast.makeText(a, m.optString("text", m.optString("title")), Toast.LENGTH_LONG).show()
        "dialog" -> dialog(m); "menu" -> menu(m, m.getJSONArray("items"))
        "open" -> { val p = m.getJSONArray("properties").toString(); act!!.pick("openDirectory" in p, false, m.optString("defaultPath"), null) { re(m, JSONArray(listOfNotNull(it))) } }
        "save" -> { val f = m.optString("defaultPath"); act!!.pick(true, true, f.substringBeforeLast('/', ""), f.substringAfterLast('/').ifEmpty { "file" }) { re(m, it) } }
        "theme" -> {} ; "relaunch", "app.focus", "ses.ua" -> {}
        else -> if (m.has("id")) re(m, null)
    } }

    private fun fit(w: Win) { val sw = stage.width; val sh = stage.height; val lp = FrameLayout.LayoutParams(-1, -1); if (!w.main && sw > 0) { lp.width = minOf((w.b.getInt("width") * d).toInt(), sw); lp.height = minOf((w.b.getInt("height") * d).toInt(), sh); lp.gravity = android.view.Gravity.CENTER }; w.box.layoutParams = lp }
    private fun place(w: Wc) { val m = w.place ?: return; val old = w.web.parent as? FrameLayout; val win = if (m.isNull("win")) null else wins[m.getInt("win")]; if (win == null) { old?.removeView(w.web); return }
        if (old !== win.box) { old?.removeView(w.web); win.box.addView(w.web) }
        val b = m.getJSONObject("bounds"); val lp = FrameLayout.LayoutParams((b.getDouble("width") * d).toInt(), (b.getDouble("height") * d).toInt()).apply { leftMargin = (b.getDouble("x") * d).toInt(); topMargin = (b.getDouble("y") * d).toInt() }
        // Whole-window views match exactly, so rounding never leaves a hairline gap.
        if (b.getInt("x") == 0 && Math.abs(b.getInt("width") - win.b.getInt("width")) <= 1) lp.width = -1; if (b.getInt("y") + b.getInt("height") >= win.b.getInt("height") - 1) lp.height = if (b.getInt("y") == 0) -1 else maxOf(0, win.box.height - lp.topMargin).let { if (it == 0) lp.height else it }
        val was = w.web.layoutParams as? FrameLayout.LayoutParams; if (was == null || was.width != lp.width || was.height != lp.height || was.leftMargin != lp.leftMargin || was.topMargin != lp.topMargin) w.web.layoutParams = lp
        val z = m.optInt("z").toFloat(); if (w.web.translationZ != z) w.web.translationZ = z; val vis = if (m.optBoolean("visible", true)) View.VISIBLE else View.INVISIBLE; if (w.web.visibility != vis) w.web.visibility = vis }
    private fun front(b: View) { if (stage.indexOfChild(b) != stage.childCount - 1) b.bringToFront() }

    // ---- web views
    private fun profile(p: String) = if (p.isEmpty() || !WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) null else ProfileStore.getInstance().getOrCreateProfile(p.replace(Regex("[^A-Za-z0-9_-]"), "_").take(60))
    private fun jar(p: String): CookieManager = profile(p)?.cookieManager ?: CookieManager.getInstance(); private fun store(p: String): WebStorage = profile(p)?.webStorage ?: WebStorage.getInstance()
    private fun build(w: Wc): WebView { val v = WebView(a); profile(w.partition)?.let { WebViewCompat.setProfile(v, it.name) }
        v.settings.apply { javaScriptEnabled = true; domStorageEnabled = true; databaseEnabled = true; useWideViewPort = true; loadWithOverviewMode = false; mediaPlaybackRequiresUserGesture = false; allowFileAccess = false; allowContentAccess = false; javaScriptCanOpenWindowsAutomatically = true; setSupportMultipleWindows(true); setSupportZoom(false); builtInZoomControls = false; // zooming moves the page when a text box gets focus
             mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW; if (w.ua.isNotEmpty()) userAgentString = w.ua; offscreenPreRaster = true }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.FORCE_DARK)) @Suppress("DEPRECATION") { val dark = a.resources.configuration.uiMode and 48 == 32; WebSettingsCompat.setForceDark(v.settings, if (dark) WebSettingsCompat.FORCE_DARK_ON else WebSettingsCompat.FORCE_DARK_OFF); if (WebViewFeature.isFeatureSupported(WebViewFeature.FORCE_DARK_STRATEGY)) WebSettingsCompat.setForceDarkStrategy(v.settings, WebSettingsCompat.DARK_STRATEGY_WEB_THEME_DARKENING_ONLY) }
        // Keep the page's process important even while the app is in the background, so it has less to catch up on.
        v.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false); v.setBackgroundColor(if (w.cfg.optBoolean("transparent")) Color.TRANSPARENT else a.getColor(R.color.bg)); jar(w.partition).setAcceptThirdPartyCookies(v, true); v.overScrollMode = View.OVER_SCROLL_NEVER
        WebViewCompat.addWebMessageListener(v, "__cdaPost", setOf("*")) { _, message, source, isMain, proxy -> if (isMain) fromPage(w, message.data ?: return@addWebMessageListener, source, proxy) }
        WebViewCompat.addDocumentStartJavaScript(v, w.cfg.getString("script"), setOf("*"))
        v.setDownloadListener { url, ua, cd, mime, _ -> act?.download(url, cd, mime) }
        v.webViewClient = Client(w); v.webChromeClient = Chrome(w); return v }

    private fun fromPage(w: Wc, text: String, source: Uri, proxy: JavaScriptReplyProxy) { val m = JSONObject(text); when (m.getString("t")) {
        "ready" -> { w.proxy = proxy; w.queue.forEach(proxy::postMessage); w.queue.clear(); if (BuildConfig.DEBUG) android.util.Log.i("cda", "page ready ${source} exposes ${m.optJSONArray("exposed")?.length()}") }
        // The origin comes from WebView itself; a page cannot claim to be another site.
        "ipc" -> if (origin(m.optString("href")) == source.toString()) { if (w.proxy == null) w.proxy = proxy; send(m.put("wc", w.id).put("url", unmap(m.getString("href")))) }
        "port" -> send(m.put("wc", w.id)); "preload-error" -> { w.broken = true; android.util.Log.e("cda", "preload ${m.optString("file")}: ${m.optString("message")}") } } }

    /** Electron's sendSync: the page blocks on a request that never leaves the phone. */
    private fun sync(r: WebResourceRequest): WebResourceResponse { val none = WebResourceResponse("text/plain", "utf-8", 403, "Forbidden", emptyMap(), ByteArrayInputStream(ByteArray(0)))
        val b = runCatching { JSONObject(Uri.decode(r.url.encodedQuery ?: "")) }.getOrNull() ?: return none; val w = wcs.values.firstOrNull { it.secret == b.optString("secret") } ?: return none; if (origin(b.optString("href")) != origin(r.url.toString())) return none
        val rid = "s${seq.incrementAndGet()}"; val f = CompletableFuture<JSONObject>(); syncs[rid] = f; send(msg("ipc", "k" to "sync", "wc" to w.id, "c" to b.get("c"), "a" to b.get("a"), "rid" to rid, "doc" to b.opt("doc"), "url" to unmap(b.getString("href"))))
        val out = try { f.get(20, TimeUnit.SECONDS) } catch (e: Exception) { syncs.remove(rid); JSONObject().put("err", "no answer from the main process") }
        return WebResourceResponse("application/json", "utf-8", 200, "OK", mapOf("Cache-Control" to "no-store"), ByteArrayInputStream(out.toString().toByteArray())) }

    private fun viaMain(w: Wc, r: WebResourceRequest): WebResourceResponse { val rid = "f${seq.incrementAndGet()}"; val f = Fetch(); fetches[rid] = f
        val type = if (r.isForMainFrame) "mainFrame" else when (r.requestHeaders["Sec-Fetch-Dest"]) { "iframe" -> "subFrame"; "script" -> "script"; "style" -> "stylesheet"; "image" -> "image"; "font" -> "font"; else -> "xhr" }
        send(msg("fetch", "rid" to rid, "wc" to w.id, "url" to unmap(r.url.toString()), "method" to r.method, "headers" to JSONObject(r.requestHeaders as Map<*, *>), "type" to type))
        val h = try { f.head.get(60, TimeUnit.SECONDS) } catch (e: Exception) { fetches.remove(rid); w.failed = w.failed || r.isForMainFrame; return WebResourceResponse("text/plain", "utf-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0))) }
        val hs = LinkedHashMap<String, String>(); h.getJSONArray("headers").let { l -> for (i in 0 until l.length()) l.getJSONArray(i).let { k -> hs.merge(k.getString(0), k.getString(1)) { x, y -> "$x, $y" } } }
        val ct = hs.entries.firstOrNull { it.key.equals("content-type", true) }?.value ?: "application/octet-stream"; val code = h.getInt("status").let { if (it in 300..399 || it < 200) 404 else it }
        val body = object : InputStream() { var cur = ByteArray(0); var at = 0; var done = false
            fun fill(): Boolean { while (at >= cur.size) { if (done) return false; val x = f.body.take(); if (x === END) { done = true; return false }; cur = x as ByteArray; at = 0 }; return true }
            override fun read() = if (fill()) cur[at++].toInt() and 255 else -1
            override fun read(b: ByteArray, o: Int, n: Int): Int { if (n == 0) return 0; if (!fill()) return -1; val k = minOf(n, cur.size - at); System.arraycopy(cur, at, b, o, k); at += k; return k } }
        return WebResourceResponse(ct.substringBefore(';').trim(), Regex("charset=([\\w-]+)").find(ct)?.groupValues?.get(1), code, h.optString("statusText").ifEmpty { "OK" }, hs, body) }

    private inner class Client(val w: Wc) : WebViewClient() {
        override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse? { val u = r.url; return when { u.path?.endsWith(SYNC) == true -> sync(r); u.host?.endsWith(FAKE) == true -> viaMain(w, r); u.scheme != "https" && u.scheme != "http" && u.scheme != "data" && u.scheme != "blob" -> viaMain(w, r)
            // Side sessions are Claude's locked-down previews: its own request filters must see everything.
            w.partition.isNotEmpty() -> viaMain(w, r); else -> null } }
        override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean { if (!r.isForMainFrame || r.isRedirect) return false; val rid = "n${seq.incrementAndGet()}"; navs[rid] = w to r.url.toString(); send(msg("ask.navigate", "wc" to w.id, "rid" to rid, "url" to unmap(r.url.toString()))); return true }
        override fun onPageStarted(v: WebView, url: String, icon: android.graphics.Bitmap?) { w.url = url; if (url == "about:blank") w.proxy = null; ev(w, "start", "url" to unmap(url)); ev(w, "commit", "url" to unmap(url)); if (w.partition.isEmpty()) { remember(url); jar("").flush() } }
        override fun doUpdateVisitedHistory(v: WebView, url: String, reload: Boolean) { if (url != w.url) { w.url = url; ev(w, "inpage", "url" to unmap(url)); if (w.partition.isEmpty()) remember(url) } }
        override fun onPageCommitVisible(v: WebView, url: String) { ev(w, "dom"); ev(w, "paint"); if (!healthy && !w.broken && url.startsWith("https://claude.ai")) { healthy = true; send(msg("healthy")); onHealthy() } }
        override fun onPageFinished(v: WebView, url: String) { ev(w, if (w.failed) "fail" else "finish", "url" to unmap(url), "code" to -2, "desc" to "ERR_FAILED"); if (w.loadId != 0) { send(JSONObject().put("re", w.loadId).put("result", JSONObject().apply { if (w.failed) put("error", if (url.contains(FAKE)) "ERR_FILE_NOT_FOUND" else "ERR_FAILED") })); w.loadId = 0 } }
        override fun onReceivedError(v: WebView, r: WebResourceRequest, e: WebResourceError) { if (r.isForMainFrame) w.failed = true }
        override fun onRenderProcessGone(v: WebView, x: RenderProcessGoneDetail): Boolean { val u = w.url; (v.parent as? FrameLayout)?.removeView(v); v.destroy(); w.proxy = null; w.web = build(w); place(w); ev(w, "gone", "reason" to if (x.didCrash()) "crashed" else "oom"); if (u.isNotEmpty()) w.web.loadUrl(u); return true }
    }
    private inner class Chrome(val w: Wc) : WebChromeClient() {
        override fun onConsoleMessage(m: ConsoleMessage): Boolean { ev(w, "console", "level" to if (m.messageLevel() == ConsoleMessage.MessageLevel.ERROR) "error" else "info", "message" to m.message(), "line" to m.lineNumber(), "source" to m.sourceId()); return true }
        override fun onReceivedTitle(v: WebView, t: String) = ev(w, "title", "title" to t)
        override fun onCreateWindow(v: WebView, dialog: Boolean, gesture: Boolean, res: Message): Boolean { if (!gesture) return false; val t = WebView(a); t.webViewClient = object : WebViewClient() { override fun shouldOverrideUrlLoading(x: WebView, r: WebResourceRequest): Boolean { send(msg("wc.open", "wc" to w.id, "url" to unmap(r.url.toString()))); x.post { x.destroy() }; return true } }; (res.obj as WebView.WebViewTransport).webView = t; res.sendToTarget(); return true }
        override fun onShowFileChooser(v: WebView, cb: ValueCallback<Array<Uri>>, p: FileChooserParams): Boolean { val x = act ?: return false; x.chooseFiles(p, cb); return true }
        override fun onPermissionRequest(r: PermissionRequest) { if (r.origin.toString().trimEnd('/') == "https://claude.ai" && r.resources.contentEquals(arrayOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE))) act?.microphone { if (it) r.grant(r.resources) else r.deny() } else r.deny() }
    }

    private fun cookies(m: JSONObject) { val j = jar(m.optString("partition")); when (m.getString("t")) {
        "cookies.header" -> re(m, j.getCookie(m.getString("url")) ?: "")
        "cookies.store" -> m.getJSONArray("set").let { for (i in 0 until it.length()) j.setCookie(m.getString("url"), it.getString(i)) }
        "cookies.set" -> { val c = m.getJSONObject("cookie"); val exp = c.optDouble("expirationDate", 0.0); j.setCookie(c.getString("url"), "${c.optString("name")}=${c.optString("value")}; Path=${c.optString("path", "/")}" + (if (c.has("domain")) "; Domain=${c.getString("domain")}" else "") + (if (c.optBoolean("secure")) "; Secure" else "") + (if (c.optBoolean("httpOnly")) "; HttpOnly" else "") + (when (c.optString("sameSite")) { "no_restriction" -> "; SameSite=None"; "lax" -> "; SameSite=Lax"; "strict" -> "; SameSite=Strict"; else -> "" }) + (if (exp > 0) "; Max-Age=${(exp - System.currentTimeMillis() / 1000).toLong()}" else "")) { ok -> if (ok) re(m, true) else send(JSONObject().put("re", m.getInt("id")).put("error", "Failed to set cookie")) } }
        "cookies.remove" -> j.setCookie(m.getString("url"), "${m.getString("name")}=; Path=/; Max-Age=0; Secure") { re(m, true) }
        else -> { val f = m.getJSONObject("filter"); val want = f.optString("domain").trimStart('.'); val u = f.optString("url").ifEmpty { "https://" + want.ifEmpty { "claude.ai" } }; val host = Uri.parse(u).host.orEmpty(); val out = JSONArray(); val now = System.currentTimeMillis() / 1000.0
            val full = WebViewFeature.isFeatureSupported(WebViewFeature.GET_COOKIE_INFO); val list = if (full) CookieManagerCompat.getCookieInfo(j, u) else j.getCookie(u)?.split("; ").orEmpty()
            for (c in list) { val parts = c.split(";").map { it.trim() }; val n = parts[0].substringBefore('='); if (n.isEmpty() || (f.has("name") && f.getString("name") != n)) continue
                val at = parts.drop(1).associate { it.substringBefore('=').lowercase() to it.substringAfter('=', "") }; val dom = at["domain"].orEmpty(); if (want.isNotEmpty() && dom.trimStart('.').let { it.isNotEmpty() && it != want && !it.endsWith(".$want") }) continue
                val exp = at["expires"]?.let { e -> runCatching { java.text.SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", java.util.Locale.US).parse(e.replace('-', ' '))!!.time / 1000.0 }.getOrNull() } ?: at["max-age"]?.toDoubleOrNull()?.let { now + it }
                // Old WebViews hide the attributes. Claude's sign-in cookies are always secure and httpOnly, so say that for them only.
                val login = n.startsWith("sessionKey"); val o = JSONObject().put("name", n).put("value", parts[0].substringAfter('=', "")).put("domain", dom.ifEmpty { host }).put("hostOnly", dom.isEmpty()).put("path", at["path"] ?: "/").put("secure", if (full) "secure" in at else u.startsWith("https")).put("httpOnly", if (full) "httponly" in at else login).put("session", full && exp == null).put("sameSite", when (at["samesite"]?.lowercase()) { "none" -> "no_restriction"; "strict" -> "strict"; "lax" -> "lax"; else -> "unspecified" })
                if (exp != null) o.put("expirationDate", exp); out.put(o) }; re(m, out) } } }

    private fun dialog(m: JSONObject) { val b = m.getJSONArray("buttons").let { l -> List(l.length()) { l.getString(it).replace("&", "") } }; val cancel = m.optInt("cancelId", -1); var checked = m.optBoolean("checked"); var done = false
        fun end(i: Int) { if (!done) { done = true; re(m, JSONObject().put("response", i).put("checked", checked)) } }
        val box = android.widget.LinearLayout(a).apply { orientation = android.widget.LinearLayout.VERTICAL; val p = (20 * d).toInt(); setPadding(p, p / 2, p, 0) }; val dl = AlertDialog.Builder(a).setTitle(m.optString("message").take(200)).setView(android.widget.ScrollView(a).apply { addView(box) }).setOnDismissListener { end(if (cancel >= 0) cancel else b.lastIndex) }.create()
        if (!m.isNull("detail") && m.optString("detail").isNotEmpty()) box.addView(android.widget.TextView(a).apply { text = m.getString("detail"); setTextIsSelectable(true) })
        if (!m.isNull("checkbox") && m.optString("checkbox").isNotEmpty()) box.addView(android.widget.CheckBox(a).apply { text = m.getString("checkbox"); isChecked = checked; setOnCheckedChangeListener { _, c -> checked = c } })
        b.forEachIndexed { i, t -> box.addView(android.widget.Button(a).apply { text = t; isAllCaps = false; setOnClickListener { end(i); dl.dismiss() } }) }; dl.show() }
    private fun menu(m: JSONObject, items: JSONArray, root: Boolean = true) { val l = List(items.length()) { items.getJSONObject(it) }.filter { it.optString("type") != "separator" && it.optString("label").isNotEmpty() }; if (l.isEmpty()) { re(m, null); return }; var chosen = false
        AlertDialog.Builder(a).setItems(l.map { (if (it.optBoolean("checked")) "✓ " else "") + it.getString("label") + if (it.has("sub")) " ›" else "" }.toTypedArray()) { _, i -> chosen = true; val x = l[i]; if (x.has("sub")) menu(m, x.getJSONArray("sub"), false) else re(m, if (x.optBoolean("enabled", true)) x.getInt("id") else null) }.setOnDismissListener { if (!chosen) re(m, null) }.show() }

    /** Back: close the top extra window, then go back in the page. False means there was nothing to do. */
    fun back(): Boolean { wins.entries.lastOrNull { !it.value.main && it.value.shown }?.let { send(msg("win.close", "win" to it.key)); return true }; val w = wcs.values.filter { it.place?.optBoolean("visible") == true && it.url.startsWith("https://claude.ai") }.maxByOrNull { it.place!!.optInt("z") } ?: return false; if (!w.web.canGoBack()) return false; w.web.goBack(); return true }
    companion object { const val SYNC = "/__cda_sync__"; const val FAKE = ".cda.invalid"; val END = Any() }
}
