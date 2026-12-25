#pragma once
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <wchar.h>

// Portable WebDAV XML <href> parser & URL decoder, plus WinINet HTTP/HTTPS client on Windows XP+.
typedef struct {
    char href[512];
    char name[256];
    int isDir;
} DavEntry;

static int davHex(char c) {
    if (c >= '0' && c <= '9') return c - '0';
    if (c >= 'a' && c <= 'f') return c - 'a' + 10;
    if (c >= 'A' && c <= 'F') return c - 'A' + 10;
    return -1;
}

static void davPercentDecode(const char *src, size_t len, char *dst, size_t cap) {
    size_t i = 0, o = 0;
    while (i < len && o + 1 < cap) {
        if (src[i] == '%' && i + 2 < len) {
            int hi = davHex(src[i + 1]), lo = davHex(src[i + 2]);
            if (hi >= 0 && lo >= 0) {
                dst[o++] = (char)((hi << 4) | lo);
                i += 3;
                continue;
            }
        }
        dst[o++] = src[i++];
    }
    dst[o] = 0;
}

static void davXmlUnescape(char *s) {
    char *r = s, *w = s;
    while (*r) {
        if (!strncmp(r, "&amp;", 5)) {
            *w++ = '&';
            r += 5;
        } else if (!strncmp(r, "&lt;", 4)) {
            *w++ = '<';
            r += 4;
        } else if (!strncmp(r, "&gt;", 4)) {
            *w++ = '>';
            r += 4;
        } else if (!strncmp(r, "&quot;", 6)) {
            *w++ = '"';
            r += 6;
        } else if (!strncmp(r, "&apos;", 6)) {
            *w++ = '\'';
            r += 6;
        } else {
            *w++ = *r++;
        }
    }
    *w = 0;
}

static int davStartsWithIgnoreCase(const char *s, const char *p) {
    while (*p) {
        char a = *s++, b = *p++;
        if (a >= 'A' && a <= 'Z') a += 32;
        if (b >= 'A' && b <= 'Z') b += 32;
        if (a != b) return 0;
    }
    return 1;
}

static const char *davPathPart(const char *href) {
    const char *p = strstr(href, "://");
    if (p) {
        p = strchr(p + 3, '/');
        return p ? p : "/";
    }
    return href;
}

static int davSamePath(const char *a, const char *b) {
    char da[512], db[512];
    davPercentDecode(davPathPart(a), strlen(davPathPart(a)), da, sizeof(da));
    davPercentDecode(davPathPart(b), strlen(davPathPart(b)), db, sizeof(db));
    size_t la = strlen(da), lb = strlen(db);
    while (la > 1 && da[la - 1] == '/') da[--la] = 0;
    while (lb > 1 && db[lb - 1] == '/') db[--lb] = 0;
    if (la != lb) return 0;
    for (size_t i = 0; i < la; i++) {
        char ca = da[i], cb = db[i];
        if (ca >= 'A' && ca <= 'Z') ca += 32;
        if (cb >= 'A' && cb <= 'Z') cb += 32;
        if (ca != cb) return 0;
    }
    return 1;
}

// Idempotent percent-encoding for UTF-8 paths (aligned with NEKOPLAY Dav.kt encPath, PR #310).
static void davEncPath(const char *src, char *dst, size_t cap) {
    static const char hex[] = "0123456789ABCDEF";
    size_t len = strlen(src), o = 0;
    for (size_t i = 0; i < len && o + 1 < cap; i++) {
        unsigned char c = (unsigned char)src[i];
        int ok = 0;
        if (c == '%') {
            ok = (i + 2 < len && davHex(src[i + 1]) >= 0 && davHex(src[i + 2]) >= 0);
        } else {
            ok = (c >= '!' && c <= '~' && !strchr("\"<>^`{|}", (char)c));
        }
        if (ok) {
            dst[o++] = (char)c;
        } else if (o + 3 < cap) {
            dst[o++] = '%';
            dst[o++] = hex[c >> 4];
            dst[o++] = hex[c & 15];
        }
    }
    dst[o] = 0;
}

// Parse <response> blocks from a WebDAV PROPFIND XML body.
static int davParsePropfind(const char *xml, const char *reqPath, DavEntry *out, int maxOut) {
    int count = 0;
    const char *p = xml;
    while (*p && count < maxOut) {
        const char *tag = strchr(p, '<');
        if (!tag) break;
        const char *t = tag + 1;
        if (*t == '/') {
            p = t + 1;
            continue;
        }
        const char *colon = NULL, *end = t;
        while (*end && *end != '>' && *end != ' ' && *end != '\t' && *end != '\r' && *end != '\n') {
            if (*end == ':') colon = end;
            end++;
        }
        const char *local = colon ? colon + 1 : t;
        if ((size_t)(end - local) == 8 && davStartsWithIgnoreCase(local, "response")) {
            const char *openEnd = strchr(end, '>');
            if (!openEnd) break;
            const char *respStart = openEnd + 1;
            const char *respEnd = respStart;
            while (*respEnd) {
                const char *c = strstr(respEnd, "</");
                if (!c) {
                    respEnd = respStart + strlen(respStart);
                    break;
                }
                const char *n = c + 2;
                const char *nc = NULL, *ne = n;
                while (*ne && *ne != '>' && *ne != ' ') {
                    if (*ne == ':') nc = ne;
                    ne++;
                }
                const char *nl = nc ? nc + 1 : n;
                if ((size_t)(ne - nl) == 8 && davStartsWithIgnoreCase(nl, "response")) {
                    respEnd = c;
                    break;
                }
                respEnd = ne;
            }
            // Extract <href> and <collection inside this <response>
            char rawHref[512] = {0};
            int isDir = 0;
            const char *q = respStart;
            while (q < respEnd) {
                const char *lt = memchr(q, '<', (size_t)(respEnd - q));
                if (!lt) break;
                const char *nt = lt + 1;
                if (*nt == '/') {
                    q = nt + 1;
                    continue;
                }
                const char *nc = NULL, *ne = nt;
                while (ne < respEnd && *ne != '>' && *ne != ' ' && *ne != '/' && *ne != '\r' && *ne != '\n') {
                    if (*ne == ':') nc = ne;
                    ne++;
                }
                const char *nl = nc ? nc + 1 : nt;
                if (!rawHref[0] && (size_t)(ne - nl) == 4 && davStartsWithIgnoreCase(nl, "href")) {
                    const char *gt = memchr(ne, '>', (size_t)(respEnd - ne));
                    if (gt) {
                        const char *cl = memchr(gt + 1, '<', (size_t)(respEnd - (gt + 1)));
                        if (cl && cl > gt + 1) {
                            size_t hl = (size_t)(cl - (gt + 1));
                            if (hl >= sizeof(rawHref)) hl = sizeof(rawHref) - 1;
                            memcpy(rawHref, gt + 1, hl);
                            rawHref[hl] = 0;
                            davXmlUnescape(rawHref);
                        }
                    }
                } else if ((size_t)(ne - nl) == 10 && davStartsWithIgnoreCase(nl, "collection")) {
                    isDir = 1;
                }
                q = ne + 1;
            }
            if (rawHref[0] && !davSamePath(rawHref, reqPath)) {
                const char *pp = davPathPart(rawHref);
                size_t pl = strlen(pp);
                if (pl > 0 && pp[pl - 1] == '/') isDir = 1;
                DavEntry *e = out + count;
                memset(e, 0, sizeof(*e));
                strncpy(e->href, pp, sizeof(e->href) - 1);
                e->isDir = isDir;
                char decoded[512];
                davPercentDecode(pp, pl, decoded, sizeof(decoded));
                size_t dl = strlen(decoded);
                while (dl > 1 && decoded[dl - 1] == '/') decoded[--dl] = 0;
                const char *slash = strrchr(decoded, '/');
                strncpy(e->name, slash ? slash + 1 : decoded, sizeof(e->name) - 1);
                if (e->name[0]) count++;
            }
            p = respEnd;
            continue;
        }
        p = end + 1;
    }
    return count;
}

#ifdef _WIN32
#include <wininet.h>

static void davBase64(const unsigned char *in, size_t len, char *out, size_t cap) {
    static const char t[] = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    size_t i = 0, o = 0;
    while (i < len && o + 4 < cap) {
        unsigned a = in[i++];
        unsigned b = i < len ? in[i++] : 0;
        unsigned c = i < len ? in[i++] : 0;
        unsigned v = (a << 16) | (b << 8) | c;
        out[o++] = t[(v >> 18) & 63];
        out[o++] = t[(v >> 12) & 63];
        out[o++] = (i > len + 1) ? '=' : t[(v >> 6) & 63];
        out[o++] = (i > len) ? '=' : t[v & 63];
    }
    out[o] = 0;
}

static void davUtf8ToWide(const char *s, wchar_t *dst, int cap) {
    if (!MultiByteToWideChar(CP_UTF8, MB_ERR_INVALID_CHARS, s, -1, dst, cap))
        MultiByteToWideChar(936, 0, s, -1, dst, cap);
}

static int davParseUrl(const wchar_t *url, wchar_t *host, int hostCap, INTERNET_PORT *port, wchar_t *path, int pathCap,
                       int *https) {
    URL_COMPONENTSW uc = {0};
    uc.dwStructSize = sizeof(uc);
    uc.lpszHostName = host;
    uc.dwHostNameLength = (DWORD)hostCap;
    uc.lpszUrlPath = path;
    uc.dwUrlPathLength = (DWORD)pathCap;
    if (!InternetCrackUrlW(url, 0, 0, &uc) || !host[0]) return 0;
    *port = uc.nPort;
    *https = (uc.nScheme == INTERNET_SCHEME_HTTPS);
    if (!path[0]) wcscpy(path, L"/");
    return 1;
}

static void davAuthHeader(const wchar_t *user, const wchar_t *pass, wchar_t *hdr, int cap) {
    hdr[0] = 0;
    if (!user || !user[0]) return;
    char raw[384], b64[540];
    char u8[180] = {0}, p8[180] = {0};
    WideCharToMultiByte(CP_UTF8, 0, user, -1, u8, sizeof(u8), NULL, NULL);
    WideCharToMultiByte(CP_UTF8, 0, pass ? pass : L"", -1, p8, sizeof(p8), NULL, NULL);
    int n = _snprintf(raw, sizeof(raw), "%s:%s", u8, p8);
    if (n <= 0) return;
    davBase64((const unsigned char *)raw, (size_t)n, b64, sizeof(b64));
    wchar_t wb64[540];
    MultiByteToWideChar(CP_ACP, 0, b64, -1, wb64, 540);
    _snwprintf(hdr, (size_t)cap, L"Authorization: Basic %s\r\n", wb64);
    hdr[cap - 1] = 0;
}

static int davListWin(const wchar_t *baseUrl, const wchar_t *relPath, const wchar_t *user, const wchar_t *pass,
                      DavEntry *out, int maxOut) {
    wchar_t host[256] = {0}, basePath[512] = {0};
    INTERNET_PORT port = 80;
    int https = 0;
    if (!davParseUrl(baseUrl, host, 256, &port, basePath, 512, &https)) return -1;
    const wchar_t *rawW = (relPath && relPath[0]) ? relPath : basePath;
    char reqRaw[512] = {0}, reqEnc[1024] = {0};
    WideCharToMultiByte(CP_UTF8, 0, rawW, -1, reqRaw, sizeof(reqRaw), NULL, NULL);
    davEncPath(reqRaw, reqEnc, sizeof(reqEnc));
    wchar_t reqW[1024] = {0};
    MultiByteToWideChar(CP_ACP, 0, reqEnc, -1, reqW, 1024);
    HINTERNET inet = InternetOpenW(L"NEKOPLAY-Lite/0.8.6", INTERNET_OPEN_TYPE_PRECONFIG, NULL, NULL, 0);
    if (!inet) return -1;
    DWORD timeout = 12000;
    InternetSetOptionW(inet, INTERNET_OPTION_CONNECT_TIMEOUT, &timeout, sizeof(timeout));
    InternetSetOptionW(inet, INTERNET_OPTION_RECEIVE_TIMEOUT, &timeout, sizeof(timeout));
    HINTERNET conn = InternetConnectW(inet, host, port, NULL, NULL, INTERNET_SERVICE_HTTP, 0, 0);
    if (!conn) {
        InternetCloseHandle(inet);
        return -1;
    }
    DWORD flags = INTERNET_FLAG_RELOAD | INTERNET_FLAG_NO_CACHE_WRITE | (https ? INTERNET_FLAG_SECURE : 0);
    HINTERNET req = HttpOpenRequestW(conn, L"PROPFIND", reqW, NULL, NULL, NULL, flags, 0);
    if (!req) {
        InternetCloseHandle(conn);
        InternetCloseHandle(inet);
        return -1;
    }
    wchar_t auth[640], headers[800];
    davAuthHeader(user, pass, auth, 640);
    _snwprintf(headers, 800, L"Depth: 1\r\nContent-Type: application/xml; charset=utf-8\r\n%s", auth);
    headers[799] = 0;
    static const char body[] =
        "<?xml version=\"1.0\" encoding=\"utf-8\"?><d:propfind xmlns:d=\"DAV:\"><d:prop><d:resourcetype/></d:prop></d:propfind>";
    int result = -1;
    if (HttpSendRequestW(req, headers, (DWORD)-1L, (LPVOID)body, (DWORD)(sizeof(body) - 1))) {
        DWORD status = 0, slen = sizeof(status);
        HttpQueryInfoW(req, HTTP_QUERY_STATUS_CODE | HTTP_QUERY_FLAG_NUMBER, &status, &slen, NULL);
        if (status >= 200 && status < 300) {
            size_t cap = 32768, used = 0;
            char *buf = malloc(cap);
            if (buf) {
                DWORD got = 0;
                while (InternetReadFile(req, buf + used, (DWORD)(cap - used - 1), &got) && got > 0) {
                    used += got;
                    if (cap - used < 4096 && cap < 4 * 1024 * 1024) {
                        cap *= 2;
                        char *nb = realloc(buf, cap);
                        if (!nb) break;
                        buf = nb;
                    }
                }
                buf[used] = 0;
                result = davParsePropfind(buf, reqEnc, out, maxOut);
                free(buf);
            }
        }
    }
    InternetCloseHandle(req);
    InternetCloseHandle(conn);
    InternetCloseHandle(inet);
    return result;
}

static int davDownloadWin(const wchar_t *baseUrl, const char *hrefUtf8, const wchar_t *user, const wchar_t *pass,
                          const wchar_t *destPath, size_t maxBytes) {
    wchar_t host[256] = {0}, basePath[512] = {0}, reqW[512] = {0};
    INTERNET_PORT port = 80;
    int https = 0;
    if (!davParseUrl(baseUrl, host, 256, &port, basePath, 512, &https)) return 0;
    char encHref[1024] = {0};
    davEncPath(davPathPart(hrefUtf8), encHref, sizeof(encHref));
    MultiByteToWideChar(CP_ACP, 0, encHref, -1, reqW, 512);
    HINTERNET inet = InternetOpenW(L"NEKOPLAY-Lite/0.8.6", INTERNET_OPEN_TYPE_PRECONFIG, NULL, NULL, 0);
    if (!inet) return 0;
    DWORD timeout = 15000;
    InternetSetOptionW(inet, INTERNET_OPTION_CONNECT_TIMEOUT, &timeout, sizeof(timeout));
    InternetSetOptionW(inet, INTERNET_OPTION_RECEIVE_TIMEOUT, &timeout, sizeof(timeout));
    HINTERNET conn = InternetConnectW(inet, host, port, NULL, NULL, INTERNET_SERVICE_HTTP, 0, 0);
    if (!conn) {
        InternetCloseHandle(inet);
        return 0;
    }
    DWORD flags = INTERNET_FLAG_RELOAD | INTERNET_FLAG_NO_CACHE_WRITE | (https ? INTERNET_FLAG_SECURE : 0);
    HINTERNET req = HttpOpenRequestW(conn, L"GET", reqW, NULL, NULL, NULL, flags, 0);
    if (!req) {
        InternetCloseHandle(conn);
        InternetCloseHandle(inet);
        return 0;
    }
    wchar_t auth[640];
    davAuthHeader(user, pass, auth, 640);
    int ok = 0;
    if (HttpSendRequestW(req, auth[0] ? auth : NULL, auth[0] ? (DWORD)-1L : 0, NULL, 0)) {
        DWORD status = 0, slen = sizeof(status);
        HttpQueryInfoW(req, HTTP_QUERY_STATUS_CODE | HTTP_QUERY_FLAG_NUMBER, &status, &slen, NULL);
        if (status >= 200 && status < 300) {
            wchar_t tmp[MAX_PATH];
            _snwprintf(tmp, MAX_PATH, L"%s.part", destPath);
            tmp[MAX_PATH - 1] = 0;
            FILE *f = _wfopen(tmp, L"wb");
            if (f) {
                char chunk[16384];
                DWORD got = 0;
                size_t total = 0;
                ok = 1;
                while (InternetReadFile(req, chunk, sizeof(chunk), &got) && got > 0) {
                    total += got;
                    if (total > maxBytes || fwrite(chunk, 1, got, f) != got) {
                        ok = 0;
                        break;
                    }
                }
                if (fclose(f) != 0) ok = 0;
                if (ok)
                    ok = MoveFileExW(tmp, destPath, MOVEFILE_REPLACE_EXISTING) != 0;
                else
                    DeleteFileW(tmp);
            }
        }
    }
    InternetCloseHandle(req);
    InternetCloseHandle(conn);
    InternetCloseHandle(inet);
    return ok;
}
#endif
