# Install the Wear OS companion

CP Companion v1.1.0 adds a watch app for **Wear OS 3 or newer**, paired with an **Android 11+ phone**. Install an APK on each device: the phone manages tickets and tracking, while the watch shows active journeys and alerts. Google Play services must be available on both devices.

## 1. Download the matching apps

From the same v1.1.0 or newer [GitHub release](https://github.com/oEscal/my-cp-companion/releases), download:

- `cp-companion.apk` for the phone.
- `cp-companion-wear.apk` for the watch.
- `SHA256SUMS` to verify both APK downloads.

Install the phone APK using the [phone installation instructions](../README.md#install). Installing it, including through Obtainium, does not automatically install the watch APK. Phone and watch must use matching signing certificates, as required by the [Wear OS Data Layer](https://developer.android.com/training/wearables/data/overview); use the release APK pair rather than mixing release and development builds.

## 2. Prepare a computer and the watch

Download and extract Google's [SDK Platform-Tools](https://developer.android.com/tools/releases/platform-tools) for your computer; Android Studio is not required. Add its `platform-tools` directory to your `PATH` so the commands below can use `adb`. Keep the watch APK in your terminal's current directory, or use its full path in the install command.

Connect the computer and watch to the same Wi-Fi network. On the watch, enable **Developer options**: on Pixel Watch, open **Settings > System > About > Versions** and tap **Build number** seven times; on Galaxy Watch, use **Settings > About watch > Software information** and tap **Software version** repeatedly until developer mode is enabled. Menu names vary by manufacturer. See [Google's developer-options instructions](https://developer.android.com/studio/debug/dev-options) and [Samsung's watch setup guide](https://developer.samsung.com/sdp/blog/en/2023/11/14/connecting-galaxy-watch-to-watch-face-studio-over-wi-fi).

Open **Developer options** and enable **ADB debugging**. Use the connection method offered by your watch below.

## 3. Connect over Wi-Fi

### Watches with Wireless debugging and a pairing code

Enable **Wireless debugging**, choose **Pair new device**, then run:

```text
adb pair WATCH_IP:PAIRING_PORT
```

Replace the placeholders with the pairing address shown on the watch, then enter its pairing code when prompted. Return to the main **Wireless debugging** screen and use its connection address:

```text
adb connect WATCH_IP:CONNECTION_PORT
```

The pairing and connection ports are usually different. Use the connection port for installation. These steps follow [Google's Wi-Fi debugging guide](https://developer.android.com/training/wearables/get-started/debug-wifi).

### Older watches with Debug over Wi-Fi

If the watch offers **Debug over Wi-Fi** without a pairing-code screen, enable it and run `adb connect WATCH_IP:CONNECTION_PORT` using the address it displays. Approve the debugging prompt on the watch. This is the [older direct connection method](https://developer.samsung.com/health/sensor/guide/device-settings.html); skip `adb pair`.

## 4. Install the watch APK

Check that the watch is listed with status `device`, then install:

```text
adb devices
adb -s WATCH_IP:CONNECTION_PORT install -r cp-companion-wear.apk
```

Replace the address with the watch's connection address from step 3. The explicit `-s` selects the watch if your phone or an emulator is also connected. Wait for `Success`, then open **CP Companion** from the watch's app launcher. For more about these commands, see the [ADB guide](https://developer.android.com/tools/adb).

Turn off **Wireless debugging / Debug over Wi-Fi** and **ADB debugging** when finished. Normal phone-to-watch synchronization does not need debugging enabled.

## 5. Enable notifications and start tracking

1. Open CP Companion on the watch once. Allow notifications when requested on **Wear OS 4+**; older watches do not show this permission prompt.
2. Keep the tracking and **Journey alerts** notification channels enabled in watch settings. Allow vibration for Journey alerts if you want boarding and arrival vibrations; Do Not Disturb and other watch settings still apply. Routine tracking updates are silent.
3. On **Wear OS 7+**, allow Live Update promotion if offered. Its appearance on the watch face depends on watch settings and manufacturer support. Wear OS 3–6 uses ongoing notifications and an Ongoing Activity indicator; carriage and seat remain available in the notification and trip screen.
4. Start tracking a journey on the phone. Automatic tracking normally begins one hour before departure; a saved ticket alone does not appear on the watch until tracking starts. The watch receives updates automatically. Pull down at the top of its journey list or trip screen to request a refresh.

Tap a tracking notification or **Open trip** to see its journey on the watch. During boarding, check the large carriage and seat values and train-arrival countdown; after boarding, the countdown switches to destination arrival. Completed, cancelled, stopped, and deleted journeys disappear from the watch. Ticket editing and tracking controls remain on the phone.

## Updates and troubleshooting

For updates, download both APKs from the new release, update the phone, reconnect the watch, and repeat the watch installation command with `-r`. This [reinstalls while preserving app data](https://developer.android.com/tools/adb). Use the same signing certificate as the installed release. If Android reports a signature mismatch, obtain a matching build; uninstalling the phone app deletes its locally saved journeys.

- **Cannot connect:** Keep the watch awake and recheck its current IP address and connection port. Both devices must share a network that permits communication between them; guest Wi-Fi can block it. Restart wireless debugging and reconnect if necessary.
- **No journeys:** Confirm the phone is actively tracking, both devices are paired and connected, and both APKs came from the same release. Open the watch app and pull down to refresh. Finished journeys are intentionally removed.
- **No notification or vibration:** Check app notification permission, both notification channels, Journey alerts vibration, and Do Not Disturb on the watch. If Live Update promotion is disabled, use the regular notification or open the app.
- **Stale-data warning:** The watch has no fresh tracking result. Reconnect it to the phone and check phone tracking and internet access; pull-to-refresh requests synchronization but cannot restore unavailable CP data.

For implementation details and validation limits, see [Wear OS companion](WEAR_OS.md).
