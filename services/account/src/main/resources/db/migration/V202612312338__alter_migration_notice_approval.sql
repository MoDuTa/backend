-- F-ACC-08 시민 내 정보 조회 · F-ACC-23 지자체 상태 변경 반영. 기존 안내에는 승인을 추정하지 않는다.
SET LOCAL lock_timeout = '5s';

ALTER TABLE migration_scope
  ADD COLUMN notice_no bigint NOT NULL DEFAULT 0,
  ADD COLUMN notice_seen_no bigint NOT NULL DEFAULT 0,
  ADD COLUMN notice_hash varchar(64),
  ADD COLUMN notice_checked_until timestamptz,
  ADD CONSTRAINT ck_migration_scope_notice CHECK (notice_no BETWEEN 0 AND notice_seen_no AND notice_seen_no<=9007199254740991
    AND (notice_hash IS NULL OR (notice_no>0 AND notice_no=notice_seen_no AND notice_hash ~ '^[0-9a-f]{64}$'))
    AND (notice_checked_until IS NULL OR notice_hash IS NOT NULL));
COMMENT ON COLUMN migration_scope.notice_no IS '순서대로 처리한 개인 안내 변경 순번. 최초 0';
COMMENT ON COLUMN migration_scope.notice_seen_no IS '확인한 최대 변경 순번. 누락 중에는 안내 차단';
COMMENT ON COLUMN migration_scope.notice_hash IS '마지막 변경 내용 대조값. 미수신·차단 시 NULL';
COMMENT ON COLUMN migration_scope.notice_checked_until IS '최신 순번 대조의 유효 기한. 미확인·차단 시 NULL';

ALTER TABLE migration_guidance
  ADD COLUMN notice_no bigint,
  ADD COLUMN notice_list_version bigint,
  ADD COLUMN notice_end_no bigint,
  ADD COLUMN org_approval_ref varchar(40),
  ADD COLUMN privacy_check_ref varchar(40),
  ADD COLUMN starts_at timestamptz,
  ADD CONSTRAINT ck_migration_guidance_notice CHECK (num_nonnulls(notice_no,notice_list_version,notice_end_no,org_approval_ref,privacy_check_ref,starts_at) IN (0,6)
    AND notice_no>0 AND notice_list_version>0 AND notice_end_no>0 AND starts_at<expires_at
    AND btrim(org_approval_ref)<>'' AND btrim(privacy_check_ref)<>'' AND org_approval_ref<>privacy_check_ref);
COMMENT ON COLUMN migration_guidance.notice_no IS '개인 안내 승인 순번. 종전 미승인 행은 NULL';
COMMENT ON COLUMN migration_guidance.notice_list_version IS '승인 대상 명단 버전';
COMMENT ON COLUMN migration_guidance.notice_end_no IS '승인한 실제 종료 적용 번호';
COMMENT ON COLUMN migration_guidance.org_approval_ref IS '기관 승인권자의 승인 근거 번호';
COMMENT ON COLUMN migration_guidance.privacy_check_ref IS '개인정보 담당의 대상·기한 확인 근거 번호';
COMMENT ON COLUMN migration_guidance.starts_at IS '개인 안내 승인 시작 시각';

-- API-ACC-21. visible_migration_notice는 명단 대조용 후보이며 시민 응답에 직접 쓰지 않는다.
CREATE VIEW approved_migration_notice AS
SELECT r.account_id,g.org_name,g.reason,g.ended_at,g.contact,
       least(g.expires_at,migration_deadline(f.service_opened_at,src.retention_years),s.notice_checked_until) AS expires_at
FROM migration_scope s JOIN guidance_member m USING(tenant_id,migration_id)
JOIN migration_request r USING(tenant_id,migration_id,request_id)
JOIN migration_guidance g ON g.request_id=r.request_id AND g.tenant_id=s.tenant_id AND g.legacy_org_id=s.legacy_org_id
JOIN migration_source src ON src.tenant_id=r.tenant_id AND src.source_id=r.source_id AND src.account_id=r.account_id
JOIN tenant_followup f ON f.tenant_id=s.tenant_id AND f.applied_no=s.end_applied_no AND f.ended_at=g.ended_at
JOIN account c ON c.account_id=r.account_id AND c.role_code='CITIZEN' AND c.status='ACTIVE'
JOIN citizen_profile p ON p.account_id=c.account_id
WHERE s.list_status='VERIFIED' AND s.list_version=g.notice_list_version AND s.end_applied_no=g.notice_end_no
  AND s.notice_no=g.notice_no AND s.notice_no=s.notice_seen_no AND s.notice_hash IS NOT NULL
  AND g.org_approval_ref IS NOT NULL AND g.privacy_check_ref IS NOT NULL
  AND g.starts_at<=statement_timestamp() AND statement_timestamp()<g.expires_at
  AND statement_timestamp()<s.notice_checked_until
  AND statement_timestamp()<migration_deadline(f.service_opened_at,src.retention_years)
  AND r.hold_reason IS NULL AND r.withdrawal_id IS NULL AND r.final_result IN ('CREATED','LINKED')
  AND ((r.status='REGISTERED' AND NOT src.is_closed)
       OR (r.status='CLOSED' AND r.close_reason='TENANT_ENDED' AND src.is_closed))
  AND (r.first_login_event_id IS NOT NULL
    OR (r.status='REGISTERED' AND EXISTS (
      SELECT FROM registration_match(r) mm WHERE migration_identity_result(p,mm)='MATCH'))
    OR (r.status='CLOSED' AND EXISTS (
      SELECT FROM migration_match mm WHERE mm.tenant_id=r.tenant_id AND mm.check_id=r.check_id
        AND mm.source_id=r.source_id AND migration_identity_result(p,mm)='MATCH')));
