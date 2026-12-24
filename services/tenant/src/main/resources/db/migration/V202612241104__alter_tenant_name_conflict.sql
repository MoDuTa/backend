-- F-TNT-15 E3 · D-TNT-48. 관할 검증과 공통 중복 기록 뒤 호출한다. 철거 완료도 같은 지자체 행을 잠근다.
CREATE FUNCTION apply_name_conflict(p_tenant_id varchar, p_info_no bigint, p_event_id uuid)
RETURNS text LANGUAGE plpgsql SET search_path=central_tenant,pg_catalog AS $$
DECLARE current_no bigint; action_code text;
BEGIN
  SELECT info_change_no INTO current_no FROM tenant WHERE tenant_id=p_tenant_id FOR UPDATE;
  IF NOT FOUND OR current_no IS DISTINCT FROM p_info_no OR EXISTS (
    SELECT FROM infrastructure_job WHERE tenant_id=p_tenant_id AND job_type='TEARDOWN' AND status='COMPLETED'
  ) THEN RETURN 'IGNORE'; END IF;

  IF NOT EXISTS (SELECT FROM processed_event WHERE event_id=p_event_id AND event_type='EV-STN-03') THEN
    RAISE EXCEPTION 'EV-STN-03 processing record required' USING ERRCODE='23514';
  END IF;

  IF EXISTS (SELECT FROM operation_history WHERE tenant_id=p_tenant_id
      AND info_change_no=current_no AND operation_type='CORRECT') THEN
    action_code := 'NAME_ALERT';
  ELSE
    UPDATE tenant SET info_change_no=current_no+1 WHERE tenant_id=p_tenant_id
      RETURNING info_change_no INTO current_no;
    action_code := 'CORRECT';
  END IF;
  INSERT INTO operation_history(tenant_id,operation_type,actor_role,info_change_no,reason)
    VALUES (p_tenant_id,action_code,'SYSTEM',current_no,'EV-STN-03 ' || p_event_id)
    ON CONFLICT (tenant_id,info_change_no,operation_type) WHERE operation_type IN ('CORRECT','NAME_ALERT') DO NOTHING;
  IF NOT FOUND THEN
    IF action_code='CORRECT' THEN RAISE EXCEPTION 'correction number reused' USING ERRCODE='23514'; END IF;
    RETURN 'IGNORE';
  END IF;
  RETURN action_code;
END;
$$;
COMMENT ON FUNCTION apply_name_conflict(varchar,bigint,uuid) IS 'D-TNT-48 · 공통 처리기의 EV-STN-03 기록과 정정·재발 이력, 아웃박스를 한 트랜잭션에서 처리';

-- 기존 직접 호출은 처리 기록을 직접 남긴다. 중복 기록과 지자체 잠금 순서는 공통 처리기와 같다.
CREATE OR REPLACE FUNCTION record_name_conflict(p_tenant_id varchar, p_info_no bigint, p_event_id uuid)
RETURNS text LANGUAGE plpgsql SET search_path=central_tenant,pg_catalog AS $$
BEGIN
  INSERT INTO processed_event(event_id,event_type,processed_at)
    SELECT p_event_id,'EV-STN-03',now() FROM tenant
    WHERE tenant_id=p_tenant_id AND info_change_no=p_info_no
      AND NOT EXISTS (SELECT FROM infrastructure_job WHERE tenant_id=p_tenant_id AND job_type='TEARDOWN' AND status='COMPLETED')
    ON CONFLICT (event_id) DO NOTHING;
  IF NOT FOUND THEN RETURN 'IGNORE'; END IF;
  RETURN apply_name_conflict(p_tenant_id,p_info_no,p_event_id);
END;
$$;
COMMENT ON FUNCTION record_name_conflict(varchar,bigint,uuid) IS 'CORRECT → EV-TNT-03, NAME_ALERT → EV-COM-01, IGNORE → 발행 없음';
