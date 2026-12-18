package cc.catsuki.nekoplay

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopLayoutTest {
    @Test fun resizeWontBounceBetweenLayouts() {
        assertTrue(Screen.useWide(900f, false, false))
        assertTrue(Screen.useWide(868f, true, false))
        assertFalse(Screen.useWide(867f, true, false))
        assertFalse(Screen.useWide(899f, false, false))
        assertFalse(Screen.useWide(1600f, true, true))
        assertTrue(Screen.useWide(1600f, false, false))
    }

    @Test fun phoneOverrideSurvivesReload() {
        TestEnv.init()
        val old = UiPref.desktopPhoneLayout
        try {
            UiPref.desktopPhoneLayout = true
            UiPref.save()
            UiPref.desktopPhoneLayout = false
            UiPref.load()
            assertTrue(UiPref.desktopPhoneLayout)
        } finally {
            UiPref.desktopPhoneLayout = old
            UiPref.save()
        }
    }
}
