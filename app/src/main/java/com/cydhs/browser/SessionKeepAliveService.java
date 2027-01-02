package com.cydhs.browser;

import android.app.Service;
import android.content.Intent;
import android.os.IBinder;

public class SessionKeepAliveService extends Service {

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        ChromeSessionManager.flushCookiesQuietly();
        return START_NOT_STICKY;
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        ChromeSessionManager.flushCookiesQuietly();
        stopSelf();
        super.onTaskRemoved(rootIntent);
    }
}
