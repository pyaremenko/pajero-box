<p align="center">
  <img src="docs/images/app-amp.png" width="760" alt="Pajero Sound on a Teyes CC3">
</p>

<h1 align="center">Pajero Box</h1>

<p align="center">
  Full control of the factory <b>Rockford Fosgate</b> amplifier in the <b>Mitsubishi Pajero IV</b> from a <b>Teyes CC3</b> head unit<br>
  fader · balance · subwoofer · bass/mid/treble · sound field · Dolby Pro Logic II — no root, no new wiring
</p>

<p align="center">
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-MIT-0A84FF" alt="MIT"></a>
  <img src="https://img.shields.io/badge/status-tested%20in%20the%20car-30D158" alt="status">
  <a href="README.md"><img src="https://img.shields.io/badge/мова-українська-2C2C2E" alt="Ukrainian"></a>
</p>

---

> ✅ **Status:** tested in the author's car (Pajero IV 2007, Rockford 8701A222, Teyes CC3, Hiworld MT08): it works.
> It also passes 77 automated checks in an emulator. That is one car so far: on yours, start with the build capped at
> volume 30. You can roll back by flashing the stock file the same way.

## Why

With an aftermarket Teyes head unit the sound works, but **fader, balance, subwoofer and tone do nothing**: the
Rockford amplifier has only two analog inputs, and all 11 channels are processed by its own DSP, which only
listens to digital commands on a one-wire bus. The canbox in the kit just switches the amp on with fixed settings.

**Pajero Box** is:

1. **A patch for the stock Hiworld MT08 canbox firmware.** The box passes your settings to the amplifier,
   **stores them in its own flash** and restores them at every power-on. It also reads the amplifier's replies and
   reports them to the head unit. CAN, steering buttons, doors and updates stay Hiworld's stock code, unchanged.
2. **The Pajero Sound app** for Teyes: the amplifier screen that Teyes lacks for this profile. It has a top-down
   cabin view with fader/balance, tone, subwoofer, sound fields, channel diagnostics and a Teyes DSP neutraliser.

![System](docs/images/system.svg)

## Supported

| | |
|---|---|
| Car | Mitsubishi Pajero IV **2006–2012** with Rockford Fosgate **8701A114 / 8701A222** (11 channels) |
| Head unit | Teyes CC3 (FYT), profile **HIWORLD → Mitsubishi → Pajero 2011** |
| Canbox | **Hiworld MT08** (`MT08.20 (GB)`, "Fit for: 11 Pajero"), firmware `H1H2MT083A-250722` |
| Not supported | Pajero 2013+ (amp 8701A475, IE-BUS); SimpleSoft and other Hiworld boxes |

## Platform

| Layer | Runs on |
|---|---|
| Head unit | **Teyes CC3** — Android 10, FYT platform (UIS7862 SoC), 1280×720 screen; CC3 2K — 2000×1200 |
| Teyes service | `com.syu.ms` 24.x and 26.x (tested on 26.0109), profile HIWORLD → Mitsubishi → Pajero 2011 |
| App | Pajero Sound 0.7.0 — Kotlin + Jetpack Compose, Android 7+ (minSdk 24), no root, no internet permission |
| Canbox | **Hiworld MT08** — STM32F103-class MCU (Cortex-M3), stock firmware `H1H2MT083A-250722` + PJ5 patch (~2.6 KB) |
| Buses | head unit ↔ canbox: UART 38400 8N1 · canbox ↔ amp: one-wire 12 V, 14100 8E1 |
| Amplifier | **Rockford Fosgate 8701A222** (CV-0MW7B51-2), 11 channels, AKM AK7732 DSP |
| Car | **Mitsubishi Pajero IV (V98W) 2007** — the car it was tested in |

## Screenshots

**Teyes CC3, 1280×720**

| | |
|---|---|
| ![Amplifier](docs/images/app-amp.png) | ![Tone](docs/images/app-tone.png) |
| ![Channels](docs/images/app-channels.png) | ![Settings](docs/images/app-settings.png) |
| ![Teyes DSP](docs/images/app-dsp.png) | ![Diagnostics](docs/images/app-diag.png) |

**Teyes CC3 2K, 2000×1200** — same UI, no scrolling

| | |
|---|---|
| ![Amplifier 2K](docs/images/app-2k-amp.png) | ![Settings 2K](docs/images/app-2k-settings.png) |
| ![Tone 2K](docs/images/app-2k-tone.png) | ![Channels 2K](docs/images/app-2k-channels.png) |

**Firmware stand** — the stock MT08 image + patch in the STM32F103 emulator: commands from the app, decoded amp
state, frames on the DATA bus and the `7A` status frame to the head unit.

![Firmware stand](docs/images/emu-stand.png)

## Quick start

1. Download the latest [release](../../releases): `PajeroBox-MT08-PJ5-30.iap`, `PajeroSound-*.apk`, `SHA256SUMS.txt`.
2. Teyes → Settings → Factory (**168**) → Original Car Agreement → **CAN box upgrade** → pick the `.iap` → START.
3. Check About → CAN protocol version = `H1H2MT083A-PJ5-30`.
4. Install the APK and open **Settings**: it should show "Amplifier reports …".

The detailed guide (in Ukrainian), including rollback, is in [docs/INSTALL.md](docs/INSTALL.md). The release also
contains it as a PDF. The protocol tables in [docs/PROTOCOLS.md](docs/PROTOCOLS.md) and the diagrams in
`docs/images/` are language-neutral.

## How it works, in one paragraph

Teyes sends `cmd(1, {item, value})` to its canbox service, which becomes the Hiworld frame
`5A A5 02 1B item value CS` on the canbox UART. The stock MT08 firmware ignores `1B`. Our patch, about 2.6 KB
appended to the image plus 4 hooked calls, turns items `A0..A9` into Rockford bus frames:
`21 VV FF BB 00` (volume/fader/balance) and `23 ab cd ef gh` (tone, subwoofer, sound field, EQ, PL II position).
It saves them as 16-byte records in flash page `0x0801F400` and replays them in the stock start-up frames. It also
parses the amplifier's acknowledgements and the state reply, and sends `5A A5 18 7A …` once a second.
Teyes ignores that frame; the app reads it through the raw UART tap. Until the first patch command arrives, the
box behaves exactly like the stock box, byte for byte.

## License and trademarks

Code and documentation: **MIT** ([LICENSE](LICENSE)). This is an unofficial, non-commercial project, not
affiliated with Rockford Corporation, Mitsubishi Motors, Teyes/FYT or Hiworld.

- The **Rockford Fosgate logo** in the released app is a trademark of Rockford Corporation. It is used only to
  identify the amplifier the app controls. It is not in this repository and is not covered by MIT.
- The **`.iap` files** contain Hiworld's stock firmware with our patch. Hiworld's code is not ours and is not
  under MIT.
- The Inter font is licensed under SIL OFL 1.1.

See [NOTICE.md](NOTICE.md).
