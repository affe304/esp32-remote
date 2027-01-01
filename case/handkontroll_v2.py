"""
Låda v2 för kretskortet "Fjärrkontroll v2" (runt huvud + knapp 1-5 i rad), med batterifack för LiPo 603060.
Kör: python3 handkontroll_v2.py  ->  STL i out_v2/
Mått i mm. Z=0 = lådans undersida. Kretskortets koordinater (y nedåt) vänds till Y uppåt i modellen.
"""
import os, sys, math
import cadquery as cq
from shapely.geometry import Point, Polygon
from shapely.affinity import scale as sscale

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "pcb"))
VARIANT = os.environ.get("VARIANT", "nu")       # "nu" eller "mindre"
MINDRE = VARIANT == "mindre"
if MINDRE:
    import pcb_mindre as pcb  # noqa: E402
else:
    import pcb  # noqa: E402  (kortets kontur, knappar och hål)

FIN = MINDRE and os.environ.get("FIN", "0") == "1"   # fin finish: släta 60°-faser och äkta bågar i ytterkonturen
OUT = ("out_mindre_fin" if FIN else "out_mindre") if MINDRE else "out_v2"
WALL = 2.2
BASE_CH = 2.5        # 45° fas runt botten (skrivs ut utan överhäng)
LID_CH = 1.8         # 45° fas på lockets överkant
REVEAL = 0.6         # V-spår i skarven lock/låda
DISH = 0.6           # skålade knapptoppar (djup)
GAP = 0.5            # spel mellan kort och vägg
FLOOR = 2.0
BOARD_Z = 11.0       # kortets undersida (batteri + benlängd under)
if VARIANT == "mindre":
    # Electrokit 41033095 (Akyga LP852040), LiPo 620 mAh: 40,5 x 20 x 8,5 mm. Fickan går 1 mm ner i botten
    # (1 mm botten kvar under batteriet) och kortet ligger 1,2 mm högre än förut: 1 + 8,5 + 2,7 mm för stiften.
    BATT_T, BATT_POCKET = 8.5, 1.0
    BOARD_Z = FLOOR - BATT_POCKET + BATT_T + 2.7
BOARD_T = 1.6
SW_H = 7.3           # Omron B3F-4055
ACT_Z = BOARD_Z + BOARD_T + SW_H
CAP_FLANGE = 1.5
LID_Z = ACT_Z + CAP_FLANGE + 0.4         # spel uppåt: tål knapp 7,3 ±0,2 mm + kortets tolerans utan att knappen trycks in (förväg min 0,2 mm)
LID_T = 4.0                               # tjockt lock = 4 mm styrning för knapparna, plan ovansida (skrivs ut upp och ner utan stöd)
TOP_Z = LID_Z + LID_T
COLLAR_H, COLLAR_W = 0.0, 1.2           # inga kragar (de gav överhäng vid utskrift)
CAP_TOP = TOP_Z + COLLAR_H + 3.0
POCKET = 4.0, 2.0                        # försänkning undertill i varje knapphatt: 4 x 4 mm, 2 mm djup (rum för switchens tapp)
CLR = 0.35                               # radiellt spel hatt-hål
# Skyddsram: en ring längs lockets kant som sticker upp 1 mm över knapptopparna, så att knapparna inte trycks in
# (limmas i ett spår i locket; skrivs ut separat med tungan uppåt)
RING_IN, RING_W = 2.0, 1.8               # ringens avstånd från lockets ytterkant och bredd
RING_TOP = 1.0                           # ringen når så här mycket över knapptopparna
TONGUE_W, TONGUE_H = 1.0, 0.6            # tunga på ringens undersida
GROOVE_W, GROOVE_D = 1.2, 0.8            # spår i locket (0,1 mm spel per sida, 0,2 mm djupare)

# Kortets kontur i modellens koordinater (Y uppåt)
BOARD = sscale(pcb.BOARD, 1, -1, origin=(0, 0)).simplify(0.03)
NECK_R = 10.0                                   # radie i övergången huvud–skaft
BOARD_FULL = Polygon(BOARD.exterior)          # utan urtag, för lådans väggar
OUTER = BOARD_FULL.buffer(GAP + WALL, 32).buffer(NECK_R, 32).buffer(-NECK_R, 32).simplify(0.03)   # mjuk midja
INNER = BOARD_FULL.buffer(GAP, 32).simplify(0.03)


def P(x, y):
    return (x, -y)


def extrude_poly(poly, h, z0=0.0):
    pts = list(poly.exterior.coords)[:-1]
    wp = cq.Workplane("XY").workplane(offset=z0).polyline(pts).close().extrude(h)
    for hole in poly.interiors:
        hp = list(hole.coords)[:-1]
        wp = wp.cut(cq.Workplane("XY").workplane(offset=z0 - 0.1).polyline(hp).close().extrude(h + 0.2))
    return wp


def shaped_slab(poly, z0, z1, r_bot=0.0, r_top=0.0, ch_bot=0.0, ch_top=0.0, step=0.2):
    """Extruderad kontur med rundad/fasad under- och överkant, byggd i skikt (samma upplösning som skrivaren)."""
    def inset(zc):
        d = 0.0
        if r_bot > 0 and zc - z0 < r_bot:
            t = r_bot - (zc - z0)
            d = max(d, r_bot - math.sqrt(max(r_bot ** 2 - t ** 2, 0)))
        if r_top > 0 and z1 - zc < r_top:
            t = r_top - (z1 - zc)
            d = max(d, r_top - math.sqrt(max(r_top ** 2 - t ** 2, 0)))
        if ch_bot > 0 and zc - z0 < ch_bot:
            d = max(d, ch_bot - (zc - z0))
        if ch_top > 0 and z1 - zc < ch_top:
            d = max(d, ch_top - (z1 - zc))
        return round(d, 3)
    n = max(1, int(round((z1 - z0) / step)))
    zs = [z0 + (z1 - z0) * i / n for i in range(n + 1)]
    runs = []
    for i in range(n):
        d = inset((zs[i] + zs[i + 1]) / 2)
        if runs and abs(runs[-1][2] - d) < 1e-6:
            runs[-1][1] = zs[i + 1]
        else:
            runs.append([zs[i], zs[i + 1], d])
    solid = None
    for (a, b, d) in runs:
        sl = extrude_poly(poly.buffer(-d, 32) if d > 0 else poly, b - a, a)
        solid = sl if solid is None else solid.union(sl)
    return solid


# --- Fin finish (FIN=1) ---------------------------------------------------------------------------
# Faserna är släta ytor i stället för 0,2 mm-trappsteg och står 60° från byggplattan i stället för 45°:
# varje lager hänger då ut 0,58 x lagerhöjden i stället för 1,0 x. Samma yttermått och passform som förut.
# Höjderna går jämnt ut med första lager 0,2 + 0,12 mm-lager.
FIN_BASE = (1.64, 2.84)     # underdelens bottenkant: bredd, höjd
FIN_LID = (1.15, 2.0)      # lockets överkant: bredd, höjd
FIN_HOLE = (0.32, 0.56)     # knapphålens kant mot plattan (annars ger första lagret en vass läpp)
FIN_RING = (0.5, 0.87)     # skyddsramens överkant, båda sidor
FIN_FOOT = (0.2, 0.35)     # skyddsramens limsida


def outer_wire(d, z):
    """Ytterkonturen d mm innanför utsidan, av äkta bågar och linjer (huvud, mjuk midja, skaft)."""
    o = GAP + WALL
    R, hw, yb, rc, rn = pcb.HEAD_R + o - d, pcb.TAIL_W / 2 + o - d, -(pcb.TAIL_END + o) + d, 3.0 + o - d, NECK_R + d
    cx = hw + rn
    cy = -math.sqrt((R + rn) ** 2 - cx ** 2)
    tx, ty = cx * R / (R + rn), cy * R / (R + rn)
    a = math.atan2(ty - cy, tx - cx)                      # midjans båge: från huvudet till skaftet
    am = (a + math.pi) / 2
    nm = (cx + rn * math.cos(am), cy + rn * math.sin(am))
    k = rc * (1 - math.sqrt(0.5))
    w = (cq.Workplane("XY").workplane(offset=z).moveTo(tx, ty)
         .threePointArc(nm, (hw, cy)).lineTo(hw, yb + rc)
         .threePointArc((hw - k, yb + k), (hw - rc, yb)).lineTo(-(hw - rc), yb)
         .threePointArc((-(hw - k), yb + k), (-hw, yb + rc)).lineTo(-hw, cy)
         .threePointArc((-nm[0], nm[1]), (-tx, ty)).threePointArc((0, R), (tx, ty)).close())
    return w.val()


def fine_slab(prof):
    """Solid genom profilen [(z, indrag), ...] med släta faser."""
    out = None
    for (z0, d0), (z1, d1) in zip(prof, prof[1:]):
        s = cq.Workplane(obj=cq.Solid.makeLoft([outer_wire(d0, z0), outer_wire(d1, z1)], True))
        out = s if out is None else out.union(s)
    return out


def fine_ring():
    """Skyddsramen som limmas på originallocket, limsidan nedåt."""
    h, a, b = CAP_TOP + RING_TOP - TOP_Z, RING_IN, RING_IN + RING_W
    (w, wh), (f, fh) = FIN_RING, FIN_FOOT
    outer = fine_slab([(0, a + f), (fh, a), (h - wh, a), (h, a + w)])
    inner = fine_slab([(-0.1, b - f), (0, b - f), (fh, b), (h - wh, b), (h, b - w), (h + 0.1, b - w)])
    return outer.cut(inner)


def cyl(x, y, r, h, z0):
    return cq.Workplane("XY").workplane(offset=z0).center(x, y).circle(r).extrude(h)


# Knappar: (nyckel i pcb.S, form, storlek, flänsstorlek, symbol)
CAPS = [
    ("PLAY", "round", 20.0, 22.0, "play"),
    ("PREV", "round", 14.0, 17.0, "prev"),
    ("NEXT", "round", 14.0, 17.0, "next"),
    ("VUP", "square", 14.0, 16.0, "plus"),
    ("VDN", "square", 14.0, 16.0, "minus"),
] + [(f"B{k}", "round", 14.0, 17.0, k) for k in range(1, 6)]


def cap_center(key):
    c = pcb.S[key]
    x = (c["TL"][0] + c["BR"][0]) / 2
    y = (c["TL"][1] + c["BR"][1]) / 2
    return P(x, y)


if MINDRE:
    HEAD_BOLTS = [P(-13.5, -13.5), P(13.5, -13.5), P(-14.5, 14.5)]
    BOARD_SCREWS = [P(0, 63.25), P(0, 98.25)]
    BATT = (41.5, 21.0)            # LiPo 620 mAh (40,5 x 20 x 8,5) tvärs under huvudet, 0,5 mm spel runt om
    BATT2 = (31.0, 38.0, -38.5)    # alternativ: 500 mAh-cell (503035 m.fl.) på längden i skaftet, centrum kortets y=38,5
    BZ_VB = (P(-9.5, 80), P(9.5, 80))
    LIP_IN = 1.4
else:
    HEAD_BOLTS = [P(-18, -24), P(18, -24), P(0, 32.0)]       # genom botten in i lockets insatser
    BOARD_SCREWS = [P(0, 72.5), P(0, 128.5)]                  # kortet skruvas i botten (M2,5 självgängande)
    BATT = (61.0, 31.0)            # LiPo 603060
    BZ_VB = (P(-9.5, 100), P(9.5, 100))
    LIP_IN = 1.8
END_Y = -(pcb.TAIL_END + GAP)                              # nedre gavelns insida (vid USB-C)
BOARD_SCREWS = HEAD_BOLTS + BOARD_SCREWS                    # alla fem: M2,5 × 6 självgängande uppifrån i stöden
HEAD_BOLTS = []                                             # inga genomgående bultar längre

# Locket: 4 snäpphakar (armar under locket som klickar i fönster i sidoväggen)
_ri = pcb.HEAD_R + GAP
_a = math.radians(40)
SNAPS = [  # (x, y, utåtriktning)
    (-_ri * math.cos(_a), -_ri * math.sin(_a), (-math.cos(_a), -math.sin(_a))),
    (_ri * math.cos(_a), -_ri * math.sin(_a), (math.cos(_a), -math.sin(_a))),
    (-(pcb.TAIL_W / 2 + GAP), -(pcb.TAIL_END - 15), (-1.0, 0.0)),
    ((pcb.TAIL_W / 2 + GAP), -(pcb.TAIL_END - 15), (1.0, 0.0)),
]
# Snäppkant runt om: lockets läpp (4 mm djup) har en vulst som klickar i ett spår i väggen
LIP_GAP = 0.15                                 # spel läpp–vägg
LIP_H = 3.5                                   # går fritt över Q1 (TO-92) utan urtag
BEAD = [0.15, 0.30, 0.45, 0.50, 0.35]           # vulstens utstick per 0,2 mm-skikt, nerifrån
BEAD_Z0 = LID_Z - 3.1
GROOVE_Z0, GROOVE_Z1 = BEAD_Z0 - 0.15, BEAD_Z0 + 0.2 * len(BEAD) + 0.1
GROOVE_D = 0.55                                # spårets djup i väggen (vulsten når 0,35)
NOTCH_W, NOTCH_D = 12.0, 1.2
# Infällt remfäste under USB-C
LY_W, LY_L, LY_H = 11.0, 10.0, 8.0      # kloss på insidan av gaveln (bredd, djup från utsidan, höjd)
LY_TW, LY_TH, LY_Z0 = 4.5, 3.0, 3.0     # kanalen in från gaveln: bredd, höjd, underkant (bryggan är 3 mm)
LY_IN, LY_HOLE = 8.0, 3.5               # hur långt in kanalen går, hålet upp från botten                   # mynt-skåra i överkanten vid huvudets front
# Antenn (Molex 206994-0100, 15,4 x 6,4 x 0,15 mm, 100 mm kabel till XIAO:ns U.FL):
# stående på högra innerväggen i skaftet, under kortet, utanför kortets jordplan och i underdelen
# (ingen kabel mellan lock och låda). Kabeln går upp i en kanal i väggen förbi kortkanten.
ANT_Y0, ANT_Y1 = 90.0, 106.0            # fickans ände i kortets y (matningsänden mot XIAO vid 106)
ANT_Z0, ANT_Z1 = 2.9, 9.9               # 7,0 mm hög ficka för 6,4 mm antenn, kortets undersida 11,0
ANT_D = 0.3                             # fickans djup i väggen (antennen 0,155 mm ligger infälld)
ANT_CH_Y, ANT_CH_W, ANT_CH_D = 113.0, 1.6, 1.0   # kabelkanal (Ø1,13 kabel): kortets y, bredd, djup i väggen
ARM_L, ARM_T, ARM_W, ARM_GAP = 8.5, 1.2, 6.0, 0.2   # arm: längd, tjocklek, bredd, spel mot väggen
HOOK, HOOK_H, RAMP = 0.8, 1.5, 1.0                    # hakens utstick i väggen, höjd, sned infasning
HOOK_Z0 = LID_Z - ARM_L                               # armens nederkant


def local(wp, x, y, ux, uy):
    ang = math.degrees(math.atan2(uy, ux))
    return wp.rotate((0, 0, 0), (0, 0, 1), ang).translate((x, y, 0))


def snap_arm():
    arm = cq.Workplane("XY").box(ARM_T, ARM_W, ARM_L + 0.5).translate((-ARM_GAP - ARM_T / 2, 0, HOOK_Z0 + (ARM_L + 0.5) / 2))
    z0 = HOOK_Z0
    prof = [(-ARM_GAP - 0.01, z0), (HOOK, z0 + RAMP), (HOOK, z0 + HOOK_H), (-ARM_GAP - 0.01, z0 + HOOK_H)]
    hook = cq.Workplane("XZ").polyline(prof).close().extrude((ARM_W - 1.0) / 2, both=True)
    return arm.union(hook)


def snap_window():
    return cq.Workplane("XY").box(WALL + 1.5, ARM_W + 1.0, HOOK_H + 0.35).translate(((WALL + 1.5) / 2 - 0.5, 0, HOOK_Z0 - 0.3 + (HOOK_H + 0.35) / 2))


def standoff_r(y):
    return 2.8 if MINDRE else 3.5


def tower_r(y):
    return 3.0 if (MINDRE or y <= 0) else 3.5


USB_DZ, USB_W, USB_H = 1.5, 11.0, 5.6     # USB-C-öppning: höjdskifte, bredd, höjd (mm)


# FIN: stegat USB-hål. Innerst en 0,95 mm tjock krage tätt runt kontaktens metallskal (8,94 x 3,2) som tar lasten från
# kabeln, utanför den en försänkning för kabelns plasthylsa (högst 12,35 x 6,5 enligt USB-C-standarden).
# Höjden mätt i foto av monterad låda 2027-01-01: kontaktens mitt 1,66 mm över det gamla hålets mitt (16,4) = 18,06.
FUSB_Z = 18.05
FUSB_W, FUSB_H = 9.34, 3.75        # skalet + 0,2 per sida; i höjd + 0,25/0,3 (lödhöjd och att bryggan hänger lite)
FUSB_COLLAR = 0.95                 # skalet når 0,99 in i väggen, så pluggen bottnar mot kontakten och inte mot lådan
FUSB_OW, FUSB_OH = 12.5, 6.6       # försänkningen


def fine_usb(base):
    """Stegat USB-hål. Snäppspåret fylls igen mitt för kontakten (lockets läpp har ändå ett urtag där)."""
    yi, yo = END_Y, END_Y - WALL
    base = base.union(cq.Workplane("XY").workplane(offset=GROOVE_Z0 - 0.2).center(0, yi - 0.45).rect(15.6, 0.9).extrude(GROOVE_Z1 - GROOVE_Z0 + 0.4))
    def slot(w, h, y0, y1, w2=None, h2=None):              # från y0 till y1 (y1 < y0 = utåt)
        a = cq.Workplane("XZ", origin=(0, y0, FUSB_Z)).slot2D(w, h)
        if w2 is None:
            return a.extrude(y0 - y1)
        b = cq.Workplane("XZ", origin=(0, y1, FUSB_Z)).slot2D(w2, h2)
        return cq.Workplane(obj=cq.Solid.makeLoft([a.wires().val() if a.wires().size() else a.val(), b.wires().val() if b.wires().size() else b.val()], True))
    base = base.cut(slot(FUSB_W, FUSB_H, yi + 1, yo - 1))
    base = base.cut(slot(FUSB_OW, FUSB_OH, yi - FUSB_COLLAR, yo - 1))
    base = base.cut(slot(FUSB_W + 0.5, FUSB_H + 0.5, yi, yi - 0.25, FUSB_W, FUSB_H))          # infasning inifrån
    base = base.cut(slot(FUSB_OW, FUSB_OH, yo + 0.4, yo, FUSB_OW + 0.8, FUSB_OH + 0.8))        # fasad ytterkant
    return base


def make_base():
    if FIN:
        base = fine_slab([(0.0, FIN_BASE[0]), (FIN_BASE[1], 0.0), (LID_Z - REVEAL, 0.0), (LID_Z, REVEAL)])
    else:
        base = shaped_slab(OUTER, 0.0, LID_Z, ch_bot=BASE_CH, ch_top=REVEAL)   # 45° fas mot bädden (inget överhäng), halva skuggspåret upptill
    base = base.cut(extrude_poly(INNER, LID_Z, FLOOR))
    # Kortstöd
    for (x, y) in HEAD_BOLTS:
        base = base.union(cyl(x, y, standoff_r(y), BOARD_Z - FLOOR, FLOOR))
        base = base.cut(cyl(x, y, 1.45, BOARD_Z + 1, -0.5))
        base = base.cut(cyl(x, y, 2.6, 1.6, -0.01))            # försänkning för skruvskallen
    for (x, y) in BOARD_SCREWS:
        base = base.union(cyl(x, y, standoff_r(y) if MINDRE else 3.0, BOARD_Z - FLOOR, FLOOR))
        base = base.cut(cyl(x, y, 1.1, 8.0, BOARD_Z - 7.9))      # styrhål för M2,5 självgängande
    # Batterifack (LiPo liggande tvärs i huvudet): hörnlister, öppna för kablar
    bw, bh = BATT
    if MINDRE:   # ficka i botten för det tjocka batteriet
        base = base.cut(cq.Workplane("XY").workplane(offset=FLOOR - BATT_POCKET).rect(bw, bh).extrude(BATT_POCKET + 0.01))
    for sx in (-1, 1):
        for sy in (-1, 1):
            cx, cy = sx * (bw / 2 + 0.6), sy * (bh / 2 + 0.6)
            base = base.union(cq.Workplane("XY").workplane(offset=FLOOR).center(cx, cy - sy * 4).rect(1.2, 8).extrude(4))
            base = base.union(cq.Workplane("XY").workplane(offset=FLOOR).center(cx - sx * 4, cy).rect(8, 1.2).extrude(4))
    if FIN:      # skruvtornet nuddade batterilisten längs en kant (ej tät fil): låt dem gå ihop på riktigt
        x, y = BOARD_SCREWS[2]
        base = base.union(cq.Workplane("XY").workplane(offset=FLOOR).center(x, y + 2.6).rect(1.6, 1.2).extrude(4))
    # Mindre: andra batterifack i skaftet för vanliga 500 mAh-celler (503035 / 29 x 36 x 4,75), högst 31 x 38 x 5,5 mm
    if MINDRE:
        bw2, bh2, cy2 = BATT2
        for sx in (-1, 1):
            for sy in (-1, 1):
                cx, cy = sx * (bw2 / 2 + 0.6), cy2 + sy * (bh2 / 2 + 0.6)
                base = base.union(cq.Workplane("XY").workplane(offset=FLOOR).center(cx, cy - sy * 4).rect(1.2, 8).extrude(4))
                base = base.union(cq.Workplane("XY").workplane(offset=FLOOR).center(cx - sx * 4, cy).rect(8, 1.2).extrude(4))
    # Summer (vänster) och vibrationsmotor (höger) i svansen
    bz, vb = BZ_VB
    base = base.union(cyl(*bz, 7.0, 2.0, FLOOR).cut(cyl(*bz, 6.2, 3, FLOOR)))
    for (dx, dy) in [(0, 0)] + [(3 * math.cos(a), 3 * math.sin(a)) for a in [i * math.pi / 3 for i in range(6)]]:
        base = base.cut(cyl(bz[0] + dx, bz[1] + dy, 0.8, FLOOR + 1, -0.5))
    base = base.union(cyl(*vb, 6.2, 1.5, FLOOR).cut(cyl(*vb, 5.3, 2, FLOOR)))
    # USB-C-öppning i nedre gaveln (XIAO platt på kortet: USB-mitt ca 2,6 mm över kortet)
    usb_z = BOARD_Z + BOARD_T + 1.0 + 1.6   # XIAO lödd platt mot kortet (ingen plastlist)
    # Uppmätt på utskriven låda: kontakten sitter 1,5 mm högre än modellen (XIAO ligger på lödtenn). Öppningen 11,0 x 5,6 (förut 12,5 x 7,0).
    slot = cq.Workplane("XZ").workplane(offset=-END_Y - 2.0).center(0, usb_z + USB_DZ).slot2D(USB_W, USB_H, 0).extrude(WALL + 6)
    if not FIN:
        base = base.cut(slot)
    # Snäppspår runt hela insidan av väggen (lockets vulst klickar i här)
    base = base.cut(extrude_poly(INNER.buffer(GROOVE_D).difference(INNER.buffer(-0.5)), GROOVE_Z1 - GROOVE_Z0, GROOVE_Z0))
    if FIN:
        base = fine_usb(base)
    # Skåra i överkanten vid huvudets front: sätt in ett mynt/en nagel och bänd upp locket
    fy = pcb.HEAD_R + GAP + WALL
    base = base.cut(cq.Workplane("XY").workplane(offset=LID_Z - NOTCH_D).center(0, fy - 1.0).rect(NOTCH_W, 6.0).extrude(NOTCH_D + 1))
    # Infällt remfäste under USB-C: kanal in från gaveln som möter ett hål underifrån.
    # Remmens tunna snodd träs in i gaveln, ut genom botten, runt bryggan och knyts/låses (som på mobiler/kameror).
    yo = END_Y - WALL                                  # gavelns utsida
    blk = cq.Workplane("XY").center(0, yo + LY_L / 2).rect(LY_W, LY_L).extrude(LY_H)
    try:
        blk = blk.edges("|Z").fillet(1.0)
    except Exception:
        pass
    base = base.union(blk.intersect(extrude_poly(OUTER, LY_H, 0)))
    tunnel = cq.Workplane("XY").workplane(offset=LY_Z0).center(0, yo + (LY_IN - 1.0) / 2).rect(LY_TW, LY_IN + 1.0).extrude(LY_TH)
    try:
        tunnel = tunnel.edges("|Y").fillet(0.8)
    except Exception:
        pass
    drop = cyl(0, yo + LY_IN - LY_HOLE / 2, LY_HOLE / 2, LY_Z0 + LY_TH, -1.0)
    base = base.cut(tunnel).cut(drop)
    if MINDRE:
        base = base.cut(antenna_cuts())
    return base, usb_z


def antenna_cuts():
    """Ficka för antennen + avlastning vid lödpunkten + kabelspår längs väggen och upp förbi kortet."""
    xw = pcb.TAIL_W / 2 + GAP                               # innerväggen (raka delen av skaftet)
    def wbox(y0, y1, z0, z1, d):                            # urtag i väggen, kortets y
        return cq.Workplane("XY").workplane(offset=z0).center(xw + (d - 0.5) / 2, -(y0 + y1) / 2).rect(d + 0.5, abs(y1 - y0)).extrude(z1 - z0)
    zc = (ANT_Z0 + ANT_Z1) / 2
    c = wbox(ANT_Y0, ANT_Y1, ANT_Z0, ANT_Z1, ANT_D)                       # antennficka
    c = c.union(wbox(ANT_Y1 - 3.5, ANT_Y1 + 0.5, zc - 2.0, zc + 2.0, ANT_CH_D))   # avlastning för lödpunkten (högst 2 mm tjock)
    c = c.union(wbox(ANT_Y1, ANT_CH_Y + ANT_CH_W / 2, zc - ANT_CH_W / 2, zc + ANT_CH_W / 2, ANT_CH_D))   # spår längs väggen
    c = c.union(wbox(ANT_CH_Y - ANT_CH_W / 2, ANT_CH_Y + ANT_CH_W / 2, zc - ANT_CH_W / 2, BOARD_Z + BOARD_T + 2.4, ANT_CH_D))   # upp förbi kortkanten
    return c


def usb_top_z():
    return BOARD_Z + BOARD_T + 1.0 + 1.6 + USB_DZ + USB_H / 2   # USB-hålets överkant


def _geoms(g):
    return list(g.geoms) if hasattr(g, "geoms") else [g]


def make_frame():
    """Skyddsram i monterat läge (tungan nedåt i lockets spår)."""
    top = CAP_TOP + RING_TOP
    ring = None
    for g in _geoms(OUTER.buffer(-RING_IN).difference(OUTER.buffer(-(RING_IN + RING_W)))):
        b = extrude_poly(g, top - TOP_Z, TOP_Z)
        ring = b if ring is None else ring.union(b)
    try:
        ring = ring.faces(">Z").edges().chamfer(0.4)
    except Exception:
        pass
    off = (RING_W - TONGUE_W) / 2
    for g in _geoms(OUTER.buffer(-(RING_IN + off)).difference(OUTER.buffer(-(RING_IN + off + TONGUE_W)))):
        ring = ring.union(extrude_poly(g, TONGUE_H + 0.01, TOP_Z - TONGUE_H))
    return ring


def make_lid(groove=False):
    if FIN:
        lid = fine_slab([(LID_Z, REVEAL), (LID_Z + REVEAL, 0.0), (TOP_Z - FIN_LID[1], 0.0), (TOP_Z, FIN_LID[0])])
    else:
        lid = shaped_slab(OUTER, LID_Z, TOP_Z, ch_top=LID_CH, ch_bot=REVEAL)   # 45° fas på lockkanten (ligger mot bädden vid utskrift)
    lip = extrude_poly(INNER.buffer(-LIP_GAP).difference(INNER.buffer(-LIP_IN)), LIP_H, LID_Z - LIP_H)
    for k, out in enumerate(BEAD):                     # vulst byggd i 0,2 mm-skikt: sned undersida, brantare ovansida
        z = BEAD_Z0 + 0.2 * k
        lip = lip.union(extrude_poly(INNER.buffer(-LIP_GAP + out).difference(INNER.buffer(-LIP_IN + 0.3)), 0.2, z))
    # fritt för USB-C vid gaveln
    lip = lip.cut(cq.Workplane("XY").workplane(offset=LID_Z - LIP_H - 0.5).center(0, END_Y + 1.0).rect(16.0, 5.0).extrude((usb_top_z() + 0.2) - (LID_Z - LIP_H - 0.5)))
    lid = lid.union(lip)
    # Kragar runt knapphålen (styrning 4 mm i stället för 2,5)
    for (key, shape, size, flange, sym) in (CAPS if COLLAR_H > 0 else []):
        x, y = cap_center(key)
        R = CLR + COLLAR_W
        if shape == "round":
            c = cyl(x, y, size / 2 + R, COLLAR_H, TOP_Z - 0.01)
        else:
            c = cq.Workplane("XY").workplane(offset=TOP_Z - 0.01).center(x, y).rect(size + 2 * R, size + 2 * R).extrude(COLLAR_H).edges("|Z").fillet(2.0 + R)
        try:
            c = c.faces(">Z").edges().fillet(0.5)
        except Exception:
            pass
        lid = lid.union(c)
    if groove:   # spår för skyddsramens tunga
        for g in _geoms(OUTER.buffer(-(RING_IN + 0.3)).difference(OUTER.buffer(-(RING_IN + 0.3 + GROOVE_W)))):
            lid = lid.cut(extrude_poly(g, GROOVE_D + 0.1, TOP_Z - GROOVE_D))
    # Knapphål
    for (key, shape, size, flange, sym) in CAPS:
        x, y = cap_center(key)
        if shape == "round":
            h = cyl(x, y, size / 2 + CLR, LID_T + COLLAR_H + 4, LID_Z - 3)
        else:
            h = cq.Workplane("XY").workplane(offset=LID_Z - 3).center(x, y).rect(size + 2 * CLR, size + 2 * CLR).extrude(LID_T + COLLAR_H + 4).edges("|Z").fillet(2.0 + CLR)
        lid = lid.cut(h)
        if FIN:
            w, wh = FIN_HOLE
            def hole(e, z):
                wp = cq.Workplane("XY").workplane(offset=z).center(x, y)
                if shape == "round":
                    return wp.circle(size / 2 + CLR + e).val()
                q = size + 2 * (CLR + e)
                return wp.rect(q, q).extrude(1).edges("|Z").fillet(2.0 + CLR + e).faces("<Z").wires().val()
            lid = lid.cut(cq.Workplane(obj=cq.Solid.makeLoft([hole(0.0, TOP_Z - wh), hole(w, TOP_Z)], True)))
    return lid


def dots(n):
    d = 3.6
    return {1: [(0, 0)], 2: [(-d, 0), (d, 0)], 3: [(-d, -d * .6), (d, -d * .6), (0, d * .8)],
            4: [(-d, -d), (d, -d), (-d, d), (d, d)], 5: [(-d, -d), (d, -d), (-d, d), (d, d), (0, 0)]}[n]


def tri(cx, w, h, left=False, t=1.0):
    pts = [(cx - w / 2, -h / 2), (cx - w / 2, h / 2), (cx + w / 2, 0)]
    if left:
        pts = [(cx + w / 2, -h / 2), (cx + w / 2, h / 2), (cx - w / 2, 0)]
    return cq.Workplane("XY").polyline(pts).close().extrude(t)


def make_cap(shape, size, flange, sym):
    stem_h = CAP_TOP - (ACT_Z + CAP_FLANGE)
    if shape == "round":
        cap = cq.Workplane("XY").circle(flange / 2).extrude(CAP_FLANGE)
        cap = cap.union(cq.Workplane("XY").workplane(offset=CAP_FLANGE).circle(size / 2).extrude(stem_h))
    else:
        cap = cq.Workplane("XY").rect(flange, flange).extrude(CAP_FLANGE).edges("|Z").fillet(2.5)
        cap = cap.union(cq.Workplane("XY").workplane(offset=CAP_FLANGE).rect(size, size).extrude(stem_h).edges("|Z").fillet(2.0))
    top = CAP_FLANGE + stem_h
    cap = cap.faces(">Z").edges().fillet(1.0)
    dished = False   # plana knapptoppar (tidigare skålade, DISH=0,6)
    if dished:
        rd = size / 2 - 1.2
        Rs = (rd ** 2 + DISH ** 2) / (2 * DISH)
        cap = cap.cut(cq.Workplane("XY").sphere(Rs).rotate((0, 0, 0), (1, 0, 0), 90).translate((0, 0, top - DISH + Rs)))

    def zs(r):  # ytans höjd på avstånd r från mitten
        if not dished:
            return top
        return top - DISH + Rs - math.sqrt(max(Rs ** 2 - r ** 2, 0))
    sym_parts = []
    if isinstance(sym, int):
        for (dx, dy) in dots(sym):
            sym_parts.append(cq.Workplane("XY").sphere(1.25).rotate((0, 0, 0), (1, 0, 0), 90).translate((dx, dy, zs(math.hypot(dx, dy)) - 0.35)))
    elif sym == "play":
        sym_parts.append(tri(0.8, 8.5, 10, t=1.4).edges("|Z").fillet(0.5).translate((0, 0, zs(0) - 0.4)))
    elif sym in ("prev", "next"):
        left = sym == "prev"
        for cx in (-2.4, 2.4):
            sym_parts.append(tri(cx, 4.6, 7, left, t=1.4).edges("|Z").fillet(0.4).translate((0, 0, zs(0) - 0.4)))
    elif sym in ("plus", "minus"):
        sym_parts.append(cq.Workplane("XY").rect(8, 2).extrude(1.0).edges("|Z").fillet(0.6).translate((0, 0, top - 0.01)))
        if sym == "plus":
            sym_parts.append(cq.Workplane("XY").rect(2, 8).extrude(1.0).edges("|Z").fillet(0.6).translate((0, 0, top - 0.01)))
    for sp in sym_parts:
        cap = cap.union(sp)
    pw, pd = POCKET
    cap = cap.cut(cq.Workplane("XY").workplane(offset=-0.1).rect(pw, pw).extrude(pd + 0.1))
    return cap


def make_board():
    return extrude_poly(BOARD, BOARD_T, BOARD_Z)


def checks(base, lid):
    from shapely.geometry import box
    probs = []
    fl = []
    for (key, shape, size, flange, sym) in CAPS:
        x, y = cap_center(key)
        g = Point(x, y).buffer(flange / 2) if shape == "round" else box(x - flange / 2, y - flange / 2, x + flange / 2, y + flange / 2).buffer(-2.5).buffer(2.5)
        fl.append((key, g))
    for i in range(len(fl)):
        for j in range(i + 1, len(fl)):
            if fl[i][1].distance(fl[j][1]) < 0.3:
                probs.append(f"flänsar {fl[i][0]} och {fl[j][0]} för nära")
    lip_inner = INNER.buffer(-LIP_IN)
    for k, g in fl:
        if not lip_inner.buffer(-0.3).contains(g):
            probs.append(f"fläns {k} krockar med lockets kant")
    v = base.intersect(lid)
    if v.vals() and v.val().Volume() > 0.01:
        probs.append(f"underdel och lock överlappar {v.val().Volume():.2f} mm3")
    return probs


if __name__ == "__main__":
    os.makedirs(OUT, exist_ok=True)
    TOL, ATOL = (0.005, 0.03) if FIN else (0.05, 0.2)   # finare trianglar: inga synliga facetter
    base, usb_z = make_base()
    lid = make_lid()
    probs = checks(base, lid)
    print("Kontroll:", "OK" if not probs else "")
    for p in probs:
        print("  ", p)
    cq.exporters.export(base, f"{OUT}/underdel.stl", tolerance=TOL, angularTolerance=ATOL)
    if FIN:   # provbit: bara gaveln med närmaste skruvtorn, för att prova USB-hålet innan hela underdelen skrivs ut
        cut = base.intersect(cq.Workplane("XY").box(80, 45, 60, centered=(True, False, False)).translate((0, END_Y - WALL - 1, -1)))
        cq.exporters.export(cut, f"{OUT}/provbit_usb.stl", tolerance=TOL, angularTolerance=ATOL)
    cq.exporters.export(lid, f"{OUT}/lock.stl", tolerance=TOL, angularTolerance=ATOL)
    flipped = lid.rotate((0, 0, 0), (1, 0, 0), 180)
    flipped = flipped.translate((0, 0, -flipped.val().BoundingBox().zmin))
    cq.exporters.export(flipped, f"{OUT}/lock_utskrift.stl", tolerance=TOL, angularTolerance=ATOL)
    if FIN:
        cq.exporters.export(fine_ring(), f"{OUT}/skyddsram_palimmad.stl", tolerance=TOL, angularTolerance=ATOL)
    elif os.environ.get("FRAME", "1") == "1":
        lid_r = make_lid(groove=True)
        frame = make_frame()
        cq.exporters.export(lid_r, f"{OUT}/lock_ram.stl", tolerance=0.05, angularTolerance=0.2)
        fl = lid_r.rotate((0, 0, 0), (1, 0, 0), 180)
        fl = fl.translate((0, 0, -fl.val().BoundingBox().zmin))
        cq.exporters.export(fl, f"{OUT}/lock_ram_utskrift.stl", tolerance=0.05, angularTolerance=0.2)
        cq.exporters.export(frame, f"{OUT}/skyddsram.stl", tolerance=0.05, angularTolerance=0.2)
        fr = frame.rotate((0, 0, 0), (1, 0, 0), 180)
        fr = fr.translate((0, 0, -fr.val().BoundingBox().zmin))
        cq.exporters.export(fr, f"{OUT}/skyddsram_utskrift.stl", tolerance=0.05, angularTolerance=0.2)
        ov = frame.intersect(lid_r)
        print("Ram/lock överlapp (mm3):", round(ov.val().Volume(), 2) if ov.vals() else 0, " ramhöjd över lock:", round(CAP_TOP + RING_TOP - TOP_Z, 1))
    cq.exporters.export(make_board(), f"{OUT}/kretskort_3d.stl", tolerance=0.1, angularTolerance=0.3)
    for (key, shape, size, flange, sym) in CAPS:
        cq.exporters.export(make_cap(shape, size, flange, sym), f"{OUT}/knapp_{key.lower()}.stl", tolerance=0.005 if FIN else 0.03, angularTolerance=0.05 if FIN else 0.15)
    bb = base.val().BoundingBox()
    print(f"Ytter: {bb.xlen:.1f} x {bb.ylen:.1f} x {TOP_Z:.1f} mm, knappar till {CAP_TOP:.1f}")
    print(f"ACT_Z={ACT_Z:.1f} LID_Z={LID_Z:.1f} USB-mitt z={usb_z:.1f}")
    for (key, *_r) in CAPS:
        print(key, tuple(round(v, 2) for v in cap_center(key)))
