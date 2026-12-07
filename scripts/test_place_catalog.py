import contextlib
import csv
import io
import json
from pathlib import Path
import sqlite3
import tempfile
import unittest
import zipfile

from build_place_catalog import build, grams, normalize


class CatalogBuilderTest(unittest.TestCase):
    def test_national_fixture_round_trips_utf8_quotes_spaces_and_coordinates(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            archive, output = root / "input.zip", root / "output.db"
            regions = ["서울특별시", "부산광역시", "대구광역시", "인천광역시", "광주광역시", "대전광역시", "울산광역시", "세종특별자치시", "경기도", "강원특별자치도", "충청북도", "충청남도", "전북특별자치도", "전라남도", "경상북도", "경상남도", "제주특별자치도"]
            stream = io.StringIO()
            writer = csv.writer(stream)
            writer.writerow(["상가업소번호", "상호명", "시도명", "도로명주소", "지번주소", "경도", "위도"])
            for index, region in enumerate(regions):
                writer.writerow([str(index), "본크레페" if index == 0 else f"테스트매장{index}", region,
                                 f"{region} 테스트로 1, 2층", "", "127.0181", "37.592"])
            with zipfile.ZipFile(archive, "w") as z:
                z.writestr("fixture.csv", stream.getvalue().encode("utf-8-sig"))
            with contextlib.redirect_stdout(io.StringIO()):
                build(archive, output, "2026-09-30")
            with contextlib.closing(sqlite3.connect(output)) as db:
                self.assertEqual(17, db.execute("SELECT COUNT(*) FROM catalog_places").fetchone()[0])
                result = db.execute("SELECT p.name,p.address,p.latitude,p.longitude FROM catalog_fts f JOIN catalog_places p ON p.rowid=f.docid WHERE catalog_fts MATCH ?", ('"본" "크레" "레페"',)).fetchall()
                self.assertEqual("본크레페", result[0][0])
                self.assertIn(", 2층", result[0][1])
                self.assertAlmostEqual(37.592, result[0][2])
                self.assertEqual("ok", db.execute("PRAGMA quick_check").fetchone()[0])
            self.assertEqual(17, int(json.loads(output.with_suffix(".json").read_text(encoding="utf-8"))["record_count"]))

    def test_invalid_archive_does_not_replace_an_existing_catalog(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            output, archive = root / "output.db", root / "bad.zip"
            output.write_bytes(b"previous catalog remains")
            with zipfile.ZipFile(archive, "w") as z:
                z.writestr("bad.csv", "unexpected,column\na,b\n")
            with contextlib.redirect_stdout(io.StringIO()), self.assertRaises(ValueError):
                build(archive, output, "2026-09-30")
            self.assertEqual(b"previous catalog remains", output.read_bytes())
            self.assertFalse(output.with_suffix(".building.db").exists())

    def test_normalization_and_index_terms_support_korean_and_fullwidth_text(self):
        self.assertEqual("본크레페123", normalize(" 본 크레페 １２３! "))
        terms = grams("본크레페", include_single=True).split()
        self.assertTrue({"본", "본크", "크레", "레페"}.issubset(terms))


if __name__ == "__main__":
    unittest.main()
