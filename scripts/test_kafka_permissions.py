"""kafka-permissions.py --check의 회귀 테스트. 작은 저장소를 임시 폴더에 만들어 명령을 그대로 돌린다.

    python3 -B -m unittest discover -s scripts -p test_kafka_permissions.py
"""
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

SCRIPT = Path(__file__).resolve().with_name('kafka-permissions.py')
TABLE = '''<!-- kafka-topics -->
| 토픽 | 이벤트 | 받는 배포 단위 | 상태 |
|---|---|---|---|
| `central.account.session-ended` | EV-ACC-10 | billing.central | |
| `central.account.first-login-completed-region-{번호}` | EV-ACC-12~14 | integration.region | 받기만 안 |

'''


class TenantNumberTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name)
        (self.root / 'docs').mkdir()
        (self.root / 'docs/인프라_전달_목록.md').write_text(TABLE, encoding='utf-8')

    def check(self, sent, tenants='001,002'):
        """account가 sent를 보낼 때의 --check 결과. CSV는 표에 맞춰 둔다."""
        resources = self.root / 'services/account/src/main/resources'
        resources.mkdir(parents=True)
        (resources / 'application.yaml').write_text(
            f'moduta:\n  outbox:\n    topics: [{", ".join(sent)}]\n', encoding='utf-8')
        made = self.run_script('--tenants', tenants)
        self.assertEqual(0, made.returncode, made.stderr)
        (self.root / 'docs/인프라_Kafka_권한.csv').write_text(made.stdout, encoding='utf-8')
        return self.run_script('--check', '--tenants', tenants)

    def run_script(self, *arguments):
        return subprocess.run([sys.executable, '-B', '-X', 'utf8', str(SCRIPT), *arguments], cwd=self.root,
                              capture_output=True, text=True, encoding='utf-8')

    def assert_problems(self, expected, result):
        problems = [line.removeprefix('어긋남 | ') for line in result.stdout.splitlines() if line.startswith('어긋남')]
        self.assertEqual((expected, 1 if expected else 0), (problems, result.returncode), result.stderr)

    def test_same_numbers(self):
        self.assert_problems([], self.check(
            ['session-ended', 'first-login-completed-region-001', 'first-login-completed-region-002']))

    def test_number_outside_tenants(self):
        self.assert_problems([
            '코드가 대상이 아닌 지자체의 토픽을 보냅니다: central.account.first-login-completed-region-003',
            '코드가 보내는 목록에 이 지자체의 토픽이 없습니다: central.account.first-login-completed-region-002',
        ], self.check(['first-login-completed-region-001', 'first-login-completed-region-003']))

    def test_extra_number(self):
        self.assert_problems([
            '코드가 대상이 아닌 지자체의 토픽을 보냅니다: central.account.first-login-completed-region-003',
        ], self.check([f'first-login-completed-region-{n}' for n in ('001', '002', '003')]))

    def test_new_tenant_not_in_code(self):
        self.assert_problems([
            '코드가 보내는 목록에 이 지자체의 토픽이 없습니다: central.account.first-login-completed-region-003',
        ], self.check(['first-login-completed-region-001', 'first-login-completed-region-002'], '001,002,003'))

    def test_topic_not_sent_yet(self):
        self.assert_problems([], self.check(['session-ended']))


if __name__ == '__main__':
    unittest.main()
