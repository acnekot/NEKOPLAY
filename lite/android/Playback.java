package cc.catsuki.nekoplay.lite;

import android.app.*;
import android.content.*;
import android.database.Cursor;
import android.graphics.*;
import android.media.*;
import android.media.audiofx.Equalizer;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore.Audio.Media;
import android.util.Base64;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;

public final class Playback extends Service {
    public final class Local extends Binder {
        Playback service() { return Playback.this; }
    }
    @Override
    public IBinder onBind(Intent i) {
        return new Local();
    }
    Main ui;
    boolean loaded;
    private final Handler loop = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final LinkedHashMap<String, JSONObject> songs = new LinkedHashMap<>();
    private final ArrayList<String> queue = new ArrayList<>();
    private final ArrayList<String> previous = new ArrayList<>();
    private final HashMap<String, String> paths = new HashMap<>();
    private final HashMap<String, DavItem> davMap = new HashMap<>();
    private SharedPreferences prefs;
    private MediaPlayer engine;
    private Equalizer eq;
    private boolean eqOn, prevDirect;
    private final int[] eqBands = new int[10];
    private static final int[] EQ_FREQS = {31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000};
    private MediaSession session;
    private AudioManager sound;
    private String id = "", artId = "";
    private Bitmap artBitmap;
    private int mode, resumeAt;
    private long deadline, lastSaved;
    private boolean prepared, playing, resumeOnGain, scanning, destroyed;
    private static final class DavItem {
        final String url, href, user, pass, ext;
        DavItem(String url, String href, String user, String pass, String ext) {
            this.url = url;
            this.href = href;
            this.user = user;
            this.pass = pass;
            this.ext = ext;
        }
    }
    private final Runnable timer = () -> {
        deadline = 0;
        pause();
    };
    private final Runnable poll = new Runnable() {
        public void run() {
            if ((playing || deadline > 0) && ui != null && ui.visible()) tick();
            if (playing && SystemClock.elapsedRealtime() - lastSaved >= 5000) remember();
            loop.postDelayed(this, playing && ui != null && ui.visible() ? 350 : 1000);
        }
    };
    private final BroadcastReceiver unplugged = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            pause();
        }
    };
    private final AudioManager.OnAudioFocusChangeListener focus = change -> {
        if (change == AudioManager.AUDIOFOCUS_GAIN) {
            if (engine != null) engine.setVolume(1, 1);
            if (resumeOnGain) resume();
        } else if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) {
            if (engine != null) engine.setVolume(.2f, .2f);
        } else {
            boolean restart = playing && change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT;
            pause();
            resumeOnGain = restart;
        }
    };
    static JSONObject obj(Object... kv) {
        JSONObject o = new JSONObject();
        try {
            for (int i = 0; i < kv.length; i += 2)
                o.put((String)kv[i], kv[i + 1]);
        } catch (JSONException e) {
            throw new IllegalArgumentException(e);
        }
        return o;
    }
    void message(String s) {
        if (ui != null) ui.emit(obj("type", "message", "text", s));
    }
    @Override
    public void onCreate() {
        super.onCreate();
        prefs = getSharedPreferences("lite", MODE_PRIVATE);
        mode = prefs.getInt("mode", 0);
        sound = (AudioManager)getSystemService(AUDIO_SERVICE);
        session = new MediaSession(this, "NEKOPLAY Lite");
        session.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS | MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);
        session.setCallback(new MediaSession.Callback() {
            @Override
            public void onPlay() {
                resume();
            }
            @Override
            public void onPause() {
                pause();
            }
            @Override
            public void onStop() {
                pause();
                stopForeground(true);
                stopSelf();
            }
            @Override
            public void onSkipToNext() {
                step(1, false);
            }
            @Override
            public void onSkipToPrevious() {
                step(-1, false);
            }
            @Override
            public void onSeekTo(long p) {
                seek((int)p);
            }
        });
        IntentFilter f = new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
        if (Build.VERSION.SDK_INT >= 33)
            registerReceiver(unplugged, f, RECEIVER_NOT_EXPORTED);
        else
            registerReceiver(unplugged, f);
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch =
                new NotificationChannel("music", "音乐播放", NotificationManager.IMPORTANCE_LOW);
            ch.setSound(null, null);
            ((NotificationManager)getSystemService(NOTIFICATION_SERVICE)).createNotificationChannel(ch);
        }
        loop.post(poll);
    }
    void scan() {
        if (scanning) return;
        scanning = true;
        worker.execute(() -> {
            LinkedHashMap<String, JSONObject> all = new LinkedHashMap<>();
            HashMap<String, String> locations = new HashMap<>();
            String[] fields = {Media._ID, Media.TITLE, Media.ARTIST, Media.ALBUM, Media.DURATION, Media.DATA};
            try (Cursor c = getContentResolver().query(Media.EXTERNAL_CONTENT_URI, fields, Media.IS_MUSIC + "!=0",
                                                       null, Media.TITLE + " COLLATE NOCASE ASC")) {
                while (c != null && c.moveToNext()) {
                    String key = c.getString(0), file = c.getString(5);
                    int dot = file == null ? -1 : file.lastIndexOf('.');
                    String ext =
                        (file != null && dot > file.lastIndexOf('/'))
                            ? file.substring(dot + 1).toUpperCase(Locale.ROOT)
                            : "";
                    all.put(key, obj("id", key, "title", c.getString(1), "artist", c.getString(2), "album",
                                     c.getString(3), "ms", c.getLong(4), "format", ext));
                    locations.put(key, file);
                }
            } catch (Exception e) {
                loop.post(() -> {
                    scanning = false;
                    message("无法读取媒体库，请检查音乐权限");
                    publish();
                });
                return;
            }
            loop.post(() -> {
                if (destroyed) return;
                scanning = false;
                songs.clear();
                songs.putAll(all);
                paths.clear();
                paths.putAll(locations);
                if (!loaded) {
                    id = prefs.getString("id", "");
                    resumeAt = prefs.getInt("pos", 0);
                    try {
                        setQueue(new JSONArray(prefs.getString("queue", "[]")));
                    } catch (JSONException ignored) {
                    }
                }
                queue.retainAll(songs.keySet());
                if (!songs.containsKey(id)) {
                    release();
                    id = "";
                    resumeAt = 0;
                    playing = false;
                    stopForeground(true);
                    session.setActive(false);
                }
                if (queue.isEmpty()) queue.addAll(songs.keySet());
                if (!id.isEmpty() && !queue.contains(id)) queue.add(0, id);
                loaded = true;
                publish();
                if (songs.isEmpty()) message("未在系统媒体库中找到音乐");
            });
        });
    }
    void publish() {
        if (ui == null) return;
        ui.emit(obj("type", "library", "platform", "android", "tracks", new JSONArray(songs.values()), "queue",
                    new JSONArray(queue), "prefs", prefs.getString("prefs", "")));
        tick();
    }
    private static Uri uri(String key) {
        return ContentUris.withAppendedId(Media.EXTERNAL_CONTENT_URI, Long.parseLong(key));
    }
    private Bitmap decodeBounded(byte[] raw, int maxSide) {
        if (raw == null || raw.length < 8) return null;
        BitmapFactory.Options opt = new BitmapFactory.Options();
        opt.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(raw, 0, raw.length, opt);
        if (opt.outWidth <= 0 || opt.outHeight <= 0) return null;
        opt.inSampleSize = 1;
        while (Math.max(opt.outWidth, opt.outHeight) / opt.inSampleSize > maxSide)
            opt.inSampleSize *= 2;
        opt.inJustDecodeBounds = false;
        return BitmapFactory.decodeByteArray(raw, 0, raw.length, opt);
    }
    private Bitmap coverBitmapFor(String key, String filePath, int maxSide) {
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            if (key.startsWith("dav:")) {
                if (filePath != null && new File(filePath).isFile())
                    r.setDataSource(filePath);
                else
                    return null;
            } else {
                r.setDataSource(this, uri(key));
            }
            byte[] jpg = r.getEmbeddedPicture();
            Bitmap b = decodeBounded(jpg, maxSide);
            if (b != null) return b;
        } catch (Exception ignored) {
        } finally {
            try {
                r.release();
            } catch (Exception ignored) {
            }
        }
        if (filePath != null) {
            File dir = new File(filePath).getParentFile();
            if (dir != null) {
                String[] names = {"cover.jpg", "folder.jpg", "cover.png", "folder.png", "front.jpg"};
                for (String name : names) {
                    File sidecar = new File(dir, name);
                    if (sidecar.isFile() && sidecar.length() >= 8 && sidecar.length() <= 8 * 1024 * 1024) {
                        try (FileInputStream in = new FileInputStream(sidecar)) {
                            byte[] raw = new byte[(int)sidecar.length()];
                            new DataInputStream(in).readFully(raw);
                            Bitmap b = decodeBounded(raw, maxSide);
                            if (b != null) return b;
                        } catch (Exception ignored) {
                        }
                    }
                }
            }
        }
        return null;
    }
    private String encodeJpeg(Bitmap b) {
        if (b == null) return "";
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        b.compress(Bitmap.CompressFormat.JPEG, 82, out);
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
    }
    private void thumbnail(String key) {
        if (!songs.containsKey(key)) return;
        String file = paths.get(key);
        worker.execute(() -> {
            Bitmap b = coverBitmapFor(key, file, 160);
            String cover = encodeJpeg(b);
            if (b != null) b.recycle();
            loop.post(() -> {
                if (ui != null) ui.emit(obj("type", "thumb", "id", key, "cover", cover));
            });
        });
    }
    void refreshDetail() {
        if (!id.isEmpty()) detail(id);
    }
    void importLyrics(final String key, Uri uri) {
        if (!songs.containsKey(key)) return;
        worker.execute(() -> {
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                if (in == null) throw new IOException();
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] b = new byte[4096];
                for (int n; (n = in.read(b)) != -1;) {
                    if (out.size() + n > 512 * 1024) throw new IOException();
                    out.write(b, 0, n);
                }
                String value = out.toString("UTF-8");
                if (value.contains("\ufffd")) value = out.toString("GB18030");
                if (!java.util.regex.Pattern.compile("\\[[0-9]{1,3}:[0-9]{1,2}").matcher(value).find())
                    throw new IOException();
                try (OutputStream f = openFileOutput(key + ".lrc", MODE_PRIVATE)) {
                    f.write(value.getBytes("UTF-8"));
                }
                loop.post(() -> {
                    message("已关联歌词");
                    if (!destroyed) detail(key);
                });
            } catch (Exception e) {
                loop.post(() -> message("请选择带时间轴的 LRC 文件，最大 512 KB"));
            }
        });
    }
    private void detail(final String key) {
        if (!songs.containsKey(key)) return;
        String file = paths.get(key);
        worker.execute(() -> {
            String lyric = "", cover = "";
            File own = getFileStreamPath(key + ".lrc");
            if (own.exists() || (file != null && file.lastIndexOf('.') > file.lastIndexOf('/'))) {
                File lrc = own.exists() ? own : new File(file.substring(0, file.lastIndexOf('.')) + ".lrc");
                try (FileInputStream in = new FileInputStream(lrc)) {
                    byte[] data = new byte[(int)Math.min(512 * 1024, lrc.length())];
                    new DataInputStream(in).readFully(data);
                    lyric = new String(data, "UTF-8");
                    if (lyric.contains("\ufffd")) lyric = new String(data, "GB18030");
                } catch (Exception ignored) {
                }
            }
            Bitmap bmp = coverBitmapFor(key, file, 640);
            cover = encodeJpeg(bmp);
            JSONObject reply = obj("type", "detail", "id", key, "cover", cover, "lrc", lyric);
            loop.post(() -> {
                if (destroyed || !id.equals(key)) return;
                artId = key;
                artBitmap = bmp;
                if (ui != null) ui.emit(reply);
                if (engine != null || playing) updateSession();
            });
        });
    }
    private void setQueue(JSONArray values) {
        LinkedHashSet<String> valid = new LinkedHashSet<>();
        for (int i = 0; i < values.length(); i++)
            if (songs.containsKey(values.optString(i))) valid.add(values.optString(i));
        queue.clear();
        queue.addAll(valid);
        previous.clear();
    }
    void handle(String a, JSONObject data) {
        int n = data.optInt("value");
        switch (a) {
        case "save":
            prefs.edit().putString("prefs", data.optString("value")).apply();
            return;
        case "play":
        case "queue":
            JSONArray arr = data.optJSONArray("ids");
            if (arr == null) return;
            setQueue(arr);
            prefs.edit().putString("queue", new JSONArray(queue).toString()).apply();
            if (a.equals("play")) open(data.optInt("index"), 0);
            break;
        case "thumb":
            thumbnail(data.optString("id"));
            return;
        case "detail":
            detail(data.optString("id"));
            return;
        case "toggle":
            if (playing)
                pause();
            else
                resume();
            break;
        case "next":
            step(1, false);
            break;
        case "prev":
            step(-1, false);
            break;
        case "seek":
            seek(n);
            break;
        case "mode":
            mode = Math.max(0, Math.min(2, n));
            prefs.edit().putInt("mode", mode).apply();
            previous.clear();
            break;
        case "sleep":
            loop.removeCallbacks(timer);
            deadline = 0;
            if (n > 0 && n <= 180) {
                deadline = SystemClock.elapsedRealtime() + n * 60000L;
                loop.postDelayed(timer, n * 60000L);
            }
            break;
        case "prevDirect":
            prevDirect = data.optBoolean("value", false);
            return;
        case "eq":
            eqOn = data.optBoolean("on", false);
            JSONArray bs = data.optJSONArray("bands");
            if (bs != null && bs.length() == 10) {
                for (int i = 0; i < 10; i++)
                    eqBands[i] = Math.max(-12, Math.min(12, bs.optInt(i, 0)));
            }
            applyEq();
            return;
        case "davList": {
            String url = data.optString("url");
            String user = data.optString("user");
            String pass = data.optString("pass");
            String path = data.optString("path");
            worker.execute(() -> {
                try {
                    JSONObject res = WebDav.list(url, path, user, pass);
                    loop.post(() -> {
                        if (ui != null) ui.emit(res);
                    });
                } catch (Exception e) {
                    loop.post(() -> {
                        if (ui != null)
                            ui.emit(obj("type", "davList", "path", path, "entries", new JSONArray(), "error",
                                        "连接 WebDAV 失败: " + e.getMessage()));
                    });
                }
            });
            return;
        }
        case "davPlay": {
            String url = data.optString("url");
            String user = data.optString("user");
            String pass = data.optString("pass");
            JSONArray items = data.optJSONArray("items");
            int idx = data.optInt("index", 0);
            if (items == null || items.length() == 0) return;
            JSONArray trackObjs = new JSONArray();
            queue.clear();
            previous.clear();
            for (int i = 0; i < items.length(); i++) {
                JSONObject it = items.optJSONObject(i);
                if (it == null) continue;
                String href = it.optString("href");
                String key = "dav:" + WebDav.hash(url + "|" + href);
                String fmt = it.optString("format", "AUDIO");
                JSONObject songObj = obj("id", key, "title", it.optString("title", it.optString("name")), "artist",
                                         it.optString("artist", "WebDAV"), "album", "WebDAV", "ms", 0, "format", fmt);
                songs.put(key, songObj);
                davMap.put(key, new DavItem(url, href, user, pass, fmt.toLowerCase(Locale.ROOT)));
                File cached = davCacheFile(key, fmt.toLowerCase(Locale.ROOT));
                paths.put(key, cached.getPath());
                queue.add(key);
                trackObjs.put(songObj);
            }
            if (ui != null) ui.emit(obj("type", "davQueue", "tracks", trackObjs));
            if (!queue.isEmpty()) open(Math.max(0, Math.min(idx, queue.size() - 1)), 0);
            return;
        }
        }
        tick();
    }
    private File davCacheFile(String key, String ext) {
        File dir = new File(getCacheDir(), "webdav");
        return new File(dir, key.substring(4) + "." + (ext.isEmpty() ? "bin" : ext));
    }
    private void releaseEq() {
        if (eq != null) {
            try {
                eq.release();
            } catch (Exception ignored) {
            }
            eq = null;
        }
    }
    private void attachEq() {
        releaseEq();
        if (engine == null) return;
        try {
            eq = new Equalizer(0, engine.getAudioSessionId());
            applyEq();
        } catch (Exception ignored) {
            eq = null;
        }
    }
    private void applyEq() {
        if (eq == null) return;
        try {
            eq.setEnabled(eqOn);
            if (!eqOn) return;
            short[] range = eq.getBandLevelRange();
            short minLvl = range[0], maxLvl = range[1];
            short bands = eq.getNumberOfBands();
            for (short b = 0; b < bands; b++) {
                int hz = eq.getCenterFreq(b) / 1000;
                int best = 0;
                double bestDiff = Double.MAX_VALUE;
                for (int k = 0; k < EQ_FREQS.length; k++) {
                    double diff = Math.abs(Math.log(Math.max(1, hz)) - Math.log(EQ_FREQS[k]));
                    if (diff < bestDiff) {
                        bestDiff = diff;
                        best = k;
                    }
                }
                int mb = eqBands[best] * 100;
                short clamped = (short)Math.max(minLvl, Math.min(maxLvl, mb));
                eq.setBandLevel(b, clamped);
            }
        } catch (Exception ignored) {
        }
    }
    private void step(int d, boolean ended) {
        if (d < 0 && !ended && !prevDirect && position() > 3000) {
            seek(0);
            tick();
            return;
        }
        int size = queue.size(), i = queue.indexOf(id);
        if (size == 0) return;
        if (mode == 2 && size > 1) {
            if (d < 0 && !previous.isEmpty())
                i = queue.indexOf(previous.remove(previous.size() - 1));
            else {
                previous.add(id);
                if (previous.size() > 100) previous.remove(0);
                i = (i + 1 + (int)(Math.random() * (size - 1))) % size;
            }
        } else if (!(ended && mode == 1))
            i = (i + size + d) % size;
        open(Math.max(i, 0), 0);
    }
    private void release() {
        releaseEq();
        if (engine != null) {
            engine.release();
            engine = null;
        }
        prepared = false;
    }
    private void open(int i, int position) {
        if (i < 0 || i >= queue.size()) return;
        release();
        id = queue.get(i);
        if (!id.equals(artId)) {
            artId = "";
            artBitmap = null;
        }
        resumeAt = position;
        playing = true;
        resumeOnGain = false;
        if (id.startsWith("dav:")) {
            final String targetId = id;
            final DavItem item = davMap.get(targetId);
            if (item == null) {
                failed();
                return;
            }
            if (ui != null && ui.visible()) startService(new Intent(this, Playback.class));
            updateSession();
            tick();
            worker.execute(() -> {
                File dir = new File(getCacheDir(), "webdav");
                File dest = davCacheFile(targetId, item.ext);
                boolean ok = dest.isFile() && dest.length() > 0;
                if (!ok) {
                    ok = WebDav.download(item.url, item.href, item.user, item.pass, dest, 128L * 1024 * 1024);
                    if (ok) WebDav.pruneCache(dir, 256L * 1024 * 1024);
                }
                if (ok) {
                    int dot = item.href.lastIndexOf('.');
                    if (dot > item.href.lastIndexOf('/')) {
                        String lrcHref = item.href.substring(0, dot) + ".lrc";
                        File lrcDest = new File(dest.getPath().substring(0, dest.getPath().lastIndexOf('.')) + ".lrc");
                        if (!lrcDest.isFile())
                            WebDav.download(item.url, lrcHref, item.user, item.pass, lrcDest, 512 * 1024);
                    }
                }
                final boolean readyFile = ok;
                loop.post(() -> {
                    if (destroyed || !targetId.equals(id)) return;
                    if (!readyFile) {
                        failed();
                        return;
                    }
                    startEngine(dest.getPath());
                    detail(targetId);
                });
            });
            return;
        }
        startEngine(null);
    }
    private void startEngine(String localFilePath) {
        try {
            if (ui != null && ui.visible()) startService(new Intent(this, Playback.class));
            updateSession();
            engine = new MediaPlayer();
            engine.setAudioAttributes(new AudioAttributes.Builder()
                                          .setUsage(AudioAttributes.USAGE_MEDIA)
                                          .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                                          .build());
            engine.setWakeMode(this, PowerManager.PARTIAL_WAKE_LOCK);
            engine.setOnPreparedListener(p -> {
                if (p != engine) return;
                prepared = true;
                attachEq();
                if (resumeAt > 0) p.seekTo(resumeAt);
                if (playing) resume();
            });
            engine.setOnCompletionListener(p -> {
                if (p == engine) step(1, true);
            });
            engine.setOnErrorListener((p, what, extra) -> {
                if (p == engine) failed();
                return true;
            });
            if (localFilePath != null)
                engine.setDataSource(localFilePath);
            else
                engine.setDataSource(this, uri(id));
            engine.prepareAsync();
            tick();
        } catch (Exception e) {
            failed();
        }
    }
    private void failed() {
        release();
        playing = false;
        resumeAt = 0;
        stopForeground(true);
        session.setActive(false);
        sound.abandonAudioFocus(focus);
        stopSelf();
        tick();
        message("无法播放这首歌，请检查文件或系统解码支持");
    }
    private void resume() {
        resumeOnGain = false;
        if (engine == null) {
            open(queue.indexOf(id), resumeAt);
            return;
        }
        playing = true;
        updateSession();
        if (!prepared) return;
        if (sound.requestAudioFocus(focus, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN) !=
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            pause();
            message("暂时无法获得音频焦点");
            return;
        }
        engine.setVolume(1, 1);
        engine.start();
        updateSession();
        tick();
    }
    private void pause() {
        resumeOnGain = false;
        if (prepared && playing) engine.pause();
        playing = false;
        remember();
        updateSession();
        tick();
    }
    private void seek(int ms) {
        resumeAt = Math.max(0, ms);
        if (prepared) engine.seekTo(Math.min(resumeAt, engine.getDuration()));
        if (engine != null) updateSession();
    }
    private int position() { return prepared ? engine.getCurrentPosition() : resumeAt; }
    void remember() {
        if (!loaded) return;
        lastSaved = SystemClock.elapsedRealtime();
        prefs.edit().putString("id", id).putInt("pos", position()).apply();
    }
    void tick() {
        if (ui == null) return;
        JSONObject song = songs.get(id);
        ui.emit(obj("type", "status", "id", id, "pos", position(), "playing", playing, "mode", mode, "ms",
                    prepared       ? engine.getDuration()
                    : song == null ? 0
                                   : song.optInt("ms"),
                    "sleep", Math.max(0L, deadline - SystemClock.elapsedRealtime())));
    }
    private PendingIntent control(String action, boolean foreground) {
        Intent intent = new Intent(this, Playback.class).setAction(action);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT |
                    (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
        if (foreground && Build.VERSION.SDK_INT >= 26)
            return PendingIntent.getForegroundService(this, 0, intent, flags);
        return PendingIntent.getService(this, 0, intent, flags);
    }
    private void updateSession() {
        JSONObject t = songs.get(id);
        if (t == null) return;
        session.setActive(true);
        MediaMetadata.Builder meta = new MediaMetadata.Builder()
                                         .putString(MediaMetadata.METADATA_KEY_TITLE, t.optString("title"))
                                         .putString(MediaMetadata.METADATA_KEY_ARTIST, t.optString("artist"))
                                         .putString(MediaMetadata.METADATA_KEY_ALBUM, t.optString("album"))
                                         .putLong(MediaMetadata.METADATA_KEY_DURATION, t.optLong("ms"));
        Bitmap art = id.equals(artId) ? artBitmap : null;
        if (art != null) meta.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, art);
        session.setMetadata(meta.build());
        session.setPlaybackState(
            new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE |
                            PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_SKIP_TO_NEXT |
                            PlaybackState.ACTION_SKIP_TO_PREVIOUS | PlaybackState.ACTION_SEEK_TO)
                .setState(playing ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED, position(),
                          playing ? 1 : 0)
                .build());
        Notification.Builder b =
            Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, "music") : new Notification.Builder(this);
        Notification notification =
            b.setContentTitle(t.optString("title"))
                .setContentText(t.optString("artist"))
                .setLargeIcon(art)
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setContentIntent(PendingIntent.getActivity(
                    this, 1, new Intent(this, Main.class),
                    Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0))
                .setDeleteIntent(control("dismiss", false))
                .addAction(android.R.drawable.ic_media_previous, "上一首", control("prev", !playing))
                .addAction(playing ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play,
                           playing ? "暂停" : "播放", control("toggle", !playing))
                .addAction(android.R.drawable.ic_media_next, "下一首", control("next", !playing))
                .setStyle(new Notification.MediaStyle()
                              .setMediaSession(session.getSessionToken())
                              .setShowActionsInCompactView(0, 1, 2))
                .build();
        if (playing)
            startForeground(31, notification);
        else {
            stopForeground(false);
            ((NotificationManager)getSystemService(NOTIFICATION_SERVICE)).notify(31, notification);
        }
    }
    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && intent.getAction() != null) {
            if ("dismiss".equals(intent.getAction())) {
                pause();
                stopForeground(true);
                session.setActive(false);
                stopSelf();
            } else
                handle(intent.getAction(), new JSONObject());
        }
        return START_NOT_STICKY;
    }
    @Override
    public void onDestroy() {
        destroyed = true;
        remember();
        worker.shutdownNow();
        loop.removeCallbacksAndMessages(null);
        unregisterReceiver(unplugged);
        release();
        session.release();
        sound.abandonAudioFocus(focus);
        stopForeground(true);
        super.onDestroy();
    }
}
