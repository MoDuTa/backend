-- D-ACC-67·81·91. 원천별 보관 연수와 검증 판, 자체 만료·요청 종료 결과를 함께 관리한다.
-- D-ACC-85·86. 신규 이관 자료는 회원가입과 별개로 저장한다. FIRST_LOGIN은 전환 전 자료에만 사용한다.
-- Account / 861705c + 연동 합의 + 12/21 시민 아이디·본인 대조값·이관 방식 변경(D-ACC-61~71) + 12/22 번호 변경 때 이관 건 넘겨받기(D-ACC-72) / PostgreSQL
-- 87bd811 기준 D-ACC-75~77. Account에서 암호화·검증하고 DB에는 키 자료를 넣지 않는다.
-- 837c59e 기준 D-ACC-78·79. 최초 완료 시각과 개시 뒤 철회는 등록 건별로 관리한다.
-- 67d9f2b 기준 D-ACC-80·81. 등록 건별 완료 기한과 최초 종료 결과를 보존한다.
-- #166 · b8e2d4a 기준 D-ACC-82~84. 이관 건별 대조와 첫 로그인 전환·부분 보류.
-- 빈 전용 스키마에서 1회 실행. Flyway 적용 시 자체 트랜잭션 사용.
CREATE SCHEMA IF NOT EXISTS central_account;
SET search_path = central_account, pg_catalog;

CREATE FUNCTION stamp_update() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  NEW.updated_at := clock_timestamp();
  RETURN NEW;
END;
$$;

CREATE TABLE account (
  account_id varchar(40) NOT NULL,
  role_code varchar(32) NOT NULL,
  tenant_id varchar(3),
  login_id text,
  status varchar(32) NOT NULL,
  password_hash text,
  credential_version bigint NOT NULL DEFAULT 1,
  state_version bigint NOT NULL DEFAULT 1,
  session_version bigint NOT NULL DEFAULT 0,
  record_no bigint NOT NULL DEFAULT 0,
  is_change_required boolean NOT NULL DEFAULT false,
  temporary_expires_at timestamptz,
  stop_reason varchar(32),
  joined_at timestamptz,
  withdrawn_at timestamptz,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT ck_account_password_phc CHECK (password_hash IS NULL OR password_hash LIKE '$argon2id$v=19$%'),
  CONSTRAINT pk_account PRIMARY KEY (account_id),
  CONSTRAINT ck_account_role_code CHECK (role_code IN ('CITIZEN', 'ROOT', 'CENTRAL_MASTER', 'CENTRAL_GENERAL', 'TENANT_MASTER', 'TENANT_GENERAL', 'DRIVER', 'BILLING_OPERATOR', 'ACCOUNT_OPERATOR')),
  CONSTRAINT ck_account_tenant_id CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000'),
  CONSTRAINT ck_account_status CHECK (status IN ('FIRST_LOGIN', 'JOINING', 'ACTIVE', 'WITHDRAWING', 'WITHDRAWN', 'STOPPING', 'STOPPED')),
  CONSTRAINT ck_account_credential_version_range CHECK (credential_version BETWEEN 0 AND 9007199254740991),
  CONSTRAINT ck_account_state_version_range CHECK (state_version BETWEEN 0 AND 9007199254740991),
  CONSTRAINT ck_account_session_version_range CHECK (session_version BETWEEN 0 AND 9007199254740991),
  CONSTRAINT ck_account_record_no_range CHECK (record_no BETWEEN 0 AND 9007199254740991),
  CONSTRAINT ck_account_stop_reason CHECK (stop_reason IN ('ADMIN', 'TERMINATED')),
  CONSTRAINT uq_account_area UNIQUE (tenant_id,account_id),
  CONSTRAINT uq_account_role UNIQUE (account_id,role_code),
  CONSTRAINT ck_account_scope CHECK ((role_code IN ('TENANT_MASTER','TENANT_GENERAL','DRIVER'))=(tenant_id IS NOT NULL) AND (role_code='CITIZEN' OR login_id IS NOT NULL)),
  CONSTRAINT ck_account_citizen_login CHECK (role_code<>'CITIZEN' OR ((login_id IS NULL OR login_id ~ '^[a-z][a-z0-9]{4,19}$') AND (login_id IS NULL)=(password_hash IS NULL) AND ((status IN ('FIRST_LOGIN','WITHDRAWN'))=(login_id IS NULL)))),
  CONSTRAINT ck_account_life CHECK ((role_code='CITIZEN' AND status IN ('FIRST_LOGIN','JOINING','ACTIVE','WITHDRAWING','WITHDRAWN')) OR (role_code<>'CITIZEN' AND (status IN ('ACTIVE','STOPPED') OR (role_code='DRIVER' AND status='STOPPING')))),
  CONSTRAINT ck_account_stop CHECK ((status='STOPPED')=(stop_reason IS NOT NULL) AND (status='WITHDRAWN')=(withdrawn_at IS NOT NULL)),
  CONSTRAINT ck_account_credentials CHECK ((status NOT IN ('FIRST_LOGIN','WITHDRAWN') OR password_hash IS NULL) AND (role_code<>'CITIZEN' OR (NOT is_change_required AND temporary_expires_at IS NULL))),
  CONSTRAINT ck_account_operator_login CHECK ((role_code<>'ACCOUNT_OPERATOR' OR login_id ~ '^account_op_([0-9]{4}|[1-9][0-9]{4,28})$') AND (role_code<>'BILLING_OPERATOR' OR login_id ~ '^billing_op_([0-9]{4}|[1-9][0-9]{4,28})$') AND (role_code NOT IN ('ACCOUNT_OPERATOR','BILLING_OPERATOR') OR login_id NOT IN ('account_op_0000','billing_op_0000'))),
  CONSTRAINT ck_account_single CHECK ((role_code<>'ROOT' OR login_id='root') AND (role_code<>'CENTRAL_MASTER' OR login_id='central_master'))
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON account FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE account IS '로그인 주체 한 명 · F-ACC-01, F-ACC-02, F-ACC-03, F-ACC-04, F-ACC-05, F-ACC-06, F-ACC-07, F-ACC-08, F-ACC-09, F-ACC-11, F-ACC-12, F-ACC-13, F-ACC-14, F-ACC-15, F-ACC-16, F-ACC-17, F-ACC-18, F-ACC-20, F-ACC-21, F-ACC-22, F-ACC-23, F-ACC-24, F-ACC-25, F-ACC-26, F-ACC-27, F-ACC-28, F-ACC-29, F-ACC-30 · D-ACC-01 · D-ACC-02 · D-ACC-03 · D-ACC-05 · D-ACC-15 · D-ACC-26 · D-ACC-27 · D-ACC-36 · D-ACC-46';
COMMENT ON COLUMN account.account_id IS '시민이면 회원 번호, 직원이면 계정 번호';
COMMENT ON COLUMN account.role_code IS '고정 유형';
COMMENT ON COLUMN account.tenant_id IS 'Tenant 소속, 중앙·시민은 없음';
COMMENT ON COLUMN account.login_id IS '직원 고정 로그인 ID 또는 시민 아이디(소문자로 저장. 첫 로그인 전·탈퇴는 NULL)';
COMMENT ON COLUMN account.status IS '계정 상태';
COMMENT ON COLUMN account.password_hash IS 'Argon2id PHC 문자열, 시민은 첫 로그인 전·탈퇴 시 없음';
COMMENT ON COLUMN account.credential_version IS '비밀번호 등 자격 변경 순번';
COMMENT ON COLUMN account.state_version IS '계정 전파 버전, 기사 정보 변경 포함';
COMMENT ON COLUMN account.session_version IS '계정별 로그인 세대';
COMMENT ON COLUMN account.record_no IS 'Redis 반영 순서, 로그아웃 뒤에도 유지';
COMMENT ON COLUMN account.is_change_required IS '최초 변경 필요';
COMMENT ON COLUMN account.temporary_expires_at IS '임시 비밀번호 만료';
COMMENT ON COLUMN account.stop_reason IS '중지 구분';
COMMENT ON COLUMN account.joined_at IS '정상 가입 시각. 이관 첫 로그인은 계정 잠금 뒤 한 번 정한 확정 시각으로 허용 여부와 건별 완료를 판정한다(D-ACC-80)';
COMMENT ON COLUMN account.withdrawn_at IS '탈퇴 확정 시각';
COMMENT ON COLUMN account.created_at IS '생성 시각';
COMMENT ON COLUMN account.updated_at IS '최종 변경 시각';
COMMENT ON CONSTRAINT uq_account_area ON account IS 'D 02 · 구현 제안 · 기사 요청 관할 대조';
COMMENT ON CONSTRAINT uq_account_role ON account IS 'D 15 · 구현 제안 · 역할별 하위 데이터 연결';

-- 전국 번호 검색 버전 한 건. 두 Pod가 같은 버전의 키를 준비한 뒤에만 쓰기를 연다.
CREATE TABLE phone_key_epoch (
  key_version bigint NOT NULL,
  purpose varchar(16) NOT NULL DEFAULT 'PHONE',
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_phone_key_epoch PRIMARY KEY (key_version),
  CONSTRAINT ck_phone_key_epoch_version CHECK (key_version BETWEEN 1 AND 9007199254740991),
  CONSTRAINT ck_phone_key_epoch_purpose CHECK (purpose='PHONE'),
  CONSTRAINT uq_phone_key_epoch_single UNIQUE (purpose)
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON phone_key_epoch FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE phone_key_epoch IS '전국 전화번호 검색 키의 현재 버전 한 건. 비밀키 제외 · D-ACC-77';
COMMENT ON COLUMN phone_key_epoch.key_version IS '검색 키 버전. 최초 1, 전환 시 미사용 상위 버전';
COMMENT ON COLUMN phone_key_epoch.purpose IS '전국 공통 PHONE 하나만 허용';
COMMENT ON COLUMN phone_key_epoch.created_at IS '생성 시각';
COMMENT ON COLUMN phone_key_epoch.updated_at IS '최종 변경 시각';
COMMENT ON CONSTRAINT uq_phone_key_epoch_single ON phone_key_epoch IS 'D-ACC-77 · 서로 다른 버전의 프로필 동시 점유 차단';
INSERT INTO phone_key_epoch(key_version) VALUES (1);
CREATE FUNCTION guard_phone_epoch() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF TG_OP='DELETE' OR NEW.key_version <= OLD.key_version THEN
    RAISE EXCEPTION 'phone search version must advance' USING ERRCODE='23514';
  END IF;
  RETURN NEW;
END;
$$;
CREATE TRIGGER trg_phone_epoch BEFORE UPDATE OR DELETE ON phone_key_epoch FOR EACH ROW EXECUTE FUNCTION guard_phone_epoch();

CREATE TABLE citizen_profile (
  account_id varchar(40) NOT NULL,
  role_code varchar(32) NOT NULL,
  phone_key varchar(64),
  phone_key_version bigint,
  phone_cipher bytea,
  verified_at timestamptz,
  identity_key varchar(64),
  identity_key_version bigint,
  birth_date_key varchar(64),
  birth_date_key_version bigint,
  identity_key_source varchar(16),
  phone_detached_at timestamptz,
  name_cipher bytea,
  birth_date_cipher bytea,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT ck_citizen_profile_cipher CHECK ((phone_cipher IS NULL OR (octet_length(phone_cipher) > 37 AND substring(phone_cipher from 1 for 1)=decode('01','hex'))) AND (name_cipher IS NULL OR (octet_length(name_cipher) > 37 AND substring(name_cipher from 1 for 1)=decode('01','hex')))),
  CONSTRAINT ck_citizen_profile_birth_date_cipher CHECK (birth_date_cipher IS NULL OR (octet_length(birth_date_cipher) > 37 AND substring(birth_date_cipher from 1 for 1)=decode('01','hex'))),
  CONSTRAINT ck_citizen_profile_birth_date CHECK ((birth_date_key IS NOT NULL)=(birth_date_cipher IS NOT NULL AND phone_key IS NOT NULL) AND (birth_date_key IS NULL OR (identity_key IS NOT NULL AND name_cipher IS NOT NULL))),
  CONSTRAINT ck_citizen_profile_phone_key_version CHECK ((phone_key IS NULL)=(phone_key_version IS NULL) AND phone_key ~ '^[0-9a-f]{64}$' AND phone_key_version BETWEEN 1 AND 9007199254740991),
  CONSTRAINT ck_citizen_profile_identity_key_version CHECK ((identity_key IS NULL)=(identity_key_version IS NULL) AND identity_key ~ '^[0-9a-f]{64}$' AND identity_key_version BETWEEN 1 AND 9007199254740991),
  CONSTRAINT ck_citizen_profile_birth_date_key_version CHECK ((birth_date_key IS NULL)=(birth_date_key_version IS NULL) AND birth_date_key ~ '^[0-9a-f]{64}$' AND birth_date_key_version BETWEEN 1 AND 9007199254740991),
  CONSTRAINT fk_citizen_profile_phone_key_epoch FOREIGN KEY (phone_key_version) REFERENCES phone_key_epoch (key_version) ON DELETE RESTRICT DEFERRABLE INITIALLY IMMEDIATE,
  CONSTRAINT pk_citizen_profile PRIMARY KEY (account_id),
  CONSTRAINT ck_citizen_profile_role_code CHECK (role_code IN ('CITIZEN')),
  CONSTRAINT ck_citizen_profile_identity_source CHECK (identity_key_source IN ('CI', 'PHONE_NAME')),
  CONSTRAINT ck_citizen_profile_identity CHECK ((identity_key IS NULL)=(identity_key_source IS NULL)),
  CONSTRAINT ck_citizen_profile_phone CHECK ((phone_key IS NULL)=(phone_cipher IS NULL) AND (phone_key IS NULL)=(phone_detached_at IS NOT NULL) AND (phone_key IS NOT NULL OR (verified_at IS NULL AND identity_key IS NULL AND birth_date_key IS NULL)))
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON citizen_profile FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE citizen_profile IS '파기할 시민 식별 정보 · F-ACC-01, F-ACC-02, F-ACC-06, F-ACC-08, F-ACC-09, F-ACC-21, F-ACC-24, F-ACC-26, F-ACC-29, F-ACC-30 · D-ACC-12 · D-ACC-21 · D-ACC-27 · D-ACC-39 · D-ACC-40';
COMMENT ON COLUMN citizen_profile.account_id IS '회원';
COMMENT ON COLUMN citizen_profile.role_code IS '하위 유형 검증';
COMMENT ON COLUMN citizen_profile.phone_key IS '010 번호 검색값(HMAC). 첫 로그인 전 이관 계정까지 한 번호에 한 계정';
COMMENT ON COLUMN citizen_profile.phone_key_version IS '전국 전화번호 검색 키 버전. 번호가 떼이면 NULL';
COMMENT ON COLUMN citizen_profile.phone_cipher IS '전화번호 암호문. 번호가 떼이면 NULL';
COMMENT ON COLUMN citizen_profile.name_cipher IS '회원이 입력한 이름 암호문. 첫 로그인 전에는 비움';
COMMENT ON COLUMN citizen_profile.created_at IS '생성 시각';
COMMENT ON COLUMN citizen_profile.updated_at IS '최종 변경 시각';
COMMENT ON COLUMN citizen_profile.verified_at IS '번호 확인 시각. 미확인이어도 저장된 번호는 중복 등록 불가';
COMMENT ON COLUMN citizen_profile.identity_key IS '정규화 번호와 공백을 뺀 이름의 HMAC. 생년월일은 별도 대조';
COMMENT ON COLUMN citizen_profile.identity_key_version IS '이름 대조용 HMAC 키 버전. 대조값이 없으면 NULL';
COMMENT ON COLUMN citizen_profile.birth_date_cipher IS '회원이 입력한 생년월일 암호문. 첫 로그인 전·기존 미보완 회원은 NULL';
COMMENT ON COLUMN citizen_profile.birth_date_key IS '정규화 번호와 생년월일의 HMAC. 번호 분리 시 NULL';
COMMENT ON COLUMN citizen_profile.birth_date_key_version IS '생년월일 대조용 HMAC 키 버전. 대조값이 없으면 NULL';
COMMENT ON COLUMN citizen_profile.identity_key_source IS '이름 대조값 출처 PHONE_NAME. CI는 향후 도입';
COMMENT ON COLUMN citizen_profile.phone_detached_at IS '과거 번호 분리 시각. 가입 거절 시 변경 없음, 재등록 시 NULL';
CREATE UNIQUE INDEX uq_citizen_profile_phone ON citizen_profile (phone_key) WHERE phone_key IS NOT NULL;
COMMENT ON INDEX uq_citizen_profile_phone IS 'D-ACC-57·63 · 첫 로그인 전·가입 처리 중·정상·탈퇴 처리 중 계정 전체에 전화번호 하나당 한 계정. 인증만으로 기존 번호를 분리하지 않음';

CREATE TABLE staff_contact (
  contact_id bigint GENERATED ALWAYS AS IDENTITY NOT NULL,
  account_id varchar(40) NOT NULL,
  tenant_id varchar(3),
  role_code varchar(32) NOT NULL,
  name_cipher bytea NOT NULL,
  phone_cipher bytea,
  ended_at timestamptz,
  purge_at timestamptz,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT ck_staff_contact_cipher CHECK ((name_cipher IS NULL OR (octet_length(name_cipher) > 37 AND substring(name_cipher from 1 for 1)=decode('01','hex'))) AND (phone_cipher IS NULL OR (octet_length(phone_cipher) > 37 AND substring(phone_cipher from 1 for 1)=decode('01','hex')))),
  CONSTRAINT pk_staff_contact PRIMARY KEY (contact_id),
  CONSTRAINT ck_staff_contact_tenant_id CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000'),
  CONSTRAINT ck_staff_contact_role_code CHECK (role_code IN ('ROOT', 'CENTRAL_MASTER', 'CENTRAL_GENERAL', 'TENANT_MASTER', 'TENANT_GENERAL', 'DRIVER', 'BILLING_OPERATOR', 'ACCOUNT_OPERATOR')),
  CONSTRAINT ck_staff_contact_area CHECK ((role_code IN ('TENANT_MASTER','TENANT_GENERAL','DRIVER'))=(tenant_id IS NOT NULL))
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON staff_contact FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE staff_contact IS '현직 및 교체된 담당자 한 명 · F-ACC-03, F-ACC-11, F-ACC-12, F-ACC-13, F-ACC-14, F-ACC-15, F-ACC-16, F-ACC-18, F-ACC-23, F-ACC-28 · D-ACC-04 · D-ACC-11 · D-ACC-15';
COMMENT ON COLUMN staff_contact.contact_id IS '이력 키';
COMMENT ON COLUMN staff_contact.account_id IS '직원';
COMMENT ON COLUMN staff_contact.tenant_id IS '지역 직원의 관할';
COMMENT ON COLUMN staff_contact.role_code IS '직무';
COMMENT ON COLUMN staff_contact.name_cipher IS '이름 암호문';
COMMENT ON COLUMN staff_contact.phone_cipher IS '기사 연락처 암호문, 중복 허용';
COMMENT ON COLUMN staff_contact.ended_at IS '교체·운영 종료';
COMMENT ON COLUMN staff_contact.purge_at IS '승인된 파기 예정';
COMMENT ON COLUMN staff_contact.created_at IS '생성 시각';
COMMENT ON COLUMN staff_contact.updated_at IS '최종 변경 시각';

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

CREATE TABLE social_link (
  provider varchar(32) NOT NULL,
  subject_key varchar(64) NOT NULL,
  account_id varchar(40) NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_social_link PRIMARY KEY (provider,subject_key),
  CONSTRAINT ck_social_link_provider CHECK (provider IN ('KAKAO', 'NAVER')),
  CONSTRAINT uq_social_link_provider UNIQUE (account_id,provider)
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON social_link FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE social_link IS '제공자별 로그인 수단 · F-ACC-02, F-ACC-08, F-ACC-09, F-ACC-24, F-ACC-26, F-ACC-27 · D-ACC-12 · D-ACC-27 · D-ACC-35';
COMMENT ON COLUMN social_link.provider IS '로그인 제공자';
COMMENT ON COLUMN social_link.subject_key IS '제공자 식별자 검색값';
COMMENT ON COLUMN social_link.account_id IS '연결된 시민. 비밀번호 재확인 후 선택한 제공자 연결만 삭제';
COMMENT ON COLUMN social_link.created_at IS '생성 시각';
COMMENT ON COLUMN social_link.updated_at IS '최종 변경 시각';
COMMENT ON CONSTRAINT uq_social_link_provider ON social_link IS 'D 35 · 구현 제안 · 제공자별 연결 중복 방지';

CREATE TABLE staff_request (
  record_id bigint GENERATED ALWAYS AS IDENTITY NOT NULL,
  action varchar(32) NOT NULL,
  actor_id varchar(40) NOT NULL,
  tenant_id varchar(3),
  request_id varchar(40) NOT NULL,
  input_hash varchar(64) NOT NULL,
  target_id varchar(40),
  status varchar(32) NOT NULL,
  result_code text,
  function_code varchar(12) NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_staff_request PRIMARY KEY (record_id),
  CONSTRAINT ck_staff_request_action CHECK (action IN ('ISSUE_ADMIN', 'ISSUE_DRIVER', 'ISSUE_MASTER', 'REPLACE', 'REISSUE', 'STOP', 'RESUME')),
  CONSTRAINT ck_staff_request_tenant_id CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000'),
  CONSTRAINT ck_staff_request_status CHECK (status IN ('PENDING', 'DONE', 'REJECTED')),
  CONSTRAINT ck_staff_request_master CHECK (action<>'ISSUE_MASTER' OR (tenant_id IS NOT NULL AND request_id=tenant_id)),
  CONSTRAINT ck_staff_request_target CHECK (status<>'DONE' OR target_id IS NOT NULL),
  CONSTRAINT ck_staff_request_functional CHECK ((function_code='F-ACC-11' AND action='ISSUE_ADMIN') OR (function_code='F-ACC-14' AND action='ISSUE_DRIVER') OR (function_code='F-ACC-18' AND action='ISSUE_MASTER') OR (function_code='F-ACC-13' AND action IN ('REPLACE','REISSUE','STOP','RESUME')) OR (function_code='F-ACC-16' AND action IN ('REISSUE','RESUME','REPLACE')))
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON staff_request FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE staff_request IS '최초 입력 대조 및 확정 결과 · F-ACC-11, F-ACC-13, F-ACC-14, F-ACC-16, F-ACC-18 · D-ACC-02 · D-ACC-03 · D-ACC-04 · D-ACC-11 · D-ACC-15 · D-ACC-46';
COMMENT ON COLUMN staff_request.record_id IS '내부 접수 번호';
COMMENT ON COLUMN staff_request.action IS '처리 종류';
COMMENT ON COLUMN staff_request.actor_id IS '요청자';
COMMENT ON COLUMN staff_request.tenant_id IS '대상 관할';
COMMENT ON COLUMN staff_request.request_id IS '순번형 발급·변경 요청 번호, 대표 발급은 지자체 번호';
COMMENT ON COLUMN staff_request.input_hash IS '최초 입력 대조값, 비밀번호 제외';
COMMENT ON COLUMN staff_request.target_id IS '발급·변경된 계정';
COMMENT ON COLUMN staff_request.status IS '확정 결과, 임시 비밀번호 보관 금지';
COMMENT ON COLUMN staff_request.result_code IS '실패·완료 근거 코드';
COMMENT ON COLUMN staff_request.function_code IS '요청 기능 ID (F-ACC-11·13·14·16·18)';
COMMENT ON COLUMN staff_request.created_at IS '생성 시각';
COMMENT ON COLUMN staff_request.updated_at IS '최종 변경 시각';

CREATE TABLE phone_challenge (
  challenge_id varchar(40) NOT NULL,
  phone_key varchar(64) NOT NULL,
  phone_key_version bigint NOT NULL,
  purpose varchar(32) NOT NULL,
  account_id varchar(40),
  credential_version bigint,
  binding_hash varchar(64) NOT NULL,
  message_cipher bytea,
  attempt_count integer NOT NULL DEFAULT 0,
  expires_at timestamptz NOT NULL,
  verified_at timestamptz,
  used_at timestamptz,
  invalidated_at timestamptz,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  installation_cipher bytea,
  installation_nonces jsonb,
  CONSTRAINT ck_phone_challenge_installation CHECK (
    (installation_cipher IS NULL AND installation_nonces IS NULL) OR
    (installation_cipher IS NOT NULL AND purpose IN ('RESET','FIND_ID','RECOVERY')
      AND octet_length(installation_cipher)>37 AND substring(installation_cipher from 1 for 1)=decode('01','hex')
      AND (installation_nonces IS NULL OR jsonb_typeof(installation_nonces)='array'))),
  CONSTRAINT ck_phone_challenge_cipher CHECK ((message_cipher IS NULL OR (octet_length(message_cipher) > 37 AND substring(message_cipher from 1 for 1)=decode('01','hex')))),
  CONSTRAINT ck_phone_challenge_phone_key_version CHECK (phone_key ~ '^[0-9a-f]{64}$' AND phone_key_version BETWEEN 1 AND 9007199254740991),
  CONSTRAINT pk_phone_challenge PRIMARY KEY (challenge_id),
  CONSTRAINT fk_phone_challenge_account FOREIGN KEY (account_id) REFERENCES account (account_id) ON DELETE RESTRICT,
  CONSTRAINT ck_phone_challenge_purpose CHECK (purpose IN ('SIGNUP','RESET','FIRST_LOGIN','CHANGE','RECOVERY','FIND_ID')),
  CONSTRAINT ck_phone_challenge_subject CHECK ((account_id IS NULL)=(credential_version IS NULL) AND (credential_version IS NULL OR credential_version BETWEEN 0 AND 9007199254740991)),
  CONSTRAINT ck_phone_challenge_lifetime CHECK (expires_at=created_at+interval '5 minutes' AND attempt_count BETWEEN 0 AND 5 AND (verified_at IS NULL OR (verified_at>=created_at AND verified_at<expires_at AND attempt_count<5)) AND (used_at IS NULL OR (verified_at IS NOT NULL AND used_at>=verified_at AND used_at<expires_at AND invalidated_at IS NULL)) AND (message_cipher IS NOT NULL OR num_nonnulls(verified_at,invalidated_at)>0))
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON phone_challenge FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE phone_challenge IS 'Octomo 인증 요청 및 일회용 확인 · F-ACC-01·06·24·30·32·33·36';
COMMENT ON COLUMN phone_challenge.challenge_id IS '인증 요청 번호 verificationId. 첫 로그인 전 계정 파기 또는 탈퇴 확정 시 한도 집계용 임의 번호로 교체';
COMMENT ON COLUMN phone_challenge.phone_key IS '정규화 전화번호 검색값';
COMMENT ON COLUMN phone_challenge.phone_key_version IS '발급 당시 검색 키 버전. 유효 기간과 한도 대조에 사용';
COMMENT ON COLUMN phone_challenge.purpose IS '인증 목적(SIGNUP, RESET, FIRST_LOGIN, CHANGE, RECOVERY, FIND_ID)';
COMMENT ON COLUMN phone_challenge.account_id IS '기존 계정';
COMMENT ON COLUMN phone_challenge.credential_version IS '해당 계정의 자격 버전';
COMMENT ON COLUMN phone_challenge.binding_hash IS '흐름·기기·대상 또는 원천 요청 결합값';
COMMENT ON COLUMN phone_challenge.message_cipher IS '문자 본문 암호문. FIND_ID와 RESET은 발신 번호도 함께 암호화하고 확인·무효화·만료 시 제거';
COMMENT ON COLUMN phone_challenge.attempt_count IS '실패 횟수';
COMMENT ON COLUMN phone_challenge.expires_at IS '요청 5분 후';
COMMENT ON COLUMN phone_challenge.verified_at IS '일치 응답';
COMMENT ON COLUMN phone_challenge.used_at IS '개별 업무에서 소비';
COMMENT ON COLUMN phone_challenge.invalidated_at IS '교체 또는 취소';
COMMENT ON COLUMN phone_challenge.created_at IS '생성 시각';
COMMENT ON COLUMN phone_challenge.updated_at IS '최종 변경 시각';
COMMENT ON COLUMN phone_challenge.installation_cipher IS '발급한 설치 공개키와 절차 식별값의 암호문. 설치 검증을 켠 RESET·FIND_ID·RECOVERY만 사용';
COMMENT ON COLUMN phone_challenge.installation_nonces IS '접수한 설치 서명 nonce의 요청별 SHA-256 대조값 배열. 만료 정리·계정 분리 시 암호문과 함께 파기';
CREATE INDEX ix_phone_challenge_quota ON phone_challenge (phone_key_version,phone_key,purpose,created_at);
COMMENT ON INDEX ix_phone_challenge_quota IS '시도 제한';

-- 확정한 인증 근거는 재사용할 수 없다. 앱의 조건부 갱신과 함께 사용한다.
CREATE FUNCTION guard_phone_secret() RETURNS trigger LANGUAGE plpgsql SET search_path=central_account,pg_catalog AS $$
BEGIN
  IF TG_TABLE_NAME='recovery_code' THEN
    IF OLD.code_hash IS NULL OR NEW.code_hash IS NOT NULL OR (NEW.account_id,NEW.code_id) IS DISTINCT FROM (OLD.account_id,OLD.code_id)
    THEN RAISE EXCEPTION 'recovery code is single-use' USING ERRCODE='23514'; END IF;
  ELSIF OLD.account_id IS NOT NULL AND NEW.account_id IS NULL THEN
    -- F-ACC-29 A1, F-ACC-09·26. 이관 건과 프로필을 정리한 뒤 문자 한도만 보존한다.
    IF NOT EXISTS (SELECT FROM account a WHERE a.account_id=OLD.account_id AND a.role_code='CITIZEN'
          AND (a.status='FIRST_LOGIN' OR (a.status='WITHDRAWN' AND EXISTS (
            SELECT FROM withdrawal_request w WHERE w.account_id=a.account_id AND w.status='CONFIRMED'
              AND w.confirmed_at=a.withdrawn_at))))
       OR EXISTS (SELECT FROM citizen_profile WHERE account_id=OLD.account_id)
       OR EXISTS (SELECT FROM migration_request WHERE account_id=OLD.account_id AND status<>'CLOSED')
    THEN RAISE EXCEPTION 'invalid challenge detachment' USING ERRCODE='23514'; END IF;
    -- 사용·무효화 여부와 관계없이 원래 번호 검색값·버전·목적·발급 시각으로만 집계한다.
    NEW:=OLD;
    NEW.challenge_id:=gen_random_uuid()::text;
    NEW.account_id:=NULL;
    NEW.credential_version:=NULL;
    NEW.binding_hash:='';
    NEW.installation_cipher:=NULL;
    NEW.installation_nonces:=NULL;
    NEW.message_cipher:=NULL;
    NEW.attempt_count:=0;
    NEW.verified_at:=NULL;
    NEW.used_at:=NULL;
    NEW.invalidated_at:=clock_timestamp();
  ELSIF NEW.installation_cipher IS DISTINCT FROM OLD.installation_cipher
     OR NEW.installation_nonces IS DISTINCT FROM OLD.installation_nonces THEN
    -- R-ACC-04. 인증 상태와 별개로 접수한 nonce만 추가하거나 만료한 설치 자료만 파기한다.
    IF OLD.installation_cipher IS NULL
       OR (to_jsonb(NEW) - ARRAY['installation_cipher','installation_nonces'])
          IS DISTINCT FROM (to_jsonb(OLD) - ARRAY['installation_cipher','installation_nonces'])
    THEN RAISE EXCEPTION 'invalid installation transition' USING ERRCODE='23514'; END IF;
    IF NEW.installation_cipher IS NULL AND NEW.installation_nonces IS NULL AND clock_timestamp()>=OLD.expires_at THEN
      IF OLD.message_cipher IS NOT NULL THEN
        NEW.message_cipher:=NULL;
        NEW.invalidated_at:=clock_timestamp();
      END IF;
    ELSIF NEW.installation_cipher IS DISTINCT FROM OLD.installation_cipher OR NEW.installation_nonces IS NULL
       OR NOT NEW.installation_nonces @> coalesce(OLD.installation_nonces,'[]'::jsonb)
    THEN RAISE EXCEPTION 'invalid installation proof' USING ERRCODE='23514';
    -- 행이 바뀌지 않은 채 잠금 대기 중 기한을 넘긴 경우에도 서명을 접수하지 않는다.
    ELSIF clock_timestamp()>=OLD.expires_at THEN RETURN NULL;
    END IF;
  ELSE
    IF (NEW.challenge_id,NEW.phone_key,NEW.phone_key_version,NEW.purpose,NEW.account_id,NEW.credential_version,NEW.binding_hash,NEW.expires_at)
       IS DISTINCT FROM (OLD.challenge_id,OLD.phone_key,OLD.phone_key_version,OLD.purpose,OLD.account_id,OLD.credential_version,OLD.binding_hash,OLD.expires_at)
       OR OLD.invalidated_at IS NOT NULL OR OLD.used_at IS NOT NULL OR NEW.attempt_count<OLD.attempt_count
       OR (OLD.verified_at IS NOT NULL AND NEW.verified_at IS DISTINCT FROM OLD.verified_at)
       OR (NEW.message_cipher IS NOT NULL AND NEW.message_cipher IS DISTINCT FROM OLD.message_cipher)
       OR ((NEW.used_at IS NOT NULL OR (NEW.verified_at IS NOT NULL AND OLD.verified_at IS NULL))
           AND (clock_timestamp()>=OLD.expires_at OR OLD.attempt_count>=5))
    THEN RAISE EXCEPTION 'invalid challenge transition' USING ERRCODE='23514'; END IF;
    IF NEW.attempt_count=5 OR NEW.invalidated_at IS NOT NULL OR NEW.verified_at IS NOT NULL THEN NEW.message_cipher:=NULL; END IF;
    IF NEW.attempt_count=5 THEN NEW.invalidated_at:=clock_timestamp(); END IF;
  END IF;
  RETURN NEW;
END $$;
-- 과거 인증은 원래 버전으로 한도를 계산한다. 새 인증만 현행 버전을 강제한다.
CREATE FUNCTION check_challenge_epoch() RETURNS trigger LANGUAGE plpgsql SET search_path=central_account,pg_catalog AS $$
BEGIN
  PERFORM 1 FROM phone_key_epoch WHERE key_version=NEW.phone_key_version FOR SHARE;
  IF NOT FOUND THEN RAISE EXCEPTION 'stale phone challenge version' USING ERRCODE='23514'; END IF;
  RETURN NEW;
END;
$$;
CREATE TRIGGER trg_challenge_epoch BEFORE INSERT ON phone_challenge FOR EACH ROW EXECUTE FUNCTION check_challenge_epoch();
CREATE TRIGGER trg_phone_secret BEFORE UPDATE ON phone_challenge FOR EACH ROW EXECUTE FUNCTION guard_phone_secret();

CREATE TABLE signup_proof (
  proof_hash varchar(64) NOT NULL,
  proof_type varchar(32) NOT NULL,
  status varchar(32) NOT NULL,
  subject_key varchar(64) NOT NULL,
  identity_cipher bytea,
  account_id varchar(40),
  signup_request_id varchar(40),
  flow_id varchar(40),
  presentation_id varchar(40),
  input_hash varchar(64),
  selection jsonb,
  pending_cipher bytea,
  expires_at timestamptz NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT ck_signup_proof_cipher CHECK ((identity_cipher IS NULL OR (octet_length(identity_cipher) > 37 AND substring(identity_cipher from 1 for 1)=decode('01','hex'))) AND (pending_cipher IS NULL OR (octet_length(pending_cipher) > 37 AND substring(pending_cipher from 1 for 1)=decode('01','hex')))),
  CONSTRAINT pk_signup_proof PRIMARY KEY (proof_hash),
  CONSTRAINT ck_signup_proof_proof_type CHECK (proof_type IN ('PHONE', 'FIRST_LOGIN', 'REPHONE')),
  CONSTRAINT ck_signup_proof_status CHECK (status IN ('ISSUED', 'IN_USE', 'USED', 'INVALID')),
  CONSTRAINT ck_signup_proof_used CHECK (status NOT IN ('IN_USE','USED') OR (account_id IS NOT NULL AND signup_request_id IS NOT NULL AND flow_id IS NOT NULL AND presentation_id IS NOT NULL AND input_hash IS NOT NULL AND selection IS NOT NULL)),
  CONSTRAINT ck_signup_proof_owner CHECK (proof_type NOT IN ('FIRST_LOGIN','REPHONE') OR account_id IS NOT NULL)
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON signup_proof FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE signup_proof IS '일회 확인값 한 건 · F-ACC-01, F-ACC-02, F-ACC-03, F-ACC-24, F-ACC-30, F-ACC-32 · D-ACC-12 · D-ACC-20 · D-ACC-28 · D-ACC-40';
COMMENT ON COLUMN signup_proof.proof_hash IS '가입 증표, 첫 로그인 확인값 또는 번호 재인증 확인값(REPHONE) 검증용';
COMMENT ON COLUMN signup_proof.proof_type IS '발급 근거(PHONE, FIRST_LOGIN, REPHONE)';
COMMENT ON COLUMN signup_proof.status IS '사용 상태';
COMMENT ON COLUMN signup_proof.subject_key IS '검증한 전화번호 대조';
COMMENT ON COLUMN signup_proof.identity_cipher IS '사용 전 필요한 인증 참조 암호문';
COMMENT ON COLUMN signup_proof.account_id IS '가입 중 또는 이관 대상 회원';
COMMENT ON COLUMN signup_proof.signup_request_id IS '가입 요청 번호. 첫 로그인 결과는 first_login_application에서 복구';
COMMENT ON COLUMN signup_proof.flow_id IS '가입 절차 식별값';
COMMENT ON COLUMN signup_proof.presentation_id IS 'Policy 제시 목록';
COMMENT ON COLUMN signup_proof.input_hash IS '최초 신청과 재시도 비교';
COMMENT ON COLUMN signup_proof.selection IS '버전·항목별 제출 원본';
COMMENT ON COLUMN signup_proof.pending_cipher IS '첫 로그인 확정 전 본인이 입력한 이름·생년월일의 임시 암호문. 평문 비밀번호 제외';
COMMENT ON COLUMN signup_proof.expires_at IS '사용 기한';
COMMENT ON COLUMN signup_proof.created_at IS '생성 시각';
COMMENT ON COLUMN signup_proof.updated_at IS '최종 변경 시각';

CREATE TABLE login_session (
  account_id varchar(40) NOT NULL,
  tenant_id varchar(3),
  session_id varchar(40) NOT NULL,
  session_version bigint NOT NULL,
  record_no bigint NOT NULL,
  login_state_version bigint,
  refresh_hash varchar(64),
  login_at timestamptz NOT NULL,
  absolute_expires_at timestamptz NOT NULL,
  is_auto_login boolean NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_login_session PRIMARY KEY (account_id),
  CONSTRAINT ck_login_session_tenant_id CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000'),
  CONSTRAINT ck_login_session_session_version_range CHECK (session_version BETWEEN 0 AND 9007199254740991),
  CONSTRAINT ck_login_session_record_no_range CHECK (record_no BETWEEN 0 AND 9007199254740991),
  CONSTRAINT ck_login_session_login_state_version_range CHECK (login_state_version BETWEEN 0 AND 9007199254740991),
  CONSTRAINT uq_login_session_session UNIQUE (session_id),
  CONSTRAINT ck_login_session_expiry CHECK (absolute_expires_at>login_at)
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON login_session FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE login_session IS '현재 세션 · F-ACC-03, F-ACC-04, F-ACC-05, F-ACC-07, F-ACC-09, F-ACC-20, F-ACC-23, F-ACC-27 · D-ACC-01 · D-ACC-09 · D-ACC-34 · D-ACC-36 · D-ACC-46';
COMMENT ON COLUMN login_session.account_id IS '로그인 주체';
COMMENT ON COLUMN login_session.tenant_id IS '지역 직원의 관할';
COMMENT ON COLUMN login_session.session_id IS 'Gateway·Notification 전달 키';
COMMENT ON COLUMN login_session.session_version IS '로그인 당시 세대';
COMMENT ON COLUMN login_session.record_no IS '갱신·종료 대조 순번';
COMMENT ON COLUMN login_session.login_state_version IS '청구 담당자 로그인 당시 상태 버전';
COMMENT ON COLUMN login_session.refresh_hash IS '갱신 수단 검증값';
COMMENT ON COLUMN login_session.login_at IS '로그인 성공 시각';
COMMENT ON COLUMN login_session.absolute_expires_at IS '절대 만료, 토큰 재발급으로 연장 금지';
COMMENT ON COLUMN login_session.is_auto_login IS '시민 자동 로그인 선택';
COMMENT ON COLUMN login_session.created_at IS '생성 시각';
COMMENT ON COLUMN login_session.updated_at IS '최종 변경 시각';
COMMENT ON CONSTRAINT uq_login_session_session ON login_session IS 'D 01 · 구현 제안 · 세션 단일 계정 귀속';

CREATE TABLE withdrawal_request (
  withdrawal_id varchar(40) NOT NULL,
  account_id varchar(40) NOT NULL,
  receipt_hash varchar(64) NOT NULL,
  receipt_expires_at timestamptz NOT NULL,
  accepted_at timestamptz NOT NULL,
  is_forfeit_agreed boolean NOT NULL,
  consent_scope text NOT NULL,
  status varchar(32) NOT NULL,
  rental_lock varchar(32) NOT NULL,
  billing_lock varchar(32) NOT NULL,
  reject_reason varchar(32),
  confirmed_at timestamptz,
  next_check_at timestamptz,
  check_count integer NOT NULL DEFAULT 0,
  first_deadline timestamptz NOT NULL,
  first_retry_at timestamptz NOT NULL,
  manual_at timestamptz,
  alert_event_id uuid,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_withdrawal_request PRIMARY KEY (withdrawal_id),
  CONSTRAINT ck_withdrawal_request_status CHECK (status IN ('PENDING', 'CONFIRMED', 'RESTORED')),
  CONSTRAINT ck_withdrawal_request_rental_lock CHECK (rental_lock IN ('WAITING', 'APPROVED', 'REJECTED', 'UNKNOWN')),
  CONSTRAINT ck_withdrawal_request_billing_lock CHECK (billing_lock IN ('WAITING', 'APPROVED', 'REJECTED', 'UNKNOWN')),
  CONSTRAINT ck_withdrawal_request_check_count_range CHECK (check_count >= 0),
  CONSTRAINT uq_withdrawal_request_receipt UNIQUE (receipt_hash),
  CONSTRAINT ck_withdrawal_request_consent CHECK (is_forfeit_agreed),
  CONSTRAINT ck_withdrawal_request_confirmed CHECK ((status='CONFIRMED')=(confirmed_at IS NOT NULL) AND (status<>'CONFIRMED' OR (rental_lock='APPROVED' AND billing_lock='APPROVED' AND is_forfeit_agreed))),
  CONSTRAINT ck_withdrawal_request_reason CHECK ((status='RESTORED')=(reject_reason IS NOT NULL)),
  CONSTRAINT ck_withdrawal_request_category CHECK (reject_reason IN ('REQUEST_IN_PROGRESS','RENTAL_IN_PROGRESS','FEE_PENDING','PAYMENT_ARREARS','REFUND_IN_PROGRESS')),
  CONSTRAINT ck_withdrawal_request_deadline CHECK (first_deadline>=accepted_at AND first_retry_at=first_deadline+interval '2 minutes'),
  CONSTRAINT ck_withdrawal_request_manual CHECK (check_count<=10 AND (manual_at IS NULL)=(alert_event_id IS NULL) AND (manual_at IS NULL OR (check_count=10 AND next_check_at IS NULL)) AND (check_count<10 OR status<>'PENDING' OR manual_at IS NOT NULL))
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON withdrawal_request FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE withdrawal_request IS '시민의 탈퇴 시도 · F-ACC-09, F-ACC-10, F-ACC-24, F-ACC-26 · D-ACC-14 · D-ACC-17 · D-ACC-25 · D-ACC-32 · D-ACC-33 · D-ACC-38 · D-ACC-45 · D-ACC-47';
COMMENT ON COLUMN withdrawal_request.withdrawal_id IS '탈퇴 요청 번호';
COMMENT ON COLUMN withdrawal_request.account_id IS '회원';
COMMENT ON COLUMN withdrawal_request.receipt_hash IS '결과 조회 증표 검증값';
COMMENT ON COLUMN withdrawal_request.receipt_expires_at IS '접수한 탈퇴의 결과 조회 기한. 접수부터 24시간 미만';
COMMENT ON COLUMN withdrawal_request.accepted_at IS '접수 시각';
COMMENT ON COLUMN withdrawal_request.is_forfeit_agreed IS '이용권·지연 적립·환불 복구·미완료 이관 소멸 동의';
COMMENT ON COLUMN withdrawal_request.consent_scope IS '동의 문안 버전';
COMMENT ON COLUMN withdrawal_request.status IS '처리 상태';
COMMENT ON COLUMN withdrawal_request.rental_lock IS '중앙 Rental 판정';
COMMENT ON COLUMN withdrawal_request.billing_lock IS 'Billing 판정';
COMMENT ON COLUMN withdrawal_request.reject_reason IS '원복 시 시민에게 제공할 API-ACC-26 rejectCategory 한 건';
COMMENT ON COLUMN withdrawal_request.confirmed_at IS '최초 확정 시각';
COMMENT ON COLUMN withdrawal_request.next_check_at IS '후속 확인';
COMMENT ON COLUMN withdrawal_request.check_count IS '대조 횟수';
COMMENT ON COLUMN withdrawal_request.first_deadline IS '접수 확정 기준 첫 확인 마감';
COMMENT ON COLUMN withdrawal_request.first_retry_at IS '최초 복구 가능 시각';
COMMENT ON COLUMN withdrawal_request.manual_at IS '수동 확인 대기열 이관 시각';
COMMENT ON COLUMN withdrawal_request.alert_event_id IS '이관과 함께 저장한 ROOT 경보 ID';
COMMENT ON COLUMN withdrawal_request.created_at IS '생성 시각';
COMMENT ON COLUMN withdrawal_request.updated_at IS '최종 변경 시각';
COMMENT ON CONSTRAINT uq_withdrawal_request_receipt ON withdrawal_request IS 'D 17 · 구현 제안 · 증표별 한 건 접수';

CREATE TABLE withdrawal_replay (
  replay_no bigint GENERATED ALWAYS AS IDENTITY NOT NULL,
  withdrawal_id varchar(40) NOT NULL,
  operator_id varchar(40),
  evidence_ref text NOT NULL,
  event_id uuid NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_withdrawal_replay PRIMARY KEY (replay_no),
  CONSTRAINT uq_withdrawal_replay_event UNIQUE (event_id)
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON withdrawal_replay FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE withdrawal_replay IS '충돌 복구 근거 · F-ACC-26 · D-ACC-38 · D-ACC-47';
COMMENT ON COLUMN withdrawal_replay.replay_no IS '이력 순번';
COMMENT ON COLUMN withdrawal_replay.withdrawal_id IS '최초 확정 요청';
COMMENT ON COLUMN withdrawal_replay.operator_id IS '수동 대조한 운영 담당자. 충돌 건(manual_check)을 배정받은 계정';
COMMENT ON COLUMN withdrawal_replay.evidence_ref IS '대조 근거';
COMMENT ON COLUMN withdrawal_replay.event_id IS '재전송 봉투';
COMMENT ON COLUMN withdrawal_replay.created_at IS '생성 시각';
COMMENT ON COLUMN withdrawal_replay.updated_at IS '최종 변경 시각';
COMMENT ON CONSTRAINT uq_withdrawal_replay_event ON withdrawal_replay IS 'D 38 · 구현 제안 · 재전송 추적';

-- F-ACC-09·26, D-ACC-38·51. 최초 결과와 각 지역에 실제로 보낸 참조만 보존한다.
CREATE TABLE withdrawal_result_replay (
  withdrawal_id varchar(40) NOT NULL,
  event_type varchar(60) NOT NULL,
  occurred_at timestamptz NOT NULL,
  payload jsonb NOT NULL,
  last_round integer NOT NULL DEFAULT 0,
  next_replay_at timestamptz,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_withdrawal_result_replay PRIMARY KEY (withdrawal_id),
  CONSTRAINT fk_withdrawal_result_replay_request FOREIGN KEY (withdrawal_id) REFERENCES withdrawal_request (withdrawal_id) ON DELETE RESTRICT,
  CONSTRAINT ck_withdrawal_result_replay_payload CHECK (
    jsonb_typeof(payload)='object' AND (payload->>'withdrawalRequestId') IS NOT DISTINCT FROM withdrawal_id
    AND coalesce(payload->>'userId','')<>''
    AND ((event_type='EV-ACC-03' AND payload - 'userId' - 'withdrawalRequestId'='{}'::jsonb)
      OR (event_type='EV-ACC-04' AND (payload->>'confirmedAt')::timestamptz IS NOT DISTINCT FROM occurred_at
          AND payload - 'userId' - 'withdrawalRequestId' - 'confirmedAt'='{}'::jsonb))),
  CONSTRAINT ck_withdrawal_result_replay_round CHECK (
    last_round BETWEEN 0 AND 9 AND (last_round=9)=(next_replay_at IS NULL))
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON withdrawal_result_replay FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE withdrawal_result_replay IS '탈퇴 결과 자동 재전송 원본과 진행 회차 · F-ACC-09·26 · D-ACC-38';
COMMENT ON COLUMN withdrawal_result_replay.withdrawal_id IS '탈퇴 요청 번호';
COMMENT ON COLUMN withdrawal_result_replay.event_type IS '최초 결과 종류. 원복 EV-ACC-03, 확정 EV-ACC-04';
COMMENT ON COLUMN withdrawal_result_replay.occurred_at IS '최초 원복 또는 확정 시각';
COMMENT ON COLUMN withdrawal_result_replay.payload IS '최초 공통 통지 본문. 지역 참조 제외';
COMMENT ON COLUMN withdrawal_result_replay.last_round IS '마지막으로 아웃박스에 넣은 회차. 최초 0, 종료 9';
COMMENT ON COLUMN withdrawal_result_replay.next_replay_at IS '다음 재전송 시각. 종료 시 NULL';
COMMENT ON COLUMN withdrawal_result_replay.created_at IS '생성 시각';
COMMENT ON COLUMN withdrawal_result_replay.updated_at IS '최종 변경 시각';
-- D-ACC-38 · 도래한 회차만 순서대로 조회
CREATE INDEX ix_withdrawal_result_replay_due ON withdrawal_result_replay (next_replay_at, withdrawal_id)
  WHERE next_replay_at IS NOT NULL;

CREATE TABLE withdrawal_replay_region (
  withdrawal_id varchar(40) NOT NULL,
  tenant_id varchar(3) NOT NULL,
  account_request_ids jsonb NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_withdrawal_replay_region PRIMARY KEY (withdrawal_id, tenant_id),
  CONSTRAINT fk_withdrawal_replay_region_result FOREIGN KEY (withdrawal_id) REFERENCES withdrawal_result_replay (withdrawal_id) ON DELETE RESTRICT,
  CONSTRAINT ck_withdrawal_replay_region_tenant CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000'),
  CONSTRAINT ck_withdrawal_replay_region_refs CHECK (jsonb_typeof(account_request_ids)='array' AND jsonb_array_length(account_request_ids)>0)
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON withdrawal_replay_region FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE withdrawal_replay_region IS '탈퇴 확정 자동 재전송의 최초 지역별 대상 · F-ACC-09·26 · D-ACC-51';
COMMENT ON COLUMN withdrawal_replay_region.withdrawal_id IS '탈퇴 요청 번호';
COMMENT ON COLUMN withdrawal_replay_region.tenant_id IS '최초 확정 통지를 받은 지자체 번호';
COMMENT ON COLUMN withdrawal_replay_region.account_request_ids IS '해당 지역의 최초 계정 요청 번호 목록과 순서';
COMMENT ON COLUMN withdrawal_replay_region.created_at IS '생성 시각';
COMMENT ON COLUMN withdrawal_replay_region.updated_at IS '최종 변경 시각';

CREATE TABLE driver_stop_request (
  stop_id varchar(40) NOT NULL,
  tenant_id varchar(3) NOT NULL,
  driver_id varchar(40) NOT NULL,
  actor_id varchar(40) NOT NULL,
  status varchar(32) NOT NULL,
  reason text NOT NULL,
  confirmed_reason varchar(32),
  result_reason varchar(32),
  load_count integer,
  sent_at timestamptz,
  pending_response_at timestamptz,
  resumed_at timestamptz,
  resume_version bigint,
  next_check_at timestamptz,
  check_count integer NOT NULL DEFAULT 0,
  claim_id varchar(40),
  claim_until timestamptz,
  manual_at timestamptz,
  alert_event_id uuid,
  first_deadline timestamptz NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_driver_stop_request PRIMARY KEY (stop_id),
  CONSTRAINT ck_driver_stop_request_tenant_id CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000'),
  CONSTRAINT ck_driver_stop_request_status CHECK (status IN ('PENDING', 'CONFIRMED', 'RESTORED')),
  CONSTRAINT ck_driver_stop_request_confirmed_reason CHECK (confirmed_reason IS NULL OR (status='CONFIRMED' AND confirmed_reason IN ('ADMIN','TERMINATED'))),
  CONSTRAINT ck_driver_stop_request_reason CHECK ((status='RESTORED')=(result_reason IS NOT NULL) AND result_reason IN ('ON_DUTY','LOADED','OTHER_LOCK')),
  CONSTRAINT ck_driver_stop_request_load CHECK ((result_reason IS NOT DISTINCT FROM 'LOADED')=(load_count IS NOT NULL) AND (load_count IS NULL OR load_count >= 1)),
  CONSTRAINT ck_driver_stop_request_resume_version_range CHECK (resume_version BETWEEN 0 AND 9007199254740991),
  CONSTRAINT ck_driver_stop_request_check_count_range CHECK (check_count >= 0),
  CONSTRAINT ck_driver_stop_request_claim CHECK ((claim_id IS NULL)=(claim_until IS NULL) AND check_count<=10),
  CONSTRAINT ck_driver_stop_request_manual CHECK ((manual_at IS NULL)=(alert_event_id IS NULL)),
  CONSTRAINT ck_driver_stop_request_resume CHECK ((resumed_at IS NULL)=(resume_version IS NULL) AND (resumed_at IS NULL OR status='CONFIRMED')),
  CONSTRAINT uq_driver_stop_request_area UNIQUE (tenant_id,driver_id,stop_id)
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON driver_stop_request FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE driver_stop_request IS '기사 한 명의 중지 시도 · F-ACC-15, F-ACC-16, F-ACC-17, F-ACC-23, F-ACC-25, F-ACC-28 · D-ACC-08 · D-ACC-16 · D-ACC-29 · D-ACC-37 · D-ACC-48';
COMMENT ON COLUMN driver_stop_request.stop_id IS 'FieldOps와 공유하는 중지 요청';
COMMENT ON COLUMN driver_stop_request.tenant_id IS '기사 관할';
COMMENT ON COLUMN driver_stop_request.driver_id IS '기사 계정';
COMMENT ON COLUMN driver_stop_request.actor_id IS '요청자';
COMMENT ON COLUMN driver_stop_request.status IS '처리 상태';
COMMENT ON COLUMN driver_stop_request.reason IS '관리자 중지 사유';
COMMENT ON COLUMN driver_stop_request.confirmed_reason IS '중지 확정 당시 사유. 현장 승인 ADMIN, 운영 종료로 먼저 확정하면 TERMINATED';
COMMENT ON COLUMN driver_stop_request.result_reason IS '거절로 원복된 경우 API-FOP-35 rejectCode';
COMMENT ON COLUMN driver_stop_request.sent_at IS 'FieldOps 최초 전달';
COMMENT ON COLUMN driver_stop_request.pending_response_at IS 'API-ACC-40에서 처음 처리 중 응답을 결정한 시각. 뒤늦은 거절 안내 기준';
COMMENT ON COLUMN driver_stop_request.resumed_at IS '재개된 요청';
COMMENT ON COLUMN driver_stop_request.resume_version IS '재개 당시 계정 버전';
COMMENT ON COLUMN driver_stop_request.next_check_at IS '다음 재확인';
COMMENT ON COLUMN driver_stop_request.check_count IS '재확인 횟수';
COMMENT ON COLUMN driver_stop_request.claim_id IS '선점한 재확인 시도';
COMMENT ON COLUMN driver_stop_request.claim_until IS '시도 기한';
COMMENT ON COLUMN driver_stop_request.manual_at IS '수동 확인 전환';
COMMENT ON COLUMN driver_stop_request.alert_event_id IS '전환과 함께 저장한 ROOT 경보 ID';
COMMENT ON COLUMN driver_stop_request.first_deadline IS '최초 판정 기한';
COMMENT ON COLUMN driver_stop_request.created_at IS '생성 시각';
COMMENT ON COLUMN driver_stop_request.updated_at IS '최종 변경 시각';
COMMENT ON CONSTRAINT uq_driver_stop_request_area ON driver_stop_request IS 'D 08 · 구현 제안 · 제출 관할·기사·요청 일치';

CREATE TABLE tenant_followup (
  tenant_id varchar(3) NOT NULL,
  applied_no bigint NOT NULL,
  latest_no bigint NOT NULL,
  is_ready_confirmed boolean NOT NULL,
  ended_at timestamptz,
  service_opened_at timestamptz,
  pending_work jsonb,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_tenant_followup PRIMARY KEY (tenant_id),
  CONSTRAINT ck_tenant_followup_tenant_id CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000'),
  CONSTRAINT ck_tenant_followup_applied_no_range CHECK (applied_no BETWEEN 0 AND 9007199254740991),
  CONSTRAINT ck_tenant_followup_latest_no_range CHECK (latest_no BETWEEN 0 AND 9007199254740991),
  CONSTRAINT ck_tenant_followup_sequence CHECK (latest_no>=applied_no)
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON tenant_followup FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE tenant_followup IS 'Tenant 반영 지점 · F-ACC-07, F-ACC-18, F-ACC-20, F-ACC-23 · D-ACC-03 · D-ACC-05 · D-ACC-07 · D-ACC-36';
COMMENT ON COLUMN tenant_followup.tenant_id IS 'Tenant 지역';
COMMENT ON COLUMN tenant_followup.applied_no IS '마지막 적용 확정 번호';
COMMENT ON COLUMN tenant_followup.latest_no IS '예약 포함 최신 번호';
COMMENT ON COLUMN tenant_followup.is_ready_confirmed IS '준비 전환 확인';
COMMENT ON COLUMN tenant_followup.ended_at IS '실제 종료 시각';
COMMENT ON COLUMN tenant_followup.service_opened_at IS '서비스 개시 시각. 첫 활성 적용 확정(EV-TNT-02)의 적용 시각을 한 번만 기록. 이관 첫 로그인 허용과 회원별 보관 만료(개시 + 1년 또는 3년)의 기준';
-- F-ACC-23 지자체 상태 변경 반영(D-ACC-90). 키별 자료형과 복구 조건은 Account ERD 3.12를 따른다.
-- 등록 대기에는 masterAccountId·changedAt·eventId·topic·payload를 보존한다. 구버전의 reconfirmedAt은 통지 보존 시 지운다.
-- 준비 확인(ready)이나 종료 처리(closing)로 교체하면 attempts는 0부터 센다. 종료 재시도 10회 뒤에도 계정이 남으면 alerted를 기록한다.
-- 수동 요청 소비 시 대상 종료 번호(manualRetryNo)만 지운다. 요청 순번(manualRevision)은 종료 마감까지 유지한다.
COMMENT ON COLUMN tenant_followup.pending_work IS 'EV-ACC-07 보존·준비 확인·종료 재처리 중 하나. 완료 시 NULL (Account ERD 3.12, D-ACC-90)';
COMMENT ON COLUMN tenant_followup.created_at IS '생성 시각';
COMMENT ON COLUMN tenant_followup.updated_at IS '최종 변경 시각';

CREATE TABLE migration_check (
  check_id varchar(40) NOT NULL,
  tenant_id varchar(3) NOT NULL,
  legacy_org_id varchar(40) NOT NULL,
  service_name text NOT NULL,
  closure_ref text NOT NULL,
  status varchar(32) NOT NULL,
  snapshot_version varchar(40) NOT NULL,
  migration_id varchar(40),
  request_hash varchar(64),
  is_replay_purged boolean NOT NULL DEFAULT false,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_migration_check PRIMARY KEY (check_id),
  CONSTRAINT ck_migration_check_tenant_id CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000'),
  CONSTRAINT ck_migration_check_status CHECK (status IN ('CHECKING', 'DONE', 'FAILED')),
  CONSTRAINT uq_migration_check_version UNIQUE (tenant_id,legacy_org_id,snapshot_version),
  CONSTRAINT uq_migration_check_area UNIQUE (tenant_id,check_id),
  CONSTRAINT ck_migration_check_org CHECK (legacy_org_id ~ '^[A-Z0-9_]{1,40}$'),
  CONSTRAINT ck_migration_check_version CHECK (btrim(snapshot_version)<>'')
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON migration_check FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE migration_check IS '기관 전체 확정본의 검사 · F-ACC-24, F-ACC-29, F-ACC-30 · D-ACC-39 · D-ACC-41 · D-ACC-42';
COMMENT ON COLUMN migration_check.check_id IS '검사 참조';
COMMENT ON COLUMN migration_check.tenant_id IS '원래 지역';
COMMENT ON COLUMN migration_check.legacy_org_id IS 'Integration 기관 코드';
COMMENT ON COLUMN migration_check.service_name IS '기존 서비스명';
COMMENT ON COLUMN migration_check.closure_ref IS '종료 확인 정보';
COMMENT ON COLUMN migration_check.status IS '전체 시스템 검사 상황';
COMMENT ON COLUMN migration_check.migration_id IS 'API-ACC-61에서 검사한 이관 번호. 종전 검사에서 확인하지 못한 경우 NULL';
COMMENT ON COLUMN migration_check.snapshot_version IS 'Integration source_version 원문';
COMMENT ON COLUMN migration_check.is_replay_purged IS '회원 대조값 파기로 전체 결과 재현 불가. 검사 완료 상태와 다른 원천의 유효성은 유지';
COMMENT ON COLUMN migration_check.request_hash IS '사전 검사 요청의 HMAC. 원본·목록 파기 후 동일 요청 재확인용. 종전 검사는 NULL';
COMMENT ON COLUMN migration_check.created_at IS '생성 시각';
COMMENT ON COLUMN migration_check.updated_at IS '최종 변경 시각';
COMMENT ON CONSTRAINT uq_migration_check_version ON migration_check IS 'D 39 · 구현 제안 · 기관과 버전별 검사 한 번';
COMMENT ON CONSTRAINT uq_migration_check_area ON migration_check IS 'D 39 · 구현 제안 · 원천 지역 일치';

CREATE TABLE migration_source (
  source_id varchar(40) NOT NULL,
  tenant_id varchar(3) NOT NULL,
  source_system_id varchar(40) NOT NULL,
  legacy_member_key varchar(64) NOT NULL,
  legacy_member_cipher bytea,
  account_id varchar(40),
  issue_round varchar(40),
  is_closed boolean NOT NULL DEFAULT false,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  phone_cipher bytea,
  name_cipher bytea,
  birth_date_cipher bytea,
  retention_years integer,
  retention_final_id varchar(40),
  retention_previous_id varchar(40),
  retention_source_version varchar(40),
  retention_rechecked_at timestamptz,
  CONSTRAINT ck_migration_source_retention CHECK (
    num_nonnulls(retention_years,retention_final_id,retention_previous_id,retention_source_version) IN (0,4)
    AND retention_years IN (1,3) AND retention_final_id<>retention_previous_id
    AND btrim(retention_final_id)<>'' AND btrim(retention_previous_id)<>''
    AND btrim(retention_source_version)<>''),
  CONSTRAINT ck_migration_source_phone_cipher CHECK (phone_cipher IS NULL OR (octet_length(phone_cipher)>37 AND substring(phone_cipher from 1 for 1)=decode('01','hex'))),
  CONSTRAINT ck_migration_source_name_cipher CHECK (name_cipher IS NULL OR (octet_length(name_cipher)>37 AND substring(name_cipher from 1 for 1)=decode('01','hex'))),
  CONSTRAINT ck_migration_source_birth_date_cipher CHECK (birth_date_cipher IS NULL OR (octet_length(birth_date_cipher)>37 AND substring(birth_date_cipher from 1 for 1)=decode('01','hex'))),
  CONSTRAINT ck_migration_source_contact CHECK (phone_cipher IS NOT NULL OR (name_cipher IS NULL AND birth_date_cipher IS NULL)),
  CONSTRAINT ck_migration_source_cipher CHECK ((legacy_member_cipher IS NULL OR (octet_length(legacy_member_cipher) > 37 AND substring(legacy_member_cipher from 1 for 1)=decode('01','hex')))),
  CONSTRAINT pk_migration_source PRIMARY KEY (source_id),
  CONSTRAINT ck_migration_source_tenant_id CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000'),
  CONSTRAINT uq_migration_source_scope UNIQUE (tenant_id,source_id),
  CONSTRAINT ck_migration_source_system CHECK (source_system_id ~ '^[A-Z0-9_]{1,40}$'),
  CONSTRAINT ck_migration_source_round CHECK (issue_round IS NULL OR btrim(issue_round)<>'')
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON migration_source FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE migration_source IS '원천 회원의 고유 참조 · F-ACC-08, F-ACC-09, F-ACC-23, F-ACC-24, F-ACC-26, F-ACC-29, F-ACC-30 · D-ACC-39 · D-ACC-41 · D-ACC-42 · D-ACC-43';
COMMENT ON COLUMN migration_source.retention_years IS '원천 회원별 보관 연수(1 또는 3). 미수신은 NULL, 연결·만료 판정과 첫 로그인 대조·완료 통지에서 제외';
COMMENT ON COLUMN migration_source.retention_final_id IS '보관 기간을 반영한 최신 종료 확정본 이관 번호(finalId)';
COMMENT ON COLUMN migration_source.retention_previous_id IS '해당 확정본의 직전 이관 번호(previousId). 최초는 마감 명단, 이후는 직전 확정본';
COMMENT ON COLUMN migration_source.retention_source_version IS '기간 산정에 사용한 종료 확정본 버전. 등록 판과 다를 수 있음, 미수신은 NULL';
COMMENT ON COLUMN migration_source.birth_date_cipher IS '기관 회원 생년월일 암호문. 미제공·종전 자료·파기 후 NULL';
COMMENT ON COLUMN migration_source.name_cipher IS '기관 회원 이름 암호문. 미제공·종전 자료·파기 후 NULL';
COMMENT ON COLUMN migration_source.phone_cipher IS '기관 정규화 전화번호 암호문. 사전 검사·종전 자료·파기 후 NULL';
COMMENT ON COLUMN migration_source.source_id IS '내부 원천 참조';
COMMENT ON COLUMN migration_source.tenant_id IS '원래 지역';
COMMENT ON COLUMN migration_source.source_system_id IS 'Integration 원천 시스템 코드';
COMMENT ON COLUMN migration_source.legacy_member_key IS '기존 회원번호의 대조값';
COMMENT ON COLUMN migration_source.legacy_member_cipher IS '원천 반환에 필요한 회원번호 암호문. 종료한 원천은 파기 때 NULL';
COMMENT ON COLUMN migration_source.account_id IS '가입 완료 또는 기관 등록 시 대조를 통과한 회원. 대기·미연결 보류는 NULL';
COMMENT ON COLUMN migration_source.issue_round IS 'Integration issue_seq 원문, 미재사용 보장 시 생략';
COMMENT ON COLUMN migration_source.is_closed IS '원천 회원의 재반영 금지 표식';
COMMENT ON COLUMN migration_source.retention_rechecked_at IS '종전 첫 로그인 뒤 최초 기간을 반영한 원천의 재대조 시각. 그 밖에는 NULL';
COMMENT ON COLUMN migration_source.created_at IS '생성 시각';
COMMENT ON COLUMN migration_source.updated_at IS '최종 변경 시각';
COMMENT ON CONSTRAINT uq_migration_source_scope ON migration_source IS 'D 39 · 구현 제안 · 원천 지역 일치';

CREATE TABLE migration_match (
  check_id varchar(40) NOT NULL,
  source_id varchar(40) NOT NULL,
  tenant_id varchar(3) NOT NULL,
  phone_key varchar(64),
  phone_key_version bigint,
  identity_key varchar(64),
  identity_key_version bigint,
  birth_date_key varchar(64),
  birth_date_key_version bigint,
  result varchar(32) NOT NULL,
  input_hash varchar(64) NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  member_ref_hash varchar(64),
  CONSTRAINT ck_migration_match_phone_key_version CHECK ((phone_key IS NULL)=(phone_key_version IS NULL) AND phone_key ~ '^[0-9a-f]{64}$' AND phone_key_version BETWEEN 1 AND 9007199254740991),
  CONSTRAINT ck_migration_match_identity_key_version CHECK ((identity_key IS NULL)=(identity_key_version IS NULL) AND identity_key ~ '^[0-9a-f]{64}$' AND identity_key_version BETWEEN 1 AND 9007199254740991),
  CONSTRAINT ck_migration_match_birth_date_key_version CHECK ((birth_date_key IS NULL)=(birth_date_key_version IS NULL) AND birth_date_key ~ '^[0-9a-f]{64}$' AND birth_date_key_version BETWEEN 1 AND 9007199254740991),
  CONSTRAINT ck_migration_match_clear_keys CHECK (result<>'CLEAR' OR phone_key IS NOT NULL),
  CONSTRAINT ck_migration_match_contact CHECK (phone_key IS NOT NULL OR (identity_key IS NULL AND birth_date_key IS NULL)),
  CONSTRAINT pk_migration_match PRIMARY KEY (check_id,source_id),
  CONSTRAINT ck_migration_match_tenant_id CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000'),
  CONSTRAINT ck_migration_match_result CHECK (result IN ('CLEAR', 'DUPLICATE', 'INVALID', 'BIRTH_DATE_INVALID', 'CONFLICT')),
  CONSTRAINT uq_migration_match_scope UNIQUE (tenant_id,check_id,source_id),
  CONSTRAINT uq_migration_match_proof UNIQUE (tenant_id,check_id,source_id,input_hash)
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON migration_match FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE migration_match IS '원천별 중복 검사 · F-ACC-24, F-ACC-29 · D-ACC-39 · D-ACC-41 · D-ACC-42';
COMMENT ON COLUMN migration_match.member_ref_hash IS '사전 검사한 회원별 객체 참조의 SHA-256. 원문 파기 뒤 재확인에 사용';
COMMENT ON COLUMN migration_match.check_id IS '전체 검사';
COMMENT ON COLUMN migration_match.source_id IS '원천 회원';
COMMENT ON COLUMN migration_match.tenant_id IS '대상 지역';
COMMENT ON COLUMN migration_match.phone_key IS '기관 전체 정규화 전화번호 비교';
COMMENT ON COLUMN migration_match.phone_key_version IS '사전 검사 시 적용한 전화번호 검색 키 버전';
COMMENT ON COLUMN migration_match.identity_key IS '기관의 정규화 번호와 이름의 HMAC. 이름이 없거나 번호 오류면 NULL';
COMMENT ON COLUMN migration_match.identity_key_version IS '기관 자료의 이름 대조용 HMAC 키 버전';
COMMENT ON COLUMN migration_match.birth_date_key IS '기관의 정규화 번호와 생년월일의 HMAC. 생년월일이 없거나 입력 오류면 NULL';
COMMENT ON COLUMN migration_match.birth_date_key_version IS '기관 자료의 생년월일 대조용 HMAC 키 버전';
COMMENT ON COLUMN migration_match.result IS '사전 검사 결과. 전화번호 필수, 이름·생년월일 선택. 잘못된 생년월일은 BIRTH_DATE_INVALID, CLEAR만 등록';
COMMENT ON COLUMN migration_match.input_hash IS '사전 검사 시 Account가 계산한 회원별 원본 대조값';
COMMENT ON COLUMN migration_match.created_at IS '생성 시각';
COMMENT ON COLUMN migration_match.updated_at IS '최종 변경 시각';
COMMENT ON CONSTRAINT uq_migration_match_scope ON migration_match IS 'D 39 · 구현 제안 · 검사 단위 일치';
COMMENT ON CONSTRAINT uq_migration_match_proof ON migration_match IS 'D 42 · 구현 제안 · 등록 요청의 원본 일치';

CREATE TABLE migration_request (
  request_id varchar(40) NOT NULL,
  tenant_id varchar(3) NOT NULL,
  migration_id varchar(40) NOT NULL,
  check_id varchar(40),
  source_id varchar(40),
  previous_request_id varchar(40),
  input_hash varchar(64),
  first_result varchar(32) NOT NULL,
  first_reason text,
  status varchar(32) NOT NULL,
  account_id varchar(40),
  withdrawal_id varchar(40),
  closed_at timestamptz,
  handover_ref varchar(40),
  received_at timestamptz,
  last_checked_at timestamptz,
  unresolved_reason varchar(24),
  stored_result varchar(16),
  final_result varchar(32),
  original_request_id varchar(40),
  hold_reason varchar(24),
  held_at timestamptz,
  close_reason varchar(24),
  first_login_event_id uuid,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  first_login_completed_at timestamptz,
  close_type varchar(16),
  pass_receipt_id varchar(64),
  CONSTRAINT ck_migration_request_waiting CHECK (
    (status<>'WAITING' OR (check_id IS NOT NULL AND source_id IS NOT NULL AND first_result='WAITING' AND hold_reason IS NULL))
    AND (status NOT IN ('HELD','WAITING') OR (account_id IS NULL AND final_result IS NULL))
    AND (pass_receipt_id IS NULL OR (btrim(pass_receipt_id)<>'' AND final_result IS NOT DISTINCT FROM 'LINKED'
      AND (first_reason IS NOT DISTINCT FROM 'PASS_REQUIRED' OR
        (first_result='WAITING' AND previous_request_id IS NOT NULL AND first_login_completed_at IS NOT NULL))))),
  CONSTRAINT pk_migration_request PRIMARY KEY (request_id),
  CONSTRAINT ck_migration_request_tenant_id CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000'),
  CONSTRAINT ck_migration_request_first_result CHECK (first_result IN ('WAITING','LINKED','CREATED','HELD','REJECTED','UNKNOWN')),
  CONSTRAINT ck_migration_request_status CHECK (status IN ('WAITING','HELD','REGISTERED','CLOSED','RECEIVED')),
  CONSTRAINT uq_migration_request_area UNIQUE (tenant_id,request_id),
  CONSTRAINT uq_migration_request_scope UNIQUE (tenant_id,migration_id,request_id),
  CONSTRAINT uq_migration_request_handover UNIQUE (handover_ref),
  CONSTRAINT ck_migration_request_handover CHECK (num_nonnulls(handover_ref,received_at,last_checked_at,unresolved_reason,stored_result) IN (0,5) AND btrim(handover_ref)<>''),
  CONSTRAINT ck_migration_request_unresolved CHECK (unresolved_reason IN ('NO_RESPONSE','HELD','REF_MISMATCH')),
  CONSTRAINT ck_migration_request_snapshot CHECK (stored_result IN ('WAITING','CREATED','LINKED','HELD','REJECTED','CLOSED','NONE') AND (stored_result<>'NONE' OR (first_result='UNKNOWN' AND status IN ('RECEIVED','CLOSED') AND account_id IS NULL AND final_result IS NULL))),
  CONSTRAINT ck_migration_request_pair CHECK ((check_id IS NULL OR source_id IS NOT NULL) AND (check_id IS NOT NULL OR source_id IS NULL OR status='CLOSED') AND previous_request_id IS DISTINCT FROM request_id),
  CONSTRAINT ck_migration_request_result CHECK ((status='CLOSED')=(closed_at IS NOT NULL) AND (status<>'REGISTERED' OR (account_id IS NOT NULL AND source_id IS NOT NULL)) AND (status<>'RECEIVED' OR handover_ref IS NOT NULL)),
  CONSTRAINT ck_migration_request_final_result CHECK (final_result IN ('LINKED', 'CREATED')),
  CONSTRAINT ck_migration_request_registered CHECK ((status<>'REGISTERED' OR (final_result IS NOT NULL AND input_hash IS NOT NULL)) AND (final_result IS NULL OR status='CLOSED' OR (account_id IS NOT NULL AND status='REGISTERED')) AND original_request_id IS DISTINCT FROM request_id AND (original_request_id IS NULL OR (final_result IS NOT NULL AND source_id IS NOT NULL))),
  CONSTRAINT ck_migration_request_original CHECK (check_id IS NULL OR input_hash IS NOT NULL),
  CONSTRAINT ck_migration_request_first CHECK (first_result NOT IN ('LINKED','CREATED') OR final_result IS NOT DISTINCT FROM first_result),
  CONSTRAINT uq_migration_request_confirmed UNIQUE (tenant_id,request_id,source_id,account_id,final_result),
  CONSTRAINT ck_migration_request_confirmed_origin CHECK (final_result IS NULL OR source_id IS NOT NULL),
  CONSTRAINT ck_migration_request_hold CHECK ((hold_reason IS NULL)=(held_at IS NULL) AND (hold_reason IS NULL OR
    (status='REGISTERED' AND final_result IN ('CREATED','LINKED') AND first_login_event_id IS NULL AND hold_reason IN ('PHONE_INVALID','NAME_MISMATCH','BIRTH_DATE_MISMATCH'))
    OR (status='HELD' AND hold_reason IN ('PASS_REQUIRED','NAME_MISMATCH','BIRTH_DATE_MISMATCH','IDENTITY_INCOMPLETE','SOURCE_UNAVAILABLE')))),
  CONSTRAINT ck_migration_request_close_type CHECK (
    close_type IS NULL OR (status='CLOSED' AND close_reason IS NOT NULL AND close_reason<>'TENANT_ENDED'
      AND close_type IN ('LINK_CLOSED', 'ACCOUNT_PURGED', 'REQUEST_CLOSED'))),
  CONSTRAINT ck_migration_request_close_reason CHECK (close_reason IN ('REFUSED', 'REVOKED', 'LEGACY_LEFT', 'POST_OPEN_REVOKED', 'RETENTION_EXPIRED', 'TENANT_ENDED') AND (close_reason IS NULL OR status='CLOSED')),
  CONSTRAINT ck_migration_request_first_login CHECK ((first_login_event_id IS NULL OR final_result IS NOT NULL) AND (first_login_completed_at IS NULL OR first_login_event_id IS NOT NULL))
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON migration_request FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE migration_request IS '회원별 반영·인수 기록 · F-ACC-08, F-ACC-09, F-ACC-23, F-ACC-24, F-ACC-26, F-ACC-29, F-ACC-30 · D-ACC-39 · D-ACC-40 · D-ACC-41 · D-ACC-42 · D-ACC-43 · D-ACC-44 · D-ACC-49';
COMMENT ON COLUMN migration_request.pass_receipt_id IS '고객센터 PASS와 원천 권리를 확인한 일회성 증빙 번호. 전화번호 단독 보류 또는 가입 대기 뒤 불일치 정정에 사용';
COMMENT ON COLUMN migration_request.request_id IS 'Integration 계정 반영 요청 번호';
COMMENT ON COLUMN migration_request.tenant_id IS '원래 지역';
COMMENT ON COLUMN migration_request.migration_id IS 'Integration 이관 번호';
COMMENT ON COLUMN migration_request.check_id IS '미확정 인계·파기 후 비움. 종료 건에서만 비울 수 있고 원천 회원(source_id)은 남김';
COMMENT ON COLUMN migration_request.source_id IS '검사 원천 회원';
COMMENT ON COLUMN migration_request.previous_request_id IS '정정 전 요청 번호. 미등록 또는 등록 뒤 보류된 원천의 정정에 사용';
COMMENT ON COLUMN migration_request.input_hash IS 'Account 생성 대조값. 종료 뒤 파기 때 비움';
COMMENT ON COLUMN migration_request.first_result IS '최초 접수 결과. WAITING은 계정 없는 가입 대기, CREATED는 종전 계정 생성';
COMMENT ON COLUMN migration_request.first_reason IS '최초 등록 판정 사유. 이름 불일치는 NAME_MISMATCH, 생년월일 불일치는 BIRTH_DATE_MISMATCH';
COMMENT ON COLUMN migration_request.status IS 'WAITING 가입 대기, HELD 보류, REGISTERED 연결, CLOSED 종료, RECEIVED 인수';
COMMENT ON COLUMN migration_request.account_id IS '등록 응답 회원. 종료 뒤 파기 때 비움(행은 남김). 첫 로그인 전 계정의 건을 같은 사람의 정상 계정이 넘겨받으면 그 회원으로 바꿈(F-ACC-32 A3, D-ACC-72)';
COMMENT ON COLUMN migration_request.withdrawal_id IS '재반영 방지용 탈퇴 참조. 연결 건과 탈퇴 확정 시 본인 일치한 미연결 보류·가입 대기 건에 기록';
COMMENT ON COLUMN migration_request.closed_at IS '종료 시각';
COMMENT ON COLUMN migration_request.handover_ref IS '중앙 인수 근거';
COMMENT ON COLUMN migration_request.received_at IS '인수 확인 시각';
COMMENT ON COLUMN migration_request.last_checked_at IS '지역 Integration이 마지막으로 확인한 시각';
COMMENT ON COLUMN migration_request.unresolved_reason IS 'API-ACC-63 인수 요청의 미확정 사유';
COMMENT ON COLUMN migration_request.stored_result IS '인수 당시 저장 결과. 중복 접수는 원천과 검사 판이 일치하는 원 등록의 현재 결과, NONE은 등록 기록 없음';
COMMENT ON COLUMN migration_request.final_result IS '보류 해제 후에도 돌려줄 확정값';
COMMENT ON COLUMN migration_request.original_request_id IS '다른 요청에서 이미 확정된 최초 결과 참조, 정정 전 번호와 구분';
COMMENT ON COLUMN migration_request.hold_reason IS '현재 보류 사유. 전화번호 단독은 PASS_REQUIRED, 대조 불일치·불가 또는 종전 번호 오류는 별도 보류';
COMMENT ON COLUMN migration_request.held_at IS '보류 시작 시각. 해제·종료 시 NULL';
COMMENT ON COLUMN migration_request.close_type IS 'API-ACC-93과 자체 만료의 최초 종료 유형. 계정 파기 뒤에도 closed_at과 함께 유지한다. 다른 종료와 기존 유형 미상은 NULL(D-ACC-81)';
COMMENT ON COLUMN migration_request.close_reason IS 'API-ACC-93 종료 요청의 사유(REFUSED·REVOKED·LEGACY_LEFT·POST_OPEN_REVOKED·RETENTION_EXPIRED, 자체 만료 포함), 또는 지자체 운영 종료 때 첫 로그인 전 계정의 건을 닫은 표시(TENANT_ENDED, D-ACC-73). 그 밖의 종료(탈퇴 확정·종전 사유 미상)는 NULL';
COMMENT ON COLUMN migration_request.first_login_event_id IS '가입·PASS 확인으로 연결하거나 종전 첫 로그인·넘겨받기 때 발행한 EV-ACC-12 번호';
COMMENT ON COLUMN migration_request.first_login_completed_at IS 'EV-ACC-12 최초 completedAt. 대기 중이거나 처음부터 정상 회원에 연결하면 NULL';
COMMENT ON COLUMN migration_request.created_at IS '생성 시각. 원천별 최초 WAITING 요청의 값은 API-ACC-62 firstAcceptedAt으로 유지';
COMMENT ON COLUMN migration_request.updated_at IS '최종 변경 시각';
COMMENT ON CONSTRAINT uq_migration_request_area ON migration_request IS 'D 39 · 구현 제안 · 정정·안내 지역 일치';
COMMENT ON CONSTRAINT uq_migration_request_confirmed ON migration_request IS 'D 41 · 구현 제안 · 동일 원천의 결과만 재사용';

-- EV-ACC-04 지역 통지용. 탈퇴 확정 트랜잭션에서 파기 전에 지역별 한 행씩 outbox에 담는다.
CREATE TABLE migration_guidance (
  request_id varchar(40) NOT NULL,
  tenant_id varchar(3) NOT NULL,
  legacy_org_id varchar(40) NOT NULL,
  org_name text NOT NULL,
  service_name text NOT NULL,
  ended_at timestamptz NOT NULL,
  reason text NOT NULL,
  contact text NOT NULL,
  expires_at timestamptz NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  notice_no bigint,
  notice_list_version bigint,
  notice_end_no bigint,
  org_approval_ref varchar(40),
  privacy_check_ref varchar(40),
  starts_at timestamptz,
  CONSTRAINT ck_migration_guidance_notice CHECK (num_nonnulls(notice_no,notice_list_version,notice_end_no,org_approval_ref,privacy_check_ref,starts_at) IN (0,6)
    AND notice_no>0 AND notice_list_version>0 AND notice_end_no>0 AND starts_at<expires_at
    AND btrim(org_approval_ref)<>'' AND btrim(privacy_check_ref)<>'' AND org_approval_ref<>privacy_check_ref),
  CONSTRAINT pk_migration_guidance PRIMARY KEY (request_id),
  CONSTRAINT ck_migration_guidance_tenant_id CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000')
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON migration_guidance FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE migration_guidance IS '연결된 미완료 이관의 최소 안내 제안 · F-ACC-08, F-ACC-23, F-ACC-24, F-ACC-29 · D-ACC-44 · D-ACC-49';
COMMENT ON COLUMN migration_guidance.request_id IS '연결된 계정 요청';
COMMENT ON COLUMN migration_guidance.tenant_id IS '원래 지역';
COMMENT ON COLUMN migration_guidance.legacy_org_id IS '기존 기관';
COMMENT ON COLUMN migration_guidance.org_name IS '기관명';
COMMENT ON COLUMN migration_guidance.service_name IS '종료 서비스';
COMMENT ON COLUMN migration_guidance.ended_at IS '종료 시각';
COMMENT ON COLUMN migration_guidance.reason IS '시민 공개 사유';
COMMENT ON COLUMN migration_guidance.contact IS '공식 문의처';
COMMENT ON COLUMN migration_guidance.expires_at IS '안내 승인 기한';
COMMENT ON COLUMN migration_guidance.created_at IS '생성 시각';
COMMENT ON COLUMN migration_guidance.updated_at IS '최종 변경 시각';
COMMENT ON COLUMN migration_guidance.notice_no IS '개인 안내 승인 순번. 종전 미승인 행은 NULL';
COMMENT ON COLUMN migration_guidance.notice_list_version IS '승인 대상 명단 버전';
COMMENT ON COLUMN migration_guidance.notice_end_no IS '승인한 실제 종료 적용 번호';
COMMENT ON COLUMN migration_guidance.org_approval_ref IS '기관 승인권자의 승인 근거 번호';
COMMENT ON COLUMN migration_guidance.privacy_check_ref IS '개인정보 담당의 대상·기한 확인 근거 번호';
COMMENT ON COLUMN migration_guidance.starts_at IS '개인 안내 승인 시작 시각';

CREATE TABLE cleanup_run (
  run_id varchar(40) NOT NULL,
  scope_code varchar(32) NOT NULL,
  cutoff_at timestamptz NOT NULL,
  remaining_count integer NOT NULL,
  completed_at timestamptz,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_cleanup_run PRIMARY KEY (run_id),
  CONSTRAINT ck_cleanup_run_scope_code CHECK (scope_code IN ('SIGNUP', 'AUTH', 'MIGRATION', 'SESSION', 'STAFF')),
  CONSTRAINT ck_cleanup_run_remaining_count_range CHECK (remaining_count >= 0),
  CONSTRAINT ck_cleanup_run_done CHECK (completed_at IS NULL OR remaining_count=0)
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON cleanup_run FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE cleanup_run IS '정리·복구 회차 제안 · F-ACC-24, F-ACC-25, F-ACC-26 · D-ACC-20 · D-ACC-29 · D-ACC-38';
COMMENT ON COLUMN cleanup_run.run_id IS '복구할 회차';
COMMENT ON COLUMN cleanup_run.scope_code IS '정리 대상';
COMMENT ON COLUMN cleanup_run.cutoff_at IS '도래 기준 시각';
COMMENT ON COLUMN cleanup_run.remaining_count IS '미처리 건수';
COMMENT ON COLUMN cleanup_run.completed_at IS '잔존 0건 확인';
COMMENT ON COLUMN cleanup_run.created_at IS '생성 시각';
COMMENT ON COLUMN cleanup_run.updated_at IS '최종 변경 시각';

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

CREATE TABLE audit_receipt (
  event_id uuid NOT NULL,
  tenant_id varchar(3),
  action varchar(64) NOT NULL,
  actor_id varchar(40),
  target_ref text NOT NULL,
  confirmed_at timestamptz,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_audit_receipt PRIMARY KEY (event_id),
  CONSTRAINT ck_audit_receipt_tenant_id CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000'),
  CONSTRAINT ck_audit_receipt_action CHECK (action ~ '^[A-Z][A-Z0-9_]*$')
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON audit_receipt FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE audit_receipt IS 'EV-ACC-06 대조 근거 제안 · F-ACC-11, F-ACC-13, F-ACC-14, F-ACC-16, F-ACC-17, F-ACC-18, F-ACC-23, F-ACC-26, F-ACC-27, F-ACC-30 · D-ACC-24 · D-ACC-47';
COMMENT ON COLUMN audit_receipt.event_id IS '최초 봉투';
COMMENT ON COLUMN audit_receipt.tenant_id IS '관할';
COMMENT ON COLUMN audit_receipt.action IS '감사 업무 구분';
COMMENT ON COLUMN audit_receipt.actor_id IS '처리 계정';
COMMENT ON COLUMN audit_receipt.target_ref IS '개인정보를 제외한 작업 키';
COMMENT ON COLUMN audit_receipt.confirmed_at IS '인프라 수집 확인';
COMMENT ON COLUMN audit_receipt.created_at IS '생성 시각';
COMMENT ON COLUMN audit_receipt.updated_at IS '최종 변경 시각';

CREATE TABLE recovery_code (
  code_id varchar(40) NOT NULL,
  account_id varchar(40) NOT NULL,
  code_hash varchar(64),
  code_hash_version bigint,
  used_at timestamptz,
  revoked_at timestamptz,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT ck_recovery_code_code_hash_version CHECK ((code_hash IS NULL)=(code_hash_version IS NULL) AND code_hash ~ '^[0-9a-f]{64}$' AND code_hash_version BETWEEN 1 AND 9007199254740991),
  CONSTRAINT pk_recovery_code PRIMARY KEY (code_id),
  CONSTRAINT fk_recovery_code_citizen_profile FOREIGN KEY (account_id) REFERENCES citizen_profile (account_id) ON DELETE RESTRICT,
  CONSTRAINT ck_recovery_code_state CHECK (num_nonnulls(used_at,revoked_at)<=1 AND (code_hash IS NOT NULL)=(used_at IS NULL AND revoked_at IS NULL))
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON recovery_code FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE recovery_code IS '시민 계정별 일회용 복구 코드 · F-ACC-01·06·24·30·32·33·34';
COMMENT ON COLUMN recovery_code.code_id IS '발급 번호';
COMMENT ON COLUMN recovery_code.account_id IS '시민 계정';
COMMENT ON COLUMN recovery_code.code_hash IS '128비트 이상 난수 코드의 전용 HMAC-SHA256 검증값';
COMMENT ON COLUMN recovery_code.code_hash_version IS '복구 전용 HMAC 키 버전. 사용·교체 시 검증값과 함께 파기';
COMMENT ON COLUMN recovery_code.used_at IS '사용 즉시 폐기';
COMMENT ON COLUMN recovery_code.revoked_at IS '교체·탈퇴 폐기';
COMMENT ON COLUMN recovery_code.created_at IS '생성 시각';
COMMENT ON COLUMN recovery_code.updated_at IS '최종 변경 시각';
CREATE UNIQUE INDEX uq_recovery_code_active ON recovery_code (account_id) WHERE code_hash IS NOT NULL;
COMMENT ON INDEX uq_recovery_code_active IS '계정별 유효 코드 한 건';

CREATE TRIGGER trg_recovery_secret BEFORE UPDATE ON recovery_code FOR EACH ROW EXECUTE FUNCTION guard_phone_secret();

CREATE TABLE driver_stop_submission (
  actor_id varchar(40) NOT NULL,
  tenant_id varchar(3) NOT NULL,
  submission_id varchar(40) NOT NULL,
  driver_id varchar(40) NOT NULL,
  stop_id varchar(40) NOT NULL,
  input_hash varchar(64) NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_driver_stop_submission PRIMARY KEY (actor_id,tenant_id,submission_id),
  CONSTRAINT ck_driver_stop_submission_tenant_id CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000')
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON driver_stop_submission FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE driver_stop_submission IS '제출별 최초 입력과 중지 요청 연결 · F-ACC-17, F-ACC-25 · D-ACC-16 · D-ACC-29 · D-ACC-37';
COMMENT ON COLUMN driver_stop_submission.actor_id IS '요청자';
COMMENT ON COLUMN driver_stop_submission.tenant_id IS '관할';
COMMENT ON COLUMN driver_stop_submission.submission_id IS '화면 제출 식별값';
COMMENT ON COLUMN driver_stop_submission.driver_id IS '대상 기사';
COMMENT ON COLUMN driver_stop_submission.stop_id IS '대표 요청';
COMMENT ON COLUMN driver_stop_submission.input_hash IS '기사와 제출 사유의 대조값';
COMMENT ON COLUMN driver_stop_submission.created_at IS '생성 시각';
COMMENT ON COLUMN driver_stop_submission.updated_at IS '최종 변경 시각';

CREATE TABLE session_sync (
  account_id varchar(40) NOT NULL,
  record_no bigint NOT NULL,
  session_id varchar(40) NOT NULL,
  session_version bigint NOT NULL,
  operation varchar(32) NOT NULL,
  previous_session_id varchar(40),
  previous_version bigint,
  attempt_count integer NOT NULL DEFAULT 0,
  attempted_at timestamptz,
  next_attempt_at timestamptz,
  applied_at timestamptz,
  recheck_at timestamptz,
  verified_at timestamptz,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_session_sync PRIMARY KEY (account_id,record_no),
  CONSTRAINT ck_session_sync_record_no_range CHECK (record_no BETWEEN 0 AND 9007199254740991),
  CONSTRAINT ck_session_sync_session_version_range CHECK (session_version BETWEEN 0 AND 9007199254740991),
  CONSTRAINT ck_session_sync_operation CHECK (operation IN ('UPSERT', 'END', 'RESTRICT', 'RESTORE')),
  CONSTRAINT ck_session_sync_previous_version_range CHECK (previous_version BETWEEN 0 AND 9007199254740991),
  CONSTRAINT ck_session_sync_attempt_count_range CHECK (attempt_count >= 0),
  CONSTRAINT ck_session_sync_old CHECK ((previous_session_id IS NULL)=(previous_version IS NULL)),
  CONSTRAINT ck_session_sync_retry CHECK ((applied_at IS NULL AND next_attempt_at IS NOT NULL AND verified_at IS NULL AND recheck_at IS NULL) OR (applied_at IS NOT NULL AND next_attempt_at IS NULL AND recheck_at IS NOT NULL AND recheck_at>=applied_at AND (verified_at IS NULL OR verified_at>=recheck_at)))
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON session_sync FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE session_sync IS '계정 기록 순번별 Redis 반영 작업 · F-ACC-01, F-ACC-02, F-ACC-03, F-ACC-04, F-ACC-05, F-ACC-06, F-ACC-07, F-ACC-09, F-ACC-13, F-ACC-16, F-ACC-20, F-ACC-23, F-ACC-26, F-ACC-28, F-ACC-30 · D-ACC-01 · D-ACC-09 · D-ACC-34 · D-ACC-36';
COMMENT ON COLUMN session_sync.account_id IS '변경 계정';
COMMENT ON COLUMN session_sync.record_no IS 'Redis 비교 순번';
COMMENT ON COLUMN session_sync.session_id IS '대상 세션 번호';
COMMENT ON COLUMN session_sync.session_version IS '대상 버전';
COMMENT ON COLUMN session_sync.operation IS '작업 종류';
COMMENT ON COLUMN session_sync.previous_session_id IS '교체로 끝낸 이전 세션';
COMMENT ON COLUMN session_sync.previous_version IS '이전 버전';
COMMENT ON COLUMN session_sync.attempt_count IS '시도 횟수';
COMMENT ON COLUMN session_sync.attempted_at IS '마지막 쓰기';
COMMENT ON COLUMN session_sync.next_attempt_at IS '다음 쓰기';
COMMENT ON COLUMN session_sync.applied_at IS '같은 확정 순번 또는 더 높은 값 확인';
COMMENT ON COLUMN session_sync.recheck_at IS '성공 뒤 재확인 예정';
COMMENT ON COLUMN session_sync.verified_at IS '재확인 완료';
COMMENT ON COLUMN session_sync.created_at IS '생성 시각';
COMMENT ON COLUMN session_sync.updated_at IS '최종 변경 시각';

CREATE TABLE used_refresh (
  token_hash varchar(64) NOT NULL,
  account_id varchar(40) NOT NULL,
  session_id varchar(40) NOT NULL,
  session_version bigint NOT NULL,
  used_at timestamptz NOT NULL,
  expires_at timestamptz NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_used_refresh PRIMARY KEY (token_hash),
  CONSTRAINT ck_used_refresh_session_version_range CHECK (session_version BETWEEN 0 AND 9007199254740991),
  CONSTRAINT ck_used_refresh_expiry CHECK (expires_at>used_at)
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON used_refresh FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE used_refresh IS '사용한 리프레시 토큰의 세션 근거 · F-ACC-04, F-ACC-05, F-ACC-24 · D-ACC-01 · D-ACC-34 · D-ACC-36';
COMMENT ON COLUMN used_refresh.token_hash IS '검증된 이전 토큰 해시';
COMMENT ON COLUMN used_refresh.account_id IS '소유자';
COMMENT ON COLUMN used_refresh.session_id IS '발행 세션';
COMMENT ON COLUMN used_refresh.session_version IS '발행 버전';
COMMENT ON COLUMN used_refresh.used_at IS '교체 시각';
COMMENT ON COLUMN used_refresh.expires_at IS '원래 검증 만료';
COMMENT ON COLUMN used_refresh.created_at IS '생성 시각';
COMMENT ON COLUMN used_refresh.updated_at IS '최종 변경 시각';

CREATE TABLE withdrawal_attempt (
  attempt_id varchar(40) NOT NULL,
  withdrawal_id varchar(40) NOT NULL,
  service varchar(32) NOT NULL,
  attempt_no integer NOT NULL,
  claimed_at timestamptz NOT NULL,
  deadline timestamptz NOT NULL,
  called_at timestamptz,
  result varchar(32) NOT NULL,
  finished_at timestamptz,
  operator_id varchar(40),
  assignment_ref varchar(40),
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_withdrawal_attempt PRIMARY KEY (attempt_id),
  CONSTRAINT ck_withdrawal_attempt_service CHECK (service IN ('RENTAL', 'BILLING')),
  CONSTRAINT ck_withdrawal_attempt_attempt_no_range CHECK (attempt_no >= 0),
  CONSTRAINT ck_withdrawal_attempt_result CHECK (result IN ('CLAIMED', 'APPROVED', 'REJECTED', 'UNKNOWN', 'EXPIRED')),
  CONSTRAINT uq_withdrawal_attempt_sequence UNIQUE (withdrawal_id,service,attempt_no),
  CONSTRAINT ck_withdrawal_attempt_time CHECK (deadline>claimed_at AND (called_at IS NULL OR (called_at>=claimed_at AND called_at<deadline)) AND (result='CLAIMED')=(finished_at IS NULL) AND (finished_at IS NULL OR finished_at>=coalesce(called_at,claimed_at)) AND (result NOT IN ('APPROVED','REJECTED') OR (called_at IS NOT NULL AND finished_at<deadline))),
  CONSTRAINT ck_withdrawal_attempt_manual CHECK ((operator_id IS NULL)=(assignment_ref IS NULL) AND (attempt_no>10)=(operator_id IS NOT NULL))
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON withdrawal_attempt FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE withdrawal_attempt IS '탈퇴 잠금의 대상별 선점 시도 · F-ACC-09, F-ACC-26 · D-ACC-17 · D-ACC-25 · D-ACC-32 · D-ACC-38';
COMMENT ON COLUMN withdrawal_attempt.attempt_id IS '선점 ID';
COMMENT ON COLUMN withdrawal_attempt.withdrawal_id IS '탈퇴 요청';
COMMENT ON COLUMN withdrawal_attempt.service IS '호출 대상';
COMMENT ON COLUMN withdrawal_attempt.attempt_no IS '최초 0, 자동 확인 1~10, 수동 재확인은 10 + 건의 재확인 횟수';
COMMENT ON COLUMN withdrawal_attempt.claimed_at IS '선점 시각';
COMMENT ON COLUMN withdrawal_attempt.deadline IS '시도 기한';
COMMENT ON COLUMN withdrawal_attempt.called_at IS '외부 호출 직전 기록';
COMMENT ON COLUMN withdrawal_attempt.result IS '시도 판정';
COMMENT ON COLUMN withdrawal_attempt.finished_at IS '마감';
COMMENT ON COLUMN withdrawal_attempt.operator_id IS '재확인을 실행한 account 운영 담당자. 실행 시점에 그 건을 배정받은 계정';
COMMENT ON COLUMN withdrawal_attempt.assignment_ref IS '수동 확인 건 번호(manual_check)';
COMMENT ON COLUMN withdrawal_attempt.created_at IS '생성 시각';
COMMENT ON COLUMN withdrawal_attempt.updated_at IS '최종 변경 시각';
COMMENT ON CONSTRAINT uq_withdrawal_attempt_sequence ON withdrawal_attempt IS 'D 17·25·32 · 부록 B.1 · 대상별 시도 식별';

CREATE TABLE migration_agency (
  tenant_id varchar(3) NOT NULL,
  legacy_org_id varchar(40) NOT NULL,
  retention_until timestamptz,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_migration_agency PRIMARY KEY (tenant_id,legacy_org_id),
  CONSTRAINT ck_migration_agency_tenant_id CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000')
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON migration_agency FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE migration_agency IS '이관 기관과 최장 보관 기한 · F-ACC-24, F-ACC-29 · D-ACC-39 · D-ACC-42';
COMMENT ON COLUMN migration_agency.tenant_id IS '원래 지자체';
COMMENT ON COLUMN migration_agency.legacy_org_id IS '기존 기관';
COMMENT ON COLUMN migration_agency.retention_until IS '기관 최장 기한. 회원별 보관 연수를 대신하지 않는다. 그 지자체의 서비스 개시 시각 + 3년(D-ACC-67). 개시 전에는 NULL이고 한 번 정하면 바꾸지 않음';
COMMENT ON COLUMN migration_agency.created_at IS '생성 시각';
COMMENT ON COLUMN migration_agency.updated_at IS '최종 변경 시각';

-- 실제 개시 시각을 한국 시각으로 환산해 달력 연수를 더한다. 개시 전·기간 미수신이면 NULL.
CREATE FUNCTION migration_deadline(opened_at timestamptz, years_to_keep integer)
RETURNS timestamptz LANGUAGE sql STABLE STRICT AS $$
  SELECT ((opened_at AT TIME ZONE 'Asia/Seoul') + make_interval(years => years_to_keep))
         AT TIME ZONE 'Asia/Seoul'
$$;

CREATE FUNCTION migration_link_allowed(opened_at timestamptz, years_to_keep integer, decision_at timestamptz)
RETURNS boolean LANGUAGE sql STABLE SET search_path=central_account,pg_catalog AS $$
  SELECT years_to_keep IS NOT NULL AND decision_at IS NOT NULL
     AND (opened_at IS NULL OR decision_at < migration_deadline(opened_at,years_to_keep))
$$;

-- D-ACC-67. 개시 전 등록한 기관의 최장 만료 시각은 최초 개시 적용과 같은 거래에서 한 번만 채운다.
CREATE FUNCTION set_migration_retention() RETURNS trigger LANGUAGE plpgsql SET search_path=central_account,pg_catalog AS $$
BEGIN
  UPDATE migration_agency SET retention_until=migration_deadline(NEW.service_opened_at,3)
  WHERE tenant_id=NEW.tenant_id AND retention_until IS NULL;
  RETURN NEW;
END $$;
CREATE TRIGGER trg_migration_retention AFTER INSERT OR UPDATE OF service_opened_at ON tenant_followup
  FOR EACH ROW WHEN (NEW.service_opened_at IS NOT NULL) EXECUTE FUNCTION set_migration_retention();

CREATE TABLE migration_scope (
  tenant_id varchar(3) NOT NULL,
  migration_id varchar(40) NOT NULL,
  legacy_org_id varchar(40) NOT NULL,
  end_applied_no bigint,
  list_version bigint,
  total_count bigint,
  list_hash varchar(64),
  list_status varchar(16) NOT NULL DEFAULT 'MISSING',
  verified_at timestamptz,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  notice_no bigint NOT NULL DEFAULT 0,
  notice_seen_no bigint NOT NULL DEFAULT 0,
  notice_hash varchar(64),
  notice_checked_until timestamptz,
  CONSTRAINT ck_migration_scope_notice CHECK (notice_no BETWEEN 0 AND notice_seen_no AND notice_seen_no<=9007199254740991
    AND (notice_hash IS NULL OR (notice_no>0 AND notice_no=notice_seen_no AND notice_hash ~ '^[0-9a-f]{64}$'))
    AND (notice_checked_until IS NULL OR notice_hash IS NOT NULL)),
  CONSTRAINT pk_migration_scope PRIMARY KEY (tenant_id,migration_id),
  CONSTRAINT fk_migration_scope_migration_agency FOREIGN KEY (tenant_id,legacy_org_id) REFERENCES migration_agency (tenant_id,legacy_org_id) ON DELETE RESTRICT,
  CONSTRAINT ck_migration_scope_list CHECK (list_status IN ('MISSING','PENDING','VERIFIED','CONFLICT','PURGED') AND (list_status='VERIFIED')=(verified_at IS NOT NULL) AND ((list_status='MISSING' AND num_nonnulls(end_applied_no,list_version,total_count,list_hash)=0) OR (list_status<>'MISSING' AND num_nonnulls(end_applied_no,list_version,total_count)=3 AND end_applied_no BETWEEN 1 AND 9007199254740991 AND list_version BETWEEN 1 AND 9007199254740991 AND total_count>=0 AND ((list_status='PURGED' AND list_hash IS NULL) OR (list_status<>'PURGED' AND list_hash IS NOT NULL AND list_hash ~ '^[0-9a-f]{64}$'))))),
  CONSTRAINT ck_migration_scope_ids CHECK (btrim(migration_id)<>'' AND btrim(legacy_org_id)<>'')
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON migration_scope FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE migration_scope IS '이관 범위와 최신 종료 안내 명단 · F-ACC-08·23·24·29 · D-ACC-56';
COMMENT ON COLUMN migration_scope.tenant_id IS '원래 지자체';
COMMENT ON COLUMN migration_scope.migration_id IS '지역 이관 번호';
COMMENT ON COLUMN migration_scope.legacy_org_id IS '기존 기관';
COMMENT ON COLUMN migration_scope.end_applied_no IS '실제 종료 적용 번호';
COMMENT ON COLUMN migration_scope.list_version IS '최신 수신 버전. 미수신은 NULL';
COMMENT ON COLUMN migration_scope.total_count IS '최신 명단의 전체 고유 건수';
COMMENT ON COLUMN migration_scope.list_hash IS '정렬한 요청 번호 집합의 대조값';
COMMENT ON COLUMN migration_scope.list_status IS '명단 검증 단계';
COMMENT ON COLUMN migration_scope.verified_at IS '최신 검증 완료 시각';
COMMENT ON COLUMN migration_scope.created_at IS '생성 시각';
COMMENT ON COLUMN migration_scope.updated_at IS '최종 변경 시각';
COMMENT ON COLUMN migration_scope.notice_no IS '순서대로 처리한 개인 안내 변경 순번. 최초 0';
COMMENT ON COLUMN migration_scope.notice_seen_no IS '확인한 최대 변경 순번. 누락 중에는 안내 차단';
COMMENT ON COLUMN migration_scope.notice_hash IS '마지막 변경 내용 대조값. 미수신·차단 시 NULL';
COMMENT ON COLUMN migration_scope.notice_checked_until IS '최신 순번 대조의 유효 기한. 미확인·차단 시 NULL';

CREATE TABLE guidance_member (
  tenant_id varchar(3) NOT NULL,
  migration_id varchar(40) NOT NULL,
  request_id varchar(40) NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  submitted_ids jsonb,
  CONSTRAINT pk_guidance_member PRIMARY KEY (tenant_id,migration_id,request_id),
  CONSTRAINT fk_guidance_member_migration_request FOREIGN KEY (tenant_id,migration_id,request_id) REFERENCES migration_request (tenant_id,migration_id,request_id) ON DELETE RESTRICT
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON guidance_member FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE guidance_member IS '최신 안내 명단에서 연결을 확인한 계정 요청 · F-ACC-08·23·24·29 · D-ACC-56';
COMMENT ON COLUMN guidance_member.tenant_id IS '원래 지자체';
COMMENT ON COLUMN guidance_member.migration_id IS '지역 이관 번호';
COMMENT ON COLUMN guidance_member.request_id IS '본인 연결을 확인한 계정 요청 번호. 운영 종료로 닫힌 건은 CREATED·LINKED 이력이 있을 때만 인정';
COMMENT ON COLUMN guidance_member.submitted_ids IS '이 등록으로 확인한 제출 번호 배열. 이전 명단의 NULL은 request_id 한 건';
COMMENT ON COLUMN guidance_member.created_at IS '생성 시각';
COMMENT ON COLUMN guidance_member.updated_at IS '최종 변경 시각';
ALTER TABLE migration_request ADD CONSTRAINT fk_migration_request_migration_scope FOREIGN KEY (tenant_id,migration_id) REFERENCES migration_scope (tenant_id,migration_id) ON DELETE RESTRICT;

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
  rejected_ref_hash varchar(64),
  CONSTRAINT pk_migration_receipt PRIMARY KEY (request_id),
  CONSTRAINT ck_migration_receipt_ref_error CHECK (
    (rejected_ref_hash IS NULL AND first_reason IS DISTINCT FROM 'DATA_REF_MISMATCH') OR
    (rejected_ref_hash IS NOT NULL AND first_reason IS NOT DISTINCT FROM 'DATA_REF_MISMATCH'
     AND first_result='HELD' AND rejected_ref_hash<>member_ref_hash)),
  CONSTRAINT fk_migration_receipt_scope FOREIGN KEY (tenant_id,migration_id) REFERENCES migration_scope (tenant_id,migration_id) ON DELETE RESTRICT,
  CONSTRAINT fk_migration_receipt_source FOREIGN KEY (tenant_id,source_id) REFERENCES migration_source (tenant_id,source_id) ON DELETE RESTRICT,
  CONSTRAINT fk_migration_receipt_check FOREIGN KEY (tenant_id,check_id) REFERENCES migration_check (tenant_id,check_id) ON DELETE RESTRICT,
  CONSTRAINT ck_migration_receipt_closure CHECK (num_nonnulls(close_reason,close_type,closed_at)=0 OR
    (num_nonnulls(close_reason,close_type,closed_at)=3 AND close_reason IN ('REFUSED','REVOKED','LEGACY_LEFT','POST_OPEN_REVOKED','RETENTION_EXPIRED')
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
COMMENT ON COLUMN migration_receipt.rejected_ref_hash IS '잘못 보낸 객체 참조의 SHA-256. 경로를 열지 않고 직전 오류 대조에만 사용';
COMMENT ON COLUMN migration_receipt.first_result IS '최초 응답 결과. 일시 보류는 재판정 가능';
COMMENT ON COLUMN migration_receipt.first_reason IS '최초 보류·거절 사유';
COMMENT ON COLUMN migration_receipt.close_reason IS 'API-ACC-93과 자체 만료의 최초 종료 사유';
COMMENT ON COLUMN migration_receipt.close_type IS 'API-ACC-93과 자체 만료의 최초 종료 유형';
COMMENT ON COLUMN migration_receipt.closed_at IS 'API-ACC-93과 자체 만료의 최초 종료 시각';

CREATE FUNCTION protect_migration_receipt() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF OLD.closed_at IS NOT NULL AND (OLD.close_reason,OLD.close_type,OLD.closed_at)
      IS DISTINCT FROM (NEW.close_reason,NEW.close_type,NEW.closed_at)
  THEN RAISE EXCEPTION 'immutable receipt closure' USING ERRCODE='23514'; END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER trg_receipt_closure BEFORE UPDATE ON migration_receipt
 FOR EACH ROW EXECUTE FUNCTION protect_migration_receipt();

CREATE VIEW withdrawal_region_refs AS
 WITH targets AS (
   SELECT withdrawal_id,tenant_id,request_id FROM migration_request WHERE withdrawal_id IS NOT NULL
   UNION
   SELECT q.withdrawal_id,r.tenant_id,r.request_id
   FROM migration_request q JOIN migration_receipt r USING(tenant_id,source_id)
   WHERE q.withdrawal_id IS NOT NULL
 )
 SELECT withdrawal_id, tenant_id, array_agg(request_id ORDER BY request_id) AS account_request_ids
 FROM targets GROUP BY withdrawal_id, tenant_id;
COMMENT ON VIEW withdrawal_region_refs IS '타 지역 요청 번호를 섞지 않는다. 지역별 읽기 권한은 메시지 전달 경로에서 별도 적용';

CREATE TABLE first_login_application (
  signup_request_id varchar(40) NOT NULL,
  account_id varchar(40) NOT NULL,
  flow_id varchar(40) NOT NULL,
  presentation_id varchar(40) NOT NULL,
  input_hash varchar(64) NOT NULL,
  selection jsonb NOT NULL,
  status varchar(32) NOT NULL,
  approved_at timestamptz,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_first_login_application PRIMARY KEY (signup_request_id),
  CONSTRAINT ck_first_login_application_status CHECK (status IN ('IN_PROGRESS', 'APPROVED', 'COMPLETED', 'REJECTED')),
  CONSTRAINT ck_first_login_application_approval CHECK ((status IN ('APPROVED','COMPLETED'))=(approved_at IS NOT NULL))
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON first_login_application FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE first_login_application IS '증표 수명과 분리한 첫 로그인 동의 · F-ACC-24, F-ACC-30 · D-ACC-20 · D-ACC-40';
COMMENT ON COLUMN first_login_application.signup_request_id IS 'Policy에 전달한 요청 번호';
COMMENT ON COLUMN first_login_application.account_id IS '이관 회원';
COMMENT ON COLUMN first_login_application.flow_id IS '가입 절차';
COMMENT ON COLUMN first_login_application.presentation_id IS '정책 제시 목록';
COMMENT ON COLUMN first_login_application.input_hash IS '동의 입력 대조';
COMMENT ON COLUMN first_login_application.selection IS '필수·선택 동의';
COMMENT ON COLUMN first_login_application.status IS '결과';
COMMENT ON COLUMN first_login_application.approved_at IS '동의 성공 확인';
COMMENT ON COLUMN first_login_application.created_at IS '생성 시각';
COMMENT ON COLUMN first_login_application.updated_at IS '최종 변경 시각';

CREATE TABLE manual_check (
  manual_check_id varchar(40) NOT NULL,
  kind varchar(32) NOT NULL,
  withdrawal_id varchar(40),
  stop_id varchar(40),
  tenant_id varchar(3),
  status varchar(32) NOT NULL DEFAULT 'OPEN',
  close_reason varchar(32),
  note varchar(200),
  opened_by varchar(40),
  assignee_id varchar(40),
  assign_seq bigint NOT NULL DEFAULT 0,
  assigned_at timestamptz,
  assigned_by varchar(40),
  recheck_count integer NOT NULL DEFAULT 0,
  last_result varchar(32),
  last_checked_at timestamptz,
  opened_at timestamptz NOT NULL,
  closed_at timestamptz,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_manual_check PRIMARY KEY (manual_check_id),
  CONSTRAINT ck_manual_check_kind CHECK (kind IN ('WITHDRAWAL_UNRESOLVED', 'WITHDRAWAL_CONFLICT', 'DRIVER_STOP_UNRESOLVED')),
  CONSTRAINT ck_manual_check_tenant_id CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000'),
  CONSTRAINT ck_manual_check_status CHECK (status IN ('OPEN', 'CLOSED')),
  CONSTRAINT ck_manual_check_close_reason CHECK (close_reason IN ('CONFIRMED', 'RESTORED', 'REPLAYED')),
  CONSTRAINT ck_manual_check_last_result CHECK (last_result IN ('UNKNOWN', 'HELD', 'CONFIRMED', 'RESTORED', 'REPLAYED')),
  CONSTRAINT ck_manual_check_assign_seq_range CHECK (assign_seq BETWEEN 0 AND 9007199254740991),
  CONSTRAINT ck_manual_check_recheck_count_range CHECK (recheck_count >= 0),
  CONSTRAINT ck_manual_check_origin CHECK ((kind='DRIVER_STOP_UNRESOLVED')=(stop_id IS NOT NULL) AND (kind<>'DRIVER_STOP_UNRESOLVED')=(withdrawal_id IS NOT NULL) AND (stop_id IS NULL)=(tenant_id IS NULL) AND (kind='WITHDRAWAL_CONFLICT')=(opened_by IS NOT NULL)),
  CONSTRAINT ck_manual_check_close CHECK ((status='CLOSED')=(closed_at IS NOT NULL) AND (status='CLOSED')=(close_reason IS NOT NULL) AND (close_reason IS NULL OR (close_reason='REPLAYED')=(kind='WITHDRAWAL_CONFLICT')) AND (closed_at IS NULL OR closed_at>=opened_at)),
  CONSTRAINT ck_manual_check_assign CHECK ((assign_seq=0)=(assigned_at IS NULL) AND (assign_seq=0)=(assigned_by IS NULL) AND (assign_seq>0 OR assignee_id IS NULL)),
  CONSTRAINT ck_manual_check_result CHECK ((last_result IS NULL)=(last_checked_at IS NULL))
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON manual_check FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE manual_check IS '자동 처리로 결론을 내지 못한 요청의 수동 확인 건 · F-ACC-13, F-ACC-25, F-ACC-26, F-ACC-31 · D-ACC-47 · D-ACC-50 · D-ACC-52 · D-ACC-53 · D-ACC-54';
COMMENT ON COLUMN manual_check.manual_check_id IS '수동 확인 건 번호';
COMMENT ON COLUMN manual_check.kind IS '건 종류';
COMMENT ON COLUMN manual_check.withdrawal_id IS '원 요청인 탈퇴 요청. 탈퇴 미확정·확정 통지 충돌';
COMMENT ON COLUMN manual_check.stop_id IS '원 요청인 기사 중지 요청. 기사 중지 미확정';
COMMENT ON COLUMN manual_check.tenant_id IS '기사 중지 요청의 지자체. 탈퇴 건은 없음';
COMMENT ON COLUMN manual_check.status IS '건 상태';
COMMENT ON COLUMN manual_check.close_reason IS '닫힌 사유';
COMMENT ON COLUMN manual_check.note IS '충돌 건을 등록한 ROOT가 적은 경보 참조·사유';
COMMENT ON COLUMN manual_check.opened_by IS '충돌 건을 등록한 ROOT 계정. 시스템이 만든 건은 없음';
COMMENT ON COLUMN manual_check.assignee_id IS '배정받은 account 운영 담당자. 미배정이면 없음';
COMMENT ON COLUMN manual_check.assign_seq IS '배정 변경 순서. 배정·재배정·해제마다 1씩 증가';
COMMENT ON COLUMN manual_check.assigned_at IS '마지막 배정 변경 시각';
COMMENT ON COLUMN manual_check.assigned_by IS '마지막으로 배정을 바꾼 ROOT 계정';
COMMENT ON COLUMN manual_check.recheck_count IS '담당자의 재확인 실행·재전송 시도 횟수';
COMMENT ON COLUMN manual_check.last_result IS '마지막 확인 결과';
COMMENT ON COLUMN manual_check.last_checked_at IS '마지막 확인 시각';
COMMENT ON COLUMN manual_check.opened_at IS '건을 연 시각';
COMMENT ON COLUMN manual_check.closed_at IS '건을 닫은 시각';
COMMENT ON COLUMN manual_check.created_at IS '생성 시각';
COMMENT ON COLUMN manual_check.updated_at IS '최종 변경 시각';

CREATE TABLE outbox_event (
  event_id uuid NOT NULL,
  event_type varchar(60) NOT NULL,
  schema_version integer NOT NULL,
  topic varchar(120) NOT NULL,
  message_key varchar(80) NOT NULL,
  tenant_id varchar(3),
  payload jsonb NOT NULL,
  occurred_at timestamptz NOT NULL,
  status varchar(20) NOT NULL,
  attempt_count integer NOT NULL,
  next_attempt_at timestamptz,
  sent_at timestamptz,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_outbox_event PRIMARY KEY (event_id),
  CONSTRAINT ck_outbox_event_schema_version_range CHECK (schema_version >= 0),
  CONSTRAINT ck_outbox_event_tenant_id CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000'),
  CONSTRAINT ck_outbox_event_status CHECK (status IN ('PENDING', 'SENT', 'FAILED')),
  CONSTRAINT ck_outbox_event_attempt_count_range CHECK (attempt_count >= 0)
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON outbox_event FOR EACH ROW EXECUTE FUNCTION stamp_update();

CREATE TABLE processed_event (
  event_id uuid NOT NULL,
  event_type varchar(60) NOT NULL,
  processed_at timestamptz NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_processed_event PRIMARY KEY (event_id)
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON processed_event FOR EACH ROW EXECUTE FUNCTION stamp_update();

CREATE TABLE idempotency_key (
  idempotency_key varchar(80) NOT NULL,
  api_id varchar(20) NOT NULL,
  actor_type varchar(10) NOT NULL,
  actor_id varchar(80) NOT NULL,
  request_hash varchar(64) NOT NULL,
  response_status integer,
  response_body jsonb,
  expires_at timestamptz NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_idempotency_key PRIMARY KEY (api_id,actor_type,actor_id,idempotency_key),
  CONSTRAINT ck_idempotency_key_actor_type CHECK (actor_type IN ('USER', 'SERVICE')),
  CONSTRAINT ck_idempotency_key_response_status_range CHECK (response_status >= 0)
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON idempotency_key FOR EACH ROW EXECUTE FUNCTION stamp_update();


ALTER TABLE citizen_profile ADD CONSTRAINT fk_citizen_profile_account FOREIGN KEY (account_id,role_code) REFERENCES account (account_id,role_code) ON DELETE RESTRICT;
ALTER TABLE staff_contact ADD CONSTRAINT fk_staff_contact_account FOREIGN KEY (account_id,role_code) REFERENCES account (account_id,role_code) ON DELETE RESTRICT;
ALTER TABLE staff_contact ADD CONSTRAINT fk_staff_contact_account_2 FOREIGN KEY (tenant_id,account_id) REFERENCES account (tenant_id,account_id) ON DELETE RESTRICT;
ALTER TABLE social_link ADD CONSTRAINT fk_social_link_citizen_profile FOREIGN KEY (account_id) REFERENCES citizen_profile (account_id) ON DELETE RESTRICT;
ALTER TABLE staff_request ADD CONSTRAINT fk_staff_request_account FOREIGN KEY (target_id) REFERENCES account (account_id) ON DELETE RESTRICT;
ALTER TABLE signup_proof ADD CONSTRAINT fk_signup_proof_account FOREIGN KEY (account_id) REFERENCES account (account_id) ON DELETE RESTRICT;
ALTER TABLE login_session ADD CONSTRAINT fk_login_session_account FOREIGN KEY (account_id) REFERENCES account (account_id) ON DELETE RESTRICT;
ALTER TABLE withdrawal_request ADD CONSTRAINT fk_withdrawal_request_account FOREIGN KEY (account_id) REFERENCES account (account_id) ON DELETE RESTRICT;
ALTER TABLE withdrawal_replay ADD CONSTRAINT fk_withdrawal_replay_withdrawal_request FOREIGN KEY (withdrawal_id) REFERENCES withdrawal_request (withdrawal_id) ON DELETE RESTRICT;
ALTER TABLE driver_stop_request ADD CONSTRAINT fk_driver_stop_request_account FOREIGN KEY (tenant_id,driver_id) REFERENCES account (tenant_id,account_id) ON DELETE RESTRICT;
ALTER TABLE migration_check ADD CONSTRAINT fk_migration_check_migration_agency FOREIGN KEY (tenant_id,legacy_org_id) REFERENCES migration_agency (tenant_id,legacy_org_id) ON DELETE RESTRICT;
ALTER TABLE migration_source ADD CONSTRAINT fk_migration_source_account FOREIGN KEY (account_id) REFERENCES account (account_id) ON DELETE RESTRICT;
ALTER TABLE migration_match ADD CONSTRAINT fk_migration_match_migration_check FOREIGN KEY (tenant_id,check_id) REFERENCES migration_check (tenant_id,check_id) ON DELETE RESTRICT;
ALTER TABLE migration_match ADD CONSTRAINT fk_migration_match_migration_source FOREIGN KEY (tenant_id,source_id) REFERENCES migration_source (tenant_id,source_id) ON DELETE RESTRICT;
ALTER TABLE migration_request ADD CONSTRAINT fk_migration_request_migration_match FOREIGN KEY (tenant_id,check_id,source_id,input_hash) REFERENCES migration_match (tenant_id,check_id,source_id,input_hash) ON DELETE RESTRICT;
ALTER TABLE migration_request ADD CONSTRAINT fk_migration_request_migration_request FOREIGN KEY (tenant_id,previous_request_id) REFERENCES migration_request (tenant_id,request_id) ON DELETE RESTRICT;
ALTER TABLE migration_request ADD CONSTRAINT fk_migration_request_account FOREIGN KEY (account_id) REFERENCES account (account_id) ON DELETE RESTRICT;
ALTER TABLE migration_request ADD CONSTRAINT fk_migration_request_withdrawal_request FOREIGN KEY (withdrawal_id) REFERENCES withdrawal_request (withdrawal_id) ON DELETE RESTRICT;
ALTER TABLE migration_request ADD CONSTRAINT fk_migration_request_original FOREIGN KEY (tenant_id,original_request_id,source_id,account_id,final_result) REFERENCES migration_request (tenant_id,request_id,source_id,account_id,final_result) ON DELETE RESTRICT;
ALTER TABLE migration_guidance ADD CONSTRAINT fk_migration_guidance_migration_request FOREIGN KEY (tenant_id,request_id) REFERENCES migration_request (tenant_id,request_id) ON DELETE RESTRICT;
ALTER TABLE driver_stop_submission ADD CONSTRAINT fk_driver_stop_submission_driver_stop_request FOREIGN KEY (tenant_id,driver_id,stop_id) REFERENCES driver_stop_request (tenant_id,driver_id,stop_id) ON DELETE RESTRICT;
ALTER TABLE session_sync ADD CONSTRAINT fk_session_sync_account FOREIGN KEY (account_id) REFERENCES account (account_id) ON DELETE RESTRICT;
ALTER TABLE used_refresh ADD CONSTRAINT fk_used_refresh_account FOREIGN KEY (account_id) REFERENCES account (account_id) ON DELETE RESTRICT;
ALTER TABLE withdrawal_attempt ADD CONSTRAINT fk_withdrawal_attempt_withdrawal_request FOREIGN KEY (withdrawal_id) REFERENCES withdrawal_request (withdrawal_id) ON DELETE RESTRICT;
ALTER TABLE first_login_application ADD CONSTRAINT fk_first_login_application_account FOREIGN KEY (account_id) REFERENCES account (account_id) ON DELETE RESTRICT;
ALTER TABLE manual_check ADD CONSTRAINT fk_manual_check_withdrawal_request FOREIGN KEY (withdrawal_id) REFERENCES withdrawal_request (withdrawal_id) ON DELETE RESTRICT;
ALTER TABLE manual_check ADD CONSTRAINT fk_manual_check_driver_stop_request FOREIGN KEY (stop_id) REFERENCES driver_stop_request (stop_id) ON DELETE RESTRICT;
ALTER TABLE manual_check ADD CONSTRAINT fk_manual_check_account FOREIGN KEY (assignee_id) REFERENCES account (account_id) ON DELETE RESTRICT;
ALTER TABLE withdrawal_attempt ADD CONSTRAINT fk_withdrawal_attempt_manual_check FOREIGN KEY (assignment_ref) REFERENCES manual_check (manual_check_id) ON DELETE RESTRICT;

CREATE UNIQUE INDEX uq_account_login ON account (login_id) WHERE login_id IS NOT NULL;
CREATE UNIQUE INDEX uq_account_master ON account (tenant_id) WHERE role_code='TENANT_MASTER';
CREATE UNIQUE INDEX uq_account_root ON account (role_code) WHERE role_code IN ('ROOT','CENTRAL_MASTER');
CREATE INDEX ix_account_list ON account (tenant_id,role_code,status,account_id);
COMMENT ON INDEX uq_account_login IS 'D 15·61 · 직원 고정 ID와 시민 아이디를 함께 중복 차단(시민 아이디는 소문자로 저장)';
COMMENT ON INDEX uq_account_master IS 'D 03 · 색인 제안 · 지자체당 MASTER 한 명';
COMMENT ON INDEX uq_account_root IS 'D 26 · 단일 계정 제약 제안 · 중앙 단일 계정';
COMMENT ON INDEX ix_account_list IS 'D 15 · 색인 제안 · 관할 관리자·기사 조회';
CREATE UNIQUE INDEX uq_staff_contact_current ON staff_contact (account_id) WHERE ended_at IS NULL;
COMMENT ON INDEX uq_staff_contact_current IS 'D 04 · 색인 제안 · 현재 담당 한 명';
-- D-ACC-88 · F-ACC-12 관리자 계정 조회, F-ACC-15 배송기사 계정 조회
CREATE INDEX ix_staff_contact_latest ON staff_contact (account_id, contact_id DESC);
COMMENT ON INDEX ix_staff_contact_latest IS 'D-ACC-88 · 교체·종료 이력을 포함한 계정별 마지막 담당자 조회';
CREATE UNIQUE INDEX uq_staff_request_issue ON staff_request (function_code,actor_id,coalesce(tenant_id,'000'),request_id) WHERE function_code IN ('F-ACC-11','F-ACC-14','F-ACC-18');
CREATE UNIQUE INDEX uq_staff_request_change ON staff_request (function_code,actor_id,request_id) WHERE function_code IN ('F-ACC-13','F-ACC-16');
COMMENT ON INDEX uq_staff_request_issue IS 'D 02·03·11 · S4 · 부록 B.1 · 발급자와 발급 관할에서 요청 중복 방지';
COMMENT ON INDEX uq_staff_request_change IS 'D 04·11 · S6 · 부록 B.1 · 종류나 대상 변경으로 같은 변경 요청을 재사용할 수 없음';
CREATE INDEX ix_signup_proof_expire ON signup_proof (expires_at);
CREATE UNIQUE INDEX uq_signup_proof_in_use ON signup_proof (account_id) WHERE proof_type='FIRST_LOGIN' AND status='IN_USE';
CREATE UNIQUE INDEX uq_signup_proof_request ON signup_proof (signup_request_id) WHERE signup_request_id IS NOT NULL AND (proof_type<>'FIRST_LOGIN' OR status<>'INVALID');
COMMENT ON INDEX ix_signup_proof_expire IS 'D 20 · 색인 제안 · 만료 정리';
COMMENT ON INDEX uq_signup_proof_in_use IS 'D 40 · 색인 제안 · 회원별 첫 로그인 증표 사용 중복 방지';
COMMENT ON INDEX uq_signup_proof_request IS 'D 20·40 · F-ACC-30 A1 · 일반 가입은 완료 결과 포함, 첫 로그인은 폐기 확인값 제외';
CREATE INDEX ix_login_session_expiry ON login_session (absolute_expires_at);
COMMENT ON INDEX ix_login_session_expiry IS 'D 34 · 색인 제안 · 기한 도래 세션 정리';
CREATE UNIQUE INDEX uq_withdrawal_request_ongoing ON withdrawal_request (account_id) WHERE status IN ('PENDING','CONFIRMED');
CREATE INDEX ix_withdrawal_request_retry ON withdrawal_request (next_check_at) WHERE status='PENDING';
COMMENT ON INDEX uq_withdrawal_request_ongoing IS 'D 17 · 색인 제안 · 동시 탈퇴 차단';
COMMENT ON INDEX ix_withdrawal_request_retry IS 'D 32 · 색인 제안 · 미확정 탈퇴 회수';
CREATE UNIQUE INDEX uq_driver_stop_request_active ON driver_stop_request (driver_id) WHERE status='PENDING' OR (status='CONFIRMED' AND resumed_at IS NULL);
CREATE INDEX ix_driver_stop_request_due ON driver_stop_request (next_check_at) WHERE status='PENDING';
COMMENT ON INDEX uq_driver_stop_request_active IS 'D 29 · 색인 제안 · 신규 중지 경합 차단';
COMMENT ON INDEX ix_driver_stop_request_due IS 'D 29 · 색인 제안 · 미확정 기사 중지 확인';
CREATE UNIQUE INDEX uq_migration_source_issued ON migration_source (tenant_id,source_system_id,legacy_member_key,issue_round) WHERE issue_round IS NOT NULL;
CREATE UNIQUE INDEX uq_migration_source_unissued ON migration_source (tenant_id,source_system_id,legacy_member_key) WHERE issue_round IS NULL;
COMMENT ON INDEX uq_migration_source_issued IS 'D 41 · 색인 제안 · 발급 차수를 포함한 원천 참조';
COMMENT ON INDEX uq_migration_source_unissued IS 'D 41 · 색인 제안 · 차수 없는 동일 원천 중복 차단';
CREATE INDEX ix_migration_match_signup ON migration_match (phone_key,phone_key_version,tenant_id,source_id) WHERE result='CLEAR';
CREATE UNIQUE INDEX uq_migration_pass_receipt ON migration_request (pass_receipt_id) WHERE pass_receipt_id IS NOT NULL;
CREATE UNIQUE INDEX uq_migration_waiting_source ON migration_request (tenant_id,source_id) WHERE status='WAITING' OR (status='HELD' AND hold_reason IS NOT NULL);
CREATE INDEX ix_migration_match_phone ON migration_match (check_id,phone_key);
COMMENT ON INDEX ix_migration_match_phone IS 'D 41 · 색인 제안 · 500명 분할 전 중복 그룹';
CREATE INDEX ix_migration_request_owner ON migration_request (account_id,tenant_id);
CREATE UNIQUE INDEX uq_migration_request_primary_result ON migration_request (tenant_id,source_id) WHERE final_result IS NOT NULL AND original_request_id IS NULL;
COMMENT ON INDEX ix_migration_request_owner IS 'D 44 · 색인 제안 · 본인 지역·탈퇴 시 대상 추출';
COMMENT ON INDEX uq_migration_request_primary_result IS 'D 39·41·43 · NF-ACC-06 · 원천 회원별 최초 결과 한 건, 종료 이후도 유지';
CREATE INDEX ix_migration_guidance_expiry ON migration_guidance (expires_at);
COMMENT ON INDEX ix_migration_guidance_expiry IS 'D 44 · 색인 제안 · 기한 경과 안내 정리';
CREATE INDEX ix_audit_receipt_pending ON audit_receipt (created_at) WHERE confirmed_at IS NULL;
COMMENT ON INDEX ix_audit_receipt_pending IS 'D 24 · 색인 제안 · 발신 측 누락 대조';
CREATE INDEX ix_driver_stop_submission_stop ON driver_stop_submission (stop_id);
COMMENT ON INDEX ix_driver_stop_submission_stop IS 'D 29 · 부록 B.1 · 경합 제출 확인';
CREATE INDEX ix_session_sync_retry ON session_sync (next_attempt_at) WHERE applied_at IS NULL;
CREATE INDEX ix_session_sync_verify ON session_sync (recheck_at) WHERE verified_at IS NULL;
COMMENT ON INDEX ix_session_sync_retry IS 'D 36 · 부록 B.1 · 미반영 재시도';
COMMENT ON INDEX ix_session_sync_verify IS 'D 36 · 부록 B.1 · 성공 후 재확인';
CREATE INDEX ix_used_refresh_expiry ON used_refresh (expires_at);
COMMENT ON INDEX ix_used_refresh_expiry IS 'D 34 · 색인 제안 · 만료 정리';
CREATE UNIQUE INDEX uq_withdrawal_attempt_claim ON withdrawal_attempt (withdrawal_id,service) WHERE result='CLAIMED';
COMMENT ON INDEX uq_withdrawal_attempt_claim IS 'D 25·32 · 부록 B.1 · 동시 선점 방지';
CREATE INDEX ix_migration_agency_retention ON migration_agency (retention_until);
COMMENT ON INDEX ix_migration_agency_retention IS 'D 42 · 색인 제안 · 기관 최장 기한 검토';
CREATE UNIQUE INDEX uq_first_login_application_active ON first_login_application (account_id) WHERE status IN ('IN_PROGRESS','APPROVED');
COMMENT ON INDEX uq_first_login_application_active IS 'D 40 · 색인 제안 · 회원별 미종료 동의 한 건';
CREATE UNIQUE INDEX uq_manual_check_open ON manual_check (kind,(coalesce(withdrawal_id,stop_id))) WHERE status='OPEN';
COMMENT ON INDEX uq_manual_check_open IS 'D 52 · 종류와 원 요청마다 열린 건 하나';
CREATE INDEX ix_manual_check_assignee ON manual_check (assignee_id,opened_at) WHERE status='OPEN';
COMMENT ON INDEX ix_manual_check_assignee IS 'D 50·52 · 담당자별 열린 배정 건, 중지 전 남은 건수';
CREATE INDEX ix_manual_check_queue ON manual_check (opened_at,manual_check_id) WHERE status='OPEN';
COMMENT ON INDEX ix_manual_check_queue IS 'D 52 · 열린 건 목록과 배정 대기';
CREATE INDEX ix_outbox_pending ON outbox_event (next_attempt_at) WHERE status='PENDING';

CREATE FUNCTION protect_input() RETURNS trigger LANGUAGE plpgsql SET search_path=central_account,pg_catalog AS $$
BEGIN
  IF TG_TABLE_NAME='migration_agency' THEN
    -- 기관 최장 기한은 서비스 개시 때 한 번만 정한다.
    IF OLD.retention_until IS NULL OR NEW.retention_until IS NOT DISTINCT FROM OLD.retention_until THEN RETURN NEW; END IF;
  ELSIF TG_TABLE_NAME='driver_stop_request' THEN
    IF (NEW.driver_id,NEW.tenant_id,NEW.reason,NEW.actor_id,NEW.first_deadline) IS NOT DISTINCT FROM
       (OLD.driver_id,OLD.tenant_id,OLD.reason,OLD.actor_id,OLD.first_deadline) THEN RETURN NEW; END IF;
  ELSIF TG_TABLE_NAME='migration_request' THEN
    -- 종료 건은 대조값을 비울 수 있다(파기). 행은 남겨 같은 원천의 늦은 재반영을 막는다.
    IF OLD.created_at IS DISTINCT FROM NEW.created_at
    THEN RAISE EXCEPTION 'immutable registration time' USING ERRCODE='23514'; END IF;
    IF (OLD.check_id,OLD.source_id,OLD.previous_request_id) IS DISTINCT FROM (NEW.check_id,NEW.source_id,NEW.previous_request_id)
       AND NOT (OLD.status='CLOSED' AND NEW.status='CLOSED' AND NEW.check_id IS NULL AND OLD.source_id IS NOT DISTINCT FROM NEW.source_id)
       AND OLD.check_id IS NOT NULL THEN RAISE EXCEPTION 'original request changed' USING ERRCODE='23514'; END IF;
    IF (OLD.first_result,OLD.first_reason) IS NOT DISTINCT FROM (NEW.first_result,NEW.first_reason)
       AND (OLD.input_hash IS NOT DISTINCT FROM NEW.input_hash OR (OLD.status='CLOSED' AND NEW.status='CLOSED' AND NEW.input_hash IS NULL))
       AND (OLD.final_result IS NULL OR OLD.final_result IS NOT DISTINCT FROM NEW.final_result) THEN RETURN NEW; END IF;
  END IF;
  RAISE EXCEPTION 'immutable initial input' USING ERRCODE='23514';
END;
$$;
CREATE TRIGGER trg_agency BEFORE UPDATE ON migration_agency FOR EACH ROW EXECUTE FUNCTION protect_input();
CREATE TRIGGER trg_stop BEFORE UPDATE ON driver_stop_request FOR EACH ROW EXECUTE FUNCTION protect_input();
CREATE TRIGGER trg_submission BEFORE UPDATE ON driver_stop_submission FOR EACH ROW EXECUTE FUNCTION protect_input();
CREATE TRIGGER trg_first BEFORE UPDATE ON migration_request FOR EACH ROW EXECUTE FUNCTION protect_input();

CREATE VIEW withdrawal_cancel_target AS SELECT DISTINCT withdrawal_id,service FROM withdrawal_attempt WHERE called_at IS NOT NULL;
CREATE FUNCTION finish_attempt(req varchar, aid varchar, due timestamptz, verdict varchar)
RETURNS boolean LANGUAGE plpgsql SET search_path=central_account,pg_catalog AS $$
DECLARE target text;
BEGIN
  PERFORM 1 FROM withdrawal_request WHERE withdrawal_id=req AND status='PENDING' FOR UPDATE;
  IF NOT FOUND OR verdict NOT IN ('APPROVED','REJECTED','UNKNOWN') THEN RETURN false; END IF;
  UPDATE withdrawal_attempt SET result=verdict,finished_at=clock_timestamp()
    WHERE withdrawal_id=req AND attempt_id=aid AND deadline=due AND result='CLAIMED'
    AND (operator_id IS NOT NULL)=(SELECT manual_at IS NOT NULL FROM withdrawal_request WHERE withdrawal_id=req)
    AND called_at IS NOT NULL AND clock_timestamp()<deadline RETURNING service INTO target;
  IF NOT FOUND THEN RETURN false; END IF;
  UPDATE withdrawal_request SET rental_lock=CASE WHEN target='RENTAL' THEN verdict ELSE rental_lock END,
    billing_lock=CASE WHEN target='BILLING' THEN verdict ELSE billing_lock END WHERE withdrawal_id=req;
  RETURN true;
END;
$$;
CREATE VIEW reused_current_refresh AS
 SELECT r.account_id,r.session_id,r.session_version,r.token_hash FROM used_refresh r
 JOIN login_session l USING(account_id,session_id,session_version)
 WHERE r.expires_at>statement_timestamp() AND l.absolute_expires_at>statement_timestamp();
CREATE FUNCTION ensure_first_login() RETURNS trigger LANGUAGE plpgsql SET search_path=central_account,pg_catalog AS $$
BEGIN
  IF NEW.proof_type='FIRST_LOGIN' AND NEW.status='IN_USE' AND NOT EXISTS (
    SELECT FROM first_login_application a WHERE a.signup_request_id=NEW.signup_request_id AND a.account_id=NEW.account_id
    AND a.flow_id=NEW.flow_id AND a.presentation_id=NEW.presentation_id AND a.input_hash=NEW.input_hash AND a.selection=NEW.selection
    AND a.status IN ('IN_PROGRESS','APPROVED') FOR SHARE)
  THEN RAISE EXCEPTION 'missing or mismatched first login application' USING ERRCODE='23514'; END IF;
  RETURN NEW;
END;
$$;
CREATE TRIGGER trg_proof AFTER INSERT OR UPDATE ON signup_proof FOR EACH ROW EXECUTE FUNCTION ensure_first_login();
-- D-ACC-82. 정정 뒤에는 최초 요청의 불변 입력 대신 같은 원천의 정정 검사로 대조한다.
CREATE FUNCTION registration_match(r migration_request) RETURNS SETOF migration_match
LANGUAGE sql STABLE SET search_path=central_account,pg_catalog AS $$
 SELECT m.* FROM migration_request q JOIN migration_match m USING(tenant_id,check_id,source_id)
 WHERE q.tenant_id=r.tenant_id AND q.source_id=r.source_id AND q.status='REGISTERED'
   AND (q.request_id=coalesce(r.original_request_id,r.request_id)
        OR (q.original_request_id=coalesce(r.original_request_id,r.request_id) AND q.previous_request_id IS NOT NULL))
 ORDER BY (q.previous_request_id IS NOT NULL AND q.original_request_id IS NOT NULL) DESC,
          q.created_at DESC,q.request_id DESC LIMIT 1
$$;

-- F-ACC-30 이관 회원 첫 로그인. 잠금 후 만료 건을 닫고, 이번 불일치를 보류하기 전에 호출한다.
-- 회원 입력을 대조할 버전만 고른다. 기관 대조값과 실제 키는 반환하지 않는다.
CREATE FUNCTION first_login_key_versions(p_account_id varchar, p_latest_name bigint, p_latest_birth_date bigint)
RETURNS TABLE(identity_key_version bigint, birth_date_key_version bigint)
LANGUAGE plpgsql STABLE SET search_path=central_account,pg_catalog AS $$
BEGIN
  RETURN QUERY
    SELECT coalesce(max(m.identity_key_version),p_latest_name),
           coalesce(max(m.birth_date_key_version),p_latest_birth_date)
    FROM migration_request r
    JOIN migration_source s ON s.tenant_id=r.tenant_id AND s.source_id=r.source_id AND s.retention_years IS NOT NULL
    LEFT JOIN LATERAL registration_match(r) m ON true
    LEFT JOIN tenant_followup f ON f.tenant_id=r.tenant_id
    WHERE r.account_id=p_account_id AND r.status='REGISTERED' AND r.hold_reason IS NULL
      AND f.ended_at IS NULL
    HAVING count(*)>0 AND bool_and(m.result IS NOT DISTINCT FROM 'CLEAR')
       AND p_latest_name BETWEEN 1 AND 9007199254740991 AND p_latest_birth_date BETWEEN 1 AND 9007199254740991
       AND count(DISTINCT m.identity_key_version)<=1 AND count(DISTINCT m.birth_date_key_version)<=1;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'unverifiable first login key versions' USING ERRCODE='23514';
  END IF;
END $$;

-- 누락 허용은 기관 자료에만 적용한다. 키 버전이 다르면 불일치로 확정하지 않는다.
CREATE FUNCTION migration_identity_result(p citizen_profile,m migration_match) RETURNS text
LANGUAGE sql IMMUTABLE AS $$
 SELECT CASE
   WHEN m.result IS DISTINCT FROM 'CLEAR' OR p.verified_at IS NULL OR p.phone_key IS NULL
     OR p.phone_key IS DISTINCT FROM m.phone_key OR p.phone_key_version IS DISTINCT FROM m.phone_key_version
     OR p.identity_key_source IS DISTINCT FROM 'PHONE_NAME' OR p.identity_key IS NULL
     OR (m.birth_date_key IS NOT NULL AND p.birth_date_key IS NULL)
     OR (m.identity_key IS NOT NULL AND p.identity_key_version IS DISTINCT FROM m.identity_key_version)
     OR (m.birth_date_key IS NOT NULL AND p.birth_date_key_version IS DISTINCT FROM m.birth_date_key_version)
   THEN 'UNVERIFIABLE'
   WHEN m.identity_key IS NULL AND m.birth_date_key IS NULL THEN 'PASS_REQUIRED'
   WHEN m.identity_key IS NOT NULL AND m.identity_key<>p.identity_key THEN 'NAME_MISMATCH'
   WHEN m.birth_date_key IS NOT NULL AND m.birth_date_key<>p.birth_date_key THEN 'BIRTH_DATE_MISMATCH'
   ELSE 'MATCH' END
$$;

-- F-ACC-29 P2. 접수만 남은 번호는 원천·검사 판을 검증한 뒤 원 등록의 현재 결과를 읽는다.
-- 인수 전용 행은 등록·연결·만료 처리에 참여하지 않는다.
CREATE FUNCTION migration_handover_result(p_tenant text, p_migration text, p_request text)
RETURNS text LANGUAGE sql STABLE SET search_path=central_account,pg_catalog AS $$
 SELECT CASE
   WHEN r.handover_ref IS NOT NULL THEN r.stored_result
   WHEN r.status='CLOSED' OR h.closed_at IS NOT NULL THEN 'CLOSED'
   WHEN r.request_id IS NULL AND h.request_id IS NULL THEN 'NONE'
   WHEN r.request_id IS NOT NULL AND h.request_id IS NOT NULL AND
        (r.source_id,r.check_id) IS DISTINCT FROM (h.source_id,h.check_id) THEN 'HELD'
   WHEN c.status IS DISTINCT FROM 'DONE' OR (c.migration_id IS NOT NULL AND c.migration_id<>p_migration) THEN 'HELD'
   -- F-ACC-29 P2. 운영 종료로 대조값을 파기한 뒤에는 원 등록과 중복 접수의 비식별 근거를 대조한다.
   WHEN r.request_id IS NULL AND m.source_id IS NULL AND c.is_replay_purged AND h.first_result<>'REJECTED' AND EXISTS (
     SELECT FROM migration_receipt proof JOIN migration_request q USING(tenant_id,migration_id,source_id,request_id)
     WHERE proof.tenant_id=h.tenant_id AND proof.migration_id=h.migration_id AND proof.source_id=h.source_id
       AND proof.check_id=h.check_id AND proof.member_ref_hash=h.member_ref_hash
       AND q.status='CLOSED' AND q.close_reason='TENANT_ENDED' AND q.original_request_id IS NULL
   ) THEN 'CLOSED'
   WHEN m.source_id IS NULL
        OR (h.request_id IS NOT NULL AND h.member_ref_hash IS DISTINCT FROM m.member_ref_hash)
        OR (r.request_id IS NOT NULL AND r.input_hash IS DISTINCT FROM m.input_hash) THEN 'HELD'
   WHEN r.request_id IS NOT NULL THEN
        CASE WHEN r.status='HELD' OR r.hold_reason IS NOT NULL THEN 'HELD'
             ELSE coalesce(r.final_result,r.first_result) END
   WHEN h.first_result='REJECTED' THEN 'REJECTED'
   WHEN original.status='CLOSED' THEN 'CLOSED'
   WHEN original.status='WAITING' THEN 'WAITING'
   WHEN original.status='REGISTERED' AND original.hold_reason IS NULL THEN original.final_result
   ELSE 'HELD' END
 FROM migration_scope s
 LEFT JOIN migration_request r ON r.tenant_id=s.tenant_id AND r.migration_id=s.migration_id AND r.request_id=p_request
 LEFT JOIN migration_receipt h ON h.tenant_id=s.tenant_id AND h.migration_id=s.migration_id AND h.request_id=p_request
 LEFT JOIN migration_check c ON c.tenant_id=s.tenant_id AND c.legacy_org_id=s.legacy_org_id
      AND c.check_id=coalesce(r.check_id,h.check_id)
 LEFT JOIN migration_match m ON m.tenant_id=c.tenant_id AND m.check_id=c.check_id
      AND m.source_id=coalesce(r.source_id,h.source_id)
 LEFT JOIN LATERAL (
   SELECT q.status,q.hold_reason,q.final_result
   FROM migration_request q
   WHERE r.request_id IS NULL AND q.tenant_id=s.tenant_id AND q.migration_id=s.migration_id
     AND q.source_id=h.source_id AND q.check_id=h.check_id AND q.input_hash=m.input_hash
     AND q.status<>'RECEIVED'
   ORDER BY q.created_at DESC,q.request_id LIMIT 1
 ) original ON true
 WHERE s.tenant_id=p_tenant AND s.migration_id=p_migration
$$;

-- F-ACC-29 P5. 서비스와 DB가 같은 근거로 종전 미완료 건 하나만 찾는다.
CREATE FUNCTION late_retention_decision(p_tenant text,p_source text,p_final text,p_previous text,
  p_version text,p_years integer,p_at timestamptz)
RETURNS TABLE(request_id varchar,decision text) LANGUAGE sql STABLE SET search_path=central_account,pg_catalog AS $$
 SELECT r.request_id,CASE
   WHEN NOT EXISTS (SELECT FROM first_login_application app WHERE app.account_id=a.account_id
                      AND app.status='COMPLETED' AND app.approved_at<=a.joined_at)
     OR NOT EXISTS (SELECT FROM migration_check c JOIN migration_match m USING(tenant_id,check_id)
                     WHERE c.tenant_id=r.tenant_id AND c.legacy_org_id=g.legacy_org_id AND c.status='DONE'
                       AND c.snapshot_version=p_version AND c.migration_id=p_final
                       AND (EXISTS (SELECT FROM migration_scope b WHERE b.tenant_id=c.tenant_id
                             AND b.legacy_org_id=c.legacy_org_id AND b.migration_id=p_previous)
                         OR (proof.verified AND r.migration_id=p_final AND c.check_id=r.check_id
                             AND NOT EXISTS (SELECT FROM migration_scope b WHERE b.tenant_id=c.tenant_id
                                  AND b.migration_id=p_previous)))
                       AND m.source_id=r.source_id AND m.result='CLEAR')
     OR reg.status IS DISTINCT FROM 'DONE' OR reg.legacy_org_id IS DISTINCT FROM g.legacy_org_id
     OR (reg.migration_id IS NOT NULL AND reg.migration_id<>r.migration_id)
     OR mm.input_hash IS DISTINCT FROM r.input_hash OR mm.result IS DISTINCT FROM 'CLEAR'
     THEN 'UNVERIFIABLE'
   WHEN p_at>=migration_deadline(f.service_opened_at,p_years) THEN 'EXPIRED'
   WHEN p.identity_key_source='PHONE_NAME' AND p.verified_at IS NOT NULL AND (
     p.phone_key_version<>mm.phone_key_version OR p.identity_key_version<>mm.identity_key_version
     OR p.birth_date_key_version<>mm.birth_date_key_version) THEN 'RECHECK_KEYS'
   ELSE migration_identity_result(p,mm) END
 FROM migration_request r JOIN migration_source s USING(tenant_id,source_id,account_id)
 JOIN migration_scope g USING(tenant_id,migration_id)
 JOIN account a USING(account_id) JOIN tenant_followup f ON f.tenant_id=r.tenant_id
 LEFT JOIN citizen_profile p ON p.account_id=r.account_id
 LEFT JOIN migration_check reg ON reg.tenant_id=r.tenant_id AND reg.check_id=r.check_id
 LEFT JOIN migration_match mm ON mm.tenant_id=r.tenant_id AND mm.check_id=r.check_id AND mm.source_id=r.source_id
 -- API-ACC-96이 같은 거래에서 검증한 원 등록·원천·판·연수에만 최초 판 예외를 적용한다.
 CROSS JOIN LATERAL (SELECT current_setting('moduta.retention_evidence',true)=
   jsonb_build_array(r.tenant_id,r.source_id,r.request_id,r.migration_id,p_final,p_previous,p_version,p_years)::text
   AS verified) proof
 WHERE r.tenant_id=p_tenant AND r.source_id=p_source AND r.status='REGISTERED'
   AND r.original_request_id IS NULL AND r.previous_request_id IS NULL AND r.first_result IN ('CREATED','LINKED')
   AND (r.migration_id IN (p_previous,p_final)
     OR (proof.verified AND reg.migration_id=r.migration_id AND EXISTS (
       SELECT FROM migration_check prior JOIN migration_match member USING(tenant_id,check_id)
       WHERE prior.tenant_id=r.tenant_id AND prior.legacy_org_id=g.legacy_org_id AND prior.status='DONE'
         AND prior.migration_id=p_previous AND member.source_id=r.source_id)))
   AND r.created_at<=a.joined_at AND s.created_at<=a.joined_at
   AND a.role_code='CITIZEN' AND a.status='ACTIVE' AND a.joined_at<p_at AND f.ended_at IS NULL
   AND NOT s.is_closed AND s.retention_years IS NULL AND s.phone_cipher IS NULL
   AND r.first_login_event_id IS NULL AND r.first_login_completed_at IS NULL AND r.hold_reason IS NULL
   AND r.withdrawal_id IS NULL AND r.pass_receipt_id IS NULL
   AND NOT EXISTS (SELECT FROM migration_request other WHERE other.tenant_id=r.tenant_id
       AND other.source_id=r.source_id AND other.request_id<>r.request_id AND other.status='REGISTERED')
$$;

-- API-ACC-93과 F-ACC-24는 기간 지연으로 보류된 원 등록만 다시 만료 대상으로 삼는다.
CREATE FUNCTION late_retention_held(s migration_source) RETURNS boolean
LANGUAGE sql STABLE SET search_path=central_account,pg_catalog AS $$
 SELECT s.retention_rechecked_at IS NOT NULL AND NOT s.is_closed AND EXISTS (
   SELECT FROM migration_request r JOIN account a USING(account_id)
   WHERE r.tenant_id=s.tenant_id AND r.source_id=s.source_id AND r.account_id=s.account_id
     AND a.status='ACTIVE' AND r.status='REGISTERED' AND r.original_request_id IS NULL
     AND r.held_at=s.retention_rechecked_at AND r.hold_reason IN ('NAME_MISMATCH','BIRTH_DATE_MISMATCH')
     AND r.first_login_event_id IS NULL AND r.first_login_completed_at IS NULL
     AND NOT EXISTS (SELECT FROM migration_request x WHERE x.tenant_id=r.tenant_id
       AND x.source_id=r.source_id AND x.request_id<>r.request_id AND x.status<>'CLOSED'))
$$;

-- 최초 기간만 단독으로 저장하면 API-ACC-62가 대기를 잘못 해제한다. 같은 거래의 판정 결과까지 확인한다.
CREATE FUNCTION check_late_retention() RETURNS trigger LANGUAGE plpgsql SET search_path=central_account,pg_catalog AS $$
BEGIN
 IF NOT EXISTS (
   SELECT FROM migration_request r
   WHERE r.tenant_id=NEW.tenant_id AND r.source_id=NEW.source_id AND r.account_id=NEW.account_id
     AND r.original_request_id IS NULL AND (
       (r.status='REGISTERED' AND r.first_login_completed_at=NEW.retention_rechecked_at AND r.first_login_event_id IS NOT NULL)
       OR (r.status='REGISTERED' AND r.held_at=NEW.retention_rechecked_at AND r.hold_reason IN ('NAME_MISMATCH','BIRTH_DATE_MISMATCH'))
       OR (r.status='CLOSED' AND r.closed_at=NEW.retention_rechecked_at AND r.close_reason='RETENTION_EXPIRED')))
 THEN RAISE EXCEPTION 'missing late retention outcome' USING ERRCODE='23514'; END IF;
 RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER trg_late_retention AFTER UPDATE ON migration_source
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW
 WHEN (OLD.retention_rechecked_at IS NULL AND NEW.retention_rechecked_at IS NOT NULL)
 EXECUTE FUNCTION check_late_retention();

CREATE FUNCTION guard_migration() RETURNS trigger LANGUAGE plpgsql SET search_path=central_account,pg_catalog AS $$
DECLARE src migration_source%ROWTYPE; moved boolean := false; prev_owner varchar(40);
BEGIN
 IF TG_TABLE_NAME='migration_source' THEN
   IF NEW.retention_rechecked_at IS DISTINCT FROM OLD.retention_rechecked_at AND (
        OLD.retention_rechecked_at IS NOT NULL OR NEW.retention_rechecked_at<transaction_timestamp()
        OR NEW.retention_rechecked_at>clock_timestamp() OR NEW.retention_years IS NULL
        OR NOT EXISTS (SELECT FROM late_retention_decision(OLD.tenant_id,OLD.source_id,
          NEW.retention_final_id,NEW.retention_previous_id,NEW.retention_source_version,
          NEW.retention_years,NEW.retention_rechecked_at)
          WHERE decision IN ('MATCH','EXPIRED','NAME_MISMATCH','BIRTH_DATE_MISMATCH')))
   THEN RAISE EXCEPTION 'invalid late retention' USING ERRCODE='23514'; END IF;
   -- API-ACC-96: 동일 입력은 그대로 두고 새 판만 반영한다. 종료 뒤에도 마지막 판을 보존한다.
   IF (OLD.retention_final_id,OLD.retention_previous_id,OLD.retention_source_version,OLD.retention_years) IS DISTINCT FROM
      (NEW.retention_final_id,NEW.retention_previous_id,NEW.retention_source_version,NEW.retention_years) THEN
     IF OLD.is_closed OR NEW.is_closed OR NEW.retention_final_id IS NULL
        OR (OLD.retention_final_id IS NOT NULL AND NEW.retention_previous_id IS DISTINCT FROM OLD.retention_final_id)
        OR NEW.retention_final_id IN (OLD.retention_final_id,OLD.retention_previous_id)
        OR NEW.retention_source_version=OLD.retention_source_version
        OR (OLD.account_id IS NOT NULL AND NEW.retention_rechecked_at IS NOT DISTINCT FROM OLD.retention_rechecked_at
            AND NOT EXISTS (
          SELECT FROM account WHERE account_id=OLD.account_id AND status='FIRST_LOGIN'))
     THEN RAISE EXCEPTION 'invalid retention predecessor' USING ERRCODE='23514'; END IF;
   END IF;
   IF NEW.is_closed THEN
     NEW.phone_cipher := NULL;
     NEW.name_cipher := NULL;
     NEW.birth_date_cipher := NULL;
   END IF;
   IF OLD.account_id IS NULL AND NEW.account_id IS NOT NULL AND OLD.phone_cipher IS NOT NULL AND pg_trigger_depth()=1
   THEN RAISE EXCEPTION 'link through migration request' USING ERRCODE='23514'; END IF;
   -- 첫 로그인 전 계정을 파기할 때 종료한 원천의 소유 회원과 기존 회원번호 암호문을 비운다. 원천 식별값과 종료 표시는 남는다.
   -- 열린 원천의 소유 회원은 첫 로그인 전 계정에서, 유효한 모든 건과 일치하는 정상 계정으로만 옮긴다(F-ACC-32 A3, D-ACC-72).
   IF OLD.account_id IS NOT NULL AND NEW.account_id IS NOT NULL AND NEW.account_id<>OLD.account_id
      AND NOT OLD.is_closed AND NOT NEW.is_closed THEN
     PERFORM 1 FROM migration_request r
       JOIN LATERAL registration_match(r) m ON true
       JOIN citizen_profile p ON p.account_id=NEW.account_id AND migration_identity_result(p,m)='MATCH'
       JOIN account n ON n.account_id=p.account_id
       JOIN account o ON o.account_id=OLD.account_id
       WHERE r.tenant_id=OLD.tenant_id AND r.source_id=OLD.source_id AND r.account_id=OLD.account_id
         AND r.status='REGISTERED' AND r.original_request_id IS NULL AND r.hold_reason IS NULL
         -- 만료 건을 먼저 닫는다. 남은 한 건이라도 다르면 일부 원천만 넘기지 않는다.
         AND NOT EXISTS (
           SELECT FROM migration_request x LEFT JOIN LATERAL registration_match(x) y ON true
           WHERE x.account_id=OLD.account_id AND x.status='REGISTERED'
             AND (x.hold_reason IS NOT NULL OR migration_identity_result(p,y)<>'MATCH'))
         AND n.role_code='CITIZEN' AND n.status='ACTIVE' AND o.status='FIRST_LOGIN' FOR UPDATE OF p,n,o;
     moved := FOUND;
   END IF;
   IF (OLD.account_id IS NOT NULL AND NEW.account_id IS DISTINCT FROM OLD.account_id
        AND NOT (OLD.is_closed AND NEW.account_id IS NULL) AND NOT moved)
      OR (OLD.is_closed AND NOT NEW.is_closed) OR
       (OLD.tenant_id,OLD.source_system_id,OLD.legacy_member_key,OLD.issue_round) IS DISTINCT FROM
       (NEW.tenant_id,NEW.source_system_id,NEW.legacy_member_key,NEW.issue_round)
   THEN RAISE EXCEPTION 'immutable source identity' USING ERRCODE='23514'; END IF;
   RETURN NEW;
 END IF;
 IF TG_OP='UPDATE' AND (OLD.tenant_id,OLD.migration_id,OLD.request_id) IS DISTINCT FROM (NEW.tenant_id,NEW.migration_id,NEW.request_id)
 THEN RAISE EXCEPTION 'immutable migration request scope' USING ERRCODE='23514'; END IF;
 IF NEW.check_id IS NOT NULL AND NOT EXISTS (
   SELECT FROM migration_scope s JOIN migration_check c USING(tenant_id,legacy_org_id)
   WHERE s.tenant_id=NEW.tenant_id AND s.migration_id=NEW.migration_id AND c.check_id=NEW.check_id)
 THEN RAISE EXCEPTION 'precheck outside scope' USING ERRCODE='23503'; END IF;
 -- API-ACC-63 인수 당시 값은 재시도·종료 후에도 유지한다.
 IF TG_OP='UPDATE' AND OLD.handover_ref IS NOT NULL THEN
   IF (NEW.tenant_id,NEW.migration_id,NEW.request_id,NEW.handover_ref,NEW.received_at,NEW.last_checked_at,NEW.unresolved_reason,NEW.stored_result)
      IS DISTINCT FROM (OLD.tenant_id,OLD.migration_id,OLD.request_id,OLD.handover_ref,OLD.received_at,OLD.last_checked_at,OLD.unresolved_reason,OLD.stored_result)
   THEN RAISE EXCEPTION 'immutable handover receipt' USING ERRCODE='23514'; END IF;
 ELSIF NEW.handover_ref IS NOT NULL THEN
   IF NEW.stored_result IS DISTINCT FROM migration_handover_result(NEW.tenant_id,NEW.migration_id,NEW.request_id)
   THEN RAISE EXCEPTION 'invalid stored result' USING ERRCODE='23514'; END IF;
 END IF;
 -- 종료 건의 파기 갱신: 검사 번호·대조값·회원 번호를 비우는 것만 허용하고 원천·소유자 대조는 다시 하지 않는다.
 IF TG_OP='UPDATE' AND OLD.status='CLOSED' THEN
   IF NEW.status<>'CLOSED' OR NEW.close_reason IS DISTINCT FROM OLD.close_reason
      OR (NEW.source_id,NEW.original_request_id,NEW.tenant_id,NEW.final_result) IS DISTINCT FROM
         (OLD.source_id,OLD.original_request_id,OLD.tenant_id,OLD.final_result)
      OR (NEW.check_id IS NOT NULL AND NEW.check_id IS DISTINCT FROM OLD.check_id)
      OR (NEW.account_id IS NOT NULL AND NEW.account_id IS DISTINCT FROM OLD.account_id)
   THEN RAISE EXCEPTION 'closed or confirmed mapping' USING ERRCODE='23514'; END IF;
   RETURN NEW;
 END IF;
 IF TG_OP='UPDATE' AND OLD.final_result IS NOT NULL AND
       (NEW.account_id,NEW.source_id,NEW.check_id,NEW.original_request_id,NEW.tenant_id) IS DISTINCT FROM
       (OLD.account_id,OLD.source_id,OLD.check_id,OLD.original_request_id,OLD.tenant_id)
 THEN
   -- 확정한 건은 회원 번호만, 원천의 소유 회원을 먼저 옮긴 첫 로그인 전 계정의 등록 건에 한해 바꾼다(F-ACC-32 A3, D-ACC-72).
   -- 본인 대조값과 계정 상태는 원천을 옮길 때 대조했다.
   moved := OLD.status='REGISTERED' AND NEW.status='REGISTERED' AND OLD.hold_reason IS NULL AND NEW.hold_reason IS NULL
     AND NEW.account_id IS NOT NULL
     AND (NEW.source_id,NEW.check_id,NEW.original_request_id,NEW.tenant_id) IS NOT DISTINCT FROM
         (OLD.source_id,OLD.check_id,OLD.original_request_id,OLD.tenant_id)
     AND EXISTS (SELECT FROM migration_source s WHERE s.source_id=NEW.source_id AND s.tenant_id=NEW.tenant_id
                 AND s.account_id=NEW.account_id AND NOT s.is_closed)
     AND EXISTS (SELECT FROM account o WHERE o.account_id=OLD.account_id AND o.status='FIRST_LOGIN');
   IF NOT moved THEN RAISE EXCEPTION 'closed or confirmed mapping' USING ERRCODE='23514'; END IF;
   prev_owner := OLD.account_id;
 END IF;
 -- D-ACC-84. 회원이 입력한 값으로 프로필을 채운 뒤, 정상 전환 전에 불일치 건만 보류한다.
 IF NEW.status='REGISTERED' AND NEW.hold_reason IS NOT NULL AND (TG_OP='INSERT' OR OLD.hold_reason IS DISTINCT FROM NEW.hold_reason) THEN
   PERFORM 1 FROM account WHERE account_id=NEW.account_id AND role_code='CITIZEN' AND status='FIRST_LOGIN' FOR UPDATE;
   IF NOT FOUND AND NOT (TG_OP='UPDATE' AND NEW.hold_reason IN ('NAME_MISMATCH','BIRTH_DATE_MISMATCH')
       AND EXISTS (SELECT FROM migration_source s JOIN tenant_followup f USING(tenant_id)
         WHERE s.tenant_id=NEW.tenant_id AND s.source_id=NEW.source_id AND s.account_id=NEW.account_id
           AND s.retention_rechecked_at=NEW.held_at AND s.retention_rechecked_at>=transaction_timestamp()
           AND f.ended_at IS NULL AND migration_link_allowed(f.service_opened_at,s.retention_years,NEW.held_at)))
   THEN RAISE EXCEPTION 'hold requires first login pending' USING ERRCODE='23514'; END IF;
   IF NEW.hold_reason<>'PHONE_INVALID' AND (TG_OP<>'UPDATE' OR OLD.hold_reason IS NOT NULL OR NOT EXISTS (
     SELECT FROM citizen_profile p JOIN LATERAL registration_match(NEW) m ON true
     WHERE p.account_id=NEW.account_id AND migration_identity_result(p,m)=NEW.hold_reason))
   THEN RAISE EXCEPTION 'unexpected mismatch hold' USING ERRCODE='23514'; END IF;
 END IF;
 IF TG_OP='UPDATE' AND OLD.hold_reason IN ('NAME_MISMATCH','BIRTH_DATE_MISMATCH')
    AND NEW.status='REGISTERED' AND NEW.hold_reason IS DISTINCT FROM OLD.hold_reason THEN
   -- 같은 회원·원천의 정정 요청을 먼저 등록해야 한다. 기존 입력과 최초 결과는 보존한다.
   IF NEW.hold_reason IS NOT NULL OR NOT EXISTS (
     SELECT FROM migration_request q JOIN migration_match m USING(tenant_id,check_id,source_id)
     JOIN citizen_profile p ON p.account_id=q.account_id
     JOIN account a ON a.account_id=p.account_id
     WHERE q.tenant_id=OLD.tenant_id AND q.source_id=OLD.source_id AND q.account_id=OLD.account_id
       AND q.original_request_id=coalesce(OLD.original_request_id,OLD.request_id)
       AND q.previous_request_id IS NOT NULL AND q.check_id<>OLD.check_id AND q.status='REGISTERED'
       AND a.status='ACTIVE' AND migration_identity_result(p,m)='MATCH')
   THEN RAISE EXCEPTION 'verified correction required' USING ERRCODE='23514'; END IF;
 END IF;
 -- D-ACC-73: 지자체·이관 번호가 정한 기관 범위에 대해 최신 종료 차수와 검증을 확인한다.
 IF NEW.close_reason='TENANT_ENDED' THEN
   IF TG_OP<>'UPDATE' OR OLD.status NOT IN ('REGISTERED','WAITING','HELD') THEN
     RAISE EXCEPTION 'expected open registration' USING ERRCODE='23514';
   END IF;
   IF OLD.account_id IS NOT NULL THEN
     PERFORM 1 FROM account WHERE account_id=OLD.account_id AND status='FIRST_LOGIN' FOR UPDATE;
     IF NOT FOUND THEN RAISE EXCEPTION 'not pending first login' USING ERRCODE='23514'; END IF;
   END IF;
   PERFORM 1 FROM migration_scope s JOIN tenant_followup f USING(tenant_id)
     WHERE s.tenant_id=NEW.tenant_id AND s.migration_id=NEW.migration_id
       AND s.list_status='VERIFIED' AND s.end_applied_no=f.applied_no AND f.ended_at IS NOT NULL
     FOR SHARE OF s,f;
   IF NOT FOUND THEN RAISE EXCEPTION 'unverified termination scope' USING ERRCODE='23514'; END IF;
 END IF;
 IF NEW.source_id IS NULL THEN RETURN NEW; END IF;
 -- 같은 번호의 여러 기관이 동시에 등록해도 앞선 등록이 끝난 다음 명령에서 공통 항목을 읽는다.
 IF NEW.status='REGISTERED' AND (TG_OP='INSERT' OR OLD.final_result IS NULL) THEN
   PERFORM 1 FROM account WHERE account_id=NEW.account_id FOR UPDATE;
 END IF;
 SELECT * INTO src FROM migration_source WHERE source_id=NEW.source_id AND tenant_id=NEW.tenant_id FOR UPDATE;
 IF NOT FOUND THEN RAISE EXCEPTION 'unknown source' USING ERRCODE='23503'; END IF;
 IF NEW.status='CLOSED' THEN
   UPDATE migration_source SET is_closed=true WHERE source_id=NEW.source_id;
 ELSIF src.is_closed THEN RAISE EXCEPTION 'source closed' USING ERRCODE='23514';
 END IF;
 IF TG_OP='UPDATE' AND OLD.pass_receipt_id IS NOT NULL AND OLD.pass_receipt_id IS DISTINCT FROM NEW.pass_receipt_id
 THEN RAISE EXCEPTION 'immutable PASS receipt' USING ERRCODE='23514'; END IF;
 IF NEW.status='WAITING' OR (NEW.status='HELD' AND NEW.hold_reason IS NOT NULL) THEN
   IF src.account_id IS NOT NULL OR src.phone_cipher IS NULL OR NOT EXISTS (
     SELECT FROM migration_match m JOIN migration_check c USING(tenant_id,check_id)
     WHERE m.tenant_id=NEW.tenant_id AND m.check_id=NEW.check_id AND m.source_id=NEW.source_id
       AND c.status='DONE' AND m.result='CLEAR'
       AND (src.name_cipher IS NULL)=(m.identity_key IS NULL)
       AND (src.birth_date_cipher IS NULL)=(m.birth_date_key IS NULL)
       AND ((m.identity_key IS NULL AND m.birth_date_key IS NULL)=
            (NEW.status='HELD' AND NEW.hold_reason='PASS_REQUIRED')))
   THEN RAISE EXCEPTION 'invalid pending migration' USING ERRCODE='23514'; END IF;
 END IF;
 IF NEW.final_result IS NOT NULL THEN
   -- 미인증 계정은 번호를 점유하고 기관 자료끼리 공통 항목만 대조한다. 정상 계정은 본인 값이 기준이다.
   IF NEW.status='REGISTERED' AND (NEW.original_request_id IS NULL OR NEW.previous_request_id IS NOT NULL)
       AND (TG_OP='INSERT' OR OLD.final_result IS NULL) THEN
     IF NEW.original_request_id IS NOT NULL AND NOT EXISTS (
       SELECT FROM migration_request prior WHERE prior.tenant_id=NEW.tenant_id AND prior.source_id=NEW.source_id
         AND prior.request_id=NEW.previous_request_id AND prior.account_id=NEW.account_id
         AND coalesce(prior.original_request_id,prior.request_id)=NEW.original_request_id
         AND prior.status='REGISTERED' AND (prior.hold_reason IS NOT NULL OR EXISTS (
           SELECT FROM migration_request done
           WHERE done.tenant_id=prior.tenant_id AND done.source_id=prior.source_id AND done.account_id=prior.account_id
             AND done.original_request_id=NEW.original_request_id AND done.previous_request_id=prior.request_id
             AND done.status='REGISTERED' AND done.input_hash=NEW.input_hash AND done.hold_reason IS NULL)))
     THEN RAISE EXCEPTION 'missing held registration' USING ERRCODE='23514'; END IF;
     PERFORM 1 FROM migration_match m
       JOIN citizen_profile p ON p.account_id=NEW.account_id AND p.phone_key_version=m.phone_key_version AND p.phone_key=m.phone_key
       JOIN account a ON a.account_id=p.account_id
       JOIN migration_check c ON c.check_id=m.check_id AND c.tenant_id=m.tenant_id
       JOIN tenant_followup f ON f.tenant_id=c.tenant_id
       WHERE m.tenant_id=NEW.tenant_id AND m.check_id=NEW.check_id AND m.source_id=NEW.source_id AND m.result='CLEAR'
         AND c.status='DONE' AND (
           (a.status='ACTIVE' AND (NEW.final_result='LINKED' OR NEW.original_request_id IS NOT NULL)
            AND (migration_identity_result(p,m)='MATCH' OR (
              TG_OP='UPDATE' AND OLD.status='HELD' AND OLD.hold_reason='PASS_REQUIRED'
              AND NEW.pass_receipt_id IS NOT NULL AND migration_identity_result(p,m)='PASS_REQUIRED')))
           OR (a.status='FIRST_LOGIN' AND src.phone_cipher IS NULL AND m.member_ref_hash IS NULL
             AND (m.identity_key IS NOT NULL OR m.birth_date_key IS NOT NULL) AND NOT EXISTS (
             SELECT FROM migration_request r JOIN LATERAL registration_match(r) x ON true
             WHERE r.account_id=a.account_id AND r.status='REGISTERED' AND r.hold_reason IS NULL
               AND ((x.phone_key,x.phone_key_version) IS DISTINCT FROM (m.phone_key,m.phone_key_version)
                 OR (x.identity_key IS NOT NULL AND m.identity_key IS NOT NULL AND
                    (x.identity_key,x.identity_key_version)<>(m.identity_key,m.identity_key_version))
                 OR (x.birth_date_key IS NOT NULL AND m.birth_date_key IS NOT NULL AND
                    (x.birth_date_key,x.birth_date_key_version)<>(m.birth_date_key,m.birth_date_key_version))))))
         AND f.ended_at IS NULL AND migration_link_allowed(f.service_opened_at,src.retention_years,
               coalesce(NEW.first_login_completed_at,clock_timestamp())) FOR UPDATE OF p,a FOR SHARE OF f;
     IF NOT FOUND THEN RAISE EXCEPTION 'identity match required' USING ERRCODE='23514'; END IF;
   END IF;
   IF NEW.status='REGISTERED' AND EXISTS (SELECT FROM migration_match
      WHERE tenant_id=NEW.tenant_id AND check_id=NEW.check_id AND source_id=NEW.source_id AND result<>'CLEAR')
   THEN RAISE EXCEPTION 'precheck requires hold' USING ERRCODE='23514'; END IF;
   IF src.account_id IS NOT NULL AND src.account_id<>NEW.account_id THEN
     RAISE EXCEPTION 'owner mismatch' USING ERRCODE='23503';
   END IF;
   IF NEW.original_request_id IS NOT NULL AND NOT EXISTS (
      SELECT FROM migration_request r WHERE r.request_id=NEW.original_request_id
      AND r.tenant_id=NEW.tenant_id AND r.source_id=NEW.source_id
      AND (r.account_id=NEW.account_id OR r.account_id=prev_owner)
      AND (TG_OP<>'INSERT' OR r.hold_reason IS NULL OR NEW.previous_request_id IS NOT NULL OR NEW.status='CLOSED')
      AND (r.input_hash=NEW.input_hash OR NEW.previous_request_id IS NOT NULL
            OR EXISTS (SELECT FROM registration_match(r) m WHERE m.input_hash=NEW.input_hash))
      AND r.final_result=NEW.final_result AND r.original_request_id IS NULL
      AND (r.status='REGISTERED' OR NEW.status='CLOSED'))
   THEN RAISE EXCEPTION 'invalid original result' USING ERRCODE='23503'; END IF;
   IF src.account_id IS NULL THEN UPDATE migration_source SET account_id=NEW.account_id WHERE source_id=NEW.source_id; END IF;
 END IF;
 RETURN NEW;
END;
$$;
CREATE TRIGGER trg_source_owner BEFORE UPDATE ON migration_source FOR EACH ROW EXECUTE FUNCTION guard_migration();
CREATE TRIGGER trg_request_owner BEFORE INSERT OR UPDATE ON migration_request FOR EACH ROW EXECUTE FUNCTION guard_migration();

-- D-ACC-78~81. 호출부도 계정 → 원천 → 요청 순으로 잠가 첫 로그인과 철회를 직렬화한다.
CREATE FUNCTION guard_migration_login() RETURNS trigger LANGUAGE plpgsql SET search_path=central_account,pg_catalog AS $$
DECLARE
 owner_joined_at timestamptz;
 waiting boolean := TG_OP='UPDATE' AND OLD.status='WAITING';
 handoff boolean := TG_OP='UPDATE' AND OLD.status='REGISTERED' AND NEW.status='REGISTERED'
                    AND OLD.account_id IS DISTINCT FROM NEW.account_id;
BEGIN
 IF TG_OP='UPDATE' AND OLD.status='CLOSED' THEN
   IF (NEW.close_type,NEW.closed_at) IS DISTINCT FROM (OLD.close_type,OLD.closed_at)
   THEN RAISE EXCEPTION 'immutable migration closure' USING ERRCODE='23514'; END IF;
   IF NEW.first_login_event_id IS NOT NULL AND
      (NEW.first_login_event_id,NEW.first_login_completed_at) IS DISTINCT FROM
      (OLD.first_login_event_id,OLD.first_login_completed_at)
   THEN RAISE EXCEPTION 'closed migration' USING ERRCODE='23514'; END IF;
   RETURN NEW;
 END IF;
 -- 이전 판에서 이미 닫힌 건은 위에서 보존한다. 자체 만료와 신규 API-ACC-93 종료에 유형을 요구한다.
 IF NEW.close_reason IN ('REFUSED','REVOKED','LEGACY_LEFT','POST_OPEN_REVOKED','RETENTION_EXPIRED') THEN
   IF NEW.close_type IS NULL OR (NEW.close_type='REQUEST_CLOSED')<>(NEW.account_id IS NULL)
      OR (NEW.close_reason='POST_OPEN_REVOKED' AND NEW.close_type='REQUEST_CLOSED' AND OLD.status NOT IN ('WAITING','HELD'))
   THEN RAISE EXCEPTION 'invalid migration closure type' USING ERRCODE='23514'; END IF;
 END IF;
 IF TG_OP='UPDATE' AND OLD.first_login_event_id IS NOT NULL AND
    (NEW.first_login_event_id,NEW.first_login_completed_at) IS DISTINCT FROM
    (OLD.first_login_event_id,OLD.first_login_completed_at)
 THEN RAISE EXCEPTION 'immutable first login' USING ERRCODE='23514'; END IF;
 -- 넘겨받기는 기존 정상 계정의 가입 시각을 쓰지 않는다. 소유자와 완료 기록을 함께 바꾼다.
 IF handoff AND NEW.first_login_event_id IS NULL THEN
   RAISE EXCEPTION 'missing handoff completion' USING ERRCODE='23514';
 END IF;
 IF NEW.first_login_event_id IS NOT NULL AND (TG_OP='INSERT' OR OLD.first_login_event_id IS NULL) THEN
   -- 기존 통지의 시각을 추정하지 않는다. 새 통지에는 두 값을 함께 기록한다.
   IF NEW.first_login_completed_at IS NULL THEN
     RAISE EXCEPTION 'missing first login completion time' USING ERRCODE='23514';
   END IF;
   SELECT joined_at INTO owner_joined_at FROM account
     WHERE account_id=NEW.account_id AND status='ACTIVE' AND role_code='CITIZEN';
   IF NOT FOUND OR NEW.status<>'REGISTERED' OR NEW.hold_reason IS NOT NULL
   THEN RAISE EXCEPTION 'expected active migration owner' USING ERRCODE='23514'; END IF;
   IF NOT EXISTS (SELECT FROM citizen_profile p JOIN migration_match m
                  ON m.tenant_id=NEW.tenant_id AND m.check_id=NEW.check_id AND m.source_id=NEW.source_id
                  WHERE p.account_id=NEW.account_id AND (migration_identity_result(p,m)='MATCH'
                    OR (NEW.pass_receipt_id IS NOT NULL AND migration_identity_result(p,m)='PASS_REQUIRED')))
   THEN RAISE EXCEPTION 'completion requires identity match' USING ERRCODE='23514'; END IF;
   IF waiting THEN
     -- P5. 가입 시각과 같더라도 이번 연결 거래에서 확정한 시각인지 확인한다.
     IF owner_joined_at IS NULL OR OLD.account_id IS NOT NULL OR NEW.pass_receipt_id IS NOT NULL
        OR NEW.first_login_completed_at<greatest(owner_joined_at,OLD.created_at,transaction_timestamp())
        OR NEW.first_login_completed_at>clock_timestamp()
     THEN RAISE EXCEPTION 'first login time mismatch' USING ERRCODE='23514'; END IF;
   ELSIF TG_OP='UPDATE' AND OLD.status='HELD' AND OLD.hold_reason='SOURCE_UNAVAILABLE' THEN
     -- 가입 당시 원천 확인 장애만 당시 보류 시각과 일치하는 가입 확정 시각으로 복구한다.
     IF OLD.held_at IS DISTINCT FROM owner_joined_at OR NEW.first_login_completed_at IS DISTINCT FROM owner_joined_at
     THEN RAISE EXCEPTION 'first login time mismatch' USING ERRCODE='23514'; END IF;
   ELSIF NOT handoff AND NEW.pass_receipt_id IS NULL AND NEW.first_login_completed_at IS DISTINCT FROM owner_joined_at
     AND NOT EXISTS (SELECT FROM migration_source s WHERE s.tenant_id=NEW.tenant_id AND s.source_id=NEW.source_id
        AND s.account_id=NEW.account_id AND s.retention_rechecked_at=NEW.first_login_completed_at
        AND s.retention_rechecked_at>=transaction_timestamp())
   THEN RAISE EXCEPTION 'first login time mismatch' USING ERRCODE='23514';
   END IF;
   -- 계정 활성화와 별개로 원천 회원의 기간 수신과 기한을 확인한다.
   PERFORM 1 FROM migration_source m
     JOIN tenant_followup f USING(tenant_id)
     WHERE m.tenant_id=NEW.tenant_id AND m.source_id=NEW.source_id AND NOT m.is_closed
       -- 같은 거래가 만료 전에 시작해도 기간을 반영한 원천의 갱신 시각보다 앞설 수 없다.
       AND (NOT waiting OR NEW.first_login_completed_at>=m.updated_at)
       AND f.ended_at IS NULL AND migration_link_allowed(f.service_opened_at,m.retention_years,
             NEW.first_login_completed_at)
     FOR SHARE OF m,f;
   IF NOT FOUND THEN RAISE EXCEPTION 'ineligible migration completion' USING ERRCODE='23514'; END IF;
 END IF;
 IF NEW.close_reason IN ('POST_OPEN_REVOKED','RETENTION_EXPIRED') THEN
   IF TG_OP<>'UPDATE' OR OLD.status NOT IN ('REGISTERED','WAITING','HELD') OR NEW.status<>'CLOSED'
      OR OLD.first_login_event_id IS NOT NULL OR NEW.first_login_event_id IS NOT NULL
   THEN RAISE EXCEPTION 'expected pending registration' USING ERRCODE='23514'; END IF;
   IF OLD.account_id IS NOT NULL THEN
     PERFORM 1 FROM account WHERE account_id=OLD.account_id AND status='FIRST_LOGIN' FOR UPDATE;
     IF NOT FOUND AND NOT (NEW.close_reason='RETENTION_EXPIRED' AND EXISTS (
        SELECT FROM migration_source s WHERE s.tenant_id=OLD.tenant_id AND s.source_id=OLD.source_id
          AND s.account_id=OLD.account_id AND (
            (s.retention_rechecked_at=NEW.closed_at AND s.retention_rechecked_at>=transaction_timestamp())
            OR (OLD.held_at=s.retention_rechecked_at AND late_retention_held(s) AND NEW.closed_at>=OLD.held_at))))
     THEN RAISE EXCEPTION 'not pending first login' USING ERRCODE='23514'; END IF;
   END IF;
   IF NEW.close_reason='POST_OPEN_REVOKED' THEN
     PERFORM 1 FROM tenant_followup WHERE tenant_id=OLD.tenant_id
       AND service_opened_at IS NOT NULL AND ended_at IS NULL FOR SHARE;
     IF NOT FOUND THEN RAISE EXCEPTION 'expected opened tenant' USING ERRCODE='23514'; END IF;
   ELSE
     -- 운영 종료 후 안내 명단 검증이 지연돼도 실제 개시부터 계산한 회원별 기한은 연장하지 않는다.
     IF NEW.closed_at>clock_timestamp() OR NEW.source_id IS DISTINCT FROM OLD.source_id
        OR NEW.account_id IS DISTINCT FROM OLD.account_id
     THEN RAISE EXCEPTION 'invalid expiry closure' USING ERRCODE='23514'; END IF;
     PERFORM 1 FROM migration_source m JOIN tenant_followup f USING(tenant_id)
       WHERE m.tenant_id=OLD.tenant_id AND m.source_id=OLD.source_id
         AND f.service_opened_at IS NOT NULL AND NEW.closed_at>=migration_deadline(f.service_opened_at,m.retention_years)
       FOR SHARE OF m,f;
     IF NOT FOUND THEN RAISE EXCEPTION 'retention not expired' USING ERRCODE='23514'; END IF;
   END IF;
 END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER trg_migration_login BEFORE INSERT OR UPDATE ON migration_request
 FOR EACH ROW EXECUTE FUNCTION guard_migration_login();

-- F-ACC-29 A1·F-ACC-24. 원천 잠금 아래 최초·중복 종료 결과를 남긴 뒤 회원별 비교값을 지운다.
-- S3 파일 파기와 달리 회원별 대조 행을 지운 판은 API-ACC-61 전체 결과를 재현할 수 없다.
CREATE FUNCTION mark_migration_replay_purged() RETURNS trigger LANGUAGE plpgsql SET search_path=central_account,pg_catalog AS $$
BEGIN
  UPDATE migration_check c SET is_replay_purged=true
    WHERE NOT c.is_replay_purged AND EXISTS (
      SELECT FROM removed_matches m WHERE m.tenant_id=c.tenant_id AND m.check_id=c.check_id);
  RETURN NULL;
END $$;
CREATE TRIGGER trg_migration_replay_purged AFTER DELETE ON migration_match
  REFERENCING OLD TABLE AS removed_matches FOR EACH STATEMENT EXECUTE FUNCTION mark_migration_replay_purged();

CREATE FUNCTION purge_unlinked_migration() RETURNS trigger LANGUAGE plpgsql SET search_path=central_account,pg_catalog AS $$
BEGIN
  PERFORM 1 FROM migration_source s
    WHERE s.tenant_id=NEW.tenant_id AND s.source_id=NEW.source_id AND s.is_closed
      AND (s.account_id IS NULL OR EXISTS (
        SELECT FROM account a WHERE a.account_id=s.account_id AND (a.status='FIRST_LOGIN'
          OR (a.status='ACTIVE' AND NEW.close_reason='RETENTION_EXPIRED' AND s.retention_rechecked_at IS NOT NULL))))
    FOR UPDATE OF s;
  IF NOT FOUND OR EXISTS (
    SELECT FROM migration_request r WHERE r.tenant_id=NEW.tenant_id AND r.source_id=NEW.source_id
      AND (r.status<>'CLOSED' OR r.first_login_event_id IS NOT NULL))
    OR EXISTS (SELECT FROM migration_receipt h WHERE h.tenant_id=NEW.tenant_id
      AND h.source_id=NEW.source_id AND h.closed_at IS NULL)
  THEN RETURN NEW; END IF;

  -- 종료 결과는 보존한다. 검사 판을 참조하는 외래 키부터 해제한다.
  UPDATE migration_request SET check_id=NULL,input_hash=NULL
    WHERE tenant_id=NEW.tenant_id AND source_id=NEW.source_id AND status='CLOSED'
      AND (check_id IS NOT NULL OR input_hash IS NOT NULL);
  UPDATE migration_source SET legacy_member_cipher=NULL
    WHERE tenant_id=NEW.tenant_id AND source_id=NEW.source_id AND legacy_member_cipher IS NOT NULL;
  DELETE FROM migration_match WHERE tenant_id=NEW.tenant_id AND source_id=NEW.source_id;
  RETURN NEW;
END $$;
CREATE TRIGGER trg_purge_closed_request AFTER UPDATE OF closed_at ON migration_request
  FOR EACH ROW WHEN (OLD.closed_at IS NULL AND NEW.closed_at IS NOT NULL AND NEW.close_type IS NOT NULL)
  EXECUTE FUNCTION purge_unlinked_migration();
CREATE TRIGGER trg_purge_closed_receipt AFTER UPDATE OF closed_at ON migration_receipt
  FOR EACH ROW WHEN (OLD.closed_at IS NULL AND NEW.closed_at IS NOT NULL)
  EXECUTE FUNCTION purge_unlinked_migration();

CREATE FUNCTION guard_first_login_exit() RETURNS trigger LANGUAGE plpgsql SET search_path=central_account,pg_catalog AS $$
BEGIN
 IF TG_OP='DELETE' THEN
   IF EXISTS (SELECT FROM migration_request WHERE account_id=OLD.account_id AND status<>'CLOSED') THEN
     RAISE EXCEPTION 'open migration remains' USING ERRCODE='23514';
   END IF;
   RETURN OLD;
 END IF;
 -- 불일치 건은 사유와 함께 남기되 PHONE_INVALID·키 장애·미분류 불일치는 전환을 막는다.
 IF NEW.status='ACTIVE' AND EXISTS (
   SELECT FROM migration_request r
   JOIN migration_source s ON s.tenant_id=r.tenant_id AND s.source_id=r.source_id AND s.retention_years IS NOT NULL
   LEFT JOIN LATERAL registration_match(r) m ON true
   LEFT JOIN citizen_profile p ON p.account_id=r.account_id
   LEFT JOIN tenant_followup f ON f.tenant_id=r.tenant_id
   WHERE r.account_id=OLD.account_id AND r.status='REGISTERED' AND f.ended_at IS NULL
     AND migration_identity_result(p,m) IS DISTINCT FROM coalesce(r.hold_reason,'MATCH'))
 THEN RAISE EXCEPTION 'unresolved migration identity' USING ERRCODE='23514'; END IF;
 -- D-ACC-80. 잠금 뒤 정한 가입 시각으로만 판정한다. 저장 시점에 기한을 다시 계산하지 않는다.
 IF NEW.status='ACTIVE' AND NEW.joined_at IS NULL THEN
   RAISE EXCEPTION 'missing first login decision time' USING ERRCODE='23514';
 END IF;
 IF NEW.status='ACTIVE' AND NOT EXISTS (
   SELECT FROM migration_request r JOIN tenant_followup f USING(tenant_id)
   JOIN migration_source m USING(tenant_id,source_id)
   WHERE r.account_id=OLD.account_id AND r.status='REGISTERED' AND r.hold_reason IS NULL
     AND f.service_opened_at<=NEW.joined_at AND f.ended_at IS NULL
     AND migration_link_allowed(f.service_opened_at,m.retention_years,NEW.joined_at))
 THEN RAISE EXCEPTION 'no eligible first login registration' USING ERRCODE='23514'; END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER trg_first_login_exit BEFORE DELETE OR UPDATE OF status ON account FOR EACH ROW
 WHEN (OLD.status='FIRST_LOGIN') EXECUTE FUNCTION guard_first_login_exit();

-- 수동 시도는 그 탈퇴 요청의 열린 수동 확인 건(manual_check)을 배정받은 담당자만 넣을 수 있다.
CREATE FUNCTION guard_attempt() RETURNS trigger LANGUAGE plpgsql SET search_path=central_account,pg_catalog AS $$
DECLARE w withdrawal_request%ROWTYPE;
BEGIN
 SELECT * INTO w FROM withdrawal_request WHERE withdrawal_id=NEW.withdrawal_id FOR UPDATE;
 IF TG_OP='UPDATE' AND (OLD.result<>'CLAIMED' OR
    (OLD.attempt_id,OLD.withdrawal_id,OLD.service,OLD.attempt_no,OLD.operator_id,OLD.assignment_ref,OLD.deadline)
    IS DISTINCT FROM (NEW.attempt_id,NEW.withdrawal_id,NEW.service,NEW.attempt_no,NEW.operator_id,NEW.assignment_ref,NEW.deadline))
 THEN RAISE EXCEPTION 'closed or different attempt' USING ERRCODE='23514'; END IF;
 IF w.status<>'PENDING' OR (w.manual_at IS NOT NULL)<>(NEW.operator_id IS NOT NULL) THEN
   RAISE EXCEPTION 'attempt owner mismatch' USING ERRCODE='23514'; END IF;
 IF TG_OP='INSERT' AND NEW.operator_id IS NOT NULL THEN
   PERFORM 1 FROM manual_check WHERE manual_check_id=NEW.assignment_ref AND kind='WITHDRAWAL_UNRESOLVED'
     AND withdrawal_id=NEW.withdrawal_id AND status='OPEN' AND assignee_id=NEW.operator_id FOR SHARE;
   IF NOT FOUND THEN RAISE EXCEPTION 'manual attempt without assignment' USING ERRCODE='23514'; END IF;
 END IF;
 RETURN NEW;
END;
$$;
CREATE TRIGGER trg_attempt BEFORE INSERT OR UPDATE ON withdrawal_attempt FOR EACH ROW EXECUTE FUNCTION guard_attempt();
CREATE FUNCTION guard_handoff() RETURNS trigger LANGUAGE plpgsql SET search_path=central_account,pg_catalog AS $$
BEGIN
 IF TG_OP='UPDATE' AND OLD.manual_at IS NOT NULL THEN
   IF (OLD.manual_at,OLD.alert_event_id) IS DISTINCT FROM (NEW.manual_at,NEW.alert_event_id)
   THEN RAISE EXCEPTION 'immutable handoff' USING ERRCODE='23514'; END IF;
 ELSIF NEW.manual_at IS NOT NULL THEN
   IF NOT EXISTS(SELECT FROM outbox_event WHERE event_id=NEW.alert_event_id AND event_type='EV-COM-01'
     AND message_key=NEW.withdrawal_id AND status='PENDING' FOR SHARE)
   THEN RAISE EXCEPTION 'missing pending handoff alert' USING ERRCODE='23514'; END IF;
   UPDATE withdrawal_attempt SET result='EXPIRED',finished_at=clock_timestamp()
   WHERE withdrawal_id=NEW.withdrawal_id AND result='CLAIMED' AND operator_id IS NULL;
 END IF;
 RETURN NEW;
END;
$$;
CREATE TRIGGER trg_handoff BEFORE INSERT OR UPDATE ON withdrawal_request FOR EACH ROW EXECUTE FUNCTION guard_handoff();
-- 수동 대상 전환과 수동 확인 건 생성은 한 트랜잭션이다. chk는 새 수동 확인 건 번호다.
CREATE FUNCTION handoff_withdrawal(req varchar,ev uuid,route varchar,body jsonb,chk varchar)
RETURNS boolean LANGUAGE plpgsql SET search_path=central_account,pg_catalog AS $$
DECLARE at_time timestamptz;
BEGIN
 PERFORM 1 FROM withdrawal_request WHERE withdrawal_id=req AND status='PENDING' AND manual_at IS NULL
 AND check_count=9 FOR UPDATE;
 IF NOT FOUND THEN RETURN false; END IF;
 at_time:=clock_timestamp();
 INSERT INTO outbox_event(event_id,event_type,schema_version,topic,message_key,payload,occurred_at,status,attempt_count,next_attempt_at)
 VALUES(ev,'EV-COM-01',1,route,req,body,at_time,'PENDING',0,at_time);
 UPDATE withdrawal_request SET manual_at=at_time,alert_event_id=ev,check_count=10,next_check_at=NULL WHERE withdrawal_id=req;
 INSERT INTO manual_check(manual_check_id,kind,withdrawal_id,opened_at) VALUES(chk,'WITHDRAWAL_UNRESOLVED',req,at_time);
 RETURN true;
END;
$$;
-- 기사 중지의 수동 대상 전환. ROOT 경보(EV-COM-01)와 건 생성을 한 트랜잭션에 묶는다(탈퇴와 같음).
CREATE FUNCTION preserve_stop_reason() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF TG_OP='UPDATE' AND OLD.status='CONFIRMED' THEN
   IF NEW.status<>'CONFIRMED' OR (OLD.confirmed_reason IS NOT NULL AND NEW.confirmed_reason IS DISTINCT FROM OLD.confirmed_reason)
   THEN RAISE EXCEPTION 'immutable confirmed stop' USING ERRCODE='23514'; END IF;
 END IF;
 IF NEW.status='CONFIRMED' AND NEW.confirmed_reason IS NULL THEN NEW.confirmed_reason:='ADMIN'; END IF;
 RETURN NEW;
END;
$$;
CREATE TRIGGER trg_confirmed_reason BEFORE INSERT OR UPDATE ON driver_stop_request FOR EACH ROW EXECUTE FUNCTION preserve_stop_reason();
CREATE FUNCTION guard_stop_handoff() RETURNS trigger LANGUAGE plpgsql SET search_path=central_account,pg_catalog AS $$
BEGIN
 IF TG_OP='UPDATE' AND OLD.manual_at IS NOT NULL THEN
   IF (OLD.manual_at,OLD.alert_event_id) IS DISTINCT FROM (NEW.manual_at,NEW.alert_event_id)
   THEN RAISE EXCEPTION 'immutable handoff' USING ERRCODE='23514'; END IF;
 ELSIF NEW.manual_at IS NOT NULL THEN
   IF NOT EXISTS(SELECT FROM outbox_event WHERE event_id=NEW.alert_event_id AND event_type='EV-COM-01'
     AND message_key=NEW.stop_id AND status='PENDING' FOR SHARE)
   THEN RAISE EXCEPTION 'missing pending handoff alert' USING ERRCODE='23514'; END IF;
 END IF;
 RETURN NEW;
END;
$$;
CREATE TRIGGER trg_stop_handoff BEFORE INSERT OR UPDATE ON driver_stop_request FOR EACH ROW EXECUTE FUNCTION guard_stop_handoff();
CREATE FUNCTION handoff_driver_stop(stop varchar,ev uuid,route varchar,body jsonb,chk varchar)
RETURNS boolean LANGUAGE plpgsql SET search_path=central_account,pg_catalog AS $$
DECLARE at_time timestamptz; tn varchar;
BEGIN
 SELECT tenant_id INTO tn FROM driver_stop_request WHERE stop_id=stop AND status='PENDING' AND manual_at IS NULL FOR UPDATE;
 IF NOT FOUND THEN RETURN false; END IF;
 at_time:=clock_timestamp();
 INSERT INTO outbox_event(event_id,event_type,schema_version,topic,message_key,tenant_id,payload,occurred_at,status,attempt_count,next_attempt_at)
 VALUES(ev,'EV-COM-01',1,route,stop,tn,body,at_time,'PENDING',0,at_time);
 UPDATE driver_stop_request SET manual_at=at_time,alert_event_id=ev,next_check_at=NULL,claim_id=NULL,claim_until=NULL WHERE stop_id=stop;
 INSERT INTO manual_check(manual_check_id,kind,stop_id,tenant_id,opened_at) VALUES(chk,'DRIVER_STOP_UNRESOLVED',stop,tn,at_time);
 RETURN true;
END;
$$;

-- 수동 확인 건: 열 때 원 요청 상태, 배정 때 담당자 상태, 닫을 때 원 요청 결과를 확인한다. 닫힌 건은 바꾸지 못한다.
CREATE FUNCTION guard_manual_check() RETURNS trigger LANGUAGE plpgsql SET search_path=central_account,pg_catalog AS $$
DECLARE st varchar; tn varchar; ok boolean;
BEGIN
 IF NEW.withdrawal_id IS NOT NULL THEN
   SELECT status,manual_at IS NOT NULL INTO st,ok FROM withdrawal_request WHERE withdrawal_id=NEW.withdrawal_id FOR SHARE;
 ELSE
   SELECT status,manual_at IS NOT NULL,tenant_id INTO st,ok,tn FROM driver_stop_request WHERE stop_id=NEW.stop_id FOR SHARE;
 END IF;
 IF TG_OP='INSERT' THEN
   IF NEW.status<>'OPEN' OR NEW.assign_seq<>0 OR NEW.recheck_count<>0 OR NEW.last_result IS NOT NULL THEN
     RAISE EXCEPTION 'manual check must open unassigned' USING ERRCODE='23514'; END IF;
   IF (NEW.kind='WITHDRAWAL_CONFLICT' AND st IS DISTINCT FROM 'CONFIRMED')
      OR (NEW.kind<>'WITHDRAWAL_CONFLICT' AND (st IS DISTINCT FROM 'PENDING' OR NOT ok))
      OR (NEW.kind='DRIVER_STOP_UNRESOLVED' AND tn IS DISTINCT FROM NEW.tenant_id)
   THEN RAISE EXCEPTION 'origin request not eligible for manual check' USING ERRCODE='23514'; END IF;
   RETURN NEW;
 END IF;
 IF OLD.status='CLOSED' THEN RAISE EXCEPTION 'closed manual check' USING ERRCODE='23514'; END IF;
 IF (OLD.manual_check_id,OLD.kind,OLD.withdrawal_id,OLD.stop_id,OLD.tenant_id,OLD.note,OLD.opened_by,OLD.opened_at)
    IS DISTINCT FROM (NEW.manual_check_id,NEW.kind,NEW.withdrawal_id,NEW.stop_id,NEW.tenant_id,NEW.note,NEW.opened_by,NEW.opened_at)
    OR NEW.recheck_count<OLD.recheck_count
 THEN RAISE EXCEPTION 'immutable manual check origin' USING ERRCODE='23514'; END IF;
 IF (OLD.assignee_id,OLD.assigned_at,OLD.assigned_by) IS DISTINCT FROM (NEW.assignee_id,NEW.assigned_at,NEW.assigned_by)
    OR NEW.assign_seq<>OLD.assign_seq THEN
   IF NEW.assign_seq<>OLD.assign_seq+1 OR NEW.status<>'OPEN' THEN
     RAISE EXCEPTION 'assignment sequence mismatch' USING ERRCODE='23514'; END IF;
   IF NEW.assignee_id IS NOT NULL THEN
     PERFORM 1 FROM account WHERE account_id=NEW.assignee_id AND role_code='ACCOUNT_OPERATOR' AND status='ACTIVE' FOR SHARE;
     IF NOT FOUND THEN RAISE EXCEPTION 'assignee is not an active account operator' USING ERRCODE='23514'; END IF;
   END IF;
 END IF;
 IF NEW.status='CLOSED' THEN
   IF NEW.kind='WITHDRAWAL_CONFLICT' THEN
     IF NEW.assignee_id IS NULL OR NOT EXISTS(SELECT FROM withdrawal_replay r WHERE r.withdrawal_id=NEW.withdrawal_id
        AND r.operator_id=NEW.assignee_id AND r.created_at>=NEW.opened_at)
     THEN RAISE EXCEPTION 'conflict check closes only after replay' USING ERRCODE='23514'; END IF;
   ELSIF st IS DISTINCT FROM NEW.close_reason THEN
     RAISE EXCEPTION 'close reason differs from origin result' USING ERRCODE='23514';
   END IF;
 END IF;
 RETURN NEW;
END;
$$;
CREATE TRIGGER trg_manual_check BEFORE INSERT OR UPDATE ON manual_check FOR EACH ROW EXECUTE FUNCTION guard_manual_check();
-- 원 요청이 확정·거절로 끝나면 어느 경로든 같은 트랜잭션에서 열린 미확정 건을 닫는다.
CREATE FUNCTION close_manual_check() RETURNS trigger LANGUAGE plpgsql SET search_path=central_account,pg_catalog AS $$
DECLARE at_time timestamptz:=clock_timestamp();
BEGIN
 IF TG_TABLE_NAME='withdrawal_request' THEN
   UPDATE manual_check SET status='CLOSED',close_reason=NEW.status,closed_at=at_time,last_result=NEW.status,last_checked_at=at_time
   WHERE kind='WITHDRAWAL_UNRESOLVED' AND withdrawal_id=NEW.withdrawal_id AND status='OPEN';
 ELSE
   UPDATE manual_check SET status='CLOSED',close_reason=NEW.status,closed_at=at_time,last_result=NEW.status,last_checked_at=at_time
   WHERE kind='DRIVER_STOP_UNRESOLVED' AND stop_id=NEW.stop_id AND status='OPEN';
 END IF;
 RETURN NULL;
END;
$$;
CREATE TRIGGER trg_close_check AFTER UPDATE OF status ON withdrawal_request FOR EACH ROW
 WHEN (OLD.status='PENDING' AND NEW.status<>'PENDING') EXECUTE FUNCTION close_manual_check();
CREATE TRIGGER trg_close_check AFTER UPDATE OF status ON driver_stop_request FOR EACH ROW
 WHEN (OLD.status='PENDING' AND NEW.status<>'PENDING') EXECUTE FUNCTION close_manual_check();
-- 열린 건이 배정된 account 운영 담당자는 중지하지 못한다(F-ACC-13 E10). 배정 쪽은 계정 행을 FOR SHARE로 잡는다.
CREATE FUNCTION guard_operator_stop() RETURNS trigger LANGUAGE plpgsql SET search_path=central_account,pg_catalog AS $$
BEGIN
 IF EXISTS(SELECT FROM manual_check WHERE assignee_id=OLD.account_id AND status='OPEN') THEN
   RAISE EXCEPTION 'open manual checks remain assigned' USING ERRCODE='23514'; END IF;
 RETURN NEW;
END;
$$;
CREATE TRIGGER trg_operator_stop BEFORE UPDATE OF status ON account FOR EACH ROW
 WHEN (OLD.role_code='ACCOUNT_OPERATOR' AND OLD.status='ACTIVE' AND NEW.status<>'ACTIVE') EXECUTE FUNCTION guard_operator_stop();

-- API-ACC-77은 범위를 먼저 읽는다. 인수 0건인 범위와 안내 명단 미수신을 구별한다.
CREATE VIEW handover_scope AS
SELECT s.tenant_id, s.legacy_org_id, s.migration_id, f.applied_no AS end_applied_no,
       (SELECT count(*) FROM migration_request r WHERE r.tenant_id=s.tenant_id
        AND r.migration_id=s.migration_id AND r.handover_ref IS NOT NULL) AS handover_count,
       s.list_version, s.total_count, (s.list_status='VERIFIED' AND s.end_applied_no=f.applied_no) AS is_verified
FROM migration_scope s JOIN tenant_followup f USING(tenant_id) WHERE f.ended_at IS NOT NULL;

CREATE VIEW handover_proof AS
SELECT s.tenant_id,s.legacy_org_id,s.migration_id,s.end_applied_no,r.request_id,
       true AS is_taken_over,r.handover_ref,r.received_at,r.stored_result
FROM handover_scope s JOIN migration_request r USING(tenant_id,migration_id)
WHERE r.handover_ref IS NOT NULL;

-- API-ACC-78. 한 트랜잭션에서 함수 실행 후 확인된 번호를 읽고 공통 멱등 결과와 함께 커밋한다.
-- 충돌도 커밋 후 409로 변환한다. 이전 버전의 표시가 되살아나지 않도록 한다.
CREATE FUNCTION accept_guidance(p_tenant text,p_org text,p_migration text,p_end bigint,
  p_version bigint,p_count bigint,p_ids text[]) RETURNS text
LANGUAGE plpgsql SET search_path=central_account,pg_catalog AS $$
DECLARE
 s migration_scope%ROWTYPE;
 fingerprint text;
 distinct_count bigint;
 matched bigint;
 invalid boolean;
BEGIN
 SELECT * INTO s FROM migration_scope
 WHERE tenant_id=p_tenant AND migration_id=p_migration AND legacy_org_id=p_org FOR UPDATE;
 IF NOT FOUND THEN RETURN 'SCOPE_MISMATCH'; END IF;
 IF NOT EXISTS (SELECT FROM tenant_followup WHERE tenant_id=p_tenant AND ended_at IS NOT NULL AND applied_no=p_end)
    OR (s.end_applied_no IS NOT NULL AND s.end_applied_no<>p_end)
 THEN RETURN 'END_MISMATCH'; END IF;
 IF s.list_status='PURGED' OR p_version<s.list_version THEN RETURN 'STALE'; END IF;
 IF p_ids IS NULL OR p_count IS NULL OR p_count<0 OR p_version IS NULL OR p_version NOT BETWEEN 1 AND 9007199254740991
 THEN RAISE EXCEPTION 'invalid list' USING ERRCODE='22023'; END IF;
 SELECT count(DISTINCT v),coalesce(bool_or(v IS NULL OR btrim(v)='' OR length(v)>40),false),
        encode(sha256(convert_to(coalesce(json_agg(v ORDER BY v COLLATE "C")::text,'[]'),'UTF8')),'hex')
 INTO distinct_count,invalid,fingerprint FROM unnest(p_ids) AS x(v);
 IF invalid OR cardinality(p_ids)<>p_count OR distinct_count<>p_count OR
    (s.list_version=p_version AND (s.list_hash<>fingerprint OR s.total_count<>p_count OR s.list_status='CONFLICT')) THEN
   UPDATE migration_scope SET end_applied_no=p_end,list_version=p_version,total_count=p_count,
     list_hash=fingerprint,list_status='CONFLICT',verified_at=NULL
   WHERE tenant_id=p_tenant AND migration_id=p_migration;
   DELETE FROM guidance_member WHERE tenant_id=p_tenant AND migration_id=p_migration;
   RETURN 'CONFLICT';
 END IF;
 IF s.list_version=p_version AND s.list_status='VERIFIED' THEN RETURN 'VERIFIED'; END IF;
 DELETE FROM guidance_member WHERE tenant_id=p_tenant AND migration_id=p_migration;
 -- 명단에는 연결을 확인한 등록을 한 번만 둔다. 회신·철거 증빙 건수는 제출 번호 기준이다.
 WITH candidates AS (
   SELECT r.request_id AS submitted,r.request_id AS registration
   FROM migration_request r
   WHERE r.tenant_id=p_tenant AND r.migration_id=p_migration AND r.request_id=ANY(p_ids)
     AND (r.original_request_id IS NULL OR r.previous_request_id IS NOT NULL)
     AND r.status IN ('REGISTERED','CLOSED')
   UNION ALL
   SELECT h.request_id,r.request_id
   FROM migration_receipt h
   JOIN migration_check c USING(tenant_id,check_id)
   -- uq_migration_request_primary_result가 같은 원천의 원 등록을 하나로 한정한다.
   JOIN migration_request r ON r.tenant_id=h.tenant_id AND r.migration_id=h.migration_id
     AND r.source_id=h.source_id AND r.original_request_id IS NULL AND r.final_result IS NOT NULL
   LEFT JOIN migration_match m ON m.tenant_id=h.tenant_id AND m.source_id=h.source_id AND m.check_id=h.check_id
   WHERE h.tenant_id=p_tenant AND h.migration_id=p_migration AND h.request_id=ANY(p_ids)
     AND h.closed_at IS NULL AND h.first_result<>'REJECTED'
     -- 참조 오류의 member_ref_hash는 제출한 값이 아니라 검사에서 기대한 값이다.
     AND h.first_reason IS DISTINCT FROM 'DATA_REF_MISMATCH'
     AND c.legacy_org_id=p_org AND c.status='DONE' AND (c.migration_id IS NULL OR c.migration_id=p_migration)
     AND NOT EXISTS (SELECT FROM migration_request b WHERE b.request_id=h.request_id
         AND (b.status<>'RECEIVED' OR b.tenant_id<>p_tenant OR b.migration_id<>p_migration))
     AND ((r.check_id=h.check_id AND r.input_hash=m.input_hash AND m.result='CLEAR'
           AND m.member_ref_hash=h.member_ref_hash)
       OR (r.status='CLOSED' AND r.close_reason='TENANT_ENDED' AND r.check_id IS NULL
           AND c.is_replay_purged AND m.source_id IS NULL AND EXISTS (
             SELECT FROM migration_receipt proof WHERE proof.tenant_id=h.tenant_id
               AND proof.migration_id=h.migration_id AND proof.request_id=r.request_id
               AND proof.source_id=h.source_id AND proof.check_id=h.check_id
               AND proof.member_ref_hash=h.member_ref_hash AND proof.closed_at IS NULL)))
 ), saved AS (
   INSERT INTO guidance_member(tenant_id,migration_id,request_id,submitted_ids)
   SELECT p_tenant,p_migration,r.request_id,jsonb_agg(x.submitted ORDER BY x.submitted)
   FROM candidates x JOIN migration_request r ON r.request_id=x.registration
   JOIN migration_source src USING(tenant_id,source_id)
   JOIN tenant_followup f USING(tenant_id)
   LEFT JOIN account a ON a.account_id=r.account_id
   WHERE r.tenant_id=p_tenant AND r.migration_id=p_migration AND r.withdrawal_id IS NULL
     AND r.final_result IN ('CREATED','LINKED')
     AND ((r.status='REGISTERED' AND NOT src.is_closed AND src.account_id=r.account_id
           AND a.status<>'WITHDRAWN' AND (x.submitted=r.request_id OR r.hold_reason IS NULL)
           AND (a.status<>'FIRST_LOGIN' OR clock_timestamp()<migration_deadline(f.service_opened_at,src.retention_years)
                OR f.service_opened_at IS NULL))
       OR (r.status='CLOSED' AND r.close_reason='TENANT_ENDED' AND src.is_closed
           AND a.status IS DISTINCT FROM 'WITHDRAWN'))
   GROUP BY r.request_id
   RETURNING submitted_ids
 )
 SELECT coalesce(sum(jsonb_array_length(submitted_ids)),0) INTO matched FROM saved;
 UPDATE migration_scope SET end_applied_no=p_end,list_version=p_version,total_count=p_count,
   list_hash=fingerprint,list_status=CASE WHEN matched=p_count THEN 'VERIFIED' ELSE 'PENDING' END,
   verified_at=CASE WHEN matched=p_count THEN clock_timestamp() END
 WHERE tenant_id=p_tenant AND migration_id=p_migration RETURNING * INTO s;
 RETURN s.list_status;
END $$;

-- API-ACC-21. 기관 승인된 안내만 별도로 등록한다. 철회 시 해당 안내 행을 즉시 제거한다.
CREATE VIEW visible_migration_notice AS
SELECT r.account_id,g.org_name,g.reason,g.ended_at,g.contact,least(g.expires_at,migration_deadline(f.service_opened_at,src.retention_years)) AS expires_at
FROM migration_scope s JOIN guidance_member m USING(tenant_id,migration_id)
JOIN migration_request r USING(tenant_id,migration_id,request_id)
JOIN migration_guidance g ON g.request_id=r.request_id AND g.tenant_id=s.tenant_id AND g.legacy_org_id=s.legacy_org_id
JOIN migration_source src ON src.tenant_id=r.tenant_id AND src.source_id=r.source_id
JOIN tenant_followup f ON f.tenant_id=s.tenant_id AND f.applied_no=s.end_applied_no AND f.ended_at=g.ended_at
JOIN account c ON c.account_id=r.account_id
WHERE s.list_status='VERIFIED' AND r.hold_reason IS NULL AND (r.status='REGISTERED' OR (r.status='CLOSED' AND r.close_reason='TENANT_ENDED')) AND c.status<>'WITHDRAWN'
  -- 종료 확정 뒤 다른 지역에서 첫 로그인한 경우, 대조되지 않은 기관 정보 노출을 막는다.
  AND (c.joined_at<f.ended_at OR r.first_login_event_id IS NOT NULL OR EXISTS (
    SELECT FROM citizen_profile p JOIN migration_match mm ON mm.tenant_id=r.tenant_id
      AND mm.check_id=r.check_id AND mm.source_id=r.source_id
    WHERE p.account_id=r.account_id AND migration_identity_result(p,mm)='MATCH'))
  AND statement_timestamp()<g.expires_at
  AND migration_link_allowed(f.service_opened_at,src.retention_years,statement_timestamp());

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

RESET search_path;
