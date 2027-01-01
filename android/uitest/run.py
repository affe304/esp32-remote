"""Kör ljudboksspelaren i en emulator: lägger in böcker, trycker runt, tar skärmbilder och kontrollerar läget."""
import subprocess, time, re, os, html, sys
PKG = "se.gbgbatel.fjarrkontroll"; D = f"/data/data/{PKG}"; OUT = "shots"; os.makedirs(OUT, exist_ok=True)
log = open(f"{OUT}/logg.txt", "w"); bad = []
def sh(c, **k): return subprocess.run(c, shell=True, capture_output=True, text=True, **k).stdout
def adb(c): return sh(f'adb shell "{c}"')
def note(*a): print(*a, flush=True); print(*a, file=log, flush=True)
def check(n, ok, extra=""):
    note("OK " if ok else "FEL", n, extra)
    if not ok: bad.append(n)
def shot(n): time.sleep(1.2); sh(f"adb exec-out screencap -p > {OUT}/{n}.png")
def nodes():
    for _ in range(6):
        adb("rm -f /sdcard/u.xml"); adb("uiautomator dump /sdcard/u.xml"); x = adb("cat /sdcard/u.xml")
        if "isn't responding" in x or "keeps stopping" in x:
            m = re.search(r'text="(?:Wait|Close app)"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', x)
            if m: a = list(map(int, m.groups())); adb(f"input tap {(a[0]+a[2])//2} {(a[1]+a[3])//2}")
            note("systemruta stängd"); time.sleep(2); continue
        if "<node" in x: break
        time.sleep(1)
    r = []
    for m in re.finditer(r"<node [^>]*>", x):
        g = lambda k: html.unescape((re.search(rf' {k}="([^"]*)"', m[0]) or [0, ""])[1])
        b = list(map(int, re.findall(r"\d+", g("bounds"))))
        if len(b) == 4: r.append((g("text"), g("content-desc"), b))
    return r
def texts(): return [t or d for t, d, _ in nodes() if t or d]
def tap(name):
    ns = nodes()
    for t, d, b in [n for n in ns if name in n[:2]] or [n for n in ns if n[0].startswith(name) or n[1].startswith(name)]:
        if True:
            adb(f"input tap {(b[0]+b[2])//2} {(b[1]+b[3])//2}"); time.sleep(1); return True
    check(f"hittar '{name}'", False, str(texts())); return False
def session():
    x = adb("dumpsys media_session"); i = x.find("ljudbok " + PKG)
    if i < 0: i = x.find(PKG + "/ljudbok")
    m = re.search(r"state=PlaybackState \{state=(\w+)(?:\((\d)\))?, position=(\d+).*?speed=([\d.]+)", x[i:] if i >= 0 else "")
    return (m[2] or m[1], int(m[3]), m[4]) if m else None
def playing(): s = session(); return bool(s) and s[0] in ("3", "PLAYING")

apk = sys.argv[1]
sh("adb root"); time.sleep(4); sh("adb wait-for-device")
adb("settings put global hide_error_dialogs 1; settings put global window_animation_scale 0; settings put secure immersive_mode_confirmations confirmed; am force-stop com.google.android.apps.nexuslauncher")
note(sh(f"adb install -g {apk}"))
def seed(books, dark="no"):
    adb(f"am force-stop {PKG}"); adb(f"cmd uimode night {dark}")
    uid = adb(f"stat -c %u {D}").strip()
    adb(f"rm -rf {D}/files/books {D}/shared_prefs/audiobook.xml; mkdir -p {D}/files/books/1 {D}/shared_prefs")
    import json
    lib = []
    for bid, title, files in books:
        uris = []
        for loc, name in files:
            sh(f'adb push "{loc}" "{D}/files/books/1/{name}"'); uris.append(f"file://{D}/files/books/1/" + name.replace(" ", "%20"))
        h = 0
        for ch in "|".join(uris): h = (h * 31 + ord(ch)) & 0xffffffff
        bid = str(h - (1 << 32) if h >> 31 else h)   # samma id som appen räknar fram
        lib.append(dict(id=bid, title=title, uris="|".join(uris)))
    open("a.xml", "w").write(f"<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map><string name=\"library\">{html.escape(json.dumps(lib))}</string></map>")
    sh(f"adb push a.xml {D}/shared_prefs/audiobook.xml")
    adb(f"chown -R {uid}:{uid} {D}/files {D}/shared_prefs; restorecon -R {D}")
def start(): adb(f"am start -W -n {PKG}/.MainActivity --es open books"); time.sleep(5)

adb(f"mkdir -p {D}/files")
import datetime, random
random.seed(3); now = datetime.datetime.now(datetime.timezone.utc).replace(tzinfo=None); rows = []
for back, times in ((2, ["01:12", "07:48", "07:49", "09:10", "12:30", "18:05", "21:40"]), (1, ["03:20", "06:55", "07:02", "08:30", "13:15", "13:16", "19:45", "22:10"]), (0, ["04:01", "04:02", "05:30"])):
    for t in times:
        h, m = map(int, t.split(":")); d = (now - datetime.timedelta(days=back)).replace(hour=h, minute=m, second=5)
        k = random.choice(["Knapp 1\tLjudbok: senast spelade", "Knapp 3\tLäs upp klockan", "Play/paus\t", "Knapp 2, långt\tApp: Spotify"])
        rows.append(f"{int(d.replace(tzinfo=datetime.timezone.utc).timestamp()*1000)}\t{k}\n")
open("k.txt", "w").write("".join(rows)); adb("setprop persist.sys.timezone UTC"); sh(f"adb push k.txt {D}/files/knapptryck.txt")
u = adb(f"stat -c %u {D}").strip(); adb(f"chown -R {u}:{u} {D}/files; restorecon -R {D}")
adb(f"am start -W -n {PKG}/.MainActivity"); time.sleep(8); shot("00_huvudsida")
def down(): adb("input swipe 540 1900 540 500 300"); time.sleep(1)
def up():
    for _ in range(3): adb("input swipe 540 500 540 2000 150")
    time.sleep(1)
down(); shot("00b_huvudsida_ner")
for n, name, scroll in (("a", "Knapptryck", 1), ("b", "Fjärrkontrollen", 1), ("c", "Röst och uppläsning", 1), ("d", "Samtal", 1), ("e", "Förbjudna tider", 1), ("f", "Låst telefon", 1), ("g", "Behörigheter", 1), ("h", "Uppdatering och felsökning", 1)):
    if name not in texts(): down()
    if not tap(name): continue
    if n == "a": tap("Visa alla tryck"); t = texts(); check("knapploggen visar första tryck", "06:55" in " ".join(t) and "07:48" in " ".join(t), str(t))
    shot(f"01{n}_{n}"); adb("input keyevent 4"); time.sleep(1)
up()
if tap("2"): shot("01i_knapp"); tap("Ändra"); shot("01j_funktion"); adb("input keyevent 4"); adb("input keyevent 4")
# Bokknappen ska följa boken man lyssnar på, även om den ställdes in på en annan bok
def buttons(acts):
    x = "".join(f'<string name="act{i}">AUDIOBOOK&#31;{html.escape("|".join(f"file://{D}/files/books/1/" + n.replace(" ", "%20") for n in files))}&#31;{name}</string>' for i, (files, name) in acts.items())
    open("f.xml", "w").write(f"<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>{x}</map>"); sh(f"adb push f.xml {D}/shared_prefs/fjarrkontroll.xml")
    u = adb(f"stat -c %u {D}").strip(); adb(f"chown -R {u}:{u} {D}/shared_prefs; restorecon -R {D}")
def now_book(): m = re.search(r"description=([^\n]*)", adb("dumpsys media_session").split(PKG, 1)[-1]); return m[1] if m else ""
def press(n):
    adb(f"am start -W -n {PKG}/.MainActivity"); time.sleep(3)
    if "Ljudböcker" in texts() and "Biblioteket" in texts(): adb("input keyevent 4"); time.sleep(1)
    up(); "Testa" in texts() or tap(n); tap("Testa"); time.sleep(9)
F2, F3 = "0001_Saga 2 - Den langa vandringen till fyren.mp3", "0002_Saga 3 - Vintern da sjon sjong.mp3"
two = [("a", "Saga 2 - Den langa vandringen till fyren", [("s2.mp3", F2)]), ("b", "Saga 3 - Vintern da sjon sjong", [("s3.mp3", F3)])]
for n, acts in (("låst till Saga 2", {0: ([F2], "Saga 2")}), ("kvar på gamla pp", {0: ([F2, F3], "pp"), 1: ([F2, F3], "pp")})):
    seed(two); buttons(acts); start(); tap("Spela Saga 3"); time.sleep(3); check(f"{n}: Saga 3 spelar", playing() and "Saga 3" in now_book(), now_book())
    adb("cmd media_session dispatch play-pause"); time.sleep(2)
    adb(f"am force-stop {PKG}"); press("1"); check(f"{n}: knappen fortsätter Saga 3", playing() and "Saga 3" in now_book(), now_book() + str(session())); shot("02_knapp_" + n.split()[0])
    press("1"); check(f"{n}: nästa tryck pausar Saga 3", not playing() and "Saga 3" in now_book(), now_book() + str(session()))
seed([]); start(); shot("02_a_tomt")
tap("Lägg till bok"); shot("02_b_lagg_till"); adb("input keyevent 4")
seed([("x1", "pp (2 filer)", [("s2.mp3", "0001_Saga 2 - Den langa vandringen till fyren.mp3"), ("s3.mp3", "0002_Saga 3 - Vintern da sjon sjong.mp3")]),
      ("x2", "Skärgårdsdeckaren", [("k1.mp3", "0003_Kapitel 1.mp3"), ("k2.mp3", "0004_Kapitel 2.mp3"), ("k3.mp3", "0005_Kapitel 3.mp3")])])
start(); time.sleep(4); t = texts(); shot("03_bibliotek")
check("sagorna är egna böcker med rätt namn", any(x == "Saga 2 - Den langa vandringen till fyren" for x in t) and any(x == "Saga 3 - Vintern da sjon sjong" for x in t) and not any("pp" == x[:2] for x in t), str(t))
tap("Spela Saga 2"); time.sleep(3); check("spelar från listan", playing(), str(session())); shot("04_mini")
adb(f"am start -n {PKG}/.MainActivity"); tap("Saga 2"); shot("05_spelare")
for _ in range(3): tap("Framåt 30 sekunder")
s = session(); check("hoppar framåt", s and 88000 < s[1] < 130000, str(s))
tap("Hastighet"); shot("06_hastighet"); tap("1,5×"); time.sleep(1); s = session(); check("hastighet 1,5", s and s[2].startswith("1.5"), str(s))
tap("Sovtimer"); shot("07_sovtimer"); tap("15 min"); shot("08_spelare_aktiv")
adb("cmd statusbar expand-notifications"); shot("09_avisering"); adb("cmd statusbar collapse")
adb("input keyevent 26"); time.sleep(2); check("spelar med släckt skärm", playing()); adb("cmd media_session dispatch play-pause"); time.sleep(2)
if playing(): note("dispatch gav inget:", adb("dumpsys media_session")[:2500], sh("adb logcat -d | grep -iE 'MediaSession|ljudbok' | tail -30")); adb("input keyevent 127"); time.sleep(2)
check("hörlursknappen pausar", not playing(), str(session())); adb("input keyevent 224"); adb("wm dismiss-keyguard"); time.sleep(1)
adb(f"am force-stop {PKG}"); start(); shot("10_fortsatt")
check("minns platsen efter omstart", any("Fortsätt lyssna" in x for x in texts()), str(texts()))
tap("Skärgårdsdeckaren"); tap("Spela"); time.sleep(2); shot("11_kapitelbok"); tap("Kapitel"); shot("12_kapitel"); adb("input keyevent 4")
tap("Nästa kapitel"); time.sleep(1); check("nästa kapitel", any(x.startswith("Kapitel 2 av 3") for x in texts()) and playing(), str(texts()))
def third(n):
    s = session(); t = texts(); check(n, any(x.startswith("Kapitel 3 av 3") for x in t) and playing() and s[2].startswith("1.5"), str(s) + str(t))
tap("Framåt 30 sekunder"); time.sleep(40); third("kapitlet tar slut av sig själv, nästa börjar")
tap("Kapitel"); tap("Kapitel 2"); time.sleep(1); tap("Framåt 30 sekunder"); tap("Framåt 30 sekunder"); tap("Framåt 30 sekunder"); time.sleep(3); third("hopp över kapitelgränsen fortsätter spela")
# Dela en fil till appen, två gånger
sh('adb push k1.mp3 "/sdcard/Music/Saga 4 - Test.mp3"'); adb("content call --uri content://media --method scan_volume --arg external_primary"); time.sleep(4)
q = adb("content query --uri content://media/external/audio/media --projection _id:_display_name"); m = re.search(r"_id=(\d+), _display_name=Saga 4", q)
for k in (1, 2):
    adb(f"su shell am start -W -a android.intent.action.SEND -t audio/mpeg --grant-read-uri-permission -d content://media/external/audio/media/{m and m[1]} --eu android.intent.extra.STREAM content://media/external/audio/media/{m and m[1]} -n {PKG}/.MainActivity"); time.sleep(1.5); sh(f"adb exec-out screencap -p > {OUT}/12a_delar_{k}.png"); time.sleep(3)
    note(sh("adb logcat -d | grep -iE 'Permission Denial|SecurityException|content://media' | tail -6"))
    if k == 1: adb("input keyevent 4"); adb(f"am start -n {PKG}/.MainActivity --es open books"); time.sleep(3); shot("12b_delad")
t = texts(); shot("12c_delad_igen"); check("delad fil hamnar i biblioteket en gång", sum(x == "Saga 4 - Test" for x in t) == 1, q[:300] + str(t))
# Hämtning ska fortsätta när man lämnar sidan, går ur appen och släcker skärmen
import http.server, threading
DATA = open("s3.mp3", "rb").read()
class H(http.server.BaseHTTPRequestHandler):
    def log_message(self, *a): pass
    def do_GET(self):
        self.send_response(200); self.send_header("Content-Length", str(len(DATA))); self.send_header("Content-Disposition", 'attachment; filename="Saga 5 - Hamtad.mp3"'); self.end_headers()
        for i in range(0, len(DATA), len(DATA)//60): self.wfile.write(DATA[i:i+len(DATA)//60]); self.wfile.flush(); time.sleep(1)
threading.Thread(target=http.server.ThreadingHTTPServer(("0.0.0.0", 8099), H).serve_forever, daemon=True).start()
start(); tap("Lägg till bok"); tap("Delad länk"); tap("Klistra in länken"); adb("input text http://10.0.2.2:8099/saga5.mp3"); time.sleep(1); tap("Hämta"); time.sleep(5); shot("12g_hamtar")
check("hämtning pågår", any(x.startswith("Hämtar") for x in texts()), str(texts()))
adb("input keyevent 4"); time.sleep(2); up(); t = texts(); shot("12h_huvudsida_hamtar"); check("läget syns på huvudsidan", any(x.startswith("Hämtar") for x in t), str(t))
adb("input keyevent 3"); time.sleep(1); adb("cmd statusbar expand-notifications"); shot("12i_avisering"); adb("cmd statusbar collapse"); adb("input keyevent 26"); time.sleep(65)
check("avisering när det är klart", "La till Saga 5" in adb("dumpsys notification --noredact"))
adb("input keyevent 224"); adb("wm dismiss-keyguard"); time.sleep(1); start(); t = texts(); shot("12j_klar")
check("boken hämtades klart i bakgrunden", "Saga 5 - Hamtad" in t and str(len(DATA)) in adb(f"find {D}/files/books -name '*Hamtad*' -exec stat -c %s {{}} +"), str(t))
# Ta bort böcker: från listan (en som spelar) och inifrån boken
def files(): return adb(f"find {D}/files/books -type f")
S2, S3 = "Saga 2 - Den langa vandringen till fyren", "Saga 3 - Vintern da sjon sjong"
start(); tap(f"Spela {S2}"); time.sleep(3); check("Saga 2 spelar före borttagning", playing())
adb(f"am start -n {PKG}/.MainActivity"); tap(f"Fler val för {S2}"); shot("12d_fler_val"); tap("Ta bort"); shot("12e_fraga"); tap("Ta bort boken"); time.sleep(2); t = texts(); shot("12f_borttagen")
check("borttagen från listan, slutar spela, filen raderad", S2 not in t and not playing() and "Saga 2" not in files(), str(t) + files())
tap(S3); tap("Fler val"); tap("Ta bort"); tap("Ta bort boken"); time.sleep(2); t = texts(); check("borttagen inifrån boken", S3 not in t and "Biblioteket" in t and "Saga 3" not in files(), str(t) + files())
b = [n for n in nodes() if n[0] == "Skärgårdsdeckaren"][0][2]; x, y = (b[0]+b[2])//2, (b[1]+b[3])//2
adb(f"input swipe {x} {y} {x} {y} 900"); time.sleep(1); t = texts(); check("långtryck visar valen", "Ta bort" in t and "Byt namn" in t, str(t)); adb("input keyevent 4")
adb(f"am force-stop {PKG}"); start(); t = texts(); check("borttagna är borta efter omstart", S2 not in t and S3 not in t and "Skärgårdsdeckaren" in t, str(t))
# En klump från en äldre version (delad mapp med undermappar och programfiler) ska bli en bok per saga
import io, zipfile, json as js
buf = io.BytesIO(); z = zipfile.ZipFile(buf, "w")
for loc, n in (("s2.mp3", "Saga 02 - Den langa vandringen till fyren.mp3"), ("s3.mp3", "Saga 03 - Vintern da sjon sjong.mp3"), ("k1.mp3", "Mansklig rost/ljud/kapitel/Saga 02 00.mp3"), ("k2.mp3", "Mansklig rost/ljud/kapitel/Saga 02 01.mp3"), ("run.py", "Mansklig rost/las-in-sagor.ps1")): z.write(loc, n)
z.close(); ZIP = buf.getvalue()
class Z(http.server.BaseHTTPRequestHandler):
    def log_message(self, *a): pass
    def do_GET(self):
        self.send_response(200); self.send_header("Content-Length", str(len(ZIP))); self.send_header("Content-Disposition", 'attachment; filename="PP Sagor.zip"'); self.end_headers(); self.wfile.write(ZIP)
threading.Thread(target=http.server.ThreadingHTTPServer(("0.0.0.0", 8098), Z).serve_forever, daemon=True).start()
seed([("x", "PP Sagor", [("run.py", "0001_las-in-sagor.ps1"), ("s3.mp3", "0002_Saga 3 - Vintern da sjon sjong.mp3"), ("k1.mp3", "0003_Saga 02 00.mp3")])])
x = open("a.xml").read().replace("</map>", '<set name="links"><string>http://10.0.2.2:8098/dropbox.com/scl/fo/PP</string></set><boolean name="splitDone" value="true" /></map>'); open("a.xml", "w").write(x)
sh(f"adb push a.xml {D}/shared_prefs/audiobook.xml"); u = adb(f"stat -c %u {D}").strip(); adb(f"chown -R {u}:{u} {D}/shared_prefs; restorecon -R {D}")
start(); time.sleep(12); t = texts(); shot("12k_klump")
if "Saga 02 - Den langa vandringen till fyren" not in t: note("ingen egen hämtning, trycker", str(t)); down(); tap("Hämta nya nu"); time.sleep(12); up(); t = texts()
check("klumpen blev en bok per saga", "PP Sagor" not in t and sum(x.startswith("Saga 0") for x in t) == 2, str(t))
check("bara sagorna sparade", files().count(".mp3") == 2 and ".ps1" not in files(), files())
adb("cmd uimode night yes"); time.sleep(3); shot("13_mork_spelare"); start(); adb("input keyevent 4"); shot("14_mork_bibliotek")
crash = sh("adb logcat -d -b crash"); check("ingen krasch", PKG not in crash, crash[-1500:])
note(sh("adb logcat -d -s Fjarrkontroll | tail -60"))
note("RESULTAT:", "allt OK" if not bad else f"{len(bad)} fel: {bad}")
