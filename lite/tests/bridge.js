// Only loaded in the test build. No fixture or mock bridge ships in the APK / IPA.
(function () {
    'use strict';
    var tracks = [
        {
            id: '1',
            title: 'Midnight Frequency',
            artist: 'Kuroi',
            album: 'NekoLab',
            ms: 242000,
            format: 'FLAC'
        },
        { id: '2', title: '静かな夜の散歩道', artist: '弥生', album: '夜の景色', ms: 194000, format: 'MP3' },
        { id: '3', title: '远处的信号', artist: '森野', album: '初夏', ms: 252000, format: 'WAV' },
        {
            id: '4',
            title: 'Between Two Stations',
            artist: 'Kuroi',
            album: 'NekoLab',
            ms: 300000,
            format: 'MP3'
        },
        { id: '5', title: '<b> & "test"', artist: '歌手', album: '专辑', ms: 300000, format: 'MP3' }
    ];
    if (location.hash) tracks[4].title = 'Dawn in Color';
    window.fixture = {
        tracks: tracks,
        queue: [],
        state: { type: 'status', id: '', pos: 0, ms: 0, mode: 0, playing: false, sleep: 0 }
    };
    var f = window.fixture,
        st = f.state;
    function status() {
        Lite.receive(JSON.parse(JSON.stringify(st)));
    }
    window.Neko = {
        post: function (s) {
            var cmd = JSON.parse(s);
            if (cmd.action === 'ready') {
                Lite.receive({ type: 'library', tracks: tracks, queue: [], platform: 'android' });
                status();
            }
            if (cmd.action === 'detail')
                Lite.receive({
                    type: 'detail',
                    id: cmd.id,
                    lrc: '[00:01.00]第一行\n[00:31]第二行\n[00:31]Line Two Translation\n[00:44]第三行'
                });
            if (cmd.action === 'theme') {
                f.lightTheme = cmd.light;
                f.themeName = cmd.theme;
            }
            if (cmd.action === 'prevDirect') f.prevDirect = cmd.value;
            if (cmd.action === 'eq') f.eq = { on: cmd.on, bands: cmd.bands };
            if (cmd.action === 'davList') {
                Lite.receive({
                    type: 'davList',
                    path: cmd.path || '/dav/',
                    error: '',
                    entries: [
                        { name: 'Albums', href: '/dav/Albums/', dir: true },
                        {
                            name: 'Kuroi - Signal.flac',
                            href: '/dav/Kuroi%20-%20Signal.flac',
                            dir: false,
                            title: 'Signal',
                            artist: 'Kuroi',
                            format: 'FLAC'
                        }
                    ]
                });
            }
            if (cmd.action === 'davPlay') {
                var davTrack = {
                    id: 'dav:signal',
                    title: 'Signal',
                    artist: 'Kuroi',
                    album: 'WebDAV',
                    format: 'FLAC',
                    ms: 210000
                };
                f.queue = [davTrack.id];
                Lite.receive({ type: 'davQueue', tracks: [davTrack] });
                st.id = davTrack.id;
                st.playing = true;
                st.ms = davTrack.ms;
                st.pos = 12000;
                status();
            }
            if (cmd.action === 'save') f.pref = JSON.parse(cmd.value);
            if (cmd.action === 'mode') {
                st.mode = cmd.value;
                status();
            }
            if (cmd.action === 'queue' || cmd.action === 'play') f.queue = cmd.ids;
            if (cmd.action === 'play') {
                st.id = f.queue[cmd.index];
                st.playing = true;
                st.ms = tracks[+st.id - 1].ms;
                st.pos = 32100;
                status();
            }
            if (cmd.action === 'seek') {
                st.pos = cmd.value;
                status();
            }
            if (cmd.action === 'toggle') {
                st.playing = !st.playing;
                status();
            }
            if (cmd.action === 'sleep') {
                st.sleep = cmd.value * 60000;
                status();
            }
        }
    };
})();
