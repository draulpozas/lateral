# Development

Kotlin and Jetpack Compose (foundation only, no Material). `minSdk` 26, `targetSdk` 34. The comments in the code are in
Spanish.

## Where things are

In `app/src/main/java/app/lateral/`:

| File | What it holds |
|---|---|
| `core/` | Logic without Android: layout, gestures, search, calendar, weather, moon |
| `data/Store.kt` | The state, saving it, installed apps, agenda and weather |
| `data/Notices.kt`, `Audio.kt` | Notification dots and what is playing |
| `data/Icons.kt`, `Feeds.kt`, `Place.kt`, `Defaults.kt` | Icons, calendar and Open-Meteo, location, first layout |
| `ui/Control.kt` | All the gestures |
| `ui/Launcher.kt`, `Home.kt`, `Pages.kt`, `Colors.kt`, `Theme.kt` | Dock and panels, home, editing pages, color picker, style |
| `MainActivity.kt` | Everything that talks to other apps or asks for permissions |
| `PinActivity.kt` | What Android opens when another app wants to add a shortcut |

## Building and testing

`./gradlew testDebugUnitTest assembleRelease`, with JDK 17.

- `CoreTest` covers the logic. The others start the real activity with Robolectric and invented apps, and leave screenshots
  in `app/build/capturas`. The ones in the READMEs are `en-*.png` and `es-*.png`, made by `LanguageTest`.
- **The tests do not cover the release build**, which R8 shrinks. Always try the final APK on a phone, above all after adding
  a library: the QR scanner once failed only there, because R8 had removed constructors that are called by name (see
  `app/proguard-rules.pro`).

## Translating

The texts are in `app/src/main/res/values/strings.xml` (English) and `values-es/` (Spanish). For another language, copy the
English file to `values-<code>/strings.xml` and translate it. Its `language` entry has to be that code: month and day names
follow it, so that the screen never mixes two languages. A test checks that no text is missing.

## Releasing

1. Raise `versionCode` and `versionName` in `app/build.gradle.kts`.
2. Put the signing key in `local.properties`, which is not in the repository. The path is relative to the project folder:

   ```
   RELEASE_STORE_FILE=...
   RELEASE_STORE_PASSWORD=...
   RELEASE_KEY_ALIAS=...
   RELEASE_KEY_PASSWORD=...
   ```

   Without it, the APK is signed with the debug key of your computer: good for your own phone, not for sharing.
3. Build, and check the signature with `apksigner verify --print-certs`.

Always use the same key. If it changes, Android refuses the update, and uninstalling loses the layout.

## Things worth knowing

- **Back gesture.** Android limits how much of the edge an app can reserve, except for the home screen. The dock uses
  `systemGestureExclusion()`, so its swipes only work in full once Lateral is the default home app.
- **Smoothness.** The progress of a gesture is read when placing and drawing, never when composing, so that nothing is
  recomposed on each frame.
- **Dragging.** The finger is measured against a container that does not move. Measured inside the panel being dragged, it
  shakes.
- **Icons.** Uniform icons use the monochrome layer of adaptive icons (Android 13). Apps without one get their normal icon
  cut into a circle.
- **Web search.** Android is asked for the default browser on every search, and the browser uses its own search engine.
  Never fix a browser or a search engine.
- **Calendar events.** Some apps, such as file managers, claim to open anything. `openEvent` only considers the ones that can
  also create events.
- **Hidden calendars** are stored as a short hash, because their names include email addresses and the layout can be
  exported.
- **Widgets from other apps** cannot be restored on another installation: their identifiers are not valid there.
