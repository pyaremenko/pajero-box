# Збірка з початкового коду

## Що потрібно

| Інструмент | Для чого |
|---|---|
| `arm-none-eabi-gcc` (12.x) | латка прошивки (`TC=` — префікс, напр. `/usr/bin/arm-none-eabi-`) |
| Python 3.9+ | `patch.py`, пакування `.iap` |
| Python `unicorn` 2.x | емулятор і e2e-тест (`pip install unicorn`) |
| JDK 17 + Android SDK 34 | апка (`./gradlew` у `android/`) |
| **Стоковий файл Hiworld** `3416-H1H2MT083A-250722.iap` | основа для латки (у репозиторії його немає — див. [NOTICE.md](../NOTICE.md)) |

`patch.py` перевіряє sha256 стокового файлу (`2a483f5f1f2f727d…`) і кожен байт, який замінює. З іншим файлом
збірка зупиниться.

## Прошивка

```bash
make -C fw/hiworld_mt08_patch STOCK=/path/to/3416-H1H2MT083A-250722.iap          # стеля 45 → build/pjb-mt08.iap
make -C fw/hiworld_mt08_patch STOCK=/path/to/3416-H1H2MT083A-250722.iap cap30    # стеля 30 → build-cap30/pjb-mt08.iap
```
Опції: `PATCH_VER`, `CAP`, `CFLAGS_EXTRA="-DPATCH_MAX_VOL=… -DPATCH_TONE_HDR=0x13"`.

Збірка відтворювана: з тим самим стоком і тулчейном виходять ті самі байти, що в релізі (порівняй sha256 з
`SHA256SUMS.txt` релізу).

## Тести в емуляторі

```bash
pip install unicorn
python3 -I tests/e2e_mt08_patch.py --stock /path/to/stock.iap                   # стеля 45
python3 -I tests/e2e_mt08_patch.py --stock /path/to/stock.iap --build-dir build-cap30 --max-vol 30
```
Що перевіряється: до першої команди коробка байт у байт стокова; кожна команда дає правильні кадри підсилювачу;
стеля гучності; повторна ініціалізація; ехо шини; відповіді підсилювача (`81 7E` / `85 7A` / `83 7C`), запит стану;
кадр стану `7A`; пам'ять у флеші (запис, debounce, ущільнення, повна сторінка, пропадання живлення під час
запису, `AF 5A`); перехід в оновлення по `E0`.

Живий стенд (веб-сторінка зі станом коробки й шини + TCP для апки в емуляторі Android):
```bash
python3 -I emu/hiworld_f103/stand.py --stock /path/to/stock.iap --iap fw/hiworld_mt08_patch/build/pjb-mt08.iap
# http://localhost:8090 ; TCP :7720 для android/mock-syu-ms (з емулятора Android: 10.0.2.2:7720)
```

## Апка

```bash
cd android
./gradlew :pajero-sound:testReleaseUnitTest       # юніт-тести
./gradlew :pajero-sound:assembleRelease           # → pajero-sound/build/outputs/apk/release/
./gradlew :mock-syu-ms:assembleRelease            # фейковий com.syu.ms для емулятора Android (лише для розробки)
```

**Підпис.** `android/keystore.properties` (не в git):
```properties
storeFile=/absolute/path/pajero-box-release.jks
storePassword=…
keyAlias=pajero-box
keyPassword=…
```
Без нього release-APK підписується debug-ключем (лише для власних тестів: оновити поверх офіційного релізу не
вийде). Офіційні релізи підписані ключем із SHA-256 сертифіката
`22:56:E8:9F:E2:D7:33:F9:28:E8:91:4A:1F:65:B6:CC:3F:DE:49:95:81:16:2D:30:5A:07:D1:FC:CB:CD:6D:FA`.

**Логотип.** Файли логотипа не в репозиторії (див. [NOTICE.md](../NOTICE.md)). Без них апка показує текстову
назву й системну іконку. Для власної збірки з логотипом: `android/pajero-sound/branding/logo.png` (+
`logo_emblem.png`, 512×512, білий на прозорому).

## Реліз

```bash
STOCK=/path/to/stock.iap scripts/make-release.sh 0.7.0
```
Збирає обидві прошивки, тести, APK, PDF-інструкцію, `SHA256SUMS.txt` і zip у `dist/<версія>/`. Перевірка
`apksigner verify --print-certs` має показати сертифікат вище.
