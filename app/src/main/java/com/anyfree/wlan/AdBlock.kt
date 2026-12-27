package com.anyfree.wlan

import android.content.Context
import java.util.Arrays

/**
 * 广告拦截规则：assets/adblock-domains.txt + adblock-allow.txt
 * 合并来源（均为 GPL-3.0，2026-12-27）：
 * HaGeZi Multi PRO++、HaGeZi TIF Medium、OISD Big、AdGuard DNS filter（含其例外白名单）。
 * 规则已合并去重并剔除被父域名覆盖的子域名；文件内已排序，
 * 用二分查找做后缀匹配，66 万条也不占大内存、查询够快。
 */
object AdBlock {
    @Volatile private var blocked: Array<String>? = null
    @Volatile private var allowed: Array<String>? = null

    private fun loadAsset(context: Context, name: String): Array<String> =
        runCatching {
            context.assets.open(name).bufferedReader().useLines { lines ->
                lines.map { it.trim().lowercase() }
                    .filter { it.isNotEmpty() && !it.startsWith("#") }
                    .toList().sorted().toTypedArray()
            }
        }.getOrDefault(emptyArray())

    private fun blocked(context: Context): Array<String> =
        blocked ?: synchronized(this) {
            blocked ?: (0..3).flatMap { loadAsset(context, "adblock-domains-0$it.txt").asList() }
                .sorted().toTypedArray().also { blocked = it }
        }

    private fun allowed(context: Context): Array<String> =
        allowed ?: synchronized(this) { allowed ?: loadAsset(context, "adblock-allow.txt").also { allowed = it } }

    fun ruleCount(context: Context): Int = blocked(context).size

    private fun suffixHit(sorted: Array<String>, host: String): Boolean {
        var current = host
        while (true) {
            if (Arrays.binarySearch(sorted, current) >= 0) return true
            val dot = current.indexOf('.')
            if (dot < 0) return false
            current = current.substring(dot + 1)
            if (!current.contains('.')) return Arrays.binarySearch(sorted, current) >= 0
        }
    }

    /** 白名单优先；域名本身或任一父域名命中即拦截。 */
    fun isBlocked(context: Context, host: String): Boolean {
        val h = host.trim().trimEnd('.').lowercase()
        if (h.isEmpty()) return false
        if (suffixHit(allowed(context), h)) return false
        return suffixHit(blocked(context), h)
    }
}
