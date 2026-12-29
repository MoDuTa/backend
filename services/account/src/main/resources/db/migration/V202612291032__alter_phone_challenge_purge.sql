SET LOCAL lock_timeout = '5s';

CREATE OR REPLACE FUNCTION guard_phone_secret() RETURNS trigger LANGUAGE plpgsql SET search_path=central_account,pg_catalog AS $$
BEGIN
  IF TG_TABLE_NAME='recovery_code' THEN
    IF OLD.code_hash IS NULL OR NEW.code_hash IS NOT NULL OR (NEW.account_id,NEW.code_id) IS DISTINCT FROM (OLD.account_id,OLD.code_id)
    THEN RAISE EXCEPTION 'recovery code is single-use' USING ERRCODE='23514'; END IF;
  ELSIF OLD.account_id IS NOT NULL AND NEW.account_id IS NULL THEN
    -- F-ACC-29 A1. 마지막 이관 건과 프로필을 정리한 첫 로그인 전 계정만 한도 기록으로 전환한다.
    IF NOT EXISTS (SELECT FROM account WHERE account_id=OLD.account_id AND status='FIRST_LOGIN' AND role_code='CITIZEN')
       OR EXISTS (SELECT FROM citizen_profile WHERE account_id=OLD.account_id)
       OR EXISTS (SELECT FROM migration_request WHERE account_id=OLD.account_id AND status<>'CLOSED')
    THEN RAISE EXCEPTION 'invalid challenge detachment' USING ERRCODE='23514'; END IF;
    -- 사용·무효화 여부와 관계없이 원래 번호 검색값·버전·목적·발급 시각으로만 집계한다.
    NEW:=OLD;
    NEW.challenge_id:=gen_random_uuid()::text;
    NEW.account_id:=NULL;
    NEW.credential_version:=NULL;
    NEW.binding_hash:='';
    NEW.message_cipher:=NULL;
    NEW.attempt_count:=0;
    NEW.verified_at:=NULL;
    NEW.used_at:=NULL;
    NEW.invalidated_at:=clock_timestamp();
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

COMMENT ON COLUMN phone_challenge.challenge_id IS '인증 요청 번호 verificationId. 첫 로그인 전 계정 파기 시 한도 집계용 임의 번호로 교체';
