package com.anyfree.wlan

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.WifiManager
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.pow

data class ApInfo(
    val ssid: String,
    val rssi: Int,
    val frequencyMhz: Int,
    val channel: Int,
    val band: String
)

fun channelOf(frequencyMhz: Int): Int = when {
    frequencyMhz in 2412..2484 -> (frequencyMhz - 2407) / 5
    frequencyMhz in 5000..5900 -> (frequencyMhz - 5000) / 5
    frequencyMhz >= 5955 -> (frequencyMhz - 5950) / 5
    else -> 0
}

fun bandOf(frequencyMhz: Int): String = when {
    frequencyMhz in 2400..2500 -> "2.4GHz"
    frequencyMhz in 5000..5900 -> "5GHz"
    frequencyMhz >= 5900 -> "6GHz"
    else -> ""
}

/**
 * 触发一次扫描，等结果广播；超时就用系统缓存的最近结果。
 * 没定位权限时系统会给空列表，调用方负责先要权限并说人话。
 */
@SuppressLint("MissingPermission")
suspend fun scanWifi(context: Context): List<ApInfo> {
    val manager = context.applicationContext
        .getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return emptyList()

    val fresh = withTimeoutOrNull(12_000) {
        suspendCancellableCoroutine { cont ->
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(c: Context, intent: Intent) {
                    runCatching { context.unregisterReceiver(this) }
                    if (cont.isActive) cont.resume(true)
                }
            }
            context.registerReceiver(
                receiver,
                IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION)
            )
            cont.invokeOnCancellation {
                runCatching { context.unregisterReceiver(receiver) }
            }
            @Suppress("DEPRECATION")
            if (!manager.startScan()) {
                runCatching { context.unregisterReceiver(receiver) }
                if (cont.isActive) cont.resume(false)
            }
        }
    }
    // fresh 为 null 表示超时，仍读缓存，不编数据
    @Suppress("DEPRECATION")
    val results = runCatching { manager.scanResults }.getOrNull().orEmpty()
    return results
        .map {
            ApInfo(
                ssid = it.SSID.orEmpty(),
                rssi = it.level,
                frequencyMhz = it.frequency,
                channel = channelOf(it.frequency),
                band = bandOf(it.frequency)
            )
        }
        .filter { it.channel > 0 }
        .sortedByDescending { it.rssi }
}

data class ChannelAdvice(
    val band: String,
    val bestChannel: Int,
    val reason: String,
    /** 信道 -> 干扰分，越低越空 */
    val scores: List<Pair<Int, Double>>
)

/**
 * 干扰分：信号越强的邻居权重越大，信道越接近重叠越多。
 * 2.4GHz 只在 1/6/11 里选（互不重叠）；5GHz 在常用非 DFS 信道里选，
 * 避开雷达信道，免得路由时不时自己跳走。
 */
fun recommendChannel(aps: List<ApInfo>, band: String): ChannelAdvice? {
    val candidates = when (band) {
        "2.4GHz" -> listOf(1, 6, 11)
        "5GHz" -> listOf(36, 40, 44, 48, 149, 153, 157, 161, 165)
        else -> return null
    }
    val neighbors = aps.filter { it.band == band }
    val overlapWidth = if (band == "2.4GHz") 5 else 4
    val scores = candidates.map { candidate ->
        val score = neighbors.sumOf { ap ->
            val distance = abs(ap.channel - candidate)
            if (distance >= overlapWidth) 0.0
            else {
                val overlap = 1.0 - distance.toDouble() / overlapWidth
                // -50dBm 的邻居约是 -80dBm 的 1000 倍功率，权重按功率算
                val power = 10.0.pow((ap.rssi + 90) / 10.0)
                overlap * power
            }
        }
        candidate to score
    }.sortedBy { it.second }

    val best = scores.first()
    val onBest = neighbors.count { it.channel == best.first }
    val reason = when {
        neighbors.isEmpty() -> "周边没扫到同频段的网，随便选都行"
        onBest == 0 -> "这条信道上没人，最空"
        best.second <= 1.0 -> "这条最空，干扰最小"
        else -> "周边都挤，这条相对最空"
    }
    return ChannelAdvice(band, best.first, reason, scores)
}
