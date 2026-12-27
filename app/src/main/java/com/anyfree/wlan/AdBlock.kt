package com.anyfree.wlan

import android.content.Context
import com.anyfree.core.DomainIndex
import com.anyfree.core.FilterEngine

/**
 * 广告拦截规则：assets/adblock-domains-*.txt + adblock-allow.txt + cn-platform-rules.txt
 * 合并来源（均为 GPL-3.0，2026-12-27）：
 * HaGeZi Multi PRO++、HaGeZi TIF Medium、OISD Big、AdGuard DNS filter（含其例外白名单）。
 * cn-platform-rules 是内地平台一一核对的补充（淘宝/拼多多/酷安/易校园/地图等）：
 * 其中整域规则进 DNS 拦截层，证书固定的 App 也生效；带路径的只进 HTTPS 过滤。
 * 冲突时更具体的赢：@@amap.com 放行地图，但 optimus-ads.amap.com 仍拦；
 * images.pinduoduo.com 在 66 万表里被误杀，靠 cn 例外放行商品图。
 */
object AdBlock {
    @Volatile private var blocked: DomainIndex? = null
    @Volatile private var allowed: DomainIndex? = null

    private fun loadAsset(context: Context, name: String): List<String> =
        runCatching {
            context.assets.open(name).bufferedReader().useLines { lines ->
                lines.map { it.trim().lowercase() }
                    .filter { it.isNotEmpty() && !it.startsWith("#") }
                    .toList()
            }
        }.getOrDefault(emptyList())

    /** cn 规则里整域的拦截/例外域名（路径规则不进 DNS）。 */
    private fun cnDomains(context: Context, exception: Boolean): List<String> =
        runCatching {
            context.assets.open("cn-platform-rules.txt").bufferedReader().readLines()
                .mapNotNull { FilterEngine.parse(it) }
                .filter { it.exception == exception && it.pathPrefix == null }
                .map { it.host }
        }.getOrDefault(emptyList())

    private fun blocked(context: Context): DomainIndex =
        blocked ?: synchronized(this) {
            blocked ?: DomainIndex(
                (0..3).flatMap { loadAsset(context, "adblock-domains-0$it.txt") } +
                    cnDomains(context, exception = false)
            ).also { blocked = it }
        }

    private fun allowed(context: Context): DomainIndex =
        allowed ?: synchronized(this) {
            allowed ?: DomainIndex(
                loadAsset(context, "adblock-allow.txt") + cnDomains(context, exception = true)
            ).also { allowed = it }
        }

    fun ruleCount(context: Context): Int = blocked(context).size

    /** 更具体的命中赢；同等具体时放行赢（支付/图源优先）。 */
    fun isBlocked(context: Context, host: String): Boolean {
        val h = host.trim().trimEnd('.').lowercase()
        if (h.isEmpty()) return false
        val blockLen = blocked(context).longestMatch(h)
        if (blockLen == 0) return false
        return blockLen > allowed(context).longestMatch(h)
    }
}
