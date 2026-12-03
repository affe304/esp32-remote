"""
Kretskort för handkontrollen: rund huvuddel (play, volym +/-) och knapp 1-5 i en rad.
Genererar Gerber (RS-274X) + Excellon-borrfil + förhandsbild. Kör: python3 pcb.py
Koordinater i mm, y nedåt (i Gerber vänds y). Topp = signaler, botten = GND-yta.
"""
import math, os, zipfile
from shapely.geometry import Point, LineString, box
from shapely.ops import unary_union

OUT = "out"
HEAD_R = 36.0
TAIL_W = 34.0
TAIL_END = 152.0
TRACE = 0.4          # spårbredd
CLR = 0.25           # minsta avstånd koppar-koppar (DRC)
EDGE = 0.5           # minsta avstånd koppar-kant
VIA_D, VIA_HOLE = 0.6, 0.3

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
    if label:
        silk_text.append((label, mx, my + (-1.9 if horiz else 0), 1.3, "c"))


# ---------- Placering ----------
S = {}
S["PLAY"] = switch("SW6", 0, 0, "PLAY", "TR", "PLAY")
S["VUP"] = switch("SW7", 0, -20, "VUPR", "BL", "VOL+")
S["VDN"] = switch("SW8", 0, 20, "VOL", "BL", "VOL-")
S["PREV"] = switch("SW9", -20, 0, "TRACK", "BR", "|<<")
S["NEXT"] = switch("SW10", 20, 0, "NEXTR", "BL", ">>|")
APP_Y = [44, 63, 82, 101, 120]
for k, y in enumerate(APP_Y):
    S[f"B{k+1}"] = switch(f"SW{k+1}", 0, y, f"B{k+1}", "TR", str(k + 1))

# XIAO ESP32-S3 på stiftlister, USB-C nedåt mot kortets kant
XC = 141.5
right_pins = ["D0", "D1", "D2", "D3", "D4", "D5", "D6"]       # nerifrån och upp
left_pins = ["5V", "GND", "3V3", "D10", "D9", "D8", "D7"]
XIAO = {}
net_of_pin = {"D0": "B1", "D1": "B2", "D2": "B3", "D3": "B4", "D4": "B5", "D5": "PLAY", "D6": "VIBG",
              "D7": "BUZ", "D8": "VOL", "D9": "TRACK", "D10": "BATS", "3V3": "3V3", "GND": "GND", "5V": "NC_5V"}
for i in range(7):
    y = XC + 7.62 - i * 2.54
    for side, names, x in (("R", right_pins, 7.62), ("L", left_pins, -7.62)):
        pn = names[i]
        XIAO[pn] = (x, y)
        pad(f"U1.{pn}", x, y, net_of_pin[pn], d=1.7, hole=1.0, shape="square" if pn == "D0" else "round")
        silk_text.append((pn, x + (2.6 if side == "R" else -2.6), y, 1.0, "c"))
silk_lines.append(([(-8.9, 131.0), (8.9, 131.0), (8.9, 152.0), (-8.9, 152.0), (-8.9, 131.0)], 0.15))
silk_text.append(("XIAO ESP32-S3", 0, 137.0, 1.5, "c"))
silk_text.append(("BAT", 4.0, XC + 5.2, 0.9, "c"))
silk_text.append(("USB-C", 0, 149.5, 1.3, "c"))

# --- Komponentkolumn längs svansens vänsterkant (x = -15.4) ---
CX = -15.4
pad("BAT+", CX, 37.5, "BATP", d=2.0, hole=1.0)
silk_text.append(("BAT+", CX - 0.2, 34.9, 1.0, "c"))
axial("R1", CX, 41.0, CX, 51.16, "BATP", "BATS", "")
axial("R2", CX, 54.0, CX, 64.16, "BATS", "GND", "")
axial("R5", CX, 67.0, CX, 77.16, "VOL", "3V3", "")
axial("R7", CX, 80.0, CX, 90.16, "TRACK", "3V3", "")
axial("R4", CX, 93.0, CX, 103.16, "BUZ", "BUZR", "")
pad("BZ+", CX, 106.6, "BUZR", d=2.0, hole=1.0)
pad("BZ-", CX, 109.8, "GND", d=2.0, hole=1.0)
for ref, yy, val in (("R1", 46.1, "120k"), ("R2", 59.1, "120k"), ("R5", 72.1, "10k"), ("R7", 85.1, "10k"), ("R4", 98.1, "100")):
    silk_text.append((ref, CX - 0.1, yy - 1.6, 0.9, "c"))
    silk_text.append((val, CX - 0.1, yy + 1.4, 0.8, "c"))
silk_text.append(("BZ+", CX, 112.6, 0.9, "c"))
silk_text.append(("BZ-", CX, 114.0, 0.9, "c"))

# --- Volymstege: VOL- direkt, VOL+ via R6 1,5k (huvudets vänstra del) ---
axial("R6", -10.0, 7.0, -10.0, 17.16, "VUPR", "VOL", "")
silk_text.append(("R6 1k", -12.6, 12.0, 0.9, "c"))

# --- Spårbytesstege: PREV direkt, NEXT via R8 1,5k ---
axial("R8", 17.5, 8.5, 17.5, 18.66, "NEXTR", "TRACK", "")
silk_text.append(("R8 1k", 20.0, 13.6, 0.9, "c"))

# --- Vibration (övre högra delen) ---
axial("R3", 13.0, -13.0, 23.16, -13.0, "VIBG", "GATE", "R3 100")
Q = {"S": (25.5, -15.54), "G": (25.5, -13.0), "D": (25.5, -10.46)}
pad("Q1.S", *Q["S"], "GND", d=1.5, hole=0.8)
pad("Q1.G", *Q["G"], "GATE", d=1.5, hole=0.8)
pad("Q1.D", *Q["D"], "VIBN", d=1.5, hole=0.8)
silk_text.append(("Q1", 28.2, -13.0, 1.2, "c"))
silk_text.append(("S", 27.6, -16.4, 0.8, "c"))
silk_text.append(("D", 27.6, -9.6, 0.8, "c"))
axial("D1", 15.0, -8.5, 22.62, -8.5, "3V3", "VIBN", "D1")
silk_lines.append(([(16.2, -9.4), (16.2, -7.6)], 0.3))   # katodring
pad("VIB+", 15.0, -19.0, "3V3", d=2.0, hole=1.0)
pad("VIB-", 29.0, -8.5, "VIBN", d=2.0, hole=1.0)
silk_text.append(("VIB+", 15.0, -21.4, 1.0, "c"))
silk_text.append(("VIB-", 29.5, -6.1, 1.0, "c"))

# Monteringshål (M3)
# M2,5: huvudet + (0,32) skruvas genom lådan i lockets insatser, (0,72.5) och (0,128.5) skruvas i botten
MOUNT_HOLES = [(-18, -24), (18, -24), (0, 32.0), (0, 72.5), (0, 128.5)]
for (x, y) in MOUNT_HOLES:
    holes_npth.append((x, y, 2.7))

# ---------- Dragning ----------
RL = {"PLAY": 10.0, "VIBG": 10.8, "B5": 11.6, "B4": 12.4, "B3": 13.2, "B2": 14.0, "B1": 14.8}
LL = {"BUZ": -10.0, "VOL": -10.8, "TRACK": -11.6, "BATS": -12.4, "3V3": -13.2}
pin_of = {v: k for k, v in net_of_pin.items()}

def lane_to_xiao(net, lane_x, top_y, side_layer="F"):
    px, py = XIAO[pin_of[net]]
    track([(lane_x, top_y), (lane_x, py), (px, py)], net, "F")

# Appknappar
for k in range(5):
    net = f"B{k+1}"
    sx, sy = S[net]["TR"]
    lx = RL[net]
    track([(sx, sy), (lx, sy)], net, "B")
    via(lx, sy, net)
    lane_to_xiao(net, lx, sy)

# PLAY
sx, sy = S["PLAY"]["TR"]
track([(sx, sy), (RL["PLAY"], sy)], "PLAY", "B")
via(RL["PLAY"], sy, "PLAY")
lane_to_xiao("PLAY", RL["PLAY"], sy)

# VIBG: R3.1 (13,-10) -> lana x=10.8 -> ner -> via -> botten -> D6
track([(13.0, -13.0), (RL["VIBG"], -13.0)], "VIBG", "F")
px, py = XIAO["D6"]
track([(RL["VIBG"], -13.0), (RL["VIBG"], py)], "VIBG", "F")
via(RL["VIBG"], py, "VIBG")
track([(RL["VIBG"], py), (px, py)], "VIBG", "B")
track([(23.16, -13.0), Q["G"]], "GATE", "F")
track([Q["D"], (22.62, -8.5)], "VIBN", "F")
track([(22.62, -8.5), (29.0, -8.5)], "VIBN", "F")
track([(15.0, -8.5), (15.0, -19.0)], "3V3", "F")

# VOL: VOL- (BL-stift) -> via på VOL-lanan; VOL+ -> R6 -> VOL
sx, sy = S["VDN"]["BL"]
track([(sx, sy), (LL["VOL"], sy)], "VOL", "B")
via(LL["VOL"], sy, "VOL")
lane_to_xiao("VOL", LL["VOL"], sy)
track([(-10.0, 17.16), (LL["VOL"], sy)], "VOL", "F")
sx, sy = S["VUP"]["BL"]
track([(sx, sy), (-10.0, sy), (-10.0, 7.0)], "VUPR", "F")

# TRACK: PREV (BR-stift) -> lana; NEXT -> R8 -> botten tvärs över -> via på TRACK-lanan
sx, sy = S["PREV"]["BR"]
TRACK_TOP = 5.0
track([(sx, sy), (sx, TRACK_TOP), (LL["TRACK"], TRACK_TOP)], "TRACK", "F")
lane_to_xiao("TRACK", LL["TRACK"], TRACK_TOP)
sx, sy = S["NEXT"]["BL"]
track([(sx, sy), (17.5, 8.5)], "NEXTR", "F")
track([(17.5, 18.66), (17.5, 12.0), (LL["TRACK"], 12.0)], "TRACK", "B")
via(LL["TRACK"], 12.0, "TRACK")

# BUZ, BATS, 3V3: lanor från XIAO upp till komponentkolumnen
lane_to_xiao("BUZ", LL["BUZ"], 93.0)
via(LL["BUZ"], 93.0, "BUZ")
track([(CX, 93.0), (LL["BUZ"], 93.0)], "BUZ", "B")
track([(CX, 103.16), (CX, 106.6)], "BUZR", "F")

lane_to_xiao("BATS", LL["BATS"], 51.16)
via(LL["BATS"], 51.16, "BATS")
track([(CX, 51.16), (LL["BATS"], 51.16)], "BATS", "B")
track([(CX, 51.16), (CX, 54.0)], "BATS", "F")
track([(CX, 37.5), (CX, 41.0)], "BATP", "F")

via(LL["VOL"], 67.0, "VOL")
track([(CX, 67.0), (LL["VOL"], 67.0)], "VOL", "B")
via(LL["TRACK"], 80.0, "TRACK")
track([(CX, 80.0), (LL["TRACK"], 80.0)], "TRACK", "B")

CROSS_Y = 27.0
lane_to_xiao("3V3", LL["3V3"], CROSS_Y)
track([(CX, 77.16), (LL["3V3"], 77.16)], "3V3", "F")
track([(CX, 90.16), (LL["3V3"], 90.16)], "3V3", "F")
via(LL["3V3"], CROSS_Y, "3V3")
track([(LL["3V3"], CROSS_Y), (20.0, CROSS_Y)], "3V3", "B")
via(20.0, CROSS_Y, "3V3")
track([(20.0, CROSS_Y), (20.0, -8.5), (15.0, -8.5)], "3V3", "F")


# ---------- Kortets kontur ----------
def outline_poly():
    head = Point(0, 0).buffer(HEAD_R, 256)
    tail = box(-TAIL_W / 2, 0, TAIL_W / 2, TAIL_END).buffer(-3, join_style=1).buffer(3, 128, join_style=1)
    return unary_union([head, tail]).buffer(3, 64).buffer(-3, 64)   # mjuka inre hörn


# Urtag under XIAO:ns batteriplattor (BAT+/BAT- på XIAO:ns undersida) när den löds platt mot kortet
BAT_CUT = box(2.0, XC - 1.2, 6.0, XC + 3.9)
BOARD = outline_poly().difference(BAT_CUT)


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
    for ring in BOARD.interiors:
        g.line(list(ring.coords), 0.1)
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
    for (txt, x, y, size) in [("FJARRKONTROLL v2", 0, -31.0, 1.8)]:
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
    lines = ["M48", "; Fjarrkontroll NPTH", "FMAT,2", "METRIC,TZ", "T1C2.700", "%", "G90", "G05", "T1"]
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
    ax.add_patch(MPoly(list(BAT_CUT.exterior.coords), closed=True, fc="white", ec="#1b5e20", zorder=9))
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
    ax.text(0, -31.0, "FJARRKONTROLL v2", color="white", fontsize=6, ha="center", va="center", zorder=7, weight="bold")
    ax.set_xlim(-38, 38)
    ax.set_ylim(156, -39)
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


# ---------- Monteringsfiler för JLCPCB (BOM + CPL) ----------
def assembly_files():
    import csv
    parts = []   # (ref, value, footprint, x, y, rot)
    sw_refs = {"PLAY": "SW6", "VUP": "SW7", "VDN": "SW8", "PREV": "SW9", "NEXT": "SW10"}
    for key, ref in list(sw_refs.items()) + [(f"B{k}", f"SW{k}") for k in range(1, 6)]:
        c = S[key]
        cx = (c["TL"][0] + c["BR"][0]) / 2
        cy = (c["TL"][1] + c["BR"][1]) / 2
        parts.append((ref, "Tactile switch 12x12x7.3mm", "SW_PUSH_12mm_THT", cx, cy, 0))
    by = {p["name"]: p for p in pads}

    def axial_part(ref, value, fp):
        a, b = by[f"{ref}.1"], by[f"{ref}.2"]
        rot = 0 if abs(a["x"] - b["x"]) > abs(a["y"] - b["y"]) else 90
        parts.append((ref, value, fp, (a["x"] + b["x"]) / 2, (a["y"] + b["y"]) / 2, rot))

    for ref, val in (("R1", "120k"), ("R2", "120k"), ("R3", "100"), ("R4", "100"),
                     ("R5", "10k"), ("R6", "1k"), ("R7", "10k"), ("R8", "1k")):
        axial_part(ref, val, "R_Axial_DIN0207_L6.3mm_P10.16mm")
    axial_part("D1", "1N4148", "D_DO-35_P7.62mm")
    g = by["Q1.G"]
    parts.append(("Q1", "2N7000", "TO-92_Inline", g["x"], g["y"], 90))
    with open(f"{OUT}/fjarrkontroll_BOM.csv", "w", newline="") as f:
        w = csv.writer(f)
        w.writerow(["Comment", "Designator", "Footprint", "JLCPCB Part #"])
        groups = {}
        for ref, val, fp, x, y, r in parts:
            groups.setdefault((val, fp), []).append(ref)
        # JLCPCB-nummer (kontrollerade mot JLCPCB/LCSC). 1,5k saknar känt nummer: sök på tillverkarnumret.
        jlc = {"Tactile switch 12x12x7.3mm": ("Omron B3F-4055", "C84931"),
               "120k": ("CR1/4W-120K±5%-ST52", "C479254"),
               "100": ("CR1/4W-100Ω±5%-ST52", "C2894648"),
               "10k": ("CR1/4W-10K±5%-ST52", "C2894649"),
               "1k": ("CR1/4W-1K±5%-ST52", "C2894660"),
               "1N4148": ("1N4148", "C402212"),
               "2N7000": ("2N7000", "C9114")}
        for (val, fp), refs in groups.items():
            mpn, code = jlc.get(val, (val, ""))
            w.writerow([mpn, ",".join(refs), fp, code])
    with open(f"{OUT}/fjarrkontroll_CPL.csv", "w", newline="") as f:
        w = csv.writer(f)
        w.writerow(["Designator", "Mid X", "Mid Y", "Layer", "Rotation"])
        for ref, val, fp, x, y, r in parts:
            w.writerow([ref, f"{x:.2f}mm", f"{-y:.2f}mm", "Top", r])
    return parts


if __name__ == "__main__":
    ps = assembly_files()
    print(len(ps), "komponenter i BOM/CPL")
