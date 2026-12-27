<div align="center">

# TVHome

**A fast, good-looking Home screen for cheap Android TVs, with search, playback and ambient LEDs that follow the screen.**

![License: MIT](https://img.shields.io/badge/license-MIT-blue)
![Kotlin](https://img.shields.io/badge/Kotlin-Android%20TV-7F52FF)
![Android 9+](https://img.shields.io/badge/Android%209%2B-TV-3DDC84)
![WLED](https://img.shields.io/badge/LEDs-WLED-E8590C)

<img src="docs/leds-live.webp" alt="TVHome on a TV, with the wall behind it lit by the colours on screen" width="860">
<br><sub>Simulation, drawn with the same maths the app uses. <a href="LEDS.md">Here is the real one.</a></sub>

</div>

## What it is

The Home that ships with a budget Android TV is slow and full of ads. TVHome replaces it with one screen: a fan of cards with what you were watching, your apps, and what is new. Pick a title and it plays.

Everything runs on the TV: **no subscription, no server, no computer on the side.**

## Ambient LEDs

Stick an LED strip behind the TV and the wall takes the colours of the screen, in every app that is not copy-protected. There is no extra box: the TV reads its own screen and sends the colours over Wi-Fi to a small [WLED](https://kno.wled.ge) board.

<div align="center"><img src="docs/leds-pixels.webp" alt="The TV keeps a tiny 64 by 36 pixel copy of its screen. Each of the 129 LEDs takes the average colour of the 24 pixels next to it." width="760"></div>

You need a WS2812B strip, a D1 Mini, a 5 V power supply and four wires.

**→ [Build it: parts, wiring, settings](LEDS.md)**

<div align="center"><a href="LEDS.md"><img src="docs/leds-wiring.png" alt="Wiring: D1 Mini, LED strip and power supply" width="620"></a></div>

## The Home

<div align="center">
<img src="docs/demo.gif" alt="Browsing the fan: smooth section changes and film previews" width="760">
<br><sub>Recorded on a real TV.</sub>
</div>

- **← →** browse, **↑ ↓** change section, **hold OK** to move or hide a card.
- **Search** the whole catalogue, also by voice: "cerca *Matrix* su TV home".
- **The player** resumes where you stopped, offers the next episode and survives weak Wi-Fi.
- **Night sound**: dialogue stays audible, explosions don't wake the house.

<div align="center">
<img src="docs/search.jpg" alt="Search" width="420"> <img src="docs/detail.jpg" alt="Title page" width="420">
</div>

## Install

You need a TV with Android 9 or newer, [ADB](https://developer.android.com/tools/adb) on your computer, and network debugging switched on in the TV's Developer options.

**1. Build it**

```bash
git clone https://github.com/stekblog/TV-Home.git && cd TV-Home
echo "sdk.dir=/path/to/android/sdk" > local.properties   # your own SDK path
./gradlew :app:assembleDebug
```

**2. Install it**

```bash
adb connect <TV_IP>:5555
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell pm grant dev.stek.tvhome android.permission.ACCESS_FINE_LOCATION   # to read the Wi-Fi name
adb shell pm grant dev.stek.tvhome android.permission.WRITE_SECURE_SETTINGS  # to keep voice search on
```

**3. Make it the Home.** Press the Home button and pick TVHome. If the TV keeps going back to its own launcher, switch that off:

```bash
adb shell pm disable-user --user 0 com.google.android.tvlauncher   # the name varies by brand
adb shell pm enable com.google.android.tvlauncher                  # to undo
```

**4. LEDs, if you want them:** [LEDS.md](LEDS.md).

To go back, open the Settings card and choose to remove TVHome: it turns the TV's own Home back on first. We tried it on a Sony up to the last screen, not the final uninstall. On a Sony, `TV_IP=<TV_IP> ./sony-restore.sh` also re-enables the system apps.

<div align="center">
<a href="docs/leds-sizes.webp"><img src="docs/leds-sizes.webp" alt="Two ways to place the strip on a 109 by 62.5 cm TV. Three sides, TV on a stand: 55, 105 and 55 cm, 129 LEDs. Four sides, TV on the wall: 57, 103, 57 and 103 cm, 192 LEDs, not in the app yet." width="640"></a>
</div>

## Good to know

- Tested on two TVs: a TCL (Android 11, 1 GB) and a Sony BRAVIA (Android 9, 2 GB). The LEDs only on the Sony.
- The interface is in **Italian**. To translate it, give the `.kt` files and `strings.xml` to any AI assistant and ask for the visible text only.
- Titles and streams come from StreamingCommunity, a third-party site: it can move, change or go offline without notice.
- Some files don't suit the TCL's video chip; there TVHome falls back to software decoding, 720p at most.
- Voice search depends on how the Google Assistant shows a command, so an Assistant update can break it.
- Don't install an update while a film is playing.

## How it works

```mermaid
flowchart LR
    A[Home / Search] -->|title| B[Sc.kt]
    B -->|catalogue, search| C[Site]
    B -->|stream| D[Player]
    D --> E[Screen]
    E -->|edge colours, Wi-Fi| F[LEDs behind the TV]
```

| File | What it does |
|---|---|
| `MainActivity.kt`, `Ui.kt` | the Home: cards, sections, remote |
| `Leds.kt` | reads the screen, drives the LEDs |
| `Sc.kt` | finds the site, catalogue, streams |
| `PlayerActivity.kt` | player, retries, night sound |
| `SearchActivity.kt`, `Voice.kt` | search, by keyboard and by voice |
| `DetailActivity.kt`, `Store.kt` | title page, continue watching |
| `Restore.kt`, `sony-restore.sh` | the way back to the TV's own Home |
| `tools/wled_setup.py` | sets up the LED board |

## Legal

TVHome hosts no content. It is a client for a third-party website, and what you watch with it is your responsibility under the laws of your country. It is not affiliated with TCL, Sony, Google or any streaming service.

[MIT](LICENSE). The Sora font is bundled under the SIL Open Font License. The space picture in the LED drawing is by NASA, ESA, CSA, STScI.
