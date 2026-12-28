package cc.catsuki.nekoplay

import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File

/**
 * 崩溃记录和「连续打不开」计数（安全模式靠它判断）。
 *
 * 刻意不依赖 Plat.impl、设置和插件：各端在启动最早处调用 [install]（那时 Plat.impl 还没赋值），
 * 各端的全局未捕获异常处理器交给 [record] 同步写一份到 crash 目录，再交还原来的处理器。
 *
 * 连续启动失败的算法：
 * - 界面开始启动时 [uiStart] 记一个「启动中」标记；界面画出来撑过 [STABLE_MS] 就 [stable]，失败次数清零
 * - 启动阶段（还没稳定、进程起来 [BOOT_WINDOW_MS] 内）的崩溃 +1
 * - 下次进程起来发现「启动中」标记还在（原生崩溃、被系统杀掉，没走到崩溃处理器）也 +1
 * - 用户自己离开界面（退到后台、关窗口）[left] 只清标记，不算失败
 * 连续失败达到 [SAFE_AFTER] 次，这次启动进安全模式
 */
object CrashLog {
    class Entry(val file: File, val at: Long, val head: String, val text: String)

    /** 最多保留几条 */
    const val KEEP = 10
    /** 连续几次打不开就进安全模式 */
    const val SAFE_AFTER = 2
    /** 界面画出来后再撑过这么久，算这次启动成功 */
    const val STABLE_MS = 8_000L
    /** 进程起来这么久之内的崩溃才算启动崩溃（安卓只为后台播放起进程时也会走到这里） */
    const val BOOT_WINDOW_MS = 60_000L
    /** 一条记录最多存这么多字（栈溢出时堆栈很长） */
    private const val MAX_CHARS = 64_000

    @Volatile private var dir: File? = null
    private var device = ""
    private var startAt = 0L
    @Volatile private var stableNow = false
    /** 这次启动要进安全模式（[install] 时算好） */
    @Volatile var safe = false; private set
    /** 这次启动前已经连续打不开几次 */
    @Volatile var streak = 0; private set
    /** 记录有增删就 +1，界面据此刷新 */
    val rev = MutableStateFlow(0)

    private data class State(val streak: Int = 0, val pending: Boolean = false, val seen: Long = 0L, val exitSeen: Long = 0L)

    fun install(dir: File, device: String, now: Long = System.currentTimeMillis()) {
        this.dir = dir; this.device = device; startAt = now; stableNow = false
        runCatching {
            dir.mkdirs()
            val st = readState()
            // 上次界面开着、既没稳定也没正常离开就没了：原生崩溃或被系统杀，崩溃处理器没机会记
            val s = if (st.pending) st.streak + 1 else st.streak
            streak = s
            safe = s >= SAFE_AFTER
            writeState(st.copy(streak = s, pending = false))
        }
    }

    /** 界面开始启动（安卓主界面、桌面窗口、iOS 主界面） */
    fun uiStart() = update { it.copy(pending = true) }

    /** 界面画出来并撑过 [STABLE_MS]：这次启动成功，连续失败清零 */
    fun stable() {
        stableNow = true; streak = 0
        update { it.copy(streak = 0, pending = false) }
    }

    /** 用户自己离开界面：还没稳定也不算打不开 */
    fun left() = update { it.copy(pending = false) }

    /** 全局未捕获异常处理器调用：同步写一份记录。这里自己出错也不能再抛，否则会盖掉原来的崩溃 */
    fun record(thread: String, e: Throwable, now: Long = System.currentTimeMillis()) {
        runCatching { save(now, format("crash", thread, now, e.stackTraceToString())) }
        val boot = !stableNow && now - startAt < BOOT_WINDOW_MS
        update { if (boot) it.copy(streak = it.streak + 1, pending = false) else it.copy(pending = false) }
    }

    /** 系统事后告诉我们的退出原因（安卓的原生崩溃、ANR）：同一条只记一次 */
    fun external(at: Long, kind: String, body: String) {
        val st = readState()
        if (at <= st.exitSeen) return
        if (list().any { kotlin.math.abs(it.at - at) < 10_000L }) { update { it.copy(exitSeen = maxOf(it.exitSeen, at)) }; return }
        runCatching { save(at, format(kind, "-", at, body)) }
        update { it.copy(exitSeen = maxOf(it.exitSeen, at)) }
    }

    /** 系统退出原因已经看到哪一刻（只看更新的） */
    fun exitSeen(): Long = readState().exitSeen

    fun format(kind: String, thread: String, at: Long, body: String): String = buildString {
        append("NEKOPLAY ").append(kind).append('\n')
        append("time: ").append(stamp(at)).append('\n')
        append("version: ").append(APP_VERSION).append(" · build ").append(BuildNumber.raw)
        BuildMeta.COMMIT.takeIf { it.isNotEmpty() }?.let { append(" · ").append(it.take(7)) }
        BuildMeta.RUN.takeIf { it.isNotEmpty() }?.let { append(" · run ").append(it) }
        append(" · ").append(BuildMeta.CHANNEL).append('\n')
        append("device: ").append(device).append('\n')
        append("thread: ").append(thread).append('\n')
        if (startAt > 0L && at >= startAt) append("uptime: ").append((at - startAt) / 1000L).append("s\n")
        append('\n').append(redact(body).take(MAX_CHARS))
    }

    /** 最近的记录，新的在前 */
    fun list(): List<Entry> {
        val d = dir ?: return emptyList()
        return (d.listFiles() ?: emptyArray()).filter { it.name.startsWith("crash-") && it.name.endsWith(".txt") }.mapNotNull { f ->
            runCatching {
                val at = f.name.removePrefix("crash-").removeSuffix(".txt").toLong()
                val t = redact(f.readText())
                Entry(f, at, headOf(t), t)
            }.getOrNull()
        }.sortedByDescending { it.at }
    }

    /** 还没看过的新记录有几条（启动时提示一次） */
    fun fresh(): Int { val seen = readState().seen; return list().count { it.at > seen } }

    fun markSeen() { val top = list().firstOrNull()?.at ?: return; update { it.copy(seen = maxOf(it.seen, top)) } }

    fun clear() {
        list().forEach { it.file.delete() }
        rev.value++
    }

    /** 所有记录拼成一段文字（复制、导出用） */
    fun report(entries: List<Entry> = list()): String =
        if (entries.isEmpty()) "-\n" else entries.joinToString("\n----\n\n") { it.text.trimEnd() + "\n" }

    /** 记录里的那一行异常（堆栈第一行），列表里当标题 */
    fun headOf(text: String): String {
        val body = text.substringAfter("\n\n", text)
        return body.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.take(200) ?: ""
    }

    fun stamp(at: Long): String = runCatching { java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(java.util.Date(at)) }.getOrDefault("$at")

    /** 和请求记录一样给凭据打码；打码本身出错就原样返回 */
    private fun redact(s: String): String = runCatching { Debug.redact(s) }.getOrDefault(s)

    private fun save(at: Long, text: String) {
        val d = dir ?: return
        d.mkdirs()
        File(d, "crash-$at.txt").writeText(text)
        (d.listFiles() ?: emptyArray()).filter { it.name.startsWith("crash-") && it.name.endsWith(".txt") }
            .sortedByDescending { it.name.removePrefix("crash-").removeSuffix(".txt").toLongOrNull() ?: 0L }
            .drop(KEEP).forEach { it.delete() }
        rev.value++
    }

    private fun update(f: (State) -> State) {
        runCatching { synchronized(this) { writeState(f(readState())) } }
    }

    private fun readState(): State {
        val d = dir ?: return State()
        val m = runCatching { File(d, "state").readText().lines().filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=').trim() } }.getOrNull()
            ?: return State()
        return State(m["streak"]?.toIntOrNull() ?: 0, m["pending"] == "1", m["seen"]?.toLongOrNull() ?: 0L, m["exitSeen"]?.toLongOrNull() ?: 0L)
    }

    private fun writeState(s: State) {
        val d = dir ?: return
        File(d, "state").writeText("streak=${s.streak}\npending=${if (s.pending) 1 else 0}\nseen=${s.seen}\nexitSeen=${s.exitSeen}\n")
    }
}
