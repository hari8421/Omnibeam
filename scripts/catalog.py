"""Build the offline Room asset from a Flipper-IRDB checkout (see README)."""
import pathlib
import sqlite3
import sys

CATEGORIES = ["TVs", "Cable_Boxes", "Fans", "Projectors", "Audio_and_Video_Receivers"]
PARSED = {"NEC", "NECext", "Samsung32", "SIRC", "SIRC15", "SIRC20", "RC5", "RC5X", "Kaseikyo"}


def records(path):
    fields = {}
    for line in path.read_text(errors="replace").splitlines():
        key, sep, value = line.partition(":")
        if key == "name":
            yield fields
            fields = {}
        if sep:
            fields[key.strip()] = value.strip()
    yield fields


def signal(record):
    protocol = record.get("protocol")
    if record.get("type") == "raw":
        pulses = [int(x) for x in record["data"].split()]
        hz = int(record["frequency"])
        if not pulses or min(pulses) <= 0 or sum(pulses) >= 2000000 or not 10000 <= hz <= 1000000:
            return
        return ("raw", hz, 0, 0, " ".join(map(str, pulses)))
    if protocol in PARSED:
        a, c = [int.from_bytes(bytes.fromhex(record[k]), "little") for k in ("address", "command")]
        return (protocol, 0, a, c, "")


def main(source, output):
    output.parent.mkdir(parents=True, exist_ok=True)
    db = sqlite3.connect(output)
    with db:
        db.execute("DROP TABLE IF EXISTS Signal")
        db.execute("""CREATE TABLE Signal(profile TEXT NOT NULL, name TEXT NOT NULL,
            protocol TEXT NOT NULL, hz INTEGER NOT NULL, address INTEGER NOT NULL,
            command INTEGER NOT NULL, raw TEXT NOT NULL, PRIMARY KEY(profile,name))""")
        for folder in CATEGORIES:
            for path in sorted((source / folder).rglob("*.ir")):
                for record in records(path):
                    try:
                        values = signal(record)
                    except (KeyError, ValueError):
                        continue
                    if values and record.get("name"):
                        profile = path.relative_to(source).with_suffix("").as_posix()
                        db.execute("INSERT OR IGNORE INTO Signal VALUES(?,?,?,?,?,?,?)",
                                   (profile, record["name"], *values))
        db.execute("PRAGMA user_version=1")
    print(db.execute("SELECT COUNT(DISTINCT profile), COUNT(*) FROM Signal").fetchone())
    db.close()


if __name__ == "__main__":
    main(*map(pathlib.Path, sys.argv[1:]))
