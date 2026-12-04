package com.avi.mikud.engine

import com.avi.mikud.enforcement.DnsPacket
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class DnsPacketTest {
    /** An IPv4/UDP packet from 10.111.222.2:40000 to 10.111.222.1:53 carrying [dns]. */
    private fun ipPacket(dns: ByteArray): ByteArray {
        val total = 28 + dns.size
        val p = ByteArray(total)
        p[0] = 0x45; p[2] = (total shr 8).toByte(); p[3] = total.toByte(); p[8] = 64; p[9] = 17
        byteArrayOf(10, 111, 222.toByte(), 2).copyInto(p, 12)
        byteArrayOf(10, 111, 222.toByte(), 1).copyInto(p, 16)
        p[20] = (40000 shr 8).toByte(); p[21] = 40000.toByte(); p[22] = 0; p[23] = 53
        p[24] = ((8 + dns.size) shr 8).toByte(); p[25] = (8 + dns.size).toByte()
        dns.copyInto(p, 28)
        return p
    }

    @Test fun parsesAQuestion() {
        val q = DnsPacket.parseQuery(ipPacket(DnsPacket.query("www.Example.com", 1)))
        assertNotNull(q)
        assertEquals("www.Example.com", q!!.name)
        assertEquals(1, q.qtype)
    }

    @Test fun blockedAnswerIsNxdomainBackToTheApp() {
        val dns = DnsPacket.query("pornhub.com", 1)
        val req = ipPacket(dns)
        val q = DnsPacket.parseQuery(req)!!
        val r = DnsPacket.wrapUdp(req, DnsPacket.nxdomain(q.dns, q.questionEnd))
        // addresses and ports swapped
        assertArrayEquals(req.copyOfRange(16, 20), r.copyOfRange(12, 16))
        assertArrayEquals(req.copyOfRange(12, 16), r.copyOfRange(16, 20))
        assertEquals(53, DnsPacket.u16(r, 20)); assertEquals(40000, DnsPacket.u16(r, 22))
        // valid IP header checksum
        assertEquals(0, DnsPacket.checksum(r, 0, 20))
        val ans = r.copyOfRange(28, r.size)
        assertEquals(dns[0], ans[0]); assertEquals(dns[1], ans[1]) // same id
        assertEquals(3, ans[3].toInt() and 0x0f) // NXDOMAIN
        assertEquals(0, DnsPacket.u16(ans, 6))
    }

    @Test fun safeSearchAnswerKeepsTheOriginalName() {
        val dns = DnsPacket.query("www.google.com", 1)
        val q = DnsPacket.parseQuery(ipPacket(dns))!!
        // Upstream answer for forcesafesearch.google.com: CNAME-less, one A record 216.239.38.120.
        val up = java.io.ByteArrayOutputStream().apply {
            val qq = DnsPacket.query("forcesafesearch.google.com", 1)
            write(qq.copyOf(12).also { it[2] = 0x81.toByte(); it[3] = 0x80.toByte(); it[7] = 1 })
            write(qq, 12, qq.size - 12)
            write(byteArrayOf(0xc0.toByte(), 0x0c, 0, 1, 0, 1, 0, 0, 0, 60, 0, 4, 216.toByte(), 239.toByte(), 38, 120))
        }.toByteArray()
        val a = DnsPacket.answerFrom(q.dns, q.questionEnd, 1, up)
        assertEquals(1, DnsPacket.u16(a, 6))
        assertArrayEquals(q.dns.copyOfRange(12, q.questionEnd), a.copyOfRange(12, q.questionEnd))
        assertArrayEquals(byteArrayOf(216.toByte(), 239.toByte(), 38, 120), a.copyOfRange(a.size - 4, a.size))
    }
}
