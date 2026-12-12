package com.hybridcore.app.vpn

/** Real connection states shown to the UI. */
internal enum class VpnState(val wireValue: String) {
    DISCONNECTED("DISCONNECTED"),
    CONNECTING("CONNECTING"),
    CONNECTED("CONNECTED"),
    DISCONNECTING("DISCONNECTING"),
    ERROR("ERROR"),
}

/**
 * Thread-safe transition guard for the single VPN engine.
 *
 * It prevents duplicate connect/stop requests from racing and keeps the UI
 * state aligned with the actual service lifecycle. It intentionally contains no
 * Android dependencies so it can be unit-tested on the JVM.
 */
internal class VpnStateMachine {
    private var state = VpnState.DISCONNECTED

    @Synchronized
    fun current(): VpnState = state

    @Synchronized
    fun beginConnect(): Boolean {
        if (state == VpnState.CONNECTING || state == VpnState.CONNECTED || state == VpnState.DISCONNECTING) {
            return false
        }
        state = VpnState.CONNECTING
        return true
    }

    @Synchronized
    fun markConnected(): Boolean {
        if (state != VpnState.CONNECTING) return false
        state = VpnState.CONNECTED
        return true
    }

    @Synchronized
    fun beginDisconnect(): Boolean {
        if (state == VpnState.DISCONNECTED || state == VpnState.DISCONNECTING) {
            return false
        }
        state = VpnState.DISCONNECTING
        return true
    }

    @Synchronized
    fun markDisconnected(): Boolean {
        if (state == VpnState.DISCONNECTED) return false
        state = VpnState.DISCONNECTED
        return true
    }

    @Synchronized
    fun markError(): Boolean {
        if (state == VpnState.ERROR) return false
        state = VpnState.ERROR
        return true
    }
}
