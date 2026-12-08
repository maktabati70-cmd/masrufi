package com.alshami.masrufi;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ContentValues;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.print.PrintAttributes;
import android.print.PrintManager;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.util.Base64;
import android.view.View;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Set;
import java.util.ArrayList;

public class MainActivity extends Activity {
    private static final int MAX_BYTES = 15 * 1024 * 1024;
    private static final int REQ_FILE = 7;
    // التطبيق يتصل فقط بخدمات الذكاء الاصطناعي هذه، وبـ GitHub للتحقق من التحديثات
    private static final Set<String> AI_HOSTS = new HashSet<>(Arrays.asList(
            "api.anthropic.com", "api.openai.com", "generativelanguage.googleapis.com", "api.deepseek.com", "openrouter.ai", "api.groq.com",
            "api.github.com"));
    private WebView web;
    private volatile String pending;
    private ValueCallback<Uri[]> fileCb;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(0xFF0B5A4B);
        web = new WebView(this);
        setContentView(web);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowFileAccessFromFileURLs(true);
        s.setTextZoom(100);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setLoadWithOverviewMode(false);
        s.setUseWideViewPort(false);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        web.setHorizontalScrollBarEnabled(false);
        web.addJavascriptInterface(new Bridge(), "Android");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if ("file".equals(u.getScheme())) return !String.valueOf(u.getPath()).startsWith("/android_asset/");
                try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (ActivityNotFoundException ignored) { }
                return true;
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
                if (fileCb != null) fileCb.onReceiveValue(null);
                fileCb = cb;
                Intent i = new Intent(Intent.ACTION_GET_CONTENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("*/*");
                try { startActivityForResult(i, REQ_FILE); } catch (ActivityNotFoundException e) { fileCb = null; return false; }
                return true;
            }
        });
        handleIntent(getIntent());
        web.loadUrl("file:///android_asset/index.html");
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_FILE || fileCb == null) return;
        Uri u = (res == RESULT_OK && data != null) ? data.getData() : null;
        fileCb.onReceiveValue(u == null ? null : new Uri[]{u});
        fileCb = null;
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        handleIntent(i);
        web.evaluateJavascript("window.checkShared&&checkShared()", null);
    }

    @Override
    public void onBackPressed() {
        web.evaluateJavascript("window.handleBack?handleBack():false", v -> {
            if (!"true".equals(v)) finish();
        });
    }

    @SuppressWarnings("deprecation")
    private void handleIntent(Intent i) {
        if (i == null || i.getAction() == null) return;
        String a = i.getAction();
        Uri u = null;
        if (Intent.ACTION_SEND.equals(a)) {
            u = i.getParcelableExtra(Intent.EXTRA_STREAM);
            if (u == null) {
                CharSequence t = i.getCharSequenceExtra(Intent.EXTRA_TEXT);
                if (t != null) pending = json("text", t.toString(), "name", "نص مُشارك");
                return;
            }
        } else if (Intent.ACTION_SEND_MULTIPLE.equals(a)) {
            ArrayList<Uri> l = i.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (l != null && !l.isEmpty()) u = l.get(0);
        } else if (Intent.ACTION_VIEW.equals(a)) {
            u = i.getData();
        }
        if (u != null) pending = readUri(u, i.getType());
        i.setAction(null);
    }

    private String readUri(Uri u, String mime) {
        String name = "file";
        try (Cursor c = getContentResolver().query(u, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int n = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (n >= 0 && c.getString(n) != null) name = c.getString(n);
            }
        } catch (Exception ignored) { }
        if ("file".equals(name) && u.getLastPathSegment() != null) name = u.getLastPathSegment();
        if (mime == null) mime = getContentResolver().getType(u);
        try (InputStream in = getContentResolver().openInputStream(u)) {
            if (in == null) return json("error", "تعذر فتح الملف المُشارك.");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int r, total = 0;
            while ((r = in.read(buf)) != -1) {
                total += r;
                if (total > MAX_BYTES) return json("error", "الملف أكبر من 15 ميغابايت.");
                out.write(buf, 0, r);
            }
            return json("name", name, "mime", mime == null ? "" : mime, "b64", Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP));
        } catch (Exception e) {
            return json("error", "تعذر قراءة الملف: " + e.getMessage());
        }
    }

    private static String json(String... kv) {
        try {
            JSONObject o = new JSONObject();
            for (int k = 0; k + 1 < kv.length; k += 2) o.put(kv[k], kv[k + 1]);
            return o.toString();
        } catch (Exception e) {
            return null;
        }
    }

    private class Bridge {
        @JavascriptInterface
        public String takeShared() {
            String p = pending;
            pending = null;
            return p;
        }

        @JavascriptInterface
        public String saveFile(String name, String mime, String b64) {
            name = name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_");
            if (name.isEmpty() || name.startsWith(".")) name = "masrufi_" + name;
            byte[] data = Base64.decode(b64, Base64.DEFAULT);
            try {
                if (Build.VERSION.SDK_INT >= 29) {
                    ContentValues cv = new ContentValues();
                    cv.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                    cv.put(MediaStore.MediaColumns.MIME_TYPE, mime);
                    cv.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Masrufi");
                    Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                    if (uri == null) return "تعذر الحفظ";
                    try (OutputStream o = getContentResolver().openOutputStream(uri)) { o.write(data); }
                    return "حُفظ في التنزيلات/Masrufi: " + name;
                }
                File dir = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
                File f = new File(dir, name);
                try (OutputStream o = new FileOutputStream(f)) { o.write(data); }
                return "حُفظ في: " + f.getAbsolutePath();
            } catch (Exception e) {
                return "تعذر الحفظ: " + e.getMessage();
            }
        }

        @JavascriptInterface
        public void http(final String id, final String method, final String url, final String headersJson, final String body) {
            new Thread(() -> {
                String res;
                try {
                    URL u = new URL(url);
                    if (!"https".equals(u.getProtocol()) || !AI_HOSTS.contains(u.getHost())) throw new Exception("عنوان غير مسموح");
                    HttpURLConnection c = (HttpURLConnection) u.openConnection();
                    c.setConnectTimeout(20000);
                    c.setReadTimeout(120000);
                    boolean post = !"GET".equals(method);
                    c.setRequestMethod(post ? "POST" : "GET");
                    c.setDoOutput(post);
                    JSONObject h = new JSONObject(headersJson);
                    Iterator<String> it = h.keys();
                    while (it.hasNext()) { String k = it.next(); c.setRequestProperty(k, h.getString(k)); }
                    if (post) try (OutputStream o = c.getOutputStream()) { o.write(body.getBytes(StandardCharsets.UTF_8)); }
                    int code = c.getResponseCode();
                    InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    if (in != null) { byte[] buf = new byte[8192]; int n; while ((n = in.read(buf)) != -1) out.write(buf, 0, n); in.close(); }
                    res = json("status", String.valueOf(code), "body", out.toString("UTF-8"));
                } catch (Exception e) {
                    res = json("status", "0", "body", String.valueOf(e.getMessage()));
                }
                final String js = "window.aiCb&&aiCb(" + JSONObject.quote(id) + "," + JSONObject.quote(res) + ")";
                runOnUiThread(() -> web.evaluateJavascript(js, null));
            }).start();
        }

        // رقم الإصدار يضعه GitHub Actions عند البناء (رقم التشغيل)، ويُقارن بآخر إصدار منشور
        @SuppressWarnings("deprecation")
        @JavascriptInterface
        public String appVersion() {
            try {
                android.content.pm.PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
                return json("code", String.valueOf(pi.versionCode), "name", pi.versionName);
            } catch (Exception e) {
                return null;
            }
        }

        @JavascriptInterface
        public void print(String title) {
            runOnUiThread(() -> {
                PrintManager pm = (PrintManager) getSystemService(PRINT_SERVICE);
                PrintAttributes at = new PrintAttributes.Builder().setMediaSize(PrintAttributes.MediaSize.ISO_A4).build();
                pm.print(title, web.createPrintDocumentAdapter(title), at);
            });
        }
    }
}
