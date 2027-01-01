package com.cydhs.browser;

import android.annotation.TargetApi;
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
import android.print.PrintAttributes;
import android.print.PrintDocumentAdapter;
import android.print.PrintManager;
import android.provider.MediaStore;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.text.InputType;
import android.text.TextUtils;
import android.util.Base64;
import android.view.Gravity;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.WebView;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.Locale;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

public class BrowserProPackV5 {

    private static final String PREF_SITES = "cydhs_site_prefs_v5";
    private static final String PREF_VAULT = "cydhs_vault_v5";
    private static final String KEY_VAULT_DATA = "enc_entries";
    private static final String KS_ALIAS = "cydhs_vault_aes_v1";

    public static void init(Context ctx) {
        ExtensionManager.init(ctx);
    }

    public static String buildConsoleHookJs() {
        return "if(!window.__cydhs_con){window.__cydhs_con=1;window.__cydhs_logs=[];"
                + "var _push=function(lv,args){try{var t=Array.prototype.map.call(args,function(a){try{return typeof a==='object'?JSON.stringify(a):String(a);}catch(e){return String(a);}}).join(' ');"
                + "window.__cydhs_logs.push('['+lv+'] '+t.slice(0,500));if(window.__cydhs_logs.length>120)window.__cydhs_logs.shift();}catch(e){}};"
                + "['log','warn','error','info'].forEach(function(lv){var orig=console[lv];console[lv]=function(){_push(lv.toUpperCase(),arguments);if(orig)return orig.apply(console,arguments);};});"
                + "window.addEventListener('error',function(e){_push('ERR',[e.message+' @'+(e.lineno||0)]);});"
                + "window.addEventListener('unhandledrejection',function(e){_push('REJ',[e.reason]);});"
                + "document.addEventListener('click',function(e){try{var a=e.target&&e.target.closest&&e.target.closest('a[href]');"
                + "if(a&&/\\.user\\.js(\\?|$)/i.test(a.href)&&window.CYdhSExt&&CYdhSExt.promptInstallUserscript){"
                + "e.preventDefault();CYdhSExt.promptInstallUserscript(a.href);}}catch(x){}},true);}";
    }

    private static String hostOf(String url) {
        if (TextUtils.isEmpty(url)) return "";
        try {
            String h = Uri.parse(url).getHost();
            return h == null ? "" : h.toLowerCase(Locale.ROOT);
        } catch (Throwable ignored) {
            return "";
        }
    }

    public static void applyPerSiteBeforeLoad(Context ctx, WebView webView, String url) {
        if (ctx == null || webView == null) return;
        String host = hostOf(url);
        SharedPreferences sp = ctx.getSharedPreferences(PREF_SITES, Context.MODE_PRIVATE);
        boolean jsOff = !TextUtils.isEmpty(host) && sp.getBoolean("js_off:" + host, false);
        webView.getSettings().setJavaScriptEnabled(!jsOff);
    }

    public static void applyPerSiteAfterLoad(Context ctx, WebView webView, String url) {
        if (ctx == null || webView == null) return;
        String host = hostOf(url);
        if (TextUtils.isEmpty(host)) return;
        SharedPreferences sp = ctx.getSharedPreferences(PREF_SITES, Context.MODE_PRIVATE);
        if (sp.getBoolean("dark:" + host, false)) {
            webView.evaluateJavascript(
                    "(function(){if(!document.getElementById('__cydhs_dark')){var s=document.createElement('style');s.id='__cydhs_dark';"
                            + "s.textContent='html{filter:invert(0.92) hue-rotate(180deg)!important;background:#111!important;}img,video,picture,svg{filter:invert(1) hue-rotate(180deg)!important;}';"
                            + "(document.head||document.documentElement).appendChild(s);}})();", null);
        }
    }

    public static void showTranslateDialog(Activity activity, WebView webView) {
        if (webView == null) return;
        final String cur = webView.getUrl() != null ? webView.getUrl() : "";
        if (!cur.startsWith("http://") && !cur.startsWith("https://")) {
            Toast.makeText(activity, "Buka halaman web dulu untuk diterjemahkan", Toast.LENGTH_SHORT).show();
            return;
        }
        String originalUrl = cur;
        try {
            Uri u = Uri.parse(cur);
            if (u.getHost() != null && u.getHost().contains("translate.google")) {
                String orig = u.getQueryParameter("u");
                if (!TextUtils.isEmpty(orig)) originalUrl = orig;
            }
        } catch (Throwable ignored) {}
        final String srcUrl = originalUrl;
        final String[] labels = new String[]{
                "Bahasa Indonesia (ID)", "English (EN)", "Jepang (JA)",
                "Korea (KO)", "Mandarin (ZH-CN)", "Arab (AR)",
                "Bahasa Sunda (SU)", "Bahasa Jawa (JW)", "↩ Kembali ke Asli"
        };
        final String[] codes = new String[]{"id", "en", "ja", "ko", "zh-CN", "ar", "su", "jw", "orig"};

        new AlertDialog.Builder(activity)
                .setTitle("🌐 Terjemahkan Halaman")
                .setItems(labels, (d, i) -> {
                    if ("orig".equals(codes[i])) {
                        webView.loadUrl(srcUrl);
                    } else {
                        String tr = "https://translate.google.com/translate?sl=auto&tl="
                                + codes[i] + "&u=" + Uri.encode(srcUrl);
                        webView.loadUrl(tr);
                    }
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    public static void showSiteSettings(Activity activity, WebView webView) {
        if (webView == null) return;
        String url = webView.getUrl() != null ? webView.getUrl() : "";
        String host = hostOf(url);
        if (TextUtils.isEmpty(host)) {
            Toast.makeText(activity, "Tidak ada situs aktif", Toast.LENGTH_SHORT).show();
            return;
        }
        SharedPreferences sp = activity.getSharedPreferences(PREF_SITES, Context.MODE_PRIVATE);
        boolean jsOff = sp.getBoolean("js_off:" + host, false);
        boolean darkOn = sp.getBoolean("dark:" + host, false);

        String[] items = new String[]{
                "JavaScript di " + host + ": " + (jsOff ? "OFF (Diblokir)" : "ON"),
                "Auto Dark Mode di " + host + ": " + (darkOn ? "ON" : "OFF"),
                "🧹 Hapus Cookie & LocalStorage Situs Ini Saja",
                "📄 Export / Print ke PDF",
                "🧩 Kelola Ekstensi Aktif (" + ExtensionManager.getActiveCount() + ")"
        };

        new AlertDialog.Builder(activity)
                .setTitle("⚙ Pengaturan Situs: " + host)
                .setItems(items, (d, i) -> {
                    switch (i) {
                        case 0:
                            sp.edit().putBoolean("js_off:" + host, !jsOff).apply();
                            webView.getSettings().setJavaScriptEnabled(jsOff);
                            webView.reload();
                            Toast.makeText(activity, "JavaScript " + host + ": " + (jsOff ? "ON" : "OFF"), Toast.LENGTH_SHORT).show();
                            break;
                        case 1:
                            sp.edit().putBoolean("dark:" + host, !darkOn).apply();
                            webView.reload();
                            break;
                        case 2:
                            clearCurrentSiteData(activity, webView, url, host);
                            break;
                        case 3:
                            exportPdf(activity, webView);
                            break;
                        case 4:
                            ExtensionManager.showManagerDialog(activity, webView);
                            break;
                    }
                })
                .setNegativeButton("Tutup", null)
                .show();
    }

    private static void clearCurrentSiteData(Activity act, WebView wv, String url, String host) {
        try {
            CookieManager cm = CookieManager.getInstance();
            String raw = cm.getCookie(url);
            if (!TextUtils.isEmpty(raw)) {
                String origin = "https://" + host;
                for (String pair : raw.split(";")) {
                    int eq = pair.indexOf('=');
                    if (eq <= 0) continue;
                    String k = pair.substring(0, eq).trim();
                    cm.setCookie(origin, k + "=; Max-Age=0; path=/");
                    cm.setCookie(origin, k + "=; Max-Age=0; path=/; domain=." + host);
                }
                cm.flush();
            }
        } catch (Throwable ignored) {}
        wv.evaluateJavascript("(function(){try{localStorage.clear();sessionStorage.clear();"
                + "if(window.caches)caches.keys().then(function(ks){ks.forEach(function(k){caches.delete(k);});});}catch(e){}})();", null);
        Toast.makeText(act, "Data situs " + host + " dibersihkan", Toast.LENGTH_SHORT).show();
        wv.reload();
    }

    public static void exportPdf(Activity activity, WebView webView) {
        if (webView == null) return;
        try {
            PrintManager pm = (PrintManager) activity.getSystemService(Context.PRINT_SERVICE);
            if (pm == null) throw new Exception("PrintManager tidak tersedia");
            String title = webView.getTitle();
            if (TextUtils.isEmpty(title)) title = "CYdhS_Page";
            String job = title.replaceAll("[\\\\/:*?\"<>|]", "_");
            if (job.length() > 40) job = job.substring(0, 40);
            PrintDocumentAdapter adapter = webView.createPrintDocumentAdapter(job);
            pm.print(job, adapter, new PrintAttributes.Builder().build());
        } catch (Throwable e) {
            Toast.makeText(activity, "Export PDF gagal: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    public static void showDevTools(Activity activity, WebView webView) {
        if (webView == null) return;
        String[] items = new String[]{
                "🖥 Console & Error Log",
                "⚡ Jalankan JavaScript (REPL)",
                "🍪 Inspektor Cookies & LocalStorage",
                "📄 Lihat / Simpan DOM HTML",
                "ℹ Info Halaman & Diagnostik"
        };
        new AlertDialog.Builder(activity)
                .setTitle("🛠 Mini DevTools v5.0")
                .setItems(items, (d, i) -> {
                    switch (i) {
                        case 0:
                            evalAndShow(activity, webView, "Log Console",
                                    "(function(){var l=window.__cydhs_logs||[];return l.length?l.join('\\n'):'(Belum ada console log / error)';})()", false);
                            break;
                        case 1:
                            showJsRepl(activity, webView);
                            break;
                        case 2:
                            String ck = CookieManager.getInstance().getCookie(webView.getUrl() != null ? webView.getUrl() : "");
                            String ckSafe = TextUtils.isEmpty(ck) ? "(kosong)" : ck;
                            webView.evaluateJavascript(
                                    "(function(){try{var o=[];for(var i=0;i<localStorage.length;i++){var k=localStorage.key(i);o.push(k+' = '+String(localStorage.getItem(k)).slice(0,120));}return o.length?o.join('\\n'):'(kosong)';}catch(e){return 'ERR: '+e.message;}})();",
                                    raw -> showMonoDialog(activity, "Cookies & LocalStorage",
                                            "=== COOKIES ===\n" + ckSafe + "\n\n=== LOCAL STORAGE ===\n" + unquoteJs(raw), false));
                            break;
                        case 3:
                            evalAndShow(activity, webView, "DOM HTML",
                                    "(function(){return String(document.documentElement?document.documentElement.outerHTML:'').slice(0,120000);})()", true);
                            break;
                        case 4:
                            evalAndShow(activity, webView, "Info Halaman",
                                    "(function(){return 'URL: '+location.href+'\\nTitle: '+document.title+'\\nUA: '+navigator.userAgent"
                                            + "+'\\nViewport: '+window.innerWidth+'x'+window.innerHeight"
                                            + "+'\\nvideo='+(document.querySelectorAll('video').length)"
                                            + "+' img='+(document.querySelectorAll('img').length)"
                                            + "+' script='+(document.querySelectorAll('script').length)"
                                            + "+' form='+(document.querySelectorAll('form').length)"
                                            + "+'\\nAdBlock terblokir: " + BrowserPowerPack.getBlockedCount() + "'"
                                            + "+'\\nEkstensi aktif: " + ExtensionManager.getActiveCount() + "';})()", false);
                            break;
                    }
                })
                .setNegativeButton("Tutup", null)
                .show();
    }

    private static void showJsRepl(Activity act, WebView wv) {
        EditText et = new EditText(act);
        et.setHint("contoh: document.title  atau  location.href");
        et.setTextColor(Color.parseColor("#0F172A"));
        et.setHintTextColor(Color.parseColor("#64748B"));
        et.setTypeface(Typeface.MONOSPACE);
        et.setTextSize(12.5f);
        et.setMinLines(4);
        et.setGravity(Gravity.TOP | Gravity.START);
        et.setPadding(dp(act, 12), dp(act, 10), dp(act, 12), dp(act, 10));
        new AlertDialog.Builder(act)
                .setTitle("⚡ Jalankan JavaScript")
                .setView(et)
                .setPositiveButton("Eksekusi", (d, w) -> {
                    String code = et.getText() != null ? et.getText().toString() : "";
                    if (TextUtils.isEmpty(code.trim())) return;
                    evalAndShow(act, wv, "Hasil JS", code, false);
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    private static void evalAndShow(Activity act, WebView wv, String title, String js, boolean allowSave) {
        wv.evaluateJavascript(js, raw -> showMonoDialog(act, title, unquoteJs(raw), allowSave));
    }

    private static void showMonoDialog(Activity act, String title, String content, boolean allowSave) {
        ScrollView sv = new ScrollView(act);
        TextView tv = new TextView(act);
        tv.setText(content);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setTextSize(11.5f);
        tv.setTextColor(Color.parseColor("#0F172A"));
        tv.setBackgroundColor(Color.parseColor("#F8FAFC"));
        tv.setTextIsSelectable(true);
        tv.setPadding(dp(act, 12), dp(act, 12), dp(act, 12), dp(act, 12));
        sv.addView(tv);
        AlertDialog.Builder b = new AlertDialog.Builder(act)
                .setTitle(title)
                .setView(sv)
                .setPositiveButton("Salin", (d, w) -> copy(act, title, content))
                .setNegativeButton("Tutup", null);
        if (allowSave) {
            b.setNeutralButton("Simpan .html", (d, w) -> saveTextDownload(act, "dom_" + System.currentTimeMillis() + ".html", "text/html", content));
        }
        b.show();
    }

    public static void showVaultDialog(Activity activity, WebView webView) {
        if (Build.VERSION.SDK_INT < 23) {
            Toast.makeText(activity, "Vault terenkripsi butuh Android 6.0+", Toast.LENGTH_SHORT).show();
            return;
        }
        JSONArray entries = loadVault(activity);
        String[] labels = new String[entries.length() + 1];
        labels[0] = "➕ Tambah Akun / Catatan Rahasia";
        for (int i = 0; i < entries.length(); i++) {
            JSONObject o = entries.optJSONObject(i);
            labels[i + 1] = "🔐 " + (o != null ? o.optString("label", "Akun") : "Akun")
                    + " (" + (o != null ? o.optString("user", "") : "") + ")";
        }
        new AlertDialog.Builder(activity)
                .setTitle("🔐 Vault Autofill (AES-256-GCM)")
                .setItems(labels, (d, idx) -> {
                    if (idx == 0) {
                        showAddVaultDialog(activity, webView);
                    } else {
                        JSONObject o = entries.optJSONObject(idx - 1);
                        if (o != null) showVaultEntryActions(activity, webView, entries, idx - 1, o);
                    }
                })
                .setNegativeButton("Tutup", null)
                .show();
    }

    private static void showAddVaultDialog(Activity act, WebView wv) {
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(act, 14), dp(act, 8), dp(act, 14), dp(act, 4));
        String curHost = wv != null ? hostOf(wv.getUrl()) : "";

        EditText lblEt = input(act, "Label / Situs (misal: github.com)", curHost, false);
        EditText usrEt = input(act, "Username / Email", "", false);
        EditText pwdEt = input(act, "Password / Token", "", true);
        EditText noteEt = input(act, "Catatan opsional", "", false);
        box.addView(lblEt);
        box.addView(usrEt);
        box.addView(pwdEt);
        box.addView(noteEt);

        new AlertDialog.Builder(act)
                .setTitle("Tambah ke Vault")
                .setView(box)
                .setPositiveButton("Simpan", (d, w) -> {
                    try {
                        JSONArray arr = loadVault(act);
                        JSONObject o = new JSONObject();
                        o.put("label", str(lblEt));
                        o.put("user", str(usrEt));
                        o.put("pass", str(pwdEt));
                        o.put("note", str(noteEt));
                        arr.put(o);
                        saveVault(act, arr);
                        Toast.makeText(act, "Tersimpan terenkripsi di Android Keystore", Toast.LENGTH_SHORT).show();
                    } catch (Throwable e) {
                        Toast.makeText(act, "Gagal simpan Vault: " + e.getMessage(), Toast.LENGTH_LONG).show();
                    }
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    private static void showVaultEntryActions(Activity act, WebView wv, JSONArray all, int index, JSONObject o) {
        String label = o.optString("label", "Akun");
        String user = o.optString("user", "");
        String pass = o.optString("pass", "");
        String note = o.optString("note", "");
        String[] actions = new String[]{
                "⚡ Autofill ke Form Halaman Aktif",
                "📋 Salin Username (" + user + ")",
                "🔑 Salin Password",
                "👁 Lihat Detail",
                "🗑 Hapus Entri"
        };
        new AlertDialog.Builder(act)
                .setTitle(label)
                .setItems(actions, (d, i) -> {
                    switch (i) {
                        case 0:
                            if (wv == null) return;
                            String js = "(function(){try{"
                                    + "var _set=function(el,val){if(!el)return;var s=Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype,'value').set;"
                                    + "if(s)s.call(el,val);else el.value=val;el.dispatchEvent(new Event('input',{bubbles:true}));el.dispatchEvent(new Event('change',{bubbles:true}));};"
                                    + "var pw=document.querySelector('input[type=\"password\"]');"
                                    + "var us=document.querySelector('input[type=\"email\"],input[name*=\"user\" i],input[name*=\"email\" i],input[autocomplete=\"username\"],input[type=\"text\"]');"
                                    + "if(us)_set(us," + JSONObject.quote(user) + ");if(pw)_set(pw," + JSONObject.quote(pass) + ");"
                                    + "return (us?'user ok ':'no user ')+(pw?'pass ok':'no pass');}catch(e){return 'ERR:'+e.message;}})();";
                            wv.evaluateJavascript(js, r -> Toast.makeText(act, "Autofill: " + unquoteJs(r), Toast.LENGTH_SHORT).show());
                            break;
                        case 1: copy(act, "Username", user); break;
                        case 2: copy(act, "Password", pass); break;
                        case 3:
                            showMonoDialog(act, label, "Label: " + label + "\nUser: " + user + "\nPass: " + pass + "\nNote: " + note, false);
                            break;
                        case 4:
                            JSONArray next = new JSONArray();
                            for (int j = 0; j < all.length(); j++) if (j != index) next.put(all.opt(j));
                            saveVault(act, next);
                            Toast.makeText(act, "Entri dihapus", Toast.LENGTH_SHORT).show();
                            break;
                    }
                })
                .setNegativeButton("Tutup", null)
                .show();
    }

    private static JSONArray loadVault(Context ctx) {
        if (Build.VERSION.SDK_INT < 23) return new JSONArray();
        try {
            String enc = ctx.getSharedPreferences(PREF_VAULT, Context.MODE_PRIVATE).getString(KEY_VAULT_DATA, "");
            if (TextUtils.isEmpty(enc)) return new JSONArray();
            String plain = decryptAes(enc);
            return new JSONArray(plain);
        } catch (Throwable ignored) {
            return new JSONArray();
        }
    }

    private static void saveVault(Context ctx, JSONArray arr) {
        if (Build.VERSION.SDK_INT < 23) return;
        try {
            String enc = encryptAes(arr.toString());
            ctx.getSharedPreferences(PREF_VAULT, Context.MODE_PRIVATE).edit().putString(KEY_VAULT_DATA, enc).apply();
        } catch (Throwable e) {
            Toast.makeText(ctx, "Enkripsi gagal: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    @TargetApi(23)
    private static SecretKey getOrCreateKey() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (!ks.containsAlias(KS_ALIAS)) {
            KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
            kg.init(new KeyGenParameterSpec.Builder(KS_ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build());
            kg.generateKey();
        }
        return (SecretKey) ks.getKey(KS_ALIAS, null);
    }

    @TargetApi(23)
    private static String encryptAes(String plain) throws Exception {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, getOrCreateKey());
        byte[] iv = c.getIV();
        byte[] enc = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
        return Base64.encodeToString(iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(enc, Base64.NO_WRAP);
    }

    @TargetApi(23)
    private static String decryptAes(String packed) throws Exception {
        String[] parts = packed.split(":");
        if (parts.length != 2) return "[]";
        byte[] iv = Base64.decode(parts[0], Base64.NO_WRAP);
        byte[] enc = Base64.decode(parts[1], Base64.NO_WRAP);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, getOrCreateKey(), new GCMParameterSpec(128, iv));
        return new String(c.doFinal(enc), StandardCharsets.UTF_8);
    }

    private static void saveTextDownload(Context ctx, String name, String mime, String text) {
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
                if (ctx instanceof Activity) {
                    ((Activity) ctx).runOnUiThread(() -> Toast.makeText(ctx, "Tersimpan: Download/CYdhSBrowser/" + name, Toast.LENGTH_LONG).show());
                }
            } catch (Throwable e) {
                if (ctx instanceof Activity) {
                    ((Activity) ctx).runOnUiThread(() -> Toast.makeText(ctx, "Gagal simpan: " + e.getMessage(), Toast.LENGTH_LONG).show());
                }
            }
        }).start();
    }

    private static String unquoteJs(String raw) {
        if (TextUtils.isEmpty(raw) || "null".equals(raw)) return "(null)";
        try {
            Object v = new JSONTokener(raw).nextValue();
            return v != null ? String.valueOf(v) : raw;
        } catch (Throwable ignored) {
            return raw;
        }
    }

    private static void copy(Context ctx, String label, String txt) {
        try {
            ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText(label, txt));
            Toast.makeText(ctx, label + " disalin", Toast.LENGTH_SHORT).show();
        } catch (Throwable ignored) {}
    }

    private static EditText input(Context ctx, String hint, String def, boolean secret) {
        EditText et = new EditText(ctx);
        et.setHint(hint);
        et.setText(def);
        et.setHintTextColor(Color.parseColor("#64748B"));
        et.setTextColor(Color.parseColor("#0F172A"));
        et.setSingleLine(true);
        if (secret) et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        return et;
    }

    private static String str(EditText et) {
        return et.getText() != null ? et.getText().toString().trim() : "";
    }

    private static int dp(Context ctx, int v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }
}
