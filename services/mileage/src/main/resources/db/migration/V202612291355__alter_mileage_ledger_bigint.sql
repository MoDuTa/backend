SET LOCAL lock_timeout = '5s';
-- 탈퇴 소멸 원장(F-MIL-09)이 다중 지갑 누적 잔액(mileage_account bigint)을 int 축소 없이 기록하도록 확장한다
ALTER TABLE mileage_ledger
    ALTER COLUMN amount TYPE bigint,
    ALTER COLUMN earned_delta TYPE bigint,
    ALTER COLUMN migrated_delta TYPE bigint;
