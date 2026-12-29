SET LOCAL lock_timeout = '5s';

CREATE TABLE migration_receipt (
  request_id varchar(40) NOT NULL,
  tenant_id varchar(3) NOT NULL,
  migration_id varchar(40) NOT NULL,
  source_id varchar(40) NOT NULL,
  check_id varchar(40) NOT NULL,
  member_ref_hash varchar(64) NOT NULL,
  first_result varchar(32) NOT NULL,
  first_reason text,
  close_reason varchar(24),
  close_type varchar(16),
  closed_at timestamptz,
  CONSTRAINT pk_migration_receipt PRIMARY KEY (request_id),
  CONSTRAINT fk_migration_receipt_scope FOREIGN KEY (tenant_id,migration_id) REFERENCES migration_scope (tenant_id,migration_id) ON DELETE RESTRICT,
  CONSTRAINT fk_migration_receipt_source FOREIGN KEY (tenant_id,source_id) REFERENCES migration_source (tenant_id,source_id) ON DELETE RESTRICT,
  CONSTRAINT fk_migration_receipt_check FOREIGN KEY (tenant_id,check_id) REFERENCES migration_check (tenant_id,check_id) ON DELETE RESTRICT,
  CONSTRAINT ck_migration_receipt_closure CHECK (num_nonnulls(close_reason,close_type,closed_at)=0 OR
    (num_nonnulls(close_reason,close_type,closed_at)=3 AND close_reason IN ('REFUSED','REVOKED','LEGACY_LEFT','POST_OPEN_REVOKED')
    AND close_type IN ('REQUEST_CLOSED','LINK_CLOSED','ACCOUNT_PURGED')))
);
CREATE INDEX ix_migration_receipt_source ON migration_receipt (tenant_id,source_id);
COMMENT ON TABLE migration_receipt IS 'F-ACC-29 이관 회원 일괄 등록 시 검증한 요청별 대조 근거와 최초 종료 결과';
COMMENT ON COLUMN migration_receipt.request_id IS '중복과 보류·거절을 포함한 계정 요청 번호';
COMMENT ON COLUMN migration_receipt.tenant_id IS '등록 지자체';
COMMENT ON COLUMN migration_receipt.migration_id IS '등록 당시 이관 번호';
COMMENT ON COLUMN migration_receipt.source_id IS '비식별 원천 회원 참조';
COMMENT ON COLUMN migration_receipt.check_id IS '최초 요청의 사전 검사 번호';
COMMENT ON COLUMN migration_receipt.member_ref_hash IS '회원 자료 참조의 SHA-256. 원문 파기 뒤 재확인에 사용';
COMMENT ON COLUMN migration_receipt.first_result IS '최초 응답 결과. 일시 보류는 재판정 가능';
COMMENT ON COLUMN migration_receipt.first_reason IS '최초 보류·거절 사유';
COMMENT ON COLUMN migration_receipt.close_reason IS 'API-ACC-93 최초 종료 사유';
COMMENT ON COLUMN migration_receipt.close_type IS 'API-ACC-93 최초 종료 유형';
COMMENT ON COLUMN migration_receipt.closed_at IS 'API-ACC-93 최초 종료 시각';

-- 기존 요청 중 회원 자료 참조를 확인할 수 있는 건만 이관한다.
INSERT INTO migration_receipt(request_id,tenant_id,migration_id,source_id,check_id,member_ref_hash,
                              first_result,first_reason,close_reason,close_type,closed_at)
SELECT r.request_id,r.tenant_id,r.migration_id,r.source_id,r.check_id,m.member_ref_hash,
       r.first_result,r.first_reason,CASE WHEN r.close_type IS NOT NULL THEN r.close_reason END,
       r.close_type,CASE WHEN r.close_type IS NOT NULL THEN r.closed_at END
FROM migration_request r JOIN migration_match m USING(tenant_id,check_id,source_id)
WHERE m.member_ref_hash IS NOT NULL;
