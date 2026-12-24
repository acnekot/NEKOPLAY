package cc.catsuki.nekoplay

/** 空状态、加载失败、行尾动作按钮的词条；I18nDict 的 en / ja 会合并进来 */
internal object I18nStateDict {
    val en: Map<String, String> = mapOf(
        "复制" to "Copy",
        "在另一台设备配置同一 WebDAV 后会自动出现" to "Shows up once another device uses the same WebDAV",
        "听几首歌再来看看" to "Play a few songs and check back",
        "下载歌曲，或到「本机」一栏扫描这台设备里的歌" to "Download songs, or scan this device under “On this device”",
        "长按歌曲选「下载」，或在歌单页点下载按钮" to "Long-press a song and pick Download, or use the download button on a playlist",
        "先在上面选风格" to "Pick a style above first",
        "搜一首歌加进来" to "Search for a song to add",
        "播放几首歌或收藏专辑后，封面会出现在这里" to "Covers appear here after you play songs or save albums",
        "在下面的扫描列表里点「添加」" to "Tap Add in the scan list below",
        "接上光驱后会自动显示" to "Shows up once you connect a disc drive",
        "放进音乐 CD 后会自动显示" to "Shows up once you insert an audio CD",
        "点上面的按钮添加边框、角标或图片贴纸" to "Use the buttons above to add frames, badges or stickers",
        "到 设置 → 插件 导入音源脚本后，这里会出现它的歌单" to "Import a source plugin in Settings → Plugins and its playlists appear here",
        "（对方可能隐藏了排行）" to " (they may have hidden their ranking)",
        "鼠标侧键" to "Mouse back button",
    )
    val ja: Map<String, String> = mapOf(
        "复制" to "コピー",
        "在另一台设备配置同一 WebDAV 后会自动出现" to "別の端末で同じ WebDAV を設定すると自動で表示されます",
        "听几首歌再来看看" to "何曲か聴いてからまた見てください",
        "下载歌曲，或到「本机」一栏扫描这台设备里的歌" to "曲をダウンロードするか、「この端末」でスキャンしてください",
        "长按歌曲选「下载」，或在歌单页点下载按钮" to "曲を長押しして「ダウンロード」、またはプレイリストのダウンロードボタンから",
        "先在上面选风格" to "先に上でスタイルを選んでください",
        "搜一首歌加进来" to "曲を検索して追加してください",
        "播放几首歌或收藏专辑后，封面会出现在这里" to "曲を再生するかアルバムを保存すると、ここにカバーが並びます",
        "在下面的扫描列表里点「添加」" to "下のスキャン一覧で「追加」を押してください",
        "接上光驱后会自动显示" to "光学ドライブを接続すると自動で表示されます",
        "放进音乐 CD 后会自动显示" to "音楽 CD を入れると自動で表示されます",
        "点上面的按钮添加边框、角标或图片贴纸" to "上のボタンで枠、バッジ、ステッカーを追加できます",
        "到 设置 → 插件 导入音源脚本后，这里会出现它的歌单" to "設定 → プラグイン で音源を読み込むと、ここにプレイリストが表示されます",
        "（对方可能隐藏了排行）" to "（相手がランキングを非公開にしている可能性があります）",
        "鼠标侧键" to "マウスの戻るボタン",
    )
}
