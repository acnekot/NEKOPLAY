package cc.catsuki.nekoplay

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URLEncoder
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * 桌面端与安卓端共用的局域网投放服务（#46）：给选中的歌开一个带随机令牌的 HTTP 地址，音箱、电视来拉取播放。
 * - 在线歌（#114）由本机代取音源地址再转出去，接收端只看得到这个局域网地址
 * - 只有开出去的令牌能拉到文件，地址收回后立刻 404，正在传的连接也断开
 * - 只回应本机和局域网地址来的连接；只认 GET / HEAD，支持单段 Range（拖进度、断点续传）
 * - 第一次投放时才开端口，全部收回后关掉；[IDLE_MS] 没人来拉的地址自动收回
 */
internal object LanServer : LanHost {
    const val IDLE_MS = 3 * 3600_000L
    const val MAX_PER_OWNER = 8
    const val MAX_CONN = 16
    private const val MAX_HEAD = 8 * 1024

    private class Entry(
        val token: String, val owner: String, val file: File?, val name: String, val mime: String, @Volatile var lastHit: Long,
        val remote: LanRelay.Remote? = null, val temp: Boolean = false,
    ) {
        val socks: MutableSet<Socket> = ConcurrentHashMap.newKeySet()
        /** 接收端来请求过几次（含 HEAD）、送出多少字节：插件用来判断设备到底有没有来取歌 */
        val hits = AtomicInteger()
        val bytes = java.util.concurrent.atomic.AtomicLong()
    }
    private val entries = ConcurrentHashMap<String, Entry>()
    private var server: ServerSocket? = null
    private val conns = AtomicInteger()
    private val rnd = SecureRandom()

    /** 测试用 */
    @Volatile internal var now: () -> Long = System::currentTimeMillis
    @Volatile internal var ssdpTarget = InetSocketAddress("239.255.255.250", 1900)

    /** 正在开着的端口；没开为 0 */
    val port: Int @Synchronized get() = server?.localPort ?: 0
    fun active(): Int = entries.size

    @Synchronized private fun ensureServer(): Int {
        server?.let { return it.localPort }
        // 明确绑定 0.0.0.0，避免部分 macOS 环境默认绑在回环或单栈导致音响连不上
        val ss = ServerSocket(0, 50, InetAddress.getByName("0.0.0.0"))
        server = ss
        thread(name = "lan-serve", isDaemon = true) {
            while (!ss.isClosed) {
                val s = runCatching { ss.accept() }.getOrNull() ?: continue
                if (conns.incrementAndGet() > MAX_CONN) { conns.decrementAndGet(); runCatching { s.close() }; continue }
                thread(name = "lan-conn", isDaemon = true) { try { handle(s) } finally { conns.decrementAndGet(); runCatching { s.close() } } }
            }
        }
        return ss.localPort
    }

    @Synchronized private fun closeIfIdle() {
        if (entries.isNotEmpty()) return
        runCatching { server?.close() }; server = null
    }

    override fun serve(owner: String, file: File, name: String, mime: String, peer: String?, temp: Boolean): LanHost.Served =
        open(owner, peer) { token -> Entry(token, owner, file, name, mime, now(), temp = temp) }.let { (url, _) -> LanHost.Served(url, file.length()) }

    /** 平台可挂载的转码与组播锁钩子（桌面端挂 libmpv 转码，安卓端挂 Wi-Fi MulticastLock） */
    @Volatile internal var canTranscodeHook: () -> Boolean = { false }
    @Volatile internal var transcodeHook: (String, String) -> File? = { _, _ -> null }
    @Volatile internal var multicastLockHook: () -> (() -> Unit)? = { null }

    override val canTranscode: Boolean get() = canTranscodeHook()
    override fun transcode(src: String, target: String): File? = transcodeHook(src, target)

    override fun stats(owner: String, url: String): Pair<Int, Long>? =
        entries.values.firstOrNull { it.owner == owner && url.contains("/${it.token}/") }?.let { it.hits.get() to it.bytes.get() }

    override fun probeDirect(url: String): Long? = LanRelay.probeDirect(url)

    private val macLanProbed = java.util.concurrent.atomic.AtomicBoolean(false)

    /** macOS 首次投放时主动发一个局域网 UDP 探测包，触发系统「本地网络」权限弹窗 */
    private fun triggerMacLocalNetwork(peer: String?) {
        if (peer == null || !System.getProperty("os.name").orEmpty().contains("mac", ignoreCase = true)) return
        if (!macLanProbed.compareAndSet(false, true)) return
        thread(name = "mac-lan-perm", isDaemon = true) {
            runCatching {
                val target = InetAddress.getByName(peer)
                if (target.isLoopbackAddress) return@runCatching
                DatagramSocket().use { s ->
                    val b = byteArrayOf(0)
                    s.send(DatagramPacket(b, b.size, target, 1900))
                }
            }
        }
    }

    /** 在线歌（#114）：先试拉一下音源地址拿到大小、确认能取，再开局域网地址；之后每次请求由本机代取 */
    override fun serveRemote(owner: String, upstream: String, name: String, mime: String, peer: String?, refresh: (() -> String)?): LanHost.Served {
        val r = LanRelay.probe(upstream, refresh)
        return open(owner, peer) { token -> Entry(token, owner, null, name, mime, now(), r) }.let { (url, _) -> LanHost.Served(url, r.size) }
    }

    private fun open(owner: String, peer: String?, make: (String) -> Entry): Pair<String, Entry> {
        sweep()
        entries.values.filter { it.owner == owner }.sortedBy { it.lastHit }.let { mine ->
            mine.take((mine.size - MAX_PER_OWNER + 1).coerceAtLeast(0)).forEach { drop(it) }
        }
        val token = ByteArray(16).also { rnd.nextBytes(it) }.joinToString("") { "%02x".format(it) }
        val e = make(token)
        entries[token] = e
        val p = ensureServer()
        triggerMacLocalNetwork(peer)
        val ip = localAddressFor(peer)
        val host = if (ip is Inet4Address) ip.hostAddress else "[" + ip.hostAddress.substringBefore('%') + "]"
        return "http://$host:$p/$token/" + URLEncoder.encode(e.name, "UTF-8").replace("+", "%20") to e
    }

    override fun stop(owner: String, url: String?): Int {
        val l = entries.values.filter { it.owner == owner && (url == null || url.contains("/${it.token}/")) }
        l.forEach { drop(it) }
        closeIfIdle()
        return l.size
    }

    private fun drop(e: Entry) {
        entries.remove(e.token)
        e.socks.forEach { runCatching { it.close() } }
        if (e.temp) e.file?.let { f -> runCatching { f.delete() } }
    }

    /** 收回太久没人来拉的地址 */
    fun sweep() {
        val t = now()
        entries.values.filter { t - it.lastHit > IDLE_MS && it.socks.isEmpty() }.forEach { drop(it) }
        closeIfIdle()
    }

    /**
     * 按音响 IP 匹配同网段物理网卡（彻底绕开 macOS VPN / utun / bridge 虚拟网卡）；
     * 找不到同网段网卡时才退回路由探测与局域网地址列表。
     */
    fun localAddressFor(peer: String?): InetAddress {
        if (peer != null) {
            val peerAddr = runCatching { InetAddress.getByName(peer) }.getOrNull()
            if (peerAddr != null) {
                if (peerAddr.isLoopbackAddress) return peerAddr
                if (peerAddr is Inet4Address) matchSubnet(peerAddr)?.let { return it }
                runCatching {
                    DatagramSocket().use { s -> s.connect(peerAddr, 1900); s.localAddress }
                }.getOrNull()?.takeIf { cand ->
                    !cand.isAnyLocalAddress && !cand.isLoopbackAddress && !isVirtualAddress(cand)
                }?.let { return it }
            }
        }
        return lanAddresses().firstOrNull() ?: InetAddress.getLocalHost()
    }

    private val VIRTUAL = Regex(
        "(?i)vethernet|virtualbox|vmware|vmnet|docker|veth|br-|bridge|hyper-v|wsl|tailscale|zerotier|" +
            "utun|tun|tap|awdl|llw|anpi|ap\\d+|feth|gif|stf|clash|mihomo|surge|wireguard|wg\\d*",
    )

    internal fun isVirtualInterface(name: String, displayName: String = ""): Boolean =
        VIRTUAL.containsMatchIn("$name $displayName")

    private fun isVirtualAddress(addr: InetAddress): Boolean = runCatching {
        val ni = NetworkInterface.getByInetAddress(addr) ?: return@runCatching false
        isVirtualInterface(ni.name.orEmpty(), ni.displayName.orEmpty())
    }.getOrDefault(false)

    internal fun sameSubnet(localIp: ByteArray, prefixLen: Int, peerIp: ByteArray): Boolean {
        if (localIp.size != 4 || peerIp.size != 4 || prefixLen !in 1..32) return false
        val mask = (-1L shl (32 - prefixLen)) and 0xFFFFFFFFL
        fun toU32(b: ByteArray): Long =
            ((b[0].toLong() and 0xFF) shl 24) or ((b[1].toLong() and 0xFF) shl 16) or
                ((b[2].toLong() and 0xFF) shl 8) or (b[3].toLong() and 0xFF)
        return (toU32(localIp) and mask) == (toU32(peerIp) and mask)
    }

    private fun matchSubnet(peer: Inet4Address): InetAddress? = runCatching {
        val peerBytes = peer.address
        val nics = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            .filter { runCatching { it.isUp && !it.isLoopback }.getOrDefault(false) }
            .filterNot { isVirtualInterface(it.name.orEmpty(), it.displayName.orEmpty()) }
        for (ni in nics) {
            for (ia in ni.interfaceAddresses) {
                val a = ia.address as? Inet4Address ?: continue
                if (sameSubnet(a.address, ia.networkPrefixLength.toInt(), peerBytes)) return@runCatching a
            }
        }
        null
    }.getOrNull()

    /** 本机的局域网 IPv4 地址，虚拟网卡排后面 */
    fun lanAddresses(): List<InetAddress> = runCatching {
        NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            .filter { runCatching { it.isUp && !it.isLoopback }.getOrDefault(false) }
            .sortedBy { isVirtualInterface(it.name.orEmpty(), it.displayName.orEmpty()) }
            .flatMap { ni -> ni.inetAddresses.toList().filter { it is Inet4Address && (it.isSiteLocalAddress || NetAddr.isPrivate(it.hostAddress)) } }
    }.getOrDefault(emptyList())

    /** 只回应本机和局域网来的连接 */
    fun isLanPeer(a: InetAddress) = a.isLoopbackAddress || a.isSiteLocalAddress || a.isLinkLocalAddress || NetAddr.isPrivate(a.hostAddress.substringBefore('%'))

    private fun handle(s: Socket) {
        if (!isLanPeer(s.inetAddress)) return
        s.soTimeout = 30_000
        val ins = BufferedInputStream(s.getInputStream())
        val out = BufferedOutputStream(s.getOutputStream(), 64 * 1024)
        repeat(100) {
            val head = try { readHead(ins) } catch (e: SocketTimeoutException) { null } ?: return
            if (!respond(s, head, out)) return
        }
    }

    /** 读到空行为止的请求头；连接断了或太长返回 null */
    private fun readHead(ins: InputStream): List<String>? {
        val buf = StringBuilder(); var n = 0
        while (true) {
            val c = ins.read(); if (c < 0) return null
            if (++n > MAX_HEAD) return null
            buf.append(c.toChar())
            if (buf.endsWith("\r\n\r\n") || buf.endsWith("\n\n")) break
        }
        return buf.lines().map { it.trimEnd('\r') }.filter { it.isNotEmpty() }
    }

    /** 回一个请求；返回连接还能不能接着用 */
    private fun respond(s: Socket, head: List<String>, out: OutputStream): Boolean {
        val req = head.firstOrNull()?.split(' ') ?: return false
        val method = req.getOrNull(0).orEmpty(); val path = req.getOrNull(1).orEmpty(); val ver = req.getOrNull(2).orEmpty()
        val hs = head.drop(1).mapNotNull { l -> l.indexOf(':').takeIf { it > 0 }?.let { l.substring(0, it).trim().lowercase() to l.substring(it + 1).trim() } }.toMap()
        val keep = ver == "HTTP/1.1" && !hs["connection"].equals("close", true)
        fun status(code: Int, text: String, extra: String = ""): Boolean {
            out.write("HTTP/1.1 $code $text\r\nContent-Length: 0\r\n$extra${if (keep) "" else "Connection: close\r\n"}\r\n".toByteArray()); out.flush()
            return keep
        }
        if (method != "GET" && method != "HEAD") return status(405, "Method Not Allowed", "Allow: GET, HEAD\r\n")
        val token = path.trimStart('/').substringBefore('/').substringBefore('?')
        val e = entries[token] ?: return status(404, "Not Found")
        e.lastHit = now()
        e.hits.incrementAndGet()
        val peerIp = s.inetAddress.hostAddress
        val started = now()
        e.remote?.let { r ->
            e.socks += s
            try {
                return LanRelay.respond(r, method == "HEAD", hs["range"], keep, e.mime, out, { entries[token] === e }, ::status) { n ->
                    e.bytes.addAndGet(n)
                }
            } finally {
                e.socks -= s
                e.lastHit = now()
                Debug.log("lan/$method", 200, (now() - started).coerceAtLeast(0L), e.mime, "relay from=$peerIp hits=${e.hits.get()} bytes=${e.bytes.get()}")
            }
        }
        val file = e.file?.takeIf { it.isFile } ?: return status(404, "Not Found")
        val size = file.length()
        val range = when (val r = parseRange(hs["range"], size)) {
            RangeResult.Bad -> return status(416, "Range Not Satisfiable", "Content-Range: bytes */$size\r\n")
            is RangeResult.Part -> r.from..r.to
            RangeResult.Whole -> null
        }
        val from = range?.first ?: 0L; val len = range?.let { it.last - it.first + 1 } ?: size
        val sb = StringBuilder()
        sb.append(if (range != null) "HTTP/1.1 206 Partial Content\r\n" else "HTTP/1.1 200 OK\r\n")
        sb.append("Content-Type: ${e.mime}\r\nContent-Length: $len\r\nAccept-Ranges: bytes\r\n")
        if (range != null) sb.append("Content-Range: bytes ${range.first}-${range.last}/$size\r\n")
        sb.append(dlnaHeaders(e.mime))
        if (!keep) sb.append("Connection: close\r\n")
        sb.append("\r\n")
        out.write(sb.toString().toByteArray())
        if (method == "HEAD") { out.flush(); return keep }
        e.socks += s
        try {
            RandomAccessFile(file, "r").use { f ->
                f.seek(from)
                val b = ByteArray(64 * 1024); var left = len
                while (left > 0) {
                    if (entries[token] !== e) return false
                    val n = f.read(b, 0, minOf(b.size.toLong(), left).toInt()); if (n < 0) return false
                    out.write(b, 0, n); left -= n; e.bytes.addAndGet(n.toLong())
                }
            }
            out.flush()
        } finally { e.socks -= s }
        e.lastHit = now()
        Debug.log("lan/$method", if (range != null) 206 else 200, (now() - started).coerceAtLeast(0L), e.mime, "file from=$peerIp hits=${e.hits.get()} bytes=${e.bytes.get()}")
        return keep
    }

    /** DLNA 设备要这两个头才肯拖进度（ORG_OP=01：支持按字节跳转） */
    const val DLNA_HEADERS = "transferMode.dlna.org: Streaming\r\ncontentFeatures.dlna.org: DLNA.ORG_OP=01;DLNA.ORG_CI=0;" +
        "DLNA.ORG_FLAGS=01700000000000000000000000000000\r\nCache-Control: no-store\r\n"

    /**
     * 按类型带上 DLNA 格式名（ORG_PN）：有的只认 MP3 的音箱没有 PN=MP3 就不放；
     * 转码出来的 audio/L16 是 LPCM
     */
    fun dlnaHeaders(mime: String): String {
        val m = mime.substringBefore(';').trim().lowercase()
        val pn = when (m) { "audio/mpeg" -> "DLNA.ORG_PN=MP3;"; "audio/l16" -> "DLNA.ORG_PN=LPCM;"; else -> "" }
        if (pn.isEmpty()) return DLNA_HEADERS
        return "transferMode.dlna.org: Streaming\r\ncontentFeatures.dlna.org: ${pn}DLNA.ORG_OP=01;DLNA.ORG_CI=0;" +
            "DLNA.ORG_FLAGS=01700000000000000000000000000000\r\nCache-Control: no-store\r\n"
    }

    sealed class RangeResult {
        object Whole : RangeResult()
        object Bad : RangeResult()
        class Part(val from: Long, val to: Long) : RangeResult()
    }

    /** 单段 Range：bytes=a-b、a-、-n；多段或写错了当没写（整份给），超出文件 416 */
    fun parseRange(h: String?, size: Long): RangeResult {
        val v = h?.trim()?.takeIf { it.startsWith("bytes=", true) }?.substring(6)?.trim() ?: return RangeResult.Whole
        if (',' in v) return RangeResult.Whole
        val a = v.substringBefore('-').trim(); val b = v.substringAfter('-', "").trim()
        if ('-' !in v) return RangeResult.Whole
        if (a.isEmpty()) {
            val n = b.toLongOrNull()?.takeIf { it >= 0 } ?: return RangeResult.Whole
            return if (n == 0L || size == 0L) RangeResult.Bad else RangeResult.Part(maxOf(0, size - n), size - 1)
        }
        val from = a.toLongOrNull()?.takeIf { it >= 0 } ?: return RangeResult.Whole
        val to = if (b.isEmpty()) size - 1 else (b.toLongOrNull()?.takeIf { it >= from } ?: return RangeResult.Whole)
        return if (from >= size) RangeResult.Bad else RangeResult.Part(from, minOf(to, size - 1))
    }

    override fun discover(st: String, timeoutMs: Long): List<LanHost.Found> {
        val target = ssdpTarget
        val mx = (timeoutMs / 1000).toInt().coerceIn(1, 5)
        val msg = "M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: $mx\r\nST: $st\r\nUSER-AGENT: NEKOPLAY UPnP/1.1\r\n\r\n".toByteArray()
        // 每块局域网网卡各发一次：Windows 上 Hyper-V / VPN 网卡常常抢走默认的组播出口
        val socks = (if (target.address.isLoopbackAddress) listOf(DatagramSocket())
            else lanAddresses().mapNotNull { a -> runCatching { DatagramSocket(InetSocketAddress(a, 0)) }.getOrNull() }.ifEmpty { listOf(DatagramSocket()) })
        val found = ConcurrentHashMap<String, LanHost.Found>()
        val end = System.currentTimeMillis() + timeoutMs
        val unlock = runCatching { multicastLockHook() }.getOrNull()
        try {
            socks.forEach { s -> repeat(2) { runCatching { s.send(DatagramPacket(msg, msg.size, target)) } } }
            socks.map { s ->
                thread(isDaemon = true, name = "ssdp") {
                    val buf = ByteArray(4096)
                    while (true) {
                        val left = end - System.currentTimeMillis(); if (left <= 0) break
                        s.soTimeout = left.toInt().coerceAtLeast(1)
                        val p = DatagramPacket(buf, buf.size)
                        try { s.receive(p) } catch (e: Exception) { break }
                        parseSsdp(String(p.data, 0, p.length, Charsets.UTF_8))?.let { f -> found.putIfAbsent(f.usn.ifEmpty { f.location } + "|" + f.st, f) }
                    }
                }
            }.forEach { it.join(timeoutMs + 1000) }
        } finally {
            socks.forEach { runCatching { it.close() } }
            runCatching { unlock?.invoke() }
        }
        return found.values.sortedBy { it.location }
    }

    /** SSDP 回应（HTTP/1.1 200）或广播（NOTIFY）；没有 LOCATION 的不要 */
    fun parseSsdp(text: String): LanHost.Found? {
        val lines = text.split("\r\n", "\n")
        val first = lines.firstOrNull().orEmpty()
        if (!first.startsWith("HTTP/1.1 200") && !first.startsWith("NOTIFY")) return null
        val h = lines.drop(1).mapNotNull { l -> l.indexOf(':').takeIf { it > 0 }?.let { l.substring(0, it).trim().lowercase() to l.substring(it + 1).trim() } }.toMap()
        val loc = h["location"]?.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) } ?: return null
        return LanHost.Found(loc, h["st"] ?: h["nt"] ?: "", h["usn"].orEmpty(), h["server"].orEmpty())
    }
}
