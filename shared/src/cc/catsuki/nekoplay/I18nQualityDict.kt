package cc.catsuki.nekoplay

/** 统一音质分档（AudioQuality）的词条；I18nDict 的 en / ja 会合并进来 */
internal object I18nQualityDict {
    val en: Map<String, String> = mapOf(
        "较高" to "High", "极高" to "Very High", "无损" to "Lossless",
        "单声道" to "Mono", "已缓存" to "Cached", "音质读取中" to "Reading quality…",
        "选择音质；拿不到时自动降一档" to "Choose quality; falls back one level if unavailable",
        "在线播放的档位，拿不到时自动降一档" to "Streaming quality; falls back one level if unavailable",
    )

    val ja: Map<String, String> = mapOf(
        "较高" to "高音質", "极高" to "最高音質", "无损" to "ロスレス", "Hi-Res" to "ハイレゾ",
        "单声道" to "モノラル", "已缓存" to "キャッシュ済み", "音质读取中" to "音質を取得中…",
        "选择音质；拿不到时自动降一档" to "音質を選択（取得できない場合は 1 段階下げます）",
        "在线播放的档位，拿不到时自动降一档" to "ストリーミング音質（取得できない場合は 1 段階下げます）",
    )
}
