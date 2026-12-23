package cc.catsuki.nekoplay

/** 设置 → 软件更新（UpdateSection）的词条；I18nDict 的 en / ja 会合并进来 */
internal object I18nUpdateDict {
    val en: Map<String, String> = mapOf(
        "软件更新" to "Software Update", "还没检查过" to "Never", "%d 分钟前" to "%d min ago", "%d 小时前" to "%d h ago", "%d 天前" to "%d d ago",
        "有新版本" to "Update available", "由 Microsoft Store 更新" to "Updated by Microsoft Store", "上次检查" to "Last checked",
        "重新检查" to "Check Again", "重试" to "Retry", "当前版本" to "Current", "更新内容" to "What's New",
        "正在检查更新" to "Checking for Updates", "已是最新版本" to "You're Up to Date", "检查更新失败" to "Couldn't Check for Updates",
        "正在下载更新" to "Downloading Update", "正在校验安装包" to "Verifying Package", "更新已准备好" to "Update Ready",
        "下载没有完成" to "Download Didn't Finish", "用浏览器下载" to "Download in Browser",
    )

    val ja: Map<String, String> = mapOf(
        "软件更新" to "ソフトウェア・アップデート", "还没检查过" to "未確認", "%d 分钟前" to "%d 分前", "%d 小时前" to "%d 時間前", "%d 天前" to "%d 日前",
        "有新版本" to "新しいバージョン", "由 Microsoft Store 更新" to "Microsoft Store で更新", "上次检查" to "前回の確認",
        "重新检查" to "再確認", "重试" to "再試行", "当前版本" to "現在", "更新内容" to "更新内容",
        "正在检查更新" to "更新を確認中", "已是最新版本" to "最新バージョンです", "检查更新失败" to "更新を確認できませんでした",
        "正在下载更新" to "更新をダウンロード中", "正在校验安装包" to "パッケージを検証中", "更新已准备好" to "更新の準備完了",
        "下载没有完成" to "ダウンロードが完了しませんでした", "用浏览器下载" to "ブラウザでダウンロード",
    )
}
