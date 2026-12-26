package cc.catsuki.nekoplay

import androidx.compose.runtime.mutableStateMapOf

/** 歌词时间偏移：每首歌单独记（毫秒，正数 = 歌词提前出现） */
object LyricOffset {
    private val map = mutableStateMapOf<String, Long>()
    private val k get() = Plat.prefs("lyricOffset")
    /** 歌词实际用的偏移：这首歌自己的偏移 + 当前 AirPlay 设备的微调（#145） */
    fun of(id: String): Long = song(id) + AudioOut.lyricMs
    /** 只算这首歌自己记的偏移（改偏移时用这个，免得把设备微调存进歌里） */
    fun song(id: String): Long = map[id] ?: k.getLong(id, 0L).also { if (it != 0L) map[id] = it }
    fun set(id: String, ms: Long) { map[id] = ms; k.edit().apply { if (ms == 0L) remove(id) else putLong(id, ms) }.apply() }
}

/** 歌词偏移面板：大读数 + 实时预览当前句 + 可拖的刻度尺 + 微调键（见 LyricOffsetPanel.kt），改动马上生效、每首歌单独记 */
fun offsetSheet(nav: Nav, t: Track) {
    nav.sheet = SheetSpec("歌词偏移", listOf(t.title, t.artist).filter { it.isNotBlank() }.joinToString(" · "), emptyList(), body = { LyricOffsetPanel(t) })
}
