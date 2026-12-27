package app.quartz.bridge

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkAddress
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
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
class VpnWatcher(private val onChange: (Vpn?) -> Unit) : ConnectivityManager.NetworkCallback() {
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

    private fun report() = quietly {
        onChange(links.keys.toList().asReversed().firstNotNullOfOrNull(::describe))
    }

    private fun describe(network: Network): Vpn? {
        val link = links[network] ?: return null
        val name = link.interfaceName ?: return null
        val uids = uidsOf(capabilities[network] ?: return null)
        if (!belongsToMainUser(uids) || !carriesEverything(link)) return null
        return Vpn(
            network,
            name,
            link.linkAddresses.filter { it.address is Inet4Address },
            link.dnsServers.filterIsInstance<Inet4Address>(),
            link.mtu,
        )
    }

    // Some VPNs list many routes instead of one default, leaving out private addresses.
    private fun carriesEverything(link: LinkProperties) = SAMPLES.all { address ->
        link.routes.any { it.matches(address) }
    }

    @Suppress("UNCHECKED_CAST")
    private fun uidsOf(capability: NetworkCapabilities) =
        NetworkCapabilities::class.java.getMethod("getUids").invoke(capability) as Set<Range<Int>>?

    private companion object {
        val SAMPLES = listOf("1.1.1.1", "8.8.8.8", "94.140.14.14", "151.101.1.1", "208.67.222.222")
            .map(InetAddress::getByName)
    }
}

/** A work profile's VPN covers only that profile's apps. Null means every app. */
internal fun belongsToMainUser(uids: Set<Range<Int>>?) =
    uids == null || uids.any { it.lower < UIDS_PER_USER }

private const val UIDS_PER_USER = 100_000
