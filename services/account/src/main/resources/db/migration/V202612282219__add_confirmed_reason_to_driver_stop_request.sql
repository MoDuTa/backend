SET LOCAL lock_timeout = '5s';
-- D-ACC-88 이전 판에서 확정한 요청은 현장 승인이다. 기존 행은 처음 갱신할 때 채운다.
ALTER TABLE driver_stop_request ADD COLUMN confirmed_reason varchar(32),
  ADD CONSTRAINT ck_driver_stop_request_confirmed_reason CHECK (confirmed_reason IS NULL OR (status='CONFIRMED' AND confirmed_reason IN ('ADMIN','TERMINATED')));
COMMENT ON COLUMN driver_stop_request.confirmed_reason IS '중지 확정 당시 사유. 현장 승인 ADMIN, 운영 종료로 먼저 확정하면 TERMINATED';
CREATE FUNCTION preserve_stop_reason() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF TG_OP='UPDATE' AND OLD.status='CONFIRMED' THEN
   IF NEW.status<>'CONFIRMED' OR (OLD.confirmed_reason IS NOT NULL AND NEW.confirmed_reason IS DISTINCT FROM OLD.confirmed_reason)
   THEN RAISE EXCEPTION 'immutable confirmed stop' USING ERRCODE='23514'; END IF;
 END IF;
 IF NEW.status='CONFIRMED' AND NEW.confirmed_reason IS NULL THEN NEW.confirmed_reason:='ADMIN'; END IF;
 RETURN NEW;
END;
$$;
CREATE TRIGGER trg_confirmed_reason BEFORE INSERT OR UPDATE ON driver_stop_request FOR EACH ROW EXECUTE FUNCTION preserve_stop_reason();
