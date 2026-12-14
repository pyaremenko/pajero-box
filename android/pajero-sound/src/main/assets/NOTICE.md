# Notices: trademarks and third-party material

Pajero Box is an **unofficial, non-commercial hobby project**. It is not affiliated with, endorsed by, or
sponsored by Rockford Corporation, Mitsubishi Motors Corporation, Teyes, FYT, or Hiworld Technology (Shenzhen) Co.,
Ltd. All product and company names are used only to say what this project works with.

Our own code and documentation are under the MIT license ([LICENSE](LICENSE)). The items below are **not** ours and
are **not** under the MIT license.

## 1. Rockford Fosgate logo

- "Rockford Fosgate" and the Rockford Fosgate logo are trademarks of Rockford Corporation.
- The release build of Pajero Sound (the APK attached to GitHub releases) shows this logo in the side bar and uses
  it as the launcher icon. It is there **only to identify the amplifier the app controls** (the factory Rockford
  Fosgate amplifier of the Mitsubishi Pajero IV).
- The logo files are **not** in this repository and are **not** licensed under MIT. A build from source without them
  shows a plain text label and the system default icon (see `android/pajero-sound/build.gradle`, "branding").
- If you are the trademark owner and want the logo removed, open an issue: we will replace it in the next release.

## 2. Hiworld stock firmware inside the `.iap` files

- The released `PajeroBox-MT08-*.iap` files are the **stock Hiworld MT08 firmware `H1H2MT083A-250722`** with our
  small patch appended (about 2.6 KB of our code, 4 hooked call sites and the version string; the rest, about 21.9 KB, is Hiworld's code
  unchanged).
- The Hiworld code is the property of Hiworld Technology (Shenzhen) Co., Ltd. It is **not** under the MIT license and
  we grant no rights to it. Only the patch source in `fw/hiworld_mt08_patch/` is ours (MIT).
- The repository does **not** contain the stock firmware file. To rebuild the `.iap` yourself you need your own copy of
  `3416-H1H2MT083A-250722.iap` (sha256 `2a483f5f1f2f727d…`, checked by `patch.py`); see [docs/BUILD.md](docs/BUILD.md).
- The `.iap` is provided for owners of a Hiworld MT08 box who want to modify **their own device**. Use it at your own
  risk (see the warranty disclaimer in LICENSE).

## 3. Inter font

The app bundles the Inter typeface, © The Inter Project Authors, under the SIL Open Font License 1.1:
[android/pajero-sound/FONT-LICENSE-Inter.txt](android/pajero-sound/FONT-LICENSE-Inter.txt).

## 4. Documents and research by others

We do **not** redistribute third-party manuals, pinout PDFs, service manuals or decompiled code. The diagrams in
`docs/images/` are our own drawings based on those sources. The sources themselves are linked in
[docs/SOURCES.md](docs/SOURCES.md), with credit to their authors. The Hiworld `.iap` container format and the bootloader update flow
were documented in github.com/latonita/hiworld-custom-canbox.

## 5. Other names

Mitsubishi, Pajero, Montero, Shogun, Delica are trademarks of Mitsubishi Motors Corporation. Teyes is a trademark of
its owner. Dolby and Pro Logic are trademarks of Dolby Laboratories. These names describe compatibility only.
