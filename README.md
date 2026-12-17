# CP Companion — Unofficial

**Unofficial Android app for train journeys in Portugal.** View CP station boards and train details, import journey information from tickets, and follow a journey with an ongoing notification.

CP Companion is an independent, unofficial project. It is not affiliated with, endorsed by, sponsored by, authorized by, or otherwise associated with CP — Comboios de Portugal, E.P.E.

“CP”, “Comboios de Portugal”, and any associated names, trademarks, logos, and other distinctive signs belong to their respective rights holders. This project does not claim any rights over them. No CP trademark, branding, data, or other third-party material is relicensed under this project's open-source licence.

Train, station, timetable, and operational information displayed by the application is requested on demand from publicly accessible services made available by CP and used by its public-facing services. These requests are made directly from the user's device to CP; the project maintainer does not operate a proxy or backend that retrieves, stores, aggregates, or redistributes this information. Availability, accuracy, completeness, and continued accessibility of these services are controlled by their respective providers and are not guaranteed by this project.

Imported ticket and journey information is processed locally and is provided only as a convenience. CP Companion does not issue, replace, validate, or modify transport tickets. Users must retain a valid ticket and should consult official CP information where necessary.

If you represent a rights holder and believe that material in this project improperly uses your rights, please contact the maintainer so that the concern can be reviewed.

## Idea

I have ridden CP trains for many years. When the [official Android app](https://play.google.com/store/apps/details?id=pt.cp.mobiapp) became available, I started using it to make my journeys easier. However, for my usage, it had a particular limitation: it did not notify me when a train was delayed, so I had to check for updates myself.

I built CP Companion to follow my train journeys in real time. When SMS import is enabled, the app can import ticket details from CP's ticket messages. About an hour before the scheduled departure, it starts tracking the journey and creates a [Live Update notification](https://developer.android.com/develop/ui/compose/notifications/live-update) showing delays, the departure platform, and the time remaining until departure.

During the journey, the notification continues to show delays and the time remaining until arrival. It also alerts me when it is time to leave the train.

## Features

- Station departures/arrivals, train calling points, and journey status.
- PDF import from the file picker or Android open/share, with editable review of every outbound/return journey before anything is saved.
- Manual entry, confirmed paste/share import, opt-in SMS inbox import, and optional default-SMS-app notification detection.
- Automatic tracking scheduled one hour before departure for validated future journeys, with recovery after reboot and schedule changes.
- Wear OS 3+ companion with live tracking, journey alerts, large carriage/seat details, and visual station progress.
- Local encrypted ticket storage, English and Portuguese UI, and light/dark/system themes.

Live tracking checks every 10 seconds near boarding and arrival and every 30 seconds otherwise. After consecutive network failures, the retry interval increases from 30 to 60, 90 and then 120 seconds. A successful refresh resets it. CP rate limits can require a different wait.

If CP cannot confirm arrival, tracking slows down and stops one hour after the later of the scheduled arrival and the latest known delayed arrival, with a six-hour limit beyond the scheduled arrival. If no arrival time is available, the six hours start at departure or, if that is unknown, the first tracking attempt. After 20 continuous minutes without fresh data, tracking also stops. These limits survive restarts and never trigger an arrival alert.

For a PDF ticket, open **Tickets > Choose PDF**, or open/share a PDF with CP Companion from your file manager. Check the prefilled train, date, stations, times, reference, carriage, and seat. For return tickets, use **Next journey** to review the other direction, then **Confirm and save** to save all journeys. Cancelling discards the entire import. Unfinished edits and review progress survive Android process recreation through encrypted saved state. Matching SMS/PDF imports reuse the same ticket and retain tracking preferences. PDF processing stays on the device; original text-based CP PDFs are supported (up to 10 MB and 20 pages), including services without assigned seats. Scans and password-protected PDFs are not supported.

## Wear OS companion

The companion supports **Wear OS 3 or newer**, in English and Portuguese. Wear OS 7+ uses native Live Updates; older watches use ongoing notifications and an Ongoing Activity indicator. Tap a notification to open its journey on the watch. During the phone's boarding-chip window, the Wear OS 7 chip prioritizes carriage and seat, such as **C10 · 32**. The trip screen shows large carriage/seat values and a countdown to the train's arrival at the boarding station; after boarding it keeps those values visible and counts down to the destination. Colored station markers show passed, next, future, and skipped stops. Journey alerts follow the phone's boarding, destination, arrival, and cancellation events.

Install the phone and watch APKs from the same release, then open the watch app once and allow notifications if requested (Wear OS 4+). Follow the [watch installation guide](docs/WEAR_OS_INSTALL.md) for Wi-Fi pairing and installation commands. Both apps must use the same signing certificate. Tracking starts on the phone and synchronizes through Google Play services; pull down at the top of the watch journey list or trip screen for a manual refresh. Finished journeys are removed automatically. Active journeys remain readable when disconnected, with stale data marked. Dismissing a watch notification does not stop phone tracking.

On Wear OS 7+, Live Updates require promotion enabled; the watch manufacturer controls their exact appearance. Older watches show carriage and seat in the notification and trip screen, without the Wear OS 7 text chip. [Builds, implementation details, and test scenarios](docs/WEAR_OS.md).

## Screenshots

Ongoing trip progress uses an Android Live Update. Ticket-import confirmations and event alerts, such as boarding and arrival notices, are standard notifications.

### App walkthrough

![Muted animated preview of the app walkthrough](screenshots/app-walkthrough.gif)

[Watch the full walkthrough (MP4)](screenshots/app-walkthrough.mp4)

### App screenshots

<table>
  <tr>
    <th>Favorites</th>
    <th>Live station board</th>
    <th>Saved route</th>
  </tr>
  <tr>
    <td align="center" width="33%">
      <a href="screenshots/favorite-trips.png"><img src="screenshots/favorite-trips.png" width="210" alt="Search with a starred station, a favorite passenger route, and a starred train"></a>
    </td>
    <td align="center" width="33%">
      <a href="screenshots/station-board.png"><img src="screenshots/station-board.png" width="210" alt="Aveiro departures with delays, platforms, and the optional past-trains filter"></a>
    </td>
    <td align="center" width="33%">
      <a href="screenshots/favorite-route.png"><img src="screenshots/favorite-route.png" width="210" alt="Calling points on a future service date with the saved origin and destination marked"></a>
    </td>
  </tr>
  <tr>
    <th>PDF review</th>
    <th>Outbound and return tickets</th>
    <th>Next journey</th>
  </tr>
  <tr>
    <td align="center" width="33%">
      <a href="screenshots/pdf-import-review.png"><img src="screenshots/pdf-import-review.png" width="210" alt="Editable review of the first of two journeys imported from a fictional PDF ticket"></a>
    </td>
    <td align="center" width="33%">
      <a href="screenshots/saved-tickets.png"><img src="screenshots/saved-tickets.png" width="210" alt="Fictional outbound and return tickets with independently scheduled automatic tracking"></a>
    </td>
    <td align="center" width="33%">
      <a href="screenshots/home-dashboard.png"><img src="screenshots/home-dashboard.png" width="210" alt="Home dashboard showing the next saved demo journey and its tracking schedule"></a>
    </td>
  </tr>
</table>

### Notifications and status-chip screenshots

**Live Updates**

<table>
  <tr>
    <th>During the journey</th>
    <th>Before boarding</th>
  </tr>
  <tr>
    <td align="center" width="50%">
      <a href="screenshots/live-update-in-trip.png"><img src="screenshots/live-update-in-trip.png" width="360" alt="Live Update for train 133 to Porto Campanhã, showing the next stop, a 16-minute delay, boarding details, and route progress"></a><br>
      <sub>Expected arrival, live delay, next stop, and passenger details remain visible alongside route progress.</sub>
    </td>
    <td align="center" width="50%">
      <a href="screenshots/live-update-before-boarding.png"><img src="screenshots/live-update-before-boarding.png" width="360" alt="Live Update before boarding train 133 at Famalicão, with platform, delay, fictional seat details, and intermediate calling-point markers"></a><br>
      <sub>Tracking before an intermediate boarding station includes earlier calling-point markers and the expected platform.</sub>
    </td>
  </tr>
  <tr>
    <th>Independent journeys</th>
    <th>Quick access from the status chip</th>
  </tr>
  <tr>
    <td align="center" width="50%">
      <a href="screenshots/live-update-multiple-journeys.png"><img src="screenshots/live-update-multiple-journeys.png" width="360" alt="Two simultaneous Live Updates for independently tracked passenger segments on the same running train"></a><br>
      <sub>Two demo passenger segments on the same running service retain separate progress, countdowns, and stop controls.</sub>
    </td>
    <td align="center" width="50%">
      <a href="screenshots/live-update-status-chip-popup.png"><img src="screenshots/live-update-status-chip-popup.png" width="360" alt="The current Live Update opened from its status-bar chip over the Android home screen"></a><br>
      <sub>Tap the status chip to inspect the Live Update without opening the app.</sub>
    </td>
  </tr>
</table>

**Status-bar chips**

<table>
  <thead>
    <tr>
      <th>Platform and countdown</th>
      <th>Carriage and seat</th>
      <th>Time remaining in trip</th>
    </tr>
  </thead>
  <tbody>
    <tr>
      <td align="center" width="33%">
        <a href="screenshots/status-chip-pre-arrival-platform.png"><img src="screenshots/status-chip-pre-arrival-platform.png" width="280" alt="Current pre-boarding status chip showing platform 1 and 42 minutes until the train reaches the boarding station"></a><br>
        <sub>Before boarding: platform and countdown to the train reaching the passenger's origin.</sub>
      </td>
      <td align="center" width="33%">
        <a href="screenshots/status-chip-pre-arrival-seat.png"><img src="screenshots/status-chip-pre-arrival-seat.png" width="280" alt="Live boarding-soon status chip showing C2·14 for fictional carriage 2 and seat 14 as train 133 approaches Vila Nova de Gaia - Devesas"></a><br>
        <sub>As the train approaches the boarding station, carriage and seat replace the countdown.</sub>
      </td>
      <td align="center" width="33%">
        <a href="screenshots/status-chip-in-trip-countdown.png"><img src="screenshots/status-chip-in-trip-countdown.png" width="280" alt="Current in-journey status chip showing 20 minutes remaining to the passenger's destination"></a><br>
        <sub>During the journey: countdown to the destination; carriage and seat remain in the Live Update.</sub>
      </td>
    </tr>
  </tbody>
</table>

### Wear OS walkthrough

![Animated preview of the Wear OS companion walkthrough](screenshots/wear-os-walkthrough.gif)

[Watch the full Wear OS walkthrough (MP4)](screenshots/wear-os-walkthrough.mp4)

Live notifications, boarding details, station progress, and arrival on the watch. This shortened preview uses a sample journey recorded on a Wear OS 7 emulator.

### Wear OS screenshots

<table>
  <tr>
    <th>Tracked journey</th>
    <th>Ready to board</th>
    <th>On board</th>
  </tr>
  <tr>
    <td align="center" width="33%">
      <a href="screenshots/wear-journeys.png"><img src="screenshots/wear-journeys.png" width="220" alt="Watch journey list with train IC 721 from Aveiro to Porto Campanhã"></a><br>
      <sub>Open a journey being tracked on the paired phone.</sub>
    </td>
    <td align="center" width="33%">
      <a href="screenshots/wear-boarding.png"><img src="screenshots/wear-boarding.png" width="220" alt="Watch trip showing the train arriving in 2:06, carriage 10, seat 32, platform 2, and a three-minute delay"></a><br>
      <sub>Train arrival countdown, carriage, and seat take priority before boarding.</sub>
    </td>
    <td align="center" width="33%">
      <a href="screenshots/wear-on-board.png"><img src="screenshots/wear-on-board.png" width="220" alt="Watch trip with the countdown to the destination above carriage 10 and seat 32"></a><br>
      <sub>After boarding, time to the destination stays above the seat details.</sub>
    </td>
  </tr>
  <tr>
    <th>Stations passed</th>
    <th>Calling points</th>
    <th>Arrival alert</th>
  </tr>
  <tr>
    <td align="center" width="33%">
      <a href="screenshots/wear-passed-stations.png"><img src="screenshots/wear-passed-stations.png" width="220" alt="Watch station timeline with green check marks for passed stations, including the boarding station Aveiro"></a><br>
      <sub>Green checks mark stations the train has already passed.</sub>
    </td>
    <td align="center" width="33%">
      <a href="screenshots/wear-calling-points.png"><img src="screenshots/wear-calling-points.png" width="220" alt="Watch calling points highlighting Vila Nova de Gaia as the next stop and Porto Campanhã as the passenger's destination"></a><br>
      <sub>Follow the next stop and see where to leave the train.</sub>
    </td>
    <td align="center" width="33%">
      <a href="screenshots/wear-arrival-notification.png"><img src="screenshots/wear-arrival-notification.png" width="220" alt="Watch arrival notification for train 721 from Aveiro to Porto Campanhã with carriage 10 and seat 32"></a><br>
      <sub>Journey alerts appear on the watch, including arrival at the destination.</sub>
    </td>
  </tr>
</table>

### Wear OS watch-face chips

See the time until the train reaches your boarding station, then your carriage and seat as boarding approaches. These are **edited watch-face examples** using the demo journey; [chip appearance depends on the device and watch face](https://developer.android.com/training/wearables/versions/7/features#live-updates).

<table>
  <tr>
    <th>Arrival countdown</th>
    <th>Carriage and seat</th>
  </tr>
  <tr>
    <td align="center" width="50%">
      <a href="screenshots/wear-status-chip-countdown.png"><img src="screenshots/wear-status-chip-countdown.png" width="300" alt="Edited Wear OS watch-face example with a bottom train chip showing 24:43 until arrival at the boarding station"></a><br>
      <sub>24 minutes and 43 seconds until the train arrives.</sub>
    </td>
    <td align="center" width="50%">
      <a href="screenshots/wear-status-chip-boarding.png"><img src="screenshots/wear-status-chip-boarding.png" width="300" alt="Edited Wear OS watch-face example with a bottom train chip showing carriage C10 and seat 32"></a><br>
      <sub>Near boarding: C10 for carriage 10, followed by seat 32.</sub>
    </td>
  </tr>
</table>

## Install

Requires **Android 11 (API 30) or newer**. Check [Releases](https://github.com/oEscal/my-cp-companion/releases) for a signed APK. If no release is listed, build from source; CI artifacts are development builds.

### Option 1: Add with Obtainium

<a href="https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/oEscal/my-cp-companion"><img src="docs/assets/badge_obtainium.png" alt="Get it on Obtainium" height="72"></a>

### Option 2: Install the APK manually

1. Download `cp-companion.apk` and `SHA256SUMS` from the same release. Compare the APK's SHA-256 with the listed value.
2. Open the APK on Android and allow installation from that browser/file manager when prompted.
3. Grant notifications for visible tracking. SMS inbox, notification access, and exact-alarm access are optional and explained in the Automation tab.

### Install on a Wear OS watch

The optional companion requires **Wear OS 3 or newer**, paired with the Android phone. Download `cp-companion-wear.apk` and `SHA256SUMS` from the same release as the phone app, verify the checksum, and install the watch APK on the watch using ADB over Wi-Fi. The phone APK does not install the watch app automatically. See the [step-by-step watch installation guide](docs/WEAR_OS_INSTALL.md) for pairing, commands, notification setup, and updates.

### Android restricted settings

On Android 13 and newer, Android may block notification access as a restricted setting for some installs. If you see a “Restricted setting” warning, open **Settings > Apps > CP Companion > ⋮ > Allow restricted settings**, then return to the Automation tab and enable notification access. Without notification access, automatic detection of CP ticket messages posted by your default SMS app cannot work. Automatic SMS inbox import is separate and requires SMS permission plus explicit opt-in in the Automation tab. See [Google's restricted-settings instructions](https://support.google.com/android/answer/12623953); allow this setting only if you trust the app.

Install future releases over the existing app to preserve journeys. Updates must use the same signing certificate. Debug and release builds both use `pt.cpcompanion`, so use a separate device or emulator to test a debug build alongside a release. Uninstalling the app deletes its local data. See [privacy and deletion](PRIVACY.md).

### Storage

The phone APK includes the user interface, tracking and sync code, and PDFBox fonts and character maps for offline ticket import. The watch APK is separate. Android's [installed app size](https://developer.android.com/reference/android/app/usage/StorageStats#getAppBytes()) also counts optimized code and any extracted native libraries. Downloaded station and train catalogues count toward app data. They are compressed on the next successful refresh.

## Build

Use JDK 17 (the version used by CI), Python 3.10+, Android SDK Platform 37.2, and Build Tools 37.0.0. Initial dependency downloads require network access. Linux, macOS, and Windows are supported by the committed Gradle wrapper.

```bash
git clone https://github.com/oEscal/my-cp-companion.git
cd my-cp-companion
```

Open the project in Android Studio and install the requested SDK components, or use the SDK command-line tools. Set `ANDROID_HOME` to the SDK directory, or copy `local.properties.example` to `local.properties` and set `sdk.dir`. The local file is ignored and is allowed during development.

On Linux/macOS:

```bash
./build.sh
```

The script runs source checks, unit tests, lint, instrumentation APK compilation, debug assembly, release shrinking, and dependency-notice verification. It does not execute device tests without a connected device and the task below. Release output is unsigned unless all four `CP_RELEASE_*` signing variables are configured.

Debug APK: `app/build/outputs/apk/debug/app-debug.apk`.

```bash
./gradlew :app:connectedDebugAndroidTest
```

CI runs instrumentation tests on Android API 30 and 36 emulators. See [validation evidence](docs/VALIDATION.md) for the distinction between automated tests and the remaining real-device journey checks.

## Contribute and get help

Read [CONTRIBUTING.md](CONTRIBUTING.md) for architecture, checks, and dependency updates. Report bugs in [Issues](https://github.com/oEscal/my-cp-companion/issues), including app/device versions and reproduction steps. Use synthetic journeys and redact screenshots; never post real ticket references, SMS text, passenger details, QR codes, or credentials.

## Privacy and attribution

SMS and notification parsing happen locally. Requests for station/train data go directly to CP, which receives the requested train/station/date and connection metadata. Read the [privacy policy](PRIVACY.md); it and third-party notices are also available offline in the Automation tab.

Third-party licenses are preserved separately from the maintainer-selected project license. See [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md). CP names, marks, and upstream data are not relicensed by this repository.

## Note

This app was built entirely through “vibe coding”: I used AI tools to turn a personal need into something useful as quickly as possible. I tested it for several months, and it has worked for me. It may still have problems or miss updates. Use it at your own risk; I cannot guarantee that it will work correctly or take responsibility for issues that result from its use.
