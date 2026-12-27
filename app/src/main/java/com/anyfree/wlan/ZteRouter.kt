package com.anyfree.wlan

import android.content.Context
import android.net.wifi.WifiManager
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * 中兴路由器本地接口：探查 + 登录 + 一键切信道。
 *
 * 线索来自中兴智慧生活 dex 字符串（只学功能不抄代码，详见 ZTE_ROUTER.md）：
 * 本地入口 http://zte.home，页面走 /getpage.lua?pid=1005&nextpage=...
 * （Control_SSID_ByApp.lua、Internet_Wlan_Profile_lua.lua 等），
 * 巡天 BE3600 Pro 默认网关 192.168.5.1。
 *
 * 切信道不猜中兴私有参数：走路由器自己的网页表单。登录表单、无线设置
 * 表单都从页面现解析，提交时原样带回页面给的隐藏字段和其它设置，
 * 只改信道字段的值。页面里找不到信道选项就停下如实说，不乱提交。
 *
 * 密码只在用户当场输入后用一次：不存盘、不进日志、不进结果文案。
 * 会话 cookie 只活在内存里，用完即弃。
 */
data class RouterProbe(
    val address: String,
    val reachable: Boolean,
    val detail: String,
    val isGateway: Boolean = false
)

/** 登录表单结构。只存字段名，绝不存值（隐藏令牌的值也不存）。 */
data class LoginForm(
    val action: String,
    val method: String,
    val fieldNames: List<String>,
    val passwordField: String,
    val hiddenFieldNames: List<String>
)

/** 一键切信道的结果。message 是给人看的一句话，不含密码和令牌。 */
data class RouterApplyResult(val ok: Boolean, val message: String)

/** 网页表单的一个字段。value 只在内存会话里用，不落盘不展示。 */
internal data class HtmlField(
    val name: String,
    val id: String = "",
    val type: String = "text",
    val value: String = "",
    val options: List<String> = emptyList(),
    val checked: Boolean = false
)

internal data class HtmlForm(
    val action: String,
    val method: String,
    val fields: List<HtmlField>
)

/** 信道表单提交体：原样保留其它字段，只换信道。changedBands 记改了哪几频。 */
internal data class ChannelSubmission(
    val body: Map<String, String>,
    val changedBands: Set<String>
)

object ZteRouter {

    private val wlanPages = listOf(
        "/getpage.lua?pid=1005&nextpage=Internet_Wlan_Profile_lua.lua",
        "/getpage.lua?pid=1005&nextpage=Control_SSID_ByApp.lua",
        "/getpage.lua?pid=1005&nextpage=Internet_Wlan_ListAP_lua.lua"
    )

    /** 国内 5GHz 常用信道。推荐算法给的都在这范围，提交前再挡一道。 */
    private val channels5 = setOf(
        36, 40, 44, 48, 52, 56, 60, 64, 100, 104, 108, 112, 116, 120,
        124, 128, 132, 136, 140, 144, 149, 153, 157, 161, 165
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

    /** 逐个候选地址探活，通的那个跟跳转找登录表单、再探已知页面。阻塞调用，放 IO 线程。 */
    fun probe(context: Context): List<RouterProbe> {
        val results = mutableListOf<RouterProbe>()
        for (address in gatewayCandidates(context)) {
            val session = Session()
            val home = session.get("http://$address/")
            if (home == null) {
                results.add(RouterProbe(address, reachable = false, detail = "连不上"))
                continue
            }
            results.add(
                RouterProbe(
                    address = address,
                    reachable = true,
                    detail = home.summary(),
                    isGateway = true
                )
            )
            val form = parseLoginForm(home.body, home.url)
            results.add(
                if (form != null) RouterProbe(
                    address = "登录表单",
                    reachable = true,
                    detail = "${form.method} ${form.action} · 字段 ${form.fieldNames.joinToString("/")}"
                ) else RouterProbe(
                    address = "登录表单",
                    reachable = false,
                    detail = "跟完跳转也没找到密码框，可能不是网页登录"
                )
            )
            for (page in wlanPages.take(2)) {
                val name = page.substringAfter("nextpage=")
                val detail = session.get("http://$address$page")
                results.add(
                    RouterProbe(
                        address = name,
                        reachable = detail != null,
                        detail = detail?.summary() ?: "连不上"
                    )
                )
            }
            break // 找到网关就停，不扫别的
        }
        return results
    }

    /**
     * 一键切信道：登录（密码当场用一次）→ 打开无线设置页 → 只改信道字段
     * 提交 → 读回确认。任何一步对不上就停下说清卡在哪，不猜参数乱发。
     * 阻塞调用，放 IO 线程。channel24 / channel5 给 null 表示那频不动。
     */
    fun applyChannels(
        context: Context,
        password: String,
        channel24: Int?,
        channel5: Int?
    ): RouterApplyResult {
        if (password.isEmpty()) return RouterApplyResult(false, "先输路由器管理密码")
        if (channel24 == null && channel5 == null) {
            return RouterApplyResult(false, "还没算出推荐信道，先点信道自动优选")
        }
        if (channel24 != null && channel24 !in 1..13) {
            return RouterApplyResult(false, "2.4GHz 信道 $channel24 不对，没提交")
        }
        if (channel5 != null && channel5 !in channels5) {
            return RouterApplyResult(false, "5GHz 信道 $channel5 不对，没提交")
        }

        for (address in gatewayCandidates(context)) {
            val session = Session()
            val home = session.get("http://$address/") ?: continue
            val loginForm = parseForms(home.body, home.url)
                .firstOrNull { form -> form.fields.any { it.type == "password" } }
                ?: return RouterApplyResult(
                    false, "连上 $address 了，但没找到登录表单，没法自动切。先探查一次看结果"
                )

            val loginBody = LinkedHashMap<String, String>()
            for (field in loginForm.fields) {
                when {
                    field.type == "password" -> loginBody[field.name] = password
                    field.type == "hidden" -> loginBody[field.name] = field.value
                    field.type in setOf("text", "tel", "") &&
                        USERNAME_HINT.containsMatchIn(field.name) ->
                        // 页面预填了就用预填的；空着才按中兴常见默认 admin 填
                        loginBody[field.name] = field.value.ifBlank { "admin" }
                    field.type == "submit" && field.name.isNotBlank() &&
                        loginBody.keys.none { it == field.name } ->
                        loginBody[field.name] = field.value
                }
            }
            val afterLogin = session.submit(loginForm, loginBody)
                ?: return RouterApplyResult(false, "登录请求发出去没回音，路由器可能忙，稍后再试")
            if (parseForms(afterLogin.body, afterLogin.url)
                    .any { form -> form.fields.any { it.type == "password" } }
            ) {
                return RouterApplyResult(false, "密码不对，或者路由器拦了这次登录，没改任何设置")
            }

            for (page in wlanPages) {
                val pageUrl = "http://$address$page"
                val wlan = session.get(pageUrl) ?: continue
                for (form in parseForms(wlan.body, wlan.url)) {
                    val submission = buildChannelSubmission(form, channel24, channel5)
                        ?: continue
                    val submitted = session.submit(form, submission.body)
                        ?: return RouterApplyResult(
                            false, "信道提交后没回音，路由器可能在重启无线，等一分钟看 WiFi 回来没"
                        )
                    // 读回同一页确认真的改了，不拿提交成功当改成功
                    val readBack = session.get(pageUrl)
                    val now = readBack?.let { currentChannels(it.body, it.url) }.orEmpty()
                    val wanted = mapOf("2.4" to channel24, "5" to channel5)
                        .filterKeys { it in submission.changedBands }
                    val confirmed = wanted.all { (band, channel) -> now[band] == channel }
                    val desc = wanted.entries.joinToString("、") { (band, channel) ->
                        "${band}GHz 信道 $channel"
                    }
                    return when {
                        confirmed -> RouterApplyResult(true, "切好了：$desc。WiFi 断一下重连是正常的")
                        now.isEmpty() -> RouterApplyResult(
                            true, "已提交 $desc，但读不回确认。等 WiFi 重连后看信道变没变"
                        )
                        else -> RouterApplyResult(
                            false,
                            "提交了，但读回还是 " +
                                now.entries.joinToString("、") { "${it.key}GHz 信道 ${it.value}" } +
                                "，路由器可能没接受"
                        )
                    }
                }
            }
            return RouterApplyResult(
                false, "登录上了，但无线设置页里没找到信道选项，没敢乱提交。探查结果留着，下次接着摸"
            )
        }
        return RouterApplyResult(false, "连不上路由器。确认连着家里 WiFi 再试")
    }

    private val USERNAME_HINT = Regex("user|account|name|admin", RegexOption.IGNORE_CASE)

    /** 当前页面表单里读到的信道值，按频段 "2.4"/"5" 索引。纯函数。 */
    internal fun currentChannels(html: String, baseUrl: String): Map<String, Int> {
        val result = mutableMapOf<String, Int>()
        for (form in parseForms(html, baseUrl)) {
            for (field in form.fields) {
                val band = channelBand(field) ?: continue
                field.value.toIntOrNull()?.let { result.putIfAbsent(band, it) }
            }
        }
        return result
    }

    /**
     * 把无线设置表单变成提交体：其它字段原样带回，只换信道。
     * 找不到能改的信道字段（或推荐值不在下拉选项里）返回 null，宁可不提交。
     * 纯函数，可单测。
     */
    internal fun buildChannelSubmission(
        form: HtmlForm,
        channel24: Int?,
        channel5: Int?
    ): ChannelSubmission? {
        val wanted = mapOf("2.4" to channel24, "5" to channel5)
        val body = LinkedHashMap<String, String>()
        val changed = mutableSetOf<String>()
        for (field in form.fields) {
            if (field.name.isBlank()) continue
            val band = channelBand(field)
            val target = band?.let { wanted[it] }
            when {
                band != null && target != null -> {
                    if (field.options.isNotEmpty() &&
                        target.toString() !in field.options
                    ) return null // 路由器不提供这个信道，整单放弃
                    body[field.name] = target.toString()
                    changed.add(band)
                }
                field.type == "password" -> Unit // 设置页的密码框不回传
                field.type in setOf("checkbox", "radio") -> {
                    if (field.checked) body[field.name] = field.value.ifBlank { "on" }
                }
                field.type in setOf("submit", "button", "image", "file", "reset") -> Unit
                else -> body[field.name] = field.value
            }
        }
        if (changed.isEmpty()) return null
        // 有些固件要带上提交按钮才认这单；表单里有命名的就带第一个
        form.fields.firstOrNull { it.type == "submit" && it.name.isNotBlank() }
            ?.let { body.putIfAbsent(it.name, it.value) }
        return ChannelSubmission(body, changed)
    }

    /**
     * 判断字段是不是信道字段、属于哪频。名字带 channel/chan 且不是带宽/模式，
     * 再按名字里的 24/5 标记、下拉选项范围、当前值依次定频段。纯函数。
     */
    internal fun channelBand(field: HtmlField): String? {
        val key = (field.name + " " + field.id).lowercase()
        if (!key.contains("channel") && !key.contains("chan")) return null
        if (listOf("width", "bandwidth", "mode", "band_width", "bw").any { key.contains(it) }) {
            return null
        }
        if (field.type in setOf("hidden", "password", "submit", "button")) return null
        return when {
            key.contains("24") || key.contains("2g") || key.contains("2.4") -> "2.4"
            key.contains("5g") || key.contains("_5") || key.contains("5_") ||
                key.endsWith("5") -> "5"
            else -> {
                val numericOptions = field.options.mapNotNull { it.toIntOrNull() }
                when {
                    numericOptions.any { it >= 36 } -> "5"
                    numericOptions.isNotEmpty() && numericOptions.all { it in 0..14 } -> "2.4"
                    (field.value.toIntOrNull() ?: 0) >= 36 -> "5"
                    (field.value.toIntOrNull() ?: 0) in 1..13 -> "2.4"
                    else -> null // 定不了频段就不碰
                }
            }
        }
    }

    /**
     * 从 HTML 里找带密码框的表单，只提取结构不留值。纯函数，可单测。
     */
    fun parseLoginForm(html: String, baseUrl: String): LoginForm? {
        val form = parseForms(html, baseUrl)
            .firstOrNull { f -> f.fields.any { it.type == "password" } } ?: return null
        return LoginForm(
            action = form.action,
            method = form.method,
            fieldNames = form.fields.map { it.name }.filter { it.isNotBlank() },
            passwordField = form.fields.first { it.type == "password" }.name,
            hiddenFieldNames = form.fields
                .filter { it.type == "hidden" }
                .map { it.name }
                .filter { it.isNotBlank() }
        )
    }

    /** 解析页面全部表单（input/select/textarea）。纯函数，可单测。 */
    internal fun parseForms(html: String, baseUrl: String): List<HtmlForm> {
        val formRegex = Regex(
            "<form\\b([^>]*)>(.*?)</form>",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        return formRegex.findAll(html).map { match ->
            val formAttrs = parseAttrs(match.groupValues[1])
            val inner = match.groupValues[2]
            val rawAction = formAttrs["action"]?.trim().orEmpty()
            val action = if (rawAction.isEmpty()) baseUrl
            else runCatching { URL(URL(baseUrl), rawAction).toString() }
                .getOrDefault(rawAction)
            HtmlForm(
                action = action,
                method = (formAttrs["method"] ?: "GET").uppercase(),
                fields = parseFields(inner)
            )
        }.toList()
    }

    private fun parseFields(inner: String): List<HtmlField> {
        val fields = mutableListOf<HtmlField>()
        Regex("<input\\b([^>]*)>", RegexOption.IGNORE_CASE).findAll(inner).forEach {
            val attrs = parseAttrs(it.groupValues[1])
            val name = attrs["name"].orEmpty()
            if (name.isBlank()) return@forEach
            fields.add(
                HtmlField(
                    name = name,
                    id = attrs["id"].orEmpty(),
                    type = (attrs["type"] ?: "text").lowercase(),
                    value = attrs["value"].orEmpty(),
                    checked = Regex("\\bchecked\\b", RegexOption.IGNORE_CASE)
                        .containsMatchIn(it.groupValues[1])
                )
            )
        }
        Regex(
            "<select\\b([^>]*)>(.*?)</select>",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        ).findAll(inner).forEach { select ->
            val attrs = parseAttrs(select.groupValues[1])
            val name = attrs["name"].orEmpty()
            if (name.isBlank()) return@forEach
            val options = Regex(
                "<option\\b([^>]*)>([^<]*)",
                RegexOption.IGNORE_CASE
            ).findAll(select.groupValues[2]).map { option ->
                val optionAttrs = parseAttrs(option.groupValues[1])
                val value = optionAttrs["value"] ?: option.groupValues[2].trim()
                val selected = Regex("\\bselected\\b", RegexOption.IGNORE_CASE)
                    .containsMatchIn(option.groupValues[1])
                value to selected
            }.toList()
            fields.add(
                HtmlField(
                    name = name,
                    id = attrs["id"].orEmpty(),
                    type = "select",
                    value = options.firstOrNull { it.second }?.first
                        ?: options.firstOrNull()?.first.orEmpty(),
                    options = options.map { it.first }
                )
            )
        }
        Regex(
            "<textarea\\b([^>]*)>(.*?)</textarea>",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        ).findAll(inner).forEach {
            val attrs = parseAttrs(it.groupValues[1])
            val name = attrs["name"].orEmpty()
            if (name.isBlank()) return@forEach
            fields.add(
                HtmlField(
                    name = name,
                    id = attrs["id"].orEmpty(),
                    type = "textarea",
                    value = it.groupValues[2].trim()
                )
            )
        }
        return fields
    }

    private fun parseAttrs(text: String): Map<String, String> =
        Regex("""(\w[\w-]*)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))""")
            .findAll(text)
            .associate { match ->
                match.groupValues[1].lowercase() to
                    match.groupValues.drop(2).firstOrNull { it.isNotEmpty() }.orEmpty()
            }

    /** 表单编码。纯函数。 */
    internal fun encodeFormBody(body: Map<String, String>): String =
        body.entries.joinToString("&") { (name, value) ->
            URLEncoder.encode(name, "UTF-8") + "=" + URLEncoder.encode(value, "UTF-8")
        }

    /** 从 Set-Cookie 头取 name=value。纯函数。 */
    internal fun parseSetCookie(header: String): Pair<String, String>? {
        val first = header.substringBefore(';').trim()
        val eq = first.indexOf('=')
        if (eq <= 0) return null
        return first.substring(0, eq).trim() to first.substring(eq + 1).trim()
    }

    private data class HttpResult(
        val code: Int,
        val body: String,
        val url: String,
        val location: String = ""
    ) {
        fun summary(): String {
            val title = Regex("<title[^>]*>([^<]{1,60})</title>", RegexOption.IGNORE_CASE)
                .find(body)?.groupValues?.get(1)?.trim().orEmpty()
            return if (title.isNotEmpty()) "$code · $title" else "$code"
        }
    }

    /**
     * 一次性会话：手动跟跳转、内存 cookie、带 Referer。
     * 只跟同主机跳转，防被页面带去别处。密码和 cookie 不出这个对象。
     */
    private class Session {
        private val cookies = LinkedHashMap<String, String>()
        private var lastUrl: String = ""

        fun get(url: String): HttpResult? = request("GET", url, null)

        fun submit(form: HtmlForm, body: Map<String, String>): HttpResult? =
            if (form.method == "POST") {
                request("POST", form.action, encodeFormBody(body))
            } else {
                val separator = if (form.action.contains('?')) "&" else "?"
                request("GET", form.action + separator + encodeFormBody(body), null)
            }

        private fun request(method: String, url: String, body: String?): HttpResult? {
            var currentMethod = method
            var currentUrl = url
            var currentBody = body
            repeat(6) {
                val result = rawRequest(currentMethod, currentUrl, currentBody)
                    ?: return null
                if (result.code !in setOf(301, 302, 303, 307, 308)) return result
                val location = result.location.ifBlank { return result }
                val next = runCatching { URL(URL(currentUrl), location) }.getOrNull()
                    ?: return result
                if (next.host != URL(currentUrl).host) return result // 不跨主机跟
                if (result.code != 307 && result.code != 308) {
                    currentMethod = "GET"
                    currentBody = null
                }
                currentUrl = next.toString()
            }
            return null
        }

        private fun rawRequest(method: String, url: String, body: String?): HttpResult? {
            var connection: HttpURLConnection? = null
            return try {
                connection = URL(url).openConnection() as HttpURLConnection
                connection.connectTimeout = 4000
                connection.readTimeout = 6000
                connection.instanceFollowRedirects = false
                connection.requestMethod = method
                connection.setRequestProperty("User-Agent", "AnyFREE-WLAN")
                if (lastUrl.isNotBlank()) {
                    connection.setRequestProperty("Referer", lastUrl)
                }
                if (cookies.isNotEmpty()) {
                    connection.setRequestProperty(
                        "Cookie",
                        cookies.entries.joinToString("; ") { "${it.key}=${it.value}" }
                    )
                }
                if (body != null) {
                    val bytes = body.toByteArray(Charsets.UTF_8)
                    connection.doOutput = true
                    connection.setRequestProperty(
                        "Content-Type", "application/x-www-form-urlencoded"
                    )
                    connection.setFixedLengthStreamingMode(bytes.size)
                    connection.outputStream.use { it.write(bytes) }
                }
                val code = connection.responseCode
                connection.headerFields["Set-Cookie"]?.forEach { header ->
                    parseSetCookie(header)?.let { (name, value) -> cookies[name] = value }
                }
                val text = runCatching {
                    val stream = if (code in 200..399) connection.inputStream
                    else connection.errorStream
                    stream?.bufferedReader(Charsets.UTF_8)?.use { reader ->
                        val buffer = CharArray(256 * 1024)
                        val read = reader.read(buffer)
                        if (read <= 0) "" else String(buffer, 0, read)
                    }
                }.getOrNull().orEmpty()
                lastUrl = url
                HttpResult(
                    code, text, url,
                    connection.getHeaderField("Location").orEmpty()
                )
            } catch (_: Exception) {
                null
            } finally {
                connection?.disconnect()
            }
        }
    }
}
