-- F-ACC-24 E2 · D-ACC-20. 회차별 미처리 건만 남긴다.
CREATE TABLE auth_cleanup_retry (
  run_id varchar(40) NOT NULL,
  target_type varchar(16) NOT NULL,
  target_hash varchar(64) NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_auth_cleanup_retry PRIMARY KEY (run_id,target_type,target_hash),
  CONSTRAINT fk_auth_cleanup_retry_cleanup_run FOREIGN KEY (run_id) REFERENCES cleanup_run (run_id) ON DELETE RESTRICT,
  CONSTRAINT ck_auth_cleanup_retry_type CHECK (target_type IN ('MESSAGE','FIRST_LOGIN')),
  CONSTRAINT ck_auth_cleanup_retry_hash CHECK (target_hash ~ '^[0-9a-f]{64}$')
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON auth_cleanup_retry FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE auth_cleanup_retry IS '만료 인증 자료 정리 재처리 대상 · F-ACC-24 E2 · D-ACC-20';
COMMENT ON COLUMN auth_cleanup_retry.run_id IS '인증 자료 정리 회차';
COMMENT ON COLUMN auth_cleanup_retry.target_type IS 'MESSAGE 문자, FIRST_LOGIN 첫 로그인 확인값';
COMMENT ON COLUMN auth_cleanup_retry.target_hash IS '회차·종류·원본 행 키의 대조값';
COMMENT ON COLUMN auth_cleanup_retry.created_at IS '생성 시각';
COMMENT ON COLUMN auth_cleanup_retry.updated_at IS '최종 변경 시각';
