package com.chiroot.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Encrypted mirror for the existing Supabase JS auth-storage record. It is not
 * an independent auth system: Supabase remains responsible for validation and
 * token refresh; this class only supplies the storage adapter.
 */
final class AuthSessionStore {
    private static final String TAG = "ChirootAuth";
    static final long SESSION_LIFETIME_MS = AuthSessionPolicy.SESSION_LIFETIME_MS;
    private static final String PREFS = "chiroot_encrypted_auth";
    private static final String ALIAS = "chiroot_supabase_auth_aes_gcm_v1";
    private static final String VALUE = "encrypted_record";
    private static final String AAD = "com.chiroot.app:SupabaseSession:v1";
    private static final int MAX_SESSION_CHARS = 256 * 1024;

    private final SharedPreferences preferences;

    AuthSessionStore(Context context) {
        preferences = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static boolean isAuthKey(String key) {
        return AuthSessionPolicy.isAuthKey(key);
    }

    synchronized String readSession(String key) {
        if (!isAuthKey(key)) return null;
        Record record = readRecord();
        if (record == null) return null;
        if (isExpired(record.expiresAt, System.currentTimeMillis())) {
            clear();
            return null;
        }
        return record.key.equals(key) ? record.session : null;
    }

    synchronized String snapshotJson() {
        boolean hadEncryptedRecord = preferences.contains(VALUE);
        Record record = readRecord();
        if (record == null) {
            return hadEncryptedRecord ? "{\"status\":\"error\"}" : "{\"status\":\"none\"}";
        }
        if (isExpired(record.expiresAt, System.currentTimeMillis())) {
            Log.i(TAG, "session_restore:expired");
            clear();
            return "{\"status\":\"expired\",\"key\":" + JSONObject.quote(record.key) + "}";
        }
        try {
            JSONObject result = new JSONObject();
            result.put("status", "active");
            result.put("key", record.key);
            result.put("session", record.session);
            result.put("loginAt", record.loginAt);
            result.put("expiresAt", record.expiresAt);
            return result.toString();
        } catch (JSONException e) {
            return "{\"status\":\"none\"}";
        }
    }

    synchronized boolean save(String key, String sessionJson) {
        if (!isAuthKey(key) || sessionJson == null || sessionJson.length() > MAX_SESSION_CHARS) return false;
        try {
            JSONObject session = new JSONObject(sessionJson);
            String accessToken = session.optString("access_token", "");
            String refreshToken = session.optString("refresh_token", "");
            if (accessToken.isEmpty() || refreshToken.isEmpty()) {
                clear();
                return true;
            }

            JSONObject user = session.optJSONObject("user");
            String userId = user == null ? "" : user.optString("id", "");
            String sessionId = sessionIdFromJwt(accessToken);
            long now = System.currentTimeMillis();
            Record previous = readRecord();
            long loginAt = now;
            long expiresAt = now + SESSION_LIFETIME_MS;
            if (previous != null && !isExpired(previous.expiresAt, now)
                    && previous.key.equals(key)
                    && sameIdentity(previous.session, userId, sessionId)) {
                loginAt = previous.loginAt;
                expiresAt = previous.expiresAt;
            }
            Record next = new Record(key, sessionJson, loginAt, expiresAt);
            return writeRecord(next);
        } catch (JSONException | RuntimeException e) {
            return false;
        }
    }

    synchronized void clear() {
        preferences.edit().remove(VALUE).commit();
    }

    private static boolean sameIdentity(String previousJson, String userId, String sessionId) {
        try {
            JSONObject previous = new JSONObject(previousJson);
            JSONObject oldUser = previous.optJSONObject("user");
            String oldUserId = oldUser == null ? "" : oldUser.optString("id", "");
            String oldSessionId = sessionIdFromJwt(previous.optString("access_token", ""));
            if (!userId.isEmpty() && !oldUserId.isEmpty() && !userId.equals(oldUserId)) return false;
            return sessionId.isEmpty() || oldSessionId.isEmpty() || sessionId.equals(oldSessionId);
        } catch (JSONException e) {
            return false;
        }
    }

    private static String sessionIdFromJwt(String jwt) {
        try {
            String[] parts = jwt.split("\\.");
            if (parts.length < 2) return "";
            byte[] decoded = Base64.decode(parts[1], Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
            return new JSONObject(new String(decoded, StandardCharsets.UTF_8)).optString("session_id", "");
        } catch (Exception e) {
            return "";
        }
    }

    static boolean isExpired(long expiresAt, long now) {
        return AuthSessionPolicy.isExpired(expiresAt, now);
    }

    private Record readRecord() {
        String encoded = preferences.getString(VALUE, null);
        if (encoded == null) return null;
        try {
            byte[] payload = Base64.decode(encoded, Base64.NO_WRAP);
            if (payload.length < 13) throw new IllegalStateException("Invalid encrypted session");
            byte[] iv = new byte[12];
            System.arraycopy(payload, 0, iv, 0, iv.length);
            byte[] ciphertext = new byte[payload.length - iv.length];
            System.arraycopy(payload, iv.length, ciphertext, 0, ciphertext.length);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, getKey(), new GCMParameterSpec(128, iv));
            cipher.updateAAD(AAD.getBytes(StandardCharsets.UTF_8));
            JSONObject json = new JSONObject(new String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8));
            String key = json.optString("key", "");
            String session = json.optString("session", "");
            long loginAt = json.optLong("loginAt", 0L);
            long expiresAt = json.optLong("expiresAt", 0L);
            if (!isAuthKey(key) || session.isEmpty() || loginAt <= 0 || expiresAt <= loginAt) {
                throw new IllegalStateException("Invalid encrypted session record");
            }
            return new Record(key, session, loginAt, expiresAt);
        } catch (Exception e) {
            Log.e(TAG, "session_restore:decrypt_failed:" + e.getClass().getSimpleName());
            clear();
            return null;
        }
    }

    private boolean writeRecord(Record record) {
        try {
            JSONObject json = new JSONObject();
            json.put("key", record.key);
            json.put("session", record.session);
            json.put("loginAt", record.loginAt);
            json.put("expiresAt", record.expiresAt);
            byte[] plain = json.toString().getBytes(StandardCharsets.UTF_8);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, getKey());
            cipher.updateAAD(AAD.getBytes(StandardCharsets.UTF_8));
            byte[] iv = cipher.getIV();
            byte[] encrypted = cipher.doFinal(plain);
            byte[] packed = new byte[iv.length + encrypted.length];
            System.arraycopy(iv, 0, packed, 0, iv.length);
            System.arraycopy(encrypted, 0, packed, iv.length, encrypted.length);
            return preferences.edit().putString(VALUE, Base64.encodeToString(packed, Base64.NO_WRAP)).commit();
        } catch (Exception e) {
            Log.e(TAG, "session_store:encrypt_failed:" + e.getClass().getSimpleName());
            return false;
        }
    }

    private static SecretKey getKey() throws Exception {
        KeyStore keyStore = KeyStore.getInstance("AndroidKeyStore");
        keyStore.load(null);
        java.security.Key existing = keyStore.getKey(ALIAS, null);
        if (existing instanceof SecretKey) return (SecretKey) existing;
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build());
        return generator.generateKey();
    }

    private static final class Record {
        final String key;
        final String session;
        final long loginAt;
        final long expiresAt;

        Record(String key, String session, long loginAt, long expiresAt) {
            this.key = key;
            this.session = session;
            this.loginAt = loginAt;
            this.expiresAt = expiresAt;
        }
    }
}
