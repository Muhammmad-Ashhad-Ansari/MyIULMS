<p align="center">
  <img src="docs/images/myiulms_app_icon.png" alt="MyIULMS app icon" width="120">
</p>

<h1 align="center">MyIULMS</h1>

<p align="center">
  <strong>An unofficial Android companion for selected Iqra University IULMS services.</strong>
</p>

<p align="center">
  <img alt="Release v1.4.1" src="https://img.shields.io/badge/Release-v1.4.1-3fb950?style=for-the-badge">
  <img alt="Target SDK 37" src="https://img.shields.io/badge/Target%20SDK-Android%2037-3DDC84?style=for-the-badge&logo=android&logoColor=white">
  <img alt="388 JVM tests" src="https://img.shields.io/badge/JVM%20Tests-388-3fb950?style=for-the-badge">
  <img alt="MIT License" src="https://img.shields.io/badge/License-MIT-blue.svg?style=for-the-badge">
</p>

<p align="center">Kotlin · Jetpack Compose · Material 3 · OkHttp · Jsoup</p>

<p align="center">
  <a href="../../releases/tag/v1.4.1"><strong>⬇ Download v1.4.1 APK</strong></a>
  · <a href="../../issues">Report an issue</a>
</p>

---

## A focused view of academic essentials

MyIULMS is a native Android client for common IULMS tasks. It signs in directly to the university portal, presents returned information in a Compose interface, and does not run a separate MyIULMS server or student database.

The five primary destinations are fixed in this order:

| Destination | What it provides |
|---|---|
| **Schedule** | Weekly classes first, then exam schedule; class reminders and the next-class widget use the saved weekly timetable when available. |
| **Attendance** | Overall and course-level attendance, session details, and attendance-risk guidance. |
| **Result** | Semester result information and a separate, lazy-loaded **Midterm** view when the portal publishes it. |
| **Transcript** | Portal transcript rows, CGPA, credit progress, and optional calculated insights. |
| **Vouchers** | Outstanding vouchers with PDF/print handling when the portal provides it. |

The top-bar overflow menu also opens a public **Academic Calendar** sheet. It is intentionally the calendar’s only in-app entry point: the Schedule screen remains clean and starts with its Weekly Classes / Exam Schedule control, without a calendar strip, pill, or milestone card.

Other capabilities include remembered credentials (opt-in), password-manager autofill, light and dark themes, pull-to-refresh, cached schedules for offline widget/reminder use, result/transcript/schedule sharing, a native faculty-evaluation flow, and a manual GitHub update check.

## Architecture

<p align="center">
  <img src="docs/images/myiulms-architecture.svg" alt="Architecture diagram with distinct Compose UI, authenticated IULMS, and public academic-calendar lanes" width="1000">
</p>

The diagram is organized as three intentional lanes:

- **Compose UI** — `MainActivity` hosts the five tabs, the `⋮` overflow entry, and one `AcademicCalendarSheet`. The Schedule tab stays focused on its Weekly Classes / Exam Schedule control.
- **Authenticated IULMS** — `MainViewModel` coordinates signed-in screen state through `IulmsClient`; portal notices and midterm data remain memory-only. Private account data uses protected, owner-scoped storage.
- **Public Academic Calendar** — its state and repository are isolated from the signed-in session. The no-cookie client reads the public page, parses it with Jsoup, and keeps only public calendar data in its own cache.

This separation is a privacy boundary, not just a UI distinction: the academic calendar never receives portal cookies, credentials, portal interceptors, or the encrypted private caches.

## Public academic calendar

Open **Academic calendar** from the top-bar `⋮` menu on any tab. The modal sheet presents dynamically parsed term chips, an active-term progress card, a dated timeline, refresh feedback, a browser fallback, and one-tap handoff to the device calendar for an event. The app uses `Intent.ACTION_INSERT` for the calendar handoff and `Intent.ACTION_VIEW` for the browser fallback.

The source is the public [Iqra University academic calendar](https://iqra.edu.pk/academic-calendar/). Its dates are shown as tentative because the page is not a versioned API.

```mermaid
flowchart LR
    A[Open from top-bar ⋮] --> B[AcademicCalendarState]
    B --> C{Fresh saved copy?}
    C -- Yes --> D[Show cached public calendar]
    C -- No or expired --> E[Anonymous fetch]
    D --> F{Manual refresh?}
    F -- Yes --> E
    F -- No --> G[Calendar sheet]
    E --> H{Usable parsed calendar?}
    H -- Yes --> I[Atomic write academic_calendar.json]
    I --> G
    H -- No / network error --> J[Keep stale copy when present\nor show retry/browser fallback]
```

Parsed public calendar data is stored as plain JSON in `filesDir/academic_calendar.json` through `AtomicFile`. A saved copy is considered fresh for 24 hours. Expired data can remain visible if a refresh fails; an empty or unrecognised page never overwrites a good cache. This cache is separate from sign-in, sign-out, account switching, and the encrypted portal caches.

## Privacy and storage

**Sign-in goes directly to `iulms.edu.pk` over HTTPS.** The app has no intermediary application server, analytics, or student database. Portal authentication state lives only in memory.

| Data | Stored only when appropriate | Storage boundary |
|---|---|---|
| Remembered sign-in | When **Remember me** is enabled | AndroidX `EncryptedSharedPreferences` backed by Android Keystore; excluded from backup. |
| Weekly and exam schedules; profile photo | For the active remembered account | Owner-scoped AES-256-GCM cache under an Android Keystore key; excluded from backup. |
| Midterm marks and portal notices | Never | Memory only; cleared with session transitions as appropriate. |
| Public academic calendar | Independently of sign-in | Plain public JSON cache in `filesDir`; it contains no portal account data. |

Sign-out ends the session and removes the private schedule/photo caches. It does not remove an opted-in remembered sign-in; sign in again with **Remember me** disabled, or uninstall the app, to remove it. Review any shared result, transcript, or schedule image before sending it, since it can contain account information.

## Portal states and limitations

IULMS pages are parsed from an external, unversioned portal and can change. The app handles three important cases explicitly:

- A Cloudflare managed challenge is treated as a verification state. The app never solves or clicks CAPTCHA/Turnstile controls automatically.
- Portal block, hold, restriction, or maintenance notices are surfaced as notices instead of being parsed as empty academic data. Notices stay in memory only.
- Faculty evaluations can gate academic pages. The native evaluation flow submits only the student’s own choices, comments, and CAPTCHA response; it does not auto-submit or solve CAPTCHAs.

Not every portal layout, historical record, voucher format, or account type has been verified. The public academic-calendar page can also change its HTML without notice; a stale cached copy is preferred to silently replacing it with an empty result.

## Build and verify

Requirements:

- Android Studio with Android SDK Platform 37
- A JDK compatible with the Android Gradle Plugin (Android Studio’s bundled JDK is recommended)
- An IULMS account for live use; unit tests use sanitized fixtures and do not sign in to the live portal

```powershell
.\gradlew.bat :app:assembleDebug
.\gradlew.bat testDebugUnitTest lintDebug
```

On macOS/Linux:

```bash
./gradlew :app:assembleDebug
./gradlew testDebugUnitTest lintDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`. Release builds are unsigned by default; use the established signing key for any distributed update and never commit keystores, credentials, APKs, or local signing configuration.

At this revision, the JVM suite contains **39 suites and 388 tests**. It covers parser behavior, portal challenges and notices, schedules and reminders, encrypted cache ownership, midterm parsing, the public academic-calendar parser/cache, transcript analytics, evaluation logic, widget state, and presentation helpers. `lintDebug` is also part of the standard verification command.

## Project map

```text
app/src/main/java/com/example/myiulms/
├── MainActivity.kt                   # Compose shell, tabs, top-bar overflow and hosts
├── MainViewModel.kt                  # Authenticated portal/session and screen state
├── AppContainer.kt                   # Process-wide dependencies
├── Iulms.kt                          # Authenticated portal client, parsers and secure store
├── data/
│   ├── WeeklyScheduleRepository.kt   # Notice-aware weekly schedule/cache bridge
│   ├── ExamScheduleRepository.kt     # Encrypted exam schedule cache
│   ├── ProfilePhotoRepository.kt     # Encrypted profile-photo cache
│   └── AcademicCalendarRepository.kt # Anonymous public fetch + AtomicFile cache
├── domain/
│   ├── calendar/AcademicCalendar.kt  # Pure public-calendar parsing and date logic
│   ├── portal/PortalNotice.kt        # Dynamic portal-notice detection
│   └── result/MidtermResult.kt       # Midterm recognition and parsing
├── ui/
│   ├── calendar/                     # Calendar sheet, state, intents and menu entry
│   ├── dashboard/                    # Schedule presentation and interval logic
│   ├── login/                        # Sign-in UI and explanation sheet
│   ├── widget/                       # Next-class Glance widget
│   └── theme/                        # Material 3 colour, type, spacing and radius tokens
└── alarms/                           # Alarm chain, reminders and receiver
```

## Technology

| Area | Technology |
|---|---|
| Language and UI | Kotlin 2.2.10, Jetpack Compose, Material 3 |
| Android target | min SDK 26 · target/compile SDK 37 |
| Networking and parsing | OkHttp 4.12, Jsoup 1.17, `org.json`, Kotlin serialization |
| State and async work | Android ViewModel, Compose state, Kotlin Coroutines |
| Local protection | Android Keystore, AndroidX Security Crypto, AES-256-GCM cache envelope |
| Widget | Jetpack Glance 1.2 |

## Contributing

Issues and pull requests are welcome. Include the affected screen, expected behavior, and what happened. Never include passwords, tokens, account identifiers, or private portal responses.

## Disclaimer and license

MyIULMS is an unofficial student project and is not affiliated with Iqra University. Iqra University, IULMS, and related names and marks belong to their respective owners. Source is available under the [MIT License](LICENSE); that license does not grant additional rights to third-party names or marks.
