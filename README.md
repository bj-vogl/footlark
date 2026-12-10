# Footlark

**An open-source Android running tracker that records runs live from the phone's GPS, shows each route on an OpenStreetMap-based map, and runs entirely without Google services.**

[![Build](https://github.com/bj-vogl/footlark/actions/workflows/build.yml/badge.svg)](https://github.com/bj-vogl/footlark/actions/workflows/build.yml)
[![Licence: GPL-3.0](https://img.shields.io/badge/licence-GPL--3.0-blue.svg)](LICENSE)

<p>
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/7.png" width="19%" alt="Start screen: this week's distance, the last run, Plan my run and Start run">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/1.png" width="19%" alt="Run screen while recording: live map, time, distance, pace, heart rate and cadence">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/2.png" width="19%" alt="Run summary: route coloured by pace, figures with arrows, steps and heart rate">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/3.png" width="19%" alt="Run summary charts: pace, cadence and heart rate over distance, time in zones">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/6.png" width="19%" alt="Statistics in dark mode: totals per week, month and year, weekly distance chart">
</p>

<sub>Screenshots from the Android Emulator: sample runs generated along real paths, heart rate and steps from simulated sensors.</sub>

> **Status:** in active development, no release yet. Features are built milestone by milestone, tested in the Android Emulator, then checked on a real phone.

## Highlights

- **Eyes-free during a run.** Everything is chosen before the start ("Plan my run"); while running, the app talks only through generated beeps and vibration patterns (km signals, walk-run switches, heart-rate zone hint, GPS lost and back). The screen never has to be touched mid-run.
- **No Google Play services, anywhere.** GPS comes straight from Android's `LocationManager`, maps from MapLibre and OpenFreeMap. The Gradle build fails if any Play services or Firebase artifact shows up, even transitively.
- **Background recording done the Android 14+ way.** A foreground service of type `location` (plus `connectedDevice` for heart-rate sensors), started only from the visible app, so the app never asks for "Allow all the time" location. Points are buffered and written in batches; a run survives process death and can be resumed.
- **A testable recording engine.** Track filtering (accuracy limit, physically impossible jumps, a GPS-settling start phase), optional auto-pause, pause segments and distance/pace live in a pure-Kotlin module with no Android imports, and the real service is tested on a virtual clock.
- **Bluetooth heart rate from scratch.** A small client for the standard Bluetooth LE Heart Rate service (8/16-bit values, sensor-contact flags), so straps and watches work without vendor SDKs.
- **Your data stays on the phone.** No account, no analytics; Android's own cloud backup is switched off. One-file backup and restore of all runs, plus GPX export and import, so nothing is locked in.
- **Offline maps within the tile provider's rules.** Map areas are saved inside the app; before downloading, the app samples tile sizes and shrinks the area to stay under OpenFreeMap's per-download limit.

## Features

**Recording**
- Live time, distance, current and average pace; the route is drawn on the map while running
- Pause by hand, or optional auto-pause that keeps the distance walked while paused
- Progress notification with pause, resume and stop, also on the lock screen; a Live Update on Android 16
- Recovery of an unfinished run after the app was killed
- Walk-run interval sessions with distinct run/walk signals and vibration
- A signal of its own (two long tones and vibration) when no GPS position has arrived for 15 s, and another when positions come back; while recording, the notification then says "GPS lost"
- Steps and cadence from the phone's own step counter, live and per point; late sensor readings are collected on Stop

**Map**
- OpenFreeMap vector map (light and dark style), GPS-ready indicator with accuracy and satellites
- Faster first GPS fix: the app asks Android to refresh the GPS time and orbit data; after 30 s without a fix the map explains that GPS needs open sky
- Saved offline map areas with an update offer when newer map data exists; a plain fallback map when offline
- Compass button that turns the map back to north

**Run summary**
- Route coloured by pace, with start, finish and km markers; zoom with two fingers in place or open it full screen
- Splits, pace chart, cadence and heart-rate charts, time in zones
- Steps, average cadence and step length
- Arrows that compare each figure with personal records and the last four weeks
- Plausibility check that flags suspect runs (e.g. GPS jumps, impossible heart-rate values) and keeps them out of records and trends
- Effort and "how do you feel" check-in after each run

**History and statistics**
- Run list with route thumbnails, filter by month or year
- Weekly and monthly distance, totals, personal records (1 km to marathon, longest run, biggest week)
- Sections that can be folded up or hidden
- GPX export and import; JSON export of run summaries (no coordinates)
- Backup of all runs (routes, effort, notes, badges, goals) to one file, and a restore that only adds runs; the file is not encrypted (see `PRIVACY.md`)

**Sensors**
- Heart rate: pairing screen for straps and watches that broadcast the standard heart-rate service; live heart rate, per-point storage, five zones from a user-set maximum, optional zone beep
- Step counter: steps counted only while recording; works without it, or without the permission

**Gamification and coaching** (asked on first start; each part can be switched off)
- Weekly goal and weekly streak with planned pauses, capped by a safety rule that limits weekly growth
- Badges for milestones and safe habits (none for risky behaviour); no points, XP or daily streaks
- Exploration: map squares claimed by running new streets, monthly square goal, weekly missions
- Rule-based coach tips with a "Why?" view of the facts behind each tip; symptoms pause all coaching
- Cadence and step length in the coach's facts, never as a target

## Tech stack

| Area | Choice | Why |
| --- | --- | --- |
| Language | Kotlin, coroutines and Flow | Native Android APIs (GPS, Bluetooth, audio) with first-party docs; no cross-platform layer needed |
| UI | Jetpack Compose, Material 3 | Declarative UI with unidirectional data flow from ViewModels |
| Maps | MapLibre Native Android (OpenGL variant) | Open-source vector map renderer; the OpenGL build also runs on devices without Vulkan |
| Map data | OpenFreeMap tiles, OpenStreetMap data | Free, no API key, offline downloads allowed; style URL is configurable |
| Networking | OkHttp | Own User-Agent and a cap on parallel tile requests, as the tile provider requires |
| Storage | Room on SQLite, Jetpack DataStore | Raw track points as source of truth, tested schema migrations; settings in DataStore |
| Location | Android `LocationManager` (GPS provider) | No Fused Location Provider, so no Google Play services |
| Heart rate | Android Bluetooth LE APIs | Standard GATT Heart Rate service, no vendor SDKs |
| Steps | Android `SensorManager`, step counter | Counts in hardware while the phone sleeps; no fitness-platform SDK |
| Charts, icons, sounds | Drawn and generated in code | No extra libraries or asset licences to track |
| Testing | JUnit 4, Robolectric, Compose UI test, Room testing | Fast JVM tests for logic, instrumented tests for screens |
| Build checks | Android Lint, Licensee | Every dependency's licence is checked against an allow-list on each build |

## Architecture

Four Gradle modules. `:core` is plain Kotlin (no Android imports), so the logic that matters most is tested quickly on the JVM.

```mermaid
flowchart LR
    GPS[GPS: LocationManager] --> SVC
    BLE[Heart-rate sensor: BLE] --> SVC
    STEP[Step counter] --> SVC
    subgraph tracking[":tracking"]
        SVC[TrackingService<br/>foreground service]
        SIG[Beeps and vibration]
    end
    subgraph core[":core (pure Kotlin)"]
        ENG[RecordingEngine<br/>filtering, auto-pause, distance]
        LOGIC[Statistics, records,<br/>gamification, coach rules]
    end
    subgraph data[":data"]
        DB[(Room database)]
    end
    subgraph app[":app"]
        VM[ViewModels] --> UI[Compose screens + MapLibre]
    end
    SVC --> ENG
    ENG --> SVC
    SVC --> SIG
    SVC -- batched writes --> DB
    SVC -- live state --> VM
    DB -- Flow --> VM
    VM --> LOGIC
```

- **`:tracking`** owns GPS, Bluetooth, the step counter and audio during a run. It feeds positions into the engine, plays cues, and writes points to the database in batches.
- **`:core`** holds the recording engine, run analysis (splits, best efforts), statistics, records, gamification rules and the rule-based coach, all behind small interfaces (`LocationSource`, `HeartRateSource`, `Clock`) with fakes for tests.
- **`:data`** is Room plus repositories that expose `Flow`s; derived run values are cached but can always be recomputed from the raw points.
- **`:app`** is MVVM with Compose: screens observe the service's live state during a run and the database afterwards.

## Engineering practices

- **Tests:** over 330 JVM unit tests across the four modules (engine, filtering, statistics, records, gamification and coach scenario suites, BLE parsing, Room migrations, backup round trips, the tracking service on a virtual clock), plus instrumented tests on the emulator: permission flow, map, two-finger map gestures, backup and restore (screen rotation during an export, database errors, the app closed during an export) and GPX reading with Android's own XML parser.
- **Security:** GPX import refuses any DOCTYPE or ENTITY declaration (no XXE or entity expansion), files over 100 MB, more than 200,000 points, text encodings the check cannot read, and impossible coordinates. Backup restore has limits for the whole file, for each item and for each list; a damaged file is refused, and goals, pauses and contracts the app could never have written are dropped. Plain HTTP is blocked through `network_security_config.xml`, also on Android 8, where it is not blocked by default. Android's cloud backup and device-to-device transfer are switched off. Security problems are reported privately, as [SECURITY.md](SECURITY.md) describes.
- **CI:** GitHub Actions on every push and pull request: build, Android Lint, Licensee licence check, the Play-services block and all unit tests. Actions are pinned to commit SHAs, the Gradle wrapper JAR is verified against its published checksum, and every dependency is checked against the SHA-256 checksums in `gradle/verification-metadata.xml`. A weekly job checks all dependencies against the OSV.dev vulnerability database (`tools/osv-check.py`): a known vulnerability in a library that ships in the app fails it, one in a build tool is reported.
- **Licences:** `DEPENDENCIES.md` and `ASSETS.md` list every library and asset with its licence; nothing closed-source ships.
- **Process:** one branch per milestone, merged after review; APIs, permissions and licences are checked against official documentation before they are used, and the reason for a non-obvious choice is noted in the code where it applies.

## Install on your phone

There is no release yet, so for now you build the app yourself and install it over USB. This takes about 15 minutes the first time. The app runs on Android 8.0 or newer; it needs no Google account, no API keys and no Google Play services on the phone.

### 1. Prepare the computer

- **JDK 21** (for example OpenJDK 21 from your package manager).
- **Android SDK** command-line tools, with these packages:
  ```bash
  sdkmanager "platform-tools" "platforms;android-37.1" "build-tools;36.0.0"
  ```
  Android Studio installs the same packages through its SDK Manager if you prefer that.
- Tell Gradle where the SDK is: set `ANDROID_HOME`, or create a file `local.properties` in the project folder with the line `sdk.dir=/path/to/Android/Sdk`.
- Put `<sdk>/platform-tools` on your `PATH`, so the `adb` command below works.
- **Linux:** your user needs access to the phone over USB. On Ubuntu, install `android-sdk-platform-tools-common` (udev rules) and add yourself to the `plugdev` group (`sudo usermod -aG plugdev $LOGNAME`, then log out and in again). Other distributions ship similar udev rules, often in a package called `android-udev`.
- **Windows:** you may need the USB driver for your phone; see [Install OEM USB drivers](https://developer.android.com/studio/run/oem-usb). Use `gradlew.bat` wherever this guide says `./gradlew`.

Then get the code:

```bash
git clone https://github.com/bj-vogl/footlark.git
cd footlark
```

### 2. Switch on USB debugging on the phone

1. Open **Settings › About phone** and tap **Build number** seven times, until you see "You are now a developer!". On some phones the build number is one level deeper, e.g. Samsung: **Settings › About phone › Software information**.
2. Go back to Settings and open **System › Developer options** (on some phones **System › Advanced › Developer options**, or Developer options at the bottom of Settings).
3. Switch on **USB debugging**.
4. Connect the phone with a USB cable and unlock it. The phone asks **"Allow USB debugging?"** and shows the computer's key fingerprint: tap **Allow** (tick "Always allow from this computer" to skip the question next time).
5. Check the connection:
   ```bash
   adb devices
   ```
   The phone should be listed as `device`. If it says `unauthorized`, unlock the phone and answer the prompt; if it is not listed at all, try another cable or USB port, and on Linux check the udev rules from step 1.

### 3. Build and install

```bash
./gradlew installDebug
```

The first build downloads Gradle and all libraries and takes several minutes; later builds are much faster. When it says `Installed on 1 device`, the app **Footlark** is in the phone's app list. If more than one device is connected, pick the phone with `ANDROID_SERIAL=<serial from adb devices> ./gradlew installDebug`.

You can switch USB debugging off again afterwards; the app stays installed.

**Without USB debugging:** build the APK file and copy it to the phone yourself.

```bash
./gradlew assembleDebug
# the file is app/build/outputs/apk/debug/app-debug.apk
```

Copy `app-debug.apk` to the phone (USB file transfer, a cloud folder, or a messenger to yourself) and open it there in the Files app. The first time, Android says it is not allowed to install unknown apps from there: tap **Settings**, switch on **Allow from this source** (the same switch is under **Settings › Apps › Special app access › Install unknown apps**), go back and tap **Install**. Android may warn that the app is from an unknown developer; that is expected for a self-built app.

### 4. First start

1. **Before your first run:** choose whether you want coach tips and goals and games (both can be changed later in Settings), then tap **Continue**.
2. **Location:** allow location and keep **Precise** on. The app only asks for location *while using the app*; it never needs "Allow all the time", because a recording run keeps going through a foreground service with a notification.
3. **Notifications** (Android 13+): a card on the map asks for them; allow them, so the running time and distance stay visible on the lock screen.
4. **Physical activity** (Android 10+, phones with a step sensor): a second card asks for it, for steps and cadence. It is optional; without it, runs are recorded without steps.
5. Wait for **GPS ready** at the top of the map, outdoors with open sky, then tap **Start run**.

A heart-rate strap or watch can be paired later in **Settings › Heart-rate strap or watch**.

### Updating

Pull the latest code and run `./gradlew installDebug` again: the app is updated in place and your runs stay.

A debug build is signed with a key that is created on each computer (`~/.android/debug.keystore`). If you build on a **different computer**, Android refuses the update (`INSTALL_FAILED_UPDATE_INCOMPATIBLE`) and the old app has to be uninstalled first, **which deletes all runs**. Before that, save them in **Settings › Your data › Back up all runs**, and add them again afterwards with **Restore from backup**.

## Contributing

Issues are welcome; please open one before starting a pull request. See
[CONTRIBUTING.md](CONTRIBUTING.md) for how to build, test and run the app in the emulator,
and for the rules every change must follow. Please report security problems privately, as
described in [SECURITY.md](SECURITY.md).

## Roadmap

Planned, not built yet:

- **Releases:** signed, tagged releases with the APK on GitHub Releases; F-Droid metadata is already in `fastlane/` (submission to F-Droid later)
- **Optional AI coach wording:** a bring-your-own, OpenAI-compatible endpoint that may only rephrase the rule-based tips; rules keep deciding, and GPS tracks never leave the phone
- **Later ideas:** ghost runner, monthly district campaign, elevation from an offline terrain model, editing a recorded run

## How this was built

This project is developed with an AI coding agent (Claude Code) working from a written plan and design specs kept by the owner. The human owner sets the product goals and architecture, makes the product decisions, reviews each milestone and tests it on a real phone. The agent writes the code and tests, checks APIs and licences against official sources, and verifies each change in the Android Emulator before handing it over.

An external security audit reviewed the code. Its findings became a written fix plan, and each fix was made test-first: a failing test before the fix wherever one was possible. A second review then checked the fixes against the plan. The finding IDs (`S-01`, `R-04` and so on) are noted in the code and tests where each fix applies.

The main design decisions from those specs:

- **Gamification** never needs the screen mid-run (everything is chosen before the start, and the run talks through beeps and vibration), safety limits always win over goals and games, everything is solo and offline, there are no points, XP, levels or daily streaks (streaks count weeks, so rest days never break them), and every part can be switched off.
- **Coaching** is rule-based: deterministic rules decide what to recommend, and any future AI may only reword that decision, with a validator falling back to the rule text. The app works fully without a coach; there are no bundled AI keys, no backend and no paid default, and GPS tracks are never sent to any provider.

## Licence and attribution

The app's code is licensed under the [GNU GPL v3.0](LICENSE).

Map data © [OpenStreetMap contributors](https://www.openstreetmap.org/copyright) (ODbL). Map tiles by [OpenFreeMap](https://openfreemap.org), © [OpenMapTiles](https://openmaptiles.org). The app shows these credits on every map. Full lists of libraries and assets with their licences: `DEPENDENCIES.md` and `ASSETS.md`. What the app stores and sends: [`PRIVACY.md`](PRIVACY.md).
