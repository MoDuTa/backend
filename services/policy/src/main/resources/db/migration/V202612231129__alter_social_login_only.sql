SET LOCAL lock_timeout = '5s';

-- F-ACC-02 시민 소셜 로그인. 기존 회원에게 연결된 로그인 수단만 허용한다.
ALTER TABLE presentation DROP CONSTRAINT ck_presentation_flow_type;
ALTER TABLE presentation ADD CONSTRAINT ck_presentation_flow_type CHECK (flow_type IN ('PHONE', 'FIRST_LOGIN'));

COMMENT ON COLUMN presentation.flow_type IS 'PHONE 번호 가입, FIRST_LOGIN 이관 신규 첫 로그인. 기관 동의와 별개';
