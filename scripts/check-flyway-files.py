#!/usr/bin/env python3
"""Flyway 파일의 이름, 판 순서, 남은 지역 번호를 검사한다(docs/백엔드_디렉터리_설계.md 4.4).

    python3 scripts/check-flyway-files.py [비교할 브랜치]

비교할 브랜치(기본 origin/develop)에 이미 있는 파일을 고치거나 지웠는지,
새 파일의 판이 그 서비스의 기존 파일보다 큰지도 본다. 어긋난 곳이 있으면 1로 끝난다.
"""
import re
import subprocess
import sys
from pathlib import Path

NAME = re.compile(r'V(1__init|(\d{12})__(create|add|alter|drop|rename|backfill)_[a-z0-9_]+)\.sql')


def git(*args):
    return subprocess.run(['git', '-c', 'core.quotepath=off', *args], capture_output=True, text=True)


def version(name):
    return int(name[1:].split('__')[0])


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


def main():
    base = sys.argv[1] if len(sys.argv) > 1 else 'origin/develop'
    problems = []
    if git('rev-parse', '--verify', '-q', base).returncode != 0:
        sys.exit(f'비교할 브랜치가 없습니다: {base}')
    modules = sorted(p.parent for p in Path('services').glob('*/build.gradle.kts'))
    count = 0
    for module in modules:
        folder = module / 'src/main/resources/db/migration'
        old = [line.split('\t')[0].split()[2:] + [line.split('\t')[1]]
               for line in git('ls-tree', '-r', base, '--', str(folder)).stdout.splitlines()]
        latest = max((version(Path(path).name) for _, path in old), default=0)
        for blob, path in old:
            if not Path(path).exists():
                problems.append(f'{path} | 병합된 파일을 지움')
            elif git('hash-object', path).stdout.strip() != blob:
                problems.append(f'{path} | 병합된 파일을 고침')
        is_region = 'scope: REGION' in (module / 'src/main/resources/application.yaml').read_text(encoding='utf-8')
        known = {path for _, path in old}
        files = sorted(p for p in folder.rglob('*') if p.is_file())
        if not any(p.name == 'V1__init.sql' for p in files):
            problems.append(f'{folder} | V1__init.sql이 없음')
        for path in files:
            if path.name.endswith('.sql.conf'):
                continue
            count += 1
            if path.parent != folder or not NAME.fullmatch(path.name):
                problems.append(f'{path} | 이름이나 위치가 규칙과 다름')
                continue
            if str(path) not in known and version(path.name) <= latest:
                problems.append(f'{path} | 판이 {base}의 마지막 파일({latest})보다 크지 않음')
            if is_region:
                problems += [f'{path}:{n} | 지자체 번호가 남음 | {line}'
                             for n, line in leftovers(path.read_text(encoding='utf-8'))]
    print(f'모듈 {len(modules)}개, 파일 {count}개, 문제 {len(problems)}개')
    print('\n'.join(problems))
    return 1 if problems else 0


if __name__ == '__main__':
    sys.exit(main())
