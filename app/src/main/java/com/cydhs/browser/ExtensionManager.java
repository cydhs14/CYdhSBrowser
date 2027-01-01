package com.cydhs.browser;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.ViewGroup;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.lang.ref.WeakReference;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public class ExtensionManager {

    public static final int REQ_PICK_EXT = 5052;
    private static final String DIR_EXT = "cydhs_extensions";
    private static final String FILE_REGISTRY = "registry.json";
    private static final int MAX_ZIP_BYTES = 50 * 1024 * 1024;
    private static final int MAX_ZIP_ENTRIES = 2000;
    private static final int MAX_XHR_BYTES = 2 * 1024 * 1024;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Object LOCK = new Object();
    private static final List<ExtRecord> REGISTRY = new ArrayList<>();
    private static final Map<WebView, Boolean> ATTACHED = new WeakHashMap<>();
    private static volatile boolean initialized = false;
    private static WeakReference<Activity> activeActivityRef = new WeakReference<>(null);
    private static WeakReference<WebView> activeWebViewRef = new WeakReference<>(null);

    public static class ContentRule {
        public List<String> matches = new ArrayList<>();
        public List<String> excludes = new ArrayList<>();
        public List<String> jsFiles = new ArrayList<>();
        public List<String> cssFiles = new ArrayList<>();
        public String runAt = "document_end";
    }

    public static class ExtRecord {
        public String id;
        public String name;
        public String version;
        public String description;
        public String sourceType; // builtin | crx | xpi | zip | userscript
        public boolean enabled;
        public boolean builtIn;
        public String manifestRoot = "";
        public int manifestVersion = 0;
        public String compatLevel = "PENUH";
        public String compatNotes = "";
        public List<ContentRule> rules = new ArrayList<>();

        JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("id", id);
                o.put("name", name);
                o.put("version", version);
                o.put("description", description);
                o.put("sourceType", sourceType);
                o.put("enabled", enabled);
                o.put("builtIn", builtIn);
                o.put("manifestRoot", manifestRoot);
                o.put("manifestVersion", manifestVersion);
                o.put("compatLevel", compatLevel);
                o.put("compatNotes", compatNotes);
                JSONArray rArr = new JSONArray();
                for (ContentRule r : rules) {
                    JSONObject ro = new JSONObject();
                    ro.put("matches", new JSONArray(r.matches));
                    ro.put("excludes", new JSONArray(r.excludes));
                    ro.put("js", new JSONArray(r.jsFiles));
                    ro.put("css", new JSONArray(r.cssFiles));
                    ro.put("runAt", r.runAt);
                    rArr.put(ro);
                }
                o.put("rules", rArr);
            } catch (Throwable ignored) {}
            return o;
        }

        static ExtRecord fromJson(JSONObject o) {
            ExtRecord e = new ExtRecord();
            e.id = o.optString("id", "ext_" + UUID.randomUUID().toString().substring(0, 6));
            e.name = o.optString("name", "Extension");
            e.version = o.optString("version", "1.0");
            e.description = o.optString("description", "");
            e.sourceType = o.optString("sourceType", "userscript");
            e.enabled = o.optBoolean("enabled", true);
            e.builtIn = o.optBoolean("builtIn", false);
            e.manifestRoot = o.optString("manifestRoot", "");
            e.manifestVersion = o.optInt("manifestVersion", 0);
            e.compatLevel = o.optString("compatLevel", "PENUH");
            e.compatNotes = o.optString("compatNotes", "");
            JSONArray rArr = o.optJSONArray("rules");
            if (rArr != null) {
                for (int i = 0; i < rArr.length(); i++) {
                    JSONObject ro = rArr.optJSONObject(i);
                    if (ro == null) continue;
                    ContentRule r = new ContentRule();
                    r.matches = jsonToList(ro.optJSONArray("matches"));
                    r.excludes = jsonToList(ro.optJSONArray("excludes"));
                    r.jsFiles = jsonToList(ro.optJSONArray("js"));
                    r.cssFiles = jsonToList(ro.optJSONArray("css"));
                    r.runAt = ro.optString("runAt", "document_end");
                    e.rules.add(r);
                }
            }
            return e;
        }
    }

    public static void init(Context ctx) {
        if (initialized) return;
        synchronized (LOCK) {
            if (initialized) return;
            Context app = ctx.getApplicationContext();
            File base = new File(app.getFilesDir(), DIR_EXT);
            if (!base.exists()) base.mkdirs();
            loadRegistry(app);
            ensureBuiltIns(app);
            saveRegistry(app);
            initialized = true;
        }
    }

    public static int getActiveCount() {
        synchronized (LOCK) {
            int c = 0;
            for (ExtRecord e : REGISTRY) if (e.enabled) c++;
            return c;
        }
    }

    public static void attachBridge(Activity activity, WebView webView) {
        if (activity != null) activeActivityRef = new WeakReference<>(activity);
        if (webView == null) return;
        activeWebViewRef = new WeakReference<>(webView);
        synchronized (ATTACHED) {
            if (Boolean.TRUE.equals(ATTACHED.get(webView))) return;
            try {
                webView.addJavascriptInterface(new ExtBridge(activity != null ? activity.getApplicationContext() : webView.getContext().getApplicationContext(), webView), "CYdhSExt");
                ATTACHED.put(webView, Boolean.TRUE);
            } catch (Throwable ignored) {}
        }
    }

    public static void injectForUrl(Context ctx, WebView webView, String url, String phase) {
        if (ctx == null || webView == null || TextUtils.isEmpty(url)) return;
        if (!url.startsWith("http://") && !url.startsWith("https://")) return;
        init(ctx);
        attachBridge(ctx instanceof Activity ? (Activity) ctx : null, webView);

        List<ExtRecord> snap;
        synchronized (LOCK) {
            snap = new ArrayList<>(REGISTRY);
        }
        final Context app = ctx.getApplicationContext();
        final String targetPhase = "start".equals(phase) ? "start" : "end";

        for (ExtRecord ext : snap) {
            if (!ext.enabled) continue;
            StringBuilder combinedCss = new StringBuilder();
            StringBuilder combinedJs = new StringBuilder();
            boolean matchedAny = false;

            for (ContentRule r : ext.rules) {
                boolean isStartRule = "document_start".equalsIgnoreCase(r.runAt);
                if ("start".equals(targetPhase) && !isStartRule) continue;
                if ("end".equals(targetPhase) && isStartRule) continue;
                if (!matchesRule(url, r)) continue;
                matchedAny = true;

                for (String cssRel : r.cssFiles) {
                    String css = readExtFile(app, ext, cssRel);
                    if (!TextUtils.isEmpty(css)) combinedCss.append(css).append('\n');
                }
                for (String jsRel : r.jsFiles) {
                    String js = readExtFile(app, ext, jsRel);
                    if (!TextUtils.isEmpty(js)) combinedJs.append("\n/* ").append(jsRel).append(" */\n").append(js).append("\n;");
                }
            }

            if (!matchedAny) continue;
            if (combinedCss.length() == 0 && combinedJs.length() == 0) continue;

            final String payload = buildExecutionPayload(app, ext, targetPhase, combinedCss.toString(), combinedJs.toString());
            MAIN.post(() -> {
                try {
                    webView.evaluateJavascript(payload, null);
                } catch (Throwable ignored) {}
            });
        }
    }

    private static String buildExecutionPayload(Context app, ExtRecord ext, String phase, String css, String js) {
        String runKey = ext.id + ":" + phase;
        String metaJson = buildMetaJson(ext);
        String storageJson = readStorageJson(app, ext.id);
        StringBuilder sb = new StringBuilder();
        sb.append("(function(){try{");
        sb.append("window.__cydhs_ext_ran=window.__cydhs_ext_ran||{};");
        sb.append("var _rk=").append(JSONObject.quote(runKey)).append(";");
        sb.append("if(window.__cydhs_ext_ran[_rk])return;window.__cydhs_ext_ran[_rk]=1;");

        if (!TextUtils.isEmpty(css)) {
            String cssId = "__cydhs_css_" + sanitizeId(ext.id);
            sb.append("if(!document.getElementById(").append(JSONObject.quote(cssId)).append(")){");
            sb.append("var _s=document.createElement('style');_s.id=").append(JSONObject.quote(cssId)).append(";");
            sb.append("_s.textContent=").append(JSONObject.quote(css)).append(";");
            sb.append("(document.head||document.documentElement).appendChild(_s);}");
        }

        if (!TextUtils.isEmpty(js)) {
            sb.append("var _eid=").append(JSONObject.quote(ext.id)).append(";");
            sb.append("var _meta=").append(metaJson).append(";");
            sb.append("var _kv=").append(storageJson).append(";");
            sb.append("var _saveKv=function(){try{if(window.CYdhSExt)CYdhSExt.setStorage(_eid,JSON.stringify(_kv));}catch(e){}};");
            sb.append("var _st={");
            sb.append("get:function(k,cb){var res={};if(k==null){res=Object.assign({},_kv);}else if(typeof k==='string'){if(k in _kv)res[k]=_kv[k];}else if(Array.isArray(k)){k.forEach(function(x){if(x in _kv)res[x]=_kv[x];});}else if(typeof k==='object'){Object.keys(k).forEach(function(x){res[x]=(x in _kv)?_kv[x]:k[x];});}if(cb)try{cb(res);}catch(e){}return Promise.resolve(res);},");
            sb.append("set:function(o,cb){if(o&&typeof o==='object'){Object.assign(_kv,o);_saveKv();}if(cb)try{cb();}catch(e){}return Promise.resolve();},");
            sb.append("remove:function(k,cb){var ks=Array.isArray(k)?k:[k];ks.forEach(function(x){delete _kv[x];});_saveKv();if(cb)try{cb();}catch(e){}return Promise.resolve();},");
            sb.append("clear:function(cb){_kv={};_saveKv();if(cb)try{cb();}catch(e){}return Promise.resolve();}");
            sb.append("};");
            sb.append("var _rt={id:_eid,getManifest:function(){return _meta;},getURL:function(p){return 'cydhs-ext://'+_eid+'/'+String(p||'').replace(/^\\//,'');},");
            sb.append("sendMessage:function(m,cb){if(cb)try{cb(null);}catch(e){}return Promise.resolve(null);},");
            sb.append("onMessage:{addListener:function(){},removeListener:function(){},hasListener:function(){return false;}}};");
            sb.append("var _shim={runtime:_rt,storage:{local:_st,sync:_st,session:_st},i18n:{getMessage:function(k){return k||'';},getUILanguage:function(){return navigator.language||'id';}},extension:{getURL:_rt.getURL}};");
            sb.append("window.chrome=window.chrome||_shim;window.browser=window.browser||window.chrome;");
            sb.append("if(!window.chrome.storage)window.chrome.storage=_shim.storage;if(!window.chrome.runtime)window.chrome.runtime=_rt;");
            sb.append("window.__cydhs_xhr_cbs=window.__cydhs_xhr_cbs||{};");
            sb.append("window.__cydhs_xhr_cb=function(id,raw){try{var h=window.__cydhs_xhr_cbs[id];delete window.__cydhs_xhr_cbs[id];if(!h)return;var r=JSON.parse(raw);if(r.error){if(h.onerror)h.onerror(r);}else{if(h.onload)h.onload(r);}}catch(e){}};");
            sb.append("var GM_getValue=function(k,d){return (k in _kv)?_kv[k]:d;};");
            sb.append("var GM_setValue=function(k,v){_kv[k]=v;_saveKv();};");
            sb.append("var GM_deleteValue=function(k){delete _kv[k];_saveKv();};");
            sb.append("var GM_listValues=function(){return Object.keys(_kv);};");
            sb.append("var GM_addStyle=function(c){try{var s=document.createElement('style');s.textContent=String(c||'');(document.head||document.documentElement).appendChild(s);return s;}catch(e){return null;}};");
            sb.append("var GM_setClipboard=function(t){try{if(window.CYdhSExt)CYdhSExt.copyText(String(t||''));}catch(e){}};");
            sb.append("var GM_notification=function(t,title){try{if(window.CYdhSExt)CYdhSExt.toast((title?(title+': '):'')+(typeof t==='string'?t:(t&&t.text)||''));}catch(e){}};");
            sb.append("var GM_openInTab=function(u){try{window.open(u,'_blank');}catch(e){}};");
            sb.append("var GM_info={script:{name:_meta.name,version:_meta.version,description:_meta.description},scriptHandler:'CYdhSBrowser',version:'5.0'};");
            sb.append("var GM_xmlhttpRequest=function(opt){try{if(!opt||!opt.url)return;var id='x_'+Date.now()+'_'+Math.floor(Math.random()*99999);window.__cydhs_xhr_cbs[id]=opt;if(window.CYdhSExt)CYdhSExt.xhr(id,JSON.stringify({method:opt.method||'GET',url:opt.url,headers:opt.headers||{},data:opt.data||null}));}catch(e){if(opt&&opt.onerror)opt.onerror({error:String(e)});}};");
            sb.append("var GM={getValue:function(k,d){return Promise.resolve(GM_getValue(k,d));},setValue:function(k,v){GM_setValue(k,v);return Promise.resolve();},deleteValue:function(k){GM_deleteValue(k);return Promise.resolve();},listValues:function(){return Promise.resolve(GM_listValues());},xmlHttpRequest:function(o){return new Promise(function(res,rej){GM_xmlhttpRequest(Object.assign({},o,{onload:res,onerror:rej}));});},setClipboard:function(t){GM_setClipboard(t);return Promise.resolve();},notification:function(t,ti){GM_notification(t,ti);return Promise.resolve();}};");
            sb.append("var unsafeWindow=window;");
            sb.append("var chrome=_shim,browser=_shim;\n");
            sb.append(js);
        }

        sb.append("\n}catch(e){try{console.error('[EXT:").append(sanitizeId(ext.id)).append("]',e&&e.message?e.message:String(e));}catch(_){}}})();");
        return sb.toString();
    }

    private static String buildMetaJson(ExtRecord ext) {
        JSONObject o = new JSONObject();
        try {
            o.put("id", ext.id);
            o.put("name", ext.name);
            o.put("version", ext.version);
            o.put("description", ext.description);
            o.put("manifest_version", ext.manifestVersion);
        } catch (Throwable ignored) {}
        return o.toString();
    }

    public static void showManagerDialog(Activity activity, WebView webView) {
        init(activity);
        activeActivityRef = new WeakReference<>(activity);
        activeWebViewRef = new WeakReference<>(webView);

        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#F8FAFC"));
        root.setPadding(dp(activity, 12), dp(activity, 10), dp(activity, 12), dp(activity, 8));

        TextView banner = new TextView(activity);
        banner.setText("Aktif: " + getActiveCount() + " plugin  •  Mendukung .crx (v2/v3), .xpi, .zip, & .user.js\nCatatan: Content script/CSS & GM_* jalan native; popup/service worker MV3 dilaporkan di info.");
        banner.setTextColor(Color.parseColor("#334155"));
        banner.setTextSize(11.5f);
        banner.setPadding(0, 0, 0, dp(activity, 8));
        root.addView(banner);

        LinearLayout topBtns = new LinearLayout(activity);
        topBtns.setOrientation(LinearLayout.HORIZONTAL);
        topBtns.addView(makeActionBtn(activity, "📂 File (.crx/.xpi/.js)", "#0284C7", v -> openFilePicker(activity)),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button urlBtn = makeActionBtn(activity, "🔗 Dari URL", "#0F766E", v -> showUrlInstallDialog(activity, webView));
        LinearLayout.LayoutParams ulp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        ulp.setMargins(dp(activity, 6), 0, 0, 0);
        topBtns.addView(urlBtn, ulp);
        Button codeBtn = makeActionBtn(activity, "✍ Kode JS", "#4F46E5", v -> showManualCreateDialog(activity, webView));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        clp.setMargins(dp(activity, 6), 0, 0, 0);
        topBtns.addView(codeBtn, clp);
        root.addView(topBtns);

        ScrollView sv = new ScrollView(activity);
        LinearLayout list = new LinearLayout(activity);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, dp(activity, 10), 0, 0);
        sv.addView(list);
        root.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 360)));

        final AlertDialog[] dlgHolder = new AlertDialog[1];
        Runnable populate = () -> {
            list.removeAllViews();
            List<ExtRecord> snap;
            synchronized (LOCK) { snap = new ArrayList<>(REGISTRY); }
            for (ExtRecord ext : snap) {
                list.addView(buildExtCard(activity, webView, ext, () -> {
                    if (dlgHolder[0] != null) dlgHolder[0].dismiss();
                    showManagerDialog(activity, webView);
                }));
            }
        };
        populate.run();

        dlgHolder[0] = new AlertDialog.Builder(activity)
                .setTitle("🧩 Ekstensi & Userscript v5.0")
                .setView(root)
                .setNeutralButton("Reload Halaman", (d, w) -> {
                    if (webView != null) webView.reload();
                })
                .setNegativeButton("Tutup", null)
                .create();
        dlgHolder[0].show();
    }

    private static LinearLayout buildExtCard(Activity act, WebView wv, ExtRecord ext, Runnable refresh) {
        LinearLayout card = new LinearLayout(act);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundColor(Color.WHITE);
        card.setPadding(dp(act, 10), dp(act, 8), dp(act, 10), dp(act, 8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 0, dp(act, 8));
        card.setLayoutParams(lp);

        TextView title = new TextView(act);
        title.setText((ext.enabled ? "🟢 " : "⚪ ") + ext.name + "  v" + ext.version + "  [" + ext.sourceType.toUpperCase(Locale.ROOT) + "]");
        title.setTextColor(Color.parseColor("#0F172A"));
        title.setTypeface(null, Typeface.BOLD);
        title.setTextSize(13f);
        card.addView(title);

        if (!TextUtils.isEmpty(ext.description)) {
            TextView desc = new TextView(act);
            desc.setText(ext.description);
            desc.setTextColor(Color.parseColor("#475569"));
            desc.setTextSize(11.5f);
            card.addView(desc);
        }

        TextView meta = new TextView(act);
        meta.setText("Kompatibilitas: " + ext.compatLevel + " • " + ext.rules.size() + " aturan injeksi");
        meta.setTextColor(ext.compatLevel.startsWith("PENUH") ? Color.parseColor("#15803D") : Color.parseColor("#B45309"));
        meta.setTextSize(11f);
        card.addView(meta);

        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.START);
        row.addView(makeMiniBtn(act, ext.enabled ? "Matikan" : "Aktifkan", v -> {
            ext.enabled = !ext.enabled;
            saveRegistry(act);
            toast(act, ext.name + ": " + (ext.enabled ? "ON" : "OFF"));
            if (wv != null && ext.enabled) injectForUrl(act, wv, wv.getUrl(), "end");
            refresh.run();
        }));
        row.addView(makeMiniBtn(act, "Info", v -> showCompatInfo(act, ext)));
        if (!ext.builtIn) {
            row.addView(makeMiniBtn(act, "Hapus", v -> {
                removeExtension(act, ext);
                toast(act, "Dihapus: " + ext.name);
                refresh.run();
            }));
        }
        card.addView(row);
        return card;
    }

    private static void showCompatInfo(Activity act, ExtRecord ext) {
        StringBuilder sb = new StringBuilder();
        sb.append("ID: ").append(ext.id).append("\n");
        sb.append("Tipe: ").append(ext.sourceType).append("\n");
        sb.append("Versi Manifest: ").append(ext.manifestVersion > 0 ? "MV" + ext.manifestVersion : "UserScript").append("\n");
        sb.append("Status: ").append(ext.compatLevel).append("\n\n");
        if (!TextUtils.isEmpty(ext.compatNotes)) {
            sb.append("Catatan Kompatibilitas:\n").append(ext.compatNotes).append("\n\n");
        }
        sb.append("Aturan Injeksi:\n");
        for (ContentRule r : ext.rules) {
            sb.append("- [").append(r.runAt).append("] match=").append(r.matches)
                    .append(" js=").append(r.jsFiles.size()).append(" css=").append(r.cssFiles.size()).append("\n");
        }
        ScrollView sv = new ScrollView(act);
        TextView tv = new TextView(act);
        tv.setText(sb.toString());
        tv.setTextColor(Color.parseColor("#0F172A"));
        tv.setTextSize(12f);
        tv.setTextIsSelectable(true);
        tv.setPadding(dp(act, 16), dp(act, 12), dp(act, 16), dp(act, 12));
        sv.addView(tv);
        new AlertDialog.Builder(act)
                .setTitle("Detail: " + ext.name)
                .setView(sv)
                .setPositiveButton("Tutup", null)
                .show();
    }

    private static void openFilePicker(Activity act) {
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            act.startActivityForResult(Intent.createChooser(i, "Pilih .crx / .xpi / .zip / .user.js"), REQ_PICK_EXT);
        } catch (Throwable e) {
            toast(act, "File picker gagal: " + e.getMessage());
        }
    }

    public static boolean handleActivityResult(Activity activity, int requestCode, int resultCode, Intent data) {
        if (requestCode != REQ_PICK_EXT) return false;
        if (resultCode != Activity.RESULT_OK || data == null || data.getData() == null) return true;
        final Uri uri = data.getData();
        final Context app = activity.getApplicationContext();
        final String displayName = queryDisplayName(app, uri);
        toast(app, "Memasang " + (TextUtils.isEmpty(displayName) ? "plugin..." : displayName));
        new Thread(() -> {
            try (InputStream is = app.getContentResolver().openInputStream(uri)) {
                if (is == null) throw new Exception("File tidak bisa dibuka");
                byte[] bytes = readAllBytes(is, MAX_ZIP_BYTES);
                ExtRecord installed = installFromBytes(app, displayName, bytes);
                toast(app, "Terpasang: " + installed.name + " (" + installed.compatLevel + ")");
                WebView wv = activeWebViewRef.get();
                if (wv != null) MAIN.post(wv::reload);
            } catch (Throwable e) {
                toast(app, "Gagal pasang ekstensi: " + e.getMessage());
            }
        }).start();
        return true;
    }

    private static void showUrlInstallDialog(Activity act, WebView wv) {
        EditText et = new EditText(act);
        et.setHint("https://.../script.user.js atau .xpi / .crx / .zip");
        et.setHintTextColor(Color.parseColor("#64748B"));
        et.setTextColor(Color.parseColor("#0F172A"));
        et.setSingleLine(true);
        et.setPadding(dp(act, 14), dp(act, 10), dp(act, 14), dp(act, 10));
        new AlertDialog.Builder(act)
                .setTitle("Pasang Ekstensi / Userscript dari URL")
                .setView(et)
                .setPositiveButton("Pasang", (d, w) -> {
                    String u = et.getText() != null ? et.getText().toString().trim() : "";
                    if (!u.startsWith("http://") && !u.startsWith("https://")) {
                        toast(act, "URL harus diawali http:// atau https://");
                        return;
                    }
                    installFromUrlAsync(act, u, wv);
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    public static void installFromUrlAsync(Context ctx, String url, WebView wv) {
        final Context app = ctx.getApplicationContext();
        toast(app, "Mengunduh ekstensi dari URL...");
        new Thread(() -> {
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(url).openConnection();
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(25000);
                conn.setRequestProperty("User-Agent", "CYdhSBrowser/5.0");
                int code = conn.getResponseCode();
                if (code < 200 || code >= 300) throw new Exception("HTTP " + code);
                byte[] bytes = readAllBytes(conn.getInputStream(), MAX_ZIP_BYTES);
                String name = url.substring(url.lastIndexOf('/') + 1);
                int q = name.indexOf('?');
                if (q > 0) name = name.substring(0, q);
                ExtRecord installed = installFromBytes(app, name, bytes);
                toast(app, "Terpasang: " + installed.name + " (" + installed.compatLevel + ")");
                if (wv != null) MAIN.post(wv::reload);
            } catch (Throwable e) {
                toast(app, "Gagal pasang dari URL: " + e.getMessage());
            } finally {
                if (conn != null) conn.disconnect();
            }
        }).start();
    }

    private static void showManualCreateDialog(Activity act, WebView wv) {
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(act, 14), dp(act, 8), dp(act, 14), dp(act, 4));

        EditText nameEt = new EditText(act);
        nameEt.setHint("Nama Plugin (contoh: Auto Skip Iklan)");
        nameEt.setTextColor(Color.parseColor("#0F172A"));
        nameEt.setHintTextColor(Color.parseColor("#64748B"));
        box.addView(nameEt);

        EditText matchEt = new EditText(act);
        matchEt.setHint("Match URL (default: <all_urls>)");
        matchEt.setText("<all_urls>");
        matchEt.setTextColor(Color.parseColor("#0F172A"));
        matchEt.setHintTextColor(Color.parseColor("#64748B"));
        box.addView(matchEt);

        EditText codeEt = new EditText(act);
        codeEt.setHint("Tempel kode JavaScript / // ==UserScript== di sini...");
        codeEt.setTextColor(Color.parseColor("#0F172A"));
        codeEt.setHintTextColor(Color.parseColor("#64748B"));
        codeEt.setMinLines(6);
        codeEt.setMaxLines(12);
        codeEt.setGravity(Gravity.TOP | Gravity.START);
        codeEt.setTypeface(Typeface.MONOSPACE);
        codeEt.setTextSize(12f);
        box.addView(codeEt);

        new AlertDialog.Builder(act)
                .setTitle("Buat Custom Userscript")
                .setView(box)
                .setPositiveButton("Simpan & Aktifkan", (d, w) -> {
                    String code = codeEt.getText() != null ? codeEt.getText().toString() : "";
                    if (TextUtils.isEmpty(code.trim())) {
                        toast(act, "Kode kosong");
                        return;
                    }
                    String nm = nameEt.getText() != null ? nameEt.getText().toString().trim() : "";
                    String mt = matchEt.getText() != null ? matchEt.getText().toString().trim() : "<all_urls>";
                    if (TextUtils.isEmpty(nm)) nm = "Custom Script";
                    if (!code.contains("==UserScript==")) {
                        code = "// ==UserScript==\n// @name " + nm + "\n// @version 1.0\n// @match " + mt + "\n// ==/UserScript==\n\n" + code;
                    }
                    try {
                        ExtRecord installed = installUserscript(act.getApplicationContext(), code);
                        toast(act, "Plugin dibuat: " + installed.name);
                        if (wv != null) wv.reload();
                    } catch (Throwable e) {
                        toast(act, "Gagal simpan: " + e.getMessage());
                    }
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    private static ExtRecord installFromBytes(Context app, String filename, byte[] bytes) throws Exception {
        if (bytes == null || bytes.length < 4) throw new Exception("File terlalu kecil / kosong");
        String lower = filename != null ? filename.toLowerCase(Locale.ROOT) : "";
        boolean isCrx = bytes[0] == 'C' && bytes[1] == 'r' && bytes[2] == '2' && bytes[3] == '4';
        boolean isZip = (bytes[0] == 'P' && bytes[1] == 'K') || lower.endsWith(".xpi") || lower.endsWith(".zip");

        if (isCrx) {
            byte[] zipPayload = stripCrxHeader(bytes);
            return installArchive(app, zipPayload, "crx");
        }
        if (isZip) {
            String src = lower.endsWith(".xpi") ? "xpi" : "zip";
            return installArchive(app, bytes, src);
        }
        String text = new String(bytes, StandardCharsets.UTF_8);
        if (!text.contains("==UserScript==")) {
            String nm = !TextUtils.isEmpty(filename) ? filename : "Script";
            text = "// ==UserScript==\n// @name " + nm + "\n// @version 1.0\n// @match <all_urls>\n// ==/UserScript==\n\n" + text;
        }
        return installUserscript(app, text);
    }

    private static byte[] stripCrxHeader(byte[] crx) throws Exception {
        if (crx.length < 12) throw new Exception("Header CRX tidak valid");
        int ver = readLeInt(crx, 4);
        int offset = -1;
        if (ver == 2 && crx.length >= 16) {
            int pkLen = readLeInt(crx, 8);
            int sigLen = readLeInt(crx, 12);
            offset = 16 + pkLen + sigLen;
        } else if (ver == 3 && crx.length >= 12) {
            int hdrLen = readLeInt(crx, 8);
            offset = 12 + hdrLen;
        }
        if (offset < 0 || offset >= crx.length - 4 || crx[offset] != 'P' || crx[offset + 1] != 'K') {
            offset = -1;
            for (int i = 0; i < Math.min(crx.length - 4, 65536); i++) {
                if (crx[i] == 0x50 && crx[i + 1] == 0x4B && crx[i + 2] == 0x03 && crx[i + 3] == 0x04) {
                    offset = i;
                    break;
                }
            }
        }
        if (offset < 0) throw new Exception("Payload ZIP di dalam .crx tidak ditemukan");
        byte[] out = new byte[crx.length - offset];
        System.arraycopy(crx, offset, out, 0, out.length);
        return out;
    }

    private static int readLeInt(byte[] b, int off) {
        return (b[off] & 0xFF)
                | ((b[off + 1] & 0xFF) << 8)
                | ((b[off + 2] & 0xFF) << 16)
                | ((b[off + 3] & 0xFF) << 24);
    }

    private static ExtRecord installArchive(Context app, byte[] zipBytes, String sourceType) throws Exception {
        init(app);
        String extId = sourceType + "_" + UUID.randomUUID().toString().substring(0, 8);
        File dest = new File(new File(app.getFilesDir(), DIR_EXT), extId);
        if (!dest.exists()) dest.mkdirs();

        try {
            unzipSafe(zipBytes, dest);
            File manifestFile = findManifestFile(dest);
            if (manifestFile == null) throw new Exception("manifest.json tidak ditemukan di dalam arsip");
            String rootRel = relativePath(dest, manifestFile.getParentFile());
            JSONObject manifest = new JSONObject(readFileText(manifestFile));

            ExtRecord rec = new ExtRecord();
            rec.id = extId;
            rec.sourceType = sourceType;
            rec.name = manifest.optString("name", extId);
            if (rec.name.startsWith("__MSG_")) rec.name = extId + " (" + sourceType.toUpperCase(Locale.ROOT) + ")";
            rec.version = manifest.optString("version", "1.0");
            rec.description = manifest.optString("description", "");
            if (rec.description.startsWith("__MSG_")) rec.description = "";
            rec.manifestVersion = manifest.optInt("manifest_version", 2);
            rec.manifestRoot = rootRel;
            rec.enabled = true;
            rec.builtIn = false;

            JSONArray cs = manifest.optJSONArray("content_scripts");
            if (cs != null) {
                for (int i = 0; i < cs.length(); i++) {
                    JSONObject obj = cs.optJSONObject(i);
                    if (obj == null) continue;
                    ContentRule r = new ContentRule();
                    r.matches = jsonToList(obj.optJSONArray("matches"));
                    r.excludes = jsonToList(obj.optJSONArray("exclude_matches"));
                    r.jsFiles = jsonToList(obj.optJSONArray("js"));
                    r.cssFiles = jsonToList(obj.optJSONArray("css"));
                    r.runAt = obj.optString("run_at", "document_end");
                    if (!r.matches.isEmpty() && (!r.jsFiles.isEmpty() || !r.cssFiles.isEmpty())) {
                        rec.rules.add(r);
                    }
                }
            }

            List<String> unsupported = new ArrayList<>();
            JSONObject bg = manifest.optJSONObject("background");
            if (bg != null) {
                if (bg.has("service_worker")) unsupported.add("background.service_worker (MV3)");
                if (bg.has("scripts") || bg.has("page")) unsupported.add("background scripts/page");
            }
            if (manifest.has("action") || manifest.has("browser_action") || manifest.has("page_action")) {
                unsupported.add("popup HTML toolbar");
            }
            if (manifest.has("side_panel")) unsupported.add("sidePanel");
            JSONArray perms = manifest.optJSONArray("permissions");
            if (perms != null) {
                for (int i = 0; i < perms.length(); i++) {
                    String p = perms.optString(i, "");
                    if ("declarativeNetRequest".equals(p) || "webRequestBlocking".equals(p)
                            || "nativeMessaging".equals(p) || "cookies".equals(p) || "offscreen".equals(p)) {
                        unsupported.add(p);
                    }
                }
            }

            if (rec.rules.isEmpty()) {
                rec.compatLevel = "TERBATAS (tanpa content_scripts)";
                rec.compatNotes = "Arsip berhasil dibongkar, namun tidak punya content_scripts yang bisa diinjeksi WebView. Gunakan GeckoView/Firefox untuk plugin penuh.\nFitur tidak didukung: " + TextUtils.join(", ", unsupported);
            } else if (unsupported.isEmpty()) {
                rec.compatLevel = "PENUH (Content Script)";
                rec.compatNotes = "Seluruh content_scripts CSS/JS siap berjalan di WebView.";
            } else {
                rec.compatLevel = "SEBAGIAN (Content Script jalan)";
                rec.compatNotes = "Content script/CSS aktif, namun API berikut tidak berjalan di Android System WebView: " + TextUtils.join(", ", unsupported);
            }

            synchronized (LOCK) {
                REGISTRY.add(0, rec);
                saveRegistry(app);
            }
            return rec;
        } catch (Throwable e) {
            deleteRecursive(dest);
            throw (e instanceof Exception ? (Exception) e : new Exception(e));
        }
    }

    private static ExtRecord installUserscript(Context app, String scriptText) throws Exception {
        init(app);
        String extId = "us_" + UUID.randomUUID().toString().substring(0, 8);
        File dest = new File(new File(app.getFilesDir(), DIR_EXT), extId);
        if (!dest.exists()) dest.mkdirs();

        String name = "Userscript " + extId;
        String version = "1.0";
        String desc = "";
        String runAt = "document_end";
        List<String> matches = new ArrayList<>();
        List<String> excludes = new ArrayList<>();
        List<String> requires = new ArrayList<>();

        int start = scriptText.indexOf("==UserScript==");
        int end = scriptText.indexOf("==/UserScript==");
        if (start >= 0 && end > start) {
            String header = scriptText.substring(start, end);
            for (String ln : header.split("\\r?\\n")) {
                Matcher m = Pattern.compile("//\\s*@([\\w-]+)\\s+(.+)").matcher(ln.trim());
                if (!m.find()) continue;
                String k = m.group(1).toLowerCase(Locale.ROOT);
                String v = m.group(2).trim();
                if ("name".equals(k) && !v.isEmpty()) name = v;
                else if ("version".equals(k)) version = v;
                else if ("description".equals(k)) desc = v;
                else if ("match".equals(k) || "include".equals(k)) matches.add(v);
                else if ("exclude".equals(k)) excludes.add(v);
                else if ("run-at".equals(k)) runAt = v.replace('-', '_');
                else if ("require".equals(k) && v.startsWith("https://")) requires.add(v);
            }
        }
        if (matches.isEmpty()) matches.add("<all_urls>");

        ContentRule r = new ContentRule();
        r.matches = matches;
        r.excludes = excludes;
        r.runAt = runAt;

        int reqIdx = 0;
        for (String reqUrl : requires) {
            if (reqIdx >= 5) break;
            try {
                String reqJs = fetchSimpleText(reqUrl);
                if (!TextUtils.isEmpty(reqJs)) {
                    String fn = "req_" + reqIdx + ".js";
                    writeText(new File(dest, fn), reqJs);
                    r.jsFiles.add(fn);
                    reqIdx++;
                }
            } catch (Throwable ignored) {}
        }

        writeText(new File(dest, "script.user.js"), scriptText);
        r.jsFiles.add("script.user.js");

        ExtRecord rec = new ExtRecord();
        rec.id = extId;
        rec.name = name;
        rec.version = version;
        rec.description = desc;
        rec.sourceType = "userscript";
        rec.enabled = true;
        rec.builtIn = false;
        rec.compatLevel = "PENUH (UserScript/GM_*)";
        rec.compatNotes = "Mendukung GM_getValue/setValue/addStyle/xmlhttpRequest & @require (" + reqIdx + " file lokal).";
        rec.rules.add(r);

        synchronized (LOCK) {
            REGISTRY.add(0, rec);
            saveRegistry(app);
        }
        return rec;
    }

    private static void ensureBuiltIns(Context app) {
        addBuiltInIfMissing(app, "builtin_yt_power", "YouTube Power Tweaks", "1.0",
                "Auto-klik tombol Skip Ad overlay, sembunyikan nag popup & rapikan tampilan video YT.",
                new String[]{"*://*.youtube.com/*"},
                "document_end",
                "",
                "(function(){if(window.__cy_ytp)return;window.__cy_ytp=1;setInterval(function(){try{"
                        + "var skip=document.querySelector('.ytp-skip-ad-button,.ytp-ad-skip-button,.ytp-ad-skip-button-modern');"
                        + "if(skip)skip.click();"
                        + "var ov=document.querySelector('.ytp-ad-overlay-close-button');if(ov)ov.click();"
                        + "var v=document.querySelector('video');var ad=document.querySelector('.ad-showing');"
                        + "if(ad&&v&&v.playbackRate<8){v.muted=true;v.playbackRate=16;}else if(!ad&&v&&v.playbackRate===16){v.playbackRate=1;v.muted=false;}"
                        + "}catch(e){}},700);})();",
                true);

        addBuiltInIfMissing(app, "builtin_vid_speed", "Universal Video Speed", "1.0",
                "Pill melayang 1x-3x & lompat +10s otomatis saat halaman punya video HTML5.",
                new String[]{"<all_urls>"},
                "document_end",
                "",
                "(function(){if(window.__cy_vspd)return;window.__cy_vspd=1;"
                        + "var rates=[1,1.25,1.5,2,2.5,3];var idx=0;"
                        + "function ensure(){var v=document.querySelector('video');var old=document.getElementById('__cy_spd_pill');"
                        + "if(!v){if(old)old.remove();return;}if(old)return;"
                        + "var box=document.createElement('div');box.id='__cy_spd_pill';"
                        + "box.style.cssText='position:fixed;right:10px;bottom:76px;z-index:2147483640;display:flex;gap:4px;font:bold 11px sans-serif;opacity:.88;';"
                        + "var bs=document.createElement('button');bs.textContent='1x';"
                        + "bs.style.cssText='background:#0f172a;color:#fff;border:1px solid #38bdf8;border-radius:14px;padding:4px 9px;';"
                        + "bs.onclick=function(){idx=(idx+1)%rates.length;var r=rates[idx];document.querySelectorAll('video').forEach(function(e){e.playbackRate=r;});bs.textContent=r+'x';};"
                        + "var bf=document.createElement('button');bf.textContent='+10s';"
                        + "bf.style.cssText='background:#0f172a;color:#fff;border:1px solid #94a3b8;border-radius:14px;padding:4px 8px;';"
                        + "bf.onclick=function(){var vv=document.querySelector('video');if(vv)vv.currentTime+=10;};"
                        + "box.appendChild(bs);box.appendChild(bf);document.body.appendChild(box);}"
                        + "setInterval(ensure,2200);ensure();})();",
                true);

        addBuiltInIfMissing(app, "builtin_cookie_hide", "Cookie & Consent Auto-Hider", "1.0",
                "Sembunyikan banner GDPR / persetujuan cookie yang menutupi layar.",
                new String[]{"<all_urls>"},
                "document_end",
                "#onetrust-banner-sdk,.onetrust-pc-dark-filter,#CybotCookiebotDialog,.qc-cmp2-container,.cc-window,.cookie-banner,.cookie-consent,[id*='cookie-banner'],[class*='cookie-consent']{display:none!important;pointer-events:none!important;}",
                "",
                true);

        addBuiltInIfMissing(app, "builtin_force_copy", "Force Copy & Unlock Right-Click", "1.0",
                "Aktifkan blok teks, salin, dan menu klik kanan di situs yang memblokirnya.",
                new String[]{"<all_urls>"},
                "document_end",
                "*,*::before,*::after{-webkit-user-select:text!important;user-select:text!important;}",
                "(function(){['contextmenu','copy','cut','selectstart'].forEach(function(ev){window.addEventListener(ev,function(e){e.stopPropagation();},true);});})();",
                false);

        addBuiltInIfMissing(app, "builtin_scroll_unlock", "Scroll-Lock & Overlay Cleaner", "1.0",
                "Membuka halaman yang terkunci overflow:hidden oleh popup newsletter/nag.",
                new String[]{"<all_urls>"},
                "document_end",
                "html,body{overflow:auto!important;position:static!important;}",
                "",
                false);
    }

    private static void addBuiltInIfMissing(Context app, String id, String name, String ver, String desc,
                                            String[] matches, String runAt, String css, String js, boolean defEnabled) {
        for (ExtRecord e : REGISTRY) {
            if (id.equals(e.id)) return;
        }
        File dest = new File(new File(app.getFilesDir(), DIR_EXT), id);
        if (!dest.exists()) dest.mkdirs();

        ContentRule r = new ContentRule();
        Collections.addAll(r.matches, matches);
        r.runAt = runAt;
        try {
            if (!TextUtils.isEmpty(css)) {
                writeText(new File(dest, "style.css"), css);
                r.cssFiles.add("style.css");
            }
            if (!TextUtils.isEmpty(js)) {
                writeText(new File(dest, "content.js"), js);
                r.jsFiles.add("content.js");
            }
        } catch (Throwable ignored) {}

        ExtRecord rec = new ExtRecord();
        rec.id = id;
        rec.name = name;
        rec.version = ver;
        rec.description = desc;
        rec.sourceType = "builtin";
        rec.enabled = defEnabled;
        rec.builtIn = true;
        rec.compatLevel = "PENUH (Built-in Native)";
        rec.compatNotes = "Plugin bawaan CYdhSBrowser v5.0.";
        rec.rules.add(r);
        REGISTRY.add(rec);
    }

    private static void removeExtension(Context app, ExtRecord ext) {
        synchronized (LOCK) {
            REGISTRY.remove(ext);
            saveRegistry(app);
        }
        deleteRecursive(new File(new File(app.getFilesDir(), DIR_EXT), ext.id));
    }

    private static boolean matchesRule(String url, ContentRule r) {
        for (String ex : r.excludes) {
            Pattern p = matchPatternToRegex(ex);
            if (p != null && p.matcher(url).matches()) return false;
        }
        for (String mt : r.matches) {
            Pattern p = matchPatternToRegex(mt);
            if (p != null && p.matcher(url).matches()) return true;
        }
        return false;
    }

    private static Pattern matchPatternToRegex(String pat) {
        if (TextUtils.isEmpty(pat)) return null;
        String p = pat.trim();
        try {
            if ("<all_urls>".equals(p) || "*".equals(p)) {
                return Pattern.compile("^https?://.*$", Pattern.CASE_INSENSITIVE);
            }
            if (p.length() > 2 && p.startsWith("/") && p.endsWith("/")) {
                return Pattern.compile(p.substring(1, p.length() - 1), Pattern.CASE_INSENSITIVE);
            }
            Matcher m = Pattern.compile("^(https?|\\*)://([^/]+)(/.*)?$").matcher(p);
            if (m.matches()) {
                String scheme = "*".equals(m.group(1)) ? "https?" : Pattern.quote(m.group(1));
                String host = m.group(2);
                String path = m.group(3) != null ? m.group(3) : "/*";
                String hostRe;
                if ("*".equals(host)) hostRe = "[^/]+";
                else if (host.startsWith("*.")) hostRe = "(?:[^/]+\\.)?" + Pattern.quote(host.substring(2));
                else hostRe = Pattern.quote(host);
                String pathRe = globToRegex(path);
                return Pattern.compile("^" + scheme + "://" + hostRe + pathRe + "$", Pattern.CASE_INSENSITIVE);
            }
            return Pattern.compile("^" + globToRegex(p) + "$", Pattern.CASE_INSENSITIVE);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String globToRegex(String s) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '*') sb.append(".*");
            else if ("\\.^$|?+()[]{}".indexOf(c) >= 0) sb.append('\\').append(c);
            else sb.append(c);
        }
        return sb.toString();
    }

    private static void unzipSafe(byte[] zipBytes, File destDir) throws Exception {
        String destCanon = destDir.getCanonicalPath() + File.separator;
        long total = 0;
        int entries = 0;
        byte[] buf = new byte[16384];
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(zipBytes))) {
            ZipEntry ze;
            while ((ze = zis.getNextEntry()) != null) {
                entries++;
                if (entries > MAX_ZIP_ENTRIES) throw new Exception("Terlalu banyak file di arsip");
                String name = ze.getName();
                if (TextUtils.isEmpty(name)) continue;
                File out = new File(destDir, name);
                if (!out.getCanonicalPath().startsWith(destCanon) && !out.getCanonicalPath().equals(destDir.getCanonicalPath())) {
                    continue; // Zip-Slip guard
                }
                if (ze.isDirectory()) {
                    out.mkdirs();
                } else {
                    File parent = out.getParentFile();
                    if (parent != null && !parent.exists()) parent.mkdirs();
                    try (FileOutputStream fos = new FileOutputStream(out)) {
                        int n;
                        while ((n = zis.read(buf)) != -1) {
                            total += n;
                            if (total > MAX_ZIP_BYTES) throw new Exception("Ukuran ekstensi > 50 MB");
                            fos.write(buf, 0, n);
                        }
                    }
                }
                zis.closeEntry();
            }
        }
    }

    private static File findManifestFile(File root) {
        File direct = new File(root, "manifest.json");
        if (direct.isFile()) return direct;
        File[] kids = root.listFiles();
        if (kids != null) {
            for (File k : kids) {
                if (k.isDirectory()) {
                    File m = new File(k, "manifest.json");
                    if (m.isFile()) return m;
                }
            }
        }
        return null;
    }

    private static String readExtFile(Context app, ExtRecord ext, String relPath) {
        try {
            File extDir = new File(new File(app.getFilesDir(), DIR_EXT), ext.id);
            File base = TextUtils.isEmpty(ext.manifestRoot) ? extDir : new File(extDir, ext.manifestRoot);
            File target = new File(base, relPath);
            if (!target.getCanonicalPath().startsWith(extDir.getCanonicalPath() + File.separator)) return "";
            if (!target.isFile()) return "";
            return readFileText(target);
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static String readStorageJson(Context app, String extId) {
        try {
            File f = new File(new File(app.getFilesDir(), DIR_EXT), sanitizeId(extId) + "/storage.json");
            if (!f.isFile()) return "{}";
            String s = readFileText(f).trim();
            return (s.startsWith("{") && s.endsWith("}")) ? s : "{}";
        } catch (Throwable ignored) {
            return "{}";
        }
    }

    private static void writeStorageJson(Context app, String extId, String raw) {
        try {
            File dir = new File(new File(app.getFilesDir(), DIR_EXT), sanitizeId(extId));
            if (!dir.exists()) dir.mkdirs();
            JSONObject verified = new JSONObject(raw);
            writeText(new File(dir, "storage.json"), verified.toString());
        } catch (Throwable ignored) {}
    }

    private static void loadRegistry(Context app) {
        REGISTRY.clear();
        File f = new File(new File(app.getFilesDir(), DIR_EXT), FILE_REGISTRY);
        if (!f.isFile()) return;
        try {
            JSONArray arr = new JSONArray(readFileText(f));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null) REGISTRY.add(ExtRecord.fromJson(o));
            }
        } catch (Throwable ignored) {}
    }

    private static void saveRegistry(Context app) {
        try {
            JSONArray arr = new JSONArray();
            for (ExtRecord e : REGISTRY) arr.put(e.toJson());
            File dir = new File(app.getFilesDir(), DIR_EXT);
            if (!dir.exists()) dir.mkdirs();
            writeText(new File(dir, FILE_REGISTRY), arr.toString());
        } catch (Throwable ignored) {}
    }

    private static String fetchSimpleText(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(15000);
        try {
            if (c.getResponseCode() != 200) throw new Exception("HTTP " + c.getResponseCode());
            return new String(readAllBytes(c.getInputStream(), MAX_XHR_BYTES), StandardCharsets.UTF_8);
        } finally {
            c.disconnect();
        }
    }

    private static byte[] readAllBytes(InputStream is, int maxBytes) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        int total = 0;
        while ((n = is.read(buf)) != -1) {
            total += n;
            if (total > maxBytes) throw new Exception("Ukuran melebihi batas aman");
            bos.write(buf, 0, n);
        }
        return bos.toByteArray();
    }

    private static String readFileText(File f) throws Exception {
        try (FileInputStream fis = new FileInputStream(f)) {
            return new String(readAllBytes(fis, 5 * 1024 * 1024), StandardCharsets.UTF_8);
        }
    }

    private static void writeText(File f, String text) throws Exception {
        try (OutputStream os = new FileOutputStream(f)) {
            os.write(text.getBytes(StandardCharsets.UTF_8));
        }
    }

    private static String relativePath(File base, File child) {
        try {
            String bp = base.getCanonicalPath();
            String cp = child.getCanonicalPath();
            if (cp.equals(bp)) return "";
            if (cp.startsWith(bp + File.separator)) return cp.substring(bp.length() + 1);
        } catch (Throwable ignored) {}
        return "";
    }

    private static String sanitizeId(String id) {
        if (TextUtils.isEmpty(id)) return "ext";
        return id.replaceAll("[^a-zA-Z0-9_-]", "_");
    }

    private static List<String> jsonToList(JSONArray arr) {
        List<String> out = new ArrayList<>();
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            String s = arr.optString(i, "");
            if (!TextUtils.isEmpty(s)) out.add(s);
        }
        return out;
    }

    private static String queryDisplayName(Context ctx, Uri uri) {
        try (Cursor c = ctx.getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) return c.getString(idx);
            }
        } catch (Throwable ignored) {}
        return "extension";
    }

    private static void deleteRecursive(File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) deleteRecursive(k);
        }
        try { f.delete(); } catch (Throwable ignored) {}
    }

    private static int dp(Context ctx, int v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }

    private static Button makeActionBtn(Context ctx, String txt, String bg, android.view.View.OnClickListener click) {
        Button b = new Button(ctx);
        b.setText(txt);
        b.setAllCaps(false);
        b.setTextSize(10.5f);
        b.setTextColor(Color.WHITE);
        b.setBackgroundColor(Color.parseColor(bg));
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setPadding(dp(ctx, 6), dp(ctx, 8), dp(ctx, 6), dp(ctx, 8));
        b.setOnClickListener(click);
        return b;
    }

    private static Button makeMiniBtn(Context ctx, String txt, android.view.View.OnClickListener click) {
        Button b = new Button(ctx);
        b.setText(txt);
        b.setAllCaps(false);
        b.setTextSize(11f);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setPadding(dp(ctx, 10), dp(ctx, 4), dp(ctx, 10), dp(ctx, 4));
        b.setOnClickListener(click);
        return b;
    }

    private static void toast(Context ctx, String msg) {
        if (ctx == null) return;
        MAIN.post(() -> Toast.makeText(ctx.getApplicationContext(), msg, Toast.LENGTH_LONG).show());
    }

    public static class ExtBridge {
        private final Context appCtx;
        private final WeakReference<WebView> wvRef;

        ExtBridge(Context appCtx, WebView wv) {
            this.appCtx = appCtx;
            this.wvRef = new WeakReference<>(wv);
        }

        @JavascriptInterface
        public void setStorage(String extId, String json) {
            writeStorageJson(appCtx, extId, json);
        }

        @JavascriptInterface
        public void toast(String msg) {
            ExtensionManager.toast(appCtx, msg);
        }

        @JavascriptInterface
        public void copyText(String txt) {
            MAIN.post(() -> {
                try {
                    ClipboardManager cm = (ClipboardManager) appCtx.getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("EXT", txt));
                } catch (Throwable ignored) {}
            });
        }

        @JavascriptInterface
        public void promptInstallUserscript(String url) {
            if (TextUtils.isEmpty(url) || (!url.startsWith("http://") && !url.startsWith("https://"))) return;
            MAIN.post(() -> {
                Activity a = activeActivityRef.get();
                if (a == null || a.isFinishing()) return;
                new AlertDialog.Builder(a)
                        .setTitle("Pasang Userscript?")
                        .setMessage("Terdeteksi file .user.js:\n" + url)
                        .setPositiveButton("Pasang", (d, w) -> installFromUrlAsync(a, url, wvRef.get()))
                        .setNegativeButton("Batal", null)
                        .show();
            });
        }

        @JavascriptInterface
        public void xhr(String reqId, String payloadJson) {
            new Thread(() -> {
                JSONObject res = new JSONObject();
                HttpURLConnection conn = null;
                try {
                    JSONObject p = new JSONObject(payloadJson);
                    String url = p.optString("url", "");
                    if (!url.startsWith("http://") && !url.startsWith("https://")) {
                        throw new Exception("Skema URL tidak diizinkan");
                    }
                    String method = p.optString("method", "GET").toUpperCase(Locale.ROOT);
                    conn = (HttpURLConnection) new URL(url).openConnection();
                    conn.setRequestMethod(method);
                    conn.setConnectTimeout(15000);
                    conn.setReadTimeout(20000);
                    JSONObject hdrs = p.optJSONObject("headers");
                    if (hdrs != null) {
                        Iterator<String> it = hdrs.keys();
                        while (it.hasNext()) {
                            String k = it.next();
                            conn.setRequestProperty(k, hdrs.optString(k, ""));
                        }
                    }
                    if (!p.isNull("data") && ("POST".equals(method) || "PUT".equals(method) || "PATCH".equals(method))) {
                        conn.setDoOutput(true);
                        try (OutputStream os = conn.getOutputStream()) {
                            os.write(p.optString("data", "").getBytes(StandardCharsets.UTF_8));
                        }
                    }
                    int code = conn.getResponseCode();
                    InputStream is = (code >= 400) ? conn.getErrorStream() : conn.getInputStream();
                    String body = is != null ? new String(readAllBytes(is, MAX_XHR_BYTES), StandardCharsets.UTF_8) : "";
                    res.put("status", code);
                    res.put("statusText", conn.getResponseMessage() != null ? conn.getResponseMessage() : "");
                    res.put("responseText", body);
                    res.put("finalUrl", conn.getURL() != null ? conn.getURL().toString() : url);
                } catch (Throwable e) {
                    try { res.put("error", e.getMessage() != null ? e.getMessage() : "XHR error"); } catch (Throwable ignored) {}
                } finally {
                    if (conn != null) conn.disconnect();
                }
                final String jsCall = "if(window.__cydhs_xhr_cb)window.__cydhs_xhr_cb("
                        + JSONObject.quote(reqId) + "," + JSONObject.quote(res.toString()) + ");";
                WebView wv = wvRef.get();
                if (wv != null) {
                    MAIN.post(() -> {
                        try { wv.evaluateJavascript(jsCall, null); } catch (Throwable ignored) {}
                    });
                }
            }).start();
        }
    }
}
