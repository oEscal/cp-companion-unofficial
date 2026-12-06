Release v1.1.0 of CP Companion, an unofficial Android companion for train journeys in Portugal.

### What's new since v1.0.0

- **New Wear OS companion:** Follow tracked journeys, receive boarding and arrival alerts, and check carriage, seat, and calling points directly on a Wear OS 3+ watch. Available in English and Portuguese; see the watch features and installation instructions below.
- **More reliable live tracking:** Track multiple journeys at once, see route progress across the full journey—including long routes and intermediate boarding stops—and retain the last reported delay briefly when CP omits delay data. Status chips and arrival/departure details are more accurate.
- **Richer train browsing:** Search station boards by train and service date, filter by train type and time range, and choose a service date from a train page. Current and upcoming services are shown by default, with past services still available. Time filters account for delays and can cross midnight; future timetables no longer inherit live data from today's run.
- **Trains and trips you can save:** Star trains and stations for quick access. Save favorite trips with a train and exact origin/destination stations, reuse them on other dates, edit endpoints, and prefill a passenger segment without starting tracking.
- **PDF ticket import:** Import single or return journeys from CP ticket PDFs, review and edit each journey before saving, resume an unfinished review if Android recreates the app, and avoid duplicates with existing SMS imports.
- **Better ticket entry and SMS import:** Search trains and stations while entering a ticket, edit journey times, normalize carriage and seat labels, and avoid duplicate imports. The compact PDF/SMS controls offer inbox scanning or pasting in an SMS options dialog.
- **Interface refinements:** Add scroll-to-top controls to long lists, simplify station and home screens, and improve train-card and action-button contrast.
- **Privacy and reliability fixes:** Process ticket notifications only from the device's default SMS app, improve encrypted-storage reliability, and keep travel details private in tracking notifications.

### Wear OS support

Wear OS 7+ uses native Live Updates, including a watch-face chip with a countdown or boarding details where supported and enabled. Wear OS 3–6 uses ongoing notifications and an Ongoing Activity indicator. Ticket management and tracking controls stay on the paired Android phone.

- **Live journey notifications:** See the train, route, countdown, delay, platform, and progress for each tracked journey. Tap the notification or **Open trip** to open that journey on the watch. Routine updates remain silent; boarding soon, board now, approaching destination, arrival, and cancellation have separate alerts that respect watch notification and vibration settings. Old alerts are not replayed after reconnecting.
- **Boarding details at a glance:** During the phone's boarding-chip window, the Wear OS 7 chip prioritizes carriage and seat, for example **C10 · 32**. The trip screen shows large carriage/seat values with a countdown to the train's arrival at the boarding station. After boarding, it keeps those values visible and counts down to the destination. Available values are shown even when one assignment is missing.
- **Visual trip progress:** Compact train labels such as **IC 620**, colored status badges, and a station timeline distinguish passed, next, future, and skipped stops. The passenger segment is highlighted; platform details appear at its departure and arrival stations.
- **Automatic synchronization:** Updates come from phone tracking, with pull-to-refresh for a manual sync. Active journeys remain readable when disconnected, with a stale-data warning when needed. Completed, cancelled, stopped, and deleted journeys are removed from the watch. Dismissing a watch tracking notification does not stop tracking on the phone.

### Install

Requires Android 11 or newer.

- **Obtainium:** [Add CP Companion](https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/oEscal/my-cp-companion)
- **Manual install:** Download `cp-companion.apk` and `SHA256SUMS` from the release assets and verify the APK checksum before installing.

The release also includes the source archive and signing certificate. Install updates over the existing release to preserve saved journeys; updates must use the same signing certificate.

#### Install the optional watch companion

1. Install `cp-companion.apk` on the Android phone and download `cp-companion-wear.apk` plus `SHA256SUMS` from the **same release**. Verify the watch APK checksum too; both apps must use matching signing certificates.
2. Install the watch APK directly on the paired **Wear OS 3+ watch** using ADB over Wi-Fi. Installing the phone APK alone does not install the watch app. The [watch installation guide](https://github.com/oEscal/my-cp-companion/blob/v1.1.0/docs/WEAR_OS_INSTALL.md) covers developer options, wireless pairing, older watches, and the exact installation commands.
3. Open **CP Companion** on the watch once and allow notifications when requested (Wear OS 4+). On Wear OS 7+, allow Live Update promotion if offered. Start tracking a journey on the phone; the watch synchronizes automatically. Pull down at the top of the watch journey list or trip screen to refresh manually.

### Please note

CP Companion is unofficial and is not endorsed by CP. Imported journey details are not a valid ticket, so keep your ticket for travel. Live data and automatic background tracking may be delayed or unavailable.
