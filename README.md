# Ultimate Phone Control

Android app (8.0 and newer) for optimizing, cleaning, gaming and system control. Tuned for the REDMAGIC 11 Air, usable on other devices. No ads, no account, no required root.

**[Download the APK (1.2.0)](https://github.com/Sjefke123/ultimate-phone-control/raw/main/apk/UltimatePhoneControl-1.2.0.apk)**

Tested on Android emulators, not on a REDMAGIC 11 Air. Back up your phone before removing system apps.

## Install

1. Put the APK on your phone and open it.
2. Allow installing from this source when Android asks.
3. Open the app and press **OPTIMIZE EVERYTHING**. You first choose what the button may do.
4. Under All > Access for this app, grant only the access you want.

Is an access switch greyed out? Open App info, tap the three dots and choose **Allow restricted settings**.

From a computer: `adb install -r UltimatePhoneControl-1.2.0.apk`

### What each kind of access unlocks

| Access | What works |
|---|---|
| None | Dashboard, benchmark, network test, sync |
| Modify system settings | Brightness, timeout, vibration, text size |
| One-time ADB command (see Advanced) | Also animations, battery saver, background scanning, always-on display |
| Shizuku or root | Also 144 Hz, deep sleep sooner, 5G off, data saver, battery use per app, app caches, game fps, disabling apps, removing and reinstalling system apps, CPU load |

Controlling the fan directly probably needs root on REDMAGIC OS. Without root, use Game Space.

## Battery profiles

| Profile | What it does | What you give up |
|---|---|---|
| Ultimate Battery Saver | Everything Android allows: 60 Hz, dim display, deep sleep after 5 minutes, 5G, Bluetooth, location and sync off | Apps update only when opened |
| Battery Saver | Dim 60 Hz display, stronger battery saver, no background scanning | Some notifications arrive later |
| Balanced | Android's normal behavior without waste | Nothing |
| Gaming | Highest refresh rate, no interruptions | Battery life |
| Performance | Everything at maximum | Battery life |

Before applying, the app shows exactly what changes. **Undo everything** puts back the values from before. **Battery > Savings test** compares the real current with and without a profile.

## Build

`./build-apk.sh` tests and builds the APK into `dist/`. On GitHub: Actions > Build APK > Run workflow.

Device tests change real settings on an emulator and compare them before and after: `./gradlew :core:connectedDebugAndroidTest`.

The signing key (`release.jks` and `keystore.properties`) is deliberately not in git. Keep it safe: without the same key you cannot update the app.

## Structure

All texts are in `core/src/main/res/values/strings.xml`. To translate the app, copy that file to `values-xx`.

- `core`: system access, presets, transactions, cleaner, optimization, automation, database
- `design`: theme, backgrounds and components
- `feature/*`: dashboard, optimizer, cleaner, performance, gaming, battery, apps, settings, automation, diagnostics, backup, themes, tools
- `app`: navigation, widget and quick settings tiles

Every change is read first, verified afterwards and logged with its old and new value. If one fails, the app puts the old value back.

The old values are saved before the first change, so a crash or restart halfway is rolled back at the next start. A setting whose current value Android hides is never changed, because it could not be put back.

## What Android does not allow

The app does not claim freed RAM, higher clock speeds or a battery health percentage. Regular apps cannot deliver those.

## System app list

`core/src/main/res/raw/system_apps.txt` says what known system apps do, what is lost and how risky removal is. Texts are our own; the purpose and risk are based on research by the [Universal Android Debloater Next Generation](https://github.com/Universal-Debloater-Alliance/universal-android-debloater-next-generation) community. Where that research was unsure, the level here is stricter. Not verified on a RedMagic 11 Air.
