#!/usr/bin/env python3
"""Baut aus Abläufen, Screenshots und inhalt.json die Übersichtsseite.
   index.html liest die Bilder aus bilder/, ../dist/snyda-ablaeufe.html enthält alles in einer Datei."""
import base64, glob, html, json, os, re, subprocess
os.chdir(os.path.dirname(os.path.abspath(__file__)))
ROH = "../build/ablaeufe"; W, H = 1080, 2400
e = html.escape
inhalt = json.load(open("inhalt.json"))

def punkte(log, name):
    """Wohin nach jedem Bild als Nächstes getippt oder gewischt wurde (in Prozent)."""
    out, bild = {}, None
    for z in log.splitlines():
        if m := re.search(r"Take screenshot (\d+) COMPLETED", z): bild = m[1]
        elif bild and bild not in out:
            if m := re.search(r"Tapping at \((\d+), (\d+)\)", z): out[bild] = [100 * int(m[1]) / W, 100 * int(m[2]) / H]
            elif m := re.search(r"Swipe from \((\d+)%,(\d+)%\) to \((\d+)%,(\d+)%\).*RUNNING", z): out[bild] = [int(x) for x in m.groups()]
    return out

flows = []
for f in sorted(glob.glob("flows/*.yaml")):
    n = os.path.basename(f)[:-5]; t = open(f).read(); kopf = dict(re.findall(r"^# (Aufgabe|Ziel|Start): (.*)$", t, re.M))
    bilder = []; text = ""
    for z in t.split("---\n", 1)[1].splitlines():
        if m := re.match(r'(?:- takeScreenshot: "|# Bild: )(\d+)', z): bilder.append((m[1], text)); text = ""
        elif z.startswith("# "): text = (text + " " + z[2:]).strip()
    logs = glob.glob(f"{ROH}/{n}/**/maestro.log", recursive=True)
    for b, _ in bilder:
        roh = glob.glob(f"{ROH}/{n}/**/takeScreenshot/{b}.png", recursive=True) + glob.glob(f"{ROH}/{n}/{b}.png")
        if roh: subprocess.run(["ffmpeg", "-v", "error", "-y", "-i", roh[-1], "-vf", "scale=432:-2", "-q:v", "4", f"bilder/{n}-{b}.jpg"], check=True)
    if logs: json.dump(punkte(open(logs[-1]).read(), n), open(f"bilder/{n}.json", "w"))
    p = json.load(open(f"bilder/{n}.json")); p.update(inhalt["zeiger"].get(n, {}))
    p = {k: v for k, v in p.items() if v}
    flows.append(dict(id=n, nr=int(n[:2]), bilder=bilder, punkte=p, **{k.lower(): v for k, v in kopf.items()}))

def zeiger(p):
    if not p: return ""
    x, y = p[0], p[1] * H / W
    if len(p) == 2: return f'<svg viewBox="0 0 100 {100*H/W:.1f}" aria-hidden="true"><circle cx="{x:.1f}" cy="{y:.1f}" r="7"/></svg>'
    x2, y2 = p[2], p[3] * H / W
    return f'<svg viewBox="0 0 100 {100*H/W:.1f}" aria-hidden="true"><line x1="{x}" y1="{y:.1f}" x2="{x2}" y2="{y2:.1f}" marker-end="url(#pf)"/><circle cx="{x}" cy="{y:.1f}" r="5"/></svg>'

def bau(src):
    funde = inhalt["funde"]; stufe = {3: "Hoch", 2: "Mittel", 1: "Gering"}
    o = []
    for f in flows:
        dazu = [x for x in funde if f["nr"] in x["ablauf"]]
        o.append(f'<section class="ablauf" id="a{f["nr"]}"><h3><span>{f["nr"]}</span> {e(f["aufgabe"])}</h3><p class="ziel">{e(f["ziel"])}.</p><ol class="reihe" tabindex="0" aria-label="Schritte: {e(f["aufgabe"])}">')
        for b, t in f["bilder"]:
            o.append(f'<li><figure><div class="bild"><img src="{src(f["id"] + "-" + b + ".jpg")}" alt="{e(t)}" width="432" height="960" loading="lazy">{zeiger(f["punkte"].get(b))}</div><figcaption><b>{b}</b> {e(t)}</figcaption></figure></li>')
        o.append("</ol>")
        if dazu: o.append('<p class="dazu">Funde: ' + ", ".join(f'<a href="#f{x["nr"]}">{e(x["titel"])}</a>' for x in dazu) + "</p>")
        o.append("</section>")
    fu = []
    for x in sorted(funde, key=lambda x: (-x["schwere"], x["nr"])):
        ab = " ".join(f'<a href="#a{n}">Ablauf {n}</a>' for n in x["ablauf"])
        wahl = "".join(f'<label><input type="radio" name="f{x["nr"]}" value="{w}"><span>{w}</span></label>' for w in ("Ändern", "Später", "So lassen"))
        fu.append(f'<article class="fund s{x["schwere"]}" id="f{x["nr"]}"><header><span class="stufe">{stufe[x["schwere"]]}</span><h3>{x["nr"]}. {e(x["titel"])}</h3></header><p>{e(x["was"])}</p><p class="vor"><b>Vorschlag:</b> {e(x["vorschlag"])}</p><footer><fieldset><legend class="weg">Entscheidung zu Fund {x["nr"]}</legend>{wahl}</fieldset><span class="wo">{ab}</span></footer></article>')
    ta = []
    for g in inhalt["funktionen"]:
        ta.append(f'<tbody><tr class="gruppe"><th colspan="5" scope="rowgroup">{e(g["gruppe"])}</th></tr>')
        for z in g["zeilen"]:
            fn, wo, tipps, gilt, *rest = z
            notiz = re.sub(r"\bFund (\d+)", r'<a href="#f\1">Fund \1</a>', e(rest[0])) if rest else ""
            ta.append(f'<tr><th scope="row">{e(fn)}</th><td>{e(wo)}</td><td class="n">{tipps}</td><td>{e(gilt)}</td><td>{notiz}</td></tr>')
        ta.append("</tbody>")
    s = open("vorlage.html").read()
    nav = "".join(f'<li><a href="#a{f["nr"]}">{e(f["aufgabe"])}</a></li>' for f in flows)
    for k, v in dict(STAND=e(inhalt["stand"]), FUNDE="\n".join(fu), ABLAEUFE="\n".join(o), TABELLE="\n".join(ta), NAV=nav, NICHT="".join(f"<li>{e(x)}</li>" for x in inhalt["nicht_gezeigt"]),
                     ZAHL=str(len(funde)), TITEL=json.dumps({x["nr"]: x["titel"] for x in funde}, ensure_ascii=False)).items(): s = s.replace("{{" + k + "}}", v)
    return s

open("index.html", "w").write(bau(lambda b: "bilder/" + b))
os.makedirs("../dist", exist_ok=True)
open("../dist/snyda-ablaeufe.html", "w").write(bau(lambda b: "data:image/jpeg;base64," + base64.b64encode(open("bilder/" + b, "rb").read()).decode()))
print(len(flows), "Abläufe,", sum(len(f["bilder"]) for f in flows), "Bilder,", os.path.getsize("../dist/snyda-ablaeufe.html") // 1024, "KB")
