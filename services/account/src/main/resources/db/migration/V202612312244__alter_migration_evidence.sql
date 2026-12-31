SET LOCAL lock_timeout = '5s';

ALTER TABLE guidance_member ADD COLUMN submitted_ids jsonb;
COMMENT ON COLUMN guidance_member.submitted_ids IS '이 등록으로 확인한 제출 번호 배열. 이전 명단의 NULL은 request_id 한 건';
ALTER TABLE migration_source ADD COLUMN retention_rechecked_at timestamptz;
COMMENT ON COLUMN migration_source.retention_rechecked_at IS '종전 첫 로그인 뒤 최초 기간을 반영한 원천의 재대조 시각. 그 밖에는 NULL';

-- F-ACC-29 P5. 서비스와 DB가 같은 근거로 종전 미완료 건 하나만 찾는다.
CREATE FUNCTION late_retention_decision(p_tenant text,p_source text,p_final text,p_previous text,
  p_version text,p_years integer,p_at timestamptz)
RETURNS TABLE(request_id varchar,decision text) LANGUAGE sql STABLE SET search_path=central_account,pg_catalog AS $$
 SELECT r.request_id,CASE
   WHEN NOT EXISTS (SELECT FROM first_login_application app WHERE app.account_id=a.account_id
                      AND app.status='COMPLETED' AND app.approved_at<=a.joined_at)
     OR NOT EXISTS (SELECT FROM migration_check c JOIN migration_match m USING(tenant_id,check_id)
                     JOIN migration_scope b ON b.tenant_id=c.tenant_id AND b.legacy_org_id=c.legacy_org_id
                     WHERE c.tenant_id=r.tenant_id AND c.legacy_org_id=g.legacy_org_id AND c.status='DONE'
                       AND c.snapshot_version=p_version AND c.migration_id=p_final AND b.migration_id=p_previous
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
 WHERE r.tenant_id=p_tenant AND r.source_id=p_source AND r.status='REGISTERED'
   AND r.original_request_id IS NULL AND r.previous_request_id IS NULL AND r.first_result IN ('CREATED','LINKED')
   AND r.migration_id IN (p_previous,p_final) AND r.created_at<=a.joined_at AND s.created_at<=a.joined_at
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

-- 다른 정정 작업의 소유자 검증을 유지한다. 예상한 조건이 달라졌으면 전체 적용을 중단한다.
DO $migration$
DECLARE
 src text;
 prior text;
BEGIN
 SELECT pg_get_functiondef('guard_migration()'::regprocedure) INTO src;
 prior := src;
 src := replace(src,$old$IF TG_TABLE_NAME='migration_source' THEN$old$,$new$IF TG_TABLE_NAME='migration_source' THEN
   IF NEW.retention_rechecked_at IS DISTINCT FROM OLD.retention_rechecked_at AND (
        OLD.retention_rechecked_at IS NOT NULL OR NEW.retention_rechecked_at<transaction_timestamp()
        OR NEW.retention_rechecked_at>clock_timestamp() OR NEW.retention_years IS NULL
        OR NOT EXISTS (SELECT FROM late_retention_decision(OLD.tenant_id,OLD.source_id,
          NEW.retention_final_id,NEW.retention_previous_id,NEW.retention_source_version,
          NEW.retention_years,NEW.retention_rechecked_at)
          WHERE decision IN ('MATCH','EXPIRED','NAME_MISMATCH','BIRTH_DATE_MISMATCH')))
   THEN RAISE EXCEPTION 'invalid late retention' USING ERRCODE='23514'; END IF;$new$);
 IF src=prior THEN RAISE EXCEPTION 'unexpected guard_migration definition'; END IF;
 prior := src;
 src := replace(src,$old$OR (OLD.account_id IS NOT NULL AND NOT EXISTS ($old$,$new$OR (OLD.account_id IS NOT NULL AND NEW.retention_rechecked_at IS NOT DISTINCT FROM OLD.retention_rechecked_at
            AND NOT EXISTS ($new$);
 IF src=prior THEN RAISE EXCEPTION 'unexpected guard_migration definition'; END IF;
 prior := src;
 src := replace(src,$old$IF NOT FOUND THEN RAISE EXCEPTION 'hold requires first login pending'$old$,$new$IF NOT FOUND AND NOT (TG_OP='UPDATE' AND NEW.hold_reason IN ('NAME_MISMATCH','BIRTH_DATE_MISMATCH')
       AND EXISTS (SELECT FROM migration_source s JOIN tenant_followup f USING(tenant_id)
         WHERE s.tenant_id=NEW.tenant_id AND s.source_id=NEW.source_id AND s.account_id=NEW.account_id
           AND s.retention_rechecked_at=NEW.held_at AND s.retention_rechecked_at>=transaction_timestamp()
           AND f.ended_at IS NULL AND migration_link_allowed(f.service_opened_at,s.retention_years,NEW.held_at)))
   THEN RAISE EXCEPTION 'hold requires first login pending'$new$);
 IF src=prior THEN RAISE EXCEPTION 'unexpected guard_migration definition'; END IF;
 EXECUTE src;
 SELECT pg_get_functiondef('guard_migration_login()'::regprocedure) INTO src;
 prior := src;
 src := replace(src,$old$ELSIF NOT handoff AND NEW.pass_receipt_id IS NULL AND NEW.first_login_completed_at IS DISTINCT FROM owner_joined_at$old$,$new$ELSIF NOT handoff AND NEW.pass_receipt_id IS NULL AND NEW.first_login_completed_at IS DISTINCT FROM owner_joined_at
     AND NOT EXISTS (SELECT FROM migration_source s WHERE s.tenant_id=NEW.tenant_id AND s.source_id=NEW.source_id
        AND s.account_id=NEW.account_id AND s.retention_rechecked_at=NEW.first_login_completed_at
        AND s.retention_rechecked_at>=transaction_timestamp())$new$);
 IF src=prior THEN RAISE EXCEPTION 'unexpected guard_migration_login definition'; END IF;
 prior := src;
 src := replace(src,$old$IF NOT FOUND THEN RAISE EXCEPTION 'not pending first login'$old$,$new$IF NOT FOUND AND NOT (NEW.close_reason='RETENTION_EXPIRED' AND EXISTS (
        SELECT FROM migration_source s WHERE s.tenant_id=OLD.tenant_id AND s.source_id=OLD.source_id
          AND s.account_id=OLD.account_id AND (
            (s.retention_rechecked_at=NEW.closed_at AND s.retention_rechecked_at>=transaction_timestamp())
            OR (OLD.held_at=s.retention_rechecked_at AND late_retention_held(s) AND NEW.closed_at>=OLD.held_at))))
     THEN RAISE EXCEPTION 'not pending first login'$new$);
 IF src=prior THEN RAISE EXCEPTION 'unexpected guard_migration_login definition'; END IF;
 EXECUTE src;
END $migration$;

-- 정상 전환 후에도 지연 원천만 만료되면 최초 종료 결과와 계정을 유지하고 해당 원천만 정리한다.
CREATE OR REPLACE FUNCTION purge_unlinked_migration() RETURNS trigger LANGUAGE plpgsql SET search_path=central_account,pg_catalog AS $$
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

CREATE OR REPLACE FUNCTION accept_guidance(p_tenant text,p_org text,p_migration text,p_end bigint,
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
