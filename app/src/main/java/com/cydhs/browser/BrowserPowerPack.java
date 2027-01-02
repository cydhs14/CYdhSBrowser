package com.cydhs.browser;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.text.TextUtils;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.widget.Toast;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

public class BrowserPowerPack {

    private static final String PREF = "cydhs_power_prefs";
    private static final String KEY_ADBLOCK = "adblock_on";
    private static final String KEY_BGPLAY = "bgplay_on";
    private static final String KEY_DESKTOP = "desktop_on";
    private static final String KEY_WHITELIST = "ad_whitelist";

    private static final AtomicInteger BLOCKED_COUNT = new AtomicInteger(0);
    private static volatile boolean adBlockEnabled = true;
    private static volatile boolean bgPlayEnabled = true;
    private static volatile boolean desktopEnabled = false;
    private static volatile boolean autoScrollOn = false;
    private static volatile boolean smartDarkOn = false;
    private static volatile Set<String> whitelist = new HashSet<>();
    private static volatile String mobileUa = null;
    private static final String DESKTOP_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36";

    private static final Set<String> TRACKING_PARAMS = new HashSet<>(Arrays.asList(
            "utm_source", "utm_medium", "utm_campaign", "utm_term", "utm_content",
            "fbclid", "gclid", "dclid", "si", "igshid", "igsh", "ref", "feature", "spm"
    ));

    public static void init(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        adBlockEnabled = sp.getBoolean(KEY_ADBLOCK, true);
        bgPlayEnabled = sp.getBoolean(KEY_BGPLAY, true);
        desktopEnabled = sp.getBoolean(KEY_DESKTOP, false);
        whitelist = new HashSet<>(sp.getStringSet(KEY_WHITELIST, new HashSet<>()));
        AdFilterManager.init(ctx);
        DownloadQueueManager.init(ctx);
        MediaOverlayManager.init(ctx);
        ExtensionManager.init(ctx);
    }

    public static boolean isBackgroundPlayEnabled() { return bgPlayEnabled; }
    public static boolean isAdBlockEnabled() { return adBlockEnabled; }
    public static int getBlockedCount() { return BLOCKED_COUNT.get(); }

    private static String hostOf(String url) {
        if (TextUtils.isEmpty(url)) return "";
        try {
            String h = url.contains("://") ? Uri.parse(url).getHost() : url;
            return h == null ? "" : h.toLowerCase(Locale.ROOT);
        } catch (Exception e) {
            return "";
        }
    }

    private static boolean isWhitelisted(String host) {
        if (TextUtils.isEmpty(host)) return false;
        for (String w : whitelist) {
            if (host.equals(w) || host.endsWith("." + w)) return true;
        }
        return false;
    }

    public static WebResourceResponse blockIfAd(String reqUrl, String pageHost) {
        if (!adBlockEnabled || TextUtils.isEmpty(reqUrl)) return null;
        if (isWhitelisted(hostOf(pageHost))) return null;
        String host = hostOf(reqUrl);
        if (TextUtils.isEmpty(host)) return null;
        if (AdFilterManager.isBlockedHost(host)) {
            BLOCKED_COUNT.incrementAndGet();
            return new WebResourceResponse("text/plain", "utf-8", new ByteArrayInputStream(new byte[0]));
        }
        return null;
    }

    public static boolean isSniffableMediaUrl(String url) {
        if (TextUtils.isEmpty(url)) return false;
        String l = url.toLowerCase(Locale.ROOT);
        if (l.startsWith("data:") || l.endsWith(".jpg") || l.endsWith(".png") || l.endsWith(".webp") || l.endsWith(".css") || l.endsWith(".js")) return false;
        return l.contains(".m3u8") || l.contains(".mpd") || l.contains(".mp4")
                || l.contains(".webm") || l.contains(".m4a") || l.contains(".mp3");
    }

    public static String buildPowerInjectJs(String pageUrl) {
        boolean adHide = adBlockEnabled && !isWhitelisted(hostOf(pageUrl));
        StringBuilder js = new StringBuilder();
        js.append("(function(){try{");
        js.append(BrowserProPackV5.buildConsoleHookJs());
        js.append(MediaOverlayManager.buildInjectJs());
        js.append("if(!window.__cydhs_spa){window.__cydhs_spa=1;window.__cydhs_last_href=location.href;");
        js.append("var _upd=function(){window.__cydhs_last_href=location.href;};");
        js.append("['pushState','replaceState'].forEach(function(k){var o=history[k];if(o){history[k]=function(){var r=o.apply(this,arguments);_upd();return r;};}});");
        js.append("window.addEventListener('popstate',_upd);setInterval(_upd,1200);}");
        if (bgPlayEnabled) {
            js.append("if(!window.__cydhs_bg){window.__cydhs_bg=1;");
            js.append("try{Object.defineProperty(document,'hidden',{get:function(){return false;},configurable:true});");
            js.append("Object.defineProperty(document,'visibilityState',{get:function(){return 'visible';},configurable:true});}catch(e){}");
            js.append("document.addEventListener('visibilitychange',function(e){e.stopImmediatePropagation();},true);}");
        }
        js.append("if(!window.__cydhs_sn){window.__cydhs_sn=1;");
        js.append("var _rep=function(u){try{if(!u||typeof u!=='string')return;if(u.indexOf('googlevideo.com')>=0)return;");
        js.append("var l=u.toLowerCase();if(/\\.(m3u8|mpd|mp4|webm|m4a|mp3)(\\?|#|$)/.test(l)){if(window.CYdhSBridge&&CYdhSBridge.captureMedia)CYdhSBridge.captureMedia(u);}}catch(e){}};");
        js.append("var _of=window.fetch;if(_of){window.fetch=function(i){try{_rep(typeof i==='string'?i:(i&&i.url));}catch(e){}return _of.apply(this,arguments);};}");
        js.append("var _ox=XMLHttpRequest.prototype.open;XMLHttpRequest.prototype.open=function(m,u){try{_rep(u);}catch(e){}return _ox.apply(this,arguments);};");
        js.append("setInterval(function(){try{document.querySelectorAll('video,audio,source').forEach(function(el){_rep(el.currentSrc||el.src);});}catch(e){}},2500);}");
        if (adHide) {
            js.append("if(!document.getElementById('__cydhs_adcss')){var st=document.createElement('style');st.id='__cydhs_adcss';");
            js.append("st.textContent='ins.adsbygoogle,[id^=\"google_ads_\"],iframe[src*=\"doubleclick\"],iframe[src*=\"googlesyndication\"],.ad-banner,.ads-container,.taboola-widget{display:none!important;height:0!important;}';");
            js.append("(document.head||document.documentElement).appendChild(st);}");
        }
        js.append("}catch(e){}})();");
        return js.toString();
    }

    public static void applyDesktopMode(WebView webView) {
        if (webView == null) return;
        WebSettings ws = webView.getSettings();
        if (mobileUa == null) mobileUa = ws.getUserAgentString();
        ws.setUserAgentString(ChromeSessionManager.buildCleanChromeUa(
                desktopEnabled ? DESKTOP_UA : (mobileUa != null ? mobileUa : ws.getUserAgentString()), desktopEnabled));
        ws.setUseWideViewPort(true);
        ws.setLoadWithOverviewMode(true);
        ws.setSupportZoom(true);
        ws.setBuiltInZoomControls(true);
        ws.setDisplayZoomControls(false);
    }

    public static void openReaderMode(WebView webView) {
        if (webView == null) return;
        String js = "(function(){try{"
                + "if(document.getElementById('__cydhs_reader')){document.getElementById('__cydhs_reader').remove();return;}"
                + "var src=document.querySelector('article,main,[role=\"main\"]')||document.body;"
                + "var t=(document.title||'Bacaan').replace(/</g,'&lt;');"
                + "var paras=[];src.querySelectorAll('h1,h2,h3,p,li,blockquote').forEach(function(el){var tx=(el.innerText||'').trim();if(tx.length>18)paras.push('<'+el.tagName.toLowerCase()+'>'+tx.replace(/</g,'&lt;')+'</'+el.tagName.toLowerCase()+'>');});"
                + "var box=document.createElement('div');box.id='__cydhs_reader';"
                + "box.style.cssText='position:fixed;inset:0;z-index:2147483647;background:#F8FAFC;color:#0F172A;overflow-y:auto;padding:18px 20px 80px;font:17px/1.68 Georgia,serif;';"
                + "var bar='<div style=\"position:sticky;top:0;background:#E2E8F0;padding:8px;border-radius:10px;display:flex;gap:8px;margin-bottom:14px;font-family:sans-serif;font-size:13px;\">"
                + "<button onclick=\"var r=document.getElementById(\\'__cydhs_reader\\');r.style.background=\\'#F8FAFC\\';r.style.color=\\'#0F172A\\'\">Terang</button>"
                + "<button onclick=\"var r=document.getElementById(\\'__cydhs_reader\\');r.style.background=\\'#F5EBD6\\';r.style.color=\\'#2C2218\\'\">Sepia</button>"
                + "<button onclick=\"var r=document.getElementById(\\'__cydhs_reader\\');r.style.background=\\'#0F172A\\';r.style.color=\\'#E2E8F0\\'\">Gelap</button>"
                + "<button onclick=\"var r=document.getElementById(\\'__cydhs_reader\\');r.style.fontSize=(parseInt(r.style.fontSize||17)+2)+\\'px\\'\">A+</button>"
                + "<button onclick=\"var r=document.getElementById(\\'__cydhs_reader\\');r.style.fontSize=Math.max(12,parseInt(r.style.fontSize||17)-2)+\\'px\\'\">A-</button>"
                + "<button style=\"margin-left:auto\" onclick=\"document.getElementById(\\'__cydhs_reader\\').remove()\">Tutup</button></div>';"
                + "box.innerHTML=bar+'<h1 style=\"font-size:22px;line-height:1.3\">'+t+'</h1>'+(paras.length?paras.join(''):'<p>Konten tidak terdeteksi otomatis.</p>');"
                + "document.body.appendChild(box);}catch(e){}})();";
        webView.evaluateJavascript(js, null);
    }

    public static String cleanTrackingUrl(String rawUrl) {
        if (TextUtils.isEmpty(rawUrl)) return "";
        try {
            Uri u = Uri.parse(rawUrl);
            if (TextUtils.isEmpty(u.getQuery())) return rawUrl;
            Uri.Builder b = u.buildUpon().clearQuery();
            for (String k : u.getQueryParameterNames()) {
                if (TRACKING_PARAMS.contains(k.toLowerCase(Locale.ROOT))) continue;
                for (String v : u.getQueryParameters(k)) b.appendQueryParameter(k, v);
            }
            return b.build().toString();
        } catch (Exception e) {
            return rawUrl;
        }
    }

    public static void showPowerMenu(Activity activity, WebView webView, EmbeddedMediaEngine.LogCallback logCb, Runnable openDownloader) {
        String curUrl = webView != null ? webView.getUrl() : "";
        String host = hostOf(curUrl);
        boolean wl = isWhitelisted(host);

        String[] items = new String[]{
                "🧩 Ekstensi & Userscript (.crx/.xpi/.zip/.user.js) [" + ExtensionManager.getActiveCount() + " ON]",
                "⬇ Download Pro (yt-dlp + FFmpeg di APK)",
                "📥 Antrean Download & Folder CYdhSBrowser",
                "🌐 Terjemahkan Halaman (ID/EN/JA/dll)",
                "🛠 Mini DevTools (Console / JS REPL / Storage / DOM)",
                "🔐 Vault Autofill (AES-256-GCM)",
                "⚙ Pengaturan & Hapus Data Situs Ini",
                "📄 Export / Print ke PDF",
                "🕵 Mode Incognito (Profil Terpisah)",
                "📺 Picture-in-Picture (PiP Video)",
                "🔎 Cari di Halaman (Find in Page)",
                "🛡 AdBlock: " + (adBlockEnabled ? "ON" : "OFF") + " (" + BLOCKED_COUNT.get() + " blok | " + AdFilterManager.getDomainCount() + " domain)",
                "🌐 Update Filter AdBlock (EasyList + AdAway) [" + AdFilterManager.getLastUpdateLabel() + "]",
                (wl ? "✅ Izinkan iklan di " : "🚫 Whitelist situs: ") + (TextUtils.isEmpty(host) ? "-" : host),
                "🎧 Background Play (Foreground Service): " + (bgPlayEnabled ? "ON" : "OFF"),
                "🖥 Mode Desktop: " + (desktopEnabled ? "ON" : "OFF"),
                "📖 Reader Mode (Baca Bersih + A+/A-)",
                "🌓 Smart Dark Content: " + (smartDarkOn ? "ON" : "OFF"),
                "⏬ Auto-Scroll: " + (autoScrollOn ? "STOP" : "MULAI"),
                "🧹 Salin URL Bersih (tanpa utm/si/fbclid)",
                "🔄 Update Engine yt-dlp (Nightly)",
                "🗑 Bersihkan Cache Temp yt-dlp",
                "🎯 Tombol Download per Video: " + (MediaOverlayManager.isEnabled() ? "ON" : "OFF"),
                "🎞 Lihat Media Terkelompok (Anti Bingung)",
                "🔍 Cari Cepat + Autocomplete Google & Bangs",
                "🌐 Ganti Default Search Engine (Saat ini: " + SearchEngineHelper.getEngineLabel(activity) + ")",
                "🤖 AI Lokal Qwen (Ringkas / Tanya / .srt)",
                "🍪 Export cookies.txt untuk yt-dlp",
                "◫ Split-Screen Dual WebView",
                "🗂 Sesi, Tab Grid & Backup Bookmark .html",
                "🌙 Sleep Timer & Remote Media (-15s / +15s)",
                "📷 QR Code Share & Scanner Kamera",
                "🛠 Essentials Hub (DL / Dark / Site / Lock / Log)"
        };

        new AlertDialog.Builder(activity)
                .setTitle("⚡ CYdhS Power Pack v5.0 Ext-Pro")
                .setItems(items, (d, i) -> {
                    SharedPreferences sp = activity.getSharedPreferences(PREF, Context.MODE_PRIVATE);
                    switch (i) {
                        case 0: ExtensionManager.showManagerDialog(activity, webView); break;
                        case 1: if (openDownloader != null) openDownloader.run(); break;
                        case 2: DownloadQueueManager.showQueueDialog(activity); break;
                        case 3: BrowserProPackV5.showTranslateDialog(activity, webView); break;
                        case 4: BrowserProPackV5.showDevTools(activity, webView); break;
                        case 5: BrowserProPackV5.showVaultDialog(activity, webView); break;
                        case 6: BrowserProPackV5.showSiteSettings(activity, webView); break;
                        case 7: BrowserProPackV5.exportPdf(activity, webView); break;
                        case 8: DailyFeaturesPack.openIncognito(activity, curUrl); break;
                        case 9: DailyFeaturesPack.enterPip(activity, webView); break;
                        case 10: DailyFeaturesPack.showFindInPage(activity, null, webView); break;
                        case 11:
                            adBlockEnabled = !adBlockEnabled;
                            sp.edit().putBoolean(KEY_ADBLOCK, adBlockEnabled).apply();
                            Toast.makeText(activity, "AdBlock: " + (adBlockEnabled ? "ON" : "OFF"), Toast.LENGTH_SHORT).show();
                            if (webView != null) webView.reload();
                            break;
                        case 12:
                            AdFilterManager.updateFiltersAsync(activity, (ok, msg) -> {
                                if (ok && webView != null) webView.reload();
                            });
                            break;
                        case 13:
                            if (!TextUtils.isEmpty(host)) {
                                if (wl) whitelist.remove(host); else whitelist.add(host);
                                sp.edit().putStringSet(KEY_WHITELIST, new HashSet<>(whitelist)).apply();
                                Toast.makeText(activity, (wl ? "Dihapus dari whitelist: " : "Di-whitelist: ") + host, Toast.LENGTH_SHORT).show();
                                if (webView != null) webView.reload();
                            }
                            break;
                        case 14:
                            bgPlayEnabled = !bgPlayEnabled;
                            sp.edit().putBoolean(KEY_BGPLAY, bgPlayEnabled).apply();
                            if (!bgPlayEnabled) MediaBgService.stop(activity);
                            Toast.makeText(activity, "Background Play: " + (bgPlayEnabled ? "ON" : "OFF"), Toast.LENGTH_SHORT).show();
                            break;
                        case 15:
                            desktopEnabled = !desktopEnabled;
                            sp.edit().putBoolean(KEY_DESKTOP, desktopEnabled).apply();
                            applyDesktopMode(webView);
                            if (webView != null) webView.reload();
                            break;
                        case 16: openReaderMode(webView); break;
                        case 17:
                            smartDarkOn = !smartDarkOn;
                            if (webView != null) {
                                String cssJs = smartDarkOn
                                        ? "(function(){var s=document.getElementById('__cydhs_dark');if(!s){s=document.createElement('style');s.id='__cydhs_dark';s.textContent='html{filter:invert(0.92) hue-rotate(180deg)!important;background:#111!important;}img,video,picture,svg{filter:invert(1) hue-rotate(180deg)!important;}';(document.head||document.documentElement).appendChild(s);}})();"
                                        : "(function(){var s=document.getElementById('__cydhs_dark');if(s)s.remove();})();";
                                webView.evaluateJavascript(cssJs, null);
                            }
                            break;
                        case 18:
                            autoScrollOn = !autoScrollOn;
                            if (webView != null) {
                                webView.evaluateJavascript(autoScrollOn
                                        ? "window.__cydhs_scr=setInterval(function(){window.scrollBy(0,2);},28);"
                                        : "if(window.__cydhs_scr)clearInterval(window.__cydhs_scr);", null);
                            }
                            break;
                        case 19:
                            String clean = cleanTrackingUrl(curUrl);
                            ClipboardManager cm = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
                            if (cm != null && !TextUtils.isEmpty(clean)) {
                                cm.setPrimaryClip(ClipData.newPlainText("Clean URL", clean));
                                Toast.makeText(activity, "URL bersih disalin!", Toast.LENGTH_SHORT).show();
                            }
                            break;
                        case 20: EmbeddedMediaEngine.updateEngineAsync(activity, true, logCb); break;
                        case 22: MediaOverlayManager.toggleEnabled(activity, webView); break;
                        case 23: MediaOverlayManager.showAllDetectedSheet(activity, webView, null); break;
                        case 24: SearchEngineHelper.showSearchDialog(activity, webView); break;
                        case 25: SearchEngineHelper.showEnginePicker(activity, webView); break;
                        case 26: LocalAiAssistant.showMenu(activity, webView); break;
                        case 27: YtdlpCookieHelper.showCookieDialog(activity, curUrl); break;
                        case 28: {
                            android.content.Intent si = new android.content.Intent(activity, SplitScreenActivity.class);
                            si.putExtra(SplitScreenActivity.EXTRA_TOP_URL, curUrl);
                            activity.startActivity(si); break; }
                        case 29: SessionBackupManager.showHubDialog(activity, webView); break;
                        case 30: SleepTimerManager.showDialog(activity, webView); break;
                        case 31: {
                            android.content.Intent qi = new android.content.Intent(activity, QrToolActivity.class);
                            qi.putExtra(QrToolActivity.EXTRA_TEXT, curUrl);
                            activity.startActivityForResult(qi, QrToolActivity.REQ_QR_SCAN); break; }
                        case 32: BrowserEssentialsHelper.showEssentialsHub(activity, webView); break;
                        case 21:
                            try {
                                File c = activity.getExternalCacheDir();
                                int del = 0;
                                if (c != null && c.listFiles() != null) {
                                    for (File f : c.listFiles()) {
                                        if (f.getName().startsWith("ytdlp_")) { del++; deleteDir(f); }
                                    }
                                }
                                Toast.makeText(activity, "Temp dibersihkan (" + del + " folder)", Toast.LENGTH_SHORT).show();
                            } catch (Exception ignored) {}
                            break;
                    }
                })
                .setNegativeButton("Tutup", null)
                .show();
    }

    private static void deleteDir(File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory() && f.listFiles() != null) {
            for (File k : f.listFiles()) deleteDir(k);
        }
        try { f.delete(); } catch (Exception ignored) {}
    }
}
