# Збирання з вихідного коду

## Інструменти

| Інструмент | Призначення |
|---|---|
| `arm-none-eabi-gcc` 12.x | компіляція латки (змінна `TC` задає префікс, наприклад `/usr/bin/arm-none-eabi-`) |
| Python 3.9 або новіший | `patch.py` і пакування `.iap` |
| пакет Python `unicorn` 2.x | емулятор і наскрізний тест (`pip install unicorn`) |
| JDK 17 і Android SDK 34 | застосунок (`./gradlew` у каталозі `android/`) |
| стоковий файл Hiworld `3416-H1H2MT083A-250722.iap` | основа для латки, якої немає в репозиторії (див. [NOTICE.md](../NOTICE.md)) |

Скрипт `patch.py` перевіряє sha256 стокового файлу (префікс `2a483f5f1f2f727d`) і кожен байт, який замінює, тому з
іншим файлом збирання зупиняється.

## Прошивка

```bash
make -C fw/hiworld_mt08_patch STOCK=/path/to/3416-H1H2MT083A-250722.iap          # межа 45 → build/pjb-mt08.iap
make -C fw/hiworld_mt08_patch STOCK=/path/to/3416-H1H2MT083A-250722.iap cap30    # межа 30 → build-cap30/pjb-mt08.iap
```

Збиранням керують змінні `PATCH_VER`, `CAP` і `CFLAGS_EXTRA`, наприклад
`CFLAGS_EXTRA="-DPATCH_MAX_VOL=30 -DPATCH_TONE_HDR=0x13"`. Збирання відтворюване, тож з тим самим стоковим файлом і
компілятором воно дає ті самі байти, що й реліз, і це перевіряють порівнянням sha256 із `SHA256SUMS.txt`.

## Тести в емуляторі

```bash
pip install unicorn
python3 -I tests/e2e_mt08_patch.py --stock /path/to/stock.iap
python3 -I tests/e2e_mt08_patch.py --stock /path/to/stock.iap --build-dir build-cap30 --max-vol 30
```

Тест перевіряє, що до першої команди канбокс надсилає ті самі байти, що й стокова прошивка, і що кожна команда дає
правильні кадри підсилювачу з урахуванням межі гучності. Він також охоплює повторну ініціалізацію, відлуння шини,
відповіді підсилювача `81 7E`, `85 7A` і `83 7C`, запит стану, кадр стану `7A`, збереження у флеш-пам'яті з
затримкою, ущільнення і заповнення сторінки, втрату живлення під час запису, команду `AF 5A` і перехід в оновлення
за командою `E0`.

Веб-стенд показує стан канбокса і шини та приймає з'єднання TCP від застосунку в емуляторі Android.

```bash
python3 -I emu/hiworld_f103/stand.py --stock /path/to/stock.iap --iap fw/hiworld_mt08_patch/build/pjb-mt08.iap
# http://localhost:8090; TCP-порт 7720 для android/mock-syu-ms (з емулятора Android адреса 10.0.2.2:7720)
```

## Застосунок

```bash
cd android
./gradlew :pajero-sound:testReleaseUnitTest       # модульні тести
./gradlew :pajero-sound:assembleRelease           # → pajero-sound/build/outputs/apk/release/
./gradlew :mock-syu-ms:assembleRelease            # імітація com.syu.ms для емулятора Android
```

Ключ підпису задає файл `android/keystore.properties`, який не зберігається в git.

```properties
storeFile=/absolute/path/pajero-box-release.jks
storePassword=…
keyAlias=pajero-box
keyPassword=…
```

Без цього файлу релізний APK підписується ключем debug, і таку збірку не можна встановити поверх офіційного
релізу. Офіційні релізи підписано ключем із сертифікатом SHA-256
`22:56:E8:9F:E2:D7:33:F9:28:E8:91:4A:1F:65:B6:CC:3F:DE:49:95:81:16:2D:30:5A:07:D1:FC:CB:CD:6D:FA`.

Файлів логотипа немає в репозиторії (див. [NOTICE.md](../NOTICE.md)), і без них застосунок показує текстову назву
та системну піктограму. Для збирання з логотипом файли `logo.png` і `logo_emblem.png` (512×512, білий на прозорому
тлі) розміщують у каталозі `android/pajero-sound/branding/`.

## Випуск релізу

```bash
STOCK=/path/to/stock.iap scripts/make-release.sh 0.7.0
```

Скрипт збирає обидві прошивки, запускає тести, збирає APK і PDF-інструкцію, обчислює `SHA256SUMS.txt` і створює
архів у каталозі `dist/<версія>/`. Команда `apksigner verify --print-certs` має показати сертифікат, наведений вище.
