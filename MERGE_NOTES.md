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
- `45a6214` portal: import attendance and marks into Kairo, add test notification (see "Portal data import + notification test" below)
- `7812d2b` courses: add GPA section with per-subject grade points from marks (see "GPA section" below)
- `9746a17` gpa: use COMSATS grading scale and internal-mark weights (see "COMSATS GPA criteria" below)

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

## Portal data import + notification test (`45a6214`)

**Files**
- `src/lib/portalImport.ts` (new) — pure helpers: portal date/time parsing, course-name normalisation, slot matching, marks roll-up, mark-import plan, deterministic attendance id.
- `src/lib/portalImport.test.ts` (new) — 8 `node:test` cases for those helpers.
- `src/lib/portal.ts` — `syncPortalAssignments()` replaced by `syncPortalImports()`, which also imports attendance rows into `db.attendance` and rolls marks/quizzes into `Course.markPct` (managed value; manual marks win). Creates local courses for portal courses with importable data (deleted auto-created courses are not re-created). Dry run imports nothing.
- `src/App.tsx` — calls `syncPortalImports()` on open/visible + every 15 s while visible (same schedule as before).
- `src/screens/PortalSettingsScreen.tsx` — Notifications row gets **Send test** when allowed; dry-run hint mentions all imports.
- `src/screens/PortalScreen.tsx` — dry-run copy mentions Tasks/Attendance/Courses.
- `android/.../portal/PortalMonitorPlugin.kt` — `sendTestNotification()` posts a sample alert via `PortalNotifier.notifyChanges()`.
- `package.json` — `test:portal` script (esbuild bundle → `node node:test`; no new dependencies).

**Mapping rules**
- Attendance: portal `attendance` rows only; `start` gives `yyyy-MM-dd` + start minute; matched to a local slot by course + weekday + start minute when possible; deterministic id `portal-att-<courseId>-<dateISO>-<hash(section|start)>`; updates its own rows in place, never resurrects deleted rows, skips when a manual (non-portal) record already covers that course/day or slot; `statusKind` present/absent/late only; no `auto` flag.
- Marks/quizzes: `computeMarksPct` — originally a flat sum; now COMSATS internal-mark weights (see "COMSATS GPA criteria" in `9746a17`). Fills `Course.markPct` when empty, follows portal changes while it still equals the last imported value, leaves manual marks alone. No new table, no Convex change.
- Assignments: unchanged.

**Sync flag:** portal-imported rows live in the existing synced tables (`assignments`, `attendance`, `courses`), so if the user is signed in to Supabase sync they are mirrored like manual rows. No Convex code/schema was changed; portal snapshots/cookies stay device-only.

**Verified on device (Infinix, debug `com.megaschedule.app.portaldev`)**
- `npm run typecheck`, `npm run test:portal` (8/8), `npm run build`, `npx cap copy android`, `gradlew testDebugUnitTest assembleDebug` (37 Android tests, 0 failures) all pass.
- App launch imported: 7 local courses (markPct 82/83/91/85/86/95/30, matching portal sums e.g. 59.5/73 → 82, 15/50 → 30), 134 attendance rows (130 present, 4 absent), 0 assignments (portal shows none). Re-launch + a full Refresh-now sweep kept counts at 7/134 (idempotent).
- Attendance screen shows 130/134 (97%) with per-course rows; Courses screen lists the 7 courses with their % + grade letters.
- **Send test** tapped in Portal settings: alert posted on `portal_alerts` (importance 3, auto-cancel, title "Kairo test alert"). Refresh now started `PortalService` as foreground with ongoing notification on `portal_service`. A real portal change was not available during verification, so a live change alert was not observed — the test alert uses the same `notifyChanges()` path.

**Still manual / limits**
- Portal assignments list is still the empty state; non-empty assignment markup remains unsupported (parser stays BROKEN + sample).
- Courses created by the import have no credits/timetable slots; the GPA section added in `7812d2b` shows them as a plain average until credits are added (then credit-weighted).
- App must be open/visible for imports to run (JS layer, 15 s tick).

## GPA section (`7812d2b`)

- `src/lib/gpa.ts`: `courseGrades(courses, bands)` gives each active course with a `markPct` its band letter + grade points; `currentGpa(courses, bands)` is credit-weighted when any graded subject has credits (same maths as `computeGpa`), otherwise the plain average of subject grade points — so portal-imported subjects without credits still get a GPA. `computeGpa` is unchanged (still used by AI context).
- `src/screens/CoursesScreen.tsx`: new **GPA** section on the Courses screen: overall current GPA card + one row per subject with mark %, letter and grade points (e.g. `82% · A` → `3.7`). Subjects without a mark show "No mark yet"; a mark that no custom band covers shows "x% · no band for this mark" and is left out of the average.
- `src/lib/gpa.test.ts`: 6 tests for `courseGrades` / `currentGpa`; `package.json` adds `test:gpa` and `test:web` (runs `test:portal` + `test:gpa`).
- Verified on device (Infinix, debug build): with the device's custom bands (A+ ≥85 → 4.0 … D- ≥64 → 2.33, no band below 64), the section shows 3.89 overall (6 graded subjects, plain average) and per-subject points; the 30% subject shows "30% · no band for this mark" and `—`. Tests: `test:web` 14/14, Android 37/37, typecheck/build pass.

## COMSATS GPA criteria (`9746a17`)

Criteria taken from `comsatsplus.com/calculator` (page JS inspected Dec 2026):
- Internal marks: theory quizzes 15% / assignments 10% / midterm 25% / final 50%; lab assignments 25% / lab midterm 25% / lab final 50%; theory+lab split 75/25 (4 cr), 67/33 (3 cr), 50/50 otherwise. Grade points: ≥85 4.00, ≥80 3.66, ≥75 3.33, ≥71 3.00, ≥68 2.66, ≥64 2.33, ≥61 2.00, ≥58 1.66, ≥54 1.33, ≥50 1.00, else 0.00 (letters A, A-, B+, B, B-, C+, C, C-, D+, D, F).
- GPA: honor points = Σ(points × credit hours); GPA = honor points ÷ credit hours.

Changes:
- `src/lib/gpa.ts`: `DEFAULT_BANDS` replaced with the COMSATS scale; `loadBands()` does a one-time migration (`gpa.bandsVersion` = 2) that overwrites older saved bands (old defaults or hand-entered) with the COMSATS scale; `saveBands()` stamps the version so later custom edits persist.
- `src/lib/portalImport.ts`: `computeMarksPct(records, credits?)` now classifies portal mark sections (`markComponent`: Quizzes, Assignments, Midterm Marks, Final Marks, Lab Assignments, Lab Midterm Marks, Lab Final Marks), computes each posted component %, weighted-averages over posted components (renormalised), blends theory+lab by credits (missing credits → 3), rounds and clamps. With all components posted it matches the site formula exactly; mid-semester the posted weights are renormalised rather than counting a missing final as 0. Unknown sections ignored.
- `src/lib/portal.ts`: passes `local.credits` to `computeMarksPct`; portal-created courses default to `credits: 3` (editable), and existing portal-created courses missing credits are backfilled once (`portal-credits-defaulted`).
- `src/screens/CoursesScreen.tsx`: grade points shown at 2 decimals (3.66, 3.33 …), summary "N credit hours · honor points ÷ credits", footnote documents the COMSATS weights/bands.
- Tests: `src/lib/gpa.test.ts` (7) covers every band threshold and credit weighting; `src/lib/portalImport.test.ts` (12) covers section mapping, full/partial theory weights, lab blend by credits, unknown/junk rows. `npm run test:web` = 19/19.

Verified on the Infinix debug build: bands migrated to COMSATS scale; portal marks re-imported with weights → Business Economics 78 (B+), Computing Technologies for Business 79 (B+, lab blended), Functional English 92 (A), Fundamentals of Management 84 (A-), Fundamentals of Marketing 78 (B+), Islamic Studies 95 (A), Understanding of Holy Quran–I 30 (F). Credits corrected per the user: Islamic Studies 2 cr, Fehm-e-Quran (Understanding of Holy Quran–I) 1 cr, others 3 cr → 18 credit hours, overall GPA 3.39. Only Computing Technologies for Business has lab sections (theory+lab 67/33 blend); the other subjects are theory-only (Fehm-e-Quran's only posted marks sit under Lab headings with no theory, so its % is the lab average, 30%). A hand computation from the raw portal mark rows reproduced all seven percentages.

Limits: credits default to 3 for portal courses (edit per course to change weighting; the user's Islamic Studies = 2 and Fehm-e-Quran = 1 are stored on the device, not hardcoded); a course with a lab but no lab marks yet is treated as theory-only; mid-semester percentages renormalise over posted components.
