SET LOCAL lock_timeout = '5s';

-- F-ACC-29 P5. 최초 판 근거를 확인한 원천만 종전 첫 로그인 뒤에도 재대조한다.
CREATE OR REPLACE FUNCTION late_retention_decision(p_tenant text,p_source text,p_final text,p_previous text,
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
