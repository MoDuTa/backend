"""시험용 대여소 기준정보 CSV로 field-ops의 운행 현황(API-FOP-40)을 대신 답하는 로컬 서버."""
import argparse
import csv
import io
import json
import re
import socket
import threading
from datetime import datetime, timedelta, timezone
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

from fill_station_copy import read_tenant

LOCAL_SETTINGS = Path(__file__).resolve().parents[2] / "local" / "local.yaml"
KOREA = timezone(timedelta(hours=9))
# 가정한 값. 차량마다 15대를 싣는다(API-FOP-40의 freeCapacity). 확정된 계획과 남은 작업은 없다
TRUCKS = 3
NORMAL_LOAD = 6
# prediction은 받은 시각을 DB 시계로 적고, 현황 시각이 그보다 늦으면 버린다. DB 시계가 PC보다 늦어도 쓰도록 앞당긴다
STATUS_AGE = timedelta(minutes=1)


def local_port(tenant):
    """로컬 포트를 적는 곳은 local.yaml 하나다(디렉터리 설계 7.2)."""
    found = re.search(rf"^\s+field-ops\.region-{tenant}: (\d+)$", LOCAL_SETTINGS.read_text(encoding="utf-8"), re.MULTILINE)
    if not found:
        raise ValueError(f"local.yaml에 field-ops.region-{tenant}의 포트가 없음")
    return int(found[1])


def require_unused(port):
    """맥은 모든 주소로 연 field-ops와 127.0.0.1로 여는 이 서버를 함께 허용할 수 있어, 포트를 열기 전에 연결해 본다."""
    try:
        socket.create_connection(("localhost", port), timeout=1).close()
    except OSError:
        return
    raise ValueError(f"localhost:{port}에 이미 서버가 떠 있음. 로컬 field-ops나 먼저 띄운 이 서버를 끄고 다시 실행")


def operation_status(tenant, stations_by_center, status_at):
    return {"data": {"tenantId": tenant, "centers": [{
        "centerId": center,
        "statusAt": status_at.isoformat(timespec="seconds"),
        "planVersion": 0,
        "workingTruckCount": TRUCKS,
        "manualRecoveryTruckCount": 0,
        "normalLoad": NORMAL_LOAD,
        "brokenLoad": 0,
        "freeCapacity": TRUCKS * 15 - NORMAL_LOAD,
        "stations": [{"stationId": station, "remainingDeployQty": 0, "remainingCollectQty": 0, "isWorking": False,
                      "isArrivalProtected": False, "nextEtaAt": None} for station in stations],
    } for center, stations in stations_by_center.items()]}}


def server(path):
    text = path.read_bytes().decode("utf-8")
    tenant = read_tenant(text)
    stations_by_center = {}
    for row in csv.DictReader(io.StringIO(text, newline="")):
        stations_by_center.setdefault(row["centerId"], []).append(row["stationId"])

    class Handler(BaseHTTPRequestHandler):
        def do_GET(self):
            if self.path != "/internal/field-ops/operation-status":
                self.send_error(404)
                return
            # 현황 시각은 부를 때마다 새로 만든다. 10분(안)이 지난 현황은 prediction이 쓰지 않는다(R-PRD-05)
            body = json.dumps(operation_status(tenant, stations_by_center, datetime.now(KOREA) - STATUS_AGE)).encode()
            self.send_response(200)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)

    port = local_port(tenant)
    require_unused(port)
    return tenant, ThreadingHTTPServer(("127.0.0.1", port), Handler)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("files", type=Path, nargs="+", help="fill_station_copy.py로 넣은 CSV")
    args = parser.parse_args(argv)
    servers = []
    for path in args.files:
        try:
            tenant, http = server(path)
        except (OSError, ValueError) as error:
            parser.exit(1, f"{path.name}의 운행 현황을 띄우지 못함: {error}\n")
        print(f"지자체 {tenant} · http://127.0.0.1:{http.server_port}/internal/field-ops/operation-status", flush=True)
        servers.append(http)
    threads = [threading.Thread(target=http.serve_forever, daemon=True) for http in servers]
    for thread in threads:
        thread.start()
    try:
        for thread in threads:
            thread.join()
    except KeyboardInterrupt:
        pass


if __name__ == "__main__":
    main()
