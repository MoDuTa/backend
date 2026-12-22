-- F-ACC-29 이관 회원 일괄 등록, F-ACC-30 이관 회원 첫 로그인. D-ACC-70·78·79.
SET LOCAL lock_timeout = '5s';

ALTER TABLE migration_request
  ADD COLUMN first_login_completed_at timestamptz,
  DROP CONSTRAINT ck_migration_request_close_reason,
  DROP CONSTRAINT ck_migration_request_first_login,
  ADD CONSTRAINT ck_migration_request_close_reason CHECK (close_reason IN ('REFUSED', 'REVOKED', 'LEGACY_LEFT', 'POST_OPEN_REVOKED', 'TENANT_ENDED') AND (close_reason IS NULL OR status='CLOSED')),
  ADD CONSTRAINT ck_migration_request_first_login CHECK ((first_login_event_id IS NULL OR final_result IS NOT NULL) AND (first_login_completed_at IS NULL OR first_login_event_id IS NOT NULL));
COMMENT ON COLUMN migration_request.close_reason IS 'API-ACC-93 종료 요청의 사유(REFUSED·REVOKED·LEGACY_LEFT·POST_OPEN_REVOKED), 또는 지자체 운영 종료 때 첫 로그인 전 계정의 건을 닫은 표시(TENANT_ENDED, D-ACC-73). 그 밖의 종료(탈퇴 확정·보관 만료)는 NULL';
COMMENT ON COLUMN migration_request.first_login_completed_at IS 'EV-ACC-12의 최초 completedAt. 정상 전환 또는 이관 건 넘겨받기 확정 시각. 대기 중이거나 처음부터 정상 계정에 연결한 건은 NULL(D-ACC-78)';

-- D-ACC-78·79. 호출부도 계정 → 원천 → 요청 순으로 잠가 첫 로그인과 철회를 직렬화한다.
CREATE FUNCTION guard_migration_login() RETURNS trigger LANGUAGE plpgsql SET search_path=central_account,pg_catalog AS $$
BEGIN
 IF TG_OP='UPDATE' AND OLD.status='CLOSED' THEN
   IF NEW.first_login_event_id IS NOT NULL AND
      (NEW.first_login_event_id,NEW.first_login_completed_at) IS DISTINCT FROM
      (OLD.first_login_event_id,OLD.first_login_completed_at)
   THEN RAISE EXCEPTION 'closed migration' USING ERRCODE='23514'; END IF;
   RETURN NEW;
 END IF;
 IF TG_OP='UPDATE' AND OLD.first_login_event_id IS NOT NULL AND
    (NEW.first_login_event_id,NEW.first_login_completed_at) IS DISTINCT FROM
    (OLD.first_login_event_id,OLD.first_login_completed_at)
 THEN RAISE EXCEPTION 'immutable first login' USING ERRCODE='23514'; END IF;
 IF NEW.first_login_event_id IS NOT NULL AND (TG_OP='INSERT' OR OLD.first_login_event_id IS NULL) THEN
   -- 기존 통지의 시각을 추정하지 않는다. 새 통지에는 두 값을 함께 기록한다.
   IF NEW.first_login_completed_at IS NULL THEN
     RAISE EXCEPTION 'missing first login completion time' USING ERRCODE='23514';
   END IF;
   IF NEW.status<>'REGISTERED' OR NEW.hold_reason IS NOT NULL OR NOT EXISTS (
      SELECT FROM account WHERE account_id=NEW.account_id AND status='ACTIVE' AND role_code='CITIZEN')
   THEN RAISE EXCEPTION 'expected active migration owner' USING ERRCODE='23514'; END IF;
 END IF;
 IF NEW.close_reason='POST_OPEN_REVOKED' THEN
   IF TG_OP<>'UPDATE' OR OLD.status<>'REGISTERED' OR NEW.status<>'CLOSED'
      OR OLD.first_login_event_id IS NOT NULL OR NEW.first_login_event_id IS NOT NULL
   THEN RAISE EXCEPTION 'expected pending registration' USING ERRCODE='23514'; END IF;
   PERFORM 1 FROM account WHERE account_id=OLD.account_id AND status='FIRST_LOGIN' FOR UPDATE;
   IF NOT FOUND THEN RAISE EXCEPTION 'not pending first login' USING ERRCODE='23514'; END IF;
   PERFORM 1 FROM tenant_followup WHERE tenant_id=OLD.tenant_id
     AND service_opened_at IS NOT NULL AND ended_at IS NULL FOR SHARE;
   IF NOT FOUND THEN RAISE EXCEPTION 'expected opened tenant' USING ERRCODE='23514'; END IF;
 END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER trg_migration_login BEFORE INSERT OR UPDATE ON migration_request
 FOR EACH ROW EXECUTE FUNCTION guard_migration_login();

CREATE OR REPLACE FUNCTION guard_first_login_exit() RETURNS trigger LANGUAGE plpgsql SET search_path=central_account,pg_catalog AS $$
BEGIN
 IF TG_OP='DELETE' THEN
   IF EXISTS (SELECT FROM migration_request WHERE account_id=OLD.account_id AND status<>'CLOSED') THEN
     RAISE EXCEPTION 'open migration remains' USING ERRCODE='23514';
   END IF;
   RETURN OLD;
 END IF;
 IF NEW.status='ACTIVE' AND EXISTS (SELECT FROM migration_request WHERE account_id=OLD.account_id AND hold_reason IS NOT NULL) THEN
   RAISE EXCEPTION 'pending phone correction' USING ERRCODE='23514';
 END IF;
 -- D-ACC-79. 다른 지역에 개시 전인 건만 남았다면 해당 지역의 개시까지 기다린다.
 IF NEW.status='ACTIVE' AND NOT EXISTS (
   SELECT FROM migration_request r JOIN tenant_followup f USING(tenant_id)
   JOIN migration_scope s USING(tenant_id,migration_id)
   JOIN migration_agency g USING(tenant_id,legacy_org_id)
   WHERE r.account_id=OLD.account_id AND r.status='REGISTERED' AND r.hold_reason IS NULL
     AND f.service_opened_at IS NOT NULL AND f.ended_at IS NULL
     AND g.retention_until>clock_timestamp())
 THEN RAISE EXCEPTION 'no eligible first login registration' USING ERRCODE='23514'; END IF;
 RETURN NEW;
END $$;
