package com.cydhs.browser;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.text.TextUtils;
import android.webkit.CookieManager;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.widget.Toast;

import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

public class SiteSettingsManager {

    private static final String PREF = "cydhs_essentials_v62";
    private static final String KEY_DESKTOP_HOSTS = "desktop_hosts";
    private static final String KEY_MEDIA_ALLOW = "media_allow_hosts";
    private static final String KEY_MEDIA_DENY = "media_deny_hosts";
    private static final String KEY_GEO_ALLOW = "geo_allow_hosts";
    private static final String KEY_GEO_DENY = "geo_deny_hosts";
    private static final String DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

    private static final Map<WebView, String> DEFAULT_UA = new WeakHashMap<>();
    private static final Map<WebView, Boolean> LAST_DESKTOP = new WeakHashMap<>();

    public static String hostOf(String url) {
        try {
            if (TextUtils.isEmpty(url)) return "";
            String h = Uri.parse(url).getHost();
            return h == null ? "" : h.replaceFirst("^www\\.", "").toLowerCase(Locale.ROOT);
        } catch (Throwable ignored) {
            return "";
        }
    }

    public static boolean isDesktopHost(Context ctx, String url) {
        String h = hostOf(url);
        if (TextUtils.isEmpty(h)) return false;
        return ctx.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE)
                .getStringSet(KEY_DESKTOP_HOSTS, new HashSet<>()).contains(h);
    }

    public static void toggleDesktopHost(Context ctx, WebView wv, String url) {
        String h = hostOf(url);
        if (TextUtils.isEmpty(h) || wv == null) return;
        SharedPreferences sp = ctx.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
        Set<String> s = new HashSet<>(sp.getStringSet(KEY_DESKTOP_HOSTS, new HashSet<>()));
        boolean next;
        if (s.contains(h)) {
            s.remove(h);
            next = false;
        } else {
            s.add(h);
            next = true;
        }
        sp.edit().putStringSet(KEY_DESKTOP_HOSTS, s).apply();
        applyForUrl(ctx, wv, url);
        wv.reload();
        Toast.makeText(ctx, "Desktop mode " + h + ": " + (next ? "ON" : "OFF"), Toast.LENGTH_SHORT).show();
    }

    public static void applyForUrl(Context ctx, WebView wv, String url) {
        if (ctx == null || wv == null || TextUtils.isEmpty(url)) return;
        if (!url.startsWith("http://") && !url.startsWith("https://")) return;
        WebSettings ws = wv.getSettings();
        if (!DEFAULT_UA.containsKey(wv)) {
            DEFAULT_UA.put(wv, ws.getUserAgentString());
        }
        boolean wantDesktop = isDesktopHost(ctx, url);
        Boolean prev = LAST_DESKTOP.get(wv);
        if (prev != null && prev == wantDesktop) return;
        LAST_DESKTOP.put(wv, wantDesktop);
        String baseUa = DEFAULT_UA.get(wv);
        ws.setUserAgentString(ChromeSessionManager.buildCleanChromeUa(
                wantDesktop ? DESKTOP_UA : (baseUa != null ? baseUa : ws.getUserAgentString()), wantDesktop));
        ws.setUseWideViewPort(true);
        ws.setLoadWithOverviewMode(true);
    }

    public static int getMediaPerm(Context ctx, String originOrUrl) {
        String h = hostOf(originOrUrl);
        SharedPreferences sp = ctx.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
        if (sp.getStringSet(KEY_MEDIA_ALLOW, new HashSet<>()).contains(h)) return 1;
        if (sp.getStringSet(KEY_MEDIA_DENY, new HashSet<>()).contains(h)) return -1;
        return 0;
    }

    public static void setMediaPerm(Context ctx, String originOrUrl, int state) {
        String h = hostOf(originOrUrl);
        if (TextUtils.isEmpty(h)) return;
        SharedPreferences sp = ctx.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
        Set<String> allow = new HashSet<>(sp.getStringSet(KEY_MEDIA_ALLOW, new HashSet<>()));
        Set<String> deny = new HashSet<>(sp.getStringSet(KEY_MEDIA_DENY, new HashSet<>()));
        allow.remove(h);
        deny.remove(h);
        if (state == 1) allow.add(h);
        else if (state == -1) deny.add(h);
        sp.edit().putStringSet(KEY_MEDIA_ALLOW, allow).putStringSet(KEY_MEDIA_DENY, deny).apply();
    }

    public static int getGeoPerm(Context ctx, String originOrUrl) {
        String h = hostOf(originOrUrl);
        SharedPreferences sp = ctx.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
        if (sp.getStringSet(KEY_GEO_ALLOW, new HashSet<>()).contains(h)) return 1;
        if (sp.getStringSet(KEY_GEO_DENY, new HashSet<>()).contains(h)) return -1;
        return 0;
    }

    public static void setGeoPerm(Context ctx, String originOrUrl, int state) {
        String h = hostOf(originOrUrl);
        if (TextUtils.isEmpty(h)) return;
        SharedPreferences sp = ctx.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
        Set<String> allow = new HashSet<>(sp.getStringSet(KEY_GEO_ALLOW, new HashSet<>()));
        Set<String> deny = new HashSet<>(sp.getStringSet(KEY_GEO_DENY, new HashSet<>()));
        allow.remove(h);
        deny.remove(h);
        if (state == 1) allow.add(h);
        else if (state == -1) deny.add(h);
        sp.edit().putStringSet(KEY_GEO_ALLOW, allow).putStringSet(KEY_GEO_DENY, deny).apply();
    }

    public static void clearSiteData(Context ctx, WebView wv, String url) {
        String h = hostOf(url);
        if (TextUtils.isEmpty(h)) {
            Toast.makeText(ctx, "Buka halaman http/https dulu", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            CookieManager cm = CookieManager.getInstance();
            String[] origins = {"https://" + h + "/", "https://www." + h + "/", "http://" + h + "/"};
            for (String o : origins) {
                String raw = cm.getCookie(o);
                if (TextUtils.isEmpty(raw)) continue;
                for (String pair : raw.split(";")) {
                    int eq = pair.indexOf('=');
                    if (eq <= 0) continue;
                    String name = pair.substring(0, eq).trim();
                    if (name.isEmpty()) continue;
                    cm.setCookie(o, name + "=; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Path=/");
                    cm.setCookie(o, name + "=; Domain=." + h + "; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Path=/");
                }
            }
            cm.flush();
            if (wv != null) {
                wv.evaluateJavascript("try{localStorage.clear();sessionStorage.clear();}catch(e){}", null);
                wv.clearCache(false);
                wv.reload();
            }
            Toast.makeText(ctx, "Cookie & storage " + h + " dibersihkan", Toast.LENGTH_SHORT).show();
        } catch (Throwable e) {
            Toast.makeText(ctx, "Gagal bersihkan data: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    public static void showDialog(Activity act, WebView wv) {
        if (act == null || act.isFinishing() || (Build.VERSION.SDK_INT >= 17 && act.isDestroyed())) return;
        String url = wv != null ? wv.getUrl() : "";
        String host = hostOf(url);
        boolean isHttps = url != null && url.toLowerCase(Locale.ROOT).startsWith("https://");
        boolean desk = isDesktopHost(act, url);
        boolean dark = ForceDarkHelper.isEnabledForUrl(act, url);
        int mp = getMediaPerm(act, url);
        int gp = getGeoPerm(act, url);
        String mpLbl = mp == 1 ? "Diizinkan" : (mp == -1 ? "Diblokir" : "Tanya");
        String gpLbl = gp == 1 ? "Diizinkan" : (gp == -1 ? "Diblokir" : "Tanya");

        String[] items = {
                "ℹ Protokol: " + (isHttps ? "HTTPS (Aman / Terenkripsi)" : (TextUtils.isEmpty(url) ? "-" : url)),
                "🖥 Desktop Mode situs ini: " + (desk ? "ON" : "OFF"),
                "🌙 Force Dark situs ini: " + (dark ? "ON" : "OFF"),
                "🎥 Reset izin Kamera/Mic (" + mpLbl + ")",
                "📍 Reset izin Lokasi (" + gpLbl + ")",
                "🗑 Hapus Cookie & Storage situs ini saja"
        };
        new AlertDialog.Builder(act)
                .setTitle("Pengaturan Situs • " + (TextUtils.isEmpty(host) ? "Halaman" : host))
                .setItems(items, (d, i) -> {
                    if (i == 1) toggleDesktopHost(act, wv, url);
                    else if (i == 2) {
                        boolean next = ForceDarkHelper.toggleForUrl(act, wv, url);
                        Toast.makeText(act, "Force Dark situs ini: " + (next ? "ON" : "OFF"), Toast.LENGTH_SHORT).show();
                    } else if (i == 3) {
                        setMediaPerm(act, url, 0);
                        Toast.makeText(act, "Izin kamera/mic direset ke Tanya", Toast.LENGTH_SHORT).show();
                    } else if (i == 4) {
                        setGeoPerm(act, url, 0);
                        Toast.makeText(act, "Izin lokasi direset ke Tanya", Toast.LENGTH_SHORT).show();
                    } else if (i == 5) {
                        clearSiteData(act, wv, url);
                    }
                })
                .setNegativeButton("Tutup", null)
                .show();
    }
}
