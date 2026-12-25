const { Core: c } = require('../ui/core.js');
const assert = require('node:assert/strict');
const l = c.lrc('[ti:title]\r\n[00:12.50]b\r\n[00:01.5][00:05.00]a\n[00:02.05]c\n[00:03.123]d');
assert.deepEqual(
    l.map((x) => x.t),
    [1500, 2050, 3123, 5000, 12500]
);
assert.equal(c.at(l, 1499), -1);
assert.equal(c.at(l, 3123), 2);
assert.equal(c.at(l, 15000), 4);
assert.equal(c.at([], 0), -1);
assert.equal(c.clock(125000), '02:05');
assert.deepEqual(
    c
        .lrc('[00:00.00]\n[00:01.00]a\n[00:02.00]\n[00:03.00]\n[00:04.00]b\n[00:05.00]\n[offset:+500]')
        .map((x) => [x.t, x.text]),
    [
        [500, 'a'],
        [1500, ''],
        [3500, 'b']
    ]
);
assert.deepEqual(c.moveFirst(['abc', 'def', 'ghi'], 'def'), ['def', 'abc', 'ghi']);
const ids = Array.from({ length: 100 }, (_, i) => String(i));
assert.equal(new Set(c.daily(ids, 20261225)).size, 30);
assert.deepEqual(c.daily(ids, 20261225), c.daily(ids, 20261225));
assert.notDeepEqual(c.daily(ids, 20261225), c.daily(ids, 20261224));
assert.equal(ids[0], '0');
console.log('Mobile queue and lyrics passed.');
