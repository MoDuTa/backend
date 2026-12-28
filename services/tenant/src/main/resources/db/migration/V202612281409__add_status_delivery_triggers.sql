-- F-TNT-20 지역 대여 사본 저장 확인. 운영 재전송도 sent_at을 비우므로 성공 시점에 기록한다.
CREATE FUNCTION record_first_status_send() RETURNS trigger LANGUAGE plpgsql SET search_path=central_tenant,pg_catalog AS $$
BEGIN
  UPDATE status_delivery_ack SET first_sent_at=NEW.sent_at
    WHERE tenant_id=NEW.tenant_id AND event_id=NEW.event_id AND first_sent_at IS NULL;
  RETURN NEW;
END;
$$;
CREATE TRIGGER trg_first_status_send AFTER UPDATE OF sent_at ON outbox_event FOR EACH ROW
  WHEN (NEW.event_type='EV-TNT-02' AND NEW.status='SENT' AND NEW.sent_at IS NOT NULL)
  EXECUTE FUNCTION record_first_status_send();

-- 공통 보관 기한이 지나도 같은 이벤트 번호와 본문으로 다시 보낼 수 있어야 한다.
CREATE FUNCTION retain_unconfirmed_status() RETURNS trigger LANGUAGE plpgsql SET search_path=central_tenant,pg_catalog AS $$
BEGIN
  IF EXISTS (SELECT 1 FROM status_delivery_ack
             WHERE tenant_id=OLD.tenant_id AND event_id=OLD.event_id AND ack_at IS NULL)
  THEN RETURN NULL; END IF;
  RETURN OLD;
END;
$$;
CREATE TRIGGER trg_retain_unconfirmed_status BEFORE DELETE ON outbox_event FOR EACH ROW
  WHEN (OLD.event_type='EV-TNT-02' AND OLD.status='SENT')
  EXECUTE FUNCTION retain_unconfirmed_status();

-- 적용 전에 이미 발행한 건은 남아 있는 성공 시각만 사용한다.
UPDATE status_delivery_ack a SET first_sent_at=o.sent_at
FROM outbox_event o
WHERE a.tenant_id=o.tenant_id AND a.event_id=o.event_id AND a.first_sent_at IS NULL
  AND o.event_type='EV-TNT-02' AND o.status='SENT' AND o.sent_at IS NOT NULL;

COMMENT ON COLUMN status_delivery_ack.first_sent_at IS 'EV-TNT-02 최초 발행 성공 시각 · 운영 재전송 시에도 유지';
COMMENT ON COLUMN status_delivery_ack.event_id IS '최초 발행 이벤트 · 저장 회신까지 원본 보존';
