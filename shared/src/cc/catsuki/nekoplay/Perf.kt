package cc.catsuki.nekoplay

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File

/**
 * 一次性能采样。null = 这台设备 / 这个平台读不到这一项（界面上整项不显示，不再显示 0 或「不可读」）。
 * 例：iOS 没有 GPU 耗时和 GPU 占用率，桌面版没有 GPU 耗时，安卓 12 以下没有 GPU 耗时
 */
data class PerfStat(
    val cpu: Float? = null,
    val cpuPeak: Float? = null,
    /** 屏幕上真正能显示出来的帧数：GPU 跟不上时按 GPU 每秒画得完几帧算 */
    val fps: Int? = null,
    /** 应用交给系统的帧数；只在比 [fps] 多（GPU 跟不上、多出来的帧画不完）时才有值 */
    val drawnFps: Int? = null,
    val frameMs: Float? = null,
    val gpuMs: Float? = null,
    val jank: Int? = null,
    val gpu: String? = null,
    val pss: Long? = null,
    val heapMb: Long? = null,
    val coldStartMs: Long? = null,
    /** 至少采过一次（还没采样时什么都不知道，不能据此判断「读不到」） */
    val sampled: Boolean = false,
)

/** 性能监测：每秒统计本进程 CPU、实际渲染帧数、每帧耗时和 GPU 耗时（系统 FrameMetrics）、卡顿帧、内存（RSS/堆）与冷启动耗时 */
object Perf {
    val stat = MutableStateFlow(PerfStat())
    val overlay = MutableStateFlow(false)
    /** 设置页性能区、基准测试等「临时在看」的数量；为 0 且浮窗关着时采样线程挂起，不再每秒读 /proc、起 ps */
    val watchers = MutableStateFlow(0)
    /** 当前是否需要采样（安卓据此挂 / 摘 FrameMetrics 监听） */
    val active = combine(overlay, watchers) { o, w -> o || w > 0 }
    private var frames = 0; private var totalNs = 0L; private var gpuNs = 0L; private var jank = 0
    /** 平台自己在报帧（桌面版）：界面里不用再逐帧数，一数就会逼着整个窗口每帧重画，读数全是自己带出来的 */
    @kotlin.concurrent.Volatile var fed = false
    /** 有没有平台给过帧数据 / GPU 耗时：从来没给过就当这台设备读不到 */
    private var framed = false; private var gpuTimed = false
    private var lastTicks = -1L; private var lastAt = 0L; private var peak = 0f
    private var launchNs = 0L
    @kotlin.concurrent.Volatile var coldStartMs: Long = 0L
        private set
    private val cores = Runtime.getRuntime().availableProcessors()
    private val lock = Any()

    /** 进程入口调用：记录冷启动起点 */
    fun markLaunch() { if (launchNs == 0L) launchNs = System.nanoTime() }

    /** 首页首帧绘制完成后调用：记录冷启动耗时（毫秒） */
    fun markHomeReady() {
        if (coldStartMs == 0L && launchNs != 0L) {
            coldStartMs = ((System.nanoTime() - launchNs) / 1_000_000L).coerceAtLeast(1L)
        }
    }

    /**
     * 安卓一帧算不算卡：CPU 这段（从预定垂直同步到交出这一帧）超过截止时间，或者 GPU 画这一帧就超过截止时间。
     * 以前只看 CPU 这段，GPU 画不完的帧不算掉帧，浮窗显示 120 帧、屏幕上实际只有 30 多帧
     */
    fun late(totalNs: Long, gpuNs: Long, deadlineNs: Long) = totalNs > deadlineNs || gpuNs > deadlineNs

    /**
     * 每秒真正显示得出来的帧数：GPU 一帧接一帧地画，一秒最多画完 1 秒 ÷ 平均每帧 GPU 耗时 帧；
     * 应用交出去的帧比这多时，多出来的屏幕上看不到
     */
    fun shownFps(frames: Int, gpuNs: Long): Int =
        if (frames <= 0 || gpuNs <= 1_000_000_000L) frames else (frames * 1_000_000_000L / gpuNs).toInt().coerceAtLeast(1)

    /** 平台每渲染一帧调用一次：总耗时、GPU 耗时、是否超时（卡顿） */
    fun frame(totalNs: Long, gpuNs: Long, late: Boolean) {
        synchronized(lock) {
            frames++; this.totalNs += totalNs; this.gpuNs += gpuNs; if (late) jank++
            framed = true; if (gpuNs > 0) gpuTimed = true
        }
    }

    fun start() = CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
        while (true) {
            if (!overlay.value && watchers.value <= 0) {
                active.first { it }
                lastTicks = -1L; synchronized(lock) { frames = 0; totalNs = 0; gpuNs = 0; jank = 0 }
            }
            delay(1000)
            var cpu: Float? = null
            runCatching {
                val s = File("/proc/self/stat").readText()
                val f = s.substring(s.lastIndexOf(')') + 2).split(' ')
                val ticks = f[11].toLong() + f[12].toLong()
                val now = System.nanoTime()
                cpu = if (lastTicks >= 0) (ticks - lastTicks) / 100f / ((now - lastAt) / 1e9f) / cores * 100 else 0f
                lastTicks = ticks; lastAt = now
            }
            var mem = runCatching { procMemMb() }.getOrNull()
            // 桌面版 / iOS 没有 /proc：用平台自己的接口
            runCatching { Plat.impl.cpuMem() }.getOrNull()?.let { (c0, m) -> cpu = c0; mem = m }
            cpu?.let { if (it > peak) peak = it }
            val heap = runCatching { Plat.impl.heapMb() }.getOrDefault(0L)
            synchronized(lock) {
                stat.value = sample(cpu, peak, mem, heap)
                frames = 0; totalNs = 0; gpuNs = 0; jank = 0   // 掉帧数按每秒算，不累计
            }
        }
    }

    private fun sample(cpu: Float?, peak: Float, mem: Long?, heap: Long) = PerfStat(
        cpu = cpu, cpuPeak = cpu?.let { peak },
        fps = if (framed) shownFps(frames, gpuNs) else null,
        drawnFps = if (framed) frames.takeIf { it > shownFps(frames, gpuNs) } else null,
        frameMs = if (framed) (if (frames == 0) 0f else totalNs / frames / 1e6f) else null,
        gpuMs = if (gpuTimed) (if (frames == 0) 0f else gpuNs / frames / 1e6f) else null,
        jank = if (framed) jank else null,
        gpu = gpu(),
        pss = mem?.takeIf { it > 0 },
        heapMb = heap.takeIf { it > 0 },
        coldStartMs = coldStartMs.takeIf { it > 0 },
        sampled = true,
    )

    /** 安卓：PSS（smaps_rollup，安卓 10+），读不到退回 RSS（/proc/self/status） */
    private fun procMemMb(): Long? {
        val rollup = runCatching {
            File("/proc/self/smaps_rollup").readLines().first { it.startsWith("Pss:") }.split(Regex("\\s+"))[1].toLong() / 1024
        }.getOrNull()
        return rollup ?: runCatching {
            File("/proc/self/status").readLines().first { it.startsWith("VmRSS") }.split(Regex("\\s+"))[1].toLong() / 1024
        }.getOrNull()
    }

    private val gpuPaths = listOf("/sys/kernel/ged/hal/gpu_utilization", "/sys/class/misc/mali0/device/utilization", "/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage", "/sys/kernel/gpu/gpu_busy")
    private fun gpu(): String? {
        for (p in gpuPaths) runCatching { val v = File(p).readText().trim(); if (v.isNotEmpty()) return v.split(Regex("\\s+")).first().replace("%", "") + "%" }
        return null
    }

    /** 设置页性能区：只列读得到的项，读不到的整项不显示；一行都没有就返回空串 */
    fun line(s: PerfStat, desktop: Boolean = Plat.isDesktop): String {
        val mem = if (desktop) s.pss?.let { m -> "RSS ${m}MB" + (s.heapMb?.let { "（堆 ${it}MB）" } ?: "") }
            else s.pss?.let { "内存 ${it}MB" }
        return rows(
            listOf(s.cpu?.let { "CPU %.1f%%（峰值 %.0f%%）".format(it, s.cpuPeak ?: it) }, s.fps?.let { "$it 帧/秒" + (s.drawnFps?.let { d -> "（交出 $d 帧，GPU 来不及画）" } ?: "") }),
            listOf(s.frameMs?.let { (if (desktop) "每帧耗时 %.1fms" else "每帧间隔 %.1fms").format(it) }, s.gpuMs?.let { "GPU %.1fms".format(it) }, s.jank?.let { "掉帧 $it/秒" }),
            listOf(mem, s.coldStartMs?.let { "启动 ${it}ms" }, s.gpu?.let { "GPU $it" }),
        )
    }

    /** 左下角性能浮窗（更紧凑），规则同 [line] */
    fun overlayText(s: PerfStat): String = rows(
        listOf(s.cpu?.let { "CPU %.0f%%".format(it) }, s.fps?.let { "${it}fps" + (s.drawnFps?.let { d -> "（交出$d）" } ?: "") }),
        listOf(s.frameMs?.let { "帧 %.1fms".format(it) }, s.gpuMs?.let { "GPU %.1fms".format(it) }, s.jank?.let { "掉帧$it/s" }),
        listOf(s.gpu?.let { "GPU $it" }, s.pss?.let { "内存 ${it}M" }),
        sep = "  ",
    )

    /** 浮窗里能显示的项（给开关的说明文字用）；没采样过时按常见情况猜 */
    fun overlayItems(s: PerfStat): List<String> =
        if (!s.sampled) listOf("CPU", "帧率", "内存")
        else listOfNotNull(s.cpu?.let { "CPU" }, s.fps?.let { "帧率" }, s.pss?.let { "内存" }, (s.gpu ?: s.gpuMs)?.let { "GPU" })

    /** 采样过且一项都读不到时，浮窗没有意义：设置里不给开关 */
    fun overlayUseful(s: PerfStat) = !s.sampled || overlayText(s).isNotEmpty()

    /** 每行用分隔符拼起来；前一项以全角括号结尾时省掉分隔符前的空格（「（峰值 40%）· 60 帧/秒」） */
    private fun rows(vararg rows: List<String?>, sep: String = " · ") = rows.map { r ->
        r.filterNotNull().fold("") { acc, part ->
            when { acc.isEmpty() -> part; acc.endsWith("）") -> acc + sep.trimStart() + part; else -> acc + sep + part }
        }
    }.filter { it.isNotEmpty() }.joinToString("\n")
}
