# ESP32-fjärrkontroll för Android

Freenove FNK0104S (ESP32-S3, 4" touch) som Bluetooth-tangentbord med fem snabbvalsknappar
och en medierad. Knapparnas namn, färg och genväg ställs in från telefonen.

| Mapp | Innehåll |
|---|---|
| `firmware/` | PlatformIO-projekt för ESP32:an |
| `android/` | Android-appen (Kotlin + Compose) |
| `web/` | Samma inställningar som webbsida (Web Bluetooth, Chrome) |

## Installera appen
Senaste versionen:
**https://github.com/affe304/esp32-remote/releases/latest/download/fjarrkontroll.apk**

Öppna länken på telefonen, ladda ner och installera (tillåt "okända källor" första gången).
Varje ändring i `android/` bygger en ny APK automatiskt via GitHub Actions.

## Firmware
Flasha `fjarrkontroll_merged_0x0.bin` (under Releases eller byggd själv) till adress `0x0`,
t.ex. med https://espressif.github.io/esptool-js/

## Bluetooth-protokoll
Tjänst `6e7f0001-8a4b-4d2c-9a1e-2b3c4d5e6f70`, karakteristik `6e7f0002-…`
- Läs: fem rader `namn;RRGGBB;modifierare;tangent(hex)`
- Skriv: `SET n;namn;RRGGBB;mod;tangent`, `TEST n`, `RESET`

Signeringsnyckeln (`android/app/release.jks`) ligger i repot för att nya versioner ska kunna
installeras ovanpå gamla. Den är bara till för privat bruk.
