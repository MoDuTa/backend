#!/usr/bin/env python3
"""Flyway 파일의 이름, 판 순서, 남은 지역 번호를 검사한다(docs/백엔드_디렉터리_설계.md 4.4).

    python3 scripts/check-flyway-files.py [비교할 브랜치]

비교할 브랜치(기본 origin/develop)에 이미 있는 파일을 고치거나 지웠는지,
새 파일의 판이 기존 파일보다 크고 서로, 또 공통 파일과 겹치지 않는지도 본다. 어긋난 곳이 있으면 1로 끝난다.
"""
import re
import subprocess
import sys
from pathlib import Path

NAME = re.compile(r'V(1__init|(\d{12})__(create|add|alter|drop|rename|backfill)_[a-z0-9_]+)\.sql')
# 모든 서비스가 함께 쓰는 파일은 ShedLock 테이블뿐이다. 처음 것은 0.1이라 서비스 파일보다 먼저 적용된다
COMMON = Path('common/persistence/src/main/resources/db/common')
COMMON_NAME = re.compile(r'V(0_1__create_shedlock|\d{12}__alter_shedlock_[a-z0-9_]+)\.sql')


def git(*args):
    return subprocess.run(['git', '-c', 'core.quotepath=off', *args], capture_output=True, text=True)


def version(name):
    return tuple(int(part) for part in name[1:].split('__')[0].split('_'))


def leftovers(text):
    """지역 서비스 파일에서 주석과 COMMENT ON을 뺀 문장에 남은 001을 찾는다."""
    in_comment = False
    for number, line in enumerate(text.splitlines(), 1):
        code = line.split('--')[0]
        in_comment = in_comment or code.lstrip().startswith('COMMENT ON')
        if not in_comment and re.search(r"\br001_|'\^?001", code):
            yield number, line.strip()
        if code.rstrip().endswith(';'):
            in_comment = False


def merged(folder, base):
    """base 브랜치에 이미 있는 파일의 {경로: 내용 번호}"""
    files = {}
    for line in git('ls-tree', '-r', base, '--', folder.as_posix()).stdout.splitlines():
        info, path = line.split('\t')
        files[path] = info.split()[2]
    return files


def check(folder, name_rule, first, is_region, old, latest, taken, base):
    """폴더 하나를 검사해 (파일 수, 문제 목록)을 돌려준다. taken은 이미 쓰인 {판: 이름}이다. 경로는 Git과 같게 '/'로 비교한다."""
    problems = []
    for path, blob in old.items():
        if not Path(path).exists():
            problems.append(f'{path} | 병합된 파일을 지움')
        elif git('hash-object', path).stdout.strip() != blob:
            problems.append(f'{path} | 병합된 파일을 고침')

    files = sorted(p for p in folder.rglob('*') if p.is_file() and not p.name.endswith('.sql.conf'))
    if first not in {p.name for p in files}:
        problems.append(f'{folder.as_posix()} | {first}이 없음')
    seen = dict(taken)
    for file in files:
        path = file.as_posix()
        if file.parent != folder or not name_rule.fullmatch(file.name):
            problems.append(f'{path} | 이름이나 위치가 규칙과 다름')
            continue
        number = version(file.name)
        if number in seen:
            problems.append(f'{path} | {seen[number]}과 판이 같음')
        seen.setdefault(number, file.name)
        if path not in old and number <= latest:
            problems.append(f'{path} | 판이 {base}의 마지막 파일보다 크지 않음')
        if is_region:
            problems += [f'{path}:{n} | 지자체 번호가 남음 | {line}'
                         for n, line in leftovers(file.read_text(encoding='utf-8'))]
    return len(files), problems


def main():
    base = sys.argv[1] if len(sys.argv) > 1 else 'origin/develop'
    if git('rev-parse', '--verify', '-q', base).returncode != 0:
        sys.exit(f'비교할 브랜치가 없습니다: {base}')
    targets = [(COMMON, COMMON_NAME, 'V0_1__create_shedlock.sql', False)]
    for build in sorted(Path('services').glob('*/build.gradle.kts')):
        resources = build.parent / 'src/main/resources'
        is_region = 'scope: REGION' in (resources / 'application.yaml').read_text(encoding='utf-8')
        targets.append((resources / 'db/migration', NAME, 'V1__init.sql', is_region))
    olds = [merged(folder, base) for folder, *_ in targets]
    last = [max((version(Path(path).name) for path in old), default=(0,)) for old in olds]
    # 공통 파일은 모든 서비스에 함께 적용되므로 서로의 마지막 파일보다 커야 한다
    limits = [max(last)] + [max(own, last[0]) for own in last[1:]]
    # 서비스는 공통 파일도 함께 읽으므로 판이 공통 파일과도 겹치면 안 된다. 서비스끼리는 겹쳐도 된다
    shared = {version(file.name): f'공통 {file.name}'
              for file in COMMON.glob('*.sql') if COMMON_NAME.fullmatch(file.name)}
    takens = [{}] + [shared] * (len(targets) - 1)
    results = [check(*target, old, limit, taken, base)
               for target, old, limit, taken in zip(targets, olds, limits, takens)]
    problems = [problem for _, found in results for problem in found]
    print(f'폴더 {len(targets)}개, 파일 {sum(count for count, _ in results)}개, 문제 {len(problems)}개')
    print('\n'.join(problems))
    return 1 if problems else 0


if __name__ == '__main__':
    sys.exit(main())
