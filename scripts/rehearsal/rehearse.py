"""모두타 전환 리허설. Python 3.9+, 표준 라이브러리, 가상 자료 전용. 외부 접속 없음."""
import csv
import hashlib
import json
import re
from collections import Counter
from datetime import datetime, timedelta
from pathlib import Path
from uuid import uuid4

import os
import tempfile

OUT = Path(os.environ.get('MODUTA_REHEARSAL_PARENT', tempfile.gettempdir()))
REQUIRED = {'sourceSystemId', 'legacyMemberId', 'issueSeq', 'memberDataRef'}
CITIES = [(f'{i:03}', {1: '서울', 2: '대전'}.get(i, f'가상{i:02}')) for i in range(1, 12)]
# 시나리오 시각. 거부 마감은 종료 7일 전, 거래 마감은 종료일 22:00, 개시는 다음 날 04:00이다.
REFUSAL_DEADLINE = datetime(2026, 11, 26)
TRADE_CLOSED = datetime(2026, 12, 3, 22)
OPENED = TRADE_CLOSED + timedelta(hours=6)
KEEP_UNTIL = OPENED.replace(year=OPENED.year + 3)
# 판마다 기존 기관이 넣는 회원 번호. 599는 거부 마감 전에 거부해 어느 판에도 없다.
ROSTER = set(range(1, 599)) | {600}
DROPPED = {3: 'REVOKED', 9: 'LEGACY_LEFT', 10: 'REFUSED', 596: 'REFUSED', 597: 'LEGACY_LEFT', 600: 'REVOKED'}
FINAL = (ROSTER - set(DROPPED)) | {601, 602}          # 601·602는 거부 마감 뒤 가입
LOGIN = {7} | set(range(11, 401))                     # 개시 뒤 첫 로그인을 마친 회원
STAGES = ('prep', 'roster', 'roster-repeat', 'final', 'final-repeat', 'open', 'login', 'login-repeat',
          'v2', 'v2-repeat', 'keep-check', 'expire', 'expire-repeat')

def key_of(n):
    return f'{n:06d}'

def write(folder, name, rows, fields=None):
    path = folder / name
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open('w', encoding='utf-8-sig', newline='') as file:
        w = csv.DictWriter(file, fieldnames=fields or list(rows[0]))
        w.writeheader()
        w.writerows(rows)

def load(path):
    with path.open(encoding='utf-8-sig', newline='') as file:
        return list(csv.DictReader(file))

def select(row):
    # 방식은 하나다. 기존 기관이 거부·철회·탈퇴 회원을 뺀 판의 전원이 대상이다.
    if not REQUIRED <= row.keys():
        raise ValueError('필수 열 누락')
    return 'ELIGIBLE' if all(row[k] for k in REQUIRED) else 'INVALID'

def phone_of(value):
    digits = re.sub(r'\D', '', value)
    return digits if re.fullmatch(r'010\d{8}', digits) else None

def name_of(value):
    return re.sub(r'\s', '', value)

def origin(row):
    return row['sourceSystemId'], row['legacyMemberId'], row['issueSeq']

def eligible_scope(rows):
    keys = sorted(origin(r) for r in rows if select(r) == 'ELIGIBLE')
    if len(keys) != len(set(keys)):
        raise ValueError('원천 회원 중복')
    data = json.dumps(keys, ensure_ascii=False, separators=(',', ':')).encode('utf-8')
    return len(keys), hashlib.sha256(data).hexdigest()

def account_base(city, version):
    return f's3://moduta-demo-migration-example01/{city}/account/members/ORG01/{version}/B01/'

def make_batch(city, version):
    # 회원 파일, Account 전용 자료(전화번호·이름), 권리 자료, 빠진 회원 사유 목록을 만든다.
    numbers = sorted(ROSTER if version in ('prep', 'roster') else FINAL)
    members, accounts, assets = [], [], []
    for i in numbers:
        key = key_of(i)
        ref = account_base(city, version) + f'records/{uuid4()}.json'
        identity = dict(sourceSystemId='SYS_MAIN' if i <= 500 else 'SYS_ARCHIVE',
                        legacyMemberId=key, issueSeq='01')
        # 시연용 정정 근거. 같은 판의 재통지와 기존 회원의 단순 참조 교체를 구분한다.
        members.append(dict(identity, memberDataRef=ref, correction='Y' if i == 8 and version == 'v2' else 'N'))
        phone = f'010{city}{i:05d}'
        if i == 501 and version != 'v2':
            phone = f' 010-{city}0-0001 '          # 정규화하면 1번과 같은 번호
        if i == 9:
            phone = '02-000-0000'                   # 010 휴대전화가 아님
        if i == 8 and version == 'v2':
            phone = f'010{city}90008'               # 기관이 번호를 정정
        accounts.append(dict(identity, legacyOrgId='ORG01', sourceVersion=version,
                             memberDataRef=ref, phone=phone, name=f'가상 {city}{key}',
                             ownerConflict=int(i == 6 and version != 'v2')))
        assets.append(dict(legacyMemberId=key, legacyPassId=f'PASS_{key}', legacyRentalId=f'RIDE_{key}',
                           legacyWalletId=f'WALLET_{key}', fareKrw=1000 + 100 * (i % 3), balancePoint=100 + i % 50))
    dropped = [dict(sourceSystemId='SYS_MAIN' if i <= 500 else 'SYS_ARCHIVE', legacyMemberId=key_of(i),
                    issueSeq='01', closeReason=r) for i, r in sorted(DROPPED.items())]
    return members, accounts, (assets if version in ('final', 'v2') else []), (dropped if version == 'final' else [])

class Account:
    """Account 모의. 전화번호와 이름은 여기서만 읽는다."""
    def __init__(self, city):
        self.city = city
        self.normal = {f'010{city}{n:05d}': name_of(f'가상 {city}{key_of(n)}') for n in (2, 3, 4, 5, 6)}
        self.normal.update({f'010{city}{n:05d}': '다른이름' for n in (8, 10)})
        self.fixed, self.first_done, self.closed = {}, set(), {}
        self.receipts = {}

    def precheck(self, records, version):
        # 원천 회원과 객체의 대응은 Account 전용 파일에서만 만든다.
        self.records = {}
        self.version = version
        base = account_base(self.city, version)
        assert len(base + 'manifest.json') <= 200
        rows = {}
        for row in records:
            ref, who = row['memberDataRef'], origin(row)
            if (row['legacyOrgId'] != 'ORG01' or row['sourceVersion'] != version
                    or not ref.startswith(base + 'records/') or not ref.endswith('.json')
                    or ref in self.records or who in rows):
                raise ValueError('계정 자료 범위 또는 중복 오류')
            self.records[ref] = row
            rows[who] = row
        phones = {k: phone_of(r['phone']) for k, r in rows.items()}
        seen = Counter(v for v in phones.values() if v)
        out = {}
        for k, v in phones.items():
            if not v:
                out[k] = 'INVALID'
            elif seen[v] > 1:
                out[k] = 'DUPLICATE'
            elif rows[k]['ownerConflict'] == '1':
                out[k] = 'CONFLICT'
        return out

    def register(self, request):
        row = self.records.get(request['memberDataRef'])
        if row is None or request['sourceVersion'] != self.version or origin(row) != origin(request):
            return 'HELD', 'DATA_REF_MISMATCH', None
        key = request['legacyMemberId']
        # 반환: result, reason, isFirstLoginPending. 확정 결과는 고정하고 보류는 다시 판정한다.
        if key in self.closed:
            return 'CLOSED', 'ORG_EXCLUDED', None
        if key not in self.fixed:
            owner = self.normal.get(phone_of(row['phone']))
            if owner is not None and owner != name_of(row['name']):
                self.fixed.setdefault(key + ':held', True)
                return 'HELD', 'NAME_MISMATCH', None
            self.fixed[key] = 'LINKED' if owner else 'CREATED'
        self.receipts.setdefault(key, dict(request))
        return self.recheck(request)

    def recheck(self, request):
        # 시연에서는 한 기관 안에서 회원번호가 유일하다. 최초 요청과 저장 결과만 대조한다.
        key = request['legacyMemberId']
        if self.receipts.get(key) != request:
            return 'HELD', 'REQUEST_CHANGED', None
        return self.fixed[key], None, self.fixed[key] == 'CREATED' and key not in self.first_done

    def close(self, key):
        if key in self.closed:
            return 'CLOSED', self.closed[key]
        if key not in self.fixed and key + ':held' not in self.fixed:
            return 'REJECTED', 'NOT_FOUND'
        kind = self.fixed.get(key)
        self.closed[key] = ('REQUEST_CLOSED' if kind is None else
                            'ACCOUNT_PURGED' if kind == 'CREATED' and key not in self.first_done else 'LINK_CLOSED')
        return 'CLOSED', self.closed[key]

def save_once(book, key, value):
    if key in book and book[key] != value:
        raise ValueError('같은 원본의 값 충돌')
    book.setdefault(key, value)

def reconcile(actual, expected):
    if actual != expected:
        raise ValueError('원본 번호 또는 저장값 불일치')

def may_send(member, now):
    # 권리 자료는 서비스 개시 뒤, 보관 기한 안, 첫 로그인 대기가 아닌 회원 것만 보낸다.
    return OPENED <= now < KEEP_UNTIL and member['pending'] is False and not member['ended']

def on_first_login(reg, key, user_id, source):
    member = reg.get(key)
    if not member or member['userId'] != user_id or member['ended']:
        return 'MISMATCH'
    if member['pending'] is not True:
        return 'IGNORED'                             # 같은 통지가 다시 와도 한 번만 반영
    member.update(pending=False, source=source)
    return 'APPLIED'

def on_revocation(phase):
    return {'BEFORE_ROSTER': '기관이 명단에서 제외', 'BEFORE_CLOSE': '종료 요청',
            'IN_PROGRESS': '전송 중단', 'COMPLETED': '모두타 탈퇴 절차'}[phase]

def run(city, label):
    acct = Account(city)
    reg, held, closes, self_closed = {}, {}, {}, set()   # 계정 결과, 보류 사유, 종료 요청 결과, 요청 없이 닫은 회원
    vault, saved, purged = {}, {}, set()                  # 보관소, 담당 서비스 저장분, 보관 기한 파기
    reports, holds, proofs, digests = [], [], [], {}
    roster_keys, batches, now, withdrawal, asked = set(), [], REFUSAL_DEADLINE, {'000005'}, {}

    def send_rights(key):
        if key not in vault or not may_send(reg[key], now):
            return
        rec = vault[key]
        if key not in withdrawal:                      # 5번은 탈퇴 접수 중이라 이용권만 미저장
            save_once(saved, ('이용권', rec['legacyPassId']), (key, '승계 대기' if key == '000004' else '발급', 0))
        save_once(saved, ('대여', rec['legacyRentalId']), (key, int(rec['fareKrw'])))
        save_once(saved, ('마일리지', rec['legacyWalletId']), (key, int(rec['balancePoint'])))
        if key not in withdrawal:
            del vault[key]                             # 회원별 대조가 끝난 임시 자료는 지운다

    def register(folder, rows):
        # 기관 전체 사전 검사 뒤 문제가 없는 새 회원만 최대 500명씩 등록한다.
        if eligible_scope(rows) != tuple(json.loads((folder / 'scope.json').read_text(encoding='utf-8'))):
            raise ValueError('검사 대상 불일치')
        problems = acct.precheck(load(folder / 'account_only.csv'), folder.name)
        requests = {r['legacyMemberId']: dict({k: r[k] for k in REQUIRED},
                    serviceName=label, sourceVersion=folder.name) for r in rows}
        blocked = {k: problems[origin(r)] for k, r in requests.items() if origin(r) in problems}
        reason = {'INVALID': 'PHONE_INVALID', 'DUPLICATE': 'PHONE_DUPLICATE', 'CONFLICT': 'OWNER_CONFLICT'}
        # 이름 불일치로 보류한 회원은 기관이 자료를 정정했을 때만 다시 보낸다.
        corrected = {r['legacyMemberId'] for r in rows if r['correction'] == 'Y'}
        todo = sorted(k for k in requests if k not in blocked and k not in reg
                      and (k not in asked or (k in corrected and asked[k]['sourceVersion'] != folder.name)))
        sizes = [len(todo[i:i + 500]) for i in range(0, len(todo), 500)]
        assert all(0 < n <= 500 for n in sizes)
        for key in [k for k, v in held.items() if v != 'NAME_MISMATCH']:
            del held[key]
        held.update({k: reason[v] for k, v in blocked.items() if k not in reg})
        for key in todo:
            asked[key] = requests[key]
            held.pop(key, None)
            result, why, pending = acct.register(requests[key])
            if result == 'HELD':
                held[key] = why
            else:
                reg[key] = dict(result=result, userId=f'U{city}{key}', pending=pending, source=None, ended=None)
        return sizes

    for stage in STAGES:
        version = stage.split('-')[0]
        folder = OUT / 'input' / city / version
        if version in ('prep', 'roster', 'final', 'v2'):
            if '-' not in stage:
                members, accounts, assets, dropped = make_batch(city, version)
                write(folder, 'members.csv', members)
                selected = [r for r in accounts if select(r) == 'ELIGIBLE']
                write(folder, 'account_only.csv', selected)
                (folder / 'scope.json').write_text(json.dumps(eligible_scope(selected)), encoding='utf-8')
                if version in ('final', 'v2'):
                    write(folder, 'assets.csv', assets)
                if version == 'final':
                    write(folder, 'dropped.csv', dropped)
            digest = hashlib.sha256(b''.join(p.read_bytes() for p in sorted(folder.glob('*.csv')))).hexdigest()
            assert digests.setdefault(version, digest) == digest
            rows = load(folder / 'members.csv')
            tally = Counter(select(r) for r in rows)
            keys = {r['legacyMemberId'] for r in rows}
            assert len(keys) == len(rows) == tally['ELIGIBLE'] and '000599' not in keys
        before = json.dumps([reg, held, closes, sorted(self_closed), vault, sorted(map(str, saved.items())), sorted(purged)],
                            ensure_ascii=False, sort_keys=True)
        if version == 'prep':
            # 준비본은 형식 확인만 하며 등록과 보관을 하지 않는다.
            assert not reg and not vault and not saved
            continue
        if version == 'roster':
            # 마감 명단: 지자체 준비 상태에서 전원을 미리 등록한다. 권리 자료는 없다.
            closing, excluded = 600, 1
            assert closing - excluded == len(rows) and keys == {key_of(n) for n in ROSTER}
            sizes = register(folder, rows)
            roster_keys = set(keys)
            if '-' not in stage:
                batches = sizes
                assert sizes == [500, 95] and not (folder / 'assets.csv').exists()
        elif version == 'final':
            # 종료 확정본: 추가 등록, 종료 요청, 권리 자료 검증·보관. 끝나야 개시한다.
            now = TRADE_CLOSED
            closing, excluded = 602, 7
            assert closing - excluded == len(rows) and keys == {key_of(n) for n in FINAL}
            gone = {r['legacyMemberId']: r['closeReason'] for r in load(folder / 'dropped.csv')}
            assert set(gone) == roster_keys - keys and all(v in ('REFUSED', 'REVOKED', 'LEGACY_LEFT') for v in gone.values())
            sizes = register(folder, rows)
            for key in sorted(gone):
                if key in asked:
                    result, kind = acct.close(key)          # 등록 때의 계정 요청 번호로 닫는다
                    assert result == 'CLOSED'
                    save_once(closes, key, (gone[key], kind))
                    if key in reg:
                        reg[key]['ended'] = 'MEMBER_CLOSED'
                else:
                    self_closed.add(key)                    # 사전 검사에서만 보류돼 계정 요청이 없음
                held.pop(key, None)
            items = {r['legacyMemberId']: r for r in load(folder / 'assets.csv')}
            assert set(items) == keys
            for key, rec in items.items():
                save_once(vault, key, rec)
            if '-' not in stage:
                batches = sizes
                assert sizes == [2]
            # 준비 완료: 판의 전원이 계정 결과를 받았고 빠진 회원이 모두 닫혔다. 개별 보류는 개시를 막지 않는다.
            assert keys == {k for k in reg if not reg[k]['ended']} | set(held)
            assert set(gone) == set(closes) | self_closed and not saved
        elif version == 'open':
            now = OPENED
            for key in sorted(reg):
                send_rights(key)
            batches = []
        elif version == 'login':
            # 첫 로그인 완료 통지. 7번의 통지는 놓쳐서 본인 조회 때 등록 재확인으로 잇는다.
            now = OPENED + timedelta(days=30)
            acct.first_done |= {key_of(n) for n in LOGIN}
            for n in sorted(LOGIN - {7}):
                key = key_of(n)
                assert on_first_login(reg, key, f'U{city}{key}', 'EVENT') == ('APPLIED' if '-' not in stage else 'IGNORED')
                send_rights(key)
            assert on_first_login(reg, '000011', 'U_OTHER', 'EVENT') == 'MISMATCH'
            assert on_first_login(reg, '000011', f'U{city}000011', 'EVENT') == 'IGNORED'
            assert asked['000007']['sourceVersion'] == 'roster'
            if reg['000007']['pending'] and acct.recheck(asked['000007'])[2] is False:
                assert on_first_login(reg, '000007', f'U{city}000007', 'RECHECK') == 'APPLIED'
            send_rights('000007')
        elif version == 'v2':
            # 개시 뒤 정정판: 번호 정정과 소유자 확인이 끝난 회원을 등록하고 5번의 탈퇴 취소를 반영한다.
            now = OPENED + timedelta(days=40)
            assert keys == {key_of(n) for n in FINAL}
            sizes = register(folder, rows)
            withdrawal.discard('000005')
            for key in sorted(reg):
                send_rights(key)
            if '-' not in stage:
                batches = sizes
                assert sizes == [4]
        elif version in ('keep', 'expire'):
            # 하루 한 번 대조에 얹은 보관 기한 파기. 개시 뒤 3년이 지나야 닫는다.
            now = KEEP_UNTIL - timedelta(days=1) if version == 'keep' else KEEP_UNTIL
            if now >= KEEP_UNTIL:
                for key, member in reg.items():
                    if member['pending'] and not member['ended']:
                        member['ended'] = 'RETENTION_EXPIRED'
                        vault.pop(key, None)
                        purged.add(key)
            batches = []
        after = json.dumps([reg, held, closes, sorted(self_closed), vault, sorted(map(str, saved.items())), sorted(purged)],
                           ensure_ascii=False, sort_keys=True)
        if '-' in stage or version == 'keep':
            assert before == after                       # 같은 입력의 반복과 기한 전 점검은 아무것도 바꾸지 않는다
            continue
        # 선별·등록 로직과 별개로 시나리오의 고정 기댓값에서 회원별 결과를 계산한다.
        linked = {2, 3, 4, 5} if version == 'roster' else {2, 4, 5} | ({6} if version in ('v2', 'expire') else set())
        late = version in ('v2', 'expire')
        hold_now = ({1: 'PHONE_DUPLICATE', 501: 'PHONE_DUPLICATE', 6: 'OWNER_CONFLICT', 8: 'NAME_MISMATCH'} if not late else {})
        if version == 'roster':
            hold_now.update({9: 'PHONE_INVALID', 10: 'NAME_MISMATCH'})
        reconcile({int(k): v for k, v in held.items()}, hold_now)
        live = (ROSTER if version == 'roster' else FINAL) - set(hold_now)
        reconcile({int(k) for k, m in reg.items() if not m['ended'] or m['ended'] == 'RETENTION_EXPIRED'}, live)
        reconcile({int(k) for k, m in reg.items() if m['result'] == 'LINKED' and m['ended'] != 'MEMBER_CLOSED'}, linked)
        senders = set()
        if version not in ('roster', 'final'):
            senders = linked | (LOGIN if version != 'open' else set())
        expected = {}
        for n in senders:
            key = key_of(n)
            if n != 5 or late:
                expected['이용권', 'PASS_' + key] = (key, '승계 대기' if n == 4 else '발급', 0)
            expected['대여', 'RIDE_' + key] = (key, 1000 + n % 3 * 100)
            expected['마일리지', 'WALLET_' + key] = (key, 100 + n % 50)
        reconcile(saved, expected)
        done = senders - ({5} if not late else set())
        waiting = live - senders if version != 'roster' else set()
        reconcile({int(k) for k in purged}, waiting if version == 'expire' else set())
        reconcile({int(k) for k in vault}, set() if version in ('roster', 'expire') else FINAL - done)
        if version != 'roster':
            reconcile({int(k): v for k, v in closes.items()},
                      {3: ('REVOKED', 'LINK_CLOSED'), 10: ('REFUSED', 'REQUEST_CLOSED'), 596: ('REFUSED', 'ACCOUNT_PURGED'),
                       597: ('LEGACY_LEFT', 'ACCOUNT_PURGED'), 600: ('REVOKED', 'ACCOUNT_PURGED')})
            reconcile(self_closed, {'000009'})
        actions = {'PHONE_DUPLICATE': '기관이 두 회원의 전화번호를 정정한 뒤 전체 재검사',
                   'PHONE_INVALID': '기관이 전화번호를 정정한 뒤 전체 재검사',
                   'OWNER_CONFLICT': '기존 소유자와 기관의 원천 참조 확인',
                   'NAME_MISMATCH': '지자체 MASTER가 원본 위치로 기관에 확인',
                   'WITHDRAWAL_PENDING': '같은 탈퇴 요청 취소 후 미저장 이용권만 재시도'}
        exceptions = [(k, '계정', v) for k, v in held.items()]
        if version in ('open', 'login'):
            exceptions.append(('000005', '이용권', 'WITHDRAWAL_PENDING'))
        line = {r['legacyMemberId']: i for i, r in enumerate(rows, 2)}
        for key, kind, why in sorted(exceptions):
            holds.append(dict(지역=city, 단계=version, 파일='members.csv', 행=line[key], 시연번호=int(key), 항목=kind,
                              사유=why, 다음조치=actions[why]))
        if version == 'expire':
            proofs.append(dict(지역=city, 단계='완료 후 철회 분기', 시연번호=7, 기대후속처리=on_revocation('COMPLETED'), 신규이관요청=0))
        passes = [v for k, v in saved.items() if k[0] == '이용권']
        rides = [v for k, v in saved.items() if k[0] == '대여']
        points = [v for k, v in saved.items() if k[0] == '마일리지']
        alive = [m for m in reg.values() if not m['ended'] or m['ended'] == 'RETENTION_EXPIRED']
        assert len(rows) == len(alive) + len(held)
        reports.append(dict(지역=label, 번호=city, 단계=version, 기관마감=closing, 기관제외=excluded, 판행수=len(rows),
            선별=tally['ELIGIBLE'], 형식오류=tally['INVALID'], 계정보류=len(held), 신규묶음='+'.join(map(str, batches)) or '0',
            연결=sum(m['result'] == 'LINKED' for m in alive), 생성=sum(m['result'] == 'CREATED' for m in alive),
            첫로그인대기=sum(m['pending'] is True and not m['ended'] for m in alive),
            첫로그인완료=sum(m['source'] is not None for m in alive), 재확인완료=sum(m['source'] == 'RECHECK' for m in alive),
            종료요청=len(closes), 요청없이종료=len(self_closed), 보관회원=len(vault),
            이용권저장=len(passes), 승계대기=sum(v[1] == '승계 대기' for v in passes), 승계매출원=sum(v[2] for v in passes),
            대여건=len(rides), 대여요금원=sum(v[1] for v in rides), 지갑건=len(points), 포인트P=sum(v[1] for v in points),
            회원완료=len(passes), 기한파기=len(purged), 미완료=len(rows) - len(passes) - len(purged)))
    return reports, holds, proofs

def negative_checks():
    row = dict(sourceSystemId='SYS_MAIN', legacyMemberId='000001', issueSeq='01', memberDataRef='REF')
    assert select(row) == 'ELIGIBLE' and select(dict(row, memberDataRef='')) == 'INVALID'
    assert phone_of(' 010-0010-0001 ') == '01000100001' and phone_of('02-000-0000') is None
    assert name_of(' 가상 001 ') == '가상001'
    member = dict(pending=True, ended=None)
    assert not may_send(member, OPENED)                              # 첫 로그인 대기
    assert not may_send(dict(pending=False, ended=None), TRADE_CLOSED)  # 개시 전
    assert may_send(dict(pending=False, ended=None), OPENED)
    assert not may_send(dict(pending=False, ended=None), KEEP_UNTIL)    # 보관 기한 뒤
    assert not may_send(dict(pending=False, ended='MEMBER_CLOSED'), OPENED)
    assert OPENED - TRADE_CLOSED == timedelta(hours=6) and TRADE_CLOSED.date() - REFUSAL_DEADLINE.date() == timedelta(days=7)
    assert on_revocation('BEFORE_CLOSE') == '종료 요청' and on_revocation('COMPLETED') == '모두타 탈퇴 절차'
    account = Account('001')
    members, records, _, _ = make_batch('001', 'roster')
    # 100명 중 원천 회원번호가 비어 있는 행은 같은 전화번호를 써도 중복 검사에서 빠진다.
    sample = [dict(r) for r in records[:100]]
    sample[0].update(legacyMemberId='', phone=sample[1]['phone'])
    valid = [r for r in sample if select(r) == 'ELIGIBLE']
    assert len(valid) == 99 and eligible_scope(valid) == eligible_scope(members[1:100])
    assert eligible_scope(valid) != eligible_scope(members[:99])
    assert origin(sample[1]) not in account.precheck(valid, 'roster')
    left, right = [dict(r, sourceVersion='roster', serviceName='가상 기관') for r in (members[1], members[3])]
    assert (left['legacyMemberId'], right['legacyMemberId']) == ('000002', '000004')
    left['memberDataRef'], right['memberDataRef'] = right['memberDataRef'], left['memberDataRef']
    problems = account.precheck(records, 'roster')
    for request in (left, right):
        assert origin(request) not in problems
        assert account.register(request) == ('HELD', 'DATA_REF_MISMATCH', None)
    original = dict(left, memberDataRef=right['memberDataRef'])
    for changed in (dict(original, issueSeq='02'), dict(original, sourceSystemId='SYS_ARCHIVE'),
                    dict(original, sourceVersion='final')):
        assert account.register(changed) == ('HELD', 'DATA_REF_MISMATCH', None)
    assert not account.fixed
    assert account.register(original) == ('LINKED', None, False)
    account.records.clear()
    assert account.recheck(original) == ('LINKED', None, False)
    for changed in (dict(original, memberDataRef=left['memberDataRef']), dict(original, serviceName='다른 기관')):
        assert account.recheck(changed) == ('HELD', 'REQUEST_CHANGED', None)
    assert account.close('000777') == ('REJECTED', 'NOT_FOUND')
    saved = {}
    save_once(saved, 'R', (1, 2))
    save_once(saved, 'R', (1, 2))
    assert len(saved) == 1
    # 같은 합계여도 소유 회원이 바뀌면 검산에 실패해야 한다.
    for invalid in (lambda: select({}), lambda: select({k: v for k, v in row.items() if k != 'memberDataRef'}),
                    lambda: save_once({'R': 1}, 'R', 2), lambda: reconcile({'A': 1, 'B': 2}, {'A': 2, 'B': 1})):
        try:
            invalid()
        except ValueError:
            continue
        raise AssertionError('비정상 입력이 통과했습니다.')

if __name__ == '__main__':
    if not __debug__:
        raise RuntimeError('검증을 위해 -O 없이 실행하세요.')
    if Path(__file__).resolve().parents[2] in (OUT.resolve(), *OUT.resolve().parents):
        raise ValueError("저장소 밖에 있는 출력 상위 경로를 지정하세요")
    OUT = Path(tempfile.mkdtemp(prefix="moduta-rehearsal-", dir=OUT))
    negative_checks()
    reports, holds, proofs = [], [], []
    for city, label in CITIES:
        r, h, p = run(city, label)
        reports.extend(r)
        holds.extend(h)
        proofs.extend(p)
    write(OUT, 'reconciliation.csv', reports)
    write(OUT, 'holds.csv', holds)
    write(OUT, 'post_transfer.csv', proofs)
    write(OUT, 'settings.csv', [dict(tenantId=c, label=l) for c, l in CITIES])
    summary = {}
    for stage in ('roster', 'final', 'open', 'login', 'v2', 'expire'):
        sample = [r for r in reports if r['단계'] == stage]
        summary[stage] = {k: sum(r[k] for r in sample) for k, v in sample[0].items() if isinstance(v, int)}
        assert summary[stage]['계정보류'] + (11 if stage in ('open', 'login') else 0) == sum(h['단계'] == stage for h in holds)
    assert summary['expire']['회원완료'] + summary['expire']['기한파기'] == summary['expire']['판행수']
    (OUT / 'totals.json').write_text(json.dumps(summary, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
    print(OUT)
