# Kretskort för handkontrollen

Runt huvud (Ø72 mm) med PLAY i mitten, VOL+ / VOL− över och under, föregående / nästa till vänster och höger, och knapp 1–5 i en rad. XIAO sitter längst ner med USB-C i kanten.
Mått 72 × 188 mm, 2 lager. Ovansidan har signalerna, undersidan är en GND-yta.

Generera om: `python3 pcb.py` (kräver shapely och matplotlib). Ritningen kontrolleras automatiskt (avstånd 0,25 mm, 0,5 mm till kanten).

## Beställa (JLCPCB / PCBWay)
Ladda upp `out/fjarrkontroll_gerber.zip`. Inställningar: 2 lager, 1,6 mm, HASL, valfri färg. Kortets form följer med automatiskt.

## Komponenter (allt hålmonterat)
| Ref | Del | Kommentar |
|---|---|---|
| SW1–SW10 | Tryckknapp 12×12 mm (höjd 7,3) | Valfri vridning, de diagonala benen används |
| U1 | Seeed XIAO ESP32-S3 | På medföljande stiftlister. **Löd batterikablarna på XIAO:ns undersida innan den monteras.** |
| R1, R2 | 120 kΩ | Batterimätning (spänningsdelare 1:2) |
| R3, R4 | 100 Ω | Grind till MOSFET och summer |
| R5, R7 | 10 kΩ | Pull-up för volym- och spårbytesstegen |
| R6, R8 | 1 kΩ | VOL+ och NÄSTA (skiljer dem från VOL− och FÖREGÅENDE) |
| Q1 | 2N7000 (TO-92) | S överst, D nederst (märkt på kortet) |
| D1 | 1N4148 | Katodringen mot VIB+ (märkt på kortet) |
| BZ+/BZ− | Passiv piezosummer | Via kablar, kan sitta under kortet |
| VIB+/VIB− | Vibrationsmotor | Via kablar |
| BAT+ | Kabel från batteriets plus (efter strömbrytaren) | Används för batterimätningen |

Koppling (`firmware-hand`): D0–D4 knapp 1–5, D5 play, D8 volym (stege), D9 föregående/nästa (stege), D10 batteri, D6 vibration, D7 summer.
Kontrollera XIAO:ns benavstånd (2,54 mm, raderna 15,24 mm isär) innan du beställer.

## XIAO lödd platt (dec 2026)
XIAO ESP32-S3 löds direkt mot kortet utan plastlist (lösa stift eller stiftlist med plastdelen avdragen).
Kortet har ett urtag (4 × 5 mm) under XIAO:ns BAT+/BAT−-plattor: löd batterikablarna på XIAO:n först och för dem ner genom urtaget.
`pcb_mindre.py` → `out_mindre/` är den mindre varianten (60 × 165 mm, LiPo 602050 under huvudet).

## Mindre – slutgranskning (dec 2026)
- Styrhål Ø1,8 för B3F-knapparnas tappar (Omron datablad).
- Q1 = **2N7000TA (C107290)**, TO-92 med ben förformade till 2,54 mm (kortets avstånd). **Platt sida mot kortkanten** så att kroppen hamnar inåt och går fri från lockets kant även med förformade ben (upp till 7,7 mm hög). Ben 1 = S, CPL-rotation 90.
- **R9 120k** drar Q1:s gate till jord (motorn av vid sömn/start). Firmware håller dessutom D6 låg i sömnen.
- D1: ring (katod) mot 3V3, märkt K.
- XIAO VBAT/GND-plattor (Seeed fotavtryck platta 23/24) ligger över urtaget: VBAT närmast mitten, GND närmast USB.
