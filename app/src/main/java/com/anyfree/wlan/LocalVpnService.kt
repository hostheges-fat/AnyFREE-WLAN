package com.anyfree.wlan

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.Executors

/**
 * 本地通道：只接管 DNS 查询，广告拦截、直连分流、抓包共用这一条。
 *
 * 做法：把系统 DNS 指向通道内的 10.8.0.1，只路由这一个地址，
 * 其他流量不进通道，速度不受影响。查询逐条过规则：
 * 命中广告名单回 NXDOMAIN；直连名单走直连 DNS；其余走上游 DNS。
 *
 * WireGuard 真内核在 WireGuardEngine，两个通道互斥（安卓只能开一个 VPN）。
 * OpenVPN 内核还没接。
 */
class LocalVpnService : VpnService() {

    private var tunnel: ParcelFileDescriptor? = null
    @Volatile
    private var running = false
    private val workers = Executors.newFixedThreadPool(4)
    private var readerThread: Thread? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            // 用户主动关：清掉恢复记录，开机不再自己开起来
            EnginePrefs.clearLastEngineIf(this, LastEngine.LOCAL)
            stopTunnel()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        startForegroundWithNotice()
        if (running) return START_STICKY
        TunnelState.setStatus(EngineStatus.STARTING)
        val established = try {
            Builder()
                .setSession("AnyFREE：WLAN")
                .setMtu(1500)
                .addAddress("10.8.0.2", 32)
                .addDnsServer("10.8.0.1")
                .addRoute("10.8.0.1", 32)
                .apply {
                    // 自己的流量不进通道，防回环
                    runCatching { addDisallowedApplication(packageName) }
                }
                .establish()
        } catch (e: Exception) {
            null
        }
        if (established == null) {
            EnginePrefs.clearLastEngineIf(this, LastEngine.LOCAL)
            TunnelState.setStatus(EngineStatus.FAILED, "通道没开起来，确认已授权")
            stopSelf()
            return START_NOT_STICKY
        }
        tunnel = established
        running = true
        EnginePrefs.setLastEngine(this, LastEngine.LOCAL)
        TunnelState.setStatus(EngineStatus.RUNNING)
        readerThread = Thread({ readLoop(established) }, "anyfree-tunnel").apply {
            isDaemon = true
            start()
        }
        return START_STICKY
    }

    override fun onRevoke() {
        // 被其他 VPN 顶掉或授权被收回：不再自动恢复，免得和新 VPN 抢
        EnginePrefs.clearLastEngineIf(this, LastEngine.LOCAL)
        stopTunnel()
        super.onRevoke()
    }

    override fun onDestroy() {
        stopTunnel()
        workers.shutdownNow()
        super.onDestroy()
    }

    private fun stopTunnel() {
        running = false
        runCatching { tunnel?.close() }
        tunnel = null
        if (TunnelState.status.value == EngineStatus.RUNNING ||
            TunnelState.status.value == EngineStatus.STARTING
        ) {
            TunnelState.setStatus(EngineStatus.STOPPED)
        }
    }

    private fun readLoop(fd: ParcelFileDescriptor) {
        val input = FileInputStream(fd.fileDescriptor)
        val output = FileOutputStream(fd.fileDescriptor)
        val buffer = ByteArray(32767)
        val writeLock = Any()
        while (running) {
            val length = try {
                input.read(buffer)
            } catch (_: Exception) {
                break
            }
            if (length <= 0) continue
            val packet = buffer.copyOf(length)
            val query = DnsPacket.parseQuery(packet, length) ?: continue
            workers.execute {
                val response = handleQuery(query) ?: return@execute
                val wrapped = DnsPacket.wrapResponse(query, response)
                synchronized(writeLock) {
                    runCatching { output.write(wrapped) }
                }
            }
        }
        if (running) {
            running = false
            EnginePrefs.clearLastEngineIf(this, LastEngine.LOCAL)
            TunnelState.setStatus(EngineStatus.FAILED, "通道断了，重新开启")
        }
    }

    /** 返回要回给系统的 DNS 应答字节，null 表示不回（系统会重试）。 */
    private fun handleQuery(query: DnsPacket.Query): ByteArray? {
        val capture = EnginePrefs.captureEnabled(this)
        val adBlock = EnginePrefs.adBlockEnabled(this)
        val direct = DirectRules.isDirect(query.host)
        val started = System.nanoTime()

        if (adBlock && AdBlock.isBlocked(this, query.host)) {
            TunnelState.addEntry(
                CaptureEntry(
                    System.currentTimeMillis(), query.host,
                    query.qtypeLabel, "已拦截", "本地规则"
                ),
                keepInList = capture
            )
            return DnsPacket.nxDomainResponse(query.dnsPayload)
        }

        // Watt 选路：直连域名 A 查询命中优选 IP 缓存就直接应答；
        // 没命中先照常转发，同时后台测速，下次查询就走最快的 IP。
        if (direct && query.qtype == 1) {
            val bestIp = WattRoute.cachedIp(query.host)
            if (bestIp != null) {
                val synthesized = DnsPacket.aRecordResponse(query.dnsPayload, bestIp)
                if (synthesized != null) {
                    TunnelState.addEntry(
                        CaptureEntry(
                            System.currentTimeMillis(), query.host, query.qtypeLabel,
                            "优选", "优选 IP",
                            latencyMs = elapsedMs(started),
                            answers = listOf(bestIp)
                        ),
                        keepInList = capture
                    )
                    return synthesized
                }
            } else {
                WattRoute.refreshAsync(query.host)
            }
        }

        val upstream = resolveUpstream(direct)
        val response = forward(query.dnsPayload, upstream)
        TunnelState.addEntry(
            CaptureEntry(
                System.currentTimeMillis(), query.host, query.qtypeLabel,
                when {
                    response == null -> "失败"
                    direct -> "直连"
                    else -> "放行"
                },
                upstream,
                latencyMs = elapsedMs(started),
                answers = response?.let { DnsPacket.parseAnswers(it) }.orEmpty()
            ),
            keepInList = capture
        )
        return response
    }

    private fun elapsedMs(startedNanos: Long): Int =
        ((System.nanoTime() - startedNanos) / 1_000_000).toInt().coerceAtLeast(0)

    private fun resolveUpstream(direct: Boolean): String {
        if (direct) return "223.5.5.5"
        if (EnginePrefs.modeIsVpn(this)) {
            // 本地通道单独跑时，若选了配置就借它的 DNS；没有就用默认上游
            val selected = VpnConfigStore.selected(this)
            val config = VpnConfigStore.list(this).firstOrNull { it.fileName == selected }
            val dns = config?.dns?.split(",", " ")?.firstOrNull { it.isNotBlank() }
            if (!dns.isNullOrBlank()) return dns.trim()
        }
        return EnginePrefs.upstreamDns(this)
    }

    private fun forward(payload: ByteArray, upstream: String): ByteArray? {
        return try {
            DatagramSocket().use { socket ->
                protect(socket)
                socket.soTimeout = 3000
                val address = InetAddress.getByName(upstream)
                socket.send(DatagramPacket(payload, payload.size, address, 53))
                val buf = ByteArray(4096)
                val reply = DatagramPacket(buf, buf.size)
                socket.receive(reply)
                buf.copyOf(reply.length)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun startForegroundWithNotice() {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager?.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID, "本地通道", NotificationManager.IMPORTANCE_LOW
                )
            )
        }
        val openIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this, 1,
            Intent(this, LocalVpnService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val notification: Notification = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("AnyFREE：WLAN")
            .setContentText("拦截和直连正在工作")
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentIntent(openIntent)
            .addAction(
                Notification.Action.Builder(null, "关闭", stopIntent).build()
            )
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTICE_ID, notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTICE_ID, notification)
        }
    }

    companion object {
        private const val CHANNEL_ID = "anyfree_tunnel"
        private const val NOTICE_ID = 1
        const val ACTION_STOP = "com.anyfree.wlan.STOP_TUNNEL"

        fun start(context: Context) {
            // 只能开一个 VPN：先关三合一和 WireGuard 单独引擎
            SingBoxEngine.stop(context)
            WireGuardEngine.stop(context)
            // 前台服务启动：开机恢复、后台恢复都靠它，普通 startService 后台会被系统拦
            context.startForegroundService(Intent(context, LocalVpnService::class.java))
        }

        fun stop(context: Context) {
            // 没在跑就不发：后台发普通 startService 会被系统抛异常，
            // WireGuard 切换时无条件关本地通道正是这个场景
            val status = TunnelState.status.value
            if (status != EngineStatus.RUNNING && status != EngineStatus.STARTING) return
            runCatching {
                context.startService(
                    Intent(context, LocalVpnService::class.java).setAction(ACTION_STOP)
                )
            }
        }
    }
}
