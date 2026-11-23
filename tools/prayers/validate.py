# -*- coding: utf-8 -*-
import json, re, sys, collections
sys.stdout.reconfigure(encoding="utf-8")
D = r"C:\Users\AdOn\Documents\AD ONE\app\src\main\assets\faith\\"
errs = []
for n in ("prayers.json", "rosary.json"):
    if open(D + n, "rb").read(3) == b"\xef\xbb\xbf":
        errs.append(n + " has BOM")
P = json.load(open(D + "prayers.json", encoding="utf-8"))
R = json.load(open(D + "rosary.json", encoding="utf-8"))
ID = re.compile(r"^[a-z0-9_]+$")
gids = [g["id"] for g in P["groups"]]
pids = [p["id"] for p in P["prayers"]]
for name, ids in (("group", gids), ("prayer", pids)):
    for i, c in collections.Counter(ids).items():
        if c > 1: errs.append("duplicate %s id %s" % (name, i))
    for i in ids:
        if not ID.match(i): errs.append("bad %s id %s" % (name, i))
for p in P["prayers"]:
    if p["group"] not in gids: errs.append("unknown group " + p["id"])
    if not p["title"]["en"] or not p["title"]["ml"]: errs.append("title missing " + p["id"])
    if not (p["text"]["en"] or p["text"]["ml"]): errs.append("empty text " + p["id"])
    if "\u200d" in json.dumps(p, ensure_ascii=False) and False: pass
for g in gids:
    if g not in {p["group"] for p in P["prayers"]}: errs.append("empty group " + g)
for s in R["steps"]:
    if s["prayer"] not in pids: errs.append("step prayer missing " + s["prayer"])
ref = re.compile(r"^[1-4A-Z][A-Z]{2} \d+:\d+(-\d+)?$")
for s in R["sets"]:
    if len(s["mysteries"]) != 5: errs.append("set size " + s["id"])
    for m in s["mysteries"]:
        if not ref.match(m["ref"]): errs.append("bad ref " + m["ref"])
days = sorted(d for s in R["sets"] for d in s["days"])
if days != list(range(1, 8)): errs.append("days not a partition: %s" % days)
withml = [p["id"] for p in P["prayers"] if p["text"]["ml"]]
noml = [p["id"] for p in P["prayers"] if not p["text"]["ml"]]
comp = [p["id"] for p in P["prayers"] if "note" in p and "omposed for this app" in p["note"]["en"]]
print("groups", len(gids), "prayers", len(pids), "ml", len(withml), "empty ml", len(noml))
print("EMPTY ML:", noml)
print("COMPOSED:", comp)
print("ERRORS:", errs or "none")
