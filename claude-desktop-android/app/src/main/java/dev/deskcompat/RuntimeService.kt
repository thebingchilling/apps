package dev.deskcompat

import android.app.*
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

/** Owns the Linux processes, in the foreground so Android keeps long Claude Code sessions alive. */
class RuntimeService : Service() {
    interface Ui { fun step(s: String); fun failed(s: String); fun connected(); fun message(m: JSONObject); fun stopped() }
    inner class Local : Binder() { val service get() = this@RuntimeService }
    val linux by lazy { Linux(this) }; var ui: Ui? = null; set(v) { field = v; if (v != null) { last?.let(v::step); if (link != null) v.connected() } }
    @Volatile var link: HostLink? = null; private set
    @Volatile private var proc: java.lang.Process? = null; @Volatile private var busy = false; @Volatile private var quitting = false; private var last: String? = null
    val log = ArrayDeque<String>(); private val main = Handler(Looper.getMainLooper()); private var wake: PowerManager.WakeLock? = null
    override fun onBind(i: Intent?) = Local()
    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int { if (i?.action == "stop") { stopAll(); return START_NOT_STICKY }; return START_NOT_STICKY }
    override fun onCreate() {
        super.onCreate(); val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("run", "Running", NotificationManager.IMPORTANCE_LOW)); nm.createNotificationChannel(NotificationChannel("app", "Claude notifications", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE); val stop = PendingIntent.getService(this, 1, Intent(this, RuntimeService::class.java).setAction("stop"), PendingIntent.FLAG_IMMUTABLE)
        startForeground(1, Notification.Builder(this, "run").setSmallIcon(R.drawable.ic_fg).setContentTitle("Claude Desktop is running").setContentIntent(open).addAction(Notification.Action.Builder(null, "Quit", stop).build()).build())
    }
    private fun say(s: String) { last = s; main.post { ui?.step(s) } }
    private fun line(s: String) { synchronized(log) { log += s.take(400); while (log.size > 300) log.removeFirst() }; android.util.Log.i("cda", s.take(1000)); if (s.startsWith("STEP ")) say(s.drop(5)) }
    fun logText() = synchronized(log) { log.joinToString("\n") }

    fun launch(ua: String, url: String?) {
        if (busy || proc != null) { if (url != null) link?.send(msg("openUrl", "url" to url)); return }; busy = true; quitting = false
        thread(name = "runtime") {
            try {
                linux.installBase(::say); linux.syncScripts()
                if (!linux.installed) { val r = linux.setup("install", ::line); if (r != 0) throw IllegalStateException("Setup stopped (code $r)") }
                run(ua, url)
            } catch (e: Exception) { line("ERROR $e"); main.post { ui?.failed(e.message ?: e.toString()) } } finally { busy = false }
        }
    }
    private fun run(ua: String, url: String?) {
        var again = true; var open = url
        while (again && !quitting) {
            again = false; say("Starting Claude Desktop"); linux.socket.delete()
            val dm = resources.displayMetrics; val night = resources.configuration.uiMode and 48 == 32
            val p = linux.process("/bin/bash", "/opt/cda/start.sh", *listOfNotNull(open).toTypedArray(), env = mapOf("CDA_SOCKET" to "/run/cda.sock", "CDA_KEY" to secret(), "CDA_UA" to ua, "CDA_SYNC_URL" to "1", "CDA_DARK" to if (night) "1" else "0", "CDA_LOCALE" to java.util.Locale.getDefault().toLanguageTag(), "CDA_SCALE" to "${dm.density}", "CDA_WIDTH" to "${(dm.widthPixels / dm.density).toInt()}", "CDA_HEIGHT" to "${(dm.heightPixels / dm.density).toInt()}"))
            proc = p; open = null; var rolled = false
            val l = HostLink(linux.socket, { m -> if (m.optString("t") == "relaunch") again = true; onHost(m) }, { })
            thread(name = "connect") { if (l.connect { p.isAlive }) { link = l; main.post { ui?.connected() } } else if (p.isAlive) { line("ERROR Claude Desktop did not answer"); p.destroy() } }
            p.outputStream.close(); p.inputStream.bufferedReader().forEachLine { if (it.startsWith("ROLLBACK ")) { rolled = true; line("STEP Version ${it.drop(9)} did not start; going back") } else line(it) }
            val code = p.waitFor(); l.close(); link = null; proc = null; main.post { ui?.stopped() }
            if (rolled) again = true else if (!again && !quitting && code != 0) throw IllegalStateException("Claude Desktop stopped (code $code)")
        }
        if (!again || quitting) main.post { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf() }
    }
    private fun onHost(m: JSONObject) { when (m.optString("t")) {
        "wake" -> main.post { if (m.optBoolean("on")) { if (wake == null) wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "cda:task").apply { acquire(6 * 3600_000L) } } else { wake?.takeIf { it.isHeld }?.release(); wake = null } }
        "notify" -> { val i = PendingIntent.getActivity(this, m.getString("id").hashCode(), Intent(this, MainActivity::class.java).putExtra("notify", m.getString("id")), PendingIntent.FLAG_IMMUTABLE); getSystemService(NotificationManager::class.java).notify(m.getString("id"), 2, Notification.Builder(this, "app").setSmallIcon(R.drawable.ic_fg).setContentTitle(m.optString("title")).setContentText(m.optString("body")).setStyle(Notification.BigTextStyle().bigText(m.optString("body"))).setAutoCancel(true).setContentIntent(i).build()) }
        "notify.close" -> getSystemService(NotificationManager::class.java).cancel(m.getString("id"), 2)
        "exit" -> quitting = true
        else -> ui?.message(m) } }
    /** Runs once a working window has been seen: fetches a newer release for the next start, at most daily. */
    fun checkForUpdate() { val p = getSharedPreferences("app", 0); val now = System.currentTimeMillis(); if (now - p.getLong("checked", 0) < 86_400_000L) return
        thread(name = "update") { val r = runCatching { linux.setup("update") { s -> android.util.Log.i("cda-update", s) } }.getOrDefault(-1); if (r == 0) p.edit().putLong("checked", now).apply() } }
    fun stopAll() { quitting = true; proc?.destroy(); stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); ui?.stopped() }
    override fun onDestroy() { proc?.destroy(); wake?.takeIf { it.isHeld }?.release(); super.onDestroy() }

    /** Random secret for Claude's saved sign-in, itself encrypted by a key that never leaves the Keystore. */
    private fun secret(): String {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val k = (ks.getKey("cda", null) as SecretKey?) ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run { init(KeyGenParameterSpec.Builder("cda", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build()); generateKey() }
        val p = getSharedPreferences("app", Context.MODE_PRIVATE); val c = Cipher.getInstance("AES/GCM/NoPadding")
        p.getString("secret", null)?.let { s -> runCatching { val (iv, d) = s.split(':').map { Base64.decode(it, Base64.NO_WRAP) }; c.init(Cipher.DECRYPT_MODE, k, GCMParameterSpec(128, iv)); return String(c.doFinal(d)) } }
        val v = Base64.encodeToString(ByteArray(32).also { java.security.SecureRandom().nextBytes(it) }, Base64.NO_WRAP); c.init(Cipher.ENCRYPT_MODE, k); val e = c.doFinal(v.toByteArray())
        p.edit().putString("secret", Base64.encodeToString(c.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(e, Base64.NO_WRAP)).apply(); return v
    }
}
