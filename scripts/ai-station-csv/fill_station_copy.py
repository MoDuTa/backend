"""시험용 대여소 기준정보 CSV로 로컬 prediction의 대여소 사본과 재고를 채운다. 로컬 DB와 Kafka에만 쓴다."""
import argparse
import csv
import io
import re
import subprocess
from pathlib import Path

from make_station_csv import COLUMNS

# DB와 Kafka의 주소를 받지 않는다. local/compose.yaml의 컨테이너 안에서만 돌려 다른 곳에는 닿지 않는다
COMPOSE_EXEC = ["docker", "compose", "-f", str(Path(__file__).resolve().parents[2] / "local" / "compose.yaml"),
                "exec", "-T"]
PSQL = [*COMPOSE_EXEC, "postgres", "psql"]
KAFKA_SHELL = [*COMPOSE_EXEC, "kafka", "sh", "-c"]
# make_station_csv.py가 만든 시험용 번호. 실제 번호는 시각 자리가 0이 아니다
TEST_ID = re.compile(r"(\d{3})-00000000-0000-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}")
CENTER_ID = re.compile(r"[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}")

# 시험용 행을 지우고 다시 넣어 몇 번을 돌려도 결과가 같다. 다른 번호의 행은 건드리지 않는다.
# 재고는 번호로 정한다. 256곳 가운데 12곳꼴로 거치대 수의 2·3·4배, 나머지는 0~거치대 수다.
# 바뀐 시각이 입력을 모으는 시각보다 앞서야 요청에 담긴다(F-PRD-05 3단계)
FILL = """
BEGIN;
CREATE TEMP TABLE seed ("stationId" text, "stationName" text, latitude numeric, longitude numeric, capacity integer,
    operating boolean, "changedAt" timestamptz, "centerId" text, "stationNo" text) ON COMMIT DROP;
COPY seed FROM STDIN WITH (FORMAT csv, HEADER);
{csv}\\.
DELETE FROM station_copy WHERE station_id LIKE '{test_ids}';
DELETE FROM station_stock WHERE station_id LIKE '{test_ids}';
DELETE FROM stock_history WHERE station_id LIKE '{test_ids}';
INSERT INTO station_copy (station_id, station_name, latitude, longitude, rack_count, status, station_version,
    changed_at, center_id, station_no)
SELECT "stationId", "stationName", latitude, longitude, capacity, 'OPERATING', 1, "changedAt", "centerId", "stationNo"
FROM seed;
INSERT INTO station_stock (station_id, stock_count, stock_seq, changed_at)
SELECT "stationId", CASE WHEN pick < 12 THEN capacity * (2 + pick % 3)
    ELSE ('x' || right("stationId", 7))::bit(28)::integer % (capacity + 1) END, 1, "changedAt"
FROM (SELECT *, ('x' || substring("stationId" FROM 32 FOR 2))::bit(8)::integer AS pick FROM seed) picked;
INSERT INTO stock_history (station_id, stock_count, stock_seq, changed_at)
SELECT station_id, stock_count, stock_seq, changed_at FROM station_stock WHERE station_id LIKE '{test_ids}';
{activate}COMMIT;
SELECT (SELECT count(*) FROM station_copy WHERE station_id LIKE '{test_ids}'),
       (SELECT count(*) FROM station_copy WHERE station_id NOT LIKE '{test_ids}' AND status = 'OPERATING'),
       (SELECT current_status FROM tenant_snapshot);
"""

# 실제 번호는 1부터다. 0으로 두면 나중에 온 실제 상태를 막지 않는다(TenantStatusCopy). 이미 있는 사본은 바꾸지 않는다
ACTIVATE = """INSERT INTO tenant_snapshot (current_status, is_refresh_target, applied_no, applied_at, latest_change_no)
VALUES ('ACTIVE', true, 0, now(), 0) ON CONFLICT DO NOTHING RETURNING 1;
"""
# 예측 갱신은 재고 토픽이 없으면 AI 서버를 부르지 않고(D-PRD-43), 이용 토픽이 없으면 이용 건수를 비워 보낸다(D-PRD-27).
# rental이 뜰 때 만드는 것과 같은 파티션 수다
CREATE_TOPICS = """
for event in station-stock-changed rent-confirmed ride-ended; do
    /opt/kafka/bin/kafka-topics.sh --bootstrap-server localhost:9092 --create --if-not-exists --partitions 3 \\
        --topic {tenant}.rental.$event || exit 1
done
"""


def read_tenant(text):
    """시험용 CSV인지 확인하고 지자체 번호를 돌려준다."""
    reader = csv.DictReader(io.StringIO(text, newline=""))
    if tuple(reader.fieldnames or ()) != COLUMNS:
        raise ValueError("대여소 기준정보 파일의 열이 아님")
    tenants = set()
    for row in reader:
        matched = TEST_ID.fullmatch(row["stationId"])
        if not matched:
            raise ValueError(f"시험용 번호가 아님: {row['stationId']}")
        if row["operating"] != "true":
            raise ValueError(f"운영이 아닌 대여소: {row['stationId']}")
        # 담당 센터가 없는 대여소는 예측 요청에서 조용히 빠진다(F-PRD-05 E9)
        if not CENTER_ID.fullmatch(row["centerId"] or ""):
            raise ValueError(f"담당 센터 번호 확인 필요: {row['stationId']} {row['centerId'] or '없음'}")
        tenants.add(matched[1])
    if len(tenants) != 1:
        raise ValueError(f"지자체가 하나가 아님: {sorted(tenants)}")
    return tenants.pop()


def run(command, stdin=""):
    done = subprocess.run(command, input=stdin.encode(), capture_output=True)
    if done.returncode:
        raise ValueError((done.stderr or done.stdout).decode(errors="replace").strip())
    return done.stdout.decode().strip()


def fill(path, prepare_refresh=False):
    text = path.read_bytes().decode("utf-8")
    tenant = read_tenant(text)
    created = run([*KAFKA_SHELL, CREATE_TOPICS.format(tenant=tenant)]).count("Created topic") if prepare_refresh else 0
    # 실행 계정은 자기 스키마의 행만 쓸 수 있다
    *activated, summary = run(
        [*PSQL, "-U", f"r{tenant}_prediction_app", "-d", "moduta", "-qAt", "-v", "ON_ERROR_STOP=1"],
        FILL.format(csv=text, test_ids=f"{tenant}-00000000-0000-7%", activate=ACTIVATE if prepare_refresh else "")).splitlines()
    filled, others, status = summary.split("|")
    print(f"지자체 {tenant} · 대여소와 재고 {filled}곳 · 지자체 상태 {status or '없음'}{'(시험용으로 채움)' if activated else ''}")
    if not status:
        print("  예측 갱신이 돌지 않는 상태입니다. --prepare-refresh를 붙이면 활성으로 채웁니다")
    elif status not in ("ACTIVE", "PAUSED"):
        print("  예측 갱신이 돌지 않는 상태입니다. 로컬 tenant의 지자체 상태를 확인하세요")
    if created:
        print(f"  없던 rental 토픽 {created}개를 만들었습니다")
    if others != "0":
        print(f"  기준정보에 없는 운영 대여소 {others}곳이 요청에 함께 들어갑니다")


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("files", type=Path, nargs="+", help="make_station_csv.py가 만든 CSV")
    parser.add_argument("--prepare-refresh", action="store_true",
                        help="예측 갱신이 AI 서버를 부르도록 지자체 상태와 rental 토픽이 없을 때만 채운다")
    args = parser.parse_args(argv)
    for path in args.files:
        try:
            fill(path, args.prepare_refresh)
        except (OSError, ValueError) as error:
            parser.exit(1, f"{path.name}을 넣지 못함: {error}\n")


if __name__ == "__main__":
    main()
