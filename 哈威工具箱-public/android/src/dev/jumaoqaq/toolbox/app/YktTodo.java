package dev.jumaoqaq.toolbox.app;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;
import java.util.Locale;

/**
 * 待办与截止。
 *
 * 两条数据源，差别很大：
 * - 考试：有跨课程汇总接口 /v/rain_exam/get_upcoming_exam/，一次请求就够
 * - 试卷：没有汇总接口，只能逐门课拉章节树过滤 leaf_type=9
 *
 * 试卷的截止时间直接取章节树里的 score_deadline，实测与 quiz_info 的 deadline 一致，
 * 所以不用再多查一次 quiz_info。
 */
public class YktTodo {

    /** 章节树并发数。一次全发容易被限流，5 个是实测比较稳的值。 */
    private static final int BATCH = 5;

    /**
     * 已截止超过 一个月（30 天）的不再显示——learning_list 会把历史学期的课也返回来，
     * 那些过期卷子堆在列表里没人看。截止一个月内仍保留（截止当天还想看成绩/答案的场景）。
     */
    static final long OVERDUE_KEEP_MS = 30L * 86400000L;

    static boolean overdue(Ykt.Todo t) {
        return t.endMs > 0 && t.endMs < System.currentTimeMillis() - OVERDUE_KEEP_MS;
    }

    /**
     * 两源合并后的全量待办（过滤已截止 30 天+之后），给 YktReminder 排闹钟用。
     * 考试和试卷各自完成时就 merge 一次，谁后完成谁触发重排。
     */
    private static final List<Ykt.Todo> ALL =
            Collections.synchronizedList(new ArrayList<Ykt.Todo>());

    private static void mergeAndSchedule(Activity a, String kind, List<Ykt.Todo> part) {
        synchronized (ALL) {
            for (int i = ALL.size() - 1; i >= 0; i--) {
                if (kind.equals(ALL.get(i).kind)) ALL.remove(i);
            }
            ALL.addAll(part);
            YktReminder.schedule(a, ALL);
        }
    }

    /**
     * 用当前内存里的待办快照立即重排闹钟。
     * 给提醒设置弹窗用：保存提前量后立刻生效，不等下次进待办页。
     */
    public static void reschedule(Activity a) {
        List<Ykt.Todo> snapshot;
        synchronized (ALL) {
            snapshot = new ArrayList<Ykt.Todo>(ALL);
        }
        YktReminder.schedule(a, snapshot);
    }

    public static View build(final Activity a, final MainActivity host) {
        LinearLayout inner = Ui.column(a);

        LinearLayout examCard = Ui.card(a);
        examCard.addView(Ui.sectionTitle(a, "考试"));
        LinearLayout examBox = Ui.column(a);
        examCard.addView(examBox);
        TextView examTip = Ui.tv(a, "加载中…", 12f, Ui.TEXT_HINT, false);
        examTip.setPadding(0, Ui.dp(a, 8), 0, 0);
        examCard.addView(examTip);
        inner.addView(examCard);

        inner.addView(Ui.space(a, 12));

        LinearLayout hwCard = Ui.card(a);
        hwCard.addView(Ui.sectionTitle(a, "作业"));
        LinearLayout hwBox = Ui.column(a);
        hwCard.addView(hwBox);
        TextView hwTip = Ui.tv(a, "准备同步…", 12f, Ui.TEXT_HINT, false);
        hwTip.setPadding(0, Ui.dp(a, 8), 0, 0);
        hwCard.addView(hwTip);
        inner.addView(hwCard);

        inner.addView(Ui.space(a, 12));

        LinearLayout quizCard = Ui.card(a);
        quizCard.addView(Ui.sectionTitle(a, "试卷"));
        LinearLayout quizBox = Ui.column(a);
        quizCard.addView(quizBox);
        TextView quizTip = Ui.tv(a, "准备同步…", 12f, Ui.TEXT_HINT, false);
        quizTip.setPadding(0, Ui.dp(a, 8), 0, 0);
        quizCard.addView(quizTip);
        inner.addView(quizCard);

        final ExamState exams = new ExamState();
        loadExams(a, host, exams, examBox, examTip);
        loadTree(a, host, exams, hwBox, hwTip, quizBox, quizTip);

        return Ui.scrollTight(a, inner);
    }

    // ================= 考试 =================

    /**
     * 考试数据有两个来源，必须合并：
     * - upcoming 汇总接口：一次请求跨课程全出，id 直接是 exam_id；
     *   但它只收「未开始」的考试——做了一半、进行中的考试不返回（2026-12-01 实测漏了
     *   概率论的「2026作业10」，它完成一半，upcoming 没给，官方未完成列表里有）。
     * - 章节树 leaf_type=5：全量，但 id 是 leaf id（进作答页再换票）。
     * 两边按 课程名+标题 去重，upcoming 优先（少一跳）。
     */
    private static class ExamState {
        final List<Ykt.Todo> upcoming = new ArrayList<Ykt.Todo>();
        final List<Ykt.Todo> tree = new ArrayList<Ykt.Todo>();
        LinearLayout box;
        TextView tip;
        Activity act;
        MainActivity host;
        /** 两段式渲染：先查完所有 cover 状态再一次性出列表，避免卡片闪现又消失。 */
        int checksLeft = 0;
        boolean rendered = false;
        List<Ykt.Todo> lastList = new ArrayList<Ykt.Todo>();
    }

    private static String dedupeKey(Ykt.Todo t) {
        // 不能拿课程名拼键：upcoming 的 classroom_name 带「2026秋-202601」前缀，
        // 章节树的 c.name 是短名，同一场考试两边名字对不上。cid 是同一个 classroom_id。
        return t.title + "|" + t.cid;
    }

    /**
     * 第一段：合并两路考试、起状态核查。**不直接渲染卡片**——
     * 先把已交卷的查出来再一次性出列表，否则卡片先摆出来再一张张消失很难看。
     * 全查完（或 12 秒超时兜底）才 renderExamList。
     */
    private static void renderExams(Activity a, MainActivity host, ExamState exams) {
        if (exams.box == null || !exams.box.isAttachedToWindow()) return;
        long now = System.currentTimeMillis();
        LinkedHashMap<String, Ykt.Todo> merged = new LinkedHashMap<String, Ykt.Todo>();
        for (int i = 0; i < exams.upcoming.size(); i++) {
            Ykt.Todo t = exams.upcoming.get(i);
            if (t.submitted) continue;                    // 已交卷的不摆
            if (t.endMs > 0 && t.endMs < now) continue;   // 已截止的不摆
            if (!overdue(t)) merged.put(dedupeKey(t), t);
        }
        for (int i = 0; i < exams.tree.size(); i++) {
            Ykt.Todo t = exams.tree.get(i);
            if (t.submitted) continue;                    // 已交卷的不摆
            if (t.endMs > 0 && t.endMs < now) continue;   // 已截止的不摆
            if (!overdue(t) && !merged.containsKey(dedupeKey(t))) merged.put(dedupeKey(t), t);
        }
        exams.lastList = new ArrayList<Ykt.Todo>(merged.values());
        exams.checksLeft = 0;
        for (int i = 0; i < exams.lastList.size(); i++) {
            if (startCoverCheck(a, exams, exams.lastList.get(i))) exams.checksLeft++;
        }
        if (exams.checksLeft == 0) {
            renderExamList(a, host, exams);
            return;
        }
        exams.rendered = false;   // 新一轮核查期间别让零星回调触发中间态渲染
        exams.tip.setText("正在核对考试状态…");
        // 超时兜底：个别 cover 卡住不能让列表永远不出来；晚到的照常摘
        new android.os.Handler().postDelayed(new Runnable() {
            @Override
            public void run() {
                if (!exams.rendered && exams.checksLeft > 0
                        && exams.box != null && exams.box.isAttachedToWindow()) {
                    exams.checksLeft = 0;
                    renderExamList(exams.act, exams.host, exams);
                }
            }
        }, 12000);
    }

    /** 第二段：真正的列表渲染（排序、提示、闹钟、逐条挂点击）。 */
    private static void renderExamList(Activity a, MainActivity host, ExamState exams) {
        if (exams.box == null || !exams.box.isAttachedToWindow()) return;
        exams.rendered = true;
        // 关键：按核查后的 submitted 标记重滤一遍——核查是在 lastList 定好之后
        // 进行的，已交卷的标记只写在 Todo 对象上，这里不重滤就等于白查
        List<Ykt.Todo> list = new ArrayList<Ykt.Todo>();
        for (int i = 0; i < exams.lastList.size(); i++) {
            if (!exams.lastList.get(i).submitted) list.add(exams.lastList.get(i));
        }
        exams.box.removeAllViews();
        if (list.isEmpty()) {
            exams.tip.setText("目前没有待考的考试。");
            return;
        }
        sort(list);
        exams.tip.setText("共 " + list.size() + " 项，点开可在 App 内作答");
        mergeAndSchedule(a, "exam", list);
        for (int i = 0; i < list.size(); i++) {
            exams.box.addView(item(a, host, list.get(i)));
        }
    }

    private static void loadExams(final Activity a, final MainActivity host,
                                  final ExamState exams,
                                  LinearLayout box, TextView tip) {
        exams.box = box;
        exams.tip = tip;
        exams.act = a;
        exams.host = host;
        sCoverDone.clear();
        Ykt.upcoming(a, new Ykt.Cb() {
            @Override
            public void ok(Object json) {
                if (!box.isAttachedToWindow()) return;
                exams.upcoming.clear();
                exams.upcoming.addAll(Ykt.parseUpcoming(json));
                renderExams(a, host, exams);
            }

            @Override
            public void fail(String msg) {
                // upcoming 挂了先报错；章节树扫完会兜底渲染合并结果
                tip.setText("考试列表加载失败：" + msg);
                exams.upcoming.clear();
            }
        });
    }

    // ================= 考试提交状态过滤 =================
    // is_assessed 是「已批改」不是「已提交」，滤不掉答完的考试。
    // 真字段是 cover.data.result.status（2026-12-02 诊断文档实锤）：
    //   1 = 未交卷（含做一半没交的，如作业10）；4 = 已交卷已出分（如专题一~四）。
    //   阈值取 >=3：4 已证实；2/3 未见（可能「进行中/已交未出分」），保守只滤 3+。
    //   cover 一场一查，查到已交的就把该项从列表摘掉并重渲染。

    private static final java.util.HashSet<String> sCoverDone = new java.util.HashSet<String>();

    /**
     * 起一场考试的 cover 核查。返回 true = 有异步请求在途（调用方计入 checksLeft）；
     * false = 之前查过（结果已在 submitted 标记里），本轮直接算完成。
     */
    private static boolean startCoverCheck(final Activity a, final ExamState st, final Ykt.Todo t) {
        if (!sCoverDone.add(dedupeKey(t))) return false;
        if (st.upcoming.contains(t)) {
            // 待办汇总的 id 就是 exam_id，直接查 cover
            checkCover(a, st, t, t.id);
            return true;
        }
        Ykt.leafInfo(a, t.cid, t.id, new Ykt.Cb() {
            @Override
            public void ok(Object j) {
                String biz = Ykt.leafBizId(j);
                checkCover(a, st, t, biz.length() > 0 ? biz : t.id);
            }

            @Override
            public void fail(String msg) {
                // 换不出 exam_id 就保持显示，进页后还有 cover 拦截兜底
                checkCover(a, st, t, t.id);
            }
        });
        return true;
    }

    /** 一场考试的核查彻底结束（成功或失败都算）：计数递减，归零时一次性渲染。 */
    private static void examCheckDone(Activity a, ExamState st) {
        if (st.box == null || !st.box.isAttachedToWindow()) return;
        if (st.rendered) {
            // 已渲染过（超时兜底出的列表）：晚到的「已交卷」照样把卡片摘掉
            renderExamList(a, st.host, st);
            return;
        }
        if (--st.checksLeft <= 0) renderExamList(a, st.host, st);
    }

    private static void checkCover(final Activity a, final ExamState st,
                                   final Ykt.Todo t, final String examId) {
        Ykt.examCover(a, t.cid, examId, new Ykt.Cb() {
            @Override
            public void ok(Object j) {
                Map<String, Object> d = Net.Json.obj(Net.Json.obj(j).get("data"));
                Map<String, Object> r = Net.Json.obj(d.get("result"));
                double s = Net.Json.num(r, "status", 1);
                android.util.Log.i("YktTodo", "考试[" + t.title + "] result.status=" + s);
                if (s >= 3) t.submitted = true;
                examCheckDone(a, st);
            }

            @Override
            public void fail(String msg) {
                // cover 查不到不滤，宁多勿漏；进页后 examCover 拦截兜底
                examCheckDone(a, st);
            }
        });
    }

    // ================= 作业与试卷（同一棵章节树，一次扫描两个都出） =================

    private static void loadTree(final Activity a, final MainActivity host,
                                 final ExamState exams,
                                 final LinearLayout hwBox, final TextView hwTip,
                                 final LinearLayout quizBox, final TextView quizTip) {
        Ykt.courses(a, new Ykt.Cb() {
            @Override
            public void ok(Object json) {
                List<Ykt.Course> cs = Ykt.parseCourses(json);
                if (cs.isEmpty()) {
                    hwTip.setText("没有课程。");
                    quizTip.setText("没有课程。");
                    return;
                }
                List<Ykt.Todo> outHw = new ArrayList<Ykt.Todo>();
                List<Ykt.Todo> outQuiz = new ArrayList<Ykt.Todo>();
                scanBatch(a, host, cs, 0, exams, outHw, outQuiz, hwBox, hwTip, quizBox, quizTip);
            }

            @Override
            public void fail(String msg) {
                hwTip.setText("课程列表加载失败：" + msg);
                quizTip.setText("课程列表加载失败：" + msg);
            }
        });
    }

    private static void scanBatch(final Activity a, final MainActivity host,
                                  final List<Ykt.Course> cs, final int from,
                                  final ExamState exams,
                                  final List<Ykt.Todo> outHw, final List<Ykt.Todo> outQuiz,
                                  final LinearLayout hwBox, final TextView hwTip,
                                  final LinearLayout quizBox, final TextView quizTip) {
        if (from >= cs.size()) {
            renderList(a, host, outHw, hwBox, hwTip, "没有找到作业。");
            renderList(a, host, outQuiz, quizBox, quizTip, "没有找到带截止时间的试卷。");
            // 闹钟照着两份快照重排：作业 kind=hw、试卷 kind=quiz，互不干扰
            mergeAndSchedule(a, "hw", new ArrayList<Ykt.Todo>(outHw));
            mergeAndSchedule(a, "quiz", new ArrayList<Ykt.Todo>(outQuiz));
            // 树扫完是考试合并渲染的最后一站：upcoming 先到时这里把树里的补进去
            renderExams(a, host, exams);
            return;
        }
        final int to = Math.min(from + BATCH, cs.size());
        hwTip.setText("正在同步 " + to + " / " + cs.size() + "…");
        quizTip.setText("正在同步 " + to + " / " + cs.size() + "…");
        final int[] left = new int[]{to - from};
        for (int i = from; i < to; i++) {
            final Ykt.Course c = cs.get(i);
            Ykt.chapter(a, c, new Ykt.Cb() {
                @Override
                public void ok(Object json) {
                    List<Ykt.Leaf> ls = Ykt.parseLeaves(json);
                    for (int k = 0; k < ls.size(); k++) {
                        Ykt.Leaf lf = ls.get(k);
                        Ykt.Todo t = new Ykt.Todo();
                        t.title = lf.name;
                        t.courseName = c.name;
                        t.cid = c.classId;
                        t.id = lf.id;
                        t.endMs = lf.deadlineMs;
                        if (lf.leafType == 9 || lf.leafType == 15) {
                            t.kind = "quiz";
                            outQuiz.add(t);
                        } else if (lf.leafType == 6) {
                            t.kind = "hw";
                            outHw.add(t);
                        } else if (lf.leafType == 5) {
                            // 树里的考试也收：upcoming 只返回未开考的，
                            // 进行中/官方列表挂「考试」标签的树节点靠这里兜底。
                            // 已交卷/已结束的（is_assessed=true）不摆——都交了也改不了
                            if (!lf.assessed) {
                                t.kind = "exam";
                                exams.tree.add(t);
                            }
                        }
                    }
                    tick(a, host, cs, to, exams, left, outHw, outQuiz, hwBox, hwTip, quizBox, quizTip);
                }

                @Override
                public void fail(String msg) {
                    tick(a, host, cs, to, exams, left, outHw, outQuiz, hwBox, hwTip, quizBox, quizTip);
                }
            });
        }
    }

    /** 过滤掉截止超过 30 天的（历史学期垃圾），返回过滤后的快照。 */
    private static List<Ykt.Todo> keepCurrent(List<Ykt.Todo> list) {
        List<Ykt.Todo> keep = new ArrayList<Ykt.Todo>();
        for (int i = 0; i < list.size(); i++) {
            if (!overdue(list.get(i))) keep.add(list.get(i));
        }
        return keep;
    }

    /** 列表渲染：排序、过期垫底、统计提示、逐条挂点击。emptyHint 是空列表文案。 */
    private static void renderList(Activity a, MainActivity host, List<Ykt.Todo> out,
                                   LinearLayout box, TextView tip, String emptyHint) {
        box.removeAllViews();
        // 过滤过期太久的
        List<Ykt.Todo> keep = keepCurrent(out);
        out.clear();
        out.addAll(keep);
        if (out.isEmpty()) {
            tip.setText(emptyHint);
            return;
        }
        sort(out);
        int over = 0;
        long now = System.currentTimeMillis();
        for (int i = 0; i < out.size(); i++) {
            long e = out.get(i).endMs;
            if (e > 0 && e < now) over++;
        }
        tip.setText("共 " + out.size() + " 项"
                + (over > 0 ? "（" + over + " 项已截止，排在最后）" : "")
                + "，点开可作答");
        for (int i = 0; i < out.size(); i++) {
            box.addView(item(a, host, out.get(i)));
        }
    }

    private static void tick(final Activity a, final MainActivity host,
                             final List<Ykt.Course> cs, final int to,
                             final ExamState exams, final int[] left,
                             final List<Ykt.Todo> outHw, final List<Ykt.Todo> outQuiz,
                             final LinearLayout hwBox, final TextView hwTip,
                             final LinearLayout quizBox, final TextView quizTip) {
        left[0]--;
        if (left[0] <= 0) {
            scanBatch(a, host, cs, to, exams, outHw, outQuiz, hwBox, hwTip, quizBox, quizTip);
        }
    }

    // ================= 渲染 =================

    private static View item(final Activity a, final MainActivity host, final Ykt.Todo t) {
        LinearLayout row = Ui.column(a);
        row.setPadding(0, Ui.dp(a, 10), 0, Ui.dp(a, 8));

        TextView title = Ui.tv(a, t.title, 14f, Ui.TEXT_MAIN, true);
        row.addView(title);

        TextView sub = Ui.tv(a, t.courseName, 12f, Ui.TEXT_SUB, false);
        sub.setSingleLine(true);
        sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        row.addView(sub);

        boolean over = t.endMs > 0 && t.endMs < System.currentTimeMillis();
        TextView time = Ui.tv(a, left(t.endMs) + "　截止 " + when(t.endMs),
                12f, over ? Ui.DANGER : Ui.TEXT_HINT, false);
        row.addView(time);

        row.setClickable(true);
        row.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                // 三条链路各自进各自的页：kind 只决定去哪个页面，取题和提交在页里做
                if ("hw".equals(t.kind)) {
                    host.push(new MainActivity.Page(
                            YktWork.build(a, host, t.cid, t.id, t.title), t.title, true));
                } else if ("quiz".equals(t.kind)) {
                    host.push(new MainActivity.Page(
                            YktQuiz.build(a, host, t.cid, t.id, t.title), t.title, true));
                } else {
                    // 待办汇总的 id 就是 exam_id；章节树 leaf id 在页内自动换票
                    host.push(new MainActivity.Page(
                            YktExam.build(a, host, t.cid, t.id, t.title), t.title, true));
                }
            }
        });
        return row;
    }

    private static void sort(List<Ykt.Todo> list) {
        final long now = System.currentTimeMillis();
        Collections.sort(list, new Comparator<Ykt.Todo>() {
            @Override
            public int compare(Ykt.Todo x, Ykt.Todo y) {
                long a = key(x, now);
                long b = key(y, now);
                return a < b ? -1 : (a > b ? 1 : 0);
            }
        });
    }

    /**
     * 排序键。learning_list 会把历史学期的课也返回来，那些课的试卷全是过期很久的，
     * 直接按截止时间排会把它们顶到最前面，所以过期的统一垫底。
     */
    private static long key(Ykt.Todo t, long now) {
        if (t.endMs <= 0) return Long.MAX_VALUE - 1;
        if (t.endMs < now) return Long.MAX_VALUE;
        return t.endMs;
    }

    /** 剩余时间。0 表示没有截止时间。 */
    static String left(long endMs) {
        if (endMs <= 0) return "不限时";
        long diff = endMs - System.currentTimeMillis();
        if (diff <= 0) return "已截止";
        long d = diff / 86400000L;
        long h = (diff % 86400000L) / 3600000L;
        long m = (diff % 3600000L) / 60000L;
        if (d > 0) return "还剩 " + d + " 天 " + h + " 小时";
        if (h > 0) return "还剩 " + h + " 小时 " + m + " 分";
        return "还剩 " + m + " 分钟";
    }

    static String when(long ms) {
        if (ms <= 0) return "不限";
        SimpleDateFormat f = new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA);
        return f.format(new Date(ms));
    }

    static void open(Activity a, String url) {
        try {
            Intent it = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            a.startActivity(it);
        } catch (Exception e) {
            Ui.toast(a, "没有可用的浏览器");
        }
    }
}
