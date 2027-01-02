package com.cydhs.browser;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Toast;

public class SplitScreenActivity extends Activity {

    public static final String EXTRA_TOP_URL = "top_url";
    public static final String EXTRA_BOT_URL = "bot_url";

    private LinearLayout topPane;
    private LinearLayout botPane;
    private WebView topWv;
    private WebView botWv;
    private EditText topBar;
    private EditText botBar;
    private volatile String topUrl = "";
    private volatile String botUrl = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String initTop = getIntent().getStringExtra(EXTRA_TOP_URL);
        if (TextUtils.isEmpty(initTop) || !initTop.startsWith("http")) initTop = SearchEngineHelper.getHomeUrl(this);
        String initBot = getIntent().getStringExtra(EXTRA_BOT_URL);
        if (TextUtils.isEmpty(initBot) || !initBot.startsWith("http")) initBot = "https://www.google.com/";

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#0F172A"));

        topPane = new LinearLayout(this);
        topPane.setOrientation(LinearLayout.VERTICAL);
        topWv = new WebView(this);
        topBar = makeOmnibox(topWv);
        topPane.addView(makeBarRow(topWv, topBar));
        topPane.addView(topWv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        setupWebView(topWv, topBar, true);

        LinearLayout divider = new LinearLayout(this);
        divider.setOrientation(LinearLayout.HORIZONTAL);
        divider.setGravity(Gravity.CENTER_VERTICAL);
        divider.setBackgroundColor(Color.parseColor("#1E293B"));
        divider.setPadding(dp(6), dp(3), dp(6), dp(3));
        divider.addView(divBtn("50/50", v -> setRatio(1f, 1f)));
        divider.addView(divBtn("35/65", v -> setRatio(0.35f, 0.65f)));
        divider.addView(divBtn("65/35", v -> setRatio(0.65f, 0.35f)));
        divider.addView(divBtn("⇅ Tukar", v -> swapPanes()));
        divider.addView(divBtn("Preset", v -> pickBottomPreset()));
        View sp = new View(this);
        divider.addView(sp, new LinearLayout.LayoutParams(0, 1, 1f));
        divider.addView(divBtn("✕ Tutup", v -> finish()));

        botPane = new LinearLayout(this);
        botPane.setOrientation(LinearLayout.VERTICAL);
        botWv = new WebView(this);
        botBar = makeOmnibox(botWv);
        botPane.addView(makeBarRow(botWv, botBar));
        botPane.addView(botWv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        setupWebView(botWv, botBar, false);

        root.addView(topPane, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        root.addView(divider, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(botPane, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);

        topUrl = initTop;
        botUrl = initBot;
        topBar.setText(initTop);
        botBar.setText(initBot);
        topWv.loadUrl(initTop);
        botWv.loadUrl(initBot);
    }

    private LinearLayout makeBarRow(WebView wv, EditText bar) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackgroundColor(Color.parseColor("#E2E8F0"));
        row.setPadding(dp(4), dp(3), dp(4), dp(3));
        row.addView(navBtn("←", v -> { if (wv.canGoBack()) wv.goBack(); }));
        row.addView(navBtn("→", v -> { if (wv.canGoForward()) wv.goForward(); }));
        row.addView(bar, new LinearLayout.LayoutParams(0, dp(32), 1f));
        row.addView(navBtn("↻", v -> wv.reload()));
        return row;
    }

    private EditText makeOmnibox(WebView wv) {
        EditText et = new EditText(this);
        et.setHint("URL atau cari Google...");
        et.setHintTextColor(Color.parseColor("#64748B"));
        et.setTextColor(Color.parseColor("#0F172A"));
        et.setTextSize(12f);
        et.setSingleLine(true);
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.WHITE);
        gd.setCornerRadius(dp(14));
        gd.setStroke(1, Color.parseColor("#94A3B8"));
        et.setBackground(gd);
        et.setPadding(dp(10), 0, dp(10), 0);
        et.setImeOptions(EditorInfo.IME_ACTION_GO);
        et.setOnEditorActionListener((v, actId, ev) -> {
            String t = SearchEngineHelper.resolveInput(this, et.getText() != null ? et.getText().toString() : "");
            wv.loadUrl(t);
            return true;
        });
        return et;
    }

    private void setupWebView(WebView wv, EditText bar, boolean isTop) {
        WebSettings ws = wv.getSettings();
        ws.setJavaScriptEnabled(true);
        BrowserEssentialsHelper.configureWebView(wv);
        ws.setDomStorageEnabled(true);
        ws.setUseWideViewPort(true);
        ws.setLoadWithOverviewMode(true);
        ws.setSupportZoom(true);
        ws.setBuiltInZoomControls(true);
        ws.setDisplayZoomControls(false);
        ws.setMediaPlaybackRequiresUserGesture(false);

        ExtensionManager.attachBridge(this, wv);
        MediaOverlayManager.attachBridge(this, wv);

        wv.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onCreateWindow(android.webkit.WebView _v, boolean _d, boolean _g, android.os.Message _m) {
                return BrowserEssentialsHelper.handleCreateWindow(BrowserEssentialsHelper.activityOf(_v), _v, _d, _g, _m);
            }

            @Override
            public boolean onShowFileChooser(android.webkit.WebView _v, android.webkit.ValueCallback<android.net.Uri[]> _cb, android.webkit.WebChromeClient.FileChooserParams _fp) {
                return BrowserEssentialsHelper.handleFileChooser(BrowserEssentialsHelper.activityOf(_v), _cb, _fp);
            }

            @Override
            public void onShowCustomView(android.view.View _cv, android.webkit.WebChromeClient.CustomViewCallback _cb) {
                BrowserEssentialsHelper.onShowCustomView(SplitScreenActivity.this, _cv, _cb);
            }

            @Override
            public void onHideCustomView() {
                BrowserEssentialsHelper.onHideCustomView(SplitScreenActivity.this);
            }

            @Override
            public boolean onJsAlert(android.webkit.WebView _v, String _u, String _m, android.webkit.JsResult _r) {
                return BrowserEssentialsHelper.handleJsAlert(BrowserEssentialsHelper.activityOf(_v), _u, _m, _r);
            }

            @Override
            public boolean onJsConfirm(android.webkit.WebView _v, String _u, String _m, android.webkit.JsResult _r) {
                return BrowserEssentialsHelper.handleJsConfirm(BrowserEssentialsHelper.activityOf(_v), _u, _m, _r);
            }

            @Override
            public boolean onJsPrompt(android.webkit.WebView _v, String _u, String _m, String _dv, android.webkit.JsPromptResult _r) {
                return BrowserEssentialsHelper.handleJsPrompt(BrowserEssentialsHelper.activityOf(_v), _u, _m, _dv, _r);
            }

            @Override
            public void onPermissionRequest(android.webkit.PermissionRequest _r) {
                BrowserEssentialsHelper.handlePermissionRequest(SplitScreenActivity.this, _r);
            }

            @Override
            public void onGeolocationPermissionsShowPrompt(String _o, android.webkit.GeolocationPermissions.Callback _cb) {
                BrowserEssentialsHelper.handleGeolocationPrompt(SplitScreenActivity.this, _o, _cb);
            }
        });
        wv.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(android.webkit.WebView _v, android.webkit.WebResourceRequest _r) {
                if (DeepLinkHelper.handle(_v.getContext(), _v, _r)) return true;
                return super.shouldOverrideUrlLoading(_v, _r);
            }
            @SuppressWarnings("deprecation")
            @Override
            public boolean shouldOverrideUrlLoading(android.webkit.WebView _v, String _u) {
                if (DeepLinkHelper.handleUrl(_v.getContext(), _v, _u)) return true;
                return super.shouldOverrideUrlLoading(_v, _u);
            }

            @Override
            public boolean onRenderProcessGone(android.webkit.WebView _v, android.webkit.RenderProcessGoneDetail _d) {
                return BrowserEssentialsHelper.handleRenderProcessGone(BrowserEssentialsHelper.activityOf(_v), _v);
            }

            @Override
            public void onReceivedSslError(android.webkit.WebView _v, android.webkit.SslErrorHandler _h, android.net.http.SslError _e) {
                BrowserEssentialsHelper.handleSslError(BrowserEssentialsHelper.activityOf(_v), _h, _e);
            }

            @Override
            public void onReceivedHttpAuthRequest(android.webkit.WebView _v, android.webkit.HttpAuthHandler _h, String _host, String _realm) {
                BrowserEssentialsHelper.handleHttpAuth(BrowserEssentialsHelper.activityOf(_v), _h, _host, _realm);
            }

            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                String reqUrl = request != null && request.getUrl() != null ? request.getUrl().toString() : "";
                String host = hostOf(isTop ? topUrl : botUrl);
                WebResourceResponse blk = BrowserPowerPack.blockIfAd(reqUrl, host);
                if (blk != null) return blk;
                return super.shouldInterceptRequest(view, request);
            }

            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                BrowserEssentialsHelper.onPageStarted(BrowserEssentialsHelper.activityOf(view), view, url);
                if (isTop) topUrl = url; else botUrl = url;
                bar.setText(url);
                ExtensionManager.injectForUrl(SplitScreenActivity.this, view, url, "start");
            }

            @Override
            public void onPageFinished(WebView view, String url) {
        ChromeSessionManager.flushCookiesQuietly();
                BrowserEssentialsHelper.onPageFinished(BrowserEssentialsHelper.activityOf(view), view, url);
                if (isTop) topUrl = url; else botUrl = url;
                bar.setText(url);
                ExtensionManager.injectForUrl(SplitScreenActivity.this, view, url, "end");
                MediaOverlayManager.injectOverlay(SplitScreenActivity.this, view, url);
            }
        });
    }

    private void setRatio(float topW, float botW) {
        LinearLayout.LayoutParams tp = (LinearLayout.LayoutParams) topPane.getLayoutParams();
        LinearLayout.LayoutParams bp = (LinearLayout.LayoutParams) botPane.getLayoutParams();
        tp.weight = topW;
        bp.weight = botW;
        topPane.setLayoutParams(tp);
        botPane.setLayoutParams(bp);
    }

    private void swapPanes() {
        String a = topUrl;
        String b = botUrl;
        if (!TextUtils.isEmpty(b)) topWv.loadUrl(b);
        if (!TextUtils.isEmpty(a)) botWv.loadUrl(a);
    }

    private void pickBottomPreset() {
        String[] labels = {"Google Search", "YouTube", "X (Twitter)", "TradingView Chart"};
        String[] urls = {"https://www.google.com/", "https://m.youtube.com/", "https://x.com/", "https://www.tradingview.com/chart/"};
        new AlertDialog.Builder(this)
                .setTitle("Buka di Pane Bawah")
                .setItems(labels, (d, i) -> botWv.loadUrl(urls[i]))
                .show();
    }

    private String hostOf(String u) {
        try {
            String h = Uri.parse(u).getHost();
            return h == null ? "" : h;
        } catch (Throwable ignored) { return ""; }
    }

    private Button navBtn(String label, View.OnClickListener click) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(13f);
        b.setTextColor(Color.parseColor("#0F172A"));
        b.setBackgroundColor(Color.TRANSPARENT);
        b.setMinWidth(0); b.setMinimumWidth(0);
        b.setMinHeight(0); b.setMinimumHeight(0);
        b.setPadding(dp(7), dp(2), dp(7), dp(2));
        b.setOnClickListener(click);
        return b;
    }

    private Button divBtn(String label, View.OnClickListener click) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(10.5f);
        b.setTextColor(Color.WHITE);
        b.setBackgroundColor(Color.parseColor("#334155"));
        b.setMinWidth(0); b.setMinimumWidth(0);
        b.setMinHeight(0); b.setMinimumHeight(0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(26));
        lp.setMargins(0, 0, dp(4), 0);
        b.setLayoutParams(lp);
        b.setPadding(dp(7), 0, dp(7), 0);
        b.setOnClickListener(click);
        return b;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (topWv != null) topWv.onPause();
        if (botWv != null) botWv.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (topWv != null) topWv.onResume();
        if (botWv != null) botWv.onResume();
    }

    @Override
    protected void onDestroy() {
        if (topWv != null) { topWv.destroy(); topWv = null; }
        if (botWv != null) { botWv.destroy(); botWv = null; }
        super.onDestroy();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, android.content.Intent data) {
        if (BrowserEssentialsHelper.handleActivityResult(this, requestCode, resultCode, data)) return;
        super.onActivityResult(requestCode, resultCode, data);
    }
}
