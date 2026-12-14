# Pajero Sound

Pajero Sound is an Android app for the Teyes CC3, written in Kotlin with Jetpack Compose. It controls the factory
Rockford Fosgate amplifier through a patched Hiworld MT08 canbox and the 27-band Teyes DSP through the SOUND module
of `com.syu.ms`, and it does not need root access. The tabs and volume modes are described in
[docs/APP.md](../../docs/APP.md).

```bash
cd android
./gradlew :pajero-sound:testReleaseUnitTest :pajero-sound:assembleRelease
```

The signing key is configured in `android/keystore.properties`, as described in [docs/BUILD.md](../../docs/BUILD.md).
Without this file the release APK is signed with the debug key. The logo files `branding/logo.png` and
`branding/logo_emblem.png` (512×512, white on transparent) are not stored in git. The official release uses the
Rockford Fosgate logo to identify the amplifier, as stated in [NOTICE.md](../../NOTICE.md), and a build without
these files shows a text label and the system icon. The Inter font in `src/main/res/font/` is distributed under the
SIL OFL 1.1 ([FONT-LICENSE-Inter.txt](FONT-LICENSE-Inter.txt)). If SF Pro font files are placed in
`branding/fonts/`, the build uses them instead of Inter, and they are never included in the repository.

The supported canbox type is "Hiworld MT08 (patched)". The type "PajeroBox bridge (XP 2014)" belongs to an
experimental bridge board that is not part of this repository. The interface is in English and uses a black
background, dark surfaces `#1C1C1E` and `#2C2C2E`, the accent colour `#0A84FF` and touch targets of at least 64 dp.
It fits 1280×720 and 2000×1200 screens without scrolling.
