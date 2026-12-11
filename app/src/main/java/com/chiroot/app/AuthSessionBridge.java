package com.chiroot.app;

import android.net.Uri;
import android.webkit.WebView;

import androidx.webkit.JavaScriptReplyProxy;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Origin-checked async bridge; unlike JavascriptInterface it is not exposed to foreign frames. */
final class AuthSessionBridge {
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private static final Set<String> ALLOWED_ORIGINS = new HashSet<>(Arrays.asList(
            "https://www.chiroot.my.id", "https://chiroot.my.id"));

    private AuthSessionBridge() { }

    static void install(WebView webView, android.content.Context context) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) return;
        AuthSessionStore store = new AuthSessionStore(context);
        try {
            WebViewCompat.addWebMessageListener(webView, "ChirootAuth", ALLOWED_ORIGINS,
                    (view, message, sourceOrigin, isMainFrame, replyProxy) -> {
                        if (!isMainFrame || !isTrustedOrigin(sourceOrigin)) return;
                        String data;
                        try {
                            data = message.getData();
                        } catch (RuntimeException e) {
                            return;
                        }
                        if (data == null || data.length() > 300 * 1024) return;
                        IO.execute(() -> handle(store, data, replyProxy));
                    });
        } catch (RuntimeException ignored) {
            // Keep normal WebView storage behavior if the installed WebView lacks the feature.
        }
    }

    private static boolean isTrustedOrigin(Uri origin) {
        if (origin == null || origin.getScheme() == null || origin.getHost() == null
                || !"https".equalsIgnoreCase(origin.getScheme())
                || (origin.getPort() != -1 && origin.getPort() != 443)) return false;
        String normalized = "https://" + origin.getHost().toLowerCase(Locale.ROOT);
        return ALLOWED_ORIGINS.contains(normalized);
    }

    private static void handle(AuthSessionStore store, String data, JavaScriptReplyProxy reply) {
        JSONObject result = new JSONObject();
        String id = "";
        try {
            JSONObject request = new JSONObject(data == null ? "{}" : data);
            id = request.optString("id", "");
            if (!id.matches("[0-9]{1,20}")) return;
            String action = request.optString("action", "");
            String key = request.optString("key", "");
            result.put("id", id);
            switch (action) {
                case "snapshot":
                    result.put("snapshot", new JSONObject(store.snapshotJson()));
                    result.put("ok", true);
                    break;
                case "put":
                    result.put("ok", store.save(key, request.optString("value", "")));
                    break;
                case "remove":
                    if (AuthSessionStore.isAuthKey(key)) store.clear();
                    result.put("ok", true);
                    break;
                case "clear":
                    store.clear();
                    result.put("ok", true);
                    break;
                default:
                    result.put("ok", false);
            }
        } catch (JSONException | RuntimeException e) {
            try {
                result.put("id", id);
                result.put("ok", false);
            } catch (JSONException ignored) { }
        }
        try {
            reply.postMessage(result.toString());
        } catch (RuntimeException ignored) {
            // A page may have navigated before the asynchronous storage operation completed.
        }
    }
}
