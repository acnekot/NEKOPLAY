package cc.catsuki.nekoplay

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** JS 包装里 A('操作名') 用到的和 [PluginOps] 登记的要一一对应，权限名都要存在 */
class PluginOpsTest {
    @Test fun jsWrappersMatchTable() {
        val used = Regex("""A\('([A-Za-z]+)'""").findAll(PluginBase.prelude).map { it.groupValues[1] }.toSortedSet()
        assertEquals(PluginOps.ALL.keys.toSortedSet(), used, "JS 里用到的操作和操作表对不上")
    }

    @Test fun permsExist() {
        val known = PluginPerms.ALL.map { it.id }.toSet()
        PluginOps.ALL.forEach { (name, op) -> assertTrue(op.perms.all { it in known }, "$name 用了不存在的权限 ${op.perms}") }
    }
}
