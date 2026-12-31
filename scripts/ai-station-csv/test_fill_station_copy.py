"""실제 Flyway 파일로 만든 PostgreSQL 컨테이너에 넣어 본다. Docker가 켜져 있어야 한다."""
import contextlib
import io
import subprocess
import tempfile
import time
import unittest
from pathlib import Path
from unittest import mock

import fill_station_copy
from make_station_csv import CHANGED_AT, build, to_csv

ROOT = Path(__file__).resolve().parents[2]
REAL_ID = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001"


def station(number, name="망원역, \"2번\" 출구", capacity="15"):
    return dict(source=number, name=name, latitude="37.5549507", longitude="126.9108352", capacity=capacity, stationNo=number)


class FillStationCopyTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.container = subprocess.run(
            ["docker", "run", "-d", "--rm", "-e", "POSTGRES_DB=moduta", "-e", "POSTGRES_PASSWORD=local",
             "-v", f"{ROOT / 'local' / 'init-schemas.sql'}:/docker-entrypoint-initdb.d/init-schemas.sql:ro",
             "postgres:16.16-alpine"], check=True, capture_output=True, text=True).stdout.strip()
        cls.addClassCleanup(subprocess.run, ["docker", "rm", "-f", cls.container], capture_output=True)
        # 초기화용 서버는 소켓만 연다. TCP로 붙으면 초기화가 끝난 것이다
        for _ in range(120):
            if not subprocess.run(["docker", "exec", cls.container, "pg_isready", "-h", "127.0.0.1", "-d", "moduta"],
                                  capture_output=True).returncode:
                break
            time.sleep(0.5)
        folder = ROOT / "services" / "prediction" / "src" / "main" / "resources" / "db" / "migration"
        files = sorted(folder.glob("V*.sql"), key=lambda path: int(path.name[1:].split("__")[0]))
        schema = "".join(f"BEGIN;\n{path.read_text(encoding='utf-8')}\nCOMMIT;\n" for path in files)
        for tenant in ("001", "002"):
            cls.sql(schema, tenant, "flyway")

    @classmethod
    def sql(cls, text, tenant="001", role="app"):
        done = subprocess.run(
            ["docker", "exec", "-i", cls.container, "psql", "-U", f"r{tenant}_prediction_{role}", "-d", "moduta",
             "-qAt", "-v", "ON_ERROR_STOP=1"], input=text, capture_output=True, text=True, encoding="utf-8")
        if done.returncode:
            raise AssertionError(done.stderr)
        return done.stdout.splitlines()

    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.file = Path(temporary.name) / "stations.csv"
        for tenant in ("001", "002"):
            self.sql("DELETE FROM station_copy; DELETE FROM station_stock; DELETE FROM stock_history; DELETE FROM tenant_snapshot;", tenant)

    def write(self, *stations, tenant="001"):
        rows, _ = build(tenant, stations)
        self.file.write_bytes(to_csv(rows))
        return rows

    def fill(self):
        shown = io.StringIO()
        with mock.patch.object(fill_station_copy, "PSQL", ["docker", "exec", "-i", self.container, "psql"]), \
                contextlib.redirect_stdout(shown):
            fill_station_copy.main([str(self.file)])
        return shown.getvalue()

    def assert_fails(self, message):
        errors = io.StringIO()
        with contextlib.redirect_stderr(errors), self.assertRaises(SystemExit) as stopped:
            self.fill()
        self.assertEqual(1, stopped.exception.code)
        self.assertIn(message, errors.getvalue())
        self.assertEqual(["0"], self.sql("SELECT count(*) FROM station_copy"))

    def copied(self, tenant="001"):
        return self.sql(
            "SELECT station_id, station_name, latitude, longitude, rack_count, status, station_version,"
            " changed_at AT TIME ZONE 'Asia/Seoul', center_id, station_no IS NULL, station_no"
            " FROM station_copy ORDER BY station_id", tenant)

    def stock(self):
        return self.sql(
            "SELECT s.station_id, s.stock_count, s.stock_seq, s.changed_at = c.changed_at,"
            " (s.stock_count, s.stock_seq, s.changed_at) = (h.stock_count, h.stock_seq, h.changed_at)"
            " FROM station_stock s JOIN station_copy c USING (station_id) LEFT JOIN stock_history h USING (station_id)"
            " ORDER BY station_id")

    def test_copies_every_column(self):
        rows = self.write(station("103"), {**station("104", "합정역"), "stationNo": None})
        self.assertIn("대여소와 재고 2곳", self.fill())
        self.assertEqual("2026-12-01T00:00:00+09:00", CHANGED_AT)
        self.assertEqual(
            ["|".join([row["stationId"], row["stationName"], row["latitude"], row["longitude"], str(row["capacity"]),
                       "OPERATING", "1", "2026-12-01 00:00:00", row["centerId"], "f" if row["stationNo"] else "t",
                       row["stationNo"]]) for row in rows], self.copied())

    def test_same_file_twice(self):
        self.write(*(station(str(number)) for number in range(100, 140)))
        self.fill()
        first = self.copied(), self.stock()
        self.fill()
        self.assertEqual(first, (self.copied(), self.stock()))

    def test_stock_from_empty_to_four_times_racks(self):
        self.write(*(station(str(number), capacity="3") for number in range(100, 600)))
        self.fill()
        stock = [line.split("|") for line in self.stock()]
        counts = [int(count) for _, count, _, _, _ in stock]
        self.assertEqual({0, 1, 2, 3, 6, 9, 12}, set(counts))
        self.assertLess(sum(count > 3 for count in counts), 50)
        self.assertEqual({("1", "t", "t")}, {tuple(rest) for _, _, *rest in stock})

    def test_new_file_replaces_old(self):
        self.write(station("103"), station("104"))
        self.fill()
        self.write(station("103", capacity="7"))
        self.fill()
        self.assertEqual(["7"], self.sql("SELECT rack_count FROM station_copy"))
        self.assertEqual(["1|1"], self.sql("SELECT (SELECT count(*) FROM station_stock), (SELECT count(*) FROM stock_history)"))

    def test_failure_keeps_previous(self):
        self.write(station("103"), station("104"))
        self.fill()
        before = self.copied(), self.stock()
        text = self.file.read_text(encoding="utf-8")
        line = text.splitlines()[1]
        for change in (text + line + "\n", text.replace(line.split(",")[-2], "", 1)):
            self.file.write_text(change, encoding="utf-8")
            with contextlib.redirect_stderr(io.StringIO()), self.assertRaises(SystemExit):
                self.fill()
            self.assertEqual(before, (self.copied(), self.stock()))

    def test_keeps_other_stations(self):
        self.sql(f"INSERT INTO station_copy (station_id, latitude, longitude, rack_count, status, station_version)"
                 f" VALUES ('{REAL_ID}', 37.5, 127, 9, 'OPERATING', 3);"
                 f"INSERT INTO station_stock (station_id, stock_count, stock_seq, changed_at) VALUES ('{REAL_ID}', 4, 8, now())")
        self.write(station("103"))
        self.assertIn("기준정보에 없는 운영 대여소 1곳", self.fill())
        self.assertEqual(["9|3|4|8"], self.sql(
            f"SELECT rack_count, station_version, stock_count, stock_seq FROM station_copy JOIN station_stock USING (station_id)"
            f" WHERE station_id = '{REAL_ID}'"))

    def test_tenant_follows_file(self):
        self.write({**station("ST0743"), "latitude": "36.4", "longitude": "127.3"}, tenant="002")
        self.assertIn("지자체 002", self.fill())
        self.assertEqual((0, 1), (len(self.copied()), len(self.copied("002"))))

    def test_tenant_status(self):
        self.write(station("103"))
        self.assertIn("예측 갱신이 돌지 않는 상태", self.fill())
        self.sql("INSERT INTO tenant_snapshot (current_status, is_refresh_target, applied_no, applied_at, latest_change_no)"
                 " VALUES ('ACTIVE', true, 1, now(), 1)")
        shown = self.fill()
        self.assertIn("지자체 상태 ACTIVE", shown)
        self.assertNotIn("돌지 않는", shown)

    def test_rejects_other_files(self):
        self.write(station("103"))
        text = self.file.read_text(encoding="utf-8")
        line = text.splitlines()[1]
        center = line.split(",")[-2]
        for change, message in [
            (text.replace(center, ""), "담당 센터 번호 확인 필요"),
            (text.replace(center, "center-1"), "담당 센터 번호 확인 필요"),
            (text.replace(f",{center},103", ""), "담당 센터 번호 확인 필요"),
            (text.replace(line[:40], REAL_ID), "시험용 번호가 아님"),
            (text + line.replace("001-", "002-", 1) + "\n", "지자체가 하나가 아님"),
            (text.splitlines()[0] + "\n", "지자체가 하나가 아님"),
            (text.replace(",true,", ",false,"), "운영이 아닌 대여소"),
            (text.replace("stationNo", "number"), "열이 아님"),
            (text + line + "\n", "duplicate key"),
        ]:
            with self.subTest(message):
                self.file.write_text(change, encoding="utf-8")
                self.assert_fails(message)

    def test_no_connection_option(self):
        """로컬 compose 컨테이너 밖의 DB를 고를 방법이 없다."""
        self.assertEqual(["docker", "compose", "-f", str(ROOT / "local" / "compose.yaml"), "exec", "-T", "postgres", "psql"],
                         fill_station_copy.PSQL)


if __name__ == "__main__":
    unittest.main()
