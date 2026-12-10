# Dependencies

Every library the app or its build uses, with its licence as read from the library's own repository.
The app is GPL-3.0, so everything that **ships** in the APK must be GPL-3.0-compatible (Apache-2.0, MIT, BSD, LGPL, GPL-3.0) and must not pull in Google Play services, Firebase or other closed code.

Status: **planned** = licence checked, not yet in the build. **in build** = added to Gradle.
The Licensee plugin checks the full dependency tree on every build, so transitive libraries not listed here still get checked.

## Shipped in the app

| Library | Purpose | Licence | Checked in | Status |
| --- | --- | --- | --- | --- |
| Kotlin standard library 2.4.21 | Language | Apache-2.0 | [JetBrains/kotlin license/LICENSE.txt](https://github.com/JetBrains/kotlin/blob/master/license/LICENSE.txt) | in build |
| kotlinx.coroutines 1.11.0 (core, android) | Async, flows | Apache-2.0 | [Kotlin/kotlinx.coroutines](https://github.com/Kotlin/kotlinx.coroutines/blob/master/LICENSE.txt) | in build |
| AndroidX: Compose BOM 2026.11.01 (UI 1.13.0, Material 3 1.5.0), Activity Compose 1.13.0, Core KTX 1.19.1, Lifecycle 2.11.1 (incl. runtime-compose, viewmodel-compose) | UI | Apache-2.0 | [androidx/androidx LICENSE.txt](https://github.com/androidx/androidx/blob/androidx-main/LICENSE.txt) | in build |
| AndroidX Room 2.8.5 (runtime; compiler via KSP at build time) | Database | Apache-2.0 | [androidx/androidx LICENSE.txt](https://github.com/androidx/androidx/blob/androidx-main/LICENSE.txt) | in build |
| AndroidX DataStore Preferences 1.3.0 (stable, release page checked 2026-11-24) | Settings | Apache-2.0 | [androidx/androidx LICENSE.txt](https://github.com/androidx/androidx/blob/androidx-main/LICENSE.txt) | in build |
| ↳ kotlinx-serialization-core 1.7.3, atomicfu 0.28.0, JetBrains annotations 23.0.0, JSpecify 1.0.0, Guava `listenablefuture` 1.0 | Pulled in by AndroidX and coroutines | Apache-2.0 | Licensee report (POM licence) | in build |
| ↳ `datastore-preferences-external-protobuf` 1.3.0 | A copy of Protocol Buffers inside DataStore | **BSD-3-Clause** (GPL-3.0-compatible; Licensee allow-list) | Licensee report (POM licence), audit 2026-11-27 | in build |
| MapLibre Native Android, OpenGL variant (`org.maplibre.gl:android-sdk-opengl`) 13.7.1 | Map rendering | BSD-2-Clause | [maplibre/maplibre-native](https://github.com/maplibre/maplibre-native/blob/main/LICENSE.md) | in build |
| ↳ MapLibre GeoJSON / Turf (`android-sdk-geojson`, `android-sdk-turf`) 6.0.1 | Pulled in by MapLibre | MIT (repository `LICENSE`); the published POM says Apache-2.0. Both are GPL-3.0-compatible | [maplibre/maplibre-java](https://github.com/maplibre/maplibre-java/blob/main/LICENSE) | in build |
| ↳ MapLibre gestures (`maplibre-android-gestures`) 0.0.4 | Pulled in by MapLibre | BSD-2-Clause | [maplibre/maplibre-gestures-android](https://github.com/maplibre/maplibre-gestures-android/blob/main/LICENSE.md) | in build |
| OkHttp 4.12.1 (+ Okio), also declared directly | Tile downloads; the app sets its own User-Agent on MapLibre's client | Apache-2.0 | [square/okhttp](https://github.com/square/okhttp) (GitHub now redirects to `lysine-dev/okhttp`) | in build |
| ↳ Timber 5.0.1 | Pulled in by MapLibre (logging) | Apache-2.0 | [JakeWharton/timber](https://github.com/JakeWharton/timber/blob/trunk/LICENSE.txt) | in build |
| ↳ Gson 2.10.1 | Pulled in by MapLibre GeoJSON | Apache-2.0 | [google/gson](https://github.com/google/gson/blob/main/LICENSE) | in build |

Gson and Guava's `listenablefuture` are published by Google but are standalone open-source libraries; they are not part of Google Play services.

The full list of shipped libraries is in `app/build/reports/licensee/androidRelease/validation.txt` after `./gradlew build`.

**Licence audit (27 Nov 2026):** the release build ships 141 artifacts: 138 Apache-2.0, 2 BSD-2-Clause (MapLibre Native, MapLibre gestures), 1 BSD-3-Clause (Protocol Buffers in DataStore). No unknown licences, no Play services or Firebase. Every artifact belongs to a row above (the AndroidX row covers all `androidx.*` groups). The About screen lists the same groups.

## Build and test only (never shipped)

| Library | Purpose | Licence | Checked in | Status |
| --- | --- | --- | --- | --- |
| GitHub Actions (CI only, pinned to commit SHAs): `actions/checkout` v7.0.1, `actions/setup-java` v6.3.0, `actions/upload-artifact` v7.0.2 | CI build | MIT | [actions/checkout](https://github.com/actions/checkout), [actions/setup-java](https://github.com/actions/setup-java), [actions/upload-artifact](https://github.com/actions/upload-artifact) | in CI |
| Gradle 9.9.2 (wrapper) | Build tool | Apache-2.0 | [gradle/gradle](https://github.com/gradle/gradle/blob/master/LICENSE) | in build |
| Android Gradle Plugin 9.5.2 | Android build | Apache-2.0 | Google Maven POM `com.android.tools.build:gradle:9.5.2` | in build |
| Kotlin Gradle plugin and Compose compiler plugin 2.4.21 | Kotlin/Compose compilation | Apache-2.0 | [JetBrains/kotlin](https://github.com/JetBrains/kotlin/blob/master/license/LICENSE.txt) | in build |
| Licensee (`app.cash.licensee`) 1.14.1 | Fails the build on non-allowed licences | Apache-2.0 | [cashapp/licensee](https://github.com/cashapp/licensee/blob/trunk/LICENSE.txt) | in build |
| JUnit 4.13.2 | Unit and instrumented tests | **EPL-1.0** | [junit-team/junit4](https://github.com/junit-team/junit4/blob/main/LICENSE-junit.txt) | in build (test only; never shipped, so EPL-1.0 is fine) |
| Turbine | Testing flows | Apache-2.0 | [cashapp/turbine](https://github.com/cashapp/turbine/blob/trunk/LICENSE.txt) | planned |
| kotlinx-coroutines-test 1.11.0 | Testing coroutines | Apache-2.0 | [Kotlin/kotlinx.coroutines](https://github.com/Kotlin/kotlinx.coroutines/blob/master/LICENSE.txt) | in build |
| Robolectric 4.18.1 | Room tests on the JVM (also in CI) | MIT | [robolectric/robolectric](https://github.com/robolectric/robolectric/blob/master/LICENSE) | in build (test only) |
| AndroidX Test core 1.7.0, Room testing 2.8.5 | Test helpers | Apache-2.0 | [androidx/androidx](https://github.com/androidx/androidx/blob/androidx-main/LICENSE.txt) | in build (test only) |
| KSP 2.3.14 (`com.google.devtools.ksp`) | Runs Room's annotation processor at build time | Apache-2.0 | [google/ksp](https://github.com/google/ksp/blob/main/LICENSE) | in build (build only) |
| Room Gradle plugin 2.8.5 (`androidx.room`) | Exports the database schema | Apache-2.0 | [androidx/androidx](https://github.com/androidx/androidx/blob/androidx-main/LICENSE.txt) | in build (build only) |
| AndroidX Test (ext-junit 1.3.0, runner 1.7.0, rules 1.7.0), Compose UI test 1.13.0 | Instrumented and UI tests | Apache-2.0 | [androidx/androidx](https://github.com/androidx/androidx/blob/androidx-main/LICENSE.txt) | in build |

## Not used

- Vico (charts, Apache-2.0): replaced by small Compose `Canvas` charts in the app; one library fewer to ship and audit.

- `gradle/actions` (setup-gradle) for CI: mostly MIT, but its default "Enhanced Caching" is a proprietary component (`gradle-actions-caching`). CI uses `setup-java`'s Gradle cache and checks the wrapper JAR checksum itself.

- Koin: plain constructor injection is enough at this size and needs no library.
- Google Play services, Firebase, Fused Location Provider, Wear OS Data Layer: closed source, not allowed in this project (and not accepted by F-Droid).
