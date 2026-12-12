package com.hybridcore.app.data

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.Locale
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.Request

/** A user-facing import failure that is safe to show in the UI. */
class ImportException(message: String) : Exception(message)

/**
 * Reads and validates import sources.
 *
 * All input is treated as untrusted: the size is capped, binary payloads such
 * as ZIP/PNG/JPEG/PDF are rejected, and malformed UTF-8 is not allowed to
 * crash the activity. Network requests are only made for http(s) subscription
 * URLs and also have a hard size limit.
 */
object Importer {
    const val MAX_BYTES = 2 * 1024 * 1024

    private const val READ_BUFFER = 8 * 1024

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    fun readText(input: InputStream, limit: Int = MAX_BYTES): String {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(READ_BUFFER)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > limit) {
                throw ImportException("The selected file is too large (limit ${limit / 1024 / 1024} MB)")
            }
            output.write(buffer, 0, read)
        }
        return validateText(output.toByteArray(), limit)
    }

    fun fetchSubscription(rawUrl: String): String {
        val url = rawUrl.trim()
        val scheme = url.substringBefore("://", "").lowercase(Locale.ROOT)
        if (scheme != "http" && scheme != "https") {
            throw ImportException("Only http(s) subscription URLs are supported")
        }
        val request = try {
            Request.Builder()
                .url(url)
                .header("Accept", "text/plain, application/json, */*")
                .header("User-Agent", "HybridCore/0.1.0 (Android)")
                .build()
        } catch (_: IllegalArgumentException) {
            throw ImportException("Invalid subscription URL")
        }
        val response = try {
            client.newCall(request).execute()
        } catch (_: java.io.IOException) {
            throw ImportException("Unable to download the subscription")
        }
        response.use {
            if (!it.isSuccessful) {
                throw ImportException("Subscription request failed (HTTP ${it.code})")
            }
            val body = it.body ?: throw ImportException("Subscription response is empty")
            if (body.contentLength() > MAX_BYTES) {
                throw ImportException("Subscription is too large")
            }
            return body.byteStream().use { stream -> readText(stream) }
        }
    }

    fun validateText(bytes: ByteArray, limit: Int = MAX_BYTES): String {
        if (bytes.isEmpty()) throw ImportException("The selected file is empty")
        if (bytes.size > limit) {
            throw ImportException("The selected file is too large (limit ${limit / 1024 / 1024} MB)")
        }
        if (looksBinary(bytes)) {
            throw ImportException("Unsupported file format. Choose a text file or a proxy/subscription link.")
        }
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        val text = try {
            decoder.decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: Exception) {
            throw ImportException("Unsupported file format. The content is not valid UTF-8 text.")
        }
        if (text.isBlank()) throw ImportException("The selected file is empty")
        return text.trim()
    }

    private fun looksBinary(bytes: ByteArray): Boolean {
        if (bytes.any { it == 0.toByte() }) return true
        return startsWith(bytes, 0x50, 0x4B, 0x03, 0x04) || // ZIP
            startsWith(bytes, 0x89, 0x50, 0x4E, 0x47) || // PNG
            startsWith(bytes, 0xFF, 0xD8, 0xFF) || // JPEG
            startsWith(bytes, 0x47, 0x49, 0x46, 0x38) || // GIF
            startsWith(bytes, 0x25, 0x50, 0x44, 0x46) || // PDF
            startsWith(bytes, 0x52, 0x61, 0x72, 0x21) // RAR
    }

    private fun startsWith(bytes: ByteArray, vararg signature: Int): Boolean {
        if (bytes.size < signature.size) return false
        return signature.indices.all { index ->
            (bytes[index].toInt() and 0xFF) == signature[index]
        }
    }
}
