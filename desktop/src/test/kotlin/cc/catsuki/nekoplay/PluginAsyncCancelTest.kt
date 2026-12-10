package cc.catsuki.nekoplay

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.json.JSONObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** async.cancel：异步接口带 signal / timeoutMs，取消或超时后 Promise 马上拒绝，本体那边的工作也停掉 */
class PluginAsyncCancelTest {
    private val script = """
        // @id _async_cancel_test
        // @name _async_cancel_test
        // @type feature
        // @version 1.0.0
        // @api 4
        // @permissions network, lan
        const out = (e) => JSON.stringify({ m: e.message, c: e.code || null, n: e.name });
        const run = async (f) => { const t0 = Date.now(); try { await f(); return 'no'; } catch (e) { const o = JSON.parse(out(e)); o.ms = Date.now() - t0; return JSON.stringify(o); } };
        nk.registerFeature({
          abortLater(u) { const c = new AbortController(); setTimeout(() => c.abort(), 50); return run(() => nk.http({ url: u, signal: c.signal })); },
          abortBefore(u) { return run(() => nk.http({ url: u, signal: AbortSignal.abort() })); },
          ownReason(u) { const c = new AbortController(); setTimeout(() => c.abort(new Error('mine')), 50); return run(() => nk.http({ url: u, signal: c.signal })); },
          hostTimeout(u) { return run(() => nk.http({ url: u, timeoutMs: 150 })); },
          signalTimeout(u) { return run(() => nk.http({ url: u, signal: AbortSignal.timeout(80) })); },
          badTimeout(u) { return run(() => nk.http({ url: u, timeoutMs: -1 })); },
          async fast(u) { const c = new AbortController(); const r = await nk.http({ url: u, signal: c.signal, timeoutMs: 5000 }); c.abort(); return r.status; },
          listeners() { const c = new AbortController(); let n = 0; c.signal.addEventListener('abort', () => n++); c.signal.onabort = () => n++;
            c.abort(); c.abort(); return JSON.stringify({ n, aborted: c.signal.aborted, code: c.signal.reason.code }); },
        });
    """.trimIndent()

    private fun parse(v: Any?) = JSONObject(v as String)

    @Test fun abortAndTimeout() = runBlocking<Unit> {
        TestEnv.init()
        val server = MockWebServer().apply {
            dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) =
                    if (request.path == "/fast") MockResponse().setBody("ok")
                    else MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE)
            }
            start()
        }
        val slow = server.url("/slow").toString()
        val s = Plugins.importAll(script)
        try {
            parse(s.call("abortLater", slow)).let {
                assertEquals(ErrCode.ABORTED, it.optString("c")); assertEquals("AbortError", it.optString("n"))
                assertTrue(it.getInt("ms") < 3000, "abort 后要马上拒绝：$it")
            }
            assertEquals(0, s.pendingAsync, "取消后本体那边的请求也要停掉")
            assertEquals(ErrCode.ABORTED, parse(s.call("abortBefore", slow)).optString("c"))
            parse(s.call("ownReason", slow)).let { assertEquals("mine", it.optString("m")); assertEquals(JSONObject.NULL, it.opt("c")) }
            parse(s.call("hostTimeout", slow)).let {
                assertEquals(ErrCode.TIMEOUT, it.optString("c")); assertTrue(it.getInt("ms") < 3000, "超时要按时拒绝：$it")
            }
            parse(s.call("signalTimeout", slow)).let { assertEquals(ErrCode.TIMEOUT, it.optString("c")); assertEquals("TimeoutError", it.optString("n")) }
            assertEquals(ErrCode.INVALID, parse(s.call("badTimeout", slow)).optString("c"))
            assertEquals(0, s.pendingAsync)
            assertEquals(200, (s.call("fast", server.url("/fast").toString()) as Number).toInt())
            parse(s.call("listeners")).let {
                assertEquals(2, it.getInt("n")); assertEquals(true, it.getBoolean("aborted")); assertEquals(ErrCode.ABORTED, it.optString("code"))
            }
        } finally { Plugins.delete(s.id); server.shutdown() }
    }

    @Test fun featureListed() = assertTrue("async.cancel" in PluginFeatures.BASE)
}
