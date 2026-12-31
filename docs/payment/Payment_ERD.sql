-- 모두타 데이터베이스 설계안 · PostgreSQL
-- 사용법   새 DB 또는 비어 있는 대상 스키마에서 파일 전체를 단독으로 실행한다.
-- 주의     현재 운영 중인 DB의 변경 스크립트로 사용하지 않는다.
-- 범위     데이터 삭제, 계정 발급, 권한 부여, 외부 서비스 호출은 포함하지 않는다.
--          애플리케이션은 서비스 전용 계정(central_payment_app)과 이 스키마만 사용한다.

BEGIN;

-- 모두타   /   Payment · 결제   /   central_payment
-- 기준  Payment_ERD.md · 공통 API·DB 규격 5·7·10장
-- 업무 6개, 공통 1개(outbox_event). 다른 서비스의 번호는 참조값으로만 저장한다.
-- 같은 이름의 테이블이 이미 있으면 실패한다.

CREATE SCHEMA IF NOT EXISTS central_payment;
SET LOCAL search_path TO central_payment;

-- 01  업무 테이블

-- 3.1  billing의 원 업무 하나에 대한 결제 한 건
CREATE TABLE payment (
    payment_id                          varchar(40) NOT NULL,
    source_type                         varchar(20) NOT NULL,
    source_id                           varchar(40) NOT NULL,
    tenant_id                           varchar(3) NOT NULL,
    user_id                             varchar(40) NOT NULL,
    amount                              integer NOT NULL,
    mileage_amount                      integer DEFAULT 0 NOT NULL,
    card_amount                         integer NOT NULL,
    request_seq                         bigint DEFAULT 0 NOT NULL,
    last_hold_seq                       bigint,
    mock_card                           varchar(40),
    status                              varchar(20) DEFAULT 'PENDING' NOT NULL,
    fail_reason                         varchar(30),
    expires_at                          timestamptz NOT NULL,
    approval_requested_at               timestamptz,
    closed_at                           timestamptz,
    check_count                         integer DEFAULT 0 NOT NULL,
    next_check_at                       timestamptz,
    late_check_at                       timestamptz,
    ops_alerted_at                      timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_payment PRIMARY KEY (payment_id)
);
COMMENT ON TABLE payment IS 'billing의 원 업무 하나에 대한 결제 한 건';
COMMENT ON COLUMN payment.payment_id IS '결제 번호. payment가 발급 [F-PAY-01~09]';
COMMENT ON COLUMN payment.source_type IS '원 업무 종류 [F-PAY-03·04·05·07]';
COMMENT ON COLUMN payment.source_id IS '원 업무 번호. billing의 구매 주문 번호 또는 미납 결제 요청 번호(Billing D-BIL-49) [F-PAY-05·07]';
COMMENT ON COLUMN payment.tenant_id IS '지자체 번호. billing이 준 값 [F-PAY-01·04·07·09]';
COMMENT ON COLUMN payment.user_id IS '회원 번호. billing이 준 값 [F-PAY-01·02·03·08]';
COMMENT ON COLUMN payment.amount IS '결제 금액(원). 항목 금액의 합 [F-PAY-01·05]';
COMMENT ON COLUMN payment.mileage_amount IS '마일리지 사용액(P). 가장 최근 승인 요청의 값 [F-PAY-01·08]';
COMMENT ON COLUMN payment.card_amount IS '카드 결제액(원). amount − mileage_amount [F-PAY-01·03·04·09]';
COMMENT ON COLUMN payment.request_seq IS '요청 차수. 승인 요청을 받을 때마다 1씩 올림 [F-PAY-01·02·07·08]';
COMMENT ON COLUMN payment.last_hold_seq IS 'mileage에 결제 보류를 마지막으로 요청한 차수. 요청한 적이 없으면 NULL. NULL이 아닐 때만 request_seq를 마일리지 마지막 차수로 내보냄(D-PAY-18) [F-PAY-01·02·07·08]';
COMMENT ON COLUMN payment.mock_card IS '시민이 고른 모의 카드 값. 결제 시뮬레이터에 넘긴 그대로 [F-PAY-01]';
COMMENT ON COLUMN payment.status IS '결제 상태 [F-PAY-01~05·07~09]';
COMMENT ON COLUMN payment.fail_reason IS '실패 사유. 실패일 때만 값이 있음 [F-PAY-01·07]';
COMMENT ON COLUMN payment.expires_at IS '유효 시각. 생성 시각 + 결제 화면 유효시간(3분) [F-PAY-01·02·05·07]';
COMMENT ON COLUMN payment.approval_requested_at IS '결제 시뮬레이터에 승인을 요청한 시각. 승인 중으로 바꾸는 갱신에서 함께 기록. 거래 없음 확정 대기시간의 기준 [F-PAY-01·07]';
COMMENT ON COLUMN payment.closed_at IS '종료 시각. 월 대사의 기준(D-PAY-03) [F-PAY-05·07·09]';
COMMENT ON COLUMN payment.check_count IS '거래 조회 확인 횟수. 거래 없음으로 끝낸 뒤의 재조회도 이어서 셈 [F-PAY-07]';
COMMENT ON COLUMN payment.next_check_at IS '다음 확인 시각. 승인 중일 때만 값이 있음 [F-PAY-07]';
COMMENT ON COLUMN payment.late_check_at IS '거래 없음으로 실패를 확정한 결제를 한 번 더 조회할 시각. 응답이 없으면 다음 재조회 시각으로 미루고, 조회를 마치면 NULL [F-PAY-07]';
COMMENT ON COLUMN payment.ops_alerted_at IS '확인 10회나 20분을 넘겨 운영 경보 요청을 보낸 시각. 한 번만 보내는 표시 [F-PAY-07]';
COMMENT ON COLUMN payment.created_at IS '생성 시각';
COMMENT ON COLUMN payment.updated_at IS '최종 변경 시각';

-- 3.2  결제 안의 이용권 하나 또는 미납 하나
CREATE TABLE payment_item (
    payment_item_id                     varchar(40) NOT NULL,
    payment_id                          varchar(40) NOT NULL,
    tenant_id                           varchar(3) NOT NULL,
    item_seq                            integer NOT NULL,
    item_type                           varchar(20) NOT NULL,
    source_item_id                      varchar(40) NOT NULL,
    amount                              integer NOT NULL,
    mileage_amount                      integer,
    card_amount                         integer,
    refunded_card_amount                integer DEFAULT 0 NOT NULL,
    refunded_mileage_amount             integer DEFAULT 0 NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_payment_item PRIMARY KEY (payment_item_id)
);
COMMENT ON TABLE payment_item IS '결제 안의 이용권 하나 또는 미납 하나';
COMMENT ON COLUMN payment_item.payment_item_id IS '항목 번호. payment가 발급 [F-PAY-05·06·09]';
COMMENT ON COLUMN payment_item.payment_id IS '결제 번호 [F-PAY-01·05·06]';
COMMENT ON COLUMN payment_item.tenant_id IS '지자체 번호. 결제와 같은 값 [F-PAY-04·09]';
COMMENT ON COLUMN payment_item.item_seq IS '결제 안의 순서(1부터). billing이 준 순서 그대로 저장. 마일리지를 나눌 때 금액이 같은 항목의 순서로 씀(D-PAY-05) [F-PAY-01·05]';
COMMENT ON COLUMN payment_item.item_type IS '항목 종류 [F-PAY-04·05·09]';
COMMENT ON COLUMN payment_item.source_item_id IS '원 업무 항목 번호. billing이 준 값. 이용권 구매면 구매 주문 번호, 미납 납부면 미납 번호(Billing D-BIL-49) [F-PAY-05]';
COMMENT ON COLUMN payment_item.amount IS '항목 금액(원) [F-PAY-01·05·06·09]';
COMMENT ON COLUMN payment_item.mileage_amount IS '이 항목의 마일리지 사용액(P). 승인 요청에서 나누기 전에는 NULL [F-PAY-01·06·09]';
COMMENT ON COLUMN payment_item.card_amount IS '이 항목의 카드 결제액(원). 나누기 전에는 NULL [F-PAY-01·06·09]';
COMMENT ON COLUMN payment_item.refunded_card_amount IS '카드 취소액 누계(원). 처리 중과 완료 환불의 카드 취소액을 더한 값(D-PAY-17·19) [F-PAY-06·07]';
COMMENT ON COLUMN payment_item.refunded_mileage_amount IS '마일리지 복구액 누계(P). 처리 중과 완료 환불의 마일리지 복구액을 더한 값(D-PAY-17·19) [F-PAY-06·07]';
COMMENT ON COLUMN payment_item.created_at IS '생성 시각';
COMMENT ON COLUMN payment_item.updated_at IS '최종 변경 시각';

-- 3.3  billing의 환불 요청 한 건
CREATE TABLE refund (
    refund_id                           varchar(40) NOT NULL,
    refund_reason_id                    varchar(80) NOT NULL,
    payment_id                          varchar(40) NOT NULL,
    payment_item_id                     varchar(40) NOT NULL,
    tenant_id                           varchar(3) NOT NULL,
    user_id                             varchar(40) NOT NULL,
    amount                              integer NOT NULL,
    card_cancel_amount                  integer NOT NULL,
    mileage_restore_amount              integer NOT NULL,
    status                              varchar(20) DEFAULT 'PROCESSING' NOT NULL,
    fail_reason                         varchar(30),
    decline_reason                      varchar(20),
    accepted_at                         timestamptz NOT NULL,
    cancel_requested_at                 timestamptz,
    completed_at                        timestamptz,
    failed_at                           timestamptz,
    check_count                         integer DEFAULT 0 NOT NULL,
    next_check_at                       timestamptz,
    ops_alerted_at                      timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_refund PRIMARY KEY (refund_id)
);
COMMENT ON TABLE refund IS 'billing의 환불 요청 한 건';
COMMENT ON COLUMN refund.refund_id IS '환불 번호. payment가 발급. 결제 시뮬레이터 취소의 멱등 키 [F-PAY-06·07·09]';
COMMENT ON COLUMN refund.refund_reason_id IS '환불 사유 번호. billing이 준 값. 이용권 환불이면 환불 시도 번호, 차액 환불이면 {대여 번호}:{확정 차수}:{시도 순번}(Billing D-BIL-49) [F-PAY-06·07]';
COMMENT ON COLUMN refund.payment_id IS '원 결제 번호 [F-PAY-06·09]';
COMMENT ON COLUMN refund.payment_item_id IS '원 결제의 항목 번호 [F-PAY-06·09]';
COMMENT ON COLUMN refund.tenant_id IS '지자체 번호. 원 결제와 같은 값 [F-PAY-04·09]';
COMMENT ON COLUMN refund.user_id IS '회원 번호. 원 결제의 값을 복사 [F-PAY-03]';
COMMENT ON COLUMN refund.amount IS '환불 금액(원) [F-PAY-03·06·09]';
COMMENT ON COLUMN refund.card_cancel_amount IS '카드 취소액(원). 접수할 때 정한 배분 [F-PAY-03·06·09]';
COMMENT ON COLUMN refund.mileage_restore_amount IS '마일리지 복구액(P). 접수할 때 정한 배분 [F-PAY-03·06·09]';
COMMENT ON COLUMN refund.status IS '환불 상태 [F-PAY-03·06·07]';
COMMENT ON COLUMN refund.fail_reason IS '실패 사유. EV-PAY-03에 담음 [F-PAY-06·07]';
COMMENT ON COLUMN refund.decline_reason IS '취소 거절 사유. 결제 시뮬레이터가 준 값 그대로. 실패일 때만 있고 받지 못했으면 NULL. EV-PAY-03에 담음(D-PAY-21) [F-PAY-06·07]';
COMMENT ON COLUMN refund.accepted_at IS '접수 시각 [F-PAY-06·07·09]';
COMMENT ON COLUMN refund.cancel_requested_at IS '결제 시뮬레이터에 취소를 마지막으로 요청한 시각. NULL이면 아직 요청하지 않음 [F-PAY-06·07]';
COMMENT ON COLUMN refund.completed_at IS '완료 시각. 카드 취소가 확정된 시각(카드 취소액이 0원이면 접수 시각). 월 대사와 하루 대조의 기준(D-PAY-03) [F-PAY-06·07·09]';
COMMENT ON COLUMN refund.failed_at IS '실패로 확정한 시각 [F-PAY-06·07]';
COMMENT ON COLUMN refund.check_count IS '거래 조회 확인 횟수 [F-PAY-07]';
COMMENT ON COLUMN refund.next_check_at IS '다음 확인 시각. 처리 중일 때만 값이 있음. 접수할 때는 접수 시각 + 1분 [F-PAY-07]';
COMMENT ON COLUMN refund.ops_alerted_at IS '확인 10회나 20분을 넘겨 운영 경보 요청을 보낸 시각 [F-PAY-07]';
COMMENT ON COLUMN refund.created_at IS '생성 시각';
COMMENT ON COLUMN refund.updated_at IS '최종 변경 시각';

-- 3.4  끝난 결제에 뒤늦게 확인된 승인을 취소한 기록
CREATE TABLE abnormal_cancel (
    payment_id                          varchar(40) NOT NULL,
    cancel_id                           varchar(40) NOT NULL,
    tenant_id                           varchar(3) NOT NULL,
    amount                              integer NOT NULL,
    detected_at                         timestamptz NOT NULL,
    cancel_requested_at                 timestamptz,
    result                              varchar(20) DEFAULT 'PENDING' NOT NULL,
    result_at                           timestamptz,
    decline_reason                      varchar(20),
    check_count                         integer DEFAULT 0 NOT NULL,
    next_check_at                       timestamptz,
    ops_alerted_at                      timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_abnormal_cancel PRIMARY KEY (payment_id)
);
COMMENT ON TABLE abnormal_cancel IS '끝난 결제에 뒤늦게 확인된 승인을 취소한 기록';
COMMENT ON COLUMN abnormal_cancel.payment_id IS '늦은 승인이 확인된 결제 번호 [F-PAY-07]';
COMMENT ON COLUMN abnormal_cancel.cancel_id IS '취소에 쓰는 번호. 환불 번호와 같은 방식으로 발급하지만 refund에는 넣지 않음(D-PAY-04) [F-PAY-07]';
COMMENT ON COLUMN abnormal_cancel.tenant_id IS '지자체 번호. 원 결제와 같은 값 [F-PAY-07]';
COMMENT ON COLUMN abnormal_cancel.amount IS '취소할 승인액(원). 그 결제의 카드 결제액 [F-PAY-07]';
COMMENT ON COLUMN abnormal_cancel.detected_at IS '늦은 승인을 발견한 시각 [F-PAY-07]';
COMMENT ON COLUMN abnormal_cancel.cancel_requested_at IS '취소를 마지막으로 요청한 시각 [F-PAY-07]';
COMMENT ON COLUMN abnormal_cancel.result IS '취소 결과 [F-PAY-07]';
COMMENT ON COLUMN abnormal_cancel.result_at IS '결과를 확정한 시각 [F-PAY-07]';
COMMENT ON COLUMN abnormal_cancel.decline_reason IS '취소 거절 사유. 결과가 거절일 때만 있고 받지 못했으면 NULL. 거절 경보의 본문에 담음(D-PAY-21) [F-PAY-07]';
COMMENT ON COLUMN abnormal_cancel.check_count IS '확인 횟수 [F-PAY-07]';
COMMENT ON COLUMN abnormal_cancel.next_check_at IS '다음 확인 시각. 결과가 PENDING일 때만 값이 있음 [F-PAY-07]';
COMMENT ON COLUMN abnormal_cancel.ops_alerted_at IS '결과를 모른 채 확인 10회나 20분을 넘겨 운영 경보 요청을 보낸 시각. 한 번만 보내는 표시(D-PAY-20) [F-PAY-07]';
COMMENT ON COLUMN abnormal_cancel.created_at IS '생성 시각';
COMMENT ON COLUMN abnormal_cancel.updated_at IS '최종 변경 시각';

-- 3.5  결제·환불·이상 취소의 상태 변경 이력
CREATE TABLE status_history (
    history_id                          bigint GENERATED ALWAYS AS IDENTITY NOT NULL,
    target_type                         varchar(20) NOT NULL,
    target_id                           varchar(40) NOT NULL,
    tenant_id                           varchar(3) NOT NULL,
    from_status                         varchar(20),
    to_status                           varchar(20) NOT NULL,
    actor_type                          varchar(20) NOT NULL,
    actor_id                            varchar(40),
    occurred_at                         timestamptz NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_status_history PRIMARY KEY (history_id)
);
COMMENT ON TABLE status_history IS '결제·환불·이상 취소의 상태 변경 이력';
COMMENT ON COLUMN status_history.history_id IS '이력 순번. 바깥에 내보내지 않음';
COMMENT ON COLUMN status_history.target_type IS '대상 종류 [F-PAY-01·02·05·06·07]';
COMMENT ON COLUMN status_history.target_id IS '결제 번호, 환불 번호 또는 이상 취소의 결제 번호 [F-PAY-01·02·05·06·07]';
COMMENT ON COLUMN status_history.tenant_id IS '지자체 번호';
COMMENT ON COLUMN status_history.from_status IS '이전 상태. 처음 만들 때는 NULL [F-PAY-01·02·05·06·07]';
COMMENT ON COLUMN status_history.to_status IS '바뀐 상태 [F-PAY-01·02·05·06·07]';
COMMENT ON COLUMN status_history.actor_type IS '처리 주체 [F-PAY-01·02·05·06·07]';
COMMENT ON COLUMN status_history.actor_id IS '시민이면 회원 번호. 서비스와 시스템이면 NULL [F-PAY-01·02]';
COMMENT ON COLUMN status_history.occurred_at IS '상태가 바뀐 시각 [F-PAY-01·02·05·06·07]';
COMMENT ON COLUMN status_history.created_at IS '생성 시각';
COMMENT ON COLUMN status_history.updated_at IS '최종 변경 시각';

-- 3.6  지자체가 모두타로 옮겨 오기 전에 기존 서비스에서 끝난 결제 한 건
CREATE TABLE migrated_payment (
    payment_id                          varchar(40) NOT NULL,
    reflect_request_id                  varchar(40) NOT NULL,
    tenant_id                           varchar(3) NOT NULL,
    user_id                             varchar(40) NOT NULL,
    legacy_org_id                       varchar(40) NOT NULL,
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
COMMENT ON COLUMN migrated_payment.legacy_org_id IS '기존 기관 식별값(legacyOrgId). 영문 대문자·숫자·밑줄 [F-PAY-10]';
COMMENT ON COLUMN migrated_payment.source_system_id IS '기존 시스템 식별값. 영문 대문자·숫자·밑줄 [F-PAY-10]';
COMMENT ON COLUMN migrated_payment.legacy_payment_id IS '기존 결제 번호 [F-PAY-10]';
COMMENT ON COLUMN migrated_payment.source_pass_id IS '기존 이용권 번호. 선택값 [F-PAY-10]';
COMMENT ON COLUMN migrated_payment.product_name IS '상품 이름 [F-PAY-03·10]';
COMMENT ON COLUMN migrated_payment.amount IS '실제로 낸 금액(원) [F-PAY-03·10]';
COMMENT ON COLUMN migrated_payment.closed_at IS '결제 시각. 원본이 날짜까지만 있으면 그날 한국 시간 0시 [F-PAY-03·10]';
COMMENT ON COLUMN migrated_payment.closed_at_precision IS '결제 시각의 정밀도 [F-PAY-03·10]';
COMMENT ON COLUMN migrated_payment.legacy_method IS '지자체가 적은 결제 수단 [F-PAY-03·10]';
COMMENT ON COLUMN migrated_payment.method_type IS '기존 결제 수단의 공통 분류. 값 목록은 미정(7장) [F-PAY-03·10]';
COMMENT ON COLUMN migrated_payment.status IS '결제 상태. 늘 성공. 환불한 결제도 같음 [F-PAY-03·10]';
COMMENT ON COLUMN migrated_payment.refund_completed_at IS '환불 시각. 환불한 결제만. 원본이 날짜까지만 있으면 그날 한국 시간 0시 [F-PAY-03·10]';
COMMENT ON COLUMN migrated_payment.refund_completed_at_precision IS '환불 시각의 정밀도 [F-PAY-03·10]';
COMMENT ON COLUMN migrated_payment.refund_amount IS '환불 금액(원) [F-PAY-03·10]';
COMMENT ON COLUMN migrated_payment.content_hash IS '받은 내용의 해시. 같은 번호나 같은 원본이 다른 내용으로 오면 거절 [F-PAY-10]';
COMMENT ON COLUMN migrated_payment.created_at IS '생성 시각';
COMMENT ON COLUMN migrated_payment.updated_at IS '최종 변경 시각';

-- 02  유일 제약과 검사 제약

-- payment
ALTER TABLE payment
    ADD CONSTRAINT uq_payment_source UNIQUE (source_type, source_id);  -- 원 업무 번호 하나에 결제 하나. pod 2개에서 billing의 재호출이 겹쳐도 한 건만 생김
ALTER TABLE payment
    ADD CONSTRAINT uq_payment_tenant UNIQUE (payment_id, tenant_id);  -- 항목·환불·이상 취소의 지자체 번호를 결제와 같게 묶는 FK의 대상
ALTER TABLE payment
    ADD CONSTRAINT ck_payment_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식
ALTER TABLE payment
    ADD CONSTRAINT ck_payment_source_type CHECK (
        source_type IN ('PASS_PURCHASE','ARREARS_PAYMENT')
    );  -- 허용된 원 업무 종류만 저장
ALTER TABLE payment
    ADD CONSTRAINT ck_payment_amount CHECK (
        amount > 0
    );  -- 0원 결제를 만들지 않음
ALTER TABLE payment
    ADD CONSTRAINT ck_payment_split CHECK (
        mileage_amount >= 0 AND card_amount >= 0 AND mileage_amount + card_amount = amount
    );  -- 두 수단의 합이 결제 금액과 같고 카드액이 음수가 되지 않음
ALTER TABLE payment
    ADD CONSTRAINT ck_payment_status CHECK (
        status IN ('PENDING','APPROVING','SUCCEEDED','FAILED','CANCELED','EXPIRED')
    );  -- 허용된 상태만 저장
ALTER TABLE payment
    ADD CONSTRAINT ck_payment_count CHECK (
        request_seq >= 0 AND check_count >= 0
    );  -- 차수와 횟수가 음수가 되지 않음
ALTER TABLE payment
    ADD CONSTRAINT ck_payment_hold_seq CHECK (
        last_hold_seq IS NULL OR (last_hold_seq >= 1 AND last_hold_seq <= request_seq)
    );  -- 보류 차수가 요청 차수를 넘지 않음
ALTER TABLE payment
    ADD CONSTRAINT ck_payment_hold_used CHECK (
        mileage_amount = 0 OR (last_hold_seq IS NOT NULL AND last_hold_seq = request_seq)
    );  -- 마일리지를 쓰는 요청은 그 차수로 보류를 요청한 기록이 있음. 보류 기록 없이 사용액만 남은 채 종료되지 않음
ALTER TABLE payment
    ADD CONSTRAINT ck_payment_closed CHECK (
        (status IN ('SUCCEEDED','FAILED','CANCELED','EXPIRED')) = (closed_at IS NOT NULL)
    );  -- 결제 종료에만 종료 시각이 있음. 월 대사에서 빠지는 성공 결제가 없음
ALTER TABLE payment
    ADD CONSTRAINT ck_payment_fail CHECK (
        (status = 'FAILED') = (fail_reason IS NOT NULL) AND (fail_reason IS NULL OR fail_reason IN ('DECLINED','NO_TRANSACTION'))
    );  -- 실패에만 사유가 있고 허용된 사유만 저장
ALTER TABLE payment
    ADD CONSTRAINT ck_payment_approving CHECK (
        (status = 'APPROVING') = (next_check_at IS NOT NULL) AND (status NOT IN ('APPROVING','FAILED') OR (card_amount > 0 AND mock_card IS NOT NULL AND approval_requested_at IS NOT NULL AND request_seq >= 1))
    );  -- 승인 중이면 다음 확인 시각이 꼭 있어 확인에서 빠지지 않음. 승인 중과 실패는 카드 승인을 요청한 결제뿐
ALTER TABLE payment
    ADD CONSTRAINT ck_payment_succeeded CHECK (
        status <> 'SUCCEEDED' OR (request_seq >= 1 AND (card_amount = 0 OR (mock_card IS NOT NULL AND approval_requested_at IS NOT NULL)))
    );  -- 성공은 승인 요청을 받은 결제뿐. 카드 결제액이 있으면 승인을 요청한 기록이 있음
ALTER TABLE payment
    ADD CONSTRAINT ck_payment_unapproved CHECK (
        status NOT IN ('PENDING','CANCELED','EXPIRED') OR approval_requested_at IS NULL
    );  -- 승인을 요청한 결제는 결제 대기로 돌아가거나 사용자 취소·만료로 끝나지 않음
ALTER TABLE payment
    ADD CONSTRAINT ck_payment_late CHECK (
        late_check_at IS NULL OR (status = 'FAILED' AND fail_reason IS NOT NULL AND fail_reason = 'NO_TRANSACTION')
    );  -- 늦은 승인 재조회는 거래 없음으로 실패한 결제에만

-- payment_item
ALTER TABLE payment_item
    ADD CONSTRAINT uq_item_seq UNIQUE (payment_id, item_seq);  -- 한 결제 안에서 순서가 겹치지 않음. 결제의 항목 조회에도 씀
ALTER TABLE payment_item
    ADD CONSTRAINT uq_item_source UNIQUE (payment_id, source_item_id);  -- 같은 원 업무 항목이 한 결제에 두 번 들어가지 않음(F-PAY-05 E1의 입력 비교 기준)
ALTER TABLE payment_item
    ADD CONSTRAINT uq_item_scope UNIQUE (payment_item_id, payment_id, tenant_id);  -- 환불이 가리킨 항목이 그 결제의 항목인지 묶는 FK의 대상
ALTER TABLE payment_item
    ADD CONSTRAINT ck_item_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식
ALTER TABLE payment_item
    ADD CONSTRAINT ck_item_type CHECK (
        item_type IN ('PASS','ARREARS')
    );  -- 허용된 항목 종류만 저장
ALTER TABLE payment_item
    ADD CONSTRAINT ck_item_amount CHECK (
        amount > 0 AND item_seq >= 1
    );  -- 0원 항목을 만들지 않고 순서는 1부터
ALTER TABLE payment_item
    ADD CONSTRAINT ck_item_split CHECK (
        (mileage_amount IS NULL) = (card_amount IS NULL) AND (mileage_amount IS NULL OR (mileage_amount >= 0 AND card_amount >= 0 AND mileage_amount + card_amount = amount))
    );  -- 나누기 전에는 둘 다 비고, 나눈 뒤에는 합이 항목 금액과 같으며 카드액이 음수가 되지 않음. 한쪽만 빈 값은 막음
ALTER TABLE payment_item
    ADD CONSTRAINT ck_item_refund_card CHECK (
        refunded_card_amount >= 0 AND refunded_card_amount <= COALESCE(card_amount, 0)
    );  -- 카드 취소 누계가 이 항목의 카드 결제액을 넘지 않음
ALTER TABLE payment_item
    ADD CONSTRAINT ck_item_refund_mileage CHECK (
        refunded_mileage_amount >= 0 AND refunded_mileage_amount <= COALESCE(mileage_amount, 0)
    );  -- 마일리지 복구 누계가 이 항목의 마일리지 사용액을 넘지 않음

-- refund
ALTER TABLE refund
    ADD CONSTRAINT uq_refund_reason UNIQUE (refund_reason_id);  -- 환불 사유 번호 하나에 환불 하나. billing의 재호출이 겹쳐도 한 건만 생김
ALTER TABLE refund
    ADD CONSTRAINT ck_refund_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식
ALTER TABLE refund
    ADD CONSTRAINT ck_refund_split CHECK (
        amount > 0 AND card_cancel_amount >= 0 AND mileage_restore_amount >= 0 AND card_cancel_amount + mileage_restore_amount = amount
    );  -- 두 몫의 합이 환불 금액과 같음
ALTER TABLE refund
    ADD CONSTRAINT ck_refund_status CHECK (
        status IN ('PROCESSING','COMPLETED','FAILED')
    );  -- 허용된 상태만 저장
ALTER TABLE refund
    ADD CONSTRAINT ck_refund_closed CHECK (
        (status = 'COMPLETED') = (completed_at IS NOT NULL) AND (status = 'FAILED') = (failed_at IS NOT NULL) AND (status = 'FAILED') = (fail_reason IS NOT NULL) AND (fail_reason IS NULL OR fail_reason = 'CANCEL_DECLINED')
    );  -- 완료에만 완료 시각이, 실패에만 실패 시각과 사유가 있음. 대조에서 빠지는 완료 환불이 없음
ALTER TABLE refund
    ADD CONSTRAINT ck_refund_decline CHECK (
        decline_reason IS NULL OR (status = 'FAILED' AND decline_reason IN ('NOT_APPROVED','OVER_AMOUNT','ANOMALY'))
    );  -- 취소 거절 사유는 실패한 환불에만 있고 허용된 값만 저장
ALTER TABLE refund
    ADD CONSTRAINT ck_refund_check CHECK (
        (status = 'PROCESSING') = (next_check_at IS NOT NULL) AND check_count >= 0
    );  -- 처리 중이면 다음 확인 시각이 꼭 있어 취소 요청과 확인에서 빠지지 않음
ALTER TABLE refund
    ADD CONSTRAINT ck_refund_card CHECK (
        (card_cancel_amount > 0 OR (status = 'COMPLETED' AND cancel_requested_at IS NULL AND completed_at IS NOT NULL AND completed_at = accepted_at)) AND (status = 'PROCESSING' OR card_cancel_amount = 0 OR cancel_requested_at IS NOT NULL)
    );  -- 카드 취소액이 0원이면 취소 요청 없이 접수 시각에 완료. 카드 취소액이 있으면 취소를 요청한 뒤에만 완료·실패

-- abnormal_cancel
ALTER TABLE abnormal_cancel
    ADD CONSTRAINT uq_abnormal_cancel_id UNIQUE (cancel_id);  -- 취소 번호가 겹치지 않음
ALTER TABLE abnormal_cancel
    ADD CONSTRAINT ck_abnormal_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식
ALTER TABLE abnormal_cancel
    ADD CONSTRAINT ck_abnormal_result CHECK (
        amount > 0 AND result IN ('PENDING','CANCELED','REJECTED')
    );  -- 허용된 결과만 저장
ALTER TABLE abnormal_cancel
    ADD CONSTRAINT ck_abnormal_closed CHECK (
        (result = 'PENDING') = (result_at IS NULL) AND (result = 'PENDING') = (next_check_at IS NOT NULL) AND (result = 'PENDING' OR cancel_requested_at IS NOT NULL) AND check_count >= 0
    );  -- 결과를 모르는 동안에는 다음 확인 시각이 꼭 있어 취소 요청과 확인에서 빠지지 않음. 취소를 요청한 뒤에만 결과를 확정
ALTER TABLE abnormal_cancel
    ADD CONSTRAINT ck_abnormal_decline CHECK (
        decline_reason IS NULL OR (result = 'REJECTED' AND decline_reason IN ('NOT_APPROVED','OVER_AMOUNT','ANOMALY'))
    );  -- 취소 거절 사유는 거절된 이상 취소에만 있고 허용된 값만 저장

-- status_history
ALTER TABLE status_history
    ADD CONSTRAINT ck_history_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식
ALTER TABLE status_history
    ADD CONSTRAINT ck_history_type CHECK (
        target_type IN ('PAYMENT','REFUND','ABNORMAL_CANCEL') AND actor_type IN ('CITIZEN','BILLING','SYSTEM')
    );  -- 허용된 값만 저장
ALTER TABLE status_history
    ADD CONSTRAINT ck_history_actor CHECK (
        (actor_type = 'CITIZEN') = (actor_id IS NOT NULL)
    );  -- 시민이 처리한 줄에만 회원 번호가 있고, 시민이 처리한 줄에는 꼭 있음

-- migrated_payment
ALTER TABLE migrated_payment
    ADD CONSTRAINT uq_migpay_request UNIQUE (reflect_request_id);  -- 반영 요청 번호 하나에 한 건. 저장 결과 조회에도 씀
ALTER TABLE migrated_payment
    ADD CONSTRAINT uq_migpay_origin UNIQUE (legacy_org_id, source_system_id, legacy_payment_id);  -- 같은 원본은 한 번만 저장. 반영 요청 번호가 달라도, 지자체 번호가 바뀌어도, 두 요청이 동시에 와도 한 건
ALTER TABLE migrated_payment
    ADD CONSTRAINT ck_migpay_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식
ALTER TABLE migrated_payment
    ADD CONSTRAINT ck_migpay_code CHECK (
        legacy_org_id ~ '^[A-Z0-9_]{1,40}$' AND source_system_id ~ '^[A-Z0-9_]{1,40}$' AND method_type ~ '^[A-Z0-9_]{1,20}$'
    );  -- 기존 기관·시스템 식별값과 결제 수단 분류의 형식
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

-- 03  외래 키(같은 스키마 안에서만)

ALTER TABLE payment_item
    ADD CONSTRAINT fk_payment_item_payment FOREIGN KEY (payment_id, tenant_id)
    REFERENCES payment (payment_id, tenant_id);  -- 결제의 항목. 결제 없는 항목이 생기지 않고 항목의 지자체 번호가 결제와 같음. 삭제는 보존 기간이 끝난 결제와 함께(6장)
ALTER TABLE refund
    ADD CONSTRAINT fk_refund_payment FOREIGN KEY (payment_id)
    REFERENCES payment (payment_id);  -- 원 결제. 원 결제 없는 환불이 생기지 않음
ALTER TABLE refund
    ADD CONSTRAINT fk_refund_payment_item FOREIGN KEY (payment_item_id, payment_id, tenant_id)
    REFERENCES payment_item (payment_item_id, payment_id, tenant_id);  -- 환불 대상 항목. 항목 단위로 환불을 묶음. 다른 결제의 항목이나 다른 지자체 번호로 환불이 생기지 않음
ALTER TABLE abnormal_cancel
    ADD CONSTRAINT fk_abnormal_cancel_payment FOREIGN KEY (payment_id, tenant_id)
    REFERENCES payment (payment_id, tenant_id);  -- 이상 취소. 원 결제 없는 이상 취소가 생기지 않고 지자체 번호가 결제와 같음

-- 04  색인

CREATE INDEX ix_payment_user ON payment (user_id, created_at DESC);  -- 내 결제 내역
CREATE INDEX ix_payment_tenant ON payment (tenant_id, created_at DESC);  -- 지자체 결제 내역
CREATE INDEX ix_payment_month ON payment (tenant_id, closed_at)
    WHERE status = 'SUCCEEDED';  -- 월 합계와 항목 목록
CREATE INDEX ix_payment_expire ON payment (expires_at)
    WHERE status = 'PENDING';  -- 만료 처리(F-PAY-07 1단계)
CREATE INDEX ix_payment_check ON payment (next_check_at)
    WHERE status = 'APPROVING';  -- 승인 확인(F-PAY-07 2단계)
CREATE INDEX ix_payment_late ON payment (late_check_at)
    WHERE late_check_at IS NOT NULL;  -- 늦은 승인 재조회(F-PAY-07 E2)
CREATE INDEX ix_refund_payment ON refund (payment_id);  -- 결제별 환불 목록
CREATE INDEX ix_refund_tenant ON refund (tenant_id, accepted_at DESC);  -- 지자체 환불 내역(F-PAY-04)
CREATE INDEX ix_refund_month ON refund (tenant_id, completed_at)
    WHERE status = 'COMPLETED';  -- 월 합계와 하루 환불 대조
CREATE INDEX ix_refund_check ON refund (next_check_at)
    WHERE status = 'PROCESSING';  -- 취소 요청과 취소 확인(F-PAY-07 3·4단계)
CREATE INDEX ix_abnormal_check ON abnormal_cancel (next_check_at)
    WHERE result = 'PENDING';  -- 취소 요청과 확인(F-PAY-07 E2)
CREATE INDEX ix_history_target ON status_history (target_type, target_id, occurred_at);  -- 대상별 이력 조회
CREATE INDEX ix_migpay_user ON migrated_payment (user_id, closed_at DESC);  -- 내 결제 내역

-- 05  공통 테이블(공통 API·DB 규격 10장). 쓰지 않는 공통 테이블은 만들지 않는다(Payment_ERD.md 5장).

CREATE TABLE outbox_event (
    event_id                            uuid NOT NULL,
    event_type                          varchar(60) NOT NULL,
    schema_version                      integer NOT NULL,
    topic                               varchar(120) NOT NULL,
    message_key                         varchar(80) NOT NULL,
    tenant_id                           varchar(3),
    payload                             jsonb NOT NULL,
    occurred_at                         timestamptz NOT NULL,
    status                              varchar(20) NOT NULL,
    attempt_count                       integer NOT NULL,
    next_attempt_at                     timestamptz,
    sent_at                             timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_outbox_event PRIMARY KEY (event_id)
);
COMMENT ON TABLE outbox_event IS '보낼 이벤트. 업무 변경과 같은 트랜잭션에서 넣는다';
ALTER TABLE outbox_event
    ADD CONSTRAINT ck_outbox_status CHECK (
        status IN ('PENDING', 'SENT', 'FAILED') AND attempt_count >= 0
        AND (tenant_id IS NULL OR tenant_id ~ '^[0-9]{3}$')
    );
CREATE INDEX ix_outbox_pending ON outbox_event (next_attempt_at)
    WHERE status = 'PENDING';

-- 06  updated_at 보완 트리거. 애플리케이션이 updated_at을 바꾸지 않고 다른 값만 바꿨을 때 채운다.

CREATE FUNCTION touch_updated_at() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog
AS $touch$
BEGIN
    IF NEW.updated_at IS NOT DISTINCT FROM OLD.updated_at AND NEW IS DISTINCT FROM OLD THEN
        NEW.updated_at := statement_timestamp();
    END IF;
    RETURN NEW;
END;
$touch$;

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON payment
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON payment_item
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON refund
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON abnormal_cancel
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON status_history
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON migrated_payment
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON outbox_event
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();

COMMIT;
