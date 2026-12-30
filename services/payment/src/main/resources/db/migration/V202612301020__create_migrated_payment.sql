-- D-PAY-26 기존 서비스에서 끝난 결제를 결제와 따로 저장한다
CREATE TABLE migrated_payment (
    payment_id                          varchar(40) NOT NULL,
    reflect_request_id                  varchar(40) NOT NULL,
    tenant_id                           varchar(3) NOT NULL,
    user_id                             varchar(40) NOT NULL,
    source_system_id                    varchar(40) NOT NULL,
    legacy_payment_id                   varchar(80) NOT NULL,
    source_pass_id                      varchar(80),
    product_name                        varchar(100) NOT NULL,
    amount                              integer NOT NULL,
    closed_at                           timestamptz NOT NULL,
    closed_at_precision                 varchar(10) NOT NULL,
    legacy_method                       varchar(40) NOT NULL,
    method_type                         varchar(20) NOT NULL,
    status                              varchar(20) DEFAULT 'SUCCEEDED' NOT NULL,
    refund_completed_at                 timestamptz,
    refund_completed_at_precision       varchar(10),
    refund_amount                       integer,
    content_hash                        varchar(64) NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_migrated_payment PRIMARY KEY (payment_id)
);
COMMENT ON TABLE migrated_payment IS '지자체가 모두타로 옮겨 오기 전에 기존 서비스에서 끝난 결제 한 건';
COMMENT ON COLUMN migrated_payment.payment_id IS '결제 번호. payment가 발급하는 UUIDv7. payment의 번호와 겹치지 않음 [F-PAY-03·10]';
COMMENT ON COLUMN migrated_payment.reflect_request_id IS '반영 요청 번호. integration이 준 값 [F-PAY-10]';
COMMENT ON COLUMN migrated_payment.tenant_id IS '지자체 번호 [F-PAY-03·10]';
COMMENT ON COLUMN migrated_payment.user_id IS '모두타 회원 번호. 탈퇴한 뒤에도 그대로 둠(D-PAY-28) [F-PAY-03·10]';
COMMENT ON COLUMN migrated_payment.source_system_id IS '기존 시스템 식별값. 영문 대문자·숫자·밑줄 [F-PAY-10]';
COMMENT ON COLUMN migrated_payment.legacy_payment_id IS '기존 결제 번호 [F-PAY-10]';
COMMENT ON COLUMN migrated_payment.source_pass_id IS '기존 이용권 번호. 선택값(안) [F-PAY-10]';
COMMENT ON COLUMN migrated_payment.product_name IS '상품 이름 [F-PAY-03·10]';
COMMENT ON COLUMN migrated_payment.amount IS '실제로 낸 금액(원) [F-PAY-03·10]';
COMMENT ON COLUMN migrated_payment.closed_at IS '결제 시각. 원본이 날짜까지만 있으면 그날 한국 시간 0시 [F-PAY-03·10]';
COMMENT ON COLUMN migrated_payment.closed_at_precision IS '결제 시각의 정밀도 [F-PAY-03·10]';
COMMENT ON COLUMN migrated_payment.legacy_method IS '지자체가 적은 결제 수단 [F-PAY-03·10]';
COMMENT ON COLUMN migrated_payment.method_type IS '기존 결제 수단의 공통 분류. 값 목록은 미정(7장) [F-PAY-03·10]';
COMMENT ON COLUMN migrated_payment.status IS '결제 상태. 늘 성공. 환불한 결제도 같음 [F-PAY-03·10]';
COMMENT ON COLUMN migrated_payment.refund_completed_at IS '환불 시각. 환불한 결제만. 원본이 날짜까지만 있으면 그날 한국 시간 0시 [F-PAY-03·10]';
COMMENT ON COLUMN migrated_payment.refund_completed_at_precision IS '환불 시각의 정밀도(안) [F-PAY-03·10]';
COMMENT ON COLUMN migrated_payment.refund_amount IS '환불 금액(원) [F-PAY-03·10]';
COMMENT ON COLUMN migrated_payment.content_hash IS '받은 내용의 해시. 같은 번호나 같은 원본이 다른 내용으로 오면 거절 [F-PAY-10]';
COMMENT ON COLUMN migrated_payment.created_at IS '생성 시각';
COMMENT ON COLUMN migrated_payment.updated_at IS '최종 변경 시각';

ALTER TABLE migrated_payment
    ADD CONSTRAINT uq_migpay_request UNIQUE (reflect_request_id);  -- 반영 요청 번호 하나에 한 건. 저장 결과 조회에도 씀
ALTER TABLE migrated_payment
    ADD CONSTRAINT uq_migpay_origin UNIQUE (tenant_id, source_system_id, legacy_payment_id);  -- 같은 원본은 한 번만 저장. 다른 반영 요청 번호로 동시에 와도 한 건만 생김
ALTER TABLE migrated_payment
    ADD CONSTRAINT ck_migpay_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식
ALTER TABLE migrated_payment
    ADD CONSTRAINT ck_migpay_code CHECK (
        source_system_id ~ '^[A-Z0-9_]{1,40}$' AND method_type ~ '^[A-Z0-9_]{1,20}$'
    );  -- 기존 시스템 식별값과 결제 수단 분류의 형식
ALTER TABLE migrated_payment
    ADD CONSTRAINT ck_migpay_status CHECK (
        status = 'SUCCEEDED'
    );  -- 완료된 결제만 저장
ALTER TABLE migrated_payment
    ADD CONSTRAINT ck_migpay_amount CHECK (
        amount > 0
    );  -- 0원 결제를 저장하지 않음
ALTER TABLE migrated_payment
    ADD CONSTRAINT ck_migpay_precision CHECK (
        closed_at_precision IN ('SECOND','DATE') AND (closed_at_precision = 'SECOND' OR (closed_at AT TIME ZONE 'Asia/Seoul')::time = '00:00') AND (refund_completed_at_precision IS NULL OR (refund_completed_at_precision IN ('SECOND','DATE') AND (refund_completed_at_precision = 'SECOND' OR (refund_completed_at AT TIME ZONE 'Asia/Seoul')::time = '00:00')))
    );  -- 허용된 정밀도만 저장. 날짜까지만 있는 시각은 한국 시간 0시
ALTER TABLE migrated_payment
    ADD CONSTRAINT ck_migpay_refund CHECK (
        (refund_completed_at IS NULL) = (refund_amount IS NULL) AND (refund_completed_at IS NULL) = (refund_completed_at_precision IS NULL) AND (refund_amount IS NULL OR (refund_amount > 0 AND refund_amount <= amount))
    );  -- 환불의 세 값은 함께 있거나 함께 없음. 환불 금액이 결제 금액을 넘지 않음
ALTER TABLE migrated_payment
    ADD CONSTRAINT ck_migpay_refund_order CHECK (
        refund_completed_at IS NULL OR refund_completed_at >= closed_at OR ((closed_at_precision = 'DATE' OR (refund_completed_at_precision IS NOT NULL AND refund_completed_at_precision = 'DATE')) AND (refund_completed_at AT TIME ZONE 'Asia/Seoul')::date >= (closed_at AT TIME ZONE 'Asia/Seoul')::date)
    );  -- 환불이 결제보다 빠르지 않음. 하나라도 날짜까지만 있으면 한국 날짜로 비교하고 같은 날은 받음

CREATE INDEX ix_migpay_user ON migrated_payment (user_id, closed_at DESC);  -- 내 결제 내역

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON migrated_payment
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
