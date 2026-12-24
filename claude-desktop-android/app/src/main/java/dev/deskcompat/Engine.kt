package dev.deskcompat

import android.app.*
import android.content.ComponentName
import android.content.Context
import android.content.Intent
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
    private var busy = false; private var visible = false; private var wake: PowerManager.WakeLock? = null; private val log = ArrayDeque<String>(); private val t0 = SystemClock.elapsedRealtime()
    var ui: Ui? = null; set(v) { field = v; if (v != null) { last?.let(v::step); if (isReady) v.ready() else if (link != null) v.connected(); error?.let(v::failed) } }

    init { val nm = app.getSystemService(NotificationManager::class.java)
        nm.deleteNotificationChannel("run"); nm.createNotificationChannel(NotificationChannel("work", "Claude Code working in the background", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) }); nm.createNotificationChannel(NotificationChannel("app", "Messages from Claude", NotificationManager.IMPORTANCE_DEFAULT))
        host.onHealthy = { line("page shown after ${(SystemClock.elapsedRealtime() - t0) / 1000.0}s"); isReady = true; ui?.ready(); main.postDelayed({ checkForUpdate() }, 90_000) } }

    private fun say(s: String) { last = s; main.post { ui?.step(s) } }
    fun line(s: String) { synchronized(log) { log += s.take(400); while (log.size > 300) log.removeFirst() }; android.util.Log.i("cda", s.take(1000)); if (s.startsWith("STEP ")) say(s.drop(5)) }
    fun logText() = synchronized(log) { log.joinToString("\n") }

    fun launch(ua: String, url: String?) {
        if (running) { if (url != null) link?.send(msg("openUrl", "url" to url)); return }; running = true; quitting = false; error = null
        thread(name = "runtime") {
            try {
                linux.installBase(::say); linux.syncScripts()
                if (!linux.installed) { val r = linux.setup("install", ::line); if (r != 0) throw IllegalStateException("Setup stopped (code $r)") }
                run(ua, url)
            } catch (e: Exception) { line("ERROR $e"); main.post { error = e.message ?: e.toString(); ui?.failed(error!!) } } finally { running = false }
        }
    }
    private fun run(ua: String, url: String?) {
        var again = true; var open = url
        while (again && !quitting) {
            again = false; say("Starting Claude"); linux.socket.delete(); val dm = app.resources.displayMetrics; val night = app.resources.configuration.uiMode and 48 == 32
            val p = linux.process("/bin/bash", "/opt/cda/start.sh", *listOfNotNull(open).toTypedArray(), env = mapOf("CDA_SOCKET" to "/run/cda.sock", "CDA_KEY" to secret(), "CDA_UA" to ua, "CDA_SYNC_URL" to "1", "CDA_DARK" to if (night) "1" else "0", "CDA_LOCALE" to java.util.Locale.getDefault().toLanguageTag(), "CDA_SCALE" to "${dm.density}", "CDA_WIDTH" to "${(dm.widthPixels / dm.density).toInt()}", "CDA_HEIGHT" to "${(dm.heightPixels / dm.density).toInt()}"))
            proc = p; open = null; var rolled = false; val at = SystemClock.elapsedRealtime()
            val l = HostLink(linux.socket, { m -> if (m.optString("t") == "relaunch") again = true; onHost(m) }, { })
            thread(name = "connect") { if (l.connect { p.isAlive }) { link = l; line("backend answered after ${(SystemClock.elapsedRealtime() - at) / 1000.0}s"); main.post { host.state(); ui?.connected() } } else if (p.isAlive) { line("ERROR Claude Desktop did not answer"); p.destroy() } }
            p.outputStream.close(); p.inputStream.bufferedReader().forEachLine { if (it.startsWith("ROLLBACK ")) { rolled = true; line("STEP Version ${it.drop(9)} did not start; going back") } else line(it) }
            val code = p.waitFor(); l.close(); link = null; proc = null; main.post { isReady = false; working(false); host.clear() }
            if (rolled) again = true else if (!again && !quitting && code != 0) throw IllegalStateException("Claude Desktop stopped (code $code)")
        }
        main.post { last = null; ui?.stopped() }
    }
    private fun onHost(m: JSONObject) { when (m.optString("t")) {
        // Claude asks to keep the computer awake exactly while a Claude Code session is working.
        "wake" -> if (m.optString("type", "prevent-app-suspension") == "prevent-app-suspension") main.post { working(m.optBoolean("on")) }
        "notify" -> { val i = PendingIntent.getActivity(app, m.getString("id").hashCode(), Intent(app, MainActivity::class.java).putExtra("notify", m.getString("id")), PendingIntent.FLAG_IMMUTABLE); app.getSystemService(NotificationManager::class.java).notify(m.getString("id"), 2, Notification.Builder(app, "app").setSmallIcon(R.drawable.ic_fg).setContentTitle(m.optString("title")).setContentText(m.optString("body")).setStyle(Notification.BigTextStyle().bigText(m.optString("body"))).setAutoCancel(true).setContentIntent(i).build()) }
        "notify.close" -> app.getSystemService(NotificationManager::class.java).cancel(m.getString("id"), 2)
        "exit" -> quitting = true
        else -> host.onMessage(m) } }

    // ---- staying alive: a notification appears only while Claude Code works and the app is off screen
    fun shown(on: Boolean) { visible = on; if (!on) host.saveState(); link?.send(msg("lifecycle", "foreground" to on)); keepAlive() }
    private fun working(on: Boolean) { busy = on; if (on) { if (wake == null) wake = app.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "cda:task").apply { acquire(6 * 3600_000L) } } else { wake?.takeIf { it.isHeld }?.release(); wake = null }; keepAlive() }
    private fun keepAlive() { val want = busy && !visible; if (want == WorkService.wanted) return; WorkService.wanted = want; if (want) runCatching { app.startForegroundService(Intent(app, WorkService::class.java)) }.onFailure { WorkService.wanted = false; line("could not stay in the background: $it") } else WorkService.live?.stopSelf() }

    /** Fetches a newer release for the next start, at most daily. */
    private fun checkForUpdate() { val now = System.currentTimeMillis(); if (link == null || now - prefs.getLong("checked", 0) < 86_400_000L) return
        thread(name = "update") { val r = runCatching { linux.setup("update") { s -> android.util.Log.i("cda-update", s) } }.getOrDefault(-1); if (r == 0) prefs.edit().putLong("checked", now).apply() } }

    /** Random secret for Claude's saved sign-in, itself encrypted by a key that never leaves the Keystore. */
    private fun secret(): String {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val k = (ks.getKey("cda", null) as SecretKey?) ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run { init(KeyGenParameterSpec.Builder("cda", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build()); generateKey() }
        val p = app.getSharedPreferences("app", Context.MODE_PRIVATE); val c = Cipher.getInstance("AES/GCM/NoPadding")
        p.getString("secret", null)?.let { s -> runCatching { val (iv, d) = s.split(':').map { Base64.decode(it, Base64.NO_WRAP) }; c.init(Cipher.DECRYPT_MODE, k, GCMParameterSpec(128, iv)); return String(c.doFinal(d)) } }
        val v = Base64.encodeToString(ByteArray(32).also { java.security.SecureRandom().nextBytes(it) }, Base64.NO_WRAP); c.init(Cipher.ENCRYPT_MODE, k); val e = c.doFinal(v.toByteArray())
        p.edit().putString("secret", Base64.encodeToString(c.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(e, Base64.NO_WRAP)).apply(); return v
    }

    companion object { private var one: Engine? = null; fun get(c: Context): Engine = one ?: Engine(c.applicationContext).also { one = it } }
}

/** Exists only while Claude Code is working and the app is off screen. Android requires its notification. */
class WorkService : Service() {
    override fun onBind(i: Intent?): IBinder? = null
    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        live = this; startForeground(1, Notification.Builder(this, "work").setSmallIcon(R.drawable.ic_fg).setContentTitle("Claude Code is working").setContentIntent(open).build())
        if (!wanted) stopSelf() // no longer needed by the time Android started us; stopping any earlier would crash
        return START_NOT_STICKY
    }
    override fun onDestroy() { live = null; super.onDestroy() }
    companion object { @Volatile var wanted = false; var live: WorkService? = null }
}
