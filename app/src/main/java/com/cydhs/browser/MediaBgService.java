package com.cydhs.browser;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.text.TextUtils;

import java.lang.ref.WeakReference;

public class MediaBgService extends Service {

    public interface ActionListener {
        void onMediaTogglePlay(boolean shouldPlay);
        void onMediaStop();
    }

    public static final String ACTION_START = "com.cydhs.browser.BG_START";
    public static final String ACTION_UPDATE = "com.cydhs.browser.BG_UPDATE";
    public static final String ACTION_TOGGLE = "com.cydhs.browser.BG_TOGGLE";
    public static final String ACTION_STOP = "com.cydhs.browser.BG_STOP";
    public static final String EXTRA_TITLE = "title";
    public static final String EXTRA_PLAYING = "playing";

    private static final String CHANNEL_ID = "cydhs_bg_media";
    private static final int NOTIF_ID = 5051;
    private static WeakReference<ActionListener> listenerRef = new WeakReference<>(null);

    private MediaSession mediaSession;
    private PowerManager.WakeLock wakeLock;
    private String currentTitle = "CYdhS Media Play";
    private boolean isPlaying = true;

    public static void setActionListener(ActionListener l) {
        listenerRef = new WeakReference<>(l);
    }

    public static void startOrUpdate(Context ctx, String title, boolean playing) {
        try {
            Intent i = new Intent(ctx.getApplicationContext(), MediaBgService.class);
            i.setAction(ACTION_START);
            if (!TextUtils.isEmpty(title)) i.putExtra(EXTRA_TITLE, title);
            i.putExtra(EXTRA_PLAYING, playing);
            if (Build.VERSION.SDK_INT >= 26) {
                ctx.getApplicationContext().startForegroundService(i);
            } else {
                ctx.getApplicationContext().startService(i);
            }
        } catch (Throwable ignored) {}
    }

    public static void stop(Context ctx) {
        try {
            Intent i = new Intent(ctx.getApplicationContext(), MediaBgService.class);
            ctx.getApplicationContext().stopService(i);
        } catch (Throwable ignored) {}
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        ensureChannel();
        ensureSession();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) return START_NOT_STICKY;
        String action = intent.getAction();
        if (ACTION_STOP.equals(action)) {
            isPlaying = false;
            releaseWakeLock();
            ActionListener l = listenerRef.get();
            if (l != null) l.onMediaStop();
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ACTION_TOGGLE.equals(action)) {
            isPlaying = !isPlaying;
            ActionListener l = listenerRef.get();
            if (l != null) l.onMediaTogglePlay(isPlaying);
            if (isPlaying) acquireWakeLock(); else releaseWakeLock();
            ensureSession();
            updateSessionState();
            notifyCurrent();
            return START_STICKY;
        }
        String t = intent.getStringExtra(EXTRA_TITLE);
        if (!TextUtils.isEmpty(t)) currentTitle = t;
        if (intent.hasExtra(EXTRA_PLAYING)) {
            isPlaying = intent.getBooleanExtra(EXTRA_PLAYING, true);
        }
        ensureSession();
        if (isPlaying) acquireWakeLock(); else releaseWakeLock();
        startForegroundSafe(buildNotification());
        updateSessionState();
        return START_STICKY;
    }

    private void ensureSession() {
        if (mediaSession != null) return;
        mediaSession = new MediaSession(this, "CYdhSMediaSession");
        mediaSession.setCallback(new MediaSession.Callback() {
            @Override
            public void onPlay() {
                isPlaying = true;
                ActionListener l = listenerRef.get();
                if (l != null) l.onMediaTogglePlay(true);
                acquireWakeLock();
                updateSessionState();
                notifyCurrent();
            }

            @Override
            public void onPause() {
                isPlaying = false;
                ActionListener l = listenerRef.get();
                if (l != null) l.onMediaTogglePlay(false);
                releaseWakeLock();
                updateSessionState();
                notifyCurrent();
            }

            @Override
            public void onStop() {
                isPlaying = false;
                ActionListener l = listenerRef.get();
                if (l != null) l.onMediaStop();
                releaseWakeLock();
                stopForeground(STOP_FOREGROUND_REMOVE);
                stopSelf();
            }
        });
        mediaSession.setActive(true);
    }

    private void updateSessionState() {
        if (mediaSession == null) return;
        try {
            mediaSession.setMetadata(new MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE, currentTitle)
                    .putString(MediaMetadata.METADATA_KEY_ARTIST, "CYdhSBrowser")
                    .build());
            long actions = PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE
                    | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_STOP;
            int st = isPlaying ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED;
            mediaSession.setPlaybackState(new PlaybackState.Builder()
                    .setActions(actions)
                    .setState(st, PlaybackState.PLAYBACK_POSITION_UNKNOWN, isPlaying ? 1.0f : 0f)
                    .build());
        } catch (Throwable ignored) {}
    }

    private void ensureChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) {
                NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "Background Media", NotificationManager.IMPORTANCE_LOW);
                ch.setDescription("Kontrol pemutaran latar belakang CYdhSBrowser");
                nm.createNotificationChannel(ch);
            }
        }
    }

    private Notification buildNotification() {
        ensureChannel();
        ensureSession();
        Intent openApp = new Intent(this, MainActivity.class);
        openApp.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        PendingIntent piOpen = PendingIntent.getActivity(this, 10, openApp,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent toggleI = new Intent(this, MediaBgService.class).setAction(ACTION_TOGGLE);
        PendingIntent piToggle = PendingIntent.getService(this, 11, toggleI,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent stopI = new Intent(this, MediaBgService.class).setAction(ACTION_STOP);
        PendingIntent piStop = PendingIntent.getService(this, 12, stopI,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        int toggleIcon = isPlaying ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play;
        String toggleLabel = isPlaying ? "Pause" : "Play";

        Notification.Action aToggle = new Notification.Action.Builder(
                Icon.createWithResource(this, toggleIcon), toggleLabel, piToggle).build();
        Notification.Action aStop = new Notification.Action.Builder(
                Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel), "Stop", piStop).build();

        Notification.Builder b = (Build.VERSION.SDK_INT >= 26)
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);

        return b.setSmallIcon(isPlaying ? android.R.drawable.ic_media_play : android.R.drawable.ic_media_pause)
                .setContentTitle(currentTitle)
                .setContentText(isPlaying ? "Background Play aktif" : "Dijeda")
                .setContentIntent(piOpen)
                .setOngoing(isPlaying)
                .setOnlyAlertOnce(true)
                .addAction(aToggle)
                .addAction(aStop)
                .setStyle(new Notification.MediaStyle()
                        .setMediaSession(mediaSession.getSessionToken())
                        .setShowActionsInCompactView(0, 1))
                .build();
    }

    private void startForegroundSafe(Notification n) {
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            } else {
                startForeground(NOTIF_ID, n);
            }
        } catch (Throwable ignored) {}
    }

    private void notifyCurrent() {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(NOTIF_ID, buildNotification());
        } catch (Throwable ignored) {}
    }

    private void acquireWakeLock() {
        try {
            if (wakeLock == null) {
                PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
                if (pm != null) wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "CYdhSBrowser:BgMedia");
            }
            if (wakeLock != null && !wakeLock.isHeld()) wakeLock.acquire(2L * 60L * 60L * 1000L);
        } catch (Throwable ignored) {}
    }

    private void releaseWakeLock() {
        try {
            if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        } catch (Throwable ignored) {}
    }

    @Override
    public void onDestroy() {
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
}
