package com.cydhs.browser;

import android.app.Activity;
import android.app.PictureInPictureParams;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.Rational;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.webkit.WebView;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

public class DailyFeaturesPack {

    private static final String FIND_TAG = "__cydhs_find_bar";
    private static final String AUG_TAG = "__cydhs_aug_v5";

    private static int dp(Context ctx, int v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }

    private static GradientDrawable pill(String fill, String stroke, int radPx) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor(fill));
        gd.setCornerRadius(radPx);
        if (stroke != null) gd.setStroke(2, Color.parseColor(stroke));
        return gd;
    }

    public static void showFindInPage(Activity activity, ViewGroup rootContainer, WebView webView) {
        if (activity == null || webView == null) return;
        ViewGroup host = rootContainer != null ? rootContainer : activity.findViewById(android.R.id.content);
        if (host == null) return;

        View existing = host.findViewWithTag(FIND_TAG);
        if (existing != null) {
            existing.setVisibility(View.VISIBLE);
            EditText et = existing.findViewWithTag("find_et");
            if (et != null) et.requestFocus();
            return;
        }

        LinearLayout bar = new LinearLayout(activity);
        bar.setTag(FIND_TAG);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(Color.parseColor("#E2E8F0"));
        bar.setPadding(dp(activity, 8), dp(activity, 6), dp(activity, 8), dp(activity, 6));
        bar.setElevation(dp(activity, 6));

        EditText et = new EditText(activity);
        et.setTag("find_et");
        et.setHint("Cari di halaman...");
        et.setHintTextColor(Color.parseColor("#64748B"));
        et.setTextColor(Color.parseColor("#0F172A"));
        et.setTextSize(13.5f);
        et.setSingleLine(true);
        et.setBackground(pill("#FFFFFF", "#94A3B8", dp(activity, 18)));
        et.setPadding(dp(activity, 12), dp(activity, 6), dp(activity, 12), dp(activity, 6));
        et.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        bar.addView(et, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView countTv = new TextView(activity);
        countTv.setText("0/0");
        countTv.setTextColor(Color.parseColor("#334155"));
        countTv.setTextSize(12f);
        countTv.setPadding(dp(activity, 8), 0, dp(activity, 6), 0);
        bar.addView(countTv);

        Button prevBtn = miniBtn(activity, "▲");
        Button nextBtn = miniBtn(activity, "▼");
        Button closeBtn = miniBtn(activity, "✕");
        bar.addView(prevBtn);
        bar.addView(nextBtn);
        bar.addView(closeBtn);

        webView.setFindListener((activeOrdinal, numberOfMatches, isDoneCounting) ->
                activity.runOnUiThread(() -> {
                    int cur = numberOfMatches > 0 ? activeOrdinal + 1 : 0;
                    countTv.setText(cur + "/" + numberOfMatches);
                }));

        et.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                String q = s != null ? s.toString().trim() : "";
                if (TextUtils.isEmpty(q)) {
                    webView.clearMatches();
                    countTv.setText("0/0");
                } else {
                    webView.findAllAsync(q);
                }
            }
        });
        et.setOnEditorActionListener((v, actionId, event) -> {
            webView.findNext(true);
            return true;
        });
        prevBtn.setOnClickListener(v -> webView.findNext(false));
        nextBtn.setOnClickListener(v -> webView.findNext(true));
        closeBtn.setOnClickListener(v -> {
            webView.clearMatches();
            host.removeView(bar);
        });

        host.addView(bar, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        et.requestFocus();
    }

    private static Button miniBtn(Context ctx, String label) {
        Button b = new Button(ctx);
        b.setText(label);
        b.setTextColor(Color.parseColor("#0F172A"));
        b.setTextSize(13f);
        b.setAllCaps(false);
        b.setBackgroundColor(Color.TRANSPARENT);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setPadding(dp(ctx, 8), dp(ctx, 4), dp(ctx, 8), dp(ctx, 4));
        return b;
    }

    public static void enterPip(Activity activity, WebView webView) {
        if (Build.VERSION.SDK_INT < 26) {
            Toast.makeText(activity, "PiP butuh Android 8.0+", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            if (webView != null) {
                String js = "(function(){try{var v=document.querySelector('video');if(v){"
                        + "if(!window.__cydhs_pip_st)window.__cydhs_pip_st=v.getAttribute('style')||'';"
                        + "v.style.cssText='position:fixed!important;inset:0!important;width:100vw!important;height:100vh!important;z-index:2147483647!important;background:#000!important;object-fit:contain!important;';"
                        + "if(v.paused)v.play().catch(function(){});}}catch(e){}})();";
                webView.evaluateJavascript(js, null);
            }
            PictureInPictureParams params = new PictureInPictureParams.Builder()
                    .setAspectRatio(new Rational(16, 9))
                    .build();
            boolean ok = activity.enterPictureInPictureMode(params);
            if (!ok) Toast.makeText(activity, "PiP ditolak sistem", Toast.LENGTH_SHORT).show();
        } catch (Throwable e) {
            Toast.makeText(activity, "PiP gagal: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    public static void onPipModeChanged(boolean isInPip, View contentRoot, WebView webView) {
        try {
            if (contentRoot instanceof ViewGroup && ((ViewGroup) contentRoot).getChildCount() > 0) {
                View first = ((ViewGroup) contentRoot).getChildAt(0);
                if (first instanceof ViewGroup) {
                    ViewGroup r = (ViewGroup) first;
                    for (int i = 0; i < r.getChildCount(); i++) {
                        View child = r.getChildAt(i);
                        boolean keep = (child == webView) || containsView(child, webView);
                        child.setVisibility((isInPip && !keep) ? View.GONE : View.VISIBLE);
                    }
                }
            }
            if (!isInPip && webView != null) {
                String restore = "(function(){try{var v=document.querySelector('video');if(v&&window.__cydhs_pip_st!==undefined){"
                        + "v.setAttribute('style',window.__cydhs_pip_st);delete window.__cydhs_pip_st;}}catch(e){}})();";
                webView.evaluateJavascript(restore, null);
            }
        } catch (Throwable ignored) {}
    }

    public static boolean containsView(View parent, View target) {
        if (parent == null || target == null) return false;
        if (parent == target) return true;
        if (parent instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) parent;
            for (int i = 0; i < vg.getChildCount(); i++) {
                if (containsView(vg.getChildAt(i), target)) return true;
            }
        }
        return false;
    }

    public static void openIncognito(Activity activity, String initialUrl) {
        Intent i = new Intent(activity, IncognitoActivity.class);
        if (!TextUtils.isEmpty(initialUrl)) i.putExtra(IncognitoActivity.EXTRA_URL, initialUrl);
        activity.startActivity(i);
    }

    public static void polishAndAugmentQuickBar(Activity activity, View barView, WebView webView,
                                                Runnable openQueue, Runnable openPower) {
        if (activity == null || barView == null) return;
        LinearLayout row = null;
        if (barView instanceof HorizontalScrollView) {
            HorizontalScrollView hsv = (HorizontalScrollView) barView;
            hsv.setHorizontalScrollBarEnabled(false);
            if (hsv.getChildCount() > 0 && hsv.getChildAt(0) instanceof LinearLayout) {
                row = (LinearLayout) hsv.getChildAt(0);
            }
        } else if (barView instanceof LinearLayout) {
            row = (LinearLayout) barView;
        }
        if (row == null || AUG_TAG.equals(row.getTag())) return;
        row.setTag(AUG_TAG);
        row.setPadding(dp(activity, 6), dp(activity, 3), dp(activity, 6), dp(activity, 3));

        for (int i = 0; i < row.getChildCount(); i++) {
            View c = row.getChildAt(i);
            if (c instanceof TextView) {
                TextView tv = (TextView) c;
                tv.setTextSize(10.5f);
                tv.setAllCaps(false);
                tv.setMinWidth(0);
                tv.setMinimumWidth(0);
                tv.setMinHeight(0);
                tv.setMinimumHeight(0);
                tv.setPadding(dp(activity, 10), dp(activity, 5), dp(activity, 10), dp(activity, 5));
            }
        }

        addChip(activity, row, "VID", "#059669", v -> MediaOverlayManager.showAllDetectedSheet(activity, LiveTabPool.activeOr(webView), null));
        addChip(activity, row, "EXT", "#EA580C", v -> ExtensionManager.showManagerDialog(activity, LiveTabPool.activeOr(webView)));
        addChip(activity, row, "QUEUE", "#0284C7", v -> { if (openQueue != null) openQueue.run(); });
        addChip(activity, row, "TR", "#0891B2", v -> BrowserProPackV5.showTranslateDialog(activity, LiveTabPool.activeOr(webView)));
        addChip(activity, row, "FIND", "#0F766E", v -> showFindInPage(activity, null, LiveTabPool.activeOr(webView)));
        addChip(activity, row, "PiP", "#7C3AED", v -> enterPip(activity, LiveTabPool.activeOr(webView)));
        addChip(activity, row, "DEV", "#475569", v -> BrowserProPackV5.showDevTools(activity, LiveTabPool.activeOr(webView)));
        addChip(activity, row, "VAULT", "#9333EA", v -> BrowserProPackV5.showVaultDialog(activity, LiveTabPool.activeOr(webView)));
        addChip(activity, row, "SITE", "#1D4ED8", v -> BrowserProPackV5.showSiteSettings(activity, LiveTabPool.activeOr(webView)));
        addChip(activity, row, "PDF", "#BE123C", v -> BrowserProPackV5.exportPdf(activity, LiveTabPool.activeOr(webView)));
        addChip(activity, row, "INC", "#312E81", v -> openIncognito(activity, LiveTabPool.activeOr(webView) != null ? LiveTabPool.activeOr(webView).getUrl() : "https://www.google.com/"));
        addChip(activity, row, "SRCH", "#2563EB", v -> SearchEngineHelper.showSearchDialog(activity, LiveTabPool.activeOr(webView)));
        addChip(activity, row, "AI", "#0D9488", v -> LocalAiAssistant.showMenu(activity, LiveTabPool.activeOr(webView)));
        addChip(activity, row, "CK", "#B45309", v -> YtdlpCookieHelper.showCookieDialog(activity, LiveTabPool.activeOr(webView) != null ? LiveTabPool.activeOr(webView).getUrl() : ""));
        addChip(activity, row, "SPLIT", "#4338CA", v -> {
            android.content.Intent si = new android.content.Intent(activity, SplitScreenActivity.class);
            if (webView != null && webView.getUrl() != null) si.putExtra(SplitScreenActivity.EXTRA_TOP_URL, webView.getUrl());
            activity.startActivity(si);
        });
        addChip(activity, row, "SESS", "#0369A1", v -> SessionBackupManager.showHubDialog(activity, LiveTabPool.activeOr(webView)));
        addChip(activity, row, "SLEEP", "#6D28D9", v -> SleepTimerManager.showDialog(activity, LiveTabPool.activeOr(webView)));
        addChip(activity, row, "QR", "#15803D", v -> {
            android.content.Intent qi = new android.content.Intent(activity, QrToolActivity.class);
            if (webView != null && webView.getUrl() != null) qi.putExtra(QrToolActivity.EXTRA_TEXT, webView.getUrl());
            activity.startActivityForResult(qi, QrToolActivity.REQ_QR_SCAN);
        });
        addChip(activity, row, "TABS", "#2563EB", v -> LiveTabPool.showSettingsDialog(activity));
        addChip(activity, row, "ESS", "#0F766E", v -> BrowserEssentialsHelper.showEssentialsHub(activity, LiveTabPool.activeOr(webView)));
        addChip(activity, row, "PWR", "#334155", v -> { if (openPower != null) openPower.run(); });
    }

    private static void addChip(Context ctx, LinearLayout row, String label, String bgHex, View.OnClickListener click) {
        Button b = new Button(ctx);
        b.setText(label);
        b.setTextColor(Color.WHITE);
        b.setTextSize(10.5f);
        b.setAllCaps(false);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setBackground(pill(bgHex, null, dp(ctx, 18)));
        b.setPadding(dp(ctx, 11), dp(ctx, 5), dp(ctx, 11), dp(ctx, 5));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(ctx, 30));
        lp.setMargins(dp(ctx, 4), 0, 0, 0);
        b.setLayoutParams(lp);
        b.setOnClickListener(click);
        row.addView(b);
    }
}
