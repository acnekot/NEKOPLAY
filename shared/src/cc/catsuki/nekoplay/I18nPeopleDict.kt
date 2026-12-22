package cc.catsuki.nekoplay

/** 用户主页的关注 / 粉丝 / 歌单列表、歌手 404 页的词条；I18nDict 的 en / ja 会合并进来 */
internal object I18nPeopleDict {
    val en: Map<String, String> = mapOf(
        "粉丝" to "Followers", "正在关注" to "Following", "我的歌单" to "My Playlists", "TA 的歌单" to "Playlists",
        "歌手不存在" to "Artist not found", "返回" to "Back", "加载失败" to "Couldn't load",
    )

    val ja: Map<String, String> = mapOf(
        "粉丝" to "フォロワー", "正在关注" to "フォロー中", "我的歌单" to "マイプレイリスト", "TA 的歌单" to "プレイリスト",
        "歌手不存在" to "アーティストが見つかりません", "返回" to "戻る", "加载失败" to "読み込めませんでした",
    )
}
