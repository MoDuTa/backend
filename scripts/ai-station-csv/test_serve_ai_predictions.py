import contextlib
import http.client
import io
import json
import socket
import threading
import time
import unittest

import serve_ai_predictions

A, B, D = "001-A", "001-B", "001-D"
SEOUL, SEOUL2 = "center-1", "center-2"


def station(number, stock, center=SEOUL, capacity=20):
    return {"stationId": number, "centerId": center, "operating": True, "snapshotAt": "2027-01-08T08:28:00+09:00",
            "receivedAt": "2027-01-08T08:28:05+09:00", "capacity": capacity, "normalInventory": stock,
            "rentals": [0, 0, 0], "returns": [0, 0, 0]}


def request(base="08:30", **changes):
    return {"tenantId": "001", "requestId": "request-1", "policySeq": 101, "baseTime": f"2027-01-08T{base}:00+09:00",
            "bundleVersion": "bundle-001-01", "stations": [station(A, 3), station(B, 12)], **changes}


def standard(number, low=5, target=10, high=18):
    return {"stationId": number, "minInventory": low, "targetInventory": target, "maxInventory": high}


def truck(base="08:30", plan_type="TRUCK_TARGETS", standards=(standard(A), standard(B)), **changes):
    plan = {} if plan_type == "FULL_PLAN" else {"currentPlan": {
        "planId": "plan-0800", "validFrom": "2027-01-08T08:00:00+09:00", "validUntil": "2027-01-08T10:00:00+09:00",
        "stations": list(standards)}}
    return request(base, planType=plan_type, centers=[{"centerId": SEOUL, "operationsAvailable": True, **plan}], **changes)


class ServeAiPredictionsTest(unittest.TestCase):
    def setUp(self):
        self.http = serve_ai_predictions.Server(0)
        self.addCleanup(self.http.server_close)
        self.addCleanup(self.http.shutdown)
        threading.Thread(target=self.http.serve_forever, args=(0.01,), daemon=True).start()
        self.output = io.StringIO()
        redirected = contextlib.redirect_stdout(self.output)
        redirected.__enter__()
        self.addCleanup(redirected.__exit__, None, None, None)

    def send(self, method, path, body=None):
        connection = http.client.HTTPConnection("127.0.0.1", self.http.server_port, timeout=5)
        with contextlib.closing(connection):
            connection.request(method, path, None if body is None else json.dumps(body), {"X-Internal-Token": "secret-token"})
            response = connection.getresponse()
            return response.status, json.load(response)

    def call(self, api, body=None):
        return self.send("POST", f"/api/v2/tenants/001/{api}", body or (truck() if api == "truck" else request()))

    def rows(self, api, body=None):
        """대여소마다 그 API의 결과"""
        status, answer = self.call(api, body)
        self.assertEqual(200, status)
        return {row["stationId"]: row[api] for row in answer["stations"]}

    def settings(self, settings, expected=200):
        status, body = self.send("PUT", "/settings/001", settings)
        self.assertEqual(expected, status, body)
        return body

    def test_ready(self):
        self.assertEqual((200, {"ready": True, "missing": [], "bundleVersion": "bundle-001-01", "truckPolicy": "T"}),
                         self.send("GET", "/readyz/001"))

    def test_normal_answer_repeats_request(self):
        """요청의 값이 하나라도 다르면 형식 오류(BAD_RESPONSE)이고, 대여소는 한 번씩 담는다."""
        for api in ("forecast", "mileage", "truck"):
            sent = truck() if api == "truck" else request()
            _, body = self.call(api, sent)
            for name in ("tenantId", "requestId", "policySeq", "baseTime", "bundleVersion", "planType"):
                self.assertEqual(sent.get(name), body.get(name))
            self.assertEqual("2027-01-08T08:28:00+09:00", body["cutoff"])
            self.assertEqual([(A, SEOUL), (B, SEOUL)], [(row["stationId"], row["centerId"]) for row in body["stations"]])
            for row in body["stations"]:
                self.assertEqual({"stationId", "centerId", api}, row.keys())
                self.assertEqual((True, None, "2027-01-08T08:30:00+09:00", "2027-01-08T08:40:00+09:00"),
                                 tuple(row[api][name] for name in ("available", "reason", "validFrom", "validUntil")))

    def test_normal_values(self):
        """공통 양식의 시험 데이터 '예측-AI정상응답'의 값"""
        self.assertEqual({"30": {"rental": 2.5, "return": 1, "inventory": 1.5}, "60": {"rental": 5, "return": 2, "inventory": 0},
                          "120": {"rental": 9, "return": 4, "inventory": -2}}, self.rows("forecast")[A]["value"])
        self.assertEqual({"rentalMileage": 0, "returnMileage": 100}, self.rows("mileage")[A]["value"])
        trucks = {number: row["value"] for number, row in self.rows("truck").items()}
        self.assertEqual(("plan-0800", "DELIVERY", 8),
                         tuple(trucks[A][name] for name in ("planId", "truckAction", "truckTargetInventory")))
        self.assertEqual(("2027-01-08T08:00:00+09:00", "2027-01-08T10:00:00+09:00", 5, 10, 18), tuple(
            trucks[A][name] for name in ("planFrom", "planUntil", "minInventory", "targetInventory", "maxInventory")))
        self.assertEqual(("plan-0800", "NONE", None),
                         tuple(trucks[B][name] for name in ("planId", "truckAction", "truckTargetInventory")))

    def test_full_plan(self):
        """계획은 예측 기준 시각부터 다음 2시간 경계까지이고, 목표와 계획 번호가 같다. 번호는 날마다 다르다."""
        for base, number, until in (("10:00", "plan-20270108-1000", "12:00"), ("10:10", "plan-20270108-1010", "12:00"),
                                    ("11:50", "plan-20270108-1150", "12:00")):
            _, body = self.call("truck", truck(base, "FULL_PLAN"))
            for row in body["stations"]:
                self.assertEqual({"planId": number, "planFrom": f"2027-01-08T{base}:00+09:00",
                                  "planUntil": f"2027-01-08T{until}:00+09:00",
                                  "minInventory": 5, "targetInventory": 10, "maxInventory": 18}, row["truckPlan"])
                self.assertEqual(number, row["truck"]["value"]["planId"])
        _, body = self.call("truck", truck("22:30", "FULL_PLAN"))
        self.assertEqual("2027-01-09T00:00:00+09:00", body["stations"][0]["truckPlan"]["planUntil"])

    def test_standard_fits_small_station(self):
        """거치대 수를 넘는 재고 기준은 prediction이, 적정 재고를 넘는 배치 목표는 field-ops가 쓰지 않는다."""
        for stock, capacity, expected in ((3, 7, (5, 7, 7, "DELIVERY", 7)), (4, 4, (4, 4, 4, "NONE", None))):
            _, body = self.call("truck", truck("10:00", "FULL_PLAN", stations=[station(A, stock, capacity=capacity)]))
            row = body["stations"][0]
            self.assertEqual(expected, (*(row["truckPlan"][name] for name in ("minInventory", "targetInventory", "maxInventory")),
                                        row["truck"]["value"]["truckAction"], row["truck"]["value"]["truckTargetInventory"]))

    def test_targets_follow_current_plan(self):
        """전체 목표는 요청에 담긴 지금 계획의 재고 기준으로 정한다. 배치 목표는 최소와 적정 사이라 지금 재고보다 많다."""
        sent = truck(stations=[station(A, 1), station(B, 3), station(D, 10)],
                     standards=[standard(A, 2, 6, 15), standard(B, 2, 6, 15), standard(D, 12, 14, 18)])
        self.assertEqual({A: ("DELIVERY", 6), B: ("NONE", None), D: ("DELIVERY", 12)}, {
            number: (row["value"]["truckAction"], row["value"]["truckTargetInventory"])
            for number, row in self.rows("truck", sent).items()})

    def test_holds_what_request_cannot_decide(self):
        """재고를 모르면 모든 API가 보류하고 재고 기준도 없다. 지금 계획에 없는 대여소는 트럭만 보류한다."""
        stations = [station(A, None), station(D, 19, SEOUL2)]
        for api in ("forecast", "mileage"):
            self.assertEqual({A: "INVENTORY_UNAVAILABLE", D: None},
                             {number: row["reason"] for number, row in self.rows(api, request(stations=stations)).items()})
        rows = self.rows("truck", truck(stations=stations))
        self.assertEqual({A: "INVENTORY_UNAVAILABLE", D: "PLAN_UNAVAILABLE"}, {number: row["reason"] for number, row in rows.items()})
        self.assertEqual((False, None), (rows[D]["available"], rows[D]["value"]))
        _, body = self.call("truck", truck("10:00", "FULL_PLAN", stations=stations))
        self.assertEqual([None, 5], [row["truckPlan"] and row["truckPlan"]["minInventory"] for row in body["stations"]])

    def test_error_status_and_code(self):
        self.settings({"forecast": {"status": 503}, "mileage": {"status": 409, "code": "BUNDLE_MISMATCH"},
                       "truck": {"status": 500}, "ready": {"status": 503}})
        self.assertEqual((503, {"detail": "BUNDLE_UNAVAILABLE"}), self.call("forecast"))
        self.assertEqual((409, {"detail": "BUNDLE_MISMATCH"}), self.call("mileage"))
        self.assertEqual((500, {"detail": "INFERENCE_ERROR"}), self.call("truck"))
        self.assertEqual((503, {"ready": False, "reason": "BUNDLE_UNAVAILABLE"}), self.send("GET", "/readyz/001"))

    def test_answer_stays_until_changed(self):
        """객체 하나는 계속 쓰고, 새 설정은 앞 설정을 모두 바꾼다."""
        self.settings({"mileage": {"status": 500}, "truck": {"status": 500}})
        self.assertEqual([500, 500, 500], [self.call("mileage")[0] for _ in range(3)])
        self.settings({"truck": {"status": 503}})
        self.assertEqual((200, 503), (self.call("mileage")[0], self.call("truck")[0]))
        self.settings({})
        self.assertEqual(200, self.call("truck")[0])

    def test_answers_in_order(self):
        """배열은 요청마다 하나씩 쓰고 다 쓰면 정상이다. 읽지 못한 요청은 쓰지 않는다(TC-PRD-05-B06)."""
        self.settings({"mileage": [{"status": 500}, {}, {"status": 503}, {"status": 503}]})
        statuses = [self.call("mileage")[0]]
        self.assertEqual(422, self.call("mileage", {"tenantId": "001"})[0])
        self.assertEqual([{}, {"status": 503}, {"status": 503}], self.send("GET", "/settings/001")[1]["mileage"])
        statuses += [self.call("mileage")[0] for _ in range(4)]
        self.assertEqual([500, 200, 503, 503, 200], statuses)

    def test_delay(self):
        """늦은 답은 다른 API를 막지 않는다."""
        self.settings({"mileage": {"delay": 0.3}})
        started = time.monotonic()
        slow = threading.Thread(target=self.call, args=("mileage",))
        slow.start()
        self.call("forecast")
        self.assertLess(time.monotonic() - started, 0.3)
        slow.join()
        self.assertGreaterEqual(time.monotonic() - started, 0.3)

    def test_caller_leaves_before_answer(self):
        """prediction은 30초가 지나면 연결을 끊는다. 서버는 오류를 쏟지 않고 계속 답한다."""
        self.settings({"mileage": [{"delay": 0.2}]})
        body = json.dumps(request()).encode()
        errors = io.StringIO()
        with contextlib.redirect_stderr(errors):
            with socket.create_connection(("127.0.0.1", self.http.server_port)) as caller:
                caller.sendall(b"POST /api/v2/tenants/001/mileage HTTP/1.1\r\nContent-Length: %d\r\n\r\n" % len(body) + body)
            time.sleep(0.4)
        self.assertEqual("", errors.getvalue())
        self.assertEqual(200, self.call("mileage")[0])

    def test_hold(self):
        """보류해도 재고 기준은 남는다(F-PRD-05 E12). 대여소를 적은 사유가 '*'보다 먼저다."""
        self.settings({"truck": {"hold": {"*": "OPERATIONS_UNAVAILABLE", B: "RANGE_UNAVAILABLE"},
                                 "stations": {"*": {"truckPlan": {"minInventory": 2, "targetInventory": 6, "maxInventory": 15}}}}})
        _, body = self.call("truck", truck("10:00", "FULL_PLAN"))
        first, second = body["stations"]
        self.assertEqual({"available": False, "reason": "OPERATIONS_UNAVAILABLE", "policy": None, "version": None, "value": None,
                          "validFrom": "2027-01-08T10:00:00+09:00", "validUntil": "2027-01-08T10:10:00+09:00"}, first["truck"])
        self.assertEqual("RANGE_UNAVAILABLE", second["truck"]["reason"])
        self.settings({"mileage": {"hold": {A: ""}}})
        held, _ = self.rows("mileage").values()
        self.assertEqual((False, None, None), (held["available"], held["reason"], held["value"]))
        self.assertEqual((2, 6, 15, "plan-20270108-1000"),
                         tuple(first["truckPlan"][name] for name in ("minInventory", "targetInventory", "maxInventory", "planId")))

    def test_changes_stations(self):
        """행 빼기, 두 번 담기, 값 바꾸기(F-PRD-05 E7)"""
        stations = [station(A, 3), station(B, 12), station(D, 19)]
        self.settings({"mileage": {"stations": {
            A: {"mileage": {"value": {"rentalMileage": -1}}}, B: None, D: [{}, {"mileage": {"version": None}}]}}})
        _, body = self.call("mileage", request(stations=stations))
        self.assertEqual([A, D, D], [row["stationId"] for row in body["stations"]])
        self.settings({"mileage": {"stations": {"*": {"mileage": {"policy": "all"}}, A: {"mileage": {"policy": "one"}}}}})
        self.assertEqual(["one", "all"], [row["policy"] for row in self.rows("mileage").values()])
        self.assertEqual({"rentalMileage": -1, "returnMileage": 100}, body["stations"][0]["mileage"]["value"])
        self.assertIn("version", body["stations"][1]["mileage"])
        self.assertNotIn("version", body["stations"][2]["mileage"])

    def test_changes_body(self):
        """본문의 일부를 바꾸거나 빼서 형식이 틀린 응답을 만든다. 준비 상태와 오류 본문도 같다."""
        self.settings({"forecast": {"body": {"policySeq": "x", "stations": None}},
                       "ready": {"status": 503, "body": {"reason": None, "missing": ["mileage"], "bundleVersion": "bundle-001-01"}}})
        _, body = self.call("forecast")
        self.assertEqual("x", body["policySeq"])
        self.assertNotIn("stations", body)
        self.assertEqual((503, {"ready": False, "missing": ["mileage"], "bundleVersion": "bundle-001-01"}),
                         self.send("GET", "/readyz/001"))

    def test_reports_stations_not_in_request(self):
        self.settings({"mileage": {"hold": {"001-X": "CLOSED"}, "stations": {"*": {}, A: {}}}})
        self.call("mileage")
        self.assertIn("요청에 없는 대여소의 설정 ['001-X']", self.output.getvalue())

    def test_rejects_wrong_settings(self):
        """받은 설정은 그대로 두고, 오타가 정상 응답으로 나가지 않게 한다."""
        self.settings({"truck": {"status": 500}})
        for wrong in ([], {"trucks": {}}, {"truck": 500}, {"truck": {"state": 500}}, {"truck": {"status": "500"}},
                      {"truck": {"delay": -1}}, {"truck": {"delay": True}}, {"truck": {"code": "TIMEOUT"}},
                      {"truck": {"status": 500, "hold": {A: "CLOSED"}}}, {"truck": {"hold": [A]}}, {"truck": {"hold": {A: None}}},
                      {"truck": {"stations": {A: 1}}}, {"truck": {"stations": {"*": None}}}, {"truck": {"stations": {"*": [{}]}}},
                      {"ready": {"hold": {A: "CLOSED"}}}, {"truck": [{}, {"state": 500}]}):
            with self.subTest(wrong):
                self.settings(wrong, expected=400)
        self.assertEqual(500, self.call("truck")[0])

    def test_shows_requests(self):
        """받은 순서와 횟수, 본문을 보여 주고 토큰은 남기지 않는다."""
        self.send("GET", "/readyz/001")
        self.settings({"truck": [{"status": 500}]})
        sent = truck()
        self.call("truck", sent)
        self.call("truck", sent)
        self.call("mileage", request("08:40"))
        _, shown = self.send("GET", "/requests/001")
        self.assertEqual([{"api": "ready", "baseTime": None, "count": 1},
                          {"api": "truck", "baseTime": "2027-01-08T08:30:00+09:00", "count": 2},
                          {"api": "mileage", "baseTime": "2027-01-08T08:40:00+09:00", "count": 1}], shown["counts"])
        self.assertEqual(["ready", "truck", "truck", "mileage"], [each["api"] for each in shown["requests"]])
        self.assertEqual([None, sent, sent], [each["body"] for each in shown["requests"][:3]])
        self.assertNotIn("secret-token", json.dumps(shown) + self.output.getvalue())
        _, trucks = self.send("GET", "/requests/001?api=truck")
        self.assertEqual(["truck", "truck"], [each["api"] for each in trucks["requests"]])
        self.send("DELETE", "/requests/001")
        self.assertEqual({"counts": [], "requests": []}, self.send("GET", "/requests/001")[1])

    def test_records_unreadable_requests(self):
        """읽지 못한 요청도 남겨야 부르지 않은 것과 구별된다."""
        self.assertEqual(422, self.call("mileage", {"baseTime": "2027-01-08T08:30:00+09:00"})[0])
        self.assertEqual(400, self.call("mileage", "x")[0])
        _, shown = self.send("GET", "/requests/001")
        self.assertEqual([{"api": "mileage", "baseTime": "2027-01-08T08:30:00+09:00", "count": 1},
                          {"api": "mileage", "baseTime": None, "count": 1}], shown["counts"])

    def test_unreadable_requests_do_not_hide_others(self):
        """기준 시각이 글자가 아닌 요청은 null로 세고 본문은 그대로 보여 준다. 정상 요청의 횟수도 볼 수 있다."""
        sent = [request(), *(request(baseTime=wrong) for wrong in (["x"], {"a": 1}, 5)), request()]
        self.assertEqual([200, 422, 422, 422, 200], [self.call("mileage", body)[0] for body in sent])
        status, shown = self.send("GET", "/requests/001")
        self.assertEqual(200, status)
        self.assertEqual([{"api": "mileage", "baseTime": "2027-01-08T08:30:00+09:00", "count": 2},
                          {"api": "mileage", "baseTime": None, "count": 3}], shown["counts"])
        self.assertEqual(sent, [each["body"] for each in shown["requests"]])

    def test_rejects_wrong_station_number(self):
        """대여소 번호를 읽지 못해도 답하고, 정해 둔 답을 쓰지 않는다."""
        self.settings({"truck": [{"status": 500}]})
        for plan_type in ("FULL_PLAN", "TRUCK_TARGETS"):
            self.assertEqual(422, self.call("truck", truck(plan_type=plan_type, stations=[station(["x"], 3)]))[0])
        self.assertEqual(500, self.call("truck")[0])

    def test_tenants_are_separate(self):
        self.settings({"ready": {"status": 503}})
        self.assertEqual("bundle-002-01", self.send("GET", "/readyz/002")[1]["bundleVersion"])
        self.assertEqual(1, len(self.send("GET", "/requests/002")[1]["requests"]))
        self.assertEqual([], self.send("GET", "/requests/001")[1]["requests"])

    def test_only_this_computer_and_known_paths(self):
        self.assertEqual("127.0.0.1", self.http.server_address[0])
        for method, path in (("GET", "/readyz/1"), ("POST", "/api/v2/tenants/001/other"), ("PUT", "/requests/001"),
                             ("DELETE", "/settings/001")):
            self.assertEqual(404, self.send(method, path, {} if method != "GET" else None)[0])

    def test_stops_when_port_is_used(self):
        errors = io.StringIO()
        with contextlib.redirect_stderr(errors), self.assertRaises(SystemExit) as stopped:
            serve_ai_predictions.main(["--port", str(self.http.server_port)])
        self.assertEqual(1, stopped.exception.code)
        self.assertIn("이미 서버가 떠 있음", errors.getvalue())


if __name__ == "__main__":
    unittest.main()
