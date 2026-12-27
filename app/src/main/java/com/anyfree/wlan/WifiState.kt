package com.anyfree.wlan

import android.content.Context
import android.net.wifi.WifiManager
import java.net.InetSocketAddress
import java.net.Socket
import kotlin.math.roundToInt

data class WifiState(
    val connected: Boolean = false,
    val ssid: String = "",
    val rssi: Int = 0,
    val linkSpeedMbps: Int = 0,
    val frequencyMhz: Int = 0,
    val ip: String = ""
) {
    val channel: Int
        get() = when {
            frequencyMhz in 2412..2484 -> (frequencyMhz - 2407) / 5
            frequencyMhz in 5000..5900 -> (frequencyMhz - 5000) / 5
            frequencyMhz >= 5955 -> (frequencyMhz - 5950) / 5
            else -> 0
        }

    val band: String
        get() = when {
            frequencyMhz in 2400..2500 -> "2.4GHz"
            frequencyMhz in 5000..5900 -> "5GHz"
            frequencyMhz >= 5900 -> "6GHz"
            else -> ""
        }

    /** 信号为主，协商速率只做小幅修正，不造黑箱分。 */
    val score: Int
        get() {
            if (!connected) return 0
            val signal = ((rssi + 90) * 100f / 40f).coerceIn(0f, 100f)
            val speedBonus = when {
                linkSpeedMbps >= 866 -> 4f
                linkSpeedMbps >= 433 -> 2f
                linkSpeedMbps in 1..72 -> -6f
                else -> 0f
            }
            return (signal + speedBonus).roundToInt().coerceIn(0, 100)
        }

    val diagnosis: String
        get() = when {
            !connected -> "没连上 WiFi"
            rssi >= -55 -> "信号很好"
            rssi >= -67 -> "信号可用"
            rssi >= -75 -> "信号偏弱，离路由远了"
            else -> "信号很弱，视频会卡"
        }

    val diagnosisDetail: String
        get() = when {
            !connected -> "连上 WiFi 后再检测。"
            band == "2.4GHz" -> "现在是 2.4GHz，能切 5GHz 就切。"
            rssi < -67 -> "靠近路由，或换个位置再测。"
            else -> "延迟和速率都正常。"
        }
}

fun readWifiState(context: Context): WifiState {
    val manager = context.applicationContext
        .getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return WifiState()
    @Suppress("DEPRECATION")
    val info = manager.connectionInfo ?: return WifiState()
    val ssid = info.ssid?.trim('"').orEmpty()
    val connected = info.networkId != -1 // 没定位权限时 ssid 是 unknown，不能误报未连接
    val ipInt = info.ipAddress
    val ip = if (ipInt == 0) "" else listOf(
        ipInt and 0xff, ipInt shr 8 and 0xff, ipInt shr 16 and 0xff, ipInt shr 24 and 0xff
    ).joinToString(".")
    return WifiState(
        connected = connected,
        ssid = if (connected && ssid != "<unknown ssid>") ssid else "",
        rssi = info.rssi,
        linkSpeedMbps = info.linkSpeed.coerceAtLeast(0),
        frequencyMhz = info.frequency,
        ip = ip
    )
}

/** 连一次公共 DNS 的 53 端口估延迟，失败返回 null，不编数字。 */
fun measureLatencyMs(): Int? = try {
    val start = System.nanoTime()
    Socket().use { it.connect(InetSocketAddress("223.5.5.5", 53), 1500) }
    ((System.nanoTime() - start) / 1_000_000).toInt()
} catch (_: Exception) {
    null
}
