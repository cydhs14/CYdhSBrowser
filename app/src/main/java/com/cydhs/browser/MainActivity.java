package com.cydhs.browser;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public class MainActivity extends AppCompatActivity {
    private static final String PREFS = "cydhs_browser_prefs";
    private static final String PROXY_ORIGIN = "http://127.0.0.1:8787";
    private static final String PROXY_BASE = PROXY_ORIGIN + "/fetch";
    private static final int MAX_TABS = 6;

    private static final class TabItem {
        String title;
        String url;
        TabItem(String title, String url) {
            this.title = title;
            this.url = url;
        }
    }

    private final List<TabItem> tabs = new ArrayList<>();
    private final List<String> history = new ArrayList<>();
    private final List<String> bookmarks = new ArrayList<>();

    private int activeTab = 0;
    private boolean isLoading = false;

    private WebView webView;
    private EditText urlInput;
    private ProgressBar progressBar;
    private TextView secBadge;
    private TextView proxyBadge;
    private TextView tabCountBtn;
    private Button reloadBtn;
    private LinearLayout quickBar;

    private static final String HOME_HTML =
        "<!doctype html><html><head><meta name='viewport' content='width=device-width,initial-scale=1'>" +
        "<style>" +
        "*{box-sizing:border-box}" +
        "body{margin:0;padding:20px 16px 36px;background:linear-gradient(180deg,#0D1627 0%,#090D16 55%);color:#E2E8F0;font-family:sans-serif}" +
        ".top{display:flex;justify-content:space-between;align-items:center;margin-bottom:18px}" +
        ".logo{font-size:22px;font-weight:800;color:#F8FAFC;letter-spacing:.3px}.logo span{color:#38BDF8}" +
        ".pill{font-size:11px;padding:4px 10px;border-radius:999px;background:#111C30;border:1px solid #1E293B;color:#94A3B8}" +
        ".search{background:#111827;border:1px solid #243247;border-radius:999px;padding:12px 16px;color:#94A3B8;font-size:13px;margin-bottom:20px}" +
        ".grid{display:grid;grid-template-columns:repeat(3,1fr);gap:10px}" +
        ".tile{display:flex;flex-direction:column;align-items:center;text-decoration:none;background:#111827;border:1px solid #1E293B;border-radius:14px;padding:14px 8px;color:#F8FAFC}" +
        ".dot{width:38px;height:38px;border-radius:12px;display:flex;align-items:center;justify-content:center;font-weight:800;font-size:14px;margin-bottom:8px;background:#17253B;color:#38BDF8}" +
        ".lbl{font-size:11px;text-align:center;color:#CBD5E1}" +
        "</style></head><body>" +
        "<div class='top'><div class='logo'>CYdhS<span>Chrome</span></div><div class='pill'>Assemblium :8787</div></div>" +
        "<div class='search'>Ketuk address bar di bawah untuk cari atau buka URL</div>" +
        "<div class='grid'>" +
        "<a class='tile' href='https://react.dev'><div class='dot'>R</div><div class='lbl'>React</div></a>" +
        "<a class='tile' href='https://github.com/cydhs14/CYdhSBrowser'><div class='dot'>GH</div><div class='lbl'>Repo</div></a>" +
        "<a class='tile' href='https://duckduckgo.com'><div class='dot'>DDG</div><div class='lbl'>Search</div></a>" +
        "<a class='tile' href='https://news.ycombinator.com'><div class='dot'>HN</div><div class='lbl'>HackerNews</div></a>" +
        "<a class='tile' href='https://developer.mozilla.org'><div class='dot'>MDN</div><div class='lbl'>MDN</div></a>" +
        "<a class='tile' href='https://example.com'><div class='dot'>EX</div><div class='lbl'>Example</div></a>" +
        "</div></body></html>";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        loadPrefs();

        if (tabs.isEmpty()) {
            tabs.add(new TabItem("New Tab", "about:home"));
        }

        try {
            LinearLayout root = new LinearLayout(this);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setBackgroundColor(Color.parseColor("#090D16"));

            // Chrome-like top omnibox bar
            LinearLayout omnibox = new LinearLayout(this);
            omnibox.setOrientation(LinearLayout.HORIZONTAL);
            omnibox.setGravity(Gravity.CENTER_VERTICAL);
            omnibox.setBackgroundColor(Color.parseColor("#0F172A"));
            omnibox.setPadding(dp(10), dp(8), dp(8), dp(8));

            secBadge = new TextView(this);
            secBadge.setText("HOME");
            secBadge.setTextColor(Color.parseColor("#38BDF8"));
            secBadge.setTextSize(10f);
            secBadge.setTypeface(null, Typeface.BOLD);
            secBadge.setPadding(dp(8), dp(5), dp(8), dp(5));
            secBadge.setBackground(roundBg("#111C30", "#1E293B", 99));

            LinearLayout fieldWrap = new LinearLayout(this);
            fieldWrap.setOrientation(LinearLayout.HORIZONTAL);
            fieldWrap.setGravity(Gravity.CENTER_VERTICAL);
            fieldWrap.setBackground(roundBg("#111827", "#243247", 99));
            fieldWrap.setPadding(dp(10), 0, dp(4), 0);
            LinearLayout.LayoutParams fwLp = new LinearLayout.LayoutParams(0, dp(40), 1f);
            fwLp.setMargins(dp(6), 0, dp(6), 0);
            fieldWrap.setLayoutParams(fwLp);

            urlInput = new EditText(this);
            urlInput.setHint("Cari atau ketik URL");
            urlInput.setHintTextColor(Color.parseColor("#64748B"));
            urlInput.setTextColor(Color.parseColor("#F8FAFC"));
            urlInput.setTextSize(13f);
            urlInput.setSingleLine(true);
            urlInput.setBackgroundColor(Color.TRANSPARENT);
            urlInput.setImeOptions(EditorInfo.IME_ACTION_GO);
            urlInput.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
            urlInput.setOnEditorActionListener((v, actionId, event) -> {
                if (actionId == EditorInfo.IME_ACTION_GO ||
                    (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER && event.getAction() == KeyEvent.ACTION_DOWN)) {
                    navigate("web");
                    return true;
                }
                return false;
            });

            Button clearBtn = new Button(this);
            clearBtn.setText("×");
            clearBtn.setTextColor(Color.parseColor("#94A3B8"));
            clearBtn.setTextSize(16f);
            clearBtn.setBackgroundColor(Color.TRANSPARENT);
            clearBtn.setMinimumWidth(0);
            clearBtn.setPadding(dp(8), 0, dp(8), 0);
            clearBtn.setOnClickListener(v -> {
                if (urlInput != null) {
                    urlInput.setText("");
                    urlInput.requestFocus();
                }
            });

            reloadBtn = new Button(this);
            reloadBtn.setText("↻");
            reloadBtn.setTextColor(Color.parseColor("#E2E8F0"));
            reloadBtn.setTextSize(15f);
            reloadBtn.setBackgroundColor(Color.TRANSPARENT);
            reloadBtn.setMinimumWidth(0);
            reloadBtn.setPadding(dp(8), 0, dp(8), 0);
            reloadBtn.setOnClickListener(v -> {
                if (isLoading && webView != null) webView.stopLoading();
                else if (webView != null) webView.reload();
            });

            fieldWrap.addView(urlInput);
            fieldWrap.addView(clearBtn);
            fieldWrap.addView(reloadBtn);

            tabCountBtn = new TextView(this);
            tabCountBtn.setText("1");
            tabCountBtn.setGravity(Gravity.CENTER);
            tabCountBtn.setTextColor(Color.parseColor("#F8FAFC"));
            tabCountBtn.setTextSize(11f);
            tabCountBtn.setTypeface(null, Typeface.BOLD);
            tabCountBtn.setBackground(roundBg("#111827", "#38BDF8", 6));
            LinearLayout.LayoutParams tcLp = new LinearLayout.LayoutParams(dp(26), dp(26));
            tcLp.setMargins(0, 0, dp(4), 0);
            tabCountBtn.setLayoutParams(tcLp);
            tabCountBtn.setOnClickListener(v -> showTabDialog());

            Button menuBtn = new Button(this);
            menuBtn.setText("⋮");
            menuBtn.setTextColor(Color.parseColor("#E2E8F0"));
            menuBtn.setTextSize(16f);
            menuBtn.setBackgroundColor(Color.TRANSPARENT);
            menuBtn.setMinimumWidth(0);
            menuBtn.setPadding(dp(6), 0, dp(4), 0);
            menuBtn.setOnClickListener(v -> showMenuDialog());

            omnibox.addView(secBadge);
            omnibox.addView(fieldWrap);
            omnibox.addView(tabCountBtn);
            omnibox.addView(menuBtn);

            // Thin Chrome-style progress bar
            progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            progressBar.setMax(100);
            progressBar.setVisibility(View.INVISIBLE);

            // Compact quick strip: Assemblium + proxy status
            HorizontalScrollView quickScroll = new HorizontalScrollView(this);
            quickScroll.setHorizontalScrollBarEnabled(false);
            quickScroll.setBackgroundColor(Color.parseColor("#0B1120"));
            quickScroll.setPadding(dp(8), dp(4), dp(8), dp(4));
            quickBar = new LinearLayout(this);
            quickBar.setOrientation(LinearLayout.HORIZONTAL);

            proxyBadge = new TextView(this);
            proxyBadge.setText("ASM:?");
            proxyBadge.setTextColor(Color.parseColor("#94A3B8"));
            proxyBadge.setTextSize(10f);
            proxyBadge.setTypeface(null, Typeface.BOLD);
            proxyBadge.setPadding(dp(8), dp(5), dp(8), dp(5));
            proxyBadge.setBackground(roundBg("#111827", "#1E293B", 99));
            proxyBadge.setOnClickListener(v -> checkProxyAsync());

            quickBar.addView(proxyBadge);
            quickBar.addView(makeChip("MD", "#0284C7", "#FFFFFF", v -> navigate("md")));
            quickBar.addView(makeChip("JSON", "#4F46E5", "#FFFFFF", v -> navigate("json")));
            quickBar.addView(makeChip("LINKS", "#0F766E", "#FFFFFF", v -> navigate("links")));
            quickBar.addView(makeChip("BOOKMARKS", "#111827", "#CBD5E1", v -> showBookmarksDialog()));
            quickScroll.addView(quickBar);

            // WebView
            webView = new WebView(this);
            webView.setBackgroundColor(Color.parseColor("#090D16"));
            CookieManager.getInstance().setAcceptCookie(true);
            CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true);

            WebSettings ws = webView.getSettings();
            ws.setJavaScriptEnabled(true);
            ws.setDomStorageEnabled(true);
            ws.setUseWideViewPort(true);
            ws.setLoadWithOverviewMode(true);
            ws.setBuiltInZoomControls(true);
            ws.setDisplayZoomControls(false);
            ws.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);

            webView.setDownloadListener((url, userAgent, contentDisposition, mimetype, contentLength) -> {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
                } catch (Exception e) {
                    Toast.makeText(this, "Gagal membuka unduhan", Toast.LENGTH_SHORT).show();
                }
            });

            webView.setWebViewClient(new WebViewClient() {
                @Override
                public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                    Uri u = request.getUrl();
                    if (u == null) return false;
                    String scheme = u.getScheme();
                    if ("http".equals(scheme) || "https".equals(scheme)) return false;
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW, u));
                        return true;
                    } catch (Exception ignored) {
                        return false;
                    }
                }

                @Override
                public void onPageStarted(WebView view, String url, Bitmap favicon) {
                    isLoading = true;
                    if (reloadBtn != null) reloadBtn.setText("×");
                    updateSecurityBadge(url);
                }

                @Override
                public void onPageFinished(WebView view, String url) {
                    isLoading = false;
                    if (reloadBtn != null) reloadBtn.setText("↻");
                    if (url != null && !url.contains("cydhs.local") && !url.startsWith("data:")) {
                        if (!url.startsWith(PROXY_BASE)) {
                            TabItem cur = tabs.get(activeTab);
                            cur.url = url;
                            if (!TextUtils.isEmpty(view.getTitle())) cur.title = view.getTitle();
                            if (urlInput != null) urlInput.setText(url);
                            addHistory(url);
                        }
                    }
                    updateSecurityBadge(url);
                }
            });

            webView.setWebChromeClient(new WebChromeClient() {
                @Override
                public void onProgressChanged(WebView view, int newProgress) {
                    if (progressBar == null) return;
                    if (newProgress < 100) {
                        progressBar.setVisibility(View.VISIBLE);
                        progressBar.setProgress(newProgress);
                    } else {
                        progressBar.setVisibility(View.INVISIBLE);
                    }
                }

                @Override
                public void onReceivedTitle(WebView view, String title) {
                    if (!TextUtils.isEmpty(title) && activeTab >= 0 && activeTab < tabs.size()) {
                        tabs.get(activeTab).title = title;
                    }
                }
            });

            // Compact bottom nav bar
            LinearLayout bottomNav = new LinearLayout(this);
            bottomNav.setOrientation(LinearLayout.HORIZONTAL);
            bottomNav.setGravity(Gravity.CENTER);
            bottomNav.setBackgroundColor(Color.parseColor("#0B1120"));
            bottomNav.setPadding(dp(8), dp(6), dp(8), dp(8));

            bottomNav.addView(makeNavBtn("←", v -> { if (webView != null && webView.canGoBack()) webView.goBack(); }));
            bottomNav.addView(makeNavBtn("→", v -> { if (webView != null && webView.canGoForward()) webView.goForward(); }));
            bottomNav.addView(makeNavBtn("⌂", v -> openTabUrl("about:home")));
            bottomNav.addView(makeNavBtn("+Tab", v -> newTab("about:home")));
            bottomNav.addView(makeNavBtn("★", v -> saveBookmark()));

            root.addView(omnibox, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            root.addView(progressBar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3)));
            root.addView(quickScroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            root.addView(webView, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            root.addView(bottomNav, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            setContentView(root);
            updateTabCount();
            openTabUrl(tabs.get(activeTab).url);
            checkProxyAsync();
        } catch (Throwable t) {
            Log.e("CYdhSBrowser", "init error", t);
            TextView tv = new TextView(this);
            tv.setText("INIT ERROR:\n" + Log.getStackTraceString(t));
            tv.setTextColor(Color.parseColor("#FCA5A5"));
            tv.setBackgroundColor(Color.parseColor("#090D16"));
            tv.setPadding(24, 24, 24, 24);
            setContentView(tv);
        }
    }

    private void openTabUrl(String url) {
        tabs.get(activeTab).url = url;
        if ("about:home".equals(url)) {
            if (urlInput != null) urlInput.setText("");
            updateSecurityBadge("home");
            webView.loadDataWithBaseURL("https://cydhs.local/", HOME_HTML, "text/html", "UTF-8", null);
        } else {
            if (urlInput != null) urlInput.setText(url);
            updateSecurityBadge(url);
            webView.loadUrl(url);
        }
    }

    private void navigate(String mode) {
        hideKeyboard();
        String raw = urlInput != null ? urlInput.getText().toString().trim() : "";
        if (TextUtils.isEmpty(raw)) raw = tabs.get(activeTab).url;
        if ("about:home".equals(raw)) raw = "https://react.dev";

        if (!raw.startsWith("http://") && !raw.startsWith("https://")) {
            if (raw.contains(" ") || !raw.contains(".")) {
                try {
                    raw = "https://duckduckgo.com/?q=" + URLEncoder.encode(raw, "UTF-8");
                } catch (Exception e) {
                    raw = "https://example.com";
                }
            } else {
                raw = "https://" + raw;
            }
        }

        if ("web".equals(mode)) {
            openTabUrl(raw);
        } else {
            updateSecurityBadge("asm");
            try {
                String enc = URLEncoder.encode(raw, "UTF-8");
                webView.loadUrl(PROXY_BASE + "?mode=" + mode + "&url=" + enc);
            } catch (Exception e) {
                openTabUrl(raw);
            }
        }
    }

    private void newTab(String url) {
        if (tabs.size() >= MAX_TABS) {
            Toast.makeText(this, "Maksimal " + MAX_TABS + " tab", Toast.LENGTH_SHORT).show();
            return;
        }
        tabs.add(new TabItem("New Tab", url));
        activeTab = tabs.size() - 1;
        updateTabCount();
        openTabUrl(url);
    }

    private void showTabDialog() {
        String[] labels = new String[tabs.size()];
        for (int i = 0; i < tabs.size(); i++) {
            TabItem t = tabs.get(i);
            labels[i] = (i == activeTab ? "● " : "") + (TextUtils.isEmpty(t.title) ? t.url : t.title);
        }
        new AlertDialog.Builder(this)
            .setTitle("Tabs (" + tabs.size() + "/" + MAX_TABS + ")")
            .setItems(labels, (d, which) -> {
                activeTab = which;
                updateTabCount();
                openTabUrl(tabs.get(activeTab).url);
            })
            .setPositiveButton("Tab Baru", (d, w) -> newTab("about:home"))
            .setNegativeButton(tabs.size() > 1 ? "Tutup Tab Ini" : "Tutup", (d, w) -> {
                if (tabs.size() > 1) {
                    tabs.remove(activeTab);
                    activeTab = Math.max(0, activeTab - 1);
                    updateTabCount();
                    openTabUrl(tabs.get(activeTab).url);
                }
            })
            .show();
    }

    private void showMenuDialog() {
        String[] items = {
            "Simpan Bookmark",
            "Buka Bookmarks",
            "Riwayat (History)",
            "Salin URL",
            "Bagikan URL",
            "Cek Proxy Assemblium"
        };
        new AlertDialog.Builder(this)
            .setTitle("CYdhSBrowser")
            .setItems(items, (d, which) -> {
                String cur = tabs.get(activeTab).url;
                switch (which) {
                    case 0: saveBookmark(); break;
                    case 1: showBookmarksDialog(); break;
                    case 2: showHistoryDialog(); break;
                    case 3:
                        copyText("URL", cur);
                        Toast.makeText(this, "URL disalin", Toast.LENGTH_SHORT).show();
                        break;
                    case 4:
                        Intent sh = new Intent(Intent.ACTION_SEND);
                        sh.setType("text/plain");
                        sh.putExtra(Intent.EXTRA_TEXT, cur);
                        startActivity(Intent.createChooser(sh, "Bagikan"));
                        break;
                    case 5: checkProxyAsync(); break;
                }
            })
            .show();
    }

    private void saveBookmark() {
        String u = tabs.get(activeTab).url;
        if (TextUtils.isEmpty(u) || "about:home".equals(u)) return;
        if (!bookmarks.contains(u)) bookmarks.add(0, u);
        savePrefs();
        Toast.makeText(this, "Bookmark tersimpan", Toast.LENGTH_SHORT).show();
    }

    private void showBookmarksDialog() {
        if (bookmarks.isEmpty()) {
            Toast.makeText(this, "Belum ada bookmark", Toast.LENGTH_SHORT).show();
            return;
        }
        String[] arr = bookmarks.toArray(new String[0]);
        new AlertDialog.Builder(this)
            .setTitle("Bookmarks")
            .setItems(arr, (d, i) -> openTabUrl(arr[i]))
            .show();
    }

    private void addHistory(String u) {
        history.remove(u);
        history.add(0, u);
        if (history.size() > 30) history.remove(history.size() - 1);
        savePrefs();
    }

    private void showHistoryDialog() {
        if (history.isEmpty()) {
            Toast.makeText(this, "Riwayat kosong", Toast.LENGTH_SHORT).show();
            return;
        }
        String[] arr = history.toArray(new String[0]);
        new AlertDialog.Builder(this)
            .setTitle("History")
            .setItems(arr, (d, i) -> openTabUrl(arr[i]))
            .show();
    }

    private void loadPrefs() {
        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        Set<String> bm = sp.getStringSet("bookmarks", null);
        if (bm != null) bookmarks.addAll(bm);
        else {
            bookmarks.add("https://react.dev");
            bookmarks.add("https://github.com/cydhs14/CYdhSBrowser");
            bookmarks.add("https://example.com");
        }
        Set<String> hs = sp.getStringSet("history", null);
        if (hs != null) history.addAll(hs);
    }

    private void savePrefs() {
        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        sp.edit()
            .putStringSet("bookmarks", new LinkedHashSet<>(bookmarks))
            .putStringSet("history", new LinkedHashSet<>(history))
            .apply();
    }

    private void updateSecurityBadge(String url) {
        if (secBadge == null) return;
        if ("home".equals(url) || "about:home".equals(url)) {
            secBadge.setText("HOME");
            secBadge.setTextColor(Color.parseColor("#38BDF8"));
        } else if ("asm".equals(url) || (url != null && url.startsWith(PROXY_BASE))) {
            secBadge.setText("ASM");
            secBadge.setTextColor(Color.parseColor("#34D399"));
        } else if (url != null && url.startsWith("https://")) {
            secBadge.setText("LOCK");
            secBadge.setTextColor(Color.parseColor("#4ADE80"));
        } else {
            secBadge.setText("HTTP");
            secBadge.setTextColor(Color.parseColor("#FBBF24"));
        }
    }

    private void updateTabCount() {
        if (tabCountBtn != null) tabCountBtn.setText(String.valueOf(tabs.size()));
    }

    private void checkProxyAsync() {
        new Thread(() -> {
            boolean ok = false;
            try {
                HttpURLConnection conn = (HttpURLConnection) new URL(PROXY_ORIGIN).openConnection();
                conn.setConnectTimeout(900);
                conn.setReadTimeout(900);
                conn.setRequestMethod("GET");
                int code = conn.getResponseCode();
                ok = code >= 200 && code < 500;
                conn.disconnect();
            } catch (Exception ignored) { }
            final boolean isOk = ok;
            runOnUiThread(() -> {
                if (proxyBadge != null) {
                    proxyBadge.setText(isOk ? "ASM:ON" : "ASM:OFF");
                    proxyBadge.setTextColor(Color.parseColor(isOk ? "#34D399" : "#F87171"));
                }
            });
        }).start();
    }

    private void copyText(String label, String text) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText(label, text));
    }

    private Button makeChip(String label, String bg, String fg, View.OnClickListener click) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(11f);
        b.setTypeface(null, Typeface.BOLD);
        b.setTextColor(Color.parseColor(fg));
        b.setBackground(roundBg(bg, bg, 99));
        b.setPadding(dp(11), 0, dp(11), 0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(28));
        lp.setMargins(0, 0, dp(6), 0);
        b.setLayoutParams(lp);
        b.setOnClickListener(click);
        return b;
    }

    private Button makeNavBtn(String label, View.OnClickListener click) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(14f);
        b.setTextColor(Color.parseColor("#E2E8F0"));
        b.setBackgroundColor(Color.TRANSPARENT);
        b.setLayoutParams(new LinearLayout.LayoutParams(0, dp(38), 1f));
        b.setOnClickListener(click);
        return b;
    }

    private GradientDrawable roundBg(String fillHex, String strokeHex, int radiusDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor(fillHex));
        gd.setStroke(dp(1), Color.parseColor(strokeHex));
        gd.setCornerRadius(dp(radiusDp));
        return gd;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private void hideKeyboard() {
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null && urlInput != null) {
            imm.hideSoftInputFromWindow(urlInput.getWindowToken(), 0);
        }
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) webView.goBack();
        else super.onBackPressed();
    }
}
