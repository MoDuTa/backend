SET LOCAL lock_timeout = '5s';
ALTER TABLE migration_member ADD COLUMN retention_years smallint CHECK (retention_years IN (1,3));
COMMENT ON COLUMN migration_member.retention_years IS 'D-ITG-51 검증된 종료 확정본에서 판정한 회원별 보관 연수. 미판정 NULL';
COMMENT ON COLUMN temporary_record.expires_at IS 'D-ITG-51 최초 개시 기준 종류별 만료 시각. 사용 중 이용권은 원래 종료일';
ALTER TABLE transfer_request DROP CONSTRAINT ck_transfer_request_close_reason,
 ADD CONSTRAINT ck_transfer_request_close_reason CHECK (close_reason IN ('REFUSED','REVOKED','LEGACY_LEFT','POST_OPEN_REVOKED','RETENTION_EXPIRED'));

CREATE FUNCTION member_deadline(origin_key text, opened timestamptz) RETURNS timestamptz
LANGUAGE sql STABLE SET search_path = pg_catalog, ${flyway:defaultSchema}, pg_temp AS $deadline$
 SELECT opened + make_interval(years => coalesce(max(m.retention_years),3)::int)
 FROM migration_member m JOIN migration b USING(migration_id)
 WHERE m.origin_id=origin_key AND b.phase='FINAL' AND b.is_current AND b.status='VERIFIED' AND b.revoked_at IS NULL;
$deadline$;

CREATE FUNCTION refresh_retention() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, ${flyway:defaultSchema}, pg_temp AS $retention$
DECLARE opened timestamptz;
BEGIN
 SELECT service_opened_at INTO opened FROM tenant_state WHERE singleton_id=1;
 IF TG_TABLE_NAME='migration' THEN
 UPDATE migration_member m SET retention_years=CASE WHEN EXISTS(
 SELECT FROM migration_item i JOIN item_origin a USING(item_id)
 LEFT JOIN temporary_record r USING(import_item_id)
 WHERE i.member_id=m.member_id AND i.status NOT IN ('ENDED','EXCLUDED') AND
 (a.kind IN ('PAYMENT','WALLET') OR (a.kind='PASS' AND r.normalized_data->>'used'='false'
 AND nullif(r.normalized_data->>'expiresAt','') IS NULL))) THEN 3 ELSE 1 END
 WHERE m.migration_id=NEW.migration_id AND m.retention_years IS NULL;
 END IF;
 UPDATE temporary_record r SET expires_at=CASE
 WHEN f.kind='PASS' AND nullif(r.normalized_data->>'expiresAt','') IS NOT NULL THEN (r.normalized_data->>'expiresAt')::timestamptz
 WHEN f.kind='RENTAL' THEN opened + interval '1 year'
 WHEN f.kind IN ('PAYMENT','WALLET','PASS') THEN opened + interval '3 years'
 ELSE member_deadline(m.origin_id,opened) END
 FROM migration_file f,migration_member m
 WHERE r.file_id=f.file_id AND r.member_id=m.member_id AND m.status NOT IN ('COMPLETED','ENDED')
 AND (r.expires_at IS NULL OR f.kind='MEMBER');
 RETURN NEW;
END;
$retention$;
CREATE TRIGGER set_retention_final AFTER UPDATE OF is_current,status ON migration
 FOR EACH ROW WHEN (NEW.phase='FINAL' AND NEW.is_current AND NEW.status='VERIFIED' AND NEW.revoked_at IS NULL)
 EXECUTE FUNCTION refresh_retention();
CREATE TRIGGER set_retention_open AFTER INSERT OR UPDATE OF service_opened_at ON tenant_state
 FOR EACH ROW WHEN (NEW.service_opened_at IS NOT NULL) EXECUTE FUNCTION refresh_retention();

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
        SELECT member_deadline(NEW.origin_id,service_opened_at) INTO expires_at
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
       AND statement_timestamp() >= member_deadline(m.origin_id,opened) THEN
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
           OR (statement_timestamp() >= member_deadline(m.origin_id,opened) AND (
               statement_timestamp() >= member_deadline(m.origin_id,opened) + interval '30 days'
               OR (owner.first_login_completed_at IS NOT NULL
                   AND owner.first_login_completed_at >= member_deadline(m.origin_id,opened))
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
