# Cat Garden Bot

A Flutter + Kotlin automation bot for **Cat Garden Merge** (`com.and.cgm.imi`), for Android 11+.
It merges items, taps ready orders and generators, collects cat drops, and stops when something looks wrong.

> Automating a game may break its terms of service and could get your save or account restricted. Use it at your own risk.

## Architecture

| Layer | Location | Role |
|---|---|---|
| Flutter UI | `lib/` | Dashboard, calibration, safety and memory, logs |
| Bridge | `MainActivity.kt` | `MethodChannel catbot/control`, `EventChannel catbot/events` |
| Android adapters | `.../catbot/bot/` | Screen capture, accessibility gestures, overlay, notifications |
| Core (plain Kotlin) | `.../catbot/bot/core/` | Grid math, vision, learned memory, solver, watchdog, FSM, engine |

The core has no Android imports, so `android/app/src/test` runs it on a plain JVM against a fake device.

Each step: check foreground and error text, capture, check for a freeze, close a popup, confirm the board is
visible, classify cells, then do **one** action in this order: ready order, cat round, merge, spawn, or sleep.

## Setup

1. Install the APK (from the CI artifact, or `flutter build apk --debug`).
2. On the Dashboard grant **Accessibility service**, **Screen capture** (choose *entire screen*) and **Notifications**.
   On Android 13+ a sideloaded app may need *App info > Allow restricted settings* before accessibility can be enabled.
   "Display over other apps" is optional: the overlay is drawn by the accessibility service.

## Calibration (required)

The bot recognises things by comparing the screen with what you showed it.

1. In **Calibrate**, set rows, columns and the board bounds. Turn on the debug overlay to check the boxes.
2. Press **Start calibration**, switch to the game, and use the floating panel. For each point, make sure the
   thing is on screen, press its button, then tap it.

| Point | Mark | Needed |
|---|---|---|
| board marker | A static piece of the board screen (frame corner, fixed icon) that popups cover or dim | **Required** |
| generator | Each generator or box on the board (its cell is never merged) | For spawning |
| order ready | The "Serve" badge while it is lit, once per order slot | For deliveries |
| close button | The `X` or `Skip` of each popup or ad you meet | For popups |
| error screen | A distinctive part of an error popup, such as the device time anomaly | Strongly advised |
| nav rooms / nav board | The button to the café rooms, and the button back | For cats |
| cat | Where each cat usually sits (mark these on the rooms screen) | For cats |

Press **Done**, then **Start** on the Dashboard and switch to the game within 15 seconds.

## Safety controls

- **Stop:** overlay button, app button, or Volume-Down (enable it on the Safety tab).
- Touches are sent only while the game is the foreground package, checked immediately before each one.
- At most 40 gestures a minute, 400 to 1100 ms apart, with 4 to 8 px jitter.
- Unchanged screen: one dismiss/back after 5 actions, pause after 8.
- Board not recognised for 90 s, or game away for 15 s: pause.
- A full board pauses and notifies. Nothing is ever sold, deleted, bought or renovated.
- "Pause on anomaly" off keeps the bot running after error, freeze and missing-board detections.
  Losing the foreground always pauses.

### Limits to know

- **There is no OCR.** The error-string check reads only text the window exposes to accessibility, and games
  drawn by an engine usually expose none. Mark an **error screen** point for popups you care about.
- Cats are tapped at fixed points, so a cat that moved is missed.
- There is no detection of a content cap (no new rooms); the bot just keeps merging and never spends coins.
- Android may end screen capture when the screen locks. You then need to allow it again.
- After an energy sleep the bot waits for you to bring the game back to the front.

## Learned memory

Each non-empty cell (inner 70%) becomes a signature: mean colour, 8x8 difference hash and a 16x16 grayscale
thumbnail. It joins the closest known item above the match threshold, or becomes a new one. After a drag, the next
frame confirms the merge; three failures in a row mark the item **unmergeable**.

View, unblock or reset items on the **Safety** tab. The data is in the app's private `files/learned.json`:

```sh
adb shell run-as com.samsaeed.catbot cat files/learned.json   # debug builds only
```

Tuning: items split into duplicates means lower the threshold; different tiers grouped together means raise it
and reset. Empty cells treated as items means raise the contrast limit.

## Development

```sh
flutter pub get && flutter analyze --no-fatal-infos && flutter test
flutter build apk --debug
cd android && ./gradlew :app:testDebugUnitTest
```
