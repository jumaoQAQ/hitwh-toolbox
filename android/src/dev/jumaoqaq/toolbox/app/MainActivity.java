package dev.jumaoqaq.toolbox.app;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayDeque;

/**
 * 主界面：内容区 + 底部两项（首页 / 我的）。
 *
 * <p>对齐设计稿：首页没有顶栏，直接从品牌行开始；压栈页才显示白色 TopAppBar。</p>
 */
public class MainActivity extends Activity {

    public static final int TAB_HOME = 0;
    public static final int TAB_MINE = 1;

    private FrameLayout content;
    private LinearLayout topBarBox;
    private com.google.android.material.appbar.MaterialToolbar bar;
    private TextView backView;
    private android.graphics.drawable.Drawable backDrawable;
    private View bottomBox;
    /** 防止 switchTab -> nav.setSelectedItemId -> 回调 -> switchTab 无限递归 */
    private boolean switchingTab;
    private Ui.BottomPill nav;
    private final ArrayDeque<Page> stack = new ArrayDeque<>();
    private Page current;
    private int tab = TAB_HOME;
    private long lastBackAt = 0L;

    public static class Page {
        public final View view;
        public final String title;
        public final boolean back;
        /** 是否显示顶部导航条。首页为 false。 */
        public final boolean chrome;

        public Page(View v, String t, boolean b) {
            this(v, t, b, true);
        }

        public Page(View v, String t, boolean b, boolean chrome) {
            view = v;
            title = t;
            back = b;
            this.chrome = chrome;
        }

        /** 顶部栏右侧按钮：非 null 时显示文字按钮（雨课堂作业页「设置截止提醒」）。 */
        public Runnable right;
        /** 顶部栏右侧按钮文字。每页自带，默认兼容作业页。 */
        public String rightLabel = "设置截止提醒";
        /** 顶部栏右侧图标按钮：非 0 时显示图标（实验页「分享」）。优先于文字。 */
        public int rightIcon = 0;
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);

        // 崩溃自收集：越早装越好；启动时若有未上报的崩溃记录，弹窗问一次
        CrashHook.install(this);
        CrashHook.checkReport(this);

        // 悬浮底栏结构：内容占满全屏，胶囊叠在底部——内容从胶囊底下穿过，胶囊外正常显示
        android.widget.FrameLayout root = new android.widget.FrameLayout(this);
        root.setBackgroundColor(Ui.PAGE_BG);

        LinearLayout main = Ui.column(this);
        topBarBox = buildTopBar();
        main.addView(topBarBox, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        content = new FrameLayout(this);
        content.setBackgroundColor(Ui.PAGE_BG);
        main.addView(content, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        root.addView(main, new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        bottomBox = Ui.bottomBar(this, tab, new Ui.ChipCb() {
                    @Override
                    public void pick(int i) {
                        switchTab(i);
                    }
                });
        root.addView(bottomBox, new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                android.view.Gravity.BOTTOM));
        nav = (Ui.BottomPill) ((ViewGroup) bottomBox).getChildAt(0);

        setContentView(root);
        switchTab(TAB_HOME);
    }

    @Override
    protected void onResume() {
        super.onResume();
        Version.autoCheck(this);
        DataSync.onResume(this);
        Stats.ping(this);
        askNotificationPermission();
        refreshMineBadge();
    }

    /**
     * 底部栏「我的」右上角红点 = 未读消息 + 管理员的待处理反馈/举报。
     * 两路异步求和；看完消息页回来（pop）和切 tab 时都会重算，看完即清。
     */
    public void refreshMineBadge() {
        final Ui.BottomPill pill = nav;
        if (pill == null) return;
        if (!Account.loggedIn(this)) {
            pill.setBadge(1, 0);
            return;
        }
        final int[] msgN = new int[1];
        final int[] admN = new int[1];
        final Runnable[] apply = new Runnable[1];
        apply[0] = new Runnable() {
            @Override
            public void run() {
                if (!pill.isAttachedToWindow()) return;
                pill.setBadge(1, msgN[0] + admN[0]);
            }
        };
        MsgPage.unreadCount(this, new MsgPage.UnreadCb() {
            @Override
            public void ok(int n) {
                msgN[0] = n;
                runOnUiThread(apply[0]);
            }
        });
        if (Account.isAdmin(this)) {
            Net.call("GET", "/api/badge", null, Account.token(this), new Net.Cb() {
                @Override
                public void ok(Object j) {
                    java.util.Map<String, Object> m = Net.Json.obj(j);
                    admN[0] = (int) Net.Json.num(m, "feedback", 0)
                            + (int) Net.Json.num(m, "reports", 0);
                    runOnUiThread(apply[0]);
                }

                @Override
                public void fail(String msg) {
                    // 拉不到就只报消息未读那一路
                }
            });
        }
    }

    /** 截止提醒要发通知：13+ 是运行时权限，问一次，拒绝就算了（用户后面还能开）。 */
    private boolean askedNotif;
    private void askNotificationPermission() {
        if (askedNotif || android.os.Build.VERSION.SDK_INT < 33) return;
        if (checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            askedNotif = true;
            return;
        }
        askedNotif = true;
        requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 9201);
    }

    @Override
    protected void onPause() {
        super.onPause();
        DataSync.onPause(this);
    }

    // ---------------- 顶栏 ----------------

    private LinearLayout buildTopBar() {
        // MaterialToolbar：56dp、17sp SemiBold、返回箭头矢量图标
        // 注意：必须赋给字段 bar——之前写成局部变量导致字段永远为 null，启动必 NPE
        bar = new com.google.android.material.appbar.MaterialToolbar(this);
        bar.setBackground(androidx.appcompat.content.res.AppCompatResources
                .getDrawable(this, R.drawable.stroke_card_top));
        bar.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 56)));
        bar.setTitleTextAppearance(this, R.style.ToolbarTitle);
        bar.setTitleTextColor(Ui.TEXT_MAIN);
        bar.setContentInsetsAbsolute(Ui.dp(this, 8), Ui.dp(this, 12));

                // 返回：用工具栏的导航位，才会排在最左边（addView 会跑到标题后面）
        backDrawable = androidx.appcompat.content.res.AppCompatResources
                .getDrawable(this, R.drawable.ic_back);
        if (backDrawable != null) {
            backDrawable = backDrawable.mutate();
            androidx.core.graphics.drawable.DrawableCompat.setTint(backDrawable, Ui.BRAND);
        }
        bar.setNavigationOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pop();
            }
        });

        LinearLayout box = Ui.column(this);
        box.setBackgroundColor(Color.WHITE);
        box.setElevation(Ui.dp(this, 4));
        box.addView(bar);
        return box;
    }

    // ---------------- tab ----------------

    public void switchTab(int index) {
        if (switchingTab) return;
        switchingTab = true;
        try {
            stack.clear();
            current = null;
            DataSync.unwatch();
            tab = index;
            if (nav != null) nav.setSelected(index);
            apply(index == TAB_HOME ? homePage() : minePage());
            refreshMineBadge();   // 从消息页回来红点要清，切 tab 顺手重算
        } finally {
            switchingTab = false;
        }
    }

    /** 自定义头像：选图 → 存到 App 私有目录 → 刷新「我的」。 */
    public static final int REQ_AVATAR = 9101;

    /** 雨课堂主观题传图：通用选图分发（页面注册回调，onActivityResult 派发）。 */
    public static final int REQ_YKT_IMG = 9102;

    public interface PickCb {
        void pick(android.net.Uri uri);
    }

    private static PickCb yktPickCb;

    public void pickImage(PickCb cb) {
        yktPickCb = cb;
        android.content.Intent i = new android.content.Intent(
                android.content.Intent.ACTION_GET_CONTENT);
        i.setType("image/*");
        i.addCategory(android.content.Intent.CATEGORY_OPENABLE);
        try {
            startActivityForResult(android.content.Intent.createChooser(i, "选一张图片"), REQ_YKT_IMG);
        } catch (Exception e) {
            yktPickCb = null;
            Ui.toast(this, "打不开图片选择器");
        }
    }

    public void pickAvatar() {
        android.content.Intent i = new android.content.Intent(
                android.content.Intent.ACTION_GET_CONTENT);
        i.setType("image/*");
        i.addCategory(android.content.Intent.CATEGORY_OPENABLE);
        try {
            startActivityForResult(android.content.Intent.createChooser(i, "选一张图片"), REQ_AVATAR);
        } catch (Exception e) {
            Ui.toast(this, "打不开图片选择器");
        }
    }

    @Override
    protected void onActivityResult(int req, int res, android.content.Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_YKT_IMG) {
            PickCb cb = yktPickCb;
            yktPickCb = null;
            if (cb != null && res == RESULT_OK && data != null && data.getData() != null) {
                cb.pick(data.getData());
            }
            return;
        }
        if (req != REQ_AVATAR || res != RESULT_OK || data == null || data.getData() == null) return;
        try {
            java.io.InputStream in = getContentResolver().openInputStream(data.getData());
            java.io.File f = Account.avatarFile(this);
            // 原图可能是几千万像素的照片，头像框只有几十 dp——按比例压到最长边 512 再存
            android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            android.graphics.BitmapFactory.decodeStream(in, null, o);
            in.close();
            int sample = 1;
            while (Math.max(o.outWidth, o.outHeight) / sample > 512) sample *= 2;
            in = getContentResolver().openInputStream(data.getData());
            android.graphics.BitmapFactory.Options o2 = new android.graphics.BitmapFactory.Options();
            o2.inSampleSize = sample;
            android.graphics.Bitmap bm = android.graphics.BitmapFactory.decodeStream(in, null, o2);
            in.close();
            if (bm == null) throw new IllegalStateException("decode");
            java.io.FileOutputStream fo = new java.io.FileOutputStream(f);
            bm.compress(android.graphics.Bitmap.CompressFormat.PNG, 90, fo);
            fo.close();
            refreshTab();
            // 从「编辑资料」页去选的图：回到那一页，别把用户甩回「我的」
            if (Account.reopenProfile) {
                Account.reopenProfile = false;
                push(new Page(Account.profile(this, this), "编辑资料", true));
            }
            Ui.toast(this, "头像已更新");
        } catch (Throwable t) {
            Ui.toast(this, "设置失败：" + t.getClass().getSimpleName());
        }
    }
    /** 登录 / 退出后重建当前 tab。 */
    public void refreshTab() {
        stack.clear();
        current = null;
        apply(tab == TAB_HOME ? homePage() : minePage());
    }

    // ---------------- 页面栈 ----------------

    public void push(Page p) {
        if (current != null) stack.push(current);
        apply(p);
    }

    /** 替换当前页（不进栈），用于老师/课程分段切换。 */
    public void replace(Page p) {
        apply(p);
    }

    public boolean pop() {
        if (stack.isEmpty()) return false;
        DataSync.unwatch();
        apply(stack.pop());
        refreshMineBadge();   // 子页（消息等）退出回主 tab，红点重算
        return true;
    }

    private void apply(Page p) {
        content.removeAllViews();
        ViewGroup parent = (ViewGroup) p.view.getParent();
        if (parent != null) parent.removeView(p.view);
        content.addView(p.view, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 悬浮底栏盖在内容上：滚动页底部留出胶囊高度，最后一条能完整滚出来
        if (p.view instanceof android.widget.ScrollView) {
            android.widget.ScrollView sv = (android.widget.ScrollView) p.view;
            sv.setClipToPadding(false);
            sv.setPadding(sv.getPaddingLeft(), sv.getPaddingTop(),
                    sv.getPaddingRight(), Ui.dp(this, 92));
        }

        topBarBox.setVisibility(p.chrome ? View.VISIBLE : View.GONE);
        // 详情等压栈页不显示底栏（MyActivity 才显示），避免与内容抢空间
        if (bottomBox != null) bottomBox.setVisibility(p.back ? View.GONE : View.VISIBLE);
        bar.setTitle(p.title == null ? "" : p.title);
        bar.setNavigationIcon(p.back ? backDrawable : null);
        setupTopRight(p);
        current = p;
    }

    /**
     * 页面内部切换（如雨课堂课程/作业 tab）时挂/摘顶部栏右侧按钮。
     * 不走 apply()——那会重建整页视图，tab 切换会闪一下。
     */
    public void setTopRight(Runnable r) {
        if (current != null) {
            current.right = r;
            setupTopRight(current);
        }
    }

    /** 换文字 + 换动作（如课件页「批量导出」↔「退出选择」）。 */
    public void setTopRight(String label, Runnable r) {
        if (current != null) {
            current.rightLabel = label == null ? "" : label;
            current.right = r;
            setupTopRight(current);
        }
    }

    /** 顶部栏右侧按钮：跟着当前页走（雨课堂作业页挂闹钟，实验页挂分享图标）。 */
    private void setupTopRight(Page p) {
        bar.setOnMenuItemClickListener(null);
        bar.getMenu().clear();
        if (p.right == null) return;
        android.view.MenuItem mi = bar.getMenu().add(0, 1, 0, p.rightLabel);
        if (p.rightIcon != 0) {
            mi.setIcon(p.rightIcon);
            android.graphics.drawable.Drawable ic = mi.getIcon();
            if (ic != null) {
                ic = ic.mutate();
                androidx.core.graphics.drawable.DrawableCompat.setTint(ic, Ui.BRAND);
                mi.setIcon(ic);
            }
            mi.setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_ALWAYS);
        } else {
            mi.setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_ALWAYS);
        }
        bar.setOnMenuItemClickListener(new androidx.appcompat.widget.Toolbar.OnMenuItemClickListener() {
            @Override
            public boolean onMenuItemClick(android.view.MenuItem item) {
                if (current != null && current.right != null) current.right.run();
                return true;
            }
        });
    }

    public void home() {
        switchTab(TAB_HOME);
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            // WebView 页（哈小工）：先走网页自己的后退历史
            if (WebPage.back()) return true;
            if (pop()) return true;
            if (tab != TAB_HOME) {
                switchTab(TAB_HOME);
                return true;
            }
            long now = System.currentTimeMillis();
            if (now - lastBackAt < 2000L) {
                finish();
            } else {
                lastBackAt = now;
                Ui.toast(this, "再按一次退出");
            }
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    // ---------------- 首页 ----------------

    private Page homePage() {
        LinearLayout inner = Ui.column(this);

        // 大标题：放大 + 渐变 + 一条副标题，不需要搜索框撑场
        final TextView h = Ui.tv(this, "今天想做点什么？", 31f, Ui.BRAND, true);
        h.setLetterSpacing(-0.02f);
        h.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
        h.setPadding(0, Ui.dp(this, 14), 0, 0);
        h.post(new Runnable() {
            @Override
            public void run() {
                if (h.getWidth() <= 0) return;
                android.graphics.LinearGradient g = new android.graphics.LinearGradient(
                        0, 0, h.getWidth(), h.getHeight() * 0.6f,
                        new int[]{0xFF1A4E86, 0xFF2B6CB0, 0xFF6B46C1}, null,
                        android.graphics.Shader.TileMode.CLAMP);
                h.getPaint().setShader(g);
                h.invalidate();
            }
        });
        inner.addView(h);

        // 全局搜索入口：假输入框样式，点进去是搜索页（实验/老师/课程一处直达）
        LinearLayout searchCard = Ui.row(this);
        searchCard.setBackground(Ui.stroke(Ui.CARD_BG, 20, Ui.BORDER, 1, this));
        searchCard.setPadding(Ui.dp(this, 16), Ui.dp(this, 11), Ui.dp(this, 16), Ui.dp(this, 11));
        searchCard.setClickable(true);
        searchCard.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                push(new Page(SearchPage.build(MainActivity.this, MainActivity.this),
                        "搜索", true));
            }
        });
        View sIc = Ui.iconBox(this, R.drawable.ic_search, 36, Ui.BRAND_SOFT, 18);
        searchCard.addView(sIc);
        TextView sTv = Ui.tv(this, "搜实验 / 老师 / 课程", 13.5f, Ui.TEXT_HINT, false);
        sTv.setPadding(Ui.dp(this, 10), 0, 0, 0);
        searchCard.addView(sTv, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams searchLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        searchLp.topMargin = Ui.dp(this, 14);
        inner.addView(searchCard, searchLp);



        // 主卡
        // 高度必须显式给定：hero 内部有 weight=1 的占位 View，
        // 若用 WRAP_CONTENT 会把整张卡拉满屏（两个次入口会被顶出屏幕）
        LinearLayout.LayoutParams heroLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 116));
        heroLp.topMargin = Ui.dp(this, 20);
        inner.addView(Ui.hero(this, R.drawable.ic_science, "大物实验平台", "15 个实验",
                new String[]{"计算数据", "展示步骤", "自动作图"}, "进入 →",
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        push(new Page(ExpList.build(MainActivity.this, MainActivity.this),
                                "实验", true));
                    }
                }), heroLp);

        // 雨课堂：同款版式换青绿渐变，两张深蓝叠在一起会糊成一片。
        // 双主卡连排在上（方案二），小卡区收在下面
        android.widget.FrameLayout ykt = Ui.hero(this, R.drawable.ic_school, "长江雨课堂",
                Ykt.logged(this) ? "课程 · 课件 · 作业提醒" : "连接你的雨课堂账号",
                new String[]{"导出课件", "作业提醒", "在线答题"}, "进入 →",
                new int[]{0xFF3E9E93, 0xFF2C7A7B, 0xFF1D5B5C},
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        if (Ykt.logged(MainActivity.this)) {
                            push(new Page(YktCourse.list(MainActivity.this, MainActivity.this),
                                    "我的课程", true));
                        } else {
                            push(new Page(YktLogin.build(MainActivity.this, MainActivity.this),
                                    "登录雨课堂", true));
                        }
                    }
                });
        LinearLayout.LayoutParams yktLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 116));
        yktLp.topMargin = Ui.dp(this, 12);
        inner.addView(ykt, yktLp);

        // 双卡
        LinearLayout duo = Ui.row(this);
        LinearLayout.LayoutParams duoLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        duoLp.topMargin = Ui.dp(this, 12);
        duo.setLayoutParams(duoLp);

        // 卡内的「数字 / 单位」TextView 由 miniCard 递出来，loadStats 就地刷新；
        // 之前自建的一组孤立 TextView 没挂进布局，更新无效，卡片永远显示「—」
        final TextView[] tNumU = new TextView[2];
        final TextView[] cNumU = new TextView[2];

        LinearLayout left = Ui.miniCard(this, R.drawable.ic_star, "老师评价", "—", "位老师", 0xFF6B46C1,
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        push(new Page(EvalPage.teachers(MainActivity.this, MainActivity.this),
                                "老师评价", true));
                    }
                }, tNumU, "来评价一下你的老师吧");
        LinearLayout right = Ui.miniCard(this, R.drawable.ic_book, "课程评价", "—", "门课", 0xFF2C7A7B,
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        push(new Page(EvalPage.courses(MainActivity.this, MainActivity.this),
                                "课程评价", true));
                    }
                }, cNumU, "来评价一下你的课程吧");

        LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(0,
                Ui.dp(this, 118), 1f);
        lp1.rightMargin = Ui.dp(this, 6);
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(0,
                Ui.dp(this, 118), 1f);
        lp2.leftMargin = Ui.dp(this, 6);
        duo.addView(left, lp1);
        duo.addView(right, lp2);
        inner.addView(duo);

        // 许愿盒 + 更多工具
        LinearLayout duo2 = Ui.row(this);
        LinearLayout.LayoutParams duo2Lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        duo2Lp.topMargin = Ui.dp(this, 12);
        duo2.setLayoutParams(duo2Lp);

        LinearLayout wish = Ui.miniCard(this, R.drawable.ic_edit, "许愿盒", "", "", Ui.BRAND,
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        if (!Account.loggedIn(MainActivity.this)) {
                            Ui.toast(MainActivity.this, "先到「我的」登录");
                            return;
                        }
                        EvalPage.promptText(MainActivity.this, "许愿盒：想加什么功能？",
                                "写下你的想法，会像反馈一样送到管理员手里",
                                new EvalPage.StrCb() {
                                    @Override
                                    public void on(String s) {
                                        if (s.length() == 0) return;
                                        String js = "{\"body\":\"【许愿】" + Account.esc(s) + "\"}";
                                        Net.call("POST", "/api/feedback", js,
                                                Account.token(MainActivity.this), new Net.Cb() {
                                            @Override
                                            public void ok(Object j) {
                                                Ui.toast(MainActivity.this, "已收到，谢谢你的想法！");
                                            }

                                            @Override
                                            public void fail(String m) {
                                                Ui.toast(MainActivity.this, m);
                                            }
                                        });
                                    }
                                });
                    }
                }, null, "说说你希望加入什么功能，万一实现了呢");
        // 哈小工：App 内跳转 haxiaogong.online（2.3.0，替代原「更多工具」占位卡）
        // 图标用彩色位图原图（rawIcon=true 不染单色）
        LinearLayout more = Ui.miniCard(this, R.drawable.haxiaogong, "哈小工", "", "",
                0xFFC05621, new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        push(new Page(WebPage.build(MainActivity.this,
                                "https://haxiaogong.online", "哈小工"), "哈小工", true));
                    }
                }, null, "校园事务的好帮手", true);

        LinearLayout.LayoutParams lp3 = new LinearLayout.LayoutParams(0,
                Ui.dp(this, 118), 1f);
        lp3.rightMargin = Ui.dp(this, 6);
        LinearLayout.LayoutParams lp4 = new LinearLayout.LayoutParams(0,
                Ui.dp(this, 118), 1f);
        lp4.leftMargin = Ui.dp(this, 6);
        duo2.addView(wish, lp3);
        duo2.addView(more, lp4);
        inner.addView(duo2);

        // 统计数字：失败不影响进入
        loadStats(tNumU[0], tNumU[1], cNumU[0], cNumU[1]);

        // 底部悬浮胶囊会盖住最后一张卡，多留一截滚动余量
        inner.setPadding(inner.getPaddingLeft(), inner.getPaddingTop(),
                inner.getPaddingRight(), Ui.dp(this, 104));
        return new Page(Ui.scrollTight(this, inner), "", false, false);
    }

    /** 两行灰字「搜索…」胶囊。 */
    private View searchPill(String hint) {
        LinearLayout box = Ui.row(this);
        box.setBackground(Ui.stroke(Color.WHITE, 22, Ui.BORDER, 1, this));
        box.setPadding(Ui.dp(this, 16), 0, Ui.dp(this, 16), 0);
        box.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 44)));
        box.setClickable(true);
        box.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                push(new Page(ExpList.build(MainActivity.this, MainActivity.this), "实验", true));
            }
        });
        box.addView(Ui.icon(this, R.drawable.ic_search, 16, Ui.TEXT_HINT));
        TextView t = Ui.tv(this, hint, 13.5f, Ui.TEXT_HINT, false);
        t.setPadding(Ui.dp(this, 8), 0, 0, 0);
        box.addView(t);
        return box;
    }

    private LinearLayout.LayoutParams searchLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 44));
        lp.topMargin = Ui.dp(this, 14);
        return lp;
    }

    /** 拉一次列表，把「数量」填进双卡（用户要求：不带平均分，只写有多少个）。 */
    /** 主页两卡计数：teachers / courses 各拉各的，失败按 3s/8s 退避各重试 2 次（手机到 pages.dev 偶发抖动）。 */
    private void loadStats(final TextView tNum, final TextView tUnit,
                           final TextView cNum, final TextView cUnit) {
        loadTeacherStat(tNum, tUnit, 0);
        loadCourseStat(cNum, cUnit, 0);
    }

    private void loadTeacherStat(final TextView tNum, final TextView tUnit, final int attempt) {
        Net.call("GET", "/api/teachers?sort=avg", null, null, new Net.Cb() {
            @Override
            public void ok(Object body) {
                java.util.List<Object> arr = Net.Json.arr(Net.Json.obj(body), "teachers");
                if (arr == null) return;
                final int total = arr.size();
                tNum.post(new Runnable() {
                    @Override
                    public void run() {
                        tNum.setText(String.valueOf(total));
                        tUnit.setText(" 位老师");
                    }
                });
            }

            @Override
            public void fail(String msg) {
                if (attempt >= 2) return;
                tNum.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        loadTeacherStat(tNum, tUnit, attempt + 1);
                    }
                }, attempt == 0 ? 3000 : 5000);
            }
        });
    }

    private void loadCourseStat(final TextView cNum, final TextView cUnit, final int attempt) {
        Net.call("GET", "/api/courses?sort=avg", null, null, new Net.Cb() {
            @Override
            public void ok(Object body) {
                java.util.List<Object> arr = Net.Json.arr(Net.Json.obj(body), "courses");
                if (arr == null) return;
                final int total = arr.size();
                cNum.post(new Runnable() {
                    @Override
                    public void run() {
                        cNum.setText(String.valueOf(total));
                        cUnit.setText(" 门课");
                    }
                });
            }

            @Override
            public void fail(String msg) {
                if (attempt >= 2) return;
                cNum.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        loadCourseStat(cNum, cUnit, attempt + 1);
                    }
                }, attempt == 0 ? 3000 : 5000);
            }
        });
    }

    private Page minePage() {
        return new Page(Account.mine(this, this), "我的", false, false);
    }
}
