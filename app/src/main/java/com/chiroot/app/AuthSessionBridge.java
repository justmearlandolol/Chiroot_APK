package com.chiroot.app;

import android.net.Uri;
import android.util.Log;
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
    private static final String TAG = "ChirootAuth";
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private static final Set<String> ALLOWED_ORIGINS = new HashSet<>(Arrays.asList(
            "https://www.chiroot.my.id", "https://chiroot.my.id"));

    private AuthSessionBridge() { }

    static void install(WebView webView, android.content.Context context) {
        Log.i(TAG, "bridge_init:start");
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            Log.w(TAG, "bridge_init:unsupported_web_message_listener");
            return;
        }
        AuthSessionStore store = new AuthSessionStore(context);
        try {
            WebViewCompat.addWebMessageListener(webView, "ChirootAuth", ALLOWED_ORIGINS,
                    (view, message, sourceOrigin, isMainFrame, replyProxy) -> {
                        if (!isMainFrame || !isTrustedOrigin(sourceOrigin)) {
                            Log.w(TAG, "bridge_request:rejected_frame_or_origin");
                            return;
                        }
                        String data;
                        try {
                            data = message.getData();
                        } catch (RuntimeException e) {
                            Log.w(TAG, "bridge_request:rejected_non_string_message");
                            return;
                        }
                        if (data == null || data.length() > 300 * 1024) {
                            Log.w(TAG, "bridge_request:rejected_invalid_size");
                            return;
                        }
                        IO.execute(() -> handle(store, data, replyProxy));
                    });
            Log.i(TAG, "bridge_init:installed");
        } catch (RuntimeException e) {
            Log.e(TAG, "bridge_init:failed:" + e.getClass().getSimpleName());
        }
    }

    private static boolean isTrustedOrigin(Uri origin) {
        if (origin == null || origin.getScheme() == null || origin.getHost() == null
                || !"https".equalsIgnoreCase(origin.getScheme())
                || (origin.getPort() != -1 && origin.getPort() != 443)) return false;
        String normalized = "https://" + origin.getHost().toLowerCase(Locale.ROOT);
        return ALLOWED_ORIGINS.contains(normalized);
    }

    private static boolean isAllowedDiagnostic(String code) {
        switch (code) {
            case "adapter_initialized":
            case "supabase_storage_adapter_installed":
            case "supabase_storage_key_mismatch":
            case "supabase_storage_read_started":
            case "supabase_storage_read_restored":
            case "supabase_storage_read_empty":
            case "initial_session_record_present":
            case "initial_no_session":
            case "initial_session_expired":
            case "initial_restore_error":
            case "page_javascript_error":
            case "page_unhandled_rejection":
                return true;
            default:
                return false;
        }
    }

    private static void handle(AuthSessionStore store, String data, JavaScriptReplyProxy reply) {
        JSONObject result = new JSONObject();
        String id = "";
        try {
            JSONObject request = new JSONObject(data == null ? "{}" : data);
            id = request.optString("id", "");
            if (!id.matches("[0-9]{1,20}")) {
                Log.w(TAG, "bridge_request:rejected_invalid_id");
                return;
            }
            String action = request.optString("action", "");
            String key = request.optString("key", "");
            result.put("id", id);
            switch (action) {
                case "snapshot": {
                    Log.i(TAG, "native_session_retrieval:start");
                    JSONObject snapshot = new JSONObject(store.snapshotJson());
                    String status = snapshot.optString("status", "error");
                    Log.i(TAG, "native_session_retrieval:complete:" + status);
                    if ("active".equals(status)) Log.i(TAG, "session_restore:record_available");
                    else if ("none".equals(status)) Log.i(TAG, "session_restore:no_saved_session");
                    else if ("expired".equals(status)) Log.i(TAG, "session_restore:expired");
                    else Log.e(TAG, "session_restore:failed:invalid_snapshot_status");
                    result.put("snapshot", snapshot);
                    result.put("ok", true);
                    break;
                }
                case "put": {
                    boolean saved = store.save(key, request.optString("value", ""));
                    Log.i(TAG, "session_restore:write_" + (saved ? "success" : "failure"));
                    result.put("ok", saved);
                    break;
                }
                case "remove":
                    if (AuthSessionStore.isAuthKey(key)) store.clear();
                    Log.i(TAG, "session_cleanup:remove");
                    result.put("ok", true);
                    break;
                case "clear":
                    store.clear();
                    Log.i(TAG, "session_cleanup:clear");
                    result.put("ok", true);
                    break;
                case "diagnostic": {
                    String code = request.optString("code", "");
                    if (isAllowedDiagnostic(code)) {
                        Log.i(TAG, "web_auth:" + code);
                        result.put("ok", true);
                    } else {
                        Log.w(TAG, "bridge_request:rejected_diagnostic_code");
                        result.put("ok", false);
                    }
                    break;
                }
                default:
                    Log.w(TAG, "bridge_request:rejected_action");
                    result.put("ok", false);
            }
        } catch (JSONException | RuntimeException e) {
            Log.e(TAG, "bridge_request:failed:" + e.getClass().getSimpleName());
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
