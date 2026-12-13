package cc.catsuki.nekoplay

/** 原生高频数据绑定与表达式求值（60fps 渲染直驱，JS 零帧循环） */
object PluginBindings {
    data class Ctx(
        val pid: String, val hovered: Boolean = false, val locked: Boolean = false,
        val playing: Boolean = false, val hasTranslation: Boolean = false, val track: Track? = null,
        val lyricCurrent: String = "", val lyricNext: String = "", val lyricTranslation: String = "",
    )

    /** 奇偶固定槽位算法（如类 QQ 双行交错歌词）：偶数句永在 even(0) 槽，奇数句永在 odd(1) 槽 */
    fun lyricSlotIndex(cur: Int, count: Int, parity: Int): Int? {
        if (count <= 0) return null
        val c = cur.coerceIn(0, count - 1)
        val next = (c + 1).takeIf { it < count }
        return if (c % 2 == parity) c else next
    }

    fun wordProgress(line: LyricLine?, posMs: Long, nextLineMs: Long, karaokeWordsOnly: Boolean = false): Float {
        if (line == null) return 0f
        val words = line.words
        if (!words.isNullOrEmpty()) {
            val total = words.sumOf { it.s.length }
            if (total > 0) {
                var done = 0f
                for (w in words) done += w.s.length * ((posMs - w.t).toFloat() / w.d.coerceAtLeast(1L)).coerceIn(0f, 1f)
                return (done / total).coerceIn(0f, 1f)
            }
        }
        if (karaokeWordsOnly) return 1f
        return ((posMs - line.t).toFloat() / (nextLineMs - line.t).coerceAtLeast(300L)).coerceIn(0f, 1f)
    }

    fun evalBool(expr: String, ctx: Ctx): Boolean {
        val trimmed = expr.trim()
        if (trimmed.isEmpty()) return true
        return trimmed.split("||").any { orPart -> orPart.split("&&").all { evalAtom(it.trim(), ctx) } }
    }

    private fun evalAtom(raw: String, ctx: Ctx): Boolean {
        if (raw.isEmpty()) return true
        if (raw.startsWith("!")) return !evalAtom(raw.substring(1).trim(), ctx)
        return when (raw) {
            "true" -> true; "false" -> false
            "\$window.hovered" -> ctx.hovered; "\$window.locked" -> ctx.locked
            "\$player.playing" -> ctx.playing; "\$lyric.hasTranslation" -> ctx.hasTranslation
            else -> if (raw.startsWith("\$store.")) PluginExtV4.readStoreBool(ctx.pid, raw.removePrefix("\$store."), false) else false
        }
    }

    fun evalText(tpl: String, ctx: Ctx): String {
        if ('$' !in tpl) return tpl
        fun resolve(token: String): String = when (token) {
            "\$track.title" -> ctx.track?.title ?: "NEKOPLAY"
            "\$track.artist" -> ctx.track?.artist ?: ""
            "\$track.album" -> ctx.track?.album ?: ""
            "\$lyric.current" -> ctx.lyricCurrent
            "\$lyric.next" -> ctx.lyricNext
            "\$lyric.translation" -> ctx.lyricTranslation
            else -> if (token.startsWith("\$store.")) PluginExtV4.readStoreString(ctx.pid, token.removePrefix("\$store."), "") else token
        }
        if (tpl.startsWith("$") && " " !in tpl && "{{" !in tpl) return resolve(tpl)
        return Regex("""\{\{(\$[a-zA-Z0-9_.-]+)\}\}""").replace(tpl) { m -> resolve(m.groupValues[1]) }
    }
}
