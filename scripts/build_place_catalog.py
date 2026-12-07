"""Build an API-free Android SQLite catalog from the official SEMAS CSV ZIP.

Uses only Python's standard library. Raw files stay outside the Git repository.
Example: python scripts/build_place_catalog.py --zip ../semas-20260930.zip --output ../../outputs/Harudam-places-KR-20260930.db --date 2026-09-30
"""
import argparse
import csv
import hashlib
import io
import json
import math
import os
from pathlib import Path
import re
import sqlite3
import unicodedata
import zipfile

SOURCE = "https://www.data.go.kr/data/15083033/fileData.do"


def normalize(value):
    return "".join(c for c in unicodedata.normalize("NFKC", value).lower() if c.isalnum())


def grams(value, include_single=False):
    value = normalize(value)
    # Separate bigrams work with Android's built-in FTS4 unicode61 tokenizer.
    terms = set(value[i:i + 2] for i in range(len(value) - 1))
    if include_single:
        terms.update(value)
    return " ".join(sorted(terms))


def build(zip_path, output, date):
    output.parent.mkdir(parents=True, exist_ok=True)
    temporary = output.with_suffix(".building.db")
    if temporary.exists():
        raise RuntimeError(f"Previous temporary build exists: {temporary}")
    archive_hash = hashlib.file_digest(zip_path.open("rb"), "sha256").hexdigest() if hasattr(hashlib, "file_digest") else hash_file(zip_path)
    db = sqlite3.connect(temporary)
    counts, skipped, examples = {}, 0, []
    try:
        db.executescript("""
            PRAGMA page_size=4096;
            PRAGMA journal_mode=OFF;
            PRAGMA synchronous=OFF;
            PRAGMA temp_store=MEMORY;
            PRAGMA cache_size=-32768;
            PRAGMA user_version=1;
            CREATE TABLE catalog_meta(key TEXT PRIMARY KEY NOT NULL, value TEXT NOT NULL);
            CREATE TABLE catalog_places(
                rowid INTEGER PRIMARY KEY, id TEXT NOT NULL UNIQUE,
                name TEXT NOT NULL, address TEXT NOT NULL,
                latitude REAL NOT NULL, longitude REAL NOT NULL,
                name_key TEXT NOT NULL, address_key TEXT NOT NULL, region TEXT NOT NULL
            );
            CREATE VIRTUAL TABLE catalog_fts USING fts4(name_grams, address_grams, content='', tokenize=unicode61);
        """)
        next_rowid = 1
        with zipfile.ZipFile(zip_path) as archive:
            members = sorted(n for n in archive.namelist() if n.lower().endswith(".csv"))
            if not members:
                raise ValueError("No CSV files in archive")
            for member in members:
                # Zip names from older public archives may carry UTF-8 bytes in a CP437 field.
                display_name = member
                try:
                    display_name = member.encode("cp437").decode("utf-8")
                except (UnicodeError, LookupError):
                    pass
                print(f"Reading {display_name}", flush=True)
                region_count = 0
                batch, index_batch = [], []
                with archive.open(member) as raw, io.TextIOWrapper(raw, encoding="utf-8-sig", newline="") as stream:
                    reader = csv.DictReader(stream)
                    required = {"상가업소번호", "상호명", "시도명", "도로명주소", "지번주소", "경도", "위도"}
                    if not required.issubset(set(reader.fieldnames or [])):
                        raise ValueError(f"Unexpected columns: {reader.fieldnames}")
                    for row in reader:
                        identifier = row["상가업소번호"].strip()
                        name = row["상호명"].strip()
                        branch = row.get("지점명", "").strip()
                        if branch and branch not in name:
                            name += " " + branch
                        address = (row["도로명주소"].strip() or row["지번주소"].strip())[:300]
                        region = row["시도명"].strip()
                        try:
                            lat, lng = float(row["위도"]), float(row["경도"])
                        except (ValueError, TypeError):
                            skipped += 1
                            continue
                        if not identifier or not name or not region or not math.isfinite(lat) or not math.isfinite(lng) or not (32 <= lat <= 40 and 123 <= lng <= 133):
                            skipped += 1
                            continue
                        name = name[:100]
                        name_key, address_key = normalize(name), normalize(address)
                        if not name_key:
                            skipped += 1
                            continue
                        # Full address includes the administrative district and road for mixed queries.
                        batch.append((next_rowid, "semas:" + identifier, name, address, lat, lng, name_key, address_key, region))
                        index_batch.append((next_rowid, grams(name, include_single=True), grams(address)))
                        next_rowid += 1
                        region_count += 1
                        counts[region] = counts.get(region, 0) + 1
                        if "본크레페" in name_key:
                            examples.append({"id": "semas:" + identifier, "name": name, "address": address, "latitude": lat, "longitude": lng})
                        if len(batch) >= 10000:
                            write_batch(db, batch, index_batch)
                    write_batch(db, batch, index_batch)
                print(f"  accepted {region_count:,}; total {next_rowid - 1:,}", flush=True)
        count = next_rowid - 1
        # The 2026-09 source combines Jeonnam/Gwangju into one region and has 16 CSVs.
        if count == 0 or len(counts) < 16 or len(members) < 1:
            raise ValueError(f"Nationwide coverage not established: {count} rows, {len(counts)} regions")
        metadata = {
            "format": "harudam-place-catalog-v1", "dataset_date": date,
            "source": SOURCE, "publisher": "소상공인시장진흥공단",
            "license": "이용허락범위 제한 없음", "record_count": str(count),
            "regions": json.dumps(counts, ensure_ascii=False, sort_keys=True),
            "source_zip_sha256": archive_hash,
        }
        db.executemany("INSERT INTO catalog_meta VALUES (?, ?)", metadata.items())
        db.execute("INSERT INTO catalog_fts(catalog_fts) VALUES ('optimize')")
        db.commit()
        db.execute("VACUUM")
        if db.execute("PRAGMA quick_check").fetchone()[0] != "ok":
            raise ValueError("SQLite integrity check failed")
        actual = db.execute("SELECT COUNT(*) FROM catalog_places").fetchone()[0]
        if actual != count:
            raise ValueError("Record count mismatch")
        db.close()
        os.replace(temporary, output)
        report = {**metadata, "skipped_invalid_rows": skipped, "bon_crepe_matches": examples,
                  "database_bytes": output.stat().st_size, "database_sha256": hash_file(output)}
        output.with_suffix(".json").write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
        print(json.dumps(report, ensure_ascii=False, indent=2), flush=True)
    except BaseException:
        db.close()
        if temporary.exists():
            temporary.unlink()
        raise


def write_batch(db, rows, index_rows):
    if rows:
        db.executemany("INSERT INTO catalog_places VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)", rows)
        db.executemany("INSERT INTO catalog_fts(docid, name_grams, address_grams) VALUES (?, ?, ?)", index_rows)
        db.commit()
        rows.clear()
        index_rows.clear()


def hash_file(path):
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--zip", required=True, type=Path)
    parser.add_argument("--output", required=True, type=Path)
    parser.add_argument("--date", required=True)
    arguments = parser.parse_args()
    if not re.fullmatch(r"\d{4}-\d{2}-\d{2}", arguments.date):
        parser.error("--date must be YYYY-MM-DD")
    build(arguments.zip, arguments.output, arguments.date)
