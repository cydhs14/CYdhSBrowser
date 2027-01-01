package com.cydhs.browser;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.webkit.WebView;
import android.widget.Toast;

import java.lang.ref.WeakReference;
import java.util.Locale;

public class SleepTimerManager {

    public static final String ACTION_SEEK_BACK = "com.cydhs.browser.ACTION_SEEK_BACK";
    public static final String ACTION_SEEK_FWD = "com.cydhs.browser.ACTION_SEEK_FWD";
    public static final String ACTION_TOGGLE_PLAY = "com.cydhs.browser.ACTION_TOGGLE_PLAY";
    public static final String ACTION_STOP_SLEEP = "com.cydhs.browser.ACTION_STOP_SLEEP";

    private static final String CH_ID = "cydhs_sleep_remote";
    private static final int NOTIF_ID = 9501;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static WeakReference<WebView> wvRef = new WeakReference<>(null);
    private static Context appCtx = null;
    private static long endElapsedMs = 0L;

    private static final Runnable TICK = new Runnable() {
        @Override
        public void run() {
            if (endElapsedMs <= 0L || appCtx == null) return;
            long rem = endElapsedMs - SystemClock.elapsedRealtime();
            if (rem <= 0L) {
                endElapsedMs = 0L;
                pauseActiveMedia();
                try { MediaBgService.stop(appCtx); } catch (Throwable ignored) {}
                cancelNotification(appCtx);
                Toast.makeText(appCtx, "Sleep Timer selesai — media dijeda", Toast.LENGTH_LONG).show();
                return;
            }
            updateRemoteNotification(appCtx, true);
            MAIN.postDelayed(this, 15000L);
        }
    };

    public static void setActiveWebView(Context ctx, WebView wv) {
        if (ctx != null) appCtx = ctx.getApplicationContext();
        if (wv != null) wvRef = new WeakReference<>(wv);
    }

    public static Context getAppContext() {
        return appCtx;
    }

    public static WebView getActiveWebView() {
        return wvRef.get();
    }

    public static void showDialog(Activity act, WebView wv) {
        setActiveWebView(act, wv);
        long remMin = getRemainingMinutes();
        String title = remMin > 0 ? ("🌙 Sleep Timer (Sisa ~" + remMin + " mnt)") : "🌙 Sleep Timer & Remote Media";
        String[] items = {
                "⏪ Mundur -15 detik",
                "⏯ Play / Pause Media",
                "⏩ Maju +15 detik",
                "⚡ Speed: 1.0x / 1.5x / 2.0x",
                "⏰ Sleep 15 menit",
                "⏰ Sleep 30 menit",
                "⏰ Sleep 45 menit",
                "⏰ Sleep 60 menit",
                "⏰ Sleep 90 menit",
                "🎛 Tampilkan Notifikasi Remote (-15s / +15s)",
                "❌ Batalkan Sleep Timer & Tutup Remote"
        };
        new AlertDialog.Builder(act)
                .setTitle(title)
                .setItems(items, (d, i) -> {
                    switch (i) {
                        case 0: seekActive(-15); break;
                        case 1: togglePlayActive(); break;
                        case 2: seekActive(15); break;
                        case 3: cycleSpeedDialog(act); break;
                        case 4: startTimer(act, 15); break;
                        case 5: startTimer(act, 30); break;
                        case 6: startTimer(act, 45); break;
                        case 7: startTimer(act, 60); break;
                        case 8: startTimer(act, 90); break;
                        case 9:
                            updateRemoteNotification(act, true);
                            Toast.makeText(act, "Remote notifikasi aktif (-15s / ⏯ / +15s)", Toast.LENGTH_SHORT).show();
                            break;
                        case 10:
                            cancelTimer(act);
                            break;
                    }
                })
                .setNegativeButton("Tutup", null)
                .show();
    }

    private static void cycleSpeedDialog(Activity act) {
        final String[] lbl = {"0.75x", "1.0x", "1.25x", "1.5x", "2.0x", "2.5x"};
        final double[] val = {0.75, 1.0, 1.25, 1.5, 2.0, 2.5};
        new AlertDialog.Builder(act)
                .setTitle("Kecepatan Media")
                .setItems(lbl, (d, i) -> {
                    final double r = val[i];
                    evalJs("document.querySelectorAll('video,audio').forEach(function(m){m.playbackRate=" + r + ";});");
                    Toast.makeText(act, "Speed: " + lbl[i], Toast.LENGTH_SHORT).show();
                })
                .show();
    }

    public static void startTimer(Context ctx, int minutes) {
        appCtx = ctx.getApplicationContext();
        MAIN.removeCallbacks(TICK);
        endElapsedMs = SystemClock.elapsedRealtime() + (minutes * 60_000L);
        updateRemoteNotification(appCtx, true);
        MAIN.postDelayed(TICK, 15000L);
        Toast.makeText(appCtx, "Sleep Timer aktif: " + minutes + " menit", Toast.LENGTH_SHORT).show();
    }

    public static void cancelTimer(Context ctx) {
        endElapsedMs = 0L;
        MAIN.removeCallbacks(TICK);
        cancelNotification(ctx.getApplicationContext());
        Toast.makeText(ctx, "Sleep Timer & remote dimatikan", Toast.LENGTH_SHORT).show();
    }

    public static long getRemainingMinutes() {
        if (endElapsedMs <= 0L) return 0L;
        long ms = endElapsedMs - SystemClock.elapsedRealtime();
        return ms <= 0L ? 0L : (ms + 59999L) / 60000L;
    }

    public static void handleRemoteAction(Context ctx, String action) {
        if (ctx != null) appCtx = ctx.getApplicationContext();
        if (ACTION_SEEK_BACK.equals(action)) seekActive(-15);
        else if (ACTION_SEEK_FWD.equals(action)) seekActive(15);
        else if (ACTION_TOGGLE_PLAY.equals(action)) togglePlayActive();
        else if (ACTION_STOP_SLEEP.equals(action)) cancelTimer(ctx);
    }

    public static void seekActive(int sec) {
        evalJs("var ms=document.querySelectorAll('video,audio');ms.forEach(function(m){if(!isNaN(m.currentTime))m.currentTime=Math.max(0,m.currentTime+(" + sec + "));});");
    }

    public static void togglePlayActive() {
        evalJs("var ms=document.querySelectorAll('video,audio');if(ms.length){var m=ms[0];if(m.paused)m.play().catch(function(){});else m.pause();}");
    }

    private static void pauseActiveMedia() {
        evalJs("document.querySelectorAll('video,audio').forEach(function(m){try{m.pause();}catch(e){}});");
    }

    private static void evalJs(String body) {
        WebView wv = wvRef.get();
        if (wv == null) return;
        final String js = "(function(){try{" + body + "}catch(e){}})();";
        MAIN.post(() -> {
            try { wv.evaluateJavascript(js, null); } catch (Throwable ignored) {}
        });
    }

    private static void updateRemoteNotification(Context ctx, boolean active) {
        if (!active) return;
        try {
            NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationChannel ch = new NotificationChannel(CH_ID, "Media Remote & Sleep Timer", NotificationManager.IMPORTANCE_LOW);
                nm.createNotificationChannel(ch);
            }
            long rem = getRemainingMinutes();
            String sub = rem > 0 ? String.format(Locale.US, "Sleep dalam ~%d menit", rem) : "Kontrol cepat media aktif";
            Notification.Builder b = Build.VERSION.SDK_INT >= 26
                    ? new Notification.Builder(ctx, CH_ID)
                    : new Notification.Builder(ctx);
            b.setSmallIcon(android.R.drawable.ic_media_play)
                    .setContentTitle("CYdhS Media Remote")
                    .setContentText(sub)
                    .setOngoing(rem > 0)
                    .addAction(new Notification.Action.Builder(android.R.drawable.ic_media_rew, "-15s", actionPi(ctx, ACTION_SEEK_BACK, 1)).build())
                    .addAction(new Notification.Action.Builder(android.R.drawable.ic_media_play, "⏯", actionPi(ctx, ACTION_TOGGLE_PLAY, 2)).build())
                    .addAction(new Notification.Action.Builder(android.R.drawable.ic_media_ff, "+15s", actionPi(ctx, ACTION_SEEK_FWD, 3)).build())
                    .addAction(new Notification.Action.Builder(android.R.drawable.ic_menu_close_clear_cancel, "Stop", actionPi(ctx, ACTION_STOP_SLEEP, 4)).build());
            nm.notify(NOTIF_ID, b.build());
        } catch (Throwable ignored) {}
    }

    private static PendingIntent actionPi(Context ctx, String action, int code) {
        Intent i = new Intent(ctx, MediaRemoteReceiver.class);
        i.setAction(action);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
        return PendingIntent.getBroadcast(ctx, code, i, flags);
    }

    private static void cancelNotification(Context ctx) {
        try {
            NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(NOTIF_ID);
        } catch (Throwable ignored) {}
    }
}
