# Privacy

**Short version: your runs stay on your phone. The app has no account, no ads, no analytics and no server of its own.**

## What the app stores, and where

Everything is stored only in the app's own storage on your phone:

- Recorded runs: GPS positions with time, accuracy and speed, and (if available) heart rate and cadence for each point
- Run details you add: title, note, effort and how you felt
- Step counts (if the step counter is on and allowed)
- Goals, streak, badges, exploration squares and coach state
- Settings, the paired heart-rate device's name and address, and saved offline map areas

Uninstalling the app deletes all of it. The app sends none of it to a cloud, and it opts out of Android's own backup: neither a cloud backup (for example Google backup) nor the copy to a new phone includes this app's data. To move your runs to another phone, use Settings → "Back up all runs": it saves one file, wherever you choose, with every run (route, effort, notes), badges and goals; "Restore from backup" on the other phone adds them. The file contains your routes, so keep it somewhere safe.

## What leaves the phone

- **Map tiles.** To show the map, the app downloads map tiles and the map style from [OpenFreeMap](https://openfreemap.org) (`tiles.openfreemap.org`), or from a map server you entered yourself in Settings. That server sees your IP address, the app's name and version (User-Agent) and which map areas are requested, as with any website. Your GPS positions and your runs are never sent, but the requested areas still tell something: while the map follows your position, they show the server roughly where you are, and during a run roughly the way you take; a run's summary map requests the area of that route. Saved offline areas are downloaded only when you tap "Download". Without a network connection the app works fully, including recording.
- **GPS help data.** When GPS starts (at most every 4 hours), the app asks Android to refresh the GPS chip's time and its predicted satellite orbits, so the first position comes faster. Android downloads these from the servers your phone's maker configured for this; the request contains nothing about you or your runs (only your IP address is visible to that server). On phones whose GPS chip fetches its orbit data itself, nothing happens.
- **Only when you choose to:** sharing a run as GPX, or exporting the summaries as JSON, hands the file to the app you pick (for example e-mail). The JSON export contains no coordinates. A backup file goes only where you save it; it contains everything listed above except settings and offline map areas, including your routes. The file is compressed but not encrypted: anyone who gets it can read every route in it, so keep it where only you can reach it.

Nothing else is sent. The app contains no analytics, crash reporting, advertising or tracking libraries, and no Google Play services ([DEPENDENCIES.md](DEPENDENCIES.md) lists every library). The map library (MapLibre Native 13.7.1) was checked for built-in servers: it has no telemetry, and the only other addresses it knows are used for `mapbox://` or `maptiler://` styles, which this app does not use.

## Permissions and why

| Permission | Why |
| --- | --- |
| Precise location | Recording your route. Only while the app is open or a run is recording; never "all the time" |
| Notifications | The ongoing notification with time and distance while a run records, also on the lock screen |
| Live Update notifications (Android 16) | Showing that notification more prominently (top of the lock screen, status-bar chip); granted at install |
| Physical activity | The phone's step counter, for steps and cadence (can be switched off in Settings) |
| Nearby devices (Bluetooth) | Connecting to a heart-rate strap or watch you pair; asked only on the pairing screen |
| Internet, network state | Map tiles, and noticing when you are offline |
| Extra location commands | Asking Android to refresh the GPS time and orbit data (see above); granted at install |
| Vibration | Run and walk signals |

## AI coach

The coach is rule-based and runs entirely on the phone. A future, optional AI provider would only ever be one you set up yourself, and would never receive GPS tracks.

## Contact

Questions: open an issue in the project's repository. Security problems: please report them privately, as described in [SECURITY.md](SECURITY.md).
