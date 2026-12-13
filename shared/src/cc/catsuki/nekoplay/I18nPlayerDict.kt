package cc.catsuki.nekoplay

/** 播放页开合、滑条提示、歌词翻译字号、AirPlay（#145）的词条；I18nDict 的 en / ja 会合并进来 */
internal object I18nPlayerDict {
    val en: Map<String, String> = mapOf(
        "播放页跟手下滑" to "Swipe down to close player",
        "手机上点播放条从底部滑上来打开；在播放页上往下拖，页面跟着手指走，松手收起或弹回" to
            "On phones the player slides up from the mini bar; drag it down and it follows your finger, closing or springing back when you let go",
        "长按后再拖动" to "Long-press, then drag",
        "歌词翻译字号" to "Lyric translation size",
        "只改译文，原文大小不变；拖到最左边是默认大小" to "Only changes the translation; the original lyrics keep their size. Drag all the way left for the default size",
        "正在通过 AirPlay 播放" to "Playing via AirPlay", "当前输出" to "Output", "歌词对齐" to "Lyrics sync", "跟随系统" to "System timing",
        "提前 0.1 秒" to "0.1s earlier", "推后 0.1 秒" to "0.1s later",
        "唱片" to "Vinyl", "主题布局" to "App Layout", "歌词布局" to "Lyrics Layout", "其他布局" to "Other Layout", "播放页按钮" to "Player buttons",
        "主题布局、播放页布局、歌词布局、其他布局" to "App, player, lyrics and other layouts", "迷你播放条和底栏" to "Mini player and tab bar",
        "NEKOPLAY：三键播放条、色块底栏；唱片：一行歌名、转动的小唱片、圆环进度播放键，底栏只给选中项上色" to
            "NEKOPLAY: three-button mini player, filled tab bar. Vinyl: one-line title, spinning record, ring progress button, tinted tab",
        "手机竖屏的播放页：经典、封面沉浸，或转动的黑胶唱片（点唱片切到歌词）" to "Portrait player: classic, immersive cover, or a spinning record (tap it for lyrics)",
        "字号、滚动样式、逐字高亮、桌面歌词" to "Size, scrolling, word highlight, desktop lyrics", "字号、滚动样式、逐字高亮、通知栏歌词" to "Size, scrolling, word highlight, notification lyrics",
    )

    val ja: Map<String, String> = mapOf(
        "播放页跟手下滑" to "下にスワイプして再生画面を閉じる",
        "手机上点播放条从底部滑上来打开；在播放页上往下拖，页面跟着手指走，松手收起或弹回" to
            "スマホではミニバーをタップすると画面の下からスライドして開きます。下にドラッグすると指に付いて動き、離すと閉じるか元に戻ります",
        "长按后再拖动" to "長押ししてからドラッグ",
        "歌词翻译字号" to "歌詞の翻訳の文字サイズ",
        "只改译文，原文大小不变；拖到最左边是默认大小" to "翻訳だけを変更し、原文のサイズは変わりません。左端までドラッグすると既定のサイズです",
        "正在通过 AirPlay 播放" to "AirPlay で再生中", "当前输出" to "出力先", "歌词对齐" to "歌詞の同期", "跟随系统" to "システムに合わせる",
        "提前 0.1 秒" to "0.1 秒早く", "推后 0.1 秒" to "0.1 秒遅く",
        "唱片" to "レコード", "主题布局" to "アプリのレイアウト", "歌词布局" to "歌詞のレイアウト", "其他布局" to "その他のレイアウト", "播放页按钮" to "再生画面のボタン",
        "主题布局、播放页布局、歌词布局、其他布局" to "アプリ・再生画面・歌詞・その他のレイアウト", "迷你播放条和底栏" to "ミニプレーヤーとタブバー",
        "NEKOPLAY：三键播放条、色块底栏；唱片：一行歌名、转动的小唱片、圆环进度播放键，底栏只给选中项上色" to
            "NEKOPLAY：3 ボタンのミニプレーヤーと塗りつぶしタブ。レコード：1 行の曲名、回転するレコード、リング状の再生ボタン、選択中だけ色付け",
        "手机竖屏的播放页：经典、封面沉浸，或转动的黑胶唱片（点唱片切到歌词）" to "縦向きの再生画面：クラシック、ジャケット没入、または回転するレコード（タップで歌詞）",
        "字号、滚动样式、逐字高亮、桌面歌词" to "サイズ、スクロール、単語ハイライト、デスクトップ歌詞", "字号、滚动样式、逐字高亮、通知栏歌词" to "サイズ、スクロール、単語ハイライト、通知の歌詞",
    )
}
