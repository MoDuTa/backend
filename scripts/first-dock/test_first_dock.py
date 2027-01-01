import contextlib
import io
import json
import re
import threading
import time
import unittest
import urllib.parse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from unittest import mock

import first_dock

TENANT = "001"
STATION = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001"
ENVIRONMENT = {"MODUTA_ROOT_LOGIN_ID": "root-login", "MODUTA_ROOT_PASSWORD": "root-Secret!1",
               "MODUTA_DRIVER_LOGIN_ID": "drv_001_0001", "MODUTA_DRIVER_PASSWORD": "driver-Secret!1"}


def bike(number):
    return f"{TENANT}-{number:06d}"


def device(number, location="STATION", lock="LOCKED"):
    return {"bikeNo": bike(number), "locationType": location, "lockState": lock,
            "stationId": STATION if location == "STATION" else None}


class FakeGateway:
    """명세의 응답만 흉내 낸다. 스캔 결과는 scripted에 자전거마다 순서대로 넣고, 없으면 rental처럼 미배치만 받는다."""

    def __init__(self, devices, page_size=200):
        self.devices = devices
        self.page_size = page_size
        self.docked = set()
        self.scripted = {}
        self.stored = {}
        self.scans = []
        self.logins = []
        self.requests = 0
        self.active = False
        self.restored = False
        self.start_errors = []
        self.end_errors = []
        self.login_error = None
        self.driver = {"roleCode": "DRIVER", "sessionType": "NORMAL", "tenantId": TENANT}
        self.expired = set()
        self.on_scan = lambda number: None
        gateway = self

        class Handler(BaseHTTPRequestHandler):
            def handle_request(self):
                gateway.requests += 1
                length = int(self.headers.get("Content-Length") or 0)
                body = json.loads(self.rfile.read(length)) if length else None
                status, answer = gateway.answer(self, urllib.parse.urlsplit(self.path), body)
                if status is None:
                    self.close_connection = True
                    return
                data = json.dumps(answer).encode()
                self.send_response(status)
                if status == 302:
                    self.send_header("Location", "/api/elsewhere")
                self.send_header("Content-Length", str(len(data)))
                self.end_headers()
                self.wfile.write(data)

            do_GET = do_POST = handle_request

            def log_message(self, *_):
                pass

        self.http = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        self.url = f"http://127.0.0.1:{self.http.server_port}/api"
        threading.Thread(target=self.http.serve_forever, args=(0.01,), daemon=True).start()

    def close(self):
        self.http.shutdown()
        self.http.server_close()

    @staticmethod
    def error(status, code):
        return status, {"code": code, "message": "안내", "requestId": "request-1"}

    def answer(self, request, url, body):
        path = url.path.removeprefix("/api")
        if path.startswith("/account/logins/"):
            return self.login(path.rsplit("/", 1)[1], body, request.headers.get("CloudFront-Viewer-Address"))
        token = (request.headers.get("Authorization") or "").removeprefix("Bearer ")
        if path == "/ops/simulator/devices":
            return self.list_devices(token, dict(urllib.parse.parse_qsl(url.query)))
        if token in self.expired:
            return self.error(401, "GWY_TOKEN_EXPIRED")
        if not token.startswith("driver-token-") or request.headers.get("X-Tenant-ID") != TENANT:
            return self.error(403, "GWY_FORBIDDEN")
        return {"/driver/field-ops/sessions/start": self.start, "/driver/field-ops/scans/dock": self.scan,
                "/driver/field-ops/sessions/end": self.end}[path](body)

    def login(self, kind, body, address):
        self.logins.append(kind)
        # Gateway는 접속한 IP와 포트를 모르면 로그인 횟수를 셀 수 없어 거절한다
        if not re.fullmatch(r"[0-9.]+:[0-9]+", address or ""):
            return self.error(503, "GWY_LIMIT_UNAVAILABLE")
        if self.login_error:
            return self.error(*self.login_error)
        name = "ROOT" if kind == "admin" else "DRIVER"
        if body != {"loginId": ENVIRONMENT[f"MODUTA_{name}_LOGIN_ID"], "password": ENVIRONMENT[f"MODUTA_{name}_PASSWORD"]}:
            return self.error(401, "ACC_LOGIN_FAILED")
        account = {"roleCode": "ROOT", "sessionType": "NORMAL", "tenantId": None} if kind == "admin" else self.driver
        prefix = "root-token" if kind == "admin" else f"driver-token-{len(self.logins)}"
        return 200, {"data": {"accessToken": prefix, "refreshToken": "refresh-token", **account}}

    def list_devices(self, token, query):
        if token != "root-token" or query["tenantId"] != TENANT or query["size"] != "200":
            return self.error(403, "GWY_FORBIDDEN")
        start = int(query.get("cursor", 0))
        end = start + self.page_size
        return 200, {"data": self.devices[start:end],
                     "page": {"nextCursor": str(end) if end < len(self.devices) else None, "size": 200}}

    def start(self, _):
        error = self.start_errors.pop(0) if self.start_errors else None
        if error and error[0] < 500:
            return self.error(*error)
        restored, self.active = self.active, True
        # 5xx는 서비스가 처리했지만 응답이 오지 못한 경우로 흉내 낸다
        if error:
            return self.error(*error)
        return 200 if restored else 201, {"data": {"sessionId": "session-1", "isRestored": restored}}

    def scan(self, body):
        self.scans.append(body)
        self.on_scan(len(self.scans))
        number, key = body["bikeNo"], body["scanId"]
        if body["scanType"] != "FIRST_DOCK" or body["stationId"] != STATION or "visitId" in body:
            return self.error(400, "FOP_INVALID_INPUT")
        answer = self.scripted[number].pop(0) if self.scripted.get(number) else None
        if answer is None:
            if key not in self.stored:
                self.stored[key] = ("FAILED", "STATE_MISMATCH") if number in self.docked else ("CONFIRMED", None)
                self.docked.add(number)
            answer = self.stored[key]
        if isinstance(answer[0], int):
            return self.error(*answer)
        return (None, None) if answer[0] == "NO_RESPONSE" else (200, {"data": {"status": answer[0], "failCode": answer[1]}})

    def end(self, body):
        if body != {"sessionId": "session-1"}:
            return self.error(404, "FOP_SESSION_NOT_FOUND")
        if self.end_errors:
            return self.error(*self.end_errors.pop(0))
        self.active = False
        return 200, {"data": {"sessionId": "session-1", "status": "ENDED"}}


class FirstDockTest(unittest.TestCase):
    def setUp(self):
        for name, value in (("REQUEST_INTERVAL", 0), ("RECHECK_WAIT", 0), ("RECHECK_ROUNDS", 3)):
            patcher = mock.patch.object(first_dock, name, value)
            patcher.start()
            self.addCleanup(patcher.stop)

    def gateway(self, devices, **options):
        gateway = FakeGateway(devices, **options)
        self.addCleanup(gateway.close)
        return gateway

    def run_script(self, gateway, *arguments, environment=None):
        """끝난 값과 출력. 비밀번호와 토큰이 출력에 없는지는 실행할 때마다 확인한다."""
        output = io.StringIO()
        with mock.patch.dict("os.environ", ENVIRONMENT if environment is None else environment, clear=True), \
                contextlib.redirect_stdout(output), contextlib.redirect_stderr(output):
            code = first_dock.main([TENANT, "--url", gateway.url, *arguments])
        text = output.getvalue()
        for hidden in (ENVIRONMENT["MODUTA_ROOT_PASSWORD"], ENVIRONMENT["MODUTA_DRIVER_PASSWORD"],
                       "root-token", "driver-token", "refresh-token"):
            self.assertNotIn(hidden, text)
        return code, text

    def scanned(self, gateway):
        return [scan["bikeNo"] for scan in gateway.scans]

    def test_scans_every_locked_bike_at_station_and_ends_session(self):
        """목록을 끝까지 읽고, 대여소에 놓이지 않았거나 열려 있는 자전거는 보내지 않는다."""
        gateway = self.gateway([device(1), device(2, "WAREHOUSE"), device(3, lock="OPEN"), device(4), device(5)],
                               page_size=2)
        code, text = self.run_script(gateway)
        self.assertEqual(0, code, text)
        self.assertEqual([bike(1), bike(4), bike(5)], self.scanned(gateway))
        self.assertEqual(3, len({scan["scanId"] for scan in gateway.scans}))
        self.assertIn("대상 3대: 성공 3, 실패 0, 확인 필요 0", text)
        self.assertFalse(gateway.active)

    def test_max_limits_targets_from_first_bike(self):
        """멈춘 뒤 같은 대수로 다시 실행해도 대상이 늘지 않는다."""
        gateway = self.gateway([device(number) for number in range(1, 6)])
        gateway.docked = {bike(1)}
        code, text = self.run_script(gateway, "--max", "2")
        self.assertEqual(1, code)
        self.assertEqual([bike(1), bike(2)], self.scanned(gateway))
        self.assertIn("5대 중 2대", text)
        self.assertIn(f"확인 필요 {bike(1)} STATE_MISMATCH", text)

    def test_rejected_bike_is_reported_and_next_bike_continues(self):
        """200으로 온 FAILED와 그 자전거만의 4xx는 실패로 세고 계속한다."""
        gateway = self.gateway([device(1), device(2), device(3)])
        gateway.scripted = {bike(1): [("FAILED", "STATION_NOT_OPERATING")], bike(2): [(409, "FOP_OTHER_VISIT_WORKING")]}
        code, text = self.run_script(gateway)
        self.assertEqual(1, code)
        self.assertIn("대상 3대: 성공 1, 실패 2, 확인 필요 0", text)
        self.assertIn(f"실패 {bike(1)} STATION_NOT_OPERATING", text)
        self.assertIn(f"실패 {bike(2)} FOP_OTHER_VISIT_WORKING", text)
        self.assertFalse(gateway.active)

    def test_unknown_result_is_rechecked_with_same_scan(self):
        """PROCESSING, 504, 끊긴 연결은 같은 본문으로 다시 보내 결과를 받는다."""
        for unknown in (("PROCESSING", None), (504, "GWY_UPSTREAM_TIMEOUT"), ("NO_RESPONSE", None)):
            with self.subTest(unknown[0]):
                gateway = self.gateway([device(1), device(2)])
                gateway.scripted = {bike(1): [unknown, unknown]}
                code, text = self.run_script(gateway)
                self.assertEqual(0, code, text)
                self.assertEqual([bike(1), bike(2), bike(1), bike(1)], self.scanned(gateway))
                self.assertEqual(1, len({json.dumps(scan) for scan in gateway.scans if scan["bikeNo"] == bike(1)}))

    def test_result_never_known_needs_check(self):
        gateway = self.gateway([device(1), device(2)])
        gateway.scripted = {bike(1): [("PROCESSING", None)] * 10}
        gateway.end_errors = [(409, "FOP_SCAN_PENDING")] * 10
        code, text = self.run_script(gateway)
        self.assertEqual(1, code)
        self.assertIn("성공 1, 실패 0, 확인 필요 1", text)
        self.assertIn(f"확인 필요 {bike(1)} 결과를 받지 못함", text)
        self.assertIn("업무를 종료하지 못함", text)
        self.assertIn("FOP_SCAN_PENDING", text)

    def test_scan_left_by_previous_run_is_sent_again(self):
        """앞 실행의 스캔이 처리 중인 자전거가 많아도 장애로 보지 않는다."""
        gateway = self.gateway([device(number) for number in range(1, 9)])
        gateway.scripted = {bike(number): [(409, "FOP_BIKE_SCAN_PENDING")] for number in range(1, 8)}
        code, text = self.run_script(gateway)
        self.assertEqual(0, code, text)
        self.assertIn("대상 8대: 성공 8", text)

    def test_stops_sending_when_no_bike_gets_result(self):
        """다섯 대를 이어서 모르면 남은 자전거는 보내지 않는다. 이미 보낸 것은 다시 확인한다."""
        gateway = self.gateway([device(number) for number in range(1, 9)])
        gateway.scripted = {bike(number): [("PROCESSING", None)] for number in range(1, 9)}
        code, text = self.run_script(gateway)
        self.assertEqual(1, code)
        self.assertEqual({bike(number) for number in range(1, 6)}, set(self.scanned(gateway)))
        self.assertIn("멈춤: 5대를 이어서", text)
        self.assertIn("대상 8대: 성공 5, 실패 0, 확인 필요 0, 보내지 않음 3", text)
        self.assertFalse(gateway.active)

    def test_last_bikes_without_result_are_not_a_stop(self):
        """보낼 자전거가 남지 않았으면 다시 실행하라고 하지 않는다."""
        gateway = self.gateway([device(number) for number in range(1, 6)])
        gateway.scripted = {bike(number): [("PROCESSING", None)] for number in range(1, 6)}
        code, text = self.run_script(gateway)
        self.assertEqual(0, code, text)
        self.assertNotIn("멈춤", text)

    def test_interrupt_after_scan_was_sent_needs_check(self):
        """서버에 닿은 스캔은 결과를 모르는 것으로 남기고, 업무는 종료한다."""
        gateway = self.gateway([device(1), device(2)])
        real_call = first_dock.Api.call

        def interrupt_after_scan(api, method, path, *arguments, **options):
            answer = real_call(api, method, path, *arguments, **options)
            if path.endswith("/scans/dock"):
                raise KeyboardInterrupt
            return answer

        with mock.patch.object(first_dock.Api, "call", interrupt_after_scan):
            code, text = self.run_script(gateway)
        self.assertEqual(1, code)
        self.assertIn("대상 2대: 성공 0, 실패 0, 확인 필요 1, 보내지 않음 1", text)
        self.assertFalse(gateway.active)

    def test_interrupted_run_ends_session_and_next_run_finishes(self):
        gateway = self.gateway([device(1), device(2), device(3)])
        real_scan = first_dock.FirstDock.scan

        def interrupt_second(dock, number):
            if number == bike(2):
                raise KeyboardInterrupt
            return real_scan(dock, number)

        with mock.patch.object(first_dock.FirstDock, "scan", interrupt_second):
            code, text = self.run_script(gateway)
        self.assertEqual(1, code)
        self.assertIn("멈춤: 사용자가 멈춤", text)
        self.assertIn("대상 3대: 성공 1, 실패 0, 확인 필요 1, 보내지 않음 1", text)
        self.assertFalse(gateway.active)
        code, text = self.run_script(gateway)
        self.assertEqual(1, code)
        self.assertIn("대상 3대: 성공 2, 실패 0, 확인 필요 1", text)
        self.assertEqual({bike(1), bike(2), bike(3)}, gateway.docked)

    def test_active_session_is_taken_over_and_ended(self):
        gateway = self.gateway([device(1)])
        gateway.active = True
        code, text = self.run_script(gateway)
        self.assertEqual(0, code, text)
        self.assertIn("업무 이어받음", text)
        self.assertFalse(gateway.active)

    def test_waits_for_pending_scan_before_ending_session(self):
        gateway = self.gateway([device(1)])
        gateway.end_errors = [(409, "FOP_SCAN_PENDING"), (504, "GWY_UPSTREAM_TIMEOUT")]
        code, text = self.run_script(gateway)
        self.assertEqual(0, code, text)
        self.assertFalse(gateway.active)

    def test_rejected_start_shows_code_and_condition(self):
        for code_name, hint in (("FOP_DEPARTURE_TIME_NOT_CONFIGURED", "API-FOP-42"),
                                ("FOP_BEFORE_DEPARTURE_TIME", "API-FOP-42"),
                                ("FOP_TENANT_NOT_OPERATING", "준비나 활성"),
                                ("FOP_CENTER_NOT_ASSIGNED", "소속 센터")):
            with self.subTest(code_name):
                gateway = self.gateway([device(1)])
                gateway.start_errors = [(409, code_name)]
                code, text = self.run_script(gateway)
                self.assertEqual(1, code)
                self.assertIn(code_name, text)
                self.assertIn(hint, text)
                self.assertEqual([], gateway.scans)

    def test_start_without_response_is_sent_again(self):
        """응답만 유실됐으면 이미 시작된 업무를 돌려받는다."""
        gateway = self.gateway([device(1)])
        gateway.start_errors = [(504, "GWY_UPSTREAM_TIMEOUT")]
        code, text = self.run_script(gateway)
        self.assertEqual(0, code, text)
        self.assertFalse(gateway.active)

    def test_start_never_known_tells_session_may_be_open(self):
        for cause in ("no response", "interrupt"):
            with self.subTest(cause):
                gateway = self.gateway([device(1)])
                gateway.start_errors = [(504, "GWY_UPSTREAM_TIMEOUT")] * 10
                sleeping = mock.patch.object(first_dock.time, "sleep", side_effect=KeyboardInterrupt) \
                    if cause == "interrupt" else contextlib.nullcontext()
                with sleeping, mock.patch.object(first_dock.Api, "wait", lambda api: None):
                    code, text = self.run_script(gateway)
                self.assertEqual(1, code)
                self.assertIn("업무가 시작됐을 수 있음", text)
                self.assertEqual([], gateway.scans)

    def test_rejection_common_to_all_bikes_stops_scanning(self):
        """업무가 끝났거나 WAF가 막으면 다음 자전거도 똑같이 거절된다. 마지막 응답을 보여 준다."""
        for status, code_name in ((409, "FOP_SESSION_NOT_ACTIVE"), (403, None), (429, "GWY_RATE_LIMITED")):
            with self.subTest(code_name):
                gateway = self.gateway([device(1), device(2), device(3)])
                gateway.scripted = {bike(2): [(status, code_name)]}
                code, text = self.run_script(gateway)
                self.assertEqual(1, code)
                self.assertEqual([bike(1), bike(2)], self.scanned(gateway))
                self.assertIn(f"확인 필요 {bike(2)} 결과를 받지 못함(마지막 응답: POST /driver/field-ops/scans/dock → {status}", text)
                self.assertIn("보내지 않음 1", text)
                self.assertFalse(gateway.active)

    def test_session_not_ended_is_reported(self):
        for errors in ([(409, "FOP_VISIT_NOT_COMPLETED")], [(504, "GWY_UPSTREAM_TIMEOUT")] * 10):
            with self.subTest(errors[0][1]):
                gateway = self.gateway([device(1)])
                gateway.end_errors = errors
                code, text = self.run_script(gateway)
                self.assertEqual(1, code)
                self.assertIn("성공 1, 실패 0, 확인 필요 0", text)
                self.assertIn(f"업무를 종료하지 못함: POST /driver/field-ops/sessions/end → {errors[0][0]}"
                              if len(errors) == 1 else "업무를 종료하지 못함", text)

    def test_login_rejected_after_expiry_stops(self):
        gateway = self.gateway([device(1), device(2)])

        def expire_and_stop_account(number):
            gateway.expired.add("driver-token-2")
            gateway.login_error = (403, "ACC_ACCOUNT_STOPPED")

        gateway.on_scan = expire_and_stop_account
        code, text = self.run_script(gateway)
        self.assertEqual(1, code)
        self.assertIn("ACC_ACCOUNT_STOPPED", text)
        self.assertEqual([bike(1)], self.scanned(gateway))

    def test_local_password_does_not_go_to_proxy(self):
        gateway = self.gateway([device(1)])
        proxy = self.gateway([])
        environment = ENVIRONMENT | {"http_proxy": proxy.url.removesuffix("/api")}
        code, text = self.run_script(gateway, environment=environment)
        self.assertEqual(0, code, text)
        self.assertEqual(0, proxy.requests)

    def test_viewer_address_is_sent_only_to_this_computer(self):
        """배포에서는 CloudFront가 붙인다. 스크립트가 꾸며 보내지 않는다."""
        self.assertIn("CloudFront-Viewer-Address", first_dock.Api("http://localhost:8080/api").headers)
        self.assertNotIn("CloudFront-Viewer-Address", first_dock.Api("https://example.com/api").headers)

    def test_expired_token_logs_in_again(self):
        """만료된 요청은 서비스에 닿지 않았으므로 같은 스캔을 새 토큰으로 보낸다."""
        gateway = self.gateway([device(1), device(2)])
        gateway.on_scan = lambda number: gateway.expired.add("driver-token-2") if number == 1 else None
        code, text = self.run_script(gateway)
        self.assertEqual(0, code, text)
        self.assertEqual(["admin", "driver", "driver"], gateway.logins)

    def test_session_taken_by_other_login_is_not_taken_back(self):
        gateway = self.gateway([device(1), device(2), device(3)])
        gateway.scripted = {bike(2): [(401, "GWY_SESSION_ENDED")]}
        code, text = self.run_script(gateway)
        self.assertEqual(1, code)
        self.assertEqual(["admin", "driver"], gateway.logins)
        self.assertEqual([bike(1), bike(2)], self.scanned(gateway))
        self.assertIn("GWY_SESSION_ENDED", text)
        self.assertIn("보내지 않음 1", text)

    def test_wrong_account_is_stopped_before_work(self):
        for change in ({"tenantId": "002"}, {"sessionType": "FIRST_CHANGE_RESTRICTED"}, {"roleCode": "CITIZEN"}):
            with self.subTest(change):
                gateway = self.gateway([device(1)])
                gateway.driver |= change
                code, _ = self.run_script(gateway)
                self.assertEqual(1, code)
                self.assertFalse(gateway.active)

    def test_login_failure_does_not_show_password(self):
        gateway = self.gateway([device(1)])
        code, text = self.run_script(gateway, environment=ENVIRONMENT | {"MODUTA_ROOT_PASSWORD": "typed-Wrong!1"})
        self.assertEqual(1, code)
        self.assertIn("ACC_LOGIN_FAILED", text)
        self.assertNotIn("typed-Wrong!1", text)

    def test_missing_environment_variable_is_named(self):
        gateway = self.gateway([device(1)])
        environment = {name: value for name, value in ENVIRONMENT.items() if name != "MODUTA_DRIVER_PASSWORD"}
        code, text = self.run_script(gateway, environment=environment)
        self.assertEqual(1, code)
        self.assertIn("MODUTA_DRIVER_PASSWORD", text)
        self.assertEqual([], gateway.logins)

    def test_no_target_does_not_start_session(self):
        gateway = self.gateway([device(1, "WAREHOUSE")])
        code, text = self.run_script(gateway)
        self.assertEqual(1, code)
        self.assertEqual(["admin"], gateway.logins)
        self.assertIn("API-SIM-03", text)

    def test_redirect_is_not_followed(self):
        gateway = self.gateway([device(1)])
        gateway.start_errors = [(302, "MOVED")]
        code, text = self.run_script(gateway)
        self.assertEqual(1, code)
        self.assertIn("302", text)

    def test_requests_are_spaced(self):
        gateway = self.gateway([device(1), device(2)])
        started = time.monotonic()
        with mock.patch.object(first_dock, "REQUEST_INTERVAL", 0.05):
            self.run_script(gateway)
        self.assertGreaterEqual(time.monotonic() - started, 0.05 * (gateway.requests - 1))

    def test_password_goes_only_to_https_or_this_computer(self):
        for url in ("http://example.com/api", "ftp://localhost/api", "example.com/api"):
            with self.subTest(url), self.assertRaises(SystemExit), contextlib.redirect_stderr(io.StringIO()):
                first_dock.main([TENANT, "--url", url])


if __name__ == "__main__":
    unittest.main()
