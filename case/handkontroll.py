"""
Låda för handkontrollen (XIAO ESP32-S3 + 8 st 12x12 tryckknappar på 7x9 cm hålkort).
Kör: python3 handkontroll.py  ->  STL/STEP i out/
Alla mått i mm. Z=0 är lådans undersida.
"""
import cadquery as cq
import os, math

# ---------- Parametrar ----------
WALL = 2.4          # väggtjocklek
FLOOR = 2.0         # bottentjocklek
IN_X, IN_Y = 86.0, 106.0   # invändigt
R_OUT = 6.0         # hörnradie utvändigt
BOARD_X, BOARD_Y, BOARD_T = 70.0, 90.0, 1.6
BOARD_Z = 15.0      # hålkortets undersida (plats för batteri + XIAO under)
SW_H = 7.3          # tryckknappens höjd ovanför kortet (12x12x7.3)
LID_T = 2.5
CAP_FLANGE = 1.5
CAP_ABOVE = 4.0     # hur mycket knapphatten sticker upp ovanför locket
CLR = 0.3           # spel runt knapphattar

ACT_Z = BOARD_Z + BOARD_T + SW_H          # knappens ovansida (vila)
LID_Z = ACT_Z + CAP_FLANGE + 0.4          # lockets undersida = väggens överkant
TOP_Z = LID_Z + LID_T
CAP_TOP = TOP_Z + CAP_ABOVE

P = 2.54
# Knappar: (namn, x, y, form, storlek, symbol)
BUTTONS = [
    ("vol_ner", -7 * P, 13 * P, "square", 14.0, "minus"),
    ("vol_upp",  7 * P, 13 * P, "square", 14.0, "plus"),
    ("play",     0,      5 * P, "round",  20.0, "play"),
    ("app1",    -8 * P, -4 * P, "round",  14.0, 1),
    ("app2",     0,     -4 * P, "round",  14.0, 2),
    ("app3",     8 * P, -4 * P, "round",  14.0, 3),
    ("app4",    -4 * P, -12 * P, "round", 14.0, 4),
    ("app5",     4 * P, -12 * P, "round", 14.0, 5),
]
SUPPORTS = [(sx * 32.0, sy * 42.0) for sx in (-1, 1) for sy in (-1, 1)]     # kortstöd / tryckpinnar
POSTS = [(sx * 39.4, sy * 49.4) for sx in (-1, 1) for sy in (-1, 1)]        # skruvtorn
POST_R = 3.3
BOSS_TOP = FLOOR + 3.0

OUT_X, OUT_Y = IN_X + 2 * WALL, IN_Y + 2 * WALL


def rrect(x, y, h, r):
    return cq.Workplane("XY").rect(x, y).extrude(h).edges("|Z").fillet(r)


# ---------- Underdel ----------
def make_base():
    base = rrect(OUT_X, OUT_Y, LID_Z, R_OUT)
    cavity = rrect(IN_X, IN_Y, LID_Z, R_OUT - WALL).translate((0, 0, FLOOR))
    base = base.cut(cavity)
    base = base.edges("<Z").fillet(1.5)

    # Stöd för hålkortet
    for (x, y) in SUPPORTS:
        base = base.union(cq.Workplane("XY").circle(2.5).extrude(BOARD_Z - FLOOR).translate((x, y, FLOOR)))
    # Styrningar som centrerar hålkortet (längs kanterna nära hörnen)
    gh = BOARD_Z + BOARD_T + 1.0 - FLOOR
    for sx in (-1, 1):
        for sy in (-1, 1):
            base = base.union(cq.Workplane("XY").rect(0.9, 14.0).extrude(gh)
                              .translate((sx * (BOARD_X / 2 + 0.3 + 0.45), sy * (BOARD_Y / 2 - 8.0), FLOOR)))
            base = base.union(cq.Workplane("XY").rect(12.0, 0.9).extrude(gh)
                              .translate((sx * (BOARD_X / 2 - 7.0), sy * (BOARD_Y / 2 + 0.3 + 0.45), FLOOR)))
    # Skruvbossar i botten
    for (x, y) in POSTS:
        base = base.union(cq.Workplane("XY").circle(4.5).extrude(BOSS_TOP - FLOOR).translate((x, y, FLOOR)))
        base = base.cut(cq.Workplane("XY").circle(1.7).extrude(BOSS_TOP + 1).translate((x, y, -0.5)))
        base = base.cut(cq.Workplane("XY").circle(3.1).extrude(2.5).translate((x, y, -0.01)))   # försänkning

    # XIAO-vagga vid nedre gaveln: två skenor, USB-C mot väggen
    xy_y0 = -IN_Y / 2              # innervägg
    for sx in (-1, 1):
        base = base.union(cq.Workplane("XY").rect(2.0, 21.0).extrude(2.0)
                          .translate((sx * 7.5, xy_y0 + 10.5, FLOOR)))
    # Sidoguider
    for sx in (-1, 1):
        base = base.union(cq.Workplane("XY").rect(1.2, 12.0).extrude(5.0)
                          .translate((sx * (17.8 / 2 + 0.3 + 0.6), xy_y0 + 15.0, FLOOR)))
    # USB-C-öppning
    usb_z = FLOOR + 2.0 + 1.2 + 1.6
    base = base.cut(cq.Workplane("XZ").center(0, usb_z).slot2D(12.0, 6.5, 0).extrude(-WALL - 2)
                    .translate((0, -OUT_Y / 2 - 1, 0)))
    # Öppning för strömbrytare (höger sida)
    base = base.cut(cq.Workplane("YZ").center(-20.0, FLOOR + 7.0).rect(9.0, 4.5).extrude(WALL + 2)
                    .translate((IN_X / 2 - 1, 0, 0)))
    # Ljudhål för summern (vänster)
    for (dx, dy) in [(0, 0)] + [(3.0 * math.cos(a), 3.0 * math.sin(a)) for a in [i * math.pi / 3 for i in range(6)]]:
        base = base.cut(cq.Workplane("XY").circle(0.8).extrude(FLOOR + 1).translate((-22 + dx, -22 + dy, -0.5)))
    # Ring som håller summern
    base = base.union(cq.Workplane("XY").circle(7.2).circle(6.3).extrude(2.0).translate((-22, -22, FLOOR)))
    # Ficka för vibrationsmotorn (höger)
    base = base.union(cq.Workplane("XY").circle(6.4).circle(5.3).extrude(1.5).translate((22, -22, FLOOR)))
    return base


# ---------- Lock ----------
def make_lid():
    lid = rrect(OUT_X, OUT_Y, LID_T, R_OUT).translate((0, 0, LID_Z))
    lid = lid.faces(">Z").edges().fillet(1.2)
    # Kant som styr locket i lådan
    lip = rrect(IN_X - 0.6, IN_Y - 0.6, 2.0, R_OUT - WALL - 0.3).cut(
        rrect(IN_X - 3.6, IN_Y - 3.6, 2.0, max(R_OUT - WALL - 1.8, 0.5))).translate((0, 0, LID_Z - 2.0))
    lid = lid.union(lip)
    # Skruvtorn ner till bossarna, med hål för värmeinsats
    for (x, y) in POSTS:
        post = cq.Workplane("XY").circle(POST_R).extrude(LID_Z - BOSS_TOP).translate((x, y, BOSS_TOP))
        post = post.cut(cq.Workplane("XY").circle(2.1).extrude(6.0).translate((x, y, BOSS_TOP)))
        lid = lid.union(post)
    # Pinnar som håller hålkortet nere
    for (x, y) in SUPPORTS:
        lid = lid.union(cq.Workplane("XY").circle(2.0).extrude(LID_Z - (BOARD_Z + BOARD_T)).translate((x, y, BOARD_Z + BOARD_T)))
    # Knapphål
    for (_, x, y, shape, size, _) in BUTTONS:
        if shape == "round":
            hole = cq.Workplane("XY").circle(size / 2 + CLR).extrude(LID_T + 4)
        else:
            hole = cq.Workplane("XY").rect(size + 2 * CLR, size + 2 * CLR).extrude(LID_T + 4).edges("|Z").fillet(2.0)
        lid = lid.cut(hole.translate((x, y, LID_Z - 3)))
    # Kännbar orienteringsskåra uppe vid volymknapparna (övre gaveln)
    lid = lid.cut(cq.Workplane("XY").slot2D(24.0, 2.0, 0).extrude(1.0).translate((0, OUT_Y / 2 - 6.0, TOP_Z - 0.8)))
    return lid


# ---------- Knapphattar ----------
def dot_positions(n):
    d = 3.6
    return {
        1: [(0, 0)],
        2: [(-d, 0), (d, 0)],
        3: [(-d, -d * 0.6), (d, -d * 0.6), (0, d * 0.8)],
        4: [(-d, -d), (d, -d), (-d, d), (d, d)],
        5: [(-d, -d), (d, -d), (-d, d), (d, d), (0, 0)],
    }[n]


def make_cap(shape, size, symbol):
    stem_h = CAP_TOP - (ACT_Z + CAP_FLANGE)
    if shape == "round":
        flange = cq.Workplane("XY").circle(size / 2 + 2.0).extrude(CAP_FLANGE)
        stem = cq.Workplane("XY").circle(size / 2).extrude(stem_h).translate((0, 0, CAP_FLANGE))
    else:
        flange = cq.Workplane("XY").rect(size + 4, size + 4).extrude(CAP_FLANGE).edges("|Z").fillet(2.5)
        stem = cq.Workplane("XY").rect(size, size).extrude(stem_h).edges("|Z").fillet(2.0).translate((0, 0, CAP_FLANGE))
    cap = flange.union(stem)
    top = CAP_FLANGE + stem_h
    cap = cap.faces(">Z").edges().fillet(0.8)
    if isinstance(symbol, int):
        for (dx, dy) in dot_positions(symbol):
            cap = cap.union(cq.Workplane("XY").sphere(1.1).translate((dx, dy, top - 0.2))
                            .intersect(cq.Workplane("XY").circle(2).extrude(2).translate((dx, dy, top - 0.01))))
    elif symbol == "play":
        tri = cq.Workplane("XY").polyline([(-3.5, -5), (-3.5, 5), (5, 0)]).close().extrude(1.0).edges("|Z").fillet(0.6)
        cap = cap.union(tri.translate((0, 0, top - 0.01)))
    elif symbol in ("minus", "plus"):
        bar = cq.Workplane("XY").rect(8.0, 2.0).extrude(1.0).edges("|Z").fillet(0.6)
        cap = cap.union(bar.translate((0, 0, top - 0.01)))
        if symbol == "plus":
            cap = cap.union(cq.Workplane("XY").rect(2.0, 8.0).extrude(1.0).edges("|Z").fillet(0.6).translate((0, 0, top - 0.01)))
    return cap


if __name__ == "__main__":
    os.makedirs("out", exist_ok=True)
    base = make_base()
    lid = make_lid()
    cq.exporters.export(base, "out/underdel.stl", tolerance=0.05, angularTolerance=0.2)
    cq.exporters.export(lid, "out/lock.stl", tolerance=0.05, angularTolerance=0.2)
    cq.exporters.export(base, "out/underdel.step")
    cq.exporters.export(lid, "out/lock.step")
    caps = {}
    for (name, x, y, shape, size, sym) in BUTTONS:
        cap = make_cap(shape, size, sym)
        caps[name] = (cap, x, y)
        cq.exporters.export(cap, f"out/knapp_{name}.stl", tolerance=0.03, angularTolerance=0.15)
    print(f"Ytter: {OUT_X:.1f} x {OUT_Y:.1f} x {TOP_Z:.1f} mm (knappar till {CAP_TOP:.1f})")
    print(f"Knappens ovansida z={ACT_Z:.1f}, lockets undersida z={LID_Z:.1f}")
