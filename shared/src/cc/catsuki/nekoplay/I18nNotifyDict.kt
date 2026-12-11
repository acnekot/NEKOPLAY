package cc.catsuki.nekoplay

/** 通知栏媒体按钮（#113）的界面文字 */
internal object I18nNotifyDict {
    val en: Map<String, String> = mapOf(
        "通知栏媒体按钮" to "Notification media buttons",
        "选要放进播放通知的按钮和顺序，不选就保持原来的样子；能显示几个、锁屏上有没有由系统决定，放不下时先显示排在前面的" to
            "Choose which buttons appear in the playback notification and in what order. Pick none to keep the default. " +
            "The system decides how many fit and whether they show on the lock screen; buttons higher in the list come first.",
        "播放模式" to "Play mode",
        "取消收藏" to "Unlike",
        "收藏 / 取消收藏正在放的歌，图标跟着变" to "Like or unlike the current song; the icon follows its state",
        "开关桌面歌词；没有悬浮窗权限时提示去授权" to "Turn desktop lyrics on or off; asks for the overlay permission when it's missing",
        "在列表循环、单曲循环、随机播放之间切换" to "Switch between repeat all, repeat one and shuffle",
        "要先允许 NEKOPLAY 显示在其他应用上层，才能打开桌面歌词" to "Allow NEKOPLAY to display over other apps to turn on desktop lyrics",
    )
    val ja: Map<String, String> = mapOf(
        "通知栏媒体按钮" to "通知のメディアボタン",
        "选要放进播放通知的按钮和顺序，不选就保持原来的样子；能显示几个、锁屏上有没有由系统决定，放不下时先显示排在前面的" to
            "再生通知に表示するボタンと順番を選びます。選ばなければ元のままです。" +
            "表示できる数やロック画面に出るかはシステムが決め、入りきらない場合は上にあるものから表示します。",
        "播放模式" to "再生モード",
        "取消收藏" to "お気に入り解除",
        "收藏 / 取消收藏正在放的歌，图标跟着变" to "再生中の曲をお気に入りに追加・解除します。アイコンも切り替わります",
        "开关桌面歌词；没有悬浮窗权限时提示去授权" to "デスクトップ歌詞のオン・オフ。オーバーレイ権限がないときは許可を案内します",
        "在列表循环、单曲循环、随机播放之间切换" to "全曲リピート・1曲リピート・シャッフルを切り替えます",
        "要先允许 NEKOPLAY 显示在其他应用上层，才能打开桌面歌词" to "デスクトップ歌詞をオンにするには、NEKOPLAY に「他のアプリの上に重ねて表示」を許可してください",
    )
}
