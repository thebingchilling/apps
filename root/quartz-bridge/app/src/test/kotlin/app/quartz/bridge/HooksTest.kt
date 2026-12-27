package app.quartz.bridge

import android.location.Location
import android.net.IpPrefix
import android.net.LinkAddress
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.RouteInfo
import android.os.Handler
import android.os.Looper
import android.os.Parcel
import android.provider.Settings
import com.android.networkstack.tethering.Tethering.TetherMainSM
import com.android.networkstack.tethering.TetheringConfiguration
import com.android.networkstack.tethering.UpstreamNetworkState
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Constructor
import java.lang.reflect.Executable
import java.net.Inet4Address
import java.net.InetAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetwork

/** Runs the hooks on the real framework classes of several Android versions. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31, 33, 34, 35], manifest = Config.NONE)
class HooksTest {
    @get:Rule
    val folder = TemporaryFolder()

    private class FakeChain(private val target: Any, private val argument: Any?) : XposedInterface.Chain {
        var gotThis: Any? = null
        var got: Any? = UNSET

        override fun getExecutable(): Executable = error("unused")
        override fun getThisObject() = target
        override fun getArgs() = listOf(argument)
        override fun getArg(index: Int) = argument
        override fun proceed() = proceedWith(target, arrayOf(argument))
        override fun proceed(args: Array<Any?>) = proceedWith(target, args)
        override fun proceedWith(thisObject: Any) = proceedWith(thisObject, arrayOf(argument))
        override fun proceedWith(thisObject: Any, args: Array<Any?>): Any? {
            gotThis = thisObject
            got = args.single()
            return null
        }
    }

    private val logs = mutableListOf<String>()
    private val marker get() = folder.root.resolve("marker")
    private val worker = Handler(Looper.getMainLooper())
    private val machine = TetherMainSM()
    private val cellular = UpstreamNetworkState(LinkProperties(), NetworkCapabilities(), network(1))
    private val hook by lazy {
        HotspotHook(javaClass.classLoader!!, Guard(marker, "boot", null), worker, logs::add)
    }

    private fun network(id: Int): Network = ShadowNetwork.newInstance(id)

    private fun configure() = TetheringConfiguration(0).also { config ->
        hook.hooks.entries.single { it.key is Constructor<*> }.value.intercept(FakeChain(config, null))
    }

    private fun choose(picked: Any?) = FakeChain(machine, picked).also { chain ->
        hook.hooks.entries.single { it.key.name == "setUpstreamNetwork" }.value.intercept(chain)
    }.got as UpstreamNetworkState?

    private fun link(name: String, vararg routes: RouteInfo) = LinkProperties().apply {
        interfaceName = name
        setLinkAddresses(listOf(address("198.18.0.1/30"), address("fdfe::1/126")))
        setDnsServers(listOf("198.18.0.2", "fdfe::2").map(InetAddress::getByName))
        mtu = 9000
        routes.forEach(::addRoute)
    }

    private fun address(text: String) =
        LinkAddress::class.java.getConstructor(String::class.java).newInstance(text)

    private fun route(prefix: String, name: String?, type: Int = 1) = RouteInfo::class.java
        .getConstructor(IpPrefix::class.java, InetAddress::class.java, String::class.java, Int::class.java)
        .newInstance(
            IpPrefix::class.java.getConstructor(String::class.java).newInstance(prefix), null, name, type,
        )

    private fun capabilities(uids: IntRange? = null) = NetworkCapabilities().also { result ->
        val ranges = uids?.let { setOf(android.util.Range(it.first, it.last)) }
        NetworkCapabilities::class.java.getMethod("setUids", Set::class.java).invoke(result, ranges)
    }

    private fun seen(link: LinkProperties, uids: IntRange? = 0..99_999): Vpn? {
        var vpn: Vpn? = null
        VpnWatcher(logs::add) { vpn = it }.apply {
            onLinkPropertiesChanged(network(2), link)
            onCapabilitiesChanged(network(2), capabilities(uids))
        }
        return vpn
    }

    @Test
    fun `finds the longest constructor and turns acceleration off`() {
        assertEquals(2, hook.hooks.keys.single { it is Constructor<*> }.parameterCount)
        assertFalse(configure().isBpfOffloadEnabled)
        assertFalse(HotspotHook.isIn(object : ClassLoader(null) {}))
    }

    @Test
    fun `without a VPN Android's own pick goes through untouched`() {
        configure()
        assertSame(cellular, choose(cellular))
        assertNull(choose(null))
        assertTrue(machine.messages.isEmpty())
        assertFalse(marker.exists())
    }

    @Test
    fun `a full VPN is read, whatever the shape of its routes`() {
        val vpn = seen(link("tun0", route("0.0.0.0/0", "tun0"), route("::/0", "tun0")))!!
        assertEquals("tun0", vpn.interfaceName)
        assertEquals(listOf("198.18.0.2"), vpn.dns.map { it.hostAddress })
        assertTrue(vpn.addresses.single().address is Inet4Address)
        assertEquals(9000, vpn.mtu)
        assertEquals(vpn, seen(link("tun0", route("0.0.0.0/1", "tun0"), route("128.0.0.0/1", "tun0"))))
        assertEquals(emptyList<String>(), logs)
    }

    @Test
    fun `split, IPv6 only and work profile VPNs are ignored`() {
        assertNull(seen(link("tun0", route("10.0.0.0/8", "tun0"))))
        assertNull(seen(link("tun0", route("::/0", "tun0"), route("0.0.0.0/0", null, UNREACHABLE))))
        assertNull(seen(link("tun0", route("0.0.0.0/0", "tun0"), route("8.8.8.0/24", null, THROW))))
        assertNull(seen(link("tun0", route("0.0.0.0/0", "tun0")), uids = 1_000_000..1_099_999))
    }

    @Test
    fun `the state given to Android holds the VPN and only IPv4`() {
        configure()
        val network = network(7)
        hook.follow(Vpn(network, LOOPBACK, listOf(address("198.18.0.1/30")), DNS, 9000))
        val state = choose(cellular)!!
        assertSame(network, state.network)
        assertEquals(LOOPBACK, state.linkProperties.interfaceName)
        assertEquals(DNS, state.linkProperties.dnsServers)
        val route = state.linkProperties.routes.single { it.isDefaultRoute }
        assertEquals(LOOPBACK, route.`interface`)
        assertTrue(route.destination.address is Inet4Address)
        assertTrue(state.networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN))
        assertFalse(state.networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR))
        assertTrue(marker.exists())
    }

    @Test
    fun `turning the VPN on and off moves a running hotspot`() {
        configure()
        assertSame(cellular, choose(cellular))
        val vpn = Vpn(network(7), LOOPBACK, emptyList(), DNS, 0)
        hook.follow(vpn)
        hook.follow(vpn.copy())
        assertEquals(listOf(327683), machine.messages)
        assertEquals(0, machine.hardwareStops)
        assertSame(vpn.network, choose(cellular)!!.network)
        assertEquals(1, machine.hardwareStops)
        assertNull(choose(null))
        hook.follow(null)
        assertEquals(listOf(327683, 327683), machine.messages)
        assertSame(cellular, choose(cellular))
    }

    @Test
    fun `Android's block without VPN setting covers the hotspot too`() {
        configure()
        val context = RuntimeEnvironment.getApplication()
        hook.watch(context)
        Settings.Secure.putInt(context.contentResolver, "always_on_vpn_lockdown", 1)
        assertNull(choose(cellular))
        val vpn = Vpn(network(7), LOOPBACK, emptyList(), DNS, 0)
        hook.follow(vpn)
        assertSame(vpn.network, choose(cellular)!!.network)
        hook.follow(null)
        assertNull(choose(cellular))
        Settings.Secure.putInt(context.contentResolver, "always_on_vpn_lockdown", 0)
        assertSame(cellular, choose(cellular))
    }

    @Test
    fun `trouble blocks the hotspot instead of going beside the VPN`() {
        hook.follow(Vpn(network(7), LOOPBACK, emptyList(), DNS, 0))
        assertNull(choose(cellular))
        assertTrue("acceleration" in logs.single())
        configure()
        hook.follow(Vpn(network(8), "gone0", emptyList(), DNS, 0))
        assertNull(choose(cellular))
        assertTrue("went away" in logs.last())
    }

    @Test
    fun `apps get a mocked location without the mark, Android keeps its own`() {
        val mocked = Location("gps").apply {
            latitude = 48.8584
            longitude = 2.2945
            accuracy = 5f
            time = 7
            elapsedRealtimeNanos = 9
            isMock = true
        }
        val hook = MockMarkHook(Guard(marker, "boot", null))
        val chain = FakeChain(mocked, Parcel.obtain())
        hook.intercept(chain)
        val sent = chain.gotThis as Location
        assertFalse(sent.isMock)
        assertTrue(mocked.isMock)
        assertTrue(marker.exists())
        val parcel = Parcel.obtain()
        sent.writeToParcel(parcel, 0)
        parcel.setDataPosition(0)
        val received = Location.CREATOR.createFromParcel(parcel)
        assertFalse(received.isMock)
        assertEquals(48.8584, received.latitude, 0.0)
        assertEquals(9L, received.elapsedRealtimeNanos)

        val real = Location("gps")
        assertSame(real, FakeChain(real, null).also { hook.intercept(it) }.gotThis)
    }

    private companion object {
        val UNSET = Any()
        const val LOOPBACK = "lo"
        const val UNREACHABLE = 7
        const val THROW = 9
        val DNS: List<InetAddress> = listOf(InetAddress.getByName("198.18.0.2"))
    }
}
