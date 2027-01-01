package com.cydhs.browser;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class DownloadHubManager {

    private static final String PREF = "cydhs_dl_hub_v62";
    private static final String KEY_ITEMS = "items";
    private static final int MAX_ITEMS = 40;

    public static void recordDm(Context ctx, long dmId, String name, String url, String mime) {
        try {
            JSONObject o = new JSONObject();
            o.put("type", "dm");
            o.put("dmId", dmId);
            o.put("name", TextUtils.isEmpty(name) ? "file" : name);
            o.put("url", url == null ? "" : url);
            o.put("mime", TextUtils.isEmpty(mime) ? "*/*" : mime);
            o.put("ts", System.currentTimeMillis());
            prepend(ctx, o);
        } catch (Throwable ignored) {}
    }

    public static void recordSavedFile(Context ctx, String name, String uriStr, String filePath, String mime) {
        try {
            JSONObject o = new JSONObject();
            o.put("type", "file");
            o.put("name", TextUtils.isEmpty(name) ? "file" : name);
            o.put("uri", uriStr == null ? "" : uriStr);
            o.put("path", filePath == null ? "" : filePath);
            o.put("mime", TextUtils.isEmpty(mime) ? "*/*" : mime);
            o.put("ts", System.currentTimeMillis());
            prepend(ctx, o);
        } catch (Throwable ignored) {}
    }

    public static void recordExternal(Context ctx, String url, String name, String mime) {
        try {
            JSONObject o = new JSONObject();
            o.put("type", "ext");
            o.put("name", TextUtils.isEmpty(name) ? "file" : name);
            o.put("url", url == null ? "" : url);
            o.put("mime", TextUtils.isEmpty(mime) ? "*/*" : mime);
            o.put("ts", System.currentTimeMillis());
            prepend(ctx, o);
        } catch (Throwable ignored) {}
    }

    public static void enqueueUrl(Context ctx, String url, String suggestedName, String mime) {
        try {
            DownloadManager dm = (DownloadManager) ctx.getSystemService(Context.DOWNLOAD_SERVICE);
            if (dm == null) throw new Exception("DownloadManager tidak tersedia");
            DownloadManager.Request req = new DownloadManager.Request(Uri.parse(url));
            req.setTitle(suggestedName);
            req.setDescription("CYdhSBrowser");
            req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            if (!TextUtils.isEmpty(mime) && !"*/*".equals(mime)) req.setMimeType(mime);
            req.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "CYdhSBrowser/" + suggestedName);
            long id = dm.enqueue(req);
            recordDm(ctx, id, suggestedName, url, mime);
            Toast.makeText(ctx, "Mengunduh: " + suggestedName, Toast.LENGTH_SHORT).show();
        } catch (Throwable e) {
            Toast.makeText(ctx, "Gagal mulai download: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    public static void showDialog(Activity act) {
        if (act == null || act.isFinishing() || (Build.VERSION.SDK_INT >= 17 && act.isDestroyed())) return;
        JSONArray arr = load(act);
        ScrollView sv = new ScrollView(act);
        LinearLayout list = new LinearLayout(act);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setBackgroundColor(Color.parseColor("#F1F5F9"));
        int p = dp(act, 10);
        list.setPadding(p, p, p, p);

        if (arr.length() == 0) {
            TextView empty = new TextView(act);
            empty.setText("Belum ada riwayat download di sesi ini.");
            empty.setTextColor(Color.parseColor("#475569"));
            empty.setPadding(p, p, p, p);
            list.addView(empty);
        } else {
            DownloadManager dm = (DownloadManager) act.getSystemService(Context.DOWNLOAD_SERVICE);
            SimpleDateFormat sdf = new SimpleDateFormat("dd/MM HH:mm", Locale.US);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                final int idx = i;
                final JSONObject item = o;
                String statusTxt = "Tersimpan";
                String color = "#15803D";
                String type = o.optString("type", "file");
                long dmId = o.optLong("dmId", -1L);
                if ("dm".equals(type) && dm != null && dmId > 0) {
                    int[] st = queryDm(dm, dmId);
                    if (st[0] == DownloadManager.STATUS_RUNNING || st[0] == DownloadManager.STATUS_PENDING) {
                        statusTxt = "Mengunduh " + st[1] + "%";
                        color = "#0284C7";
                    } else if (st[0] == DownloadManager.STATUS_PAUSED) {
                        statusTxt = "Dijeda " + st[1] + "%";
                        color = "#D97706";
                    } else if (st[0] == DownloadManager.STATUS_FAILED) {
                        statusTxt = "Gagal";
                        color = "#DC2626";
                    } else if (st[0] == DownloadManager.STATUS_SUCCESSFUL) {
                        statusTxt = "Selesai";
                        color = "#15803D";
                    } else {
                        statusTxt = "Dicatat";
                        color = "#64748B";
                    }
                } else if ("ext".equals(type)) {
                    statusTxt = "Via downloader";
                    color = "#475569";
                }

                LinearLayout card = new LinearLayout(act);
                card.setOrientation(LinearLayout.VERTICAL);
                GradientDrawable gd = new GradientDrawable();
                gd.setColor(Color.WHITE);
                gd.setCornerRadius(dp(act, 10));
                gd.setStroke(2, Color.parseColor("#CBD5E1"));
                card.setBackground(gd);
                card.setPadding(dp(act, 10), dp(act, 8), dp(act, 10), dp(act, 8));

                TextView nm = new TextView(act);
                nm.setText(o.optString("name", "file"));
                nm.setTextColor(Color.parseColor("#0F172A"));
                nm.setTypeface(null, Typeface.BOLD);
                nm.setTextSize(12.5f);
                nm.setSingleLine(true);
                nm.setEllipsize(TextUtils.TruncateAt.MIDDLE);
                card.addView(nm);

                TextView meta = new TextView(act);
                meta.setText(statusTxt + " • " + sdf.format(new Date(o.optLong("ts", 0L))));
                meta.setTextColor(Color.parseColor(color));
                meta.setTextSize(11f);
                card.addView(meta);

                card.setOnClickListener(v -> showItemActions(act, item, idx));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.setMargins(0, 0, 0, dp(act, 6));
                list.addView(card, lp);
            }
        }
        sv.addView(list);

        new AlertDialog.Builder(act)
                .setTitle("⬇ Manajer Download In-App")
                .setView(sv)
                .setNeutralButton("Bersihkan", (d, w) -> {
                    act.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putString(KEY_ITEMS, "[]").apply();
                    Toast.makeText(act, "Daftar download dibersihkan", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Tutup", null)
                .show();
    }

    private static void showItemActions(Activity act, JSONObject item, int idx) {
        String url = item.optString("url", "");
        String mime = item.optString("mime", "*/*");
        String name = item.optString("name", "file");
        String[] opts = {"📂 Buka File", "📤 Bagikan File", "↻ Unduh Ulang (Retry)", "🗑 Hapus dari Daftar"};
        new AlertDialog.Builder(act)
                .setTitle(name)
                .setItems(opts, (d, i) -> {
                    if (i == 0) openOrShare(act, item, false);
                    else if (i == 1) openOrShare(act, item, true);
                    else if (i == 2) {
                        if (url.startsWith("http")) enqueueUrl(act, url, name, mime);
                        else Toast.makeText(act, "URL tidak bisa diunduh ulang", Toast.LENGTH_SHORT).show();
                    } else if (i == 3) {
                        removeAt(act, idx);
                        Toast.makeText(act, "Dihapus dari daftar", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    private static void openOrShare(Activity act, JSONObject item, boolean share) {
        try {
            Uri uri = null;
            String type = item.optString("type", "file");
            if ("dm".equals(type)) {
                DownloadManager dm = (DownloadManager) act.getSystemService(Context.DOWNLOAD_SERVICE);
                long id = item.optLong("dmId", -1L);
                if (dm != null && id > 0) uri = dm.getUriForDownloadedFile(id);
            } else {
                String u = item.optString("uri", "");
                if (!TextUtils.isEmpty(u)) uri = Uri.parse(u);
                String p = item.optString("path", "");
                if (uri == null && !TextUtils.isEmpty(p)) {
                    File f = new File(p);
                    if (f.exists()) {
                        uri = FileProvider.getUriForFile(act, act.getPackageName() + ".fileprovider", f);
                    }
                }
            }
            if (uri == null) {
                Toast.makeText(act, "File belum selesai atau tidak ditemukan", Toast.LENGTH_SHORT).show();
                return;
            }
            String mime = item.optString("mime", "*/*");
            if (share) {
                Intent si = new Intent(Intent.ACTION_SEND);
                si.setType(mime);
                si.putExtra(Intent.EXTRA_STREAM, uri);
                si.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                act.startActivity(Intent.createChooser(si, "Bagikan File"));
            } else {
                Intent vi = new Intent(Intent.ACTION_VIEW);
                vi.setDataAndType(uri, mime);
                vi.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                act.startActivity(vi);
            }
        } catch (ActivityNotFoundException e) {
            Toast.makeText(act, "Tidak ada aplikasi untuk membuka jenis file ini", Toast.LENGTH_SHORT).show();
        } catch (Throwable e) {
            Toast.makeText(act, "Gagal membuka file: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private static int[] queryDm(DownloadManager dm, long id) {
        try (Cursor c = dm.query(new DownloadManager.Query().setFilterById(id))) {
            if (c != null && c.moveToFirst()) {
                int si = c.getColumnIndex(DownloadManager.COLUMN_STATUS);
                int di = c.getColumnIndex(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR);
                int ti = c.getColumnIndex(DownloadManager.COLUMN_TOTAL_SIZE_BYTES);
                int st = si >= 0 ? c.getInt(si) : 0;
                long dl = di >= 0 ? c.getLong(di) : 0;
                long tot = ti >= 0 ? c.getLong(ti) : 0;
                int pct = tot > 0 ? (int) Math.min(100, (dl * 100L) / tot) : 0;
                return new int[]{st, pct};
            }
        } catch (Throwable ignored) {}
        return new int[]{0, 0};
    }

    private static void prepend(Context ctx, JSONObject obj) {
        SharedPreferences sp = ctx.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
        JSONArray old = load(ctx);
        JSONArray next = new JSONArray();
        next.put(obj);
        for (int i = 0; i < old.length() && next.length() < MAX_ITEMS; i++) {
            next.put(old.opt(i));
        }
        sp.edit().putString(KEY_ITEMS, next.toString()).apply();
    }

    private static void removeAt(Context ctx, int idx) {
        SharedPreferences sp = ctx.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
        JSONArray old = load(ctx);
        JSONArray next = new JSONArray();
        for (int i = 0; i < old.length(); i++) {
            if (i != idx) next.put(old.opt(i));
        }
        sp.edit().putString(KEY_ITEMS, next.toString()).apply();
    }

    private static JSONArray load(Context ctx) {
        try {
            return new JSONArray(ctx.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE)
                    .getString(KEY_ITEMS, "[]"));
        } catch (Throwable ignored) {
            return new JSONArray();
        }
    }

    private static int dp(Context ctx, int v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }
}
