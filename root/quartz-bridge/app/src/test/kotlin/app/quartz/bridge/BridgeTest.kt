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

    private var time = 0L
    private val route = HotspotRoute<String> { time }

    @Test
    fun `without a VPN the hotspot is left to Android`() =
        assertEquals(Route.Android, route.pick(androidHasNetwork = true))

    @Test
    fun `a hotspot started under a VPN uses it at once, and a new VPN replaces it`() {
        assertTrue(route.update("tun0"))
        assertFalse(route.update("tun0"))
        assertEquals(Route.Vpn("tun0"), route.pick(true))
        assertTrue(route.update("tun1"))
        assertEquals(Route.Vpn("tun1"), route.pick(true))
    }

    @Test
    fun `a VPN over a running hotspot first cuts what is open`() {
        route.pick(true)
        assertFalse(route.vpnIsNext())
        route.update("tun0")
        assertEquals(Route.Blocked, route.pick(true))
        assertTrue(route.vpnIsNext())
        assertEquals(Route.Vpn("tun0"), route.pick(true))
        assertFalse(route.vpnIsNext())
    }

    @Test
    fun `a lost VPN blocks the hotspot first, then gives it back`() {
        route.update("tun0")
        route.pick(true)
        route.update(null)
        assertEquals(Route.Blocked, route.pick(true))
        assertFalse(route.vpnIsNext())
        time = HotspotRoute.HOLD_MILLIS - 1
        assertEquals(Route.Blocked, route.pick(true))
        time = HotspotRoute.HOLD_MILLIS
        assertEquals(Route.Android, route.pick(true))
    }

    @Test
    fun `a VPN back in time ends the block`() {
        route.update("tun0")
        route.update(null)
        assertEquals(Route.Blocked, route.pick(true))
        route.update("tun0")
        assertEquals(Route.Vpn("tun0"), route.pick(true))
    }

    @Test
    fun `a VPN never opens a hotspot Android gives no network`() {
        route.update("tun0")
        assertEquals(Route.Android, route.pick(androidHasNetwork = false))
    }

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
