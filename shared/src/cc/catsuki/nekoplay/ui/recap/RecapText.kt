package cc.catsuki.nekoplay

/** 带数字的文案：词条里用 %s 占位，按顺序填 */
internal fun trf(s: String, vararg a: Any): String = a.fold(tr(s)) { x, v -> x.replaceFirst("%s", "$v") }

/** 时长拆成「数字 + 单位」，大字号排版用；满 1000 小时就不写分钟了 */
internal fun timeParts(sec: Long): List<Pair<String, String>> {
    val h = sec / 3600; val m = sec % 3600 / 60
    return when {
        h > 0 -> listOfNotNull("$h" to "小时", ("$m" to "分钟").takeIf { m > 0 && h < 1000 })
        sec >= 60 -> listOf("$m" to "分钟")
        else -> listOf("$sec" to "秒")
    }
}

internal fun timeText(sec: Long): String = timeParts(sec).joinToString(" ") { (n, u) -> "$n ${tr(u)}" }

private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
private val WEEK_EN = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")

/** yyyy-MM-dd → 12 月 6 日 / Dec 6 / 12月6日 */
internal fun dayText(d: String): String {
    val m = d.substring(5, 7).toInt(); val n = d.substring(8, 10).toInt()
    return when (I18n.active) { I18n.EN -> "${MONTHS[m - 1]} $n"; I18n.JA -> "${m}月${n}日"; else -> "$m 月 $n 日" }
}

internal fun weekText(d: String): String {
    val w = Recap.weekday(Recap.epochDay(d))
    return when (I18n.active) { I18n.EN -> WEEK_EN[w]; I18n.JA -> "月火水木金土日"[w] + "曜日"; I18n.ZH_TW -> "週" + "一二三四五六日"[w]; else -> "周" + "一二三四五六日"[w] }
}

/** 有听歌的头一天到最后一天 */
internal fun spanText(r: YearRecap): String = if (r.first == r.last) dayText(r.first) else "${dayText(r.first)} – ${dayText(r.last)}"

/** 分享图片时带的文字 */
internal fun recapShareText(r: YearRecap): String = buildList {
    add("NEKOPLAY · " + trf("%s 年度总结", r.year))
    add(timeText(r.total) + " · " + trf("%s 首歌", r.songCount))
    r.songs.firstOrNull()?.let { add(tr("最常听的歌") + ": ${it.t.title} — ${it.t.artist}") }
}.joinToString("\n")
