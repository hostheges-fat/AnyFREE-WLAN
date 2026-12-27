package com.anyfree.wlan

import android.content.Context
import com.anyfree.core.Decision
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import javax.net.ssl.SSLSocketFactory

/**
 * 本地 MITM 代理骨架（127.0.0.1:8899）。
 * CONNECT 到固定/支付域名：盲隧道不解密。其他域名：用本地 CA 叶子证书
 * 解密一层，按 core 规则匹配 URL 路径，命中回 204，不命中转发源站。
 * 未接 TUN 分流（需 tun2socks 把流量引进来），当前可手动设 WiFi 代理验证。
 */
object MitmProxy {
    const val PORT = 8899
    val running = MutableStateFlow(false)
    val blockedCount = MutableStateFlow(0)
    val lastEvent = MutableStateFlow("")
    @Volatile private var server: ServerSocket? = null
    private val pool = Executors.newCachedThreadPool()

    fun start(context: Context) {
        if (running.value) return
        val app = context.applicationContext
        pool.execute {
            runCatching {
                val ss = ServerSocket(PORT, 50, java.net.InetAddress.getByName("127.0.0.1"))
                server = ss; running.value = true
                lastEvent.value = "代理已开 127.0.0.1:$PORT"
                while (!ss.isClosed) {
                    val client = runCatching { ss.accept() }.getOrNull() ?: break
                    pool.execute { handle(app, client) }
                }
            }.onFailure { lastEvent.value = "代理开不了：${it.message}" }
            running.value = false
        }
    }

    fun stop() { runCatching { server?.close() }; server = null; running.value = false }

    private fun handle(context: Context, client: Socket) {
        client.use { c ->
            val reader = BufferedReader(InputStreamReader(c.getInputStream()))
            val line = reader.readLine() ?: return
            val parts = line.split(" "); if (parts.size < 2) return
            // 读完请求头
            while (true) { val h = reader.readLine(); if (h.isNullOrEmpty()) break }
            if (parts[0] == "CONNECT") {
                val hostPort = parts[1]; val host = hostPort.substringBefore(':')
                val port = hostPort.substringAfter(':', "443").toIntOrNull() ?: 443
                val decision = HttpsFilter.rules(context).decide(host)
                when {
                    decision.decision == Decision.BLOCK -> {
                        blockedCount.value++; lastEvent.value = "已拦截 $host"
                        c.getOutputStream().write("HTTP/1.1 403 Blocked\r\n\r\n".toByteArray())
                    }
                    decision.decision == Decision.TUNNEL_ONLY ->
                        tunnel(c, host, port) // 固定/支付：不解密
                    else -> intercept(context, c, host, port)
                }
            } else {
                // 明文 HTTP：按 URL 规则
                val url = parts[1]
                val host = runCatching { java.net.URI(url).host }.getOrNull() ?: return
                val path = runCatching { java.net.URI(url).path }.getOrNull() ?: "/"
                if (HttpsFilter.rules(context).decide(host, path).decision == Decision.BLOCK) {
                    blockedCount.value++; lastEvent.value = "已拦截 $host$path"
                    c.getOutputStream().write(
                        "HTTP/1.1 204 No Content\r\nContent-Length: 0\r\n\r\n".toByteArray())
                } else lastEvent.value = "明文转发未接：$host"
            }
        }
    }

    private fun tunnel(client: Socket, host: String, port: Int) {
        Socket(host, port).use { upstream ->
            client.getOutputStream().write("HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray())
            client.getOutputStream().flush()
            val t = Thread { relay(upstream.getInputStream(), client.getOutputStream()) }
            t.isDaemon = true; t.start()
            relay(client.getInputStream(), upstream.getOutputStream())
        }
    }

    private fun intercept(context: Context, client: Socket, host: String, port: Int) {
        val ctx = HttpsFilter.sslContextFor(context, host)
        if (ctx == null) { tunnel(client, host, port); return }
        client.getOutputStream().write("HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray())
        client.getOutputStream().flush()
        val tls = ctx.socketFactory.createSocket(client, host, port, true) as javax.net.ssl.SSLSocket
        tls.useClientMode = false // 服务端模式：用本地 CA 叶子证书应答
        runCatching { tls.startHandshake() }.onFailure {
            // 对方不信任用户 CA / 固定：如实记录，连接已断无法回退
            lastEvent.value = "$host 不信任证书，拦不了（已放行名单外）"; return
        }
        val reader = BufferedReader(InputStreamReader(tls.inputStream))
        val reqLine = reader.readLine() ?: return
        val headers = StringBuilder()
        while (true) { val h = reader.readLine(); if (h.isNullOrEmpty()) break; headers.append(h).append("\r\n") }
        val path = reqLine.split(" ").getOrNull(1) ?: "/"
        if (HttpsFilter.rules(context).decide(host, path).decision == Decision.BLOCK) {
            blockedCount.value++; lastEvent.value = "已拦截 $host$path"
            tls.outputStream.write("HTTP/1.1 204 No Content\r\nContent-Length: 0\r\n\r\n".toByteArray())
            tls.outputStream.flush(); return
        }
        // 转发源站（骨架：只转发请求行+头，不处理请求体分块细节）
        val upstream = SSLSocketFactory.getDefault().createSocket(host, port) as javax.net.ssl.SSLSocket
        upstream.use { up ->
            up.outputStream.write("$reqLine\r\n$headers\r\n".toByteArray()); up.outputStream.flush()
            relay(up.inputStream, tls.outputStream)
        }
    }

    private fun relay(input: InputStream, output: OutputStream) {
        runCatching {
            val buf = ByteArray(16384)
            while (true) { val n = input.read(buf); if (n < 0) break; output.write(buf, 0, n); output.flush() }
        }
    }
}
