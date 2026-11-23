def S(id, name, title, years, bio, ml="", tml="", bml="", w=None, p=None, pml="", cal="roman"):
    d = {
        "id": id,
        "name": {"en": name, "ml": ml},
        "title": {"en": title, "ml": tml},
        "years": years,
        "bio": {"en": bio, "ml": bml},
    }
    if w:
        d["words"] = {"text": w[0], "source": w[1]}
    if p:
        d["patron"] = {"en": p, "ml": pml}
    d["calendar"] = cal
    return d
