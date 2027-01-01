package dev.deskcompat

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

class Versions(private val dir: File) {
    private fun at(n: String) = File(dir, n)
    private fun link(n: String) = at(n).toPath().let { if (Files.isSymbolicLink(it)) Files.readSymbolicLink(it).toString() else null }
    private fun point(n: String, to: String) { val t = at(".$n").toPath(); Files.deleteIfExists(t); Files.createSymbolicLink(t, File(to).toPath()); Files.move(t, at(n).toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING) }
    private fun drop(vararg n: String) = n.forEach { Files.deleteIfExists(at(it).toPath()) }
    private fun name(v: String) = v.removePrefix("versions/")

    val installed get() = link("current") != null || waiting
    val waiting get() = link("next") != null

    private fun goBack(): String? { val bad = link("current") ?: return null; val old = link("previous")?.takeIf { it != bad } ?: return null
        at("bad-${name(bad)}").writeText(""); point("current", old); drop("trying", "tries"); return name(bad) }

    /** Android can end everything at any moment, so the last run is judged here: proven good, or one more failed try. Returns a version given up on. */
    fun choose(): String? {
        var bad: String? = null
        if (link("trying") != null) { if (at("healthy").exists()) drop("trying", "tries") else { at("tries").appendText("x"); if (at("tries").length() >= 3) bad = goBack() } }
        drop("healthy")
        link("next")?.let { n -> link("current")?.takeIf { it != n }?.let { point("previous", it) }; point("current", n); drop("tries"); point("trying", n); drop("next") }
        if (link("trying") == null) drop("previous")
        return bad
    }
    fun ended(code: Int): String? { if (link("trying") == null) return null; if (at("healthy").exists()) { drop("trying", "tries"); return null }; return if (code != 0) goBack() else null }

    fun current() = link("current") ?: throw IllegalStateException("Claude Desktop is not installed")
    fun unused(): List<File> { val keep = setOf(link("current"), link("previous"), link("next")); return at("versions").listFiles { f -> f.isDirectory && !f.name.startsWith(".") && "versions/${f.name}" !in keep }.orEmpty().toList() }
    fun made(): Map<String, String> { val l = runCatching { at("${current()}/runtime").readLines() }.getOrDefault(emptyList()).filter { '/' in it }.map { it.substringBefore('/') to it.substringAfter('/') }
        return listOfNotNull(l.firstOrNull { it.first == "Electron" }?.let { "CDA_ELECTRON" to it.second }, l.lastOrNull { it.first == "Chrome" }?.let { "CDA_CHROME" to it.second }).toMap() }
}
