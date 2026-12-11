package com.chiroot.app;

/** Pure policy helpers kept independent of Android APIs for local unit tests. */
final class AuthSessionPolicy {
    static final long SESSION_LIFETIME_MS = 30L * 24L * 60L * 60L * 1000L;
    private static final String PROJECT_REF = "astuagdezahmuuwjoghf";

    private AuthSessionPolicy() { }

    static boolean isAuthKey(String key) {
        return key != null && key.equals("sb-" + PROJECT_REF + "-auth-token");
    }

    static boolean isExpired(long expiresAt, long now) {
        return expiresAt > 0 && now >= expiresAt;
    }
}
