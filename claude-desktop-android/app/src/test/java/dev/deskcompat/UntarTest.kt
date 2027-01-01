package dev.deskcompat

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class UntarTest {
    private val tmp = Files.createTempDirectory("untar").toFile()
    private fun sh(s: String) = assertEquals(0, ProcessBuilder("/usr/bin/env", "bash", "-c", s).directory(tmp).inheritIO().start().waitFor())
    private fun unpack(f: String, links: MutableMap<String, String>): File { val o = File(tmp, "out"); File(tmp, f).inputStream().use { Untar.extract(it, o, { t, at -> links[at.relativeTo(o.canonicalFile).path] = t }, { x, m -> x.setExecutable(m and 64 != 0) }) }; return o }

    @Test fun filesLinksLongNamesAndModes() {
        val long = "d/" + "n".repeat(90) + "/" + "m".repeat(90)
        for (fmt in listOf("gnu", "pax")) { File(tmp, "out").deleteRecursively(); sh("rm -rf s; mkdir -p s/${long.substringBeforeLast('/')}; cd s; head -c 100000 /dev/urandom > big; echo hi > '$long'; echo x > run; chmod 755 run; ln big hard; ln -s big soft; tar --format=$fmt -czf ../a.tgz .")
            val l = HashMap<String, String>(); val o = unpack("a.tgz", l); assertArrayEquals(File(tmp, "s/big").readBytes(), File(o, "big").readBytes()); assertArrayEquals(File(tmp, "s/big").readBytes(), File(o, "hard").readBytes())
            assertEquals("hi\n", File(o, long).readText()); assertEquals(mapOf("soft" to "big"), l); assertTrue(File(o, "run").canExecute()); assertFalse(File(o, "big").canExecute()) } }

    @Test fun refusesToEscape() { sh("mkdir -p e/in; echo bad > e/up; cd e/in; tar -czPf ../../e.tgz ../up"); assertThrows(IllegalArgumentException::class.java) { unpack("e.tgz", HashMap()) }; assertFalse(File(tmp, "up").exists()) }

    @Test fun refusesToWriteThroughALink() { sh("mkdir p; cd p; ln -s /tmp d; tar -cf ../t.tar d; rm d; mkdir d; echo bad > d/f; tar -rf ../t.tar d/f; gzip -c ../t.tar > ../t.tgz"); assertThrows(IllegalArgumentException::class.java) { unpack("t.tgz", HashMap()) } }
}
