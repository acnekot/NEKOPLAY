/* Keep this file ES5-compatible for the WebView shipped on Lollipop. */
(function (root) {
    'use strict';
    function lrc(raw) {
        var lines = [],
            offset = /\[offset:\s*([+-]?\d+)\]/i.exec(raw);
        String(raw || '')
            .replace(/^\uFEFF/, '')
            .split(/\r?\n/)
            .forEach(function (row) {
                var re = /\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?\]/g;
                var s = row.replace(re, '').trim(),
                    m;
                while ((m = re.exec(row))) {
                    var ms = (+m[1] * 60 + +m[2]) * 1000 + Number(((m[3] || '') + '000').slice(0, 3));
                    lines.push({
                        t: Math.max(0, ms - (offset ? +offset[1] : 0)),
                        text: s,
                        order: lines.length
                    });
                }
            });
        lines.sort(function (a, b) {
            return a.t - b.t || a.order - b.order;
        });
        var out = [];
        lines.forEach(function (line) {
            var last = out[out.length - 1];
            if (!line.text && (!last || !last.text)) return;
            if (last && last.t === line.t) last.text = last.text ? last.text + '\n' + line.text : line.text;
            else out.push(line);
        });
        if (out.length && !out[out.length - 1].text) out.pop();
        return out;
    }
    function at(lines, ms) {
        var a = 0,
            b = lines.length;
        while (a < b) {
            var m = (a + b) >> 1;
            if (lines[m].t <= ms) a = m + 1;
            else b = m;
        }
        return a - 1;
    }
    function clock(ms) {
        var seconds = Math.max(0, Math.floor((ms || 0) / 1000));
        return pad(Math.floor(seconds / 60)) + ':' + pad(seconds % 60);
    }
    function pad(n) {
        return n < 10 ? '0' + n : '' + n;
    }
    function moveFirst(ids, id) {
        return [id].concat(
            ids.filter(function (k) {
                return k !== id;
            })
        );
    }
    function daily(ids, seed) {
        var a = ids.slice(),
            i,
            j,
            t;
        for (i = a.length - 1; i > 0; i--) {
            seed = (seed * 16807) % 2147483647;
            j = Math.floor((seed / 2147483647) * (i + 1));
            t = a[i];
            a[i] = a[j];
            a[j] = t;
        }
        return a.slice(0, 30);
    }
    root.Core = { lrc: lrc, at: at, clock: clock, pad: pad, daily: daily, moveFirst: moveFirst };
})(this);
