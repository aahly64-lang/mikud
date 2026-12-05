package com.avi.mikud.enforcement

import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.ParcelFileDescriptor
import android.util.Log
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.Executors

/**
 * Network filter for a supervised phone ("סינון רשת"). A local VPN that carries ONLY DNS: the phone is told
 * to use 10.111.222.1 as its DNS server and only that address is routed into the VPN, so all other traffic
 * goes out directly and nothing leaves the phone through Mikud except name lookups.
 *  - adult domains (the bundled list) get "no such site";
 *  - Google / Bing get their safe-search address, YouTube its restricted mode;
 *  - everything else is asked from Cloudflare for Families (1.1.1.3), which also blocks adult and malware sites.
 * Mikud itself is left outside the VPN, so its own server calls never depend on the filter.
 */
class DnsFilterService : VpnService() {

    private var tun: ParcelFileDescriptor? = null
    private var reader: Thread? = null
    private val pool = Executors.newFixedThreadPool(4)
    @Volatile private var stopping = false

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { stopping = true; shutdown(); stopSelf(); return START_NOT_STICKY }
        if (tun == null) runCatching { startTunnel() }.onFailure { Log.w(TAG, "start failed", it); stopSelf() }
        return START_STICKY
    }

    private fun startTunnel() {
        val b = Builder().setSession("Mikud")
            .addAddress(TUN_ADDR, 32)
            .addDnsServer(DNS_ADDR)
            .addRoute(DNS_ADDR, 32)
            .setBlocking(true)
        runCatching { b.addDisallowedApplication(packageName) }
        val fd = b.establish() ?: run { stopSelf(); return }
        tun = fd
        running = true
        val input = FileInputStream(fd.fileDescriptor)
        val output = FileOutputStream(fd.fileDescriptor)
        reader = Thread({
            val buf = ByteArray(32_767)
            while (!Thread.interrupted() && tun != null) {
                val n = runCatching { input.read(buf) }.getOrElse { -1 }
                if (n <= 0) { if (n < 0) break else continue }
                val pkt = buf.copyOf(n)
                pool.execute { runCatching { handle(pkt)?.let { r -> synchronized(output) { output.write(r) } } } }
            }
        }, "mikud-dns").also { it.start() }
    }

    private fun handle(pkt: ByteArray): ByteArray? {
        val q = DnsPacket.parseQuery(pkt) ?: return null
        val host = q.name.lowercase().trimEnd('.')
        val answer: ByteArray = when {
            blockAll || isBlocked(host) -> DnsPacket.nxdomain(q.dns, q.questionEnd)
            safeTarget(host) != null -> {
                val target = safeTarget(host)!!
                val up = ask(DnsPacket.query(target, q.qtype)) ?: return null
                DnsPacket.answerFrom(q.dns, q.questionEnd, q.qtype, up)
            }
            else -> ask(q.dns) ?: return null
        }
        return DnsPacket.wrapUdp(pkt, answer)
    }

    private fun ask(dns: ByteArray): ByteArray? {
        for (server in UPSTREAM) {
            val r = runCatching {
                DatagramSocket().use { s ->
                    protect(s)
                    s.soTimeout = 4000
                    s.send(DatagramPacket(dns, dns.size, InetAddress.getByName(server), 53))
                    val buf = ByteArray(4096)
                    val p = DatagramPacket(buf, buf.size)
                    s.receive(p)
                    buf.copyOf(p.length)
                }
            }.getOrNull()
            if (r != null) return r
        }
        return null
    }

    private fun isBlocked(host: String): Boolean {
        val domains = AdultDomains.all(this)
        var h = host
        while (h.isNotEmpty()) {
            if (h in domains) return true
            val i = h.indexOf('.')
            if (i < 0) break
            h = h.substring(i + 1)
        }
        return AdultDomains.KEYWORDS.any { host.contains(it) }
    }

    override fun onRevoke() {
        // Another VPN took over, or the VPN was switched off in Settings.
        if (!stopping) revokedAt = System.currentTimeMillis()
        shutdown()
        super.onRevoke()
    }

    override fun onDestroy() { shutdown(); pool.shutdownNow(); super.onDestroy() }

    private fun shutdown() {
        running = false
        reader?.interrupt(); reader = null
        runCatching { tun?.close() }; tun = null
    }

    companion object {
        private const val TAG = "MikudDns"
        private const val TUN_ADDR = "10.111.222.2"
        const val DNS_ADDR = "10.111.222.1"
        private const val ACTION_STOP = "com.avi.mikud.DNS_STOP"
        private val UPSTREAM = listOf("1.1.1.3", "1.0.0.3")

        /** "No internet": every name gets "no such site". */
        @Volatile var blockAll = false
        @Volatile var running = false
            private set
        /** Set when the filter was turned off from outside Mikud (reported to the parent). */
        @Volatile var revokedAt = 0L

        /** Safe-search addresses (the search engines' own documented way to force it on a network). */
        fun safeTarget(host: String): String? = when {
            host == "google.com" || host == "www.google.com" || host.matches(Regex("(www\\.)?google\\.[a-z.]{2,6}")) -> "forcesafesearch.google.com"
            host in YOUTUBE -> "restrictmoderate.youtube.com"
            host == "bing.com" || host == "www.bing.com" -> "strict.bing.com"
            host == "duckduckgo.com" || host == "www.duckduckgo.com" -> "safe.duckduckgo.com"
            else -> null
        }
        private val YOUTUBE = setOf("www.youtube.com", "m.youtube.com", "youtubei.googleapis.com", "youtube.googleapis.com", "www.youtube-nocookie.com")

        /** null = ready; otherwise an Intent that asks the user to allow the VPN (once). */
        fun consentIntent(ctx: Context): Intent? = runCatching { prepare(ctx) }.getOrNull()

        fun start(ctx: Context): Boolean {
            if (consentIntent(ctx) != null) return false
            return runCatching { ctx.startService(Intent(ctx, DnsFilterService::class.java)); true }.getOrDefault(false)
        }

        fun stop(ctx: Context) {
            if (!running) return
            runCatching { ctx.startService(Intent(ctx, DnsFilterService::class.java).setAction(ACTION_STOP)) }
        }

        /** "Private DNS" set to a fixed provider bypasses any VPN DNS filter. */
        fun privateDnsBypass(ctx: Context): Boolean =
            runCatching { android.provider.Settings.Global.getString(ctx.contentResolver, "private_dns_mode") == "hostname" }.getOrDefault(false)
    }
}

/** Minimal IPv4 / UDP / DNS handling for [DnsFilterService]. */
object DnsPacket {
    class Query(val dns: ByteArray, val name: String, val qtype: Int, val questionEnd: Int)

    /** An IPv4 UDP packet to port 53 with one question, or null. */
    fun parseQuery(pkt: ByteArray): Query? {
        if (pkt.size < 28 || (pkt[0].toInt() ushr 4) != 4 || pkt[9].toInt() != 17) return null
        val ihl = (pkt[0].toInt() and 0x0f) * 4
        if (pkt.size < ihl + 8 + 12) return null
        val dstPort = u16(pkt, ihl + 2)
        if (dstPort != 53) return null
        val dns = pkt.copyOfRange(ihl + 8, pkt.size)
        if (u16(dns, 4) < 1) return null
        var i = 12
        val sb = StringBuilder()
        while (i < dns.size) {
            val len = dns[i].toInt() and 0xff
            if (len == 0) { i++; break }
            if (len and 0xc0 != 0 || i + 1 + len > dns.size) return null
            if (sb.isNotEmpty()) sb.append('.')
            sb.append(String(dns, i + 1, len, Charsets.US_ASCII))
            i += 1 + len
        }
        if (i + 4 > dns.size) return null
        return Query(dns, sb.toString(), u16(dns, i), i + 4)
    }

    /** "No such site" for the question in [dns]. */
    fun nxdomain(dns: ByteArray, questionEnd: Int): ByteArray {
        val r = dns.copyOf(questionEnd)
        r[2] = (0x80 or (dns[2].toInt() and 0x01)).toByte() // QR + keep RD
        r[3] = 0x83.toByte() // RA + NXDOMAIN
        r[6] = 0; r[7] = 0; r[8] = 0; r[9] = 0; r[10] = 0; r[11] = 0
        return r
    }

    /** A fresh query for [name]. */
    fun query(name: String, qtype: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val id = (Math.random() * 65535).toInt()
        out.write(byteArrayOf((id shr 8).toByte(), id.toByte(), 0x01, 0x00, 0, 1, 0, 0, 0, 0, 0, 0))
        for (label in name.split('.')) { out.write(label.length); out.write(label.toByteArray(Charsets.US_ASCII)) }
        out.write(0)
        out.write(byteArrayOf((qtype shr 8).toByte(), qtype.toByte(), 0, 1))
        return out.toByteArray()
    }

    /** Answers the original question with the [qtype] records of [upstream] (safe-search address). */
    fun answerFrom(dns: ByteArray, questionEnd: Int, qtype: Int, upstream: ByteArray): ByteArray {
        val records = mutableListOf<ByteArray>()
        runCatching {
            var i = 12
            repeat(u16(upstream, 4)) { i = skipName(upstream, i) + 4 }
            repeat(u16(upstream, 6)) {
                i = skipName(upstream, i)
                val type = u16(upstream, i); val rdLen = u16(upstream, i + 8)
                if (type == qtype) {
                    val rec = java.io.ByteArrayOutputStream()
                    rec.write(byteArrayOf(0xc0.toByte(), 0x0c)) // name = the question
                    rec.write(upstream, i, 10 + rdLen)
                    records += rec.toByteArray()
                }
                i += 10 + rdLen
            }
        }
        val out = java.io.ByteArrayOutputStream()
        val head = dns.copyOf(questionEnd)
        head[2] = (0x80 or (dns[2].toInt() and 0x01)).toByte()
        head[3] = 0x80.toByte()
        head[6] = (records.size shr 8).toByte(); head[7] = records.size.toByte()
        head[8] = 0; head[9] = 0; head[10] = 0; head[11] = 0
        out.write(head)
        records.forEach { out.write(it) }
        return out.toByteArray()
    }

    private fun skipName(b: ByteArray, start: Int): Int {
        var i = start
        while (true) {
            val len = b[i].toInt() and 0xff
            if (len == 0) return i + 1
            if (len and 0xc0 == 0xc0) return i + 2
            i += 1 + len
        }
    }

    /** Wraps a DNS answer in IPv4 + UDP, addressed back to the sender of [request]. */
    fun wrapUdp(request: ByteArray, dns: ByteArray): ByteArray {
        val ihl = (request[0].toInt() and 0x0f) * 4
        val total = 20 + 8 + dns.size
        val r = ByteArray(total)
        r[0] = 0x45; r[2] = (total shr 8).toByte(); r[3] = total.toByte()
        r[6] = 0x40; r[8] = 64; r[9] = 17
        System.arraycopy(request, 16, r, 12, 4) // src = the DNS address that was asked
        System.arraycopy(request, 12, r, 16, 4) // dst = the app
        val cs = checksum(r, 0, 20); r[10] = (cs shr 8).toByte(); r[11] = cs.toByte()
        // UDP: ports swapped, checksum 0 (allowed for IPv4)
        r[20] = request[ihl + 2]; r[21] = request[ihl + 3]
        r[22] = request[ihl]; r[23] = request[ihl + 1]
        val ul = 8 + dns.size; r[24] = (ul shr 8).toByte(); r[25] = ul.toByte()
        System.arraycopy(dns, 0, r, 28, dns.size)
        return r
    }

    fun checksum(b: ByteArray, off: Int, len: Int): Int {
        var sum = 0L
        var i = off
        while (i < off + len - 1) { sum += u16(b, i); i += 2 }
        if (len % 2 == 1) sum += (b[off + len - 1].toInt() and 0xff) shl 8
        while (sum shr 16 != 0L) sum = (sum and 0xffff) + (sum shr 16)
        return (sum.inv() and 0xffff).toInt()
    }

    fun u16(b: ByteArray, i: Int) = ((b[i].toInt() and 0xff) shl 8) or (b[i + 1].toInt() and 0xff)
}
