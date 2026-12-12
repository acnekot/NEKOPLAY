package cc.catsuki.nekoplay

/** 播放页开合、滑条提示、歌词翻译字号的词条；I18nDict 的 en / ja 会合并进来 */
internal object I18nPlayerDict {
    val en: Map<String, String> = mapOf(
        "播放页跟手下滑" to "Swipe down to close player",
        "手机上点播放条从底部滑上来打开；在播放页上往下拖，页面跟着手指走，松手收起或弹回" to
            "On phones the player slides up from the mini bar; drag it down and it follows your finger, closing or springing back when you let go",
        "长按后再拖动" to "Long-press, then drag",
        "歌词翻译字号" to "Lyric translation size",
        "只改译文，原文大小不变；拖到最左边是默认大小" to "Only changes the translation; the original lyrics keep their size. Drag all the way left for the default size",
    )

    val ja: Map<String, String> = mapOf(
        "播放页跟手下滑" to "下にスワイプして再生画面を閉じる",
        "手机上点播放条从底部滑上来打开；在播放页上往下拖，页面跟着手指走，松手收起或弹回" to
            "スマホではミニバーをタップすると画面の下からスライドして開きます。下にドラッグすると指に付いて動き、離すと閉じるか元に戻ります",
        "长按后再拖动" to "長押ししてからドラッグ",
        "歌词翻译字号" to "歌詞の翻訳の文字サイズ",
        "只改译文，原文大小不变；拖到最左边是默认大小" to "翻訳だけを変更し、原文のサイズは変わりません。左端までドラッグすると既定のサイズです",
    )
}
