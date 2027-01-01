package com.cydhs.browser;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.NotificationChannel;
import android.app.NotificationManager;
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
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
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

public class EmbeddedMediaEngine {

    public interface LogCallback {
        void onLog(boolean ok, String label);
    }

    private interface UrlCallback {
        void onUrl(String resolvedUrl);
    }

    private static final String CHANNEL_ID = "cydhs_ytdlp_channel";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Object INIT_LOCK = new Object();
    private static final AtomicBoolean INITIALIZED = new AtomicBoolean(false);
    private static final AtomicBoolean ARIA_READY = new AtomicBoolean(false);
    private static final AtomicBoolean UPDATE_RUNNING = new AtomicBoolean(false);
    private static final AtomicInteger NOTIF_SEQ = new AtomicInteger(4000);
    private static volatile String activeProcessId = null;

    private static void toast(Context ctx, String msg) {
        MAIN.post(() -> Toast.makeText(ctx.getApplicationContext(), msg, Toast.LENGTH_SHORT).show());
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
                ARIA_READY.set(true);
            } catch (Throwable ignored) {
                ARIA_READY.set(false);
            }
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
        final Context appCtx = ctx.getApplicationContext();
        toast(appCtx, "Mengunduh update engine yt-dlp (" + (nightly ? "Nightly" : "Stable") + ")...");
        new Thread(() -> {
            try {
                ensureInitialized(appCtx);
                YoutubeDL dl = YoutubeDL.getInstance();
                Method twoArg = null;
                Method oneArg = null;
                for (Method m : dl.getClass().getMethods()) {
                    if (!"updateYoutubeDL".equals(m.getName())) continue;
                    Class<?>[] pts = m.getParameterTypes();
                    if (pts.length == 2 && Context.class.isAssignableFrom(pts[0]) && pts[1].isEnum()) {
                        twoArg = m;
                    } else if (pts.length == 1 && Context.class.isAssignableFrom(pts[0])) {
                        oneArg = m;
                    }
                }
                Object status;
                if (twoArg != null) {
                    Object channel = pickChannel(twoArg.getParameterTypes()[1], nightly);
                    status = (channel != null) ? twoArg.invoke(dl, appCtx, channel) : (oneArg != null ? oneArg.invoke(dl, appCtx) : null);
                } else if (oneArg != null) {
                    status = oneArg.invoke(dl, appCtx);
                } else {
                    throw new Exception("Method updateYoutubeDL tidak ditemukan");
                }
                String txt = "Update yt-dlp: " + (status != null ? status.toString() : "OK");
                toast(appCtx, txt);
                logCb(cb, true, txt);
            } catch (Throwable e) {
                Throwable root = unwrap(e);
                String txt = "Update gagal: " + safeMsg(root);
                toast(appCtx, txt);
                logCb(cb, false, txt);
            } finally {
                UPDATE_RUNNING.set(false);
            }
        }).start();
    }

    private static Object pickChannel(Class<?> enumCls, boolean nightly) {
        Object[] constants = enumCls.getEnumConstants();
        if (constants == null || constants.length == 0) return null;
        String[] prefs = nightly
                ? new String[]{"_NIGHTLY", "NIGHTLY", "_MASTER", "MASTER", "_STABLE", "STABLE"}
                : new String[]{"_STABLE", "STABLE", "_NIGHTLY", "NIGHTLY"};
        for (String want : prefs) {
            for (Object c : constants) {
                if (want.equalsIgnoreCase(String.valueOf(c))) return c;
            }
        }
        return constants[0];
    }

    private static void resolveActiveUrl(WebView webView, String fallbackUrl, UrlCallback cb) {
        if (webView == null) {
            cb.onUrl(fallbackUrl != null ? fallbackUrl : "");
            return;
        }
        String js = "(function(){try{"
                + "var u=window.__cydhs_last_href||location.href||'';"
                + "if(u.indexOf('#searching')>=0||u.indexOf('/feed/')>=0){"
                + "  var c=document.querySelector('link[rel=\"canonical\"]');"
                + "  if(c&&c.href&&c.href.indexOf('/watch')>=0)return c.href;"
                + "  var m=location.href.match(/[?&]v=([a-zA-Z0-9_-]{11})/);"
                + "  if(m)return 'https://www.youtube.com/watch?v='+m[1];"
                + "  var a=document.querySelector('a[href*=\"/watch?v=\"],a[href*=\"/shorts/\"]');"
                + "  if(a&&a.href&&document.querySelector('video'))return a.href;"
                + "}"
                + "return u;"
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
            cb.onUrl(resolved);
        }));
    }

    public static void showDownloadSheet(Activity activity, WebView webView, String fallbackUrl, List<String> sniffedLinks, LogCallback cb) {
        resolveActiveUrl(webView, fallbackUrl, resolvedUrl -> {
            final String activeUrl = TextUtils.isEmpty(resolvedUrl) ? (fallbackUrl != null ? fallbackUrl : "") : resolvedUrl;
            final String ua = webView != null ? webView.getSettings().getUserAgentString() : null;
            final List<String> labels = new ArrayList<>();
            final List<String> actions = new ArrayList<>();

            boolean isBadYtSearch = activeUrl.contains("youtube.com/#searching") || activeUrl.contains("youtube.com/?app=desktop#searching");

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
                for (String s : sniffedLinks) {
                    if (TextUtils.isEmpty(s) || count >= 12) continue;
                    String shortS = s.length() > 54 ? (s.substring(0, 51) + "...") : s;
                    labels.add("⚡ Direct: " + shortS);
                    actions.add("dir:" + s);
                    count++;
                }
            }

            labels.add("🔄 Update Engine yt-dlp (Nightly - Anti Error YT)");
            actions.add("cmd:update_nightly");
            labels.add("🛡 Update Engine yt-dlp (Stable)");
            actions.add("cmd:update_stable");
            if (!TextUtils.isEmpty(activeProcessId)) {
                labels.add("⛔ Batalkan Download Aktif");
                actions.add("cmd:cancel");
            }

            String titleUrl = activeUrl.length() > 60 ? activeUrl.substring(0, 57) + "..." : activeUrl;
            String dialogTitle = isBadYtSearch
                    ? "⚠ Buka video dulu (URL masih #searching)"
                    : "⬇ CYdhS Downloader Pro\n" + titleUrl;

            new AlertDialog.Builder(activity)
                    .setTitle(dialogTitle)
                    .setItems(labels.toArray(new String[0]), (d, idx) -> {
                        String act = actions.get(idx);
                        if (act.startsWith("yt:")) {
                            if (isBadYtSearch) {
                                toast(activity, "Buka halaman video dulu (/watch?v=... atau /shorts/...)");
                                return;
                            }
                            startDownload(activity, activeUrl, ua, act.substring(3), cb);
                        } else if (act.startsWith("dir:")) {
                            String rawUrl = act.substring(4);
                            DirectMediaDownloader.download(activity, webView, rawUrl, null, null, cb::onLog);
                        } else if ("cmd:update_nightly".equals(act)) {
                            updateEngineAsync(activity, true, cb);
                        } else if ("cmd:update_stable".equals(act)) {
                            updateEngineAsync(activity, false, cb);
                        } else if ("cmd:cancel".equals(act)) {
                            cancelActive(activity);
                        }
                    })
                    .setNeutralButton("Salin URL Asli", (d, w) -> {
                        try {
                            android.content.ClipboardManager cm = (android.content.ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
                            if (cm != null) {
                                cm.setPrimaryClip(android.content.ClipData.newPlainText("URL", activeUrl));
                                toast(activity, "URL asli disalin");
                            }
                        } catch (Exception ignored) {}
                    })
                    .setNegativeButton("Tutup", null)
                    .show();
        });
    }

    public static void startDownload(Context ctx, String url, String userAgent, String mode, LogCallback cb) {
        if (TextUtils.isEmpty(url) || (!url.startsWith("http://") && !url.startsWith("https://"))) {
            toast(ctx, "URL tidak valid untuk yt-dlp");
            return;
        }
        final Context appCtx = ctx.getApplicationContext();
        final String pid = "cydhs_" + UUID.randomUUID().toString().substring(0, 8);
        final int notifId = NOTIF_SEQ.incrementAndGet();
        final NotificationManager nm = ensureChannel(appCtx);
        activeProcessId = pid;

        updateNotif(appCtx, nm, notifId, "Menyiapkan yt-dlp...", "Inisialisasi runtime & cookie sesi", -1, true, false);
        toast(appCtx, "Memulai download di APK (" + mode + ")...");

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

                cookieFile = exportCookiesToFile(appCtx, url);

                YoutubeDLRequest req = new YoutubeDLRequest(url);
                req.addOption("--no-playlist");
                req.addOption("--no-mtime");
                req.addOption("--restrict-filenames");
                req.addOption("--newline");
                req.addOption("-N", "4");
                req.addOption("-o", new File(stageDir, "%(title).70s [%(id)s].%(ext)s").getAbsolutePath());

                if (!TextUtils.isEmpty(userAgent)) {
                    req.addOption("--user-agent", userAgent);
                }
                if (cookieFile != null && cookieFile.length() > 50) {
                    req.addOption("--cookies", cookieFile.getAbsolutePath());
                }

                if ("best_mp4".equals(mode)) {
                    req.addOption("-f", "bv*[ext=mp4]+ba[ext=m4a]/bv*+ba/b");
                    req.addOption("--merge-output-format", "mp4");
                } else if ("1080p".equals(mode)) {
                    req.addOption("-f", "bv*[height<=1080]+ba/b[height<=1080]/b");
                    req.addOption("--merge-output-format", "mp4");
                } else if ("720p".equals(mode)) {
                    req.addOption("-f", "bv*[height<=720]+ba/b[height<=720]/b");
                    req.addOption("--merge-output-format", "mp4");
                } else if ("mp3".equals(mode)) {
                    req.addOption("-x");
                    req.addOption("--audio-format", "mp3");
                    req.addOption("--audio-quality", "0");
                } else if ("m4a".equals(mode)) {
                    req.addOption("-x");
                    req.addOption("--audio-format", "m4a");
                } else if ("sub_mp4".equals(mode)) {
                    req.addOption("-f", "bv*[height<=1080]+ba/b");
                    req.addOption("--merge-output-format", "mp4");
                    req.addOption("--write-subs");
                    req.addOption("--write-auto-subs");
                    req.addOption("--sub-langs", "id,en");
                    req.addOption("--convert-subs", "srt");
                }

                final long[] lastNotif = {0L};
                YoutubeDLResponse resp = invokeExecute(req, pid, (pct, eta, line) -> {
                    long now = System.currentTimeMillis();
                    if (now - lastNotif[0] < 900L && pct < 99f) return;
                    lastNotif[0] = now;
                    int progressInt = pct >= 0 ? Math.min(100, Math.round(pct)) : -1;
                    String title = progressInt >= 0 ? ("Mengunduh " + progressInt + "%") : "Memproses media...";
                    String sub = eta > 0 ? ("ETA " + eta + "s") : (line != null ? line.trim() : "");
                    if (sub.length() > 70) sub = sub.substring(0, 67) + "...";
                    updateNotif(appCtx, nm, notifId, title, sub, progressInt, true, false);
                });

                List<String> savedNames = exportStageFiles(appCtx, stageDir);
                if (savedNames.isEmpty()) {
                    String errHint = resp != null && !TextUtils.isEmpty(resp.getErr()) ? resp.getErr() : "Tidak ada file output";
                    throw new Exception(trimErr(errHint));
                }

                String summary = TextUtils.join(", ", savedNames);
                updateNotif(appCtx, nm, notifId, "Selesai: " + savedNames.size() + " file", "Download/CYdhSBrowser/" + summary, 100, false, false);
                toast(appCtx, "Tersimpan di Download/CYdhSBrowser: " + savedNames.get(0));
                logCb(cb, true, "YTDLP[" + mode + "]: " + summary);
            } catch (Throwable e) {
                Throwable root = unwrap(e);
                String msg = trimErr(safeMsg(root));
                updateNotif(appCtx, nm, notifId, "Download yt-dlp gagal", msg, 0, false, true);
                toast(appCtx, "yt-dlp gagal: " + msg);
                logCb(cb, false, "YTDLP FAIL: " + msg);
            } finally {
                if (pid.equals(activeProcessId)) activeProcessId = null;
                if (cookieFile != null) { try { cookieFile.delete(); } catch (Exception ignored) {} }
                if (stageDir != null) deleteRecursive(stageDir);
                if (wl != null && wl.isHeld()) { try { wl.release(); } catch (Exception ignored) {} }
            }
        }).start();
    }

    private interface InternalProgress {
        void onUpdate(float pct, long eta, String line);
    }

    private static YoutubeDLResponse invokeExecute(YoutubeDLRequest req, String pid, InternalProgress cb) throws Throwable {
        YoutubeDL dl = YoutubeDL.getInstance();
        Method[] methods = dl.getClass().getMethods();

        // 1. Cari execute(req, pid, callback)
        for (Method m : methods) {
            if (!"execute".equals(m.getName())) continue;
            Class<?>[] pts = m.getParameterTypes();
            if (pts.length == 3 && pts[0] == YoutubeDLRequest.class && pts[1] == String.class && pts[2].isInterface()) {
                Object proxy = buildProgressProxy(pts[2], cb);
                return (YoutubeDLResponse) m.invoke(dl, req, pid, proxy);
            }
        }
        // 2. Cari execute(req, pid, redirectErr, callback)
        for (Method m : methods) {
            if (!"execute".equals(m.getName())) continue;
            Class<?>[] pts = m.getParameterTypes();
            if (pts.length == 4 && pts[0] == YoutubeDLRequest.class && pts[1] == String.class && pts[2] == boolean.class && pts[3].isInterface()) {
                Object proxy = buildProgressProxy(pts[3], cb);
                return (YoutubeDLResponse) m.invoke(dl, req, pid, false, proxy);
            }
        }
        // 3. Fallback execute(req, pid)
        for (Method m : methods) {
            if (!"execute".equals(m.getName())) continue;
            Class<?>[] pts = m.getParameterTypes();
            if (pts.length == 2 && pts[0] == YoutubeDLRequest.class && pts[1] == String.class) {
                return (YoutubeDLResponse) m.invoke(dl, req, pid);
            }
        }
        // 4. Fallback execute(req)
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

    private static String trimErr(String raw) {
        if (TextUtils.isEmpty(raw)) return "Error tidak diketahui";
        String s = raw.replace('\n', ' ').trim();
        return s.length() > 140 ? s.substring(s.length() - 140) : s;
    }
}
