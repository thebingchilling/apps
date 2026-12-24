package dev.deskcompat

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.*
import android.content.pm.PackageInstaller
import android.net.ConnectivityManager
import android.os.Build
import org.json.JSONArray
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.concurrent.thread

/** Finds and fetches new versions of Claude and of this app, whether or not Claude is running. */
object Updates {
    private const val EVERY = 4 * 3600_000L; private const val AGAIN = 3600_000L
    private const val RELEASES = "https://api.github.com/repos/thebingchilling/apps/releases?per_page=100"; private const val TAG = "claude-desktop-android-"; private const val FILE = "claude-desktop-android.apk"
    @Volatile var busy = false; private set

    fun schedule(c: Context) { val s = c.getSystemService(JobScheduler::class.java); if (s.getPendingJob(1) == null) s.schedule(JobInfo.Builder(1, ComponentName(c, UpdateJob::class.java)).setPeriodic(EVERY).setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED).setRequiresStorageNotLow(true).setPersisted(true).build()) }

    @Synchronized fun check(c: Context, linux: Linux, asked: Boolean, log: (String) -> Unit, done: (String) -> Unit) {
        val prefs = c.getSharedPreferences("app", 0); val now = System.currentTimeMillis(); if (busy) return done("Already checking")
        if (!asked && (now - prefs.getLong("checked", 0) < EVERY || now - prefs.getLong("tried", 0) < AGAIN || c.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered)) return done("")
        busy = true; prefs.edit().putLong("tried", now).apply()
        thread(name = "update") { val claude = runCatching { claude(c, linux, log) }.getOrElse { log("update: $it"); null }; val own = runCatching { own(c, log) }.getOrElse { log("app update: $it"); null }
            if (claude != null && own != null) prefs.edit().putLong("checked", now).apply(); busy = false
            done(if (claude == null) "The update did not work. See Copy log." else listOf(claude, own ?: "This app could not look for its own update.").filter { it.isNotEmpty() }.joinToString("\n")) }
    }
    private fun claude(c: Context, linux: Linux, log: (String) -> Unit): String? { if (c.filesDir.usableSpace < 1_000_000_000L) { log("update: skipped, less than 1 GB free"); return "An update needs 1 GB of free space for a moment." }
        var last = ""; val r = linux.setup("update") { s -> if (s.startsWith("STEP ")) last = s.drop(5); log("update: ${s.removePrefix("STEP ")}") }; if (r != 0) { log("update: failed (code $r)"); return null }
        return if (last.endsWith("is ready")) "$last. It starts by itself once Claude is not in use." else last }

    fun waiting(c: Context) = File(c.filesDir, "update.apk").takeIf { it.exists() && newer(c, it) }
    @Suppress("DEPRECATION") private fun newer(c: Context, f: File) = c.packageManager.getPackageArchiveInfo(f.path, 0)?.let { it.packageName == c.packageName && it.versionCode > BuildConfig.VERSION_CODE } ?: false
    private fun open(u: String) = (URL(u).openConnection() as HttpURLConnection).apply { connectTimeout = 20000; readTimeout = 30000; setRequestProperty("User-Agent", "updater"); if (responseCode != 200) throw java.io.IOException("answer $responseCode") }
    private fun own(c: Context, log: (String) -> Unit): String { val f = File(c.filesDir, "update.apk"); if (f.exists() && !newer(c, f)) f.delete()
        val r = Release.newest(JSONArray(open(RELEASES).inputStream.bufferedReader().use { it.readText() }), TAG, FILE); if (r == null || r.build <= BuildConfig.VERSION_CODE) return ""
        if (c.getSharedPreferences("app", 0).getInt("apk", 0) == r.build && waiting(c) != null) return "A new version of this app is waiting."
        val t = File(c.cacheDir, "update.part"); val md = MessageDigest.getInstance("SHA-256"); open(r.url).inputStream.use { i -> t.outputStream().use { o -> val b = ByteArray(1 shl 16); while (true) { val n = i.read(b); if (n < 0) break; md.update(b, 0, n); o.write(b, 0, n) } } }
        if (md.digest().joinToString("") { "%02x".format(it) } != r.sha256 || !newer(c, t)) { t.delete(); throw SecurityException("the download is not what was published") }
        t.copyTo(f, true); t.delete(); c.getSharedPreferences("app", 0).edit().putInt("apk", r.build).apply(); log("app update: build ${r.build} is here"); return "Build ${r.build} of this app is ready." }

    /** Only root may install unasked, and Android ends this app while it happens. */
    @Synchronized fun install(c: Context, silent: Boolean, log: (String) -> Unit) { val f = waiting(c) ?: return; val prefs = c.getSharedPreferences("app", 0); val build = prefs.getInt("apk", 0)
        // Android's installer may not read this app's own files, hence the copy.
        if (silent && prefs.getInt("rootTried", 0) != build) { prefs.edit().putInt("rootTried", build).commit(); val tmp = "/data/local/tmp/claude-desktop-android.apk"
            val code = runCatching { ProcessBuilder("su", "-c", "cat > $tmp && pm install -r $tmp; r=\$?; rm -f $tmp; exit \$r").redirectErrorStream(true).start().let { p -> p.outputStream.use { o -> f.inputStream().use { it.copyTo(o) } }; p.inputStream.bufferedReader().forEachLine { log("app update: $it") }; p.waitFor() } }.getOrElse { log("app update: no root"); -1 }; if (code == 0) return }
        if (prefs.getInt("offered", 0) == build) return; prefs.edit().putInt("offered", build).apply()
        c.getSystemService(NotificationManager::class.java).notify(3, Notification.Builder(c, "app").setSmallIcon(R.drawable.ic_fg).setContentTitle("App update ready").setContentText("Tap to install. Claude closes for a moment.").setAutoCancel(true).setContentIntent(PendingIntent.getActivity(c, 3, Intent(c, MainActivity::class.java).putExtra("install", true), PendingIntent.FLAG_IMMUTABLE)).build()) }
    fun ask(c: Context) { val f = waiting(c) ?: return; val pi = c.packageManager.packageInstaller; val id = pi.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL))
        pi.openSession(id).use { s -> s.openWrite("app", 0, f.length()).use { o -> f.inputStream().use { it.copyTo(o) }; s.fsync(o) }
            s.commit(PendingIntent.getBroadcast(c, 4, Intent(c, InstallAnswer::class.java), PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0).intentSender) } }
}

class Release(val build: Int, val url: String, val sha256: String) {
    companion object {
        fun newest(l: JSONArray, tag: String, file: String): Release? = (0 until l.length()).map { l.getJSONObject(it) }.filter { it.getString("tag_name").startsWith(tag) && !it.optBoolean("draft") && !it.optBoolean("prerelease") }.mapNotNull { r ->
            val build = r.getString("tag_name").substringAfterLast('-').toIntOrNull() ?: return@mapNotNull null; val a = r.getJSONArray("assets").let { x -> (0 until x.length()).map { x.getJSONObject(it) } }.firstOrNull { it.getString("name") == file } ?: return@mapNotNull null
            a.optString("digest").takeIf { it.startsWith("sha256:") }?.let { Release(build, a.getString("browser_download_url"), it.drop(7)) } }.maxByOrNull { it.build }
    }
}

/** Android's question whether to install, which it hands back for the app to show. */
class InstallAnswer : BroadcastReceiver() {
    @Suppress("DEPRECATION") override fun onReceive(c: Context, i: Intent) { if (i.getIntExtra(PackageInstaller.EXTRA_STATUS, -1) == PackageInstaller.STATUS_PENDING_USER_ACTION) i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)?.let { c.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
}

class UpdateJob : JobService() {
    override fun onStartJob(p: JobParameters): Boolean { val e = Engine.running; val linux = e?.linux ?: Linux(applicationContext); if (!linux.installed || e?.settingUp == true) return false
        val log: (String) -> Unit = { e?.line(it) ?: android.util.Log.i("cda", it) }
        thread(name = "update-job") { if (Engine.running == null) runCatching { linux.syncScripts() }
            Updates.check(applicationContext, linux, false, log) { Engine.running?.updated() ?: Updates.install(applicationContext, true, log); jobFinished(p, false) } }
        return true }
    override fun onStopJob(p: JobParameters) = false
}
