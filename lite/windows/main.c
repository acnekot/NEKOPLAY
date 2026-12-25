#define UNICODE
#define _UNICODE
#define COBJMACROS
#include <windows.h>
#include <windowsx.h>
#include <commdlg.h>
#include <shlobj.h>
#include <shellapi.h>

#include <stdio.h>
#include <time.h>
#include "audio.h"
#include "cover.h"
#include "desklyric.h"
#include "lyrics.h"
#include "meta.h"
#include "webdav.h"

enum {
    HOME,
    LIBRARY,
    SEARCH,
    WEBDAV,
    EQ,
    FAVORITES,
    RECENT,
    LIST,
    PLAYER,
    PAGES,
    FILES,
    FOLDER,
    SAVE,
    SKIN,
    SLEEP,
    BACK,
    TOGGLE,
    PREV,
    NEXT,
    LIKE,
    MODE,
    SEEKBAR,
    VOLUME,
    UP,
    DOWN,
    PICK,
    LINE,
    QUEUE,
    REMOVE,
    MUTE,
    DESK,
    DESKLOCK,
    EQTOGGLE,
    EQPRESET,
    EQBAND,
    DAVCONNECT,
    DAVUP,
    DAVITEM,
    SPACING,
    PREVMODE,
    OFFSETBTN
};
typedef struct {
    wchar_t path[MAX_PATH], title[MAX_PATH], artist[MAX_PATH], album[MAX_PATH];
    int liked;
} Track;
typedef struct {
    RECT rect;
    int action, index;
} Hit;
#define LIMIT 16384
#define COUNT(a) ((int)(sizeof(a) / sizeof((a)[0])))
static Track *tracks;
static int capacity, count, indexNow = -1, playing, loaded, mode, volume = 85, savedVolume = 85, dark, offset, screen,
                            prior, queryScroll, sleepStep, draggingAction, draggingIndex, spacing, prevDirect;
static int lastDrawSec = -1, lastDrawLyric = -2, lastDrawPx = -1;
static int eqOn, eqPreset, eqBands[10];
static const wchar_t *eqPresetNames[] = {L"默认", L"流行", L"摇滚", L"人声", L"古典", L"电子", L"低音", L"爵士", L"高音"};
static const int eqPresetVals[9][10] = {
    {0, 0, 0, 0, 0, 0, 0, 0, 0, 0},     {-1, 1, 3, 4, 3, 0, -1, -1, 0, 1}, {5, 4, 2, -1, -2, -1, 2, 4, 5, 5},
    {-3, -2, -1, 1, 4, 5, 4, 2, 0, -1}, {4, 3, 2, 1, -1, -1, 0, 2, 3, 4},  {5, 4, 1, 0, -2, 2, 1, 1, 4, 5},
    {7, 6, 5, 3, 1, 0, 0, 0, 0, 0},     {3, 2, 1, 2, -1, -1, 0, 1, 2, 3},  {0, 0, 0, 0, 0, 1, 3, 5, 6, 7}};
static const wchar_t *eqBandLabels[10] = {L"31", L"62", L"125", L"250", L"500", L"1k", L"2k", L"4k", L"8k", L"16k"};
static const wchar_t *spacingNames[4] = {L"留白: 紧凑", L"留白: 稍松", L"留白: 适中", L"留白: 宽松"};
static DavEntry davItems[512];
static int davCount, davScroll;
static wchar_t davUrl[320], davUser[128], davPass[128], davCurPath[512];
static RECT dragRect;
static int sortedPaths[LIMIT];
static int order[LIMIT], visible[LIMIT], recent[100], shuffleHist[100], visibleCount, orderCount, recentCount,
    shuffleCount;
static float duration, position;
static DWORD sleepEnd, toastUntil;
static wchar_t folder[MAX_PATH], config[MAX_PATH], query[150], toastText[160], *lyricText;
static HWND win, search, davUrlEdit, davUserEdit, davPassEdit;
static Hit hit[160];
static int hitCount, width, height, sidebar, hover = -1;
static HFONT fonts[5];
static HDC dc;
static HBRUSH bgSearch;
static COLORREF base, rail, fg, soft, primary, alt, buttonText;
static Lyrics lyrics;
static const wchar_t *modes[] = {L"列表循环", L"单曲循环", L"随机播放"};
static const wchar_t *sections[] = {L"主页", L"曲库", L"搜索", L"网盘", L"均衡器", L"我喜欢", L"最近播放", L"播放队列"};
static const wchar_t *tags[] = {L"CONTINUE LISTENING", L"LOCAL MUSIC", L"SEARCH",          L"WEBDAV",
                                L"EQUALIZER",          L"FAVORITES",   L"RECENTLY PLAYED", L"PLAY QUEUE"};
static wchar_t *readText(const wchar_t *path, int limit) {
    FILE *f = _wfopen(path, L"rb");
    if (!f) return NULL;
    fseek(f, 0, SEEK_END);
    long size = ftell(f);
    rewind(f);
    if (size <= 0 || size > limit) {
        fclose(f);
        return NULL;
    }
    char *data = calloc(1, size + 3);
    if (!data) {
        fclose(f);
        return NULL;
    }
    size = (long)fread(data, 1, size, f);
    fclose(f);
    if (size >= 2 && !memcmp(data, "\xff\xfe", 2)) {
        memmove(data, data + 2, size);
        return (wchar_t *)data;
    }
    char *p = data + (size >= 3 && !memcmp(data, "\xef\xbb\xbf", 3) ? 3 : 0);
    wchar_t *out = calloc(size + 1, sizeof(wchar_t));
    if (out && !MultiByteToWideChar(CP_UTF8, MB_ERR_INVALID_CHARS, p, -1, out, size + 1))
        MultiByteToWideChar(936, 0, p, -1, out, size + 1);
    free(data);
    return out;
}
static void writeLine(FILE *f, const wchar_t *s) {
    char buf[MAX_PATH * 4];
    int n = WideCharToMultiByte(CP_UTF8, 0, s, -1, buf, sizeof(buf), NULL, NULL);
    if (n > 0) {
        fwrite(buf, 1, n - 1, f);
        fputs("\r\n", f);
    }
}
static int isAudio(const wchar_t *p) {
    const wchar_t *e = wcsrchr(p, L'.');
    return e && (!_wcsicmp(e, L".mp3") || !_wcsicmp(e, L".flac") || !_wcsicmp(e, L".wav"));
}
static int add(const wchar_t *p) {
    if (!isAudio(p) || wcslen(p) >= MAX_PATH) return -1;
    // Search by path while preserving stable track indices for playlists and playback.
    int lo = 0, hi = count;
    while (lo < hi) {
        int mid = lo + (hi - lo) / 2;
        int diff = _wcsicmp(tracks[sortedPaths[mid]].path, p);
        if (diff == 0) return sortedPaths[mid];
        if (diff < 0)
            lo = mid + 1;
        else
            hi = mid;
    }
    if (count >= LIMIT) return -1;
    if (count == capacity) {
        int next = capacity ? capacity * 2 : 128;
        Track *a = realloc(tracks, next * sizeof(Track));
        if (!a) return -1;
        tracks = a;
        capacity = next;
    }
    Track *t = tracks + count;
    memset(t, 0, sizeof(*t));
    wcscpy(t->path, p);
    readAudioMeta(p, t->title, t->artist, t->album, MAX_PATH);
    if (!*t->title || !*t->artist) {
        wchar_t fallback[MAX_PATH];
        const wchar_t *name = wcsrchr(p, L'\\');
        lstrcpynW(fallback, name ? name + 1 : p, MAX_PATH);
        wchar_t *dot = wcsrchr(fallback, L'.');
        if (dot) *dot = 0;
        wchar_t *sep = wcsstr(fallback, L" - ");
        if (sep && sep[3]) {
            *sep = 0;
            if (!*t->artist) lstrcpynW(t->artist, fallback, MAX_PATH);
            if (!*t->title) lstrcpynW(t->title, sep + 3, MAX_PATH);
        } else {
            if (!*t->title) lstrcpynW(t->title, fallback, MAX_PATH);
            if (!*t->artist) wcscpy(t->artist, L"本地音乐");
        }
    }
    if (lo < count) memmove(sortedPaths + lo + 1, sortedPaths + lo, (count - lo) * sizeof(int));
    sortedPaths[lo] = count;
    return count++;
}
static void scanFolder(const wchar_t *path) {
    if (wcslen(path) + 3 >= MAX_PATH) return;
    wchar_t child[MAX_PATH];
    wsprintfW(child, L"%s\\*", path);
    WIN32_FIND_DATAW data;
    HANDLE it = FindFirstFileW(child, &data);
    if (it == INVALID_HANDLE_VALUE) return;
    do {
        if (data.cFileName[0] == L'.' || (data.dwFileAttributes & FILE_ATTRIBUTE_REPARSE_POINT)) continue;
        if (wcslen(path) + wcslen(data.cFileName) + 2 >= MAX_PATH) continue;
        wsprintfW(child, L"%s\\%s", path, data.cFileName);
        if (data.dwFileAttributes & FILE_ATTRIBUTE_DIRECTORY)
            scanFolder(child);
        else
            add(child);
    } while (count < LIMIT && FindNextFileW(it, &data));
    FindClose(it);
}
static void loadList(const wchar_t *path, int type) {
    wchar_t *buf = readText(path, 16 * 1024 * 1024);
    if (!buf) return;
    wchar_t root[MAX_PATH];
    lstrcpynW(root, path, MAX_PATH);
    wchar_t *slash = wcsrchr(root, L'\\');
    if (slash) slash[1] = 0;
    for (wchar_t *s = buf; s && *s;) {
        wchar_t *next = wcspbrk(s, L"\r\n");
        if (next) *next++ = 0;
        if (*s && *s != L'#' && wcslen(s) < MAX_PATH) {
            wchar_t item[MAX_PATH];
            int i = -1;
            if (s[1] == L':' || *s == L'\\')
                i = add(s);
            else if (wcslen(root) + wcslen(s) < MAX_PATH) {
                wcscpy(item, root);
                wcscat(item, s);
                i = add(item);
            }
            if (i >= 0) {
                if (type == FAVORITES) tracks[i].liked = 1;
                if (type == RECENT && recentCount < 100) recent[recentCount++] = i;
                if (type == LIST && orderCount < LIMIT) order[orderCount++] = i;
            }
        }
        s = next;
    }
    free(buf);
}
static void saveList(const wchar_t *path, int type) {
    if (wcslen(path) + 5 >= MAX_PATH) return;
    wchar_t tmp[MAX_PATH];
    wsprintfW(tmp, L"%s.tmp", path);
    FILE *f = _wfopen(tmp, L"wb");
    if (!f) return;
    fputs("#EXTM3U\r\n", f);
    int n = type == LIST ? orderCount : type == RECENT ? recentCount : type == SAVE ? visibleCount : count;
    for (int j = 0; j < n; j++) {
        int i = type == LIST ? order[j] : type == RECENT ? recent[j] : type == SAVE ? visible[j] : j;
        if (type != FAVORITES || tracks[i].liked) writeLine(f, tracks[i].path);
    }
    int failed = ferror(f);
    if (fclose(f) == 0 && !failed) MoveFileExW(tmp, path, MOVEFILE_REPLACE_EXISTING | MOVEFILE_WRITE_THROUGH);
}
static wchar_t *local(const wchar_t *name) {
    static wchar_t path[MAX_PATH];
    wsprintfW(path, L"%s\\%s", folder, name);
    return path;
}
static void saveInt(const wchar_t *key, int n) {
    wchar_t buf[32];
    wsprintfW(buf, L"%d", n);
    WritePrivateProfileStringW(L"lite", key, buf, config);
}
static int setting(const wchar_t *key, int fallback) {
    return GetPrivateProfileIntW(L"lite", key, fallback, config);
}
static void trackOffsetKey(const wchar_t *path, wchar_t out[20]) {
    unsigned long long h = 1469598103934665603ULL;
    for (const wchar_t *p = path; *p; p++) {
        h ^= (unsigned short)*p;
        h *= 1099511628211ULL;
    }
    wsprintfW(out, L"o%08X%08X", (unsigned)(h >> 32), (unsigned)(h & 0xffffffffU));
}
static void loadSongOffset(const wchar_t *path) {
    if (!*folder || !path || !*path) {
        offset = 0;
        return;
    }
    wchar_t k[20];
    trackOffsetKey(path, k);
    offset = max(-10000, min(10000, (int)GetPrivateProfileIntW(L"offsets", k, 0, config)));
}
static void saveSongOffset(void) {
    if (!*folder || indexNow < 0 || indexNow >= count) return;
    wchar_t k[20], v[20];
    trackOffsetKey(tracks[indexNow].path, k);
    wsprintfW(v, L"%d", offset);
    WritePrivateProfileStringW(L"offsets", k, offset ? v : NULL, config);
}
static void persist(void) {
    if (!*folder) return;
    saveList(local(L"music.m3u8"), LIBRARY);
    saveList(local(L"favorites.m3u8"), FAVORITES);
    saveList(local(L"recent.m3u8"), RECENT);
    saveList(local(L"queue.m3u8"), LIST);
    saveInt(L"track", indexNow);
    saveInt(L"seconds", (int)position);
    saveInt(L"mode", mode);
    saveInt(L"volume", volume);
    saveInt(L"dark", dark);
    saveInt(L"spacing", spacing);
    saveInt(L"prevDirect", prevDirect);
    saveSongOffset();
    saveInt(L"deskOn", deskOn);
    saveInt(L"deskLocked", deskLocked);
    saveInt(L"deskX", deskX);
    saveInt(L"deskY", deskY);
    saveInt(L"eqOn", eqOn);
    saveInt(L"eqPreset", eqPreset);
    for (int i = 0; i < 10; i++) {
        wchar_t k[16];
        wsprintfW(k, L"eq%d", i);
        saveInt(k, eqBands[i]);
    }
    WritePrivateProfileStringW(L"webdav", L"url", davUrl, config);
    WritePrivateProfileStringW(L"webdav", L"user", davUser, config);
    WritePrivateProfileStringW(L"webdav", L"pass", davPass, config);
}
static void restore(void) {
    if (FAILED(SHGetFolderPathW(NULL, CSIDL_APPDATA | CSIDL_FLAG_CREATE, NULL, SHGFP_TYPE_CURRENT, folder)) ||
        wcslen(folder) > MAX_PATH - 38) {
        *folder = 0;
        return;
    }
    wcscat(folder, L"\\NEKOPLAY Lite");
    CreateDirectoryW(folder, NULL);
    wcscpy(config, local(L"settings.ini"));
    loadList(local(L"music.m3u8"), LIBRARY);
    loadList(local(L"favorites.m3u8"), FAVORITES);
    loadList(local(L"recent.m3u8"), RECENT);
    loadList(local(L"queue.m3u8"), LIST);
    if (!count && !setting(L"scanned", 0)) {
        wchar_t musicDir[MAX_PATH];
        if (SUCCEEDED(SHGetFolderPathW(NULL, CSIDL_MYMUSIC, NULL, SHGFP_TYPE_CURRENT, musicDir)))
            scanFolder(musicDir);
        saveInt(L"scanned", 1);
    }
    mode = (int)((unsigned)setting(L"mode", 0) % 3);
    dark = !!setting(L"dark", 0);
    spacing = (int)((unsigned)setting(L"spacing", 0) % 4);
    prevDirect = !!setting(L"prevDirect", 0);
    volume = setting(L"volume", 85);
    if (volume < 0 || volume > 100) volume = 85;
    deskOn = !!setting(L"deskOn", 0);
    deskLocked = !!setting(L"deskLocked", 0);
    deskX = setting(L"deskX", -1);
    deskY = setting(L"deskY", -1);
    eqOn = !!setting(L"eqOn", 0);
    eqPreset = setting(L"eqPreset", 0);
    if (eqPreset < 0 || eqPreset >= COUNT(eqPresetNames)) eqPreset = 0;
    for (int i = 0; i < 10; i++) {
        wchar_t k[16];
        wsprintfW(k, L"eq%d", i);
        eqBands[i] = max(-12, min(12, setting(k, 0)));
    }
    GetPrivateProfileStringW(L"webdav", L"url", L"", davUrl, COUNT(davUrl), config);
    GetPrivateProfileStringW(L"webdav", L"user", L"", davUser, COUNT(davUser), config);
    GetPrivateProfileStringW(L"webdav", L"pass", L"", davPass, COUNT(davPass), config);
    int i = setting(L"track", -1);
    indexNow = (i >= 0 && i < count) ? i : -1;
    position = (float)setting(L"seconds", 0);
}
static int contains(const wchar_t *s, const wchar_t *term) {
    int n = (int)wcslen(term), remaining = (int)wcslen(s);
    for (; remaining >= n; s++, remaining--)
        if (CompareStringW(LOCALE_USER_DEFAULT, NORM_IGNORECASE, s, n, term, n) == CSTR_EQUAL) return 1;
    return 0;
}
static void refresh(void) {
    int n = screen == LIST ? orderCount : screen == RECENT ? recentCount : count;
    visibleCount = 0;
    for (int j = 0; j < n; j++) {
        int i = screen == LIST ? order[j] : screen == RECENT ? recent[j] : j;
        if (screen == FAVORITES && !tracks[i].liked) continue;
        if (screen == SEARCH && *query && !contains(tracks[i].title, query) && !contains(tracks[i].artist, query) &&
            !contains(tracks[i].album, query))
            continue;
        visible[visibleCount++] = i;
    }
    if (queryScroll >= visibleCount) queryScroll = visibleCount - 1;
    if (queryScroll < 0) queryScroll = 0;
}
static void redraw(void) {
    InvalidateRect(win, NULL, FALSE);
}
static void showToast(const wchar_t *msg) {
    lstrcpynW(toastText, msg, COUNT(toastText));
    toastUntil = GetTickCount() + 2600;
    if (!toastUntil) toastUntil = 1;
    redraw();
}
static void layoutEdits(void) {
    int x = sidebar + 30, w = max(200, width - x - 30);
    if (search) MoveWindow(search, x, 56, max(120, w - 216), 34, TRUE);
    if (davUrlEdit && davUserEdit && davPassEdit) {
        int uw = max(140, w - 340);
        MoveWindow(davUrlEdit, x, 56, uw, 30, TRUE);
        MoveWindow(davUserEdit, x + uw + 8, 56, 100, 30, TRUE);
        MoveWindow(davPassEdit, x + uw + 116, 56, 100, 30, TRUE);
    }
}
static void go(int page) {
    if (page == PLAYER && indexNow < 0) {
        if (count)
            page = LIBRARY;
        else
            return;
    }
    if (page == PLAYER && screen != PLAYER) prior = screen;
    screen = page;
    queryScroll = 0;
    hover = -1;
    layoutEdits();
    ShowWindow(search, page == SEARCH ? SW_SHOW : SW_HIDE);
    int showDav = page == WEBDAV;
    ShowWindow(davUrlEdit, showDav ? SW_SHOW : SW_HIDE);
    ShowWindow(davUserEdit, showDav ? SW_SHOW : SW_HIDE);
    ShowWindow(davPassEdit, showDav ? SW_SHOW : SW_HIDE);
    SetFocus(page == SEARCH ? search : page == WEBDAV ? davUrlEdit : win);
    refresh();
    redraw();
}
static void syncDeskLyric(void) {
    if (!deskOn) return;
    if (indexNow < 0) {
        deskUpdate(L"NEKOPLAY Lite", L"", primary);
        return;
    }
    int l = lyricAt(&lyrics, (int)(position * 1000) + offset);
    if (l >= 0 && l < lyrics.count && *lyrics.lines[l].text)
        deskUpdate(lyrics.lines[l].text, lyrics.lines[l].sub, primary);
    else
        deskUpdate(tracks[indexNow].title, tracks[indexNow].artist, primary);
}
static void play(int i, int resume) {
    if (i < 0 || i >= count) return;
    float start = resume ? position : 0;
    indexNow = i;
    playing = 0;
    position = duration = 0;
    Track *t = tracks + i;
    loadSongOffset(t->path);
    loaded = audioLoad(t->path);
    lyrics.count = 0;
    free(lyricText);
    lyricText = NULL;
    loadCover(t->path);
    wchar_t lrc[MAX_PATH + 5];
    wcscpy(lrc, t->path);
    wcscpy(wcsrchr(lrc, L'.'), L".lrc");
    lyricText = readText(lrc, 512 * 1024);
    if (lyricText) parseLyrics(&lyrics, lyricText);
    if (loaded) {
        duration = audioDuration();
        if (start > 0 && start < duration) {
            audioSeek(start);
            position = start;
        }
        if (!resume) {
            int j = 0;
            while (j < recentCount && recent[j] != i)
                j++;
            if (j == recentCount && recentCount < 100) recentCount++;
            if (j >= 100) j = 99;
            for (; j > 0; j--)
                recent[j] = recent[j - 1];
            recent[0] = i;
            audioPlay(1);
            playing = 1;
        }
        SetWindowTextW(win, t->title);
    } else if (!resume)
        MessageBoxW(win, L"文件不存在，或者音频格式无法解码。", L"NEKOPLAY Lite", MB_OK | MB_ICONWARNING);
    refresh();
    syncDeskLyric();
    redraw();
}
static void seek(float seconds) {
    if (!loaded) return;
    position = max(0, min(seconds, duration));
    audioSeek(position);
    redraw();
}
static void choose(int i) {
    // Aligned with NEKOPLAY 0.8.6: clicking the active track toggles pause/resume.
    if (i == indexNow && loaded) {
        playing = !playing;
        audioPlay(playing);
        redraw();
        return;
    }
    if (screen != LIST && screen != PLAYER) {
        memcpy(order, visible, visibleCount * sizeof(int));
        orderCount = visibleCount;
    }
    play(i, 0);
}
static void step(int d, int ended) {
    if (!count) return;
    if (d < 0 && !ended && !prevDirect && loaded && position > 3.0f) {
        seek(0.0f);
        return;
    }
    if (!orderCount) {
        for (int i = 0; i < count; i++)
            order[i] = i;
        orderCount = count;
    }
    int j = 0;
    while (j < orderCount && order[j] != indexNow)
        j++;
    if (j >= orderCount)
        j = 0;
    else if (mode == 2 && orderCount > 1) {
        if (d < 0 && shuffleCount > 0) {
            int prevTrack = shuffleHist[--shuffleCount];
            j = 0;
            while (j < orderCount && order[j] != prevTrack)
                j++;
            if (j >= orderCount) j = 0;
        } else {
            if (indexNow >= 0) {
                if (shuffleCount >= COUNT(shuffleHist)) {
                    memmove(shuffleHist, shuffleHist + 1, (COUNT(shuffleHist) - 1) * sizeof(int));
                    shuffleCount = COUNT(shuffleHist) - 1;
                }
                shuffleHist[shuffleCount++] = indexNow;
            }
            j = (j + 1 + rand() % (orderCount - 1)) % orderCount;
        }
    } else if (!(ended && mode == 1))
        j = (j + d + orderCount) % orderCount;
    play(order[j], 0);
}
static void openPath(const wchar_t *s) {
    DWORD attr = GetFileAttributesW(s);
    if (attr == INVALID_FILE_ATTRIBUTES || (attr & FILE_ATTRIBUTE_REPARSE_POINT)) return;
    if (attr & FILE_ATTRIBUTE_DIRECTORY) {
        scanFolder(s);
        go(LIBRARY);
        return;
    }
    const wchar_t *ext = wcsrchr(s, L'.');
    if (ext && (!_wcsicmp(ext, L".m3u8") || !_wcsicmp(ext, L".m3u"))) {
        orderCount = 0;
        loadList(s, LIST);
        go(LIST);
    } else {
        int i = add(s);
        go(LIBRARY);
        if (i >= 0) choose(i);
    }
}
static void browse(int action) {
    wchar_t path[MAX_PATH] = {0};
    if (action == FOLDER) {
        BROWSEINFOW b = {0};
        b.hwndOwner = win;
        b.lpszTitle = L"选择音乐目录";
        b.ulFlags = BIF_RETURNONLYFSDIRS | BIF_NEWDIALOGSTYLE;
        LPITEMIDLIST pidl = SHBrowseForFolderW(&b);
        if (pidl) {
            if (SHGetPathFromIDListW(pidl, path)) openPath(path);
            CoTaskMemFree(pidl);
        }
        return;
    }
    OPENFILENAMEW dlg = {0};
    dlg.lStructSize = sizeof(dlg);
    dlg.hwndOwner = win;
    dlg.lpstrFile = path;
    dlg.nMaxFile = MAX_PATH;
    dlg.Flags = OFN_EXPLORER | OFN_NOCHANGEDIR;
    if (action == SAVE) {
        dlg.lpstrFilter = L"M3U8\0*.m3u8\0";
        dlg.lpstrDefExt = L"m3u8";
        dlg.Flags |= OFN_OVERWRITEPROMPT;
        if (GetSaveFileNameW(&dlg)) {
            saveList(path, SAVE);
            showToast(L"已导出 M3U8 歌单");
        }
    } else {
        dlg.lpstrFilter = L"本地音乐和歌单\0*.mp3;*.flac;*.wav;*.m3u8;*.m3u\0";
        dlg.Flags |= OFN_FILEMUSTEXIST;
        if (GetOpenFileNameW(&dlg)) openPath(path);
    }
}
static void palette(void) {
    base = dark ? RGB(35, 40, 48) : RGB(223, 236, 239);
    rail = dark ? RGB(27, 31, 37) : RGB(203, 223, 230);
    fg = dark ? RGB(235, 240, 249) : RGB(16, 24, 34);
    soft = dark ? RGB(160, 171, 189) : RGB(73, 89, 101);
    primary = dark ? RGB(145, 173, 221) : RGB(29, 73, 222);
    alt = dark ? RGB(53, 61, 73) : RGB(194, 213, 221);
    buttonText = dark ? RGB(22, 29, 42) : RGB(255, 255, 255);
    if (bgSearch) DeleteObject(bgSearch);
    bgSearch = CreateSolidBrush(base);
    if (search) InvalidateRect(search, NULL, TRUE);
    if (davUrlEdit) InvalidateRect(davUrlEdit, NULL, TRUE);
    if (davUserEdit) InvalidateRect(davUserEdit, NULL, TRUE);
    if (davPassEdit) InvalidateRect(davPassEdit, NULL, TRUE);
}
static void rect(int x, int y, int w, int h, COLORREF c) {
    RECT r = {x, y, x + w, y + h};
    SetDCBrushColor(dc, c);
    FillRect(dc, &r, (HBRUSH)GetStockObject(DC_BRUSH));
}
static void text(const wchar_t *s, int x, int y, int w, int h, int size, COLORREF color, int center) {
    RECT r = {x, y, x + w, y + h};
    SelectObject(dc, fonts[size]);
    SetTextColor(dc, color);
    DrawTextW(dc, s, -1, &r,
              DT_SINGLELINE | DT_VCENTER | DT_END_ELLIPSIS | DT_NOPREFIX | (center ? DT_CENTER : DT_LEFT));
}
static void registerHit(int x, int y, int w, int h, int action, int i) {
    if (hitCount < COUNT(hit)) hit[hitCount++] = (Hit){{x, y, x + w, y + h}, action, i};
}
static void btn(const wchar_t *label, int x, int y, int w, int h, int action, int highlight) {
    int over = hitCount == hover;
    rect(x, y, w, h, highlight ? primary : over ? alt : rail);
    text(label, x + 3, y, w - 6, h, 1, highlight ? buttonText : over ? primary : fg, 1);
    registerHit(x, y, w, h, action, 0);
}
static void circle(int x, int y, int n, COLORREF color) {
    SelectObject(dc, GetStockObject(NULL_PEN));
    SelectObject(dc, GetStockObject(DC_BRUSH));
    SetDCBrushColor(dc, color);
    Ellipse(dc, x, y, x + n, y + n);
}
static void cover(int i, int x, int y, int n) {
    if (i >= 0 && i == indexNow && drawCover(dc, x, y, n)) return;
    COLORREF colors[] = {RGB(255, 78, 112), RGB(25, 189, 166), RGB(253, 195, 44), RGB(63, 103, 234)};
    rect(x, y, n, n, RGB(25, 36, 60));
    if (n >= 95)
        for (int j = 1; j < 8; j++) {
            rect(x + n * j / 8, y, 1, n, RGB(32, 46, 76));
            rect(x, y + n * j / 8, n, 1, RGB(32, 46, 76));
        }
    circle(x + n * 22 / 100, y + n * 22 / 100, n * 56 / 100, colors[(unsigned)i % 4]);
    circle(x + n * 4 / 10, y + n * 4 / 10, n * 2 / 10, RGB(23, 29, 45));
    circle(x + n * 48 / 100, y + n * 48 / 100, n * 5 / 100 + 1, RGB(246, 245, 236));
    if (n >= 95) text(L"NEKO  /  LITE", x + 7, y + n - 23, n - 13, 20, 0, RGB(234, 239, 249), 0);
}
static void badge(const wchar_t *s, int x, int y, int w) {
    rect(x, y, w, 19, fg);
    text(s, x + 6, y, w - 12, 19, 0, base, 0);
}
static void clockText(float t, wchar_t *out) {
    int s = (int)t;
    wsprintfW(out, L"%02d:%02d", s / 60, s % 60);
}
static void progress(int x, int y, int w) {
    wchar_t label[40];
    clockText(position, label);
    text(label, x, y, w / 2, 20, 0, primary, 0);
    clockText(duration, label);
    text(label, x + w - 49, y, 49, 20, 0, soft, 1);
    rect(x, y + 25, w, 4, alt);
    if (duration > 0) rect(x, y + 25, (int)(w * min(1, position / duration)), 4, primary);
    registerHit(x, y + 15, w, 26, SEEKBAR, 0);
}
static void sidebarView(void) {
    rect(0, 0, sidebar, height, rail);
    text(L"NEKOPLAY", 16, 9, sidebar - 20, 32, 3, fg, 0);
    text(L"LITE  0.8.6", 18, 39, 110, 15, 0, primary, 0);
    for (int i = 0; i < 8; i++) {
        int y = 60 + i * 36 + (i >= 5 ? 26 : 0);
        if (i == 5) badge(L"PLAYLISTS", 16, y - 22, 81);
        int chosen = i == screen;
        if (chosen || hover == hitCount) rect(0, y, sidebar, 35, chosen ? primary : alt);
        if (i >= 5)
            cover(i - 5, 14, y + 5, 25);
        else {
            wchar_t num[4];
            wsprintfW(num, L"0%d", i + 1);
            text(num, 16, y, 28, 35, 0, chosen ? buttonText : soft, 0);
        }
        text(sections[i], 48, y, sidebar - 50, 35, 1, chosen ? buttonText : fg, 0);
        registerHit(0, y, sidebar, 35, i, 0);
    }
    if (height > 580) btn(L"+   添加目录", 10, height - 194, sidebar - 20, 30, FOLDER, 0);
    if (height > 540) btn(spacingNames[spacing], 10, height - 158, sidebar - 20, 30, SPACING, 0);
    btn(dark ? L"浅色主题" : L"深色主题", 10, height - 120, sidebar - 20, 30, SKIN, 0);
}
static void bottom(void) {
    int y = height - 80, c = width / 2;
    rect(0, y, width, 80, rail);
    cover(indexNow >= 0 ? indexNow : 0, 14, y + 13, 54);
    text(indexNow >= 0 ? tracks[indexNow].title : L"NEKOPLAY Lite", 78, y + 15, max(60, c - 242), 26, 1, fg, 0);
    text(indexNow >= 0 ? tracks[indexNow].artist : L"打开本地音乐", 78, y + 41, max(60, c - 242), 19, 0, soft, 0);
    registerHit(10, y + 5, max(80, c - 170), 70, indexNow >= 0 ? PLAYER : FILES, 0);
    btn(modes[mode], c - 156, y + 7, 74, 35, MODE, 0);
    btn(L"上一首", c - 80, y + 7, 54, 35, PREV, 0);
    btn(playing ? L"暂停" : L"播放", c - 24, y + 7, 50, 35, TOGGLE, 1);
    btn(L"下一首", c + 28, y + 7, 54, 35, NEXT, 0);
    wchar_t sleepBuf[32];
    if (sleepEnd) {
        long rem = (long)(sleepEnd - GetTickCount());
        int mins = rem > 0 ? (int)((rem + 59999) / 60000) : 1;
        wsprintfW(sleepBuf, L"定时 %dm", mins);
    } else
        wcscpy(sleepBuf, L"定时");
    btn(sleepBuf, c + 84, y + 7, 72, 35, SLEEP, sleepEnd != 0);
    progress(c - 156, y + 41, 312);
    int p = width - 224;
    btn(indexNow >= 0 && tracks[indexNow].liked ? L"已喜欢" : L"喜欢", p, y + 11, 56, 32, LIKE,
        indexNow >= 0 && tracks[indexNow].liked);
    btn(deskLocked ? L"锁词" : L"桌词", p + 58, y + 11, 48, 32, DESK, deskOn);
    btn(screen == PLAYER ? L"收起" : L"歌词", p + 108, y + 11, 48, 32, screen == PLAYER ? BACK : PLAYER,
        screen == PLAYER);
    btn(L"队列", p + 158, y + 11, 52, 32, LIST, screen == LIST);
    text(volume ? L"音量" : L"静音", p + 4, y + 46, 40, 20, 0, volume ? soft : primary, 0);
    registerHit(p + 2, y + 44, 42, 22, MUTE, 0);
    rect(p + 46, y + 54, 152, 4, alt);
    rect(p + 46, y + 54, volume * 152 / 100, 4, primary);
    rect(p + 42 + volume * 152 / 100, y + 50, 9, 12, fg);
    registerHit(p + 46, y + 45, 152, 21, VOLUME, 0);
}
static void eqView(void) {
    int pad = 30 + spacing * 12;
    int x = sidebar + pad, w = width - x - pad;
    badge(L"EQUALIZER", x, 18, 118);
    btn(prevDirect ? L"上一首: 直接切" : L"上一首: >3s回开头", x + w - 266, 12, 138, 32, PREVMODE, prevDirect);
    btn(eqOn ? L"均衡器: 开" : L"均衡器: 关", x + w - 120, 12, 120, 32, EQTOGGLE, eqOn);
    text(L"10 段均衡器", x, 50, 260, 36, 3, fg, 0);
    int px = x, pw = min(64, max(48, (w - 48) / 9));
    for (int i = 0; i < COUNT(eqPresetNames); i++) {
        btn(eqPresetNames[i], px, 96, pw, 30, EQPRESET, (i == 0 && !eqOn) || (eqOn && eqPreset == i));
        hit[hitCount - 1].index = i;
        px += pw + 6;
    }
    int top = 148, barH = max(130, min(220, height - 300)), colW = max(46, min(72, w / 10));
    for (int i = 0; i < 10; i++) {
        int cx = x + i * colW + colW / 2;
        wchar_t db[12];
        wsprintfW(db, eqBands[i] > 0 ? L"+%d" : L"%d", eqBands[i]);
        text(db, cx - 22, top, 44, 20, 0, eqOn ? primary : soft, 1);
        int ty = top + 26;
        rect(cx - 2, ty, 4, barH, alt);
        int midY = ty + barH / 2;
        rect(cx - 8, midY, 16, 1, soft);
        int knobY = ty + (12 - eqBands[i]) * barH / 24;
        if (knobY < midY)
            rect(cx - 2, knobY, 4, midY - knobY, eqOn ? primary : soft);
        else
            rect(cx - 2, midY, 4, knobY - midY, eqOn ? primary : soft);
        rect(cx - 10, knobY - 5, 20, 10, eqOn ? fg : soft);
        registerHit(cx - 20, ty, 40, barH, EQBAND, i);
        text(eqBandLabels[i], cx - 24, ty + barH + 8, 48, 20, 0, soft, 1);
    }
    text(L"频率与 9 组预设对齐 NEKOPLAY 0.8.6；快捷键 Ctrl+Q 队列、D 桌词、Ctrl+D 锁词、滚轮悬停音量条调音量。", x,
         height - 122, w, 26, 0, soft, 0);
}
static void davView(void) {
    int x = sidebar + 30, w = width - x - 30;
    badge(L"WEBDAV", x, 18, 94);
    text(davCurPath[0] ? davCurPath : L"输入 WebDAV 地址、用户名和密码后点击连接", x + 106, 18, w - 216, 22, 0, soft, 0);
    btn(L"上级目录", x + w - 98, 12, 98, 30, DAVUP, 0);
    btn(L"连接", x + w - 108, 56, 108, 30, DAVCONNECT, 1);
    text(L"地址 (http://...)", x, 88, 180, 18, 0, soft, 0);
    if (!davCount) {
        text(L"尚未列出网盘内容（支持 HTTP / HTTPS WebDAV，自动缓存播放并拉取同名 .lrc）", x, 126, w, 34, 1, soft, 0);
        return;
    }
    int y = 114, n = max(1, (height - y - 124) / 48);
    if (davScroll > max(0, davCount - n)) davScroll = max(0, davCount - n);
    for (int j = davScroll; j < davCount && j < davScroll + n; j++, y += 48) {
        wchar_t wname[256];
        davUtf8ToWide(davItems[j].name, wname, 256);
        if (hitCount == hover) rect(x - 5, y, w + 10, 46, rail);
        badge(davItems[j].isDir ? L"DIR" : L"AUDIO", x, y + 13, 52);
        text(wname, x + 64, y + 6, w - 76, 34, 2, davItems[j].isDir ? primary : fg, 0);
        registerHit(x, y, w, 46, DAVITEM, j);
    }
    wchar_t b[64];
    wsprintfW(b, L"%d - %d    /    %d", davScroll + 1, min(davScroll + n, davCount), davCount);
    text(b, x, height - 120, w - 160, 32, 0, soft, 0);
    btn(L"上一页", x + w - 144, height - 120, 68, 30, UP, 0);
    hit[hitCount - 1].index = n;
    btn(L"下一页", x + w - 68, height - 120, 68, 30, DOWN, 0);
    hit[hitCount - 1].index = n;
}
static int davAudioExt(const char *name) {
    const char *dot = strrchr(name, '.');
    return dot && (!_stricmp(dot, ".mp3") || !_stricmp(dot, ".flac") || !_stricmp(dot, ".wav"));
}
static void davLoadDir(const wchar_t *relPath) {
    GetWindowTextW(davUrlEdit, davUrl, COUNT(davUrl));
    GetWindowTextW(davUserEdit, davUser, COUNT(davUser));
    GetWindowTextW(davPassEdit, davPass, COUNT(davPass));
    if (!davUrl[0]) {
        showToast(L"请先输入 WebDAV 地址");
        return;
    }
    DavEntry raw[512];
    int n = davListWin(davUrl, relPath, davUser, davPass, raw, 512);
    if (n < 0) {
        showToast(L"连接 WebDAV 失败，请检查地址与账号");
        return;
    }
    davCount = 0;
    davScroll = 0;
    for (int pass = 0; pass < 2; pass++) {
        for (int i = 0; i < n && davCount < 512; i++) {
            if (pass == 0 && raw[i].isDir)
                davItems[davCount++] = raw[i];
            else if (pass == 1 && !raw[i].isDir && davAudioExt(raw[i].name))
                davItems[davCount++] = raw[i];
        }
    }
    if (relPath && relPath[0])
        lstrcpynW(davCurPath, relPath, COUNT(davCurPath));
    else {
        wchar_t host[256] = {0}, bp[512] = {0};
        INTERNET_PORT port = 80;
        int https = 0;
        if (davParseUrl(davUrl, host, 256, &port, bp, 512, &https)) lstrcpynW(davCurPath, bp, COUNT(davCurPath));
    }
    persist();
    wchar_t msg[64];
    wsprintfW(msg, L"已加载 %d 项网盘内容", davCount);
    showToast(msg);
}
static void davOpenItem(int idx) {
    if (idx < 0 || idx >= davCount) return;
    DavEntry *e = davItems + idx;
    if (e->isDir) {
        wchar_t wp[512];
        davUtf8ToWide(e->href, wp, 512);
        davLoadDir(wp);
        return;
    }
    if (!*folder) return;
    wchar_t cacheDir[MAX_PATH];
    _snwprintf(cacheDir, MAX_PATH, L"%s\\cache", folder);
    cacheDir[MAX_PATH - 1] = 0;
    CreateDirectoryW(cacheDir, NULL);
    wchar_t wname[200];
    davUtf8ToWide(e->name, wname, 200);
    for (wchar_t *c = wname; *c; c++)
        if (*c == L'\\' || *c == L'/' || *c == L':' || *c == L'*' || *c == L'?' || *c == L'"' || *c == L'<' ||
            *c == L'>' || *c == L'|')
            *c = L'_';
    wchar_t dest[MAX_PATH];
    _snwprintf(dest, MAX_PATH, L"%s\\%s", cacheDir, wname);
    dest[MAX_PATH - 1] = 0;
    if (GetFileAttributesW(dest) == INVALID_FILE_ATTRIBUTES) {
        showToast(L"正在缓存网盘歌曲...");
        UpdateWindow(win);
        if (!davDownloadWin(davUrl, e->href, davUser, davPass, dest, 128 * 1024 * 1024)) {
            showToast(L"下载网盘音频失败");
            return;
        }
    }
    char lrcHref[512];
    strncpy(lrcHref, e->href, sizeof(lrcHref) - 1);
    lrcHref[sizeof(lrcHref) - 1] = 0;
    char *dot = strrchr(lrcHref, '.');
    if (dot && (size_t)(dot - lrcHref) + 5 < sizeof(lrcHref)) {
        strcpy(dot, ".lrc");
        wchar_t lrcDest[MAX_PATH];
        lstrcpynW(lrcDest, dest, MAX_PATH);
        wchar_t *wdot = wcsrchr(lrcDest, L'.');
        if (wdot && GetFileAttributesW(lrcDest) != INVALID_FILE_ATTRIBUTES) {
            wcscpy(wdot, L".lrc");
            if (GetFileAttributesW(lrcDest) == INVALID_FILE_ATTRIBUTES)
                davDownloadWin(davUrl, lrcHref, davUser, davPass, lrcDest, 512 * 1024);
        }
    }
    int tid = add(dest);
    if (tid >= 0) {
        order[0] = tid;
        orderCount = 1;
        play(tid, 0);
    }
}
static void collectionView(void) {
    int pad = 30 + spacing * 12;
    int x = sidebar + pad, w = width - x - pad;
    wchar_t b[90];
    badge(tags[screen], x, 18, screen == HOME ? 155 : 146);
    btn(L"打开文件", x + w - 191, 12, 88, 31, FILES, 0);
    btn(L"添加目录", x + w - 96, 12, 96, 31, FOLDER, 0);
    if (!count && screen != SEARCH) {
        cover(0, x, 69, 130);
        text(L"本地音乐", x + 154, 77, w - 160, 44, 4, fg, 0);
        text(L"拖入音乐、目录或 M3U8 歌单", x + 154, 123, w - 160, 31, 1, soft, 0);
        text(L"MP3   /   FLAC   /   WAV   /   LRC", x + 154, 159, w - 160, 22, 0, soft, 0);
        btn(L"选择音乐目录", x, 226, w - 119, 46, FOLDER, 1);
        btn(L"打开文件", x + w - 110, 226, 110, 46, FILES, 0);
        return;
    }
    int y = 115;
    if (screen == HOME) {
        int i = indexNow >= 0 ? indexNow : 0;
        cover(i, x, 56, 112);
        registerHit(x, 56, w, 112, indexNow >= 0 ? PLAYER : PICK, i);
        text(tracks[i].title, x + 130, 63, w - 130, 38, 4, fg, 0);
        wchar_t sub[MAX_PATH * 2];
        if (*tracks[i].album)
            wsprintfW(sub, L"%s / %s", tracks[i].artist, tracks[i].album);
        else
            lstrcpynW(sub, tracks[i].artist, COUNT(sub));
        text(sub, x + 130, 103, w - 130, 25, 1, soft, 0);
        progress(x + 130, 130, w - 130);
        btn(playing ? L"暂停" : L"播放", x, 180, w - 108, 42, TOGGLE, 1);
        btn(L"打开队列", x + w - 100, 180, 100, 42, LIST, 0);
        int likedCount = 0;
        for (int k = 0; k < count; k++)
            if (tracks[k].liked) likedCount++;
        int cardW = (w - 24) / 4;
        const wchar_t *statNames[] = {L"本地音乐", L"我喜欢", L"最近播放", L"播放队列"};
        int statVals[] = {count, likedCount, recentCount, orderCount ? orderCount : count};
        int statPages[] = {LIBRARY, FAVORITES, RECENT, LIST};
        for (int k = 0; k < 4; k++) {
            int cx = x + k * (cardW + 8);
            rect(cx, 234, cardW, 56, hover == hitCount ? alt : rail);
            text(statNames[k], cx + 10, 240, cardW - 20, 18, 0, soft, 0);
            wsprintfW(b, L"%02d 首", statVals[k]);
            text(b, cx + 10, 258, cardW - 20, 28, 2, fg, 0);
            registerHit(cx, 234, cardW, 56, statPages[k], 0);
        }
        badge(L"LOCAL COLLECTION", x, 304, 148);
        y = 332;
    } else {
        if (screen != SEARCH)
            text(sections[screen], x, 52, w - 215, 43, 3, fg, 0);
        else if (!IsWindowVisible(search))
            ShowWindow(search, SW_SHOW);
        btn(L"播放全部", x + w - 204, 55, 94, 36, QUEUE, 1);
        btn(L"导出歌单", x + w - 103, 55, 103, 36, SAVE, 0);
    }
    if (!visibleCount) {
        text(L"暂无歌曲", x, y, w, 42, 2, soft, 0);
        return;
    }
    int rowH = 54 + (width > 940 ? spacing * 4 : 0);
    int n = max(1, (height - y - 124) / rowH);
    if (queryScroll > max(0, visibleCount - n)) queryScroll = max(0, visibleCount - n);
    for (int j = queryScroll; j < visibleCount && j < queryScroll + n; j++, y += rowH) {
        int i = visible[j];
        if (i == indexNow || hitCount == hover) rect(x - 5, y, w + 10, 52, rail);
        if (i == indexNow) rect(x - 5, y, 3, 52, primary);
        cover(i, x, y + 5, 42);
        text(tracks[i].title, x + 54, y + 2, w - 182, 26, 2, i == indexNow ? primary : fg, 0);
        wchar_t meta[MAX_PATH * 2];
        if (*tracks[i].album)
            wsprintfW(meta, L"%s / %s", tracks[i].artist, tracks[i].album);
        else
            lstrcpynW(meta, tracks[i].artist, COUNT(meta));
        text(meta, x + 54, y + 27, w - 182, 20, 0, soft, 0);
        text(wcsrchr(tracks[i].path, L'.') + 1, x + w - 123, y, 50, 52, 0, soft, 1);
        registerHit(x, y, w - 70, 52, PICK, i);
        if (screen == LIST && i != indexNow) {
            btn(L"移除", x + w - 66, y + 10, 66, 32, REMOVE, 0);
            hit[hitCount - 1].index = j;
        } else {
            btn(tracks[i].liked ? L"已喜欢" : L"喜欢", x + w - 66, y + 10, 66, 32, LIKE, tracks[i].liked);
            hit[hitCount - 1].index = i + 1;
        }
    }
    wsprintfW(b, L"%d - %d    /    %d", queryScroll + 1, min(queryScroll + n, visibleCount), visibleCount);
    text(b, x, height - 120, w - 160, 32, 0, soft, 0);
    btn(L"上一页", x + w - 144, height - 120, 68, 30, UP, 0);
    hit[hitCount - 1].index = n;
    btn(L"下一页", x + w - 68, height - 120, 68, 30, DOWN, 0);
    hit[hitCount - 1].index = n;
}
static void playerView(void) {
    int n = min(height - 250, width * 36 / 100), x = (width / 2 - n) / 2, y = (height - 80 - n - 96) / 2;
    btn(L"‹   返回", 16, 12, 82, 32, BACK, 0);
    badge(L"NOW PLAYING", width / 2 - 54, 18, 108);
    btn(dark ? L"浅色" : L"深色", width - 85, 12, 68, 32, SKIN, 0);
    cover(indexNow, x, y, n);
    text(tracks[indexNow].title, x, y + n + 10, n, 36, 3, fg, 0);
    wchar_t sub[MAX_PATH * 2];
    if (*tracks[indexNow].album)
        wsprintfW(sub, L"%s / %s", tracks[indexNow].artist, tracks[indexNow].album);
    else
        lstrcpynW(sub, tracks[indexNow].artist, COUNT(sub));
    text(sub, x, y + n + 46, n, 24, 1, soft, 0);
    const wchar_t *ext = wcsrchr(tracks[indexNow].path, L'.');
    wchar_t spec[96];
    int sr = audioSampleRate(), ch = audioChannels();
    if (sr > 0)
        wsprintfW(spec, L"%s  ·  %d.%d kHz  ·  %dch", ext ? ext + 1 : L"AUDIO", sr / 1000, (sr % 1000) / 100, ch);
    else
        wsprintfW(spec, L"%s  ·  本地音乐", ext ? ext + 1 : L"AUDIO");
    text(spec, x, y + n + 71, n, 20, 0, primary, 0);
    int l = lyricAt(&lyrics, (int)(position * 1000) + offset), mid = (height - 80) / 2;
    int left = width / 2, w = width - left - 30;
    if (lyrics.count) {
        int stepY = 58;
        for (int i = max(0, l - 6); i < lyrics.count && i <= l + 6; i++) {
            int yy = mid + (i - l) * stepY - 28;
            if (yy < 60 || yy > height - 188) continue;
            int active = (i == l);
            if (active) rect(left - 12, yy + 6, 3, lyrics.lines[i].sub ? 42 : 30, primary);
            if (lyrics.lines[i].sub) {
                text(lyrics.lines[i].text, left, yy, w, 30, active ? 3 : 2, active ? fg : soft, 0);
                text(lyrics.lines[i].sub, left, yy + 30, w, 22, 0, active ? primary : soft, 0);
            } else {
                text(lyrics.lines[i].text, left, yy + 4, w, 46, active ? 3 : 2, active ? fg : soft, 0);
            }
            registerHit(left, yy, w, 54, LINE, i);
        }
    } else {
        text(L"暂无歌词", left, mid - 34, w, 38, 3, fg, 0);
        text(L"将同名 LRC 文件放到歌曲旁", left, mid + 12, w, 28, 1, soft, 0);
    }
    wchar_t buf[90];
    int absMs = offset < 0 ? -offset : offset;
    wsprintfW(buf, L"本曲偏移 %s%d.%ds", offset > 0 ? L"+" : offset < 0 ? L"-" : L"", absMs / 1000, (absMs % 1000) / 100);
    text(buf, left, height - 128, 140, 28, 0, soft, 0);
    static const wchar_t *offLabels[5] = {L"-0.5s", L"-0.1s", L"归零", L"+0.1s", L"+0.5s"};
    static const int offVals[5] = {-500, -100, 0, 100, 500};
    for (int k = 0; k < 5; k++) {
        btn(offLabels[k], left + 144 + k * 52, height - 130, 48, 28, OFFSETBTN, 0);
        hit[hitCount - 1].index = offVals[k];
    }
}
static void paint(HWND hwnd) {
    PAINTSTRUCT ps;
    HDC target = BeginPaint(hwnd, &ps);
    dc = CreateCompatibleDC(target);
    HBITMAP buffer = CreateCompatibleBitmap(target, width, height);
    HGDIOBJ orig = SelectObject(dc, buffer);
    SetBkMode(dc, TRANSPARENT);
    rect(0, 0, width, height, base);
    hitCount = 0;
    if (screen == PLAYER && indexNow >= 0)
        playerView();
    else {
        sidebarView();
        if (screen == EQ)
            eqView();
        else if (screen == WEBDAV)
            davView();
        else
            collectionView();
    }
    bottom();
    if (toastUntil && (LONG)(toastUntil - GetTickCount()) > 0 && *toastText) {
        int tw = min(360, width - 80), tx = (width - tw) / 2, ty = height - 126;
        rect(tx, ty, tw, 36, fg);
        text(toastText, tx + 10, ty, tw - 20, 36, 1, base, 1);
    }
    BitBlt(target, 0, 0, width, height, dc, 0, 0, SRCCOPY);
    SelectObject(dc, orig);
    DeleteObject(buffer);
    DeleteDC(dc);
    EndPaint(hwnd, &ps);
}
static int hitAt(int x, int y) {
    POINT p = {x, y};
    for (int i = hitCount - 1; i >= 0; i--)
        if (PtInRect(&hit[i].rect, p)) return i;
    return -1;
}
static void action(int key, int i, float fraction) {
    if (key < PAGES) {
        go(key);
        return;
    }
    switch (key) {
    case FILES:
    case FOLDER:
    case SAVE:
        browse(key);
        break;
    case SKIN:
        dark = !dark;
        palette();
        break;
    case SLEEP: {
        static const int presets[] = {0, 15, 30, 60, 90};
        sleepStep = (sleepStep + 1) % COUNT(presets);
        int mins = presets[sleepStep];
        if (!mins) {
            sleepEnd = 0;
            showToast(L"已关闭定时暂停");
        } else {
            sleepEnd = GetTickCount() + (DWORD)mins * 60000U;
            if (!sleepEnd) sleepEnd = 1;
            wchar_t msg[64];
            wsprintfW(msg, L"将在 %d 分钟后自动暂停", mins);
            showToast(msg);
        }
        break;
    }
    case BACK:
        if (screen == WEBDAV && wcslen(davCurPath) > 1)
            action(DAVUP, 0, 0);
        else
            go(screen == PLAYER ? prior : HOME);
        break;
    case TOGGLE:
        if (!count)
            browse(FILES);
        else if (!loaded) {
            if (indexNow >= 0)
                play(indexNow, 0);
            else if (visibleCount)
                choose(visible[0]);
        } else {
            playing = !playing;
            audioPlay(playing);
        }
        break;
    case PREV:
    case NEXT:
        step(key == PREV ? -1 : 1, 0);
        break;
    case LIKE:
        i = i ? i - 1 : indexNow;
        if (i >= 0 && i < count) {
            tracks[i].liked ^= 1;
            refresh();
            if (*folder) saveList(local(L"favorites.m3u8"), FAVORITES);
        }
        break;
    case REMOVE:
        if (screen == LIST && i >= 0 && i < orderCount && order[i] != indexNow) {
            orderCount--;
            if (i < orderCount) memmove(order + i, order + i + 1, (orderCount - i) * sizeof(int));
            refresh();
        }
        break;
    case MODE:
        mode = (mode + 1) % 3;
        shuffleCount = 0;
        showToast(modes[mode]);
        break;
    case SEEKBAR:
        seek(duration * max(0.f, min(1.f, fraction)));
        break;
    case VOLUME:
        volume = max(0, min(100, (int)(max(0.f, min(1.f, fraction)) * 100 + 0.5f)));
        if (volume > 0) savedVolume = volume;
        audioVolume(volume / 100.f);
        break;
    case MUTE:
        if (volume > 0) {
            savedVolume = volume;
            volume = 0;
        } else {
            volume = savedVolume > 0 ? savedVolume : 85;
        }
        audioVolume(volume / 100.f);
        showToast(volume ? L"已恢复音量" : L"已静音");
        break;
    case UP:
        if (screen == WEBDAV)
            davScroll = max(0, davScroll - i);
        else
            queryScroll = max(0, queryScroll - i);
        break;
    case DOWN:
        if (screen == WEBDAV)
            davScroll = min(max(0, davCount - 1), davScroll + i);
        else
            queryScroll = min(max(0, visibleCount - 1), queryScroll + i);
        break;
    case DESK:
        deskShow(!deskOn);
        syncDeskLyric();
        showToast(deskOn ? L"已开启桌面歌词（拖动移动，Ctrl+D 锁定）" : L"已关闭桌面歌词");
        break;
    case DESKLOCK:
        deskSetLock(!deskLocked);
        showToast(deskLocked ? L"桌面歌词已锁定穿透" : L"桌面歌词已解锁拖动");
        break;
    case EQTOGGLE:
        eqOn = !eqOn;
        audioSetEq(eqOn, eqBands);
        showToast(eqOn ? L"均衡器已开启" : L"均衡器已关闭");
        break;
    case EQPRESET:
        if (i >= 0 && i < COUNT(eqPresetNames)) {
            eqPreset = i;
            eqOn = (i != 0);
            memcpy(eqBands, eqPresetVals[i], sizeof(eqBands));
            audioSetEq(eqOn, eqBands);
            showToast(eqPresetNames[i]);
        }
        break;
    case EQBAND:
        if (i >= 0 && i < 10) {
            eqOn = 1;
            eqPreset = -1;
            eqBands[i] = max(-12, min(12, 12 - (int)(max(0.f, min(1.f, fraction)) * 24.f + 0.5f)));
            audioSetEq(eqOn, eqBands);
        }
        break;
    case SPACING:
        spacing = (spacing + 1) % 4;
        showToast(spacingNames[spacing]);
        break;
    case PREVMODE:
        prevDirect = !prevDirect;
        showToast(prevDirect ? L"上一首将直接切换上一曲" : L"播放超过 3 秒按上一首回到开头");
        break;
    case OFFSETBTN:
        offset = i ? max(-10000, min(10000, offset + i)) : 0;
        saveSongOffset();
        syncDeskLyric();
        break;
    case DAVCONNECT:
        davLoadDir(NULL);
        break;
    case DAVUP: {
        wchar_t up[512];
        lstrcpynW(up, davCurPath, COUNT(up));
        size_t len = wcslen(up);
        while (len > 1 && up[len - 1] == L'/') up[--len] = 0;
        wchar_t *sl = wcsrchr(up, L'/');
        if (sl && sl > up)
            sl[1] = 0;
        else
            wcscpy(up, L"/");
        davLoadDir(up);
        break;
    }
    case DAVITEM:
        davOpenItem(i);
        break;
    case PICK:
        if (i >= 0 && i < count) choose(i);
        break;
    case QUEUE:
        if (visibleCount) choose(visible[0]);
        break;
    case LINE:
        if (i >= 0 && i < lyrics.count) seek((lyrics.lines[i].ms - offset) / 1000.f);
        break;
    }
    redraw();
}
static LRESULT CALLBACK windowProc(HWND w, UINT msg, WPARAM a, LPARAM b) {
    switch (msg) {
    case WM_GETMINMAXINFO:
        ((MINMAXINFO *)b)->ptMinTrackSize = (POINT){790, 520};
        return 0;
    case WM_SIZE:
        if (a != SIZE_MINIMIZED) {
            width = LOWORD(b);
            height = HIWORD(b);
            sidebar = min(222, max(156, width / 5));
            layoutEdits();
        }
        return 0;
    case WM_ERASEBKGND:
        return 1;
    case WM_PAINT:
        paint(w);
        return 0;
    case WM_CTLCOLOREDIT:
        SetTextColor((HDC)a, fg);
        SetBkColor((HDC)a, base);
        return (LRESULT)bgSearch;
    case WM_COMMAND:
        if ((HWND)b == search && HIWORD(a) == EN_CHANGE) {
            GetWindowTextW(search, query, COUNT(query));
            queryScroll = 0;
            refresh();
            redraw();
        }
        return 0;
    case WM_RBUTTONUP: {
        int h = hitAt(GET_X_LPARAM(b), GET_Y_LPARAM(b));
        if (h >= 0 && hit[h].action == DESK) action(DESKLOCK, 0, 0);
        return 0;
    }
    case WM_LBUTTONDOWN: {
        int x = GET_X_LPARAM(b), y = GET_Y_LPARAM(b), h = hitAt(x, y);
        if (h >= 0 && (hit[h].action == SEEKBAR || hit[h].action == VOLUME || hit[h].action == EQBAND)) {
            draggingAction = hit[h].action;
            draggingIndex = hit[h].index;
            dragRect = hit[h].rect;
            SetCapture(w);
            float f = draggingAction == EQBAND
                          ? (float)(y - dragRect.top) / max(1, (int)(dragRect.bottom - dragRect.top))
                          : (float)(x - dragRect.left) / max(1, (int)(dragRect.right - dragRect.left));
            action(draggingAction, draggingIndex, f);
        }
        return 0;
    }
    case WM_CAPTURECHANGED:
        draggingAction = 0;
        return 0;
    case WM_MOUSEMOVE:
    case WM_LBUTTONUP: {
        int x = GET_X_LPARAM(b), y = GET_Y_LPARAM(b);
        if (draggingAction) {
            float f = draggingAction == EQBAND
                          ? (float)(y - dragRect.top) / max(1, (int)(dragRect.bottom - dragRect.top))
                          : (float)(x - dragRect.left) / max(1, (int)(dragRect.right - dragRect.left));
            action(draggingAction, draggingIndex, f);
            if (msg == WM_LBUTTONUP) {
                draggingAction = 0;
                ReleaseCapture();
            }
            return 0;
        }
        int h = hitAt(x, y);
        if (hover != h) {
            hover = h;
            redraw();
        }
        if (h >= 0) {
            Hit t = hit[h];
            SetCursor(LoadCursorW(NULL, IDC_HAND));
            if (msg == WM_LBUTTONUP) {
                float f = t.action == EQBAND ? (float)(y - t.rect.top) / max(1, (int)(t.rect.bottom - t.rect.top))
                                             : (float)(x - t.rect.left) / max(1, (int)(t.rect.right - t.rect.left));
                action(t.action, t.index, f);
            }
        }
        return 0;
    }
    case WM_MOUSEWHEEL: {
        POINT pt = {GET_X_LPARAM(b), GET_Y_LPARAM(b)};
        ScreenToClient(w, &pt);
        int h = hitAt(pt.x, pt.y);
        if (h >= 0 && hit[h].action == VOLUME) {
            int delta = GET_WHEEL_DELTA_WPARAM(a) > 0 ? 5 : -5;
            volume = max(0, min(100, volume + delta));
            if (volume > 0) savedVolume = volume;
            audioVolume(volume / 100.f);
            redraw();
            return 0;
        }
        action(GET_WHEEL_DELTA_WPARAM(a) > 0 ? UP : DOWN, 3, 0);
        return 0;
    }
    case WM_DROPFILES: {
        HDROP drop = (HDROP)a;
        wchar_t path[MAX_PATH];
        UINT n = DragQueryFileW(drop, 0xffffffff, NULL, 0);
        for (UINT j = 0; j < n; j++)
            if (DragQueryFileW(drop, j, NULL, 0) < MAX_PATH && DragQueryFileW(drop, j, path, MAX_PATH)) {
                if (n > 1 && isAudio(path)) {
                    add(path);
                } else
                    openPath(path);
            }
        if (n > 1) go(LIBRARY);
        DragFinish(drop);
        return 0;
    }
    case WM_APPCOMMAND:
        switch (GET_APPCOMMAND_LPARAM(b)) {
        case APPCOMMAND_MEDIA_PLAY_PAUSE:
            action(TOGGLE, 0, 0);
            return TRUE;
        case APPCOMMAND_MEDIA_NEXTTRACK:
            step(1, 0);
            return TRUE;
        case APPCOMMAND_MEDIA_PREVIOUSTRACK:
            step(-1, 0);
            return TRUE;
        }
        break;
    case WM_KEYDOWN:
        if (a == VK_SPACE)
            action(TOGGLE, 0, 0);
        else if (a == VK_ESCAPE)
            action(BACK, 0, 0);
        else if (a == VK_LEFT || a == VK_RIGHT)
            seek(position + (a == VK_LEFT ? -5 : 5));
        else if (a == VK_UP || a == VK_PRIOR)
            action(UP, a == VK_PRIOR ? 8 : 1, 0);
        else if (a == VK_DOWN || a == VK_NEXT)
            action(DOWN, a == VK_NEXT ? 8 : 1, 0);
        else if (a == 'M')
            action(MUTE, 0, 0);
        else if (a == 'L')
            go(screen == PLAYER ? prior : PLAYER);
        else if (a == 'D')
            action(GetKeyState(VK_CONTROL) < 0 ? DESKLOCK : DESK, 0, 0);
        else if (a == VK_OEM_4 || a == VK_OEM_6) {
            offset = max(-10000, min(10000, offset + (a == VK_OEM_4 ? -100 : 100)));
            saveSongOffset();
            syncDeskLyric();
            wchar_t msg[64];
            wsprintfW(msg, L"本曲歌词偏移 %d ms", offset);
            showToast(msg);
        } else if (GetKeyState(VK_CONTROL) < 0) {
            if (a == 'O') browse(FILES);
            if (a == 'F') go(SEARCH);
            if (a == 'S') browse(SAVE);
            if (a == 'Q') go(screen == LIST ? prior : LIST);
        }
        return 0;
    case WM_TIMER:
        if (toastUntil && (LONG)(GetTickCount() - toastUntil) >= 0) {
            toastUntil = 0;
            redraw();
        }
        if (sleepEnd && (LONG)(GetTickCount() - sleepEnd) >= 0) {
            sleepEnd = 0;
            sleepStep = 0;
            playing = 0;
            audioPlay(0);
            showToast(L"定时时间已到，已暂停播放");
        }
        if (playing) {
            if (audioEnded())
                step(1, 1);
            else {
                position = audioPosition();
                if (!duration) duration = audioDuration();
                int curSec = (int)position;
                int curLyric = lyricAt(&lyrics, (int)(position * 1000) + offset);
                int curPx = duration > 0 ? (int)(312.0f * min(1.0f, position / duration)) : 0;
                syncDeskLyric();
                if (!IsIconic(w) && (curSec != lastDrawSec || curLyric != lastDrawLyric || curPx != lastDrawPx)) {
                    lastDrawSec = curSec;
                    lastDrawLyric = curLyric;
                    lastDrawPx = curPx;
                    redraw();
                }
            }
        }
        return 0;
    case WM_ENDSESSION:
        if (a) persist();
        return 0;
    case WM_DESTROY:
        KillTimer(w, 1);
        persist();
        PostQuitMessage(0);
        return 0;
    }
    return DefWindowProcW(w, msg, a, b);
}
int WINAPI WinMain(HINSTANCE h, HINSTANCE prev, LPSTR cmd, int show) {
    CoInitialize(NULL);
    StartupInput init = {1, NULL, FALSE, FALSE};
    GdiplusStartup(&gdip, &init, NULL);
    srand((unsigned)time(NULL));
    WNDCLASSW wc = {0};
    wc.style = CS_HREDRAW | CS_VREDRAW;
    wc.lpfnWndProc = windowProc;
    wc.hInstance = h;
    wc.hCursor = LoadCursorW(NULL, IDC_ARROW);
    wc.hIcon = LoadIconW(h, MAKEINTRESOURCEW(1));
    if (!wc.hIcon) wc.hIcon = LoadIconW(NULL, IDI_APPLICATION);
    wc.lpszClassName = L"NekoLiteWindow";
    if (!RegisterClassW(&wc)) return 1;
    int sizes[] = {13, 15, 18, 23, 28};
    for (int i = 0; i < 5; i++)
        fonts[i] = CreateFontW(-sizes[i], 0, 0, 0, i > 0 ? 700 : 500, 0, 0, 0, DEFAULT_CHARSET, 0, 0,
                               CLEARTYPE_QUALITY, 0, i ? L"Microsoft YaHei" : L"Tahoma");
    restore();
    palette();
    int w = min(1100, GetSystemMetrics(SM_CXSCREEN)), hgt = min(710, GetSystemMetrics(SM_CYSCREEN) - 38);
    win = CreateWindowW(wc.lpszClassName, L"NEKOPLAY Lite", WS_OVERLAPPEDWINDOW | WS_CLIPCHILDREN, CW_USEDEFAULT,
                        CW_USEDEFAULT, w, hgt, NULL, NULL, h, NULL);
    if (!win) return 1;
    search = CreateWindowExW(WS_EX_CLIENTEDGE, L"EDIT", L"", WS_CHILD | ES_AUTOHSCROLL, 0, 0, 100, 32, win, NULL,
                             h, NULL);
    SendMessageW(search, WM_SETFONT, (WPARAM)fonts[2], TRUE);
    SendMessageW(search, EM_SETLIMITTEXT, COUNT(query) - 1, 0);
    davUrlEdit = CreateWindowExW(WS_EX_CLIENTEDGE, L"EDIT", davUrl, WS_CHILD | ES_AUTOHSCROLL, 0, 0, 200, 30, win,
                                 NULL, h, NULL);
    davUserEdit = CreateWindowExW(WS_EX_CLIENTEDGE, L"EDIT", davUser, WS_CHILD | ES_AUTOHSCROLL, 0, 0, 100, 30, win,
                                  NULL, h, NULL);
    davPassEdit = CreateWindowExW(WS_EX_CLIENTEDGE, L"EDIT", davPass, WS_CHILD | ES_AUTOHSCROLL | ES_PASSWORD, 0, 0,
                                  100, 30, win, NULL, h, NULL);
    SendMessageW(davUrlEdit, WM_SETFONT, (WPARAM)fonts[1], TRUE);
    SendMessageW(davUserEdit, WM_SETFONT, (WPARAM)fonts[1], TRUE);
    SendMessageW(davPassEdit, WM_SETFONT, (WPARAM)fonts[1], TRUE);
    DragAcceptFiles(win, TRUE);
    if (!audioInit()) MessageBoxW(win, L"音频输出初始化失败，请检查声卡。", L"NEKOPLAY Lite", MB_OK);
    audioVolume(volume / 100.f);
    audioSetEq(eqOn, eqBands);
    deskInit(h, win);
    refresh();
    if (indexNow >= 0) play(indexNow, 1);
    int argc = 0;
    wchar_t **args = CommandLineToArgvW(GetCommandLineW(), &argc);
    if (args) {
        if (argc > 1) openPath(args[1]);
        LocalFree(args);
    }
    ShowWindow(win, show);
    UpdateWindow(win);
    SetTimer(win, 1, 250, NULL);
    MSG msg;
    while (GetMessageW(&msg, NULL, 0, 0) > 0) {
        if (msg.hwnd == search && msg.message == WM_KEYDOWN) {
            if (msg.wParam == VK_ESCAPE) {
                go(HOME);
                continue;
            }
            if (msg.wParam == VK_RETURN && visibleCount > 0) {
                choose(visible[0]);
                continue;
            }
        }
        TranslateMessage(&msg);
        DispatchMessageW(&msg);
    }
    audioClose();
    deskClose();
    freeCover();
    free(tracks);
    free(lyricText);
    if (gdip) GdiplusShutdown(gdip);
    for (int i = 0; i < 5; i++)
        DeleteObject(fonts[i]);
    DeleteObject(bgSearch);
    CoUninitialize();
    return 0;
}
