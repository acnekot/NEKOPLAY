package cc.catsuki.nekoplay

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 设置 → 外观 → 装扮：看图挑一套，或者用自己的照片；点一下整个应用跟着换 */
@Composable internal fun OutfitPage() {
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val pick = Plat.impl.imagePicker { bytes ->
        scope.launch {
            try { Outfit.setPhoto(bytes) } catch (e: CancellationException) { throw e } catch (_: Exception) { nav.toast = tr("读不了这张图片") }
        }
    }
    val cards = Outfit.KITS.map { it.id to it.name } + (Outfit.PHOTO to "自己的照片")
    LazyColumn(Modifier.widthIn(max = 980.dp).fillMaxSize(), contentPadding = pagePadding()) {
        item { T(tr("装扮"), Fs.HERO, w = 800, lh = 1.3f); Spacer(Modifier.height(14.dp)) }
        cards.chunked(if (Screen.wide) 5 else 2).forEach { line ->
            item(key = line.first().first) {
                Row(Modifier.fillMaxWidth().padding(bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    line.forEach { (id, name) ->
                        OutfitCard(id, name, Modifier.weight(1f)) { if (id == Outfit.PHOTO && !Outfit.hasPhoto) pick() else Outfit.pick(id) }
                    }
                    if (line.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
        if (Outfit.id == Outfit.PHOTO) item { Row(Modifier.padding(bottom = 8.dp)) { OutlineBtn("换一张", Btn.M) { pick() } } }
        if (Outfit.hasArt) {
            item { TuneRow("虚化", Outfit.blur) { Outfit.tune(blur = it) } }
            item { TuneRow("压底", Outfit.cover) { Outfit.tune(cover = it) } }
        }
        if (!Screen.wide) item { NavRow("底栏", null, tr("%d 个").format(NavItems.shown.size)) { nav.push(Page.NavBar) } }
    }
}

@Composable private fun TuneRow(title: String, v: Float, on: (Float) -> Unit) = SetLine(title, null) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { NSlider(v, 0f..1f, onDone = { Outfit.saveTune() }, onChange = on) }
        Spacer(Modifier.width(10.dp)); T("${(v * 100).toInt()}%", 14, c.p, 700, mono = true)
    }
}

/** 一张卡：上面是画，下面压着这一套的颜色（底、卡片、字、重点色） */
@Composable private fun OutfitCard(id: String, name: String, modifier: Modifier, onClick: () -> Unit) {
    val p = c
    val on = Outfit.id == id; val dark = p.dark
    val shape = RoundedCornerShape(12.dp)
    val photo = if (id == Outfit.PHOTO) Outfit.photo else null
    var art by remember(id, dark) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(id, dark) { if (id != Outfit.PHOTO) art = withContext(Dispatchers.Default) { OutfitArt.render(id, 330, 420, dark) } }
    val pal = remember(id, dark, Outfit.photo) { Outfit.palOf(id, dark) }
    Column(modifier.press(.97f, onClick = onClick)) {
        Box(Modifier.fillMaxWidth().aspectRatio(.8f).clip(shape).background(p.ph).border(if (on) 3.dp else 1.dp, if (on) p.p else p.l2, shape)) {
            (photo ?: art)?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            if (id == Outfit.PHOTO && photo == null) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { NIcon(NIcons.plus, 28.dp, p.s) }
            else Row(
                Modifier.align(Alignment.BottomStart).padding(10.dp).background(pal.page.copy(alpha = .82f), RoundedCornerShape(50)).padding(horizontal = 9.dp, vertical = 7.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) { listOf(pal.sheet, pal.s, pal.k, pal.p).forEach { Box(Modifier.size(13.dp).background(it, CircleShape).border(1.dp, pal.l2, CircleShape)) } }
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            T(tr(name), 15, w = 700, lines = 1, modifier = Modifier.weight(1f))
            if (on) T(tr("使用中"), 12, p.p, 700)
        }
    }
}
