package dev.deskcompat

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class TrialTest {
    private val dir = Files.createTempDirectory("direct").toFile(); private val healthy = File(dir, "healthy"); private val t = Trial(File(dir, "d"), healthy)
    @Test fun offUntilAskedFor() { assertFalse(t.on); assertFalse(t.begin()) }
    @Test fun aCrashGoesBack() { t.on = true; assertTrue(t.begin()); assertTrue(t.failed(139)); assertFalse(t.on); assertFalse(t.begin()) }
    @Test fun aLaterCrashDoesNot() { t.on = true; t.begin(); healthy.writeText(""); assertFalse(t.failed(1)); assertTrue(t.on) }
    @Test fun threeSilentDeathsGoBack() { t.on = true; repeat(3) { assertTrue(t.begin()) }; assertFalse(t.begin()); assertFalse(t.on); t.on = true; assertTrue("a new chance when asked", t.begin()) }
    @Test fun oneGoodStartClearsTheCount() { t.on = true; t.begin(); t.begin(); healthy.writeText(""); assertTrue(t.begin()); healthy.delete(); assertTrue(t.begin()); assertTrue(t.begin()); assertFalse(t.begin()) }
}
