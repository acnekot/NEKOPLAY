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
import cc.catsuki.nekoplay.Rule
import cc.catsuki.nekoplay.SwitchRow
import cc.catsuki.nekoplay.T
import cc.catsuki.nekoplay.Tag
import cc.catsuki.nekoplay.VolumeNorm
import cc.catsuki.nekoplay.c
import cc.catsuki.nekoplay.tr

@Composable
fun VolumeNormPage() {
    val p = c
    LaunchedEffect(Unit) { VolumeNorm.ensureLoaded() }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(18.dp)) {
        item {
            Column {
                Tag("LOUDNESS")
                Spacer(Modifier.height(4.dp))
                T(tr("音量均衡"), Fs.HERO, w = 800, lh = 1.3f)
                Spacer(Modifier.height(10.dp))
                Rule()
            }
        }
        item {
            SwitchRow("歌曲", null, VolumeNorm.songOn) { VolumeNorm.setSong(it) }
        }
        item {
            SwitchRow("播客", null, VolumeNorm.podcastOn) { VolumeNorm.setPodcast(it) }
        }
        item {
            Column(Modifier.padding(top = 18.dp)) {
                T(
                    tr("音量均衡可以在播放不同歌曲、播客时，自动平衡音量大小，不会出现音量忽高忽低的情况"),
                    12,
                    p.s,
                    lines = 4,
                    lh = 1.6f,
                )
            }
        }
    }
}
