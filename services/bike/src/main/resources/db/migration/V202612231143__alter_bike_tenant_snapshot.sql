-- 첫 적용 확정이 비어 있어도 더 큰 변경 번호의 예약을 보존한다.
ALTER TABLE tenant_snapshot
    ALTER COLUMN current_status DROP NOT NULL,
    ALTER COLUMN is_registration_allowed DROP NOT NULL,
    ALTER COLUMN applied_no DROP NOT NULL,
    ALTER COLUMN applied_at DROP NOT NULL,
    ADD CONSTRAINT ck_bike_tenant_current_values CHECK (
        num_nonnulls(current_status, is_registration_allowed, applied_no, applied_at) IN (0, 4)
    );
