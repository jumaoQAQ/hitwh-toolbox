package dev.jumaoqaq.toolbox.app;

import android.app.Activity;
import android.app.AlarmManager;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * 截止提醒：像定闹钟，截止前按用户选的提前量发通知。
 *
 * <p>机制：作业 tab 数据同步完，把未截止的项（考试 + 试卷）按「截止时刻 − 提前量」
 * 用 AlarmManager 注册精确闹钟；到点由 {@link YktReminderReceiver} 发通知。
 * App 进程死了也能触发（receiver 是 manifest 注册的）。</p>
 *
 * <p>没有常驻服务、没有轮询：用户打开作业 tab 才会刷新闹钟。也就是说，
 * 如果用户卸载前一直不打开 App，提醒只在「最后一次打开作业 tab」时注册过的那批上有效。
 * 这是无后台流量约束下的取舍，注释先说清。</p>
 *
 * <p>精度：Android 12+ 想要精确闹钟得要 SCHEDULE_EXACT_ALARM，用户没在系统设置里
 * 给「闹钟和提醒」授权时 setExactAndAllowWhileIdle 会抛 SecurityException——
 * 回退 setAndAllowWhileIdle（非精确，系统在窗口期内触发，±15 分钟级）。
 * 对截止提醒这个精度完全够。</p>
 *
 * <p>提前量数据模型：全部存「分钟数」字符串（如 "1440" = 1 天）。
 * KEY_LEADS = 勾选启用的提前量；KEY_ALL = 弹窗里展示的全部候选（含自定义）。
 * 旧版存的 "24h"/"6h"/"1h" 在读取时自动迁移成分钟。</p>
 */
public class YktReminder {

    /** 常用候选（分钟）：1 天 / 6 小时 / 1 小时 / 30 分钟。顺序即展示顺序。 */
    private static final String[] DEFAULT_ALL = {"1440", "360", "60", "30"};
    private static final String[] DEFAULT_SEL = {"1440", "60"};

    /** 旧版 key → 分钟，读取时迁移一次。 */
    private static String legacyToMin(String k) {
        if ("24h".equals(k)) return "1440";
        if ("6h".equals(k)) return "360";
        if ("1h".equals(k)) return "60";
        return null;
    }

    private static final String PREFS = "ykt_reminder";
    private static final String KEY_LEADS = "leads";
    private static final String KEY_ALL = "lead_all";
    private static final String KEY_KEYS = "registered";

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** 把旧格式 key 集合迁移成分钟字符串集合；纯数字原样通过。 */
    private static Set<String> migrate(Set<String> raw) {
        Set<String> out = new LinkedHashSet<String>();
        for (String k : raw) {
            String m = legacyToMin(k);
            out.add(m != null ? m : k);
        }
        return out;
    }

    /** 勾选启用的提前量（分钟字符串）。默认开 1 天 + 1 小时。 */
    static Set<String> leads(Context c) {
        return migrate(prefs(c).getStringSet(KEY_LEADS,
                new LinkedHashSet<String>(Arrays.asList(DEFAULT_SEL))));
    }

    /** 候选全集（分钟字符串），勾选列表从这里来。 */
    static Set<String> allLeads(Context c) {
        Set<String> d = new LinkedHashSet<String>(Arrays.asList(DEFAULT_ALL));
        d.addAll(migrate(prefs(c).getStringSet(KEY_LEADS,
                new LinkedHashSet<String>(Arrays.asList(DEFAULT_SEL)))));
        return migrate(prefs(c).getStringSet(KEY_ALL, d));
    }

    /** 分钟字符串 → 展示文案："1440"→"1 天"、"90"→"1 小时 30 分钟"。 */
    static String leadText(String m) {
        int mins;
        try {
            mins = Integer.parseInt(m);
        } catch (Exception e) {
            return m;
        }
        if (mins <= 0) return "0 分钟";
        int d = mins / 1440, h = (mins % 1440) / 60, mm = mins % 60;
        StringBuilder sb = new StringBuilder();
        if (d > 0) sb.append(d).append(" 天");
        if (h > 0) {
            if (sb.length() > 0) sb.append(' ');
            sb.append(h).append(" 小时");
        }
        if (mm > 0) {
            if (sb.length() > 0) sb.append(' ');
            sb.append(mm).append(" 分钟");
        }
        return sb.toString();
    }

    /** 顶部栏闹钟按钮：设置提前量，确定后立刻重排闹钟。 */
    public static void showSetup(final Activity a) {
        final Set<String> cur = leads(a);
        final Set<String> all = allLeads(a);
        // 候选按分钟数从小到大排，展示稳定
        List<Integer> opts = new ArrayList<Integer>();
        for (String s : all) {
            try {
                opts.add(Integer.parseInt(s));
            } catch (Exception ignore) {
            }
        }
        java.util.Collections.sort(opts);

        float dm = a.getResources().getDisplayMetrics().density;
        int pad = (int) (16 * dm);

        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad / 2, pad, pad / 2);

        // checkbox 列表：勾选 = 启用该提前量；长按 = 删除该候选
        final LinearLayout list = new LinearLayout(a);
        list.setOrientation(LinearLayout.VERTICAL);
        box.addView(list);
        final java.util.Map<Integer, android.widget.CheckBox> boxByMin =
                new java.util.LinkedHashMap<Integer, android.widget.CheckBox>();

        Runnable[] rebuild = new Runnable[1];

        // ---- 「添加」行：天 / 小时 / 分钟 三个数字框 + 添加按钮 ----
        LinearLayout addRow = new LinearLayout(a);
        addRow.setOrientation(LinearLayout.HORIZONTAL);
        addRow.setGravity(android.view.Gravity.CENTER_VERTICAL);
        addRow.setPadding(0, pad / 2, 0, 0);
        final android.widget.EditText[] ins = new android.widget.EditText[3];
        String[] hints = {"天", "小时", "分钟"};
        for (int i = 0; i < 3; i++) {
            android.widget.EditText et = new android.widget.EditText(a);
            et.setHint(hints[i]);
            et.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
            et.setTextSize(14);
            et.setEms(3);
            et.setGravity(android.view.Gravity.CENTER);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.rightMargin = (int) (6 * dm);
            addRow.addView(et, lp);
            ins[i] = et;
        }
        android.widget.Button add = new android.widget.Button(a);
        add.setText("添加");
        add.setTextSize(14);
        add.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                int d = parseNum(ins[0]), h = parseNum(ins[1]), m = parseNum(ins[2]);
                int mins = d * 1440 + h * 60 + m;
                if (mins <= 0) {
                    Ui.toast(a, "填一个大于 0 的时间");
                    return;
                }
                String key = String.valueOf(mins);
                if (all.contains(key)) {
                    // 已存在：只勾选，不重复加行（重复加会临时出现双行）
                    cur.add(key);
                    boxByMin.get(mins).setChecked(true);
                    Ui.toast(a, "已经在列表里了，已帮你勾上");
                    return;
                }
                all.add(key);
                cur.add(key);
                // 新候选加入列表并勾选；输入框清空
                addRow0(a, list, rebuild, boxByMin, mins, all, cur);
                boxByMin.get(mins).setChecked(true);
                for (android.widget.EditText et : ins) et.setText("");
                prefs(a).edit().putStringSet(KEY_ALL, all).apply();
                Ui.toast(a, "已添加：截止前 " + leadText(key));
            }
        });
        addRow.addView(add);

        rebuild[0] = new Runnable() {
            @Override
            public void run() {
                // 重画候选列表（保持勾选状态来自 cur）
                list.removeAllViews();
                boxByMin.clear();
                List<Integer> opts0 = new ArrayList<Integer>();
                for (String s : all) {
                    try {
                        opts0.add(Integer.parseInt(s));
                    } catch (Exception ignore) {
                    }
                }
                java.util.Collections.sort(opts0);
                for (int mins : opts0) {
                    addRow0(a, list, rebuild, boxByMin, mins, all, cur);
                    boxByMin.get(mins).setChecked(cur.contains(String.valueOf(mins)));
                }
            }
        };
        rebuild[0].run();

        box.addView(addRow);

        new AlertDialog.Builder(a)
                .setTitle("截止提醒")
                .setMessage("在考试、试卷截止前提醒你。勾选提前量，也可以自己加；"
                        + "点右侧 × 删除。App 打开作业页时会自动排好闹钟，"
                        + "不打开 App 也会提醒（最近一次排好的那些）。")
                .setView(box)
                .setPositiveButton("保存", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface dlg, int w) {
                        Set<String> sel = new LinkedHashSet<String>();
                        for (java.util.Map.Entry<Integer, android.widget.CheckBox> en
                                : boxByMin.entrySet()) {
                            if (en.getValue().isChecked()) sel.add(String.valueOf(en.getKey()));
                        }
                        prefs(a).edit().putStringSet(KEY_LEADS, sel).apply();
                        prefs(a).edit().putStringSet(KEY_ALL, all).apply();
                        Ui.toast(a, sel.isEmpty() ? "已关闭全部提醒" : "提醒已保存，截止前会通知你");
                        // 用当前待办快照立刻重排，保存即生效（待办还没同步过时排空，等进待办页再补）
                        YktTodo.reschedule(a);
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private static int parseNum(android.widget.EditText et) {
        try {
            return Integer.parseInt(et.getText().toString().trim());
        } catch (Exception e) {
            return 0;
        }
    }

    /** 造一行候选：checkbox + 右侧「×」删除按钮，挂进列表。 */
    private static LinearLayout addRow0(final Activity a, LinearLayout list,
                                        final Runnable[] rebuild,
                                        final java.util.Map<Integer, android.widget.CheckBox> boxByMin,
                                        final int mins,
                                        final Set<String> all, final Set<String> cur) {
        float dm = a.getResources().getDisplayMetrics().density;
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);

        android.widget.CheckBox cb = new android.widget.CheckBox(a);
        cb.setText("截止前 " + leadText(String.valueOf(mins)));
        cb.setTextSize(16);
        cb.setPadding(cb.getPaddingLeft(), (int) (6 * dm), cb.getPaddingRight(), (int) (6 * dm));
        row.addView(cb, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        android.widget.TextView del = new android.widget.TextView(a);
        del.setText("×");
        del.setTextSize(18);
        del.setTextColor(0xFFB04A4A);
        del.setGravity(android.view.Gravity.CENTER);
        del.setPadding((int) (12 * dm), 0, (int) (12 * dm), 0);
        del.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                all.remove(String.valueOf(mins));
                cur.remove(String.valueOf(mins));
                prefs(a).edit().putStringSet(KEY_ALL, all).apply();
                Ui.toast(a, "已删除：截止前 " + leadText(String.valueOf(mins)));
                rebuild[0].run();
            }
        });
        row.addView(del);

        boxByMin.put(mins, cb);
        list.addView(row);
        return row;
    }

    /**
     * 全量重排：先取消旧的（包括已过期的注册记录），再给未截止项注册新闹钟。
     * 每次作业 tab 同步完成都调一遍，闹钟跟数据保持一致。
     */
    public static void schedule(Context c, List<Ykt.Todo> list) {
        Set<String> sel = leads(c);
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;

        cancelAll(c);

        Set<String> reg = new TreeSet<String>();
        long now = System.currentTimeMillis();
        for (int i = 0; i < list.size(); i++) {
            Ykt.Todo t = list.get(i);
            if (t.endMs <= 0 || t.endMs <= now) continue;
            for (String m : sel) {
                long mins;
                try {
                    mins = Long.parseLong(m);
                } catch (Exception e) {
                    continue;
                }
                if (mins <= 0) continue;
                long trigger = t.endMs - mins * 60000L;
                if (trigger <= now) continue;
                String key = t.cid + "_" + t.id + "_" + m;
                int code = key.hashCode();
                PendingIntent pi = pi(c, code, t, m);
                try {
                    // API 23+ 用 setExactAndAllowWhileIdle：省电模式下也准
                    if (Build.VERSION.SDK_INT >= 23) {
                        am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger, pi);
                    } else {
                        am.setExact(AlarmManager.RTC_WAKEUP, trigger, pi);
                    }
                } catch (SecurityException noExact) {
                    // 没给「闹钟和提醒」授权：退到非精确，能响就行
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger, pi);
                }
                reg.add(key);
            }
        }
        prefs(c).edit().putStringSet(KEY_KEYS, reg).apply();
    }

    /** 取消所有已注册的闹钟。requestCode 用 key.hashCode()，重建 PendingIntent 即可匹配。 */
    static void cancelAll(Context c) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        Set<String> reg = prefs(c).getStringSet(KEY_KEYS, null);
        if (reg == null || reg.isEmpty()) return;
        for (String key : reg) {
            am.cancel(pi(c, key.hashCode(), null, null));
        }
    }

    /** 通知到达用的 PendingIntent：extras 带全部展示信息，receiver 里不回查。 */
    private static PendingIntent pi(Context c, int code, Ykt.Todo t, String lead) {
        Intent it = new Intent(c, YktReminderReceiver.class);
        if (t != null) {
            it.putExtra("title", t.title);
            it.putExtra("course", t.courseName);
            it.putExtra("kind", t.kind);
            it.putExtra("endMs", t.endMs);
            it.putExtra("lead", lead);
        }
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getBroadcast(c, code, it, flags);
    }
}
