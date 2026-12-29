-- F-ACC-30 이관 회원 첫 로그인. 보관 기간이 없는 종전 건은 대조·완료·부분 보류에서 제외한다.

SET LOCAL lock_timeout = '5s';

COMMENT ON COLUMN migration_source.retention_years IS '원천 회원별 보관 연수(1 또는 3). 미수신은 NULL, 연결·만료 판정과 첫 로그인 대조·완료 통지에서 제외';

CREATE OR REPLACE FUNCTION first_login_key_versions(p_account_id varchar, p_latest_name bigint, p_latest_birth_date bigint)
RETURNS TABLE(identity_key_version bigint, birth_date_key_version bigint)
LANGUAGE plpgsql STABLE SET search_path=central_account,pg_catalog AS $$
BEGIN
  RETURN QUERY
    SELECT coalesce(max(m.identity_key_version),p_latest_name),
           coalesce(max(m.birth_date_key_version),p_latest_birth_date)
    FROM migration_request r
    JOIN migration_source s ON s.tenant_id=r.tenant_id AND s.source_id=r.source_id AND s.retention_years IS NOT NULL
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
   SELECT FROM migration_request r
   JOIN migration_source s ON s.tenant_id=r.tenant_id AND s.source_id=r.source_id AND s.retention_years IS NOT NULL
   LEFT JOIN LATERAL registration_match(r) m ON true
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
