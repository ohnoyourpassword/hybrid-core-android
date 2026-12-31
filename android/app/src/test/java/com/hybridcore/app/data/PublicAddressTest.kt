package com.hybridcore.app.data

import java.net.InetAddress
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PublicAddressTest {
    private fun isPublic(value: String): Boolean = PublicAddress.isPublic(InetAddress.getByName(value))

    @Test
    fun publicAddressesAreAccepted() {
        assertTrue(isPublic("1.1.1.1"))
        assertTrue(isPublic("8.8.8.8"))
        assertTrue(isPublic("93.184.216.34"))
        assertTrue(isPublic("2606:4700:4700::1111"))
        assertTrue(isPublic("2001:4860:4860::8888"))
    }

    @Test
    fun privateLoopbackAndSpecialIPv4AreRejected() {
        listOf(
            "0.0.0.0",
            "10.0.0.1",
            "100.64.0.1",
            "127.0.0.1",
            "169.254.1.1",
            "172.16.0.1",
            "172.31.255.255",
            "192.0.0.1",
            "192.0.2.1",
            "192.168.1.1",
            "198.18.0.1",
            "198.51.100.1",
            "203.0.113.1",
            "224.0.0.1",
            "255.255.255.255",
        ).forEach { assertFalse("Expected $it to be rejected", isPublic(it)) }
    }

    @Test
    fun privateLoopbackAndSpecialIPv6AreRejected() {
        listOf(
            "::",
            "::1",
            "fc00::1",
            "fd12:3456::1",
            "fe80::1",
            "ff02::1",
            "2001:db8::1",
            "::ffff:127.0.0.1",
            "::ffff:192.168.1.1",
        ).forEach { assertFalse("Expected $it to be rejected", isPublic(it)) }
    }

    @Test
    fun mappedPublicIPv4IsAccepted() {
        assertTrue(isPublic("::ffff:8.8.8.8"))
    }
}
