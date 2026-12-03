package dev.jumaoqaq.toolbox.app;

import android.app.Activity;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * 下载管理（2.3.0）：把导出的课件集中列出来，点一条弹「选择打开方式」。
 * 两个来源：①公共「下载/哈威工具箱课件/」（MediaStore，Android 10+ 可见）；
 * ②应用外部私有目录 课件/（旧版本导出遗留，通过 FileProvider 打开）。
 */
public class DownloadPage {

    private static class Item {
        String name;
        long size;
        long at;
        Uri uri;      // content:// 已可直接打开
        File file;    // 或本地文件（走 FileProvider）
        boolean pub;  // true=公共目录
    }

    public static View build(final Activity a, final MainActivity host) {
        LinearLayout inner = Ui.column(a);
        TextView tip = Ui.hint(a, "这里列出所有导出过的课件。点一个选择用哪个应用打开，点「删除」移除文件。");
        tip.setPadding(0, 0, 0, Ui.dp(a, 10));
        inner.addView(tip);

        final LinearLayout list = Ui.column(a);
        list.setTag("dl_list");
        list.addView(loading(a, "加载中..."));
        inner.addView(list);

        refresh(a, list);
        return Ui.scrollTight(a, inner);
    }

    private static void refresh(final Activity a, final LinearLayout list) {
        final List<Item> items = new ArrayList<Item>();

        // ① 公共下载目录（Android 10+）
        if (Build.VERSION.SDK_INT >= 29) {
            try {
                Cursor c = a.getContentResolver().query(
                        MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                        new String[]{MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME,
                                MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_MODIFIED},
                        MediaStore.MediaColumns.RELATIVE_PATH + " LIKE ?",
                        new String[]{android.os.Environment.DIRECTORY_DOWNLOADS + "/哈威工具箱课件/%"},
                        MediaStore.MediaColumns.DATE_MODIFIED + " DESC");
                if (c != null) {
                    while (c.moveToNext()) {
                        Item it = new Item();
                        it.name = c.getString(1);
                        it.size = c.getLong(2);
                        it.at = c.getLong(3) * 1000L;
                        long id = c.getLong(0);
                        it.uri = android.content.ContentUris.withAppendedId(
                                MediaStore.Downloads.EXTERNAL_CONTENT_URI, id);
                        it.pub = true;
                        items.add(it);
                    }
                    c.close();
                }
            } catch (Throwable ignored) {
            }
        }

        // ② 应用外部私有目录（旧导出遗留）
        try {
            File base = a.getExternalFilesDir(null);
            File dir = base == null ? null : new File(base, "课件");
            collect(dir, items);
        } catch (Throwable ignored) {
        }

        list.removeAllViews();
        if (items.isEmpty()) {
            list.addView(notice(a, "还没有下载过课件。\n进「长江雨课堂 → 我的课程 → 课程详情 → 批量导出」导出后就会出现在这里。"));
            return;
        }
        for (int i = 0; i < items.size(); i++) {
            final Item it = items.get(i);
            list.addView(row(a, it, i < items.size() - 1, list));
        }
    }

    /** 递归收集私有目录里的文件。 */
    private static void collect(File dir, List<Item> out) {
        if (dir == null || !dir.isDirectory()) return;
        File[] fs = dir.listFiles();
        if (fs == null) return;
        for (File f : fs) {
            if (f.isDirectory()) {
                collect(f, out);
            } else if (f.length() > 0) {
                Item it = new Item();
                it.name = f.getName();
                it.size = f.length();
                it.at = f.lastModified();
                it.file = f;
                it.pub = false;
                out.add(it);
            }
        }
    }

    private static View row(final Activity a, final Item it, boolean last,
                            final LinearLayout list) {
        LinearLayout card = Ui.row(a);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setBackground(Ui.stroke(Ui.CARD_BG, 14, Ui.BORDER, 1, a));
        int p = Ui.dp(a, 13);
        card.setPadding(p, p, p, p);
        card.setClickable(true);
        Tokens.ripple(card);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = last ? 0 : Ui.dp(a, 8);
        card.setLayoutParams(lp);

        android.widget.ImageView ic = Ui.icon(a, iconFor(it.name), 20, Ui.BRAND);
        card.addView(ic);

        LinearLayout col = Ui.column(a);
        TextView name = Ui.tv(a, it.name, 13.5f, Ui.TEXT_MAIN, true);
        name.setPadding(0, 0, 0, 0);
        col.addView(name);
        TextView meta = Ui.tv(a, EvalPage.ago(it.at) + " · " + sizeText(it.size)
                + (it.pub ? "" : " · 本机私有"), 11, Ui.TEXT_HINT, false);
        meta.setPadding(0, Ui.dp(a, 3), 0, 0);
        col.addView(meta);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        clp.leftMargin = Ui.dp(a, 12);
        card.addView(col, clp);

        TextView open = Ui.tv(a, "打开", 12.5f, Ui.BRAND, true);
        open.setPadding(Ui.dp(a, 10), Ui.dp(a, 8), 0, Ui.dp(a, 8));
        card.addView(open);

        // 显式删除（2.3.0 补：长按不易发现）
        TextView del = Ui.tv(a, "删除", 12.5f, 0xFFC53030, true);
        del.setPadding(Ui.dp(a, 10), Ui.dp(a, 8), 0, Ui.dp(a, 8));
        card.addView(del);
        del.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                confirmDelete(a, it, list);
            }
        });

        View.OnClickListener go = new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                open(a, it);
            }
        };
        card.setOnClickListener(go);

        // 长按也能删除（公共目录的可以删，私有目录也能删）
        card.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                confirmDelete(a, it, list);
                return true;
            }
        });
        return card;
    }

    private static void open(final Activity a, final Item it) {
        Uri uri;
        if (it.pub) {
            uri = it.uri;
        } else {
            try {
                uri = androidx.core.content.FileProvider.getUriForFile(a,
                        "dev.jumaoqaq.toolbox.app.fileprovider", it.file);
            } catch (Throwable t) {
                Ui.toast(a, "这个文件打不开");
                return;
            }
        }
        Intent i = new Intent(Intent.ACTION_VIEW);
        i.setDataAndType(uri, mime(it.name));
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            a.startActivity(Intent.createChooser(i, "选择打开方式"));
        } catch (Throwable t) {
            Ui.toast(a, "手机上没有能打开 " + mimeLabel(it.name) + " 的应用");
        }
    }

    /** list 直接从 row 链传进来：弹窗按钮的 getRootView() 是弹窗自己的视图树，
     *  从那里 findViewWithTag("dl_list") 永远是 null（真机踩过的 NPE）。 */
    private static void confirmDelete(final Activity a, final Item it,
                                      final LinearLayout list) {
        Ui.fancyDialog(a, "删除文件",
                Ui.tv(a, "删除「" + it.name + "」？删除后无法恢复。", 13.5f, Ui.TEXT_SUB, false),
                new String[]{"取消", "删除"}, new int[]{0, 2},
                new View.OnClickListener[]{
                        null,
                        new View.OnClickListener() {
                            @Override
                            public void onClick(View v) {
                                try {
                                    if (it.pub) {
                                        a.getContentResolver().delete(it.uri, null, null);
                                    } else if (it.file != null) {
                                        //noinspection ResultOfMethodCallIgnored
                                        it.file.delete();
                                    }
                                    Ui.toast(a, "已删除");
                                    refresh(a, list);
                                } catch (Throwable t) {
                                    Ui.toast(a, "删除失败：" + t.getClass().getSimpleName());
                                }
                            }
                        }
                });
    }

    private static int iconFor(String name) {
        String n = name == null ? "" : name.toLowerCase();
        if (n.endsWith(".pdf")) return R.drawable.ic_book;
        if (n.endsWith(".zip")) return R.drawable.ic_list;
        return R.drawable.ic_download;
    }

    private static String mime(String name) {
        String n = name == null ? "" : name.toLowerCase();
        if (n.endsWith(".pdf")) return "application/pdf";
        if (n.endsWith(".zip")) return "application/zip";
        if (n.endsWith(".png")) return "image/png";
        if (n.endsWith(".jpg") || n.endsWith(".jpeg")) return "image/jpeg";
        return "*/*";
    }

    private static String mimeLabel(String name) {
        String n = name == null ? "" : name.toLowerCase();
        if (n.endsWith(".pdf")) return "PDF";
        if (n.endsWith(".zip")) return "压缩包";
        return "这类文件";
    }

    private static String sizeText(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(java.util.Locale.US, "%.0f KB", bytes / 1024.0);
        return String.format(java.util.Locale.US, "%.1f MB", bytes / 1048576.0);
    }

    private static View loading(Activity a, String s) {
        TextView t = Ui.tv(a, s, 13, Ui.TEXT_HINT, false);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, Ui.dp(a, 30), 0, Ui.dp(a, 30));
        return t;
    }

    private static View notice(Activity a, String s) {
        TextView t = Ui.tv(a, s, 13, Ui.TEXT_HINT, false);
        t.setGravity(Gravity.CENTER);
        t.setLineSpacing(Ui.dp(a, 3), 1f);
        t.setPadding(Ui.dp(a, 20), Ui.dp(a, 40), Ui.dp(a, 20), Ui.dp(a, 40));
        return t;
    }
}
