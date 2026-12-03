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

OUT = "out_mindre" if MINDRE else "out_v2"
WALL = 2.2
GAP = 0.5            # spel mellan kort och vägg
FLOOR = 2.0
BOARD_Z = 11.0       # kortets undersida (batteri + benlängd under)
BOARD_T = 1.6
SW_H = 7.3           # Omron B3F-4055
ACT_Z = BOARD_Z + BOARD_T + SW_H
CAP_FLANGE = 1.5
LID_Z = ACT_Z + CAP_FLANGE + 0.4
LID_T = 2.5
TOP_Z = LID_Z + LID_T
CAP_TOP = TOP_Z + 4.0
CLR = 0.3

# Kortets kontur i modellens koordinater (Y uppåt)
BOARD = sscale(pcb.BOARD, 1, -1, origin=(0, 0)).simplify(0.03)
BOARD_FULL = Polygon(BOARD.exterior)          # utan urtag, för lådans väggar
OUTER = BOARD_FULL.buffer(GAP + WALL, 32).simplify(0.03)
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
    BATT = (51.0, 21.0)            # LiPo 602050 tvärs under huvudet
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

# Locket: 4 st M2 × 6 vågrätt genom sidoväggen in i klossar under locket
_ri = pcb.HEAD_R + GAP
_a = math.radians(40)
LID_SCREWS = [  # (x, y, utåtriktning)
    (-_ri * math.cos(_a), -_ri * math.sin(_a), (-math.cos(_a), -math.sin(_a))),
    (_ri * math.cos(_a), -_ri * math.sin(_a), (math.cos(_a), -math.sin(_a))),
    (-(pcb.TAIL_W / 2 + GAP), -(pcb.TAIL_END - 15), (-1.0, 0.0)),
    ((pcb.TAIL_W / 2 + GAP), -(pcb.TAIL_END - 15), (1.0, 0.0)),
]
SCREW_Z = LID_Z - 3.0
BLOCK_H, BLOCK_D, BLOCK_W = 6.0, 5.0, 7.0


def standoff_r(y):
    return 2.8 if MINDRE else 3.5


def tower_r(y):
    return 3.0 if (MINDRE or y <= 0) else 3.5


def make_base():
    base = extrude_poly(OUTER, LID_Z)
    base = base.cut(extrude_poly(INNER, LID_Z, FLOOR))
    # Kortstöd
    for (x, y) in HEAD_BOLTS:
        base = base.union(cyl(x, y, standoff_r(y), BOARD_Z - FLOOR, FLOOR))
        base = base.cut(cyl(x, y, 1.45, BOARD_Z + 1, -0.5))
        base = base.cut(cyl(x, y, 2.6, 1.6, -0.01))            # försänkning för skruvskallen
    for (x, y) in BOARD_SCREWS:
        base = base.union(cyl(x, y, standoff_r(y) if MINDRE else 3.0, BOARD_Z - FLOOR, FLOOR))
        base = base.cut(cyl(x, y, 1.1, 8.0, BOARD_Z - 7.9))      # styrhål för M2,5 självgängande
    # Batterifack (LiPo 603060 liggande tvärs i huvudet): hörnlister, öppna för kablar
    bw, bh = BATT
    for sx in (-1, 1):
        for sy in (-1, 1):
            cx, cy = sx * (bw / 2 + 0.6), sy * (bh / 2 + 0.6)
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
    slot = cq.Workplane("XZ").workplane(offset=-END_Y - 2.0).center(0, usb_z).slot2D(12.5, 7.0, 0).extrude(WALL + 6)
    base = base.cut(slot)
    # Hål i sidoväggen för lockets skruvar (M2: 2,4 mm hål, försänkt för skallen)
    for (x, y, (ux, uy)) in LID_SCREWS:
        ang = math.degrees(math.atan2(uy, ux))
        hole = cq.Workplane("YZ").circle(1.2).extrude(WALL + 6).translate((-2, 0, 0))
        cb = cq.Workplane("YZ").circle(2.2).extrude(4).translate((WALL - 1.0, 0, 0))
        hc = hole.union(cb).rotate((0, 0, 0), (0, 0, 1), ang).translate((x, y, SCREW_Z))
        base = base.cut(hc)
    # Spår för lockets flikar i gaveln (x = ±11,5)
    for sx in (-1, 1):
        g = cq.Workplane("XY").workplane(offset=LID_Z - 1.9).center(sx * 11.5, END_Y - 0.7).rect(6.4, 1.6).extrude(1.5)
        base = base.cut(g)
    try:
        base = base.faces("<Z").edges().fillet(1.0)
    except Exception:
        pass
    return base, usb_z


def make_lid():
    lid = extrude_poly(OUTER, LID_T, LID_Z)
    try:
        lid = lid.faces(">Z").edges().fillet(1.2)
    except Exception:
        pass
    lip = extrude_poly(INNER.buffer(-0.3).difference(INNER.buffer(-LIP_IN)), 2.0, LID_Z - 2.0)
    lip = lip.cut(cq.Workplane("XY").workplane(offset=LID_Z - 2.2).center(0, END_Y + 1.0).rect(15.0, 4.0).extrude(2.4))  # fritt för USB-C
    lid = lid.union(lip)
    # Flikar som hakar i gavelns spår
    for sx in (-1, 1):
        lid = lid.union(cq.Workplane("XY").workplane(offset=LID_Z - 1.7).center(sx * 11.5, END_Y + 0.2).rect(6.0, 1.8).extrude(1.1))
    # Klossar som går ner längs väggen; lockskruvarna går vågrätt in i dem (styrhål 1,6 mm)
    for (x, y, (ux, uy)) in LID_SCREWS:
        ang = math.degrees(math.atan2(uy, ux))
        blk = cq.Workplane("XY").box(BLOCK_D + 1.0, BLOCK_W, BLOCK_H).translate((-BLOCK_D / 2 + 0.5, 0, LID_Z - BLOCK_H / 2))
        blk = blk.edges("|X").fillet(1.0)
        pilot = cq.Workplane("YZ").circle(0.8).extrude(BLOCK_D + 1).translate((-BLOCK_D - 0.5, 0, SCREW_Z))
        blk = blk.cut(pilot).rotate((0, 0, 0), (0, 0, 1), ang).translate((x, y, 0))
        blk = blk.intersect(extrude_poly(INNER.buffer(-0.2), BLOCK_H + 1, LID_Z - BLOCK_H - 0.5))
        lid = lid.union(blk)
    # Knapphål
    for (key, shape, size, flange, sym) in CAPS:
        x, y = cap_center(key)
        if shape == "round":
            h = cyl(x, y, size / 2 + CLR, LID_T + 4, LID_Z - 3)
        else:
            h = cq.Workplane("XY").workplane(offset=LID_Z - 3).center(x, y).rect(size + 2 * CLR, size + 2 * CLR).extrude(LID_T + 4).edges("|Z").fillet(2.0)
        lid = lid.cut(h)
    return lid


def dots(n):
    d = 3.6
    return {1: [(0, 0)], 2: [(-d, 0), (d, 0)], 3: [(-d, -d * .6), (d, -d * .6), (0, d * .8)],
            4: [(-d, -d), (d, -d), (-d, d), (d, d)], 5: [(-d, -d), (d, -d), (-d, d), (d, d), (0, 0)]}[n]


def tri(cx, w, h, left=False):
    pts = [(cx - w / 2, -h / 2), (cx - w / 2, h / 2), (cx + w / 2, 0)]
    if left:
        pts = [(cx + w / 2, -h / 2), (cx + w / 2, h / 2), (cx - w / 2, 0)]
    return cq.Workplane("XY").polyline(pts).close().extrude(1.0)


def make_cap(shape, size, flange, sym):
    stem_h = CAP_TOP - (ACT_Z + CAP_FLANGE)
    if shape == "round":
        cap = cq.Workplane("XY").circle(flange / 2).extrude(CAP_FLANGE)
        cap = cap.union(cq.Workplane("XY").workplane(offset=CAP_FLANGE).circle(size / 2).extrude(stem_h))
    else:
        cap = cq.Workplane("XY").rect(flange, flange).extrude(CAP_FLANGE).edges("|Z").fillet(2.5)
        cap = cap.union(cq.Workplane("XY").workplane(offset=CAP_FLANGE).rect(size, size).extrude(stem_h).edges("|Z").fillet(2.0))
    top = CAP_FLANGE + stem_h
    cap = cap.faces(">Z").edges().fillet(0.8)
    sym_parts = []
    if isinstance(sym, int):
        for (dx, dy) in dots(sym):
            sym_parts.append(cq.Workplane("XY").sphere(1.25).rotate((0, 0, 0), (1, 0, 0), 90).translate((dx, dy, top - 0.35)))   # punkt 0,9 mm hög
    elif sym == "play":
        sym_parts.append(tri(0.8, 8.5, 10).edges("|Z").fillet(0.5).translate((0, 0, top - 0.01)))
    elif sym in ("prev", "next"):
        left = sym == "prev"
        for cx in (-2.4, 2.4):
            sym_parts.append(tri(cx, 4.6, 7, left).edges("|Z").fillet(0.4).translate((0, 0, top - 0.01)))
    elif sym in ("plus", "minus"):
        sym_parts.append(cq.Workplane("XY").rect(8, 2).extrude(1.0).edges("|Z").fillet(0.6).translate((0, 0, top - 0.01)))
        if sym == "plus":
            sym_parts.append(cq.Workplane("XY").rect(2, 8).extrude(1.0).edges("|Z").fillet(0.6).translate((0, 0, top - 0.01)))
    for sp in sym_parts:
        cap = cap.union(sp)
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
    for (x, y, (ux, uy)) in LID_SCREWS:
        pg = Point(x - ux * BLOCK_D / 2, y - uy * BLOCK_D / 2).buffer(BLOCK_W / 2 + 0.5)
        for k, g in fl:
            if pg.distance(g) < 0.3:
                probs.append(f"kloss ({x:.0f},{y:.0f}) krockar med fläns {k}")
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
    base, usb_z = make_base()
    lid = make_lid()
    probs = checks(base, lid)
    print("Kontroll:", "OK" if not probs else "")
    for p in probs:
        print("  ", p)
    cq.exporters.export(base, f"{OUT}/underdel.stl", tolerance=0.05, angularTolerance=0.2)
    cq.exporters.export(lid, f"{OUT}/lock.stl", tolerance=0.05, angularTolerance=0.2)
    flipped = lid.rotate((0, 0, 0), (1, 0, 0), 180)
    flipped = flipped.translate((0, 0, -flipped.val().BoundingBox().zmin))
    cq.exporters.export(flipped, f"{OUT}/lock_utskrift.stl", tolerance=0.05, angularTolerance=0.2)
    cq.exporters.export(make_board(), f"{OUT}/kretskort_3d.stl", tolerance=0.1, angularTolerance=0.3)
    for (key, shape, size, flange, sym) in CAPS:
        cq.exporters.export(make_cap(shape, size, flange, sym), f"{OUT}/knapp_{key.lower()}.stl", tolerance=0.03, angularTolerance=0.15)
    bb = base.val().BoundingBox()
    print(f"Ytter: {bb.xlen:.1f} x {bb.ylen:.1f} x {TOP_Z:.1f} mm, knappar till {CAP_TOP:.1f}")
    print(f"ACT_Z={ACT_Z:.1f} LID_Z={LID_Z:.1f} USB-mitt z={usb_z:.1f}")
    for (key, *_r) in CAPS:
        print(key, tuple(round(v, 2) for v in cap_center(key)))
