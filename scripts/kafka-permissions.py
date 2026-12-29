#!/usr/bin/env python3
"""인프라 전달 목록 3.2의 토픽 표에서 계정별 Kafka 권한을 펼친다.

저장소 맨 위에서 돌린다. 규칙은 docs/인프라_전달_목록.md 3장과 디렉터리 설계 4.12에 있다.

    python3 scripts/kafka-permissions.py > docs/인프라_Kafka_권한.csv
    python3 scripts/kafka-permissions.py --check
    python3 scripts/kafka-permissions.py --tenants 001,002,003

--check는 CSV가 표와 같은지, 코드가 보내고 받는 토픽이 표에 있는지 보고 어긋나면 1로 끝난다.
표에만 있고 코드에 없는 토픽은 아직 구현하지 않은 것이라 수만 알린다.
"""
import argparse
import csv
import glob
import io
import re
import sys

DOC = 'docs/인프라_전달_목록.md'
CSV = 'docs/인프라_Kafka_권한.csv'
HEADER = ['principal', 'resource_type', 'pattern_type', 'name', 'operations', 'status']
RETRIES = ['retry-1000', 'retry-5000', 'retry-30000', 'retry-300000']
CENTRAL = {'account', 'billing', 'mileage', 'notification', 'payment', 'policy', 'rental', 'settlement', 'simulator',
           'statistics', 'tenant', 'infra'}
REGIONAL = {'bike', 'field-ops', 'integration', 'prediction', 'rental', 'report', 'station'}
NUMBER = '{번호}'
# 표의 상태 → (보내는 쪽, 받는 쪽)
STATUSES = {'': ('confirmed', 'confirmed'), '안': ('proposed', 'proposed'), '받기만 안': ('confirmed', 'proposed')}


def read_topics():
    """토픽 표를 [(토픽, 받는 배포 단위들, 상태)]로 읽는다. 알아보지 못한 줄이 있으면 멈춘다."""
    text = open(DOC, encoding='utf-8').read()
    table = text.split('<!-- kafka-topics -->\n', 1)[1].split('\n\n', 1)[0].splitlines()[2:]
    topics = []
    for line in table:
        name, _, receivers, status = [c.strip() for c in line.strip().strip('|').split('|')]
        name = name.strip('`')
        scope, service = name.split('.')[:2]
        if service not in (REGIONAL if scope == NUMBER else CENTRAL) or scope not in (NUMBER, 'central'):
            sys.exit(f'보내는 서비스를 알 수 없습니다: {line}')
        if status not in STATUSES:
            sys.exit(f'상태는 비우거나 안, 받기만 안으로 적습니다: {line}')
        units = [] if receivers == '미정' else [r.strip() for r in receivers.split(',')]
        for unit in units:
            service, _, place = unit.partition('.')
            if service not in {'central': CENTRAL, 'region': REGIONAL}.get(place, ()):
                sys.exit(f'받는 배포 단위를 알 수 없습니다: {unit} ({name})')
        if name in [t[0] for t in topics]:
            sys.exit(f'토픽이 두 번 적혀 있습니다: {name}')
        topics.append((name, units, STATUSES[status]))
    return topics


def group_of(unit):
    """배포 단위의 소비 그룹. billing.central은 billing-central, rental.region-001은 rental-001."""
    return unit.replace('.region-', '-').replace('.', '-')


def expand(topics, tenants):
    """권한을 {(계정, 자원, 방식, 이름): (권한들, 상태)}로 펼친다."""
    grants = {}

    def allow(principal, kind, pattern, name, operations, status):
        key = (principal, kind, pattern, name)
        old_operations, old_status = grants.get(key, (set(), 'proposed'))
        # 그룹처럼 여러 토픽이 함께 쓰는 권한은 하나라도 확정이면 확정이다
        grants[key] = (old_operations | set(operations),
                       'confirmed' if 'confirmed' in (old_status, status) else 'proposed')

    for template, receivers, (sending, status) in topics:
        for tenant in tenants if NUMBER in template else [None]:
            topic = template.replace(NUMBER, tenant or '')
            scope, service = topic.split('.')[:2]
            sender = f'{service}.central' if scope == 'central' else f'{service}.region-{scope}'
            allow(sender, 'TOPIC', 'LITERAL', topic, ['Create', 'Write'], sending)
            for receiver in receivers:
                if receiver.endswith('.central'):
                    units = [receiver]
                else:
                    # 번호가 있는 토픽은 그 지역만, 없는 토픽은 모든 지역이 받는다
                    units = [f'{receiver}-{t}' for t in ([tenant] if tenant else tenants)]
                for unit in units:
                    group = group_of(unit)
                    is_infra = unit == 'infra.central'
                    allow(unit, 'TOPIC', 'LITERAL', topic, ['Read'], status)
                    for suffix in RETRIES:
                        allow(unit, 'TOPIC', 'LITERAL', f'{topic}.{group}.{suffix}', ['Create', 'Write', 'Read'],
                              status)
                    allow(unit, 'TOPIC', 'LITERAL', f'{topic}.{group}.dlt', ['Create', 'Write'], status)
                    allow(unit, 'GROUP', 'LITERAL' if is_infra else 'PREFIXED', group, ['Read'], status)
                    replay = 'kafka-replay.' + ('infra-ops' if is_infra else unit.split('.', 1)[1])
                    allow(replay, 'TOPIC', 'LITERAL', f'{topic}.{group}.dlt', ['Read'], status)
                    allow(replay, 'TOPIC', 'LITERAL', topic, ['Write'], status)
                    allow(replay, 'GROUP', 'LITERAL', f'{group}-dlt-replay', ['Read'], status)
    return grants


def to_csv(grants):
    out = io.StringIO()
    writer = csv.writer(out, lineterminator='\n')
    writer.writerow(HEADER)
    order = ['Create', 'Write', 'Read']
    for key, (operations, status) in sorted(grants.items()):
        writer.writerow([*key, ' '.join(o for o in order if o in operations), status])
    return out.getvalue()


def code_topics():
    """코드가 보내는 토픽과 받는 (토픽, 배포 단위)를 읽는다. 지자체 번호는 {번호}로 바꾼다."""
    sent, received = set(), set()
    for path in glob.glob('services/*/src/main/resources/application.yaml'):
        module = path.split('/')[1]
        service, is_regional = module.removesuffix('-regional').removesuffix('-central'), module_is_regional(module)
        text = re.sub(r'#.*', '', open(path, encoding='utf-8').read())
        found = re.search(r'outbox(?:\.topics:|:(?:\s*\n\s+\S+: \S+)*?\s*\n\s+topics:)\s*(\[[^\]]*\]|(?:\n\s+- \S+)+)', text)
        if 'topics:' in text and not found:
            sys.exit(f'보내는 토픽을 읽지 못했습니다: {path}')
        for name in re.findall(r'[a-z][a-z0-9-]*', found.group(1)) if found else []:
            name = re.sub(r'-region-\d{3}$', f'-region-{NUMBER}', name)
            sent.add(f'{NUMBER if is_regional else "central"}.{service}.{name}')
    for path in glob.glob('services/*/src/main/java/**/*.java', recursive=True):
        text = open(path, encoding='utf-8').read()
        if '@KafkaListener' not in text:
            continue
        module = path.split('/')[1]
        unit = module.removesuffix('-regional').removesuffix('-central') + (
            '.region' if module_is_regional(module) else '.central')
        names = [f'{NUMBER}.{s}.{t}' for s, t in re.findall(r"regionTopics\.of\('([^']+)',\s*'([^']+)'\)", text)]
        names += re.findall(r'"(central\.[a-z-]+\.[a-z0-9-]+)"', text)
        if not names:
            sys.exit(f'받는 토픽을 읽지 못했습니다: {path}')
        received |= {(name, unit) for name in names}
    return sent, received


def module_is_regional(module):
    return module != 'rental-central' and module.removesuffix('-regional') in REGIONAL


def check(topics, expected):
    problems = []
    if open(CSV, encoding='utf-8').read() != expected:
        problems.append(f'{CSV}가 표와 다릅니다. 다시 만듭니다')
    listed = {name: set(units) for name, units, _ in topics}
    sent, received = code_topics()
    problems += [f'코드가 보내는데 표에 없습니다: {name}' for name in sorted(sent - set(listed))]
    problems += [f'코드가 받는데 표에 없습니다: {unit} ← {name}' for name, unit in sorted(received)
                 if unit not in listed.get(name, ())]
    pairs = {(name, unit) for name, units in listed.items() for unit in units if unit != 'infra.central'}
    from_us = {name for name in listed if '.infra.' not in name}
    print(f'표: 토픽 {len(listed)}개, 받는 곳 {sum(map(len, listed.values()))}개')
    print(f'코드에 아직 없는 것: 보내는 토픽 {len(from_us - sent)}개, 받는 곳 {len(pairs - received)}개')
    for problem in problems:
        print('어긋남 |', problem)
    return 1 if problems else 0


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--tenants', default='001,002')
    parser.add_argument('--check', action='store_true')
    arguments = parser.parse_args()
    topics = read_topics()
    result = to_csv(expand(topics, arguments.tenants.split(',')))
    if arguments.check:
        return check(topics, result)
    sys.stdout.write(result)
    return 0


if __name__ == '__main__':
    sys.exit(main())
