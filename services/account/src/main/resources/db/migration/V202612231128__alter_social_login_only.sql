SET LOCAL lock_timeout = '5s';

-- F-ACC-02 시민 소셜 로그인. 기존 회원에게 연결된 로그인 수단만 허용한다.
-- 소셜 전용 회원은 기존 회원 번호와 권리를 유지한 자격 전환이 끝난 뒤에만 진행한다.
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM account
               WHERE role_code = 'CITIZEN' AND status NOT IN ('FIRST_LOGIN', 'WITHDRAWN')
                 AND (login_id IS NULL OR password_hash IS NULL)) THEN
        RAISE EXCEPTION 'Citizen credentials must be provisioned before enabling social login only'
            USING ERRCODE = '23514';
    END IF;
END;
$$;

ALTER TABLE account DROP CONSTRAINT ck_account_citizen_login;
ALTER TABLE account ADD CONSTRAINT ck_account_citizen_login CHECK (role_code<>'CITIZEN' OR ((login_id IS NULL OR login_id ~ '^[a-z][a-z0-9]{4,19}$') AND (login_id IS NULL)=(password_hash IS NULL) AND ((status IN ('FIRST_LOGIN','WITHDRAWN'))=(login_id IS NULL))));
ALTER TABLE phone_challenge DROP CONSTRAINT ck_phone_challenge_purpose;
ALTER TABLE phone_challenge ADD CONSTRAINT ck_phone_challenge_purpose CHECK (purpose IN ('SIGNUP','RESET','FIRST_LOGIN','CHANGE','RECOVERY','FIND_ID'));
ALTER TABLE signup_proof DROP CONSTRAINT ck_signup_proof_proof_type;
ALTER TABLE signup_proof ADD CONSTRAINT ck_signup_proof_proof_type CHECK (proof_type IN ('PHONE', 'FIRST_LOGIN', 'REPHONE'));

COMMENT ON COLUMN account.login_id IS '직원 고정 로그인 ID 또는 시민 아이디(소문자로 저장. 첫 로그인 전·탈퇴는 NULL)';
COMMENT ON COLUMN account.password_hash IS 'Argon2id PHC 문자열, 시민은 첫 로그인 전·탈퇴 시 없음';
COMMENT ON COLUMN phone_challenge.purpose IS '인증 목적(SIGNUP, RESET, FIRST_LOGIN, CHANGE, RECOVERY, FIND_ID)';
COMMENT ON COLUMN signup_proof.proof_type IS '발급 근거(PHONE, FIRST_LOGIN, REPHONE)';
COMMENT ON COLUMN signup_proof.subject_key IS '검증한 전화번호 대조';

COMMENT ON TABLE phone_challenge IS 'Octomo 인증 요청 및 일회용 확인 · F-ACC-01·06·24·30·32·33·36';
COMMENT ON TABLE signup_proof IS '일회 확인값 한 건 · F-ACC-01, F-ACC-02, F-ACC-03, F-ACC-24, F-ACC-30, F-ACC-32 · D-ACC-12 · D-ACC-20 · D-ACC-28 · D-ACC-40';
COMMENT ON TABLE recovery_code IS '시민 계정별 일회용 복구 코드 · F-ACC-01·06·24·30·32·33·34';
