SET LOCAL lock_timeout = '5s';

CREATE OR REPLACE FUNCTION migration_handover_result(p_tenant text, p_migration text, p_request text)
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
