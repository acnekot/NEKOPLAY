package cc.catsuki.nekoplay

/** 播放页开合、手势提示、歌词翻译字号的词条；I18nDict 的 en / ja 会合并进来 */
internal object I18nPlayerDict {
    val en: Map<String, String> = mapOf(
        "播放页跟手下滑" to "Swipe down to close player",
        "手机上点播放条淡入打开；按住顶栏往下拖，或长按页面再往下拖，播放页跟着手指走，松手收起或弹回" to
            "On phones the player fades in from the mini bar; drag the top bar down, or long-press the page and then drag, and it follows your finger, closing or springing back when you let go",
        "往下拖可以收起" to "Drag down to close",
        "长按后往下拖，可以收起播放页" to "Long-press, then drag down to close the player",
        "歌词翻译字号" to "Lyric translation size",
        "只改译文，原文大小不变；拖到最左边是默认大小" to "Only changes the translation; the original lyrics keep their size. Drag all the way left for the default size",
    )

    val ja: Map<String, String> = mapOf(
        "播放页跟手下滑" to "下にスワイプして再生画面を閉じる",
        "手机上点播放条淡入打开；按住顶栏往下拖，或长按页面再往下拖，播放页跟着手指走，松手收起或弹回" to
            "スマホではミニバーからフェードインで開きます。上部バーを下にドラッグするか、画面を長押ししてからドラッグすると指に付いて動き、離すと閉じるか元に戻ります",
        "往下拖可以收起" to "下にドラッグで閉じる",
        "长按后往下拖，可以收起播放页" to "長押ししてから下にドラッグすると再生画面を閉じます",
        "歌词翻译字号" to "歌詞の翻訳の文字サイズ",
        "只改译文，原文大小不变；拖到最左边是默认大小" to "翻訳だけを変更し、原文のサイズは変わりません。左端までドラッグすると既定のサイズです",
    )
}
