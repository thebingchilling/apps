package app.quartz.bridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class BridgeTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `a crash in a risky moment switches off until the next boot`() {
        val marker = File(folder.root, "marker")
        val first = Guard(marker, "boot-1", null)
        assertFalse(first.crashedThisBoot())
        first.arm()
        assertTrue(Guard(marker, "boot-1", null).crashedThisBoot())
        assertFalse(Guard(marker, "boot-2", null).crashedThisBoot())
        first.release()
        assertFalse(marker.exists())
    }

    @Test(expected = IOException::class)
    fun `nothing risky runs when the marker can't be written`() =
        Guard(File(folder.root, "missing/marker"), "boot-1", null).arm()

    @Test
    fun `the status tells inactive, outdated and crashed apart`() {
        assertTrue(describe(emptyMap()).startsWith("Not active"))
        val text = describe(mapOf(Feature.HOTSPOT to State.CRASHED, Feature.MOCK_MARK to null))
        assertTrue("after a crash" in text)
        assertTrue("restart Android" in text)
        assertTrue("not active" in describe(mapOf(Feature.HOTSPOT to State.ON)))
    }
}
