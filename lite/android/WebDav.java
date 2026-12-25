package cc.catsuki.nekoplay.lite;

import android.util.Base64;
import android.util.Xml;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import javax.net.ssl.SSLSocketFactory;
import org.json.*;
import org.xmlpull.v1.XmlPullParser;

final class WebDav {
    private static final Set<String> AUDIO =
        new HashSet<>(Arrays.asList("mp3", "flac", "wav", "m4a", "aac", "ogg", "opus", "alac", "mp4"));

    static String authHeader(String user, String pass) {
        if (user == null || user.isEmpty()) return null;
        byte[] raw = (user + ":" + (pass == null ? "" : pass)).getBytes(StandardCharsets.UTF_8);
        return "Basic " + Base64.encodeToString(raw, Base64.NO_WRAP);
    }

    static String hash(String s) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(16);
            for (int i = 0; i < 8; i++)
                sb.append(String.format(Locale.ROOT, "%02x", d[i]));
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(s.hashCode());
        }
    }

    static String decodePath(String raw) {
        try {
            return URLDecoder.decode(raw.replace("+", "%2B"), "UTF-8");
        } catch (Exception e) {
            return raw;
        }
    }

    static String pathOnly(String href) {
        int scheme = href.indexOf("://");
        if (scheme >= 0) {
            int slash = href.indexOf('/', scheme + 3);
            return slash >= 0 ? href.substring(slash) : "/";
        }
        return href;
    }

    static String normalize(String p) {
        String d = decodePath(pathOnly(p));
        while (d.length() > 1 && d.endsWith("/")) d = d.substring(0, d.length() - 1);
        return d;
    }

    // Idempotent percent-encoding for UTF-8 paths (aligned with NEKOPLAY Dav.kt encPath, PR #310).
    static String encPath(String s) {
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        StringBuilder out = new StringBuilder(b.length + 16);
        for (int i = 0; i < b.length; i++) {
            int c = b[i] & 0xff;
            boolean ok;
            if (c == '%') {
                ok = i + 2 < b.length && isHex(b[i + 1] & 0xff) && isHex(b[i + 2] & 0xff);
            } else {
                ok = c >= '!' && c <= '~' && "\"<>^`{|}".indexOf(c) < 0;
            }
            if (ok)
                out.append((char)c);
            else
                out.append(String.format(Locale.ROOT, "%%%02X", c));
        }
        return out.toString();
    }

    private static boolean isHex(int c) {
        return (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
    }

    static JSONObject list(String baseUrl, String relPath, String user, String pass) throws Exception {
        URL u = new URL(baseUrl);
        boolean https = "https".equalsIgnoreCase(u.getProtocol());
        String host = u.getHost();
        int port = u.getPort() > 0 ? u.getPort() : (https ? 443 : 80);
        String rawTarget = (relPath != null && !relPath.isEmpty()) ? relPath : (u.getPath().isEmpty() ? "/" : u.getPath());
        if (!rawTarget.startsWith("/")) rawTarget = "/" + rawTarget;
        String target = encPath(rawTarget);
        String hostHeader = (u.getPort() > 0) ? (host + ":" + port) : host;
        byte[] body =
            ("<?xml version=\"1.0\" encoding=\"utf-8\"?><d:propfind xmlns:d=\"DAV:\"><d:prop><d:resourcetype/></d:prop></d:propfind>")
                .getBytes(StandardCharsets.UTF_8);
        String auth = authHeader(user, pass);
        StringBuilder req = new StringBuilder();
        req.append("PROPFIND ").append(target).append(" HTTP/1.1\r\n");
        req.append("Host: ").append(hostHeader).append("\r\n");
        req.append("User-Agent: NEKOPLAY-Lite/0.8.6\r\n");
        req.append("Depth: 1\r\n");
        req.append("Content-Type: application/xml; charset=utf-8\r\n");
        req.append("Content-Length: ").append(body.length).append("\r\n");
        if (auth != null) req.append("Authorization: ").append(auth).append("\r\n");
        req.append("Connection: close\r\n\r\n");

        Socket sock = https ? SSLSocketFactory.getDefault().createSocket() : new Socket();
        sock.connect(new InetSocketAddress(host, port), 12000);
        sock.setSoTimeout(15000);
        String xml;
        try {
            OutputStream out = sock.getOutputStream();
            out.write(req.toString().getBytes(StandardCharsets.US_ASCII));
            out.write(body);
            out.flush();
            BufferedInputStream in = new BufferedInputStream(sock.getInputStream());
            String statusLine = readLine(in);
            if (statusLine == null) throw new IOException("Empty response");
            String[] parts = statusLine.split(" ");
            int code = parts.length > 1 ? Integer.parseInt(parts[1]) : 0;
            boolean chunked = false;
            int contentLen = -1;
            String line;
            while ((line = readLine(in)) != null && !line.isEmpty()) {
                int colon = line.indexOf(':');
                if (colon > 0) {
                    String k = line.substring(0, colon).trim().toLowerCase(Locale.ROOT);
                    String v = line.substring(colon + 1).trim();
                    if (k.equals("transfer-encoding") && v.toLowerCase(Locale.ROOT).contains("chunked")) chunked = true;
                    if (k.equals("content-length")) contentLen = Integer.parseInt(v);
                }
            }
            if (code < 200 || code >= 300) throw new IOException("HTTP " + code);
            byte[] resp = chunked ? readChunked(in) : readBody(in, contentLen);
            xml = new String(resp, StandardCharsets.UTF_8);
        } finally {
            try {
                sock.close();
            } catch (Exception ignored) {
            }
        }
        JSONArray dirs = new JSONArray(), files = new JSONArray();
        parsePropfind(xml, target, dirs, files);
        JSONArray all = new JSONArray();
        for (int i = 0; i < dirs.length(); i++) all.put(dirs.get(i));
        for (int i = 0; i < files.length(); i++) all.put(files.get(i));
        return Playback.obj("type", "davList", "path", target, "entries", all, "error", "");
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        int b, prev = -1;
        while ((b = in.read()) != -1) {
            if (b == '\n') break;
            if (prev == '\r') buf.write('\r');
            if (b != '\r') buf.write(b);
            prev = b;
        }
        if (b == -1 && buf.size() == 0) return null;
        return buf.toString("ISO-8859-1");
    }

    private static byte[] readBody(InputStream in, int contentLen) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int limit = 4 * 1024 * 1024, total = 0;
        while (contentLen < 0 || total < contentLen) {
            int want = contentLen < 0 ? buf.length : Math.min(buf.length, contentLen - total);
            int n = in.read(buf, 0, want);
            if (n <= 0) break;
            total += n;
            if (total > limit) throw new IOException("Response too large");
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    private static byte[] readChunked(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int limit = 4 * 1024 * 1024, total = 0;
        while (true) {
            String lenLine = readLine(in);
            if (lenLine == null) break;
            int semi = lenLine.indexOf(';');
            if (semi >= 0) lenLine = lenLine.substring(0, semi);
            int sz = Integer.parseInt(lenLine.trim(), 16);
            if (sz <= 0) break;
            int rem = sz;
            while (rem > 0) {
                int n = in.read(buf, 0, Math.min(buf.length, rem));
                if (n <= 0) throw new EOFException();
                total += n;
                if (total > limit) throw new IOException("Response too large");
                out.write(buf, 0, n);
                rem -= n;
            }
            readLine(in);
        }
        return out.toByteArray();
    }

    private static void parsePropfind(String xml, String reqPath, JSONArray dirs, JSONArray files) throws Exception {
        XmlPullParser p = Xml.newPullParser();
        p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true);
        p.setInput(new StringReader(xml));
        String reqNorm = normalize(reqPath);
        boolean inResp = false;
        String href = null;
        boolean isDir = false;
        int ev = p.getEventType();
        while (ev != XmlPullParser.END_DOCUMENT) {
            if (ev == XmlPullParser.START_TAG) {
                String tag = p.getName();
                if ("response".equalsIgnoreCase(tag)) {
                    inResp = true;
                    href = null;
                    isDir = false;
                } else if (inResp && "href".equalsIgnoreCase(tag) && href == null) {
                    href = p.nextText().trim();
                } else if (inResp && "collection".equalsIgnoreCase(tag)) {
                    isDir = true;
                }
            } else if (ev == XmlPullParser.END_TAG && "response".equalsIgnoreCase(p.getName()) && inResp) {
                inResp = false;
                if (href != null && !href.isEmpty() && !normalize(href).equalsIgnoreCase(reqNorm)) {
                    String pp = pathOnly(href);
                    if (pp.endsWith("/")) isDir = true;
                    String dec = normalize(pp);
                    int sl = dec.lastIndexOf('/');
                    String name = sl >= 0 ? dec.substring(sl + 1) : dec;
                    if (!name.isEmpty()) {
                        if (isDir) {
                            dirs.put(Playback.obj("name", name, "href", pp, "dir", true));
                        } else {
                            int dot = name.lastIndexOf('.');
                            String ext = dot > 0 ? name.substring(dot + 1).toLowerCase(Locale.ROOT) : "";
                            if (AUDIO.contains(ext)) {
                                String stem = name.substring(0, dot);
                                String title = stem, artist = "WebDAV";
                                int sep = stem.indexOf(" - ");
                                if (sep > 0 && sep + 3 < stem.length()) {
                                    artist = stem.substring(0, sep).trim();
                                    title = stem.substring(sep + 3).trim();
                                }
                                files.put(Playback.obj("name", name, "href", pp, "dir", false, "title", title,
                                                       "artist", artist, "format", ext.toUpperCase(Locale.ROOT)));
                            }
                        }
                    }
                }
            }
            ev = p.next();
        }
    }

    static boolean download(String baseUrl, String href, String user, String pass, File dest, long maxBytes) {
        HttpURLConnection conn = null;
        try {
            URL base = new URL(baseUrl);
            URL target = new URL(base.getProtocol(), base.getHost(), base.getPort(), encPath(pathOnly(href)));
            conn = (HttpURLConnection)target.openConnection();
            conn.setConnectTimeout(12000);
            conn.setReadTimeout(20000);
            conn.setRequestProperty("User-Agent", "NEKOPLAY-Lite/0.8.6");
            String auth = authHeader(user, pass);
            if (auth != null) conn.setRequestProperty("Authorization", auth);
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) return false;
            File parent = dest.getParentFile();
            if (parent != null) parent.mkdirs();
            File tmp = new File(dest.getPath() + ".part");
            try (InputStream in = conn.getInputStream(); FileOutputStream out = new FileOutputStream(tmp)) {
                byte[] buf = new byte[16384];
                long total = 0;
                for (int n; (n = in.read(buf)) != -1;) {
                    total += n;
                    if (total > maxBytes) {
                        tmp.delete();
                        return false;
                    }
                    out.write(buf, 0, n);
                }
            }
            if (dest.exists()) dest.delete();
            return tmp.renameTo(dest);
        } catch (Exception e) {
            return false;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    static void pruneCache(File dir, long maxBytes) {
        File[] files = dir.listFiles();
        if (files == null) return;
        long total = 0;
        for (File f : files) total += f.length();
        if (total <= maxBytes) return;
        Arrays.sort(files, (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
        for (File f : files) {
            if (total <= maxBytes * 3 / 4) break;
            long sz = f.length();
            if (f.delete()) total -= sz;
        }
    }
}
