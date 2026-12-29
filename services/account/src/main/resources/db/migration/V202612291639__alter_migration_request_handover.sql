SET LOCAL lock_timeout = '5s';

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
   WHEN c.status IS DISTINCT FROM 'DONE' OR m.source_id IS NULL
        OR (c.migration_id IS NOT NULL AND c.migration_id<>p_migration)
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

COMMENT ON COLUMN migration_request.stored_result IS '인수 당시 저장 결과. 중복 접수는 원천과 검사 판이 일치하는 원 등록의 현재 결과, NONE은 등록 기록 없음';
