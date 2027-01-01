SET LOCAL lock_timeout = '5s';

-- R-ACC-04. 기존 요청에는 설치 자료를 채우지 않는다.
ALTER TABLE phone_challenge
  ADD COLUMN installation_cipher bytea,
  ADD COLUMN installation_nonces jsonb,
  ADD CONSTRAINT ck_phone_challenge_installation CHECK (
    (installation_cipher IS NULL AND installation_nonces IS NULL) OR
    (installation_cipher IS NOT NULL AND purpose IN ('RESET','FIND_ID','RECOVERY')
      AND octet_length(installation_cipher)>37 AND substring(installation_cipher from 1 for 1)=decode('01','hex')
      AND (installation_nonces IS NULL OR jsonb_typeof(installation_nonces)='array')));
COMMENT ON COLUMN phone_challenge.installation_cipher IS '발급한 설치 공개키와 절차 식별값의 암호문. 설치 검증을 켠 RESET·FIND_ID·RECOVERY만 사용';
COMMENT ON COLUMN phone_challenge.installation_nonces IS '접수한 설치 서명 nonce의 요청별 SHA-256 대조값 배열. 만료 정리·계정 분리 시 암호문과 함께 파기';

CREATE OR REPLACE FUNCTION guard_phone_secret() RETURNS trigger LANGUAGE plpgsql SET search_path=central_account,pg_catalog AS $$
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
