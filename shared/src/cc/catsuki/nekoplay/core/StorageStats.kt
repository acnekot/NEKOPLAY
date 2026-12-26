package cc.catsuki.nekoplay

import java.io.File
import kotlin.math.roundToLong

data class StorageSummary(
    val appUsed: Long,
    val cacheBytes: Long,
    val downloadBytes: Long,
    val deviceTotal: Long,
    val deviceUsed: Long,
    val deviceAvailable: Long,
)

/** 存储空间统计、格式化与环形图比例计算（纯逻辑，供 StoragePage 与单测共用） */
object StorageCalc {
    fun summarize(cacheBytes: Long, downloadBytes: Long, dev: StorageStats?): StorageSummary {
        val cache = cacheBytes.coerceAtLeast(0L)
        val dl = downloadBytes.coerceAtLeast(0L)
        val app = cache + dl
        val total = dev?.totalBytes?.coerceAtLeast(0L) ?: 0L
        val avail = dev?.availableBytes?.coerceIn(0L, total) ?: 0L
        val used = (total - avail).coerceAtLeast(0L)
        return StorageSummary(app, cache, dl, total, used, avail)
    }

    fun formatBytes(bytes: Long): String {
        val b = bytes.coerceAtLeast(0L)
        if (b < 1024L) return "${b}B"
        val kb = b / 1024.0
        if (kb < 1024.0) return formatDecimal(kb, 1) + "KB"
        val mb = kb / 1024.0
        if (mb < 1024.0) return formatDecimal(mb, 2) + "M"
        val gb = mb / 1024.0
        return formatDecimal(gb, 2) + "G"
    }

    fun percentText(part: Long, total: Long): String {
        if (total <= 0L || part <= 0L) return "0.0%"
        val pct = (part.toDouble() / total.toDouble() * 100.0).coerceIn(0.0, 100.0)
        return formatDecimal(pct, 1) + "%"
    }

    /** 返回 (应用占比, 设备其它已用占比, 设备可用占比)，三者之和为 1f */
    fun ringFractions(s: StorageSummary): Triple<Float, Float, Float> {
        if (s.deviceTotal <= 0L) {
            return if (s.appUsed > 0L) Triple(1f, 0f, 0f) else Triple(0f, 0f, 1f)
        }
        val total = s.deviceTotal.toFloat()
        val rawApp = (s.appUsed.toFloat() / total).coerceIn(0f, 1f)
        // 应用占用非零时至少给 1.5% 的可见弧段，避免在 256G/512G 硬盘上看不到色块
        val app = if (s.appUsed > 0L) rawApp.coerceAtLeast(0.015f) else 0f
        val avail = (s.deviceAvailable.toFloat() / total).coerceIn(0f, 1f - app)
        val otherUsed = (1f - app - avail).coerceAtLeast(0f)
        return Triple(app, otherUsed, avail)
    }

    private fun formatDecimal(value: Double, digits: Int): String {
        var factor = 1L
        repeat(digits) { factor *= 10L }
        val scaled = (value * factor).roundToLong()
        val intPart = scaled / factor
        val fracPart = (scaled % factor).toString().padStart(digits, '0')
        return "$intPart.$fracPart"
    }
}

/** 存储空间管理页进入动效的纯数学部分（错峰进度、数字滚动插值），供 StoragePage 与单测共用 */
object StorageReveal {
    /**
     * 把整条时间线 t ∈ [0, 1] 映射成第 [index] 个元素（共 [count] 个）自己的 0..1 进度。
     * 每个元素占时间线的 [span]，起点按 index 均匀错开，相邻元素互相重叠；第一个从 0 开始，最后一个在 1 结束。
     */
    fun stagger(t: Float, index: Int, count: Int, span: Float): Float {
        if (count <= 1) return t.coerceIn(0f, 1f)
        val s = span.coerceIn(0.05f, 1f)
        val start = (1f - s) * index.coerceIn(0, count - 1) / (count - 1)
        return ((t - start) / s).coerceIn(0f, 1f)
    }

    /** 数字滚动：从 [from] 按进度 [p] 走到 [to]；p ≥ 1 时精确落在 to，不会因为浮点误差停在差一点的地方 */
    fun lerpLong(from: Long, to: Long, p: Float): Long {
        if (p >= 1f) return to
        if (p <= 0f) return from
        return (from + (to - from).toDouble() * p).roundToLong().coerceAtLeast(0L)
    }
}

/** 应用内占用的分类（绘制顺序就是这里的顺序，图例另按大小排） */
enum class AppPart(val label: String) {
    AUDIO("歌曲缓存"),
    IMAGE("图片缓存"),
    OTHER_CACHE("其他缓存"),
    DOWNLOAD("下载的歌曲"),
    LIBRARY("歌单与播放记录"),
    PLUGIN("插件"),
    MIX("混音数据"),
    SKIN("皮肤与字体"),
    SETTINGS("设置与其他数据"),
    LOG("崩溃日志"),
}

/** 应用内占用统计：按目录归类累加文件大小（纯文件遍历，调用方放到 IO 线程） */
object AppUsageScan {
    private val filesParts = mapOf(
        "cache" to AppPart.LIBRARY,
        "plugins" to AppPart.PLUGIN,
        "mix" to AppPart.MIX,
        "skins" to AppPart.SKIN,
        "fonts" to AppPart.SKIN,
        "playlist_covers" to AppPart.SKIN,
        "bg.jpg" to AppPart.SKIN,
        "crash" to AppPart.LOG,
    )
    private val cacheParts = mapOf("audio" to AppPart.AUDIO, "img" to AppPart.IMAGE, "motion" to AppPart.IMAGE)

    /**
     * [extras] 是平台放在 files/cache 之外的设置、数据库文件（计入「设置与其他数据」）；
     * 下载目录落在 files 里时跳过，下载大小统一用 [downloadBytes]，避免重复计算。
     */
    fun scan(
        filesDir: File?,
        cacheDir: File?,
        extras: List<File>,
        downloadDir: File?,
        downloadBytes: Long,
    ): Map<AppPart, Long> {
        val out = LinkedHashMap<AppPart, Long>()
        AppPart.entries.forEach { out[it] = 0L }
        val skip = downloadDir?.let { canon(it) }
        fun add(part: AppPart, f: File) { out[part] = out.getValue(part) + sizeOf(f, skip) }
        filesDir?.listFiles()?.forEach { f -> add(filesParts[f.name] ?: AppPart.SETTINGS, f) }
        cacheDir?.listFiles()?.forEach { f -> add(cacheParts[f.name] ?: AppPart.OTHER_CACHE, f) }
        extras.forEach { add(AppPart.SETTINGS, it) }
        out[AppPart.DOWNLOAD] = out.getValue(AppPart.DOWNLOAD) + downloadBytes.coerceAtLeast(0L)
        return out
    }

    /** 文件或整个目录的大小；不跟随符号链接，跳过 [skip] 指向的目录 */
    fun sizeOf(f: File, skip: String? = null): Long = runCatching {
        if (!f.exists()) return@runCatching 0L
        if (skip != null && canon(f) == skip) return@runCatching 0L
        if (!f.isDirectory) return@runCatching f.length().coerceAtLeast(0L)
        if (isLink(f)) return@runCatching 0L
        var sum = 0L
        f.listFiles()?.forEach { sum += sizeOf(it, skip) }
        sum
    }.getOrDefault(0L)

    private fun canon(f: File): String = runCatching { f.canonicalPath }.getOrDefault(f.absolutePath)
    private fun isLink(f: File): Boolean = runCatching {
        val parent = f.parentFile ?: return@runCatching false
        canon(f) != File(File(canon(parent)), f.name).path
    }.getOrDefault(false)

    fun total(parts: Map<AppPart, Long>): Long = parts.values.sumOf { it.coerceAtLeast(0L) }

    /** 图例：去掉 0 字节的分类，按大小从大到小 */
    fun legend(parts: Map<AppPart, Long>): List<Pair<AppPart, Long>> =
        parts.entries.filter { it.value > 0L }.sortedByDescending { it.value }.map { it.key to it.value }

    /**
     * 每个分类在环上的占比（按 [AppPart] 顺序，和为 1；全部为 0 时全是 0）。
     * 非零分类至少给 [minFrac] 的可见弧段，再按比例把其它段压回去。
     */
    fun fractions(parts: Map<AppPart, Long>, minFrac: Float = .012f): Map<AppPart, Float> {
        val total = total(parts)
        if (total <= 0L) return AppPart.entries.associateWith { 0f }
        val raw = AppPart.entries.associateWith { (parts[it] ?: 0L).coerceAtLeast(0L).toFloat() / total }
        val small = raw.filterValues { it > 0f && it < minFrac }.keys
        val boosted = small.size * minFrac
        val restSum = raw.filterKeys { it !in small }.values.sum()
        val scale = if (restSum > 0f) ((1f - boosted) / restSum).coerceAtLeast(0f) else 0f
        return raw.mapValues { (k, v) -> if (k in small) minFrac else v * scale }
    }
}
