package cc.catsuki.nekoplay

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

// ======================= 应用顶栏最边上那一格 =======================
// 平时点了进设置，画成头像或菜单图标（设置 → 首页与曲库 → 顶栏头像）；
// 播放页开着、顶栏还露在上面时换成分享，或者不显示（设置 → 播放页 → 播放页顶栏头像）。
// 这是应用的顶栏，和播放页自己那行右上角的按钮（TopBtns.kt）是两个位置。

internal enum class Corner { SETTINGS, SHARE, NONE }

/** [canShare]：有歌、歌词卡片功能也开着。没有歌词的歌、播客照样能分享，图上放封面和歌名 */
internal fun cornerOf(player: Boolean, canShare: Boolean): Corner = when {
    !player -> Corner.SETTINGS
    canShare && UiPref.playerCorner == 0 -> Corner.SHARE
    else -> Corner.NONE
}

@Composable internal fun CornerBtn(box: Dp, icon: Dp, avatar: Dp) {
    val nav = LocalNav.current
    val hasTrack by remember { Now.state.map { it.current != null }.distinctUntilChanged() }.collectAsState(Now.state.value.current != null)
    AnimatedContent(cornerOf(nav.player, hasTrack && Features.on("card")), contentAlignment = Alignment.Center, label = "corner",
        transitionSpec = { (fadeIn(Motion.standard()) togetherWith fadeOut(Motion.quick())) using SizeTransform(clip = false) { _, _ -> Motion.standard() } }) { now ->
        when (now) {
            Corner.SETTINGS -> SettingsBtn(box, icon) { Avatar(avatar, (avatar.value * .45f).toInt()) }
            Corner.SHARE -> {
                val what = tr("分享")
                Box(Modifier.size(box).semantics { contentDescription = what }.press(.92f, true) { nav.share = Now.state.value.current }, contentAlignment = Alignment.Center) {
                    NIcon(SP_SHARE, icon)
                }
            }
            Corner.NONE -> Box(Modifier.height(box))
        }
    }
}

/** 进设置的按钮：画 [avatar]，或者设置里换成的菜单图标 */
@Composable internal fun SettingsBtn(box: Dp, icon: Dp, avatar: @Composable () -> Unit) {
    val nav = LocalNav.current
    val what = tr("设置")
    Box(Modifier.size(box).semantics { contentDescription = what }.press { nav.openSettings() }, contentAlignment = Alignment.Center) {
        if (UiPref.cornerMenu) NIcon(NIcons.queue, icon) else avatar()
    }
}
