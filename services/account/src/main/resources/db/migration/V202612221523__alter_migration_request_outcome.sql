SET LOCAL lock_timeout = '5s';

-- F-ACC-29 이관 회원 일괄 등록 A1, D-ACC-81. 과거 종료 유형은 추정하지 않는다.
ALTER TABLE migration_request
  ADD COLUMN close_type varchar(16),
  ADD CONSTRAINT ck_migration_request_close_type CHECK (
    close_type IS NULL OR (status='CLOSED' AND close_reason IS NOT NULL AND close_reason<>'TENANT_ENDED'
      AND close_type IN ('LINK_CLOSED', 'ACCOUNT_PURGED', 'REQUEST_CLOSED')));
COMMENT ON COLUMN migration_request.close_type IS 'API-ACC-93 최초 종료 유형. 계정 파기 뒤에도 closed_at과 함께 유지한다. 다른 종료와 기존 유형 미상은 NULL(D-ACC-81)';

-- F-ACC-30 이관 회원 첫 로그인, F-ACC-32 시민 전화번호 변경 A3, D-ACC-80·81.
CREATE OR REPLACE FUNCTION guard_migration_login() RETURNS trigger LANGUAGE plpgsql SET search_path=central_account,pg_catalog AS $$
BEGIN
 IF TG_OP='UPDATE' AND OLD.status='CLOSED' THEN
   IF (NEW.close_type,NEW.closed_at) IS DISTINCT FROM (OLD.close_type,OLD.closed_at)
   THEN RAISE EXCEPTION 'immutable migration closure' USING ERRCODE='23514'; END IF;
   IF NEW.first_login_event_id IS NOT NULL AND
      (NEW.first_login_event_id,NEW.first_login_completed_at) IS DISTINCT FROM
      (OLD.first_login_event_id,OLD.first_login_completed_at)
   THEN RAISE EXCEPTION 'closed migration' USING ERRCODE='23514'; END IF;
   RETURN NEW;
 END IF;
 -- 이전 판에서 이미 닫힌 건은 위에서 보존한다. 신규 API-ACC-93 종료만 유형을 요구한다.
 IF NEW.close_reason IN ('REFUSED','REVOKED','LEGACY_LEFT','POST_OPEN_REVOKED') THEN
   IF NEW.close_type IS NULL OR (NEW.close_type='REQUEST_CLOSED')<>(NEW.account_id IS NULL)
      OR (NEW.close_reason='POST_OPEN_REVOKED' AND NEW.close_type='REQUEST_CLOSED')
   THEN RAISE EXCEPTION 'invalid migration closure type' USING ERRCODE='23514'; END IF;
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
   -- 계정 활성화와 별개로 이 요청의 기관 기한을 확인한다. 개시 전에는 기한이 없다.
   PERFORM 1 FROM migration_scope s
     JOIN migration_agency g USING(tenant_id,legacy_org_id)
     JOIN tenant_followup f USING(tenant_id)
     WHERE s.tenant_id=NEW.tenant_id AND s.migration_id=NEW.migration_id
       AND f.ended_at IS NULL
       AND (NEW.first_login_completed_at<g.retention_until
            OR (g.retention_until IS NULL AND f.service_opened_at IS NULL))
     FOR SHARE OF g,f;
   IF NOT FOUND THEN RAISE EXCEPTION 'ineligible migration completion' USING ERRCODE='23514'; END IF;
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
