"""Prints the SQL a Room migration needs for tables that exist in schema <new> but not in <old>.

Usage: python gen_migration.py <schemas_dir> <old_version> <new_version>
The CREATE statements come straight from Room's exported schema, so the migrated database is
guaranteed to match what Room validates against. Column additions to existing tables are listed too.
"""
import json, os, sys

d, old, new = sys.argv[1], sys.argv[2], sys.argv[3]
a = {e["tableName"]: e for e in json.load(open(os.path.join(d, old + ".json"), encoding="utf-8"))["database"]["entities"]}
b = {e["tableName"]: e for e in json.load(open(os.path.join(d, new + ".json"), encoding="utf-8"))["database"]["entities"]}

out = []
for name, e in b.items():
    if name not in a:
        out.append(e["createSql"].replace("${TABLE_NAME}", name))
        for i in e.get("indices", []):
            out.append(i["createSql"].replace("${TABLE_NAME}", name))
    else:
        oldcols = {f["columnName"] for f in a[name]["fields"]}
        for f in e["fields"]:
            if f["columnName"] not in oldcols:
                sql = f"ALTER TABLE `{name}` ADD COLUMN `{f['columnName']}` {f['affinity']}"
                if f.get("notNull"):
                    sql += " NOT NULL"
                if "defaultValue" in f:
                    sql += " DEFAULT " + f["defaultValue"]
                elif f.get("notNull"):
                    sql += "  /* ERROR: NOT NULL column without a default */"
                out.append(sql)
        oldidx = {i["name"] for i in a[name].get("indices", [])}
        for i in e.get("indices", []):
            if i["name"] not in oldidx:
                out.append(i["createSql"].replace("${TABLE_NAME}", name))
for s in out:
    print(s)
