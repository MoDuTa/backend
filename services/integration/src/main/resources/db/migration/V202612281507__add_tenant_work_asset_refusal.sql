SET LOCAL lock_timeout = '5s';

-- 지역 전용 스키마에서 적용 확정별로 필요한 작업을 한 번만 예약한다.
CREATE TABLE tenant_followup (
    applied_no bigint NOT NULL CHECK (applied_no > 0),
    task varchar(40) NOT NULL,
    reserved_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    completed_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (applied_no, task)
);
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON tenant_followup
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
COMMENT ON TABLE tenant_followup IS 'F-ITG-05 실제 적용 번호별 후속 처리 예약. 예정 변경은 제외';

ALTER TABLE exception_case
    ADD COLUMN notice_reason varchar(24) CHECK (notice_reason IN ('DENIED','UNAVAILABLE','INCOMPLETE','CONTRADICTION','STALE','WRONG_REGION')),
    ADD COLUMN notice_expires_at timestamptz,
    ADD COLUMN registration_allowed_at timestamptz;
COMMENT ON COLUMN exception_case.notice_reason IS 'ITG_INTAKE_DENIED 내부 판정 사유. API에 노출하지 않음 [F-ITG-01·15]';
COMMENT ON COLUMN exception_case.notice_expires_at IS '자산 완료 목록의 유효 기한 [F-ITG-01]';
COMMENT ON COLUMN exception_case.registration_allowed_at IS '거절 후 Tenant의 등록 허용을 확인한 시각. 재통지나 접수 시각이 아님 [F-ITG-15]';
CREATE INDEX ix_asset_notice_pending ON exception_case (notice_expires_at)
    WHERE target_kind='NOTICE' AND stage_code='ASSET_PERMISSION'
    AND resolved_at IS NULL AND registration_allowed_at IS NULL;
