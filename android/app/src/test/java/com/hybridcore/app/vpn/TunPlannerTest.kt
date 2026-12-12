package com.hybridcore.app.vpn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TunPlannerTest {
    private val v4Address = TunPrefix("172.19.0.1", 30)
    private val v6Address = TunPrefix("fdfe:dcba:9876::1", 126)

    @Test
    fun interfaceAddressesNeverBecomeRoutes() {
        val plan = TunPlanner.plan(
            inet4Addresses = listOf(v4Address),
            inet6Addresses = listOf(v6Address),
            inet4RouteAddresses = emptyList(),
            inet6RouteAddresses = emptyList(),
            inet4RouteRanges = emptyList(),
            inet6RouteRanges = emptyList(),
            inet4ExcludedRoutes = emptyList(),
            inet6ExcludedRoutes = emptyList(),
            useRouteRanges = false,
        )
        assertEquals(listOf(v4Address, v6Address), plan.addresses)
        assertEquals(
            listOf(TunPrefix("0.0.0.0", 0), TunPrefix("::", 0)),
            plan.routes,
        )
    }

    @Test
    fun explicitRoutesAreUsedWhenPresent() {
        val route = TunPrefix("10.0.0.0", 8)
        val plan = TunPlanner.plan(
            inet4Addresses = listOf(v4Address),
            inet6Addresses = emptyList(),
            inet4RouteAddresses = listOf(route),
            inet6RouteAddresses = emptyList(),
            inet4RouteRanges = emptyList(),
            inet6RouteRanges = emptyList(),
            inet4ExcludedRoutes = emptyList(),
            inet6ExcludedRoutes = emptyList(),
            useRouteRanges = false,
        )
        assertEquals(listOf(route), plan.routes)
    }

    @Test
    fun routeRangesAreUsedOnOldAndroid() {
        val range = TunPrefix("0.0.0.0", 0)
        val plan = TunPlanner.plan(
            inet4Addresses = listOf(v4Address),
            inet6Addresses = emptyList(),
            inet4RouteAddresses = listOf(TunPrefix("10.0.0.0", 8)),
            inet6RouteAddresses = emptyList(),
            inet4RouteRanges = listOf(range),
            inet6RouteRanges = emptyList(),
            inet4ExcludedRoutes = listOf(TunPrefix("192.168.0.0", 16)),
            inet6ExcludedRoutes = emptyList(),
            useRouteRanges = true,
        )
        assertEquals(listOf(range), plan.routes)
        assertTrue(plan.excludedRoutes.isEmpty())
    }

    @Test
    fun excludedRoutesAreKeptOnNewAndroid() {
        val excluded = TunPrefix("192.168.0.0", 16)
        val plan = TunPlanner.plan(
            inet4Addresses = listOf(v4Address),
            inet6Addresses = emptyList(),
            inet4RouteAddresses = emptyList(),
            inet6RouteAddresses = emptyList(),
            inet4RouteRanges = emptyList(),
            inet6RouteRanges = emptyList(),
            inet4ExcludedRoutes = listOf(excluded),
            inet6ExcludedRoutes = emptyList(),
            useRouteRanges = false,
        )
        assertEquals(listOf(excluded), plan.excludedRoutes)
    }

    @Test
    fun noAddressesMeansNoDefaultRoute() {
        val plan = TunPlanner.plan(
            inet4Addresses = emptyList(),
            inet6Addresses = emptyList(),
            inet4RouteAddresses = emptyList(),
            inet6RouteAddresses = emptyList(),
            inet4RouteRanges = emptyList(),
            inet6RouteRanges = emptyList(),
            inet4ExcludedRoutes = emptyList(),
            inet6ExcludedRoutes = emptyList(),
            useRouteRanges = false,
        )
        assertTrue(plan.addresses.isEmpty())
        assertTrue(plan.routes.isEmpty())
    }
}
