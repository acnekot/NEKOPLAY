package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** 收起时显示几条 */
private const val SHORT = 6

@Composable private fun ChangeKind.color(): Color = when (this) {
    ChangeKind.ADD -> if (c.dark) Color(0xFF3FB950) else Color(0xFF1A7F37)
    ChangeKind.DROP -> c.bad
    ChangeKind.EDIT -> c.s
    ChangeKind.FIX -> c.p
}

/**
 * 更新摘要，像看代码对比那样一行一条：+ 新增、- 去掉（划掉）、~ 改动、* 修复，最上面是「哪一版 → 哪一版」和图例。
 * 只列前几条，点开看全部；[maxH] 不为空时在这个高度里滚（弹窗用）
 */
@Composable internal fun ChangeList(title: String, set: ChangeSet, maxH: Dp? = null) {
    val p = c
    var all by remember(set.to) { mutableStateOf(false) }
    val shown = remember(set, all) { ChangeLog.head(set.list, if (all) Int.MAX_VALUE else SHORT) }
    Column(Modifier.fillMaxWidth()) {
        T(tr(title), 12, p.s, 700)
        // 版本号很长，两个放不下一行时整个换行，不从中间断开
        FlowRow(Modifier.padding(top = 2.dp, bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (v in listOfNotNull(set.from, if (set.from != null) "→ ${set.to}" else set.to)) T(v, 12, p.k, 700, mono = true, lines = 2, lh = 1.45f)
        }
        Column(Modifier.fillMaxWidth().then(if (maxH != null) Modifier.heightIn(max = maxH) else Modifier).background(p.k.copy(alpha = .05f))
            .then(if (maxH != null) Modifier.verticalScroll(rememberScrollState()) else Modifier).padding(vertical = 8.dp)) {
            if (set.list.isEmpty()) {
                T(tr("这一版没写更新内容，点「查看详情」看看"), 13, p.k, lines = 3, lh = 1.5f, modifier = Modifier.padding(horizontal = 12.dp))
                return@Column
            }
            FlowRow(Modifier.padding(horizontal = 12.dp).padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                for (k in ChangeKind.entries) {
                    val n = set.list.count { it.kind == k }
                    if (n > 0) T("${k.sign} ${tr(k.label)} $n", 12, k.color(), 700)
                }
            }
            for (x in shown) ChangeRow(x)
            if (set.list.size > SHORT) Box(Modifier.padding(start = 12.dp, top = 8.dp)) {
                SmallBtn(if (all) "收起" else tr("展开全部 %d 条").replace("%d", "${set.list.size}"), hit = false) { all = !all }
            }
        }
    }
}

@Composable private fun ChangeRow(x: Change) {
    val p = c
    val tint = x.kind.color()
    val what = tr(x.kind.label)
    Row(Modifier.fillMaxWidth().background(if (x.kind == ChangeKind.ADD || x.kind == ChangeKind.DROP) tint.copy(alpha = .12f) else Color.Transparent).padding(horizontal = 12.dp, vertical = 3.dp),
        verticalAlignment = Alignment.Top) {
        T(x.kind.sign, 13, tint, 800, mono = true, lh = 1.5f, modifier = Modifier.semantics { contentDescription = what })
        Spacer(Modifier.width(8.dp))
        val drop = x.kind == ChangeKind.DROP
        T(x.brief, 13, if (drop) p.s else p.k, lines = 6, lh = 1.5f, modifier = Modifier.weight(1f), strike = drop)
    }
}

/** 新版本的摘要：本机这一版 → 新版本 */
internal fun newChanges(info: Updater.Info) = ChangeSet("v$APP_VERSION", info.title, info.changes)

/** 本机这一版的摘要：能查到上一版就和上一版比，不然用随包带的 */
internal fun myChanges(): ChangeSet? = Updater.latest?.mine ?: Updater.built
