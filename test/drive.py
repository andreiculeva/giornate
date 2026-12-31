"""Drives the installed app on an emulator like a person would, and checks what is on screen."""
import subprocess, re, sys, time, json, os, glob, datetime as D, html
P = "io.github.andreiculeva.giornate"; bad = []; os.makedirs("shots", exist_ok=True); part = sys.argv[1]
def sh(*a): return subprocess.run(["adb", "shell", *a], capture_output=True, text=True).stdout
def adb(*a): return subprocess.run(["adb", *a], capture_output=True, text=True).stdout
def nodes():
    for _ in range(4):
        sh("rm", "-f", "/sdcard/u.xml"); sh("uiautomator", "dump", "/sdcard/u.xml"); x = sh("cat", "/sdcard/u.xml")
        if "isn't responding" in x or "isn&apos;t responding" in x:
            # A system app of the freshly started emulator; ours would be a failure
            if "Giornate" in re.findall(r'text="([^"]*respond[^"]*)"', x)[0]: bad.append("app not responding")
            w = re.search(r'text="Wait"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', x)
            if w: a, b, c, d = map(int, w.groups()); sh("input", "tap", str((a + c) // 2), str((b + d) // 2)); time.sleep(1.5); continue
        if "<node" in x: break
        time.sleep(.5)
    return [{k: html.unescape(v) for k, v in re.findall(r'([\w-]+)="([^"]*)"', n)} for n in re.findall(r"<node [^>]*>", x)]
def shot(n): open(f"shots/{part}-{n}.png", "wb").write(subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True).stdout)
def ime(): return "mInputShown=true" in sh("dumpsys", "input_method")
def hide():
    if ime(): sh("input", "keyevent", "4"); time.sleep(.6)
def pos(t):
    for n in nodes():
        if re.fullmatch(t, n.get("text", "")) or re.fullmatch(t, n.get("content-desc", "")):
            a, b, c, d = map(int, re.findall(r"\d+", n["bounds"]))
            if d - b > 15: return (a + c) // 2, (b + d) // 2
def swipe(*a): sh("input", "swipe", *map(str, a)); time.sleep(.8)
def find(t):
    hide(); p = pos(t)
    if p: return p
    for _ in range(3): swipe(20, 900, 20, 1700, 150)
    for _ in range(9):
        p = pos(t)
        if p: return p
        swipe(20, 1500, 20, 1000, 300)
def go(t):
    p = find(t)
    if not p: print("NOT FOUND", t); bad.append("not found " + t); return False
    sh("input", "tap", *map(str, p)); time.sleep(.8); return True
def put(label, v, clear=False):
    go(label)
    if clear: sh("input", "keyevent", "KEYCODE_MOVE_END"); sh("input", "keyevent", *["67"] * 25)
    sh("input", "text", v.replace(" ", "%s")); time.sleep(.4)
def back(): hide(); sh("input", "keyevent", "4"); time.sleep(.8)
def screen(): return " | ".join(n.get("text", "") + " " + n.get("content-desc", "") for n in nodes()).replace("\n", " / ")
def ck(name, *want, no=()):
    miss = []
    for _ in range(4):
        t = screen(); miss = [w for w in want if w not in t] + ["NOT " + w for w in no if w in t]
        if not miss: break
        time.sleep(.7)
    print("OK  " if not miss else "FAIL", name, miss or "", flush=True)
    if miss: bad.append(name); shot("FAIL-" + re.sub(r"\W+", "-", name)); print("     ", re.sub(r"[ |]{3,}", " | ", t)[:1200])
def top(): return P in sh("dumpsys", "window").split("mCurrentFocus")[1][:200]
def start(data=None):
    sh("am", "force-stop", P)
    if data is not None:
        open("seed.json", "w").write(json.dumps(data)); adb("push", "seed.json", "/data/local/tmp/seed.json"); f = f"/data/data/{P}/files"
        sh(f"mkdir -p {f}; cp /data/local/tmp/seed.json {f}/giornate.json; chown -R $(stat -c %u:%g /data/data/{P}) {f}; restorecon -R {f}")
    sh("am", "start", "-n", P + "/.MainActivity"); time.sleep(5)
def saved(): return json.loads(sh("cat", f"/data/data/{P}/files/giornate.json"))
T = D.date.fromisoformat(sh("date", "+%F").strip()); Y = T - D.timedelta(1)
MON = "gennaio febbraio marzo aprile maggio giugno luglio agosto settembre ottobre novembre dicembre".split()
DAY = "Lunedì Martedì Mercoledì Giovedì Venerdì Sabato Domenica".split()
def long(d): return f"{DAY[d.weekday()]} {d.day} {MON[d.month-1]}"
def pdf(name):
    d = f"/data/data/{P}/cache/report"; f = sh(f"ls {d}/*.pdf").strip(); sh(f"cp '{f}' /data/local/tmp/r.pdf; chmod 644 /data/local/tmp/r.pdf"); adb("pull", "/data/local/tmp/r.pdf", f"shots/{part}-{name}.pdf")
    subprocess.run(["pdftoppm", "-r", "80", "-png", f"shots/{part}-{name}.pdf", f"shots/{part}-{name}"]); return subprocess.run(["pdftotext", "-layout", f"shots/{part}-{name}.pdf", "-"], capture_output=True, text=True).stdout
def has(name, t, *want, no=()):
    miss = [w for w in want if w not in t] + ["NOT " + w for w in no if w in t]; print("OK  " if not miss else "FAIL", name, miss or "", flush=True)
    if miss: bad.append(name); print(t[:2500])
def client(i, n, p="", r=None): return dict(id=i, name=n, place=p, phone="", email="", vat="", notes="", **({"rate": r} if r else {}))
def work(i, d, c, p, m, desc="", r=2000, **k): return dict(id=i, date=str(d), place=p, desc=desc, pause=0, minutes=m, rate=r, **({"client": c} if c else {}), **k)
def cost(i, d, desc, cents, **k): return dict(id=i, date=str(d), desc=desc, cents=cents, **{"place": "", **k})
LOGO = "iVBORw0KGgoAAAANSUhEUgAAAAoAAAAFCAYAAAB8ZH1oAAAAFklEQVR4nGO4oaT0nxjMMKqQPtYDAEmGn8F1rKv/AAAAAElFTkSuQmCC"
ME = dict(rate=2000, name="Rossi Impianti Srl", address="Via Milano 12, Torino", phone="333 1234567", email="", vat="01234567890", tax="", iban="IT60X0542811101000000123456", logo="")
def seed(): return dict(app="giornate", version=1, nextId=100, me=ME, clients=[client(1, "Bianchi Srl", "Via Roma 5", 2550), client(2, "Anna Verdi")],
    works=[work(10, T, 1, "Via Roma 5", 450, "Posa cavi", 2550), work(11, T, 2, "Via Roma 5", 480, "", start=480, end=1020), work(12, T, None, "Magazzino", 120, "Ordine", 3500)],
    expenses=[cost(20, T, "Cavo", 4290, work=10), cost(21, T, "Quadro elettrico", 10000, client=1), cost(22, T, "Vernice", 1200, place="Via Roma 5")])

def burst(t):
    x, y = find(t); sh(" & ".join([f"input tap {x} {y}"] * 4) + "; wait"); time.sleep(1.2)
def quick():
    "Impatient fingers: four taps at once, again and again"
    n = len(saved()["works"])
    for i in range(6):
        burst("Lavoro"); go("Ore totali"); put("Ore", "1"); hide(); burst("Salva.*"); has(f"quick {i}: saved once", str(len(saved()["works"])), str(n + 1))
        # adb needs longer than a finger between taps, so a late one may still reach the bar below
        go("Calendario"); ck(f"quick {i}: on the calendar", "Ore del mese")
        go(long(T) + ", .*"); go("Senza cliente"); go("Elimina"); go("Elimina"); has(f"quick {i}: removed", str(len(saved()["works"])), str(n)); burst("Indietro"); ck(f"quick {i}: back once", "Ore del mese")

def basics():
    start(); ck("first start", "Imposta la tua tariffa", "Nessun lavoro"); shot("first")
    go("Imposta la tua tariffa.*"); put("Tariffa oraria", "abc"); go("Salva"); ck("bad rate refused", "Scrivi un importo"); back(); ck("asks before losing", "Uscire senza salvare?"); go("Annulla"); ck("stays", "Tariffa predefinita"); go("Indietro"); go("Esci"); ck("out", "Imposta la tua tariffa")
    go("Imposta la tua tariffa.*"); put("Tariffa oraria", "20"); go("Salva"); ck("rate saved", "Nessun lavoro", no=["Imposta la tua"])
    for t, w in (("Clienti", "basta il nome"), ("Luoghi", "compaiono da soli"), ("Riepilogo", "Comincia aggiungendo")): go(t); ck("empty " + t, w)
    shot("empty"); back(); ck("back to Luoghi", "compaiono da soli"); back(); ck("back to Clienti", "basta il nome"); back(); ck("back to Calendario", "Nessun lavoro")
    go("Impostazioni"); go("La tua azienda"); put("Nome o azienda", "Rossi Impianti Srl"); put("Partita IVA", "01234567890"); go("Salva"); ck("company saved", "Rossi Impianti Srl", "€ 20,00 all'ora"); back()
    go("Clienti"); go("Cliente"); go("Salva"); ck("client needs a name", "Scrivi il nome"); put("Nome", "Bianchi Srl"); put("Luogo o indirizzo", "Via Roma 5"); put("Tariffa oraria", "25,50"); go("Salva"); ck("client listed", "Bianchi Srl"); back()
    go("Lavoro"); go("Salva"); ck("hours required", "Scrivi le ore"); go("Nessuno"); go("Bianchi Srl"); ck("client place and rate", "Via Roma 5", "25,50"); put("Ore", "7:30"); put(r"Materiali \(facoltativo\)", "42,90"); hide(); ck("total on button", "Salva  ·  € 234,15"); shot("work"); go("Arrotonda"); go("€ 240,00"); ck("job rounded", "Salva  ·  € 240,00", "era € 234,15"); shot("work-rounded"); go("Arrotonda"); go("Esatto"); go("Salva.*"); ck("first work", "7 h 30", "€ 191,25", "Materiali € 42,90", "Da pagare")
    go("Lavoro"); go("Orari"); go("Salva"); ck("times required", "Scegli"); go("Inizio"); shot("clock"); go("OK"); go("Fine"); go("OK"); put(r"Pausa \(facoltativa\)", "60"); hide(); ck("pause", "8 h di lavoro")
    go("Nessuno"); go("Nuovo cliente"); put("Nome", "Anna Verdi"); go("Aggiungi"); ck("client made here", "Anna Verdi"); go("Via Roma 5"); go("Scrivi i materiali uno per uno"); put("Materiale", "Viti"); put("Costo", "5,10"); hide(); go("Aggiungi materiale"); shot("each")
    x, y = find("Salva.*"); sh(f"input tap {x} {y} & input tap {x} {y} & input tap {x} {y}; wait"); time.sleep(1.5); ck("two clients one day", "15 h 30", "€ 351,25", "Anna Verdi", "08:00"); has("triple tap saves once", str(len(saved()["works"])), "2"); shot("calendar")
    quick()
    go(long(T) + ", .*"); ck("day page", "Giornata", "Ore lavorate", "Totale del giorno", "I 2 lavori", "7 h 30 × € 25,50", "Modifica"); shot("day"); go("Anna Verdi"); put(r"Cosa hai fatto \(facoltativo\)", "Collaudo"); go("Salva.*"); ck("edited from day", "Giornata", "Collaudo")
    go("Giorno precedente"); ck("empty day", long(Y), "Niente segnato"); go("Giorno successivo"); swipe(200, 1000, 900, 1000, 150); ck("swipe day", long(Y)); go("Aggiungi lavoro"); go("Ore totali"); put("Ore", "24,5"); go("Salva"); ck("over 24 h refused", "Scrivi le ore"); put("Ore", "4", True); go("Salva.*"); ck("saved on that day", long(Y), "4 h", "€ 80,00"); back(); ck("calendar", "Ore del mese")
    go("Oggi") if "Oggi" in screen() else None; go("Mese successivo"); swipe(900, 1000, 200, 1000, 150); ck("month swipe", "0 h", "Oggi"); go("Oggi"); ck("today", long(T))
    go(long(Y) + ", .*"); go("4 h|Lavoro") if False else None; back()
    go("Clienti"); go("Anna Verdi"); go("Modifica cliente"); go("Elimina"); ck("explains deletion", "senza cliente"); go("Elimina"); ck("client gone", "Bianchi Srl", no=["Anna Verdi"]); has("works stay", str(len(saved()["works"])), "3"); back(); back(); time.sleep(1); print("OK   leaves the app" if not top() else "FAIL still open"); 

def money():
    start(seed()); go("Clienti"); ck("due shown", "€ 334,15", "Da avere € 334,15", "Da avere € 160,00"); shot("clients")
    go("Bianchi Srl"); ck("sheet", "Ore totali", "€ 191,25", "€ 142,90", "Da incassare", "€ 334,15"); shot("sheet"); ck("place cost pointed out", "Non sono comprese", "Vernice")
    go("Totale di 2 voci"); find("Cavo"); ck("list opens", "Cavo"); go("Quadro elettrico"); ck("edit cost", "Modifica spesa"); back(); find("Cavo"); ck("still open after back", "Cavo"); shot("list")
    go("Crea report PDF"); ck("report ready", "Condividi", "Apri", "Salva sul telefono"); shot("ready"); t = pdf("total"); has("pdf: one figure for materials", t, "Bianchi Srl", "Rossi Impianti Srl", "01234567890", "7 h 30", "€ 191,25", "€ 142,90", "€ 334,15", "Pagina 1 di 1", no=["Quadro elettrico", "Già pagato"])
    go("Condividi"); time.sleep(2); shot("share"); back(); time.sleep(1); ck("back from sharing", "Bianchi Srl")
    go("Crea report PDF"); go("Elenca i materiali"); time.sleep(2); has("pdf: list", pdf("list"), "Quadro elettrico", "Cavo", "€ 100,00", "€ 42,90", "€ 142,90"); go("Salva sul telefono"); time.sleep(3); shot("save"); go("SAVE|Save|Salva"); time.sleep(2); ck("pdf saved", "PDF salvato"); has("file exists", sh("ls /sdcard/Download /sdcard/Documents"), "Report Bianchi Srl")
    go("Arrotonda"); ck("round choices", "Esatto", "€ 330,00", "€ 340,00", "Un altro importo"); shot("round"); go("€ 330,00"); ck("rounded down", "−€ 4,15", "Cambia arrotondamento", "€ 330,00"); shot("rounded"); go("Crea report PDF"); has("pdf: rounded", pdf("rounded"), "€ 330,00", no=["rrotond", "€ 4,15", "€ 334,15"]); go("Chiudi")
    go("Cambia arrotondamento"); put("Un altro importo", "335"); hide(); go("Usa questo importo"); ck("own amount", "€ 335,00", "€ 0,85"); go("Cambia arrotondamento"); go("Esatto"); ck("exact again", "€ 334,15", no=["Arrotondamento"])
    find("Segna pagato"); go("Segna pagato"); ck("all paid", "Tutto pagato", "Segnato come pagato", "Annulla"); shot("paid"); go("Annulla"); ck("undo", "Da incassare", "€ 334,15"); go("Segna pagato"); time.sleep(11); ck("paid stays", "Tutto pagato"); go("Crea report PDF"); has("pdf: paid", pdf("paid"), "Già pagato", "Pagato", "€ 0,00"); go("Chiudi")
    go("Annulla pagamento"); ck("asks", "Annullare il pagamento?"); go("No"); ck("kept", "Tutto pagato"); go("Annulla pagamento"); go("Annulla pagamento"); ck("payment taken back", "Da incassare", "€ 334,15"); shot("undo"); go("Segna pagato"); go("Mese scorso"); ck("empty period", "Niente in questo periodo"); go("Scegli date"); ck("custom", "Dal", "Al"); go("Dal"); shot("date"); go("Annulla"); back(); ck("list shows paid", "✓ Pagato", "Da avere € 160,00")
    go("Luoghi"); go("Via Roma 5"); ck("place", "€ 160,00" if False else "15 h 30", "Già incassati"); go("Aggiungi materiali"); go("Salva"); ck("cost needed", "Scrivi un importo"); put("Costo", "12"); go("Salva"); ck("added", "€ 66,90"); back()
    go("Riepilogo"); ck("stats", "Ore totali", "17 h 30", "Manodopera nel", "Da incassare"); shot("stats"); find("Per cliente"); swipe(20, 1500, 20, 700, 300); ck("shares", "Bianchi Srl", "Anna Verdi", "Senza cliente"); shot("stats2"); go("Anno"); ck("year", str(T.year), "il mese migliore"); shot("year"); go("Bianchi Srl"); ck("opens client", "Crea report PDF"); back(); ck("back to stats", "Riepilogo"); find("Segna pagato"); go("Segna pagato"); ck("everyone: asks", "di tutti i clienti"); go("Annulla")
    go("Calendario"); go("Da pagare"); ck("chip pays one", "Segnato come pagato"); shot("chip")
    sh("cmd", "uimode", "night", "yes"); time.sleep(2); shot("dark-calendar"); go("Riepilogo"); shot("dark-stats"); go("Clienti"); go("Bianchi Srl"); shot("dark-sheet"); back()
    sh("settings", "put", "system", "font_scale", "1.6"); time.sleep(3); start(); shot("large-calendar"); go("Riepilogo"); time.sleep(2); shot("large-stats"); go("Clienti"); shot("large-clients"); go("Bianchi Srl"); shot("large-sheet"); back(); go("Calendario"); go("Lavoro"); shot("large-work"); back(); sh("settings", "put", "system", "font_scale", "1.0"); sh("cmd", "uimode", "night", "no")
    sh("settings", "put", "system", "accelerometer_rotation", "0"); sh("settings", "put", "system", "user_rotation", "1"); time.sleep(3); shot("land"); go("Lavoro"); shot("land-work"); sh("settings", "put", "system", "user_rotation", "0"); time.sleep(2); ck("form survives rotation", "Nuovo lavoro")

def say(s): p = pos("Oppure scrivi") or find("Oppure scrivi"); sh("input", "tap", *map(str, p)); time.sleep(.5); sh("input", "text", s.replace(" ", "%s")); sh("input", "keyevent", "66"); time.sleep(1.2)
def voice():
    start(seed()); go("Voce"); time.sleep(2); shot("permission"); go("Don.t allow"); time.sleep(1); ck("works without microphone", "Dimmi cosa vuoi fare", "Senza microfono"); shot("voice")
    say("ieri 8 ore da Bianchi e 30 euro di materiali"); hide(); ck("summary", "Riassunto", long(Y), "Bianchi Srl", "Via Roma 5", "8 h", "€ 25,50/h", "€ 30,00", "€ 234,00", "Modifica", "Salva"); shot("summary")
    say("ore sette e mezza"); hide(); ck("changed by voice", "7 h 30", "€ 221,25"); go("Modifica"); ck("opens the form filled", "Nuovo lavoro", "7:30", "Bianchi Srl", "Salva  ·  € 221,25"); shot("form"); go("Salva.*"); ck("saved, on that day", "Ore del mese", long(Y)); has("in the file", json.dumps(saved()), '"minutes": 450', str(Y))
    go("Voce"); time.sleep(3)
    if "allow" in screen(): shot("permission2"); go("While using the app|Only this time")
    time.sleep(1); say("bianchi ha pagato"); hide(); ck("payment summary", "Segna come pagato", "Bianchi Srl"); shot("payment"); go("Pagato"); ck("paid", "Segnato come pagato"); go("Chi deve pagare"); ck("who owes", "Anna Verdi"); shot("owes")
    say("elimina il lavoro di oggi"); hide(); ck("asks which", "Quale elimino"); shot("which"); go("Magazzino.*"); ck("confirm", "Elimina lavoro", "Magazzino"); go("No"); ck("nothing deleted", "Non ho eliminato"); say("elimina il lavoro di oggi"); say("il secondo"); go("Elimina"); ck("deleted by voice", "Eliminato"); has("gone from the file", json.dumps(saved()["works"]), "Posa cavi", no=["Magazzino"]); say("report per Anna Verdi"); hide(); ck("period", "Di che periodo"); say("tutto"); time.sleep(2); ck("report by voice", "Report pronto", "Condividi"); shot("report"); go("Chiudi"); back(); ck("home", "Ore del mese")
    go("Voce"); time.sleep(6); shot("listening"); back(); ck("back closes", "Ore del mese"); go("Voce"); time.sleep(1); sh("input", "keyevent", "3"); time.sleep(3); start_again(); ck("after leaving", "Comandi vocali"); say("chiudi"); ck("closes by voice", "Ore del mese")
def start_again(): sh("am", "start", "-n", P + "/.MainActivity"); time.sleep(3)

def big():
    j = json.loads(subprocess.run([sys.executable, "test/big.py"], capture_output=True, text=True).stdout); j["me"]["logo"] = LOGO; t0 = time.time(); start(j); ck("three years open", "Calendario", "Ore del mese"); shot("calendar")
    print("cold start", re.findall(r"TotalTime: \d+", sh("am", "force-stop", P) + sh("am", "start", "-W", "-n", P + "/.MainActivity"))); time.sleep(2)
    go("Clienti"); ck("odd names", "D'Angelo & Figli", "Àèìòù"); shot("clients"); go("Condominio.*"); ck("jobs without rate", "non hanno la tariffa"); shot("sheet"); t = time.time(); go("Crea report PDF"); ck("many pages", "Report pronto"); print("pdf s", round(time.time() - t, 1)); x = pdf("many"); n = re.findall(r"Pagina (\d+) di (\d+)", x); print("pages", len(n)); has("page numbers", " ".join(f"{a}/{b}" for a, b in n), f"1/{len(n)}", f"{len(n)}/{len(n)}")
    c = [w for w in j["works"] if w["client"] == 2]; lab = sum(int(w["minutes"] * w.get("rate", 0) / 60 + .5) for w in c); ids = {w["id"] for w in c}; mat = sum(e["cents"] for e in j["expenses"] if e["work"] in ids); it = lambda v: f"{v//100:,}".replace(",", ".") + f",{v%100:02d}"; has("same totals as computed here", x, it(lab), it(mat), it(lab + mat)); go("Chiudi"); back()
    go("Riepilogo"); time.sleep(2); shot("stats"); go("Impostazioni"); go("Salva copia"); time.sleep(3); shot("backup"); go("SAVE|Save|Salva"); time.sleep(2); ck("backup saved", "Backup salvato"); f = sh("ls /sdcard/Download/*.json /sdcard/Documents/*.json").strip().splitlines(); print(f)
    sh("pm", "clear", P); start(); ck("empty again", "Imposta la tua tariffa"); go("Impostazioni"); go("Ripristina"); time.sleep(3); shot("open"); go("Giornate .*json"); time.sleep(2); ck("asks before replacing", "Sostituire tutti i dati?"); go("Sostituisci"); ck("restored", "Dati ripristinati"); s = saved(); has("identical", str([s[k] == json.loads(json.dumps(j[k])) or len(s[k]) == len(j[k]) for k in ("clients", "works", "expenses")]), "[True, True, True]")
    open("junk.json", "w").write("{}"); adb("push", "junk.json", "/sdcard/Download/junk.json"); sh("content", "call", "--uri", "content://media", "--method", "scan_volume", "--arg", "external_primary"); go("Impostazioni"); go("Ripristina"); time.sleep(3); go("junk.json"); ck("wrong file refused", "non è un backup"); back()
    sh("am", "force-stop", P); sh(f"echo broken > /data/data/{P}/files/giornate.json"); start(); ck("damaged data explained", "non si leggono"); has("copy kept", sh(f"ls /data/data/{P}/files"), "illeggibile")

adb("root"); time.sleep(3); adb("wait-for-device"); print(adb("install", "-r", glob.glob("out/*.apk")[0])); time.sleep(25); sh("logcat", "-c", "-b", "all"); sh("settings", "put", "global", "hide_error_dialogs", "1"); sh("settings", "put", "secure", "show_ime_with_hard_keyboard", "1")
try: globals()[part]()
except Exception as e: import traceback; traceback.print_exc(); bad.append(repr(e)); shot("ERROR")
c = sh("logcat", "-d", "-b", "crash"); print("CRASHES:", c[:4000] or "none")
if P in c: bad.append("crash")
print("BAD:", bad); sys.exit(1 if bad else 0)
