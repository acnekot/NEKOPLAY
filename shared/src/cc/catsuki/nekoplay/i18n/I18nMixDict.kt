package cc.catsuki.nekoplay

/** 混音过渡（过渡编辑页、设置项、预设与曲线名）的界面文字 */
internal object I18nMixDict {
    val en: Map<String, String> = mapOf(
        "混音过渡" to "Mix Transitions",
        "歌和歌之间像 DJ 一样接上：对齐节拍、交换低音、交叉淡化" to "Blend songs like a DJ: match beats, swap the bass, crossfade",
        "像 DJ 一样接歌：对齐节拍、交换低音；可以逐对编辑" to "Blend songs like a DJ: match beats and swap the bass; edit each pair",
        "这台设备暂不支持混音过渡" to "Mix transitions aren't supported on this device",
        "播放列表里至少要有两首歌，才能编辑它们之间的过渡" to "Add at least two songs to the queue to edit the transition between them",
        "还原" to "Reset", "设为默认" to "Set as default", "保存" to "Save", "预设" to "Presets",
        "没单独设置过的歌之间都用这个过渡" to "Used between songs that have no transition of their own",
        "已保存这两首之间的过渡" to "Transition saved for these two songs",
        "先打开混音过渡" to "Turn on mix transitions first",
        "%d 个小节" to "%d bars", "过渡长度" to "Transition length", "当前：" to "Current: ",
        "音量" to "Volume", "均衡器" to "EQ", "滤波" to "Filter", "对齐节拍" to "Beat match",
        "把下一首临时调到同样的速度，鼓点对齐；速度差太多时不调" to "Temporarily match the next song's tempo so the beats line up; skipped when the tempos are too far apart",
        "拖动上下两条波形可以改两首歌对齐的位置，松手会吸附到拍子上" to "Drag either waveform to change where the songs line up; it snaps to the beat when you let go",
        "正在分析节拍和调性…" to "Analyzing tempo and key…",
        "有一首歌没法分析（在线试听、受限音源等），会按普通交叉淡化来接" to "One song can't be analyzed (preview, restricted source, etc.), so a plain crossfade is used",
        "有一首歌没测出稳定的节拍，过渡按秒计算，不对齐鼓点" to "One song has no steady beat, so the transition is timed in seconds without beat matching",
        "交叉" to "Linear", "等功率" to "Equal power", "淡入快出" to "Slow in, fast out", "快入淡出" to "Fast in, slow out",
        "无" to "None", "低音交换" to "Bass swap", "低音渐变" to "Bass blend",
        "上升" to "Rise", "下沉" to "Sink", "进场滤波" to "Filter in",
        "自动" to "Auto", "自定义" to "Custom", "淡入淡出" to "Fade", "快切" to "Cut",
    )

    val ja: Map<String, String> = mapOf(
        "混音过渡" to "ミックス遷移",
        "歌和歌之间像 DJ 一样接上：对齐节拍、交换低音、交叉淡化" to "DJ のように曲をつなぐ：ビートを合わせ、低音を入れ替え、クロスフェード",
        "像 DJ 一样接歌：对齐节拍、交换低音；可以逐对编辑" to "DJ のように曲をつなぐ：ビート合わせと低音の入れ替え。曲の組ごとに編集可能",
        "这台设备暂不支持混音过渡" to "この端末はミックス遷移に対応していません",
        "播放列表里至少要有两首歌，才能编辑它们之间的过渡" to "曲間の遷移を編集するには、再生キューに 2 曲以上必要です",
        "还原" to "元に戻す", "设为默认" to "既定に設定", "保存" to "保存", "预设" to "プリセット",
        "没单独设置过的歌之间都用这个过渡" to "個別に設定していない曲間ではこの遷移を使います",
        "已保存这两首之间的过渡" to "この 2 曲の遷移を保存しました",
        "先打开混音过渡" to "先にミックス遷移をオンにしてください",
        "%d 个小节" to "%d 小節", "过渡长度" to "遷移の長さ", "当前：" to "現在：",
        "音量" to "音量", "均衡器" to "イコライザー", "滤波" to "フィルター", "对齐节拍" to "ビート合わせ",
        "把下一首临时调到同样的速度，鼓点对齐；速度差太多时不调" to "次の曲を一時的に同じテンポにしてビートを揃えます。テンポ差が大きいときは調整しません",
        "拖动上下两条波形可以改两首歌对齐的位置，松手会吸附到拍子上" to "上下の波形をドラッグすると曲を合わせる位置を変えられます。離すと拍に吸着します",
        "正在分析节拍和调性…" to "テンポとキーを解析中…",
        "有一首歌没法分析（在线试听、受限音源等），会按普通交叉淡化来接" to "解析できない曲があるため（試聴・制限付き音源など）、通常のクロスフェードでつなぎます",
        "有一首歌没测出稳定的节拍，过渡按秒计算，不对齐鼓点" to "安定したビートが検出できない曲があるため、秒単位でつなぎビートは合わせません",
        "交叉" to "リニア", "等功率" to "等パワー", "淡入快出" to "ゆっくり入り速く抜ける", "快入淡出" to "速く入りゆっくり抜ける",
        "无" to "なし", "低音交换" to "低音スワップ", "低音渐变" to "低音ブレンド",
        "上升" to "ライズ", "下沉" to "シンク", "进场滤波" to "フィルターイン",
        "自动" to "自動", "自定义" to "カスタム", "淡入淡出" to "フェード", "快切" to "カット",
    )
}
