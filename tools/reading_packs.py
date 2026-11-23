"""Checks the Reading Corner library and its packs. Run from the repository root:

    python tools/reading_packs.py            # check everything under app/src/main/assets/reading
    python tools/reading_packs.py <file>     # check one pack file as well as the bundled ones

A pack is a JSON file:
    {"pack": "selfhelp", "version": 1, "title": "Self-help and productivity", "books": [BOOK, ...]}
A BOOK is the same shape as in library.json:
    {"id", "title", "author", "year", "category", "why", "minutes", "cards": [{"id", "title", "body", "try"?}, ...]}
Rules: ids are lowercase letters, digits and "_" (book ids at most 24 characters, unique everywhere; a card id is
its book id plus a number); 4 to 8 cards per book; a card body is 180 to 650 characters of original wording
(never a quotation from the book); "why" is one sentence of at most 200 characters.
Exit code 0 when everything passes.
"""
import glob, json, os, re, sys

ROOT = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "app", "src", "main", "assets", "reading")
CATEGORIES = {"habits", "mind", "money", "health", "thinking", "philosophy", "science", "history", "people",
              "creativity", "future", "faith", "work", "family"}
ID = re.compile(r"^[a-z0-9_]+$")


def norm(title):
    return re.sub(r"[^a-z0-9]+", " ", title.lower()).strip()


def check_book(b, where, errors, seen_ids, seen_titles):
    for k in ("id", "title", "author", "year", "category", "why", "minutes", "cards"):
        if k not in b:
            errors.append("%s: book %r has no %s" % (where, b.get("id") or b.get("title"), k))
            return
    bid = b["id"]
    if not ID.match(bid) or len(bid) > 24:
        errors.append("%s: bad book id %r" % (where, bid))
    if bid in seen_ids:
        errors.append("%s: book id %r is also in %s" % (where, bid, seen_ids[bid]))
    seen_ids[bid] = where
    t = norm(b["title"])
    if t in seen_titles:
        errors.append("%s: %r is already in %s" % (where, b["title"], seen_titles[t]))
    seen_titles[t] = where
    if b["category"] not in CATEGORIES:
        errors.append("%s: %s has unknown category %r" % (where, bid, b["category"]))
    if not isinstance(b["year"], str) or not b["title"].strip() or not b["author"].strip():
        errors.append("%s: %s needs a title, an author and a year written as text" % (where, bid))
    if not (20 <= len(b["why"]) <= 200):
        errors.append("%s: %s 'why' must be 20 to 200 characters (is %d)" % (where, bid, len(b["why"])))
    if not isinstance(b["minutes"], int) or not (1 <= b["minutes"] <= 10):
        errors.append("%s: %s minutes must be a whole number from 1 to 10" % (where, bid))
    cards = b["cards"]
    if not (4 <= len(cards) <= 8):
        errors.append("%s: %s has %d cards (4 to 8 wanted)" % (where, bid, len(cards)))
    for i, c in enumerate(cards, 1):
        cid = c.get("id", "")
        if cid != "%s%d" % (bid, i):
            errors.append("%s: card %r should be %s%d" % (where, cid, bid, i))
        if not (4 <= len(c.get("title", "")) <= 70):
            errors.append("%s: card %s title must be 4 to 70 characters" % (where, cid))
        n = len(c.get("body", ""))
        if not (180 <= n <= 650):
            errors.append("%s: card %s body must be 180 to 650 characters (is %d)" % (where, cid, n))
        if "try" in c and not (10 <= len(c["try"]) <= 220):
            errors.append("%s: card %s 'try' must be 10 to 220 characters" % (where, cid))
        extra = set(c) - {"id", "title", "body", "try"}
        if extra:
            errors.append("%s: card %s has unknown fields %s" % (where, cid, sorted(extra)))


def main(extra_files):
    errors, seen_ids, seen_titles = [], {}, {}
    lib = json.load(open(os.path.join(ROOT, "library.json"), encoding="utf-8"))
    for b in lib["books"]:
        check_book(b, "library.json", errors, seen_ids, seen_titles)
    total_books, total_cards = len(lib["books"]), sum(len(b["cards"]) for b in lib["books"])
    files = sorted(glob.glob(os.path.join(ROOT, "packs", "*.json"))) + [os.path.abspath(f) for f in extra_files]
    seen_packs = set()
    for path in dict.fromkeys(files):
        name = os.path.basename(path)
        try:
            p = json.load(open(path, encoding="utf-8"))
        except Exception as e:
            errors.append("%s: not valid JSON (%s)" % (name, e))
            continue
        key = p.get("pack", "")
        if not ID.match(key) or key in seen_packs:
            errors.append("%s: pack name %r is missing, malformed or used twice" % (name, key))
        seen_packs.add(key)
        if not isinstance(p.get("version"), int) or p["version"] < 1 or not p.get("title"):
            errors.append("%s: needs a whole-number version and a title" % name)
        for b in p.get("books", []):
            check_book(b, name, errors, seen_ids, seen_titles)
        total_books += len(p.get("books", []))
        total_cards += sum(len(b.get("cards", [])) for b in p.get("books", []))
        print("%-22s %3d books" % (name, len(p.get("books", []))))
    print("total: %d books, %d cards, %d problems" % (total_books, total_cards, len(errors)))
    for e in errors[:200]:
        print("  " + e)
    return 1 if errors else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
