package com.cydhs.browser;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.webkit.WebResourceResponse;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

public class AdBlockEngine {

    private static final String PREF = "cydhs_adblock_prefs";
    private static final String KEY_ENABLED = "ab_enabled";
    private static final String KEY_UPDATED = "ab_updated_ms";
    private static final String KEY_COUNT = "ab_rule_count";
    private static final String CACHE_FILE = "adblock_filters.txt";
    private static final int MAX_RULES = 150000;

    private static final String[] FILTER_URLS = new String[]{
            "https://adaway.org/hosts.txt",
            "https://pgl.yoyo.org/adservers/serverlist.php?hostformat=hosts&showintro=0&mimetype=plaintext",
            "https://easylist.to/easylist/easylist.txt"
    };

    private static final String[] BUILTIN_DOMAINS = new String[]{
            "doubleclick.net", "googlesyndication.com", "googleadservices.com",
            "adservice.google.com", "pagead2.googlesyndication.com",
            "taboola.com", "outbrain.com", "popads.net", "popcash.net",
            "propellerads.com", "adsterra.com", "mgid.com", "exoclick.com",
            "adsrvr.org", "criteo.com", "criteo.net", "pubmatic.com",
            "rubiconproject.com", "openx.net", "scorecardresearch.com",
            "quantserve.com", "zedo.com", "onclickads.net", "syndication.realsrv.com",
            "adnxs.com", "media.net", "revcontent.com", "juicyads.com",
            "trafficjunky.net", "ad-delivery.net", "moatads.com",
            "adcolony.com", "applovin.com", "unityads.unity3d.com",
            "chartboost.com", "inmobi.com", "ads.yahoo.com", "advertising.com",
            "amazon-adsystem.com", "hotjar.com", "mixpanel.com", "segment.io",
            "amplitude.com", "adroll.com", "bingads.microsoft.com", "bat.bing.com",
            "ads-twitter.com", "analytics.tiktok.com", "log-va.tiktokv.com"
    };

    private static final Set<String> PROTECTED_SUFFIXES = new HashSet<>(Arrays.asList(
            "googlevideo.com", "ytimg.com", "googleapis.com", "gstatic.com",
            "accounts.google.com", "youtube.com", "youtu.be", "ggpht.com",
            "googleusercontent.com", "github.com", "githubusercontent.com"
    ));

    private static final class FilterSet {
        final Set<String> blocked;
        final Set<String> exceptions;

        FilterSet(Set<String> blocked, Set<String> exceptions) {
            this.blocked = blocked;
            this.exceptions = exceptions;
        }
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final AtomicBoolean INIT_DONE = new AtomicBoolean(false);
    private static final AtomicBoolean UPDATING = new AtomicBoolean(false);
    private static final AtomicInteger BLOCKED_COUNTER = new AtomicInteger(0);

    private static volatile boolean enabled = true;
    private static volatile long lastUpdatedMs = 0L;
    private static volatile FilterSet activeSet = buildBuiltinSet();

    private static FilterSet buildBuiltinSet() {
        Set<String> b = new HashSet<>(Arrays.asList(BUILTIN_DOMAINS));
        return new FilterSet(b, new HashSet<String>());
    }

    public static void init(Context ctx) {
        if (!INIT_DONE.compareAndSet(false, true)) return;
        final Context app = ctx.getApplicationContext();
        SharedPreferences sp = app.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        enabled = sp.getBoolean(KEY_ENABLED, true);
        lastUpdatedMs = sp.getLong(KEY_UPDATED, 0L);

        new Thread(() -> loadCacheFromDisk(app)).start();
    }

    public static boolean isEnabled() {
        return enabled;
    }

    public static void setEnabled(Context ctx, boolean on) {
        enabled = on;
        ctx.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_ENABLED, on).apply();
    }

    public static int getBlockedCount() {
        return BLOCKED_COUNTER.get();
    }

    public static int getRuleCount() {
        FilterSet fs = activeSet;
        return fs != null ? fs.blocked.size() : 0;
    }

    public static String getLastUpdatedLabel() {
        if (lastUpdatedMs <= 0L) return "Bawaan (belum update)";
        return new SimpleDateFormat("dd MMM yyyy HH:mm", Locale.getDefault()).format(new Date(lastUpdatedMs));
    }

    private static boolean matchesSuffix(String host, Set<String> set) {
        if (set == null || set.isEmpty() || TextUtils.isEmpty(host)) return false;
        String cur = host;
        while (!TextUtils.isEmpty(cur)) {
            if (set.contains(cur)) return true;
            int dot = cur.indexOf('.');
            if (dot < 0 || dot >= cur.length() - 1) break;
            cur = cur.substring(dot + 1);
            if (cur.indexOf('.') < 0) break;
        }
        return false;
    }

    private static boolean isHostWhitelisted(String pageHost, Set<String> userWhitelist) {
        if (TextUtils.isEmpty(pageHost) || userWhitelist == null || userWhitelist.isEmpty()) return false;
        String lh = pageHost.toLowerCase(Locale.ROOT);
        for (String w : userWhitelist) {
            if (TextUtils.isEmpty(w)) continue;
            String lw = w.toLowerCase(Locale.ROOT);
            if (lh.equals(lw) || lh.endsWith("." + lw)) return true;
        }
        return false;
    }

    public static WebResourceResponse shouldBlock(String reqUrl, String pageHost, Set<String> userWhitelist) {
        if (!enabled || TextUtils.isEmpty(reqUrl)) return null;
        if (isHostWhitelisted(pageHost, userWhitelist)) return null;

        String host;
        try {
            host = Uri.parse(reqUrl).getHost();
        } catch (Exception e) {
            return null;
        }
        if (TextUtils.isEmpty(host)) return null;
        host = host.toLowerCase(Locale.ROOT);
        if (matchesSuffix(host, PROTECTED_SUFFIXES)) return null;

        FilterSet fs = activeSet;
        if (fs == null) return null;
        if (matchesSuffix(host, fs.exceptions)) return null;
        if (matchesSuffix(host, fs.blocked)) {
            BLOCKED_COUNTER.incrementAndGet();
            return new WebResourceResponse("text/plain", "utf-8", new ByteArrayInputStream(new byte[0]));
        }
        return null;
    }

    private static void parseLine(String raw, Set<String> blocked, Set<String> exceptions) {
        if (raw == null) return;
        String s = raw.trim();
        if (s.isEmpty() || s.startsWith("!") || s.startsWith("#") || s.startsWith("[")) return;

        // EasyList exception: @@||domain.com^
        if (s.startsWith("@@||")) {
            String d = cleanAbpDomain(s.substring(4));
            if (isValidDomain(d)) exceptions.add(d);
            return;
        }
        // EasyList plain domain rule: ||domain.com^ (skip path rules so legitimate sites stay intact)
        if (s.startsWith("||")) {
            String d = cleanAbpDomain(s.substring(2));
            if (isValidDomain(d) && blocked.size() < MAX_RULES) blocked.add(d);
            return;
        }
        // Skip cosmetic/scriptlet/complex rules
        if (s.contains("##") || s.contains("#@#") || s.contains("#?#") || s.contains("/")) return;

        // Hosts file format: 0.0.0.0 domain.com  or  127.0.0.1 domain.com
        int hash = s.indexOf('#');
        if (hash >= 0) s = s.substring(0, hash).trim();
        if (s.isEmpty()) return;

        String[] parts = s.split("\\s+");
        if (parts.length >= 2 && (parts[0].equals("0.0.0.0") || parts[0].equals("127.0.0.1") || parts[0].equals("::1"))) {
            String d = parts[1].toLowerCase(Locale.ROOT);
            if (isValidDomain(d) && blocked.size() < MAX_RULES) blocked.add(d);
        } else if (parts.length == 1 && !parts[0].startsWith("-")) {
            String d = parts[0].toLowerCase(Locale.ROOT);
            if (isValidDomain(d) && blocked.size() < MAX_RULES) blocked.add(d);
        }
    }

    private static String cleanAbpDomain(String rest) {
        int cut = rest.length();
        for (int i = 0; i < rest.length(); i++) {
            char c = rest.charAt(i);
            if (c == '^' || c == '$' || c == '/' || c == '|' || c == '?') {
                cut = i;
                break;
            }
        }
        return rest.substring(0, cut).trim().toLowerCase(Locale.ROOT);
    }

    private static boolean isValidDomain(String d) {
        if (TextUtils.isEmpty(d) || d.length() < 4 || d.length() > 180) return false;
        if (d.equals("localhost") || d.equals("broadcasthost") || d.startsWith("ip6-")) return false;
        if (d.contains("*") || d.contains(" ") || d.startsWith(".") || d.endsWith(".")) return false;
        int dot = d.indexOf('.');
        if (dot <= 0 || dot >= d.length() - 1) return false;
        for (int i = 0; i < d.length(); i++) {
            char c = d.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '.' || c == '-';
            if (!ok) return false;
        }
        return true;
    }

    private static void loadCacheFromDisk(Context app) {
        File f = new File(app.getFilesDir(), CACHE_FILE);
        if (!f.exists() || f.length() < 10) return;
        Set<String> blocked = new HashSet<>(Arrays.asList(BUILTIN_DOMAINS));
        Set<String> exceptions = new HashSet<>();
        try (BufferedReader br = new BufferedReader(new FileReader(f))) {
            String line;
            while ((line = br.readLine()) != null) {
                parseLine(line, blocked, exceptions);
            }
            if (!blocked.isEmpty()) {
                activeSet = new FilterSet(blocked, exceptions);
            }
        } catch (Throwable ignored) {}
    }

    public static void updateFiltersAsync(Context ctx, Runnable onUiDone) {
        if (!UPDATING.compareAndSet(false, true)) {
            MAIN.post(() -> Toast.makeText(ctx.getApplicationContext(), "Update filter AdBlock sedang berjalan...", Toast.LENGTH_SHORT).show());
            return;
        }
        final Context app = ctx.getApplicationContext();
        MAIN.post(() -> Toast.makeText(app, "Mengunduh EasyList & Hosts...", Toast.LENGTH_SHORT).show());

        new Thread(() -> {
            Set<String> blocked = new HashSet<>(Arrays.asList(BUILTIN_DOMAINS));
            Set<String> exceptions = new HashSet<>();
            int okSources = 0;

            for (String srcUrl : FILTER_URLS) {
                HttpURLConnection conn = null;
                try {
                    conn = (HttpURLConnection) new URL(srcUrl).openConnection();
                    conn.setConnectTimeout(15000);
                    conn.setReadTimeout(25000);
                    conn.setRequestProperty("User-Agent", "CYdhSBrowser/4.5");
                    if (conn.getResponseCode() == 200) {
                        try (BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), "UTF-8"))) {
                            String line;
                            while ((line = br.readLine()) != null) {
                                parseLine(line, blocked, exceptions);
                                if (blocked.size() >= MAX_RULES) break;
                            }
                        }
                        okSources++;
                    }
                } catch (Throwable ignored) {
                } finally {
                    if (conn != null) conn.disconnect();
                }
            }

            if (okSources > 0) {
                try {
                    File tmp = new File(app.getFilesDir(), CACHE_FILE + ".tmp");
                    File dst = new File(app.getFilesDir(), CACHE_FILE);
                    try (BufferedWriter bw = new BufferedWriter(new FileWriter(tmp))) {
                        for (String e : exceptions) {
                            bw.write("@@||");
                            bw.write(e);
                            bw.write("^\n");
                        }
                        for (String b : blocked) {
                            bw.write("||");
                            bw.write(b);
                            bw.write("^\n");
                        }
                    }
                    if (dst.exists()) dst.delete();
                    tmp.renameTo(dst);

                    long now = System.currentTimeMillis();
                    lastUpdatedMs = now;
                    activeSet = new FilterSet(blocked, exceptions);
                    app.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
                            .putLong(KEY_UPDATED, now)
                            .putInt(KEY_COUNT, blocked.size())
                            .apply();

                    final int total = blocked.size();
                    final int srcOk = okSources;
                    MAIN.post(() -> {
                        Toast.makeText(app, "AdBlock updated: " + total + " domain (" + srcOk + "/" + FILTER_URLS.length + " sumber)", Toast.LENGTH_LONG).show();
                        if (onUiDone != null) onUiDone.run();
                    });
                } catch (Throwable e) {
                    MAIN.post(() -> Toast.makeText(app, "Gagal simpan filter: " + e.getMessage(), Toast.LENGTH_LONG).show());
                }
            } else {
                MAIN.post(() -> Toast.makeText(app, "Gagal update filter (cek koneksi internet)", Toast.LENGTH_LONG).show());
            }
            UPDATING.set(false);
        }).start();
    }

    public static void showAdBlockDialog(Activity activity, Runnable onReload) {
        String msg = "Status: " + (enabled ? "AKTIF" : "NONAKTIF")
                + "\nAturan aktif: " + getRuleCount() + " domain"
                + "\nIklan diblokir sesi ini: " + getBlockedCount()
                + "\nTerakhir update: " + getLastUpdatedLabel()
                + "\n\nSumber: AdAway Hosts, Peter Lowe, EasyList (domain-only aman untuk playback).";

        new AlertDialog.Builder(activity)
                .setTitle("AdBlock Shield (EasyList / Hosts)")
                .setMessage(msg)
                .setPositiveButton("Update Filter Lists", (d, w) -> updateFiltersAsync(activity, onReload))
                .setNeutralButton(enabled ? "Matikan" : "Aktifkan", (d, w) -> {
                    setEnabled(activity, !enabled);
                    Toast.makeText(activity, "AdBlock: " + (enabled ? "ON" : "OFF"), Toast.LENGTH_SHORT).show();
                    if (onReload != null) onReload.run();
                })
                .setNegativeButton("Reset Bawaan", (d, w) -> {
                    File f = new File(activity.getFilesDir(), CACHE_FILE);
                    if (f.exists()) f.delete();
                    activeSet = buildBuiltinSet();
                    lastUpdatedMs = 0L;
                    activity.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
                            .putLong(KEY_UPDATED, 0L)
                            .putInt(KEY_COUNT, getRuleCount())
                            .apply();
                    Toast.makeText(activity, "Filter direset ke bawaan (" + getRuleCount() + " domain)", Toast.LENGTH_SHORT).show();
                    if (onReload != null) onReload.run();
                })
                .show();
    }
}
