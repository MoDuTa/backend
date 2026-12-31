"""자료 준비 단계의 공개 열·합성 자료 매핑. 기관 실자료는 별도 대응표 승인이 필요하다."""
import csv
import re
from datetime import datetime, timedelta, timezone
from decimal import Decimal

KST = timezone(timedelta(hours=9))
TRIPS = {
    "seoul_api": ("RENT_DT", "RTN_DT", "RENT_ID", "RTN_ID", "BIKE_ID"),
    "seoul_csv": ("대여일시", "반납일시", "대여대여소번호", "반납대여소번호", "자전거번호"),
    "daejeon_csv": ("대여일시", "반납일시", "대여_대여소ID", "반납_대여소ID", "자전거번호"),
}
IDENTITY = ("sourceSystemId", "legacyMemberId", "issueSeq")
COLUMNS = {
    "MEMBER": (*IDENTITY, "memberDataRef"),
    "PASS": (*IDENTITY, "legacyPassId", "productName", "minutesPerUse", "validDays", "passStatus", "used"),
    "RENTAL": (*IDENTITY, "legacyRentalId", "bikeNo", "rentStationId",
               "startedAt", "endedAt", "endReason"),
    "WALLET": (*IDENTITY, "legacyWalletId", "sourceRecordId", "balancePoint"),
    "PAYMENT": (*IDENTITY, "paidAt", "paidAmount", "legacyPaymentId", "productName", "paymentMethod", "paymentStatus"),
    "DROPPED": (*IDENTITY, "closeReason"),
}


def station_number(tenant, source_id, name, *, matched):
    """사용자 표시명 변경과 무관하게 최초 수집 근거로만 공개 번호를 계산한다."""
    if not matched or not source_id.strip():
        return None
    if tenant == "001":
        m = re.match(r"^\s*0*([1-9][0-9]*)\s*\.", name)
        return m.group(1) if m else None
    if tenant == "002":
        return source_id.strip()
    raise ValueError("공개 번호 대응표 미승인")


def rows(stream, *, compact=False):
    reader = csv.reader(stream, strict=True)
    header = next(reader, [])
    if header:
        header[0] = header[0].removeprefix("\ufeff")
    if compact:
        header = [re.sub(r"\s+", "", key) for key in header]
    if not header or len(set(header)) != len(header) or not all(header):
        raise ValueError("열 이름 중복 또는 누락")
    for line, values in enumerate(reader, 2):
        if len(values) != len(header) or any("\0" in v for v in values):
            raise ValueError(f"{line}행 형식 확인")
        yield dict(zip(header, values))


def public_trips(stream, source, *, timezone_confirmed):
    """공개 기록은 참고용이다. 대여·회원 ID나 요금을 생성하지 않는다."""
    if not timezone_confirmed:
        raise ValueError("시간대 확인 필요")
    start, end, out_id, in_id, bike = TRIPS[source]
    validated = []
    for row in rows(stream, compact=source == "seoul_csv"):
        if not {start, end, out_id, in_id} <= row.keys():
            raise ValueError("필수 열 누락")
        try:
            stamps = [datetime.fromisoformat(row[k].strip()) for k in (start, end)]
            if any(t.tzinfo and t.utcoffset() != timedelta(hours=9) for t in stamps):
                raise ValueError("시간대 불일치")
            a, b = [t.replace(tzinfo=KST) for t in stamps]
            if b < a or not row[out_id].strip() or not row[in_id].strip():
                raise ValueError("대여 구간 확인 필요")
            validated.append(dict(startedAt=a.isoformat(), endedAt=b.isoformat(),
                       rentStationRef=row[out_id].strip(), returnStationRef=row[in_id].strip(),
                       bikeRef=row.get(bike, "").strip() or None, disposition="REFERENCE"))
        except ValueError:
            validated.append(dict(line=len(validated)+2, disposition="HELD", reason="대여 구간 또는 시각 확인 필요"))
    if not validated:
        raise ValueError("공개 기록 없음")
    yield from validated


def _payment_time(raw):
    if re.fullmatch(r"[0-9]{4}-[0-9]{2}-[0-9]{2}", raw):
        return datetime.fromisoformat(raw).replace(tzinfo=KST), True
    value = datetime.fromisoformat(raw.replace("Z", "+00:00"))
    if not value.tzinfo or value.microsecond or "T" not in raw:
        raise ValueError("시간대가 있는 초 단위 시각 또는 날짜가 필요합니다")
    return value.astimezone(KST), False


def standardize(kind, row, mapping, account_prefix, *, number_reused=True):
    """원천 열 이름은 기관별 설정에서 가져온다. 지역 자료에 계정 원문을 섞지 않는다."""
    # RENTAL 자전거·대여소 번호는 자료 준비 단계에서 모두타 번호로 변환한 뒤 입력한다.
    allowed = set(COLUMNS[kind]) | {"PAYMENT": {"refundedAt","refundAmount","legacyPassId"}, "RENTAL": {"legacyBikeNo","legacyRentStationId","returnStationId","fareKrw","returned","bikeRetired","stationRemoved","additionalFee"}, "WALLET": {"walletSeq"},
                                    "PASS": {"startedAt", "expiresAt", "unsupportedConditions"}}.get(kind, set())
    if set(row) != set(mapping) or len(set(mapping.values())) != len(mapping):
        raise ValueError("미승인 열 또는 중복 매핑")
    if not set(mapping.values()) <= allowed:
        raise ValueError("허용하지 않는 지역 자료")
    result = {mapping[k]: v.strip() for k, v in row.items() if v.strip()}
    if kind == "WALLET" and not result.get("legacyWalletId") and result.get("legacyMemberId"):
        result["legacyWalletId"] = result["legacyMemberId"]
        result.setdefault("sourceRecordId", result["legacyMemberId"])
    if kind == "RENTAL":
        for k in ("bikeRetired", "stationRemoved", "returned"):
            if k in result and result[k] not in {"true", "false"}:
                raise ValueError("대여 확인값 형식")
        # StageMembers records exclusion and hold reasons against the source row.
        # Exclusion evidence may refer to assets with no current registration.
        for flag, field, original in (("bikeRetired", "bikeNo", "legacyBikeNo"),
                                      ("stationRemoved", "rentStationId", "legacyRentStationId")):
            legacy = result.pop(original, None)
            if result.get(flag) == "true" and legacy:
                result.setdefault(field, legacy)
    if not number_reused and not result.get("issueSeq"):
        result.pop("issueSeq", None)
    if not all(result.get(k) for k in COLUMNS[kind] if k != "issueSeq" or number_reused):
        raise ValueError("필수값 누락")
    if kind == "PASS":
        if result["passStatus"] not in {"ACTIVE", "EXPIRED", "CANCELED", "REFUNDED"} or result["used"] not in {"true", "false"}:
            raise ValueError("이용권 상태")
        for field in ("minutesPerUse", "validDays"):
            if not re.fullmatch(r"[0-9]+", result[field]) or not 0 < int(result[field]) <= 2147483647:
                raise ValueError("이용권 단위")
    if kind == "RENTAL" or (kind == "PASS" and result["used"] == "true"):
        start = datetime.fromisoformat(result.get("startedAt", "").replace("Z", "+00:00"))
        end = datetime.fromisoformat(result.get("endedAt" if kind == "RENTAL" else "expiresAt", "").replace("Z", "+00:00"))
        if not start.tzinfo or not end.tzinfo or start > end or (kind == "PASS" and start == end):
            raise ValueError("사용 시각")
    if kind == "PAYMENT":
        if len(result["legacyPaymentId"]) > 80 or len(result.get("legacyPassId","")) > 80 or len(result["productName"]) > 100:
            raise ValueError("결제 번호 또는 상품명 길이")
        paid, paid_date = _payment_time(result["paidAt"])
        if not re.fullmatch(r"[0-9]+", result["paidAmount"]) or int(result["paidAmount"]) < 1:
            raise ValueError("결제 시각 또는 금액")
        status = result["paymentStatus"]
        if status not in {"PAID", "REFUNDED", "PARTIALLY_REFUNDED"}:
            raise ValueError("결제 상태 미확정")
        if status == "PAID" and ("refundedAt" in result or "refundAmount" in result):
            raise ValueError("결제 상태와 환불 정보 불일치")
        # 누락 행도 원천 번호와 함께 넘겨 같은 결제의 다른 행까지 제외한다.
        if status != "PAID" and "refundedAt" in result and "refundAmount" in result:
            refund, refund_date = _payment_time(result.get("refundedAt", ""))
            earlier = refund.date() < paid.date() if paid_date or refund_date else refund < paid
            if (earlier or not re.fullmatch(r"[0-9]+", result.get("refundAmount", ""))
                    or not 1 <= int(result["refundAmount"]) <= int(result["paidAmount"])):
                raise ValueError("환불 시각 또는 금액")
    if kind == "MEMBER":
        ref = result["memberDataRef"]
        if not account_prefix.endswith("/") or not re.fullmatch(
                re.escape(account_prefix) + r"records/[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}\.json", ref):
            raise ValueError("계정 자료 판 불일치")
    if kind == "DROPPED" and result["closeReason"] not in {"REFUSED", "REVOKED", "LEGACY_LEFT"}:
        raise ValueError("종료 사유")
    if kind == "WALLET":
        points = result.pop("balancePoint")
        if not re.fullmatch(r"[0-9]+(?:\.[0-9]{1,4})?", points):
            raise ValueError("지갑 단위")
        result.update(sourceAmount=str(Decimal(points)), walletUnit="POINT")
    if kind == "RENTAL":
        if len(result["legacyRentalId"]) > 80 or result["endReason"] not in {
                "RETURNED", "ADMIN_RETURN", "THEFT_CONVERTED", "THEFT_REPORTED", "ADMIN_CLOSED"}:
            raise ValueError("대여 이력 번호 또는 종료 사유")
        fee = result.pop("fareKrw", "")
        if fee:
            if not re.fullmatch(r"[0-9]+", fee):
                raise ValueError("요금 단위")
            result.update(legacyFee=fee, legacyFeeUnit="KRW")
    return result


def archive_copy(kind, source, destination):
    """대조용 원본과 분리해 보관할 표준 자산 열만 기록한다."""
    columns = {
        "STATION": ("sourceStationId", "stationName", "address", "latitude", "longitude",
                    "districtCode", "adminDongCode", "rackCount", "operatingHours", "closedDays"),
        "BIKE": ("sourceBikeId", "bikeType", "devicePublicKey"),
    }[kind]
    records = list(rows(source))
    if not records or source is destination:
        raise ValueError("빈 파일 또는 원본 덮어쓰기")
    fields = [k for k in columns if k in records[0]]
    if columns[0] not in fields or any(not row[columns[0]].strip() for row in records):
        raise ValueError("자산 식별값 누락")
    writer = csv.DictWriter(destination, fields, extrasaction="ignore")
    writer.writeheader()
    writer.writerows(records)
    return len(records)
