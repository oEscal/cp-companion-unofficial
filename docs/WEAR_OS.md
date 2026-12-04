# Wear OS companion

The `wear` APK requires Wear OS 7 (API 37) or newer. It is a read-only companion to the Android phone app: imports, scheduling, CP requests, and tracking controls stay on the phone. The watch uses Compose for Wear OS Material 3 and creates local Live Update notifications from synchronized state. It does not depend on phone-notification bridging for ongoing tracking.

## Setup and artifacts

Install the phone APK and watch APK on their respective paired devices. Both use `pt.cpcompanion` and must have the same signing certificate. Open the watch app once and grant notification permission. Keep the tracking notification channel enabled; enable Live Update promotion in watch settings for promoted surfaces. The app syncs when opened and once per minute while visible; pull down at the top of the journey list or trip screen to request an extra sync. Google Play services must be available on both devices.

`./build.sh` runs phone/shared/watch tests, lint, and debug/release builds. Debug outputs are `app/build/outputs/apk/debug/app-debug.apk` and `wear/build/outputs/apk/debug/wear-debug.apk`. The Wear build reads its version code/name from the phone Gradle file. CI exposes `wear-os-build-and-reports` separately from `android-build-and-reports`. `tools/build_release.sh` produces `dist/cp-companion-wear.apk`, verifies both APKs against `CP_RELEASE_CERT_SHA256`, and includes both signing reports in release staging. Unsigned local release builds do not prove release signing. Publication is separate from local builds.

## Behavior

- One local Live Update per tracked ticket, with route, train, event countdown, delay, platform, and progress. Countdown timing is managed by Android. The notification and its Open trip action target that ticket's watch screen, including cold starts and new intents while another trip is open.
- Carriage/seat emphasis follows the shared phone chip predicate: `BOARDING_SOON`, or `ON_BOARD` within the inclusive three-minute window on either side of effective origin departure. Arrival at an intermediate boarding station is distinct from departure. This follows logical boarding state even if the phone's System UI hides its chip.
- Large carriage/seat values appear at the top of the watch trip view. Missing fields are labeled Not provided. The visible trip reevaluates the time window locally and scrolls to the top when boarding emphasis changes.
- Trip screens use colored platform/delay badges, a progress rail, and a connected station timeline. Passed stations have green checkmarks, the next station has a blue ring, future stations have hollow markers, and suppressed stations have red crosses. The passenger segment has a highlighted background. Accessibility labels retain the station states. Times appear once when unchanged; revised times appear below struck-through scheduled values. Swipe back using the watch's system gesture; there are no in-app back or sync buttons.
- Boarding soon, board now, approaching destination, arrival, and cancellation produce event notifications on a separate vibrating channel. Routine updates are silent. Persisted event IDs prevent repeated alerts; initial cache hydration and stale events do not vibrate. Normal notification and Do Not Disturb settings apply.
- Swiping away a live notification records dismissal for its tracking session, without a phone stop command. Later updates do not restore it. **Show live notification** in the trip restores it explicitly; a genuinely new tracking session can notify again.
- Data becomes stale when the phone reports it or after two minutes without a fresh CP result. Cached details remain readable with a compact live-data-unavailable warning; the screen does not show update-age text. A platform notification timeout removes a fresh countdown at that deadline; a one-time WorkManager task can replace it with a stale-data notification. Android may defer that worker, but the cached screen always computes staleness locally.
- Completion, cancellation, stopping, and ticket deletion end the active Live Update. Finished trip details remain cached; deletion tombstones remove the journey after delivery, including across disconnection. An unavailable notification link shows a friendly message.
- Only journey notifications suppress their bridged phone copies, and only after native notification setup is available. Imports and unrelated phone notifications retain their normal bridging behavior. No dismissal IDs link watch swipes to the phone's stop-on-dismiss behavior.

## Synchronization and privacy

`wear-shared` holds the versioned payload and presentation/state rules. The phone adapts `TrackingSnapshot` and the existing tracking loop's `TrainTrip`; there is no second CP polling loop. Each ticket has one Data Item with an ordered revision, a tracking-session identity, current lifecycle, journey details, and the latest event. Meaningful changes are published immediately; freshness-only publications are limited to once per minute. Larger calling-point payloads use Data Layer Assets. Invalid paths, unsupported schemas, oversized payloads, and older revisions are ignored.

The sender checks for an installed watch capability before publishing journey details. Data Items persist through disconnections; watch startup hydrates existing Data Items and requests a resync. Phone/watch private synchronization caches are Keystore-encrypted and excluded from Android backup. Google Play services manages the transport and its own Data Items; it may route data through Google's cloud. See [the privacy policy](../PRIVACY.md).

## Validation checklist

Run `./gradlew :wear-shared:test :app:testDebugUnitTest :wear:testDebugUnitTest :wear:lintDebug :wear:assembleDebugAndroidTest` for local checks. Run `./gradlew :wear:connectedDebugAndroidTest` against a Wear OS 7 emulator/watch for native notification, encryption, route, large-seat UI, station timeline, pull-to-refresh, and system swipe-back tests. Automated fixtures contain invented journeys; tests do not require live CP requests.

Use paired Wear OS 7 **small round** and **large round** emulator profiles for the following integration checks, then repeat notification presentation and vibration on a physical watch:

1. Start two journeys on the phone, let the watch app leave the foreground, and verify separate live notifications and correct trip navigation from each.
2. Cross into boarding at an intermediate station, wait during its dwell, change the delay/ETD, and cross the inclusive departure ±3-minute boundaries. Verify chip/watch parity, missing fields, two-digit carriage numbers, long seat labels, and English/Portuguese layouts at larger font scales.
3. Check every event phase and routine updates. Reconnect, restart both processes, and reopen the trip; old events must not vibrate again.
4. Disconnect for more than two minutes. Verify the countdown expires, cached details say they are stale, and reconnect replaces them with current data.
5. Dismiss on the watch and continue phone tracking. Reconnect/restart: the watch notification stays hidden until explicitly restored or a new tracking session starts.
6. Complete, cancel, stop, and delete journeys, including while disconnected. Verify only the affected notification/cache changes and deleted data cannot be restored by an older revision.
7. Deny/revoke notifications, block the tracking or alert channel, disable promotion, and enable Do Not Disturb. Verify graceful behavior and unchanged phone tracking.
8. Verify a fresh watch installation, existing phone tracking, a late resync, and unrelated bridged notifications. Test matching debug certificates and matching release certificates separately.
9. Pull down at the top of the home/trip screen: one sync with a temporary progress indicator. A short pull, ordinary scrolling, and a pull during an existing sync must not trigger extra requests. Swipe back from a trip and from notices. Leave the app visible for a minute and reopen it from the background to check automatic resync.
10. Inspect the connected station rail before boarding, midway, and at arrival, including skipped stops and duplicate station names. Verify green checks for passed stations, the next-stop ring, passenger segment emphasis, accessibility descriptions, revised times, and no update-age text.

Passing JVM/build checks is not evidence that paired delivery, background behavior, OEM promotion, vibration, or physical-watch rendering passed. Record the device model, Wear OS version, and results when running this checklist.

### UI verification — 2026-12-04

On a Pixel Watch 5 running API 37 (480 × 480), all 13 instrumentation tests passed using a temporary, separately installed debug package with sample journeys. This covered pull-to-refresh, short pulls, scrolling without refreshing, duplicate refresh suppression, system swipe-back, boarding layout, station accessibility, notification construction, routing, and encrypted cache recovery. Boarding, journey-list, and timeline screenshots were inspected and saved under `wear/build/reports/ui-verification/`. The temporary package was removed; the installed release app was not replaced. This run did not verify live paired transport, background delivery, vibration, Portuguese rendering, or a small round device.
