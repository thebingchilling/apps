package app.quartz.bridge

/** Where a piece of Android's code runs. */
enum class Host(val key: String) {
    SYSTEM("system"),
    TETHERING("tethering"),
    PHONE("phone"),
}

enum class Feature(val key: String) {
    HOTSPOT("hotspot"),
    MOCK("mock"),
}

/** A method by its name and the simple names of its parameter types. */
data class Target(val className: String, val method: String, val parameters: List<String>) {
    override fun toString() =
        "${className.substringAfterLast('.')}.$method(${parameters.joinToString()})"
}

/** One part of a feature, there only when Android has every method in [targets]. */
enum class Check(val key: String, val feature: Feature, val host: Host, val targets: List<Target>) {
    UPSTREAM(
        "upstream", Feature.HOTSPOT, Host.TETHERING,
        listOf(
            Target("$TETHERING_CODE.UpstreamNetworkMonitor", "getCurrentPreferredUpstream", emptyList()),
            Target("$TETHERING_CODE.UpstreamNetworkMonitor", "selectPreferredUpstreamType", listOf("Iterable")),
        ),
    ),
    OFFLOAD(
        "offload", Feature.HOTSPOT, Host.TETHERING,
        listOf(
            Target("$TETHERING_CODE.TetheringConfiguration", "isBpfOffloadEnabled", emptyList()),
            Target("$TETHERING_CODE.OffloadController", "start", emptyList()),
        ),
    ),
    LOCATION(
        "location", Feature.MOCK, Host.SYSTEM,
        listOf(
            Target("$LOCATION_CODE.provider.LocationProviderManager", "onReportLocation", listOf("LocationResult")),
        ),
    ),
    SATELLITES(
        "satellites", Feature.MOCK, Host.SYSTEM,
        listOf(
            Target("$LOCATION_CODE.gnss.GnssStatusProvider", "onReportSvStatus", listOf("GnssStatus")),
            Target("$LOCATION_CODE.gnss.GnssNmeaProvider", "onReportNmea", listOf("long")),
        ),
    ),
    WIFI(
        "wifi", Feature.MOCK, Host.SYSTEM,
        listOf(
            Target("com.android.server.wifi.WifiServiceImpl", "getScanResults", listOf("String", "String")),
        ),
    ),
    CELL(
        "cell", Feature.MOCK, Host.PHONE,
        listOf(
            Target("com.android.phone.PhoneInterfaceManager", "getAllCellInfo", listOf("String", "String")),
        ),
    ),
}

/** Looks for the methods without calling them or running any class's initializer. */
fun missingTargets(check: Check, loader: ClassLoader): List<Target> =
    check.targets.filterNot { exists(it, loader) }

internal fun exists(target: Target, loader: ClassLoader): Boolean = try {
    Class.forName(target.className, false, loader).declaredMethods.any { method ->
        method.name == target.method &&
            method.parameterTypes.map { it.simpleName } == target.parameters
    }
} catch (_: ReflectiveOperationException) {
    false
} catch (_: LinkageError) {
    false
}

private const val TETHERING_CODE = "com.android.networkstack.tethering"
private const val LOCATION_CODE = "com.android.server.location"
