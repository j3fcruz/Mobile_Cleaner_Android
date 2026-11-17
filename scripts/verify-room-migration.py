#!/usr/bin/env python3
"""Runs the REAL MIGRATION_1_2 SQL (extracted from Database.kt) against a REAL SQLite database.

What this proves: the SQL executes on SQLite, preserves v1 rows, creates the two new tables with the exact
column layout Room's entities expect (type, NOT NULL, primary key), is idempotent, and survives reopening.
What it does NOT prove: Room's own schema validation (identity hash / TableInfo comparison). That is done by
app/src/androidTest/.../RoomMigrationTest.kt on a device (./gradlew connectedDebugAndroidTest).
"""
import os, re, sqlite3, sys, tempfile, json

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
src = open(f"{ROOT}/app/src/main/java/com/patronhubdevs/mobilecleaner/data/db/Database.kt").read()
block = src[src.index("val MIGRATION_1_2"):]
stmts = []
for m in re.finditer(r'db\.execSQL\(\s*((?:"(?:[^"\\]|\\.)*"\s*\+?\s*)+),?\s*\)', block):
    stmts.append("".join(re.findall(r'"((?:[^"\\]|\\.)*)"', m.group(1))).replace('\\"', '"'))
assert len(stmts) == 2, f"expected 2 migration statements, found {len(stmts)}"

V1 = [
 "CREATE TABLE `authorized_folders` (`id` TEXT NOT NULL, `uri` TEXT NOT NULL, `displayName` TEXT NOT NULL, `isCleanupTarget` INTEGER NOT NULL, `addedAtMillis` INTEGER NOT NULL, PRIMARY KEY(`id`))",
 "CREATE TABLE `scan_summaries` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `finishedAtMillis` INTEGER NOT NULL, `durationMillis` INTEGER NOT NULL, `scannedCount` INTEGER NOT NULL, `inaccessibleCount` INTEGER NOT NULL, `itemCount` INTEGER NOT NULL, `reclaimableBytes` INTEGER NOT NULL, `categories` TEXT NOT NULL)",
]
# (cid-less) expected Room TableInfo: name -> (type, notnull, pk)
EXPECT = {
 "deletion_audit": {"id": ("INTEGER", 1, 1), "timestampMillis": ("INTEGER", 1, 0), "operation": ("TEXT", 1, 0), "name": ("TEXT", 1, 0),
                    "relativePath": ("TEXT", 1, 0), "sizeBytes": ("INTEGER", 1, 0), "outcome": ("TEXT", 1, 0), "reason": ("TEXT", 0, 0)},
 "hash_cache": {"uri": ("TEXT", 1, 1), "sizeBytes": ("INTEGER", 1, 0), "lastModifiedMillis": ("INTEGER", 1, 0),
                "sha256": ("TEXT", 1, 0), "cachedAtMillis": ("INTEGER", 1, 0)},
}
results = []
def check(name, ok, detail=""):
    results.append({"check": name, "pass": bool(ok), "detail": detail})
    print(("PASS " if ok else "FAIL ") + name + (f" - {detail}" if detail else ""))

def info(con, table):
    return {r[1]: (r[2], r[3], r[5]) for r in con.execute(f"PRAGMA table_info(`{table}`)")}

d = tempfile.mkdtemp(); path = os.path.join(d, "m.db")
con = sqlite3.connect(path)
for s in V1: con.execute(s)
con.execute("INSERT INTO authorized_folders VALUES ('f1','content://com.android.externalstorage.documents/tree/primary%3ADownload','Download',1,1700000000000)")
con.execute("INSERT INTO authorized_folders VALUES ('f2','content://com.android.externalstorage.documents/tree/primary%3ADCIM','DCIM',0,1700000005000)")
con.execute("INSERT INTO scan_summaries (finishedAtMillis,durationMillis,scannedCount,inaccessibleCount,itemCount,reclaimableBytes,categories) VALUES (1700000001000,1500,1234,2,17,987654321,'CACHE:3:100')")
con.execute("PRAGMA user_version=1"); con.commit()
before_f = con.execute("SELECT * FROM authorized_folders ORDER BY id").fetchall()
before_s = con.execute("SELECT * FROM scan_summaries ORDER BY id").fetchall()

for s in stmts: con.execute(s)
con.execute("PRAGMA user_version=2"); con.commit(); con.close()

con = sqlite3.connect(path)  # reopen after migration
check("database reopens after migration, user_version=2", con.execute("PRAGMA user_version").fetchone()[0] == 2)
check("existing folder permission records preserved (2 rows, identical)", con.execute("SELECT * FROM authorized_folders ORDER BY id").fetchall() == before_f)
check("existing scan history preserved (identical)", con.execute("SELECT * FROM scan_summaries ORDER BY id").fetchall() == before_s)
for t, exp in EXPECT.items():
    got = info(con, t)
    check(f"{t}: column layout equals Room entity expectation", got == exp, "" if got == exp else f"got {got}")
sql_audit = con.execute("SELECT sql FROM sqlite_master WHERE name='deletion_audit'").fetchone()[0]
check("deletion_audit.id is AUTOINCREMENT", "AUTOINCREMENT" in sql_audit)
con.execute("INSERT INTO deletion_audit (timestampMillis,operation,name,relativePath,sizeBytes,outcome,reason) VALUES (1,'cleaner','a.tmp','Download/a.tmp',10,'DELETED',NULL)")
con.execute("INSERT INTO deletion_audit (timestampMillis,operation,name,relativePath,sizeBytes,outcome,reason) VALUES (2,'storage','b.tmp','DCIM/b.tmp',20,'FAILED','Permission denied')")
con.execute("INSERT INTO hash_cache VALUES ('content://x',5,6,?,7)", ("ab"*32,))
con.execute("INSERT OR REPLACE INTO hash_cache VALUES ('content://x',5,9,?,8)", ("cd"*32,))
con.commit()
check("new tables accept rows; REPLACE on hash_cache primary key works",
      con.execute("SELECT count(*), max(lastModifiedMillis) FROM hash_cache").fetchone() == (1, 9)
      and con.execute("SELECT count(*) FROM deletion_audit").fetchone()[0] == 2)
check("audit ids autoincrement", [r[0] for r in con.execute("SELECT id FROM deletion_audit ORDER BY id")] == [1, 2])
# the DAO queries from Database.kt must be valid SQL against the migrated schema
for q in ("SELECT * FROM deletion_audit ORDER BY timestampMillis DESC, id DESC LIMIT 20",
          "DELETE FROM deletion_audit WHERE id NOT IN (SELECT id FROM deletion_audit ORDER BY timestampMillis DESC, id DESC LIMIT 1)",
          "SELECT * FROM hash_cache WHERE uri = 'content://x'",
          "DELETE FROM hash_cache WHERE cachedAtMillis < 100"):
    try: con.execute(q); ok = True
    except Exception as e: ok = False; print(e)
    check("DAO query valid: " + q[:60], ok)
check("trim keeps newest 1 audit row", con.execute("SELECT count(*) FROM deletion_audit").fetchone()[0] == 1)
check("PRAGMA integrity_check ok", con.execute("PRAGMA integrity_check").fetchone()[0] == "ok")
con.close()
# idempotency (IF NOT EXISTS) and fresh creation produce same layout
con = sqlite3.connect(path)
try:
    for s in stmts: con.execute(s)
    ok = True
except Exception as e: ok = False
check("migration statements are idempotent", ok); con.close()
fresh = sqlite3.connect(":memory:")
for s in V1 + stmts: fresh.execute(s)
check("fresh creation: all 4 tables with expected layout", all(info(fresh, t) == e for t, e in EXPECT.items()) and
      {r[0] for r in fresh.execute("SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%'")} ==
      {"authorized_folders", "scan_summaries", "deletion_audit", "hash_cache"})
print(f"\nSQLite {sqlite3.sqlite_version}; {sum(r['pass'] for r in results)}/{len(results)} checks passed")
os.makedirs(f"{ROOT}/reports", exist_ok=True)
json.dump({"sqlite": sqlite3.sqlite_version, "results": results}, open(f"{ROOT}/reports/room-migration-sqlite.json", "w"), indent=1)
sys.exit(0 if all(r["pass"] for r in results) else 1)
