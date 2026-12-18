package cc.catsuki.nekoplay

/** 新手向导（ui/Onboarding.kt）和设置 → 关于里「新手向导」入口的界面文字 */
internal object I18nOnboardDict {
    val en: Map<String, String> = mapOf(
        "跳过" to "Skip", "上一步" to "Back", "开始使用" to "Get Started",
        "欢迎使用 NEKOPLAY" to "Welcome to NEKOPLAY",
        "花一分钟选好外观和音乐来源。每一步都能跳过，之后在设置里也都能改。" to
            "Take a minute to pick a look and where your music comes from. Every step can be skipped and changed later in Settings.",
        "从备份恢复" to "Restore from Backup",
        "以前导出过备份就从这里导入，恢复完向导直接结束" to "Import a backup you exported before; the guide ends once it is restored",
        "深浅色、配色主题和界面风格，选了马上生效。" to "Light or dark, color theme and interface style. Changes apply right away.",
        "一键切换配色主题或完整皮肤" to "Switch color themes or full skins in one tap",
        "BenchLab 粗线框，或者无边框（默认）" to "BenchLab thick outlines, or borderless (default)",
        "无边框" to "Borderless",
        "音乐从哪来" to "Where Your Music Comes From",
        "可以放本地的歌、装在线音源插件，或者连自己的网盘。" to "Play songs on this device, install online source plugins, or connect your own cloud drive.",
        "连上自己的网盘或 NAS，直接播放里面的歌" to "Connect your own cloud drive or NAS and play its songs directly",
        "更多插件：设置 → 插件" to "More plugins: Settings → Plugins",
        "扫描「音乐」文件夹里的歌（mp3 / flac / m4a / ogg / wav …）" to "Scan songs in your Music folder (mp3 / flac / m4a / ogg / wav …)",
        "用「文件」App 把歌放进 NEKOPLAY 文件夹，再扫描一遍" to "Put songs in the NEKOPLAY folder with the Files app, then scan",
        "读取手机媒体库里的歌，同名 .lrc 会当作歌词" to "Read songs from your phone's media library; a .lrc file with the same name is used as lyrics",
        "扫描本地音乐" to "Scan Local Music",
        "商店版不带插件订阅：有订阅地址可以在这里添加，也能导入插件脚本文件" to
            "The store edition has no plugin subscription built in. Add a subscription URL here, or import a plugin script file",
        "在线的歌靠音源插件提供，装好后在首页切换来源" to "Online songs come from source plugins; switch sources on the home page after installing",
        "在线音源" to "Online Sources",
        "正在读取订阅…" to "Loading subscriptions…",
        "订阅暂时打不开，可以稍后在 设置 → 插件 里安装" to "Subscriptions can't be reached right now. You can install later in Settings → Plugins",
        "从文件导入…" to "Import from File…",
        "播放页和歌词" to "Player and Lyrics",
        "选好播放页和歌词的样子就可以开始听歌了。这些都能在 设置 → 外观 / 歌词 里再改。" to
            "Pick how the player and lyrics look, and you're ready to listen. Change them anytime in Settings → Appearance / Lyrics.",
        "手机竖屏播放页的样子" to "How the player looks on a phone in portrait",
        "歌词样式" to "Lyrics Style",
        "歌词怎么滚动、当前句怎么突出" to "How lyrics scroll and how the current line stands out",
        "新手向导" to "Getting Started Guide",
        "重新走一遍首次打开时的设置向导" to "Go through the first-launch setup guide again",
    )
    val ja: Map<String, String> = mapOf(
        "跳过" to "スキップ", "上一步" to "戻る", "开始使用" to "はじめる",
        "欢迎使用 NEKOPLAY" to "NEKOPLAY へようこそ",
        "花一分钟选好外观和音乐来源。每一步都能跳过，之后在设置里也都能改。" to
            "1 分ほどで見た目と音楽の入手先を選びましょう。どのステップもスキップでき、あとから設定で変更できます。",
        "从备份恢复" to "バックアップから復元",
        "以前导出过备份就从这里导入，恢复完向导直接结束" to "以前書き出したバックアップを読み込みます。復元が終わるとガイドも終わります",
        "深浅色、配色主题和界面风格，选了马上生效。" to "ライト / ダーク、配色テーマ、UI スタイル。選ぶとすぐに反映されます。",
        "一键切换配色主题或完整皮肤" to "配色テーマやスキンをワンタップで切り替え",
        "BenchLab 粗线框，或者无边框（默认）" to "BenchLab の太い枠線、または枠なし（既定）",
        "无边框" to "枠なし",
        "音乐从哪来" to "音楽の入手先",
        "可以放本地的歌、装在线音源插件，或者连自己的网盘。" to "端末内の曲を再生したり、オンライン音源プラグインを入れたり、自分のクラウドに接続したりできます。",
        "连上自己的网盘或 NAS，直接播放里面的歌" to "自分のクラウドや NAS に接続して、そのまま曲を再生",
        "更多插件：设置 → 插件" to "その他のプラグイン：設定 → プラグイン",
        "扫描「音乐」文件夹里的歌（mp3 / flac / m4a / ogg / wav …）" to "「ミュージック」フォルダの曲をスキャン（mp3 / flac / m4a / ogg / wav …）",
        "用「文件」App 把歌放进 NEKOPLAY 文件夹，再扫描一遍" to "「ファイル」App で NEKOPLAY フォルダに曲を入れてからスキャン",
        "读取手机媒体库里的歌，同名 .lrc 会当作歌词" to "端末のメディアライブラリから曲を読み込みます。同じ名前の .lrc は歌詞として使います",
        "扫描本地音乐" to "ローカル音楽をスキャン",
        "商店版不带插件订阅：有订阅地址可以在这里添加，也能导入插件脚本文件" to
            "ストア版にはプラグインの購読が入っていません。購読 URL をここで追加するか、プラグインのスクリプトファイルを読み込めます",
        "在线的歌靠音源插件提供，装好后在首页切换来源" to "オンラインの曲は音源プラグインが提供します。導入後はホームで音源を切り替えます",
        "在线音源" to "オンライン音源",
        "正在读取订阅…" to "購読を読み込み中…",
        "订阅暂时打不开，可以稍后在 设置 → 插件 里安装" to "購読に接続できません。あとで 設定 → プラグイン から導入できます",
        "从文件导入…" to "ファイルから読み込む…",
        "播放页和歌词" to "再生画面と歌詞",
        "选好播放页和歌词的样子就可以开始听歌了。这些都能在 设置 → 外观 / 歌词 里再改。" to
            "再生画面と歌詞の見た目を選べば準備完了です。設定 → 外観 / 歌詞 でいつでも変更できます。",
        "手机竖屏播放页的样子" to "スマホ縦画面での再生画面の見た目",
        "歌词样式" to "歌詞スタイル",
        "歌词怎么滚动、当前句怎么突出" to "歌詞のスクロールと現在の行の強調のしかた",
        "新手向导" to "はじめかたガイド",
        "重新走一遍首次打开时的设置向导" to "初回起動時の設定ガイドをもう一度表示",
    )
}
