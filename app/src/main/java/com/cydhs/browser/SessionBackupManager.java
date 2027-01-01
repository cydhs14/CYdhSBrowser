package com.cydhs.browser;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebView;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class SessionBackupManager {

    public static final int REQ_IMPORT_BM = 5055;
    private static final String PREF = "cydhs_session_bm_v6";
    private static final String KEY_SESSIONS = "recent_sessions";
    private static final String KEY_BOOKMARKS = "bookmarks_v6";
    private static final String KEY_AUTO_RESTORE = "auto_restore_last";
    private static final String KEY_LAST_URL = "last_url";
    private static final int MAX_SESSIONS = 40;
    private static volatile boolean launchRestored = false;

    public static void recordVisit(Context ctx, String url, String title) {
        if (ctx == null || TextUtils.isEmpty(url)) return;
        if (!url.startsWith("http://") && !url.startsWith("https://")) return;
        SharedPreferences sp = ctx.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
        sp.edit().putString(KEY_LAST_URL, url).apply();

        String cleanTitle = TextUtils.isEmpty(title) ? hostOf(url) : title.trim();
        try {
            JSONArray old = new JSONArray(sp.getString(KEY_SESSIONS, "[]"));
            JSONArray next = new JSONArray();
            next.put(new JSONObject().put("url", url).put("title", cleanTitle));
            for (int i = 0; i < old.length() && next.length() < MAX_SESSIONS; i++) {
                JSONObject o = old.optJSONObject(i);
                if (o == null || url.equals(o.optString("url"))) continue;
                next.put(o);
            }
            sp.edit().putString(KEY_SESSIONS, next.toString()).apply();
        } catch (Throwable ignored) {}
    }

    public static void maybeRestoreOnce(Activity act, WebView wv) {
        if (launchRestored || act == null || wv == null) return;
        launchRestored = true;
        SharedPreferences sp = act.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        if (!sp.getBoolean(KEY_AUTO_RESTORE, false)) return;
        String last = sp.getString(KEY_LAST_URL, "");
        if (!TextUtils.isEmpty(last) && last.startsWith("http")) {
            wv.loadUrl(last);
            Toast.makeText(act, "Sesi terakhir dipulihkan", Toast.LENGTH_SHORT).show();
        }
    }

    public static void showHubDialog(Activity act, WebView wv) {
        SharedPreferences sp = act.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        boolean autoRes = sp.getBoolean(KEY_AUTO_RESTORE, false);
        JSONArray sessions = loadArray(sp, KEY_SESSIONS);
        JSONArray bms = loadArray(sp, KEY_BOOKMARKS);

        LinearLayout root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#F1F5F9"));
        root.setPadding(dp(act, 10), dp(act, 8), dp(act, 10), dp(act, 8));

        final AlertDialog[] holder = new AlertDialog[1];

        LinearLayout actions = new LinearLayout(act);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.addView(chipBtn(act, "★ Bookmark", "#D97706", v -> {
            if (wv != null) addBookmark(act, wv.getUrl(), wv.getTitle());
            if (holder[0] != null) holder[0].dismiss();
            showHubDialog(act, wv);
        }), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button ex = chipBtn(act, "Export HTML", "#0284C7", v -> exportBookmarksHtml(act));
        LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp1.setMargins(dp(act, 5), 0, 0, 0);
        actions.addView(ex, lp1);
        Button im = chipBtn(act, "Import HTML", "#0F766E", v -> openImportPicker(act));
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp2.setMargins(dp(act, 5), 0, 0, 0);
        actions.addView(im, lp2);
        root.addView(actions);

        Button autoBtn = chipBtn(act, "Auto Restore Sesi Saat Dibuka: " + (autoRes ? "ON" : "OFF"),
                autoRes ? "#15803D" : "#475569", v -> {
                    sp.edit().putBoolean(KEY_AUTO_RESTORE, !autoRes).apply();
                    Toast.makeText(act, "Auto Restore: " + (!autoRes ? "ON" : "OFF"), Toast.LENGTH_SHORT).show();
                    if (holder[0] != null) holder[0].dismiss();
                    showHubDialog(act, wv);
                });
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        alp.setMargins(0, dp(act, 6), 0, dp(act, 8));
        root.addView(autoBtn, alp);

        ScrollView sv = new ScrollView(act);
        LinearLayout grid = new LinearLayout(act);
        grid.setOrientation(LinearLayout.VERTICAL);

        TextView sHdr = sectionTitle(act, "🗂 Kartu Sesi & Tab Terakhir (" + sessions.length() + ")");
        grid.addView(sHdr);
        addCardGrid(act, grid, sessions, wv, holder, false);

        TextView bHdr = sectionTitle(act, "★ Bookmark Tersimpan (" + bms.length() + ")");
        grid.addView(bHdr);
        addCardGrid(act, grid, bms, wv, holder, true);

        sv.addView(grid);
        root.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(act, 340)));

        holder[0] = new AlertDialog.Builder(act)
                .setTitle("🗂 Sesi, Tab Grid & Bookmark HTML")
                .setView(root)
                .setNeutralButton("Hapus Sesi", (d, w) -> {
                    sp.edit().putString(KEY_SESSIONS, "[]").apply();
                    Toast.makeText(act, "Riwayat sesi dibersihkan", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Tutup", null)
                .create();
        holder[0].show();
    }

    private static void addCardGrid(Activity act, LinearLayout parent, JSONArray arr, WebView wv,
                                    AlertDialog[] holder, boolean isBookmark) {
        if (arr.length() == 0) {
            TextView empty = new TextView(act);
            empty.setText(isBookmark ? "Belum ada bookmark." : "Belum ada sesi tersimpan.");
            empty.setTextColor(Color.parseColor("#64748B"));
            empty.setTextSize(12f);
            empty.setPadding(dp(act, 6), dp(act, 4), dp(act, 6), dp(act, 8));
            parent.addView(empty);
            return;
        }
        int max = Math.min(arr.length(), 20);
        for (int i = 0; i < max; i += 2) {
            LinearLayout row = new LinearLayout(act);
            row.setOrientation(LinearLayout.HORIZONTAL);
            JSONObject left = arr.optJSONObject(i);
            row.addView(makeCard(act, left, i, wv, holder, isBookmark),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            if (i + 1 < max) {
                JSONObject right = arr.optJSONObject(i + 1);
                View cardR = makeCard(act, right, i + 1, wv, holder, isBookmark);
                LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                rp.setMargins(dp(act, 6), 0, 0, 0);
                row.addView(cardR, rp);
            } else {
                View spacer = new View(act);
                LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(0, 1, 1f);
                spLp.setMargins(dp(act, 6), 0, 0, 0);
                row.addView(spacer, spLp);
            }
            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rowLp.setMargins(0, 0, 0, dp(act, 6));
            parent.addView(row, rowLp);
        }
    }

    private static View makeCard(Activity act, JSONObject o, int idx, WebView wv,
                                 AlertDialog[] holder, boolean isBookmark) {
        LinearLayout card = new LinearLayout(act);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.WHITE);
        bg.setCornerRadius(dp(act, 10));
        bg.setStroke(2, Color.parseColor(isBookmark ? "#F59E0B" : "#CBD5E1"));
        card.setBackground(bg);
        card.setPadding(dp(act, 8), dp(act, 8), dp(act, 8), dp(act, 8));

        final String url = o != null ? o.optString("url", "") : "";
        final String title = o != null ? o.optString("title", hostOf(url)) : "";

        TextView dom = new TextView(act);
        dom.setText((isBookmark ? "★ " : "● ") + hostOf(url));
        dom.setTextColor(Color.parseColor(isBookmark ? "#B45309" : "#0284C7"));
        dom.setTextSize(10.5f);
        dom.setSingleLine(true);
        dom.setEllipsize(TextUtils.TruncateAt.END);
        card.addView(dom);

        TextView ttl = new TextView(act);
        ttl.setText(title);
        ttl.setTextColor(Color.parseColor("#0F172A"));
        ttl.setTypeface(null, Typeface.BOLD);
        ttl.setTextSize(11.5f);
        ttl.setMaxLines(2);
        ttl.setEllipsize(TextUtils.TruncateAt.END);
        ttl.setPadding(0, dp(act, 2), 0, 0);
        card.addView(ttl);

        card.setOnClickListener(v -> {
            if (wv != null && !TextUtils.isEmpty(url)) wv.loadUrl(url);
            if (holder[0] != null) holder[0].dismiss();
        });
        card.setOnLongClickListener(v -> {
            removeEntry(act, isBookmark ? KEY_BOOKMARKS : KEY_SESSIONS, idx);
            Toast.makeText(act, "Item dihapus", Toast.LENGTH_SHORT).show();
            if (holder[0] != null) holder[0].dismiss();
            showHubDialog(act, wv);
            return true;
        });
        return card;
    }

    private static void addBookmark(Context ctx, String url, String title) {
        if (TextUtils.isEmpty(url) || !url.startsWith("http")) {
            Toast.makeText(ctx, "Buka halaman web dulu", Toast.LENGTH_SHORT).show();
            return;
        }
        SharedPreferences sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        JSONArray old = loadArray(sp, KEY_BOOKMARKS);
        for (int i = 0; i < old.length(); i++) {
            JSONObject o = old.optJSONObject(i);
            if (o != null && url.equals(o.optString("url"))) {
                Toast.makeText(ctx, "Sudah ada di bookmark", Toast.LENGTH_SHORT).show();
                return;
            }
        }
        try {
            JSONArray next = new JSONArray();
            next.put(new JSONObject().put("url", url).put("title", TextUtils.isEmpty(title) ? hostOf(url) : title.trim()));
            for (int i = 0; i < old.length(); i++) next.put(old.opt(i));
            sp.edit().putString(KEY_BOOKMARKS, next.toString()).apply();
            Toast.makeText(ctx, "Bookmark disimpan!", Toast.LENGTH_SHORT).show();
        } catch (Throwable ignored) {}
    }

    private static void removeEntry(Context ctx, String key, int removeIdx) {
        SharedPreferences sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        JSONArray old = loadArray(sp, key);
        JSONArray next = new JSONArray();
        for (int i = 0; i < old.length(); i++) {
            if (i != removeIdx) next.put(old.opt(i));
        }
        sp.edit().putString(key, next.toString()).apply();
    }

    public static void exportBookmarksHtml(Activity act) {
        SharedPreferences sp = act.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        JSONArray bms = loadArray(sp, KEY_BOOKMARKS);
        JSONArray src = bms.length() > 0 ? bms : loadArray(sp, KEY_SESSIONS);
        StringBuilder sb = new StringBuilder();
        sb.append("<!DOCTYPE NETSCAPE-Bookmark-file-1>\n");
        sb.append("<META HTTP-EQUIV=\"Content-Type\" CONTENT=\"text/html; charset=UTF-8\">\n");
        sb.append("<TITLE>CYdhSBrowser Bookmarks</TITLE>\n<H1>Bookmarks</H1>\n<DL><p>\n");
        long ts = System.currentTimeMillis() / 1000L;
        for (int i = 0; i < src.length(); i++) {
            JSONObject o = src.optJSONObject(i);
            if (o == null) continue;
            String u = escHtml(o.optString("url", ""));
            String t = escHtml(o.optString("title", u));
            sb.append("    <DT><A HREF=\"").append(u).append("\" ADD_DATE=\"").append(ts).append("\">")
                    .append(t).append("</A>\n");
        }
        sb.append("</DL><p>\n");
        String fn = "CYdhS_Bookmarks.html";
        new Thread(() -> {
            try {
                byte[] bytes = sb.toString().getBytes(StandardCharsets.UTF_8);
                if (Build.VERSION.SDK_INT >= 29) {
                    ContentValues cv = new ContentValues();
                    cv.put(MediaStore.Downloads.DISPLAY_NAME, fn);
                    cv.put(MediaStore.Downloads.MIME_TYPE, "text/html");
                    cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/CYdhSBrowser");
                    ContentResolver cr = act.getContentResolver();
                    Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                    if (uri != null) {
                        try (OutputStream os = cr.openOutputStream(uri)) {
                            if (os != null) os.write(bytes);
                        }
                    }
                } else {
                    File d = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "CYdhSBrowser");
                    if (!d.exists()) d.mkdirs();
                    try (FileOutputStream fos = new FileOutputStream(new File(d, fn))) {
                        fos.write(bytes);
                    }
                }
                act.runOnUiThread(() -> Toast.makeText(act, "Export OK: Download/CYdhSBrowser/" + fn + " (" + src.length() + " item)", Toast.LENGTH_LONG).show());
            } catch (Throwable e) {
                act.runOnUiThread(() -> Toast.makeText(act, "Export gagal: " + e.getMessage(), Toast.LENGTH_LONG).show());
            }
        }).start();
    }

    private static void openImportPicker(Activity act) {
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("text/*");
            act.startActivityForResult(Intent.createChooser(i, "Pilih File Bookmark .html"), REQ_IMPORT_BM);
        } catch (Throwable e) {
            Toast.makeText(act, "File picker gagal: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    public static boolean handleActivityResult(Activity act, int reqCode, int resCode, Intent data) {
        if (reqCode != REQ_IMPORT_BM) return false;
        if (resCode != Activity.RESULT_OK || data == null || data.getData() == null) return true;
        final Uri uri = data.getData();
        new Thread(() -> {
            try (InputStream is = act.getContentResolver().openInputStream(uri)) {
                if (is == null) throw new Exception("File tidak bisa dibuka");
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = is.read(buf)) != -1) bos.write(buf, 0, n);
                String html = new String(bos.toByteArray(), StandardCharsets.UTF_8);

                SharedPreferences sp = act.getSharedPreferences(PREF, Context.MODE_PRIVATE);
                JSONArray existing = loadArray(sp, KEY_BOOKMARKS);
                Map<String, String> merged = new LinkedHashMap<>();
                for (int i = 0; i < existing.length(); i++) {
                    JSONObject o = existing.optJSONObject(i);
                    if (o != null) merged.put(o.optString("url"), o.optString("title"));
                }
                Pattern p = Pattern.compile("<a[^>]*href\\s*=\\s*[\"']([^\"']+)[\"'][^>]*>(.*?)</a>",
                        Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
                Matcher m = p.matcher(html);
                int added = 0;
                while (m.find()) {
                    String u = unescHtml(m.group(1).trim());
                    if (!u.startsWith("http://") && !u.startsWith("https://")) continue;
                    String t = unescHtml(m.group(2).replaceAll("<[^>]+>", "").trim());
                    if (TextUtils.isEmpty(t)) t = hostOf(u);
                    if (!merged.containsKey(u)) {
                        merged.put(u, t);
                        added++;
                    }
                }
                JSONArray out = new JSONArray();
                for (Map.Entry<String, String> e : merged.entrySet()) {
                    out.put(new JSONObject().put("url", e.getKey()).put("title", e.getValue()));
                }
                sp.edit().putString(KEY_BOOKMARKS, out.toString()).apply();
                final int finalAdded = added;
                act.runOnUiThread(() -> Toast.makeText(act, "Import selesai: +" + finalAdded + " bookmark baru", Toast.LENGTH_LONG).show());
            } catch (Throwable e) {
                act.runOnUiThread(() -> Toast.makeText(act, "Import gagal: " + e.getMessage(), Toast.LENGTH_LONG).show());
            }
        }).start();
        return true;
    }

    private static JSONArray loadArray(SharedPreferences sp, String key) {
        try { return new JSONArray(sp.getString(key, "[]")); } catch (Throwable ignored) { return new JSONArray(); }
    }

    private static String hostOf(String url) {
        try {
            String h = Uri.parse(url).getHost();
            return h == null ? url : h.replaceFirst("^www\\.", "").toLowerCase(Locale.ROOT);
        } catch (Throwable ignored) { return url; }
    }

    private static String escHtml(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    private static String unescHtml(String s) {
        return s.replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
                .replace("&quot;", "\"").replace("&#39;", "'");
    }

    private static TextView sectionTitle(Context ctx, String txt) {
        TextView tv = new TextView(ctx);
        tv.setText(txt);
        tv.setTextColor(Color.parseColor("#0F172A"));
        tv.setTypeface(null, Typeface.BOLD);
        tv.setTextSize(12f);
        tv.setPadding(dp(ctx, 2), dp(ctx, 6), dp(ctx, 2), dp(ctx, 6));
        return tv;
    }

    private static Button chipBtn(Context ctx, String txt, String bg, View.OnClickListener click) {
        Button b = new Button(ctx);
        b.setText(txt);
        b.setAllCaps(false);
        b.setTextSize(10.5f);
        b.setTextColor(Color.WHITE);
        b.setMinHeight(0); b.setMinimumHeight(0);
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor(bg));
        gd.setCornerRadius(dp(ctx, 8));
        b.setBackground(gd);
        b.setPadding(dp(ctx, 6), dp(ctx, 7), dp(ctx, 6), dp(ctx, 7));
        b.setOnClickListener(click);
        return b;
    }

    private static int dp(Context ctx, int v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }
}
