package com.hybridcore.app.data

import java.net.InetAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SubscriptionUrlTest {
    @Test
    fun httpsLinkIsAcceptedAndTrimmed() {
        assertEquals(
            "https://subs.example.net/path?token=abc",
            SubscriptionUrl.validate("  https://subs.example.net/path?token=abc  "),
        )
    }

    @Test
    fun httpAndUnsupportedSchemesAreRejected() {
        listOf(
            "http://subs.example.net/path",
            "vless://example.net:443",
            "subs.example.net/path",
            "",
        ).forEach { value ->
            val error = runCatching { SubscriptionUrl.validate(value) }.exceptionOrNull()
            assertTrue("Expected rejection for '$value', got $error", error is ImportException)
        }
    }

    @Test
    fun credentialsAndFragmentInsideUrlAreRejected() {
        listOf(
            "https://user:secret@subs.example.net/path",
            "https://subs.example.net/path#fragment",
        ).forEach { value ->
            val error = runCatching { SubscriptionUrl.validate(value) }.exceptionOrNull()
            assertTrue("Expected rejection for '$value', got $error", error is ImportException)
        }
    }
}

class EndpointProbeTest {
    @Test
    fun privateEndpointIsRejectedBeforeConnecting() {
        val result = EndpointProbe.probe(
            host = "localhost",
            port = 443,
            addressesProvider = { listOf(InetAddress.getByName("127.0.0.1")) },
        )
        assertTrue(result is ProbeResult.Unreachable)
        assertTrue((result as ProbeResult.Unreachable).reason.contains("Private or local"))
    }

    @Test
    fun invalidPortIsRejected() {
        val result = EndpointProbe.probe(
            host = "example.net",
            port = 70000,
            addressesProvider = { listOf(InetAddress.getByName("93.184.216.34")) },
        )
        assertTrue(result is ProbeResult.Unreachable)
    }
}
