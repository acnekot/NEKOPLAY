package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

internal val PROFILE_BG_MODES = listOf("主页图", "自定义", "关闭")

/** 横幅下缘怎么消失进底色，曲库和个人主页各选各的 */
internal val BANNER_EDGES = listOf("渐变", "像素")

/**
 * 设置 → 首页与曲库 → 个人封面：顶上是和曲库一样的实时预览（能直接拖动图片定位、双指或滚轮缩放），
 * 下面是来源、模糊、渐变区域、横幅高度、图片缩放、水平 / 垂直位置和重置。
 * 改动只作用到曲库顶上的资料（「我的主页」一直是账号的原图，全局背景图也不受影响），停手 300ms 后存一次，离开这一页时再存一次（拖完马上返回也不丢）。
 * 打开时顺手刷新一次自己的主页资料：在官方 App 里换了主页背景图时，预览、曲库和「我的主页」一起换成新图。
 */
@Composable fun ProfileBgPage() {
    val nav = LocalNav.current
    val p = c
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { ProfileBg.load() } }
    // 拖动、滑动时不每次都写盘，停手再存；停手不到 300ms 就返回时，离开页面那一刻补存
    LaunchedEffect(UiPref.libProfileBlur, UiPref.libProfileFade, UiPref.libProfileH, UiPref.libProfileZoom, UiPref.libProfileX, UiPref.libProfileY) {
        delay(300); UiPref.save()
    }
    DisposableEffect(Unit) { onDispose { UiPref.save() } }
    val pick = Plat.impl.imagePicker { bytes ->
        scope.launch {
            runCatching { ProfileBg.set(bytes) }
                .onSuccess { UiPref.libProfileBg = 1; UiPref.save() }
                .onFailure { nav.toast = "读不了这张图片" }
        }
    }
    val me = Store.profile.value
    // 和曲库、「我的主页」读同一份资料缓存；打开时刷新一次，拿到新的主页图三处一起换
    val canUser = me != null && Plugins.ofOrNull(me.uid).let { it != null && (it.caps.isEmpty() || it.has("user")) }
    LaunchedEffect(me?.uid, canUser) {
        if (me != null && canUser) runCatching { userPageFetch(me.uid) }.onSuccess { PageMemo.put("user:${me.uid}:true", it) }
    }
    val home = me?.let { PageMemo.watch<User>("user:${it.uid}:$canUser")?.bg }
    val shown = ProfileBg.pick(home)
    val on = UiPref.libProfileBg != 2
    LazyColumn(Modifier.widthIn(max = 860.dp).fillMaxSize(), contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 28.dp)) {
        item { ProfileBgPreview(shown, me) }
        item {
            SetLine("来源", null) {
                ChipRow(PROFILE_BG_MODES.map { tr(it) }, UiPref.libProfileBg) { i ->
                    // 选自定义但还没有图：先去选一张，选好了才切过去
                    if (i == 1 && ProfileBg.image == null) pick() else { UiPref.libProfileBg = i; UiPref.save() }
                }
                if (UiPref.libProfileBg == 1 && ProfileBg.image != null) {
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlineBtn("换一张", Btn.M) { pick() }
                        OutlineBtn("清除", Btn.M) { ProfileBg.clear(); UiPref.libProfileBg = 0; UiPref.save() }
                    }
                }
            }
        }
        if (on) {
            item { SetLine("横幅边缘", null) { ChipRow(BANNER_EDGES.map { tr(it) }, UiPref.libProfileEdge) { UiPref.libProfileEdge = it; UiPref.save() } } }
            item { BgSlider("模糊", "${UiPref.libProfileBlur}", UiPref.libProfileBlur, 0..30) { UiPref.libProfileBlur = it } }
            item { BgSlider("渐变区域", "${UiPref.libProfileFade}%", UiPref.libProfileFade, 10..100) { UiPref.libProfileFade = it } }
            item { BgSlider("横幅高度", "${UiPref.libProfileH}", UiPref.libProfileH, 110..260) { UiPref.libProfileH = it } }
            item { BgSlider("图片缩放", "${UiPref.libProfileZoom}%", UiPref.libProfileZoom, 100..300) { UiPref.libProfileZoom = it } }
            item { BgSlider("水平位置", "${UiPref.libProfileX}", UiPref.libProfileX, -100..100) { UiPref.libProfileX = it } }
            item { BgSlider("垂直位置", "${UiPref.libProfileY}", UiPref.libProfileY, -100..100) { UiPref.libProfileY = it } }
            item {
                Box(Modifier.padding(top = 14.dp)) {
                    OutlineBtn("重置", Btn.M) {
                        UiPref.libProfileEdge = 0
                        UiPref.libProfileBlur = 0; UiPref.libProfileFade = PROFILE_FADE_DEFAULT; UiPref.libProfileH = PROFILE_H_DEFAULT
                        UiPref.libProfileZoom = 100; UiPref.libProfileX = 0; UiPref.libProfileY = 0; UiPref.save()
                    }
                }
            }
        }
    }
}

@Composable private fun BgSlider(title: String, value: String, v: Int, range: IntRange, onChange: (Int) -> Unit) =
    SetLine(title, null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { NSlider(v.toFloat(), range.first.toFloat()..range.last.toFloat(), onDone = { UiPref.save() }) { onChange(it.roundToInt()) } }
            Spacer(Modifier.width(10.dp)); T(value, 14, c.p, 700, mono = true)
        }
    }

/**
 * 预览：和曲库顶上同样的横幅和头像位置。在图上拖动换露出的位置，双指捏合或滚轮缩放；
 * 位置按相对比例存（-100 … 100），换图也不会露出空边。预览不另铺底色，开着全局背景图时下缘露出的就是背景图，和曲库一样。
 * 没图（关闭、没登录、音源不给）时显示原来的纯色样子。
 */
@Composable private fun ProfileBgPreview(b: Any?, me: Profile?) {
    val p = c
    val h = bannerH
    Box(Modifier.fillMaxWidth().height(h + 56.dp).nb(1.dp, p.l2)) {
        if (b != null) {
            ProfileBanner(
                b,
                Modifier.fillMaxWidth().height(h)
                    .pointerInput(Unit) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            val z = UiPref.libProfileZoom / 100f
                            // 手指往右拖，图跟着往右走，露出左边：对齐比例往负的方向
                            UiPref.libProfileX = (UiPref.libProfileX - pan.x / size.width * 200f / z).roundToInt().coerceIn(-100, 100)
                            UiPref.libProfileY = (UiPref.libProfileY - pan.y / size.height * 200f / z).roundToInt().coerceIn(-100, 100)
                            if (zoom != 1f) UiPref.libProfileZoom = (UiPref.libProfileZoom * zoom).roundToInt().coerceIn(100, 300)
                        }
                    }
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                val e = awaitPointerEvent()
                                if (e.type == PointerEventType.Scroll) {
                                    val dy = e.changes.firstOrNull()?.scrollDelta?.y ?: 0f
                                    UiPref.libProfileZoom = (UiPref.libProfileZoom - dy * 10f).roundToInt().coerceIn(100, 300)
                                    e.changes.forEach { it.consume() }
                                }
                            }
                        }
                    },
                BannerLook.cover,
            )
        } else {
            Box(Modifier.fillMaxWidth().height(h).background(p.ph))
        }
        Row(Modifier.align(Alignment.BottomStart).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(56.dp).background(p.p).nb(1.dp, p.k)) {
                val av = me?.avatar
                if (!av.isNullOrEmpty()) AsyncImage(img(av, 160), null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
            }
            Spacer(Modifier.width(12.dp))
            T(me?.name ?: tr("本地用户"), 17, w = 800, lines = 1)
        }
    }
}
