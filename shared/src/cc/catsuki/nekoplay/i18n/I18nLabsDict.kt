package cc.catsuki.nekoplay

/** 尝鲜功能 */
internal object I18nLabsDict {
    val en: Map<String, String> = mapOf(
        "尝鲜功能" to "Labs", "一起听" to "Listen Together",
        "账号最近播放" to "Account play history", "账号记录 · 按天划分" to "Account history · by day",
        "副歌标记" to "Chorus markers", "动态封面" to "Motion cover",
        "云盘上传" to "Cloud upload", "上传到云盘" to "Upload to cloud", "上传到哪个云盘" to "Upload to which cloud", "上传" to "Upload", "扫描本机的歌" to "Scan local music",
        "等待上传" to "Waiting", "正在上传" to "Uploading", "已上传" to "Uploaded", "云端已有这个文件，已加进云盘" to "Already on the server, added to your cloud", "上传失败" to "Upload failed",
        "要先更新音源插件才能用" to "Update your source plugin to use this",
        "我的列表" to "My queue", "切回" to "Switch to", "这份列表不能自己切歌" to "You can't pick songs in this queue", "后台同步" to "Background sync",
        "私信" to "Messages", "发私信" to "Message", "写私信" to "Write a message", "发送" to "Send", "私信邀请" to "Invite by message", "最近联系" to "Recent",
        "我关注的人" to "Following", "按名字找" to "Find by name", "先选一个人" to "Pick someone first", "更早的没读到：" to "Couldn't load earlier messages: ",
        "发送失败" to "Couldn't send", "要先安装插件" to "Install the plugin first", "插件关着，或者要更新" to "The plugin is off or needs an update", "要先在设置里打开" to "Turn it on in Settings first",
        "去打开" to "Turn on", "去看看" to "View", "去安装" to "Install", "一起听邀请" to "Listen Together invite",
        "进房" to "Join",
        "图片" to "Image", "表情" to "Sticker", "视频" to "Video", "电台" to "Podcast", "消息" to "message", "已发送" to "Sent", "昨天" to "Yesterday", "排查信息" to "diagnostics",
        "复制排查信息" to "Copy diagnostics", "私信给好友" to "Send to a friend", "附一句话，可以不写" to "Add a note (optional)", "已发给" to "Sent to ", "发送这首歌" to "Send this song",
        "连同写的话一起发送" to "Send with your text", "分享正在播放的歌" to "Share the current song", "到官方 App 里看" to "View in the official app", "这条要到官方 App 里看" to "Open the official app to view this",
        "打不开，到官方 App 里看" to "Couldn't open. View it in the official app", "没加载出来，点一下重试" to "Couldn't load. Tap to retry",
        "这个视频放不了，到官方 App 里看" to "This video can't play here. View it in the official app",
        "发卡片" to "Send as card", "发文字" to "Send as text", "没认出来，到官方 App 里点开" to "Not recognized. Open it in the official app", "加入一起听" to "Join Listen Together",
        "发图片" to "Send an image", "发给" to "Send to ", "图片没传上去，没有发出" to "The image didn't upload, nothing was sent", "图片传上去了，但没有发出" to "The image uploaded but wasn't sent",
        "动图发出去是静止的" to "Animated images are sent as stills", "正在发送" to "Sending",
    )
    val ja: Map<String, String> = mapOf(
        "尝鲜功能" to "お試し機能", "一起听" to "一緒に聴く",
        "账号最近播放" to "アカウントの再生履歴", "账号记录 · 按天划分" to "アカウントの履歴 · 日別",
        "副歌标记" to "サビの位置", "动态封面" to "動くカバー",
        "云盘上传" to "クラウドへアップロード", "上传到云盘" to "クラウドにアップロード", "上传到哪个云盘" to "アップロード先", "上传" to "アップロード", "扫描本机的歌" to "端末の曲をスキャン",
        "等待上传" to "待機中", "正在上传" to "アップロード中", "已上传" to "アップロード済み", "云端已有这个文件，已加进云盘" to "サーバーに同じファイルがあるため追加しました", "上传失败" to "アップロード失敗",
        "要先更新音源插件才能用" to "先に音源プラグインを更新してください",
        "我的列表" to "自分のリスト", "切回" to "切り替え：", "这份列表不能自己切歌" to "このリストでは曲を選べません", "后台同步" to "バックグラウンド同期",
        "私信" to "メッセージ", "发私信" to "メッセージを送る", "写私信" to "メッセージを書く", "发送" to "送信", "私信邀请" to "メッセージで招待", "最近联系" to "最近",
        "我关注的人" to "フォロー中", "按名字找" to "名前で探す", "先选一个人" to "相手を選んでください", "更早的没读到：" to "以前のメッセージを読み込めませんでした：",
        "发送失败" to "送信できませんでした", "要先安装插件" to "先にプラグインを入れてください", "插件关着，或者要更新" to "プラグインがオフか、更新が必要です", "要先在设置里打开" to "先に設定でオンにしてください",
        "去打开" to "オンにする", "去看看" to "見る", "去安装" to "インストール", "一起听邀请" to "「一緒に聴く」への招待",
        "进房" to "参加",
        "图片" to "画像", "表情" to "スタンプ", "视频" to "動画", "电台" to "ポッドキャスト", "消息" to "メッセージ", "已发送" to "送信しました", "昨天" to "昨日", "排查信息" to "診断情報", "复制排查信息" to "診断情報をコピー", "私信给好友" to "友だちに送る",
        "附一句话，可以不写" to "ひとこと（省略可）", "已发给" to "送信先：", "发送这首歌" to "この曲を送る", "连同写的话一起发送" to "入力した文と一緒に送る", "分享正在播放的歌" to "再生中の曲を共有", "到官方 App 里看" to "公式アプリで見る",
        "这条要到官方 App 里看" to "公式アプリで開いてください", "打不开，到官方 App 里看" to "開けませんでした。公式アプリで見てください", "没加载出来，点一下重试" to "読み込めませんでした。タップで再試行", "这个视频放不了，到官方 App 里看" to "この動画は再生できません。公式アプリで見てください",
        "发卡片" to "カードで送る", "发文字" to "テキストで送る", "没认出来，到官方 App 里点开" to "認識できません。公式アプリで開いてください", "加入一起听" to "「一緒に聴く」に参加",
        "发图片" to "画像を送る", "发给" to "送信先：", "图片没传上去，没有发出" to "画像をアップロードできず、送信していません", "图片传上去了，但没有发出" to "画像はアップロードしましたが、送信できませんでした",
        "动图发出去是静止的" to "動く画像は静止画で送られます", "正在发送" to "送信中",
    )
}
