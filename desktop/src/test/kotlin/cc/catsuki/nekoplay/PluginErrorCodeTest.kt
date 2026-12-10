package cc.catsuki.nekoplay

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import kotlin.test.Test
import kotlin.test.assertEquals

/** 宿主报的错在插件里是 e.message（原文）+ e.code（错误码），同步和异步接口都一样 */
class PluginErrorCodeTest {
    private val script = """
        // @id _err_code_test
        // @name _err_code_test
        // @type feature
        // @version 1.0.0
        // @api 4
        // @permissions storage
        const out = (e) => JSON.stringify({ m: e.message, c: e.code || null, n: e.name });
        nk.registerFeature({
          syncPerm() { try { nk.player.setMode('loop_all'); return 'no'; } catch (e) { return out(e); } },
          async asyncPerm() { try { await nk.player.execute({ op: 'play' }); return 'no'; } catch (e) { return out(e); } },
          async asyncInvalid() { try { await nk.secureStorage.set('../bad', 'v'); return 'no'; } catch (e) { return out(e); } },
          async unknownOp() { try { await nk.bus.send('', '', {}); return 'no'; } catch (e) { return out(e); } },
          own() { try { throw new Error('plugin own'); } catch (e) { return out(e); } },
        });
    """.trimIndent()

    private fun parse(v: Any?) = JSONObject(v as String)

    @Test fun codesReachPlugin() = runBlocking<Unit> {
        TestEnv.init()
        val s = Plugins.importAll(script)
        parse(s.call("syncPerm")).let {
            assertEquals(ErrCode.PERMISSION, it.optString("c")); assertEquals("Error", it.optString("n"))
            assertEquals("插件「_err_code_test」没有 player.control 权限（未声明或已被收回）", it.optString("m"))
        }
        assertEquals(ErrCode.PERMISSION, parse(s.call("asyncPerm")).optString("c"))
        parse(s.call("asyncInvalid")).let {
            assertEquals(ErrCode.INVALID, it.optString("c"))
            assertEquals(false, it.optString("m").startsWith("\u0001"))
        }
        assertEquals(ErrCode.INVALID, parse(s.call("unknownOp")).optString("c"))
        assertEquals(JSONObject.NULL, parse(s.call("own")).opt("c"))
    }

    @Test fun classification() {
        assertEquals(ErrCode.NETWORK, JsErr.code(java.io.IOException("x")))
        assertEquals(ErrCode.INTERNAL, JsErr.code(IllegalStateException("x")))
        assertEquals(ErrCode.FAILED, JsErr.code(SourceError("x")))
        assertEquals("\u0001limit_exceeded\u0001太多", JsErr.mark(SourceError("太多", ErrCode.LIMIT)))
    }

    /** 文档里的错误码表要和 [ErrCode.ALL] 一致 */
    @Test fun docsListAllCodes() {
        val doc = java.io.File("../docs/plugin-api.md").readText()
        val listed = Regex("""^\| `([a-z_]+)` \|""", RegexOption.MULTILINE).findAll(doc.substringAfter("### 错误码").substringBefore("\n### ")).map { it.groupValues[1] }.toList()
        assertEquals(ErrCode.ALL, listed)
    }
}
