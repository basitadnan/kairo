# Portal monitor — merge notes

Branch: `feature/portal-monitor` (branched from `main`; not pushed, not merged).

Read-only CUOnline monitor for Android: in-app WebView login, encrypted on-device
cookies/snapshots, foreground service polling, local notifications, and Portal UI.
No Convex files or schemas were changed. All portal data stays on the device.

## Commits

- `7a17cd0` portal: add engineering notes and ignore local portal captures
- `653b2ed` portal: add pure Kotlin portal core (parsers, classifier, diff, state machine)
- `757d4bc` portal: add synthetic HTML fixtures and JVM unit tests
- `42332f8` portal: add Android glue (FGS, cookie vault, store, HTTP allowlist, login WebView, plugin)
- `e2c78c9` portal: add Portal and settings screens, plugin bridge, Tasks auto-import
- final commit adds this file.

## Existing files modified

| File | Change |
| --- | --- |
| `.gitignore` | Ignore local portal sample captures / root `marks.html` |
| `android/build.gradle` | Kotlin Gradle plugin `1.9.24` classpath |
| `android/app/build.gradle` | Apply `kotlin-android`; add OkHttp `4.12.0`, Jsoup `1.17.2`; debug-only `applicationIdSuffix ".portaldev"` so the debug build coexists with release Kairo (`com.megaschedule.app.portaldev`, label "Kairo Portal") |
| `android/app/src/main/AndroidManifest.xml` | Declare `PortalService` (`specialUse` FGS + subtype property), `PortalLoginActivity` (not exported), `PortalBootReceiver` (boot/app-update); add `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE` |
| `android/app/src/main/java/com/megaschedule/app/MainActivity.java` | Register `PortalMonitorPlugin` before `super.onCreate`; forward notification "open login" intent extra |
| `src/App.tsx` | Routes `/portal` and `/portal/settings`; startup/visibility/15s Tasks auto-import + notification login-request handling |
| `src/components/nav.tsx` | "Portal" entry in `SIDEBAR_FOOTER` (sidebar and More page) |

The user's three pre-existing uncommitted edits (`src/lib/auth.ts`,
`src/screens/AuthScreen.tsx`, `src/screens/SettingsScreen.tsx`) were not touched
or staged and remain uncommitted.

## New files

**Web/UI**
- `src/lib/portal.ts` — Capacitor `PortalMonitor` bridge, status types, `syncPortalAssignments()` (imports new portal assignments once into local Tasks via `putNew(db.assignments, ...)`, keyed in `localStorage`; skips when dry run or not native; never deletes tasks when portal removes them).
- `src/screens/PortalScreen.tsx` — health/status card, Login, Refresh now, background sync toggle, HiOS battery guide, per-course Attendance/Marks/Assignments with last-check time and state chip, recent changes, saved samples list.
- `src/screens/PortalSettingsScreen.tsx` — sync toggle, keep-alive interval, full check interval, quiet hours start/end, keep-alive in quiet, only-this-device, dry run, notification permission, Refresh now, Forget session, battery/auto-start/app-info buttons, debug samples with adb pull command.

**Android native**
- `android/app/src/main/java/com/megaschedule/app/portal/core/Models.kt` — pages, allowlist-free records, parse results, state, record mapper.
- `.../core/PortalPolicy.kt` — host/path allowlist, SetCourse path helper, redirect helpers.
- `.../core/Parsers.kt` — Jsoup parsers for Courses (SetCourse anchors + dashboard fallback), Attendance, Marks, Assignments.
- `.../core/Classifier.kt` — HAS_DATA / EMPTY / BROKEN + Cloudflare detection.
- `.../core/Diff.kt` — new/changed/removed diff, pending removals require two consecutive sweeps, baseline silent, suppression on resurface.
- `.../core/SessionMachine.kt` — health states, expiry/cloudflare dedupe, exponential backoff, 3 unexpected sweeps stop, retry SetCourse once.
- `.../core/Cadence.kt` — sequential request delay/jitter and quiet-hours helper.
- `.../core/Redactor.kt` — redacts text in saved debug samples, strips scripts/input values/query strings.
- `.../portal/PortalSettings.kt` — SharedPreferences config + clamps.
- `.../portal/CookieVault.kt` — Android Keystore AES-GCM encrypted cookie storage.
- `.../portal/PortalStore.kt` — `portal_state.json` snapshots, checks, changes, machine state.
- `.../portal/PortalHttp.kt` — OkHttp GET-only wrapper with manual same-host redirect policy, allowlisted paths, `/Login/Index` expiry detection, `/Courses` redirect handling.
- `.../portal/PortalNotifier.kt` — notification channels, ongoing status notification, change/expiry alerts (no sensitive values in text/logs).
- `.../portal/SampleStore.kt` — writes redacted broken-page samples to app external files.
- `.../portal/PortalEngine.kt` — keep-alive `/Courses` and sequential full sweep per course.
- `.../portal/PortalRuntime.kt` — start/stop decisions, login/refresh hooks.
- `.../portal/PortalService.kt` — foreground service scheduling, backoff, manual refresh.
- `.../portal/PortalLoginActivity.kt` — in-app WebView at `/Login/Index`; user solves CAPTCHA; captures cookies (incl. HttpOnly via `CookieManager.getCookie`) into vault.
- `.../portal/PortalBootReceiver.kt` — restart service after reboot/app update when sync enabled.
- `.../portal/PortalMonitorPlugin.kt` — Capacitor plugin methods (`getStatus`, `updateSettings`, `refreshNow`, `openLogin`, `forgetSession`, `requestNotificationPermission`, `consumeLoginRequest`, `openBatterySettings`, `openAppInfo`, `openAutoStartSettings`).

**Tests/fixtures/docs**
- `android/app/src/test/java/com/megaschedule/app/portal/core/{ParsersTest,DiffTest,SessionMachineTest,RedactorTest}.kt`
- `android/app/src/test/resources/fixtures/*.html` (14 synthetic hand-written fixtures, no real portal data)
- `android/app/src/debug/res/values/strings.xml` — debug-only app identity ("Kairo Portal", `com.megaschedule.app.portaldev`) so debug and release installs coexist
- `NOTES.md`, `MERGE_NOTES.md`

## Dependencies and permissions

- New Gradle deps only: Kotlin Gradle plugin `1.9.24`, `com.squareup.okhttp3:okhttp:4.12.0`, `org.jsoup:jsoup:1.17.2`. No new npm dependencies.
- New permissions: `android.permission.FOREGROUND_SERVICE`, `android.permission.FOREGROUND_SERVICE_SPECIAL_USE`. (`INTERNET`, `POST_NOTIFICATIONS`, `RECEIVE_BOOT_COMPLETED`, `SCHEDULE_EXACT_ALARM` were already present.) No `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`; battery button opens the system battery-optimization settings screen.
- `targetSdk` remains 34. Service FGS type `specialUse` with `PROPERTY_SPECIAL_USE_FGS_SUBTYPE`.

## Build and test commands (Windows PowerShell)

```powershell
# Web
npm run typecheck
npm run build
npx cap copy android

# Android (JDK 17 required by AGP 8.2)
$env:JAVA_HOME = 'C:\Users\lenovo\.jdks\jbr-17.0.14'
cd android
.\gradlew.bat testDebugUnitTest
.\gradlew.bat assembleDebug
```

APK: `android\app\build\outputs\apk\debug\app-debug.apk`

Verified in this session:
- `npm run typecheck` passes.
- `npm run build` succeeds (existing large-chunk warning only).
- `testDebugUnitTest` passes: 33 portal tests (Parsers 15, Diff 8, SessionMachine 9, Redactor 1) + existing ExampleUnitTest 1; 0 failures/errors.
- `assembleDebug` succeeds; APK rebuilt after `npx cap copy android`.
- No real device was available to the AI; manual steps below are the remaining verification.

## Manual steps on the Infinix phone

The debug APK installs as **Kairo Portal** with app ID `com.megaschedule.app.portaldev`, so it can sit beside an already-installed release Kairo without uninstalling it. It starts with its own local data (fresh login/session, its own Tasks); release builds keep `com.megaschedule.app`.

1. Install the debug APK (transfer it to the phone and open it, or over USB):
   ```powershell
   adb install -r android\app\build\outputs\apk\debug\app-debug.apk
   ```
2. Open **Kairo Portal** → More (or desktop sidebar) → **Portal** → **Log in**.
   Sign in to CUOnline and solve the CAPTCHA yourself in the WebView. Do not close the WebView until you land on the portal.
3. Back on Portal, turn on **Background sync**. Enabling it with a saved session starts the foreground service and attempts an immediate sweep. (Refresh now and automatic checks require Background sync on and "Only this device polls" on.)
4. Grant notification permission when prompted (settings row also has Enable). If denied, the app still checks; alerts are skipped until allowed in system settings.
5. Follow the first-run **Infinix / HiOS** guide on Portal: Battery settings → Unrestricted; Auto-start → allow Kairo; lock Kairo in Recent apps; whitelist in Phone Master/cleaners. Mark Done.
6. Open **Portal settings** (`/portal/settings`) to configure keep-alive (default 12 min), sweep interval (default 45 min, 30–60), quiet hours (default 00:00–07:00), keep-alive during quiet hours, Only this device polls, Dry run, Refresh now, Forget session.
7. **Refresh now** on Portal or Portal settings runs one immediate sequential sweep. Results and per-page last-check times appear as the sweep progresses (~1–2 s per request). First run is a silent baseline; changes notify only after baseline.
8. When existing portal assignments appear, new ones are auto-added to Kairo Tasks (once; dry run adds none). If a page layout isn't recognised it shows **Broken** with a saved redacted sample.

### Collecting a redacted sample if a parser misses

Samples are written to app-specific external storage (the debug app uses its own `.portaldev` folder; the Portal screens show the exact path from `samplesDir`):
`/sdcard/Android/data/com.megaschedule.app.portaldev/files/portal_samples/`

```powershell
adb pull /sdcard/Android/data/com.megaschedule.app.portaldev/files/portal_samples/ C:\Users\lenovo\AppData\Local\Temp\opencode\portal_samples\collected
```

(For a release build, replace the package with `com.megaschedule.app`.)

The Portal page and Portal settings list sample names, sizes and full paths. Samples keep tag/class structure with text masked and scripts/input values/query strings stripped; they never include the cookie vault or portal credentials.

The **Assignments** real capture available before this work was only the empty state (`div.asg-wrap > p.sis-empty-inline.is-info` "No assignments yet"). Markup for a **non-empty** assignment list is unknown, so `AssignmentsParser` classifies it `BROKEN` and saves a redacted sample rather than guessing. Collect that first non-empty sample, then add it to `AssignmentsParser`/fixtures and re-run tests. Attendance, Marks and Courses shapes are implemented from the captured markup and fixture tests.

## Behavior notes / limits

- Read-only: only GET requests to `/Courses`, `/Courses/SetCourse/{id}`, `/Attendance/Index`, `/Assignments/Index`, `/MarksSummary/Index`; never submits forms, follows HTML links, touches "Mark present", or attempts CAPTCHA/Cloudflare. Cloudflare stops polling and reports.
- Expired session is detected by final URL `/Login/Index`, not status; tap "Session expired, tap to log in" notification opens Portal with the login WebView. Network/server errors back off exponentially and keep snapshots; 3 consecutive unexpected sweeps stop polling and report.
- Attendance/Assignments/MarksSummary redirecting to `/Courses` is treated as "no course selected": `SetCourse` is called and the page retried once.
- "Refresh now" and automatic checking require Background sync enabled, a saved session, and Only this device polls enabled. Enabling Background sync with a saved session starts the service and triggers a refresh.
- Background sweeps run in native Kotlin only. Tasks auto-import runs in the JS layer when the app is open/visible (every 15 s while visible, and on launch); assignments found while the app is closed are added to Tasks next time Kairo is opened.
- Change notifications carry the short human-readable change summary (course + attendance percentage/new absence/new mark or assignment) as requested; cookies, tokens and raw HTML are never logged or notified.
- Debug builds use app ID `com.megaschedule.app.portaldev` and label "Kairo Portal" (via `android/app/src/debug/res/values/strings.xml`), so they coexist with an installed release Kairo. Release builds keep `com.megaschedule.app`. The two apps do not share local data; debug is signed with the local debug key.
- Live `/Courses` dashboard rows with 0% attendance have no `div#bar_<id>-Class`; their course ID is read from the row's `onclick` (`/Courses/SetCourse/<id>`). Courses with no classes return `p.sis-empty-inline.is-info` on Attendance and are classified legitimately Empty. `SampleRedactor` masks inline `on*` handlers instead of removing them, and samples are deduplicated by content hash.
- `MERGE_NOTES.md` is added in its own commit; the three pre-existing uncommitted user edits remain untouched.
