package app.quartz.bridge

/** Which network the hotspot gets, in place of the one Android picked. */
sealed interface Route<out N> {
    data object Android : Route<Nothing>

    data object Blocked : Route<Nothing>

    data class Vpn<N>(val network: N) : Route<N>
}

/**
 * The VPN while one is up. A VPN that goes away blocks the hotspot for a moment first, so a
 * reconnect or a server switch doesn't send the hotspot's devices out beside it.
 */
class HotspotRoute<N : Any>(private val now: () -> Long) {
    private var vpn: N? = null
    private var blockedUntil = Long.MIN_VALUE
    private var last: Route<N>? = null

    /** True when the hotspot's network has to be picked again. */
    @Synchronized
    fun update(next: N?): Boolean {
        if (next == vpn) return false
        if (next == null) blockedUntil = now() + HOLD_MILLIS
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
            !androidHasNetwork -> Route.Android
            // Hardware acceleration only lets go of open connections when it is told of no network.
            current != null -> if (last == Route.Android) Route.Blocked else Route.Vpn(current)
            now() < blockedUntil -> Route.Blocked
            else -> Route.Android
        }
        last = next
        return next
    }

    companion object {
        const val HOLD_MILLIS = 10_000L
    }
}
