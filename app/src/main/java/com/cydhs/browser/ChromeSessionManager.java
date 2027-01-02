package com.cydhs.browser;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.os.Process;
import android.text.InputType;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public class ChromeSessionManager {

    private static final String PREFS = "cydhs_session_v2";
    private static final String KEY_ACTIVE_PROFILE = "active_profile";
    private static final String KEY_PROFILES = "profiles_json";
    private static final String KEY_LAST_URL_PREFIX = "last_url_";
    private static final String KEY_TABS_PREFIX = "tabs_json_";
    private static final String KEY_ACTIVE_TAB_PREFIX = "active_tab_";
    private static final String KEY_UA_PREFIX = "ua_mode_";
    private static final long AUTO_FLUSH_MS = 12_000L;

    private static boolean suffixApplied = false;
    private static String activeSuffix = "default";
    private static long lastFlushMs = 0L;
    private static boolean autoFlushRunning = false;

    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());
    private static final Runnable AUTO_FLUSH_TASK = new Runnable() {
        @Override
        public void run() {
            if (!autoFlushRunning) return;
            flushCookiesQuietly();
            MAIN_HANDLER.postDelayed(this, AUTO_FLUSH_MS);
        }
    };

    // Panggil SEBELUM WebView / CookieManager / getDefaultUserAgent pertama kali disentuh!
    public static void initDataDirectory(Context ctx) {
        if (ctx == null || suffixApplied) return;
        String profile = getActiveProfile(ctx);
        activeSuffix = sanitizeProfile(profile);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                WebView.setDataDirectorySuffix("cydhs_" + activeSuffix);
            } catch (IllegalStateException ignored) {
                // WebView sudah aktif di proses ini
            }
        }
        suffixApplied = true;
        ensureKeepAliveService(ctx);
    }

    public static void applyPersistentChromeSettings(WebView webView, Context ctx) {
        if (webView == null || ctx == null) return;

        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            cm.setAcceptThirdPartyCookies(webView, true);
        }

        WebSettings ws = webView.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setJavaScriptCanOpenWindowsAutomatically(true);
        ws.setSupportMultipleWindows(true);
        ws.setDomStorageEnabled(true);
        ws.setDatabaseEnabled(true);
        ws.setCacheMode(WebSettings.LOAD_DEFAULT);
        ws.setUseWideViewPort(true);
        ws.setLoadWithOverviewMode(true);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            ws.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        }
        ws.setSaveFormData(true);

        String uaMode = getUaMode(ctx, getActiveProfile(ctx));
        String currentUa = ws.getUserAgentString();
        String targetUa = buildCleanChromeUa(currentUa, "desktop".equals(uaMode));
        if (targetUa != null && !targetUa.isEmpty()) {
            ws.setUserAgentString(targetUa);
        }

        ensureKeepAliveService(ctx);
        flushCookiesQuietly();
    }

    public static String buildCleanChromeUa(String baseUa, boolean desktop) {
        String ua = (baseUa == null) ? "" : baseUa;
        String chromeVer = "131.0.0.0";
        int idx = ua.indexOf("Chrome/");
        if (idx >= 0) {
            int start = idx + 7;
            int end = ua.indexOf(' ', start);
            String candidate = (end > start) ? ua.substring(start, end) : ua.substring(start);
            if (!candidate.trim().isEmpty()) {
                chromeVer = candidate.trim();
            }
        }
        if (desktop) {
            return "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/"
                    + chromeVer + " Safari/537.36";
        }
        String cleaned = ua.replace("; wv", "")
                .replace(" wv)", ")")
                .replaceAll("Version/[0-9.]+\\s*", "");
        if (!cleaned.startsWith("Mozilla/")) {
            return "Mozilla/5.0 (Linux; Android 14; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/"
                    + chromeVer + " Mobile Safari/537.36";
        }
        if (!cleaned.contains("Chrome/")) {
            cleaned = cleaned + " Chrome/" + chromeVer + " Mobile Safari/537.36";
        } else if (!cleaned.contains("Mobile")) {
            cleaned = cleaned.replace("Safari/", "Mobile Safari/");
        }
        return cleaned.replaceAll("\\s{2,}", " ").trim();
    }

    public static void ensureKeepAliveService(Context ctx) {
        try {
            Intent svc = new Intent(ctx.getApplicationContext(), SessionKeepAliveService.class);
            ctx.getApplicationContext().startService(svc);
        } catch (Throwable ignored) {}
    }

    public static void startAutoFlushLoop() {
        if (autoFlushRunning) return;
        autoFlushRunning = true;
        MAIN_HANDLER.removeCallbacks(AUTO_FLUSH_TASK);
        MAIN_HANDLER.postDelayed(AUTO_FLUSH_TASK, AUTO_FLUSH_MS);
    }

    public static void stopAutoFlushLoop() {
        autoFlushRunning = false;
        MAIN_HANDLER.removeCallbacks(AUTO_FLUSH_TASK);
        flushCookiesQuietly();
    }

    public static void flushCookiesQuietly() {
        try {
            CookieManager.getInstance().flush();
            lastFlushMs = System.currentTimeMillis();
        } catch (Throwable ignored) {}
    }

    public static boolean shouldStayInWebView(String url) {
        if (url == null) return false;
        String lower = url.toLowerCase(Locale.US);
        return lower.startsWith("https://") || lower.startsWith("http://");
    }

    public static boolean handleCreateWindowPopup(Activity act, WebView parent, Message resultMsg) {
        if (act == null || resultMsg == null || !(resultMsg.obj instanceof WebView.WebViewTransport)) {
            return false;
        }
        final WebView popup = new WebView(act);
        applyPersistentChromeSettings(popup, act);

        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(Color.parseColor("#0F172A"));

        TextView header = new TextView(act);
        header.setText("OAuth / Login Popup (Sesi Terhubung)");
        header.setTextColor(Color.parseColor("#E2E8F0"));
        header.setTextSize(13f);
        header.setTypeface(null, Typeface.BOLD);
        header.setPadding(dp(act, 14), dp(act, 10), dp(act, 14), dp(act, 8));
        box.addView(header);

        box.addView(popup, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(act, 480)));

        final AlertDialog[] holder = new AlertDialog[1];
        AlertDialog dialog = new AlertDialog.Builder(act)
                .setView(box)
                .setNegativeButton("Tutup", (d, w) -> flushCookiesQuietly())
                .create();
        holder[0] = dialog;

        popup.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest req) {
                Uri uri = req != null ? req.getUrl() : null;
                if (uri == null) return false;
                String s = uri.toString();
                if (shouldStayInWebView(s)) return false;
                return true;
            }

            @Override
            public void onPageFinished(WebView v, String url) {
                flushCookiesQuietly();
                if (url != null && !url.isEmpty()) {
                    header.setText(shortenHost(url) + " (Login Sesi)");
                }
            }
        });

        popup.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onCloseWindow(WebView window) {
                flushCookiesQuietly();
                if (holder[0] != null && holder[0].isShowing()) {
                    holder[0].dismiss();
                }
            }
        });

        dialog.setOnDismissListener(d -> {
            flushCookiesQuietly();
            try {
                popup.stopLoading();
                popup.destroy();
            } catch (Throwable ignored) {}
        });

        dialog.show();
        WebView.WebViewTransport transport = (WebView.WebViewTransport) resultMsg.obj;
        transport.setWebView(popup);
        resultMsg.sendToTarget();
        return true;
    }

    // ---- Manajemen Profil Multi-Akun ----
    public static String getActiveProfile(Context ctx) {
        String raw = prefs(ctx).getString(KEY_ACTIVE_PROFILE, "default");
        return sanitizeProfile(raw);
    }

    public static void setActiveProfile(Context ctx, String profileId) {
        String clean = sanitizeProfile(profileId);
        addProfileToList(ctx, clean);
        prefs(ctx).edit().putString(KEY_ACTIVE_PROFILE, clean).apply();
    }

    public static List<String> getProfiles(Context ctx) {
        Set<String> set = new LinkedHashSet<>();
        set.add("default");
        String raw = prefs(ctx).getString(KEY_PROFILES, "[]");
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                String p = sanitizeProfile(arr.optString(i, ""));
                if (!p.isEmpty()) set.add(p);
            }
        } catch (JSONException ignored) {}
        return new ArrayList<>(set);
    }

    private static void addProfileToList(Context ctx, String profileId) {
        String clean = sanitizeProfile(profileId);
        List<String> list = getProfiles(ctx);
        if (!list.contains(clean)) {
            list.add(clean);
        }
        JSONArray arr = new JSONArray();
        for (String s : list) arr.put(s);
        prefs(ctx).edit().putString(KEY_PROFILES, arr.toString()).apply();
    }

    public static boolean deleteCustomProfile(Context ctx, String profileId) {
        String clean = sanitizeProfile(profileId);
        if ("default".equals(clean) || clean.equals(getActiveProfile(ctx))) {
            return false;
        }
        List<String> list = getProfiles(ctx);
        list.remove(clean);
        JSONArray arr = new JSONArray();
        for (String s : list) arr.put(s);
        prefs(ctx).edit()
                .putString(KEY_PROFILES, arr.toString())
                .remove(KEY_LAST_URL_PREFIX + clean)
                .remove(KEY_TABS_PREFIX + clean)
                .remove(KEY_ACTIVE_TAB_PREFIX + clean)
                .remove(KEY_UA_PREFIX + clean)
                .apply();
        File dir = getProfileDataDir(ctx, clean);
        if (dir != null && dir.exists()) {
            deleteRecursive(dir);
        }
        return true;
    }

    public static String getUaMode(Context ctx, String profileId) {
        return prefs(ctx).getString(KEY_UA_PREFIX + sanitizeProfile(profileId), "mobile");
    }

    public static void toggleUaMode(Context ctx, WebView webView) {
        String p = getActiveProfile(ctx);
        String next = "desktop".equals(getUaMode(ctx, p)) ? "mobile" : "desktop";
        prefs(ctx).edit().putString(KEY_UA_PREFIX + p, next).apply();
        if (webView != null) {
            applyPersistentChromeSettings(webView, ctx);
            webView.reload();
        }
        Toast.makeText(ctx, "Mode browser: " + next.toUpperCase(Locale.US), Toast.LENGTH_SHORT).show();
    }

    public static void switchProfileAndRestart(Activity act, String targetProfile) {
        flushCookiesQuietly();
        setActiveProfile(act, targetProfile);
        Toast.makeText(act, "Pindah ke profil: " + sanitizeProfile(targetProfile), Toast.LENGTH_SHORT).show();
        Intent restart = new Intent(act, ProfileRestartActivity.class);
        restart.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        restart.putExtra("old_pid", Process.myPid());
        act.startActivity(restart);
        act.finishAffinity();
    }

    // ---- Simpan & Pulihkan URL / Tab per Profil ----
    public static void saveLastUrl(Context ctx, String url) {
        if (url == null) return;
        String t = url.trim();
        if (t.isEmpty() || t.startsWith("about:") || t.startsWith("data:") || t.startsWith("javascript:")) {
            return;
        }
        prefs(ctx).edit().putString(KEY_LAST_URL_PREFIX + getActiveProfile(ctx), t).apply();
    }

    public static String loadLastUrl(Context ctx, String fallback) {
        return prefs(ctx).getString(KEY_LAST_URL_PREFIX + getActiveProfile(ctx), fallback);
    }

    public static void saveTabs(Context ctx, List<String> urls, int activeIdx) {
        JSONArray arr = new JSONArray();
        if (urls != null) {
            for (String u : urls) {
                if (u != null && !u.trim().isEmpty()) arr.put(u.trim());
            }
        }
        String p = getActiveProfile(ctx);
        prefs(ctx).edit()
                .putString(KEY_TABS_PREFIX + p, arr.toString())
                .putInt(KEY_ACTIVE_TAB_PREFIX + p, Math.max(0, activeIdx))
                .apply();
    }

    public static List<String> loadTabs(Context ctx) {
        List<String> out = new ArrayList<>();
        String raw = prefs(ctx).getString(KEY_TABS_PREFIX + getActiveProfile(ctx), "[]");
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                String u = arr.optString(i, "");
                if (!u.isEmpty()) out.add(u);
            }
        } catch (JSONException ignored) {}
        return out;
    }

    public static int loadActiveTabIndex(Context ctx) {
        return prefs(ctx).getInt(KEY_ACTIVE_TAB_PREFIX + getActiveProfile(ctx), 0);
    }

    // ---- Dialog UI: Profile Switcher ----
    public static void showProfileSwitcher(Activity act) {
        String current = getActiveProfile(act);
        List<String> profiles = getProfiles(act);

        ScrollView scroll = new ScrollView(act);
        LinearLayout root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#0F172A"));
        root.setPadding(dp(act, 16), dp(act, 16), dp(act, 16), dp(act, 14));
        scroll.addView(root);

        TextView title = new TextView(act);
        title.setText("Profil Multi-Akun (Cookie Terpisah)");
        title.setTextColor(Color.parseColor("#F8FAFC"));
        title.setTextSize(16f);
        title.setTypeface(null, Typeface.BOLD);
        root.addView(title);

        TextView sub = new TextView(act);
        sub.setText("Tiap profil punya sesi login, cookie, dan localStorage sendiri seperti profil Chrome.");
        sub.setTextColor(Color.parseColor("#94A3B8"));
        sub.setTextSize(12f);
        sub.setPadding(0, dp(act, 4), 0, dp(act, 12));
        root.addView(sub);

        final AlertDialog[] holder = new AlertDialog[1];

        for (final String p : profiles) {
            boolean isActive = p.equals(current);
            LinearLayout row = new LinearLayout(act);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(act, 12), dp(act, 10), dp(act, 10), dp(act, 10));
            row.setBackground(roundedBg(isActive ? "#1E3A5F" : "#1E293B", dp(act, 10),
                    isActive ? "#38BDF8" : "#334155", dp(act, 1)));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.bottomMargin = dp(act, 8);
            row.setLayoutParams(rlp);

            LinearLayout textCol = new LinearLayout(act);
            textCol.setOrientation(LinearLayout.VERTICAL);
            TextView nameTv = new TextView(act);
            nameTv.setText(("default".equals(p) ? "Utama (default)" : p) + (isActive ? "  • AKTIF" : ""));
            nameTv.setTextColor(isActive ? Color.parseColor("#38BDF8") : Color.parseColor("#F8FAFC"));
            nameTv.setTextSize(14f);
            nameTv.setTypeface(null, Typeface.BOLD);
            textCol.addView(nameTv);

            String last = prefs(act).getString(KEY_LAST_URL_PREFIX + p, "Belum ada halaman terakhir");
            TextView urlTv = new TextView(act);
            urlTv.setText(shortenHost(last));
            urlTv.setTextColor(Color.parseColor("#94A3B8"));
            urlTv.setTextSize(11.5f);
            textCol.addView(urlTv);
            row.addView(textCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            if (!isActive) {
                Button useBtn = styledBtn(act, "Masuk", "#0284C7", v -> {
                    if (holder[0] != null) holder[0].dismiss();
                    switchProfileAndRestart(act, p);
                });
                row.addView(useBtn);

                if (!"default".equals(p)) {
                    Button delBtn = styledBtn(act, "Hapus", "#991B1B", v -> {
                        if (deleteCustomProfile(act, p)) {
                            Toast.makeText(act, "Profil dihapus: " + p, Toast.LENGTH_SHORT).show();
                            if (holder[0] != null) holder[0].dismiss();
                            showProfileSwitcher(act);
                        }
                    });
                    LinearLayout.LayoutParams dlp = (LinearLayout.LayoutParams) delBtn.getLayoutParams();
                    dlp.leftMargin = dp(act, 6);
                    row.addView(delBtn);
                }
            }
            root.addView(row);
        }

        final EditText input = new EditText(act);
        input.setHint("Nama profil baru (contoh: ig_kerja, tiktok_us)");
        input.setHintTextColor(Color.parseColor("#94A3B8"));
        input.setTextColor(Color.parseColor("#F8FAFC"));
        input.setTextSize(13.5f);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setSingleLine(true);
        input.setPadding(dp(act, 12), dp(act, 10), dp(act, 12), dp(act, 10));
        input.setBackground(roundedBg("#1E293B", dp(act, 10), "#475569", dp(act, 1)));
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ilp.topMargin = dp(act, 8);
        ilp.bottomMargin = dp(act, 8);
        root.addView(input, ilp);

        Button addBtn = styledBtn(act, "+ Buat & Masuk Profil Baru", "#0F766E", v -> {
            String raw = input.getText() != null ? input.getText().toString().trim() : "";
            if (raw.isEmpty()) {
                Toast.makeText(act, "Isi nama profil dulu", Toast.LENGTH_SHORT).show();
                return;
            }
            String clean = sanitizeProfile(raw);
            if (holder[0] != null) holder[0].dismiss();
            switchProfileAndRestart(act, clean);
        });
        root.addView(addBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        AlertDialog dialog = new AlertDialog.Builder(act)
                .setView(scroll)
                .setNegativeButton("Tutup", null)
                .create();
        holder[0] = dialog;
        dialog.show();
    }

    // ---- Dialog UI: Social Hub ----
    public static void showSocialHub(Activity act, WebView webView) {
        final String[][] sites = {
                {"Instagram", "https://www.instagram.com/"},
                {"TikTok", "https://www.tiktok.com/"},
                {"Facebook", "https://m.facebook.com/"},
                {"X / Twitter", "https://x.com/"},
                {"YouTube", "https://m.youtube.com/"},
                {"Threads", "https://www.threads.net/"},
                {"Telegram Web", "https://web.telegram.org/k/"},
                {"Discord", "https://discord.com/app"},
                {"Google Account", "https://myaccount.google.com/"}
        };

        ScrollView scroll = new ScrollView(act);
        LinearLayout root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#0F172A"));
        root.setPadding(dp(act, 16), dp(act, 16), dp(act, 16), dp(act, 14));
        scroll.addView(root);

        TextView title = new TextView(act);
        title.setText("Social Hub • Profil: " + getActiveProfile(act));
        title.setTextColor(Color.parseColor("#F8FAFC"));
        title.setTextSize(15.5f);
        title.setTypeface(null, Typeface.BOLD);
        title.setPadding(0, 0, 0, dp(act, 10));
        root.addView(title);

        final AlertDialog[] holder = new AlertDialog[1];
        for (final String[] item : sites) {
            Button b = styledBtn(act, item[0] + "  →", "#1E293B", v -> {
                if (webView != null) {
                    applyPersistentChromeSettings(webView, act);
                    webView.loadUrl(item[1]);
                }
                if (holder[0] != null) holder[0].dismiss();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(act, 6);
            root.addView(b, lp);
        }

        LinearLayout tools = new LinearLayout(act);
        tools.setOrientation(LinearLayout.HORIZONTAL);
        tools.setPadding(0, dp(act, 8), 0, 0);

        Button pBtn = styledBtn(act, "Profil", "#0284C7", v -> {
            if (holder[0] != null) holder[0].dismiss();
            showProfileSwitcher(act);
        });
        Button dBtn = styledBtn(act, "Diagnostik", "#6D28D9", v -> {
            if (holder[0] != null) holder[0].dismiss();
            showDiagnosticsDialog(act, webView);
        });
        Button uaBtn = styledBtn(act, "UA", "#0F766E", v -> {
            toggleUaMode(act, webView);
            if (holder[0] != null) holder[0].dismiss();
        });
        tools.addView(pBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams m2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        m2.leftMargin = dp(act, 6);
        m2.rightMargin = dp(act, 6);
        tools.addView(dBtn, m2);
        tools.addView(uaBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(tools);

        AlertDialog dialog = new AlertDialog.Builder(act)
                .setView(scroll)
                .setNegativeButton("Tutup", null)
                .create();
        holder[0] = dialog;
        dialog.show();
    }

    // ---- Dialog UI: Diagnostik Sesi ----
    public static void showDiagnosticsDialog(Activity act, WebView webView) {
        String profile = getActiveProfile(act);
        CookieManager cm = CookieManager.getInstance();
        boolean acceptCookie = cm.acceptCookie();
        boolean thirdParty = (webView != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP)
                && cm.acceptThirdPartyCookies(webView);
        boolean domStorage = webView != null && webView.getSettings().getDomStorageEnabled();
        String ua = webView != null ? webView.getSettings().getUserAgentString() : "-";
        boolean cleanUa = ua != null && !ua.contains("; wv") && !ua.contains(" wv)");
        String curUrl = webView != null ? webView.getUrl() : null;
        int cookieKeys = countCookieKeys(curUrl);
        File pDir = getProfileDataDir(act, profile);
        long dirKb = pDir != null && pDir.exists() ? dirSizeBytes(pDir) / 1024L : 0L;
        String flushTime = lastFlushMs > 0
                ? new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date(lastFlushMs))
                : "Belum pernah";

        final TextView infoTv = new TextView(act);
        infoTv.setTextColor(Color.parseColor("#E2E8F0"));
        infoTv.setTextSize(12.5f);
        infoTv.setPadding(dp(act, 16), dp(act, 14), dp(act, 16), dp(act, 12));
        infoTv.setBackgroundColor(Color.parseColor("#0F172A"));
        infoTv.setText(
                "Profil aktif: " + profile + "\n" +
                "Data dir suffix: cydhs_" + activeSuffix + " (" + dirKb + " KB)\n" +
                "Cookie aktif: " + (acceptCookie ? "ON" : "OFF") + "\n" +
                "3rd-Party Cookie (SSO): " + (thirdParty ? "ON" : "OFF") + "\n" +
                "DOM Storage / localStorage: " + (domStorage ? "ON" : "OFF") + "\n" +
                "User-Agent: " + (cleanUa ? "CLEAN Chrome UA" : "WARNING (masih ada wv)") + "\n" +
                "Jumlah cookie key situs ini: " + cookieKeys + "\n" +
                "Flush cookie terakhir: " + flushTime + "\n" +
                "Last URL: " + loadLastUrl(act, "-")
        );

        ScrollView sv = new ScrollView(act);
        sv.addView(infoTv);

        new AlertDialog.Builder(act)
                .setTitle("Diagnostik Sesi Sosmed")
                .setView(sv)
                .setPositiveButton("Flush Sekarang", (d, w) -> {
                    flushCookiesQuietly();
                    Toast.makeText(act, "Cookie & storage di-flush ke disk", Toast.LENGTH_SHORT).show();
                })
                .setNeutralButton("Ganti Profil", (d, w) -> showProfileSwitcher(act))
                .setNegativeButton("Tutup", null)
                .show();
    }

    private static int countCookieKeys(String url) {
        if (url == null || !shouldStayInWebView(url)) return 0;
        try {
            String raw = CookieManager.getInstance().getCookie(url);
            if (raw == null || raw.trim().isEmpty()) return 0;
            String[] parts = raw.split(";");
            int c = 0;
            for (String p : parts) if (p.contains("=")) c++;
            return c;
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private static File getProfileDataDir(Context ctx, String profile) {
        try {
            File base = ctx.getDataDir();
            if (base == null) return null;
            return new File(base, "app_webview_cydhs_" + sanitizeProfile(profile));
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static long dirSizeBytes(File f) {
        if (f == null || !f.exists()) return 0L;
        if (f.isFile()) return f.length();
        long sum = 0L;
        File[] children = f.listFiles();
        if (children != null) {
            for (File c : children) sum += dirSizeBytes(c);
        }
        return sum;
    }

    private static void deleteRecursive(File f) {
        if (f == null || !f.exists()) return;
        File[] children = f.listFiles();
        if (children != null) {
            for (File c : children) deleteRecursive(c);
        }
        f.delete();
    }

    private static String shortenHost(String url) {
        if (url == null || url.isEmpty()) return "-";
        try {
            Uri u = Uri.parse(url);
            String host = u.getHost();
            return (host != null && !host.isEmpty()) ? host : url;
        } catch (Throwable ignored) {
            return url;
        }
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static String sanitizeProfile(String raw) {
        if (raw == null) return "default";
        String s = raw.trim().toLowerCase(Locale.US).replaceAll("[^a-z0-9_-]", "_");
        s = s.replaceAll("_+", "_");
        if (s.startsWith("_")) s = s.substring(1);
        if (s.endsWith("_")) s = s.substring(0, s.length() - 1);
        if (s.length() > 40) s = s.substring(0, 40);
        return s.isEmpty() ? "default" : s;
    }

    public interface WebViewSupplier {
        WebView get();
    }

    public static void attachFloatingSessionButton(final Activity act, final WebViewSupplier supplier) {
        if (act == null || supplier == null) return;
        act.getWindow().getDecorView().post(() -> {
            if (act.isFinishing() || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR1 && act.isDestroyed())) {
                return;
            }
            View content = act.findViewById(android.R.id.content);
            if (!(content instanceof FrameLayout)) return;
            final FrameLayout root = (FrameLayout) content;
            if (root.findViewWithTag("cydhs_session_pill") != null) return;

            TextView pill = new TextView(act);
            pill.setTag("cydhs_session_pill");
            pill.setText("Sesi");
            pill.setTextColor(Color.parseColor("#F8FAFC"));
            pill.setTextSize(11f);
            pill.setTypeface(null, Typeface.BOLD);
            pill.setGravity(Gravity.CENTER);
            pill.setPadding(dp(act, 10), dp(act, 6), dp(act, 10), dp(act, 6));
            pill.setBackground(roundedBg("#E60F172A", dp(act, 18), "#38BDF8", dp(act, 1)));
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                pill.setElevation(dp(act, 6));
            }

            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.END | Gravity.CENTER_VERTICAL
            );
            lp.rightMargin = dp(act, 6);

            pill.setOnTouchListener(new View.OnTouchListener() {
                private float dX, dY, startX, startY;
                private boolean moved;

                @Override
                public boolean onTouch(View v, MotionEvent ev) {
                    int action = ev.getActionMasked();
                    if (action == MotionEvent.ACTION_DOWN) {
                        dX = v.getX() - ev.getRawX();
                        dY = v.getY() - ev.getRawY();
                        startX = ev.getRawX();
                        startY = ev.getRawY();
                        moved = false;
                        return true;
                    } else if (action == MotionEvent.ACTION_MOVE) {
                        if (Math.hypot(ev.getRawX() - startX, ev.getRawY() - startY) > dp(act, 6)) {
                            moved = true;
                        }
                        if (moved) {
                            float maxX = Math.max(0f, root.getWidth() - v.getWidth());
                            float maxY = Math.max(0f, root.getHeight() - v.getHeight());
                            v.setX(Math.max(0f, Math.min(maxX, ev.getRawX() + dX)));
                            v.setY(Math.max(0f, Math.min(maxY, ev.getRawY() + dY)));
                        }
                        return true;
                    } else if (action == MotionEvent.ACTION_UP) {
                        if (!moved) {
                            showSocialHub(act, supplier.get());
                        }
                        return true;
                    }
                    return false;
                }
            });
            root.addView(pill, lp);
        });
    }

    private static Button styledBtn(Context ctx, String txt, String bgHex, View.OnClickListener l) {
        Button b = new Button(ctx);
        b.setText(txt);
        b.setAllCaps(false);
        b.setTextColor(Color.parseColor("#F8FAFC"));
        b.setTextSize(12.5f);
        b.setPadding(dp(ctx, 12), dp(ctx, 8), dp(ctx, 12), dp(ctx, 8));
        b.setBackground(roundedBg(bgHex, dp(ctx, 8), "#334155", dp(ctx, 1)));
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        b.setLayoutParams(lp);
        return b;
    }

    private static GradientDrawable roundedBg(String fillHex, int radiusPx, String strokeHex, int strokePx) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor(fillHex));
        gd.setCornerRadius(radiusPx);
        if (strokePx > 0) gd.setStroke(strokePx, Color.parseColor(strokeHex));
        return gd;
    }

    private static int dp(Context ctx, int v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }
}
