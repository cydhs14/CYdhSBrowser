package com.cydhs.browser;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.text.TextUtils;
import android.view.Gravity;
import android.webkit.WebView;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class LocalAiAssistant {

    private static final String PREF = "cydhs_local_ai_v6";
    private static final String KEY_URL = "endpoint_url";
    private static final String KEY_MODEL = "model_name";
    private static final String KEY_MAXTOK = "max_tokens";
    private static final String KEY_STRIP = "strip_stars";
    private static final String DEF_URL = "http://127.0.0.1:8080/v1/chat/completions";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    public static void showMenu(Activity act, WebView wv) {
        SharedPreferences sp = act.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        String ep = sp.getString(KEY_URL, DEF_URL);
        String[] items = {
                "📝 Ringkas Halaman Ini (Local Qwen)",
                "❓ Tanya AI tentang Halaman Ini",
                "🌐 Terjemahkan Teks Halaman ke ID (Offline AI)",
                "🎬 Ekstrak Subtitle YouTube/Video → .srt",
                "✍ Ubah Teks Transkrip → File .srt (VN Editor)",
                "🩺 Cek Koneksi llama-server & Pengaturan"
        };
        new AlertDialog.Builder(act)
                .setTitle("🤖 AI Lokal (" + ep.replace("http://", "").replace("/v1/chat/completions", "") + ")")
                .setItems(items, (d, i) -> {
                    switch (i) {
                        case 0:
                            runPagePrompt(act, wv, "Ringkas halaman berikut dalam Bahasa Indonesia secara padat, jelas, dan poin-poin penting tanpa tanda bintang.", "Ringkasan AI");
                            break;
                        case 1:
                            showAskDialog(act, wv);
                            break;
                        case 2:
                            runPagePrompt(act, wv, "Terjemahkan isi utama halaman berikut ke Bahasa Indonesia yang natural dan rapi.", "Terjemahan AI");
                            break;
                        case 3:
                            extractCaptionsToSrt(act, wv);
                            break;
                        case 4:
                            showManualSrtDialog(act);
                            break;
                        case 5:
                            showSettingsDialog(act);
                            break;
                    }
                })
                .setNegativeButton("Tutup", null)
                .show();
    }

    private static void showAskDialog(Activity act, WebView wv) {
        EditText et = new EditText(act);
        et.setHint("Tanya apa saja soal isi halaman ini...");
        et.setTextColor(Color.parseColor("#0F172A"));
        et.setHintTextColor(Color.parseColor("#64748B"));
        et.setMinLines(2);
        new AlertDialog.Builder(act)
                .setTitle("Tanya Local Qwen")
                .setView(et)
                .setPositiveButton("Kirim", (d, w) -> {
                    String q = et.getText() != null ? et.getText().toString().trim() : "";
                    if (!TextUtils.isEmpty(q)) {
                        runPagePrompt(act, wv, "Jawab pertanyaan berikut dalam Bahasa Indonesia berdasarkan konteks halaman:\n" + q, "Jawaban AI");
                    }
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    private static void runPagePrompt(Activity act, WebView wv, String task, String title) {
        if (wv == null) return;
        Toast.makeText(act, "Mengambil teks halaman...", Toast.LENGTH_SHORT).show();
        String js = "(function(){try{var el=document.querySelector('article,main,[role=\"main\"]')||document.body;"
                + "var t=(el&&el.innerText?el.innerText:'').replace(/\\s+/g,' ').trim().slice(0,11000);"
                + "return document.title+'\\n\\n'+t;}catch(e){return '';}})();";
        wv.evaluateJavascript(js, raw -> {
            String pageText = unquoteJs(raw);
            if (TextUtils.isEmpty(pageText)) {
                Toast.makeText(act, "Teks halaman kosong", Toast.LENGTH_SHORT).show();
                return;
            }
            Toast.makeText(act, "Mengirim ke llama-server lokal...", Toast.LENGTH_SHORT).show();
            callLocalLlama(act, "Kamu asisten ringkas dan akurat dalam Bahasa Indonesia.", task + "\n\n---\n" + pageText,
                    (ok, text) -> showResultDialog(act, title, text, "ai_" + System.currentTimeMillis() + ".txt"));
        });
    }

    private static void callLocalLlama(Context ctx, String sysPrompt, String userPrompt, AiCallback cb) {
        SharedPreferences sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        final String endpoint = sp.getString(KEY_URL, DEF_URL);
        final String model = sp.getString(KEY_MODEL, "qwen");
        final int maxTok = sp.getInt(KEY_MAXTOK, 1200);
        final boolean stripStars = sp.getBoolean(KEY_STRIP, true);

        new Thread(() -> {
            HttpURLConnection conn = null;
            try {
                JSONObject body = new JSONObject();
                body.put("model", model);
                body.put("temperature", 0.3);
                body.put("max_tokens", maxTok);
                body.put("stream", false);
                JSONArray msgs = new JSONArray();
                msgs.put(new JSONObject().put("role", "system").put("content", sysPrompt));
                msgs.put(new JSONObject().put("role", "user").put("content", userPrompt));
                body.put("messages", msgs);

                conn = (HttpURLConnection) new URL(endpoint).openConnection();
                conn.setRequestMethod("POST");
                conn.setConnectTimeout(5000);
                conn.setReadTimeout(90000);
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(body.toString().getBytes(StandardCharsets.UTF_8));
                }
                int code = conn.getResponseCode();
                InputStream is = (code >= 400) ? conn.getErrorStream() : conn.getInputStream();
                String raw = is != null ? readText(is) : "";
                if (code < 200 || code >= 300) {
                    throw new Exception("HTTP " + code + ": " + raw.substring(0, Math.min(200, raw.length())));
                }
                JSONObject root = new JSONObject(raw);
                String out = root.getJSONArray("choices").getJSONObject(0).getJSONObject("message").optString("content", "");
                if (stripStars) out = out.replace("*", "");
                final String finalOut = out.trim();
                MAIN.post(() -> cb.onDone(true, finalOut));
            } catch (Throwable e) {
                final String msg = "Tidak bisa menghubungi llama-server lokal (" + endpoint + ").\n"
                        + "Pastikan llama-server sedang berjalan di Termux.\n\nDetail: " + e.getMessage();
                MAIN.post(() -> cb.onDone(false, msg));
            } finally {
                if (conn != null) conn.disconnect();
            }
        }).start();
    }

    private static void extractCaptionsToSrt(Activity act, WebView wv) {
        if (wv == null) return;
        String js = "(function(){try{var tracks=[];"
                + "var pr=window.ytInitialPlayerResponse;"
                + "var ct=pr&&pr.captions&&pr.captions.playerCaptionsTracklistRenderer&&pr.captions.playerCaptionsTracklistRenderer.captionTracks;"
                + "if(ct&&ct.length){ct.forEach(function(c){tracks.push({label:(c.name&&c.name.simpleText)||c.languageCode||'sub',lang:c.languageCode||'',url:c.baseUrl+'&fmt=json3',type:'json3'});});}"
                + "document.querySelectorAll('track[src]').forEach(function(tr){tracks.push({label:tr.label||tr.srclang||'Track',lang:tr.srclang||'',url:tr.src,type:'vtt'});});"
                + "return JSON.stringify(tracks);}catch(e){return '[]';}})();";
        wv.evaluateJavascript(js, raw -> {
            try {
                String json = unquoteJs(raw);
                JSONArray arr = new JSONArray(json);
                if (arr.length() == 0) {
                    Toast.makeText(act, "Subtitle tidak terdeteksi di halaman ini. Pakai menu Download Pro yt-dlp atau Ubah Teks → .srt.", Toast.LENGTH_LONG).show();
                    return;
                }
                String[] labels = new String[arr.length()];
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.getJSONObject(i);
                    labels[i] = o.optString("label", "Sub") + " [" + o.optString("lang", "") + "]";
                }
                new AlertDialog.Builder(act)
                        .setTitle("Pilih Subtitle → .srt")
                        .setItems(labels, (d, idx) -> {
                            JSONObject picked = arr.optJSONObject(idx);
                            if (picked != null) {
                                downloadAndConvertSubtitle(act, picked.optString("url"), picked.optString("type"), picked.optString("lang", "sub"));
                            }
                        })
                        .setNegativeButton("Batal", null)
                        .show();
            } catch (Throwable e) {
                Toast.makeText(act, "Gagal membaca track subtitle: " + e.getMessage(), Toast.LENGTH_SHORT).show();
            }
        });
    }

    private static void downloadAndConvertSubtitle(Activity act, String url, String type, String lang) {
        Toast.makeText(act, "Mengunduh subtitle...", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(url).openConnection();
                conn.setConnectTimeout(10000);
                conn.setReadTimeout(20000);
                String body = readText(conn.getInputStream());
                String srt = "json3".equals(type) ? json3ToSrt(body) : vttToSrt(body);
                if (TextUtils.isEmpty(srt)) throw new Exception("Format subtitle kosong");
                String fn = "CYdhS_" + lang + "_" + System.currentTimeMillis() + ".srt";
                saveTextToDownloads(act, fn, "application/x-subrip", srt);
                MAIN.post(() -> showResultDialog(act, "Subtitle .srt Tersimpan (" + fn + ")", srt, fn));
            } catch (Throwable e) {
                MAIN.post(() -> Toast.makeText(act, "Gagal ambil subtitle: " + e.getMessage(), Toast.LENGTH_LONG).show());
            } finally {
                if (conn != null) conn.disconnect();
            }
        }).start();
    }

    private static String json3ToSrt(String json) throws Exception {
        JSONObject root = new JSONObject(json);
        JSONArray events = root.optJSONArray("events");
        if (events == null) return "";
        StringBuilder sb = new StringBuilder();
        int idx = 1;
        for (int i = 0; i < events.length(); i++) {
            JSONObject ev = events.optJSONObject(i);
            if (ev == null) continue;
            JSONArray segs = ev.optJSONArray("segs");
            if (segs == null) continue;
            StringBuilder txt = new StringBuilder();
            for (int j = 0; j < segs.length(); j++) {
                JSONObject s = segs.optJSONObject(j);
                if (s != null) txt.append(s.optString("utf8", ""));
            }
            String line = txt.toString().replace("\r", "").trim();
            if (line.isEmpty()) continue;
            long start = ev.optLong("tStartMs", 0L);
            long dur = Math.max(800L, ev.optLong("dDurationMs", 3000L));
            sb.append(idx++).append("\n")
                    .append(fmtSrt(start)).append(" --> ").append(fmtSrt(start + dur)).append("\n")
                    .append(line).append("\n\n");
        }
        return sb.toString();
    }

    private static String vttToSrt(String vtt) {
        String[] lines = vtt.replace("\r\n", "\n").replace("\r", "\n").split("\n");
        StringBuilder sb = new StringBuilder();
        int idx = 1;
        int i = 0;
        while (i < lines.length) {
            String ln = lines[i].trim();
            if (ln.contains("-->")) {
                String[] parts = ln.split("-->");
                String s1 = normalizeTs(parts[0].trim().split(" ")[0]);
                String s2 = normalizeTs(parts[1].trim().split(" ")[0]);
                StringBuilder cue = new StringBuilder();
                i++;
                while (i < lines.length && !lines[i].trim().isEmpty()) {
                    cue.append(lines[i].replaceAll("<[^>]+>", "").trim()).append("\n");
                    i++;
                }
                String txt = cue.toString().trim();
                if (!txt.isEmpty()) {
                    sb.append(idx++).append("\n").append(s1).append(" --> ").append(s2).append("\n").append(txt).append("\n\n");
                }
            }
            i++;
        }
        return sb.toString();
    }

    private static String normalizeTs(String t) {
        String x = t.replace('.', ',');
        if (x.split(":").length == 2) return "00:" + x;
        return x;
    }

    private static String fmtSrt(long ms) {
        long h = ms / 3600000L;
        long m = (ms % 3600000L) / 60000L;
        long s = (ms % 60000L) / 1000L;
        long mil = ms % 1000L;
        return String.format(Locale.US, "%02d:%02d:%02d,%03d", h, m, s, mil);
    }

    private static void showManualSrtDialog(Activity act) {
        EditText et = new EditText(act);
        et.setHint("Tempel transkrip di sini (1 baris = 1 subtitle ~3.5 detik)...");
        et.setTextColor(Color.parseColor("#0F172A"));
        et.setHintTextColor(Color.parseColor("#64748B"));
        et.setMinLines(6);
        et.setGravity(Gravity.TOP | Gravity.START);
        new AlertDialog.Builder(act)
                .setTitle("Buat File .srt (VN Video Editor)")
                .setView(et)
                .setPositiveButton("Simpan .srt", (d, w) -> {
                    String raw = et.getText() != null ? et.getText().toString() : "";
                    String[] parts = raw.replace("\r", "").split("\n");
                    List<String> lines = new ArrayList<>();
                    for (String p : parts) {
                        String t = p.trim();
                        if (!t.isEmpty()) lines.add(t);
                    }
                    if (lines.isEmpty()) {
                        Toast.makeText(act, "Teks kosong", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    StringBuilder sb = new StringBuilder();
                    long cur = 0;
                    for (int i = 0; i < lines.size(); i++) {
                        long dur = Math.max(2000L, Math.min(6000L, lines.get(i).length() * 65L));
                        sb.append(i + 1).append("\n")
                                .append(fmtSrt(cur)).append(" --> ").append(fmtSrt(cur + dur)).append("\n")
                                .append(lines.get(i)).append("\n\n");
                        cur += dur + 150L;
                    }
                    String fn = "CYdhS_manual_" + System.currentTimeMillis() + ".srt";
                    saveTextToDownloads(act, fn, "application/x-subrip", sb.toString());
                    Toast.makeText(act, "Tersimpan: Download/CYdhSBrowser/" + fn, Toast.LENGTH_LONG).show();
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    private static void showSettingsDialog(Activity act) {
        SharedPreferences sp = act.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(act, 14), dp(act, 8), dp(act, 14), dp(act, 4));

        EditText urlEt = new EditText(act);
        urlEt.setHint("Endpoint OpenAI-compatible");
        urlEt.setText(sp.getString(KEY_URL, DEF_URL));
        urlEt.setTextColor(Color.parseColor("#0F172A"));
        urlEt.setHintTextColor(Color.parseColor("#64748B"));
        box.addView(urlEt);

        EditText modEt = new EditText(act);
        modEt.setHint("Model (default: qwen)");
        modEt.setText(sp.getString(KEY_MODEL, "qwen"));
        modEt.setTextColor(Color.parseColor("#0F172A"));
        modEt.setHintTextColor(Color.parseColor("#64748B"));
        box.addView(modEt);

        EditText tokEt = new EditText(act);
        tokEt.setHint("max_tokens (default: 1200)");
        tokEt.setText(String.valueOf(sp.getInt(KEY_MAXTOK, 1200)));
        tokEt.setTextColor(Color.parseColor("#0F172A"));
        tokEt.setHintTextColor(Color.parseColor("#64748B"));
        box.addView(tokEt);

        new AlertDialog.Builder(act)
                .setTitle("Pengaturan llama-server Lokal")
                .setView(box)
                .setPositiveButton("Simpan", (d, w) -> {
                    int mt = 1200;
                    try { mt = Math.max(128, Math.min(4096, Integer.parseInt(tokEt.getText().toString().trim()))); } catch (Throwable ignored) {}
                    sp.edit()
                            .putString(KEY_URL, urlEt.getText().toString().trim())
                            .putString(KEY_MODEL, modEt.getText().toString().trim())
                            .putInt(KEY_MAXTOK, mt)
                            .apply();
                    Toast.makeText(act, "Pengaturan AI disimpan", Toast.LENGTH_SHORT).show();
                })
                .setNeutralButton("Tes Koneksi", (d, w) -> {
                    callLocalLlama(act, "Jawab singkat.", "Balas: Koneksi llama-server OK.",
                            (ok, msg) -> showResultDialog(act, ok ? "Koneksi OK" : "Gagal Koneksi", msg, null));
                })
                .setNegativeButton("Tutup", null)
                .show();
    }

    private static void showResultDialog(Activity act, String title, String text, String saveFileName) {
        ScrollView sv = new ScrollView(act);
        TextView tv = new TextView(act);
        tv.setText(text);
        tv.setTextColor(Color.parseColor("#0F172A"));
        tv.setBackgroundColor(Color.parseColor("#F8FAFC"));
        tv.setTextSize(13f);
        tv.setTypeface(Typeface.SANS_SERIF);
        tv.setTextIsSelectable(true);
        tv.setPadding(dp(act, 14), dp(act, 12), dp(act, 14), dp(act, 12));
        sv.addView(tv);
        AlertDialog.Builder b = new AlertDialog.Builder(act)
                .setTitle(title)
                .setView(sv)
                .setPositiveButton("Salin", (d, w) -> {
                    ClipboardManager cm = (ClipboardManager) act.getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) cm.setPrimaryClip(ClipData.newPlainText(title, text));
                    Toast.makeText(act, "Disalin!", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Tutup", null);
        if (!TextUtils.isEmpty(saveFileName)) {
            b.setNeutralButton("Simpan File", (d, w) -> {
                String mime = saveFileName.endsWith(".srt") ? "application/x-subrip" : "text/plain";
                saveTextToDownloads(act, saveFileName, mime, text);
            });
        }
        b.show();
    }

    private static void saveTextToDownloads(Context ctx, String name, String mime, String text) {
        new Thread(() -> {
            try {
                byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
                if (Build.VERSION.SDK_INT >= 29) {
                    ContentValues cv = new ContentValues();
                    cv.put(MediaStore.Downloads.DISPLAY_NAME, name);
                    cv.put(MediaStore.Downloads.MIME_TYPE, mime);
                    cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/CYdhSBrowser");
                    ContentResolver cr = ctx.getContentResolver();
                    Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                    if (uri != null) {
                        try (OutputStream os = cr.openOutputStream(uri)) {
                            if (os != null) os.write(bytes);
                        }
                    }
                } else {
                    File d = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "CYdhSBrowser");
                    if (!d.exists()) d.mkdirs();
                    try (FileOutputStream fos = new FileOutputStream(new File(d, name))) {
                        fos.write(bytes);
                    }
                }
                MAIN.post(() -> Toast.makeText(ctx, "Tersimpan: Download/CYdhSBrowser/" + name, Toast.LENGTH_LONG).show());
            } catch (Throwable e) {
                MAIN.post(() -> Toast.makeText(ctx, "Gagal simpan: " + e.getMessage(), Toast.LENGTH_LONG).show());
            }
        }).start();
    }

    private static String unquoteJs(String raw) {
        if (TextUtils.isEmpty(raw) || "null".equals(raw)) return "";
        try {
            Object v = new JSONTokener(raw).nextValue();
            return v != null ? String.valueOf(v) : "";
        } catch (Throwable ignored) {
            return raw;
        }
    }

    private static String readText(InputStream is) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = is.read(buf)) != -1) bos.write(buf, 0, n);
        return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }

    private static int dp(Context ctx, int v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }

    private interface AiCallback {
        void onDone(boolean ok, String text);
    }
}
