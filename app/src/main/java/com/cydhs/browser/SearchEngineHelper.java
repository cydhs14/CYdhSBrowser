package com.cydhs.browser;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.webkit.WebView;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

public class SearchEngineHelper {

    private static final String PREF = "cydhs_search_v6";
    private static final String KEY_ENGINE = "default_engine";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final AtomicInteger SEQ = new AtomicInteger(0);
    private static Runnable pendingFetch = null;

    public static final String[] ENGINE_KEYS = {"google", "youtube", "bing", "brave", "wikipedia", "ddg"};
    public static final String[] ENGINE_LABELS = {
            "Google Search (Default)", "YouTube", "Bing", "Brave Search", "Wikipedia ID", "DuckDuckGo (Opsional)"
    };
    public static final String[] ENGINE_URLS = {
            "https://www.google.com/search?q=",
            "https://www.youtube.com/results?search_query=",
            "https://www.bing.com/search?q=",
            "https://search.brave.com/search?q=",
            "https://id.wikipedia.org/w/index.php?search=",
            "https://duckduckgo.com/?q="
    };
    public static final String[] ENGINE_HOMES = {
            "https://www.google.com/",
            "https://www.youtube.com/",
            "https://www.bing.com/",
            "https://search.brave.com/",
            "https://id.wikipedia.org/",
            "https://duckduckgo.com/"
    };

    public static String getEngineKey(Context ctx) {
        if (ctx == null) return "google";
        return ctx.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE)
                .getString(KEY_ENGINE, "google");
    }

    public static int getEngineIndex(Context ctx) {
        String k = getEngineKey(ctx);
        for (int i = 0; i < ENGINE_KEYS.length; i++) {
            if (ENGINE_KEYS[i].equals(k)) return i;
        }
        return 0;
    }

    public static String getHomeUrl(Context ctx) {
        return ENGINE_HOMES[getEngineIndex(ctx)];
    }

    public static String getEngineLabel(Context ctx) {
        return ENGINE_LABELS[getEngineIndex(ctx)];
    }

    public static String resolveInput(Context ctx, String raw) {
        if (raw == null) return getHomeUrl(ctx);
        String s = raw.trim();
        if (s.isEmpty()) return getHomeUrl(ctx);
        String lower = s.toLowerCase(Locale.ROOT);
        if (lower.equals("about:home")) return getHomeUrl(ctx);
        if (lower.startsWith("http://") || lower.startsWith("https://")
                || lower.startsWith("about:") || lower.startsWith("file://")
                || lower.startsWith("javascript:")) {
            return s;
        }
        int sp = s.indexOf(' ');
        if (sp > 0) {
            String bang = s.substring(0, sp).toLowerCase(Locale.ROOT);
            String q = s.substring(sp + 1).trim();
            if (!q.isEmpty()) {
                String enc = Uri.encode(q);
                switch (bang) {
                    case "g": case "!g": return "https://www.google.com/search?q=" + enc;
                    case "yt": case "!yt": return "https://www.youtube.com/results?search_query=" + enc;
                    case "x": case "!x": return "https://x.com/search?q=" + enc;
                    case "ig": case "!ig": return "https://www.google.com/search?q=" + Uri.encode("site:instagram.com " + q);
                    case "tt": case "!tt": return "https://www.tiktok.com/search?q=" + enc;
                    case "rd": case "!rd": return "https://www.reddit.com/search/?q=" + enc;
                    case "gh": case "!gh": return "https://github.com/search?q=" + enc;
                    case "w": case "!w": return "https://id.wikipedia.org/w/index.php?search=" + enc;
                    case "tr": case "!tr": return "https://translate.google.com/?sl=auto&tl=id&text=" + enc;
                }
            }
        }
        if (!s.contains(" ") && (lower.startsWith("localhost") || s.matches("^[a-zA-Z0-9-]+(\\.[a-zA-Z0-9-]+)+(:\\d+)?(/.*)?$"))) {
            boolean isLocal = lower.startsWith("localhost") || s.matches("^\\d{1,3}(\\.\\d{1,3}){3}(:\\d+)?(/.*)?$");
            return (isLocal ? "http://" : "https://") + s;
        }
        return ENGINE_URLS[getEngineIndex(ctx)] + Uri.encode(s);
    }

    public static void showSearchDialog(Activity act, WebView wv) {
        LinearLayout root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#F8FAFC"));
        root.setPadding(dp(act, 12), dp(act, 10), dp(act, 12), dp(act, 8));

        EditText et = new EditText(act);
        et.setHint("Cari di " + getEngineLabel(act) + " atau ketik URL / yt / x...");
        et.setHintTextColor(Color.parseColor("#64748B"));
        et.setTextColor(Color.parseColor("#0F172A"));
        et.setTextSize(14f);
        et.setSingleLine(true);
        et.setBackground(pill("#FFFFFF", "#94A3B8", dp(act, 12)));
        et.setPadding(dp(act, 12), dp(act, 10), dp(act, 12), dp(act, 10));
        et.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        root.addView(et);

        HorizontalScrollView hsv = new HorizontalScrollView(act);
        hsv.setHorizontalScrollBarEnabled(false);
        LinearLayout bangs = new LinearLayout(act);
        bangs.setOrientation(LinearLayout.HORIZONTAL);
        bangs.setPadding(0, dp(act, 8), 0, dp(act, 6));
        String[][] presets = {
                {"yt ", "YouTube"}, {"x ", "X"}, {"gh ", "GitHub"},
                {"tt ", "TikTok"}, {"rd ", "Reddit"}, {"w ", "Wiki"}, {"tr ", "Translate"}
        };
        for (String[] pr : presets) {
            final String prefix = pr[0];
            Button b = new Button(act);
            b.setText(pr[1]);
            b.setAllCaps(false);
            b.setTextSize(11f);
            b.setTextColor(Color.WHITE);
            b.setMinWidth(0); b.setMinimumWidth(0);
            b.setMinHeight(0); b.setMinimumHeight(0);
            b.setBackground(pill("#0284C7", null, dp(act, 16)));
            b.setPadding(dp(act, 10), dp(act, 4), dp(act, 10), dp(act, 4));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(act, 28));
            lp.setMargins(0, 0, dp(act, 6), 0);
            b.setLayoutParams(lp);
            b.setOnClickListener(v -> {
                String cur = et.getText() != null ? et.getText().toString() : "";
                et.setText(prefix + cur.replaceFirst("^(g|yt|x|ig|tt|rd|gh|w|tr)\\s+", ""));
                et.setSelection(et.getText().length());
            });
            bangs.addView(b);
        }
        hsv.addView(bangs);
        root.addView(hsv);

        ScrollView sv = new ScrollView(act);
        LinearLayout sugBox = new LinearLayout(act);
        sugBox.setOrientation(LinearLayout.VERTICAL);
        sv.addView(sugBox);
        root.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(act, 220)));

        final AlertDialog[] holder = new AlertDialog[1];
        Runnable submit = () -> {
            String raw = et.getText() != null ? et.getText().toString() : "";
            String target = resolveInput(act, raw);
            if (wv != null) wv.loadUrl(target);
            if (holder[0] != null) holder[0].dismiss();
        };

        et.setOnEditorActionListener((v, actionId, event) -> {
            if (event != null && event.getAction() != android.view.KeyEvent.ACTION_DOWN) return true;
            submit.run();
            return true;
        });

        et.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int st, int c, int a) {}
            @Override public void onTextChanged(CharSequence s, int st, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                if (pendingFetch != null) MAIN.removeCallbacks(pendingFetch);
                final String q = s != null ? s.toString().trim() : "";
                final int mySeq = SEQ.incrementAndGet();
                if (q.length() < 2 || q.startsWith("http://") || q.startsWith("https://")) {
                    sugBox.removeAllViews();
                    return;
                }
                pendingFetch = () -> fetchSuggestions(act, q, mySeq, sugBox, wv, holder);
                MAIN.postDelayed(pendingFetch, 260);
            }
        });

        holder[0] = new AlertDialog.Builder(act)
                .setTitle("🔍 Cari Cepat • " + ENGINE_LABELS[getEngineIndex(act)])
                .setView(root)
                .setPositiveButton("Cari", (d, w) -> submit.run())
                .setNeutralButton("Ganti Engine", (d, w) -> showEnginePicker(act, wv))
                .setNegativeButton("Tutup", null)
                .create();
        holder[0].show();
        et.requestFocus();
    }

    public static void showEnginePicker(Activity act, WebView wv) {
        int cur = getEngineIndex(act);
        new AlertDialog.Builder(act)
                .setTitle("Pilih Default Search Engine")
                .setSingleChoiceItems(ENGINE_LABELS, cur, (d, idx) -> {
                    SharedPreferences sp = act.getSharedPreferences(PREF, Context.MODE_PRIVATE);
                    sp.edit().putString(KEY_ENGINE, ENGINE_KEYS[idx]).apply();
                    Toast.makeText(act, "Default search: " + ENGINE_LABELS[idx], Toast.LENGTH_SHORT).show();
                    d.dismiss();
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    private static void fetchSuggestions(Activity act, String q, int mySeq, LinearLayout sugBox,
                                         WebView wv, AlertDialog[] holder) {
        new Thread(() -> {
            HttpURLConnection conn = null;
            final List<String> results = new ArrayList<>();
            try {
                String cleanQ = q.replaceFirst("^(g|yt|x|ig|tt|rd|gh|w|tr)\\s+", "");
                String url = "https://suggestqueries.google.com/complete/search?client=firefox&hl=id&q=" + Uri.encode(cleanQ);
                conn = (HttpURLConnection) new URL(url).openConnection();
                conn.setConnectTimeout(4500);
                conn.setReadTimeout(4500);
                conn.setRequestProperty("User-Agent", "Mozilla/5.0");
                if (conn.getResponseCode() == 200) {
                    String body = readStream(conn.getInputStream());
                    JSONArray arr = new JSONArray(body).optJSONArray(1);
                    if (arr != null) {
                        for (int i = 0; i < Math.min(8, arr.length()); i++) {
                            String item = arr.optString(i, "").trim();
                            if (!TextUtils.isEmpty(item)) results.add(item);
                        }
                    }
                }
            } catch (Throwable ignored) {
            } finally {
                if (conn != null) conn.disconnect();
            }
            MAIN.post(() -> {
                if (SEQ.get() != mySeq) return;
                sugBox.removeAllViews();
                for (String s : results) {
                    final String item = s;
                    TextView tv = new TextView(act);
                    tv.setText("🔎  " + item);
                    tv.setTextColor(Color.parseColor("#0F172A"));
                    tv.setTextSize(13.5f);
                    tv.setGravity(Gravity.CENTER_VERTICAL);
                    tv.setPadding(dp(act, 10), dp(act, 10), dp(act, 10), dp(act, 10));
                    tv.setBackgroundColor(Color.WHITE);
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    lp.setMargins(0, 0, 0, dp(act, 2));
                    tv.setLayoutParams(lp);
                    tv.setOnClickListener(v -> {
                        if (wv != null) wv.loadUrl(resolveInput(act, item));
                        if (holder[0] != null) holder[0].dismiss();
                    });
                    sugBox.addView(tv);
                }
            });
        }).start();
    }

    private static String readStream(InputStream is) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = is.read(buf)) != -1) bos.write(buf, 0, n);
        return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }

    private static GradientDrawable pill(String fill, String stroke, int radPx) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor(fill));
        gd.setCornerRadius(radPx);
        if (stroke != null) gd.setStroke(2, Color.parseColor(stroke));
        return gd;
    }

    private static int dp(Context ctx, int v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }
}
