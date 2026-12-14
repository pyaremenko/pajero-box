# Notices: trademarks and third-party material

Pajero Box is an unofficial, non-commercial project. It is not affiliated with, endorsed by or sponsored by
Rockford Corporation, Mitsubishi Motors Corporation, Teyes, FYT or Hiworld Technology (Shenzhen) Co., Ltd. Product
and company names are used only to identify the hardware that the project works with.

The project code and documentation are distributed under the MIT license ([LICENSE](LICENSE)). The material
described below does not belong to the project, and the MIT license does not apply to it.

## Rockford Fosgate logo

"Rockford Fosgate" and the Rockford Fosgate logo are trademarks of Rockford Corporation. The release build of
Pajero Sound shows this logo in the side bar and uses it as the launcher icon in order to identify the factory
amplifier that the app controls. The logo files are not part of this repository. A build from source without
these files shows a text label and the default system icon, as described in the "branding" section of
`android/pajero-sound/build.gradle`. If the trademark owner requests removal of the logo, it will be replaced in
the next release.

## Hiworld stock firmware in the `.iap` files

The released files `PajeroBox-MT08-*.iap` contain the stock Hiworld MT08 firmware `H1H2MT083A-250722` with the
project patch appended. The patch adds about 2.6 KB of code, changes four call sites and replaces the version
string. The remaining 21.9 KB are Hiworld code without changes. This code is the property of Hiworld Technology
(Shenzhen) Co., Ltd., and the project grants no rights to it. Only the patch source in `fw/hiworld_mt08_patch/`
belongs to the project.

The repository does not contain the stock firmware file. A rebuild of the `.iap` files requires a copy of
`3416-H1H2MT083A-250722.iap` with the sha256 prefix `2a483f5f1f2f727d`, which `patch.py` checks. The procedure is
described in [docs/BUILD.md](docs/BUILD.md). The `.iap` files are intended for owners of a Hiworld MT08 canbox who
modify their own device at their own risk, as stated in the warranty disclaimer of the license.

## Inter font

The app includes the Inter typeface by The Inter Project Authors under the SIL Open Font License 1.1. The license
text is in [android/pajero-sound/FONT-LICENSE-Inter.txt](android/pajero-sound/FONT-LICENSE-Inter.txt).

## Third-party documents

The repository does not contain third-party manuals, pinout documents, service manuals or decompiled code. The
diagrams in `docs/images/` were drawn for this project on the basis of the sources listed in
[docs/SOURCES.md](docs/SOURCES.md).

## Other names

Mitsubishi, Pajero, Montero, Shogun and Delica are trademarks of Mitsubishi Motors Corporation. Teyes is a
trademark of its owner, and Dolby and Pro Logic are trademarks of Dolby Laboratories. These names indicate
compatibility only.
