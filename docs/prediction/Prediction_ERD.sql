-- 모두타 데이터베이스 설계안 · PostgreSQL
-- 사용법   새 DB 또는 비어 있는 대상 스키마에서 파일 전체를 단독으로 실행한다.
-- 주의     현재 운영 중인 DB의 변경 스크립트로 사용하지 않는다.
-- 범위     데이터 삭제, 계정 발급, 권한 부여, 외부 서비스 호출은 포함하지 않는다.
--          애플리케이션은 서비스 전용 계정(r001_prediction_app)과 이 스키마만 사용한다.

BEGIN;

-- 모두타   /   Prediction · 예측(지역 001 예시)   /   r001_prediction
-- 기준  Prediction_ERD.md · 공통 API·DB 규격 5·7·10장
-- 업무 24개, 공통 1개(outbox_event). 다른 서비스의 번호는 참조값으로만 저장한다.
-- 같은 이름의 테이블이 이미 있으면 실패한다.

CREATE SCHEMA IF NOT EXISTS r001_prediction;
SET LOCAL search_path TO r001_prediction;

-- 01  업무 테이블

-- 3.1  대여소 한 곳의 사본. 예측 대상 대여소를 고르는 기준
CREATE TABLE station_copy (
    station_id                          varchar(40) NOT NULL,
    latitude                            numeric(10,7) NOT NULL,
    longitude                           numeric(10,7) NOT NULL,
    rack_count                          integer NOT NULL,
    status                              varchar(16) NOT NULL,
    station_version                     bigint NOT NULL,
    station_name                        text,
    changed_at                          timestamptz DEFAULT now() NOT NULL,
    center_id                           varchar(40),
    station_no                          text,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_station_copy PRIMARY KEY (station_id)
);
COMMENT ON TABLE station_copy IS '대여소 한 곳의 사본. 예측 대상 대여소를 고르는 기준';
COMMENT ON COLUMN station_copy.station_id IS '대여소 번호. station이 발급 [F-PRD-01·03·04·05·07]';
COMMENT ON COLUMN station_copy.latitude IS '위도 [F-PRD-04·07]';
COMMENT ON COLUMN station_copy.longitude IS '경도 [F-PRD-04·07]';
COMMENT ON COLUMN station_copy.rack_count IS '거치대 수. 갱신 입력의 수용량이고 재고 기준 검증의 상한 [F-PRD-04·05·07]';
COMMENT ON COLUMN station_copy.status IS '대여소 운영 상태. 운영만 예측 대상(R-PRD-01) [F-PRD-01·04·05·07]';
COMMENT ON COLUMN station_copy.station_version IS '반영한 대여소 버전 [F-PRD-04·07]';
COMMENT ON COLUMN station_copy.station_name IS '대여소 이름 원문. station 원본(text)과 같은 길이로 두고 자르지 않음(Station D-STN-34). 대여소 기준정보 파일에만 씀. EV-STN-01과 API-STN-16의 stationName [F-PRD-04·07·08]';
COMMENT ON COLUMN station_copy.changed_at IS '이 버전의 변경 적용 시각. EV-STN-01과 API-STN-16의 changedAt [F-PRD-04·07·08]';
COMMENT ON COLUMN station_copy.center_id IS '담당 센터 번호. field-ops가 정함. API-FOP-40의 센터별 담당 대여소 목록으로 맞추고, 모르면 NULL(D-PRD-33) [F-PRD-01·05·08]';
COMMENT ON COLUMN station_copy.station_no IS '대여소 공개 자료 번호. API-ITG-11의 stationNo. 확인된 번호가 없으면 NULL. 대여소 기준정보 파일에만 씀(D-PRD-23) [F-PRD-08]';
COMMENT ON COLUMN station_copy.created_at IS '생성 시각';
COMMENT ON COLUMN station_copy.updated_at IS '최종 변경 시각';

-- 3.2  이 지자체의 현재 상태와 남은 예정 한 건
CREATE TABLE tenant_snapshot (
    singleton_id                        smallint DEFAULT 1 NOT NULL,
    current_status                      varchar(16) NOT NULL,
    is_refresh_target                   boolean NOT NULL,
    applied_no                          bigint NOT NULL,
    applied_at                          timestamptz NOT NULL,
    latest_change_no                    bigint NOT NULL,
    reservation_no                      bigint,
    scheduled_status                    varchar(16),
    scheduled_at                        timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_tenant_snapshot PRIMARY KEY (singleton_id)
);
COMMENT ON TABLE tenant_snapshot IS '이 지자체의 현재 상태와 남은 예정 한 건';
COMMENT ON COLUMN tenant_snapshot.singleton_id IS '지역 안의 단일 사본 표시. 항상 1 [F-PRD-04·05·07]';
COMMENT ON COLUMN tenant_snapshot.current_status IS '적용 확정된 현재 상태 [F-PRD-04·05·07]';
COMMENT ON COLUMN tenant_snapshot.is_refresh_target IS '현재 상태의 예측 갱신 판정값. 활성·운영 중지면 참(R-PRD-01) [F-PRD-01·05]';
COMMENT ON COLUMN tenant_snapshot.applied_no IS '현재 적용 번호 [F-PRD-04·07]';
COMMENT ON COLUMN tenant_snapshot.applied_at IS '현재 상태가 적용된 시각 [F-PRD-04]';
COMMENT ON COLUMN tenant_snapshot.latest_change_no IS '예정 등록·교체·취소를 포함한 최신 변경 번호 [F-PRD-04·07]';
COMMENT ON COLUMN tenant_snapshot.reservation_no IS '남은 예정의 예약 번호 [F-PRD-04·07]';
COMMENT ON COLUMN tenant_snapshot.scheduled_status IS '예정 상태. 예측 대상 판정에는 쓰지 않음 [F-PRD-04·07]';
COMMENT ON COLUMN tenant_snapshot.scheduled_at IS '예정의 적용 시각 [F-PRD-04·07]';
COMMENT ON COLUMN tenant_snapshot.created_at IS '생성 시각';
COMMENT ON COLUMN tenant_snapshot.updated_at IS '최종 변경 시각';

-- 3.3  하루 한 번 사본 대조의 실행 한 번
CREATE TABLE copy_sync_run (
    sync_date                           date NOT NULL,
    attempt_no                          integer NOT NULL,
    started_at                          timestamptz NOT NULL,
    finished_at                         timestamptz,
    result                              varchar(16),
    fixed_station_count                 integer DEFAULT 0 NOT NULL,
    tenant_result                       varchar(16),
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_copy_sync_run PRIMARY KEY (sync_date, attempt_no)
);
COMMENT ON TABLE copy_sync_run IS '하루 한 번 사본 대조의 실행 한 번';
COMMENT ON COLUMN copy_sync_run.sync_date IS '대조 날짜(한국 시간) [F-PRD-07]';
COMMENT ON COLUMN copy_sync_run.attempt_no IS '그날의 시도 순번. 끝내지 못해 1시간(안) 뒤 다시 하면 2 [F-PRD-07]';
COMMENT ON COLUMN copy_sync_run.started_at IS '대조 시각 [F-PRD-07]';
COMMENT ON COLUMN copy_sync_run.finished_at IS '끝난 시각. 진행 중이면 NULL [F-PRD-07]';
COMMENT ON COLUMN copy_sync_run.result IS '대여소 대조 결과. 진행 중이면 NULL [F-PRD-07]';
COMMENT ON COLUMN copy_sync_run.fixed_station_count IS '고친 대여소 수 [F-PRD-07]';
COMMENT ON COLUMN copy_sync_run.tenant_result IS '지자체 상태 대조 결과. tenant에 묻기 전이면 NULL [F-PRD-07]';
COMMENT ON COLUMN copy_sync_run.created_at IS '생성 시각';
COMMENT ON COLUMN copy_sync_run.updated_at IS '최종 변경 시각';

-- 3.4  대여소의 최신 재고
CREATE TABLE station_stock (
    station_id                          varchar(40) NOT NULL,
    stock_count                         integer NOT NULL,
    stock_seq                           bigint NOT NULL,
    changed_at                          timestamptz NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_station_stock PRIMARY KEY (station_id)
);
COMMENT ON TABLE station_stock IS '대여소의 최신 재고';
COMMENT ON COLUMN station_stock.station_id IS '대여소 번호. 대여소 사본에 없어도 저장(F-PRD-03 E1) [F-PRD-01·03·05]';
COMMENT ON COLUMN station_stock.stock_count IS '대여 가능 자전거 수 [F-PRD-01·03·05]';
COMMENT ON COLUMN station_stock.stock_seq IS '반영한 가장 큰 재고 차수. rental이 대여소마다 올림 [F-PRD-03]';
COMMENT ON COLUMN station_stock.changed_at IS '그 차수로 바뀐 시각 [F-PRD-01·03]';
COMMENT ON COLUMN station_stock.created_at IS '생성 시각';
COMMENT ON COLUMN station_stock.updated_at IS '최종 변경 시각';

-- 3.5  대여소 재고가 바뀐 때와 값
CREATE TABLE stock_history (
    station_id                          varchar(40) NOT NULL,
    stock_seq                           bigint NOT NULL,
    stock_count                         integer NOT NULL,
    changed_at                          timestamptz NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_stock_history PRIMARY KEY (station_id, stock_seq)
);
COMMENT ON TABLE stock_history IS '대여소 재고가 바뀐 때와 값';
COMMENT ON COLUMN stock_history.station_id IS '대여소 번호 [F-PRD-03·05]';
COMMENT ON COLUMN stock_history.stock_seq IS '재고 차수 [F-PRD-03]';
COMMENT ON COLUMN stock_history.stock_count IS '그 차수의 대여 가능 자전거 수 [F-PRD-03·05]';
COMMENT ON COLUMN stock_history.changed_at IS '바뀐 시각. 다시 보낸 것도 처음 바뀐 시각 [F-PRD-03·05]';
COMMENT ON COLUMN stock_history.created_at IS '생성 시각';
COMMENT ON COLUMN stock_history.updated_at IS '최종 변경 시각';

-- 3.6  대여소에서 대여가 시작되거나 반납된 일 한 건
CREATE TABLE usage_event (
    rental_id                           varchar(40) NOT NULL,
    usage_type                          varchar(8) NOT NULL,
    station_id                          varchar(40) NOT NULL,
    occurred_at                         timestamptz NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_usage_event PRIMARY KEY (rental_id, usage_type)
);
COMMENT ON TABLE usage_event IS '대여소에서 대여가 시작되거나 반납된 일 한 건';
COMMENT ON COLUMN usage_event.rental_id IS '대여 번호. rental이 발급 [F-PRD-03]';
COMMENT ON COLUMN usage_event.usage_type IS '종류 [F-PRD-03·05]';
COMMENT ON COLUMN usage_event.station_id IS '대여를 시작한 대여소 또는 반납 대여소 [F-PRD-03·05]';
COMMENT ON COLUMN usage_event.occurred_at IS '대여 시작 시각 또는 반납 확정 시각 [F-PRD-03·05]';
COMMENT ON COLUMN usage_event.created_at IS '생성 시각';
COMMENT ON COLUMN usage_event.updated_at IS '최종 변경 시각';

-- 3.7  field-ops가 보낸 대여소 방문 한 번의 정상 배치·수거 확정 대수
CREATE TABLE relocation_done (
    visit_id                            varchar(40) NOT NULL,
    station_id                          varchar(40) NOT NULL,
    completed_at                        timestamptz NOT NULL,
    deployed_qty                        integer NOT NULL,
    collected_qty                       integer NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_relocation_done PRIMARY KEY (visit_id)
);
COMMENT ON TABLE relocation_done IS 'field-ops가 보낸 대여소 방문 한 번의 정상 배치·수거 확정 대수';
COMMENT ON COLUMN relocation_done.visit_id IS '방문 번호. field-ops가 발급 [F-PRD-03]';
COMMENT ON COLUMN relocation_done.station_id IS '대여소 번호 [F-PRD-03·05]';
COMMENT ON COLUMN relocation_done.completed_at IS '대여소 작업 완료 시각 [F-PRD-03·05]';
COMMENT ON COLUMN relocation_done.deployed_qty IS '정상 배치 확정 대수 [F-PRD-03·05]';
COMMENT ON COLUMN relocation_done.collected_qty IS '정상 수거 확정 대수 [F-PRD-03·05]';
COMMENT ON COLUMN relocation_done.created_at IS '생성 시각';
COMMENT ON COLUMN relocation_done.updated_at IS '최종 변경 시각';

-- 3.8  이 지자체의 예측 갱신에서 API를 가리지 않는 값
CREATE TABLE prediction_state (
    singleton_id                        smallint DEFAULT 1 NOT NULL,
    last_truck_saved_base_at            timestamptz,
    is_full_plan_needed                 boolean DEFAULT false NOT NULL,
    collect_started_at                  timestamptz DEFAULT now() NOT NULL,
    forecast_error_alert_date           date,
    station_master_alert_date           date,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_prediction_state PRIMARY KEY (singleton_id)
);
COMMENT ON TABLE prediction_state IS '이 지자체의 예측 갱신에서 API를 가리지 않는 값';
COMMENT ON COLUMN prediction_state.singleton_id IS '지역 안의 단일 행 표시. 항상 1 [F-PRD-01·05·06]';
COMMENT ON COLUMN prediction_state.last_truck_saved_base_at IS '재고 기준이나 트럭 목표를 마지막으로 저장한 회차의 예측 기준 시각. 시민 지도의 마지막 갱신 시각. 저장한 적이 없으면 NULL(D-PRD-42) [F-PRD-01·05·06]';
COMMENT ON COLUMN prediction_state.is_full_plan_needed IS '다음 회차에 전체 계획을 다시 요청해야 하는지(F-PRD-05 E5·E6). 나머지 조건은 회차를 시작할 때 계산함(D-PRD-34) [F-PRD-05]';
COMMENT ON COLUMN prediction_state.collect_started_at IS '이용 기록을 모으기 시작한 시각. 구간 시작이 이보다 앞서면 그 구간의 건수는 0이 아니라 빈 값(null)으로 보냄(D-PRD-20). 소비 지연으로 비우는 것은 refresh_run.is_usage_lagged(D-PRD-27) [F-PRD-05]';
COMMENT ON COLUMN prediction_state.forecast_error_alert_date IS '예측 오차 자료의 내보내기 실패로 운영 경보를 마지막으로 보낸 날(한국 날짜). 보낸 적이 없으면 NULL(D-PRD-36) [F-PRD-08]';
COMMENT ON COLUMN prediction_state.station_master_alert_date IS '대여소 기준정보 파일의 내보내기 실패로 운영 경보를 마지막으로 보낸 날(한국 날짜). 보낸 적이 없으면 NULL(D-PRD-36) [F-PRD-08]';
COMMENT ON COLUMN prediction_state.created_at IS '생성 시각';
COMMENT ON COLUMN prediction_state.updated_at IS '최종 변경 시각';

-- 3.9  예측 갱신 한 회차. 세 호출이 함께 쓰는 값
CREATE TABLE refresh_run (
    base_at                             timestamptz NOT NULL,
    status                              varchar(16) DEFAULT 'RUNNING' NOT NULL,
    reason                              varchar(24),
    snapshot_at                         timestamptz,
    input_station_count                 integer DEFAULT 0 NOT NULL,
    omitted_station_count               integer DEFAULT 0 NOT NULL,
    no_ops_center_count                 integer DEFAULT 0 NOT NULL,
    is_usage_lagged                     boolean DEFAULT false NOT NULL,
    started_at                          timestamptz NOT NULL,
    finished_at                         timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_refresh_run PRIMARY KEY (base_at)
);
COMMENT ON TABLE refresh_run IS '예측 갱신 한 회차. 세 호출이 함께 쓰는 값';
COMMENT ON COLUMN refresh_run.base_at IS '예측 기준 시각. 분 단위 경계 [F-PRD-01·02·05·06]';
COMMENT ON COLUMN refresh_run.status IS '회차 상태. API마다의 성공과 실패는 refresh_call에 있음 [F-PRD-02·05]';
COMMENT ON COLUMN refresh_run.reason IS '건너뜀 사유 [F-PRD-02·05]';
COMMENT ON COLUMN refresh_run.snapshot_at IS '입력을 모으는 시각. 재고와 이용 건수를 센 끝(제외). 예측 기준 시각 2분 전(D-PRD-19) [F-PRD-05]';
COMMENT ON COLUMN refresh_run.input_station_count IS '갱신 입력에 넣은 대여소 수. 세 요청이 같음 [F-PRD-02·05]';
COMMENT ON COLUMN refresh_run.omitted_station_count IS '담당 센터를 몰라 입력에서 뺀 대여소 수(D-PRD-33) [F-PRD-02·05]';
COMMENT ON COLUMN refresh_run.no_ops_center_count IS '''현황 없음''으로 보낸 센터 수 [F-PRD-02·05]';
COMMENT ON COLUMN refresh_run.is_usage_lagged IS '이용 이벤트(EV-RNT-01·03) 소비가 입력을 모으는 시각까지 따라오지 못해 모든 대여소의 직전 10·30·60분 건수를 빈 값(null)으로 보낸 회차인지(D-PRD-27) [F-PRD-02·05]';
COMMENT ON COLUMN refresh_run.started_at IS '회차를 잡은 시각. 예측 기준 시각 2분 30초(안) 전(D-PRD-19) [F-PRD-02·05]';
COMMENT ON COLUMN refresh_run.finished_at IS '세 호출이 모두 끝나 회차를 닫은 시각. 진행 중이면 NULL [F-PRD-02·05]';
COMMENT ON COLUMN refresh_run.created_at IS '생성 시각';
COMMENT ON COLUMN refresh_run.updated_at IS '최종 변경 시각';

-- 3.10  회차에서 빠진 대여소나 센터 한 건과 사유
CREATE TABLE refresh_omission (
    omission_id                         bigint GENERATED ALWAYS AS IDENTITY NOT NULL,
    base_at                             timestamptz NOT NULL,
    stage                               varchar(8) NOT NULL,
    api_type                            varchar(16),
    reason                              varchar(24) NOT NULL,
    center_id                           varchar(40),
    station_id                          varchar(40),
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_refresh_omission PRIMARY KEY (omission_id)
);
COMMENT ON TABLE refresh_omission IS '회차에서 빠진 대여소나 센터 한 건과 사유';
COMMENT ON COLUMN refresh_omission.omission_id IS '내부 순번 [F-PRD-01·02·05]';
COMMENT ON COLUMN refresh_omission.base_at IS '예측 기준 시각 [F-PRD-01·02·05]';
COMMENT ON COLUMN refresh_omission.stage IS '빠진 단계 [F-PRD-01·02·05]';
COMMENT ON COLUMN refresh_omission.api_type IS '어느 예측 API의 응답에서 빠졌는지. 세 요청이 함께 쓰는 입력을 만들 때 빠진 것은 NULL [F-PRD-01·02·05]';
COMMENT ON COLUMN refresh_omission.reason IS '빠진 사유 [F-PRD-01·02·05]';
COMMENT ON COLUMN refresh_omission.center_id IS '센터 번호. 센터 단위로 빠졌거나 대여소가 속한 센터를 알 때 [F-PRD-05]';
COMMENT ON COLUMN refresh_omission.station_id IS '대여소 번호. 센터 단위 누락이면 NULL [F-PRD-01·05]';
COMMENT ON COLUMN refresh_omission.created_at IS '생성 시각';
COMMENT ON COLUMN refresh_omission.updated_at IS '최종 변경 시각';

-- 3.11  회차마다 field-ops가 답한 센터 한 곳의 운행 현황
CREATE TABLE ops_snapshot (
    center_id                           varchar(40) NOT NULL,
    base_at                             timestamptz NOT NULL,
    snapshot_at                         timestamptz NOT NULL,
    received_at                         timestamptz NOT NULL,
    is_stale                            boolean DEFAULT false NOT NULL,
    fieldops_plan_version               bigint NOT NULL,
    active_vehicle_count                integer NOT NULL,
    normal_load                         integer NOT NULL,
    broken_load                         integer NOT NULL,
    free_capacity                       integer NOT NULL,
    manual_recovery_vehicle_count       integer DEFAULT 0 NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_ops_snapshot PRIMARY KEY (center_id, base_at)
);
COMMENT ON TABLE ops_snapshot IS '회차마다 field-ops가 답한 센터 한 곳의 운행 현황';
COMMENT ON COLUMN ops_snapshot.center_id IS '센터 번호. bike의 정비센터 번호를 field-ops와 함께 씀 [F-PRD-05]';
COMMENT ON COLUMN ops_snapshot.base_at IS '이 현황을 쓴 회차의 예측 기준 시각 [F-PRD-05]';
COMMENT ON COLUMN ops_snapshot.snapshot_at IS 'field-ops가 답한 현황 시각 [F-PRD-05]';
COMMENT ON COLUMN ops_snapshot.received_at IS 'prediction이 그 응답을 받은 시각. AI 요청의 receivedAt [F-PRD-05]';
COMMENT ON COLUMN ops_snapshot.is_stale IS '유효 시간 밖이라 ''현황 없음''으로 보냈는지. 입력을 모으는 시각보다 10분(안) 이상 앞선 현황이거나, 현황 시각이나 받은 시각이 입력을 모으는 시각과 같거나 그보다 늦으면 참 [F-PRD-05]';
COMMENT ON COLUMN ops_snapshot.fieldops_plan_version IS 'field-ops의 계획 버전 [F-PRD-05]';
COMMENT ON COLUMN ops_snapshot.active_vehicle_count IS '업무 중 차량 수 [F-PRD-05]';
COMMENT ON COLUMN ops_snapshot.normal_load IS '정상 적재량 합계 [F-PRD-05]';
COMMENT ON COLUMN ops_snapshot.broken_load IS '고장 적재량 합계 [F-PRD-05]';
COMMENT ON COLUMN ops_snapshot.free_capacity IS '남은 적재 공간 합계. field-ops가 계산한 값 그대로. 수동 회수로 실을 예정인 대수는 빠져 있음. 음수면 AI에는 0으로 보냄 [F-PRD-05]';
COMMENT ON COLUMN ops_snapshot.manual_recovery_vehicle_count IS '업무 중 차량 가운데 대여소 밖 수동 회수 방문이 남아 자동 노선에 바로 쓸 수 없는 차량 수(FieldOps D-FOP-26). AI에는 보내지 않음(D-PRD-21) [F-PRD-05]';
COMMENT ON COLUMN ops_snapshot.created_at IS '생성 시각';
COMMENT ON COLUMN ops_snapshot.updated_at IS '최종 변경 시각';

-- 3.12  운행 현황의 대여소 한 곳
CREATE TABLE ops_snapshot_station (
    center_id                           varchar(40) NOT NULL,
    base_at                             timestamptz NOT NULL,
    station_id                          varchar(40) NOT NULL,
    pending_deploy_qty                  integer NOT NULL,
    pending_collect_qty                 integer NOT NULL,
    is_working                          boolean NOT NULL,
    is_arrival_protected                boolean NOT NULL,
    next_arrival_at                     timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_ops_snapshot_station PRIMARY KEY (center_id, base_at, station_id)
);
COMMENT ON TABLE ops_snapshot_station IS '운행 현황의 대여소 한 곳';
COMMENT ON COLUMN ops_snapshot_station.center_id IS '센터 번호 [F-PRD-05]';
COMMENT ON COLUMN ops_snapshot_station.base_at IS '예측 기준 시각 [F-PRD-05]';
COMMENT ON COLUMN ops_snapshot_station.station_id IS '센터가 담당하는 대여소 번호 [F-PRD-05]';
COMMENT ON COLUMN ops_snapshot_station.pending_deploy_qty IS '미완료 배치 대수 [F-PRD-05]';
COMMENT ON COLUMN ops_snapshot_station.pending_collect_qty IS '미완료 수거 대수 [F-PRD-05]';
COMMENT ON COLUMN ops_snapshot_station.is_working IS '작업 중 여부 [F-PRD-05]';
COMMENT ON COLUMN ops_snapshot_station.is_arrival_protected IS '도착 임박 보호 여부 [F-PRD-05]';
COMMENT ON COLUMN ops_snapshot_station.next_arrival_at IS '다음 도착 예정 시각. 예정이 없으면 NULL [F-PRD-05]';
COMMENT ON COLUMN ops_snapshot_station.created_at IS '생성 시각';
COMMENT ON COLUMN ops_snapshot_station.updated_at IS '최종 변경 시각';

-- 3.13  AI가 준 센터 한 곳의 전체 계획
CREATE TABLE relocation_plan (
    center_id                           varchar(40) NOT NULL,
    plan_id                             varchar(40) NOT NULL,
    base_at                             timestamptz NOT NULL,
    valid_from                          timestamptz NOT NULL,
    valid_until                         timestamptz NOT NULL,
    initial_target_until                timestamptz NOT NULL,
    is_recovery                         boolean DEFAULT false NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_relocation_plan PRIMARY KEY (center_id, plan_id)
);
COMMENT ON TABLE relocation_plan IS 'AI가 준 센터 한 곳의 전체 계획';
COMMENT ON COLUMN relocation_plan.center_id IS '센터 번호 [F-PRD-01·05·06]';
COMMENT ON COLUMN relocation_plan.plan_id IS '계획 번호. AI가 준 값 [F-PRD-01·05·06]';
COMMENT ON COLUMN relocation_plan.base_at IS '이 계획을 받은 회차의 예측 기준 시각. 정책 순번은 그 회차의 트럭 호출(refresh_call)에 있음 [F-PRD-05·06]';
COMMENT ON COLUMN relocation_plan.valid_from IS '적용 구간의 시작(포함) [F-PRD-01·05·06]';
COMMENT ON COLUMN relocation_plan.valid_until IS '적용 구간의 끝(제외). 복구로 받은 계획도 다음 정기 경계까지 [F-PRD-01·05·06]';
COMMENT ON COLUMN relocation_plan.initial_target_until IS '초기 트럭 목표의 유효 시각(첫 10분, 안) [F-PRD-05·06]';
COMMENT ON COLUMN relocation_plan.is_recovery IS '정기 2시간 경계가 아닌 회차에 받은 복구 계획인지. 이벤트는 똑같이 EV-PRD-02 [F-PRD-02·05]';
COMMENT ON COLUMN relocation_plan.created_at IS '생성 시각';
COMMENT ON COLUMN relocation_plan.updated_at IS '최종 변경 시각';

-- 3.14  전체 계획의 대여소 한 곳. 재고 기준과 초기 트럭 작업안
CREATE TABLE relocation_plan_station (
    center_id                           varchar(40) NOT NULL,
    plan_id                             varchar(40) NOT NULL,
    station_id                          varchar(40) NOT NULL,
    min_stock                           integer NOT NULL,
    optimal_stock                       integer NOT NULL,
    max_stock                           integer NOT NULL,
    direction                           varchar(8),
    truck_target_stock                  integer,
    policy                              varchar(40),
    policy_version                      varchar(40),
    policy_reason                       varchar(40),
    intervention_percent                integer,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_relocation_plan_station PRIMARY KEY (center_id, plan_id, station_id)
);
COMMENT ON TABLE relocation_plan_station IS '전체 계획의 대여소 한 곳. 재고 기준과 초기 트럭 작업안';
COMMENT ON COLUMN relocation_plan_station.center_id IS '센터 번호 [F-PRD-01·05·06]';
COMMENT ON COLUMN relocation_plan_station.plan_id IS '계획 번호 [F-PRD-01·05·06]';
COMMENT ON COLUMN relocation_plan_station.station_id IS '대여소 번호 [F-PRD-01·05·06]';
COMMENT ON COLUMN relocation_plan_station.min_stock IS '최소 정상 재고 [F-PRD-01·05·06]';
COMMENT ON COLUMN relocation_plan_station.optimal_stock IS '적정 정상 재고 [F-PRD-01·05·06]';
COMMENT ON COLUMN relocation_plan_station.max_stock IS '최대 정상 재고 [F-PRD-01·05·06]';
COMMENT ON COLUMN relocation_plan_station.direction IS '초기 방향. 초기 목표가 보류되거나 버려진 대여소는 NULL [F-PRD-01·05·06]';
COMMENT ON COLUMN relocation_plan_station.truck_target_stock IS '초기 트럭 목표 재고. 방향이 없음이면 NULL [F-PRD-01·05·06]';
COMMENT ON COLUMN relocation_plan_station.policy IS '초기 목표를 정한 정책이나 규칙의 이름. AI가 준 값. 초기 목표가 없으면 NULL(D-PRD-11) [F-PRD-05]';
COMMENT ON COLUMN relocation_plan_station.policy_version IS '그 정책이나 규칙의 버전. 초기 목표가 없으면 NULL [F-PRD-05]';
COMMENT ON COLUMN relocation_plan_station.policy_reason IS '규칙으로 대체했거나 근무 외라 작업이 없을 때 AI가 준 사유 코드. 정상이면 NULL [F-PRD-01·05]';
COMMENT ON COLUMN relocation_plan_station.intervention_percent IS '트럭 정책이 정한 개입률(%). 규칙으로 정했으면 NULL. 이벤트에는 담지 않음 [F-PRD-05]';
COMMENT ON COLUMN relocation_plan_station.created_at IS '생성 시각';
COMMENT ON COLUMN relocation_plan_station.updated_at IS '최종 변경 시각';

-- 3.15  AI가 준 센터 한 곳의 한 회차 트럭 목표
CREATE TABLE truck_target (
    center_id                           varchar(40) NOT NULL,
    base_at                             timestamptz NOT NULL,
    plan_id                             varchar(40) NOT NULL,
    valid_from                          timestamptz NOT NULL,
    valid_until                         timestamptz NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_truck_target PRIMARY KEY (center_id, base_at)
);
COMMENT ON TABLE truck_target IS 'AI가 준 센터 한 곳의 한 회차 트럭 목표';
COMMENT ON COLUMN truck_target.center_id IS '센터 번호 [F-PRD-05·06]';
COMMENT ON COLUMN truck_target.base_at IS '이 목표를 받은 회차의 예측 기준 시각. 정책 순번은 그 회차의 트럭 호출(refresh_call)에 있음 [F-PRD-05·06]';
COMMENT ON COLUMN truck_target.plan_id IS '이 목표가 속한 계획 번호 [F-PRD-05·06]';
COMMENT ON COLUMN truck_target.valid_from IS '유효 구간의 시작(포함). 예측 기준 시각. 응답을 그 뒤에 받았으면 결과를 저장한 시각(D-PRD-19) [F-PRD-05·06]';
COMMENT ON COLUMN truck_target.valid_until IS '유효 구간의 끝(제외). 다음 10분(안) 경계 [F-PRD-05·06]';
COMMENT ON COLUMN truck_target.created_at IS '생성 시각';
COMMENT ON COLUMN truck_target.updated_at IS '최종 변경 시각';

-- 3.16  트럭 목표의 대여소 한 곳
CREATE TABLE truck_target_station (
    center_id                           varchar(40) NOT NULL,
    base_at                             timestamptz NOT NULL,
    station_id                          varchar(40) NOT NULL,
    plan_id                             varchar(40) NOT NULL,
    direction                           varchar(8) NOT NULL,
    truck_target_stock                  integer,
    policy                              varchar(40) NOT NULL,
    policy_version                      varchar(40) NOT NULL,
    policy_reason                       varchar(40),
    intervention_percent                integer,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_truck_target_station PRIMARY KEY (center_id, base_at, station_id)
);
COMMENT ON TABLE truck_target_station IS '트럭 목표의 대여소 한 곳';
COMMENT ON COLUMN truck_target_station.center_id IS '센터 번호 [F-PRD-05·06]';
COMMENT ON COLUMN truck_target_station.base_at IS '예측 기준 시각 [F-PRD-05·06]';
COMMENT ON COLUMN truck_target_station.station_id IS '대여소 번호 [F-PRD-05·06]';
COMMENT ON COLUMN truck_target_station.plan_id IS '계획 번호 [F-PRD-05·06]';
COMMENT ON COLUMN truck_target_station.direction IS '방향 [F-PRD-01·05·06]';
COMMENT ON COLUMN truck_target_station.truck_target_stock IS '트럭 목표 재고. 방향이 없음이면 NULL [F-PRD-01·05·06]';
COMMENT ON COLUMN truck_target_station.policy IS '목표를 정한 정책이나 규칙의 이름. AI가 준 값(D-PRD-11) [F-PRD-05]';
COMMENT ON COLUMN truck_target_station.policy_version IS '그 정책이나 규칙의 버전 [F-PRD-05]';
COMMENT ON COLUMN truck_target_station.policy_reason IS '규칙으로 대체했거나 근무 외라 작업이 없을 때 AI가 준 사유 코드. 정상이면 NULL [F-PRD-01·05]';
COMMENT ON COLUMN truck_target_station.intervention_percent IS '트럭 정책이 정한 개입률(%). 규칙으로 정했으면 NULL. 이벤트에는 담지 않음 [F-PRD-05]';
COMMENT ON COLUMN truck_target_station.created_at IS '생성 시각';
COMMENT ON COLUMN truck_target_station.updated_at IS '최종 변경 시각';

-- 3.17  센터마다 지금 쓰는 계획과 가장 최근 트럭 목표를 가리키는 행
CREATE TABLE center_plan_state (
    center_id                           varchar(40) NOT NULL,
    plan_id                             varchar(40) NOT NULL,
    target_base_at                      timestamptz,
    last_policy_seq                     bigint NOT NULL,
    last_base_at                        timestamptz NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_center_plan_state PRIMARY KEY (center_id)
);
COMMENT ON TABLE center_plan_state IS '센터마다 지금 쓰는 계획과 가장 최근 트럭 목표를 가리키는 행';
COMMENT ON COLUMN center_plan_state.center_id IS '센터 번호 [F-PRD-01·05·06]';
COMMENT ON COLUMN center_plan_state.plan_id IS '가장 최근에 받은 계획 번호. 유효한지는 그 계획의 적용 구간으로 판단 [F-PRD-01·05·06]';
COMMENT ON COLUMN center_plan_state.target_base_at IS '가장 최근에 받은 트럭 목표의 회차. 계획을 새로 받은 직후에는 NULL이고 계획의 초기 목표를 씀 [F-PRD-01·05·06]';
COMMENT ON COLUMN center_plan_state.last_policy_seq IS '이 행에 마지막으로 반영한 트럭 정책 순번 [F-PRD-05·06]';
COMMENT ON COLUMN center_plan_state.last_base_at IS '그 순번의 예측 기준 시각 [F-PRD-05·06]';
COMMENT ON COLUMN center_plan_state.created_at IS '생성 시각';
COMMENT ON COLUMN center_plan_state.updated_at IS '최종 변경 시각';

-- 3.18  한 회차의 대여소 한 곳 마일리지 지급 조건
CREATE TABLE mileage_policy (
    base_at                             timestamptz NOT NULL,
    station_id                          varchar(40) NOT NULL,
    is_rent_paid                        boolean NOT NULL,
    rent_amount                         integer NOT NULL,
    is_return_paid                      boolean NOT NULL,
    return_amount                       integer NOT NULL,
    policy                              varchar(40) NOT NULL,
    policy_version                      varchar(40) NOT NULL,
    policy_reason                       varchar(40),
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_mileage_policy PRIMARY KEY (base_at, station_id)
);
COMMENT ON TABLE mileage_policy IS '한 회차의 대여소 한 곳 마일리지 지급 조건';
COMMENT ON COLUMN mileage_policy.base_at IS '예측 기준 시각. 정책 순번·유효 구간은 그 회차의 마일리지 호출(refresh_call)에 있음 [F-PRD-01·05]';
COMMENT ON COLUMN mileage_policy.station_id IS '대여소 번호 [F-PRD-01·05]';
COMMENT ON COLUMN mileage_policy.is_rent_paid IS '대여 지급 여부. 금액이 0보다 크면 참 [F-PRD-01·05]';
COMMENT ON COLUMN mileage_policy.rent_amount IS '대여 지급 금액(P). AI가 준 값 그대로 [F-PRD-01·05]';
COMMENT ON COLUMN mileage_policy.is_return_paid IS '반납 지급 여부. 금액이 0보다 크면 참 [F-PRD-01·05]';
COMMENT ON COLUMN mileage_policy.return_amount IS '반납 지급 금액(P). AI가 준 값 그대로 [F-PRD-01·05]';
COMMENT ON COLUMN mileage_policy.policy IS '금액을 정한 정책이나 규칙의 이름. AI가 준 값(D-PRD-11) [F-PRD-05]';
COMMENT ON COLUMN mileage_policy.policy_version IS '그 정책이나 규칙의 버전 [F-PRD-05]';
COMMENT ON COLUMN mileage_policy.policy_reason IS '규칙으로 대체했을 때 AI가 준 사유 코드. 정상이면 NULL [F-PRD-01·05]';
COMMENT ON COLUMN mileage_policy.created_at IS '생성 시각';
COMMENT ON COLUMN mileage_policy.updated_at IS '최종 변경 시각';

-- 3.19  한 회차의 대여소·구간 하나에 대한 예측값
CREATE TABLE forecast (
    base_at                             timestamptz NOT NULL,
    station_id                          varchar(40) NOT NULL,
    horizon_min                         integer NOT NULL,
    horizon_end_at                      timestamptz NOT NULL,
    expected_rent                       numeric(12,4) NOT NULL,
    expected_return                     numeric(12,4) NOT NULL,
    expected_stock                      numeric(12,4) NOT NULL,
    policy                              varchar(40) NOT NULL,
    forecast_model_version              varchar(40) NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_forecast PRIMARY KEY (base_at, station_id, horizon_min)
);
COMMENT ON TABLE forecast IS '한 회차의 대여소·구간 하나에 대한 예측값';
COMMENT ON COLUMN forecast.base_at IS '예측 기준 시각 [F-PRD-01·02·05]';
COMMENT ON COLUMN forecast.station_id IS '대여소 번호 [F-PRD-01·02·05]';
COMMENT ON COLUMN forecast.horizon_min IS '구간(분). 회차마다 30·60·120 [F-PRD-01·02·05]';
COMMENT ON COLUMN forecast.horizon_end_at IS '구간이 끝나는 시각. 기준 시각 + 구간 [F-PRD-05]';
COMMENT ON COLUMN forecast.expected_rent IS '기준 시각부터 구간 끝까지의 누적 예측 대여량 [F-PRD-01·05]';
COMMENT ON COLUMN forecast.expected_return IS '누적 예측 반납량 [F-PRD-01·05]';
COMMENT ON COLUMN forecast.expected_stock IS '구간 끝의 예측 재고. 음수일 수 있음 [F-PRD-01·05]';
COMMENT ON COLUMN forecast.policy IS '예측에 쓴 모델의 이름. AI가 준 값(D-PRD-11) [F-PRD-05]';
COMMENT ON COLUMN forecast.forecast_model_version IS '그 모델의 버전. 예측 모델 버전(D-PRD-29) [F-PRD-01·02·05·08]';
COMMENT ON COLUMN forecast.created_at IS '생성 시각';
COMMENT ON COLUMN forecast.updated_at IS '최종 변경 시각';

-- 3.20  구간이 끝난 예측값 하나를 실제와 맞댄 결과
CREATE TABLE forecast_error (
    base_at                             timestamptz NOT NULL,
    station_id                          varchar(40) NOT NULL,
    horizon_min                         integer NOT NULL,
    forecast_model_version              varchar(40) NOT NULL,
    calc_scope                          varchar(16) NOT NULL,
    actual_rent                         integer NOT NULL,
    actual_return                       integer NOT NULL,
    actual_stock                        integer,
    rent_error                          numeric(12,4) NOT NULL,
    return_error                        numeric(12,4) NOT NULL,
    stock_error                         numeric(12,4),
    is_mileage_on                       boolean NOT NULL,
    is_truck_pending                    boolean NOT NULL,
    evaluated_at                        timestamptz NOT NULL,
    truck_net_change                    integer DEFAULT 0 NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_forecast_error PRIMARY KEY (base_at, station_id, horizon_min)
);
COMMENT ON TABLE forecast_error IS '구간이 끝난 예측값 하나를 실제와 맞댄 결과';
COMMENT ON COLUMN forecast_error.base_at IS '예측 기준 시각 [F-PRD-02·05]';
COMMENT ON COLUMN forecast_error.station_id IS '대여소 번호 [F-PRD-02·05]';
COMMENT ON COLUMN forecast_error.horizon_min IS '구간(분) [F-PRD-02·05]';
COMMENT ON COLUMN forecast_error.forecast_model_version IS '예측 모델 버전. forecast의 값을 복사해 버전별 집계에 씀 [F-PRD-02·05]';
COMMENT ON COLUMN forecast_error.calc_scope IS '산출 범위. 재고 오차까지 냈는지(D-PRD-28) [F-PRD-02·05]';
COMMENT ON COLUMN forecast_error.actual_rent IS '구간의 실제 대여 건수 [F-PRD-02·05]';
COMMENT ON COLUMN forecast_error.actual_return IS '구간의 실제 반납 건수 [F-PRD-02·05]';
COMMENT ON COLUMN forecast_error.actual_stock IS '구간 끝의 실제 재고. 그 시각 이전의 재고 기록이 없으면 NULL [F-PRD-02·05]';
COMMENT ON COLUMN forecast_error.rent_error IS '대여량 오차. 예측 − 실제 [F-PRD-02·05]';
COMMENT ON COLUMN forecast_error.return_error IS '반납량 오차. 예측 − 실제 [F-PRD-02·05]';
COMMENT ON COLUMN forecast_error.stock_error IS '재고 오차. 예측 − 실제. 참고값 [F-PRD-02·05]';
COMMENT ON COLUMN forecast_error.is_mileage_on IS '구간 동안 그 대여소의 마일리지 정책이 지급을 켠 적이 있는지. 예측 오차 자료의 mileageApplied [F-PRD-02·05·08]';
COMMENT ON COLUMN forecast_error.is_truck_pending IS '구간 동안 운행 현황에 미완료 배치·수거가 있었는지(안) [F-PRD-02·05]';
COMMENT ON COLUMN forecast_error.evaluated_at IS '오차를 남긴 시각 [F-PRD-02·05]';
COMMENT ON COLUMN forecast_error.truck_net_change IS '구간의 트럭 재배치 순재고 변화량. 구간에 완료된 방문의 정상 배치 확정 대수 − 정상 수거 확정 대수. 예측 오차 자료의 truckNetChange [F-PRD-05·08]';
COMMENT ON COLUMN forecast_error.created_at IS '생성 시각';
COMMENT ON COLUMN forecast_error.updated_at IS '최종 변경 시각';

-- 3.21  AI팀 자료 내보내기의 자료 종류·날짜별 실행 한 번
CREATE TABLE export_run (
    export_type                         varchar(16) NOT NULL,
    target_date                         date NOT NULL,
    status                              varchar(16) DEFAULT 'RUNNING' NOT NULL,
    started_at                          timestamptz NOT NULL,
    finished_at                         timestamptz,
    row_count                           integer,
    object_key                          varchar(200),
    attempt_count                       integer DEFAULT 1 NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_export_run PRIMARY KEY (export_type, target_date)
);
COMMENT ON TABLE export_run IS 'AI팀 자료 내보내기의 자료 종류·날짜별 실행 한 번';
COMMENT ON COLUMN export_run.export_type IS '자료 종류 [F-PRD-08]';
COMMENT ON COLUMN export_run.target_date IS '대상 날짜(한국 날짜). 예측 오차 자료는 예측 기준 시각의 날짜, 대여소 기준정보 파일은 내보낸 날짜 [F-PRD-08]';
COMMENT ON COLUMN export_run.status IS '실행 상태 [F-PRD-08]';
COMMENT ON COLUMN export_run.started_at IS '실행을 잡은 시각. 대여소 기준정보 파일은 이 시각 10분(안) 전부터 바뀐 사본이 있으면 다음 날 다시 만듦 [F-PRD-08]';
COMMENT ON COLUMN export_run.finished_at IS '끝난 시각. 진행 중이면 NULL [F-PRD-08]';
COMMENT ON COLUMN export_run.row_count IS '파일의 줄 수(머리줄 제외). 파일을 올린 실행에만 있음 [F-PRD-08]';
COMMENT ON COLUMN export_run.object_key IS '올린 파일의 이름(보관처 안의 경로). 지자체 번호와 날짜로 고정 [F-PRD-08]';
COMMENT ON COLUMN export_run.attempt_count IS '이 날짜를 만든 횟수. 예측 오차 자료의 실패한 날짜를 다시 만들면 1 오름 [F-PRD-08]';
COMMENT ON COLUMN export_run.created_at IS '생성 시각';
COMMENT ON COLUMN export_run.updated_at IS '최종 변경 시각';

-- 3.22  예측 API 하나의 예측 상태와 순번 발급
CREATE TABLE prediction_api_state (
    api_type                            varchar(16) NOT NULL,
    refresh_status                      varchar(16),
    last_success_base_at                timestamptz,
    status_changed_at                   timestamptz,
    last_policy_seq                     bigint DEFAULT 0 NOT NULL,
    first_fail_alerted_at               timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_prediction_api_state PRIMARY KEY (api_type)
);
COMMENT ON TABLE prediction_api_state IS '예측 API 하나의 예측 상태와 순번 발급';
COMMENT ON COLUMN prediction_api_state.api_type IS '예측 API 종류 [F-PRD-01·02·05·06]';
COMMENT ON COLUMN prediction_api_state.refresh_status IS '이 API의 지자체 예측 상태. 첫 성공 전이면 NULL [F-PRD-01·02·05·06]';
COMMENT ON COLUMN prediction_api_state.last_success_base_at IS '이 API가 마지막으로 성공한 예측 기준 시각 [F-PRD-01·05]';
COMMENT ON COLUMN prediction_api_state.status_changed_at IS '상태가 마지막으로 바뀐 시각 [F-PRD-01·05]';
COMMENT ON COLUMN prediction_api_state.last_policy_seq IS '이 API에 마지막으로 발급한 정책 순번. 1씩 올림. 트럭은 전체 계획과 전체 목표가 한 순번을 이어 씀 [F-PRD-05]';
COMMENT ON COLUMN prediction_api_state.first_fail_alerted_at IS '첫 성공 전의 실패가 이어져 운영 경보를 보내기로 한 시각. 없으면 NULL(D-PRD-36) [F-PRD-05]';
COMMENT ON COLUMN prediction_api_state.created_at IS '생성 시각';
COMMENT ON COLUMN prediction_api_state.updated_at IS '최종 변경 시각';

-- 3.23  한 회차의 예측 API 호출 하나
CREATE TABLE refresh_call (
    base_at                             timestamptz NOT NULL,
    api_type                            varchar(16) NOT NULL,
    status                              varchar(16) DEFAULT 'RUNNING' NOT NULL,
    reason                              varchar(24),
    request_id                          varchar(40),
    policy_seq                          bigint,
    request_type                        varchar(16),
    bundle_version                      varchar(40),
    attempt_count                       integer DEFAULT 0 NOT NULL,
    response_ms                         integer,
    is_partial                          boolean DEFAULT false NOT NULL,
    policy_valid_from                   timestamptz,
    policy_valid_until                  timestamptz,
    result_station_count                integer DEFAULT 0 NOT NULL,
    held_station_count                  integer DEFAULT 0 NOT NULL,
    standard_station_count              integer DEFAULT 0 NOT NULL,
    plan_station_count                  integer DEFAULT 0 NOT NULL,
    pay_station_count                   integer DEFAULT 0 NOT NULL,
    state_after                         varchar(16),
    is_state_changed                    boolean DEFAULT false NOT NULL,
    alert_type                          varchar(16),
    finished_at                         timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_refresh_call PRIMARY KEY (base_at, api_type)
);
COMMENT ON TABLE refresh_call IS '한 회차의 예측 API 호출 하나';
COMMENT ON COLUMN refresh_call.base_at IS '예측 기준 시각 [F-PRD-01·02·05·06]';
COMMENT ON COLUMN refresh_call.api_type IS '예측 API 종류 [F-PRD-01·02·05·06]';
COMMENT ON COLUMN refresh_call.status IS '호출 상태 [F-PRD-01·02·05]';
COMMENT ON COLUMN refresh_call.reason IS '실패 사유, 또는 부르지 않고 성공한 사유 [F-PRD-01·02·05]';
COMMENT ON COLUMN refresh_call.request_id IS '요청 번호. prediction이 API마다 발급(UUIDv7). 다시 시도해도 같은 값. 부르지 않았으면 NULL [F-PRD-02·05]';
COMMENT ON COLUMN refresh_call.policy_seq IS '정책 순번. API마다 따로 셈. 다시 시도해도 같은 값 [F-PRD-02·05·06]';
COMMENT ON COLUMN refresh_call.request_type IS '요청 종류. 트럭만 있음 [F-PRD-01·02·05]';
COMMENT ON COLUMN refresh_call.bundle_version IS '요청에 담은 배포 묶음 버전. 한 회차의 세 호출이 같음(D-PRD-40) [F-PRD-02·05]';
COMMENT ON COLUMN refresh_call.attempt_count IS '예측 API를 부른 횟수. 2면 다시 시도한 호출 [F-PRD-02·05]';
COMMENT ON COLUMN refresh_call.response_ms IS '마지막 호출의 응답 시간(밀리초) [F-PRD-02·05]';
COMMENT ON COLUMN refresh_call.is_partial IS 'prediction이 일부 센터나 대여소를 버리고 유효한 부분만 저장·발행했는지(F-PRD-05 E6·E7). AI가 보류한 것은 해당하지 않음 [F-PRD-02·05]';
COMMENT ON COLUMN refresh_call.policy_valid_from IS '마일리지 정책 유효 구간의 시작(포함). 마일리지만 있음. 예측 기준 시각. 응답을 그 뒤에 받았으면 결과를 저장한 시각이고 소급하지 않음(D-PRD-19) [F-PRD-01·05]';
COMMENT ON COLUMN refresh_call.policy_valid_until IS '마일리지 정책 유효 구간의 끝(제외). 다음 10분(안) 경계 [F-PRD-01·05]';
COMMENT ON COLUMN refresh_call.result_station_count IS '결과를 저장한 대여소 수. 트럭은 방향을 저장한 대여소 수 [F-PRD-02·05]';
COMMENT ON COLUMN refresh_call.held_station_count IS 'AI가 보류한 대여소 수 [F-PRD-02·05]';
COMMENT ON COLUMN refresh_call.standard_station_count IS '전체 계획에서 재고 기준을 저장한 대여소 수. 트럭만 있음 [F-PRD-01·02·05]';
COMMENT ON COLUMN refresh_call.plan_station_count IS '방향이 배치·수거인 작업안이 있는 대여소 수. 트럭만 있음 [F-PRD-02·05]';
COMMENT ON COLUMN refresh_call.pay_station_count IS '대여나 반납 지급이 켜진 대여소 수. 마일리지만 있음 [F-PRD-02·05]';
COMMENT ON COLUMN refresh_call.state_after IS '이 호출이 끝난 뒤의 그 API 예측 상태 [F-PRD-02·05]';
COMMENT ON COLUMN refresh_call.is_state_changed IS '이 호출에서 예측 상태가 바뀌었는지. 바뀐 시각은 finished_at [F-PRD-02·05]';
COMMENT ON COLUMN refresh_call.alert_type IS '이 호출 때문에 보낼 운영 경보의 종류. 회차를 닫을 때 모아 보냄(D-PRD-36) [F-PRD-05]';
COMMENT ON COLUMN refresh_call.finished_at IS '끝난 시각. 진행 중이면 NULL [F-PRD-02·05]';
COMMENT ON COLUMN refresh_call.created_at IS '생성 시각';
COMMENT ON COLUMN refresh_call.updated_at IS '최종 변경 시각';

-- 3.24  AI가 보류한 대여소 한 곳과 사유
CREATE TABLE refresh_hold (
    base_at                             timestamptz NOT NULL,
    api_type                            varchar(16) NOT NULL,
    station_id                          varchar(40) NOT NULL,
    reason                              varchar(40) NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_refresh_hold PRIMARY KEY (base_at, api_type, station_id)
);
COMMENT ON TABLE refresh_hold IS 'AI가 보류한 대여소 한 곳과 사유';
COMMENT ON COLUMN refresh_hold.base_at IS '예측 기준 시각 [F-PRD-01·05]';
COMMENT ON COLUMN refresh_hold.api_type IS '예측 API 종류 [F-PRD-01·05]';
COMMENT ON COLUMN refresh_hold.station_id IS 'AI가 결과를 보류한 대여소 번호 [F-PRD-01·05]';
COMMENT ON COLUMN refresh_hold.reason IS 'AI가 준 보류 사유 코드. 비어 오면 NO_REASON, 40자를 넘으면 앞 40자(D-PRD-41) [F-PRD-01·05]';
COMMENT ON COLUMN refresh_hold.created_at IS '생성 시각';
COMMENT ON COLUMN refresh_hold.updated_at IS '최종 변경 시각';

-- 02  유일 제약과 검사 제약

-- station_copy
ALTER TABLE station_copy
    ADD CONSTRAINT ck_station_status CHECK (
        status IN ('WAIT_INSTALL','OPERATING','PAUSED','CLOSED')
    );  -- 허용된 운영 상태만 저장
ALTER TABLE station_copy
    ADD CONSTRAINT ck_station_values CHECK (
        rack_count >= 1 AND station_version >= 1 AND latitude BETWEEN -90 AND 90 AND longitude BETWEEN -180 AND 180
    );  -- 거치대 수·버전·좌표의 범위

-- tenant_snapshot
ALTER TABLE tenant_snapshot
    ADD CONSTRAINT ck_tenant_singleton CHECK (
        singleton_id = 1
    );  -- 두 번째 행을 만들지 못함
ALTER TABLE tenant_snapshot
    ADD CONSTRAINT ck_tenant_status CHECK (
        current_status IN ('REGISTERED','READY','ACTIVE','PAUSED','ENDED') AND is_refresh_target = (current_status IN ('ACTIVE','PAUSED')) AND applied_no <= latest_change_no
    );  -- 허용된 상태만 저장하고 판정값이 상태와 어긋나지 않음
ALTER TABLE tenant_snapshot
    ADD CONSTRAINT ck_tenant_schedule CHECK (
        (reservation_no IS NULL AND scheduled_status IS NULL AND scheduled_at IS NULL) OR (reservation_no IS NOT NULL AND scheduled_status IS NOT NULL AND scheduled_status IN ('REGISTERED','READY','ACTIVE','PAUSED','ENDED') AND scheduled_at IS NOT NULL)
    );  -- 예정 칸은 함께 있거나 함께 빔

-- copy_sync_run
ALTER TABLE copy_sync_run
    ADD CONSTRAINT ck_sync_result CHECK (
        (result IS NULL) = (finished_at IS NULL) AND (result IS NULL OR result IN ('SUCCEEDED','FAILED'))
    );  -- 끝난 실행에만 결과가 있음
ALTER TABLE copy_sync_run
    ADD CONSTRAINT ck_sync_tenant CHECK (
        tenant_result IS NULL OR tenant_result IN ('SAME','FIXED','NO_RESPONSE')
    );  -- 허용된 지자체 대조 결과만 저장
ALTER TABLE copy_sync_run
    ADD CONSTRAINT ck_sync_values CHECK (
        attempt_no >= 1 AND fixed_station_count >= 0
    );  -- 순번과 건수의 범위

-- station_stock
ALTER TABLE station_stock
    ADD CONSTRAINT ck_stock_values CHECK (
        stock_count >= 0 AND stock_seq >= 1
    );  -- 재고와 차수의 범위

-- stock_history
ALTER TABLE stock_history
    ADD CONSTRAINT ck_shist_values CHECK (
        stock_count >= 0 AND stock_seq >= 1
    );  -- 재고와 차수의 범위

-- usage_event
ALTER TABLE usage_event
    ADD CONSTRAINT ck_usage_type CHECK (
        usage_type IN ('RENT','RETURN')
    );  -- 허용된 종류만 저장

-- relocation_done
ALTER TABLE relocation_done
    ADD CONSTRAINT ck_rdone_values CHECK (
        deployed_qty >= 0 AND collected_qty >= 0
    );  -- 대수는 음수가 아님

-- prediction_state
ALTER TABLE prediction_state
    ADD CONSTRAINT ck_pstate_singleton CHECK (
        singleton_id = 1
    );  -- 두 번째 행을 만들지 못함

-- refresh_run
ALTER TABLE refresh_run
    ADD CONSTRAINT ck_run_base CHECK (
        mod(extract(epoch FROM base_at), 60) = 0
    );  -- 기준 시각은 분 단위 경계. 주기(10분, 안)는 제약에 넣지 않음
ALTER TABLE refresh_run
    ADD CONSTRAINT ck_run_status CHECK (
        status IN ('RUNNING','FINISHED','SKIPPED') AND (status = 'RUNNING') = (finished_at IS NULL)
    );  -- 허용된 상태만 저장하고 진행 중일 때만 종료 시각이 빔
ALTER TABLE refresh_run
    ADD CONSTRAINT ck_run_reason CHECK (
        (status = 'SKIPPED' AND reason IS NOT NULL AND reason = 'TENANT_NOT_TARGET') OR (status <> 'SKIPPED' AND reason IS NULL)
    );  -- 건너뛴 회차에만 사유가 있음
ALTER TABLE refresh_run
    ADD CONSTRAINT ck_run_counts CHECK (
        input_station_count >= 0 AND omitted_station_count >= 0 AND no_ops_center_count >= 0
    );  -- 건수는 음수가 아님

-- refresh_omission
CREATE UNIQUE INDEX uq_omit_station ON refresh_omission (base_at, api_type, reason, station_id) NULLS NOT DISTINCT
    WHERE station_id IS NOT NULL;  -- 같은 회차·API·사유·대여소는 한 번만 남김
CREATE UNIQUE INDEX uq_omit_center ON refresh_omission (base_at, api_type, reason, center_id) NULLS NOT DISTINCT
    WHERE station_id IS NULL;  -- 같은 회차·API·사유·센터는 한 번만 남김
ALTER TABLE refresh_omission
    ADD CONSTRAINT ck_omit_reason CHECK (
        (stage = 'INPUT' AND api_type IS NULL AND reason IN ('NO_CENTER','NO_OPS','STALE_OPS')) OR (stage = 'RESPONSE' AND api_type IS NOT NULL AND ((api_type IN ('FORECAST','MILEAGE','TRUCK') AND reason IN ('DUPLICATE','NOT_IN_RESPONSE')) OR (api_type IN ('FORECAST','MILEAGE') AND reason = 'BAD_VALUE') OR (api_type = 'TRUCK' AND reason IN ('BAD_STANDARD','BAD_TARGET','NO_STANDARD','BAD_PLAN','PLAN_MISMATCH'))))
    );  -- 단계와 API마다 허용된 사유만 저장
ALTER TABLE refresh_omission
    ADD CONSTRAINT ck_omit_target CHECK (
        (reason IN ('NO_OPS','STALE_OPS','NO_STANDARD','BAD_PLAN','PLAN_MISMATCH') AND center_id IS NOT NULL AND station_id IS NULL) OR (reason NOT IN ('NO_OPS','STALE_OPS','NO_STANDARD','BAD_PLAN','PLAN_MISMATCH') AND station_id IS NOT NULL)
    );  -- 센터 사유에는 센터만, 대여소 사유에는 대여소가 있음

-- ops_snapshot
ALTER TABLE ops_snapshot
    ADD CONSTRAINT ck_ops_values CHECK (
        fieldops_plan_version >= 0 AND active_vehicle_count >= 0 AND normal_load >= 0 AND broken_load >= 0 AND manual_recovery_vehicle_count BETWEEN 0 AND active_vehicle_count
    );  -- 차량 수와 적재량은 음수가 아님. 수동 회수 중 차량은 업무 중 차량의 일부

-- ops_snapshot_station
ALTER TABLE ops_snapshot_station
    ADD CONSTRAINT ck_opsst_values CHECK (
        pending_deploy_qty >= 0 AND pending_collect_qty >= 0
    );  -- 잔량은 음수가 아님

-- relocation_plan
ALTER TABLE relocation_plan
    ADD CONSTRAINT uq_plan_round UNIQUE (center_id, base_at);  -- 한 회차에 센터마다 계획 하나
ALTER TABLE relocation_plan
    ADD CONSTRAINT ck_plan_valid CHECK (
        valid_from < valid_until AND initial_target_until > valid_from AND initial_target_until <= valid_until
    );  -- 적용 구간과 초기 목표 유효 시각의 앞뒤

-- relocation_plan_station
ALTER TABLE relocation_plan_station
    ADD CONSTRAINT ck_plst_standard CHECK (
        0 <= min_stock AND min_stock <= optimal_stock AND optimal_stock <= max_stock
    );  -- 재고 기준은 `0 ≤ 최소 ≤ 적정 ≤ 최대`
ALTER TABLE relocation_plan_station
    ADD CONSTRAINT ck_plst_direction CHECK (
        (direction IS NULL AND num_nonnulls(truck_target_stock, policy, policy_version, policy_reason, intervention_percent) = 0) OR (direction IS NOT NULL AND direction IN ('DEPLOY','COLLECT','NONE') AND (direction = 'NONE') = (truck_target_stock IS NULL) AND (truck_target_stock IS NULL OR truck_target_stock >= 0) AND policy IS NOT NULL AND policy_version IS NOT NULL)
    );  -- 배치·수거에는 0 이상의 목표 재고가 있고 '없음'에는 없음. '없음'과 보류(NULL)를 구분. 목표가 재고 기준의 범위 안인지는 보지 않음

-- truck_target
ALTER TABLE truck_target
    ADD CONSTRAINT uq_ttg_plan_round UNIQUE (center_id, plan_id, base_at);  -- 대여소 행과 계획 최신 상태가 계획 번호까지 함께 참조하게 함
ALTER TABLE truck_target
    ADD CONSTRAINT ck_ttg_valid CHECK (
        valid_from < valid_until
    );  -- 유효 구간의 앞뒤

-- truck_target_station
ALTER TABLE truck_target_station
    ADD CONSTRAINT ck_ttst_direction CHECK (
        direction IN ('DEPLOY','COLLECT','NONE') AND (direction = 'NONE') = (truck_target_stock IS NULL) AND (truck_target_stock IS NULL OR truck_target_stock >= 0)
    );  -- 배치·수거에는 목표 재고가 있고 '없음'에는 없음

-- center_plan_state
ALTER TABLE center_plan_state
    ADD CONSTRAINT ck_cps_seq CHECK (
        last_policy_seq >= 1
    );  -- 순번의 범위

-- mileage_policy
ALTER TABLE mileage_policy
    ADD CONSTRAINT ck_mpol_values CHECK (
        rent_amount >= 0 AND return_amount >= 0 AND is_rent_paid = (rent_amount > 0) AND is_return_paid = (return_amount > 0)
    );  -- 지급이면 금액이 0보다 크고 지급 안 함이면 0

-- forecast
ALTER TABLE forecast
    ADD CONSTRAINT ck_fc_values CHECK (
        horizon_min > 0 AND horizon_end_at = base_at + horizon_min * interval '1 minute' AND expected_rent >= 0 AND expected_return >= 0
    );  -- 구간 끝 시각이 기준 시각과 구간에 맞고 예측량은 음수가 아님. 구간 값(30·60·120분, 안)은 제약에 넣지 않음

-- forecast_error
ALTER TABLE forecast_error
    ADD CONSTRAINT ck_fcerr_scope CHECK (
        (calc_scope = 'ALL' AND actual_stock IS NOT NULL AND stock_error IS NOT NULL) OR (calc_scope = 'USAGE_ONLY' AND actual_stock IS NULL AND stock_error IS NULL)
    );  -- 재고 오차는 실제 재고가 있을 때만 있음
ALTER TABLE forecast_error
    ADD CONSTRAINT ck_fcerr_values CHECK (
        horizon_min > 0 AND actual_rent >= 0 AND actual_return >= 0 AND (actual_stock IS NULL OR actual_stock >= 0)
    );  -- 실제 값은 음수가 아님

-- export_run
ALTER TABLE export_run
    ADD CONSTRAINT ck_exp_type CHECK (
        export_type IN ('FORECAST_ERROR','STATION_MASTER')
    );  -- 허용된 자료 종류만 저장
ALTER TABLE export_run
    ADD CONSTRAINT ck_exp_status CHECK (
        status IN ('RUNNING','SUCCEEDED','NO_CHANGE','FAILED') AND (status = 'RUNNING') = (finished_at IS NULL) AND (status <> 'NO_CHANGE' OR export_type = 'STATION_MASTER')
    );  -- 허용된 상태만 저장하고 진행 중일 때만 종료 시각이 빔. '변경 없음'은 대여소 기준정보 파일에만 있음
ALTER TABLE export_run
    ADD CONSTRAINT ck_exp_file CHECK (
        (status = 'SUCCEEDED') = (row_count IS NOT NULL AND object_key IS NOT NULL) AND (row_count IS NULL OR row_count >= 0) AND attempt_count >= 1
    );  -- 파일을 올린 실행에만 줄 수와 파일 이름이 있음

-- prediction_api_state
ALTER TABLE prediction_api_state
    ADD CONSTRAINT ck_pas_type CHECK (
        api_type IN ('FORECAST','MILEAGE','TRUCK')
    );  -- 허용된 API 종류만 저장
ALTER TABLE prediction_api_state
    ADD CONSTRAINT ck_pas_status CHECK (
        (refresh_status IS NULL AND last_success_base_at IS NULL) OR (refresh_status IS NOT NULL AND refresh_status IN ('FRESH','DELAYED','STOPPED') AND last_success_base_at IS NOT NULL AND status_changed_at IS NOT NULL)
    );  -- 첫 성공 전에는 상태가 비고, 그 뒤에는 세 상태 중 하나
ALTER TABLE prediction_api_state
    ADD CONSTRAINT ck_pas_seq CHECK (
        last_policy_seq >= 0
    );  -- 순번이 음수가 되지 않음

-- refresh_call
ALTER TABLE refresh_call
    ADD CONSTRAINT uq_call_request UNIQUE (request_id);  -- 요청 번호 하나에 호출 하나
ALTER TABLE refresh_call
    ADD CONSTRAINT uq_call_policy_seq UNIQUE (api_type, policy_seq);  -- API 안에서 정책 순번 하나에 호출 하나. 받는 쪽이 순번으로 앞뒤를 가림
ALTER TABLE refresh_call
    ADD CONSTRAINT ck_call_status CHECK (
        api_type IN ('FORECAST','MILEAGE','TRUCK') AND status IN ('RUNNING','SUCCEEDED','FAILED') AND (status = 'RUNNING') = (finished_at IS NULL)
    );  -- 허용된 종류와 상태만 저장하고 진행 중일 때만 종료 시각이 빔
ALTER TABLE refresh_call
    ADD CONSTRAINT ck_call_reason CHECK (
        (status = 'RUNNING' AND reason IS NULL) OR (status = 'SUCCEEDED' AND (reason IS NULL OR reason = 'NO_TARGET_STATION')) OR (status = 'FAILED' AND reason IS NOT NULL AND reason IN ('API_TIMEOUT','API_ERROR','BAD_RESPONSE','NO_RESULT','ABANDONED','NO_CENTER','NO_BUNDLE','STOCK_LAGGED'))
    );  -- 상태마다 허용된 사유만 저장. 실패에는 사유가 있음
ALTER TABLE refresh_call
    ADD CONSTRAINT ck_call_request CHECK (
        num_nonnulls(request_id, policy_seq, bundle_version) IN (0, 3) AND (request_type IS NOT NULL) = (api_type = 'TRUCK' AND request_id IS NOT NULL) AND (request_type IS NULL OR request_type IN ('FULL_PLAN','TRUCK_TARGETS')) AND (policy_seq IS NULL OR policy_seq >= 1) AND (request_id IS NOT NULL OR attempt_count = 0)
    );  -- 요청 번호·정책 순번·묶음 버전은 함께 생기고 요청 종류는 트럭에만 있음. 요청을 만들지 않은 호출은 횟수 0
ALTER TABLE refresh_call
    ADD CONSTRAINT ck_call_success CHECK (
        status <> 'SUCCEEDED' OR (request_id IS NULL AND reason IS NOT NULL) OR (request_id IS NOT NULL AND reason IS NULL AND attempt_count >= 1 AND response_ms IS NOT NULL AND result_station_count >= 1)
    );  -- 불러서 성공한 호출에는 응답 시간과 저장한 결과가 있고, 부르지 않고 성공한 호출에는 사유가 있음
ALTER TABLE refresh_call
    ADD CONSTRAINT ck_call_received CHECK (
        (status = 'SUCCEEDED' OR result_station_count = 0) AND (status = 'SUCCEEDED' OR reason IS NOT DISTINCT FROM 'NO_RESULT' OR (held_station_count = 0 AND standard_station_count = 0 AND NOT is_partial))
    );  -- 실패한 호출에는 저장한 결과가 없음. 재고 기준만 저장한 것은 '적용할 결과 없음'인 전체 계획뿐
ALTER TABLE refresh_call
    ADD CONSTRAINT ck_call_kind_counts CHECK (
        (standard_station_count = 0 OR request_type IS NOT DISTINCT FROM 'FULL_PLAN') AND plan_station_count BETWEEN 0 AND result_station_count AND pay_station_count BETWEEN 0 AND result_station_count AND (api_type = 'TRUCK' OR plan_station_count = 0) AND (api_type = 'MILEAGE' OR pay_station_count = 0)
    );  -- API마다 그 API의 건수만 있음
ALTER TABLE refresh_call
    ADD CONSTRAINT ck_call_policy_valid CHECK (
        (policy_valid_from IS NOT NULL) = (api_type = 'MILEAGE' AND status = 'SUCCEEDED' AND request_id IS NOT NULL) AND (policy_valid_from IS NULL) = (policy_valid_until IS NULL) AND (policy_valid_from IS NULL OR (policy_valid_from >= base_at AND policy_valid_from < policy_valid_until))
    );  -- 유효 구간은 불러서 성공한 마일리지 호출에만 있고 시작이 앞섬. 시작은 예측 기준 시각보다 이르지 않음(소급 없음)
ALTER TABLE refresh_call
    ADD CONSTRAINT ck_call_values CHECK (
        attempt_count BETWEEN 0 AND 2 AND (response_ms IS NULL OR response_ms >= 0) AND result_station_count >= 0 AND held_station_count >= 0 AND standard_station_count >= 0
    );  -- 같은 회차 안 다시 시도는 한 번. 건수는 음수가 아님
ALTER TABLE refresh_call
    ADD CONSTRAINT ck_call_state CHECK (
        (state_after IS NULL OR state_after IN ('FRESH','DELAYED','STOPPED')) AND (NOT is_state_changed OR state_after IS NOT NULL) AND (alert_type IS NULL OR alert_type IN ('STOPPED','RECOVERED','FIRST_FAILED'))
    );  -- 허용된 예측 상태와 경보 종류만 저장

-- 03  외래 키(같은 스키마 안에서만)

ALTER TABLE refresh_call
    ADD CONSTRAINT fk_call_refresh_run FOREIGN KEY (base_at)
    REFERENCES refresh_run (base_at) ON DELETE CASCADE;  -- 회차와 함께 지움
ALTER TABLE refresh_hold
    ADD CONSTRAINT fk_hold_refresh_call FOREIGN KEY (base_at, api_type)
    REFERENCES refresh_call (base_at, api_type) ON DELETE CASCADE;  -- 호출과 함께 지움
ALTER TABLE refresh_omission
    ADD CONSTRAINT fk_omit_refresh_run FOREIGN KEY (base_at)
    REFERENCES refresh_run (base_at) ON DELETE CASCADE;  -- 회차와 함께 지움
ALTER TABLE ops_snapshot
    ADD CONSTRAINT fk_ops_refresh_run FOREIGN KEY (base_at)
    REFERENCES refresh_run (base_at) ON DELETE CASCADE;  -- 회차와 함께 지움
ALTER TABLE ops_snapshot_station
    ADD CONSTRAINT fk_opsst_ops_snapshot FOREIGN KEY (center_id, base_at)
    REFERENCES ops_snapshot (center_id, base_at) ON DELETE CASCADE;  -- 현황과 함께 지움
ALTER TABLE relocation_plan
    ADD CONSTRAINT fk_plan_refresh_run FOREIGN KEY (base_at)
    REFERENCES refresh_run (base_at) ON DELETE CASCADE;  -- 회차와 함께 지움. 계획 최신 상태가 가리키는 계획은 지워지지 않음
ALTER TABLE relocation_plan_station
    ADD CONSTRAINT fk_plst_relocation_plan FOREIGN KEY (center_id, plan_id)
    REFERENCES relocation_plan (center_id, plan_id) ON DELETE CASCADE;  -- 계획과 함께 지움
ALTER TABLE truck_target
    ADD CONSTRAINT fk_ttg_relocation_plan FOREIGN KEY (center_id, plan_id)
    REFERENCES relocation_plan (center_id, plan_id) ON DELETE CASCADE;  -- 저장된 계획의 목표만 저장
ALTER TABLE truck_target
    ADD CONSTRAINT fk_ttg_refresh_run FOREIGN KEY (base_at)
    REFERENCES refresh_run (base_at) ON DELETE CASCADE;  -- 회차와 함께 지움
ALTER TABLE truck_target_station
    ADD CONSTRAINT fk_ttst_truck_target FOREIGN KEY (center_id, plan_id, base_at)
    REFERENCES truck_target (center_id, plan_id, base_at) ON DELETE CASCADE;  -- 목표와 함께 지움
ALTER TABLE truck_target_station
    ADD CONSTRAINT fk_ttst_relocation_plan_station FOREIGN KEY (center_id, plan_id, station_id)
    REFERENCES relocation_plan_station (center_id, plan_id, station_id) ON DELETE CASCADE;  -- 그 계획에 재고 기준이 있는 대여소만 목표를 가짐
ALTER TABLE center_plan_state
    ADD CONSTRAINT fk_cps_relocation_plan FOREIGN KEY (center_id, plan_id)
    REFERENCES relocation_plan (center_id, plan_id);  -- 가리키는 계획이 있어야 함. 보존 기간이 지나도 가리키는 계획은 지워지지 않음
ALTER TABLE center_plan_state
    ADD CONSTRAINT fk_cps_truck_target FOREIGN KEY (center_id, plan_id, target_base_at)
    REFERENCES truck_target (center_id, plan_id, base_at);  -- 가리키는 목표는 같은 계획의 것. 다른 계획의 목표를 가리킬 수 없음
ALTER TABLE mileage_policy
    ADD CONSTRAINT fk_mpol_refresh_run FOREIGN KEY (base_at)
    REFERENCES refresh_run (base_at) ON DELETE CASCADE;  -- 회차와 함께 지움
ALTER TABLE forecast
    ADD CONSTRAINT fk_fc_refresh_run FOREIGN KEY (base_at)
    REFERENCES refresh_run (base_at) ON DELETE CASCADE;  -- 회차와 함께 지움
ALTER TABLE forecast_error
    ADD CONSTRAINT fk_fcerr_forecast FOREIGN KEY (base_at, station_id, horizon_min)
    REFERENCES forecast (base_at, station_id, horizon_min) ON DELETE CASCADE;  -- 예측값과 함께 지움

-- 04  색인

CREATE INDEX ix_station_operating ON station_copy (station_id)
    WHERE status = 'OPERATING';  -- 예측 대상 대여소 고르기(F-PRD-05 3단계)
CREATE INDEX ix_shist_station_time ON stock_history (station_id, changed_at DESC);  -- 구간 끝 시각의 실제 재고 찾기(R-PRD-07)
CREATE INDEX ix_shist_time ON stock_history (changed_at);  -- 보존 기간이 지난 행 지우기
CREATE INDEX ix_usage_station_time ON usage_event (station_id, usage_type, occurred_at);  -- 대여소별 직전 10·30·60분 건수와 구간의 실제 건수 세기
CREATE INDEX ix_usage_time ON usage_event (occurred_at);  -- 지자체 전체를 한 번에 세기, 보존 기간이 지난 행 지우기
CREATE INDEX ix_rdone_station_time ON relocation_done (station_id, completed_at);  -- 구간의 트럭 재배치 순재고 변화량 세기(R-PRD-07)
CREATE INDEX ix_rdone_time ON relocation_done (completed_at);  -- 보존 기간이 지난 행 지우기
CREATE INDEX ix_run_running ON refresh_run (base_at)
    WHERE status = 'RUNNING';  -- 끝나지 않은 앞 회차 찾기(F-PRD-05 E3)
CREATE INDEX ix_opsst_pending ON ops_snapshot_station (station_id, base_at)
    WHERE pending_deploy_qty > 0 OR pending_collect_qty > 0;  -- 예측 오차의 구간에 미완료 배치·수거가 있었는지 확인(R-PRD-07)
CREATE INDEX ix_plst_station ON relocation_plan_station (station_id);  -- 대여소 번호로 지금 유효한 재고 기준 찾기(F-PRD-01 포화도 단계)
CREATE INDEX ix_ttst_plan_station ON truck_target_station (center_id, plan_id, station_id);  -- 보존 기간이 지난 계획을 지울 때 함께 지울 목표 찾기(ERD 6장)
CREATE INDEX ix_mpol_station ON mileage_policy (station_id, base_at DESC);  -- 대여소의 지금 유효한 정책 조회, 예측 오차의 구간에 지급이 켜져 있었는지 확인(R-PRD-07)
CREATE INDEX ix_fc_due ON forecast (horizon_end_at);  -- 구간이 끝난 예측값 고르기(F-PRD-05 7단계)
CREATE INDEX ix_fc_station ON forecast (station_id, base_at DESC);  -- 대여소의 가장 최근 예측값 찾기(F-PRD-01 관리자 조회)
CREATE INDEX ix_fcerr_station ON forecast_error (station_id, base_at);  -- 한 대여소의 오차 조회
CREATE INDEX ix_exp_retry ON export_run (target_date)
    WHERE status = 'FAILED';  -- 다시 만들 날짜 찾기(F-PRD-08 1단계)

-- 05  공통 테이블(공통 API·DB 규격 10장). 쓰지 않는 공통 테이블은 만들지 않는다(Prediction_ERD.md 5장).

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

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON station_copy
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON tenant_snapshot
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON copy_sync_run
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON station_stock
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON stock_history
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON usage_event
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON relocation_done
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON prediction_state
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON refresh_run
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON refresh_omission
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON ops_snapshot
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON ops_snapshot_station
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON relocation_plan
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON relocation_plan_station
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON truck_target
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON truck_target_station
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON center_plan_state
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON mileage_policy
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON forecast
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON forecast_error
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON export_run
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON prediction_api_state
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON refresh_call
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON refresh_hold
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON outbox_event
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();

COMMIT;
