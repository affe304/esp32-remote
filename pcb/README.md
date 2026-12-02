# Kretskort för handkontrollen

Runt huvud (Ø64 mm) med PLAY i mitten och VOL+ / VOL−, och knapp 1–5 i en rad. XIAO sitter längst ner med USB-C i kanten.
Mått 64 × 184 mm, 2 lager. Ovansidan har signalerna, undersidan är en GND-yta.

Generera om: `python3 pcb.py` (kräver shapely och matplotlib). Ritningen kontrolleras automatiskt (avstånd 0,25 mm, 0,5 mm till kanten).

## Beställa (JLCPCB / PCBWay)
Ladda upp `out/fjarrkontroll_gerber.zip`. Inställningar: 2 lager, 1,6 mm, HASL, valfri färg. Kortets form följer med automatiskt.

## Komponenter (allt hålmonterat)
| Ref | Del | Kommentar |
|---|---|---|
| SW1–SW8 | Tryckknapp 12×12 mm (höjd 7,3) | Valfri vridning, de diagonala benen används |
| U1 | Seeed XIAO ESP32-S3 | På medföljande stiftlister. **Löd batterikablarna på XIAO:ns undersida innan den monteras.** |
| R1, R2 | 220 kΩ | Batterimätning |
| R3, R4 | 100 Ω | Grind till MOSFET och summer |
| Q1 | 2N7000 (TO-92) | S överst, D nederst (märkt på kortet) |
| D1 | 1N4148 | Katodringen mot VIB+ (märkt på kortet) |
| BZ+/BZ− | Passiv piezosummer | Via kablar, kan sitta under kortet |
| VIB+/VIB− | Vibrationsmotor | Via kablar |
| BAT+ | Kabel från batteriets plus (efter strömbrytaren) | Används för batterimätningen |

Kopplingen är densamma som i `firmware-hand` (D0–D4 knapp 1–5, D5 play, D8 vol−, D9 vol+, D10 batteri, D6 vibration, D7 summer).
Kontrollera XIAO:ns benavstånd (2,54 mm, raderna 15,24 mm isär) innan du beställer.
