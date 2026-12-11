# Chiroot APK authentication/session persistence

## Root cause and scope

The APK configured WebView DOM storage and cookies but originally had no native session store or restore step. Google OAuth is sent to Chrome Custom Tabs, which do not share the app WebView's origin storage; after callback, the APK reloads the player/admin page in WebView. QR login remains in WebView and was unaffected. This is a confirmed integration gap in the APK. The website's Supabase client/login code is not present here, so a website-side timing issue or custom Supabase `storageKey` cannot be excluded. The adapter targets Supabase's default `sb-astuagdezahmuuwjoghf-auth-token` for project `astuagdezahmuuwjoghf`.

## Implementation

- `AuthSessionStore.java`: encrypts the existing Supabase session JSON with AES-GCM, a random IV, and an AES key held by Android Keystore. Only the encrypted blob and IV are stored in private preferences. No token/password logging was added. Original login/expiration timestamps survive token refresh; a changed user/session begins a new 30-day window. Corrupt/expired records are discarded.
- `AuthSessionBridge.java`: AndroidX WebView's allowed-origin Web Message Listener is limited to `https://www.chiroot.my.id` and `https://chiroot.my.id`, main frame only. It rejects oversized messages and invalid IDs/actions/keys, limits session payloads, and only implements snapshot/put/remove/clear. No auth `JavascriptInterface` is exposed to arbitrary frames/pages.
- `MainActivity.java` and `AdminActivity.java`: install the bridge before loading pages. The injected asynchronous Supabase storage adapter runs in the document head, routes only the configured Supabase key to encrypted storage, and migrates an existing WebView record once. Supabase remains responsible for token validation/refresh. Sign-out/removal clears the encrypted record; 30-day expiry blocks restoration, clears state, and reloads to unauthenticated content. QR auth uses the same flow.
- `AuthSessionPolicy.java` and `AuthSessionPolicyTest.java`: expiry/key policy and JUnit coverage.
- `.github/workflows/main.yml`: existing workflow retained; explicitly sets up Android SDK 36/build-tools 36.0.0, runs `testDebugUnitTest` plus release assembly, validates APK signature/package, and does not publish a release for feature-branch runs.
- `app/build.gradle`: AndroidX WebKit and JUnit dependencies.

When the bridge is installed, secure-storage write/migration failures do not fall back to saving auth data in plaintext WebView storage; the Supabase storage Promise rejects instead. The bridge declines to install if the Android System WebView lacks Web Message Listener support. In that compatibility fallback the page retains its original WebView storage, so native encrypted persistence is unavailable. This limitation and site-config assumptions still require device validation; no website code was changed.

## Security and verification

- AES-GCM/Android Keystore, private preferences, and authenticated additional data are implemented. Runtime/device verification remains pending.
- Bridge is origin allowlisted and main-frame-only, validates messages, and exposes no `JavascriptInterface` for auth state.
- Session refresh timestamp preservation, sign-out cleanup, legacy migration, and 30-day expiry are implemented; device behavior remains unverified.
- Network failure by itself does not clear the encrypted record; Supabase owns refresh and revocation decisions.
- No secrets, credentials, database/schema/RLS changes, or unrelated feature changes were introduced.
- `git diff --check`: passed.
- Auth adapter JavaScript extraction and `node --check`: passed.
- Node mock-bridge smoke checks for restore, one-time legacy migration, expired-session rejection, and fail-closed secure writes: passed. These are not Android tests.

## GitHub Actions results

Workflow: `Build APK Chiroot` (`.github/workflows/main.yml`).

- First attempt, run **48774619816**, failed before build in Android SDK setup. The runner annotation reported the v3 setup action targeted Node.js 20 while the runner forced Node.js 24. Updated to `android-actions/setup-android@v4.0.4` and reran.
- Successful run: **48774777428**, commit `3bd68d244951938458c802e3775607734e1385ae` (precedes the documentation-only update). [Open the run](https://github.com/justmearlandolol/Chiroot_APK/actions/runs/48774777428).
- JDK 21 setup, Android SDK 36 setup, and explicit platform/build-tools installation all succeeded.
- `testDebugUnitTest assembleRelease`: passed. The suite contains 3 JUnit test methods; the task/build step completed successfully, with no failing tests.
- APK validation step passed: `apksigner verify` succeeded and `aapt dump badging` matched package `com.chiroot.app`.
- Artifact `Chiroot.apk` exists, **977,057 bytes**, artifact ID **16518465684**, retained for 30 days in the run's Artifacts section. Direct download from this sandbox was blocked by the artifact storage host, but the GitHub Actions artifact is available from the run page.
- Feature-branch release publication was skipped; no GitHub Release was created.

## Physical-device test matrix

All scenarios remain **not run**; passing CI does not constitute device verification:

1. Login and restart application — not run.
2. Force-stop and relaunch — not run.
3. Google OAuth callback — not run.
4. Email authentication — not run.
5. QR authentication — not run.
6. Token refresh — not run.
7. Network interruption and recovery — not run.
8. Logout and account switching — not run.
9. Expiration after 30 days — not run.

## Remaining limitations / readiness

The website source is unavailable, so its storage key and email/provider callback configuration are unconfirmed. Native encrypted persistence requires a WebView provider that supports Web Message Listener. No physical-device tests have been completed; therefore the branch is CI-verified but **not merge-ready** until device scenarios are checked. No merge was performed.
