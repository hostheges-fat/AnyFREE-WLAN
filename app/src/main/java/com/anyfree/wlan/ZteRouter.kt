package com.anyfree.wlan

import android.content.Context
import android.net.wifi.WifiManager
import java.net.HttpURLConnection
import java.net.URL

/**
 * 中兴路由器本地接口探查。
 *
 * 线索来自中兴智慧生活 dex 字符串（只学功能不抄代码，详见 ZTE_ROUTER.md）：
 * 本地入口 http://zte.home，页面走 /getpage.lua?pid=1005&nextpage=...
 * （Control_SSID_ByApp.lua、Internet_Wlan_Profile_lua.lua 等），
 * 巡天 BE3600 Pro 默认网关 192.168.5.1。
 *
 * 这里只探活：哪个地址通、回什么状态码、页面标题是什么。
 * 不带密码、不试登录。真正改信道要等登录流程摸清或接 ZTEPlus。
 */
data class RouterProbe(
    val address: String,
    val reachable: Boolean,
    val detail: String
)

object ZteRouter {

    private val knownPages = listOf(
        "/getpage.lua?pid=1005&nextpage=Control_SSID_ByApp.lua",
        "/getpage.lua?pid=1005&nextpage=Internet_Wlan_Profile_lua.lua"
    )

    fun gatewayCandidates(context: Context): List<String> {
        val result = linkedSetOf<String>()
        dhcpGateway(context)?.let { result.add(it) }
        result.add("192.168.5.1") // 巡天 BE3600 Pro 默认
        result.add("zte.home") // dex 里出现的本地入口
        result.add("192.168.1.1")
        result.add("192.168.0.1")
        return result.toList()
    }

    private fun dhcpGateway(context: Context): String? {
        val manager = context.applicationContext
            .getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return null
        @Suppress("DEPRECATION")
        val gateway = manager.dhcpInfo?.gateway ?: return null
        if (gateway == 0) return null
        return listOf(
            gateway and 0xff, gateway shr 8 and 0xff,
            gateway shr 16 and 0xff, gateway shr 24 and 0xff
        ).joinToString(".")
    }

    /** 逐个候选地址探活，通的那个再探已知页面。阻塞调用，放 IO 线程。 */
    fun probe(context: Context): List<RouterProbe> {
        val results = mutableListOf<RouterProbe>()
        for (address in gatewayCandidates(context)) {
            val home = httpGet("http://$address/")
            results.add(
                RouterProbe(
                    address = address,
                    reachable = home != null,
                    detail = home ?: "连不上"
                )
            )
            if (home != null) {
                for (page in knownPages) {
                    val name = page.substringAfter("nextpage=")
                    val detail = httpGet("http://$address$page")
                    results.add(
                        RouterProbe(
                            address = name,
                            reachable = detail != null,
                            detail = detail ?: "连不上"
                        )
                    )
                }
                break // 找到网关就停，不扫别的
            }
        }
        return results
    }

    /** 返回状态码加页面标题，失败返回 null。 */
    private fun httpGet(url: String): String? {
        var connection: HttpURLConnection? = null
        return try {
            connection = URL(url).openConnection() as HttpURLConnection
            connection.connectTimeout = 2000
            connection.readTimeout = 2000
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("User-Agent", "AnyFREE-WLAN")
            val code = connection.responseCode
            val body = runCatching {
                val stream = if (code in 200..399) connection.inputStream
                else connection.errorStream
                stream?.bufferedReader()?.use { it.readText().take(4096) }
            }.getOrNull().orEmpty()
            val title = Regex("<title[^>]*>([^<]{1,60})</title>", RegexOption.IGNORE_CASE)
                .find(body)?.groupValues?.get(1)?.trim().orEmpty()
            val location = connection.getHeaderField("Location").orEmpty()
            when {
                title.isNotEmpty() -> "$code · $title"
                location.isNotEmpty() -> "$code · 跳转 $location"
                else -> "$code"
            }
        } catch (_: Exception) {
            null
        } finally {
            connection?.disconnect()
        }
    }
}
