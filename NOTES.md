# Portal monitor — engineering notes

## Stack (verified in this repo)

- **UI**: React 18 + TypeScript + Vite, Capacitor 6 WebView. Routes in `src/App.tsx`,
  navigation items in `src/components/nav.tsx`.
- **Android**: Capacitor Android project in `android/` (AGP 8.2.1, Gradle 8.7,
  compileSdk/targetSdk 34, minSdk 22). Native code is Java; Capacitor plugins are
  registered in `MainActivity.onCreate` before `super.onCreate`.
- **No web test runner** exists in the repo. Android has JUnit 4 (`app/src/test`).

## Build / test commands (Windows PowerShell)

```powershell
$env:JAVA_HOME = 'C:\Users\lenovo\.jdks\jbr-17.0.14'   # JDK 17 required by AGP 8.2

# Web
npm ci
npm run typecheck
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
- `src/lib/portal.ts` — Capacitor bridge + assigning portal assignments to Tasks.
- `src/screens/PortalScreen.tsx`, `src/screens/PortalSettingsScreen.tsx` — UI.
- No Convex code is touched; all portal data stays on the device.
