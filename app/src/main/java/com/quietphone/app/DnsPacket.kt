package com.quietphone.app

import java.nio.ByteBuffer

/** A UDP DNS query read from the VPN interface (IPv4 only, since our DNS address is IPv4). */
class DnsQuery(val src: ByteArray, val dst: ByteArray, val srcPort: Int, val dns: ByteArray, val host: String, val questionEnd: Int)

object DnsPacket {
    fun parse(b: ByteArray, len: Int): DnsQuery? {
        if (len < 28 || (b[0].toInt() and 0xF0) != 0x40) return null
        val ihl = (b[0].toInt() and 0x0F) * 4
        if (ihl < 20 || len < ihl + 8 || b[9].toInt() != 17) return null
        if ((u16(b, 6) and 0x3FFF) != 0) return null // fragment
        if (u16(b, ihl + 2) != 53) return null
        val udpLen = u16(b, ihl + 4)
        if (udpLen < 8 + 17 || ihl + udpLen > len) return null
        val dns = b.copyOfRange(ihl + 8, ihl + udpLen)
        if ((dns[2].toInt() and 0x80) != 0 || u16(dns, 4) != 1) return null
        val sb = StringBuilder()
        var p = 12
        while (true) {
            if (p >= dns.size) return null
            val n = dns[p++].toInt() and 0xFF
            if (n == 0) break
            if (n > 63 || p + n > dns.size) return null
            if (sb.isNotEmpty()) sb.append('.')
            sb.append(String(dns, p, n, Charsets.ISO_8859_1))
            p += n
        }
        if (p + 4 > dns.size) return null
        return DnsQuery(b.copyOfRange(12, 16), b.copyOfRange(16, 20), u16(b, ihl), dns, sb.toString().lowercase(), p + 4)
    }

    /** "No such domain" answer, so the ad simply fails to load. rcode 2 means "server failed". */
    fun refusal(q: DnsQuery, rcode: Int = 3): ByteArray {
        val r = q.dns.copyOf(q.questionEnd)
        r[2] = (0x80 or (q.dns[2].toInt() and 0x01)).toByte()
        r[3] = (0x80 or rcode).toByte()
        for (i in 6..11) r[i] = 0
        return r
    }

    /** Wraps a DNS answer in UDP + IPv4 headers, going back to whoever asked. */
    fun wrap(q: DnsQuery, answer: ByteArray): ByteArray {
        val total = 28 + answer.size
        val buf = ByteBuffer.allocate(total)
        buf.put(0x45).put(0).putShort(total.toShort()).putShort(0).putShort(0x4000)
            .put(64).put(17).putShort(0).put(q.dst).put(q.src)
        buf.putShort(53).putShort(q.srcPort.toShort()).putShort((8 + answer.size).toShort()).putShort(0).put(answer)
        val a = buf.array()
        var sum = 0
        for (i in 0 until 20 step 2) sum += u16(a, i)
        while (sum shr 16 != 0) sum = (sum and 0xFFFF) + (sum shr 16)
        buf.putShort(10, sum.inv().toShort())
        return a
    }

    private fun u16(b: ByteArray, i: Int) = ((b[i].toInt() and 0xFF) shl 8) or (b[i + 1].toInt() and 0xFF)
}
