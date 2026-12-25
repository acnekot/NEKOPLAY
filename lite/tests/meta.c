#include <assert.h>
#include <stdio.h>
#include <string.h>
#include <wchar.h>
#include "../windows/meta.h"

static void putBE32(unsigned char *p, unsigned v) {
    p[0] = (v >> 24) & 0xff;
    p[1] = (v >> 16) & 0xff;
    p[2] = (v >> 8) & 0xff;
    p[3] = v & 0xff;
}

static void putLE32(unsigned char *p, unsigned v) {
    p[0] = v & 0xff;
    p[1] = (v >> 8) & 0xff;
    p[2] = (v >> 16) & 0xff;
    p[3] = (v >> 24) & 0xff;
}

static void writeId3Frame(FILE *f, const char *id, unsigned char enc, const void *payload, unsigned len) {
    unsigned char hdr[10] = {0};
    memcpy(hdr, id, 4);
    putBE32(hdr + 4, len + 1);
    fwrite(hdr, 1, 10, f);
    fwrite(&enc, 1, 1, f);
    fwrite(payload, 1, len, f);
}

int main(void) {
    // 1. ID3v2.3 UTF-8 + UTF-16LE BOM + ISO-8859-1
    FILE *f = tmpfile();
    assert(f);
    unsigned char id3[10] = {'I', 'D', '3', 3, 0, 0, 0, 0, 1, 0};
    fwrite(id3, 1, 10, f);
    const char *tUtf8 = "Midnight";
    writeId3Frame(f, "TIT2", 3, tUtf8, (unsigned)strlen(tUtf8));
    unsigned char aUtf16[] = {0xff, 0xfe, 'K', 0, 'u', 0, 'r', 0, 'o', 0, 'i', 0};
    writeId3Frame(f, "TPE1", 1, aUtf16, sizeof(aUtf16));
    const char *alb = "NekoLab";
    writeId3Frame(f, "TALB", 0, alb, (unsigned)strlen(alb));
    rewind(f);
    wchar_t title[64] = {0}, artist[64] = {0}, album[64] = {0};
    parseAudioMetaFile(f, title, artist, album, 64);
    fclose(f);
    assert(!wcscmp(title, L"Midnight"));
    assert(!wcscmp(artist, L"Kuroi"));
    assert(!wcscmp(album, L"NekoLab"));

    // 2. FLAC Vorbis Comment (UTF-8)
    f = tmpfile();
    assert(f);
    fwrite("fLaC", 1, 4, f);
    const char *c1 = "title=Starlight";
    const char *c2 = "ARTIST=Neko";
    const char *c3 = "Album=Night";
    unsigned blockLen = 4 + 4 + 4 + (4 + strlen(c1)) + (4 + strlen(c2)) + (4 + strlen(c3));
    unsigned char bh[4] = {0x84, (blockLen >> 16) & 0xff, (blockLen >> 8) & 0xff, blockLen & 0xff};
    fwrite(bh, 1, 4, f);
    unsigned char len4[4];
    putLE32(len4, 4);
    fwrite(len4, 1, 4, f);
    fwrite("test", 1, 4, f);
    putLE32(len4, 3);
    fwrite(len4, 1, 4, f);
    const char *cs[] = {c1, c2, c3};
    for (int i = 0; i < 3; i++) {
        putLE32(len4, (unsigned)strlen(cs[i]));
        fwrite(len4, 1, 4, f);
        fwrite(cs[i], 1, strlen(cs[i]), f);
    }
    rewind(f);
    title[0] = artist[0] = album[0] = 0;
    parseAudioMetaFile(f, title, artist, album, 64);
    fclose(f);
    assert(!wcscmp(title, L"Starlight"));
    assert(!wcscmp(artist, L"Neko"));
    assert(!wcscmp(album, L"Night"));

    // 3. ID3v1 fallback
    f = tmpfile();
    assert(f);
    unsigned char v1[128] = {0};
    memcpy(v1, "TAG", 3);
    memcpy(v1 + 3, "Retro Song", 10);
    memcpy(v1 + 33, "XP Artist", 9);
    memcpy(v1 + 63, "2001", 4);
    fwrite(v1, 1, 128, f);
    rewind(f);
    title[0] = artist[0] = album[0] = 0;
    parseAudioMetaFile(f, title, artist, album, 64);
    fclose(f);
    assert(!wcscmp(title, L"Retro Song"));
    assert(!wcscmp(artist, L"XP Artist"));
    assert(!wcscmp(album, L"2001"));
    return 0;
}
