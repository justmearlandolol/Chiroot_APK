# Chiroot APK authentication/session persistence

## Root cause and current status

The APK's Java source contains no `Login gagal: Sesi login tidak ditemukan` string and stores no prior UI error text. The message is produced by the remotely loaded website, whose Supabase client and login/error-rendering code are not in this repository. The APK's intended startup behavior is to restore an encrypted record or return a normal empty session. Therefore the exact device trigger is **not yet established**: the website may be treating a normal `null` session as an error, retaining an old web error, or receiving a real bridge/decryption/key mismatch. Do not consider the issue fixed based on CI.

An earlier APK adapter also conflated a failed native snapshot/decrypt with `status:none`. The current diagnostic build distinguishes those cases (`status:error` versus `status:none`) and fails the Supabase storage read on a restoration error. The adapter targets the default key `sb-astuagdezahmuuwjoghf-auth-token` for project `astuagdezahmuuwjoghf`; the website's actual configured key remains unverified.

## Implementation

- `AuthSessionStore.java`: encrypts the existing Supabase session JSON with AES-GCM, a random IV, and an AES key held by Android Keystore. Only the encrypted blob and IV are stored in private preferences. Original login/expiration timestamps survive token refresh; a changed user/session begins a new 30-day window. Expired records are cleared; corrupt/unreadable records are logged as restore errors, cleared, and reported distinctly from a genuinely absent record.
- `AuthSessionBridge.java`: AndroidX WebView's allowed-origin Web Message Listener is limited to `https://www.chiroot.my.id` and `https://chiroot.my.id`, main frame only. It validates request IDs/actions/keys and payload size. Auth tokens are never written to Logcat; diagnostic codes are a fixed allowlist.
- `MainActivity.java` and `AdminActivity.java`: install the bridge before loading pages and inject the asynchronous storage adapter in the document head. It reads the configured session through the encrypted store, migrates an old WebView session once, preserves Supabase refresh/sign-out behavior, and reports whether the initial record was present/empty/expired/failed. It logs generic page errors without URLs or error text.
- `AuthSessionPolicy.java` and `AuthSessionPolicyTest.java`: expiry/key policy and JUnit coverage.
- `.github/workflows/main.yml`: explicitly sets up Android SDK 36/build-tools 36.0.0, runs `testDebugUnitTest` and release assembly, validates APK signature/package, and skips release publication for feature branches.
- `app/build.gradle`: AndroidX WebKit and JUnit dependencies.

When the bridge is installed, secure-storage write/migration failures do not fall back to plaintext WebView storage. If the Android System WebView lacks Web Message Listener support, the bridge does not install and the original WebView storage remains as a compatibility fallback; encrypted native persistence is unavailable in that case. The website source/config is unavailable and was not changed.

## Safe startup logging and device instructions

The diagnostic log tag is `ChirootAuth`. It records bridge initialization, retrieval start/status, restore/write/decrypt categories, page load errors by numeric code, and fixed web adapter event codes. It does not log token/password values, URLs, arbitrary JS error text, user IDs, or raw storage keys.

On an attached Android device, clear prior logs, start filtered capture, then launch the APK and reproduce the startup error:

```sh
adb logcat -c
adb logcat -v time -s ChirootAuth:I '*:S'
```

To save a capture instead:

```sh
adb logcat -c
adb logcat -v time -s ChirootAuth:I '*:S' > chiroot-auth-startup.log
```

Stop capture after reproducing. Review these outcomes:

- `initial_no_session` — native store correctly reports no record; normal on a clean install.
- `supabase_storage_read_empty` — auth storage read returned `null`; if the site displays the error now, its startup handling of an unauthenticated state is implicated.
- `initial_restore_error` — snapshot/bridge restoration failed rather than returning a normal empty state.
- `session_restore:decrypt_failed:<class>` — encrypted record could not be read; the record is cleared and the failure is surfaced distinctly.
- `supabase_storage_key_mismatch` — the page accessed a standard `sb-…-auth-token` key different from the APK's configured key. Arbitrary nonstandard keys cannot be detected by this heuristic.
- `supabase_storage_read_restored` — a session record was returned to Supabase storage; this alone does not establish that the remote auth client accepted it.

No device log has been collected yet, so none of those events is currently known to occur on the affected device. The website's actual `getSession()` result/error and stale in-page error state are not directly observable from this APK without website instrumentation/source.

## Verification

- `git diff --check`: passed before diagnostic commit.
- Injected auth adapter syntax validation and Node mock checks for empty/restored/error startup states: passed. These are not Android tests.
- Physical authentication/session scenarios have not been run.

## GitHub Actions

Workflow: `Build APK Chiroot` (`.github/workflows/main.yml`).

- Diagnostic build run **48778603016**, commit `446f1857b95e270fb330848270443aa54d36f6f5`: [open run](https://github.com/justmearlandolol/Chiroot_APK/actions/runs/48778603016). Job conclusion: success.
- JDK 21 and Android SDK 36 provisioning/platform/build-tools installation: passed.
- `testDebugUnitTest assembleRelease`: passed. The suite contains 3 JUnit test methods; no test failure.
- APK validation passed: `apksigner verify` and package `com.chiroot.app` validation.
- Diagnostic artifact `Chiroot.apk`: exists, **979,149 bytes**, artifact ID **16518249508**, retained for 30 days in the run's Artifacts section. The feature-branch release step was skipped; no release was published.

## Remaining investigation / readiness

The exact startup cause remains unknown until a filtered `ChirootAuth` log is collected from the affected device and the website handles `null` versus auth errors is inspected or made observable. Verify email, Google, and QR paths after collecting the baseline startup log. No merge was performed; do not merge until the device evidence and required authentication scenarios are reviewed.
