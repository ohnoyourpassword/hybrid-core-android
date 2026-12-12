package com.hybridcore.app.data

import java.io.ByteArrayInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ImporterTest {
    @Test
    fun plainTextIsAccepted() {
        assertEquals(
            "vless://example",
            Importer.readText(ByteArrayInputStream("vless://example".toByteArray())),
        )
    }

    @Test
    fun zipIsRejected() {
        assertRejected(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x00, 0x01))
    }

    @Test
    fun pngIsRejected() {
        assertRejected(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A))
    }

    @Test
    fun nulByteIsRejected() {
        assertRejected(byteArrayOf('a'.code.toByte(), 0, 'b'.code.toByte()))
    }

    @Test
    fun invalidUtf8IsRejected() {
        assertRejected(byteArrayOf(0xC3.toByte(), 0x28, 0x41))
    }

    @Test
    fun oversizedStreamIsRejected() {
        val bytes = ByteArray(Importer.MAX_BYTES + 1) { 'a'.code.toByte() }
        val error = runCatching {
            Importer.readText(ByteArrayInputStream(bytes))
        }.exceptionOrNull()
        assertTrue("Expected ImportException, got $error", error is ImportException)
    }

    @Test
    fun blankTextIsRejected() {
        assertRejected("   \n\t".toByteArray())
    }

    private fun assertRejected(bytes: ByteArray) {
        val error = runCatching {
            Importer.readText(ByteArrayInputStream(bytes))
        }.exceptionOrNull()
        assertTrue("Expected ImportException, got $error", error is ImportException)
    }
}
