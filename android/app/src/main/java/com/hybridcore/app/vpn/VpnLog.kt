package com.hybridcore.app.vpn

/**
 * Log sanitizer for VPN lifecycle messages.
 *
 * Configuration and libbox errors can contain share-link URIs, UUIDs,
 * passwords or a JSON snapshot. Never write those to logcat or the UI.
 */
internal object VpnLog {
    private val uuidPattern = Regex(
        "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}",
    )
    private val secretPattern = Regex(
        "(?i)(password|passwd|uuid|secret|token|pbk|private[_-]?key|auth)\\s*[=:]\\s*[^\\s,;]+",
    )
    private val uriPattern = Regex(
        "(?i)\\b(vless|vmess|trojan|ss|shadowsocks|hysteria2|hy2|tuic)://\\S+",
    )
    private val jsonPattern = Regex("\\{.*\\}", RegexOption.DOT_MATCHES_ALL)
    private val base64Pattern = Regex("[A-Za-z0-9+/]{40,}={0,2}")
    private val whitespacePattern = Regex("\\s+")

    fun sanitize(value: String?, limit: Int = 240): String {
        if (value.isNullOrBlank()) return ""
        var result = jsonPattern.replace(value, "<config>")
        result = uriPattern.replace(result, "<uri>")
        result = uuidPattern.replace(result, "<uuid>")
        result = secretPattern.replace(result) { match -> "${match.groupValues[1]}=***" }
        result = base64Pattern.replace(result, "<base64>")
        result = whitespacePattern.replace(result, " ").trim()
        return if (result.length <= limit) result else result.take(limit) + "…"
    }

    fun describe(error: Throwable): String {
        val message = sanitize(error.message, 160)
        return if (message.isEmpty()) error.javaClass.simpleName else "${error.javaClass.simpleName}: $message"
    }
}
