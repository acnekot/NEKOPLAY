package cc.catsuki.nekoplay

import androidx.compose.ui.geometry.Rect
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 收起播放页同时跳去别的页面时，封面不能飞回正在退场的页面（私人 FM 点歌手留下封面残影） */
class HeroLeavingTest {
    private val key = "now:leave-1"
    private val playerRect = Rect(0f, 120f, 412f, 532f)
    private val fmRect = Rect(20f, 170f, 220f, 370f)
    private val miniRect = Rect(14f, 790f, 54f, 830f)

    private fun anchor(token: Int, target: Boolean, tag: String, prio: Int, rect: Rect, leaving: () -> Boolean = { false }) =
        HeroAnchorEntry(token, key, null, "t", true, target, tag, prio, leaving = leaving) { rect }

    @BeforeTest fun setUp() {
        TestEnv.init()
        AnimStyle.applyPlugin(null)
        SharedHero.resetForTest()
    }

    @AfterTest fun tearDown() = SharedHero.resetForTest()

    @Test fun leavingPageIsNotAFlyBackTarget() {
        var fmLeaving = false
        SharedHero.register(anchor(9001, true, "", 0, playerRect))
        SharedHero.register(anchor(9002, false, "fm", 1, fmRect) { fmLeaving })
        assertTrue(SharedHero.canFlyBack(key), "私人 FM 页还在时可以飞回 FM 卡片")

        // 点歌手：播放页收起，私人 FM 页开始退场，新页面的迷你条还没排好
        fmLeaving = true
        assertFalse(SharedHero.canFlyBack(key), "退场中的私人 FM 卡片不能当回飞终点")
        assertFalse(SharedHero.flyBack(key))
        assertNull(SharedHero.flight, "没有终点时不起飞，交给播放页自己退场")

        // 下一帧迷你条排好位置，封面改飞到迷你条
        SharedHero.register(anchor(9003, false, "mini", 2, miniRect))
        assertTrue(SharedHero.flyBack(key))
        val f = assertNotNull(SharedHero.flight)
        assertEquals(9003, f.destToken)
        assertEquals(miniRect, f.lastTo)
    }

    @Test fun flightFadesWhenDestinationStartsLeaving() {
        var fmLeaving = false
        SharedHero.register(anchor(9011, true, "", 0, playerRect))
        SharedHero.register(anchor(9012, false, "fm", 1, fmRect) { fmLeaving })
        assertTrue(SharedHero.flyBack(key))
        val f = assertNotNull(SharedHero.flight)
        f.drawnProgress = 0.4f
        assertEquals(fmRect, SharedHero.liveDestRect(f))
        assertTrue(f.lostAt < 0f)

        // 飞行途中终点页面退场：停在原处并从这一刻开始淡出
        fmLeaving = true
        f.drawnProgress = 0.5f
        assertEquals(fmRect, SharedHero.liveDestRect(f))
        assertEquals(0.5f, f.lostAt)
    }
}
