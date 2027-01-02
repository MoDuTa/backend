-- 모두타 데이터베이스 설계안 · PostgreSQL
-- 사용법   새 DB 또는 비어 있는 대상 스키마에서 파일 전체를 단독으로 실행한다.
-- 주의     현재 운영 중인 DB의 변경 스크립트로 사용하지 않는다.
-- 범위     데이터 삭제, 계정 발급, 권한 부여, 외부 서비스 호출은 포함하지 않는다.
--          애플리케이션은 서비스 전용 계정(central_mileage_app)과 이 스키마만 사용한다.

BEGIN;

-- 모두타   /   Mileage · 마일리지   /   central_mileage
-- 기준  Mileage_ERD.md · 공통 API·DB 규격 5·7·10장
-- 업무 24개, 공통 1개(outbox_event). 다른 서비스의 번호는 참조값으로만 저장한다.
-- 같은 이름의 테이블이 이미 있으면 실패한다.

CREATE SCHEMA IF NOT EXISTS central_mileage;
SET LOCAL search_path TO central_mileage;

-- 01  업무 테이블

-- 3.1  마일리지 지급 기준의 한 판. 바꿀 때마다 새 행
CREATE TABLE payout_rule (
    rule_id                             varchar(40) NOT NULL,
    rule_seq                            bigint GENERATED ALWAYS AS IDENTITY NOT NULL,
    min_payout                          integer NOT NULL,
    max_payout                          integer NOT NULL,
    ride_limit                          integer NOT NULL,
    daily_limit                         integer NOT NULL,
    monthly_limit                       integer NOT NULL,
    change_reason                       varchar(300),
    changed_by                          varchar(40) NOT NULL,
    effective_at                        timestamptz NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_payout_rule PRIMARY KEY (rule_id)
);
COMMENT ON TABLE payout_rule IS '마일리지 지급 기준의 한 판. 바꿀 때마다 새 행';
COMMENT ON COLUMN payout_rule.rule_id IS '기준 번호. mileage가 발급 [F-MIL-01·05·06·10]';
COMMENT ON COLUMN payout_rule.rule_seq IS '저장 순서. 가장 큰 값의 행이 지금 유효한 기준 [F-MIL-01·05·06·10]';
COMMENT ON COLUMN payout_rule.min_payout IS '최소 지급 기준(P). 이보다 작은 AI 지급액은 0P, 이보다 적은 남은 예산은 소진 중단 [F-MIL-01·02·05·06·10]';
COMMENT ON COLUMN payout_rule.max_payout IS '건당 최대 지급 상한(P). 넘는 AI 지급액은 이 값으로 자름 [F-MIL-01·05·06]';
COMMENT ON COLUMN payout_rule.ride_limit IS '1인 1회 적립 한도(P). 대여 건과 반납 건의 합 [F-MIL-01·06]';
COMMENT ON COLUMN payout_rule.daily_limit IS '1인 하루 적립 한도(P) [F-MIL-01·03·06]';
COMMENT ON COLUMN payout_rule.monthly_limit IS '1인 한 달 적립 한도(P) [F-MIL-01·03·06]';
COMMENT ON COLUMN payout_rule.change_reason IS '변경 사유 [F-MIL-01]';
COMMENT ON COLUMN payout_rule.changed_by IS '저장한 중앙 MASTER의 계정 번호. 배포 때 넣는 첫 행은 SYSTEM [F-MIL-01]';
COMMENT ON COLUMN payout_rule.effective_at IS '적용 시각. 저장한 시각 [F-MIL-01]';
COMMENT ON COLUMN payout_rule.created_at IS '생성 시각';
COMMENT ON COLUMN payout_rule.updated_at IS '최종 변경 시각';

-- 3.2  회계연도 하나의 총예산과 적립분 소멸 누계
CREATE TABLE annual_budget (
    fiscal_year                         integer NOT NULL,
    total_budget                        bigint,
    expired_earned_total                bigint DEFAULT 0 NOT NULL,
    registered_at                       timestamptz,
    changed_at                          timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_annual_budget PRIMARY KEY (fiscal_year)
);
COMMENT ON TABLE annual_budget IS '회계연도 하나의 총예산과 적립분 소멸 누계';
COMMENT ON COLUMN annual_budget.fiscal_year IS '회계연도(1~12월, KST) [F-MIL-02·07·09·10]';
COMMENT ON COLUMN annual_budget.total_budget IS '총예산(P). 등록 전에 소멸 누계만 먼저 생긴 행은 NULL [F-MIL-02·10]';
COMMENT ON COLUMN annual_budget.expired_earned_total IS '적립분 소멸 총액(P). 탈퇴로 소멸한 적립 잔액의 누계. 남은 예산에 더함 [F-MIL-02·07·09·10]';
COMMENT ON COLUMN annual_budget.registered_at IS '총예산을 처음 등록한 시각 [F-MIL-02]';
COMMENT ON COLUMN annual_budget.changed_at IS '총예산을 마지막으로 바꾼 시각 [F-MIL-02]';
COMMENT ON COLUMN annual_budget.created_at IS '생성 시각';
COMMENT ON COLUMN annual_budget.updated_at IS '최종 변경 시각';

-- 3.3  총예산과 지자체 월 예산을 넣거나 바꾼 기록
CREATE TABLE budget_change (
    change_seq                          bigint GENERATED ALWAYS AS IDENTITY NOT NULL,
    scope                               varchar(8) NOT NULL,
    fiscal_year                         integer NOT NULL,
    target_month                        date,
    tenant_id                           varchar(3),
    change_type                         varchar(10) NOT NULL,
    before_amount                       bigint,
    after_amount                        bigint NOT NULL,
    change_reason                       varchar(300),
    changed_by                          varchar(40),
    changed_at                          timestamptz NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_budget_change PRIMARY KEY (change_seq)
);
COMMENT ON TABLE budget_change IS '총예산과 지자체 월 예산을 넣거나 바꾼 기록';
COMMENT ON COLUMN budget_change.change_seq IS '기록 순번 [F-MIL-02·10]';
COMMENT ON COLUMN budget_change.scope IS '무엇을 바꿨는지 [F-MIL-02·10]';
COMMENT ON COLUMN budget_change.fiscal_year IS '회계연도 [F-MIL-02·10]';
COMMENT ON COLUMN budget_change.target_month IS '대상 연월(그달 1일). 총예산이면 NULL [F-MIL-02·10]';
COMMENT ON COLUMN budget_change.tenant_id IS '지자체 번호. 총예산이면 NULL [F-MIL-02·10]';
COMMENT ON COLUMN budget_change.change_type IS '바꾼 방식 [F-MIL-02·10]';
COMMENT ON COLUMN budget_change.before_amount IS '바꾸기 전 금액(P). 처음 넣은 것이면 NULL [F-MIL-02]';
COMMENT ON COLUMN budget_change.after_amount IS '바꾼 뒤 금액(P) [F-MIL-02·10]';
COMMENT ON COLUMN budget_change.change_reason IS '변경 사유 [F-MIL-02]';
COMMENT ON COLUMN budget_change.changed_by IS '바꾼 중앙 MASTER의 계정 번호. 자동 배정은 NULL [F-MIL-02·10]';
COMMENT ON COLUMN budget_change.changed_at IS '바꾼 시각 [F-MIL-02·10]';
COMMENT ON COLUMN budget_change.created_at IS '생성 시각';
COMMENT ON COLUMN budget_change.updated_at IS '최종 변경 시각';

-- 3.4  그달 전국 한도를 한 번 계산한 기록
CREATE TABLE month_plan (
    target_month                        date NOT NULL,
    fiscal_year                         integer NOT NULL,
    plan_status                         varchar(10) NOT NULL,
    remaining_budget                    bigint,
    remaining_months                    integer,
    national_limit                      bigint,
    rule_id                             varchar(40),
    no_budget_at                        timestamptz,
    planned_at                          timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_month_plan PRIMARY KEY (target_month)
);
COMMENT ON TABLE month_plan IS '그달 전국 한도를 한 번 계산한 기록';
COMMENT ON COLUMN month_plan.target_month IS '대상 연월(그달 1일, KST) [F-MIL-02·05·06·10]';
COMMENT ON COLUMN month_plan.fiscal_year IS '회계연도 [F-MIL-10]';
COMMENT ON COLUMN month_plan.plan_status IS '계획 상태 [F-MIL-02·05·06·10]';
COMMENT ON COLUMN month_plan.remaining_budget IS '계산할 때의 회계연도 남은 예산(P) [F-MIL-10]';
COMMENT ON COLUMN month_plan.remaining_months IS '회계연도에 남은 달 수(이번 달 포함) [F-MIL-10]';
COMMENT ON COLUMN month_plan.national_limit IS '그달 전국 한도(P) [F-MIL-10]';
COMMENT ON COLUMN month_plan.rule_id IS '계산에 쓴 지급 기준 [F-MIL-10]';
COMMENT ON COLUMN month_plan.no_budget_at IS '''총예산 없음''으로 기록한 시각. 배정 실패 알림과 운영 경보를 한 번만 보내는 기준 [F-MIL-10]';
COMMENT ON COLUMN month_plan.planned_at IS '계획을 저장한 시각 [F-MIL-10]';
COMMENT ON COLUMN month_plan.created_at IS '생성 시각';
COMMENT ON COLUMN month_plan.updated_at IS '최종 변경 시각';

-- 3.5  월 배정 계획의 지자체별 배정액과 저장 여부
CREATE TABLE month_plan_tenant (
    target_month                        date NOT NULL,
    tenant_id                           varchar(3) NOT NULL,
    planned_amount                      bigint NOT NULL,
    station_count                       integer NOT NULL,
    potential_basis                     bigint NOT NULL,
    is_estimated                        boolean NOT NULL,
    is_saved                            boolean DEFAULT false NOT NULL,
    saved_at                            timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_month_plan_tenant PRIMARY KEY (target_month, tenant_id)
);
COMMENT ON TABLE month_plan_tenant IS '월 배정 계획의 지자체별 배정액과 저장 여부';
COMMENT ON COLUMN month_plan_tenant.target_month IS '대상 연월 [F-MIL-02·05·06·10]';
COMMENT ON COLUMN month_plan_tenant.tenant_id IS '지자체 번호 [F-MIL-02·05·06·10]';
COMMENT ON COLUMN month_plan_tenant.planned_amount IS '배정액(P). 1P 미만은 버림 [F-MIL-02·05·06·10]';
COMMENT ON COLUMN month_plan_tenant.station_count IS '계산에 쓴 대여소 수. 그 지자체의 최신 마일리지 정책에 든 대여소 수 [F-MIL-10]';
COMMENT ON COLUMN month_plan_tenant.potential_basis IS '계산에 쓴 지난달 잠재 지급액(P). 추정값이면 is_estimated가 참 [F-MIL-10]';
COMMENT ON COLUMN month_plan_tenant.is_estimated IS '지난달 기록이 없어 대여소당 평균으로 추정했는지 [F-MIL-10]';
COMMENT ON COLUMN month_plan_tenant.is_saved IS '지자체 월 예산으로 저장했는지 [F-MIL-02·05·06·10]';
COMMENT ON COLUMN month_plan_tenant.saved_at IS '저장한 시각 [F-MIL-10]';
COMMENT ON COLUMN month_plan_tenant.created_at IS '생성 시각';
COMMENT ON COLUMN month_plan_tenant.updated_at IS '최종 변경 시각';

-- 3.6  지자체의 그달 배정 예산과 지급·잠재 지급 누계
CREATE TABLE tenant_month_budget (
    target_month                        date NOT NULL,
    tenant_id                           varchar(3) NOT NULL,
    allocated                           bigint NOT NULL,
    alloc_type                          varchar(10) NOT NULL,
    paid_total                          bigint DEFAULT 0 NOT NULL,
    potential_total                     bigint DEFAULT 0 NOT NULL,
    status                              varchar(10) NOT NULL,
    exhaust_seq                         integer DEFAULT 0 NOT NULL,
    exhausted_at                        timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_tenant_month_budget PRIMARY KEY (target_month, tenant_id)
);
COMMENT ON TABLE tenant_month_budget IS '지자체의 그달 배정 예산과 지급·잠재 지급 누계';
COMMENT ON COLUMN tenant_month_budget.target_month IS '대상 연월(그달 1일, KST) [F-MIL-02·05·06·10]';
COMMENT ON COLUMN tenant_month_budget.tenant_id IS '지자체 번호 [F-MIL-02·05·06·10]';
COMMENT ON COLUMN tenant_month_budget.allocated IS '배정 예산(P) [F-MIL-02·05·06·10]';
COMMENT ON COLUMN tenant_month_budget.alloc_type IS '배정 방식 [F-MIL-02·10]';
COMMENT ON COLUMN tenant_month_budget.paid_total IS '지급 총액(P). 적립을 처리한 시각의 달에 더함. 환불과 탈퇴로 되돌리지 않음 [F-MIL-02·06·10]';
COMMENT ON COLUMN tenant_month_budget.potential_total IS '잠재 지급액(P). 대여 번호마다 한 번 더함 [F-MIL-02·06·10]';
COMMENT ON COLUMN tenant_month_budget.status IS '예산 상태 [F-MIL-02·05·06·10]';
COMMENT ON COLUMN tenant_month_budget.exhaust_seq IS '소진 중단으로 들어간 횟수. 소진 알림의 원인 번호와 대상 일괄 변경의 중복 기준 [F-MIL-02·05·06·10]';
COMMENT ON COLUMN tenant_month_budget.exhausted_at IS '마지막으로 소진 중단이 된 시각 [F-MIL-02·06·10]';
COMMENT ON COLUMN tenant_month_budget.created_at IS '생성 시각';
COMMENT ON COLUMN tenant_month_budget.updated_at IS '최종 변경 시각';

-- 3.7  지자체의 그달 마일리지 사용 총액
CREATE TABLE tenant_month_usage (
    target_month                        date NOT NULL,
    tenant_id                           varchar(3) NOT NULL,
    used_total                          bigint DEFAULT 0 NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_tenant_month_usage PRIMARY KEY (target_month, tenant_id)
);
COMMENT ON TABLE tenant_month_usage IS '지자체의 그달 마일리지 사용 총액';
COMMENT ON COLUMN tenant_month_usage.target_month IS '대상 연월. 사용은 사용 확정 시각, 환불은 환불 완료 시각의 달(KST) [F-MIL-02·04·07·11]';
COMMENT ON COLUMN tenant_month_usage.tenant_id IS '결제 지자체 번호 [F-MIL-02·04·07·11]';
COMMENT ON COLUMN tenant_month_usage.used_total IS '사용 총액(P). 사용 확정에서 더하고 환불 완료에서 뺌. 지난달 결제의 환불이 몰리면 음수가 될 수 있음 [F-MIL-02·04·07·11]';
COMMENT ON COLUMN tenant_month_usage.created_at IS '생성 시각';
COMMENT ON COLUMN tenant_month_usage.updated_at IS '최종 변경 시각';

-- 3.8  지자체별로 마지막에 받은 마일리지 정책
CREATE TABLE tenant_policy (
    tenant_id                           varchar(3) NOT NULL,
    last_policy_seq                     bigint NOT NULL,
    policy_id                           varchar(40) NOT NULL,
    model_version                       varchar(40) NOT NULL,
    forecast_at                         timestamptz NOT NULL,
    valid_from                          timestamptz NOT NULL,
    valid_to                            timestamptz NOT NULL,
    station_count                       integer NOT NULL,
    received_at                         timestamptz NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_tenant_policy PRIMARY KEY (tenant_id)
);
COMMENT ON TABLE tenant_policy IS '지자체별로 마지막에 받은 마일리지 정책';
COMMENT ON COLUMN tenant_policy.tenant_id IS '지자체 번호 [F-MIL-05·10]';
COMMENT ON COLUMN tenant_policy.last_policy_seq IS '마지막으로 반영한 정책 순번. prediction이 지자체 단위로 올림 [F-MIL-05]';
COMMENT ON COLUMN tenant_policy.policy_id IS '정책 번호. prediction의 값 [F-MIL-05]';
COMMENT ON COLUMN tenant_policy.model_version IS '모델 버전 [F-MIL-05]';
COMMENT ON COLUMN tenant_policy.forecast_at IS '예측 기준 시각 [F-MIL-05]';
COMMENT ON COLUMN tenant_policy.valid_from IS '유효 구간의 시작(포함). 그 회차의 예측 기준 시각. AI 응답이 늦었으면 prediction이 결과를 저장한 시각(Prediction D-PRD-19) [F-MIL-05]';
COMMENT ON COLUMN tenant_policy.valid_to IS '유효 구간의 끝(제외) [F-MIL-05]';
COMMENT ON COLUMN tenant_policy.station_count IS '그 정책에 든 대여소 수. 월 배정의 대여소 수 비율에 씀 [F-MIL-10]';
COMMENT ON COLUMN tenant_policy.received_at IS '받은 시각 [F-MIL-05]';
COMMENT ON COLUMN tenant_policy.created_at IS '생성 시각';
COMMENT ON COLUMN tenant_policy.updated_at IS '최종 변경 시각';

-- 3.9  대여소 하나의 마일리지 대상 판정 한 번. 이력으로 쌓임
CREATE TABLE station_target (
    target_seq                          bigint GENERATED ALWAYS AS IDENTITY NOT NULL,
    tenant_id                           varchar(3) NOT NULL,
    station_id                          varchar(40) NOT NULL,
    policy_id                           varchar(40) NOT NULL,
    policy_seq                          bigint NOT NULL,
    model_version                       varchar(40) NOT NULL,
    valid_from                          timestamptz NOT NULL,
    valid_to                            timestamptz NOT NULL,
    ai_rent_amount                      integer NOT NULL,
    ai_return_amount                    integer NOT NULL,
    rule_id                             varchar(40) NOT NULL,
    target_type                         varchar(8) NOT NULL,
    expected_rent                       integer NOT NULL,
    expected_return                     integer NOT NULL,
    decide_cause                        varchar(20) NOT NULL,
    cause_no                            bigint DEFAULT 0 NOT NULL,
    decided_at                          timestamptz NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_station_target PRIMARY KEY (target_seq)
);
COMMENT ON TABLE station_target IS '대여소 하나의 마일리지 대상 판정 한 번. 이력으로 쌓임';
COMMENT ON COLUMN station_target.target_seq IS '판정 순번. 같은 대여소에서 큰 값이 나중 판정 [F-MIL-04·05·06]';
COMMENT ON COLUMN station_target.tenant_id IS '지자체 번호 [F-MIL-04·05·06]';
COMMENT ON COLUMN station_target.station_id IS '대여소 번호. station의 값 [F-MIL-04·05·06]';
COMMENT ON COLUMN station_target.policy_id IS '정책 번호 [F-MIL-05]';
COMMENT ON COLUMN station_target.policy_seq IS '정책 순번 [F-MIL-05·06]';
COMMENT ON COLUMN station_target.model_version IS '모델 버전 [F-MIL-05]';
COMMENT ON COLUMN station_target.valid_from IS '유효 구간의 시작(포함). 정책이면 그 회차의 예측 기준 시각. AI 응답이 늦었으면 prediction이 결과를 저장한 시각(Prediction D-PRD-19) [F-MIL-04·05·06]';
COMMENT ON COLUMN station_target.valid_to IS '유효 구간의 끝(제외) [F-MIL-04·05·06]';
COMMENT ON COLUMN station_target.ai_rent_amount IS 'AI 산정 대여 지급액(P). 안전 범위를 적용한 값. ''지급 안 함''·누락·최소 기준 미만은 0 [F-MIL-05·06]';
COMMENT ON COLUMN station_target.ai_return_amount IS 'AI 산정 반납 지급액(P). 안전 범위를 적용한 값 [F-MIL-05·06]';
COMMENT ON COLUMN station_target.rule_id IS '안전 범위에 쓴 지급 기준 [F-MIL-05]';
COMMENT ON COLUMN station_target.target_type IS '대상 구분 [F-MIL-04·05·06]';
COMMENT ON COLUMN station_target.expected_rent IS '대여 예상 지급량(P). 대상이 아니면 0 [F-MIL-04·05]';
COMMENT ON COLUMN station_target.expected_return IS '반납 예상 지급량(P). 대상이 아니면 0 [F-MIL-04·05]';
COMMENT ON COLUMN station_target.decide_cause IS '이 판정을 만든 계기 [F-MIL-05]';
COMMENT ON COLUMN station_target.cause_no IS '계기의 번호. 예산 계기는 exhaust_seq, 지자체 상태 계기는 적용 번호, 그 밖은 0 [F-MIL-05]';
COMMENT ON COLUMN station_target.decided_at IS '판정 시각. 운영 중지·종료는 실제 적용 시각 [F-MIL-04·05·06]';
COMMENT ON COLUMN station_target.created_at IS '생성 시각';
COMMENT ON COLUMN station_target.updated_at IS '최종 변경 시각';

-- 3.10  지자체 상태의 사본
CREATE TABLE tenant_snapshot (
    tenant_id                           varchar(3) NOT NULL,
    current_status                      varchar(16),
    is_earn_allowed                     boolean,
    applied_no                          bigint,
    applied_at                          timestamptz,
    latest_change_no                    bigint,
    reservation_no                      bigint,
    scheduled_status                    varchar(16),
    is_scheduled_earn_allowed           boolean,
    scheduled_at                        timestamptz,
    verified_applied_no                 bigint,
    is_history_gap                      boolean DEFAULT false NOT NULL,
    checked_at                          timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_tenant_snapshot PRIMARY KEY (tenant_id)
);
COMMENT ON TABLE tenant_snapshot IS '지자체 상태의 사본';
COMMENT ON COLUMN tenant_snapshot.tenant_id IS '지자체 번호 [F-MIL-02·05·10·12]';
COMMENT ON COLUMN tenant_snapshot.current_status IS '적용 확정된 현재 상태. 예정만 먼저 받은 지자체는 NULL이고 사본에 없는 지자체로 봄 [F-MIL-02·05·10·12]';
COMMENT ON COLUMN tenant_snapshot.is_earn_allowed IS '현재 상태의 판정값. tenant의 ''대여 시작 가능''을 받아 적립 대상 판정에 씀(안, 7장) [F-MIL-05·10]';
COMMENT ON COLUMN tenant_snapshot.applied_no IS '현재 적용 번호 [F-MIL-05·12]';
COMMENT ON COLUMN tenant_snapshot.applied_at IS '현재 상태의 실제 적용 시각 [F-MIL-05]';
COMMENT ON COLUMN tenant_snapshot.latest_change_no IS '예정 등록·교체·취소를 포함한 최신 변경 번호 [F-MIL-05]';
COMMENT ON COLUMN tenant_snapshot.reservation_no IS '남은 예정의 예약 번호 [F-MIL-05]';
COMMENT ON COLUMN tenant_snapshot.scheduled_status IS '예정 상태 [F-MIL-05]';
COMMENT ON COLUMN tenant_snapshot.is_scheduled_earn_allowed IS '예정 상태의 판정값. 저장만 하고 판정에 쓰지 않음(D-MIL-10) [F-MIL-05]';
COMMENT ON COLUMN tenant_snapshot.scheduled_at IS '예정의 적용 시각 [F-MIL-05]';
COMMENT ON COLUMN tenant_snapshot.verified_applied_no IS '처음부터 끊기지 않고 확인한 마지막 적용 번호. 이력을 한 번도 맞추지 못했으면 NULL [F-MIL-05·06·12]';
COMMENT ON COLUMN tenant_snapshot.is_history_gap IS '적용 이력에 빠진 구간이 있어 복구를 기다리는지 [F-MIL-05·06·12]';
COMMENT ON COLUMN tenant_snapshot.checked_at IS '하루 한 번 대조로 tenant와 마지막에 맞춘 시각 [F-MIL-05·12]';
COMMENT ON COLUMN tenant_snapshot.created_at IS '생성 시각';
COMMENT ON COLUMN tenant_snapshot.updated_at IS '최종 변경 시각';

-- 3.11  지자체의 실제 상태 전이 한 번
CREATE TABLE tenant_status_history (
    tenant_id                           varchar(3) NOT NULL,
    applied_no                          bigint NOT NULL,
    previous_applied_no                 bigint,
    status                              varchar(16) NOT NULL,
    is_earn_allowed                     boolean NOT NULL,
    applied_at                          timestamptz NOT NULL,
    source                              varchar(10) NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_tenant_status_history PRIMARY KEY (tenant_id, applied_no)
);
COMMENT ON TABLE tenant_status_history IS '지자체의 실제 상태 전이 한 번';
COMMENT ON COLUMN tenant_status_history.tenant_id IS '지자체 번호 [F-MIL-05·06·12]';
COMMENT ON COLUMN tenant_status_history.applied_no IS '적용 번호 [F-MIL-05·06·12]';
COMMENT ON COLUMN tenant_status_history.previous_applied_no IS '직전 적용 번호. 등록 때의 첫 전이는 NULL [F-MIL-05·12]';
COMMENT ON COLUMN tenant_status_history.status IS '그때 적용된 상태 [F-MIL-05·06·12]';
COMMENT ON COLUMN tenant_status_history.is_earn_allowed IS '그 상태의 판정값 [F-MIL-06·12]';
COMMENT ON COLUMN tenant_status_history.applied_at IS '실제 적용 시각. 이 시각부터 다음 전이 직전까지가 이 상태 [F-MIL-05·06·12]';
COMMENT ON COLUMN tenant_status_history.source IS '어디서 받았는지 [F-MIL-05·12]';
COMMENT ON COLUMN tenant_status_history.created_at IS '생성 시각';
COMMENT ON COLUMN tenant_status_history.updated_at IS '최종 변경 시각';

-- 3.12  대여 하나의 대여 종료를 받아 판정한 기록. 적립 대기 포함
CREATE TABLE rental_earn (
    rental_id                           varchar(40) NOT NULL,
    tenant_id                           varchar(3) NOT NULL,
    user_id                             varchar(40),
    status                              varchar(10) NOT NULL,
    is_waiting_budget                   boolean DEFAULT false NOT NULL,
    is_waiting_history                  boolean DEFAULT false NOT NULL,
    received_at                         timestamptz NOT NULL,
    source                              varchar(10) NOT NULL,
    first_received_at                   timestamptz,
    first_record_date                   date,
    first_end_reason                    varchar(30),
    correction_received_at              timestamptz,
    correction_record_date              date,
    is_correction_applied               boolean DEFAULT false NOT NULL,
    end_reason                          varchar(30) NOT NULL,
    is_late_return                      boolean NOT NULL,
    ride_started_at                     timestamptz NOT NULL,
    rent_station_id                     varchar(40) NOT NULL,
    returned_at                         timestamptz,
    return_station_id                   varchar(40),
    due_at                              timestamptz,
    skip_reason                         varchar(20),
    rent_applied_no                     bigint,
    rent_target_seq                     bigint,
    rent_ai_amount                      integer,
    rent_paid                           integer,
    rent_zero_reason                    varchar(20),
    return_applied_no                   bigint,
    return_target_seq                   bigint,
    return_ai_amount                    integer,
    return_paid                         integer,
    return_zero_reason                  varchar(20),
    potential_amount                    integer,
    potential_month                     date,
    is_notified                         boolean DEFAULT false NOT NULL,
    processed_at                        timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_rental_earn PRIMARY KEY (rental_id)
);
COMMENT ON TABLE rental_earn IS '대여 하나의 대여 종료를 받아 판정한 기록. 적립 대기 포함';
COMMENT ON COLUMN rental_earn.rental_id IS '대여 번호. rental이 발급 [F-MIL-03·04·06·12]';
COMMENT ON COLUMN rental_earn.tenant_id IS '지자체 번호 [F-MIL-06·12]';
COMMENT ON COLUMN rental_earn.user_id IS '회원 번호. 적립 대조에서 비어서 온 대여(탈퇴 확정)만 NULL(D-MIL-50) [F-MIL-04·06·12]';
COMMENT ON COLUMN rental_earn.status IS '처리 상태 [F-MIL-06·10·12]';
COMMENT ON COLUMN rental_earn.is_waiting_budget IS '그달 배정이 저장되기를 기다리는지(E3) [F-MIL-06·10]';
COMMENT ON COLUMN rental_earn.is_waiting_history IS '지자체 적용 이력의 복구를 기다리는지(E4) [F-MIL-06·12]';
COMMENT ON COLUMN rental_earn.received_at IS '처음 받은 시각. 적립 대기를 받은 순서대로 처리하는 기준 [F-MIL-06·10]';
COMMENT ON COLUMN rental_earn.source IS '처음 어디서 받았는지 [F-MIL-06·12]';
COMMENT ON COLUMN rental_earn.first_received_at IS '최초 종료를 받은 시각. 정정이 먼저 온 대여는 NULL [F-MIL-06·12]';
COMMENT ON COLUMN rental_earn.first_record_date IS '종료 기록 날짜. EV-RNT-03의 발생 시각 기준 KST 날짜. 대조로 채운 건은 rental에 물은 날짜 [F-MIL-12]';
COMMENT ON COLUMN rental_earn.first_end_reason IS '최초 종료 사유. rental이 준 코드 그대로 [F-MIL-06·12]';
COMMENT ON COLUMN rental_earn.correction_received_at IS '''정정'' 표시가 붙은 재전송을 받은 시각 [F-MIL-06·12]';
COMMENT ON COLUMN rental_earn.correction_record_date IS '정정 재전송 기록 날짜(KST) [F-MIL-12]';
COMMENT ON COLUMN rental_earn.is_correction_applied IS '정정 값으로 판정했는지. 한 번만 참이 됨 [F-MIL-06·12]';
COMMENT ON COLUMN rental_earn.end_reason IS '판정에 쓰는 종료 사유. 정정을 반영하면 정정 값 [F-MIL-06]';
COMMENT ON COLUMN rental_earn.is_late_return IS '늦은 반납 표시 [F-MIL-06]';
COMMENT ON COLUMN rental_earn.ride_started_at IS '대여 시작 시각 [F-MIL-06·12]';
COMMENT ON COLUMN rental_earn.rent_station_id IS '대여 대여소 [F-MIL-04·06]';
COMMENT ON COLUMN rental_earn.returned_at IS '반납 확정 시각. 반납이 아닌 종료는 NULL [F-MIL-06·12]';
COMMENT ON COLUMN rental_earn.return_station_id IS '반납 대여소 [F-MIL-04·06]';
COMMENT ON COLUMN rental_earn.due_at IS '반납 예정 시각. 받은 값 [F-MIL-06]';
COMMENT ON COLUMN rental_earn.skip_reason IS '대여 전체가 적립 자격이 없는 사유. 자격이 있으면 NULL [F-MIL-06·12]';
COMMENT ON COLUMN rental_earn.rent_applied_no IS '대여 시작 시점의 지자체 적용 번호 [F-MIL-06·12]';
COMMENT ON COLUMN rental_earn.rent_target_seq IS '대여 건의 판정 근거(station_target.target_seq). 이력이 없었으면 NULL [F-MIL-06·12]';
COMMENT ON COLUMN rental_earn.rent_ai_amount IS '대여 건의 AI 산정 지급액(P) [F-MIL-06·12]';
COMMENT ON COLUMN rental_earn.rent_paid IS '대여 건의 실제 지급액(P). 보완을 포함 [F-MIL-04·06·12]';
COMMENT ON COLUMN rental_earn.rent_zero_reason IS '대여 건이 0P인 사유 [F-MIL-06·12]';
COMMENT ON COLUMN rental_earn.return_applied_no IS '반납 확정 시점의 지자체 적용 번호 [F-MIL-06·12]';
COMMENT ON COLUMN rental_earn.return_target_seq IS '반납 건의 판정 근거 [F-MIL-06·12]';
COMMENT ON COLUMN rental_earn.return_ai_amount IS '반납 건의 AI 산정 지급액(P) [F-MIL-06·12]';
COMMENT ON COLUMN rental_earn.return_paid IS '반납 건의 실제 지급액(P). 보완을 포함 [F-MIL-04·06·12]';
COMMENT ON COLUMN rental_earn.return_zero_reason IS '반납 건이 0P인 사유 [F-MIL-06·12]';
COMMENT ON COLUMN rental_earn.potential_amount IS '잠재 지급액에 더한 금액(P). 아직 더하지 않았으면 NULL [F-MIL-06·10]';
COMMENT ON COLUMN rental_earn.potential_month IS '잠재 지급액을 더한 달 [F-MIL-06·10]';
COMMENT ON COLUMN rental_earn.is_notified IS '적립 알림(EV-MIL-02)을 요청했는지. 대여 번호별 한 번 [F-MIL-06·12]';
COMMENT ON COLUMN rental_earn.processed_at IS '판정을 끝낸 시각 [F-MIL-06·12]';
COMMENT ON COLUMN rental_earn.created_at IS '생성 시각';
COMMENT ON COLUMN rental_earn.updated_at IS '최종 변경 시각';

-- 3.13  적용 이력 복구 뒤 다시 판정해 차이가 난 한쪽의 결과
CREATE TABLE earn_recheck (
    tenant_id                           varchar(3) NOT NULL,
    rental_id                           varchar(40) NOT NULL,
    earn_side                           varchar(8) NOT NULL,
    applied_no                          bigint NOT NULL,
    result                              varchar(12) NOT NULL,
    paid_before                         integer NOT NULL,
    rejudged_amount                     integer NOT NULL,
    supplement_amount                   integer NOT NULL,
    entry_id                            varchar(40),
    anomaly_reason                      varchar(20),
    checked_at                          timestamptz NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_earn_recheck PRIMARY KEY (tenant_id, rental_id, earn_side, applied_no)
);
COMMENT ON TABLE earn_recheck IS '적용 이력 복구 뒤 다시 판정해 차이가 난 한쪽의 결과';
COMMENT ON COLUMN earn_recheck.tenant_id IS '지자체 번호 [F-MIL-12]';
COMMENT ON COLUMN earn_recheck.rental_id IS '대여 번호 [F-MIL-12]';
COMMENT ON COLUMN earn_recheck.earn_side IS '대여 건인지 반납 건인지 [F-MIL-12]';
COMMENT ON COLUMN earn_recheck.applied_no IS '그 시점에 실제로 적용돼 있던 적용 번호 [F-MIL-12]';
COMMENT ON COLUMN earn_recheck.result IS '대조 결과 [F-MIL-12]';
COMMENT ON COLUMN earn_recheck.paid_before IS '기지급액(P) [F-MIL-12]';
COMMENT ON COLUMN earn_recheck.rejudged_amount IS '재판정액(P). 복구된 운영 상태로 다시 구한 지급액 [F-MIL-12]';
COMMENT ON COLUMN earn_recheck.supplement_amount IS '보완액(P). 한도와 예산을 적용한 뒤 실제로 더 준 금액 [F-MIL-06·12]';
COMMENT ON COLUMN earn_recheck.entry_id IS '보완 적립의 마일리지 내역 번호 [F-MIL-12]';
COMMENT ON COLUMN earn_recheck.anomaly_reason IS '과다 지급의 이상 사유 [F-MIL-12]';
COMMENT ON COLUMN earn_recheck.checked_at IS '대조한 시각 [F-MIL-12]';
COMMENT ON COLUMN earn_recheck.created_at IS '생성 시각';
COMMENT ON COLUMN earn_recheck.updated_at IS '최종 변경 시각';

-- 3.14  지자체별 적립 대조의 진행과 마감 기록
CREATE TABLE earn_reconcile_tenant (
    tenant_id                           varchar(3) NOT NULL,
    status                              varchar(10) DEFAULT 'ACTIVE' NOT NULL,
    last_done_date                      date,
    close_date                          date,
    no_response_days                    integer DEFAULT 0 NOT NULL,
    last_no_response_date               date,
    closed_at                           timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_earn_reconcile_tenant PRIMARY KEY (tenant_id)
);
COMMENT ON TABLE earn_reconcile_tenant IS '지자체별 적립 대조의 진행과 마감 기록';
COMMENT ON COLUMN earn_reconcile_tenant.tenant_id IS '원 지자체 번호 [F-MIL-12]';
COMMENT ON COLUMN earn_reconcile_tenant.status IS '대조 대상인지 [F-MIL-12]';
COMMENT ON COLUMN earn_reconcile_tenant.last_done_date IS '끊기지 않고 대조를 끝낸 마지막 날짜 [F-MIL-12]';
COMMENT ON COLUMN earn_reconcile_tenant.close_date IS 'rental이 ''대조 마감'' 표시와 함께 준 마감 날짜 [F-MIL-12]';
COMMENT ON COLUMN earn_reconcile_tenant.no_response_days IS '연속으로 응답하지 않은 날 수. 응답하면 0 [F-MIL-12]';
COMMENT ON COLUMN earn_reconcile_tenant.last_no_response_date IS '무응답을 마지막으로 센 날짜. 하루에 한 번만 세는 기준 [F-MIL-12]';
COMMENT ON COLUMN earn_reconcile_tenant.closed_at IS '대조 대상에서 뺀 시각(완료 시각) [F-MIL-12]';
COMMENT ON COLUMN earn_reconcile_tenant.created_at IS '생성 시각';
COMMENT ON COLUMN earn_reconcile_tenant.updated_at IS '최종 변경 시각';

-- 3.15  지자체·날짜 하나의 적립 대조 결과
CREATE TABLE earn_reconcile_day (
    tenant_id                           varchar(3) NOT NULL,
    target_date                         date NOT NULL,
    status                              varchar(10) DEFAULT 'PENDING' NOT NULL,
    first_count                         integer,
    first_local_count                   integer,
    correction_count                    integer,
    correction_local_count              integer,
    filled_count                        integer DEFAULT 0 NOT NULL,
    is_history_checked                  boolean DEFAULT false NOT NULL,
    completed_at                        timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_earn_reconcile_day PRIMARY KEY (tenant_id, target_date)
);
COMMENT ON TABLE earn_reconcile_day IS '지자체·날짜 하나의 적립 대조 결과';
COMMENT ON COLUMN earn_reconcile_day.tenant_id IS '지자체 번호 [F-MIL-12]';
COMMENT ON COLUMN earn_reconcile_day.target_date IS '대조 일자(KST) [F-MIL-12]';
COMMENT ON COLUMN earn_reconcile_day.status IS '대조 상태 [F-MIL-12]';
COMMENT ON COLUMN earn_reconcile_day.first_count IS 'rental이 답한 최초 종료 건수 [F-MIL-12]';
COMMENT ON COLUMN earn_reconcile_day.first_local_count IS 'mileage가 받은 최초 종료 건수(0P·적립 대기 포함) [F-MIL-12]';
COMMENT ON COLUMN earn_reconcile_day.correction_count IS 'rental이 답한 정정 재전송 건수 [F-MIL-12]';
COMMENT ON COLUMN earn_reconcile_day.correction_local_count IS 'mileage가 받은 정정 재전송 건수 [F-MIL-12]';
COMMENT ON COLUMN earn_reconcile_day.filled_count IS '대조로 채운 건수 [F-MIL-12]';
COMMENT ON COLUMN earn_reconcile_day.is_history_checked IS '그날의 지자체 적용 이력까지 확인했는지 [F-MIL-12]';
COMMENT ON COLUMN earn_reconcile_day.completed_at IS '대조를 끝낸 시각 [F-MIL-12]';
COMMENT ON COLUMN earn_reconcile_day.created_at IS '생성 시각';
COMMENT ON COLUMN earn_reconcile_day.updated_at IS '최종 변경 시각';

-- 3.16  이용자 한 명의 전국 통합 마일리지 잔액. 회원 단위 처리의 잠금 대상
CREATE TABLE mileage_account (
    user_id                             varchar(40) NOT NULL,
    earned_balance                      bigint DEFAULT 0 NOT NULL,
    migrated_balance                    bigint DEFAULT 0 NOT NULL,
    held_earned                         bigint DEFAULT 0 NOT NULL,
    held_migrated                       bigint DEFAULT 0 NOT NULL,
    is_withdrawn                        boolean DEFAULT false NOT NULL,
    withdrawn_at                        timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_mileage_account PRIMARY KEY (user_id)
);
COMMENT ON TABLE mileage_account IS '이용자 한 명의 전국 통합 마일리지 잔액. 회원 단위 처리의 잠금 대상';
COMMENT ON COLUMN mileage_account.user_id IS '회원 번호. account가 발급 [F-MIL-03·06·07·08·09·13]';
COMMENT ON COLUMN mileage_account.earned_balance IS '적립 잔액(P). 결제 보류 중인 적립분을 포함 [F-MIL-03·06·07·09]';
COMMENT ON COLUMN mileage_account.migrated_balance IS '이관 가용 잔액(P). 결제 보류 중인 이관분을 포함 [F-MIL-03·07·09·13]';
COMMENT ON COLUMN mileage_account.held_earned IS '결제 보류액 가운데 적립분(P) [F-MIL-03·07·08·09]';
COMMENT ON COLUMN mileage_account.held_migrated IS '결제 보류액 가운데 이관분(P) [F-MIL-03·07·08·09·13]';
COMMENT ON COLUMN mileage_account.is_withdrawn IS '탈퇴 확정을 반영했는지 [F-MIL-06·07·09·13]';
COMMENT ON COLUMN mileage_account.withdrawn_at IS '탈퇴 확정 시각. EV-ACC-04의 값 [F-MIL-09]';
COMMENT ON COLUMN mileage_account.created_at IS '생성 시각';
COMMENT ON COLUMN mileage_account.updated_at IS '최종 변경 시각';

-- 3.17  마일리지 변동 한 건
CREATE TABLE mileage_ledger (
    entry_id                            varchar(40) NOT NULL,
    user_id                             varchar(40) NOT NULL,
    entry_type                          varchar(16) NOT NULL,
    tenant_id                           varchar(3),
    amount                              bigint NOT NULL,
    earned_delta                        bigint NOT NULL,
    migrated_delta                      bigint NOT NULL,
    occurred_at                         timestamptz NOT NULL,
    rental_id                           varchar(40),
    earn_side                           varchar(8),
    station_id                          varchar(40),
    limit_date                          date,
    recheck_applied_no                  bigint,
    payment_id                          varchar(40),
    refund_reason_id                    varchar(80),
    refund_completed_at                 timestamptz,
    migration_id                        varchar(40),
    adjustment_id                       varchar(40),
    expire_cause                        varchar(12),
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_mileage_ledger PRIMARY KEY (entry_id)
);
COMMENT ON TABLE mileage_ledger IS '마일리지 변동 한 건';
COMMENT ON COLUMN mileage_ledger.entry_id IS '내역 번호. mileage가 발급 [F-MIL-03·06·07·09·13]';
COMMENT ON COLUMN mileage_ledger.user_id IS '회원 번호 [F-MIL-03·04·06·07·09·13]';
COMMENT ON COLUMN mileage_ledger.entry_type IS '구분 [F-MIL-03·04·06·07·09·13]';
COMMENT ON COLUMN mileage_ledger.tenant_id IS '지자체 번호. 적립은 대여 지자체, 사용·환불은 결제 지자체, 이관은 옮겨 온 지자체. 탈퇴 소멸은 NULL [F-MIL-02·03·04·06·07·13]';
COMMENT ON COLUMN mileage_ledger.amount IS '변동 포인트(P). 더하면 양수, 빼면 음수 [F-MIL-03·04·06·07·09·13]';
COMMENT ON COLUMN mileage_ledger.earned_delta IS '그 가운데 적립분(P) [F-MIL-06·07·09]';
COMMENT ON COLUMN mileage_ledger.migrated_delta IS '그 가운데 이관분(P) [F-MIL-07·09·13]';
COMMENT ON COLUMN mileage_ledger.occurred_at IS '발생 시각 [F-MIL-03·04·06·07·09·13]';
COMMENT ON COLUMN mileage_ledger.rental_id IS '대여 번호. 적립에만 [F-MIL-03·04·06]';
COMMENT ON COLUMN mileage_ledger.earn_side IS '대여 건인지 반납 건인지. 적립에만 [F-MIL-04·06]';
COMMENT ON COLUMN mileage_ledger.station_id IS '대여소. 적립에만 [F-MIL-03·04·06]';
COMMENT ON COLUMN mileage_ledger.limit_date IS '1인 한도를 세는 날짜. 반납 확정 시각의 KST 날짜 [F-MIL-03·06]';
COMMENT ON COLUMN mileage_ledger.recheck_applied_no IS '보완 적립이면 대조 결과의 적용 번호 [F-MIL-12]';
COMMENT ON COLUMN mileage_ledger.payment_id IS '결제 번호. 사용, 환불 복구, 결제와 얽힌 소멸에 [F-MIL-03·07·11]';
COMMENT ON COLUMN mileage_ledger.refund_reason_id IS '환불 사유 번호. payment가 EV-PAY-02에 담은 값 [F-MIL-07·11]';
COMMENT ON COLUMN mileage_ledger.refund_completed_at IS '환불 완료 시각 [F-MIL-07·11]';
COMMENT ON COLUMN mileage_ledger.migration_id IS '이관 내역 번호. 이관과 이관 정정에 [F-MIL-03·13]';
COMMENT ON COLUMN mileage_ledger.adjustment_id IS '정정 번호. 이관 정정에 [F-MIL-03·13]';
COMMENT ON COLUMN mileage_ledger.expire_cause IS '소멸의 원인. 소멸에만 [F-MIL-07·09]';
COMMENT ON COLUMN mileage_ledger.created_at IS '생성 시각';
COMMENT ON COLUMN mileage_ledger.updated_at IS '최종 변경 시각';

-- 3.18  결제 하나의 마일리지 진행과 종결 표시
CREATE TABLE payment_mileage (
    payment_id                          varchar(40) NOT NULL,
    user_id                             varchar(40) NOT NULL,
    tenant_id                           varchar(3) NOT NULL,
    latest_seq                          bigint NOT NULL,
    is_closed                           boolean DEFAULT false NOT NULL,
    pay_result                          varchar(10),
    final_seq                           bigint,
    closed_by                           varchar(10),
    closed_at                           timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_payment_mileage PRIMARY KEY (payment_id)
);
COMMENT ON TABLE payment_mileage IS '결제 하나의 마일리지 진행과 종결 표시';
COMMENT ON COLUMN payment_mileage.payment_id IS '결제 번호. payment가 발급 [F-MIL-07·08]';
COMMENT ON COLUMN payment_mileage.user_id IS '회원 번호 [F-MIL-07·08]';
COMMENT ON COLUMN payment_mileage.tenant_id IS '결제 지자체 번호 [F-MIL-07·08]';
COMMENT ON COLUMN payment_mileage.latest_seq IS '반영한 가장 큰 요청 차수 [F-MIL-07]';
COMMENT ON COLUMN payment_mileage.is_closed IS '결제가 끝났는지. 참이면 어떤 차수의 보류도 받지 않음(해제 기록) [F-MIL-07·08]';
COMMENT ON COLUMN payment_mileage.pay_result IS '결제 결과 [F-MIL-07·08]';
COMMENT ON COLUMN payment_mileage.final_seq IS '결제 성공에 담긴 마일리지 마지막 차수 [F-MIL-07·08]';
COMMENT ON COLUMN payment_mileage.closed_by IS '무엇으로 끝났는지 [F-MIL-07·08]';
COMMENT ON COLUMN payment_mileage.closed_at IS '끝난 것을 반영한 시각 [F-MIL-07·08]';
COMMENT ON COLUMN payment_mileage.created_at IS '생성 시각';
COMMENT ON COLUMN payment_mileage.updated_at IS '최종 변경 시각';

-- 3.19  결제의 요청 차수 하나에 대한 보류와 그 결과
CREATE TABLE payment_hold (
    payment_id                          varchar(40) NOT NULL,
    request_seq                         bigint NOT NULL,
    user_id                             varchar(40) NOT NULL,
    tenant_id                           varchar(3) NOT NULL,
    amount                              integer NOT NULL,
    migrated_amount                     integer NOT NULL,
    earned_amount                       integer NOT NULL,
    status                              varchar(10) NOT NULL,
    reject_reason                       varchar(16),
    close_cause                         varchar(20),
    held_at                             timestamptz,
    closed_at                           timestamptz,
    check_count                         integer DEFAULT 0 NOT NULL,
    next_check_at                       timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_payment_hold PRIMARY KEY (payment_id, request_seq)
);
COMMENT ON TABLE payment_hold IS '결제의 요청 차수 하나에 대한 보류와 그 결과';
COMMENT ON COLUMN payment_hold.payment_id IS '결제 번호 [F-MIL-07·08]';
COMMENT ON COLUMN payment_hold.request_seq IS '요청 차수. payment가 올림 [F-MIL-07]';
COMMENT ON COLUMN payment_hold.user_id IS '회원 번호 [F-MIL-07·08·09]';
COMMENT ON COLUMN payment_hold.tenant_id IS '결제 지자체 번호. 대사를 지자체별로 번갈아 고르는 기준 [F-MIL-07·08]';
COMMENT ON COLUMN payment_hold.amount IS '요청한 마일리지 금액(P) [F-MIL-07·08]';
COMMENT ON COLUMN payment_hold.migrated_amount IS '이관분 보류액(P). 이관 가용 잔액에서 먼저 [F-MIL-07·08]';
COMMENT ON COLUMN payment_hold.earned_amount IS '적립분 보류액(P). 부족분 [F-MIL-07·08]';
COMMENT ON COLUMN payment_hold.status IS '보류 상태 [F-MIL-07·08]';
COMMENT ON COLUMN payment_hold.reject_reason IS '보류를 거절한 사유 [F-MIL-07]';
COMMENT ON COLUMN payment_hold.close_cause IS '확정하거나 푼 원인 [F-MIL-07·08]';
COMMENT ON COLUMN payment_hold.held_at IS '보류 시각 [F-MIL-07·08]';
COMMENT ON COLUMN payment_hold.closed_at IS '확정하거나 푼 시각 [F-MIL-07·08]';
COMMENT ON COLUMN payment_hold.check_count IS 'payment에 물어 확인한 횟수 [F-MIL-08]';
COMMENT ON COLUMN payment_hold.next_check_at IS '다음 확인 시각. 보류 중일 때만. 처음은 보류 시각 + 5분 [F-MIL-08]';
COMMENT ON COLUMN payment_hold.created_at IS '생성 시각';
COMMENT ON COLUMN payment_hold.updated_at IS '최종 변경 시각';

-- 3.20  지자체·날짜 하나의 환불 복구 대조 결과
CREATE TABLE refund_reconcile (
    tenant_id                           varchar(3) NOT NULL,
    target_date                         date NOT NULL,
    status                              varchar(10) DEFAULT 'PENDING' NOT NULL,
    payment_count                       integer,
    payment_sum                         bigint,
    local_count                         integer,
    local_sum                           bigint,
    filled_count                        integer DEFAULT 0 NOT NULL,
    retry_at                            timestamptz,
    delay_alerted_at                    timestamptz,
    alerted_at                          timestamptz,
    completed_at                        timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_refund_reconcile PRIMARY KEY (tenant_id, target_date)
);
COMMENT ON TABLE refund_reconcile IS '지자체·날짜 하나의 환불 복구 대조 결과';
COMMENT ON COLUMN refund_reconcile.tenant_id IS '결제 지자체 번호 [F-MIL-11]';
COMMENT ON COLUMN refund_reconcile.target_date IS '환불 완료 날짜(KST) [F-MIL-11]';
COMMENT ON COLUMN refund_reconcile.status IS '대조 상태 [F-MIL-11]';
COMMENT ON COLUMN refund_reconcile.payment_count IS 'payment가 답한 환불 건수(마일리지 복구액 1P 이상) [F-MIL-11]';
COMMENT ON COLUMN refund_reconcile.payment_sum IS 'payment가 답한 마일리지 복구액 합계(P) [F-MIL-11]';
COMMENT ON COLUMN refund_reconcile.local_count IS 'mileage의 환불 복구 건수(소멸로 남긴 것 포함) [F-MIL-11]';
COMMENT ON COLUMN refund_reconcile.local_sum IS 'mileage의 복구액 합계(P) [F-MIL-11]';
COMMENT ON COLUMN refund_reconcile.filled_count IS '대조로 채운 건수 [F-MIL-11]';
COMMENT ON COLUMN refund_reconcile.retry_at IS 'payment가 응답하지 않아 다시 물을 시각 [F-MIL-11]';
COMMENT ON COLUMN refund_reconcile.delay_alerted_at IS '대조가 1시간 넘게 끝나지 않아 지연 운영 경보를 요청한 시각 [F-MIL-11]';
COMMENT ON COLUMN refund_reconcile.alerted_at IS '풀리지 않는 차이로 운영 경보를 요청한 시각 [F-MIL-11]';
COMMENT ON COLUMN refund_reconcile.completed_at IS '대조를 끝낸 시각 [F-MIL-11]';
COMMENT ON COLUMN refund_reconcile.created_at IS '생성 시각';
COMMENT ON COLUMN refund_reconcile.updated_at IS '최종 변경 시각';

-- 3.21  기존 서비스의 지갑 하나를 옮겨 온 기록. 최초 결과를 그대로 보관
CREATE TABLE migration (
    migration_id                        varchar(40) NOT NULL,
    first_request_id                    varchar(40) NOT NULL,
    user_id                             varchar(40) NOT NULL,
    account_request_id                  varchar(40) NOT NULL,
    tenant_id                           varchar(3) NOT NULL,
    legacy_org_id                       varchar(40) NOT NULL,
    source_system_id                    varchar(40) NOT NULL,
    wallet_id                           varchar(80) NOT NULL,
    wallet_seq                          varchar(40) DEFAULT '' NOT NULL,
    wallet_unit                         varchar(40) NOT NULL,
    source_record_id                    varchar(80) NOT NULL,
    migration_ref                       varchar(40) NOT NULL,
    closure_ref                         varchar(40) NOT NULL,
    closure_confirmed_at                timestamptz NOT NULL,
    source_version                      varchar(40) NOT NULL,
    version_no                          bigint NOT NULL,
    content_hash                        varchar(64) NOT NULL,
    source_amount                       numeric(18,4) NOT NULL,
    original_expiry                     varchar(200),
    conversion_rule                     varchar(20) NOT NULL,
    initial_points                      integer NOT NULL,
    current_points                      integer NOT NULL,
    applied_version                     bigint NOT NULL,
    received_version                    bigint NOT NULL,
    status                              varchar(10) DEFAULT 'AVAILABLE' NOT NULL,
    stored_at                           timestamptz NOT NULL,
    available_before                    bigint NOT NULL,
    available_after                     bigint NOT NULL,
    held_at_store                       bigint NOT NULL,
    adjusted_at                         timestamptz,
    expired_amount                      bigint DEFAULT 0 NOT NULL,
    expired_at                          timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_migration PRIMARY KEY (migration_id)
);
COMMENT ON TABLE migration IS '기존 서비스의 지갑 하나를 옮겨 온 기록. 최초 결과를 그대로 보관';
COMMENT ON COLUMN migration.migration_id IS '이관 내역 번호(저장 번호). mileage가 발급 [F-MIL-03·09·13]';
COMMENT ON COLUMN migration.first_request_id IS '처음 저장한 반영 요청 번호 [F-MIL-13]';
COMMENT ON COLUMN migration.user_id IS '모두타 회원 번호. 처음 연결한 값을 유지 [F-MIL-09·13]';
COMMENT ON COLUMN migration.account_request_id IS '계정 요청 번호. integration이 준 값 [F-MIL-13]';
COMMENT ON COLUMN migration.tenant_id IS '옮겨 온 지자체 번호. 중복 판단에는 쓰지 않음 [F-MIL-02·03·13]';
COMMENT ON COLUMN migration.legacy_org_id IS '기존 기관 식별값(legacyOrgId) [F-MIL-13]';
COMMENT ON COLUMN migration.source_system_id IS '기존 서비스명. 원천 시스템 식별값(sourceSystemId) [F-MIL-13]';
COMMENT ON COLUMN migration.wallet_id IS '기존 지갑 번호. 기존 시스템의 값 [F-MIL-13]';
COMMENT ON COLUMN migration.wallet_seq IS '발급 차수. 없으면 빈 문자열. ''없음''끼리 같은 지갑으로 보려고 NULL을 쓰지 않음 [F-MIL-13]';
COMMENT ON COLUMN migration.wallet_unit IS '단위. 환산 기준표에 등록된 값(D-MIL-46) [F-MIL-13]';
COMMENT ON COLUMN migration.source_record_id IS '기존 서비스 포인트 기록 번호 [F-MIL-13]';
COMMENT ON COLUMN migration.migration_ref IS '이관 번호. integration의 이관 작업 번호 [F-MIL-13]';
COMMENT ON COLUMN migration.closure_ref IS '종료 확인 번호 [F-MIL-13]';
COMMENT ON COLUMN migration.closure_confirmed_at IS '종료 확인 시각 [F-MIL-13]';
COMMENT ON COLUMN migration.source_version IS '최초 확정본의 판. 받은 문자열 그대로 [F-MIL-13]';
COMMENT ON COLUMN migration.version_no IS '최초 확정본 버전. 앞뒤를 비교하는 정수(안, 7장) [F-MIL-13]';
COMMENT ON COLUMN migration.content_hash IS '받은 내용의 SHA-256. 같은 번호나 같은 지갑으로 다시 왔을 때 내용이 같은지 비교 [F-MIL-13]';
COMMENT ON COLUMN migration.source_amount IS '원금. 기존 서비스의 종료 확정 잔액 [F-MIL-13]';
COMMENT ON COLUMN migration.original_expiry IS '원래 소멸 조건. 참고용으로만 보관 [F-MIL-13]';
COMMENT ON COLUMN migration.conversion_rule IS '적용한 환산·반올림·소멸 기준의 버전 [F-MIL-13]';
COMMENT ON COLUMN migration.initial_points IS '최초 환산 P [F-MIL-13]';
COMMENT ON COLUMN migration.current_points IS '정정을 반영한 지금의 환산 P [F-MIL-13]';
COMMENT ON COLUMN migration.applied_version IS '현재 반영 확정본 버전 [F-MIL-13]';
COMMENT ON COLUMN migration.received_version IS '보류를 포함한 최신 접수 버전. 이보다 작거나 같은 새 정정은 거절 [F-MIL-13]';
COMMENT ON COLUMN migration.status IS '이관 상태 [F-MIL-09·13]';
COMMENT ON COLUMN migration.stored_at IS '최초 저장 시각 [F-MIL-13]';
COMMENT ON COLUMN migration.available_before IS '최초 저장 직전의 사용 가능 잔액(P) [F-MIL-13]';
COMMENT ON COLUMN migration.available_after IS '최초 저장 직후의 사용 가능 잔액(P) [F-MIL-13]';
COMMENT ON COLUMN migration.held_at_store IS '최초 저장 당시의 결제 보류액(P) [F-MIL-13]';
COMMENT ON COLUMN migration.adjusted_at IS '마지막 정정 반영 시각 [F-MIL-13]';
COMMENT ON COLUMN migration.expired_amount IS '이 기록 몫으로 소멸한 이관분(P). 그 회원의 가용 반영 이관 기록들의 현재 환산 P 비율로 나누고 1P 미만은 가장 최근에 저장한 기록에 붙임(D-MIL-43) [F-MIL-09]';
COMMENT ON COLUMN migration.expired_at IS '탈퇴 소멸로 바뀐 시각 [F-MIL-09]';
COMMENT ON COLUMN migration.created_at IS '생성 시각';
COMMENT ON COLUMN migration.updated_at IS '최종 변경 시각';

-- 3.22  이관 저장 요청 번호 하나와 그 결과
CREATE TABLE migration_request (
    request_id                          varchar(40) NOT NULL,
    tenant_id                           varchar(3) NOT NULL,
    user_id                             varchar(40) NOT NULL,
    content_hash                        varchar(64) NOT NULL,
    outcome                             varchar(10) NOT NULL,
    migration_id                        varchar(40),
    reject_reason                       varchar(20),
    decided_at                          timestamptz NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_migration_request PRIMARY KEY (request_id)
);
COMMENT ON TABLE migration_request IS '이관 저장 요청 번호 하나와 그 결과';
COMMENT ON COLUMN migration_request.request_id IS '반영 요청 번호. integration이 발급 [F-MIL-13]';
COMMENT ON COLUMN migration_request.tenant_id IS '요청에 담긴 원 지자체 번호. 저장 결과 조회의 확인 기준 [F-MIL-13]';
COMMENT ON COLUMN migration_request.user_id IS '요청에 담긴 회원 번호 [F-MIL-13]';
COMMENT ON COLUMN migration_request.content_hash IS '받은 내용의 SHA-256 [F-MIL-13]';
COMMENT ON COLUMN migration_request.outcome IS '요청을 어떻게 끝냈는지 [F-MIL-13]';
COMMENT ON COLUMN migration_request.migration_id IS '저장했거나 연결한 이관 내역 번호 [F-MIL-13]';
COMMENT ON COLUMN migration_request.reject_reason IS '최종 거절 사유 [F-MIL-13]';
COMMENT ON COLUMN migration_request.decided_at IS '결과를 확정한 시각 [F-MIL-13]';
COMMENT ON COLUMN migration_request.created_at IS '생성 시각';
COMMENT ON COLUMN migration_request.updated_at IS '최종 변경 시각';

-- 3.23  이관 금액 정정 요청 번호 하나와 그 결과
CREATE TABLE migration_adjustment (
    request_id                          varchar(40) NOT NULL,
    adjustment_id                       varchar(40) NOT NULL,
    migration_id                        varchar(40) NOT NULL,
    user_id                             varchar(40) NOT NULL,
    tenant_id                           varchar(3) NOT NULL,
    version_no                          bigint NOT NULL,
    source_version                      varchar(40) NOT NULL,
    final_amount                        numeric(18,4) NOT NULL,
    wallet_unit                         varchar(40) NOT NULL,
    reason                              varchar(300),
    content_hash                        varchar(64) NOT NULL,
    outcome                             varchar(10) NOT NULL,
    reject_reason                       varchar(20),
    linked_request_id                   varchar(40),
    points_before                       integer,
    points_after                        integer,
    diff_points                         integer,
    available_before                    bigint,
    available_after                     bigint,
    migrated_available                  bigint,
    held_amount                         bigint,
    received_at                         timestamptz NOT NULL,
    review_count                        integer DEFAULT 0 NOT NULL,
    decided_at                          timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_migration_adjustment PRIMARY KEY (request_id)
);
COMMENT ON TABLE migration_adjustment IS '이관 금액 정정 요청 번호 하나와 그 결과';
COMMENT ON COLUMN migration_adjustment.request_id IS '정정 요청 번호. integration이 발급 [F-MIL-13]';
COMMENT ON COLUMN migration_adjustment.adjustment_id IS '정정 번호. mileage가 발급 [F-MIL-03·13]';
COMMENT ON COLUMN migration_adjustment.migration_id IS '이관 내역 번호 [F-MIL-13]';
COMMENT ON COLUMN migration_adjustment.user_id IS '회원 번호. 이관 기록의 소유자 [F-MIL-09·13]';
COMMENT ON COLUMN migration_adjustment.tenant_id IS '요청에 담긴 원 지자체 번호 [F-MIL-13]';
COMMENT ON COLUMN migration_adjustment.version_no IS '확정본 버전 [F-MIL-13]';
COMMENT ON COLUMN migration_adjustment.source_version IS '정정 자료의 판. 받은 문자열 그대로 [F-MIL-13]';
COMMENT ON COLUMN migration_adjustment.final_amount IS '원본의 정정 후 최종 잔액. 차액으로 받지 않음 [F-MIL-13]';
COMMENT ON COLUMN migration_adjustment.wallet_unit IS '단위. 환산 기준표에 등록된 값(D-MIL-46) [F-MIL-13]';
COMMENT ON COLUMN migration_adjustment.reason IS '정정 사유 [F-MIL-13]';
COMMENT ON COLUMN migration_adjustment.content_hash IS '받은 내용의 SHA-256 [F-MIL-13]';
COMMENT ON COLUMN migration_adjustment.outcome IS '정정 결과 [F-MIL-09·13]';
COMMENT ON COLUMN migration_adjustment.reject_reason IS '거절 사유 [F-MIL-09·13]';
COMMENT ON COLUMN migration_adjustment.linked_request_id IS '보류 중인 건과 버전·내용이 같아 연결한 정정 요청 번호 [F-MIL-13]';
COMMENT ON COLUMN migration_adjustment.points_before IS '정정 전 환산 P [F-MIL-13]';
COMMENT ON COLUMN migration_adjustment.points_after IS '정정 후 환산 P [F-MIL-13]';
COMMENT ON COLUMN migration_adjustment.diff_points IS '반영 차액(P). 반영했을 때만 [F-MIL-13]';
COMMENT ON COLUMN migration_adjustment.available_before IS '정정 당시 직전의 사용 가능 잔액(P) [F-MIL-13]';
COMMENT ON COLUMN migration_adjustment.available_after IS '정정 당시 직후의 사용 가능 잔액(P) [F-MIL-13]';
COMMENT ON COLUMN migration_adjustment.migrated_available IS '마지막 심사 때 차감할 수 있던 이관 가용 잔액(P). 결제 보류 중인 이관분 제외 [F-MIL-13]';
COMMENT ON COLUMN migration_adjustment.held_amount IS '마지막 심사 때의 결제 보류액(P) [F-MIL-13]';
COMMENT ON COLUMN migration_adjustment.received_at IS '처음 받은 시각 [F-MIL-13]';
COMMENT ON COLUMN migration_adjustment.review_count IS '잔액 부족 보류를 다시 심사한 횟수 [F-MIL-13]';
COMMENT ON COLUMN migration_adjustment.decided_at IS '반영이나 거절을 확정한 시각(최초 정정 시각) [F-MIL-09·13]';
COMMENT ON COLUMN migration_adjustment.created_at IS '생성 시각';
COMMENT ON COLUMN migration_adjustment.updated_at IS '최종 변경 시각';

-- 3.24  지자체별 이관 금액과 이관 소멸의 누계
CREATE TABLE migration_tenant_total (
    tenant_id                           varchar(3) NOT NULL,
    migrated_total                      bigint DEFAULT 0 NOT NULL,
    expired_total                       bigint DEFAULT 0 NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_migration_tenant_total PRIMARY KEY (tenant_id)
);
COMMENT ON TABLE migration_tenant_total IS '지자체별 이관 금액과 이관 소멸의 누계';
COMMENT ON COLUMN migration_tenant_total.tenant_id IS '옮겨 온 지자체 번호 [F-MIL-02·09·13]';
COMMENT ON COLUMN migration_tenant_total.migrated_total IS '이관 가용 누적액(P). 저장에서 더하고 정정 차액을 반영 [F-MIL-02·13]';
COMMENT ON COLUMN migration_tenant_total.expired_total IS '이관 소멸 총액(P). 회계연도 남은 예산에 더하지 않음 [F-MIL-02·07·09]';
COMMENT ON COLUMN migration_tenant_total.created_at IS '생성 시각';
COMMENT ON COLUMN migration_tenant_total.updated_at IS '최종 변경 시각';

-- 02  유일 제약과 검사 제약

-- payout_rule
ALTER TABLE payout_rule
    ADD CONSTRAINT uq_rule_seq UNIQUE (rule_seq);  -- 저장 순서가 겹치지 않음. 두 pod가 동시에 저장해도 순서가 하나로 정해짐
ALTER TABLE payout_rule
    ADD CONSTRAINT ck_rule_range CHECK (
        min_payout >= 1 AND max_payout >= min_payout AND max_payout <= ride_limit AND ride_limit <= daily_limit AND daily_limit <= monthly_limit
    );  -- 안전 범위와 한도의 대소 관계(F-MIL-01 E1)

-- annual_budget
ALTER TABLE annual_budget
    ADD CONSTRAINT ck_annual_amount CHECK (
        fiscal_year BETWEEN 2000 AND 2999 AND (total_budget IS NULL OR total_budget >= 0) AND expired_earned_total >= 0
    );  -- 금액이 음수가 되지 않음
ALTER TABLE annual_budget
    ADD CONSTRAINT ck_annual_registered CHECK (
        (total_budget IS NULL) = (registered_at IS NULL) AND (changed_at IS NULL OR registered_at IS NOT NULL)
    );  -- 총예산과 등록 시각은 함께 있음

-- budget_change
CREATE UNIQUE INDEX uq_bchg_auto ON budget_change (target_month, tenant_id)
    WHERE change_type = 'AUTO';  -- 같은 달·지자체의 자동 배정 기록은 한 건
ALTER TABLE budget_change
    ADD CONSTRAINT ck_bchg_scope CHECK (
        (scope = 'ANNUAL' AND target_month IS NULL AND tenant_id IS NULL AND change_type IN ('REGISTER','CHANGE') AND changed_by IS NOT NULL) OR (scope = 'MONTH' AND target_month IS NOT NULL AND EXTRACT(DAY FROM target_month) = 1 AND tenant_id IS NOT NULL AND tenant_id ~ '^[0-9]{3}$' AND change_type IN ('AUTO','ADJUST') AND (change_type = 'AUTO') = (changed_by IS NULL))
    );  -- 총예산 기록에는 달과 지자체가 없고, 월 예산 기록에는 둘 다 있음. 사람이 바꾼 것에는 계정 번호가 있음
ALTER TABLE budget_change
    ADD CONSTRAINT ck_bchg_amount CHECK (
        after_amount >= 0 AND (before_amount IS NULL OR before_amount >= 0) AND (change_type <> 'CHANGE' OR before_amount IS NOT NULL) AND (change_type NOT IN ('REGISTER','AUTO') OR before_amount IS NULL)
    );  -- 금액 범위. 변경에는 이전 금액이 있고 처음 넣은 것에는 없음

-- month_plan
ALTER TABLE month_plan
    ADD CONSTRAINT ck_plan_month CHECK (
        EXTRACT(DAY FROM target_month) = 1 AND fiscal_year = EXTRACT(YEAR FROM target_month)
    );  -- 대상 연월은 그달 1일이고 회계연도와 맞음
ALTER TABLE month_plan
    ADD CONSTRAINT ck_plan_status CHECK (
        (plan_status = 'NO_BUDGET' AND no_budget_at IS NOT NULL AND remaining_budget IS NULL AND remaining_months IS NULL AND national_limit IS NULL AND rule_id IS NULL AND planned_at IS NULL) OR (plan_status = 'PLANNED' AND remaining_budget IS NOT NULL AND remaining_budget >= 0 AND remaining_months IS NOT NULL AND remaining_months BETWEEN 1 AND 12 AND national_limit IS NOT NULL AND national_limit >= 0 AND national_limit <= remaining_budget AND rule_id IS NOT NULL AND planned_at IS NOT NULL)
    );  -- '총예산 없음'에는 계산값이 없고, 계획에는 모두 있음. 전국 한도는 남은 예산 안

-- month_plan_tenant
ALTER TABLE month_plan_tenant
    ADD CONSTRAINT ck_plant_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식
ALTER TABLE month_plan_tenant
    ADD CONSTRAINT ck_plant_amount CHECK (
        planned_amount >= 0 AND station_count >= 0 AND potential_basis >= 0 AND is_saved = (saved_at IS NOT NULL)
    );  -- 금액과 수량의 범위. 저장 표시와 저장 시각은 함께

-- tenant_month_budget
ALTER TABLE tenant_month_budget
    ADD CONSTRAINT ck_tbud_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식
ALTER TABLE tenant_month_budget
    ADD CONSTRAINT ck_tbud_month CHECK (
        EXTRACT(DAY FROM target_month) = 1
    );  -- 대상 연월은 그달 1일로 저장
ALTER TABLE tenant_month_budget
    ADD CONSTRAINT ck_tbud_amount CHECK (
        allocated >= 0 AND paid_total >= 0 AND paid_total <= allocated AND potential_total >= 0 AND exhaust_seq >= 0
    );  -- 지급 총액이 배정 예산을 넘지 않음. DB가 마지막으로 막는 곳
ALTER TABLE tenant_month_budget
    ADD CONSTRAINT ck_tbud_status CHECK (
        alloc_type IN ('AUTO','ADJUSTED') AND status IN ('NORMAL','EXHAUSTED') AND (status <> 'EXHAUSTED' OR (exhaust_seq > 0 AND exhausted_at IS NOT NULL))
    );  -- 허용된 값만 저장. 소진 중단에는 횟수와 시각이 있음

-- tenant_month_usage
ALTER TABLE tenant_month_usage
    ADD CONSTRAINT ck_tuse_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식
ALTER TABLE tenant_month_usage
    ADD CONSTRAINT ck_tuse_month CHECK (
        EXTRACT(DAY FROM target_month) = 1
    );  -- 대상 연월은 그달 1일로 저장

-- tenant_policy
ALTER TABLE tenant_policy
    ADD CONSTRAINT ck_tpol_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식
ALTER TABLE tenant_policy
    ADD CONSTRAINT ck_tpol_range CHECK (
        last_policy_seq >= 0 AND station_count >= 0 AND valid_from < valid_to
    );  -- 순번과 수량의 범위, 유효 구간의 앞뒤

-- station_target
ALTER TABLE station_target
    ADD CONSTRAINT uq_target_decision UNIQUE (tenant_id, station_id, policy_seq, decide_cause, cause_no);  -- 같은 정책에 같은 계기의 판정은 한 번. 대상 일괄 변경을 두 pod가 함께 해도 한 건
ALTER TABLE station_target
    ADD CONSTRAINT ck_target_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식
ALTER TABLE station_target
    ADD CONSTRAINT ck_target_amount CHECK (
        valid_from < valid_to AND policy_seq >= 0 AND cause_no >= 0 AND ai_rent_amount >= 0 AND ai_return_amount >= 0 AND expected_rent IN (0, ai_rent_amount) AND expected_return IN (0, ai_return_amount)
    );  -- 예상 지급량은 0이거나 AI 산정 지급액과 같음
ALTER TABLE station_target
    ADD CONSTRAINT ck_target_type CHECK (
        target_type IN ('NONE','RENT','RETURN','BOTH') AND (target_type IN ('RENT','BOTH')) = (expected_rent > 0) AND (target_type IN ('RETURN','BOTH')) = (expected_return > 0)
    );  -- 대상 구분과 예상 지급량이 맞음
ALTER TABLE station_target
    ADD CONSTRAINT ck_target_cause CHECK (
        decide_cause IN ('POLICY','BUDGET_STOP','BUDGET_RESUME','TENANT_STOP','TENANT_RESUME') AND (decide_cause NOT IN ('BUDGET_STOP','TENANT_STOP') OR target_type = 'NONE')
    );  -- 허용된 계기만 저장. 소진 중단과 운영 중지·종료의 판정은 '없음'

-- tenant_snapshot
ALTER TABLE tenant_snapshot
    ADD CONSTRAINT ck_tenant_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식
ALTER TABLE tenant_snapshot
    ADD CONSTRAINT ck_tenant_status CHECK (
        (current_status IS NULL AND is_earn_allowed IS NULL AND applied_no IS NULL AND applied_at IS NULL AND verified_applied_no IS NULL) OR (current_status IS NOT NULL AND current_status IN ('REGISTERED','READY','ACTIVE','PAUSED','ENDED') AND is_earn_allowed IS NOT NULL AND applied_no IS NOT NULL AND applied_at IS NOT NULL AND latest_change_no IS NOT NULL AND latest_change_no >= applied_no AND (verified_applied_no IS NULL OR verified_applied_no <= applied_no))
    );  -- 상태를 받기 전에는 상태 칸이 모두 비고, 받은 뒤에는 모두 참. 확인 번호는 현재 적용 번호를 넘지 않음
ALTER TABLE tenant_snapshot
    ADD CONSTRAINT ck_tenant_schedule CHECK (
        (reservation_no IS NULL AND scheduled_status IS NULL AND is_scheduled_earn_allowed IS NULL AND scheduled_at IS NULL) OR (latest_change_no IS NOT NULL AND reservation_no IS NOT NULL AND scheduled_status IS NOT NULL AND scheduled_status IN ('REGISTERED','READY','ACTIVE','PAUSED','ENDED') AND is_scheduled_earn_allowed IS NOT NULL AND scheduled_at IS NOT NULL)
    );  -- 예정 칸은 함께 있거나 함께 빔

-- tenant_status_history
ALTER TABLE tenant_status_history
    ADD CONSTRAINT ck_thist_value CHECK (
        status IN ('REGISTERED','READY','ACTIVE','PAUSED','ENDED') AND source IN ('EVENT','LOOKUP') AND applied_no >= 0 AND (previous_applied_no IS NULL OR previous_applied_no < applied_no)
    );  -- 허용된 값만 저장. 직전 번호는 더 작음

-- rental_earn
ALTER TABLE rental_earn
    ADD CONSTRAINT ck_earn_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식
ALTER TABLE rental_earn
    ADD CONSTRAINT ck_earn_status CHECK (
        (status = 'WAITING' AND (is_waiting_budget OR is_waiting_history) AND processed_at IS NULL AND rent_paid IS NULL AND return_paid IS NULL AND potential_amount IS NULL AND NOT is_notified) OR (status = 'DONE' AND NOT is_waiting_budget AND NOT is_waiting_history AND processed_at IS NOT NULL AND rent_paid IS NOT NULL AND return_paid IS NOT NULL)
    );  -- 적립 대기에는 결과가 없고, 처리한 건에는 양쪽 지급액이 있음(0P 포함)
ALTER TABLE rental_earn
    ADD CONSTRAINT ck_earn_user CHECK (
        user_id IS NOT NULL OR (status = 'DONE' AND skip_reason IS NOT NULL AND skip_reason = 'WITHDRAWN')
    );  -- 회원 번호는 탈퇴한 이용자로 처리를 끝낸 대여에서만 비움(D-MIL-50)
ALTER TABLE rental_earn
    ADD CONSTRAINT ck_earn_received CHECK (
        source IN ('EVENT','RECONCILE') AND (first_received_at IS NOT NULL OR correction_received_at IS NOT NULL) AND (first_received_at IS NULL) = (first_record_date IS NULL) AND (first_received_at IS NULL) = (first_end_reason IS NULL) AND (correction_received_at IS NULL) = (correction_record_date IS NULL) AND (NOT is_correction_applied OR correction_received_at IS NOT NULL)
    );  -- 최초와 정정 가운데 하나는 받았고, 받은 쪽의 기록 날짜가 있음
ALTER TABLE rental_earn
    ADD CONSTRAINT ck_earn_paid CHECK (
        (rent_paid IS NULL OR rent_paid = 0 OR (rent_paid > 0 AND rent_ai_amount IS NOT NULL AND rent_paid <= rent_ai_amount)) AND (return_paid IS NULL OR return_paid = 0 OR (return_paid > 0 AND returned_at IS NOT NULL AND return_station_id IS NOT NULL AND return_ai_amount IS NOT NULL AND return_paid <= return_ai_amount)) AND (rent_ai_amount IS NULL OR rent_ai_amount >= 0) AND (return_ai_amount IS NULL OR return_ai_amount >= 0)
    );  -- 지급액은 AI 산정 지급액을 넘지 않음. 반납 건은 반납한 대여에만
ALTER TABLE rental_earn
    ADD CONSTRAINT ck_earn_reason CHECK (
        (skip_reason IS NULL OR (skip_reason IN ('NOT_RETURN','LATE_RETURN','SHORT_RIDE','WITHDRAWN') AND COALESCE(rent_paid, 0) = 0 AND COALESCE(return_paid, 0) = 0)) AND (rent_zero_reason IS NULL OR (rent_zero_reason IN ('NO_TARGET','TENANT_STOPPED','NO_BUDGET','BUDGET_SHORT','LIMIT') AND COALESCE(rent_paid, 0) = 0)) AND (return_zero_reason IS NULL OR (return_zero_reason IN ('NO_TARGET','TENANT_STOPPED','NO_BUDGET','BUDGET_SHORT','LIMIT') AND COALESCE(return_paid, 0) = 0))
    );  -- 허용된 사유만 저장. 사유가 있는 쪽은 0P
ALTER TABLE rental_earn
    ADD CONSTRAINT ck_earn_potential CHECK (
        (potential_amount IS NULL) = (potential_month IS NULL) AND (potential_amount IS NULL OR (potential_amount >= 0 AND EXTRACT(DAY FROM potential_month) = 1)) AND (NOT is_notified OR COALESCE(rent_paid, 0) + COALESCE(return_paid, 0) > 0)
    );  -- 잠재 지급액과 반영한 달은 함께 있음. 알림은 1P 이상 적립한 대여에만

-- earn_recheck
ALTER TABLE earn_recheck
    ADD CONSTRAINT ck_rechk_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식
ALTER TABLE earn_recheck
    ADD CONSTRAINT ck_rechk_result CHECK (
        earn_side IN ('RENT','RETURN') AND paid_before >= 0 AND rejudged_amount >= 0 AND ((result = 'SUPPLEMENTED' AND rejudged_amount > paid_before AND supplement_amount > 0 AND supplement_amount <= rejudged_amount - paid_before AND entry_id IS NOT NULL AND anomaly_reason IS NULL) OR (result = 'LIMITED' AND rejudged_amount > paid_before AND supplement_amount = 0 AND entry_id IS NULL AND anomaly_reason IS NULL) OR (result = 'OVERPAID' AND rejudged_amount < paid_before AND supplement_amount = 0 AND entry_id IS NULL AND anomaly_reason IS NOT NULL AND anomaly_reason IN ('TENANT_STOPPED')))
    );  -- 보완에는 내역 번호가 있고 차액 안. 과다 지급에는 이상 사유가 있고 잔액을 바꾸지 않음

-- earn_reconcile_tenant
ALTER TABLE earn_reconcile_tenant
    ADD CONSTRAINT ck_ertn_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식
ALTER TABLE earn_reconcile_tenant
    ADD CONSTRAINT ck_ertn_status CHECK (
        no_response_days >= 0 AND ((status = 'ACTIVE' AND closed_at IS NULL) OR (status = 'CLOSED' AND closed_at IS NOT NULL AND close_date IS NOT NULL AND last_done_date IS NOT NULL AND last_done_date >= close_date) OR (status = 'EXCLUDED' AND closed_at IS NOT NULL AND close_date IS NULL))
    );  -- '대조 완료'는 마감 날짜까지 끝낸 뒤에만. '무응답 제외'에는 마감 날짜가 없음

-- earn_reconcile_day
ALTER TABLE earn_reconcile_day
    ADD CONSTRAINT ck_erday_status CHECK (
        filled_count >= 0 AND ((status = 'PENDING' AND completed_at IS NULL) OR (status = 'DONE' AND completed_at IS NOT NULL AND is_history_checked AND first_count IS NOT NULL AND first_local_count IS NOT NULL AND first_count = first_local_count AND correction_count IS NOT NULL AND correction_local_count IS NOT NULL AND correction_count = correction_local_count))
    );  -- 건수가 양쪽 모두 맞고 적용 이력을 확인한 뒤에만 끝남

-- mileage_account
ALTER TABLE mileage_account
    ADD CONSTRAINT ck_acct_balance CHECK (
        earned_balance >= 0 AND migrated_balance >= 0 AND held_earned >= 0 AND held_migrated >= 0 AND held_earned <= earned_balance AND held_migrated <= migrated_balance
    );  -- 잔액이 음수가 되지 않고 보류액이 잔액을 넘지 않음. 사용 가능 잔액이 음수가 되지 않음
ALTER TABLE mileage_account
    ADD CONSTRAINT ck_acct_withdrawn CHECK (
        is_withdrawn = (withdrawn_at IS NOT NULL) AND (NOT is_withdrawn OR (earned_balance = held_earned AND migrated_balance = held_migrated))
    );  -- 탈퇴한 회원에게는 결제 보류분 말고 남은 잔액이 없음

-- mileage_ledger
CREATE UNIQUE INDEX uq_ledger_earn ON mileage_ledger (rental_id, earn_side)
    WHERE entry_type = 'EARN' AND recheck_applied_no IS NULL;  -- 대여의 대여 건과 반납 건은 각각 한 번만 적립
CREATE UNIQUE INDEX uq_ledger_recheck ON mileage_ledger (rental_id, earn_side, recheck_applied_no)
    WHERE recheck_applied_no IS NOT NULL;  -- 보완 적립은 대조 결과 하나에 한 번
CREATE UNIQUE INDEX uq_ledger_use ON mileage_ledger (payment_id)
    WHERE entry_type = 'USE';  -- 결제 하나에 사용 확정은 한 번. 결제 종료 이벤트와 자동 대사가 겹쳐도 한 건
CREATE UNIQUE INDEX uq_ledger_refund ON mileage_ledger (refund_reason_id)
    WHERE refund_reason_id IS NOT NULL;  -- 환불 하나에 복구(탈퇴 뒤면 소멸)는 한 번. 환불 완료 이벤트와 다음 날 대조가 겹쳐도 한 건
CREATE UNIQUE INDEX uq_ledger_migrate ON mileage_ledger (migration_id)
    WHERE entry_type = 'MIGRATE';  -- 이관 내역 하나에 이관 적립은 한 번
CREATE UNIQUE INDEX uq_ledger_adjust ON mileage_ledger (adjustment_id)
    WHERE adjustment_id IS NOT NULL;  -- 정정 하나에 차액 반영은 한 번
CREATE UNIQUE INDEX uq_ledger_withdrawal ON mileage_ledger (user_id)
    WHERE expire_cause = 'WITHDRAWAL';  -- 탈퇴 소멸은 회원당 한 번
CREATE UNIQUE INDEX uq_ledger_hold_expire ON mileage_ledger (payment_id)
    WHERE expire_cause = 'HOLD';  -- 탈퇴 뒤 끝난 결제의 보류 소멸은 결제당 한 번
ALTER TABLE mileage_ledger
    ADD CONSTRAINT ck_ledger_amount CHECK (
        amount <> 0 AND amount = earned_delta + migrated_delta AND (tenant_id IS NULL OR tenant_id ~ '^[0-9]{3}$') AND (refund_reason_id IS NULL) = (refund_completed_at IS NULL) AND (refund_reason_id IS NULL OR payment_id IS NOT NULL)
    );  -- 0P 내역은 남기지 않음. 적립분과 이관분의 합이 변동 포인트. 환불 사유 번호에는 완료 시각과 결제 번호가 함께 있음
ALTER TABLE mileage_ledger
    ADD CONSTRAINT ck_ledger_type CHECK (
        (entry_type = 'EARN' AND amount > 0 AND migrated_delta = 0 AND tenant_id IS NOT NULL AND rental_id IS NOT NULL AND earn_side IS NOT NULL AND earn_side IN ('RENT','RETURN') AND station_id IS NOT NULL AND limit_date IS NOT NULL AND payment_id IS NULL AND migration_id IS NULL AND adjustment_id IS NULL AND expire_cause IS NULL) OR (entry_type = 'MIGRATE' AND amount > 0 AND earned_delta = 0 AND tenant_id IS NOT NULL AND migration_id IS NOT NULL AND adjustment_id IS NULL AND rental_id IS NULL AND earn_side IS NULL AND recheck_applied_no IS NULL AND payment_id IS NULL AND expire_cause IS NULL) OR (entry_type = 'MIGRATE_ADJUST' AND earned_delta = 0 AND tenant_id IS NOT NULL AND migration_id IS NOT NULL AND adjustment_id IS NOT NULL AND rental_id IS NULL AND earn_side IS NULL AND recheck_applied_no IS NULL AND payment_id IS NULL AND expire_cause IS NULL) OR (entry_type = 'USE' AND amount < 0 AND earned_delta <= 0 AND migrated_delta <= 0 AND tenant_id IS NOT NULL AND payment_id IS NOT NULL AND refund_reason_id IS NULL AND rental_id IS NULL AND earn_side IS NULL AND recheck_applied_no IS NULL AND migration_id IS NULL AND adjustment_id IS NULL AND expire_cause IS NULL) OR (entry_type = 'REFUND_RESTORE' AND amount > 0 AND earned_delta >= 0 AND migrated_delta >= 0 AND tenant_id IS NOT NULL AND payment_id IS NOT NULL AND refund_reason_id IS NOT NULL AND rental_id IS NULL AND earn_side IS NULL AND recheck_applied_no IS NULL AND migration_id IS NULL AND adjustment_id IS NULL AND expire_cause IS NULL) OR (entry_type = 'EXPIRE' AND amount < 0 AND earned_delta <= 0 AND migrated_delta <= 0 AND rental_id IS NULL AND earn_side IS NULL AND recheck_applied_no IS NULL AND migration_id IS NULL AND adjustment_id IS NULL AND expire_cause IS NOT NULL AND ((expire_cause = 'WITHDRAWAL' AND payment_id IS NULL AND tenant_id IS NULL) OR (expire_cause = 'HOLD' AND payment_id IS NOT NULL AND refund_reason_id IS NULL AND tenant_id IS NOT NULL) OR (expire_cause = 'REFUND' AND refund_reason_id IS NOT NULL AND tenant_id IS NOT NULL)))
    );  -- 구분마다 있어야 할 번호와 부호가 맞음. 적립은 적립분만, 이관과 이관 정정은 이관분만 바꿈

-- payment_mileage
ALTER TABLE payment_mileage
    ADD CONSTRAINT ck_pmil_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식
ALTER TABLE payment_mileage
    ADD CONSTRAINT ck_pmil_closed CHECK (
        latest_seq >= 0 AND ((NOT is_closed AND pay_result IS NULL AND final_seq IS NULL AND closed_by IS NULL AND closed_at IS NULL) OR (is_closed AND pay_result IS NOT NULL AND pay_result IN ('SUCCESS','FAILED','CANCELED','EXPIRED','NOT_FOUND') AND closed_by IS NOT NULL AND closed_by IN ('EVENT','RECONCILE') AND closed_at IS NOT NULL AND (final_seq IS NULL OR pay_result = 'SUCCESS')))
    );  -- 끝난 결제에만 결과가 있음. 마지막 차수는 성공에만

-- payment_hold
CREATE UNIQUE INDEX uq_hold_active ON payment_hold (payment_id)
    WHERE status = 'HELD';  -- 결제 하나에 보류 중은 하나. 이중 보류를 막음
ALTER TABLE payment_hold
    ADD CONSTRAINT ck_hold_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식
ALTER TABLE payment_hold
    ADD CONSTRAINT ck_hold_amount CHECK (
        amount > 0 AND request_seq >= 0 AND check_count >= 0 AND migrated_amount >= 0 AND earned_amount >= 0 AND ((status = 'REJECTED' AND migrated_amount = 0 AND earned_amount = 0) OR (status <> 'REJECTED' AND migrated_amount + earned_amount = amount))
    );  -- 이관분과 적립분의 합이 보류 금액. 거절한 요청에는 분담이 없음
ALTER TABLE payment_hold
    ADD CONSTRAINT ck_hold_status CHECK (
        (status = 'HELD' AND held_at IS NOT NULL AND next_check_at IS NOT NULL AND closed_at IS NULL AND close_cause IS NULL AND reject_reason IS NULL) OR (status = 'CONFIRMED' AND held_at IS NOT NULL AND closed_at IS NOT NULL AND close_cause IS NOT NULL AND close_cause = 'PAY_SUCCESS' AND next_check_at IS NULL AND reject_reason IS NULL) OR (status = 'RELEASED' AND held_at IS NOT NULL AND closed_at IS NOT NULL AND close_cause IS NOT NULL AND close_cause IN ('PAY_NOT_COMPLETED','SUPERSEDED','EARLIER_SEQ','EXPIRED_WITHDRAWN') AND next_check_at IS NULL AND reject_reason IS NULL) OR (status = 'REJECTED' AND reject_reason IS NOT NULL AND reject_reason IN ('INSUFFICIENT','WITHDRAWN') AND held_at IS NULL AND closed_at IS NULL AND close_cause IS NULL AND next_check_at IS NULL)
    );  -- 상태마다 있어야 할 시각과 원인이 맞음

-- refund_reconcile
ALTER TABLE refund_reconcile
    ADD CONSTRAINT ck_rrec_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식
ALTER TABLE refund_reconcile
    ADD CONSTRAINT ck_rrec_status CHECK (
        filled_count >= 0 AND ((status = 'PENDING' AND completed_at IS NULL AND alerted_at IS NULL) OR (status = 'DONE' AND completed_at IS NOT NULL AND alerted_at IS NULL AND payment_count IS NOT NULL AND local_count IS NOT NULL AND payment_count = local_count AND payment_sum IS NOT NULL AND local_sum IS NOT NULL AND payment_sum = local_sum) OR (status = 'MISMATCH' AND completed_at IS NULL AND alerted_at IS NOT NULL))
    );  -- 건수와 합계가 모두 맞아야 끝남. 풀리지 않는 차이에는 경보 시각이 있음

-- migration
ALTER TABLE migration
    ADD CONSTRAINT uq_mig_first_request UNIQUE (first_request_id);  -- 반영 요청 번호 하나가 이관 내역 둘을 만들지 않음
ALTER TABLE migration
    ADD CONSTRAINT uq_mig_origin UNIQUE (legacy_org_id, source_system_id, wallet_id, wallet_seq, wallet_unit);  -- 같은 기존 서비스 포인트 기록은 한 번만 저장. 반영 요청 번호가 달라도, 지자체 번호가 바뀌어도, 두 요청이 동시에 와도 한 건
ALTER TABLE migration
    ADD CONSTRAINT ck_mig_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식
ALTER TABLE migration
    ADD CONSTRAINT ck_mig_source CHECK (
        legacy_org_id ~ '^[A-Z0-9_]{1,40}$' AND source_system_id ~ '^[A-Z0-9_]{1,40}$' AND wallet_id <> '' AND wallet_unit <> ''
    );  -- 기존 기관과 원천 시스템 식별값의 형식. 지갑 번호와 단위는 비지 않음
ALTER TABLE migration
    ADD CONSTRAINT ck_mig_unit CHECK (
        conversion_rule <> 'V1' OR wallet_unit = 'POINT'
    );  -- 환산 기준표에 등록된 단위만 저장. 기준 버전 V1은 POINT 하나
ALTER TABLE migration
    ADD CONSTRAINT ck_mig_points CHECK (
        source_amount >= 0 AND initial_points >= 0 AND current_points >= 0 AND (conversion_rule <> 'V1' OR initial_points = trunc(source_amount)) AND available_before >= 0 AND held_at_store >= 0 AND available_after = available_before + initial_points
    );  -- 1점 = 1P, 1P 미만 버림. 최초 저장 직후의 사용 가능 잔액은 직전 값에 환산 P를 더한 값
ALTER TABLE migration
    ADD CONSTRAINT ck_mig_version CHECK (
        version_no >= 0 AND applied_version >= version_no AND received_version >= applied_version
    );  -- 반영 버전은 최초 버전보다 작지 않고 접수 버전보다 크지 않음
ALTER TABLE migration
    ADD CONSTRAINT ck_mig_status CHECK (
        status IN ('AVAILABLE','EXPIRED') AND (status = 'EXPIRED') = (expired_at IS NOT NULL) AND expired_amount >= 0 AND (status = 'EXPIRED' OR expired_amount = 0)
    );  -- 탈퇴 소멸에만 소멸 시각과 소멸 몫이 있음

-- migration_request
CREATE UNIQUE INDEX uq_mreq_stored ON migration_request (migration_id)
    WHERE outcome = 'STORED';  -- 이관 내역 하나에 처음 저장한 요청은 하나
ALTER TABLE migration_request
    ADD CONSTRAINT ck_mreq_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식
ALTER TABLE migration_request
    ADD CONSTRAINT ck_mreq_outcome CHECK (
        (outcome IN ('STORED','LINKED') AND migration_id IS NOT NULL AND reject_reason IS NULL) OR (outcome = 'REJECTED' AND migration_id IS NULL AND reject_reason IS NOT NULL AND reject_reason IN ('WITHDRAWN','ORIGIN_CONFLICT'))
    );  -- 저장·연결에는 이관 내역 번호가, 거절에는 사유가 있음. 거절한 요청은 남의 이관 내역을 가리키지 않음

-- migration_adjustment
ALTER TABLE migration_adjustment
    ADD CONSTRAINT uq_madj_id UNIQUE (adjustment_id);  -- 정정 번호가 겹치지 않음
CREATE UNIQUE INDEX uq_madj_version ON migration_adjustment (migration_id, version_no)
    WHERE outcome IN ('APPLIED','HELD');  -- 이관 내역의 한 버전에 반영하거나 보류한 정정은 하나. 같은 버전에 다른 내용이 들어가지 않음
ALTER TABLE migration_adjustment
    ADD CONSTRAINT ck_madj_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식
ALTER TABLE migration_adjustment
    ADD CONSTRAINT ck_madj_outcome CHECK (
        version_no > 0 AND final_amount >= 0 AND review_count >= 0 AND ((outcome = 'APPLIED' AND linked_request_id IS NULL AND reject_reason IS NULL AND decided_at IS NOT NULL AND points_before IS NOT NULL AND points_after IS NOT NULL AND diff_points IS NOT NULL AND diff_points = points_after - points_before AND available_before IS NOT NULL AND available_after IS NOT NULL AND available_after = available_before + diff_points AND held_amount IS NOT NULL) OR (outcome = 'HELD' AND linked_request_id IS NULL AND reject_reason IS NULL AND decided_at IS NULL AND diff_points IS NULL AND points_before IS NOT NULL AND points_after IS NOT NULL AND points_after < points_before AND migrated_available IS NOT NULL AND migrated_available < points_before - points_after AND held_amount IS NOT NULL) OR (outcome = 'LINKED' AND linked_request_id IS NOT NULL AND reject_reason IS NULL AND diff_points IS NULL) OR (outcome = 'REJECTED' AND linked_request_id IS NULL AND reject_reason IS NOT NULL AND reject_reason IN ('WITHDRAWN','STALE_VERSION','VERSION_CONFLICT') AND decided_at IS NOT NULL AND diff_points IS NULL))
    );  -- 반영에는 전후 값과 차액이, 보류에는 부족한 잔액이, 거절에는 사유가 있음. 보류는 감액일 때만

-- migration_tenant_total
ALTER TABLE migration_tenant_total
    ADD CONSTRAINT ck_mtot_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식
ALTER TABLE migration_tenant_total
    ADD CONSTRAINT ck_mtot_amount CHECK (
        migrated_total >= 0 AND expired_total >= 0
    );  -- 누계가 음수가 되지 않음

-- 03  외래 키(같은 스키마 안에서만)

ALTER TABLE month_plan
    ADD CONSTRAINT fk_month_plan_payout_rule FOREIGN KEY (rule_id)
    REFERENCES payout_rule (rule_id);  -- 계산에 쓴 기준
ALTER TABLE month_plan_tenant
    ADD CONSTRAINT fk_month_plan_tenant_month_plan FOREIGN KEY (target_month)
    REFERENCES month_plan (target_month);  -- 계획 없는 배정액이 생기지 않음
ALTER TABLE station_target
    ADD CONSTRAINT fk_station_target_payout_rule FOREIGN KEY (rule_id)
    REFERENCES payout_rule (rule_id);  -- 판정에 쓴 기준
ALTER TABLE tenant_status_history
    ADD CONSTRAINT fk_tenant_status_history_tenant_snapshot FOREIGN KEY (tenant_id)
    REFERENCES tenant_snapshot (tenant_id);  -- 사본 없는 이력이 생기지 않음
ALTER TABLE earn_recheck
    ADD CONSTRAINT fk_earn_recheck_rental_earn FOREIGN KEY (rental_id)
    REFERENCES rental_earn (rental_id);  -- 처리한 대여 종료에만 대조 결과가 있음
ALTER TABLE earn_reconcile_day
    ADD CONSTRAINT fk_earn_reconcile_day_earn_reconcile_tenant FOREIGN KEY (tenant_id)
    REFERENCES earn_reconcile_tenant (tenant_id);  -- 대조 대상 기록이 있는 지자체만
ALTER TABLE payment_hold
    ADD CONSTRAINT fk_payment_hold_payment_mileage FOREIGN KEY (payment_id)
    REFERENCES payment_mileage (payment_id);  -- 결제 기록 없는 보류가 생기지 않음
ALTER TABLE migration_request
    ADD CONSTRAINT fk_migration_request_migration FOREIGN KEY (migration_id)
    REFERENCES migration (migration_id);  -- 없는 이관 내역에 연결되지 않음
ALTER TABLE migration_adjustment
    ADD CONSTRAINT fk_migration_adjustment_migration FOREIGN KEY (migration_id)
    REFERENCES migration (migration_id);  -- 없는 이관 내역은 정정하지 못함
ALTER TABLE migration_adjustment
    ADD CONSTRAINT fk_migration_adjustment_migration_adjustment FOREIGN KEY (linked_request_id)
    REFERENCES migration_adjustment (request_id);  -- 연결한 처음 요청이 있음

-- 04  색인

CREATE INDEX ix_bchg_year ON budget_change (fiscal_year, changed_at);  -- 회계연도의 변경 이력 조회
CREATE INDEX ix_bchg_tenant ON budget_change (tenant_id, target_month)
    WHERE tenant_id IS NOT NULL;  -- 지자체·달의 배정과 조정 이력 조회
CREATE INDEX ix_plant_unsaved ON month_plan_tenant (target_month)
    WHERE NOT is_saved;  -- 계획에 있는데 저장되지 않은 지자체 찾기(1분마다). 미배정 남은 예산 계산
CREATE INDEX ix_target_lookup ON station_target (tenant_id, station_id, valid_from DESC, target_seq DESC);  -- 그 시각을 유효 구간에 담은 판정 찾기. 지도 조회와 적립
CREATE INDEX ix_thist_time ON tenant_status_history (tenant_id, applied_at);  -- 어느 시각의 운영 상태 찾기
CREATE INDEX ix_earn_first ON rental_earn (tenant_id, first_record_date)
    WHERE first_record_date IS NOT NULL;  -- 날짜별 최초 종료 건수와 대여 번호 대조
CREATE INDEX ix_earn_correction ON rental_earn (tenant_id, correction_record_date)
    WHERE correction_record_date IS NOT NULL;  -- 날짜별 정정 재전송 건수 대조
CREATE INDEX ix_earn_waiting ON rental_earn (tenant_id, received_at)
    WHERE status = 'WAITING';  -- 적립 대기를 받은 순서대로 찾기
CREATE INDEX ix_earn_rent_time ON rental_earn (tenant_id, ride_started_at);  -- 복구된 구간에 대여 시작이 걸린 대여 찾기
CREATE INDEX ix_earn_return_time ON rental_earn (tenant_id, returned_at)
    WHERE returned_at IS NOT NULL;  -- 복구된 구간에 반납 확정이 걸린 대여 찾기
CREATE INDEX ix_earn_user ON rental_earn (user_id, rental_id);  -- 본인 대여의 적립 내역 조회
CREATE INDEX ix_rechk_overpaid ON earn_recheck (tenant_id, checked_at)
    WHERE result = 'OVERPAID';  -- 과다 지급 이상 건 목록
CREATE INDEX ix_ertn_active ON earn_reconcile_tenant (tenant_id)
    WHERE status = 'ACTIVE';  -- 대조 대상 지자체 찾기
CREATE INDEX ix_erday_open ON earn_reconcile_day (tenant_id, target_date)
    WHERE status = 'PENDING';  -- 끝내지 못한 날짜를 다음 날 함께 대조
CREATE INDEX ix_ledger_user ON mileage_ledger (user_id, occurred_at DESC);  -- 내 마일리지 내역을 발생 최신순으로 조회
CREATE INDEX ix_ledger_limit ON mileage_ledger (user_id, limit_date)
    WHERE entry_type = 'EARN';  -- 1인 하루·한 달 적립 합계
CREATE INDEX ix_ledger_payment ON mileage_ledger (payment_id)
    WHERE payment_id IS NOT NULL;  -- 원 결제의 사용 분담과 이미 복구한 적립분 찾기
CREATE INDEX ix_ledger_refund_day ON mileage_ledger (tenant_id, refund_completed_at)
    WHERE refund_reason_id IS NOT NULL;  -- 지자체·날짜별 환불 복구 건수와 합계(소멸로 남긴 것 포함)
CREATE INDEX ix_ledger_effect ON mileage_ledger (tenant_id, occurred_at)
    WHERE entry_type = 'EARN';  -- 지자체·기간별 지급액과 대여·반납 적립 건수
CREATE INDEX ix_hold_check ON payment_hold (tenant_id, next_check_at)
    WHERE status = 'HELD';  -- 다음 확인 시각이 된 보류를 지자체별로 찾기(1분마다)
CREATE INDEX ix_hold_user ON payment_hold (user_id)
    WHERE status = 'HELD';  -- 탈퇴 확정 때 그 회원의 보류 중 결제 찾기
CREATE INDEX ix_rrec_open ON refund_reconcile (target_date)
    WHERE status = 'PENDING';  -- 끝내지 못한 지자체·날짜를 다시 대조
CREATE INDEX ix_mig_user ON migration (user_id, status);  -- 회원의 이관 기록. 탈퇴 확정 때 가용 반영 건 찾기
CREATE INDEX ix_mig_tenant ON migration (tenant_id, stored_at);  -- 원 지자체의 이관 기록
CREATE INDEX ix_mreq_migration ON migration_request (migration_id)
    WHERE migration_id IS NOT NULL;  -- 이관 내역에 연결된 요청 번호 찾기
CREATE INDEX ix_madj_held ON migration_adjustment (user_id)
    WHERE outcome = 'HELD';  -- 탈퇴 확정 때 그 회원의 잔액 부족 보류를 거절로 끝내기
CREATE INDEX ix_madj_migration ON migration_adjustment (migration_id, version_no);  -- 이관 내역의 정정 이력

-- 05  공통 테이블(공통 API·DB 규격 10장). 쓰지 않는 공통 테이블은 만들지 않는다(Mileage_ERD.md 5장).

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

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON payout_rule
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON annual_budget
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON budget_change
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON month_plan
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON month_plan_tenant
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON tenant_month_budget
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON tenant_month_usage
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON tenant_policy
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON station_target
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON tenant_snapshot
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON tenant_status_history
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON rental_earn
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON earn_recheck
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON earn_reconcile_tenant
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON earn_reconcile_day
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON mileage_account
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON mileage_ledger
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON payment_mileage
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON payment_hold
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON refund_reconcile
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON migration
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON migration_request
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON migration_adjustment
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON migration_tenant_total
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON outbox_event
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();

COMMIT;
