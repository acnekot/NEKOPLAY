#pragma once
#include <stdlib.h>
#include <wchar.h>
#define MAX_LINES 4096
typedef struct {
    int ms, order;
    const wchar_t *text, *sub;
} Lyric;
typedef struct {
    int count;
    Lyric lines[MAX_LINES];
} Lyrics;
static int cmpLyric(const void *a, const void *b) {
    const Lyric *x = a, *y = b;
    return x->ms == y->ms ? x->order - y->order : x->ms - y->ms;
}
static int number(const wchar_t **p, int maxDigits) {
    int v = 0, n = 0;
    while (n < maxDigits && **p >= L'0' && **p <= L'9') {
        v = v * 10 + **p - L'0';
        (*p)++;
        n++;
    }
    return n ? v : -1;
}
// The caller retains the UTF-16 buffer. Text pointers are views into that buffer.
static void parseLyrics(Lyrics *out, wchar_t *text) {
    int count = 0, offset = 0;
    wchar_t *tag = wcsstr(text, L"[offset:");
    if (tag) {
        long n = wcstol(tag + 8, NULL, 10);
        if (n >= -3600000 && n <= 3600000) offset = (int)n;
    }
    for (wchar_t *line = text; line && *line && count < MAX_LINES;) {
        wchar_t *next = wcspbrk(line, L"\r\n");
        if (next) *next++ = 0;
        const wchar_t *p = line;
        if (*p == 0xfeff) p++;
        int first = count;
        while (*p == L'[' && count < MAX_LINES) {
            p++;
            int minutes = number(&p, 3);
            if (minutes < 0 || *p != L':') break;
            p++;
            int seconds = number(&p, 2), frac = 0;
            if (seconds < 0) break;
            if (*p == L'.' || *p == L':') {
                p++;
                const wchar_t *f = p;
                frac = number(&p, 3);
                if (frac < 0) break;
                if (p - f == 1) frac *= 100;
                if (p - f == 2) frac *= 10;
            }
            if (*p != L']') break;
            p++;
            int t = (60 * minutes + seconds) * 1000 + frac - offset;
            out->lines[count] = (Lyric){t < 0 ? 0 : t, count, NULL, NULL};
            count++;
        }
        while (*p == L' ' || *p == L'\t')
            p++;
        for (int i = first; i < count; i++)
            out->lines[i].text = p;
        line = next;
    }
    qsort(out->lines, count, sizeof(Lyric), cmpLyric);
    int j = 0;
    for (int i = 0; i < count; i++) {
        if (!*out->lines[i].text && (!j || !*out->lines[j - 1].text)) continue;
        if (j && out->lines[j - 1].ms == out->lines[i].ms) {
            if (!*out->lines[j - 1].text)
                out->lines[j - 1].text = out->lines[i].text;
            else if (*out->lines[i].text && !out->lines[j - 1].sub)
                out->lines[j - 1].sub = out->lines[i].text;
            continue;
        }
        out->lines[j++] = out->lines[i];
    }
    if (j && !*out->lines[j - 1].text) j--;
    out->count = j;
}
static int lyricAt(const Lyrics *lyrics, int ms) {
    int a = 0, b = lyrics->count;
    while (a < b) {
        int mid = (a + b) / 2;
        if (lyrics->lines[mid].ms <= ms)
            a = mid + 1;
        else
            b = mid;
    }
    return a - 1;
}
