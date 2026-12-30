SET LOCAL lock_timeout = '5s';

-- F-BIL-06 A1. 진행 중인 시도를 안내받은 요청이 그 시도가 끝난 뒤 다시 와도 새 결제를 만들지 않게 고유값을 연결해 둔다.
CREATE TABLE arrears_payment_key (
    user_id                             varchar(40) NOT NULL,
    request_key                         varchar(80) NOT NULL,
    request_id                          varchar(40) NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_arrears_payment_key PRIMARY KEY (user_id, request_key),
    CONSTRAINT fk_arrears_payment_key_arrears_payment FOREIGN KEY (request_id)
        REFERENCES arrears_payment (request_id)
);

COMMENT ON TABLE arrears_payment_key IS '진행 중인 미납 결제 요청을 안내받은 다른 요청의 고유값';
COMMENT ON COLUMN arrears_payment_key.user_id IS '회원 번호 [F-BIL-06]';
COMMENT ON COLUMN arrears_payment_key.request_key IS '진행 중인 시도를 안내받은 요청의 고유값 [F-BIL-06]';
COMMENT ON COLUMN arrears_payment_key.request_id IS '안내한 미납 결제 요청 번호 [F-BIL-06]';
COMMENT ON COLUMN arrears_payment_key.created_at IS '생성 시각';
COMMENT ON COLUMN arrears_payment_key.updated_at IS '최종 변경 시각';

CREATE INDEX ix_apkey_request ON arrears_payment_key (request_id);

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON arrears_payment_key
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
