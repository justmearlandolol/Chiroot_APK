package com.chiroot.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.pm.ServiceInfo;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Icon;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.util.Base64;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.JsPromptResult;
import android.webkit.JsResult;
import android.webkit.MimeTypeMap;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebResourceError;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ProgressBar;
import android.widget.Toast;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;

import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.ref.WeakReference;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MainActivity extends Activity {

    public static final String PLAYER_URL = "https://www.chiroot.my.id/Main.html";
    public static final String ADMIN_URL = "https://www.chiroot.my.id/panel-gramo-7xk4q.html";
    public static final String SUPABASE_URL = "https://astuagdezahmuuwjoghf.supabase.co";
    public static final String SUPABASE_ANON_KEY = "sb_publishable_NXhR-MquEMwYDrCBPAOgAQ_MZ4BXQlT";

    static final int PAPER = 0xFFF7F3E9;
    static final int INK = 0xFF1A1A1A;
    static final int DIALOG_THEME = android.R.style.Theme_Material_Light_Dialog_Alert;

    static WeakReference<MainActivity> current = new WeakReference<>(null);
    static final Object CACHE_LOCK = new Object();
    static final Pattern HEAD_OPEN = Pattern.compile("<head(\\s[^>]*)?>", Pattern.CASE_INSENSITIVE);
    static final Pattern HTML_OPEN = Pattern.compile("<html(\\s[^>]*)?>", Pattern.CASE_INSENSITIVE);
    static final Pattern META_TAG = Pattern.compile("<meta\\b[^>]*>", Pattern.CASE_INSENSITIVE);
    static final Pattern CONTENT_ATTR = Pattern.compile("(\\bcontent\\s*=\\s*)([\"'])(.*?)\\2", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    static final Pattern TOAST_CALL = Pattern.compile("showToast\\s*\\(\\s*(['\"`])((?:\\\\.|(?!\\1)[^\\\\\\n])*)\\1\\s*\\)");

    final Handler ui = new Handler(Looper.getMainLooper());
    final Map<Integer, SaveJob> saves = new HashMap<>();
    FrameLayout root;
    WebView web;
    ProgressBar loading;
    WebMedia media;
    Object backCallback;
    boolean authPending;
    int saveSeq;
    volatile String userAgent;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        current = new WeakReference<>(this);
        root = new FrameLayout(this);
        root.setBackgroundColor(PAPER);
        setContentView(root);
        styleWindow(getWindow(), root);
        if ((getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            WebView.setWebContentsDebuggingEnabled(true);
        }
        buildWebView();
        registerBack();
        showLoading();
        String callback = callbackUrl(getIntent());
        web.loadUrl(callback != null ? callback : pageUrl());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        String callback = callbackUrl(intent);
        if (callback != null) {
            authPending = false;
            if (web != null) web.loadUrl(callback);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (authPending) {
            authPending = false;
            if (web != null) web.loadUrl(pageUrl());
        }
    }

    @Override
    protected void onPause() {
        CookieManager.getInstance().flush();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        boolean active = current.get() == this;
        if (active) current = new WeakReference<>(null);
        if (active && !isChangingConfigurations()) PlaybackService.halt();
        if (Build.VERSION.SDK_INT >= 33 && backCallback != null) {
            getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback((OnBackInvokedCallback) backCallback);
            backCallback = null;
        }
        synchronized (saves) {
            for (SaveJob job : saves.values()) job.abort(this);
            saves.clear();
        }
        if (media != null) media.close();
        if (web != null) {
            CookieManager.getInstance().flush();
            root.removeView(web);
            web.stopLoading();
            web.destroy();
            web = null;
        }
        super.onDestroy();
    }

    static void styleWindow(Window window, View content) {
        window.setBackgroundDrawable(new ColorDrawable(PAPER));
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false);
            if (Build.VERSION.SDK_INT < 35) {
                window.setStatusBarColor(Color.TRANSPARENT);
                window.setNavigationBarColor(Color.TRANSPARENT);
            }
            window.setNavigationBarContrastEnforced(false);
            WindowInsetsController controller = window.getInsetsController();
            if (controller != null) {
                int light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                controller.setSystemBarsAppearance(light, light);
            }
            content.setOnApplyWindowInsetsListener((v, insets) -> {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                android.graphics.Insets ime = insets.getInsets(WindowInsets.Type.ime());
                v.setPadding(bars.left, bars.top, bars.right, Math.max(bars.bottom, ime.bottom));
                return WindowInsets.CONSUMED;
            });
        } else {
            window.setStatusBarColor(PAPER);
            int flags = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            if (Build.VERSION.SDK_INT >= 26) {
                window.setNavigationBarColor(PAPER);
                flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            } else {
                window.setNavigationBarColor(INK);
            }
            window.getDecorView().setSystemUiVisibility(flags);
        }
    }

    void buildWebView() {
        if (media != null) media.close();
        web = new WebView(this);
        media = new WebMedia(this, web);
        web.setBackgroundColor(PAPER);
        root.addView(web, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(true);
        s.setTextZoom(100);
        s.setSupportMultipleWindows(false);
        s.setJavaScriptCanOpenWindowsAutomatically(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        TvSupport.tuneSettings(s, TvSupport.isTv(this));
        userAgent = s.getUserAgentString();
        if (Build.VERSION.SDK_INT >= 26) {
            web.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false);
        }
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);
        TvSupport.tuneWebView(web);
        web.requestFocus();
        web.addJavascriptInterface(new Bridge(), "ChirootAndroid");
        AuthSessionBridge.install(web, this);
        web.setWebViewClient(new PageClient());
        web.setWebChromeClient(new PageChrome());
        web.setDownloadListener((url, userAgent, disposition, mimeType, length) -> {
            Uri u = Uri.parse(url);
            String scheme = u.getScheme() == null ? "" : u.getScheme().toLowerCase(Locale.ROOT);
            if (scheme.equals("http") || scheme.equals("https")) openExternal(u);
        });
    }

    void showLoading() {
        if (root == null) return;
        if (loading == null) {
            loading = new ProgressBar(this);
            loading.setIndeterminate(true);
            loading.setIndeterminateTintList(ColorStateList.valueOf(INK));
            int size = (int) (40 * getResources().getDisplayMetrics().density);
            root.addView(loading, new FrameLayout.LayoutParams(size, size, Gravity.CENTER));
        }
        loading.setVisibility(View.VISIBLE);
        loading.bringToFront();
    }

    void hideLoading() {
        if (loading != null) loading.setVisibility(View.GONE);
    }

    void registerBack() {
        if (Build.VERSION.SDK_INT >= 33) {
            OnBackInvokedCallback callback = this::handleBack;
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback);
            backCallback = callback;
        }
    }

    @Override
    public void onBackPressed() {
        handleBack();
    }

    /**
     * Arahkan tombol D-pad / remote ke konten web saat WebView sedang fokus,
     * sehingga pengguliran dan pemilihan elemen web tetap responsif di TV
     * tanpa aksi "menekan acak".
     */
    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (web != null && web.hasFocus() && web.dispatchKeyEvent(event)) {
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    void handleBack() {
        if (web == null) {
            moveTaskToBack(true);
            return;
        }
        web.evaluateJavascript(BACK_JS, value -> {
            if (value != null && value.contains("closed")) return;
            if (web != null && web.canGoBack() && !isPlayerPage(Uri.parse(String.valueOf(web.getUrl())))) web.goBack();
            else moveTaskToBack(true);
        });
    }

    static String trimUrl(String s) {
        String t = s == null ? "" : s.trim();
        while (t.endsWith("/")) t = t.substring(0, t.length() - 1);
        return t;
    }

    static String supabaseBase() {
        return trimUrl(SUPABASE_URL);
    }

    static String pageUrl() {
        return trimUrl(PLAYER_URL);
    }

    static String adminUrl() {
        return trimUrl(ADMIN_URL);
    }

    static String packagePrefix() {
        String name = MainActivity.class.getName();
        return name.substring(0, name.lastIndexOf('.') + 1);
    }

    static String hostKey(String host) {
        String h = host == null ? "" : host.trim().toLowerCase(Locale.ROOT);
        return h.startsWith("www.") ? h.substring(4) : h;
    }

    static boolean sameOrigin(Uri u, String base) {
        Uri b = Uri.parse(base);
        return u != null && u.getHost() != null && b.getHost() != null && b.getScheme() != null
                && b.getScheme().equalsIgnoreCase(u.getScheme())
                && hostKey(b.getHost()).equals(hostKey(u.getHost()));
    }

    static boolean isSite(Uri u) {
        return sameOrigin(u, pageUrl());
    }

    static String norm(String path) {
        String p = path == null ? "" : path.trim().toLowerCase(Locale.ROOT);
        while (p.endsWith("/")) p = p.substring(0, p.length() - 1);
        if (p.endsWith(".html")) p = p.substring(0, p.length() - 5);
        else if (p.endsWith(".htm")) p = p.substring(0, p.length() - 4);
        if (p.equals("/index") || p.equals("index")) p = "";
        return p;
    }

    static String pathOf(String url) {
        String p = Uri.parse(url).getPath();
        return p == null ? "" : p;
    }

    static boolean isPlayerPage(Uri u) {
        return u != null && isSite(u) && norm(u.getPath()).equals(norm(pathOf(pageUrl())));
    }

    static boolean isPlayerAlias(Uri u) {
        if (u == null || !isSite(u)) return false;
        String n = norm(u.getPath());
        return n.isEmpty() || n.equals("/main") || n.equals(norm(pathOf(pageUrl())));
    }

    static boolean isAdminPage(Uri u) {
        return u != null && sameOrigin(u, adminUrl()) && norm(u.getPath()).equals(norm(pathOf(adminUrl())));
    }

    static boolean isConfigScript(Uri u) {
        String p = u == null || u.getPath() == null ? "" : u.getPath().toLowerCase(Locale.ROOT);
        return p.endsWith("/chiroot-config.js") && (sameOrigin(u, pageUrl()) || sameOrigin(u, adminUrl()));
    }

    static String jsString(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"') b.append("\\\"");
            else if (c == '\\') b.append("\\\\");
            else if (c == '<') b.append("\\u003c");
            else if (c == '>') b.append("\\u003e");
            else if (c < 0x20 || c == 0x2028 || c == 0x2029) b.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
            else b.append(c);
        }
        return b.append('"').toString();
    }

    static String configJs() {
        return "window.CHIROOT_CONFIG=Object.assign({},window.CHIROOT_CONFIG||{},{SUPABASE_URL:" + jsString(supabaseBase())
                + ",SUPABASE_ANON_KEY:" + jsString(SUPABASE_ANON_KEY.trim()) + "});";
    }

    static String stripAutoplayToast(String html) {
        Matcher m = TOAST_CALL.matcher(html);
        StringBuffer sb = null;
        while (m.find()) {
            String text = m.group(2).toLowerCase(Locale.ROOT);
            if (text.contains("autoplay") && (text.contains("blok") || text.contains("block") || text.contains("tap play"))) {
                if (sb == null) sb = new StringBuffer(html.length());
                m.appendReplacement(sb, "void 0");
            }
        }
        if (sb == null) return html;
        m.appendTail(sb);
        return sb.toString();
    }

    static String addOrigin(String policy, String origin) {
        StringBuilder out = new StringBuilder();
        for (String part : policy.split(";")) {
            String p = part.trim();
            if (p.isEmpty()) continue;
            String name = p.split("\\s+")[0].toLowerCase(Locale.ROOT);
            boolean wanted = name.equals("connect-src") || name.equals("img-src") || name.equals("media-src");
            if (wanted && !(" " + p + " ").contains(" " + origin + " ")) p = p + " " + origin;
            if (out.length() > 0) out.append("; ");
            out.append(p);
        }
        return out.toString();
    }

    static String widenCsp(String html) {
        String origin = supabaseBase();
        if (origin.isEmpty()) return html;
        Matcher m = META_TAG.matcher(html);
        StringBuffer sb = new StringBuffer(html.length() + 256);
        while (m.find()) {
            String tag = m.group();
            if (tag.toLowerCase(Locale.ROOT).contains("content-security-policy")) {
                Matcher c = CONTENT_ATTR.matcher(tag);
                if (c.find()) tag = tag.substring(0, c.start(3)) + addOrigin(c.group(3), origin) + tag.substring(c.end(3));
            }
            m.appendReplacement(sb, Matcher.quoteReplacement(tag));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    static String patch(String html, boolean player) {
        String out = widenCsp(player ? stripAutoplayToast(html) : html);
        StringBuilder inject = new StringBuilder("<script>").append(configJs());
        inject.append('\n').append(AUTH_SESSION_JS);
        if (player) inject.append('\n').append(GUARD_JS).append('\n').append(BRIDGE_JS);
        inject.append('\n').append(FOCUS_JS);
        inject.append("</script>");
        int at = 0;
        Matcher head = HEAD_OPEN.matcher(out);
        if (head.find()) {
            at = head.end();
        } else {
            Matcher root = HTML_OPEN.matcher(out);
            if (root.find()) at = root.end();
        }
        return out.substring(0, at) + tvHead() + inject + out.substring(at);
    }

    static Charset charsetOf(String type) {
        if (type != null) {
            for (String part : type.split(";")) {
                String p = part.trim();
                if (p.toLowerCase(Locale.ROOT).startsWith("charset=")) {
                    try {
                        return Charset.forName(p.substring(8).trim().replace("\"", ""));
                    } catch (Exception ignored) {
                    }
                }
            }
        }
        return StandardCharsets.UTF_8;
    }

    static byte[] readAll(InputStream in) throws IOException {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream(1 << 16);
            byte[] buf = new byte[1 << 14];
            int n;
            while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
            return out.toByteArray();
        } finally {
            in.close();
        }
    }

    static String readText(File f) {
        if (!f.isFile()) return null;
        try {
            return new String(readAll(new FileInputStream(f)), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return null;
        }
    }

    static void writeText(File f, String text) {
        File dir = f.getParentFile();
        if (dir != null && !dir.isDirectory() && !dir.mkdirs()) return;
        File tmp = new File(f.getPath() + ".tmp");
        try {
            FileOutputStream out = new FileOutputStream(tmp);
            try {
                out.write(text.getBytes(StandardCharsets.UTF_8));
            } finally {
                out.close();
            }
            if (!tmp.renameTo(f)) {
                if (f.exists() && !f.delete()) return;
                if (!tmp.renameTo(f) && !tmp.delete()) tmp.deleteOnExit();
            }
        } catch (IOException e) {
            if (!tmp.delete()) tmp.deleteOnExit();
        }
    }

    static String folderOf(String path) {
        String p = path == null || path.isEmpty() ? "/" : path;
        return p.substring(0, p.lastIndexOf('/') + 1);
    }

    static boolean sameSite(String a, String b) {
        try {
            URL x = new URL(a);
            URL y = new URL(b);
            return x.getProtocol().equalsIgnoreCase(y.getProtocol()) && hostKey(x.getHost()).equals(hostKey(y.getHost()));
        } catch (Exception e) {
            return false;
        }
    }

    static boolean sameFolder(String a, String b) {
        try {
            URL x = new URL(a);
            URL y = new URL(b);
            return x.getProtocol().equalsIgnoreCase(y.getProtocol())
                    && x.getHost().equalsIgnoreCase(y.getHost())
                    && folderOf(x.getPath()).equals(folderOf(y.getPath()));
        } catch (Exception e) {
            return true;
        }
    }

    static String redirectHtml(String target) {
        return "<!doctype html><html><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width, initial-scale=1\"></head>"
                + "<body style=\"background:#f7f3e9\"><script>location.replace(" + jsString(target) + "+location.search+location.hash);</script></body></html>";
    }

    static final class Fetched {
        String url;
        String html;
        boolean missing;
    }

    static Fetched fetchPage(File dir, String url, String key, String agent) {
        File bodyFile = new File(dir, key + ".html");
        File tagFile = new File(dir, key + ".etag");
        File urlFile = new File(dir, key + ".url");
        Fetched f = new Fetched();
        synchronized (CACHE_LOCK) {
            String cached = readText(bodyFile);
            String cachedUrl = readText(urlFile);
            String tag = cached == null ? null : readText(tagFile);
            f.html = cached;
            f.url = cachedUrl != null && !cachedUrl.trim().isEmpty() ? cachedUrl.trim() : url;
            String target = url;
            HttpURLConnection c = null;
            try {
                for (int hop = 0; hop < 6; hop++) {
                    c = (HttpURLConnection) new URL(target).openConnection();
                    c.setInstanceFollowRedirects(false);
                    c.setConnectTimeout(8000);
                    c.setReadTimeout(20000);
                    c.setUseCaches(false);
                    c.setRequestProperty("Accept", "text/html,application/xhtml+xml;q=0.9,*/*;q=0.8");
                    c.setRequestProperty("Cache-Control", "no-cache");
                    if (agent != null && !agent.isEmpty()) c.setRequestProperty("User-Agent", agent);
                    if (tag != null && !tag.trim().isEmpty()) c.setRequestProperty("If-None-Match", tag.trim());
                    int code = c.getResponseCode();
                    if (code >= 300 && code < 400 && code != HttpURLConnection.HTTP_NOT_MODIFIED) {
                        String location = c.getHeaderField("Location");
                        c.disconnect();
                        c = null;
                        if (location == null || location.trim().isEmpty()) break;
                        target = new URL(new URL(target), location.trim()).toString();
                        continue;
                    }
                    if (code == HttpURLConnection.HTTP_OK) {
                        f.html = new String(readAll(c.getInputStream()), charsetOf(c.getContentType()));
                        f.url = target;
                        writeText(bodyFile, f.html);
                        writeText(urlFile, target);
                        String etag = c.getHeaderField("ETag");
                        if (etag != null && !etag.trim().isEmpty()) writeText(tagFile, etag.trim());
                        else if (tagFile.exists() && !tagFile.delete()) tagFile.deleteOnExit();
                    } else if (code == HttpURLConnection.HTTP_NOT_MODIFIED && cached != null) {
                        f.url = target;
                        if (cachedUrl == null || !target.equals(cachedUrl.trim())) writeText(urlFile, target);
                    } else if (code >= 400 && code < 500) {
                        f.missing = true;
                    }
                    break;
                }
            } catch (Exception ignored) {
            } finally {
                if (c != null) c.disconnect();
            }
        }
        return f;
    }

    static WebResourceResponse livePage(Context context, Uri request, String url, String key, String agent, boolean player) {
        Fetched f = fetchPage(new File(context.getFilesDir(), "web"), url, key + "-" + Integer.toHexString(url.hashCode()), agent);
        if (f.missing) return null;
        String here = request.toString();
        String html;
        if (f.html == null) html = OFFLINE_HTML;
        else if (sameSite(f.url, here) && !sameFolder(f.url, here)) html = redirectHtml(f.url);
        else html = patch(f.html, player);
        return htmlResponse(html.getBytes(StandardCharsets.UTF_8));
    }

    static WebResourceResponse htmlResponse(byte[] body) {
        Map<String, String> headers = new HashMap<>();
        headers.put("Cache-Control", "no-store");
        return new WebResourceResponse("text/html", "UTF-8", 200, "OK", headers, new ByteArrayInputStream(body));
    }

    static WebResourceResponse jsResponse(String js) {
        Map<String, String> headers = new HashMap<>();
        headers.put("Cache-Control", "no-store");
        return new WebResourceResponse("application/javascript", "UTF-8", 200, "OK", headers, new ByteArrayInputStream(js.getBytes(StandardCharsets.UTF_8)));
    }

    String callbackUrl(Intent intent) {
        Uri d = intent == null ? null : intent.getData();
        if (d == null || d.getScheme() == null || !d.getScheme().equalsIgnoreCase(getPackageName()) || !"auth".equalsIgnoreCase(d.getHost())) {
            return null;
        }
        String query = d.getEncodedQuery();
        String fragment = d.getEncodedFragment();
        return pageUrl() + (query != null ? "?" + query : "") + (fragment != null ? "#" + fragment : "");
    }

    boolean route(WebView view, Uri u, boolean mainFrame) {
        String url = u.toString();
        if (url.startsWith(supabaseBase() + "/auth/v1/authorize")) {
            startOAuth(u);
            return true;
        }
        if (isAdminPage(u)) {
            if (mainFrame) openAdmin();
            return mainFrame;
        }
        if (isSite(u)) {
            if (isPlayerAlias(u) && !isPlayerPage(u)) {
                if (mainFrame) view.loadUrl(pageUrl());
                return mainFrame;
            }
            return false;
        }
        if (!mainFrame) return false;
        String scheme = u.getScheme() == null ? "" : u.getScheme().toLowerCase(Locale.ROOT);
        if (scheme.equals("about") || scheme.equals("javascript") || scheme.equals("data") || scheme.equals("blob")) return false;
        openExternal(u);
        return true;
    }

    void startOAuth(Uri u) {
        String redirect = getPackageName() + "://auth/player";
        Uri.Builder b = u.buildUpon().clearQuery();
        boolean found = false;
        for (String name : u.getQueryParameterNames()) {
            if ("redirect_to".equals(name)) {
                if (!found) b.appendQueryParameter(name, redirect);
                found = true;
                continue;
            }
            for (String value : u.getQueryParameters(name)) b.appendQueryParameter(name, value);
        }
        if (!found) b.appendQueryParameter("redirect_to", redirect);
        authPending = true;
        openCustomTab(b.build());
    }

    void openCustomTab(Uri uri) {
        Intent i = new Intent(Intent.ACTION_VIEW, uri);
        Bundle extras = new Bundle();
        extras.putBinder("android.support.customtabs.extra.SESSION", null);
        i.putExtras(extras);
        i.putExtra("android.support.customtabs.extra.TOOLBAR_COLOR", PAPER);
        i.putExtra("android.support.customtabs.extra.TITLE_VISIBILITY", 1);
        i.putExtra("androidx.browser.customtabs.extra.SHARE_STATE", 2);
        i.addCategory(Intent.CATEGORY_BROWSABLE);
        try {
            startActivity(i);
        } catch (ActivityNotFoundException e) {
            authPending = false;
            toast("Tidak ada browser untuk login Google.");
            if (web != null) web.loadUrl(pageUrl());
        }
    }

    void openAdmin() {
        try {
            startActivity(new Intent().setClassName(this, packagePrefix() + "AdminActivity"));
        } catch (Exception e) {
            toast("Admin panel belum ada di aplikasi ini.");
        }
    }

    void openExternal(Uri u) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, u);
            i.addCategory(Intent.CATEGORY_BROWSABLE);
            startActivity(i);
        } catch (Exception e) {
            toast("Tidak ada aplikasi untuk membuka tautan ini.");
        }
    }

    void toast(final String message) {
        ui.post(() -> Toast.makeText(getApplicationContext(), message, Toast.LENGTH_SHORT).show());
    }

    static void media(final String command, final long argument) {
        final MainActivity a = current.get();
        if (a == null) return;
        a.ui.post(() -> {
            if (a.web == null) return;
            String js;
            switch (command) {
                case "play":
                    js = "(function(){var a=document.getElementById('audio'),b=document.getElementById('btn-play');if(a&&b&&a.paused)b.click();})()";
                    break;
                case "pause":
                    js = "(function(){var a=document.getElementById('audio'),b=document.getElementById('btn-play');if(a&&b&&!a.paused)b.click();})()";
                    break;
                case "next":
                    js = "(function(){var b=document.getElementById('btn-next');if(b)b.click();})()";
                    break;
                case "prev":
                    js = "(function(){var b=document.getElementById('btn-prev');if(b)b.click();})()";
                    break;
                case "seek":
                    js = "(function(){var a=document.getElementById('audio');if(a&&isFinite(a.duration))a.currentTime=" + (argument / 1000.0) + ";})()";
                    break;
                default:
                    js = "(function(){var b=document.getElementById('btn-play');if(b)b.click();})()";
                    break;
            }
            a.web.evaluateJavascript(js, null);
        });
    }

    static String[] mimeTypes(String[] accept) {
        Set<String> out = new LinkedHashSet<>();
        if (accept != null) {
            for (String group : accept) {
                if (group == null) continue;
                for (String raw : group.split(",")) {
                    String t = raw.trim().toLowerCase(Locale.ROOT);
                    if (t.isEmpty()) continue;
                    if (t.startsWith(".")) {
                        String m = MimeTypeMap.getSingleton().getMimeTypeFromExtension(t.substring(1));
                        if (m != null) out.add(m);
                    } else if (t.contains("/")) {
                        out.add(t);
                    }
                }
            }
        }
        return out.toArray(new String[0]);
    }

    static Uri[] pickedUris(int resultCode, Intent data) {
        if (resultCode != RESULT_OK || data == null) return null;
        ClipData clip = data.getClipData();
        if (clip != null && clip.getItemCount() > 0) {
            List<Uri> list = new ArrayList<>();
            for (int i = 0; i < clip.getItemCount(); i++) {
                Uri u = clip.getItemAt(i).getUri();
                if (u != null) list.add(u);
            }
            if (!list.isEmpty()) return list.toArray(new Uri[0]);
        }
        Uri u = data.getData();
        return u == null ? null : new Uri[]{u};
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        if (media != null && media.permissionResult(requestCode, grantResults)) return;
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (media != null && media.result(requestCode, resultCode, data)) return;
        super.onActivityResult(requestCode, resultCode, data);
    }

    static String safeName(String name, String fallback) {
        String n = name == null ? "" : name.trim();
        n = n.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]+", "_");
        while (n.startsWith(".")) n = n.substring(1);
        if (n.length() > 120) {
            int dot = n.lastIndexOf('.');
            String ext = dot > 0 && n.length() - dot <= 10 ? n.substring(dot) : "";
            n = n.substring(0, 120 - ext.length()) + ext;
        }
        return n.isEmpty() ? fallback : n;
    }

    static String mimeOf(String name) {
        int dot = name.lastIndexOf('.');
        if (dot >= 0) {
            String m = MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substring(dot + 1).toLowerCase(Locale.ROOT));
            if (m != null) return m;
        }
        return "application/octet-stream";
    }

    static File uniqueFile(File dir, String name) {
        File f = new File(dir, name);
        if (!f.exists()) return f;
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        for (int i = 1; i < 1000; i++) {
            f = new File(dir, base + " (" + i + ")" + ext);
            if (!f.exists()) return f;
        }
        return new File(dir, base + "-" + System.currentTimeMillis() + ext);
    }

    static final class SaveJob {
        OutputStream out;
        Uri uri;
        File file;
        String name;

        void abort(Context context) {
            try {
                if (out != null) out.close();
            } catch (IOException ignored) {
            }
            try {
                if (uri != null) context.getContentResolver().delete(uri, null, null);
            } catch (Exception ignored) {
            }
            if (file != null && file.exists() && !file.delete()) file.deleteOnExit();
        }
    }

    int saveBegin(String name, String mime) {
        String safe = safeName(name, "download");
        String type = mime == null || mime.trim().isEmpty() ? mimeOf(safe) : mime.trim();
        SaveJob job = new SaveJob();
        job.name = safe;
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues values = new ContentValues();
                values.put(MediaStore.MediaColumns.DISPLAY_NAME, safe);
                values.put(MediaStore.MediaColumns.MIME_TYPE, type);
                values.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Chiroot");
                values.put(MediaStore.MediaColumns.IS_PENDING, 1);
                job.uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                if (job.uri == null) throw new IOException("MediaStore");
                job.out = getContentResolver().openOutputStream(job.uri);
            } else {
                File dir = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
                if (dir == null) dir = new File(getFilesDir(), "Download");
                if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("mkdirs");
                job.file = uniqueFile(dir, safe);
                job.out = new FileOutputStream(job.file);
            }
            if (job.out == null) throw new IOException("stream");
            job.out = new BufferedOutputStream(job.out, 1 << 16);
            synchronized (saves) {
                int id = ++saveSeq;
                saves.put(id, job);
                return id;
            }
        } catch (Exception e) {
            job.abort(this);
            toast("Gagal menyimpan " + safe);
            return -1;
        }
    }

    boolean saveChunk(int id, String data) {
        SaveJob job;
        synchronized (saves) {
            job = saves.get(id);
        }
        if (job == null || data == null) return false;
        try {
            job.out.write(Base64.decode(data, Base64.DEFAULT));
            return true;
        } catch (Exception e) {
            saveAbort(id);
            toast("Gagal menyimpan " + job.name);
            return false;
        }
    }

    void saveEnd(int id) {
        SaveJob job;
        synchronized (saves) {
            job = saves.remove(id);
        }
        if (job == null) return;
        try {
            job.out.close();
            job.out = null;
            if (Build.VERSION.SDK_INT >= 29 && job.uri != null) {
                ContentValues values = new ContentValues();
                values.put(MediaStore.MediaColumns.IS_PENDING, 0);
                getContentResolver().update(job.uri, values, null, null);
                toast("Tersimpan di Download/Chiroot \u2726 " + job.name);
            } else if (job.file != null) {
                toast("Tersimpan: " + job.file.getAbsolutePath());
            }
        } catch (Exception e) {
            job.abort(this);
            toast("Gagal menyimpan " + job.name);
        }
    }

    void saveAbort(int id) {
        SaveJob job;
        synchronized (saves) {
            job = saves.remove(id);
        }
        if (job != null) job.abort(this);
    }

    void shareFile(String name, String mime, String data, String title, String text) {
        try {
            File dir = new File(getCacheDir(), "share");
            if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("mkdirs");
            File[] old = dir.listFiles();
            long limit = System.currentTimeMillis() - 10 * 60 * 1000L;
            if (old != null) {
                for (File f : old) {
                    if (f.lastModified() < limit && !f.delete()) f.deleteOnExit();
                }
            }
            String safe = safeName(name, "chiroot.png");
            File out = new File(dir, safe);
            FileOutputStream fos = new FileOutputStream(out);
            try {
                fos.write(Base64.decode(data == null ? "" : data, Base64.DEFAULT));
            } finally {
                fos.close();
            }
            Uri uri = new Uri.Builder().scheme("content").authority(getPackageName() + ".share").appendPath(safe).build();
            String type = mime == null || mime.trim().isEmpty() ? mimeOf(safe) : mime.trim();
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType(type);
            send.putExtra(Intent.EXTRA_STREAM, uri);
            if (title != null && !title.isEmpty()) send.putExtra(Intent.EXTRA_SUBJECT, title);
            if (text != null && !text.isEmpty()) send.putExtra(Intent.EXTRA_TEXT, text);
            send.setClipData(ClipData.newRawUri(safe, uri));
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            final Intent chooser = Intent.createChooser(send, "Bagikan");
            ui.post(() -> {
                try {
                    startActivity(chooser);
                } catch (Exception e) {
                    toast("Tidak ada aplikasi untuk berbagi.");
                }
            });
        } catch (Exception e) {
            toast("Gagal membagikan file.");
        }
    }

    void shareText(String title, String text) {
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        if (title != null && !title.isEmpty()) send.putExtra(Intent.EXTRA_SUBJECT, title);
        send.putExtra(Intent.EXTRA_TEXT, text == null ? "" : text);
        final Intent chooser = Intent.createChooser(send, "Bagikan");
        ui.post(() -> {
            try {
                startActivity(chooser);
            } catch (Exception e) {
                toast("Tidak ada aplikasi untuk berbagi.");
            }
        });
    }

    final class Bridge {
        @JavascriptInterface
        public void media(boolean playing, String title, String artist, double position, double duration, boolean hasSource, String label) {
            final boolean p = playing;
            final boolean h = hasSource;
            final String t = title == null ? "" : title;
            final String ar = artist == null ? "" : artist;
            final String lb = label == null ? "" : label;
            final long pos = (long) position;
            final long dur = (long) duration;
            ui.post(() -> PlaybackService.update(MainActivity.this, p, t, ar, pos, dur, h, lb));
        }

        @JavascriptInterface
        public void art(String base64) {
            Bitmap bitmap = null;
            if (base64 != null && !base64.isEmpty()) {
                try {
                    byte[] bytes = Base64.decode(base64, Base64.DEFAULT);
                    bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                } catch (Exception e) {
                    bitmap = null;
                }
            }
            final Bitmap art = bitmap;
            ui.post(() -> PlaybackService.setArt(art));
        }

        @JavascriptInterface
        public int saveBegin(String name, String mime) {
            return MainActivity.this.saveBegin(name, mime);
        }

        @JavascriptInterface
        public boolean saveChunk(int id, String data) {
            return MainActivity.this.saveChunk(id, data);
        }

        @JavascriptInterface
        public void saveEnd(int id) {
            MainActivity.this.saveEnd(id);
        }

        @JavascriptInterface
        public void saveAbort(int id) {
            MainActivity.this.saveAbort(id);
        }

        @JavascriptInterface
        public void shareFile(String name, String mime, String data, String title, String text) {
            MainActivity.this.shareFile(name, mime, data, title, text);
        }

        @JavascriptInterface
        public void shareText(String title, String text) {
            MainActivity.this.shareText(title, text);
        }
    }

    final class PageClient extends WebViewClient {
        @Override
        public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
            Uri u = request.getUrl();
            if (!"GET".equalsIgnoreCase(request.getMethod())) return null;
            if (isConfigScript(u)) return jsResponse(configJs());
            if (request.isForMainFrame() && isPlayerPage(u)) {
                return livePage(getApplicationContext(), u, pageUrl(), "player", userAgent, true);
            }
            return null;
        }

        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            return route(view, request.getUrl(), request.isForMainFrame());
        }

        @Override
        public void onPageStarted(WebView view, String url, Bitmap favicon) {
            if (view == web) {
                Log.i("ChirootAuth", "webview_page:load_started");
                PlaybackService.halt();
                showLoading();
            }
            super.onPageStarted(view, url, favicon);
        }

        @Override
        public void onPageCommitVisible(WebView view, String url) {
            if (view == web) hideLoading();
            super.onPageCommitVisible(view, url);
        }

        @Override
        public void onPageFinished(WebView view, String url) {
            if (view == web) {
                Log.i("ChirootAuth", "webview_page:load_finished");
                hideLoading();
            }
            super.onPageFinished(view, url);
        }

        @Override
        public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
            if (view == web && request.isForMainFrame()) {
                Log.w("ChirootAuth", "webview_page:main_frame_load_error:" + error.getErrorCode());
                hideLoading();
            }
            super.onReceivedError(view, request, error);
        }

        @Override
        public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
            if (view == web) {
                PlaybackService.halt();
                root.removeView(web);
                web.destroy();
                web = null;
                buildWebView();
                showLoading();
                web.loadUrl(pageUrl());
            }
            return true;
        }
    }

    final class PageChrome extends WebChromeClient {
        @Override
        public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
            return media.choose(callback, params);
        }

        @Override
        public void onPermissionRequest(android.webkit.PermissionRequest request) {
            media.permission(request);
        }

        @Override
        public void onPermissionRequestCanceled(android.webkit.PermissionRequest request) {
            media.permissionCanceled(request);
        }

        @Override
        public boolean onJsAlert(WebView view, String url, String message, final JsResult result) {
            if (isFinishing()) {
                result.cancel();
                return true;
            }
            new AlertDialog.Builder(MainActivity.this, DIALOG_THEME)
                    .setMessage(message)
                    .setPositiveButton(android.R.string.ok, (d, w) -> result.confirm())
                    .setOnCancelListener(d -> result.cancel())
                    .show();
            return true;
        }

        @Override
        public boolean onJsConfirm(WebView view, String url, String message, final JsResult result) {
            if (isFinishing()) {
                result.cancel();
                return true;
            }
            new AlertDialog.Builder(MainActivity.this, DIALOG_THEME)
                    .setMessage(message)
                    .setPositiveButton(android.R.string.ok, (d, w) -> result.confirm())
                    .setNegativeButton(android.R.string.cancel, (d, w) -> result.cancel())
                    .setOnCancelListener(d -> result.cancel())
                    .show();
            return true;
        }

        @Override
        public boolean onJsPrompt(WebView view, String url, String message, String defaultValue, final JsPromptResult result) {
            if (isFinishing()) {
                result.cancel();
                return true;
            }
            final EditText input = new EditText(MainActivity.this);
            input.setSingleLine(true);
            if (defaultValue != null) input.setText(defaultValue);
            new AlertDialog.Builder(MainActivity.this, DIALOG_THEME)
                    .setMessage(message)
                    .setView(input)
                    .setPositiveButton(android.R.string.ok, (d, w) -> result.confirm(input.getText().toString()))
                    .setNegativeButton(android.R.string.cancel, (d, w) -> result.cancel())
                    .setOnCancelListener(d -> result.cancel())
                    .show();
            return true;
        }
    }

    public static class AuthCallbackActivity extends Activity {
        @Override
        protected void onCreate(Bundle savedInstanceState) {
            super.onCreate(savedInstanceState);
            Intent source = getIntent();
            Uri data = source == null ? null : source.getData();
            if (data != null) {
                String path = data.getPath();
                String target = path != null && path.startsWith("/admin") ? packagePrefix() + "AdminActivity" : MainActivity.class.getName();
                Intent forward = new Intent(Intent.ACTION_VIEW, data);
                forward.setClassName(this, target);
                forward.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                try {
                    startActivity(forward);
                } catch (Exception ignored) {
                }
            }
            finish();
        }
    }

    public static class PlaybackService extends Service {
        static final String CHANNEL = "chiroot_playback";
        static final int NOTIFY_ID = 7301;
        static final String ACTION_START = "com.chiroot.action.START";
        static final String ACTION_TOGGLE = "com.chiroot.action.TOGGLE";
        static final String ACTION_NEXT = "com.chiroot.action.NEXT";
        static final String ACTION_PREV = "com.chiroot.action.PREV";
        static final String ACTION_CLOSE = "com.chiroot.action.CLOSE";
        static final long IDLE_MS = 10 * 60 * 1000L;
        static final long WAKE_HOLD_MS = 30 * 1000L;

        static PlaybackService instance;
        static boolean sPlaying;
        static String sTitle = "Chiroot";
        static String sArtist = "";
        static long sPosition;
        static long sDuration;
        static String sLabel = "";
        static Bitmap sArt;
        static Bitmap vinylCache;
        static int vinylColor;

        MediaSession session;
        PowerManager.WakeLock wakeLock;
        boolean foreground;
        boolean noisyRegistered;
        final Handler handler = new Handler(Looper.getMainLooper());
        final Runnable idleStop = this::shutdown;
        final Runnable releaseWake = this::releaseWakeLock;
        final BroadcastReceiver noisy = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(intent.getAction())) MainActivity.media("pause", 0);
            }
        };

        void releaseWakeLock() {
            if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        }

        static void update(Context context, boolean playing, String title, String artist, long position, long duration, boolean hasSource, String label) {
            sPlaying = playing && hasSource;
            sTitle = title.trim().isEmpty() ? "Chiroot" : title.trim();
            sArtist = artist.trim();
            sPosition = Math.max(0, position);
            sDuration = Math.max(0, duration);
            sLabel = label;
            PlaybackService s = instance;
            if (s != null) {
                if (hasSource) s.refresh();
                else s.shutdown();
                return;
            }
            if (!sPlaying) return;
            Intent i = new Intent(context, PlaybackService.class).setAction(ACTION_START);
            try {
                if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(i);
                else context.startService(i);
            } catch (Exception ignored) {
            }
        }

        static void setArt(Bitmap art) {
            sArt = art;
            PlaybackService s = instance;
            if (s != null && s.foreground) s.refresh();
        }

        static void halt() {
            PlaybackService s = instance;
            if (s != null) s.shutdown();
        }

        static Bitmap vinyl(String label) {
            int color = 0xFFD84A3A;
            try {
                if (label != null && label.matches("#[0-9a-fA-F]{6}")) color = Color.parseColor(label);
            } catch (Exception ignored) {
            }
            if (vinylCache != null && vinylColor == color) return vinylCache;
            Bitmap b = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(b);
            c.drawColor(PAPER);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setColor(0xFF1E1E24);
            c.drawCircle(128, 128, 118, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(2f);
            p.setColor(0xFF3A3944);
            for (int r = 52; r <= 110; r += 8) c.drawCircle(128, 128, r, p);
            p.setStyle(Paint.Style.FILL);
            p.setColor(color);
            c.drawCircle(128, 128, 42, p);
            p.setColor(PAPER);
            c.drawCircle(128, 128, 6, p);
            p.setStyle(Paint.Style.STROKE);
            p.setColor(INK);
            p.setStrokeWidth(5f);
            c.drawCircle(128, 128, 118, p);
            p.setStrokeWidth(3f);
            c.drawCircle(128, 128, 42, p);
            vinylCache = b;
            vinylColor = color;
            return b;
        }

        @Override
        public void onCreate() {
            super.onCreate();
            instance = this;
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationChannel channel = new NotificationChannel(CHANNEL, "Pemutar Musik", NotificationManager.IMPORTANCE_LOW);
                channel.setDescription("Kontrol lagu yang sedang diputar");
                channel.setShowBadge(false);
                NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
                if (nm != null) nm.createNotificationChannel(channel);
            }
            session = new MediaSession(this, "Chiroot");
            session.setCallback(new MediaSession.Callback() {
                @Override
                public void onPlay() {
                    MainActivity.media("play", 0);
                }

                @Override
                public void onPause() {
                    MainActivity.media("pause", 0);
                }

                @Override
                public void onSkipToNext() {
                    MainActivity.media("next", 0);
                }

                @Override
                public void onSkipToPrevious() {
                    MainActivity.media("prev", 0);
                }

                @Override
                public void onStop() {
                    MainActivity.media("pause", 0);
                    shutdown();
                }

                @Override
                public void onSeekTo(long pos) {
                    MainActivity.media("seek", pos);
                }
            });
            if (Build.VERSION.SDK_INT < 26) {
                session.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS | MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);
            }
            session.setActive(true);
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null) {
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Chiroot:playback");
                wakeLock.setReferenceCounted(false);
            }
            IntentFilter filter = new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(noisy, filter, Context.RECEIVER_NOT_EXPORTED);
            else registerReceiver(noisy, filter);
            noisyRegistered = true;
        }

        @Override
        public int onStartCommand(Intent intent, int flags, int startId) {
            instance = this;
            String action = intent == null ? null : intent.getAction();
            if (ACTION_START.equals(action)) {
                refresh();
                return START_NOT_STICKY;
            }
            if (ACTION_TOGGLE.equals(action)) {
                MainActivity.media(sPlaying ? "pause" : "play", 0);
            } else if (ACTION_NEXT.equals(action)) {
                MainActivity.media("next", 0);
            } else if (ACTION_PREV.equals(action)) {
                MainActivity.media("prev", 0);
            } else if (ACTION_CLOSE.equals(action)) {
                MainActivity.media("pause", 0);
                shutdown();
                return START_NOT_STICKY;
            }
            if (!foreground) shutdown();
            return START_NOT_STICKY;
        }

        void refresh() {
            if (session == null) return;
            long actions = PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE
                    | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS
                    | PlaybackState.ACTION_STOP | PlaybackState.ACTION_SEEK_TO;
            session.setPlaybackState(new PlaybackState.Builder()
                    .setActions(actions)
                    .setState(sPlaying ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED, sPosition, sPlaying ? 1f : 0f, SystemClock.elapsedRealtime())
                    .build());
            Bitmap art = sArt != null ? sArt : vinyl(sLabel);
            MediaMetadata.Builder meta = new MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE, sTitle)
                    .putString(MediaMetadata.METADATA_KEY_ARTIST, sArtist)
                    .putString(MediaMetadata.METADATA_KEY_ALBUM, "Chiroot")
                    .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, art);
            if (sDuration > 0) meta.putLong(MediaMetadata.METADATA_KEY_DURATION, sDuration);
            session.setMetadata(meta.build());
            Notification notification = buildNotification(art);
            if (!foreground) {
                try {
                    if (Build.VERSION.SDK_INT >= 29) {
                        startForeground(NOTIFY_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
                    } else {
                        startForeground(NOTIFY_ID, notification);
                    }
                    foreground = true;
                } catch (Exception e) {
                    shutdown();
                    return;
                }
            } else {
                NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
                if (nm != null) nm.notify(NOTIFY_ID, notification);
            }
            handler.removeCallbacks(idleStop);
            handler.removeCallbacks(releaseWake);
            if (sPlaying) {
                if (wakeLock != null) wakeLock.acquire(6 * 60 * 60 * 1000L);
            } else {
                handler.postDelayed(releaseWake, WAKE_HOLD_MS);
                handler.postDelayed(idleStop, IDLE_MS);
            }
        }

        Notification buildNotification(Bitmap art) {
            Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, CHANNEL) : new Notification.Builder(this);
            b.setSmallIcon(sPlaying ? android.R.drawable.ic_media_play : android.R.drawable.ic_media_pause)
                    .setContentTitle(sTitle)
                    .setContentText(sArtist)
                    .setLargeIcon(art)
                    .setContentIntent(openIntent())
                    .setDeleteIntent(action(ACTION_CLOSE, 5))
                    .setOngoing(sPlaying)
                    .setShowWhen(false)
                    .setOnlyAlertOnce(true)
                    .setVisibility(Notification.VISIBILITY_PUBLIC)
                    .setCategory(Notification.CATEGORY_TRANSPORT)
                    .addAction(new Notification.Action.Builder(Icon.createWithResource(this, android.R.drawable.ic_media_previous), "Sebelumnya", action(ACTION_PREV, 1)).build())
                    .addAction(new Notification.Action.Builder(Icon.createWithResource(this, sPlaying ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play), sPlaying ? "Jeda" : "Putar", action(ACTION_TOGGLE, 2)).build())
                    .addAction(new Notification.Action.Builder(Icon.createWithResource(this, android.R.drawable.ic_media_next), "Berikutnya", action(ACTION_NEXT, 3)).build())
                    .addAction(new Notification.Action.Builder(Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel), "Tutup", action(ACTION_CLOSE, 4)).build())
                    .setStyle(new Notification.MediaStyle().setMediaSession(session.getSessionToken()).setShowActionsInCompactView(0, 1, 2));
            if (Build.VERSION.SDK_INT >= 31) b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
            return b.build();
        }

        PendingIntent action(String name, int code) {
            Intent i = new Intent(this, PlaybackService.class).setAction(name);
            return PendingIntent.getService(this, code, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        }

        PendingIntent openIntent() {
            Intent i = new Intent(this, MainActivity.class)
                    .setAction(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_LAUNCHER)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            return PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        }

        void shutdown() {
            handler.removeCallbacks(idleStop);
            handler.removeCallbacks(releaseWake);
            releaseWakeLock();
            if (foreground) {
                stopForeground(STOP_FOREGROUND_REMOVE);
                foreground = false;
            }
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(NOTIFY_ID);
            if (instance == this) instance = null;
            stopSelf();
        }

        @Override
        public void onTaskRemoved(Intent rootIntent) {
            MainActivity.media("pause", 0);
            shutdown();
            super.onTaskRemoved(rootIntent);
        }

        @Override
        public void onDestroy() {
            handler.removeCallbacksAndMessages(null);
            if (noisyRegistered) {
                try {
                    unregisterReceiver(noisy);
                } catch (Exception ignored) {
                }
                noisyRegistered = false;
            }
            releaseWakeLock();
            if (session != null) {
                session.setActive(false);
                session.release();
                session = null;
            }
            if (instance == this) instance = null;
            super.onDestroy();
        }

        @Override
        public IBinder onBind(Intent intent) {
            return null;
        }
    }

    public static class ShareProvider extends ContentProvider {
        @Override
        public boolean onCreate() {
            return true;
        }

        File fileFor(Uri uri) {
            Context context = getContext();
            String name = uri.getLastPathSegment();
            if (context == null || name == null || name.contains("/") || name.contains("..")) return null;
            File f = new File(new File(context.getCacheDir(), "share"), name);
            return f.isFile() ? f : null;
        }

        @Override
        public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
            File f = fileFor(uri);
            if (f == null) return null;
            String[] columns = projection != null ? projection : new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
            List<String> names = new ArrayList<>();
            List<Object> values = new ArrayList<>();
            for (String column : columns) {
                if (OpenableColumns.DISPLAY_NAME.equals(column)) {
                    names.add(column);
                    values.add(f.getName());
                } else if (OpenableColumns.SIZE.equals(column)) {
                    names.add(column);
                    values.add(f.length());
                }
            }
            MatrixCursor cursor = new MatrixCursor(names.toArray(new String[0]), 1);
            cursor.addRow(values.toArray());
            return cursor;
        }

        @Override
        public String getType(Uri uri) {
            File f = fileFor(uri);
            return f == null ? null : mimeOf(f.getName());
        }

        @Override
        public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
            File f = fileFor(uri);
            if (f == null) throw new FileNotFoundException(String.valueOf(uri));
            return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
        }

        @Override
        public Uri insert(Uri uri, ContentValues values) {
            return null;
        }

        @Override
        public int delete(Uri uri, String selection, String[] selectionArgs) {
            return 0;
        }

        @Override
        public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
            return 0;
        }
    }

    /**
     * Gaya khusus TV: viewport tanpa zoom (resolusi penuh), fokus elemen yang
     * jelas agar navigasi remote terlihat pasti, dan target sentuh yang lebih
     * besar agar tidak salah pencet.
     */
    static final String TV_CSS =
            "html, body { margin: 0 !important; padding: 0 !important; width: 100% !important; box-sizing: border-box !important; overflow-x: hidden !important; }"
                    + "body { overflow-y: auto !important; }"
                    + ":focus { outline: 3px solid rgba(216,74,58,0.95) !important; outline-offset: 2px !important; }"
                    + "a, button, [role=\"button\"], input, select, textarea { min-height: 48px !important; }"
                    + "input, textarea, select { font-size: 18px !important; }"
                    + ".chiroot-tv-focus, .chiroot-tv-focus:focus { outline: 3px solid #fff !important; outline-offset: 3px !important; box-shadow: 0 0 0 3px rgba(255,255,255,.85), 0 0 14px rgba(255,255,255,.9) !important; }"
                    + "#chiroot-tv-hint { position: fixed; top: 12px; right: 12px; z-index: 2147483647; background: rgba(26,26,26,.88); color: #fff; font: 600 13px/1.45 sans-serif; padding: 7px 14px; border-radius: 999px; pointer-events: none; max-width: 70vw; text-align: right; }";

    /**
     * Inyeksi head khusus TV: meta viewport tanpa zoom agar semua konten tampil
     * utuh di layar, plus gaya fokus untuk navigasi remote yang jelas.
     */
    static String tvHead() {
        return "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1, maximum-scale=1, minimum-scale=1, user-scalable=no\">"
                + "<style id=\"chiroot-tv\">" + TV_CSS + "</style>";
    }

    /**
     * Navigasi khusus TV mirip pencet Tab di keyboard: kumpulkan semua elemen
     * yang bisa dipilih (link, button, input, elemen role=button/onclick,
     * termasuk menu sisi di web), lalu cycle fokusnya. Border putih
     * (.chiroot-tv-focus) nontonin posisi fokus. Tombol Tab selalu meng-cycle;
     * tombol Menu di remot menyalakan mode navigasi arah sehingga arrow
     * (← ↑ → ↓) bisa pilih elemen dan Enter/DPAD_CENTER menjalankannya,
     * Esc/Menu keluar ke mode scroll biasa.
     */
    static final String FOCUS_JS =
            "(function () {\n" +
            "  if (window.__chirootFocusNav) return;\n" +
            "  window.__chirootFocusNav = true;\n" +
            "  try {\n" +
            "    var mode = false;\n" +
            "    var list = [];\n" +
            "    var index = -1;\n" +
            "    var current = null;\n" +
            "    var hint = null;\n" +
            "    var hintTimer = null;\n" +
            "    var rebuildTimer = null;\n" +
            "\n" +
            "    function keyOf(e) { return (e.key || '').toLowerCase(); }\n" +
            "    function codeOf(e) { return e.code || ''; }\n" +
            "    function kcOf(e) { return e.keyCode || 0; }\n" +
            "\n" +
            "    function visible(el) {\n" +
            "      try {\n" +
            "        return !!(el.offsetWidth || el.offsetHeight || el.getClientRects().length);\n" +
            "      } catch (err) { return true; }\n" +
            "    }\n" +
            "\n" +
            "    function focusables() {\n" +
            "      var out = [];\n" +
            "      var sel = 'a[href], button, input, select, textarea, summary, [role=\"button\"], [role=\"link\"], [tabindex], [onclick]';\n" +
            "      var nodes = document.querySelectorAll(sel);\n" +
            "      for (var i = 0; i < nodes.length; i++) {\n" +
            "        var el = nodes[i];\n" +
            "        try {\n" +
            "          if (!visible(el)) continue;\n" +
            "          if (el.disabled) continue;\n" +
            "          if (el.getAttribute('aria-hidden') === 'true') continue;\n" +
            "          if (el.tagName === 'A' && !el.href) continue;\n" +
            "          if ((el.hasAttribute('role') || el.hasAttribute('onclick')) && !el.hasAttribute('tabindex')) {\n" +
            "            el.setAttribute('data-chiroot-tv-tab', '1');\n" +
            "            el.setAttribute('tabindex', '0');\n" +
            "          }\n" +
            "          out.push(el);\n" +
            "        } catch (err) {}\n" +
            "      }\n" +
            "      return out;\n" +
            "    }\n" +
            "\n" +
            "    function rebuild() {\n" +
            "      list = focusables();\n" +
            "      if (index >= list.length) index = list.length > 0 ? list.length - 1 : -1;\n" +
            "      if (current && list.indexOf(current) < 0) clearRing();\n" +
            "      if (mode && !current && list.length) applyRing(list[index < 0 ? 0 : index]);\n" +
            "    }\n" +
            "\n" +
            "    function scheduleRebuild() {\n" +
            "      if (rebuildTimer) clearTimeout(rebuildTimer);\n" +
            "      rebuildTimer = setTimeout(rebuild, 250);\n" +
            "    }\n" +
            "\n" +
            "    function applyRing(el) {\n" +
            "      if (el === current) return;\n" +
            "      if (current) { try { current.classList.remove('chiroot-tv-focus'); } catch (err) {} }\n" +
            "      current = el;\n" +
            "      if (el) { try { el.classList.add('chiroot-tv-focus'); el.focus(); } catch (err) {} }\n" +
            "    }\n" +
            "\n" +
            "    function clearRing() {\n" +
            "      if (current) { try { current.classList.remove('chiroot-tv-focus'); } catch (err) {} }\n" +
            "      current = null;\n" +
            "    }\n" +
            "\n" +
            "    function showHint(on) {\n" +
            "      if (on && !hint) {\n" +
            "        hint = document.createElement('div');\n" +
            "        hint.id = 'chiroot-tv-hint';\n" +
            "        hint.textContent = 'NAVIGASI TAB: arah pilih, Enter buka, Esc/Menu keluar';\n" +
            "        if (document.body) document.body.appendChild(hint);\n" +
            "        else document.documentElement.appendChild(hint);\n" +
            "      }\n" +
            "      if (hint) hint.style.display = on ? 'block' : 'none';\n" +
            "    }\n" +
            "\n" +
            "    function move(delta) {\n" +
            "      if (!list.length) rebuild();\n" +
            "      if (!list.length) return;\n" +
            "      if (index < 0) index = delta > 0 ? 0 : list.length - 1;\n" +
            "      else index = (index + delta + list.length) % list.length;\n" +
            "      applyRing(list[index]);\n" +
            "    }\n" +
            "\n" +
            "    function activate() {\n" +
            "      var el = list[index];\n" +
            "      if (!el) return;\n" +
            "      try {\n" +
            "        var tag = el.tagName;\n" +
            "        if (tag === 'A' && el.href) { el.click(); return; }\n" +
            "        if (tag === 'BUTTON' || el.getAttribute('role') === 'button' || el.hasAttribute('onclick')) { el.click(); return; }\n" +
            "        if (tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT') { el.focus(); return; }\n" +
            "        el.click();\n" +
            "      } catch (err) {}\n" +
            "    }\n" +
            "\n" +
            "    function toggleMode(on) {\n" +
            "      mode = on;\n" +
            "      if (mode) {\n" +
            "        if (!list.length) rebuild();\n" +
            "        if (list.length && index < 0) applyRing(list[0]);\n" +
            "        showHint(true);\n" +
            "      } else {\n" +
            "        clearRing();\n" +
            "        showHint(false);\n" +
            "      }\n" +
            "    }\n" +
            "\n" +
            "    function onKeyDown(e) {\n" +
            "      try {\n" +
            "        var k = keyOf(e);\n" +
            "        var c = codeOf(e);\n" +
            "        var code = kcOf(e);\n" +
            "        if (k === 'tab' || code === 9) {\n" +
            "          e.preventDefault();\n" +
            "          e.stopPropagation();\n" +
            "          if (!list.length) rebuild();\n" +
            "          if (list.length) move(1);\n" +
            "          return;\n" +
            "        }\n" +
            "        if (k === 'escape' || code === 27) {\n" +
            "          if (mode) toggleMode(false);\n" +
            "          return;\n" +
            "        }\n" +
            "        if (code === 82 || c === 'menu') {\n" +
            "          e.preventDefault();\n" +
            "          e.stopPropagation();\n" +
            "          toggleMode(!mode);\n" +
            "          return;\n" +
            "        }\n" +
            "        if (mode) {\n" +
            "          if (k === 'arrowup' || code === 19 || c === 'arrowup') { e.preventDefault(); e.stopPropagation(); move(-1); return; }\n" +
            "          if (k === 'arrowdown' || code === 20 || c === 'arrowdown') { e.preventDefault(); e.stopPropagation(); move(1); return; }\n" +
            "          if (k === 'arrowleft' || code === 21 || c === 'arrowleft') { e.preventDefault(); e.stopPropagation(); move(-1); return; }\n" +
            "          if (k === 'arrowright' || code === 22 || c === 'arrowright') { e.preventDefault(); e.stopPropagation(); move(1); return; }\n" +
            "          if (k === 'enter' || code === 13 || code === 23 || c === 'enter') { e.preventDefault(); e.stopPropagation(); activate(); return; }\n" +
            "          if (code === 32 || c === 'space') { e.preventDefault(); e.stopPropagation(); activate(); return; }\n" +
            "        }\n" +
            "      } catch (err) {}\n" +
            "    }\n" +
            "\n" +
            "    document.addEventListener('keydown', onKeyDown, true);\n" +
            "\n" +
            "    function start() {\n" +
            "      rebuild();\n" +
            "      showHint(true);\n" +
            "      if (hintTimer) clearTimeout(hintTimer);\n" +
            "      hintTimer = setTimeout(function () { if (!mode) showHint(false); }, 4000);\n" +
            "    }\n" +
            "\n" +
            "    if (document.readyState === 'loading') {\n" +
            "      document.addEventListener('DOMContentLoaded', start);\n" +
            "    } else {\n" +
            "      start();\n" +
            "    }\n" +
            "\n" +
            "    try {\n" +
            "      var mo = new MutationObserver(scheduleRebuild);\n" +
            "      mo.observe(document.documentElement, { childList: true, subtree: true });\n" +
            "    } catch (err) {}\n" +
            "    window.addEventListener('resize', rebuild);\n" +
            "  } catch (err) {}\n" +
            "})();";

    static final String BACK_JS =
            "(function () {\n" +
            "  try {\n" +
            "    var open = document.querySelectorAll('.modal-overlay.open, .delete-confirm-overlay, .avatar-menu.open');\n" +
            "    var list = [];\n" +
            "    for (var i = 0; i < open.length; i++) { if (open[i].id !== 'onboard-modal') list.push(open[i]); }\n" +
            "    if (!list.length) return 'none';\n" +
            "    document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', code: 'Escape', keyCode: 27, which: 27, bubbles: true, cancelable: true }));\n" +
            "    for (var j = 0; j < list.length; j++) {\n" +
            "      var m = list[j];\n" +
            "      if (!m.isConnected) continue;\n" +
            "      if (m.classList.contains('delete-confirm-overlay')) { m.remove(); continue; }\n" +
            "      if (m.classList.contains('open')) {\n" +
            "        var c = m.querySelector('.modal-close');\n" +
            "        if (c) c.click();\n" +
            "        else { m.classList.remove('open'); m.setAttribute('aria-hidden', 'true'); }\n" +
            "      }\n" +
            "    }\n" +
            "    return 'closed';\n" +
            "  } catch (e) { return 'none'; }\n" +
            "})()";

    /**
     * Supabase JS accepts asynchronous Storage methods. Route only its default
     * project auth-token key to an AES-GCM/Android-Keystore backed native store,
     * installed in the document head before the site initializes its client.
     */
    static final String AUTH_SESSION_JS =
            "(function(){\n" +
            "  if(window.__chirootSecureAuth) return;\n" +
            "  var B=window.ChirootAuth, K='sb-astuagdezahmuuwjoghf-auth-token';\n" +
            "  if(!B||typeof B.postMessage!=='function') return;\n" +
            "  var s; try{s=window.localStorage;}catch(e){return;}\n" +
            "  var p=Storage.prototype, get=p.getItem, set=p.setItem, remove=p.removeItem, clear=p.clear;\n" +
            "  var pending={},seq=0,expiresAt=0,expiredAtBoot=false,migration=null,readLogged=false;\n" +
            "  function diag(code){try{B.postMessage(JSON.stringify({id:String(++seq),action:'diagnostic',code:code}));}catch(e){}}\n" +
            "  function ask(action,key,value){return new Promise(function(resolve,reject){var id=String(++seq),timer=window.setTimeout(function(){delete pending[id];reject(new Error('native storage timeout'));},8000);pending[id]=function(reply){window.clearTimeout(timer);resolve(reply);};var m={id:id,action:action};if(key)m.key=key;if(value!==undefined)m.value=value;try{B.postMessage(JSON.stringify(m));}catch(e){window.clearTimeout(timer);delete pending[id];reject(e);}});}\n" +
            "  B.onmessage=function(e){try{var r=JSON.parse(e.data||'{}'),f=pending[String(r.id)];if(f){delete pending[String(r.id)];f(r);}}catch(x){}};\n" +
            "  function rawRemove(){try{remove.call(s,K);}catch(e){}}\n" +
            "  function isSupabaseAuthKey(k){return /^sb-[a-z0-9]+-auth-token$/.test(String(k));}\n" +
            "  diag('adapter_initialized');\n" +
            "  var statePromise=ask('snapshot').then(function(r){var st=r.snapshot||{status:'error'};if(st.status==='active'&&st.key===K){expiresAt=Number(st.expiresAt)||0;diag('initial_session_record_present');}else if(st.status==='expired'){expiredAtBoot=true;rawRemove();diag('initial_session_expired');}else if(st.status==='none'){diag('initial_no_session');}else{diag('initial_restore_error');}return st;}).catch(function(){diag('initial_restore_error');return {status:'error'};});\n" +
            "  function renewState(){statePromise=ask('snapshot').then(function(r){var st=r.snapshot||{status:'error'};expiresAt=st.status==='active'?Number(st.expiresAt)||0:0;return st;}).catch(function(){return {status:'error'};});return statePromise;}\n" +
            "  p.getItem=function(k){if(this!==s||String(k)!==K){if(this===s&&isSupabaseAuthKey(k))diag('supabase_storage_key_mismatch');return get.call(this,k);}if(!readLogged){readLogged=true;diag('supabase_storage_read_started');}return statePromise.then(function(st){if(st.status==='error'){diag('initial_restore_error');throw new Error('native session restoration failed');}if(st.status==='active'&&st.key===K){if(expiresAt&&Date.now()>=expiresAt){rawRemove();expiresAt=0;return ask('remove',K).then(function(){return null;});}rawRemove();diag('supabase_storage_read_restored');return st.session;}if(st.status==='expired'){rawRemove();diag('initial_session_expired');return null;}if(expiredAtBoot)return null;var old=get.call(s,K);if(!old){diag('supabase_storage_read_empty');return null;}if(!migration){migration=ask('put',K,old).then(function(r){if(r.ok){rawRemove();return renewState().then(function(next){return next.status==='active'?next.session:null;});}rawRemove();return null;}).catch(function(){rawRemove();return renewState().then(function(next){return next.status==='active'?next.session:null;}).catch(function(){return null;});});}return migration;});};\n" +
            "  p.setItem=function(k,v){if(this!==s||String(k)!==K){if(this===s&&isSupabaseAuthKey(k))diag('supabase_storage_key_mismatch');return set.call(this,k,v);}v=String(v);try{var x=JSON.parse(v);if(!x||!x.access_token||!x.refresh_token){return ask('remove',K).then(function(){expiresAt=0;rawRemove();return undefined;});}}catch(e){return ask('remove',K).then(function(){expiresAt=0;rawRemove();return undefined;});}return ask('put',K,v).then(function(r){if(!r.ok)throw new Error('secure session storage unavailable');rawRemove();return renewState().then(function(){return undefined;});});};\n" +
            "  p.removeItem=function(k){if(this!==s||String(k)!==K){if(this===s&&isSupabaseAuthKey(k))diag('supabase_storage_key_mismatch');return remove.call(this,k);}expiresAt=0;rawRemove();return ask('remove',K).catch(function(){});};\n" +
            "  p.clear=function(){if(this!==s)return clear.call(this);expiresAt=0;return ask('clear').catch(function(){}).then(function(){return clear.call(s);});};\n" +
            "  window.__chirootSecureAuth=true;diag('supabase_storage_adapter_installed');\n" +
            "  function checkExpiry(){if(!expiresAt||Date.now()<expiresAt)return;expiresAt=0;rawRemove();ask('remove',K).catch(function(){}).then(function(){if(document.readyState!=='loading'){document.documentElement.style.visibility='hidden';location.reload();}});}\n" +
            "  window.setInterval(checkExpiry,30000);document.addEventListener('visibilitychange',checkExpiry);\n" +
            "  window.addEventListener('error',function(){diag('page_javascript_error');});\n" +
            "  window.addEventListener('unhandledrejection',function(){diag('page_unhandled_rejection');});\n" +
            "})();";

    static final String BRIDGE_JS =
            "(function () {\n" +
            "  if (window.__chirootAndroid) return;\n" +
            "  window.__chirootAndroid = true;\n" +
            "  var A = window.ChirootAndroid;\n" +
            "  if (!A) return;\n" +
            "\n" +
            "  var blobs = {};\n" +
            "  try {\n" +
            "    var makeUrl = URL.createObjectURL;\n" +
            "    var dropUrl = URL.revokeObjectURL;\n" +
            "    URL.createObjectURL = function (obj) {\n" +
            "      var url = makeUrl.apply(URL, arguments);\n" +
            "      try { if (obj instanceof Blob) blobs[url] = obj; } catch (e) {}\n" +
            "      return url;\n" +
            "    };\n" +
            "    URL.revokeObjectURL = function (url) {\n" +
            "      try { if (blobs[url]) setTimeout(function () { delete blobs[url]; }, 120000); } catch (e) {}\n" +
            "      return dropUrl.apply(URL, arguments);\n" +
            "    };\n" +
            "  } catch (e) {}\n" +
            "\n" +
            "  function saveBlob(blob, name) {\n" +
            "    var id = A.saveBegin(String(name || 'download'), String(blob.type || ''));\n" +
            "    if (id < 0) return;\n" +
            "    var size = blob.size, step = 786432, pos = 0;\n" +
            "    function next() {\n" +
            "      if (pos >= size) { A.saveEnd(id); return; }\n" +
            "      var reader = new FileReader();\n" +
            "      reader.onload = function () {\n" +
            "        var s = String(reader.result || '');\n" +
            "        if (!A.saveChunk(id, s.substring(s.indexOf(',') + 1))) return;\n" +
            "        next();\n" +
            "      };\n" +
            "      reader.onerror = function () { A.saveAbort(id); };\n" +
            "      reader.readAsDataURL(blob.slice(pos, pos + step));\n" +
            "      pos += step;\n" +
            "    }\n" +
            "    next();\n" +
            "  }\n" +
            "\n" +
            "  function saveDataUrl(url, name) {\n" +
            "    var comma = url.indexOf(',');\n" +
            "    if (comma < 0) return;\n" +
            "    var meta = url.substring(5, comma);\n" +
            "    var body = url.substring(comma + 1);\n" +
            "    var mime = meta.split(';')[0] || '';\n" +
            "    if (!/;base64/i.test(meta)) {\n" +
            "      saveBlob(new Blob([decodeURIComponent(body)], { type: mime || 'text/plain' }), name);\n" +
            "      return;\n" +
            "    }\n" +
            "    var id = A.saveBegin(String(name || 'download'), mime);\n" +
            "    if (id < 0) return;\n" +
            "    for (var i = 0; i < body.length; i += 1048576) {\n" +
            "      if (!A.saveChunk(id, body.substring(i, i + 1048576))) return;\n" +
            "    }\n" +
            "    A.saveEnd(id);\n" +
            "  }\n" +
            "\n" +
            "  var anchorClick = HTMLAnchorElement.prototype.click;\n" +
            "  HTMLAnchorElement.prototype.click = function () {\n" +
            "    try {\n" +
            "      var name = this.getAttribute('download');\n" +
            "      var href = String(this.href || '');\n" +
            "      if (name !== null) {\n" +
            "        if (href.indexOf('blob:') === 0 && blobs[href]) { saveBlob(blobs[href], name); return; }\n" +
            "        if (href.indexOf('data:') === 0) { saveDataUrl(href, name); return; }\n" +
            "      }\n" +
            "    } catch (e) {}\n" +
            "    return anchorClick.apply(this, arguments);\n" +
            "  };\n" +
            "\n" +
            "  if (!navigator.share) {\n" +
            "    try {\n" +
            "      navigator.share = function (data) {\n" +
            "        return new Promise(function (resolve, reject) {\n" +
            "          try {\n" +
            "            data = data || {};\n" +
            "            var text = [data.text, data.url].filter(function (v) { return !!v; }).join('\\n');\n" +
            "            var title = String(data.title || '');\n" +
            "            var files = data.files || [];\n" +
            "            if (!files.length) { A.shareText(title, text); resolve(); return; }\n" +
            "            var file = files[0];\n" +
            "            var reader = new FileReader();\n" +
            "            reader.onload = function () {\n" +
            "              var s = String(reader.result || '');\n" +
            "              A.shareFile(String(file.name || 'chiroot.png'), String(file.type || ''), s.substring(s.indexOf(',') + 1), title, text);\n" +
            "              resolve();\n" +
            "            };\n" +
            "            reader.onerror = function () { reject(new Error('share failed')); };\n" +
            "            reader.readAsDataURL(file);\n" +
            "          } catch (e) { reject(e); }\n" +
            "        });\n" +
            "      };\n" +
            "      navigator.canShare = function (data) { return !!data; };\n" +
            "    } catch (e) {}\n" +
            "  }\n" +
            "\n" +
            "  function el(id) { return document.getElementById(id); }\n" +
            "  function currentTrack() {\n" +
            "    try { return (typeof tracks !== 'undefined' && tracks && tracks[currentIndex]) || null; } catch (e) { return null; }\n" +
            "  }\n" +
            "\n" +
            "  var artKey = null, artSeq = 0;\n" +
            "  function sendArt(cover) {\n" +
            "    var seq = ++artSeq;\n" +
            "    if (!cover) { A.art(''); return; }\n" +
            "    var img = new Image();\n" +
            "    img.crossOrigin = 'anonymous';\n" +
            "    img.onload = function () {\n" +
            "      if (seq !== artSeq) return;\n" +
            "      try {\n" +
            "        var w = img.naturalWidth || img.width, h = img.naturalHeight || img.height, m = Math.min(w, h);\n" +
            "        if (!m) { A.art(''); return; }\n" +
            "        var c = document.createElement('canvas');\n" +
            "        c.width = 320;\n" +
            "        c.height = 320;\n" +
            "        c.getContext('2d').drawImage(img, (w - m) / 2, (h - m) / 2, m, m, 0, 0, 320, 320);\n" +
            "        var d = c.toDataURL('image/jpeg', 0.86);\n" +
            "        A.art(d.substring(d.indexOf(',') + 1));\n" +
            "      } catch (e) { A.art(''); }\n" +
            "    };\n" +
            "    img.onerror = function () { if (seq === artSeq) A.art(''); };\n" +
            "    img.src = cover;\n" +
            "  }\n" +
            "\n" +
            "  function report() {\n" +
            "    try {\n" +
            "      var a = el('audio');\n" +
            "      if (!a) return;\n" +
            "      var t = el('song-title'), r = el('artist-name'), tr = currentTrack();\n" +
            "      var dur = isFinite(a.duration) ? a.duration * 1000 : 0;\n" +
            "      A.media(!a.paused && !a.ended,\n" +
            "        t ? String(t.textContent || '') : '',\n" +
            "        r ? String(r.textContent || '') : '',\n" +
            "        (a.currentTime || 0) * 1000,\n" +
            "        dur,\n" +
            "        !!(a.currentSrc || a.getAttribute('src')),\n" +
            "        tr && tr.labelColor ? String(tr.labelColor) : '');\n" +
            "      var cover = tr && tr.cover ? String(tr.cover) : '';\n" +
            "      if (cover !== artKey) { artKey = cover; sendArt(cover); }\n" +
            "    } catch (e) {}\n" +
            "  }\n" +
            "\n" +
            "  ['play', 'playing', 'pause', 'ended', 'seeked', 'loadedmetadata', 'durationchange', 'emptied', 'ratechange'].forEach(function (type) {\n" +
            "    document.addEventListener(type, function (e) { if (e.target && e.target.id === 'audio') report(); }, true);\n" +
            "  });\n" +
            "})();";

    static final String GUARD_JS =
            "(function () {\n" +
            "  if (window.__chirootGuard) return;\n" +
            "  window.__chirootGuard = true;\n" +
            "  var re = /(blok|block)[^.!?]{0,40}autoplay|autoplay[^.!?]{0,40}(blok|block)/i;\n" +
            "  function wrap() {\n" +
            "    try {\n" +
            "      var f = window.showToast;\n" +
            "      if (typeof f !== 'function' || f.__chiroot) return;\n" +
            "      var g = function (msg) {\n" +
            "        if (re.test(String(msg))) return;\n" +
            "        return f.apply(this, arguments);\n" +
            "      };\n" +
            "      g.__chiroot = true;\n" +
            "      window.showToast = g;\n" +
            "    } catch (e) {}\n" +
            "  }\n" +
            "  document.addEventListener('DOMContentLoaded', wrap);\n" +
            "  window.addEventListener('load', wrap);\n" +
            "  try {\n" +
            "    var watch = new MutationObserver(function () {\n" +
            "      var t = document.getElementById('doodle-toast');\n" +
            "      if (!t || t.__chiroot) return;\n" +
            "      t.__chiroot = true;\n" +
            "      var hide = function () { t.style.visibility = re.test(t.textContent || '') ? 'hidden' : ''; };\n" +
            "      new MutationObserver(hide).observe(t, { childList: true, characterData: true, subtree: true });\n" +
            "      hide();\n" +
            "      watch.disconnect();\n" +
            "    });\n" +
            "    watch.observe(document.documentElement, { childList: true, subtree: true });\n" +
            "  } catch (e) {}\n" +
            "})();";

    static final String OFFLINE_HTML =
            "<!doctype html>\n" +
            "<html lang=\"id\">\n" +
            "<head>\n" +
            "<meta charset=\"utf-8\">\n" +
            "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n" +
            "<title>Chiroot</title>\n" +
            "<style>\n" +
            "html,body{margin:0;height:100%;background:#f7f3e9;color:#1a1a1a;font-family:sans-serif}\n" +
            "body{display:flex;align-items:center;justify-content:center;text-align:center;padding:24px;box-sizing:border-box}\n" +
            ".card{max-width:320px}\n" +
            ".vinyl{width:104px;height:104px;margin:0 auto 20px;border-radius:50%;border:4px solid #1a1a1a;background:radial-gradient(circle,#f7f3e9 0 5%,#d84a3a 6% 30%,#1e1e24 31% 100%)}\n" +
            "h1{font-size:22px;margin:0 0 8px}\n" +
            "p{margin:0 0 22px;color:#7b6f5f;line-height:1.5}\n" +
            "button{font-size:16px;padding:11px 24px;border:2.3px solid #1a1a1a;border-radius:16px;background:#fff9e8;color:#1a1a1a;box-shadow:0 6px 14px rgba(40,24,8,.16)}\n" +
            "</style>\n" +
            "</head>\n" +
            "<body>\n" +
            "<div class=\"card\">\n" +
            "<div class=\"vinyl\"></div>\n" +
            "<h1>Tidak ada koneksi</h1>\n" +
            "<p>Chiroot butuh internet untuk membuka pemutar pertama kali. Cek koneksi kamu, lalu coba lagi.</p>\n" +
            "<button type=\"button\" onclick=\"location.reload()\">Coba lagi</button>\n" +
            "</div>\n" +
            "</body>\n" +
            "</html>";
}
