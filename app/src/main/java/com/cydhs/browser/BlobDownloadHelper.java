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
import android.webkit.JavascriptInterface;
import android.webkit.MimeTypeMap;
import android.webkit.WebView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class BlobDownloadHelper {

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Map<WebView, Boolean> ATTACHED = new WeakHashMap<>();
    private static final Map<String, StringBuilder> CHUNKS = new ConcurrentHashMap<>();
    private static final int MAX_B64_LEN = 65 * 1024 * 1024;

    public static void attachBridge(Context ctx, WebView wv) {
        if (ctx == null || wv == null) return;
        if (Boolean.TRUE.equals(ATTACHED.get(wv))) return;
        ATTACHED.put(wv, Boolean.TRUE);
        wv.addJavascriptInterface(new Bridge(ctx.getApplicationContext()), "CYdhSBlob");
    }

    public static void injectInterceptor(WebView wv) {
        if (wv == null) return;
        String js = "(function(){if(window.__cydhsBlobHooked)return;window.__cydhsBlobHooked=true;"
                + "window.__cydhsGrabBlob=function(url,fname){try{fetch(url).then(function(r){return r.blob();})"
                + ".then(function(b){var mime=b.type||'application/octet-stream';var fr=new FileReader();"
                + "fr.onloadend=function(){var res=String(fr.result||'');var idx=res.indexOf(',');"
                + "var b64=idx>=0?res.slice(idx+1):res;var id='b_'+Date.now()+'_'+Math.random().toString(36).slice(2);"
                + "var step=120000;for(var i=0;i<b64.length;i+=step){window.CYdhSBlob.saveChunk(id,fname||'',mime,b64.slice(i,i+step),(i+step)>=b64.length);}"
                + "if(b64.length===0)window.CYdhSBlob.saveChunk(id,fname||'',mime,'',true);};"
                + "fr.readAsDataURL(b);}).catch(function(e){window.CYdhSBlob.onError(String(e));});}"
                + "catch(e){window.CYdhSBlob.onError(String(e));}};"
                + "document.addEventListener('click',function(ev){"
                + "var a=ev.target&&ev.target.closest?ev.target.closest('a[href]'):null;if(!a)return;"
                + "var href=a.getAttribute('href')||'';"
                + "if(href.indexOf('blob:')===0){ev.preventDefault();window.__cydhsGrabBlob(href,a.getAttribute('download')||'');}"
                + "else if(href.indexOf('data:')===0&&a.hasAttribute('download')){ev.preventDefault();window.CYdhSBlob.saveDataUrl(href,a.getAttribute('download')||'');}"
                + "},true);})();";
        wv.evaluateJavascript(js, null);
    }

    public static boolean handleDownloadStart(Context ctx, String url, String userAgent,
                                              String contentDisposition, String mimeType) {
        if (ctx == null || TextUtils.isEmpty(url)) return false;
        String lower = url.trim().toLowerCase(Locale.ROOT);
        String name = resolveFileName(url, contentDisposition, mimeType);
        if (lower.startsWith("data:")) {
            saveDataUrlDirect(ctx.getApplicationContext(), url, name);
            return true;
        }
        if (lower.startsWith("blob:")) {
            WebView wv = SleepTimerManager.getActiveWebView();
            if (wv != null) {
                attachBridge(ctx, wv);
                String safeUrl = url.replace("\\", "\\\\").replace("'", "\\'");
                String safeName = name.replace("\\", "\\\\").replace("'", "\\'");
                MAIN.post(() -> wv.evaluateJavascript(
                        "if(window.__cydhsGrabBlob)window.__cydhsGrabBlob('" + safeUrl + "','" + safeName + "');", null));
                Toast.makeText(ctx, "Menyimpan file blob...", Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(ctx, "WebView tidak aktif untuk simpan blob", Toast.LENGTH_SHORT).show();
            }
            return true;
        }
        DownloadHubManager.recordExternal(ctx, url, name, mimeType);
        return false;
    }

    public static String resolveFileName(String url, String contentDisposition, String mimeType) {
        String name = "";
        if (!TextUtils.isEmpty(contentDisposition)) {
            Matcher mStar = Pattern.compile("filename\\*\\s*=\\s*(?:UTF-8''|utf-8'')([^;]+)").matcher(contentDisposition);
            if (mStar.find()) {
                try { name = URLDecoder.decode(mStar.group(1).trim().replace("\"", ""), "UTF-8"); } catch (Throwable ignored) {}
            }
            if (TextUtils.isEmpty(name)) {
                Matcher m = Pattern.compile("filename\\s*=\\s*\"?([^\";]+)\"?").matcher(contentDisposition);
                if (m.find()) name = m.group(1).trim();
            }
        }
        if (TextUtils.isEmpty(name) && !TextUtils.isEmpty(url) && url.startsWith("http")) {
            try {
                String seg = Uri.parse(url).getLastPathSegment();
                if (!TextUtils.isEmpty(seg)) name = seg;
            } catch (Throwable ignored) {}
        }
        if (TextUtils.isEmpty(name)) name = "CYdhS_" + System.currentTimeMillis();
        name = name.replaceAll("[\\\\/:*?\"<>|\\r\\n]", "_").trim();
        if (name.isEmpty()) name = "CYdhS_" + System.currentTimeMillis();
        if (!name.contains(".") && !TextUtils.isEmpty(mimeType)) {
            String ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mimeType);
            if (!TextUtils.isEmpty(ext)) name = name + "." + ext;
        }
        return name;
    }

    private static void saveDataUrlDirect(Context ctx, String dataUrl, String suggestedName) {
        new Thread(() -> {
            try {
                int comma = dataUrl.indexOf(',');
                if (comma < 0) throw new Exception("Format data URL tidak valid");
                String meta = dataUrl.substring(5, comma);
                String payload = dataUrl.substring(comma + 1);
                boolean isB64 = meta.toLowerCase(Locale.ROOT).contains(";base64");
                String mime = meta.split(";")[0].trim();
                if (TextUtils.isEmpty(mime)) mime = "application/octet-stream";
                byte[] bytes = isB64
                        ? Base64.decode(payload, Base64.DEFAULT)
                        : URLDecoder.decode(payload, "UTF-8").getBytes(StandardCharsets.UTF_8);
                String name = resolveFileName("", "filename=\"" + suggestedName + "\"", mime);
                saveBytes(ctx, name, mime, bytes);
            } catch (Throwable e) {
                MAIN.post(() -> Toast.makeText(ctx, "Gagal simpan data URL: " + e.getMessage(), Toast.LENGTH_LONG).show());
            }
        }).start();
    }

    private static void saveBytes(Context ctx, String name, String mime, byte[] bytes) throws Exception {
        String safeMime = TextUtils.isEmpty(mime) ? "application/octet-stream" : mime;
        String safeName = resolveFileName("", "filename=\"" + name + "\"", safeMime);
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.Downloads.DISPLAY_NAME, safeName);
            cv.put(MediaStore.Downloads.MIME_TYPE, safeMime);
            cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/CYdhSBrowser");
            ContentResolver cr = ctx.getContentResolver();
            Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
            if (uri == null) throw new Exception("MediaStore gagal membuat file");
            try (OutputStream os = cr.openOutputStream(uri)) {
                if (os == null) throw new Exception("OutputStream kosong");
                os.write(bytes);
            }
            DownloadHubManager.recordSavedFile(ctx, safeName, uri.toString(), "", safeMime);
        } else {
            File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "CYdhSBrowser");
            if (!dir.exists() && !dir.mkdirs()) throw new Exception("Gagal buat folder CYdhSBrowser");
            File out = new File(dir, safeName);
            try (FileOutputStream fos = new FileOutputStream(out)) {
                fos.write(bytes);
            }
            DownloadHubManager.recordSavedFile(ctx, safeName, "", out.getAbsolutePath(), safeMime);
        }
        MAIN.post(() -> Toast.makeText(ctx, "Tersimpan: Download/CYdhSBrowser/" + safeName, Toast.LENGTH_LONG).show());
    }

    private static class Bridge {
        private final Context appCtx;
        Bridge(Context appCtx) { this.appCtx = appCtx; }

        @JavascriptInterface
        public void saveChunk(String id, String name, String mime, String chunk, boolean isLast) {
            try {
                if (TextUtils.isEmpty(id)) return;
                StringBuilder sb = CHUNKS.get(id);
                if (sb == null) {
                    sb = new StringBuilder();
                    CHUNKS.put(id, sb);
                }
                if (chunk != null) {
                    if (sb.length() + chunk.length() > MAX_B64_LEN) {
                        CHUNKS.remove(id);
                        onError("File blob terlalu besar (>48 MB)");
                        return;
                    }
                    sb.append(chunk);
                }
                if (isLast) {
                    final String b64 = sb.toString();
                    CHUNKS.remove(id);
                    final String fName = TextUtils.isEmpty(name) ? ("blob_" + System.currentTimeMillis()) : name;
                    final String fMime = TextUtils.isEmpty(mime) ? "application/octet-stream" : mime;
                    new Thread(() -> {
                        try {
                            saveBytes(appCtx, fName, fMime, Base64.decode(b64, Base64.DEFAULT));
                        } catch (Throwable e) {
                            onError(e.getMessage());
                        }
                    }).start();
                }
            } catch (Throwable e) {
                CHUNKS.remove(id);
                onError(e.getMessage());
            }
        }

        @JavascriptInterface
        public void saveDataUrl(String dataUrl, String name) {
            saveDataUrlDirect(appCtx, dataUrl, TextUtils.isEmpty(name) ? ("file_" + System.currentTimeMillis()) : name);
        }

        @JavascriptInterface
        public void onError(String msg) {
            MAIN.post(() -> Toast.makeText(appCtx, "Blob download gagal: " + msg, Toast.LENGTH_LONG).show());
        }
    }
}
