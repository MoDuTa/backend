SET LOCAL lock_timeout = '5s';
-- D-PAY-27 다시 참여해 지자체 번호가 바뀌어도 같은 원본을 알아보게 기준을 기존 기관 식별값으로 바꾼다.
-- integration이 아직 기존 서비스 결제를 보내지 않고 첫 배포 전이라 채울 행이 없다
ALTER TABLE migrated_payment
    DROP CONSTRAINT uq_migpay_origin,
    DROP CONSTRAINT ck_migpay_code,
    ADD COLUMN legacy_org_id varchar(40) NOT NULL;

ALTER TABLE migrated_payment
    ADD CONSTRAINT uq_migpay_origin UNIQUE (legacy_org_id, source_system_id, legacy_payment_id);  -- 같은 원본은 한 번만 저장. 반영 요청 번호가 달라도, 지자체 번호가 바뀌어도, 두 요청이 동시에 와도 한 건
ALTER TABLE migrated_payment
    ADD CONSTRAINT ck_migpay_code CHECK (
        legacy_org_id ~ '^[A-Z0-9_]{1,40}$' AND source_system_id ~ '^[A-Z0-9_]{1,40}$' AND method_type ~ '^[A-Z0-9_]{1,20}$'
    );  -- 기존 기관·시스템 식별값과 결제 수단 분류의 형식

COMMENT ON COLUMN migrated_payment.legacy_org_id IS '기존 기관 식별값(legacyOrgId). 영문 대문자·숫자·밑줄 [F-PAY-10]';
COMMENT ON COLUMN migrated_payment.source_pass_id IS '기존 이용권 번호. 선택값 [F-PAY-10]';
COMMENT ON COLUMN migrated_payment.refund_completed_at_precision IS '환불 시각의 정밀도 [F-PAY-03·10]';
