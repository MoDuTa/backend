"""AI 서버의 준비 상태 조회와 예측 API(Prediction API 명세서 3.3)를 정해 둔 값으로 대신 답하는 로컬 서버."""
import argparse
import json
import re
import threading
import time
from collections import Counter
from datetime import datetime, timedelta, timezone
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlsplit

from serve_operation_status import require_unused

KOREA = timezone(timedelta(hours=9))
PORT = 8000
# 공통 양식의 시험 데이터 '예측-AI정상응답'의 값. 구간(분)마다 대여량과 반납량
FORECAST = {"30": (2.5, 1), "60": (5, 2), "120": (9, 4)}
RENTAL_MILEAGE, RETURN_MILEAGE = 0, 100
MIN, TARGET, MAX = 5, 10, 18
TRUCK_TARGET = 8
VERSIONS = {"forecast": "fc-2026-12-10", "mileage": "ml-2026-12-10", "truck": "tr-2026-12-10"}
APIS = ("ready", *VERSIONS)
# 설정에 code가 없을 때 쓰는 오류 코드
CODES = {400: "INVALID_REQUEST", 401: "UNAUTHORIZED", 403: "FORBIDDEN", 404: "UNKNOWN_TENANT", 409: "OUT_OF_ORDER",
         422: "INVALID_REQUEST", 500: "INFERENCE_ERROR", 503: "BUNDLE_UNAVAILABLE"}

CALL = re.compile(r"/api/v2/tenants/(\d{3})/(forecast|mileage|truck)")
READY = re.compile(r"/readyz/(\d{3})")
CONTROL = re.compile(r"/(settings|requests)/(\d{3})")


class Invalid(ValueError):
    """답할 수 없는 요청이나 설정"""


def merge(target, patch):
    """JSON 병합 패치(RFC 7396). null은 그 항목을 뺀다."""
    if not isinstance(patch, dict):
        return patch
    merged = dict(target) if isinstance(target, dict) else {}
    for key, value in patch.items():
        if value is None:
            merged.pop(key, None)
        else:
            merged[key] = merge(merged.get(key), value)
    return merged


def check_answer(api, answer):
    """오타가 조용히 정상 응답이 되지 않도록 모르는 항목과 함께 쓸 수 없는 항목을 거절한다."""
    if not isinstance(answer, dict):
        raise Invalid(f"{api}의 답은 객체여야 함: {answer}")
    allowed = {"status", "code", "delay", "body"} | ({"hold", "stations"} if api != "ready" else set())
    if unknown := answer.keys() - allowed:
        raise Invalid(f"{api}에 쓸 수 없는 항목: {sorted(unknown)}. 쓸 수 있는 항목: {sorted(allowed)}")
    status, delay = answer.get("status", 200), answer.get("delay", 0)
    if type(status) is not int or not 200 <= status <= 599:
        raise Invalid(f"{api}.status는 200~599의 정수여야 함: {status}")
    if type(delay) not in (int, float) or not 0 <= delay <= 600:
        raise Invalid(f"{api}.delay는 0~600초여야 함: {delay}")
    if not isinstance(answer.get("code", ""), str):
        raise Invalid(f"{api}.code는 문자열이어야 함: {answer['code']}")
    if status == 200 and "code" in answer:
        raise Invalid(f"{api}.code는 status가 200이 아닐 때만 씀")
    if status != 200 and answer.keys() & {"hold", "stations"}:
        raise Invalid(f"{api}.hold와 stations는 status가 200일 때만 씀")
    for name in ("body", "hold", "stations"):
        if not isinstance(answer.get(name, {}), dict):
            raise Invalid(f"{api}.{name}은 객체여야 함: {answer[name]}")
    for station, reason in answer.get("hold", {}).items():
        if not isinstance(reason, str):
            raise Invalid(f"{api}.hold의 사유는 문자열이어야 함: {station} {reason}")
    for station, patch in answer.get("stations", {}).items():
        rows = patch if isinstance(patch, list) and station != "*" else [patch]
        if not (patch is None and station != "*" or all(isinstance(row, dict) for row in rows)):
            raise Invalid(f"{api}.stations의 값은 객체, 객체의 배열, null 가운데 하나여야 함(*는 객체만): {station}")


def check_settings(settings):
    if not isinstance(settings, dict):
        raise Invalid("설정은 객체여야 함")
    if unknown := settings.keys() - set(APIS):
        raise Invalid(f"모르는 API: {sorted(unknown)}. 쓸 수 있는 API: {list(APIS)}")
    for api, answers in settings.items():
        for answer in answers if isinstance(answers, list) else [answers]:
            check_answer(api, answer)
    return settings


def plan_until(base):
    """다음 2시간 경계. 짝수 시 정각이면 2시간 뒤다."""
    hour = base.replace(minute=0, second=0, microsecond=0)
    return hour + timedelta(hours=2 - hour.hour % 2)


def result(api, station, plan):
    """대여소 하나의 정상 결과. 결과를 정할 값이 요청에 없으면 명세처럼 보류한다."""
    stock = station["normalInventory"]
    if stock is None:
        return held("INVENTORY_UNAVAILABLE")
    if api == "forecast":
        value = {minutes: {"rental": rental, "return": giveback, "inventory": stock - rental + giveback}
                 for minutes, (rental, giveback) in FORECAST.items()}
    elif api == "mileage":
        value = {"rentalMileage": RENTAL_MILEAGE, "returnMileage": RETURN_MILEAGE}
    else:
        if plan is None:
            return held("PLAN_UNAVAILABLE")
        short = stock < plan["minInventory"]
        # 최소보다 적으면 배치해도 모자라고, field-ops는 적정을 넘는 배치 목표를 쓰지 않는다
        value = {**plan, "interventionPercent": 50 if short else 0, "truckAction": "DELIVERY" if short else "NONE",
                 "truckTargetInventory": max(plan["minInventory"], min(TRUCK_TARGET, plan["targetInventory"])) if short else None}
    return {"available": True, "reason": None, "policy": f"local-{api}", "version": VERSIONS[api], "value": value}


def held(reason):
    return {"available": False, "reason": reason, "policy": None, "version": None, "value": None}


def full_plan(base, station):
    """전체 계획의 재고 기준. 재고를 모르면 계산할 수 없어 없다."""
    if station["normalInventory"] is None:
        return None
    capacity = station["capacity"]
    # 같은 번호가 다음 날 다시 쓰이면 prediction이 저장하지 못하므로 날짜를 넣는다(pk_relocation_plan)
    return {"planId": f"plan-{base:%Y%m%d-%H%M}", "planFrom": base.isoformat(), "planUntil": plan_until(base).isoformat(),
            # 거치대 수를 넘는 기준은 prediction이 버린다
            "minInventory": min(MIN, capacity), "targetInventory": min(TARGET, capacity), "maxInventory": min(MAX, capacity)}


def current_plans(request):
    """전체 목표 요청에 담긴 지금 계획을 대여소마다 나눈다."""
    plans = {}
    for center in request["centers"]:
        if current := center.get("currentPlan"):
            period = {"planId": current["planId"], "planFrom": current["validFrom"], "planUntil": current["validUntil"]}
            for row in current["stations"]:
                plans[row["stationId"]] = {**period, **{name: row[name] for name in row if name != "stationId"}}
    return plans


def normal(api, request):
    """예측 API의 정상 본문"""
    base = datetime.fromisoformat(request["baseTime"]).astimezone(KOREA)
    is_full = api == "truck" and request["planType"] == "FULL_PLAN"
    plans = current_plans(request) if api == "truck" and not is_full else {}
    echoed = ("tenantId", "requestId", "policySeq", "baseTime", "bundleVersion", *(("planType",) if api == "truck" else ()))
    rows = []
    for station in request["stations"]:
        plan = full_plan(base, station) if is_full else plans.get(station["stationId"])
        rows.append({"stationId": station["stationId"], "centerId": station["centerId"], **({"truckPlan": plan} if is_full else {}),
                     api: {**result(api, station, plan), "validFrom": base.isoformat(),
                           "validUntil": (base + timedelta(minutes=10)).isoformat()}})
    return {**{name: request[name] for name in echoed}, "cutoff": (base - timedelta(minutes=2)).isoformat(), "stations": rows}


def change_stations(api, rows, answer):
    """대여소마다 보류와 바꿀 값을 적용한다. '*'는 모든 대여소이고 대여소를 적은 것이 나중이다."""
    holds, patches = answer.get("hold", {}), answer.get("stations", {})
    changed = []
    for row in rows:
        number = row["stationId"]
        reason = holds.get(number, holds.get("*"))
        if reason is not None:
            row = {**row, api: {**row[api], **held(reason or None)}}
        row = merge(row, patches.get("*", {}))
        patch = patches.get(number, {})
        changed += [merge(row, each) for each in ([] if patch is None else patch if isinstance(patch, list) else [patch])]
    return changed


class Tenant:
    """지자체 하나의 설정과 받은 요청"""

    def __init__(self):
        self.lock = threading.Lock()
        self.settings = {}
        self.requests = []

    def replace(self, settings):
        with self.lock:
            self.settings = settings

    def record(self, api, body):
        with self.lock:
            self.requests.append({"api": api, "receivedAt": now(), "body": body})

    def take(self, api):
        """이번에 쓸 답을 꺼낸다. 배열은 요청마다 하나씩 쓰고, 다 쓰면 정상으로 답한다."""
        with self.lock:
            answers = self.settings.get(api, {})
            if not isinstance(answers, list):
                return answers
            return answers.pop(0) if answers else {}


class Handler(BaseHTTPRequestHandler):
    def do_GET(self):
        url = urlsplit(self.path)
        if matched := READY.fullmatch(url.path):
            self.answer_ready(matched[1])
        elif matched := CONTROL.fullmatch(url.path):
            tenant = self.server.tenant(matched[2])
            with tenant.lock:
                body = tenant.settings if matched[1] == "settings" else summary(tenant.requests, parse_qs(url.query))
                # 잠근 채로 글자로 바꿔야 보내는 사이에 바뀌지 않는다
                text = json.dumps(body, ensure_ascii=False)
            self.reply(200, text)
        else:
            self.reply_json(404, {"detail": "NOT_FOUND"})

    def do_PUT(self):
        matched = CONTROL.fullmatch(self.path)
        if not matched or matched[1] != "settings":
            self.reply_json(404, {"detail": "NOT_FOUND"})
            return
        try:
            settings = check_settings(json.loads(self.read_text()))
        except ValueError as error:
            self.reply_json(400, {"detail": str(error)})
            return
        text = json.dumps(settings, ensure_ascii=False)
        self.server.tenant(matched[2]).replace(settings)
        self.reply(200, text)

    def do_DELETE(self):
        matched = CONTROL.fullmatch(self.path)
        if not matched or matched[1] != "requests":
            self.reply_json(404, {"detail": "NOT_FOUND"})
            return
        tenant = self.server.tenant(matched[2])
        with tenant.lock:
            tenant.requests.clear()
        self.reply_json(200, {})

    def do_POST(self):
        matched = CALL.fullmatch(self.path)
        if not matched:
            self.reply_json(404, {"detail": "NOT_FOUND"})
            return
        number, api = matched.groups()
        tenant = self.server.tenant(number)
        text = self.read_text()
        try:
            request = json.loads(text)
        except ValueError:
            request = text
        # 읽지 못한 요청도 남겨야 부르지 않은 것과 구별된다
        tenant.record(api, request)
        try:
            body = normal(api, request)
            asked = {"*", *(station["stationId"] for station in request["stations"])}
        except (ValueError, LookupError, TypeError, AttributeError) as error:
            print(f"{now()} {number} {api} 요청을 읽지 못함: {error!r}", flush=True)
            self.reply_json(422 if isinstance(request, dict) else 400, {"detail": "INVALID_REQUEST"})
            return
        answer = tenant.take(api)
        status = answer.get("status", 200)
        # 대여소 번호를 잘못 적은 설정이 조용히 정상 응답이 되지 않게 한다
        unused = sorted((answer.get("hold", {}).keys() | answer.get("stations", {}).keys()) - asked)
        note = f" · 요청에 없는 대여소의 설정 {unused}" if unused else ""
        if status == 200:
            body["stations"] = change_stations(api, body["stations"], answer)
        else:
            body = {"detail": answer.get("code", CODES.get(status, "ERROR"))}
        self.answer(number, api, f"{request['baseTime']} 대여소 {len(request['stations'])}곳{note}", answer, status, body)

    def answer_ready(self, number):
        tenant = self.server.tenant(number)
        tenant.record("ready", None)
        answer = tenant.take("ready")
        status = answer.get("status", 200)
        if status == 200:
            body = {"ready": True, "missing": [], "bundleVersion": f"bundle-{number}-01", "truckPolicy": "T"}
        else:
            body = {"ready": False, "reason": answer.get("code", CODES.get(status, "ERROR"))}
        self.answer(number, "ready", "", answer, status, body)

    def answer(self, number, api, about, answer, status, body):
        delay = answer.get("delay", 0)
        print(f"{now()} {number} {api} {about} → {status}{f' ({delay}초 뒤)' if delay else ''}", flush=True)
        time.sleep(delay)
        try:
            self.reply_json(status, merge(body, answer.get("body", {})))
        except ConnectionError:
            print(f"{now()} {number} {api} 답하기 전에 상대가 연결을 끊음", flush=True)

    def read_text(self):
        return self.rfile.read(int(self.headers.get("Content-Length", 0))).decode("utf-8", errors="replace")

    def reply_json(self, status, body):
        self.reply(status, json.dumps(body, ensure_ascii=False))

    def reply(self, status, text):
        content = text.encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(content)))
        self.end_headers()
        self.wfile.write(content)

    def log_message(self, format, *args):
        """받은 요청은 answer에서 한 줄로 보여 준다."""


class Server(ThreadingHTTPServer):
    def __init__(self, port):
        # 이 PC 안에서만 받는다
        super().__init__(("127.0.0.1", port), Handler)
        self.tenants = {}
        self.lock = threading.Lock()

    def tenant(self, number):
        with self.lock:
            return self.tenants.setdefault(number, Tenant())


def base_time(body):
    """받은 횟수를 셀 기준 시각. 형식이 틀린 요청도 남기므로 글자가 아니면 없는 것으로 본다."""
    base = body.get("baseTime") if isinstance(body, dict) else None
    return base if isinstance(base, str) else None


def summary(requests, query):
    """API와 예측 기준 시각마다 받은 횟수와, 받은 순서대로의 본문. 토큰이 든 헤더는 남기지 않는다."""
    found = [each for each in requests if each["api"] == query.get("api", [each["api"]])[0]]
    counts = Counter((each["api"], base_time(each["body"])) for each in found)
    return {"counts": [{"api": api, "baseTime": base, "count": count} for (api, base), count in counts.items()],
            "requests": found}


def now():
    return datetime.now(KOREA).isoformat(timespec="milliseconds")


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--port", type=int, default=PORT)
    args = parser.parse_args(argv)
    try:
        require_unused(args.port)
        http = Server(args.port)
    except (OSError, ValueError) as error:
        parser.exit(1, f"AI 대역 서버를 띄우지 못함: {error}\n")
    print(f"MODUTA_AI_BASE_URL=http://127.0.0.1:{http.server_port}", flush=True)
    try:
        http.serve_forever()
    except KeyboardInterrupt:
        pass


if __name__ == "__main__":
    main()
