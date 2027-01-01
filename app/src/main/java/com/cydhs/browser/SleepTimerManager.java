package com.cydhs.browser;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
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
    private static MediaSession mediaSession = null;
    private static boolean assumedPlaying = true;

    private static final Runnable TICK = new Runnable() {
        @Override
        public void run() {
            if (endElapsedMs <= 0L || appCtx == null) return;
            long rem = endElapsedMs - SystemClock.elapsedRealtime();
            if (rem <= 0L) {
                endElapsedMs = 0L;
                assumedPlaying = false;
                pauseActiveMedia();
                try { MediaBgService.stop(appCtx); } catch (Throwable ignored) {}
                cancelNotification(appCtx);
                releaseMediaSession();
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
                "⚡ Speed: 0.75x – 2.5x",
                "⏰ Sleep 15 menit",
                "⏰ Sleep 30 menit",
                "⏰ Sleep 45 menit",
                "⏰ Sleep 60 menit",
                "⏰ Sleep 90 menit",
                "🎧 Aktifkan Remote Notifikasi & TWS MediaSession",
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
                            assumedPlaying = true;
                            updateRemoteNotification(act, true);
                            Toast.makeText(act, "Remote notifikasi & tombol TWS aktif", Toast.LENGTH_SHORT).show();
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
        if (ctx == null) return;
        appCtx = ctx.getApplicationContext();
        assumedPlaying = true;
        MAIN.removeCallbacks(TICK);
        endElapsedMs = SystemClock.elapsedRealtime() + (minutes * 60_000L);
        updateRemoteNotification(appCtx, true);
        MAIN.postDelayed(TICK, 15000L);
        Toast.makeText(appCtx, "Sleep Timer aktif: " + minutes + " menit", Toast.LENGTH_SHORT).show();
    }

    public static void cancelTimer(Context ctx) {
        endElapsedMs = 0L;
        assumedPlaying = false;
        MAIN.removeCallbacks(TICK);
        if (ctx != null) cancelNotification(ctx.getApplicationContext());
        releaseMediaSession();
        if (ctx != null) Toast.makeText(ctx, "Sleep Timer & remote dimatikan", Toast.LENGTH_SHORT).show();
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
        assumedPlaying = !assumedPlaying;
        evalJs("var ms=document.querySelectorAll('video,audio');if(ms.length){var m=ms[0];if(m.paused)m.play().catch(function(){});else m.pause();}");
        updatePlaybackState();
    }

    private static void pauseActiveMedia() {
        assumedPlaying = false;
        evalJs("document.querySelectorAll('video,audio').forEach(function(m){try{m.pause();}catch(e){}});");
        updatePlaybackState();
    }

    private static void evalJs(String body) {
        WebView wv = wvRef.get();
        if (wv == null) return;
        final String js = "(function(){try{" + body + "}catch(e){}})();";
        MAIN.post(() -> {
            try { wv.evaluateJavascript(js, null); } catch (Throwable ignored) {}
        });
    }

    private static void ensureMediaSession(Context ctx) {
        if (ctx == null || Build.VERSION.SDK_INT < 21) return;
        try {
            if (mediaSession == null) {
                mediaSession = new MediaSession(ctx.getApplicationContext(), "CYdhSMediaSession");
                mediaSession.setCallback(new MediaSession.Callback() {
                    @Override public void onPlay() { assumedPlaying = true; evalJs("var ms=document.querySelectorAll('video,audio');if(ms.length)ms[0].play().catch(function(){});"); updatePlaybackState(); }
                    @Override public void onPause() { pauseActiveMedia(); }
                    @Override public void onRewind() { seekActive(-15); }
                    @Override public void onFastForward() { seekActive(15); }
                    @Override public void onSkipToPrevious() { seekActive(-15); }
                    @Override public void onSkipToNext() { seekActive(15); }
                    @Override public void onStop() { cancelTimer(appCtx); }
                }, MAIN);
                mediaSession.setActive(true);
            }
            WebView wv = wvRef.get();
            String title = (wv != null && wv.getTitle() != null && !wv.getTitle().isEmpty()) ? wv.getTitle() : "CYdhSBrowser Media";
            long rem = getRemainingMinutes();
            String sub = rem > 0 ? String.format(Locale.US, "Sleep dalam ~%d mnt", rem) : "CYdhS Media Remote";
            mediaSession.setMetadata(new MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                    .putString(MediaMetadata.METADATA_KEY_ARTIST, sub)
                    .build());
            updatePlaybackState();
        } catch (Throwable ignored) {}
    }

    private static void updatePlaybackState() {
        if (mediaSession == null || Build.VERSION.SDK_INT < 21) return;
        try {
            long actions = PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE
                    | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_REWIND
                    | PlaybackState.ACTION_FAST_FORWARD | PlaybackState.ACTION_SKIP_TO_NEXT
                    | PlaybackState.ACTION_SKIP_TO_PREVIOUS | PlaybackState.ACTION_STOP;
            mediaSession.setPlaybackState(new PlaybackState.Builder()
                    .setActions(actions)
                    .setState(assumedPlaying ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED,
                            PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1.0f)
                    .build());
        } catch (Throwable ignored) {}
    }

    private static void releaseMediaSession() {
        if (mediaSession != null) {
            try { mediaSession.setActive(false); } catch (Throwable ignored) {}
            try { mediaSession.release(); } catch (Throwable ignored) {}
            mediaSession = null;
        }
    }

    private static void updateRemoteNotification(Context ctx, boolean active) {
        if (!active || ctx == null) return;
        final Context c = ctx.getApplicationContext();
        MAIN.post(() -> {
            try {
                ensureMediaSession(c);
                NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
                if (nm == null) return;
                if (Build.VERSION.SDK_INT >= 26) {
                    NotificationChannel ch = new NotificationChannel(CH_ID, "Media Remote & Sleep Timer", NotificationManager.IMPORTANCE_LOW);
                    nm.createNotificationChannel(ch);
                }
                long rem = getRemainingMinutes();
                String sub = rem > 0 ? String.format(Locale.US, "Sleep dalam ~%d menit", rem) : "Kontrol TWS & lockscreen aktif";
                Notification.Builder b = Build.VERSION.SDK_INT >= 26
                        ? new Notification.Builder(c, CH_ID)
                        : new Notification.Builder(c);
                b.setSmallIcon(android.R.drawable.ic_media_play)
                        .setContentTitle("CYdhS Media Remote")
                        .setContentText(sub)
                        .setOngoing(rem > 0)
                        .addAction(new Notification.Action.Builder(android.R.drawable.ic_media_rew, "-15s", actionPi(c, ACTION_SEEK_BACK, 1)).build())
                        .addAction(new Notification.Action.Builder(android.R.drawable.ic_media_play, "⏯", actionPi(c, ACTION_TOGGLE_PLAY, 2)).build())
                        .addAction(new Notification.Action.Builder(android.R.drawable.ic_media_ff, "+15s", actionPi(c, ACTION_SEEK_FWD, 3)).build())
                        .addAction(new Notification.Action.Builder(android.R.drawable.ic_menu_close_clear_cancel, "Stop", actionPi(c, ACTION_STOP_SLEEP, 4)).build());
                if (Build.VERSION.SDK_INT >= 21 && mediaSession != null) {
                    b.setStyle(new Notification.MediaStyle()
                            .setMediaSession(mediaSession.getSessionToken())
                            .setShowActionsInCompactView(0, 1, 2));
                }
                nm.notify(NOTIF_ID, b.build());
            } catch (Throwable ignored) {}
        });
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
