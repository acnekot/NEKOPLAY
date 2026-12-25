(function () {
    'use strict';
    var f = window.fixture,
        steps = 0;
    function verify(value, label) {
        if (!value) throw Error('failed ' + label);
        steps++;
    }
    function click(k, root) {
        var el = document.querySelector((root || '') + ' [data-act="' + k + '"]');
        verify(el, k);
        el.click();
    }
    try {
        click('toggle');
        verify(f.state.id === '1' && f.state.playing, 'first song');
        if (location.hash === '#home') return;
        click('player');
        if (location.hash === '#player') return;
        click('lyrics');
        verify(document.getElementById('w1').className === 'focus', 'line selected');
        verify(!!document.querySelector('#w1 .sub'), 'bilingual translation');
        document.getElementById('w2').click();
        verify(f.state.pos === 44000, 'seek to line');
        click('like');
        verify(f.pref.likes[0] === '1', 'like');
        click('mode');
        verify(f.state.mode === 1, 'repeat');
        click('sleep');
        click('timer', '#panel');
        verify(f.state.sleep === 900000, 'timer');
        // 0.8.6 one-layer Back: lyrics -> cover -> leave player
        click('back');
        verify(!document.getElementById('words'), 'back closes lyrics first');
        click('back');
        click('library');
        click('likes');
        click('more');
        click('add');
        click('new');
        document.getElementById('name').value = '收藏夹';
        click('create');
        verify(f.pref.lists[0].ids[0] === '1', 'new playlist');
        click('library');
        click('playlist');
        click('rename');
        document.getElementById('name').value = '常听列表';
        click('saveRename');
        verify(f.pref.lists[0].name === '常听列表', 'rename playlist');
        click('first');
        verify(f.queue.length === 1, 'play playlist');
        click('search');
        var field = document.getElementById('query');
        field.value = '森野';
        field.dispatchEvent(new Event('input', { bubbles: true }));
        click('item', '#results');
        verify(f.queue.length === 1 && f.state.id === '3', 'search play');
        click('library');
        click('all');
        click('first');
        click('player');
        click('queue');
        document.querySelectorAll('#panel [data-act="remove"]')[1].click();
        verify(f.queue.length === 4 && f.queue.indexOf('2') === -1, 'remove queue row');
        // 0.8.6 Undo removed queue item & re-remove
        click('undo', '#notice');
        verify(f.queue.length === 5 && f.queue[1] === '2', 'undo queue remove');
        document.querySelectorAll('#panel [data-act="remove"]')[1].click();
        verify(f.queue.length === 4 && f.queue.indexOf('2') === -1, 'remove queue row again');
        click('close', '#panel');
        // 0.8.6 per-song offset panel
        click('more');
        click('offset', '#panel');
        document.querySelector('#panel [data-act="shift"][data-v="500"]').click();
        verify(f.pref.offsets && f.pref.offsets['1'] === 500, 'per-song offset +500');
        click('close', '#panel');
        click('settings');
        click('prevDirect');
        verify(f.pref.prevDirect === true && f.prevDirect === true, 'prevDirect toggle');
        click('showTop');
        verify(document.body.className.indexOf('noTop') !== -1, 'hide topbar');
        click('showTop');
        click('theme');
        verify(f.pref.light && document.body.className === 'light' && f.lightTheme === true, 'theme');
        click('library');
        click('albums');
        verify(document.querySelectorAll('.grid button').length === 4, 'album count');
        click('group');
        click('first');
        verify(f.queue.length === 2, 'group album');
        click('library');
        click('all');
        verify(!document.querySelector('#main b'), 'escape metadata');
        document.querySelector('[data-act="sort"][data-v="ms"]').click();
        verify(f.pref.sort === 'ms', 'sort by duration');
        document.querySelector('[data-act="sort"][data-v="title"]').click();
        document.getElementById('notice').hidden = true;
        if (location.hash === '#library') return;
        for (var i = 6; i <= 10000; i++) {
            f.tracks.push({ id: String(i), title: 'Track ' + i, artist: 'Artist ' + i, ms: 150000 });
        }
        Lite.receive({ type: 'library', tracks: f.tracks, queue: [], platform: 'android' });
        click('first');
        click('player');
        click('queue');
        verify(document.querySelectorAll('#panel [data-act="jump"]').length === 60, 'bounded queue');
        click('queuePage', '#panel');
        click('jump', '#panel');
        verify(f.queue.length === 10000 && f.state.id === '61', 'absolute queue index');
        click('queue');
        verify(document.querySelector('#panel .selected [data-act="jump"]').dataset.v === '60', 'follow');
        document.querySelectorAll('#panel [data-act="remove"]')[1].click();
        verify(f.queue.length === 9999 && f.queue[61] === '63', 'remove on second page');
        click('queuePage', '#panel');
        click('jump', '#panel');
        verify(f.state.id === '1', 'previous queue page');
        click('back');
        click('library');
        click('artists');
        verify(document.querySelectorAll('[data-act="group"]').length === 60, 'bounded artist grid');
        click('expand');
        verify(document.querySelectorAll('[data-act="group"]').length === 120, 'expand artist grid');
        click('library');
        click('eq');
        document.querySelector('[data-act="eqPreset"][data-v="6"]').click();
        verify(f.eq && f.eq.on && f.eq.bands.length === 10 && f.eq.bands[0] === 7, '10-band eq preset');
        var band0 = document.querySelector('.eqSlider[data-band="0"]');
        band0.value = '6';
        band0.dispatchEvent(new Event('input', { bubbles: true }));
        verify(f.eq.bands[0] === 6, 'eq slider');
        click('library');
        click('webdav');
        document.getElementById('davUrl').value = 'http://127.0.0.1:5244/dav';
        click('davConnect');
        verify(document.querySelectorAll('[data-act="davOpen"]').length === 2, 'webdav list');
        document.querySelectorAll('[data-act="davOpen"]')[1].click();
        verify(f.state.id === 'dav:signal' && f.state.playing, 'webdav play');
        // 0.8.6 YT Music skin & player style
        click('settings');
        document.querySelector('[data-act="setTheme"][data-v="ytm"]').click();
        verify(document.body.className.indexOf('ytm') !== -1 && f.pref.playerStyle === 'ytm', 'ytm theme');
        document.body.innerHTML = '<p id="pass">PASS ' + steps + '</p>';
    } catch (e) {
        document.body.innerHTML = '<p id="fail"></p>';
        document.getElementById('fail').textContent = String(e) + ' step ' + steps;
    }
})();
