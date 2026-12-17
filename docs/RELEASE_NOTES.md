CP Companion v1.1.1 improves live tracking on Android and Wear OS when train updates from CP are delayed or unavailable.

### What changed since v1.1.0

- **Wear OS** now shows “Waiting for phone update” when the watch misses an update and “Live data unavailable” when the phone cannot reach CP. The watch requests missed updates automatically. While the phone retries, the train or seat can stay visible and the countdown pauses until fresh data arrives.
- **Live tracking** checks for updates every 10 seconds near boarding and arrival and every 30 seconds otherwise. Closing a trip screen no longer interrupts tracking for the same train.
- **Automatic timeouts** prevent unnecessary overnight checks. During outages, the phone gradually spaces retries up to two minutes apart and respects longer waits requested by CP. Tracking stops after 20 continuous minutes without live data. If updates continue but CP cannot confirm arrival, tracking normally stops one hour after the scheduled or expected arrival, whichever is later. Neither timeout triggers an arrival alert.
- **Saved tickets** keep your latest edits. A delayed validation result can no longer undo a change or restore a deleted ticket.
- **Offline station and train lists** are compressed on the next successful refresh. You can still browse your existing lists offline after updating.

### Install or update

#### Phone (Android 11 or newer)

[Add CP Companion to Obtainium](https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/oEscal/cp-companion-unofficial) or download `cp-companion.apk` and `SHA256SUMS` from the release assets. For a manual installation, verify the APK checksum first. Install over your existing release to keep saved journeys.

#### Optional watch companion (Wear OS 3 or newer)

Use the phone and watch APKs from the same release. Installing the phone app does not install or update the watch app.

1. Download `cp-companion-wear.apk` and verify its checksum against `SHA256SUMS`. Both APKs must use the same signing certificate.
2. Follow the [watch installation guide](https://github.com/oEscal/cp-companion-unofficial/blob/v1.1.1/docs/WEAR_OS_INSTALL.md) to connect over Wi-Fi and install or update the watch app using ADB.
3. Open CP Companion on the watch and allow notifications if prompted. On Wear OS 7+, allow Live Updates if offered. Start tracking on the phone to see the journey on the watch.

The release also includes the source archive and signing certificate details for both APKs.

### Please note

CP Companion is an unofficial app for train journeys in Portugal and is not endorsed by CP. Keep your original ticket for travel. Imported journey details are not a valid ticket. Live data and background tracking may be delayed or unavailable.
