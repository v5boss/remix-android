package com.v5boss.videox;

import android.app.Activity;
import android.app.PictureInPictureParams;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.util.Rational;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.content.ClipData;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.Image;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.graphics.Color;
import android.graphics.ImageDecoder;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.view.View;
import androidx.webkit.WebViewAssetLoader;
import android.os.ParcelFileDescriptor;
import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.HashMap;

/* VideoX cho Android (VX-01): bản app của VideoX.html.
   Dùng chung khung với RemiX: WebView chạy RemiX (đóng gói sẵn trong app) + cầu nối RxAndroid
   - chọn thư mục (giữ quyền lâu dài), xoá / mở tệp thật
   - lưu video vào thư viện (Movies/RemiX)
   - phát ngầm: dịch vụ PlayerService + thông báo + nút trên màn hình khoá */
public class MainActivity extends Activity {
    static MainActivity inst;
    static final int REQ_DIR = 1, REQ_IMG = 2, REQ_TREE = 3, REQ_PICK = 4;
    WebView web;
    ValueCallback<Uri[]> fileCb;
    String lastDir = "";
    SharedPreferences prefs;
    final HashMap<Integer, Object[]> saves = new HashMap<>();
    int saveSeq = 0;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        inst = this;
        prefs = getSharedPreferences("vx", MODE_PRIVATE);
        migrate();
        new Thread(this::cleanPicks).start();
        getWindow().setStatusBarColor(Color.rgb(17, 16, 19));
        getWindow().setNavigationBarColor(Color.rgb(17, 16, 19));
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 9);

        final WebViewAssetLoader loader = new WebViewAssetLoader.Builder()
                .addPathHandler("/assets/", new WebViewAssetLoader.AssetsPathHandler(this)).build();
        // Luôn báo WebView là "đang hiện": bấm Home / tắt màn hình nhạc vẫn chạy.
        // Việc app bị ẩn được báo riêng cho RemiX qua window.__rxBg (để vẫn nhường tiếng cho app khác)
        web = new WebView(this) {
            @Override protected void onWindowVisibilityChanged(int v) { super.onWindowVisibilityChanged(View.VISIBLE); }
            @Override public void onVisibilityAggregated(boolean v) { super.onVisibilityAggregated(true); }
        };
        web.setBackgroundColor(Color.rgb(17, 16, 19));
        setContentView(web);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(true);
        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if ("appassets.androidplatform.net".equals(u.getHost()) && "/f".equals(u.getPath())) return serveFile(r);
                return loader.shouldInterceptRequest(u);
            }
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if ("appassets.androidplatform.net".equals(u.getHost())) return false;
                try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (Exception e) { }
                return true;
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
                if (fileCb != null) fileCb.onReceiveValue(null);
                fileCb = cb;
                boolean img = false;
                for (String a : p.getAcceptTypes()) if (a != null && a.startsWith("image")) img = true;
                try {
                    if (img) {
                        // Trình chọn ảnh của Android (Ảnh / Album, tối đa 3 ảnh). Máy cũ không có → mở app Thư viện
                        boolean many = p.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE;
                        try {
                            Intent i = new Intent("android.provider.action.PICK_IMAGES");
                            i.setType("image/*");
                            if (many) i.putExtra("android.provider.extra.PICK_IMAGES_MAX", 3);
                            startActivityForResult(i, REQ_IMG);
                        } catch (Exception e1) {
                            try {
                                Intent i = new Intent(Intent.ACTION_PICK);
                                i.setDataAndType(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "image/*");
                                i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, many);
                                startActivityForResult(i, REQ_IMG);
                            } catch (Exception e2) {
                                Intent i = new Intent(Intent.ACTION_GET_CONTENT);
                                i.setType("image/*");
                                i.addCategory(Intent.CATEGORY_OPENABLE);
                                i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, many);
                                startActivityForResult(Intent.createChooser(i, "Chọn ảnh"), REQ_IMG);
                            }
                        }
                    } else {
                        startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), REQ_DIR);
                    }
                } catch (Exception e) { fileCb = null; cb.onReceiveValue(null); }
                return true;
            }
        });
        web.addJavascriptInterface(new Bridge(), "RxAndroid");
        if (b != null) web.restoreState(b); else web.loadUrl("https://appassets.androidplatform.net/assets/index.html");
    }

    @Override
    protected void onSaveInstanceState(Bundle out) { super.onSaveInstanceState(out); web.saveState(out); }

    // Thư mục: lấy các tệp nằm ngay trong thư mục (không lấy thư mục con) → trả về cho RemiX như khi chọn tệp
    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_TREE) {
            if (res != RESULT_OK || data == null || data.getData() == null) return;
            try {
                Uri tree = data.getData();
                getContentResolver().takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                String name = treeName(tree);
                addTree(tree.toString(), name);
                final String js = "window.__rxDir && window.__rxDir(" + folderJson(tree.toString(), name).toString() + ")";
                web.evaluateJavascript(js, null);
            } catch (Exception e) { }
            return;
        }
        if (req == REQ_PICK) { if (res == RESULT_OK && data != null) picked(data); return; }
        if (fileCb == null) return;
        Uri[] out = null;
        try {
            if (res == RESULT_OK && data != null) {
                if (req == REQ_IMG) {
                    ClipData c = data.getClipData();
                    if (c != null) { out = new Uri[c.getItemCount()]; for (int i = 0; i < out.length; i++) out[i] = c.getItemAt(i).getUri(); }
                    else if (data.getData() != null) out = new Uri[]{data.getData()};
                } else if (req == REQ_DIR && data.getData() != null) {
                    Uri tree = data.getData();
                    getContentResolver().takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                    String name = treeName(tree);
                    lastDir = name;
                    addTree(tree.toString(), name);
                    ArrayList<Uri> l = new ArrayList<>();
                    for (String[] ch : children(tree)) if (!DocumentsContract.Document.MIME_TYPE_DIR.equals(ch[2])) l.add(DocumentsContract.buildDocumentUriUsingTree(tree, ch[0]));
                    out = l.toArray(new Uri[0]);
                }
            }
        } catch (Exception e) { out = null; }
        if (req == REQ_IMG && out != null && out.length > 0) {
            // Ảnh từ trình chọn: chép ra JPEG (xoay đúng chiều, tối đa 2160px, đọc được cả HEIC) rồi mới đưa cho RemiX
            final ValueCallback<Uri[]> cb = fileCb;
            fileCb = null;
            final Uri[] src = out;
            new Thread(() -> {
                ArrayList<Uri> l = new ArrayList<>();
                for (int i = 0; i < src.length; i++) {
                    try { l.add(Uri.fromFile(toJpeg(src[i], i))); } catch (Throwable e) { }
                }
                final Uri[] res2 = l.toArray(new Uri[0]);
                runOnUiThread(() -> cb.onReceiveValue(res2));
            }).start();
            return;
        }
        fileCb.onReceiveValue(out);
        fileCb = null;
    }

    File toJpeg(Uri u, int n) throws Exception {
        Bitmap bm = ImageDecoder.decodeBitmap(ImageDecoder.createSource(getContentResolver(), u), (dec, info, s) -> {
            int w = info.getSize().getWidth(), h = info.getSize().getHeight(), m = Math.max(w, h);
            if (m > 2160) { float k = 2160f / m; dec.setTargetSize(Math.max(1, Math.round(w * k)), Math.max(1, Math.round(h * k))); }
            dec.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
        });
        File dir = new File(getCacheDir(), "anh");
        dir.mkdirs();
        File f = new File(dir, "anh_" + System.currentTimeMillis() + "_" + n + ".jpg");
        try (FileOutputStream os = new FileOutputStream(f)) { bm.compress(Bitmap.CompressFormat.JPEG, 92, os); }
        bm.recycle();
        return f;
    }

    // Dọn ảnh tạm cũ hơn 1 ngày
    void cleanPicks() {
        long old = System.currentTimeMillis() - 24L * 3600 * 1000;
        for (String d : new String[]{"anh", "pcm", "mp4"}) {
            File[] fs = new File(getCacheDir(), d).listFiles();
            if (fs == null) continue;
            for (File f : fs) if (d.equals("pcm") || f.lastModified() < old) f.delete();
        }
    }

    String nameOf(Uri u) {
        try (Cursor c = getContentResolver().query(u, new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) return c.getString(0);
        } catch (Exception e) { }
        return null;
    }

    // [docId, tên, mime] của các mục ngay trong thư mục
    ArrayList<String[]> children(Uri tree) {
        ArrayList<String[]> l = new ArrayList<>();
        Uri q = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
        try (Cursor c = getContentResolver().query(q, new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE, DocumentsContract.Document.COLUMN_LAST_MODIFIED}, null, null, null)) {
            while (c != null && c.moveToNext()) l.add(new String[]{c.getString(0), c.getString(1), c.getString(2),
                    c.isNull(3) ? "0" : String.valueOf(c.getLong(3)), c.isNull(4) ? "0" : String.valueOf(c.getLong(4))});
        } catch (Exception e) { }
        return l;
    }

    // "Remix/bai.mp3" → Uri của tệp trong thư mục đã cấp quyền
    Uri findFile(String path) {
        int k = path.indexOf('/');
        if (k < 0) return null;
        String dir = path.substring(0, k), name = path.substring(k + 1);
        JSONArray a = trees();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null || !dir.equals(o.optString("n"))) continue;
            Uri tree = Uri.parse(o.optString("t"));
            for (String[] ch : children(tree)) if (name.equals(ch[1])) return DocumentsContract.buildDocumentUriUsingTree(tree, ch[0]);
        }
        return null;
    }

    // ---- Danh sách thư mục đã cấp quyền (nhớ qua các lần mở app) ----
    JSONArray trees() { try { return new JSONArray(prefs.getString("trees", "[]")); } catch (Exception e) { return new JSONArray(); } }
    synchronized void addTree(String t, String n) {
        JSONArray a = trees(), b = new JSONArray();
        for (int i = 0; i < a.length(); i++) { JSONObject o = a.optJSONObject(i); if (o != null && !t.equals(o.optString("t"))) b.put(o); }
        try { b.put(new JSONObject().put("t", t).put("n", n)); } catch (Exception e) { }
        prefs.edit().putString("trees", b.toString()).apply();
    }
    synchronized void removeTree(String t) {
        JSONArray a = trees(), b = new JSONArray();
        for (int i = 0; i < a.length(); i++) { JSONObject o = a.optJSONObject(i); if (o != null && !t.equals(o.optString("t"))) b.put(o); }
        prefs.edit().putString("trees", b.toString()).apply();
    }
    // Bản trước lưu "dir:Tên" → chuyển sang danh sách mới
    void migrate() {
        for (Map.Entry<String, ?> e : new HashMap<>(prefs.getAll()).entrySet()) {
            if (!e.getKey().startsWith("dir:") || !(e.getValue() instanceof String)) continue;
            addTree((String) e.getValue(), e.getKey().substring(4));
            prefs.edit().remove(e.getKey()).apply();
        }
    }
    String treeName(Uri tree) {
        String n = nameOf(DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree)));
        return n == null || n.isEmpty() ? "Thư mục" : n;
    }
    boolean canRead(String t) {
        for (android.content.UriPermission p : getContentResolver().getPersistedUriPermissions())
            if (p.isReadPermission() && p.getUri().toString().equals(t)) return true;
        return false;
    }
    // {t, n, files:[{u, n, s, m}]}: các tệp nằm ngay trong thư mục
    JSONObject folderJson(String t, String n) throws Exception {
        Uri tree = Uri.parse(t);
        JSONArray fs = new JSONArray();
        for (String[] ch : children(tree)) {
            if (DocumentsContract.Document.MIME_TYPE_DIR.equals(ch[2])) continue;
            fs.put(new JSONObject().put("u", DocumentsContract.buildDocumentUriUsingTree(tree, ch[0]).toString())
                    .put("n", ch[1]).put("s", Long.parseLong(ch[3])).put("m", Long.parseLong(ch[4])));
        }
        return new JSONObject().put("t", t).put("n", n).put("files", fs);
    }

    // ---- Đọc tệp cho trình phát: /f?u=<content uri>, hỗ trợ tua (Range) ----
    WebResourceResponse serveFile(WebResourceRequest r) {
        HashMap<String, String> h = new HashMap<>();
        h.put("Cache-Control", "no-store");
        try {
            String us = r.getUrl().getQueryParameter("u");
            Uri u = Uri.parse(us);
            ContentResolver cr = getContentResolver();
            String mime = null;
            if ("file".equals(u.getScheme())) {
                if (!inCache(new File(u.getPath()))) throw new SecurityException("ngoài cache");
                String q = u.getPath().toLowerCase();
                mime = q.endsWith(".jpg") ? "image/jpeg" : q.endsWith(".mp4") ? "video/mp4" : "application/octet-stream";
            } else mime = cr.getType(u);
            if (mime == null) mime = "application/octet-stream";
            ParcelFileDescriptor pfd = cr.openFileDescriptor(u, "r");
            long size = pfd.getStatSize();
            FileInputStream in = new ParcelFileDescriptor.AutoCloseInputStream(pfd);
            String range = null;
            Map<String, String> rq = r.getRequestHeaders();
            if (rq != null) for (Map.Entry<String, String> x : rq.entrySet()) if ("range".equalsIgnoreCase(x.getKey())) range = x.getValue();
            int code = 200; String msg = "OK";
            long a = 0, e = size - 1;
            if (size > 0) {
                h.put("Accept-Ranges", "bytes");
                if (range != null && range.startsWith("bytes=")) {
                    try {
                        String[] p = range.substring(6).split(",")[0].split("-", 2);
                        String p0 = p[0].trim(), p1 = p.length > 1 ? p[1].trim() : "";
                        if (p0.isEmpty()) { a = Math.max(0, size - Long.parseLong(p1)); }
                        else { a = Long.parseLong(p0); if (!p1.isEmpty()) e = Math.min(Long.parseLong(p1), size - 1); }
                    } catch (Exception z) { a = 0; e = size - 1; }
                    if (a <= e && a < size) {
                        code = 206; msg = "Partial Content";
                        h.put("Content-Range", "bytes " + a + "-" + e + "/" + size);
                        if (a > 0) in.getChannel().position(a);
                    } else { a = 0; e = size - 1; }
                }
                h.put("Content-Length", String.valueOf(e - a + 1));
            }
            InputStream body = code == 206 ? new Limit(in, e - a + 1) : in;
            return new WebResourceResponse(mime, null, code, msg, h, body);
        } catch (Exception ex) {
            return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found", h, new ByteArrayInputStream(new byte[0]));
        }
    }
    static class Limit extends FilterInputStream {
        long left;
        Limit(InputStream in, long n) { super(in); left = n; }
        @Override public int read() throws IOException { if (left <= 0) return -1; int b = super.read(); if (b >= 0) left--; return b; }
        @Override public int read(byte[] b, int off, int len) throws IOException {
            if (left <= 0) return -1;
            int n = super.read(b, off, (int) Math.min(len, left));
            if (n > 0) left -= n;
            return n;
        }
        @Override public int available() throws IOException { return (int) Math.min(super.available(), left); }
    }

    void cmd(final String c) {
        runOnUiThread(() -> { if (web != null) web.evaluateJavascript("window.__rxCmd && window.__rxCmd('" + c + "')", null); });
    }

    // App hiện / ẩn → báo cho RemiX (thay cho document.hidden)
    void bg(boolean hid) {
        if (web != null) web.evaluateJavascript("window.__rxBg=" + hid + ";document.dispatchEvent(new Event('visibilitychange'))", null);
    }
    @Override protected void onStart() { super.onStart(); bg(false); }
    @Override protected void onStop() { bg(true); super.onStop(); }

    // Nút Back: thu nhỏ app (nhạc vẫn chạy), không đóng
    @Override
    public void onBackPressed() {
        if (web == null) { moveTaskToBack(true); return; }
        web.evaluateJavascript("window.__vxBack ? window.__vxBack() : false", v -> { if (!"true".equals(v)) moveTaskToBack(true); });
    }

    // VX-07 · cửa sổ nổi: bấm Home khi đang phát → tự thu thành cửa sổ nhỏ
    boolean vPlaying;
    void enterPip() {
        try { enterPictureInPictureMode(new PictureInPictureParams.Builder().setAspectRatio(new Rational(16, 9)).build()); } catch (Exception e) { }
    }
    @Override protected void onUserLeaveHint() { super.onUserLeaveHint(); if (vPlaying) enterPip(); }
    @Override public void onPictureInPictureModeChanged(boolean on, Configuration c) {
        super.onPictureInPictureModeChanged(on, c);
        js("window.__vxPip && window.__vxPip(" + on + ")");
    }

    // VX-06 · xoay ngang thật + ẩn thanh hệ thống
    void immersive(boolean on) {
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController c = getWindow().getInsetsController();
            if (c == null) return;
            if (on) { c.hide(WindowInsets.Type.systemBars()); c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE); }
            else c.show(WindowInsets.Type.systemBars());
        } else {
            getWindow().getDecorView().setSystemUiVisibility(on ? (View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY) : 0);
        }
    }
    void land(boolean on) {
        setRequestedOrientation(on ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE : ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        immersive(on);
        if (!on && web != null) web.postDelayed(() -> { if (getRequestedOrientation() == ActivityInfo.SCREEN_ORIENTATION_PORTRAIT) setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED); }, 3000);
    }

    // VX-04 · chuyển tệp vào thư mục con ToDelete (tạo nếu chưa có)
    boolean moveToTrash(Uri src, Uri tree) throws Exception {
        ContentResolver cr = getContentResolver();
        Uri root = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
        Uri dir = null;
        for (String[] ch : children(tree))
            if (DocumentsContract.Document.MIME_TYPE_DIR.equals(ch[2]) && "ToDelete".equals(ch[1])) dir = DocumentsContract.buildDocumentUriUsingTree(tree, ch[0]);
        if (dir == null) dir = DocumentsContract.createDocument(cr, root, DocumentsContract.Document.MIME_TYPE_DIR, "ToDelete");
        if (dir == null) return false;
        try { if (DocumentsContract.moveDocument(cr, src, root, dir) != null) return true; } catch (Exception e) { }
        // Máy không cho chuyển: chép sang rồi xoá bản gốc
        String name = nameOf(src), mime = cr.getType(src);
        Uri dst = DocumentsContract.createDocument(cr, dir, mime != null ? mime : "application/octet-stream", name != null ? name : "video");
        if (dst == null) return false;
        try (InputStream in = cr.openInputStream(src); OutputStream os = cr.openOutputStream(dst)) {
            byte[] b = new byte[1 << 16]; int n;
            while ((n = in.read(b)) > 0) os.write(b, 0, n);
        }
        return DocumentsContract.deleteDocument(cr, src);
    }

    @Override
    protected void onDestroy() {
        stopService(new Intent(this, PlayerService.class));
        if (inst == this) inst = null;
        super.onDestroy();
    }

    // ================= toMp4 trên Android: máy tự làm phần nặng =================
    File cacheSub(String n) { File d = new File(getCacheDir(), n); d.mkdirs(); return d; }
    boolean inCache(File f) {
        try { return f.getCanonicalPath().startsWith(getCacheDir().getCanonicalPath() + File.separator); } catch (Exception e) { return false; }
    }
    void js(final String s) { runOnUiThread(() -> { if (web != null) web.evaluateJavascript(s, null); }); }

    // Mở trình chọn ảnh (tối đa max ảnh) → chép JPEG → window.__rxImgs([đường dẫn], số ảnh lỗi)
    void openPicker(int max) {
        try {
            Intent i = new Intent("android.provider.action.PICK_IMAGES");
            i.setType("image/*");
            if (max >= 2) i.putExtra("android.provider.extra.PICK_IMAGES_MAX", Math.min(max, 3));
            startActivityForResult(i, REQ_PICK);
            return;
        } catch (Exception e1) { }
        try {
            Intent i = new Intent(Intent.ACTION_PICK);
            i.setDataAndType(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "image/*");
            i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, max >= 2);
            startActivityForResult(i, REQ_PICK);
            return;
        } catch (Exception e2) { }
        try {
            Intent i = new Intent(Intent.ACTION_GET_CONTENT);
            i.setType("image/*");
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, max >= 2);
            startActivityForResult(Intent.createChooser(i, "Chọn ảnh"), REQ_PICK);
        } catch (Exception e3) { js("window.__rxImgs && window.__rxImgs([], -1)"); }
    }
    void picked(Intent data) {
        final ArrayList<Uri> src = new ArrayList<>();
        ClipData c = data.getClipData();
        if (c != null) { for (int i = 0; i < c.getItemCount(); i++) src.add(c.getItemAt(i).getUri()); }
        else if (data.getData() != null) src.add(data.getData());
        if (src.isEmpty()) return;
        new Thread(() -> {
            JSONArray ok = new JSONArray();
            int bad = 0;
            for (int i = 0; i < src.size() && i < 3; i++) {
                try { ok.put(toJpeg(src.get(i), i).getAbsolutePath()); } catch (Throwable e) { bad++; }
            }
            js("window.__rxImgs && window.__rxImgs(" + ok + "," + bad + ")");
        }).start();
    }

    // Tách tiếng của bài (MP3/MP4/M4A…) ra PCM 16-bit → {p, sr, ch}
    JSONObject decodePcm(Uri u) throws Exception {
        MediaExtractor ex = new MediaExtractor();
        MediaCodec dec = null;
        BufferedOutputStream os = null;
        File out = new File(cacheSub("pcm"), "a_" + System.currentTimeMillis() + ".pcm");
        try {
            ex.setDataSource(this, u, null);
            int tr = -1; MediaFormat f = null;
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat ff = ex.getTrackFormat(i);
                String m = ff.getString(MediaFormat.KEY_MIME);
                if (m != null && m.startsWith("audio/")) { tr = i; f = ff; break; }
            }
            if (tr < 0) throw new Exception("no audio");
            ex.selectTrack(tr);
            dec = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME));
            dec.configure(f, null, null, 0);
            dec.start();
            os = new BufferedOutputStream(new FileOutputStream(out), 1 << 16);
            int sr = f.getInteger(MediaFormat.KEY_SAMPLE_RATE), ch = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT), pcmEnc = 2;
            MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo();
            boolean inEos = false;
            byte[] tmp = new byte[0];
            int idle = 0;
            while (true) {
                if (!inEos) {
                    int ii = dec.dequeueInputBuffer(5000);
                    if (ii >= 0) {
                        ByteBuffer b = dec.getInputBuffer(ii);
                        int n = ex.readSampleData(b, 0);
                        if (n < 0) { dec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inEos = true; }
                        else { dec.queueInputBuffer(ii, 0, n, ex.getSampleTime(), 0); ex.advance(); }
                    }
                }
                int oi = dec.dequeueOutputBuffer(bi, 5000);
                if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat of = dec.getOutputFormat();
                    if (of.containsKey(MediaFormat.KEY_SAMPLE_RATE)) sr = of.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                    if (of.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) ch = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                    if (of.containsKey("pcm-encoding")) pcmEnc = of.getInteger("pcm-encoding");
                } else if (oi >= 0) {
                    idle = 0;
                    ByteBuffer b = dec.getOutputBuffer(oi);
                    if (bi.size > 0 && b != null) {
                        b.position(bi.offset); b.limit(bi.offset + bi.size);
                        if (pcmEnc == 4) {                       // số thực → 16-bit
                            java.nio.FloatBuffer fb = b.order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer();
                            int n = fb.remaining();
                            if (tmp.length < n * 2) tmp = new byte[n * 2];
                            for (int i = 0; i < n; i++) {
                                float v = fb.get(i); int s = (int) (v * 32767f);
                                if (s > 32767) s = 32767; else if (s < -32768) s = -32768;
                                tmp[i * 2] = (byte) s; tmp[i * 2 + 1] = (byte) (s >> 8);
                            }
                            os.write(tmp, 0, n * 2);
                        } else {
                            if (tmp.length < bi.size) tmp = new byte[bi.size];
                            b.get(tmp, 0, bi.size);
                            os.write(tmp, 0, bi.size);
                        }
                    }
                    dec.releaseOutputBuffer(oi, false);
                    if ((bi.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
                } else if (inEos && ++idle > 400) break;      // ~2 giây không ra gì nữa
            }
            os.close(); os = null;
            return new JSONObject().put("p", out.getAbsolutePath()).put("sr", sr).put("ch", ch);
        } catch (Exception e) {
            try { if (os != null) os.close(); } catch (Exception z) { }
            out.delete();
            throw e;
        } finally {
            try { if (dec != null) { dec.stop(); dec.release(); } } catch (Exception z) { }
            try { ex.release(); } catch (Exception z) { }
        }
    }

    // Bộ ghép video: H.264 (hình từ RemiX gửi sang) + AAC (tiếng) → MP4
    class Enc {
        MediaCodec v, a; MediaMuxer mux; File file;
        int W, H, ew, eh, fps, sr, ch, vt = -1, at = -1;
        boolean rot, started;
        long aFrames, vPts;
        int[] px;
        byte[] row;
        final MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo();
        final ArrayList<Object[]> pend = new ArrayList<>();    // mẫu ra trước khi bắt đầu ghép: {hình?, dữ liệu, pts, cờ}
        // Khung hình được mã hoá ở luồng riêng: RemiX vẽ khung sau trong lúc máy mã hoá khung trước
        final java.util.concurrent.ArrayBlockingQueue<Object[]> q = new java.util.concurrent.ArrayBlockingQueue<>(3);
        Thread worker;
        volatile boolean failed, stop;
        void startWorker() {
            worker = new Thread(() -> {
                try {
                    while (true) {
                        Object[] it = q.take();
                        if (it.length == 0) break;
                        if (stop || failed) continue;
                        if (!frame((byte[]) it[0], (Integer) it[1])) failed = true;
                    }
                } catch (Throwable e) { failed = true; }
            });
            worker.start();
        }
        boolean finishWorker(long ms) {
            if (worker == null) return true;
            try { q.clear(); } catch (Exception e) { }
            try { q.put(new Object[0]); worker.join(ms); } catch (Exception e) { return false; }
            return !worker.isAlive();
        }

        void release() {
            try { if (v != null) { v.stop(); } } catch (Exception e) { }
            try { if (v != null) { v.release(); } } catch (Exception e) { }
            try { if (a != null) { a.stop(); } } catch (Exception e) { }
            try { if (a != null) { a.release(); } } catch (Exception e) { }
            try { if (mux != null && started) mux.stop(); } catch (Exception e) { }
            try { if (mux != null) mux.release(); } catch (Exception e) { }
            v = null; a = null; mux = null;
        }

        void drain(MediaCodec c, boolean untilEos) {
            boolean isV = c == v;
            int spins = 0;
            while (true) {
                int o = c.dequeueOutputBuffer(bi, untilEos ? 10000 : 0);
                if (o == MediaCodec.INFO_TRY_AGAIN_LATER) { if (!untilEos || ++spins > 500) return; continue; }
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    int t = mux.addTrack(c.getOutputFormat());
                    if (isV) vt = t; else at = t;
                    if (vt >= 0 && at >= 0 && !started) {
                        mux.start(); started = true;
                        for (Object[] p : pend) {
                            byte[] d = (byte[]) p[1];
                            MediaCodec.BufferInfo b2 = new MediaCodec.BufferInfo();
                            b2.set(0, d.length, (Long) p[2], (Integer) p[3]);
                            mux.writeSampleData((Boolean) p[0] ? vt : at, ByteBuffer.wrap(d), b2);
                        }
                        pend.clear();
                    }
                    continue;
                }
                if (o < 0) continue;
                ByteBuffer b = c.getOutputBuffer(o);
                boolean eos = (bi.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                if ((bi.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && bi.size > 0 && b != null) {
                    b.position(bi.offset); b.limit(bi.offset + bi.size);
                    if (started) mux.writeSampleData(isV ? vt : at, b, bi);
                    else { byte[] d = new byte[bi.size]; b.get(d); pend.add(new Object[]{isV, d, bi.presentationTimeUs, bi.flags & ~MediaCodec.BUFFER_FLAG_END_OF_STREAM}); }
                }
                c.releaseOutputBuffer(o, false);
                if (eos) return;
            }
        }

        int inIndex(MediaCodec c) {
            for (int k = 0; k < 400; k++) {
                int ii = c.dequeueInputBuffer(10000);
                if (ii >= 0) return ii;
                drain(c, false);
            }
            return -1;
        }

        boolean audio(byte[] pcm) {
            int pos = 0, fsz = 2 * ch;
            while (pos < pcm.length) {
                int ii = inIndex(a);
                if (ii < 0) return false;
                ByteBuffer b = a.getInputBuffer(ii);
                b.clear();
                int n = Math.min(b.remaining(), pcm.length - pos);
                n -= n % fsz;
                if (n <= 0) return false;
                b.put(pcm, pos, n);
                long pts = aFrames * 1000000L / sr;
                aFrames += n / fsz; pos += n;
                a.queueInputBuffer(ii, 0, n, pts, 0);
                drain(a, false);
            }
            return true;
        }

        boolean frame(byte[] jpg, int idx) {
            Bitmap bm = BitmapFactory.decodeByteArray(jpg, 0, jpg.length);
            if (bm == null) return false;
            if (bm.getWidth() != W || bm.getHeight() != H) { Bitmap s = Bitmap.createScaledBitmap(bm, W, H, true); bm.recycle(); bm = s; }
            if (rot) { Matrix m = new Matrix(); m.postRotate(-90); Bitmap r = Bitmap.createBitmap(bm, 0, 0, W, H, m, true); bm.recycle(); bm = r; }
            if (px == null) px = new int[ew * eh];
            bm.getPixels(px, 0, ew, 0, 0, ew, eh);
            bm.recycle();
            int ii = inIndex(v);
            if (ii < 0) return false;
            Image img = null;
            try { img = v.getInputImage(ii); } catch (Exception e) { }
            if (img != null) {
                Image.Plane[] pl = img.getPlanes();
                ByteBuffer yB = pl[0].getBuffer(), uB = pl[1].getBuffer(), vB = pl[2].getBuffer();
                int yRS = pl[0].getRowStride(), yPS = pl[0].getPixelStride();
                int uRS = pl[1].getRowStride(), uPS = pl[1].getPixelStride(), vRS = pl[2].getRowStride(), vPS = pl[2].getPixelStride();
                if (row == null) row = new byte[ew];
                for (int j = 0; j < eh; j++) {
                    int o = j * ew;
                    for (int i = 0; i < ew; i++) {
                        int c = px[o + i], r = (c >> 16) & 255, g = (c >> 8) & 255, bb = c & 255;
                        row[i] = (byte) (((66 * r + 129 * g + 25 * bb + 128) >> 8) + 16);
                    }
                    if (yPS == 1) { yB.position(j * yRS); yB.put(row, 0, ew); }
                    else for (int i = 0; i < ew; i++) yB.put(j * yRS + i * yPS, row[i]);
                }
                for (int j = 0; j < eh / 2; j++) {
                    int o = 2 * j * ew;
                    for (int i = 0; i < ew / 2; i++) {
                        int c = px[o + 2 * i], r = (c >> 16) & 255, g = (c >> 8) & 255, bb = c & 255;
                        uB.put(j * uRS + i * uPS, (byte) (((-38 * r - 74 * g + 112 * bb + 128) >> 8) + 128));
                        vB.put(j * vRS + i * vPS, (byte) (((112 * r - 94 * g - 18 * bb + 128) >> 8) + 128));
                    }
                }
            } else {                                          // máy cũ: ghi kiểu NV12
                ByteBuffer b = v.getInputBuffer(ii);
                b.clear();
                for (int j = 0; j < eh; j++) for (int i = 0; i < ew; i++) {
                    int c = px[j * ew + i], r = (c >> 16) & 255, g = (c >> 8) & 255, bb = c & 255;
                    b.put((byte) (((66 * r + 129 * g + 25 * bb + 128) >> 8) + 16));
                }
                for (int j = 0; j < eh / 2; j++) for (int i = 0; i < ew / 2; i++) {
                    int c = px[2 * j * ew + 2 * i], r = (c >> 16) & 255, g = (c >> 8) & 255, bb = c & 255;
                    b.put((byte) (((-38 * r - 74 * g + 112 * bb + 128) >> 8) + 128));
                    b.put((byte) (((112 * r - 94 * g - 18 * bb + 128) >> 8) + 128));
                }
            }
            vPts = (long) idx * 1000000L / fps;
            v.queueInputBuffer(ii, 0, ew * eh * 3 / 2, vPts, 0);
            drain(v, false);
            return true;
        }

        boolean eos(MediaCodec c, long pts) {
            int ii = inIndex(c);
            if (ii < 0) return false;
            c.queueInputBuffer(ii, 0, 0, pts, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
            drain(c, true);
            return true;
        }
    }
    Enc enc;

    // Chỉ mã hoá tiếng AAC (hình do WebView tự mã hoá) → trả các khung AAC cho RemiX tự ghép MP4
    class Aac {
        MediaCodec a; int sr, ch; long frames;
        final ArrayList<byte[]> out = new ArrayList<>();
        final MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo();
        void drain(boolean untilEos) {
            int spins = 0;
            while (true) {
                int o = a.dequeueOutputBuffer(bi, untilEos ? 10000 : 0);
                if (o == MediaCodec.INFO_TRY_AGAIN_LATER) { if (!untilEos || ++spins > 500) return; continue; }
                if (o < 0) continue;
                ByteBuffer b = a.getOutputBuffer(o);
                boolean eos = (bi.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                if ((bi.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && bi.size > 0 && b != null) {
                    byte[] d = new byte[bi.size];
                    b.position(bi.offset); b.limit(bi.offset + bi.size); b.get(d);
                    out.add(d);
                }
                a.releaseOutputBuffer(o, false);
                if (eos) return;
            }
        }
        int inIndex() {
            for (int k = 0; k < 400; k++) { int ii = a.dequeueInputBuffer(10000); if (ii >= 0) return ii; drain(false); }
            return -1;
        }
        boolean put(byte[] pcm) {
            int pos = 0, fsz = 2 * ch;
            while (pos < pcm.length) {
                int ii = inIndex();
                if (ii < 0) return false;
                ByteBuffer b = a.getInputBuffer(ii);
                b.clear();
                int n = Math.min(b.remaining(), pcm.length - pos);
                n -= n % fsz;
                if (n <= 0) return false;
                b.put(pcm, pos, n);
                long pts = frames * 1000000L / sr;
                frames += n / fsz; pos += n;
                a.queueInputBuffer(ii, 0, n, pts, 0);
                drain(false);
            }
            return true;
        }
        boolean end() {
            int ii = inIndex();
            if (ii < 0) return false;
            a.queueInputBuffer(ii, 0, 0, frames * 1000000L / sr, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
            drain(true);
            return true;
        }
        void release() {
            try { a.stop(); } catch (Exception e) { }
            try { a.release(); } catch (Exception e) { }
        }
    }
    Aac aac;


    // Thử mở bộ mã hoá H.264 với khung w×h (dọc không được thì mã hoá ngang + đánh dấu xoay 90°)
    MediaCodec openVideo(Enc e, int w, int h, int fps, int vbr) {
        int[][] tries = {{w, h, 0}, {h, w, 1}};
        for (int[] t : tries) {
            MediaCodec c = null;
            try {
                c = MediaCodec.createEncoderByType("video/avc");
                int br = vbr;
                try {
                    MediaCodecInfo.VideoCapabilities vc = c.getCodecInfo().getCapabilitiesForType("video/avc").getVideoCapabilities();
                    if (!vc.isSizeSupported(t[0], t[1])) { c.release(); continue; }
                    br = vc.getBitrateRange().clamp(vbr);
                } catch (Exception z) { }
                MediaFormat vf = MediaFormat.createVideoFormat("video/avc", t[0], t[1]);
                vf.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible);
                vf.setInteger(MediaFormat.KEY_BIT_RATE, br);
                vf.setInteger(MediaFormat.KEY_FRAME_RATE, Math.max(1, fps));
                vf.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, fps > 1 ? 2 : 10);
                c.configure(vf, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
                c.start();
                e.ew = t[0]; e.eh = t[1]; e.rot = t[2] == 1;
                return c;
            } catch (Exception z) { try { if (c != null) c.release(); } catch (Exception y) { } }
        }
        return null;
    }

    // Chép tệp tạm vào thư viện (Movies/RemiX) rồi xoá tệp tạm
    boolean copyToMovies(File src, String name) {
        ContentResolver cr = getContentResolver();
        Uri u = null;
        try {
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            v.put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4");
            v.put(MediaStore.MediaColumns.RELATIVE_PATH, "Movies/RemiX");
            v.put(MediaStore.MediaColumns.IS_PENDING, 1);
            u = cr.insert(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), v);
            if (u == null) return false;
            try (InputStream in = new FileInputStream(src); OutputStream os = cr.openOutputStream(u)) {
                byte[] b = new byte[1 << 16]; int n;
                while ((n = in.read(b)) > 0) os.write(b, 0, n);
            }
            ContentValues d = new ContentValues();
            d.put(MediaStore.MediaColumns.IS_PENDING, 0);
            cr.update(u, d, null, null);
            src.delete();
            return true;
        } catch (Exception e) {
            try { if (u != null) cr.delete(u, null, null); } catch (Exception z) { }
            return false;
        }
    }

    class Bridge {
        @JavascriptInterface public String lastDir() { return lastDir; }

        // Các thư mục đã thêm (còn quyền đọc) + tệp trong đó
        @JavascriptInterface public String folders() {
            JSONArray a = trees(), out = new JSONArray();
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o == null || !canRead(o.optString("t"))) continue;
                try { out.put(folderJson(o.optString("t"), o.optString("n"))); } catch (Exception e) { }
            }
            return out.toString();
        }
        @JavascriptInterface public void pickDir() {
            runOnUiThread(() -> {
                try { startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), REQ_TREE); } catch (Exception e) { }
            });
        }
        @JavascriptInterface public void forget(String t) { removeTree(t); }
        @JavascriptInterface public void keep(String t, String n) { addTree(t, n); }
        @JavascriptInterface public boolean deleteUri(String u) {
            try { return DocumentsContract.deleteDocument(getContentResolver(), Uri.parse(u)); }
            catch (Exception e) { return false; }
        }
        @JavascriptInterface public boolean openUri(String u) { return openU(Uri.parse(u)); }

        @JavascriptInterface public boolean deleteFile(String path) {
            try { Uri u = findFile(path); return u != null && DocumentsContract.deleteDocument(getContentResolver(), u); }
            catch (Exception e) { return false; }
        }

        @JavascriptInterface public boolean openFile(String path) { return openU(findFile(path)); }

        boolean openU(final Uri u) {
            try {
                if (u == null) return false;
                final String type = getContentResolver().getType(u);
                runOnUiThread(() -> {
                    try {
                        Intent i = new Intent(Intent.ACTION_VIEW);
                        i.setDataAndType(u, type != null ? type : "*/*");
                        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        startActivity(Intent.createChooser(i, "Mở bằng"));
                    } catch (Exception e) { }
                });
                return true;
            } catch (Exception e) { return false; }
        }

        // Lưu video: saveBegin → saveChunk (base64) … → saveEnd
        @JavascriptInterface public int saveBegin(String name) {
            try {
                ContentResolver cr = getContentResolver();
                ContentValues v = new ContentValues();
                v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                v.put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4");
                v.put(MediaStore.MediaColumns.RELATIVE_PATH, "Movies/RemiX");
                v.put(MediaStore.MediaColumns.IS_PENDING, 1);
                Uri u = cr.insert(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), v);
                if (u == null) return -1;
                OutputStream os = cr.openOutputStream(u);
                int id = ++saveSeq;
                saves.put(id, new Object[]{u, os});
                return id;
            } catch (Exception e) { return -1; }
        }

        @JavascriptInterface public boolean saveChunk(int id, String b64) {
            try { Object[] o = saves.get(id); ((OutputStream) o[1]).write(Base64.decode(b64, Base64.DEFAULT)); return true; }
            catch (Exception e) { return false; }
        }

        @JavascriptInterface public boolean saveEnd(int id) {
            try {
                Object[] o = saves.remove(id);
                ((OutputStream) o[1]).close();
                ContentValues v = new ContentValues();
                v.put(MediaStore.MediaColumns.IS_PENDING, 0);
                getContentResolver().update((Uri) o[0], v, null, null);
                return true;
            } catch (Exception e) { return false; }
        }

        // ---- toMp4 ----
        @JavascriptInterface public void pickImages(final int max) { runOnUiThread(() -> openPicker(max)); }
        @JavascriptInterface public void decodeAudio(final String u, final int id) {
            new Thread(() -> {
                String r = "null";
                try { r = decodePcm(Uri.parse(u)).toString(); } catch (Throwable e) { }
                js("window.__rxDec && window.__rxDec(" + id + "," + r + ")");
            }).start();
        }
        @JavascriptInterface public void dropFile(String p) { File f = new File(p); if (inCache(f)) f.delete(); }
        @JavascriptInterface public boolean saveFile(String p, String name) { File f = new File(p); return inCache(f) && f.exists() && copyToMovies(f, name); }
        // 1 = được · -1 hình · -2 tiếng · -3 tệp
        @JavascriptInterface public synchronized int encBegin(int w, int h, int fps, int vbr, int sr, int ch) {
            if (enc != null) { enc.stop = true; enc.finishWorker(5000); enc.release(); if (enc.file != null) enc.file.delete(); enc = null; }
            Enc e = new Enc();
            e.W = w; e.H = h; e.fps = Math.max(1, fps); e.sr = sr; e.ch = ch;
            e.v = openVideo(e, w, h, e.fps, vbr);
            if (e.v == null) return -1;
            try {
                MediaFormat af = MediaFormat.createAudioFormat("audio/mp4a-latm", sr, ch);
                af.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
                af.setInteger(MediaFormat.KEY_BIT_RATE, 192000);
                af.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 1 << 16);
                e.a = MediaCodec.createEncoderByType("audio/mp4a-latm");
                e.a.configure(af, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
                e.a.start();
            } catch (Exception x) { e.release(); return -2; }
            try {
                e.file = new File(cacheSub("mp4"), "rx_" + System.currentTimeMillis() + ".mp4");
                e.mux = new MediaMuxer(e.file.getPath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
                if (e.rot) e.mux.setOrientationHint(90);
            } catch (Exception x) { e.release(); return -3; }
            enc = e;
            return 1;
        }
        @JavascriptInterface public synchronized int aacBegin(int sr, int ch) {
            if (aac != null) { aac.release(); aac = null; }
            Aac x = new Aac(); x.sr = sr; x.ch = ch;
            try {
                MediaFormat af = MediaFormat.createAudioFormat("audio/mp4a-latm", sr, ch);
                af.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
                af.setInteger(MediaFormat.KEY_BIT_RATE, 192000);
                af.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 1 << 16);
                x.a = MediaCodec.createEncoderByType("audio/mp4a-latm");
                x.a.configure(af, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
                x.a.start();
            } catch (Exception e) { try { if (x.a != null) x.a.release(); } catch (Exception z) { } return -1; }
            aac = x;
            return 1;
        }
        @JavascriptInterface public synchronized boolean aacPut(String b64) {
            try { return aac != null && aac.put(Base64.decode(b64, Base64.DEFAULT)); } catch (Throwable e) { return false; }
        }
        // Xong: {s: [cỡ từng khung], d: base64 các khung nối liền} hoặc "" khi lỗi
        @JavascriptInterface public synchronized String aacEnd() {
            Aac x = aac; aac = null;
            if (x == null) return "";
            try {
                boolean ok = x.end();
                x.release();
                if (!ok || x.out.isEmpty()) return "";
                int total = 0;
                JSONArray s = new JSONArray();
                for (byte[] d : x.out) { total += d.length; s.put(d.length); }
                byte[] all = new byte[total];
                int o = 0;
                for (byte[] d : x.out) { System.arraycopy(d, 0, all, o, d.length); o += d.length; }
                return new JSONObject().put("s", s).put("d", Base64.encodeToString(all, Base64.NO_WRAP)).toString();
            } catch (Throwable e) { x.release(); return ""; }
        }

        @JavascriptInterface public synchronized boolean encAudio(int id, String b64) {
            try { return enc != null && enc.audio(Base64.decode(b64, Base64.DEFAULT)); } catch (Throwable e) { return false; }
        }
        @JavascriptInterface public synchronized boolean encFrame(int id, String b64, int idx) {
            try {
                if (enc == null || enc.failed) return false;
                if (enc.worker == null) enc.startWorker();
                enc.q.put(new Object[]{Base64.decode(b64, Base64.DEFAULT), idx});    // hàng đợi đầy thì chờ (tối đa 3 khung)
                return true;
            } catch (Throwable e) { return false; }
        }
        // Xong: trả {p, n} (đường dẫn + dung lượng) hoặc "" khi lỗi
        @JavascriptInterface public synchronized String encEnd(int id) {
            Enc e = enc; enc = null;
            if (e == null) return "";
            try {
                if (e.worker != null) {                               // chờ mã hoá hết các khung còn trong hàng đợi
                    e.q.put(new Object[0]);
                    e.worker.join(60000);
                    if (e.worker.isAlive() || e.failed) { e.stop = true; e.release(); e.file.delete(); return ""; }
                }
                boolean ok = e.eos(e.a, e.aFrames * 1000000L / e.sr) && e.eos(e.v, e.vPts + 1000000L / e.fps) && e.started;
                e.release();
                if (!ok || !e.file.exists() || e.file.length() < 1000) { e.file.delete(); return ""; }
                return new JSONObject().put("p", e.file.getAbsolutePath()).put("n", e.file.length()).toString();
            } catch (Throwable x) { e.release(); if (e.file != null) e.file.delete(); return ""; }
        }
        @JavascriptInterface public synchronized void encAbort(int id) {
            Enc e = enc; enc = null;
            if (e != null) { e.stop = true; e.finishWorker(5000); e.release(); if (e.file != null) e.file.delete(); }
        }

        // Trạng thái phát → thông báo + màn hình khoá
        @JavascriptInterface public boolean toTrash(String u, String t) {
            try { return moveToTrash(Uri.parse(u), Uri.parse(t)); } catch (Exception e) { return false; }
        }
        @JavascriptInterface public void land(final boolean on) { runOnUiThread(() -> MainActivity.this.land(on)); }
        @JavascriptInterface public void pip() { runOnUiThread(MainActivity.this::enterPip); }

        @JavascriptInterface public void state(String title, boolean playing) {
            vPlaying = playing;
            Intent i = new Intent(MainActivity.this, PlayerService.class);
            i.setAction(PlayerService.ACT_STATE);
            i.putExtra("title", title);
            i.putExtra("playing", playing);
            try {
                startForegroundService(i);
            } catch (Exception e) { }
        }
    }
}
