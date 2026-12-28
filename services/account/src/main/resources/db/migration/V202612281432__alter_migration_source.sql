SET LOCAL lock_timeout = '5s';

-- D-ACC-67. 개시 전 등록한 기관의 만료 시각은 최초 개시 적용과 같은 거래에서 한 번만 채운다.
CREATE FUNCTION set_migration_retention() RETURNS trigger LANGUAGE plpgsql SET search_path=central_account,pg_catalog AS $$
BEGIN
  UPDATE migration_agency SET retention_until=NEW.service_opened_at+interval '3 years'
  WHERE tenant_id=NEW.tenant_id AND retention_until IS NULL;
  RETURN NEW;
END $$;
CREATE TRIGGER trg_migration_retention AFTER INSERT OR UPDATE OF service_opened_at ON tenant_followup
  FOR EACH ROW WHEN (NEW.service_opened_at IS NOT NULL) EXECUTE FUNCTION set_migration_retention();

UPDATE migration_agency g SET retention_until=f.service_opened_at+interval '3 years'
FROM tenant_followup f WHERE g.tenant_id=f.tenant_id AND g.retention_until IS NULL AND f.service_opened_at IS NOT NULL;

-- F-ACC-01 시민 전화번호 회원가입 · F-ACC-29 이관 회원 일괄 등록. 기존 원문을 추정하지 않는다.
ALTER TABLE migration_source
  ADD COLUMN phone_cipher bytea,
  ADD COLUMN name_cipher bytea,
  ADD COLUMN birth_date_cipher bytea,
  ADD CONSTRAINT ck_migration_source_phone_cipher CHECK (phone_cipher IS NULL OR (octet_length(phone_cipher)>37 AND substring(phone_cipher from 1 for 1)=decode('01','hex'))),
  ADD CONSTRAINT ck_migration_source_name_cipher CHECK (name_cipher IS NULL OR (octet_length(name_cipher)>37 AND substring(name_cipher from 1 for 1)=decode('01','hex'))),
  ADD CONSTRAINT ck_migration_source_birth_date_cipher CHECK (birth_date_cipher IS NULL OR (octet_length(birth_date_cipher)>37 AND substring(birth_date_cipher from 1 for 1)=decode('01','hex'))),
  ADD CONSTRAINT ck_migration_source_contact CHECK (phone_cipher IS NOT NULL OR (name_cipher IS NULL AND birth_date_cipher IS NULL));
COMMENT ON COLUMN migration_source.phone_cipher IS '기관 정규화 전화번호 암호문. 사전 검사·종전 자료·파기 후 NULL';
COMMENT ON COLUMN migration_source.name_cipher IS '기관 회원 이름 암호문. 미제공·종전 자료·파기 후 NULL';
COMMENT ON COLUMN migration_source.birth_date_cipher IS '기관 회원 생년월일 암호문. 미제공·종전 자료·파기 후 NULL';
COMMENT ON COLUMN migration_source.account_id IS '가입 완료 또는 기관 등록 시 대조를 통과한 회원. 대기·미연결 보류는 NULL';
ALTER TABLE migration_match ADD COLUMN birth_date_key varchar(64), ADD COLUMN birth_date_key_version bigint;
ALTER TABLE migration_match
  ADD COLUMN member_ref_hash varchar(64);
COMMENT ON COLUMN migration_match.member_ref_hash IS '사전 검사한 회원별 객체 참조의 SHA-256. 원문 파기 뒤 재확인에 사용';
ALTER TABLE migration_match ADD CONSTRAINT ck_migration_match_birth_date_key_version CHECK ((birth_date_key IS NULL)=(birth_date_key_version IS NULL) AND birth_date_key ~ '^[0-9a-f]{64}$' AND birth_date_key_version BETWEEN 1 AND 9007199254740991);
ALTER TABLE migration_match DROP CONSTRAINT ck_migration_match_clear_keys, ADD CONSTRAINT ck_migration_match_clear_keys CHECK (result<>'CLEAR' OR phone_key IS NOT NULL);
ALTER TABLE migration_match ADD CONSTRAINT ck_migration_match_contact CHECK (phone_key IS NOT NULL OR (identity_key IS NULL AND birth_date_key IS NULL));
ALTER TABLE migration_match DROP CONSTRAINT ck_migration_match_result, ADD CONSTRAINT ck_migration_match_result CHECK (result IN ('CLEAR', 'DUPLICATE', 'INVALID', 'BIRTH_DATE_INVALID', 'CONFLICT'));
COMMENT ON COLUMN migration_match.birth_date_key IS '기관의 정규화 번호와 생년월일의 HMAC. 생년월일이 없거나 입력 오류면 NULL';
COMMENT ON COLUMN migration_match.birth_date_key_version IS '기관 자료의 생년월일 대조용 HMAC 키 버전';
COMMENT ON COLUMN migration_match.result IS '사전 검사 결과. 전화번호 필수, 이름·생년월일 선택. 잘못된 생년월일은 BIRTH_DATE_INVALID, CLEAR만 등록';
COMMENT ON COLUMN migration_match.identity_key IS '기관의 정규화 번호와 이름의 HMAC. 이름이 없거나 번호 오류면 NULL';
COMMENT ON COLUMN migration_match.identity_key_version IS '기관 자료의 이름 대조용 HMAC 키 버전';
ALTER TABLE migration_request
  ADD COLUMN pass_receipt_id varchar(64),
  ADD CONSTRAINT ck_migration_request_waiting CHECK (
    (status<>'WAITING' OR (check_id IS NOT NULL AND source_id IS NOT NULL AND first_result='WAITING' AND hold_reason IS NULL))
    AND (status NOT IN ('HELD','WAITING') OR (account_id IS NULL AND final_result IS NULL))
    AND (pass_receipt_id IS NULL OR (btrim(pass_receipt_id)<>'' AND first_reason IS NOT DISTINCT FROM 'PASS_REQUIRED' AND final_result IS NOT DISTINCT FROM 'LINKED')));
ALTER TABLE migration_request DROP CONSTRAINT ck_migration_request_first_result, ADD CONSTRAINT ck_migration_request_first_result CHECK (first_result IN ('WAITING','LINKED','CREATED','HELD','REJECTED','UNKNOWN'));
ALTER TABLE migration_request DROP CONSTRAINT ck_migration_request_status, ADD CONSTRAINT ck_migration_request_status CHECK (status IN ('WAITING','HELD','REGISTERED','CLOSED','RECEIVED'));
ALTER TABLE migration_request DROP CONSTRAINT ck_migration_request_snapshot, ADD CONSTRAINT ck_migration_request_snapshot CHECK (stored_result IN ('WAITING','CREATED','LINKED','HELD','REJECTED','CLOSED','NONE') AND (stored_result<>'NONE' OR (first_result='UNKNOWN' AND status IN ('RECEIVED','CLOSED') AND account_id IS NULL AND final_result IS NULL)));
ALTER TABLE migration_request DROP CONSTRAINT ck_migration_request_hold, ADD CONSTRAINT ck_migration_request_hold CHECK ((hold_reason IS NULL)=(held_at IS NULL) AND (hold_reason IS NULL OR
    (status='REGISTERED' AND final_result IN ('CREATED','LINKED') AND first_login_event_id IS NULL AND hold_reason IN ('PHONE_INVALID','NAME_MISMATCH','BIRTH_DATE_MISMATCH'))
    OR (status='HELD' AND hold_reason IN ('PASS_REQUIRED','NAME_MISMATCH','BIRTH_DATE_MISMATCH','IDENTITY_INCOMPLETE','SOURCE_UNAVAILABLE'))));
COMMENT ON COLUMN migration_request.pass_receipt_id IS '고객센터 PASS 확인 후 연결한 건의 일회성 증빙 참조. CI·원문은 저장하지 않음';
COMMENT ON COLUMN migration_request.status IS 'WAITING 가입 대기, HELD 보류, REGISTERED 연결, CLOSED 종료, RECEIVED 인수';
COMMENT ON COLUMN migration_request.first_result IS '최초 접수 결과. WAITING은 계정 없는 가입 대기, CREATED는 종전 계정 생성';
COMMENT ON COLUMN migration_request.hold_reason IS '현재 보류 사유. 전화번호 단독은 PASS_REQUIRED, 대조 불일치·불가 또는 종전 번호 오류는 별도 보류';

CREATE INDEX ix_migration_match_signup ON migration_match (phone_key,phone_key_version,tenant_id,source_id) WHERE result='CLEAR';
CREATE UNIQUE INDEX uq_migration_pass_receipt ON migration_request (pass_receipt_id) WHERE pass_receipt_id IS NOT NULL;
CREATE UNIQUE INDEX uq_migration_waiting_source ON migration_request (tenant_id,source_id) WHERE status='WAITING' OR (status='HELD' AND hold_reason IS NOT NULL);

CREATE OR REPLACE FUNCTION registration_match(r migration_request) RETURNS SETOF migration_match
LANGUAGE sql STABLE SET search_path=central_account,pg_catalog AS $$
 SELECT m.* FROM migration_request q JOIN migration_match m USING(tenant_id,check_id,source_id)
 WHERE q.tenant_id=r.tenant_id AND q.source_id=r.source_id AND q.status='REGISTERED'
   AND (q.request_id=coalesce(r.original_request_id,r.request_id)
        OR (q.original_request_id=coalesce(r.original_request_id,r.request_id) AND q.previous_request_id IS NOT NULL))
 ORDER BY (q.previous_request_id IS NOT NULL AND q.original_request_id IS NOT NULL) DESC,
          q.created_at DESC,q.request_id DESC LIMIT 1
$$;

CREATE OR REPLACE FUNCTION first_login_key_versions(p_account_id varchar, p_latest_name bigint, p_latest_birth_date bigint)
RETURNS TABLE(identity_key_version bigint, birth_date_key_version bigint)
LANGUAGE plpgsql STABLE SET search_path=central_account,pg_catalog AS $$
BEGIN
  RETURN QUERY
    SELECT coalesce(max(m.identity_key_version),p_latest_name),
           coalesce(max(m.birth_date_key_version),p_latest_birth_date)
    FROM migration_request r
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

CREATE OR REPLACE FUNCTION migration_identity_result(p citizen_profile,m migration_match) RETURNS text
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

CREATE OR REPLACE FUNCTION guard_migration() RETURNS trigger LANGUAGE plpgsql SET search_path=central_account,pg_catalog AS $$
DECLARE src migration_source%ROWTYPE; moved boolean := false; prev_owner varchar(40);
BEGIN
 IF TG_TABLE_NAME='migration_source' THEN
   IF NEW.is_closed THEN
     NEW.phone_cipher := NULL;
     NEW.name_cipher := NULL;
     NEW.birth_date_cipher := NULL;
   END IF;
   IF OLD.account_id IS NULL AND NEW.account_id IS NOT NULL AND OLD.phone_cipher IS NOT NULL AND pg_trigger_depth()=1
   THEN RAISE EXCEPTION 'link through migration request' USING ERRCODE='23514'; END IF;
   -- 종료한 원천은 소유 회원만 비울 수 있다(계정 파기). 원천 식별값과 종료 표시는 남는다.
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
   IF NEW.stored_result IS DISTINCT FROM (CASE WHEN NEW.status='CLOSED' THEN 'CLOSED'
         WHEN NEW.first_result='UNKNOWN' THEN 'NONE'
         WHEN NEW.status='HELD' THEN 'HELD' ELSE coalesce(NEW.final_result,NEW.first_result) END)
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
   IF NOT FOUND THEN RAISE EXCEPTION 'hold requires first login pending' USING ERRCODE='23514'; END IF;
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
       JOIN migration_agency g ON (g.tenant_id,g.legacy_org_id)=(c.tenant_id,c.legacy_org_id)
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
         AND (g.retention_until IS NULL OR g.retention_until>coalesce(NEW.first_login_completed_at,clock_timestamp())) FOR UPDATE OF p,a;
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

CREATE OR REPLACE FUNCTION guard_migration_login() RETURNS trigger LANGUAGE plpgsql SET search_path=central_account,pg_catalog AS $$
DECLARE
 owner_joined_at timestamptz;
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
 -- 이전 판에서 이미 닫힌 건은 위에서 보존한다. 신규 API-ACC-93 종료만 유형을 요구한다.
 IF NEW.close_reason IN ('REFUSED','REVOKED','LEGACY_LEFT','POST_OPEN_REVOKED') THEN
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
   IF NOT handoff AND NEW.pass_receipt_id IS NULL AND NEW.first_login_completed_at IS DISTINCT FROM owner_joined_at
   THEN RAISE EXCEPTION 'first login time mismatch' USING ERRCODE='23514'; END IF;
   -- 계정 활성화와 별개로 이 요청의 기관 기한을 확인한다. 개시 전에는 기한이 없다.
   PERFORM 1 FROM migration_scope s
     JOIN migration_agency g USING(tenant_id,legacy_org_id)
     JOIN tenant_followup f USING(tenant_id)
     WHERE s.tenant_id=NEW.tenant_id AND s.migration_id=NEW.migration_id
       AND f.ended_at IS NULL
       AND (NEW.first_login_completed_at<g.retention_until
            OR (g.retention_until IS NULL AND f.service_opened_at IS NULL))
     FOR SHARE OF g,f;
   IF NOT FOUND THEN RAISE EXCEPTION 'ineligible migration completion' USING ERRCODE='23514'; END IF;
 END IF;
 IF NEW.close_reason='POST_OPEN_REVOKED' THEN
   IF TG_OP<>'UPDATE' OR OLD.status NOT IN ('REGISTERED','WAITING','HELD') OR NEW.status<>'CLOSED'
      OR OLD.first_login_event_id IS NOT NULL OR NEW.first_login_event_id IS NOT NULL
   THEN RAISE EXCEPTION 'expected pending registration' USING ERRCODE='23514'; END IF;
   IF OLD.account_id IS NOT NULL THEN
     PERFORM 1 FROM account WHERE account_id=OLD.account_id AND status='FIRST_LOGIN' FOR UPDATE;
     IF NOT FOUND THEN RAISE EXCEPTION 'not pending first login' USING ERRCODE='23514'; END IF;
   END IF;
   PERFORM 1 FROM tenant_followup WHERE tenant_id=OLD.tenant_id
     AND service_opened_at IS NOT NULL AND ended_at IS NULL FOR SHARE;
   IF NOT FOUND THEN RAISE EXCEPTION 'expected opened tenant' USING ERRCODE='23514'; END IF;
 END IF;
 RETURN NEW;
END $$;

CREATE OR REPLACE FUNCTION guard_first_login_exit() RETURNS trigger LANGUAGE plpgsql SET search_path=central_account,pg_catalog AS $$
BEGIN
 IF TG_OP='DELETE' THEN
   IF EXISTS (SELECT FROM migration_request WHERE account_id=OLD.account_id AND status<>'CLOSED') THEN
     RAISE EXCEPTION 'open migration remains' USING ERRCODE='23514';
   END IF;
   RETURN OLD;
 END IF;
 -- 불일치 건은 사유와 함께 남기되 PHONE_INVALID·키 장애·미분류 불일치는 전환을 막는다.
 IF NEW.status='ACTIVE' AND EXISTS (
   SELECT FROM migration_request r LEFT JOIN LATERAL registration_match(r) m ON true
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
   JOIN migration_scope s USING(tenant_id,migration_id)
   JOIN migration_agency g USING(tenant_id,legacy_org_id)
   WHERE r.account_id=OLD.account_id AND r.status='REGISTERED' AND r.hold_reason IS NULL
     AND f.service_opened_at<=NEW.joined_at AND f.ended_at IS NULL
     AND NEW.joined_at<g.retention_until)
 THEN RAISE EXCEPTION 'no eligible first login registration' USING ERRCODE='23514'; END IF;
 RETURN NEW;
END $$;

COMMENT ON COLUMN migration_request.held_at IS '보류 시작 시각. 해제·종료 시 NULL';

COMMENT ON COLUMN migration_request.first_login_event_id IS '가입·PASS 확인으로 연결하거나 종전 첫 로그인·넘겨받기 때 발행한 EV-ACC-12 번호';

COMMENT ON COLUMN migration_request.first_login_completed_at IS 'EV-ACC-12 최초 completedAt. 대기 중이거나 처음부터 정상 회원에 연결하면 NULL';
