package app.quartz.bridge

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkAddress
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.RouteInfo
import android.os.Handler
import android.util.Range
import java.net.Inet4Address
import java.net.InetAddress

/** A VPN's network with what the hotspot needs of it. */
data class Vpn(
    val network: Network,
    val interfaceName: String,
    val addresses: List<LinkAddress>,
    val dns: List<InetAddress>,
    val mtu: Int,
)

/** Follows the main user's VPN that carries all IPv4 traffic, whichever app runs it. */
class VpnWatcher(
    private val log: (String) -> Unit,
    private val onChange: (Vpn?) -> Unit,
) : ConnectivityManager.NetworkCallback() {
    private val capabilities = HashMap<Network, NetworkCapabilities>()
    private val links = LinkedHashMap<Network, LinkProperties>()

    // The tethering process this runs in holds the permission, not the module's own app.
    @SuppressLint("MissingPermission")
    fun start(context: Context, worker: Handler) {
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_VPN)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_TRUSTED)
            .build()
        context.getSystemService(ConnectivityManager::class.java)
            .registerNetworkCallback(request, this, worker)
    }

    override fun onCapabilitiesChanged(network: Network, next: NetworkCapabilities) {
        capabilities[network] = next
        report()
    }

    override fun onLinkPropertiesChanged(network: Network, next: LinkProperties) {
        links[network] = next
        report()
    }

    override fun onLost(network: Network) {
        capabilities.remove(network)
        links.remove(network)
        report()
    }

    private fun report() = try {
        onChange(links.keys.toList().asReversed().firstNotNullOfOrNull(::describe))
    } catch (error: Throwable) {
        log("can't read the VPN, $error")
    }

    private fun describe(network: Network): Vpn? {
        val link = links[network] ?: return null
        val name = link.interfaceName ?: return null
        val uids = uidsOf(capabilities[network] ?: return null)
        if (!belongsToMainUser(uids) || !carriesIpv4(link)) return null
        return Vpn(
            network,
            name,
            link.linkAddresses.filter { it.address is Inet4Address },
            link.dnsServers.filterIsInstance<Inet4Address>(),
            link.mtu,
        )
    }

    // Some VPNs list many routes instead of one default. Android itself adds routes that lead nowhere
    // for what a VPN leaves out, such as all of IPv4 for one that is IPv6 only.
    private fun carriesIpv4(link: LinkProperties) = SAMPLES.all { address ->
        val best = link.routes.filter { it.matches(address) }
            .maxByOrNull { it.destination.prefixLength }
        best != null && typeOf(best) == UNICAST
    }

    // Public from Android 13 on, and there but not public in 12.
    private fun typeOf(route: RouteInfo) =
        RouteInfo::class.java.getMethod("getType").invoke(route) as Int

    @Suppress("UNCHECKED_CAST")
    private fun uidsOf(capability: NetworkCapabilities) = try {
        NetworkCapabilities::class.java.getMethod("getUids").invoke(capability) as Set<Range<Int>>?
    } catch (_: ReflectiveOperationException) {
        null
    }

    private companion object {
        const val UNICAST = 1
        val SAMPLES = listOf("1.1.1.1", "8.8.8.8", "94.140.14.14", "151.101.1.1", "208.67.222.222")
            .map(InetAddress::getByName)
    }
}

/** A work profile's VPN covers only that profile's apps. Null means every app. */
internal fun belongsToMainUser(uids: Set<Range<Int>>?) =
    uids == null || uids.any { it.lower < UIDS_PER_USER }

private const val UIDS_PER_USER = 100_000
