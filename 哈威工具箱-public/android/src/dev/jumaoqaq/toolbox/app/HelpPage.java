package dev.jumaoqaq.toolbox.app;

import android.app.Activity;
import android.graphics.Typeface;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * 使用说明与常见问题：静态内容页，挂在「我的」菜单。
 *
 * <p>内容原则：只写真实验证过的行为（登录方式、过滤规则、导出位置、
 * zip 分享），不写还没上线的功能。有问题先来这里，答不了再走「意见反馈」。
 */
public class HelpPage {

    public static View build(final Activity a, final MainActivity host) {
        LinearLayout inner = Ui.column(a);
        inner.addView(Ui.title(a, "使用说明与常见问题"));

        // ================= 使用说明 =================

        LinearLayout guide = Ui.card(a);
        guide.addView(Ui.cardHead(a, "使用说明", ""));

        guide.addView(sec(a, "大物实验计算"));
        guide.addView(para(a, "首页 → 物理实验，选实验后按提示填入测量数据，点计算出结果和图表。"
                + "做过的数据会留在本地，下次打开自动回填。"));

        guide.addView(sec(a, "老师 / 课程评价"));
        guide.addView(para(a, "首页 → 老师评价，搜索老师或课程查看评价，登录后可以写评价、"
                + "收藏课程。账号和网页版通用，一处注册两边都能用。"));

        guide.addView(sec(a, "长江雨课堂：登录"));
        guide.addView(para(a, "首页 → 长江雨课堂，用手机号 + 短信验证码登录。注意：只支持"
                + "长江雨课堂（changjiang.yuketang.cn）账号，标准雨课堂的账号登录不了。"
                + "获取验证码要过一次滑块验证，验证码是一次性的。"));

        guide.addView(sec(a, "长江雨课堂：作业与考试"));
        guide.addView(para(a, "课程页切到「作业」看待办：作业逐题作答后提交，主观题可以拍照上传；"
                + "试卷和考试进入后直接作答，先保存后交卷。已经交卷或已截止的考试会自动从"
                + "列表里隐藏——列表里少了不必奇怪，去雨课堂网页端能看到全部。"));

        guide.addView(sec(a, "长江雨课堂：课件导出"));
        guide.addView(para(a, "课程详情 → 批量导出，进入选择模式勾选要导的课次（可全选），"
                + "点导出。导完弹出分享面板，选「打包成 zip 发送」可以一次把整批发给微信 / QQ；"
                + "PDF 原件同时存一份在手机「下载 / 哈威工具箱课件 / 课程名」目录，"
                + "文件管理器直接可见。"));

        inner.addView(guide);

        // ================= 常见问题 =================

        LinearLayout faq = Ui.card(a);
        faq.addView(Ui.cardHead(a, "常见问题", ""));

        faq.addView(q(a, "题目图片加载不出来 / 空白？"));
        faq.addView(para(a, "先检查网络；加载失败的图片区域会变成灰底，点一下就能重试。"
                + "重试几次还不行，请到「意见反馈」里说明是哪门课哪一题。"));

        faq.addView(q(a, "考试列表里怎么少了几场？"));
        faq.addView(para(a, "已交卷、已截止的考试会自动隐藏，不占位置。"
                + "想确认全部考试，去 changjiang.yuketang.cn 网页端看。"));

        faq.addView(q(a, "导出的 PDF 存在哪里？"));
        faq.addView(para(a, "手机「下载 / 哈威工具箱课件 / 课程名」目录，文件管理器和"
                + "微信 QQ 发文件都能直接找到。导出完成时的提示里也会写位置。"));

        faq.addView(q(a, "微信 / QQ 发多个文件很麻烦？"));
        faq.addView(para(a, "批量导出完成后选「打包成 zip 发送」：整批 PDF 打进一个压缩包，"
                + "选一次聊天、点一次发送就全部发完，对方解压即可查看。"));

        faq.addView(q(a, "雨课堂登录不上 / 登录又掉了？"));
        faq.addView(para(a, "确认用的是长江雨课堂账号而不是标准雨课堂账号；"
                + "验证码过期就重新获取（每次发码和登录都要重新过滑块验证）。"
                + "登录状态过期需要重新登录是正常现象，一般能维持几天。"));

        faq.addView(q(a, "作答的答案能改吗？"));
        faq.addView(para(a, "点「提交本题」之前随便改；整份作业 / 试卷提交后 App 里改不了，"
                + "能不能重做以雨课堂网页端的规则为准。"));

        faq.addView(q(a, "怎么更新 App？"));
        faq.addView(para(a, "打开 App 时有新版本会自动弹更新提示，按提示下载安装即可；"
                + "也可以到「关于与致谢 → 检查更新」手动查。"));

        faq.addView(q(a, "遇到别的问题？"));
        faq.addView(para(a, "到「我的 → 意见反馈」描述一下（最好带上是哪个功能、哪门课），"
                + "会有人跟进。"));

        inner.addView(faq);

        return Ui.scroll(a, inner);
    }

    /** 小节标题（模块名）。 */
    private static TextView sec(Activity a, String t) {
        TextView v = Ui.tv(a, t, 13.5f, Ui.BRAND, true);
        v.setPadding(0, Ui.dp(a, 12), 0, Ui.dp(a, 2));
        return v;
    }

    /** 问题（FAQ 加粗行，带 Q 视觉）。 */
    private static TextView q(Activity a, String t) {
        TextView v = Ui.tv(a, "Q：" + t, 13.5f, Ui.TEXT_MAIN, true);
        v.setPadding(0, Ui.dp(a, 12), 0, Ui.dp(a, 2));
        return v;
    }

    /** 正文段落。 */
    private static TextView para(Activity a, String t) {
        TextView v = Ui.tv(a, t, 12.5f, Ui.TEXT_SUB, false);
        v.setLineSpacing(Ui.dp(a, 3), 1f);
        return v;
    }
}
