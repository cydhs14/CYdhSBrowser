package com.cydhs.browser;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.app.KeyguardManager;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.net.http.SslError;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.GeolocationPermissions;
import android.webkit.HttpAuthHandler;
import android.webkit.JsPromptResult;
import android.webkit.JsResult;
import android.webkit.PermissionRequest;
import android.webkit.SslErrorHandler;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;

public class BrowserEssentialsHelper {

    public static final int REQ_FILE_CHOOSER = 5061;
    public static final int REQ_LOCK_AUTH = 5062;

    private static final String PREF = "cydhs_essentials_v62";
    private static final String KEY_PULL_REFRESH = "pull_refresh";
    private static final String KEY_AUTO_HIDE = "auto_hide_bar";
    private static final String KEY_LOCK_MAIN = "lock_main";
    private static final String KEY_LOCK_INC = "lock_inc";
    private static final String KEY_INC_SECURE = "inc_flag_secure";

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Map<WebView, Boolean> ENHANCED = new WeakHashMap<>();
    private static final Map<Activity, WeakReference<TextView>> BADGE_MAP = new WeakHashMap<>();
    private static final Map<Activity, TextView> PULL_PILL = new WeakHashMap<>();
    private static final Map<Activity, Long> LAST_HIDE_TOGGLE = new WeakHashMap<>();

    private static ValueCallback<Uri[]> fileCallback = null;
    private static String pendingIntentUrl = null;
    private static long unlockedUntilMs = 0L;
    private static boolean recreating = false;

    private static View fullscreenView = null;
    private static WebChromeClient.CustomViewCallback fullscreenCb = null;
    private static int savedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED;
    private static int savedSysUi = 0;

    public static Activity activityOf(Context ctx) {
        Context c = ctx;
        int guard = 0;
        while (c instanceof ContextWrapper && guard++ < 12) {
            if (c instanceof Activity) return (Activity) c;
            c = ((ContextWrapper) c).getBaseContext();
        }
        return null;
    }

    public static Activity activityOf(View view) {
        return view != null ? activityOf(view.getContext()) : null;
    }

    public static void configureWebView(WebView wv) {
        if (wv == null) return;
        try {
            WebSettings ws = wv.getSettings();
            ws.setSupportMultipleWindows(true);
            ws.setJavaScriptCanOpenWindowsAutomatically(true);
        } catch (Throwable ignored) {}
    }

    public static void captureIntent(Activity act, Intent intent) {
        if (intent == null) return;
        if (Intent.ACTION_VIEW.equals(intent.getAction())) {
            String u = intent.getDataString();
            if (!TextUtils.isEmpty(u) && (u.startsWith("http://") || u.startsWith("https://"))) {
                pendingIntentUrl = u;
            }
        }
    }

    public static void onNewIntent(Activity act, Intent intent) {
        captureIntent(act, intent);
        WebView wv = SleepTimerManager.getActiveWebView();
        if (wv != null && !TextUtils.isEmpty(pendingIntentUrl)) {
            String u = pendingIntentUrl;
            pendingIntentUrl = null;
            wv.loadUrl(u);
        }
    }

    private static void checkAndConsumeIntentUrl(Activity act, WebView wv) {
        if (wv == null || TextUtils.isEmpty(pendingIntentUrl)) return;
        String u = pendingIntentUrl;
        pendingIntentUrl = null;
        wv.post(() -> wv.loadUrl(u));
    }

    public static void applyIncognitoSecurity(Activity act) {
        if (act == null) return;
        boolean sec = act.getSharedPreferences(PREF, Context.MODE_PRIVATE).getBoolean(KEY_INC_SECURE, true);
        if (sec && act.getWindow() != null) {
            act.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        }
        maybePromptLock(act, true);
    }

    public static void maybePromptLock(Activity act, boolean isIncognito) {
        if (act == null || !isAlive(act)) return;
        SharedPreferences sp = act.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        boolean need = isIncognito ? sp.getBoolean(KEY_LOCK_INC, false) : sp.getBoolean(KEY_LOCK_MAIN, false);
        if (!need || System.currentTimeMillis() < unlockedUntilMs) return;
        if (Build.VERSION.SDK_INT < 21) return;
        try {
            KeyguardManager km = (KeyguardManager) act.getSystemService(Context.KEYGUARD_SERVICE);
            if (km != null && km.isKeyguardSecure()) {
                Intent auth = km.createConfirmDeviceCredentialIntent(
                        isIncognito ? "Buka Incognito" : "Buka CYdhSBrowser",
                        "Verifikasi kunci layar untuk melanjutkan");
                if (auth != null) act.startActivityForResult(auth, REQ_LOCK_AUTH);
            }
        } catch (Throwable ignored) {}
    }

    public static void onPageStarted(Activity act, WebView wv, String url) {
        if (wv == null) return;
        if (act != null) {
            SiteSettingsManager.applyForUrl(act, wv, url);
            wv.post(() -> updateSecurityBadge(act, wv, url));
        }
    }

    public static void onPageFinished(Activity act, WebView wv, String url) {
        if (wv == null || act == null) return;
        attachEnhancements(act, wv);
        BlobDownloadHelper.injectInterceptor(wv);
        ForceDarkHelper.applyIfEnabled(act, wv, url);
        LiveTabPool.onPageFinished(wv, url);
        wv.post(() -> updateSecurityBadge(act, wv, url));
        CrashCatcher.showIfPending(act);
        checkAndConsumeIntentUrl(act, wv);
    }

    public static void attachEnhancements(Activity act, WebView wv) {
        if (act == null || wv == null) return;
        if (Boolean.TRUE.equals(ENHANCED.get(wv))) return;
        ENHANCED.put(wv, Boolean.TRUE);
        BlobDownloadHelper.attachBridge(act, wv);
        attachLongPress(act, wv);
        attachPullToRefresh(act, wv);
        attachAutoHideToolbar(act, wv);
    }

    private static void attachLongPress(Activity act, WebView wv) {
        wv.setOnLongClickListener(v -> {
            WebView.HitTestResult hit = wv.getHitTestResult();
            if (hit == null) return false;
            int type = hit.getType();
            String extra = hit.getExtra();
            if (type == WebView.HitTestResult.SRC_ANCHOR_TYPE) {
                if (!TextUtils.isEmpty(extra)) {
                    showLongPressMenu(act, wv, extra, "");
                    return true;
                }
            } else if (type == WebView.HitTestResult.IMAGE_TYPE) {
                if (!TextUtils.isEmpty(extra)) {
                    showLongPressMenu(act, wv, "", extra);
                    return true;
                }
            } else if (type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE) {
                Handler h = new Handler(Looper.getMainLooper()) {
                    @Override public void handleMessage(Message msg) {
                        String u = msg.getData().getString("url", "");
                        String s = msg.getData().getString("src", extra != null ? extra : "");
                        showLongPressMenu(act, wv, u, s);
                    }
                };
                wv.requestFocusNodeHref(h.obtainMessage());
                return true;
            }
            return false;
        });
    }

    private static void showLongPressMenu(Activity act, WebView wv, String linkUrl, String imgUrl) {
        if (!isAlive(act)) return;
        final List<String> labels = new ArrayList<>();
        final List<Runnable> actions = new ArrayList<>();

        if (!TextUtils.isEmpty(linkUrl)) {
            labels.add("◫ Buka Link di Split-Screen");
            actions.add(() -> {
                Intent i = new Intent(act, SplitScreenActivity.class);
                i.putExtra(SplitScreenActivity.EXTRA_TOP_URL, wv.getUrl());
                i.putExtra(SplitScreenActivity.EXTRA_BOT_URL, linkUrl);
                act.startActivity(i);
            });
            labels.add("📋 Salin Link");
            actions.add(() -> copyText(act, "URL", linkUrl));
            labels.add("📤 Bagikan Link");
            actions.add(() -> shareText(act, linkUrl));
            labels.add("📷 QR Code Link");
            actions.add(() -> {
                Intent q = new Intent(act, QrToolActivity.class);
                q.putExtra(QrToolActivity.EXTRA_TEXT, linkUrl);
                act.startActivityForResult(q, QrToolActivity.REQ_QR_SCAN);
            });
        }
        if (!TextUtils.isEmpty(imgUrl)) {
            labels.add("💾 Simpan Gambar");
            actions.add(() -> {
                String nm = BlobDownloadHelper.resolveFileName(imgUrl, "", "image/jpeg");
                if (imgUrl.startsWith("data:") || imgUrl.startsWith("blob:")) {
                    BlobDownloadHelper.handleDownloadStart(act, imgUrl, "", "", "image/jpeg");
                } else {
                    DownloadHubManager.enqueueUrl(act, imgUrl, nm, "image/*");
                }
            });
            labels.add("📋 Salin URL Gambar");
            actions.add(() -> copyText(act, "Image URL", imgUrl));
            if (imgUrl.startsWith("http")) {
                labels.add("🔍 Cari Gambar (Google Lens)");
                actions.add(() -> wv.loadUrl("https://lens.google.com/uploadbyurl?url=" + Uri.encode(imgUrl)));
            }
        }
        if (labels.isEmpty()) return;
        String title = !TextUtils.isEmpty(linkUrl) ? linkUrl : imgUrl;
        if (title.length() > 64) title = title.substring(0, 64) + "...";
        new AlertDialog.Builder(act)
                .setTitle(title)
                .setItems(labels.toArray(new String[0]), (d, i) -> actions.get(i).run())
                .setNegativeButton("Tutup", null)
                .show();
    }

    private static void attachPullToRefresh(Activity act, WebView wv) {
        final float[] start = new float[2]; // x, y
        final boolean[] eligible = new boolean[1];
        final boolean[] ready = new boolean[1];
        final int trigPx = dp(act, 92);
        final int showPx = dp(act, 24);
        final int maxDx = dp(act, 40);

        wv.setOnTouchListener((v, ev) -> {
            SharedPreferences sp = act.getSharedPreferences(PREF, Context.MODE_PRIVATE);
            if (!sp.getBoolean(KEY_PULL_REFRESH, true)) return false;
            int action = ev.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                start[0] = ev.getRawX();
                start[1] = ev.getRawY();
                eligible[0] = (wv.getScrollY() == 0);
                ready[0] = false;
            } else if (action == MotionEvent.ACTION_MOVE && eligible[0]) {
                if (wv.getScrollY() > 0) {
                    eligible[0] = false;
                    hidePullPill(act);
                    return false;
                }
                float dx = Math.abs(ev.getRawX() - start[0]);
                float dy = ev.getRawY() - start[1];
                if (dx > maxDx && dx > dy) {
                    eligible[0] = false;
                    hidePullPill(act);
                } else if (dy > showPx) {
                    ready[0] = dy >= trigPx;
                    showPullPill(act, ready[0] ? "↻ Lepas untuk refresh" : "↓ Tarik untuk refresh", ready[0]);
                }
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                hidePullPill(act);
                if (action == MotionEvent.ACTION_UP && eligible[0] && ready[0]) {
                    wv.reload();
                }
                eligible[0] = false;
                ready[0] = false;
            }
            return false;
        });
    }

    private static void showPullPill(Activity act, String txt, boolean active) {
        if (!isAlive(act) || act.getWindow() == null) return;
        ViewGroup decor = (ViewGroup) act.getWindow().getDecorView();
        TextView pill = PULL_PILL.get(act);
        if (pill == null) {
            pill = new TextView(act);
            pill.setTextSize(12f);
            pill.setTypeface(null, Typeface.BOLD);
            pill.setTextColor(Color.WHITE);
            pill.setPadding(dp(act, 14), dp(act, 7), dp(act, 14), dp(act, 7));
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP | Gravity.CENTER_HORIZONTAL);
            lp.topMargin = dp(act, 72);
            decor.addView(pill, lp);
            PULL_PILL.put(act, pill);
        }
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor(active ? "#0284C7" : "#334155"));
        gd.setCornerRadius(dp(act, 20));
        pill.setBackground(gd);
        pill.setText(txt);
        pill.setVisibility(View.VISIBLE);
    }

    private static void hidePullPill(Activity act) {
        TextView pill = PULL_PILL.get(act);
        if (pill != null) pill.setVisibility(View.GONE);
    }

    private static void attachAutoHideToolbar(Activity act, WebView wv) {
        if (Build.VERSION.SDK_INT < 23) return;
        if (!"MainActivity".equals(act.getClass().getSimpleName())) return;
        final List<View> topBars = findTopToolbarViews(wv);
        if (topBars.isEmpty()) return;

        wv.setOnScrollChangeListener((v, scrollX, scrollY, oldScrollX, oldScrollY) -> {
            if (!act.getSharedPreferences(PREF, Context.MODE_PRIVATE).getBoolean(KEY_AUTO_HIDE, false)) {
                for (View tb : topBars) if (tb.getVisibility() != View.VISIBLE) tb.setVisibility(View.VISIBLE);
                return;
            }
            long now = System.currentTimeMillis();
            Long last = LAST_HIDE_TOGGLE.get(act);
            if (last != null && (now - last) < 280L) return;

            int dy = scrollY - oldScrollY;
            if (scrollY > dp(act, 120) && dy > dp(act, 16)) {
                boolean changed = false;
                for (View tb : topBars) {
                    if (tb.getVisibility() == View.VISIBLE) {
                        tb.setVisibility(View.GONE);
                        changed = true;
                    }
                }
                if (changed) LAST_HIDE_TOGGLE.put(act, now);
            } else if (dy < -dp(act, 12) || scrollY <= dp(act, 20)) {
                boolean changed = false;
                for (View tb : topBars) {
                    if (tb.getVisibility() != View.VISIBLE) {
                        tb.setVisibility(View.VISIBLE);
                        changed = true;
                    }
                }
                if (changed) LAST_HIDE_TOGGLE.put(act, now);
            }
        });
    }

    private static List<View> findTopToolbarViews(WebView wv) {
        List<View> bars = new ArrayList<>();
        View cur = wv;
        int guard = 0;
        while (cur.getParent() instanceof View && guard++ < 8) {
            View p = (View) cur.getParent();
            if (p instanceof LinearLayout && ((LinearLayout) p).getOrientation() == LinearLayout.VERTICAL) {
                LinearLayout ll = (LinearLayout) p;
                int myIdx = ll.indexOfChild(cur);
                if (myIdx > 0) {
                    for (int i = 0; i < myIdx; i++) {
                        View sib = ll.getChildAt(i);
                        if (sib != null && sib.getHeight() > 0 && sib.getHeight() < dp(wv.getContext(), 220)) {
                            bars.add(sib);
                        }
                    }
                    if (!bars.isEmpty()) return bars;
                }
            }
            cur = p;
        }
        return bars;
    }

    public static void updateSecurityBadge(Activity act, WebView wv, String url) {
        if (!isAlive(act) || act.getWindow() == null) return;
        WeakReference<TextView> ref = BADGE_MAP.get(act);
        TextView badge = ref != null ? ref.get() : null;
        if (badge == null) {
            badge = findBadgeView(act.getWindow().getDecorView());
            if (badge != null) BADGE_MAP.put(act, new WeakReference<>(badge));
        }
        if (badge == null) return;

        String lower = url == null ? "" : url.trim().toLowerCase(Locale.ROOT);
        String label;
        String bgHex;
        if (lower.startsWith("https://")) {
            label = "HTTPS"; bgHex = "#0F766E";
        } else if (lower.startsWith("http://127.0.0.1") || lower.startsWith("http://localhost")
                || lower.startsWith("http://192.168.") || lower.startsWith("http://10.")) {
            label = "LOCAL"; bgHex = "#0369A1";
        } else if (lower.startsWith("http://")) {
            label = "HTTP"; bgHex = "#B45309";
        } else if (lower.startsWith("file://") || lower.startsWith("content://")) {
            label = "FILE"; bgHex = "#475569";
        } else if (lower.startsWith("about:") || lower.isEmpty()) {
            label = "SYS"; bgHex = "#334155";
        } else {
            label = "APP"; bgHex = "#6D28D9";
        }
        if (!label.equals(badge.getText().toString())) {
            badge.setText(label);
        }
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor(bgHex));
        gd.setCornerRadius(dp(act, 12));
        badge.setBackground(gd);
        badge.setTextColor(Color.WHITE);
        badge.setOnClickListener(v -> SiteSettingsManager.showDialog(act, wv));
    }

    private static TextView findBadgeView(View v) {
        if (v instanceof TextView && !(v instanceof Button)) {
            CharSequence cs = ((TextView) v).getText();
            if (cs != null) {
                String t = cs.toString().trim().toUpperCase(Locale.ROOT);
                if ("HTTP".equals(t) || "HTTPS".equals(t) || "LOCAL".equals(t)
                        || "FILE".equals(t) || "APP".equals(t) || "SYS".equals(t)) {
                    return (TextView) v;
                }
            }
        }
        if (v instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) v;
            for (int i = 0; i < vg.getChildCount(); i++) {
                TextView found = findBadgeView(vg.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    public static boolean handleCreateWindow(Activity act, WebView parent, boolean isDialog,
                                             boolean isUserGesture, Message resultMsg) {
        if (!isAlive(act) || resultMsg == null || !(resultMsg.obj instanceof WebView.WebViewTransport)) {
            return false;
        }
        final Dialog dlg = new Dialog(act);
        LinearLayout root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.WHITE);

        LinearLayout hdr = new LinearLayout(act);
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        hdr.setGravity(Gravity.CENTER_VERTICAL);
        hdr.setBackgroundColor(Color.parseColor("#0F172A"));
        hdr.setPadding(dp(act, 10), dp(act, 6), dp(act, 8), dp(act, 6));

        TextView ttl = new TextView(act);
        ttl.setText("Popup / Login...");
        ttl.setTextColor(Color.WHITE);
        ttl.setTextSize(12.5f);
        ttl.setSingleLine(true);
        ttl.setEllipsize(TextUtils.TruncateAt.END);
        hdr.addView(ttl, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final WebView popup = new WebView(act);
        Button openMain = smallHdrBtn(act, "↗ Tab Utama");
        openMain.setOnClickListener(v -> {
            String u = popup.getUrl();
            if (!TextUtils.isEmpty(u) && parent != null) parent.loadUrl(u);
            dlg.dismiss();
        });
        Button closeBtn = smallHdrBtn(act, "✕");
        closeBtn.setOnClickListener(v -> dlg.dismiss());
        hdr.addView(openMain);
        hdr.addView(closeBtn);

        root.addView(hdr);
        root.addView(popup, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        WebSettings ws = popup.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setUseWideViewPort(true);
        ws.setLoadWithOverviewMode(true);
        ws.setSupportZoom(true);
        ws.setBuiltInZoomControls(true);
        ws.setDisplayZoomControls(false);
        ws.setJavaScriptCanOpenWindowsAutomatically(true);
        if (Build.VERSION.SDK_INT >= 21) {
            CookieManager.getInstance().setAcceptThirdPartyCookies(popup, true);
        }

        popup.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest req) {
                return DeepLinkHelper.handle(v.getContext(), v, req);
            }
            @SuppressWarnings("deprecation")
            @Override public boolean shouldOverrideUrlLoading(WebView v, String u) {
                return DeepLinkHelper.handleUrl(v.getContext(), v, u);
            }
            @Override public void onPageStarted(WebView v, String u, Bitmap fav) {
                ttl.setText(TextUtils.isEmpty(u) ? "Popup" : u);
            }
            @Override public void onPageFinished(WebView v, String u) {
                String t = v.getTitle();
                ttl.setText(!TextUtils.isEmpty(t) ? t : u);
            }
            @Override public void onReceivedSslError(WebView v, SslErrorHandler h, SslError e) {
                handleSslError(activityOf(v), h, e);
            }
            @Override public boolean onRenderProcessGone(WebView v, android.webkit.RenderProcessGoneDetail d) {
                dlg.dismiss();
                return true;
            }
        });
        popup.setWebChromeClient(new WebChromeClient() {
            @Override public void onCloseWindow(WebView window) { dlg.dismiss(); }
            @Override public boolean onJsAlert(WebView v, String u, String m, JsResult r) { return handleJsAlert(act, u, m, r); }
            @Override public boolean onJsConfirm(WebView v, String u, String m, JsResult r) { return handleJsConfirm(act, u, m, r); }
            @Override public boolean onJsPrompt(WebView v, String u, String m, String dv, JsPromptResult r) { return handleJsPrompt(act, u, m, dv, r); }
        });

        dlg.setContentView(root);
        if (dlg.getWindow() != null) {
            int h = Math.round(act.getResources().getDisplayMetrics().heightPixels * 0.85f);
            dlg.getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT, h);
        }
        dlg.setOnDismissListener(d -> {
            try { popup.stopLoading(); popup.destroy(); } catch (Throwable ignored) {}
        });
        dlg.show();

        WebView.WebViewTransport transport = (WebView.WebViewTransport) resultMsg.obj;
        transport.setWebView(popup);
        resultMsg.sendToTarget();
        return true;
    }

    public static boolean handleFileChooser(Activity act, ValueCallback<Uri[]> cb,
                                            WebChromeClient.FileChooserParams params) {
        if (fileCallback != null) {
            try { fileCallback.onReceiveValue(null); } catch (Throwable ignored) {}
            fileCallback = null;
        }
        if (!isAlive(act)) {
            if (cb != null) cb.onReceiveValue(null);
            return false;
        }
        fileCallback = cb;
        try {
            Intent intent = (params != null) ? params.createIntent() : null;
            if (intent == null) {
                intent = new Intent(Intent.ACTION_GET_CONTENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("*/*");
            }
            act.startActivityForResult(intent, REQ_FILE_CHOOSER);
            return true;
        } catch (ActivityNotFoundException e) {
            fileCallback = null;
            if (cb != null) cb.onReceiveValue(null);
            Toast.makeText(act, "Aplikasi pemilih file tidak ditemukan", Toast.LENGTH_SHORT).show();
            return false;
        }
    }

    public static boolean handleActivityResult(Activity act, int reqCode, int resCode, Intent data) {
        if (reqCode == REQ_FILE_CHOOSER) {
            if (fileCallback != null) {
                Uri[] results = null;
                if (resCode == Activity.RESULT_OK && data != null) {
                    if (data.getClipData() != null) {
                        ClipData cd = data.getClipData();
                        results = new Uri[cd.getItemCount()];
                        for (int i = 0; i < cd.getItemCount(); i++) results[i] = cd.getItemAt(i).getUri();
                    } else if (data.getData() != null) {
                        results = new Uri[]{data.getData()};
                    }
                }
                fileCallback.onReceiveValue(results);
                fileCallback = null;
            }
            return true;
        }
        if (reqCode == REQ_LOCK_AUTH) {
            if (resCode == Activity.RESULT_OK) {
                unlockedUntilMs = System.currentTimeMillis() + 60_000L;
            } else if (act != null) {
                act.finish();
            }
            return true;
        }
        return false;
    }

    public static void onShowCustomView(Activity act, View view, WebChromeClient.CustomViewCallback cb) {
        if (!isAlive(act) || act.getWindow() == null || view == null) return;
        if (fullscreenView != null) {
            if (cb != null) cb.onCustomViewHidden();
            return;
        }
        ViewGroup decor = (ViewGroup) act.getWindow().getDecorView();
        savedOrientation = act.getRequestedOrientation();
        savedSysUi = decor.getSystemUiVisibility();

        FrameLayout wrap = new FrameLayout(act);
        wrap.setBackgroundColor(Color.BLACK);
        wrap.addView(view, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        wrap.setFocusableInTouchMode(true);
        wrap.requestFocus();
        wrap.setOnKeyListener((v, keyCode, event) -> {
            if (keyCode == KeyEvent.KEYCODE_BACK && event.getAction() == KeyEvent.ACTION_UP) {
                onHideCustomView(act);
                return true;
            }
            return false;
        });

        decor.addView(wrap, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        decor.setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        act.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        fullscreenView = wrap;
        fullscreenCb = cb;
    }

    public static void onHideCustomView(Activity act) {
        if (fullscreenView == null) return;
        if (act != null && act.getWindow() != null) {
            ViewGroup decor = (ViewGroup) act.getWindow().getDecorView();
            decor.removeView(fullscreenView);
            decor.setSystemUiVisibility(savedSysUi);
            act.setRequestedOrientation(savedOrientation);
        }
        fullscreenView = null;
        if (fullscreenCb != null) {
            try { fullscreenCb.onCustomViewHidden(); } catch (Throwable ignored) {}
            fullscreenCb = null;
        }
    }

    public static boolean handleRenderProcessGone(Activity act, WebView view) {
        if (act != null && !recreating && isAlive(act)) {
            recreating = true;
            MAIN.post(() -> {
                Toast.makeText(act, "WebView berhenti (memori penuh) — memuat ulang otomatis...", Toast.LENGTH_SHORT).show();
                try { act.recreate(); } catch (Throwable ignored) {}
                MAIN.postDelayed(() -> recreating = false, 2000L);
            });
        }
        return true;
    }

    public static void handleSslError(Activity act, SslErrorHandler handler, SslError error) {
        if (handler == null) return;
        if (!isAlive(act)) {
            handler.cancel();
            return;
        }
        String url = error != null ? error.getUrl() : "";
        new AlertDialog.Builder(act)
                .setTitle("⚠ Peringatan Sertifikat SSL")
                .setMessage("Sertifikat keamanan situs ini tidak valid atau self-signed:\n" + url
                        + "\n\nLanjutkan hanya jika kamu yakin situs ini aman (mis. server lokal/router).")
                .setPositiveButton("Lanjut Sementara", (d, w) -> handler.proceed())
                .setNegativeButton("Batal (Aman)", (d, w) -> handler.cancel())
                .setOnCancelListener(d -> handler.cancel())
                .show();
    }

    public static void handleHttpAuth(Activity act, HttpAuthHandler handler, String host, String realm) {
        if (handler == null) return;
        if (!isAlive(act)) {
            handler.cancel();
            return;
        }
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(act, 14), dp(act, 8), dp(act, 14), dp(act, 4));
        EditText u = new EditText(act);
        u.setHint("Username");
        u.setSingleLine(true);
        u.setTextColor(Color.parseColor("#0F172A"));
        u.setHintTextColor(Color.parseColor("#64748B"));
        EditText p = new EditText(act);
        p.setHint("Password");
        p.setSingleLine(true);
        p.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        p.setTextColor(Color.parseColor("#0F172A"));
        p.setHintTextColor(Color.parseColor("#64748B"));
        box.addView(u);
        box.addView(p);

        new AlertDialog.Builder(act)
                .setTitle("Login HTTP • " + host)
                .setMessage(TextUtils.isEmpty(realm) ? "" : realm)
                .setView(box)
                .setPositiveButton("Masuk", (d, w) -> handler.proceed(
                        u.getText() != null ? u.getText().toString() : "",
                        p.getText() != null ? p.getText().toString() : ""))
                .setNegativeButton("Batal", (d, w) -> handler.cancel())
                .setOnCancelListener(d -> handler.cancel())
                .show();
    }

    public static boolean handleJsAlert(Activity act, String url, String msg, JsResult result) {
        if (result == null) return false;
        if (!isAlive(act)) { result.confirm(); return true; }
        new AlertDialog.Builder(act)
                .setTitle(SiteSettingsManager.hostOf(url))
                .setMessage(msg == null ? "" : msg)
                .setPositiveButton("OK", (d, w) -> result.confirm())
                .setOnCancelListener(d -> result.confirm())
                .show();
        return true;
    }

    public static boolean handleJsConfirm(Activity act, String url, String msg, JsResult result) {
        if (result == null) return false;
        if (!isAlive(act)) { result.cancel(); return true; }
        new AlertDialog.Builder(act)
                .setTitle(SiteSettingsManager.hostOf(url))
                .setMessage(msg == null ? "" : msg)
                .setPositiveButton("OK", (d, w) -> result.confirm())
                .setNegativeButton("Batal", (d, w) -> result.cancel())
                .setOnCancelListener(d -> result.cancel())
                .show();
        return true;
    }

    public static boolean handleJsPrompt(Activity act, String url, String msg, String defVal, JsPromptResult result) {
        if (result == null) return false;
        if (!isAlive(act)) { result.cancel(); return true; }
        EditText et = new EditText(act);
        et.setText(defVal == null ? "" : defVal);
        et.setTextColor(Color.parseColor("#0F172A"));
        new AlertDialog.Builder(act)
                .setTitle(SiteSettingsManager.hostOf(url))
                .setMessage(msg == null ? "" : msg)
                .setView(et)
                .setPositiveButton("OK", (d, w) -> result.confirm(et.getText() != null ? et.getText().toString() : ""))
                .setNegativeButton("Batal", (d, w) -> result.cancel())
                .setOnCancelListener(d -> result.cancel())
                .show();
        return true;
    }

    public static void handlePermissionRequest(Activity act, PermissionRequest request) {
        if (request == null || Build.VERSION.SDK_INT < 21) return;
        String origin = request.getOrigin() != null ? request.getOrigin().toString() : "";
        if (!isAlive(act)) { request.deny(); return; }
        int st = SiteSettingsManager.getMediaPerm(act, origin);
        if (st == 1) { request.grant(request.getResources()); return; }
        if (st == -1) { request.deny(); return; }
        new AlertDialog.Builder(act)
                .setTitle("Izin Kamera / Mikrofon")
                .setMessage("Izinkan " + SiteSettingsManager.hostOf(origin) + " mengakses perangkat media?")
                .setPositiveButton("Izinkan", (d, w) -> {
                    SiteSettingsManager.setMediaPerm(act, origin, 1);
                    request.grant(request.getResources());
                })
                .setNegativeButton("Tolak", (d, w) -> {
                    SiteSettingsManager.setMediaPerm(act, origin, -1);
                    request.deny();
                })
                .setOnCancelListener(d -> request.deny())
                .show();
    }

    public static void handleGeolocationPrompt(Activity act, String origin, GeolocationPermissions.Callback cb) {
        if (cb == null) return;
        if (!isAlive(act)) { cb.invoke(origin, false, false); return; }
        int st = SiteSettingsManager.getGeoPerm(act, origin);
        if (st == 1) { cb.invoke(origin, true, false); return; }
        if (st == -1) { cb.invoke(origin, false, false); return; }
        new AlertDialog.Builder(act)
                .setTitle("Izin Lokasi")
                .setMessage("Izinkan " + SiteSettingsManager.hostOf(origin) + " mengakses lokasi?")
                .setPositiveButton("Izinkan", (d, w) -> {
                    SiteSettingsManager.setGeoPerm(act, origin, 1);
                    cb.invoke(origin, true, false);
                })
                .setNegativeButton("Tolak", (d, w) -> {
                    SiteSettingsManager.setGeoPerm(act, origin, -1);
                    cb.invoke(origin, false, false);
                })
                .setOnCancelListener(d -> cb.invoke(origin, false, false))
                .show();
    }

    public static void showEssentialsHub(Activity act, WebView wv) {
        if (!isAlive(act)) return;
        SharedPreferences sp = act.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        String url = wv != null ? wv.getUrl() : "";
        boolean fDark = ForceDarkHelper.isGlobalEnabled(act);
        boolean pull = sp.getBoolean(KEY_PULL_REFRESH, true);
        boolean autoH = sp.getBoolean(KEY_AUTO_HIDE, false);
        boolean lkM = sp.getBoolean(KEY_LOCK_MAIN, false);
        boolean lkI = sp.getBoolean(KEY_LOCK_INC, false);
        boolean secI = sp.getBoolean(KEY_INC_SECURE, true);
        boolean hasCrash = CrashCatcher.hasLog(act);

        String[] items = {
                "⬇ Manajer Download In-App (Riwayat / Retry / Buka)",
                "🌙 Force Dark Web Global: " + (fDark ? "ON" : "OFF"),
                "🛡 Pengaturan Situs Ini (Desktop / Cookie / Izin)",
                "🔗 Konfirmasi Deep Link: " + DeepLinkHelper.getConfirmMode(act),
                "↻ Pull-to-Refresh Layar: " + (pull ? "ON" : "OFF"),
                "↕ Auto-Hide Bar Atas Saat Scroll: " + (autoH ? "ON" : "OFF"),
                "🔒 Kunci Layar Browser Utama: " + (lkM ? "ON" : "OFF"),
                "🕵 Kunci Layar Incognito: " + (lkI ? "ON" : "OFF"),
                "🚫 Anti-Screenshot Incognito (FLAG_SECURE): " + (secI ? "ON" : "OFF"),
                "🐞 Lihat Log Crash Terakhir" + (hasCrash ? " (ADA!)" : " (Kosong)"),
                "📑 Live Tab Engine (Anti-Refresh & RAM)"
        };
        new AlertDialog.Builder(act)
                .setTitle("🛠 Essentials Hub v6.3")
                .setItems(items, (d, i) -> {
                    switch (i) {
                        case 0: DownloadHubManager.showDialog(act); break;
                        case 1:
                            boolean nd = ForceDarkHelper.toggleGlobal(act, wv, url);
                            Toast.makeText(act, "Force Dark Global: " + (nd ? "ON" : "OFF"), Toast.LENGTH_SHORT).show();
                            break;
                        case 2: SiteSettingsManager.showDialog(act, wv); break;
                        case 3: DeepLinkHelper.showModePicker(act); break;
                        case 4:
                            sp.edit().putBoolean(KEY_PULL_REFRESH, !pull).apply();
                            Toast.makeText(act, "Pull-to-Refresh: " + (!pull ? "ON" : "OFF"), Toast.LENGTH_SHORT).show();
                            break;
                        case 5:
                            sp.edit().putBoolean(KEY_AUTO_HIDE, !autoH).apply();
                            Toast.makeText(act, "Auto-Hide Toolbar: " + (!autoH ? "ON" : "OFF"), Toast.LENGTH_SHORT).show();
                            break;
                        case 6:
                            sp.edit().putBoolean(KEY_LOCK_MAIN, !lkM).apply();
                            Toast.makeText(act, "Kunci Browser Utama: " + (!lkM ? "ON" : "OFF"), Toast.LENGTH_SHORT).show();
                            break;
                        case 7:
                            sp.edit().putBoolean(KEY_LOCK_INC, !lkI).apply();
                            Toast.makeText(act, "Kunci Incognito: " + (!lkI ? "ON" : "OFF"), Toast.LENGTH_SHORT).show();
                            break;
                        case 8:
                            sp.edit().putBoolean(KEY_INC_SECURE, !secI).apply();
                            Toast.makeText(act, "Anti-Screenshot Incognito: " + (!secI ? "ON" : "OFF") + " (berlaku saat buka Incognito)", Toast.LENGTH_SHORT).show();
                            break;
                        case 9: CrashCatcher.showDialog(act); break;
                        case 10: LiveTabPool.showSettingsDialog(act); break;
                    }
                })
                .setNegativeButton("Tutup", null)
                .show();
    }

    private static Button smallHdrBtn(Context ctx, String txt) {
        Button b = new Button(ctx);
        b.setText(txt);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setTextSize(11f);
        b.setBackgroundColor(Color.parseColor("#334155"));
        b.setMinWidth(0); b.setMinimumWidth(0);
        b.setMinHeight(0); b.setMinimumHeight(0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(ctx, 28));
        lp.setMargins(dp(ctx, 6), 0, 0, 0);
        b.setLayoutParams(lp);
        b.setPadding(dp(ctx, 8), 0, dp(ctx, 8), 0);
        return b;
    }

    private static void copyText(Context ctx, String lbl, String txt) {
        ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText(lbl, txt));
        Toast.makeText(ctx, "Disalin!", Toast.LENGTH_SHORT).show();
    }

    private static void shareText(Context ctx, String txt) {
        Intent si = new Intent(Intent.ACTION_SEND);
        si.setType("text/plain");
        si.putExtra(Intent.EXTRA_TEXT, txt);
        ctx.startActivity(Intent.createChooser(si, "Bagikan Link"));
    }

    private static boolean isAlive(Activity act) {
        return act != null && !act.isFinishing() && (Build.VERSION.SDK_INT < 17 || !act.isDestroyed());
    }

    private static int dp(Context ctx, int v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }
}
