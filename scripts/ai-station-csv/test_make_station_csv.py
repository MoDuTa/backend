import contextlib
import csv
import gzip
import io
import json
import re
import tempfile
import unittest
import zipfile
from pathlib import Path
from xml.sax.saxutils import escape

from make_station_csv import CHANGED_AT, DAEJEON_INTERNAL, DAEJEON_UNMATCHED, main

HEADER = [
    {"A": "대여소\n번호", "B": "보관소(대여소)명", "C": "소재지(위치)", "G": "설치\n시기", "H": "설치형태", "J": "운영\n방식"},
    {"H": "LCD", "I": "QR"},
    {"C": "자치구", "D": "상세주소", "E": "위도", "F": "경도"},
    {"H": "거치\n대수", "I": "거치\n대수"},
]
STATION_ID = r"-[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}"


def seoul(number, name, lcd="", qr="15", mode="QR", latitude="37.55495071", longitude="126.91083527000001"):
    return {"A": number, "B": name, "E": latitude, "F": longitude, "H": lcd, "I": qr, "J": mode}


def write_seoul(path, rows, header=HEADER):
    lines = []
    for number, cells in enumerate([*header, *rows], 1):
        body = "".join(f'<c r="{column}{number}" t="s"><v>{{{escape(text)}}}</v></c>' for column, text in cells.items() if text)
        lines.append(f'<row r="{number}">{body}</row>')
    sheet = "".join(lines)
    shared = list(dict.fromkeys(re.findall(r"<v>\{(.*?)\}</v>", sheet, re.S)))
    sheet = re.sub(r"<v>\{(.*?)\}</v>", lambda m: f"<v>{shared.index(m[1])}</v>", sheet, flags=re.S)
    space = 'xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"'
    with zipfile.ZipFile(path, "w") as book:
        book.writestr("xl/sharedStrings.xml", f"<sst {space}>" + "".join(f"<si><t>{text}</t></si>" for text in shared) + "</sst>")
        book.writestr("xl/worksheets/sheet1.xml", f"<worksheet {space}><sheetData>{sheet}</sheetData></worksheet>")


def daejeon(number, name="한밭수목원 1", **change):
    return dict(lcgvmnInstCd="3000000000", bcyclDataCrtrYmd="20261128",
                rntstnId=number, rntstnNm=name, lat="36.3664", lot="127.3881") | change


def write_daejeon(folder, *pages, total=None, first=1, code="K0"):
    count = sum(map(len, pages)) if total is None else total
    for number, items in enumerate(pages, first):
        body = dict(pageNo=str(number), totalCount=str(count), item=items)
        with gzip.open(folder / f"page_{number}.json.gz", "wt", encoding="utf-8") as stream:
            json.dump(dict(header=dict(resultCode=code), body=body), stream)


class StationCsvTest(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.folder = Path(temporary.name)
        self.source = self.folder / "seoul.xlsx"
        self.output = self.folder / "out.csv"

    def run_main(self, tenant, source):
        shown = io.StringIO()
        with contextlib.redirect_stdout(shown):
            main([tenant, str(source), str(self.output)])
        rows = list(csv.DictReader(io.StringIO(self.output.read_text(encoding="utf-8"))))
        return rows, shown.getvalue()

    def assert_fails(self, tenant, source, message):
        errors = io.StringIO()
        with contextlib.redirect_stderr(errors), self.assertRaises(SystemExit) as stopped:
            main([tenant, str(source), str(self.output)])
        self.assertEqual(1, stopped.exception.code)
        self.assertIn(message, errors.getvalue())
        self.assertFalse(self.output.exists())

    def test_seoul_format(self):
        write_seoul(self.source, [seoul("103", " 망원역, 2번출구 앞")])
        (row,), _ = self.run_main("001", self.source)
        self.assertTrue(self.output.read_bytes().startswith(
            b"stationId,stationName,latitude,longitude,capacity,operating,changedAt,centerId,stationNo\n"))
        self.assertRegex(row["stationId"], "^001" + STATION_ID + "$")
        self.assertRegex("001-" + row["centerId"], "^001" + STATION_ID + "$")
        self.assertEqual(
            ("망원역, 2번출구 앞", "37.5549507", "126.9108353", "15", "true", CHANGED_AT, "103"),
            tuple(row[k] for k in ("stationName", "latitude", "longitude", "capacity", "operating", "changedAt", "stationNo")))

    def test_seoul_number_comes_from_number_column(self):
        write_seoul(self.source, [seoul("1539", "4.19민주묘지역"), seoul("00102", "망원역 1번출구 앞")])
        rows, _ = self.run_main("001", self.source)
        self.assertEqual({"4.19민주묘지역": "1539", "망원역 1번출구 앞": "102"},
                         {row["stationName"]: row["stationNo"] for row in rows})

    def test_seoul_capacity_follows_operation_mode(self):
        write_seoul(self.source, [
            seoul("1", "단일", lcd="8", qr="8", mode="LCD"), seoul("2", "혼합", lcd="8", qr="3", mode="LCD, QR"),
            seoul("3", "한쪽 없음", lcd="8", qr="", mode="LCD,QR"), seoul("4", "영", qr="0"), seoul("5", "방식 없음", mode="")])
        rows, shown = self.run_main("001", self.source)
        self.assertEqual({"단일": "8", "혼합": "11"}, {row["stationName"]: row["capacity"] for row in rows})
        self.assertIn("원본 5곳 · 파일 2곳", shown)
        self.assertEqual(3, shown.count("설치 수량 확인 필요"))
        self.assertIn("3 · 한쪽 없음 · 설치 수량 확인 필요", shown)

    def test_bad_rows_are_reported_not_hidden(self):
        write_seoul(self.source, [
            seoul("", "번호 없음"), seoul("1", "정상"), seoul("2", "좌표 바뀜", latitude="126.9", longitude="37.5"),
            seoul("3", "좌표 없음", latitude=""), seoul("4", "")])
        rows, shown = self.run_main("001", self.source)
        self.assertEqual(["정상"], [row["stationName"] for row in rows])
        self.assertIn("뺀 대여소 4곳", shown)
        self.assertEqual(2, shown.count("좌표 확인 필요"))
        self.assertIn("번호 없음 · 원본 번호 또는 이름 없음", shown)
        self.assertIn("4 ·  · 원본 번호 또는 이름 없음", shown)

    def test_coordinates_on_boundary_are_kept(self):
        write_seoul(self.source, [
            seoul("1", "남서", latitude="37.4", longitude="126.7"), seoul("2", "북동", latitude="37.8", longitude="127.3"),
            seoul("3", "북쪽 밖", latitude="37.8000001"), seoul("4", "서쪽 밖", longitude="126.6999999")])
        rows, shown = self.run_main("001", self.source)
        self.assertEqual({"남서", "북동"}, {row["stationName"] for row in rows})
        self.assertEqual(2, shown.count("좌표 확인 필요"))
        write_daejeon(self.folder, [daejeon("ST0003", "남서", lat="36.0", lot="127.0"),
                                    daejeon("ST0004", "북동", lat="36.7", lot="127.8")])
        rows, _ = self.run_main("002", self.folder)
        self.assertEqual({"남서", "북동"}, {row["stationName"] for row in rows})

    def test_seoul_header_change_stops(self):
        write_seoul(self.source, [seoul("1", "역")], header=[HEADER[0], HEADER[2]])
        self.assert_fails("001", self.source, "열 확인 필요")

    def test_duplicate_number_stops(self):
        write_seoul(self.source, [seoul("102", "가"), seoul("0102", "나")])
        self.assert_fails("001", self.source, "stationNo 중복")
        write_seoul(self.source, [seoul("102", "가"), seoul("102", "나")])
        self.assert_fails("001", self.source, "stationId 중복")

    def test_unusable_source_stops(self):
        self.assert_fails("001", self.source, "FileNotFoundError")
        self.source.write_text("xlsx가 아님", encoding="utf-8")
        self.assert_fails("001", self.source, "BadZipFile")
        write_seoul(self.source, [seoul("1", "수량 없음", qr="")])
        self.assert_fails("001", self.source, "파일에 담을 대여소가 없음")

    def test_output_must_be_csv(self):
        write_seoul(self.source, [seoul("1", "역")])
        before = self.source.read_bytes()
        with contextlib.redirect_stderr(io.StringIO()), self.assertRaises(SystemExit):
            main(["001", str(self.source), str(self.source)])
        self.assertEqual(before, self.source.read_bytes())

    def test_same_source_same_file_sorted_by_station_id(self):
        rows = [seoul(str(n), f"역 {n}") for n in range(1, 40)]
        write_seoul(self.source, rows)
        first, _ = self.run_main("001", self.source)
        content = self.output.read_bytes()
        write_seoul(self.source, rows[::-1])
        self.run_main("001", self.source)
        self.assertEqual(content, self.output.read_bytes())
        ids = [row["stationId"] for row in first]
        self.assertEqual(sorted(set(ids)), ids)
        self.assertEqual(1, len({row["centerId"] for row in first}))

    def test_daejeon(self):
        write_daejeon(self.folder, [daejeon("ST0003"), daejeon("ST1557", "새 대여소")],
                      [daejeon("ST1418", "타슈 시험용 대여소")])
        rows, shown = self.run_main("002", self.folder)
        self.assertEqual({"한밭수목원 1": "ST0003", "새 대여소": ""}, {row["stationName"]: row["stationNo"] for row in rows})
        self.assertEqual({"10"}, {row["capacity"] for row in rows})
        self.assertTrue(all(re.fullmatch("002" + STATION_ID, row["stationId"]) for row in rows))
        self.assertIn("원본 3곳 · 파일 2곳", shown)
        self.assertIn("stationNo가 빈 대여소 1곳\n  새 대여소", shown)
        self.assertIn("ST1418 · 타슈 시험용 대여소 · 정비·시험용으로 보이는 지점", shown)

    def test_daejeon_number_the_server_rejects_is_blank(self):
        write_daejeon(self.folder, [daejeon("ST0003", "정상"), daejeon("st0004", "소문자"), daejeon("0005", "접두어 없음"),
                                    daejeon("ST-0006", "붙임표"), daejeon("ST", "숫자 없음")])
        rows, shown = self.run_main("002", self.folder)
        self.assertEqual({"정상": "ST0003", "소문자": "", "접두어 없음": "", "붙임표": "", "숫자 없음": ""},
                         {row["stationName"]: row["stationNo"] for row in rows})
        self.assertIn("stationNo가 빈 대여소 4곳", shown)

    def test_line_breaks_in_name_stay_in_one_field(self):
        names = ["가\n나", "가\r나", "가\r\n나", '가, "나"']
        write_daejeon(self.folder, [daejeon(f"ST000{n}", name) for n, name in enumerate(names, 3)])
        self.run_main("002", self.folder)
        content = self.output.read_bytes().decode("utf-8")
        rows = list(csv.DictReader(io.StringIO(content, newline=""), strict=True))
        self.assertEqual(sorted(names), sorted(row["stationName"] for row in rows))
        self.assertTrue(all(row["operating"] == "true" and None not in row for row in rows))

    def test_daejeon_number_lists(self):
        self.assertEqual({"ST0000", "ST0001", "ST1097", "ST1219", "ST1220", "ST1418", "ST1536"}, DAEJEON_INTERNAL)
        self.assertEqual({"ST0430", "ST1557", "ST1558", "ST1559", "ST1560"}, DAEJEON_UNMATCHED)

    def test_daejeon_incomplete_or_other_source_stops(self):
        for message, pages, options in (
            ("페이지 누락", [[daejeon("ST0003")]], dict(total=2)),
            ("페이지 누락", [[daejeon("ST0003")]], dict(first=2)),
            ("응답 확인 필요", [[daejeon("ST0003")]], dict(code="E1")),
            ("대전이 아닌", [[daejeon("ST0003", lcgvmnInstCd="1100000000")]], {}),
            ("대조하지 않은 기준일: 20261230", [[daejeon("ST0003")], [daejeon("ST1561", bcyclDataCrtrYmd="20261230")]], {}),
        ):
            with self.subTest(message), tempfile.TemporaryDirectory() as folder:
                write_daejeon(Path(folder), *pages, **options)
                self.assert_fails("002", folder, message)

    def test_daejeon_truncated_page_stops(self):
        write_daejeon(self.folder, [daejeon("ST0003")])
        page = self.folder / "page_1.json.gz"
        page.write_bytes(page.read_bytes()[:-12])
        self.assert_fails("002", self.folder, "EOFError")


if __name__ == "__main__":
    unittest.main()
