package cc.catsuki.nekoplay

/** 一条改动属于哪种，[sign] 是更新页行首的记号。改进、变更和说不准的都算 [EDIT]；修复常常只写了原来的毛病，单独一种才看得懂 */
enum class ChangeKind(val sign: String, val label: String) { ADD("+", "新增"), DROP("-", "去掉"), EDIT("~", "改动"), FIX("*", "修复") }

/** 更新摘要里的一行；[key] 只用来比两条是不是同一条，不管加粗、反引号、链接这些写法 */
class Change(val kind: ChangeKind, text: String) {
    val text: String = plain(text)
    val key: String = this.text.filterNot { it.isWhitespace() || it in "*`" }

    /** 显示用的短句：取第一句；还太长就停在冒号、分号，再不行停在逗号，最后才硬截 */
    val brief: String get() {
        // 去掉的那几条会划掉显示，开头的「去掉」留着就成了反话
        val s = if (kind == ChangeKind.DROP) text.replace(dropWord, "") else text
        val first = s.substringBefore('。').trim().trimEnd('：', ':', '；')
        if (first.length <= BRIEF) return first
        val stop = listOf('：', '；').map { first.indexOf(it, SHORTEST) }.filter { it in SHORTEST..BRIEF }.minOrNull()
        if (stop != null) return first.take(stop)
        val head = first.take(BRIEF - 1)
        return head.take(head.lastIndexOf('，').takeIf { it >= BRIEF / 2 } ?: head.length).trimEnd('、', '（', ' ') + "…"
    }

    private companion object {
        const val BRIEF = 56
        const val SHORTEST = 6
        val linkRe = Regex("""\[([^\]]+)]\([^)]*\)""")
        val dropWord = Regex("""^(去掉了?|移除了?)[：:]?\s*""")
        val prRe = Regex("""\s*\(#\d+\)$""")
        fun plain(s: String) = s.replace(linkRe, "$1").replace("**", "").replace("`", "").replace(prRe, "").trim()
    }
}

/** 从 [from] 到 [to] 变了什么；from 为 null 是不知道上一版是哪个 */
class ChangeSet(val from: String?, val to: String, val list: List<Change>)

/**
 * 更新日志、Release 说明、Canary 的提交标题 → 一行一条的改动。
 * 是哪种只看小标题：「新增」「移除」「修复」，其余小标题一律算改动；没有小标题的（提交标题）看开头的写法，规矩在 CONTRIBUTING。
 */
internal object ChangeLog {
    private val sectionRe = Regex("""^## \[([^\]]+)]""")
    private val headRe = Regex("""^#{2,6}\s+(.+)$""")
    private val itemRe = Regex("""^[-*]\s+(.+)$""")
    private val addRe = Regex("""^(新增|加(?![载快速密强固重粗大宽]))""")
    private val dropRe = Regex("""^(去掉|移除)[：:「]""")
    private val fixRe = Regex("""^修(?!改)""")
    /** 说明末尾的校验说明、「构建自」不算改动 */
    private const val END = "---"

    fun parse(md: String): List<Change> {
        var head: ChangeKind? = null
        val out = mutableListOf<Change>()
        for (raw in md.lineSequence()) {
            val l = raw.trim()
            if (l == END) break
            val h = headRe.find(l)
            if (h != null) { head = kindOf(h.groupValues[1].trim()); continue }
            val s = itemRe.find(l)?.groupValues?.get(1) ?: continue
            out += Change(head ?: guess(s), s)
        }
        return out
    }

    private fun kindOf(head: String) = when (head) {
        "新增", "新功能" -> ChangeKind.ADD
        "移除", "去掉" -> ChangeKind.DROP
        "修复" -> ChangeKind.FIX
        else -> ChangeKind.EDIT
    }

    private fun guess(title: String) = when {
        addRe.containsMatchIn(title) -> ChangeKind.ADD
        dropRe.containsMatchIn(title) -> ChangeKind.DROP
        fixRe.containsMatchIn(title) -> ChangeKind.FIX
        else -> ChangeKind.EDIT
    }

    /** 完整的更新日志里，比 [after] 新、不超过 [upTo] 的各版写了什么；[unreleased]：要不要「未发布」那一节 */
    fun between(log: String, after: String, upTo: String, unreleased: Boolean): List<Change> {
        val out = StringBuilder()
        var on = false
        for (l in log.lineSequence()) {
            val v = sectionRe.find(l)?.groupValues?.get(1)
            if (v != null) {
                on = if (v == UNRELEASED) unreleased else '-' !in v && PluginSubs.newer(v, after) && !PluginSubs.newer(v, upTo)
                continue
            }
            if (on) out.append(l).append('\n')
        }
        return parse(out.toString())
    }

    /** [new] 里 [old] 没有的。意思差不多、只是改过措辞的那种，本来就有，算改动，不算新增或去掉 */
    fun minus(new: List<Change>, old: List<Change>): List<Change> {
        val had = old.mapTo(HashSet()) { it.key }
        val now = new.mapTo(HashSet()) { it.key }
        val gone = old.filter { it.key !in now }.map { pairs(it.key) }
        return new.filter { it.key !in had }.map { n ->
            val p = pairs(n.key)
            if (n.kind in FRESH && gone.any { alike(p, it) }) Change(ChangeKind.EDIT, n.text) else n
        }
    }

    private fun pairs(s: String): Set<String> = s.windowed(2).toSet()
    private fun alike(a: Set<String>, b: Set<String>): Boolean = a.isNotEmpty() && b.isNotEmpty() && 2f * a.count { it in b } / (a.size + b.size) >= .6f

    /** 收起时先看的几条：每种都露一点，去掉的不会被一长串改动挤到看不见 */
    fun head(list: List<Change>, max: Int): List<Change> {
        val by = ChangeKind.entries.map { k -> list.filter { it.kind == k } }
        val take = IntArray(by.size)
        var left = minOf(max, list.size)
        while (left > 0) for (i in by.indices) if (left > 0 && take[i] < by[i].size) { take[i]++; left-- }
        return by.flatMapIndexed { i, l -> l.take(take[i]) }
    }

    private val FRESH = setOf(ChangeKind.ADD, ChangeKind.DROP)
    private const val UNRELEASED = "未发布"
}
