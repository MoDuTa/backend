#!/usr/bin/env python3
"""Gateway 라우트 규칙의 경로·허용 역할과 API 명세서를 대조한다.

경로는 메서드까지 부록 A와 양쪽으로 맞는지 본다. 역할은 Gateway만 확인하고 서비스는 다시 확인하지 않는다(Gateway D-GWY-26).
그래서 두 문서가 어긋나면 막아 줄 곳이 없다. Gateway 명세나 API 명세서의
호출자를 고칠 때마다 저장소 맨 위에서 돌린다.

    python3 scripts/check-gateway-roles.py

어긋난 곳이 있거나 알아보지 못한 호출자 표현이 있으면 1로 끝난다.
"""
import glob
import re
import sys
from collections import Counter

GATEWAY = 'docs/gateway/Gateway_API명세서.md'
TENANT = {'TENANT_MASTER', 'TENANT_GENERAL'}
CENTRAL = {'CENTRAL_MASTER', 'CENTRAL_GENERAL'}
SKIP = {'PUBLIC', 'DEVICE', 'ALL'}


def read_apis():
    """API 명세서 1장 표에서 바깥 API(경로가 모두 /internal인 것 제외)를 읽는다. 칸 수가 틀린 줄도 돌려준다."""
    apis, broken = [], []
    for path in sorted(glob.glob('docs/*/*_API명세서.md')):
        if path == GATEWAY:
            continue
        header, inside = None, False
        for line in open(path, encoding='utf-8'):
            line = line.rstrip('\n')
            if line.startswith('## 1. '):
                inside = True
                continue
            if inside and line.startswith('## '):
                break
            if not line.startswith('|'):
                header = None  # 표가 끝났으니 다음 표의 머리글을 기다린다
                continue
            if inside and line.startswith('| 번호'):
                header = [c.strip() for c in line.strip('|').split('|')]
                continue
            if not (inside and header and re.match(r'\| *(<a[^>]*></a>)?\[?API-', line)):
                continue
            cells = [c.strip() for c in line.strip().strip('|').split('|')]
            if len(cells) != len(header):
                broken.append(f"{path} | 표의 칸 수가 머리글과 다름 | {line[:80]}")
                continue
            row = dict(zip(header, cells))
            paths = re.findall(r'(/[^\s<`,]+)', row['경로'])
            if all(p.startswith('/internal') for p in paths):
                continue
            apis.append({
                'id': re.search(r'API-[A-Z]+-\d+', row['번호']).group(0),
                'caller': row['호출자'],
                'routes': {(m, normalize(p)) for m in re.findall(r'[A-Z]{3,}', row['메서드'])
                           for p in paths if not p.startswith('/internal')},
            })
    return apis, broken


def normalize(path):
    """경로 변수 이름과 쿼리는 비교하지 않는다."""
    return re.sub(r'\{[^}]*\}', '{}', path.split('?')[0])


def read_gateway():
    """라우트 규칙의 허용 역할과 부록 A의 API → 규칙 연결을 읽는다."""
    rules, links = {}, {}
    for line in open(GATEWAY, encoding='utf-8'):
        m = re.match(r'\| <a id="rt-gwy-(\d+)"[^|]*\| (.*)$', line.rstrip('\n'))
        if m:
            cells = [c.strip() for c in ('| ' + m.group(2)).strip().strip('|').split('|')]
            roles = set(re.findall(r'`([A-Z_]+)`', cells[4]))
            if not roles and '모든 역할' in cells[4]:
                roles = {'ALL'}
            rules['RT-GWY-' + m.group(1)] = roles
            continue
        m = re.match(r'\| \[(API-[A-Z]+-\d+)\][^|]*\| (\S+) \| `([^`]+)` \| \[(RT-GWY-\d+)\]', line)
        if m:
            links.setdefault(m.group(1), []).append((m.group(2), m.group(3), m.group(4)))
    return rules, links


# 호출자 표현 → 역할 코드. 위에서부터 찾아 지우므로 긴 표현을 먼저 둔다. 새 표현이 생기면 여기에 더한다.
PHRASES = [
    (r'모든 역할', {'ALL'}),
    (r'자전거 단말', {'DEVICE'}),
    (r'공개', {'PUBLIC'}),
    (r'청구 운영 담당자', {'BILLING_OPERATOR'}),
    (r'account 운영 담당자', {'ACCOUNT_OPERATOR'}),
    (r'관할 F-STN-04 권한자', TENANT),  # Station F-STN-04 대여소 비콘 관리 = 지자체 MASTER·GENERAL
    (r'지자체 MASTER·GENERAL', TENANT),
    (r'지자체 MASTER', {'TENANT_MASTER'}),
    (r'지자체 GENERAL', {'TENANT_GENERAL'}),
    (r'중앙 MASTER(·|, 중앙 )GENERAL', CENTRAL),
    (r'중앙 MASTER', {'CENTRAL_MASTER'}),
    (r'중앙 GENERAL', {'CENTRAL_GENERAL'}),
    (r'ROOT', {'ROOT'}),
    (r'배송기사', {'DRIVER'}),
    (r'시민', {'CITIZEN'}),
    (r'관리자', TENANT | CENTRAL),  # notification의 '관리자'는 ROOT를 뺀 지자체·중앙 관리자
]
ROLE_WORD = re.compile(r'MASTER|GENERAL|ROOT|시민|기사|관리자|담당자|권한자|단말|역할')


def to_roles(text):
    """호출자 문장을 (역할 코드, 알아보지 못하고 남은 문장)으로 바꾼다."""
    roles = {'PUBLIC'} if '비로그인' in text else set()
    # 괄호 안은 조건 설명이라 역할로 읽지 않는다. 비로그인만 위에서 전체 문장으로 본다.
    rest = re.sub(r'\([^)]*\)', ' ', text)
    for pattern, found in PHRASES:
        rest, count = re.subn(pattern, ' ', rest)
        if count:
            roles |= found
    return roles, rest.strip() if ROLE_WORD.search(rest) else ''


def main():
    apis, broken = read_apis()
    rules, links = read_gateway()
    counts, problems, previous = Counter(), list(broken), None
    known = {api['id'] for api in apis}
    for api_id in sorted(set(links) - known):
        problems.append(f"{api_id} | 부록 A에만 있음")
        counts['path'] += 1
    for api in apis:
        caller = previous if api['caller'] == '같음' else api['caller']
        previous = caller
        wanted, leftover = to_roles(caller)
        if not wanted or leftover:
            problems.append(f"{api['id']} | 알아보지 못한 호출자 | {caller}")
            counts['unknown'] += 1
            continue
        if api['id'] not in links:
            problems.append(f"{api['id']} | 부록 A에 연결 없음 | {caller}")
            counts['unlinked'] += 1
            continue
        linked = {(method, normalize(path)) for method, path, _ in links[api['id']]}
        for kind, routes in (('부록 A에 경로 없음', api['routes'] - linked), ('명세에 없는 경로', linked - api['routes'])):
            for method, path in sorted(routes):
                problems.append(f"{api['id']} | {kind} | {method} {path}")
                counts['path'] += 1
        # 한 API가 /admin과 /central 두 경로를 가질 때만 지자체와 중앙 역할을 경로별로 나눈다.
        paths = [path for _, path, _ in links[api['id']]]
        is_split = any(p.startswith('/admin') for p in paths) and any(p.startswith('/central') for p in paths)
        for method, path, rule_id in links[api['id']]:
            allowed = rules.get(rule_id)
            if allowed is None:
                problems.append(f"{api['id']} | {method} {path} | {rule_id} 규칙 없음")
                counts['no_rule'] += 1
                continue
            want = set(wanted)
            if is_split and path.startswith('/admin'):
                want -= CENTRAL
            elif is_split and path.startswith('/central'):
                want -= TENANT
            if want & SKIP:
                counts['skip'] += 1
                continue
            if allowed == want:
                counts['same'] += 1
                continue
            kind = 'Gateway가 더 넓음' if want < allowed else 'Gateway가 더 좁음' if allowed < want else '다름'
            counts['mismatch'] += 1
            problems.append(f"{api['id']} | {method} {path} | {rule_id} | {kind} | 호출자: {caller} | 허용 역할: {' '.join(sorted(allowed))}")
    print(f"바깥 API {len(apis)}개, 같음 {counts['same']}, 비교 제외 {counts['skip']}, "
          f"어긋남 {counts['mismatch']}, 알아보지 못함 {counts['unknown']}, 연결 없음 {counts['unlinked']}, 규칙 없음 {counts['no_rule']}, "
          f"경로 다름 {counts['path']}, 깨진 줄 {len(broken)}")
    for p in problems:
        print(p)
    return 1 if problems else 0


if __name__ == '__main__':
    sys.exit(main())
