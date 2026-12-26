package cc.catsuki.nekoplay

/** 整个歌单的混音（MIX 首页、加歌、混音预设导入导出）的界面文字 */
internal object I18nMixSetDict {
    val en: Map<String, String> = mapOf(
        "歌单混音" to "Playlist Mix",
        "整个播放列表按顺序像 DJ 一样一首接一首：每两首之间一段过渡，点开可以单独调" to
            "Mix the whole queue in order like a DJ set: one transition between every two songs, tap one to fine-tune it",
        "像 DJ 一样把整个歌单接起来：对齐节拍、交换低音；可以逐段调" to "Mix the whole playlist like a DJ: match beats and swap the bass; tune each transition",
        "现在是随机播放，混音会按随机到的顺序接；想按这里的顺序放，先切回列表循环" to
            "Shuffle is on, so songs are mixed in shuffled order. Switch to repeat-all to play them in this order",
        "分析全部" to "Analyze all", "开始分析整个歌单的节拍和调性" to "Analyzing tempo and key for the whole playlist",
        "添加歌曲" to "Add songs", "混音预设" to "Mix preset", "还原默认" to "Reset all",
        "整个歌单都回到默认过渡" to "Every transition is back to the default", "整个歌单都用「%s」过渡" to "Every transition now uses %s",
        "播放列表是空的：先加几首歌，再来排过渡" to "The queue is empty. Add a few songs, then arrange the transitions",
        "按住右边的三横线可以挪位置，点歌可以从这首播放或移出；点两首之间的过渡可以调长度、曲线和对齐位置" to
            "Drag the handle on the right to move a song, tap a song to play from it or remove it; tap a transition to change its length, curves and alignment",
        "单独设置" to "Custom", "没分析：按普通淡入淡出接" to "Not analyzed: plain crossfade", "节拍没测出" to "No beat found",
        "差太多不对齐" to "too far to match", "调性顺" to "keys match", "调性跨度大" to "keys clash",
        "从这首开始播放" to "Play from here", "上移" to "Move up", "下移" to "Move down", "移出混音" to "Remove from mix",
        "没有可用的音源：到 设置 → 插件 导入" to "No music source yet: import one in Settings → Plugins",
        "搜索失败：" to "Search failed: ", "搜歌名、歌手，加到混音最后" to "Search songs or artists to add to the end",
        "还没有最近播放，搜一首歌加进来" to "Nothing played recently yet. Search for a song to add", "没搜到" to "No results",
        "已加到混音最后：" to "Added to the end: ",
        "导出到文件" to "Export to file", "复制到剪贴板" to "Copy to clipboard", "从剪贴板导入" to "Import from clipboard",
        "已复制混音预设，发给别人后对方可以从剪贴板导入" to "Mix preset copied. Others can import it from their clipboard",
        "剪贴板是空的" to "The clipboard is empty", "已导出：" to "Exported: ",
        "把整个歌单和每段过渡存成一个文件，换台设备也能导入" to "Save the playlist and every transition as one file you can import on any device",
        "不是有效的混音预设" to "Not a valid mix preset", "预设来自更新的版本，先更新应用" to "This preset is from a newer version. Update the app first",
        "预设里没有歌" to "The preset has no songs", "%d 首" to "%d songs", "导入混音预设" to "Import mix preset",
        "换成这套歌单" to "Replace the queue", "已换成预设里的歌单，过渡也都设好了" to "Queue replaced with the preset, transitions included",
        "只导入过渡设置" to "Import transitions only", "已导入过渡设置：同样两首歌相邻时就用它" to "Transitions imported. They apply whenever the same two songs are next to each other",
        "对齐位置" to "Alignment", "低音" to "Bass", "手动拉过的曲线" to "Hand-drawn curves", "拉过的点会跟着预设一起导出" to "Your points are exported with the preset",
        "重置曲线" to "Reset curves", "拖曲线上的小方块改形状，首尾两个点只能上下拉" to "Drag the squares on a curve to reshape it. The first and last points only move up and down",
    )

    val ja: Map<String, String> = mapOf(
        "歌单混音" to "プレイリストミックス",
        "整个播放列表按顺序像 DJ 一样一首接一首：每两首之间一段过渡，点开可以单独调" to "再生キュー全体を DJ のように順番につなぐ：曲と曲の間ごとに遷移があり、タップで個別に調整",
        "像 DJ 一样把整个歌单接起来：对齐节拍、交换低音；可以逐段调" to "DJ のようにプレイリスト全体をつなぐ：ビート合わせ、低音入れ替え、遷移ごとに調整",
        "现在是随机播放，混音会按随机到的顺序接；想按这里的顺序放，先切回列表循环" to "シャッフル中はシャッフル順でつながります。この順で流すには全曲リピートに戻してください",
        "分析全部" to "すべて解析", "开始分析整个歌单的节拍和调性" to "プレイリスト全体のテンポとキーを解析中",
        "添加歌曲" to "曲を追加", "混音预设" to "ミックスプリセット", "还原默认" to "すべて既定に戻す",
        "整个歌单都回到默认过渡" to "すべての遷移を既定に戻しました", "整个歌单都用「%s」过渡" to "すべての遷移を「%s」にしました",
        "播放列表是空的：先加几首歌，再来排过渡" to "キューが空です。曲を追加してから遷移を並べましょう",
        "按住右边的三横线可以挪位置，点歌可以从这首播放或移出；点两首之间的过渡可以调长度、曲线和对齐位置" to "右の三本線をドラッグで移動、曲をタップでそこから再生・削除、遷移をタップで長さ・カーブ・位置を調整",
        "单独设置" to "個別設定", "没分析：按普通淡入淡出接" to "未解析：通常のクロスフェード", "节拍没测出" to "ビート未検出",
        "差太多不对齐" to "差が大きく合わせない", "调性顺" to "キー相性良", "调性跨度大" to "キーが離れている",
        "从这首开始播放" to "ここから再生", "上移" to "上へ", "下移" to "下へ", "移出混音" to "ミックスから外す",
        "没有可用的音源：到 设置 → 插件 导入" to "音源がありません：設定 → プラグインで追加してください",
        "搜索失败：" to "検索に失敗：", "搜歌名、歌手，加到混音最后" to "曲名・アーティストを検索して最後に追加",
        "还没有最近播放，搜一首歌加进来" to "最近の再生がありません。曲を検索して追加", "没搜到" to "見つかりません",
        "已加到混音最后：" to "最後に追加：",
        "导出到文件" to "ファイルに書き出し", "复制到剪贴板" to "クリップボードにコピー", "从剪贴板导入" to "クリップボードから読み込み",
        "已复制混音预设，发给别人后对方可以从剪贴板导入" to "ミックスプリセットをコピーしました。相手はクリップボードから読み込めます",
        "剪贴板是空的" to "クリップボードが空です", "已导出：" to "書き出し先：",
        "把整个歌单和每段过渡存成一个文件，换台设备也能导入" to "プレイリストとすべての遷移を 1 つのファイルに保存し、他の端末でも読み込めます",
        "不是有效的混音预设" to "有効なミックスプリセットではありません", "预设来自更新的版本，先更新应用" to "新しいバージョンのプリセットです。アプリを更新してください",
        "预设里没有歌" to "プリセットに曲がありません", "%d 首" to "%d 曲", "导入混音预设" to "ミックスプリセットを読み込む",
        "换成这套歌单" to "キューを置き換える", "已换成预设里的歌单，过渡也都设好了" to "プリセットのキューと遷移に置き換えました",
        "只导入过渡设置" to "遷移設定だけ読み込む", "已导入过渡设置：同样两首歌相邻时就用它" to "遷移を読み込みました。同じ 2 曲が並ぶと使われます",
        "对齐位置" to "位置合わせ", "低音" to "低音", "手动拉过的曲线" to "手動で描いたカーブ", "拉过的点会跟着预设一起导出" to "描いた点はプリセットと一緒に書き出されます",
        "重置曲线" to "カーブをリセット", "拖曲线上的小方块改形状，首尾两个点只能上下拉" to "カーブ上の四角をドラッグして形を変えます。最初と最後の点は上下だけ動きます",
    )
}
