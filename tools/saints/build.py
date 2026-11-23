import importlib, json, os, re, sys, datetime
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
OUT = os.path.join(os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__)))), "app", "src", "main", "assets", "faith", "saints.json")
NOTE = "Dates follow the Roman calendar unless marked Syro-Malabar. Each life is a short summary written for this app; stories handed down by tradition are marked as such. A saint's own words are shown only where the source is well known."

days = {}
for m in range(1, 13):
    fn = os.path.join(os.path.dirname(os.path.abspath(__file__)), "m%02d.py" % m)
    if not os.path.exists(fn):
        continue
    mod = importlib.import_module("m%02d" % m)
    for k, v in mod.DAYS.items():
        assert k not in days, "dup day " + k
        days[k] = v

days = dict(sorted(days.items()))
data = {"version": 1, "note": NOTE, "days": days}
with open(OUT, "w", encoding="utf-8", newline="\n") as f:
    json.dump(data, f, ensure_ascii=False, indent=1)
    f.write("\n")

# ---- validate ----
raw = open(OUT, "rb").read()
assert not raw.startswith(b"\xef\xbb\xbf"), "BOM"
d = json.loads(raw.decode("utf-8"))
errs = []
expected = []
dt = datetime.date(2024, 1, 1)
while dt.year == 2024:
    expected.append(dt.strftime("%m-%d")); dt += datetime.timedelta(days=1)
missing = [k for k in expected if k not in d["days"]]
extra = [k for k in d["days"] if k not in expected]
ids = set(); n = 0; nw = 0; cal = {"roman": 0, "syromalabar": 0, "both": 0}
for k, lst in d["days"].items():
    if not (1 <= len(lst) <= 3): errs.append(k + " count %d" % len(lst))
    for s in lst:
        n += 1
        i = s["id"]
        if not re.fullmatch(r"[a-z0-9_]+", i): errs.append("bad id " + i)
        if i in ids: errs.append("dup id " + i)
        ids.add(i)
        for f in ("name", "title", "bio"):
            if set(s[f].keys()) != {"en", "ml"}: errs.append(i + " keys " + f)
            if not s[f]["en"].strip(): errs.append(i + " empty " + f)
        L = len(s["bio"]["en"])
        if not (300 <= L <= 700): errs.append("%s bio.en len %d" % (i, L))
        bm = s["bio"]["ml"]
        if bm and not (150 <= len(bm) <= 400): errs.append("%s bio.ml len %d" % (i, len(bm)))
        if not s["years"]: errs.append(i + " years")
        if s["calendar"] not in cal: errs.append(i + " cal")
        else: cal[s["calendar"]] += 1
        if "words" in s:
            nw += 1
            w = s["words"]
            if not w.get("text") or not w.get("source"): errs.append(i + " words")
            if len(w["text"]) >= 240: errs.append("%s words len %d" % (i, len(w["text"])))
        if "patron" in s and set(s["patron"].keys()) != {"en", "ml"}: errs.append(i + " patron")
        for f in ("name", "title", "bio"):
            if re.search(r"[A-Za-z]", s[f]["ml"]) and f != "bio": errs.append(i + " latin in ml " + f)
print("days", len(d["days"]), "missing", len(missing), "extra", extra)
print("saints", n, "words", nw, "cal", cal)
print("missing:", " ".join(missing))
print("ERRORS:" if errs else "no errors")
for e in errs: print(" ", e)
