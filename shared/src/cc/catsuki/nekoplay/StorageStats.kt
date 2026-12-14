package cc.catsuki.nekoplay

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
