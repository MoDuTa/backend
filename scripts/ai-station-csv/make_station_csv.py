"""AI 연동 시험용 대여소 기준정보 CSV를 공개 자료로 만든다. 실제 대여소 등록에는 쓰지 않는다."""
import argparse
import csv
import gzip
import hashlib
import json
import re
import sys
import uuid
import zipfile
from collections import Counter
from decimal import Decimal, InvalidOperation
from pathlib import Path
from types import SimpleNamespace
from xml.etree import ElementTree

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "migration"))
from source_mapping import station_number  # noqa: E402

# Prediction API 명세서 3.4 대여소 기준정보 파일의 열과 순서
COLUMNS = ("stationId", "stationName", "latitude", "longitude", "capacity",
           "operating", "changedAt", "centerId", "stationNo")
# 원본의 기준일(서울 6월, 대전 11월 28일)보다 늦고 파일 날짜보다 앞선 시각
CHANGED_AT = "2026-12-01T00:00:00+09:00"
# 대전은 공개 자료에 거치대 수가 없어 AI팀 시뮬레이터의 기본값을 쓴다
DAEJEON_CAPACITY = "10"
# 정비·시험용으로 보이는 지점. AI팀이 학습 자료에서 뺀 목록과 같다(ai-backend docs/data/daejeon.md)
DAEJEON_INTERNAL = {"ST0000", "ST0001", "ST1097", "ST1219", "ST1220", "ST1418", "ST1536"}
# 타슈 기준정보와 대조한 수집분의 기준일과, 그때 대조되지 않은 번호(MoDuTa/backend PR #115의 AI팀 대조 결과)
DAEJEON_EDITION = "20261128"
DAEJEON_UNMATCHED = {"ST0430", "ST1557", "ST1558", "ST1559", "ST1560"}
# 위도 최소·최대, 경도 최소·최대. 위도와 경도가 바뀐 자료를 거른다
BOUNDS = {tenant: tuple(map(Decimal, limits)) for tenant, limits in {
    "001": ("37.4", "37.8", "126.7", "127.3"), "002": ("36.0", "36.7", "127.0", "127.8")}.items()}
SEOUL_LABELS = {"대여소번호", "보관소(대여소)명", "위도", "경도", "LCD", "QR", "운영방식"}
XLSX = {"m": "http://schemas.openxmlformats.org/spreadsheetml/2006/main"}


def stable_id(*key):
    """같은 입력이면 같은 UUIDv7. 시각 자리를 0으로 두어 실제 번호와 겹치지 않고 눈으로 구별된다."""
    raw = bytearray(6) + hashlib.sha256("|".join(key).encode()).digest()[:10]
    raw[6] = raw[6] & 0x0F | 0x70
    raw[8] = raw[8] & 0x3F | 0x80
    return str(uuid.UUID(bytes=bytes(raw)))


def sheet_rows(path):
    """첫 시트의 행을 {열 글자: 값}으로 읽는다."""
    with zipfile.ZipFile(path) as book:
        shared = []
        if "xl/sharedStrings.xml" in book.namelist():
            for item in ElementTree.fromstring(book.read("xl/sharedStrings.xml")).iterfind("m:si", XLSX):
                parts = item.findall("m:t", XLSX) + item.findall("m:r/m:t", XLSX)
                shared.append("".join(part.text or "" for part in parts))
        sheet = ElementTree.fromstring(book.read("xl/worksheets/sheet1.xml"))
    for row in sheet.iterfind("m:sheetData/m:row", XLSX):
        cells = {}
        for cell in row.iterfind("m:c", XLSX):
            value = cell.find("m:v", XLSX)
            if value is not None and value.text:
                text = shared[int(value.text)] if cell.get("t") == "s" else value.text
                cells[re.match("[A-Z]+", cell.get("r"))[0]] = text.strip()
        yield cells


def rack_count(lcd, qr, mode):
    """AI팀의 station_capacity.py와 같은 기준. 혼합 방식은 두 수량을 모두 알아야 한다."""
    if mode == "LCD":
        return lcd
    if mode == "QR":
        return qr
    if set(mode.split(",")) == {"LCD", "QR"} and lcd.isdecimal() and qr.isdecimal():
        return str(int(lcd) + int(qr))
    return ""


def read_seoul(path):
    """서울 열린데이터광장 OA-13252 공공자전거 대여소 정보(xlsx)."""
    labels = {}
    for cells in sheet_rows(path):
        texts = {column: re.sub(r"\s+", "", text) for column, text in cells.items()}
        if labels.keys() != SEOUL_LABELS:
            # 머리줄이 여러 줄이다. 필요한 열을 모두 찾기 전에 자료가 나오면 열이 바뀐 파일이다
            if texts.get("A", "").isdecimal():
                break
            labels.update({text: column for column, text in texts.items() if text in SEOUL_LABELS})
            continue
        if set(texts.values()) <= {"거치대수"}:
            continue
        number, name, latitude, longitude, lcd, qr, mode = (
            cells.get(labels[key], "") for key in ("대여소번호", "보관소(대여소)명", "위도", "경도", "LCD", "QR", "운영방식"))
        # 번호와 이름이 다른 열에 있다. 수집 규칙이 읽는 '번호. 이름' 모양으로 넘긴다
        yield dict(source=number, name=name, latitude=latitude, longitude=longitude,
                   capacity=rack_count(lcd, qr, re.sub(r"\s+", "", mode).upper()),
                   stationNo=station_number("001", number, f"{number}. {name}", matched=True))
    if labels.keys() != SEOUL_LABELS:
        raise ValueError(f"서울 원본의 열 확인 필요: {sorted(SEOUL_LABELS - labels.keys())}")


def read_daejeon(folder):
    """전국 공영자전거 API 대여소 정보의 대전 수집분(page_*.json.gz)."""
    bodies = []
    for path in folder.glob("page_*.json.gz"):
        with gzip.open(path, "rt", encoding="utf-8") as stream:
            response = json.load(stream)
        if response["header"]["resultCode"] != "K0":
            raise ValueError(f"전국 API 응답 확인 필요: {path.name}")
        bodies.append(response["body"])
    bodies.sort(key=lambda body: int(body["pageNo"]))
    items = [item for body in bodies for item in body["item"]]
    if (not items or [int(body["pageNo"]) for body in bodies] != list(range(1, len(bodies) + 1))
            or {int(body["totalCount"]) for body in bodies} != {len(items)}):
        raise ValueError("전국 API 페이지 누락 또는 전체 수 불일치")
    for item in items:
        if item["lcgvmnInstCd"] != "3000000000":
            raise ValueError("대전이 아닌 대여소가 섞임")
        if item["bcyclDataCrtrYmd"] != DAEJEON_EDITION:
            raise ValueError(f"번호를 대조하지 않은 기준일: {item['bcyclDataCrtrYmd']}")
        number = (item["rntstnId"] or "").strip()
        name = (item["rntstnNm"] or "").strip()
        # AI 서버는 ST와 숫자로 된 번호만 받는다. 다른 모양이면 타슈 번호로 확인되지 않은 것이다
        matched = bool(re.fullmatch("ST[0-9]+", number)) and number not in DAEJEON_UNMATCHED
        yield dict(source=number, name=name, latitude=str(item["lat"] or ""), longitude=str(item["lot"] or ""),
                   capacity=DAEJEON_CAPACITY, internal=number in DAEJEON_INTERNAL,
                   stationNo=station_number("002", number, name, matched=matched))


READERS = {"001": read_seoul, "002": read_daejeon}


def coordinate(text, low, high):
    try:
        value = Decimal(text)
    except InvalidOperation:
        return None
    # station_copy와 같은 소수 7자리
    return f"{value:.7f}" if value.is_finite() and low <= value <= high else None


def build(tenant, stations):
    """(CSV 행, 뺀 대여소와 이유)를 돌려준다."""
    south, north, west, east = BOUNDS[tenant]
    center = stable_id(tenant, "center", "1")
    rows, dropped = [], []
    for station in stations:
        latitude = coordinate(station["latitude"], south, north)
        longitude = coordinate(station["longitude"], west, east)
        capacity = station["capacity"]
        reason = ("원본 번호 또는 이름 없음" if not station["source"] or not station["name"]
                  else "정비·시험용으로 보이는 지점" if station.get("internal")
                  else "좌표 확인 필요" if latitude is None or longitude is None
                  else "설치 수량 확인 필요" if not capacity.isdecimal() or int(capacity) < 1
                  else None)
        if reason:
            dropped.append((station["source"], station["name"], reason))
            continue
        rows.append(dict(
            stationId=f"{tenant}-{stable_id(tenant, 'station', station['source'])}", stationName=station["name"],
            latitude=latitude, longitude=longitude, capacity=int(capacity), operating="true",
            changedAt=CHANGED_AT, centerId=center, stationNo=station["stationNo"] or ""))
    if not rows:
        raise ValueError("파일에 담을 대여소가 없음")
    for column in ("stationId", "stationNo"):
        repeated = [key for key, count in Counter(row[column] for row in rows).items() if key and count > 1]
        if repeated:
            raise ValueError(f"{column} 중복: {repeated}")
    return sorted(rows, key=lambda row: row["stationId"]), dropped


def to_csv(rows):
    lines = []
    # 줄 끝이 \r\n이어야 이름 속의 \r도 따옴표로 감싼다. 한 줄씩 받아 줄 끝만 \n으로 바꾼다
    writer = csv.DictWriter(SimpleNamespace(write=lines.append), COLUMNS, lineterminator="\r\n")
    writer.writeheader()
    writer.writerows(rows)
    return "".join(line.removesuffix("\r\n") + "\n" for line in lines).encode("utf-8")


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("tenant", choices=sorted(READERS), help="001 서울, 002 대전")
    parser.add_argument("source", type=Path, help="서울은 xlsx 파일, 대전은 page_*.json.gz가 든 폴더")
    parser.add_argument("output", type=Path, help="만들 CSV. 저장소 밖에 둔다")
    args = parser.parse_args(argv)
    if args.output.suffix != ".csv":
        parser.error("결과 파일의 확장자는 .csv여야 합니다")
    try:
        rows, dropped = build(args.tenant, READERS[args.tenant](args.source))
        args.output.write_bytes(to_csv(rows))
    except (OSError, EOFError, ValueError, KeyError, zipfile.BadZipFile) as error:
        parser.exit(1, f"만들지 못함: {type(error).__name__} {error}\n")
    blank = [row["stationName"] for row in rows if not row["stationNo"]]
    print(f"지자체 {args.tenant} · 원본 {len(rows) + len(dropped)}곳 · 파일 {len(rows)}곳")
    print(f"stationNo가 빈 대여소 {len(blank)}곳" + "".join(f"\n  {name}" for name in blank))
    print(f"뺀 대여소 {len(dropped)}곳" + "".join(f"\n  {' · '.join(item)}" for item in dropped))


if __name__ == "__main__":
    main()
