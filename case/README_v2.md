# Låda v2 – för kretskortet med rund huvuddel

Modell: `handkontroll_v2.py` (läser kortets kontur och knapplägen direkt från `../pcb/pcb.py`). Filer i `out_v2/`.
Ytter 77 × 193 × 24 mm, knapphattarna sticker upp 4 mm.

## Skriva ut (Bambu H2S, PLA/PETG, 0,2 mm)
| Fil | Orientering | Stöd |
|---|---|---|
| `underdel.stl` | botten nedåt | inget |
| `lock_utskrift.stl` | redan vänd (ovansidan nedåt) | inget |
| `knapp_*.stl` (10 st) | flänsen nedåt | inget |

## Montering
1. Batteriet (LiPo 603060) läggs tvärs i huvudet mellan hörnlisterna. Dra kablarna under kortet till XIAO:n.
2. Summern i ringen till vänster (ljudhål i botten), vibrationsmotorn i ringen till höger, längre ner i svansen.
3. Lägg kortet på stöden. Skruva fast det vid knapp 2–3 och vid XIAO:n med **2 st M2,5 × 6 självgängande**.
4. Pressa in **3 st M2,5-värmeinsatser** i lockets torn.
5. Lägg knapphattarna i locket underifrån. Haka i lockets två flikar i gaveln vid USB-C först och fäll ner locket.
6. Skruva ihop underifrån med **3 st M2,5 × 16** (två i huvudet, en vid knapp 1).

## Ändring dec 2026
USB-C-öppningen sitter för XIAO lödd platt mot kortet (USB-mitt 15,2 mm från botten).
`VARIANT=mindre python3 handkontroll_v2.py` bygger den mindre lådan (65 × 170 × 24 mm) till `out_mindre/`.
Kontrollerat mot krockar (dec 2026): summer max Ø12,2 × 6,5 mm (t.ex. PS1240), vibrationsmotor Ø10 × 2,7 mm, batteri max 6,3 mm tjockt, ben under kortet klippta till ~1,5 mm.

**Mindre (från 18 dec 2026):** batteriet är Electrokit 41033095, LiPo 3,7 V 620 mAh, 40,5 × 20 × 8,5 mm. Det ligger tvärs i huvudet i en ficka som går 1 mm ner i botten (21 × 41,5 mm, 1 mm botten kvar). Kortet ligger 1,2 mm högre än förut (undersida 12,2 mm), så lådan är 27,0 mm hög. Klipp bort BEC-kontakten och löd kablarna på XIAO:ns batteriplattor (röd BAT+, svart BAT−). Det finns plats för 1 mm skumtejp ovanpå batteriet, men inte under.

## Snäpplock (dec 2026)
Locket har en 4 mm djup kant med en liten vulst runt om som klickar i ett spår på insidan av väggen, som en matlåda. Inga hål eller skruvar syns.
Stäng: tryck ner locket runt om tills det klickar. Öppna: sätt ett mynt eller en nagel i skåran vid huvudets front och bänd upp.
Skriv ut locket i PETG om möjligt, upp och ner (`lock_utskrift.stl`).
Kretskortet skruvas fast i alla fem stöden med **5 st M2,5 × 6 självgängande** uppifrån, innan locket sätts på.
Batteriet: lägg en bit dubbelhäftande skumtejp (ca 1 mm) under och ovanpå så det inte skramlar.

## Knappstyrning (dec 2026)
Hålen i locket har 0,15 mm spel runt hattarna och en förhöjd krage (1,5 mm) runt varje knapp, så hatten styrs 4 mm i stället för 2,5 mm. Glappet uppåt är 0,15 mm.
Kraven är tajta: provskriv först en knapp och locket. Om en hatt kärvar, slipa hattens sida lätt eller be om ett större spel (CLR i handkontroll_v2.py).

## Remfäste (dec 2026)
Infällt remfäste under USB-C: en kanal (4,5 × 3 mm) in från gaveln möter ett hål (Ø3,5) i botten, med en 3 mm brygga emellan.
Trä in remmens tunna snodd-ögla i gaveln, dra ut den genom hålet i botten med en nål eller pincett, och för remmen genom öglan.
Fokus framåt: **Mindre**-varianten (`VARIANT=mindre`).

## Lock 4 mm (dec 2026)
Kragarna runt knapparna är borttagna (locket stod på dem vid utskrift → plattan hängde i luften). Locket är i stället 4 mm tjockt med plan ovansida: samma 4 mm styrning, skrivs ut upp och ner direkt på bädden utan stöd. Lådan blir 25,5 mm hög.
Utskriftsfiler: underdel.stl, lock.stl (redan vänt för utskrift), knapp_*.stl.

## Design (dec 2026)
Rundad botten (R3,5), mjuk midja (R10), V-skuggspår 0,6 mm i skarven, rundad lockkant (R2,8), skålade runda knappar (0,6 mm).
Utskrift för finish: lock med ovansidan ned på texturerad PEI-platta, underdel 0,12 mm lager, söm "baksida" (USB-änden), 3 väggar, matt filament. Två färger: mörk låda, ljusa knappar, orange PLAY.

## Antenn (dec 2026)
XIAO ESP32-S3 har ingen inbyggd antenn. Använd **Molex 206994-0100** (15,4 × 6,4 × 0,15 mm, 100 mm kabel med U.FL, Electrokit art. 41032988).
Den sitter stående på **högra innerväggen i skaftet, under kortet**, bredvid knapp 4–5, i en 0,3 mm djup ficka. Där ligger den utanför kortets jordplan (botten­lagret) och i underdelen, så ingen kabel går mellan lock och låda.
Montering, innan kortet läggs i:
1. Torka fickan med sprit. Dra av skyddspappret och tryck fast antennen i fickan med kabeländen mot USB-änden. Lödpunkten hamnar i den djupare avlastningen.
2. Lägg kabeln i spåret längs väggen bakåt och upp i den lodräta kanalen vid USB-änden.
3. Lägg överskottet som en lös ögla under kortet mot mitten, en bit från antennen. Fäst med en bit tejp. Ingen kabel får ligga ovanpå kortet under knapphattarna.
4. Lägg i kortet. Kabeln ska ligga kvar i kanalen när kortet passerar. Dra kabeln över kortkanten till XIAO:ns U.FL-kontakt (hörnet närmast knapp 5, D6-sidan) och tryck rakt ner tills det klickar.
Kontrollerat: ingen krock med kort, ben, vibrator eller lock. Väggen är minst 1,2 mm kvar bakom spåret.
