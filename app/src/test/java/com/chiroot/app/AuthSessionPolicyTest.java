package com.chiroot.app;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class AuthSessionPolicyTest {
    @Test
    public void expirationBeginsAtThirtyDaysAndUsesInclusiveBoundary() {
        long loginAt = 1_700_000_000_000L;
        long expiresAt = loginAt + AuthSessionPolicy.SESSION_LIFETIME_MS;

        assertFalse(AuthSessionPolicy.isExpired(expiresAt, expiresAt - 1));
        assertTrue(AuthSessionPolicy.isExpired(expiresAt, expiresAt));
        assertTrue(AuthSessionPolicy.isExpired(expiresAt, expiresAt + 1));
    }

    @Test
    public void missingExpirationDoesNotExpireAnUnknownSession() {
        assertFalse(AuthSessionPolicy.isExpired(0, Long.MAX_VALUE));
        assertFalse(AuthSessionPolicy.isExpired(-1, Long.MAX_VALUE));
    }

    @Test
    public void onlyTheConfiguredSupabaseAuthStorageKeyIsHandled() {
        assertTrue(AuthSessionPolicy.isAuthKey("sb-astuagdezahmuuwjoghf-auth-token"));
        assertFalse(AuthSessionPolicy.isAuthKey("sb-anotherproject-auth-token"));
        assertFalse(AuthSessionPolicy.isAuthKey(null));
    }
}
