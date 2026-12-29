"""가상 자료만 검사한다. 행 원문을 출력하지 않는다."""
import json
import sys
from pathlib import Path
from rehearse import LOGIN, CITIES, DROPPED, FINAL, ROSTER, account_base, load, origin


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
    fare = points = 0
    refs = set()
    identity = {"sourceSystemId", "legacyMemberId", "issueSeq"}
    for city, _ in CITIES:
        for phase in ("prep", "roster", "final", "v2"):
            path = root / "input" / city / phase
            members = load(path / "members.csv")
            accounts = load(path / "account_only.csv")
            expected = FINAL if phase in ("final", "v2") else ROSTER
            check(len(members) == len(expected) == len(accounts), "회원별 대조 수")
            check({int(row["legacyMemberId"]) for row in members} == expected, "회원 집합")
            check({(origin(r), r["memberDataRef"]) for r in members} == {(origin(r), r["memberDataRef"]) for r in accounts}, "원천 참조")
            check(all(set(row) == identity | {"memberDataRef","correction"}
                      for row in members), "지역 자료 열")
            for row in members:
                ref = row["memberDataRef"]
                check(ref.startswith(account_base(city, phase) + "records/") and ref not in refs, "참조 중복 또는 지역 혼입")
                refs.add(ref)
            if phase == "final":
                dropped = load(path / "dropped.csv")
                check(all(set(r) == identity | {"closeReason"} for r in dropped), "제외 파일 열")
                check({int(r["legacyMemberId"]): r["closeReason"] for r in dropped} == DROPPED, "빠진 회원")
            if phase in ("final", "v2"):
                assets = load(path / "assets.csv")
                check(len(assets) == len(expected) and {int(r["legacyMemberId"]) for r in assets} == expected, "권리 소유자")
                for row in assets:
                    check(set(row) == {"legacyMemberId", "legacyPassId", "legacyWalletId", "legacyRentalId", "fareKrw", "balancePoint"}, "권리 자료 열")
                    n = int(row["legacyMemberId"])
                    check(int(row["fareKrw"]) == 1000 + 100 * (n % 3) and int(row["balancePoint"]) == 100 + n % 50, "권리 원금")
                    if phase == "v2" and n in LOGIN | {2,4,5,6}:
                        fare += int(row["fareKrw"])
                        points += int(row["balancePoint"])
    check(fare == totals["v2"]["대여요금원"] == 4780600, "대여 검산")
    check(points == totals["v2"]["포인트P"] == 541959, "지갑 검산")
    return len(refs)


if __name__ == "__main__":
    print("검증한 판별 회원 참조", verify(Path(sys.argv[1])))
