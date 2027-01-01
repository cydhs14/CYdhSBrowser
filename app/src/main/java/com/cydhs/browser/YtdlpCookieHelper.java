package com.cydhs.browser;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.text.TextUtils;
import android.webkit.CookieManager;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class YtdlpCookieHelper {

    private static final String PREF = "cydhs_cookies_v6";
    private static final String KEY_AUTO = "auto_use_cookies";
    private static final String FILE_INTERNAL = "ytdlp_cookies.txt";
    private static final String[] KEY_DOMAINS = {
            "https://www.youtube.com/", "https://youtube.com/", "https://m.youtube.com/",
            "https://www.google.com/", "https://x.com/", "https://twitter.com/",
            "https://www.instagram.com/", "https://www.tiktok.com/",
            "https://www.facebook.com/", "https://www.reddit.com/"
    };

    public static File getInternalFile(Context ctx) {
        return new File(ctx.getApplicationContext().getFilesDir(), FILE_INTERNAL);
    }

    public static boolean isAutoUseEnabled(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE)
                .getBoolean(KEY_AUTO, true);
    }

    public static File getUsableCookieFile(Context ctx) {
        if (ctx == null || !isAutoUseEnabled(ctx)) return null;
        File f = getInternalFile(ctx);
        return (f.isFile() && f.length() > 64) ? f : null;
    }

    public static void showCookieDialog(Activity act, String currentUrl) {
        File internal = getInternalFile(act);
        boolean auto = isAutoUseEnabled(act);
        String status = internal.isFile() ? ("Ada (" + internal.length() + " byte)") : "Belum ada";
        String[] items = {
                "🍪 Export Cookie Semua Situs Video + Situs Aktif",
                "💾 Export & Salin ke Download/CYdhSBrowser/cookies.txt",
                "Auto pakai cookies.txt di yt-dlp: " + (auto ? "ON" : "OFF"),
                "📋 Salin Path Internal cookies.txt",
                "🗑 Hapus File cookies.txt"
        };
        new AlertDialog.Builder(act)
                .setTitle("🍪 Cookies yt-dlp • " + status)
                .setItems(items, (d, i) -> {
                    switch (i) {
                        case 0:
                            exportCookies(act, currentUrl, false);
                            break;
                        case 1:
                            exportCookies(act, currentUrl, true);
                            break;
                        case 2:
                            act.getSharedPreferences(PREF, Context.MODE_PRIVATE)
                                    .edit().putBoolean(KEY_AUTO, !auto).apply();
                            Toast.makeText(act, "Auto cookies yt-dlp: " + (!auto ? "ON" : "OFF"), Toast.LENGTH_SHORT).show();
                            break;
                        case 3:
                            ClipboardManager cm = (ClipboardManager) act.getSystemService(Context.CLIPBOARD_SERVICE);
                            if (cm != null) {
                                cm.setPrimaryClip(ClipData.newPlainText("cookies.txt", internal.getAbsolutePath()));
                                Toast.makeText(act, "Path disalin", Toast.LENGTH_SHORT).show();
                            }
                            break;
                        case 4:
                            if (internal.exists()) internal.delete();
                            Toast.makeText(act, "cookies.txt internal dihapus", Toast.LENGTH_SHORT).show();
                            break;
                    }
                })
                .setNegativeButton("Tutup", null)
                .show();
    }

    public static void exportCookies(Activity act, String currentUrl, boolean copyToDownloads) {
        try {
            CookieManager cm = CookieManager.getInstance();
            cm.flush();
            Set<String> urls = new LinkedHashSet<>();
            if (!TextUtils.isEmpty(currentUrl) && currentUrl.startsWith("http")) urls.add(currentUrl);
            for (String u : KEY_DOMAINS) urls.add(u);

            long expiry = (System.currentTimeMillis() / 1000L) + (365L * 24L * 3600L);
            StringBuilder sb = new StringBuilder();
            sb.append("# Netscape HTTP Cookie File\n");
            sb.append("# Exported by CYdhSBrowser v6.0\n\n");

            int totalPairs = 0;
            Set<String> seenKeys = new LinkedHashSet<>();
            Map<String, Integer> domainCount = new LinkedHashMap<>();

            for (String u : urls) {
                String raw = cm.getCookie(u);
                if (TextUtils.isEmpty(raw)) continue;
                String host = Uri.parse(u).getHost();
                if (TextUtils.isEmpty(host)) continue;
                host = host.toLowerCase(Locale.ROOT);
                String dom = host.startsWith("www.") ? host.substring(3) : ("." + host);
                if (!dom.startsWith(".")) dom = "." + dom;
                int cnt = 0;
                for (String pair : raw.split(";")) {
                    int eq = pair.indexOf('=');
                    if (eq <= 0) continue;
                    String name = pair.substring(0, eq).trim();
                    String val = pair.substring(eq + 1).trim();
                    if (name.isEmpty()) continue;
                    String dedupe = dom + "|" + name;
                    if (!seenKeys.add(dedupe)) continue;
                    sb.append(dom).append("\tTRUE\t/\tTRUE\t").append(expiry)
                            .append("\t").append(name).append("\t").append(val).append("\n");
                    totalPairs++;
                    cnt++;
                }
                if (cnt > 0) domainCount.put(dom, cnt);
            }

            if (totalPairs == 0) {
                Toast.makeText(act, "Belum ada cookie tersimpan. Login dulu ke YouTube/X di browser ini.", Toast.LENGTH_LONG).show();
                return;
            }

            byte[] bytes = sb.toString().getBytes(StandardCharsets.UTF_8);
            File internal = getInternalFile(act);
            try (FileOutputStream fos = new FileOutputStream(internal)) {
                fos.write(bytes);
            }
            if (copyToDownloads) {
                saveToDownloads(act, "cookies.txt", "text/plain", bytes);
            }

            StringBuilder summary = new StringBuilder();
            summary.append("Berhasil export ").append(totalPairs).append(" cookie:\n");
            for (Map.Entry<String, Integer> e : domainCount.entrySet()) {
                summary.append("• ").append(e.getKey()).append(": ").append(e.getValue()).append("\n");
            }
            if (copyToDownloads) summary.append("\nDisimpan juga ke Download/CYdhSBrowser/cookies.txt");
            new AlertDialog.Builder(act)
                    .setTitle("✅ cookies.txt Siap")
                    .setMessage(summary.toString())
                    .setPositiveButton("OK", null)
                    .show();
        } catch (Throwable e) {
            Toast.makeText(act, "Gagal export cookie: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private static void saveToDownloads(Context ctx, String name, String mime, byte[] bytes) throws Exception {
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.Downloads.DISPLAY_NAME, name);
            cv.put(MediaStore.Downloads.MIME_TYPE, mime);
            cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/CYdhSBrowser");
            ContentResolver cr = ctx.getContentResolver();
            Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
            if (uri != null) {
                try (OutputStream os = cr.openOutputStream(uri)) {
                    if (os != null) os.write(bytes);
                }
            }
        } else {
            File d = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "CYdhSBrowser");
            if (!d.exists()) d.mkdirs();
            try (FileOutputStream fos = new FileOutputStream(new File(d, name))) {
                fos.write(bytes);
            }
        }
    }
}
