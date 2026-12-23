#!/usr/bin/env python3
"""모듈별 Gradle JUnit XML을 집계하고 단위·통합 테스트가 각각 실행됐는지 검사한다."""
import sys
import xml.etree.ElementTree as ET
from pathlib import Path


def counts(task):
    executed = failed = skipped = 0
    for report in Path('.').glob(f'**/build/test-results/{task}/TEST-*.xml'):
        for case in ET.parse(report).iter('testcase'):
            if case.find('skipped') is not None:
                skipped += 1
                continue
            executed += 1
            if case.find('failure') is not None or case.find('error') is not None:
                failed += 1
    return executed, failed, skipped


def main():
    print('## 백엔드 테스트 결과')
    print('생성된 JUnit XML 기준입니다. 빌드가 중단되면 일부 결과만 표시됩니다.\n')
    print('| 구분 | 실행 | 실패·오류 | 건너뜀 |')
    print('| --- | ---: | ---: | ---: |')
    problems = []
    for task in ('test', 'integrationTest'):
        executed, failed, skipped = counts(task)
        print(f'| `{task}` | {executed} | {failed} | {skipped} |')
        if not executed:
            problems.append(f'`{task}` 실행 기록이 없습니다.')
        elif failed:
            problems.append(f'`{task}`에서 {failed}건이 실패했습니다.')
    for problem in problems:
        print(f'\n**{problem}**')
    return 1 if problems else 0


if __name__ == '__main__':
    sys.exit(main())
