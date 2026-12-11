package com.chiroot.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.JsPromptResult;
import android.webkit.JsResult;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebResourceError;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.util.Log;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ProgressBar;
import android.widget.Toast;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;

import java.util.Locale;

public class AdminActivity extends Activity {

    static final int PAPER = 0xFFF7F3E9;
    static final int INK = 0xFF1A1A1A;
    static final int DIALOG_THEME = android.R.style.Theme_Material_Light_Dialog_Alert;

    final Handler ui = new Handler(Looper.getMainLooper());
    FrameLayout root;
    WebView web;
    ProgressBar loading;
    WebMedia media;
    Object backCallback;
    boolean authPending;
    volatile String userAgent;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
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
        if (web != null) web.onResume();
        if (authPending) {
            authPending = false;
            if (web != null) web.loadUrl(pageUrl());
        }
    }

    @Override
    protected void onPause() {
        if (web != null) web.onPause();
        CookieManager.getInstance().flush();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (Build.VERSION.SDK_INT >= 33 && backCallback != null) {
            getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback((OnBackInvokedCallback) backCallback);
            backCallback = null;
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
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);
        TvSupport.tuneWebView(web);
        web.requestFocus();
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
            goToPlayer();
            return;
        }
        web.evaluateJavascript(BACK_JS, value -> {
            if (value == null || !value.contains("closed")) goToPlayer();
        });
    }

    void goToPlayer() {
        if (isTaskRoot()) {
            try {
                startActivity(new Intent().setClassName(this, packagePrefix() + "MainActivity"));
            } catch (Exception ignored) {
            }
        }
        finish();
    }

    static String pageUrl() {
        return MainActivity.adminUrl();
    }

    static String packagePrefix() {
        String name = AdminActivity.class.getName();
        return name.substring(0, name.lastIndexOf('.') + 1);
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

    boolean route(Uri u, boolean mainFrame) {
        String url = u.toString();
        if (url.startsWith(MainActivity.supabaseBase() + "/auth/v1/authorize")) {
            startOAuth(u);
            return true;
        }
        if (MainActivity.isAdminPage(u)) return false;
        if (MainActivity.isPlayerAlias(u)) {
            if (mainFrame) goToPlayer();
            return mainFrame;
        }
        if (MainActivity.isSite(u) || MainActivity.sameOrigin(u, pageUrl())) return false;
        if (!mainFrame) return false;
        String scheme = u.getScheme() == null ? "" : u.getScheme().toLowerCase(Locale.ROOT);
        if (scheme.equals("about") || scheme.equals("javascript") || scheme.equals("data") || scheme.equals("blob")) return false;
        openExternal(u);
        return true;
    }

    void startOAuth(Uri u) {
        String redirect = getPackageName() + "://auth/admin";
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

    final class PageClient extends WebViewClient {
        @Override
        public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
            Uri u = request.getUrl();
            if (!"GET".equalsIgnoreCase(request.getMethod())) return null;
            if (MainActivity.isConfigScript(u)) return MainActivity.jsResponse(MainActivity.configJs());
            if (request.isForMainFrame() && MainActivity.isAdminPage(u)) {
                return MainActivity.livePage(getApplicationContext(), u, pageUrl(), "admin", userAgent, false);
            }
            return null;
        }

        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            return route(request.getUrl(), request.isForMainFrame());
        }

        @Override
        public void onPageStarted(WebView view, String url, Bitmap favicon) {
            if (view == web) {
                Log.i("ChirootAuth", "admin_webview_page:load_started");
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
                Log.i("ChirootAuth", "admin_webview_page:load_finished");
                hideLoading();
            }
            super.onPageFinished(view, url);
        }

        @Override
        public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
            if (view == web && request.isForMainFrame()) {
                Log.w("ChirootAuth", "admin_webview_page:main_frame_load_error:" + error.getErrorCode());
                hideLoading();
            }
            super.onReceivedError(view, request, error);
        }

        @Override
        public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
            if (view == web) {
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
            new AlertDialog.Builder(AdminActivity.this, DIALOG_THEME)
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
            new AlertDialog.Builder(AdminActivity.this, DIALOG_THEME)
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
            final EditText input = new EditText(AdminActivity.this);
            input.setSingleLine(true);
            if (defaultValue != null) input.setText(defaultValue);
            new AlertDialog.Builder(AdminActivity.this, DIALOG_THEME)
                    .setMessage(message)
                    .setView(input)
                    .setPositiveButton(android.R.string.ok, (d, w) -> result.confirm(input.getText().toString()))
                    .setNegativeButton(android.R.string.cancel, (d, w) -> result.cancel())
                    .setOnCancelListener(d -> result.cancel())
                    .show();
            return true;
        }
    }

    static final String BACK_JS =
            "(function () {\n" +
            "  try {\n" +
            "    if (!document.querySelector('.modal-overlay.open')) return 'none';\n" +
            "    document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', code: 'Escape', keyCode: 27, which: 27, bubbles: true, cancelable: true }));\n" +
            "    return 'closed';\n" +
            "  } catch (e) { return 'none'; }\n" +
            "})()";
}
