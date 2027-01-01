package com.cydhs.browser;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.content.ComponentCallbacks2;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.webkit.WebBackForwardList;
import android.webkit.WebView;
import android.widget.FrameLayout;
import android.widget.Toast;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class LiveTabPool {

    public interface WebViewFactory {
        WebView createWebView(String tabId);
    }

    public interface OnTabShownListener {
        void onTabShown(String tabId, WebView wv, boolean newlyCreated, String savedUrl, String savedTitle);
    }

    private static class TabMeta {
        final String tabId;
        String url = "";
        String title = "";
        int scrollY = 0;
        int pendingRestoreScrollY = -1;
        long lastAccessMs = 0L;
        volatile boolean hasFormOrOtp = false;
        boolean pinned = false;
        Bundle savedState = null;

        TabMeta(String tabId) {
            this.tabId = tabId;
            this.lastAccessMs = System.currentTimeMillis();
        }
    }

    private static final String PREF = "cydhs_tabs_v63";
    private static final String KEY_MAX_LIVE = "max_live_tabs"; // -1=auto, 0=unlimited
    private static final String KEY_PROTECT_OTP = "protect_otp_form";
    private static final String KEY_AUTO_PAUSE_BG = "auto_pause_bg_media";
    private static final String KEY_AUTO_SCROLL = "auto_restore_scroll";

    private static final String JS_CHECK_FORM_OTP =
            "(function(){try{"
            + "var href=(location.href||'').toLowerCase();"
            + "var isSearch=href.indexOf('google.')>=0&&href.indexOf('/search')>=0"
            + "||href.indexOf('bing.com/search')>=0;"
            + "var els=document.querySelectorAll('input,textarea,[contenteditable=\"true\"]');"
            + "for(var i=0;i<els.length;i++){"
            + "var e=els[i];var t=(e.type||'').toLowerCase();"
            + "if(t==='hidden'||t==='submit'||t==='button'||t==='checkbox'||t==='radio'||t==='reset')continue;"
            + "var meta=((e.name||'')+' '+(e.id||'')+' '+(e.placeholder||'')+' '+(e.autocomplete||'')).toLowerCase();"
            + "if(t==='password'||meta.indexOf('otp')>=0||meta.indexOf('code')>=0||meta.indexOf('kode')>=0"
            + "||meta.indexOf('pin')>=0||meta.indexOf('token')>=0||meta.indexOf('verif')>=0||meta.indexOf('2fa')>=0){"
            + "return '1';}"
            + "if(!isSearch){"
            + "var nm=(e.name||'').toLowerCase();"
            + "var role=(e.getAttribute&&e.getAttribute('role')||'').toLowerCase();"
            + "if(t==='search'||nm==='q'||nm==='query'||role==='searchbox')continue;"
            + "var v=(e.value||e.innerText||'').trim();"
            + "if(v.length>0)return '1';"
            + "}"
            + "}"
            + "return '0';}catch(x){return '0';}})();";

    private static final String JS_PAUSE_MEDIA =
            "(function(){try{document.querySelectorAll('video,audio').forEach(function(m){"
            + "try{if(!m.paused)m.pause();}catch(e){}});}catch(x){}})();";

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static WeakReference<LiveTabPool> instanceRef = new WeakReference<>(null);

    private final Activity activity;
    private final FrameLayout container;
    private final Map<String, WebView> liveViews = new LinkedHashMap<>();
    private final Map<String, TabMeta> metas = new HashMap<>();
    private String activeTabId = null;
    private OnTabShownListener listener = null;

    public LiveTabPool(Activity activity, FrameLayout container) {
        this.activity = activity;
        this.container = container;
        instanceRef = new WeakReference<>(this);
    }

    public static LiveTabPool getInstance() {
        return instanceRef.get();
    }

    public static WebView activeOr(WebView fallback) {
        LiveTabPool p = getInstance();
        if (p != null) {
            WebView a = p.getActiveWebView();
            if (a != null) return a;
        }
        WebView st = SleepTimerManager.getActiveWebView();
        return st != null ? st : fallback;
    }

    public void setOnTabShownListener(OnTabShownListener l) {
        this.listener = l;
    }

    public FrameLayout getContainer() {
        return container;
    }

    public String getActiveTabId() {
        return activeTabId;
    }

    public WebView getActiveWebView() {
        return activeTabId != null ? liveViews.get(activeTabId) : null;
    }

    public int getTabCount() {
        return metas.size();
    }

    public int getLiveCount() {
        return liveViews.size();
    }

    public int getPinnedCount() {
        int c = 0;
        for (TabMeta m : metas.values()) if (m.pinned) c++;
        return c;
    }

    public int getProtectedFormCount() {
        int c = 0;
        for (TabMeta m : metas.values()) if (m.hasFormOrOtp) c++;
        return c;
    }

    public boolean isPinned(String tabId) {
        TabMeta m = metas.get(tabId);
        return m != null && m.pinned;
    }

    public static LiveTabPool wrapInitialWebView(Activity act, String tabId, WebView initialWv, String url, String title) {
        FrameLayout box = new FrameLayout(act);
        if (initialWv != null && initialWv.getParent() instanceof ViewGroup) {
            ViewGroup parent = (ViewGroup) initialWv.getParent();
            ViewGroup.LayoutParams lp = initialWv.getLayoutParams();
            int idx = parent.indexOfChild(initialWv);
            parent.removeViewAt(idx);
            box.addView(initialWv, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            parent.addView(box, idx, lp);
        } else if (initialWv != null) {
            box.addView(initialWv, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        LiveTabPool pool = new LiveTabPool(act, box);
        pool.registerExistingWebView(tabId, initialWv, url, title);
        return pool;
    }

    public void registerExistingWebView(String tabId, WebView wv, String url, String title) {
        if (TextUtils.isEmpty(tabId) || wv == null) return;
        TabMeta meta = getOrCreateMeta(tabId);
        meta.url = safe(url);
        meta.title = safe(title);
        meta.lastAccessMs = System.currentTimeMillis();
        if (wv.getParent() == null) {
            container.addView(wv, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        wv.setVisibility(View.VISIBLE);
        liveViews.put(tabId, wv);
        activeTabId = tabId;
        SleepTimerManager.setActiveWebView(activity, wv);
    }

    public WebView switchTo(String tabId, String fallbackUrl, WebViewFactory factory, boolean loadIfNew) {
        if (TextUtils.isEmpty(tabId)) return getActiveWebView();
        long now = System.currentTimeMillis();

        // Already active & warm — do nothing (zero reload!)
        if (tabId.equals(activeTabId) && liveViews.containsKey(tabId)) {
            WebView cur = liveViews.get(tabId);
            if (cur != null) {
                cur.setVisibility(View.VISIBLE);
                TabMeta m = getOrCreateMeta(tabId);
                m.lastAccessMs = now;
                return cur;
            }
        }

        // 1) Stash previous tab silently (NO wv.onPause(), NO reload!)
        if (activeTabId != null && !activeTabId.equals(tabId)) {
            WebView prev = liveViews.get(activeTabId);
            TabMeta prevMeta = getOrCreateMeta(activeTabId);
            if (prev != null) {
                snapshotMeta(prev, prevMeta);
                prevMeta.lastAccessMs = now;
                if (isProtectFormEnabled(activity)) {
                    final TabMeta fm = prevMeta;
                    try {
                        prev.evaluateJavascript(JS_CHECK_FORM_OTP, res -> fm.hasFormOrOtp = (res != null && res.contains("1")));
                    } catch (Throwable ignored) {}
                }
                if (isAutoPauseBgEnabled(activity)) {
                    try { prev.evaluateJavascript(JS_PAUSE_MEDIA, null); } catch (Throwable ignored) {}
                }
                prev.setVisibility(View.GONE);
            }
        }

        // 2) Show warm tab immediately OR spin up cold/discarded tab
        TabMeta meta = getOrCreateMeta(tabId);
        meta.lastAccessMs = now;
        WebView target = liveViews.get(tabId);
        boolean newlyCreated = false;

        if (target != null) {
            target.setVisibility(View.VISIBLE);
            target.bringToFront();
            target.requestFocus();
            String u = safe(target.getUrl());
            if (!u.isEmpty()) meta.url = u;
            String t = safe(target.getTitle());
            if (!t.isEmpty()) meta.title = t;
        } else {
            if (factory == null) return null;
            trimPoolIfNeeded(false);
            target = factory.createWebView(tabId);
            if (target == null) return null;
            newlyCreated = true;
            if (target.getParent() == null) {
                container.addView(target, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            }
            target.setVisibility(View.VISIBLE);
            target.bringToFront();
            target.requestFocus();
            liveViews.put(tabId, target);

            boolean restored = false;
            if (meta.savedState != null) {
                try {
                    WebBackForwardList list = target.restoreState(meta.savedState);
                    if (list != null && list.getSize() > 0) restored = true;
                } catch (Throwable ignored) {}
                meta.savedState = null;
            }
            if (!restored && loadIfNew) {
                String go = !TextUtils.isEmpty(fallbackUrl) ? fallbackUrl : meta.url;
                if (!TextUtils.isEmpty(go)) {
                    if (isAutoScrollEnabled(activity) && meta.scrollY > 0) {
                        meta.pendingRestoreScrollY = meta.scrollY;
                    }
                    target.loadUrl(go);
                }
            }
        }

        activeTabId = tabId;
        SleepTimerManager.setActiveWebView(activity, target);
        if (listener != null) {
            listener.onTabShown(tabId, target, newlyCreated, meta.url, meta.title);
        }
        return target;
    }

    public void removeTab(String tabId) {
        if (TextUtils.isEmpty(tabId)) return;
        WebView wv = liveViews.remove(tabId);
        metas.remove(tabId);
        if (tabId.equals(activeTabId)) activeTabId = null;
        if (wv != null) destroyWebView(wv);
    }

    public boolean togglePin(String tabId) {
        if (TextUtils.isEmpty(tabId)) return false;
        TabMeta m = getOrCreateMeta(tabId);
        m.pinned = !m.pinned;
        return m.pinned;
    }

    public int freeBackgroundRam() {
        int freed = 0;
        List<String> victims = new ArrayList<>();
        for (Map.Entry<String, WebView> e : liveViews.entrySet()) {
            String id = e.getKey();
            if (id.equals(activeTabId)) continue;
            TabMeta m = metas.get(id);
            if (m != null && (m.pinned || (isProtectFormEnabled(activity) && m.hasFormOrOtp))) continue;
            victims.add(id);
        }
        for (String id : victims) {
            if (discardTab(id, false)) freed++;
        }
        return freed;
    }

    public void trimPoolIfNeeded(boolean aggressive) {
        int maxLive = getMaxLiveTabs(activity);
        if (maxLive == 0 && !aggressive) return;
        int limit = aggressive ? Math.max(1, (maxLive == 0 ? 4 : maxLive / 2)) : maxLive;
        while (liveViews.size() >= limit) {
            String victim = pickDiscardVictim(aggressive);
            if (victim == null) break;
            if (!discardTab(victim, aggressive)) break;
        }
    }

    private String pickDiscardVictim(boolean allowDirty) {
        String bestId = null;
        long oldest = Long.MAX_VALUE;
        boolean protectForm = isProtectFormEnabled(activity);

        // Pass 1: clean, unpinned, non-active tabs
        for (String id : liveViews.keySet()) {
            if (id.equals(activeTabId)) continue;
            TabMeta m = metas.get(id);
            if (m == null) continue;
            if (m.pinned) continue;
            if (protectForm && m.hasFormOrOtp) continue;
            if (m.lastAccessMs < oldest) {
                oldest = m.lastAccessMs;
                bestId = id;
            }
        }
        if (bestId != null || !allowDirty) return bestId;

        // Pass 2 (only on critical memory pressure): unpinned non-active
        for (String id : liveViews.keySet()) {
            if (id.equals(activeTabId)) continue;
            TabMeta m = metas.get(id);
            if (m == null || m.pinned) continue;
            if (m.lastAccessMs < oldest) {
                oldest = m.lastAccessMs;
                bestId = id;
            }
        }
        return bestId;
    }

    private boolean discardTab(String tabId, boolean force) {
        if (TextUtils.isEmpty(tabId) || tabId.equals(activeTabId)) return false;
        TabMeta m = metas.get(tabId);
        if (m == null || m.pinned) return false;
        if (!force && isProtectFormEnabled(activity) && m.hasFormOrOtp) return false;
        WebView wv = liveViews.get(tabId);
        if (wv == null) return false;

        snapshotMeta(wv, m);
        try {
            Bundle b = new Bundle();
            WebBackForwardList list = wv.saveState(b);
            if (list != null && list.getSize() > 0) m.savedState = b;
        } catch (Throwable ignored) {}

        liveViews.remove(tabId);
        destroyWebView(wv);
        return true;
    }

    private void snapshotMeta(WebView wv, TabMeta m) {
        try {
            String u = safe(wv.getUrl());
            if (!u.isEmpty()) m.url = u;
            String t = safe(wv.getTitle());
            if (!t.isEmpty()) m.title = t;
            m.scrollY = wv.getScrollY();
        } catch (Throwable ignored) {}
    }

    public static void onTrimMemory(int level) {
        LiveTabPool p = getInstance();
        if (p == null) return;
        MAIN.post(() -> {
            if (level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE) {
                p.trimPoolIfNeeded(true);
            } else if (level >= ComponentCallbacks2.TRIM_MEMORY_MODERATE
                    || level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL) {
                p.trimPoolIfNeeded(false);
                p.freeBackgroundRam();
            } else if (level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
                p.trimPoolIfNeeded(false);
            }
        });
    }

    public static void onPageFinished(WebView wv, String url) {
        LiveTabPool p = getInstance();
        if (p == null || wv == null) return;
        for (Map.Entry<String, WebView> e : p.liveViews.entrySet()) {
            if (e.getValue() == wv) {
                TabMeta m = p.metas.get(e.getKey());
                if (m != null) {
                    if (!TextUtils.isEmpty(url)) m.url = url;
                    String t = safe(wv.getTitle());
                    if (!t.isEmpty()) m.title = t;
                    if (m.pendingRestoreScrollY > 0 && isAutoScrollEnabled(p.activity)) {
                        final int y = m.pendingRestoreScrollY;
                        m.pendingRestoreScrollY = -1;
                        wv.postDelayed(() -> {
                            try {
                                wv.evaluateJavascript("(function(){try{window.scrollTo(0," + y + ");}catch(x){}})();", null);
                            } catch (Throwable ignored) {}
                        }, 200L);
                    }
                }
                break;
            }
        }
    }

    public void destroyAll() {
        List<WebView> all = new ArrayList<>(liveViews.values());
        liveViews.clear();
        activeTabId = null;
        for (WebView wv : all) destroyWebView(wv);
        metas.clear();
        if (instanceRef.get() == this) instanceRef.clear();
    }

    public static void destroyActive() {
        LiveTabPool p = getInstance();
        if (p != null) p.destroyAll();
    }

    private void destroyWebView(WebView wv) {
        if (wv == null) return;
        try {
            ViewParent vp = wv.getParent();
            if (vp instanceof ViewGroup) ((ViewGroup) vp).removeView(wv);
        } catch (Throwable ignored) {}
        try { wv.stopLoading(); } catch (Throwable ignored) {}
        try { wv.loadUrl("about:blank"); } catch (Throwable ignored) {}
        try { wv.clearHistory(); } catch (Throwable ignored) {}
        try { wv.removeAllViews(); } catch (Throwable ignored) {}
        try { wv.destroy(); } catch (Throwable ignored) {}
    }

    private TabMeta getOrCreateMeta(String tabId) {
        TabMeta m = metas.get(tabId);
        if (m == null) {
            m = new TabMeta(tabId);
            metas.put(tabId, m);
        }
        return m;
    }

    public static int getAutoMaxTabs(Context ctx) {
        long mb = getTotalRamMb(ctx);
        if (mb >= 10000L) return 10;
        if (mb >= 6000L) return 8;
        if (mb >= 4000L) return 5;
        return 3;
    }

    public static int getMaxLiveTabs(Context ctx) {
        int raw = ctx.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE)
                .getInt(KEY_MAX_LIVE, -1);
        if (raw == 0) return 0;
        if (raw > 0) return raw;
        return getAutoMaxTabs(ctx);
    }

    public static boolean isProtectFormEnabled(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE)
                .getBoolean(KEY_PROTECT_OTP, true);
    }

    public static boolean isAutoPauseBgEnabled(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE)
                .getBoolean(KEY_AUTO_PAUSE_BG, false);
    }

    public static boolean isAutoScrollEnabled(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE)
                .getBoolean(KEY_AUTO_SCROLL, true);
    }

    public static void showSettingsDialog(Activity act) {
        if (act == null || act.isFinishing() || (Build.VERSION.SDK_INT >= 17 && act.isDestroyed())) return;
        SharedPreferences sp = act.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        LiveTabPool pool = getInstance();
        int rawMax = sp.getInt(KEY_MAX_LIVE, -1);
        int effMax = getMaxLiveTabs(act);
        String maxLbl = rawMax == -1 ? ("Auto (" + effMax + " tab)") : (rawMax == 0 ? "Unlimited" : (rawMax + " tab"));
        boolean protOtp = isProtectFormEnabled(act);
        boolean autoPause = isAutoPauseBgEnabled(act);
        boolean autoScroll = isAutoScrollEnabled(act);
        long availMb = getAvailRamMb(act);
        long totalMb = getTotalRamMb(act);

        String status = pool != null
                ? ("Aktif: " + pool.getLiveCount() + "/" + (effMax == 0 ? "∞" : effMax)
                    + " WebView hidup • Pin: " + pool.getPinnedCount()
                    + " • Form/OTP: " + pool.getProtectedFormCount())
                : "Engine siap (menunggu sambungan tab MainActivity)";

        String[] items = {
                "📊 Status: " + status,
                "🧠 RAM Tersedia: " + availMb + " / " + totalMb + " MB",
                "🔢 Batas Tab Hidup di RAM: " + maxLbl,
                "🛡 Proteksi Tab OTP / Form: " + (protOtp ? "ON" : "OFF"),
                "🔇 Auto-Pause Video Tab Belakang: " + (autoPause ? "ON" : "OFF"),
                "📜 Auto-Restore Posisi Scroll: " + (autoScroll ? "ON" : "OFF"),
                (pool != null && pool.isPinned(pool.getActiveTabId()))
                        ? "📌 Lepas Pin Tab Ini"
                        : "📌 Pin Tab Ini (Anti-Buang RAM)",
                "🧹 Bebaskan RAM Sekarang (Buang Tab Bersih)"
        };

        new AlertDialog.Builder(act)
                .setTitle("📑 Live Tab Engine v6.3")
                .setItems(items, (d, i) -> {
                    switch (i) {
                        case 2:
                            showMaxPicker(act);
                            break;
                        case 3:
                            sp.edit().putBoolean(KEY_PROTECT_OTP, !protOtp).apply();
                            Toast.makeText(act, "Proteksi OTP/Form: " + (!protOtp ? "ON" : "OFF"), Toast.LENGTH_SHORT).show();
                            break;
                        case 4:
                            sp.edit().putBoolean(KEY_AUTO_PAUSE_BG, !autoPause).apply();
                            Toast.makeText(act, "Auto-Pause Media Tab Belakang: " + (!autoPause ? "ON" : "OFF"), Toast.LENGTH_SHORT).show();
                            break;
                        case 5:
                            sp.edit().putBoolean(KEY_AUTO_SCROLL, !autoScroll).apply();
                            Toast.makeText(act, "Auto-Restore Scroll: " + (!autoScroll ? "ON" : "OFF"), Toast.LENGTH_SHORT).show();
                            break;
                        case 6:
                            if (pool != null && pool.getActiveTabId() != null) {
                                boolean pinned = pool.togglePin(pool.getActiveTabId());
                                Toast.makeText(act, pinned ? "Tab di-Pin (aman dari RAM cleanup)" : "Pin tab dilepas", Toast.LENGTH_SHORT).show();
                            } else {
                                Toast.makeText(act, "Belum tersambung ke daftar tab MainActivity", Toast.LENGTH_SHORT).show();
                            }
                            break;
                        case 7:
                            if (pool != null) {
                                int freed = pool.freeBackgroundRam();
                                Toast.makeText(act, freed + " tab latar belakang dilepas dari RAM", Toast.LENGTH_SHORT).show();
                            } else {
                                Toast.makeText(act, "Belum tersambung ke daftar tab MainActivity", Toast.LENGTH_SHORT).show();
                            }
                            break;
                    }
                })
                .setNegativeButton("Tutup", null)
                .show();
    }

    private static void showMaxPicker(Activity act) {
        int auto = getAutoMaxTabs(act);
        final int[] vals = {-1, 3, 5, 8, 10, 15, 20, 0};
        final String[] lbls = {
                "Auto sesuai RAM (" + auto + " tab)",
                "3 tab hidup (Super Hemat RAM)",
                "5 tab hidup (Hemat RAM)",
                "8 tab hidup (Seimbang)",
                "10 tab hidup (Lega)",
                "15 tab hidup (Power User)",
                "20 tab hidup (Berat)",
                "Unlimited (Jangan buang tab)"
        };
        int cur = act.getSharedPreferences(PREF, Context.MODE_PRIVATE).getInt(KEY_MAX_LIVE, -1);
        int sel = 0;
        for (int i = 0; i < vals.length; i++) if (vals[i] == cur) sel = i;
        new AlertDialog.Builder(act)
                .setTitle("Batas Tab Hidup di RAM")
                .setSingleChoiceItems(lbls, sel, (d, i) -> {
                    act.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putInt(KEY_MAX_LIVE, vals[i]).apply();
                    LiveTabPool p = getInstance();
                    if (p != null) p.trimPoolIfNeeded(false);
                    Toast.makeText(act, "Diset: " + lbls[i], Toast.LENGTH_SHORT).show();
                    d.dismiss();
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    private static long getTotalRamMb(Context ctx) {
        try {
            ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
            if (am == null) return 4096L;
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            if (Build.VERSION.SDK_INT >= 16 && mi.totalMem > 0) return mi.totalMem / (1024L * 1024L);
        } catch (Throwable ignored) {}
        return 4096L;
    }

    private static long getAvailRamMb(Context ctx) {
        try {
            ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
            if (am == null) return 0L;
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            return mi.availMem / (1024L * 1024L);
        } catch (Throwable ignored) {}
        return 0L;
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }
}
