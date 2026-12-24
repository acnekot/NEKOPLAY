package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Calendar
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * 编辑自己的资料：一行一项，左边名称、右边当前值和箭头，点进去改这一项、保存就提交。
 * 走登录音源插件的 profileInfo / updateProfile / avatarUpload / regions，插件没给的项不显示，
 * 能读不能改的（用户 ID、村龄、等级）只显示、不带箭头；都改不了时不给入口（见 [ProfileEdit.canEdit]）。
 * 入口在「我的主页」名字右边和「我的歌单」标题右边。
 */
object ProfileEdit {
    /** 保存过一次就加一：主页、歌单页据此重新拉资料 */
    var rev by mutableIntStateOf(0)

    /** 当前登录的这个账号能不能改资料 */
    fun canEdit(uid: String): Boolean {
        if (uid.isEmpty()) return false
        val me = Store.profile.value
        // 主音源看当前账号；其它音源（曲库个人资料左右滑到的）看它有没有登录着
        if (me?.uid != uid && !PluginStore.accounts.value.containsKey(Plugins.pidOf(uid))) return false
        val s = Plugins.ofOrNull(uid) ?: return false
        return s.has("updateProfile") || s.has("avatarUpload")
    }

    /** 头像：居中裁成正方形，边长不超过 640，转成 jpg 字节 */
    fun avatarJpeg(bytes: ByteArray): ByteArray {
        val img = Plat.impl.decodeImage(bytes, 1280) ?: throw IllegalArgumentException("读不了这张图片")
        val tmp = File(Plat.impl.cacheDir, "avatar_upload.jpg")
        Plat.impl.saveJpeg(squareCrop(img, 640), tmp)
        return tmp.readBytes().also { tmp.delete() }
    }

    private fun squareCrop(img: ImageBitmap, max: Int): ImageBitmap {
        val side = minOf(img.width, img.height)
        val out = minOf(side, max)
        if (img.width == img.height && side <= max) return img
        val dst = ImageBitmap(out, out)
        Canvas(dst).drawImageRect(
            img, IntOffset((img.width - side) / 2, (img.height - side) / 2), IntSize(side, side),
            IntOffset.Zero, IntSize(out, out), Paint(),
        )
        return dst
    }
}

private val GENDERS = listOf("保密", "男", "女")
private const val CHECK = "s2.4|M5 12l5 5 9-10"

/** 截图测试用：打开时直接进某一项（PField 的名字） */
internal var profileEditStartField: String? = null

private enum class PField(val title: String) { NAME("昵称"), GENDER("性别"), BIRTHDAY("生日"), REGION("地区"), SIGN("简介") }

/** 打开「地区」时滚轮停着的省和市：没填过的停在第一个，那不算改过 */
private fun shownRegion(cur: ProfileInfo, all: List<Region>?): Pair<Int, Int> {
    if (cur.province != 0) return cur.province to cur.city
    val first = all?.firstOrNull() ?: return 0 to 0
    return first.code to (first.cities.firstOrNull()?.code ?: 0)
}

/** 主页 / 歌单页上的「编辑资料」按钮 */
@Composable
internal fun ProfileEditBtn(onClick: () -> Unit) = OutlineBtn("编辑资料", Btn.M, onClick = onClick)

private fun ymd(ms: Long): Triple<Int, Int, Int> {
    val cal = Calendar.getInstance().apply { timeInMillis = ms }
    return Triple(cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH))
}

private fun birthdayText(ms: Long) = if (ms == 0L) tr("未设置") else ymd(ms).let { (y, m, d) -> "$y-${m.toString().padStart(2, '0')}-${d.toString().padStart(2, '0')}" }

/** 本机时区某天零点的毫秒；只用 get / set 单个字段，iOS 的日期类也有 */
private fun dayStartMs(y: Int, m: Int, d: Int): Long = Calendar.getInstance().apply {
    set(Calendar.DAY_OF_MONTH, 1); set(Calendar.YEAR, y); set(Calendar.MONTH, m - 1); set(Calendar.DAY_OF_MONTH, d)
    set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
}.timeInMillis

private fun daysInMonth(y: Int, m: Int): Int = when (m) {
    2 -> if ((y % 4 == 0 && y % 100 != 0) || y % 400 == 0) 29 else 28
    4, 6, 9, 11 -> 30
    else -> 31
}

/** 村龄：满几年，加上注册的年月 */
internal fun memberAgeText(createTime: Long, now: Long = System.currentTimeMillis()): String {
    val (y, m, d) = ymd(createTime)
    val (ny, nm, nd) = ymd(now)
    val years = ny - y - (if (nm < m || (nm == m && nd < d)) 1 else 0)
    val age = if (years >= 1) "$years ${tr("年")}" else tr("不到 1 年")
    return "$age（$y.${m.toString().padStart(2, '0')}）"
}

@OptIn(ExperimentalEncodingApi::class)
@Composable
internal fun ProfileEditView(uid: String, initial: Profile? = null, onClose: () -> Unit) {
    val nav = LocalNav.current
    val p = c
    val src = Plugins.ofOrNull(uid)
    val canInfo = src?.has("updateProfile") == true
    val canAvatar = src?.has("avatarUpload") == true
    val hasInfo = src?.has("profileInfo") == true
    val me = initial ?: Store.profile.value?.takeIf { it.uid == uid }
    val fallback = ProfileInfo(me?.name ?: "", me?.avatar?.ifEmpty { null }, "", 0)

    // 问到资料之前不让改：网易云要整份提交，没读到就可能把别的项冲掉
    var info by remember(uid) { mutableStateOf(if (hasInfo) null else fallback) }
    var preview by remember(uid) { mutableStateOf<ImageBitmap?>(null) }
    var editing by remember(uid) { mutableStateOf(profileEditStartField?.let { n -> PField.entries.firstOrNull { it.name == n } }) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val copy = rememberCopy()

    suspend fun reload() { SourceApi.profileInfo(uid)?.let { info = it } }
    LaunchedEffect(uid) {
        if (!hasInfo) return@LaunchedEffect
        runCatching { reload() }.onFailure { nav.toast = "资料读取失败：${it.message}" }
    }

    fun refreshAll() {
        if (Store.profile.value?.uid == uid) scope.launch { runCatching { Store.refreshProfile() } }
        PageMemo.drop("acct:${Plugins.pidOf(uid)}")
        ProfileEdit.rev++
    }

    /** 只提交改了的那一项；成功后再读一遍，显示网易云那边真正存下的值 */
    fun commit(change: Map<String, Any>, local: (ProfileInfo) -> ProfileInfo) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                SourceApi.updateProfile(uid, change)
                info = info?.let(local)
                runCatching { reload() }
                refreshAll()
                nav.toast = "已保存"
                editing = null
            } catch (e: Exception) {
                nav.toast = "保存失败：${e.message}"
            } finally { busy = false }
        }
    }

    val pick = Plat.impl.imagePicker { bytes ->
        scope.launch {
            val img = withContext(Dispatchers.IO) { Plat.impl.decodeImage(bytes, 640) }
            if (img == null) { nav.toast = "读不了这张图片"; return@launch }
            val old = preview
            preview = img; busy = true
            try {
                val b64 = withContext(Dispatchers.IO) { Base64.encode(ProfileEdit.avatarJpeg(bytes)) }
                SourceApi.avatarUpload(uid, b64)
                refreshAll()
                nav.toast = "头像已更换"
            } catch (e: Exception) {
                preview = old
                nav.toast = "换头像失败：${e.message}"
            } finally { busy = false }
        }
    }

    var draft by remember(editing, info == null) { mutableStateOf(info?.let { if (editing == PField.NAME) it.name else it.signature } ?: "") }
    val (y0, m0, d0) = info?.birthday?.takeIf { it != 0L }?.let { ymd(it) } ?: Triple(2000, 1, 1)
    var yy by remember(editing, info == null) { mutableIntStateOf(y0) }
    var mm by remember(editing, info == null) { mutableIntStateOf(m0) }
    var dd by remember(editing, info == null) { mutableIntStateOf(d0) }
    var regions by remember(uid) { mutableStateOf<List<Region>?>(null) }
    var rp by remember(editing, info == null) { mutableIntStateOf(info?.province ?: 0) }
    var rc by remember(editing, info == null) { mutableIntStateOf(info?.city ?: 0) }
    LaunchedEffect(editing) {
        if (editing == PField.REGION && regions == null) {
            runCatching { SourceApi.regions(uid) }.onSuccess { regions = it }.onFailure { nav.toast = "地区列表读取失败：${it.message}"; editing = null }
        }
    }

    fun save() {
        val cur = info ?: return
        when (editing) {
            PField.NAME -> {
                val n = draft.trim()
                if (n.isEmpty()) { nav.toast = "昵称不能为空"; return }
                if (n == cur.name) editing = null else commit(mapOf("name" to n)) { it.copy(name = n) }
            }
            PField.SIGN -> {
                val t = draft.trim()
                if (t == cur.signature.trim()) editing = null else commit(mapOf("signature" to t)) { it.copy(signature = t) }
            }
            PField.BIRTHDAY -> {
                val ms = dayStartMs(yy, mm, dd)
                if (ms > System.currentTimeMillis()) { nav.toast = "生日不能晚于今天"; return }
                if (cur.birthday != 0L && ymd(cur.birthday) == Triple(yy, mm, dd)) editing = null
                else commit(mapOf("birthday" to ms)) { it.copy(birthday = ms) }
            }
            PField.REGION -> {
                if (rp == 0 || rc == 0) return
                if (rp == cur.province && rc == cur.city) editing = null
                else commit(mapOf("province" to rp, "city" to rc)) { it.copy(province = rp, city = rc) }
            }
            else -> editing = null
        }
    }

    /** 正在改的这一项和存着的不一样了没有（性别点了就提交，不算） */
    fun dirty(): Boolean {
        val cur = info ?: return false
        return when (editing) {
            PField.NAME -> draft.trim() != cur.name
            PField.SIGN -> draft.trim() != cur.signature.trim()
            PField.BIRTHDAY -> Triple(yy, mm, dd) != Triple(y0, m0, d0)
            PField.REGION -> rc != 0 && (rp to rc) != shownRegion(cur, regions)
            else -> false
        }
    }
    // 改到一半往回走，先问要不要保存；保存中按返回等它存完
    fun leave() {
        when {
            editing == null -> onClose()
            busy -> return
            dirty() -> askSave(nav, save = { save() }, discard = { editing = null })
            else -> editing = null
        }
    }
    Plat.impl.BackHandler(nav.sheet == null && nav.input == null) { leave() }
    Column(Modifier.fillMaxSize().background(p.page).imePadding()) {
        val ed = editing
        Row(Modifier.fillMaxWidth().height(54.dp).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).press(.92f, true) { leave() }, contentAlignment = Alignment.Center) { NIcon(NIcons.back, 20.dp) }
            Spacer(Modifier.width(4.dp))
            T(tr(ed?.title ?: "编辑资料"), 17, w = 800, modifier = Modifier.weight(1f))
            if (ed != null && ed != PField.GENDER) {
                Box(Modifier.alpha(if (busy) .4f else 1f)) { LinkBtn(if (busy) "保存中…" else "保存", 14) { save() } }
            } else if (busy) T(tr("保存中…"), 13, p.s)
        }
        Rule()
        val cur = info
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (cur == null) {
                T(tr("读取中…"), 14, p.s, modifier = Modifier.align(Alignment.Center))
            } else if (ed == null) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
                    Column(Modifier.widthIn(max = 640.dp)) {
                        val can = { f: String -> canInfo && f in cur.fields }
                        if (canAvatar || cur.avatar != null || preview != null) {
                            InfoRow("头像", if (canAvatar) ({ if (!busy) pick() }) else null) {
                                Box(Modifier.size(48.dp).background(p.p).nb(1.dp, p.k), contentAlignment = Alignment.Center) {
                                    T(tr("猫"), 20, androidx.compose.ui.graphics.Color.White, 900)
                                    val shown = preview
                                    if (shown != null) {
                                        androidx.compose.foundation.Image(remember(shown) { BitmapPainter(shown) }, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
                                    } else if (cur.avatar != null) AsyncImage(img(cur.avatar, 128), null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
                                }
                            }
                        }
                        if (can("name")) InfoRow("昵称", cur.name, { editing = PField.NAME })
                        if (can("gender")) InfoRow("性别", tr(GENDERS[cur.gender.coerceIn(0, 2)]), { editing = PField.GENDER })
                        if (can("birthday")) InfoRow("生日", birthdayText(cur.birthday), { editing = PField.BIRTHDAY })
                        if (can("region")) InfoRow("地区", cur.region.ifEmpty { tr("未设置") }, { editing = PField.REGION })
                        if (can("signature")) InfoRow("简介", cur.signature.lineSequence().firstOrNull()?.ifBlank { null } ?: tr("未设置"), { editing = PField.SIGN })
                        val readOnly = buildList<Pair<String, String>> {
                            if (cur.uid.isNotEmpty()) add("用户 ID" to cur.uid)
                            if (cur.createTime > 0) add("村龄" to memberAgeText(cur.createTime))
                            if (cur.level > 0) add("等级" to "Lv.${cur.level}")
                            if (cur.ipLocation.isNotEmpty()) add("IP 属地" to cur.ipLocation)
                        }
                        if (readOnly.isNotEmpty()) {
                            Spacer(Modifier.height(18.dp))
                            readOnly.forEach { (k, v) ->
                                if (k == "用户 ID") InfoRow(k, v, null, onCopy = { copy(v, tr("用户 ID")) }) else InfoRow(k, v, null)
                            }
                        }
                    }
                }
            } else {
                Column(Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 20.dp)) {
                    Column(Modifier.widthIn(max = 560.dp)) {
                        when (ed) {
                            PField.NAME -> EditField("昵称", draft, singleLine = true) { draft = it }
                            PField.SIGN -> EditField("简介", draft, singleLine = false) { draft = it }
                            PField.GENDER -> GENDERS.forEachIndexed { i, g ->
                                Row(Modifier.fillMaxWidth().height(54.dp).press(.98f, true) {
                                    if (i == cur.gender.coerceIn(0, 2)) editing = null else commit(mapOf("gender" to i)) { it.copy(gender = i) }
                                }.bottomLine(), verticalAlignment = Alignment.CenterVertically) {
                                    T(tr(g), 15, w = 600, modifier = Modifier.weight(1f))
                                    if (i == cur.gender.coerceIn(0, 2)) NIcon(CHECK, 18.dp, p.p)
                                }
                            }
                            PField.BIRTHDAY -> {
                                val (ty, tm, td) = ymd(System.currentTimeMillis())
                                val years = (1900..ty).toList().reversed()
                                val maxM = if (yy == ty) tm else 12
                                val dim = daysInMonth(yy, mm)
                                val maxD = if (yy == ty && mm == tm) minOf(td, dim) else dim
                                if (mm > maxM) mm = maxM
                                if (dd > maxD) dd = maxD
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Column(Modifier.weight(1.2f)) {
                                        T(tr("年份"), 13, p.s, w = 700); Spacer(Modifier.height(8.dp))
                                        Wheel(years.map { "$it" }, years.indexOf(yy).coerceAtLeast(0)) { yy = years[it] }
                                    }
                                    Column(Modifier.weight(1f)) {
                                        T(tr("月份"), 13, p.s, w = 700); Spacer(Modifier.height(8.dp))
                                        Wheel((1..maxM).map { "$it" }, mm - 1, key = maxM) { mm = it + 1 }
                                    }
                                    Column(Modifier.weight(1f)) {
                                        T(tr("日期"), 13, p.s, w = 700); Spacer(Modifier.height(8.dp))
                                        Wheel((1..maxD).map { "$it" }, dd - 1, key = maxD) { dd = it + 1 }
                                    }
                                }
                            }
                            PField.REGION -> {
                                val list = regions
                                if (list == null) T(tr("读取中…"), 14, p.s)
                                else if (list.isEmpty()) T(tr("这个音源没有地区列表"), 14, p.s)
                                else {
                                    val pi = list.indexOfFirst { it.code == rp }
                                    if (pi < 0) { rp = list[0].code; rc = list[0].cities.firstOrNull()?.code ?: 0 }
                                    val prov = list.getOrNull(pi) ?: list[0]
                                    val ci = prov.cities.indexOfFirst { it.code == rc }
                                    if (ci < 0) rc = prov.cities.firstOrNull()?.code ?: 0
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        Wheel(list.map { it.name }, pi.coerceAtLeast(0), Modifier.weight(1f)) { i ->
                                            if (list[i].code != rp) { rp = list[i].code; rc = list[i].cities.firstOrNull()?.code ?: 0 }
                                        }
                                        Wheel(prov.cities.map { it.name }, ci.coerceAtLeast(0), Modifier.weight(1f), key = prov.code) { i ->
                                            rc = prov.cities.getOrNull(i)?.code ?: rc
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.navigationBarsPadding())
    }
}

/** 编辑页的一行：左边名称，右边当前值；能改的带箭头 */
@Composable
private fun InfoRow(label: String, value: String, onClick: (() -> Unit)?, onCopy: (() -> Unit)? = null) =
    InfoRow(label, onClick, onCopy) { T(value, 14, c.s, lines = 1, align = TextAlign.End) }

@Composable
private fun InfoRow(label: String, onClick: (() -> Unit)?, onCopy: (() -> Unit)? = null, value: @Composable () -> Unit) {
    val p = c
    val tap = onClick ?: onCopy
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).then(if (tap != null) Modifier.press(.98f, true, onClick = tap) else Modifier)
            .bottomLine().padding(horizontal = 18.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        T(tr(label), 15, w = 600)
        Spacer(Modifier.width(16.dp))
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) { value() }
        if (onClick != null) { Spacer(Modifier.width(8.dp)); NIcon(NIcons.chevronRight, 16.dp, p.s) }
    }
}

/** 滚轮选择：五行高，中间那行是选中的；停下来才回调 */
@Composable
internal fun Wheel(items: List<String>, selected: Int, modifier: Modifier = Modifier, key: Any? = null, onSelect: (Int) -> Unit) {
    val p = c
    val itemH = 40.dp
    val st = rememberLazyListState(selected.coerceIn(0, (items.size - 1).coerceAtLeast(0)))
    val scope = rememberCoroutineScope()
    LaunchedEffect(key) { st.scrollToItem(selected.coerceIn(0, (items.size - 1).coerceAtLeast(0))) }
    val center by remember {
        derivedStateOf {
            val li = st.layoutInfo
            val mid = (li.viewportStartOffset + li.viewportEndOffset) / 2
            li.visibleItemsInfo.minByOrNull { kotlin.math.abs(it.offset + it.size / 2 - mid) }?.index ?: st.firstVisibleItemIndex
        }
    }
    val cb by rememberUpdatedState(onSelect)
    val n by rememberUpdatedState(items.size)
    LaunchedEffect(st) {
        snapshotFlow { st.isScrollInProgress to center }.collect { (moving, i) -> if (!moving && n > 0) cb(i.coerceIn(0, n - 1)) }
    }
    Box(modifier.height(itemH * 5).nbf(1.dp, p.k)) {
        Box(Modifier.align(Alignment.Center).fillMaxWidth().height(itemH).background(p.p.copy(alpha = .12f)))
        LazyColumn(
            Modifier.fillMaxSize(), state = st,
            flingBehavior = rememberSnapFlingBehavior(st, SnapPosition.Center),
            contentPadding = PaddingValues(vertical = itemH * 2),
        ) {
            itemsIndexed(items) { i, s ->
                val on = i == center
                Box(Modifier.fillMaxWidth().height(itemH).press { scope.launch { st.animateScrollToItem(i) } }, contentAlignment = Alignment.Center) {
                    T(s, if (on) 16 else 14, if (on) p.k else p.s, w = if (on) 800 else 500)
                }
            }
        }
    }
}
