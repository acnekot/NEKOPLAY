#pragma once
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <wchar.h>

// Portable metadata reader for ID3v2.3/2.4, ID3v1, and FLAC Vorbis Comments.
// Compiled both in Windows XP builds and in host C unit tests.
#ifndef _WIN32
static int metaDecodeUtf8(const unsigned char *src, size_t len, wchar_t *dst, size_t cap) {
    size_t i = 0, o = 0;
    while (i < len && o + 1 < cap) {
        unsigned cp = 0;
        unsigned char c = src[i];
        if (c < 0x80) {
            cp = c;
            i += 1;
        } else if ((c & 0xe0) == 0xc0 && i + 1 < len && (src[i + 1] & 0xc0) == 0x80) {
            cp = ((c & 0x1f) << 6) | (src[i + 1] & 0x3f);
            i += 2;
        } else if ((c & 0xf0) == 0xe0 && i + 2 < len && (src[i + 1] & 0xc0) == 0x80 && (src[i + 2] & 0xc0) == 0x80) {
            cp = ((c & 0x0f) << 12) | ((src[i + 1] & 0x3f) << 6) | (src[i + 2] & 0x3f);
            i += 3;
        } else if ((c & 0xf8) == 0xf0 && i + 3 < len && (src[i + 1] & 0xc0) == 0x80 &&
                   (src[i + 2] & 0xc0) == 0x80 && (src[i + 3] & 0xc0) == 0x80) {
            cp = ((c & 0x07) << 18) | ((src[i + 1] & 0x3f) << 12) | ((src[i + 2] & 0x3f) << 6) | (src[i + 3] & 0x3f);
            i += 4;
        } else {
            return 0;
        }
        if (cp) dst[o++] = (wchar_t)cp;
    }
    dst[o] = 0;
    return 1;
}
#endif

static void metaTrim(wchar_t *s) {
    size_t n = wcslen(s);
    while (n > 0 && (s[n - 1] == L' ' || s[n - 1] == L'\t' || s[n - 1] == L'\r' || s[n - 1] == L'\n'))
        s[--n] = 0;
    size_t lead = 0;
    while (s[lead] == L' ' || s[lead] == L'\t')
        lead++;
    if (lead) memmove(s, s + lead, (n - lead + 1) * sizeof(wchar_t));
}

static void metaCopyUtf8OrAnsi(const unsigned char *src, size_t len, wchar_t *dst, size_t cap, int preferUtf8) {
    if (!len || cap < 2) return;
    while (len > 0 && src[len - 1] == 0)
        len--;
    if (!len) return;
#ifdef _WIN32
    int ok = 0;
    if (preferUtf8)
        ok = MultiByteToWideChar(CP_UTF8, MB_ERR_INVALID_CHARS, (const char *)src, (int)len, dst, (int)cap - 1);
    if (!ok) ok = MultiByteToWideChar(936, 0, (const char *)src, (int)len, dst, (int)cap - 1);
    if (!ok) ok = MultiByteToWideChar(CP_ACP, 0, (const char *)src, (int)len, dst, (int)cap - 1);
    dst[ok > 0 && ok < (int)cap ? ok : 0] = 0;
#else
    if (preferUtf8 && metaDecodeUtf8(src, len, dst, cap)) {
        metaTrim(dst);
        return;
    }
    size_t o = 0;
    for (size_t i = 0; i < len && o + 1 < cap; i++)
        if (src[i]) dst[o++] = (wchar_t)src[i];
    dst[o] = 0;
#endif
    metaTrim(dst);
}

static void metaDecodeId3Text(const unsigned char *buf, size_t len, wchar_t *dst, size_t cap) {
    if (len < 2 || cap < 2) return;
    unsigned char enc = buf[0];
    const unsigned char *p = buf + 1;
    size_t n = len - 1;
    if (enc == 0) {
        metaCopyUtf8OrAnsi(p, n, dst, cap, 0);
        return;
    }
    if (enc == 3) {
        metaCopyUtf8OrAnsi(p, n, dst, cap, 1);
        return;
    }
    if (enc == 1 || enc == 2) {
        int be = (enc == 2);
        if (enc == 1 && n >= 2) {
            if (p[0] == 0xff && p[1] == 0xfe) {
                be = 0;
                p += 2;
                n -= 2;
            } else if (p[0] == 0xfe && p[1] == 0xff) {
                be = 1;
                p += 2;
                n -= 2;
            }
        }
        size_t o = 0;
        for (size_t i = 0; i + 1 < n && o + 1 < cap; i += 2) {
            unsigned short ch = be ? (unsigned short)((p[i] << 8) | p[i + 1])
                                   : (unsigned short)(p[i] | (p[i + 1] << 8));
            if (!ch) break;
            dst[o++] = (wchar_t)ch;
        }
        dst[o] = 0;
        metaTrim(dst);
    }
}

static unsigned metaRead32(const unsigned char *p, int bits) {
    return ((unsigned)p[0] << (bits * 3)) | ((unsigned)p[1] << (bits * 2)) | ((unsigned)p[2] << bits) | p[3];
}

static unsigned metaRead32LE(const unsigned char *p) {
    return (unsigned)p[0] | ((unsigned)p[1] << 8) | ((unsigned)p[2] << 16) | ((unsigned)p[3] << 24);
}

static int metaPrefixIgnoreCase(const char *s, size_t len, const char *prefix) {
    size_t pn = strlen(prefix);
    if (len < pn) return 0;
    for (size_t i = 0; i < pn; i++) {
        char a = s[i], b = prefix[i];
        if (a >= 'a' && a <= 'z') a -= 32;
        if (b >= 'a' && b <= 'z') b -= 32;
        if (a != b) return 0;
    }
    return 1;
}

static void parseAudioMetaFile(FILE *f, wchar_t *title, wchar_t *artist, wchar_t *album, size_t cap) {
    if (!f) return;
    unsigned char h[10];
    if (fread(h, 1, 10, f) == 10) {
        if (!memcmp(h, "ID3", 3) && (h[3] == 3 || h[3] == 4)) {
            unsigned left = metaRead32(h + 6, 7);
            int bits = h[3] == 4 ? 7 : 8;
            if (h[5] & 0x40) {
                unsigned char ext[4];
                if (fread(ext, 1, 4, f) == 4) {
                    unsigned ex = metaRead32(ext, bits);
                    if (ex >= 4 && ex < left) {
                        fseek(f, (long)(ex - 4), SEEK_CUR);
                        left -= ex;
                    }
                }
            }
            while (left >= 10 && fread(h, 1, 10, f) == 10) {
                if (h[0] == 0) break;
                unsigned n = metaRead32(h + 4, bits);
                if (!n || n > left - 10 || n > 1024 * 1024) break;
                wchar_t *target = !memcmp(h, "TIT2", 4)   ? title
                                  : !memcmp(h, "TPE1", 4) ? artist
                                  : !memcmp(h, "TALB", 4) ? album
                                                          : NULL;
                if (target && !*target && n < 16384) {
                    unsigned char *buf = malloc(n);
                    if (buf && fread(buf, 1, n, f) == n) metaDecodeId3Text(buf, n, target, cap);
                    free(buf);
                } else if (fseek(f, (long)n, SEEK_CUR) != 0)
                    break;
                left -= n + 10;
                if (*title && *artist && *album) break;
            }
        } else if (!memcmp(h, "fLaC", 4)) {
            fseek(f, 4, SEEK_SET);
            unsigned char bh[4];
            while (fread(bh, 1, 4, f) == 4) {
                int last = bh[0] & 0x80;
                int kind = bh[0] & 0x7f;
                unsigned n = ((unsigned)bh[1] << 16) | ((unsigned)bh[2] << 8) | bh[3];
                if (kind == 4 && n >= 8 && n <= 2 * 1024 * 1024) {
                    unsigned char *buf = malloc(n);
                    if (buf && fread(buf, 1, n, f) == n) {
                        size_t pos = 0;
                        unsigned vlen = metaRead32LE(buf + pos);
                        pos += 4;
                        if (pos + vlen + 4 <= n) {
                            pos += vlen;
                            unsigned count = metaRead32LE(buf + pos);
                            pos += 4;
                            for (unsigned i = 0; i < count && pos + 4 <= n; i++) {
                                unsigned clen = metaRead32LE(buf + pos);
                                pos += 4;
                                if (pos + clen > n) break;
                                const char *entry = (const char *)(buf + pos);
                                if (!*title && metaPrefixIgnoreCase(entry, clen, "TITLE="))
                                    metaCopyUtf8OrAnsi(buf + pos + 6, clen - 6, title, cap, 1);
                                else if (!*artist && metaPrefixIgnoreCase(entry, clen, "ARTIST="))
                                    metaCopyUtf8OrAnsi(buf + pos + 7, clen - 7, artist, cap, 1);
                                else if (!*album && metaPrefixIgnoreCase(entry, clen, "ALBUM="))
                                    metaCopyUtf8OrAnsi(buf + pos + 6, clen - 6, album, cap, 1);
                                pos += clen;
                            }
                        }
                    }
                    free(buf);
                    break;
                }
                if (last || fseek(f, (long)n, SEEK_CUR) != 0) break;
            }
            return;
        }
    }
    if ((!*title || !*artist || !*album) && fseek(f, -128, SEEK_END) == 0) {
        unsigned char tag[128];
        if (fread(tag, 1, 128, f) == 128 && !memcmp(tag, "TAG", 3)) {
            if (!*title) metaCopyUtf8OrAnsi(tag + 3, 30, title, cap, 0);
            if (!*artist) metaCopyUtf8OrAnsi(tag + 33, 30, artist, cap, 0);
            if (!*album) metaCopyUtf8OrAnsi(tag + 63, 30, album, cap, 0);
        }
    }
}

#ifdef _WIN32
static void readAudioMeta(const wchar_t *path, wchar_t *title, wchar_t *artist, wchar_t *album, size_t cap) {
    title[0] = artist[0] = album[0] = 0;
    FILE *f = _wfopen(path, L"rb");
    if (!f) return;
    parseAudioMetaFile(f, title, artist, album, cap);
    fclose(f);
}
#endif
