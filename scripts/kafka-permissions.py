#!/usr/bin/env python3
"""인프라 전달 목록 3.2의 토픽 표에서 계정별 Kafka 권한을 펼친다.

저장소 맨 위에서 돌린다. 규칙은 docs/인프라_전달_목록.md 3장과 디렉터리 설계 4.12에 있다.

    python3 scripts/kafka-permissions.py > docs/인프라_Kafka_권한.csv
    python3 scripts/kafka-permissions.py --check
    python3 scripts/kafka-permissions.py --tenants 001,002,003

--check는 CSV가 표와 같은지, 코드가 보내고 받는 토픽이 표에 있는지, 중앙이 지역마다 나눠 보내는 토픽의 번호가
--tenants와 같은지 보고 어긋나면 1로 끝난다.
표에만 있고 코드에 없는 토픽은 아직 구현하지 않은 것이라 수만 알린다.
"""
import argparse
import csv
import glob
import io
import re
import sys
from pathlib import Path

DOC = 'docs/인프라_전달_목록.md'
CSV = 'docs/인프라_Kafka_권한.csv'
HEADER = ['principal', 'resource_type', 'pattern_type', 'name', 'operations', 'status']
RETRIES = ['retry-1000', 'retry-5000', 'retry-30000', 'retry-300000']
CENTRAL = {'account', 'billing', 'mileage', 'notification', 'payment', 'policy', 'rental', 'settlement', 'simulator',
           'statistics', 'tenant', 'infra'}
REGIONAL = {'bike', 'field-ops', 'integration', 'prediction', 'rental', 'report', 'station'}
NUMBER = '{번호}'
STRING = r'"(?:\\.|[^"\\])*"'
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
    """코드가 보내는 토픽과 받는 (토픽, 배포 단위)를 읽는다. 지자체 번호는 {번호}로 바꾸고 실제 번호는 따로 모은다."""
    sent, received, numbers = set(), set(), {}
    for path in glob.glob('services/*/src/main/resources/application.yaml'):
        module = Path(path).parts[1]
        service, is_regional = module.removesuffix('-regional').removesuffix('-central'), module_is_regional(module)
        text = re.sub(r'#.*', '', open(path, encoding='utf-8').read())
        found = re.search(r'outbox(?:\.topics:|:(?:\s*\n\s+\S+: \S+)*?\s*\n\s+topics:)\s*(\[[^\]]*\]|(?:\n\s+- \S+)+)', text)
        if 'topics:' in text and not found:
            sys.exit(f'보내는 토픽을 읽지 못했습니다: {path}')
        for name in re.findall(r'[a-z][a-z0-9-]*', found.group(1)) if found else []:
            number = re.search(r'(?<=-region-)\d{3}$', name)
            if number:
                name = name[:number.start()] + NUMBER
            topic = f'{NUMBER if is_regional else "central"}.{service}.{name}'
            sent.add(topic)
            if number:
                numbers.setdefault(topic, set()).add(number.group())
    for path in glob.glob('services/*/src/main/java/**/*.java', recursive=True):
        text = open(path, encoding='utf-8').read()
        if '@KafkaListener' not in text:
            continue
        module = Path(path).parts[1]
        unit = module.removesuffix('-regional').removesuffix('-central') + (
            '.region' if module_is_regional(module) else '.central')
        received |= {(name, unit) for name in listener_topics(path, text)}
    return sent, received, numbers


def listener_topics(path, text):
    """@KafkaListener마다 받는 토픽을 읽는다. 읽지 못한 선언이 하나라도 있으면 멈춘다."""
    # 주석에 적힌 @KafkaListener는 선언이 아니다
    text = re.sub(rf'({STRING})|//[^\n]*|/\*.*?\*/', lambda m: m.group(1) or ' ', text, flags=re.S)
    names = []
    for start in re.finditer(r'@KafkaListener\b', text):
        line = f'{path}: {" ".join(text[start.start():start.start() + 160].split())}'
        arguments = re.compile(rf'\s*\(((?:{STRING}|[^"()])*)\)').match(text, start.end())
        found = arguments and re.search(rf'\btopics\s*=\s*(\{{(?:{STRING}|[^"{{}}])*\}}|(?:{STRING}|[^",])+)',
                                        arguments.group(1))
        if not found:
            sys.exit(f'받는 토픽을 읽지 못했습니다: {line}')
        values = [value[1:-1] for value in re.findall(STRING, found.group(1))]
        for constant in re.sub(STRING, ' ', found.group(1)).strip('{} \n').replace(',', ' ').split():
            value = re.search(rf'\bString\s+{re.escape(constant)}\s*=\s*({STRING})\s*;', text)
            if not value:
                sys.exit(f'받는 토픽의 상수 {constant}를 같은 파일에서 찾지 못했습니다: {line}')
            values.append(value.group(1)[1:-1])
        for value in values:
            name = topic_name(value)
            if not name:
                sys.exit(f'받는 토픽 {value}를 읽지 못했습니다: {line}')
            names.append(name)
    return names


def topic_name(value):
    """@KafkaListener에 적은 문자열을 표의 토픽 이름으로 바꾼다. 모르는 모양이면 None."""
    regional = re.fullmatch(r"#\{@regionTopics\.of\('([a-z-]+)',\s*'([a-z0-9-]+)'\)\}", value)
    if regional:
        return f'{NUMBER}.{regional.group(1)}.{regional.group(2)}'
    # 중앙이 지역마다 나눠 보내는 토픽. 받는 쪽은 끝에 자기 지자체 번호를 붙인다
    own = re.fullmatch(r'(central\.[a-z-]+\.[a-z0-9-]+-region-)#\{@deploymentNames\.tenantId\(\)[^{}]*\}', value)
    if own:
        return own.group(1) + NUMBER
    return value if re.fullmatch(r'central\.[a-z-]+\.[a-z0-9-]*[a-z0-9]', value) else None


def module_is_regional(module):
    return module != 'rental-central' and module.removesuffix('-regional') in REGIONAL


def check(topics, expected, tenants):
    problems = []
    if open(CSV, encoding='utf-8').read() != expected:
        problems.append(f'{CSV}가 표와 다릅니다. 다시 만듭니다')
    listed = {name: set(units) for name, units, _ in topics}
    sent, received, numbers = code_topics()
    problems += [f'코드가 보내는데 표에 없습니다: {name}' for name in sorted(sent - set(listed))]
    problems += [f'코드가 받는데 표에 없습니다: {unit} ← {name}' for name, unit in sorted(received)
                 if unit not in listed.get(name, ())]
    for name, found in sorted(numbers.items()):
        problems += [f'코드가 대상이 아닌 지자체의 토픽을 보냅니다: {name.replace(NUMBER, n)}'
                     for n in sorted(found - set(tenants))]
        problems += [f'코드가 보내는 목록에 이 지자체의 토픽이 없습니다: {name.replace(NUMBER, n)}'
                     for n in sorted(set(tenants) - found)]
    pairs = {(name, unit) for name, units in listed.items() for unit in units if unit != 'infra.central'}
    from_us = {name for name in listed if '.infra.' not in name}
    print(f'표: 토픽 {len(listed)}개, 받는 곳 {sum(map(len, listed.values()))}개')
    print(f'코드에 아직 없는 것: 보내는 토픽 {len(from_us - sent)}개, 받는 곳 {len(pairs - received)}개')
    for problem in problems:
        print('어긋남 |', problem)
    return 1 if problems else 0


def tenant_numbers(value):
    numbers = value.split(',')
    if not all(re.fullmatch(r'[0-9]{3}', n) for n in numbers) or len(set(numbers)) != len(numbers):
        raise argparse.ArgumentTypeError(f'숫자 세 자리를 겹치지 않게 쉼표로만 나눠 적습니다: {value!r}')
    return numbers


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--tenants', type=tenant_numbers, default='001,002')
    parser.add_argument('--check', action='store_true')
    arguments = parser.parse_args()
    topics = read_topics()
    result = to_csv(expand(topics, arguments.tenants))
    if arguments.check:
        return check(topics, result, arguments.tenants)
    sys.stdout.write(result)
    return 0


if __name__ == '__main__':
    sys.exit(main())
