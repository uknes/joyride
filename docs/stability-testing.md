# Joyride 0.1.26-rc.1 — connection stability candidate

This is a side-by-side, debug-signed test version, not a production release.
The APK has application ID `inc.fun.joyride.debug`. It does not replace the
upstream `inc.fun.joyride` app, and has separate account storage and permissions.
Only one Joyride accessibility service and login flow should be active during
the test. The Android test APK is optional; it is used for offline instrumented
tests, not ordinary usage.

## Install

1. Open the successful **Joyride stability candidate** run in the fork's Actions
   tab. Download and extract the artifact named `joyride-stability-<commit>`.
2. Check `commit.txt` and `SHA256SUMS` (for example, `sha256sum -c SHA256SUMS`).
3. Open `joyride-stability.apk` on an ARM64 Android 13+ phone. Allow installation
   from the file manager if Android asks. On a computer, use
   `adb install -r joyride-stability.apk`.
4. Open **Joyride Stability**, sign in to an eligible account, and follow the
   in-app instructions to enable **Joyride Controls (Stability)**.
5. If a previous debug install has a different signing certificate, Android
   will reject an update. Uninstall only `inc.fun.joyride.debug` if you accept
   losing its local data, then install again. Do not uninstall the production app.
   GitHub-hosted runners can generate a new debug key on each build.

## Stress test matrix (device: Xiaomi 13T Pro / HyperOS)

Use a blank or non-sensitive screen, and a harmless read-only request during
each active session. Record the build commit, device/OS version, network,
scenario, observed behavior, time to recover, and the displayed error if any.
Do not include screen contents, voice recordings, access tokens or raw server
responses in a report.

| Scenario | Repetitions | Pass criteria |
|---|---:|---|
| Start and stop normally | 10 | Each new session connects and stops cleanly; no stuck notification or capture |
| Stop while connecting | 5 | Capture never begins after stop; the next start works |
| Brief Wi-Fi interruption (2–5 s) | 5 | Same session recovers within the recovery window or ends cleanly; no stale actions |
| Switch Wi-Fi to mobile data and back | 5 | Recovery or explicit clean termination; fresh start remains possible |
| Network offline for 20 s | 3 | Bounded teardown; no indefinite connecting state; fresh start after restoration |
| Background app and return | 5 | Session or clear termination; no stuck UI |
| Lock and unlock | 5 | No unauthorized screen capture or actions; restart works if Android ended projection |
| Rotate during a session | 5 | Screen frames stay valid; no mispositioned stale input |
| Session automatic time limit | 2 | Capture/microphone stop at expiry; fresh start works |
| Sign out and sign in again | 3 | No stale or cross-account credentials; fresh start works |

Record how HyperOS handles the default battery settings first. If it suspends
the test app, repeat background cases with that app's battery restriction set
to No restrictions. Do not disable OS-wide security controls. A clean
termination is safe but counts separately from a successful reconnection.
Any crash, unbounded connecting state, stale action after stop, or unintended
capture is a release blocker. Server usage limits and account eligibility
are separate from network reliability; do not attempt to bypass them.

## Offline instrumented regression (optional, no service account required)

Use a dedicated test device with debugging enabled:

```sh
adb install -r joyride-stability.apk
adb install -r joyride-stability-androidTest.apk
adb shell am instrument -w -e class inc.fun.joyride.skydive.LoopbackTest inc.fun.joyride.debug.test/androidx.test.runner.AndroidJUnitRunner
```

See [benchmark.md](benchmark.md) for motion measurements; the loopback exercises
local WebRTC, the encoded frame path and the embedded protocol bridge. It does
not prove the remote service is available or simulate an authenticated session.
