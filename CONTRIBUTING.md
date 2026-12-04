# Contributing

Small bug fixes, documentation improvements, and reproducible reports are welcome. Discuss larger changes in an issue before implementation.

## Development

Follow the build requirements in [README.md](README.md). Android Studio can create `local.properties`; it stays local. Never commit a keystore, API credential, traffic capture, APK, or passenger data.

```bash
python3 tools/validate_source.py
python3 tools/validate_repository.py
python3 -m unittest discover -s tools/tests -v
./build.sh
./gradlew :app:connectedDebugAndroidTest  # running emulator/device required
./gradlew :wear:connectedDebugAndroidTest # Wear OS 7+ emulator/watch required
```

Use `gradlew.bat` and `python` on Windows. `./build.sh --rerun-tasks` forces a fresh validation run. Ordinary edits do not require source-checksum regeneration. The optional `docs/SOURCE_SHA256SUMS.txt` is a delivery snapshot; refresh with `python3 tools/update_source_checksums.py` and check it with `python3 tools/validate_source.py --checksums` when preparing a source delivery.

## Code map

- `network`: CP configuration, HTTP requests, rate limiting, shared requests, and caches.
- `data`: encrypted persistence, Room database, preferences, and repository.
- `domain` and `model`: journey state, normalization, and time-zone logic.
- `sms`: local parsing and import trust boundaries.
- `automation`, `worker`, and `tracking`: scheduling, recovery, foreground service, and completion.
- `ui/feature`: Compose screens; `res/values` and `res/values-pt`: matching translations.
- `wear-shared`: Android-free journey protocol, boarding rule, and watch event/dismissal state tests.
- `app/.../wear` and `wear`: phone Data Layer sender and native Wear OS companion. Both installed APKs must have the same application ID and signing certificate.

Preserve coroutine cancellation, bounded parsing/polling, HTTPS host validation, private notification visibility, and explicit user consent. New user-visible strings need English and Portuguese resources. Add regression tests for behavior changes; real-device scheduling tests are recorded in [DEVICE_TESTING.md](docs/DEVICE_TESTING.md).

## Dependency updates

Versions live in `gradle/libs.versions.toml`; Gradle may select newer transitive versions. Do not assume that the requested Compose version equals the resolved runtime version. Review alpha/beta API changes and the resolved dependency graph.

The build generates the APK's third-party notices from the resolved release runtime. `docs/third-party/dependencies.json` is the reviewed license baseline, not an exact list of current versions: routine version bumps and transitive artifact replacements can use an already-approved license without editing the inventory. The generator checks changed/new artifacts against their published Maven POMs and stops if license metadata is missing or introduces a license not yet approved. Review the dependency's embedded notices and any new license text requirements before adding a new license to the baseline; do not infer a license from the group name.

Run `./gradlew :app:generateThirdPartyNotices` to refresh the generated asset explicitly, or run `./build.sh` for the full local build. The generated notice file lives under `app/build/` and is not committed, avoiding stale generated files and merge conflicts in Dependabot PRs.

For the watch, use `./gradlew :wear:generateThirdPartyNotices`. To verify its generated asset directly, run `python3 tools/generate_notices.py --dependencies wear/build/reports/release-dependencies.tsv --output wear/build/generated/third-party-notices/assets/third-party-notices.txt --check`. The shared JVM library is project code and is excluded from third-party metadata. See [Wear OS testing](docs/WEAR_OS.md) for paired-device scenarios and limits of local validation.

Gradle wrapper updates must include `gradlew`, `gradlew.bat`, the wrapper JAR, properties, and the official distribution SHA-256. CI validates the wrapper JAR and requires immutable action commit pins.

## Pull requests and reports

Explain the concrete problem, resulting behavior, and validation. Use invented ticket references and journey fixtures. Do not attach raw inbox exports or unrestricted logcat captures. Run `tools/scan_secrets.sh` before publication; Linux x86_64 can bootstrap the pinned scanner, while other systems need Gitleaks installed. Fetch all branches/tags first for a complete local history scan.

The maintainer-selected project license governs contributions. Confirm you have the right to contribute code and assets; third-party material needs its original license and attribution. CP branding and data require separate consideration.
