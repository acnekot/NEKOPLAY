package cc.catsuki.nekoplay

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 设置按「在哪一页看到」放在一起，不按「是颜色还是摆位置」拆开：
 * 歌词停在哪、怎么对齐在歌词页；仪表在哪显示和音频仪表在一起；评论区的几个选项放一组
 */
class SettingsTopicTest {
    private val src = File("../shared/src/cc/catsuki/nekoplay/ui/screens")
    // Windows 上检出是 CRLF，统一成 \n 再按行尾找段落
    private fun read(name: String) = File(src, name).readText().replace("\r\n", "\n")
    private val sections = read("SettingsSections.kt")
    private val layout = read("SettingsLayout.kt")
    private val screen = read("SettingsScreen.kt")

    private fun block(text: String, from: String, to: String): String {
        val start = text.indexOf(from)
        assertTrue(start >= 0, "找不到 $from")
        val end = text.indexOf(to, start + from.length)
        assertTrue(end > start, "找不到 $to")
        return text.substring(start, end)
    }

    @Test fun lyricPositionRowsLiveOnLyricPage() {
        val lyric = block(sections, "fun LazyListScope.settingsLyricSection", "\n}\n")
        val style = lyric.indexOf("SetLine(\"歌词滚动样式\"")
        val rows = listOf("SetLine(\"当前句位置\"", "SetLine(\"歌词对齐\"", "SwitchRow(\"当前句指示条\"")
        val at = rows.map { lyric.indexOf(it) }
        rows.zip(at).forEach { (r, i) -> assertTrue(i > style, "$r 应当在歌词设置页里、歌词滚动样式下面") }
        assertTrue(at.zipWithNext().all { (a, b) -> a < b }, "顺序应当是 当前句位置 → 歌词对齐 → 当前句指示条")
        assertTrue(at.last() < lyric.indexOf("SetLine(\"歌词字号\""), "位置相关选项应当排在歌词字号前面")
        assertTrue("SetLine(\"当前句位置\"" !in layout && "SetLine(\"歌词对齐\"" !in layout && "歌词布局" !in layout, "布局页不应再放歌词位置")
    }

    @Test fun allFourAnchorsAndBothAlignsKept() {
        assertEquals(listOf("顶部", "保留上一句", "偏上", "居中"), LyricPref.ANCHORS)
        assertEquals(listOf("左对齐", "居中"), LyricPref.ALIGNS)
    }

    @Test fun meterPlacesSitWithAudioMeters() {
        val play = block(screen, "\"play\" -> {", "\"storage\" -> {")
        val meters = play.indexOf("NavRow(\"音频仪表\"")
        listOf("桌面仪表条", "播放页仪表带", "迷你播放条波形").forEach {
            assertTrue(play.indexOf("SwitchRow(\"$it\"") > meters, "$it 应当跟在音频仪表下面")
        }
        assertTrue("SwitchRow(\"播放页仪表带\"" !in layout && "SwitchRow(\"迷你播放条波形\"" !in layout, "布局页不应再放仪表开关")
    }

    @Test fun commentOptionsAreOneGroup() {
        val group = block(layout, "Group(tr(\"评论区\"))", "\n}\n")
        listOf("SwitchRow(\"上滑打开评论区\"", "CommentBgSettings()", "CommentLayoutSettings()", "CommentReplySettings()", "CommentEnterSettings()").forEach {
            assertTrue(it in group, "$it 应当在评论区这一组")
        }
        assertTrue("CommentBgSettings()" !in sections && "CommentEnterSettings()" !in sections, "外观页不应再放评论区选项")
    }

    /** 每一页从上到下的分组小标题和设置行，换分类、漏一行、重复一行都会红 */
    @Test fun everyPageKeepsItsRows() {
        val home = block(layout, "fun LazyListScope.settingsHomeSection", "\n}\n")
        val player = block(layout, "fun LazyListScope.settingsPlayerSection", "\n}\n")
        val look = block(sections, "fun LazyListScope.settingsLookSection", "\n}\n")
        assertTrue("if (!outfit) settingsBackground(nav, p)" in look, "关着新主题系统时，背景这一组要接在主题与颜色后面")
        val pages = mapOf(
            look to listOf(
                // 「装扮」只在新主题系统开着时出现，顶替皮肤、动态取色和背景这几行
                "主题与颜色", "外观主题", "深色模式", "装扮", "SkinRow", "MonetRow",
                "字体与大小", "FontSettings", "界面缩放", "自适应大小", "留白", "动效", "动效",
            ),
            block(sections, "fun LazyListScope.settingsBackground", "\n}\n") to listOf("背景", "自定义背景", "BgColorRow", "背景图片", "栏位不透明度"),
            block(screen, "\"play\" -> {", "\"storage\" -> {") to listOf(
                "音质", "音质", "流量音质", "独占 USB 通道", "音效", "音量均衡", "效果器", "VST 插件 (Beta)",
                "切歌", "淡入淡出", "无缝播放", "混音过渡", "上一首直接切歌", "控制", "耳机线控切歌", "通知栏媒体按钮",
                "音频仪表", "音频仪表", "桌面仪表条", "播放页仪表带", "迷你播放条波形",
            ),
            block(screen, "\"storage\" -> {", "\"desktop\" -> {") to
                listOf("歌曲文件", "本地音乐", "下载位置", "边听边存", "占用空间", "存储空间管理", "播放缓存", "ImageCacheRow"),
            block(screen, "\"desktop\" -> {", "\"data\" -> {") to listOf(
                "窗口", "始终使用手机布局", "关闭窗口后继续播放", "窗口圆角", "红绿灯窗口按钮", "侧拉模式", "侧拉模式", "侧拉宽度",
                "其他", "快捷键", "Discord 状态", "Discord Client ID",
            ),
            block(screen, "\"data\" -> {", "\"adv\" -> ") to listOf("备份 / 导入", "跨端续播", "听歌统计"),
        )
        pages.forEach { (text, want) -> assertEquals(want, rows(text)) }
        val homeRows = listOf("首页", "首页内容来源", "首页布局", "底栏", "显示顶栏", "顶栏头像", "曲库", "曲库显示个人资料", "个人封面", "横幅边缘", "歌曲列表", "VIP 标识位置", "歌单显示序号")
        assertEquals(homeRows, rows(home))
        assertEquals(
            listOf(
                "样式", "播放页样式", "播放控件样式", "封面过渡", "宽屏封面大小", "按钮与进度条", "播放页按钮", "播放页顶栏头像", "按钮竖栏自动隐藏", "进度条显示缓存",
                "评论区", "上滑打开评论区", "CommentBgSettings", "CommentLayoutSettings", "CommentReplySettings", "CommentEnterSettings",
            ),
            rows(player),
        )
    }

    private val shared = "(?:Font|CommentBg|CommentLayout|CommentReply|CommentEnter)Settings|(?:Skin|Monet|BgColor|ImageCache)Row"
    private val rowRe = Regex("(?:Group\\(tr\\(|(?:SetLine|SwitchRow|NavRow|ActRow)\\((?:if \\(Plat\\.isDesktop\\) )?)\"([^\"]+)\"|\\b($shared)\\(")
    private fun rows(text: String) = rowRe.findAll(text).map { it.groupValues[1].ifEmpty { it.groupValues[2] } }.toList()

    @Test fun groupTitlesAreTranslated() {
        val titles = listOf(sections, layout, screen).flatMap { Regex("""Group\(tr\("([^"]+)"\)\)""").findAll(it).map { m -> m.groupValues[1] }.toList() }.toSet()
        assertTrue(titles.size >= 20, "扫到的分组小标题太少：$titles")
        assertEquals(emptyList(), titles.filter { it !in I18nDict.en || it !in I18nDict.ja }, "缺英文或日文译文")
    }

    /** 外观、播放页上收起来的细调都还在下一层：页面接得上，入口也在 */
    @Test fun fineTuningMovedOneLevelDown() {
        val swatches = read("SettingsSwatches.kt")
        mapOf("bgcolor" to "BgColorSettings()", "monet" to "MonetSettings()", "notify" to "NotifyButtonsSetting()").forEach { (sec, page) ->
            assertTrue("\"$sec\" -> item { $page }" in screen, "$sec 这一页不见了")
            assertTrue("Page.SetSub(\"$sec\")" in screen + swatches, "没有入口能进 $sec")
        }
        assertTrue("Page.SkinStudio" in swatches, "配色与皮肤要能进皮肤工坊")
    }

    /** 插件写在 layout 的设置项和 settings:layout 跳转落到「播放页」，播放页「更多」里的入口也是这一页 */
    @Test fun oldLayoutTargetOpensPlayerPage() {
        TestEnv.init()
        val nav = Nav()
        openPluginTarget(nav, "settings:layout")
        assertEquals(Page.SetSub("layout"), nav.stack.last())
        assertTrue("\"layout\" -> settingsPlayerSection(" in screen)
        assertTrue("SecRow(\"播放页\", NIcons.disc) { nav.push(Page.SetSub(\"layout\")) }" in screen)
        assertTrue("SecRow(\"首页与曲库\", NIcons.layout) { nav.push(Page.SetSub(\"home\")) }" in screen)
    }
}
