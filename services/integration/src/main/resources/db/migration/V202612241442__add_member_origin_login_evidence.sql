SET LOCAL lock_timeout = '5s';

-- F-ITG-09·15, D-ITG-51·58. 기존 판은 완료 시각과 파기 확인 근거 없이도 저장할 수 있다.
ALTER TABLE member_origin
    ADD COLUMN first_login_completed_at timestamptz,
    ADD COLUMN was_first_login_pending boolean DEFAULT false,
    ADD COLUMN login_checked_at timestamptz,
    ADD COLUMN purge_check_started_at timestamptz,
    ADD COLUMN purge_login_verified boolean DEFAULT false,
    ADD CONSTRAINT ck_origin_completion CHECK (first_login_completed_at IS NULL OR (isfinite(first_login_completed_at) AND is_first_login_pending IS FALSE)),
    ADD CONSTRAINT ck_origin_purge_check CHECK (NOT purge_login_verified OR login_checked_at IS NOT NULL);

COMMENT ON COLUMN member_origin.first_login_confirmed_at IS '첫 로그인 완료 결과를 수신·검증한 시각. 실제 완료 시각 first_login_completed_at과 구분 [F-ITG-09·10·12·15]';
COMMENT ON COLUMN member_origin.was_first_login_pending IS '첫 로그인 대기를 거친 적 있음. 최초 정상 계정 연결과 완료 근거 누락을 구분 [F-ITG-09·15]';
COMMENT ON COLUMN member_origin.first_login_completed_at IS 'Account의 실제 첫 로그인 완료·인수 확정 시각. 통지 수신 시각으로 대체하지 않음 [F-ITG-09·15]';
COMMENT ON COLUMN member_origin.login_checked_at IS '파기 직전 Account 최신 결과 또는 미등록 확정 근거를 대조한 시각 [F-ITG-15]';
COMMENT ON COLUMN member_origin.purge_check_started_at IS '파기 확인 불가 시작. 7일(안) 초과 ROOT 경보 [F-ITG-15]';
COMMENT ON COLUMN member_origin.purge_login_verified IS '기한 내 미로그인 또는 미등록 확인. 응답 불명·등록 여부가 불분명한 보류·근거 누락은 false [F-ITG-15]';

-- 자료 채우기와 규칙 전환 사이에 기존 판이 대기를 해제해도 대기 사실을 놓치지 않는다.
-- 업무 규칙은 기존 트리거가 계속 검사한다. 전환을 마칠 때 이 임시 트리거와 함수를 제거한다.
CREATE FUNCTION remember_pending_login() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog AS $history$
BEGIN
    IF NEW.is_first_login_pending IS TRUE OR (TG_OP = 'UPDATE' AND OLD.is_first_login_pending IS TRUE) THEN
        NEW.was_first_login_pending := true;
    END IF;
    RETURN NEW;
END;
$history$;
CREATE TRIGGER trg_remember_pending_login BEFORE INSERT OR UPDATE ON member_origin
    FOR EACH ROW EXECUTE FUNCTION remember_pending_login();
