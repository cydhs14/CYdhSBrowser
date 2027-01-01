package com.cydhs.browser;

import android.app.Activity;
import android.app.DownloadManager;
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
import android.webkit.URLUtil;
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

    private static String sanitizeName(String raw, String fallbackExt) {
        String name = TextUtils.isEmpty(raw) ? ("media_" + System.currentTimeMillis() + fallbackExt) : raw;
        name = name.replaceAll("[\\\\/:*?\"<>|\\r\\n]", "_").trim();
        if (name.length() > 96) {
            int dot = name.lastIndexOf('.');
            String ext = (dot > 0 && name.length() - dot <= 6) ? name.substring(dot) : fallbackExt;
            name = name.substring(0, 80) + ext;
        }
        return name;
    }

    private static String extFromMime(String mime, String fallback) {
        if (TextUtils.isEmpty(mime)) return fallback;
        if (mime.contains("mp4")) return ".mp4";
        if (mime.contains("webm")) return ".webm";
        if (mime.contains("mpegurl")) return ".m3u8";
        if (mime.contains("audio/mpeg") || mime.contains("mp3")) return ".mp3";
        if (mime.contains("audio/mp4") || mime.contains("m4a")) return ".m4a";
        if (mime.contains("audio/ogg")) return ".ogg";
        if (mime.contains("audio/")) return ".m4a";
        if (mime.contains("jpeg")) return ".jpg";
        if (mime.contains("png")) return ".png";
        if (mime.contains("webp")) return ".webp";
        if (mime.contains("gif")) return ".gif";
        if (mime.contains("pdf")) return ".pdf";
        return fallback;
    }

    private static String guessName(String url, String contentDisposition, String mime) {
        String cMime = cleanMime(mime);
        String guessed = URLUtil.guessFileName(url, contentDisposition, cMime);
        if (TextUtils.isEmpty(guessed) || guessed.endsWith(".bin")) {
            String ext = extFromMime(cMime, ".mp4");
            if (!TextUtils.isEmpty(guessed) && guessed.endsWith(".bin") && cMime != null) {
                guessed = guessed.substring(0, guessed.length() - 4) + ext;
            } else {
                guessed = "media_" + System.currentTimeMillis() + ext;
            }
        }
        return sanitizeName(guessed, extFromMime(cMime, ".mp4"));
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
            cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
            cv.put(MediaStore.Downloads.IS_PENDING, 1);
            ContentResolver cr = ctx.getContentResolver();
            Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
            if (uri == null) throw new Exception("MediaStore insert gagal");
            outUri[0] = uri;
            OutputStream os = cr.openOutputStream(uri);
            if (os == null) {
                cr.delete(uri, null, null);
                throw new Exception("OutputStream null");
            }
            return os;
        } else {
            File dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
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
        } catch (Exception ignored) {}
    }

    public static void download(Context ctx, WebView webView, String url, String contentDisposition, String mime, Callback cb) {
        if (TextUtils.isEmpty(url)) return;
        final String cleanUrl = url.trim();
        final String cMime = cleanMime(mime);

        String tmpRef = null;
        String tmpUa = null;
        if (Looper.myLooper() == Looper.getMainLooper() && webView != null) {
            tmpRef = webView.getUrl();
            tmpUa = webView.getSettings().getUserAgentString();
        }
        final String referer = tmpRef;
        final String ua = tmpUa;

        if (cleanUrl.startsWith("data:")) {
            saveBase64(ctx, "media_" + System.currentTimeMillis() + ".bin", cMime, cleanUrl, cb);
            return;
        }

        if (cleanUrl.startsWith("blob:")) {
            if (webView == null) {
                toast(ctx, "WebView belum siap untuk blob");
                notifyCb(cb, false, "blob gagal (WebView null)");
                return;
            }
            final String jsUrl = cleanUrl.replace("\\", "\\\\").replace("'", "\\'");
            final String js = "(function(){fetch('" + jsUrl + "')"
                    + ".then(function(r){if(!r.ok)throw new Error('HTTP '+r.status);return r.blob();})"
                    + ".then(function(b){var fr=new FileReader();"
                    + "fr.onloadend=function(){"
                    + "var ext=(b.type&&b.type.indexOf('audio')>=0)?'.m4a':(b.type&&b.type.indexOf('image')>=0)?'.png':'.mp4';"
                    + "CYdhSBridge.saveBlobBase64('media_'+Date.now()+ext,b.type||'video/mp4',String(fr.result||''));};"
                    + "fr.onerror=function(){CYdhSBridge.saveBlobBase64('','','ERR:FileReader gagal');};"
                    + "fr.readAsDataURL(b);})"
                    + ".catch(function(e){CYdhSBridge.saveBlobBase64('','','ERR:'+(e&&e.message?e.message:'MSE/protected blob'));});})();";
            MAIN.post(() -> webView.evaluateJavascript(js, null));
            toast(ctx, "Mengambil blob media...");
            return;
        }

        String lower = cleanUrl.toLowerCase(Locale.ROOT);
        if (lower.contains(".m3u8") || (cMime != null && cMime.contains("mpegurl"))) {
            toast(ctx, "Mengunduh stream HLS (.m3u8)...");
            new Thread(() -> downloadHls(ctx, cleanUrl, referer, ua, cb)).start();
            return;
        }

        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            toast(ctx, "Skema URL tidak didukung: " + cleanUrl);
            notifyCb(cb, false, cleanUrl);
            return;
        }

        String fileName = guessName(cleanUrl, contentDisposition, cMime);
        try {
            DownloadManager dm = (DownloadManager) ctx.getSystemService(Context.DOWNLOAD_SERVICE);
            if (dm == null) throw new Exception("DownloadManager null");
            DownloadManager.Request req = new DownloadManager.Request(Uri.parse(cleanUrl));
            String cookie = CookieManager.getInstance().getCookie(cleanUrl);
            if (!TextUtils.isEmpty(cookie)) req.addRequestHeader("Cookie", cookie);
            if (!TextUtils.isEmpty(ua)) req.addRequestHeader("User-Agent", ua);
            if (!TextUtils.isEmpty(referer)) req.addRequestHeader("Referer", referer);
            if (!TextUtils.isEmpty(cMime)) req.setMimeType(cMime);
            req.setTitle(fileName);
            req.setAllowedOverMetered(true);
            req.setAllowedOverRoaming(true);
            req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            req.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName);
            dm.enqueue(req);
            toast(ctx, "Download dimulai: " + fileName);
            notifyCb(cb, true, fileName + " <- " + cleanUrl);
        } catch (Exception e) {
            toast(ctx, "Pakai unduhan langsung (fallback)...");
            new Thread(() -> downloadDirectHttp(ctx, cleanUrl, referer, ua, contentDisposition, cMime, cb)).start();
        }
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
            boolean ok = false;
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
                    if (TextUtils.isEmpty(actualMime)) {
                        actualMime = cleanMime(semi >= 0 ? header.substring(0, semi) : header);
                    }
                    if (header.toLowerCase(Locale.ROOT).contains(";base64")) {
                        bytes = Base64.decode(payload, Base64.DEFAULT);
                    } else {
                        bytes = URLDecoder.decode(payload, "UTF-8").getBytes("UTF-8");
                    }
                } else {
                    int comma = src.indexOf(',');
                    String clean = comma >= 0 ? src.substring(comma + 1) : src;
                    bytes = Base64.decode(clean, Base64.DEFAULT);
                }
                String ext = extFromMime(actualMime, ".mp4");
                String safeName = sanitizeName(
                        (TextUtils.isEmpty(fileName) || fileName.endsWith(".bin"))
                                ? ("media_" + System.currentTimeMillis() + ext)
                                : fileName,
                        ext);
                os = openDownloadStream(ctx, safeName, actualMime, outUri);
                os.write(bytes);
                os.flush();
                os.close();
                os = null;
                ok = true;
                finishStream(ctx, outUri[0], true);
                toast(ctx, "Tersimpan: " + safeName);
                notifyCb(cb, true, safeName + " (" + (bytes.length / 1024) + " KB)");
            } catch (Exception e) {
                finishStream(ctx, outUri[0], false);
                toast(ctx, "Gagal simpan media: " + e.getMessage());
                notifyCb(cb, false, "save err: " + e.getMessage());
            } finally {
                if (os != null) {
                    try { os.close(); } catch (Exception ignored) {}
                }
            }
        }).start();
    }

    private static void downloadDirectHttp(Context ctx, String url, String referer, String ua, String cd, String mime, Callback cb) {
        HttpURLConnection conn = null;
        InputStream in = null;
        OutputStream os = null;
        Uri[] outUri = new Uri[1];
        boolean ok = false;
        try {
            conn = openConn(url, referer, ua);
            String serverMime = cleanMime(conn.getContentType());
            String serverCd = conn.getHeaderField("Content-Disposition");
            String finalMime = !TextUtils.isEmpty(mime) ? mime : serverMime;
            String fileName = guessName(url, !TextUtils.isEmpty(cd) ? cd : serverCd, finalMime);
            os = openDownloadStream(ctx, fileName, finalMime, outUri);
            in = conn.getInputStream();
            byte[] buf = new byte[16384];
            int n;
            long total = 0;
            while ((n = in.read(buf)) != -1) {
                os.write(buf, 0, n);
                total += n;
            }
            os.flush();
            os.close();
            os = null;
            ok = total > 0;
            finishStream(ctx, outUri[0], ok);
            if (!ok) throw new Exception("File kosong (0 byte)");
            toast(ctx, "Selesai: " + fileName);
            notifyCb(cb, true, fileName + " (" + (total / 1024) + " KB)");
        } catch (Exception e) {
            finishStream(ctx, outUri[0], false);
            toast(ctx, "Download gagal: " + e.getMessage());
            notifyCb(cb, false, "http err: " + e.getMessage());
        } finally {
            if (in != null) { try { in.close(); } catch (Exception ignored) {} }
            if (os != null) { try { os.close(); } catch (Exception ignored) {} }
            if (conn != null) conn.disconnect();
        }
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

    private static void downloadHls(Context ctx, String m3u8Url, String referer, String ua, Callback cb) {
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
                        if (bm.find()) {
                            try { bw = Integer.parseInt(bm.group(1)); } catch (Exception ignored) {}
                        }
                        for (int j = i + 1; j < lines.length; j++) {
                            String next = lines[j].trim();
                            if (next.isEmpty() || next.startsWith("#")) continue;
                            if (bw > bestBw) {
                                bestBw = bw;
                                bestUrl = new URL(new URL(activeUrl), next).toString();
                            }
                            i = j;
                            break;
                        }
                    }
                }
                if (bestUrl == null) throw new Exception("Varian .m3u8 tidak ditemukan");
                activeUrl = bestUrl;
                playlist = fetchText(activeUrl, referer, ua);
                lines = playlist.split("\\r?\\n");
            }

            List<String> segments = new ArrayList<>();
            boolean isFmp4 = false;
            URL base = new URL(activeUrl);
            for (String raw : lines) {
                String l = raw.trim();
                if (l.isEmpty()) continue;
                if (l.startsWith("#EXT-X-KEY:")) {
                    if (!l.toUpperCase(Locale.ROOT).contains("METHOD=NONE")) {
                        throw new Exception("HLS terenkripsi/DRM (pakai yt-dlp)");
                    }
                    continue;
                }
                if (l.startsWith("#EXT-X-MAP:")) {
                    Matcher mm = Pattern.compile("URI=\"([^\"]+)\"").matcher(l);
                    if (mm.find()) {
                        segments.add(new URL(base, mm.group(1)).toString());
                        isFmp4 = true;
                    }
                    continue;
                }
                if (l.startsWith("#")) continue;
                segments.add(new URL(base, l).toString());
            }

            if (segments.isEmpty()) throw new Exception("Tidak ada segmen video di .m3u8");
            String ext = isFmp4 ? ".mp4" : ".ts";
            String mime = isFmp4 ? "video/mp4" : "video/mp2t";
            String fileName = "hls_" + System.currentTimeMillis() + ext;

            os = openDownloadStream(ctx, fileName, mime, outUri);
            byte[] buf = new byte[16384];
            long total = 0;
            for (String segUrl : segments) {
                HttpURLConnection sc = openConn(segUrl, referer, ua);
                InputStream in = sc.getInputStream();
                int n;
                while ((n = in.read(buf)) != -1) {
                    os.write(buf, 0, n);
                    total += n;
                }
                in.close();
                sc.disconnect();
            }
            os.flush();
            os.close();
            os = null;
            boolean ok = total > 0;
            finishStream(ctx, outUri[0], ok);
            if (!ok) throw new Exception("Hasil HLS kosong");
            String mb = String.format(Locale.US, "%.2f MB", total / (1024.0 * 1024.0));
            toast(ctx, "HLS selesai: " + fileName + " (" + mb + ")");
            notifyCb(cb, true, fileName + " (" + mb + ")");
        } catch (Exception e) {
            finishStream(ctx, outUri[0], false);
            toast(ctx, "HLS gagal: " + e.getMessage());
            notifyCb(cb, false, "hls err: " + e.getMessage());
        } finally {
            if (os != null) { try { os.close(); } catch (Exception ignored) {} }
        }
    }
}
