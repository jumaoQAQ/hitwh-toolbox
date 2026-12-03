package dev.jumaoqaq.toolbox.app;

import android.app.Activity;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;
import java.util.Map;

/**
 * 我的贡献值（2.3.1）：明细卡 + 全站排行榜（前十）。
 * 规则：加入天数×1 + 发评价×1.5 + 添加老师/课程×1。
 * 排行榜后端 24h 缓存（用户要求不用实时刷新），页面打开时拉一次即可。
 */
public class ContributionPage {

    public static View build(final Activity a, final MainActivity host) {
        LinearLayout inner = Ui.column(a);
        TextView tip = Ui.hint(a, "贡献值 = 加入天数 ×1 + 发评价 ×1.5 + 添加老师/课程 ×1。排行榜每天更新一次。");
        tip.setPadding(0, 0, 0, Ui.dp(a, 10));
        inner.addView(tip);

        // ---- 我的贡献值明细 ----
        final LinearLayout myCard = Ui.card(a);
        myCard.addView(Ui.sectionTitle(a, "我的贡献值"));
        myCard.addView(Ui.skeleton(a, 60));
        inner.addView(myCard);

        // ---- 排行榜 ----
        final LinearLayout rankCard = Ui.card(a);
        rankCard.addView(Ui.sectionTitle(a, "贡献值排行榜"));
        rankCard.addView(Ui.skeleton(a, 56));
        rankCard.addView(Ui.skeleton(a, 56));
        rankCard.addView(Ui.skeleton(a, 56));
        inner.addView(rankCard);

        loadMine(a, myCard);
        loadRank(a, rankCard);

        ScrollView sv = new ScrollView(a);
        sv.addView(inner);
        return sv;
    }

    /** 我的明细：贡献值大字 + 三行分解。缓存秒显，网络回来覆盖。 */
    private static void loadMine(final Activity a, final LinearLayout card) {
        Object cached = Account.cacheGet(a, "contrib_mine");
        if (cached != null) renderMine(a, card, cached);
        Net.call("GET", "/api/contribution", null, Account.token(a), new Net.Cb() {
            @Override
            public void ok(Object body) {
                Map<String, Object> m = Net.Json.obj(body);
                if (Net.Json.obj(m.get("contribution")) == null) return;
                Account.cachePut(a, "contrib_mine", body);
                renderMine(a, card, body);
            }

            @Override
            public void fail(String msg) {
                if (card.getChildCount() > 1) return;   // 缓存内容已在显示，不打扰
                card.post(new Runnable() {
                    @Override
                    public void run() {
                        card.removeAllViews();
                        card.addView(Ui.sectionTitle(a, "我的贡献值"));
                        card.addView(Ui.hint(a, "加载失败：" + msg));
                    }
                });
            }
        });
    }

    private static void renderMine(final Activity a, final LinearLayout card, Object body) {
        Map<String, Object> m = Net.Json.obj(body);
        Map<String, Object> c = Net.Json.obj(m.get("contribution"));
        if (c == null) return;
        final double score = Net.Json.num(c, "score", 0);
        final long days = (long) Net.Json.num(c, "days", 0);
        final long reviews = (long) Net.Json.num(c, "reviews", 0);
        final long adds = (long) Net.Json.num(c, "adds", 0);
        final double bonus = Net.Json.num(c, "bonus", 0);
        card.post(new Runnable() {
            @Override
            public void run() {
                card.removeAllViews();
                card.addView(Ui.sectionTitle(a, "我的贡献值"));

                TextView big = Ui.tv(a, fmt(score), 30, Ui.BRAND, true);
                big.setTypeface(Typeface.DEFAULT_BOLD);
                big.setPadding(0, Ui.dp(a, 4), 0, Ui.dp(a, 2));
                card.addView(big);

                        card.addView(row(a, "加入 " + days + " 天", "+" + days));
                        card.addView(row(a, "发评价 " + reviews + " 条",
                                "+" + fmt(reviews * 1.5)));
                        card.addView(row(a, "添加老师/课程 " + adds + " 个", "+" + adds));
                        card.addView(row(a, "反馈/举报奖励",
                                bonus > 0 ? "+" + fmt(bonus) : "+0"));

                        TextView hint = Ui.hint(a,
                                "加入每天 +1，发评价每条 +1.5，添加老师/课程每个 +1；反馈建议 +2 分、举报 +1.5 分（管理员在反馈箱里发放）。");
                        hint.setPadding(0, Ui.dp(a, 8), 0, 0);
                        card.addView(hint);
            }
        });
    }

    /** 排行榜：全站前十，后端 24h 缓存。自己的行高亮。缓存秒显。 */
    private static void loadRank(final Activity a, final LinearLayout card) {
        Object cached = Account.cacheGet(a, "contrib_rank");
        if (cached != null) renderRank(a, card, cached);
        Net.call("GET", "/api/contribution/rank", null, Account.token(a), new Net.Cb() {
            @Override
            public void ok(Object body) {
                Account.cachePut(a, "contrib_rank", body);
                renderRank(a, card, body);
            }

            @Override
            public void fail(String msg) {
                if (card.getChildCount() > 1) return;   // 缓存内容已在显示，不打扰
                card.post(new Runnable() {
                    @Override
                    public void run() {
                        card.removeAllViews();
                        card.addView(Ui.sectionTitle(a, "贡献值排行榜"));
                        card.addView(Ui.hint(a, "加载失败：" + msg));
                    }
                });
            }
        });
    }

    private static void renderRank(final Activity a, final LinearLayout card, Object body) {
        Map<String, Object> m = Net.Json.obj(body);
        final List<Object> list = Net.Json.arr(m, "list");
        final long me = (long) Net.Json.num(m, "me", 0);
        card.post(new Runnable() {
            @Override
            public void run() {
                card.removeAllViews();
                card.addView(Ui.sectionTitle(a, "贡献值排行榜"));
                if (list == null || list.isEmpty()) {
                    card.addView(Ui.hint(a, "还没有数据。"));
                    return;
                }
                for (int i = 0; i < list.size(); i++) {
                    Map<String, Object> r = Net.Json.obj(list.get(i));
                    card.addView(rankRow(a, i + 1, r, me));
                }
                TextView hint = Ui.hint(a, "榜单每天更新一次，只展示前十。");
                hint.setPadding(0, Ui.dp(a, 8), 0, 0);
                card.addView(hint);
            }
        });
    }

    private static View rankRow(Activity a, int pos, Map<String, Object> r, long me) {
        LinearLayout row = Ui.row(a);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, Ui.dp(a, 10), 0, Ui.dp(a, 10));

        boolean isMe = (long) Net.Json.num(r, "id", 0) == me;
        String nick = Net.Json.str(r, "nickname", "同学");

        // 名次徽章：前三名彩色圆牌，其余灰牌
        int badgeColor;
        if (pos == 1) badgeColor = 0xFFD69E2E;
        else if (pos == 2) badgeColor = 0xFFA0AEC0;
        else if (pos == 3) badgeColor = 0xFFC05621;
        else badgeColor = Ui.TEXT_HINT;
        TextView badge = Ui.tv(a, String.valueOf(pos), 13, 0xFFFFFFFF, true);
        badge.setGravity(Gravity.CENTER);
        android.graphics.drawable.GradientDrawable g =
                new android.graphics.drawable.GradientDrawable();
        g.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        g.setColor(badgeColor);
        badge.setBackground(g);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(Ui.dp(a, 26), Ui.dp(a, 26));
        row.addView(badge, bp);

        // 头像：自己用本机保存的头像，别人用字母头像
        View av;
        if (isMe && Account.avatarFile(a).exists()) {
            av = Account.avatarBox(a, 28);
        } else {
            av = EvalPage.letterAvatar(a, nick);
        }
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(Ui.dp(a, 28), Ui.dp(a, 28));
        alp.leftMargin = Ui.dp(a, 9);
        row.addView(av, alp);

        LinearLayout col = Ui.column(a);
        TextView nm = Ui.tv(a, nick, 14,
                isMe ? Ui.BRAND : Ui.TEXT_MAIN, true);
        col.addView(nm);
        double score = Net.Json.num(r, "score", 0);
        long days = (long) Net.Json.num(r, "days", 0);
        long reviews = (long) Net.Json.num(r, "reviews", 0);
        long adds = (long) Net.Json.num(r, "adds", 0);
        col.addView(Ui.tv(a, days + " 天 · " + reviews + " 条评价 · " + adds + " 个添加",
                11, Ui.TEXT_HINT, false));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        clp.leftMargin = Ui.dp(a, 12);
        row.addView(col, clp);

        TextView sc = Ui.tv(a, fmt(score), 16, isMe ? Ui.BRAND : Ui.TEXT_MAIN, true);
        row.addView(sc);

        if (isMe) {
            android.graphics.drawable.GradientDrawable bg =
                    new android.graphics.drawable.GradientDrawable();
            bg.setCornerRadius(Ui.dp(a, 12));
            bg.setColor(0x1A4E86 & 0x14FFFFFF);
            row.setBackground(bg);
            row.setPadding(Ui.dp(a, 8), Ui.dp(a, 10), Ui.dp(a, 8), Ui.dp(a, 10));
        }
        return row;
    }

    private static View row(Activity a, String label, String val) {
        LinearLayout row = Ui.row(a);
        row.setPadding(0, Ui.dp(a, 6), 0, Ui.dp(a, 6));
        TextView l = Ui.tv(a, label, 13.5f, Ui.TEXT_SUB, false);
        row.addView(l, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(Ui.tv(a, val, 13.5f, Ui.TEXT_MAIN, true));
        return row;
    }

    /** 0.5 一档的分数格式化：整数不带小数，其余保留一位。 */
    private static String fmt(double d) {
        if (d == Math.floor(d)) return String.valueOf((long) d);
        return String.valueOf(Math.round(d * 10) / 10.0);
    }
}
