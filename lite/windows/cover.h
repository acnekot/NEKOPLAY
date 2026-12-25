#pragma once
#include <objidl.h>
// The stable GDI+ flat API is present on XP. Keep the source stream alive with the image.
typedef struct {
    UINT version;
    void *debug;
    BOOL suppressThread, suppressCodecs;
} StartupInput;
extern int WINAPI GdiplusStartup(ULONG_PTR *, const StartupInput *, void *);
extern void WINAPI GdiplusShutdown(ULONG_PTR);
extern int WINAPI GdipCreateFromHDC(HDC, void **);
extern int WINAPI GdipDeleteGraphics(void *);
extern int WINAPI GdipLoadImageFromStream(IStream *, void **);
extern int WINAPI GdipDisposeImage(void *);
extern int WINAPI GdipDrawImageRectI(void *, void *, int, int, int, int);
static ULONG_PTR gdip;
static IStream *coverStream;
static void *bitmap;
static void freeCover(void) {
    if (bitmap) GdipDisposeImage(bitmap);
    bitmap = NULL;
    if (coverStream) coverStream->lpVtbl->Release(coverStream);
    coverStream = NULL;
}
static unsigned read32(const unsigned char *p, int bits) {
    unsigned n = 0;
    for (int i = 0; i < 4; i++)
        n = (n << bits) | p[i];
    return n;
}
static int imageBytes(const unsigned char *p, unsigned len) {
    if (len < 8 || len > 8 * 1024 * 1024) return 0;
    if (memcmp(p, "\x89PNG", 4) && memcmp(p, "\xff\xd8\xff", 3)) return 0;
    HGLOBAL block = GlobalAlloc(GMEM_MOVEABLE, len);
    if (!block) return 0;
    void *target = GlobalLock(block);
    if (!target) {
        GlobalFree(block);
        return 0;
    }
    memcpy(target, p, len);
    GlobalUnlock(block);
    if (FAILED(CreateStreamOnHGlobal(block, TRUE, &coverStream))) {
        GlobalFree(block);
        return 0;
    }
    if (!GdipLoadImageFromStream(coverStream, &bitmap)) return 1;
    freeCover();
    return 0;
}
static void loadCover(const wchar_t *path) {
    freeCover();
    if (!gdip) return;
    FILE *f = _wfopen(path, L"rb");
    if (!f) return;
    unsigned char h[10];
    if (fread(h, 1, 10, f) == 10) {
        int id3 = !memcmp(h, "ID3", 3) && (h[3] == 3 || h[3] == 4);
        int flac = !memcmp(h, "fLaC", 4);
        unsigned left = id3 ? read32(h + 6, 7) : 16 * 1024 * 1024;
        int bits = id3 && h[3] == 4 ? 7 : 8;
        if (flac) fseek(f, 4, SEEK_SET);
        unsigned header = id3 ? 10 : 4;
        while ((id3 || flac) && left >= header && fread(h, 1, header, f) == header) {
            unsigned n = id3 ? read32(h + 4, bits) : ((h[1] << 16) | (h[2] << 8) | h[3]);
            if (!n || n > left - header || n > 16 * 1024 * 1024) break;
            if ((id3 && !memcmp(h, "APIC", 4)) || (flac && (h[0] & 127) == 6)) {
                unsigned char *buf = malloc(n);
                if (buf && fread(buf, 1, n, f) == n) {
                    for (unsigned i = 0; i + 8 < n && i < 8192; i++)
                        if ((buf[i] == 0xff || buf[i] == 0x89) && imageBytes(buf + i, n - i)) break;
                }
                free(buf);
                break;
            }
            if ((flac && (h[0] & 128)) || fseek(f, n, SEEK_CUR) != 0) break;
            left -= n + header;
        }
    }
    fclose(f);
    if (bitmap) return;
    // Fallback to sidecar cover images in the same folder.
    const wchar_t *slash = wcsrchr(path, L'\\');
    if (!slash) return;
    size_t dirLen = (size_t)(slash - path + 1);
    const wchar_t *names[] = {L"cover.jpg", L"folder.jpg", L"cover.png", L"folder.png", L"front.jpg"};
    for (int k = 0; k < 5 && !bitmap; k++) {
        if (dirLen + wcslen(names[k]) >= MAX_PATH) continue;
        wchar_t sidecar[MAX_PATH];
        wmemcpy(sidecar, path, dirLen);
        wcscpy(sidecar + dirLen, names[k]);
        FILE *sf = _wfopen(sidecar, L"rb");
        if (!sf) continue;
        fseek(sf, 0, SEEK_END);
        long sz = ftell(sf);
        rewind(sf);
        if (sz >= 8 && sz <= 8 * 1024 * 1024) {
            unsigned char *buf = malloc((size_t)sz);
            if (buf && fread(buf, 1, (size_t)sz, sf) == (size_t)sz) imageBytes(buf, (unsigned)sz);
            free(buf);
        }
        fclose(sf);
    }
}
static int drawCover(HDC dc, int x, int y, int size) {
    void *g = NULL;
    if (!bitmap || GdipCreateFromHDC(dc, &g)) return 0;
    int ok = !GdipDrawImageRectI(g, bitmap, x, y, size, size);
    GdipDeleteGraphics(g);
    return ok;
}
