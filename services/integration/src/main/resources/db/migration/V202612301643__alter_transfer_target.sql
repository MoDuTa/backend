SET LOCAL lock_timeout = '5s';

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
                   AND held.status = 'HELD' AND held.hold_reason IN (
                       'ITG_PHONE_INVALID', 'ITG_NAME_MISMATCH', 'ITG_BIRTH_DATE_MISMATCH')
                   AND q.purpose = 'ACCOUNT' AND q.status = 'STORED'
                   AND registration.legacy_org_id = current_batch.legacy_org_id
                   AND registration.migration_id <> current_batch.migration_id
                 FOR SHARE OF current_batch, prior_batch, held
            ) OR EXISTS (SELECT 1 FROM transfer_request later_q
                         WHERE later_q.origin_id = m.origin_id AND later_q.purpose = 'ACCOUNT'
                           AND later_q.previous_id = NEW.previous_id
                           AND later_q.status NOT IN ('REJECTED','ENDED')) THEN
                RAISE EXCEPTION '등록 후 정정은 종전 번호 오류 또는 이름·생년월일 불일치 보류 근거·새 판·직전 성공 요청 참조가 필요합니다.' USING ERRCODE = '23514';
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
               OR (owner.first_login_completed_at IS NULL AND (
                   owner.first_login_source IS NOT NULL
                   OR ((owner.was_first_login_pending
                        OR EXISTS (SELECT 1 FROM transfer_request q WHERE q.origin_id = m.origin_id
                                   AND q.purpose = 'ACCOUNT' AND q.account_result = 'CREATED'))
                       -- 실제 로그인 시각 대신 기한 내 정상 계정 연결을 입증하는 정정 성공만 인정한다.
                       AND NOT EXISTS (
                           SELECT 1 FROM transfer_request fixed
                           JOIN transfer_request original ON original.request_id = fixed.previous_id
                             AND original.origin_id = fixed.origin_id
                             AND original.purpose = 'ACCOUNT' AND original.status = 'STORED'
                           WHERE fixed.origin_id = m.origin_id AND fixed.purpose = 'ACCOUNT'
                             AND fixed.status = 'STORED' AND fixed.account_result IN ('CREATED', 'LINKED')
                             AND fixed.responded_at < member_deadline(m.origin_id,opened)
                       ))))
           )) THEN
            RAISE EXCEPTION '권리 자료는 ACTIVE·첫 로그인 완료·기한 또는 기한 후 30일(안) 조건을 충족해야 합니다.' USING ERRCODE = '23514';
        END IF;
    END IF;
    RETURN NEW;
END;
$target$;
