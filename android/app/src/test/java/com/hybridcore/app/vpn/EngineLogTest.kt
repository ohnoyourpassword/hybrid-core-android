package com.hybridcore.app.vpn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineLogTest {
    @Test
    fun messagesAreSanitized() {
        EngineLog.clear()
        EngineLog.add("failed vless://11111111-1111-4111-8111-111111111111@example.net:443?pbk=secret")
        val lines = EngineLog.snapshot()
        assertEquals(1, lines.size)
        assertTrue(lines[0].contains("<uri>"))
        assertFalse(lines[0].contains("example.net"))
        assertFalse(lines[0].contains("secret"))
        EngineLog.clear()
    }

    @Test
    fun blankMessagesAreIgnoredAndRingIsBounded() {
        EngineLog.clear()
        EngineLog.add(null)
        EngineLog.add("   ")
        assertTrue(EngineLog.snapshot().isEmpty())
        for (index in 0 until 250) EngineLog.add("line-$index")
        val lines = EngineLog.snapshot()
        assertEquals(200, lines.size)
        assertTrue(lines.first().endsWith("line-50"))
        assertTrue(lines.last().endsWith("line-249"))
        EngineLog.clear()
    }
}
