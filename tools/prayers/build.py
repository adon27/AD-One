# -*- coding: utf-8 -*-
import json, os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from common import PRAYERS, GROUPS
import part1, part2  # noqa: F401  (they fill PRAYERS)

OUT = r"C:\Users\AdOn\Documents\AD ONE\app\src\main\assets\faith"


def bi(en, ml):
    return {"en": en, "ml": ml}


def m(te, tm, ref, fe, fm):
    return {"title": bi(te, tm), "ref": ref, "fruit": bi(fe, fm)}


SETS = [
    {"id": "joyful", "name": bi("Joyful Mysteries", "സന്തോഷത്തിന്റെ രഹസ്യങ്ങൾ"), "days": [1, 6], "mysteries": [
        m("The Annunciation", "മംഗലവാർത്ത", "LUK 1:26-38", "Humility", "എളിമ"),
        m("The Visitation", "മറിയം എലിസബത്തിനെ സന്ദർശിക്കുന്നു", "LUK 1:39-56", "Love of neighbour", "പരസ്നേഹം"),
        m("The Nativity of Jesus", "ഈശോയുടെ ജനനം", "LUK 2:1-20", "Poverty of spirit", "ആത്മീയ ദാരിദ്ര്യം"),
        m("The Presentation in the Temple", "ഈശോയെ ദേവാലയത്തിൽ കാഴ്ചവയ്ക്കുന്നു", "LUK 2:22-38", "Obedience", "അനുസരണം"),
        m("The Finding of Jesus in the Temple", "ഈശോയെ ദേവാലയത്തിൽ കണ്ടെത്തുന്നു", "LUK 2:41-52", "Seeking Jesus in all things", "എല്ലാറ്റിലും ഈശോയെ അന്വേഷിക്കൽ"),
    ]},
    {"id": "luminous", "name": bi("Luminous Mysteries", "പ്രകാശത്തിന്റെ രഹസ്യങ്ങൾ"), "days": [4], "mysteries": [
        m("The Baptism of Jesus in the Jordan", "ജോർദ്ദാനിലെ ഈശോയുടെ മാമ്മോദീസാ", "MAT 3:13-17", "Openness to the Holy Spirit", "പരിശുദ്ധാത്മാവിനോടുള്ള തുറവി"),
        m("The Wedding at Cana", "കാനായിലെ കല്യാണവിരുന്ന്", "JHN 2:1-12", "To Jesus through Mary", "മറിയം വഴി ഈശോയിലേക്ക്"),
        m("The Proclamation of the Kingdom of God", "ദൈവരാജ്യത്തിന്റെ പ്രഘോഷണം", "MRK 1:14-15", "Repentance and trust in God", "മാനസാന്തരവും ദൈവാശ്രയവും"),
        m("The Transfiguration", "ഈശോയുടെ രൂപാന്തരീകരണം", "MAT 17:1-8", "Desire for holiness", "വിശുദ്ധിക്കായുള്ള ആഗ്രഹം"),
        m("The Institution of the Eucharist", "വിശുദ്ധ കുർബാനയുടെ സ്ഥാപനം", "LUK 22:14-20", "Love of the Eucharist", "ദിവ്യകാരുണ്യസ്നേഹം"),
    ]},
    {"id": "sorrowful", "name": bi("Sorrowful Mysteries", "ദുഃഖത്തിന്റെ രഹസ്യങ്ങൾ"), "days": [2, 5], "mysteries": [
        m("The Agony in the Garden", "ഗത്സമനിയിലെ പ്രാർത്ഥന", "LUK 22:39-46", "Conformity to the will of God", "ദൈവഹിതത്തിനു കീഴ്വഴങ്ങൽ"),
        m("The Scourging at the Pillar", "ഈശോയെ ചമ്മട്ടികൊണ്ട് അടിക്കുന്നു", "JHN 19:1", "Purity", "ശുദ്ധത"),
        m("The Crowning with Thorns", "ഈശോയെ മുൾമുടി ധരിപ്പിക്കുന്നു", "MAT 27:27-31", "Moral courage", "ധാർമ്മിക ധൈര്യം"),
        m("The Carrying of the Cross", "ഈശോ കുരിശു ചുമക്കുന്നു", "LUK 23:26-32", "Patience", "ക്ഷമ"),
        m("The Crucifixion and Death of Jesus", "ഈശോയുടെ കുരിശുമരണം", "LUK 23:33-46", "Perseverance", "സ്ഥിരോത്സാഹം"),
    ]},
    {"id": "glorious", "name": bi("Glorious Mysteries", "മഹിമയുടെ രഹസ്യങ്ങൾ"), "days": [3, 7], "mysteries": [
        m("The Resurrection", "ഈശോയുടെ ഉയിർപ്പ്", "MAT 28:1-10", "Faith", "വിശ്വാസം"),
        m("The Ascension", "ഈശോയുടെ സ്വർഗ്ഗാരോഹണം", "ACT 1:6-11", "Hope", "ശരണം"),
        m("The Descent of the Holy Spirit", "പരിശുദ്ധാത്മാവിന്റെ ആഗമനം", "ACT 2:1-13", "Love of God", "ദൈവസ്നേഹം"),
        m("The Assumption of Mary", "മാതാവിന്റെ സ്വർഗ്ഗാരോപണം", "LUK 1:46-55", "The grace of a holy death", "നല്ല മരണത്തിന്റെ കൃപ"),
        m("The Coronation of Mary", "മാതാവിനെ സ്വർഗ്ഗരാജ്ഞിയായി മകുടം ചൂടിക്കുന്നു", "REV 12:1", "Trust in Mary's intercession", "മാതാവിന്റെ മാദ്ധ്യസ്ഥ്യത്തിലുള്ള ആശ്രയം"),
    ]},
]


def step(prayer, count, en, ml, decade=False):
    d = {"prayer": prayer, "count": count, "label": bi(en, ml)}
    if decade:
        d["decade"] = True
    return d


STEPS = [
    step("sign_of_cross", 1, "Sign of the Cross", "കുരിശടയാളം"),
    step("apostles_creed", 1, "Apostles' Creed", "വിശ്വാസപ്രമാണം"),
    step("our_father", 1, "Our Father", "സ്വർഗ്ഗസ്ഥനായ പിതാവേ"),
    step("hail_mary", 3, "Hail Mary, for faith, hope and charity", "നന്മ നിറഞ്ഞ മറിയമേ (വിശ്വാസം, ശരണം, സ്നേഹം)"),
    step("glory_be", 1, "Glory Be", "ത്രിത്വസ്തുതി"),
    step("our_father", 1, "Our Father", "സ്വർഗ്ഗസ്ഥനായ പിതാവേ", True),
    step("hail_mary", 10, "Hail Mary", "നന്മ നിറഞ്ഞ മറിയമേ", True),
    step("glory_be", 1, "Glory Be", "ത്രിത്വസ്തുതി", True),
    step("fatima_prayer", 1, "O my Jesus (Fatima prayer)", "ഓ എന്റെ ഈശോയേ", True),
    step("hail_holy_queen", 1, "Hail, Holy Queen", "പരിശുദ്ധ രാജ്ഞി"),
    step("rosary_closing_prayer", 1, "Closing prayer", "സമാപനപ്രാർത്ഥന"),
    step("sign_of_cross", 1, "Sign of the Cross", "കുരിശടയാളം"),
]


def write(name, obj):
    with open(os.path.join(OUT, name), "w", encoding="utf-8", newline="\n") as f:
        json.dump(obj, f, ensure_ascii=False, indent=1)
        f.write("\n")


write("prayers.json", {"version": 1,
                       "groups": [{"id": g, "name": bi(e, m_)} for g, e, m_ in GROUPS],
                       "prayers": PRAYERS})
write("rosary.json", {"version": 1, "sets": SETS, "steps": STEPS})
print("written", len(PRAYERS))
