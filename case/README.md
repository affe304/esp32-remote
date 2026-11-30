# Låda för handkontrollen

Modell i CadQuery: `handkontroll.py` (kör `python3 handkontroll.py`, filerna hamnar i `out/`).
Ytter: 90,8 × 110,8 × 28,3 mm, knapphattarna sticker upp 4 mm.

## Skriva ut (Bambu H2S, PLA/PETG, 0,2 mm lager)
| Fil | Orientering | Stöd |
|---|---|---|
| `out/underdel.stl` | som den ligger (botten nedåt) | inget (USB-hålet är rundat) |
| `out/lock_utskrift.stl` | ovansidan nedåt (redan vänd) | inget |
| `out/knapp_*.stl` (8 st) | flänsen nedåt | inget |

Tips: skriv ut knapparna i olika färger. Prickarna på appknapparna (1–5) och symbolerna på play/volym är upphöjda för att kännas.

## Montering
1. Löd de 8 tryckknapparna på hålkortet (7×9 cm) enligt `knapplacering.svg`. Mått från kortets mitt, rutnät 2,54 mm.
2. Koppla enligt `firmware-hand/src/main.cpp` (varje knapp mellan stift och GND).
3. Batteriet läggs under kortet, XIAO i vaggan vid nedre gaveln med USB-C mot hålet. Antennen klistras mot en innervägg.
4. Summern i ringen till vänster (ljudhål i botten), vibrationsmotorn i ringen till höger.
5. Pressa in 4 st M3-värmeinsatser i lockets skruvtorn.
6. Lägg knapphattarna i lockets hål underifrån, lägg på locket och skruva ihop underifrån med M3×8.
