SET LOCAL lock_timeout = '5s';

CREATE TABLE payment_check (
    request_id varchar(40) PRIMARY KEY REFERENCES transfer_request(request_id) ON DELETE CASCADE,
    expires_at timestamptz NOT NULL,
    next_check_at timestamptz NOT NULL DEFAULT now(),
    failures integer NOT NULL DEFAULT 0 CHECK (failures >= 0)
);
COMMENT ON TABLE payment_check IS '기존 결제 미확정 요청별 Payment 보관 만료와 결과 재확인 일정 [F-ITG-10·15]';
