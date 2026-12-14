package cc.catsuki.nekoplay

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 进程被回收后界面带着保存的状态重建，也要刷新账号、歌单和日推（否则看起来像没登录） */
class RestoreRefreshTest {
    @Test fun restoredInFreshProcessStillRefreshes() {
        val before = Store.refreshedThisProcess
        try {
            Store.refreshedThisProcess = false
            assertTrue(Store.needsRefreshOnCreate(restored = true))
            assertTrue(Store.needsRefreshOnCreate(restored = false))
            Store.refreshedThisProcess = true
            // 同一进程里只是界面重建（换语言、分屏这类）：数据还在内存里，不重复联网
            assertFalse(Store.needsRefreshOnCreate(restored = true))
            // 新开界面照旧刷新
            assertTrue(Store.needsRefreshOnCreate(restored = false))
        } finally { Store.refreshedThisProcess = before }
    }
}
