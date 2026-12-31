package cc.catsuki.nekoplay

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

/** 尝鲜版主题装扮中心状态（7 项装扮槽位独立可混搭，默认全关） */
object ThemeDress {
    const val LAB = "themeDress"
    var disc by mutableStateOf("classic")
    var playerBg by mutableStateOf("default")
    var avatarFrame by mutableStateOf(false)
    var splash by mutableStateOf(false)
    var likeFx by mutableStateOf(false)
    private var loaded = false

    fun load() {
        if (loaded) return
        loaded = true
        val kv = Plat.prefs("ui")
        disc = kv.getString("tdDisc", "classic") ?: "classic"
        playerBg = kv.getString("tdPlayerBg", "default") ?: "default"
        avatarFrame = kv.getBoolean("tdAvatarFrame", false)
        splash = kv.getBoolean("tdSplash", false)
        likeFx = kv.getBoolean("tdLikeFx", false)
    }

    private fun save() {
        Plat.prefs("ui").edit()
            .putString("tdDisc", disc)
            .putString("tdPlayerBg", playerBg)
            .putBoolean("tdAvatarFrame", avatarFrame)
            .putBoolean("tdSplash", splash)
            .putBoolean("tdLikeFx", likeFx)
            .apply()
    }

    fun selectDisc(id: String) {
        load()
        disc = id
        Labs.set("discSnow", id == "snow")
        Labs.set("discGlitter", id == "glitter")
        Labs.set("discMarble", id == "marble")
        Labs.set("discClear", id == "clear")
        save()
    }

    fun selectBg(id: String) { load(); playerBg = id; save() }
    fun toggleAvatarFrame() { load(); avatarFrame = !avatarFrame; save() }
    fun toggleSplash() { load(); splash = !splash; save() }
    fun toggleLikeFx() { load(); likeFx = !likeFx; save() }

    fun applyAll() {
        load()
        Labs.set(LAB, true)
        selectDisc("snow")
        playerBg = "rain"
        avatarFrame = true
        splash = true
        likeFx = true
        save()
    }

    fun resetAll() {
        load()
        selectDisc("classic")
        playerBg = "default"
        avatarFrame = false
        splash = false
        likeFx = false
        save()
    }

    fun activeDisc(): String {
        load()
        if (!Labs.on(LAB)) return "classic"
        return when {
            Labs.on("discSnow") -> "snow"
            Labs.on("discGlitter") -> "glitter"
            Labs.on("discMarble") -> "marble"
            Labs.on("discClear") -> "clear"
            else -> disc
        }
    }

    fun avatarFrameOn(): Boolean {
        load()
        return Labs.on(LAB) && avatarFrame
    }
}

private data class DiscOpt(val id: String, val name: String, val body: Color, val groove: Color, val rim: Color)

private val DISC_OPTS = listOf(
    DiscOpt("classic", "黑胶", Color(0xFF141414), Color(0x33FFFFFF), Color(0x44FFFFFF)),
    DiscOpt("snow", "冰晶", Color(0xFF0F2636), Color(0xFF7DD3FC), Color(0xFF38BDF8)),
    DiscOpt("glitter", "闪粉", Color(0xFF171636), Color(0xFFC4B5FD), Color(0xFFA78BFA)),
    DiscOpt("marble", "大理石", Color(0xFF334155), Color(0xFFE2E8F0), Color(0xFFCBD5E1)),
    DiscOpt("clear", "透明", Color(0x66CBD5E1), Color(0xAAFFFFFF), Color(0xFFFFFFFF)),
)

private val BG_OPTS = listOf(
    "default" to listOf(Color(0xFF141417), Color(0xFF09090B)) to "默认",
    "rain" to listOf(Color(0xFF1B2838), Color(0xFF2C4356)) to "初情雨音",
    "crimson" to listOf(Color(0xFF3B0A14), Color(0xFF7F1D1D)) to "暗红氛围",
    "aurora" to listOf(Color(0xFF0F2942), Color(0xFF0E7490)) to "极光青蓝",
)

@Composable internal fun ThemeDressScreen() {
    remember { ThemeDress.load() }
    val p = c
    val nav = LocalNav.current
    val curDisc = ThemeDress.activeDisc()
    val discOpt = DISC_OPTS.firstOrNull { it.id == curDisc } ?: DISC_OPTS.first()
    val bgColors = BG_OPTS.firstOrNull { it.first.first == ThemeDress.playerBg }?.first?.second ?: BG_OPTS[1].first.second

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(18.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // 顶部套装 Hero 卡片
        item {
            Column(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(Brush.linearGradient(listOf(Color(0xFF1B2838), Color(0xFF2C4356), Color(0xFF18222E))))
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    T("主题装扮 · 尝鲜", 11, Color(0xFF7DD3FC), 700, mono = true)
                    Box(Modifier.clip(CircleShape).background(Color(0x3338BDF8)).padding(horizontal = 8.dp, vertical = 2.dp)) {
                        T("7 项槽位可混搭", 10, Color(0xFFE0F2FE), 600)
                    }
                }
                T("初情雨音", 24, Color.White, 900)
                T("可一键整套应用，也可以单独开关唱片、头像挂件、播放器背景等装扮。", 12, Color(0xCCFFFFFF), 400, lines = 2)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(
                        Modifier.clip(RoundedCornerShape(999.dp))
                            .background(Color(0xFF38BDF8))
                            .clickable { ThemeDress.applyAll(); nav.toast = "已整套应用「初情雨音」" }
                            .padding(horizontal = 16.dp, vertical = 9.dp),
                    ) { T("一键整套应用", 13, Color(0xFF082F49), 800) }
                    Box(
                        Modifier.clip(RoundedCornerShape(999.dp))
                            .border(1.dp, Color(0x55FFFFFF), RoundedCornerShape(999.dp))
                            .clickable { ThemeDress.resetAll(); nav.toast = "已恢复默认装扮" }
                            .padding(horizontal = 14.dp, vertical = 9.dp),
                    ) { T("恢复默认", 13, Color.White, 600) }
                }
            }
        }

        // 实时唱片 + 背景预览卡
        item {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(p.sheet).border(1.dp, p.l1, RoundedCornerShape(16.dp)).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                T("实时播放器预览", 14, p.k, 800)
                Box(
                    Modifier.fillMaxWidth().height(150.dp).clip(RoundedCornerShape(14.dp))
                        .background(Brush.verticalGradient(bgColors)),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier.size(104.dp).drawBehind {
                            val r = size.minDimension / 2f
                            if (curDisc == "snow") drawCircle(Color(0x5538BDF8), r + 6.dp.toPx())
                            drawCircle(discOpt.body, r)
                            val st = Stroke(1.dp.toPx())
                            var k = 0.45f
                            while (k < 0.96f) { drawCircle(discOpt.groove, r * k, alpha = 0.35f, style = st); k += 0.1f }
                            drawCircle(discOpt.rim, r - st.width, style = st)
                        },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(Modifier.size(38.dp).clip(CircleShape).background(Color(0xFF0EA5E9)).border(2.dp, Color(0xAAFFFFFF), CircleShape), contentAlignment = Alignment.Center) {
                            T("NP", 11, Color.White, 900)
                        }
                    }
                }
                T("唱片样式", 13, p.k, 700)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DISC_OPTS.forEach { d ->
                        val on = curDisc == d.id
                        Column(
                            Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                                .background(if (on) p.hl else Color.Transparent)
                                .border(1.dp, if (on) p.p else p.l1, RoundedCornerShape(12.dp))
                                .clickable { ThemeDress.selectDisc(d.id) }
                                .padding(vertical = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Box(Modifier.size(26.dp).clip(CircleShape).background(d.body).border(1.5.dp, d.rim, CircleShape))
                            T(d.name, 11, if (on) p.p else p.s, if (on) 700 else 500)
                        }
                    }
                }
                T("播放器背景", 13, p.k, 700)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BG_OPTS.forEach { (pair, label) ->
                        val (id, cols) = pair
                        val on = ThemeDress.playerBg == id
                        Column(
                            Modifier.weight(1f).clip(RoundedCornerShape(10.dp))
                                .border(1.dp, if (on) p.p else p.l1, RoundedCornerShape(10.dp))
                                .clickable { ThemeDress.selectBg(id) }
                                .padding(6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Box(Modifier.fillMaxWidth().height(26.dp).clip(RoundedCornerShape(6.dp)).background(Brush.horizontalGradient(cols)))
                            T(label, 11, if (on) p.p else p.s, if (on) 700 else 500, lines = 1)
                        }
                    }
                }
            }
        }

        // 其余槽位开关
        item {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(p.sheet).border(1.dp, p.l1, RoundedCornerShape(16.dp)).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                T("其他装扮槽位（混搭开关）", 14, p.k, 800)
                SwitchRow("头像挂件（青蓝光环）", "套在应用内头像外圈", ThemeDress.avatarFrame) { ThemeDress.toggleAvatarFrame() }
                SwitchRow("启动画面（初情雨音）", "冷启动时显示主题启动页", ThemeDress.splash) { ThemeDress.toggleSplash() }
                SwitchRow("红心与点赞动效", "收藏 / 点赞时播放粒子反馈", ThemeDress.likeFx) { ThemeDress.toggleLikeFx() }
            }
        }
    }
}
