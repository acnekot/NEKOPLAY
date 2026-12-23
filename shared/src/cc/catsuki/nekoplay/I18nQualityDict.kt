package cc.catsuki.nekoplay

/** 统一音质分档（AudioQuality）的词条；I18nDict 的 en / ja 会合并进来 */
internal object I18nQualityDict {
    val en: Map<String, String> = mapOf(
        "较高" to "High", "极高" to "Very High", "无损" to "Lossless",
        "单声道" to "Mono", "已缓存" to "Cached", "音质读取中" to "Reading quality…",
        "选择音质；拿不到时自动降一档" to "Choose quality; falls back one level if unavailable",
        "选中的档位拿不到时会自动降一档；无损和 Hi-Res 需要会员" to "Falls back one level if the selected quality is unavailable; Lossless and Hi-Res need a membership",
        "在线播放的档位，拿不到时自动降一档" to "Streaming quality; falls back one level if unavailable",
        "用手机流量时自动换成这个档位，省流量" to "Switch to this quality on mobile data to save data",
        "音质已回退：" to "Quality fell back: ", "本地文件，音质不能切换" to "Local file, quality can't be changed",
        "已下载的歌按下载时的音质播放" to "Downloaded songs play at their downloaded quality",
        "正在用流量，按流量音质播放：" to "On mobile data, using its quality: ",
    )

    val ja: Map<String, String> = mapOf(
        "较高" to "高音質", "极高" to "最高音質", "无损" to "ロスレス", "Hi-Res" to "ハイレゾ",
        "单声道" to "モノラル", "已缓存" to "キャッシュ済み", "音质读取中" to "音質を取得中…",
        "选择音质；拿不到时自动降一档" to "音質を選択（取得できない場合は 1 段階下げます）",
        "选中的档位拿不到时会自动降一档；无损和 Hi-Res 需要会员" to "選んだ音質を取得できない場合は 1 段階下げます。ロスレスとハイレゾは会員向けです",
        "在线播放的档位，拿不到时自动降一档" to "ストリーミング音質（取得できない場合は 1 段階下げます）",
        "用手机流量时自动换成这个档位，省流量" to "モバイル通信時はこの音質に切り替えて通信量を節約",
        "音质已回退：" to "音質を下げました：", "本地文件，音质不能切换" to "ローカルファイルは音質を変更できません",
        "已下载的歌按下载时的音质播放" to "ダウンロード済みの曲はダウンロード時の音質で再生します",
        "正在用流量，按流量音质播放：" to "モバイル通信中のため、この音質で再生：",
    )
}
