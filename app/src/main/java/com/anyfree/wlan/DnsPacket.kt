package com.anyfree.wlan

/**
 * 最小 IPv4/UDP/DNS 解析与拼包，只服务本地通道。
 * 不处理 IPv6 和分片：通道只路由 DNS 服务器地址，流量形态固定。
 */
object DnsPacket {

    data class Query(
        val srcIp: ByteArray,
        val dstIp: ByteArray,
        val srcPort: Int,
        val dstPort: Int,
        val dnsPayload: ByteArray,
        val host: String,
        val qtype: Int
    ) {
        val qtypeLabel: String
            get() = when (qtype) {
                1 -> "A"
                28 -> "AAAA"
                5 -> "CNAME"
                15 -> "MX"
                16 -> "TXT"
                65 -> "HTTPS"
                else -> "类型$qtype"
            }
    }

    /** 解析一个 IP 包，是发往 53 端口的 UDP DNS 查询就返回，否则 null。 */
    fun parseQuery(packet: ByteArray, length: Int): Query? {
        if (length < 28) return null
        val version = (packet[0].toInt() shr 4) and 0x0F
        if (version != 4) return null
        val ihl = (packet[0].toInt() and 0x0F) * 4
        if (ihl < 20 || length < ihl + 8) return null
        val protocol = packet[9].toInt() and 0xFF
        if (protocol != 17) return null // 只处理 UDP
        val srcIp = packet.copyOfRange(12, 16)
        val dstIp = packet.copyOfRange(16, 20)
        val srcPort = u16(packet, ihl)
        val dstPort = u16(packet, ihl + 2)
        if (dstPort != 53) return null
        val udpLength = u16(packet, ihl + 4)
        val dnsStart = ihl + 8
        val dnsLength = (udpLength - 8).coerceIn(0, length - dnsStart)
        if (dnsLength < 12) return null
        val dns = packet.copyOfRange(dnsStart, dnsStart + dnsLength)
        val (host, qtype) = parseQuestion(dns) ?: return null
        return Query(srcIp, dstIp, srcPort, dstPort, dns, host, qtype)
    }

    /** 读 DNS 报文第一个问题段的域名和类型。 */
    fun parseQuestion(dns: ByteArray): Pair<String, Int>? {
        if (dns.size < 12) return null
        val qdCount = u16(dns, 4)
        if (qdCount < 1) return null
        var pos = 12
        val labels = mutableListOf<String>()
        while (pos < dns.size) {
            val len = dns[pos].toInt() and 0xFF
            if (len == 0) {
                pos++
                break
            }
            if (len and 0xC0 == 0xC0) return null // 查询里不该有压缩指针
            if (pos + 1 + len > dns.size) return null
            labels.add(String(dns, pos + 1, len, Charsets.US_ASCII))
            pos += 1 + len
        }
        if (labels.isEmpty() || pos + 4 > dns.size) return null
        val qtype = u16(dns, pos)
        return labels.joinToString(".") to qtype
    }

    /** 造一个 NXDOMAIN 应答，广告域名直接告诉它不存在。 */
    fun nxDomainResponse(queryDns: ByteArray): ByteArray {
        // 保留事务 ID 和问题段，改标志位为应答+NXDOMAIN，答案数清零
        val questionEnd = questionEndOffset(queryDns)
        val out = ByteArray(questionEnd)
        System.arraycopy(queryDns, 0, out, 0, questionEnd)
        out[2] = 0x81.toByte()
        out[3] = 0x83.toByte() // QR=1 RD=1 RA=1 RCODE=3
        out[6] = 0; out[7] = 0 // ANCOUNT
        out[8] = 0; out[9] = 0 // NSCOUNT
        out[10] = 0; out[11] = 0 // ARCOUNT
        return out
    }

    private fun questionEndOffset(dns: ByteArray): Int {
        var pos = 12
        while (pos < dns.size) {
            val len = dns[pos].toInt() and 0xFF
            pos++
            if (len == 0) break
            pos += len
        }
        return (pos + 4).coerceAtMost(dns.size)
    }

    /** 把 DNS 应答包回 IPv4/UDP，源目互换。UDP 校验和填 0，IPv4 允许。 */
    fun wrapResponse(query: Query, dnsResponse: ByteArray): ByteArray {
        val totalLength = 20 + 8 + dnsResponse.size
        val packet = ByteArray(totalLength)
        packet[0] = 0x45
        packet[2] = (totalLength shr 8).toByte()
        packet[3] = totalLength.toByte()
        packet[8] = 64 // TTL
        packet[9] = 17 // UDP
        System.arraycopy(query.dstIp, 0, packet, 12, 4)
        System.arraycopy(query.srcIp, 0, packet, 16, 4)
        val checksum = ipChecksum(packet, 20)
        packet[10] = (checksum shr 8).toByte()
        packet[11] = checksum.toByte()
        val udpStart = 20
        packet[udpStart] = (query.dstPort shr 8).toByte()
        packet[udpStart + 1] = query.dstPort.toByte()
        packet[udpStart + 2] = (query.srcPort shr 8).toByte()
        packet[udpStart + 3] = query.srcPort.toByte()
        val udpLength = 8 + dnsResponse.size
        packet[udpStart + 4] = (udpLength shr 8).toByte()
        packet[udpStart + 5] = udpLength.toByte()
        // UDP 校验和留 0
        System.arraycopy(dnsResponse, 0, packet, udpStart + 8, dnsResponse.size)
        return packet
    }

    private fun ipChecksum(data: ByteArray, length: Int): Int {
        var sum = 0
        var i = 0
        while (i < length - 1) {
            sum += u16(data, i)
            i += 2
        }
        while (sum shr 16 != 0) {
            sum = (sum and 0xFFFF) + (sum shr 16)
        }
        return sum.inv() and 0xFFFF
    }

    private fun u16(data: ByteArray, offset: Int): Int =
        ((data[offset].toInt() and 0xFF) shl 8) or (data[offset + 1].toInt() and 0xFF)
}
