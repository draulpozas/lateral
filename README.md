# Lateral

*[Léelo en español](README.es.md)*

An Android launcher with a vertical dock on the side, within reach of your thumb. Swipe from a folder towards the center
and it opens right there; the home screen is a single vertical scroll where icons and widgets mix.

<p>
<img src="docs/img/en-home.png" width="200" alt="Home screen, with the dock on the right">
<img src="docs/img/en-folder.png" width="200" alt="An open folder">
<img src="docs/img/en-day.png" width="200" alt="The events of a day">
<img src="docs/img/en-dark.png" width="200" alt="Dark mode">
</p>

**Beta.** So far it has only been tried on one phone, a Moto G72 with Android 13. If something looks wrong on yours,
please [open an issue](https://github.com/draulpozas/lateral/issues).

## What it does

- **Dock** on the right or on the left, with apps and folders in the colors you choose. Touch and hold to arrange it.
- **App list** always at the bottom of the dock, as a list or a grid, with search and hidden apps.
- **Agenda and calendar.** Month or week. Tap a day to see its events, open one, or add another in your own calendar app.
  You choose which calendars appear.
- **Weather**, from your location or a city you choose. At night, the moon shows its real phase.
- **Audio**: whatever is playing in any app, with its buttons.
- **Widgets from other apps**, with or without margins, and **shortcuts**, such as websites from your browser.
- **Search**: pull the home screen down to search the web with your own browser and search engine, or scan a QR code. It
  understands links, Wi-Fi networks and contacts.
- **Look**: uniform or original icons, dark mode, background color and notification dots.
- **Layout backup** to a file.

It speaks English and Spanish, following the phone.

## Install it

You need Android 8.0 or later.

1. Download the APK from the [latest release](https://github.com/draulpozas/lateral/releases/latest) on your phone and open it.
   Android will ask you to allow installing apps from your browser.
2. Open Lateral and accept using it as your home screen. You can go back at any time in Android settings, under default apps.

The QR scanner comes from Google Play services, so it does not work on phones without them. Everything else does.

## Permissions and privacy

Lateral has no accounts, ads or analytics. Each permission is optional, and is asked for when you use what needs it.

| Permission | What for |
|---|---|
| Calendar (read only) | The agenda and the calendar. Events never leave the phone, and new ones are created by your calendar app |
| Approximate location | The weather where you are |
| Notification access | The dots, which only look at which app each notification comes from, and the audio widget |
| Internet | The weather |

What leaves the phone:

- The coordinates of your city, rounded to about 1 km, and the names you type when searching for a city go to
  [Open-Meteo](https://open-meteo.com).
- If the weather follows your location, Android looks up the name of the place, usually through Google.
- What you type in the web search goes to your browser.
- The QR scanner is Google's, with [its own terms](https://developers.google.com/ml-kit/terms).

The layout is included in the phone's own Android backup, if you have it turned on.

## Build it

You need JDK 17 and the Android SDK.

```
./gradlew testDebugUnitTest assembleRelease
```

The tests run on the computer, with no emulator or phone, and leave screenshots of every screen in `app/build/capturas`.
See [docs/development.md](docs/development.md) for how the code is organized, how to translate it and how to sign a release.

## License

Copyright © 2026 draulpozas.

Lateral is free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as
published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version
(GPL-3.0-or-later). It is distributed in the hope that it will be useful, but without any warranty. See [LICENSE](LICENSE).

It carries an additional permission to combine it with Google's QR scanner, which is not free software. That text, and the
licenses of the font, the libraries and the weather data, are in [docs/licensing.md](docs/licensing.md).
