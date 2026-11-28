Beta pre-release v1.0.1-beta.1 of CP Companion, an unofficial Android companion for train journeys in Portugal.

### Changes
- Fix the Android 16 live notification progress tracker so the initial and final stations are anchored at the start and end of the line with station icons, restoring the moving train/seat tracker icon across the full route.
- Position intermediate stops by cumulative route distance (falling back to timetable duration) and distribute up to four intermediate markers across the full line on long routes instead of truncating after the middle.
- Track the approaching train leg from the train's starting station to your boarding station while waiting to board at an intermediate stop.

### Install
Requires Android 11 or newer.

- **Obtainium:** [Add CP Companion](https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/oEscal/my-cp-companion)
- **Manual install:** Download `cp-companion.apk` and `SHA256SUMS` from the release assets and verify the APK checksum before installing.

The release also includes the source archive and signing certificate. Install updates over the existing release to preserve saved journeys; updates must use the same signing certificate.

### Please note
CP Companion is unofficial and is not endorsed by CP. Imported journey details are not a valid ticket, so keep your ticket for travel. Live data and automatic background tracking may be delayed or unavailable.
