package cc.catsuki.nekoplay.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cc.catsuki.nekoplay.ActionRow
import cc.catsuki.nekoplay.CrossResume
import cc.catsuki.nekoplay.EmptyNote
import cc.catsuki.nekoplay.Fs
import cc.catsuki.nekoplay.HandoffDevice
import cc.catsuki.nekoplay.LocalNav
import cc.catsuki.nekoplay.NIcon
import cc.catsuki.nekoplay.NIcons
import cc.catsuki.nekoplay.NSwitch
import cc.catsuki.nekoplay.OutlineBtn
import cc.catsuki.nekoplay.Page
import cc.catsuki.nekoplay.PrimaryBar
import cc.catsuki.nekoplay.Rule
import cc.catsuki.nekoplay.T
import cc.catsuki.nekoplay.Tag
import cc.catsuki.nekoplay.bottomLine
import cc.catsuki.nekoplay.c
import cc.catsuki.nekoplay.fmt
import cc.catsuki.nekoplay.switchRow
import cc.catsuki.nekoplay.tr
import kotlinx.coroutines.launch

@Composable
fun CrossResumePage() {
    val nav = LocalNav.current
    val p = c
    val scope = rememberCoroutineScope()
    val list by CrossResume.devices.collectAsState()

    LaunchedEffect(Unit) {
        CrossResume.ensureLoaded()
        if (CrossResume.configured) CrossResume.syncNow()
    }

    val mobile = list.filter { it.isMobile }
    val desktop = list.filter { !it.isMobile }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(18.dp)) {
        item {
            Column {
                Tag("HANDOFF")
                Spacer(Modifier.height(4.dp))
                T(tr("跨端续播"), Fs.HERO, w = 800, lh = 1.3f)
                Spacer(Modifier.height(10.dp))
                Rule()
            }
        }

        if (!CrossResume.configured) {
            item {
                Column(Modifier.padding(top = 20.dp)) {
                    T(
                        tr("跨端续播复用 WebDAV 同步通道，请先在「备份 / 导入」中配置 WebDAV 地址。"),
                        14,
                        p.s,
                        lines = 4,
                        lh = 1.5f,
                    )
                    Spacer(Modifier.height(14.dp))
                    ActionRow {
                        PrimaryBar("前往配置 WebDAV", NIcons.chevronRight, Modifier.weight(1f)) {
                            nav.push(Page.Backup)
                        }
                    }
                }
            }
            return@LazyColumn
        }

        item {
            Row(Modifier.padding(top = 12.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                val err = CrossResume.lastError
                OutlineBtn(if (CrossResume.syncing) "同步中…" else if (err != null) "重试同步" else "立即同步") {
                    if (!CrossResume.syncing) {
                        scope.launch {
                            val ok = CrossResume.syncNow()
                            nav.toast = if (ok) "已同步跨端设备状态" else "同步失败：${CrossResume.lastError ?: ""}"
                        }
                    }
                }
                Spacer(Modifier.width(12.dp))
                // 真实同步状态：失败原因或上次成功的时间（播放、暂停、切歌时会自动同步）
                val status = when {
                    err != null -> tr("同步失败") + "：" + err
                    CrossResume.lastSyncAt > 0 -> tr("上次同步") + " " + java.text.SimpleDateFormat("HH:mm").format(java.util.Date(CrossResume.lastSyncAt))
                    else -> ""
                }
                if (status.isNotEmpty()) T(status, 12, if (err != null) p.bad else p.s, lines = 2, modifier = Modifier.weight(1f))
            }
        }

        if (mobile.isNotEmpty()) {
            item {
                Column(Modifier.padding(top = 16.dp, bottom = 4.dp)) {
                    T(tr("移动端"), 12, p.s, w = 700)
                }
            }
            items(mobile, key = { it.id }) { dev ->
                HandoffDeviceRow(dev, CrossResume.isDeviceEnabled(dev.id)) {
                    CrossResume.setDeviceEnabled(dev.id, it)
                }
            }
        }

        if (desktop.isNotEmpty()) {
            item {
                Column(Modifier.padding(top = 16.dp, bottom = 4.dp)) {
                    T(tr("桌面端"), 12, p.s, w = 700)
                }
            }
            items(desktop, key = { it.id }) { dev ->
                HandoffDeviceRow(dev, CrossResume.isDeviceEnabled(dev.id)) {
                    CrossResume.setDeviceEnabled(dev.id, it)
                }
            }
        }

        if (list.isEmpty()) {
            item {
                EmptyNote("NO DEVICES", "在另一台设备配置同一 WebDAV 后会自动出现", Modifier.padding(top = 20.dp))
            }
        }

        item {
            T(
                tr("播放、暂停、切歌和拖动进度时自动同步，在另一台设备打开时提示续播"),
                12,
                p.s,
                lines = 3,
                lh = 1.5f,
                modifier = Modifier.padding(top = 18.dp),
            )
        }
    }
}

@Composable
private fun HandoffDeviceRow(dev: HandoffDevice, on: Boolean, onToggle: (Boolean) -> Unit) {
    val p = c
    Row(
        Modifier.fillMaxWidth().defaultMinSize(minHeight = 56.dp).switchRow(on, onChange = onToggle).bottomLine().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        NIcon(if (dev.isMobile) NIcons.phone else NIcons.disc, 20.dp, p.s)
        Spacer(Modifier.width(12.dp))
        // 只显示设备名，不再在下面列正在放的歌和进度
        T(dev.name, 15, p.k, w = 600, lines = 2, modifier = Modifier.weight(1f))
        NSwitch(on, onChange = onToggle)
    }
}

@Composable
fun CrossResumeBanner(modifier: Modifier = Modifier) {
    val dev by CrossResume.candidate.collectAsState()
    val d = dev ?: return
    val t = d.track ?: return
    val p = c
    Row(
        modifier
            .padding(horizontal = 16.dp)
            .fillMaxWidth()
            .bottomLine(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        NIcon(if (d.isMobile) NIcons.phone else NIcons.disc, 18.dp, p.p)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            T("${d.name} · ${t.title}", 13, p.k, w = 700, lines = 1)
            T(fmt(d.posMs), 11, p.s, mono = true)
        }
        OutlineBtn("续播") { CrossResume.resumeFrom(d) }
        Spacer(Modifier.width(6.dp))
        OutlineBtn("关闭") { CrossResume.dismissCandidate() }
    }
}
