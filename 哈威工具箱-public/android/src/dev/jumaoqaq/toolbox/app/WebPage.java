package dev.jumaoqaq.toolbox.app;

import android.app.Activity;
import android.graphics.Bitmap;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * App 内嵌网页（2.3.0）：目前给「哈小工」用。
 * WebView 自持返回历史：页面在栈顶时按返回键先走网页后退。
 */
public class WebPage {

    private static WebView active;

    public static View build(final Activity a, final String url, String title) {
        final LinearLayout inner = Ui.column(a);
        final TextView tip = Ui.tv(a, "正在加载 " + title + "…", 13, Ui.TEXT_HINT, false);
        tip.setGravity(android.view.Gravity.CENTER);
        tip.setPadding(0, Ui.dp(a, 24), 0, 0);
        inner.addView(tip);

        final WebView wv = new WebView(a);
        wv.getSettings().setJavaScriptEnabled(true);
        wv.getSettings().setDomStorageEnabled(true);
        wv.setBackgroundColor(0xFFFFFFFF);
        wv.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String u) {
                if (tip.getParent() instanceof ViewGroup) {
                    ((ViewGroup) tip.getParent()).removeView(tip);
                }
            }

            @Override
            public void onPageStarted(WebView view, String u, Bitmap favicon) {
                tip.setText("正在加载…");
                if (tip.getParent() == null) inner.addView(tip, 0);
            }
        });

        // WebView 默认不处理下载——点「下载」按钮是静默无反应（2.3.x 修）。
        // http(s) 交给系统下载管理器（通知栏可见、存公共下载目录），其它丢给浏览器。
        wv.setDownloadListener(new android.webkit.DownloadListener() {
            @Override
            public void onDownloadStart(String url, String userAgent,
                    String contentDisposition, String mimeType, long length) {
                try {
                    android.app.DownloadManager.Request rq = new android.app.DownloadManager.Request(
                            android.net.Uri.parse(url));
                    rq.setNotificationVisibility(
                            android.app.DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
                    String fn = android.webkit.URLUtil.guessFileName(url, contentDisposition, mimeType);
                    // 无 content-disposition 且服务器 mime 泛化成 octet-stream 时会猜成 .bin，
                    // URL 后缀明摆着是 apk 就直接用 URL 里的文件名
                    if (fn.endsWith(".bin") && url.toLowerCase().endsWith(".apk")) {
                        fn = url.substring(url.lastIndexOf('/') + 1);
                    }
                    rq.setDestinationInExternalPublicDir(
                            android.os.Environment.DIRECTORY_DOWNLOADS, fn);
                    if (mimeType != null && mimeType.length() > 0) rq.setMimeType(mimeType);
                    android.app.DownloadManager dm = (android.app.DownloadManager)
                            a.getSystemService(android.content.Context.DOWNLOAD_SERVICE);
                    dm.enqueue(rq);
                    // 下载交给系统了，WebView 不会导航——把「正在加载」提示撤掉
                    if (tip.getParent() instanceof ViewGroup) {
                        ((ViewGroup) tip.getParent()).removeView(tip);
                    }
                    android.widget.Toast.makeText(a, "开始下载，完成后在通知栏查看",
                            android.widget.Toast.LENGTH_SHORT).show();
                } catch (Exception e) {
                    try {
                        a.startActivity(new android.content.Intent(
                                android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)));
                    } catch (Exception e2) {
                        android.widget.Toast.makeText(a, "下载失败，请到浏览器打开",
                                android.widget.Toast.LENGTH_SHORT).show();
                    }
                }
            }
        });
        inner.addView(wv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        wv.loadUrl(url);

        // 挂在窗口上才算当前页，返回键才归它管
        wv.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(View v) {
                active = wv;
            }

            @Override
            public void onViewDetachedFromWindow(View v) {
                if (active == wv) active = null;
            }
        });
        return inner;
    }

    /** 返回键处理：当前页是 WebView 且有历史时走网页后退。 */
    public static boolean back() {
        WebView wv = active;
        if (wv != null && wv.isAttachedToWindow() && wv.canGoBack()) {
            wv.goBack();
            return true;
        }
        return false;
    }
}
