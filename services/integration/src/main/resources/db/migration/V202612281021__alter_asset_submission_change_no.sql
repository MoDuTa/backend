SET LOCAL lock_timeout = '5s';
ALTER TABLE asset_submission ADD COLUMN accepted_change_no bigint CHECK (accepted_change_no > 0);
COMMENT ON COLUMN asset_submission.accepted_change_no IS '접수 당시 Tenant 원본 최신 변경 번호. 도입 전 접수는 NULL [F-ITG-01]';
