package cc.catsuki.nekoplay

/** 播放页开合、滑条提示、歌词翻译字号、AirPlay（#145）的词条；I18nDict 的 en / ja 会合并进来 */
internal object I18nPlayerDict {
    val en: Map<String, String> = mapOf(
        "播放页跟手下滑" to "Swipe down to close player",
        "手机上点播放条从底部滑上来打开；在播放页上往下拖，页面跟着手指走，松手收起或弹回" to
            "On phones the player slides up from the mini bar; drag it down and it follows your finger, closing or springing back when you let go",
        "长按后再拖动" to "Long-press, then drag",
        "歌词翻译字号" to "Lyric translation size",
        "只改译文，原文大小不变；拖到最左边是默认大小" to "Only changes the translation; the original lyrics keep their size. Drag all the way left for the default size",
        "正在通过 AirPlay 播放" to "Playing via AirPlay", "当前输出" to "Output", "歌词同步" to "Lyrics sync", "按系统补偿" to "System timing",
        "提前 0.1 秒" to "0.1s earlier", "推后 0.1 秒" to "0.1s later",
        "浅色" to "Light", "深色" to "Dark", "跟随系统，现在是深色" to "Following system (dark now)", "跟随系统，现在是浅色" to "Following system (light now)",
        "界面用浅色还是深色" to "Light or dark interface", "图片缓存" to "Image cache", "清空图片缓存" to "Clear image cache", "已用" to "Used",
        "封面、头像等图片存在本地，翻页时不用重新加载" to "Covers and avatars are kept locally so pages don't reload them",
        "下载、本地音乐、播放缓存、图片缓存" to "Downloads, local music, playback and image cache",
        "始终使用手机布局" to "Always use phone layout",
        "开启后手机界面居中显示，关闭后按窗口宽度自动切换手机和电脑布局" to "Center the phone interface. Turn off to switch layouts automatically based on window width.",
        "唱片" to "Vinyl", "主题布局" to "App Layout", "歌词布局" to "Lyrics Layout", "其他布局" to "Other Layout", "播放页按钮" to "Player buttons",
        "主题布局、播放页布局、歌词布局、其他布局" to "App, player, lyrics and other layouts", "迷你播放条和底栏" to "Mini player and tab bar",
        "NEKOPLAY：三键播放条、色块底栏；唱片：一行歌名、转动的小唱片、圆环进度播放键，底栏只给选中项上色" to
            "NEKOPLAY: three-button mini player, filled tab bar. Vinyl: one-line title, spinning record, ring progress button, tinted tab",
        "手机竖屏的播放页：经典、封面沉浸、转动的黑胶唱片（点唱片切到歌词），或 YT Music 样式（往上拉看播放队列）" to
            "Portrait player: classic, immersive cover, a spinning record (tap it for lyrics), or YT Music style (pull up for the queue)",
        "已喜欢" to "Liked", "接下来播放" to "Up next", "翻译" to "Translation",
        "播放页也换成了 YT Music 样式" to "Player switched to YT Music style too",
        "字号、滚动样式、逐字高亮、桌面歌词" to "Size, scrolling, word highlight, desktop lyrics", "字号、滚动样式、逐字高亮、通知栏歌词" to "Size, scrolling, word highlight, notification lyrics",
        "当前设备或系统版本不支持画中画" to "Picture in Picture is not supported on this device or iOS version",
        "通过系统画中画浮窗显示歌词，切到主屏幕或其他应用后继续更新" to "Show lyrics in a Picture in Picture window while using other apps",
        "桌面歌词 · 已开启" to "Desktop Lyrics · On",
        // 歌词偏移面板、头像菜单、曲库本地音乐 / 统计 / 识曲小字
        "歌词偏移" to "Lyrics offset", "歌词提前" to "Lyrics earlier", "歌词推后" to "Lyrics later", "未偏移" to "No offset",
        "提前" to "Earlier", "推后" to "Later", "拖动刻度" to "Drag the ruler",
        "只记这首歌；歌词比歌慢就提前，比歌快就推后" to "Saved for this song only. Lyrics behind the music: earlier; ahead: later",
        "已登录" to "Signed in", "未登录" to "Not signed in",
        "下载的歌和手机 / 电脑里的歌" to "Downloads and songs on this device", "下载的歌放在这里" to "Your downloads live here",
        "还没有本地的歌：下载的歌和手机 / 电脑里扫到的歌都会放在这里" to "No local songs yet. Downloads and songs found on this device show up here",
        "还没有记录，一首听满 30 秒算一次" to "Nothing yet. A song counts after 30 seconds",
        "共" to "Total", "次" to "plays", "还没认过歌，录一段声音试试" to "Nothing recognized yet. Try recording a clip",
        "认出" to "Found", "首" to "songs", "最近" to "Latest",
        "开始收听" to "Start listening", "不喜欢" to "Dislike", "打开播放页" to "Open player", "点封面或下方播放键开始" to "Tap the cover or Play below to start",
        "← 跳过 · ↓ 不喜欢 · 喜欢 →" to "← Skip · ↓ Dislike · Like →", "跳过" to "Skip", "已不喜欢" to "Disliked ", "撤销" to "Undo",
        "拖动封面：← 跳过 · → 喜欢 · ↓ 不喜欢 · 双击 喜欢" to "Drag the cover: ← skip · → like · ↓ dislike · double-click like",
    )

    val ja: Map<String, String> = mapOf(
        "播放页跟手下滑" to "下にスワイプして再生画面を閉じる",
        "手机上点播放条从底部滑上来打开；在播放页上往下拖，页面跟着手指走，松手收起或弹回" to
            "スマホではミニバーをタップすると画面の下からスライドして開きます。下にドラッグすると指に付いて動き、離すと閉じるか元に戻ります",
        "长按后再拖动" to "長押ししてからドラッグ",
        "歌词翻译字号" to "歌詞の翻訳の文字サイズ",
        "只改译文，原文大小不变；拖到最左边是默认大小" to "翻訳だけを変更し、原文のサイズは変わりません。左端までドラッグすると既定のサイズです",
        "正在通过 AirPlay 播放" to "AirPlay で再生中", "当前输出" to "出力先", "歌词同步" to "歌詞の同期", "按系统补偿" to "システムに合わせる",
        "提前 0.1 秒" to "0.1 秒早く", "推后 0.1 秒" to "0.1 秒遅く",
        "浅色" to "ライト", "深色" to "ダーク", "跟随系统，现在是深色" to "システムに従う（現在ダーク）", "跟随系统，现在是浅色" to "システムに従う（現在ライト）",
        "界面用浅色还是深色" to "ライトかダークか", "图片缓存" to "画像キャッシュ", "清空图片缓存" to "画像キャッシュを削除", "已用" to "使用量",
        "封面、头像等图片存在本地，翻页时不用重新加载" to "ジャケットやアイコンを端末に保存し、ページを開き直しても再読み込みしません",
        "下载、本地音乐、播放缓存、图片缓存" to "ダウンロード、ローカル音楽、再生・画像キャッシュ",
        "始终使用手机布局" to "常にスマホレイアウトを使用",
        "开启后手机界面居中显示，关闭后按窗口宽度自动切换手机和电脑布局" to "スマホ画面を中央に表示します。オフにするとウィンドウ幅に応じて自動で切り替わります。",
        "唱片" to "レコード", "主题布局" to "アプリのレイアウト", "歌词布局" to "歌詞のレイアウト", "其他布局" to "その他のレイアウト", "播放页按钮" to "再生画面のボタン",
        "主题布局、播放页布局、歌词布局、其他布局" to "アプリ・再生画面・歌詞・その他のレイアウト", "迷你播放条和底栏" to "ミニプレーヤーとタブバー",
        "NEKOPLAY：三键播放条、色块底栏；唱片：一行歌名、转动的小唱片、圆环进度播放键，底栏只给选中项上色" to
            "NEKOPLAY：3 ボタンのミニプレーヤーと塗りつぶしタブ。レコード：1 行の曲名、回転するレコード、リング状の再生ボタン、選択中だけ色付け",
        "手机竖屏的播放页：经典、封面沉浸、转动的黑胶唱片（点唱片切到歌词），或 YT Music 样式（往上拉看播放队列）" to
            "縦向きの再生画面：クラシック、ジャケット没入、回転するレコード（タップで歌詞）、または YT Music 風（上に引くと再生キュー）",
        "已喜欢" to "お気に入り済み", "接下来播放" to "次に再生", "翻译" to "翻訳",
        "播放页也换成了 YT Music 样式" to "再生画面も YT Music 風に切り替えました",
        "字号、滚动样式、逐字高亮、桌面歌词" to "サイズ、スクロール、単語ハイライト、デスクトップ歌詞", "字号、滚动样式、逐字高亮、通知栏歌词" to "サイズ、スクロール、単語ハイライト、通知の歌詞",
        "当前设备或系统版本不支持画中画" to "この端末または iOS バージョンではピクチャ・イン・ピクチャに対応していません",
        "通过系统画中画浮窗显示歌词，切到主屏幕或其他应用后继续更新" to "ピクチャ・イン・ピクチャで歌詞を表示し、他のアプリに切り替えても更新を続けます",
        "桌面歌词 · 已开启" to "デスクトップ歌詞 · オン",
        "歌词偏移" to "歌詞のずれ", "歌词提前" to "歌詞を早める", "歌词推后" to "歌詞を遅らせる", "未偏移" to "ずれなし",
        "提前" to "早める", "推后" to "遅らせる", "拖动刻度" to "目盛りをドラッグ",
        "只记这首歌；歌词比歌慢就提前，比歌快就推后" to "この曲だけに保存。歌詞が遅れていれば早め、先走っていれば遅らせます",
        "已登录" to "ログイン済み", "未登录" to "未ログイン",
        "下载的歌和手机 / 电脑里的歌" to "ダウンロードとこの端末の曲", "下载的歌放在这里" to "ダウンロードした曲はここに",
        "还没有本地的歌：下载的歌和手机 / 电脑里扫到的歌都会放在这里" to "ローカルの曲はまだありません。ダウンロードや端末内の曲がここに表示されます",
        "还没有记录，一首听满 30 秒算一次" to "記録はまだありません。30 秒聴くと 1 回になります",
        "共" to "合計", "次" to "回", "还没认过歌，录一段声音试试" to "まだ認識していません。録音して試してみましょう",
        "认出" to "認識", "首" to "曲", "最近" to "最新",
        "开始收听" to "聴きはじめる", "不喜欢" to "好みじゃない", "打开播放页" to "再生画面を開く", "点封面或下方播放键开始" to "ジャケットか下の再生ボタンで開始",
        "← 跳过 · ↓ 不喜欢 · 喜欢 →" to "← スキップ · ↓ 好みじゃない · お気に入り →", "跳过" to "スキップ", "已不喜欢" to "好みじゃないにしました", "撤销" to "元に戻す",
        "拖动封面：← 跳过 · → 喜欢 · ↓ 不喜欢 · 双击 喜欢" to "ジャケットをドラッグ：← スキップ · → お気に入り · ↓ 好みじゃない · ダブルクリック お気に入り",
    )
}
