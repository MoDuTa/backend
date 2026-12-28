ALTER TABLE asset_submission ADD COLUMN notice_hash varchar(64);
COMMENT ON COLUMN asset_submission.notice_hash IS 'API-ITG-12 최초 통지 확인값. 기존 로컬 접수는 비어 있음';
