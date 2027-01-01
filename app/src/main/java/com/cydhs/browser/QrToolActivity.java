package com.cydhs.browser;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.hardware.Camera;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebView;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.EncodeHintType;
import com.google.zxing.LuminanceSource;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.PlanarYUVLuminanceSource;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.Result;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

public class QrToolActivity extends Activity {

    public static final int REQ_QR_SCAN = 5056;
    private static final int REQ_PICK_IMG = 5057;
    private static final int REQ_CAM_PERM = 5058;
    public static final String EXTRA_TEXT = "qr_text";
    public static final String EXTRA_RESULT = "qr_result";

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private final Object camLock = new Object();
    private final AtomicBoolean decoding = new AtomicBoolean(false);
    private final AtomicBoolean scanLocked = new AtomicBoolean(false);

    private LinearLayout genPane;
    private LinearLayout scanPane;
    private ImageView qrView;
    private EditText textEt;
    private Bitmap currentBmp;

    private Camera camera;
    private SurfaceHolder camHolder;
    private boolean surfaceReady = false;
    private int previewW = 0;
    private int previewH = 0;

    public static boolean handleScanResult(Activity act, int reqCode, int resCode, Intent data) {
        if (reqCode != REQ_QR_SCAN) return false;
        if (resCode != RESULT_OK || data == null) return true;
        String val = data.getStringExtra(EXTRA_RESULT);
        if (TextUtils.isEmpty(val)) return true;
        WebView wv = SleepTimerManager.getActiveWebView();
        if (wv != null) {
            wv.loadUrl(SearchEngineHelper.resolveInput(act, val));
            Toast.makeText(act, "QR dibuka: " + val, Toast.LENGTH_SHORT).show();
        } else {
            ClipboardManager cm = (ClipboardManager) act.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("QR", val));
            Toast.makeText(act, "QR disalin: " + val, Toast.LENGTH_LONG).show();
        }
        return true;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String init = getIntent().getStringExtra(EXTRA_TEXT);
        if (TextUtils.isEmpty(init)) init = "https://www.google.com/";

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#F8FAFC"));

        LinearLayout tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabs.setBackgroundColor(Color.parseColor("#0F172A"));
        tabs.setPadding(dp(8), dp(8), dp(8), dp(8));
        Button tabGen = tabBtn("Bagikan QR", "#0284C7");
        Button tabScan = tabBtn("Scan QR Kamera", "#0F766E");
        Button tabClose = tabBtn("Tutup", "#475569");
        tabs.addView(tabGen, new LinearLayout.LayoutParams(0, dp(38), 1f));
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(0, dp(38), 1f);
        lp2.setMargins(dp(6), 0, dp(6), 0);
        tabs.addView(tabScan, lp2);
        tabs.addView(tabClose, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(38)));
        root.addView(tabs);

        genPane = buildGenPane(init);
        scanPane = buildScanPane();
        scanPane.setVisibility(View.GONE);

        root.addView(genPane, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        root.addView(scanPane, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);

        tabGen.setOnClickListener(v -> showMode(false));
        tabScan.setOnClickListener(v -> showMode(true));
        tabClose.setOnClickListener(v -> finish());

        generateQr(init);
    }

    private LinearLayout buildGenPane(String init) {
        ScrollView sv = new ScrollView(this);
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setGravity(Gravity.CENTER_HORIZONTAL);
        wrap.setPadding(dp(16), dp(16), dp(16), dp(16));

        qrView = new ImageView(this);
        qrView.setBackgroundColor(Color.WHITE);
        qrView.setPadding(dp(8), dp(8), dp(8), dp(8));
        wrap.addView(qrView, new LinearLayout.LayoutParams(dp(250), dp(250)));

        textEt = new EditText(this);
        textEt.setText(init);
        textEt.setHint("Masukkan URL atau teks...");
        textEt.setTextColor(Color.parseColor("#0F172A"));
        textEt.setHintTextColor(Color.parseColor("#64748B"));
        textEt.setBackground(box("#FFFFFF", "#94A3B8"));
        textEt.setPadding(dp(10), dp(8), dp(10), dp(8));
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        elp.setMargins(0, dp(14), 0, dp(10));
        wrap.addView(textEt, elp);

        Button mk = tabBtn("Buat Ulang QR", "#0284C7");
        mk.setOnClickListener(v -> generateQr(textEt.getText() != null ? textEt.getText().toString().trim() : ""));
        wrap.addView(mk, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(42)));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.setMargins(0, dp(8), 0, 0);
        Button save = tabBtn("Simpan PNG", "#15803D");
        save.setOnClickListener(v -> saveAndShareQr(false));
        Button share = tabBtn("Bagikan QR", "#7C3AED");
        share.setOnClickListener(v -> saveAndShareQr(true));
        row.addView(save, new LinearLayout.LayoutParams(0, dp(40), 1f));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, dp(40), 1f);
        slp.setMargins(dp(8), 0, 0, 0);
        row.addView(share, slp);
        wrap.addView(row, rlp);

        sv.addView(wrap);
        LinearLayout host = new LinearLayout(this);
        host.setOrientation(LinearLayout.VERTICAL);
        host.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return host;
    }

    private LinearLayout buildScanPane() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(Color.BLACK);

        SurfaceView sv = new SurfaceView(this);
        sv.getHolder().addCallback(new SurfaceHolder.Callback() {
            @Override
            public void surfaceCreated(SurfaceHolder holder) {
                camHolder = holder;
                surfaceReady = true;
                if (scanPane.getVisibility() == View.VISIBLE) startCameraSafely();
            }
            @Override
            public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {}
            @Override
            public void surfaceDestroyed(SurfaceHolder holder) {
                surfaceReady = false;
                releaseCamera();
            }
        });
        box.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setBackgroundColor(Color.parseColor("#0F172A"));
        footer.setPadding(dp(10), dp(10), dp(10), dp(10));
        Button pickImg = tabBtn("🖼 Scan dari Gambar / Screenshot", "#0284C7");
        pickImg.setOnClickListener(v -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("image/*");
            startActivityForResult(i, REQ_PICK_IMG);
        });
        footer.addView(pickImg, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(42)));
        box.addView(footer);
        return box;
    }

    private void showMode(boolean scanMode) {
        if (scanMode) {
            genPane.setVisibility(View.GONE);
            scanPane.setVisibility(View.VISIBLE);
            scanLocked.set(false);
            if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_CAM_PERM);
            } else {
                startCameraSafely();
            }
        } else {
            releaseCamera();
            scanPane.setVisibility(View.GONE);
            genPane.setVisibility(View.VISIBLE);
        }
    }

    private void generateQr(String txt) {
        if (TextUtils.isEmpty(txt)) {
            toast("Teks QR kosong");
            return;
        }
        try {
            Map<EncodeHintType, Object> hints = new EnumMap<>(EncodeHintType.class);
            hints.put(EncodeHintType.CHARACTER_SET, "UTF-8");
            hints.put(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M);
            hints.put(EncodeHintType.MARGIN, 2);
            int size = 640;
            BitMatrix bm = new QRCodeWriter().encode(txt, BarcodeFormat.QR_CODE, size, size, hints);
            int[] px = new int[size * size];
            for (int y = 0; y < size; y++) {
                int off = y * size;
                for (int x = 0; x < size; x++) px[off + x] = bm.get(x, y) ? Color.BLACK : Color.WHITE;
            }
            Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            bmp.setPixels(px, 0, size, 0, 0, size, size);
            currentBmp = bmp;
            qrView.setImageBitmap(bmp);
        } catch (Throwable e) {
            toast("Gagal membuat QR: " + e.getMessage());
        }
    }

    private void saveAndShareQr(boolean share) {
        if (currentBmp == null) return;
        new Thread(() -> {
            try {
                String fn = "CYdhS_QR_" + System.currentTimeMillis() + ".png";
                Uri uri = null;
                if (Build.VERSION.SDK_INT >= 29) {
                    ContentValues cv = new ContentValues();
                    cv.put(MediaStore.Images.Media.DISPLAY_NAME, fn);
                    cv.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
                    cv.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/CYdhSBrowser");
                    ContentResolver cr = getContentResolver();
                    uri = cr.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv);
                    if (uri != null) {
                        try (OutputStream os = cr.openOutputStream(uri)) {
                            if (os != null) currentBmp.compress(Bitmap.CompressFormat.PNG, 100, os);
                        }
                    }
                } else {
                    File d = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "CYdhSBrowser");
                    if (!d.exists()) d.mkdirs();
                    File f = new File(d, fn);
                    try (FileOutputStream fos = new FileOutputStream(f)) {
                        currentBmp.compress(Bitmap.CompressFormat.PNG, 100, fos);
                    }
                }
                final Uri finalUri = uri;
                MAIN.post(() -> {
                    if (share && finalUri != null) {
                        Intent si = new Intent(Intent.ACTION_SEND);
                        si.setType("image/png");
                        si.putExtra(Intent.EXTRA_STREAM, finalUri);
                        si.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        startActivity(Intent.createChooser(si, "Bagikan QR Code"));
                    } else if (share) {
                        Intent st = new Intent(Intent.ACTION_SEND);
                        st.setType("text/plain");
                        st.putExtra(Intent.EXTRA_TEXT, textEt.getText() != null ? textEt.getText().toString() : "");
                        startActivity(Intent.createChooser(st, "Bagikan URL"));
                    } else {
                        toast("QR tersimpan di Pictures/CYdhSBrowser/" + fn);
                    }
                });
            } catch (Throwable e) {
                MAIN.post(() -> toast("Gagal simpan QR: " + e.getMessage()));
            }
        }).start();
    }

    private void startCameraSafely() {
        if (!surfaceReady || camHolder == null) return;
        if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return;
        synchronized (camLock) {
            if (camera != null) return;
            try {
                camera = Camera.open();
                Camera.Parameters p = camera.getParameters();
                List<String> modes = p.getSupportedFocusModes();
                if (modes != null) {
                    if (modes.contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_VIDEO)) {
                        p.setFocusMode(Camera.Parameters.FOCUS_MODE_CONTINUOUS_VIDEO);
                    } else if (modes.contains(Camera.Parameters.FOCUS_MODE_AUTO)) {
                        p.setFocusMode(Camera.Parameters.FOCUS_MODE_AUTO);
                    }
                }
                camera.setParameters(p);
                Camera.Size sz = camera.getParameters().getPreviewSize();
                previewW = sz != null ? sz.width : 0;
                previewH = sz != null ? sz.height : 0;
                setCameraOrientation(camera);
                camera.setPreviewDisplay(camHolder);
                camera.setPreviewCallback((data, cam) -> onPreviewFrameData(data));
                camera.startPreview();
            } catch (Throwable e) {
                releaseCameraLocked();
                MAIN.post(() -> toast("Kamera gagal (gunakan Scan dari Gambar): " + e.getMessage()));
            }
        }
    }

    private void setCameraOrientation(Camera cam) {
        try {
            Camera.CameraInfo info = new Camera.CameraInfo();
            Camera.getCameraInfo(0, info);
            int rot = getWindowManager().getDefaultDisplay().getRotation();
            int deg = 0;
            if (rot == Surface.ROTATION_90) deg = 90;
            else if (rot == Surface.ROTATION_180) deg = 180;
            else if (rot == Surface.ROTATION_270) deg = 270;
            int res = (info.orientation - deg + 360) % 360;
            cam.setDisplayOrientation(res);
        } catch (Throwable ignored) {}
    }

    private void onPreviewFrameData(byte[] data) {
        if (scanLocked.get() || data == null || previewW <= 0 || previewH <= 0 || !decoding.compareAndSet(false, true)) return;
        final int w = previewW;
        final int h = previewH;
        final byte[] copy = data.clone();
        new Thread(() -> {
            try {
                PlanarYUVLuminanceSource src = new PlanarYUVLuminanceSource(copy, w, h, 0, 0, w, h, false);
                BinaryBitmap bb = new BinaryBitmap(new HybridBinarizer(src));
                Map<DecodeHintType, Object> hints = new EnumMap<>(DecodeHintType.class);
                hints.put(DecodeHintType.TRY_HARDER, Boolean.TRUE);
                hints.put(DecodeHintType.POSSIBLE_FORMATS, EnumSet.of(BarcodeFormat.QR_CODE));
                Result r = new MultiFormatReader().decode(bb, hints);
                if (r != null && !TextUtils.isEmpty(r.getText()) && scanLocked.compareAndSet(false, true)) {
                    final String txt = r.getText();
                    MAIN.post(() -> onQrDecoded(txt));
                }
            } catch (Throwable ignored) {
            } finally {
                decoding.set(false);
            }
        }).start();
    }

    private void decodeImageUri(Uri uri) {
        new Thread(() -> {
            try {
                BitmapFactory.Options bo = new BitmapFactory.Options();
                bo.inJustDecodeBounds = true;
                try (InputStream is = getContentResolver().openInputStream(uri)) {
                    BitmapFactory.decodeStream(is, null, bo);
                }
                int sample = 1;
                while (bo.outWidth / sample > 1280 || bo.outHeight / sample > 1280) sample *= 2;
                BitmapFactory.Options bo2 = new BitmapFactory.Options();
                bo2.inSampleSize = sample;
                Bitmap bmp;
                try (InputStream is2 = getContentResolver().openInputStream(uri)) {
                    bmp = BitmapFactory.decodeStream(is2, null, bo2);
                }
                if (bmp == null) throw new Exception("Gambar tidak valid");
                int w = bmp.getWidth(), h = bmp.getHeight();
                int[] px = new int[w * h];
                bmp.getPixels(px, 0, w, 0, 0, w, h);
                LuminanceSource src = new RGBLuminanceSource(w, h, px);
                BinaryBitmap bb = new BinaryBitmap(new HybridBinarizer(src));
                Map<DecodeHintType, Object> hints = new EnumMap<>(DecodeHintType.class);
                hints.put(DecodeHintType.TRY_HARDER, Boolean.TRUE);
                hints.put(DecodeHintType.POSSIBLE_FORMATS, EnumSet.of(BarcodeFormat.QR_CODE));
                Result r = new MultiFormatReader().decode(bb, hints);
                final String txt = r != null ? r.getText() : "";
                MAIN.post(() -> {
                    if (!TextUtils.isEmpty(txt)) onQrDecoded(txt);
                    else toast("Tidak ada QR Code ditemukan di gambar");
                });
            } catch (Throwable e) {
                MAIN.post(() -> toast("QR tidak terbaca: " + e.getMessage()));
            }
        }).start();
    }

    private void onQrDecoded(String txt) {
        releaseCamera();
        new AlertDialog.Builder(this)
                .setTitle("QR Terdeteksi")
                .setMessage(txt)
                .setPositiveButton("Buka di Browser", (d, w) -> {
                    Intent out = new Intent();
                    out.putExtra(EXTRA_RESULT, txt);
                    setResult(RESULT_OK, out);
                    finish();
                })
                .setNeutralButton("Salin", (d, w) -> {
                    ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("QR", txt));
                    toast("Disalin!");
                    scanLocked.set(false);
                    startCameraSafely();
                })
                .setNegativeButton("Scan Lagi", (d, w) -> {
                    scanLocked.set(false);
                    startCameraSafely();
                })
                .setCancelable(false)
                .show();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_IMG && resultCode == RESULT_OK && data != null && data.getData() != null) {
            decodeImageUri(data.getData());
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_CAM_PERM && grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            startCameraSafely();
        } else {
            toast("Izin kamera ditolak — pakai tombol Scan dari Gambar");
        }
    }

    private void releaseCamera() {
        synchronized (camLock) { releaseCameraLocked(); }
    }

    private void releaseCameraLocked() {
        if (camera != null) {
            try { camera.setPreviewCallback(null); } catch (Throwable ignored) {}
            try { camera.stopPreview(); } catch (Throwable ignored) {}
            try { camera.release(); } catch (Throwable ignored) {}
            camera = null;
        }
    }

    @Override protected void onPause() { releaseCamera(); super.onPause(); }
    @Override protected void onDestroy() { releaseCamera(); super.onDestroy(); }

    private GradientDrawable box(String fill, String stroke) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor(fill));
        gd.setCornerRadius(dp(10));
        if (stroke != null) gd.setStroke(2, Color.parseColor(stroke));
        return gd;
    }

    private Button tabBtn(String txt, String bgHex) {
        Button b = new Button(this);
        b.setText(txt);
        b.setAllCaps(false);
        b.setTextSize(12f);
        b.setTextColor(Color.WHITE);
        b.setMinHeight(0); b.setMinimumHeight(0);
        b.setBackground(box(bgHex, null));
        b.setPadding(dp(10), dp(6), dp(10), dp(6));
        return b;
    }

    private void toast(String m) { Toast.makeText(this, m, Toast.LENGTH_SHORT).show(); }
    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}
