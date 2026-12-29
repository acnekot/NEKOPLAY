package cc.catsuki.nekoplay

/** 设置 → 软件更新（UpdateSection）的词条；I18nDict 的 en / ja 会合并进来 */
internal object I18nUpdateDict {
    val en: Map<String, String> = mapOf(
        "软件更新" to "Software Update", "还没检查过" to "Never", "%d 分钟前" to "%d min ago", "%d 小时前" to "%d h ago", "%d 天前" to "%d d ago",
        "有新版本" to "Update available", "由 Microsoft Store 更新" to "Updated by Microsoft Store", "上次检查" to "Last checked",
        "这一版的变化" to "Changes in This Version", "新增" to "Added", "修复" to "Fixed", "改动" to "Changed", "去掉" to "Removed", "展开全部 %d 条" to "Show All %d",
        "这一版没写更新内容，点「查看详情」看看" to "No notes for this version. See Release Notes for more.",
        "重新检查" to "Check Again", "重试" to "Retry", "当前版本" to "Current", "新版本" to "New", "版本指纹" to "Version fingerprint", "更新内容" to "What's New",
        "正在检查更新" to "Checking for Updates", "已是最新版本" to "You're Up to Date", "检查更新失败" to "Couldn't Check for Updates",
        "正在下载更新" to "Downloading Update", "正在校验安装包" to "Verifying Package", "更新已准备好" to "Update Ready",
        "增量更新" to "Incremental", "下载没有完成" to "Download Didn't Finish", "用浏览器下载" to "Download in Browser",
        "连不上 GitHub，检查网络或代理后再试" to "Can't reach GitHub. Check your network or proxy and try again.",
        "GitHub 接口请求太频繁，过一会儿再试" to "Too many requests to GitHub. Try again in a few minutes.",
        "GitHub 暂时出错，过一会儿再试" to "GitHub is having problems. Try again later.",
        "还没有发布过 Beta 版" to "No Beta release yet", "还没有发布过 Nightly 版" to "No Nightly release yet",
        "测试通过" to "Tests passed", "测试没通过" to "Tests failed", "正在测试" to "Tests running", "还没测试" to "Not tested yet",
        "还没有发布过 Canary 版" to "No Canary build yet", "Canary 还没有这个平台的安装包" to "No Canary build for this platform yet",
        "检查更新出错，请再试一次" to "Something went wrong. Please try again.",
    )

    val ja: Map<String, String> = mapOf(
        "软件更新" to "ソフトウェア・アップデート", "还没检查过" to "未確認", "%d 分钟前" to "%d 分前", "%d 小时前" to "%d 時間前", "%d 天前" to "%d 日前",
        "有新版本" to "新しいバージョン", "由 Microsoft Store 更新" to "Microsoft Store で更新", "上次检查" to "前回の確認",
        "这一版的变化" to "このバージョンの変更点", "新增" to "追加", "修复" to "修正", "改动" to "変更", "去掉" to "削除", "展开全部 %d 条" to "全 %d 件を表示",
        "这一版没写更新内容，点「查看详情」看看" to "このバージョンの説明はありません。「詳細を見る」で確認できます",
        "重新检查" to "再確認", "重试" to "再試行", "当前版本" to "現在", "新版本" to "新バージョン", "版本指纹" to "バージョンの指紋", "更新内容" to "更新内容",
        "正在检查更新" to "更新を確認中", "已是最新版本" to "最新バージョンです", "检查更新失败" to "更新を確認できませんでした",
        "正在下载更新" to "更新をダウンロード中", "正在校验安装包" to "パッケージを検証中", "更新已准备好" to "更新の準備完了",
        "增量更新" to "差分更新", "下载没有完成" to "ダウンロードが完了しませんでした", "用浏览器下载" to "ブラウザでダウンロード",
        "连不上 GitHub，检查网络或代理后再试" to "GitHub に接続できません。ネットワークやプロキシを確認してください",
        "GitHub 接口请求太频繁，过一会儿再试" to "GitHub へのリクエストが多すぎます。しばらくしてからお試しください",
        "GitHub 暂时出错，过一会儿再试" to "GitHub で一時的なエラーが発生しています。しばらくしてからお試しください",
        "还没有发布过 Beta 版" to "Beta 版はまだありません", "还没有发布过 Nightly 版" to "Nightly 版はまだありません",
        "测试通过" to "テスト合格", "测试没通过" to "テスト不合格", "正在测试" to "テスト中", "还没测试" to "未テスト",
        "还没有发布过 Canary 版" to "Canary 版はまだありません", "Canary 还没有这个平台的安装包" to "このプラットフォームの Canary 版はまだありません",
        "检查更新出错，请再试一次" to "エラーが発生しました。もう一度お試しください",
    )
}
