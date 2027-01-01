package com.qwen.ghdownloader;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.IBinder;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.TextView;

/** 悬浮球入口：在其他应用上方显示可拖动小圆球，点击回到闪载 */
public class FloatBallService extends Service {

    private static FloatBallService instance;
    private WindowManager wm;
    private TextView ball;
    private WindowManager.LayoutParams lp;
    private boolean attached = false;

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        try {
            addBall();
        } catch (Exception ignored) {}
    }

    private int dp(int v) {
        return (int) (getResources().getDisplayMetrics().density * v + 0.5f);
    }

    private void addBall() {
        ball = new TextView(this);
        ball.setText("闪");
        ball.setTextColor(Color.WHITE);
        ball.setTextSize(16);
        ball.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(Color.parseColor("#1E88E5"));
        bg.setStroke(dp(2), Color.parseColor("#BBDEFB"));
        ball.setBackground(bg);
        ball.setElevation(dp(6));

        lp = new WindowManager.LayoutParams(
                dp(52), dp(52),
                Build.VERSION.SDK_INT >= 26
                        ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                        : WindowManager.LayoutParams.TYPE_PHONE,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.START | Gravity.TOP;
        lp.x = dp(8);
        lp.y = dp(320);

        ball.setOnTouchListener(new View.OnTouchListener() {
            int downX, downY;
            float startX, startY;
            boolean moved;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = (int) e.getRawX();
                        downY = (int) e.getRawY();
                        startX = lp.x;
                        startY = lp.y;
                        moved = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        int dx = (int) e.getRawX() - downX;
                        int dy = (int) e.getRawY() - downY;
                        if (Math.abs(dx) > dp(5) || Math.abs(dy) > dp(5)) moved = true;
                        if (moved) {
                            int size = dp(52);
                            int maxX = Math.max(0, getResources().getDisplayMetrics().widthPixels - size);
                            int maxY = Math.max(0, getResources().getDisplayMetrics().heightPixels - size);
                            lp.x = Math.max(0, Math.min(maxX, (int) startX + dx));
                            lp.y = Math.max(0, Math.min(maxY, (int) startY + dy));
                            try { wm.updateViewLayout(v, lp); } catch (Exception ignored) {}
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (!moved) openApp();
                        return true;
                }
                return false;
            }
        });
        wm.addView(ball, lp);
        attached = true;
    }

    private void openApp() {
        Intent i = new Intent(this, MainActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        startActivity(i);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    /** 应用自己在最前面时把球收起来，离开应用后重新出现 */
    public static void setAppForeground(boolean fg) {
        FloatBallService s = instance;
        if (s != null) s.applyVisibility(fg);
    }

    public static boolean isRunning() { return instance != null; }

    private void applyVisibility(boolean fg) {
        if (ball == null || wm == null) return;
        try {
            if (fg && attached) {
                wm.removeView(ball);
                attached = false;
            } else if (!fg && !attached) {
                wm.addView(ball, lp);
                attached = true;
            }
        } catch (Exception ignored) {}
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        try {
            if (ball != null && wm != null && attached) wm.removeView(ball);
        } catch (Exception ignored) {}
        ball = null;
        attached = false;
        instance = null;
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
