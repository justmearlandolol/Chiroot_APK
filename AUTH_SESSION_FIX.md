# Chiroot APK authentication/session persistence

## Root cause and scope

The APK configures WebView DOM storage and cookies but originally had no native session store or restore step. Google OAuth is sent to Chrome Custom Tabs, which do not share the app WebView's origin storage; after callback, the APK reloads the player/admin page in WebView. QR login remains in WebView and was unaffected. This is a confirmed integration gap in the APK. The website's Supabase client/login code is not present here, so a website-side timing issue or custom Supabase `storageKey` cannot be excluded. The current adapter targets Supabase's default `sb-astuagdezahmuuwjoghf-auth-token` for project `astuagdezahmuuwjoghf`.

## Implementation

- `AuthSessionStore.java`: encrypts the existing Supabase session JSON using AES-GCM with a random IV and an AES key held by Android Keystore. Only the encrypted blob and IV are stored in private preferences. No token or password logging was added. The original login/expiration timestamps survive token refresh; a changed user/session starts a new 30-day window. Corrupt/expired records are discarded.
- `AuthSessionBridge.java`: uses AndroidX WebView's allowed-origin Web Message Listener, restricted to `https://www.chiroot.my.id` and `https://chiroot.my.id`, main frame only. It rejects non-string/oversized messages, checks the request ID and auth key, limits session payload size, and only implements snapshot/put/remove/clear operations. No auth `JavascriptInterface` is exposed to arbitrary frames/pages.
- `MainActivity.java` and `AdminActivity.java`: install the bridge before loading pages. The injected Supabase storage adapter is installed in the document head, routes only the configured Supabase key to encrypted storage, migrates an existing WebView record once, and leaves Supabase responsible for token validation/refresh. Sign-out removes the encrypted record; expiration blocks restoration, clears the record, and reloads to unauthenticated state. QR authentication uses the same Supabase storage adapter.
- `AuthSessionPolicy.java` and `AuthSessionPolicyTest.java`: pure 30-day expiry and key-selection policy with JUnit coverage.
- `.github/workflows/main.yml`: retained the existing workflow and added explicit Android SDK 36 setup, `testDebugUnitTest`, and strict APK signature/package validation.
- `app/build.gradle`: adds AndroidX WebKit and JUnit dependencies.

When the bridge is installed, secure-storage write/migration failures do not fall back to writing the auth record in plaintext WebView storage (the Supabase storage Promise rejects instead). The bridge declines to install if the Android System WebView lacks Web Message Listener support; in that compatibility fallback the page keeps its original WebView storage behavior and native encryption is unavailable. This is a known security/compatibility limitation, not a tested success case. Email/Google callback behavior and any custom storage-key configuration require site/device verification; no website code was changed.

## Security audit status

- AES-GCM with Android Keystore key and authenticated additional data: implemented; runtime/device verification pending.
- Origin allowlist and main-frame restriction: implemented with AndroidX Web Message Listener; runtime/device verification pending.
- Request structure, action, ID, key, and size checks: implemented; not yet fuzz-tested.
- Token refresh, original login-time retention, sign-out cleanup, migration, and 30-day expiry: implemented in storage adapter/policy; device behavior pending.
- Network errors do not clear the saved record by themselves; Supabase still owns refresh/revocation decisions.
- No credentials/tokens in logs, no database/schema/RLS changes.

## GitHub Actions and automated verification

- Existing workflow inspected: `.github/workflows/main.yml` (`Build APK Chiroot`). It uses JDK 21 and ubuntu-24.04; it previously relied on the runner's implicit Android SDK and built release APK without running unit tests.
- Workflow now explicitly installs Android SDK platform 36/build-tools 36.0.0, runs `testDebugUnitTest assembleRelease`, and verifies APK signing and package ID.
- First branch Actions attempt: run `48774619816` failed in `Siapkan Android SDK 36` before SDK provisioning/build. Its check annotation reported `android-actions/setup-android@v3` targeted Node.js 20 while the runner forced Node.js 24; updated the action to `v4.0.4` (Node.js 24) for the retry. No Gradle/JUnit result is available from that attempt.
- Retry run ID and results: pending dispatch after the runtime update is pushed; no Gradle/JUnit success is claimed yet.
- `git diff --check`: passed.
- Auth adapter extraction + `node --check`: passed.
- Node mock-bridge smoke checks for native restore, legacy migration, expired-session rejection, and fail-closed storage writes: passed (these do not replace Android tests).
- Android Gradle build/JUnit: not run locally; this environment has no Java/JDK. JUnit tests are present but unexecuted.
- APK artifact: not generated/available.

## Physical-device test matrix

All are **not run**; do not treat the implementation as device-verified:

1. Login and restart application — not run.
2. Force-stop and relaunch — not run.
3. Google OAuth callback — not run.
4. Email authentication — not run.
5. QR authentication — not run.
6. Token refresh — not run.
7. Network interruption and recovery — not run.
8. Logout and account switching — not run.
9. Expiration at 30 days — not run.

## Remaining limitations / readiness

The website source is unavailable, so its configured storage key and email/provider redirect behavior are unconfirmed. AndroidX Web Message Listener support is required for encrypted native storage. CI, JUnit, signed APK artifact, and device tests remain outstanding. Do not merge; the branch is not merge-ready. Changes have not been committed or pushed, in accordance with the instruction not to do so before the build/tests pass.
