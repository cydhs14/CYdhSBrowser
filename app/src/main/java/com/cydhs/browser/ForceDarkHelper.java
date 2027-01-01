package com.cydhs.browser;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.text.TextUtils;
import android.webkit.WebView;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

public class ForceDarkHelper {

    private static final String PREF = "cydhs_essentials_v62";
    private static final String KEY_GLOBAL = "force_dark_global";
    private static final String KEY_EXCLUDED = "force_dark_excluded";
    private static final String KEY_FORCED = "force_dark_forced";

    public static boolean isGlobalEnabled(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE)
                .getBoolean(KEY_GLOBAL, false);
    }

    public static boolean toggleGlobal(Context ctx, WebView wv, String url) {
        boolean next = !isGlobalEnabled(ctx);
        ctx.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_GLOBAL, next).apply();
        applyIfEnabled(ctx, wv, url);
        return next;
    }

    public static boolean isEnabledForUrl(Context ctx, String url) {
        String host = hostOf(url);
        SharedPreferences sp = ctx.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
        if (!TextUtils.isEmpty(host)) {
            Set<String> ex = sp.getStringSet(KEY_EXCLUDED, new HashSet<>());
            Set<String> fo = sp.getStringSet(KEY_FORCED, new HashSet<>());
            if (fo.contains(host)) return true;
            if (ex.contains(host)) return false;
        }
        return sp.getBoolean(KEY_GLOBAL, false);
    }

    public static boolean toggleForUrl(Context ctx, WebView wv, String url) {
        String host = hostOf(url);
        if (TextUtils.isEmpty(host)) return toggleGlobal(ctx, wv, url);
        SharedPreferences sp = ctx.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
        Set<String> ex = new HashSet<>(sp.getStringSet(KEY_EXCLUDED, new HashSet<>()));
        Set<String> fo = new HashSet<>(sp.getStringSet(KEY_FORCED, new HashSet<>()));
        boolean currentlyOn = isEnabledForUrl(ctx, url);
        if (currentlyOn) {
            fo.remove(host);
            ex.add(host);
        } else {
            ex.remove(host);
            fo.add(host);
        }
        sp.edit().putStringSet(KEY_EXCLUDED, ex).putStringSet(KEY_FORCED, fo).apply();
        applyIfEnabled(ctx, wv, url);
        return !currentlyOn;
    }

    public static void applyIfEnabled(Context ctx, WebView wv, String url) {
        if (ctx == null || wv == null) return;
        boolean on = isEnabledForUrl(ctx, url);
        String js = "(function(){try{var id='__cydhs_fdark';var el=document.getElementById(id);"
                + (on
                ? "if(!el){el=document.createElement('style');el.id=id;"
                + "el.textContent='html{filter:invert(0.92) hue-rotate(180deg)!important;background:#111!important;}"
                + "img,video,picture,canvas,svg,iframe{filter:invert(1) hue-rotate(180deg)!important;}';"
                + "(document.head||document.documentElement).appendChild(el);}"
                : "if(el)el.remove();")
                + "}catch(e){}})();";
        wv.evaluateJavascript(js, null);
    }

    private static String hostOf(String url) {
        try {
            if (TextUtils.isEmpty(url) || !url.startsWith("http")) return "";
            String h = Uri.parse(url).getHost();
            return h == null ? "" : h.replaceFirst("^www\\.", "").toLowerCase(Locale.ROOT);
        } catch (Throwable ignored) {
            return "";
        }
    }
}
