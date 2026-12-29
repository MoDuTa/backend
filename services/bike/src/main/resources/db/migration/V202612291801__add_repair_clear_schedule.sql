SET LOCAL lock_timeout = '5s';
ALTER TABLE repair_submission
    ADD COLUMN cleared_event_id uuid,
    ADD COLUMN next_clear_at timestamptz,
    ADD CONSTRAINT ck_repair_clear_due CHECK (next_clear_at IS NULL OR cleared_event_id IS NOT NULL);
CREATE INDEX ix_repair_clear_due ON repair_submission(next_clear_at) WHERE next_clear_at IS NOT NULL;
COMMENT ON COLUMN repair_submission.cleared_event_id IS 'EV-BIK-03 최초 아웃박스 이벤트 번호 [D-BIK-34]';
COMMENT ON COLUMN repair_submission.next_clear_at IS '최초 제출 기준 다음 재전달 시각. 미대상 또는 완료 시 NULL [D-BIK-34]';
