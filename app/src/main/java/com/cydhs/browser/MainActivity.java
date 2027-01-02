package com.cydhs.browser;

import java.io.ByteArrayOutputStream;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.text.TextUtils;
import android.util.Base64;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public class MainActivity extends AppCompatActivity {
    private volatile String cydhsPageHost = "";
    private static final String PREFS = "cydhs_browser_v30";
    private static final String PROXY_ORIGIN = "http://127.0.0.1:8787";
    private static final String PROXY_BASE = PROXY_ORIGIN + "/fetch";
    private static final String DESKTOP_UA =
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
    private static final int MAX_TABS = 10;

    private static final Set<String> AD_HOSTS = new HashSet<>(Arrays.asList(
        "doubleclick.net", "googlesyndication.com", "adservice.google.com",
        "googletagmanager.com", "scorecardresearch.com", "taboola.com", "outbrain.com", "adsrvr.org"
    ));

    private static int NEXT_TAB_SEQ = 1;
    private static final class TabItem {
        final String id;
        String title;
        String url;
        TabItem(String title, String url) {
            this.id = "t_" + (NEXT_TAB_SEQ++);
            this.title = title;
            this.url = url;
        }
    }

    private static final class OfflinePage {
        String title;
        String sourceUrl;
        String filePath;
        long savedAt;
    }

    private final List<TabItem> tabs = new ArrayList<>();
    private final List<String> history = new ArrayList<>();
    private final List<String> bookmarks = new ArrayList<>();
    private final List<String> downloadLog = new ArrayList<>();
    private final List<String> mediaLinks = new ArrayList<>();
    private final List<OfflinePage> offlinePages = new ArrayList<>();

    private int activeTab = 0;
    private boolean isLoading = false;
    private boolean incognito = false;
    private boolean desktopMode = false;
    private boolean adBlock = true;
    private boolean web3Enabled = true;
    private String activeChain = "0x1"; // Ethereum mainnet default
    private String walletAddress = "0x0000000000000000000000000000000000000000";

    private LiveTabPool tabPool;
    private android.widget.FrameLayout tabContainer;
    private WebView webView;
    private EditText urlInput;
    private ProgressBar progressBar;
    private TextView secBadge;
    private TextView proxyBadge;
    private TextView tabCountBtn;
    private Button reloadBtn;

    private static final String HOME_HTML =
        "<!doctype html><html><head><meta name='viewport' content='width=device-width,initial-scale=1'>" +
        "<style>" +
        "*{box-sizing:border-box}" +
        "body{margin:0;padding:18px 14px 36px;background:linear-gradient(180deg,#E2E8F0 0%,#F8FAFC 55%);color:#0F172A;font-family:sans-serif}" +
        ".top{display:flex;justify-content:space-between;align-items:center;margin-bottom:14px}" +
        ".logo{font-size:22px;font-weight:800;color:#0F172A}.logo span{color:#38BDF8}" +
        ".pill{font-size:10px;padding:4px 10px;border-radius:999px;background:#111C30;border:1px solid #CBD5E1;color:#475569}" +
        ".grid{display:grid;grid-template-columns:repeat(3,1fr);gap:10px}" +
        ".tile{display:flex;flex-direction:column;align-items:center;text-decoration:none;background:#F1F5F9;border:1px solid #CBD5E1;border-radius:14px;padding:14px 8px;color:#0F172A}" +
        ".dot{width:38px;height:38px;border-radius:12px;display:flex;align-items:center;justify-content:center;font-weight:800;font-size:13px;margin-bottom:8px;background:#17253B;color:#38BDF8}" +
        ".lbl{font-size:11px;text-align:center;color:#334155}" +
        "</style></head><body>" +
        "<div class='top'><div class='logo'>CYdhS<span>Ultimate</span></div><div class='pill'>Web3 · PDF · Media · ASM</div></div>" +
        "<div class='grid'>" +
        "<a class='tile' href='https://react.dev'><div class='dot'>R</div><div class='lbl'>React</div></a>" +
        "<a class='tile' href='https://github.com/cydhs14/CYdhSBrowser'><div class='dot'>GH</div><div class='lbl'>Repo</div></a>" +
        "<a class='tile' href='https://www.google.com/'><div class='dot'>G</div><div class='lbl'>Search</div></a>" +
        "<a class='tile' href='https://app.uniswap.org'><div class='dot'>UNI</div><div class='lbl'>Web3 DEX</div></a>" +
        "<a class='tile' href='https://developer.mozilla.org'><div class='dot'>MDN</div><div class='lbl'>MDN</div></a>" +
        "<a class='tile' href='https://example.com'><div class='dot'>EX</div><div class='lbl'>Example</div></a>" +
        "</div></body></html>";

    public final class Web3Bridge {
        @JavascriptInterface
        public String requestAccounts() {
            runOnUiThread(() -> showWalletPrompt("Connect dApp", activeChain));
            return "[\"" + walletAddress + "\"]";
        }
        @JavascriptInterface
        public String chainId() { return activeChain; }
        @JavascriptInterface
        public void signMessage(String msg) {
            runOnUiThread(() -> showWalletPrompt("Sign Message", msg));
        }
        @JavascriptInterface
        public void captureMedia(String src) {
            if (!TextUtils.isEmpty(src) && !mediaLinks.contains(src)) {
                mediaLinks.add(0, src);
                if (mediaLinks.size() > 40) mediaLinks.remove(mediaLinks.size() - 1);
            }
        }
        @JavascriptInterface
        public void saveOfflineBundle(String title, String pageUrl, String htmlContent) {
            new Thread(() -> {
                try {
                    File baseDir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "CYdhSBrowser_Offline");
                    if (!baseDir.exists()) baseDir.mkdirs();
                    String slug = (TextUtils.isEmpty(title) ? "page" : title.replaceAll("[^a-zA-Z0-9._-]", "_"));
                    if (slug.length() > 40) slug = slug.substring(0, 40);
                    String stamp = String.valueOf(System.currentTimeMillis());
                    File bundleDir = new File(baseDir, slug + "_" + stamp);
                    File assetsDir = new File(bundleDir, "assets");
                    assetsDir.mkdirs();

                    String html = htmlContent != null ? htmlContent : "";
                    String cookie = CookieManager.getInstance().getCookie(pageUrl);
                    String ua = webView != null ? webView.getSettings().getUserAgentString() : "Mozilla/5.0";

                    // Tarik CSS & IMG utama agar offline tidak polos
                    java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?:src|href)=[\"'](https?://[^\"'\s>]+)[\"']").matcher(html);
                    java.util.HashMap<String, String> map = new java.util.HashMap<>();
                    int idx = 0;
                    while (m.find() && idx < 45) {
                        String assetUrl = m.group(1);
                        if (map.containsKey(assetUrl)) continue;
                        String lower = assetUrl.toLowerCase();
                        boolean isMedia = lower.endsWith(".css") || lower.endsWith(".png") || lower.endsWith(".jpg")
                                || lower.endsWith(".jpeg") || lower.endsWith(".webp") || lower.endsWith(".gif") || lower.endsWith(".svg");
                        if (!isMedia) continue;
                        try {
                            HttpURLConnection conn = (HttpURLConnection) new URL(assetUrl).openConnection();
                            conn.setConnectTimeout(6000);
                            conn.setReadTimeout(8000);
                            conn.setRequestProperty("User-Agent", ua);
                            if (!TextUtils.isEmpty(cookie)) conn.setRequestProperty("Cookie", cookie);
                            if (conn.getResponseCode() == 200) {
                                InputStream in = conn.getInputStream();
                                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                                byte[] buf = new byte[8192];
                                int n;
                                while ((n = in.read(buf)) != -1) bos.write(buf, 0, n);
                                in.close();
                                String ext = lower.endsWith(".css") ? ".css"
                                        : lower.endsWith(".webp") ? ".webp"
                                        : lower.endsWith(".png") ? ".png"
                                        : lower.endsWith(".gif") ? ".gif"
                                        : lower.endsWith(".svg") ? ".svg" : ".jpg";
                                String localName = "a_" + (idx++) + ext;
                                try (FileOutputStream fos = new FileOutputStream(new File(assetsDir, localName))) {
                                    fos.write(bos.toByteArray());
                                }
                                map.put(assetUrl, "assets/" + localName);
                            }
                            conn.disconnect();
                        } catch (Exception ignored) {}
                    }
                    for (java.util.Map.Entry<String, String> e : map.entrySet()) {
                        html = html.replace(e.getKey(), e.getValue());
                    }

                    File indexFile = new File(bundleDir, "index.html");
                    try (FileOutputStream fos = new FileOutputStream(indexFile)) {
                        fos.write(html.getBytes("UTF-8"));
                    }

                    String entry = "OFFLINE_BUNDLE: " + indexFile.getAbsolutePath();
                    OfflinePage opBundle = new OfflinePage(); opBundle.title = (TextUtils.isEmpty(title) ? "Offline Page" : title); opBundle.sourceUrl = (pageUrl != null ? pageUrl : ""); opBundle.filePath = indexFile.getAbsolutePath(); opBundle.savedAt = System.currentTimeMillis(); offlinePages.add(0, opBundle);
                    saveState();
                    runOnUiThread(() -> Toast.makeText(MainActivity.this, "Saved entire page (" + map.size() + " aset)", Toast.LENGTH_SHORT).show());
                } catch (Exception e) {
                    runOnUiThread(() -> Toast.makeText(MainActivity.this, "Gagal save entire page", Toast.LENGTH_SHORT).show());
                }
            }).start();
        }

        @JavascriptInterface
        public void saveBlobBase64(String fileName, String mimeType, String base64Data) {
            DirectMediaDownloader.saveBase64(MainActivity.this, fileName, mimeType, base64Data, (ok, label) -> {
                runOnUiThread(() -> {
                    if (!TextUtils.isEmpty(label)) {
                        downloadLog.add(0, (ok ? "BLOB: " : "FAIL: ") + label);
                        saveState();
                    }
                });
            });
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ChromeSessionManager.initDataDirectory(this);
        CrashCatcher.install(this);
        BrowserEssentialsHelper.captureIntent(this, getIntent());
        BrowserEssentialsHelper.maybePromptLock(this, false);
        BrowserPowerPack.init(this);
        MediaBgService.setActionListener(new MediaBgService.ActionListener() {
            @Override public void onMediaTogglePlay(boolean shouldPlay) {
                runOnUiThread(() -> { if (webView != null) webView.evaluateJavascript(
                    "document.querySelectorAll('video,audio').forEach(function(e){try{" + (shouldPlay ? "e.play()" : "e.pause()") + ";}catch(x){}});", null); });
            }
            @Override public void onMediaStop() {
                runOnUiThread(() -> { if (webView != null) webView.evaluateJavascript(
                    "document.querySelectorAll('video,audio').forEach(function(e){try{e.pause();}catch(x){}});", null); });
            }
        });
        EmbeddedMediaEngine.warmUpAsync(this);
        if (android.os.Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 701);
        }
        loadState();
        if (tabs.isEmpty()) tabs.add(new TabItem("New Tab", "about:home"));

        try {
            LinearLayout root = new LinearLayout(this);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setBackgroundColor(Color.parseColor("#F8FAFC"));

            // Omnibox
            LinearLayout omnibox = new LinearLayout(this);
            omnibox.setOrientation(LinearLayout.HORIZONTAL);
            omnibox.setGravity(Gravity.CENTER_VERTICAL);
            omnibox.setBackgroundColor(Color.parseColor("#FFFFFF"));
            omnibox.setPadding(dp(10), dp(8), dp(8), dp(8));

            secBadge = new TextView(this);
            secBadge.setText("HOME");
            secBadge.setTextColor(Color.parseColor("#38BDF8"));
            secBadge.setTextSize(10f);
            secBadge.setTypeface(null, Typeface.BOLD);
            secBadge.setPadding(dp(8), dp(5), dp(8), dp(5));
            secBadge.setBackground(roundBg("#111C30", "#CBD5E1", 99));

            LinearLayout fieldWrap = new LinearLayout(this);
            fieldWrap.setOrientation(LinearLayout.HORIZONTAL);
            fieldWrap.setGravity(Gravity.CENTER_VERTICAL);
            fieldWrap.setBackground(roundBg("#FFFFFF", "#94A3B8", 99));
            fieldWrap.setPadding(dp(4), 0, dp(2), 0);
            LinearLayout.LayoutParams fwLp = new LinearLayout.LayoutParams(0, dp(40), 1f);
            fwLp.setMargins(dp(6), 0, dp(6), 0);
            fieldWrap.setLayoutParams(fwLp);

            urlInput = new EditText(this);
            urlInput.setHint("Cari, URL, sosmed, magnet, PDF...");
            urlInput.setHintTextColor(Color.parseColor("#64748B"));
            urlInput.setTextColor(Color.parseColor("#0F172A"));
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
            clearBtn.setTextColor(Color.parseColor("#475569"));
            clearBtn.setTextSize(16f);
            clearBtn.setBackgroundColor(Color.TRANSPARENT);
            clearBtn.setMinimumWidth(0); clearBtn.setMinWidth(0); clearBtn.setMinHeight(0); clearBtn.setMinimumHeight(0);
            clearBtn.setPadding(dp(4), 0, dp(4), 0);
            clearBtn.setOnClickListener(v -> { if (urlInput != null) urlInput.setText(""); });

            reloadBtn = new Button(this);
            reloadBtn.setText("↻");
            reloadBtn.setTextColor(Color.parseColor("#0F172A"));
            reloadBtn.setTextSize(15f);
            reloadBtn.setBackgroundColor(Color.TRANSPARENT);
            reloadBtn.setMinimumWidth(0); reloadBtn.setMinWidth(0); reloadBtn.setMinHeight(0); reloadBtn.setMinimumHeight(0);
            reloadBtn.setPadding(dp(4), 0, dp(4), 0);
            reloadBtn.setOnClickListener(v -> {
                if (isLoading && webView != null) webView.stopLoading();
                else if (webView != null) webView.reload();
            });

            urlInput.setTextColor(0xFF0F172A);
            urlInput.setHintTextColor(0xFF64748B);
            urlInput.setBackgroundColor(Color.TRANSPARENT);
            urlInput.setTextSize(14.5f);
            urlInput.setSingleLine(true);
            urlInput.setMaxLines(1);
            urlInput.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            urlInput.setSelectAllOnFocus(true);
            urlInput.setPadding(dp(10), dp(4), dp(8), dp(4));
                        if (android.os.Build.VERSION.SDK_INT >= 29) {
                android.graphics.drawable.Drawable cur = roundBg("#0284C7", "#0284C7", 2);
                if (cur instanceof android.graphics.drawable.GradientDrawable) {
                    ((android.graphics.drawable.GradientDrawable) cur).setSize(dp(2), dp(20));
                }
                urlInput.setTextCursorDrawable(cur);
            }
            fieldWrap.addView(urlInput);
            fieldWrap.addView(clearBtn);
            fieldWrap.addView(reloadBtn);

            tabCountBtn = new TextView(this);
            tabCountBtn.setText("1");
            tabCountBtn.setGravity(Gravity.CENTER);
            tabCountBtn.setTextColor(Color.parseColor("#0F172A"));
            tabCountBtn.setTextSize(11f);
            tabCountBtn.setTypeface(null, Typeface.BOLD);
            tabCountBtn.setBackground(roundBg("#F1F5F9", "#38BDF8", 6));
            LinearLayout.LayoutParams tcLp = new LinearLayout.LayoutParams(dp(26), dp(26));
            tcLp.setMargins(0, 0, dp(4), 0);
            tabCountBtn.setLayoutParams(tcLp);
            tabCountBtn.setOnClickListener(v -> showTabDialog());

            Button menuBtn = new Button(this);
            menuBtn.setText("⋮");
            menuBtn.setTextColor(Color.parseColor("#0F172A"));
            menuBtn.setTextSize(16f);
            menuBtn.setBackgroundColor(Color.TRANSPARENT);
            menuBtn.setMinimumWidth(0); menuBtn.setMinWidth(0); menuBtn.setMinHeight(0); menuBtn.setMinimumHeight(0);
            menuBtn.setPadding(dp(6), 0, dp(4), 0);
            menuBtn.setOnClickListener(v -> showMenuDialog());

            omnibox.addView(secBadge);
            omnibox.addView(fieldWrap);
            omnibox.addView(tabCountBtn);
            omnibox.addView(menuBtn);

            progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            progressBar.setMax(100);
            progressBar.setVisibility(View.INVISIBLE);

            // Power strip
            HorizontalScrollView quickScroll = new HorizontalScrollView(this);
            quickScroll.setHorizontalScrollBarEnabled(false);
            quickScroll.setBackgroundColor(Color.parseColor("#E2E8F0"));
            quickScroll.setPadding(dp(8), dp(4), dp(8), dp(4));
            LinearLayout quickBar = new LinearLayout(this);
            quickBar.setOrientation(LinearLayout.HORIZONTAL);

            proxyBadge = new TextView(this);
            proxyBadge.setText("ASM:?");
            proxyBadge.setTextColor(Color.parseColor("#475569"));
            proxyBadge.setTextSize(10f);
            proxyBadge.setTypeface(null, Typeface.BOLD);
            proxyBadge.setPadding(dp(8), dp(5), dp(8), dp(5));
            proxyBadge.setBackground(roundBg("#F1F5F9", "#CBD5E1", 99));
            proxyBadge.setOnClickListener(v -> checkProxyAsync());

            quickBar.addView(proxyBadge);
            quickBar.addView(makeChip("SAVE OFF", "#0E7490", "#FFFFFF", v -> saveOfflinePage()));
            quickBar.addView(makeChip("OFFLINE", "#F1F5F9", "#38BDF8", v -> showOfflineDialog()));
            quickBar.addView(makeChip("MEDIA DL", "#DB2777", "#FFFFFF", v -> showMediaGrabberDialog()));
            quickBar.addView(makeChip("PDF/DOC", "#7C3AED", "#FFFFFF", v -> openDocPicker()));
            quickBar.addView(makeChip("WALLET", "#D97706", "#FFFFFF", v -> showWalletDialog()));
            quickBar.addView(makeChip("READER", "#059669", "#FFFFFF", v -> enableReaderMode()));
            quickBar.addView(makeChip("MD", "#0284C7", "#FFFFFF", v -> navigate("md")));
            quickBar.addView(makeChip("JSON", "#4F46E5", "#FFFFFF", v -> navigate("json")));
            quickBar.addView(makeChip("TORRENT", "#F1F5F9", "#FBBF24", v -> showTorrentDialog()));
            quickScroll.addView(quickBar);

            // Multi-WebView Tab Container (LiveTabPool)
            tabContainer = new android.widget.FrameLayout(this);
            tabContainer.setBackgroundColor(0xFFFFFFFF);
            tabPool = new LiveTabPool(this, tabContainer);
            tabPool.setOnTabShownListener((tabId, shownWv, newlyCreated, savedUrl, savedTitle) -> {
                webView = shownWv;
                if (activeTab >= 0 && activeTab < tabs.size()) {
                    TabItem ti = tabs.get(activeTab);
                    String showUrl = !TextUtils.isEmpty(shownWv.getUrl()) ? shownWv.getUrl() : (!TextUtils.isEmpty(savedUrl) ? savedUrl : ti.url);
                    if ("about:home".equals(ti.url) || (showUrl != null && showUrl.contains("cydhs.local"))) {
                        if (urlInput != null) urlInput.setText("");
                        updateSecurityBadge("home");
                    } else if (!TextUtils.isEmpty(showUrl)) {
                        if (urlInput != null) urlInput.setText(showUrl);
                        updateSecurityBadge(showUrl);
                    }
                }
                if (reloadBtn != null) reloadBtn.setText(isLoading ? "×" : "↻");
            });
            webView = createTabWebView(tabs.get(activeTab).id);
            tabPool.registerExistingWebView(tabs.get(activeTab).id, webView, tabs.get(activeTab).url, tabs.get(activeTab).title);

            // Bottom nav
            LinearLayout bottomNav = new LinearLayout(this);
            bottomNav.setOrientation(LinearLayout.HORIZONTAL);
            bottomNav.setGravity(Gravity.CENTER);
            bottomNav.setBackgroundColor(Color.parseColor("#E2E8F0"));
            bottomNav.setPadding(dp(8), dp(6), dp(8), dp(8));

            bottomNav.addView(makeNavBtn("←", v -> { if (webView != null && webView.canGoBack()) webView.goBack(); }));
            bottomNav.addView(makeNavBtn("→", v -> { if (webView != null && webView.canGoForward()) webView.goForward(); }));
            bottomNav.addView(makeNavBtn("⌂", v -> openTabUrl("about:home")));
            bottomNav.addView(makeNavBtn("+Tab", v -> newTab("about:home")));
            bottomNav.addView(makeNavBtn("★", v -> saveBookmark()));

            root.addView(omnibox, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            root.addView(progressBar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3)));
            DailyFeaturesPack.polishAndAugmentQuickBar(MainActivity.this, quickScroll, webView, () -> DownloadQueueManager.showQueueDialog(MainActivity.this), () -> BrowserPowerPack.showPowerMenu(MainActivity.this, webView, (ok, label) -> { downloadLog.add(0, (ok ? "OK: " : "FAIL: ") + label); saveState(); }, () -> EmbeddedMediaEngine.showDownloadSheet(MainActivity.this, webView, webView != null ? webView.getUrl() : "", mediaLinks, (ok, label) -> { downloadLog.add(0, (ok ? "OK: " : "FAIL: ") + label); saveState(); })));
        root.addView(quickScroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            root.addView(tabContainer, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            root.addView(bottomNav, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            setContentView(root);
            updateTabCount();

            Intent intent = getIntent();
            if (intent != null && Intent.ACTION_VIEW.equals(intent.getAction()) && intent.getData() != null) {
                Uri data = intent.getData();
                if ("application/pdf".equals(intent.getType()) || data.toString().toLowerCase().endsWith(".pdf")) {
                    openPdfUri(data);
                } else {
                    openTabUrl(data.toString());
                }
            } else {
                openTabUrl(tabs.get(activeTab).url);
            }
            checkProxyAsync();
        } catch (Throwable t) {
            Log.e("CYdhSBrowser", "init error", t);
            TextView tv = new TextView(this);
            tv.setText("INIT ERROR:\n" + Log.getStackTraceString(t));
            tv.setTextColor(Color.parseColor("#FCA5A5"));
            tv.setBackgroundColor(Color.parseColor("#F8FAFC"));
            tv.setPadding(24, 24, 24, 24);
            setContentView(tv);
        }
    }

    private void openDocPicker() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        startActivityForResult(i, 901);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (BrowserEssentialsHelper.handleActivityResult(this, requestCode, resultCode, data)) return;
        if (SessionBackupManager.handleActivityResult(this, requestCode, resultCode, data)) return;
        if (QrToolActivity.handleScanResult(this, requestCode, resultCode, data)) return;
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == 901 && resultCode == RESULT_OK && data != null && data.getData() != null) {
            Uri uri = data.getData();
            String mime = getContentResolver().getType(uri);
            if ("application/pdf".equals(mime) || uri.toString().toLowerCase().endsWith(".pdf")) {
                openPdfUri(uri);
            } else {
                openTextDocument(uri);
            }
        }
    }

    private void openPdfUri(Uri uri) {
        try {
            ParcelFileDescriptor pfd = getContentResolver().openFileDescriptor(uri, "r");
            if (pfd == null) return;
            PdfRenderer renderer = new PdfRenderer(pfd);
            final int[] pageIdx = {0};

            LinearLayout box = new LinearLayout(this);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setBackgroundColor(Color.parseColor("#F8FAFC"));
            ImageView iv = new ImageView(this);
            iv.setAdjustViewBounds(true);
            box.addView(iv);

            AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle("PDF Reader (1/" + renderer.getPageCount() + ")")
                .setView(box)
                .setPositiveButton("Next", null)
                .setNegativeButton("Prev", null)
                .setNeutralButton("Tutup", (d, w) -> {
                    try { renderer.close(); pfd.close(); } catch (Exception ignored) { }
                })
                .create();

            dlg.setOnShowListener(dialog -> {
                renderPdfPage(renderer, 0, iv, dlg);
                dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                    if (pageIdx[0] + 1 < renderer.getPageCount()) {
                        pageIdx[0]++;
                        renderPdfPage(renderer, pageIdx[0], iv, dlg);
                    }
                });
                dlg.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(v -> {
                    if (pageIdx[0] > 0) {
                        pageIdx[0]--;
                        renderPdfPage(renderer, pageIdx[0], iv, dlg);
                    }
                });
            });
            dlg.show();
        } catch (Exception e) {
            Toast.makeText(this, "Gagal buka PDF", Toast.LENGTH_SHORT).show();
        }
    }

    private void renderPdfPage(PdfRenderer renderer, int index, ImageView iv, AlertDialog dlg) {
        PdfRenderer.Page page = renderer.openPage(index);
        Bitmap bmp = Bitmap.createBitmap(page.getWidth() * 2, page.getHeight() * 2, Bitmap.Config.ARGB_8888);
        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
        page.close();
        iv.setImageBitmap(bmp);
        dlg.setTitle("PDF Reader (" + (index + 1) + "/" + renderer.getPageCount() + ")");
    }

    private void openTextDocument(Uri uri) {
        try (InputStream is = getContentResolver().openInputStream(uri);
             BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            StringBuilder sb = new StringBuilder();
            String line;
            int lines = 0;
            while ((line = br.readLine()) != null && lines < 1200) {
                sb.append(line).append("\n");
                lines++;
            }
            String esc = sb.toString().replace("&", "&amp;").replace("<", "&lt;");
            String html = "<!doctype html><html><body style='background:#F8FAFC;color:#0F172A;font-family:monospace;padding:16px'><pre>" + esc + "</pre></body></html>";
            webView.loadDataWithBaseURL("file://doc", html, "text/html", "UTF-8", null);
        } catch (Exception e) {
            Toast.makeText(this, "Gagal baca dokumen", Toast.LENGTH_SHORT).show();
        }
    }

    private void enableReaderMode() {
        webView.evaluateJavascript(
            "(function(){var t=(document.querySelector('article')||document.body).innerText;" +
            "document.body.innerHTML='<div style=\"max-width:720px;margin:auto;padding:24px;font-family:sans-serif;line-height:1.7;color:#0F172A;background:#F8FAFC\">'+t.replace(/\\n/g,'<br>')+'</div>';})()",
            null
        );
    }

    private void showMediaGrabberDialog() {
        String curUrl = tabs.get(activeTab).url;
        String ytdlpCmd = "yt-dlp -f 'bv*+ba/b' --merge-output-format mp4 -P /sdcard/Download '" + curUrl.replace("'", "'\\''") + "'";
        List<String> items = new ArrayList<>();
        items.add("⬇ Download Pro di APK (yt-dlp + FFmpeg)");
        items.addAll(mediaLinks);

        new AlertDialog.Builder(this)
            .setTitle("Media & Social Downloader")
            .setItems(items.toArray(new String[0]), (d, i) -> {
                if (i == 0) {
                    EmbeddedMediaEngine.showDownloadSheet(MainActivity.this, webView, curUrl, mediaLinks, (ok, label) -> {
                        downloadLog.add(0, (ok ? "OK: " : "FAIL: ") + label);
                        saveState();
                    });
                } else {
                    enqueueDownload(items.get(i), null, null);
                }
            })
            .setNeutralButton("Salin yt-dlp", (d, w) -> copyText("YTDLP", ytdlpCmd))
            .show();
    }

    private void showWalletDialog() {
        String[] chains = {"Ethereum (0x1)", "BNB Smart Chain (0x38)", "Polygon (0x89)", "Arbitrum (0xa4b1)"};
        String[] ids = {"0x1", "0x38", "0x89", "0xa4b1"};
        new AlertDialog.Builder(this)
            .setTitle("Web3 Wallet · " + walletAddress.substring(0, 8) + "…")
            .setItems(chains, (d, i) -> {
                activeChain = ids[i];
                Toast.makeText(this, "Chain: " + chains[i], Toast.LENGTH_SHORT).show();
            })
            .setPositiveButton("Set Address", (d, w) -> {
                EditText ed = new EditText(this);
                ed.setText(walletAddress);
                new AlertDialog.Builder(this).setTitle("Public Address").setView(ed)
                    .setPositiveButton("Simpan", (d2, w2) -> {
                        String v = ed.getText().toString().trim();
                        if (!v.isEmpty()) { walletAddress = v; saveState(); }
                    }).show();
            })
            .setNegativeButton(web3Enabled ? "Disable Bridge" : "Enable Bridge", (d, w) -> web3Enabled = !web3Enabled)
            .show();
    }

    private void showWalletPrompt(String action, String detail) {
        new AlertDialog.Builder(this)
            .setTitle("Web3 Sign Request")
            .setMessage(action + "\nChain: " + activeChain + "\n\n" + detail)
            .setPositiveButton("Approve (Hand-off)", (d, w) -> {
                try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("wc:"))); }
                catch (Exception e) { Toast.makeText(this, "Buka wallet eksternal untuk tanda tangan", Toast.LENGTH_SHORT).show(); }
            })
            .setNegativeButton("Reject", null)
            .show();
    }

    private WebView createTabWebView(String tabId) {
        final WebView wv = new WebView(this);
        wv.setBackgroundColor(0xFFFFFFFF);
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true);
        wv.addJavascriptInterface(new Web3Bridge(), "CYdhSBridge");
        MediaOverlayManager.attachBridge(MainActivity.this, wv);
        applyWebSettingsTo(wv);
            wv.setDownloadListener((url, userAgent, contentDisposition, mimetype, contentLength) -> {
                if (BlobDownloadHelper.handleDownloadStart(MainActivity.this, url, userAgent, contentDisposition, mimetype)) return;
                if (url != null && (url.startsWith("magnet:") || url.endsWith(".torrent") || "application/x-bittorrent".equals(mimetype))) {
                    handleTorrent(url);
                    return;
                }
                enqueueDownload(url, contentDisposition, mimetype);
            });

            wv.setWebViewClient(new WebViewClient() {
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
            String __u = (request != null && request.getUrl() != null) ? request.getUrl().toString() : "";
            android.webkit.WebResourceResponse __blk = BrowserPowerPack.blockIfAd(__u, cydhsPageHost);
            if (__blk != null) return __blk;
            if (BrowserPowerPack.isSniffableMediaUrl(__u)) {
                runOnUiThread(() -> { if (mediaLinks != null && !mediaLinks.contains(__u)) { mediaLinks.add(0, __u); if (mediaLinks.size() > 40) mediaLinks.remove(mediaLinks.size() - 1); } });
            }
                    if (request != null && request.getUrl() != null) {
                        String urlStr = request.getUrl().toString();
                        String host = request.getUrl().getHost();
                        if (false && adBlock && host != null && isAdHost(host)) {
                            return new WebResourceResponse("text/plain", "utf-8", new ByteArrayInputStream(new byte[0]));
                        }
                        if (urlStr.contains(".mp4") || urlStr.contains(".m3u8") || urlStr.contains(".mp3") || urlStr.contains(".webm")) {
                            if (!mediaLinks.contains(urlStr)) mediaLinks.add(0, urlStr);
                        }
                    }
                    return super.shouldInterceptRequest(view, request);
                }

                @Override
                public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
        if (DeepLinkHelper.handle(view.getContext(), view, request)) return true;
                    Uri u = request.getUrl();
                    if (u == null) return false;
                    String scheme = u.getScheme();
                    if ("magnet".equals(scheme) || u.toString().endsWith(".torrent")) {
                        handleTorrent(u.toString());
                        return true;
                    }
                    if ("http".equals(scheme) || "https".equals(scheme) || "file".equals(scheme)) return false;
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW, u));
                        return true;
                    } catch (Exception ignored) { return false; }
                }

                @Override
                public void onPageStarted(WebView view, String url, Bitmap favicon) {
                BrowserEssentialsHelper.onPageStarted(BrowserEssentialsHelper.activityOf(view), view, url);
            try { String __ch = (url != null) ? android.net.Uri.parse(url).getHost() : ""; cydhsPageHost = (__ch != null) ? __ch.toLowerCase(java.util.Locale.ROOT) : ""; } catch (Exception ignored) {}
                    if (view == wv) {
                        isLoading = true;
                        if (reloadBtn != null) reloadBtn.setText("×");
                        updateSecurityBadge(url);
                    }
                }

                @Override
                public void onPageFinished(WebView view, String url) {
        if (!incognito) {
            ChromeSessionManager.flushCookiesQuietly();
            ChromeSessionManager.saveLastUrl(MainActivity.this, url);
        }
                BrowserEssentialsHelper.onPageFinished(BrowserEssentialsHelper.activityOf(view), view, url);
                SleepTimerManager.setActiveWebView(MainActivity.this, view);
                SessionBackupManager.recordVisit(MainActivity.this, url, view.getTitle());
                SessionBackupManager.maybeRestoreOnce(MainActivity.this, view);
                MediaOverlayManager.injectOverlay(MainActivity.this, view, url);
            try { String __ch = (url != null) ? android.net.Uri.parse(url).getHost() : ""; cydhsPageHost = (__ch != null) ? __ch.toLowerCase(java.util.Locale.ROOT) : ""; } catch (Exception ignored) {}
            if (view != null) view.evaluateJavascript(BrowserPowerPack.buildPowerInjectJs(url), null);
                    LiveTabPool.onPageFinished(view, url);
                    if (view == wv) {
                        isLoading = false;
                        if (reloadBtn != null) reloadBtn.setText("↻");
                    }
                    if (web3Enabled && view != null) {
                        view.evaluateJavascript(
                            "window.ethereum=window.ethereum||{isMetaMask:true,chainId:()=>CYdhSBridge.chainId()," +
                            "request:async(a)=>{if(a&&a.method==='eth_requestAccounts')return JSON.parse(CYdhSBridge.requestAccounts());" +
                            "if(a&&a.method==='eth_chainId')return CYdhSBridge.chainId();" +
                            "if(a&&a.method==='personal_sign'){CYdhSBridge.signMessage(JSON.stringify(a.params));return '0x0';}return null;}};",
                            null
                        );
                        view.evaluateJavascript(
                            "document.querySelectorAll('video,audio,source').forEach(el=>{if(el.src)CYdhSBridge.captureMedia(el.src);});",
                            null
                        );
                    }
                    if (url != null && !url.contains("cydhs.local") && !url.startsWith("data:") && !url.startsWith("file://")) {
                        if (!url.startsWith(PROXY_BASE)) {
                            if (view == wv && activeTab >= 0 && activeTab < tabs.size()) {
                                TabItem cur = tabs.get(activeTab);
                                cur.url = url;
                                if (!TextUtils.isEmpty(view.getTitle())) cur.title = view.getTitle();
                                if (urlInput != null) urlInput.setText(url);
                            }
                            if (!incognito) addHistory(url);
                        }
                    }
                    if (view == wv) updateSecurityBadge(url);
                }
            });

            wv.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onCreateWindow(android.webkit.WebView _v, boolean _d, boolean _g, android.os.Message _m) {
        if (!incognito) {
            return ChromeSessionManager.handleCreateWindowPopup(MainActivity.this, _v, _m);
        }
                return BrowserEssentialsHelper.handleCreateWindow(BrowserEssentialsHelper.activityOf(_v), _v, _d, _g, _m);
            }

            @Override
            public boolean onShowFileChooser(android.webkit.WebView _v, android.webkit.ValueCallback<android.net.Uri[]> _cb, android.webkit.WebChromeClient.FileChooserParams _fp) {
                return BrowserEssentialsHelper.handleFileChooser(BrowserEssentialsHelper.activityOf(_v), _cb, _fp);
            }

            @Override
            public void onShowCustomView(android.view.View _cv, android.webkit.WebChromeClient.CustomViewCallback _cb) {
                BrowserEssentialsHelper.onShowCustomView(MainActivity.this, _cv, _cb);
            }

            @Override
            public void onHideCustomView() {
                BrowserEssentialsHelper.onHideCustomView(MainActivity.this);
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
                BrowserEssentialsHelper.handlePermissionRequest(MainActivity.this, _r);
            }

            @Override
            public void onGeolocationPermissionsShowPrompt(String _o, android.webkit.GeolocationPermissions.Callback _cb) {
                BrowserEssentialsHelper.handleGeolocationPrompt(MainActivity.this, _o, _cb);
            }

                @Override
                public void onProgressChanged(WebView view, int newProgress) {
                    if (progressBar == null || view != wv) return;
                    if (newProgress < 100) {
                        progressBar.setVisibility(View.VISIBLE);
                        progressBar.setProgress(newProgress);
                    } else {
                        progressBar.setVisibility(View.INVISIBLE);
                    }
                }
                @Override
                public void onReceivedTitle(WebView view, String title) {
                    if (!TextUtils.isEmpty(title) && view == wv && activeTab >= 0 && activeTab < tabs.size()) {
                        tabs.get(activeTab).title = title;
                    }
                }
            });

        return wv;
    }

    private void applyWebSettingsTo(WebView wv) {
        if (wv == null) return;
        WebSettings ws = wv.getSettings();
        ws.setJavaScriptEnabled(true);
        BrowserEssentialsHelper.configureWebView(wv);
        ws.setDomStorageEnabled(true);
        ws.setUseWideViewPort(true);
        ws.setLoadWithOverviewMode(true);
        ws.setBuiltInZoomControls(true);
        ws.setDisplayZoomControls(false);
        ws.setAllowFileAccess(true);
        ws.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        if (!incognito) {
            ChromeSessionManager.applyPersistentChromeSettings(wv, this);
            ws.setUserAgentString(ChromeSessionManager.buildCleanChromeUa(
                    desktopMode ? DESKTOP_UA : ws.getUserAgentString(), desktopMode));
        } else {
            ws.setUserAgentString(desktopMode ? DESKTOP_UA : null);
        }
        ws.setCacheMode(incognito ? WebSettings.LOAD_NO_CACHE : WebSettings.LOAD_DEFAULT);
    }

    private void applyWebSettings() {
        applyWebSettingsTo(webView);
    }

    private boolean isAdHost(String host) {
        for (String h : AD_HOSTS) if (host.equals(h) || host.endsWith("." + h)) return true;
        return false;
    }

    private void saveOfflinePage() {
        if (webView == null) return;
        File dir = new File(getExternalFilesDir(null), "offline_pages");
        if (!dir.exists()) dir.mkdirs();
        String stamp = String.valueOf(System.currentTimeMillis());
        webView.saveWebArchive(new File(dir, "page_" + stamp + ".mht").getAbsolutePath());
        webView.evaluateJavascript("(function(){return document.documentElement.outerHTML;})()", html -> {
            File snap = new File(dir, "page_" + stamp + ".html");
            try (FileOutputStream fos = new FileOutputStream(snap)) {
                String clean = (html != null && html.length() > 2) ? html : HOME_HTML;
                if (clean.startsWith("\"") && clean.endsWith("\"")) {
                    clean = clean.substring(1, clean.length() - 1).replace("\\u003C", "<").replace("\\\"", "\"").replace("\\n", "\n");
                }
                fos.write(clean.getBytes(StandardCharsets.UTF_8));
            } catch (Exception ignored) { }
            OfflinePage op = new OfflinePage();
            op.title = !TextUtils.isEmpty(webView.getTitle()) ? webView.getTitle() : tabs.get(activeTab).title;
            op.sourceUrl = tabs.get(activeTab).url;
            op.filePath = snap.getAbsolutePath();
            op.savedAt = System.currentTimeMillis();
            offlinePages.add(0, op);
            saveState();
            Toast.makeText(this, "Tersimpan offline (MHT + HTML)", Toast.LENGTH_SHORT).show();
        });
    }

    private void showOfflineDialog() {
        if (offlinePages.isEmpty()) { Toast.makeText(this, "Belum ada halaman offline", Toast.LENGTH_SHORT).show(); return; }
        String[] labels = new String[offlinePages.size()];
        for (int i = 0; i < offlinePages.size(); i++) labels[i] = offlinePages.get(i).title + "\n" + offlinePages.get(i).sourceUrl;
        new AlertDialog.Builder(this).setTitle("Offline Pages").setItems(labels, (d, i) -> openTabUrl("file://" + offlinePages.get(i).filePath)).show();
    }

    private void enqueueDownload(String url, String mime) {
        enqueueDownload(url, null, mime);
    }
    private void enqueueDownload(String url, String contentDisposition, String mime) {
        DirectMediaDownloader.download(this, webView, url, contentDisposition, mime, (ok, label) -> {
            runOnUiThread(() -> {
                if (!TextUtils.isEmpty(label)) {
                    downloadLog.add(0, (ok ? "OK: " : "FAIL: ") + label);
                    saveState();
                }
            });
        });
    }
    private void showDownloadsDialog() {
        if (downloadLog.isEmpty()) { Toast.makeText(this, "Kosong", Toast.LENGTH_SHORT).show(); return; }
        new AlertDialog.Builder(this).setTitle("Downloads").setItems(downloadLog.toArray(new String[0]), (d, i) -> copyText("DL", downloadLog.get(i))).show();
    }

    private void handleTorrent(String link) {
        copyText("TORRENT", link);
        String cmd = "aria2c --dir=/sdcard/Download '" + link.replace("'", "'\\''") + "'";
        new AlertDialog.Builder(this)
            .setTitle("Torrent / Magnet")
            .setMessage("Disalin ke clipboard.\n\nTermux:\n" + cmd)
            .setPositiveButton("Buka Client", (d, w) -> {
                try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(link))); }
                catch (Exception e) { Toast.makeText(this, "CLI aria2c disalin", Toast.LENGTH_SHORT).show(); }
            })
            .setNegativeButton("Tutup", null).show();
    }

    private void showTorrentDialog() {
        EditText ed = new EditText(this);
        ed.setHint("magnet:?xt=urn:btih:... atau .torrent");
        new AlertDialog.Builder(this).setTitle("Torrent Hand-off").setView(ed)
            .setPositiveButton("Proses", (d, w) -> handleTorrent(ed.getText().toString().trim())).show();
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
        if (raw.startsWith("magnet:") || raw.endsWith(".torrent")) { handleTorrent(raw); return; }
        if ("about:home".equals(raw)) raw = SearchEngineHelper.getHomeUrl(MainActivity.this);
        if (!raw.startsWith("http://") && !raw.startsWith("https://") && !raw.startsWith("file://")) {
            if (raw.contains(" ") || !raw.contains(".")) {
                raw = SearchEngineHelper.resolveInput(MainActivity.this, raw);
            } else raw = "https://" + raw;
        }
        if ("web".equals(mode)) openTabUrl(raw);
        else {
            updateSecurityBadge("asm");
            try { webView.loadUrl(PROXY_BASE + "?mode=" + mode + "&url=" + URLEncoder.encode(raw, "UTF-8")); }
            catch (Exception e) { openTabUrl(raw); }
        }
    }

    private void switchToTab(int idx) {
        if (idx < 0 || idx >= tabs.size()) return;
        activeTab = idx;
        updateTabCount();
        TabItem ti = tabs.get(activeTab);
        if (tabPool != null) {
            String goUrl = "about:home".equals(ti.url) ? "" : ti.url;
            WebView w = tabPool.switchTo(ti.id, goUrl, id -> createTabWebView(id), !TextUtils.isEmpty(goUrl));
            if (w != null) {
                webView = w;
                if ("about:home".equals(ti.url) && TextUtils.isEmpty(w.getUrl())) {
                    openTabUrl("about:home");
                }
            }
        } else {
            openTabUrl(ti.url);
        }
    }

    private void closeTabAt(int idx) {
        if (idx < 0 || idx >= tabs.size()) return;
        TabItem removed = tabs.remove(idx);
        if (tabPool != null) tabPool.removeTab(removed.id);
        if (tabs.isEmpty()) {
            tabs.add(new TabItem("New Tab", "about:home"));
            activeTab = 0;
            switchToTab(0);
            openTabUrl("about:home");
            return;
        }
        if (activeTab >= tabs.size()) activeTab = tabs.size() - 1;
        else if (idx < activeTab) activeTab--;
        switchToTab(activeTab);
    }

    private void newTab(String url) {
        if (tabs.size() >= MAX_TABS) { Toast.makeText(this, "Maks " + MAX_TABS + " tab", Toast.LENGTH_SHORT).show(); return; }
        TabItem ti = new TabItem("New Tab", url);
        tabs.add(ti);
        activeTab = tabs.size() - 1;
        updateTabCount();
        if (tabPool != null) {
            WebView w = tabPool.switchTo(ti.id, "", id -> createTabWebView(id), false);
            if (w != null) webView = w;
        }
        openTabUrl(url);
    }

    private void showTabDialog() {
        String[] labels = new String[tabs.size()];
        for (int i = 0; i < tabs.size(); i++) {
            TabItem t = tabs.get(i);
            String pin = (tabPool != null && tabPool.isPinned(t.id)) ? "📌 " : "";
            String nm = TextUtils.isEmpty(t.title) ? t.url : t.title;
            labels[i] = (i == activeTab ? "● " : "") + pin + nm;
        }
        new AlertDialog.Builder(this)
            .setTitle("Tabs (" + tabs.size() + ") • Anti-Refresh")
            .setItems(labels, (d, i) -> switchToTab(i))
            .setPositiveButton("Tab Baru", (d, w) -> newTab("about:home"))
            .setNeutralButton("Tutup Tab Ini", (d, w) -> closeTabAt(activeTab))
            .setNegativeButton("RAM / Pin", (d, w) -> LiveTabPool.showSettingsDialog(this))
            .show();
    }

    private void showMenuDialog() {
        String[] items = {
            "Save Offline Page", "Offline Pages", "Buka PDF / Dokumen", "⚡ Power Pack & Download Pro",
            "Web3 Wallet", "Reader Mode", "Bookmarks", "History", "Downloads", "Torrent / Magnet",
            "Find in Page", (desktopMode ? "✓ " : "") + "Desktop Mode",
            (incognito ? "✓ " : "") + "Incognito", (adBlock ? "✓ " : "") + "AdBlock", "Share URL"
        };
        new AlertDialog.Builder(this).setTitle("CYdhSBrowser v3.0").setItems(items, (d, which) -> {
            switch (which) {
                case 0: saveOfflinePage(); break;
                case 1: showOfflineDialog(); break;
                case 2: openDocPicker(); break;
                case 3: BrowserPowerPack.showPowerMenu(MainActivity.this, webView, (ok, label) -> { downloadLog.add(0, (ok ? "OK: " : "FAIL: ") + label); saveState(); }, () -> EmbeddedMediaEngine.showDownloadSheet(MainActivity.this, webView, webView != null ? webView.getUrl() : "", mediaLinks, (ok, label) -> { downloadLog.add(0, (ok ? "OK: " : "FAIL: ") + label); saveState(); })); break;
                case 4: showWalletDialog(); break;
                case 5: enableReaderMode(); break;
                case 6: showBookmarksDialog(); break;
                case 7: showHistoryDialog(); break;
                case 8: showDownloadsDialog(); break;
                case 9: showTorrentDialog(); break;
                case 10: showFindDialog(); break;
                case 11: desktopMode = !desktopMode; applyWebSettings(); webView.reload(); break;
                case 12: incognito = !incognito; applyWebSettings(); break;
                case 13: adBlock = !adBlock; break;
                case 14:
                    Intent sh = new Intent(Intent.ACTION_SEND);
                    sh.setType("text/plain");
                    sh.putExtra(Intent.EXTRA_TEXT, tabs.get(activeTab).url);
                    startActivity(Intent.createChooser(sh, "Bagikan"));
                    break;
            }
        }).show();
    }

    private void showFindDialog() {
        EditText ed = new EditText(this);
        new AlertDialog.Builder(this).setTitle("Find in Page").setView(ed)
            .setPositiveButton("Cari", (d, w) -> webView.findAllAsync(ed.getText().toString()))
            .setNegativeButton("Clear", (d, w) -> webView.clearMatches()).show();
    }

    private void saveBookmark() {
        String u = tabs.get(activeTab).url;
        if (TextUtils.isEmpty(u) || "about:home".equals(u) || u.startsWith("file://")) return;
        bookmarks.remove(u); bookmarks.add(0, u); saveState();
        Toast.makeText(this, "Bookmark tersimpan", Toast.LENGTH_SHORT).show();
    }

    private void showBookmarksDialog() {
        if (bookmarks.isEmpty()) return;
        String[] arr = bookmarks.toArray(new String[0]);
        new AlertDialog.Builder(this).setTitle("Bookmarks").setItems(arr, (d, i) -> openTabUrl(arr[i])).show();
    }

    private void addHistory(String u) {
        history.remove(u); history.add(0, u);
        if (history.size() > 60) history.remove(history.size() - 1);
        saveState();
    }

    private void showHistoryDialog() {
        if (history.isEmpty()) return;
        String[] arr = history.toArray(new String[0]);
        new AlertDialog.Builder(this).setTitle("History").setItems(arr, (d, i) -> openTabUrl(arr[i])).show();
    }

    private void loadState() {
        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        walletAddress = sp.getString("wallet_addr", walletAddress);
        activeChain = sp.getString("chain_id", activeChain);
        Set<String> bm = sp.getStringSet("bookmarks", null);
        if (bm != null) bookmarks.addAll(bm);
        else { bookmarks.add("https://react.dev"); bookmarks.add("https://github.com/cydhs14/CYdhSBrowser"); }
        Set<String> hs = sp.getStringSet("history", null);
        if (hs != null) history.addAll(hs);
        Set<String> dl = sp.getStringSet("downloads", null);
        if (dl != null) downloadLog.addAll(dl);
        try {
            JSONArray arr = new JSONArray(sp.getString("offline_pages", "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                OfflinePage p = new OfflinePage();
                p.title = o.optString("title"); p.sourceUrl = o.optString("url"); p.filePath = o.optString("path"); p.savedAt = o.optLong("ts");
                if (new File(p.filePath).exists()) offlinePages.add(p);
            }
        } catch (Exception ignored) { }
    }

    private void saveState() {
        JSONArray arr = new JSONArray();
        for (OfflinePage p : offlinePages) {
            try {
                JSONObject o = new JSONObject();
                o.put("title", p.title); o.put("url", p.sourceUrl); o.put("path", p.filePath); o.put("ts", p.savedAt);
                arr.put(o);
            } catch (Exception ignored) { }
        }
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putString("wallet_addr", walletAddress).putString("chain_id", activeChain)
            .putStringSet("bookmarks", new LinkedHashSet<>(bookmarks))
            .putStringSet("history", new LinkedHashSet<>(history))
            .putStringSet("downloads", new LinkedHashSet<>(downloadLog))
            .putString("offline_pages", arr.toString()).apply();
    }

    private void updateSecurityBadge(String url) {
        if (secBadge == null) return;
        if (incognito) { secBadge.setText("INC"); secBadge.setTextColor(Color.parseColor("#C084FC")); }
        else if ("home".equals(url) || "about:home".equals(url)) { secBadge.setText("HOME"); secBadge.setTextColor(Color.parseColor("#38BDF8")); }
        else if ("asm".equals(url) || (url != null && url.startsWith(PROXY_BASE))) { secBadge.setText("ASM"); secBadge.setTextColor(Color.parseColor("#34D399")); }
        else if (url != null && url.startsWith("file://")) { secBadge.setText("OFF"); secBadge.setTextColor(Color.parseColor("#22D3EE")); }
        else if (url != null && url.startsWith("https://")) { secBadge.setText("LOCK"); secBadge.setTextColor(Color.parseColor("#4ADE80")); }
        else { secBadge.setText("HTTP"); secBadge.setTextColor(Color.parseColor("#FBBF24")); }
    }

    private void updateTabCount() { if (tabCountBtn != null) tabCountBtn.setText(String.valueOf(tabs.size())); }

    private void checkProxyAsync() {
        new Thread(() -> {
            boolean ok = false;
            try {
                HttpURLConnection conn = (HttpURLConnection) new URL(PROXY_ORIGIN).openConnection();
                conn.setConnectTimeout(900); conn.setReadTimeout(900);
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
        b.setText(label); b.setAllCaps(false); b.setTextSize(11f); b.setTypeface(null, Typeface.BOLD);
        b.setTextColor(Color.parseColor(fg)); b.setBackground(roundBg(bg, bg, 99));
        b.setPadding(dp(11), 0, dp(11), 0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(28));
        lp.setMargins(0, 0, dp(6), 0); b.setLayoutParams(lp); b.setOnClickListener(click);
        return b;
    }

    private Button makeNavBtn(String label, View.OnClickListener click) {
        Button b = new Button(this);
        b.setText(label); b.setAllCaps(false); b.setTextSize(14f); b.setTextColor(Color.parseColor("#0F172A"));
        b.setBackgroundColor(Color.TRANSPARENT);
        b.setLayoutParams(new LinearLayout.LayoutParams(0, dp(38), 1f)); b.setOnClickListener(click);
        return b;
    }

    private GradientDrawable roundBg(String fillHex, String strokeHex, int radiusDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor(fillHex)); gd.setStroke(dp(1), Color.parseColor(strokeHex));
        gd.setCornerRadius(dp(radiusDp)); return gd;
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private void hideKeyboard() {
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null && urlInput != null) imm.hideSoftInputFromWindow(urlInput.getWindowToken(), 0);
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) webView.goBack();
        else super.onBackPressed();
    }

    @Override
    public void onPictureInPictureModeChanged(boolean isInPictureInPictureMode, android.content.res.Configuration newConfig) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig);
        DailyFeaturesPack.onPipModeChanged(isInPictureInPictureMode, findViewById(android.R.id.content), webView);
    }

    @Override
    protected void onNewIntent(android.content.Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        BrowserEssentialsHelper.onNewIntent(this, intent);
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        LiveTabPool.onTrimMemory(level);
    }

    @Override
    protected void onDestroy() {
        LiveTabPool.destroyActive();
        super.onDestroy();
    }

    @Override
    protected void onResume() {
        super.onResume();
        ChromeSessionManager.startAutoFlushLoop();
        if (!incognito) {
            ChromeSessionManager.attachFloatingSessionButton(this, () -> webView);
        }
    }
}
