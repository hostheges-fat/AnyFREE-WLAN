package com.anyfree.core
import org.junit.Assert.*
import org.junit.Test
class FilterEngineTest {
    private val e = FilterEngine(listOf(
        "||tanx.com^", "||taobao.com/ad/", "@@||g.alicdn.com^",
        "||ad.qq.com^\$important", "! comment"))
    @Test fun domainAndPath() {
        assertEquals(Decision.BLOCK, e.decide("x.tanx.com").decision)
        assertEquals(Decision.BLOCK, e.decide("www.taobao.com", "/ad/banner").decision)
        assertEquals(Decision.ALLOW, e.decide("www.taobao.com", "/item/1").decision)
        assertEquals(Decision.ALLOW, e.decide("g.alicdn.com").decision)
        assertEquals(Decision.BLOCK, e.decide("ad.qq.com").decision)
    }
    @Test fun specificityWins() {
        val e2 = FilterEngine(listOf(
            "@@||images.pinduoduo.com^\$important",
            "||images.pinduoduo.com/marketing_api",
            "@@||amap.com^\$important",
            "||optimus-ads.amap.com^"))
        // 商品图放行，营销路径仍拦
        assertEquals(Decision.ALLOW, e2.decide("images.pinduoduo.com", "/goods/1.jpg").decision)
        assertEquals(Decision.BLOCK, e2.decide("images.pinduoduo.com", "/marketing_api/x").decision)
        // 地图放行，广告子域仍拦
        assertEquals(Decision.ALLOW, e2.decide("m5.amap.com").decision)
        assertEquals(Decision.BLOCK, e2.decide("optimus-ads.amap.com").decision)
    }
    @Test fun longestMatch() {
        val d = DomainIndex(listOf("amap.com", "optimus-ads.amap.com"))
        assertEquals("optimus-ads.amap.com".length, d.longestMatch("optimus-ads.amap.com"))
        assertEquals("amap.com".length, d.longestMatch("m5.amap.com"))
        assertEquals(0, d.longestMatch("baidu.com"))
    }
    @Test fun pinnedNeverDecrypt() {
        assertEquals(Decision.TUNNEL_ONLY, e.decide("mapi.alipay.com").decision)
    }
    @Test fun domainIndex() {
        val d = DomainIndex(listOf("doubleclick.net", "tanx.com"))
        assertTrue(d.contains("a.b.doubleclick.net")); assertFalse(d.contains("baidu.com"))
    }
}
