-- 모두타 데이터베이스 설계안 · PostgreSQL
-- 사용법   새 DB 또는 비어 있는 대상 스키마에서 파일 전체를 단독으로 실행한다.
-- 주의     현재 운영 중인 DB의 변경 스크립트로 사용하지 않는다.
-- 범위     데이터 삭제, 계정 발급, 권한 부여, 외부 서비스 호출은 포함하지 않는다.
--          애플리케이션은 서비스 전용 계정(central_settlement_app)과 이 스키마만 사용한다.

BEGIN;

-- 모두타   /   Settlement · 정산   /   central_settlement
-- 기준  Settlement_ERD.md · 공통 API·DB 규격 5·7·10장
-- 업무 8개, 공통 1개(outbox_event). 다른 서비스의 번호는 참조값으로만 저장한다.
-- 같은 이름의 테이블이 이미 있으면 실패한다.

CREATE SCHEMA IF NOT EXISTS central_settlement;
SET LOCAL search_path TO central_settlement;

-- 01  업무 테이블

-- 3.1  지자체·정산월 하나의 정산 상태와 합계
CREATE TABLE monthly_settlement (
    tenant_id                           varchar(3) NOT NULL,
    settlement_month                    date NOT NULL,
    status                              varchar(20) DEFAULT 'OPEN' NOT NULL,
    revision                            bigint DEFAULT 0 NOT NULL,
    collect_count                       integer DEFAULT 0 NOT NULL,
    collect_amount                      bigint DEFAULT 0 NOT NULL,
    collect_card_amount                 bigint DEFAULT 0 NOT NULL,
    collect_mileage_amount              bigint DEFAULT 0 NOT NULL,
    refund_count                        integer DEFAULT 0 NOT NULL,
    refund_amount                       bigint DEFAULT 0 NOT NULL,
    refund_card_amount                  bigint DEFAULT 0 NOT NULL,
    refund_mileage_amount               bigint DEFAULT 0 NOT NULL,
    pending_refund_count                integer DEFAULT 0 NOT NULL,
    net_card_amount                     bigint,
    net_mileage_amount                  bigint,
    settlement_amount                   bigint,
    hold_reason                         varchar(30),
    hold_detail                         jsonb,
    hold_started_at                     timestamptz,
    closed_at                           timestamptz,
    last_compared_at                    timestamptz,
    ops_alerted_at                      timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_monthly_settlement PRIMARY KEY (tenant_id, settlement_month)
);
COMMENT ON TABLE monthly_settlement IS '지자체·정산월 하나의 정산 상태와 합계';
COMMENT ON COLUMN monthly_settlement.tenant_id IS '지자체 번호. 이벤트 본문의 값 [F-SET-01~05]';
COMMENT ON COLUMN monthly_settlement.settlement_month IS '정산월. KST 그달 1일 [F-SET-01~05]';
COMMENT ON COLUMN monthly_settlement.status IS '월 정산 상태 [F-SET-01~05]';
COMMENT ON COLUMN monthly_settlement.revision IS '반영 순번. 수납·환불·대기 환불이 이 달에 들어오거나 빠질 때마다 1씩 올림. 확정할 때 읽은 값과 비교 [F-SET-03·04·05]';
COMMENT ON COLUMN monthly_settlement.collect_count IS '반영한 수납 항목 건수 [F-SET-01~05]';
COMMENT ON COLUMN monthly_settlement.collect_amount IS '수납 항목 금액 합계(원) [F-SET-01~05]';
COMMENT ON COLUMN monthly_settlement.collect_card_amount IS '카드 결제액 합계(원) [F-SET-01~05]';
COMMENT ON COLUMN monthly_settlement.collect_mileage_amount IS '마일리지 사용액 합계(P). 이관분과 적립분을 나누지 않음(Mileage D-MIL-28) [F-SET-01~05]';
COMMENT ON COLUMN monthly_settlement.refund_count IS '반영한 환불 항목 건수. 대기 환불은 세지 않음 [F-SET-01~05]';
COMMENT ON COLUMN monthly_settlement.refund_amount IS '환불 금액 합계(원) [F-SET-01~05]';
COMMENT ON COLUMN monthly_settlement.refund_card_amount IS '카드 취소액 합계(원) [F-SET-01~05]';
COMMENT ON COLUMN monthly_settlement.refund_mileage_amount IS '마일리지 복구액 합계(P) [F-SET-01~05]';
COMMENT ON COLUMN monthly_settlement.pending_refund_count IS '이 달의 대기 환불 건수. 0이어야 확정(D-SET-14) [F-SET-03·04·05]';
COMMENT ON COLUMN monthly_settlement.net_card_amount IS '순카드 결제액(원). 확정할 때 저장. 음수일 수 있음 [F-SET-01·02·03]';
COMMENT ON COLUMN monthly_settlement.net_mileage_amount IS '순마일리지 사용액(P). 확정할 때 저장. 음수일 수 있음 [F-SET-01·02·03]';
COMMENT ON COLUMN monthly_settlement.settlement_amount IS '월 정산액(원). 확정할 때 저장. 음수일 수 있음 [F-SET-01·02·03]';
COMMENT ON COLUMN monthly_settlement.hold_reason IS '보류 사유. 보류일 때만 값이 있음 [F-SET-02·03]';
COMMENT ON COLUMN monthly_settlement.hold_detail IS '보류의 내용(F-SET-03 5단계). differences[](값이 다른 합계의 field·settlementValue·paymentValue), items[](값이 다르거나 payment에 없는 항목의 targetType·targetId·paymentItemId·amount·occurredAt·kind, 100건(안)까지), isTruncated. API-SET-02가 그대로 줌(D-SET-20). 개인정보 없음 [F-SET-02·03]';
COMMENT ON COLUMN monthly_settlement.hold_started_at IS '보류 시작 시각. 처음 보류로 바뀐 때의 값을 유지하고, 확정 뒤에도 남겨 둠 [F-SET-02·03]';
COMMENT ON COLUMN monthly_settlement.closed_at IS '확정 시각 [F-SET-01·02·03]';
COMMENT ON COLUMN monthly_settlement.last_compared_at IS 'payment 월 합계와 마지막으로 비교한 시각 [F-SET-03]';
COMMENT ON COLUMN monthly_settlement.ops_alerted_at IS '7일 알림(EV-COM-01)을 보낸 시각. 지자체와 달마다 한 번만 보내는 표시 [F-SET-03]';
COMMENT ON COLUMN monthly_settlement.created_at IS '생성 시각';
COMMENT ON COLUMN monthly_settlement.updated_at IS '최종 변경 시각';

-- 3.2  지자체·정산월의 항목 종류별 합계
CREATE TABLE monthly_item_total (
    tenant_id                           varchar(3) NOT NULL,
    settlement_month                    date NOT NULL,
    item_type                           varchar(20) NOT NULL,
    collect_count                       integer DEFAULT 0 NOT NULL,
    collect_amount                      bigint DEFAULT 0 NOT NULL,
    collect_card_amount                 bigint DEFAULT 0 NOT NULL,
    collect_mileage_amount              bigint DEFAULT 0 NOT NULL,
    refund_count                        integer DEFAULT 0 NOT NULL,
    refund_amount                       bigint DEFAULT 0 NOT NULL,
    refund_card_amount                  bigint DEFAULT 0 NOT NULL,
    refund_mileage_amount               bigint DEFAULT 0 NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_monthly_item_total PRIMARY KEY (tenant_id, settlement_month, item_type)
);
COMMENT ON TABLE monthly_item_total IS '지자체·정산월의 항목 종류별 합계';
COMMENT ON COLUMN monthly_item_total.tenant_id IS '지자체 번호 [F-SET-01·04·05]';
COMMENT ON COLUMN monthly_item_total.settlement_month IS '정산월. KST 그달 1일 [F-SET-01·04·05]';
COMMENT ON COLUMN monthly_item_total.item_type IS '항목 종류 [F-SET-01·04·05]';
COMMENT ON COLUMN monthly_item_total.collect_count IS '반영한 수납 항목 건수 [F-SET-01·04·05]';
COMMENT ON COLUMN monthly_item_total.collect_amount IS '수납 항목 금액 합계(원) [F-SET-01·04·05]';
COMMENT ON COLUMN monthly_item_total.collect_card_amount IS '카드 결제액 합계(원) [F-SET-01·04·05]';
COMMENT ON COLUMN monthly_item_total.collect_mileage_amount IS '마일리지 사용액 합계(P). 이관분과 적립분을 나누지 않음(Mileage D-MIL-28) [F-SET-01·04·05]';
COMMENT ON COLUMN monthly_item_total.refund_count IS '반영한 환불 항목 건수. 대기 환불은 세지 않음 [F-SET-01·04·05]';
COMMENT ON COLUMN monthly_item_total.refund_amount IS '환불 금액 합계(원) [F-SET-01·04·05]';
COMMENT ON COLUMN monthly_item_total.refund_card_amount IS '카드 취소액 합계(원) [F-SET-01·04·05]';
COMMENT ON COLUMN monthly_item_total.refund_mileage_amount IS '마일리지 복구액 합계(P) [F-SET-01·04·05]';
COMMENT ON COLUMN monthly_item_total.created_at IS '생성 시각';
COMMENT ON COLUMN monthly_item_total.updated_at IS '최종 변경 시각';

-- 3.3  반영한 수납 항목 하나
CREATE TABLE collection_item (
    payment_item_id                     varchar(40) NOT NULL,
    payment_id                          varchar(40) NOT NULL,
    tenant_id                           varchar(3) NOT NULL,
    item_type                           varchar(20) NOT NULL,
    closed_at                           timestamptz NOT NULL,
    settlement_month                    date NOT NULL,
    amount                              integer NOT NULL,
    card_amount                         integer NOT NULL,
    mileage_amount                      integer NOT NULL,
    refunded_card_amount                integer DEFAULT 0 NOT NULL,
    refunded_mileage_amount             integer DEFAULT 0 NOT NULL,
    source                              varchar(10) NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_collection_item PRIMARY KEY (payment_item_id)
);
COMMENT ON TABLE collection_item IS '반영한 수납 항목 하나';
COMMENT ON COLUMN collection_item.payment_item_id IS '항목 번호. payment가 발급 [F-SET-03·04·05]';
COMMENT ON COLUMN collection_item.payment_id IS '결제 번호. payment가 발급 [F-SET-03·04·05]';
COMMENT ON COLUMN collection_item.tenant_id IS '지자체 번호 [F-SET-01·02·04]';
COMMENT ON COLUMN collection_item.item_type IS '항목 종류 [F-SET-01·02·04]';
COMMENT ON COLUMN collection_item.closed_at IS '결제 종료 시각. payment가 성공을 확정한 시각 [F-SET-03·04]';
COMMENT ON COLUMN collection_item.settlement_month IS '정산월. 결제 종료 시각의 KST 달 1일 [F-SET-03·04]';
COMMENT ON COLUMN collection_item.amount IS '항목 금액(원) [F-SET-01~05]';
COMMENT ON COLUMN collection_item.card_amount IS '카드 결제액(원). 0원이면 전액 마일리지 결제 [F-SET-01~05]';
COMMENT ON COLUMN collection_item.mileage_amount IS '마일리지 사용액(P) [F-SET-01~05]';
COMMENT ON COLUMN collection_item.refunded_card_amount IS '이 항목에 반영한 카드 취소액 누계(원). 대기 환불은 넣지 않음 [F-SET-05]';
COMMENT ON COLUMN collection_item.refunded_mileage_amount IS '이 항목에 반영한 마일리지 복구액 누계(P). 대기 환불은 넣지 않음 [F-SET-05]';
COMMENT ON COLUMN collection_item.source IS '들어온 경로 [F-SET-03·04]';
COMMENT ON COLUMN collection_item.created_at IS '생성 시각';
COMMENT ON COLUMN collection_item.updated_at IS '최종 변경 시각';

-- 3.4  반영한 환불 항목 하나. 원 수납 항목 하나에 연결됨
CREATE TABLE refund_item (
    refund_id                           varchar(40) NOT NULL,
    payment_item_id                     varchar(40) NOT NULL,
    payment_id                          varchar(40) NOT NULL,
    tenant_id                           varchar(3) NOT NULL,
    item_type                           varchar(20) NOT NULL,
    completed_at                        timestamptz NOT NULL,
    settlement_month                    date NOT NULL,
    amount                              integer NOT NULL,
    card_cancel_amount                  integer NOT NULL,
    mileage_restore_amount              integer NOT NULL,
    source                              varchar(10) NOT NULL,
    was_pending                         boolean DEFAULT false NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_refund_item PRIMARY KEY (refund_id)
);
COMMENT ON TABLE refund_item IS '반영한 환불 항목 하나. 원 수납 항목 하나에 연결됨';
COMMENT ON COLUMN refund_item.refund_id IS '환불 번호. payment가 발급 [F-SET-03·05]';
COMMENT ON COLUMN refund_item.payment_item_id IS '원 결제의 항목 번호 [F-SET-04·05]';
COMMENT ON COLUMN refund_item.payment_id IS '원 결제 번호 [F-SET-04·05]';
COMMENT ON COLUMN refund_item.tenant_id IS '지자체 번호. 원 수납과 같은 값 [F-SET-01·02·05]';
COMMENT ON COLUMN refund_item.item_type IS '항목 종류. 원 수납과 같은 값 [F-SET-01·02·05]';
COMMENT ON COLUMN refund_item.completed_at IS '환불 완료 시각. payment가 완료를 확정한 시각 [F-SET-03·05]';
COMMENT ON COLUMN refund_item.settlement_month IS '정산월. 환불 완료 시각의 KST 달 1일. 원 수납의 달과 다를 수 있음 [F-SET-03·05]';
COMMENT ON COLUMN refund_item.amount IS '환불 금액(원) [F-SET-01·02·03·05]';
COMMENT ON COLUMN refund_item.card_cancel_amount IS '카드 취소액(원) [F-SET-01·02·03·05]';
COMMENT ON COLUMN refund_item.mileage_restore_amount IS '마일리지 복구액(P) [F-SET-01·02·03·05]';
COMMENT ON COLUMN refund_item.source IS '들어온 경로 [F-SET-03·05]';
COMMENT ON COLUMN refund_item.was_pending IS '대기 환불로 있다가 반영됐는지. 컬럼 이름은 과거 사실이라 is_ 대신 was_를 씀 [F-SET-04·05]';
COMMENT ON COLUMN refund_item.created_at IS '생성 시각';
COMMENT ON COLUMN refund_item.updated_at IS '최종 변경 시각';

-- 3.5  원 수납 항목보다 먼저 도착해 어떤 합계에도 넣지 않은 환불
CREATE TABLE pending_refund (
    refund_id                           varchar(40) NOT NULL,
    payment_item_id                     varchar(40) NOT NULL,
    payment_id                          varchar(40) NOT NULL,
    tenant_id                           varchar(3) NOT NULL,
    item_type                           varchar(20) NOT NULL,
    completed_at                        timestamptz NOT NULL,
    settlement_month                    date NOT NULL,
    amount                              integer NOT NULL,
    card_cancel_amount                  integer NOT NULL,
    mileage_restore_amount              integer NOT NULL,
    source                              varchar(10) NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_pending_refund PRIMARY KEY (refund_id)
);
COMMENT ON TABLE pending_refund IS '원 수납 항목보다 먼저 도착해 어떤 합계에도 넣지 않은 환불';
COMMENT ON COLUMN pending_refund.refund_id IS '환불 번호 [F-SET-03·04·05]';
COMMENT ON COLUMN pending_refund.payment_item_id IS '기다리는 원 결제의 항목 번호 [F-SET-04·05]';
COMMENT ON COLUMN pending_refund.payment_id IS '원 결제 번호 [F-SET-04·05]';
COMMENT ON COLUMN pending_refund.tenant_id IS '지자체 번호. 환불 완료에 담긴 값 [F-SET-03·05]';
COMMENT ON COLUMN pending_refund.item_type IS '항목 종류. 환불 완료에 담긴 값 [F-SET-05]';
COMMENT ON COLUMN pending_refund.completed_at IS '환불 완료 시각 [F-SET-03·05]';
COMMENT ON COLUMN pending_refund.settlement_month IS '정산월. 환불 완료 시각의 KST 달 1일 [F-SET-03·05]';
COMMENT ON COLUMN pending_refund.amount IS '환불 금액(원) [F-SET-05]';
COMMENT ON COLUMN pending_refund.card_cancel_amount IS '카드 취소액(원) [F-SET-05]';
COMMENT ON COLUMN pending_refund.mileage_restore_amount IS '마일리지 복구액(P) [F-SET-05]';
COMMENT ON COLUMN pending_refund.source IS '들어온 경로 [F-SET-03·05]';
COMMENT ON COLUMN pending_refund.created_at IS '생성 시각';
COMMENT ON COLUMN pending_refund.updated_at IS '최종 변경 시각';

-- 3.6  반영하지 않고 격리한 수납·환불 한 건
CREATE TABLE anomaly_case (
    anomaly_id                          bigint GENERATED ALWAYS AS IDENTITY NOT NULL,
    target_type                         varchar(20) NOT NULL,
    target_id                           varchar(40) NOT NULL,
    reason                              varchar(30) NOT NULL,
    payment_id                          varchar(40),
    payment_item_id                     varchar(40),
    tenant_id                           varchar(3),
    settlement_month                    date,
    received                            jsonb NOT NULL,
    source                              varchar(10) NOT NULL,
    first_seen_at                       timestamptz NOT NULL,
    last_seen_at                        timestamptz NOT NULL,
    seen_count                          integer DEFAULT 1 NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_anomaly_case PRIMARY KEY (anomaly_id)
);
COMMENT ON TABLE anomaly_case IS '반영하지 않고 격리한 수납·환불 한 건';
COMMENT ON COLUMN anomaly_case.anomaly_id IS '내부 순번 [F-SET-03·04·05·06]';
COMMENT ON COLUMN anomaly_case.target_type IS '격리한 대상의 종류 [F-SET-04·05·06]';
COMMENT ON COLUMN anomaly_case.target_id IS '대상 번호. 수납이면 항목 번호, 환불이면 환불 번호 [F-SET-04·05·06]';
COMMENT ON COLUMN anomaly_case.reason IS '격리 사유 [F-SET-04·05·06]';
COMMENT ON COLUMN anomaly_case.payment_id IS '받은 결제 번호(환불이면 원 결제 번호) [F-SET-04·05·06]';
COMMENT ON COLUMN anomaly_case.payment_item_id IS '받은 항목 번호(환불이면 원 항목 번호) [F-SET-04·05·06]';
COMMENT ON COLUMN anomaly_case.tenant_id IS '받은 지자체 번호. 형식이 틀리면 NULL로 두고 received에 원래 값을 남김 [F-SET-03·04·05·06]';
COMMENT ON COLUMN anomaly_case.settlement_month IS '받은 시각으로 구한 정산월. 구할 수 없으면 NULL [F-SET-03·04·05·06]';
COMMENT ON COLUMN anomaly_case.received IS '받은 값 그대로(번호, 시각, 금액). 회원 번호는 빼고 저장 [F-SET-04·05·06]';
COMMENT ON COLUMN anomaly_case.source IS '들어온 경로 [F-SET-03·04·05·06]';
COMMENT ON COLUMN anomaly_case.first_seen_at IS '처음 격리한 시각. 이때 EV-COM-01을 보냄 [F-SET-04·05·06]';
COMMENT ON COLUMN anomaly_case.last_seen_at IS '같은 대상·사유를 마지막으로 다시 받은 시각 [F-SET-04·05·06]';
COMMENT ON COLUMN anomaly_case.seen_count IS '같은 대상·사유를 받은 횟수 [F-SET-04·05·06]';
COMMENT ON COLUMN anomaly_case.created_at IS '생성 시각';
COMMENT ON COLUMN anomaly_case.updated_at IS '최종 변경 시각';

-- 3.7  지자체·정산월을 payment와 비교한 그날의 결과
CREATE TABLE reconciliation_result (
    tenant_id                           varchar(3) NOT NULL,
    settlement_month                    date NOT NULL,
    run_date                            date NOT NULL,
    outcome                             varchar(20) NOT NULL,
    hold_reason                         varchar(30),
    compare_count                       integer DEFAULT 1 NOT NULL,
    pay_collect_count                   integer,
    pay_collect_amount                  bigint,
    pay_collect_card_amount             bigint,
    pay_collect_mileage_amount          bigint,
    pay_refund_count                    integer,
    pay_refund_amount                   bigint,
    pay_refund_card_amount              bigint,
    pay_refund_mileage_amount           bigint,
    filled_collect_count                integer DEFAULT 0 NOT NULL,
    filled_refund_count                 integer DEFAULT 0 NOT NULL,
    compared_at                         timestamptz NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_reconciliation_result PRIMARY KEY (tenant_id, settlement_month, run_date)
);
COMMENT ON TABLE reconciliation_result IS '지자체·정산월을 payment와 비교한 그날의 결과';
COMMENT ON COLUMN reconciliation_result.tenant_id IS '지자체 번호 [F-SET-03]';
COMMENT ON COLUMN reconciliation_result.settlement_month IS '비교한 정산월 [F-SET-03]';
COMMENT ON COLUMN reconciliation_result.run_date IS '비교한 날(KST). 월 정산 스케줄과 매일 재확인이 도는 날 [F-SET-03]';
COMMENT ON COLUMN reconciliation_result.outcome IS '그날 마지막 비교의 결과 [F-SET-03]';
COMMENT ON COLUMN reconciliation_result.hold_reason IS '보류였으면 그 사유. monthly_settlement.hold_reason과 같은 코드 [F-SET-03]';
COMMENT ON COLUMN reconciliation_result.compare_count IS '그날 이 지자체·달을 비교한 횟수. pod 2개의 실행과 5분 뒤 다시 부르기를 모두 셈 [F-SET-03]';
COMMENT ON COLUMN reconciliation_result.pay_collect_count IS 'payment가 답한 수납 건수 [F-SET-03]';
COMMENT ON COLUMN reconciliation_result.pay_collect_amount IS 'payment가 답한 항목 금액 합계(원) [F-SET-03]';
COMMENT ON COLUMN reconciliation_result.pay_collect_card_amount IS 'payment가 답한 카드 결제액 합계(원) [F-SET-03]';
COMMENT ON COLUMN reconciliation_result.pay_collect_mileage_amount IS 'payment가 답한 마일리지 사용액 합계(P) [F-SET-03]';
COMMENT ON COLUMN reconciliation_result.pay_refund_count IS 'payment가 답한 환불 건수 [F-SET-03]';
COMMENT ON COLUMN reconciliation_result.pay_refund_amount IS 'payment가 답한 환불 금액 합계(원) [F-SET-03]';
COMMENT ON COLUMN reconciliation_result.pay_refund_card_amount IS 'payment가 답한 카드 취소액 합계(원) [F-SET-03]';
COMMENT ON COLUMN reconciliation_result.pay_refund_mileage_amount IS 'payment가 답한 마일리지 복구액 합계(P) [F-SET-03]';
COMMENT ON COLUMN reconciliation_result.filled_collect_count IS '그날 payment 항목 목록에서 채운 수납 건수 누계 [F-SET-03]';
COMMENT ON COLUMN reconciliation_result.filled_refund_count IS '그날 payment 항목 목록에서 채운 환불 건수 누계 [F-SET-03]';
COMMENT ON COLUMN reconciliation_result.compared_at IS '마지막으로 비교한 시각 [F-SET-03]';
COMMENT ON COLUMN reconciliation_result.created_at IS '생성 시각';
COMMENT ON COLUMN reconciliation_result.updated_at IS '최종 변경 시각';

-- 3.8  빠진 지자체를 확인할 정산월과, 월 정산을 모두 만든 시각
CREATE TABLE monthly_tenant_list (
    settlement_month                    date NOT NULL,
    saved_at                            timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_monthly_tenant_list PRIMARY KEY (settlement_month)
);
COMMENT ON TABLE monthly_tenant_list IS '빠진 지자체를 확인할 정산월과, 월 정산을 모두 만든 시각';
COMMENT ON COLUMN monthly_tenant_list.settlement_month IS '정산월. KST 그달 1일 [F-SET-03]';
COMMENT ON COLUMN monthly_tenant_list.saved_at IS 'payment의 지자체 목록에 있는 월 정산을 모두 만든 시각. 비어 있으면 아직 모두 만들지 못함 [F-SET-03]';
COMMENT ON COLUMN monthly_tenant_list.created_at IS '생성 시각';
COMMENT ON COLUMN monthly_tenant_list.updated_at IS '최종 변경 시각';

-- 02  유일 제약과 검사 제약

-- monthly_settlement
ALTER TABLE monthly_settlement
    ADD CONSTRAINT ck_mset_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식
ALTER TABLE monthly_settlement
    ADD CONSTRAINT ck_mset_month CHECK (
        EXTRACT(DAY FROM settlement_month) = 1
    );  -- 정산월은 그달 1일로만 저장
ALTER TABLE monthly_settlement
    ADD CONSTRAINT ck_mset_status CHECK (
        status IN ('OPEN','HOLD','CLOSED')
    );  -- 허용된 상태만 저장
ALTER TABLE monthly_settlement
    ADD CONSTRAINT ck_mset_collect CHECK (
        collect_count >= 0 AND collect_card_amount >= 0 AND collect_mileage_amount >= 0 AND collect_amount = collect_card_amount + collect_mileage_amount
    );  -- 수납 합계가 음수가 되지 않고 두 수단의 합과 같음
ALTER TABLE monthly_settlement
    ADD CONSTRAINT ck_mset_refund CHECK (
        refund_count >= 0 AND refund_card_amount >= 0 AND refund_mileage_amount >= 0 AND refund_amount = refund_card_amount + refund_mileage_amount
    );  -- 환불 합계가 음수가 되지 않고 두 몫의 합과 같음. 환불이 수납보다 커도 됨(D-SET-03)
ALTER TABLE monthly_settlement
    ADD CONSTRAINT ck_mset_pending CHECK (
        revision >= 0 AND pending_refund_count >= 0 AND (status <> 'CLOSED' OR pending_refund_count = 0)
    );  -- 대기 환불이 남은 달은 확정하지 못함
ALTER TABLE monthly_settlement
    ADD CONSTRAINT ck_mset_closed CHECK (
        (status = 'CLOSED') = (closed_at IS NOT NULL) AND (status = 'CLOSED') = (settlement_amount IS NOT NULL) AND (net_card_amount IS NULL) = (settlement_amount IS NULL) AND (net_mileage_amount IS NULL) = (settlement_amount IS NULL)
    );  -- 확정일 때만 확정 시각과 세 금액이 있음
ALTER TABLE monthly_settlement
    ADD CONSTRAINT ck_mset_net CHECK (
        settlement_amount IS NULL OR (net_card_amount = collect_card_amount - refund_card_amount AND net_mileage_amount = collect_mileage_amount - refund_mileage_amount AND settlement_amount = net_card_amount + net_mileage_amount)
    );  -- 확정한 세 금액이 산식과 같음. 오차 0원
ALTER TABLE monthly_settlement
    ADD CONSTRAINT ck_mset_hold CHECK (
        (status = 'HOLD') = (hold_reason IS NOT NULL) AND (hold_reason IS NULL OR hold_reason IN ('MISMATCH','PENDING_REFUND','NO_RESPONSE','NO_TENANT_LIST')) AND (status <> 'HOLD' OR hold_started_at IS NOT NULL) AND (status <> 'OPEN' OR hold_started_at IS NULL) AND (hold_detail IS NULL OR status = 'HOLD')
    );  -- 보류일 때만 사유가 있고 보류 시작 시각이 비지 않음. 집계 중으로 되돌아가지 않음

-- monthly_item_total
ALTER TABLE monthly_item_total
    ADD CONSTRAINT ck_mtot_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식
ALTER TABLE monthly_item_total
    ADD CONSTRAINT ck_mtot_type CHECK (
        item_type IN ('PASS','ARREARS')
    );  -- 허용된 항목 종류만 저장
ALTER TABLE monthly_item_total
    ADD CONSTRAINT ck_mtot_collect CHECK (
        collect_count >= 0 AND collect_card_amount >= 0 AND collect_mileage_amount >= 0 AND collect_amount = collect_card_amount + collect_mileage_amount
    );  -- 수납 합계가 음수가 되지 않고 두 수단의 합과 같음
ALTER TABLE monthly_item_total
    ADD CONSTRAINT ck_mtot_refund CHECK (
        refund_count >= 0 AND refund_card_amount >= 0 AND refund_mileage_amount >= 0 AND refund_amount = refund_card_amount + refund_mileage_amount
    );  -- 환불 합계가 음수가 되지 않고 두 몫의 합과 같음. 환불이 수납보다 커도 됨(D-SET-03)

-- collection_item
ALTER TABLE collection_item
    ADD CONSTRAINT uq_coll_origin UNIQUE (payment_item_id, payment_id, tenant_id, item_type);  -- 환불 항목이 원 수납의 결제 번호·지자체·항목 종류까지 함께 가리키게 하는 참조 대상
ALTER TABLE collection_item
    ADD CONSTRAINT ck_coll_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식
ALTER TABLE collection_item
    ADD CONSTRAINT ck_coll_month CHECK (
        EXTRACT(DAY FROM settlement_month) = 1
    );  -- 정산월은 그달 1일로만 저장
ALTER TABLE collection_item
    ADD CONSTRAINT ck_coll_month_kst CHECK (
        settlement_month = (date_trunc('month', closed_at AT TIME ZONE 'Asia/Seoul'))::date
    );  -- 정산월이 결제 종료 시각의 KST 달과 같음
ALTER TABLE collection_item
    ADD CONSTRAINT ck_coll_type CHECK (
        item_type IN ('PASS','ARREARS')
    );  -- 허용된 항목 종류만 저장
ALTER TABLE collection_item
    ADD CONSTRAINT ck_coll_split CHECK (
        amount > 0 AND card_amount >= 0 AND mileage_amount >= 0 AND card_amount + mileage_amount = amount
    );  -- 항목 금액이 두 수단의 합과 같음(F-SET-04 2단계). 0원 항목은 payment가 만들지 않음
ALTER TABLE collection_item
    ADD CONSTRAINT ck_coll_refunded CHECK (
        refunded_card_amount >= 0 AND refunded_card_amount <= card_amount AND refunded_mileage_amount >= 0 AND refunded_mileage_amount <= mileage_amount
    );  -- 누적 카드 취소액과 누적 마일리지 복구액이 각각 원 금액 이내
ALTER TABLE collection_item
    ADD CONSTRAINT ck_coll_source CHECK (
        source IN ('EVENT','RECON')
    );  -- 허용된 경로만 저장

-- refund_item
ALTER TABLE refund_item
    ADD CONSTRAINT ck_ref_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식
ALTER TABLE refund_item
    ADD CONSTRAINT ck_ref_month CHECK (
        EXTRACT(DAY FROM settlement_month) = 1
    );  -- 정산월은 그달 1일로만 저장
ALTER TABLE refund_item
    ADD CONSTRAINT ck_ref_month_kst CHECK (
        settlement_month = (date_trunc('month', completed_at AT TIME ZONE 'Asia/Seoul'))::date
    );  -- 정산월이 환불 완료 시각의 KST 달과 같음
ALTER TABLE refund_item
    ADD CONSTRAINT ck_ref_split CHECK (
        amount > 0 AND card_cancel_amount >= 0 AND mileage_restore_amount >= 0 AND card_cancel_amount + mileage_restore_amount = amount
    );  -- 환불 금액이 0원보다 크고 두 몫의 합과 같음(F-SET-05 1단계)
ALTER TABLE refund_item
    ADD CONSTRAINT ck_ref_source CHECK (
        source IN ('EVENT','RECON')
    );  -- 허용된 경로만 저장

-- pending_refund
ALTER TABLE pending_refund
    ADD CONSTRAINT ck_pend_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식
ALTER TABLE pending_refund
    ADD CONSTRAINT ck_pend_month CHECK (
        EXTRACT(DAY FROM settlement_month) = 1
    );  -- 정산월은 그달 1일로만 저장
ALTER TABLE pending_refund
    ADD CONSTRAINT ck_pend_month_kst CHECK (
        settlement_month = (date_trunc('month', completed_at AT TIME ZONE 'Asia/Seoul'))::date
    );  -- 정산월이 환불 완료 시각의 KST 달과 같음
ALTER TABLE pending_refund
    ADD CONSTRAINT ck_pend_type CHECK (
        item_type IN ('PASS','ARREARS')
    );  -- 허용된 항목 종류만 저장
ALTER TABLE pending_refund
    ADD CONSTRAINT ck_pend_split CHECK (
        amount > 0 AND card_cancel_amount >= 0 AND mileage_restore_amount >= 0 AND card_cancel_amount + mileage_restore_amount = amount
    );  -- 금액 확인(F-SET-05 1단계)을 통과한 환불만 대기로 둠
ALTER TABLE pending_refund
    ADD CONSTRAINT ck_pend_source CHECK (
        source IN ('EVENT','RECON')
    );  -- 허용된 경로만 저장

-- anomaly_case
ALTER TABLE anomaly_case
    ADD CONSTRAINT uq_anom_target UNIQUE (target_type, target_id, reason);  -- 같은 대상의 같은 사유는 한 건. 이벤트가 다시 오거나 pod 2개가 함께 격리해도 알림은 한 번
ALTER TABLE anomaly_case
    ADD CONSTRAINT ck_anom_tenant CHECK (
        tenant_id IS NULL OR tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식
ALTER TABLE anomaly_case
    ADD CONSTRAINT ck_anom_type CHECK (
        target_type IN ('COLLECTION','REFUND') AND source IN ('EVENT','RECON')
    );  -- 허용된 종류와 경로만 저장
ALTER TABLE anomaly_case
    ADD CONSTRAINT ck_anom_reason CHECK (
        reason IN ('VALUE_MISMATCH','INVALID_AMOUNT','CLOSED_MONTH','ORIGIN_MISMATCH','OVER_LIMIT')
    );  -- 허용된 사유만 저장
ALTER TABLE anomaly_case
    ADD CONSTRAINT ck_anom_seen CHECK (
        seen_count >= 1 AND last_seen_at >= first_seen_at AND (settlement_month IS NULL OR EXTRACT(DAY FROM settlement_month) = 1)
    );  -- 횟수와 시각의 앞뒤

-- reconciliation_result
ALTER TABLE reconciliation_result
    ADD CONSTRAINT ck_recon_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식
ALTER TABLE reconciliation_result
    ADD CONSTRAINT ck_recon_month CHECK (
        EXTRACT(DAY FROM settlement_month) = 1 AND run_date > settlement_month
    );  -- 정산월은 1일로 저장하고, 끝난 달만 비교
ALTER TABLE reconciliation_result
    ADD CONSTRAINT ck_recon_outcome CHECK (
        outcome IN ('CLOSED','HOLD','DEFERRED') AND (outcome = 'HOLD') = (hold_reason IS NOT NULL) AND (hold_reason IS NULL OR hold_reason IN ('MISMATCH','PENDING_REFUND','NO_RESPONSE','NO_TENANT_LIST'))
    );  -- 허용된 결과만 저장하고 보류일 때만 사유가 있음
ALTER TABLE reconciliation_result
    ADD CONSTRAINT ck_recon_pay CHECK (
        num_nulls(pay_collect_count, pay_collect_amount, pay_collect_card_amount, pay_collect_mileage_amount, pay_refund_count, pay_refund_amount, pay_refund_card_amount, pay_refund_mileage_amount) IN (0, 8) AND (outcome <> 'CLOSED' OR pay_collect_count IS NOT NULL)
    );  -- payment 합계는 여덟 값을 모두 받았거나 모두 비어 있음. 합계 없이 확정으로 기록하지 못함
ALTER TABLE reconciliation_result
    ADD CONSTRAINT ck_recon_count CHECK (
        compare_count >= 1 AND filled_collect_count >= 0 AND filled_refund_count >= 0
    );  -- 횟수와 건수의 범위

-- monthly_tenant_list
ALTER TABLE monthly_tenant_list
    ADD CONSTRAINT ck_mtl_month CHECK (
        EXTRACT(DAY FROM settlement_month) = 1
    );  -- 정산월은 그달 1일로만 저장
ALTER TABLE monthly_tenant_list
    ADD CONSTRAINT ck_mtl_saved CHECK (
        (saved_at AT TIME ZONE 'Asia/Seoul')::date >= (settlement_month + INTERVAL '1 month')::date
    );  -- 끝나지 않은 달을 완료로 바꾸지 못함

-- 03  외래 키(같은 스키마 안에서만)

ALTER TABLE monthly_item_total
    ADD CONSTRAINT fk_monthly_item_total_monthly_settlement FOREIGN KEY (tenant_id, settlement_month)
    REFERENCES monthly_settlement (tenant_id, settlement_month);  -- 항목 종류별 내역
ALTER TABLE collection_item
    ADD CONSTRAINT fk_collection_item_monthly_settlement FOREIGN KEY (tenant_id, settlement_month)
    REFERENCES monthly_settlement (tenant_id, settlement_month);  -- 수납이 속한 달
ALTER TABLE refund_item
    ADD CONSTRAINT fk_refund_item_collection_item FOREIGN KEY (payment_item_id, payment_id, tenant_id, item_type)
    REFERENCES collection_item (payment_item_id, payment_id, tenant_id, item_type);  -- 원 수납에 연결. 원 수납이 있고 결제 번호·지자체·항목 종류가 같은 환불만 반영
ALTER TABLE refund_item
    ADD CONSTRAINT fk_refund_item_monthly_settlement FOREIGN KEY (tenant_id, settlement_month)
    REFERENCES monthly_settlement (tenant_id, settlement_month);  -- 환불이 속한 달
ALTER TABLE pending_refund
    ADD CONSTRAINT fk_pending_refund_monthly_settlement FOREIGN KEY (tenant_id, settlement_month)
    REFERENCES monthly_settlement (tenant_id, settlement_month);  -- 대기 환불이 속한 달
ALTER TABLE reconciliation_result
    ADD CONSTRAINT fk_reconciliation_result_monthly_settlement FOREIGN KEY (tenant_id, settlement_month)
    REFERENCES monthly_settlement (tenant_id, settlement_month);  -- 비교한 월 정산

-- 04  색인

CREATE INDEX ix_mset_month ON monthly_settlement (settlement_month, status);  -- 중앙의 지자체별 월 목록과 상태별 합계(F-SET-02)
CREATE INDEX ix_mset_unclosed ON monthly_settlement (settlement_month)
    WHERE status <> 'CLOSED';  -- 매일 재확인할 보류·집계 중인 달 찾기(F-SET-03)
CREATE INDEX ix_coll_month ON collection_item (tenant_id, settlement_month, payment_item_id);  -- payment 항목 목록과 나눠 대조(F-SET-03 3단계)
CREATE INDEX ix_coll_payment ON collection_item (payment_id);  -- 결제 번호로 항목 찾기
CREATE INDEX ix_ref_month ON refund_item (tenant_id, settlement_month, refund_id);  -- payment 항목 목록과 나눠 대조(F-SET-03 3단계)
CREATE INDEX ix_ref_origin ON refund_item (payment_item_id);  -- 원 항목의 환불 목록
CREATE INDEX ix_pend_origin ON pending_refund (payment_item_id);  -- 수납을 반영할 때 그 항목을 기다리는 환불 찾기(F-SET-04 4단계)
CREATE INDEX ix_pend_month ON pending_refund (tenant_id, settlement_month);  -- 그 달에 남은 대기 환불의 원 수납을 payment 항목 목록에서 찾기(F-SET-03)
CREATE INDEX ix_anom_month ON anomaly_case (tenant_id, settlement_month);  -- 보류한 달의 이상 건 찾기
CREATE INDEX ix_anom_seen ON anomaly_case (first_seen_at DESC, anomaly_id DESC);  -- ROOT의 이상 건 목록. 처음 격리한 시각의 최신순으로 나눠 읽음(F-SET-06)
CREATE INDEX ix_recon_date ON reconciliation_result (run_date, outcome);  -- 그날의 지자체별 결과 보기

-- 05  공통 테이블(공통 API·DB 규격 10장). 쓰지 않는 공통 테이블은 만들지 않는다(Settlement_ERD.md 5장).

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

-- settlement 고유 트리거. 확정한 달을 바꾸지 못하게 하는 마지막 방어선(R-SET-03, NF-SET-05).
-- 평소에는 애플리케이션이 monthly_settlement의 조건을 건 갱신으로 먼저 막는다(Settlement_ERD.md 3.1).

CREATE FUNCTION guard_closed_settlement() RETURNS trigger
LANGUAGE plpgsql
AS $guard$
BEGIN
    IF OLD.status = 'CLOSED' THEN
        RAISE EXCEPTION '확정한 월 정산은 바꿀 수 없다: % %', OLD.tenant_id, OLD.settlement_month
            USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END;
$guard$;

CREATE TRIGGER trg_closed_guard BEFORE UPDATE ON monthly_settlement
    FOR EACH ROW EXECUTE FUNCTION guard_closed_settlement();

CREATE FUNCTION guard_closed_month() RETURNS trigger
LANGUAGE plpgsql
AS $guard$
DECLARE
    v_status varchar(20);
BEGIN
    SELECT status INTO v_status
      FROM central_settlement.monthly_settlement
     WHERE tenant_id = NEW.tenant_id AND settlement_month = NEW.settlement_month
       FOR NO KEY UPDATE;  -- FOR SHARE면 같은 달의 두 반영이 이어지는 갱신에서 교착
    IF v_status = 'CLOSED' THEN
        RAISE EXCEPTION '확정한 달에는 반영할 수 없다: % %', NEW.tenant_id, NEW.settlement_month
            USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END;
$guard$;

CREATE TRIGGER trg_closed_month BEFORE INSERT OR UPDATE ON monthly_item_total
    FOR EACH ROW EXECUTE FUNCTION guard_closed_month();
CREATE TRIGGER trg_closed_month BEFORE INSERT ON collection_item
    FOR EACH ROW EXECUTE FUNCTION guard_closed_month();
CREATE TRIGGER trg_closed_month BEFORE INSERT ON refund_item
    FOR EACH ROW EXECUTE FUNCTION guard_closed_month();
CREATE TRIGGER trg_closed_month BEFORE INSERT ON pending_refund
    FOR EACH ROW EXECUTE FUNCTION guard_closed_month();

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

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON monthly_settlement
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON monthly_item_total
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON collection_item
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON refund_item
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON pending_refund
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON anomaly_case
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON reconciliation_result
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON monthly_tenant_list
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON outbox_event
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();

COMMIT;
