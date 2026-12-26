package cc.catsuki.nekoplay

/** 电脑版 CD 播放（CdPage / CdLib）的词条；I18nDict 的 en / ja 会合并进来 */
internal object I18nCdDict {
    val en: Map<String, String> = mapOf(
        "CD 播放" to "CD Player", "音乐 CD" to "Audio CD", "音轨" to "Track", "光驱" to "Optical Drive",
        "光驱里没有音乐 CD" to "No audio CD in the drive", "光驱里没有音乐 CD，放进去后会自动显示" to "No audio CD in the drive. Insert one and it shows up here.",
        "没有找到光驱" to "No optical drive found", "正在查专辑信息…" to "Looking up album info…", "没查到专辑信息" to "No album info found",
        "重新查询" to "Look Up Again", "弹出" to "Eject", "弹不出来，试试按光驱上的按钮" to "Couldn't eject. Try the button on the drive.",
        "光驱里没有这张 CD" to "This CD isn't in the drive", "读不了这条音轨" to "Can't read this track",
        "读光驱里的音乐 CD，联网查专辑、封面和歌词" to "Play audio CDs and look up album, cover and lyrics online",
    )

    val ja: Map<String, String> = mapOf(
        "CD 播放" to "CD プレーヤー", "音乐 CD" to "音楽 CD", "音轨" to "トラック", "光驱" to "光学ドライブ",
        "光驱里没有音乐 CD" to "音楽 CD が入っていません", "光驱里没有音乐 CD，放进去后会自动显示" to "音楽 CD が入っていません。入れると自動で表示されます。",
        "没有找到光驱" to "光学ドライブが見つかりません", "正在查专辑信息…" to "アルバム情報を検索中…", "没查到专辑信息" to "アルバム情報が見つかりません",
        "重新查询" to "再検索", "弹出" to "取り出す", "弹不出来，试试按光驱上的按钮" to "取り出せません。ドライブのボタンを押してください。",
        "光驱里没有这张 CD" to "この CD はドライブにありません", "读不了这条音轨" to "このトラックを読み取れません",
        "读光驱里的音乐 CD，联网查专辑、封面和歌词" to "音楽 CD を再生し、アルバム・ジャケット・歌詞をオンラインで検索",
    )
}
