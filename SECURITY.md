# Security policy

## Reporting a vulnerability

Please report security problems **privately**, not in a public issue:

1. Open the repository on GitHub and go to the **Security** tab.
2. Click **Report a vulnerability**. This opens a private security advisory that only the maintainers can see.

Please describe the problem, the affected version or commit, and how to reproduce it (for example a sample GPX or backup file). You will get an answer in the advisory; a fix is published together with a note in the advisory once it is ready.

## Scope

In scope:

- The Android app in this repository (all modules: `app`, `core`, `data`, `tracking`)
- Importing files: GPX import and "Restore from backup"
- Map downloads: map tiles and styles, saved offline map areas, and a custom map style URL
- Bluetooth heart-rate pairing and the data the app reads from a sensor
- The build: Gradle configuration, dependency verification and the GitHub Actions workflow

Out of scope: the OpenFreeMap and OpenStreetMap services themselves, Android or the phone's firmware, and problems that need a rooted phone or physical access to an unlocked phone.

## How the app handles data

The app has **no server, no account and no analytics**. Runs, settings and everything else are stored only in the app's own storage on the device, and Android's cloud backup and device-to-device transfer are switched off for it. Data leaves the phone only when the user explicitly exports or shares a file. The app itself downloads map data and asks Android to refresh GPS help data. See [PRIVACY.md](PRIVACY.md) for details.
