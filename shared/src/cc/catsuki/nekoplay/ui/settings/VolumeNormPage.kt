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

private fun fmt1(x: Float): String {
    val t = kotlin.math.round(x * 10f).toInt()
    val a = kotlin.math.abs(t)
    return (if (t < 0) "-" else "") + (a / 10) + "." + (a % 10)
}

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
                    tr("按 EBU R128 测量每首歌的响度，统一调到相近的音量，切歌时不会忽大忽小；提升时按峰值留余量，不会爆音"),
                    12,
                    p.s,
                    lines = 4,
                    lh = 1.6f,
                )
                VolumeNorm.currentInfo?.let { (lufs, db) ->
                    Spacer(Modifier.height(8.dp))
                    T(
                        tr("当前歌曲") + "  " + fmt1(lufs) + " LUFS · " + (if (db >= 0f) "+" else "") + fmt1(db) + " dB",
                        12,
                        p.s,
                        mono = true,
                    )
                }
            }
        }
    }
}
