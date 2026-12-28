SET LOCAL lock_timeout = '5s';

-- D-FOP-05. statistics 재배치 실적 일일 대조(F-FOP-12) 제외에 따라 reconcile_closed_on 컬럼과 관련 제약을 정리한다.
ALTER TABLE tenant_snapshot
    DROP CONSTRAINT ck_tenant_cleanup;

ALTER TABLE tenant_snapshot
    DROP COLUMN reconcile_closed_on;

ALTER TABLE tenant_snapshot
    ADD CONSTRAINT ck_tenant_cleanup CHECK (
        cleanup_done_at IS NULL OR closure_applied_no IS NOT NULL
    );

COMMENT ON COLUMN tenant_snapshot.singleton_id IS '지역 스키마 안의 단일 행 표시 [F-FOP-04·05·10·11]';
COMMENT ON COLUMN tenant_snapshot.cleanup_done_at IS '정리 조건(잔여 0건)을 처음 충족한 시각 [F-FOP-10]';
