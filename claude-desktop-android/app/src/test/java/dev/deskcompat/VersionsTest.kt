package dev.deskcompat

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class VersionsTest {
    private val dir = Files.createTempDirectory("claude").toFile(); private val v = Versions(dir)
    private fun fetch(n: String) { File(dir, "versions/$n").mkdirs(); File(dir, "versions/$n/runtime").writeText("Chrome/4.5.6.7\nElectron/1.2.3\nElectron/9.9.9\n"); Files.deleteIfExists(File(dir, "next").toPath()); Files.createSymbolicLink(File(dir, "next").toPath(), File("versions/$n").toPath()) }
    private fun works() = File(dir, "healthy").writeText("")
    private val now get() = v.current().removePrefix("versions/")

    @Test fun lifeOfVersions() {
        assertFalse(v.installed); fetch("1"); assertTrue(v.installed && v.waiting); assertNull(v.choose()); assertEquals("1", now); assertFalse(v.waiting)
        assertEquals(mapOf("CDA_ELECTRON" to "1.2.3", "CDA_CHROME" to "4.5.6.7"), v.made()); works(); assertNull(v.ended(0))
        fetch("2"); v.choose(); works(); assertNull(v.choose()); assertEquals("killed after success", "2", now)
        fetch("3"); v.choose(); assertEquals("a failed version goes back", "3", v.ended(1)); assertEquals("2", now); assertTrue(File(dir, "bad-3").exists())
        fetch("4"); v.choose(); assertNull(v.choose()); assertNull(v.choose()); assertEquals("4", now); assertEquals("three silent deaths go back", "4", v.choose()); assertEquals("2", now)
        fetch("5"); v.choose(); assertEquals("the old one stays while the new one is on trial", setOf("1", "3", "4"), v.unused().map { it.name }.toSet())
        works(); v.choose(); assertEquals(setOf("1", "2", "3", "4"), v.unused().map { it.name }.toSet()); assertEquals("5", now); assertNull("nothing to go back to", v.ended(1)); assertEquals("5", now)
    }
}
