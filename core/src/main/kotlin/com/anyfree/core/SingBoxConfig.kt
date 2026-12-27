package com.anyfree.core

/**
 * sing-box 配置生成器（纯 Kotlin，零平台依赖，Win11 桌面端可直接复用）。
 *
 * 目标架构：一个 TUN 通道同时做三件事——
 *  1. 内地直连（geosite-cn / geoip-cn 走 direct）
 *  2. 国际走 WireGuard endpoint（final 出站）
 *  3. 全地域广告拦截（geosite-category-ads-all + 本地内地平台域名，DNS 层 reject + 路由层 block）
 *
 * 私钥只作为参数进内存拼 JSON，调用方负责不落日志、不进 UI。
 * 生成的 JSON 里含私钥，只能写进应用私有目录，绝不能进仓库。
 */
data class WgPeerParams(
    val address: String,          // 服务器域名或 IP
    val port: Int,
    val publicKey: String,
    val preSharedKey: String = "",
    val allowedIps: List<String> = listOf("0.0.0.0/0", "::/0"),
    val persistentKeepalive: Int = 25
)

data class WgParams(
    val privateKey: String,
    val addresses: List<String>,  // 如 10.2.0.2/32
    val dns: List<String> = emptyList(),
    val mtu: Int = 1280,
    val peers: List<WgPeerParams>
)

data class SingBoxOptions(
    /** 广告拦截总开关。关掉则不下发任何拦截规则。 */
    val adBlock: Boolean = true,
    /** 本地内地平台广告域名（cn-platform-rules 提取的整域规则），内联进配置。 */
    val localAdDomains: List<String> = emptyList(),
    /** 内地直连 DNS。 */
    val directDns: String = "223.5.5.5",
    /** 国际 DNS，走 WireGuard 出去解析，防污染防泄漏。 */
    val remoteDns: String = "1.1.1.1",
    /** 规则集更新间隔。 */
    val ruleSetUpdateInterval: String = "1d"
)

object SingBoxConfig {

    // SagerNet 官方规则集（.srs 二进制，sing-box 启动后自动下载缓存到工作目录）
    private const val GEOIP_CN =
        "https://raw.githubusercontent.com/SagerNet/sing-geoip/rule-set/geoip-cn.srs"
    private const val GEOSITE_CN =
        "https://raw.githubusercontent.com/SagerNet/sing-geosite/rule-set/geosite-cn.srs"
    private const val GEOSITE_ADS =
        "https://raw.githubusercontent.com/SagerNet/sing-geosite/rule-set/geosite-category-ads-all.srs"

    fun generate(wg: WgParams, options: SingBoxOptions = SingBoxOptions()): String {
        require(wg.peers.isNotEmpty()) { "WireGuard 配置缺服务器" }
        require(wg.addresses.isNotEmpty()) { "WireGuard 配置缺本机地址" }
        val b = StringBuilder()
        b.append("{\n")
        b.append("""  "log": {"level": "warn", "timestamp": true},""").append('\n')

        // ---- DNS：广告 reject，内地直连解析，国际走 WG 解析 ----
        b.append("""  "dns": {""").append('\n')
        b.append("""    "servers": [""").append('\n')
        b.append("""      {"type": "udp", "tag": "dns-direct", "server": "${options.directDns}", "detour": "direct"},""").append('\n')
        b.append("""      {"type": "udp", "tag": "dns-remote", "server": "${options.remoteDns}", "detour": "wg-out"}""").append('\n')
        b.append("    ],\n")
        b.append("""    "rules": [""").append('\n')
        val dnsRules = mutableListOf<String>()
        if (options.adBlock) {
            dnsRules += """      {"rule_set": ["geosite-ads"], "action": "reject"}"""
            if (options.localAdDomains.isNotEmpty()) {
                dnsRules += """      {"domain_suffix": ${jsonArray(options.localAdDomains)}, "action": "reject"}"""
            }
        }
        dnsRules += """      {"rule_set": ["geosite-cn"], "server": "dns-direct"}"""
        b.append(dnsRules.joinToString(",\n")).append('\n')
        b.append("    ],\n")
        b.append("""    "final": "dns-remote", "strategy": "prefer_ipv4"""").append('\n')
        b.append("  },\n")

        // ---- TUN 入站：安卓上由 VpnService 提供 fd，libbox 平台接口接管 ----
        b.append("""  "inbounds": [{""").append('\n')
        b.append("""    "type": "tun", "tag": "tun-in",""").append('\n')
        b.append("""    "address": ["172.19.0.1/30", "fdfe:dcba:9876::1/126"],""").append('\n')
        b.append("""    "mtu": 9000, "auto_route": true, "strict_route": true, "stack": "mixed"""").append('\n')
        b.append("  }],\n")

        // ---- WireGuard endpoint（sing-box 1.11+，不再是 outbound）----
        b.append("""  "endpoints": [{""").append('\n')
        b.append("""    "type": "wireguard", "tag": "wg-out", "system": false,""").append('\n')
        b.append("""    "mtu": ${wg.mtu}, "address": ${jsonArray(wg.addresses)},""").append('\n')
        b.append("""    "private_key": ${jsonString(wg.privateKey)},""").append('\n')
        b.append("""    "peers": [""").append('\n')
        b.append(wg.peers.joinToString(",\n") { p ->
            buildString {
                append("""      {"address": ${jsonString(p.address)}, "port": ${p.port}, """)
                append(""""public_key": ${jsonString(p.publicKey)}, """)
                if (p.preSharedKey.isNotEmpty()) {
                    append(""""pre_shared_key": ${jsonString(p.preSharedKey)}, """)
                }
                append(""""allowed_ips": ${jsonArray(p.allowedIps)}, """)
                append(""""persistent_keepalive_interval": ${p.persistentKeepalive}}""")
            }
        }).append('\n')
        b.append("    ],\n")
        // WG 握手包本身必须直连出去，否则进 TUN 套娃
        b.append("""    "detour": "direct"""").append('\n')
        b.append("  }],\n")

        b.append("""  "outbounds": [{"type": "direct", "tag": "direct"}],""").append('\n')

        // ---- 路由：私网直连 → 广告 block → 内地直连 → 其余 WG ----
        b.append("""  "route": {""").append('\n')
        b.append("""    "rules": [""").append('\n')
        val routeRules = mutableListOf<String>()
        routeRules += """      {"action": "sniff"}"""
        routeRules += """      {"protocol": "dns", "action": "hijack-dns"}"""
        routeRules += """      {"ip_is_private": true, "outbound": "direct"}"""
        if (options.adBlock) {
            routeRules += """      {"rule_set": ["geosite-ads"], "action": "reject"}"""
            if (options.localAdDomains.isNotEmpty()) {
                routeRules += """      {"domain_suffix": ${jsonArray(options.localAdDomains)}, "action": "reject"}"""
            }
        }
        routeRules += """      {"rule_set": ["geosite-cn", "geoip-cn"], "outbound": "direct"}"""
        b.append(routeRules.joinToString(",\n")).append('\n')
        b.append("    ],\n")
        b.append("""    "rule_set": [""").append('\n')
        val sets = mutableListOf(
            ruleSet("geoip-cn", GEOIP_CN, options),
            ruleSet("geosite-cn", GEOSITE_CN, options)
        )
        if (options.adBlock) sets += ruleSet("geosite-ads", GEOSITE_ADS, options)
        b.append(sets.joinToString(",\n")).append('\n')
        b.append("    ],\n")
        b.append("""    "final": "wg-out", "auto_detect_interface": true, "default_domain_resolver": "dns-direct"""").append('\n')
        b.append("  }\n")
        b.append("}\n")
        return b.toString()
    }

    private fun ruleSet(tag: String, url: String, options: SingBoxOptions): String =
        """      {"type": "remote", "tag": "$tag", "format": "binary", "url": "$url", """ +
            """"download_detour": "direct", "update_interval": "${options.ruleSetUpdateInterval}"}"""

    private fun jsonArray(values: List<String>): String =
        values.joinToString(prefix = "[", postfix = "]") { jsonString(it) }

    private fun jsonString(value: String): String = buildString {
        append('"')
        for (c in value) {
            when (c) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (c.code < 0x20) append("\\u%04x".format(c.code)) else append(c)
            }
        }
        append('"')
    }
}

/**
 * 从 WireGuard .conf 原文解析出生成 sing-box 配置需要的全部参数（含私钥）。
 * 只在内存里用，解析结果不许进 UI/日志。
 */
fun parseWgParams(text: String): WgParams? {
    var section = ""
    var privateKey = ""
    var addresses = listOf<String>()
    var dns = listOf<String>()
    var mtu = 1280
    // peer 字段
    var peerAddress = ""
    var peerPort = 0
    var publicKey = ""
    var preSharedKey = ""
    var allowedIps = listOf("0.0.0.0/0", "::/0")
    var keepalive = 25
    val peers = mutableListOf<WgPeerParams>()

    fun flushPeer() {
        if (publicKey.isNotEmpty() && peerAddress.isNotEmpty() && peerPort > 0) {
            peers += WgPeerParams(peerAddress, peerPort, publicKey, preSharedKey, allowedIps, keepalive)
        }
        peerAddress = ""; peerPort = 0; publicKey = ""; preSharedKey = ""
        allowedIps = listOf("0.0.0.0/0", "::/0"); keepalive = 25
    }

    for (raw in text.lineSequence()) {
        val line = raw.substringBefore('#').trim()
        if (line.isEmpty()) continue
        if (line.startsWith("[") && line.endsWith("]")) {
            if (section == "peer") flushPeer()
            section = line.trim('[', ']').lowercase()
            continue
        }
        val key = line.substringBefore('=').trim().lowercase()
        val value = line.substringAfter('=', "").trim()
        when (section) {
            "interface" -> when (key) {
                "privatekey" -> privateKey = value
                "address" -> addresses = splitList(value)
                "dns" -> dns = splitList(value)
                "mtu" -> mtu = value.toIntOrNull() ?: mtu
            }
            "peer" -> when (key) {
                "endpoint" -> {
                    // host:port，IPv6 是 [::1]:51820
                    val host: String
                    val port: String
                    if (value.startsWith("[")) {
                        host = value.substringAfter('[').substringBefore(']')
                        port = value.substringAfter("]:", "")
                    } else {
                        host = value.substringBeforeLast(':')
                        port = value.substringAfterLast(':', "")
                    }
                    peerAddress = host
                    peerPort = port.toIntOrNull() ?: 0
                }
                "publickey" -> publicKey = value
                "presharedkey" -> preSharedKey = value
                "allowedips" -> allowedIps = splitList(value)
                "persistentkeepalive" -> keepalive = value.toIntOrNull() ?: keepalive
            }
        }
    }
    if (section == "peer") flushPeer()
    if (privateKey.isEmpty() || addresses.isEmpty() || peers.isEmpty()) return null
    return WgParams(privateKey, addresses, dns, mtu, peers)
}

private fun splitList(value: String): List<String> =
    value.split(',').map { it.trim() }.filter { it.isNotEmpty() }
