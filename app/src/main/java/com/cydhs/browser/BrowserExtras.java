package com.cydhs.browser;

import android.app.Activity;
import android.app.PictureInPictureParams;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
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
import android.widget.PopupWindow;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

public class BrowserExtras {

    private static final List<View> HIDDEN_IN_PIP = new ArrayList<>();

    private static int dp(Activity a, int v) {
        return Math.round(v * a.getResources().getDisplayMetrics().density);
    }

    public static void showFindInPage(Activity activity, WebView webView) {
        if (webView == null || activity.isFinishing()) return;

        LinearLayout bar = new LinearLayout(activity);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFFFFFFFF);
        bg.setStroke(dp(activity, 1), 0xFF94A3B8);
        bar.setBackground(bg);
        bar.setPadding(dp(activity, 8), dp(activity, 6), dp(activity, 6), dp(activity, 6));
        bar.setElevation(dp(activity, 6));

        EditText input = new EditText(activity);
        input.setHint("Cari teks di halaman...");
        input.setHintTextColor(0xFF64748B);
        input.setTextColor(0xFF0F172A);
        input.setTextSize(14f);
        input.setSingleLine(true);
        input.setBackgroundColor(Color.TRANSPARENT);
        input.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        input.setPadding(dp(activity, 8), dp(activity, 4), dp(activity, 6), dp(activity, 4));
        bar.addView(input, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView counter = new TextView(activity);
        counter.setText("0/0");
        counter.setTextSize(12f);
        counter.setTextColor(0xFF475569);
        counter.setPadding(dp(activity, 4), 0, dp(activity, 6), 0);
        bar.addView(counter);

        Button prev = mkBtn(activity, "▲");
        Button next = mkBtn(activity, "▼");
        Button close = mkBtn(activity, "✕");
        bar.addView(prev);
        bar.addView(next);
        bar.addView(close);

        PopupWindow pw = new PopupWindow(
                bar,
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                true);
        pw.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        pw.setOutsideTouchable(false);

        webView.setFindListener((activeOrdinal, numberOfMatches, isDoneCounting) -> {
            if (isDoneCounting) {
                int cur = numberOfMatches > 0 ? (activeOrdinal + 1) : 0;
                counter.setText(cur + "/" + numberOfMatches);
            }
        });

        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int st, int c, int a) {}
            @Override public void onTextChanged(CharSequence s, int st, int b, int c) {}
            @Override
            public void afterTextChanged(Editable s) {
                String q = s.toString();
                if (TextUtils.isEmpty(q)) {
                    webView.clearMatches();
                    counter.setText("0/0");
                } else {
                    webView.findAllAsync(q);
                }
            }
        });

        input.setOnEditorActionListener((v, actionId, event) -> {
            webView.findNext(true);
            return true;
        });

        prev.setOnClickListener(v -> webView.findNext(false));
        next.setOnClickListener(v -> webView.findNext(true));
        close.setOnClickListener(v -> pw.dismiss());

        pw.setOnDismissListener(() -> {
            try { webView.clearMatches(); } catch (Throwable ignored) {}
        });

        pw.showAtLocation(webView, Gravity.TOP | Gravity.FILL_HORIZONTAL, 0, dp(activity, 28));
        input.requestFocus();
    }

    private static Button mkBtn(Activity a, String label) {
        Button b = new Button(a);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(13f);
        b.setTextColor(0xFF0F172A);
        b.setBackgroundColor(Color.TRANSPARENT);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setPadding(dp(a, 8), dp(a, 4), dp(a, 8), dp(a, 4));
        return b;
    }

    public static void enterPiP(Activity activity, WebView webView) {
        if (Build.VERSION.SDK_INT < 26) {
            Toast.makeText(activity, "PiP butuh Android 8.0+", Toast.LENGTH_SHORT).show();
            return;
        }
        if (!activity.getPackageManager().hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
            Toast.makeText(activity, "Perangkat ini tidak mendukung PiP", Toast.LENGTH_SHORT).show();
            return;
        }
        if (webView != null) {
            try {
                webView.evaluateJavascript("(function(){var v=document.querySelector('video');if(v&&v.scrollIntoView)v.scrollIntoView({block:'center'});})();", null);
            } catch (Throwable ignored) {}
        }
        try {
            PictureInPictureParams params = new PictureInPictureParams.Builder()
                    .setAspectRatio(new Rational(16, 9))
                    .build();
            activity.enterPictureInPictureMode(params);
        } catch (Throwable e) {
            Toast.makeText(activity, "Gagal masuk PiP: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    public static void handlePipChanged(Activity activity, boolean isInPip, WebView webView) {
        if (webView == null || !(webView.getParent() instanceof ViewGroup)) return;
        ViewGroup parent = (ViewGroup) webView.getParent();
        if (isInPip) {
            HIDDEN_IN_PIP.clear();
            for (int i = 0; i < parent.getChildCount(); i++) {
                View child = parent.getChildAt(i);
                if (child != webView && child.getVisibility() == View.VISIBLE) {
                    child.setVisibility(View.GONE);
                    HIDDEN_IN_PIP.add(child);
                }
            }
        } else {
            for (View v : HIDDEN_IN_PIP) {
                v.setVisibility(View.VISIBLE);
            }
            HIDDEN_IN_PIP.clear();
        }
    }

    public static void openIncognito(Activity activity, String startUrl) {
        Intent i = new Intent(activity, IncognitoActivity.class);
        if (!TextUtils.isEmpty(startUrl)) {
            i.putExtra("start_url", startUrl);
        }
        activity.startActivity(i);
    }

    private static HorizontalScrollView findQuickScroll(View v) {
        if (v instanceof HorizontalScrollView) return (HorizontalScrollView) v;
        if (v instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) v;
            for (int i = 0; i < vg.getChildCount(); i++) {
                HorizontalScrollView found = findQuickScroll(vg.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    public static void polishToolbar(Activity a, View root,
                                     Runnable onQueue, Runnable onFind, Runnable onIncog,
                                     Runnable onPip, Runnable onAdBlock, Runnable onPower) {
        if (root == null) return;
        HorizontalScrollView hsv = findQuickScroll(root);
        if (hsv == null || hsv.getChildCount() == 0) return;
        if (!(hsv.getChildAt(0) instanceof LinearLayout)) return;

        hsv.setClipToPadding(false);
        hsv.setHorizontalScrollBarEnabled(false);
        hsv.setPadding(dp(a, 6), dp(a, 2), dp(a, 6), dp(a, 2));

        LinearLayout bar = (LinearLayout) hsv.getChildAt(0);
        // Rapikan tombol bawaan agar tidak kepotong di layar
        for (int i = 0; i < bar.getChildCount(); i++) {
            View child = bar.getChildAt(i);
            if (child instanceof TextView) {
                TextView tv = (TextView) child;
                tv.setTextSize(10.8f);
                tv.setSingleLine(true);
                tv.setMinWidth(0);
                tv.setMinimumWidth(0);
                tv.setMinHeight(0);
                tv.setMinimumHeight(0);
                tv.setPadding(dp(a, 9), dp(a, 4), dp(a, 9), dp(a, 4));
                ViewGroup.LayoutParams lp = tv.getLayoutParams();
                if (lp instanceof ViewGroup.MarginLayoutParams) {
                    ViewGroup.MarginLayoutParams mlp = (ViewGroup.MarginLayoutParams) lp;
                    mlp.leftMargin = dp(a, 2);
                    mlp.rightMargin = dp(a, 2);
                    tv.setLayoutParams(mlp);
                }
            }
        }

        if (bar.findViewWithTag("cydhs_v45_pills") != null) return;

        addChip(a, bar, "Antrean", 0xFF0284C7, 0xFFFFFFFF, onQueue).setTag("cydhs_v45_pills");
        addChip(a, bar, "Cari", 0xFF334155, 0xFFFFFFFF, onFind);
        addChip(a, bar, "Incog", 0xFF4F46E5, 0xFFFFFFFF, onIncog);
        addChip(a, bar, "PiP", 0xFF0F766E, 0xFFFFFFFF, onPip);
        addChip(a, bar, "AdBlock", 0xFF059669, 0xFFFFFFFF, onAdBlock);
        addChip(a, bar, "Power", 0xFFB45309, 0xFFFFFFFF, onPower);
    }

    private static Button addChip(Activity a, LinearLayout bar, String label, int bgCol, int fgCol, Runnable action) {
        Button b = new Button(a);
        b.setText(label);
        b.setAllCaps(false);
        b.setSingleLine(true);
        b.setTextSize(10.8f);
        b.setTextColor(fgCol);
        GradientDrawable g = new GradientDrawable();
        g.setColor(bgCol);
        g.setCornerRadius(999f);
        b.setBackground(g);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setPadding(dp(a, 10), dp(a, 4), dp(a, 10), dp(a, 4));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(a, 3);
        lp.rightMargin = dp(a, 3);
        b.setOnClickListener(v -> {
            if (action != null) action.run();
        });
        bar.addView(b, lp);
        return b;
    }
}
