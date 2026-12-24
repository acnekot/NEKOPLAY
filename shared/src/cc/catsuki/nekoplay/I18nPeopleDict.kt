package cc.catsuki.nekoplay

/** 用户主页的关注 / 粉丝 / 歌单列表、编辑资料、歌手 404 页的词条；I18nDict 的 en / ja 会合并进来 */
internal object I18nPeopleDict {
    val en: Map<String, String> = mapOf(
        "粉丝" to "Followers", "正在关注" to "Following", "我的歌单" to "My Playlists", "TA 的歌单" to "Playlists",
        "歌手不存在" to "Artist not found", "返回" to "Back", "加载失败" to "Couldn't load",
        "编辑资料" to "Edit Profile", "更换头像" to "Change Photo", "昵称" to "Nickname", "签名" to "Bio", "性别" to "Gender",
        "保密" to "Private", "男" to "Male", "女" to "Female",
        "本机听歌" to "On This Device", "累计听歌" to "Songs Played", "村龄" to "Member For", "等级" to "Level", "到期" to "expires",
    )

    val ja: Map<String, String> = mapOf(
        "粉丝" to "フォロワー", "正在关注" to "フォロー中", "我的歌单" to "マイプレイリスト", "TA 的歌单" to "プレイリスト",
        "歌手不存在" to "アーティストが見つかりません", "返回" to "戻る", "加载失败" to "読み込めませんでした",
        "编辑资料" to "プロフィールを編集", "更换头像" to "アイコンを変更", "昵称" to "ニックネーム", "签名" to "自己紹介", "性别" to "性別",
        "保密" to "非公開", "男" to "男性", "女" to "女性",
        "本机听歌" to "この端末で再生", "累计听歌" to "累計再生曲数", "村龄" to "登録日数", "等级" to "レベル", "到期" to "まで",
    )
}
