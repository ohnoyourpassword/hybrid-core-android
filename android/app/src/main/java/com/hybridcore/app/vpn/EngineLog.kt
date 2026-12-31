package com.hybridcore.app.vpn

import java.time.LocalTime

/** Small sanitized in-memory engine log shared by the VPN service and UI. */
object EngineLog {
    private const val MAX_ENTRIES = 200
    private val entries = ArrayDeque<String>()
    private val lock = Any()

    fun add(message: String?) {
        val safe = VpnLog.sanitize(message, 300)
        if (safe.isEmpty()) return
        val line = "${LocalTime.now().withNano(0)} $safe"
        synchronized(lock) {
            entries.addLast(line)
            while (entries.size > MAX_ENTRIES) entries.removeFirst()
        }
    }

    fun snapshot(): List<String> = synchronized(lock) { entries.toList() }

    fun clear() {
        synchronized(lock) { entries.clear() }
    }
}
