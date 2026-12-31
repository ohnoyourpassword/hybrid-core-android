package com.hybridcore.app.data

import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException

sealed class ProbeResult {
    data class Reachable(val millis: Long, val address: String) : ProbeResult()
    data class Unreachable(val reason: String) : ProbeResult()
}

/** TCP reachability probe that only connects to validated public IP addresses. */
object EndpointProbe {
    fun probe(
        host: String,
        port: Int,
        timeoutMillis: Int = 3000,
        addressesProvider: (String) -> List<InetAddress> = { InetAddress.getAllByName(it).toList() },
    ): ProbeResult {
        if (port !in 1..65535) return ProbeResult.Unreachable("Invalid server port")
        val addresses = try {
            addressesProvider(host)
        } catch (_: Exception) {
            return ProbeResult.Unreachable("Unable to resolve server address")
        }
        if (addresses.isEmpty()) return ProbeResult.Unreachable("Server address is empty")
        if (addresses.any { !PublicAddress.isPublic(it) }) {
            return ProbeResult.Unreachable("Private or local server addresses are not allowed")
        }
        val timeout = timeoutMillis.coerceIn(250, 15000)
        val started = System.nanoTime()
        var failure = "Connection failed"
        for (address in addresses.take(4)) {
            val safeAddress = address.hostAddress?.substringBefore('%') ?: continue
            try {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(address, port), timeout)
                }
                val elapsed = ((System.nanoTime() - started) / 1_000_000L).coerceAtLeast(0L)
                return ProbeResult.Reachable(elapsed, safeAddress)
            } catch (_: SocketTimeoutException) {
                failure = "Connection timed out"
            } catch (_: IOException) {
                failure = "Connection failed"
            } catch (_: SecurityException) {
                failure = "Connection is not permitted"
            }
        }
        return ProbeResult.Unreachable(failure)
    }
}
