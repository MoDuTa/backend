import contextlib
import io
import json
import socket
import tempfile
import threading
import unittest
import urllib.error
import urllib.request
from datetime import datetime, timedelta, timezone
from pathlib import Path
from unittest import mock

import serve_operation_status
from make_station_csv import build, to_csv

PATH = "/internal/field-ops/operation-status"


def station(number):
    return dict(source=number, name="망원역, \"2번\" 출구", latitude="37.5549507", longitude="126.9108352", capacity="15",
                stationNo=number)


class ServeOperationStatusTest(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.file = Path(temporary.name) / "stations.csv"
        self.rows, _ = build("001", [station("103"), station("104")])
        self.file.write_bytes(to_csv(self.rows))

    def serve(self):
        """시험에서는 비어 있는 포트를 쓴다."""
        with mock.patch.object(serve_operation_status, "local_port", return_value=0):
            _, http = serve_operation_status.server(self.file)
        self.addCleanup(http.server_close)
        self.addCleanup(http.shutdown)
        threading.Thread(target=http.serve_forever, daemon=True).start()
        return http

    def get(self, http, path=PATH):
        with contextlib.redirect_stderr(io.StringIO()), \
                urllib.request.urlopen(f"http://127.0.0.1:{http.server_port}{path}") as response:
            return json.load(response)["data"]

    def test_answers_every_station_of_center(self):
        """API-FOP-40의 필드를 모두 담고, 센터와 대여소는 파일과 같다."""
        data = self.get(self.serve())
        center, = data["centers"]
        stations = center.pop("stations")
        center.pop("statusAt")
        self.assertEqual("001", data["tenantId"])
        self.assertEqual({"centerId": self.rows[0]["centerId"], "planVersion": 0, "workingTruckCount": 3,
                          "manualRecoveryTruckCount": 0, "normalLoad": 6, "brokenLoad": 0, "freeCapacity": 39}, center)
        self.assertEqual([{"stationId": row["stationId"], "remainingDeployQty": 0, "remainingCollectQty": 0,
                           "isWorking": False, "isArrivalProtected": False, "nextEtaAt": None} for row in self.rows], stations)

    def test_status_time_is_made_for_each_call(self):
        """띄운 시각으로 굳으면 10분(안) 뒤부터 '현황 없음'이 되고, 받은 시각보다 늦어도 쓰지 않는다(R-PRD-05).

        받은 시각은 DB 시계라 PC보다 몇 초 늦을 수 있으므로 부른 시각보다 1분 앞선다.
        """
        http = self.serve()
        start = datetime(2027, 1, 7, 9, 7, 30, 900_000, tzinfo=timezone(timedelta(hours=9)))
        for minutes, expected in ((0, "2027-01-07T09:06:30+09:00"), (10, "2027-01-07T09:16:30+09:00")):
            with mock.patch.object(serve_operation_status, "datetime") as clock:
                clock.now.return_value = start + timedelta(minutes=minutes)
                self.assertEqual(expected, self.get(http)["centers"][0]["statusAt"])

    def test_only_this_computer_and_path(self):
        http = self.serve()
        self.assertEqual("127.0.0.1", http.server_address[0])
        with self.assertRaises(urllib.error.HTTPError) as failed:
            self.get(http, "/internal/field-ops/other")
        failed.exception.close()
        self.assertEqual(404, failed.exception.code)

    def test_port_follows_local_settings(self):
        self.assertEqual((8341, 8342), tuple(map(serve_operation_status.local_port, ("001", "002"))))
        with self.assertRaisesRegex(ValueError, "field-ops.region-003"):
            serve_operation_status.local_port("003")

    def test_stops_when_port_is_used(self):
        """로컬 field-ops가 떠 있으면 조용히 넘어가지 않는다."""
        errors = io.StringIO()
        with mock.patch.object(serve_operation_status, "local_port", return_value=self.serve().server_port), \
                contextlib.redirect_stderr(errors), self.assertRaises(SystemExit) as stopped:
            serve_operation_status.main([str(self.file)])
        self.assertEqual(1, stopped.exception.code)
        self.assertIn("운행 현황을 띄우지 못함", errors.getvalue())

    def test_stops_when_all_addresses_are_used(self):
        """field-ops처럼 모든 주소로 연 서버가 있으면, 맥처럼 포트를 함께 열 수 있어도 멈춘다."""
        field_ops = socket.create_server(("", 0))
        self.addCleanup(field_ops.close)
        port = field_ops.getsockname()[1]
        errors = io.StringIO()
        with mock.patch.object(serve_operation_status, "local_port", return_value=port), \
                mock.patch.object(serve_operation_status, "ThreadingHTTPServer") as opened, \
                contextlib.redirect_stderr(errors), self.assertRaises(SystemExit) as stopped:
            serve_operation_status.main([str(self.file)])
        self.assertEqual(1, stopped.exception.code)
        self.assertIn(f"localhost:{port}에 이미 서버가 떠 있음", errors.getvalue())
        opened.assert_not_called()

    def test_rejects_other_files(self):
        self.file.write_text(self.file.read_text(encoding="utf-8").replace("-00000000-0000-7", "-0193d4e7-1da0-7"), encoding="utf-8")
        errors = io.StringIO()
        with contextlib.redirect_stderr(errors), self.assertRaises(SystemExit):
            serve_operation_status.main([str(self.file)])
        self.assertIn("시험용 번호가 아님", errors.getvalue())


if __name__ == "__main__":
    unittest.main()
