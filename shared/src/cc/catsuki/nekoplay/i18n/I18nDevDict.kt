package cc.catsuki.nekoplay

/** 开发者选项页（DevPage / DevInfo）的界面文字 */
internal object I18nDevDict {
    val en: Map<String, String> = mapOf(
        "开发者选项" to "Developer Options",
        "构建、设备、播放、插件信息和排查工具" to "Build, device, playback and plugin info, plus troubleshooting tools",
        "排查问题用的信息和开关；长按任意一行复制。这里不显示账号、Cookie 和 token" to
            "Info and switches for troubleshooting; long-press any row to copy. Accounts, cookies and tokens are never shown here",
        "复制诊断信息" to "Copy Diagnostics",
        "把这一页的内容复制成纯文字，方便贴到 issue 里" to "Copy this page as plain text to paste into an issue",
        "导出诊断信息" to "Export Diagnostics", "保存成文本文件" to "Save as a text file",
        "重新加载插件" to "Reload Plugins", "关掉所有插件进程，重新读取插件目录" to "Stop every plugin and read the plugin folder again",
        "清空请求记录" to "Clear Request Log", "插件的出错次数也会跟着清零" to "Plugin error counts are reset too",
        "关闭开发者选项" to "Turn Off Developer Options",
        "收起这个入口；在关于页连点版本号可以再打开" to "Hide this entry; tap the version number on the About page to bring it back",
        "诊断信息" to "diagnostics", "已清空请求记录" to "Request log cleared", "已重新加载插件：" to "Plugins reloaded: ",
        "已关闭开发者选项" to "Developer options turned off", "没有安装插件" to "No plugins installed",
        "打开调试模式后才会记录插件的出错次数" to "Plugin errors are only counted while Debug Mode is on",
        "出错次数：" to "Errors: ", "已启用" to "On", "已停用" to "Off", "运行中" to "Running",
        "开发者选项已经打开了，在 设置 → 高级 里" to "Developer options are already on, under Settings → Advanced",
        "已打开开发者选项，在 设置 → 高级 里" to "Developer options are on, under Settings → Advanced",
        "再点 %d 下打开开发者选项" to "%d more taps to turn on developer options",
        "提交" to "Commit", "提交时间" to "Commit Time", "构建版本号" to "Build Version", "未发布" to "Unreleased", "本地构建" to "Local build",
        "Actions 运行号" to "Actions Run",
        "发行渠道" to "Channel", "平台" to "Platform", "系统" to "System", "处理器核心" to "CPU Cores", "最大内存" to "Max Memory",
        "系统语言" to "System Language", "按流量计费" to "Metered Network", "是" to "Yes", "否" to "No",
        "数据目录" to "Data Folder", "缓存目录" to "Cache Folder",
        "状态" to "State", "空闲" to "Idle", "播放中" to "Playing", "已暂停" to "Paused",
        "当前歌曲" to "Current Track", "歌曲 ID" to "Track ID", "来源" to "Source", "音质档位" to "Quality",
        "格式" to "Format", "来自缓存" to "Cached", "在线" to "Streaming", "解码" to "Decoder", "进度" to "Position",
        "已缓冲" to "buffered", "队列" to "Queue", "最近错误" to "Last Error",
    )

    val ja: Map<String, String> = mapOf(
        "开发者选项" to "開発者向けオプション",
        "构建、设备、播放、插件信息和排查工具" to "ビルド・端末・再生・プラグインの情報とトラブルシュートツール",
        "排查问题用的信息和开关；长按任意一行复制。这里不显示账号、Cookie 和 token" to
            "トラブルシュート用の情報とスイッチです。行を長押しでコピー。アカウント・Cookie・トークンは表示しません",
        "复制诊断信息" to "診断情報をコピー",
        "把这一页的内容复制成纯文字，方便贴到 issue 里" to "このページをテキストでコピーして issue に貼り付けます",
        "导出诊断信息" to "診断情報を書き出す", "保存成文本文件" to "テキストファイルに保存",
        "重新加载插件" to "プラグインを再読込", "关掉所有插件进程，重新读取插件目录" to "すべてのプラグインを止めてフォルダを読み直します",
        "清空请求记录" to "リクエスト履歴を消去", "插件的出错次数也会跟着清零" to "プラグインのエラー回数もリセットされます",
        "关闭开发者选项" to "開発者向けオプションをオフ",
        "收起这个入口；在关于页连点版本号可以再打开" to "この入口を隠します。「このアプリについて」のバージョン番号を連打すると戻せます",
        "诊断信息" to "診断情報", "已清空请求记录" to "リクエスト履歴を消去しました", "已重新加载插件：" to "プラグインを再読込しました：",
        "已关闭开发者选项" to "開発者向けオプションをオフにしました", "没有安装插件" to "プラグインがありません",
        "打开调试模式后才会记录插件的出错次数" to "プラグインのエラー回数はデバッグモード中のみ記録されます",
        "出错次数：" to "エラー回数：", "已启用" to "有効", "已停用" to "無効", "运行中" to "実行中",
        "开发者选项已经打开了，在 设置 → 高级 里" to "開発者向けオプションはすでにオンです（設定 → 詳細設定）",
        "已打开开发者选项，在 设置 → 高级 里" to "開発者向けオプションをオンにしました（設定 → 詳細設定）",
        "再点 %d 下打开开发者选项" to "あと %d 回タップで開発者向けオプション",
        "提交" to "コミット", "提交时间" to "コミット日時", "构建版本号" to "ビルドバージョン", "未发布" to "未公開", "本地构建" to "ローカルビルド",
        "Actions 运行号" to "Actions 実行番号",
        "发行渠道" to "配布チャンネル", "平台" to "プラットフォーム", "系统" to "システム", "处理器核心" to "CPU コア", "最大内存" to "最大メモリ",
        "系统语言" to "システム言語", "按流量计费" to "従量制ネットワーク", "是" to "はい", "否" to "いいえ",
        "数据目录" to "データフォルダ", "缓存目录" to "キャッシュフォルダ",
        "状态" to "状態", "空闲" to "待機中", "播放中" to "再生中", "已暂停" to "一時停止中",
        "当前歌曲" to "再生中の曲", "歌曲 ID" to "曲 ID", "来源" to "ソース", "音质档位" to "音質",
        "格式" to "形式", "来自缓存" to "キャッシュ", "在线" to "ストリーミング", "解码" to "デコーダー", "进度" to "再生位置",
        "已缓冲" to "バッファ", "队列" to "キュー", "最近错误" to "直近のエラー",
    )
}
