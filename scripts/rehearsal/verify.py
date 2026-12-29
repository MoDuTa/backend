"""가상 자료만 검사한다. 행 원문을 출력하지 않는다."""
import json
import sys
from pathlib import Path
from rehearse import CITIES, DROPPED, FINAL, ROSTER, account_base, load, origin


def check(ok, message):
    if not ok:
        raise ValueError(message)


def verify(root):
    totals = json.loads((root / "totals.json").read_text(encoding="utf-8"))
    check(totals["roster"]["판행수"] == 6589, "마감 명단")
    check(totals["final"]["판행수"] == 6545, "종료 확정본")
    for stage in ("roster", "final"):
        check(totals[stage]["이용권저장"] == totals[stage]["대여건"] == totals[stage]["지갑건"] == 0, "개시 전 전송")
    for key, value in {"회원완료": 4345, "기한파기": 2200, "대여요금원": 4780600,
                       "포인트P": 541959, "승계매출원": 0, "미완료": 0}.items():
        check(totals["expire"][key] == value, key)
    refs = set()
    for city, _ in CITIES:
        for phase in ("prep", "roster", "final", "v2"):
            path = root / "input" / city / phase
            members = load(path / "members.csv")
            accounts = load(path / "account_only.csv")
            expected = FINAL if phase in ("final", "v2") else ROSTER
            check(len(members) == len(expected) == len(accounts), "회원별 대조 수")
            check({int(row["legacyMemberId"]) for row in members} == expected, "회원 집합")
            check({origin(row) for row in members} == {origin(row) for row in accounts}, "원천 참조")
            check(all(not {"name", "phone", "birthDate", "email", "password"}.intersection(row)
                      for row in members), "지역 자료 열")
            for row in members:
                ref = row["memberDataRef"]
                check(ref.startswith(account_base(city, phase) + "records/") and ref not in refs, "참조 중복 또는 지역 혼입")
                refs.add(ref)
            if phase == "final":
                dropped = load(path / "dropped.csv")
                check({int(r["legacyMemberId"]): r["closeReason"] for r in dropped} == DROPPED, "빠진 회원")
            if phase in ("final", "v2"):
                assets = load(path / "assets.csv")
                check(len(assets) == len(expected) and {int(r["legacyMemberId"]) for r in assets} == expected, "권리 소유자")
    return len(refs)


if __name__ == "__main__":
    print("검증한 판별 회원 참조", verify(Path(sys.argv[1])))
