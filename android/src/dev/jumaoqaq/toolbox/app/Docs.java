package dev.jumaoqaq.toolbox.app;

import android.app.Activity;
import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;


/** 两张纯内容页：更新日志、声速教室（H134）走法。 */
public class Docs {

    // ===================== 更新日志 =====================

    static final String[][] LOGS = {
            {"2026-11-29",
                    "  课程页更好加课了：搜不到时可以直接点「添加『你搜的词』」，表单默认只露课程名，课时/分数构成/专业收进「更多信息」里\n  管理员可以批量导入课程：粘一段名单，一行一个，重名自动跳过（一次最多 300 门）\n  课程支持编辑：添加者本人或管理员可以改课程名、课时、分数构成、适用专业，不用删掉重加了\n  公式页在公式排完版之前显示「公式排版中，请稍候…」，不会再看到未排版的 LaTeX 原文；公式库加载失败时自动恢复显示\n  生成长图更稳：出图前会先等公式渲染完成；网速慢时会提示「正在等待公式渲染」，不会再出现图片里公式变成原始代码的情况\n  加载提速：实验平台首屏不再等 2.5 MB 脚本和整本板书图片，弱网下白屏时间从数秒降到 0.2 秒级，切页也更跟手（图片仍是原图，清晰度不变）\n  主页顶栏支持登录 / 注册：与两个评价页共用同一账号，登录后可改密码、退出，换个页面不用再登\n  课程评价页也支持管理员「成员管理」：重置密码、删除账号\n  新增「📚 课程评价」：课时、成绩构成、适用专业，支持按专业筛选\n  首页改版为「哈威工具箱」：大物实验平台 / 老师评价 / 课程评价 三个入口并列，视觉风格与实验平台统一\n  更新日志移到主页顶部栏；致谢名单放到主页底部\n  老师评价页：成员管理收进账号菜单（仅管理员可见）；「刷新」移到筛选栏，去掉「清空」"},
            {"2026-11-28",
                    "  新增「⭐ 老师评价」系统：点进去即可给你喜欢的老师打分评价，也能供大家未来参考\n  支持 1–5 星评分、匿名写评价、在别人的评价下回复；每人每位老师一条，可随时修改\n  支持按名字搜索、按科目筛选，以及按评分 / 评价数 / 最新排序\n  可以自己添加老师，提交后立刻出现在列表\n  评价页新增：修改密码、意见反馈、举报；管理员可在后台删除内容、重置密码、管理成员\n  移动端排版优化：卡片单列、按钮自适应、输入框铺满屏宽\n  入口：顶部「⭐ 老师评价」按钮，以及红榜页的「✍️ 给老师写评价」"},
            {"2026-11-12",
                    "  新增「老师红榜」页面：顶部导航加入口，只列教师名录，不排名、不打分、不设负面评价；页内附《实验课表》PDF 下载（2026秋季-实验课表.pdf，17 页）\n  新增「声速的测定教室走法」：首页第一张卡片（黄色标识），H134 五步图文路线，致谢 @栋梁之才\n  刚体转动惯量重构：挂钩 / 圆盘 / 圆环 / 圆柱质量改为用户输入，与系统参数分开；空载与圆盘、圆环的塔轮半径统一为 20 / 25 mm 各 3 次；平行轴定理改为 2 个位置 × 3 次（5 / 20 / 20 g），改用 J 的相对误差判定，E < 10 % 即通过\n  光栅补充相对不确定度 E_d、E_λ（U/d、U/λ × 100%）\n  导热系数冷却曲线改为逐行输入，可用 + / − 增删数据项，间隔仍为 20 s\n  Labview 图表纵坐标改为实测值，测量数据按扣除空载读数 F₀ 处理，g测 = 9.698 m/s²\n  修复全站公式渲染：部分 \\times、\\mathrm 因多写一层反斜杠显示成 \"times\"，共修正 21 处，并清理多余括号"},
            {"2026-11-07",
                    "  重新检查全部 16 个实验：切换、计算、图表、公式排版全部正常\n  修复光栅实验无法使用的问题（关联函数 grDeg 被误删，已恢复）\n  补全缺失的计算过程：密立根（平均电量 / 绝对误差 / 相对误差）、声速（A 类不确定度、时差法最小二乘）、弦振动（平均波速 / 理论波速 / 反算线密度）、Labview（最小二乘拟合）、电表改装（反算中值电阻）、光敏电阻（计算说明）、平均值计算器（N 与相对不确定度）\n  修正声速页「不确定度」展开块空白（元素 id 与脚本不一致）\n  新增默认数据版本号机制：改动内置数据后，旧存档自动作废，无需手动重置"},
            {"2026-11-05",
                    "  声速实验改用实测数据（f = 35.530 kHz，12 个波腹 + 正反相各 6 点 + 6 组 x–t）\n  数据处理按实验要求重写：驻波法/相位比较法用逐差法求 λ 并给出 A 类不确定度，写出 v 的标准表达式\n  时差法补充最小二乘完整计算过程（Σt、Σx、Σt²、Σtx、Σx² → K、a、r）\n  声速页精简：删除第二张图片、系统参数栏与实验过程卡片，谐振频率改为自行填写"},
            {"2026-11-03",
                    "  Labview 实验补充拉力测量数据表与两段程序截图（程序框图 / 前面板）\n  砝码质量改为 0 / 50 / 150 … 950 g，新增零点读数与「零点参与拟合」开关\n  表格调整为：砝码质量 → 测量数据 → 理论拉力（m·g）→ 实际拉力（拟合）"},
            {"2026-11-02",
                    "  磁耦合实验按最新要求重做：频率 9 组、距离 9 组、中继位置 12 组，全部换为实测数据\n  DIY 部分改为「测电感 + 给定 10000 pF 算理论共振频率」，不再用匝数/半径推算"},
            {"2026-10-30",
                    "  电表改装实验按实验数据表重做：加入数据表照片\n  欧姆表改为 21 列标度表（0 → 10⁴ Ω → ∞，指针位置取整）\n  新增 R₂理 = R_g/4、R_M理 = 1500 − R_g 的理论值显示"},
            {"2026-10-27",
                    "  全部可计算实验加入默认数据（数据取自实验报告实物），打开即可看到完整示例\n  补齐所有实验的板书图片；弦振动、磁耦合暂无实验报告，仅提供板书与课本\n  惠斯通电桥改为 4 组测量（参考电阻 510 / 820 / 3000 / 51000 Ω）\n  修正 12 处数据笔误：声速 2 处、RLC 1 处、刚体转动惯量 9 处\n  手机端排版优化；新增本更新日志；搜索支持拼音与首字母\n  公式全部改为 LaTeX（MathJax）排版，分式与根号标准呈现"},
            {"2026-10-26",
                    "  每个实验可下载对应课本原文 PDF（共 15 份，按章节拆分）\n  新增「实用工具」：线性最小二乘拟合、不确定度传递、单位换算\n  新增异常数据检测提醒：数据明显不合理或结果异常时提示\n  新增进入时的更新提示弹窗（可「不再提醒」）"},
            {"2026-10-24",
                    "  图片压缩 76%（20.3 MB → 4.8 MB）并按需加载，首屏 3.2 s → 0.15 s\n  图表与导出依赖本地化，断网也能正常使用\n  支持链接分享当前实验、刷新保持、重新打开回到首页\n  2026-10-23 及更早\n  光敏电阻 / 光敏三极管页重做：6 张数据表 + 4 张曲线图\n  电表改装与校准页重做：4 张数据表 + 3 张图 + 欧姆表表盘刻度\n  平均值计算器升级：A/B 类不确定度合成、有效数字自动修约、一键复制\n  界面重构，输入数据自动保存在本地\n  📢 本次更新\n  登录\n  昵称\n  密码\n  忘记密码找管理员重置，暂不支持自助找回。\n  昵称（登录用，也是大家看到的名字）\n  密码\n  注册后两个评价页都不用再登一次。昵称就是登录名，忘了找不回来。\n  修改密码\n  原密码\n  新密码（至少 8 位）\n  改完后其他设备上的登录会自动失效。\n  ⚠️ 本平台为纯公益开源项目，禁止任何形式的倒卖！\n  如有建议或反馈，请联系 QQ：3409926706"},
    };

    public static View logs(Activity a) {
        LinearLayout inner = Ui.column(a);

        TextView sub = Ui.hint(a, "和网页版同一份记录。");
        sub.setPadding(0, 0, 0, Ui.dp(a, 12));
        inner.addView(sub);

        for (int i = 0; i < LOGS.length; i++) {
            LinearLayout card = Ui.card(a);

            TextView date = Ui.tv(a, LOGS[i][0], 14, Ui.BRAND, true);
            card.addView(date);

            String[] items = LOGS[i][1].split("\n");
            for (int k = 0; k < items.length; k++) {
                String line = items[k].trim();
                if (line.length() == 0) continue;
                TextView t = Ui.tv(a, "· " + line, 13, Ui.TEXT_SUB, false);
                t.setLineSpacing(Ui.dp(a, 4), 1f);
                t.setPadding(0, Ui.dp(a, 7), 0, 0);
                card.addView(t);
            }
            inner.addView(card);
        }

        TextView foot = Ui.tv(a, "只列得出来的改动，细节以网页版为准。", 11.5f, Ui.TEXT_HINT, false);
        foot.setGravity(Gravity.CENTER);
        foot.setPadding(0, Ui.dp(a, 4), 0, Ui.dp(a, 16));
        inner.addView(foot);

        return Ui.scroll(a, inner);
    }

    // ===================== H134 走法 =====================

    static final String[] INTRO = {
            "感谢@栋梁之才 提供的教程，原帖在小蜗宇宙，搜索《H134该怎么走》",
            "《声速的测定》这个实验和其他的大物实验不太一样，因为其他实验基本上都集中在N楼5楼，而这个实验却是在H134。在H楼也就算了，问题是这个教室的位置还非常隐蔽。我今天上午走了走，本来以为从正门进入H楼是可以找到的，没想到正门的那条走廊从头到尾最多只到H126（应该是吧，我有点忘了），根本看不见H134的踪影。于是我就把整个H楼找了个底朝天，经过了不懈的努力（bushi），我终于误打误撞找到了H134这间教室。不得不说，这个位置实在是太隐蔽了，很多人都会迷路。所以我不得不写一篇帖子，来帮助大家找到这间隐蔽的教室。",
            "教程如下："
    };

    static final String[] STEP_TXT = {
            "先来到G楼右侧的十字路口（学苑路和湖西路的交汇处），往去往学苑餐厅的那条方向走。",
            "进入学苑路后，往右转，找到新能源学院。沿着路口走进去，然后按箭头方向左转。",
            "左转后，你可以看到有一条小道。沿着小道方向往右拐。",
            "进去后你就可以看到主楼后面有一个隐蔽的侧门（如图中红圈所示）。从这个侧门进去。",
            "进去后，正对着你的就是H134了。"
    };

    static final String[] STEP_IMG = {
            "images/guide1.jpg", "images/guide2.jpg", "images/guide3.jpg",
            "images/guide4.jpg", "images/guide5.jpg",
    };

    public static View guide(Activity a) {
        LinearLayout inner = Ui.column(a);

        LinearLayout head = Ui.card(a);
        head.addView(Ui.sectionTitle(a, "🎯 声速的测定教室走法"));
        for (int i = 0; i < INTRO.length; i++) {
            TextView t = Ui.tv(a, INTRO[i], 13, i == 0 ? Ui.BRAND : Ui.TEXT_SUB, false);
            t.setLineSpacing(Ui.dp(a, 4), 1f);
            t.setPadding(0, Ui.dp(a, i == 0 ? 0 : 8), 0, 0);
            head.addView(t);
        }
        inner.addView(head);

        for (int i = 0; i < STEP_TXT.length; i++) {
            LinearLayout card = Ui.card(a);

            LinearLayout h = Ui.row(a);
            TextView no = Ui.tv(a, String.valueOf(i + 1), 13, 0xFFFFFFFF, true);
            no.setGravity(Gravity.CENTER);
            android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
            g.setColor(Ui.BRAND);
            g.setCornerRadius(Ui.dp(a, 20));
            no.setBackground(g);
            int s = Ui.dp(a, 22);
            h.addView(no, new LinearLayout.LayoutParams(s, s));
            TextView step = Ui.tv(a, "第 " + (i + 1) + " 步", 13.5f, Ui.TEXT_MAIN, true);
            step.setPadding(Ui.dp(a, 9), 0, 0, 0);
            h.addView(step);
            card.addView(h);

            TextView txt = Ui.tv(a, STEP_TXT[i], 13.5f, Ui.TEXT_SUB, false);
            txt.setLineSpacing(Ui.dp(a, 4), 1f);
            txt.setPadding(0, Ui.dp(a, 9), 0, 0);
            card.addView(txt);

            card.addView(photo(a, STEP_IMG[i]));
            inner.addView(card);
        }

        TextView tip = Ui.tv(a, "图片来自网页版，点一下用浏览器打开原图。", 11.5f, Ui.TEXT_HINT, false);
        tip.setGravity(Gravity.CENTER);
        tip.setPadding(0, Ui.dp(a, 4), 0, Ui.dp(a, 16));
        inner.addView(tip);

        return Ui.scroll(a, inner);
    }

    /** 联网加载一张图，等比塞进 190dp 高的框里；加载完之前是灰底占位。 */
    static View photo(final Activity a, final String path) {
        return Img.auto(a, path, 190);
    }

    // ===================== 每个实验的资料 =====================

    /** 实验 id -> 板书/数据表图片。顺序与网页版一致。 */
    static final String[][] EXP_IMG = {
            {"wheatstone", "ban1.jpg", "data1.jpg"},
            {"youngs", "ban2.jpg", "data2.jpg"},
            {"thermal", "ban3.jpg", "data3.jpg"},
            {"millikan", "ban4.jpg", "data4.jpg"},
            {"galvanometer", "ban5.jpg", "data5.jpg", "sheet5.jpg"},
            {"photoresistor", "ban6.jpg", "data6.jpg"},
            {"rlc", "ban7.jpg", "data7.jpg"},
            {"electron", "ban8.jpg", "data8.jpg"},
            {"dynamics", "ban9.jpg", "data9.jpg"},
            {"stringWave", "ban10.jpg", "data10.jpg"},
            {"inertia", "ban11.jpg", "data11.jpg"},
            {"sound", "ban12.jpg"},
            {"grating", "ban13.jpg", "data13.jpg", "ban13b.jpg", "data13b.jpg"},
            {"magnetic", "ban14.jpg", "data14.jpg", "dev14.jpg"},
            {"labview", "ban15.jpg", "data15.jpg", "lv1_diagram.jpg", "lv1_panel.jpg",
                    "lv2_diagram.jpg", "lv2_panel.jpg"},
    };

    static String[] imagesOf(String expId) {
        for (int i = 0; i < EXP_IMG.length; i++) {
            if (EXP_IMG[i][0].equals(expId)) {
                String[] r = new String[EXP_IMG[i].length - 1];
                System.arraycopy(EXP_IMG[i], 1, r, 0, r.length);
                return r;
            }
        }
        return new String[0];
    }

    /** 图片文件名 -> 中文说明。 */
    static String imgLabel(String f) {
        if (f.startsWith("ban")) {
            if (f.endsWith("b.jpg")) return "板书（续）";
            return "板书";
        }
        if (f.startsWith("data")) {
            if (f.endsWith("b.jpg")) return "数据表（续）";
            return "数据表";
        }
        if (f.startsWith("sheet")) return "数据表照片";
        if (f.startsWith("dev")) return "实验装置";
        if (f.endsWith("diagram.jpg")) return "程序框图";
        if (f.endsWith("panel.jpg")) return "前面板";
        return "图片";
    }

    /** 某个实验的资料页：课本 PDF + 板书 / 数据表。 */
    static void open(Context a, String url) {
        try {
            android.content.Intent i = new android.content.Intent(
                    android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url));
            if (!(a instanceof Activity)) i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            a.startActivity(i);
        } catch (Exception e) {
            Ui.toast(a, "没有可用的浏览器");
        }
    }
}
