package com.anyfree.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SingBoxConfigTest {

    private val conf = """
        [Interface]
        PrivateKey = TESTPRIVATEKEY=
        Address = 10.2.0.2/32, fd00::2/128
        DNS = 10.2.0.1
        MTU = 1280
        [Peer]
        PublicKey = TESTPUBLICKEY=
        PresharedKey = TESTPSK=
        Endpoint = jp.example.com:51820
        AllowedIPs = 0.0.0.0/0, ::/0
        PersistentKeepalive = 25
    """.trimIndent()

    @Test
    fun parseWireGuardConf() {
        val wg = parseWgParams(conf)
        assertNotNull(wg)
        wg!!
        assertEquals(listOf("10.2.0.2/32", "fd00::2/128"), wg.addresses)
        assertEquals(1, wg.peers.size)
        assertEquals("jp.example.com", wg.peers[0].address)
        assertEquals(51820, wg.peers[0].port)
        assertEquals("TESTPSK=", wg.peers[0].preSharedKey)
    }

    @Test
    fun parseRejectsIncomplete() {
        assertNull(parseWgParams("[Interface]\nAddress = 10.0.0.2/32\n"))
        assertNull(parseWgParams(""))
    }

    @Test
    fun generateHasSplitAndBlock() {
        val wg = parseWgParams(conf)!!
        val json = SingBoxConfig.generate(
            wg,
            SingBoxOptions(localAdDomains = listOf("tanx.com", "gdt.qq.com"))
        )
        // 分流：内地直连、其余 WG
        assertTrue(json.contains("\"geosite-cn\""))
        assertTrue(json.contains("\"geoip-cn\""))
        assertTrue(json.contains("\"final\": \"wg-out\""))
        // 拦截：规则集 + 本地域名，DNS 和路由两层
        assertTrue(json.contains("geosite-category-ads-all"))
        assertTrue(json.contains("\"tanx.com\""))
        // WG endpoint 形态（1.11+）
        assertTrue(json.contains("\"endpoints\""))
        assertTrue(json.contains("\"type\": \"wireguard\""))
        assertTrue(json.contains("\"detour\": \"direct\""))
    }

    @Test
    fun adBlockOffOmitsRules() {
        val wg = parseWgParams(conf)!!
        val json = SingBoxConfig.generate(wg, SingBoxOptions(adBlock = false))
        assertFalse(json.contains("geosite-ads"))
        assertFalse(json.contains("\"reject\""))
    }
}
