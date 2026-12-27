package com.anyfree.core

/** 排序域名表二分后缀匹配。66 万条也快，安卓/桌面共用。 */
class DomainIndex(domains: Collection<String>) {
    private val sorted: Array<String> = domains.map { it.trim().trimEnd('.').lowercase() }
        .filter { it.isNotEmpty() }.distinct().sorted().toTypedArray()
    val size: Int get() = sorted.size
    fun contains(host: String): Boolean = longestMatch(host) > 0
    /** 命中的最长后缀长度，0=未命中。拦截/放行冲突时更具体的赢。 */
    fun longestMatch(host: String): Int {
        var cur = host.trim().trimEnd('.').lowercase()
        while (cur.contains('.')) {
            if (sorted.binarySearch(cur) >= 0) return cur.length
            cur = cur.substring(cur.indexOf('.') + 1)
        }
        return 0
    }
}

enum class Decision { BLOCK, ALLOW, TUNNEL_ONLY }

data class FilterResult(val decision: Decision, val rule: String?, val reason: String)

/**
 * AdGuard 语法子集：||域名^、||域名/路径、@@例外、$important。
 * 只做网络规则，不做元素隐藏（那需要改页面，App 内无意义）。
 */
class FilterEngine(ruleLines: List<String>) {
    data class Rule(val raw: String, val exception: Boolean, val important: Boolean,
                    val host: String, val pathPrefix: String?)
    val rules: List<Rule> = ruleLines.mapNotNull { parse(it) }
    val ruleCount: Int get() = rules.size

    fun decide(host: String, path: String = "/"): FilterResult {
        val h = host.trim().trimEnd('.').lowercase()
        if (PinningRegistry.isPinnedHost(h))
            return FilterResult(Decision.TUNNEL_ONLY, null, "证书固定，不解密，只走 DNS 拦截")
        // 更具体的规则赢：路径规则 > 整域规则，长域名 > 父域名；
        // $important 只在具体程度相同时压过对方。
        // 例：@@images.pinduoduo.com 放行商品图，但 /marketing_api 路径仍拦；
        // @@amap.com 放行地图，但 optimus-ads.amap.com 仍拦。
        fun score(r: Rule) = r.host.length + (r.pathPrefix?.length ?: 0) * 2
        var best: Rule? = null
        for (r in rules) {
            if (!hostMatches(r.host, h)) continue
            if (r.pathPrefix != null && !path.startsWith(r.pathPrefix)) continue
            val b = best
            if (b == null || score(r) > score(b) ||
                (score(r) == score(b) && r.important && !b.important)) best = r
        }
        val r = best ?: return FilterResult(Decision.ALLOW, null, "未命中")
        return if (r.exception) FilterResult(Decision.ALLOW, r.raw, "例外规则")
        else FilterResult(Decision.BLOCK, r.raw, "广告/追踪规则")
    }
    private fun hostMatches(ruleHost: String, host: String) =
        host == ruleHost || host.endsWith(".$ruleHost")
    companion object {
        fun parse(line: String): Rule? {
            var s = line.trim()
            if (s.isEmpty() || s.startsWith("!") || s.startsWith("#") || s.startsWith("[")) return null
            val exception = s.startsWith("@@"); if (exception) s = s.removePrefix("@@")
            if (!s.startsWith("||")) return null
            s = s.removePrefix("||")
            val important = s.contains("\$important")
            s = s.substringBefore('$').removeSuffix("^")
            val slash = s.indexOf('/')
            val host = if (slash < 0) s else s.substring(0, slash)
            val path = if (slash < 0) null else s.substring(slash).removeSuffix("*")
            if (host.isEmpty() || !host.contains('.')) return null
            return Rule(line.trim(), exception, important, host.lowercase(), path)
        }
    }
}

/**
 * 证书固定 / 不信任用户 CA 的主流 App 与域名：HTTPS 解密对它们无效，
 * 硬解只会断网。策略：不解密（盲隧道），靠 DNS 域名拦截 + 路径规则对
 * 浏览器/未固定 App 生效。界面必须如实标注，不能装能拦。
 */
object PinningRegistry {
    val pinnedApps = mapOf(
        "com.eg.android.AlipayGphone" to "支付宝",
        "com.taobao.taobao" to "淘宝",
        "com.tmall.wireless" to "天猫",
        "com.tencent.mm" to "微信",
        "com.tencent.mobileqq" to "QQ",
        "com.jingdong.app.mall" to "京东",
        "com.ss.android.ugc.aweme" to "抖音",
        "com.sina.weibo" to "微博",
        "tv.danmaku.bili" to "哔哩哔哩",
        "com.xingin.xhs" to "小红书",
        "com.xunmeng.pinduoduo" to "拼多多",
        "com.coolapk.market" to "酷安",
        "cn.com.yunma.school.app" to "易校园",
        "com.autonavi.minimap" to "高德地图",
        "com.baidu.BaiduMap" to "百度地图",
        "com.tencent.map" to "腾讯地图",
        "com.smile.gifmaker" to "快手",
        "com.twitter.android" to "X",
    )
    // 支付/登录核心域名永不解密，防断支付
    private val neverDecrypt = DomainIndex(listOf(
        "alipay.com", "alipayobjects.com", "tenpay.com", "wechatpay.cn",
        "unionpay.com", "95516.com", "icbc.com.cn", "ccb.com", "abchina.com",
        "boc.cn", "bankcomm.com", "cmbchina.com", "psbc.com",
    ))
    fun isPinnedHost(host: String): Boolean = neverDecrypt.contains(host)
    fun labelForPackage(pkg: String): String? = pinnedApps[pkg]
}
