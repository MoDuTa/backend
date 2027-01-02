"""#129 F-POL-04 발급과 F-POL-09 조회. 새 PostgreSQL 16 컨테이너에만 접속한다."""

import re
import subprocess
import time
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path


HERE = Path(__file__).resolve().parent
MIGRATIONS = HERE.parents[1] / "services/policy/src/main/resources/db/migration"
V1 = (MIGRATIONS / "V1__init.sql").read_text(encoding="utf-8")
CHANGE = (MIGRATIONS / "V202612231129__alter_social_login_only.sql").read_text(encoding="utf-8")
FIXTURE = (HERE / "presentation-fixture.sql").read_text(encoding="utf-8")
TABLES = ("presentation", "presentation_item", "consent_request", "consent_choice")
NOW = "SELECT extract(epoch FROM clock_timestamp()) * 1000;"
READ = r"""
SELECT expires_at FROM presentation
WHERE presentation_id='p-3' AND flow_id='flow-3' AND flow_type='PHONE' FOR UPDATE \gset
SELECT version_id, item_code, is_required FROM presentation_item
WHERE presentation_id='p-3' FOR SHARE \gset
"""


def issue(key, flow):
    return rf"""
    SELECT version_id FROM current_document WHERE tenant_id IS NULL \gset
    INSERT INTO presentation (presentation_id, flow_type, flow_id, presented_at, expires_at)
    VALUES ('{key}', '{flow}', '{key}', now(), now() + interval '30 minutes');
    INSERT INTO presentation_item (presentation_id, version_id, item_code, is_required)
    VALUES ('{key}', :'version_id', 'TERMS_OF_SERVICE', true);
    """


def docker(*args):
    return subprocess.check_output(["docker", *args], text=True, timeout=90).strip()


def session(container, database):
    def sql(statement, error=None):
        result = subprocess.run(
            ["docker", "exec", "-i", container, "psql", "-XqAt", "-U", "postgres", "-d", database,
             "-v", "ON_ERROR_STOP=1", "-v", "VERBOSITY=verbose"],
            input="SET statement_timeout='30s'; SET search_path=central_policy,pg_catalog;\n" + statement,
            text=True, encoding="utf-8", capture_output=True, timeout=60,
        )
        if error:
            if result.returncode != 3 or error not in result.stderr:
                raise RuntimeError(f"expected {error}: {result.stderr}")
        elif result.returncode:
            raise RuntimeError(result.stderr)
        return result.stdout.strip()

    return sql


def prepare(container, name, rows, legacy=False):
    session(container, "postgres")(f"CREATE DATABASE {name};")
    sql = session(container, name)
    sql(f"CREATE SCHEMA central_policy;\n{V1}\n\\set rows {rows}\n\\set legacy {str(legacy).lower()}\n"
        + FIXTURE + "\n" + "\n".join(f"CREATE TABLE old_{t} AS TABLE {t};" for t in TABLES))
    if sql("SELECT count(*) FROM invalid_flows;") != str(int(legacy)):
        raise RuntimeError("preflight mismatch")
    return sql


def verify(sql, added, migrated):
    # PK가 같은 원본의 모든 열(시각 포함)을 비교하고 새 행 수까지 확인한다.
    for table in TABLES:
        extra = added if table in ("presentation", "presentation_item") else 0
        if sql(f"""
            SELECT NOT EXISTS (TABLE old_{table} EXCEPT ALL TABLE {table})
               AND (SELECT count(*) FROM {table}) = (SELECT count(*) FROM old_{table}) + {extra};
        """) != "t":
            raise RuntimeError(f"evidence changed: {table}")
    if migrated:
        if sql("SELECT count(*) FROM flow_check;") != "1":
            raise RuntimeError("constraint not validated")
        sql("BEGIN;\n" + issue("invalid", "SOCIAL") + "ROLLBACK;",
            '23514: new row for relation "presentation" violates check constraint "ck_presentation_flow_type"')
    elif sql("SELECT count(*) FROM flow_check JOIN old_check USING (definition);") != "1":
        raise RuntimeError("original CHECK not restored")


def check_failures(container, pool):
    legacy = prepare(container, "legacy", 10, legacy=True)
    # 사전 점검을 무시한 경우의 실패도 별도 합성 DB에서만 확인한다.
    legacy("BEGIN;\n" + CHANGE + "\nCOMMIT;", '23514: check constraint "ck_presentation_flow_type"')
    verify(legacy, 0, False)

    busy = prepare(container, "busy", 10)
    blocker = pool.submit(busy, """
        BEGIN;
        LOCK TABLE presentation IN ACCESS SHARE MODE;
        SELECT wait_for_lock('AccessExclusiveLock', false);
        SELECT pg_sleep(6);
        COMMIT;
    """)
    busy("SELECT wait_for_lock('AccessShareLock', true);\nBEGIN;\n" + CHANGE + "\nCOMMIT;",
         "55P03: canceling statement due to lock timeout")
    blocker.result()
    verify(busy, 0, False)
    print("SOCIAL 23514, lock_timeout 55P03: V1 CHECK and evidence preserved", flush=True)


def probe(sql, statement, queued=False):
    ready = "SELECT wait_for_lock('AccessExclusiveLock', false);" if queued else ""
    start, end = sql(f"{ready}\n{NOW}\nBEGIN;\n{statement}\nCOMMIT;\n{NOW}").splitlines()
    return float(end) - float(start)


def measure(sql, pool, queued):
    def probes(key):
        return (pool.submit(probe, sql, READ, key == "queued"),
                pool.submit(probe, sql, issue(key, "PHONE"), key == "queued"))

    baseline = probes("baseline")
    read, write = (task.result() for task in baseline)
    if sql("""
        SELECT NOT EXISTS (TABLE invalid_flows)
           AND NOT EXISTS (SELECT FROM pg_locks WHERE relation = 'presentation'::regclass
                             AND database = (SELECT oid FROM pg_database WHERE datname=current_database())
                             AND pid <> pg_backend_pid());
    """) != "t":
        raise RuntimeError("stop: invalid flow or unfinished transaction")
    if queued:
        blocker = pool.submit(sql, f"""
            BEGIN;
            LOCK TABLE presentation IN ACCESS SHARE MODE;
            SELECT wait_for_lock('RowShareLock', false);
            SELECT wait_for_lock('RowExclusiveLock', false);
            {NOW}
            COMMIT;
        """)
        pending = probes("queued")

    # psql의 문장별 시간은 SET, DROP, ADD, COMMENT 순서다. 파일 전체를 한 트랜잭션으로 실행한다.
    ready = "SELECT wait_for_lock('AccessShareLock', true);" if queued else ""
    output = sql(rf"""
        {ready}
        BEGIN;
        {NOW}
        \timing on
        {CHANGE}
        \timing off
        SELECT count(*) FROM pg_locks WHERE pid=pg_backend_pid() AND granted
          AND relation='presentation'::regclass AND mode='AccessExclusiveLock';
        COMMIT;
        {NOW}
    """)
    start, *times, held, end = output.splitlines()
    if held != "1" or len(times) != 4:
        raise RuntimeError(output)
    _, drop, validate, comment = [float(re.fullmatch(r"Time: ([\d.]+) ms.*", t)[1]) for t in times]
    # 대기 사례는 선행 세션의 COMMIT 직전부터, 점검 사례는 DDL 시작 전부터 상한을 잰다.
    upper = float(end) - float(blocker.result() if queued else start)
    if not queued:
        verify(sql, 1, True)
    during = pending if queued else probes("resumed")
    lookup, create = (task.result() for task in during)
    sql("BEGIN;\n" + issue("first", "FIRST_LOGIN") + "COMMIT;")
    verify(sql, 3, True)
    return read, write, drop, validate, validate + comment, upper, lookup, create


def run(container):
    for _ in range(60):
        ready = subprocess.run(["docker", "exec", container, "pg_isready", "-q", "-h", "127.0.0.1",
                                "-U", "postgres"], timeout=10)
        if ready.returncode == 0:
            break
        time.sleep(0.5)
    else:
        raise RuntimeError("database startup timeout")
    print("PostgreSQL", session(container, "postgres")("SHOW server_version;"))
    with ThreadPoolExecutor(max_workers=3) as pool:
        check_failures(container, pool)
        print("rows,mode,trial,base_read_ms,base_issue_ms,drop_ms,add_ms,held_min_ms,held_max_ms,read_ms,issue_ms")
        for rows in (1000, 10000, 100000):
            for trial in range(1, 4):
                for mode in ("queued", "drained"):
                    sql = prepare(container, f"{mode}_{rows}_{trial}", rows)
                    values = measure(sql, pool, mode == "queued")
                    print(rows, mode, trial, *(f"{v:.3f}" for v in values), sep=",", flush=True)


if __name__ == "__main__":
    cid = docker("run", "-d", "--rm", "--network=none", "-e", "POSTGRES_HOST_AUTH_METHOD=trust",
                 "postgres:16.16-alpine")
    try:
        run(cid)
    finally:
        docker("rm", "-f", cid)
