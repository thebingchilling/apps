package dev.deskcompat

import android.content.Context
import android.net.ConnectivityManager
import android.os.Build
import android.os.Environment
import android.system.Os
import java.io.File
import java.net.URL
import java.security.MessageDigest

/** The private Ubuntu environment and the proot command that enters it. */
class Linux(private val c: Context) {
    val root = File(c.filesDir, "ubuntu"); private val lib = c.applicationInfo.nativeLibraryDir; private val arm = Build.SUPPORTED_ABIS[0] == "arm64-v8a"
    val socket get() = File(root, "run/cda.sock"); private val prefs = c.getSharedPreferences("app", 0)
    val versions = Versions(File(root, "opt/claude")); val installed get() = versions.installed
    var folders: Set<String> get() = prefs.getStringSet("folders", emptySet())!!; set(v) { prefs.edit().putStringSet("folders", v).apply() }
    val direct = Direct(c, root)
    private val url = "https://cdimage.ubuntu.com/ubuntu-base/releases/24.04/release/ubuntu-base-24.04.5-base-${if (arm) "arm64" else "amd64"}.tar.gz"
    private val sha = if (arm) "a91d5a93010193712d346d761372b7c9db6dfcf093893161c64ca107f05914f2" else "e77b6f10c2590cef872b33ee9f635a0e3fd1f57fb074c0e52b5c7f56147a0c86"

    /** Deletes a tree without following links, so nothing outside it can be touched. */
    private fun wipe(f: File) { val p = f.toPath(); if (!java.nio.file.Files.exists(p, java.nio.file.LinkOption.NOFOLLOW_LINKS)) return; java.nio.file.Files.walk(p).use { s -> s.sorted(Comparator.reverseOrder()).forEach { java.nio.file.Files.delete(it) } } }

    /** Copies our scripts in on every start, so an APK update also updates them. */
    fun syncScripts() = synchronized(ALL) {
        val dst = File(root, "opt/cda"); val ver = c.packageManager.getPackageInfo(c.packageName, 0).lastUpdateTime.toString(); val mark = File(dst, ".app"); val fresh = runCatching { mark.readText() }.getOrNull() == ver; if (!fresh) { wipe(dst); File(root, "opt/claude").listFiles { f -> f.name.startsWith("bad-") }?.forEach { it.delete() } } // what failed under the old app may work now
        fun copy(a: String, d: File) { val l = c.assets.list(a)!!; if (l.isEmpty()) { d.parentFile!!.mkdirs(); c.assets.open(a).use { i -> d.outputStream().use { i.copyTo(it) } }; if (a.endsWith(".sh")) Os.chmod(d.path, 493) } else l.forEach { copy("$a/$it", File(d, it)) } }
        if (!fresh) { copy("cda", dst); mark.writeText(ver) }
        dns(c.getSystemService(ConnectivityManager::class.java).let { m -> m.getLinkProperties(m.activeNetwork) })
        File(root, "etc/hosts").writeText("127.0.0.1 localhost\n::1 localhost\n"); File(root, "root/projects").mkdirs(); File(root, "run").mkdirs()
        // Files Android hides from apps, with harmless stand-ins.
        val p = File(c.filesDir, "proc").apply { mkdirs() }; val n = Runtime.getRuntime().availableProcessors()
        File(p, "stat").writeText("cpu  1 0 1 1 0 0 0 0 0 0\n" + (0 until n).joinToString("") { "cpu$it 1 0 1 1 0 0 0 0 0 0\n" } + "btime 1\n"); File(p, "loadavg").writeText("0.10 0.10 0.10 1/100 1\n"); File(p, "uptime").writeText("1000.0 1000.0\n"); File(p, "version").writeText("Linux version 5.15.0 (android)\n"); File(p, "vmstat").writeText("nr_free_pages 1\n")
    }

    /** Points the environment at the current network's name servers, with public ones as a fallback. */
    @Synchronized fun dns(l: android.net.LinkProperties?) { val etc = File(root, "etc"); if (!etc.isDirectory) return
        val own = l?.dnsServers.orEmpty().filter { !it.isLinkLocalAddress }.mapNotNull { it.hostAddress }.take(2); val t = File(etc, ".resolv.new")
        t.writeText((own + listOf("1.1.1.1", "8.8.8.8")).distinct().take(3).joinToString("") { "nameserver $it\n" }); Os.rename(t.path, File(etc, "resolv.conf").path) }

    fun installBase(step: (String) -> Unit) {
        if (File(root, "etc/.base-ok").exists()) return
        wipe(root); if (c.filesDir.usableSpace < 1_500_000_000L) throw java.io.IOException("Not enough free space. Setting up needs 1.5 GB free for a moment, and keeps far less."); val tmp = File(c.cacheDir, "base.tar.gz"); step("Downloading Ubuntu")
        val md = MessageDigest.getInstance("SHA-256"); val con = URL(url).openConnection().apply { connectTimeout = 20000; readTimeout = 30000 }; val total = con.contentLengthLong; var got = 0L; var shown = -1L
        con.getInputStream().use { i -> tmp.outputStream().use { o -> val b = ByteArray(1 shl 16); while (true) { val n = i.read(b); if (n < 0) break; md.update(b, 0, n); o.write(b, 0, n); got += n; if (total > 0 && got * 20 / total != shown) { shown = got * 20 / total; step("Downloading Ubuntu ${shown * 5}%") } } } }
        val sum = md.digest().joinToString("") { "%02x".format(it) }; if (sum != sha) { tmp.delete(); throw SecurityException("Ubuntu download did not match its checksum") }
        step("Unpacking Ubuntu"); tmp.inputStream().use { Untar.extract(it, root, { t, f -> Os.symlink(t, f.path) }, { f, m -> Os.chmod(f.path, m) }) }
        tmp.delete(); File(root, "etc/.base-ok").writeText("1")
    }

    /** Files Claude saves for the user land where the phone's own file apps look, but it sees only its own folder there. */
    private fun downloads(): File? = File(Environment.getExternalStorageDirectory(), "Download/Claude").takeIf { c.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) == android.content.pm.PackageManager.PERMISSION_GRANTED && (it.isDirectory || it.mkdirs()) && it.canWrite() }
    private fun moveOut(to: File) { File(root, DOWN).listFiles()?.filter { it.isFile }?.forEach { f -> val t = File(to, f.name); if (!t.exists() && runCatching { f.copyTo(t) }.onFailure { t.delete() }.isSuccess) f.delete() } }

    private val moving = java.util.concurrent.atomic.AtomicBoolean()
    private fun proot(): MutableList<String> {
        val a = mutableListOf("$lib/libproot.so", "--kill-on-exit", "--link2symlink", "-0", "-r", root.path, "-b", "/dev", "-b", "/proc", "-b", "/sys", "-b", "/proc/self/fd:/dev/fd", "-b", "${root.path}/tmp:/dev/shm", "-w", "/root/projects")
        for ((at, real) in shared()) a += listOf("-b", "$real:$at"); return a
    }
    /** Phone folders and stand-ins, by the path the environment knows them by. */
    private fun shared(): List<Pair<String, String>> { val a = mutableListOf<Pair<String, String>>()
        for (f in listOf("stat", "loadavg", "uptime", "version", "vmstat")) if (runCatching { File("/proc/$f").readText() }.isFailure) a += "/proc/$f" to "${c.filesDir}/proc/$f"
        val sd = Environment.getExternalStorageDirectory(); if (ALL in folders && sd.canRead()) { File(root, "root/Phone").mkdirs(); a += "/root/Phone" to sd.path } else for (f in folders - ALL) File(sd, f).takeIf { it.canRead() }?.let { File(root, "root/Phone/$f").mkdirs(); a += "/root/Phone/$f" to it.path }
        downloads()?.let { d -> File(root, DOWN).mkdirs(); a += "/$DOWN" to d.path; if (moving.compareAndSet(false, true)) kotlin.concurrent.thread(name = "downloads") { try { moveOut(d) } finally { moving.set(false) } } }
        return a
    }
    private val inside get() = mapOf("HOME" to "/root", "USER" to "root", "LANG" to "C.UTF-8", "TERM" to "xterm-256color", "SHELL" to "/bin/bash", "TMPDIR" to "/tmp", "MALLOC_ARENA_MAX" to "2", "MALLOC_TRIM_THRESHOLD_" to "131072", "PATH" to "/root/.local/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin", "TZ" to java.util.TimeZone.getDefault().id)
    private fun start(cmd: List<String>, env: Map<String, String>, more: Map<String, String> = forProot) = ProcessBuilder(cmd).redirectErrorStream(true).apply { environment().apply { clear(); putAll(env); putAll(more) } }.start()
    private val forProot get() = mapOf("LD_LIBRARY_PATH" to lib, "PROOT_LOADER" to "$lib/libproot-loader.so", "PROOT_TMP_DIR" to c.cacheDir.path)

    private fun process(vararg cmd: String): Process = start(proot() + listOf("/usr/bin/env", "-i") + inside.map { "${it.key}=${it.value}" } + cmd, emptyMap())
    /** Starts Claude itself with no shell or other program in between, each of which costs time under proot. boot.js drops the settings meant for proot. */
    fun claude(env: Map<String, String>, url: String?, directly: Boolean): Process {
        val node = "/opt/node/bin/node"; val args = listOf("/opt/cda/runtime/boot.js", "/opt/claude/${versions.current()}/resources") + listOfNotNull(url); val all = inside + env + versions.made() + mapOf("CDA_HEALTHY" to "/opt/claude/healthy", "CDA_REPORT" to "/opt/claude/missing.txt")
        if (!directly) return start(proot() + node + args, all)
        val p = proot(); direct.prepare(shared(), p.dropLast(2), forProot); return start(direct.command(node, *args.toTypedArray()), all, direct.settings(node))
    }
    /** Trims setups made before setup did so itself, and deletes versions no longer needed. */
    fun tidy(line: (String) -> Unit) { if (!File(root, "opt/cda-slim-1").exists()) setup("slim", line); val old = versions.unused(); if (old.isNotEmpty()) kotlin.concurrent.thread(name = "tidy", priority = Thread.MIN_PRIORITY) { old.forEach { runCatching { wipe(it) } } } }

    /** Ends everything running in the environment. proot ignores polite signals, and only our own processes share our user id. */
    fun killAll() { val me = android.os.Process.myPid(); val uid = android.os.Process.myUid(); File("/proc").list()?.mapNotNull { it.toIntOrNull() }?.filter { it != me && runCatching { Os.stat("/proc/$it").st_uid }.getOrNull() == uid }?.forEach { android.os.Process.killProcess(it) } }

    fun setup(what: String, line: (String) -> Unit): Int { val p = process("/bin/bash", "/opt/cda/setup.sh", what); p.outputStream.close(); p.inputStream.bufferedReader().forEachLine(line); return p.waitFor() }

    /** Real file behind a path inside the environment. */
    fun real(path: String): File { if (path == "/$DOWN" || path.startsWith("/$DOWN/")) downloads()?.let { return File(it, path.removePrefix("/$DOWN")) }; val sd = Environment.getExternalStorageDirectory(); if (ALL in folders && (path == "/root/Phone" || path.startsWith("/root/Phone/"))) return File(sd, path.removePrefix("/root/Phone")); for (f in folders - ALL) { val m = "/root/Phone/$f"; if (path == m || path.startsWith("$m/")) return File(sd, f + path.removePrefix(m)) }; return File(root, path.trimStart('/')) }
    companion object { const val ALL = "*"; private const val DOWN = "root/Downloads" }
}
