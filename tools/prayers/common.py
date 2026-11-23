# -*- coding: utf-8 -*-
PRAYERS = []
C = ("Composed for this app.", "ഈ ആപ്പിനുവേണ്ടി രചിച്ചത്.")
T = ("The customary Malayalam wording is not included here; please use a parish prayer book.",
     "ഈ പ്രാർത്ഥനയുടെ പതിവു മലയാളം പാഠം ഇവിടെ ചേർത്തിട്ടില്ല; ഇടവകയിലെ പ്രാർത്ഥനപ്പുസ്തകം ഉപയോഗിക്കുക.")

GROUPS = [
    ("basic", "Basic prayers", "അടിസ്ഥാന പ്രാർത്ഥനകൾ"),
    ("daily", "Daily prayers", "അനുദിന പ്രാർത്ഥനകൾ"),
    ("marian", "Marian prayers", "മരിയൻ പ്രാർത്ഥനകൾ"),
    ("rosary", "Rosary", "ജപമാല"),
    ("devotions", "Devotions", "ഭക്താഭ്യാസങ്ങൾ"),
    ("canticles", "Hymns and canticles", "സ്തുതിഗീതങ്ങൾ"),
    ("mass_sacraments", "Mass and sacraments", "കുർബാനയും കൂദാശകളും"),
    ("stations", "Stations of the Cross", "കുരിശിന്റെ വഴി"),
    ("litanies", "Litanies", "ലുത്തിനിയകൾ"),
    ("saints", "Saints", "വിശുദ്ധർ"),
    ("family_needs", "For family and needs", "കുടുംബത്തിനും ആവശ്യങ്ങൾക്കും"),
    ("syro_malabar", "Syro-Malabar tradition", "സീറോ മലബാർ പാരമ്പര്യം"),
]


def P(id, group, ten, tml, en, ml="", note=None):
    en = en.strip()
    ml = ml.strip()
    d = {"id": id, "group": group, "title": {"en": ten, "ml": tml}, "text": {"en": en, "ml": ml}}
    if not ml and not (note and ("Malayalam" in note[0] or "മലയാളം" in note[1])):
        note = T if note is None else (note[0] + " " + T[0], note[1] + " " + T[1])
    if note:
        d["note"] = {"en": note[0], "ml": note[1]}
    PRAYERS.append(d)
