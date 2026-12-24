package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage

/**
 * 曲库顶上的个人中心：头像、昵称、等级 / 关注 / 粉丝、签名，点整块进「我的主页」，右边「编辑资料」。
 * 没登录时显示本地用户和登录按钮；没有能登录的音源时不显示。
 */
@Composable internal fun LibraryProfileCard(main: JsSource?, prof: Profile?, onEdit: () -> Unit) {
    val nav = LocalNav.current
    val p = c
    if (prof == null) {
        if (main == null || !main.canLogin) return
        Row(Modifier.fillMaxWidth().bottomLine().padding(vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            ProfileFace(null)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                T(tr("本地用户"), 18, w = 800, lines = 1)
                T(tr("未登录"), 12, p.s, mono = true, ls = .04f)
            }
            OutlineBtn("${tr("登录")} ${main.name}", Btn.M) { nav.push(Page.PluginLogin(main.id)) }
        }
        return
    }
    val src = remember(prof.uid, Plugins.rev) { Plugins.ofOrNull(prof.uid) }
    val canUser = src != null && (src.caps.isEmpty() || src.has("user"))
    // 和「我的主页」共用缓存：进出主页、改完资料都不用重新等
    val u by rememberPageData<User>("user:${prof.uid}:$canUser", refresh = ProfileEdit.rev) {
        if (canUser) userPageFetch(prof.uid) else User(prof.uid, prof.name, prof.avatar.ifEmpty { null }, null, "", 0, 0, 0, 0)
    }
    val canEdit = ProfileEdit.canEdit(prof.uid)
    Row(
        Modifier.fillMaxWidth().press { nav.push(Page.User(prof.uid, prof.name)) }.bottomLine().padding(vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ProfileFace(prof.avatar.ifEmpty { null } ?: u?.avatar)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            T(prof.name, 18, w = 800, lines = 1)
            val uu = u
            val meta = if (canUser && uu != null) {
                listOfNotNull(if (uu.level > 0) "LV.${uu.level}" else null, "${tr("关注")} ${uu.follows}", "${tr("粉丝")} ${uu.fans}").joinToString(" · ")
            } else Plugins.sourceName(prof.uid) ?: tr("已登录")
            T(meta, 12, p.s, mono = true, ls = .04f, lines = 1)
            if (!uu?.signature.isNullOrBlank()) T(uu!!.signature, 13, p.s, lines = 1, modifier = Modifier.padding(top = 2.dp))
        }
        Spacer(Modifier.width(10.dp))
        if (canEdit) ProfileEditBtn(onEdit) else NIcon(NIcons.chevronRight, 16.dp, p.s)
    }
}

@Composable private fun ProfileFace(url: String?) {
    val p = c
    Box(Modifier.size(64.dp).background(p.p).nb(1.dp, p.k), contentAlignment = Alignment.Center) {
        T(tr("猫"), 26, Color.White, 900)
        if (url != null) AsyncImage(img(url, 192), null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
    }
}
