SET LOCAL lock_timeout = '5s';

-- 원본(tenant)이 지자체 이름의 길이를 제한하지 않으므로 사본도 제한하지 않는다.
ALTER TABLE tenant_snapshot
    ALTER COLUMN tenant_name TYPE text;
