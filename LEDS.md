# Ambient LEDs behind the TV

The wall behind the TV takes the colours of whatever is on screen: the Home, a film, any app that is not copy-protected. The TV does all the work. No HDMI box, no Raspberry Pi, no computer left on.

<div align="center">
<img src="docs/leds-corner-test.jpg" alt="Corner test: red on the left, green above, blue on the right" width="720">
<br><sub>The corner test on a real Sony BRAVIA: red left, green top, blue right. The screen is blurred on purpose.</sub>
</div>

## What you need

| Part | What we used |
|---|---|
| Android TV with TVHome | Sony BRAVIA 49", Android 9 |
| LED strip | WS2812B, **5 V**, 60 LEDs per metre, 2.15 m |
| Board | Wemos D1 Mini (ESP8266) |
| Power for the strip | 5 V, 2 A |
| Power for the board | any phone charger and its USB cable |
| The rest | three wires for the strip, tape, a soldering iron or strip clips |

Strips marked 12 V or 24 V are a different thing: do not connect them to this circuit.

## 1. Stick the strip

One piece, on the back of the TV, a few centimetres from the edge. At the corners bend it gently, no need to cut. Then **count the LEDs on each side**: you need the numbers in step 4.

<div align="center"><img src="docs/leds-layout.png" alt="Strip path seen from behind: up the right side, along the top, down the left side" width="720"></div>

Only along the top works too: start from the left, looking at the screen.

## 2. Put WLED on the board

Do this **before** connecting the strip.

1. Plug the board into the computer and open **[install.wled.me](https://install.wled.me)** in Chrome or Edge. Pick the port, install, and give it your Wi-Fi (2.4 GHz).
2. Find the board's address: it is in the WLED app, or in your router's list of devices.
3. Give it the settings that worked for us. This needs only Python 3:

```bash
python3 tools/wled_setup.py <WLED_IP> --leds 129
```

It prints each setting before changing it. Use your own number of LEDs. If your power supply is not 2 A, add `--supply` with its milliamps.

<details>
<summary>By hand, from the WLED page</summary>

| Page | Setting | Value |
|---|---|---|
| LED Preferences | Length | your number of LEDs |
| LED Preferences | GPIO | 2 (it is D4 on the D1 Mini) |
| LED Preferences | Automatic brightness limiter | on |
| LED Preferences | Maximum PSU Current | 1000 mA |
| LED Preferences | Turn LEDs on after power up/reset | off |
| LED Preferences | Default target brightness | 155 |
| LED Preferences | Off Refresh | on |
| Sync Interfaces | Receive UDP realtime | on |
| Sync Interfaces | Timeout | 10000 ms |
| Sync Interfaces | Force max brightness | off |
| Sync Interfaces | Disable realtime gamma correction | on |

Restart the board afterwards.

</details>

> **Do not switch the current limit off.** 129 LEDs on full white would ask for about 7 A.

## 3. Connect the wires

Everything unplugged. Four connections:

<div align="center"><img src="docs/leds-wiring.png" alt="D4 to DIN, G to GND, power supply minus to GND, power supply plus to 5V" width="720"></div>

> **Power the strip first, the board last.** With the board on and the strip without power, the strip tries to feed itself through the data wire. That is most likely what froze ours.

## 4. Tell the TV

With TVHome [installed](README.md#install) and ADB connected:

```bash
adb shell appops set dev.stek.tvhome PROJECT_MEDIA allow   # otherwise Android asks at every start
adb shell am start -S -n dev.stek.tvhome/.MainActivity --ei ledsLeft 33 --ei ledsRight 33
```

Put your own numbers, left and right as seen from the sofa; both 0 if the strip is only along the top.

That is all. TVHome finds the board by itself, remembers it, and starts the LEDs whenever the Home comes up.

## Make it yours

| You want | Change |
|---|---|
| Less or more light | `wled_setup.py … --brightness 100` (20 to 255) |
| White skies softer or brighter | `WHITE` in [`Leds.kt`](app/src/main/java/dev/stek/tvhome/Leds.kt) (0.13) |
| Colours that follow faster or slower | `SPEED` in the same file (11, higher is faster) |

The first one takes about ten seconds. For the other two, build and install the app again.

## If something is wrong

| What you see | Look here |
|---|---|
| Nothing lights up | Is the strip's power supply really giving 5 V? Ours was not. |
| The board vanishes from the Wi-Fi | Unplug everything, then strip first, board last. Wait 20 seconds. |
| Black after changing WLED's settings | Restart the board. |
| Some LEDs lit with the TV off | Turn on Off Refresh, the setup script does it. We saw this once and are still testing the fix. |
| Colours on the wrong side | The strip starts at the other end, or the left and right numbers are swapped. |
| Red and green swapped | WLED, LED Preferences, Color Order. |
| Dark on Netflix and similar | Normal: protected video cannot be read. |
| A blue light on the board itself | It shares the data pin, software cannot turn it off. Black tape. |

## How it works

```mermaid
flowchart LR
    A[Screen] -->|mirrored| B[64×36 picture]
    B -->|edges| C[One colour per LED]
    C -->|Wi-Fi| D[Board and strip]
```

- **Soft but not late.** Each colour moves like a damped spring: it sets off gently, speeds up, and is 90% there in under 0.4 seconds.
- **Black bars are skipped**, so a widescreen film still lights the wall.
- **Whites are held down.** A white sky lights every LED at once and is blinding in a dark room; pure colours are left alone.

The code is one file, [`Leds.kt`](app/src/main/java/dev/stek/tvhome/Leds.kt).

## Tested, and not

- Tested on one TV: a Sony BRAVIA KD-49XE9005 with Android 9, WLED 16.0.1 on an ESP8266.
- Not tested: other TVs, newer Android versions, ESP32 boards, strips on all four sides (the bottom is not supported), more than 129 LEDs (the code allows 480).
- Once, after a long pause, the colours froze for about 20 minutes. We could not reproduce it; the app writes `held up` in the log if it happens.
