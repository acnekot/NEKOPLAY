package cc.catsuki.nekoplay

import java.io.BufferedOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

/** 一条音轨的 PCM（16 位小端立体声 44.1kHz）：[read] 从第 [off] 个字节起读，读不到返回 -1 */
internal interface CdPcm {
    val bytes: Long
    fun read(off: Long, buf: ByteArray, len: Int): Int
}

/** 从整扇区读盘的光驱（Windows / Linux）：按扇区读，读坏的扇区重试后补静音，不让播放卡死 */
internal abstract class SectorPcm(private val start: Int, sectors: Int) : CdPcm {
    override val bytes: Long = sectors.toLong() * CdToc.SECTOR_BYTES
    private val last = start + sectors

    /** 从 [lba] 起读 [count] 个扇区到 [buf] 开头，成功返回 true */
    protected abstract fun sectors(lba: Int, count: Int, buf: ByteArray): Boolean

    override fun read(off: Long, buf: ByteArray, len: Int): Int {
        if (off >= bytes) return -1
        val lba = start + (off / CdToc.SECTOR_BYTES).toInt()
        val skip = (off % CdToc.SECTOR_BYTES).toInt()
        val count = ((skip + len + CdToc.SECTOR_BYTES - 1) / CdToc.SECTOR_BYTES).coerceIn(1, CHUNK).coerceAtMost(last - lba)
        val tmp = ByteArray(count * CdToc.SECTOR_BYTES)
        if (!(1..3).any { sectors(lba, count, tmp) }) {
            // 整块读不出来时一个扇区一个扇区读，实在读不出的扇区是静音
            for (i in 0 until count) {
                val one = ByteArray(CdToc.SECTOR_BYTES)
                if ((1..2).any { sectors(lba + i, 1, one) }) one.copyInto(tmp, i * CdToc.SECTOR_BYTES)
            }
        }
        val n = minOf(len, tmp.size - skip).coerceAtMost((bytes - off).toInt().coerceAtLeast(0))
        tmp.copyInto(buf, 0, skip, skip + n)
        return n
    }

    companion object {
        /** 一次最多读的扇区数：不少光驱一次只认 64KB 以内 */
        const val CHUNK = 24
    }
}

/**
 * CD 音轨的本机地址：只在 127.0.0.1 上开端口，地址里带随机令牌，别的程序拿不到。
 * 每条音轨是一个 WAV（44 字节文件头 + 原始 PCM），支持单段 Range，拖进度条时只读那一段扇区。
 */
internal object CdServer {
    private val token = ByteArray(12).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
    private val tracks = ConcurrentHashMap<String, () -> CdPcm?>()
    @Volatile private var server: ServerSocket? = null

    /** 登记一条音轨，返回它的地址 */
    @Synchronized fun url(key: String, open: () -> CdPcm?): String {
        tracks[key] = open
        val s = server ?: ServerSocket(0, 16, InetAddress.getLoopbackAddress()).also { server = it; accept(it) }
        return "http://127.0.0.1:${s.localPort}/$token/$key.wav"
    }

    private fun accept(s: ServerSocket) = thread(isDaemon = true, name = "cd-server") {
        while (!s.isClosed) {
            val c = runCatching { s.accept() }.getOrNull() ?: continue
            thread(isDaemon = true, name = "cd-conn") { runCatching { c.use { serve(it) } } }
        }
    }

    private fun readHead(inp: InputStream): String? {
        val sb = StringBuilder()
        while (sb.length < 8192) {
            val b = inp.read(); if (b < 0) return null
            sb.append(b.toChar())
            if (sb.endsWith("\r\n\r\n")) return sb.toString()
        }
        return null
    }

    private fun serve(c: Socket) {
        c.soTimeout = 30_000
        val inp = c.getInputStream()
        val out = BufferedOutputStream(c.getOutputStream(), 64 * 1024)
        while (true) {
            val head = try { readHead(inp) } catch (_: SocketTimeoutException) { null } ?: return
            val lines = head.split("\r\n")
            val (method, path) = lines.first().split(' ').let { (it.getOrNull(0) ?: "") to (it.getOrNull(1) ?: "") }
            val key = path.removePrefix("/$token/").takeIf { it != path }?.removeSuffix(".wav")
            val pcm = key?.let { tracks[it] }?.let { runCatching { it() }.getOrNull() }
            if (pcm == null || method !in setOf("GET", "HEAD")) { status(out, 404, "Not Found"); return }
            val total = WAV_HEAD + pcm.bytes
            val range = lines.firstOrNull { it.startsWith("Range:", true) }?.substringAfter(':')?.trim()?.let { parseRange(it, total) }
            val from = range?.first ?: 0L
            val to = range?.second ?: (total - 1)
            if (from > to || from >= total) { status(out, 416, "Range Not Satisfiable", "Content-Range: bytes */$total\r\n"); return }
            val h = StringBuilder(if (range != null) "HTTP/1.1 206 Partial Content\r\n" else "HTTP/1.1 200 OK\r\n")
                .append("Content-Type: audio/wav\r\nAccept-Ranges: bytes\r\nContent-Length: ${to - from + 1}\r\n")
                .apply { if (range != null) append("Content-Range: bytes $from-$to/$total\r\n") }
                .append("Connection: keep-alive\r\n\r\n")
            out.write(h.toString().toByteArray())
            if (method == "GET") body(out, pcm, from, to)
            out.flush()
        }
    }

    private fun status(out: OutputStream, code: Int, msg: String, extra: String = "") {
        out.write("HTTP/1.1 $code $msg\r\n${extra}Content-Length: 0\r\nConnection: close\r\n\r\n".toByteArray()); out.flush()
    }

    internal fun parseRange(v: String, total: Long): Pair<Long, Long>? {
        val m = Regex("""bytes=(\d*)-(\d*)""").matchEntire(v) ?: return null
        val (a, b) = m.destructured
        return when {
            a.isEmpty() && b.isEmpty() -> null
            a.isEmpty() -> (total - b.toLong()).coerceAtLeast(0) to total - 1
            else -> a.toLong() to (b.toLongOrNull()?.coerceAtMost(total - 1) ?: (total - 1))
        }
    }

    private fun body(out: OutputStream, pcm: CdPcm, from: Long, to: Long) {
        var pos = from
        if (pos < WAV_HEAD) {
            val h = wavHeader(pcm.bytes)
            out.write(h, pos.toInt(), (minOf(to + 1, WAV_HEAD.toLong()) - pos).toInt())
            pos = WAV_HEAD.toLong()
        }
        val buf = ByteArray(SectorPcm.CHUNK * CdToc.SECTOR_BYTES)
        while (pos <= to) {
            val want = minOf(buf.size.toLong(), to + 1 - pos).toInt()
            val n = pcm.read(pos - WAV_HEAD, buf, want)
            if (n <= 0) break
            out.write(buf, 0, n)
            pos += n
        }
    }

    const val WAV_HEAD = 44

    internal fun wavHeader(dataBytes: Long): ByteArray {
        val b = java.nio.ByteBuffer.allocate(WAV_HEAD).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt((36 + dataBytes).toInt()).put("WAVE".toByteArray())
        b.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(2).putInt(44100).putInt(44100 * 4).putShort(4).putShort(16)
        b.put("data".toByteArray()).putInt(dataBytes.toInt())
        return b.array()
    }
}
