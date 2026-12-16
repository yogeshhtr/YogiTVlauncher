# Yogi TV Launcher

A fast, simple home screen for Android TV boxes and smart TVs. It has no ads and needs no internet.

![icon and banner](icon_preview.png)

- **Clocks on top:** English time and date, and Nepali time (Nepal time, Devanagari digits, बिहान / दिउँसो / साँझ / राति) with the Bikram Sambat date and weekday, e.g. २०८३ मंसिर २७, शनिबार
- **Big tiles:** each app shows its TV banner, or its icon on a coloured card. The rows are **Favourites**, **TV apps** and **Phone apps**
- **Works with the remote:** the focused tile grows and glows. BACK never leaves the launcher; it jumps back to the first tile
- **Favourites:** hold OK (or press MENU) on a tile for **Move / Remove / Hide / App info / Uninstall**. In Move mode, ◀ ▶ move the tile and OK finishes. Use the **＋** tile to add or remove favourites
- **Apps (▦):** every installed app in a grid. Hidden apps are shown faded there, and you can unhide them
- **Recently used:** the last apps you opened, in their own row (can be hidden or cleared)
- **Number keys:** 1–9 on the remote open your first nine favourites
- **TV inputs:** on TVs with HDMI or AV sockets, tiles to switch to them
- **Festivals:** the Nepali clock shows today's festival, or the days left to the next one (calculated, so a few may differ by a day from the official list)
- **Open when TV starts:** hold OK on an app to have it open by itself after the TV restarts
- **Idle clock:** after 5 minutes a dim, moving clock covers the home screen (Off / 2 / 5 / 10 minutes)
- **Free storage** is shown under the date, in red when it is low
- **Jump to a letter** in the Apps screen when there are many apps
- **Settings (⚙):** six backgrounds or the system wallpaper, Small / Medium / Large tiles, a 12- or 24-hour clock, whether to show the phone-apps row, and shortcuts to TV settings and the network
- **Light:** app art loads off the main thread into a small memory cache. It uses no Play services and no AndroidX UI libraries
- It also installs on phones (touch works) in landscape

The BS date and festival code comes from Yogi Patro (`Bs.kt`, `Astro.kt`, `Patro.kt`).

## Make it the TV's home screen

1. Install the APK (from the latest release, Yogi Store, or `adb install YogiTVLauncher.apk`).
2. Press the remote's **HOME** button. If the TV asks which app to use, pick **Yogi TV Launcher** and choose **Always**.
3. If it does not ask, open the launcher, then **⚙ → Make this the Home app** (on some TVs: Settings → Apps → Default apps → Home app).
4. Some Google TV and Fire TV devices never let you change the home app. There, open Yogi TV Launcher from the apps list instead. Or try this from a computer with adb (Android 7 and newer; some TVs still ignore it):

```
adb shell cmd package set-home-activity com.yogi.tvlauncher/.HomeActivity
```

Built by GitHub Actions: each push makes a signed release `vN` with `YogiTVLauncher.apk`.
