# Contributing

Issues are welcome; please open one before starting a pull request. Please report security problems privately, as described in [SECURITY.md](SECURITY.md).

## Requirements

JDK 21, Android SDK platform 37.1 (compileSdk), build tools 36.0.0. minSdk 26 (Android 8.0), targetSdk 36 (Android 16).

## Modules

See [Architecture](README.md#architecture) for how the modules work together.

| Module | Contents |
| --- | --- |
| `:core` | Pure Kotlin, no Android imports: recording engine, filtering, run analysis, statistics, records, gamification and coach rules, GPX |
| `:data` | Room database, migrations and exported schemas (`data/schemas/`), repositories, backup |
| `:tracking` | The foreground service, GPS, Bluetooth heart rate, step counter, beeps and vibration |
| `:app` | Compose screens, ViewModels, MapLibre, settings |

## Build and test

`./gradlew build` must pass before every commit that changes code.

```bash
./gradlew build    # compile, Android Lint, licence check (Licensee) and all unit tests
./gradlew test     # unit tests only
```

Prefer JVM tests in `:core` for logic. Long recordings are tested on a virtual clock (`TrackingServiceTest`, Robolectric) rather than in real time.

## Dependency verification

Gradle checks the SHA-256 checksum of every downloaded dependency and plugin against `gradle/verification-metadata.xml`, so a changed artifact fails the build. After adding or updating a dependency, refresh the file and review the diff before committing it:

```bash
./gradlew --write-verification-metadata sha256 help build assembleAndroidTest
```

## Emulator tools

`tools/emu` runs every device command against the emulator (`emulator-5554`) only, never against a connected phone. It needs `emulator` and `adb` on `PATH` and access to `/dev/kvm`. Any AVD works; an AOSP image without Google APIs shows the app as F-Droid users get it.

```bash
tools/emu start [avd]                  # boot headless and wait (default AVD name: Pixel_API36)
tools/emu gradle installDebug
tools/emu gradle connectedAndroidTest  # instrumented tests; expects a fresh install, uninstalls the app afterwards
tools/emu adb emu geo fix <longitude> <latitude>                    # one fake GPS position (longitude first)
tools/emu replay tools/gpx/synthetic-loop-2km.gpx 1                 # replay a GPX track at one point per second
tools/emu seed-run tools/gpx/synthetic-intervals-5km.gpx "Intervals"  # store a GPX file as a finished run
tools/emu seed-many 500                # generate 500 runs for history and statistics
tools/emu stop
```

The seed scripts need a debug build and refuse to run unless `ANDROID_SERIAL` names an emulator.

## Rules for changes

- No Google Play services, Firebase, Fused Location Provider or other closed-source code; location comes from `LocationManager`'s GPS provider. The build fails if a Play services or Firebase artifact appears.
- The app is GPL-3.0: every shipped dependency and asset must have a GPL-3.0-compatible licence. Add it to [DEPENDENCIES.md](DEPENDENCIES.md) or [ASSETS.md](ASSETS.md) with its licence before using it; Licensee checks every build against an allow-list.
- Never request `ACCESS_BACKGROUND_LOCATION`: runs are recorded by a foreground service started from the visible app.
- Never use destructive Room migrations. After changing an entity, bump the database version, add a migration and a `MigrationTest` case, and commit the new schema JSON from `data/schemas/`.
- Gamification and coaching follow the design decisions in [How this was built](README.md#how-this-was-built): nothing needs the screen mid-run, safety beats the game, and the app works fully without the coach.
