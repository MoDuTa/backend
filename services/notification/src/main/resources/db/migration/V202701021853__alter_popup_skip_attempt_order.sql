SET LOCAL lock_timeout = '5s';

-- F-NTF-03 알림 저장 및 전송 4단계·E3. 생략으로 갱신해 잠근 전달에만 사용한다.
-- VOLATILE 함수 안에서 별도 문장으로 읽어 잠금 대기 중 커밋된 시도까지 포함한다.
CREATE FUNCTION next_popup_attempt_no(did varchar) RETURNS integer
LANGUAGE sql VOLATILE SET search_path=central_notification,pg_catalog AS $$
  SELECT coalesce(max(attempt_no),0)+1 FROM delivery_attempt WHERE delivery_id=did;
$$;

CREATE OR REPLACE FUNCTION guard_assignment() RETURNS trigger LANGUAGE plpgsql SET search_path=central_notification,pg_catalog AS $$
BEGIN
 IF NEW.task_id<>OLD.task_id OR NEW.assignment_no<OLD.assignment_no OR
    (NEW.assignment_no=OLD.assignment_no AND NOT (OLD.is_pending AND NOT NEW.is_pending
        AND OLD.tenant_id IS NOT DISTINCT FROM NEW.tenant_id AND NEW.operator_id IS NOT NULL))
 THEN RAISE EXCEPTION 'stale or repeated assignment' USING ERRCODE='23514'; END IF;
 IF NEW.assignment_no>OLD.assignment_no THEN
    WITH skipped AS (
      UPDATE delivery d SET status='SKIPPED',next_attempt_at=NULL FROM send_request r
      WHERE d.request_id=r.request_id AND r.business_ref=OLD.task_id AND r.target_type='WEB_OPERATOR'
        AND r.assignment_no<NEW.assignment_no AND d.channel='POPUP' AND d.status IN ('PENDING','TEMP_FAILED')
      RETURNING d.delivery_id,d.tenant_id
    )
    INSERT INTO delivery_attempt(delivery_id,attempt_no,tenant_id,attempted_at,finished_at,result,reason)
    SELECT s.delivery_id,next_popup_attempt_no(s.delivery_id),
           s.tenant_id,statement_timestamp(),clock_timestamp(),'SKIPPED','ASSIGNMENT_CHANGED'
    FROM skipped s;
    UPDATE inbox_item i SET marked_at=clock_timestamp(),
     mark_reason=CASE WHEN NEW.operator_id IS NULL THEN 'RELEASED' ELSE 'REASSIGNED' END
     FROM send_request r WHERE i.request_id=r.request_id AND r.business_ref=OLD.task_id
       AND r.target_type='WEB_OPERATOR' AND r.assignment_no<NEW.assignment_no AND i.marked_at IS NULL;
 END IF;
 RETURN NEW;
END;
$$;

CREATE OR REPLACE FUNCTION cancel_popups() RETURNS trigger LANGUAGE plpgsql SET search_path=central_notification,pg_catalog AS $$
BEGIN
 IF TG_TABLE_NAME='web_preference' THEN
   IF NEW.is_popup_enabled THEN RETURN NEW; END IF;
 ELSE
   IF NEW.status='ACTIVE' AND (TG_OP='INSERT' OR NEW.state_version=OLD.state_version) THEN RETURN NEW; END IF;
 END IF;
 WITH skipped AS (
   UPDATE delivery SET status='SKIPPED',next_attempt_at=NULL
   WHERE channel='POPUP' AND recipient_id=NEW.account_id AND status IN ('PENDING','TEMP_FAILED')
   RETURNING delivery_id,tenant_id
 )
 INSERT INTO delivery_attempt(delivery_id,attempt_no,tenant_id,attempted_at,finished_at,result,reason)
 SELECT s.delivery_id,next_popup_attempt_no(s.delivery_id),
        s.tenant_id,statement_timestamp(),clock_timestamp(),'SKIPPED',
        CASE WHEN TG_TABLE_NAME='web_preference' THEN 'POPUP_OFF' ELSE 'VERSION_MISMATCH' END
 FROM skipped s;
 RETURN NEW;
END;
$$;
