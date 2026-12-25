(function () {
    'use strict';
    var $ = function (id) {
        return document.getElementById(id);
    };
    var icons = {
        play: 'M6 4L20 12 6 20Z',
        pause: 'M8 4V20M16 4V20',
        prev: 'M5 5V19M19 5L7 12 19 19Z',
        next: 'M19 5V19M5 5L17 12 5 19Z',
        down: 'M5 9L12 16 19 9',
        back: 'M15 5L8 12 15 19',
        search: 'M17 10A7 7 0 1 1 3 10A7 7 0 1 1 17 10M15 15L21 21',
        heart: 'M12 21L3 12C-2 5 7 0 12 6C17 0 26 5 21 12Z',
        home: 'M3 10L12 3 21 10V21H15V14H9V21H3Z',
        library: 'M4 3V21M10 3V21M15 3L21 21',
        queue: 'M8 6H21M8 12H21M8 18H21M3 6H4M3 12H4M3 18H4',
        more: 'M4 12H5M11 12H12M18 12H19',
        moon: 'M20 15A9 9 0 0 1 9 3A9 9 0 1 0 20 15Z',
        add: 'M12 4V20M4 12H20',
        close: 'M5 5L19 19M5 19L19 5',
        settings: 'M4 6H11M15 6H20M11 4V8M4 12H7M11 12H20M11 10V14M4 18H14M18 18H20M14 16V20',
        loop: 'M3 11V8Q3 6 6 6H20L17 3M21 13V16Q21 18 18 18H4L7 21',
        single: 'M3 11V8Q3 6 6 6H20L17 3M21 13V16Q21 18 18 18H4L7 21M10 11L12 10V14',
        shuffle: 'M3 6H6C11 6 13 18 18 18H21L18 15M3 18H6C11 18 13 6 18 6H21L18 9',
        music: 'M9 18V6L20 3V15M9 18A3 3 0 1 1 3 18A3 3 0 1 1 9 18M20 15A3 3 0 1 1 14 15A3 3 0 1 1 20 15',
        lyric: 'M3 4H21V17H10L5 21V17H3ZM7 9H17M7 13H14',
        cloud: 'M7 18H18A4 4 0 0 0 18.6 10.1A5.5 5.5 0 0 0 7.9 8.2A4.5 4.5 0 0 0 7 18Z',
        eq: 'M6 4V20M12 4V20M18 4V20M4 9H8M10 15H14M16 7H20'
    };
    var names = {
        prev: '上一首',
        next: '下一首',
        toggle: '播放或暂停',
        back: '返回',
        queue: '播放队列',
        more: '更多',
        mode: '播放模式',
        sleep: '定时关闭',
        like: '我喜欢',
        lyrics: '歌词',
        close: '关闭',
        remove: '移出队列',
        player: '正在播放'
    };
    var tracks = [],
        ids = [],
        by = Object.create(null),
        pref = {
            likes: [],
            history: [],
            lists: [],
            light: false,
            theme: 'dark',
            playerStyle: 'classic',
            showTop: true,
            prevDirect: false,
            offset: 0,
            offsets: Object.create(null),
            sort: 'title',
            eq: { on: false, preset: 0, bands: [0, 0, 0, 0, 0, 0, 0, 0, 0, 0] },
            dav: { url: '', user: '', pass: '' }
        };
    // Aligned with NEKOPLAY 0.8.6 Fx.FREQS & Fx.PRESETS
    var eqPresets = [
        { name: '默认', bands: [0, 0, 0, 0, 0, 0, 0, 0, 0, 0] },
        { name: '流行', bands: [-1, 1, 3, 4, 3, 0, -1, -1, 0, 1] },
        { name: '摇滚', bands: [5, 4, 2, -1, -2, -1, 2, 4, 5, 5] },
        { name: '人声', bands: [-3, -2, -1, 1, 4, 5, 4, 2, 0, -1] },
        { name: '古典', bands: [4, 3, 2, 1, -1, -1, 0, 2, 3, 4] },
        { name: '电子', bands: [5, 4, 1, 0, -2, 2, 1, 1, 4, 5] },
        { name: '低音', bands: [7, 6, 5, 3, 1, 0, 0, 0, 0, 0] },
        { name: '爵士', bands: [3, 2, 1, 2, -1, -1, 0, 1, 2, 3] },
        { name: '高音', bands: [0, 0, 0, 0, 0, 1, 3, 5, 6, 7] }
    ];
    var eqLabels = ['31 Hz', '62 Hz', '125 Hz', '250 Hz', '500 Hz', '1 kHz', '2 kHz', '4 kHz', '8 kHz', '16 kHz'];
    var playerStyles = [
        ['classic', '经典'],
        ['immersive', '封面沉浸'],
        ['vinyl', '黑胶唱片'],
        ['ytm', 'YT Music']
    ];
    var themeList = [
        ['dark', '深色'],
        ['light', '浅色'],
        ['ytm', 'YT Music']
    ];
    var davState = { path: '', entries: [], loading: false, error: '' };
    var undoInfo = null;
    var status = { id: '', pos: 0, ms: 0, playing: false, mode: 0, sleep: 0 },
        queue = [],
        queueStart = 0,
        art = Object.create(null),
        lines = [];
    var route = 'home',
        trail = [],
        list = [],
        selected = -1,
        lyrics = false,
        focus = -2,
        pageSize = 60,
        query = '',
        dragging = false;
    var mix = [],
        album = '',
        group = '',
        active = '',
        timer,
        sheet = '',
        platform = '',
        ready = false,
        wordHold = 0;
    function esc(s) {
        return String(s || '')
            .replace(/&/g, '&amp;')
            .replace(/</g, '&lt;')
            .replace(/>/g, '&gt;')
            .replace(/"/g, '&quot;');
    }
    function send(action, data) {
        var obj = data || {};
        obj.action = action;
        if (window.Neko) window.Neko.post(JSON.stringify(obj));
        else if (window.webkit) window.webkit.messageHandlers.neko.postMessage(obj);
    }
    function save() {
        send('save', { value: JSON.stringify(pref) });
    }
    function icon(k, fill) {
        return (
            '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="' +
            icons[k] +
            '"' +
            (fill ? ' fill="currentColor"' : '') +
            '></path></svg>'
        );
    }
    function button(key, body, cls, value) {
        return (
            '<button class="' +
            (cls || '') +
            '" data-act="' +
            key +
            '" data-v="' +
            esc(String(value == null ? '' : value)) +
            '"' +
            (names[key] ? ' aria-label="' + names[key] + '"' : '') +
            '>' +
            body +
            '</button>'
        );
    }
    function option(key, label, sym, value) {
        return button(key, icon(sym) + label, 'option', value);
    }
    function tag(s) {
        return '<span class="tag">' + s + '</span>';
    }
    function songOffset(id) {
        var key = id || status.id;
        if (key && pref.offsets && typeof pref.offsets[key] === 'number') return pref.offsets[key];
        return 0;
    }
    function setSongOffset(id, ms) {
        var key = id || status.id;
        if (!key) return;
        ms = Math.max(-10000, Math.min(10000, Math.round(ms / 100) * 100));
        if (!pref.offsets) pref.offsets = Object.create(null);
        if (ms) pref.offsets[key] = ms;
        else delete pref.offsets[key];
        save();
    }
    function fmtOffset(ms) {
        return (ms > 0 ? '+' : '') + (ms / 1000).toFixed(1) + ' s';
    }
    function sheetHead(title, extra) {
        return (
            '<div class="sheetHead"><h2 class="grow">' +
            title +
            '</h2>' +
            (extra || '') +
            button('close', icon('close'), 'square') +
            '</div>'
        );
    }
    function notice(s, withUndo) {
        var el = $('notice');
        if (withUndo) {
            el.innerHTML = '<span>' + esc(s) + '</span>' + button('undo', '撤销', 'undoBtn');
            el.className = 'withUndo';
        } else {
            undoInfo = null;
            el.className = '';
            el.textContent = s;
        }
        el.hidden = false;
        clearTimeout(timer);
        timer = setTimeout(
            function () {
                el.hidden = true;
                undoInfo = null;
            },
            withUndo ? 5000 : 2600
        );
    }
    // Request small art only for visible rows. Keep the transfer bounded on old WebViews.
    var thumbs = Object.create(null),
        fifo = [],
        pending = Object.create(null),
        thumbTimer = 0;
    function pic(t, cls) {
        var data = art[t.id] || thumbs[t.id];
        var image = data ? '<img alt="" src="data:image/jpeg;base64,' + data + '">' : '';
        return (
            '<span data-cover="' +
            t.n +
            '" class="art c' +
            (t.n % 4) +
            ' ' +
            (cls || '') +
            '">' +
            image +
            '</span>'
        );
    }
    function scheduleCovers() {
        clearTimeout(thumbTimer);
        thumbTimer = setTimeout(function () {
            var rows = document.querySelectorAll('[data-cover]'),
                i,
                t,
                box;
            for (i = 0; i < rows.length && Object.keys(pending).length < 3; i++) {
                t = tracks[+rows[i].getAttribute('data-cover')];
                if (!t || pending[t.id] || art[t.id] || thumbs[t.id] !== undefined) continue;
                box = rows[i].getBoundingClientRect();
                if (box.bottom < 0 || box.top > window.innerHeight || !box.width) continue;
                pending[t.id] = true;
                send('thumb', { id: t.id });
            }
        }, 65);
    }
    function thumbnail(o) {
        delete pending[o.id];
        if (by[o.id] && thumbs[o.id] === undefined) {
            thumbs[o.id] = o.cover || '';
            fifo.push(o.id);
            if (fifo.length > 48) delete thumbs[fifo.shift()];
            if (o.cover && !art[o.id]) {
                var nodes = document.querySelectorAll('[data-cover="' + by[o.id].n + '"]');
                for (var j = 0; j < nodes.length; j++) {
                    var image = document.createElement('img');
                    image.alt = '';
                    image.src = 'data:image/jpeg;base64,' + o.cover;
                    nodes[j].textContent = '';
                    nodes[j].appendChild(image);
                }
            }
        }
        scheduleCovers();
    }
    function info(t, big) {
        return (
            '<span class="copy">' +
            (big ? '<h1>' + esc(t.title) + '</h1>' : '<span class="title">' + esc(t.title) + '</span>') +
            '<span class="meta">' +
            esc(t.artist || '未知歌手') +
            (t.album ? ' / ' + esc(t.album) : '') +
            '</span></span>'
        );
    }
    function current() {
        return by[status.id];
    }
    function valid(arr) {
        return arr.filter(function (i) {
            return !!by[i];
        });
    }
    function likeIcon(id) {
        return icon('heart', pref.likes.indexOf(id) !== -1);
    }
    function row(id, i, inQueue) {
        var t = by[id];
        return (
            '<div class="row' +
            (status.id === id ? ' selected' : '') +
            '">' +
            button(
                inQueue ? 'jump' : 'item',
                pic(t) + info(t) + '<span class="time">' + Core.clock(t.ms) + '</span>',
                'row grow',
                i
            ) +
            button(inQueue ? 'remove' : 'more', icon(inQueue ? 'close' : 'more'), 'more', t.n) +
            '</div>'
        );
    }
    function rows() {
        return (
            list
                .slice(0, pageSize)
                .map(function (id, i) {
                    return row(id, i, false);
                })
                .join('') +
            (list.length > pageSize ? option('expand', '查看更多', 'down') : '') +
            (list.length ? '' : '<p class="empty dim">这里还没有歌曲</p>')
        );
    }
    function position() {
        var ms = status.ms || (current() && current().ms) || 0;
        var pct = Math.max(0, Math.min(100, (status.pos * 100) / (ms || 1)));
        if (dragging) return;
        ['passed', 'miniTime'].forEach(function (k) {
            if ($(k)) $(k).style.width = pct + '%';
        });
        if ($('now')) $('now').textContent = Core.clock(status.pos);
        if ($('length')) $('length').textContent = Core.clock(ms);
        if ($('seek')) $('seek').value = Math.round(pct * 10);
        if ($('words')) {
            var i = Core.at(lines, status.pos + songOffset()),
                box = $('words');
            if (focus !== i) {
                if ($('w' + focus)) $('w' + focus).className = '';
                if ($('w' + i)) $('w' + i).className = 'focus';
                focus = i;
            }
            if ($('w' + i) && Date.now() >= wordHold)
                box.scrollTop = $('w' + i).offsetTop - box.offsetTop - box.clientHeight * 0.41;
        }
    }
    function transport() {
        return button(
            'toggle',
            (status.playing ? '暂停' : '播放') + icon(status.playing ? 'pause' : 'play'),
            'accent grow'
        );
    }
    function foot() {
        var t = current(),
            p = '';
        if (route === 'player') {
            $('foot').innerHTML = '';
            return;
        }
        if (t)
            p =
                '<div class="row mini"><i class="elapsed" id="miniTime"></i>' +
                button('player', pic(t) + info(t), 'row grow') +
                button('prev', icon('prev'), 'key') +
                button('toggle', icon(status.playing ? 'pause' : 'play'), 'key') +
                button('next', icon('next'), 'key') +
                '</div>';
        $('foot').innerHTML =
            p +
            '<nav>' +
            button('home', icon('home') + '主页', route === 'home' ? 'on' : '') +
            button('library', icon('library') + '曲库', route !== 'home' ? 'on' : '') +
            '</nav>';
    }
    function actions() {
        var hasCurrent = current() && list.indexOf(status.id) !== -1;
        return list.length
            ? '<div class="bar">' +
                  button('first', '播放' + icon('play'), 'accent grow') +
                  button('random', '随机播放') +
                  (hasCurrent ? button('locate', '定位') : '') +
                  '</div>'
            : '';
    }
    function scans() {
        return (
            option('scan', platform === 'ios' ? '刷新文稿目录' : '扫描本地音乐', 'music') +
            (platform === 'ios' ? option('import', '导入音频或同名 LRC', 'add') : '')
        );
    }
    function home() {
        if (!tracks.length)
            return (
                tag('LOCAL MUSIC') +
                '<div class="empty">' +
                icon('music') +
                '<h1>' +
                (ready ? '本地音乐' : '正在读取曲库') +
                '</h1><p class="meta">' +
                (platform === 'ios' ? '从文件导入，或使用 iTunes 文件共享' : '读取设备上的音乐，开始播放') +
                '</p></div>' +
                scans()
            );
        var t = current() || tracks[0],
            d = new Date();
        list = mix = Core.daily(ids, d.getFullYear() * 10000 + (d.getMonth() + 1) * 100 + d.getDate());
        return (
            tag('CONTINUE LISTENING') +
            '<div class="flex">' +
            pic(t, 'big') +
            '<div class="grow" style="padding-left:14px">' +
            button(current() ? 'player' : 'toggle', info(t, true), 'grow intro') +
            '<div class="flex time"><span class="grow" id="now"></span><span id="length"></span></div><div class="track"><i id="passed"></i></div></div></div>' +
            '<div class="bar">' +
            transport() +
            button('queue', '打开队列') +
            '</div>' +
            tag('DAILY MIX') +
            '<div class="flex">' +
            button(
                'daily',
                '<span class="title">每日推荐  ›</span><span class="meta">' +
                    list.length +
                    ' 首 · 查看全部</span>',
                'grow mix'
            ) +
            '<div class="stamp">' +
            Core.pad(d.getMonth() + 1) +
            '<br>' +
            Core.pad(d.getDate()) +
            '</div>' +
            button('first', icon('play'), 'tile') +
            '</div>' +
            rows()
        );
    }
    function library() {
        return (
            tag('LIBRARY') +
            '<h2>我的曲库</h2>' +
            '<div class="stats">' +
            button('all', '<span class="meta">本地音乐</span><strong>' + ids.length + '</strong>', 'stat') +
            button('likes', '<span class="meta">我喜欢</span><strong>' + valid(pref.likes).length + '</strong>', 'stat') +
            button('recent', '<span class="meta">最近播放</span><strong>' + valid(pref.history).length + '</strong>', 'stat') +
            '<div class="stat"><span class="meta">自建歌单</span><strong>' + pref.lists.length + '</strong></div>' +
            '</div>' +
            option('all', '本地音乐 <span class="time">' + ids.length + ' 首</span>', 'music') +
            option('webdav', 'WebDAV 网盘音乐', 'cloud') +
            option('eq', '均衡器 <span class="time">' + (pref.eq.on ? '已开启' : '关闭') + '</span>', 'eq') +
            option('likes', '我喜欢 <span class="time">' + valid(pref.likes).length + ' 首</span>', 'heart') +
            option('recent', '最近播放', 'loop') +
            option('albums', '专辑', 'library') +
            option('artists', '歌手', 'library') +
            '<div style="margin-top:22px">' +
            tag('PLAYLISTS') +
            '</div>' +
            pref.lists
                .map(function (e, i) {
                    return option(
                        'playlist',
                        esc(e.name) + '<span class="time">' + valid(e.ids).length + ' 首</span>',
                        'queue',
                        i
                    );
                })
                .join('') +
            option('new', '新建歌单', 'add') +
            scans() +
            (pref.showTop === false ? option('search', '搜索', 'search') + option('settings', '设置', 'settings') : '')
        );
    }
    function lyricHtml(text) {
        var s = text || '···',
            idx = s.indexOf('\n');
        if (idx < 0) return esc(s);
        return esc(s.slice(0, idx)) + '<span class="sub">' + esc(s.slice(idx + 1)) + '</span>';
    }
    function player() {
        var t = current(),
            on = lyrics && lines.length,
            st = pref.playerStyle || 'classic';
        var heroCls = st === 'vinyl' ? 'hero vinyl' + (status.playing ? ' spin' : '') : st === 'ytm' ? 'hero ytmArt' : 'hero';
        var text = on
            ? '<div id="words"><div class="gap"></div>' +
              lines
                  .map(function (l, i) {
                      return (
                          '<button data-act="line" id="w' +
                          i +
                          '" data-v="' +
                          i +
                          '">' +
                          lyricHtml(l.text) +
                          '</button>'
                      );
                  })
                  .join('') +
              '<div class="gap"></div></div>'
            : button('lyrics', pic(t, heroCls), 'heroButton');
        return (
            '<div class="flex top">' +
            button('back', icon('down'), 'square') +
            '<span class="mono grow">NOW PLAYING</span>' +
            button('more', icon('more'), 'square', t.n) +
            '</div><div class="coverBox style-' +
            esc(st) +
            '" id="coverBox">' +
            text +
            '</div>' +
            '<div class="flex info">' +
            button(
                'more',
                '<h1>' +
                    esc(t.title) +
                    '</h1><p class="meta">' +
                    esc(t.artist) +
                    ' / ' +
                    esc(t.album || '本地音乐') +
                    '</p>',
                'grow titleHit',
                t.n
            ) +
            button('like', likeIcon(t.id), 'square', t.n) +
            '</div><div class="time dim format">' +
            esc(t.format || 'AUDIO') +
            ' · ' +
            (t.album === 'WebDAV' ? 'WebDAV' : '本地音乐') +
            '</div>' +
            '<div class="seek"><div class="track"><i id="passed"></i></div><input id="seek" type="range" min="0" max="1000" aria-label="播放进度"></div>' +
            '<div class="time row" style="min-height:18px"><span class="grow" id="now"></span><span id="length"></span></div>' +
            '<div class="bar playerBar style-' +
            esc(st) +
            '">' +
            button('prev', icon('prev'), 'square') +
            transport() +
            button('next', icon('next'), 'square') +
            '</div>' +
            '<div class="controls">' +
            button('mode', icon(['loop', 'single', 'shuffle'][status.mode])) +
            button('sleep', status.sleep ? Math.ceil(status.sleep / 60000) + ' 分' : icon('moon')) +
            button('lyrics', icon('lyric'), on ? 'tint' : '') +
            button('queue', icon('queue')) +
            '</div>'
        );
    }
    function search() {
        list = ids.filter(function (k) {
            var t = by[k];
            return (
                (t.title + ' ' + t.artist + ' ' + t.album)
                    .toLowerCase()
                    .indexOf(query.toLowerCase().trim()) !== -1
            );
        });
        return rows();
    }
    function sortedIds(arr) {
        var mode = pref.sort || 'title';
        if (mode === 'title') return arr.slice();
        return arr.slice().sort(function (a, b) {
            var x = by[a],
                y = by[b];
            if (mode === 'ms') return (y.ms || 0) - (x.ms || 0);
            var xa = String(x[mode] || '').toLowerCase(),
                ya = String(y[mode] || '').toLowerCase();
            return xa < ya ? -1 : xa > ya ? 1 : x.n - y.n;
        });
    }
    function sortChips() {
        var opts = [
            ['title', '标题'],
            ['artist', '歌手'],
            ['album', '专辑'],
            ['ms', '时长']
        ];
        return (
            '<div class="chips">' +
            opts
                .map(function (o) {
                    return button('sort', o[1], (pref.sort || 'title') === o[0] ? 'chip on' : 'chip', o[0]);
                })
                .join('') +
            '</div>'
        );
    }
    function collection() {
        var heading = {
            all: '本地音乐',
            likes: '我喜欢',
            recent: '最近播放',
            daily: '每日推荐',
            album: album,
            playlist: pref.lists[selected] && pref.lists[selected].name
        };
        var map = {
            all: sortedIds(ids),
            likes: pref.likes,
            recent: pref.history,
            daily: mix,
            playlist: pref.lists[selected] && pref.lists[selected].ids
        };
        list =
            route === 'album'
                ? ids.filter(function (id) {
                      return (by[id][group] || '未知') === album;
                  })
                : valid(map[route] || []);
        var lead = list.length ? pic(by[list[0]], 'big') : '';
        return (
            tag('LOCAL') +
            '<div class="flex">' +
            lead +
            '<div class="copy"><h1>' +
            esc(heading[route]) +
            '</h1><p class="meta">' +
            list.length +
            ' 首 · ' +
            Core.clock(
                list.reduce(function (a, k) {
                    return a + by[k].ms;
                }, 0)
            ) +
            '</p></div></div>' +
            (route === 'all' && ids.length > 1 ? sortChips() : '') +
            actions() +
            rows() +
            (route === 'recent' && list.length ? option('clearRecent', '清空最近播放', 'close') : '') +
            (route === 'playlist'
                ? option('rename', '重命名歌单', 'settings') + option('delete', '删除歌单', 'close')
                : '')
        );
    }
    function groups() {
        var seen = Object.create(null),
            order = [],
            counts = Object.create(null),
            i,
            t,
            k;
        group = route === 'albums' ? 'album' : 'artist';
        for (i = 0; i < tracks.length; i++) {
            t = tracks[i];
            k = t[group] || '未知';
            if (!seen[k]) {
                seen[k] = t;
                counts[k] = 1;
                order.push(k);
            } else {
                counts[k]++;
            }
        }
        var shown = order.slice(0, pageSize);
        var cells = shown.map(function (name) {
            var lead = seen[name];
            var sub = group === 'album' ? lead.artist || '未知歌手' : counts[name] + ' 首';
            return button(
                'group',
                pic(lead) + '<span class="ell">' + esc(name) + '</span><span class="meta">' + esc(sub) + '</span>',
                '',
                name
            );
        });
        return (
            '<div class="flex" style="margin-top:0">' +
            tag(group === 'album' ? 'ALBUMS · 专辑' : 'ARTISTS · 歌手') +
            '<span class="grow"></span><span class="time">' +
            order.length +
            (group === 'album' ? ' 张' : ' 位') +
            '</span></div>' +
            '<div class="grid">' +
            cells.join('') +
            '</div>' +
            (order.length > pageSize ? option('expand', '查看更多', 'down') : '')
        );
    }
    function eqView() {
        var eq = pref.eq;
        return (
            tag('EQUALIZER') +
            '<h2>10 段均衡器</h2>' +
            option('eqToggle', eq.on ? '均衡器已开启（点击关闭）' : '均衡器已关闭（点击开启）', 'eq') +
            '<div class="chips" style="margin-top:14px">' +
            eqPresets
                .map(function (p, i) {
                    var on = (i === 0 && !eq.on) || (eq.on && eq.preset === i);
                    return button('eqPreset', p.name, on ? 'chip on' : 'chip', i);
                })
                .join('') +
            '</div>' +
            '<div class="eqBands">' +
            eqLabels
                .map(function (label, i) {
                    var val = eq.bands[i] || 0;
                    return (
                        '<div class="eqRow">' +
                        '<span class="time eqLabel">' +
                        label +
                        '</span>' +
                        '<input class="eqSlider" data-band="' +
                        i +
                        '" type="range" min="-12" max="12" step="1" value="' +
                        val +
                        '" aria-label="' +
                        label +
                        '">' +
                        '<span class="time eqVal" id="eqv' +
                        i +
                        '">' +
                        (val > 0 ? '+' + val : val) +
                        ' dB</span></div>'
                    );
                })
                .join('') +
            '</div>'
        );
    }
    function webdavView() {
        var d = pref.dav || { url: '', user: '', pass: '' };
        var audioCount = davState.entries.filter(function (e) {
            return !e.dir;
        }).length;
        return (
            tag('WEBDAV') +
            '<h2>WebDAV 网盘</h2>' +
            '<input id="davUrl" type="text" placeholder="服务器地址，如 http://192.168.1.2:5244/dav" value="' +
            esc(d.url) +
            '">' +
            '<div class="flex" style="margin:0 0 8px">' +
            '<input id="davUser" type="text" placeholder="用户名（可选）" value="' +
            esc(d.user) +
            '" style="margin-right:8px">' +
            '<input id="davPass" type="password" placeholder="密码（可选）" value="' +
            esc(d.pass) +
            '"></div>' +
            '<div class="bar">' +
            button('davConnect', davState.loading ? '连接中...' : '连接目录', 'accent grow') +
            (davState.path ? button('davUp', '上级') : '') +
            (audioCount ? button('davPlayAll', '播放全部') : '') +
            '</div>' +
            (davState.path ? '<p class="time dim" style="margin-bottom:8px">' + esc(davState.path) + '</p>' : '') +
            (davState.error ? '<p class="meta" style="color:#ff6b81">' + esc(davState.error) + '</p>' : '') +
            (davState.entries.length
                ? davState.entries
                      .map(function (e, i) {
                          return button(
                              'davOpen',
                              icon(e.dir ? 'library' : 'music') +
                                  '<span class="copy"><span class="title">' +
                                  esc(e.dir ? e.name : e.title || e.name) +
                                  '</span>' +
                                  '<span class="meta">' +
                                  esc(e.dir ? '文件夹' : (e.artist || 'WebDAV') + (e.format ? ' · ' + e.format : '')) +
                                  '</span></span>',
                              'row',
                              i
                          );
                      })
                      .join('')
                : '<p class="empty dim">' +
                  (davState.loading ? '正在读取网盘目录...' : '配置 WebDAV 地址后即可在线浏览并缓存播放音乐') +
                  '</p>')
        );
    }
    function render(reset) {
        var m = $('main'),
            scroll = reset ? 0 : m.scrollTop;
        if (route === 'player' && !current()) route = 'home';
        var html =
            route === 'home'
                ? home()
                : route === 'library'
                  ? library()
                  : route === 'player'
                    ? player()
                    : route === 'eq'
                      ? eqView()
                      : route === 'webdav'
                        ? webdavView()
                        : route === 'search'
                          ? '<input type="search" id="query" placeholder="搜索歌曲、歌手、专辑" value="' +
                            esc(query) +
                            '"><div id="results">' +
                            search() +
                            '</div>'
                          : route === 'settings'
                            ? tag('SETTINGS') +
                              '<h2>设置</h2>' +
                              '<p class="meta" style="margin-top:12px">外观主题</p><div class="chips">' +
                              themeList
                                  .map(function (th) {
                                      return button(
                                          'setTheme',
                                          th[1],
                                          (pref.theme || (pref.light ? 'light' : 'dark')) === th[0]
                                              ? 'chip on'
                                              : 'chip',
                                          th[0]
                                      );
                                  })
                                  .join('') +
                              '</div><p class="meta" style="margin-top:10px">播放页样式</p><div class="chips">' +
                              playerStyles
                                  .map(function (ps) {
                                      return button(
                                          'playerStyle',
                                          ps[1],
                                          (pref.playerStyle || 'classic') === ps[0] ? 'chip on' : 'chip',
                                          ps[0]
                                      );
                                  })
                                  .join('') +
                              '</div>' +
                              option('theme', pref.light ? '切换到深色' : '切换到浅色', 'moon') +
                              option(
                                  'showTop',
                                  '显示顶栏 <span class="time">' + (pref.showTop !== false ? '开' : '关') + '</span>',
                                  'settings'
                              ) +
                              option(
                                  'prevDirect',
                                  '上一首直接切歌 <span class="time">' + (pref.prevDirect ? '开' : '关') + '</span>',
                                  'prev'
                              ) +
                              option('eq', '10 段均衡器 · ' + (pref.eq.on ? '已开启' : '关闭'), 'eq') +
                              option('webdav', 'WebDAV 网盘配置', 'cloud') +
                              option('offset', '本曲歌词偏移 · ' + fmtOffset(songOffset()), 'lyric') +
                              option('sleep', '定时关闭', 'moon') +
                              scans() +
                              '<p class="meta" style="margin-top:12px">NEKOPLAY Lite · 0.8.6</p>'
                            : route === 'albums' || route === 'artists'
                              ? groups()
                              : collection();
        var top = /^(home|library|player)$/.test(route)
            ? ''
            : '<div class="flex top">' +
              button('back', icon('back'), 'square') +
              '<span class="mono grow">' +
              (route === 'all' ? 'LOCAL' : route.toUpperCase()) +
              '</span>' +
              (pref.showTop === false && route !== 'search' ? button('search', icon('search'), 'square') : '') +
              '</div>';
        m.className = route === 'player' ? 'player style-' + (pref.playerStyle || 'classic') : current() ? 'withMini' : '';
        m.innerHTML = top + html;
        m.scrollTop = scroll;
        focus = -2;
        dragging = false;
        var th = pref.theme || (pref.light ? 'light' : 'dark');
        document.body.className =
            (th === 'light' ? 'light' : th === 'ytm' ? 'ytm' : '') + (pref.showTop === false ? ' noTop' : '');
        foot();
        size();
        position();
        scheduleCovers();
        if ($('query') && reset) $('query').focus();
    }
    function size() {
        var box = $('coverBox'),
            img = box && box.querySelector('.hero');
        if (img)
            img.style.height = img.style.width = Math.min(box.clientWidth - 12, box.clientHeight - 10) + 'px';
    }
    function close() {
        sheet = '';
        $('mask').hidden = $('panel').hidden = true;
        $('panel').innerHTML = '';
    }
    function panel(kind, html) {
        sheet = kind;
        $('mask').hidden = $('panel').hidden = false;
        $('panel').innerHTML = html;
        $('panel').scrollTop = 0;
        scheduleCovers();
    }
    function nav(k) {
        close();
        if (k === 'home' || k === 'library') trail = [];
        else if (k !== route) trail.push(route);
        route = k;
        pageSize = 60;
        render(true);
    }
    function back() {
        // Aligned with NEKOPLAY 0.8.6: unwind one layer at a time.
        if (sheet) close();
        else if (route === 'player' && lyrics) {
            lyrics = false;
            render();
        } else if (route === 'webdav' && davState.path && davState.path !== '/') {
            act('davUp', '');
        } else if (trail.length) {
            route = trail.pop();
            render(true);
        } else if (route !== 'home') nav('home');
        else send('minimize');
    }
    function start(arr, i) {
        if (arr.length) {
            queue = arr.slice();
            send('play', { ids: queue, index: i });
        }
        close();
    }
    function toggleLike(id, silent) {
        var n = pref.likes.indexOf(id);
        if (n < 0) pref.likes.unshift(id);
        else pref.likes.splice(n, 1);
        save();
        close();
        render();
        if (!silent) notice(n < 0 ? '已喜欢' : '已取消喜欢');
    }
    function showOffsetPanel(id) {
        var key = id || status.id;
        var ms = songOffset(key);
        var label = ms > 0 ? '歌词提前' : ms < 0 ? '歌词推后' : '未偏移';
        var preview = '';
        if (lines.length && key === status.id) {
            var cur = Core.at(lines, status.pos + ms);
            var p = [];
            for (var d = -1; d <= 1; d++) {
                var idx = cur + d;
                if (idx >= 0 && idx < lines.length)
                    p.push(
                        '<p class="' + (d === 0 ? 'offCur' : 'meta') + '">' + esc(lines[idx].text || '···') + '</p>'
                    );
            }
            preview = '<div class="offPreview">' + p.join('') + '</div>';
        }
        panel(
            'offset',
            sheetHead('歌词偏移') +
                '<div class="offRead"><strong id="offReadVal">' +
                fmtOffset(ms) +
                '</strong><span class="tag">' +
                label +
                '</span></div>' +
                preview +
                '<input class="eqSlider" id="offRange" type="range" min="-10000" max="10000" step="100" value="' +
                ms +
                '" style="width:100%;margin:10px 0 !important">' +
                '<div class="chips" style="justify-content:space-between">' +
                button('shift', '-0.5s', 'chip', -500) +
                button('shift', '-0.1s', 'chip', -100) +
                button('shift', '归零', 'chip on', 0) +
                button('shift', '+0.1s', 'chip', 100) +
                button('shift', '+0.5s', 'chip', 500) +
                '</div>'
        );
    }
    // Keep only one page of rows in the WebView, but send full queue indices to native playback.
    function showQueue(startAt) {
        var a = queue.length ? queue : ids,
            page = 60,
            follow = startAt == null,
            index = follow ? a.indexOf(status.id) : startAt;
        queueStart = Math.max(0, Math.floor(Math.min(index, a.length - 1) / page) * page);
        panel(
            'queue',
            sheetHead(
                '播放队列 · ' + a.length,
                button('saveQueue', '存为歌单', 'chip') + button('clearQueue', '清空待播', 'chip')
            ) +
                (queueStart ? option('queuePage', '上一页', 'prev', queueStart - page) : '') +
                a
                    .slice(queueStart, queueStart + page)
                    .map(function (id, i) {
                        return row(id, queueStart + i, true);
                    })
                    .join('') +
                (queueStart + page < a.length ? option('queuePage', '下一页', 'next', queueStart + page) : '')
        );
        var on = $('panel').querySelector('.selected');
        if (follow && on) $('panel').scrollTop = Math.max(0, on.offsetTop - 70);
    }
    function act(k, v) {
        var t = tracks[+v],
            n = +v,
            data,
            a;
        switch (k) {
            case 'home':
            case 'library':
            case 'player':
            case 'settings':
            case 'recent':
            case 'daily':
            case 'all':
            case 'likes':
            case 'albums':
            case 'artists':
            case 'eq':
            case 'webdav':
                nav(k);
                break;
            case 'back':
                back();
                break;
            case 'close':
                close();
                break;
            case 'search':
                query = '';
                nav(k);
                break;
            case 'scan':
            case 'import':
                send(k);
                break;
            case 'importLyrics':
                close();
                send(k, { id: active });
                break;
            case 'group':
                album = v;
                nav('album');
                break;
            case 'playlist':
                selected = n;
                nav(k);
                break;
            case 'item':
                if (list[n] === status.id && current()) send('toggle');
                else start(list, n);
                break;
            case 'first':
                start(list, 0);
                break;
            case 'random':
                send('mode', { value: 2 });
                start(list, Math.floor(Math.random() * list.length));
                break;
            case 'prev':
            case 'next':
            case 'toggle':
                if (current()) send(k);
                else start(ids, 0);
                break;
            case 'mode':
                n = (status.mode + 1) % 3;
                send(k, { value: n });
                notice(['列表循环', '单曲循环', '随机播放'][n]);
                break;
            case 'like':
                toggleLike(t.id, !sheet);
                break;
            case 'lyrics':
                if (!lines.length) return notice('未找到同名 LRC 歌词');
                lyrics = !lyrics;
                render();
                break;
            case 'line':
                wordHold = 0;
                send('seek', { value: Math.max(0, lines[n].t - songOffset()) });
                break;
            case 'queue':
                showQueue();
                break;
            case 'queuePage':
                showQueue(n);
                break;
            case 'jump': {
                var qArr = queue.length ? queue : ids;
                if (qArr[n] === status.id && current()) {
                    send('toggle');
                    close();
                } else start(qArr, n);
                break;
            }
            case 'remove': {
                if (t.id === status.id) return notice('正在播放这首歌');
                var baseQ = queue.length ? queue : ids;
                var removedAt = baseQ.indexOf(t.id);
                undoInfo = { type: 'queue', id: t.id, index: removedAt };
                queue = baseQ.filter(function (x) {
                    return x !== t.id;
                });
                send('queue', { ids: queue });
                showQueue(queueStart);
                notice('已移出队列', true);
                break;
            }
            case 'undo':
                if (undoInfo && undoInfo.type === 'queue') {
                    var atIdx = Math.max(0, Math.min(queue.length, undoInfo.index));
                    queue.splice(atIdx, 0, undoInfo.id);
                    send('queue', { ids: queue });
                    if (sheet === 'queue') showQueue(queueStart);
                }
                undoInfo = null;
                $('notice').hidden = true;
                break;
            case 'clearQueue':
                if (!current()) return;
                queue = [status.id];
                send('queue', { ids: queue });
                showQueue(0);
                notice('已清空待播');
                break;
            case 'saveQueue': {
                var qIds = valid(queue.length ? queue : ids);
                if (!qIds.length) return notice('队列里没有本地歌曲可保存');
                pref.lists.push({ name: '播放队列 ' + Core.pad(new Date().getMonth() + 1) + '-' + Core.pad(new Date().getDate()), ids: qIds });
                save();
                close();
                render();
                notice('已存为歌单');
                break;
            }
            case 'locate': {
                var posIdx = list.indexOf(status.id);
                if (posIdx < 0) return;
                if (posIdx >= pageSize) {
                    pageSize = posIdx + 30;
                    render();
                }
                var sel = $('main').querySelector('.row.selected');
                if (sel) $('main').scrollTop = Math.max(0, sel.offsetTop - 90);
                break;
            }
            case 'theme':
                pref.light = !pref.light;
                pref.theme = pref.light ? 'light' : 'dark';
                save();
                send('theme', { light: pref.light, theme: pref.theme });
                render();
                break;
            case 'setTheme':
                pref.theme = v || 'dark';
                pref.light = pref.theme === 'light';
                if (pref.theme === 'ytm') pref.playerStyle = 'ytm';
                save();
                send('theme', { light: pref.light, theme: pref.theme });
                render();
                break;
            case 'playerStyle':
                pref.playerStyle = v || 'classic';
                save();
                render();
                break;
            case 'showTop':
                pref.showTop = pref.showTop === false;
                save();
                render();
                break;
            case 'prevDirect':
                pref.prevDirect = !pref.prevDirect;
                save();
                send('prevDirect', { value: pref.prevDirect });
                render();
                break;
            case 'sort':
                pref.sort = v || 'title';
                pageSize = 60;
                save();
                render();
                break;
            case 'clearRecent':
                pref.history = [];
                save();
                render();
                notice('已清空最近播放');
                break;
            case 'rename':
                if (!pref.lists[selected]) return;
                panel(
                    'rename',
                    sheetHead('重命名歌单') +
                        '<input id="name" type="text" maxlength="48" value="' +
                        esc(pref.lists[selected].name) +
                        '" placeholder="歌单名称">' +
                        button('saveRename', '保存', 'tile main')
                );
                $('name').focus();
                break;
            case 'saveRename':
                data = $('name').value.trim();
                if (!data) return notice('请输入歌单名称');
                if (pref.lists[selected]) pref.lists[selected].name = data;
                save();
                close();
                render();
                notice('歌单名称已更新');
                break;
            case 'more': {
                var targetTrack = t || current();
                if (!targetTrack) return;
                active = targetTrack.id;
                // Aligned with NEKOPLAY 0.8.6 song menu order
                panel(
                    'more',
                    sheetHead(esc(targetTrack.title)) +
                        option('later', '下一首播放', 'next') +
                        option('enqueue', '加入播放队列', 'queue') +
                        option('add', '添加到歌单', 'add') +
                        (targetTrack.artist ? option('goArtist', '歌手 · ' + esc(targetTrack.artist), 'library') : '') +
                        (targetTrack.album ? option('goAlbum', '专辑 · ' + esc(targetTrack.album), 'library') : '') +
                        option(
                            'like',
                            pref.likes.indexOf(active) < 0 ? '喜欢' : '取消喜欢',
                            'heart',
                            targetTrack.n
                        ) +
                        (platform === 'android'
                            ? option('importLyrics', '为这首歌选择 LRC 歌词', 'lyric')
                            : '') +
                        (route === 'playlist' ? option('drop', '从歌单移除', 'close') : '') +
                        option('offset', '歌词偏移 · ' + fmtOffset(songOffset(active)), 'lyric') +
                        option('eq', '10 段均衡器 · ' + (pref.eq.on ? '已开启' : '关闭'), 'eq')
                );
                break;
            }
            case 'enqueue':
                if (active !== status.id && current()) {
                    queue = queue.filter(function (x) {
                        return x !== active;
                    });
                    queue.push(active);
                    send('queue', { ids: queue });
                } else if (!current()) start([active], 0);
                close();
                notice('已加入播放队列');
                break;
            case 'goArtist':
                if (by[active]) {
                    group = 'artist';
                    album = by[active].artist || '未知';
                    nav('album');
                }
                break;
            case 'goAlbum':
                if (by[active]) {
                    group = 'album';
                    album = by[active].album || '未知';
                    nav('album');
                }
                break;
            case 'later':
                if (active !== status.id && current()) {
                    queue = queue.filter(function (x) {
                        return x !== active;
                    });
                    queue.splice(queue.indexOf(status.id) + 1, 0, active);
                    send('queue', { ids: queue });
                } else if (!current()) start([active], 0);
                close();
                notice('已设为下一首播放');
                break;
            case 'add':
                panel(
                    'add',
                    sheetHead('添加到歌单') +
                        option('new', '新建歌单', 'add', 1) +
                        pref.lists
                            .map(function (p, i) {
                                return option('put', esc(p.name), 'queue', i);
                            })
                            .join('')
                );
                break;
            case 'new':
                if (!n) active = '';
                panel(
                    'new',
                    sheetHead('新建歌单') +
                        '<input id="name" type="text" maxlength="48" placeholder="歌单名称">' +
                        button('create', '保存', 'tile main')
                );
                $('name').focus();
                break;
            case 'create':
                data = $('name').value.trim();
                if (!data) return notice('请输入歌单名称');
                pref.lists.push({ name: data, ids: active ? [active] : [] });
                save();
                close();
                render();
                notice('歌单已保存');
                break;
            case 'put':
                a = pref.lists[n];
                a.ids = Core.moveFirst(a.ids, active);
                save();
                close();
                render();
                notice('已加入歌单');
                break;
            case 'drop':
                a = pref.lists[selected];
                a.ids = a.ids.filter(function (id) {
                    return id !== active;
                });
                save();
                close();
                render();
                break;
            case 'delete':
                panel('delete', sheetHead('删除歌单') + option('confirm', '确认删除此歌单', 'close'));
                break;
            case 'confirm':
                pref.lists.splice(selected, 1);
                save();
                nav('library');
                break;
            case 'sleep':
                panel(
                    'sleep',
                    sheetHead('定时关闭') +
                        (status.sleep
                            ? '<p class="meta" style="margin-bottom:8px">剩余约 ' +
                              Math.ceil(status.sleep / 60000) +
                              ' 分钟</p>'
                            : '') +
                        [15, 30, 45, 60, 90, 0]
                            .map(function (x) {
                                return option('timer', x ? x + ' 分钟' : '关闭定时', 'moon', x);
                            })
                            .join('')
                );
                break;
            case 'timer':
                send('sleep', { value: n });
                close();
                notice(n ? n + ' 分钟后暂停' : '已关闭定时');
                break;
            case 'offset':
                showOffsetPanel(active || status.id);
                break;
            case 'shift': {
                var offKey = active || status.id;
                setSongOffset(offKey, n ? songOffset(offKey) + n : 0);
                position();
                showOffsetPanel(offKey);
                break;
            }
            case 'expand':
                pageSize += 60;
                render();
                break;
            case 'eqToggle':
                pref.eq.on = !pref.eq.on;
                save();
                send('eq', { on: pref.eq.on, bands: pref.eq.bands });
                render();
                break;
            case 'eqPreset':
                if (eqPresets[n]) {
                    pref.eq.preset = n;
                    pref.eq.on = n !== 0;
                    pref.eq.bands = eqPresets[n].bands.slice();
                    save();
                    send('eq', { on: pref.eq.on, bands: pref.eq.bands });
                    render();
                }
                break;
            case 'davConnect':
                if ($('davUrl')) {
                    pref.dav = {
                        url: $('davUrl').value.trim(),
                        user: $('davUser') ? $('davUser').value.trim() : '',
                        pass: $('davPass') ? $('davPass').value : ''
                    };
                    save();
                }
                if (!pref.dav.url) return notice('请输入 WebDAV 服务器地址');
                davState.loading = true;
                davState.error = '';
                render();
                send('davList', { url: pref.dav.url, user: pref.dav.user, pass: pref.dav.pass, path: '' });
                break;
            case 'davUp': {
                var p = (davState.path || '/').replace(/\/+$/, '');
                var idx = p.lastIndexOf('/');
                var parent = idx > 0 ? p.slice(0, idx + 1) : '/';
                davState.loading = true;
                davState.error = '';
                render();
                send('davList', { url: pref.dav.url, user: pref.dav.user, pass: pref.dav.pass, path: parent });
                break;
            }
            case 'davOpen': {
                var entry = davState.entries[n];
                if (!entry) return;
                if (entry.dir) {
                    davState.loading = true;
                    davState.error = '';
                    render();
                    send('davList', {
                        url: pref.dav.url,
                        user: pref.dav.user,
                        pass: pref.dav.pass,
                        path: entry.href
                    });
                } else {
                    var audioList = davState.entries.filter(function (x) {
                        return !x.dir;
                    });
                    var pos = audioList.indexOf(entry);
                    notice('正在缓存网盘歌曲...');
                    send('davPlay', {
                        url: pref.dav.url,
                        user: pref.dav.user,
                        pass: pref.dav.pass,
                        items: audioList,
                        index: Math.max(0, pos)
                    });
                }
                break;
            }
            case 'davPlayAll': {
                var allAudio = davState.entries.filter(function (x) {
                    return !x.dir;
                });
                if (!allAudio.length) return;
                notice('正在缓存网盘歌曲...');
                send('davPlay', {
                    url: pref.dav.url,
                    user: pref.dav.user,
                    pass: pref.dav.pass,
                    items: allAudio,
                    index: 0
                });
                break;
            }
        }
    }
    function receive(o) {
        var key,
            change,
            wasPlaying = status.playing;
        if (o.type === 'thumb') return thumbnail(o);
        if (o.type === 'resume') {
            pending = Object.create(null);
            scheduleCovers();
            return;
        }
        if (o.type === 'message') return notice(o.text);
        if (o.type === 'back') return back();
        if (o.type === 'davList') {
            davState.loading = false;
            davState.error = o.error || '';
            if (!o.error) {
                davState.path = o.path || '';
                davState.entries = o.entries || [];
            }
            if (route === 'webdav') render();
            return;
        }
        if (o.type === 'davQueue') {
            var incoming = o.tracks || [];
            queue = [];
            for (var j = 0; j < incoming.length; j++) {
                var item = incoming[j];
                item.n = tracks.length;
                by[item.id] = item;
                queue.push(item.id);
            }
            return;
        }
        if (o.type === 'library') {
            platform = o.platform;
            ready = true;
            by = Object.create(null);
            tracks = o.tracks;
            ids = tracks.map(function (t, i) {
                t.n = i;
                by[t.id] = t;
                return t.id;
            });
            if (o.prefs) {
                try {
                    var parsed = JSON.parse(o.prefs);
                    var eqObj = parsed.eq || {};
                    var davObj = parsed.dav || {};
                    var thName = parsed.theme || (parsed.light ? 'light' : 'dark');
                    pref = {
                        likes: Array.isArray(parsed.likes) ? parsed.likes : [],
                        history: Array.isArray(parsed.history) ? parsed.history : [],
                        lists: Array.isArray(parsed.lists) ? parsed.lists : [],
                        light: thName === 'light',
                        theme: thName,
                        playerStyle: parsed.playerStyle || 'classic',
                        showTop: parsed.showTop !== false,
                        prevDirect: !!parsed.prevDirect,
                        offset: +parsed.offset || 0,
                        offsets: parsed.offsets && typeof parsed.offsets === 'object' ? parsed.offsets : Object.create(null),
                        sort: parsed.sort || 'title',
                        eq: {
                            on: !!eqObj.on,
                            preset: typeof eqObj.preset === 'number' ? eqObj.preset : 0,
                            bands:
                                Array.isArray(eqObj.bands) && eqObj.bands.length === 10
                                    ? eqObj.bands
                                    : [0, 0, 0, 0, 0, 0, 0, 0, 0, 0]
                        },
                        dav: {
                            url: davObj.url || '',
                            user: davObj.user || '',
                            pass: davObj.pass || ''
                        }
                    };
                } catch (e) {
                    notice('偏好读取失败');
                }
            }
            send('theme', { light: pref.light, theme: pref.theme });
            send('eq', { on: pref.eq.on, bands: pref.eq.bands });
            send('prevDirect', { value: pref.prevDirect });
            pending = Object.create(null);
            thumbs = Object.create(null);
            fifo = [];
            queue = valid(o.queue || []);
            close();
            render();
            return;
        }
        if (o.type === 'detail' && o.id === status.id) {
            lines = Core.lrc(o.lrc);
            art = Object.create(null);
            if (o.cover) art[o.id] = o.cover;
            $('ambient').style.backgroundImage = o.cover
                ? 'url(data:image/jpeg;base64,' + o.cover + ')'
                : 'none';
            if (route !== 'search' || document.activeElement !== $('query')) render();
            else foot();
            return;
        }
        if (o.type !== 'status') return;
        key = o.id !== status.id;
        change =
            key ||
            status.playing !== o.playing ||
            status.mode !== o.mode ||
            Math.ceil(o.sleep / 60000) !== Math.ceil(status.sleep / 60000);
        status = o;
        if (key && !current()) {
            $('ambient').style.backgroundImage = 'none';
            art = Object.create(null);
        }
        if (key && current()) {
            lines = [];
            wordHold = 0;
            send('detail', { id: o.id });
        }
        if (current() && o.playing && (key || !wasPlaying)) {
            pref.history = Core.moveFirst(pref.history, o.id).slice(0, 100);
            save();
        }
        if (change && !dragging) {
            if (route === 'search' && document.activeElement === $('query')) foot();
            else render();
            if (sheet === 'queue' && key) showQueue();
        }
        position();
    }
    document.addEventListener('click', function (e) {
        var el = e.target;
        if (el === $('mask')) return close();
        while (el && el !== document && !(el.getAttribute && el.getAttribute('data-act'))) el = el.parentNode;
        if (el && el !== document) act(el.getAttribute('data-act'), el.getAttribute('data-v'));
    });
    document.addEventListener('input', function (e) {
        if (e.target.id === 'query') {
            query = e.target.value;
            pageSize = 60;
            $('results').innerHTML = search();
            scheduleCovers();
        }
        if (e.target.id === 'seek') {
            dragging = true;
            $('passed').style.width = e.target.value / 10 + '%';
            $('now').textContent = Core.clock((status.ms * e.target.value) / 1000);
        }
        if (e.target.id === 'offRange') {
            var offKey = active || status.id;
            setSongOffset(offKey, +e.target.value);
            if ($('offReadVal')) $('offReadVal').textContent = fmtOffset(songOffset(offKey));
            position();
        }
        if (e.target.className === 'eqSlider') {
            var band = +e.target.getAttribute('data-band'),
                val = +e.target.value;
            pref.eq.on = true;
            pref.eq.preset = -1;
            pref.eq.bands[band] = val;
            if ($('eqv' + band)) $('eqv' + band).textContent = (val > 0 ? '+' + val : val) + ' dB';
            send('eq', { on: true, bands: pref.eq.bands });
        }
    });
    document.addEventListener('change', function (e) {
        if (e.target.id === 'seek') {
            dragging = false;
            send('seek', { value: Math.round((status.ms * e.target.value) / 1000) });
        }
        if (e.target.id === 'offRange') showOffsetPanel(active || status.id);
        if (e.target.className === 'eqSlider') save();
    });
    document.addEventListener('touchstart', function () {
        if ($('words')) wordHold = Date.now() + 3500;
    });
    document.addEventListener('touchcancel', function () {
        dragging = false;
    });
    $('main').addEventListener('scroll', scheduleCovers);
    $('panel').addEventListener('scroll', scheduleCovers);
    window.addEventListener('resize', size);
    $('searchBtn').innerHTML = icon('search');
    $('settingsBtn').innerHTML = icon('settings');
    window.Lite = { receive: receive };
    render(true);
    send('ready');
})();
