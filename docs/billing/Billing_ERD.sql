-- 모두타 데이터베이스 설계안 · PostgreSQL
-- 사용법   새 DB 또는 비어 있는 대상 스키마에서 파일 전체를 단독으로 실행한다.
-- 주의     현재 운영 중인 DB의 변경 스크립트로 사용하지 않는다.
-- 범위     데이터 삭제, 계정 발급, 권한 부여, 외부 서비스 호출은 포함하지 않는다.
--          애플리케이션은 서비스 전용 계정(central_billing_app)과 이 스키마만 사용한다.

BEGIN;

-- 모두타   /   Billing · 청구   /   central_billing
-- 기준  Billing_ERD.md · 공통 API·DB 규격 5·7·10장
-- 업무 25개, 공통 1개(outbox_event). 다른 서비스의 번호는 참조값으로만 저장한다.
-- 같은 이름의 테이블이 이미 있으면 실패한다.

CREATE SCHEMA IF NOT EXISTS central_billing;
SET LOCAL search_path TO central_billing;

-- 01  업무 테이블

-- 3.1  회원 한 명의 청구 상태. 회원 단위 처리의 잠금 대상
CREATE TABLE member (
    user_id                             varchar(40) NOT NULL,
    unpaid_count                        integer DEFAULT 0 NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_member PRIMARY KEY (user_id)
);
COMMENT ON TABLE member IS '회원 한 명의 청구 상태. 회원 단위 처리의 잠금 대상';
COMMENT ON COLUMN member.user_id IS '회원 번호. account가 발급 [F-BIL-01~03·05·06·08·10~13·16~20·23]';
COMMENT ON COLUMN member.unpaid_count IS '전국의 미납 상태 건수. 0보다 크면 대여 제한 중(R-BIL-01) [F-BIL-01~03·05·08·10~12·17·18]';
COMMENT ON COLUMN member.created_at IS '생성 시각';
COMMENT ON COLUMN member.updated_at IS '최종 변경 시각';

-- 3.2  탈퇴 요청 한 건에 대한 청구 쪽 잠금과 결과
CREATE TABLE withdrawal_lock (
    user_id                             varchar(40) NOT NULL,
    withdrawal_request_id               varchar(40) NOT NULL,
    status                              varchar(20) NOT NULL,
    accepted_at                         timestamptz,
    remaining_pass_count                integer,
    closed_at                           timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_withdrawal_lock PRIMARY KEY (user_id, withdrawal_request_id)
);
COMMENT ON TABLE withdrawal_lock IS '탈퇴 요청 한 건에 대한 청구 쪽 잠금과 결과';
COMMENT ON COLUMN withdrawal_lock.user_id IS '회원 번호 [F-BIL-01·02·04·06·10·11·13·20·23]';
COMMENT ON COLUMN withdrawal_lock.withdrawal_request_id IS '탈퇴 요청 번호. account가 발급 [F-BIL-13·20·23]';
COMMENT ON COLUMN withdrawal_lock.status IS '진행 상태 [F-BIL-01·02·04·06·10~13·17·20·23]';
COMMENT ON COLUMN withdrawal_lock.accepted_at IS 'account가 탈퇴를 접수한 시각. 취소가 잠금보다 먼저 온 행은 NULL [F-BIL-13]';
COMMENT ON COLUMN withdrawal_lock.remaining_pass_count IS '잠금 때 돌려준 남은 이용권 수(D-BIL-14) [F-BIL-13]';
COMMENT ON COLUMN withdrawal_lock.closed_at IS '취소·확정·교체된 시각 [F-BIL-12·13·17·20]';
COMMENT ON COLUMN withdrawal_lock.created_at IS '생성 시각';
COMMENT ON COLUMN withdrawal_lock.updated_at IS '최종 변경 시각';

-- 3.3  이용권 구매 요청 한 건과 결제 결과
CREATE TABLE purchase_order (
    order_id                            varchar(40) NOT NULL,
    user_id                             varchar(40) NOT NULL,
    tenant_id                           varchar(3) NOT NULL,
    request_key                         varchar(80) NOT NULL,
    product_id                          varchar(40) NOT NULL,
    product_name                        varchar(100) NOT NULL,
    policy_version                      varchar(40) NOT NULL,
    confirmed_change_seq                bigint NOT NULL,
    price                               integer NOT NULL,
    ride_minutes                        integer NOT NULL,
    valid_days                          integer NOT NULL,
    refund_window_days                  integer NOT NULL,
    partial_refund                      varchar(20) NOT NULL,
    status                              varchar(20) DEFAULT 'PENDING' NOT NULL,
    payment_id                          varchar(40),
    is_delay_guided                     boolean DEFAULT false NOT NULL,
    requested_at                        timestamptz NOT NULL,
    paid_at                             timestamptz,
    closed_at                           timestamptz,
    cancel_reason                       varchar(30),
    check_count                         integer DEFAULT 0 NOT NULL,
    next_check_at                       timestamptz,
    ops_alerted_at                      timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_purchase_order PRIMARY KEY (order_id)
);
COMMENT ON TABLE purchase_order IS '이용권 구매 요청 한 건과 결제 결과';
COMMENT ON COLUMN purchase_order.order_id IS '구매 주문 번호. billing이 발급. payment에는 원 업무 번호와 원 업무 항목 번호로 줌(D-BIL-49) [F-BIL-02·08·18·21]';
COMMENT ON COLUMN purchase_order.user_id IS '회원 번호 [F-BIL-01·02·08·13·18]';
COMMENT ON COLUMN purchase_order.tenant_id IS '지자체 번호 [F-BIL-01·02·08·09·13·18]';
COMMENT ON COLUMN purchase_order.request_key IS '시민이 보낸 요청 고유값 [F-BIL-02]';
COMMENT ON COLUMN purchase_order.product_id IS '상품 번호. policy의 값 [F-BIL-02]';
COMMENT ON COLUMN purchase_order.product_name IS '주문할 때의 상품 이름 [F-BIL-02·03]';
COMMENT ON COLUMN purchase_order.policy_version IS '주문에 적용한 지자체 정책 버전 [F-BIL-02·18]';
COMMENT ON COLUMN purchase_order.confirmed_change_seq IS '시민이 F-BIL-01에서 확인하고 보낸 변경 순서. 같은 요청 고유값의 입력 비교에 씀 [F-BIL-02]';
COMMENT ON COLUMN purchase_order.price IS '주문 금액(원). 0이면 무료 이용권 [F-BIL-02·18]';
COMMENT ON COLUMN purchase_order.ride_minutes IS '1회 이용 시간(분) [F-BIL-02·18]';
COMMENT ON COLUMN purchase_order.valid_days IS '유효기간(일) [F-BIL-02·18]';
COMMENT ON COLUMN purchase_order.refund_window_days IS '미사용 환불 신청 기한(일). 구매 당시 정책 버전의 값 [F-BIL-02·18]';
COMMENT ON COLUMN purchase_order.partial_refund IS '사용 후 부분환불 방식. 구매 당시 정책 버전의 값 [F-BIL-02·18]';
COMMENT ON COLUMN purchase_order.status IS '주문 상태 [F-BIL-01·02·08·13·18·21·23]';
COMMENT ON COLUMN purchase_order.payment_id IS '결제 번호. payment가 결제 생성에 답한 값. 무료 이용권과 응답을 받지 못한 주문은 NULL [F-BIL-02·08·18·21]';
COMMENT ON COLUMN purchase_order.is_delay_guided IS '시민에게 ''확인 중''으로 안내했는지. 최종 결과 알림을 보낼지 정함(D-BIL-47) [F-BIL-02·18·21]';
COMMENT ON COLUMN purchase_order.requested_at IS '요청 시각. 확인을 시작하는 5분의 기준 [F-BIL-02·21]';
COMMENT ON COLUMN purchase_order.paid_at IS '결제 성공 시각(payment의 결제 종료 시각). 환불 신청 기한의 기준 [F-BIL-18]';
COMMENT ON COLUMN purchase_order.closed_at IS '완료 또는 취소로 끝난 시각 [F-BIL-02·18·21]';
COMMENT ON COLUMN purchase_order.cancel_reason IS '취소 사유. 같은 요청 고유값의 재요청에도 같은 사유를 답함(D-BIL-57). 취소된 주문만 있음 [F-BIL-02·18·21]';
COMMENT ON COLUMN purchase_order.check_count IS 'payment에 같은 요청을 다시 불러 확인한 횟수. 결제 번호를 받으면 0부터 다시 셈(D-BIL-24) [F-BIL-21]';
COMMENT ON COLUMN purchase_order.next_check_at IS '다음 확인 시각. 결과가 확정되면 NULL [F-BIL-21]';
COMMENT ON COLUMN purchase_order.ops_alerted_at IS '확인 10회나 20분을 넘겨 ROOT 운영 경보 요청을 보낸 시각. 한 번만 보내는 표시 [F-BIL-21]';
COMMENT ON COLUMN purchase_order.created_at IS '생성 시각';
COMMENT ON COLUMN purchase_order.updated_at IS '최종 변경 시각';

-- 3.4  발급된 이용권 한 장
CREATE TABLE pass (
    pass_id                             varchar(40) NOT NULL,
    user_id                             varchar(40) NOT NULL,
    tenant_id                           varchar(3) NOT NULL,
    issue_type                          varchar(20) NOT NULL,
    order_id                            varchar(40),
    succession_request_id               varchar(40),
    payment_id                          varchar(40),
    payment_item_id                     varchar(40),
    product_name                        varchar(100) NOT NULL,
    price                               integer NOT NULL,
    ride_minutes                        integer NOT NULL,
    valid_days                          integer NOT NULL,
    refund_window_days                  integer,
    partial_refund                      varchar(20),
    paid_at                             timestamptz,
    issued_at                           timestamptz NOT NULL,
    started_at                          timestamptz,
    expires_at                          timestamptz,
    is_expiry_fixed                     boolean DEFAULT false NOT NULL,
    valid_use_count                     integer DEFAULT 0 NOT NULL,
    status                              varchar(20) DEFAULT 'ISSUED' NOT NULL,
    ended_at                            timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_pass PRIMARY KEY (pass_id)
);
COMMENT ON TABLE pass IS '발급된 이용권 한 장';
COMMENT ON COLUMN pass.pass_id IS '이용권 번호. billing이 발급 [F-BIL-01~04·10·11·13·16·18~20·22·23]';
COMMENT ON COLUMN pass.user_id IS '회원 번호 [F-BIL-01~04·10·11·13·20·22]';
COMMENT ON COLUMN pass.tenant_id IS '지자체 번호 [F-BIL-01~04·10·11·22·23]';
COMMENT ON COLUMN pass.issue_type IS '발급 경로 [F-BIL-03·04·23]';
COMMENT ON COLUMN pass.order_id IS '구매 주문 번호. 구매로 발급한 이용권만 [F-BIL-02·18]';
COMMENT ON COLUMN pass.succession_request_id IS '승계 요청의 반영 요청 번호. 승계 이용권만 [F-BIL-23]';
COMMENT ON COLUMN pass.payment_id IS '원 결제 번호. 무료·승계 이용권은 NULL [F-BIL-04·18·19]';
COMMENT ON COLUMN pass.payment_item_id IS '원 결제 항목 번호. payment가 결제 종료에 담아 준 값 [F-BIL-04·18·19]';
COMMENT ON COLUMN pass.product_name IS '상품 이름. 승계는 integration이 보낸 값 [F-BIL-03]';
COMMENT ON COLUMN pass.price IS '가격(원). 승계 이용권은 0 [F-BIL-03·04]';
COMMENT ON COLUMN pass.ride_minutes IS '1회 이용 시간(분) [F-BIL-03·10·11]';
COMMENT ON COLUMN pass.valid_days IS '유효기간(일) [F-BIL-03·04·16]';
COMMENT ON COLUMN pass.refund_window_days IS '미사용 환불 신청 기한(일). 승계 이용권은 NULL [F-BIL-03·04]';
COMMENT ON COLUMN pass.partial_refund IS '사용 후 부분환불 방식. 승계 이용권은 NULL [F-BIL-03·04]';
COMMENT ON COLUMN pass.paid_at IS '결제 성공 시각. 무료·승계 이용권은 NULL [F-BIL-03·04]';
COMMENT ON COLUMN pass.issued_at IS '발급 시각 [F-BIL-03·22]';
COMMENT ON COLUMN pass.started_at IS '유효기간 시작 시각. 첫 유효 대여의 시작 시각. 사용 전이면 NULL [F-BIL-03·04·16·17·19]';
COMMENT ON COLUMN pass.expires_at IS '만료 시각. started_at + valid_days × 24시간. 사용 전이면 NULL [F-BIL-01~04·10·11·13·16~20·22·23]';
COMMENT ON COLUMN pass.is_expiry_fixed IS '이미 쓰기 시작한 승계 이용권이라 원래 시작·만료 시각을 그대로 두는지(D-BIL-30) [F-BIL-16·17·19·23]';
COMMENT ON COLUMN pass.valid_use_count IS '유효 대여 횟수. pass_usage의 사용 확정 건수 [F-BIL-03·04·12·16·17·19]';
COMMENT ON COLUMN pass.status IS '저장 상태. 만료·사용 불가 같은 화면 상태는 조회할 때 계산(R-BIL-03) [F-BIL-01~04·10~13·17~23]';
COMMENT ON COLUMN pass.ended_at IS '환불 또는 소멸로 효력이 끝난 시각 [F-BIL-12·17·19·20]';
COMMENT ON COLUMN pass.created_at IS '생성 시각';
COMMENT ON COLUMN pass.updated_at IS '최종 변경 시각';

-- 3.5  대여 요청 하나가 이용권을 쓴 기록
CREATE TABLE pass_usage (
    rent_request_id                     varchar(40) NOT NULL,
    pass_id                             varchar(40) NOT NULL,
    user_id                             varchar(40) NOT NULL,
    tenant_id                           varchar(3) NOT NULL,
    status                              varchar(20) NOT NULL,
    rental_id                           varchar(40),
    ride_started_at                     timestamptz,
    is_confirm_held                     boolean DEFAULT false NOT NULL,
    marked_at                           timestamptz,
    closed_at                           timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_pass_usage PRIMARY KEY (rent_request_id)
);
COMMENT ON TABLE pass_usage IS '대여 요청 하나가 이용권을 쓴 기록';
COMMENT ON COLUMN pass_usage.rent_request_id IS '대여 요청 번호. rental이 발급 [F-BIL-04·10·11·15·16·17]';
COMMENT ON COLUMN pass_usage.pass_id IS '이용권 번호 [F-BIL-04·11·15·16·17·19]';
COMMENT ON COLUMN pass_usage.user_id IS '회원 번호 [F-BIL-11·16]';
COMMENT ON COLUMN pass_usage.tenant_id IS '지자체 번호 [F-BIL-11·16]';
COMMENT ON COLUMN pass_usage.status IS '사용 상태 [F-BIL-04·10·11·15~17·19]';
COMMENT ON COLUMN pass_usage.rental_id IS '대여 번호. 대여 확정(EV-RNT-01)이나 요금 확정(EV-RNT-02)으로 받음 [F-BIL-04·12·16·17·19]';
COMMENT ON COLUMN pass_usage.ride_started_at IS '대여 시작 시각. rental이 준 값 [F-BIL-16·17·19]';
COMMENT ON COLUMN pass_usage.is_confirm_held IS '이용권이 환불 중일 때 받은 대여 확정을 보관 중인지(F-BIL-16 E2) [F-BIL-04·16·17·19]';
COMMENT ON COLUMN pass_usage.marked_at IS '사용 표시 시각. 해제가 먼저 온 행은 NULL [F-BIL-11·15]';
COMMENT ON COLUMN pass_usage.closed_at IS '해제·확정·무효로 마지막에 바뀐 시각 [F-BIL-15·16·17·19]';
COMMENT ON COLUMN pass_usage.created_at IS '생성 시각';
COMMENT ON COLUMN pass_usage.updated_at IS '최종 변경 시각';

-- 3.6  시민의 이용권 환불 신청 한 건
CREATE TABLE pass_refund (
    refund_attempt_id                   varchar(40) NOT NULL,
    pass_id                             varchar(40) NOT NULL,
    user_id                             varchar(40) NOT NULL,
    tenant_id                           varchar(3) NOT NULL,
    request_key                         varchar(80) NOT NULL,
    payment_id                          varchar(40) NOT NULL,
    payment_item_id                     varchar(40) NOT NULL,
    amount                              integer NOT NULL,
    refund_rule                         varchar(20) NOT NULL,
    status                              varchar(20) DEFAULT 'CHECKING' NOT NULL,
    payment_refund_id                   varchar(40),
    card_cancel_amount                  integer,
    mileage_restore_amount              integer,
    fail_reason                         varchar(30),
    is_processing_guided                boolean DEFAULT false NOT NULL,
    requested_at                        timestamptz NOT NULL,
    closed_at                           timestamptz,
    check_count                         integer DEFAULT 0 NOT NULL,
    next_check_at                       timestamptz,
    ops_alerted_at                      timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_pass_refund PRIMARY KEY (refund_attempt_id)
);
COMMENT ON TABLE pass_refund IS '시민의 이용권 환불 신청 한 건';
COMMENT ON COLUMN pass_refund.refund_attempt_id IS '환불 시도 번호. billing이 발급. payment에는 환불 사유 번호로 줌 [F-BIL-04·19·21]';
COMMENT ON COLUMN pass_refund.pass_id IS '이용권 번호 [F-BIL-04·19]';
COMMENT ON COLUMN pass_refund.user_id IS '회원 번호 [F-BIL-04·13]';
COMMENT ON COLUMN pass_refund.tenant_id IS '지자체 번호 [F-BIL-04·21]';
COMMENT ON COLUMN pass_refund.request_key IS '시민이 보낸 요청 고유값 [F-BIL-04]';
COMMENT ON COLUMN pass_refund.payment_id IS '원 결제 번호 [F-BIL-04·19·21]';
COMMENT ON COLUMN pass_refund.payment_item_id IS '원 결제 항목 번호 [F-BIL-04·19·21]';
COMMENT ON COLUMN pass_refund.amount IS '확정 요청액(원). 접수할 때 산정해 고정 [F-BIL-04·19·21]';
COMMENT ON COLUMN pass_refund.refund_rule IS '적용한 환불 기준 [F-BIL-04]';
COMMENT ON COLUMN pass_refund.status IS '처리 상태 [F-BIL-04·13·19·21]';
COMMENT ON COLUMN pass_refund.payment_refund_id IS 'payment의 환불 번호 [F-BIL-19]';
COMMENT ON COLUMN pass_refund.card_cancel_amount IS '카드 취소액(원). 환불 완료에서 받음 [F-BIL-04·19]';
COMMENT ON COLUMN pass_refund.mileage_restore_amount IS '마일리지 복구액(P). 환불 완료에서 받음 [F-BIL-04·19]';
COMMENT ON COLUMN pass_refund.fail_reason IS '거절·실패 사유. payment가 준 값 [F-BIL-04·19]';
COMMENT ON COLUMN pass_refund.is_processing_guided IS '시민에게 ''처리 중''으로 안내했는지. 환불 요청의 응답으로 확정된 거절·실패를 푸시로 알릴지 정함(D-BIL-47). 1분 주기 확인까지 넘어가면 안내한 것으로 봄. EV-PAY-03으로 온 거절·실패는 이 값과 관계없이 알림(D-BIL-67) [F-BIL-04·19·21]';
COMMENT ON COLUMN pass_refund.requested_at IS '신청을 받은 시각. 신청 기한과 남은 일수의 기준(D-BIL-09) [F-BIL-04·21]';
COMMENT ON COLUMN pass_refund.closed_at IS '완료 또는 거절로 끝난 시각 [F-BIL-19·21]';
COMMENT ON COLUMN pass_refund.check_count IS 'payment에 같은 요청을 다시 불러 확인한 횟수 [F-BIL-21]';
COMMENT ON COLUMN pass_refund.next_check_at IS '다음 확인 시각. 결과가 확정되면 NULL [F-BIL-21]';
COMMENT ON COLUMN pass_refund.ops_alerted_at IS '확인 10회나 20분을 넘겨 ROOT 운영 경보 요청을 보낸 시각. 한 번만 보내는 표시 [F-BIL-21]';
COMMENT ON COLUMN pass_refund.created_at IS '생성 시각';
COMMENT ON COLUMN pass_refund.updated_at IS '최종 변경 시각';

-- 3.7  integration이 보낸 기존 이용권 한 장의 반영 요청과 결과
CREATE TABLE succession_request (
    request_id                          varchar(40) NOT NULL,
    user_id                             varchar(40) NOT NULL,
    tenant_id                           varchar(3) NOT NULL,
    source_system_id                    varchar(40) NOT NULL,
    source_pass_id                      varchar(80) NOT NULL,
    content_hash                        varchar(64) NOT NULL,
    product_name                        varchar(100) NOT NULL,
    is_used                             boolean NOT NULL,
    ride_minutes                        integer,
    valid_days                          integer,
    source_started_at                   timestamptz,
    source_expires_at                   timestamptz,
    source_status                       varchar(20) NOT NULL,
    outcome                             varchar(20) NOT NULL,
    succession_id                       varchar(40),
    initial_state                       varchar(20),
    current_state                       varchar(20),
    withdrawal_request_id               varchar(40),
    reject_reason                       varchar(30),
    hold_reason                         varchar(30),
    received_at                         timestamptz NOT NULL,
    issued_at                           timestamptz,
    closed_at                           timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_succession_request PRIMARY KEY (request_id)
);
COMMENT ON TABLE succession_request IS 'integration이 보낸 기존 이용권 한 장의 반영 요청과 결과';
COMMENT ON COLUMN succession_request.request_id IS '반영 요청 번호. integration이 발급 [F-BIL-23]';
COMMENT ON COLUMN succession_request.user_id IS '모두타 회원 번호 [F-BIL-03·20·23]';
COMMENT ON COLUMN succession_request.tenant_id IS '지자체 번호 [F-BIL-03·23]';
COMMENT ON COLUMN succession_request.source_system_id IS '원천 시스템 식별값(sourceSystemId). integration이 고정해 관리 [F-BIL-23]';
COMMENT ON COLUMN succession_request.source_pass_id IS '원 이용권 번호. 기존 시스템의 값 [F-BIL-23]';
COMMENT ON COLUMN succession_request.content_hash IS '받은 내용의 SHA-256. 같은 번호나 같은 원본으로 다시 왔을 때 내용이 같은지 비교 [F-BIL-23]';
COMMENT ON COLUMN succession_request.product_name IS '상품 이름. 받은 값 [F-BIL-03·23]';
COMMENT ON COLUMN succession_request.is_used IS '기존 시스템에서 이미 쓰기 시작했는지 [F-BIL-23]';
COMMENT ON COLUMN succession_request.ride_minutes IS '1회 이용 시간(분). 받은 값. 조건 오류로 보류한 건은 비어 있을 수 있음 [F-BIL-23]';
COMMENT ON COLUMN succession_request.valid_days IS '유효기간(일). 받은 값. 조건 오류로 보류한 건은 비어 있을 수 있음 [F-BIL-23]';
COMMENT ON COLUMN succession_request.source_started_at IS '원래 시작 시각. 미사용이면 NULL [F-BIL-23]';
COMMENT ON COLUMN succession_request.source_expires_at IS '원래 만료 시각. 미사용이면 NULL [F-BIL-03·23]';
COMMENT ON COLUMN succession_request.source_status IS '기존 이용권의 상태. 받은 값 [F-BIL-23]';
COMMENT ON COLUMN succession_request.outcome IS '요청을 어떻게 끝냈는지 [F-BIL-23]';
COMMENT ON COLUMN succession_request.succession_id IS '저장 번호. 저장한 건에만 billing이 발급. 이용권 번호와 다름 [F-BIL-23]';
COMMENT ON COLUMN succession_request.initial_state IS '최초 발급 상태. 응답으로 돌려준 뒤 바꾸지 않음 [F-BIL-23]';
COMMENT ON COLUMN succession_request.current_state IS '지금 상태. 승계 대기의 발급·소멸을 따라감 [F-BIL-03·20·23]';
COMMENT ON COLUMN succession_request.withdrawal_request_id IS '''탈퇴 처리 중''으로 거절할 때 접수돼 있던 탈퇴 요청 번호 [F-BIL-20·23]';
COMMENT ON COLUMN succession_request.reject_reason IS '최종 거절 사유 [F-BIL-20·23]';
COMMENT ON COLUMN succession_request.hold_reason IS '조건 오류로 보류한 사유. 요청과 저장 결과 조회에 같은 값으로 답함(D-BIL-50) [F-BIL-23]';
COMMENT ON COLUMN succession_request.received_at IS '요청을 처음 받은 시각. 승계 대기를 받은 순서대로 발급하는 기준(R-BIL-08) [F-BIL-23]';
COMMENT ON COLUMN succession_request.issued_at IS '이용권을 발급한 시각. 승계 대기 뒤 발급도 여기에 [F-BIL-23]';
COMMENT ON COLUMN succession_request.closed_at IS '승계 대기가 소멸·만료로 끝났거나 최종 거절한 시각 [F-BIL-20·23]';
COMMENT ON COLUMN succession_request.created_at IS '생성 시각';
COMMENT ON COLUMN succession_request.updated_at IS '최종 변경 시각';

-- 3.8  원본이 같아 처음 건으로 본 다른 반영 요청 번호
CREATE TABLE succession_alias (
    alias_request_id                    varchar(40) NOT NULL,
    request_id                          varchar(40) NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_succession_alias PRIMARY KEY (alias_request_id)
);
COMMENT ON TABLE succession_alias IS '원본이 같아 처음 건으로 본 다른 반영 요청 번호';
COMMENT ON COLUMN succession_alias.alias_request_id IS '나중에 온 반영 요청 번호 [F-BIL-23]';
COMMENT ON COLUMN succession_alias.request_id IS '처음 건의 반영 요청 번호 [F-BIL-23]';
COMMENT ON COLUMN succession_alias.created_at IS '생성 시각';
COMMENT ON COLUMN succession_alias.updated_at IS '최종 변경 시각';

-- 3.9  대여 하나의 요금 확정 결과(가장 최근에 반영한 차수)
CREATE TABLE rental_charge (
    rental_id                           varchar(40) NOT NULL,
    user_id                             varchar(40) NOT NULL,
    tenant_id                           varchar(3) NOT NULL,
    applied_revision                    bigint NOT NULL,
    amount                              integer NOT NULL,
    end_reason                          varchar(30) NOT NULL,
    is_no_charge_end                    boolean DEFAULT false NOT NULL,
    is_user_withdrawn                   boolean DEFAULT false NOT NULL,
    first_applied_at                    timestamptz NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_rental_charge PRIMARY KEY (rental_id)
);
COMMENT ON TABLE rental_charge IS '대여 하나의 요금 확정 결과(가장 최근에 반영한 차수)';
COMMENT ON COLUMN rental_charge.rental_id IS '대여 번호. rental이 발급(지자체 번호로 시작) [F-BIL-07·12·16·17]';
COMMENT ON COLUMN rental_charge.user_id IS '회원 번호 [F-BIL-07·17]';
COMMENT ON COLUMN rental_charge.tenant_id IS '지자체 번호 [F-BIL-07·09·12·17]';
COMMENT ON COLUMN rental_charge.applied_revision IS '최신 반영 차수. 이보다 큰 차수만 반영 [F-BIL-07·12·17]';
COMMENT ON COLUMN rental_charge.amount IS '최신 반영 차수의 확정 요금(원). 0이면 추가 요금 없음 [F-BIL-07·12·17]';
COMMENT ON COLUMN rental_charge.end_reason IS '최신 반영 차수의 종료 사유. rental이 준 코드 그대로 [F-BIL-07·12·17]';
COMMENT ON COLUMN rental_charge.is_no_charge_end IS '요금 없이 종료로 끝났는지(D-BIL-15) [F-BIL-12·16·17]';
COMMENT ON COLUMN rental_charge.is_user_withdrawn IS '탈퇴한 회원의 대여 표시. 회원 번호가 빈 EV-RNT-02를 받으면 참으로 바꾸고 되돌리지 않음(D-BIL-60) [F-BIL-12·17·19]';
COMMENT ON COLUMN rental_charge.first_applied_at IS '첫 확정을 반영한 시각 [F-BIL-17]';
COMMENT ON COLUMN rental_charge.created_at IS '생성 시각';
COMMENT ON COLUMN rental_charge.updated_at IS '최종 변경 시각';

-- 3.10  받은 확정 차수 하나의 처리 결과
CREATE TABLE charge_revision (
    rental_id                           varchar(40) NOT NULL,
    revision                            bigint NOT NULL,
    tenant_id                           varchar(3) NOT NULL,
    amount                              integer NOT NULL,
    end_reason                          varchar(30) NOT NULL,
    correction_cause                    varchar(30),
    is_no_charge_end                    boolean DEFAULT false NOT NULL,
    result                              varchar(20) NOT NULL,
    reject_reason                       varchar(30),
    received_at                         timestamptz NOT NULL,
    processed_at                        timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_charge_revision PRIMARY KEY (rental_id, revision)
);
COMMENT ON TABLE charge_revision IS '받은 확정 차수 하나의 처리 결과';
COMMENT ON COLUMN charge_revision.rental_id IS '대여 번호 [F-BIL-12·17·18]';
COMMENT ON COLUMN charge_revision.revision IS '확정 차수. rental이 1부터 올림 [F-BIL-12·17·18]';
COMMENT ON COLUMN charge_revision.tenant_id IS '이벤트에 담긴 지자체 번호. 대여의 지자체와 다르면 최종 거절 [F-BIL-12·17]';
COMMENT ON COLUMN charge_revision.amount IS '이 차수의 확정 요금(원). 그 차수의 전체 금액 [F-BIL-12·17·18]';
COMMENT ON COLUMN charge_revision.end_reason IS '종료 사유. rental이 준 코드 그대로 [F-BIL-12·17]';
COMMENT ON COLUMN charge_revision.correction_cause IS '정정 원인. 차수 2 이상에서 rental이 준 코드 [F-BIL-12·18]';
COMMENT ON COLUMN charge_revision.is_no_charge_end IS '요금 없이 종료 표시 [F-BIL-12·17·18]';
COMMENT ON COLUMN charge_revision.result IS '처리 결과 [F-BIL-12·17·18]';
COMMENT ON COLUMN charge_revision.reject_reason IS '최종 거절 사유. EV-BIL-01에 담음 [F-BIL-12·17]';
COMMENT ON COLUMN charge_revision.received_at IS '처음 받은 시각 [F-BIL-17]';
COMMENT ON COLUMN charge_revision.processed_at IS '반영 완료 또는 최종 거절로 결과를 저장한 시각. 보관 중이면 NULL [F-BIL-12·17·18]';
COMMENT ON COLUMN charge_revision.created_at IS '생성 시각';
COMMENT ON COLUMN charge_revision.updated_at IS '최종 변경 시각';

-- 3.11  대여 하나의 초과·도난 요금 채권
CREATE TABLE arrears (
    arrears_id                          varchar(40) NOT NULL,
    rental_id                           varchar(40) NOT NULL,
    user_id                             varchar(40) NOT NULL,
    tenant_id                           varchar(3) NOT NULL,
    reason                              varchar(30) NOT NULL,
    occurred_at                         timestamptz NOT NULL,
    initial_amount                      integer NOT NULL,
    amount                              integer NOT NULL,
    paid_amount                         integer,
    status                              varchar(20) DEFAULT 'UNPAID' NOT NULL,
    active_request_id                   varchar(40),
    payment_id                          varchar(40),
    payment_item_id                     varchar(40),
    paid_at                             timestamptz,
    canceled_at                         timestamptz,
    refund_requested_total              integer DEFAULT 0 NOT NULL,
    refunded_total                      integer DEFAULT 0 NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_arrears PRIMARY KEY (arrears_id)
);
COMMENT ON TABLE arrears IS '대여 하나의 초과·도난 요금 채권';
COMMENT ON COLUMN arrears.arrears_id IS '미납 번호. billing이 발급. payment에는 원 업무 항목 번호로 줌(D-BIL-49) [F-BIL-05~07·09·12·13·17·18]';
COMMENT ON COLUMN arrears.rental_id IS '대여 번호 [F-BIL-05·07·12·17]';
COMMENT ON COLUMN arrears.user_id IS '회원 번호 [F-BIL-05·06·09·13]';
COMMENT ON COLUMN arrears.tenant_id IS '지자체 번호 [F-BIL-05·06·09·12]';
COMMENT ON COLUMN arrears.reason IS '발생 사유. 첫 확정의 종료 사유 코드 [F-BIL-05·09·12]';
COMMENT ON COLUMN arrears.occurred_at IS '발생 시각. 미납을 등록한 시각 [F-BIL-05·09]';
COMMENT ON COLUMN arrears.initial_amount IS '최초 청구액(원) [F-BIL-05·09]';
COMMENT ON COLUMN arrears.amount IS '현재 확정액(원). 정정으로 줄어듦 [F-BIL-05~07·09·12·17·18]';
COMMENT ON COLUMN arrears.paid_amount IS '최초 납부액(원). 납부될 때 결제 항목에 기록된 금액 [F-BIL-05·07·12·18]';
COMMENT ON COLUMN arrears.status IS '미납 상태 [F-BIL-01·05~07·09~13·17·18]';
COMMENT ON COLUMN arrears.active_request_id IS '이 미납을 담고 진행 중인 미납 결제 요청 번호. 없으면 NULL [F-BIL-05·06·12·18]';
COMMENT ON COLUMN arrears.payment_id IS '납부한 결제 번호 [F-BIL-12·18·19]';
COMMENT ON COLUMN arrears.payment_item_id IS '원 결제 항목 번호. 차액 환불의 대상 [F-BIL-12·18·19]';
COMMENT ON COLUMN arrears.paid_at IS '납부 완료 시각(payment의 결제 종료 시각) [F-BIL-05·18]';
COMMENT ON COLUMN arrears.canceled_at IS '납부 전에 0원으로 정정돼 취소된 시각 [F-BIL-12]';
COMMENT ON COLUMN arrears.refund_requested_total IS '환불 예정 총액(원). 차액 환불로 요청한 금액의 합. 실패가 확정된 시도는 다시 요청할 때 한 번만 셈 [F-BIL-05·07·12]';
COMMENT ON COLUMN arrears.refunded_total IS '환불 완료액(원) [F-BIL-05·07·12·19]';
COMMENT ON COLUMN arrears.created_at IS '생성 시각';
COMMENT ON COLUMN arrears.updated_at IS '최종 변경 시각';

-- 3.12  한 지자체의 미납을 묶어 납부하는 시도 한 번
CREATE TABLE arrears_payment (
    request_id                          varchar(40) NOT NULL,
    user_id                             varchar(40) NOT NULL,
    tenant_id                           varchar(3) NOT NULL,
    request_key                         varchar(80) NOT NULL,
    total_amount                        integer NOT NULL,
    status                              varchar(20) DEFAULT 'CHECKING' NOT NULL,
    payment_id                          varchar(40),
    is_delay_guided                     boolean DEFAULT false NOT NULL,
    requested_at                        timestamptz NOT NULL,
    closed_at                           timestamptz,
    end_reason                          varchar(30),
    check_count                         integer DEFAULT 0 NOT NULL,
    next_check_at                       timestamptz,
    ops_alerted_at                      timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_arrears_payment PRIMARY KEY (request_id)
);
COMMENT ON TABLE arrears_payment IS '한 지자체의 미납을 묶어 납부하는 시도 한 번';
COMMENT ON COLUMN arrears_payment.request_id IS '미납 결제 요청 번호. billing이 발급. payment에는 원 업무 번호로 줌 [F-BIL-06·08·12·13·18·21]';
COMMENT ON COLUMN arrears_payment.user_id IS '회원 번호 [F-BIL-06·08·13]';
COMMENT ON COLUMN arrears_payment.tenant_id IS '지자체 번호. 한 요청에는 한 지자체의 미납만 [F-BIL-06·18·21]';
COMMENT ON COLUMN arrears_payment.request_key IS '시민이 보낸 요청 고유값 [F-BIL-06]';
COMMENT ON COLUMN arrears_payment.total_amount IS '전체 결제액(원). 항목 금액의 합 [F-BIL-06·08·18]';
COMMENT ON COLUMN arrears_payment.status IS '처리 상태 [F-BIL-06·08·12·13·18·21]';
COMMENT ON COLUMN arrears_payment.payment_id IS '결제 번호. 결제 생성 응답을 받지 못했으면 NULL [F-BIL-06·08·18·21]';
COMMENT ON COLUMN arrears_payment.is_delay_guided IS '시민에게 ''확인 중''으로 안내했는지(D-BIL-47) [F-BIL-06·18·21]';
COMMENT ON COLUMN arrears_payment.requested_at IS '요청 시각 [F-BIL-06·21]';
COMMENT ON COLUMN arrears_payment.closed_at IS '반영 완료 또는 결제 종료로 끝난 시각 [F-BIL-18·21]';
COMMENT ON COLUMN arrears_payment.end_reason IS '결제 종료 사유. 같은 요청 고유값의 재요청에도 같은 사유를 답함(D-BIL-57). 결제 종료로 끝난 요청만 있음 [F-BIL-06·18·21]';
COMMENT ON COLUMN arrears_payment.check_count IS 'payment에 같은 요청을 다시 불러 확인한 횟수. 결제 번호를 받으면 0부터 다시 셈(D-BIL-24) [F-BIL-21]';
COMMENT ON COLUMN arrears_payment.next_check_at IS '다음 확인 시각. 결과가 확정되면 NULL [F-BIL-21]';
COMMENT ON COLUMN arrears_payment.ops_alerted_at IS '확인 10회나 20분을 넘겨 ROOT 운영 경보 요청을 보낸 시각. 한 번만 보내는 표시 [F-BIL-21]';
COMMENT ON COLUMN arrears_payment.created_at IS '생성 시각';
COMMENT ON COLUMN arrears_payment.updated_at IS '최종 변경 시각';

-- 3.13  미납 결제 요청에 담은 미납 한 건과 금액
CREATE TABLE arrears_payment_item (
    request_id                          varchar(40) NOT NULL,
    arrears_id                          varchar(40) NOT NULL,
    item_seq                            integer NOT NULL,
    amount                              integer NOT NULL,
    payment_item_id                     varchar(40),
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_arrears_payment_item PRIMARY KEY (request_id, arrears_id)
);
COMMENT ON TABLE arrears_payment_item IS '미납 결제 요청에 담은 미납 한 건과 금액';
COMMENT ON COLUMN arrears_payment_item.request_id IS '미납 결제 요청 번호 [F-BIL-06·08·18]';
COMMENT ON COLUMN arrears_payment_item.arrears_id IS '미납 번호 [F-BIL-06·08·18]';
COMMENT ON COLUMN arrears_payment_item.item_seq IS '요청 안의 순서(1부터). payment에 준 순서 [F-BIL-06]';
COMMENT ON COLUMN arrears_payment_item.amount IS '건별 결제 금액(원). 요청할 때의 현재 확정액 [F-BIL-06·08·18]';
COMMENT ON COLUMN arrears_payment_item.payment_item_id IS 'payment의 항목 번호. 결제 종료에서 받음 [F-BIL-18]';
COMMENT ON COLUMN arrears_payment_item.created_at IS '생성 시각';
COMMENT ON COLUMN arrears_payment_item.updated_at IS '최종 변경 시각';

-- 3.14  반영한 도난 요금 정정 한 건과 차액 환불의 진행
CREATE TABLE charge_correction (
    rental_id                           varchar(40) NOT NULL,
    revision                            bigint NOT NULL,
    arrears_id                          varchar(40) NOT NULL,
    user_id                             varchar(40) NOT NULL,
    tenant_id                           varchar(3) NOT NULL,
    before_amount                       integer NOT NULL,
    after_amount                        integer NOT NULL,
    refund_amount                       integer DEFAULT 0 NOT NULL,
    status                              varchar(20) NOT NULL,
    attempt_seq                         integer DEFAULT 0 NOT NULL,
    completed_at                        timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_charge_correction PRIMARY KEY (rental_id, revision)
);
COMMENT ON TABLE charge_correction IS '반영한 도난 요금 정정 한 건과 차액 환불의 진행';
COMMENT ON COLUMN charge_correction.rental_id IS '대여 번호 [F-BIL-12·19·21]';
COMMENT ON COLUMN charge_correction.revision IS '정정한 확정 차수(2 이상) [F-BIL-12·19·21]';
COMMENT ON COLUMN charge_correction.arrears_id IS '대상 미납 번호 [F-BIL-12·19·21]';
COMMENT ON COLUMN charge_correction.user_id IS '회원 번호 [F-BIL-12·13]';
COMMENT ON COLUMN charge_correction.tenant_id IS '지자체 번호 [F-BIL-12·21]';
COMMENT ON COLUMN charge_correction.before_amount IS '정정 전 확정액(원) [F-BIL-12]';
COMMENT ON COLUMN charge_correction.after_amount IS '정정 후 확정액(원) [F-BIL-12]';
COMMENT ON COLUMN charge_correction.refund_amount IS '돌려줄 차액(원). 납부 전 정정이면 0 [F-BIL-12·19·21]';
COMMENT ON COLUMN charge_correction.status IS '처리 상태 [F-BIL-12·13·19·21]';
COMMENT ON COLUMN charge_correction.attempt_seq IS '차액 환불의 현재 시도 순번. 환불할 차액이 없으면 0 [F-BIL-12·21]';
COMMENT ON COLUMN charge_correction.completed_at IS '차액 환불이 확정된 시각 [F-BIL-19]';
COMMENT ON COLUMN charge_correction.created_at IS '생성 시각';
COMMENT ON COLUMN charge_correction.updated_at IS '최종 변경 시각';

-- 3.15  차액 환불을 payment에 요청한 시도 한 번
CREATE TABLE diff_refund (
    refund_reason_id                    varchar(80) NOT NULL,
    rental_id                           varchar(40) NOT NULL,
    revision                            bigint NOT NULL,
    attempt_seq                         integer NOT NULL,
    tenant_id                           varchar(3) NOT NULL,
    payment_id                          varchar(40) NOT NULL,
    payment_item_id                     varchar(40) NOT NULL,
    amount                              integer NOT NULL,
    status                              varchar(20) DEFAULT 'WAITING' NOT NULL,
    payment_refund_id                   varchar(40),
    card_cancel_amount                  integer,
    mileage_restore_amount              integer,
    fail_reason                         varchar(30),
    decline_reason                      varchar(20),
    restarted_by                        varchar(40),
    requested_at                        timestamptz,
    closed_at                           timestamptz,
    operator_alerted_at                 timestamptz,
    check_count                         integer DEFAULT 0 NOT NULL,
    next_check_at                       timestamptz,
    ops_alerted_at                      timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_diff_refund PRIMARY KEY (refund_reason_id)
);
COMMENT ON TABLE diff_refund IS '차액 환불을 payment에 요청한 시도 한 번';
COMMENT ON COLUMN diff_refund.refund_reason_id IS '환불 사유 번호. {대여 번호}:{확정 차수}:{시도 순번}(D-BIL-49) [F-BIL-12·19·21]';
COMMENT ON COLUMN diff_refund.rental_id IS '대여 번호 [F-BIL-12·19·21]';
COMMENT ON COLUMN diff_refund.revision IS '확정 차수 [F-BIL-12·19·21]';
COMMENT ON COLUMN diff_refund.attempt_seq IS '시도 순번(1부터). 앞 시도의 실패가 확정된 뒤에만 올림 [F-BIL-12·21]';
COMMENT ON COLUMN diff_refund.tenant_id IS '지자체 번호 [F-BIL-21]';
COMMENT ON COLUMN diff_refund.payment_id IS '원 결제 번호 [F-BIL-12·21]';
COMMENT ON COLUMN diff_refund.payment_item_id IS '원 결제 항목 번호 [F-BIL-12·19·21]';
COMMENT ON COLUMN diff_refund.amount IS '환불할 차액(원). 시도가 바뀌어도 같은 금액 [F-BIL-12·19·21]';
COMMENT ON COLUMN diff_refund.status IS '시도의 상태 [F-BIL-12·19·21]';
COMMENT ON COLUMN diff_refund.payment_refund_id IS 'payment의 환불 번호 [F-BIL-19]';
COMMENT ON COLUMN diff_refund.card_cancel_amount IS '카드 취소액(원) [F-BIL-19]';
COMMENT ON COLUMN diff_refund.mileage_restore_amount IS '마일리지 복구액(P) [F-BIL-19]';
COMMENT ON COLUMN diff_refund.fail_reason IS '실패 사유. payment가 준 값 [F-BIL-19]';
COMMENT ON COLUMN diff_refund.decline_reason IS '취소 거절 사유. payment가 EV-PAY-03이나 재호출 응답에 준 값. 실패일 때만 있고 받지 못했으면 NULL. 수동 확인 상세에 보여 줌(D-BIL-54) [F-BIL-19·21]';
COMMENT ON COLUMN diff_refund.restarted_by IS '이 시도를 연 청구 운영 담당자의 계정 번호. 첫 시도는 NULL [F-BIL-21]';
COMMENT ON COLUMN diff_refund.requested_at IS 'payment에 처음 요청한 시각 [F-BIL-21]';
COMMENT ON COLUMN diff_refund.closed_at IS '완료 또는 실패가 확정된 시각 [F-BIL-19]';
COMMENT ON COLUMN diff_refund.operator_alerted_at IS '확인 10회나 20분을 넘겨 배정된 담당자에게 알린 시각. 한 번만. 배정 알림과 종류 코드를 달리해 보냄(notification은 같은 업무·배정 순서·종류를 한 건으로 봄) [F-BIL-21]';
COMMENT ON COLUMN diff_refund.check_count IS 'payment에 같은 요청을 다시 불러 확인한 횟수 [F-BIL-21]';
COMMENT ON COLUMN diff_refund.next_check_at IS '다음 확인 시각. 결과가 확정되면 NULL [F-BIL-21]';
COMMENT ON COLUMN diff_refund.ops_alerted_at IS '확인 10회나 20분을 넘겨 ROOT 운영 경보 요청을 보낸 시각. 한 번만 보내는 표시 [F-BIL-21]';
COMMENT ON COLUMN diff_refund.created_at IS '생성 시각';
COMMENT ON COLUMN diff_refund.updated_at IS '최종 변경 시각';

-- 3.16  사람이 확인해야 하는 건 하나. 수동 확인의 배정도 여기에
CREATE TABLE ops_case (
    case_id                             varchar(40) NOT NULL,
    case_type                           varchar(30) NOT NULL,
    handling                            varchar(10) NOT NULL,
    target_type                         varchar(20) NOT NULL,
    target_id                           varchar(80) NOT NULL,
    tenant_id                           varchar(3),
    user_id                             varchar(40),
    detail                              jsonb,
    status                              varchar(10) DEFAULT 'OPEN' NOT NULL,
    assignee_id                         varchar(40),
    assignee_version                    bigint,
    assign_seq                          bigint DEFAULT 0 NOT NULL,
    assigned_by                         varchar(40),
    assigned_at                         timestamptz,
    opened_at                           timestamptz NOT NULL,
    closed_at                           timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_ops_case PRIMARY KEY (case_id)
);
COMMENT ON TABLE ops_case IS '사람이 확인해야 하는 건 하나. 수동 확인의 배정도 여기에';
COMMENT ON COLUMN ops_case.case_id IS '원인 번호. billing이 발급. EV-BIL-03과 EV-COM-01의 원인 번호이고, EV-BIL-03에는 업무 번호로도 같은 값을 담음 [F-BIL-12·16~21]';
COMMENT ON COLUMN ops_case.case_type IS '확인할 일의 종류 [F-BIL-12·16~21]';
COMMENT ON COLUMN ops_case.handling IS '누가 처리하는지 [F-BIL-21]';
COMMENT ON COLUMN ops_case.target_type IS '대상 종류 [F-BIL-12·16~21]';
COMMENT ON COLUMN ops_case.target_id IS '대상 번호. 종류마다 한 건만 열리게 하는 기준 [F-BIL-12·16~21]';
COMMENT ON COLUMN ops_case.tenant_id IS '지자체 번호. 회원 단위 건은 NULL [F-BIL-21]';
COMMENT ON COLUMN ops_case.user_id IS '관련 회원 번호 [F-BIL-21]';
COMMENT ON COLUMN ops_case.detail IS '받은 값과 저장한 값의 차이처럼 확인에 필요한 내용 [F-BIL-12·17~20]';
COMMENT ON COLUMN ops_case.status IS '열림 / 닫힘 [F-BIL-12·16·17·19~21]';
COMMENT ON COLUMN ops_case.assignee_id IS '현재 담당 계정 번호. 배정 대기면 NULL [F-BIL-21]';
COMMENT ON COLUMN ops_case.assignee_version IS '배정 당시의 계정 상태 버전 [F-BIL-21]';
COMMENT ON COLUMN ops_case.assign_seq IS '배정 변경 순서. 배정·해제·재배정마다 1씩 올림. EV-BIL-03에 담음 [F-BIL-21]';
COMMENT ON COLUMN ops_case.assigned_by IS '배정한 중앙 MASTER의 계정 번호 [F-BIL-21]';
COMMENT ON COLUMN ops_case.assigned_at IS '배정한 시각 [F-BIL-21]';
COMMENT ON COLUMN ops_case.opened_at IS '연 시각 [F-BIL-21]';
COMMENT ON COLUMN ops_case.closed_at IS '닫은 시각 [F-BIL-12·16·17·19~21]';
COMMENT ON COLUMN ops_case.created_at IS '생성 시각';
COMMENT ON COLUMN ops_case.updated_at IS '최종 변경 시각';

-- 3.17  확인 건의 배정·대조·재시작 이력
CREATE TABLE ops_case_history (
    history_id                          bigint GENERATED ALWAYS AS IDENTITY NOT NULL,
    case_id                             varchar(40) NOT NULL,
    action                              varchar(20) NOT NULL,
    actor_type                          varchar(10) NOT NULL,
    actor_id                            varchar(40),
    assign_seq                          bigint,
    from_assignee_id                    varchar(40),
    to_assignee_id                      varchar(40),
    reason                              text,
    check_result                        text,
    occurred_at                         timestamptz NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_ops_case_history PRIMARY KEY (history_id)
);
COMMENT ON TABLE ops_case_history IS '확인 건의 배정·대조·재시작 이력';
COMMENT ON COLUMN ops_case_history.history_id IS '이력 순번. 바깥에 내보내지 않음 [F-BIL-21]';
COMMENT ON COLUMN ops_case_history.case_id IS '원인 번호 [F-BIL-21]';
COMMENT ON COLUMN ops_case_history.action IS '한 일 [F-BIL-21]';
COMMENT ON COLUMN ops_case_history.actor_type IS '처리 주체 [F-BIL-21]';
COMMENT ON COLUMN ops_case_history.actor_id IS '사람이면 계정 번호. 시스템이면 NULL [F-BIL-21]';
COMMENT ON COLUMN ops_case_history.assign_seq IS '이 일로 바뀐 배정 변경 순서 [F-BIL-21]';
COMMENT ON COLUMN ops_case_history.from_assignee_id IS '이전 담당 계정 번호 [F-BIL-21]';
COMMENT ON COLUMN ops_case_history.to_assignee_id IS '새 담당 계정 번호 [F-BIL-21]';
COMMENT ON COLUMN ops_case_history.reason IS '조치 사유. 재시작에는 필수(D-BIL-36) [F-BIL-21]';
COMMENT ON COLUMN ops_case_history.check_result IS '원거래 대조 결과 [F-BIL-21]';
COMMENT ON COLUMN ops_case_history.occurred_at IS '일어난 시각 [F-BIL-21]';
COMMENT ON COLUMN ops_case_history.created_at IS '생성 시각';
COMMENT ON COLUMN ops_case_history.updated_at IS '최종 변경 시각';

-- 3.18  청구 담당 계정의 상태 사본
CREATE TABLE billing_operator (
    account_id                          varchar(40) NOT NULL,
    status                              varchar(10) NOT NULL,
    state_version                       bigint NOT NULL,
    is_blocked                          boolean DEFAULT false NOT NULL,
    synced_at                           timestamptz NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_billing_operator PRIMARY KEY (account_id)
);
COMMENT ON TABLE billing_operator IS '청구 담당 계정의 상태 사본';
COMMENT ON COLUMN billing_operator.account_id IS '계정 번호. account가 발급 [F-BIL-21]';
COMMENT ON COLUMN billing_operator.status IS '계정 상태 [F-BIL-21]';
COMMENT ON COLUMN billing_operator.state_version IS '계정 상태 버전. 더 큰 값만 반영 [F-BIL-21]';
COMMENT ON COLUMN billing_operator.is_blocked IS '같은 버전인데 상태가 다르게 와서 확인 전까지 수동 처리를 막는지 [F-BIL-21]';
COMMENT ON COLUMN billing_operator.synced_at IS '통지나 대조로 마지막에 맞춘 시각 [F-BIL-21]';
COMMENT ON COLUMN billing_operator.created_at IS '생성 시각';
COMMENT ON COLUMN billing_operator.updated_at IS '최종 변경 시각';

-- 3.19  지자체 상태와 이름의 사본
CREATE TABLE tenant_snapshot (
    tenant_id                           varchar(3) NOT NULL,
    tenant_name                         text,
    info_change_no                      bigint,
    current_status                      varchar(16),
    is_purchase_allowed                 boolean,
    applied_no                          bigint,
    applied_at                          timestamptz,
    latest_change_no                    bigint,
    reservation_no                      bigint,
    scheduled_status                    varchar(16),
    is_scheduled_purchase_allowed       boolean,
    scheduled_at                        timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_tenant_snapshot PRIMARY KEY (tenant_id)
);
COMMENT ON TABLE tenant_snapshot IS '지자체 상태와 이름의 사본';
COMMENT ON COLUMN tenant_snapshot.tenant_id IS '지자체 번호 [F-BIL-01·02·03·18·22]';
COMMENT ON COLUMN tenant_snapshot.tenant_name IS '지자체 이름. EV-TNT-03으로 받음 [F-BIL-22]';
COMMENT ON COLUMN tenant_snapshot.info_change_no IS '이름에 반영한 정보 변경 번호 [F-BIL-22]';
COMMENT ON COLUMN tenant_snapshot.current_status IS '적용 확정된 현재 상태. 이름만 먼저 받은 지자체는 NULL이고 사본에 없는 지자체로 봄 [F-BIL-01·02·03·18·22]';
COMMENT ON COLUMN tenant_snapshot.is_purchase_allowed IS '현재 상태의 이용권 구매 판정값 [F-BIL-01·02·03]';
COMMENT ON COLUMN tenant_snapshot.applied_no IS '현재 적용 번호. 보유자 알림의 중복 기준 [F-BIL-18·22]';
COMMENT ON COLUMN tenant_snapshot.applied_at IS '현재 상태가 적용된 시각 [F-BIL-22]';
COMMENT ON COLUMN tenant_snapshot.latest_change_no IS '예정 등록·교체·취소를 포함한 최신 변경 번호 [F-BIL-22]';
COMMENT ON COLUMN tenant_snapshot.reservation_no IS '남은 예정의 예약 번호 [F-BIL-22]';
COMMENT ON COLUMN tenant_snapshot.scheduled_status IS '예정 상태 [F-BIL-01·02·03·22]';
COMMENT ON COLUMN tenant_snapshot.is_scheduled_purchase_allowed IS '예정 상태의 이용권 구매 판정값 [F-BIL-01·02·03]';
COMMENT ON COLUMN tenant_snapshot.scheduled_at IS '예정의 적용 시각. 지났으면 예정 상태의 판정값으로 구매를 판정(D-BIL-22) [F-BIL-01·02·03·22]';
COMMENT ON COLUMN tenant_snapshot.created_at IS '생성 시각';
COMMENT ON COLUMN tenant_snapshot.updated_at IS '최종 변경 시각';

-- 3.20  운영 중지·종료 한 번에 대한 보유자 알림 작업
CREATE TABLE closure_notice_job (
    tenant_id                           varchar(3) NOT NULL,
    applied_no                          bigint NOT NULL,
    notice_status                       varchar(16) NOT NULL,
    job_status                          varchar(16) DEFAULT 'RUNNING' NOT NULL,
    last_user_id                        varchar(40),
    finished_at                         timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_closure_notice_job PRIMARY KEY (tenant_id, applied_no)
);
COMMENT ON TABLE closure_notice_job IS '운영 중지·종료 한 번에 대한 보유자 알림 작업';
COMMENT ON COLUMN closure_notice_job.tenant_id IS '지자체 번호 [F-BIL-18·22]';
COMMENT ON COLUMN closure_notice_job.applied_no IS '운영 중지·종료가 적용된 현재 적용 번호 [F-BIL-18·22]';
COMMENT ON COLUMN closure_notice_job.notice_status IS '알릴 상태 [F-BIL-22]';
COMMENT ON COLUMN closure_notice_job.job_status IS '작업 상태 [F-BIL-22]';
COMMENT ON COLUMN closure_notice_job.last_user_id IS '마지막으로 처리한 회원 번호. 멈추면 이 번호 다음부터 [F-BIL-22]';
COMMENT ON COLUMN closure_notice_job.finished_at IS '끝난 시각 [F-BIL-22]';
COMMENT ON COLUMN closure_notice_job.created_at IS '생성 시각';
COMMENT ON COLUMN closure_notice_job.updated_at IS '최종 변경 시각';

-- 3.21  운영 중지·종료 알림을 요청한 회원
CREATE TABLE closure_notice_sent (
    tenant_id                           varchar(3) NOT NULL,
    applied_no                          bigint NOT NULL,
    user_id                             varchar(40) NOT NULL,
    requested_by                        varchar(10) NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_closure_notice_sent PRIMARY KEY (tenant_id, applied_no, user_id)
);
COMMENT ON TABLE closure_notice_sent IS '운영 중지·종료 알림을 요청한 회원';
COMMENT ON COLUMN closure_notice_sent.tenant_id IS '지자체 번호 [F-BIL-18·22]';
COMMENT ON COLUMN closure_notice_sent.applied_no IS '현재 적용 번호 [F-BIL-18·22]';
COMMENT ON COLUMN closure_notice_sent.user_id IS '알림을 요청한 회원 번호 [F-BIL-18·22]';
COMMENT ON COLUMN closure_notice_sent.requested_by IS '어느 흐름이 요청했는지 [F-BIL-18·22]';
COMMENT ON COLUMN closure_notice_sent.created_at IS '생성 시각';
COMMENT ON COLUMN closure_notice_sent.updated_at IS '최종 변경 시각';

-- 3.22  지자체 정책 버전 하나의 환불 기준과 시행 시각
CREATE TABLE policy_copy (
    tenant_id                           varchar(3) NOT NULL,
    policy_version                      varchar(40) NOT NULL,
    change_seq                          bigint NOT NULL,
    effective_at                        timestamptz NOT NULL,
    refund_window_days                  integer,
    partial_refund                      varchar(20),
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_policy_copy PRIMARY KEY (tenant_id, policy_version)
);
COMMENT ON TABLE policy_copy IS '지자체 정책 버전 하나의 환불 기준과 시행 시각';
COMMENT ON COLUMN policy_copy.tenant_id IS '지자체 번호 [F-BIL-01·02·14]';
COMMENT ON COLUMN policy_copy.policy_version IS '지자체 정책 버전. policy의 값 [F-BIL-01·02·14]';
COMMENT ON COLUMN policy_copy.change_seq IS '이 버전을 마지막으로 받은 변경 순서. 시행 중인 버전의 값을 F-BIL-01이 돌려주고 F-BIL-02가 비교함(D-BIL-19) [F-BIL-01·02·14]';
COMMENT ON COLUMN policy_copy.effective_at IS '시행 시각. 지난 것 가운데 가장 늦은 버전이 현재 버전(같으면 변경 순서가 큰 것) [F-BIL-01·02·14]';
COMMENT ON COLUMN policy_copy.refund_window_days IS '미사용 환불 신청 기한(일). 지자체의 첫 기본 정책은 환불 기준이 비어 옴(Policy F-POL-11). 비어 있는 버전에는 판매 상품이 없음 [F-BIL-01·02·04·14]';
COMMENT ON COLUMN policy_copy.partial_refund IS '사용 후 부분환불 방식. 환불 신청 기한과 함께 비어 옴 [F-BIL-01·02·04·14]';
COMMENT ON COLUMN policy_copy.created_at IS '생성 시각';
COMMENT ON COLUMN policy_copy.updated_at IS '최종 변경 시각';

-- 3.23  정책 버전에 담긴 이용권 상품 하나
CREATE TABLE pass_product (
    tenant_id                           varchar(3) NOT NULL,
    policy_version                      varchar(40) NOT NULL,
    product_id                          varchar(40) NOT NULL,
    product_name                        varchar(100) NOT NULL,
    price                               integer NOT NULL,
    ride_minutes                        integer NOT NULL,
    valid_days                          integer NOT NULL,
    is_on_sale                          boolean NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_pass_product PRIMARY KEY (tenant_id, policy_version, product_id)
);
COMMENT ON TABLE pass_product IS '정책 버전에 담긴 이용권 상품 하나';
COMMENT ON COLUMN pass_product.tenant_id IS '지자체 번호 [F-BIL-01·02·14]';
COMMENT ON COLUMN pass_product.policy_version IS '지자체 정책 버전 [F-BIL-01·02·14]';
COMMENT ON COLUMN pass_product.product_id IS '상품 번호. policy pass_product.product_code의 값 [F-BIL-01·02·14]';
COMMENT ON COLUMN pass_product.product_name IS '상품 이름 [F-BIL-01·02]';
COMMENT ON COLUMN pass_product.price IS '가격(원) [F-BIL-01·02·14]';
COMMENT ON COLUMN pass_product.ride_minutes IS '1회 이용 시간(분) [F-BIL-01·02·14]';
COMMENT ON COLUMN pass_product.valid_days IS '유효기간(일) [F-BIL-01·02·14]';
COMMENT ON COLUMN pass_product.is_on_sale IS '판매 여부 [F-BIL-01·02·14]';
COMMENT ON COLUMN pass_product.created_at IS '생성 시각';
COMMENT ON COLUMN pass_product.updated_at IS '최종 변경 시각';

-- 3.24  지자체별로 마지막에 반영한 정책 변경 순서
CREATE TABLE policy_sync (
    tenant_id                           varchar(3) NOT NULL,
    last_change_seq                     bigint NOT NULL,
    synced_at                           timestamptz NOT NULL,
    retry_at                            timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_policy_sync PRIMARY KEY (tenant_id)
);
COMMENT ON TABLE policy_sync IS '지자체별로 마지막에 반영한 정책 변경 순서';
COMMENT ON COLUMN policy_sync.tenant_id IS '지자체 번호 [F-BIL-01·02·14]';
COMMENT ON COLUMN policy_sync.last_change_seq IS '마지막으로 반영한 변경 순서. 등록과 예약 취소 모두 이 값보다 클 때만 반영 [F-BIL-14]';
COMMENT ON COLUMN policy_sync.synced_at IS '전체 대조를 마지막으로 마친 시각. 이벤트 반영과 한 지자체의 복구로는 바꾸지 않음 [F-BIL-14]';
COMMENT ON COLUMN policy_sync.retry_at IS 'policy가 응답하지 않아 복구를 다시 시도할 시각 [F-BIL-14]';
COMMENT ON COLUMN policy_sync.created_at IS '생성 시각';
COMMENT ON COLUMN policy_sync.updated_at IS '최종 변경 시각';

-- 3.25  진행 중인 미납 결제 요청을 안내받은 다른 요청의 고유값
CREATE TABLE arrears_payment_key (
    user_id                             varchar(40) NOT NULL,
    request_key                         varchar(80) NOT NULL,
    request_id                          varchar(40) NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_arrears_payment_key PRIMARY KEY (user_id, request_key)
);
COMMENT ON TABLE arrears_payment_key IS '진행 중인 미납 결제 요청을 안내받은 다른 요청의 고유값';
COMMENT ON COLUMN arrears_payment_key.user_id IS '회원 번호 [F-BIL-06]';
COMMENT ON COLUMN arrears_payment_key.request_key IS '진행 중인 시도를 안내받은 요청의 고유값 [F-BIL-06]';
COMMENT ON COLUMN arrears_payment_key.request_id IS '안내한 미납 결제 요청 번호 [F-BIL-06]';
COMMENT ON COLUMN arrears_payment_key.created_at IS '생성 시각';
COMMENT ON COLUMN arrears_payment_key.updated_at IS '최종 변경 시각';

-- 02  유일 제약과 검사 제약

-- member
ALTER TABLE member
    ADD CONSTRAINT ck_member_unpaid CHECK (
        unpaid_count >= 0
    );  -- 건수가 음수가 되지 않음

-- withdrawal_lock
CREATE UNIQUE INDEX uq_wlock_active ON withdrawal_lock (user_id)
    WHERE status = 'PROCESSING';  -- 회원당 진행 중 잠금 하나
ALTER TABLE withdrawal_lock
    ADD CONSTRAINT ck_wlock_status CHECK (
        status IN ('PROCESSING','CANCELED','CONFIRMED','REPLACED')
    );  -- 허용된 상태만 저장
ALTER TABLE withdrawal_lock
    ADD CONSTRAINT ck_wlock_closed CHECK (
        (status = 'PROCESSING') = (closed_at IS NULL)
    );  -- 진행 중일 때만 종료 시각이 빔
ALTER TABLE withdrawal_lock
    ADD CONSTRAINT ck_wlock_accepted CHECK (
        status <> 'PROCESSING' OR accepted_at IS NOT NULL
    );  -- 잠금에는 접수 시각이 있음. 새 요청과 앞뒤를 비교하는 기준

-- purchase_order
ALTER TABLE purchase_order
    ADD CONSTRAINT uq_order_request UNIQUE (user_id, request_key);  -- 같은 구매 요청은 주문 하나(F-BIL-02 A1)
CREATE UNIQUE INDEX uq_order_pending ON purchase_order (user_id, tenant_id)
    WHERE status = 'PENDING';  -- 같은 회원·지자체의 결제 대기 주문은 하나. 동시 구매 50건에서도 한 건만 들어감
CREATE UNIQUE INDEX uq_order_payment ON purchase_order (payment_id)
    WHERE payment_id IS NOT NULL;  -- 결제 번호 하나에 주문 하나
ALTER TABLE purchase_order
    ADD CONSTRAINT ck_order_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식
ALTER TABLE purchase_order
    ADD CONSTRAINT ck_order_terms CHECK (
        price >= 0 AND ride_minutes > 0 AND valid_days > 0 AND refund_window_days >= 0 AND partial_refund IN ('NONE','PRORATED')
    );  -- 상품 조건과 환불 기준의 범위
ALTER TABLE purchase_order
    ADD CONSTRAINT ck_order_status CHECK (
        status IN ('PENDING','COMPLETED','CANCELED')
    );  -- 허용된 상태만 저장
ALTER TABLE purchase_order
    ADD CONSTRAINT ck_order_closed CHECK (
        (status = 'PENDING') = (closed_at IS NULL)
    );  -- 결제 대기일 때만 종료 시각이 빔
ALTER TABLE purchase_order
    ADD CONSTRAINT ck_order_cancel CHECK (
        (status = 'CANCELED') = (cancel_reason IS NOT NULL) AND (cancel_reason IS NULL OR cancel_reason IN ('PAYMENT_CREATE_REJECTED','PAYMENT_NOT_COMPLETED'))
    );  -- 취소된 주문에만 정해진 사유가 있음 (D-BIL-57)
ALTER TABLE purchase_order
    ADD CONSTRAINT ck_order_paid CHECK (
        paid_at IS NULL OR status = 'COMPLETED'
    );  -- 결제 성공 시각은 완료 주문에만 있음

-- pass
CREATE UNIQUE INDEX uq_pass_order ON pass (order_id)
    WHERE order_id IS NOT NULL;  -- 주문 하나에 이용권 한 장. 결제 종료가 여러 번 와도 한 장
CREATE UNIQUE INDEX uq_pass_succession ON pass (succession_request_id)
    WHERE succession_request_id IS NOT NULL;  -- 승계 요청 하나에 이용권 한 장
ALTER TABLE pass
    ADD CONSTRAINT ck_pass_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식
ALTER TABLE pass
    ADD CONSTRAINT ck_pass_source CHECK (
        (issue_type = 'PURCHASE' AND order_id IS NOT NULL AND succession_request_id IS NULL) OR (issue_type = 'SUCCESSION' AND order_id IS NULL AND succession_request_id IS NOT NULL AND price = 0 AND payment_id IS NULL)
    );  -- 구매 이용권은 주문에, 승계 이용권은 승계 요청에 연결. 승계는 0원이고 원 결제가 없음
ALTER TABLE pass
    ADD CONSTRAINT ck_pass_payment CHECK (
        (payment_id IS NULL) = (payment_item_id IS NULL) AND (payment_id IS NULL OR price > 0)
    );  -- 원 결제와 항목은 함께 있고 유상 이용권에만 있음
ALTER TABLE pass
    ADD CONSTRAINT ck_pass_terms CHECK (
        price >= 0 AND ride_minutes > 0 AND valid_days > 0 AND valid_use_count >= 0 AND (partial_refund IS NULL OR partial_refund IN ('NONE','PRORATED'))
    );  -- 상품 조건의 범위
ALTER TABLE pass
    ADD CONSTRAINT ck_pass_period CHECK (
        (started_at IS NULL) = (expires_at IS NULL) AND (is_expiry_fixed OR (valid_use_count = 0) = (expires_at IS NULL))
    );  -- 시작과 만료는 함께 있음. 일반 이용권은 유효 대여가 있을 때만 유효기간이 있음(D-BIL-15)
ALTER TABLE pass
    ADD CONSTRAINT ck_pass_fixed CHECK (
        NOT is_expiry_fixed OR (issue_type = 'SUCCESSION' AND expires_at IS NOT NULL)
    );  -- 만료 시각 고정은 쓰기 시작한 승계 이용권뿐
ALTER TABLE pass
    ADD CONSTRAINT ck_pass_status CHECK (
        status IN ('ISSUED','REFUNDING','REFUNDED','VOID')
    );  -- 허용된 상태만 저장
ALTER TABLE pass
    ADD CONSTRAINT ck_pass_ended CHECK (
        (status IN ('REFUNDED','VOID')) = (ended_at IS NOT NULL)
    );  -- 효력이 끝난 이용권에만 종료 시각이 있음

-- pass_usage
CREATE UNIQUE INDEX uq_usage_rental ON pass_usage (rental_id)
    WHERE rental_id IS NOT NULL;  -- 대여 하나는 유효 사용으로 한 번만 기록. EV-RNT-01과 EV-RNT-02가 둘 다 와도 한 번
ALTER TABLE pass_usage
    ADD CONSTRAINT ck_usage_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식
ALTER TABLE pass_usage
    ADD CONSTRAINT ck_usage_status CHECK (
        status IN ('MARKED','USED','RELEASED','INVALID')
    );  -- 허용된 상태만 저장
ALTER TABLE pass_usage
    ADD CONSTRAINT ck_usage_used CHECK (
        status <> 'USED' OR (rental_id IS NOT NULL AND ride_started_at IS NOT NULL)
    );  -- 사용 확정에는 대여 번호와 시작 시각이 있음
ALTER TABLE pass_usage
    ADD CONSTRAINT ck_usage_held CHECK (
        NOT is_confirm_held OR (status IN ('MARKED','RELEASED') AND rental_id IS NOT NULL AND ride_started_at IS NOT NULL)
    );  -- 보관한 확정은 아직 확정되지 않은 행에만 있고 대여 번호와 시작 시각을 함께 둠

-- pass_refund
ALTER TABLE pass_refund
    ADD CONSTRAINT uq_prefund_request UNIQUE (user_id, request_key);  -- 같은 환불 요청은 시도 하나(F-BIL-04 A1)
CREATE UNIQUE INDEX uq_prefund_active ON pass_refund (pass_id)
    WHERE status = 'CHECKING';  -- 이용권 하나에 진행 중 환불은 하나. 이중 환불 방지
ALTER TABLE pass_refund
    ADD CONSTRAINT ck_prefund_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식
ALTER TABLE pass_refund
    ADD CONSTRAINT ck_prefund_amount CHECK (
        amount > 0 AND refund_rule IN ('FULL','PRORATED')
    );  -- 0원 환불을 만들지 않음
ALTER TABLE pass_refund
    ADD CONSTRAINT ck_prefund_status CHECK (
        status IN ('CHECKING','COMPLETED','REJECTED')
    );  -- 허용된 상태만 저장
ALTER TABLE pass_refund
    ADD CONSTRAINT ck_prefund_closed CHECK (
        (status = 'CHECKING') = (closed_at IS NULL)
    );  -- 확인 중일 때만 종료 시각이 빔
ALTER TABLE pass_refund
    ADD CONSTRAINT ck_prefund_split CHECK (
        status <> 'COMPLETED' OR (card_cancel_amount IS NOT NULL AND mileage_restore_amount IS NOT NULL AND card_cancel_amount >= 0 AND mileage_restore_amount >= 0 AND card_cancel_amount + mileage_restore_amount = amount)
    );  -- 완료된 환불의 두 몫을 더하면 요청액과 같음. 다르면 반영하지 않고 운영 확인으로 넘김(F-BIL-19 E1)

-- succession_request
CREATE UNIQUE INDEX uq_succ_id ON succession_request (succession_id)
    WHERE succession_id IS NOT NULL;  -- 저장 번호가 겹치지 않음
CREATE UNIQUE INDEX uq_succ_origin ON succession_request (tenant_id, source_system_id, source_pass_id)
    WHERE outcome = 'STORED';  -- 같은 원본은 한 번만 저장. 반영 요청 번호가 달라도, 다른 회원으로 와도 두 번째는 들어가지 않음
ALTER TABLE succession_request
    ADD CONSTRAINT ck_succ_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식
ALTER TABLE succession_request
    ADD CONSTRAINT ck_succ_source CHECK (
        source_system_id ~ '^[A-Z0-9_]{1,40}$' AND source_status IN ('ACTIVE','EXPIRED','CANCELED','REFUNDED') AND (outcome = 'HELD' OR (ride_minutes IS NOT NULL AND valid_days IS NOT NULL AND ride_minutes > 0 AND valid_days > 0))
    );  -- 원천 시스템 식별값의 형식과 받은 조건의 범위. 조건이 빠졌거나 0 이하인 건은 보류로만 남길 수 있음
ALTER TABLE succession_request
    ADD CONSTRAINT ck_succ_used CHECK (
        outcome = 'HELD' OR (is_used AND source_started_at IS NOT NULL AND source_expires_at IS NOT NULL) OR (NOT is_used AND source_started_at IS NULL AND source_expires_at IS NULL)
    );  -- 쓰기 시작한 이용권에만 원래 시작·만료 시각이 있음
ALTER TABLE succession_request
    ADD CONSTRAINT ck_succ_outcome CHECK (
        (outcome = 'STORED' AND succession_id IS NOT NULL AND initial_state IS NOT NULL AND current_state IS NOT NULL AND reject_reason IS NULL AND hold_reason IS NULL) OR (outcome = 'WITHDRAWING' AND succession_id IS NULL AND initial_state IS NULL AND current_state IS NULL AND withdrawal_request_id IS NOT NULL AND reject_reason IS NULL AND hold_reason IS NULL) OR (outcome = 'REJECTED' AND succession_id IS NULL AND initial_state IS NULL AND current_state IS NULL AND reject_reason IS NOT NULL AND hold_reason IS NULL) OR (outcome = 'HELD' AND succession_id IS NULL AND initial_state IS NULL AND current_state IS NULL AND reject_reason IS NULL AND hold_reason IS NOT NULL)
    );  -- 저장한 건에만 저장 번호와 발급 상태가 있고, 저장하지 않은 건은 탈퇴 요청 번호, 거절 사유, 보류 사유 가운데 하나를 가짐
ALTER TABLE succession_request
    ADD CONSTRAINT ck_succ_state CHECK (
        (initial_state IS NULL OR initial_state IN ('ISSUED','WAITING','EXPIRED')) AND (current_state IS NULL OR current_state IN ('ISSUED','WAITING','EXPIRED','LAPSED','VOID')) AND (reject_reason IS NULL OR reject_reason IN ('WITHDRAWAL_CONFIRMED')) AND (hold_reason IS NULL OR hold_reason IN ('INVALID_TERMS','OWNED_BY_OTHER','UNSUPPORTED_CONDITION'))
    );  -- 허용된 값만 저장

-- rental_charge
ALTER TABLE rental_charge
    ADD CONSTRAINT ck_charge_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식
ALTER TABLE rental_charge
    ADD CONSTRAINT ck_charge_value CHECK (
        applied_revision >= 1 AND amount >= 0 AND (NOT is_no_charge_end OR amount = 0)
    );  -- 차수는 1부터, 요금은 0 이상, 요금 없이 종료는 0원

-- charge_revision
CREATE UNIQUE INDEX uq_rev_held ON charge_revision (rental_id)
    WHERE result = 'HELD';  -- 대여 하나에 보관한 정정은 하나. 더 큰 차수를 보관하면 앞의 것을 `SUPERSEDED`로 바꿈
ALTER TABLE charge_revision
    ADD CONSTRAINT ck_rev_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식
ALTER TABLE charge_revision
    ADD CONSTRAINT ck_rev_value CHECK (
        revision >= 1 AND amount >= 0 AND (NOT is_no_charge_end OR amount = 0)
    );  -- 차수와 금액의 범위
ALTER TABLE charge_revision
    ADD CONSTRAINT ck_rev_result CHECK (
        result IN ('APPLIED','REJECTED','HELD','SUPERSEDED')
    );  -- 허용된 결과만 저장
ALTER TABLE charge_revision
    ADD CONSTRAINT ck_rev_reject CHECK (
        (result = 'REJECTED') = (reject_reason IS NOT NULL) AND (reject_reason IS NULL OR reject_reason IN ('TENANT_MISMATCH','NOT_THEFT_CHARGE','AMOUNT_INCREASED','REFUND_OVER_PAID'))
    );  -- 최종 거절에만 사유가 있음. 사유 누락 0건
ALTER TABLE charge_revision
    ADD CONSTRAINT ck_rev_processed CHECK (
        (result IN ('APPLIED','REJECTED')) = (processed_at IS NOT NULL)
    );  -- 결과를 저장한 차수에만 처리 시각이 있음. EV-BIL-01을 보낸 차수와 같음

-- arrears
ALTER TABLE arrears
    ADD CONSTRAINT uq_arrears_rental UNIQUE (rental_id);  -- 대여 하나에 미납 하나. 중복 청구 방지
ALTER TABLE arrears
    ADD CONSTRAINT ck_arrears_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식
ALTER TABLE arrears
    ADD CONSTRAINT ck_arrears_amount CHECK (
        initial_amount > 0 AND amount >= 0 AND amount <= initial_amount
    );  -- 정정은 감액만. 현재 확정액이 최초 청구액을 넘지 않음
ALTER TABLE arrears
    ADD CONSTRAINT ck_arrears_status CHECK (
        status IN ('UNPAID','PAID','CANCELED')
    );  -- 허용된 상태만 저장
ALTER TABLE arrears
    ADD CONSTRAINT ck_arrears_paid CHECK (
        (status = 'PAID') = (paid_amount IS NOT NULL) AND (status = 'PAID') = (payment_item_id IS NOT NULL) AND (status = 'PAID') = (payment_id IS NOT NULL) AND (status = 'PAID') = (paid_at IS NOT NULL)
    );  -- 납부 완료에만 납부액과 원 결제 항목이 있음
ALTER TABLE arrears
    ADD CONSTRAINT ck_arrears_canceled CHECK (
        (status = 'CANCELED') = (canceled_at IS NOT NULL) AND (status <> 'CANCELED' OR amount = 0)
    );  -- 취소는 0원으로 정정된 미납뿐
ALTER TABLE arrears
    ADD CONSTRAINT ck_arrears_active CHECK (
        active_request_id IS NULL OR status = 'UNPAID'
    );  -- 진행 중 결제 표시는 미납 상태에만 있음
ALTER TABLE arrears
    ADD CONSTRAINT ck_arrears_refund CHECK (
        refunded_total >= 0 AND refunded_total <= refund_requested_total AND (refund_requested_total = 0 OR (paid_amount IS NOT NULL AND refund_requested_total <= paid_amount - amount))
    );  -- 환불 요청 합계가 최초 납부액을 넘지 않고, 감액한 만큼만 요청

-- arrears_payment
ALTER TABLE arrears_payment
    ADD CONSTRAINT uq_apay_request UNIQUE (user_id, request_key);  -- 같은 납부 요청은 시도 하나(F-BIL-06 A1)
CREATE UNIQUE INDEX uq_apay_payment ON arrears_payment (payment_id)
    WHERE payment_id IS NOT NULL;  -- 결제 번호 하나에 시도 하나
ALTER TABLE arrears_payment
    ADD CONSTRAINT ck_apay_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식
ALTER TABLE arrears_payment
    ADD CONSTRAINT ck_apay_status CHECK (
        total_amount > 0 AND status IN ('CHECKING','APPLIED','ENDED')
    );  -- 허용된 상태만 저장
ALTER TABLE arrears_payment
    ADD CONSTRAINT ck_apay_closed CHECK (
        (status = 'CHECKING') = (closed_at IS NULL)
    );  -- 확인 중일 때만 종료 시각이 빔
ALTER TABLE arrears_payment
    ADD CONSTRAINT ck_apay_end CHECK (
        (status = 'ENDED') = (end_reason IS NOT NULL) AND (end_reason IS NULL OR end_reason IN ('PAYMENT_CREATE_REJECTED','PAYMENT_NOT_COMPLETED'))
    );  -- 결제 종료로 끝난 요청에만 정해진 사유가 있음 (D-BIL-57)

-- arrears_payment_item
ALTER TABLE arrears_payment_item
    ADD CONSTRAINT uq_apitem_seq UNIQUE (request_id, item_seq);  -- 순서가 겹치지 않음
ALTER TABLE arrears_payment_item
    ADD CONSTRAINT ck_apitem_amount CHECK (
        amount > 0 AND item_seq >= 1
    );  -- 0원 항목을 만들지 않음

-- charge_correction
ALTER TABLE charge_correction
    ADD CONSTRAINT ck_corr_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식
ALTER TABLE charge_correction
    ADD CONSTRAINT ck_corr_amount CHECK (
        revision >= 2 AND after_amount >= 0 AND after_amount <= before_amount AND refund_amount >= 0 AND refund_amount <= before_amount - after_amount
    );  -- 감액만. 차액은 줄어든 금액을 넘지 않음
ALTER TABLE charge_correction
    ADD CONSTRAINT ck_corr_status CHECK (
        status IN ('FIXED','REFUND_WAIT','REFUNDED','MANUAL')
    );  -- 허용된 상태만 저장
ALTER TABLE charge_correction
    ADD CONSTRAINT ck_corr_refund CHECK (
        (status = 'FIXED') = (refund_amount = 0) AND (status = 'FIXED') = (attempt_seq = 0) AND (status = 'REFUNDED') = (completed_at IS NOT NULL)
    );  -- 차액이 없으면 정정 완료로 끝남. 차액이 있으면 시도 순번이 1 이상

-- diff_refund
ALTER TABLE diff_refund
    ADD CONSTRAINT uq_drefund_seq UNIQUE (rental_id, revision, attempt_seq);  -- 정정 하나에 같은 순번이 두 번 생기지 않음
CREATE UNIQUE INDEX uq_drefund_open ON diff_refund (rental_id, revision)
    WHERE status IN ('WAITING','REQUESTED');  -- 정정 하나에 진행 중 시도는 하나. 미확정 중에는 새 순번을 열 수 없음
ALTER TABLE diff_refund
    ADD CONSTRAINT ck_drefund_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식
ALTER TABLE diff_refund
    ADD CONSTRAINT ck_drefund_id CHECK (
        refund_reason_id = rental_id || ':' || revision::text || ':' || attempt_seq::text AND attempt_seq >= 1 AND amount > 0
    );  -- 환불 사유 번호가 세 값과 어긋나지 않음
ALTER TABLE diff_refund
    ADD CONSTRAINT ck_drefund_status CHECK (
        status IN ('WAITING','REQUESTED','COMPLETED','FAILED')
    );  -- 허용된 상태만 저장
ALTER TABLE diff_refund
    ADD CONSTRAINT ck_drefund_decline CHECK (
        decline_reason IS NULL OR (fail_reason IS NOT NULL AND decline_reason IN ('NOT_APPROVED','OVER_AMOUNT','ANOMALY'))
    );  -- 취소 거절 사유는 실패 사유가 있는 시도에만 있고 payment의 세 값만 저장. 실패 뒤 늦게 완료돼도 남음
ALTER TABLE diff_refund
    ADD CONSTRAINT ck_drefund_restart CHECK (
        (attempt_seq = 1) = (restarted_by IS NULL)
    );  -- 두 번째 시도부터는 연 담당자가 남음

-- ops_case
ALTER TABLE ops_case
    ADD CONSTRAINT uq_case_target UNIQUE (case_type, target_type, target_id);  -- 같은 일로 건과 경보가 두 번 생기지 않음. 같은 정정·같은 확정이 다시 와도 한 건. 다시 온 탈퇴 확정의 재경보는 ERD 3.16을 따름
ALTER TABLE ops_case
    ADD CONSTRAINT ck_case_tenant CHECK (
        tenant_id IS NULL OR tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식
ALTER TABLE ops_case
    ADD CONSTRAINT ck_case_type CHECK (
        case_type IN ('LATE_SUCCESS','RESULT_MISMATCH','DIFF_REFUND_FAILED','CORRECTION_REJECTED','CHARGE_CONFLICT','REFUNDED_PASS_RIDE','WITHDRAWAL_CONFLICT') AND handling IN ('ASSIGN','ROOT','RECORD') AND target_type IN ('ORDER','ARREARS_PAYMENT','PASS_REFUND','DIFF_REFUND','CHARGE_REVISION','PASS_USAGE','WITHDRAWAL') AND status IN ('OPEN','CLOSED')
    );  -- 허용된 값만 저장
ALTER TABLE ops_case
    ADD CONSTRAINT ck_case_closed CHECK (
        (status = 'CLOSED') = (closed_at IS NOT NULL)
    );  -- 닫힌 건에만 닫은 시각이 있음
ALTER TABLE ops_case
    ADD CONSTRAINT ck_case_assign CHECK (
        (assignee_id IS NULL) = (assignee_version IS NULL) AND (assignee_id IS NULL) = (assigned_by IS NULL) AND (assignee_id IS NULL) = (assigned_at IS NULL) AND (assignee_id IS NULL OR handling = 'ASSIGN') AND assign_seq >= 0
    );  -- 배정 정보는 함께 있거나 함께 비고, 수동 확인 건에만 있음

-- ops_case_history
ALTER TABLE ops_case_history
    ADD CONSTRAINT ck_chist_value CHECK (
        action IN ('OPENED','ASSIGNED','RELEASED','CHECKED','RESTARTED','CLOSED') AND actor_type IN ('SYSTEM','MASTER','OPERATOR')
    );  -- 허용된 값만 저장
ALTER TABLE ops_case_history
    ADD CONSTRAINT ck_chist_actor CHECK (
        (actor_type = 'SYSTEM') = (actor_id IS NULL) AND (action <> 'RESTARTED' OR reason IS NOT NULL)
    );  -- 사람의 처리에는 계정 번호가, 재시작에는 조치 사유가 남음

-- billing_operator
ALTER TABLE billing_operator
    ADD CONSTRAINT ck_operator_status CHECK (
        status IN ('ACTIVE','STOPPED') AND state_version >= 0
    );  -- 허용된 상태만 저장

-- tenant_snapshot
ALTER TABLE tenant_snapshot
    ADD CONSTRAINT ck_tenant_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식
ALTER TABLE tenant_snapshot
    ADD CONSTRAINT ck_tenant_status CHECK (
        (current_status IS NULL AND is_purchase_allowed IS NULL AND applied_no IS NULL AND applied_at IS NULL AND latest_change_no IS NULL) OR (current_status IS NOT NULL AND current_status IN ('REGISTERED','READY','ACTIVE','PAUSED','ENDED') AND is_purchase_allowed IS NOT NULL AND applied_no IS NOT NULL AND applied_at IS NOT NULL AND latest_change_no IS NOT NULL)
    );  -- 상태를 받기 전에는 상태 칸이 모두 비고, 받은 뒤에는 모두 참
ALTER TABLE tenant_snapshot
    ADD CONSTRAINT ck_tenant_schedule CHECK (
        (reservation_no IS NULL AND scheduled_status IS NULL AND is_scheduled_purchase_allowed IS NULL AND scheduled_at IS NULL) OR (current_status IS NOT NULL AND reservation_no IS NOT NULL AND scheduled_status IS NOT NULL AND scheduled_status IN ('REGISTERED','READY','ACTIVE','PAUSED','ENDED') AND is_scheduled_purchase_allowed IS NOT NULL AND scheduled_at IS NOT NULL)
    );  -- 예정 칸은 함께 있거나 함께 빔
ALTER TABLE tenant_snapshot
    ADD CONSTRAINT ck_tenant_name CHECK (
        (tenant_name IS NULL) = (info_change_no IS NULL)
    );  -- 이름과 정보 변경 번호는 함께 있음

-- closure_notice_job
ALTER TABLE closure_notice_job
    ADD CONSTRAINT ck_njob_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식
ALTER TABLE closure_notice_job
    ADD CONSTRAINT ck_njob_status CHECK (
        notice_status IN ('PAUSED','ENDED') AND job_status IN ('RUNNING','DONE','STOPPED')
    );  -- 허용된 값만 저장
ALTER TABLE closure_notice_job
    ADD CONSTRAINT ck_njob_finished CHECK (
        (job_status = 'RUNNING') = (finished_at IS NULL)
    );  -- 진행 중일 때만 종료 시각이 빔

-- closure_notice_sent
ALTER TABLE closure_notice_sent
    ADD CONSTRAINT ck_nsent_by CHECK (
        requested_by IN ('JOB','ISSUE')
    );  -- 허용된 값만 저장

-- policy_copy
ALTER TABLE policy_copy
    ADD CONSTRAINT ck_policy_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식
ALTER TABLE policy_copy
    ADD CONSTRAINT ck_policy_refund CHECK (
        num_nonnulls(refund_window_days, partial_refund) IN (0, 2) AND (refund_window_days IS NULL OR (refund_window_days >= 0 AND partial_refund IN ('NONE','PRORATED'))) AND change_seq >= 0
    );  -- 환불 기준의 범위

-- pass_product
ALTER TABLE pass_product
    ADD CONSTRAINT ck_product_terms CHECK (
        price >= 0 AND ride_minutes > 0 AND valid_days > 0
    );  -- 상품 조건의 범위

-- policy_sync
ALTER TABLE policy_sync
    ADD CONSTRAINT ck_psync_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식
ALTER TABLE policy_sync
    ADD CONSTRAINT ck_psync_seq CHECK (
        last_change_seq >= 0
    );  -- 변경 순서의 범위

-- 03  외래 키(같은 스키마 안에서만)

ALTER TABLE pass
    ADD CONSTRAINT fk_pass_purchase_order FOREIGN KEY (order_id)
    REFERENCES purchase_order (order_id);  -- 주문 없는 구매 이용권이 생기지 않음
ALTER TABLE pass
    ADD CONSTRAINT fk_pass_succession_request FOREIGN KEY (succession_request_id)
    REFERENCES succession_request (request_id);  -- 승계 요청 없는 승계 이용권이 생기지 않음
ALTER TABLE pass_usage
    ADD CONSTRAINT fk_pass_usage_pass FOREIGN KEY (pass_id)
    REFERENCES pass (pass_id);  -- 없는 이용권의 사용 기록이 생기지 않음
ALTER TABLE pass_refund
    ADD CONSTRAINT fk_pass_refund_pass FOREIGN KEY (pass_id)
    REFERENCES pass (pass_id);  -- 없는 이용권의 환불이 생기지 않음
ALTER TABLE succession_alias
    ADD CONSTRAINT fk_succession_alias_succession_request FOREIGN KEY (request_id)
    REFERENCES succession_request (request_id);  -- 처음 건 없이 연결만 남지 않음
ALTER TABLE charge_revision
    ADD CONSTRAINT fk_charge_revision_rental_charge FOREIGN KEY (rental_id)
    REFERENCES rental_charge (rental_id);  -- 요금 확정 결과 없는 차수 기록이 생기지 않음
ALTER TABLE arrears
    ADD CONSTRAINT fk_arrears_rental_charge FOREIGN KEY (rental_id)
    REFERENCES rental_charge (rental_id);  -- 요금 확정 없는 미납이 생기지 않음
ALTER TABLE arrears
    ADD CONSTRAINT fk_arrears_arrears_payment FOREIGN KEY (active_request_id)
    REFERENCES arrears_payment (request_id);  -- 진행 중 표시는 실제 결제 요청을 가리킴
ALTER TABLE arrears_payment_item
    ADD CONSTRAINT fk_arrears_payment_item_arrears_payment FOREIGN KEY (request_id)
    REFERENCES arrears_payment (request_id);  -- 요청 없는 항목이 생기지 않음
ALTER TABLE arrears_payment_item
    ADD CONSTRAINT fk_arrears_payment_item_arrears FOREIGN KEY (arrears_id)
    REFERENCES arrears (arrears_id);  -- 없는 미납을 결제하지 않음
ALTER TABLE arrears_payment_key
    ADD CONSTRAINT fk_arrears_payment_key_arrears_payment FOREIGN KEY (request_id)
    REFERENCES arrears_payment (request_id);  -- 요청 없이 고유값만 남지 않음
ALTER TABLE charge_correction
    ADD CONSTRAINT fk_charge_correction_charge_revision FOREIGN KEY (rental_id, revision)
    REFERENCES charge_revision (rental_id, revision);  -- 받은 차수의 정정만 기록
ALTER TABLE charge_correction
    ADD CONSTRAINT fk_charge_correction_arrears FOREIGN KEY (arrears_id)
    REFERENCES arrears (arrears_id);  -- 대상 미납이 있어야 함
ALTER TABLE diff_refund
    ADD CONSTRAINT fk_diff_refund_charge_correction FOREIGN KEY (rental_id, revision)
    REFERENCES charge_correction (rental_id, revision);  -- 정정 없는 차액 환불이 생기지 않음
ALTER TABLE ops_case_history
    ADD CONSTRAINT fk_ops_case_history_ops_case FOREIGN KEY (case_id)
    REFERENCES ops_case (case_id);  -- 건 없는 이력이 생기지 않음
ALTER TABLE closure_notice_sent
    ADD CONSTRAINT fk_closure_notice_sent_closure_notice_job FOREIGN KEY (tenant_id, applied_no)
    REFERENCES closure_notice_job (tenant_id, applied_no);  -- 작업 없는 요청 기록이 생기지 않음
ALTER TABLE pass_product
    ADD CONSTRAINT fk_pass_product_policy_copy FOREIGN KEY (tenant_id, policy_version)
    REFERENCES policy_copy (tenant_id, policy_version) ON DELETE CASCADE;  -- 버전을 지우면 상품도 함께 지움

-- 04  색인

CREATE INDEX ix_wlock_confirmed ON withdrawal_lock (user_id)
    WHERE status = 'CONFIRMED';  -- 탈퇴가 확정된 회원인지 확인(F-BIL-23 2단계)
CREATE INDEX ix_order_user ON purchase_order (user_id, requested_at DESC);  -- 회원의 주문 조회
CREATE INDEX ix_order_tenant_user ON purchase_order (tenant_id, user_id);  -- 그 지자체에서 이용권을 산 적이 있는 회원 찾기
CREATE INDEX ix_order_check ON purchase_order (next_check_at)
    WHERE status = 'PENDING';  -- 미결 결제 확인 대상
CREATE INDEX ix_pass_user ON pass (user_id, tenant_id, status);  -- 회원의 이용권 목록, 그 지자체의 유효 이용권 확인
CREATE INDEX ix_pass_holder ON pass (tenant_id, user_id)
    WHERE status IN ('ISSUED','REFUNDING');  -- 운영 중지·종료 알림의 보유자를 회원 번호 순서로 찾기
CREATE INDEX ix_usage_pass ON pass_usage (pass_id, status);  -- 이용권의 유효 대여 수와 진행 중 사용 표시 확인
CREATE INDEX ix_usage_stale ON pass_usage (marked_at)
    WHERE status = 'MARKED';  -- 24시간 넘게 남은 사용 표시 찾기(하루 한 번)
CREATE INDEX ix_prefund_check ON pass_refund (next_check_at)
    WHERE status = 'CHECKING';  -- 미결 환불 확인 대상
CREATE INDEX ix_succ_waiting ON succession_request (user_id, tenant_id, received_at)
    WHERE current_state = 'WAITING';  -- 승계 대기를 받은 순서대로 찾기. 1분 주기 발급과 내 이용권 목록
CREATE INDEX ix_succ_withdrawing ON succession_request (user_id)
    WHERE outcome = 'WITHDRAWING';  -- 탈퇴 확정 때 미저장 건을 최종 거절로 바꾸기
CREATE INDEX ix_alias_request ON succession_alias (request_id);  -- 처음 건에 연결된 번호 찾기
CREATE INDEX ix_charge_user ON rental_charge (user_id, tenant_id);  -- 회원·지자체 귀속 대조(F-BIL-07 1단계)
CREATE INDEX ix_arrears_user ON arrears (user_id, status, tenant_id, occurred_at);  -- 내 미납 내역과 전국·지자체별 합계
CREATE INDEX ix_arrears_tenant ON arrears (tenant_id, status, user_id);  -- 지자체 미수금과 이용자별 미납
CREATE INDEX ix_apay_user ON arrears_payment (user_id, requested_at DESC);  -- 회원의 납부 시도 조회
CREATE INDEX ix_apay_check ON arrears_payment (next_check_at)
    WHERE status = 'CHECKING';  -- 미결 결제 확인 대상
CREATE INDEX ix_apitem_arrears ON arrears_payment_item (arrears_id);  -- 미납의 납부 시도 이력
CREATE INDEX ix_apkey_request ON arrears_payment_key (request_id);  -- 요청에 연결된 고유값 찾기
CREATE INDEX ix_corr_open ON charge_correction (user_id)
    WHERE status IN ('REFUND_WAIT','MANUAL');  -- 탈퇴 전 진행 중 차액 환불 확인(F-BIL-13 E1)
CREATE INDEX ix_corr_arrears ON charge_correction (arrears_id);  -- 미납의 정정 이력
CREATE INDEX ix_drefund_check ON diff_refund (next_check_at)
    WHERE status IN ('WAITING','REQUESTED');  -- 차액 환불 요청과 확인 대상
CREATE INDEX ix_case_waiting ON ops_case (opened_at)
    WHERE handling = 'ASSIGN' AND status = 'OPEN' AND assignee_id IS NULL;  -- 중앙 MASTER의 배정 대기 목록
CREATE INDEX ix_case_assignee ON ops_case (assignee_id)
    WHERE status = 'OPEN';  -- 담당자의 배정 건 조회, 담당 계정이 중지됐을 때 해제할 건 찾기
CREATE INDEX ix_chist_case ON ops_case_history (case_id, occurred_at);  -- 건별 이력 조회
CREATE INDEX ix_njob_running ON closure_notice_job (tenant_id)
    WHERE job_status = 'RUNNING';  -- 이어서 처리할 작업 찾기
CREATE INDEX ix_policy_current ON policy_copy (tenant_id, effective_at DESC, change_seq DESC);  -- 현재 버전 찾기

-- 05  공통 테이블(공통 API·DB 규격 10장). 쓰지 않는 공통 테이블은 만들지 않는다(Billing_ERD.md 5장).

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

-- billing 추가 색인. 요금 처리 결과(EV-BIL-01)와 알림 요청(EV-BIL-03)을 따로 발행한다(D-BIL-27).
CREATE INDEX ix_outbox_pending_type ON outbox_event (event_type, next_attempt_at)
    WHERE status = 'PENDING';

-- billing 추가 색인. 대량 알림이 쌓여도 같은 토픽·같은 키의 앞 줄을 빨리 찾는다(D-BIL-27).
CREATE INDEX ix_outbox_pending_key ON outbox_event (topic, message_key, event_id)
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

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON member
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON withdrawal_lock
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON purchase_order
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON pass
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON pass_usage
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON pass_refund
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON succession_request
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON succession_alias
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON rental_charge
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON charge_revision
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON arrears
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON arrears_payment
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON arrears_payment_item
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON charge_correction
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON diff_refund
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON ops_case
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON ops_case_history
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON billing_operator
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON tenant_snapshot
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON closure_notice_job
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON closure_notice_sent
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON policy_copy
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON pass_product
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON policy_sync
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON arrears_payment_key
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON outbox_event
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();

COMMIT;
