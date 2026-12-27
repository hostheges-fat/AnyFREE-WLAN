package com.anyfree.wlan

import org.junit.Assert.assertEquals
import org.junit.Test

class EngineRestoreTest {

    @Test
    fun `上次没开就不恢复`() {
        assertEquals(
            RestoreDecision.NOTHING_TO_RESTORE,
            restoreDecision(LastEngine.NONE, alreadyRunning = false, authorized = true, hasWireGuardConfig = true)
        )
    }

    @Test
    fun `已经在跑不重复恢复`() {
        assertEquals(
            RestoreDecision.ALREADY_RUNNING,
            restoreDecision(LastEngine.LOCAL, alreadyRunning = true, authorized = true, hasWireGuardConfig = false)
        )
        assertEquals(
            RestoreDecision.ALREADY_RUNNING,
            restoreDecision(LastEngine.WIREGUARD, alreadyRunning = true, authorized = false, hasWireGuardConfig = true)
        )
    }

    @Test
    fun `没授权不静默恢复`() {
        assertEquals(
            RestoreDecision.NEEDS_AUTHORIZATION,
            restoreDecision(LastEngine.LOCAL, alreadyRunning = false, authorized = false, hasWireGuardConfig = false)
        )
        assertEquals(
            RestoreDecision.NEEDS_AUTHORIZATION,
            restoreDecision(LastEngine.WIREGUARD, alreadyRunning = false, authorized = false, hasWireGuardConfig = true)
        )
    }

    @Test
    fun `已授权按上次的引擎恢复`() {
        assertEquals(
            RestoreDecision.RESTORE_LOCAL,
            restoreDecision(LastEngine.LOCAL, alreadyRunning = false, authorized = true, hasWireGuardConfig = false)
        )
        assertEquals(
            RestoreDecision.RESTORE_WIREGUARD,
            restoreDecision(LastEngine.WIREGUARD, alreadyRunning = false, authorized = true, hasWireGuardConfig = true)
        )
    }

    @Test
    fun `三合一按上次恢复`() {
        assertEquals(
            RestoreDecision.RESTORE_SINGBOX,
            restoreDecision(LastEngine.SINGBOX, alreadyRunning = false, authorized = true, hasWireGuardConfig = true)
        )
        assertEquals(
            RestoreDecision.NOTHING_TO_RESTORE,
            restoreDecision(LastEngine.SINGBOX, alreadyRunning = false, authorized = true, hasWireGuardConfig = false)
        )
        assertEquals(
            RestoreDecision.NEEDS_AUTHORIZATION,
            restoreDecision(LastEngine.SINGBOX, alreadyRunning = false, authorized = false, hasWireGuardConfig = true)
        )
    }

    @Test
    fun `WireGuard 配置没了就不恢复`() {
        assertEquals(
            RestoreDecision.NOTHING_TO_RESTORE,
            restoreDecision(LastEngine.WIREGUARD, alreadyRunning = false, authorized = true, hasWireGuardConfig = false)
        )
    }

    @Test
    fun `恢复记录解析`() {
        assertEquals(LastEngine.LOCAL, LastEngine.from("LOCAL"))
        assertEquals(LastEngine.WIREGUARD, LastEngine.from("WIREGUARD"))
        assertEquals(LastEngine.SINGBOX, LastEngine.from("SINGBOX"))
        assertEquals(LastEngine.NONE, LastEngine.from(null))
        assertEquals(LastEngine.NONE, LastEngine.from("乱写的"))
    }
}

