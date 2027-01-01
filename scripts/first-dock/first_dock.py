"""대여소에 놓인 가상 자전거의 첫 거치 스캔을 배송기사 계정으로 반복해 부른다(Simulator D-SIM-13, F-SIM-02 P1)."""
import argparse
import http.client
import json
import os
import re
import sys
import time
import urllib.error
import urllib.request
import uuid
from datetime import datetime, timedelta, timezone
from urllib.parse import urlencode, urlsplit

KOREA = timezone(timedelta(hours=9))
LOCAL_URL = "http://localhost:8080/api"
# 앞 요청을 보낸 때부터 다음 요청까지의 간격. 1초에 5건을 넘지 않는다. AWS WAF의 제안값은 IP당 1분 600건이다
REQUEST_INTERVAL = 0.2
# Gateway는 10초 안에 답한다. 그보다 길게 기다려야 504를 받을 수 있다
REQUEST_TIMEOUT = 20
# field-ops는 15초가 지난 '처리 중' 스캔을 30초마다 다시 확인한다(F-FOP-11). 그 결과가 나올 때까지 기다린다
RECHECK_WAIT = 10
RECHECK_ROUNDS = 6
# 이만큼 이어서 결과를 모르면 rental이나 field-ops의 장애로 보고 새로 보내지 않는다
UNKNOWN_LIMIT = 5

CHECK = {"STATE_MISMATCH": "이미 대기이거나 대여 중 등 미배치가 아님"}
FAILURES = {
    "INSPECTION": "점검 중인 자전거",
    "STATION_NOT_OPERATING": "운영하지 않는 대여소이거나 rental의 대여소 사본에 없음",
    "STATION_OTHER_TENANT": "다른 지자체의 대여소",
    "DEVICE_UNLINKED": "rental의 사본에 단말 공개키가 없음",
    "BIKE_NOT_REGISTERED": "rental의 사본에 없는 자전거",
    "NOT_TASK_BIKE": "이 지자체의 자전거가 아님",
    "CONFLICT": "같은 자전거의 다른 요청과 겹침. 다시 실행",
    "FOP_INVALID_INPUT": "트럭에 실린 자전거이거나 입력 형식이 틀림",
    "FOP_BROKEN_BIKE_NOT_DEPLOYABLE": "고장으로 트럭에 실린 자전거",
    "FOP_OTHER_VISIT_WORKING": "이 계정이 다른 대여소에서 작업 중임. 스크립트 전용 계정인지 확인",
}
STOPS = {
    "ACC_LOGIN_FAILED": "로그인 ID와 비밀번호의 환경 변수를 확인",
    "ACC_DRIVER_STOP_IN_PROGRESS": "중지 처리 중인 배송기사 계정",
    "ACC_ACCOUNT_STOPPED": "사용 중지된 계정",
    "ACC_TENANT_TERMINATED": "운영이 끝난 지자체의 계정",
    "ACC_TEMP_PASSWORD_EXPIRED": "임시 비밀번호를 다시 발급받고 최초 변경을 마친 뒤 실행",
    "FOP_TENANT_NOT_OPERATING": "지자체가 준비나 활성 상태인지 확인(FieldOps D-FOP-28)",
    "FOP_CENTER_NOT_ASSIGNED": "배송기사 계정에 소속 센터를 배정(API-FOP-06)",
    "FOP_DEPARTURE_TIME_NOT_CONFIGURED": "재배치 출발 시간을 1개 이상 저장(API-FOP-42)",
    "FOP_BEFORE_DEPARTURE_TIME": "당일 가장 이른 재배치 출발 시간이 아직 멂. 지금보다 이른 시각을 저장(API-FOP-42, D-FOP-37)",
    "FOP_DRIVER_LOCKED": "배송기사 계정이 사용 중이고 잠기지 않았는지 확인",
    "FOP_DRIVER_NOT_FOUND": "field-ops의 기사 사본에 없는 계정. 계정을 만든 지 얼마 안 됐으면 잠시 뒤 다시 실행",
    "FOP_SESSION_NOT_ACTIVE": "도중에 업무가 종료됨. 지자체 상태를 확인하고 다시 실행",
    "FOP_VISIT_NOT_COMPLETED": "이 계정에 작업 중인 방문이 있음. 기사 앱에서 작업을 완료한 뒤 종료",
    "FOP_SCAN_PENDING": "처리 중인 스캔이 남음. 잠시 뒤 다시 실행하면 이어받아 종료함",
    "GWY_SESSION_ENDED": "같은 계정으로 다른 곳에서 로그인했거나 계정이 중지됨",
    "GWY_RATE_LIMITED": "로그인은 계정마다 1분에 5번까지. 1분 뒤 다시 실행",
    "GWY_TENANT_MISMATCH": "지자체 번호가 배송기사 계정의 소속과 다름",
    "GWY_TENANT_NOT_FOUND": "Gateway의 지역 경로 설정에 없는 지자체 번호",
    "GWY_TENANT_REMOVED": "철거한 지자체",
}


class Rejected(Exception):
    """서버가 거절해 결과가 정해진 요청. 본문과 토큰은 담지 않는다."""

    def __init__(self, request, status, code, request_id=None):
        self.code = code
        hint = STOPS.get(code)
        super().__init__(f"{request} → {status} {code or '오류 코드 없음'}" + (f": {hint}" if hint else "")
                         + (f" (requestId {request_id})" if request_id else ""))


class Unknown(Exception):
    """응답이 없거나 5xx라 서버가 처리했는지 모르는 요청."""


class Stop(Exception):
    """더 진행할 수 없는 준비 상태."""


class NoRedirect(urllib.request.HTTPRedirectHandler):
    """다른 주소로 토큰을 보내지 않는다."""

    def redirect_request(self, *_):
        return None


class Api:
    def __init__(self, url):
        self.url = url.rstrip("/")
        self.headers = {"Content-Type": "application/json", "User-Agent": "moduta-first-dock"}
        direct = []
        # http는 이 PC에만 보낸다. http_proxy가 설정돼 있어도 비밀번호를 평문으로 프록시에 넘기지 않는다
        if urlsplit(url).scheme == "http":
            direct = [urllib.request.ProxyHandler({})]
            # 로컬에는 CloudFront가 없다. Gateway는 이 주소로 로그인 횟수를 세고, 없으면 503이다(Gateway D-GWY-16)
            self.headers["CloudFront-Viewer-Address"] = "127.0.0.1:1"
        self.opener = urllib.request.build_opener(NoRedirect, *direct)
        self.sent_at = None

    def wait(self):
        if self.sent_at is not None:
            time.sleep(max(0.0, self.sent_at + REQUEST_INTERVAL - time.monotonic()))
        self.sent_at = time.monotonic()

    def call(self, method, path, token=None, tenant=None, body=None):
        """성공 응답 전체를 돌려준다. 오류에는 경로와 오류 코드만 담고 보낸 값은 담지 않는다."""
        self.wait()
        headers = dict(self.headers)
        if token:
            headers["Authorization"] = f"Bearer {token}"
        if tenant:
            headers["X-Tenant-ID"] = tenant
        data = None if body is None else json.dumps(body).encode()
        request = urllib.request.Request(self.url + path, data=data, headers=headers, method=method)
        name = f"{method} {path.split('?')[0]}"
        try:
            with self.opener.open(request, timeout=REQUEST_TIMEOUT) as response:
                return json.load(response)
        except urllib.error.HTTPError as error:
            with error:
                code, request_id = error_body(error)
            if error.code >= 500:
                raise Unknown(f"{name} → {error.code} {code or '오류 코드 없음'}") from None
            raise Rejected(name, error.code, code, request_id) from None
        except (OSError, http.client.HTTPException, ValueError) as error:
            raise Unknown(f"{name} → 응답 없음({type(error).__name__})") from None


def error_body(error):
    try:
        body = json.load(error)
        return body.get("code"), body.get("requestId")
    except (OSError, http.client.HTTPException, ValueError, AttributeError):
        return None, None


def login(api, kind, login_id, password, role, tenant=None):
    data = api.call("POST", f"/account/logins/{kind}", body={"loginId": login_id, "password": password})["data"]
    if data["roleCode"] != role:
        raise Stop(f"{role} 계정이 아님(역할 {data['roleCode']})")
    if data["sessionType"] != "NORMAL":
        raise Stop(f"{role} 계정의 세션이 {data['sessionType']}. 임시 비밀번호의 최초 변경과 계정 상태를 확인")
    if tenant and data["tenantId"] != tenant:
        raise Stop(f"배송기사 계정의 소속이 {data['tenantId']}. 지자체 {tenant}의 계정이 필요함")
    return data["accessToken"]


def find_targets(api, root_token, tenant):
    """대여소에 놓였고 잠겨 있는 자전거와 그 대여소. 자전거 번호순이다(API-SIM-07)."""
    targets, cursor = [], None
    while True:
        query = {"tenantId": tenant, "size": 200} | ({"cursor": cursor} if cursor else {})
        page = api.call("GET", "/ops/simulator/devices?" + urlencode(query), token=root_token)
        targets += [(device["bikeNo"], device["stationId"]) for device in page["data"]
                    if device["locationType"] == "STATION" and device["lockState"] == "LOCKED" and device["stationId"]]
        cursor = page["page"]["nextCursor"]
        if not cursor:
            return targets


class FirstDock:
    """한 지자체의 업무 시작, 거치 스캔, 업무 종료. 결과를 모르는 스캔은 pending에 남긴다."""

    def __init__(self, api, tenant, driver_login):
        self.api = api
        self.tenant = tenant
        self.driver_login = driver_login
        self.token = driver_login()
        self.session_id = None
        self.confirmed = 0
        self.failed = []
        self.check = []
        self.pending = {}
        self.last_answer = {}
        self.stopped = None

    def call(self, path, body):
        """토큰이 만료됐을 때만 다시 로그인한다. 다른 곳의 로그인으로 끊긴 세션은 되찾지 않는다."""
        try:
            return self.api.call("POST", path, self.token, self.tenant, body)["data"]
        except Rejected as error:
            if error.code != "GWY_TOKEN_EXPIRED":
                raise
        self.token = self.driver_login()
        return self.api.call("POST", path, self.token, self.tenant, body)["data"]

    def call_until_known(self, path, body, waiting=None):
        """결과를 모르거나 waiting으로 거절되면 기다렸다 다시 보낸다. 업무 시작과 종료는 여러 번 보내도 결과가 같다."""
        for left in reversed(range(RECHECK_ROUNDS)):
            try:
                return self.call(path, body)
            except (Rejected, Unknown) as error:
                if not left or isinstance(error, Rejected) and error.code != waiting:
                    raise
                print(f"{RECHECK_WAIT}초 뒤 다시 시도: {error}", flush=True)
            time.sleep(RECHECK_WAIT)

    def start(self):
        """이미 업무 중이면 그 세션을 돌려받는다(API-FOP-20)."""
        session = self.call_until_known("/driver/field-ops/sessions/start", {})
        self.session_id = session["sessionId"]
        print(f"업무 {'이어받음' if session['isRestored'] else '시작'}", flush=True)

    def scan_all(self, targets):
        unknown = 0
        for number, (bike, station) in enumerate(targets, 1):
            self.pending[bike] = {
                "scanId": str(uuid.uuid4()), "scanType": "FIRST_DOCK", "bikeNo": bike, "stationId": station,
                "scannedAt": datetime.now(KOREA).isoformat(timespec="milliseconds")}
            unknown = 0 if self.scan(bike) else unknown + 1
            if number % 50 == 0:
                print(f"{number}/{len(targets)}대 보냄", flush=True)
            if unknown == UNKNOWN_LIMIT and number < len(targets):
                self.stopped = f"{UNKNOWN_LIMIT}대를 이어서 결과를 받지 못함. rental과 field-ops를 확인하고 다시 실행"
                break
        for _ in range(RECHECK_ROUNDS):
            if not self.pending:
                break
            print(f"결과를 모르는 {len(self.pending)}대를 {RECHECK_WAIT}초 뒤 다시 확인", flush=True)
            time.sleep(RECHECK_WAIT)
            for bike in list(self.pending):
                self.scan(bike)

    def scan(self, bike):
        """같은 scanId로 다시 보내면 저장된 결과를 받는다(API-FOP-27). 서버가 답하지 못했으면 False."""
        try:
            result = self.call("/driver/field-ops/scans/dock", self.pending[bike])
        except Unknown as error:
            self.last_answer[bike] = str(error)
            return False
        except Rejected as error:
            self.last_answer[bike] = str(error)
            code = error.code or ""
            # 앞 실행이나 다른 기사의 스캔이 처리 중이다. field-ops가 정리하면 받아 준다
            if code == "FOP_BIKE_SCAN_PENDING":
                return True
            # 다음 자전거도 똑같이 거절될 오류는 한 대의 실패가 아니다
            if not code.startswith("FOP_") or code in ("FOP_SESSION_NOT_ACTIVE", "FOP_ACCESS_DENIED"):
                raise
            self.failed.append((bike, code))
        else:
            if result["status"] == "PROCESSING":
                self.last_answer[bike] = "PROCESSING"
                return False
            if result["status"] == "CONFIRMED":
                self.confirmed += 1
            elif result["failCode"] in CHECK:
                self.check.append((bike, result["failCode"]))
            else:
                self.failed.append((bike, result["failCode"]))
        del self.pending[bike]
        return True

    def end(self):
        """처리 중인 스캔이 남아 거절되면 field-ops가 정리할 때까지 기다린다(API-FOP-21)."""
        self.call_until_known("/driver/field-ops/sessions/end", {"sessionId": self.session_id}, "FOP_SCAN_PENDING")
        print("업무 종료", flush=True)

    def run(self, targets):
        """스캔이 중간에 멈춰도 업무는 종료한다. 모두 성공하고 업무를 종료했으면 True."""
        try:
            self.start()
        except (Unknown, KeyboardInterrupt) as error:
            raise Stop(f"{str(error) or '사용자가 멈춤'}. 업무가 시작됐을 수 있음. 다시 실행하면 이어받아 종료함") from None
        try:
            self.scan_all(targets)
        except (Rejected, Stop, Unknown) as error:
            self.stopped = str(error)
        except KeyboardInterrupt:
            self.stopped = "사용자가 멈춤"
        ended = False
        try:
            self.end()
            ended = True
        except (Rejected, Stop, Unknown) as error:
            print(f"업무를 종료하지 못함: {error}")
        except KeyboardInterrupt:
            print("업무를 종료하지 않고 멈춤. 다시 실행하면 이어받아 종료함")
        self.report(len(targets))
        return ended and self.confirmed == len(targets)

    def report(self, total):
        check = [(bike, f"{code} {CHECK[code]}") for bike, code in self.check]
        check += [(bike, f"결과를 받지 못함(마지막 응답: {self.last_answer.get(bike, '없음')})") for bike in self.pending]
        failed = [(bike, f"{code} {FAILURES.get(code, '')}".rstrip()) for bike, code in self.failed]
        unsent = total - self.confirmed - len(self.failed) - len(check)
        if self.stopped:
            print(f"멈춤: {self.stopped}")
        print(f"대상 {total}대: 성공 {self.confirmed}, 실패 {len(self.failed)}, 확인 필요 {len(check)}"
              + (f", 보내지 않음 {unsent}" if unsent else ""))
        for title, rows in (("실패", failed), ("확인 필요", check)):
            for bike, reason in rows:
                print(f"  {title} {bike} {reason}")


def secret(name):
    value = os.environ.get(name)
    if not value:
        raise Stop(f"환경 변수 {name}이 없음")
    return value


def safe_url(value):
    """비밀번호를 보내므로 이 PC가 아니면 https만 받는다."""
    url = urlsplit(value)
    if url.scheme != "https" and not (url.scheme == "http" and url.hostname in ("localhost", "127.0.0.1", "::1")):
        raise argparse.ArgumentTypeError("https 주소여야 함. http는 localhost만 됨")
    return value


def tenant_id(value):
    if not re.fullmatch(r"[0-9]{3}", value):
        raise argparse.ArgumentTypeError("지자체 번호는 숫자 3자리")
    return value


def count(value):
    if not value.isdecimal() or int(value) < 1:
        raise argparse.ArgumentTypeError("1 이상의 정수여야 함")
    return int(value)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("tenant", type=tenant_id, help="지자체 번호. 예: 001")
    parser.add_argument("--url", type=safe_url, default=LOCAL_URL, help="Gateway 주소. /api까지 적는다(기본 %(default)s)")
    parser.add_argument("--max", type=count, help="번호순으로 앞에서부터 스캔할 최대 대수. 없으면 전체")
    args = parser.parse_args(argv)
    try:
        root = secret("MODUTA_ROOT_LOGIN_ID"), secret("MODUTA_ROOT_PASSWORD")
        driver = secret("MODUTA_DRIVER_LOGIN_ID"), secret("MODUTA_DRIVER_PASSWORD")
        api = Api(args.url)
        found = find_targets(api, login(api, "admin", *root, "ROOT"), args.tenant)
        targets = found[:args.max]
        print(f"지자체 {args.tenant} · 대여소에 놓이고 잠긴 자전거 {len(found)}대 중 {len(targets)}대", flush=True)
        if not targets:
            raise Stop("스캔할 자전거가 없음. 먼저 자전거를 대여소에 놓음(API-SIM-03·04)")
        dock = FirstDock(api, args.tenant, lambda: login(api, "driver", *driver, "DRIVER", args.tenant))
        return 0 if dock.run(targets) else 1
    except (Rejected, Stop, Unknown) as error:
        print(f"멈춤: {error}", file=sys.stderr)
        return 1
    except KeyboardInterrupt:
        print("멈춤: 사용자가 멈춤", file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
