-- F-ACC-25 배송기사 계정 중지 결과 재확인 E1. ROOT 경보 봉투에도 원 요청의 지자체 번호를 기록한다.
CREATE OR REPLACE FUNCTION handoff_driver_stop(stop varchar,ev uuid,route varchar,body jsonb,chk varchar)
RETURNS boolean LANGUAGE plpgsql SET search_path=central_account,pg_catalog AS $$
DECLARE at_time timestamptz; tn varchar;
BEGIN
 SELECT tenant_id INTO tn FROM driver_stop_request WHERE stop_id=stop AND status='PENDING' AND manual_at IS NULL FOR UPDATE;
 IF NOT FOUND THEN RETURN false; END IF;
 at_time:=clock_timestamp();
 INSERT INTO outbox_event(event_id,event_type,schema_version,topic,message_key,tenant_id,payload,occurred_at,status,attempt_count,next_attempt_at)
 VALUES(ev,'EV-COM-01',1,route,stop,tn,body,at_time,'PENDING',0,at_time);
 UPDATE driver_stop_request SET manual_at=at_time,alert_event_id=ev,next_check_at=NULL,claim_id=NULL,claim_until=NULL WHERE stop_id=stop;
 INSERT INTO manual_check(manual_check_id,kind,stop_id,tenant_id,opened_at) VALUES(chk,'DRIVER_STOP_UNRESOLVED',stop,tn,at_time);
 RETURN true;
END;
$$;
