package cc.catsuki.nekoplay

/** 外观主题（AppTheme / ThemeChrome / ThemeHomes / CustomFont）的词条；I18nDict 的 en / ja 会合并进来 */
internal object I18nThemeDict {
    val en: Map<String, String> = mapOf(
        "外观主题" to "Theme", "背景图片" to "Background image", "你的曲库" to "Your Library", "探索" to "Explore", "音乐" to "Music",
        "我喜欢的音乐" to "Liked Songs", "为你推荐" to "Made for you", "你的歌单" to "Your playlists", "推荐歌单" to "Recommended playlists",
        "再听一次" to "Listen again", "从这些歌开始" to "Start with these songs", "快速选择" to "Quick picks", "全部播放" to "Play all",
        "导入的字体" to "Imported font", "导入字体文件" to "Import font file", "恢复默认字体" to "Restore default font",
        "已恢复默认字体" to "Default font restored", "已换成导入的字体" to "Switched to the imported font",
        "不是 TTF / OTF 字体文件" to "Not a TTF / OTF font file", "保存字体失败" to "Couldn't save the font",
        "这个平台不支持导入字体" to "Importing fonts isn't supported on this platform",
        "外观主题、深浅色和配色，选了马上生效。" to "Theme, dark mode and colors. Changes apply right away.",
    )
    val ja: Map<String, String> = mapOf(
        "外观主题" to "テーマ", "背景图片" to "背景画像", "你的曲库" to "マイライブラリ", "探索" to "見つける", "音乐" to "音楽",
        "我喜欢的音乐" to "お気に入りの曲", "为你推荐" to "あなたへのおすすめ", "你的歌单" to "マイプレイリスト", "推荐歌单" to "おすすめプレイリスト",
        "再听一次" to "もう一度聴く", "从这些歌开始" to "この曲から始める", "快速选择" to "クイックピック", "全部播放" to "すべて再生",
        "导入的字体" to "読み込んだフォント", "导入字体文件" to "フォントファイルを読み込む", "恢复默认字体" to "既定のフォントに戻す",
        "已恢复默认字体" to "既定のフォントに戻しました", "已换成导入的字体" to "読み込んだフォントに切り替えました",
        "不是 TTF / OTF 字体文件" to "TTF / OTF フォントファイルではありません", "保存字体失败" to "フォントを保存できませんでした",
        "这个平台不支持导入字体" to "このプラットフォームではフォントを読み込めません",
        "外观主题、深浅色和配色，选了马上生效。" to "テーマ、ダークモード、配色。選ぶとすぐ反映されます。",
    )
}
