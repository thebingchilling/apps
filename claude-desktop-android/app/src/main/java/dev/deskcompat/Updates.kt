package dev.deskcompat

import android.app.PendingIntent
import android.content.*
import android.content.pm.PackageInstaller
import android.os.Build
import org.json.JSONArray
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.concurrent.thread

object Updates {
    private const val RELEASES = "https://api.github.com/repos/thebingchilling/apps/releases?per_page=100"; private const val TAG = "claude-desktop-android-"; private const val FILE = "claude-desktop-android.apk"
    @Volatile var busy = false; private set
    class Found(val text: String, val app: Boolean)

    @Volatile private var tell: (String) -> Unit = {}; @Volatile private var end: (Found) -> Unit = {}; @Volatile private var last = ""
    /** Called again while busy, as by a screen that Android has just made anew, it follows the check already running. */
    fun check(c: Context, linux: Linux, show: (String) -> Unit, log: (String) -> Unit, done: (Found) -> Unit) {
        tell = show; end = done; if (busy) return show(last); busy = true; val step = { t: String -> last = t; tell(t) }
        thread(name = "update") { val claude = runCatching { claude(c, linux, step, log) }.getOrElse { log("update: $it"); "Claude could not be updated" }; step("Checking this app"); val own = runCatching { own(c, step, log) }.getOrElse { log("app update: $it"); "This app could not be updated" }
            busy = false; end(Found(listOf(claude, own).filter { it.isNotEmpty() }.joinToString("\n"), waiting(c) != null)) }
    }
    private fun claude(c: Context, linux: Linux, step: (String) -> Unit, log: (String) -> Unit): String { if (c.filesDir.usableSpace < 1_000_000_000L) return "Updating Claude needs 1 GB of free space for a moment"
        var last = ""; val r = linux.setup("update") { s -> if (s.startsWith("STEP ")) { last = s.drop(5); step(last) }; log("update: ${s.removePrefix("STEP ")}") }; if (r != 0) { log("update: failed (code $r)"); return "Claude could not be updated" }; return last }

    fun waiting(c: Context) = File(c.filesDir, "update.apk").takeIf { it.exists() && newer(c, it) }
    @Suppress("DEPRECATION") private fun newer(c: Context, f: File) = c.packageManager.getPackageArchiveInfo(f.path, 0)?.let { it.packageName == c.packageName && it.versionCode > BuildConfig.VERSION_CODE } ?: false
    private fun open(u: String) = (URL(u).openConnection() as HttpURLConnection).apply { connectTimeout = 20000; readTimeout = 30000; setRequestProperty("User-Agent", "updater"); if (responseCode != 200) throw java.io.IOException("answer $responseCode") }
    private fun own(c: Context, step: (String) -> Unit, log: (String) -> Unit): String { val f = File(c.filesDir, "update.apk"); if (f.exists() && !newer(c, f)) f.delete()
        val r = Release.newest(JSONArray(open(RELEASES).inputStream.bufferedReader().use { it.readText() }), TAG, FILE); if (r == null || r.build <= BuildConfig.VERSION_CODE) return ""
        if (c.getSharedPreferences("app", 0).getInt("apk", 0) == r.build && waiting(c) != null) return "Installing build ${r.build} of this app"; step("Downloading build ${r.build} of this app")
        val t = File(c.cacheDir, "update.part"); val md = MessageDigest.getInstance("SHA-256"); open(r.url).inputStream.use { i -> t.outputStream().use { o -> val b = ByteArray(1 shl 16); while (true) { val n = i.read(b); if (n < 0) break; md.update(b, 0, n); o.write(b, 0, n) } } }
        if (md.digest().joinToString("") { "%02x".format(it) } != r.sha256 || !newer(c, t)) { t.delete(); throw SecurityException("the download is not what was published") }
        t.copyTo(f, true); t.delete(); c.getSharedPreferences("app", 0).edit().putInt("apk", r.build).apply(); log("app update: build ${r.build} is here"); return "Installing build ${r.build} of this app" }

    fun install(c: Context, log: (String) -> Unit) { val f = waiting(c) ?: return; val tmp = "/data/local/tmp/claude-desktop-android.apk" // Android's installer may not read this app's own files, hence the copy
        val code = runCatching { ProcessBuilder("su", "-c", "cat > $tmp && pm install -r $tmp; r=\$?; rm -f $tmp; exit \$r").redirectErrorStream(true).start().let { p -> p.outputStream.use { o -> f.inputStream().use { it.copyTo(o) } }; p.inputStream.bufferedReader().forEachLine { log("app update: $it") }; p.waitFor() } }.getOrElse { log("app update: no root"); -1 }
        if (code != 0) ask(c, f) }
    private fun ask(c: Context, f: File) { val pi = c.packageManager.packageInstaller; val id = pi.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL))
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
    @Suppress("DEPRECATION") override fun onReceive(c: Context, i: Intent) { val r = i.getIntExtra(PackageInstaller.EXTRA_STATUS, -1); if (r > 0 && r != PackageInstaller.STATUS_FAILURE_ABORTED) android.widget.Toast.makeText(c, "Android did not install the update: ${i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}", android.widget.Toast.LENGTH_LONG).show()
        if (r == PackageInstaller.STATUS_PENDING_USER_ACTION) i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)?.let { c.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
}
