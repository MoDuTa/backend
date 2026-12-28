SET LOCAL lock_timeout = '5s';

-- F-ACC-01 · D-ACC-62·75·82. 기존 회원의 생년월일은 추정하지 않는다.
-- 번호가 없으면 새 대조값도 NULL이어야 하므로 기존 ck_citizen_profile_phone을 그대로 유지한다.
ALTER TABLE citizen_profile
    ADD COLUMN birth_date_key varchar(64),
    ADD COLUMN birth_date_key_version bigint,
    ADD COLUMN birth_date_cipher bytea,
    ADD CONSTRAINT ck_citizen_profile_birth_date_cipher CHECK (birth_date_cipher IS NULL OR (octet_length(birth_date_cipher) > 37 AND substring(birth_date_cipher from 1 for 1)=decode('01','hex'))),
    ADD CONSTRAINT ck_citizen_profile_birth_date CHECK ((birth_date_key IS NOT NULL)=(birth_date_cipher IS NOT NULL AND phone_key IS NOT NULL) AND (birth_date_key IS NULL OR (identity_key IS NOT NULL AND name_cipher IS NOT NULL))),
    ADD CONSTRAINT ck_citizen_profile_birth_date_key_version CHECK ((birth_date_key IS NULL)=(birth_date_key_version IS NULL) AND birth_date_key ~ '^[0-9a-f]{64}$' AND birth_date_key_version BETWEEN 1 AND 9007199254740991);

COMMENT ON COLUMN citizen_profile.identity_key IS '정규화 번호와 공백을 뺀 이름의 HMAC. 생년월일은 별도 대조';
COMMENT ON COLUMN citizen_profile.birth_date_cipher IS '회원이 입력한 생년월일 암호문. 첫 로그인 전·기존 미보완 회원은 NULL';
COMMENT ON COLUMN citizen_profile.birth_date_key IS '정규화 번호와 생년월일의 HMAC. 번호 분리 시 NULL';
COMMENT ON COLUMN citizen_profile.birth_date_key_version IS '생년월일 대조용 HMAC 키 버전. 대조값이 없으면 NULL';
