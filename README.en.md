# Pajero Box

[Українська версія](README.md)

Pajero Box lets a Teyes CC3 head unit control the factory Rockford Fosgate amplifier of a Mitsubishi Pajero IV.
The project consists of a patch for the stock firmware of the Hiworld MT08 canbox and the Pajero Sound app for the
head unit. It needs no root access and no wiring changes.

The system has been tested in a 2007 Pajero IV with an 8701A222 amplifier, a Teyes CC3 head unit and a Hiworld
MT08 canbox. The patch also passes 77 automated checks in an emulator. Other cars have not been tested yet, so the
first run on another car should use the firmware build that limits the amplifier volume to 30.

## Problem

The 8701A222 amplifier has only two analog inputs, and its own DSP processes all 11 channels. This DSP accepts
commands only over a one-wire digital bus called DATA. After a Teyes head unit is installed, sound works, but
fader, balance, subwoofer and tone do not change, because the stock canbox sends fixed values to the amplifier.

The patch makes the canbox pass the head unit settings to the amplifier. The canbox stores these settings in its
own flash memory and applies them at every power-on. It also reads the replies of the amplifier and reports them
to the head unit. The other canbox functions remain Hiworld stock code, including CAN, the steering wheel buttons,
the door signals and the firmware update. The Pajero Sound app provides the amplifier screen that Teyes does not
have for the HIWORLD Pajero profile.

![Connection diagram](docs/images/system.svg)

## Supported devices

| Component | Model |
|---|---|
| Car | Mitsubishi Pajero IV 2006–2012 |
| Amplifier | Rockford Fosgate 8701A114 or 8701A222 (CV-0MW7B51), 11 channels |
| Head unit | Teyes CC3 (Android 10, FYT platform, UIS7862 SoC), 1280×720 or 2000×1200 screen |
| Teyes service | `com.syu.ms` 24.x or 26.x (tested on 26.0109), profile HIWORLD → Mitsubishi → Pajero 2011 |
| Canbox | Hiworld MT08 (STM32F103-class MCU), stock firmware `H1H2MT083A-250722` |
| App | Pajero Sound 0.7.0, Android 7 or newer |

The 8701A475 amplifier of 2013 and later cars uses the IE-BUS and is not supported. SimpleSoft canboxes and other
Hiworld models are not supported either.

## Installation

The firmware and app files are published on the [releases](../../releases) page. The firmware is installed from
the Teyes menu "Settings → Factory settings (password 168) → Original Car Agreement → CAN box upgrade". After a
restart, "About → CAN protocol version" shows `H1H2MT083A-PJ5-30` or `H1H2MT083A-PJ5-45`. After that the APK is
installed and the Settings tab is opened. The full guide with the rollback procedure is in
[docs/INSTALL.md](docs/INSTALL.md) in Ukrainian, and the release contains a PDF version of it. The protocol tables
in [docs/PROTOCOLS.md](docs/PROTOCOLS.md) and the diagrams in `docs/images/` can be read without knowledge of
Ukrainian.

## Screenshots

The first table shows the app tabs on a 1280×720 screen.

| | |
|---|---|
| ![Amplifier](docs/images/app-amp.png) | ![Tone](docs/images/app-tone.png) |
| ![Channels](docs/images/app-channels.png) | ![Settings](docs/images/app-settings.png) |
| ![Teyes DSP](docs/images/app-dsp.png) | ![Diagnostics](docs/images/app-diag.png) |

The second table shows the same tabs on the 2000×1200 screen of the Teyes CC3 2K.

| | |
|---|---|
| ![Amplifier 2K](docs/images/app-2k-amp.png) | ![Settings 2K](docs/images/app-2k-settings.png) |
| ![Tone 2K](docs/images/app-2k-tone.png) | ![Channels 2K](docs/images/app-2k-channels.png) |

The firmware stand runs the stock MT08 image with the patch in an STM32F103 emulator. It shows the commands from
the app, the decoded amplifier state, the frames on the DATA bus and the status frame that the canbox sends to the
head unit.

![Firmware stand](docs/images/emu-stand.png)

## Operation

Teyes converts the call `cmd(1, {item, value})` of its canbox service into the Hiworld frame
`5A A5 02 1B item value CS` on the canbox UART. The stock MT08 firmware ignores command `1B`. The patch adds about
2.6 KB of code to the image and hooks four calls of the stock code. It converts items `A0` to `A9` into Rockford
bus frames. The frame `21 VV FF BB 00` carries volume, fader and balance, and the frame `23 ab cd ef gh` carries
tone, subwoofer, sound field, equaliser and Pro Logic II position. The patch saves the values as 16-byte records in
flash page `0x0801F400` and inserts them into the stock start-up frames. It parses the acknowledgements and the
state reply of the amplifier and sends the frame `5A A5 18 7A …` once per second. Teyes ignores this frame, and the
app reads it from the raw UART data that the Teyes service forwards. Before the first patch command arrives, the
canbox sends exactly the same bytes as the stock firmware.

## License and trademarks

The project code and documentation are distributed under the MIT license ([LICENSE](LICENSE)). The project is
unofficial and non-commercial and is not affiliated with Rockford Corporation, Mitsubishi Motors, Teyes, FYT or
Hiworld. The Rockford Fosgate logo in the released app is a trademark of Rockford Corporation and identifies the
amplifier that the app controls. The logo is not part of this repository, and the MIT license does not apply to
it. The `.iap` files contain Hiworld stock firmware, which does not belong to the project and is not distributed
under the MIT license. The Inter font is distributed under the SIL OFL 1.1, and details on all third-party material
are given in [NOTICE.md](NOTICE.md).
