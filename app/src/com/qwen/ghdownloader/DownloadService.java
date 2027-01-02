package com.qwen.ghdownloader;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;

/** 前台服务：下载期间保活并在通知栏显示进度 */
public class DownloadService extends Service {

    public static final String CHANNEL_ID = "shanzai_dl";
    public static final int NOTIFY_ID = 1;

    private android.os.PowerManager.WakeLock wakeLock;   // Issue #16：下载期间持锁防系统冻结

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        createChannel();
        // BUG-093：Android 12+ 后台启动前台服务可能抛 ForegroundServiceStartNotAllowedException，
        // 未捕获会让整个服务启动崩溃，进而丢失 WakeLock 与进度通知
        try { startForeground(NOTIFY_ID, build(this, "准备下载…", 0, 0, true)); }
        catch (Exception ignored) {}
        try {
            if (wakeLock == null) {
                android.os.PowerManager pm = (android.os.PowerManager) getSystemService(Context.POWER_SERVICE);
                wakeLock = pm.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "shanzai:download");
                wakeLock.setReferenceCounted(false);
            }
            wakeLock.acquire(4 * 60 * 60 * 1000L);   // P3-8：带超时，进程被强杀时锁不永久残留
        } catch (Exception ignored) {}
        return START_NOT_STICKY;
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID, "下载进度", NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }
    }

    public static void update(Context c, String text, int progress, int max, boolean ongoing) {
        try {
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            // BUG-078：getSystemService 可能返回 null，直接 nm.notify 会 NPE（原本靠外层 catch 静默）
            if (nm != null) nm.notify(NOTIFY_ID, build(c, text, progress, max, ongoing));
        } catch (Exception ignored) {}
    }

    @SuppressWarnings("deprecation")
    private static Notification build(Context c, String text, int progress, int max, boolean ongoing) {
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            b = new Notification.Builder(c, CHANNEL_ID);
        } else {
            b = new Notification.Builder(c);
            b.setPriority(Notification.PRIORITY_LOW);
        }
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        PendingIntent pi = PendingIntent.getActivity(c, 0,
                new Intent(c, MainActivity.class), flags);
        b.setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle("闪载")
                .setContentText(text)
                .setOngoing(ongoing)
                .setOnlyAlertOnce(true)
                .setContentIntent(pi);
        if (max > 0) b.setProgress(max, progress, false);
        return b.build();
    }

    public static void stop(Context c) {
        try {
            c.stopService(new Intent(c, DownloadService.class));
        } catch (Exception ignored) {}
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        try { if (wakeLock != null && wakeLock.isHeld()) wakeLock.release(); } catch (Exception ignored) {}
        wakeLock = null;
        // BUG-077：部分 ROM 在 stopForeground 时抛异常会让 onDestroy 中断，WakeLock 已释放但状态未收尾
        try {
            if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE);
            else stopForeground(true);
        } catch (Exception ignored) {}
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
