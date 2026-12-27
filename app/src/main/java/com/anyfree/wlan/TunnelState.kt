package com.anyfree.wlan

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 一条抓包记录，只记域名级信息，不存包内容。 */
data class CaptureEntry(
    val timeMs: Long,
    val host: String,
    val qtype: String,
    val action: String, // 放行 / 已拦截 / 直连 / 失败
    val upstream: String
) {
    val timeText: String
        get() = SimpleDateFormat("HH:mm:ss", Locale.CHINA).format(Date(timeMs))
}

enum class EngineStatus(val label: String) {
    STOPPED("未开启"),
    STARTING("开启中"),
    RUNNING("运行中"),
    FAILED("开启失败")
}

/**
 * 本地通道的共享状态。服务写，界面读。
 * 安卓只能开一个 VPN，所以拦截、直连分流、抓包全走这一条通道。
 */
object TunnelState {
    private val _status = MutableStateFlow(EngineStatus.STOPPED)
    val status: StateFlow<EngineStatus> = _status.asStateFlow()

    private val _entries = MutableStateFlow<List<CaptureEntry>>(emptyList())
    val entries: StateFlow<List<CaptureEntry>> = _entries.asStateFlow()

    private val _blockedCount = MutableStateFlow(0)
    val blockedCount: StateFlow<Int> = _blockedCount.asStateFlow()

    private val _queryCount = MutableStateFlow(0)
    val queryCount: StateFlow<Int> = _queryCount.asStateFlow()

    @Volatile
    var lastError: String = ""
        private set

    fun setStatus(status: EngineStatus, error: String = "") {
        _status.value = status
        lastError = error
    }

    fun addEntry(entry: CaptureEntry) {
        _queryCount.value += 1
        if (entry.action == "已拦截") _blockedCount.value += 1
        _entries.value = (listOf(entry) + _entries.value).take(500)
    }

    fun clearEntries() {
        _entries.value = emptyList()
    }

    fun resetCounters() {
        _blockedCount.value = 0
        _queryCount.value = 0
    }
}

/** 开关和选项都存这里，服务每次查询现读，改完立即生效不用重启。 */
object EnginePrefs {
    private fun prefs(context: Context) =
        context.getSharedPreferences("anyfree", Context.MODE_PRIVATE)

    fun adBlockEnabled(context: Context): Boolean =
        prefs(context).getBoolean("adblock", true)

    fun setAdBlockEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean("adblock", enabled).apply()
    }

    fun captureEnabled(context: Context): Boolean =
        prefs(context).getBoolean("capture", true)

    fun setCaptureEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean("capture", enabled).apply()
    }

    /** 直连模式上游 DNS。默认阿里，界面可切腾讯/运营商自动（空=223.5.5.5）。 */
    fun upstreamDns(context: Context): String =
        prefs(context).getString("upstream_dns", "223.5.5.5").orEmpty()
            .ifBlank { "223.5.5.5" }

    fun setUpstreamDns(context: Context, dns: String) {
        prefs(context).edit().putString("upstream_dns", dns).apply()
    }

    fun modeIsVpn(context: Context): Boolean =
        prefs(context).getBoolean("mode_vpn", false)

    fun setModeIsVpn(context: Context, isVpn: Boolean) {
        prefs(context).edit().putBoolean("mode_vpn", isVpn).apply()
    }
}

/**
 * Watt 式直连名单：这些域名走直连 DNS 解析，不绕。
 * 后续接 IP 测速选路时，在这里加优选 IP 覆盖。
 */
object DirectRules {
    private val suffixes = listOf(
        "github.com", "githubusercontent.com", "githubassets.com",
        "steampowered.com", "steamcommunity.com", "steamstatic.com",
        "steamcontent.com", "steamchina.com",
        "microsoft.com", "windowsupdate.com",
        "apple.com", "icloud.com"
    )

    fun isDirect(host: String): Boolean {
        val h = host.trim().trimEnd('.').lowercase()
        return suffixes.any { h == it || h.endsWith(".$it") }
    }
}
