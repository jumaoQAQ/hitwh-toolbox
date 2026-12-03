package dev.jumaoqaq.toolbox.app;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 极简 HTTP 客户端 + JSON 解析，只依赖 framework，不引第三方库。 */
public class Net {

    public static final String API = "https://teacher-rating-api.pages.dev";

    public interface Cb {
        void ok(Object json);

        void fail(String msg);
    }

    /** 在后台线程发起请求，回到主线程回调。 */
    public static void call(final String method, final String path, final String body,
                            final String token, final Cb cb) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    String txt = request(method, path, body, token);
                    final Object j = Json.parse(txt);
                    android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
                    h.post(new Runnable() {
                        @Override
                        public void run() {
                            cb.ok(j);
                        }
                    });
                } catch (final Exception e) {
                    final String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                    android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
                    h.post(new Runnable() {
                        @Override
                        public void run() {
                            cb.fail(msg);
                        }
                    });
                }
            }
        }).start();
    }

    /** 抓任意 URL 的原始文本（用于读网页版 index.html 里的版本号）。 */
    public interface CbText {
        void ok(String text);

        void fail(String msg);
    }

    public static void getText(final String fullUrl, final CbText cb) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final String txt = fetchText(fullUrl);
                    new android.os.Handler(android.os.Looper.getMainLooper()).post(new Runnable() {
                        @Override
                        public void run() {
                            cb.ok(txt);
                        }
                    });
                } catch (final Exception e) {
                    final String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                    new android.os.Handler(android.os.Looper.getMainLooper()).post(new Runnable() {
                        @Override
                        public void run() {
                            cb.fail(msg);
                        }
                    });
                }
            }
        }).start();
    }

    public static String fetchText(String fullUrl) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(fullUrl).openConnection();
        c.setRequestMethod("GET");
        c.setConnectTimeout(12000);
        c.setReadTimeout(12000);
        c.setRequestProperty("accept", "text/html,*/*");
        c.setRequestProperty("cache-control", "no-cache");
        int code = c.getResponseCode();
        String txt = read(code >= 400 ? c.getErrorStream() : c.getInputStream());
        if (code >= 400) throw new IOException("请求失败（" + code + "）");
        return txt;
    }

    public static String request(String method, String path, String body, String token) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(API + path).openConnection();
        c.setRequestMethod(method);
        c.setConnectTimeout(15000);
        c.setReadTimeout(15000);
        c.setRequestProperty("content-type", "application/json");
        c.setRequestProperty("accept", "application/json");
        if (token != null && token.length() > 0) {
            c.setRequestProperty("authorization", "Bearer " + token);
        }
        if (body != null) {
            c.setDoOutput(true);
            OutputStream os = c.getOutputStream();
            os.write(body.getBytes("UTF-8"));
            os.close();
        }
        int code = c.getResponseCode();
        InputStream is = code >= 400 ? c.getErrorStream() : c.getInputStream();
        String txt = read(is);
        if (code >= 400) {
            String msg = "请求失败（" + code + "）";
            try {
                Map<String, Object> m = Json.obj(Json.parse(txt));
                if (m != null && m.containsKey("message")) msg = Json.str(m, "message", msg);
            } catch (Exception ignore) {
            }
            throw new IOException(msg);
        }
        return txt;
    }

    private static String read(InputStream is) throws IOException {
        if (is == null) return "";
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = is.read(buf)) > 0) bo.write(buf, 0, n);
        is.close();
        return new String(bo.toByteArray(), "UTF-8");
    }

    /** 后台把 URL 内容下载到文件（App 自动更新拉 apk 用）。ok 回调带字节数。 */
    public static void downloadToFile(final String fullUrl, final java.io.File out,
                                      final CbText cb) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                Exception err = null;
                long total = 0;
                try {
                    HttpURLConnection c = (HttpURLConnection) new URL(fullUrl).openConnection();
                    c.setRequestMethod("GET");
                    c.setConnectTimeout(15000);
                    c.setReadTimeout(30000);
                    InputStream is = c.getInputStream();
                    java.io.File dir = out.getParentFile();
                    if (dir != null && !dir.isDirectory()) dir.mkdirs();
                    java.io.FileOutputStream fo = new java.io.FileOutputStream(out);
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = is.read(buf)) > 0) { fo.write(buf, 0, n); total += n; }
                    fo.close();
                    is.close();
                    if (total < 1024) throw new IOException("下载内容过小（" + total + " B）");
                } catch (Exception e) {
                    err = e;
                    //noinspection ResultOfMethodCallIgnored
                    out.delete();
                }
                final Exception ferr = err;
                final long ftotal = total;
                new android.os.Handler(android.os.Looper.getMainLooper()).post(new Runnable() {
                    @Override
                    public void run() {
                        if (ferr == null) cb.ok(ftotal + " bytes");
                        else cb.fail(ferr.getMessage() == null
                                ? ferr.getClass().getSimpleName() : ferr.getMessage());
                    }
                });
            }
        }).start();
    }

    /**
     * 交给系统 DownloadManager 直接下载到公共「下载」目录，通知栏可见，
     * 完成通知点开即可安装 apk。成功入队返回 true，失败返回 false 由调用方兜底。
     */
    public static boolean downloadToPublic(android.content.Context c, String url, String fileName) {
        try {
            android.app.DownloadManager.Request rq = new android.app.DownloadManager.Request(
                    android.net.Uri.parse(url));
            rq.setNotificationVisibility(
                    android.app.DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            rq.setDestinationInExternalPublicDir(
                    android.os.Environment.DIRECTORY_DOWNLOADS, fileName);
            rq.setMimeType("application/vnd.android.package-archive");
            android.app.DownloadManager dm = (android.app.DownloadManager)
                    c.getSystemService(android.content.Context.DOWNLOAD_SERVICE);
            dm.enqueue(rq);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    // ================= JSON =================

    public static class Json {

        public static Object parse(String s) {
            if (s == null) return null;
            P p = new P(s);
            p.ws();
            Object v = p.val();
            return v;
        }

        @SuppressWarnings("unchecked")
        public static Map<String, Object> obj(Object o) {
            return o instanceof Map ? (Map<String, Object>) o : new LinkedHashMap<String, Object>();
        }

        @SuppressWarnings("unchecked")
        public static List<Object> arr(Object o) {
            return o instanceof List ? (List<Object>) o : new ArrayList<Object>();
        }

        public static List<Object> arr(Map<String, Object> m, String key) {
            Object v = m.get(key);
            return arr(v);
        }

        public static String str(Map<String, Object> m, String key, String def) {
            if (m == null) return def;
            Object v = m.get(key);
            if (v == null) return def;
            if (v instanceof String) return (String) v;
            if (v instanceof Double) return Calc.num((Double) v);
            // Long 不走 Calc.num（double 途径），直接原样输出
            return String.valueOf(v);
        }

        public static double num(Map<String, Object> m, String key, double def) {
            if (m == null) return def;
            Object v = m.get(key);
            if (v instanceof Number) return ((Number) v).doubleValue();
            if (v instanceof String) return Calc.parse((String) v);
            return def;
        }

        public static long lng(Map<String, Object> m, String key, long def) {
            double d = num(m, key, Double.NaN);
            return Double.isNaN(d) ? def : (long) d;
        }

        public static boolean bool(Map<String, Object> m, String key, boolean def) {
            if (m == null) return def;
            Object v = m.get(key);
            if (v instanceof Boolean) return (Boolean) v;
            // 后端 SQLite 的布尔值序列化成 0/1，这里必须兼容，否则管理员永远是 false
            if (v instanceof Number) return ((Number) v).doubleValue() != 0;
            if (v instanceof String) {
                String s = ((String) v).trim();
                return "1".equals(s) || "true".equalsIgnoreCase(s);
            }
            return def;
        }

        /** 把 parse 出来的 Map/List 序列化回 JSON 文本（给本地缓存用，与 parse 配对）。 */
        public static String write(Object v) {
            StringBuilder sb = new StringBuilder();
            wr(v, sb);
            return sb.toString();
        }

        @SuppressWarnings("unchecked")
        private static void wr(Object v, StringBuilder sb) {
            if (v == null) {
                sb.append("null");
            } else if (v instanceof Map) {
                sb.append('{');
                boolean first = true;
                for (Map.Entry<String, Object> e : ((Map<String, Object>) v).entrySet()) {
                    if (!first) sb.append(',');
                    first = false;
                    wr(e.getKey(), sb);
                    sb.append(':');
                    wr(e.getValue(), sb);
                }
                sb.append('}');
            } else if (v instanceof List) {
                sb.append('[');
                boolean first = true;
                for (Object o : (List<Object>) v) {
                    if (!first) sb.append(',');
                    first = false;
                    wr(o, sb);
                }
                sb.append(']');
            } else if (v instanceof Number || v instanceof Boolean) {
                sb.append(v.toString());
            } else {
                String s = String.valueOf(v);
                sb.append('"');
                for (int i = 0; i < s.length(); i++) {
                    char ch = s.charAt(i);
                    if (ch == '"' || ch == '\\') sb.append('\\').append(ch);
                    else if (ch == '\n') sb.append("\\n");
                    else if (ch == '\r') sb.append("\\r");
                    else if (ch == '\t') sb.append("\\t");
                    else sb.append(ch);
                }
                sb.append('"');
            }
        }

        private static class P {
            private final String s;
            private int i;

            P(String s) {
                this.s = s;
            }

            void ws() {
                while (i < s.length()) {
                    char c = s.charAt(i);
                    if (c == ' ' || c == '\n' || c == '\r' || c == '\t') i++;
                    else break;
                }
            }

            Object val() {
                ws();
                if (i >= s.length()) return null;
                char c = s.charAt(i);
                if (c == '{') return object();
                if (c == '[') return array();
                if (c == '"') return string();
                if (c == 't' && s.startsWith("true", i)) {
                    i += 4;
                    return Boolean.TRUE;
                }
                if (c == 'f' && s.startsWith("false", i)) {
                    i += 5;
                    return Boolean.FALSE;
                }
                if (c == 'n' && s.startsWith("null", i)) {
                    i += 4;
                    return null;
                }
                return number();
            }

            Map<String, Object> object() {
                Map<String, Object> m = new LinkedHashMap<String, Object>();
                i++;
                ws();
                if (i < s.length() && s.charAt(i) == '}') {
                    i++;
                    return m;
                }
                while (i < s.length()) {
                    ws();
                    if (i >= s.length() || s.charAt(i) != '"') break;
                    String k = string();
                    ws();
                    if (i < s.length() && s.charAt(i) == ':') i++;
                    Object v = val();
                    m.put(k, v);
                    ws();
                    if (i < s.length() && s.charAt(i) == ',') {
                        i++;
                        continue;
                    }
                    if (i < s.length() && s.charAt(i) == '}') {
                        i++;
                        break;
                    }
                    break;
                }
                return m;
            }

            List<Object> array() {
                List<Object> a = new ArrayList<Object>();
                i++;
                ws();
                if (i < s.length() && s.charAt(i) == ']') {
                    i++;
                    return a;
                }
                while (i < s.length()) {
                    Object v = val();
                    a.add(v);
                    ws();
                    if (i < s.length() && s.charAt(i) == ',') {
                        i++;
                        continue;
                    }
                    if (i < s.length() && s.charAt(i) == ']') {
                        i++;
                        break;
                    }
                    break;
                }
                return a;
            }

            String string() {
                StringBuilder b = new StringBuilder();
                i++;
                while (i < s.length()) {
                    char c = s.charAt(i++);
                    if (c == '"') break;
                    if (c == '\\' && i < s.length()) {
                        char e = s.charAt(i++);
                        switch (e) {
                            case 'n':
                                b.append('\n');
                                break;
                            case 't':
                                b.append('\t');
                                break;
                            case 'r':
                                b.append('\r');
                                break;
                            case 'b':
                                b.append('\b');
                                break;
                            case 'f':
                                b.append('\f');
                                break;
                            case 'u':
                                if (i + 4 <= s.length()) {
                                    try {
                                        b.append((char) Integer.parseInt(s.substring(i, i + 4), 16));
                                        i += 4;
                                    } catch (Exception ignore) {
                                    }
                                }
                                break;
                            default:
                                b.append(e);
                        }
                    } else {
                        b.append(c);
                    }
                }
                return b.toString();
            }

            Object number() {
                int st = i;
                while (i < s.length()) {
                    char c = s.charAt(i);
                    if ((c >= '0' && c <= '9') || c == '-' || c == '+' || c == '.' || c == 'e' || c == 'E') i++;
                    else break;
                }
                if (st == i) {
                    i++;
                    return null;
                }
                String t = s.substring(st, i);
                // 纯整数优先 Long：雨课堂的 id 是 18-19 位 long，double 只有 15-16 位
                // 有效数字，丢精度会让 leaf_type_id / slideshow_id 直接错掉
                if (t.indexOf('.') < 0 && t.indexOf('e') < 0 && t.indexOf('E') < 0) {
                    try {
                        return Long.valueOf(t);
                    } catch (Exception tooBig) {
                        // 超过 long 范围就退回 double
                    }
                }
                try {
                    return Double.valueOf(t);
                } catch (Exception e) {
                    return null;
                }
            }
        }
    }
}
