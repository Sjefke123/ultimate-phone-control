# Ultimate Phone Control

Android app (8.0 and newer) for optimizing, cleaning, gaming and system control. Tuned for the REDMAGIC 11 Air, usable on other devices. No ads, no account, no required root.

## Install

1. Put the APK on your phone and open it.
2. Allow installing from this source when Android asks.
3. Open the app and press **OPTIMIZE EVERYTHING**. You first choose what the button may do.
4. Under All > Access for this app, grant only the access you want.

Is an access switch greyed out? Open App info, tap the three dots and choose **Allow restricted settings**.

From a computer: `adb install -r UltimatePhoneControl-1.0.0.apk`

### What each kind of access unlocks

| Access | What works |
|---|---|
| None | Dashboard, benchmark, network test, sync |
| Modify system settings | Brightness, timeout, vibration, text size |
| One-time ADB command (see Advanced) | Also animations, battery saver, background scanning, always-on display |
| Shizuku or root | Also 144 Hz, app caches, game fps, disabling apps, CPU load |

Controlling the fan directly probably needs root on REDMAGIC OS. Without root, use Game Space.

## Build

`./build-apk.sh` tests and builds the APK into `dist/`. On GitHub: Actions > Build APK > Run workflow.

The signing key (`release.jks` and `keystore.properties`) is deliberately not in git. Keep it safe: without the same key you cannot update the app.

## Structure

- `core`: system access, presets, transactions, cleaner, optimization, automation, database
- `design`: theme, backgrounds and components
- `feature/*`: dashboard, optimizer, cleaner, performance, gaming, battery, apps, settings, automation, diagnostics, backup, themes, tools
- `app`: navigation, widget and quick settings tiles

Every change is read first, verified afterwards and logged with its old and new value. If one fails, the app puts the old value back.

## What Android does not allow

The app does not claim freed RAM, higher clock speeds or a battery health percentage. Regular apps cannot deliver those.
