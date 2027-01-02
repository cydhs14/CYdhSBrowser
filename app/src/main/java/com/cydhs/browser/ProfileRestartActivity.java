package com.cydhs.browser;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;

public class ProfileRestartActivity extends Activity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        final int oldPid = getIntent().getIntExtra("old_pid", -1);

        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            if (oldPid > 0 && oldPid != Process.myPid()) {
                try {
                    Process.killProcess(oldPid);
                } catch (Throwable ignored) {}
            }
            Intent next = getPackageManager().getLaunchIntentForPackage(getPackageName());
            if (next != null) {
                next.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                startActivity(next);
            }
            finish();
            new Handler(Looper.getMainLooper()).postDelayed(() -> Runtime.getRuntime().exit(0), 250L);
        }, 180L);
    }
}
