package cc.catsuki.nekoplay

/** 歌曲、歌单、专辑的长按 / 右键菜单 */
internal object I18nMenuDict {
    val en: Map<String, String> = mapOf(
        "下一首播放" to "Play Next", "加入播放队列" to "Add to Queue", "已加入播放队列" to "Added to queue", "添加到歌单…" to "Add to Playlist…",
        "取消喜欢" to "Unlike", "加入「我喜欢」" to "Add to Liked Songs", "加入「本机喜欢」" to "Add to On-Device Likes",
        "取消收藏" to "Remove from Library", "本地歌单" to "Local Playlist", "编辑歌单" to "Edit Playlist", "删除歌单" to "Delete Playlist",
        "里面还没有歌" to "Nothing in here yet", "关闭面板" to "Close",
    )
    val ja: Map<String, String> = mapOf(
        "下一首播放" to "次に再生", "加入播放队列" to "再生キューに追加", "已加入播放队列" to "再生キューに追加しました", "添加到歌单…" to "プレイリストに追加…",
        "取消喜欢" to "お気に入り解除", "加入「我喜欢」" to "お気に入りに追加", "加入「本机喜欢」" to "端末のお気に入りに追加",
        "取消收藏" to "保存を解除", "本地歌单" to "ローカルプレイリスト", "编辑歌单" to "プレイリストを編集", "删除歌单" to "プレイリストを削除",
        "里面还没有歌" to "まだ曲がありません", "关闭面板" to "閉じる",
    )
}
