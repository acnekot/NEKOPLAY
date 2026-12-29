package cc.catsuki.nekoplay

/**
 * 系统播放器的跳转落点（#360，目前只有 iOS 用）。
 *
 * flac、mp3、裸 aac 里没有「第几秒在第几个字节」的完整时间表，系统按平均码率估一个位置跳过去，
 * 进度却照着目标时间报，于是声音和歌词从此错开。码率变化大的歌能差几十秒，本地文件也一样。
 * 要求精确计时就不会偏：本地文件多花几十毫秒，在线的 flac 却要先读完整首才出声。
 * 所以在线的先照常打开，跳过之后等精确的那份准备好再换上。
 */
object SeekExact {
    private val estimated = setOf("flac", "mp3", "aac")

    enum class Step {
        /** 落点本来就准，直接跳 */
        SEEK,
        /** 整首已经在缓存里：换成本地那份再跳 */
        SWAP,
        /** 先跳过去听着，精确的那份准备好再换 */
        SEEK_THEN_SWAP,
    }

    /** 这种格式不要求精确计时的话，跳转会不会落偏；认不出扩展名的不动它 */
    fun estimated(ext: String?): Boolean = ext != null && ext.lowercase() in estimated

    /** [exact]：正在放的这份已经是精确的；[cached]：整首已经下进缓存 */
    fun onSeek(exact: Boolean, ext: String?, cached: Boolean): Step = when {
        exact || !estimated(ext) -> Step.SEEK
        cached -> Step.SWAP
        else -> Step.SEEK_THEN_SWAP
    }
}

/**
 * 跳转没完成时系统报的还是旧位置（刚换上的一份会报 0），歌词会弹回去再跳过来。
 * 从发出跳转到系统说跳完，对外一律报目标位置；连着跳好几次时只认最后一次。
 * [maxMs] 之后系统还没说跳完就放手，免得进度一直停在那里。
 */
class SeekHold(private val maxMs: Long = 8_000) {
    private var serial = 0
    private var target = -1L
    private var since = 0L

    val pending: Boolean get() = target >= 0

    fun begin(ms: Long, now: Long): Int {
        target = ms.coerceAtLeast(0L); since = now
        return ++serial
    }

    fun end(id: Int) { if (id == serial) target = -1L }

    fun cancel() { serial++; target = -1L }

    fun read(actual: Long, now: Long): Long {
        if (target >= 0 && now - since > maxMs) target = -1L
        return if (target >= 0) target else actual
    }
}
