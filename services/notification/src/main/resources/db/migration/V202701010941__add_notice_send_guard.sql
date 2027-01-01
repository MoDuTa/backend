SET LOCAL lock_timeout = '5s';

COMMENT ON COLUMN notice.audience IS '게시 당시 범위·중요 공지 발송 기한';

-- F-NTF-05 A2 · R-NTF-06. 공지 삭제와 개인 알림 저장·전송 시작을 같은 공지 행에서 직렬화한다.
CREATE FUNCTION guard_notice_send() RETURNS trigger LANGUAGE plpgsql SET search_path=central_notification,pg_catalog AS $$
DECLARE nid varchar(40);
BEGIN
  IF TG_TABLE_NAME='send_request' THEN
    nid := NEW.notice_id;
    IF TG_OP='UPDATE' AND OLD.notice_id IS DISTINCT FROM nid THEN
      RAISE EXCEPTION 'immutable notice reference' USING ERRCODE='23514';
    END IF;
  ELSIF TG_TABLE_NAME='delivery_attempt' THEN
    SELECT r.notice_id INTO nid FROM delivery d JOIN send_request r USING(request_id)
      WHERE d.delivery_id=NEW.delivery_id AND d.tenant_id IS NOT DISTINCT FROM NEW.tenant_id;
  ELSE
    SELECT notice_id INTO nid FROM send_request
      WHERE request_id=NEW.request_id AND tenant_id IS NOT DISTINCT FROM NEW.tenant_id;
  END IF;
  IF nid IS NULL THEN RETURN NEW; END IF;

  -- 전달 행을 먼저 잡은 재시도는 삭제가 그 행을 기다리는 동안 공지 잠금을 기다리지 않는다.
  IF TG_OP='UPDATE' THEN
    PERFORM 1 FROM notice WHERE notice_id=nid AND status='POSTED' FOR SHARE NOWAIT;
  ELSE
    PERFORM 1 FROM notice WHERE notice_id=nid AND status='POSTED' FOR SHARE;
  END IF;
  IF NOT FOUND THEN RAISE EXCEPTION 'notice removed' USING ERRCODE='23514'; END IF;
  RETURN NEW;
END;
$$;
CREATE TRIGGER trg_notice_request BEFORE INSERT OR UPDATE OF notice_id ON send_request
  FOR EACH ROW EXECUTE FUNCTION guard_notice_send();
CREATE TRIGGER trg_notice_inbox BEFORE INSERT ON inbox_item
  FOR EACH ROW EXECUTE FUNCTION guard_notice_send();
CREATE TRIGGER trg_notice_delivery BEFORE INSERT ON delivery
  FOR EACH ROW WHEN (NEW.status IN ('PENDING','TEMP_FAILED','ACCEPTED','UNKNOWN'))
  EXECUTE FUNCTION guard_notice_send();
-- 삭제 전 시작한 전송의 접수 결과(UNKNOWN → ACCEPTED)는 기록할 수 있다.
CREATE TRIGGER trg_notice_retry BEFORE UPDATE ON delivery
  FOR EACH ROW WHEN (NEW.status IN ('PENDING','TEMP_FAILED') OR
    (OLD.status IN ('PENDING','TEMP_FAILED','SKIPPED') AND NEW.status IN ('UNKNOWN','ACCEPTED')))
  EXECUTE FUNCTION guard_notice_send();
CREATE TRIGGER trg_active_notice_attempt BEFORE INSERT ON delivery_attempt
  FOR EACH ROW WHEN (NEW.result<>'SKIPPED') EXECUTE FUNCTION guard_notice_send();
