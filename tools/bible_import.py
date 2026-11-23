"""Builds the Bible assets of the Faith section from two public-domain Catholic translations.

    python -I tools/bible_import.py <folder with engDRA_vpl.zip> <folder with the CPDV .htm pages>

Sources (both public domain):
  Douay-Rheims 1899 American Edition: https://ebible.org/details.php?id=engDRA  (file engDRA_vpl.zip)
  Catholic Public Domain Version, R. L. Conte Jr.: https://www.sacredbible.org/catholic/  (one page per book)
Output: app/src/main/assets/faith/bible/<key>/books.json and <CODE>.json (array of chapters, each an array of
verse strings; index 0 is verse 1; "" means the verse number is not used in this translation).
The text is copied as published; only whitespace is tidied.
"""
import html, io, json, os, re, sys, zipfile

OUT = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "app", "src", "main", "assets", "faith", "bible")

# code, English name, Malayalam name (as used in Kerala Catholic Bibles), testament, CPDV page
BOOKS = [
    ("GEN", "Genesis", "ഉല്പത്തി", "OT", "OT-01_Genesis"), ("EXO", "Exodus", "പുറപ്പാട്", "OT", "OT-02_Exodus"),
    ("LEV", "Leviticus", "ലേവ്യർ", "OT", "OT-03_Leviticus"), ("NUM", "Numbers", "സംഖ്യ", "OT", "OT-04_Numbers"),
    ("DEU", "Deuteronomy", "നിയമാവർത്തനം", "OT", "OT-05_Deuteronomy"), ("JOS", "Joshua", "ജോഷ്വ", "OT", "OT-06_Joshua"),
    ("JDG", "Judges", "ന്യായാധിപന്മാർ", "OT", "OT-07_Judges"), ("RUT", "Ruth", "റൂത്ത്", "OT", "OT-08_Ruth"),
    ("1SA", "1 Samuel", "1 സാമുവൽ", "OT", "OT-09_1-Samuel"), ("2SA", "2 Samuel", "2 സാമുവൽ", "OT", "OT-10_2-Samuel"),
    ("1KI", "1 Kings", "1 രാജാക്കന്മാർ", "OT", "OT-11_1-Kings"), ("2KI", "2 Kings", "2 രാജാക്കന്മാർ", "OT", "OT-12_2-Kings"),
    ("1CH", "1 Chronicles", "1 ദിനവൃത്താന്തം", "OT", "OT-13_1-Chronicles"), ("2CH", "2 Chronicles", "2 ദിനവൃത്താന്തം", "OT", "OT-14_2-Chronicles"),
    ("EZR", "Ezra", "എസ്രാ", "OT", "OT-15_Ezra"), ("NEH", "Nehemiah", "നെഹെമിയ", "OT", "OT-16_Nehemiah"),
    ("TOB", "Tobit", "തോബിത്", "OT", "OT-17_Tobit"), ("JDT", "Judith", "യൂദിത്ത്", "OT", "OT-18_Judith"),
    ("EST", "Esther", "എസ്തേർ", "OT", "OT-19_Esther"), ("1MA", "1 Maccabees", "1 മക്കബായർ", "OT", "OT-45_1-Maccabees"),
    ("2MA", "2 Maccabees", "2 മക്കബായർ", "OT", "OT-46_2-Maccabees"), ("JOB", "Job", "ജോബ്", "OT", "OT-20_Job"),
    ("PSA", "Psalms", "സങ്കീർത്തനങ്ങൾ", "OT", "OT-21_Psalms"), ("PRO", "Proverbs", "സുഭാഷിതങ്ങൾ", "OT", "OT-22_Proverbs"),
    ("ECC", "Ecclesiastes", "സഭാപ്രസംഗകൻ", "OT", "OT-23_Ecclesiastes"), ("SNG", "Song of Songs", "ഉത്തമഗീതം", "OT", "OT-24_Song"),
    ("WIS", "Wisdom", "ജ്ഞാനം", "OT", "OT-25_Wisdom"), ("SIR", "Sirach", "പ്രഭാഷകൻ", "OT", "OT-26_Sirach"),
    ("ISA", "Isaiah", "ഏശയ്യാ", "OT", "OT-27_Isaiah"), ("JER", "Jeremiah", "ജറെമിയ", "OT", "OT-28_Jeremiah"),
    ("LAM", "Lamentations", "വിലാപങ്ങൾ", "OT", "OT-29_Lamentations"), ("BAR", "Baruch", "ബാറൂക്ക്", "OT", "OT-30_Baruch"),
    ("EZK", "Ezekiel", "എസെക്കിയേൽ", "OT", "OT-31_Ezekiel"), ("DAN", "Daniel", "ദാനിയേൽ", "OT", "OT-32_Daniel"),
    ("HOS", "Hosea", "ഹോസിയ", "OT", "OT-33_Hosea"), ("JOL", "Joel", "ജോയേൽ", "OT", "OT-34_Joel"),
    ("AMO", "Amos", "ആമോസ്", "OT", "OT-35_Amos"), ("OBA", "Obadiah", "ഒബാദിയ", "OT", "OT-36_Obadiah"),
    ("JON", "Jonah", "യോനാ", "OT", "OT-37_Jonah"), ("MIC", "Micah", "മിക്കാ", "OT", "OT-38_Micah"),
    ("NAM", "Nahum", "നാഹും", "OT", "OT-39_Nahum"), ("HAB", "Habakkuk", "ഹബക്കുക്ക്", "OT", "OT-40_Habakkuk"),
    ("ZEP", "Zephaniah", "സെഫാനിയ", "OT", "OT-41_Zephaniah"), ("HAG", "Haggai", "ഹഗ്ഗായി", "OT", "OT-42_Haggai"),
    ("ZEC", "Zechariah", "സഖറിയ", "OT", "OT-43_Zechariah"), ("MAL", "Malachi", "മലാക്കി", "OT", "OT-44_Malachi"),
    ("MAT", "Matthew", "മത്തായി", "NT", "NT-01_Matthew"), ("MRK", "Mark", "മർക്കോസ്", "NT", "NT-02_Mark"),
    ("LUK", "Luke", "ലൂക്കാ", "NT", "NT-03_Luke"), ("JHN", "John", "യോഹന്നാൻ", "NT", "NT-04_John"),
    ("ACT", "Acts of the Apostles", "അപ്പസ്തോലപ്രവർത്തനങ്ങൾ", "NT", "NT-05_Acts"), ("ROM", "Romans", "റോമാ", "NT", "NT-06_Romans"),
    ("1CO", "1 Corinthians", "1 കോറിന്തോസ്", "NT", "NT-07_1-Corinthians"), ("2CO", "2 Corinthians", "2 കോറിന്തോസ്", "NT", "NT-08_2-Corinthians"),
    ("GAL", "Galatians", "ഗലാത്തിയ", "NT", "NT-09_Galatians"), ("EPH", "Ephesians", "എഫേസോസ്", "NT", "NT-10_Ephesians"),
    ("PHP", "Philippians", "ഫിലിപ്പി", "NT", "NT-11_Philippians"), ("COL", "Colossians", "കൊളോസോസ്", "NT", "NT-12_Colossians"),
    ("1TH", "1 Thessalonians", "1 തെസലോനിക്ക", "NT", "NT-13_1-Thessalonians"), ("2TH", "2 Thessalonians", "2 തെസലോനിക്ക", "NT", "NT-14_2-Thessalonians"),
    ("1TI", "1 Timothy", "1 തിമോത്തേയോസ്", "NT", "NT-15_1-Timothy"), ("2TI", "2 Timothy", "2 തിമോത്തേയോസ്", "NT", "NT-16_2-Timothy"),
    ("TIT", "Titus", "തീത്തോസ്", "NT", "NT-17_Titus"), ("PHM", "Philemon", "ഫിലെമോൻ", "NT", "NT-18_Philemon"),
    ("HEB", "Hebrews", "ഹെബ്രായർ", "NT", "NT-19_Hebrews"), ("JAS", "James", "യാക്കോബ്", "NT", "NT-20_James"),
    ("1PE", "1 Peter", "1 പത്രോസ്", "NT", "NT-21_1-Peter"), ("2PE", "2 Peter", "2 പത്രോസ്", "NT", "NT-22_2-Peter"),
    ("1JN", "1 John", "1 യോഹന്നാൻ", "NT", "NT-23_1-John"), ("2JN", "2 John", "2 യോഹന്നാൻ", "NT", "NT-24_2-John"),
    ("3JN", "3 John", "3 യോഹന്നാൻ", "NT", "NT-25_3-John"), ("JUD", "Jude", "യൂദാ", "NT", "NT-26_Jude"),
    ("REV", "Revelation", "വെളിപാട്", "NT", "NT-27_Revelation"),
]
VPL = {"SOL": "SNG", "EZE": "EZK", "JOE": "JOL", "NAH": "NAM", "MAR": "MRK", "JOH": "JHN", "PHI": "PHP", "JAM": "JAS",
       "1JO": "1JN", "2JO": "2JN", "3JO": "3JN"}


def tidy(s):
    return re.sub(r"\s+", " ", s.replace(" ", " ")).strip()


def put(store, code, ch, v, text):
    chapters = store.setdefault(code, [])
    while len(chapters) < ch:
        chapters.append([])
    verses = chapters[ch - 1]
    while len(verses) < v:
        verses.append("")
    verses[v - 1] = (verses[v - 1] + " " + text).strip() if verses[v - 1] else text


def read_dra(folder):
    z = zipfile.ZipFile(os.path.join(folder, "engDRA_vpl.zip"))
    name = [n for n in z.namelist() if n.endswith("_vpl.txt")][0]
    store = {}
    line_re = re.compile(r"^(\S+) (\d+):(\d+) (.*)$")
    for line in z.read(name).decode("utf-8-sig").splitlines():
        if not line.strip():
            continue
        m = line_re.match(line)
        assert m, line[:80]
        code = VPL.get(m.group(1), m.group(1))
        put(store, code, int(m.group(2)), int(m.group(3)), tidy(m.group(4)))
    return store


def read_cpdv(folder):
    store = {}
    verse_re = re.compile(r"\{(\d+):(\d+)\}\s*(.*)")
    for code, _, _, _, page in BOOKS:
        raw = io.open(os.path.join(folder, page + ".htm"), encoding="cp1252").read()
        body = raw.split("<!-- begin -->", 1)[1] if "<!-- begin -->" in raw else raw
        body = body.split("<!-- end -->", 1)[0]
        for part in re.split(r"<BR>\s*", body, flags=re.I):
            text = tidy(html.unescape(re.sub(r"<[^>]+>", "", part)))
            m = verse_re.match(text)
            if m:
                put(store, code, int(m.group(1)), int(m.group(2)), tidy(m.group(3)))
    return store


def write(key, name, note, numbering, store):
    folder = os.path.join(OUT, key)
    os.makedirs(folder, exist_ok=True)
    books, verses, empty = [], 0, 0
    for code, en, ml, testament, _ in BOOKS:
        chapters = store.get(code)
        assert chapters, "%s: %s is missing" % (key, code)
        assert all(len(c) > 0 for c in chapters), "%s: %s has an empty chapter" % (key, code)
        verses += sum(1 for c in chapters for v in c if v)
        empty += sum(1 for c in chapters for v in c if not v)
        books.append({"code": code, "name": en, "nameMl": ml, "testament": testament, "chapters": len(chapters)})
        io.open(os.path.join(folder, code + ".json"), "w", encoding="utf-8", newline="\n").write(
            json.dumps(chapters, ensure_ascii=False, separators=(",", ":")))
    assert set(store) == {b[0] for b in BOOKS}, sorted(set(store) ^ {b[0] for b in BOOKS})
    io.open(os.path.join(folder, "books.json"), "w", encoding="utf-8", newline="\n").write(json.dumps(
        {"key": key, "name": name, "note": note, "psalmNumbering": numbering, "books": books}, ensure_ascii=False, indent=1))
    print("%s: %d books, %d chapters, %d verses, %d unused verse numbers" % (key, len(books), sum(b["chapters"] for b in books), verses, empty))
    return store


if __name__ == "__main__":
    dra = write("drb", "Douay-Rheims (1899)", "Douay-Rheims 1899 American Edition, translated from the Latin Vulgate. Public domain. Text from eBible.org.",
                "vulgate", read_dra(sys.argv[1]))
    cpdv = write("cpdv", "Catholic Public Domain Version", "Catholic Public Domain Version (2009), translated by Ronald L. Conte Jr. from the Latin Vulgate. Public domain. Text from sacredbible.org.",
                 "vulgate", read_cpdv(sys.argv[2]))
    for code, ch, v in (("GEN", 1, 1), ("PSA", 22, 1), ("PSA", 23, 1), ("JHN", 3, 16), ("SIR", 51, 1), ("DAN", 14, 1), ("REV", 22, 21)):
        for k, s in (("drb", dra), ("cpdv", cpdv)):
            try:
                print(k, code, ch, v, "|", s[code][ch - 1][v - 1][:110])
            except IndexError:
                print(k, code, ch, v, "| (absent)")
    diff = [(c, len(dra[c]), len(cpdv[c])) for c, *_ in BOOKS if len(dra[c]) != len(cpdv[c])]
    print("chapter-count differences:", diff)
