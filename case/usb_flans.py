"""
USB-fläns till Mindre: limmas på insidan av gaveln och håller om USB-C-kontaktens metallskal, så att kabeln belastar
lådan i stället för lödningarna. Kör: VARIANT=mindre FIN=1 python3 usb_flans.py
Lokalt: x = bredd, y = 0 vid gavelns insida (plus = ut i hålet), z = 0 vid kontaktens mitt.
Skalet 8,94 x 3,2 mm (vanligt mått), utstick 1,51 mm från XIAO:ns kant (Seeeds fotavtryck).
"""
import os
import cadquery as cq
import handkontroll_v2 as h

SHELL_W, SHELL_H = 8.94, 3.2
FRONT = (h.pcb.XC + 10.48 + 1.51) - (h.pcb.TAIL_END + h.GAP)     # kontaktens framkant, y lokalt (0,99)
USB_Z = h.BOARD_Z + h.BOARD_T + 2.6 + h.USB_DZ                    # kontaktens mitt i lådan
RING_D = 0.92          # kragens djup in i hålet (kontakten når 0,07 mm längre ut, så att pluggen bottnar i kontakten)
RING_OW, RING_OH = 10.4, 5.0   # kragens yttermått i hålet 11,0 x 5,6: 0,3 mm luft runt om för lim och inpassning
PLATE_X, PLATE_Z0, PLATE_Z1, PLATE_T = 7.5, -0.6, 2.4, 1.5
SAD_X, SAD_L, SAD_Z1 = 6.0, 5.0, 4.2


def slot(w, hgt, y0, y1):
    return cq.Workplane("XZ").workplane(offset=-y0).slot2D(w, hgt).extrude(-(y1 - y0))


def box(x0, x1, y0, y1, z0, z1):
    return cq.Workplane("XY").box(x1 - x0, y1 - y0, z1 - z0, centered=False).translate((x0, y0, z0))


def make(clr):
    f = slot(RING_OW, RING_OH, -0.5, RING_D).cut(box(-9, 9, -0.6, 0, -4, PLATE_Z0))      # krage i hålet
    # platta mot gaveln + sadel över kontakten, smalnar 45° bakåt (går fri från stiften)
    prof = [(-PLATE_X, 0), (PLATE_X, 0), (PLATE_X, -PLATE_T), (SAD_X, -PLATE_T - (PLATE_X - SAD_X)), (SAD_X, -SAD_L),
            (-SAD_X, -SAD_L), (-SAD_X, -PLATE_T - (PLATE_X - SAD_X)), (-PLATE_X, -PLATE_T)]
    b = cq.Workplane("XY").workplane(offset=PLATE_Z0).polyline(prof).close().extrude(PLATE_Z1 - PLATE_Z0)
    b = b.edges("|Y and >Z").fillet(0.8)
    b = b.cut(box(-9, 9, -SAD_L - 1, -PLATE_T, PLATE_Z0 - 1, 0.0))                          # fritt över knapparna på XIAO
    top = cq.Workplane("YZ").workplane(offset=-SAD_X + 0.8).polyline(
        [(-1.9, 2.0), (-1.9, PLATE_Z1), (-1.9 - (SAD_Z1 - PLATE_Z1), SAD_Z1), (-SAD_L, SAD_Z1), (-SAD_L, 2.0)]).close().extrude(2 * SAD_X - 1.6)
    f = f.union(b).union(top)
    f = f.cut(slot(SHELL_W + 2 * clr, SHELL_H + 2 * clr, -SAD_L - 1, 2))
    f = f.cut(box(-(SHELL_W / 2 + clr), SHELL_W / 2 + clr, -SAD_L - 1, -0.0, -4, 0.0))         # öppen nedåt innanför gaveln
    return f


def placed(f):
    """Vänd till lådans koordinater: lokalt +y = utåt = modellens -y."""
    return f.rotate((0, 0, 0), (0, 0, 1), 180).translate((0, h.END_Y, USB_Z))


if __name__ == "__main__":
    for name, clr in (("usb_flans_tajt", 0.10), ("usb_flans_normal", 0.18)):
        f = make(clr)
        assert f.solids().size() == 1, f.solids().size()
        p = f.rotate((0, 0, 0), (1, 0, 0), -90)                                             # kragen mot plattan
        bb = p.val().BoundingBox()
        p = p.translate((-(bb.xmin + bb.xmax) / 2, -(bb.ymin + bb.ymax) / 2, -bb.zmin))
        cq.exporters.export(p, f"{h.OUT}/{name}.stl", tolerance=0.005, angularTolerance=0.05)
        cq.exporters.export(placed(f), f"/tmp/{name}_pl.stl", tolerance=0.01, angularTolerance=0.05)
        print(name, [round(v, 2) for v in (bb.xlen, bb.ylen, bb.zlen)], "volym", round(f.val().Volume(), 1))
    print("FRONT", round(FRONT, 2), "USB_Z", USB_Z)
    base, _ = h.make_base(); lid = h.make_lid()
    for dx in (-.3, 0, .3):
        for dz in (-.3, 0, .3):
            q = placed(make(0.10)).translate((dx, 0, dz))
            vb = base.intersect(q); vl = lid.intersect(q)
            print(dx, dz, "krock låda", round(sum(s.Volume() for s in vb.solids().vals()), 3), "lock", round(sum(s.Volume() for s in vl.solids().vals()), 3))
    # Delar till 3D-vyn (i lådans koordinater): flänsen på plats, XIAO-kortet och kontakten som enkla klossar
    V = h.OUT + "/vy"
    os.makedirs(V, exist_ok=True)
    cq.exporters.export(placed(make(0.18)), f"{V}/flans.stl", tolerance=0.02, angularTolerance=0.1)
    zb = USB_Z - SHELL_H / 2
    xi = cq.Workplane("XY").workplane(offset=zb - 1.2).center(0, -h.pcb.XC).rect(17.8, 20.96).extrude(1.2).edges("|Z").fillet(1.9)
    can = cq.Workplane("XY").workplane(offset=zb).center(0, -h.pcb.XC + 4.0).rect(13, 11).extrude(1.8)
    cq.exporters.export(xi, f"{V}/xiao.stl"); cq.exporters.export(placed(slot(SHELL_W, SHELL_H, FRONT - 7.3, FRONT).cut(slot(SHELL_W - .6, SHELL_H - .6, FRONT - 6, FRONT + 1))), f"{V}/usb.stl", tolerance=0.02, angularTolerance=0.1)
    cq.exporters.export(can, f"{V}/modul.stl")
