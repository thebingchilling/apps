package dev.deskcompat

import android.app.*
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.os.*
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.concurrent.thread

/** Runs Claude Desktop and holds its windows. Lives as long as the app's process, not just one screen,
 *  so closing and reopening the app picks up exactly where it was. */
class Engine private constructor(private val app: Context) {
    interface Ui { fun step(s: String); fun failed(s: String); fun connected(); fun stopped(); fun ready() }
    val linux = Linux(app); val host = WindowHost(app, { link }, linux)
    private val main = Handler(Looper.getMainLooper()); private val prefs = app.getSharedPreferences("app", 0)
    @Volatile var link: HostLink? = null; private set
    @Volatile private var proc: java.lang.Process? = null; @Volatile private var running = false; @Volatile private var quitting = false
    private var last: String? = null; private var error: String? = null; var isReady = false; private set
    private var busy = false; private var visible = false; private var awake = true; var settingUp = false; private set
    @Volatile private var again = false; @Volatile private var pendingUrl: String? = null; private var updating = false; private var wake: PowerManager.WakeLock? = null; private val log = ArrayDeque<String>(); private var began = SystemClock.elapsedRealtime()
    var ui: Ui? = null; set(v) { field = v; if (v != null) { last?.let(v::step); if (isReady) v.ready() else if (link != null) v.connected(); error?.let(v::failed) } }

    init { val nm = app.getSystemService(NotificationManager::class.java)
        nm.deleteNotificationChannel("run"); nm.createNotificationChannel(NotificationChannel("work", "Claude Code working in the background", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) }); nm.createNotificationChannel(NotificationChannel("app", "Messages from Claude", NotificationManager.IMPORTANCE_DEFAULT))
        host.onShown = { line("page shown after ${(SystemClock.elapsedRealtime() - began) / 1000.0}s"); isReady = true; ui?.ready(); main.postDelayed({ checkForUpdate() }, 90_000) }
        // The app now lives for days, across Wi-Fi and mobile data, so name servers must follow the network.
        runCatching { app.getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onLinkPropertiesChanged(n: Network, l: LinkProperties) { runCatching { linux.dns(l) } }
            override fun onAvailable(n: Network) { main.postDelayed({ host.online() }, 1000) } }) } }

    private fun say(s: String) { last = s; main.post { ui?.step(s) } }
    fun line(s: String) { synchronized(log) { log += s.take(400); while (log.size > 300) log.removeFirst() }; android.util.Log.i("cda", s.take(1000)); if (s.startsWith("STEP ")) say(s.drop(5)) }
    fun logText() = synchronized(log) { log.joinToString("\n") }

    fun launch(ua: String, url: String?) {
        if (running) { if (url != null) openUrl(url); return }; running = true; resting = false; quitting = false; error = null; began = SystemClock.elapsedRealtime(); visible = true; settingUp = !linux.installed; keepAlive()
        thread(name = "runtime") {
            try {
                linux.killAll() // leftovers of an earlier run would hold on to memory and files
                linux.installBase(::say); linux.syncScripts()
                if (!linux.installed) { val r = linux.setup("install", ::line); if (r != 0) throw IllegalStateException("Setup stopped (code $r)") }
                main.post { settingUp = false; keepAlive() }
                run(ua, url)
            } catch (e: Exception) { line("ERROR $e"); main.post { settingUp = false; keepAlive(); error = e.message ?: e.toString(); ui?.failed(error!!) } } finally { running = false }
        }
    }
    /** A claude:// link, such as the end of a sign-in. Kept until Claude can take it. */
    fun openUrl(url: String) { val l = link; if (l != null) l.send(msg("openUrl", "url" to url)) else pendingUrl = url }
    private fun run(ua: String, url: String?) {
        again = true; var open = url
        while (again) {
            again = false; quitting = false; say("Starting Claude"); linux.socket.delete(); val dm = app.resources.displayMetrics; val night = app.resources.configuration.uiMode and 48 == 32
            val p = linux.process("/bin/bash", "/opt/cda/start.sh", *listOfNotNull(open).toTypedArray(), env = mapOf("CDA_SOCKET" to "/run/cda.sock", "CDA_KEY_STDIN" to "1", "CDA_UA" to ua, "CDA_SYNC_URL" to "1", "CDA_DARK" to if (night) "1" else "0", "CDA_LOCALE" to java.util.Locale.getDefault().toLanguageTag(), "CDA_SCALE" to "${dm.density}", "CDA_WIDTH" to "${(dm.widthPixels / dm.density).toInt()}", "CDA_HEIGHT" to "${(dm.heightPixels / dm.density).toInt()}"))
            proc = p; open = null; var rolled = false; val at = SystemClock.elapsedRealtime()
            val l = HostLink(linux.socket, { m -> if (m.optString("t") == "relaunch") again = true; onHost(m) }, { })
            thread(name = "connect") { if (l.connect { p.isAlive }) { link = l; awake = true; pendingUrl?.let { u -> pendingUrl = null; openUrl(u) }; line("backend answered after ${(SystemClock.elapsedRealtime() - at) / 1000.0}s"); main.post { host.state(); ui?.connected(); keepAlive() } } else if (p.isAlive) { line("ERROR Claude Desktop did not answer"); linux.killAll() } }
            p.outputStream.use { it.write(secret().toByteArray()) } // not an argument: those show up in process lists
            p.inputStream.bufferedReader().forEachLine { if (it.startsWith("ROLLBACK ")) { rolled = true; line("STEP Version ${it.drop(9)} did not start; going back") } else line(it) }
            val code = p.waitFor(); l.close(); link = null; proc = null; main.post { isReady = false; working(false); host.clear() }
            if (rolled) again = true else if (!again && !quitting && code != 0) throw IllegalStateException("Claude Desktop stopped (code $code)")
        }
        running = false; main.post { if (!running) { last = null; ui?.stopped() } }
    }
    private fun onHost(m: JSONObject) { when (m.optString("t")) {
        // Claude asks to keep the computer awake exactly while a Claude Code session is working.
        "wake" -> if (m.optString("type", "prevent-app-suspension") == "prevent-app-suspension") main.post { working(m.optBoolean("on")) }
        "notify" -> { val i = PendingIntent.getActivity(app, m.getString("id").hashCode(), Intent(app, MainActivity::class.java).putExtra("notify", m.getString("id")), PendingIntent.FLAG_IMMUTABLE); app.getSystemService(NotificationManager::class.java).notify(m.getString("id"), 2, Notification.Builder(app, "app").setSmallIcon(R.drawable.ic_fg).setContentTitle(m.optString("title")).setContentText(m.optString("body")).setStyle(Notification.BigTextStyle().bigText(m.optString("body"))).setAutoCancel(true).setContentIntent(i).build()) }
        "notify.close" -> app.getSystemService(NotificationManager::class.java).cancel(m.getString("id"), 2)
        "exit" -> quitting = true
        else -> host.onMessage(m) } }

    // ---- staying alive: a notification appears only while Claude Code works and the app is off screen
    fun shown(on: Boolean) { visible = on; idle = SystemClock.elapsedRealtime(); if (!on) host.saveState(); keepAlive(); host.visible(on); if (on && isReady) main.postDelayed({ checkForUpdate() }, 90_000) }
    private fun working(on: Boolean) { busy = on; idle = SystemClock.elapsedRealtime(); keepAlive() }
    private fun hold(on: Boolean) { if (on) { if (wake == null) wake = app.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "cda:task").apply { acquire(6 * 3600_000L) } } else { wake?.takeIf { it.isHeld }?.release(); wake = null } }
    private fun keepAlive() { hold(busy || settingUp); planRest()
        // Claude treats "suspend" as the computer going to sleep, so never say it while work goes on.
        val on = visible || busy; if (on != awake && link != null) { awake = on; link?.send(msg("lifecycle", "foreground" to on)) }
        WorkService.title = if (settingUp) "Setting up Claude" else "Claude Code is working"; val want = (busy || settingUp) && !visible; if (want == WorkService.wanted) return; WorkService.wanted = want; if (want) runCatching { app.startForegroundService(Intent(app, WorkService::class.java)) }.onFailure { WorkService.wanted = false; line("could not stay in the background: $it") } else WorkService.live?.stopSelf() }

    /** Fetches a newer release for the next start. By itself at most daily, on Wi-Fi only (about 180 MB), and six hours after a failure. */
    fun checkForUpdate(asked: ((String) -> Unit)? = null) { val now = System.currentTimeMillis(); if (updating || link == null) { asked?.invoke("Already checking, or Claude is not running yet"); return }
        if (asked == null && (now - prefs.getLong("checked", 0) < 86_400_000L || now - prefs.getLong("tried", 0) < 6 * 3600_000L || app.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered)) return
        if (app.filesDir.usableSpace < 1_000_000_000L) { line("update: skipped, less than 1 GB free"); asked?.invoke("An update needs 1 GB of free space for a moment"); return }
        updating = true; prefs.edit().putLong("tried", now).apply(); var last = ""
        thread(name = "update") { val r = runCatching { linux.setup("update") { s -> if (s.startsWith("STEP ")) last = s.drop(5); line("update: ${s.removePrefix("STEP ")}") } }.getOrDefault(-1); if (r == 0) prefs.edit().putLong("checked", now).apply() else line("update: failed (code $r)"); main.post { updating = false; asked?.invoke(if (r != 0) "The update did not work. See Copy log." else if (last.endsWith("is ready")) "$last. It starts with the next restart." else last) } } }
    /** A crash is met with a quiet restart, but not over and over. */
    fun mayRetry(): Boolean { val now = SystemClock.elapsedRealtime(); fails.removeAll { now - it > 10 * 60_000 }; fails += now; return fails.size < 3 }
    private val fails = ArrayList<Long>()
    /** Unused for half an hour and memory is getting short, or unused for hours: stop completely, so Claude takes no memory.
     *  Opening the app starts it again on the same page. While there is room, it stays, because coming back is then instant. */
    private fun roomy() = ActivityManager.MemoryInfo().let { app.getSystemService(ActivityManager::class.java).getMemoryInfo(it); !it.lowMemory && it.availMem > it.totalMem / 4 }
    var resting = false; val stopped get() = !running; private var restAt = 0L; private var idle = 0L
    private val rest = Runnable { if (!visible && !busy && !settingUp && link != null) { if (updating || host.fleeting() || SystemClock.elapsedRealtime() > restAt + 60_000) planRest(2 * 60_000L) else if (roomy() && SystemClock.elapsedRealtime() - idle < LONG) planRest() else { line("resting: unused for a while"); resting = true; stop(false) } } } // late means the phone slept or had us frozen: the user may be coming back right now, so look again shortly
    private fun planRest(ms: Long = REST) { main.removeCallbacks(rest); if (!visible && !busy) { restAt = SystemClock.elapsedRealtime() + ms; main.postDelayed(rest, ms) } }
    private fun stop(startAgain: Boolean) { val p = proc ?: return; again = startAgain; host.saveState(); link?.send(msg("quit")); main.postDelayed({ if (p.isAlive) linux.killAll() }, 7000) }
    /** Starts Claude afresh, for example to use newly shared folders. */
    fun restart() = stop(true)

    /** Random secret for Claude's saved sign-in, itself encrypted by a key that never leaves the Keystore. */
    private fun secret(): String {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val k = (ks.getKey("cda", null) as SecretKey?) ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run { init(KeyGenParameterSpec.Builder("cda", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build()); generateKey() }
        val p = app.getSharedPreferences("app", Context.MODE_PRIVATE); val c = Cipher.getInstance("AES/GCM/NoPadding")
        // The key store sometimes fails for a moment. A new key would sign Claude Code out for good, so be sure first.
        p.getString("secret", null)?.let { s -> repeat(5) { n -> runCatching { val (iv, d) = s.split(':').map { Base64.decode(it, Base64.NO_WRAP) }; c.init(Cipher.DECRYPT_MODE, k, GCMParameterSpec(128, iv)); return String(c.doFinal(d)) }.onFailure { line("key store: $it"); Thread.sleep(300L * (n + 1)) } } }
        val v = Base64.encodeToString(ByteArray(32).also { java.security.SecureRandom().nextBytes(it) }, Base64.NO_WRAP); c.init(Cipher.ENCRYPT_MODE, k); val e = c.doFinal(v.toByteArray())
        p.edit().putString("secret", Base64.encodeToString(c.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(e, Base64.NO_WRAP)).commit(); return v
    }

    companion object { const val REST = 30 * 60_000L; const val LONG = 4 * 3600_000L; private var one: Engine? = null; fun get(c: Context): Engine = one ?: Engine(c.applicationContext).also { one = it } }
}

/** Exists only while Claude Code is working and the app is off screen. Android requires its notification. */
class WorkService : Service() {
    override fun onBind(i: Intent?): IBinder? = null
    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        live = this; startForeground(1, Notification.Builder(this, "work").setSmallIcon(R.drawable.ic_fg).setContentTitle(title).setContentIntent(open).build())
        if (!wanted) stopSelf() // no longer needed by the time Android started us; stopping any earlier would crash
        return START_NOT_STICKY
    }
    override fun onDestroy() { live = null; super.onDestroy() }
    companion object { @Volatile var wanted = false; @Volatile var title = ""; var live: WorkService? = null }
}
