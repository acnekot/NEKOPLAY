package cc.catsuki.nekoplay

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.unit.dp

/**
 * 更新弹窗的主按钮和下载进度（应用内下载更新）。
 * 安卓 / 桌面：在应用里下载、核对大小和 SHA-256 后调起安装；iOS 或拿不到安装包时照旧打开浏览器（openInBrowser）。
 */
@Composable fun UpdateActions(info: Updater.Info, openInBrowser: (String) -> Unit) {
    val inApp = UpdateDownload.supported && info.asset != null
    val dl = if (inApp) UpdateDownload.stateFor(info) else null
    if (dl != null) UpdateProgress(dl)
    when {
        !inApp -> PrimaryBar("立即下载更新", NIcons.download, Modifier.fillMaxWidth()) { openInBrowser(info.url ?: info.page) }
        dl == null -> PrimaryBar("立即下载更新", NIcons.download, Modifier.fillMaxWidth()) { UpdateDownload.start(info) }
        dl is UpdateDownload.State.Running || dl is UpdateDownload.State.Verifying ->
            OutlineBtn("取消下载", Btn.L, modifier = Modifier.fillMaxWidth()) { UpdateDownload.cancel() }
        dl is UpdateDownload.State.Ready -> PrimaryBar("安装更新", NIcons.download, Modifier.fillMaxWidth()) { UpdateDownload.install() }
        else -> PrimaryBar("重新下载", NIcons.download, Modifier.fillMaxWidth()) { UpdateDownload.start(info) }
    }
}

/** 下载进度：细条 + 下面一行（左边百分比或状态，右边大小和镜像）；失败时说明用红色 */
@Composable private fun UpdateProgress(s: UpdateDownload.State) {
    val p = c
    val frac = when (s) {
        is UpdateDownload.State.Running -> if (s.total > 0) (s.got.toFloat() / s.total).coerceIn(0f, 1f) else 0f
        is UpdateDownload.State.Verifying, is UpdateDownload.State.Ready -> 1f
        is UpdateDownload.State.Failed -> 0f
    }
    val shown by animateFloatAsState(frac, if (AnimStyle.off) snap<Float>() else tween<Float>(160))
    val (left, right) = when (s) {
        is UpdateDownload.State.Running ->
            (if (s.total > 0) "${(frac * 100).toInt()}%" else UpdateDownload.fmtSize(s.got)) to
                listOfNotNull(
                    // 增量包很小、几秒就下完，不写走的哪个镜像，窄屏也放得下
                    tr("增量更新").takeIf { s.delta },
                    if (s.total > 0) "${UpdateDownload.fmtSize(s.got)} / ${UpdateDownload.fmtSize(s.total)}" else null,
                    s.via?.takeIf { !s.delta }?.let { tr("镜像") + " " + it },
                ).joinToString("  ·  ")
        is UpdateDownload.State.Verifying -> tr("正在校验安装包…") to ""
        is UpdateDownload.State.Ready -> (s.hint ?: tr("已下载并通过校验，正在打开安装")) to ""
        is UpdateDownload.State.Failed -> s.msg to ""
    }
    val failed = s is UpdateDownload.State.Failed
    Column(Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
        if (!failed) Box(Modifier.fillMaxWidth().height(6.dp).background(p.k.copy(alpha = .1f)).drawBehind {
            drawRect(p.p, size = androidx.compose.ui.geometry.Size(size.width * shown, size.height))
        })
        Row(Modifier.fillMaxWidth().padding(top = if (failed) 0.dp else 8.dp), verticalAlignment = Alignment.Top) {
            T(left, if (s is UpdateDownload.State.Running) 14 else 12, if (failed) p.bad else if (s is UpdateDownload.State.Running) p.k else p.s,
                if (s is UpdateDownload.State.Running) 700 else 400, mono = s is UpdateDownload.State.Running, lines = 3, lh = 1.4f, modifier = Modifier.weight(1f))
            if (right.isNotEmpty()) T(right, 12, p.s, mono = true, lines = 1, modifier = Modifier.padding(start = 10.dp))
        }
    }
}
