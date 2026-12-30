-- F-TNT-19 운영 중지·종료 예정 적용 · D-TNT-59
CREATE TABLE deployment_cancel_request (
  request_event_id uuid NOT NULL CONSTRAINT pk_deployment_cancel_request PRIMARY KEY,
  job_id varchar(40) NOT NULL REFERENCES infrastructure_job (job_id) ON DELETE RESTRICT,
  requested_at timestamptz NOT NULL,
  result varchar(32),
  failure_reason text,
  checked_at timestamptz,
  CONSTRAINT ck_cancel_outcome CHECK (
    (result IS NULL AND failure_reason IS NULL AND checked_at IS NULL)
    OR (result IS NOT NULL AND result IN ('CANCELLED','ALREADY_COMPLETED','ALREADY_FAILED','CANCEL_FAILED')
        AND checked_at IS NOT NULL))
);
CREATE INDEX ix_cancel_job ON deployment_cancel_request (job_id,requested_at);
COMMENT ON TABLE deployment_cancel_request IS '배포 중단 요청과 최초 결과 · F-TNT-19 운영 중지·종료 예정 적용 · D-TNT-59';
COMMENT ON COLUMN deployment_cancel_request.request_event_id IS 'EV-TNT-07의 eventId';
COMMENT ON COLUMN deployment_cancel_request.job_id IS '대상 배포 작업';
COMMENT ON COLUMN deployment_cancel_request.requested_at IS '해당 중단 요청 시각';
COMMENT ON COLUMN deployment_cancel_request.result IS '최초 중단 결과';
COMMENT ON COLUMN deployment_cancel_request.failure_reason IS '최초 중단 결과의 사유';
COMMENT ON COLUMN deployment_cancel_request.checked_at IS '최초 결과 확인 시각';

-- guard_infra_record 중 중단 요청에 해당하는 검사만 적용한다.
CREATE FUNCTION guard_infra_record() RETURNS trigger LANGUAGE plpgsql
SET search_path=central_tenant,pg_catalog AS $$
BEGIN
    IF TG_OP='UPDATE' AND (OLD.result IS NOT NULL OR
        (NEW.request_event_id,NEW.job_id,NEW.requested_at) IS DISTINCT FROM
        (OLD.request_event_id,OLD.job_id,OLD.requested_at))
    THEN RAISE EXCEPTION 'immutable cancellation' USING ERRCODE='23514'; END IF;
    IF NOT EXISTS (SELECT FROM infrastructure_job WHERE job_id=NEW.job_id AND job_type='DEPLOY')
    THEN RAISE EXCEPTION 'expected deployment' USING ERRCODE='23514'; END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER trg_guard_cancel BEFORE INSERT OR UPDATE ON deployment_cancel_request
  FOR EACH ROW EXECUTE FUNCTION guard_infra_record();
