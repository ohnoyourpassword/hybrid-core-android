package com.hybridcore.app.vpn

import android.net.ConnectivityManager
import android.net.IpPrefix
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.VpnService
import android.os.Build
import android.os.Process
import android.util.Log
import io.nekohasekai.libbox.AutoRedirectHandler
import io.nekohasekai.libbox.AutoRedirectSession
import io.nekohasekai.libbox.BridgeOptions
import io.nekohasekai.libbox.BridgeSession
import io.nekohasekai.libbox.ConnectionOwner
import io.nekohasekai.libbox.InterfaceUpdateListener
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.libbox.LocalDNSTransport
import io.nekohasekai.libbox.NeighborUpdateListener
import io.nekohasekai.libbox.NetworkInterfaceIterator
import io.nekohasekai.libbox.Notification as LibboxNotification
import io.nekohasekai.libbox.PlatformInterface
import io.nekohasekai.libbox.PlatformUser
import io.nekohasekai.libbox.RoutePrefixIterator
import io.nekohasekai.libbox.ShellSession
import io.nekohasekai.libbox.StringIterator
import io.nekohasekai.libbox.SystemProxyStatus
import io.nekohasekai.libbox.TunOptions
import io.nekohasekai.libbox.WIFIState
import java.net.Inet6Address
import java.net.NetworkInterface as JavaNetworkInterface
import java.util.concurrent.ConcurrentHashMap

/** Android-specific bridge between libbox and the single VpnService-owned TUN interface. */
class AndroidPlatformInterface(
    private val vpnService: HybridVpnService,
) : PlatformInterface {
    private val connectivity = requireNotNull(
        vpnService.getSystemService(ConnectivityManager::class.java),
    ) { "ConnectivityManager is unavailable" }
    private val interfaceCallbacks = ConcurrentHashMap<InterfaceUpdateListener, ConnectivityManager.NetworkCallback>()

    fun dispose() {
        interfaceCallbacks.keys.toList().forEach(::closeDefaultInterfaceMonitor)
    }

    override fun autoDetectInterfaceControl(fd: Int) {
        check(vpnService.protect(fd)) { "VpnService.protect($fd) failed; outbound socket may loop into the VPN" }
    }

    override fun cancelNotification(identifier: String, typeID: Int) = Unit

    override fun checkPlatformShell() {
        throw UnsupportedOperationException("Platform shell integration is not enabled")
    }

    override fun clearDNSCache() = Unit

    override fun closeDefaultInterfaceMonitor(listener: InterfaceUpdateListener?) {
        if (listener == null) return
        val callback = interfaceCallbacks.remove(listener) ?: return
        runCatching { connectivity.unregisterNetworkCallback(callback) }
    }

    override fun closeNeighborMonitor(listener: NeighborUpdateListener?) = Unit

    override fun createAutoRedirect(options: ByteArray?, handler: AutoRedirectHandler?): AutoRedirectSession {
        throw UnsupportedOperationException("Root auto-redirect is not enabled; use the Android VPN TUN")
    }

    override fun createBridge(options: BridgeOptions?): BridgeSession {
        throw UnsupportedOperationException("Root bridge mode is not enabled")
    }

    override fun findConnectionOwner(
        ipProtocol: Int,
        sourceAddress: String,
        sourcePort: Int,
        destinationAddress: String,
        destinationPort: Int,
    ): ConnectionOwner {
        return Libbox.findConnectionOwner(
            ipProtocol,
            sourceAddress,
            sourcePort,
            destinationAddress,
            destinationPort,
        )
    }

    override fun getInterfaces(): NetworkInterfaceIterator {
        val result = mutableListOf<io.nekohasekai.libbox.NetworkInterface>()
        val networks = runCatching { connectivity.allNetworks.toList() }.getOrDefault(emptyList())
        val javaInterfaces = runCatching { JavaNetworkInterface.getNetworkInterfaces().toList() }.getOrDefault(emptyList())

        for (network in networks) {
            val link = connectivity.getLinkProperties(network) ?: continue
            val caps = connectivity.getNetworkCapabilities(network) ?: continue
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
            val name = link.interfaceName ?: continue
            val javaInterface = javaInterfaces.firstOrNull { it.name == name } ?: continue
            val item = io.nekohasekai.libbox.NetworkInterface().apply {
                this.name = name
                index = javaInterface.index
                mtu = runCatching { javaInterface.mtu }.getOrDefault(1500)
                type = when {
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> Libbox.InterfaceTypeWIFI
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> Libbox.InterfaceTypeCellular
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> Libbox.InterfaceTypeEthernet
                    else -> Libbox.InterfaceTypeOther
                }
                metered = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
                addresses = StringArray(javaInterface.interfaceAddresses.mapNotNull { address ->
                    val ip = address.address ?: return@mapNotNull null
                    val host = if (ip is Inet6Address) ip.hostAddress.substringBefore('%') else ip.hostAddress
                    "$host/${address.networkPrefixLength}"
                })
                dnsServer = StringArray(link.dnsServers.mapNotNull { it.hostAddress })
                dnsSearchDomain = StringArray(
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        link.domains.orEmpty().split(' ').filter { it.isNotBlank() }
                    } else {
                        emptyList()
                    },
                )
                gateway = StringArray(link.routes.filter { it.destination.prefixLength == 0 }
                    .mapNotNull { it.gateway?.hostAddress })
            }
            result += item
        }
        return NetworkInterfaceArray(result.iterator())
    }

    override fun includeAllNetworks(): Boolean = false

    override fun localDNSTransport(): LocalDNSTransport? = null

    override fun lookupSFTPServer(): String {
        throw UnsupportedOperationException("SFTP integration is not available")
    }

    override fun lookupUser(username: String?): PlatformUser {
        val user = PlatformUser()
        user.username = username?.takeIf { it.isNotBlank() } ?: vpnService.packageName
        user.uid = Process.myUid()
        user.gid = Process.myUid()
        user.homeDir = vpnService.filesDir.absolutePath
        user.shell = "/system/bin/sh"
        return user
    }

    override fun openShellSession(
        user: PlatformUser?,
        command: String?,
        environ: StringIterator?,
        term: String?,
        rows: Int,
        cols: Int,
    ): ShellSession {
        throw UnsupportedOperationException("Platform shell integration is not available")
    }

    override fun openTun(options: TunOptions): Int {
        check(VpnService.prepare(vpnService) == null) { "VPN permission has not been granted" }
        val builder = vpnService.Builder()
            .setSession("Hybrid Core")
            .setMtu(options.mtu.coerceIn(1280, 9000))

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) builder.setMetered(false)

        val plan = TunPlanner.plan(
            inet4Addresses = options.inet4Address.toPrefixes(),
            inet6Addresses = options.inet6Address.toPrefixes(),
            inet4RouteAddresses = options.inet4RouteAddress.toPrefixes(),
            inet6RouteAddresses = options.inet6RouteAddress.toPrefixes(),
            inet4RouteRanges = options.inet4RouteRange.toPrefixes(),
            inet6RouteRanges = options.inet6RouteRange.toPrefixes(),
            inet4ExcludedRoutes = options.inet4RouteExcludeAddress.toPrefixes(),
            inet6ExcludedRoutes = options.inet6RouteExcludeAddress.toPrefixes(),
            useRouteRanges = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU,
        )

        // TUN interface addresses must use addAddress(); addRoute() only fills
        // the routing table and leaves the interface without an IP address.
        for (address in plan.addresses) {
            builder.addAddress(address.address, address.prefix)
        }

        if (options.autoRoute) {
            if (options.dnsMode.value != Libbox.DNSModeDisabled) {
                val dns = options.dnsServerAddress
                while (dns.hasNext()) builder.addDnsServer(dns.next())
            }

            for (route in plan.routes) {
                builder.addRoute(route.address, route.prefix)
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                for (route in plan.excludedRoutes) {
                    builder.excludeRoute(
                        IpPrefix(java.net.InetAddress.getByName(route.address), route.prefix),
                    )
                }
            }
        }

        val includePackages = options.includePackage
        while (includePackages.hasNext()) {
            val packageName = includePackages.next()
            runCatching { builder.addAllowedApplication(packageName) }
                .onFailure { error ->
                    Log.w(TAG, "Ignoring unavailable allowed package $packageName: ${VpnLog.describe(error)}")
                }
        }
        val excludePackages = options.excludePackage
        while (excludePackages.hasNext()) {
            val packageName = excludePackages.next()
            runCatching { builder.addDisallowedApplication(packageName) }
                .onFailure { error ->
                    Log.w(TAG, "Ignoring unavailable excluded package $packageName: ${VpnLog.describe(error)}")
                }
        }

        if (options.isHTTPProxyEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val bypass = mutableListOf<String>()
            val iterator = options.httpProxyBypassDomain
            while (iterator.hasNext()) bypass += iterator.next()
            builder.setHttpProxy(android.net.ProxyInfo.buildDirectProxy(
                options.httpProxyServer,
                options.httpProxyServerPort,
                bypass,
            ))
        }

        val pfd = builder.establish() ?: error("Android refused to establish the VPN TUN interface")
        vpnService.setTunDescriptor(pfd)
        return pfd.fd
    }

    override fun readSystemSSHHostKey(): String {
        throw UnsupportedOperationException("SSH host keys are not used by Hybrid Core")
    }

    override fun readWIFIState(): WIFIState? = null

    override fun registerMyInterface(name: String?) = Unit

    override fun sendNotification(notification: LibboxNotification) {
        Log.i(
            TAG,
            "libbox notification: ${VpnLog.sanitize(notification.title)}: ${VpnLog.sanitize(notification.body)}",
        )
    }

    override fun startDefaultInterfaceMonitor(listener: InterfaceUpdateListener?) {
        if (listener == null || interfaceCallbacks.containsKey(listener)) return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = publishDefaultInterface(listener, network)
            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) =
                publishDefaultInterface(listener, network)
            override fun onLost(network: Network) {
                listener.updateDefaultInterface("", -1, false, false)
            }
        }
        interfaceCallbacks[listener] = callback
        runCatching {
            connectivity.registerDefaultNetworkCallback(callback)
            connectivity.activeNetwork?.let { publishDefaultInterface(listener, it) }
        }.onFailure {
            interfaceCallbacks.remove(listener)
            Log.w(TAG, "Unable to monitor default network: ${VpnLog.describe(it)}")
        }
    }

    override fun startNeighborMonitor(listener: NeighborUpdateListener?) = Unit

    override fun tailscaleHostname(): String = "${Build.MANUFACTURER} ${Build.MODEL}"

    override fun underNetworkExtension(): Boolean = false

    override fun usePlatformAutoDetectInterfaceControl(): Boolean = true

    override fun usePlatformAutoRedirect(): Boolean = false

    override fun usePlatformBridge(): Boolean = false

    override fun usePlatformShell(): Boolean = false

    private fun publishDefaultInterface(listener: InterfaceUpdateListener, network: Network) {
        val name = connectivity.getLinkProperties(network)?.interfaceName.orEmpty()
        val index = runCatching { JavaNetworkInterface.getByName(name)?.index ?: -1 }.getOrDefault(-1)
        listener.updateDefaultInterface(name, index, false, false)
    }

    private fun RoutePrefixIterator.toPrefixes(): List<TunPrefix> {
        val result = ArrayList<TunPrefix>()
        while (hasNext()) {
            val prefix = next()
            result += TunPrefix(prefix.address(), prefix.prefix())
        }
        return result
    }

    private class StringArray(values: List<String>) : StringIterator {
        private val items = values.iterator()
        private val size = values.size
        override fun len(): Int = size
        override fun hasNext(): Boolean = items.hasNext()
        override fun next(): String = items.next()
    }

    private class NetworkInterfaceArray(
        private val items: Iterator<io.nekohasekai.libbox.NetworkInterface>,
    ) : NetworkInterfaceIterator {
        override fun hasNext(): Boolean = items.hasNext()
        override fun next(): io.nekohasekai.libbox.NetworkInterface = items.next()
    }

    companion object {
        private const val TAG = "HybridCore/Platform"
    }
}
