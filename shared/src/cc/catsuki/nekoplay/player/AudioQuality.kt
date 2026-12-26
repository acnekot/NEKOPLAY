package cc.catsuki.nekoplay

import java.io.File

/**
 * 统一的音质分档：界面上只显示档位，不显示文件格式（MP3 / FLAC …）。
 * 档位和 [SourceApi.LEVELS] 一一对应：0 标准、1 较高、2 极高、3 无损、4 Hi-Res。
 *
 * 分档规则（按实际参数，读不到时才用插件 / 缓存给的档位兜底）：
 * - 无损编码（FLAC、ALAC、WAV、AIFF、APE、WavPack 等）：采样率高于 48kHz 或位深高于 16bit 算 Hi-Res，
 *   否则算无损（参照 JEITA：超过 CD 规格才算高解析度）；DSD 一律 Hi-Res
 * - 有损编码（MP3、AAC、OGG、Opus 等）：按码率，256kbps 及以上极高，160kbps 及以上较高，其余标准；有损最高只到极高
 */
object AudioQuality {
    const val STANDARD = 0
    const val HIGHER = 1
    const val EXHIGH = 2
    const val LOSSLESS = 3
    const val HIRES = 4

    /** 档位名（界面统一用这一套） */
    val NAMES = listOf("标准", "较高", "极高", "无损", "Hi-Res")
    /** 选档位时附在档位名后面的说明 */
    val HINTS = listOf("128kbps", "192kbps", "320kbps", "16bit/44.1kHz", "24bit/96kHz")

    private val DSD = setOf("dsf", "dff", "dsd")
    private val LOSSLESS_CODECS = setOf("flac", "alac", "wav", "wave", "aiff", "aif", "aifc", "ape", "wv", "wavpack", "tta", "tak", "pcm") + DSD

    fun isLossless(codec: String): Boolean = codec.lowercase().let { it in LOSSLESS_CODECS || it.startsWith("pcm") }

    /** 插件 / 缓存用的档位名（standard、lossless …）→ 档位序号；认不出返回 -1 */
    fun levelIndex(level: String): Int = SourceApi.LEVELS.indexOf(level.lowercase())

    /**
     * 按实际参数归档。codec 可以是解码器报的编码，也可以是文件扩展名；rate / bits / kbps 不知道就传 0。
     * level 是插件或缓存给的档位名，参数读不全时兜底。完全认不出返回 null。
     */
    fun tier(codec: String, rate: Int = 0, bits: Int = 0, kbps: Int = 0, level: String = ""): Int? {
        val c = codec.lowercase().trim()
        val lv = levelIndex(level)
        if (c.isEmpty()) return lv.takeIf { it >= 0 }
        if (c in DSD) return HIRES
        if (isLossless(c)) return when {
            rate > 48_000 || bits > 16 -> HIRES
            bits > 0 -> LOSSLESS
            lv == HIRES -> HIRES
            else -> LOSSLESS
        }
        if (kbps > 0) return byBitrate(kbps)
        return lv.takeIf { it >= 0 }?.coerceAtMost(EXHIGH)
    }

    fun byBitrate(kbps: Int): Int = when {
        kbps >= 256 -> EXHIGH
        kbps >= 160 -> HIGHER
        else -> STANDARD
    }

    fun tier(info: AudioInfo, level: String = ""): Int? = tier(info.codec, info.rate, info.bits, info.kbps, level)

    /** 档位名（已翻译） */
    fun name(tier: Int): String = tr(NAMES[tier.coerceIn(0, NAMES.lastIndex)])

    /** 选择音质列表里的一项：「无损  16bit/44.1kHz」 */
    fun label(tier: Int): String = name(tier) + "  " + HINTS[tier.coerceIn(0, HINTS.lastIndex)]

    /** 正在播放的歌：有解码器参数用参数，没有就用播放状态里的格式、码率和档位 */
    fun current(st: PlayState, info: AudioInfo?): Int? =
        info?.takeIf { it.codec.isNotEmpty() }?.let { tier(it.copy(kbps = it.kbps.takeIf { k -> k > 0 } ?: st.kbps), st.level) }
            ?: tier(st.format, kbps = st.kbps, level = st.level)

    /**
     * 播放页歌手下面那一行：「无损 · 44.1kHz/16bit · 已缓存」「极高 · 320kbps」。
     * 还没开始取流时显示选中的档位；格式认得但参数还没读到时写「读取中」。
     */
    fun playerLine(st: PlayState, info: AudioInfo?, selected: Int): String {
        if (st.format.isEmpty()) return name(selected)
        val t = current(st, info)
        val d = detail(info?.takeIf { it.codec.isNotEmpty() }, st.kbps)
        return listOfNotNull(t?.let { name(it) } ?: tr("音质读取中"), d.ifEmpty { null }, tr("已缓存").takeIf { st.cached }).joinToString(" · ")
    }

    /** 只要档位名的地方（封面沉浸页、播放列表当前行） */
    fun shortLabel(st: PlayState, info: AudioInfo?, selected: Int): String =
        if (st.format.isEmpty()) name(selected) else current(st, info)?.let { name(it) } ?: tr("音质读取中")

    /** 档位后面的参数：无损写采样率 / 位深，有损写码率；不写编码格式 */
    fun detail(info: AudioInfo?, kbps: Int = 0): String {
        val parts = mutableListOf<String>()
        if (info != null && isLossless(info.codec)) {
            if (info.rate > 0) parts += khz(info.rate) + if (info.bits > 0) "/${info.bits}bit" else ""
        } else {
            val k = info?.kbps?.takeIf { it > 0 } ?: kbps
            if (k > 0) parts += "${k}kbps"
        }
        if (info != null) { if (info.ch == 1) parts += tr("单声道") else if (info.ch > 2) parts += "${info.ch}ch" }
        return parts.joinToString(" · ")
    }

    /** 44100 → 44.1kHz，48000 → 48kHz（不用 String.format，免得系统语言把小数点写成逗号） */
    private fun khz(rate: Int) = if (rate % 1000 == 0) "${rate / 1000}kHz" else "${rate / 1000}.${rate % 1000 / 100}kHz"

    /**
     * 本地文件归档：FLAC / WAV 读文件头里的采样率和位深，DSD 直接算 Hi-Res，
     * 其它按「文件大小 ÷ 时长」估平均码率（m4a 平均码率很高时多半是 ALAC，算无损）。读不了返回 null。
     */
    fun probeFile(f: File, durationMs: Long): Int? = runCatching {
        val ext = f.extension.lowercase()
        val head = readHead(f)
        when {
            head.size >= 4 && head.ascii(0, 4) == "fLaC" -> flacTier(head, 0)
            head.size >= 10 && head.ascii(0, 3) == "ID3" -> {
                val skip = 10 + (6..9).fold(0) { acc, i -> (acc shl 7) or (head.u(i) and 0x7F) }
                if (head.size > skip + 4 && head.ascii(skip, 4) == "fLaC") flacTier(head, skip) else byExt(ext, f, durationMs)
            }
            head.size >= 12 && head.ascii(0, 4) == "RIFF" && head.ascii(8, 4) == "WAVE" -> wavTier(head) ?: LOSSLESS
            head.size >= 4 && head.ascii(0, 4) == "DSD " -> HIRES
            else -> byExt(ext, f, durationMs)
        }
    }.getOrNull()

    private fun byExt(ext: String, f: File, durationMs: Long): Int? {
        val kbps = if (durationMs > 0) (f.length() * 8 / durationMs).toInt() else 0
        if ((ext == "m4a" || ext == "mp4") && kbps > 500) return LOSSLESS
        return tier(ext, kbps = kbps)?.takeIf { isLossless(ext) || kbps > 0 }
    }

    /** STREAMINFO 紧跟在「fLaC」和 4 字节块头后面：第 10–13 字节里是 20 位采样率、3 位声道、5 位位深 */
    private fun flacTier(b: ByteArray, at: Int): Int {
        val d = at + 8
        if (b.size < d + 14) return LOSSLESS
        val rate = (b.u(d + 10) shl 12) or (b.u(d + 11) shl 4) or (b.u(d + 12) shr 4)
        val bits = (((b.u(d + 12) and 1) shl 4) or (b.u(d + 13) shr 4)) + 1
        return tier("flac", rate, bits) ?: LOSSLESS
    }

    private fun wavTier(b: ByteArray): Int? {
        var p = 12
        while (p + 8 <= b.size) {
            val id = b.ascii(p, 4)
            val len = b.u(p + 4) or (b.u(p + 5) shl 8) or (b.u(p + 6) shl 16) or (b.u(p + 7) shl 24)
            if (id == "fmt " && p + 24 <= b.size) {
                val rate = b.u(p + 12) or (b.u(p + 13) shl 8) or (b.u(p + 14) shl 16) or (b.u(p + 15) shl 24)
                val bits = b.u(p + 22) or (b.u(p + 23) shl 8)
                return tier("wav", rate, bits)
            }
            if (len < 0) return null
            p += 8 + len + (len and 1)
        }
        return null
    }

    /** 读文件开头 64KB（前面有大封面的 ID3 时也够用来找 FLAC 头） */
    private fun readHead(f: File): ByteArray {
        val buf = ByteArray(65536)
        var n = 0
        f.inputStream().use { s ->
            while (n < buf.size) { val r = s.read(buf, n, buf.size - n); if (r <= 0) break; n += r }
        }
        return buf.copyOf(n)
    }

    private fun ByteArray.u(i: Int) = this[i].toInt() and 0xFF
    private fun ByteArray.ascii(at: Int, n: Int) = CharArray(n) { (this[at + it].toInt() and 0xFF).toChar() }.concatToString()
}
