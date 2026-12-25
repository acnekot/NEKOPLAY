#include <assert.h>
#include <string.h>
#include "../windows/webdav.h"

int main(void) {
    const char *xml =
        "<?xml version=\"1.0\" encoding=\"utf-8\"?>"
        "<D:multistatus xmlns:D=\"DAV:\">"
        "  <D:response>"
        "    <D:href>/dav/music/</D:href>"
        "    <D:propstat><D:prop><D:resourcetype><D:collection/></D:resourcetype></D:prop></D:propstat>"
        "  </D:response>"
        "  <D:response>"
        "    <D:href>/dav/music/OST%20%26%20Live/</D:href>"
        "    <D:propstat><D:prop><D:resourcetype><D:collection/></D:resourcetype></D:prop></D:propstat>"
        "  </D:response>"
        "  <D:response>"
        "    <D:href>http://192.168.1.2:5244/dav/music/Kuroi%20-%20Midnight%20&amp;%20Stars.flac</D:href>"
        "    <D:propstat><D:prop><D:resourcetype/></D:prop></D:propstat>"
        "  </D:response>"
        "</D:multistatus>";
    DavEntry items[8];
    int n = davParsePropfind(xml, "/dav/music", items, 8);
    assert(n == 2);
    assert(items[0].isDir == 1);
    assert(!strcmp(items[0].name, "OST & Live"));
    assert(items[1].isDir == 0);
    assert(!strcmp(items[1].name, "Kuroi - Midnight & Stars.flac"));
    assert(!strcmp(items[1].href, "/dav/music/Kuroi%20-%20Midnight%20&%20Stars.flac"));
    // Aligned with PR #310: idempotent UTF-8 path encoding & Chinese folder self-match
    char enc1[128], enc2[128];
    davEncPath("/dav/\xe9\x9f\xb3\xe4\xb9\x90/My Track", enc1, sizeof(enc1));
    assert(!strcmp(enc1, "/dav/%E9%9F%B3%E4%B9%90/My%20Track"));
    davEncPath(enc1, enc2, sizeof(enc2));
    assert(!strcmp(enc1, enc2));
    const char *zhXml =
        "<d:multistatus xmlns:d=\"DAV:\">"
        "<d:response><d:href>/dav/%e9%9f%b3%e4%b9%90/</d:href><d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop></d:propstat></d:response>"
        "<d:response><d:href>/dav/%E9%9F%B3%E4%B9%90/test.flac</d:href></d:response>"
        "</d:multistatus>";
    assert(davParsePropfind(zhXml, "/dav/%E9%9F%B3%E4%B9%90", items, 8) == 1 && !strcmp(items[0].name, "test.flac"));
    return 0;
}
