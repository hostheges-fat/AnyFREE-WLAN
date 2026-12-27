package com.anyfree.wlan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DnsAndRouteTest {

    @Test
    fun buildQueryRoundTrips() {
        val query = DnsPacket.buildQuery("api.github.com", 1, 0x1234)
        val parsed = DnsPacket.parseQuestion(query)
        assertEquals("api.github.com" to 1, parsed)
    }

    @Test
    fun aRecordResponseParsesBack() {
        val query = DnsPacket.buildQuery("github.com", 1, 7)
        val response = DnsPacket.aRecordResponse(query, "140.82.112.4")
        assertNotNull(response)
        assertEquals(listOf("140.82.112.4"), DnsPacket.parseAnswers(response!!))
    }

    @Test
    fun aRecordResponseRejectsBadIp() {
        val query = DnsPacket.buildQuery("github.com", 1, 7)
        assertNull(DnsPacket.aRecordResponse(query, "999.1.1.1"))
        assertNull(DnsPacket.aRecordResponse(query, "not-an-ip"))
    }

    @Test
    fun scoreHistoryDropsOldAndBadPoints() {
        val now = 100L * 24 * 3600 * 1000
        val text = ScoreHistory.encode(
            listOf(
                ScoreHistory.Point(now - 25L * 3600 * 1000, 50),
                ScoreHistory.Point(now - 3600 * 1000, 80),
                ScoreHistory.Point(now, 120)
            ), now
        )
        val points = ScoreHistory.decode("$text,junk,1:x", now)
        assertEquals(2, points.size)
        assertEquals(80, points[0].score)
        assertEquals(100, points[1].score)
    }

    @Test
    fun publicIpCheckRejectsPrivate() {
        assertTrue(WattRoute.isPublicIpv4("140.82.112.4"))
        assertFalse(WattRoute.isPublicIpv4("192.168.5.1"))
        assertFalse(WattRoute.isPublicIpv4("10.8.0.1"))
        assertFalse(WattRoute.isPublicIpv4("172.20.0.1"))
        assertFalse(WattRoute.isPublicIpv4("127.0.0.1"))
        assertFalse(WattRoute.isPublicIpv4("224.0.0.1"))
    }

    @Test
    fun publicIpCheckRejectsReserved() {
        assertFalse(WattRoute.isPublicIpv4("100.64.0.1"))    // CGNAT
        assertFalse(WattRoute.isPublicIpv4("100.127.255.1"))
        assertTrue(WattRoute.isPublicIpv4("100.128.0.1"))   // CGNAT 之外是公网
        assertFalse(WattRoute.isPublicIpv4("192.0.2.1"))    // TEST-NET
        assertFalse(WattRoute.isPublicIpv4("198.51.100.1"))
        assertFalse(WattRoute.isPublicIpv4("203.0.113.1"))
        assertFalse(WattRoute.isPublicIpv4("198.18.0.1"))   // 基准测试
        assertFalse(WattRoute.isPublicIpv4("169.254.1.1"))
        assertFalse(WattRoute.isPublicIpv4("255.255.255.255"))
        assertFalse(WattRoute.isPublicIpv4("010.0.0.1"))    // 前导零
        assertFalse(WattRoute.isPublicIpv4("+140.82.112.4"))
        assertFalse(WattRoute.isPublicIpv4("140.82.112"))
        assertFalse(WattRoute.isPublicIpv4("140.82.112.999"))
    }

    @Test
    fun pickFastestChoosesLowestLatency() {
        val latencies = mapOf("1.1.1.1" to 80, "2.2.2.2" to 30, "3.3.3.3" to null)
        val best = WattRoute.pickFastest(
            "github.com",
            mapOf("1.1.1.1" to "223.5.5.5", "2.2.2.2" to "119.29.29.29", "3.3.3.3" to "114.114.114.114")
        ) { latencies[it] }
        assertEquals("2.2.2.2", best?.ip)
        assertEquals(30, best?.latencyMs)
        assertEquals("119.29.29.29", best?.dnsServer)
    }

    @Test
    fun pickFastestAllFailReturnsNull() {
        assertNull(WattRoute.pickFastest("github.com", mapOf("1.1.1.1" to "223.5.5.5")) { null })
        assertNull(WattRoute.pickFastest("github.com", emptyMap()) { 1 })
    }
}
