package com.cydhs.browser;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebStorage;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Locale;

public class IncognitoActivity extends Activity {

    public static final String EXTRA_URL = "incognito_url";
    private WebView webView;
    private EditText urlInput;
    private ProgressBar progressBar;
    private volatile String pageHost = "";
    private boolean isExiting = false;

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private GradientDrawable pill(String fill, String stroke, int rad) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor(fill));
        gd.setCornerRadius(dp(rad));
        if (stroke != null) gd.setStroke(2, Color.parseColor(stroke));
        return gd;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        if (Build.VERSION.SDK_INT >= 28) {
            try { WebView.setDataDirectorySuffix("incognito"); } catch (Throwable ignored) {}
        }
        super.onCreate(savedInstanceState);
        BrowserEssentialsHelper.applyIncognitoSecurity(this);
        BrowserPowerPack.init(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#F8FAFC"));

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(Color.parseColor("#1E1B4B"));
        bar.setPadding(dp(8), dp(8), dp(6), dp(8));

        TextView badge = new TextView(this);
        badge.setText("INC");
        badge.setTextColor(Color.WHITE);
        badge.setTextSize(10.5f);
        badge.setBackground(pill("#4F46E5", null, 12));
        badge.setPadding(dp(7), dp(4), dp(7), dp(4));
        bar.addView(badge);

        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.HORIZONTAL);
        wrap.setGravity(Gravity.CENTER_VERTICAL);
        wrap.setBackground(pill("#FFFFFF", "#818CF8", 22));
        wrap.setPadding(dp(8), 0, dp(4), 0);
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(0, dp(38), 1f);
        wlp.setMargins(dp(6), 0, dp(4), 0);
        wrap.setLayoutParams(wlp);

        urlInput = new EditText(this);
        urlInput.setHint("Incognito: ketik URL / cari...");
        urlInput.setHintTextColor(Color.parseColor("#64748B"));
        urlInput.setTextColor(Color.parseColor("#0F172A"));
        urlInput.setTextSize(13.5f);
        urlInput.setSingleLine(true);
        urlInput.setBackgroundColor(Color.TRANSPARENT);
        urlInput.setImeOptions(EditorInfo.IME_ACTION_GO);
        urlInput.setSelectAllOnFocus(true);
        wrap.addView(urlInput, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        Button clearBtn = iconBtn("×", "#475569", v -> urlInput.setText(""));
        Button reloadBtn = iconBtn("↻", "#0F172A", v -> { if (webView != null) webView.reload(); });
        wrap.addView(clearBtn);
        wrap.addView(reloadBtn);
        bar.addView(wrap);

        Button findBtn = iconBtn("🔎", "#FFFFFF", v -> DailyFeaturesPack.showFindInPage(this, root, webView));
        Button exitBtn = iconBtn("✕", "#FCA5A5", v -> exitAndWipe());
        bar.addView(findBtn);
        bar.addView(exitBtn);
        root.addView(bar);

        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        progressBar.setVisibility(View.GONE);
        root.addView(progressBar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3)));

        webView = new WebView(this);
        webView.setBackgroundColor(Color.WHITE);
        WebSettings ws = webView.getSettings();
        ws.setJavaScriptEnabled(true);
        BrowserEssentialsHelper.configureWebView(webView);
        ws.setDomStorageEnabled(true);
        ws.setCacheMode(WebSettings.LOAD_NO_CACHE);
        ws.setSaveFormData(false);
        ws.setSupportZoom(true);
        ws.setBuiltInZoomControls(true);
        ws.setDisplayZoomControls(false);
        ws.setUseWideViewPort(true);
        ws.setLoadWithOverviewMode(true);

        webView.setWebChromeClient(new WebChromeClient() {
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
                BrowserEssentialsHelper.onShowCustomView(IncognitoActivity.this, _cv, _cb);
            }

            @Override
            public void onHideCustomView() {
                BrowserEssentialsHelper.onHideCustomView(IncognitoActivity.this);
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
                BrowserEssentialsHelper.handlePermissionRequest(IncognitoActivity.this, _r);
            }

            @Override
            public void onGeolocationPermissionsShowPrompt(String _o, android.webkit.GeolocationPermissions.Callback _cb) {
                BrowserEssentialsHelper.handleGeolocationPrompt(IncognitoActivity.this, _o, _cb);
            }

            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                progressBar.setVisibility(newProgress < 100 ? View.VISIBLE : View.GONE);
                progressBar.setProgress(newProgress);
            }
        });

        webView.setWebViewClient(new WebViewClient() {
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
                String u = (request != null && request.getUrl() != null) ? request.getUrl().toString() : "";
                WebResourceResponse blk = BrowserPowerPack.blockIfAd(u, pageHost);
                if (blk != null) return blk;
                return super.shouldInterceptRequest(view, request);
            }

            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                BrowserEssentialsHelper.onPageStarted(BrowserEssentialsHelper.activityOf(view), view, url);
                syncHost(url);
                if (urlInput != null && !urlInput.hasFocus() && url != null) urlInput.setText(url);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                BrowserEssentialsHelper.onPageFinished(BrowserEssentialsHelper.activityOf(view), view, url);
                syncHost(url);
                if (urlInput != null && !urlInput.hasFocus() && url != null) urlInput.setText(url);
            }
        });

        urlInput.setOnEditorActionListener((v, actionId, event) -> {
            String raw = urlInput.getText() != null ? urlInput.getText().toString().trim() : "";
            if (!TextUtils.isEmpty(raw)) {
                hideKb();
                loadInput(raw);
            }
            return true;
        });

        root.addView(webView, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);

        String startUrl = getIntent().getStringExtra(EXTRA_URL);
        if (TextUtils.isEmpty(startUrl) || !startUrl.startsWith("http")) startUrl = "https://www.google.com/";
        loadInput(startUrl);
        Toast.makeText(this, "Incognito aktif (cookie & riwayat terpisah)", Toast.LENGTH_SHORT).show();
    }

    private void syncHost(String url) {
        try {
            String h = url != null ? Uri.parse(url).getHost() : "";
            pageHost = h != null ? h.toLowerCase(Locale.ROOT) : "";
        } catch (Throwable ignored) {}
    }

    private Button iconBtn(String text, String color, View.OnClickListener listener) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextColor(Color.parseColor(color));
        b.setTextSize(15f);
        b.setAllCaps(false);
        b.setBackgroundColor(Color.TRANSPARENT);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setPadding(dp(7), 0, dp(7), 0);
        b.setOnClickListener(listener);
        return b;
    }

    private void loadInput(String raw) {
        if (webView == null) return;
        String target;
        if (raw.startsWith("http://") || raw.startsWith("https://")) {
            target = raw;
        } else if (raw.contains(".") && !raw.contains(" ")) {
            target = "https://" + raw;
        } else {
            target = SearchEngineHelper.resolveInput(IncognitoActivity.this, raw);
        }
        webView.loadUrl(target);
    }

    private void hideKb() {
        try {
            InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null && urlInput != null) imm.hideSoftInputFromWindow(urlInput.getWindowToken(), 0);
        } catch (Throwable ignored) {}
    }

    private void wipeSession() {
        try {
            CookieManager.getInstance().removeAllCookies(null);
            CookieManager.getInstance().flush();
        } catch (Throwable ignored) {}
        try { WebStorage.getInstance().deleteAllData(); } catch (Throwable ignored) {}
        if (webView != null) {
            try {
                webView.clearCache(true);
                webView.clearHistory();
                webView.clearFormData();
                webView.loadUrl("about:blank");
                webView.destroy();
            } catch (Throwable ignored) {}
            webView = null;
        }
    }

    private void exitAndWipe() {
        if (isExiting) return;
        isExiting = true;
        wipeSession();
        Toast.makeText(this, "Data Incognito dibersihkan", Toast.LENGTH_SHORT).show();
        finishAndRemoveTask();
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
        } else {
            exitAndWipe();
        }
    }

    @Override
    protected void onDestroy() {
        if (!isExiting) wipeSession();
        super.onDestroy();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, android.content.Intent data) {
        if (BrowserEssentialsHelper.handleActivityResult(this, requestCode, resultCode, data)) return;
        super.onActivityResult(requestCode, resultCode, data);
    }
}
