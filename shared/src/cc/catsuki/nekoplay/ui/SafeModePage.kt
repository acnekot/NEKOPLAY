package cc.catsuki.nekoplay.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cc.catsuki.nekoplay.CrashLog
import cc.catsuki.nekoplay.Edition
import cc.catsuki.nekoplay.SafeMode
import cc.catsuki.nekoplay.tr

/** 安全模式页里用到的颜色：不读主题设置（设置还没加载），只跟系统深浅色 */
private class SafePal(val bg: Color, val fg: Color, val sub: Color, val line: Color, val bad: Color)

/**
 * 安全模式页：连续几次打不开时代替主界面显示（见 SafeMode / CrashLog）。
 * 只用 foundation 的基础控件和系统字体，不用主题、皮肤、插件这些模块，避免安全模式自己也打不开。
 * onLaunch：用户选好启动方式后，各端接着做正常的初始化
 */
@Composable fun SafeModePage(onLaunch: () -> Unit) {
    val dark = isSystemInDarkTheme()
    val p = remember(dark) {
        if (dark) SafePal(Color(0xFF121212), Color(0xFFF2F2F2), Color(0xFFA8A8A8), Color(0xFF333333), Color(0xFFFF6B5E))
        else SafePal(Color(0xFFF6F4EF), Color(0xFF111111), Color(0xFF666666), Color(0xFFD9D6CF), Color(0xFFD0362B))
    }
    @Suppress("DEPRECATION") val clip = androidx.compose.ui.platform.LocalClipboardManager.current
    val uri = androidx.compose.ui.platform.LocalUriHandler.current
    val rev by CrashLog.rev.collectAsState()
    val entries = remember(rev) { CrashLog.list() }
    var note by remember { mutableStateOf<String?>(null) }
    var copied by remember { mutableStateOf(false) }
    var confirmReset by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(Unit) { CrashLog.markSeen() }
    fun go(prep: () -> Unit) {
        runCatching(prep)
        SafeMode.active = false
        onLaunch()
    }
    Box(Modifier.fillMaxSize().background(p.bg).windowInsetsPadding(WindowInsets.safeDrawing), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 640.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 22.dp, vertical = 24.dp)) {
            Txt("SAFE MODE", 12, p.sub, 700, mono = true)
            Spacer(Modifier.height(4.dp))
            Txt(tr("安全模式"), 30, p.fg, 800)
            Spacer(Modifier.height(8.dp))
            val intro = tr("NEKOPLAY 连续 %d 次没能正常打开，这次先进安全模式。设置、插件和播放队列都还没加载，可以先在这里处理再启动")
            Txt(intro.replace("%d", "${CrashLog.streak}"), 14, p.sub)
            Spacer(Modifier.height(14.dp)); Line(p, 3)

            Section("START", p)
            Action(tr("正常启动"), tr("照常加载；如果还是打不开，下次会再进安全模式"), p) { go {} }
            Action(tr("停用全部插件后启动"), tr("插件全部关掉，之后可以在插件管理里逐个打开"), p) { go { SafeMode.disablePlugins() } }
            Action(tr("清空播放队列后启动"), tr("不再恢复上次没放完的队列"), p) { go { SafeMode.clearQueue() } }

            Section("REPAIR", p)
            Action(tr("清理缓存"), tr("删掉图片和歌曲缓存，下载的歌和歌单不受影响"), p) {
                note = if (runCatching { SafeMode.clearCache() }.isSuccess) tr("已清理缓存") else tr("清理缓存失败")
            }
            val resetNote = tr("外观、播放、音效等设置恢复默认；账号、歌单、插件和下载不受影响")
            Action(if (confirmReset) tr("再点一次确认重置") else tr("重置设置"), resetNote, p, danger = confirmReset) {
                if (!confirmReset) confirmReset = true
                else { confirmReset = false; note = if (runCatching { SafeMode.resetSettings() }.isSuccess) tr("设置已恢复默认") else tr("重置设置失败") }
            }
            if (Edition.selfUpdate) Action(tr("下载最新版"), tr("在浏览器里打开发布页；安装包没下完整也会打不开，重新下载安装试试"), p) {
                runCatching { uri.openUri(RELEASES) }.onFailure { note = tr("打不开浏览器") }
            }
            note?.let { msg ->
                Spacer(Modifier.height(10.dp))
                Txt(msg, 13, p.fg, 700)
            }

            Section("CRASH LOG", p)
            if (entries.isEmpty()) Txt(tr("没有记下出错信息。原生代码崩溃或被系统结束时可能记不到"), 13, p.sub)
            entries.forEach { e ->
                val expanded = open == e.at
                Column(Modifier.fillMaxWidth().clickable { open = if (expanded) null else e.at }.padding(vertical = 10.dp)) {
                    Txt(CrashLog.stamp(e.at), 12, p.sub, mono = true)
                    Txt(e.head.ifEmpty { "-" }, 13, p.bad, 600, mono = true, lines = if (expanded) 6 else 2)
                    if (expanded) SelectionContainer { Txt(e.text, 11, p.fg, mono = true, lines = Int.MAX_VALUE, modifier = Modifier.padding(top = 6.dp)) }
                }
                Line(p, 1)
            }
            if (entries.isNotEmpty()) Action(tr("复制全部出错信息"), tr("贴到 issue 或发给开发者"), p) {
                clip.setText(AnnotatedString(CrashLog.report(entries))); copied = true
            }
            if (copied) Txt(tr("已复制出错信息"), 13, p.fg, 700)
        }
    }
}

private const val RELEASES = "https://github.com/acnekot/NEKOPLAY/releases"

@Composable private fun Section(tag: String, p: SafePal) {
    Spacer(Modifier.height(22.dp))
    Txt(tag, 12, p.sub, 700, mono = true)
    Spacer(Modifier.height(6.dp))
}

@Composable private fun Line(p: SafePal, h: Int) = Box(Modifier.fillMaxWidth().height(h.dp).background(if (h > 1) p.fg else p.line))

@Composable private fun Action(title: String, sub: String, p: SafePal, danger: Boolean = false, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 12.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Txt(title, 16, if (danger) p.bad else p.fg, 700)
            Txt(sub, 12, p.sub, lines = 3)
        }
        Txt("→", 16, p.sub, modifier = Modifier.padding(start = 12.dp))
    }
    Line(p, 1)
}

@Composable private fun Txt(text: String, size: Int, color: Color, w: Int = 400, mono: Boolean = false, lines: Int = 4, modifier: Modifier = Modifier) {
    val family = if (mono) FontFamily.Monospace else FontFamily.Default
    BasicText(text, modifier, TextStyle(color = color, fontSize = size.sp, fontWeight = FontWeight(w), fontFamily = family, lineHeight = (size * 1.4f).sp),
        maxLines = lines)
}
