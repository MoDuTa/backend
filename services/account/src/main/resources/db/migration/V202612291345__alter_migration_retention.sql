-- F-ACC-29 이관 회원 일괄 등록 P5·A1 / F-ACC-24 미완료 가입·만료 자료 정리
SET LOCAL lock_timeout = '5s';

-- 이전 자료의 보관 연수는 추정하지 않는다. 확정본과 기존 요청을 대조한 뒤 수신한다.
ALTER TABLE migration_check
  ADD COLUMN migration_id varchar(40),
  ADD COLUMN is_replay_purged boolean NOT NULL DEFAULT false;
COMMENT ON COLUMN migration_check.is_replay_purged IS '회원 대조값 파기로 전체 결과 재현 불가. 검사 완료 상태와 다른 원천의 유효성은 유지';
COMMENT ON COLUMN migration_check.migration_id IS 'API-ACC-61에서 검사한 이관 번호. 종전 검사에서 확인하지 못한 경우 NULL';

-- 종전 파기 건도 요청 증빙이 가리키는 대조 행이 이미 사라졌다면 부분 결과를 반환하지 않는다.
UPDATE migration_check c SET is_replay_purged=true
WHERE c.status='DONE' AND (NOT EXISTS (
    SELECT FROM migration_match m WHERE m.tenant_id=c.tenant_id AND m.check_id=c.check_id)
  OR EXISTS (
    SELECT FROM migration_receipt r WHERE r.tenant_id=c.tenant_id AND r.check_id=c.check_id
      AND r.closed_at IS NOT NULL AND NOT EXISTS (
        SELECT FROM migration_match m WHERE m.tenant_id=r.tenant_id AND m.check_id=r.check_id
          AND m.source_id=r.source_id)));

ALTER TABLE migration_source
  ADD COLUMN retention_years integer,
  ADD COLUMN retention_final_id varchar(40),
  ADD COLUMN retention_previous_id varchar(40),
  ADD COLUMN retention_source_version varchar(40),
  ADD CONSTRAINT ck_migration_source_retention CHECK (
    num_nonnulls(retention_years,retention_final_id,retention_previous_id,retention_source_version) IN (0,4)
    AND retention_years IN (1,3) AND retention_final_id<>retention_previous_id
    AND btrim(retention_final_id)<>'' AND btrim(retention_previous_id)<>''
    AND btrim(retention_source_version)<>'');
COMMENT ON COLUMN tenant_followup.service_opened_at IS '서비스 개시 시각. 첫 활성 적용 확정(EV-TNT-02)의 적용 시각을 한 번만 기록. 이관 첫 로그인 허용과 회원별 보관 만료(개시 + 1년 또는 3년)의 기준';
COMMENT ON COLUMN migration_source.retention_years IS '원천 회원별 보관 연수(1 또는 3). 미수신은 NULL, 연결·만료 판정 보류';
COMMENT ON COLUMN migration_source.retention_final_id IS '보관 기간을 반영한 최신 종료 확정본 이관 번호(finalId)';
COMMENT ON COLUMN migration_source.retention_previous_id IS '해당 확정본의 직전 이관 번호(previousId). 최초는 마감 명단, 이후는 직전 확정본';
COMMENT ON COLUMN migration_source.retention_source_version IS '기간 산정에 사용한 종료 확정본 버전. 등록 판과 다를 수 있음, 미수신은 NULL';
COMMENT ON COLUMN migration_request.close_type IS 'API-ACC-93과 자체 만료의 최초 종료 유형. 계정 파기 뒤에도 closed_at과 함께 유지한다. 다른 종료와 기존 유형 미상은 NULL(D-ACC-81)';
COMMENT ON COLUMN migration_request.close_reason IS 'API-ACC-93 종료 요청의 사유(REFUSED·REVOKED·LEGACY_LEFT·POST_OPEN_REVOKED·RETENTION_EXPIRED, 자체 만료 포함), 또는 지자체 운영 종료 때 첫 로그인 전 계정의 건을 닫은 표시(TENANT_ENDED, D-ACC-73). 그 밖의 종료(탈퇴 확정·종전 사유 미상)는 NULL';
COMMENT ON COLUMN migration_request.created_at IS '생성 시각. 원천별 최초 WAITING 요청의 값은 API-ACC-62 firstAcceptedAt으로 유지';
COMMENT ON TABLE migration_agency IS '이관 기관과 최장 보관 기한 · F-ACC-24, F-ACC-29 · D-ACC-39 · D-ACC-42';
COMMENT ON COLUMN migration_agency.retention_until IS '기관 최장 기한. 회원별 보관 연수를 대신하지 않는다. 그 지자체의 서비스 개시 시각 + 3년(D-ACC-67). 개시 전에는 NULL이고 한 번 정하면 바꾸지 않음';
COMMENT ON COLUMN migration_receipt.close_reason IS 'API-ACC-93과 자체 만료의 최초 종료 사유';
COMMENT ON COLUMN migration_receipt.close_type IS 'API-ACC-93과 자체 만료의 최초 종료 유형';
COMMENT ON COLUMN migration_receipt.closed_at IS 'API-ACC-93과 자체 만료의 최초 종료 시각';
COMMENT ON INDEX ix_migration_agency_retention IS 'D 42 · 색인 제안 · 기관 최장 기한 검토';

ALTER TABLE migration_request DROP CONSTRAINT ck_migration_request_close_reason,
  ADD CONSTRAINT ck_migration_request_close_reason CHECK (close_reason IN ('REFUSED', 'REVOKED', 'LEGACY_LEFT', 'POST_OPEN_REVOKED', 'RETENTION_EXPIRED', 'TENANT_ENDED') AND (close_reason IS NULL OR status='CLOSED'));

ALTER TABLE migration_receipt DROP CONSTRAINT ck_migration_receipt_closure,
  ADD CONSTRAINT ck_migration_receipt_closure CHECK (num_nonnulls(close_reason,close_type,closed_at)=0 OR
    (num_nonnulls(close_reason,close_type,closed_at)=3 AND close_reason IN ('REFUSED','REVOKED','LEGACY_LEFT','POST_OPEN_REVOKED','RETENTION_EXPIRED')
    AND close_type IN ('REQUEST_CLOSED','LINK_CLOSED','ACCOUNT_PURGED')));


CREATE OR REPLACE FUNCTION migration_deadline(opened_at timestamptz, years_to_keep integer)
RETURNS timestamptz LANGUAGE sql STABLE STRICT AS $$
  SELECT ((opened_at AT TIME ZONE 'Asia/Seoul') + make_interval(years => years_to_keep))
         AT TIME ZONE 'Asia/Seoul'
$$;

CREATE OR REPLACE FUNCTION migration_link_allowed(opened_at timestamptz, years_to_keep integer, decision_at timestamptz)
RETURNS boolean LANGUAGE sql STABLE SET search_path=central_account,pg_catalog AS $$
  SELECT years_to_keep IS NOT NULL AND decision_at IS NOT NULL
     AND (opened_at IS NULL OR decision_at < migration_deadline(opened_at,years_to_keep))
$$;

CREATE OR REPLACE FUNCTION set_migration_retention() RETURNS trigger LANGUAGE plpgsql SET search_path=central_account,pg_catalog AS $$
BEGIN
  UPDATE migration_agency SET retention_until=migration_deadline(NEW.service_opened_at,3)
  WHERE tenant_id=NEW.tenant_id AND retention_until IS NULL;
  RETURN NEW;
END $$;

CREATE OR REPLACE FUNCTION protect_input() RETURNS trigger LANGUAGE plpgsql SET search_path=central_account,pg_catalog AS $$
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

CREATE OR REPLACE FUNCTION guard_migration() RETURNS trigger LANGUAGE plpgsql SET search_path=central_account,pg_catalog AS $$
DECLARE src migration_source%ROWTYPE; moved boolean := false; prev_owner varchar(40);
BEGIN
 IF TG_TABLE_NAME='migration_source' THEN
   -- API-ACC-96: 동일 입력은 그대로 두고 새 판만 반영한다. 종료 뒤에도 마지막 판을 보존한다.
   IF (OLD.retention_final_id,OLD.retention_previous_id,OLD.retention_source_version,OLD.retention_years) IS DISTINCT FROM
      (NEW.retention_final_id,NEW.retention_previous_id,NEW.retention_source_version,NEW.retention_years) THEN
     IF OLD.is_closed OR NEW.is_closed OR NEW.retention_final_id IS NULL
        OR (OLD.retention_final_id IS NOT NULL AND NEW.retention_previous_id IS DISTINCT FROM OLD.retention_final_id)
        OR NEW.retention_final_id IN (OLD.retention_final_id,OLD.retention_previous_id)
        OR NEW.retention_source_version=OLD.retention_source_version
        OR (OLD.account_id IS NOT NULL AND NOT EXISTS (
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

CREATE OR REPLACE FUNCTION guard_migration_login() RETURNS trigger LANGUAGE plpgsql SET search_path=central_account,pg_catalog AS $$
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
     IF NOT FOUND THEN RAISE EXCEPTION 'not pending first login' USING ERRCODE='23514'; END IF;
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
   JOIN migration_source m USING(tenant_id,source_id)
   WHERE r.account_id=OLD.account_id AND r.status='REGISTERED' AND r.hold_reason IS NULL
     AND f.service_opened_at<=NEW.joined_at AND f.ended_at IS NULL
     AND migration_link_allowed(f.service_opened_at,m.retention_years,NEW.joined_at))
 THEN RAISE EXCEPTION 'no eligible first login registration' USING ERRCODE='23514'; END IF;
 RETURN NEW;
END $$;

CREATE FUNCTION protect_migration_receipt() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF OLD.closed_at IS NOT NULL AND (OLD.close_reason,OLD.close_type,OLD.closed_at)
      IS DISTINCT FROM (NEW.close_reason,NEW.close_type,NEW.closed_at)
  THEN RAISE EXCEPTION 'immutable receipt closure' USING ERRCODE='23514'; END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER trg_receipt_closure BEFORE UPDATE ON migration_receipt
 FOR EACH ROW EXECUTE FUNCTION protect_migration_receipt();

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
        SELECT FROM account a WHERE a.account_id=s.account_id AND a.status='FIRST_LOGIN'))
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

CREATE OR REPLACE VIEW visible_migration_notice AS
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
