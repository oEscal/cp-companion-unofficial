# Third-party notices

The project license does not replace upstream licenses. Release runtime components and their declared licenses are recorded in [the reviewed dependency inventory](docs/third-party/dependencies.json). It includes transitive dependencies and is checked against Gradle's actual resolved artifacts.

The APK bundles complete generated notices at build time, available offline in the Automation tab > Third-party software notices. Gradle generates the asset under `app/build/generated/third-party-notices/assets/third-party-notices.txt` from the resolved release runtime. It contains Maven license declarations, embedded copyright/license/NOTICE files (including notices inside AAR class JARs), the Apache-2.0 text, the protobuf BSD notice, and the MPL-2.0 text for OkHttp's bundled Public Suffix List data. Original resource license metadata is also retained during Android packaging.

The Wear OS APK has its own generated notices under `wear/build/generated/third-party-notices/assets/third-party-notices.txt`, available from the watch app's Third-party software notices button. Both APKs include Google Play services Wearable and its runtime dependencies, whose published POMs declare the [Android Software Development Kit License](https://developer.android.com/studio/terms.html). These Google SDK components retain their original terms and are not relicensed under the project license. Wear UI and phone-interaction libraries retain their published AndroidX licenses. Each notice asset is generated from that module's resolved runtime, rather than assuming that the phone and watch have identical dependencies.

The Gradle wrapper scripts and JAR are licensed under Apache-2.0; see [Gradle's license](https://github.com/gradle/gradle/blob/master/LICENSE) and the [included Apache license text](docs/third-party/Apache-2.0.txt).

The Obtainium badge in the README is copied from [ImranR98/Obtainium](https://github.com/ImranR98/Obtainium), which is licensed under GPL-3.0. The original [badge asset](https://github.com/ImranR98/Obtainium/blob/main/assets/graphics/badge_obtainium.png) is stored at `docs/assets/badge_obtainium.png`.

App vector drawables are stored in `app/src/main/res/drawable`. No CP website imagery is bundled. Asset authorship/rights should be confirmed by the maintainer before release; absence of an external logo file is not proof of ownership. CP names, logos, trademarks, and upstream timetable content are not relicensed here.

To refresh notices after a dependency change, follow [CONTRIBUTING.md](CONTRIBUTING.md). The generator accepts only license declarations already in the reviewed baseline; a missing license declaration or a newly encountered license still fails the build for human review.
