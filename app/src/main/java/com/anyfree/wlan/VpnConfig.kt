package com.anyfree.wlan

import android.content.Context
import java.io.File

enum class VpnProtocol(val label: String) { WIREGUARD("WireGuard"), OPENVPN("OpenVPN") }

/**
 * 解析结果只带展示需要的信息。
 * 私钥只记"有没有"，绝不进 UI、不进日志、不进代码。
 */
data class VpnConfig(
    val name: String,
    val protocol: VpnProtocol,
    val endpoint: String,
    val dns: String,
    val address: String,
    val hasPrivateKey: Boolean,
    val fileName: String
)

sealed interface ParseResult {
    data class Ok(val config: VpnConfig) : ParseResult
    data class Err(val reason: String) : ParseResult
}

fun parseVpnConfig(name: String, fileName: String, text: String): ParseResult {
    val trimmed = text.trim()
    if (trimmed.isEmpty()) return ParseResult.Err("文件是空的")
    return when {
        trimmed.contains("[Interface]", ignoreCase = true) ->
            parseWireGuard(name, fileName, trimmed)
        trimmed.lineSequence().any {
            val t = it.trim().lowercase()
            t.startsWith("remote ") || t == "client" || t.startsWith("dev tun")
        } -> parseOpenVpn(name, fileName, trimmed)
        else -> ParseResult.Err("认不出这个文件，要 .conf 或 .ovpn")
    }
}

private fun parseWireGuard(name: String, fileName: String, text: String): ParseResult {
    var section = ""
    var address = ""
    var dns = ""
    var hasPrivateKey = false
    var endpoint = ""
    var hasPublicKey = false
    for (raw in text.lineSequence()) {
        val line = raw.substringBefore('#').trim()
        if (line.isEmpty()) continue
        if (line.startsWith("[") && line.endsWith("]")) {
            section = line.trim('[', ']').lowercase()
            continue
        }
        val key = line.substringBefore('=').trim().lowercase()
        val value = line.substringAfter('=', "").trim()
        when (section) {
            "interface" -> when (key) {
                "address" -> address = value
                "dns" -> dns = value
                "privatekey" -> hasPrivateKey = value.isNotEmpty()
            }
            "peer" -> when (key) {
                "endpoint" -> endpoint = value
                "publickey" -> hasPublicKey = value.isNotEmpty()
            }
        }
    }
    if (!hasPrivateKey) return ParseResult.Err("缺私钥，这份配置连不上")
    if (!hasPublicKey || endpoint.isEmpty()) return ParseResult.Err("缺服务器信息")
    return ParseResult.Ok(
        VpnConfig(name, VpnProtocol.WIREGUARD, endpoint, dns, address, true, fileName)
    )
}

private fun parseOpenVpn(name: String, fileName: String, text: String): ParseResult {
    var endpoint = ""
    var hasCa = false
    var hasKey = false
    var dns = ""
    for (raw in text.lineSequence()) {
        val line = raw.trim()
        val lower = line.lowercase()
        when {
            lower.startsWith("remote ") -> {
                val parts = line.split(Regex("\\s+"))
                if (parts.size >= 2) {
                    endpoint = if (parts.size >= 3) "${parts[1]}:${parts[2]}" else parts[1]
                }
            }
            lower == "<ca>" || lower.startsWith("ca ") -> hasCa = true
            lower == "<key>" || lower.startsWith("key ") -> hasKey = true
            lower.startsWith("dhcp-option dns") ->
                dns = line.split(Regex("\\s+")).getOrNull(2).orEmpty()
        }
    }
    if (endpoint.isEmpty()) return ParseResult.Err("缺服务器地址")
    if (!hasCa) return ParseResult.Err("缺证书，这份配置连不上")
    return ParseResult.Ok(
        VpnConfig(name, VpnProtocol.OPENVPN, endpoint, dns, "", hasKey, fileName)
    )
}

/**
 * 配置存应用私有目录，不进仓库、不进备份明文展示。
 * 导入的原文只落盘，界面只显示解析摘要。
 */
object VpnConfigStore {
    private fun dir(context: Context): File =
        File(context.filesDir, "vpn-configs").apply { mkdirs() }

    fun list(context: Context): List<VpnConfig> =
        dir(context).listFiles()
            ?.filter { it.isFile }
            ?.sortedBy { it.name.lowercase() }
            ?.mapNotNull { file ->
                val result = parseVpnConfig(
                    name = file.nameWithoutExtension,
                    fileName = file.name,
                    text = runCatching { file.readText() }.getOrDefault("")
                )
                (result as? ParseResult.Ok)?.config
            }
            .orEmpty()

    fun import(context: Context, displayName: String, text: String): ParseResult {
        val safeName = displayName
            .substringBeforeLast('.')
            .replace(Regex("[^\\p{L}\\p{N}._-]"), "_")
            .ifBlank { "配置" }
        val ext = if (text.contains("[Interface]", ignoreCase = true)) "conf" else "ovpn"
        val fileName = "$safeName.$ext"
        val result = parseVpnConfig(safeName, fileName, text)
        if (result is ParseResult.Ok) {
            File(dir(context), fileName).writeText(text)
        }
        return result
    }

    /**
     * 打开配置原文给内核解析。只取文件名部分，防路径穿越。
     * 调用方读完即关，原文不许进 UI 和日志。
     */
    fun openStream(context: Context, fileName: String): java.io.InputStream? {
        val file = File(dir(context), File(fileName).name)
        return if (file.isFile) runCatching { file.inputStream() }.getOrNull() else null
    }

    fun delete(context: Context, fileName: String) {
        File(dir(context), fileName).delete()
        if (selected(context) == fileName) select(context, null)
    }

    fun select(context: Context, fileName: String?) {
        context.getSharedPreferences("anyfree", Context.MODE_PRIVATE)
            .edit()
            .apply { if (fileName == null) remove("selected_vpn") else putString("selected_vpn", fileName) }
            .apply()
    }

    fun selected(context: Context): String? =
        context.getSharedPreferences("anyfree", Context.MODE_PRIVATE)
            .getString("selected_vpn", null)
}
