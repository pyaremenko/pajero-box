<p align="center">
  <img src="docs/images/app-amp.png" width="760" alt="Pajero Sound on a Teyes CC3">
</p>

<h1 align="center">Pajero Box</h1>

<p align="center">
  Повне керування штатним підсилювачем <b>Rockford Fosgate</b> у <b>Mitsubishi Pajero IV</b> з магнітоли <b>Teyes CC3</b><br>
  фейдер · баланс · сабвуфер · бас/середні/високі · звукове поле · Dolby Pro Logic II — без root і без нової проводки
</p>

<p align="center">
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-MIT-0A84FF" alt="MIT"></a>
  <img src="https://img.shields.io/badge/status-tested%20in%20the%20car-30D158" alt="status">
  <img src="https://img.shields.io/badge/Teyes-CC3-1C1C1E" alt="Teyes CC3">
  <a href="README.en.md"><img src="https://img.shields.io/badge/lang-English-2C2C2E" alt="English"></a>
</p>

---

> ✅ **Стан:** перевірено на машині автора — Pajero IV 2007, Rockford 8701A222, Teyes CC3, Hiworld MT08: усе
> працює. Крім того, 77 автоматичних перевірок в емуляторі. Це поки одна машина: на інших почни зі збірки зі стелею
> гучності 30. Відкат — стоковим файлом тим самим способом.

## Навіщо

Після заміни штатної магнітоли на Teyes звук є, але **фейдер, баланс, саб і тембр не працюють**: підсилювач
Rockford має лише два аналогові входи, а весь звук (11 каналів) обробляє його власний DSP, яким керують тільки
цифрові команди по однопровідній шині. Канбокс із комплекту лише вмикає підсилювач на фіксованих налаштуваннях.

**Pajero Box** — це:

1. **Латка стокової прошивки канбокса Hiworld MT08** — коробка починає передавати налаштування підсилювачу,
   **сама зберігає їх у флеш-пам'яті** й відновлює при кожному ввімкненні, читає відповіді підсилювача й звітує
   магнітолі. CAN, кнопки керма, двері, оновлення — стоковий код Hiworld, без змін.
2. **Апка Pajero Sound** для Teyes — екран підсилювача, якого в Teyes для цього профілю немає: салон зверху з
   фейдером/балансом, тембр, саб, звукові поля, діагностика каналів, нейтралізація DSP Teyes.

![Схема](docs/images/system.svg)

## Що підтримується

| | |
|---|---|
| Авто | Mitsubishi Pajero IV **2006–2012** з Rockford Fosgate **8701A114 / 8701A222** (11 каналів) |
| Магнітола | Teyes CC3 (FYT), профіль **HIWORLD → Mitsubishi → Pajero 2011** |
| Канбокс | **Hiworld MT08** (`MT08.20 (GB)`, «Fit for: 11 Pajero»), прошивка `H1H2MT083A-250722` |
| Не підтримується | Pajero 2013+ (підсилювач 8701A475, IE-BUS); канбокси SimpleSoft / інші Hiworld |

## Платформа

| Шар | На чому працює |
|---|---|
| Магнітола | **Teyes CC3** — Android 10, платформа FYT (SoC UIS7862), екран 1280×720; CC3 2K — 2000×1200 |
| Сервіс Teyes | `com.syu.ms` 24.x і 26.x (перевірено на 26.0109), профіль HIWORLD → Mitsubishi → Pajero 2011 |
| Апка | Pajero Sound 0.7.0 — Kotlin + Jetpack Compose, Android 7+ (minSdk 24), без root, без інтернету |
| Канбокс | **Hiworld MT08** — MCU клас STM32F103 (Cortex-M3), стокова прошивка `H1H2MT083A-250722` + латка PJ5 (~2,6 КБ) |
| Шина | магнітола ↔ канбокс: UART 38400 8N1 · канбокс ↔ підсилювач: 1-провідна 12 В, 14100 8E1 |
| Підсилювач | **Rockford Fosgate 8701A222** (CV-0MW7B51-2), 11 каналів, DSP AKM AK7732 |
| Авто | **Mitsubishi Pajero IV (V98W) 2007** — машина, на якій усе перевірено |

## Скриншоти

**Teyes CC3, 1280×720**

| | |
|---|---|
| ![Amplifier](docs/images/app-amp.png) | ![Tone](docs/images/app-tone.png) |
| ![Channels](docs/images/app-channels.png) | ![Settings](docs/images/app-settings.png) |
| ![Teyes DSP](docs/images/app-dsp.png) | ![Diagnostics](docs/images/app-diag.png) |

**Teyes CC3 2K, 2000×1200** — той самий інтерфейс, без прокрутки

| | |
|---|---|
| ![Amplifier 2K](docs/images/app-2k-amp.png) | ![Settings 2K](docs/images/app-2k-settings.png) |
| ![Tone 2K](docs/images/app-2k-tone.png) | ![Channels 2K](docs/images/app-2k-channels.png) |

**Стенд прошивки** — стоковий образ MT08 + латка в емуляторі STM32F103: команди від апки, декодований стан
підсилювача, кадри на шині DATA і кадр стану `7A` для магнітоли.

![Firmware stand](docs/images/emu-stand.png)

## Швидкий старт

1. Завантаж останній [реліз](../../releases): `PajeroBox-MT08-PJ5-30.iap`, `PajeroSound-*.apk`, `SHA256SUMS.txt`.
2. Teyes → Налаштування → Заводські (**168**) → Original Car Agreement → **CAN box upgrade** → файл `.iap` → START.
3. Перевір «Про пристрій → CAN protocol version» = `H1H2MT083A-PJ5-30`.
4. Встанови APK, відкрий **Settings** — має з'явитись «Amplifier reports …».

Детально, з відкатом: **[docs/INSTALL.md](docs/INSTALL.md)** (у релізі також PDF).

## Документація

| | |
|---|---|
| [INSTALL](docs/INSTALL.md) | встановлення, як живуть налаштування, відкат |
| [APP](docs/APP.md) | екрани апки, режими гучності |
| [HARDWARE](docs/HARDWARE.md) | підсилювач, розпіновка роз'ємів, шина DATA, канбокс MT08, Teyes |
| [PROTOCOLS](docs/PROTOCOLS.md) | шина Rockford, команди латки, кадр стану, формат флешу, `.iap` |
| [CANBOXES](docs/CANBOXES.md) | які канбокси що вміють і чому MT08 |
| [RESEARCH](docs/RESEARCH.md) | як ми до цього дійшли, що перевірено, а що ні |
| [FAQ](docs/FAQ.md) | несправності |
| [BUILD](docs/BUILD.md) | збірка з коду, тести в емуляторі, реліз |
| [SOURCES](docs/SOURCES.md) | джерела |

## Структура репозиторію

```
fw/hiworld_mt08_patch/   латка (C + ARM-асемблер), patch.py — латання й перевірки
tools/hiworld_iap/       розпакування / пакування .iap Hiworld
emu/hiworld_f103/        емулятор STM32F103 для образу MT08 + живий веб-стенд
tests/e2e_mt08_patch.py  e2e-тест латки в емуляторі
android/pajero-sound/    апка (Kotlin + Jetpack Compose)
android/mock-syu-ms/     фейковий сервіс Teyes для емулятора Android (розробка)
docs/                    документація, власні схеми, скриншоти
scripts/                 збірка релізу, PDF-інструкція
```

## Ліцензія та торгові марки

Код і документація — **MIT** ([LICENSE](LICENSE)). Неофіційний некомерційний проєкт, не пов'язаний із Rockford
Corporation, Mitsubishi Motors, Teyes/FYT чи Hiworld.

- **Логотип Rockford Fosgate** у релізній апці — торгова марка Rockford Corporation, використаний лише щоб
  позначити підсилювач, яким керує апка. У репозиторії його немає, MIT на нього не поширюється.
- **Файли `.iap`** містять стокову прошивку Hiworld (її код не наш і не під MIT) з нашою латкою.
- Шрифт Inter — SIL OFL 1.1.

Подробиці: [NOTICE.md](NOTICE.md).
