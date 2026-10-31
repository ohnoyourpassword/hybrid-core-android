package com.hybridcore.app.data

import android.util.Base64
import java.net.URI
import java.net.URLDecoder
import java.security.MessageDigest

/** Lightweight URI importer for the Android shell. Full subscription/YAML parity is still pending. */
object ProfileParser {
    fun parseText(input: String): List<Profile> {
        val decoded = decodeIfBase64(input.trim())
        return decoded.lineSequence().mapNotNull { parseUri(it.trim()) }.toList()
    }

    private fun decodeIfBase64(value: String): String {
        if (value.isBlank() || value.contains("://")) return value
        val compact = value.replace("\\s".toRegex(), "")
        if (compact.length < 24 || !compact.matches(Regex("[A-Za-z0-9_+/-]+=*"))) return value
        return runCatching { String(Base64.decode(compact, Base64.DEFAULT), Charsets.UTF_8) }
            .getOrDefault(value)
    }

    private fun parseUri(raw: String): Profile? = runCatching {
        val scheme = raw.substringBefore("://").lowercase()
        if (scheme !in setOf("vless", "vmess", "trojan", "ss", "hysteria2", "hy2", "tuic")) return null
        val uri = URI(raw)
        val host = uri.host ?: return null
        val port = uri.port.takeIf { it in 1..65535 } ?: return null
        val fragment = uri.rawFragment?.let { URLDecoder.decode(it, "UTF-8") }
        val protocol = if (scheme == "hy2") "hysteria2" else scheme
        val name = fragment?.takeIf { it.isNotBlank() } ?: "$protocol · $host:$port"
        val id = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray())
            .take(10).joinToString("") { "%02x".format(it) }
        Profile(id, name, protocol, host, port, raw)
    }.getOrNull()
}
