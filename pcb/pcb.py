"""
Kretskort för handkontrollen: rund huvuddel (play, volym +/-) och knapp 1-5 i en rad.
Genererar Gerber (RS-274X) + Excellon-borrfil + förhandsbild. Kör: python3 pcb.py
Koordinater i mm, y nedåt (i Gerber vänds y). Topp = signaler, botten = GND-yta.
"""
import math, os, zipfile
from shapely.geometry import Point, LineString, box
from shapely.ops import unary_union

OUT = "out"
HEAD_R = 32.0
TAIL_W = 34.0
TAIL_END = 152.0
TRACE = 0.4          # spårbredd
CLR = 0.25           # minsta avstånd koppar-koppar (DRC)
EDGE = 0.5           # minsta avstånd koppar-kant
VIA_D, VIA_HOLE = 0.7, 0.35

pads = []      # dict(name, x, y, d, hole, net, layers, shape)
tracks = []    # dict(pts, w, layer, net)
vias = []      # dict(x, y, net)
silk_lines = []  # (pts, w)
silk_text = []   # (text, x, y, size, anchor)
holes_npth = []  # (x, y, d)


def pad(name, x, y, net, d=1.7, hole=1.0, shape="round"):
    pads.append(dict(name=name, x=x, y=y, d=d, hole=hole, net=net, shape=shape))


def track(pts, net, layer="F", w=TRACE):
    tracks.append(dict(pts=pts, w=w, layer=layer, net=net))


def via(x, y, net):
    vias.append(dict(x=x, y=y, net=net))


# ---------- Tryckknappar 12x12 (stift 12,5 x 5,0 mm) ----------
# Diagonala stift används: de sitter alltid i olika par inuti knappen.
def switch(ref, cx, cy, sig_net, sig_corner, label):
    corners = {"TR": (6.25, -2.5), "BL": (-6.25, 2.5), "TL": (-6.25, -2.5), "BR": (6.25, 2.5)}
    opposite = {"TR": "BL", "BL": "TR", "TL": "BR", "BR": "TL"}
    gnd_corner = opposite[sig_corner]
    for c, (dx, dy) in corners.items():
        net = sig_net if c == sig_corner else ("GND" if c == gnd_corner else f"NC_{ref}_{c}")
        pad(f"{ref}.{c}", cx + dx, cy + dy, net, d=2.2, hole=1.2)
    # silkscreen: knappens kontur och text
    silk_lines.append(([(cx - 6, cy - 6), (cx + 6, cy - 6), (cx + 6, cy + 6), (cx - 6, cy + 6), (cx - 6, cy - 6)], 0.15))
    silk_text.append((label, cx, cy, 2.2, "c"))
    return {c: (cx + dx, cy + dy) for c, (dx, dy) in corners.items()}


def axial(ref, x1, y1, x2, y2, n1, n2, label, d=1.6, hole=0.8):
    pad(f"{ref}.1", x1, y1, n1, d=d, hole=hole)
    pad(f"{ref}.2", x2, y2, n2, d=d, hole=hole)
    silk_lines.append(([(x1, y1), (x2, y2)], 0.15))
    mx, my = (x1 + x2) / 2, (y1 + y2) / 2
    horiz = abs(x2 - x1) > abs(y2 - y1)
    silk_text.append((label, mx, my + (-1.9 if horiz else 0), 1.3, "c"))


# ---------- Placering ----------
S = {}
S["PLAY"] = switch("SW6", 0, 0, "PLAY", "TR", "PLAY")
S["VUP"] = switch("SW7", 0, -20, "VOLUP", "BL", "VOL+")
S["VDN"] = switch("SW8", 0, 20, "VOLDN", "BL", "VOL-")
APP_Y = [44, 63, 82, 101, 120]
for k, y in enumerate(APP_Y):
    S[f"B{k+1}"] = switch(f"SW{k+1}", 0, y, f"B{k+1}", "TR", str(k + 1))

# XIAO ESP32-S3 på stiftlister, USB-C nedåt mot kortets kant
XC = 141.5
right_pins = ["D0", "D1", "D2", "D3", "D4", "D5", "D6"]       # nerifrån och upp
left_pins = ["5V", "GND", "3V3", "D10", "D9", "D8", "D7"]
XIAO = {}
net_of_pin = {"D0": "B1", "D1": "B2", "D2": "B3", "D3": "B4", "D4": "B5", "D5": "PLAY", "D6": "VIBG",
              "D7": "BUZ", "D8": "VOLDN", "D9": "VOLUP", "D10": "BATS", "3V3": "3V3", "GND": "GND", "5V": "NC_5V"}
for i in range(7):
    y = XC + 7.62 - i * 2.54
    for side, names, x in (("R", right_pins, 7.62), ("L", left_pins, -7.62)):
        p = names[i]
        XIAO[p] = (x, y)
        pad(f"U1.{p}", x, y, net_of_pin[p], d=1.7, hole=1.0, shape="square" if p in ("D0",) else "round")
        silk_text.append((p, x + (2.6 if side == "R" else -2.6), y, 1.0, "c"))
silk_lines.append(([(-8.9, 131.0), (8.9, 131.0), (8.9, 152.0), (-8.9, 152.0), (-8.9, 131.0)], 0.15))
silk_text.append(("XIAO ESP32-S3", 0, 137.0, 1.5, "c"))
silk_text.append(("USB-C", 0, 149.5, 1.3, "c"))

# Vibration: R3 (grind), Q1 2N7000 (S-G-D), D1 1N4148 över motorn
axial("R3", 13.0, 9.5, 23.16, 9.5, "VIBG", "GATE", "R3 100")
Q = {"S": (25.5, 6.96), "G": (25.5, 9.5), "D": (25.5, 12.04)}
pad("Q1.S", *Q["S"], "GND", d=1.5, hole=0.8)
pad("Q1.G", *Q["G"], "GATE", d=1.5, hole=0.8)
pad("Q1.D", *Q["D"], "VIBN", d=1.5, hole=0.8)
silk_text.append(("Q1", 28.3, 9.5, 1.3, "c"))
silk_text.append(("S", 23.9, 6.96, 0.9, "c"))
silk_text.append(("D", 23.9, 12.04, 0.9, "c"))
axial("D1", 14.38, 15.5, 22.0, 15.5, "3V3", "VIBN", "D1 1N4148")
silk_lines.append(([(15.6, 14.6), (15.6, 16.4)], 0.3))   # katodring
pad("VIB+", 14.38, 19.5, "3V3", d=2.0, hole=1.0)
pad("VIB-", 22.0, 19.5, "VIBN", d=2.0, hole=1.0)
silk_text.append(("VIB+", 14.38, 21.9, 1.1, "c"))
silk_text.append(("VIB-", 22.0, 21.9, 1.1, "c"))

# Summer: R4 + lödpunkter
axial("R4", -10.0, -0.66, -10.0, 9.5, "BUZR", "BUZ", "R4")
silk_text.append(("100", -8.3, 4.4, 1.0, "c"))
pad("BZ+", -17.0, -0.66, "BUZR", d=2.0, hole=1.0)
pad("BZ-", -17.0, 3.0, "GND", d=2.0, hole=1.0)
silk_text.append(("BZ+", -20.0, -0.66, 1.1, "c"))
silk_text.append(("BZ-", -20.0, 3.0, 1.1, "c"))

# Batterimätning: R1 (BAT+ -> mitt), R2 (mitt -> GND)
axial("R1", -22.0, 2.34, -22.0, 12.5, "BATP", "BATS", "R1")
axial("R2", -18.0, 12.5, -18.0, 22.66, "BATS", "GND", "R2")
silk_text.append(("220k", -25.0, 7.4, 1.0, "c"))
silk_text.append(("220k", -15.6, 17.6, 1.0, "c"))
pad("BAT+", -22.0, -4.0, "BATP", d=2.2, hole=1.1)
silk_text.append(("BAT+", -22.0, -6.6, 1.2, "c"))

# Monteringshål (M3)
for (x, y) in [(-21, -19), (21, -19), (0, 33.2), (0, 128.5)]:
    holes_npth.append((x, y, 3.2))

# ---------- Dragning ----------
RL = {"PLAY": 10.0, "VIBG": 10.8, "B5": 11.6, "B4": 12.4, "B3": 13.2, "B2": 14.0, "B1": 14.8}
LL = {"BUZ": -10.0, "VOLDN": -10.8, "VOLUP": -11.6, "BATS": -12.4, "3V3": -13.2}
pin_of = {v: k for k, v in net_of_pin.items()}

# Appknappar: signalstift (övre höger) -> botten -> via -> topplana
for k in range(5):
    net = f"B{k+1}"
    sx, sy = S[net]["TR"]
    lx = RL[net]
    track([(sx, sy), (lx, sy)], net, "B")
    via(lx, sy, net)
    px, py = XIAO[pin_of[net]]
    track([(lx, sy), (lx, py), (px, py)], net, "F")

# PLAY
sx, sy = S["PLAY"]["TR"]
track([(sx, sy), (RL["PLAY"], sy)], "PLAY", "B")
via(RL["PLAY"], sy, "PLAY")
px, py = XIAO["D5"]
track([(RL["PLAY"], sy), (RL["PLAY"], py), (px, py)], "PLAY", "F")

# VIBG: R3.1 -> lana -> (via) botten -> D6
track([(13.0, 9.5), (RL["VIBG"], 9.5)], "VIBG", "F")
px, py = XIAO["D6"]
track([(RL["VIBG"], 9.5), (RL["VIBG"], py)], "VIBG", "F")
via(RL["VIBG"], py, "VIBG")
track([(RL["VIBG"], py), (px, py)], "VIBG", "B")
# GATE, VIBN
track([(23.16, 9.5), Q["G"]], "GATE", "F")
track([Q["D"], (22.0, 15.5)], "VIBN", "F")
track([(22.0, 15.5), (22.0, 19.5)], "VIBN", "F")
track([(14.38, 15.5), (14.38, 19.5)], "3V3", "F")

# Volym
for key, net in (("VUP", "VOLUP"), ("VDN", "VOLDN")):
    sx, sy = S[key]["BL"]
    lx = LL[net]
    track([(sx, sy), (lx, sy)], net, "B")
    via(lx, sy, net)
    px, py = XIAO[pin_of[net]]
    track([(lx, sy), (lx, py), (px, py)], net, "F")

# Summer: R4.2 (BUZ) är lanans början, R4.1 -> BZ+ på botten
px, py = XIAO["D7"]
track([(LL["BUZ"], 9.5), (LL["BUZ"], py), (px, py)], "BUZ", "F")
track([(-10.0, -0.66), (-17.0, -0.66)], "BUZR", "B")

# Batterimätning
track([(-22.0, -4.0), (-22.0, 2.34)], "BATP", "F")
track([(-22.0, 12.5), (-18.0, 12.5), (LL["BATS"], 12.5)], "BATS", "F")
px, py = XIAO["D10"]
track([(LL["BATS"], 12.5), (LL["BATS"], py), (px, py)], "BATS", "F")

# 3V3: XIAO -> lana upp -> via -> botten tvärs över -> via -> VIB+
px, py = XIAO["3V3"]
CROSS_Y = 29.0
track([(px, py), (LL["3V3"], py), (LL["3V3"], CROSS_Y)], "3V3", "F")
via(LL["3V3"], CROSS_Y, "3V3")
track([(LL["3V3"], CROSS_Y), (14.38, CROSS_Y)], "3V3", "B")
via(14.38, CROSS_Y, "3V3")
track([(14.38, CROSS_Y), (14.38, 19.5)], "3V3", "F")


# ---------- Kortets kontur ----------
def outline_poly():
    head = Point(0, 0).buffer(HEAD_R, 256)
    tail = box(-TAIL_W / 2, 0, TAIL_W / 2, TAIL_END).buffer(-3, join_style=1).buffer(3, 128, join_style=1)
    return unary_union([head, tail]).buffer(3, 64).buffer(-3, 64)   # mjuka inre hörn


BOARD = outline_poly()


# ---------- Geometri per lager och nät ----------
def pad_geom(p):
    if p["shape"] == "square":
        r = p["d"] / 2
        return box(p["x"] - r, p["y"] - r, p["x"] + r, p["y"] + r)
    return Point(p["x"], p["y"]).buffer(p["d"] / 2, 32)


def copper(layer):
    g = []
    for p in pads:
        g.append((p["net"], pad_geom(p), p["name"]))
    for v in vias:
        g.append((v["net"], Point(v["x"], v["y"]).buffer(VIA_D / 2, 24), "via"))
    for t in tracks:
        if t["layer"] == layer:
            g.append((t["net"], LineString(t["pts"]).buffer(t["w"] / 2, 16), "track"))
    return g


def drc():
    errors = []
    inner = BOARD.buffer(-EDGE)
    for layer in ("F", "B"):
        items = copper(layer)
        for i in range(len(items)):
            n1, g1, w1 = items[i]
            if not inner.contains(g1):
                errors.append(f"{layer}: {w1} ({n1}) för nära kanten")
            for j in range(i + 1, len(items)):
                n2, g2, w2 = items[j]
                if n1 == n2:
                    continue
                d = g1.distance(g2)
                if d < CLR:
                    errors.append(f"{layer}: {w1}({n1}) – {w2}({n2}) avstånd {d:.2f}")
        for (hx, hy, hd) in holes_npth:
            hg = Point(hx, hy).buffer(hd / 2 + 0.4)
            for n, g, w in items:
                if g.distance(hg) < 0.01:
                    errors.append(f"{layer}: {w}({n}) för nära monteringshål ({hx},{hy})")
    # Varje signalnät ska nå XIAO: kontrollera att nätets geometri hänger ihop (båda lager + vior)
    nets = {p["net"] for p in pads if not p["net"].startswith("NC")}
    for net in nets:
        geoms = [pad_geom(p) for p in pads if p["net"] == net]
        geoms += [Point(v["x"], v["y"]).buffer(VIA_D / 2) for v in vias if v["net"] == net]
        geoms += [LineString(t["pts"]).buffer(t["w"] / 2) for t in tracks if t["net"] == net]
        if net == "GND":
            continue   # GND sitter ihop via bottenytan
        u = unary_union(geoms)
        parts = len(getattr(u, "geoms", [u]))
        if parts != 1:
            errors.append(f"nät {net} är inte sammanhängande ({parts} delar)")
    return errors


# ---------- GND-yta på botten ----------
def gnd_pour():
    keep = []
    for n, g, w in copper("B"):
        if n != "GND":
            keep.append(g.buffer(0.35))
    for (hx, hy, hd) in holes_npth:
        keep.append(Point(hx, hy).buffer(hd / 2 + 0.6))
    pour = BOARD.buffer(-0.8).difference(unary_union(keep))
    return pour


# ---------- Gerber ----------
def fmt(v):
    return str(int(round(v * 1e6)))


class Gerber:
    def __init__(self, name, func):
        self.lines = ["%FSLAX46Y46*%", "%MOMM*%", f"G04 {name}*", f"%TF.FileFunction,{func}*%", "%LPD*%", "G01*"]
        self.ap = {}
        self.next = 10

    def aperture(self, kind, size):
        key = (kind, round(size, 4))
        if key not in self.ap:
            code = self.next
            self.next += 1
            self.ap[key] = code
            self.lines.insert(4, f"%ADD{code}{'C' if kind == 'C' else 'R'},{size:.4f}{'' if kind == 'C' else 'X%.4f' % size}*%")
        return self.ap[key]

    def flash(self, kind, size, x, y):
        self.lines.append(f"D{self.aperture(kind, size)}*")
        self.lines.append(f"X{fmt(x)}Y{fmt(-y)}D03*")

    def line(self, pts, w):
        self.lines.append(f"D{self.aperture('C', w)}*")
        x, y = pts[0]
        self.lines.append(f"X{fmt(x)}Y{fmt(-y)}D02*")
        for x, y in pts[1:]:
            self.lines.append(f"X{fmt(x)}Y{fmt(-y)}D01*")

    def region(self, ring):
        self.lines.append("G36*")
        pts = list(ring.coords)
        self.lines.append(f"X{fmt(pts[0][0])}Y{fmt(-pts[0][1])}D02*")
        for x, y in pts[1:]:
            self.lines.append(f"X{fmt(x)}Y{fmt(-y)}D01*")
        self.lines.append("G37*")

    def polygon(self, poly):
        """Ytor med hål: rita ytterkant mörk, hål med clear-polaritet."""
        polys = getattr(poly, "geoms", [poly])
        for pg in polys:
            self.lines.append("%LPD*%")
            self.region(pg.exterior)
            if pg.interiors:
                self.lines.append("%LPC*%")
                for r in pg.interiors:
                    self.region(r)
                self.lines.append("%LPD*%")

    def save(self, path):
        self.lines.append("M02*")
        with open(path, "w") as f:
            f.write("\n".join(self.lines) + "\n")


def text_polys(text, x, y, size, anchor="c"):
    from matplotlib.textpath import TextPath
    from matplotlib.font_manager import FontProperties
    from shapely.geometry import Polygon
    tp = TextPath((0, 0), text, size=size, prop=FontProperties(family="DejaVu Sans", weight="bold"))
    polys = [Polygon(p) for p in tp.to_polygons() if len(p) >= 3]
    if not polys:
        return []
    # skilj ytterkonturer från hål (hål ligger inuti en annan kontur)
    shapes = []
    for p in sorted(polys, key=lambda q: -q.area):
        placed = False
        for i, s in enumerate(shapes):
            if s.contains(p.representative_point()):
                shapes[i] = s.difference(p)
                placed = True
                break
        if not placed:
            shapes.append(p)
    u = unary_union(shapes)
    minx, miny, maxx, maxy = u.bounds
    dx = x - (minx + maxx) / 2
    dy = y + (miny + maxy) / 2   # y nedåt: spegla text-y
    from shapely.affinity import scale, translate
    u = scale(u, 1, -1, origin=(0, 0))
    u = translate(u, dx, (y - ( -maxy + -miny) / 2))
    return [u]


def export():
    os.makedirs(OUT, exist_ok=True)
    # Kontur
    g = Gerber("Edge", "Profile,NP")
    g.line(list(BOARD.exterior.coords), 0.1)
    g.save(f"{OUT}/fjarrkontroll-Edge_Cuts.gm1")
    # Koppar
    for layer, fn, func in (("F", "F_Cu.gtl", "Copper,L1,Top"), ("B", "B_Cu.gbl", "Copper,L2,Bot")):
        g = Gerber(layer, func)
        if layer == "B":
            g.polygon(gnd_pour())
            # ta bort yta runt pads/spår från andra nät (redan gjort), rita sedan all koppar
        for p in pads:
            g.flash("R" if p["shape"] == "square" else "C", p["d"], p["x"], p["y"])
        for v in vias:
            g.flash("C", VIA_D, v["x"], v["y"])
        for t in tracks:
            if t["layer"] == layer:
                g.line(t["pts"], t["w"])
        g.save(f"{OUT}/fjarrkontroll-{fn}")
    # Lödmask (öppningar för pads, vior täckta)
    for fn, func in (("F_Mask.gts", "Soldermask,Top"), ("B_Mask.gbs", "Soldermask,Bot")):
        g = Gerber("mask", func)
        for p in pads:
            g.flash("R" if p["shape"] == "square" else "C", p["d"] + 0.1, p["x"], p["y"])
        g.save(f"{OUT}/fjarrkontroll-{fn}")
    # Silkscreen topp
    g = Gerber("silk", "Legend,Top")
    for pts, w in silk_lines:
        g.line(pts, w)
    for (txt, x, y, size, a) in silk_text:
        for u in text_polys(txt, x, y, size, a):
            g.polygon(u)
    for (txt, x, y, size) in [("FJARRKONTROLL", 0, -27.0, 2.0), ("gbgbatel 2026", 0, 30.0 + 7.5, 1.2)]:
        pass
    for (txt, x, y, size) in [("FJARRKONTROLL v1", 0, -28.2, 1.8)]:
        for u in text_polys(txt, x, y, size):
            g.polygon(u)
    g.save(f"{OUT}/fjarrkontroll-F_SilkS.gto")
    # Borrfil (Excellon)
    tools = {}
    for p in pads:
        tools.setdefault((p["hole"], "P"), []).append((p["x"], p["y"]))
    for v in vias:
        tools.setdefault((VIA_HOLE, "P"), []).append((v["x"], v["y"]))
    lines = ["M48", "; Fjarrkontroll PTH", "FMAT,2", "METRIC,TZ"]
    pth = sorted(k for k in tools)
    for i, (d, _) in enumerate(pth, 1):
        lines.append(f"T{i}C{d:.3f}")
    lines.append("%")
    lines.append("G90")
    lines.append("G05")
    for i, k in enumerate(pth, 1):
        lines.append(f"T{i}")
        for x, y in tools[k]:
            lines.append(f"X{x:.3f}Y{-y:.3f}")
    lines.append("M30")
    open(f"{OUT}/fjarrkontroll-PTH.drl", "w").write("\n".join(lines) + "\n")
    lines = ["M48", "; Fjarrkontroll NPTH", "FMAT,2", "METRIC,TZ", "T1C3.200", "%", "G90", "G05", "T1"]
    for x, y, d in holes_npth:
        lines.append(f"X{x:.3f}Y{-y:.3f}")
    lines.append("M30")
    open(f"{OUT}/fjarrkontroll-NPTH.drl", "w").write("\n".join(lines) + "\n")
    # Zip för JLCPCB
    with zipfile.ZipFile(f"{OUT}/fjarrkontroll_gerber.zip", "w", zipfile.ZIP_DEFLATED) as z:
        for f in os.listdir(OUT):
            if f.startswith("fjarrkontroll-"):
                z.write(f"{OUT}/{f}", f)


def render(path, layer_view="both"):
    import matplotlib
    matplotlib.use("Agg")
    import matplotlib.pyplot as plt
    from matplotlib.patches import Polygon as MPoly
    fig, ax = plt.subplots(figsize=(6, 13), dpi=170)
    ax.set_facecolor("white")

    def fill(geom, color, alpha=1.0, z=1):
        for pg in getattr(geom, "geoms", [geom]):
            if pg.is_empty:
                continue
            ax.add_patch(MPoly(list(pg.exterior.coords), closed=True, fc=color, ec="none", alpha=alpha, zorder=z))
            for r in pg.interiors:
                ax.add_patch(MPoly(list(r.coords), closed=True, fc="#1b5e20", ec="none", zorder=z + 0.1))

    fill(BOARD, "#1b5e20", z=0)
    fill(gnd_pour(), "#2e7d32", alpha=0.9, z=1)
    for t in tracks:
        if t["layer"] == "B":
            fill(LineString(t["pts"]).buffer(t["w"] / 2), "#4fc3f7", z=2)
    for t in tracks:
        if t["layer"] == "F":
            fill(LineString(t["pts"]).buffer(t["w"] / 2), "#ef5350", z=3)
    for p in pads:
        fill(pad_geom(p), "#d4af37", z=4)
        ax.add_patch(plt.Circle((p["x"], p["y"]), p["hole"] / 2, color="#111", zorder=5))
    for v in vias:
        ax.add_patch(plt.Circle((v["x"], v["y"]), VIA_D / 2, color="#d4af37", zorder=4))
        ax.add_patch(plt.Circle((v["x"], v["y"]), VIA_HOLE / 2, color="#111", zorder=5))
    for x, y, d in holes_npth:
        ax.add_patch(plt.Circle((x, y), d / 2, color="white", zorder=5))
    for pts, w in silk_lines:
        xs, ys = zip(*pts)
        ax.plot(xs, ys, color="white", lw=w * 4, zorder=6)
    for (txt, x, y, size, a) in silk_text:
        ax.text(x, y, txt, color="white", fontsize=size * 3.2, ha="center", va="center", zorder=7, weight="bold")
    ax.text(0, -28.2, "FJARRKONTROLL v1", color="white", fontsize=6, ha="center", va="center", zorder=7, weight="bold")
    ax.set_xlim(-36, 36)
    ax.set_ylim(156, -36)
    ax.set_aspect("equal")
    ax.axis("off")
    ax.set_title("Röd = spår ovansida, blå = spår undersida, grön = GND-yta", fontsize=8)
    fig.savefig(path, bbox_inches="tight", facecolor="white")


if __name__ == "__main__":
    errs = drc()
    print(f"DRC: {len(errs)} fel")
    for e in errs:
        print("  ", e)
    b = BOARD.bounds
    print(f"Kortets mått: {b[2]-b[0]:.1f} x {b[3]-b[1]:.1f} mm")
    export()
    render(f"{OUT}/kretskort.png")
