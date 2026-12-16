# Portal monitor — engineering notes

## Stack (verified in this repo)

- **UI**: React 18 + TypeScript + Vite, Capacitor 6 WebView. Routes in `src/App.tsx`,
  navigation items in `src/components/nav.tsx`.
- **Android**: Capacitor Android project in `android/` (AGP 8.2.1, Gradle 8.7,
  compileSdk/targetSdk 34, minSdk 22). Native code is Java; Capacitor plugins are
  registered in `MainActivity.onCreate` before `super.onCreate`.
- **No web test runner** was in the repo; `npm run test:web` bundles
  `src/lib/portalImport.test.ts` and `src/lib/gpa.test.ts` with the existing
  `esbuild` binary and runs them with Node's built-in `node:test` (no new
  dependencies). `test:portal` / `test:gpa` run one suite each. Android has
  JUnit 4 (`app/src/test`).

## Build / test commands (Windows PowerShell)

```powershell
$env:JAVA_HOME = 'C:\Users\lenovo\.jdks\jbr-17.0.14'   # JDK 17 required by AGP 8.2

# Web
npm ci
npm run typecheck
npm run test:web      # pure unit tests (portal-import mapping + GPA maths) via esbuild + node:test
npm run build

# Android unit tests + debug APK
cd android
.\gradlew.bat testDebugUnitTest
.\gradlew.bat assembleDebug
# APK: android\app\build\outputs\apk\debug\app-debug.apk
```

Notes:
- Android SDK lives at `C:\Users\lenovo\AppData\Local\Android\Sdk` (matches the
  gitignored `android/local.properties`): cmdline-tools, `platforms;android-34`,
  `build-tools;34.0.0`, `platform-tools`.
- The machine default JDK is 25, which Gradle 8.7 rejects; always set `JAVA_HOME`
  to a JDK 17 as above.
- `capacitor.sync` is not required for the Kotlin plugin: it is registered directly
  in `MainActivity`, like the existing `WidgetBridgePlugin`.

## Portal samples inspected (real captures, local only, gitignored)

Decoded `*.mhtml` in the repo root; never committed and their text is not copied
into fixtures (fixtures are hand-written fake HTML).

Findings that differ from / extend the brief:

- **Attendance** page has two `table.sis-att-table` tables, one per
  `section.sis-att-card` (`#Class` and `#Lab`). Each section has its own
  `div.sis-att-summary` (`p.sis-att-chart-summary strong` = recorded count and
  percentage; legend `li` = `em` label + `span` count) and a table with 4 columns:
  Topic, Status, Start time, End time. Status is `span.sis-att-status.is-*`.
  Rows in `#Lab` can have an empty topic cell.
- **MarksSummary** `div.sis-marks-summary` alternates
  `div.sis-marks-section-head` and `table.sis-marks-table`. Rows have **4** `td`s:
  Title, Obtained (`span.sis-marks-score`), Total, Date. A section with no entries
  is followed by `p.sis-marks-empty` ("No Final Marks are available.") instead of
  a table.
- **Courses**: the saved `/Courses` capture is the dashboard page
  (`section#RegisteredCourses table.sis-dash-table`) — no `/Courses/SetCourse/`
  anchors appear in it. Rows expose course name in `td.sis-dash-course-name` and
  the numeric course id inside `div#bar_<id>-Class`. The courses parser accepts
  both `/Courses/SetCourse/(\d+)` anchors (primary, per brief) and this dashboard
  table (fallback), so it works with the saved markup.
- **Assignments** capture is the empty state:
  `div.asg-wrap > p.sis-empty-inline.is-info` ("No assignments yet"). Markup of a
  non-empty assignment list is unknown; the parser classifies it `BROKEN` and
  saves a redacted sample for collection instead of guessing.
- **Attendance (courses with no classes)**: the live page has no
  `table.sis-att-table`; it shows `p.sis-empty-inline.is-info` instead. Treated as
  legitimate empty (not a broken layout). The live `/Courses` dashboard also has
  zero-attendance rows without `div#bar_<id>-Class`; their IDs are read from the
  row's `onclick="window.location='/Courses/SetCourse/<id>'"`.
- **Quizzes** capture is the separate Quizzes page (`div.quiz_listing`); quizzes
  marks are actually in MarksSummary, which is what the monitor reads.

## Where things live

- `android/app/src/main/java/com/megaschedule/app/portal/core/` — pure Kotlin
  (JVM-testable, no Android imports): models, parsers, allowlist/redirect policy,
  redactor, diff engine, session state machine, cadence helpers.
- `android/app/src/main/java/com/megaschedule/app/portal/` — Android glue:
  encrypted cookie vault, JSON snapshot store, OkHttp client, foreground service,
  notifications, WebView login activity, Capacitor plugin, boot receiver.
- `android/app/src/test/...` + `src/test/resources/fixtures/` — synthetic HTML
  fixtures and JUnit tests.
- `src/lib/portal.ts` — Capacitor bridge + `syncPortalImports()` (copies portal
  data into Kairo's own tables; see below).
- `src/lib/portalImport.ts` + `portalImport.test.ts` — pure mapping helpers
  (portal date/time parsing, slot matching, marks %, mark-import plan,
  deterministic attendance id) and their tests.
- `src/lib/gpa.ts` — grade bands + `computeGpa` (credit-weighted), `courseGrades`
  (per-subject letter + points from `markPct`), `currentGpa` (credit-weighted when
  any graded subject has credits, else plain average of subject points).
  `src/lib/gpa.test.ts` covers the pure maths.
- `src/screens/CoursesScreen.tsx` — course list, then a **GPA** section: overall
  current GPA plus one row per subject with mark %, band letter and grade points
  (or "no band for this mark" when custom bands don't cover it).
- `src/screens/PortalScreen.tsx`, `src/screens/PortalSettingsScreen.tsx` — UI.
- No Convex code is touched; all portal data stays on the device.

## Portal → Kairo data import

`syncPortalImports()` runs in JS when the app opens/is visible and every 15 s
while visible (same trigger as the original assignment import). It skips when
`status.dryRun` is on or the platform is not native, and each import step is
isolated so one failure can't block the others.

- **Courses** — a portal course with importable data and no local course of the
  same name (case/space-insensitive) gets a local `Course` created, colour
  derived from a hash of the name. Ids of courses the import created are kept in
  `localStorage["portal-imported-courses"]`; if the user deletes one it is not
  re-created.
- **Assignments → Tasks** (unchanged behaviour) — `putNew(db.assignments, ...)`,
  marker `${course.id}|${rec.key}` in `localStorage["portal-imported-assignments"]`,
  never deleted when the portal drops them.
- **Attendance → Attendance** — one row per portal `attendance` record (summaries
  are ignored). `start` text is parsed for the local `yyyy-MM-dd` date and the
  start minute; if a local `ClassSlot` matches course + weekday + start minute
  (within the slot's validity window) the row gets that `slotId`, otherwise it is
  course-level. Id is deterministic:
  `portal-att-<courseId>-<dateISO>-<hash(section|start)>`, so re-imports update
  in place (status/note only) and two devices converge. A row the user deleted
  is not resurrected. Manual marks win: no portal row is added on top of a
  non-portal record already covering that course/day (or that slot). `note` is
  `CUOnline · <section> · <topic>` (placeholder topics like `—` dropped).
  `auto` is never set. Status kinds map `present`/`absent`/`late` only.
- **Marks + quizzes → `Course.markPct`** — all portal mark rows of a course
  (every section, including `Quizzes`) are rolled up as
  `round(sum(obtained) / sum(total) * 100)`, clamped 0–100; rows without numeric
  obtained/total are ignored. `markPct` is treated as a managed value: filled
  when empty, updated while it still equals the value the import last wrote
  (`localStorage["portal-imported-marks"]`), and left alone once the user has
  entered their own mark. No new table / no Convex schema change.

Portal-imported rows are ordinary local rows in synced tables (`assignments`,
`attendance`, `courses`), so when the user is signed in to Supabase sync they
are mirrored like manually created records. Snapshots, cookies and the portal
session remain device-only. This is unchanged from the original assignment
import; no Convex code was modified.

## Notifications verification

`PortalMonitor.sendTestNotification()` posts a sample alert through
`PortalNotifier.notifyChanges()` — the same path real change alerts use — and
reports whether notifications are allowed. Portal settings → Notifications →
**Send test** calls it. Verified on the Infinix (debug build
`com.megaschedule.app.portaldev`): alert posted on channel `portal_alerts`
(importance DEFAULT, auto-cancel, title "Kairo test alert"), and the foreground
service posted its ongoing notification on `portal_service` during Refresh now.
Real change alerts still depend on the portal reporting a change after the
silent baseline; no real change occurred during verification.
