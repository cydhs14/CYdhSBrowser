package com.cydhs.browser;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.text.TextUtils;
import android.webkit.WebView;

import java.lang.ref.WeakReference;

public class MediaKeepAliveService extends Service {

    private static final String CHANNEL_ID = "cydhs_media_playback_ch";
    private static final int NOTIF_ID = 5100;

    public static final String ACTION_START = "com.cydhs.browser.MEDIA_START";
    public static final String ACTION_UPDATE = "com.cydhs.browser.MEDIA_UPDATE";
    public static final String ACTION_TOGGLE = "com.cydhs.browser.MEDIA_TOGGLE";
    public static final String ACTION_REW = "com.cydhs.browser.MEDIA_REW";
    public static final String ACTION_FWD = "com.cydhs.browser.MEDIA_FWD";
    public static final String ACTION_STOP = "com.cydhs.browser.MEDIA_STOP";

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static WeakReference<WebView> webViewRef = new WeakReference<>(null);
    private static volatile String lastTitle = "Audio / Video Latar Belakang";
    private static volatile String lastHost = "";
    private static volatile boolean lastPlaying = false;
    private static volatile long lastMediaSeenMs = 0L;
    private static volatile boolean running = false;

    private MediaSession mediaSession;
    private PowerManager.WakeLock wakeLock;

    public static void bind(WebView wv) {
        if (wv != null) {
            webViewRef = new WeakReference<>(wv);
        }
    }

    public static boolean isRunning() {
        return running;
    }

    public static String getLastTitle() {
        return lastTitle;
    }

    public static void notifyMediaMeta(Context ctx, String title, String host, boolean playing) {
        if (!TextUtils.isEmpty(title)) {
            lastTitle = title.length() > 90 ? title.substring(0, 87) + "..." : title;
        }
        if (!TextUtils.isEmpty(host)) {
            lastHost = host;
        }
        lastPlaying = playing;
        lastMediaSeenMs = System.currentTimeMillis();
        if (running) {
            try {
                Intent i = new Intent(ctx.getApplicationContext(), MediaKeepAliveService.class);
                i.setAction(ACTION_UPDATE);
                ctx.getApplicationContext().startService(i);
            } catch (Throwable ignored) {}
        }
    }

    public static boolean shouldAutoKeepAlive(String host) {
        if (lastPlaying) return true;
        if (System.currentTimeMillis() - lastMediaSeenMs < 5L * 60L * 1000L) return true;
        if (!TextUtils.isEmpty(host)) {
            String h = host.toLowerCase();
            return h.contains("youtube.com") || h.contains("youtu.be")
                    || h.contains("soundcloud.com") || h.contains("music.")
                    || h.contains("spotify.com") || h.contains("twitch.tv");
        }
        return false;
    }

    public static void startOrUpdate(Context ctx, WebView wv, String title, String host, boolean playing) {
        bind(wv);
        if (!TextUtils.isEmpty(title)) lastTitle = title;
        if (!TextUtils.isEmpty(host)) lastHost = host;
        lastPlaying = playing;
        try {
            Intent i = new Intent(ctx.getApplicationContext(), MediaKeepAliveService.class);
            i.setAction(ACTION_START);
            if (Build.VERSION.SDK_INT >= 26) {
                ctx.getApplicationContext().startForegroundService(i);
            } else {
                ctx.getApplicationContext().startService(i);
            }
        } catch (Throwable ignored) {}
    }

    public static void stop(Context ctx) {
        try {
            Intent i = new Intent(ctx.getApplicationContext(), MediaKeepAliveService.class);
            i.setAction(ACTION_STOP);
            ctx.getApplicationContext().startService(i);
        } catch (Throwable ignored) {}
    }

    @Override
    public void onCreate() {
        super.onCreate();
        ensureChannel();
        mediaSession = new MediaSession(this, "CYdhSMediaSession");
        mediaSession.setCallback(new MediaSession.Callback() {
            @Override
            public void onPlay() {
                evalJs("(function(){var m=document.querySelector('video,audio');if(m)m.play();})();");
                lastPlaying = true;
                updateNotification();
            }

            @Override
            public void onPause() {
                evalJs("(function(){var m=document.querySelector('video,audio');if(m)m.pause();})();");
                lastPlaying = false;
                updateNotification();
            }

            @Override
            public void onFastForward() {
                seekDelta(10);
            }

            @Override
            public void onRewind() {
                seekDelta(-10);
            }

            @Override
            public void onStop() {
                stopSelfClean();
            }
        });
        mediaSession.setActive(true);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : ACTION_START;
        if (ACTION_STOP.equals(action)) {
            stopSelfClean();
            return START_NOT_STICKY;
        }

        if (ACTION_TOGGLE.equals(action)) {
            WebView wv = webViewRef.get();
            if (wv != null) {
                MAIN.post(() -> {
                    try {
                        wv.evaluateJavascript("(function(){var m=document.querySelector('video,audio');if(!m)return '0';if(m.paused){m.play();return '1';}else{m.pause();return '0';}})();", val -> {
                            lastPlaying = val != null && val.contains("1");
                            updateNotification();
                        });
                    } catch (Throwable ignored) {}
                });
            }
        } else if (ACTION_REW.equals(action)) {
            seekDelta(-10);
        } else if (ACTION_FWD.equals(action)) {
            seekDelta(10);
        }

        acquireWakeLock();
        running = true;
        Notification n = buildNotification();
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            } else {
                startForeground(NOTIF_ID, n);
            }
        } catch (Throwable ignored) {}
        return START_NOT_STICKY;
    }

    private void seekDelta(int seconds) {
        evalJs("(function(){document.querySelectorAll('video,audio').forEach(function(m){try{m.currentTime=Math.max(0,(m.currentTime||0)+(" + seconds + "));}catch(e){}});})();");
    }

    private void evalJs(String js) {
        WebView wv = webViewRef.get();
        if (wv == null) return;
        MAIN.post(() -> {
            try {
                wv.evaluateJavascript(js, null);
            } catch (Throwable ignored) {}
        });
    }

    private void acquireWakeLock() {
        try {
            if (wakeLock == null) {
                PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
                if (pm != null) {
                    wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "CYdhSBrowser:MediaKeepAlive");
                }
            }
            if (wakeLock != null && !wakeLock.isHeld()) {
                wakeLock.acquire(4L * 60L * 60L * 1000L);
            }
        } catch (Throwable ignored) {}
    }

    private void releaseWakeLock() {
        try {
            if (wakeLock != null && wakeLock.isHeld()) {
                wakeLock.release();
            }
        } catch (Throwable ignored) {}
    }

    private void stopSelfClean() {
        running = false;
        releaseWakeLock();
        try {
            if (Build.VERSION.SDK_INT >= 24) {
                stopForeground(STOP_FOREGROUND_REMOVE);
            } else {
                stopForeground(true);
            }
        } catch (Throwable ignored) {}
        stopSelf();
    }

    private void ensureChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                NotificationChannel ch = new NotificationChannel(
                        CHANNEL_ID, "CYdhS Background Media", NotificationManager.IMPORTANCE_LOW);
                ch.setDescription("Kontrol pemutaran media latar belakang CYdhSBrowser");
                ch.setShowBadge(false);
                nm.createNotificationChannel(ch);
            }
        }
    }

    private PendingIntent servicePi(String action, int reqCode) {
        Intent i = new Intent(this, MediaKeepAliveService.class);
        i.setAction(action);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getService(this, reqCode, i, flags);
    }

    private void updateNotification() {
        if (!running) return;
        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.notify(NOTIF_ID, buildNotification());
            }
        } catch (Throwable ignored) {}
    }

    private Notification buildNotification() {
        if (mediaSession != null) {
            long actions = PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE
                    | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_STOP
                    | PlaybackState.ACTION_REWIND | PlaybackState.ACTION_FAST_FORWARD;
            int state = lastPlaying ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED;
            mediaSession.setPlaybackState(new PlaybackState.Builder()
                    .setActions(actions)
                    .setState(state, PlaybackState.PLAYBACK_POSITION_UNKNOWN, lastPlaying ? 1.0f : 0.0f)
                    .build());
            mediaSession.setMetadata(new MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE, lastTitle)
                    .putString(MediaMetadata.METADATA_KEY_ARTIST, TextUtils.isEmpty(lastHost) ? "CYdhSBrowser" : lastHost)
                    .build());
        }

        Intent launch = getPackageManager().getLaunchIntentForPackage(getPackageName());
        if (launch != null) {
            launch.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        }
        PendingIntent contentPi = PendingIntent.getActivity(
                this, 100, launch != null ? launch : new Intent(),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);

        int toggleIcon = lastPlaying ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play;
        String toggleTxt = lastPlaying ? "Pause" : "Play";

        Notification.Action aRew = new Notification.Action.Builder(
                android.R.drawable.ic_media_rew, "-10s", servicePi(ACTION_REW, 101)).build();
        Notification.Action aToggle = new Notification.Action.Builder(
                toggleIcon, toggleTxt, servicePi(ACTION_TOGGLE, 102)).build();
        Notification.Action aFwd = new Notification.Action.Builder(
                android.R.drawable.ic_media_ff, "+10s", servicePi(ACTION_FWD, 103)).build();
        Notification.Action aStop = new Notification.Action.Builder(
                android.R.drawable.ic_menu_close_clear_cancel, "Stop", servicePi(ACTION_STOP, 104)).build();

        b.setSmallIcon(toggleIcon)
                .setContentTitle(lastTitle)
                .setContentText(TextUtils.isEmpty(lastHost) ? "CYdhSBrowser Background Play" : lastHost)
                .setContentIntent(contentPi)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .addAction(aRew)
                .addAction(aToggle)
                .addAction(aFwd)
                .addAction(aStop);

        Notification.MediaStyle style = new Notification.MediaStyle();
        if (mediaSession != null) {
            style.setMediaSession(mediaSession.getSessionToken());
        }
        style.setShowActionsInCompactView(0, 1, 2);
        b.setStyle(style);

        return b.build();
    }

    @Override
    public void onDestroy() {
        running = false;
        releaseWakeLock();
        if (mediaSession != null) {
            try {
                mediaSession.setActive(false);
                mediaSession.release();
            } catch (Throwable ignored) {}
            mediaSession = null;
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
