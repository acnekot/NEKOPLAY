package cc.catsuki.nekoplay

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/**
 * 桌面端横向卡片行（LazyRow）左右翻页箭头：
 * 不劫持鼠标垂直滚轮（避免主页上下滚到一半被横向列表卡住），仅在鼠标悬停该行且对应方向还有卡片时显示轻按钮。
 * 手机与平板零包裹、零额外开销。
 */
@Composable internal fun DesktopHorizontalArrows(
    state: LazyListState,
    modifier: Modifier = Modifier,
    step: Int = 3,
    content: @Composable (Modifier) -> Unit,
) {
    if (!Plat.isDesktop) {
        content(modifier)
        return
    }
    val src = remember { MutableInteractionSource() }
    val hovered by src.collectIsHoveredAsState()
    val canBack by remember(state) { derivedStateOf { state.canScrollBackward } }
    val canNext by remember(state) { derivedStateOf { state.canScrollForward } }
    val scope = rememberCoroutineScope()
    val p = c
    Box(modifier.fillMaxWidth().hoverable(src)) {
        content(Modifier)
        AnimatedVisibility(
            hovered && canBack,
            Modifier.align(Alignment.CenterStart).padding(start = 6.dp),
            enter = fadeIn(Motion.quick()),
            exit = fadeOut(Motion.quick()),
        ) {
            Box(
                Modifier.size(34.dp).background(p.sheet.copy(alpha = .92f)).nbf(1.dp, p.k).press(.92f) {
                    val target = (state.firstVisibleItemIndex - step).coerceAtLeast(0)
                    scope.launch { state.animateScrollToItem(target) }
                },
                contentAlignment = Alignment.Center,
            ) { NIcon(NIcons.back, 16.dp, p.k) }
        }
        AnimatedVisibility(
            hovered && canNext,
            Modifier.align(Alignment.CenterEnd).padding(end = 6.dp),
            enter = fadeIn(Motion.quick()),
            exit = fadeOut(Motion.quick()),
        ) {
            Box(
                Modifier.size(34.dp).background(p.sheet.copy(alpha = .92f)).nbf(1.dp, p.k).press(.92f) {
                    val last = (state.layoutInfo.totalItemsCount - 1).coerceAtLeast(0)
                    val target = (state.firstVisibleItemIndex + step).coerceAtMost(last)
                    scope.launch { state.animateScrollToItem(target) }
                },
                contentAlignment = Alignment.Center,
            ) { NIcon(NIcons.chevronRight, 16.dp, p.k) }
        }
    }
}

/**
 * 桌面端普通曲目行行尾：悬停时在时长左侧浮现「喜欢 / 下一首播放」并在行尾显示「…」，不再隐藏时长。
 * 仅在鼠标悬停时才组合快捷按钮并订阅喜欢状态，未悬停行零额外开销。
 */
@Composable internal fun DesktopTrackTail(t: Track, hovered: Boolean, onMore: () -> Unit, duration: @Composable () -> Unit) {
    if (!hovered) {
        duration()
        return
    }
    val nav = LocalNav.current
    val likedIds by Store.likedIds.collectAsState()
    val liked = t.id in likedIds
    val p = c
    Row(verticalAlignment = Alignment.CenterVertically) {
        TipBox(if (liked) "取消喜欢" else "喜欢") {
            Box(Modifier.size(28.dp).press(.9f, haptic = true) {
                val was = t.id in Store.likedIds.value
                Store.toggleLike(t) { nav.toast = it }
                nav.toast = if (was) "已取消喜欢" else "已喜欢"
            }, contentAlignment = Alignment.Center) {
                NIcon(if (liked) NIcons.heart else NIcons.heartLine, 15.dp, if (liked) p.p else p.s)
            }
        }
        TipBox("下一首播放") {
            Box(Modifier.size(28.dp).press(.9f, haptic = true) {
                Ctl.enqueueNext(t)
                nav.toast = "已加入「下一首播放」"
            }, contentAlignment = Alignment.Center) {
                NIcon(NIcons.plus, 15.dp, p.s)
            }
        }
        Spacer(Modifier.width(6.dp))
        duration()
        Spacer(Modifier.width(4.dp))
        TipBox("更多操作") {
            Box(Modifier.size(32.dp).press(.92f, onClick = onMore), contentAlignment = Alignment.Center) {
                NIcon(NIcons.more, 18.dp, p.k)
            }
        }
    }
}
