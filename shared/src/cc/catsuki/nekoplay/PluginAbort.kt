package cc.catsuki.nekoplay

/**
 * 异步调用的取消和超时（async.cancel）。
 *
 * 本体的异步接口（nk.http、nk.player.execute、nk.secureStorage.* 等）最后一个对象参数都可以带：
 * - signal：AbortSignal，abort() 后 Promise 马上以 e.code = 'aborted' 拒绝，本体那边的工作（网络连接等）一起停掉；
 * - timeoutMs：毫秒，到时没完成就以 e.code = 'timeout' 拒绝，本体那边同样停掉。
 * QuickJS 没有 AbortController，这里补一个够用的（abort / timeout / any / 事件监听）。
 */
internal object PluginAbort {
    /** 单次调用 timeoutMs 的上限：10 分钟 */
    const val MAX_TIMEOUT_MS = 600_000L

    /** 放在 prelude 里 __later 之前 */
    const val JS = """
            if (typeof globalThis.AbortController === 'undefined') {
              const mk = (name, code, msg) => { const e = new Error(msg); e.name = name; e.code = code; return e; };
              const fire = new WeakMap();
              class AbortSignal {
                #l = [];
                constructor() { this.aborted = false; this.reason = undefined; this.onabort = null;
                  fire.set(this, (r) => { if (this.aborted) return; this.aborted = true;
                    this.reason = r === undefined ? mk('AbortError', 'aborted', '操作已取消') : r;
                    const ev = { type: 'abort', target: this };
                    for (const f of this.#l.splice(0)) { try { f.call(this, ev); } catch (e) {} }
                    if (typeof this.onabort === 'function') { try { this.onabort(ev); } catch (e) {} } }); }
                addEventListener(t, f) { if (t === 'abort' && typeof f === 'function' && !this.#l.includes(f)) this.#l.push(f); }
                removeEventListener(t, f) { const i = this.#l.indexOf(f); if (i >= 0) this.#l.splice(i, 1); }
                throwIfAborted() { if (this.aborted) throw this.reason; }
                static abort(r) { const s = new AbortSignal(); fire.get(s)(r); return s; }
                static timeout(ms) { const s = new AbortSignal(); setTimeout(() => fire.get(s)(mk('TimeoutError', 'timeout', '操作超时')), Number(ms) || 0); return s; }
                static any(list) { const s = new AbortSignal(); for (const x of list || []) { if (x.aborted) { fire.get(s)(x.reason); break; }
                  x.addEventListener('abort', () => fire.get(s)(x.reason)); } return s; }
              }
              class AbortController { constructor() { this.signal = new AbortSignal(); } abort(r) { fire.get(this.signal)(r); } }
              globalThis.AbortSignal = AbortSignal; globalThis.AbortController = AbortController;
            }
            // 从最后一个对象参数里拿走 signal / timeoutMs，剩下的照旧交给本体：[参数, 控制]
            globalThis.__ctl = (o) => {
              if (!o || typeof o !== 'object' || Array.isArray(o) || !('signal' in o || 'timeoutMs' in o)) return [o, null];
              const { signal, timeoutMs, ...rest } = o; return [rest, { signal, timeoutMs }];
            };
            const __p = {}; let __seq = 0;
            // start(id) 让本体开始干活，结果经 __resolve(id) 回来；ctl 可以中途取消或限时
            globalThis.__later = (start, ctl) => new Promise((res, rej) => {
              const id = ++__seq; const sig = ctl && ctl.signal;
              if (sig && sig.aborted) { rej(sig.reason); return; }
              const ab = () => { if (!__p[id]) return; delete __p[id]; __host.cancel(id); rej(sig.reason); };
              const off = () => { if (sig) sig.removeEventListener('abort', ab); };
              __p[id] = { res: (v) => { off(); res(v); }, rej: (e) => { off(); rej(e); } };
              if (sig) sig.addEventListener('abort', ab);
              if (ctl && ctl.timeoutMs != null) __host.limit(id, Number(ctl.timeoutMs));
              try { start(id); } catch (e) { delete __p[id]; off(); __host.cancel(id); rej(e); }
            });
            globalThis.__resolve = (id) => { const p = __p[id]; delete __p[id]; const r = JSON.parse(__host.take(id) || '[false,"无结果"]');
              if (p) r[0] ? p.res(r[1]) : p.rej(__fixErr(new Error(r[1]))); };
    """
}
