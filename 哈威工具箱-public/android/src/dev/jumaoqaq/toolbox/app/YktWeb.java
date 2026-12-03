package dev.jumaoqaq.toolbox.app;

import android.app.Activity;
import android.view.ViewGroup;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import java.util.HashMap;
import java.util.LinkedList;
import java.util.Map;

/**
 * 用一个隐藏的 WebView 发雨课堂请求。
 *
 * <p>为什么不用 HttpURLConnection：在这台机器上 POST /api/v3/user/login/app 会收到一个
 * 没有 Server 头、Content-Length 为 0 的 404，而同一个请求用浏览器和 curl 都是正常的 200。
 * 那个 404 是中间层（CDN / 网关）吐的，改请求头改不掉。WebView 走的是 Chromium 的网络栈，
 * 和浏览器行为一致，能绕开这一层；顺带 Cookie 由 CookieManager 自己管，不用手拼。</p>
 *
 * <p>约束：只能在主线程调用，WebView 必须挂到窗口上才会真的加载页面。</p>
 */
public class YktWeb {

    public interface Cb {
        void ok(String text);

        void fail(String msg);
    }

    private static WebView web;
    private static Activity host;
    private static boolean ready;
    private static int seq;

    private static final Map<String, Cb> pending = new HashMap<String, Cb>();
    private static final LinkedList<Task> queue = new LinkedList<Task>();

    private static class Task {
        final String method;
        final String path;
        final String body;
        final String ref;
        final Cb cb;

        Task(String m, String p, String b, String r, Cb c) {
            method = m;
            path = p;
            body = b;
            ref = r;
            cb = c;
        }
    }

    /**
     * 页面里的 fetch 通道。凭据用 same-origin，Cookie 会自己带上。
     *
     * <p>第 4 参 ref 是 Referer：fetch 不允许手动设 Referer 头，但允许 referrer 选项
     * （须和页面同源）。考试 cover/gen_token 服务端校验来路，不带会被拒。</p>
     */
    private static final String JS_CALL =
            "(function(id,method,path,enc,ref){"
                    + "var opt={method:method,credentials:'same-origin',"
                    + "headers:{'content-type':'application/json','xtbz':'ykt','x-client':'app'}};"
                    + "if(ref&&ref.length){opt.referrer=decodeURIComponent(ref);}"
                    // csrftoken 不是 HttpOnly，JS 能读到；Django 只比对 header 和 Cookie 是否一致
                    + "var m=document.cookie.match(/csrftoken=([^;]+)/);"
                    + "if(m){opt.headers['x-csrftoken']=m[1];}"
                    + "if(enc&&enc.length){opt.body=decodeURIComponent(enc);}"
                    + "fetch(path,opt).then(function(r){"
                    + "return r.text().then(function(t){window.YktBridge.done(id,r.status,r.url,t);});"
                    + "}).catch(function(e){window.YktBridge.error(id,''+e);});"
                    + "})";

    // ================= 通道 =================

    public static void call(final Activity a, final String method, final String path,
                            final String body, final Cb cb) {
        call(a, method, path, body, null, cb);
    }

    /** 带 Referer 的请求（考试 cover/gen_token 要校验来路）。 */
    public static void call(final Activity a, final String method, final String path,
                            final String body, final String referrer, final Cb cb) {
        a.runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (web == null || host != a) init(a);
                if (!ready) {
                    queue.add(new Task(method, path, body, referrer, cb));
                    return;
                }
                fire(method, path, body, referrer, cb);
            }
        });
    }

    private static void init(Activity a) {
        host = a;
        ready = false;

        web = new WebView(a);
        WebSettings st = web.getSettings();
        st.setJavaScriptEnabled(true);
        st.setDomStorageEnabled(true);
        st.setCacheMode(WebSettings.LOAD_DEFAULT);
        web.addJavascriptInterface(new Bridge(), "YktBridge");
        web.setWebViewClient(new WebViewClient() {
            /**
             * 这个页面未登录时会不停跳到移动版登录页（/m/v2 和 /web/?next=... 来回踢），
             * 每跳一次 JS 上下文就被销毁一次，发出去的 fetch 永远回不来。
             * 所以这里一律拦下，让文档停在原地，只当一个同源的宿主页面用。
             */
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, String url) {
                return true;
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView v,
                                                    android.webkit.WebResourceRequest req) {
                return true;
            }

            @Override
            public void onPageFinished(WebView v, String url) {
                super.onPageFinished(v, url);
                if (ready) return;
                android.util.Log.i("YktWeb", "pageFinished " + url);
                ready = true;
                // 等首屏脚本跑完再发，太早的话页面还没稳定
                v.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        drain();
                    }
                }, 600);
            }

            @Override
            public void onReceivedError(WebView v, int code, String desc, String url) {
                android.util.Log.w("YktWeb", "pageError " + code + " " + desc + " " + url);
            }
        });

        // 必须留在可视区域内：放到屏幕外会被 Chromium 当成后台页，JS 和 fetch 会被节流到不执行。
        // 用 1x1 + 近乎全透明放在左上角，用户看不见，但页面仍算可见。
        FrameLayout holder = new FrameLayout(a);
        holder.setLayoutParams(new ViewGroup.LayoutParams(1, 1));
        holder.setX(0);
        holder.setY(0);
        holder.setAlpha(0.01f);
        holder.addView(web, new FrameLayout.LayoutParams(1, 1));
        ViewGroup root = (ViewGroup) a.getWindow().getDecorView();
        root.addView(holder);

        // 不加载远端页面：那个页面未登录会 302 到移动版登录页，跳一次 JS 上下文就没了。
        // 用一个本地空白页，把 baseUrl 设成雨课堂域名 —— origin 对了，相对路径的 fetch
        // 就是同源请求，Cookie 也会自动带上。
        web.loadDataWithBaseURL(Ykt.BASE + "/",
                "<!DOCTYPE html><html><head><meta charset=\"utf-8\"></head><body></body></html>",
                "text/html", "UTF-8", null);

        // 页面要是加载不出来（断网、被拦），队伍会永远堵着，这里兜一个上限
        web.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (ready) return;
                ready = true;
                drain();
            }
        }, 8000);
    }

    private static void drain() {
        while (!queue.isEmpty()) {
            Task t = queue.poll();
            fire(t.method, t.path, t.body, t.ref, t.cb);
        }
    }

    private static void fire(String method, String path, String body, String ref, Cb cb) {
        final String id = "r" + (seq++);
        if (cb != null) pending.put(id, cb);
        // body 里全是引号和反斜杠，直接拼进 JS 字符串会被二次转义，JSON 当场就坏了
        // （假 ticket 没特殊字符所以看不出来，真 ticket 一上就 404）。
        // 走 URL 编码再由 JS 解码，是唯一不踩转义坑的传法。
        String enc = "";
        if (body != null) {
            try {
                enc = java.net.URLEncoder.encode(body, "UTF-8").replace("+", "%20");
            } catch (Exception e) {
                enc = "";
            }
        }
        String refEnc = "";
        if (ref != null) {
            try {
                refEnc = java.net.URLEncoder.encode(ref, "UTF-8").replace("+", "%20");
            } catch (Exception e) {
                refEnc = "";
            }
        }
        String js = JS_CALL + "('" + id + "','" + method + "','" + path + "','" + enc
                + "','" + refEnc + "');";
        android.util.Log.i("YktWeb", "fire " + method + " " + path + " enc=" + enc);
        web.evaluateJavascript(js, new android.webkit.ValueCallback<String>() {
            @Override
            public void onReceiveValue(String value) {
                android.util.Log.i("YktWeb", "eval-> " + value);
            }
        });

        // fetch 要是被 CORS 或网络卡住，回调永远不来，这里兜个底
        final String tid = id;
        web.postDelayed(new Runnable() {
            @Override
            public void run() {
                Cb c = pending.remove(tid);
                if (c != null) {
                    android.util.Log.w("YktWeb", "timeout " + tid);
                    c.fail("请求超时");
                }
            }
        }, 25000);
    }

    /** 桥方法只能在 WebView 线程回调，转回主线程再分发。 */
    private static class Bridge {
        @JavascriptInterface
        public void done(final String id, final int status, final String url, final String text) {
            if (host == null) return;
            host.runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    Cb cb = pending.remove(id);
                    android.util.Log.i("YktWeb", "done " + id + " status=" + status
                            + " url=" + url + " body=" + text);
                    if (cb == null) return;
                    if (status >= 400) cb.fail("HTTP " + status);
                    else cb.ok(text);
                }
            });
        }

        @JavascriptInterface
        public void error(final String id, final String msg) {
            if (host == null) return;
            host.runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    Cb cb = pending.remove(id);
                    if (cb != null) cb.fail(msg);
                }
            });
        }
    }

    // ================= Cookie =================

    public static String cookie() {
        String ck = android.webkit.CookieManager.getInstance().getCookie(Ykt.BASE);
        return ck == null ? "" : ck;
    }

    /**
     * 把持久化的 "k=v; k2=v2" 写回 CookieManager。
     * 为什么需要：WebView 的 Cookie 不会跨进程存活，应用被杀掉后 getCookie 返回空，
     * 表现就是「明明登录过，重开却拉不到数据」。
     */
    public static void setCookie(String raw) {
        if (raw == null || raw.length() == 0) return;
        android.webkit.CookieManager cm = android.webkit.CookieManager.getInstance();
        cm.setAcceptCookie(true);
        for (String kv : raw.split(";")) {
            String s = kv.trim();
            if (s.length() > 2 && s.indexOf('=') > 0) {
                cm.setCookie(Ykt.BASE + "/", s);
            }
        }
        cm.flush();
    }

    public static void clearCookie() {
        android.webkit.CookieManager cm = android.webkit.CookieManager.getInstance();
        cm.removeAllCookies(null);
        cm.flush();
    }
}
