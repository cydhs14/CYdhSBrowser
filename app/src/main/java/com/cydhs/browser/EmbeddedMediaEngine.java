package com.cydhs.browser;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.MediaStore;
import android.text.TextUtils;
import android.webkit.CookieManager;
import android.webkit.WebView;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.app.NotificationCompat;

import com.yausername.aria2c.Aria2c;
import com.yausername.ffmpeg.FFmpeg;
import com.yausername.youtubedl_android.YoutubeDL;
import com.yausername.youtubedl_android.YoutubeDLRequest;
import com.yausername.youtubedl_android.YoutubeDLResponse;

import org.json.JSONTokener;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileWriter;
import java.io.OutputStream;
import java.lang.ref.WeakReference;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class EmbeddedMediaEngine {

    public interface LogCallback {
        void onLog(boolean ok, String label);
    }

    private interface UrlCallback {
        void onUrl(String resolvedUrl);
    }

    private interface InternalProgress {
        void onUpdate(float pct, long eta, String line);
    }

    private static final String CHANNEL_ID = "cydhs_ytdlp_channel";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Object INIT_LOCK = new Object();
    private static final AtomicBoolean INITIALIZED = new AtomicBoolean(false);
    private static final AtomicBoolean UPDATE_RUNNING = new AtomicBoolean(false);
    private static final AtomicInteger NOTIF_SEQ = new AtomicInteger(4000);
    private static volatile String activeProcessId = null;

    private static void toast(Context ctx, String msg) {
        MAIN.post(() -> Toast.makeText(ctx.getApplicationContext(), msg, Toast.LENGTH_LONG).show());
    }

    private static void logCb(LogCallback cb, boolean ok, String msg) {
        if (cb != null) {
            MAIN.post(() -> cb.onLog(ok, msg));
        }
    }

    public static boolean isInitialized() {
        return INITIALIZED.get();
    }

    public static void warmUpAsync(Context ctx) {
        final Context appCtx = ctx.getApplicationContext();
        new Thread(() -> {
            try {
                Thread.sleep(2500L);
                ensureInitialized(appCtx);
            } catch (Throwable ignored) {}
        }).start();
    }

    public static void ensureInitialized(Context ctx) throws Exception {
        if (INITIALIZED.get()) return;
        synchronized (INIT_LOCK) {
            if (INITIALIZED.get()) return;
            Context appCtx = ctx.getApplicationContext();
            YoutubeDL.getInstance().init(appCtx);
            FFmpeg.getInstance().init(appCtx);
            try {
                Aria2c.getInstance().init(appCtx);
            } catch (Throwable ignored) {}
            INITIALIZED.set(true);
        }
    }

    public static void cancelActive(Context ctx) {
        String pid = activeProcessId;
        if (TextUtils.isEmpty(pid)) {
            toast(ctx, "Tidak ada download yt-dlp aktif");
            return;
        }
        try {
            YoutubeDL.getInstance().destroyProcessById(pid);
            activeProcessId = null;
            toast(ctx, "Download dibatalkan");
        } catch (Throwable e) {
            toast(ctx, "Gagal membatalkan: " + safeMsg(e));
        }
    }

    public static void updateEngineAsync(Context ctx, boolean nightly, LogCallback cb) {
        if (!UPDATE_RUNNING.compareAndSet(false, true)) {
            toast(ctx, "Update yt-dlp sedang berjalan...");
            return;
        }
        final WeakReference<Activity> actRef = new WeakReference<>(ctx instanceof Activity ? (Activity) ctx : null);
        final Context appCtx = ctx.getApplicationContext();
        toast(appCtx, "Mengunduh update engine yt-dlp (" + (nightly ? "Nightly" : "Stable") + ")...");
        new Thread(() -> {
            try {
                ensureInitialized(appCtx);
                YoutubeDL dl = YoutubeDL.getInstance();
                Method twoArg = null;
                Method oneArg = null;
                Method defMethod = null;
                StringBuilder foundSigs = new StringBuilder();

                for (Method m : dl.getClass().getMethods()) {
                    String name = m.getName();
                    if (!name.toLowerCase(Locale.ROOT).contains("update")) continue;
                    Class<?>[] pts = m.getParameterTypes();
                    foundSigs.append("\n- ").append(name).append("(");
                    for (int i = 0; i < pts.length; i++) {
                        if (i > 0) foundSigs.append(", ");
                        foundSigs.append(pts[i].getSimpleName());
                    }
                    foundSigs.append(")");

                    if ("updateYoutubeDL".equals(name)) {
                        if (pts.length == 2 && Context.class.isAssignableFrom(pts[0])) {
                            twoArg = m;
                        } else if (pts.length == 1 && Context.class.isAssignableFrom(pts[0])) {
                            oneArg = m;
                        }
                    } else if ("updateYoutubeDL$default".equals(name)) {
                        defMethod = m;
                    }
                }

                Object status = null;
                boolean invoked = false;
                if (twoArg != null) {
                    Class<?> chCls = twoArg.getParameterTypes()[1];
                    Object channel = resolveUpdateChannel(chCls, nightly);
                    if (channel != null) {
                        Object recv = Modifier.isStatic(twoArg.getModifiers()) ? null : dl;
                        status = twoArg.invoke(recv, appCtx, channel);
                        invoked = true;
                    }
                }
                if (!invoked && oneArg != null) {
                    Object recv = Modifier.isStatic(oneArg.getModifiers()) ? null : dl;
                    status = oneArg.invoke(recv, appCtx);
                    invoked = true;
                }
                if (!invoked && defMethod != null) {
                    Class<?>[] dp = defMethod.getParameterTypes();
                    if (dp.length == 5 && dl.getClass().isAssignableFrom(dp[0])
                            && Context.class.isAssignableFrom(dp[1]) && dp[3] == int.class) {
                        status = defMethod.invoke(null, dl, appCtx, null, 2, null);
                        invoked = true;
                    }
                }
                if (!invoked) {
                    String extra = "";
                    if (twoArg != null) {
                        Class<?> chCls = twoArg.getParameterTypes()[1];
                        StringBuilder subs = new StringBuilder();
                        for (Class<?> s : chCls.getDeclaredClasses()) {
                            subs.append(s.getSimpleName()).append(", ");
                        }
                        extra = "\nParam[1]: " + chCls.getName() + "\nNested: " + subs;
                    }
                    throw new Exception("Signature updateYoutubeDL tidak cocok."
                            + (foundSigs.length() > 0 ? "\nMethod ditemukan:" + foundSigs : "\nTidak ada method update.")
                            + extra);
                }

                String ver = readEngineVersion(dl, appCtx);
                String txt = "Update yt-dlp: " + (status != null ? status.toString() : "OK")
                        + (TextUtils.isEmpty(ver) ? "" : " (" + ver + ")");
                toast(appCtx, txt);
                logCb(cb, true, txt);
            } catch (Throwable e) {
                String full = safeMsg(unwrap(e));
                String shortMsg = extractErrorLine(full);
                toast(appCtx, "Update gagal: " + shortMsg);
                logCb(cb, false, "Update gagal: " + shortMsg);
                showErrorDialog(actRef, appCtx, "Detail Error Update yt-dlp", full, cb, false);
            } finally {
                UPDATE_RUNNING.set(false);
            }
        }).start();
    }

    private static String readEngineVersion(YoutubeDL dl, Context appCtx) {
        try {
            Method vm = dl.getClass().getMethod("version", Context.class);
            Object v = vm.invoke(dl, appCtx);
            return v != null ? String.valueOf(v) : "";
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static Object resolveUpdateChannel(Class<?> chCls, boolean nightly) {
        String[] prefs = nightly
                ? new String[]{"_NIGHTLY", "NIGHTLY", "Nightly", "_MASTER", "MASTER", "Master", "_STABLE", "STABLE", "Stable"}
                : new String[]{"_STABLE", "STABLE", "Stable", "_NIGHTLY", "NIGHTLY", "Nightly"};

        // 1. Enum (versi lama)
        if (chCls.isEnum()) {
            Object[] constants = chCls.getEnumConstants();
            if (constants != null && constants.length > 0) {
                for (String want : prefs) {
                    for (Object c : constants) {
                        if (want.equalsIgnoreCase(String.valueOf(c))) return c;
                    }
                }
                for (String want : prefs) {
                    String wk = want.replace("_", "").toLowerCase(Locale.ROOT);
                    for (Object c : constants) {
                        if (String.valueOf(c).toLowerCase(Locale.ROOT).contains(wk)) return c;
                    }
                }
                return constants[0];
            }
        }

        // 2. Static field langsung di UpdateChannel
        for (String want : prefs) {
            for (Field f : chCls.getFields()) {
                if (Modifier.isStatic(f.getModifiers()) && chCls.isAssignableFrom(f.getType())
                        && want.equalsIgnoreCase(f.getName())) {
                    try {
                        Object val = f.get(null);
                        if (val != null) return val;
                    } catch (Throwable ignored) {}
                }
            }
        }

        // 3. Kotlin sealed/nested class (YoutubeDL$UpdateChannel$_NIGHTLY.INSTANCE)
        Class<?>[] nested = chCls.getDeclaredClasses();
        for (String want : prefs) {
            for (Class<?> sub : nested) {
                if (!chCls.isAssignableFrom(sub)) continue;
                if (want.equalsIgnoreCase(sub.getSimpleName())) {
                    Object inst = instantiateKotlinObject(sub);
                    if (inst != null) return inst;
                }
            }
        }
        for (String want : prefs) {
            String wk = want.replace("_", "").toLowerCase(Locale.ROOT);
            for (Class<?> sub : nested) {
                if (!chCls.isAssignableFrom(sub)) continue;
                if (sub.getSimpleName().toLowerCase(Locale.ROOT).contains(wk)) {
                    Object inst = instantiateKotlinObject(sub);
                    if (inst != null) return inst;
                }
            }
        }

        // 4. Class.forName dengan sufiks umum
        for (String suffix : prefs) {
            try {
                Class<?> sub = Class.forName(chCls.getName() + "$" + suffix);
                if (chCls.isAssignableFrom(sub)) {
                    Object inst = instantiateKotlinObject(sub);
                    if (inst != null) return inst;
                }
            } catch (Throwable ignored) {}
        }

        // 5. Fallback konstruktor (String apiUrl) jika bukan abstract
        if (!Modifier.isAbstract(chCls.getModifiers())) {
            try {
                Constructor<?> ctor = chCls.getDeclaredConstructor(String.class);
                ctor.setAccessible(true);
                String api = nightly
                        ? "https://api.github.com/repos/yt-dlp/yt-dlp-nightly-builds/releases/latest"
                        : "https://api.github.com/repos/yt-dlp/yt-dlp/releases/latest";
                return ctor.newInstance(api);
            } catch (Throwable ignored) {}
        }

        return null;
    }

    private static Object instantiateKotlinObject(Class<?> cls) {
        try {
            Field inst = cls.getField("INSTANCE");
            Object v = inst.get(null);
            if (v != null) return v;
        } catch (Throwable ignored) {}
        try {
            Field inst = cls.getDeclaredField("INSTANCE");
            inst.setAccessible(true);
            Object v = inst.get(null);
            if (v != null) return v;
        } catch (Throwable ignored) {}
        try {
            Constructor<?> c = cls.getDeclaredConstructor();
            c.setAccessible(true);
            return c.newInstance();
        } catch (Throwable ignored) {}
        return null;
    }

    private static String normalizeYoutubeUrl(String raw) {
        if (TextUtils.isEmpty(raw)) return "";
        String lower = raw.toLowerCase(Locale.ROOT);
        if (!lower.contains("youtube.com") && !lower.contains("youtu.be")) return raw;
        Matcher mShort = Pattern.compile("youtu\\.be/([a-zA-Z0-9_-]{11})").matcher(raw);
        if (mShort.find()) return "https://www.youtube.com/watch?v=" + mShort.group(1);
        Matcher mPath = Pattern.compile("youtube\\.com/(?:shorts|live|embed)/([a-zA-Z0-9_-]{11})").matcher(raw);
        if (mPath.find()) return "https://www.youtube.com/watch?v=" + mPath.group(1);
        Matcher mV = Pattern.compile("[?&]v=([a-zA-Z0-9_-]{11})").matcher(raw);
        if (mV.find()) return "https://www.youtube.com/watch?v=" + mV.group(1);
        return raw;
    }

    private static boolean isBadYtPage(String url) {
        if (TextUtils.isEmpty(url)) return true;
        String l = url.toLowerCase(Locale.ROOT);
        if (!l.contains("youtube.com")) return false;
        if (l.contains("/watch?") || l.contains("/shorts/") || l.contains("/live/") || l.contains("youtu.be/")) return false;
        return l.contains("#search") || l.contains("/results") || l.contains("/feed/")
                || l.matches("^https?://(?:m\\.|www\\.)?youtube\\.com/?(?:\\?.*)?(?:#.*)?$");
    }

    private static void resolveActiveUrl(WebView webView, String fallbackUrl, UrlCallback cb) {
        if (webView == null) {
            cb.onUrl(normalizeYoutubeUrl(fallbackUrl != null ? fallbackUrl : ""));
            return;
        }
        String js = "(function(){try{"
                + "var u=String(location.href||'');"
                + "var last=String(window.__cydhs_last_href||'');"
                + "function pickId(s){"
                + "  var m=String(s||'').match(/[?&]v=([a-zA-Z0-9_-]{11})/);"
                + "  if(m)return m[1];"
                + "  m=String(s||'').match(/\\/(?:shorts|live|embed)\\/([a-zA-Z0-9_-]{11})/);"
                + "  if(m)return m[1];"
                + "  return '';"
                + "}"
                + "if(u.indexOf('youtube.com')>=0||last.indexOf('youtube.com')>=0){"
                + "  var id=pickId(u);"
                + "  if(!id){try{var mp=document.getElementById('movie_player');if(mp&&mp.getVideoData){var vd=mp.getVideoData();if(vd&&vd.video_id)id=vd.video_id;}}catch(e){}}"
                + "  if(!id)id=pickId(last);"
                + "  if(!id){try{var yr=window.ytInitialPlayerResponse;if(yr&&yr.videoDetails&&yr.videoDetails.videoId)id=yr.videoDetails.videoId;}catch(e){}}"
                + "  if(!id){var ml=document.querySelector('meta[itemprop=\"videoId\"]');if(ml&&ml.content)id=ml.content;}"
                + "  if(!id){var c=document.querySelector('link[rel=\"canonical\"]');if(c&&c.href)id=pickId(c.href);}"
                + "  if(!id&&document.querySelector('video')){var a=document.querySelector('a.ytp-title-link[href*=\"watch?v=\"]');if(a&&a.href)id=pickId(a.href);}"
                + "  if(id&&id.length===11)return 'https://www.youtube.com/watch?v='+id;"
                + "}"
                + "return last||u;"
                + "}catch(e){return '';}})();";
        MAIN.post(() -> webView.evaluateJavascript(js, raw -> {
            String resolved = "";
            if (!TextUtils.isEmpty(raw) && !"null".equals(raw)) {
                try {
                    Object parsed = new JSONTokener(raw).nextValue();
                    if (parsed instanceof String) resolved = ((String) parsed).trim();
                } catch (Exception ignored) {
                    resolved = raw.replaceAll("^\"|\"$", "");
                }
            }
            if (TextUtils.isEmpty(resolved)) resolved = fallbackUrl != null ? fallbackUrl : "";
            cb.onUrl(normalizeYoutubeUrl(resolved));
        }));
    }

    public static void showDownloadSheet(Activity activity, WebView webView, String fallbackUrl, List<String> sniffedLinks, LogCallback cb) {
        resolveActiveUrl(webView, fallbackUrl, resolvedUrl -> {
            final String activeUrl = normalizeYoutubeUrl(
                    TextUtils.isEmpty(resolvedUrl) ? (fallbackUrl != null ? fallbackUrl : "") : resolvedUrl);
            final String ua = webView != null ? webView.getSettings().getUserAgentString() : null;
            final List<String> labels = new ArrayList<>();
            final List<String> actions = new ArrayList<>();

            boolean isBadYt = isBadYtPage(activeUrl);

            labels.add("🎬 Best MP4 (Max Quality + Audio Merge)");
            actions.add("yt:best_mp4");
            labels.add("📺 1080p MP4 (Full HD)");
            actions.add("yt:1080p");
            labels.add("📱 720p MP4 (Cepat & Hemat)");
            actions.add("yt:720p");
            labels.add("🎵 Audio MP3 (Best Quality)");
            actions.add("yt:mp3");
            labels.add("🎧 Audio M4A (Asli / Ringan)");
            actions.add("yt:m4a");
            labels.add("💬 1080p MP4 + Subtitle SRT (ID/EN)");
            actions.add("yt:sub_mp4");

            if (sniffedLinks != null && !sniffedLinks.isEmpty()) {
                int count = 0;
                for (String s : MediaOverlayManager.filterAndSortSniffed(sniffedLinks)) {
                    if (TextUtils.isEmpty(s) || count >= 12) continue;
                    labels.add(MediaOverlayManager.describeMediaUrl(s));
                    actions.add("dir:" + s);
                    count++;
                }
            }

            labels.add("🎞 Media Terkelompok per Video (Anti Bingung)");
            actions.add("cmd:grouped");
            labels.add("📋 Antrean Download & Folder CYdhSBrowser");
            actions.add("cmd:queue");
            labels.add("🔄 Update Engine yt-dlp (Nightly - Anti Error YT)");
            actions.add("cmd:update_nightly");
            labels.add("🛡 Update Engine yt-dlp (Stable)");
            actions.add("cmd:update_stable");
            if (!TextUtils.isEmpty(activeProcessId)) {
                labels.add("⛔ Batalkan Download Aktif");
                actions.add("cmd:cancel");
            }

            String titleUrl = activeUrl.length() > 60 ? activeUrl.substring(0, 57) + "..." : activeUrl;
            String dialogTitle = isBadYt
                    ? "⚠ Buka video dulu (URL: " + titleUrl + ")"
                    : "⬇ CYdhS Downloader Pro\n" + titleUrl;

            new AlertDialog.Builder(activity)
                    .setTitle(dialogTitle)
                    .setItems(labels.toArray(new String[0]), (d, idx) -> {
                        String act = actions.get(idx);
                        if (act.startsWith("yt:")) {
                            if (isBadYt) {
                                toast(activity, "Video ID belum ketemu. Coba buka halaman video penuh (/watch?v=...)");
                                return;
                            }
                            startDownload(activity, activeUrl, ua, act.substring(3), cb);
                        } else if (act.startsWith("dir:")) {
                            String rawUrl = act.substring(4);
                            DirectMediaDownloader.download(activity, webView, rawUrl, null, null,
                                    (ok, label) -> logCb(cb, ok, label));
                        } else if ("cmd:update_nightly".equals(act)) {
                            updateEngineAsync(activity, true, cb);
                        } else if ("cmd:update_stable".equals(act)) {
                            updateEngineAsync(activity, false, cb);
                        } else if ("cmd:grouped".equals(act)) {
                            MediaOverlayManager.showAllDetectedSheet(activity, webView, sniffedLinks);
                        } else if ("cmd:queue".equals(act)) {
                            DownloadQueueManager.showQueueDialog(activity);
                        } else if ("cmd:cancel".equals(act)) {
                            cancelActive(activity);
                        }
                    })
                    .setNeutralButton("Salin URL Asli", (d, w) -> {
                        copyToClipboard(activity, "URL", activeUrl);
                        toast(activity, "URL asli disalin: " + activeUrl);
                    })
                    .setNegativeButton("Tutup", null)
                    .show();
        });
    }

    private static YoutubeDLRequest buildRequest(File stageDir, String url, String userAgent, File cookieFile,
                                                 String mode, boolean useCookiesAndUa, boolean relaxedFormat) {
        YoutubeDLRequest req = new YoutubeDLRequest(url);
        java.io.File _cyCk = (useCookiesAndUa && cookieFile == null) ? YtdlpCookieHelper.getUsableCookieFile(SleepTimerManager.getAppContext()) : null;
                if (_cyCk != null) req.addOption("--cookies", _cyCk.getAbsolutePath());
                req.addOption("--no-playlist");
        req.addOption("--no-mtime");
        req.addOption("--restrict-filenames");
        req.addOption("--newline");
        req.addOption("-N", "4");
        req.addOption("-o", new File(stageDir, "%(title).70s [%(id)s].%(ext)s").getAbsolutePath());

        if (useCookiesAndUa) {
            if (!TextUtils.isEmpty(userAgent)) {
                req.addOption("--user-agent", userAgent);
            }
            if (cookieFile != null && cookieFile.length() > 50) {
                req.addOption("--cookies", cookieFile.getAbsolutePath());
            }
        }

        if ("mp3".equals(mode)) {
            req.addOption("-x");
            req.addOption("--audio-format", "mp3");
            req.addOption("--audio-quality", "0");
        } else if ("m4a".equals(mode)) {
            req.addOption("-x");
            req.addOption("--audio-format", "m4a");
        } else if ("sub_mp4".equals(mode)) {
            req.addOption("-f", relaxedFormat ? "b/bv*+ba" : "bv*[height<=1080]+ba/b");
            req.addOption("--merge-output-format", "mp4");
            req.addOption("--write-subs");
            req.addOption("--write-auto-subs");
            req.addOption("--sub-langs", "id,en");
            req.addOption("--convert-subs", "srt");
        } else if ("1080p".equals(mode)) {
            req.addOption("-f", relaxedFormat ? "b/bv*+ba" : "bv*[height<=1080]+ba/b[height<=1080]/b");
            req.addOption("--merge-output-format", "mp4");
        } else if ("720p".equals(mode)) {
            req.addOption("-f", relaxedFormat ? "b/bv*+ba" : "bv*[height<=720]+ba/b[height<=720]/b");
            req.addOption("--merge-output-format", "mp4");
        } else {
            req.addOption("-f", relaxedFormat ? "b/bv*+ba" : "bv*[ext=mp4]+ba[ext=m4a]/bv*+ba/b");
            req.addOption("--merge-output-format", "mp4");
        }
        return req;
    }

    public static void startDownload(Context ctx, String url, String userAgent, String mode, LogCallback cb) {
        final String targetUrl = normalizeYoutubeUrl(url);
        if (TextUtils.isEmpty(targetUrl) || (!targetUrl.startsWith("http://") && !targetUrl.startsWith("https://"))) {
            toast(ctx, "URL tidak valid untuk yt-dlp");
            return;
        }
        final String cleanMode = (!TextUtils.isEmpty(mode) && mode.startsWith("yt:")) ? mode.substring(3) : mode;
        final WeakReference<Activity> actRef = new WeakReference<>(ctx instanceof Activity ? (Activity) ctx : null);
        final Context appCtx = ctx.getApplicationContext();
        final String pid = "cydhs_" + UUID.randomUUID().toString().substring(0, 8);
        final int notifId = NOTIF_SEQ.incrementAndGet();
        final NotificationManager nm = ensureChannel(appCtx);
        activeProcessId = pid;
        final String queueId = DownloadQueueManager.registerExternalTask(appCtx, targetUrl, targetUrl, "ytdlp:" + cleanMode, userAgent);

        updateNotif(appCtx, nm, notifId, "Menyiapkan yt-dlp...", targetUrl, -1, true, false);
        toast(appCtx, "Mulai download (" + cleanMode + ")...");

        new Thread(() -> {
            PowerManager.WakeLock wl = null;
            File stageDir = null;
            File cookieFile = null;
            try {
                PowerManager pm = (PowerManager) appCtx.getSystemService(Context.POWER_SERVICE);
                if (pm != null) {
                    wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "CYdhSBrowser:YtDlpDL");
                    wl.acquire(30L * 60L * 1000L);
                }

                ensureInitialized(appCtx);
                File baseCache = appCtx.getExternalCacheDir() != null ? appCtx.getExternalCacheDir() : appCtx.getCacheDir();
                stageDir = new File(baseCache, "ytdlp_" + System.currentTimeMillis());
                if (!stageDir.exists()) stageDir.mkdirs();

                final long[] lastNotif = {0L};
                InternalProgress progressListener = (pct, eta, line) -> {
                    long now = System.currentTimeMillis();
                    if (now - lastNotif[0] < 900L && pct < 99f) return;
                    lastNotif[0] = now;
                    int progressInt = pct >= 0 ? Math.min(100, Math.round(pct)) : -1;
                    String title = progressInt >= 0 ? ("Mengunduh " + progressInt + "%") : "Memproses media...";
                    String sub = eta > 0 ? ("ETA " + eta + "s") : (line != null ? line.trim() : "");
                    if (sub.length() > 70) sub = sub.substring(0, 67) + "...";
                    updateNotif(appCtx, nm, notifId, title, sub, progressInt, true, false);
                    DownloadQueueManager.updateProgress(appCtx, queueId, progressInt, -1, -1);
                };

                List<String> savedNames;
                try {
                    YoutubeDLRequest req1 = buildRequest(stageDir, targetUrl, userAgent, null, cleanMode, false, false);
                    YoutubeDLResponse resp1 = invokeExecute(req1, pid, progressListener);
                    savedNames = exportStageFiles(appCtx, stageDir);
                    if (savedNames.isEmpty()) {
                        String err1 = (resp1 != null && !TextUtils.isEmpty(resp1.getErr())) ? resp1.getErr()
                                : (resp1 != null && !TextUtils.isEmpty(resp1.getOut()) ? resp1.getOut() : "Tidak ada file output");
                        throw new Exception(err1);
                    }
                } catch (Throwable e1) {
                    if (!pid.equals(activeProcessId)) throw e1;
                    String err1 = safeMsg(unwrap(e1));
                    clearStageDir(stageDir);
                    cookieFile = exportCookiesToFile(appCtx, targetUrl);
                    updateNotif(appCtx, nm, notifId, "Retry dengan cookies & fallback...", extractErrorLine(err1), -1, true, false);
                    try {
                        YoutubeDLRequest req2 = buildRequest(stageDir, targetUrl, userAgent, cookieFile, cleanMode, true, true);
                        YoutubeDLResponse resp2 = invokeExecute(req2, pid, progressListener);
                        savedNames = exportStageFiles(appCtx, stageDir);
                        if (savedNames.isEmpty()) {
                            String err2 = (resp2 != null && !TextUtils.isEmpty(resp2.getErr())) ? resp2.getErr()
                                    : (resp2 != null && !TextUtils.isEmpty(resp2.getOut()) ? resp2.getOut() : "Tidak ada file output");
                            throw new Exception(err2);
                        }
                    } catch (Throwable e2) {
                        String err2 = safeMsg(unwrap(e2));
                        throw new Exception("URL: " + targetUrl
                                + "\n\n[Percobaan 1 - default]\n" + cleanFullError(err1)
                                + "\n\n[Percobaan 2 - cookies + fallback]\n" + cleanFullError(err2));
                    }
                }

                String summary = TextUtils.join(", ", savedNames);
                updateNotif(appCtx, nm, notifId, "Selesai: " + savedNames.size() + " file", "Download/CYdhSBrowser/" + summary, 100, false, false);
                toast(appCtx, "Tersimpan di Download/CYdhSBrowser: " + savedNames.get(0));
                DownloadQueueManager.markDone(appCtx, queueId, savedNames.get(0), LAST_EXPORT_URI.get(), mimeFromName(savedNames.get(0)));
                logCb(cb, true, "YTDLP[" + cleanMode + "]: " + summary);
            } catch (Throwable e) {
                String fullMsg = safeMsg(unwrap(e));
                String shortMsg = extractErrorLine(fullMsg);
                updateNotif(appCtx, nm, notifId, "Download yt-dlp gagal", shortMsg, 0, false, true);
                toast(appCtx, "yt-dlp gagal: " + shortMsg);
                DownloadQueueManager.markFailed(appCtx, queueId, shortMsg);
                logCb(cb, false, "YTDLP FAIL: " + shortMsg);
                showErrorDialog(actRef, appCtx, "Detail Error yt-dlp", fullMsg, cb, true);
            } finally {
                if (pid.equals(activeProcessId)) activeProcessId = null;
                if (cookieFile != null) { try { cookieFile.delete(); } catch (Exception ignored) {} }
                if (stageDir != null) deleteRecursive(stageDir);
                if (wl != null && wl.isHeld()) { try { wl.release(); } catch (Exception ignored) {} }
            }
        }).start();
    }

    private static void showErrorDialog(WeakReference<Activity> actRef, Context appCtx, String title,
                                        String fullErr, LogCallback cb, boolean showUpdateBtn) {
        MAIN.post(() -> {
            Activity a = actRef.get();
            if (a == null || a.isFinishing() || a.isDestroyed()) return;
            try {
                String body = cleanFullError(fullErr);
                ScrollView sv = new ScrollView(a);
                TextView tv = new TextView(a);
                tv.setText(body);
                tv.setTextSize(12.5f);
                tv.setTextColor(0xFF0F172A);
                tv.setTextIsSelectable(true);
                int pad = Math.round(16 * a.getResources().getDisplayMetrics().density);
                tv.setPadding(pad, pad, pad, pad);
                sv.addView(tv);
                AlertDialog.Builder builder = new AlertDialog.Builder(a)
                        .setTitle(title)
                        .setView(sv)
                        .setPositiveButton("Salin Error", (d, w) -> {
                            copyToClipboard(appCtx, "yt-dlp error", body);
                            toast(appCtx, "Error disalin ke clipboard");
                        })
                        .setNegativeButton("Tutup", null);
                if (showUpdateBtn) {
                    builder.setNeutralButton("Update yt-dlp", (d, w) -> updateEngineAsync(a, true, cb));
                }
                builder.show();
            } catch (Throwable ignored) {}
        });
    }

    private static void copyToClipboard(Context ctx, String label, String text) {
        try {
            ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null && !TextUtils.isEmpty(text)) {
                cm.setPrimaryClip(ClipData.newPlainText(label, text));
            }
        } catch (Exception ignored) {}
    }

    private static YoutubeDLResponse invokeExecute(YoutubeDLRequest req, String pid, InternalProgress cb) throws Throwable {
        YoutubeDL dl = YoutubeDL.getInstance();
        Method[] methods = dl.getClass().getMethods();
        for (Method m : methods) {
            if (!"execute".equals(m.getName())) continue;
            Class<?>[] pts = m.getParameterTypes();
            if (pts.length == 3 && pts[0] == YoutubeDLRequest.class && pts[1] == String.class && pts[2].isInterface()) {
                Object proxy = buildProgressProxy(pts[2], cb);
                return (YoutubeDLResponse) m.invoke(dl, req, pid, proxy);
            }
        }
        for (Method m : methods) {
            if (!"execute".equals(m.getName())) continue;
            Class<?>[] pts = m.getParameterTypes();
            if (pts.length == 4 && pts[0] == YoutubeDLRequest.class && pts[1] == String.class && pts[2] == boolean.class && pts[3].isInterface()) {
                Object proxy = buildProgressProxy(pts[3], cb);
                return (YoutubeDLResponse) m.invoke(dl, req, pid, false, proxy);
            }
        }
        for (Method m : methods) {
            if (!"execute".equals(m.getName())) continue;
            Class<?>[] pts = m.getParameterTypes();
            if (pts.length == 2 && pts[0] == YoutubeDLRequest.class && pts[1] == String.class) {
                return (YoutubeDLResponse) m.invoke(dl, req, pid);
            }
        }
        return dl.execute(req);
    }

    private static Object buildProgressProxy(Class<?> iface, InternalProgress cb) {
        final boolean isKotlinFn = "kotlin.jvm.functions.Function3".equals(iface.getName());
        return Proxy.newProxyInstance(iface.getClassLoader(), new Class<?>[]{iface}, (proxy, method, args) -> {
            if (args != null && args.length >= 3 && args[0] instanceof Number) {
                float pct = ((Number) args[0]).floatValue();
                long eta = args[1] instanceof Number ? ((Number) args[1]).longValue() : -1L;
                String line = args[2] != null ? String.valueOf(args[2]) : "";
                cb.onUpdate(pct, eta, line);
            }
            if (isKotlinFn) {
                try {
                    return Class.forName("kotlin.Unit").getField("INSTANCE").get(null);
                } catch (Throwable ignored) {}
            }
            return null;
        });
    }

    private static File exportCookiesToFile(Context ctx, String targetUrl) {
        if (TextUtils.isEmpty(targetUrl)) return null;
        try {
            CookieManager cm = CookieManager.getInstance();
            cm.flush();
            Set<String> hosts = new LinkedHashSet<>();
            try {
                String h = new URI(targetUrl).getHost();
                if (!TextUtils.isEmpty(h)) {
                    hosts.add(h);
                    if (h.startsWith("m.")) hosts.add(h.substring(2));
                    if (h.startsWith("www.")) hosts.add(h.substring(4));
                }
            } catch (Exception ignored) {}
            hosts.add("youtube.com");
            hosts.add("www.youtube.com");
            hosts.add("tiktok.com");
            hosts.add("instagram.com");
            hosts.add("x.com");
            hosts.add("facebook.com");

            File out = new File(ctx.getCacheDir(), "ytdlp_cookies_" + System.currentTimeMillis() + ".txt");
            int written = 0;
            try (BufferedWriter bw = new BufferedWriter(new FileWriter(out))) {
                bw.write("# Netscape HTTP Cookie File\n");
                for (String host : hosts) {
                    String raw = cm.getCookie("https://" + host);
                    if (TextUtils.isEmpty(raw)) continue;
                    String domain = host.startsWith(".") ? host : ("." + host);
                    for (String pair : raw.split(";")) {
                        String trimmed = pair.trim();
                        int eq = trimmed.indexOf('=');
                        if (eq <= 0) continue;
                        String k = trimmed.substring(0, eq).trim();
                        String v = trimmed.substring(eq + 1).trim();
                        if (TextUtils.isEmpty(k)) continue;
                        bw.write(domain + "\tTRUE\t/\tTRUE\t2147483647\t" + k + "\t" + v + "\n");
                        written++;
                    }
                }
            }
            if (written == 0) {
                out.delete();
                return null;
            }
            return out;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static final java.util.concurrent.atomic.AtomicReference<String> LAST_EXPORT_URI = new java.util.concurrent.atomic.AtomicReference<>("");
    private static List<String> exportStageFiles(Context ctx, File stageDir) throws Exception {
        List<String> outNames = new ArrayList<>();
        File[] files = stageDir.listFiles();
        if (files == null) return outNames;
        byte[] buf = new byte[16384];
        for (File f : files) {
            if (!f.isFile() || f.length() <= 0) continue;
            String name = f.getName();
            if (name.endsWith(".part") || name.endsWith(".ytdl")) continue;
            String mime = mimeFromName(name);
            Uri uri = null;
            OutputStream os = null;
            boolean ok = false;
            try {
                if (Build.VERSION.SDK_INT >= 29) {
                    ContentValues cv = new ContentValues();
                    cv.put(MediaStore.Downloads.DISPLAY_NAME, name);
                    cv.put(MediaStore.Downloads.MIME_TYPE, mime);
                    cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/CYdhSBrowser");
                    cv.put(MediaStore.Downloads.IS_PENDING, 1);
                    ContentResolver cr = ctx.getContentResolver();
                    uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                    if (uri == null) throw new Exception("MediaStore insert null");
                    os = cr.openOutputStream(uri);
                } else {
                    File dstDir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "CYdhSBrowser");
                    if (!dstDir.exists()) dstDir.mkdirs();
                    File dst = new File(dstDir, name);
                    os = new FileOutputStream(dst);
                }
                if (os == null) throw new Exception("OutputStream null");
                try (FileInputStream fis = new FileInputStream(f)) {
                    int n;
                    while ((n = fis.read(buf)) != -1) os.write(buf, 0, n);
                }
                os.flush();
                os.close();
                os = null;
                ok = true;
                if (Build.VERSION.SDK_INT >= 29 && uri != null) {
                    ContentValues done = new ContentValues();
                    done.put(MediaStore.Downloads.IS_PENDING, 0);
                    ctx.getContentResolver().update(uri, done, null, null);
                }
                LAST_EXPORT_URI.set(uri != null ? uri.toString() : "");
                outNames.add(name);
            } finally {
                if (os != null) { try { os.close(); } catch (Exception ignored) {} }
                if (!ok && Build.VERSION.SDK_INT >= 29 && uri != null) {
                    try { ctx.getContentResolver().delete(uri, null, null); } catch (Exception ignored) {}
                }
            }
        }
        return outNames;
    }

    private static String mimeFromName(String name) {
        String l = name.toLowerCase(Locale.ROOT);
        if (l.endsWith(".mp4")) return "video/mp4";
        if (l.endsWith(".mkv")) return "video/x-matroska";
        if (l.endsWith(".webm")) return "video/webm";
        if (l.endsWith(".mp3")) return "audio/mpeg";
        if (l.endsWith(".m4a")) return "audio/mp4";
        if (l.endsWith(".ogg") || l.endsWith(".opus")) return "audio/ogg";
        if (l.endsWith(".srt")) return "application/x-subrip";
        if (l.endsWith(".vtt")) return "text/vtt";
        if (l.endsWith(".jpg") || l.endsWith(".jpeg")) return "image/jpeg";
        if (l.endsWith(".png")) return "image/png";
        if (l.endsWith(".webp")) return "image/webp";
        return "application/octet-stream";
    }

    private static void clearStageDir(File dir) {
        if (dir == null || !dir.exists()) return;
        File[] kids = dir.listFiles();
        if (kids == null) return;
        for (File k : kids) deleteRecursive(k);
    }

    private static void deleteRecursive(File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) {
                for (File k : kids) deleteRecursive(k);
            }
        }
        try { f.delete(); } catch (Exception ignored) {}
    }

    private static NotificationManager ensureChannel(Context ctx) {
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null && Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "CYdhS Media Downloads", NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("Progres unduhan yt-dlp di dalam CYdhSBrowser");
            nm.createNotificationChannel(ch);
        }
        return nm;
    }

    private static void updateNotif(Context ctx, NotificationManager nm, int id, String title, String text, int pct, boolean ongoing, boolean err) {
        if (nm == null) return;
        if (Build.VERSION.SDK_INT >= 33 && ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            return;
        }
        int icon = err ? android.R.drawable.stat_notify_error : (ongoing ? android.R.drawable.stat_sys_download : android.R.drawable.stat_sys_download_done);
        NotificationCompat.Builder b = new NotificationCompat.Builder(ctx, CHANNEL_ID)
                .setSmallIcon(icon)
                .setContentTitle(title)
                .setContentText(text)
                .setOngoing(ongoing)
                .setAutoCancel(!ongoing)
                .setOnlyAlertOnce(true)
                .setPriority(NotificationCompat.PRIORITY_LOW);
        if (ongoing) {
            b.setProgress(100, Math.max(0, pct), pct < 0);
        }
        try {
            nm.notify(id, b.build());
        } catch (Exception ignored) {}
    }

    private static Throwable unwrap(Throwable t) {
        if (t instanceof InvocationTargetException && t.getCause() != null) return t.getCause();
        return t;
    }

    private static String safeMsg(Throwable t) {
        if (t == null) return "unknown error";
        String m = t.getMessage();
        return TextUtils.isEmpty(m) ? t.getClass().getSimpleName() : m;
    }

    private static String extractErrorLine(String raw) {
        if (TextUtils.isEmpty(raw)) return "Error tidak diketahui";
        String[] lines = raw.split("\\r?\\n");
        StringBuilder errs = new StringBuilder();
        for (String ln : lines) {
            String t = ln.trim();
            if (t.contains("ERROR:")) {
                if (errs.length() > 0) errs.append(" | ");
                errs.append(t);
            }
        }
        String picked = errs.length() > 0 ? errs.toString() : raw.replace('\n', ' ').trim();
        return picked.length() > 130 ? picked.substring(0, 127) + "..." : picked;
    }

    private static String cleanFullError(String raw) {
        if (TextUtils.isEmpty(raw)) return "Error tidak diketahui";
        String s = raw.trim();
        return s.length() > 2000 ? s.substring(0, 2000) + "\n...(terpotong)" : s;
    }
}
