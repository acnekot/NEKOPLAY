#include <assert.h>
#include "../windows/lyrics.h"
static Lyrics l;
int main(void) {
    wchar_t words[] = L"[ti:title]\r\n[00:12.50]b\r\n[00:01.5][00:05.00]a\n[00:02.05]c\n[00:03.123]d";
    parseLyrics(&l, words);
    assert(l.count == 5 && l.lines[0].ms == 1500 && l.lines[1].ms == 2050 && l.lines[2].ms == 3123);
    assert(l.lines[3].ms == 5000 && !wcscmp(l.lines[3].text, L"a"));
    assert(lyricAt(&l, 1499) == -1 && lyricAt(&l, 1500) == 0 && lyricAt(&l, 12500) == 4);
    wchar_t other[] = L"[00:00.00]\n[00:01.00]a\n[00:02.00]\n[00:03.00]\n[00:04.00]b\n[00:05.00]\n[offset:+500]";
    parseLyrics(&l, other);
    assert(l.count == 3 && l.lines[0].ms == 500 && !*l.lines[1].text);
    wchar_t bad[] = L"[1\n[1:\n[0:1.\n[1111111111111111111]\n[00:01:z]no";
    parseLyrics(&l, bad);
    assert(l.count == 0);
    wchar_t bilingual[] = L"[00:05.00]Original\n[00:05.00]Translation\n[00:10.00]Next";
    parseLyrics(&l, bilingual);
    assert(l.count == 2 && !wcscmp(l.lines[0].text, L"Original") && l.lines[0].sub &&
           !wcscmp(l.lines[0].sub, L"Translation") && !l.lines[1].sub);
    return 0;
}
