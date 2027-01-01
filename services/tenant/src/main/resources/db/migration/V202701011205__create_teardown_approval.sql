CREATE TABLE teardown_approval (
  approval_id bigint GENERATED ALWAYS AS IDENTITY NOT NULL CONSTRAINT pk_teardown_approval PRIMARY KEY,
  job_id varchar(40) NOT NULL REFERENCES infrastructure_job (job_id) ON DELETE RESTRICT,
  gateway_check_id bigint NOT NULL REFERENCES gateway_evidence (gateway_check_id) ON DELETE RESTRICT,
  approved_at timestamptz NOT NULL,
  CONSTRAINT uq_teardown_approval_evidence UNIQUE (gateway_check_id)
);
CREATE INDEX ix_teardown_approval_latest ON teardown_approval (job_id,approval_id DESC);
-- 발급한 번호는 다시 사용하지 않는다. 동일 종료 건의 재승인은 같은 작업 안에서만 한다.
CREATE UNIQUE INDEX uq_teardown_once ON infrastructure_job (tenant_id) WHERE job_type='TEARDOWN';
COMMENT ON TABLE teardown_approval IS '철거 승인 이력 · F-TNT-12 정리 확인 · D-TNT-60';
COMMENT ON COLUMN teardown_approval.approval_id IS '승인 순번';
COMMENT ON COLUMN teardown_approval.job_id IS '동일 종료 건의 철거 작업';
COMMENT ON COLUMN teardown_approval.gateway_check_id IS '승인한 검증 증빙';
COMMENT ON COLUMN teardown_approval.approved_at IS 'Tenant 승인 시각';

CREATE FUNCTION guard_teardown_approval() RETURNS trigger LANGUAGE plpgsql
SET search_path=central_tenant,pg_catalog AS $$
BEGIN
  IF TG_OP='UPDATE' OR NOT EXISTS (
    SELECT FROM infrastructure_job j JOIN tenant t USING (tenant_id)
    JOIN status_history h ON h.tenant_id=t.tenant_id AND h.applied_no=t.applied_status_change_no
    JOIN gateway_evidence e ON e.history_id=h.history_id
    WHERE j.job_id=NEW.job_id AND j.job_type='TEARDOWN' AND j.status='WAITING'
      AND t.operation_status='ENDED' AND h.operation_status='ENDED' AND t.cleanup_completed_at IS NOT NULL
      AND e.gateway_check_id=NEW.gateway_check_id AND e.verified_at IS NOT NULL AND e.invalidated_at IS NULL
      AND EXISTS (SELECT FROM decommission_check_history c WHERE c.tenant_id=t.tenant_id
        AND c.job_id=j.job_id AND c.check_type='FINAL' AND c.status='PASS' AND c.evidence_ref=e.evidence_id)
    FOR SHARE OF j,t,e)
  THEN RAISE EXCEPTION 'expected current teardown and valid evidence' USING ERRCODE='23514'; END IF;
  RETURN NEW;
END;
$$;
CREATE TRIGGER trg_guard_approval BEFORE INSERT OR UPDATE ON teardown_approval
  FOR EACH ROW EXECUTE FUNCTION guard_teardown_approval();

-- 결과가 올 때까지 같은 eventId와 요청 시각을 보존한다.
CREATE UNIQUE INDEX uq_teardown_resend ON outbox_event (tenant_id,(payload->>'jobId'))
  WHERE event_type='EV-TNT-08';
CREATE FUNCTION retain_teardown_resend() RETURNS trigger LANGUAGE plpgsql
SET search_path=central_tenant,pg_catalog AS $$
BEGIN
  IF EXISTS (SELECT FROM infrastructure_job WHERE tenant_id=OLD.tenant_id
      AND job_id=OLD.payload->>'jobId' AND job_type='TEARDOWN' AND status='WAITING')
  THEN RETURN NULL; END IF;
  RETURN OLD;
END;
$$;
CREATE TRIGGER trg_retain_teardown_resend BEFORE DELETE ON outbox_event FOR EACH ROW
  WHEN (OLD.event_type='EV-TNT-08' AND OLD.status='SENT')
  EXECUTE FUNCTION retain_teardown_resend();
