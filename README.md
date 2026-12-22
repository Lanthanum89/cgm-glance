# CGM Glance

An Android app that shows CGM readings from a Nocturne (Nightscout-compatible) share link: a main
screen, a home screen widget and an ongoing notification with the reading in the status bar.

It is a display and a nudge only, not a medical device, and never a basis for treatment decisions. The CGM's own app and the phone it is paired with stay the real alarm.

| Poster | Night clock | Statistics | Widget |
|---|---|---|---|
| <img src="docs/poster.png" width="200" alt="Poster look: 7.0 mmol/L in range on green, with a graph below"> | <img src="docs/night.png" width="200" alt="Night clock look: 7.0 mmol/L in pale digits on black, with a graph below"> | <img src="docs/statistics.png" width="200" alt="Pod, Delta and Statistics cards with figures lined up on the right"> | <img src="docs/widgets.png" width="200" alt="The widget in both looks: in range, low, no data and low soon"> |

The readings in these pictures are made up.

## What it does

- **Reading at a glance:** value, trend arrow, delta, and how old the reading is. After 15 minutes it says "No data" instead of showing an old value as current.
- **Two looks:** Poster by day and Night clock from sunset to sunrise, or one of them all the time. Sunset is worked out for the middle of England, so no location permission is needed.
- **Cards you can fold, hide and drag into order:** graph, insulin and carbs on board, time in range, sensor life, pod life, delta, and statistics (average, variation and time in each zone, with GMI and estimated HbA1c on the 7 days view).
- **Make it your own:** one of seven fonts, reading size, graph length and style, and every colour. A look can be copied and pasted as text.
- **Nudges:** low, low soon, dropping fast, very high, no readings for 30 minutes, and pod changes. They can be turned off.
- **Recheck timer:** a reminder 15 minutes after treating.

## Install

Needs Android 12 or later and your own Nocturne share link.

1. Add this repo's address to [Obtainium](https://github.com/ImranR98/Obtainium), or download `glucose.apk` from Releases.
2. Open the app (it's called Glucose), paste the share link and allow notifications.
3. Tap **Allow updates**, so the phone doesn't stop it while it sleeps.
4. Add the Glucose widget to the home screen.

The share link stays on the phone. The app only contacts the server in that link.

## How it works

- `Glucose.kt`: the rules (trend, low soon, stale readings, sensor and pod life, statistics, sunset, fetch timing). Unit tested.
- `Feed.kt`: reads the share link. Only numbers are kept, never any of its text.
- `Store.kt`: what the app remembers, on the phone only.
- `Background.kt`: a foreground service that fetches about 30 seconds after each reading is due, using exact alarms, and sends the nudges.
- `Look.kt`, `Draw.kt`, `Widget.kt`: the looks, fonts and drawing, and the home screen widget.
- `MainScreen.kt`, `SettingsScreen.kt`: the screens.

The widget and notification count the reading's age up by themselves, so it stays right even if Android stops the app.

## Build

Pushing to `main` tests, lints, signs and publishes `glucose.apk` as a release, unless only the README, licence or
`docs` changed. Running the Build workflow by hand also opens the app on an emulator with made-up readings and saves
pictures of it.

Signing uses the `KEYSTORE_BASE64` and `KEYSTORE_PASSWORD` secrets. Updates only install over the top when
they are signed with the same key, so keep a backup of it.

## Licence

[MIT](LICENSE). The Barlow and IBM Plex fonts are under the SIL Open Font License, in [`licenses`](licenses).
