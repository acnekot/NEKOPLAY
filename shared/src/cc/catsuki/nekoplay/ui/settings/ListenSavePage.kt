package cc.catsuki.nekoplay.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cc.catsuki.nekoplay.Fs
import cc.catsuki.nekoplay.ListenSave
import cc.catsuki.nekoplay.LocalRowSubs
import cc.catsuki.nekoplay.Rule
import cc.catsuki.nekoplay.SwitchRow
import cc.catsuki.nekoplay.T
import cc.catsuki.nekoplay.Tag
import cc.catsuki.nekoplay.c
import cc.catsuki.nekoplay.tr

@Composable
fun ListenSavePage() {
    val p = c
    LaunchedEffect(Unit) { ListenSave.ensureLoaded() }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(18.dp)) {
        item {
            Column {
                Tag("LISTEN & SAVE")
                Spacer(Modifier.height(4.dp))
                T(tr("边听边存"), Fs.HERO, w = 800, lh = 1.3f)
                Spacer(Modifier.height(10.dp))
                Rule()
            }
        }
        item {
            SwitchRow("免费歌曲", null, ListenSave.freeOn) { ListenSave.setFree(it) }
        }
        item {
            SwitchRow("VIP 专属曲库歌曲", "会占用当月付费下载额度", ListenSave.vipOn) {
                ListenSave.setVip(it)
            }
        }
        item {
            SwitchRow(
                "仅存常听歌曲",
                "省空间 · 根据听歌行为自动保存常听歌曲（播放 3 次及以上）",
                ListenSave.frequentOnly,
            ) {
                ListenSave.updateFrequentOnly(it)
            }
        }
        item {
            if (LocalRowSubs.current) Column(Modifier.padding(top = 18.dp)) {
                T(
                    tr("开启后播放过程中缓存完的歌曲自动保存为本地文件，不会额外消耗流量。"),
                    12,
                    p.s,
                    lines = 4,
                    lh = 1.6f,
                )
                Spacer(Modifier.height(6.dp))
                T(tr("部分受限歌曲不支持保存。"), 12, p.s, lines = 2, lh = 1.6f)
                Spacer(Modifier.height(6.dp))
                T(
                    tr("开启仅存常听歌曲后，将根据听歌行为下载常听歌曲，节约存储空间。"),
                    12,
                    p.s,
                    lines = 4,
                    lh = 1.6f,
                )
            }
        }
    }
}
