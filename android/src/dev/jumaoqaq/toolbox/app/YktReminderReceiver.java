package dev.jumaoqaq.toolbox.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

/**
 * 截止提醒的闹钟接收器：manifest 注册，App 进程死了也能收到。
 *
 * <p>只干一件事：把闹钟里带的（标题/课程/截止时间/提前量）发成一条通知，
 * 点通知回到 App 首页。不做任何网络请求——receiver 生命周期短，别放重活。</p>
 */
public class YktReminderReceiver extends BroadcastReceiver {

    private static final String CHANNEL = "ykt_reminder";

    @Override
    public void onReceive(Context c, Intent it) {
        String title = it.getStringExtra("title");
        if (title == null || title.length() == 0) return;
        String course = it.getStringExtra("course");
        long endMs = it.getLongExtra("endMs", 0);
        String lead = it.getStringExtra("lead");

        NotificationManager nm = (NotificationManager)
                c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;

        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(CHANNEL,
                    "截止提醒", NotificationManager.IMPORTANCE_DEFAULT);
            ch.setDescription("考试、试卷截止前的提醒");
            nm.createNotificationChannel(ch);
        }

        String when = endMs > 0 ? YktTodo.when(endMs) : "不限时";
        String text = (course != null && course.length() > 0 ? course + " · " : "")
                + leadText(lead) + "后截止（" + when + "）";

        Intent open = new Intent(c, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pi = PendingIntent.getActivity(c, 700001, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(c, CHANNEL)
                : new Notification.Builder(c);
        b.setSmallIcon(R.drawable.ic_alarm)
                .setContentTitle("截止提醒：" + title)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setAutoCancel(true)
                .setContentIntent(pi);

        nm.notify(("ykt_" + title + "_" + lead).hashCode(), b.build());
    }

    private static String leadText(String lead) {
        // lead 现在是分钟数字符串（如 "1440"），文案统一走 YktReminder 的格式化
        return YktReminder.leadText(lead);
    }
}
