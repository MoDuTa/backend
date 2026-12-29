CREATE TABLE security_ticket (
  ticket_hash varchar(64) NOT NULL,
  stage varchar(16) NOT NULL,
  purpose varchar(16) NOT NULL,
  flow_id varchar(40),
  provider varchar(32),
  authorization_hash varchar(64),
  account_id varchar(40),
  credential_version bigint,
  session_id varchar(40),
  subject_key varchar(64),
  linked_at timestamptz,
  expires_at timestamptz NOT NULL,
  created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_security_ticket PRIMARY KEY (ticket_hash),
  CONSTRAINT fk_security_ticket_account FOREIGN KEY (account_id) REFERENCES account (account_id) ON DELETE CASCADE,
  CONSTRAINT ck_security_ticket_purpose CHECK (purpose IN ('CHANGE','RECOVERY','REISSUE')),
  CONSTRAINT ck_security_ticket_provider CHECK (provider IN ('KAKAO','NAVER')),
  CONSTRAINT ck_security_ticket_binding CHECK (
    (stage='AUTH' AND num_nonnulls(flow_id,provider,authorization_hash)=3
      AND num_nonnulls(account_id,credential_version,session_id,subject_key,linked_at)=0)
    OR (stage='SOCIAL' AND num_nonnulls(flow_id,provider,account_id,credential_version,subject_key,linked_at)=6
      AND authorization_hash IS NULL AND session_id IS NULL)
    OR (stage='REAUTH' AND purpose<>'RECOVERY' AND num_nonnulls(account_id,credential_version,session_id)=3
      AND authorization_hash IS NULL AND num_nonnulls(flow_id,provider,subject_key,linked_at) IN (0,4)))
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON security_ticket FOR EACH ROW EXECUTE FUNCTION stamp_update();
CREATE INDEX ix_security_ticket_expiry ON security_ticket (expires_at);
CREATE INDEX ix_security_ticket_owner ON security_ticket (account_id,purpose) WHERE account_id IS NOT NULL;
COMMENT ON TABLE security_ticket IS '시민 보안 변경 인가와 일회용 재인증 증표 · F-ACC-32·33·34';
COMMENT ON COLUMN security_ticket.ticket_hash IS '인가 번호 또는 증표 검증값';
COMMENT ON COLUMN security_ticket.stage IS 'AUTH 인가, SOCIAL 소셜 증표, REAUTH 본인 증표';
COMMENT ON COLUMN security_ticket.purpose IS 'CHANGE·RECOVERY·REISSUE';
COMMENT ON COLUMN security_ticket.flow_id IS '소셜 재인증 절차 식별값';
COMMENT ON COLUMN security_ticket.provider IS 'KAKAO 또는 NAVER';
COMMENT ON COLUMN security_ticket.authorization_hash IS '상태값과 복귀 주소를 포함한 인가 URL 대조값';
COMMENT ON COLUMN security_ticket.account_id IS '증표를 발급받은 시민';
COMMENT ON COLUMN security_ticket.credential_version IS '증표 발급 당시 자격 버전';
COMMENT ON COLUMN security_ticket.session_id IS '본인 재인증 일반 세션';
COMMENT ON COLUMN security_ticket.subject_key IS '기존 소셜 연결 식별자 대조값';
COMMENT ON COLUMN security_ticket.linked_at IS '기존 소셜 연결 생성 시각';
COMMENT ON COLUMN security_ticket.expires_at IS '인가 5분, 증표 10분 만료 시각';
COMMENT ON COLUMN security_ticket.created_at IS '인가 시작 또는 증표 발급 시각';
COMMENT ON COLUMN security_ticket.updated_at IS '최종 변경 시각';
