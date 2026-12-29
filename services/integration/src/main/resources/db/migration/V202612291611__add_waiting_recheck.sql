SET LOCAL lock_timeout = '5s';

ALTER TABLE transfer_request
    ADD COLUMN account_check_until timestamptz,
    ADD COLUMN waiting_checked_at timestamptz,
    ADD CONSTRAINT ck_account_check_target CHECK (
        purpose = 'ACCOUNT' OR (account_check_until IS NULL AND waiting_checked_at IS NULL)
    );

COMMENT ON COLUMN transfer_request.account_check_until IS '계정 요청별 재확인 선점 기한. 장애가 나면 만료 뒤 재선점 [F-ITG-09·15]';
COMMENT ON COLUMN transfer_request.waiting_checked_at IS '미연결 가입 대기 일일 분할 대조의 마지막 응답 확인 시각. 파기 근거와 구분 [D-ITG-64]';
