-- F-TNT-12 정리 확인 · D-TNT-49. WAITING과 NONE도 인수 증빙으로 인정하되 등록·이관 성공으로 세지 않는다.
CREATE OR REPLACE FUNCTION account_proof_matches(regional jsonb,central jsonb) RETURNS boolean
LANGUAGE plpgsql SET search_path=central_tenant,pg_catalog AS $$
DECLARE n bigint;
BEGIN
 IF (jsonb_typeof(regional->'items')='array' AND jsonb_typeof(central->'items')='array'
   AND jsonb_typeof(regional->'legacyOrgId')='string' AND btrim(regional->>'legacyOrgId')<>''
   AND jsonb_typeof(regional->'migrationRef')='string' AND btrim(regional->>'migrationRef')<>''
   AND regional->'legacyOrgId'=central->'legacyOrgId' AND regional->'migrationRef'=central->'migrationRef'
   AND jsonb_typeof(regional->'totalCount')='string' AND regional->'totalCount'=central->'totalCount') IS NOT TRUE
 THEN RETURN false; END IF;
 n:=jsonb_array_length(regional->'items');
 IF n::text<>regional->>'totalCount' OR n<>jsonb_array_length(central->'items')
   OR n<>(SELECT count(DISTINCT x->>'accountRequestId') FROM jsonb_array_elements(regional->'items') x)
   OR n<>(SELECT count(DISTINCT x->>'accountRequestId') FROM jsonb_array_elements(central->'items') x)
 THEN RETURN false; END IF;
 RETURN NOT EXISTS (
   SELECT FROM jsonb_array_elements(regional->'items') l
   LEFT JOIN jsonb_array_elements(central->'items') c ON c->'accountRequestId'=l->'accountRequestId'
   WHERE (jsonb_typeof(l->'accountRequestId')='string' AND btrim(l->>'accountRequestId')<>''
     AND c->'isTakenOver'='true'::jsonb AND jsonb_typeof(c->'handoverRef')='string'
     AND btrim(c->>'handoverRef')<>'' AND l->'handoverRef'=c->'handoverRef'
     AND c->>'storedResult' IN ('WAITING','CREATED','LINKED','HELD','REJECTED','CLOSED','NONE')
     AND isfinite((l->>'receivedAt')::timestamptz) AND isfinite((l->>'lookupVerifiedAt')::timestamptz)
     AND (l->>'receivedAt')::timestamptz=(c->>'receivedAt')::timestamptz
     AND (l->>'lookupVerifiedAt')::timestamptz>=(l->>'receivedAt')::timestamptz) IS NOT TRUE);
EXCEPTION WHEN data_exception THEN RETURN false;
END $$;
