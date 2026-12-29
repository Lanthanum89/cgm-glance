# CGM Glance

An Android app that shows CGM readings from a Nocturne (Nightscout-compatible) share link: a main
screen, a home screen widget and an ongoing notification with the reading in the status bar.

It is a display and a nudge only, not a medical device, and never a basis for treatment decisions. The CGM's own app and the phone it is paired with stay the real alarm.

| Light | Dark | Graph | Time in range |
|---|---|---|---|
| <img src="docs/light.png" width="160" alt="Light look: 7.0 mmol/L in range on green, with a graph below"> | <img src="docs/dark.png" width="160" alt="Dark look: 7.0 mmol/L in pale digits on a dark green tint, with a graph below"> | <img src="docs/graph.png" width="160" alt="Twelve hours of dots in teal, amber and red, with one reading marked and its value and time written underneath"> | <img src="docs/range.png" width="160" alt="Time in range card: a bar, then today, last night and the last 7 days, with the figures that miss the target in red"> |

| mg/dL | Statistics | Widget |
|---|---|---|
| <img src="docs/mgdl.png" width="160" alt="The same screen set to mg/dL: 126 in range, with the graph marked at 180 and 70"> | <img src="docs/statistics.png" width="160" alt="Delta and Statistics cards, with the average and each zone shown in mmol/L and mg/dL"> | <img src="docs/widgets.png" width="160" alt="The widget in both looks, each with a coloured graph: in range, low in amber, no data and low soon"> |

The readings in these pictures are made up.

## What it does

- **Reading at a glance:** value, trend arrow, delta, and how old the reading is. After 15 minutes it says "No data" instead of showing an old value as current. Amber means out of range or heading there: high, low down to 3.0, or a low on its way. Red is kept for under 3.0 and for 13.9 and over.
- **Two looks:** Light by day and Dark from sunset to sunrise, or one of them all the time. Light fills the top of the screen with the state's colour. Dark tints its background with it, so the state still shows at a glance without lighting up the room. Sunset is worked out for the middle of England, so no location permission is needed.
- **A graph you can explore:** pinch to zoom between an hour and a day, drag sideways to go back through the last 7 days, and tap to see one reading and its time. Dots or a line, both teal in range, amber outside it, and red under 3.0 or at 13.9 and over.
- **Time in range:** today, last night (22:00 to 07:00) and the last 7 days, each with the share of readings under 3.9. That share turns red at 4% or more, because the usual target is less than 4%.
- **Cards you can fold, hide and drag into order:** graph, last bolus and carbs with insulin and carbs on board, time in range, sensor life, pod life, delta, and statistics (average, variation and time in each zone, with GMI and estimated HbA1c on the 7 days view).
- **Make it your own:** one of twelve fonts, reading size, graph length and style, and every colour. A look can be copied and pasted as text.
- **Screen saver:** the reading, graph and time while the phone charges, always in the Dark look, with the number green, amber or red to match its state, dimmed from sunset to sunrise. It glides slowly to a new place every 90 seconds, and with each reading, so it doesn't burn in. Its size can be changed in Settings. A touch closes it.
- **Nudges:** low, very low, low soon, dropping fast, very high, no readings for 30 minutes, and sensor and pod changes. They can be turned off.
- **Recheck timer:** a reminder 15 minutes after treating. The button to start it only appears when the reading is out of range.

## What the share link has to share

The app can only show what the share link passes on. Readings alone are enough for the main screen, the graph and the
statistics. These need more, and stay blank until the link shares it:

- **Last bolus and last carbs:** the link has to share treatments. They are shown with their time, because the log can
  be some hours behind what happened (Glooko, for one, passes them on late).
- **Insulin and carbs on board:** each shows only when the feed sends it, worked out by Nocturne. If the card shows
  only the last bolus and carbs, check what the link shares in Nocturne. Sharing the treatments on their own is not enough, because
  the app doesn't work the figures out itself.
- **Sensor and pod life:** these count from the sensor change and pod change logged in the feed. There is no way to set
  them by hand in the app, so a change that isn't in the feed shows as "No change found in the feed".

## What it is built for

It was made for one setup, and these are fixed in the code, not settings:

- **Dexcom G7 and Omnipod:** the sensor card counts 10 days with 12 hours of grace, the pod card 72 hours with 8 hours of grace.
- **mmol/L first:** mg/dL can be chosen in Settings, and the statistics card shows the other unit alongside. The limits themselves (3.0, 3.9, 13.9) are fixed.
- **The UK:** the switch to Dark uses sunset in the middle of England.
- **A link that needs nothing added:** only the address itself is kept, and anything after a `?` is dropped. A Nightscout site that wants `?token=...` on the end won't work. One that can be read without a token should, because the app reads the standard Nightscout addresses, but that has not been tried.

## Install

Needs Android 12 or later and your own Nocturne share link.

1. Add this repo's address to [Obtainium](https://github.com/ImranR98/Obtainium), or download `glucose.apk` from Releases.
2. Open the app (it's called Glucose), paste the share link and allow notifications.
3. Tap **Allow updates**, so the phone doesn't stop it while it sleeps.
4. Add the Glucose widget to the home screen.
5. For the screen saver, tap **Screen saver settings** in the app's settings and choose Glucose. Android decides when it starts, usually while charging.

The share link stays on the phone. The app only contacts the server in that link.

## How it works

- `Glucose.kt`: the rules (trend, low soon, stale readings, sensor and pod life, statistics, sunset, fetch timing). Unit tested.
- `Feed.kt`: reads the share link. Only numbers are kept, never any of its text.
- `Store.kt`: what the app remembers, on the phone only.
- `Background.kt`: a foreground service that fetches about 30 seconds after each reading is due, using exact alarms, and sends the nudges.
- `Look.kt`, `Draw.kt`, `Widget.kt`: the looks, fonts and drawing, and the home screen widget.
- `MainScreen.kt`, `SettingsScreen.kt`: the screens.
- `Saver.kt`: the screen saver.

The widget and notification count the reading's age up by themselves, so it stays right even if Android stops the app.

## Build

Pushing to `main` tests, lints, signs and publishes `glucose.apk` as a release, unless only the README, licence or
`docs` changed. A pull request is tested and linted too, but not signed or published. Running the Build workflow by hand also opens the app on an emulator with made-up readings and saves
pictures of it.

There is no Gradle wrapper in the repo. To build on your own computer, install Gradle 8.14.3 (the version the
workflow uses) and JDK 17, then run `gradle testDebugUnitTest assembleDebug`.

The workflow's actions are pinned to exact commits, because the same job holds the signing key. Dependabot offers
updates to them once a month.

Signing uses the `KEYSTORE_BASE64` and `KEYSTORE_PASSWORD` secrets. Updates only install over the top when
they are signed with the same key, so keep a backup of it.

## Licence

[MIT](LICENSE). The Barlow, IBM Plex, Atkinson Hyperlegible, Nunito, Outfit, Space Grotesk and Rajdhani fonts are under the SIL Open Font License, in [`licenses`](licenses).
