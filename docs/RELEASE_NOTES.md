Release v1.1.0 of CP Companion, an unofficial Android companion for train journeys in Portugal.

### What's new since v1.0.0

- **Wear OS 3+ companion:** Follow live tracking on the watch, receive journey alerts, see large carriage/seat values during the phone's boarding-chip window, and open the corresponding trip with train information and calling points. Wear OS 7+ retains native Live Updates; older watches use ongoing notifications and an Ongoing Activity indicator. Phone and watch require matching signing certificates.
- **More reliable live tracking:** Track multiple journeys at once, see route progress across the full journey—including long routes and intermediate boarding stops—and retain the last reported delay briefly when CP omits delay data. Status chips and arrival/departure details are more accurate.
- **Richer train browsing:** Search station boards by train and service date, filter by train type and time range, and choose a service date from a train page. Current and upcoming services are shown by default, with past services still available. Time filters account for delays and can cross midnight; future timetables no longer inherit live data from today's run.
- **Trains and trips you can save:** Star trains and stations for quick access. Save favorite trips with a train and exact origin/destination stations, reuse them on other dates, edit endpoints, and prefill a passenger segment without starting tracking.
- **PDF ticket import:** Import single or return journeys from CP ticket PDFs, review and edit each journey before saving, resume an unfinished review if Android recreates the app, and avoid duplicates with existing SMS imports.
- **Better ticket entry and SMS import:** Search trains and stations while entering a ticket, edit journey times, normalize carriage and seat labels, and avoid duplicate imports. The compact PDF/SMS controls offer inbox scanning or pasting in an SMS options dialog.
- **Interface refinements:** Add scroll-to-top controls to long lists, simplify station and home screens, and improve train-card and action-button contrast.
- **Privacy and reliability fixes:** Process ticket notifications only from the device's default SMS app, improve encrypted-storage reliability, and keep travel details private in tracking notifications.

### Install

Requires Android 11 or newer.

- **Obtainium:** [Add CP Companion](https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/oEscal/my-cp-companion)
- **Manual install:** Download `cp-companion.apk` and `SHA256SUMS` from the release assets and verify the APK checksum before installing.
- **Optional watch companion:** Install `cp-companion-wear.apk` on a paired Wear OS 3+ watch, open it once, and allow notifications if requested. Tracking and ticket management remain on the phone.

The release also includes the source archive and signing certificate. Install updates over the existing release to preserve saved journeys; updates must use the same signing certificate.

### Please note

CP Companion is unofficial and is not endorsed by CP. Imported journey details are not a valid ticket, so keep your ticket for travel. Live data and automatic background tracking may be delayed or unavailable.
