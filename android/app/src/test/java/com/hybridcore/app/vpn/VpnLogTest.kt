package com.hybridcore.app.vpn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VpnLogTest {
    @Test
    fun blankBecomesEmpty() {
        assertEquals("", VpnLog.sanitize(null))
        assertEquals("", VpnLog.sanitize("   "))
    }

    @Test
    fun shareLinkIsRedacted() {
        val result = VpnLog.sanitize(
            "failed to start vless://11111111-1111-1111-1111-111111111111@example.com:443?pbk=secret",
        )
        assertTrue(result.contains("<uri>"))
        assertFalse(result.contains("example.com"))
        assertFalse(result.contains("secret"))
    }

    @Test
    fun uuidIsRedacted() {
        val result = VpnLog.sanitize("server uuid 11111111-1111-1111-1111-111111111111 rejected")
        assertTrue(result.contains("<uuid>"))
        assertFalse(result.contains("11111111-1111"))
    }

    @Test
    fun passwordAssignmentIsRedacted() {
        val result = VpnLog.sanitize("password=hunter2 authentication failed")
        assertTrue(result.contains("password=***"))
        assertFalse(result.contains("hunter2"))
    }

    @Test
    fun jsonSnapshotIsRedacted() {
        val result = VpnLog.sanitize("""config {"outbounds":[{"password":"secret"}]} invalid""")
        assertTrue(result.contains("<config>"))
        assertFalse(result.contains("secret"))
    }

    @Test
    fun longBase64IsRedacted() {
        val result = VpnLog.sanitize("payload " + "A".repeat(80))
        assertTrue(result.contains("<base64>"))
        assertFalse(result.contains("A".repeat(80)))
    }

    @Test
    fun describeIncludesExceptionType() {
        val result = VpnLog.describe(IllegalStateException("password=secret"))
        assertTrue(result.startsWith("IllegalStateException:"))
        assertFalse(result.contains("secret"))
    }

    @Test
    fun longMessagesAreTruncated() {
        // Use a character outside the Base64 alphabet so the truncation path is
        // exercised instead of the Base64 redaction path.
        val result = VpnLog.sanitize("-".repeat(300), limit = 10)
        assertEquals(11, result.length)
        assertTrue(result.endsWith("…"))
    }
}
