SET LOCAL lock_timeout = '5s';
ALTER TABLE migration ADD COLUMN precheck_failed_at timestamptz,
    ADD CONSTRAINT ck_precheck_failure CHECK (precheck_failed_at IS NULL OR
        (precheck_started_at IS NOT NULL AND phone_checked_at IS NULL AND phase='FINAL'));
COMMENT ON COLUMN migration.precheck_failed_at IS 'F-ITG-08 확정본 전체 검사 실패 확정 시각. 정정본 접수는 허용하고 등록과 보관 기간 통지에서 제외';
