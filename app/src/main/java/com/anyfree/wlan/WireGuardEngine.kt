package com.anyfree.wlan

import android.content.Context
import com.wireguard.android.backend.BackendException
import com.wireguard.android.backend.GoBackend
import com.wireguard.android.backend.Tunnel
import com.wireguard.config.BadConfigException
import com.wireguard.config.Config
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.Executors

/**
 * WireGuard 真内核：官方 tunnel 库的 GoBackend（wireguard-go 用户态实现）。
 *
 * 配置原文只从应用私有目录读进 Config 对象，不进 UI、不进日志；
 * Config.toString() 含私钥，任何地方都不要打印它。
 *
 * 安卓只能开一个 VPN：开 WireGuard 前先关本地通道（拦截/直连/抓包），
 * 反过来开本地通道前也要先关这里。界面负责互斥，这里再兜一层。
 */
object WireGuardEngine {
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "anyfree-wireguard").apply { isDaemon = true }
    }

    @Volatile
    private var backend: GoBackend? = null

    private val _status = MutableStateFlow(EngineStatus.STOPPED)
    val status: StateFlow<EngineStatus> = _status.asStateFlow()

    private val _runningName = MutableStateFlow("")
    val runningName: StateFlow<String> = _runningName.asStateFlow()

    @Volatile
    var lastError: String = ""
        private set

    @Volatile
    private var appContextRef: Context? = null

    private val tunnel = object : Tunnel {
        override fun getName(): String = "anyfree"
        override fun onStateChange(newState: Tunnel.State) {
            // 状态以 setState 的结果为准，这里只兜系统侧变化（如被其他 VPN 顶掉）
            if (newState == Tunnel.State.DOWN &&
                _status.value == EngineStatus.RUNNING
            ) {
                _status.value = EngineStatus.STOPPED
                _runningName.value = ""
                // 被其他 VPN 顶掉：清恢复记录，免得开机又抢回来。
                // context 在 Tunnel 回调里拿不到，靠 stop/start 时存的引用。
                appContextRef?.let {
                    EnginePrefs.clearLastEngineIf(it, LastEngine.WIREGUARD)
                }
            }
        }
    }

    private fun backend(context: Context): GoBackend =
        backend ?: synchronized(this) {
            backend ?: GoBackend(context.applicationContext).also { backend = it }
        }

    fun start(context: Context, config: VpnConfig) {
        if (_status.value == EngineStatus.STARTING) return
        _status.value = EngineStatus.STARTING
        lastError = ""
        val appContext = context.applicationContext
        appContextRef = appContext
        executor.execute {
            try {
                // 只能开一个 VPN，先关本地通道和三合一
                LocalVpnService.stop(appContext)
                SingBoxEngine.stop(appContext)
                val parsed = VpnConfigStore.openStream(appContext, config.fileName)
                    ?.use { Config.parse(it) }
                    ?: throw IllegalStateException("配置不见了，重新导入一次")
                val wg = backend(appContext)
                // 已在跑（切配置）先停再起，GoBackend 同隧道换配置不保证热切换
                if (wg.getState(tunnel) == Tunnel.State.UP) {
                    wg.setState(tunnel, Tunnel.State.DOWN, null)
                }
                wg.setState(tunnel, Tunnel.State.UP, parsed)
                _runningName.value = config.name
                // 保活记录：开机/重开 app 照这份配置恢复（只记文件名）
                VpnConfigStore.select(appContext, config.fileName)
                EnginePrefs.setLastEngine(appContext, LastEngine.WIREGUARD)
                _status.value = EngineStatus.RUNNING
            } catch (e: Exception) {
                _runningName.value = ""
                EnginePrefs.clearLastEngineIf(appContext, LastEngine.WIREGUARD)
                lastError = friendlyError(e)
                _status.value = EngineStatus.FAILED
            }
        }
    }

    fun stop(context: Context) {
        val appContext = context.applicationContext
        appContextRef = appContext
        // 用户主动关：先清恢复记录，开机不再自己连回来
        EnginePrefs.clearLastEngineIf(appContext, LastEngine.WIREGUARD)
        if (_status.value == EngineStatus.STOPPED) return
        executor.execute {
            runCatching {
                backend(appContext).setState(tunnel, Tunnel.State.DOWN, null)
            }
            _runningName.value = ""
            _status.value = EngineStatus.STOPPED
        }
    }

    /** 累计收发字节，查不到返回 null。界面定时刷。 */
    fun trafficBytes(context: Context): Pair<Long, Long>? {
        if (_status.value != EngineStatus.RUNNING) return null
        return runCatching {
            val stats = backend(context.applicationContext).getStatistics(tunnel)
            stats.totalRx() to stats.totalTx()
        }.getOrNull()
    }

    private fun friendlyError(e: Exception): String = when (e) {
        is BadConfigException -> "这份配置 WireGuard 认不了，换一份试试"
        is BackendException -> when (e.reason) {
            BackendException.Reason.VPN_NOT_AUTHORIZED -> "没授权，VPN 开不了"
            BackendException.Reason.DNS_RESOLUTION_FAILURE ->
                "服务器地址解析不了，检查网络或换一份配置"
            BackendException.Reason.UNABLE_TO_START_VPN,
            BackendException.Reason.TUN_CREATION_ERROR -> "VPN 通道没开起来，重启 app 再试"
            else -> "VPN 没连上，换一份配置试试"
        }
        is IllegalStateException -> e.message ?: "VPN 没连上"
        else -> "VPN 没连上，换一份配置试试"
    }
}
