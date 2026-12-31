package com.hybridcore.app.data

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress

/**
 * Rejects loopback, private, link-local, multicast, documentation and other
 * non-global addresses for user-supplied subscription/proxy endpoints.
 */
object PublicAddress {
    fun isPublic(address: InetAddress): Boolean {
        val bytes = address.address
        return when {
            address is Inet4Address || bytes.size == 4 -> isPublicV4(bytes)
            address is Inet6Address || bytes.size == 16 -> isPublicV6(bytes)
            else -> false
        }
    }

    private fun isPublicV4(bytes: ByteArray): Boolean {
        if (bytes.size != 4) return false
        val a = bytes[0].toInt() and 0xFF
        val b = bytes[1].toInt() and 0xFF
        val c = bytes[2].toInt() and 0xFF
        if (a == 0 || a == 10 || a == 127 || a >= 224) return false
        if (a == 100 && b in 64..127) return false
        if (a == 169 && b == 254) return false
        if (a == 172 && b in 16..31) return false
        if (a == 192 && b == 0 && c == 0) return false
        if (a == 192 && b == 0 && c == 2) return false
        if (a == 192 && b == 88 && c == 99) return false
        if (a == 192 && b == 168) return false
        if (a == 198 && (b == 18 || b == 19)) return false
        if (a == 198 && b == 51 && c == 100) return false
        if (a == 203 && b == 0 && c == 113) return false
        return true
    }

    private fun isPublicV6(bytes: ByteArray): Boolean {
        if (bytes.size != 16) return false
        val isMappedV4 = bytes[0] == 0.toByte() &&
            bytes[1] == 0.toByte() &&
            bytes[2] == 0.toByte() &&
            bytes[3] == 0.toByte() &&
            bytes[4] == 0.toByte() &&
            bytes[5] == 0.toByte() &&
            bytes[6] == 0.toByte() &&
            bytes[7] == 0.toByte() &&
            bytes[8] == 0.toByte() &&
            bytes[9] == 0.toByte() &&
            bytes[10] == 0xFF.toByte() &&
            bytes[11] == 0xFF.toByte()
        if (isMappedV4) return isPublicV4(bytes.copyOfRange(12, 16))

        val first = bytes[0].toInt() and 0xFF
        val second = bytes[1].toInt() and 0xFF
        if ((first and 0xFE) == 0xFC) return false // fc00::/7 unique local
        if (first == 0xFE && (second and 0xC0) == 0x80) return false // fe80::/10 link-local
        if (first == 0xFF) return false // multicast
        if ((first and 0xE0) != 0x20) return false // only 2000::/3 global unicast

        val isDocumentation = first == 0x20 &&
            second == 0x01 &&
            (bytes[2].toInt() and 0xFF) == 0x0D &&
            (bytes[3].toInt() and 0xFF) == 0xB8
        return !isDocumentation
    }
}
