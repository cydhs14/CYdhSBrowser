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
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.ViewGroup;
import android.webkit.WebView;
import android.widget.Button;
import android.widget.CheckBox;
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
    private static final String KEY_API_KEY = "api_key";
    private static final String KEY_MAXTOK = "max_tokens";
    private static final String KEY_STRIP = "strip_stars";
    private static final String DEF_URL = "http://127.0.0.1:8080/v1/chat/completions";
    private static final String GEMINI_WEB_URL = "https://gemini.google.com/app";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    public static void showMenu(Activity act, WebView wv) {
        if (!isAlive(act)) return;
        SharedPreferences sp = act.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        String title = "AI " + modeBadge(sp) + " (" + hostLabel(sp.getString(KEY_URL, DEF_URL)) + ")";
        String[] items = {
                "📝 Ringkas Halaman Ini",
                "❓ Tanya AI tentang Halaman Ini",
                "🌐 Terjemahkan Teks Halaman ke ID",
                "✨ Salin Prompt & Buka Gemini Web (Tanpa Server/Key)",
                "🎬 Ekstrak Subtitle YouTube/Video → .srt",
                "✍ Ubah Teks Transkrip → File .srt (VN Editor)",
                "⚙ Pengaturan Endpoint, Model & API Key"
        };
        new AlertDialog.Builder(act)
                .setTitle(title)
                .setItems(items, (d, i) -> {
                    switch (i) {
                        case 0:
                            runPagePrompt(act, wv,
                                    "Ringkas halaman berikut dalam Bahasa Indonesia secara padat, jelas, dan poin-poin penting tanpa tanda bintang.",
                                    "Ringkasan AI", false);
                            break;
                        case 1:
                            showAskDialog(act, wv);
                            break;
                        case 2:
                            runPagePrompt(act, wv,
                                    "Terjemahkan isi utama halaman berikut ke Bahasa Indonesia yang natural dan rapi.",
                                    "Terjemahan AI", false);
                            break;
                        case 3:
                            runPagePrompt(act, wv,
                                    "Ringkas dan jelaskan poin terpenting dari halaman berikut dalam Bahasa Indonesia yang mudah dipahami:",
                                    "Gemini Web", true);
                            break;
                        case 4:
                            extractCaptionsToSrt(act, wv);
                            break;
                        case 5:
                            showManualSrtDialog(act);
                            break;
                        case 6:
                            showSettingsDialog(act, wv);
                            break;
                    }
                })
                .setNegativeButton("Tutup", null)
                .show();
    }

    private static void showAskDialog(Activity act, WebView wv) {
        if (!isAlive(act)) return;
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(Color.parseColor("#F8FAFC"));
        box.setPadding(dp(act, 14), dp(act, 10), dp(act, 14), dp(act, 8));

        EditText et = styledField(act, "Tanya apa saja soal isi halaman ini...", "");
        et.setMinLines(3);
        et.setGravity(Gravity.TOP | Gravity.START);
        box.addView(et);

        new AlertDialog.Builder(act)
                .setTitle("Tanya AI soal Halaman")
                .setView(box)
                .setPositiveButton("Kirim ke AI", (d, w) -> {
                    String q = et.getText() != null ? et.getText().toString().trim() : "";
                    if (!TextUtils.isEmpty(q)) {
                        runPagePrompt(act, wv,
                                "Jawab pertanyaan berikut dalam Bahasa Indonesia berdasarkan konteks halaman:\n" + q,
                                "Jawaban AI", false);
                    }
                })
                .setNeutralButton("Gemini Web", (d, w) -> {
                    String q = et.getText() != null ? et.getText().toString().trim() : "";
                    String task = TextUtils.isEmpty(q)
                            ? "Ringkas halaman berikut dalam Bahasa Indonesia:"
                            : "Jawab pertanyaan berikut dalam Bahasa Indonesia berdasarkan isi halaman:\n" + q;
                    runPagePrompt(act, wv, task, "Gemini Web", true);
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    private static void runPagePrompt(Activity act, WebView wv, String task, String title, boolean openGeminiWeb) {
        if (wv == null) {
            Toast.makeText(act, "WebView tidak tersedia", Toast.LENGTH_SHORT).show();
            return;
        }
        Toast.makeText(act, "Mengambil teks halaman...", Toast.LENGTH_SHORT).show();
        String js = "(function(){try{var el=document.querySelector('article,main,[role=\"main\"]')||document.body;"
                + "var t=(el&&el.innerText?el.innerText:'').replace(/\\s+/g,' ').trim().slice(0,11000);"
                + "return (document.title||'')+'\\nURL: '+(location.href||'')+'\\n\\n'+t;}catch(e){return '';}})();";
        wv.evaluateJavascript(js, raw -> {
            if (!isAlive(act)) return;
            String pageText = unquoteJs(raw).trim();
            if (TextUtils.isEmpty(pageText)) {
                Toast.makeText(act, "Teks halaman kosong", Toast.LENGTH_SHORT).show();
                return;
            }
            final String fullPrompt = task + "\n\n---\n" + pageText;
            if (openGeminiWeb) {
                copyAndOpenGeminiWeb(act, wv, fullPrompt);
                return;
            }
            SharedPreferences sp = act.getSharedPreferences(PREF, Context.MODE_PRIVATE);
            String badge = modeBadge(sp);
            Toast.makeText(act, "Mengirim ke server AI (" + badge + ")...", Toast.LENGTH_SHORT).show();
            callLocalLlama(act, "Kamu asisten ringkas dan akurat dalam Bahasa Indonesia.", fullPrompt,
                    (ok, text) -> showResultDialog(act, wv, title, text,
                            "ai_" + System.currentTimeMillis() + ".txt", !ok, fullPrompt));
        });
    }

    private static void copyAndOpenGeminiWeb(Activity act, WebView wv, String prompt) {
        ClipboardManager cm = (ClipboardManager) act.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("Prompt Halaman", prompt));
        }
        if (wv != null) {
            wv.loadUrl(GEMINI_WEB_URL);
            Toast.makeText(act, "Teks halaman disalin! Tinggal tempel (Paste) di Gemini Web.", Toast.LENGTH_LONG).show();
        } else {
            Toast.makeText(act, "Prompt disalin ke clipboard.", Toast.LENGTH_SHORT).show();
        }
    }

    private static void callLocalLlama(Context ctx, String sysPrompt, String userPrompt, AiCallback cb) {
        SharedPreferences sp = ctx.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
        String endpoint = normalizeEndpoint(sp.getString(KEY_URL, DEF_URL));
        String model = sp.getString(KEY_MODEL, "qwen").trim();
        if (TextUtils.isEmpty(model)) model = "qwen";
        String apiKey = sp.getString(KEY_API_KEY, "").trim();
        int maxTok = sp.getInt(KEY_MAXTOK, 1200);
        boolean stripStars = sp.getBoolean(KEY_STRIP, true);
        callAiEndpoint(endpoint, model, apiKey, maxTok, stripStars, sysPrompt, userPrompt, cb);
    }

    private static void callAiEndpoint(String endpointRaw, String modelRaw, String apiKeyRaw,
                                       int maxTok, boolean stripStars,
                                       String sysPrompt, String userPrompt, AiCallback cb) {
        final String endpoint = normalizeEndpoint(endpointRaw);
        final String model = TextUtils.isEmpty(modelRaw) ? "qwen" : modelRaw.trim();
        final String apiKey = apiKeyRaw == null ? "" : apiKeyRaw.trim();
        final int safeMaxTok = Math.max(128, Math.min(8192, maxTok));

        new Thread(() -> {
            HttpURLConnection conn = null;
            try {
                JSONObject body = new JSONObject();
                body.put("model", model);
                body.put("temperature", 0.3);
                body.put("max_tokens", safeMaxTok);
                body.put("stream", false);
                JSONArray msgs = new JSONArray();
                msgs.put(new JSONObject().put("role", "system").put("content", sysPrompt));
                msgs.put(new JSONObject().put("role", "user").put("content", userPrompt));
                body.put("messages", msgs);

                conn = (HttpURLConnection) new URL(endpoint).openConnection();
                conn.setRequestMethod("POST");
                conn.setConnectTimeout(6000);
                conn.setReadTimeout(90000);
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                if (!TextUtils.isEmpty(apiKey)) {
                    conn.setRequestProperty("Authorization", "Bearer " + apiKey);
                }
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(body.toString().getBytes(StandardCharsets.UTF_8));
                }
                int code = conn.getResponseCode();
                InputStream is = (code >= 400) ? conn.getErrorStream() : conn.getInputStream();
                String raw = "";
                if (is != null) {
                    try (InputStream closeable = is) {
                        raw = readText(closeable);
                    }
                }
                if (code < 200 || code >= 300) {
                    String snippet = raw.substring(0, Math.min(260, raw.length()));
                    throw new Exception("HTTP " + code + (snippet.isEmpty() ? "" : ": " + snippet));
                }
                JSONObject root = new JSONObject(raw);
                JSONArray choices = root.optJSONArray("choices");
                if (choices == null || choices.length() == 0) {
                    throw new Exception("Respons tidak memuat 'choices': " + raw.substring(0, Math.min(200, raw.length())));
                }
                JSONObject msgObj = choices.getJSONObject(0).optJSONObject("message");
                String out = msgObj != null ? msgObj.optString("content", "") : "";
                if (TextUtils.isEmpty(out)) {
                    throw new Exception("Jawaban AI kosong.");
                }
                if (stripStars) out = out.replace("*", "");
                final String finalOut = out.trim();
                MAIN.post(() -> cb.onDone(true, finalOut));
            } catch (Throwable e) {
                final String tip = TextUtils.isEmpty(apiKey)
                        ? "HP tanpa llama-server/Termux? Ketuk 'Gemini Web' untuk kirim otomatis gratis, atau isi API Key di Pengaturan AI."
                        : "Cek kembali Endpoint, nama Model, kuota/validitas API Key, dan koneksi internet.";
                final String msg = "Gagal menghubungi server AI (" + endpoint + ").\n\n"
                        + tip + "\n\nDetail: " + e.getMessage();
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
                + "if(ct&&ct.length){ct.forEach(function(c){var u=c.baseUrl||'';"
                + "if(u&&u.indexOf('fmt=')===-1)u+=(u.indexOf('?')===-1?'?':'&')+'fmt=json3';"
                + "if(u)tracks.push({label:(c.name&&c.name.simpleText)||c.languageCode||'sub',lang:c.languageCode||'',url:u,type:'json3'});});}"
                + "document.querySelectorAll('track[src]').forEach(function(tr){if(tr.src)tracks.push({label:tr.label||tr.srclang||'Track',lang:tr.srclang||'',url:tr.src,type:'vtt'});});"
                + "return JSON.stringify(tracks);}catch(e){return '[]';}})();";
        wv.evaluateJavascript(js, raw -> {
            if (!isAlive(act)) return;
            try {
                String json = unquoteJs(raw);
                JSONArray arr = new JSONArray(json);
                if (arr.length() == 0) {
                    Toast.makeText(act, "Subtitle tidak terdeteksi di halaman ini. Gunakan 'Ubah Teks Transkrip → .srt'.", Toast.LENGTH_LONG).show();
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
                                downloadAndConvertSubtitle(act, wv,
                                        picked.optString("url"),
                                        picked.optString("type"),
                                        picked.optString("lang", "sub"));
                            }
                        })
                        .setNegativeButton("Batal", null)
                        .show();
            } catch (Throwable e) {
                Toast.makeText(act, "Gagal membaca track subtitle: " + e.getMessage(), Toast.LENGTH_SHORT).show();
            }
        });
    }

    private static void downloadAndConvertSubtitle(Activity act, WebView wv, String url, String type, String lang) {
        Toast.makeText(act, "Mengunduh subtitle...", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(url).openConnection();
                conn.setConnectTimeout(10000);
                conn.setReadTimeout(20000);
                conn.setRequestProperty("User-Agent", "Mozilla/5.0");
                int code = conn.getResponseCode();
                if (code < 200 || code >= 300) {
                    throw new Exception("HTTP " + code + " (coba export cookie di chip CK jika video terbatas)");
                }
                String body;
                try (InputStream is = conn.getInputStream()) {
                    body = readText(is);
                }
                String srt = "json3".equals(type) ? json3ToSrt(body) : vttToSrt(body);
                if (TextUtils.isEmpty(srt)) throw new Exception("Format subtitle kosong");
                String safeLang = TextUtils.isEmpty(lang) ? "sub" : lang.replaceAll("[^a-zA-Z0-9_-]", "");
                String fn = "CYdhS_" + safeLang + "_" + System.currentTimeMillis() + ".srt";
                saveTextToDownloads(act, fn, "application/x-subrip", srt);
                MAIN.post(() -> showResultDialog(act, wv, "Subtitle .srt (" + fn + ")", srt, fn, false, null));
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
                if (parts.length >= 2) {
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
                        sb.append(idx++).append("\n").append(s1).append(" --> ").append(s2)
                                .append("\n").append(txt).append("\n\n");
                    }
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
        if (!isAlive(act)) return;
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(Color.parseColor("#F8FAFC"));
        box.setPadding(dp(act, 14), dp(act, 10), dp(act, 14), dp(act, 8));

        EditText et = styledField(act, "Tempel transkrip di sini (1 baris = 1 subtitle)...", "");
        et.setMinLines(6);
        et.setGravity(Gravity.TOP | Gravity.START);
        box.addView(et);

        new AlertDialog.Builder(act)
                .setTitle("Buat File .srt (VN Video Editor)")
                .setView(box)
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
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    private static void showSettingsDialog(Activity act, WebView wv) {
        if (!isAlive(act)) return;
        SharedPreferences sp = act.getSharedPreferences(PREF, Context.MODE_PRIVATE);

        ScrollView sv = new ScrollView(act);
        sv.setBackgroundColor(Color.parseColor("#F8FAFC"));

        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(act, 14), dp(act, 10), dp(act, 14), dp(act, 8));

        Button presetBtn = new Button(act);
        presetBtn.setText("⚡ Pilih Preset Provider (Lokal / LAN / Cloud API)");
        presetBtn.setAllCaps(false);
        presetBtn.setTextSize(12f);
        presetBtn.setTextColor(Color.WHITE);
        GradientDrawable pbg = new GradientDrawable();
        pbg.setColor(Color.parseColor("#0D9488"));
        pbg.setCornerRadius(dp(act, 10));
        presetBtn.setBackground(pbg);
        presetBtn.setPadding(dp(act, 10), dp(act, 8), dp(act, 10), dp(act, 8));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.setMargins(0, 0, 0, dp(act, 10));
        box.addView(presetBtn, blp);

        box.addView(fieldLabel(act, "Endpoint OpenAI-compatible"));
        EditText urlEt = styledField(act, DEF_URL, sp.getString(KEY_URL, DEF_URL));
        urlEt.setSingleLine(true);
        box.addView(urlEt);

        box.addView(fieldLabel(act, "Nama Model"));
        EditText modEt = styledField(act, "contoh: qwen", sp.getString(KEY_MODEL, "qwen"));
        modEt.setSingleLine(true);
        box.addView(modEt);

        box.addView(fieldLabel(act, "API Key (kosongkan jika pakai server lokal/LAN)"));
        EditText keyEt = styledField(act, "Opsional: Bearer API Key", sp.getString(KEY_API_KEY, ""));
        keyEt.setSingleLine(true);
        keyEt.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        box.addView(keyEt);

        CheckBox showKeyCb = new CheckBox(act);
        showKeyCb.setText("Tampilkan API Key");
        showKeyCb.setTextColor(Color.parseColor("#334155"));
        showKeyCb.setTextSize(12f);
        showKeyCb.setOnCheckedChangeListener((btn, checked) -> {
            int pos = keyEt.getSelectionEnd();
            keyEt.setInputType(checked
                    ? (InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD)
                    : (InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD));
            int len = keyEt.getText() != null ? keyEt.getText().length() : 0;
            if (pos >= 0) keyEt.setSelection(Math.min(pos, len));
        });
        box.addView(showKeyCb);

        box.addView(fieldLabel(act, "max_tokens (128 – 8192)"));
        EditText tokEt = styledField(act, "1200", String.valueOf(sp.getInt(KEY_MAXTOK, 1200)));
        tokEt.setSingleLine(true);
        tokEt.setInputType(InputType.TYPE_CLASS_NUMBER);
        box.addView(tokEt);

        CheckBox stripCb = new CheckBox(act);
        stripCb.setText("Bersihkan tanda bintang (*) pada jawaban AI");
        stripCb.setTextColor(Color.parseColor("#334155"));
        stripCb.setTextSize(12f);
        stripCb.setChecked(sp.getBoolean(KEY_STRIP, true));
        box.addView(stripCb);

        TextView note = new TextView(act);
        note.setText("Catatan: API Key disimpan lokal di perangkat ini. Kalau tidak punya server/key, pakai opsi 'Gemini Web' di menu AI (gratis & +0 MB APK).");
        note.setTextColor(Color.parseColor("#64748B"));
        note.setTextSize(11f);
        note.setPadding(0, dp(act, 6), 0, dp(act, 2));
        box.addView(note);

        presetBtn.setOnClickListener(v -> {
            String[] labels = {
                    "Local llama-server (Termux • 127.0.0.1:8080)",
                    "Ollama Lokal (127.0.0.1:11434)",
                    "Server LAN HP/PC Lain (192.168.1.10:8080)",
                    "Google Gemini (OpenAI-Compat + API Key)",
                    "Cloud OpenAI-Compatible Lain (Isi Manual)"
            };
            new AlertDialog.Builder(act)
                    .setTitle("Pilih Preset Provider")
                    .setItems(labels, (d, idx) -> {
                        if (idx == 0) {
                            urlEt.setText(DEF_URL);
                            modEt.setText("qwen");
                            keyEt.setText("");
                        } else if (idx == 1) {
                            urlEt.setText("http://127.0.0.1:11434/v1/chat/completions");
                            modEt.setText("qwen");
                            keyEt.setText("");
                        } else if (idx == 2) {
                            urlEt.setText("http://192.168.1.10:8080/v1/chat/completions");
                            modEt.setText("qwen");
                            keyEt.setText("");
                            Toast.makeText(act, "Ganti 192.168.1.10 dengan IP HP/PC server kamu.", Toast.LENGTH_LONG).show();
                        } else if (idx == 3) {
                            urlEt.setText("https://generativelanguage.googleapis.com/v1beta/openai/chat/completions");
                            modEt.setText("");
                            modEt.setHint("Isi ID model Gemini aktif (cek Google AI Studio)");
                            keyEt.setHint("Tempel API Key Google AI Studio");
                            Toast.makeText(act, "Isi nama model Gemini aktif + API Key kamu.", Toast.LENGTH_LONG).show();
                        } else {
                            urlEt.setText("");
                            urlEt.setHint("https://domain-api/v1/chat/completions");
                            modEt.setText("");
                            modEt.setHint("Isi nama model provider");
                            keyEt.setHint("Tempel Bearer API Key");
                        }
                    })
                    .setNegativeButton("Batal", null)
                    .show();
        });

        sv.addView(box);

        new AlertDialog.Builder(act)
                .setTitle("⚙ Pengaturan AI & API Key")
                .setView(sv)
                .setPositiveButton("Simpan", (d, w) -> {
                    String rawUrl = urlEt.getText() != null ? urlEt.getText().toString().trim() : "";
                    String normUrl = normalizeEndpoint(rawUrl);
                    String model = modEt.getText() != null ? modEt.getText().toString().trim() : "qwen";
                    if (TextUtils.isEmpty(model)) model = "qwen";
                    String key = keyEt.getText() != null ? keyEt.getText().toString().trim() : "";
                    int mt = 1200;
                    try {
                        mt = Math.max(128, Math.min(8192, Integer.parseInt(tokEt.getText().toString().trim())));
                    } catch (Throwable ignored) {}
                    sp.edit()
                            .putString(KEY_URL, normUrl)
                            .putString(KEY_MODEL, model)
                            .putString(KEY_API_KEY, key)
                            .putInt(KEY_MAXTOK, mt)
                            .putBoolean(KEY_STRIP, stripCb.isChecked())
                            .apply();
                    Toast.makeText(act, "Pengaturan AI disimpan (" + modeBadge(sp) + ")", Toast.LENGTH_SHORT).show();
                })
                .setNeutralButton("Tes Koneksi", (d, w) -> {
                    String testUrl = urlEt.getText() != null ? urlEt.getText().toString().trim() : DEF_URL;
                    String testMod = modEt.getText() != null ? modEt.getText().toString().trim() : "qwen";
                    String testKey = keyEt.getText() != null ? keyEt.getText().toString().trim() : "";
                    int testMt = 128;
                    Toast.makeText(act, "Mengetes koneksi...", Toast.LENGTH_SHORT).show();
                    callAiEndpoint(testUrl, testMod, testKey, testMt, stripCb.isChecked(),
                            "Jawab singkat.", "Balas persis: Koneksi AI OK.",
                            (ok, msg) -> showResultDialog(act, wv, ok ? "Koneksi AI OK" : "Tes Gagal", msg,
                                    null, !ok, "Halo, ini tes koneksi dari CYdhSBrowser."));
                })
                .setNegativeButton("Tutup", null)
                .show();
    }

    private static void showResultDialog(Activity act, WebView wv, String title, String text,
                                         String saveFileName, boolean isError, String retryPrompt) {
        if (!isAlive(act)) return;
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
                .setView(sv);

        if (isError && !TextUtils.isEmpty(retryPrompt)) {
            b.setPositiveButton("Salin & Gemini Web", (d, w) -> copyAndOpenGeminiWeb(act, wv, retryPrompt));
            b.setNeutralButton("Atur AI / Key", (d, w) -> showSettingsDialog(act, wv));
            b.setNegativeButton("Tutup", null);
        } else {
            b.setPositiveButton("Salin", (d, w) -> {
                ClipboardManager cm = (ClipboardManager) act.getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) cm.setPrimaryClip(ClipData.newPlainText(title, text));
                Toast.makeText(act, "Disalin!", Toast.LENGTH_SHORT).show();
            });
            if (!TextUtils.isEmpty(saveFileName)) {
                b.setNeutralButton("Simpan File", (d, w) -> {
                    String mime = saveFileName.endsWith(".srt") ? "application/x-subrip" : "text/plain";
                    saveTextToDownloads(act, saveFileName, mime, text);
                });
            }
            b.setNegativeButton("Tutup", null);
        }
        b.show();
    }

    private static void saveTextToDownloads(Context ctx, String name, String mime, String text) {
        final Context appCtx = ctx.getApplicationContext();
        new Thread(() -> {
            try {
                byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
                if (Build.VERSION.SDK_INT >= 29) {
                    ContentValues cv = new ContentValues();
                    cv.put(MediaStore.Downloads.DISPLAY_NAME, name);
                    cv.put(MediaStore.Downloads.MIME_TYPE, mime);
                    cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/CYdhSBrowser");
                    ContentResolver cr = appCtx.getContentResolver();
                    Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                    if (uri == null) throw new Exception("MediaStore gagal membuat file");
                    try (OutputStream os = cr.openOutputStream(uri)) {
                        if (os == null) throw new Exception("Stream file kosong");
                        os.write(bytes);
                    }
                } else {
                    File d = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "CYdhSBrowser");
                    if (!d.exists() && !d.mkdirs()) throw new Exception("Gagal membuat folder CYdhSBrowser");
                    try (FileOutputStream fos = new FileOutputStream(new File(d, name))) {
                        fos.write(bytes);
                    }
                }
                MAIN.post(() -> Toast.makeText(appCtx, "Tersimpan: Download/CYdhSBrowser/" + name, Toast.LENGTH_LONG).show());
            } catch (Throwable e) {
                MAIN.post(() -> Toast.makeText(appCtx, "Gagal simpan: " + e.getMessage(), Toast.LENGTH_LONG).show());
            }
        }).start();
    }

    private static String normalizeEndpoint(String raw) {
        String u = raw == null ? "" : raw.trim();
        if (u.isEmpty()) return DEF_URL;
        while (u.endsWith("/")) u = u.substring(0, u.length() - 1);
        if (!u.startsWith("http://") && !u.startsWith("https://")) {
            boolean isLocal = u.startsWith("127.") || u.startsWith("localhost")
                    || u.startsWith("192.168.") || u.startsWith("10.") || u.startsWith("172.");
            u = (isLocal ? "http://" : "https://") + u;
        }
        if (!u.contains("/chat/completions")) {
            if (u.endsWith("/v1") || u.endsWith("/openai")) u = u + "/chat/completions";
            else u = u + "/v1/chat/completions";
        }
        return u;
    }

    private static String modeBadge(SharedPreferences sp) {
        String key = sp.getString(KEY_API_KEY, "").trim();
        String ep = sp.getString(KEY_URL, DEF_URL).toLowerCase(Locale.ROOT);
        if (!TextUtils.isEmpty(key)) return "Cloud/API";
        if (ep.contains("127.0.0.1") || ep.contains("localhost")) return "Lokal";
        return "LAN";
    }

    private static String hostLabel(String ep) {
        try {
            String h = Uri.parse(normalizeEndpoint(ep)).getHost();
            return TextUtils.isEmpty(h) ? "local" : h;
        } catch (Throwable ignored) {
            return "local";
        }
    }

    private static EditText styledField(Context ctx, String hint, String value) {
        EditText et = new EditText(ctx);
        et.setHint(hint);
        et.setText(value);
        et.setTextColor(Color.parseColor("#0F172A"));
        et.setHintTextColor(Color.parseColor("#64748B"));
        et.setTextSize(13f);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.WHITE);
        bg.setCornerRadius(dp(ctx, 8));
        bg.setStroke(2, Color.parseColor("#CBD5E1"));
        et.setBackground(bg);
        et.setPadding(dp(ctx, 10), dp(ctx, 8), dp(ctx, 10), dp(ctx, 8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(ctx, 2), 0, dp(ctx, 8));
        et.setLayoutParams(lp);
        return et;
    }

    private static TextView fieldLabel(Context ctx, String label) {
        TextView tv = new TextView(ctx);
        tv.setText(label);
        tv.setTextColor(Color.parseColor("#0F172A"));
        tv.setTypeface(null, Typeface.BOLD);
        tv.setTextSize(11.5f);
        return tv;
    }

    private static boolean isAlive(Activity act) {
        if (act == null || act.isFinishing()) return false;
        if (Build.VERSION.SDK_INT >= 17 && act.isDestroyed()) return false;
        return true;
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
