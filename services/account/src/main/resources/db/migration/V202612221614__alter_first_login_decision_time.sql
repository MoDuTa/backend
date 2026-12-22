SET LOCAL lock_timeout = '5s';

-- D-ACC-80. F-ACC-30 이관 회원 첫 로그인은 계정 잠금 뒤 정한 한 시각을 사용한다.
COMMENT ON COLUMN account.joined_at IS '정상 가입 시각. 이관 첫 로그인은 계정 잠금 뒤 한 번 정한 확정 시각으로 허용 여부와 건별 완료를 판정한다(D-ACC-80)';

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
 -- D-ACC-80. 잠금 뒤 정한 가입 시각으로만 판정한다. 저장 시점에 기한을 다시 계산하지 않는다.
 IF NEW.status='ACTIVE' AND NEW.joined_at IS NULL THEN
   RAISE EXCEPTION 'missing first login decision time' USING ERRCODE='23514';
 END IF;
 IF NEW.status='ACTIVE' AND NOT EXISTS (
   SELECT FROM migration_request r JOIN tenant_followup f USING(tenant_id)
   JOIN migration_scope s USING(tenant_id,migration_id)
   JOIN migration_agency g USING(tenant_id,legacy_org_id)
   WHERE r.account_id=OLD.account_id AND r.status='REGISTERED' AND r.hold_reason IS NULL
     AND f.service_opened_at<=NEW.joined_at AND f.ended_at IS NULL
     AND NEW.joined_at<g.retention_until)
 THEN RAISE EXCEPTION 'no eligible first login registration' USING ERRCODE='23514'; END IF;
 RETURN NEW;
END $$;

-- F-ACC-32 시민 전화번호 변경, F-ACC-33 시민 계정 복구는 넘겨받기 확정 시각을 쓴다.
CREATE OR REPLACE FUNCTION guard_migration_login() RETURNS trigger LANGUAGE plpgsql SET search_path=central_account,pg_catalog AS $$
DECLARE
 owner_joined_at timestamptz;
 handoff boolean := TG_OP='UPDATE' AND OLD.status='REGISTERED' AND NEW.status='REGISTERED'
                    AND OLD.account_id IS DISTINCT FROM NEW.account_id;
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
 -- 넘겨받기는 기존 정상 계정의 가입 시각을 쓰지 않는다. 소유자와 완료 기록을 함께 바꾼다.
 IF handoff AND NEW.first_login_event_id IS NULL THEN
   RAISE EXCEPTION 'missing handoff completion' USING ERRCODE='23514';
 END IF;
 IF NEW.first_login_event_id IS NOT NULL AND (TG_OP='INSERT' OR OLD.first_login_event_id IS NULL) THEN
   -- 기존 통지의 시각을 추정하지 않는다. 새 통지에는 두 값을 함께 기록한다.
   IF NEW.first_login_completed_at IS NULL THEN
     RAISE EXCEPTION 'missing first login completion time' USING ERRCODE='23514';
   END IF;
   SELECT joined_at INTO owner_joined_at FROM account
     WHERE account_id=NEW.account_id AND status='ACTIVE' AND role_code='CITIZEN';
   IF NOT FOUND OR NEW.status<>'REGISTERED' OR NEW.hold_reason IS NOT NULL
   THEN RAISE EXCEPTION 'expected active migration owner' USING ERRCODE='23514'; END IF;
   IF NOT handoff AND NEW.first_login_completed_at IS DISTINCT FROM owner_joined_at
   THEN RAISE EXCEPTION 'first login time mismatch' USING ERRCODE='23514'; END IF;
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
