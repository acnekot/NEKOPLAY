package cc.catsuki.nekoplay

/** 撤销条、删除和清空前的确认、离开编辑页前的询问 */
internal object I18nUndoDict {
    val en: Map<String, String> = mapOf(
        "已从歌单删除" to "Removed from playlist", "已取消收藏" to "Removed from library", "已取消全部下载" to "Downloads cancelled",
        "已恢复默认布局" to "Layout reset", "已恢复默认动效" to "Motion reset", "删除后无法恢复" to "This can't be undone",
        "要保存改动吗？" to "Save changes?", "不保存" to "Don't save",
        "清空搜索历史？" to "Clear search history?", "清空崩溃记录？" to "Clear crash log?", "删除这条播放历史？" to "Delete this queue history?",
        "删除下载的文件？" to "Delete the downloaded file?", "删除这个主题？" to "Delete this theme?", "已删除下载" to "Download deleted",
    )
    val ja: Map<String, String> = mapOf(
        "已从歌单删除" to "プレイリストから削除しました", "已取消收藏" to "お気に入りから外しました", "已取消全部下载" to "ダウンロードをすべて中止しました",
        "已恢复默认布局" to "レイアウトを初期設定に戻しました", "已恢复默认动效" to "アニメーションを初期設定に戻しました", "删除后无法恢复" to "削除すると元に戻せません",
        "要保存改动吗？" to "変更を保存しますか？", "不保存" to "保存しない",
        "清空搜索历史？" to "検索履歴を消去しますか？", "清空崩溃记录？" to "クラッシュ記録を消去しますか？", "删除这条播放历史？" to "この再生履歴を削除しますか？",
        "删除下载的文件？" to "ダウンロードしたファイルを削除しますか？", "删除这个主题？" to "このテーマを削除しますか？", "已删除下载" to "ダウンロードを削除しました",
    )
}
