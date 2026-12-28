SET LOCAL lock_timeout = '5s';

-- F-ITG-09 가입 대기와 회원별 보류
ALTER TABLE member_origin
    DROP CONSTRAINT ck_origin_first_login,
    ADD CONSTRAINT ck_origin_first_login CHECK (
        (is_first_login_pending IS NOT FALSE OR user_id IS NOT NULL)
        AND ((first_login_confirmed_at IS NULL) = (first_login_source IS NULL))
        AND (first_login_confirmed_at IS NULL
            OR (isfinite(first_login_confirmed_at) AND is_first_login_pending IS FALSE))
    );

ALTER TABLE migration_member
    DROP CONSTRAINT ck_member_reason,
    ADD CONSTRAINT ck_member_reason CHECK (hold_reason IN (
        'ITG_SCHEMA_INVALID', 'ITG_CLOSE_CHECK_FAILED', 'ITG_ACCOUNT_DEFERRED',
        'ITG_PASS_REQUIRED', 'ITG_PHONE_INVALID', 'ITG_NAME_MISMATCH',
        'ITG_BIRTH_DATE_INVALID', 'ITG_BIRTH_DATE_MISMATCH', 'ITG_IDENTITY_INCOMPLETE', 'ITG_MEMBER_CONFLICT', 'ITG_ACCOUNT_REPLY_MISSING',
        'ITG_MEMBER_CLOSE_REJECTED', 'ITG_FIRST_LOGIN_MISMATCH',
        'ITG_PRECHECK_INCOMPLETE', 'ITG_TRANSFER_BLOCKED', 'ITG_TRANSFER_CONFLICT',
        'ITG_TRANSFER_TIMEOUT', 'ITG_TRANSFER_RESULT_INVALID', 'ITG_COUNT_MISMATCH',
        'ITG_RESULT_MISMATCH', 'ITG_COMPARISON_PENDING', 'ITG_REQUEST_UNRECOVERABLE',
        'ITG_RECOVERY_STOPPED', 'ITG_RETRY_EXHAUSTED'
    ));

ALTER TABLE transfer_request
    DROP CONSTRAINT ck_tr_hold_reason,
    ADD CONSTRAINT ck_tr_hold_reason CHECK ((reason_code IS DISTINCT FROM 'ITG_PASS_REQUIRED' OR purpose = 'ACCOUNT') AND (status <> 'HELD' OR (reason_code IS NOT NULL AND reason_code IN (
        'ITG_TRANSFER_BLOCKED', 'ITG_TRANSFER_CONFLICT', 'ITG_TRANSFER_TIMEOUT',
        'ITG_TERMS_UNSUPPORTED', 'ITG_RENTAL_COPY_PENDING', 'ITG_PASS_WITHDRAWAL_PENDING',
        'ITG_TRANSFER_RESULT_INVALID', 'ITG_COUNT_MISMATCH', 'ITG_RESULT_MISMATCH',
        'ITG_COMPARISON_PENDING', 'ITG_HANDOVER_PENDING', 'ITG_REQUEST_UNRECOVERABLE',
        'ITG_RECOVERY_STOPPED', 'ITG_RETRY_EXHAUSTED', 'ITG_WALLET_HELD',
        'ITG_ACCOUNT_DEFERRED', 'ITG_PASS_REQUIRED', 'ITG_PHONE_INVALID', 'ITG_NAME_MISMATCH',
        'ITG_BIRTH_DATE_INVALID', 'ITG_BIRTH_DATE_MISMATCH', 'ITG_IDENTITY_INCOMPLETE', 'ITG_MEMBER_CONFLICT',
        'ITG_ACCOUNT_REPLY_MISSING', 'ITG_PRECHECK_INCOMPLETE',
        'ITG_MEMBER_CLOSE_REJECTED', 'ITG_FIRST_LOGIN_MISMATCH'
    ))));

ALTER TABLE transfer_request
    DROP CONSTRAINT ck_tr_stored,
    ADD CONSTRAINT ck_tr_stored CHECK (
        status <> 'STORED'
        OR (purpose = 'MEMBER_CLOSE' AND close_type IS NOT NULL)
        OR (purpose = 'ACCOUNT' AND account_result IS NOT DISTINCT FROM 'WAITING' AND result_ref IS NULL)
        OR (purpose <> 'MEMBER_CLOSE' AND account_result IS DISTINCT FROM 'WAITING' AND result_ref IS NOT NULL
            AND (purpose <> 'ACCOUNT' OR account_result IS NOT NULL)
            AND (purpose <> 'PASS' OR pass_result IS NOT NULL))
    );

ALTER TABLE transfer_request
    DROP CONSTRAINT ck_transfer_request_account_result,
    ADD CONSTRAINT ck_transfer_request_account_result CHECK (account_result IN ('CREATED', 'LINKED', 'WAITING'));

COMMENT ON COLUMN transfer_request.account_result IS '계정 정상 접수 결과. WAITING 가입 대기, LINKED 연결, CREATED 종전 생성 기록 [F-ITG-09·11·12]';
COMMENT ON COLUMN member_origin.is_first_login_pending IS '가입 대기는 회원번호 없이 true, PASS 보류는 NULL, 정상 연결은 false. 종전 계정은 기존 값 유지 [F-ITG-09·10·11·15]';
