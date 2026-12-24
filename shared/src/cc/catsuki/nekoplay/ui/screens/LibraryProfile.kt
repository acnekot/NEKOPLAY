package cc.catsuki.nekoplay

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 曲库最顶上的个人中心：头像、昵称、会员（名字、等级、到期日）、签名，下面一格格资料：
 * 关注、粉丝、账号等级、累计听歌（音源给的首数）、本机听歌（本机统计的时长）、村龄。
 * 拿不到的项不显示。点头像和名字进「我的主页」，右边「编辑资料」。没登录时显示本地用户和登录按钮。
 * 能登录的音源不止一个时，一次显示一个，左右滑或点上面的音源按钮切换。
 */
/** 打开时停在第几个音源（主音源是 0；测试出图时换） */
internal var libProfileStartPage = 0

@Composable internal fun LibraryProfileCard(main: JsSource?, prof: Profile?, onEdit: (Profile) -> Unit) {
    val acc by PluginStore.accounts.collectAsState()
    // 每个能登录的音源一页，主音源在最前；一个都没有时只有本机这一页
    val pids = remember(main?.id, acc, Plugins.rev) {
        val all = Plugins.enabledSources.filter { it.canLogin || acc.containsKey(it.id) }.map { it.id }
        (listOfNotNull(main?.id?.takeIf { it in all }) + all.filter { it != main?.id }).ifEmpty { listOf("") }
    }
    if (pids.size == 1) { SourceProfile(pids[0], main, prof, onEdit); return }
    val scope = rememberCoroutineScope()
    val pager = rememberPagerState(libProfileStartPage.coerceIn(0, pids.size - 1)) { pids.size }
    Column(Modifier.fillMaxWidth()) {
        // 音源切换按钮：和左右滑同步，电脑上靠它切；只换这块显示的资料，不改正在用的音源
        Row(Modifier.padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            pids.forEachIndexed { i, pid -> ChipBtn(Plugins.nameOf(pid), pager.currentPage == i) { scope.launch { pager.animateScrollToPage(i) } } }
        }
        // 一次只显示一个音源；各页格子数不同时高度平滑过渡
        HorizontalPager(pager, Modifier.fillMaxWidth().animateContentSize(Motion.standard()), verticalAlignment = Alignment.Top, key = { pids[it] }) { i ->
            SourceProfile(pids[i], main, prof, onEdit)
        }
    }
}

/** 一个音源的资料：主音源用当前账号，其它音源问它自己的 account()（缓存在 PageMemo，来回切不再转圈） */
@Composable private fun SourceProfile(pid: String, main: JsSource?, mainProf: Profile?, onEdit: (Profile) -> Unit) {
    val acc by PluginStore.accounts.collectAsState()
    val isMain = pid.isNotEmpty() && pid == main?.id
    val other by produceState(PageMemo.peek<Profile>("acct:$pid"), pid, acc[pid], ProfileEdit.rev) {
        if (isMain || pid.isEmpty() || !acc.containsKey(pid)) { value = null; return@produceState }
        runCatching { SourceApi.accountOf(pid) }.getOrNull()?.let { PageMemo.put("acct:$pid", it); value = it }
    }
    val prof = if (isMain) mainProf else if (pid.isNotEmpty() && acc.containsKey(pid)) other else null
    val src = if (pid.isEmpty()) null else Plugins.get(pid)
    if (prof == null) GuestProfile(src) else AccountProfile(prof) { onEdit(prof) }
}

@Composable private fun localCell(): Cell? {
    val days by Stats.days.collectAsState()
    val localSec = remember(days) { if (Features.on("stats")) days.values.sum() else 0L }
    if (localSec <= 0) return null
    return Cell("本机听歌", if (localSec >= 3600) "${localSec / 3600}" else if (localSec >= 60) "${localSec / 60}" else "$localSec", if (localSec >= 3600) "小时" else if (localSec >= 60) "分钟" else "秒")
}

/** 没登录：本地用户，能登录的音源给登录按钮 */
@Composable private fun GuestProfile(src: JsSource?) {
    val nav = LocalNav.current
    val p = c
    val local = localCell()
    val canLogin = src?.canLogin == true
    if (!canLogin && local == null) return
    Column(Modifier.fillMaxWidth().padding(bottom = 18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ProfileFace(null)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                T(tr("本地用户"), 20, w = 800, lines = 1)
                T(tr("未登录"), 12, p.s, mono = true, ls = .04f)
            }
            if (canLogin && src != null) { val m = src; OutlineBtn("${tr("登录")} ${m.name}", Btn.M) { nav.push(Page.PluginLogin(m.id)) } }
        }
        if (local != null) CellGrid(listOf(local))
    }
}

@Composable private fun AccountProfile(prof: Profile, onEdit: () -> Unit) {
    val nav = LocalNav.current
    val p = c
    val localCell = localCell()
    val src = remember(prof.uid, Plugins.rev) { Plugins.ofOrNull(prof.uid) }
    val canUser = src != null && (src.caps.isEmpty() || src.has("user"))
    // 和「我的主页」共用缓存：进出主页、改完资料、左右切音源都不用重新等
    val u by rememberPageData<User>("user:${prof.uid}:$canUser", refresh = ProfileEdit.rev) {
        if (canUser) userPageFetch(prof.uid) else User(prof.uid, prof.name, prof.avatar.ifEmpty { null }, null, "", 0, 0, 0, 0)
    }
    val vipKey = "vip:${prof.uid}"
    val vip by produceState(PageMemo.peek<VipBox>(vipKey)?.v, prof.uid, src?.caps, ProfileEdit.rev) {
        if (src?.has("vipInfo") == true) runCatching { SourceApi.vipInfo(prof.uid) }.onSuccess { PageMemo.put(vipKey, VipBox(it)); value = it }
    }
    val canEdit = ProfileEdit.canEdit(prof.uid)
    val openMe = { nav.push(Page.User(prof.uid, prof.name)) }
    Column(Modifier.fillMaxWidth().padding(bottom = 18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.press(onClick = openMe)) { ProfileFace(prof.avatar.ifEmpty { null } ?: u?.avatar) }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f).press(onClick = openMe)) {
                T(prof.name, 20, w = 800, lines = 1)
                val v = vip
                if (v != null) {
                    Spacer(Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.background(p.p).padding(horizontal = 6.dp, vertical = 1.dp)) {
                            T(v.name + if (v.level > 0) " Lv.${v.level}" else "", 11, Color.White, 800, lines = 1)
                        }
                        if (v.expireAt > 0) {
                            Spacer(Modifier.width(8.dp))
                            T(remember(v.expireAt) { SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(v.expireAt)) } + " " + tr("到期"), 12, p.s, mono = true, lines = 1)
                        }
                    }
                } else if (!canUser) T(Plugins.sourceName(prof.uid) ?: tr("已登录"), 12, p.s, mono = true, ls = .04f, lines = 1)
                val sign = u?.signature
                if (!sign.isNullOrBlank()) T(sign, 13, p.s, lines = 1, modifier = Modifier.padding(top = 4.dp))
            }
            Spacer(Modifier.width(10.dp))
            if (canEdit) ProfileEditBtn(onEdit) else Box(Modifier.press(onClick = openMe)) { NIcon(NIcons.chevronRight, 16.dp, p.s) }
        }
        val uu = u
        val (canFollows, canFans) = followListCaps(prof.uid)
        val cells = buildList {
            if (canUser && uu != null) {
                add(Cell("关注", two(uu.follows), onClick = if (canFollows) ({ nav.push(Page.Follows(prof.uid, prof.name, false, uu.follows)) }) else null))
                add(Cell("粉丝", two(uu.fans), onClick = if (canFans) ({ nav.push(Page.Follows(prof.uid, prof.name, true, uu.fans)) }) else null))
                if (uu.level > 0) add(Cell("等级", "LV.${uu.level}"))
                if (uu.listened > 0) add(Cell(uu.listenedLabel.ifEmpty { "累计听歌" }, "${uu.listened}", uu.listenedUnit.ifEmpty { "首" }))
            }
            localCell?.let { add(it) }
            if (uu != null && uu.createDays > 0) add(Cell("村龄", "${uu.createDays}", "天"))
        }
        if (cells.isNotEmpty()) CellGrid(cells)
    }
}

/** 缓存里放「问过了、不是会员」也要能放 null */
private class VipBox(val v: VipInfo?)

private class Cell(val k: String, val v: String, val unit: String = "", val onClick: (() -> Unit)? = null)

/** 资料格子：手机一行三格，宽屏一行放下 */
@Composable private fun CellGrid(cells: List<Cell>) {
    val p = c
    val per = if (Screen.wide) cells.size.coerceAtLeast(1) else cells.size.coerceIn(1, 3)
    Column(Modifier.padding(top = 16.dp)) {
        cells.chunked(per).forEachIndexed { r, row ->
            Row(Modifier.fillMaxWidth()) {
                for (i in 0 until per) {
                    val cell = row.getOrNull(i)
                    val left = i > 0
                    Column(
                        Modifier.weight(1f).drawBehind {
                            if (cell == null) return@drawBehind
                            val col = p.l2
                            drawRect(col, size = androidx.compose.ui.geometry.Size(size.width, 1.dp.toPx()))
                            if (left) drawRect(col, size = androidx.compose.ui.geometry.Size(1.dp.toPx(), size.height))
                        }.then(if (cell?.onClick != null) Modifier.press(onClick = cell.onClick) else Modifier)
                            .padding(start = if (left) 14.dp else 0.dp, top = 12.dp, bottom = if (r == (cells.size - 1) / per) 4.dp else 12.dp),
                    ) {
                        if (cell != null) {
                            Row(Modifier.height(16.dp), verticalAlignment = Alignment.CenterVertically) {
                                T(tr(cell.k), 11, p.s, mono = true, ls = .08f, lines = 1)
                                if (cell.onClick != null) { Spacer(Modifier.width(2.dp)); NIcon(NIcons.chevronRight, 12.dp, p.s) }
                            }
                            // 数字用等宽字体、单位用正文字体，按基线对齐；行高固定，格子一样高
                            Row(Modifier.height(30.dp), verticalAlignment = Alignment.Bottom) {
                                T(cell.v, 20, mono = true, lines = 1, lh = 1.2f, modifier = Modifier.alignByBaseline())
                                if (cell.unit.isNotEmpty()) { Spacer(Modifier.width(4.dp)); T(tr(cell.unit), 13, p.s, lines = 1, lh = 1.2f, modifier = Modifier.alignByBaseline()) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable private fun ProfileFace(url: String?) {
    val p = c
    Box(Modifier.size(72.dp).background(p.p).nb(1.dp, p.k), contentAlignment = Alignment.Center) {
        T(tr("猫"), 28, Color.White, 900)
        if (url != null) AsyncImage(img(url, 192), null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
    }
}
