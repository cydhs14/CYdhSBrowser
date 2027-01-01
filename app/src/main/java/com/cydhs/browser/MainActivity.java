package com.cydhs.browser;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.net.URLEncoder;

public class MainActivity extends Activity {
    private WebView webView;
    private EditText urlInput;
    private ProgressBar progressBar;
    private TextView modeBadge;
    private String lastRealUrl = "https://react.dev";
    private String currentMode = "WEB";

    private static final String PROXY_BASE = "http://127.0.0.1:8787/fetch";

    private static final String HOME_HTML =
        "<!doctype html><html><head><meta name='viewport' content='width=device-width,initial-scale=1'>" +
        "<style>" +
        "*{box-sizing:border-box;margin:0;padding:0}" +
        "body{background:#090D16;color:#E2E8F0;font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,sans-serif;padding:28px 18px;}" +
        ".brand{font-size:28px;font-weight:800;letter-spacing:-0.5px;background:linear-gradient(90deg,#38BDF8,#818CF8);-webkit-background-clip:text;-webkit-text-fill-color:transparent;}" +
        ".sub{color:#94A3B8;font-size:13px;margin-top:6px;line-height:1.5;}" +
        ".pill{display:inline-block;margin-top:12px;padding:5px 10px;border-radius:999px;background:#0F172A;border:1px solid #1E293B;color:#38BDF8;font-size:11px;font-weight:600;}" +
        ".grid{display:grid;grid-template-columns:1fr 1fr;gap:10px;margin-top:22px;}" +
        ".card{background:#111827;border:1px solid #1F2937;border-radius:14px;padding:14px;text-decoration:none;color:#F8FAFC;display:block;}" +
        ".card b{font-size:14px;display:block;}" +
        ".card span{font-size:11px;color:#94A3B8;display:block;margin-top:4px;}" +
        ".hint{margin-top:22px;background:#0F172A;border:1px solid #1E293B;border-radius:12px;padding:12px;font-size:12px;color:#CBD5E1;line-height:1.6;}" +
        ".hint code{color:#38BDF8;background:#1E293B;padding:2px 5px;border-radius:5px;}" +
        "</style></head><body>" +
        "<div class='brand'>CYdhSBrowser</div>" +
        "<div class='sub'>Hybrid Android Browser + Assemblium v0.10.1 Engine</div>" +
        "<div class='pill'>HTTP/3 &bull; PQ TLS 1.3 &bull; Reader &bull; JSON &bull; Links</div>" +
        "<div class='grid'>" +
        "<a class='card' href='https://react.dev'><b>React.dev</b><span>Uji render JS modern</span></a>" +
        "<a class='card' href='https://example.com'><b>Example.com</b><span>Uji HTTP/3 &amp; PQ TLS</span></a>" +
        "<a class='card' href='https://github.com'><b>GitHub</b><span>Repo &amp; Actions</span></a>" +
        "<a class='card' href='https://www.tradingview.com'><b>TradingView</b><span>Chart XAU &amp; SP500</span></a>" +
        "</div>" +
        "<div class='hint'>" +
        "<b>Mode Bawah Layar:</b><br>" +
        "&bull; <code>GO</code> : WebView penuh (login, video, interaktif)<br>" +
        "&bull; <code>MD</code> : Reader Mode bersih via Assemblium<br>" +
        "&bull; <code>JSON</code> : Ekstrak struktur halaman untuk AI<br>" +
        "&bull; <code>LINKS</code> : Daftar semua link di halaman<br><br>" +
        "<i>Pastikan backend aktif di Termux:</i><br><code>python3 ~/assemblium_proxy.py</code>" +
        "</div></body></html>";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        Window w = getWindow();
        w.setStatusBarColor(Color.parseColor("#090D16"));
        w.setNavigationBarColor(Color.parseColor("#0B1120"));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#090D16"));

        // --- Top Slim Header ---
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setBackgroundColor(Color.parseColor("#090D16"));
        topBar.setPadding(dp(14), dp(8), dp(14), dp(6));

        TextView brand = new TextView(this);
        brand.setText("CYdhSBrowser");
        brand.setTextColor(Color.parseColor("#F8FAFC"));
        brand.setTextSize(14f);
        brand.setTypeface(null, Typeface.BOLD);
        brand.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        modeBadge = new TextView(this);
        modeBadge.setText("WEB");
        modeBadge.setTextColor(Color.parseColor("#38BDF8"));
        modeBadge.setTextSize(10f);
        modeBadge.setTypeface(null, Typeface.BOLD);
        modeBadge.setPadding(dp(8), dp(3), dp(8), dp(3));
        modeBadge.setBackground(roundBg("#0F172A", "#1E293B", 99));

        topBar.addView(brand);
        topBar.addView(modeBadge);

        // --- WebView ---
        webView = new WebView(this);
        webView.setBackgroundColor(Color.parseColor("#090D16"));
        WebSettings ws = webView.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setUseWideViewPort(true);
        ws.setLoadWithOverviewMode(true);
        ws.setBuiltInZoomControls(true);
        ws.setDisplayZoomControls(false);

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                if (url != null && !url.startsWith(PROXY_BASE) && !url.startsWith("data:")) {
                    lastRealUrl = url;
                    urlInput.setText(url);
                }
            }
        });
        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                if (newProgress < 100) {
                    progressBar.setVisibility(View.VISIBLE);
                    progressBar.setProgress(newProgress);
                } else {
                    progressBar.setVisibility(View.INVISIBLE);
                }
            }
        });
        loadHome();

        // --- Progress Bar ---
        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        progressBar.setVisibility(View.INVISIBLE);
        progressBar.setProgressTintList(android.content.res.ColorStateList.valueOf(Color.parseColor("#38BDF8")));

        // --- Bottom Control Dock ---
        LinearLayout dock = new LinearLayout(this);
        dock.setOrientation(LinearLayout.VERTICAL);
        dock.setBackgroundColor(Color.parseColor("#0B1120"));
        dock.setPadding(dp(10), dp(8), dp(10), dp(10));

        // Row 1: Mode Chips
        HorizontalScrollView chipScroll = new HorizontalScrollView(this);
        chipScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout chipRow = new LinearLayout(this);
        chipRow.setOrientation(LinearLayout.HORIZONTAL);
        chipRow.setPadding(0, 0, 0, dp(8));

        chipRow.addView(makeChip("HOME", "#1E293B", "#E2E8F0", v -> loadHome()));
        chipRow.addView(makeChip("←", "#1E293B", "#E2E8F0", v -> { if (webView.canGoBack()) webView.goBack(); }));
        chipRow.addView(makeChip("→", "#1E293B", "#E2E8F0", v -> { if (webView.canGoForward()) webView.goForward(); }));
        chipRow.addView(makeChip("⟳", "#1E293B", "#E2E8F0", v -> webView.reload()));
        chipRow.addView(makeChip("MD READER", "#0284C7", "#FFFFFF", v -> loadUrl("md")));
        chipRow.addView(makeChip("JSON", "#4F46E5", "#FFFFFF", v -> loadUrl("json")));
        chipRow.addView(makeChip("LINKS", "#0F766E", "#FFFFFF", v -> loadUrl("links")));
        chipScroll.addView(chipRow);

        // Row 2: Omnibox + GO
        LinearLayout omnibox = new LinearLayout(this);
        omnibox.setOrientation(LinearLayout.HORIZONTAL);
        omnibox.setGravity(Gravity.CENTER_VERTICAL);
        omnibox.setBackground(roundBg("#111827", "#1F2937", 14));
        omnibox.setPadding(dp(12), dp(4), dp(6), dp(4));

        urlInput = new EditText(this);
        urlInput.setHint("URL atau kata kunci...");
        urlInput.setHintTextColor(Color.parseColor("#64748B"));
        urlInput.setTextColor(Color.parseColor("#F8FAFC"));
        urlInput.setTextSize(13f);
        urlInput.setSingleLine(true);
        urlInput.setBackgroundColor(Color.TRANSPARENT);
        urlInput.setImeOptions(EditorInfo.IME_ACTION_GO);
        urlInput.setLayoutParams(new LinearLayout.LayoutParams(0, dp(38), 1f));
        urlInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_GO ||
                (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER && event.getAction() == KeyEvent.ACTION_DOWN)) {
                loadUrl("web");
                return true;
            }
            return false;
        });

        Button btnGo = new Button(this);
        btnGo.setText("GO");
        btnGo.setAllCaps(false);
        btnGo.setTextColor(Color.parseColor("#090D16"));
        btnGo.setTextSize(12f);
        btnGo.setTypeface(null, Typeface.BOLD);
        btnGo.setBackground(roundBg("#38BDF8", "#38BDF8", 10));
        btnGo.setPadding(dp(12), 0, dp(12), 0);
        btnGo.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)));
        btnGo.setOnClickListener(v -> loadUrl("web"));

        omnibox.addView(urlInput);
        omnibox.addView(btnGo);

        dock.addView(chipScroll);
        dock.addView(omnibox);

        root.addView(topBar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(webView, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        root.addView(progressBar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3)));
        root.addView(dock, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        setContentView(root);
    }

    private void loadHome() {
        currentMode = "WEB";
        modeBadge.setText("HOME");
        urlInput.setText("");
        webView.loadDataWithBaseURL("https://cydhs.local/", HOME_HTML, "text/html", "UTF-8", null);
    }

    private void loadUrl(String mode) {
        hideKeyboard();
        String raw = urlInput.getText().toString().trim();
        if (raw.isEmpty()) raw = lastRealUrl;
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
        lastRealUrl = raw;
        urlInput.setText(raw);

        if ("web".equals(mode)) {
            currentMode = "WEB";
            modeBadge.setText("WEB");
            webView.loadUrl(raw);
        } else {
            currentMode = mode.toUpperCase();
            modeBadge.setText("ASM:" + currentMode);
            try {
                String enc = URLEncoder.encode(raw, "UTF-8");
                webView.loadUrl(PROXY_BASE + "?mode=" + mode + "&url=" + enc);
            } catch (Exception e) {
                webView.loadUrl(raw);
            }
        }
    }

    private Button makeChip(String label, String bgHex, String fgHex, View.OnClickListener click) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(11f);
        b.setTypeface(null, Typeface.BOLD);
        b.setTextColor(Color.parseColor(fgHex));
        b.setBackground(roundBg(bgHex, bgHex, 99));
        b.setPadding(dp(12), 0, dp(12), 0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(30));
        lp.setMargins(0, 0, dp(6), 0);
        b.setLayoutParams(lp);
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
        if (webView.canGoBack()) webView.goBack();
        else super.onBackPressed();
    }
}
