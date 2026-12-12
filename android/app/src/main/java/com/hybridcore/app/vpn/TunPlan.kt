package com.hybridcore.app.vpn

/** A single IPv4/IPv6 prefix passed to [android.net.VpnService.Builder]. */
internal data class TunPrefix(val address: String, val prefix: Int)

/**
 * The exact set of addresses, routes and excluded routes that must be applied
 * to the Android TUN builder.
 *
 * Keeping this decision pure makes the critical difference between
 * `addAddress` (interface addresses) and `addRoute` (routing table) testable
 * without an Android device.
 */
internal data class TunPlan(
    val addresses: List<TunPrefix>,
    val routes: List<TunPrefix>,
    val excludedRoutes: List<TunPrefix>,
)

internal object TunPlanner {
    /**
     * @param useRouteRanges Android < 13 has no `excludeRoute`; it uses the
     *   route ranges produced by libbox instead of explicit route addresses.
     */
    fun plan(
        inet4Addresses: List<TunPrefix>,
        inet6Addresses: List<TunPrefix>,
        inet4RouteAddresses: List<TunPrefix>,
        inet6RouteAddresses: List<TunPrefix>,
        inet4RouteRanges: List<TunPrefix>,
        inet6RouteRanges: List<TunPrefix>,
        inet4ExcludedRoutes: List<TunPrefix>,
        inet6ExcludedRoutes: List<TunPrefix>,
        useRouteRanges: Boolean,
    ): TunPlan {
        val routes = if (useRouteRanges) {
            inet4RouteRanges + inet6RouteRanges
        } else {
            val v4 = inet4RouteAddresses.ifEmpty {
                if (inet4Addresses.isEmpty()) emptyList() else listOf(TunPrefix("0.0.0.0", 0))
            }
            val v6 = inet6RouteAddresses.ifEmpty {
                if (inet6Addresses.isEmpty()) emptyList() else listOf(TunPrefix("::", 0))
            }
            v4 + v6
        }
        val excluded = if (useRouteRanges) {
            emptyList()
        } else {
            inet4ExcludedRoutes + inet6ExcludedRoutes
        }
        return TunPlan(
            addresses = inet4Addresses + inet6Addresses,
            routes = routes,
            excludedRoutes = excluded,
        )
    }
}
