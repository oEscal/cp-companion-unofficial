Beta pre-release v1.0.1-beta.2 of CP Companion, an unofficial Android companion for train journeys in Portugal.

### Changes since v1.0.1-beta.1

- Import journey details from CP ticket PDFs using the file picker or Android's Open/Share menu, including single and return tickets and journeys without seat reservations.
- Review and edit every journey before saving. Errors appear beside the fields that need correcting, and cancelling discards the entire import.
- Recover unfinished PDF reviews, including edits and the selected journey, after Android stops the app in the background.
- Match SMS and PDF imports to existing journeys to avoid duplicates and preserve tracking preferences.
- Improve encrypted storage reliability when several app components initialize at the same time.

### Install
Requires Android 11 or newer.

- **Obtainium:** [Add CP Companion](https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/oEscal/my-cp-companion)
- **Manual install:** Download `cp-companion.apk` and `SHA256SUMS` from the release assets and verify the APK checksum before installing.

The release also includes the source archive and signing certificate. Install updates over the existing release to preserve saved journeys; updates must use the same signing certificate.

### Please note
CP Companion is unofficial and is not endorsed by CP. Imported journey details are not a valid ticket, so keep your ticket for travel. Live data and automatic background tracking may be delayed or unavailable.
