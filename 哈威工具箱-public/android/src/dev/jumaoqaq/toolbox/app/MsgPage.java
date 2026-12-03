package dev.jumaoqaq.toolbox.app;

import android.app.Activity;
import android.content.SharedPreferences;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * 消息中心：别人回复/点赞「我的评价」的汇总（老师评价 + 课程评价）。
 *
 * <p>数据来自 GET /api/notifications（后端把回复和点赞 UNION 后按时间倒序给 100 条）。
 * 已读进度存本地 SharedPreferences：进一次本页就把最新一条的时间记下来，
 * 「我的」页红点数 = 比它新的条数。服务端不记已读，换设备重新数一遍也无妨。
 *
 * <p>提醒开关（回复提醒 / 点赞提醒）也存本地：关掉后该类消息不显示、不计未读。
 * 只是本地隐藏，服务端照常记录——重新打开开关后历史消息会回来。
 */
public class MsgPage {

    // ================= 未读数（「我的」页红点用） =================

    /** 「我的」页取未读数：拉一次消息列表，数比 last_seen 新且没被静音的。失败静默。 */
    public static void unreadCount(final Activity a, final UnreadCb cb) {
        if (!Account.loggedIn(a)) {
            cb.ok(0);
            return;
        }
        Net.call("GET", "/api/notifications", null, Account.token(a), new Net.Cb() {
            @Override
            public void ok(Object j) {
                SharedPreferences sp = a.getSharedPreferences("notif", 0);
                long seen = sp.getLong("last_seen", 0);
                List<Object> items = Net.Json.arr(Net.Json.obj(j), "items");
                int n = 0;
                for (int i = 0; i < items.size(); i++) {
                    java.util.Map<String, Object> it = Net.Json.obj(items.get(i));
                    long at = (long) Net.Json.num(it, "created_at", 0);
                    if (at > seen && !muted(sp, Net.Json.str(it, "src", "t"))) n++;
                }
                cb.ok(n);
            }

            @Override
            public void fail(String m) {
                cb.ok(0);
            }
        });
    }

    public interface UnreadCb {
        void ok(int n);
    }

    static boolean muted(SharedPreferences sp, String src) {
        boolean like = src != null && src.startsWith("l");
        return sp.getBoolean(like ? "mute_like" : "mute_reply", false);
    }

    // ================= 页面 =================

    public static View build(final Activity a, final MainActivity host) {
        LinearLayout inner = Ui.column(a);
        inner.addView(Ui.title(a, "消息"));
        final SharedPreferences sp = a.getSharedPreferences("notif", 0);

        // ---- 消息列表（先声明，开关要触发它重算） ----
        final LinearLayout list = Ui.column(a);
        final LinearLayout tipCard = Ui.card(a);
        final TextView tip = Ui.hint(a, "正在加载…");
        tipCard.addView(tip);
        inner.addView(tipCard);
        inner.addView(list);

        final List<Object> items = new ArrayList<Object>();
        final Runnable rebuild = new Runnable() {
            @Override
            public void run() {
                list.removeAllViews();
                int shown = 0;
                for (int i = 0; i < items.size(); i++) {
                    java.util.Map<String, Object> it = Net.Json.obj(items.get(i));
                    if (muted(sp, Net.Json.str(it, "src", "t"))) continue;
                    list.addView(row(a, it));
                    shown++;
                }
                if (shown == 0) {
                    TextView empty = Ui.hint(a, items.isEmpty()
                            ? "还没有人回复或点赞过你的评价。\n有了会提醒在这里。"
                            : "提醒已全部关闭，重新打开后历史消息会回来。");
                    empty.setPadding(0, Ui.dp(a, 8), 0, 0);
                    list.addView(empty);
                }
            }
        };

        // ---- 提醒设置（放在标题下，进页第一眼能看到在哪关） ----
        LinearLayout setCard = Ui.card(a);
        setCard.addView(Ui.cardHead(a, "提醒设置", ""));
        setCard.addView(toggleRow(a, sp, "mute_reply", "回复提醒", "有人回复你的评价时提醒", rebuild));
        setCard.addView(toggleRow(a, sp, "mute_like", "点赞提醒", "有人觉得你的评价有用时提醒", rebuild));
        inner.addView(setCard);

        Net.call("GET", "/api/notifications", null, Account.token(a), new Net.Cb() {
            @Override
            public void ok(Object j) {
                if (!list.isAttachedToWindow()) return;
                List<Object> got = Net.Json.arr(Net.Json.obj(j), "items");
                if (got.isEmpty()) {
                    tip.setText("还没有人回复或点赞过你的评价。\n有了会提醒在这里。");
                    return;
                }
                inner.removeView(tipCard);
                long newest = 0;
                for (int i = 0; i < got.size(); i++) {
                    java.util.Map<String, Object> it = Net.Json.obj(got.get(i));
                    long at = (long) Net.Json.num(it, "created_at", 0);
                    if (at > newest) newest = at;
                    items.add(it);
                }
                sp.edit().putLong("last_seen", newest).apply();
                rebuild.run();
            }

            @Override
            public void fail(String m) {
                if (!list.isAttachedToWindow()) return;
                tip.setText("加载失败：" + m + "\n退出本页再进一次试试。");
            }
        });

        return Ui.scroll(a, inner);
    }

    /** 提醒开关行：左边标题+说明，右边「开 / 关」，点一下切换并即时重算列表。 */
    private static View toggleRow(final Activity a, final SharedPreferences sp,
                                  final String key, final String label, final String desc,
                                  final Runnable onChanged) {
        LinearLayout r = Ui.row(a);
        r.setPadding(0, Ui.dp(a, 10), 0, Ui.dp(a, 10));
        r.setClickable(true);

        LinearLayout col = Ui.column(a);
        col.addView(Ui.tv(a, label, 13.5f, Ui.TEXT_MAIN, true));
        TextView d = Ui.tv(a, desc, 11.5f, Ui.TEXT_HINT, false);
        d.setPadding(0, Ui.dp(a, 2), 0, 0);
        col.addView(d);
        r.addView(col, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final TextView st = Ui.tv(a,
                sp.getBoolean(key, false) ? "关" : "开",
                13.5f,
                sp.getBoolean(key, false) ? Ui.TEXT_HINT : Ui.BRAND,
                true);
        st.setGravity(Gravity.CENTER);
        r.addView(st, new LinearLayout.LayoutParams(Ui.dp(a, 44),
                ViewGroup.LayoutParams.WRAP_CONTENT));

        r.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean now = !sp.getBoolean(key, false);
                sp.edit().putBoolean(key, now).apply();
                st.setText(now ? "关" : "开");
                st.setTextColor(now ? Ui.TEXT_HINT : Ui.BRAND);
                Ui.toast(a, now ? label + "已关闭" : label + "已打开");
                onChanged.run();
            }
        });
        return r;
    }

    // ================= 单条消息 =================

    private static LinearLayout row(Activity a, java.util.Map<String, Object> it) {
        String nick = Net.Json.str(it, "nickname", "匿名");
        long seq = (long) Net.Json.num(it, "seq", 0);
        String body = Net.Json.str(it, "body", "");
        String reviewBody = Net.Json.str(it, "review_body", "");
        String place = Net.Json.str(it, "place", "");
        long at = (long) Net.Json.num(it, "created_at", 0);
        String src = Net.Json.str(it, "src", "t");
        boolean like = src.startsWith("l");
        boolean course = src.equals("c") || src.equals("lc");
        boolean fbReply = src.equals("fr");

        LinearLayout card = Ui.card(a);

        LinearLayout head = Ui.row(a);
        View av = avatarDot(a, nick);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                Ui.dp(a, 30), Ui.dp(a, 30));
        alp.rightMargin = Ui.dp(a, 10);
        head.addView(av, alp);
        LinearLayout hc = Ui.column(a);
        hc.addView(Ui.tv(a, fbReply ? "管理员回复了你的反馈"
                        : nick + (seq > 0 ? "  #" + seq : "")
                        + (like ? " 觉得我的" : " 回复了我的")
                        + (course ? "课程" : "") + "评价"
                        + (like ? "有用" : ""),
                13, Ui.TEXT_MAIN, true));
        TextView t = Ui.tv(a, EvalPage.ago(at) + (place.length() > 0 ? " · " + place : ""),
                11.5f, Ui.TEXT_HINT, false);
        t.setPadding(0, Ui.dp(a, 2), 0, 0);
        hc.addView(t);
        head.addView(hc, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        card.addView(head);

        if (body.length() > 0) {
            TextView b = Ui.tv(a, body, 13.5f, Ui.TEXT_SUB, false);
            b.setLineSpacing(Ui.dp(a, 3), 1f);
            b.setPadding(0, Ui.dp(a, 8), 0, 0);
            b.setTextIsSelectable(true);
            card.addView(b);
        }

        if (reviewBody.length() > 0) {
            String quote = reviewBody.length() > 60 ? reviewBody.substring(0, 60) + "…" : reviewBody;
            TextView q = Ui.tv(a, (fbReply ? "你的反馈：" : "我的评价：") + quote, 11.5f, Ui.TEXT_HINT, false);
            q.setLineSpacing(Ui.dp(a, 2), 1f);
            android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
            g.setColor(0xFFF7FAFC);
            g.setCornerRadius(Ui.dp(a, 8));
            q.setBackground(g);
            q.setPadding(Ui.dp(a, 10), Ui.dp(a, 8), Ui.dp(a, 10), Ui.dp(a, 8));
            LinearLayout.LayoutParams qlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            qlp.topMargin = Ui.dp(a, 8);
            q.setLayoutParams(qlp);
            card.addView(q);
        }
        return card;
    }

    /** 头像圆点：首字 + 按昵称哈希取底色（与评价卡一致）。 */
    static View avatarDot(Activity a, String nick) {
        String n = (nick == null || nick.trim().length() == 0) ? "匿" : nick.trim();
        TextView v = new TextView(a);
        v.setText(n.substring(0, 1));
        v.setTextSize(13);
        v.setTextColor(0xFFFFFFFF);
        v.setGravity(Gravity.CENTER);
        v.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        g.setColor(EvalPage.avatarColor(n));
        v.setBackground(g);
        return v;
    }
}
