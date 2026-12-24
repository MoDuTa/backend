SET LOCAL lock_timeout = '5s';

-- F-ITG-09·15. 판 검증과 회원의 철회·파기, 계정 정정을 같은 규칙으로 전환한다.
-- 기존 행에서 새 제약과 트리거에 어긋나는 자료를 찾으면 원본 대조에 필요한 조치를 안내한다.
LOCK TABLE migration, migration_member IN SHARE ROW EXCLUSIVE MODE;
DO $preflight$
BEGIN
    IF EXISTS (
        SELECT 1 FROM migration m
         WHERE m.phase = 'FINAL' AND m.status IN ('CONVERTING','VERIFIED')
           AND NOT EXISTS (SELECT 1 FROM migration p WHERE p.migration_id = m.previous_id
                           AND p.legacy_org_id = m.legacy_org_id AND p.phase IN ('ROSTER','FINAL')
                           AND p.status = 'VERIFIED')
    ) THEN
        RAISE EXCEPTION '기존 확정본의 검증된 이전 판을 확인한 뒤 다시 적용하세요.' USING ERRCODE = '23514';
    END IF;
    IF EXISTS (SELECT 1 FROM migration WHERE status = 'VERIFIED' AND org_excluded_members IS NULL) THEN
        RAISE EXCEPTION '검증 완료 판에서 기관 제외 회원 수(org_excluded_members)가 누락됐습니다. 마감 집계를 확인한 뒤 다시 적용하세요.'
            USING ERRCODE = '23514';
    END IF;
    IF EXISTS (
        SELECT 1 FROM migration
         WHERE phase = 'FINAL' AND status = 'VERIFIED'
         GROUP BY previous_id HAVING count(*) > 1
    ) THEN
        RAISE EXCEPTION '같은 이전 판을 참조하는 검증 완료 확정본이 여러 건입니다. 원본에서 직전 판(previous_id)을 확인한 뒤 다시 적용하세요.'
            USING ERRCODE = '23514';
    END IF;
    IF EXISTS (SELECT 1 FROM migration_member WHERE transfer_refused_at IS NOT NULL
               AND (status <> 'ENDED' OR end_reason IS DISTINCT FROM 'WITHDRAWN')) THEN
        RAISE EXCEPTION '기존 철회 건의 전송 중단·파기 및 종료 근거를 먼저 확인하세요.' USING ERRCODE = '23514';
    END IF;
END;
$preflight$;

ALTER TABLE member_origin
    ALTER COLUMN was_first_login_pending SET NOT NULL,
    ALTER COLUMN purge_login_verified SET NOT NULL;

DROP TRIGGER trg_remember_pending_login ON member_origin;
DROP FUNCTION remember_pending_login();

-- 받은 회원번호는 첫 로그인 대기인 원천만 다른 회원번호로 바꾼다(D-ITG-54).
-- 로그인한 회원이 번호 변경으로 첫 로그인 전 계정의 이관 건을 넘겨받은 경우다(Account F-ACC-32 A3, D-ACC-72).
CREATE OR REPLACE FUNCTION guard_origin_user() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, ${flyway:defaultSchema}, pg_temp AS $owner$
BEGIN
    IF TG_OP = 'INSERT' THEN
        NEW.was_first_login_pending := NEW.was_first_login_pending OR NEW.is_first_login_pending IS TRUE;
        RETURN NEW;
    END IF;
    IF OLD.terminated_at IS NOT NULL AND NEW.terminated_at IS DISTINCT FROM OLD.terminated_at THEN
        RAISE EXCEPTION '종료한 원천의 종료 근거는 지우거나 바꿀 수 없습니다.' USING ERRCODE = '23514';
    END IF;
    NEW.was_first_login_pending := OLD.was_first_login_pending OR NEW.was_first_login_pending OR NEW.is_first_login_pending IS TRUE;
    IF OLD.terminated_at IS NOT NULL AND NEW.user_id IS NOT NULL
       AND NEW.user_id IS DISTINCT FROM OLD.user_id THEN
        RAISE EXCEPTION '처리 종료한 원천 회원은 재연결할 수 없습니다.' USING ERRCODE = '23514';
    END IF;
    IF OLD.user_id IS NOT NULL AND NEW.user_id IS DISTINCT FROM OLD.user_id THEN
        -- 처리 종료 뒤 개인정보 파기만 예외이며 재연결은 위에서 막는다.
        IF NEW.user_id IS NULL AND NEW.terminated_at IS NOT NULL THEN RETURN NEW; END IF;
        IF NEW.user_id IS NULL OR OLD.is_first_login_pending IS NOT TRUE
           OR EXISTS (SELECT 1 FROM transfer_request t
                      WHERE t.origin_id = OLD.origin_id
                        AND t.purpose NOT IN ('ACCOUNT', 'MEMBER_CLOSE')) THEN
            RAISE EXCEPTION '회원번호는 첫 로그인 대기이고 권리 전송 요청이 없는 원천만 바꿀 수 있습니다.' USING ERRCODE = '23514';
        END IF;
    END IF;
    RETURN NEW;
END;
$owner$;
CREATE OR REPLACE TRIGGER trg_origin_user BEFORE INSERT OR UPDATE ON member_origin
    FOR EACH ROW EXECUTE FUNCTION guard_origin_user();

ALTER TABLE migration
    DROP CONSTRAINT ck_mig_verified,
    ADD CONSTRAINT ck_mig_verified CHECK (
        status <> 'VERIFIED'
        OR (phase IN ('ROSTER', 'FINAL')
            AND closure_id IS NOT NULL
            AND closed_at IS NOT NULL
            AND verified_at IS NOT NULL
            AND closing_members IS NOT NULL
            AND org_excluded_members IS NOT NULL
            AND (phase <> 'FINAL' OR previous_id IS NOT NULL)
            AND ((phase = 'ROSTER' AND open_trades IS NULL)
                OR (phase = 'FINAL' AND open_trades IS NOT DISTINCT FROM 0)))
    );
-- 검증된 종료 확정본은 같은 직전 판에서 둘로 갈라질 수 없다.
CREATE UNIQUE INDEX uq_mig_verified_next ON migration (previous_id)
    WHERE phase = 'FINAL' AND status = 'VERIFIED';

ALTER TABLE migration_member
    DROP CONSTRAINT ck_member_stop,
    ADD CONSTRAINT ck_member_stop CHECK (
        transfer_refused_at IS NULL OR (
            isfinite(transfer_refused_at)
            AND status = 'ENDED' AND end_reason = 'WITHDRAWN'
        )
    );

ALTER TABLE transfer_request
    ALTER COLUMN close_reason TYPE varchar(24),
    DROP CONSTRAINT ck_transfer_request_close_reason,
    ADD CONSTRAINT ck_transfer_request_close_reason CHECK (close_reason IN ('REFUSED', 'REVOKED', 'LEGACY_LEFT', 'POST_OPEN_REVOKED'));

COMMENT ON COLUMN migration_member.transfer_refused_at IS '종료 확정본 이후 REVOKED 정정본으로 철회를 확인한 시각. 미전송 파기·처리 종료, 이미 반영된 자료는 유지 [F-ITG-09~12·15]';
COMMENT ON COLUMN transfer_request.batch_key IS '계정 등록 묶음의 UUIDv7 키. 같은 전송의 통신 재시도는 유지하고 최신 상태 확인·재편성 때 교체 [F-ITG-09·15]';
COMMENT ON COLUMN transfer_request.close_reason IS '종료 요청(API-ACC-93) 사유. 개시 뒤 첫 로그인 전 철회만 REVOKED를 POST_OPEN_REVOKED로 변환 [F-ITG-09·15]';
COMMENT ON COLUMN temporary_record.expires_at IS '보관 기한(최초 개시 + 3년, 설계 가정). 개시 전 NULL. 파기 전 확인·기한 후 처리(D-ITG-51·58)에도 이 기준 시각은 유지 [F-ITG-07~11·15]';

-- D-ITG-59. 최초 성공은 유지하고 원천 회원별로 미확정 계정 요청 한 건만 허용한다.
DROP INDEX uq_tr_origin;
CREATE UNIQUE INDEX uq_tr_origin ON transfer_request (origin_id)
    WHERE purpose = 'ACCOUNT' AND status NOT IN ('STORED', 'REJECTED', 'ENDED');

-- 마감 명단과 종료 확정본은 승인된 전환 기관의 것만 검증한다. 자료 단계는 서로 바꾸지 않는다.
CREATE OR REPLACE FUNCTION guard_final_scope() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, ${flyway:defaultSchema}, pg_temp AS $final$
DECLARE
    cfg tenant_state%ROWTYPE;
BEGIN
    IF TG_OP = 'UPDATE' AND NEW.phase IS DISTINCT FROM OLD.phase THEN
        RAISE EXCEPTION '준비본·마감 명단·종료 확정본은 별도 이관 번호로 접수하세요.' USING ERRCODE = '23514';
    END IF;
    IF TG_OP = 'UPDATE' AND OLD.phase = 'FINAL' AND OLD.status = 'VERIFIED'
       AND NEW.previous_id IS DISTINCT FROM OLD.previous_id THEN
        RAISE EXCEPTION '검증한 확정본의 이전 판은 변경할 수 없습니다.' USING ERRCODE = '23514';
    END IF;
    IF NEW.phase IN ('ROSTER','FINAL') AND NEW.status IN ('CONVERTING','VERIFIED') THEN
        IF NEW.phase = 'FINAL' AND NOT EXISTS (SELECT 1 FROM migration prior
            WHERE prior.migration_id = NEW.previous_id AND prior.legacy_org_id = NEW.legacy_org_id
              AND prior.phase IN ('ROSTER','FINAL') AND prior.status = 'VERIFIED') THEN
            RAISE EXCEPTION '최초 확정본은 검증된 마감 명단, 정정본은 직전 확정본을 참조해야 합니다.' USING ERRCODE = '23514';
        END IF;
        SELECT * INTO cfg FROM tenant_state WHERE singleton_id = 1 FOR SHARE;
        IF NOT FOUND OR cfg.migration_scope <> 'REQUIRED'
           OR NOT (cfg.scope_org_ids ? NEW.legacy_org_id) THEN
            RAISE EXCEPTION '마감 명단과 확정본을 검증하려면 승인된 전환 기관이어야 합니다.' USING ERRCODE = '23514';
        END IF;
    END IF;
    RETURN NEW;
END;
$final$;
CREATE OR REPLACE TRIGGER trg_final_scope BEFORE INSERT OR UPDATE OF phase, status, legacy_org_id, previous_id ON migration
    FOR EACH ROW EXECUTE FUNCTION guard_final_scope();

-- 마감 명단과 확정본의 회원 행은 모두 이관 대상이다. 입력이 잘못된 행은 파일·행 번호로 보류하고 회원 기록에 넣지 않는다.
CREATE OR REPLACE FUNCTION guard_member_basis() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, ${flyway:defaultSchema}, pg_temp AS $basis$
DECLARE
    batch migration%ROWTYPE;
    cfg tenant_state%ROWTYPE;
    owner member_origin%ROWTYPE;
    expires_at timestamptz;
BEGIN
    IF NEW.transfer_refused_at IS NOT NULL
       AND (NEW.status IS DISTINCT FROM 'ENDED' OR NEW.end_reason IS DISTINCT FROM 'WITHDRAWN') THEN
        RAISE EXCEPTION '철회 확인은 전송 중단·파기 후 WITHDRAWN 처리 종료로 기록하세요.' USING ERRCODE = '23514';
    END IF;
    IF TG_OP = 'UPDATE' AND (
       (NEW.migration_id, NEW.origin_id) IS DISTINCT FROM (OLD.migration_id, OLD.origin_id)
       OR (OLD.transfer_refused_at IS NOT NULL AND OLD.transfer_refused_at IS DISTINCT FROM NEW.transfer_refused_at)) THEN
        RAISE EXCEPTION '회원의 판·원천 또는 기록한 철회 시각은 변경할 수 없습니다.' USING ERRCODE = '23514';
    END IF;
    -- D-ITG-51. 만료 전 응답이나 전날의 미확정 결과로는 파기할 수 없다.
    IF NEW.end_reason = 'RETENTION_EXPIRED'
       AND (TG_OP = 'INSERT' OR OLD.end_reason IS DISTINCT FROM 'RETENTION_EXPIRED') THEN
        SELECT service_opened_at + interval '3 years' INTO expires_at
            FROM tenant_state WHERE singleton_id = 1 FOR SHARE;
        SELECT * INTO owner FROM member_origin WHERE origin_id = NEW.origin_id FOR SHARE;
        IF NOT FOUND OR expires_at IS NULL OR owner.purge_login_verified IS NOT TRUE
           OR owner.login_checked_at IS NULL OR owner.login_checked_at < expires_at
           OR owner.login_checked_at < statement_timestamp() - interval '1 day'
           OR owner.login_checked_at > statement_timestamp()
           OR (owner.is_first_login_pending IS FALSE AND
               (owner.first_login_completed_at IS NULL OR owner.first_login_completed_at < expires_at)) THEN
            RAISE EXCEPTION '기한이 지난 뒤 기한 내 첫 로그인이 없음을 확인해야 파기할 수 있습니다.' USING ERRCODE = '23514';
        END IF;
    END IF;
    IF TG_OP = 'UPDATE' THEN RETURN NEW; END IF;
    SELECT * INTO batch FROM migration WHERE migration_id = NEW.migration_id FOR SHARE;
    IF NOT FOUND THEN RETURN NEW; END IF; -- 외래 키에서 거절
    SELECT * INTO cfg FROM tenant_state WHERE singleton_id = 1 FOR SHARE;
    IF NOT FOUND OR cfg.migration_scope <> 'REQUIRED'
       OR NOT (cfg.scope_org_ids ? batch.legacy_org_id) THEN
        RAISE EXCEPTION '승인된 전환 기관의 회원만 회원 기록에 넣을 수 있습니다.' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$basis$;

-- Account의 CREATED·LINKED를 모두 인정한다. 정상적인 늦은 회신 기록과 새 전송을 구분한다.
-- 계정 등록은 검증된 마감 명단·종료 확정본에서, 개시 후 첫 로그인 전 철회도 MEMBER_CLOSE로 보낸다.
-- 권리 자료와 정정은 ACTIVE·기한 이내 또는 D-ITG-58의 30일(안) 후속 처리 대상만 보낸다. 저장 결과 조회는 별도 경로다.
CREATE OR REPLACE FUNCTION guard_transfer_target() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, ${flyway:defaultSchema}, pg_temp AS $target$
DECLARE
    m migration_member%ROWTYPE;
    opened timestamptz;
    operation_status varchar(24);
    owner member_origin%ROWTYPE;
BEGIN
    IF TG_OP = 'UPDATE' AND (NEW.member_id,NEW.origin_id) IS DISTINCT FROM (OLD.member_id,OLD.origin_id) THEN
        RAISE EXCEPTION '같은 요청의 원천 회원을 바꿀 수 없습니다.' USING ERRCODE = '23514';
    END IF;
    -- 기존 결과의 조회·저장은 등록 재시도가 아니다. 조회만 할 때는 묶음 키만 바꾸고 등록 시도 순번을 유지한다.
    IF TG_OP = 'UPDATE' AND NEW.purpose = 'ACCOUNT' AND OLD.purpose = 'ACCOUNT'
       AND NEW.status = OLD.status AND NEW.attempt_no = OLD.attempt_no
       AND NEW.first_sent_at = OLD.first_sent_at AND NEW.request_id = OLD.request_id
       AND NEW.previous_id IS NOT DISTINCT FROM OLD.previous_id
       AND NEW.batch_key IS DISTINCT FROM OLD.batch_key AND NEW.request_hash = OLD.request_hash THEN
        RETURN NEW;
    END IF;
    IF TG_OP = 'UPDATE' AND NEW.status NOT IN ('WAITING','PROCESSING','RETRY')
       AND (NEW.purpose <> 'ACCOUNT' OR NEW.attempt_no = OLD.attempt_no) THEN
        RETURN NEW;
    END IF;
    SELECT * INTO m FROM migration_member
        WHERE member_id = NEW.member_id AND origin_id = NEW.origin_id FOR SHARE;
    IF NOT FOUND THEN RETURN NEW; END IF; -- 복합 외래 키에서 거절
    IF (NEW.purpose <> 'MEMBER_CLOSE' AND (m.status = 'ENDED' OR m.transfer_refused_at IS NOT NULL
       OR EXISTS (SELECT 1 FROM migration_member prior_member
                  WHERE prior_member.origin_id = m.origin_id AND prior_member.transfer_refused_at IS NOT NULL)))
       OR NOT EXISTS (
            SELECT 1 FROM migration b CROSS JOIN tenant_state t
            WHERE b.migration_id = m.migration_id AND b.status = 'VERIFIED'
              AND (b.phase = 'FINAL' OR (b.phase = 'ROSTER' AND NEW.purpose IN ('ACCOUNT', 'MEMBER_CLOSE')))
              AND b.revoked_at IS NULL AND t.singleton_id = 1
              AND t.migration_scope = 'REQUIRED' AND t.scope_org_ids ? b.legacy_org_id
       ) THEN
        RAISE EXCEPTION '검증된 마감 명단·확정본의 유효한 이관 대상만 전송할 수 있습니다.' USING ERRCODE = '23514';
    END IF;
    SELECT service_opened_at, status INTO opened, operation_status
        FROM tenant_state WHERE singleton_id = 1 FOR SHARE;
    IF NEW.purpose IN ('ACCOUNT', 'MEMBER_CLOSE') AND operation_status NOT IN ('READY', 'ACTIVE') THEN
        RAISE EXCEPTION '계정 등록과 종료 요청은 준비·활성 상태에서만 보낼 수 있습니다.' USING ERRCODE = '23514';
    END IF;
    -- 30일(안) 후속 처리는 권리 자료에만 적용한다. 종료 요청은 별도다.
    IF NEW.purpose = 'ACCOUNT' AND opened IS NOT NULL
       AND statement_timestamp() >= opened + interval '3 years' THEN
        RAISE EXCEPTION '보관 기한부터 계정 신규 등록·정정·재시도는 허용되지 않습니다.' USING ERRCODE = '23514';
    END IF;
    -- 원천 행 잠금으로 정정 요청과 소유자 변경을 직렬화한다.
    SELECT * INTO owner FROM member_origin WHERE origin_id = m.origin_id FOR UPDATE;
    IF NEW.purpose <> 'MEMBER_CLOSE' AND owner.terminated_at IS NOT NULL THEN
        RAISE EXCEPTION '처리 종료한 원천 회원은 종료 요청만 보낼 수 있습니다.' USING ERRCODE = '23514';
    END IF;
    IF NEW.purpose = 'ACCOUNT' AND TG_OP = 'INSERT' THEN
        IF EXISTS (SELECT 1 FROM transfer_request q WHERE q.origin_id = m.origin_id
                   AND q.purpose = 'ACCOUNT' AND q.status = 'STORED') THEN
            -- 계정 요청은 마감 명단에, 등록 뒤 보류 근거는 그 뒤의 확정본에 있을 수 있다.
            -- 요청의 previous_id는 직전 등록 성공을, 새 판의 previous_id는 보류를 확인한 판을 가리킨다.
            IF owner.is_first_login_pending IS NOT TRUE OR NEW.previous_id IS NULL OR NOT EXISTS (
                SELECT 1
                  FROM migration current_batch
                  JOIN migration prior_batch ON prior_batch.migration_id = current_batch.previous_id
                  JOIN migration_member held ON held.migration_id = prior_batch.migration_id
                                            AND held.origin_id = m.origin_id
                  JOIN transfer_request q ON q.request_id = NEW.previous_id AND q.origin_id = held.origin_id
                  JOIN migration_member registered ON registered.member_id = q.member_id
                  JOIN migration registration ON registration.migration_id = registered.migration_id
                 WHERE current_batch.migration_id = m.migration_id
                   AND current_batch.phase = 'FINAL' AND current_batch.is_current
                   AND prior_batch.phase IN ('ROSTER','FINAL') AND prior_batch.status = 'VERIFIED'
                   AND prior_batch.revoked_at IS NULL
                   AND held.status = 'HELD' AND held.hold_reason = 'ITG_PHONE_INVALID'
                   AND q.purpose = 'ACCOUNT' AND q.status = 'STORED'
                   AND registration.legacy_org_id = current_batch.legacy_org_id
                   AND registration.migration_id <> current_batch.migration_id
                 FOR SHARE OF current_batch, prior_batch, held
            ) OR EXISTS (SELECT 1 FROM transfer_request later_q
                         WHERE later_q.origin_id = m.origin_id AND later_q.purpose = 'ACCOUNT'
                           AND later_q.previous_id = NEW.previous_id
                           AND later_q.status NOT IN ('REJECTED','ENDED')) THEN
                RAISE EXCEPTION '등록 후 전화번호 정정은 PHONE_INVALID 근거·새 판·직전 성공 요청 참조가 필요합니다.' USING ERRCODE = '23514';
            END IF;
        END IF;
    END IF;
    -- 개시 후 첫 로그인 전 철회와 기존 종료 요청의 재확인은 권리 전송에 해당하지 않는다.
    IF NEW.purpose NOT IN ('ACCOUNT', 'MEMBER_CLOSE') THEN
        IF operation_status IS DISTINCT FROM 'ACTIVE' OR opened IS NULL
           OR owner.user_id IS NULL OR owner.is_first_login_pending IS DISTINCT FROM FALSE
           OR (statement_timestamp() >= opened + interval '3 years' AND (
               statement_timestamp() >= opened + interval '3 years 30 days'
               OR (owner.first_login_completed_at IS NOT NULL
                   AND owner.first_login_completed_at >= opened + interval '3 years')
               OR (owner.first_login_completed_at IS NULL AND (owner.was_first_login_pending
                   OR owner.first_login_source IS NOT NULL
                   OR EXISTS (SELECT 1 FROM transfer_request q WHERE q.origin_id = m.origin_id
                              AND q.purpose = 'ACCOUNT' AND q.account_result = 'CREATED')))
           )) THEN
            RAISE EXCEPTION '권리 자료는 ACTIVE·첫 로그인 완료·기한 또는 기한 후 30일(안) 조건을 충족해야 합니다.' USING ERRCODE = '23514';
        END IF;
    END IF;
    RETURN NEW;
END;
$target$;
