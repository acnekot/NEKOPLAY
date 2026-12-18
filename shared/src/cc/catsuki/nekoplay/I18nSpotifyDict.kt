package cc.catsuki.nekoplay

/** Spotify 样式播放页（SpotifyPlayer.kt 等）的词条；I18nDict 的 en / ja 会合并进来 */
internal object I18nSpotifyDict {
    private const val STYLE_DESC =
        "手机竖屏的播放页：经典、封面沉浸、转动的黑胶唱片（点唱片切到歌词）、YT Music 样式（往上拉看播放队列），或 Spotify 样式（往下滚看歌词、歌手和演职人员）"

    val en: Map<String, String> = mapOf(
        "睡眠定时器" to "Sleep timer", "复制文本" to "Copy text", "保存图片" to "Save image", "分享" to "Share", "移出队列" to "Remove from queue",
        STYLE_DESC to "Player on phones in portrait: Classic, Immersive cover, a spinning vinyl (tap it for lyrics), YT Music style (pull up for the queue) " +
            "or Spotify style (scroll down for lyrics, artist and credits)",
        "播放自专辑" to "Playing from album", "播放自歌单" to "Playing from playlist", "播放自歌手" to "Playing from artist",
        "关于艺人" to "About the artist", "已关注" to "Following", "已取消关注" to "Unfollowed", "操作失败" to "Something went wrong",
        "演职人员" to "Credits", "主要艺人" to "Main artist", "合作艺人" to "Featured artist",
        "作词" to "Lyricist", "作曲" to "Composer", "编曲" to "Arranger", "制作人" to "Producer", "监制" to "Executive producer",
        "混音" to "Mixing engineer", "母带" to "Mastering engineer", "录音" to "Recording engineer", "和声" to "Backing vocals",
        "吉他" to "Guitar", "贝斯" to "Bass", "鼓" to "Drums", "键盘" to "Keyboards", "弦乐" to "Strings", "出品" to "Presented by",
        "正在随机播放" to "Shuffling", "定时器" to "Timer",
    )

    val ja: Map<String, String> = mapOf(
        "睡眠定时器" to "スリープタイマー", "复制文本" to "テキストをコピー", "保存图片" to "画像を保存", "分享" to "共有", "移出队列" to "キューから削除",
        STYLE_DESC to "スマホ縦画面のプレーヤー：クラシック、カバー没入、回転するレコード（タップで歌詞）、YT Music スタイル（上に引いてキュー）、" +
            "Spotify スタイル（下にスクロールで歌詞・アーティスト・クレジット）",
        "播放自专辑" to "アルバムから再生中", "播放自歌单" to "プレイリストから再生中", "播放自歌手" to "アーティストから再生中",
        "关于艺人" to "アーティストについて", "已关注" to "フォロー中", "已取消关注" to "フォローを解除しました", "操作失败" to "操作に失敗しました",
        "演职人员" to "クレジット", "主要艺人" to "メインアーティスト", "合作艺人" to "参加アーティスト",
        "作词" to "作詞", "作曲" to "作曲", "编曲" to "編曲", "制作人" to "プロデューサー", "监制" to "エグゼクティブプロデューサー",
        "混音" to "ミックス", "母带" to "マスタリング", "录音" to "レコーディング", "和声" to "コーラス",
        "吉他" to "ギター", "贝斯" to "ベース", "鼓" to "ドラム", "键盘" to "キーボード", "弦乐" to "ストリングス", "出品" to "制作",
        "正在随机播放" to "シャッフル再生中", "定时器" to "タイマー",
    )
}
