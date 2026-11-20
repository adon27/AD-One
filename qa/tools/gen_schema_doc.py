import json, sys
src, out = sys.argv[1], sys.argv[2]
d = json.load(open(src, encoding="utf-8"))["database"]
L = ["# AD ONE - Database Schema", "",
     f"Generated from the Room schema export `app/schemas/.../{d['version']}.json` (schema version {d['version']}). Do not edit by hand; regenerate with `scripts/gen-schema-doc.ps1`.", "",
     "Conventions for every table: `id` TEXT primary key (UUID), `createdAt` / `updatedAt` epoch millis, `deleted` tombstone flag (0/1).",
     "Money columns end in `Minor` (INTEGER, 1/100 units). Calendar dates are INTEGER epoch days; instants are INTEGER epoch millis.", "",
     f"Tables: {len(d['entities'])}", ""]
SHARED = {"id", "createdAt", "updatedAt", "deleted"}
for e in sorted(d["entities"], key=lambda x: x["tableName"]):
    L.append(f"## {e['tableName']}")
    L.append("")
    L.append("| Column | Type | Null |")
    L.append("|---|---|---|")
    for f in e["fields"]:
        if f["columnName"] in SHARED: continue
        L.append(f"| {f['columnName']} | {f['affinity']} | {'no' if f.get('notNull') else 'yes'} |")
    idx = [", ".join(i["columnNames"]) for i in e.get("indices", [])]
    L.append("")
    L.append("Indices: " + ("; ".join(idx) if idx else "primary key only") + "  ")
    L.append("Plus shared columns: id, createdAt, updatedAt, deleted.")
    L.append("")
open(out, "w", encoding="utf-8", newline="\n").write("\n".join(L))
print(len(d["entities"]), "tables")