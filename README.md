# CGM Glance

An Android app that shows CGM readings from a Nocturne (Nightscout-compatible) share link: a main
screen, a home screen widget and an ongoing notification with the reading in the status bar.

It is a display and a nudge only, not a medical device, and never a basis for treatment decisions. Dexcom and the phone it is paired with stay the real alarm.

## How it works

- `Glucose.kt`: the rules (trend, low in N min, stale after 15 minutes, sensor and pod life, fetch timing), ported from the Stream Deck plugin. Unit tested.
- `Feed.kt`: reads the share link. Only numbers are kept, never any of its text.
- `Store.kt`: what the app remembers, on the phone only. The share link is typed in on first launch and is never in this repo.
- `Background.kt`: a foreground service that fetches about 30 seconds after each reading is due, using exact alarms.
- `Look.kt`, `Draw.kt`: the Poster and Night clock looks. Settings accepts a look copied from the mockup page.

An old reading never shows as current. The widget and notification count its age up by themselves, so the age
stays right even if Android stops the app.

## Install

Add this repo's address to [Obtainium](https://github.com/ImranR98/Obtainium), or download `glucose.apk` from Releases.
You need your own Nocturne share link. Open the app, paste it, then allow notifications and background updates.

## Build

Pushing to `main` tests, lints, signs and publishes `glucose.apk` as a release. Running the Build workflow by hand
also opens the app on an emulator with made-up readings and saves pictures of it.

Signing uses the `KEYSTORE_BASE64` and `KEYSTORE_PASSWORD` secrets. Updates only install over the top when
they are signed with the same key, so keep a backup of it.
