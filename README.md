# Pixel-Style At a Glance Widget (`com.lava.ataglance`)

A lightweight, dependency-free Android 14 widget built to plug into Android Go / `Launcher3` top search/At-a-Glance container (`QsbContainerView` via `SEARCH_PROVIDER_PACKAGE_NAME`) when third-party home screen widgets are disabled or restricted by the stock launcher.

## Features

- **Centered Material Layout:** Centered date header + divider bar + time-of-day graphic, with an optional translucent Material pill centered beneath for upcoming/ongoing Calendar events ([`res/layout/at_a_glance_widget.xml`](res/layout/at_a_glance_widget.xml)).
- **Ordinal Date Headline:** Displays full ordinal date format (`6th December, Sunday | <graphic>`) synchronized with `AlarmManager` `RTC_WAKEUP` alarms (boundary transitions + 30-min periodic safety refresh), ping-pong `JobScheduler` fallback, `TIME_SET`, `TIMEZONE_CHANGED`, `DATE_CHANGED`, `LOCALE_CHANGED`, and `BOOT_COMPLETED`. Tapping the date launches Google Calendar (`com.google.android.calendar`).
- **6-Stage Solar & Lunar Progression (`28dp` bold vector graphics):**
  - `05:00 – 07:29` — Sunrise (`ic_tod_sunrise.xml`)
  - `07:30 – 10:59` — Morning sun (`ic_tod_sun_morning.xml`)
  - `11:00 – 14:29` — Noon bright sun (`ic_tod_sun_noon.xml`)
  - `14:30 – 16:29` — Afternoon sun (`ic_tod_sun_afternoon.xml`)
  - `16:30 – 18:14` — Sunset (`ic_tod_sunset.xml`)
  - `18:15 – 04:59` — Night Moon with **real-time lunar phase**
- **Astronomical Moon Phases (Jean Meeus Ch. 25 & Ch. 47):**
  - Rather than a fixed-period synodic modulo (which drifts up to ~15 hours due to lunar orbital eccentricity), [`AtAGlanceWidgetProvider.java`](src/com/lava/ataglance/AtAGlanceWidgetProvider.java) evaluates Sun–Moon true ecliptic elongation ($\Delta\lambda = \lambda_{\text{moon}} - \lambda_{\text{sun}}$) using Meeus's J2000 solar equation of center and ELP-2000/82 principal lunar periodic terms.
  - Selects accurately across all 8 canonical phases (`New Moon`, `Waxing Crescent`, `First Quarter`, `Waxing Gibbous`, `Full Moon`, `Waning Gibbous`, `Last Quarter`, `Waning Crescent`).
- **Live Calendar Event Sync (No Weather Client Required):**
  - Queries `content://com.android.calendar/instances/when` (`visible = 1 AND selfAttendeeStatus != 2`) with UTC-normalized `allDay` handling.
  - Prioritizes active timed events (`Now – h:mm · Title`), then upcoming timed events within 24 hours, then today's all-day events (`Today · Title`).
  - Uses `JobScheduler` `TriggerContentUri` (`CalendarSyncJobService`) for near-instant refresh on calendar edits plus boundary scheduling for event start/end and solar/lunar transitions. Tapping the event pill opens that specific event in Calendar.

## Project Structure

- `AndroidManifest.xml` — Widget provider (`minSdk=34`, `targetSdk=34`), `READ_CALENDAR` + `RECEIVE_BOOT_COMPLETED` + `SCHEDULE_EXACT_ALARM`, `ACTION_BOUNDARY_REFRESH`, and `CalendarSyncJobService`.
- `src/com/lava/ataglance/` — Widget provider logic, lunar elongation math, calendar queries, and `JobService`.
- `res/layout/`, `res/drawable/`, `res/xml/` — Centered layout, translucent Material pill background, Material You (`@android:color/system_accent1_100`) calendar icon, 5 solar graphics, and 8 moon phase vectors.
- `test/VerifyWidgetTime.java` — Bytecode verification test validating daytime windows, Moon phase progression, and USNO New/Full Moon timestamps.
- `build.ps1` — Standalone PowerShell build & verification script (no Gradle wrapper required, only Android SDK Build-Tools + JDK 17+).
- `release/ataglance.apk` — Prebuilt debug-signed APK (`v4.1`, `versionCode=5`).

## Build & Run Tests (Windows / PowerShell)

Requires Android SDK (`build-tools` + `platforms`) and JDK 17+:

```powershell
powershell -ExecutionPolicy Bypass -File .\build.ps1 -RunTests
```

This compiles resources with `aapt2`, compiles Java classes, runs `VerifyWidgetTime` assertions against the compiled widget bytecode, dexes with `d8`, aligns with `zipalign`, and builds a signed APK at `.build\ataglance.apk`.

## Installation & Launcher3 Go Setup (ADB)

1. Install with runtime calendar permission granted (`-g`):
   ```powershell
   adb install -r -g release\ataglance.apk
   ```
2. Point AOSP/Go `Launcher3` `QsbContainerView` to the widget provider:
   ```powershell
   adb shell settings put global SEARCH_PROVIDER_PACKAGE_NAME com.lava.ataglance
   ```
3. Exempt the widget-only package from Android 14 standby bucket throttling, Doze restriction, 90-day permission auto-revoke, and grant exact wake alarms (so time-of-day transitions fire on time even while the screen sleeps):
   ```powershell
   adb shell cmd deviceidle whitelist +com.lava.ataglance
   adb shell am set-standby-bucket com.lava.ataglance active
   adb shell cmd appops set com.lava.ataglance AUTO_REVOKE_PERMISSIONS_IF_UNUSED ignore
   adb shell cmd appops set com.lava.ataglance SCHEDULE_EXACT_ALARM allow
   ```
4. Restart the launcher cleanly so it binds the provider:
   ```powershell
   adb shell am force-stop com.android.launcher3
   adb shell input keyevent KEYCODE_HOME
   ```

## Revert / Uninstall

```powershell
adb uninstall com.lava.ataglance
adb shell settings delete global SEARCH_PROVIDER_PACKAGE_NAME
adb shell am force-stop com.android.launcher3
```
