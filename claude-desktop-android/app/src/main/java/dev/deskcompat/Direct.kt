package dev.deskcompat

import android.content.Context
import android.system.Os
import java.io.File

class Direct(private val c: Context, private val root: File) {
    private val g = File(c.filesDir, "g"); private val lib = c.applicationInfo.nativeLibraryDir; private val arm = android.os.Build.SUPPORTED_ABIS[0] == "arm64-v8a"
    private val loader = if (arm) "ld-linux-aarch64.so.1" else "ld-linux-x86-64.so.2"; private val usr = "$BASE/ubuntu/usr"; private val libs = "$usr/lib/${if (arm) "aarch64" else "x86_64"}-linux-gnu"
    val trial = Trial(File(c.filesDir, "direct"), File(root, "opt/claude/healthy"))
    val possible get() = File(lib, "libcda-direct.so").exists() && runCatching { val a = Os.stat(BASE); val b = Os.stat(c.filesDir.path); a.st_ino == b.st_ino && a.st_dev == b.st_dev }.getOrDefault(false) // the paths are built into glibc, so only for the phone's main user. Newer Androids mount that folder in two places, so names differ

    private fun link(to: String, at: File) { if (runCatching { Os.readlink(at.path) }.getOrNull() != to) { at.parentFile!!.mkdirs(); at.delete(); Os.symlink(to, at.path) } }
    private fun put(f: File, s: String) { if (runCatching { f.readText() }.getOrNull() != s) { f.parentFile!!.mkdirs(); f.writeText(s) } }
    fun prepare(shared: List<Pair<String, String>>, proot: List<String>, settings: Map<String, String>) {
        File(lib).list().orEmpty().filter { it.startsWith("libg-") }.forEach { link("$lib/$it", File(g, "lib/${it.removePrefix("libg-").removeSuffix(".so")}")) }; link("$lib/libcda-direct.so", File(g, "lib/libdirect.so"))
        for (f in listOf("passwd", "group", "nsswitch.conf", "services", "protocols", "hosts", "resolv.conf", "localtime", "host.conf", "gai.conf", "networks", "shells")) link("../../ubuntu/etc/$f", File(g, "etc/$f"))
        link("../ubuntu/usr/share", File(g, "share")); link("../../ubuntu/usr/lib/locale", File(g, "lib/locale"))
        put(File(g, "etc/ld.so.preload"), "$BASE/g/lib/libdirect.so\n"); put(File(g, "etc/cda.map"), shared.joinToString("") { "${it.first}\t${it.second}\n" })
        put(File(g, "etc/cda.proot"), proot.joinToString("") { "$it\u0000" } + "\u0000" + settings.map { "${it.key}=${it.value}\u0000" }.joinToString(""))
        val own = File(root, "opt/cda-direct"); val mark = File(own, ".app"); val now = c.packageManager.getPackageInfo(c.packageName, 0).lastUpdateTime.toString()
        if (runCatching { mark.readText() }.getOrNull() != now) { own.mkdirs(); File(g, "ok").apply { mkdirs(); listFiles()?.forEach { it.delete() } }; for ((from, to) in listOf("client" to "bash", "server" to "server", "run" to "run")) { val t = File(own, ".$to"); File(lib, "libcda-$from.so").copyTo(t, true); Os.chmod(t.path, 493); Os.rename(t.path, File(own, to).path) }
            for (n in listOf("git", "rg")) link("bash", File(own, n)); mark.writeText(now) }
    }
    fun command(program: String, vararg args: String) = listOf("$BASE/g/lib/$loader", "--argv0", program, "--library-path", "$BASE/g/lib:$usr/local/lib:$libs:$usr/lib", "$BASE/ubuntu$program") + args
    fun settings(program: String) = mapOf("CDA_EXE" to "$BASE/ubuntu$program", "CDA_DIRECT" to "1", "GCONV_PATH" to "$libs/gconv")
    companion object { const val BASE = "/data/data/dev.deskcompat/files" }
}

class Trial(private val dir: File, private val healthy: File) {
    private val used = File(dir, "on"); private val tries = File(dir, "tries")
    var on get() = used.exists(); set(v) { dir.mkdirs(); tries.delete(); if (v) used.writeText("") else used.delete() }
    /** Before each start, while the mark of the last one is still there. Android ending the app early looks like a failure, so one alone is let go. */
    fun begin(): Boolean { if (!on) return false; if (healthy.exists()) tries.delete(); if (tries.length() >= 3) { on = false; return false }; tries.appendText("x"); return true }
    fun failed(code: Int): Boolean { if (code == 0 || healthy.exists()) return false; on = false; return true }
}
