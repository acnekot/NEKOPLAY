package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * 编辑自己的资料：头像、昵称、签名、性别。走登录音源插件的 profileInfo / updateProfile / avatarUpload，
 * 插件没实现的那一项就不显示；三项都没有时不给入口（见 [ProfileEdit.canEdit]）。
 * 入口在「我的主页」名字右边和「我的歌单」标题右边。
 */
object ProfileEdit {
    /** 保存过一次就加一：主页、歌单页据此重新拉资料 */
    var rev by mutableIntStateOf(0)

    /** 当前登录的这个账号能不能改资料 */
    fun canEdit(uid: String): Boolean {
        if (uid.isEmpty()) return false
        val me = initial ?: Store.profile.value?.takeIf { it.uid == uid }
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

/** 主页 / 歌单页上的「编辑资料」按钮 */
@Composable
internal fun ProfileEditBtn(onClick: () -> Unit) = OutlineBtn("编辑资料", Btn.M, onClick = onClick)

@OptIn(ExperimentalEncodingApi::class)
@Composable
internal fun ProfileEditView(uid: String, initial: Profile? = null, onClose: () -> Unit) {
    val nav = LocalNav.current
    val p = c
    val src = Plugins.ofOrNull(uid)
    val canInfo = src?.has("updateProfile") == true
    val canAvatar = src?.has("avatarUpload") == true
    val me = Store.profile.value

    var origName by remember(uid) { mutableStateOf(me?.name ?: "") }
    var origSign by remember(uid) { mutableStateOf("") }
    var origGender by remember(uid) { mutableIntStateOf(0) }
    var avatar by remember(uid) { mutableStateOf(me?.avatar?.ifEmpty { null }) }
    var name by remember(uid) { mutableStateOf(origName) }
    var sign by remember(uid) { mutableStateOf("") }
    var gender by remember(uid) { mutableIntStateOf(0) }
    var loaded by remember(uid) { mutableStateOf(src?.has("profileInfo") != true) }
    var newAvatar by remember(uid) { mutableStateOf<ByteArray?>(null) }
    var preview by remember(uid) { mutableStateOf<ImageBitmap?>(null) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    // 签名、性别列表接口不带，单独问插件；问到前不让保存，免得把签名清空
    LaunchedEffect(uid) {
        if (src?.has("profileInfo") != true) return@LaunchedEffect
        runCatching { SourceApi.profileInfo(uid) }
            .onSuccess { info ->
                if (info != null) {
                    if (name == origName) name = info.name
                    if (sign == origSign) sign = info.signature
                    if (gender == origGender) gender = info.gender.coerceIn(0, 2)
                    origName = info.name; origSign = info.signature; origGender = info.gender.coerceIn(0, 2)
                    info.avatar?.let { avatar = it }
                }
                loaded = true
            }
            .onFailure { nav.toast = "资料读取失败：${it.message}" }
    }

    val pick = Plat.impl.imagePicker { bytes ->
        scope.launch {
            val img = withContext(Dispatchers.IO) { Plat.impl.decodeImage(bytes, 640) }
            if (img == null) { nav.toast = "读不了这张图片"; return@launch }
            newAvatar = bytes; preview = img
        }
    }

    val infoDirty = name.trim() != origName || sign.trim() != origSign.trim() || gender != origGender
    fun save() {
        val n = name.trim()
        if (canInfo && n.isEmpty()) { nav.toast = "昵称不能为空"; return }
        if (!loaded) { nav.toast = "资料还在读取"; return }
        if (!infoDirty && newAvatar == null) { onClose(); return }
        saving = true
        scope.launch {
            try {
                if (canInfo && infoDirty) SourceApi.updateProfile(uid, n, sign.trim(), gender)
                newAvatar?.let { bytes ->
                    val b64 = withContext(Dispatchers.IO) { Base64.encode(ProfileEdit.avatarJpeg(bytes)) }
                    SourceApi.avatarUpload(uid, b64)
                }
                if (Store.profile.value?.uid == uid) Store.refreshProfile()
                PageMemo.drop("acct:${Plugins.pidOf(uid)}")
                ProfileEdit.rev++
                nav.toast = "已保存"
                onClose()
            } catch (e: Exception) {
                nav.toast = "保存失败：${e.message}"
            } finally { saving = false }
        }
    }

    Plat.impl.BackHandler(nav.sheet == null && nav.input == null) { onClose() }
    Column(Modifier.fillMaxSize().background(p.page).imePadding()) {
        Row(Modifier.fillMaxWidth().height(54.dp).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).press(.92f, true, onClick = onClose), contentAlignment = Alignment.Center) { NIcon(NIcons.back, 20.dp) }
            Spacer(Modifier.width(4.dp))
            T(tr("编辑资料"), 17, w = 800, modifier = Modifier.weight(1f))
            Box(Modifier.alpha(if (saving || !loaded) .4f else 1f)) { LinkBtn(if (saving) "保存中…" else "保存", 14) { if (!saving) save() } }
        }
        Rule()
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 20.dp)) {
            Column(Modifier.widthIn(max = 560.dp)) {
                Row(verticalAlignment = Alignment.Bottom) {
                    val shown = preview
                    Box(Modifier.size(88.dp).background(p.p).nb(2.dp, p.k).press(.96f, canAvatar) { if (canAvatar) pick() }, contentAlignment = Alignment.Center) {
                        T(tr("猫"), 36, androidx.compose.ui.graphics.Color.White, 900)
                        if (shown != null) androidx.compose.foundation.Image(remember(shown) { BitmapPainter(shown) }, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
                        else if (avatar != null) AsyncImage(img(avatar, 256), null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
                    }
                    if (canAvatar) {
                        Spacer(Modifier.width(14.dp))
                        OutlineBtn("更换头像", Btn.M) { pick() }
                    }
                }
                Spacer(Modifier.height(22.dp))
                if (canInfo) {
                    EditField("昵称", name, singleLine = true) { name = it }
                    Spacer(Modifier.height(16.dp))
                    EditField("签名", sign, singleLine = false) { sign = it }
                    Spacer(Modifier.height(16.dp))
                    T(tr("性别"), 13, p.s, w = 700)
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GENDERS.forEachIndexed { i, g -> ChipBtn(g, i == gender) { gender = i } }
                    }
                }
            }
        }
        Spacer(Modifier.navigationBarsPadding())
    }
}
