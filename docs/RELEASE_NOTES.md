Beta pre-release v1.0.1-beta.3 of CP Companion, an unofficial Android companion for train journeys in Portugal.

### Changes since v1.0.1-beta.2

- Station boards now show current and upcoming trains by default, using expected times or reported delays and keeping services from the last ten minutes. Select **Show past trains** or an earlier date to view previous services.
- Future train journeys show their timetable without inheriting the current run's live status, delays, or position.
- Simplify station pages by removing the station information card, and remove introductory and Live Update explanations from the home screen.
- Add a floating **Scroll to top** button to the main list screens. It appears after scrolling and returns smoothly to the start of the page.
- Identify train types with consistent card colors while preserving delay, platform, cancellation, and journey-status badges.
- Filter station boards by one or more train types and by a time range selected with Android's clock picker. Time ranges use expected times, include delays, and can cross midnight.
- Choose the service date directly on a train page, including when a timetable is unavailable for the selected date, without changing saved tickets.
- Star trains from search results, station boards, or train pages. Starred trains are saved across app restarts and appear alongside starred stations in search.
- Save favorite trips with a train and specific origin/destination stations, independently of whole-train stars. Reuse them on any date from search, edit their endpoints, and prefill a passenger segment without automatically starting tracking.
- Give train action buttons a contrasting fill and replace the ticket import cards with compact PDF/SMS buttons side by side. The SMS dialog offers inbox scanning and pasting.

### Install
Requires Android 11 or newer.

- **Obtainium:** [Add CP Companion](https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/oEscal/my-cp-companion)
- **Manual install:** Download `cp-companion.apk` and `SHA256SUMS` from the release assets and verify the APK checksum before installing.

The release also includes the source archive and signing certificate. Install updates over the existing release to preserve saved journeys; updates must use the same signing certificate.

### Please note
CP Companion is unofficial and is not endorsed by CP. Imported journey details are not a valid ticket, so keep your ticket for travel. Live data and automatic background tracking may be delayed or unavailable.
