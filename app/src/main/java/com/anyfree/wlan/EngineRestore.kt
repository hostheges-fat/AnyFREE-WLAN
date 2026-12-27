package com.anyfree.wlan

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.VpnService

/** 恢复决策，纯函数方便单测。 */
enum class RestoreDecision {
    /** 已经在跑，不用恢复。 */
    ALREADY_RUNNING,

    /** 上次没开着任何通道，或记录已失效。 */
    NOTHING_TO_RESTORE,

    /** 还没拿到系统授权，静默恢复不了，等用户自己点开。 */
    NEEDS_AUTHORIZATION,

    RESTORE_LOCAL,
    RESTORE_WIREGUARD,
    RESTORE_SINGBOX
}

fun restoreDecision(
    last: LastEngine,
    alreadyRunning: Boolean,
    authorized: Boolean,
    hasWireGuardConfig: Boolean
): RestoreDecision = when {
    alreadyRunning -> RestoreDecision.ALREADY_RUNNING
    last == LastEngine.NONE -> RestoreDecision.NOTHING_TO_RESTORE
    (last == LastEngine.WIREGUARD || last == LastEngine.SINGBOX) &&
        !hasWireGuardConfig -> RestoreDecision.NOTHING_TO_RESTORE
    !authorized -> RestoreDecision.NEEDS_AUTHORIZATION
    last == LastEngine.LOCAL -> RestoreDecision.RESTORE_LOCAL
    last == LastEngine.SINGBOX -> RestoreDecision.RESTORE_SINGBOX
    else -> RestoreDecision.RESTORE_WIREGUARD
}

/**
 * 后台保活：记住上一次开着的通道，开机或重开 app 时自动恢复。
 * 用户手动关掉后记录就清了，不会自己又开起来。
 * 没授权时不弹系统框（开机时弹不了），等用户进 app 自己点。
 */
object EngineRestore {

    fun restoreIfNeeded(context: Context): RestoreDecision {
        val appContext = context.applicationContext
        val last = EnginePrefs.lastEngine(appContext)
        val alreadyRunning =
            TunnelState.status.value == EngineStatus.RUNNING ||
                TunnelState.status.value == EngineStatus.STARTING ||
                WireGuardEngine.status.value == EngineStatus.RUNNING ||
                WireGuardEngine.status.value == EngineStatus.STARTING ||
                SingBoxEngine.status.value == EngineStatus.RUNNING ||
                SingBoxEngine.status.value == EngineStatus.STARTING
        val selected = if (last == LastEngine.WIREGUARD || last == LastEngine.SINGBOX) {
            VpnConfigStore.list(appContext)
                .firstOrNull { it.fileName == VpnConfigStore.selected(appContext) }
                ?.takeIf { it.protocol == VpnProtocol.WIREGUARD }
        } else {
            null
        }
        val decision = restoreDecision(
            last = last,
            alreadyRunning = alreadyRunning,
            authorized = VpnService.prepare(appContext) == null,
            hasWireGuardConfig = selected != null
        )
        when (decision) {
            RestoreDecision.RESTORE_LOCAL ->
                runCatching { LocalVpnService.start(appContext) }
            RestoreDecision.RESTORE_WIREGUARD ->
                selected?.let { WireGuardEngine.start(appContext, it) }
            RestoreDecision.RESTORE_SINGBOX ->
                selected?.let { SingBoxEngine.start(appContext, it) }
            RestoreDecision.NOTHING_TO_RESTORE ->
                // 配置被删了之类，记录失效就清掉，别每次开机都试
                if (last == LastEngine.WIREGUARD || last == LastEngine.SINGBOX) {
                    EnginePrefs.clearLastEngineIf(appContext, last)
                }
            else -> Unit
        }
        return decision
    }
}

/** 开机恢复上次的通道。BOOT_COMPLETED 是前台服务后台启动的豁免场景。 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action == Intent.ACTION_BOOT_COMPLETED ||
            intent?.action == "android.intent.action.QUICKBOOT_POWERON"
        ) {
            EngineRestore.restoreIfNeeded(context)
        }
    }
}
