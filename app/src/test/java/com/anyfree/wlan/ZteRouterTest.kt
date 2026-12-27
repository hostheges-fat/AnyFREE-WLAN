package com.anyfree.wlan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

class ZteRouterTest {

    @Test
    fun parsesLoginFormStructureWithoutValues() {
        val html = """
            <form action="/login.lua" method="post">
              <input type="hidden" name="token" value="secret-token-value">
              <input type="text" name="username">
              <input type="password" name="password">
              <input type="submit" value="登录">
            </form>
        """.trimIndent()
        val form = ZteRouter.parseLoginForm(html, "http://192.168.5.1/")
        assertEquals("http://192.168.5.1/login.lua", form?.action)
        assertEquals("POST", form?.method)
        assertEquals("password", form?.passwordField)
        assertEquals(listOf("token", "username", "password"), form?.fieldNames)
        assertEquals(listOf("token"), form?.hiddenFieldNames)
    }

    @Test
    fun skipsFormsWithoutPasswordAndDefaultsAction() {
        val html = """
            <form action="/search"><input type="text" name="q"></form>
            <form><input name='pwd' type='password'></form>
        """.trimIndent()
        val form = ZteRouter.parseLoginForm(html, "http://zte.home/")
        assertEquals("http://zte.home/", form?.action)
        assertEquals("GET", form?.method)
        assertEquals("pwd", form?.passwordField)
    }

    @Test
    fun noPasswordFormReturnsNull() {
        assertNull(
            ZteRouter.parseLoginForm(
                "<html><title>路由器</title><p>请用 App 登录</p></html>",
                "http://192.168.5.1/"
            )
        )
    }

    private val wlanHtml = """
        <form action="/getpage.lua?pid=1005" method="post">
          <input type="hidden" name="session_token" value="tok123">
          <input type="text" name="ssid_24" value="HomeWiFi">
          <select name="channel_24">
            <option value="0">自动</option>
            <option value="1">1</option>
            <option value="6" selected>6</option>
            <option value="11">11</option>
          </select>
          <select name="channel_5g">
            <option value="36">36</option>
            <option value="44" selected>44</option>
            <option value="149">149</option>
          </select>
          <select name="ChannelBandWidth_5g">
            <option value="20">20MHz</option>
            <option value="80" selected>80MHz</option>
          </select>
          <input type="checkbox" name="wlan_enable" value="1" checked>
          <input type="checkbox" name="guest_enable" value="1">
          <input type="password" name="wpa_key" value="should-not-resend">
          <input type="submit" name="apply" value="保存">
        </form>
    """.trimIndent()

    @Test
    fun channelSubmissionOnlyChangesChannels() {
        val form = ZteRouter.parseForms(wlanHtml, "http://192.168.5.1/").single()
        val submission = ZteRouter.buildChannelSubmission(form, 11, 149)!!
        assertEquals(setOf("2.4", "5"), submission.changedBands)
        assertEquals("11", submission.body["channel_24"])
        assertEquals("149", submission.body["channel_5g"])
        // 其它设置原样带回，带宽不被当信道改，未勾选不带，密码框不回传
        assertEquals("tok123", submission.body["session_token"])
        assertEquals("HomeWiFi", submission.body["ssid_24"])
        assertEquals("80", submission.body["ChannelBandWidth_5g"])
        assertEquals("1", submission.body["wlan_enable"])
        assertFalse(submission.body.containsKey("guest_enable"))
        assertFalse(submission.body.containsKey("wpa_key"))
        assertEquals("保存", submission.body["apply"])
    }

    @Test
    fun channelNotOfferedByRouterRefusesWholeSubmission() {
        val form = ZteRouter.parseForms(wlanHtml, "http://192.168.5.1/").single()
        // 路由器下拉里没有 13 / 161，整单放弃，不发半截
        assertNull(ZteRouter.buildChannelSubmission(form, 13, null))
        assertNull(ZteRouter.buildChannelSubmission(form, null, 161))
    }

    @Test
    fun bandDetectedFromOptionsWhenNameHasNoBandMark() {
        val html = """
            <form method="post" action="/wlan">
              <select name="channel"><option value="1">1</option>
                <option value="6" selected>6</option><option value="11">11</option></select>
              <select name="channel_ext"><option value="36">36</option>
                <option value="149" selected>149</option></select>
            </form>
        """.trimIndent()
        val form = ZteRouter.parseForms(html, "http://192.168.5.1/").single()
        val submission = ZteRouter.buildChannelSubmission(form, 1, 36)!!
        assertEquals("1", submission.body["channel"])
        assertEquals("36", submission.body["channel_ext"])
        assertEquals(
            mapOf("2.4" to 6, "5" to 149),
            ZteRouter.currentChannels(html, "http://192.168.5.1/")
        )
    }

    @Test
    fun formWithoutChannelFieldsReturnsNull() {
        val html = """<form method="post" action="/x">
            <input type="text" name="ssid" value="a"></form>"""
        val form = ZteRouter.parseForms(html, "http://192.168.5.1/").single()
        assertNull(ZteRouter.buildChannelSubmission(form, 6, 44))
    }

    @Test
    fun encodeAndCookieParsing() {
        assertEquals(
            "a=1&b=%E4%BF%A1%E9%81%93",
            ZteRouter.encodeFormBody(mapOf("a" to "1", "b" to "信道"))
        )
        assertEquals(
            "sid" to "abc",
            ZteRouter.parseSetCookie("sid=abc; Path=/; HttpOnly")
        )
        assertNull(ZteRouter.parseSetCookie("no-equals-here"))
        assertTrue(ZteRouter.encodeFormBody(emptyMap()).isEmpty())
    }
}
