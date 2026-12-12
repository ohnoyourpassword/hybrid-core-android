package com.hybridcore.app.data

import android.util.Base64
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder
import java.security.MessageDigest

/** Parses supported share links and builds a sing-box outbound JSON object. */
object ProxyUriParser {
    private val supported = setOf("vless", "vmess", "trojan", "ss", "shadowsocks", "hysteria2", "hy2", "tuic")

    fun isSupportedScheme(value: String): Boolean =
        value.substringBefore("://", "").lowercase() in supported

    fun parseProfile(rawInput: String): Profile? = runCatching {
        val raw = rawInput.trim()
        require(raw.isNotBlank())
        val scheme = raw.substringBefore("://", "").lowercase()
        require(scheme in supported) { "Unsupported profile scheme: $scheme" }
        val normalized = when (scheme) {
            "hy2" -> raw.replaceFirst("hy2://", "hysteria2://", ignoreCase = true)
            "shadowsocks" -> raw.replaceFirst("shadowsocks://", "ss://", ignoreCase = true)
            else -> raw
        }

        val host: String
        val port: Int
        val name: String
        when (scheme) {
            "vmess" -> {
                val json = decodeBase64(normalized.substringAfter("://").substringBefore('#'))
                val data = JSONObject(json)
                host = data.optString("add")
                port = data.optString("port").toIntOrNull() ?: data.optInt("port")
                name = data.optString("ps").takeIf { it.isNotBlank() } ?: "VMess · $host:$port"
            }
            "ss", "shadowsocks" -> {
                val parsed = parseShadowsocks(normalized)
                host = parsed.host
                port = parsed.port
                name = normalized.substringAfter('#', "").takeIf { it.isNotBlank() }
                    ?.let(::decodeComponent) ?: "Shadowsocks · $host:$port"
            }
            else -> {
                val uri = URI(normalized)
                host = uri.host ?: error("Profile host is missing")
                port = uri.port
                require(port in 1..65535) { "Invalid server port" }
                val fragment = uri.rawFragment?.let(::decodeComponent)
                val protocol = if (scheme == "hy2") "hysteria2" else scheme
                name = fragment?.takeIf { it.isNotBlank() } ?: "${protocol.uppercase()} · $host:$port"
            }
        }
        require(host.isNotBlank()) { "Profile host is missing" }
        require(port in 1..65535) { "Invalid server port" }
        val id = MessageDigest.getInstance("SHA-256").digest(normalized.toByteArray())
            .take(10).joinToString("") { "%02x".format(it) }
        val protocol = if (scheme == "hy2") "hysteria2" else if (scheme == "shadowsocks") "ss" else scheme
        Profile(id, name, protocol, host, port, normalized)
    }.getOrNull()

    fun decodeSubscription(input: String): String {
        val value = input.trim()
        if (value.isBlank() || value.contains("://")) return value
        val compact = value.replace("\\s".toRegex(), "")
        if (compact.length < 24 || !compact.matches(Regex("[A-Za-z0-9_+/-]+=*"))) return value
        return runCatching { decodeBase64(compact) }.getOrDefault(value)
    }

    fun buildSingBoxConfig(rawUri: String): String {
        val scheme = rawUri.substringBefore("://", "").lowercase()
        val outbound = when (scheme) {
            "vless" -> vlessOutbound(rawUri)
            "vmess" -> vmessOutbound(rawUri)
            "trojan" -> trojanOutbound(rawUri)
            "ss", "shadowsocks" -> shadowsocksOutbound(rawUri)
            "hysteria2", "hy2" -> hysteria2Outbound(rawUri)
            "tuic" -> tuicOutbound(rawUri)
            else -> error("Unsupported protocol: $scheme")
        }
        outbound.put("tag", "proxy")

        val tun = JSONObject()
            .put("type", "tun")
            .put("tag", "tun-in")
            .put("interface_name", "tun0")
            .put("address", org.json.JSONArray().put("172.19.0.1/30").put("fdfe:dcba:9876::1/126"))
            .put("mtu", 9000)
            .put("auto_route", true)
            .put("strict_route", true)

        val direct = JSONObject().put("type", "direct").put("tag", "direct")
        // Keep DNS for the proxy endpoint independent from the proxy itself.
        // Otherwise a domain-based server address can cause a DNS bootstrap loop.
        val dnsRemote = JSONObject()
            .put("type", "udp")
            .put("tag", "dns-remote")
            .put("server", "1.1.1.1")
            .put("detour", "proxy")
        val dnsBootstrap = JSONObject()
            .put("type", "udp")
            .put("tag", "dns-bootstrap")
            .put("server", "1.1.1.1")
            .put("detour", "direct")
        val dns = JSONObject()
            .put("servers", org.json.JSONArray().put(dnsRemote).put(dnsBootstrap))
            .put("final", "dns-remote")
            .put("strategy", "prefer_ipv4")
        val route = JSONObject()
            .put("auto_detect_interface", true)
            .put("final", "proxy")

        return JSONObject()
            .put("log", JSONObject().put("level", "info").put("timestamp", true))
            .put("dns", dns)
            .put("inbounds", org.json.JSONArray().put(tun))
            .put("outbounds", org.json.JSONArray().put(outbound).put(direct))
            .put("route", route)
            .toString(2)
    }

    private fun vlessOutbound(raw: String): JSONObject {
        val uri = URI(raw)
        val (host, port) = hostPort(uri)
        val uuid = decodeComponent(uri.rawUserInfo ?: error("VLESS UUID is missing"))
        val q = query(uri)
        val result = serverOutbound("vless", host, port).put("uuid", uuid)
        q["flow"]?.takeIf { it.isNotBlank() }?.let { result.put("flow", it) }
        applyTransport(result, q)
        applyTls(result, q, host, tlsForced = q["security"] == "tls" || q["security"] == "reality")
        return result
    }

    private fun vmessOutbound(raw: String): JSONObject {
        val encoded = raw.substringAfter("://").substringBefore('#')
        val data = JSONObject(decodeBase64(encoded))
        val host = data.optString("add")
        val port = data.optString("port").toIntOrNull() ?: data.optInt("port")
        val uuid = data.optString("id")
        require(host.isNotBlank() && port in 1..65535 && uuid.isNotBlank()) { "Invalid VMess profile" }
        val result = serverOutbound("vmess", host, port)
            .put("uuid", uuid)
            .put("security", data.optString("scy").ifBlank { "auto" })
            .put("alter_id", data.optInt("aid", 0))
        val q = mutableMapOf<String, String>()
        val network = data.optString("net").lowercase()
        if (network.isNotBlank()) q["type"] = network
        q["path"] = data.optString("path")
        q["host"] = data.optString("host")
        q["serviceName"] = data.optString("path")
        if (data.optString("tls").isNotBlank() && data.optString("tls") != "none") {
            q["security"] = "tls"
        }
        q["sni"] = data.optString("sni").ifBlank { data.optString("host") }
        q["fp"] = data.optString("fp")
        applyTransport(result, q)
        applyTls(result, q, host, tlsForced = q["security"] == "tls")
        return result
    }

    private fun trojanOutbound(raw: String): JSONObject {
        val uri = URI(raw)
        val (host, port) = hostPort(uri)
        val password = decodeComponent(uri.rawUserInfo ?: error("Trojan password is missing"))
        val q = query(uri)
        val result = serverOutbound("trojan", host, port).put("password", password)
        applyTransport(result, q)
        applyTls(result, q, host, tlsForced = true)
        return result
    }

    private fun shadowsocksOutbound(raw: String): JSONObject {
        val (host, port, method, password) = parseShadowsocks(raw)
        val result = serverOutbound("shadowsocks", host, port)
            .put("method", method)
            .put("password", password)
        val uri = URI(normalizeShadowsocksUri(raw))
        val q = query(uri)
        q["plugin"]?.let { plugin ->
            val parts = plugin.split(';', limit = 2)
            result.put("plugin", parts[0])
            if (parts.size > 1) result.put("plugin_opts", parts[1])
        }
        return result
    }

    private fun hysteria2Outbound(raw: String): JSONObject {
        val uri = URI(raw.replaceFirst("hy2://", "hysteria2://", ignoreCase = true))
        val (host, port) = hostPort(uri)
        val password = decodeComponent(uri.rawUserInfo ?: error("Hysteria2 password is missing"))
        val q = query(uri)
        val result = serverOutbound("hysteria2", host, port).put("password", password)
        val obfs = q["obfs"]
        if (!obfs.isNullOrBlank()) {
            result.put("obfs", JSONObject().put("type", obfs).put("password", q["obfs-password"] ?: ""))
        }
        q["up_mbps"]?.toIntOrNull()?.let { result.put("up_mbps", it) }
        q["down_mbps"]?.toIntOrNull()?.let { result.put("down_mbps", it) }
        applyTls(result, q, host, tlsForced = true)
        return result
    }

    private fun tuicOutbound(raw: String): JSONObject {
        val uri = URI(raw)
        val (host, port) = hostPort(uri)
        val credentials = decodeComponent(uri.rawUserInfo ?: error("TUIC credentials are missing"))
        val uuid = credentials.substringBefore(':')
        val password = credentials.substringAfter(':', "")
        require(uuid.isNotBlank() && password.isNotBlank()) { "TUIC UUID/password are required" }
        val q = query(uri)
        val result = serverOutbound("tuic", host, port)
            .put("uuid", uuid)
            .put("password", password)
            .put("congestion_control", q["congestion_control"] ?: "bbr")
            .put("udp_relay_mode", q["udp_relay_mode"] ?: "native")
        applyTls(result, q, host, tlsForced = true)
        return result
    }

    private fun serverOutbound(type: String, host: String, port: Int) = JSONObject()
        .put("type", type)
        .put("server", host)
        .put("server_port", port)
        .put("domain_resolver", "dns-bootstrap")

    private fun applyTls(outbound: JSONObject, q: Map<String, String>, fallbackHost: String, tlsForced: Boolean) {
        val security = q["security"].orEmpty()
        val enabled = tlsForced || security == "tls" || security == "reality" || q["tls"] == "true"
        if (!enabled) return
        val tls = JSONObject()
            .put("enabled", true)
            .put("server_name", q["sni"]?.takeIf { it.isNotBlank() } ?: q["peer"]?.takeIf { it.isNotBlank() } ?: fallbackHost)
        if (q["insecure"] == "true" || q["allowInsecure"] == "1" || q["allow_insecure"] == "1") {
            tls.put("insecure", true)
        }
        q["alpn"]?.takeIf { it.isNotBlank() }?.let { value ->
            val alpn = org.json.JSONArray()
            value.split(',').filter { it.isNotBlank() }.forEach { alpn.put(it) }
            tls.put("alpn", alpn)
        }
        q["fp"]?.takeIf { it.isNotBlank() }?.let { fp ->
            tls.put("utls", JSONObject().put("enabled", true).put("fingerprint", fp))
        }
        if (security == "reality" || !q["pbk"].isNullOrBlank()) {
            tls.put("reality", JSONObject()
                .put("enabled", true)
                .put("public_key", q["pbk"] ?: error("REALITY public key (pbk) is missing"))
                .put("short_id", q["sid"] ?: ""))
        }
        outbound.put("tls", tls)
    }

    private fun applyTransport(outbound: JSONObject, q: Map<String, String>) {
        when (q["type"]?.lowercase()) {
            "ws", "websocket" -> {
                val headers = JSONObject()
                q["host"]?.takeIf { it.isNotBlank() }?.let { headers.put("Host", it) }
                val transport = JSONObject().put("type", "ws")
                q["path"]?.takeIf { it.isNotBlank() }?.let { transport.put("path", it) }
                if (headers.length() > 0) transport.put("headers", headers)
                outbound.put("transport", transport)
            }
            "grpc" -> outbound.put("transport", JSONObject().put("type", "grpc")
                .put("service_name", q["serviceName"] ?: q["service_name"] ?: q["path"] ?: ""))
            "http", "h2" -> {
                val transport = JSONObject().put("type", "http")
                val host = q["host"]?.takeIf { it.isNotBlank() }
                if (host != null) transport.put("host", org.json.JSONArray().put(host))
                q["path"]?.takeIf { it.isNotBlank() }?.let { transport.put("path", it) }
                outbound.put("transport", transport)
            }
            "httpupgrade", "http-upgrade" -> {
                val transport = JSONObject().put("type", "httpupgrade")
                q["host"]?.takeIf { it.isNotBlank() }?.let { transport.put("host", it) }
                q["path"]?.takeIf { it.isNotBlank() }?.let { transport.put("path", it) }
                outbound.put("transport", transport)
            }
            "", "tcp" -> Unit
            else -> error("Unsupported transport: ${q["type"]}")
        }
    }

    private fun hostPort(uri: URI): Pair<String, Int> {
        val host = uri.host ?: error("Profile host is missing")
        val port = uri.port
        require(port in 1..65535) { "Invalid server port" }
        return host to port
    }

    private fun query(uri: URI): Map<String, String> = uri.rawQuery.orEmpty()
        .split('&').filter { it.isNotBlank() }.associate { part ->
            val key = decodeComponent(part.substringBefore('='))
            val value = decodeComponent(part.substringAfter('=', ""))
            key to value
        }

    private fun decodeComponent(value: String): String = URLDecoder.decode(value.replace("+", "%2B"), "UTF-8")

    private fun decodeBase64(value: String): String {
        val cleaned = value.trim().replace('-', '+').replace('_', '/')
        val padded = cleaned + "=".repeat((4 - cleaned.length % 4) % 4)
        return String(Base64.decode(padded, Base64.DEFAULT), Charsets.UTF_8)
    }

    private data class SsParts(val host: String, val port: Int, val method: String, val password: String)

    private fun parseShadowsocks(raw: String): SsParts {
        val normalized = normalizeShadowsocksUri(raw)
        val uri = URI(normalized)
        val host = uri.host ?: error("Shadowsocks host is missing")
        val port = uri.port
        require(port in 1..65535)
        var userInfo = uri.rawUserInfo ?: error("Shadowsocks credentials are missing")
        if (!userInfo.contains(':')) userInfo = decodeBase64(userInfo)
        val decoded = decodeComponent(userInfo)
        val method = decoded.substringBefore(':')
        val password = decoded.substringAfter(':', "")
        require(method.isNotBlank() && password.isNotBlank()) { "Invalid Shadowsocks method/password" }
        return SsParts(host, port, method, password)
    }

    private fun normalizeShadowsocksUri(raw: String): String {
        var body = raw.removePrefix("ss://")
        val fragment = body.substringAfter('#', "").let { if (it.isNotEmpty()) "#$it" else "" }
        body = body.substringBefore('#')
        if (!body.substringBefore('@').contains(':') && '@' !in body) {
            val decoded = runCatching { decodeBase64(body) }.getOrNull()
            if (decoded != null && '@' in decoded) body = decoded
        }
        return "ss://$body$fragment"
    }
}
