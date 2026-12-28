SET LOCAL lock_timeout = '5s';

-- D-STT-21. 일일 대조 테이블에서 재배치 실적·운영 기준(RELOCATION, STANDARD, FIELD_OPS) 컬럼과 제약을 제거한다.
ALTER TABLE recon_run
    DROP CONSTRAINT ck_recon_quantity,
    DROP CONSTRAINT ck_recon_kind,
    DROP CONSTRAINT ck_recon_status,
    DROP CONSTRAINT ck_recon_nonneg;

ALTER TABLE recon_run
    DROP COLUMN source_quantity,
    DROP COLUMN before_quantity,
    DROP COLUMN after_quantity;

ALTER TABLE recon_run
    ADD CONSTRAINT ck_recon_kind CHECK (
        recon_kind IN ('RENTAL', 'RESEND_LIST', 'UNUSED_LIST')
            AND trigger_reason IN ('DAILY', 'RETRY', 'CORRECTION_RESEND', 'UNUSED_CORRECTION', 'LATE_EVENT')
            AND target_date <= batch_date
    ),
    ADD CONSTRAINT ck_recon_status CHECK (
        status IN ('REBUILDING', 'DONE', 'FAILED')
            AND (status = 'REBUILDING') = (hold_expires_at IS NOT NULL)
            AND (status = 'REBUILDING') = (finished_at IS NULL)
            AND (status <> 'REBUILDING' OR recon_kind = 'RENTAL')
    ),
    ADD CONSTRAINT ck_recon_nonneg CHECK (
        COALESCE(source_count, 0) >= 0
            AND COALESCE(before_count, 0) >= 0
            AND COALESCE(after_count, 0) >= 0
    );

COMMENT ON COLUMN recon_run.target_date IS '대상 일자(KST). 대여는 시작일, 두 정정 목록은 정정일 [F-STT-03·04]';
COMMENT ON COLUMN recon_run.source_count IS '담당 서비스의 실제 수치. 대여는 유효 건수, 정정 목록은 그 목록의 건수 [F-STT-04]';
COMMENT ON COLUMN recon_run.before_count IS '보정 전 통계 수치. 정정 목록은 끝까지 받은 목록의 건수 [F-STT-04]';

ALTER TABLE recon_pending
    DROP CONSTRAINT ck_pending_kind;

ALTER TABLE recon_pending
    ADD CONSTRAINT ck_pending_kind CHECK (
        recon_kind IN ('RENTAL', 'RESEND_LIST', 'UNUSED_LIST')
            AND pending_reason IN ('RETRY', 'CORRECTION_RESEND', 'UNUSED_CORRECTION', 'LATE_EVENT')
    );

ALTER TABLE recon_scope
    DROP CONSTRAINT ck_scope_status;

ALTER TABLE recon_scope
    ADD CONSTRAINT ck_scope_status CHECK (
        source_service IN ('RENTAL')
            AND scope_status IN ('ACTIVE', 'COMPLETED', 'NO_RESPONSE')
            AND fail_streak >= 0
            AND (scope_status = 'ACTIVE') = (closed_at IS NULL)
    );

COMMENT ON COLUMN recon_scope.source_service IS '원천(RENTAL) [F-STT-04]';
