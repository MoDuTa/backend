-- F-ACC-02 시민 소셜 로그인, F-ACC-27 시민 소셜 계정 연결
CREATE TABLE social_ticket (
  ticket_hash varchar(64) NOT NULL,
  purpose varchar(32) NOT NULL,
  provider varchar(32) NOT NULL,
  account_id varchar(40),
  session_id varchar(40),
  subject_key varchar(64),
  linked_at timestamptz,
  expires_at timestamptz NOT NULL,
  created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_social_ticket PRIMARY KEY (ticket_hash),
  CONSTRAINT fk_social_ticket_account FOREIGN KEY (account_id) REFERENCES account (account_id) ON DELETE RESTRICT,
  CONSTRAINT ck_social_ticket_provider CHECK (provider IN ('KAKAO','NAVER')),
  CONSTRAINT ck_social_ticket_binding CHECK (
    (purpose='LOGIN' AND account_id IS NULL AND session_id IS NULL AND subject_key IS NULL AND linked_at IS NULL)
    OR (purpose='LINK' AND account_id IS NOT NULL AND session_id IS NOT NULL AND subject_key IS NULL AND linked_at IS NULL)
    OR (purpose IN ('WITHDRAWAL','PROOF') AND account_id IS NOT NULL AND session_id IS NOT NULL AND subject_key IS NOT NULL AND linked_at IS NOT NULL)
    OR (purpose='UNLINK' AND account_id IS NOT NULL AND session_id IS NULL AND subject_key IS NOT NULL AND linked_at IS NULL))
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON social_ticket FOR EACH ROW EXECUTE FUNCTION stamp_update();
CREATE INDEX ix_social_ticket_expiry ON social_ticket (expires_at);
CREATE INDEX ix_social_ticket_owner ON social_ticket (account_id,provider) WHERE account_id IS NOT NULL;
CREATE INDEX ix_social_ticket_unlink ON social_ticket (provider,subject_key,created_at) WHERE purpose='UNLINK';
COMMENT ON TABLE social_ticket IS '소셜 인가·탈퇴 재인증 증표와 해제 기록 · F-ACC-02·27 · D-ACC-12·35';
COMMENT ON COLUMN social_ticket.ticket_hash IS '인가 번호 또는 증표의 검증값. 해제 기록은 임의 키';
COMMENT ON COLUMN social_ticket.purpose IS 'LOGIN·LINK·WITHDRAWAL 인가, PROOF 탈퇴 증표, UNLINK 해제 기록';
COMMENT ON COLUMN social_ticket.provider IS 'KAKAO 또는 NAVER';
COMMENT ON COLUMN social_ticket.account_id IS '연결·해제·탈퇴 재인증 본인';
COMMENT ON COLUMN social_ticket.session_id IS '인가를 시작한 일반 세션';
COMMENT ON COLUMN social_ticket.subject_key IS '제공자 회원 고유번호의 대조값';
COMMENT ON COLUMN social_ticket.linked_at IS '탈퇴 재인증 대상 연결의 생성 시각';
COMMENT ON COLUMN social_ticket.expires_at IS '발급 또는 해제 후 5분';
COMMENT ON COLUMN social_ticket.created_at IS '인가 시작·증표 발급 또는 해제 시각';
COMMENT ON COLUMN social_ticket.updated_at IS '최종 변경 시각';
