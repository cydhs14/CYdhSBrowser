package com.cydhs.browser;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.BufferedWriter;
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

public class AdFilterManager {

    public interface UpdateCallback {
        void onDone(boolean ok, String summary);
    }

    private static final String PREF = "cydhs_adfilter";
    private static final String KEY_COUNT = "domain_count";
    private static final String KEY_UPDATED = "updated_ms";
    private static final String FILTER_FILE = "adblock_domains.txt";
    private static final int MAX_DOMAINS = 180000;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final AtomicBoolean UPDATING = new AtomicBoolean(false);

    private static final String[] FILTER_URLS = new String[]{
            "https://pgl.yoyo.org/adservers/serverlist.php?hostformat=hosts&showintro=0&mimetype=plaintext",
            "https://adaway.org/hosts.txt",
            "https://easylist.to/easylist/easylist.txt"
    };

    private static final Set<String> SAFE_DOMAINS = new HashSet<>(Arrays.asList(
            "youtube.com", "youtu.be", "googlevideo.com", "ytimg.com", "ggpht.com",
            "googleapis.com", "gstatic.com", "accounts.google.com", "googleusercontent.com",
            "tiktokcdn.com", "fbcdn.net", "cdninstagram.com", "github.com", "githubusercontent.com"
    ));

    private static final String[] SEED_DOMAINS = new String[]{
            "doubleclick.net", "googlesyndication.com", "googleadservices.com",
            "adservice.google.com", "pagead2.googlesyndication.com", "taboola.com",
            "outbrain.com", "popads.net", "popcash.net", "propellerads.com",
            "adsterra.com", "mgid.com", "exoclick.com", "adsrvr.org", "criteo.com",
            "criteo.net", "pubmatic.com", "rubiconproject.com", "openx.net",
            "scorecardresearch.com", "quantserve.com", "zedo.com", "onclickads.net",
            "syndication.realsrv.com", "adnxs.com", "media.net", "revcontent.com",
            "juicyads.com", "trafficjunky.net", "ad-delivery.net", "moatads.com"
    };

    private static volatile Set<String> blockedDomains = new HashSet<>(Arrays.asList(SEED_DOMAINS));
    private static volatile long lastUpdatedMs = 0L;

    public static void init(Context ctx) {
        final Context appCtx = ctx.getApplicationContext();
        SharedPreferences sp = appCtx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        lastUpdatedMs = sp.getLong(KEY_UPDATED, 0L);
        new Thread(() -> loadFromDisk(appCtx)).start();
    }

    public static int getDomainCount() {
        return blockedDomains.size();
    }

    public static String getLastUpdateLabel() {
        if (lastUpdatedMs <= 0L) return "bawaan";
        return new SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()).format(new Date(lastUpdatedMs));
    }

    private static boolean matchesSafe(String host) {
        String sub = host;
        while (true) {
            if (SAFE_DOMAINS.contains(sub)) return true;
            int dot = sub.indexOf('.');
            if (dot < 0) break;
            sub = sub.substring(dot + 1);
            if (sub.indexOf('.') < 0) break;
        }
        return false;
    }

    public static boolean isBlockedHost(String rawHost) {
        if (TextUtils.isEmpty(rawHost)) return false;
        String host = rawHost.toLowerCase(Locale.ROOT);
        if (matchesSafe(host)) return false;
        Set<String> set = blockedDomains;
        String sub = host;
        while (true) {
            if (set.contains(sub)) return true;
            int dot = sub.indexOf('.');
            if (dot < 0) break;
            sub = sub.substring(dot + 1);
            if (sub.indexOf('.') < 0) break;
        }
        return false;
    }

    private static void loadFromDisk(Context appCtx) {
        File f = new File(appCtx.getFilesDir(), FILTER_FILE);
        if (!f.exists() || f.length() < 10) return;
        Set<String> loaded = new HashSet<>(Arrays.asList(SEED_DOMAINS));
        try (BufferedReader br = new BufferedReader(new FileReader(f))) {
            String line;
            while ((line = br.readLine()) != null && loaded.size() < MAX_DOMAINS) {
                String d = line.trim().toLowerCase(Locale.ROOT);
                if (!d.isEmpty() && d.indexOf('.') > 0) loaded.add(d);
            }
            if (loaded.size() > SEED_DOMAINS.length) blockedDomains = loaded;
        } catch (Throwable ignored) {}
    }

    public static void updateFiltersAsync(Context ctx, UpdateCallback cb) {
        if (!UPDATING.compareAndSet(false, true)) {
            MAIN.post(() -> Toast.makeText(ctx.getApplicationContext(), "Update filter AdBlock sedang jalan...", Toast.LENGTH_SHORT).show());
            return;
        }
        final Context appCtx = ctx.getApplicationContext();
        MAIN.post(() -> Toast.makeText(appCtx, "Mengunduh EasyList + AdAway + Peter Lowe...", Toast.LENGTH_SHORT).show());
        new Thread(() -> {
            try {
                Set<String> added = new HashSet<>(Arrays.asList(SEED_DOMAINS));
                Set<String> allowed = new HashSet<>();
                int sourcesOk = 0;

                for (String srcUrl : FILTER_URLS) {
                    HttpURLConnection conn = null;
                    try {
                        conn = (HttpURLConnection) new URL(srcUrl).openConnection();
                        conn.setConnectTimeout(12000);
                        conn.setReadTimeout(20000);
                        conn.setRequestProperty("User-Agent", "CYdhSBrowser/4.5");
                        if (conn.getResponseCode() != 200) continue;
                        try (BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), "UTF-8"))) {
                            String line;
                            while ((line = br.readLine()) != null && added.size() < MAX_DOMAINS) {
                                String t = line.trim();
                                if (t.isEmpty() || t.startsWith("!") || t.startsWith("#") || t.startsWith("[")) continue;
                                if (t.startsWith("@@||")) {
                                    String d = parseEasyDomain(t.substring(4));
                                    if (d != null) allowed.add(d);
                                } else if (t.startsWith("||")) {
                                    String d = parseEasyDomain(t.substring(2));
                                    if (d != null) added.add(d);
                                } else if (t.startsWith("0.0.0.0 ") || t.startsWith("127.0.0.1 ")) {
                                    int sp = t.indexOf(' ');
                                    String d = t.substring(sp + 1).trim();
                                    int hash = d.indexOf('#');
                                    if (hash >= 0) d = d.substring(0, hash).trim();
                                    if (isCleanDomain(d)) added.add(d.toLowerCase(Locale.ROOT));
                                }
                            }
                        }
                        sourcesOk++;
                    } catch (Throwable ignored) {
                    } finally {
                        if (conn != null) conn.disconnect();
                    }
                }

                if (sourcesOk == 0) throw new Exception("Semua sumber filter gagal diakses");
                added.removeAll(allowed);
                added.removeAll(SAFE_DOMAINS);

                File out = new File(appCtx.getFilesDir(), FILTER_FILE);
                try (BufferedWriter bw = new BufferedWriter(new FileWriter(out))) {
                    for (String d : added) {
                        bw.write(d);
                        bw.write('\n');
                    }
                }
                long now = System.currentTimeMillis();
                blockedDomains = added;
                lastUpdatedMs = now;
                appCtx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
                        .putInt(KEY_COUNT, added.size())
                        .putLong(KEY_UPDATED, now)
                        .apply();

                String msg = "Filter AdBlock aktif: " + added.size() + " domain (" + sourcesOk + "/3 list)";
                MAIN.post(() -> {
                    Toast.makeText(appCtx, msg, Toast.LENGTH_LONG).show();
                    if (cb != null) cb.onDone(true, msg);
                });
            } catch (Throwable e) {
                String msg = "Update filter gagal: " + (e.getMessage() != null ? e.getMessage() : "error");
                MAIN.post(() -> {
                    Toast.makeText(appCtx, msg, Toast.LENGTH_LONG).show();
                    if (cb != null) cb.onDone(false, msg);
                });
            } finally {
                UPDATING.set(false);
            }
        }).start();
    }

    private static String parseEasyDomain(String body) {
        int end = body.indexOf('^');
        if (end <= 0) return null;
        if (end < body.length() - 1) return null; // skip aturan path/option kompleks
        String d = body.substring(0, end).toLowerCase(Locale.ROOT);
        return isCleanDomain(d) ? d : null;
    }

    private static boolean isCleanDomain(String d) {
        if (TextUtils.isEmpty(d) || d.length() < 4 || d.length() > 120) return false;
        if (d.equals("localhost") || d.equals("0.0.0.0") || d.equals("broadcasthost")) return false;
        if (d.indexOf('.') <= 0 || d.endsWith(".")) return false;
        for (int i = 0; i < d.length(); i++) {
            char c = d.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9') || c == '-' || c == '.';
            if (!ok) return false;
        }
        return true;
    }
}
