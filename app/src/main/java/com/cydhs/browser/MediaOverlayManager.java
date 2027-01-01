package com.cydhs.browser;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MediaOverlayManager {

    private static final String PREF = "cydhs_media_overlay";
    private static final String KEY_ENABLED = "btn_enabled";
    private static final int MAX_CAPTURED = 160;

    private static final Pattern TWIMG_ID = Pattern.compile("video\\.twimg\\.com/[^/]+/(\\d+)/", Pattern.CASE_INSENSITIVE);
    private static final Pattern TWIMG_THUMB_ID = Pattern.compile("twimg\\.com/(?:amplify_video|ext_tw_video)_thumb/(\\d+)/", Pattern.CASE_INSENSITIVE);
    private static final Pattern RES_PAT = Pattern.compile("/(\\d{2,5})x(\\d{2,5})(?:/|\\.)");
    private static final Pattern AUDIO_BR = Pattern.compile("/mp4a/(?:\\d+/\\d+/)?(\\d+)(?:/|\\.)");

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Object URL_LOCK = new Object();
    private static final LinkedHashSet<String> CAPTURED = new LinkedHashSet<>();
    private static final Map<WebView, Boolean> ATTACHED = new WeakHashMap<>();

    private static volatile boolean enabled = true;
    private static volatile boolean initialized = false;
    private static WeakReference<Activity> actRef = new WeakReference<>(null);
    private static WeakReference<WebView> wvRef = new WeakReference<>(null);

    public static class MediaEntry {
        public String url;
        public String mediaId;
        public String label;
        public String shortHint;
        public int score;
        public boolean isTwimg;
        public boolean isMasterHls;
        public boolean isDirectFile;
        public boolean isSplitOnly;
        public boolean isAudioOnly;
    }

    public static void init(Context ctx) {
        if (initialized || ctx == null) return;
        SharedPreferences sp = ctx.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
        enabled = sp.getBoolean(KEY_ENABLED, true);
        initialized = true;
    }

    public static boolean isEnabled() {
        return enabled;
    }

    public static void toggleEnabled(Activity act, WebView wv) {
        init(act);
        setEnabled(act, wv, !enabled);
    }

    public static void setEnabled(Context ctx, WebView wv, boolean value) {
        enabled = value;
        ctx.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_ENABLED, value).apply();
        toast(ctx, "Tombol Download per Video: " + (value ? "ON" : "OFF"));
        if (wv != null) {
            MAIN.post(() -> {
                try {
                    wv.evaluateJavascript("if(window.__cydhs_mbtn_set)window.__cydhs_mbtn_set(" + value + ");", null);
                } catch (Throwable ignored) {}
            });
        }
    }

    public static void attachBridge(Activity activity, WebView webView) {
        if (activity != null) {
            init(activity);
            actRef = new WeakReference<>(activity);
        }
        if (webView == null) return;
        wvRef = new WeakReference<>(webView);
        synchronized (ATTACHED) {
            if (Boolean.TRUE.equals(ATTACHED.get(webView))) return;
            try {
                Context appCtx = activity != null ? activity.getApplicationContext() : webView.getContext().getApplicationContext();
                webView.addJavascriptInterface(new MediaBtnBridge(appCtx, webView), "CYdhSMediaBtn");
                ATTACHED.put(webView, Boolean.TRUE);
            } catch (Throwable ignored) {}
        }
    }

    public static void injectOverlay(Activity activity, WebView webView, String url) {
        if (webView == null || TextUtils.isEmpty(url)) return;
        if (!url.startsWith("http://") && !url.startsWith("https://")) return;
        init(activity != null ? activity : webView.getContext());
        attachBridge(activity, webView);
        final String js = buildInjectJs();
        MAIN.post(() -> {
            try {
                webView.evaluateJavascript(js, null);
            } catch (Throwable ignored) {}
        });
    }

    public static void recordSniffedUrl(String raw) {
        if (TextUtils.isEmpty(raw)) return;
        String u = raw.trim();
        if (!u.startsWith("http://") && !u.startsWith("https://")) return;
        String l = u.toLowerCase(Locale.ROOT);
        if (l.contains("googlevideo.com") || l.contains(".jpg") || l.contains(".jpeg")
                || l.contains(".png") || l.contains(".webp") || l.contains(".css") || l.contains(".js")) {
            return;
        }
        if (!l.contains(".m3u8") && !l.contains(".mpd") && !l.contains(".mp4")
                && !l.contains(".webm") && !l.contains(".m4a") && !l.contains(".mp3")
                && !l.contains("video.twimg.com")) {
            return;
        }
        synchronized (URL_LOCK) {
            CAPTURED.remove(u);
            CAPTURED.add(u);
            while (CAPTURED.size() > MAX_CAPTURED) {
                String oldest = CAPTURED.iterator().next();
                CAPTURED.remove(oldest);
            }
        }
    }

    public static void clearCaptured() {
        synchronized (URL_LOCK) {
            CAPTURED.clear();
        }
    }

    public static List<String> getCapturedSnapshot() {
        synchronized (URL_LOCK) {
            List<String> list = new ArrayList<>(CAPTURED);
            Collections.reverse(list);
            return list;
        }
    }

    public static String extractMediaId(String url) {
        if (TextUtils.isEmpty(url)) return "";
        Matcher m1 = TWIMG_ID.matcher(url);
        if (m1.find()) return m1.group(1);
        Matcher m2 = TWIMG_THUMB_ID.matcher(url);
        if (m2.find()) return m2.group(1);
        return "";
    }

    public static MediaEntry parseMediaUrl(String url) {
        MediaEntry e = new MediaEntry();
        e.url = url;
        String l = url.toLowerCase(Locale.ROOT);
        String base = l;
        int q = base.indexOf('?');
        if (q > 0) base = base.substring(0, q);
        e.isTwimg = l.contains("video.twimg.com");
        e.mediaId = extractMediaId(url);

        String res = "";
        Matcher rm = RES_PAT.matcher(l);
        int pixels = 0;
        if (rm.find()) {
            int w = safeInt(rm.group(1));
            int h = safeInt(rm.group(2));
            res = w + "×" + h;
            pixels = w * h;
        }
        int kbps = 0;
        Matcher am = AUDIO_BR.matcher(l);
        if (am.find()) {
            int bps = safeInt(am.group(1));
            kbps = bps >= 1000 ? bps / 1000 : bps;
        }

        if (e.isTwimg) {
            boolean isHls = base.endsWith(".m3u8");
            boolean isMp4 = base.endsWith(".mp4");
            boolean hasVid = l.contains("/vid/") || l.contains("/avc1/");
            boolean hasAud = l.contains("/aud/") || l.contains("/mp4a/");

            if (isHls && !hasVid && !hasAud) {
                e.isMasterHls = true;
                e.score = 920;
                e.label = "⭐ Master HLS (Video + Audio)";
                e.shortHint = "Video + Audio";
            } else if (l.contains("/tweet_video/") && isMp4) {
                e.isDirectFile = true;
                e.score = 950;
                e.label = "⚡ GIF / Video MP4 (Direct)";
                e.shortHint = "MP4";
            } else if (hasVid) {
                e.isSplitOnly = true;
                e.score = 400 + Math.min(300, pixels / 10000);
                e.label = "🔇 Video saja " + (res.isEmpty() ? "" : res + " ") + (isHls ? "(HLS)" : "(.mp4)");
                e.shortHint = res.isEmpty() ? "Video" : res;
            } else if (hasAud) {
                e.isSplitOnly = true;
                e.isAudioOnly = true;
                e.score = 200 + Math.min(150, kbps);
                e.label = "🎵 Audio saja " + (kbps > 0 ? kbps + " kbps " : "") + (isHls ? "(HLS)" : "(.mp4)");
                e.shortHint = kbps > 0 ? (kbps + "k") : "Audio";
            } else {
                e.score = 350;
                e.label = "🎞 Media X " + (isHls ? "(HLS)" : "");
                e.shortHint = "Media";
            }
        } else if (base.endsWith(".m3u8") || l.contains(".m3u8")) {
            e.isMasterHls = true;
            e.score = 860;
            e.label = "📺 Stream HLS (.m3u8)" + (res.isEmpty() ? "" : " " + res);
            e.shortHint = res.isEmpty() ? "HLS" : res;
        } else if (base.endsWith(".mp4") || base.endsWith(".webm")) {
            e.isDirectFile = true;
            e.score = 1000 + Math.min(200, pixels / 10000);
            String ext = base.endsWith(".webm") ? "WEBM" : "MP4";
            e.label = "⚡ Direct " + ext + (res.isEmpty() ? "" : " " + res);
            e.shortHint = res.isEmpty() ? ext : res;
        } else if (base.endsWith(".mp3") || base.endsWith(".m4a")) {
            e.isDirectFile = true;
            e.isAudioOnly = true;
            e.score = 780;
            e.label = "🎵 Direct Audio " + (base.endsWith(".mp3") ? "(MP3)" : "(M4A)");
            e.shortHint = "Audio";
        } else {
            e.score = 120;
            String tail = url.length() > 42 ? url.substring(url.length() - 40) : url;
            e.label = "🔗 " + tail;
            e.shortHint = "Link";
        }
        return e;
    }

    public static String describeMediaUrl(String url) {
        MediaEntry e = parseMediaUrl(url);
        if (!TextUtils.isEmpty(e.mediaId)) {
            String shortId = e.mediaId.length() > 5 ? "#" + e.mediaId.substring(e.mediaId.length() - 5) : "#" + e.mediaId;
            return e.label + " • " + shortId;
        }
        return e.label;
    }

    public static List<String> filterAndSortSniffed(List<String> raw) {
        List<MediaEntry> entries = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        if (raw != null) {
            for (String u : raw) {
                if (TextUtils.isEmpty(u) || !seen.add(u)) continue;
                entries.add(parseMediaUrl(u));
            }
        }
        // Prioritaskan master/direct; sembunyikan fragment split jika grupnya sudah punya master
        Set<String> idsWithMaster = new LinkedHashSet<>();
        for (MediaEntry e : entries) {
            if (!TextUtils.isEmpty(e.mediaId) && (e.isMasterHls || e.isDirectFile)) {
                idsWithMaster.add(e.mediaId);
            }
        }
        List<MediaEntry> filtered = new ArrayList<>();
        for (MediaEntry e : entries) {
            if (e.isSplitOnly && !TextUtils.isEmpty(e.mediaId) && idsWithMaster.contains(e.mediaId)) {
                continue;
            }
            filtered.add(e);
        }
        Collections.sort(filtered, (a, b) -> Integer.compare(b.score, a.score));
        List<String> out = new ArrayList<>();
        for (MediaEntry e : filtered) out.add(e.url);
        return out;
    }

    public static void showAllDetectedSheet(Activity activity, WebView webView, List<String> extraLinks) {
        init(activity);
        LinkedHashSet<String> all = new LinkedHashSet<>(getCapturedSnapshot());
        if (extraLinks != null) {
            for (String s : extraLinks) if (!TextUtils.isEmpty(s)) all.add(s);
        }

        if (all.isEmpty()) {
            EmbeddedMediaEngine.showDownloadSheet(activity, webView, webView != null ? webView.getUrl() : "", new ArrayList<>(), null);
            return;
        }

        Map<String, List<MediaEntry>> groups = new LinkedHashMap<>();
        for (String u : all) {
            MediaEntry e = parseMediaUrl(u);
            String gKey = !TextUtils.isEmpty(e.mediaId) ? ("id:" + e.mediaId) : ("url:" + hostOf(u));
            List<MediaEntry> bucket = groups.get(gKey);
            if (bucket == null) {
                bucket = new ArrayList<>();
                groups.put(gKey, bucket);
            }
            bucket.add(e);
        }

        List<String> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        final String curUrl = webView != null ? webView.getUrl() : "";

        int videoNum = 1;
        for (Map.Entry<String, List<MediaEntry>> gr : groups.entrySet()) {
            List<MediaEntry> items = gr.getValue();
            Collections.sort(items, (a, b) -> Integer.compare(b.score, a.score));
            MediaEntry best = items.get(0);

            String bestRes = "";
            for (MediaEntry m : items) {
                if (!m.isAudioOnly && m.shortHint != null && m.shortHint.contains("×")) {
                    bestRes = m.shortHint;
                    break;
                }
            }

            if (gr.getKey().startsWith("id:")) {
                String shortId = best.mediaId.length() > 5 ? best.mediaId.substring(best.mediaId.length() - 5) : best.mediaId;
                String title = "🎬 Video #" + videoNum + (bestRes.isEmpty() ? "" : " (" + bestRes + ")")
                        + " • ID .." + shortId + " (" + items.size() + " stream)";
                final List<String> groupUrls = new ArrayList<>();
                for (MediaEntry m : items) groupUrls.add(m.url);
                final String finalBestRes = bestRes;
                final String finalId = best.mediaId;
                labels.add(title);
                actions.add(() -> showTargetSheet(activity, webView, curUrl, curUrl, "", "", finalId, finalBestRes, "video", groupUrls));
                videoNum++;
            } else {
                for (int i = 0; i < Math.min(8, items.size()); i++) {
                    MediaEntry m = items.get(i);
                    labels.add(m.label + " • " + hostOf(m.url));
                    final String mUrl = m.url;
                    final List<String> single = Collections.singletonList(mUrl);
                    actions.add(() -> showTargetSheet(activity, webView, curUrl, curUrl, "", m.isDirectFile ? mUrl : "", "", m.shortHint, m.isAudioOnly ? "audio" : "video", single));
                }
            }
        }

        labels.add("🎯 Tombol Melayang di Video: " + (enabled ? "ON (Matikan)" : "OFF (Aktifkan)"));
        actions.add(() -> toggleEnabled(activity, webView));
        labels.add("🧹 Bersihkan Daftar Media");
        actions.add(() -> {
            clearCaptured();
            toast(activity, "Daftar media dibersihkan");
        });
        labels.add("⚙ Buka Menu Download Lengkap (yt-dlp)");
        actions.add(() -> EmbeddedMediaEngine.showDownloadSheet(activity, webView, curUrl, getCapturedSnapshot(), null));

        new AlertDialog.Builder(activity)
                .setTitle("🎞 Media Terkelompok (" + (videoNum > 1 ? (videoNum - 1) + " video X + lainnya" : all.size() + " link") + ")")
                .setItems(labels.toArray(new String[0]), (d, i) -> actions.get(i).run())
                .setNegativeButton("Tutup", null)
                .show();
    }

    private static void showTargetSheet(Activity act, WebView wv, String targetPageUrl, String pageUrl,
                                        String posterUrl, String videoSrc, String mediaId, String resLabel,
                                        String kind, List<String> candidateUrls) {
        final String ua = wv != null ? wv.getSettings().getUserAgentString() : null;
        List<MediaEntry> entries = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();

        if (!TextUtils.isEmpty(videoSrc) && videoSrc.startsWith("http")) {
            seen.add(videoSrc);
            entries.add(parseMediaUrl(videoSrc));
        }
        if (candidateUrls != null) {
            for (String u : candidateUrls) {
                if (TextUtils.isEmpty(u) || !u.startsWith("http") || !seen.add(u)) continue;
                entries.add(parseMediaUrl(u));
            }
        }
        // Tambahkan URL hasil capture yang cocok mediaId bila belum masuk dari JS
        if (!TextUtils.isEmpty(mediaId)) {
            for (String u : getCapturedSnapshot()) {
                if (u.contains(mediaId) && seen.add(u)) {
                    entries.add(parseMediaUrl(u));
                }
            }
        }
        Collections.sort(entries, (a, b) -> Integer.compare(b.score, a.score));

        MediaEntry bestMaster = null;
        MediaEntry bestDirect = null;
        for (MediaEntry e : entries) {
            if (bestMaster == null && e.isMasterHls) bestMaster = e;
            if (bestDirect == null && e.isDirectFile) bestDirect = e;
        }

        // URL terbaik untuk yt-dlp (merge video + audio)
        final String ytdlpUrl;
        if (bestMaster != null && bestMaster.isTwimg) {
            ytdlpUrl = bestMaster.url;
        } else if (!TextUtils.isEmpty(targetPageUrl) && targetPageUrl.startsWith("http")) {
            ytdlpUrl = targetPageUrl;
        } else if (bestMaster != null) {
            ytdlpUrl = bestMaster.url;
        } else if (bestDirect != null) {
            ytdlpUrl = bestDirect.url;
        } else if (!TextUtils.isEmpty(pageUrl)) {
            ytdlpUrl = pageUrl;
        } else {
            ytdlpUrl = "";
        }

        final List<String> labels = new ArrayList<>();
        final List<Runnable> actions = new ArrayList<>();

        if (bestDirect != null && !bestDirect.isSplitOnly) {
            final String dUrl = bestDirect.url;
            final String dMime = bestDirect.isAudioOnly ? "audio/mpeg" : "video/mp4";
            labels.add("⚡ Download Cepat " + bestDirect.label + " (Resume OK)");
            actions.add(() -> DirectMediaDownloader.download(act, wv, dUrl, null, dMime, null));
        }
        if (bestMaster != null && !bestMaster.isTwimg) {
            final String mUrl = bestMaster.url;
            labels.add("⚡ Download Cepat HLS (.m3u8)");
            actions.add(() -> DirectMediaDownloader.download(act, wv, mUrl, null, "application/x-mpegURL", null));
        }

        if (!TextUtils.isEmpty(ytdlpUrl)) {
            labels.add("⭐ Video + Audio Terbaik (MP4 • yt-dlp)");
            actions.add(() -> EmbeddedMediaEngine.startDownload(act, ytdlpUrl, ua, "best_mp4", null));
            labels.add("📺 1080p MP4 (Full HD)");
            actions.add(() -> EmbeddedMediaEngine.startDownload(act, ytdlpUrl, ua, "1080p", null));
            labels.add("📱 720p MP4 (Cepat & Hemat)");
            actions.add(() -> EmbeddedMediaEngine.startDownload(act, ytdlpUrl, ua, "720p", null));
            labels.add("🎵 Audio MP3 (Best)");
            actions.add(() -> EmbeddedMediaEngine.startDownload(act, ytdlpUrl, ua, "mp3", null));
            labels.add("🎧 Audio M4A");
            actions.add(() -> EmbeddedMediaEngine.startDownload(act, ytdlpUrl, ua, "m4a", null));
        }

        // Opsi fallback stream terpisah (hanya jika benar-benar mau ambil potongan mentah)
        int splitAdded = 0;
        for (MediaEntry e : entries) {
            if (!e.isSplitOnly || splitAdded >= 4) continue;
            final String sUrl = e.url;
            final String sMime = e.isAudioOnly ? "audio/mp4" : "video/mp4";
            labels.add(e.label);
            actions.add(() -> DirectMediaDownloader.download(act, wv, sUrl, null, sMime, null));
            splitAdded++;
        }

        if (!TextUtils.isEmpty(ytdlpUrl)) {
            labels.add("📋 Salin Link Target");
            actions.add(() -> copy(act, "Link Media", ytdlpUrl));
        }
        labels.add("🎞 Lihat Semua Media di Halaman");
        actions.add(() -> showAllDetectedSheet(act, wv, null));
        labels.add("🙈 Sembunyikan Tombol Melayang");
        actions.add(() -> setEnabled(act, wv, false));

        String header = "🎯 Download " + ("audio".equals(kind) ? "Audio" : "Video")
                + (TextUtils.isEmpty(resLabel) ? "" : " (" + resLabel + ")");
        if (!TextUtils.isEmpty(mediaId)) {
            String shortId = mediaId.length() > 6 ? mediaId.substring(mediaId.length() - 6) : mediaId;
            header += " • #" + shortId;
        }

        new AlertDialog.Builder(act)
                .setTitle(header)
                .setItems(labels.toArray(new String[0]), (d, idx) -> actions.get(idx).run())
                .setNegativeButton("Tutup", null)
                .show();
    }

    public static String buildInjectJs() {
        return "(function(){try{"
                + "if(window.__cydhs_mbtn_v1){if(window.__cydhs_mbtn_set)window.__cydhs_mbtn_set(" + enabled + ");if(window.__cydhs_mbtn_scan)window.__cydhs_mbtn_scan();return;}"
                + "window.__cydhs_mbtn_v1=1;"
                + "window.__cydhs_mbtn_on=" + enabled + ";"
                + "window.__cydhs_mset=window.__cydhs_mset||new Set();"
                + "window.__cydhs_murls=window.__cydhs_murls||[];"
                + "function rec(u){try{if(!u||typeof u!=='string')return;if(u.indexOf('http')!==0)return;"
                + "var l=u.toLowerCase();if(l.indexOf('googlevideo.com')>=0)return;"
                + "if(/\\.(jpg|jpeg|png|webp|gif|css|js|svg|woff2?)(\\?|#|$)/i.test(l))return;"
                + "if(!/\\.(m3u8|mpd|mp4|webm|m4a|mp3)(\\?|#|$)/i.test(l)&&l.indexOf('video.twimg.com')<0)return;"
                + "if(!window.__cydhs_mset.has(u)){window.__cydhs_mset.add(u);window.__cydhs_murls.push(u);"
                + "if(window.__cydhs_murls.length>160){var rm=window.__cydhs_murls.shift();window.__cydhs_mset.delete(rm);}"
                + "if(window.CYdhSMediaBtn&&CYdhSMediaBtn.captureMedia)CYdhSMediaBtn.captureMedia(u);}}catch(e){}}"
                + "var _of=window.fetch;if(_of){window.fetch=function(i){try{rec(typeof i==='string'?i:(i&&i.url));}catch(e){}return _of.apply(this,arguments);};}"
                + "var _ox=XMLHttpRequest.prototype.open;XMLHttpRequest.prototype.open=function(m,u){try{rec(u);}catch(e){}return _ox.apply(this,arguments);};"
                + "function scanPerf(){try{var es=performance.getEntriesByType('resource');for(var i=0;i<es.length;i++)rec(es[i].name);}catch(e){}}"
                + "function extId(s){if(!s)return'';var m=String(s).match(/(?:amplify_video|ext_tw_video|tweet_video)(?:_thumb)?\\/(\\d+)/);return m?m[1]:'';}"
                + "function cleanHref(h){try{var u=new URL(h,location.origin).href;return u.replace(/\\/(photo|video)\\/\\d+.*$/,'').replace(/\\/analytics.*$/,'');}catch(e){return'';}}"
                + "function findTargetUrl(el){try{"
                + "var host=(location.hostname||'').toLowerCase();"
                + "var cur=el;"
                + "if(host.indexOf('x.com')>=0||host.indexOf('twitter.com')>=0){"
                + "  var art=el.closest('article');"
                + "  if(art){var ta=art.querySelector('a[href*=\"/status/\"]:has(time)')||art.querySelector('a[href*=\"/status/\"]');if(ta)return cleanHref(ta.getAttribute('href'));}"
                + "}"
                + "if(host.indexOf('youtube.com')>=0){"
                + "  var mp=document.getElementById('movie_player');if(mp&&mp.getVideoData){var vd=mp.getVideoData();if(vd&&vd.video_id&&vd.video_id.length===11)return 'https://www.youtube.com/watch?v='+vd.video_id;}"
                + "  for(var d=0;d<12&&cur;d++,cur=cur.parentElement){var ya=cur.querySelector&&cur.querySelector('a[href*=\"/watch?v=\"],a[href*=\"/shorts/\"]');if(ya){var ym=ya.href.match(/(?:[?&]v=|\\/shorts\\/)([a-zA-Z0-9_-]{11})/);if(ym)return 'https://www.youtube.com/watch?v='+ym[1];}}"
                + "}"
                + "if(host.indexOf('instagram.com')>=0){var ia=el.closest('article');if(ia){var il=ia.querySelector('a[href*=\"/reel/\"],a[href*=\"/p/\"]');if(il)return cleanHref(il.getAttribute('href'));}}"
                + "if(host.indexOf('tiktok.com')>=0){for(var td=0;td<10&&cur;td++,cur=cur.parentElement){var tl=cur.querySelector&&cur.querySelector('a[href*=\"/video/\"]');if(tl)return cleanHref(tl.getAttribute('href'));}}"
                + "if(host.indexOf('facebook.com')>=0||host.indexOf('fb.watch')>=0){for(var fd=0;fd<10&&cur;fd++,cur=cur.parentElement){var fl=cur.querySelector&&cur.querySelector('a[href*=\"/videos/\"],a[href*=\"/reel/\"],a[href*=\"watch/?v=\"]');if(fl)return cleanHref(fl.getAttribute('href'));}}"
                + "if(host.indexOf('reddit.com')>=0){var sp=el.closest('shreddit-post');if(sp&&sp.getAttribute('permalink'))return cleanHref(sp.getAttribute('permalink'));}"
                + "return location.href;"
                + "}catch(e){return location.href;}}"
                + "function getRes(el,id){var h=el.videoHeight||0,w=el.videoWidth||0;if(w>=200&&h>=120)return Math.min(w,h)+'p';"
                + "if(id){for(var i=window.__cydhs_murls.length-1;i>=0;i--){var u=window.__cydhs_murls[i];if(u.indexOf(id)>=0){var rm=u.match(/\\/(\\d{2,5})x(\\d{2,5})\\//);if(rm)return Math.min(+rm[1],+rm[2])+'p';}}}return'';}"
                + "function ensureLayer(){var ly=document.getElementById('__cydhs_dl_layer');if(!ly){ly=document.createElement('div');ly.id='__cydhs_dl_layer';"
                + "ly.style.cssText='position:fixed;inset:0;width:100vw;height:100vh;pointer-events:none;z-index:2147483635;overflow:hidden;';"
                + "(document.body||document.documentElement).appendChild(ly);}return ly;}"
                + "var bmap=new WeakMap();var pairs=[];var lastTap=0;"
                + "function mkBtn(el){var b=document.createElement('button');b.type='button';"
                + "b.style.cssText='position:fixed;pointer-events:auto;z-index:2147483636;height:30px;padding:0 11px;border-radius:16px;"
                + "background:rgba(15,23,42,0.90);color:#FFFFFF;border:1.5px solid #38BDF8;font:700 11.5px/27px system-ui,-apple-system,sans-serif;"
                + "box-shadow:0 2px 8px rgba(0,0,0,0.45);touch-action:manipulation;letter-spacing:0.2px;white-space:nowrap;';"
                + "['touchstart','touchend','pointerdown','mousedown','mouseup'].forEach(function(ev){b.addEventListener(ev,function(e){e.stopPropagation();},true);});"
                + "b.addEventListener('click',function(e){e.preventDefault();e.stopPropagation();if(e.stopImmediatePropagation)e.stopImmediatePropagation();"
                + "var now=Date.now();if(now-lastTap<380)return;lastTap=now;"
                + "scanPerf();"
                + "var poster=el.poster||el.getAttribute('poster')||'';"
                + "var src=el.currentSrc||el.src||'';"
                + "if(!src){var so=el.querySelector&&el.querySelector('source[src]');if(so)src=so.src||'';}"
                + "rec(src);var id=extId(poster)||extId(src);"
                + "var matched=[];if(id){for(var i=0;i<window.__cydhs_murls.length;i++){if(window.__cydhs_murls[i].indexOf(id)>=0)matched.push(window.__cydhs_murls[i]);}}"
                + "var payload={targetPageUrl:findTargetUrl(el),pageUrl:location.href,posterUrl:poster,"
                + "videoSrc:(src.indexOf('http')===0?src:''),mediaId:id,resLabel:getRes(el,id),"
                + "kind:(el.tagName||'video').toLowerCase(),matchedUrls:matched};"
                + "if(window.CYdhSMediaBtn&&CYdhSMediaBtn.openForVideo)CYdhSMediaBtn.openForVideo(JSON.stringify(payload));},true);"
                + "return b;}"
                + "function scan(){try{"
                + "var ly=ensureLayer();"
                + "var hide=(!window.__cydhs_mbtn_on)||!!document.fullscreenElement||(window.__cydhs_pip_st!==undefined);"
                + "ly.style.display=hide?'none':'block';if(hide)return;"
                + "var vh=window.innerHeight||800,vw=window.innerWidth||400;"
                + "var nodes=document.querySelectorAll('video,audio[controls]');var alive=new Set();"
                + "for(var i=0;i<nodes.length;i++){var el=nodes[i];var isAud=(el.tagName==='AUDIO');"
                + "var r=el.getBoundingClientRect();"
                + "var ok=isAud?(r.width>=120&&r.height>=28):(r.width>=130&&r.height>=80);"
                + "if(!ok||r.bottom<20||r.top>vh-20||r.right<20||r.left>vw-20)continue;"
                + "alive.add(el);var b=bmap.get(el);"
                + "if(!b){b=mkBtn(el);bmap.set(el,b);pairs.push({el:el,b:b});ly.appendChild(b);}"
                + "var id=extId(el.poster||el.currentSrc||el.src||'');var rl=getRes(el,id);"
                + "var txt=isAud?'⬇ Audio':(rl?'⬇ '+rl:'⬇ Unduh');if(b.textContent!==txt)b.textContent=txt;"
                + "b.style.display='block';"
                + "var bw=b.offsetWidth||72;"
                + "var top=Math.max(8,Math.min(vh-40,r.top+8));"
                + "var left=Math.max(8,Math.min(vw-bw-8,r.right-bw-8));"
                + "b.style.top=top+'px';b.style.left=left+'px';}"
                + "for(var j=pairs.length-1;j>=0;j--){var p=pairs[j];if(!document.contains(p.el)){if(p.b.parentNode)p.b.parentNode.removeChild(p.b);pairs.splice(j,1);}else if(!alive.has(p.el)){p.b.style.display='none';}}"
                + "}catch(e){}}"
                + "var raf=0;function sched(){if(raf)return;raf=requestAnimationFrame(function(){raf=0;scan();});}"
                + "window.__cydhs_mbtn_scan=scan;"
                + "window.__cydhs_mbtn_set=function(v){window.__cydhs_mbtn_on=!!v;scan();};"
                + "window.addEventListener('scroll',sched,{passive:true,capture:true});"
                + "window.addEventListener('resize',sched,{passive:true});"
                + "document.addEventListener('fullscreenchange',scan);"
                + "setInterval(function(){scanPerf();scan();},650);"
                + "scanPerf();scan();"
                + "}catch(e){}})();";
    }

    private static int safeInt(String s) {
        try { return Integer.parseInt(s); } catch (Throwable ignored) { return 0; }
    }

    private static String hostOf(String url) {
        try {
            String h = Uri.parse(url).getHost();
            return h != null ? h : "";
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static void copy(Context ctx, String label, String txt) {
        try {
            ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null && !TextUtils.isEmpty(txt)) {
                cm.setPrimaryClip(ClipData.newPlainText(label, txt));
                toast(ctx, label + " disalin!");
            }
        } catch (Throwable ignored) {}
    }

    private static void toast(Context ctx, String msg) {
        if (ctx == null) return;
        MAIN.post(() -> Toast.makeText(ctx.getApplicationContext(), msg, Toast.LENGTH_SHORT).show());
    }

    public static class MediaBtnBridge {
        private final Context appCtx;
        private final WeakReference<WebView> bridgeWvRef;

        MediaBtnBridge(Context appCtx, WebView wv) {
            this.appCtx = appCtx;
            this.bridgeWvRef = new WeakReference<>(wv);
        }

        @JavascriptInterface
        public void captureMedia(String url) {
            recordSniffedUrl(url);
        }

        @JavascriptInterface
        public void openForVideo(String payloadJson) {
            MAIN.post(() -> {
                Activity a = actRef.get();
                WebView wv = bridgeWvRef.get() != null ? bridgeWvRef.get() : wvRef.get();
                if (a == null || a.isFinishing() || a.isDestroyed()) return;
                try {
                    JSONObject o = new JSONObject(payloadJson);
                    String targetPage = o.optString("targetPageUrl", "");
                    String pageUrl = o.optString("pageUrl", wv != null ? wv.getUrl() : "");
                    String poster = o.optString("posterUrl", "");
                    String videoSrc = o.optString("videoSrc", "");
                    String mediaId = o.optString("mediaId", "");
                    String resLabel = o.optString("resLabel", "");
                    String kind = o.optString("kind", "video");
                    List<String> matched = new ArrayList<>();
                    JSONArray arr = o.optJSONArray("matchedUrls");
                    if (arr != null) {
                        for (int i = 0; i < arr.length(); i++) {
                            String s = arr.optString(i, "");
                            if (!TextUtils.isEmpty(s)) {
                                matched.add(s);
                                recordSniffedUrl(s);
                            }
                        }
                    }
                    showTargetSheet(a, wv, targetPage, pageUrl, poster, videoSrc, mediaId, resLabel, kind, matched);
                } catch (Throwable e) {
                    toast(appCtx, "Gagal membaca target video: " + e.getMessage());
                }
            });
        }
    }
}
