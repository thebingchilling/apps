package app.quartz.bridge

import android.content.Context
import android.net.IpPrefix
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.RouteInfo
import android.os.Handler
import android.provider.Settings
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Executable
import java.net.InetAddress
import java.net.NetworkInterface

/**
 * Hands Android's tethering the VPN in place of the network it picked. Routing, address translation
 * and DNS after that are Android's own code, the same as for any other network.
 */
class HotspotHook(
    loader: ClassLoader,
    private val guard: Guard,
    private val worker: Handler,
    private val log: (String) -> Unit,
) {
    private val machineType = Class.forName("$TETHERING.Tethering\$TetherMainSM", false, loader)
    private val stateType = Class.forName("$TETHERING.UpstreamNetworkState", false, loader)
    private val configType = Class.forName("$TETHERING.TetheringConfiguration", false, loader)
    private val newState = stateType.getConstructor(
        LinkProperties::class.java, NetworkCapabilities::class.java, Network::class.java,
    ).apply { isAccessible = true }
    private val newRoute = RouteInfo::class.java.getConstructor(
        IpPrefix::class.java, InetAddress::class.java, String::class.java, Int::class.java,
    )
    private val newPrefix =
        IpPrefix::class.java.getConstructor(InetAddress::class.java, Int::class.java)
    private val sendMessage = machineType.getMethod("sendMessage", Int::class.java)
        .apply { isAccessible = true }
    private val pickAgain = machineType.getDeclaredField("CMD_UPSTREAM_CHANGED")
        .apply { isAccessible = true }.getInt(null)
    private val accelerated = configType.getDeclaredField("mEnableBpfOffload")
        .apply { isAccessible = true }

    private val hardware = machineType.getDeclaredField("mOffload").apply { isAccessible = true }
    private val stopHardware = hardware.type.getMethod("stop").apply { isAccessible = true }

    private var logged: Vpn? = null

    @Volatile
    private var vpn: Vpn? = null

    @Volatile
    private var context: Context? = null

    @Volatile
    private var accelerationOff = false

    @Volatile
    private var machine: Any? = null

    val hooks: Map<Executable, XposedInterface.Hooker> = mapOf(
        configType.constructors.maxBy { it.parameterCount } to
            XposedInterface.Hooker(::withoutAcceleration),
        machineType.getDeclaredMethod("setUpstreamNetwork", stateType) to
            XposedInterface.Hooker(::withVpn),
    )

    fun watch(context: Context) {
        this.context = context
        VpnWatcher(log, ::follow).start(context, worker)
    }

    internal fun follow(next: Vpn?) {
        if (next == vpn) return
        vpn = next
        quietly { machine?.let { sendMessage.invoke(it, pickAgain) } }
    }

    // Accelerated connections skip routing, so those already open would go on beside a new VPN.
    private fun withoutAcceleration(chain: XposedInterface.Chain): Any? {
        val result = chain.proceed()
        accelerationOff = try {
            accelerated.setBoolean(chain.thisObject, false)
            !accelerated.getBoolean(chain.thisObject)
        } catch (_: Throwable) {
            false
        }
        return result
    }

    private fun withVpn(chain: XposedInterface.Chain): Any? {
        machine = chain.thisObject
        val current = vpn
        // Android picks nothing without internet, or when the carrier doesn't allow a hotspot.
        if (chain.getArg(0) == null || (current == null && !onlyVpnAllowed())) return chain.proceed()
        // Android's own pick would go beside the VPN here, so any trouble blocks instead.
        val replacement = try {
            current?.let {
                stopHardware.invoke(hardware.get(chain.thisObject))
                stateOf(it)
            }
        } catch (error: Throwable) {
            log("hotspot blocked, $error")
            null
        }
        return chain.proceed(arrayOf(replacement))
    }

    /** Android's "Block connections without VPN", which by itself covers only the phone's apps. */
    private fun onlyVpnAllowed() = try {
        Settings.Secure.getInt(context?.contentResolver, "always_on_vpn_lockdown", 0) == 1
    } catch (_: Throwable) {
        false
    }

    private fun stateOf(vpn: Vpn): Any {
        check(accelerationOff) { "acceleration is still on" }
        // Android turns the whole hotspot off when told to use an interface that is gone.
        checkNotNull(NetworkInterface.getByName(vpn.interfaceName)) { "the VPN just went away" }
        guard.arm()
        val everything = newPrefix.newInstance(InetAddress.getByAddress(ByteArray(4)), 0)
        val link = LinkProperties().apply {
            interfaceName = vpn.interfaceName
            setLinkAddresses(vpn.addresses)
            setDnsServers(vpn.dns)
            mtu = vpn.mtu
            addRoute(newRoute.newInstance(everything, null, vpn.interfaceName, UNICAST))
        }
        // Named as a VPN and nothing else, which also keeps the hotspot to IPv4.
        val capabilities = NetworkCapabilities::class.java.getConstructor().newInstance()
        NetworkCapabilities::class.java.getMethod("addTransportType", Int::class.java)
            .invoke(capabilities, NetworkCapabilities.TRANSPORT_VPN)
        if (vpn != logged) log("hotspot now uses ${vpn.interfaceName}")
        logged = vpn
        return newState.newInstance(link, capabilities, vpn.network)
    }

    companion object {
        private const val TETHERING = "com.android.networkstack.tethering"
        private const val UNICAST = 1

        fun isIn(loader: ClassLoader) = try {
            Class.forName("$TETHERING.Tethering", false, loader)
            true
        } catch (_: ClassNotFoundException) {
            false
        }
    }
}
