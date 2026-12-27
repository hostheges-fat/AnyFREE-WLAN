package com.anyfree.wlan

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

/** 一次选路结果：这个域名现在走哪个 IP，实测多快。 */
data class RouteResult(
    val host: String,
    val ip: String,
    val latencyMs: Int,
    val dnsServer: String,
    val checkedAtMs: Long
)

/**
 * Watt 式直连选路：同一域名向多家 DNS 问候选 IP，
 * 逐个 TCP 连 443 测速，选最快的缓存 10 分钟。
 * 本地通道命中缓存时直接用优选 IP 应答，不再等上游 DNS。
 * 只对直连名单域名生效；私网/保留地址一律不选，防 DNS 劫持回指内网。
 */
object WattRoute {
    private const val CACHE_TTL_MS = 10 * 60 * 1000L
    private const val DNS_TIMEOUT_MS = 1500
    private const val CONNECT_TIMEOUT_MS = 1200

    /** 候选 DNS：阿里、腾讯、114。只问 A 记录拿候选 IP。 */
    val dnsServers = listOf("223.5.5.5", "223.6.6.6", "119.29.29.29", "114.114.114.114")

    /** 界面上一键测速的代表域名，都是直连名单里的 HTTPS 站点。 */
    val probeTargets = listOf(
        "github.com", "api.github.com", "raw.githubusercontent.com",
        "objects.githubusercontent.com", "store.steampowered.com",
        "steamcommunity.com", "cdn.steamstatic.com"
    )

    /** 候选 IP 上限：再多也只是连一堆慢的，截断保速度。 */
    private const val MAX_CANDIDATES = 12

    private val cache = ConcurrentHashMap<String, RouteResult>()
    private val inFlight = ConcurrentHashMap.newKeySet<String>()
    private val executor = Executors.newFixedThreadPool(4)

    // probe 内部并行问 DNS / 连 IP 用单独的池：probe 本身跑在 executor 上，
    // 再往同一个固定池塞子任务并阻塞等结果会把池占满死锁。
    private val probeExecutor = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "watt-probe").apply { isDaemon = true }
    }

    private val _results = MutableStateFlow<List<RouteResult>>(emptyList())
    val results: StateFlow<List<RouteResult>> = _results.asStateFlow()

    private val _probing = MutableStateFlow(false)
    val probing: StateFlow<Boolean> = _probing.asStateFlow()

    /** 缓存里新鲜的优选 IP，没有或过期返回 null。 */
    fun cachedIp(host: String): String? {
        val result = cache[host.lowercase()] ?: return null
        if (System.currentTimeMillis() - result.checkedAtMs > CACHE_TTL_MS) return null
        return result.ip
    }

    /** 后台刷新一个域名，不阻塞当前 DNS 查询。 */
    fun refreshAsync(host: String) {
        val key = host.lowercase()
        if (!inFlight.add(key)) return
        executor.execute {
            try {
                probe(key)?.let { publish(it) }
            } finally {
                inFlight.remove(key)
            }
        }
    }

    /** 界面一键测速：代表域名并行测，结果实时进 [results]。 */
    fun probeAllAsync(onDone: () -> Unit = {}) {
        if (_probing.value) return
        _probing.value = true
        val targets = probeTargets.filter { inFlight.add(it) }
        if (targets.isEmpty()) {
            _probing.value = false
            onDone()
            return
        }
        val remaining = AtomicInteger(targets.size)
        for (host in targets) {
            executor.execute {
                try {
                    probe(host)?.let { publish(it) }
                } finally {
                    inFlight.remove(host)
                    if (remaining.decrementAndGet() == 0) {
                        _probing.value = false
                        onDone()
                    }
                }
            }
        }
    }

    private fun publish(result: RouteResult) {
        cache[result.host] = result
        _results.value = cache.values
            .filter { it.host in probeTargets }
            .sortedBy { probeTargets.indexOf(it.host) }
    }

    /**
     * 同步测一个域名：多 DNS 并行收集候选 IP，再并行测 TCP 443 延迟取最快。
     * 串行时最坏 4×1.5s 问 DNS + 每个 IP 1.2s，一键测速要等几十秒；并行后
     * 上限约 1.5s + 1.2s。全失败返回 null，调用方照常走上游 DNS。
     */
    fun probe(host: String): RouteResult? {
        val answers = dnsServers.map { server ->
            probeExecutor.submit(Callable { server to queryA(server, host) })
        }.mapNotNull { runCatching { it.get() }.getOrNull() }
        val candidates = LinkedHashMap<String, String>() // ip -> 给出它的 DNS
        for ((server, ips) in answers) {
            for (ip in ips) {
                if (isPublicIpv4(ip) && ip !in candidates) candidates[ip] = server
            }
        }
        return pickFastest(host, candidates.entries.take(MAX_CANDIDATES).associate { it.key to it.value }) { ip ->
            tcpLatencyMs(ip, 443)
        }
    }

    /** 并行测每个候选 IP 的延迟，取最快；延迟相同按 IP 字典序，结果稳定可测。 */
    fun pickFastest(
        host: String,
        candidates: Map<String, String>,
        latencyMs: (String) -> Int?
    ): RouteResult? {
        if (candidates.isEmpty()) return null
        val measured = candidates.entries.map { (ip, server) ->
            probeExecutor.submit(Callable {
                latencyMs(ip)?.let { RouteResult(host, ip, it, server, System.currentTimeMillis()) }
            })
        }.mapNotNull { runCatching { it.get() }.getOrNull() }
        return measured.minWithOrNull(compareBy({ it.latencyMs }, { it.ip }))
    }

    private fun queryA(server: String, host: String): List<String> {
        return try {
            DatagramSocket().use { socket ->
                socket.soTimeout = DNS_TIMEOUT_MS
                val payload = DnsPacket.buildQuery(host, 1, Random.nextInt(0, 65536))
                val address = InetAddress.getByName(server)
                socket.send(DatagramPacket(payload, payload.size, address, 53))
                val buf = ByteArray(4096)
                val reply = DatagramPacket(buf, buf.size)
                socket.receive(reply)
                DnsPacket.parseAnswers(buf.copyOf(reply.length))
                    .filter { it.contains('.') && !it.contains(':') }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun tcpLatencyMs(ip: String, port: Int): Int? {
        val started = System.nanoTime()
        return try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(ip, port), CONNECT_TIMEOUT_MS)
            }
            ((System.nanoTime() - started) / 1_000_000).toInt().coerceAtLeast(1)
        } catch (_: Exception) {
            null
        }
    }

    /**
     * 只接受公网 IPv4。私网、环回、链路本地、组播、CGNAT、文档/基准测试
     * 保留段一律拒绝——DNS 被劫持时这些地址只会把流量引回内网或黑洞。
     * 前导零（010.0.0.1）也拒绝，避免下游按八进制误读。
     */
    fun isPublicIpv4(ip: String): Boolean {
        val parts = ip.split('.')
        if (parts.size != 4) return false
        val octets = parts.map { part ->
            if (part.isEmpty() || part.any { !it.isDigit() }) return false
            if (part.length > 1 && part[0] == '0') return false
            part.toIntOrNull() ?: return false
        }
        if (octets.any { it !in 0..255 }) return false
        val a = octets[0]
        val b = octets[1]
        val c = octets[2]
        return when {
            a == 0 || a == 10 || a == 127 -> false
            a == 100 && b in 64..127 -> false          // CGNAT 共享地址
            a == 172 && b in 16..31 -> false
            a == 192 && b == 168 -> false
            a == 169 && b == 254 -> false              // 链路本地
            a == 192 && b == 0 && c == 0 -> false      // IETF 特殊用途
            a == 192 && b == 0 && c == 2 -> false      // TEST-NET-1
            a == 198 && b == 51 && c == 100 -> false   // TEST-NET-2
            a == 203 && b == 0 && c == 113 -> false    // TEST-NET-3
            a == 198 && b in 18..19 -> false           // 基准测试
            a == 192 && b == 88 && c == 99 -> false    // 6to4 中继（已废弃）
            a >= 224 -> false                          // 组播 + 保留 + 广播
            else -> true
        }
    }
}
