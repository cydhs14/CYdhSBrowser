package com.cydhs.browser;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Build;
import android.text.TextUtils;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class CrashCatcher {

    private static final String LOG_FILE = "last_crash.txt";
    private static volatile boolean installed = false;
    private static volatile boolean shownThisSession = false;

    public static void install(Context ctx) {
        if (installed || ctx == null) return;
        installed = true;
        final Context app = ctx.getApplicationContext();
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            try {
                writeCrash(app, t, e);
            } catch (Throwable ignored) {}
            if (prev != null) prev.uncaughtException(t, e);
        });
    }

    private static void writeCrash(Context ctx, Thread t, Throwable e) {
        String ver = "?";
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            ver = pi.versionName + " (" + pi.versionCode + ")";
        } catch (Throwable ignored) {}

        StringWriter sw = new StringWriter();
        e.printStackTrace(new PrintWriter(sw));
        String ts = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date());
        String report = "Time: " + ts + "\n"
                + "Version: " + ver + "\n"
                + "Device: " + Build.MANUFACTURER + " " + Build.MODEL + " (SDK " + Build.VERSION.SDK_INT + ")\n"
                + "Thread: " + (t != null ? t.getName() : "?") + "\n\n"
                + sw.toString();

        File f = new File(ctx.getFilesDir(), LOG_FILE);
        try (FileOutputStream fos = new FileOutputStream(f)) {
            fos.write(report.getBytes(StandardCharsets.UTF_8));
            fos.flush();
        } catch (Throwable ignored) {}
    }

    public static boolean hasLog(Context ctx) {
        File f = new File(ctx.getApplicationContext().getFilesDir(), LOG_FILE);
        return f.isFile() && f.length() > 0;
    }

    public static void showIfPending(Activity act) {
        if (shownThisSession || act == null || !hasLog(act)) return;
        shownThisSession = true;
        showDialog(act);
    }

    public static void showDialog(Activity act) {
        if (act == null || act.isFinishing()) return;
        File f = new File(act.getApplicationContext().getFilesDir(), LOG_FILE);
        if (!f.isFile()) {
            Toast.makeText(act, "Tidak ada log crash tersimpan", Toast.LENGTH_SHORT).show();
            return;
        }
        String text = readFile(f);
        if (TextUtils.isEmpty(text)) return;

        ScrollView sv = new ScrollView(act);
        TextView tv = new TextView(act);
        tv.setText(text);
        tv.setTextColor(Color.parseColor("#0F172A"));
        tv.setBackgroundColor(Color.parseColor("#F8FAFC"));
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setTextSize(10.5f);
        tv.setTextIsSelectable(true);
        int pad = Math.round(12 * act.getResources().getDisplayMetrics().density);
        tv.setPadding(pad, pad, pad, pad);
        sv.addView(tv);

        new AlertDialog.Builder(act)
                .setTitle("🐞 Log Crash Terakhir")
                .setView(sv)
                .setPositiveButton("Salin Error", (d, w) -> {
                    ClipboardManager cm = (ClipboardManager) act.getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("Crash Log", text));
                    Toast.makeText(act, "Log crash disalin", Toast.LENGTH_SHORT).show();
                })
                .setNeutralButton("Hapus Log", (d, w) -> {
                    f.delete();
                    Toast.makeText(act, "Log crash dihapus", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Tutup", null)
                .show();
    }

    private static String readFile(File f) {
        try (FileInputStream fis = new FileInputStream(f);
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[4096];
            int n;
            while ((n = fis.read(buf)) != -1) bos.write(buf, 0, n);
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        } catch (Throwable ignored) {
            return "";
        }
    }
}
