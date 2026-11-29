# Family Portal

Dedicated landscape Android dashboard for a shared Google Calendar, Home Assistant cameras, and doorbell person alerts, plus a view-only Android TV companion.

## Project layout

| Module | Contents |
| --- | --- |
| `:core` | Settings and secure storage, Room calendar cache, Google and Home Assistant auth, HA discovery/catalog/weather, `CameraRepository`, Frigate event history, doorbell and volume monitors, `PortalViewModel` |
| `:core-ui` | Shared Compose: theme, live camera preview and full-screen player, event snapshots and clip player, event dialog, calendar colours, weather panel |
| `:app` | Portal app (`com.johnanderson.familyportal`): touch UI, Settings, doorbell service, boot receiver, HOME role |
| `:tv` | Android TV app (`com.johnanderson.familyportal.tv`): D-pad dashboard, full-screen camera viewer, TV setup, doorbell popup, volume bar |

Each device keeps its own settings and sign-ins; nothing is copied between the Portal and the TV.

## Prerequisites

- Android Studio with JDK 17 or newer; this machine should use Android Studio's bundled JDK 21.
- Android SDK 36.
- Google Cloud project with Calendar API enabled.
- Home Assistant URL, a dedicated non-admin user's long-lived token, and entity IDs.
- Lorex/NVR H.264 RTSP substream URLs using read-only credentials.

## Google OAuth

1. Create a release keystore outside this repository and keep it backed up.
2. Create an OAuth client of type "TVs and Limited Input devices". It is not tied to a package name or signing certificate, so the Portal and TV apps share it.
3. Copy `local.properties.example` to `local.properties` and set `GOOGLE_DEVICE_OAUTH_CLIENT_ID` and `GOOGLE_DEVICE_OAUTH_CLIENT_SECRET`.
4. Move the OAuth consent screen out of Testing before appliance deployment so the refresh token does not expire after seven days.

Both apps request only identity, email, and `calendar.readonly` using Google's device-code flow: the device shows a code that you enter at google.com/device on a phone or computer.

## Build

```bash
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
./gradlew test assembleDebug
```

This builds and tests every module. Use `:app:assembleDebug` or `:tv:assembleDebug` to build one app. Dependencies come from Google Maven and Maven Central; on a network that requires a proxy, set Gradle's `systemProp.https.proxyHost`/`proxyPort` in `~/.gradle/gradle.properties`.

For release builds, copy `keystore.properties.example` to `keystore.properties`, fill in the external keystore values, and run `./gradlew bundleRelease assembleRelease`. Both apps are signed with the same key.

## Portal setup

Connect the Portal and inspect compatibility before installation:

```bash
./scripts/inspect_portal.sh
```

The required baseline is Android API 26 with an H.264 decoder. Configure Lorex substreams at roughly 720p and 10–15 FPS.

Install and make Family Portal the default HOME app:

```bash
./scripts/provision_portal.sh app/build/outputs/apk/debug/app-debug.apk
```

With more than one device on adb, set `ANDROID_SERIAL` to the Portal's serial first.

Once Family Portal is the home screen, Home always comes back to it. To reach the Portal's own settings (for example, to turn USB debugging back on), open Family Portal's **Settings → Device**:

- **Device settings** opens the Portal's Settings.
- **Portal home screen** opens Meta's home screen without changing the default.

The provisioning script won't make Family Portal the home screen unless one of these works. The Device section is behind the settings PIN, and a forgotten PIN can't be recovered, so keep it somewhere safe.

To restore the Meta launcher permanently, list HOME candidates with `adb shell cmd package query-activities -a android.intent.action.MAIN -c android.intent.category.HOME` and set the desired component with `adb shell cmd package set-home-activity COMPONENT` (on the Portal Mini, `com.facebook.alohaapps.launcher/com.facebook.aloha.app.home.touch.HomeActivity`).

## First-run configuration

1. Open Settings and set a 4–8 digit PIN.
2. Sign into Google, refresh the calendar list, and enable every calendar to display.
3. Enter the Home Assistant URL, token, and person-detection binary sensor.
4. Add each HA camera entity and RTSP URL; mark exactly one as the doorbell.
5. Confirm the active hours and idle-dimming delay.

Secrets are stored with an Android Keystore AES-GCM key and are not logged. Calendar events remain available from the local Room cache when Google is offline.

## Camera history

Both apps show what [Frigate](https://frigate.video) has detected (people, cars, animals), newest first and grouped by day, with each event's snapshot and recording. On the Portal it's under **Cameras → History**.

It comes through Home Assistant's [Frigate integration](https://github.com/blakeblackshear/frigate-hass-integration), using the app's existing Home Assistant sign-in; Frigate doesn't need to be reachable directly. Cameras added from the integration are matched to Frigate by their `camera_name` attribute. Only cameras added to the app are shown, so one left off on purpose (say, indoors) stays off it. A camera only appears as a filter once Frigate has detected something on it, so cameras with detection turned off in Frigate stay out of the way. History is as long as Frigate keeps events.

Tap an event to play its recording, from a few seconds before to a few after. An event still in progress opens the live camera instead.

## Android TV

The TV app shows live cameras, today's agenda, and weather, plus a pinned camera, an optional doorbell popup, and an optional volume bar. It has no HOME role or PIN.

```bash
./gradlew :tv:assembleDebug
adb install tv/build/outputs/apk/debug/tv-debug.apk
```

Open Family Portal from the TV's app row, choose **Set up**, then:

1. **Sign in with Google** and enter the displayed code on your phone, then choose which calendars to show.
2. Pick your Home Assistant from the discovered list (or enter its address) and log in once on the Home Assistant page.
3. Turn on the cameras to show and choose a weather entity.

On the dashboard, press OK on a camera to view it full screen; Left/Right switches cameras, OK toggles audio when available, and Back returns. The TV screensaver is only blocked while a camera is full screen.

For [camera history](#camera-history), choose the history button next to Settings, or press Up while watching a camera full screen to see just that camera's (Back returns to it). Press OK on an event to play it: OK plays and pauses, Left/Right skip 10 seconds, and Back returns to the list.

### Pin a camera

Long-press OK on a dashboard camera, or press Down while watching one full screen, to pin it. Whenever Family Portal isn't on screen, the pinned camera stays live and muted in the top-right corner without taking the remote. A doorbell alert takes over the corner and the pin returns when it ends. Unpin from the chip next to Settings on the dashboard, or long-press the camera again; pins also clear when the TV goes to sleep.

### Doorbell popup

In Settings, under **Doorbell popup**, choose the person sensor and the doorbell camera, then turn on **Display over other apps** (it opens the system screen; or run `adb shell appops set com.johnanderson.familyportal.tv SYSTEM_ALERT_WINDOW allow`).

When the sensor turns on while the TV is in use, a muted live view of the doorbell camera appears in the top-right corner over whatever is playing. While it's showing, **OK** opens the camera full screen and **Back** dismisses it; Back from full screen returns to what you were watching. The show keeps playing behind the popup, but other buttons do nothing until it closes. It closes on its own after the sensor clears plus the alert duration (30 seconds by default), or after 4 minutes, and is skipped when the TV is off.

**Test popup** in Settings shows it for 15 seconds. Debug builds can also trigger one over any app:

```bash
adb shell am broadcast -a com.johnanderson.familyportal.tv.DEBUG_DOORBELL -p com.johnanderson.familyportal.tv
```

### Volume bar

For an AV receiver or soundbar that can't show its own volume over a 4K picture. In Settings, under **Volume bar**, pick the Home Assistant media player whose volume to show (or **Off**), then turn on **Display over other apps** if it isn't already. The list has every media player whose volume Home Assistant can set, so each TV can pick the receiver or soundbar in its own room.

Whenever that player's volume or mute changes while the TV is on, a bar appears at the bottom of the screen over whatever is playing, follows the volume while the button is held, and fades about 2.5 seconds after the last change. It never takes the remote. The number is Home Assistant's volume level times 100, which matches a Denon receiver's default 0–98 scale (in half steps) and Sonos's 0–100. Changes made while Home Assistant was disconnected, and the volume a player reports as it turns on, don't show.

The bar can only be as quick as Home Assistant hears about changes. For a Denon or Marantz receiver, turn on **Use telnet** in the Denon AVR integration's options (Settings → Devices & services → Denon AVR → Configure); without it, Home Assistant only checks the receiver every 10 seconds. Sonos reports changes immediately.

**Test volume bar** in Settings shows it for 5 seconds. Debug builds can also show any level (0–1) over any app:

```bash
adb shell am broadcast -a com.johnanderson.familyportal.tv.DEBUG_VOLUME -p com.johnanderson.familyportal.tv --ef level 0.455 --ez muted false
```
