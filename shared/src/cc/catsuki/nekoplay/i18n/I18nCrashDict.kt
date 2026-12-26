package cc.catsuki.nekoplay

/** 崩溃记录页（ui/settings/CrashPage.kt）和安全模式页（ui/SafeModePage.kt）的界面文字 */
internal object I18nCrashDict {
    val en: Map<String, String> = mapOf(
        "崩溃记录" to "Crash Log",
        "闪退时记下的出错信息，可以查看、复制和导出" to "Errors saved when the app crashed; view, copy or export them",
        "闪退时记下的出错信息，最多保留 %d 条。点开看完整内容，长按复制；账号、Cookie 和 token 已经打码" to
            "Errors saved when the app crashed, up to %d. Tap to see everything, long-press to copy. Accounts, cookies and tokens are masked",
        "复制全部崩溃记录" to "Copy All Crash Logs", "复制成纯文字，方便贴到 issue 里" to "Copy as plain text to paste into an issue",
        "导出崩溃记录" to "Export Crash Log", "清空崩溃记录" to "Clear Crash Log", "删掉本机保存的所有出错信息" to "Delete every saved error on this device",
        "已清空崩溃记录" to "Crash log cleared", "还没有崩溃记录" to "No crashes recorded",
        "上次意外退出了" to "NEKOPLAY quit unexpectedly last time",
        "出错信息已经存在本机，可以查看、复制后发给开发者" to "The error was saved on this device. You can view it, copy it and send it to the developer",
        "查看崩溃记录" to "View Crash Log", "知道了" to "OK",
        "安全模式" to "Safe Mode",
        "NEKOPLAY 连续 %d 次没能正常打开，这次先进安全模式。设置、插件和播放队列都还没加载，可以先在这里处理再启动" to
            "NEKOPLAY failed to open %d times in a row, so it started in safe mode. Settings, plugins and the play queue are not loaded yet; fix things here, then start",
        "正常启动" to "Start Normally", "照常加载；如果还是打不开，下次会再进安全模式" to "Load as usual; if it still fails, safe mode comes back next time",
        "停用全部插件后启动" to "Turn Off All Plugins and Start", "插件全部关掉，之后可以在插件管理里逐个打开" to "Every plugin is turned off; turn them back on one by one in Plugins",
        "清空播放队列后启动" to "Clear the Queue and Start", "不再恢复上次没放完的队列" to "The unfinished queue from last time is not restored",
        "清理缓存" to "Clear Cache", "删掉图片和歌曲缓存，下载的歌和歌单不受影响" to "Delete cached images and songs; downloads and playlists stay",
        "已清理缓存" to "Cache cleared", "清理缓存失败" to "Could not clear the cache",
        "重置设置" to "Reset Settings", "再点一次确认重置" to "Tap again to confirm reset",
        "外观、播放、音效等设置恢复默认；账号、歌单、插件和下载不受影响" to "Appearance, playback and sound settings go back to default; accounts, playlists, plugins and downloads stay",
        "设置已恢复默认" to "Settings reset to default", "重置设置失败" to "Could not reset settings",
        "下载最新版" to "Download the Latest Version",
        "在浏览器里打开发布页；安装包没下完整也会打不开，重新下载安装试试" to "Open the releases page in your browser; an incomplete download can also stop the app from opening, so try reinstalling",
        "打不开浏览器" to "Could not open the browser",
        "没有记下出错信息。原生代码崩溃或被系统结束时可能记不到" to "No error was saved. Native crashes or the system closing the app may not be recorded",
        "复制全部出错信息" to "Copy All Errors", "贴到 issue 或发给开发者" to "Paste into an issue or send to the developer",
        "已复制出错信息" to "Errors copied",
    )

    val ja: Map<String, String> = mapOf(
        "崩溃记录" to "クラッシュ記録",
        "闪退时记下的出错信息，可以查看、复制和导出" to "クラッシュ時に保存したエラー情報。表示・コピー・書き出しができます",
        "闪退时记下的出错信息，最多保留 %d 条。点开看完整内容，长按复制；账号、Cookie 和 token 已经打码" to
            "クラッシュ時に保存したエラー情報（最大 %d 件）。タップで全文、長押しでコピー。アカウント・Cookie・トークンは伏せています",
        "复制全部崩溃记录" to "クラッシュ記録をすべてコピー", "复制成纯文字，方便贴到 issue 里" to "テキストでコピーして issue に貼り付けます",
        "导出崩溃记录" to "クラッシュ記録を書き出す", "清空崩溃记录" to "クラッシュ記録を消去", "删掉本机保存的所有出错信息" to "この端末に保存したエラー情報をすべて削除します",
        "已清空崩溃记录" to "クラッシュ記録を消去しました", "还没有崩溃记录" to "クラッシュ記録はありません",
        "上次意外退出了" to "前回は予期せず終了しました",
        "出错信息已经存在本机，可以查看、复制后发给开发者" to "エラー情報を端末に保存しました。表示してコピーし、開発者に送れます",
        "查看崩溃记录" to "クラッシュ記録を見る", "知道了" to "OK",
        "安全模式" to "セーフモード",
        "NEKOPLAY 连续 %d 次没能正常打开，这次先进安全模式。设置、插件和播放队列都还没加载，可以先在这里处理再启动" to
            "NEKOPLAY が %d 回続けて正常に起動しなかったため、セーフモードで起動しました。設定・プラグイン・再生キューはまだ読み込んでいません。ここで対処してから起動できます",
        "正常启动" to "通常どおり起動", "照常加载；如果还是打不开，下次会再进安全模式" to "いつもどおり読み込みます。それでも起動しなければ次回もセーフモードになります",
        "停用全部插件后启动" to "プラグインをすべて無効にして起動", "插件全部关掉，之后可以在插件管理里逐个打开" to "プラグインをすべてオフにします。あとでプラグイン管理から 1 つずつ戻せます",
        "清空播放队列后启动" to "再生キューを空にして起動", "不再恢复上次没放完的队列" to "前回の再生キューを復元しません",
        "清理缓存" to "キャッシュを消去", "删掉图片和歌曲缓存，下载的歌和歌单不受影响" to "画像と曲のキャッシュを削除します。ダウンロードとプレイリストはそのままです",
        "已清理缓存" to "キャッシュを消去しました", "清理缓存失败" to "キャッシュを消去できませんでした",
        "重置设置" to "設定をリセット", "再点一次确认重置" to "もう一度タップしてリセット",
        "外观、播放、音效等设置恢复默认；账号、歌单、插件和下载不受影响" to "外観・再生・音響の設定を初期値に戻します。アカウント・プレイリスト・プラグイン・ダウンロードはそのままです",
        "设置已恢复默认" to "設定を初期値に戻しました", "重置设置失败" to "設定をリセットできませんでした",
        "下载最新版" to "最新版をダウンロード",
        "在浏览器里打开发布页；安装包没下完整也会打不开，重新下载安装试试" to "ブラウザでリリースページを開きます。インストーラーが不完全でも起動しないことがあるので、入れ直してみてください",
        "打不开浏览器" to "ブラウザを開けませんでした",
        "没有记下出错信息。原生代码崩溃或被系统结束时可能记不到" to "エラー情報は保存されていません。ネイティブのクラッシュやシステムによる終了は記録できないことがあります",
        "复制全部出错信息" to "エラー情報をすべてコピー", "贴到 issue 或发给开发者" to "issue に貼るか開発者に送ります",
        "已复制出错信息" to "エラー情報をコピーしました",
    )
}
