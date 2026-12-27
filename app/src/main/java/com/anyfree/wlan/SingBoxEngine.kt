package com.anyfree.wlan

import android.content.Context
import com.anyfree.core.SingBoxConfig
import com.anyfree.core.SingBoxOptions
import com.anyfree.core.parseWgParams
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/**
 * sing-box 三合一引擎：内地直连 + 国际 WireGuard + 全地域拦截，一个开关。
 *
 * 内核是 libbox.aar（singbox-android/libbox 1.14.10，sing-box GPL-3.0-or-later，
 * 个人自用；公开分发 APK 要按 GPL 给对应源码）。AAR 不进仓库，
 * scripts/fetch-libbox.sh 按固定版本+校验和下载。
 *
 * 配置含私钥，只写私有目录 files/sing-box/config.json，不进日志/UI/仓库。
 * 安卓只能开一个 VPN：开三合一先关本地通道和 WireGuard 单独引擎。
 */
object SingBoxEngine {

    private val _status = MutableStateFlow(EngineStatus.STOPPED)
    val status: StateFlow<EngineStatus> = _status.asStateFlow()

    private val _runningName = MutableStateFlow("")
    val runningName: StateFlow<String> = _runningName.asStateFlow()

    @Volatile
    var lastError: String = ""
        private set

    @Volatile
    private var runningConfig: VpnConfig? = null

    internal fun setStatus(status: EngineStatus) {
        _status.value = status
        if (status == EngineStatus.STOPPED) _runningName.value = ""
    }

    internal fun setRunning(name: String) {
        lastError = ""
        _runningName.value = name
        _status.value = EngineStatus.RUNNING
    }

    internal fun setFailed(error: String) {
        lastError = error
        _runningName.value = ""
        _status.value = EngineStatus.FAILED
    }

    /** 生成 sing-box 配置并写入私有目录。广告拦截开关现读。 */
    fun prepareConfig(context: Context, config: VpnConfig): Boolean {
        val text = VpnConfigStore.openStream(context, config.fileName)
            ?.bufferedReader()?.use { it.readText() } ?: return false
        val wg = parseWgParams(text) ?: return false
        val json = SingBoxConfig.generate(
            wg,
            SingBoxOptions(
                adBlock = EnginePrefs.adBlockEnabled(context),
                localAdDomains = localAdDomains(context)
            )
        )
        val dir = File(context.filesDir, "sing-box").apply { mkdirs() }
        File(dir, "config.json").writeText(json)
        return true
    }

    fun start(context: Context, config: VpnConfig) {
        val appContext = context.applicationContext
        if (!prepareConfig(appContext, config)) {
            setFailed("配置读不出来，没法生成分流配置")
            return
        }
        LocalVpnService.stop(appContext)
        WireGuardEngine.stop(appContext)
        runningConfig = config
        VpnConfigStore.select(appContext, config.fileName)
        lastError = ""
        _status.value = EngineStatus.STARTING
        SingBoxVpnService.start(appContext, config.name)
    }

    fun stop(context: Context) {
        val appContext = context.applicationContext
        EnginePrefs.clearLastEngineIf(appContext, LastEngine.SINGBOX)
        runningConfig = null
        SingBoxVpnService.stop(appContext)
        if (_status.value != EngineStatus.RUNNING) {
            setStatus(EngineStatus.STOPPED)
        }
    }

    /** 拦截开关等设置变了：运行中就用当前配置重新生成并重载。 */
    fun reloadIfRunning(context: Context) {
        val config = runningConfig ?: return
        if (_status.value == EngineStatus.RUNNING ||
            _status.value == EngineStatus.STARTING
        ) {
            start(context, config)
        }
    }

    /** cn-platform-rules.txt 里的整域规则提取成域名列表，内联进 sing-box 配置。 */
    private fun localAdDomains(context: Context): List<String> =
        runCatching {
            context.assets.open("cn-platform-rules.txt").bufferedReader().useLines { lines ->
                lines.map { it.trim() }
                    .filter { it.startsWith("||") && it.endsWith("^") && !it.contains('/') }
                    .map { it.removePrefix("||").removeSuffix("^") }
                    .filter { it.contains('.') }
                    .distinct()
                    .toList()
            }
        }.getOrDefault(emptyList())
}
