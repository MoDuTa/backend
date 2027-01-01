-- F-TNT-12 정리 확인 · D-TNT-60. 기존 대조 이력은 승인 가능한 검증 결과로 승격하지 않는다.
CREATE FUNCTION valid_gateway_result(r jsonb, verification_type varchar) RETURNS boolean
LANGUAGE sql IMMUTABLE STRICT AS $$
  SELECT jsonb_typeof(r) = 'object'
    AND jsonb_typeof(r->'podUid') = 'string' AND r->>'podUid' ~ '^[^[:space:]]+$'
    AND jsonb_typeof(r->'configVersion') = 'string' AND r->>'configVersion' ~ '^[^[:space:]]+$'
    AND jsonb_typeof(r->'checkedAt') = 'string' AND btrim(r->>'checkedAt') <> ''
    AND (r - ARRAY['podUid','configVersion','checkedAt']::text[]) = (
      '{"regionalDetailStatus":410,"regionalForwardCount":0,"otherTenantsPassed":true,"centralRouteVerified":true}'::jsonb
      || CASE
        WHEN verification_type = 'WITH_HISTORY'
          THEN '{"centralDetailStatus":200,"centralResponseCode":null}'::jsonb
        WHEN verification_type IN ('ZERO_HISTORY','WITHDRAWN_ONLY','EXPIRED_ONLY')
          THEN '{"centralDetailStatus":404,"centralResponseCode":"RNT_RIDE_NOT_FOUND"}'::jsonb
        WHEN verification_type = 'NEVER_DEPLOYED'
          THEN '{"centralDetailStatus":409,"centralResponseCode":"RNT_DETAIL_NOT_SWITCHED"}'::jsonb
      END)
$$;

CREATE TABLE gateway_evidence (
  gateway_check_id bigint GENERATED ALWAYS AS IDENTITY CONSTRAINT pk_gateway_evidence PRIMARY KEY,
  history_id bigint NOT NULL REFERENCES status_history(history_id) ON DELETE RESTRICT,
  verification_type varchar(32),
  verify_round bigint,
  observation_id text,
  deployment_evidence_id text,
  evidence_id text NOT NULL,
  gateway_results jsonb,
  verified_at timestamptz,
  invalidation_reason varchar(32),
  invalidated_at timestamptz,
  CONSTRAINT uq_gateway_evidence UNIQUE (history_id, evidence_id),
  CONSTRAINT ck_gateway_scope CHECK (
    evidence_id ~ '[^[:space:]]'
    AND (verify_round IS NULL OR verify_round BETWEEN 1 AND 9007199254740991)
    AND (verify_round IS NULL) = (verification_type IS NOT DISTINCT FROM 'NEVER_DEPLOYED')
    AND CASE WHEN verified_at IS NULL THEN
      observation_id IS NULL AND deployment_evidence_id IS NULL
      AND (verification_type IS NULL OR verification_type = 'NEVER_DEPLOYED')
    ELSE
      verification_type IS NOT NULL AND observation_id IS NOT NULL AND observation_id ~ '[^[:space:]]'
      AND (verification_type = 'NEVER_DEPLOYED') = (deployment_evidence_id IS NOT NULL)
      AND (deployment_evidence_id IS NULL OR deployment_evidence_id ~ '[^[:space:]]')
    END),
  CONSTRAINT ck_gateway_invalidation CHECK (
    (invalidated_at IS NULL) = (invalidation_reason IS NULL)
    AND (invalidation_reason IS NULL OR invalidation_reason IN
      ('CONFIG_CHANGED','POD_REPLACED','ROLLBACK','HISTORY_ACCESS_CHANGED'))),
  CONSTRAINT ck_gateway_results CHECK (
    (verified_at IS NOT NULL OR invalidated_at IS NOT NULL)
    AND (verified_at IS NULL) = (gateway_results IS NULL)
    AND (gateway_results IS NULL OR (
      jsonb_typeof(gateway_results) = 'array' AND jsonb_array_length(gateway_results) = 2
      AND valid_gateway_result(gateway_results->0, verification_type) IS TRUE
      AND valid_gateway_result(gateway_results->1, verification_type) IS TRUE
      AND gateway_results #>> '{0,podUid}' <> gateway_results #>> '{1,podUid}'
      AND gateway_results #>> '{0,configVersion}' = gateway_results #>> '{1,configVersion}')))
);
COMMENT ON TABLE gateway_evidence IS 'Gateway 검증과 무효화 · F-TNT-12 정리 확인 · D-TNT-60';
COMMENT ON COLUMN gateway_evidence.gateway_check_id IS '증빙 행 번호';
COMMENT ON COLUMN gateway_evidence.history_id IS '실제 종료 적용 이력';
COMMENT ON COLUMN gateway_evidence.verification_type IS '검증 유형, 실제 차수의 무효화 선도착 시 미상';
COMMENT ON COLUMN gateway_evidence.verify_round IS '중앙 인수 검증 차수, NEVER_DEPLOYED만 NULL';
COMMENT ON COLUMN gateway_evidence.observation_id IS '독립 관측 참조, 완료 시 필수';
COMMENT ON COLUMN gateway_evidence.deployment_evidence_id IS '미배포 증빙 참조, 미배포 완료 증빙에만 필수';
COMMENT ON COLUMN gateway_evidence.evidence_id IS '인프라 증빙 번호';
COMMENT ON COLUMN gateway_evidence.gateway_results IS '두 Pod별 지역 차단·유형별 중앙 응답·타 지역 검증';
COMMENT ON COLUMN gateway_evidence.verified_at IS '인프라 최종 확인 시각';
COMMENT ON COLUMN gateway_evidence.invalidation_reason IS '증빙 무효화 사유, HISTORY_ACCESS_CHANGED 포함';
COMMENT ON COLUMN gateway_evidence.invalidated_at IS '증빙 무효화 시각';

-- 배포 중단 검사와 분리해 기존 trg_guard_cancel의 동작을 유지한다.
CREATE FUNCTION guard_gateway_evidence() RETURNS trigger LANGUAGE plpgsql
SET search_path=central_tenant,pg_catalog AS $$
BEGIN
  IF TG_OP='UPDATE' AND (OLD.invalidated_at IS NOT NULL OR NEW.invalidated_at IS NULL OR
    (to_jsonb(NEW) - 'invalidated_at' - 'invalidation_reason')
    IS DISTINCT FROM (to_jsonb(OLD) - 'invalidated_at' - 'invalidation_reason'))
  THEN RAISE EXCEPTION 'immutable evidence' USING ERRCODE='23514'; END IF;
  IF NOT EXISTS (SELECT FROM status_history WHERE history_id=NEW.history_id AND operation_status='ENDED')
  THEN RAISE EXCEPTION 'expected termination' USING ERRCODE='23514'; END IF;
  RETURN NEW;
END;
$$;
CREATE TRIGGER trg_guard_evidence BEFORE INSERT OR UPDATE ON gateway_evidence
  FOR EACH ROW EXECUTE FUNCTION guard_gateway_evidence();
