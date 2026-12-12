package com.hybridcore.app.vpn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VpnStateMachineTest {
    @Test
    fun startsDisconnected() {
        assertEquals(VpnState.DISCONNECTED, VpnStateMachine().current())
    }

    @Test
    fun duplicateConnectIsRejected() {
        val machine = VpnStateMachine()
        assertTrue(machine.beginConnect())
        assertEquals(VpnState.CONNECTING, machine.current())
        assertFalse(machine.beginConnect())
        assertFalse(machine.beginConnect())
        assertEquals(VpnState.CONNECTING, machine.current())
    }

    @Test
    fun connectThenConnected() {
        val machine = VpnStateMachine()
        assertTrue(machine.beginConnect())
        assertTrue(machine.markConnected())
        assertEquals(VpnState.CONNECTED, machine.current())
        assertFalse(machine.markConnected())
        assertFalse(machine.beginConnect())
    }

    @Test
    fun disconnectThenDisconnected() {
        val machine = VpnStateMachine()
        assertTrue(machine.beginConnect())
        assertTrue(machine.markConnected())
        assertTrue(machine.beginDisconnect())
        assertEquals(VpnState.DISCONNECTING, machine.current())
        assertFalse(machine.beginDisconnect())
        assertTrue(machine.markDisconnected())
        assertEquals(VpnState.DISCONNECTED, machine.current())
        assertFalse(machine.markDisconnected())
        assertFalse(machine.beginDisconnect())
    }

    @Test
    fun stopWhileConnectingWinsOverConnected() {
        val machine = VpnStateMachine()
        assertTrue(machine.beginConnect())
        assertTrue(machine.beginDisconnect())
        assertFalse(machine.markConnected())
        assertEquals(VpnState.DISCONNECTING, machine.current())
        assertTrue(machine.markDisconnected())
        assertEquals(VpnState.DISCONNECTED, machine.current())
    }

    @Test
    fun errorCanBeRetried() {
        val machine = VpnStateMachine()
        assertTrue(machine.beginConnect())
        assertTrue(machine.markError())
        assertEquals(VpnState.ERROR, machine.current())
        assertTrue(machine.beginConnect())
        assertEquals(VpnState.CONNECTING, machine.current())
    }

    @Test
    fun errorIsIdempotent() {
        val machine = VpnStateMachine()
        assertTrue(machine.markError())
        assertFalse(machine.markError())
        assertEquals(VpnState.ERROR, machine.current())
    }
}
