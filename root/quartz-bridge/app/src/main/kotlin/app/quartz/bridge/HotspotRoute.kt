package app.quartz.bridge

/** Which network the hotspot gets, in place of the one Android picked. */
sealed interface Route<out N> {
    data object Android : Route<Nothing>

    data object Blocked : Route<Nothing>

    data class Vpn<N>(val network: N) : Route<N>
}

/** Follows the VPN the way the phone does: through it while one is up, as usual otherwise. */
class HotspotRoute<N : Any> {
    private var vpn: N? = null
    private var last: Route<N>? = null

    /** True when the hotspot's network has to be picked again. */
    @Synchronized
    fun update(next: N?): Boolean {
        if (next == vpn) return false
        vpn = next
        return true
    }

    /** True while the last pick only made way for the VPN, which the next one gives. */
    @Synchronized
    fun vpnIsNext() = last == Route.Blocked && vpn != null

    /** [androidHasNetwork] is false without internet, or when the carrier doesn't allow a hotspot. */
    @Synchronized
    fun pick(androidHasNetwork: Boolean): Route<N> {
        val current = vpn
        val next = when {
            !androidHasNetwork || current == null -> Route.Android
            // Hardware acceleration only lets go of open connections when it is told of no network.
            last == Route.Android -> Route.Blocked
            else -> Route.Vpn(current)
        }
        last = next
        return next
    }
}
