-- 모두타 데이터베이스 설계안 · PostgreSQL
-- 사용법   새 DB 또는 비어 있는 대상 스키마에서 파일 전체를 단독으로 실행한다.
-- 주의     현재 운영 중인 DB의 변경 스크립트로 사용하지 않는다.
-- 범위     데이터 삭제, 계정 발급, 권한 부여, 외부 서비스 호출은 포함하지 않는다.
--          애플리케이션은 서비스 전용 계정(central_statistics_app)과 이 스키마만 사용한다.

BEGIN;

-- 모두타   /   Statistics · 통계   /   central_statistics
-- 기준  Statistics_ERD.md · 공통 API·DB 규격 5·7·10장
-- 업무 12개, 공통 0개(없음). 다른 서비스의 번호는 참조값으로만 저장한다.
-- 같은 이름의 테이블이 이미 있으면 실패한다.

CREATE SCHEMA IF NOT EXISTS central_statistics;
SET LOCAL search_path TO central_statistics;

-- 01  업무 테이블

-- 3.1  지자체 이름과 현재 상태의 사본. 목록 포함 여부와 이력 확인 지점
CREATE TABLE tenant_snapshot (
    tenant_id                           varchar(3) NOT NULL,
    tenant_name                         varchar(100),
    info_change_no                      bigint,
    current_status                      varchar(16),
    applied_no                          bigint,
    applied_at                          timestamptz,
    latest_change_no                    bigint,
    reservation_no                      bigint,
    scheduled_status                    varchar(16),
    scheduled_at                        timestamptz,
    history_confirmed_no                bigint DEFAULT 0 NOT NULL,
    is_listed                           boolean DEFAULT false NOT NULL,
    first_active_date                   date,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_tenant_snapshot PRIMARY KEY (tenant_id)
);
COMMENT ON TABLE tenant_snapshot IS '지자체 이름과 현재 상태의 사본. 목록 포함 여부와 이력 확인 지점';
COMMENT ON COLUMN tenant_snapshot.tenant_id IS '지자체 번호 [F-STT-01~04]';
COMMENT ON COLUMN tenant_snapshot.tenant_name IS '지자체 이름. EV-TNT-01·03으로 받음 [F-STT-01~03]';
COMMENT ON COLUMN tenant_snapshot.info_change_no IS '이름에 반영한 정보 변경 번호 [F-STT-03·04]';
COMMENT ON COLUMN tenant_snapshot.current_status IS '적용 확정된 현재 상태. 이름만 먼저 받은 지자체는 NULL [F-STT-01~03]';
COMMENT ON COLUMN tenant_snapshot.applied_no IS '현재 적용 번호 [F-STT-03·04]';
COMMENT ON COLUMN tenant_snapshot.applied_at IS '현재 상태가 실제로 적용된 시각 [F-STT-03]';
COMMENT ON COLUMN tenant_snapshot.latest_change_no IS '예정 등록·교체·취소를 포함한 최신 변경 번호 [F-STT-03·04]';
COMMENT ON COLUMN tenant_snapshot.reservation_no IS '남은 유효 예정의 예약 번호 [F-STT-03·04]';
COMMENT ON COLUMN tenant_snapshot.scheduled_status IS '예정 상태. 집계에는 쓰지 않고 사본 대조에만 씀 [F-STT-03·04]';
COMMENT ON COLUMN tenant_snapshot.scheduled_at IS '예정의 적용 시각 [F-STT-03·04]';
COMMENT ON COLUMN tenant_snapshot.history_confirmed_no IS '연속 이력 확인 번호. 등록부터 이 번호까지 tenant_status_history가 끊김 없이 이어지고 활성 기간에 반영됨. 0은 아직 없음 [F-STT-02~04]';
COMMENT ON COLUMN tenant_snapshot.is_listed IS '목록 포함. 한 번이라도 활성이 되면 참이고 다시 끄지 않음(R-STT-05) [F-STT-01~03]';
COMMENT ON COLUMN tenant_snapshot.first_active_date IS '첫 활성일(KST). 이력이 등록부터 이어져 처음 활성을 확인했을 때 채움 [F-STT-02·03]';
COMMENT ON COLUMN tenant_snapshot.created_at IS '생성 시각';
COMMENT ON COLUMN tenant_snapshot.updated_at IS '최종 변경 시각';

-- 3.2  실제로 적용된 상태 변경 한 건. tenant 적용 이력의 사본
CREATE TABLE tenant_status_history (
    tenant_id                           varchar(3) NOT NULL,
    applied_no                          bigint NOT NULL,
    prev_applied_no                     bigint,
    status                              varchar(16) NOT NULL,
    applied_at                          timestamptz NOT NULL,
    history_source                      varchar(10) NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_tenant_status_history PRIMARY KEY (tenant_id, applied_no)
);
COMMENT ON TABLE tenant_status_history IS '실제로 적용된 상태 변경 한 건. tenant 적용 이력의 사본';
COMMENT ON COLUMN tenant_status_history.tenant_id IS '지자체 번호 [F-STT-02~04]';
COMMENT ON COLUMN tenant_status_history.applied_no IS '적용 번호 [F-STT-03·04]';
COMMENT ON COLUMN tenant_status_history.prev_applied_no IS '직전 적용 번호. 등록은 NULL [F-STT-03·04]';
COMMENT ON COLUMN tenant_status_history.status IS '적용된 상태 [F-STT-02~04]';
COMMENT ON COLUMN tenant_status_history.applied_at IS '실제 적용 시각. 이 시각의 한국 날짜가 활성 시작일·종료일 [F-STT-02~04]';
COMMENT ON COLUMN tenant_status_history.history_source IS '어디서 받았는지 [F-STT-03·04]';
COMMENT ON COLUMN tenant_status_history.created_at IS '생성 시각';
COMMENT ON COLUMN tenant_status_history.updated_at IS '최종 변경 시각';

-- 3.3  지자체가 활성이던 구간 하나
CREATE TABLE tenant_active_period (
    period_id                           bigint GENERATED ALWAYS AS IDENTITY NOT NULL,
    tenant_id                           varchar(3) NOT NULL,
    start_date                          date NOT NULL,
    end_date                            date,
    opened_applied_no                   bigint NOT NULL,
    closed_applied_no                   bigint,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_tenant_active_period PRIMARY KEY (period_id)
);
COMMENT ON TABLE tenant_active_period IS '지자체가 활성이던 구간 하나';
COMMENT ON COLUMN tenant_active_period.period_id IS '이력 번호 [F-STT-02·03]';
COMMENT ON COLUMN tenant_active_period.tenant_id IS '지자체 번호 [F-STT-02·03]';
COMMENT ON COLUMN tenant_active_period.start_date IS '활성 시작일(KST). 활성으로 바뀐 적용 시각의 날짜 [F-STT-02·03]';
COMMENT ON COLUMN tenant_active_period.end_date IS '활성 종료일(KST). 운영 중지·종료로 바뀐 적용 시각의 날짜. 그날까지 활성 운영일로 셈. 지금 활성이면 NULL [F-STT-02·03]';
COMMENT ON COLUMN tenant_active_period.opened_applied_no IS '이 구간을 연 적용 번호 [F-STT-03·04]';
COMMENT ON COLUMN tenant_active_period.closed_applied_no IS '이 구간을 닫은 적용 번호 [F-STT-03·04]';
COMMENT ON COLUMN tenant_active_period.created_at IS '생성 시각';
COMMENT ON COLUMN tenant_active_period.updated_at IS '최종 변경 시각';

-- 3.4  지자체의 대여 시작 날짜 하루치 대여 건수와 실이용자 수
CREATE TABLE usage_daily (
    tenant_id                           varchar(3) NOT NULL,
    use_date                            date NOT NULL,
    rental_count                        integer DEFAULT 0 NOT NULL,
    unique_users                        integer DEFAULT 0,
    reflected_at                        timestamptz DEFAULT now() NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_usage_daily PRIMARY KEY (tenant_id, use_date)
);
COMMENT ON TABLE usage_daily IS '지자체의 대여 시작 날짜 하루치 대여 건수와 실이용자 수';
COMMENT ON COLUMN usage_daily.tenant_id IS '지자체 번호 [F-STT-01·03·04]';
COMMENT ON COLUMN usage_daily.use_date IS '대여 시작 날짜(KST) [F-STT-01·03·04]';
COMMENT ON COLUMN usage_daily.rental_count IS '유효 대여 건수. reflected_rental에서 이 날짜의 셈에 넣는 행 수와 같음 [F-STT-01·03·04]';
COMMENT ON COLUMN usage_daily.unique_users IS '그날 실이용자 수. daily_user에서 이 날짜의 행 수와 같음. 익명 키를 파기한 날짜는 NULL(산출 불가) [F-STT-01·03·04]';
COMMENT ON COLUMN usage_daily.reflected_at IS '최종 반영 시각 [F-STT-01·03·04]';
COMMENT ON COLUMN usage_daily.created_at IS '생성 시각';
COMMENT ON COLUMN usage_daily.updated_at IS '최종 변경 시각';

-- 3.5  그날 그 지자체를 실제로 이용한 익명 키 하나
CREATE TABLE daily_user (
    tenant_id                           varchar(3) NOT NULL,
    use_date                            date NOT NULL,
    anon_key                            bytea NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_daily_user PRIMARY KEY (tenant_id, use_date, anon_key)
);
COMMENT ON TABLE daily_user IS '그날 그 지자체를 실제로 이용한 익명 키 하나';
COMMENT ON COLUMN daily_user.tenant_id IS '지자체 번호 [F-STT-01·03·04]';
COMMENT ON COLUMN daily_user.use_date IS '대여 시작 날짜(KST) [F-STT-01·03·04]';
COMMENT ON COLUMN daily_user.anon_key IS '단방향 해시 익명 키 32바이트. 전국 공통 고정 솔트로 만든 HMAC-SHA-256(안). 이용자 번호는 저장하지 않음 [F-STT-01·03·04]';
COMMENT ON COLUMN daily_user.created_at IS '생성 시각';
COMMENT ON COLUMN daily_user.updated_at IS '최종 변경 시각';

-- 3.6  집계에 반영한 대여 한 건. 이벤트와 일일 대조의 이중 집계를 막는 기록
CREATE TABLE reflected_rental (
    rental_id                           varchar(40) NOT NULL,
    tenant_id                           varchar(3) NOT NULL,
    start_date                          date NOT NULL,
    is_counted                          boolean NOT NULL,
    reflect_source                      varchar(10) NOT NULL,
    recon_id                            bigint,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_reflected_rental PRIMARY KEY (rental_id)
);
COMMENT ON TABLE reflected_rental IS '집계에 반영한 대여 한 건. 이벤트와 일일 대조의 이중 집계를 막는 기록';
COMMENT ON COLUMN reflected_rental.rental_id IS '대여 번호. rental이 발급. 지자체 번호로 시작 [F-STT-03·04]';
COMMENT ON COLUMN reflected_rental.tenant_id IS '지자체 번호 [F-STT-03·04]';
COMMENT ON COLUMN reflected_rental.start_date IS '대여 시작 날짜(KST). 이 날짜의 건수에 셈 [F-STT-03·04]';
COMMENT ON COLUMN reflected_rental.is_counted IS '셈에 넣는지. ''요금 없이 종료''이거나 대조 때 원본 목록에 없던 건은 거짓 [F-STT-03·04]';
COMMENT ON COLUMN reflected_rental.reflect_source IS '처음 넣은 흐름 [F-STT-03·04]';
COMMENT ON COLUMN reflected_rental.recon_id IS '이 행을 마지막으로 확인한 대조. 재구성 때 원본 목록에 있던 행에 표시 [F-STT-04]';
COMMENT ON COLUMN reflected_rental.created_at IS '생성 시각';
COMMENT ON COLUMN reflected_rental.updated_at IS '최종 변경 시각';

-- 3.7  지자체의 작업 완료 날짜 하루치 완료 재배치 건수와 실제 이동 대수
CREATE TABLE relocation_daily (
    tenant_id                           varchar(3) NOT NULL,
    work_date                           date NOT NULL,
    visit_count                         integer DEFAULT 0 NOT NULL,
    moved_bike_count                    integer DEFAULT 0 NOT NULL,
    reflected_at                        timestamptz DEFAULT now() NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_relocation_daily PRIMARY KEY (tenant_id, work_date)
);
COMMENT ON TABLE relocation_daily IS '지자체의 작업 완료 날짜 하루치 완료 재배치 건수와 실제 이동 대수';
COMMENT ON COLUMN relocation_daily.tenant_id IS '지자체 번호 [F-STT-02·03·04]';
COMMENT ON COLUMN relocation_daily.work_date IS '작업을 완료한 날짜(KST) [F-STT-02·03·04]';
COMMENT ON COLUMN relocation_daily.visit_count IS '완료 재배치 건수. 대여소 방문 완료 1회가 1건. reflected_visit에서 이 날짜의 셈에 넣는 행 수와 같음 [F-STT-02·03·04]';
COMMENT ON COLUMN relocation_daily.moved_bike_count IS '실제 이동 대수. 대여소 정상 배치 확정 대수의 합 [F-STT-02·03·04]';
COMMENT ON COLUMN relocation_daily.reflected_at IS '최종 반영 시각 [F-STT-02·03·04]';
COMMENT ON COLUMN relocation_daily.created_at IS '생성 시각';
COMMENT ON COLUMN relocation_daily.updated_at IS '최종 변경 시각';

-- 3.8  실적에 반영한 대여소 방문 완료 한 건
CREATE TABLE reflected_visit (
    tenant_id                           varchar(3) NOT NULL,
    visit_id                            varchar(40) NOT NULL,
    work_date                           date NOT NULL,
    moved_bike_count                    integer NOT NULL,
    is_counted                          boolean NOT NULL,
    reflect_source                      varchar(10) NOT NULL,
    recon_id                            bigint,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_reflected_visit PRIMARY KEY (tenant_id, visit_id)
);
COMMENT ON TABLE reflected_visit IS '실적에 반영한 대여소 방문 완료 한 건';
COMMENT ON COLUMN reflected_visit.tenant_id IS '지자체 번호 [F-STT-03·04]';
COMMENT ON COLUMN reflected_visit.visit_id IS '방문 번호. field-ops가 발급 [F-STT-03·04]';
COMMENT ON COLUMN reflected_visit.work_date IS '완료 시각의 날짜(KST) [F-STT-03·04]';
COMMENT ON COLUMN reflected_visit.moved_bike_count IS '정상 배치 확정 대수. 수거만 한 방문은 0 [F-STT-03·04]';
COMMENT ON COLUMN reflected_visit.is_counted IS '셈에 넣는지. 대조 때 원본 목록에 없던 건은 거짓 [F-STT-03·04]';
COMMENT ON COLUMN reflected_visit.reflect_source IS '처음 넣은 흐름 [F-STT-03·04]';
COMMENT ON COLUMN reflected_visit.recon_id IS '이 행을 마지막으로 확인한 대조 [F-STT-04]';
COMMENT ON COLUMN reflected_visit.created_at IS '생성 시각';
COMMENT ON COLUMN reflected_visit.updated_at IS '최종 변경 시각';

-- 3.9  지자체의 도입 전 재배치 운영 기준 한 버전
CREATE TABLE relocation_standard (
    tenant_id                           varchar(3) NOT NULL,
    standard_version                    bigint NOT NULL,
    apply_start_date                    date NOT NULL,
    monthly_avg_visits                  numeric(9,2) NOT NULL,
    contract_fte                        numeric(7,2) NOT NULL,
    monthly_labor_cost                  bigint NOT NULL,
    copy_source                         varchar(10) NOT NULL,
    synced_at                           timestamptz DEFAULT now() NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_relocation_standard PRIMARY KEY (tenant_id, standard_version)
);
COMMENT ON TABLE relocation_standard IS '지자체의 도입 전 재배치 운영 기준 한 버전';
COMMENT ON COLUMN relocation_standard.tenant_id IS '지자체 번호 [F-STT-02~04]';
COMMENT ON COLUMN relocation_standard.standard_version IS '기준 버전. field-ops가 발급 [F-STT-02~04]';
COMMENT ON COLUMN relocation_standard.apply_start_date IS '적용 시작일(KST). 이 날짜부터 다음 버전의 시작 전날까지 유효 [F-STT-02~04]';
COMMENT ON COLUMN relocation_standard.monthly_avg_visits IS '도입 전 월평균 건수(방문 단위). 0이면 기준 미등록으로 봄 [F-STT-02~04]';
COMMENT ON COLUMN relocation_standard.contract_fte IS '계약 인력(FTE) [F-STT-02~04]';
COMMENT ON COLUMN relocation_standard.monthly_labor_cost IS '지자체 전체 월 계약 인건비(원) [F-STT-02~04]';
COMMENT ON COLUMN relocation_standard.copy_source IS '어디서 받았는지 [F-STT-03·04]';
COMMENT ON COLUMN relocation_standard.synced_at IS '갱신 시각 [F-STT-03·04]';
COMMENT ON COLUMN relocation_standard.created_at IS '생성 시각';
COMMENT ON COLUMN relocation_standard.updated_at IS '최종 변경 시각';

-- 3.10  일일 대조에서 지자체·구분·대상 일자 하나를 확인한 결과. 재구성 중 표시를 겸함
CREATE TABLE recon_run (
    recon_id                            bigint GENERATED ALWAYS AS IDENTITY NOT NULL,
    tenant_id                           varchar(3) NOT NULL,
    recon_kind                          varchar(16) NOT NULL,
    target_date                         date NOT NULL,
    batch_date                          date NOT NULL,
    trigger_reason                      varchar(20) NOT NULL,
    status                              varchar(12) NOT NULL,
    hold_expires_at                     timestamptz,
    source_count                        integer,
    before_count                        integer,
    after_count                         integer,
    source_quantity                     integer,
    before_quantity                     integer,
    after_quantity                      integer,
    is_adjusted                         boolean DEFAULT false NOT NULL,
    fail_reason                         varchar(20),
    finished_at                         timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_recon_run PRIMARY KEY (recon_id)
);
COMMENT ON TABLE recon_run IS '일일 대조에서 지자체·구분·대상 일자 하나를 확인한 결과. 재구성 중 표시를 겸함';
COMMENT ON COLUMN recon_run.recon_id IS '대조 번호 [F-STT-04]';
COMMENT ON COLUMN recon_run.tenant_id IS '지자체 번호 [F-STT-03·04]';
COMMENT ON COLUMN recon_run.recon_kind IS '대조 구분 [F-STT-03·04]';
COMMENT ON COLUMN recon_run.target_date IS '대상 일자(KST). 대여는 시작일, 재배치는 완료일, 두 정정 목록은 정정일, 운영 기준은 배치 날짜의 전날 [F-STT-03·04]';
COMMENT ON COLUMN recon_run.batch_date IS '이 확인을 한 일일 대조의 날짜(KST) [F-STT-04]';
COMMENT ON COLUMN recon_run.trigger_reason IS '대상에 든 이유 [F-STT-04]';
COMMENT ON COLUMN recon_run.status IS '진행 상태 [F-STT-03·04]';
COMMENT ON COLUMN recon_run.hold_expires_at IS '재구성 중 표시의 만료 시각. 시작부터 10분(안). 재구성 중일 때만 있음 [F-STT-03·04]';
COMMENT ON COLUMN recon_run.source_count IS '담당 서비스의 실제 수치. 대여는 유효 건수, 재배치는 완료 건수, 정정 목록은 그 목록의 건수, 운영 기준은 버전 수 [F-STT-04]';
COMMENT ON COLUMN recon_run.before_count IS '보정 전 통계 수치. 정정 목록은 끝까지 받은 목록의 건수, 운영 기준은 갖고 있던 버전 수 [F-STT-04]';
COMMENT ON COLUMN recon_run.after_count IS '보정 후 통계 수치. 완료한 대조에서는 실제 수치와 같음 [F-STT-04]';
COMMENT ON COLUMN recon_run.source_quantity IS '담당 서비스의 실제 이동 대수. 재배치만 [F-STT-04]';
COMMENT ON COLUMN recon_run.before_quantity IS '보정 전 이동 대수. 재배치만 [F-STT-04]';
COMMENT ON COLUMN recon_run.after_quantity IS '보정 후 이동 대수. 재배치만 [F-STT-04]';
COMMENT ON COLUMN recon_run.is_adjusted IS '보정 여부. 수치가 같아도 정정 때문에 다시 구성했으면 참 [F-STT-04]';
COMMENT ON COLUMN recon_run.fail_reason IS '실패 사유 [F-STT-04]';
COMMENT ON COLUMN recon_run.finished_at IS '대조 시각. 끝났을 때 [F-STT-04]';
COMMENT ON COLUMN recon_run.created_at IS '생성 시각';
COMMENT ON COLUMN recon_run.updated_at IS '최종 변경 시각';

-- 3.11  다음 일일 대조에서 다시 볼 지자체·구분·날짜
CREATE TABLE recon_pending (
    tenant_id                           varchar(3) NOT NULL,
    recon_kind                          varchar(16) NOT NULL,
    target_date                         date NOT NULL,
    pending_reason                      varchar(20) NOT NULL,
    requested_at                        timestamptz DEFAULT now() NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_recon_pending PRIMARY KEY (tenant_id, recon_kind, target_date)
);
COMMENT ON TABLE recon_pending IS '다음 일일 대조에서 다시 볼 지자체·구분·날짜';
COMMENT ON COLUMN recon_pending.tenant_id IS '지자체 번호 [F-STT-03·04]';
COMMENT ON COLUMN recon_pending.recon_kind IS '대조 구분. recon_run과 같은 값 [F-STT-03·04]';
COMMENT ON COLUMN recon_pending.target_date IS '다시 볼 대상 일자(KST). 최근 14일(안) 밖일 수 있음 [F-STT-03·04]';
COMMENT ON COLUMN recon_pending.pending_reason IS '남은 이유. 다음 대조의 trigger_reason이 됨 [F-STT-03·04]';
COMMENT ON COLUMN recon_pending.requested_at IS '처음 남긴 시각 [F-STT-03·04]';
COMMENT ON COLUMN recon_pending.created_at IS '생성 시각';
COMMENT ON COLUMN recon_pending.updated_at IS '최종 변경 시각';

-- 3.12  지자체를 원천별로 일일 대조 대상에 두는지와 대조 마감 결과
CREATE TABLE recon_scope (
    tenant_id                           varchar(3) NOT NULL,
    source_service                      varchar(10) NOT NULL,
    scope_status                        varchar(16) DEFAULT 'ACTIVE' NOT NULL,
    closing_date                        date,
    last_done_date                      date,
    last_batch_date                     date,
    fail_streak                         integer DEFAULT 0 NOT NULL,
    closed_at                           timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_recon_scope PRIMARY KEY (tenant_id, source_service)
);
COMMENT ON TABLE recon_scope IS '지자체를 원천별로 일일 대조 대상에 두는지와 대조 마감 결과';
COMMENT ON COLUMN recon_scope.tenant_id IS '지자체 번호 [F-STT-04]';
COMMENT ON COLUMN recon_scope.source_service IS '원천. 대여 쪽과 재배치·운영 기준 쪽을 따로 마감 [F-STT-04]';
COMMENT ON COLUMN recon_scope.scope_status IS '대조 대상 상태 [F-STT-04]';
COMMENT ON COLUMN recon_scope.closing_date IS '원천이 ''대조 마감'' 표시와 함께 준 마감 날짜 [F-STT-04]';
COMMENT ON COLUMN recon_scope.last_done_date IS '원천이 응답해 대조를 마친 가장 늦은 대상 일자 [F-STT-04]';
COMMENT ON COLUMN recon_scope.last_batch_date IS '응답 여부를 마지막으로 기록한 일일 대조의 날짜 [F-STT-04]';
COMMENT ON COLUMN recon_scope.fail_streak IS '연속으로 응답하지 않은 일일 대조 횟수. 응답하면 0 [F-STT-04]';
COMMENT ON COLUMN recon_scope.closed_at IS '대상에서 뺀 시각. 대조 완료 시각 또는 무응답 제외 시각 [F-STT-04]';
COMMENT ON COLUMN recon_scope.created_at IS '생성 시각';
COMMENT ON COLUMN recon_scope.updated_at IS '최종 변경 시각';

-- 02  유일 제약과 검사 제약

-- tenant_snapshot
ALTER TABLE tenant_snapshot
    ADD CONSTRAINT ck_tenant_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식
ALTER TABLE tenant_snapshot
    ADD CONSTRAINT ck_tenant_status CHECK (
        (current_status IS NULL AND applied_no IS NULL AND applied_at IS NULL AND latest_change_no IS NULL) OR (current_status IS NOT NULL AND current_status IN ('REGISTERED','READY','ACTIVE','PAUSED','ENDED') AND applied_no IS NOT NULL AND applied_no >= 1 AND applied_at IS NOT NULL AND latest_change_no IS NOT NULL AND latest_change_no >= applied_no)
    );  -- 상태를 받기 전에는 상태 칸이 모두 비고, 받은 뒤에는 모두 참. 최신 변경 번호는 현재 적용 번호보다 작지 않음
ALTER TABLE tenant_snapshot
    ADD CONSTRAINT ck_tenant_schedule CHECK (
        (reservation_no IS NULL AND scheduled_status IS NULL AND scheduled_at IS NULL) OR (current_status IS NOT NULL AND reservation_no IS NOT NULL AND scheduled_status IS NOT NULL AND scheduled_status IN ('REGISTERED','READY','ACTIVE','PAUSED','ENDED') AND scheduled_at IS NOT NULL)
    );  -- 예정 칸은 함께 있거나 함께 빔. 유효 예정은 한 건
ALTER TABLE tenant_snapshot
    ADD CONSTRAINT ck_tenant_name CHECK (
        (tenant_name IS NULL) = (info_change_no IS NULL)
    );  -- 이름과 정보 변경 번호는 함께 있음
ALTER TABLE tenant_snapshot
    ADD CONSTRAINT ck_tenant_confirmed CHECK (
        history_confirmed_no >= 0 AND (history_confirmed_no = 0 OR (applied_no IS NOT NULL AND history_confirmed_no <= applied_no))
    );  -- 이력 확인 번호는 현재 적용 번호를 넘지 않음
ALTER TABLE tenant_snapshot
    ADD CONSTRAINT ck_tenant_listed CHECK (
        (first_active_date IS NULL OR is_listed) AND (current_status IS DISTINCT FROM 'ACTIVE' OR is_listed)
    );  -- 첫 활성일이 있거나 지금 활성이면 목록에 있음

-- tenant_status_history
ALTER TABLE tenant_status_history
    ADD CONSTRAINT uq_thist_chain UNIQUE (tenant_id, prev_applied_no);  -- 한 적용 뒤에 이어지는 적용은 하나
CREATE UNIQUE INDEX uq_thist_first ON tenant_status_history (tenant_id)
    WHERE prev_applied_no IS NULL;  -- 등록은 지자체당 한 건
ALTER TABLE tenant_status_history
    ADD CONSTRAINT ck_thist_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식
ALTER TABLE tenant_status_history
    ADD CONSTRAINT ck_thist_chain CHECK (
        status IN ('REGISTERED','READY','ACTIVE','PAUSED','ENDED') AND applied_no >= 1 AND (prev_applied_no IS NULL OR prev_applied_no < applied_no) AND (prev_applied_no IS NULL) = (status = 'REGISTERED')
    );  -- 직전 번호가 없는 것은 등록뿐이고 직전은 항상 더 작음
ALTER TABLE tenant_status_history
    ADD CONSTRAINT ck_thist_source CHECK (
        history_source IN ('EVENT','LOOKUP')
    );  -- 허용된 값만 저장

-- tenant_active_period
CREATE UNIQUE INDEX uq_period_open ON tenant_active_period (tenant_id)
    WHERE end_date IS NULL;  -- 지자체당 열린 구간 하나. 활성 재통지로 다시 열지 않음
ALTER TABLE tenant_active_period
    ADD CONSTRAINT uq_period_opened UNIQUE (tenant_id, opened_applied_no);  -- 같은 적용 확정으로 구간을 두 번 열지 않음
ALTER TABLE tenant_active_period
    ADD CONSTRAINT ck_period_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식
ALTER TABLE tenant_active_period
    ADD CONSTRAINT ck_period_range CHECK (
        (end_date IS NULL) = (closed_applied_no IS NULL) AND (end_date IS NULL OR end_date >= start_date) AND (closed_applied_no IS NULL OR closed_applied_no > opened_applied_no)
    );  -- 종료일과 닫은 번호는 함께 있고 시작보다 앞서지 않음

-- usage_daily
ALTER TABLE usage_daily
    ADD CONSTRAINT ck_usage_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식
ALTER TABLE usage_daily
    ADD CONSTRAINT ck_usage_count CHECK (
        rental_count >= 0 AND (unique_users IS NULL OR (unique_users >= 0 AND unique_users <= rental_count))
    );  -- 건수는 음수가 아니고 실이용자 수는 대여 건수를 넘지 않음

-- daily_user
ALTER TABLE daily_user
    ADD CONSTRAINT ck_duser_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식
ALTER TABLE daily_user
    ADD CONSTRAINT ck_duser_key CHECK (
        octet_length(anon_key) = 32
    );  -- 해시 길이

-- reflected_rental
ALTER TABLE reflected_rental
    ADD CONSTRAINT ck_rrental_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식
ALTER TABLE reflected_rental
    ADD CONSTRAINT ck_rrental_owner CHECK (
        left(rental_id, 4) = tenant_id || '-'
    );  -- 대여 번호의 지자체와 행의 지자체가 같음
ALTER TABLE reflected_rental
    ADD CONSTRAINT ck_rrental_source CHECK (
        reflect_source IN ('EVENT','RECON')
    );  -- 허용된 값만 저장

-- relocation_daily
ALTER TABLE relocation_daily
    ADD CONSTRAINT ck_reloc_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식
ALTER TABLE relocation_daily
    ADD CONSTRAINT ck_reloc_count CHECK (
        visit_count >= 0 AND moved_bike_count >= 0 AND (visit_count > 0 OR moved_bike_count = 0)
    );  -- 건수와 대수는 음수가 아니고 방문 없이 이동 대수만 있지 않음

-- reflected_visit
ALTER TABLE reflected_visit
    ADD CONSTRAINT ck_rvisit_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식
ALTER TABLE reflected_visit
    ADD CONSTRAINT ck_rvisit_value CHECK (
        moved_bike_count >= 0 AND reflect_source IN ('EVENT','RECON')
    );  -- 대수는 음수가 아니고 허용된 값만 저장

-- relocation_standard
ALTER TABLE relocation_standard
    ADD CONSTRAINT ck_standard_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식
ALTER TABLE relocation_standard
    ADD CONSTRAINT ck_standard_value CHECK (
        standard_version >= 1 AND monthly_avg_visits >= 0 AND contract_fte >= 0 AND monthly_labor_cost >= 0 AND copy_source IN ('EVENT','RECON')
    );  -- 기준값의 범위와 허용된 값

-- recon_run
ALTER TABLE recon_run
    ADD CONSTRAINT uq_recon_batch UNIQUE (tenant_id, recon_kind, target_date, batch_date);  -- 같은 날 스케줄이 두 pod에서 돌아도 대상 하나는 한 번만 확인. 실행 잠금(ShedLock)이 풀린 뒤 다시 돌 때를 막음
CREATE UNIQUE INDEX uq_recon_hold ON recon_run (tenant_id, recon_kind, target_date)
    WHERE status = 'REBUILDING';  -- 지자체·구분·날짜에 재구성 중 표시는 하나. 이벤트가 보류 여부를 여기서 확인
ALTER TABLE recon_run
    ADD CONSTRAINT ck_recon_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식
ALTER TABLE recon_run
    ADD CONSTRAINT ck_recon_kind CHECK (
        recon_kind IN ('RENTAL','RELOCATION','STANDARD','RESEND_LIST','UNUSED_LIST') AND trigger_reason IN ('DAILY','RETRY','CORRECTION_RESEND','UNUSED_CORRECTION','LATE_EVENT') AND target_date <= batch_date
    );  -- 허용된 값만 저장하고 미래 날짜를 대조하지 않음
ALTER TABLE recon_run
    ADD CONSTRAINT ck_recon_status CHECK (
        status IN ('REBUILDING','DONE','FAILED') AND (status = 'REBUILDING') = (hold_expires_at IS NOT NULL) AND (status = 'REBUILDING') = (finished_at IS NULL) AND (status <> 'REBUILDING' OR recon_kind IN ('RENTAL','RELOCATION'))
    );  -- 재구성 중일 때만 만료 시각이 있고 끝난 시각이 빔. 보류는 대여와 재배치에만 있음
ALTER TABLE recon_run
    ADD CONSTRAINT ck_recon_result CHECK (
        (status <> 'DONE' OR (source_count IS NOT NULL AND before_count IS NOT NULL AND after_count IS NOT NULL AND after_count = source_count)) AND (status = 'FAILED') = (fail_reason IS NOT NULL) AND (fail_reason IS NULL OR fail_reason IN ('NO_RESPONSE','PARTIAL_LIST','COUNT_MISMATCH','HOLD_EXPIRED')) AND (status = 'DONE' OR NOT is_adjusted)
    );  -- 끝난 대조는 수치가 모두 있고 보정 뒤 수치가 원본과 같음. 실패에는 사유가 있고 보정은 완료에만
ALTER TABLE recon_run
    ADD CONSTRAINT ck_recon_quantity CHECK (
        (recon_kind = 'RELOCATION' OR (source_quantity IS NULL AND before_quantity IS NULL AND after_quantity IS NULL)) AND (recon_kind <> 'RELOCATION' OR status <> 'DONE' OR (source_quantity IS NOT NULL AND before_quantity IS NOT NULL AND after_quantity IS NOT NULL AND after_quantity = source_quantity))
    );  -- 이동 대수는 재배치에만 있고 끝난 재배치 대조에는 모두 있음
ALTER TABLE recon_run
    ADD CONSTRAINT ck_recon_nonneg CHECK (
        COALESCE(source_count, 0) >= 0 AND COALESCE(before_count, 0) >= 0 AND COALESCE(after_count, 0) >= 0 AND COALESCE(source_quantity, 0) >= 0 AND COALESCE(before_quantity, 0) >= 0 AND COALESCE(after_quantity, 0) >= 0
    );  -- 수치는 음수가 아님

-- recon_pending
ALTER TABLE recon_pending
    ADD CONSTRAINT ck_pending_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식
ALTER TABLE recon_pending
    ADD CONSTRAINT ck_pending_kind CHECK (
        recon_kind IN ('RENTAL','RELOCATION','STANDARD','RESEND_LIST','UNUSED_LIST') AND pending_reason IN ('RETRY','CORRECTION_RESEND','UNUSED_CORRECTION','LATE_EVENT')
    );  -- 허용된 값만 저장

-- recon_scope
ALTER TABLE recon_scope
    ADD CONSTRAINT ck_scope_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식
ALTER TABLE recon_scope
    ADD CONSTRAINT ck_scope_status CHECK (
        source_service IN ('RENTAL','FIELD_OPS') AND scope_status IN ('ACTIVE','COMPLETED','NO_RESPONSE') AND fail_streak >= 0 AND (scope_status = 'ACTIVE') = (closed_at IS NULL)
    );  -- 허용된 값만 저장하고 대상에서 뺀 행에만 뺀 시각이 있음
ALTER TABLE recon_scope
    ADD CONSTRAINT ck_scope_evidence CHECK (
        (scope_status <> 'COMPLETED' OR (closing_date IS NOT NULL AND last_done_date IS NOT NULL AND last_done_date >= closing_date)) AND (scope_status <> 'NO_RESPONSE' OR (closing_date IS NULL AND fail_streak > 0))
    );  -- 대조 완료는 마감 날짜를 받고 그 날짜까지 대조를 마친 경우뿐. 무응답 제외는 마감 날짜를 받지 못한 경우뿐

-- 03  외래 키(같은 스키마 안에서만)

ALTER TABLE tenant_status_history
    ADD CONSTRAINT fk_tenant_status_history_tenant_snapshot FOREIGN KEY (tenant_id)
    REFERENCES tenant_snapshot (tenant_id);  -- 사본 없는 이력이 생기지 않음
ALTER TABLE tenant_active_period
    ADD CONSTRAINT fk_tenant_active_period_tenant_status_history FOREIGN KEY (tenant_id, opened_applied_no)
    REFERENCES tenant_status_history (tenant_id, applied_no);  -- 이력 없는 구간이 생기지 않음
ALTER TABLE reflected_rental
    ADD CONSTRAINT fk_reflected_rental_recon_run FOREIGN KEY (recon_id)
    REFERENCES recon_run (recon_id) ON DELETE SET NULL;  -- 확인한 대조를 가리킴. 대조 이력을 지워도 행은 남음
ALTER TABLE reflected_visit
    ADD CONSTRAINT fk_reflected_visit_recon_run FOREIGN KEY (recon_id)
    REFERENCES recon_run (recon_id) ON DELETE SET NULL;  -- 확인한 대조를 가리킴. 대조 이력을 지워도 행은 남음

-- 04  색인

CREATE INDEX ix_period_tenant ON tenant_active_period (tenant_id, start_date);  -- 조회 기간과 겹치는 구간 찾기(F-STT-02 3단계)
CREATE INDEX ix_usage_date ON usage_daily (use_date);  -- 전국 합계와 전체 지자체 목록을 날짜 범위로 읽기(F-STT-01)
CREATE INDEX ix_duser_date ON daily_user (use_date, anon_key);  -- 전국 중복 제거와 2년 지난 날짜의 파기
CREATE INDEX ix_rrental_day ON reflected_rental (tenant_id, start_date)
    WHERE is_counted;  -- 그날 유효 건수 다시 세기
CREATE INDEX ix_rrental_purge ON reflected_rental (start_date);  -- 보관 기간이 지난 행 지우기
CREATE INDEX ix_reloc_date ON relocation_daily (work_date);  -- 전국 합계와 전체 지자체 목록을 날짜 범위로 읽기(F-STT-02)
CREATE INDEX ix_rvisit_day ON reflected_visit (tenant_id, work_date)
    WHERE is_counted;  -- 그날 실적 다시 세기
CREATE INDEX ix_rvisit_purge ON reflected_visit (work_date);  -- 보관 기간이 지난 행 지우기
CREATE INDEX ix_standard_effective ON relocation_standard (tenant_id, apply_start_date, standard_version);  -- 그 날짜에 유효한 기준 찾기. 적용 시작일이 그 날짜 이하인 것 중 최신 버전(F-STT-02 3단계)
CREATE INDEX ix_recon_batch_date ON recon_run (batch_date);  -- 보관 기간이 지난 이력 지우기
CREATE INDEX ix_scope_active ON recon_scope (source_service)
    WHERE scope_status = 'ACTIVE';  -- 오늘 대조할 지자체 찾기

-- 05  공통 테이블(공통 API·DB 규격 10장). 쓰지 않는 공통 테이블은 만들지 않는다(Statistics_ERD.md 5장).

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

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON tenant_snapshot
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON tenant_status_history
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON tenant_active_period
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON usage_daily
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON daily_user
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON reflected_rental
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON relocation_daily
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON reflected_visit
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON relocation_standard
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON recon_run
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON recon_pending
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON recon_scope
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();

COMMIT;
