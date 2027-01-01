package com.cydhs.browser;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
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
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.URLUtil;
import android.webkit.WebView;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

public class DownloadQueueManager {

    public interface SimpleCallback {
        void onResult(boolean ok, String label);
    }

    public static final String ST_QUEUED = "QUEUED";
    public static final String ST_RUNNING = "RUNNING";
    public static final String ST_PAUSED = "PAUSED";
    public static final String ST_DONE = "DONE";
    public static final String ST_FAILED = "FAILED";
    public static final String ST_CANCELED = "CANCELED";

    public static class Task {
        public String id;
        public String title;
        public String url;
        public String mode;
        public String status;
        public int progress;
        public long downloaded;
        public long total;
        public String localPath;
        public String mime;
        public String referer;
        public String ua;
        public String error;
        public long createdAt;

        JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("id", id);
                o.put("title", title);
                o.put("url", url);
                o.put("mode", mode);
                o.put("status", status);
                o.put("progress", progress);
                o.put("downloaded", downloaded);
                o.put("total", total);
                o.put("localPath", localPath);
                o.put("mime", mime);
                o.put("referer", referer);
                o.put("ua", ua);
                o.put("error", error);
                o.put("createdAt", createdAt);
            } catch (Throwable ignored) {}
            return o;
        }

        static Task fromJson(JSONObject o) {
            Task t = new Task();
            t.id = o.optString("id", UUID.randomUUID().toString().substring(0, 8));
            t.title = o.optString("title", "media");
            t.url = o.optString("url", "");
            t.mode = o.optString("mode", "direct");
            t.status = o.optString("status", ST_FAILED);
            t.progress = o.optInt("progress", 0);
            t.downloaded = o.optLong("downloaded", 0L);
            t.total = o.optLong("total", 0L);
            t.localPath = o.optString("localPath", "");
            t.mime = o.optString("mime", "application/octet-stream");
            t.referer = o.optString("referer", "");
            t.ua = o.optString("ua", "");
            t.error = o.optString("error", "");
            t.createdAt = o.optLong("createdAt", System.currentTimeMillis());
            return t;
        }
    }

    private static class RowHolder {
        TextView title;
        TextView meta;
        ProgressBar pb;
        String boundStatus;
    }

    private static final String PREF = "cydhs_dl_queue";
    private static final String KEY_ITEMS = "items";
    private static final Object LOCK = new Object();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final List<Task> TASKS = new ArrayList<>();
    private static final Map<String, AtomicBoolean> PAUSE_FLAGS = new ConcurrentHashMap<>();
    private static final Map<String, AtomicBoolean> CANCEL_FLAGS = new ConcurrentHashMap<>();
    private static volatile boolean loaded = false;

    public static void init(Context ctx) {
        if (loaded) return;
        synchronized (LOCK) {
            if (loaded) return;
            SharedPreferences sp = ctx.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
            String raw = sp.getString(KEY_ITEMS, "[]");
            try {
                JSONArray arr = new JSONArray(raw);
                for (int i = 0; i < arr.length() && i < 80; i++) {
                    Task t = Task.fromJson(arr.getJSONObject(i));
                    if (ST_RUNNING.equals(t.status)) {
                        t.status = t.mode.startsWith("direct") ? ST_PAUSED : ST_FAILED;
                        if (ST_FAILED.equals(t.status)) t.error = "Terputus saat aplikasi ditutup";
                    }
                    TASKS.add(t);
                }
            } catch (Throwable ignored) {}
            loaded = true;
        }
    }

    private static void persist(Context ctx) {
        try {
            JSONArray arr = new JSONArray();
            synchronized (LOCK) {
                int lim = Math.min(80, TASKS.size());
                for (int i = 0; i < lim; i++) arr.put(TASKS.get(i).toJson());
            }
            ctx.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE)
                    .edit().putString(KEY_ITEMS, arr.toString()).apply();
        } catch (Throwable ignored) {}
    }

    private static Task findTask(String id) {
        synchronized (LOCK) {
            for (Task t : TASKS) {
                if (t.id.equals(id)) return t;
            }
        }
        return null;
    }

    public static String registerExternalTask(Context ctx, String title, String url, String mode, String ua) {
        init(ctx);
        Task t = new Task();
        t.id = "q_" + UUID.randomUUID().toString().substring(0, 8);
        t.title = TextUtils.isEmpty(title) ? "Media" : title;
        t.url = url != null ? url : "";
        t.mode = TextUtils.isEmpty(mode) ? "ytdlp" : mode;
        t.status = ST_RUNNING;
        t.progress = -1;
        t.ua = ua != null ? ua : "";
        t.createdAt = System.currentTimeMillis();
        synchronized (LOCK) {
            TASKS.add(0, t);
            if (TASKS.size() > 80) TASKS.remove(TASKS.size() - 1);
        }
        persist(ctx);
        return t.id;
    }

    public static void updateProgress(Context ctx, String id, int pct, long downloaded, long total) {
        Task t = findTask(id);
        if (t == null) return;
        t.status = ST_RUNNING;
        t.progress = pct;
        if (downloaded >= 0) t.downloaded = downloaded;
        if (total >= 0) t.total = total;
    }

    public static void markDone(Context ctx, String id, String title, String localUriOrPath, String mime) {
        Task t = findTask(id);
        if (t == null) return;
        t.status = ST_DONE;
        t.progress = 100;
        if (!TextUtils.isEmpty(title)) t.title = title;
        if (!TextUtils.isEmpty(localUriOrPath)) t.localPath = localUriOrPath;
        if (!TextUtils.isEmpty(mime)) t.mime = mime;
        t.error = "";
        persist(ctx);
    }

    public static void markFailed(Context ctx, String id, String err) {
        Task t = findTask(id);
        if (t == null) return;
        t.status = ST_FAILED;
        t.error = err != null ? err : "Gagal";
        persist(ctx);
    }

    public static void markCanceled(Context ctx, String id) {
        Task t = findTask(id);
        if (t == null) return;
        t.status = ST_CANCELED;
        persist(ctx);
    }

    public static void enqueueDirect(Context ctx, WebView webView, String url, String cd, String mime, SimpleCallback cb) {
        init(ctx);
        String ref = null;
        String ua = null;
        if (Looper.myLooper() == Looper.getMainLooper() && webView != null) {
            ref = webView.getUrl();
            ua = webView.getSettings().getUserAgentString();
        }
        String safeMime = TextUtils.isEmpty(mime) ? "application/octet-stream" : mime;
        int semi = safeMime.indexOf(';');
        if (semi > 0) safeMime = safeMime.substring(0, semi).trim();
        String guessed = URLUtil.guessFileName(url, cd, safeMime);
        if (TextUtils.isEmpty(guessed)) guessed = "media_" + System.currentTimeMillis() + ".mp4";
        guessed = guessed.replaceAll("[\\\\/:*?\"<>|\\r\\n]", "_");

        Task t = new Task();
        t.id = "d_" + UUID.randomUUID().toString().substring(0, 8);
        t.title = guessed;
        t.url = url;
        t.mode = "direct";
        t.status = ST_RUNNING;
        t.progress = 0;
        t.mime = safeMime;
        t.referer = ref != null ? ref : "";
        t.ua = ua != null ? ua : "";
        t.createdAt = System.currentTimeMillis();
        synchronized (LOCK) {
            TASKS.add(0, t);
            if (TASKS.size() > 80) TASKS.remove(TASKS.size() - 1);
        }
        persist(ctx);
        MAIN.post(() -> Toast.makeText(ctx.getApplicationContext(), "Masuk antrean: " + t.title, Toast.LENGTH_SHORT).show());
        startDirectWorker(ctx.getApplicationContext(), t, cb);
    }

    private static File partFile(Context ctx, String id) {
        File base = ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
        if (base == null) base = ctx.getFilesDir();
        if (!base.exists()) base.mkdirs();
        return new File(base, "part_" + id + ".bin");
    }

    private static void startDirectWorker(Context appCtx, Task t, SimpleCallback cb) {
        AtomicBoolean pauseFlag = new AtomicBoolean(false);
        AtomicBoolean cancelFlag = new AtomicBoolean(false);
        PAUSE_FLAGS.put(t.id, pauseFlag);
        CANCEL_FLAGS.put(t.id, cancelFlag);
        t.status = ST_RUNNING;
        persist(appCtx);

        new Thread(() -> {
            File part = partFile(appCtx, t.id);
            HttpURLConnection conn = null;
            InputStream in = null;
            FileOutputStream fos = null;
            try {
                long existing = part.exists() ? part.length() : 0L;
                String currentUrl = t.url;
                for (int hop = 0; hop < 6; hop++) {
                    conn = (HttpURLConnection) new URL(currentUrl).openConnection();
                    conn.setConnectTimeout(15000);
                    conn.setReadTimeout(25000);
                    conn.setInstanceFollowRedirects(false);
                    String ck = CookieManager.getInstance().getCookie(currentUrl);
                    if (!TextUtils.isEmpty(ck)) conn.setRequestProperty("Cookie", ck);
                    if (!TextUtils.isEmpty(t.ua)) conn.setRequestProperty("User-Agent", t.ua);
                    if (!TextUtils.isEmpty(t.referer)) conn.setRequestProperty("Referer", t.referer);
                    if (existing > 0L) conn.setRequestProperty("Range", "bytes=" + existing + "-");
                    int code = conn.getResponseCode();
                    if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                        String loc = conn.getHeaderField("Location");
                        conn.disconnect();
                        if (TextUtils.isEmpty(loc)) throw new Exception("Redirect kosong");
                        currentUrl = new URL(new URL(currentUrl), loc).toString();
                        continue;
                    }
                    if (code == 200) {
                        existing = 0L;
                        t.total = conn.getContentLengthLong();
                    } else if (code == 206) {
                        long rem = conn.getContentLengthLong();
                        t.total = rem > 0 ? existing + rem : t.total;
                    } else if (code == 416 && existing > 0) {
                        break; // sudah lengkap
                    } else {
                        throw new Exception("HTTP " + code);
                    }
                    String svMime = conn.getContentType();
                    if (!TextUtils.isEmpty(svMime) && "application/octet-stream".equals(t.mime)) {
                        int semi = svMime.indexOf(';');
                        t.mime = semi > 0 ? svMime.substring(0, semi).trim() : svMime.trim();
                    }
                    in = conn.getInputStream();
                    fos = new FileOutputStream(part, existing > 0L);
                    byte[] buf = new byte[16384];
                    int n;
                    long got = existing;
                    long lastSave = 0L;
                    while ((n = in.read(buf)) != -1) {
                        if (cancelFlag.get()) {
                            fos.close(); fos = null;
                            part.delete();
                            markCanceled(appCtx, t.id);
                            if (cb != null) cb.onResult(false, "Dibatalkan: " + t.title);
                            return;
                        }
                        if (pauseFlag.get()) {
                            fos.flush(); fos.close(); fos = null;
                            t.downloaded = got;
                            t.progress = t.total > 0 ? (int) Math.min(99, got * 100 / t.total) : -1;
                            t.status = ST_PAUSED;
                            persist(appCtx);
                            MAIN.post(() -> Toast.makeText(appCtx, "Dijeda: " + t.title, Toast.LENGTH_SHORT).show());
                            return;
                        }
                        fos.write(buf, 0, n);
                        got += n;
                        t.downloaded = got;
                        t.progress = t.total > 0 ? (int) Math.min(99, got * 100 / t.total) : -1;
                        long now = System.currentTimeMillis();
                        if (now - lastSave > 2000L) {
                            lastSave = now;
                            persist(appCtx);
                        }
                    }
                    fos.flush();
                    fos.close(); fos = null;
                    break;
                }
                if (!part.exists() || part.length() == 0) throw new Exception("File kosong");
                String exported = exportToPublicDownloads(appCtx, part, t.title, t.mime);
                part.delete();
                t.downloaded = t.total > 0 ? t.total : t.downloaded;
                markDone(appCtx, t.id, t.title, exported, t.mime);
                MAIN.post(() -> Toast.makeText(appCtx, "Selesai: " + t.title, Toast.LENGTH_SHORT).show());
                if (cb != null) cb.onResult(true, t.title);
            } catch (Throwable e) {
                t.status = ST_FAILED;
                t.error = e.getMessage() != null ? e.getMessage() : "Error";
                persist(appCtx);
                MAIN.post(() -> Toast.makeText(appCtx, "Gagal: " + t.title + " (" + t.error + ")", Toast.LENGTH_LONG).show());
                if (cb != null) cb.onResult(false, t.title + " - " + t.error);
            } finally {
                if (in != null) { try { in.close(); } catch (Throwable ignored) {} }
                if (fos != null) { try { fos.close(); } catch (Throwable ignored) {} }
                if (conn != null) conn.disconnect();
                PAUSE_FLAGS.remove(t.id);
                CANCEL_FLAGS.remove(t.id);
            }
        }).start();
    }

    private static String exportToPublicDownloads(Context ctx, File src, String fileName, String mime) throws Exception {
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
            try (FileInputStream fis = new FileInputStream(src); OutputStream os = cr.openOutputStream(uri)) {
                if (os == null) throw new Exception("OutputStream null");
                byte[] buf = new byte[16384];
                int n;
                while ((n = fis.read(buf)) != -1) os.write(buf, 0, n);
            }
            ContentValues done = new ContentValues();
            done.put(MediaStore.Downloads.IS_PENDING, 0);
            cr.update(uri, done, null, null);
            return uri.toString();
        } else {
            File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "CYdhSBrowser");
            if (!dir.exists()) dir.mkdirs();
            File dst = new File(dir, fileName);
            try (FileInputStream fis = new FileInputStream(src); FileOutputStream fos = new FileOutputStream(dst)) {
                byte[] buf = new byte[16384];
                int n;
                while ((n = fis.read(buf)) != -1) fos.write(buf, 0, n);
            }
            return dst.getAbsolutePath();
        }
    }

    private static int dp(Context ctx, int v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }

    private static String fmtBytes(long b) {
        if (b <= 0) return "";
        if (b >= 1024 * 1024) return String.format(Locale.US, "%.1f MB", b / (1024.0 * 1024.0));
        return (b / 1024) + " KB";
    }

    public static void showQueueDialog(Activity activity) {
        init(activity);
        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#F8FAFC"));
        root.setPadding(dp(activity, 12), dp(activity, 10), dp(activity, 12), dp(activity, 8));

        LinearLayout header = new LinearLayout(activity);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView stats = new TextView(activity);
        stats.setTextColor(Color.parseColor("#334155"));
        stats.setTextSize(12f);
        header.addView(stats, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button folderBtn = new Button(activity);
        folderBtn.setText("Folder Download");
        folderBtn.setAllCaps(false);
        folderBtn.setTextSize(11.5f);
        folderBtn.setOnClickListener(v -> showFolderBrowser(activity));
        header.addView(folderBtn);
        root.addView(header);

        ScrollView sv = new ScrollView(activity);
        LinearLayout list = new LinearLayout(activity);
        list.setOrientation(LinearLayout.VERTICAL);
        sv.addView(list);
        root.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 360)));

        Map<String, RowHolder> holders = new HashMap<>();
        final int[] lastCount = {-1};

        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle("Antrean Download CYdhSBrowser")
                .setView(root)
                .setNeutralButton("Bersihkan Selesai", (d, w) -> {
                    synchronized (LOCK) {
                        TASKS.removeIf(t -> ST_DONE.equals(t.status) || ST_CANCELED.equals(t.status));
                    }
                    persist(activity);
                    Toast.makeText(activity, "Riwayat selesai dibersihkan", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Tutup", null)
                .create();

        Runnable refresh = new Runnable() {
            @Override
            public void run() {
                if (!dialog.isShowing()) return;
                List<Task> snap;
                synchronized (LOCK) { snap = new ArrayList<>(TASKS); }
                int runC = 0, doneC = 0, failC = 0;
                boolean needRebuild = snap.size() != lastCount[0];
                for (Task t : snap) {
                    if (ST_RUNNING.equals(t.status)) runC++;
                    else if (ST_DONE.equals(t.status)) doneC++;
                    else if (ST_FAILED.equals(t.status)) failC++;
                    RowHolder h = holders.get(t.id);
                    if (h == null || !t.status.equals(h.boundStatus)) needRebuild = true;
                }
                stats.setText("Aktif: " + runC + "  |  Selesai: " + doneC + "  |  Gagal: " + failC);

                if (needRebuild) {
                    list.removeAllViews();
                    holders.clear();
                    lastCount[0] = snap.size();
                    if (snap.isEmpty()) {
                        TextView empty = new TextView(activity);
                        empty.setText("Belum ada unduhan di antrean.");
                        empty.setTextColor(Color.parseColor("#64748B"));
                        empty.setPadding(dp(activity, 6), dp(activity, 20), dp(activity, 6), dp(activity, 20));
                        list.addView(empty);
                    }
                    for (Task t : snap) {
                        list.addView(buildRow(activity, t, holders));
                    }
                } else {
                    for (Task t : snap) {
                        RowHolder h = holders.get(t.id);
                        if (h == null) continue;
                        h.pb.setIndeterminate(ST_RUNNING.equals(t.status) && t.progress < 0);
                        if (t.progress >= 0) h.pb.setProgress(t.progress);
                        h.meta.setText(metaText(t));
                    }
                }
                MAIN.postDelayed(this, 1000L);
            }
        };

        dialog.setOnDismissListener(d -> MAIN.removeCallbacks(refresh));
        dialog.show();
        MAIN.post(refresh);
    }

    private static String metaText(Task t) {
        String p = t.progress >= 0 ? (t.progress + "%") : "...";
        String sz = fmtBytes(t.downloaded) + (t.total > 0 ? " / " + fmtBytes(t.total) : "");
        String st = t.status;
        if (ST_FAILED.equals(st) && !TextUtils.isEmpty(t.error)) return st + " • " + t.error;
        return st + " • " + t.mode + " • " + p + (sz.isEmpty() ? "" : " (" + sz + ")");
    }

    private static View buildRow(Activity act, Task t, Map<String, RowHolder> holders) {
        LinearLayout card = new LinearLayout(act);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundColor(Color.WHITE);
        card.setPadding(dp(act, 10), dp(act, 8), dp(act, 10), dp(act, 8));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.setMargins(0, 0, 0, dp(act, 8));
        card.setLayoutParams(clp);

        TextView title = new TextView(act);
        title.setText(t.title);
        title.setTextColor(Color.parseColor("#0F172A"));
        title.setTypeface(null, Typeface.BOLD);
        title.setTextSize(13f);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        card.addView(title);

        ProgressBar pb = new ProgressBar(act, null, android.R.attr.progressBarStyleHorizontal);
        pb.setMax(100);
        pb.setIndeterminate(ST_RUNNING.equals(t.status) && t.progress < 0);
        if (t.progress >= 0) pb.setProgress(t.progress);
        card.addView(pb, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(act, 10)));

        TextView meta = new TextView(act);
        meta.setText(metaText(t));
        meta.setTextColor(ST_FAILED.equals(t.status) ? Color.parseColor("#B91C1C") : Color.parseColor("#475569"));
        meta.setTextSize(11.5f);
        meta.setMaxLines(2);
        card.addView(meta);

        LinearLayout actions = new LinearLayout(act);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        if (ST_RUNNING.equals(t.status)) {
            if ("direct".equals(t.mode)) {
                addRowBtn(act, actions, "Pause", v -> {
                    AtomicBoolean pf = PAUSE_FLAGS.get(t.id);
                    if (pf != null) pf.set(true);
                });
            }
            addRowBtn(act, actions, "Batal", v -> {
                if ("direct".equals(t.mode)) {
                    AtomicBoolean cf = CANCEL_FLAGS.get(t.id);
                    if (cf != null) cf.set(true);
                } else {
                    EmbeddedMediaEngine.cancelActive(act);
                    markCanceled(act, t.id);
                }
            });
        } else if (ST_PAUSED.equals(t.status)) {
            addRowBtn(act, actions, "Resume", v -> startDirectWorker(act.getApplicationContext(), t, null));
            addRowBtn(act, actions, "Hapus", v -> removeTask(act, t));
        } else if (ST_FAILED.equals(t.status) || ST_CANCELED.equals(t.status)) {
            addRowBtn(act, actions, "Retry", v -> {
                if ("direct".equals(t.mode)) {
                    startDirectWorker(act.getApplicationContext(), t, null);
                } else if (!TextUtils.isEmpty(t.url)) {
                    EmbeddedMediaEngine.startDownload(act, t.url, t.ua, t.mode, null);
                }
            });
            addRowBtn(act, actions, "Hapus", v -> removeTask(act, t));
        } else if (ST_DONE.equals(t.status)) {
            addRowBtn(act, actions, "Buka", v -> openFileRef(act, t.localPath, t.mime));
            addRowBtn(act, actions, "Hapus List", v -> removeTask(act, t));
        }
        card.addView(actions);

        RowHolder rh = new RowHolder();
        rh.title = title;
        rh.meta = meta;
        rh.pb = pb;
        rh.boundStatus = t.status;
        holders.put(t.id, rh);
        return card;
    }

    private static void addRowBtn(Context ctx, LinearLayout row, String txt, View.OnClickListener click) {
        Button b = new Button(ctx);
        b.setText(txt);
        b.setAllCaps(false);
        b.setTextSize(11f);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setPadding(dp(ctx, 10), dp(ctx, 4), dp(ctx, 10), dp(ctx, 4));
        b.setOnClickListener(click);
        row.addView(b);
    }

    private static void removeTask(Context ctx, Task t) {
        try { partFile(ctx, t.id).delete(); } catch (Throwable ignored) {}
        synchronized (LOCK) { TASKS.remove(t); }
        persist(ctx);
    }

    private static void openFileRef(Activity act, String ref, String mime) {
        if (TextUtils.isEmpty(ref)) {
            Toast.makeText(act, "Lokasi file belum tersimpan", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            Uri uri = ref.startsWith("content://") ? Uri.parse(ref) : Uri.fromFile(new File(ref));
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(uri, TextUtils.isEmpty(mime) ? "*/*" : mime);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            act.startActivity(i);
        } catch (Throwable e) {
            Toast.makeText(act, "Buka di File Manager: Download/CYdhSBrowser/", Toast.LENGTH_LONG).show();
        }
    }

    public static void showFolderBrowser(Activity activity) {
        List<String> labels = new ArrayList<>();
        List<Uri> uris = new ArrayList<>();
        List<String> mimes = new ArrayList<>();
        List<File> legacyFiles = new ArrayList<>();
        SimpleDateFormat sdf = new SimpleDateFormat("dd/MM HH:mm", Locale.getDefault());

        if (Build.VERSION.SDK_INT >= 29) {
            String[] proj = new String[]{
                    MediaStore.Downloads._ID,
                    MediaStore.Downloads.DISPLAY_NAME,
                    MediaStore.Downloads.SIZE,
                    MediaStore.Downloads.MIME_TYPE,
                    MediaStore.Downloads.DATE_MODIFIED
            };
            String sel = MediaStore.Downloads.RELATIVE_PATH + " LIKE ?";
            String[] args = new String[]{"%CYdhSBrowser%"};
            try (Cursor c = activity.getContentResolver().query(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI, proj, sel, args,
                    MediaStore.Downloads.DATE_MODIFIED + " DESC")) {
                if (c != null) {
                    while (c.moveToNext()) {
                        long id = c.getLong(0);
                        String name = c.getString(1);
                        long sz = c.getLong(2);
                        String mime = c.getString(3);
                        long mod = c.getLong(4) * 1000L;
                        uris.add(ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, id));
                        mimes.add(mime != null ? mime : "*/*");
                        labels.add(name + "\n" + fmtBytes(sz) + " • " + sdf.format(new Date(mod)));
                    }
                }
            } catch (Throwable ignored) {}
        } else {
            File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "CYdhSBrowser");
            File[] files = dir.listFiles();
            if (files != null) {
                for (File f : files) {
                    if (!f.isFile()) continue;
                    legacyFiles.add(f);
                    uris.add(Uri.fromFile(f));
                    mimes.add("*/*");
                    labels.add(f.getName() + "\n" + fmtBytes(f.length()) + " • " + sdf.format(new Date(f.lastModified())));
                }
            }
        }

        if (labels.isEmpty()) {
            Toast.makeText(activity, "Folder Download/CYdhSBrowser masih kosong", Toast.LENGTH_SHORT).show();
            return;
        }

        new AlertDialog.Builder(activity)
                .setTitle("Folder Download/CYdhSBrowser (" + labels.size() + ")")
                .setItems(labels.toArray(new String[0]), (d, idx) -> {
                    Uri u = uris.get(idx);
                    String m = mimes.get(idx);
                    new AlertDialog.Builder(activity)
                            .setTitle(labels.get(idx).split("\n")[0])
                            .setItems(new String[]{"Buka File", "Bagikan", "Hapus Permanen"}, (dd, actIdx) -> {
                                if (actIdx == 0) {
                                    openFileRef(activity, u.toString(), m);
                                } else if (actIdx == 1) {
                                    try {
                                        Intent si = new Intent(Intent.ACTION_SEND);
                                        si.setType(m);
                                        si.putExtra(Intent.EXTRA_STREAM, u);
                                        si.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                                        activity.startActivity(Intent.createChooser(si, "Bagikan"));
                                    } catch (Throwable ignored) {}
                                } else {
                                    try {
                                        if (Build.VERSION.SDK_INT >= 29) {
                                            activity.getContentResolver().delete(u, null, null);
                                        } else if (idx < legacyFiles.size()) {
                                            legacyFiles.get(idx).delete();
                                        }
                                        Toast.makeText(activity, "File dihapus", Toast.LENGTH_SHORT).show();
                                    } catch (Throwable e) {
                                        Toast.makeText(activity, "Gagal hapus: " + e.getMessage(), Toast.LENGTH_SHORT).show();
                                    }
                                }
                            }).show();
                })
                .setNegativeButton("Tutup", null)
                .show();
    }
}
