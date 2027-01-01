package com.cydhs.browser;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.text.TextUtils;
import android.util.Base64;
import android.webkit.CookieManager;
import android.webkit.WebView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class DirectMediaDownloader {

    public interface Callback {
        void onResult(boolean ok, String label);
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static void toast(Context ctx, String msg) {
        MAIN.post(() -> Toast.makeText(ctx.getApplicationContext(), msg, Toast.LENGTH_SHORT).show());
    }

    private static void notifyCb(Callback cb, boolean ok, String label) {
        if (cb != null) cb.onResult(ok, label);
    }

    private static String cleanMime(String mime) {
        if (TextUtils.isEmpty(mime)) return null;
        int semi = mime.indexOf(';');
        if (semi > 0) mime = mime.substring(0, semi);
        mime = mime.trim().toLowerCase(Locale.ROOT);
        return TextUtils.isEmpty(mime) ? null : mime;
    }

    private static String extFromMime(String mime, String fallback) {
        if (TextUtils.isEmpty(mime)) return fallback;
        if (mime.contains("mp4")) return ".mp4";
        if (mime.contains("webm")) return ".webm";
        if (mime.contains("audio/mpeg") || mime.contains("mp3")) return ".mp3";
        if (mime.contains("audio/mp4") || mime.contains("m4a")) return ".m4a";
        if (mime.contains("audio/ogg")) return ".ogg";
        if (mime.contains("jpeg")) return ".jpg";
        if (mime.contains("png")) return ".png";
        if (mime.contains("webp")) return ".webp";
        if (mime.contains("gif")) return ".gif";
        if (mime.contains("pdf")) return ".pdf";
        return fallback;
    }

    private static String sanitizeName(String raw, String fallbackExt) {
        String name = TextUtils.isEmpty(raw) ? ("media_" + System.currentTimeMillis() + fallbackExt) : raw;
        return name.replaceAll("[\\\\/:*?\"<>|\\r\\n]", "_").trim();
    }

    private static HttpURLConnection openConn(String urlStr, String referer, String ua) throws Exception {
        String current = urlStr;
        for (int hops = 0; hops < 6; hops++) {
            HttpURLConnection conn = (HttpURLConnection) new URL(current).openConnection();
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(25000);
            conn.setInstanceFollowRedirects(false);
            String cookie = CookieManager.getInstance().getCookie(current);
            if (!TextUtils.isEmpty(cookie)) conn.setRequestProperty("Cookie", cookie);
            if (!TextUtils.isEmpty(ua)) conn.setRequestProperty("User-Agent", ua);
            if (!TextUtils.isEmpty(referer)) conn.setRequestProperty("Referer", referer);
            int code = conn.getResponseCode();
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String loc = conn.getHeaderField("Location");
                conn.disconnect();
                if (TextUtils.isEmpty(loc)) throw new Exception("Redirect kosong");
                current = new URL(new URL(current), loc).toString();
                continue;
            }
            if (code < 200 || code >= 300) {
                conn.disconnect();
                throw new Exception("HTTP " + code);
            }
            return conn;
        }
        throw new Exception("Terlalu banyak redirect");
    }

    private static OutputStream openDownloadStream(Context ctx, String fileName, String mime, Uri[] outUri) throws Exception {
        String safeMime = TextUtils.isEmpty(mime) ? "application/octet-stream" : mime;
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.Downloads.DISPLAY_NAME, fileName);
            cv.put(MediaStore.Downloads.MIME_TYPE, safeMime);
            cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/CYdhSBrowser");
            cv.put(MediaStore.Downloads.IS_PENDING, 1);
            ContentResolver cr = ctx.getContentResolver();
            Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
            if (uri == null) throw new Exception("MediaStore insert gagal");
            outUri[0] = uri;
            OutputStream os = cr.openOutputStream(uri);
            if (os == null) { cr.delete(uri, null, null); throw new Exception("OutputStream null"); }
            return os;
        } else {
            File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "CYdhSBrowser");
            if (!dir.exists()) dir.mkdirs();
            File f = new File(dir, fileName);
            outUri[0] = Uri.fromFile(f);
            return new FileOutputStream(f);
        }
    }

    private static void finishStream(Context ctx, Uri uri, boolean ok) {
        if (uri == null) return;
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                ContentResolver cr = ctx.getContentResolver();
                if (ok) {
                    ContentValues cv = new ContentValues();
                    cv.put(MediaStore.Downloads.IS_PENDING, 0);
                    cr.update(uri, cv, null, null);
                } else {
                    cr.delete(uri, null, null);
                }
            } else if (!ok && uri.getPath() != null) {
                new File(uri.getPath()).delete();
            }
        } catch (Throwable ignored) {}
    }

    public static void download(Context ctx, WebView webView, String url, String contentDisposition, String mime, Callback cb) {
        if (TextUtils.isEmpty(url)) return;
        final String cleanUrl = url.trim();
        final String cMime = cleanMime(mime);
        final String referer = (Looper.myLooper() == Looper.getMainLooper() && webView != null) ? webView.getUrl() : null;
        final String ua = (Looper.myLooper() == Looper.getMainLooper() && webView != null) ? webView.getSettings().getUserAgentString() : null;

        if (cleanUrl.startsWith("data:")) {
            saveBase64(ctx, "media_" + System.currentTimeMillis() + ".bin", cMime, cleanUrl, cb);
            return;
        }
        if (cleanUrl.startsWith("blob:")) {
            if (webView == null) {
                toast(ctx, "WebView belum siap untuk blob");
                notifyCb(cb, false, "blob gagal");
                return;
            }
            String jsUrl = cleanUrl.replace("\\", "\\\\").replace("'", "\\'");
            String js = "(function(){fetch('" + jsUrl + "')"
                    + ".then(function(r){if(!r.ok)throw new Error('HTTP '+r.status);return r.blob();})"
                    + ".then(function(b){var fr=new FileReader();"
                    + "fr.onloadend=function(){var ext=(b.type&&b.type.indexOf('audio')>=0)?'.m4a':(b.type&&b.type.indexOf('image')>=0)?'.png':'.mp4';"
                    + "CYdhSBridge.saveBlobBase64('media_'+Date.now()+ext,b.type||'video/mp4',String(fr.result||''));};"
                    + "fr.readAsDataURL(b);})"
                    + ".catch(function(e){CYdhSBridge.saveBlobBase64('','','ERR:'+(e&&e.message?e.message:'MSE/protected blob'));});})();";
            MAIN.post(() -> webView.evaluateJavascript(js, null));
            toast(ctx, "Mengambil blob media...");
            return;
        }

        String lower = cleanUrl.toLowerCase(Locale.ROOT);
        if (lower.contains(".m3u8") || (cMime != null && cMime.contains("mpegurl"))) {
            String tid = DownloadQueueManager.registerExternalTask(ctx, "HLS Stream", cleanUrl, "hls", ua);
            toast(ctx, "Mengunduh stream HLS (.m3u8)...");
            new Thread(() -> downloadHls(ctx.getApplicationContext(), tid, cleanUrl, referer, ua, cb)).start();
            return;
        }
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            toast(ctx, "Skema URL tidak didukung");
            notifyCb(cb, false, cleanUrl);
            return;
        }

        // Semua HTTP/HTTPS direct masuk antrean resumable (Pause/Resume/Retry)
        DownloadQueueManager.enqueueDirect(ctx, webView, cleanUrl, contentDisposition, cMime, cb != null ? cb::onResult : null);
    }

    public static void saveBase64(Context ctx, String fileName, String mime, String dataUriOrB64, Callback cb) {
        new Thread(() -> {
            if (dataUriOrB64 != null && dataUriOrB64.startsWith("ERR:")) {
                String err = dataUriOrB64.substring(4);
                toast(ctx, "Blob gagal: " + err);
                notifyCb(cb, false, "blob err: " + err);
                return;
            }
            Uri[] outUri = new Uri[1];
            OutputStream os = null;
            try {
                String src = dataUriOrB64 != null ? dataUriOrB64 : "";
                String actualMime = cleanMime(mime);
                byte[] bytes;
                if (src.startsWith("data:")) {
                    int comma = src.indexOf(',');
                    if (comma < 0) throw new Exception("data URI tidak valid");
                    String header = src.substring(5, comma);
                    String payload = src.substring(comma + 1);
                    int semi = header.indexOf(';');
                    if (TextUtils.isEmpty(actualMime)) actualMime = cleanMime(semi >= 0 ? header.substring(0, semi) : header);
                    bytes = header.toLowerCase(Locale.ROOT).contains(";base64")
                            ? Base64.decode(payload, Base64.DEFAULT)
                            : URLDecoder.decode(payload, "UTF-8").getBytes("UTF-8");
                } else {
                    int comma = src.indexOf(',');
                    bytes = Base64.decode(comma >= 0 ? src.substring(comma + 1) : src, Base64.DEFAULT);
                }
                String ext = extFromMime(actualMime, ".mp4");
                String safeName = sanitizeName((TextUtils.isEmpty(fileName) || fileName.endsWith(".bin"))
                        ? ("media_" + System.currentTimeMillis() + ext) : fileName, ext);
                os = openDownloadStream(ctx, safeName, actualMime, outUri);
                os.write(bytes);
                os.flush();
                os.close(); os = null;
                finishStream(ctx, outUri[0], true);
                String tid = DownloadQueueManager.registerExternalTask(ctx, safeName, "blob://", "blob", "");
                DownloadQueueManager.markDone(ctx, tid, safeName, outUri[0] != null ? outUri[0].toString() : "", actualMime);
                toast(ctx, "Tersimpan: " + safeName);
                notifyCb(cb, true, safeName);
            } catch (Throwable e) {
                finishStream(ctx, outUri[0], false);
                toast(ctx, "Gagal simpan blob: " + e.getMessage());
                notifyCb(cb, false, "save err: " + e.getMessage());
            } finally {
                if (os != null) { try { os.close(); } catch (Throwable ignored) {} }
            }
        }).start();
    }

    private static String fetchText(String url, String referer, String ua) throws Exception {
        HttpURLConnection conn = openConn(url, referer, ua);
        BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), "UTF-8"));
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = br.readLine()) != null) sb.append(line).append('\n');
        br.close();
        conn.disconnect();
        return sb.toString();
    }

    private static void downloadHls(Context ctx, String tid, String m3u8Url, String referer, String ua, Callback cb) {
        OutputStream os = null;
        Uri[] outUri = new Uri[1];
        try {
            String activeUrl = m3u8Url;
            String playlist = fetchText(activeUrl, referer, ua);
            String[] lines = playlist.split("\\r?\\n");
            if (playlist.contains("#EXT-X-STREAM-INF")) {
                int bestBw = -1;
                String bestUrl = null;
                for (int i = 0; i < lines.length; i++) {
                    String l = lines[i].trim();
                    if (l.startsWith("#EXT-X-STREAM-INF")) {
                        int bw = 0;
                        Matcher bm = Pattern.compile("BANDWIDTH=(\\d+)").matcher(l);
                        if (bm.find()) { try { bw = Integer.parseInt(bm.group(1)); } catch (Exception ignored) {} }
                        for (int j = i + 1; j < lines.length; j++) {
                            String next = lines[j].trim();
                            if (next.isEmpty() || next.startsWith("#")) continue;
                            if (bw > bestBw) { bestBw = bw; bestUrl = new URL(new URL(activeUrl), next).toString(); }
                            i = j; break;
                        }
                    }
                }
                if (bestUrl == null) throw new Exception("Varian .m3u8 tidak ditemukan");
                activeUrl = bestUrl;
                playlist = fetchText(activeUrl, referer, ua);
                lines = playlist.split("\\r?\\n");
            }
            List<String> segs = new ArrayList<>();
            boolean fmp4 = false;
            URL base = new URL(activeUrl);
            for (String raw : lines) {
                String l = raw.trim();
                if (l.isEmpty()) continue;
                if (l.startsWith("#EXT-X-KEY:") && !l.toUpperCase(Locale.ROOT).contains("METHOD=NONE")) {
                    throw new Exception("HLS terenkripsi/DRM (pakai yt-dlp)");
                }
                if (l.startsWith("#EXT-X-MAP:")) {
                    Matcher mm = Pattern.compile("URI=\"([^\"]+)\"").matcher(l);
                    if (mm.find()) { segs.add(new URL(base, mm.group(1)).toString()); fmp4 = true; }
                    continue;
                }
                if (l.startsWith("#")) continue;
                segs.add(new URL(base, l).toString());
            }
            if (segs.isEmpty()) throw new Exception("Segmen kosong");
            String ext = fmp4 ? ".mp4" : ".ts";
            String mime = fmp4 ? "video/mp4" : "video/mp2t";
            String fileName = "hls_" + System.currentTimeMillis() + ext;
            os = openDownloadStream(ctx, fileName, mime, outUri);
            byte[] buf = new byte[16384];
            long total = 0;
            for (int i = 0; i < segs.size(); i++) {
                HttpURLConnection sc = openConn(segs.get(i), referer, ua);
                InputStream in = sc.getInputStream();
                int n;
                while ((n = in.read(buf)) != -1) { os.write(buf, 0, n); total += n; }
                in.close();
                sc.disconnect();
                DownloadQueueManager.updateProgress(ctx, tid, (i + 1) * 100 / segs.size(), total, -1);
            }
            os.flush(); os.close(); os = null;
            finishStream(ctx, outUri[0], total > 0);
            DownloadQueueManager.markDone(ctx, tid, fileName, outUri[0] != null ? outUri[0].toString() : "", mime);
            toast(ctx, "HLS selesai: " + fileName);
            notifyCb(cb, true, fileName);
        } catch (Throwable e) {
            finishStream(ctx, outUri[0], false);
            DownloadQueueManager.markFailed(ctx, tid, e.getMessage());
            toast(ctx, "HLS gagal: " + e.getMessage());
            notifyCb(cb, false, "hls err: " + e.getMessage());
        } finally {
            if (os != null) { try { os.close(); } catch (Throwable ignored) {} }
        }
    }
}
