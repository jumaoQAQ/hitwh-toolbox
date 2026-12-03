package dev.jumaoqaq.toolbox.app;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 把 {@link ExpDef} 渲染成可用的实验页。
 *
 * <p>结构照网页版：顶部一个「📸 点击查看板书公式与原始数据」折叠面板，中间输入区，
 * 结果区每项下面一个「▸ 展开查看过程」折叠条。</p>
 */
public class ExpPage {

    public static MainActivity.Page build(final Activity a, final MainActivity host, final ExpDef def) {
        final List<EditText> inputs = new ArrayList<EditText>();
        final List<String> keys = new ArrayList<String>();
        final Map<String, TextView> valView = new LinkedHashMap<String, TextView>();
        final Map<String, TexRich> procView = new LinkedHashMap<String, TexRich>();
        final Map<String, Collapse> procBox = new LinkedHashMap<String, Collapse>();

        LinearLayout inner = Ui.column(a);

        // ---- 顶部：标题、说明、板书 ----
        LinearLayout head = Ui.column(a);
        head.setPadding(0, 0, 0, Ui.dp(a, 12));
        // 标题已在顶栏显示，这里不再重复（避免一屏两个同名大标题）

        if (def.note.length() > 0) {
            // 说明放进独立卡片：正文直接铺在页面底色上又长又散，很难读
            LinearLayout noteCard = Ui.card(a, 14, 0);
            TextView nl = Ui.tv(a, "实验说明", 11.5f, Ui.TEXT_HINT, true);
            noteCard.addView(nl);
            TexRich n = new TexRich(a, 13.5f, Ui.TEXT_SUB);
            n.setSource(def.note);
            n.setPadding(0, Ui.dp(a, 8), 0, 0);
            noteCard.addView(n);
            head.addView(noteCard, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        final Collapse doc = new Collapse(a, "点击查看板书公式与原始数据", false, 0xFFFFF4E5, 0xFFC05621);
        final LinearLayout docBody = Ui.column(a);
        doc.add(docBody);
        doc.onOpen(new Runnable() {
            @Override
            public void run() {
                fillDocs(a, docBody, def);
            }
        });
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dlp.topMargin = Ui.dp(a, 10);
        head.addView(doc, dlp);

        inner.addView(head);

        // ---- 输入区 ----
        for (ExpDef.Group g : def.groups) {
            LinearLayout card = Ui.card(a);
            card.addView(Ui.sectionTitle(a, g.title));

            if (g.cols <= 1) {
                for (ExpDef.Field f : g.fields) {
                    EditText e = Ui.numInput(a, saved(a, def.id, f.id, f.def));
                    inputs.add(e);
                    keys.add(f.id);
                    card.addView(Ui.fieldRow(a, f.label, null, e));
                }
            } else {
                List<ExpDef.Field> fs = g.fields;
                final java.util.List<View> dynCells = new java.util.ArrayList<View>();
                final java.util.List<LinearLayout> dynRows = new java.util.ArrayList<LinearLayout>();
                for (int i = 0; i < fs.size(); i += g.cols) {
                    LinearLayout row = Ui.row(a);
                    LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    rlp.topMargin = Ui.dp(a, 8);
                    row.setLayoutParams(rlp);
                    for (int c = 0; c < g.cols; c++) {
                        int idx = i + c;
                        if (idx >= fs.size()) {
                            View blank = new View(a);
                            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0,
                                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                            blp.rightMargin = Ui.dp(a, 8);
                            row.addView(blank, blp);
                            continue;
                        }
                        ExpDef.Field f = fs.get(idx);
                        LinearLayout cell = Ui.column(a);
                        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0,
                                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                        clp.rightMargin = Ui.dp(a, 8);
                        cell.setLayoutParams(clp);

                        TextView lab = Ui.tv(a, f.label, 11.5f, Ui.TEXT_HINT, false);
                        lab.setSingleLine(true);
                        cell.addView(lab);
                        EditText e = Ui.numInput(a, saved(a, def.id, f.id, f.def));
                        e.setTextSize(14);
                        inputs.add(e);
                        keys.add(f.id);
                        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                        elp.topMargin = Ui.dp(a, 3);
                        cell.addView(e, elp);
                        row.addView(cell);
                        dynCells.add(cell);
                    }
                    card.addView(row);
                    dynRows.add(row);
                }
                // 动态分组：+/- 增减显示数量
                if (g.dynamic) dynControl(a, def.id, g, card, dynCells, dynRows);
            }
            inner.addView(card);
        }

        // ---- 结果区 ----
        LinearLayout resCard = Ui.card(a);
        resCard.addView(Ui.sectionTitle(a, "计算结果"));

        for (ExpDef.Out o : def.outs) {
            LinearLayout block = Ui.column(a);
            block.setPadding(0, Ui.dp(a, 4), 0, Ui.dp(a, 4));

            LinearLayout row = Ui.row(a);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.topMargin = Ui.dp(a, 5);
            row.setLayoutParams(rlp);

            TextView lab = Ui.tv(a, o.label, 13, Ui.TEXT_SUB, false);
            final TextView val = Ui.tv(a, "-", 13, Ui.ACCENT, true);
            val.setGravity(Gravity.END);
            val.setTextIsSelectable(true);
            valView.put(o.id, val);

            row.addView(lab, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(val, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            block.addView(row);

            // 过程折叠条：和网页版的 <details><summary>展开查看过程</summary> 一致
            TexRich proc = new TexRich(a, 13.5f, Ui.TEXT_SUB);
            proc.setPadding(Ui.dp(a, 10), Ui.dp(a, 8), Ui.dp(a, 10), Ui.dp(a, 10));
            proc.setBackgroundColor(0xFFF7FAFC);
            procView.put(o.id, proc);

            Collapse c = new Collapse(a, "展开查看过程", false).compact();
            c.add(proc);
            c.setVisibility(View.GONE);
            procBox.put(o.id, c);

            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.topMargin = Ui.dp(a, 5);
            block.addView(c, clp);

            resCard.addView(block);
        }

        final TextView fin = Ui.finalResult(a, "等待输入...");
        fin.setTextIsSelectable(true);
        resCard.addView(fin);
        inner.addView(resCard);

        // ---- 曲线 ----
        final List<LineChart> chartViews = new ArrayList<LineChart>();
        if (!def.charts.isEmpty()) {
            LinearLayout chartCard = Ui.card(a);
            chartCard.addView(Ui.sectionTitle(a, "曲线"));
            for (int i = 0; i < def.charts.size(); i++) {
                ExpDef.ChartDef cd = def.charts.get(i);
                TextView t = Ui.tv(a, cd.title, 12.5f, Ui.TEXT_SUB, false);
                t.setPadding(0, Ui.dp(a, i == 0 ? 4 : 12), 0, 0);
                chartCard.addView(t);
                LineChart lc = new LineChart(a);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(a, 168));
                lp.topMargin = Ui.dp(a, 4);
                lc.setLayoutParams(lp);
                chartCard.addView(lc);
                chartViews.add(lc);
            }
            inner.addView(chartCard);
        }

        ScrollView sv = Ui.scroll(a, inner);

        // ---- 计算绑定 ----
        final Handler h = new Handler(Looper.getMainLooper());
        final Runnable[] task = new Runnable[1];
        task[0] = new Runnable() {
            @Override
            public void run() {
                ExpDef.In in = new ExpDef.In();
                for (int i = 0; i < inputs.size(); i++) {
                    in.v.put(keys.get(i), Calc.parse(inputs.get(i).getText().toString()));
                }
                ExpDef.Res res = new ExpDef.Res();
                try {
                    def.calc.run(in, res);
                } catch (Throwable t) {
                    res.fin = "计算出错：" + t.getClass().getSimpleName();
                }
                for (ExpDef.Out o : def.outs) {
                    String v = res.vals.get(o.id);
                    valView.get(o.id).setText(v == null || v.length() == 0 ? "-" : v);

                    String p = res.procs.get(o.id);
                    boolean has = p != null && p.length() > 0;
                    procView.get(o.id).setSource(has ? p : "");
                    Collapse c = procBox.get(o.id);
                    c.setVisibility(has ? View.VISIBLE : View.GONE);
                    if (!has) c.setOpen(false);
                }
                fin.setText(res.fin == null || res.fin.length() == 0 ? "等待输入..." : res.fin);

                if (def.chartFn != null && !def.charts.isEmpty()) {
                    for (int i = 0; i < def.charts.size(); i++) def.charts.get(i).clear();
                    def.chartFn.run(in);
                    for (int i = 0; i < chartViews.size(); i++) {
                        chartViews.get(i).setData(def.charts.get(i));
                    }
                }

                // 记住填过的数，下次进来不用重填（统一存储：exp.<id> 一个 JSON 文档）
                String[] flds = new String[keys.size()];
                String[] vals = new String[inputs.size()];
                for (int i = 0; i < inputs.size(); i++) {
                    flds[i] = keys.get(i);
                    vals[i] = inputs.get(i).getText().toString();
                }
                ExpStore.put(a, def.id, flds, vals);
            }
        };

        TextWatcher tw = new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int st, int c, int af) {
            }

            @Override
            public void onTextChanged(CharSequence s, int st, int b, int c) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                // 用户真实输入：busy 保护 + 标脏推送（数据同步）
                DataSync.markInput();
                DataSync.dirty(a, def.id);
                h.removeCallbacks(task[0]);
                h.postDelayed(task[0], 130);
            }
        };
        for (EditText e : inputs) e.addTextChangedListener(tw);

        // 注册同步刷新回调：远端合并到本页数据后把值写回输入框（主线程）
        DataSync.watch(def.id, new DataSync.Watch() {
            @Override
            public void onData(org.json.JSONObject doc) {
                for (int i = 0; i < inputs.size(); i++) {
                    String v = doc.optString(keys.get(i), null);
                    if (v == null || v.length() == 0) continue;
                    EditText e = inputs.get(i);
                    if (!v.equals(e.getText().toString())) e.setText(v);
                }
            }
        });

        sv.post(task[0]);

        // 顶部栏「分享」：生成实验数据长图（保存到相册 / 发送给好友），截图前展开全部计算过程
        MainActivity.Page page = new MainActivity.Page(sv, def.name, true);
        page.rightLabel = "";
        page.rightIcon = R.drawable.ic_share;
        page.right = new Runnable() {
            @Override
            public void run() {
                // 记录折叠条原状态（可见性 + 开合），截图前全展开，截完恢复
                final java.util.List<Collapse> opened = new ArrayList<Collapse>();
                final java.util.List<Boolean> wasOpen = new ArrayList<Boolean>();
                for (Map.Entry<String, Collapse> e : procBox.entrySet()) {
                    Collapse c = e.getValue();
                    if (c.getVisibility() == View.VISIBLE) {
                        opened.add(c);
                        wasOpen.add(c.isOpen());
                    }
                }
                Runnable openAll = new Runnable() {
                    @Override
                    public void run() {
                        for (Collapse c : opened) c.setOpen(true);
                    }
                };
                Runnable restore = new Runnable() {
                    @Override
                    public void run() {
                        for (int i = 0; i < opened.size(); i++) {
                            opened.get(i).setOpen(wasOpen.get(i));
                        }
                    }
                };
                Shot.prompt(a, inner, def.name, openAll, restore);
            }
        };
        return page;
    }

    /** 展开时才建图片，避免一进页面就下载几十张。 */
    static void fillDocs(final Activity a, LinearLayout body, ExpDef def) {
        String[] imgs = Docs.imagesOf(def.id);
        for (int i = 0; i < imgs.length; i++) {
            TextView t = Ui.tv(a, Docs.imgLabel(imgs[i]), 12, Ui.TEXT_HINT, false);
            if (i > 0) t.setPadding(0, Ui.dp(a, 12), 0, 0);
            body.addView(t);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = Ui.dp(a, 6);
            body.addView(Img.auto(a, "images/" + imgs[i], 170), lp);
        }

        final TextView pdf = Ui.button(a, "打开课本原文（PDF）", Ui.BRAND);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.topMargin = Ui.dp(a, 12);
        pdf.setLayoutParams(plp);
        pdf.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Ui.busy(pdf, true, "正在下载…");
                Pdf.open(a, Version.HOME + "books/" + def.id + ".pdf", def.name,
                        new Runnable() {
                            @Override
                            public void run() {
                                Ui.busy(pdf, false, null);
                            }
                        });
            }
        });
        body.addView(pdf);

        if (imgs.length == 0) {
            body.addView(Ui.hint(a, "这个实验没有板书图片。"));
        } else {
            TextView tip = Ui.hint(a, "点图片可以全屏看细节。");
            tip.setPadding(0, Ui.dp(a, 8), 0, 0);
            body.addView(tip);
        }
    }

    /** 上次填过的数值，没有就用默认值。 */
    /** 动态分组的 +/- 控件：只改可见性，不重建视图，输入不会丢。 */
    static void dynControl(Activity a, String expId, ExpDef.Group g, LinearLayout card,
                           final java.util.List<View> cells, final java.util.List<LinearLayout> rows) {
        final String key = "__dyn_" + g.title.hashCode();
        int init = g.dynDefault > 0 ? g.dynDefault : g.fields.size();
        String stored = ExpStore.get(a, expId, key);
        if (stored != null) {
            try { init = Integer.parseInt(stored.trim()); } catch (Exception ignored) { }
        }
        final int total = g.fields.size();
        final int hi = g.dynMax > 0 ? Math.min(g.dynMax, total) : total;
        final int[] cur = {Math.max(g.dynMin, Math.min(hi, init))};

        LinearLayout ctl = Ui.row(a);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.topMargin = Ui.dp(a, 12);
        ctl.setLayoutParams(clp);

        TextView minus = Ui.buttonSoft(a, "−");
        TextView info = Ui.tv(a, "", 12.5f, Ui.TEXT_HINT, false);
        info.setGravity(Gravity.CENTER);
        TextView plus = Ui.buttonSoft(a, "＋");

        ctl.addView(minus, new LinearLayout.LayoutParams(Ui.dp(a, 54), ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        ctl.addView(info, ilp);
        ctl.addView(plus, new LinearLayout.LayoutParams(Ui.dp(a, 54), ViewGroup.LayoutParams.WRAP_CONTENT));
        card.addView(ctl);

        applyDyn(cells, rows, cur[0], info);
        minus.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (cur[0] > g.dynMin) {
                    cur[0]--;
                    ExpStore.put(a, expId, new String[]{key}, new String[]{String.valueOf(cur[0])});
                    applyDyn(cells, rows, cur[0], info);
                } else {
                    Ui.toast(a, "最少 " + g.dynMin + " 项");
                }
            }
        });
        plus.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (cur[0] < hi) {
                    cur[0]++;
                    ExpStore.put(a, expId, new String[]{key}, new String[]{String.valueOf(cur[0])});
                    applyDyn(cells, rows, cur[0], info);
                } else {
                    Ui.toast(a, "最多 " + hi + " 项");
                }
            }
        });
    }

    /** 只显示前 n 个格子；整行都空的行直接收起来。 */
    static void applyDyn(java.util.List<View> cells, java.util.List<LinearLayout> rows, int n, TextView info) {
        for (int i = 0; i < cells.size(); i++) {
            cells.get(i).setVisibility(i < n ? View.VISIBLE : View.INVISIBLE);
        }
        for (int r = 0; r < rows.size(); r++) {
            LinearLayout row = rows.get(r);
            boolean any = false;
            for (int i = 0; i < row.getChildCount(); i++) {
                View ch = row.getChildAt(i);
                if (ch instanceof LinearLayout && ch.getVisibility() == View.VISIBLE) { any = true; break; }
            }
            row.setVisibility(any ? View.VISIBLE : View.GONE);
        }
        if (info != null) info.setText("共 " + n + " 项");
    }
    static String saved(Activity a, String expId, String field, String def) {
        String v = ExpStore.get(a, expId, field);
        return v == null ? def : v;
    }
}
