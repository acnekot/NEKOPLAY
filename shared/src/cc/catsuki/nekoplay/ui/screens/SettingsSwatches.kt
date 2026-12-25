package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.abs

// 设置 → 外观里的色块行：外观主题是一排小方块，配色、背景色各是一排小色块，细调点标题进下一层

private val SWATCH = 26.dp

/** 一个色块：画 26 见方，点按热区 34×36。[mark] 是右下角的小方块，画主色，用来分开底色一样的配色；读屏念 [name] */
@Composable private fun Swatch(fill: Color, on: Boolean, name: String, mark: Color? = null, onClick: () -> Unit) {
    val p = c
    Box(
        Modifier.size(34.dp, 36.dp).semantics { contentDescription = name; selected = on }.press(haptic = true, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(SWATCH).background(fill).border(if (on) 2.dp else 1.dp, if (on) p.p else p.l2), contentAlignment = Alignment.BottomEnd) {
            if (mark != null) Box(Modifier.padding(if (on) 2.dp else 1.dp).size(8.dp).background(mark))
        }
    }
}

/** 能左右滑的一排色块：热区比色块宽，往左让 4，第一块和标题左对齐 */
@Composable private fun SwatchLane(content: LazyListScope.() -> Unit) =
    LazyRow(Modifier.fillMaxWidth().layoutNoPad(18.dp), contentPadding = PaddingValues(horizontal = 14.dp), content = content)

/** 外观主题：名字写在小方块左下角，选中的加粗框。首次引导里仍用带缩略图的 [AppThemePicker] */
@Composable internal fun AppThemeBlocks() {
    val p = c
    val base = if (p.dark) Dark else Light
    val looks = listOf(
        base.page to base.k,
        lerp(base.page, base.k, .08f) to base.k,
        AppTheme.palOf(2, true)!!.let { it.page to it.p },
        AppTheme.palOf(3, true)!!.let { it.page to it.k },
    )
    LazyRow(Modifier.fillMaxWidth().layoutNoPad(18.dp), contentPadding = PaddingValues(horizontal = 18.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        itemsIndexed(AppTheme.NAMES) { i, name ->
            val on = AppTheme.id == i
            val (fill, ink) = looks[i]
            Box(
                Modifier.size(74.dp, 72.dp).semantics { selected = on }.press(.96f, true) { if (!on) AppTheme.set(i) }
                    .background(fill).border(if (on) 2.dp else 1.dp, if (on) p.p else p.l2).padding(6.dp),
                contentAlignment = Alignment.BottomStart,
            ) { T(tr(name), 11, ink, 700, fitMin = 8) }
        }
    }
}

/** 配色与皮肤：默认 + 内置 + 自己做的，点一下就换；现在用的名字在标题右边，点进去是皮肤工坊 */
@Composable internal fun SkinRow(nav: Nav) = SetMore("配色与皮肤", SkinStore.pickedName, onMore = { nav.push(Page.SkinStudio) }) {
    val p = c
    SwatchLane {
        item {
            val base = if (p.dark) Dark else Light
            Swatch(base.page, SkinStore.activeId.isEmpty(), tr("默认"), base.p) { SkinStore.livePreview = null; SkinStore.select("") }
        }
        items(SkinStore.pickable, key = { it.id }) { sk ->
            val pal = remember(sk, p) { sk.palette?.toPal() ?: p }
            Swatch(pal.page, SkinStore.activeId == sk.id, sk.name, pal.p) { SkinStore.livePreview = null; SkinStore.select(sk.id) }
        }
    }
}

/** 动态取色：从哪取色留在这一页；取色算法、浓淡和精确色相点标题进去调 */
@Composable internal fun MonetRow(nav: Nav) =
    SetMore("动态取色", Monet.ALGOS[Monet.algo], onMore = { nav.push(Page.SetSub("monet")) }) {
        val modes = Monet.availableModes
        ChipRow(modes.map { tr(Monet.MODES[it]) }, modes.indexOf(Monet.mode).coerceAtLeast(0)) { Monet.set(modes[it]) }
        if (Monet.mode == 2 && !Bg.on) T(tr("还没有设置自定义背景图"), 13, c.s, modifier = Modifier.padding(top = 8.dp))
        if (Monet.mode == 4) {
            Spacer(Modifier.height(8.dp))
            SwatchLane {
                items(Monet.HUES) { h -> Swatch(Monet.hsl(h, .6f, .55f), abs(Monet.hue - h) < 3, "${h.toInt()}°") { Monet.hue = h; Monet.save() } }
            }
        }
    }

/** 背景色：现在这个深浅模式的预设；自己调的颜色排在最后。另一个模式、滑条、Hex 和恢复默认点标题进去 */
@Composable internal fun BgColorRow(nav: Nav) {
    val dark = nowDarkBase()
    val cur = BgColor.of(dark)
    val presets = remember(dark) { (if (dark) BgColor.DARK_PRESETS else BgColor.LIGHT_PRESETS).mapNotNull(BgColor::parse) }
    SetMore("背景色", cur?.let(BgColor::hex) ?: "默认", onMore = { nav.push(Page.SetSub("bgcolor")) }) {
        SwatchLane {
            item { Swatch(Color(BgColor.defaultOf(dark)), cur == null, tr("默认")) { BgColor.set(dark, null) } }
            items(if (cur == null || cur in presets) presets else presets + cur) { v -> Swatch(Color(v), cur == v, BgColor.hex(v)) { BgColor.set(dark, v) } }
        }
    }
}
