# TV Home launcher

Built and tested on a Philips 65OLED706 (Android TV). Set `TV` to your TV's adb address first:
```sh
export TV=<tv-ip>:5555
```

Signing: `keystore.properties` here (not in git) points to the key in `~/.android/ravlauncher`
(`cp ~/.android/ravlauncher/keystore.properties .`). Every push to `main` builds a signed APK and publishes
it as a GitHub release (`.github/workflows/release.yml`, version `<year>.<month>.<n>`, e.g. 2026.11.0).
The launcher checks `ravlauncher.json` of the latest release on every Home press (and every 3 hours); when a newer one is out, an
update button (orange arrow) appears next to settings, and OK downloads and installs it. The first update asks to let
Home install apps (`adb -s $TV shell appops set nl.tv.home REQUEST_INSTALL_PACKAGES allow` skips that).

Build + install:
```sh
export JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home
./gradlew assembleRelease
adb -s $TV install -r app/build/outputs/apk/release/app-release.apk
adb -s $TV shell pm grant nl.tv.home android.permission.READ_TV_LISTINGS
```

Home = this launcher because `com.google.android.tvlauncher` and `com.google.android.tvrecommendations` are disabled.

Rollback to the stock launcher:
```sh
adb -s $TV shell pm enable com.google.android.tvrecommendations
adb -s $TV shell pm enable com.google.android.tvlauncher
adb -s $TV shell cmd package set-home-activity --user 0 com.google.android.tvlauncher/.MainActivity
```

Config in `MainActivity.kt`: `PREFERRED` (tile order), `NOT_A_TILE` (drawer only), `SWITCH_INPUT` (HDMI 2 = HW6), `IDLE_MS` (OLED idle clock, 4 min).

## Screensaver
**Current: stock values (Backdrop, effectively never).** The launcher's own idle clock (4 min) covers the home screen.
Tried and reverted 2026-11-26: `ClockDream` as system screensaver after 4 minutes. On the Philips the OLED logo saver still appeared over it. To try again:
```sh
adb -s $TV shell settings put secure screensaver_components nl.tv.home/.ClockDream
adb -s $TV shell settings put system screen_off_timeout 240000
```
Back to the stock values (current):
```sh
adb -s $TV shell settings put secure screensaver_components com.google.android.backdrop/.Backdrop
adb -s $TV shell settings put system screen_off_timeout 604800000
```
