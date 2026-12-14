# Pajero Sound

Android app (Kotlin + Jetpack Compose) for the Teyes CC3: controls the factory Rockford Fosgate amplifier through a
patched Hiworld MT08 canbox and the Teyes 27-band DSP (com.syu.ms, SOUND module). No root. Screens and modes:
[../../docs/APP.md](../../docs/APP.md).

```bash
cd android
./gradlew :pajero-sound:testReleaseUnitTest :pajero-sound:assembleRelease
```

- **Signing:** `android/keystore.properties` (see [../../docs/BUILD.md](../../docs/BUILD.md)); without it the
  release APK is debug-signed.
- **Logo (optional, not in git):** `branding/logo.png` and `branding/logo_emblem.png` (512×512, white on
  transparent). The official release uses the Rockford Fosgate logo to identify the amplifier, see
  [../../NOTICE.md](../../NOTICE.md). Without the files the app shows a text label and the system icon.
- **Fonts:** Inter (SIL OFL 1.1, [FONT-LICENSE-Inter.txt](FONT-LICENSE-Inter.txt)) in `src/main/res/font/`. If you
  hold a licence for SF Pro on your platform, `branding/fonts/SF-Pro-*.otf` is used instead; it is never bundled.
- **Canbox types:** "Hiworld MT08 (patched)" is the supported path. "PajeroBox bridge (XP 2014)" is an experimental
  mode for a separate bridge board that is not part of this repository.
- **UI:** English, black background, Apple dark surfaces (`#1C1C1E` / `#2C2C2E`), accent `#0A84FF`, touch targets
  ≥ 64 dp; fits 1280×720 and 2000×1200 without scrolling.
