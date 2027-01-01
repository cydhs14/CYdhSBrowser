package com.cydhs.browser;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.text.TextUtils;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.widget.Toast;

import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class DeepLinkHelper {

    private static final String PREF = "cydhs_essentials_v62";
    private static final String KEY_MODE = "deeplink_confirm_mode"; // non_gesture | always | never
    private static final Map<String, Long> RECENT = new ConcurrentHashMap<>();

    public static String getConfirmMode(Context ctx) {
        if (ctx == null) return "non_gesture";
        return ctx.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE)
                .getString(KEY_MODE, "non_gesture");
    }

    public static void showModePicker(Activity act) {
        if (!isAlive(act)) return;
        String[] keys = {"non_gesture", "always", "never"};
        String[] labels = {
                "Konfirmasi jika redirect otomatis (Disarankan)",
                "Selalu konfirmasi sebelum buka aplikasi luar",
                "Langsung buka tanpa konfirmasi"
        };
        String cur = getConfirmMode(act);
        int idx = 0;
        for (int i = 0; i < keys.length; i++) if (keys[i].equals(cur)) idx = i;
        new AlertDialog.Builder(act)
                .setTitle("Pengaturan Deep Link / Aplikasi Luar")
                .setSingleChoiceItems(labels, idx, (d, i) -> {
                    act.getSharedPreferences(PREF, Context.MODE_PRIVATE)
                            .edit().putString(KEY_MODE, keys[i]).apply();
                    Toast.makeText(act, "Mode: " + labels[i], Toast.LENGTH_SHORT).show();
                    d.dismiss();
                })
                .setNegativeButton("Tutup", null)
                .show();
    }

    public static boolean handle(Context ctx, WebView view, WebResourceRequest request) {
        if (request == null || request.getUrl() == null) return false;
        boolean hasGesture = request.hasGesture();
        return handleInternal(ctx, view, request.getUrl().toString(), hasGesture);
    }

    public static boolean handleUrl(Context ctx, WebView view, String url) {
        return handleInternal(ctx, view, url, true);
    }

    private static boolean handleInternal(Context ctx, WebView view, String url, boolean hasGesture) {
        if (TextUtils.isEmpty(url)) return false;
        String trimmed = url.trim();
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (lower.startsWith("http://") || lower.startsWith("https://")
                || lower.startsWith("about:") || lower.startsWith("file://")
                || lower.startsWith("data:") || lower.startsWith("javascript:")
                || lower.startsWith("blob:") || lower.startsWith("content://")) {
            return false;
        }
        if (ctx == null) return true;

        String scheme = "aplikasi luar";
        try {
            String sc = Uri.parse(trimmed).getScheme();
            if (!TextUtils.isEmpty(sc)) scheme = sc;
        } catch (Throwable ignored) {}

        String mode = getConfirmMode(ctx);
        boolean needConfirm = "always".equals(mode) || ("non_gesture".equals(mode) && !hasGesture);
        Activity act = BrowserEssentialsHelper.activityOf(ctx);

        if (needConfirm && isAlive(act)) {
            long now = System.currentTimeMillis();
            Long prev = RECENT.get(trimmed);
            if (prev != null && (now - prev) < 1500L) return true;
            RECENT.put(trimmed, now);

            final String fUrl = trimmed;
            final String fScheme = scheme;
            String preview = fUrl.length() > 140 ? fUrl.substring(0, 140) + "..." : fUrl;
            new AlertDialog.Builder(act)
                    .setTitle("Buka aplikasi luar?")
                    .setMessage("Halaman ingin membuka tautan " + fScheme + "://\n\n" + preview)
                    .setPositiveButton("Buka", (d, w) -> launchExternal(ctx, view, fUrl, fScheme))
                    .setNegativeButton("Batal", null)
                    .show();
            return true;
        }

        return launchExternal(ctx, view, trimmed, scheme);
    }

    private static boolean launchExternal(Context ctx, WebView view, String trimmed, String scheme) {
        String lower = trimmed.toLowerCase(Locale.ROOT);
        try {
            if (lower.startsWith("intent://")) {
                Intent intent = Intent.parseUri(trimmed, Intent.URI_INTENT_SCHEME);
                intent.addCategory(Intent.CATEGORY_BROWSABLE);
                intent.setComponent(null);
                intent.setSelector(null);
                if (!(ctx instanceof Activity)) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try {
                    ctx.startActivity(intent);
                    return true;
                } catch (ActivityNotFoundException e) {
                    String fallback = intent.getStringExtra("browser_fallback_url");
                    if (!TextUtils.isEmpty(fallback) && view != null) {
                        String fl = fallback.trim().toLowerCase(Locale.ROOT);
                        if (fl.startsWith("http://") || fl.startsWith("https://")) {
                            view.loadUrl(fallback);
                            return true;
                        }
                    }
                    Toast.makeText(ctx, "Aplikasi tujuan tidak ditemukan", Toast.LENGTH_SHORT).show();
                    return true;
                }
            }

            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(trimmed));
            intent.addCategory(Intent.CATEGORY_BROWSABLE);
            if (!(ctx instanceof Activity)) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(intent);
            return true;
        } catch (ActivityNotFoundException e) {
            Toast.makeText(ctx, "Aplikasi untuk membuka " + scheme + " belum terpasang", Toast.LENGTH_SHORT).show();
            return true;
        } catch (Throwable e) {
            Toast.makeText(ctx, "Link tidak bisa dibuka: " + e.getMessage(), Toast.LENGTH_SHORT).show();
            return true;
        }
    }

    private static boolean isAlive(Activity act) {
        return act != null && !act.isFinishing() && (Build.VERSION.SDK_INT < 17 || !act.isDestroyed());
    }
}
