SET LOCAL lock_timeout = '5s';

-- F-ACC-23 P1. 미연결 종료 건과 원 등록을 가리키기만 하는 중복 번호는 연결 근거가 아니다.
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
 INSERT INTO guidance_member(tenant_id,migration_id,request_id)
 -- 운영 종료 때 닫은 첫 로그인 전 계정의 건(TENANT_ENDED)은 계정을 파기한 뒤에도 연결이 확인된 번호로 인정한다(D-ACC-73).
 SELECT r.tenant_id,r.migration_id,r.request_id FROM migration_request r LEFT JOIN account a USING(account_id)
 WHERE r.tenant_id=p_tenant AND r.migration_id=p_migration AND r.request_id=ANY(p_ids)
   AND (r.original_request_id IS NULL OR r.previous_request_id IS NOT NULL)
   AND ((r.status='REGISTERED' AND a.status<>'WITHDRAWN'
         AND (a.status<>'FIRST_LOGIN' OR NOT EXISTS (
           SELECT FROM migration_source src JOIN tenant_followup f USING(tenant_id)
           WHERE src.tenant_id=r.tenant_id AND src.source_id=r.source_id
             AND clock_timestamp()>=migration_deadline(f.service_opened_at,src.retention_years))))
     OR (r.status='CLOSED' AND r.close_reason='TENANT_ENDED' AND r.final_result IN ('CREATED','LINKED')));
 GET DIAGNOSTICS matched=ROW_COUNT;
 UPDATE migration_scope SET end_applied_no=p_end,list_version=p_version,total_count=p_count,
   list_hash=fingerprint,list_status=CASE WHEN matched=p_count THEN 'VERIFIED' ELSE 'PENDING' END,
   verified_at=CASE WHEN matched=p_count THEN clock_timestamp() END
 WHERE tenant_id=p_tenant AND migration_id=p_migration RETURNING * INTO s;
 RETURN s.list_status;
END $$;

COMMENT ON COLUMN guidance_member.request_id IS '본인 연결을 확인한 계정 요청 번호. 운영 종료로 닫힌 건은 CREATED·LINKED 이력이 있을 때만 인정';
