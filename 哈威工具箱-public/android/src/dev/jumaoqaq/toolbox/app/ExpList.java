package dev.jumaoqaq.toolbox.app;

import android.app.Activity;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * 实验列表，对齐设计稿 02：搜索框 + 分类 chips + 64dp 列表行。
 *
 * <p>这是压栈页，顶部的返回和标题由 {@link MainActivity} 的统一顶栏提供。</p>
 */
public class ExpList {

    private static final int[] ICONS = {R.drawable.ic_weight, R.drawable.ic_thermo,
            R.drawable.ic_bolt, R.drawable.ic_sun, R.drawable.ic_sound, R.drawable.ic_calculate};

    public static View build(final Activity a, final MainActivity host) {
        final LinearLayout inner = Ui.column(a);

        // 顶部：说明 + 红榜小按钮
        LinearLayout top = Ui.row(a);
        TextView sub = Ui.tv(a, "15 个实验 · 填数字即时出结果", 12, Ui.TEXT_HINT, false);
        top.addView(sub, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        top.addView(honorButton(a, host));
        inner.addView(top);

        // 搜索框
        final EditText q = Ui.input(a, "", InputType.TYPE_CLASS_TEXT);
        q.setHint("搜索实验，如：杨氏模量");
        q.setHintTextColor(Ui.TEXT_HINT);
        q.setSingleLine(true);
        q.setTextSize(13.5f);
        q.setBackground(Ui.stroke(Ui.CARD_BG, 22, Ui.BORDER, 1, a));
        q.setPadding(Ui.dp(a, 16), Ui.dp(a, 10), Ui.dp(a, 16), Ui.dp(a, 10));
        LinearLayout.LayoutParams qlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(a, 44));
        qlp.topMargin = Ui.dp(a, 12);
        q.setLayoutParams(qlp);
        inner.addView(q);

        // 分类 chips
        final List<String> cats = Exps.categories();
        final List<String> all = new ArrayList<String>();
        all.add("全部");
        all.add("工具");
        all.addAll(cats);
        final String[] chips = all.toArray(new String[0]);
        final int[] sel = {0};

        final LinearLayout chipBox = Ui.column(a);
        inner.addView(chipBox);

        // 列表
        final LinearLayout box = Ui.column(a);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = Ui.dp(a, 14);
        box.setLayoutParams(blp);
        inner.addView(box);

        final Runnable[] render = new Runnable[1];
        render[0] = new Runnable() {
            @Override
            public void run() {
                // chips
                chipBox.removeAllViews();
                chipBox.addView(Ui.chipRow(a, chips, sel[0], new Ui.ChipCb() {
                    @Override
                    public void pick(int i) {
                        sel[0] = i;
                        render[0].run();
                    }
                }));

                // 列表
                box.removeAllViews();
                String key = q.getText().toString().trim();
                String pick = sel[0] == 0 ? null : chips[sel[0]];
                int shown = 0;

                // 实用工具
                boolean wantTools = pick == null || "工具".equals(pick);
                boolean hitTool = wantTools && (key.length() == 0 || "计算工具".contains(key)
                        || "工具".contains(key) || "平均值".contains(key)
                        || "拟合".contains(key) || "换算".contains(key));
                boolean hitGuide = wantTools && (key.length() == 0 || "教室走法".contains(key)
                        || "声速".contains(key) || "H134".contains(key));
                if (hitTool || hitGuide) {
                    if (pick == null) {
                        TextView h = Ui.tv(a, "工具", 13, Ui.TEXT_SUB, true);
                        h.setLetterSpacing(0.04f);
                        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT);
                        hlp.topMargin = Ui.dp(a, 16);
                        hlp.bottomMargin = Ui.dp(a, 9);
                        h.setLayoutParams(hlp);
                        box.addView(h);
                    }
                    if (hitTool) {
                        shown++;
                        box.addView(Ui.rowItem(a, R.drawable.ic_calculate, "计算工具",
                                "平均值 · 线性拟合 · 单位换算", null, Ui.catColor("工具"),
                                new View.OnClickListener() {
                                    @Override
                                    public void onClick(View v) {
                                        host.push(new MainActivity.Page(
                                                ToolsPage.tools(a, host), "计算工具", true));
                                    }
                                }));
                    }
                    if (hitGuide) {
                        shown++;
                        box.addView(Ui.rowItem(a, R.drawable.ic_place, "教室走法",
                                "H134 · 声速的测定教室怎么走", null, Ui.catColor("工具"),
                                new View.OnClickListener() {
                                    @Override
                                    public void onClick(View v) {
                                        host.push(new MainActivity.Page(
                                                Docs.guide(a), "教室走法", true));
                                    }
                                }));
                    }
                }

                if (!"工具".equals(pick)) {
                    for (int c = 0; c < cats.size(); c++) {
                        String cat = cats.get(c);
                        if (pick != null && !pick.equals(cat)) continue;
                        List<ExpDef> hits = filter(Exps.inCategory(cat), key);
                        if (hits.isEmpty()) continue;
                        shown += hits.size();

                        if (pick == null) {
                            TextView h = Ui.tv(a, cat, 13, Ui.TEXT_SUB, true);
                            h.setLetterSpacing(0.04f);
                            LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                                    ViewGroup.LayoutParams.WRAP_CONTENT,
                                    ViewGroup.LayoutParams.WRAP_CONTENT);
                            hlp.topMargin = Ui.dp(a, 16);
                            hlp.bottomMargin = Ui.dp(a, 9);
                            h.setLayoutParams(hlp);
                            box.addView(h);
                        }
                        for (int i = 0; i < hits.size(); i++) {
                            box.addView(expRow(a, host, hits.get(i), cat));
                        }
                    }
                }

                if (shown == 0) {
                    box.addView(Ui.empty(a, R.drawable.ic_search, "没搜到「" + key + "」",
                            "换个关键词，或者清空搜索看看全部", null, null));
                }
            }
        };

        q.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int st, int c, int af) {
            }

            @Override
            public void onTextChanged(CharSequence s, int st, int b, int c) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                render[0].run();
            }
        });

        render[0].run();
        return Ui.scroll(a, inner);
    }

    static List<ExpDef> filter(List<ExpDef> src, String key) {
        List<ExpDef> out = new ArrayList<ExpDef>();
        for (int i = 0; i < src.size(); i++) {
            ExpDef d = src.get(i);
            if (key.length() == 0 || d.name.contains(key)) out.add(d);
        }
        return out;
    }

    /** 右上角的小按钮：老师红榜。 */
    static View honorButton(final Activity a, final MainActivity host) {
        TextView b = Ui.tv(a, "老师红榜", 12, Ui.BRAND, false);
        b.setPadding(Ui.dp(a, 10), Ui.dp(a, 7), Ui.dp(a, 10), Ui.dp(a, 7));
        GradientDrawable g = new GradientDrawable();
        g.setColor(Ui.BRAND_SOFT);
        g.setCornerRadius(Ui.dp(a, 10));
        b.setBackground(g);
        b.setClickable(true);
        b.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                host.push(new MainActivity.Page(EvalPage.honor(a, host), "老师红榜", true));
            }
        });
        return b;
    }

    static View expRow(final Activity a, final MainActivity host, final ExpDef d, String cat) {
        return Ui.rowItem(a, iconFor(cat), d.name, oneLine(d.note), null, Ui.catColor(cat),
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        host.push(ExpPage.build(a, host, d));
                    }
                });
    }

    static int iconFor(String cat) {
        if (cat == null) return R.drawable.ic_science;
        if (cat.contains("力")) return R.drawable.ic_weight;
        if (cat.contains("热")) return R.drawable.ic_thermo;
        if (cat.contains("电")) return R.drawable.ic_bolt;
        if (cat.contains("光")) return R.drawable.ic_sun;
        if (cat.contains("声")) return R.drawable.ic_sound;
        return R.drawable.ic_science;
    }

    /** 一行入口：图标（可空）+ 标题 + 副标题 + 箭头。 */
    static View entry(final Activity a, int icon, String title, String desc,
                      View.OnClickListener click) {
        return Ui.rowItem(a, icon, title, desc, null, click);
    }

    static String oneLine(String note) {
        if (note == null || note.length() == 0) return "";
          note = TextUtil.plain(note);   // 去掉 LaTeX，避免列表里露出 \sqrt、\mathrm
          if (note.length() == 0) return "";
        int k = note.indexOf('\n');
        String s = (k < 0 ? note : note.substring(0, k)).trim();
        if (s.length() > 30) s = s.substring(0, 30) + "…";
        return s;
    }
}
