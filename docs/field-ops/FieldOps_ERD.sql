-- 모두타 데이터베이스 설계안 · PostgreSQL
-- 사용법   새 DB 또는 비어 있는 대상 스키마에서 파일 전체를 단독으로 실행한다.
-- 주의     현재 운영 중인 DB의 변경 스크립트로 사용하지 않는다.
-- 범위     데이터 삭제, 계정 발급, 권한 부여, 외부 서비스 호출은 포함하지 않는다.
--          애플리케이션은 서비스 전용 계정(r001_field_ops_app)과 이 스키마만 사용한다.

BEGIN;

-- 모두타   /   FieldOps · 현장 작업(지자체 001 예시)   /   r001_field_ops
-- 기준  FieldOps_ERD.md · 공통 API·DB 규격 5·7·10장
-- 업무 30개, 공통 1개(outbox_event). 다른 서비스의 번호는 참조값으로만 저장한다.
-- 같은 이름의 테이블이 이미 있으면 실패한다.

CREATE SCHEMA IF NOT EXISTS r001_field_ops;
SET LOCAL search_path TO r001_field_ops;

-- 01  업무 테이블

-- 3.1  정비센터 한 곳의 사본
CREATE TABLE center_copy (
    center_id                           varchar(40) NOT NULL,
    center_name                         text NOT NULL,
    address                             text NOT NULL,
    latitude                            numeric(10,7) NOT NULL,
    longitude                           numeric(10,7) NOT NULL,
    use_status                          varchar(12) NOT NULL,
    center_version                      bigint NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_center_copy PRIMARY KEY (center_id)
);
COMMENT ON TABLE center_copy IS '정비센터 한 곳의 사본';
COMMENT ON COLUMN center_copy.center_id IS '정비센터 번호. bike가 발급(UUIDv7) [F-FOP-01~03·05~11·13]';
COMMENT ON COLUMN center_copy.center_name IS '센터 이름 [F-FOP-01~03]';
COMMENT ON COLUMN center_copy.address IS '소재지 주소 [F-FOP-01]';
COMMENT ON COLUMN center_copy.latitude IS '위도. 노선의 출발·종료 좌표 [F-FOP-01·09]';
COMMENT ON COLUMN center_copy.longitude IS '경도 [F-FOP-01·09]';
COMMENT ON COLUMN center_copy.use_status IS '사용 여부. 사용 중지면 새 권역·기사 배정에서 뺌 [F-FOP-01·02·11]';
COMMENT ON COLUMN center_copy.center_version IS 'bike의 센터별 버전(EV-BIK-02의 centerVersion). 더 큰 값만 반영 [F-FOP-11]';
COMMENT ON COLUMN center_copy.created_at IS '생성 시각';
COMMENT ON COLUMN center_copy.updated_at IS '최종 변경 시각';

-- 3.2  자치구 하나를 어느 단위로 나눠 맡겼는지
CREATE TABLE region_district (
    district_code                       varchar(5) NOT NULL,
    assign_level                        varchar(10) NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_region_district PRIMARY KEY (district_code)
);
COMMENT ON TABLE region_district IS '자치구 하나를 어느 단위로 나눠 맡겼는지';
COMMENT ON COLUMN region_district.district_code IS '자치구 코드. 숫자 5자리, 앞자리 0 유지(D-FOP-21) [F-FOP-01]';
COMMENT ON COLUMN region_district.assign_level IS '이 자치구를 통째로 맡겼는지 행정동으로 나눠 맡겼는지 [F-FOP-01]';
COMMENT ON COLUMN region_district.created_at IS '생성 시각';
COMMENT ON COLUMN region_district.updated_at IS '최종 변경 시각';

-- 3.3  센터가 맡은 행정구역 하나
CREATE TABLE center_region (
    region_code                         varchar(10) NOT NULL,
    region_level                        varchar(10) NOT NULL,
    district_code                       varchar(5) NOT NULL,
    center_id                           varchar(40) NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_center_region PRIMARY KEY (region_code)
);
COMMENT ON TABLE center_region IS '센터가 맡은 행정구역 하나';
COMMENT ON COLUMN center_region.region_code IS '행정구역 코드. 자치구면 5자리, 행정동이면 10자리. station 관할 기준표(API-STN-18)의 값 [F-FOP-01·09·11]';
COMMENT ON COLUMN center_region.region_level IS '코드의 단위 [F-FOP-01·11]';
COMMENT ON COLUMN center_region.district_code IS '이 행정구역이 속한 자치구 코드. 행정동이면 관할 기준표에서 같은 쌍으로 받은 값 [F-FOP-01·11]';
COMMENT ON COLUMN center_region.center_id IS '맡은 센터 [F-FOP-01·09·11]';
COMMENT ON COLUMN center_region.created_at IS '생성 시각';
COMMENT ON COLUMN center_region.updated_at IS '최종 변경 시각';

-- 3.4  대여소 한 곳의 사본과 담당 센터
CREATE TABLE station_copy (
    station_id                          varchar(40) NOT NULL,
    district_code                       varchar(5) NOT NULL,
    admin_dong_code                     varchar(10) NOT NULL,
    latitude                            numeric(10,7) NOT NULL,
    longitude                           numeric(10,7) NOT NULL,
    rack_count                          integer NOT NULL,
    status                              varchar(24) NOT NULL,
    station_version                     bigint NOT NULL,
    center_id                           varchar(40),
    is_transfer_pending                 boolean DEFAULT false NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_station_copy PRIMARY KEY (station_id)
);
COMMENT ON TABLE station_copy IS '대여소 한 곳의 사본과 담당 센터';
COMMENT ON COLUMN station_copy.station_id IS '대여소 번호. station이 발급(지자체 번호-UUIDv7, 40자) [F-FOP-01·03·06~09·11·13]';
COMMENT ON COLUMN station_copy.district_code IS '자치구 코드. EV-STN-01의 값 [F-FOP-01·11]';
COMMENT ON COLUMN station_copy.admin_dong_code IS '행정동 코드. EV-STN-01의 값 [F-FOP-01·11]';
COMMENT ON COLUMN station_copy.latitude IS '위도 [F-FOP-06·09]';
COMMENT ON COLUMN station_copy.longitude IS '경도 [F-FOP-06·09]';
COMMENT ON COLUMN station_copy.rack_count IS '거치대 수. 수용량으로 씀(400% 이상이면 포화 긴급, 재고 기준 상한) [F-FOP-03·09]';
COMMENT ON COLUMN station_copy.status IS '대여소 운영 상태. 운영만 자동 노선 후보 [F-FOP-01·03·09·11·13]';
COMMENT ON COLUMN station_copy.station_version IS 'station의 대여소별 버전. 더 큰 값만 반영 [F-FOP-11]';
COMMENT ON COLUMN station_copy.center_id IS '지금 이 대여소를 맡은 센터. 권역에 없는 대여소는 NULL(미배정 지역) [F-FOP-01·03·06·09·11·13]';
COMMENT ON COLUMN station_copy.is_transfer_pending IS '이관 대기. 권역이 바뀌었지만 작업 중 방문이 끝나지 않아 옛 센터에 남아 있음 [F-FOP-01·07·08·09]';
COMMENT ON COLUMN station_copy.created_at IS '생성 시각';
COMMENT ON COLUMN station_copy.updated_at IS '최종 변경 시각';

-- 3.5  배송기사 한 명의 계정 사본, 소속 센터, 적재량, 잠금. 기사 단위 처리의 기준 행
CREATE TABLE driver (
    driver_id                           varchar(40) NOT NULL,
    driver_name                         varchar(100) NOT NULL,
    account_status                      varchar(16) NOT NULL,
    account_version                     bigint NOT NULL,
    center_id                           varchar(40),
    lock_status                         varchar(16) DEFAULT 'NORMAL' NOT NULL,
    stop_request_id                     varchar(40),
    active_session_id                   varchar(40),
    normal_load                         integer DEFAULT 0 NOT NULL,
    broken_load                         integer DEFAULT 0 NOT NULL,
    pending_load                        integer DEFAULT 0 NOT NULL,
    last_latitude                       numeric(10,7),
    last_longitude                      numeric(10,7),
    gps_updated_at                      timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_driver PRIMARY KEY (driver_id)
);
COMMENT ON TABLE driver IS '배송기사 한 명의 계정 사본, 소속 센터, 적재량, 잠금. 기사 단위 처리의 기준 행';
COMMENT ON COLUMN driver.driver_id IS '배송기사 번호. account의 계정 번호 [F-FOP-02~11]';
COMMENT ON COLUMN driver.driver_name IS '이름. EV-ACC-05의 값. 연락처는 저장하지 않음 [F-FOP-02·03]';
COMMENT ON COLUMN driver.account_status IS '계정 상태 사본 [F-FOP-02·05·10·11]';
COMMENT ON COLUMN driver.account_version IS 'account의 계정 변경 버전. 더 큰 값만 반영 [F-FOP-10·11]';
COMMENT ON COLUMN driver.center_id IS '소속 센터. 배정 전이면 NULL [F-FOP-01~03·05~09]';
COMMENT ON COLUMN driver.lock_status IS '잠금 상태 [F-FOP-05·09·10]';
COMMENT ON COLUMN driver.stop_request_id IS '잠금을 건 중지 요청 번호. account가 발급 [F-FOP-10·11]';
COMMENT ON COLUMN driver.active_session_id IS '지금 업무 중인 세션 번호. 없으면 비활성 [F-FOP-01~03·05~10·13]';
COMMENT ON COLUMN driver.normal_load IS '정상 적재량(대). 세션이 끝나도 유지 [F-FOP-01~03·05~10·13]';
COMMENT ON COLUMN driver.broken_load IS '고장 적재량(대). 세션이 끝나도 유지 [F-FOP-01~03·05~10·13]';
COMMENT ON COLUMN driver.pending_load IS '처리 중인 수거·회수·센터 상차 스캔이 잡아 둔 적재 자리(대) [F-FOP-07·08·11]';
COMMENT ON COLUMN driver.last_latitude IS '최근 앱 위치의 위도. 업무 중일 때만 갱신하고 세션이 끝나면 비움(NF-FOP-02) [F-FOP-05·06·09]';
COMMENT ON COLUMN driver.last_longitude IS '최근 앱 위치의 경도 [F-FOP-05·06·09]';
COMMENT ON COLUMN driver.gps_updated_at IS '위치 갱신 시각 [F-FOP-05·06·09]';
COMMENT ON COLUMN driver.created_at IS '생성 시각';
COMMENT ON COLUMN driver.updated_at IS '최종 변경 시각';

-- 3.6  업무 세션 한 번
CREATE TABLE driver_session (
    session_id                          varchar(40) NOT NULL,
    driver_id                           varchar(40) NOT NULL,
    center_id                           varchar(40) NOT NULL,
    status                              varchar(16) DEFAULT 'ACTIVE' NOT NULL,
    started_at                          timestamptz NOT NULL,
    scheduled_departure_at              timestamptz,
    last_plan_departure_at              timestamptz,
    ended_at                            timestamptz,
    end_reason                          varchar(16),
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_driver_session PRIMARY KEY (session_id)
);
COMMENT ON TABLE driver_session IS '업무 세션 한 번';
COMMENT ON COLUMN driver_session.session_id IS '세션 번호. field-ops가 발급 [F-FOP-02·03·05~10]';
COMMENT ON COLUMN driver_session.driver_id IS '배송기사 번호 [F-FOP-05·10]';
COMMENT ON COLUMN driver_session.center_id IS '시작할 때의 소속 센터. 그날 운행의 출발·종료 기준 [F-FOP-05·09]';
COMMENT ON COLUMN driver_session.status IS '세션 상태 [F-FOP-05·10]';
COMMENT ON COLUMN driver_session.started_at IS '업무 시작 시각 [F-FOP-04·05]';
COMMENT ON COLUMN driver_session.scheduled_departure_at IS '업무 시작 시 [출발 시각 - 30분(안), 출발 시각] 구간에 해당할 때 배정된 예정 출발 시각. 구간 밖 시작이면 NULL [F-FOP-05·06·09·13]';
COMMENT ON COLUMN driver_session.last_plan_departure_at IS '직전 확정 노선 편성(F-FOP-09)에서 이 세션의 eta_at 계산에 실제로 적용한 예정 출발 시각. 편성 시점의 현재 시각을 썼거나 확정 계획이 없으면 NULL [F-FOP-06·09]';
COMMENT ON COLUMN driver_session.ended_at IS '종료 시각 [F-FOP-05·10]';
COMMENT ON COLUMN driver_session.end_reason IS '종료 사유 [F-FOP-05·10]';
COMMENT ON COLUMN driver_session.created_at IS '생성 시각';
COMMENT ON COLUMN driver_session.updated_at IS '최종 변경 시각';

-- 3.7  중지 요청 번호 하나에 대한 잠금 판정 결과
CREATE TABLE driver_stop_lock (
    stop_request_id                     varchar(40) NOT NULL,
    driver_id                           varchar(40) NOT NULL,
    status                              varchar(16) NOT NULL,
    active_session_count                integer NOT NULL,
    load_count                          integer NOT NULL,
    decided_at                          timestamptz NOT NULL,
    released_at                         timestamptz,
    released_version                    bigint,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_driver_stop_lock PRIMARY KEY (stop_request_id)
);
COMMENT ON TABLE driver_stop_lock IS '중지 요청 번호 하나에 대한 잠금 판정 결과';
COMMENT ON COLUMN driver_stop_lock.stop_request_id IS '중지 요청 번호. account가 발급 [F-FOP-10·11]';
COMMENT ON COLUMN driver_stop_lock.driver_id IS '배송기사 번호 [F-FOP-10]';
COMMENT ON COLUMN driver_stop_lock.status IS '판정과 그 뒤 상태 [F-FOP-10·11]';
COMMENT ON COLUMN driver_stop_lock.active_session_count IS '판정할 때의 활성 세션 수. 거절 응답에 그대로 다시 줌 [F-FOP-10]';
COMMENT ON COLUMN driver_stop_lock.load_count IS '판정할 때의 적재 대수(정상 + 고장 + 처리 중) [F-FOP-10]';
COMMENT ON COLUMN driver_stop_lock.decided_at IS '판정 시각 [F-FOP-10]';
COMMENT ON COLUMN driver_stop_lock.released_at IS '재개로 잠금을 푼 시각 [F-FOP-11]';
COMMENT ON COLUMN driver_stop_lock.released_version IS '잠금을 푼 재개의 계정 변경 버전 [F-FOP-11]';
COMMENT ON COLUMN driver_stop_lock.created_at IS '생성 시각';
COMMENT ON COLUMN driver_stop_lock.updated_at IS '최종 변경 시각';

-- 3.8  지금 기사 트럭에 실려 있는 자전거 한 대
CREATE TABLE carried_bike (
    bike_no                             varchar(10) NOT NULL,
    driver_id                           varchar(40) NOT NULL,
    load_type                           varchar(8) NOT NULL,
    loaded_scan_id                      varchar(40) NOT NULL,
    loaded_at                           timestamptz NOT NULL,
    reclassified_scan_id                varchar(40),
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_carried_bike PRIMARY KEY (bike_no)
);
COMMENT ON TABLE carried_bike IS '지금 기사 트럭에 실려 있는 자전거 한 대';
COMMENT ON COLUMN carried_bike.bike_no IS '자전거 식별번호(001-000123) [F-FOP-03·07·08·10]';
COMMENT ON COLUMN carried_bike.driver_id IS '싣고 있는 기사 [F-FOP-07·08·10]';
COMMENT ON COLUMN carried_bike.load_type IS '적재 구분 [F-FOP-07·08·10]';
COMMENT ON COLUMN carried_bike.loaded_scan_id IS '실은 스캔의 고유값 [F-FOP-07·08]';
COMMENT ON COLUMN carried_bike.loaded_at IS '실은 시각 [F-FOP-07·08]';
COMMENT ON COLUMN carried_bike.reclassified_scan_id IS '정상에서 고장으로 바꾼 스캔의 고유값(고장 발견, 점검 거절). 한 번만 바꿈 [F-FOP-07·08·11]';
COMMENT ON COLUMN carried_bike.created_at IS '생성 시각';
COMMENT ON COLUMN carried_bike.updated_at IS '최종 변경 시각';

-- 3.9  센터 하나의 지금 유효한 AI 계획과 노선 계획 버전
CREATE TABLE center_state (
    center_id                           varchar(40) NOT NULL,
    current_ai_plan_id                  varchar(80),
    last_policy_seq                     bigint DEFAULT 0 NOT NULL,
    plan_version                        bigint DEFAULT 0 NOT NULL,
    plan_confirmed_at                   timestamptz,
    recalc_requested_seq                bigint DEFAULT 0 NOT NULL,
    recalc_done_seq                     bigint DEFAULT 0 NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_center_state PRIMARY KEY (center_id)
);
COMMENT ON TABLE center_state IS '센터 하나의 지금 유효한 AI 계획과 노선 계획 버전';
COMMENT ON COLUMN center_state.center_id IS '센터 번호 [F-FOP-03·06·09·13]';
COMMENT ON COLUMN center_state.current_ai_plan_id IS '지금 유효한 AI 계획 번호. 받은 적이 없으면 NULL [F-FOP-09]';
COMMENT ON COLUMN center_state.last_policy_seq IS '마지막으로 반영한 정책 순번. EV-PRD-02·03 모두 이 값보다 클 때만 반영 [F-FOP-09]';
COMMENT ON COLUMN center_state.plan_version IS '계획 버전. 이 센터의 방문·작업 편성을 바꿀 때마다 1 올림 [F-FOP-03·06·09·13]';
COMMENT ON COLUMN center_state.plan_confirmed_at IS '마지막으로 편성을 확정한 시각. 운행 현황의 현황 시각 [F-FOP-09·13]';
COMMENT ON COLUMN center_state.recalc_requested_seq IS '재계산을 요청받은 횟수(세션 시작·종료, 작업 완료, 건너뛰기, 거치 거절) [F-FOP-05~09]';
COMMENT ON COLUMN center_state.recalc_done_seq IS '재계산에 반영한 요청 횟수 [F-FOP-09]';
COMMENT ON COLUMN center_state.created_at IS '생성 시각';
COMMENT ON COLUMN center_state.updated_at IS '최종 변경 시각';

-- 3.10  센터가 받은 2시간 전체 계획 한 건
CREATE TABLE ai_plan (
    center_id                           varchar(40) NOT NULL,
    ai_plan_id                          varchar(80) NOT NULL,
    policy_seq                          bigint NOT NULL,
    policy_id                           varchar(80) NOT NULL,
    policy_version                      varchar(40),
    window_start                        timestamptz NOT NULL,
    window_end                          timestamptz NOT NULL,
    initial_target_until                timestamptz,
    source                              varchar(8) NOT NULL,
    received_at                         timestamptz NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_ai_plan PRIMARY KEY (center_id, ai_plan_id)
);
COMMENT ON TABLE ai_plan IS '센터가 받은 2시간 전체 계획 한 건';
COMMENT ON COLUMN ai_plan.center_id IS '센터 번호 [F-FOP-09]';
COMMENT ON COLUMN ai_plan.ai_plan_id IS 'AI 계획 번호. AI가 만든 값을 prediction이 전달 [F-FOP-09]';
COMMENT ON COLUMN ai_plan.policy_seq IS '이 계획을 받은 회차의 정책 순번 [F-FOP-09]';
COMMENT ON COLUMN ai_plan.policy_id IS '정책 번호 [F-FOP-09]';
COMMENT ON COLUMN ai_plan.policy_version IS '정책 모델 버전 [F-FOP-09]';
COMMENT ON COLUMN ai_plan.window_start IS '적용 시간대의 시작(2시간 단위, 포함) [F-FOP-03·06·09]';
COMMENT ON COLUMN ai_plan.window_end IS '적용 시간대의 끝(제외) [F-FOP-03·06·09]';
COMMENT ON COLUMN ai_plan.initial_target_until IS '초기 트럭 목표의 유효 시각 끝(다음 10분 경계). 정책 미적용뿐이거나 조회로 복구한 계획이면 NULL(D-FOP-31) [F-FOP-09]';
COMMENT ON COLUMN ai_plan.source IS '받은 경로 [F-FOP-09]';
COMMENT ON COLUMN ai_plan.received_at IS '받은 시각 [F-FOP-09]';
COMMENT ON COLUMN ai_plan.created_at IS '생성 시각';
COMMENT ON COLUMN ai_plan.updated_at IS '최종 변경 시각';

-- 3.11  계획 한 건에 담긴 대여소 하나의 재고 기준
CREATE TABLE station_stock_basis (
    center_id                           varchar(40) NOT NULL,
    ai_plan_id                          varchar(80) NOT NULL,
    station_id                          varchar(40) NOT NULL,
    min_qty                             integer NOT NULL,
    target_qty                          integer NOT NULL,
    max_qty                             integer NOT NULL,
    is_policy_applied                   boolean NOT NULL,
    recommended_qty                     integer,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_station_stock_basis PRIMARY KEY (center_id, ai_plan_id, station_id)
);
COMMENT ON TABLE station_stock_basis IS '계획 한 건에 담긴 대여소 하나의 재고 기준';
COMMENT ON COLUMN station_stock_basis.center_id IS '센터 번호 [F-FOP-09]';
COMMENT ON COLUMN station_stock_basis.ai_plan_id IS 'AI 계획 번호 [F-FOP-09]';
COMMENT ON COLUMN station_stock_basis.station_id IS '대여소 번호 [F-FOP-03·06·09]';
COMMENT ON COLUMN station_stock_basis.min_qty IS '최소 수량(대) [F-FOP-03·06·09]';
COMMENT ON COLUMN station_stock_basis.target_qty IS '적정 수량(대) [F-FOP-03·06·09]';
COMMENT ON COLUMN station_stock_basis.max_qty IS '최대 수량(대) [F-FOP-03·06·09]';
COMMENT ON COLUMN station_stock_basis.is_policy_applied IS 'AI가 이 대여소에 정책을 적용하는지. false면 정책 미적용이라 처음부터 기존 규칙 [F-FOP-09]';
COMMENT ON COLUMN station_stock_basis.recommended_qty IS 'AI 권장 수량(대). 2시간 계획의 참고값. 조회(API-PRD-07)로 복구한 계획은 NULL(D-FOP-31) [F-FOP-03·09]';
COMMENT ON COLUMN station_stock_basis.created_at IS '생성 시각';
COMMENT ON COLUMN station_stock_basis.updated_at IS '최종 변경 시각';

-- 3.12  대여소 하나의 가장 최근 트럭 목표
CREATE TABLE truck_target (
    station_id                          varchar(40) NOT NULL,
    center_id                           varchar(40) NOT NULL,
    ai_plan_id                          varchar(80) NOT NULL,
    policy_seq                          bigint NOT NULL,
    policy_id                           varchar(80) NOT NULL,
    direction                           varchar(8) NOT NULL,
    target_stock                        integer,
    valid_from                          timestamptz NOT NULL,
    valid_until                         timestamptz NOT NULL,
    source                              varchar(8) NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_truck_target PRIMARY KEY (station_id)
);
COMMENT ON TABLE truck_target IS '대여소 하나의 가장 최근 트럭 목표';
COMMENT ON COLUMN truck_target.station_id IS '대여소 번호 [F-FOP-03·06·09]';
COMMENT ON COLUMN truck_target.center_id IS '이 목표를 받은 센터 [F-FOP-09]';
COMMENT ON COLUMN truck_target.ai_plan_id IS '이 목표가 속한 AI 계획 번호 [F-FOP-09]';
COMMENT ON COLUMN truck_target.policy_seq IS '정책 순번. 더 큰 값만 반영 [F-FOP-09]';
COMMENT ON COLUMN truck_target.policy_id IS '정책 번호 [F-FOP-09]';
COMMENT ON COLUMN truck_target.direction IS '트럭 방향 [F-FOP-03·06·09]';
COMMENT ON COLUMN truck_target.target_stock IS '트럭 목표 재고(대). 방향이 없음이면 NULL [F-FOP-03·06·09]';
COMMENT ON COLUMN truck_target.valid_from IS '유효 구간의 시작(포함). prediction이 그 회차의 결과를 저장한 시각(Prediction D-PRD-19) [F-FOP-09]';
COMMENT ON COLUMN truck_target.valid_until IS '유효 구간의 끝(제외). 다음 10분 경계 [F-FOP-09]';
COMMENT ON COLUMN truck_target.source IS '받은 경로 [F-FOP-09]';
COMMENT ON COLUMN truck_target.created_at IS '생성 시각';
COMMENT ON COLUMN truck_target.updated_at IS '최종 변경 시각';

-- 3.13  센터의 10분 판단 한 회차
CREATE TABLE judgment_round (
    center_id                           varchar(40) NOT NULL,
    round_at                            timestamptz NOT NULL,
    trigger_type                        varchar(16) NOT NULL,
    ai_plan_id                          varchar(80),
    policy_id                           varchar(80),
    policy_seq                          bigint,
    result                              varchar(16),
    reason                              varchar(30),
    ai_station_count                    integer DEFAULT 0 NOT NULL,
    legacy_station_count                integer DEFAULT 0 NOT NULL,
    hold_station_count                  integer DEFAULT 0 NOT NULL,
    unassigned_qty                      integer DEFAULT 0 NOT NULL,
    plan_version                        bigint,
    started_at                          timestamptz NOT NULL,
    finished_at                         timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_judgment_round PRIMARY KEY (center_id, round_at)
);
COMMENT ON TABLE judgment_round IS '센터의 10분 판단 한 회차';
COMMENT ON COLUMN judgment_round.center_id IS '센터 번호 [F-FOP-09]';
COMMENT ON COLUMN judgment_round.round_at IS '회차. 10분 경계 시각 [F-FOP-09]';
COMMENT ON COLUMN judgment_round.trigger_type IS '이 회차를 시작한 계기 [F-FOP-09]';
COMMENT ON COLUMN judgment_round.ai_plan_id IS '판단에 쓴 AI 계획 번호 [F-FOP-09]';
COMMENT ON COLUMN judgment_round.policy_id IS '판단에 쓴 정책 번호 [F-FOP-09]';
COMMENT ON COLUMN judgment_round.policy_seq IS '판단에 쓴 정책 순번 [F-FOP-09]';
COMMENT ON COLUMN judgment_round.result IS '센터의 판단 결과. 진행 중이면 NULL [F-FOP-03·09]';
COMMENT ON COLUMN judgment_round.reason IS '기존 규칙·보류·실패의 사유 코드 [F-FOP-03·09]';
COMMENT ON COLUMN judgment_round.ai_station_count IS 'AI 목표를 적용한 대여소 수 [F-FOP-03·09]';
COMMENT ON COLUMN judgment_round.legacy_station_count IS '기존 규칙으로 판단한 대여소 수 [F-FOP-03·09]';
COMMENT ON COLUMN judgment_round.hold_station_count IS '보류한 대여소 수 [F-FOP-03·09]';
COMMENT ON COLUMN judgment_round.unassigned_qty IS '배정 불가·적재 제약으로 미배정된 수량(대) [F-FOP-03·09]';
COMMENT ON COLUMN judgment_round.plan_version IS '이 회차가 확정한 계획 버전 [F-FOP-09·13]';
COMMENT ON COLUMN judgment_round.started_at IS '시작 시각 [F-FOP-09]';
COMMENT ON COLUMN judgment_round.finished_at IS '끝난 시각 [F-FOP-09]';
COMMENT ON COLUMN judgment_round.created_at IS '생성 시각';
COMMENT ON COLUMN judgment_round.updated_at IS '최종 변경 시각';

-- 3.14  대여소 하나의 마지막 현장 현황과 판단 결과
CREATE TABLE station_status (
    station_id                          varchar(40) NOT NULL,
    available_count                     integer NOT NULL,
    stock_as_of                         timestamptz NOT NULL,
    applied_rule                        varchar(16),
    rule_reason                         varchar(30),
    judged_round_at                     timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_station_status PRIMARY KEY (station_id)
);
COMMENT ON TABLE station_status IS '대여소 하나의 마지막 현장 현황과 판단 결과';
COMMENT ON COLUMN station_status.station_id IS '대여소 번호 [F-FOP-03·06·09]';
COMMENT ON COLUMN station_status.available_count IS '대여 가능 자전거 수(정상 재고). Rent F-RNT-31 현장 현황 조회의 값 [F-FOP-03·06·09]';
COMMENT ON COLUMN station_status.stock_as_of IS 'rental이 준 기준 시각. 더 늦은 값만 반영 [F-FOP-03·06·09]';
COMMENT ON COLUMN station_status.applied_rule IS '마지막 판단에서 이 대여소에 쓴 규칙. 판단 전이면 NULL [F-FOP-03·06·09]';
COMMENT ON COLUMN station_status.rule_reason IS '기존 규칙·보류의 사유 코드 [F-FOP-03·09]';
COMMENT ON COLUMN station_status.judged_round_at IS '그 판단의 회차 [F-FOP-03·09]';
COMMENT ON COLUMN station_status.created_at IS '생성 시각';
COMMENT ON COLUMN station_status.updated_at IS '최종 변경 시각';

-- 3.15  마지막 현장 현황에 든 회수 대상 자전거 한 대
CREATE TABLE recovery_target (
    bike_no                             varchar(10) NOT NULL,
    location_type                       varchar(8) NOT NULL,
    station_id                          varchar(40),
    reason                              varchar(30) NOT NULL,
    last_latitude                       numeric(10,7),
    last_longitude                      numeric(10,7),
    location_checked_at                 timestamptz,
    report_id                           varchar(40),
    report_summary                      varchar(300),
    snapshot_at                         timestamptz NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_recovery_target PRIMARY KEY (bike_no)
);
COMMENT ON TABLE recovery_target IS '마지막 현장 현황에 든 회수 대상 자전거 한 대';
COMMENT ON COLUMN recovery_target.bike_no IS '자전거 식별번호 [F-FOP-03·06·09]';
COMMENT ON COLUMN recovery_target.location_type IS '대여소에 있는지 대여소 밖인지 [F-FOP-03·09]';
COMMENT ON COLUMN recovery_target.station_id IS '거치된 대여소(자동 분실이면 분실 전 대여소) [F-FOP-03·09]';
COMMENT ON COLUMN recovery_target.reason IS 'rental이 준 회수 사유 코드 [F-FOP-03·09]';
COMMENT ON COLUMN recovery_target.last_latitude IS '대여소 밖 대상의 마지막 위치 위도 [F-FOP-03·06]';
COMMENT ON COLUMN recovery_target.last_longitude IS '대여소 밖 대상의 마지막 위치 경도 [F-FOP-03·06]';
COMMENT ON COLUMN recovery_target.location_checked_at IS '마지막 위치를 확인한 시각 [F-FOP-03·06]';
COMMENT ON COLUMN recovery_target.report_id IS 'Report F-RPT-06이 준 회수 필요 신고의 번호. 자전거 식별번호로 맞댄 한 건 [F-FOP-03·08·09]';
COMMENT ON COLUMN recovery_target.report_summary IS '신고 내용 요약 [F-FOP-03·06]';
COMMENT ON COLUMN recovery_target.snapshot_at IS '이 값을 받은 현장 현황의 기준 시각 [F-FOP-03·09]';
COMMENT ON COLUMN recovery_target.created_at IS '생성 시각';
COMMENT ON COLUMN recovery_target.updated_at IS '최종 변경 시각';

-- 3.16  기사의 방문 한 번(대여소, 소속 센터, 대여소 밖 위치)
CREATE TABLE visit (
    visit_id                            varchar(40) NOT NULL,
    driver_id                           varchar(40) NOT NULL,
    session_id                          varchar(40) NOT NULL,
    center_id                           varchar(40) NOT NULL,
    place_type                          varchar(8) NOT NULL,
    station_id                          varchar(40),
    target_latitude                     numeric(10,7),
    target_longitude                    numeric(10,7),
    location_checked_at                 timestamptz,
    visit_seq                           integer NOT NULL,
    status                              varchar(16) DEFAULT 'PLANNED' NOT NULL,
    origin                              varchar(8) NOT NULL,
    is_arrival_protected                boolean DEFAULT false NOT NULL,
    eta_at                              timestamptz,
    plan_version                        bigint NOT NULL,
    started_at                          timestamptz,
    closed_at                           timestamptz,
    close_reason                        varchar(30),
    skip_note                           varchar(200),
    collected_qty                       integer DEFAULT 0 NOT NULL,
    deployed_qty                        integer DEFAULT 0 NOT NULL,
    is_relocation_counted               boolean DEFAULT false NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_visit PRIMARY KEY (visit_id)
);
COMMENT ON TABLE visit IS '기사의 방문 한 번(대여소, 소속 센터, 대여소 밖 위치)';
COMMENT ON COLUMN visit.visit_id IS '방문 번호. field-ops가 발급. EV-FOP-01의 메시지 키 [F-FOP-03·06~09]';
COMMENT ON COLUMN visit.driver_id IS '배송기사 번호 [F-FOP-03·06~09]';
COMMENT ON COLUMN visit.session_id IS '이 방문이 속한 업무 세션 [F-FOP-05~09]';
COMMENT ON COLUMN visit.center_id IS '편성한 센터 [F-FOP-03·09·13]';
COMMENT ON COLUMN visit.place_type IS '방문지 종류 [F-FOP-03·06~09]';
COMMENT ON COLUMN visit.station_id IS '방문할 대여소. 센터·대여소 밖이면 NULL [F-FOP-03·06~09·13]';
COMMENT ON COLUMN visit.target_latitude IS '대여소 밖 방문의 위치 위도. 배정할 때의 마지막 위치 [F-FOP-03·06·08]';
COMMENT ON COLUMN visit.target_longitude IS '대여소 밖 방문의 위치 경도 [F-FOP-03·06·08]';
COMMENT ON COLUMN visit.location_checked_at IS '그 위치를 확인한 시각 [F-FOP-03·06]';
COMMENT ON COLUMN visit.visit_seq IS '기사 노선 안의 방문 순서 [F-FOP-03·06·09]';
COMMENT ON COLUMN visit.status IS '방문 상태 [F-FOP-03·05~10·13]';
COMMENT ON COLUMN visit.origin IS '자동 편성인지 관리자 수동 배정인지 [F-FOP-03·06·09]';
COMMENT ON COLUMN visit.is_arrival_protected IS '도착 임박 보호(목적지 반경 500m(안) 안). 마지막 편성에서 정한 값 [F-FOP-09·13]';
COMMENT ON COLUMN visit.eta_at IS '도착 예정 시각. 기준 시작 시각(세션의 scheduled_departure_at 이전이고 현 세션에 작업 중·완료 방문이 없으면 scheduled_departure_at, 그 외에는 현재 시각)에 직선 거리 × 1.3과 트럭 이동 속도, 앞 방문 순서, 진행 중인 작업의 잔여 시간, 앞 방문지의 상하차 시간을 더해 계산(D-FOP-27·37). 계산할 수 없으면 NULL [F-FOP-09·13]';
COMMENT ON COLUMN visit.plan_version IS '이 방문을 마지막으로 편성한 계획 버전 [F-FOP-06·09]';
COMMENT ON COLUMN visit.started_at IS '첫 QR이 성공해 작업 중이 된 시각 [F-FOP-07·08]';
COMMENT ON COLUMN visit.closed_at IS '완료·건너뜀·취소 시각. 완료면 EV-FOP-01의 완료 시각 [F-FOP-04·06~10]';
COMMENT ON COLUMN visit.close_reason IS '취소·건너뜀·QR 없는 완료·운영 종료 마감 완료의 사유 코드 [F-FOP-03·06~10]';
COMMENT ON COLUMN visit.skip_note IS '기사가 적은 건너뛰기 사유 [F-FOP-06]';
COMMENT ON COLUMN visit.collected_qty IS '이 방문에서 확정한 정상 회수 대수. EV-FOP-01의 정상 수거 확정 대수(D-FOP-25) [F-FOP-04·07]';
COMMENT ON COLUMN visit.deployed_qty IS '이 방문에서 확정한 정상 배치 대수(센터에서 실어 온 것 포함, 미배치 최초 거치 제외) [F-FOP-04·07]';
COMMENT ON COLUMN visit.is_relocation_counted IS '완료 재배치 1건으로 세는 방문. EV-FOP-01을 보낸 방문 [F-FOP-04·07]';
COMMENT ON COLUMN visit.created_at IS '생성 시각';
COMMENT ON COLUMN visit.updated_at IS '최종 변경 시각';

-- 3.17  세부 작업 한 건(작업 번호)
CREATE TABLE visit_task (
    task_id                             varchar(40) NOT NULL,
    center_id                           varchar(40) NOT NULL,
    station_id                          varchar(40),
    work_type                           varchar(16) NOT NULL,
    visit_id                            varchar(40),
    status                              varchar(16) DEFAULT 'OPEN' NOT NULL,
    assigned_qty                        integer NOT NULL,
    done_qty                            integer DEFAULT 0 NOT NULL,
    priority                            smallint NOT NULL,
    applied_rule                        varchar(16),
    origin                              varchar(8) NOT NULL,
    assign_seq                          bigint DEFAULT 0 NOT NULL,
    unassigned_reason                   varchar(30),
    closed_at                           timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_visit_task PRIMARY KEY (task_id)
);
COMMENT ON TABLE visit_task IS '세부 작업 한 건(작업 번호)';
COMMENT ON COLUMN visit_task.task_id IS '작업 번호. field-ops가 발급. 기사가 바뀌어도 같은 번호. rental 호출의 작업 번호, EV-FOP-03의 작업 번호 [F-FOP-03·06~09]';
COMMENT ON COLUMN visit_task.center_id IS '센터 번호 [F-FOP-03·09]';
COMMENT ON COLUMN visit_task.station_id IS '작업할 대여소. 센터 하차와 대여소 밖 회수는 NULL [F-FOP-03·06~09·13]';
COMMENT ON COLUMN visit_task.work_type IS '작업 유형 [F-FOP-03·06~09·13]';
COMMENT ON COLUMN visit_task.visit_id IS '지금 배정된 방문. 기사에게 배정하지 못했으면 NULL(미배정) [F-FOP-03·06~09]';
COMMENT ON COLUMN visit_task.status IS '작업 상태 [F-FOP-03·06~10]';
COMMENT ON COLUMN visit_task.assigned_qty IS '권장 수량이자 배정 예정 수량(대). 회수는 대상 자전거 수, 센터 하차는 편성할 때의 고장 적재량 [F-FOP-03·06·09·13]';
COMMENT ON COLUMN visit_task.done_qty IS '확정한 수량(대) [F-FOP-07·08·09·13]';
COMMENT ON COLUMN visit_task.priority IS '우선 배정 순위. 1 완전 고갈·포화, 2 고장·신고 회수, 3 일반 재배치 [F-FOP-09]';
COMMENT ON COLUMN visit_task.applied_rule IS '수량을 정한 규칙. 정상 수거·배치에만 [F-FOP-03·09]';
COMMENT ON COLUMN visit_task.origin IS '자동 편성인지 관리자 수동 배정인지 [F-FOP-03·09]';
COMMENT ON COLUMN visit_task.assign_seq IS '배정 변경 순서. 배정·해제·목적지·수량이 바뀔 때마다 1 올림. 계획 버전과 따로 셈 [F-FOP-03·09]';
COMMENT ON COLUMN visit_task.unassigned_reason IS '미배정 사유 코드 [F-FOP-03·09]';
COMMENT ON COLUMN visit_task.closed_at IS '완료·취소 시각 [F-FOP-07~10]';
COMMENT ON COLUMN visit_task.created_at IS '생성 시각';
COMMENT ON COLUMN visit_task.updated_at IS '최종 변경 시각';

-- 3.18  회수 작업의 대상 자전거 한 대
CREATE TABLE task_bike (
    task_id                             varchar(40) NOT NULL,
    bike_no                             varchar(10) NOT NULL,
    report_id                           varchar(40),
    report_summary                      varchar(300),
    status                              varchar(16) DEFAULT 'PENDING' NOT NULL,
    closed_at                           timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_task_bike PRIMARY KEY (task_id, bike_no)
);
COMMENT ON TABLE task_bike IS '회수 작업의 대상 자전거 한 대';
COMMENT ON COLUMN task_bike.task_id IS '작업 번호 [F-FOP-03·06·08·09]';
COMMENT ON COLUMN task_bike.bike_no IS '자전거 식별번호 [F-FOP-03·06·08·09]';
COMMENT ON COLUMN task_bike.report_id IS '연결 신고 번호. report의 값 [F-FOP-03·08]';
COMMENT ON COLUMN task_bike.report_summary IS '신고 내용 요약. 기사 앱에 표시 [F-FOP-06]';
COMMENT ON COLUMN task_bike.status IS '대상 자전거의 처리 상태 [F-FOP-03·06·08·09]';
COMMENT ON COLUMN task_bike.closed_at IS '회수·미발견·해제 시각 [F-FOP-08·09]';
COMMENT ON COLUMN task_bike.created_at IS '생성 시각';
COMMENT ON COLUMN task_bike.updated_at IS '최종 변경 시각';

-- 3.19  작업의 배정 변경 한 건을 기사별로 남긴 기록
CREATE TABLE task_assignment_change (
    task_id                             varchar(40) NOT NULL,
    assign_seq                          bigint NOT NULL,
    driver_id                           varchar(40) NOT NULL,
    change_type                         varchar(16) NOT NULL,
    cause                               varchar(16) NOT NULL,
    old_qty                             integer,
    new_qty                             integer,
    old_station_id                      varchar(40),
    new_station_id                      varchar(40),
    plan_version                        bigint NOT NULL,
    valid_until                         timestamptz,
    operator_id                         varchar(40),
    occurred_at                         timestamptz NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_task_assignment_change PRIMARY KEY (task_id, assign_seq, driver_id)
);
COMMENT ON TABLE task_assignment_change IS '작업의 배정 변경 한 건을 기사별로 남긴 기록';
COMMENT ON COLUMN task_assignment_change.task_id IS '작업 번호 [F-FOP-03·09]';
COMMENT ON COLUMN task_assignment_change.assign_seq IS '배정 변경 순서. 같은 변경의 해제와 배정은 같은 값 [F-FOP-03·09]';
COMMENT ON COLUMN task_assignment_change.driver_id IS '이 변경을 알릴 기사 [F-FOP-03·09]';
COMMENT ON COLUMN task_assignment_change.change_type IS '기사에게 일어난 변경 [F-FOP-03·09]';
COMMENT ON COLUMN task_assignment_change.cause IS '변경 원인 [F-FOP-03·06·09]';
COMMENT ON COLUMN task_assignment_change.old_qty IS '이전 권장 수량 [F-FOP-09]';
COMMENT ON COLUMN task_assignment_change.new_qty IS '새 권장 수량 [F-FOP-03·09]';
COMMENT ON COLUMN task_assignment_change.old_station_id IS '이전 목적지. 목적지 변경일 때 [F-FOP-09]';
COMMENT ON COLUMN task_assignment_change.new_station_id IS '새 목적지 [F-FOP-03·09]';
COMMENT ON COLUMN task_assignment_change.plan_version IS '이 변경을 저장한 계획 버전 [F-FOP-03·09]';
COMMENT ON COLUMN task_assignment_change.valid_until IS '알림의 발송 유효 시각. 긴급 회수는 배정 저장부터 10분 [F-FOP-03]';
COMMENT ON COLUMN task_assignment_change.operator_id IS '수동 재배정한 관리자 계정 번호 [F-FOP-03]';
COMMENT ON COLUMN task_assignment_change.occurred_at IS '변경 시각 [F-FOP-03·09]';
COMMENT ON COLUMN task_assignment_change.created_at IS '생성 시각';
COMMENT ON COLUMN task_assignment_change.updated_at IS '최종 변경 시각';

-- 3.20  기사가 건너뛴 대여소의 재할당 제외
CREATE TABLE skip_cooldown (
    driver_id                           varchar(40) NOT NULL,
    station_id                          varchar(40) NOT NULL,
    visit_id                            varchar(40) NOT NULL,
    expires_at                          timestamptz NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_skip_cooldown PRIMARY KEY (driver_id, station_id)
);
COMMENT ON TABLE skip_cooldown IS '기사가 건너뛴 대여소의 재할당 제외';
COMMENT ON COLUMN skip_cooldown.driver_id IS '배송기사 번호 [F-FOP-06·09]';
COMMENT ON COLUMN skip_cooldown.station_id IS '건너뛴 대여소 [F-FOP-06·09]';
COMMENT ON COLUMN skip_cooldown.visit_id IS '건너뛴 방문 번호 [F-FOP-06]';
COMMENT ON COLUMN skip_cooldown.expires_at IS '재할당 제외가 끝나는 시각. 건너뛴 시각 + 30분(안) [F-FOP-06·09]';
COMMENT ON COLUMN skip_cooldown.created_at IS '생성 시각';
COMMENT ON COLUMN skip_cooldown.updated_at IS '최종 변경 시각';

-- 3.21  정비센터 입고 한 건(입고 번호)
CREATE TABLE intake (
    intake_id                           varchar(40) NOT NULL,
    bike_no                             varchar(10) NOT NULL,
    center_id                           varchar(40) NOT NULL,
    source                              varchar(16) NOT NULL,
    status                              varchar(16) DEFAULT 'PROCESSING' NOT NULL,
    driver_id                           varchar(40),
    operator_id                         varchar(40),
    request_key                         varchar(80),
    evidence_memo                       varchar(300),
    pickup_step                         varchar(16) DEFAULT 'NONE' NOT NULL,
    pickup_request_id                   varchar(40),
    completed_at                        timestamptz,
    fail_code                           varchar(30),
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_intake PRIMARY KEY (intake_id)
);
COMMENT ON TABLE intake IS '정비센터 입고 한 건(입고 번호)';
COMMENT ON COLUMN intake.intake_id IS '입고 번호. field-ops가 rental 요청 전에 발급(UUIDv7). rental 입고 요청, EV-FOP-02, bike의 정비 작업이 같은 값을 씀. 증빙 참조를 겸함(D-FOP-20) [F-FOP-03·08·10·11]';
COMMENT ON COLUMN intake.bike_no IS '자전거 식별번호 [F-FOP-03·08·10]';
COMMENT ON COLUMN intake.center_id IS '입고한 정비센터 [F-FOP-03·08·10]';
COMMENT ON COLUMN intake.source IS '입고 경로 [F-FOP-03·08·10]';
COMMENT ON COLUMN intake.status IS '입고 상태 [F-FOP-03·08·10·11]';
COMMENT ON COLUMN intake.driver_id IS '하차한 기사. 관리자 오프라인 입고는 NULL [F-FOP-08·10]';
COMMENT ON COLUMN intake.operator_id IS '증빙을 확인한 관리자 계정 번호(지자체 관리자 또는 중앙 MASTER) [F-FOP-03·10]';
COMMENT ON COLUMN intake.request_key IS '관리자 오프라인 입고 요청의 요청 고유값 [F-FOP-03]';
COMMENT ON COLUMN intake.evidence_memo IS '증빙 메모 [F-FOP-03·10]';
COMMENT ON COLUMN intake.pickup_step IS '오프라인 입고의 앞 단계(미회수 → 운송 중) 진행 [F-FOP-03]';
COMMENT ON COLUMN intake.pickup_request_id IS '앞 단계 요청의 작업 번호(단계별 요청 키). field-ops가 발급 [F-FOP-03]';
COMMENT ON COLUMN intake.completed_at IS '입고 시각. EV-FOP-02의 completed_at [F-FOP-03·08·10]';
COMMENT ON COLUMN intake.fail_code IS 'rental이 준 미반영 사유 코드 [F-FOP-03·08]';
COMMENT ON COLUMN intake.created_at IS '생성 시각';
COMMENT ON COLUMN intake.updated_at IS '최종 변경 시각';

-- 3.22  QR 스캔 한 건
CREATE TABLE scan (
    scan_id                             varchar(40) NOT NULL,
    driver_id                           varchar(40) NOT NULL,
    session_id                          varchar(40) NOT NULL,
    bike_no                             varchar(10) NOT NULL,
    scan_type                           varchar(16) NOT NULL,
    status                              varchar(16) DEFAULT 'PROCESSING' NOT NULL,
    visit_id                            varchar(40),
    task_id                             varchar(40),
    station_id                          varchar(40),
    center_id                           varchar(40),
    intake_id                           varchar(40),
    load_type                           varchar(8),
    is_inspection                       boolean DEFAULT false NOT NULL,
    is_reclassified                     boolean DEFAULT false NOT NULL,
    fail_code                           varchar(30),
    rental_station_status               varchar(24),
    fault_note                          varchar(200),
    device_latitude                     numeric(10,7),
    device_longitude                    numeric(10,7),
    is_manual_place                     boolean DEFAULT false NOT NULL,
    scanned_at                          timestamptz NOT NULL,
    settled_at                          timestamptz,
    check_count                         integer DEFAULT 0 NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_scan PRIMARY KEY (scan_id)
);
COMMENT ON TABLE scan IS 'QR 스캔 한 건';
COMMENT ON COLUMN scan.scan_id IS '스캔 고유값. 기사 앱이 만든 UUID. rental 호출의 멱등 키 [F-FOP-07·08·11]';
COMMENT ON COLUMN scan.driver_id IS '배송기사 번호 [F-FOP-02~11]';
COMMENT ON COLUMN scan.session_id IS '스캔한 업무 세션 [F-FOP-05·07·08]';
COMMENT ON COLUMN scan.bike_no IS '자전거 식별번호 [F-FOP-03·07·08·11]';
COMMENT ON COLUMN scan.scan_type IS '스캔 구분 [F-FOP-07·08·11]';
COMMENT ON COLUMN scan.status IS '스캔 상태 [F-FOP-05·07·08·10·11]';
COMMENT ON COLUMN scan.visit_id IS '이 스캔이 속한 방문 [F-FOP-07·08·11]';
COMMENT ON COLUMN scan.task_id IS 'rental에 준 작업 번호. 예정에 없던 작업이면 NULL [F-FOP-07·08]';
COMMENT ON COLUMN scan.station_id IS '스캔한 대여소 [F-FOP-07·08]';
COMMENT ON COLUMN scan.center_id IS '스캔한 센터 [F-FOP-07·08]';
COMMENT ON COLUMN scan.intake_id IS '센터 입고 스캔이 먼저 발급한 입고 번호 [F-FOP-08·11]';
COMMENT ON COLUMN scan.load_type IS '확정한 뒤 이 자전거의 적재 구분. 적재가 바뀌지 않는 스캔은 NULL [F-FOP-07·08]';
COMMENT ON COLUMN scan.is_inspection IS '점검 자전거였는지(수거 응답의 점검, 거치·센터 상하차의 점검 거절) [F-FOP-07·11]';
COMMENT ON COLUMN scan.is_reclassified IS '이 스캔으로 정상 적재를 고장으로 바꿨는지. 스캔당 한 번 [F-FOP-07·11]';
COMMENT ON COLUMN scan.fail_code IS '실패 사유 코드. rental의 거절 사유 [F-FOP-07·08·11]';
COMMENT ON COLUMN scan.rental_station_status IS '운영하지 않는 대여소 거절 때 rental이 준 대여소 운영 상태 [F-FOP-07]';
COMMENT ON COLUMN scan.fault_note IS '고장 내용(작업 중 고장 발견) [F-FOP-07]';
COMMENT ON COLUMN scan.device_latitude IS '단말 GPS 위도. 누락이면 NULL [F-FOP-07·08]';
COMMENT ON COLUMN scan.device_longitude IS '단말 GPS 경도 [F-FOP-07·08]';
COMMENT ON COLUMN scan.is_manual_place IS 'GPS 없이 기사가 대여소를 직접 고른 스캔 [F-FOP-07·08]';
COMMENT ON COLUMN scan.scanned_at IS '스캔 시각(단말) [F-FOP-04·06~08·11]';
COMMENT ON COLUMN scan.settled_at IS '확정·실패로 정리한 시각 [F-FOP-07·08·11]';
COMMENT ON COLUMN scan.check_count IS '30초 자동 확인이 rental을 다시 부른 횟수 [F-FOP-11]';
COMMENT ON COLUMN scan.created_at IS '생성 시각';
COMMENT ON COLUMN scan.updated_at IS '최종 변경 시각';

-- 3.23  자전거별 현장 미발견 보고 한 건
CREATE TABLE not_found_report (
    not_found_id                        varchar(40) NOT NULL,
    request_key                         varchar(80) NOT NULL,
    driver_id                           varchar(40) NOT NULL,
    visit_id                            varchar(40) NOT NULL,
    task_id                             varchar(40) NOT NULL,
    bike_no                             varchar(10) NOT NULL,
    report_id                           varchar(40),
    memo                                varchar(300) NOT NULL,
    reported_at                         timestamptz NOT NULL,
    status                              varchar(16) DEFAULT 'PROCESSING' NOT NULL,
    settled_at                          timestamptz,
    fail_code                           varchar(30),
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_not_found_report PRIMARY KEY (not_found_id)
);
COMMENT ON TABLE not_found_report IS '자전거별 현장 미발견 보고 한 건';
COMMENT ON COLUMN not_found_report.not_found_id IS '미발견 번호. field-ops가 발급. rental에 보고 번호로 주고, rental이 미회수 전환의 근거 번호로 씀(Rent D-RNT-154) [F-FOP-03·08]';
COMMENT ON COLUMN not_found_report.request_key IS '기사 앱이 보낸 요청 고유값 [F-FOP-08]';
COMMENT ON COLUMN not_found_report.driver_id IS '배송기사 번호 [F-FOP-08]';
COMMENT ON COLUMN not_found_report.visit_id IS '방문 번호 [F-FOP-08]';
COMMENT ON COLUMN not_found_report.task_id IS 'rental에 준 작업 번호 [F-FOP-08]';
COMMENT ON COLUMN not_found_report.bike_no IS '대상 자전거 식별번호 [F-FOP-03·08]';
COMMENT ON COLUMN not_found_report.report_id IS '연결 신고 번호 [F-FOP-03·08]';
COMMENT ON COLUMN not_found_report.memo IS '미발견 메모(5~300자) [F-FOP-03·08]';
COMMENT ON COLUMN not_found_report.reported_at IS '보고 시각. rental에 신고 시각으로 줌 [F-FOP-03·08]';
COMMENT ON COLUMN not_found_report.status IS 'rental 장기 미회수 반영 상태 [F-FOP-03·08]';
COMMENT ON COLUMN not_found_report.settled_at IS '반영 완료·실패로 정리한 시각 [F-FOP-08]';
COMMENT ON COLUMN not_found_report.fail_code IS 'rental이 준 거절 사유 코드 [F-FOP-08]';
COMMENT ON COLUMN not_found_report.created_at IS '생성 시각';
COMMENT ON COLUMN not_found_report.updated_at IS '최종 변경 시각';

-- 3.24  이 지역의 지자체 상태 사본과 종료 반영·정리 기록
CREATE TABLE tenant_snapshot (
    singleton_id                        smallint DEFAULT 1 NOT NULL,
    current_status                      varchar(16) NOT NULL,
    applied_no                          bigint NOT NULL,
    applied_at                          timestamptz NOT NULL,
    latest_change_no                    bigint NOT NULL,
    reservation_no                      bigint,
    scheduled_status                    varchar(16),
    scheduled_at                        timestamptz,
    history_checked_no                  bigint NOT NULL,
    closure_applied_no                  bigint,
    closure_reflected_at                timestamptz,
    cleanup_done_at                     timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_tenant_snapshot PRIMARY KEY (singleton_id)
);
COMMENT ON TABLE tenant_snapshot IS '이 지역의 지자체 상태 사본과 종료 반영·정리 기록';
COMMENT ON COLUMN tenant_snapshot.singleton_id IS '지역 스키마 안의 단일 행 표시 [F-FOP-04·05·10·11]';
COMMENT ON COLUMN tenant_snapshot.current_status IS '적용 확정된 현재 상태 [F-FOP-05·10·11]';
COMMENT ON COLUMN tenant_snapshot.applied_no IS '현재 적용 번호 [F-FOP-10·11]';
COMMENT ON COLUMN tenant_snapshot.applied_at IS '현재 상태의 실제 적용 시각 [F-FOP-10·11]';
COMMENT ON COLUMN tenant_snapshot.latest_change_no IS '예정 등록·교체·취소를 포함한 최신 변경 번호. 줄이지 않음 [F-FOP-10·11]';
COMMENT ON COLUMN tenant_snapshot.reservation_no IS '남은 예정의 예약 번호 [F-FOP-11]';
COMMENT ON COLUMN tenant_snapshot.scheduled_status IS '예정 상태. 운영 종료 예정이면 기사 앱에 하차 안내 [F-FOP-05·10·11]';
COMMENT ON COLUMN tenant_snapshot.scheduled_at IS '예정의 적용 시각 [F-FOP-05·10·11]';
COMMENT ON COLUMN tenant_snapshot.history_checked_no IS '활성 기간 이력까지 반영한 마지막 적용 번호 [F-FOP-11]';
COMMENT ON COLUMN tenant_snapshot.closure_applied_no IS '운영 종료를 반영한(세션 종료·작업 취소를 마친) 적용 번호. 실제 종료 확정 번호와 비교 [F-FOP-10]';
COMMENT ON COLUMN tenant_snapshot.closure_reflected_at IS '운영 종료를 반영한 시각 [F-FOP-10]';
COMMENT ON COLUMN tenant_snapshot.cleanup_done_at IS '정리 조건(잔여 0건)을 처음 충족한 시각 [F-FOP-10]';
COMMENT ON COLUMN tenant_snapshot.created_at IS '생성 시각';
COMMENT ON COLUMN tenant_snapshot.updated_at IS '최종 변경 시각';

-- 3.25  지자체가 실제로 활성이던 기간 하나
CREATE TABLE tenant_active_period (
    start_applied_no                    bigint NOT NULL,
    singleton_id                        smallint DEFAULT 1 NOT NULL,
    start_date                          date NOT NULL,
    end_applied_no                      bigint,
    end_date                            date,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_tenant_active_period PRIMARY KEY (start_applied_no)
);
COMMENT ON TABLE tenant_active_period IS '지자체가 실제로 활성이던 기간 하나';
COMMENT ON COLUMN tenant_active_period.start_applied_no IS '활성으로 바뀐 적용 확정의 적용 번호 [F-FOP-11]';
COMMENT ON COLUMN tenant_active_period.singleton_id IS 'tenant_snapshot의 단일 행 [F-FOP-11]';
COMMENT ON COLUMN tenant_active_period.start_date IS '활성 시작일. 실제 적용 시각의 날짜(KST) [F-FOP-04·11]';
COMMENT ON COLUMN tenant_active_period.end_applied_no IS '활성이 끝난 적용 확정의 적용 번호 [F-FOP-11]';
COMMENT ON COLUMN tenant_active_period.end_date IS '활성 종료일. 실제 적용 시각의 날짜(KST) [F-FOP-04·11]';
COMMENT ON COLUMN tenant_active_period.created_at IS '생성 시각';
COMMENT ON COLUMN tenant_active_period.updated_at IS '최종 변경 시각';

-- 3.26  운영 종료 확정 때 트럭에 남아 있던 자전거 한 대의 인계
CREATE TABLE closure_handover (
    closure_applied_no                  bigint NOT NULL,
    bike_no                             varchar(10) NOT NULL,
    driver_id                           varchar(40) NOT NULL,
    load_type                           varchar(8) NOT NULL,
    status                              varchar(16) DEFAULT 'WAITING' NOT NULL,
    center_id                           varchar(40),
    evidence_memo                       varchar(300),
    confirmed_by                        varchar(40),
    confirmed_at                        timestamptz,
    action                              varchar(8),
    unload_request_id                   varchar(40),
    intake_id                           varchar(40),
    last_reject_code                    varchar(30),
    done_at                             timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_closure_handover PRIMARY KEY (closure_applied_no, bike_no)
);
COMMENT ON TABLE closure_handover IS '운영 종료 확정 때 트럭에 남아 있던 자전거 한 대의 인계';
COMMENT ON COLUMN closure_handover.closure_applied_no IS '종료 확정 번호(운영 종료를 적용 확정한 상태 변경 번호) [F-FOP-10]';
COMMENT ON COLUMN closure_handover.bike_no IS '자전거 식별번호 [F-FOP-10]';
COMMENT ON COLUMN closure_handover.driver_id IS '싣고 있던 기사 [F-FOP-10]';
COMMENT ON COLUMN closure_handover.load_type IS '종료 확정 때의 적재 구분 [F-FOP-10]';
COMMENT ON COLUMN closure_handover.status IS '인계와 반영의 진행 [F-FOP-10]';
COMMENT ON COLUMN closure_handover.center_id IS '인계받은 센터 [F-FOP-10]';
COMMENT ON COLUMN closure_handover.evidence_memo IS '인계 증빙 [F-FOP-10]';
COMMENT ON COLUMN closure_handover.confirmed_by IS '확인한 중앙 MASTER 계정 번호 [F-FOP-10]';
COMMENT ON COLUMN closure_handover.confirmed_at IS '확인 시각 [F-FOP-10]';
COMMENT ON COLUMN closure_handover.action IS 'rental에 요청한 처리 [F-FOP-10]';
COMMENT ON COLUMN closure_handover.unload_request_id IS '정상 하차 요청의 작업 번호. field-ops가 발급 [F-FOP-10]';
COMMENT ON COLUMN closure_handover.intake_id IS '고장 입고의 입고 번호 [F-FOP-10]';
COMMENT ON COLUMN closure_handover.last_reject_code IS '마지막 거절 사유 코드(증빙 누락, 상태 불일치 등) [F-FOP-10]';
COMMENT ON COLUMN closure_handover.done_at IS '증빙과 rental 반영을 모두 확인하고 적재 목록에서 뺀 시각 [F-FOP-10]';
COMMENT ON COLUMN closure_handover.created_at IS '생성 시각';
COMMENT ON COLUMN closure_handover.updated_at IS '최종 변경 시각';

-- 3.27  지자체가 설정한 배송기사 재배치 작업 출발 시간 하나
CREATE TABLE relocation_departure_time (
    departure_time                      time NOT NULL,
    updated_by                          varchar(40) NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_relocation_departure_time PRIMARY KEY (departure_time)
);
COMMENT ON TABLE relocation_departure_time IS '지자체가 설정한 배송기사 재배치 작업 출발 시간 하나';
COMMENT ON COLUMN relocation_departure_time.departure_time IS '재배치 작업 출발 시간(KST HH:mm:00). 하루 복수 설정 [F-FOP-04·05·06·09]';
COMMENT ON COLUMN relocation_departure_time.updated_by IS '마지막으로 설정·수정한 관리자 계정 번호 [F-FOP-04]';
COMMENT ON COLUMN relocation_departure_time.created_at IS '생성 시각';
COMMENT ON COLUMN relocation_departure_time.updated_at IS '최종 변경 시각';

-- 3.28  하루 한 번 사본 대조의 대상별 진행
CREATE TABLE copy_sync (
    target                              varchar(16) NOT NULL,
    last_run_on                         date,
    resume_cursor                       varchar(200),
    last_success_at                     timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_copy_sync PRIMARY KEY (target)
);
COMMENT ON TABLE copy_sync IS '하루 한 번 사본 대조의 대상별 진행';
COMMENT ON COLUMN copy_sync.target IS '대조 대상 [F-FOP-11]';
COMMENT ON COLUMN copy_sync.last_run_on IS '마지막으로 대조를 시작한 날짜(KST) [F-FOP-11]';
COMMENT ON COLUMN copy_sync.resume_cursor IS '실패한 구간의 시작 위치. 끝까지 마쳤으면 NULL [F-FOP-11]';
COMMENT ON COLUMN copy_sync.last_success_at IS '마지막으로 끝까지 마친 시각 [F-FOP-11]';
COMMENT ON COLUMN copy_sync.created_at IS '생성 시각';
COMMENT ON COLUMN copy_sync.updated_at IS '최종 변경 시각';

-- 3.29  권역·기사 소속·재배치 출발 시간 변경 한 건의 감사 기록
CREATE TABLE assignment_audit (
    audit_id                            bigint GENERATED ALWAYS AS IDENTITY NOT NULL,
    request_id                          text NOT NULL,
    operator_id                         varchar(40) NOT NULL,
    target_type                         varchar(16) NOT NULL,
    target_id                           varchar(40) NOT NULL,
    before_value                        jsonb NOT NULL,
    after_value                         jsonb NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_assignment_audit PRIMARY KEY (audit_id)
);
COMMENT ON TABLE assignment_audit IS '권역·기사 소속·재배치 출발 시간 변경 한 건의 감사 기록';
COMMENT ON COLUMN assignment_audit.audit_id IS '감사 기록 번호 [F-FOP-01·02·04]';
COMMENT ON COLUMN assignment_audit.request_id IS '요청 추적 번호(X-Request-ID) [NF-FOP-03]';
COMMENT ON COLUMN assignment_audit.operator_id IS '변경한 관리자 계정 번호 [F-FOP-01·02·04]';
COMMENT ON COLUMN assignment_audit.target_type IS '변경 대상 구분 [F-FOP-01·02·04]';
COMMENT ON COLUMN assignment_audit.target_id IS '변경 대상 번호(센터·기사·지자체 번호) [F-FOP-01·02·04]';
COMMENT ON COLUMN assignment_audit.before_value IS '변경 전 값 스냅샷 [F-FOP-01·02·04]';
COMMENT ON COLUMN assignment_audit.after_value IS '변경 후 값 스냅샷 [F-FOP-01·02·04]';
COMMENT ON COLUMN assignment_audit.created_at IS '기록 시각';

-- 3.30  미발견 보고 요청 고유값(최초 키·복구 키) 매핑
CREATE TABLE not_found_request_key (
    driver_id                           varchar(40) NOT NULL,
    request_key                         varchar(80) NOT NULL,
    not_found_id                        varchar(40) NOT NULL,
    visit_id                            varchar(40) NOT NULL,
    bike_no                             varchar(10) NOT NULL,
    memo                                varchar(300) NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_not_found_request_key PRIMARY KEY (driver_id, request_key)
);
COMMENT ON TABLE not_found_request_key IS '미발견 보고 요청 고유값(최초 키·복구 키) 매핑';
COMMENT ON COLUMN not_found_request_key.driver_id IS '배송기사 번호 [F-FOP-08]';
COMMENT ON COLUMN not_found_request_key.request_key IS '기사 앱이 보낸 요청 고유값(최초 요청 또는 PROCESSING 복구 요청) [F-FOP-08]';
COMMENT ON COLUMN not_found_request_key.not_found_id IS '연결된 미발견 번호 [F-FOP-08]';
COMMENT ON COLUMN not_found_request_key.visit_id IS '그 요청 고유값으로 보낸 방문 번호(내용 충돌 판정용) [F-FOP-08]';
COMMENT ON COLUMN not_found_request_key.bike_no IS '그 요청 고유값으로 보낸 자전거 식별번호(내용 충돌 판정용) [F-FOP-08]';
COMMENT ON COLUMN not_found_request_key.memo IS '그 요청 고유값으로 보낸 미발견 메모(내용 충돌 판정용) [F-FOP-08]';
COMMENT ON COLUMN not_found_request_key.created_at IS '생성 시각';

-- 02  유일 제약과 검사 제약

-- center_copy
ALTER TABLE center_copy
    ADD CONSTRAINT ck_center_status CHECK (
        use_status IN ('ENABLED','DISABLED')
    );  -- 허용된 값만 저장
ALTER TABLE center_copy
    ADD CONSTRAINT ck_center_coord CHECK (
        latitude BETWEEN -90 AND 90 AND longitude BETWEEN -180 AND 180 AND center_version >= 1
    );  -- 좌표와 버전의 범위

-- region_district
ALTER TABLE region_district
    ADD CONSTRAINT uq_rdist_level UNIQUE (district_code, assign_level);  -- `center_region`의 FK가 가리키는 대상. 자치구 하나에 단위 하나만 있게 함
ALTER TABLE region_district
    ADD CONSTRAINT ck_rdist_code CHECK (
        district_code ~ '^[0-9]{5}$' AND assign_level IN ('DISTRICT','DONG')
    );  -- 코드 형식과 허용된 단위

-- center_region
ALTER TABLE center_region
    ADD CONSTRAINT ck_cregion_code CHECK (
        (region_level = 'DISTRICT' AND region_code = district_code) OR (region_level = 'DONG' AND region_code ~ '^[0-9]{10}$')
    );  -- 자치구 행은 코드가 자치구 코드와 같고, 행정동 행은 10자리

-- station_copy
ALTER TABLE station_copy
    ADD CONSTRAINT ck_station_status CHECK (
        status IN ('WAIT_INSTALL','OPERATING','PAUSED','CLOSED')
    );  -- 허용된 상태만 저장
ALTER TABLE station_copy
    ADD CONSTRAINT ck_station_code CHECK (
        district_code ~ '^[0-9]{5}$' AND admin_dong_code ~ '^[0-9]{10}$'
    );  -- 행정구역 코드 형식
ALTER TABLE station_copy
    ADD CONSTRAINT ck_station_range CHECK (
        latitude BETWEEN -90 AND 90 AND longitude BETWEEN -180 AND 180 AND rack_count >= 1 AND station_version >= 1
    );  -- 좌표·거치대 수·버전의 범위
ALTER TABLE station_copy
    ADD CONSTRAINT ck_station_transfer CHECK (
        NOT is_transfer_pending OR center_id IS NOT NULL
    );  -- 이관 대기는 옛 센터가 있을 때만

-- driver
ALTER TABLE driver
    ADD CONSTRAINT ck_driver_status CHECK (
        account_status IN ('ACTIVE','STOPPING','STOPPED') AND lock_status IN ('NORMAL','STOP_PENDING') AND account_version >= 0
    );  -- 허용된 값만 저장
ALTER TABLE driver
    ADD CONSTRAINT ck_driver_load CHECK (
        normal_load >= 0 AND broken_load >= 0 AND pending_load >= 0 AND normal_load + broken_load + pending_load <= 15
    );  -- 적재 15대 한도. 처리 중인 스캔이 잡은 자리까지 합쳐 넘지 않음
ALTER TABLE driver
    ADD CONSTRAINT ck_driver_lock CHECK (
        (lock_status = 'STOP_PENDING') = (stop_request_id IS NOT NULL)
    );  -- 잠금에는 중지 요청 번호가 있음
ALTER TABLE driver
    ADD CONSTRAINT ck_driver_session CHECK (
        active_session_id IS NULL OR (center_id IS NOT NULL AND lock_status = 'NORMAL')
    );  -- 소속 센터가 있고 잠기지 않은 기사만 `업무 중`
ALTER TABLE driver
    ADD CONSTRAINT ck_driver_gps CHECK (
        (last_latitude IS NULL) = (last_longitude IS NULL) AND (last_latitude IS NULL) = (gps_updated_at IS NULL) AND (last_latitude IS NULL OR (last_latitude BETWEEN -90 AND 90 AND last_longitude BETWEEN -180 AND 180))
    );  -- 위치 세 값은 함께 있거나 함께 빔

-- driver_session
CREATE UNIQUE INDEX uq_dsess_active ON driver_session (driver_id)
    WHERE status = 'ACTIVE';  -- 기사당 활성 세션 하나. `driver.active_session_id` 조건과 함께 이중으로 막음
ALTER TABLE driver_session
    ADD CONSTRAINT ck_dsess_departure CHECK (
        (scheduled_departure_at IS NULL OR scheduled_departure_at >= started_at) AND (last_plan_departure_at IS NULL OR (scheduled_departure_at IS NOT NULL AND last_plan_departure_at = scheduled_departure_at))
    );  -- 예정 출발 시각은 시작 시각 이상이고, 계획 적용 출발 시각은 예정 출발 시각이 있을 때 그 값과 같거나 NULL
ALTER TABLE driver_session
    ADD CONSTRAINT ck_dsess_status CHECK (
        status IN ('ACTIVE','ENDED') AND (status = 'ACTIVE') = (ended_at IS NULL) AND (ended_at IS NULL) = (end_reason IS NULL) AND (end_reason IS NULL OR end_reason IN ('DRIVER','TENANT_ENDED'))
    );  -- 진행 중일 때만 종료 시각과 사유가 빔

-- driver_stop_lock
CREATE UNIQUE INDEX uq_dlock_locked ON driver_stop_lock (driver_id)
    WHERE status = 'LOCKED';  -- 기사당 걸린 잠금 하나. 다른 번호의 잠금 요청은 거절
ALTER TABLE driver_stop_lock
    ADD CONSTRAINT ck_dlock_status CHECK (
        status IN ('LOCKED','RELEASED','REJECTED') AND active_session_count >= 0 AND load_count >= 0
    );  -- 허용된 값만 저장
ALTER TABLE driver_stop_lock
    ADD CONSTRAINT ck_dlock_released CHECK (
        (status = 'RELEASED') = (released_at IS NOT NULL) AND (released_at IS NULL) = (released_version IS NULL)
    );  -- 풀린 잠금에만 해제 시각과 버전이 있음
ALTER TABLE driver_stop_lock
    ADD CONSTRAINT ck_dlock_allowed CHECK (
        status = 'REJECTED' OR (active_session_count = 0 AND load_count = 0)
    );  -- 세션이 없고 적재가 0일 때만 잠금 허용

-- carried_bike
ALTER TABLE carried_bike
    ADD CONSTRAINT ck_carry_type CHECK (
        bike_no ~ '^[0-9]{3}-[0-9]{6}$' AND load_type IN ('NORMAL','BROKEN') AND (reclassified_scan_id IS NULL OR load_type = 'BROKEN')
    );  -- 식별번호 형식과 적재 구분. 재분류한 자전거는 고장

-- center_state
ALTER TABLE center_state
    ADD CONSTRAINT ck_cstate_range CHECK (
        last_policy_seq >= 0 AND plan_version >= 0 AND recalc_done_seq >= 0 AND recalc_done_seq <= recalc_requested_seq
    );  -- 순번과 버전의 범위

-- ai_plan
ALTER TABLE ai_plan
    ADD CONSTRAINT ck_aplan_range CHECK (
        policy_seq > 0 AND window_start < window_end AND source IN ('EVENT','QUERY') AND (initial_target_until IS NULL OR initial_target_until > window_start)
    );  -- 순번·시간대·경로의 범위

-- station_stock_basis
ALTER TABLE station_stock_basis
    ADD CONSTRAINT ck_basis_range CHECK (
        0 <= min_qty AND min_qty <= target_qty AND target_qty <= max_qty AND (recommended_qty IS NULL OR recommended_qty >= 0)
    );  -- `0 ≤ 최소 ≤ 적정 ≤ 최대`

-- truck_target
ALTER TABLE truck_target
    ADD CONSTRAINT ck_ttarget_direction CHECK (
        direction IN ('DEPLOY','COLLECT','NONE') AND (direction = 'NONE') = (target_stock IS NULL) AND (target_stock IS NULL OR target_stock >= 0)
    );  -- `없음`이 아니면 목표 재고가 있음
ALTER TABLE truck_target
    ADD CONSTRAINT ck_ttarget_range CHECK (
        policy_seq > 0 AND valid_from < valid_until AND source IN ('PLAN','TARGET','QUERY')
    );  -- 순번·유효 구간·경로의 범위

-- judgment_round
ALTER TABLE judgment_round
    ADD CONSTRAINT ck_round_result CHECK (
        trigger_type IN ('PLAN_EVENT','TARGET_EVENT','DEADLINE') AND (result IS NULL OR result IN ('AI_TARGET','LEGACY_RULE','HOLD','FAILED')) AND (result IS NULL) = (finished_at IS NULL)
    );  -- 허용된 값. 끝난 회차에만 결과가 있음
ALTER TABLE judgment_round
    ADD CONSTRAINT ck_round_reason CHECK (
        result IS NULL OR result = 'AI_TARGET' OR reason IS NOT NULL
    );  -- 기존 규칙·보류·실패에는 사유가 있음
ALTER TABLE judgment_round
    ADD CONSTRAINT ck_round_count CHECK (
        ai_station_count >= 0 AND legacy_station_count >= 0 AND hold_station_count >= 0 AND unassigned_qty >= 0
    );  -- 수의 범위

-- station_status
ALTER TABLE station_status
    ADD CONSTRAINT ck_sstat_rule CHECK (
        available_count >= 0 AND (applied_rule IS NULL OR applied_rule IN ('AI_TARGET','LEGACY_RULE','HOLD')) AND (applied_rule IS NULL) = (judged_round_at IS NULL)
    );  -- 허용된 값. 판단한 대여소에만 회차가 있음
ALTER TABLE station_status
    ADD CONSTRAINT ck_sstat_reason CHECK (
        applied_rule IS NULL OR applied_rule = 'AI_TARGET' OR rule_reason IS NOT NULL
    );  -- 기존 규칙·보류에는 사유가 있음

-- recovery_target
ALTER TABLE recovery_target
    ADD CONSTRAINT ck_rtarget_place CHECK (
        bike_no ~ '^[0-9]{3}-[0-9]{6}$' AND location_type IN ('STATION','OUTSIDE') AND ((location_type = 'STATION' AND station_id IS NOT NULL) OR (location_type = 'OUTSIDE' AND station_id IS NULL AND last_latitude IS NOT NULL AND last_longitude IS NOT NULL AND location_checked_at IS NOT NULL))
    );  -- 대여소 대상에는 대여소가, 대여소 밖 대상에는 위치와 확인 시각이 있음
ALTER TABLE recovery_target
    ADD CONSTRAINT ck_rtarget_coord CHECK (
        (last_latitude IS NULL) = (last_longitude IS NULL) AND (last_latitude IS NULL OR (last_latitude BETWEEN -90 AND 90 AND last_longitude BETWEEN -180 AND 180))
    );  -- 좌표는 함께 있고 범위 안

-- visit
CREATE UNIQUE INDEX uq_visit_working ON visit (driver_id)
    WHERE status = 'WORKING';  -- 기사당 `작업 중` 방문 하나. 앞 대여소를 완료하지 않으면 다음 대여소의 첫 스캔이 걸림
CREATE UNIQUE INDEX uq_visit_open_station ON visit (driver_id, station_id)
    WHERE status IN ('PLANNED','WORKING');  -- 기사의 같은 대여소 미완료 방문은 하나. 정상 작업과 고장 회수를 한 방문에 묶음
ALTER TABLE visit
    ADD CONSTRAINT ck_visit_status CHECK (
        status IN ('PLANNED','WORKING','DONE','SKIPPED','CANCELED') AND origin IN ('AUTO','MANUAL') AND visit_seq >= 0 AND plan_version >= 0
    );  -- 허용된 값만 저장
ALTER TABLE visit
    ADD CONSTRAINT ck_visit_place CHECK (
        place_type IN ('STATION','CENTER','OUTSIDE') AND (place_type = 'STATION') = (station_id IS NOT NULL) AND (place_type = 'OUTSIDE') = (target_latitude IS NOT NULL) AND (target_latitude IS NULL) = (target_longitude IS NULL) AND (target_latitude IS NULL) = (location_checked_at IS NULL) AND (place_type <> 'OUTSIDE' OR origin = 'MANUAL')
    );  -- 대여소 방문에는 대여소가, 대여소 밖 방문에는 위치와 확인 시각이 있음. 대여소 밖 방문은 수동 배정만
ALTER TABLE visit
    ADD CONSTRAINT ck_visit_time CHECK (
        (status IN ('PLANNED','WORKING')) = (closed_at IS NULL) AND (status <> 'WORKING' OR started_at IS NOT NULL) AND (status NOT IN ('SKIPPED','CANCELED') OR close_reason IS NOT NULL) AND (status <> 'PLANNED' OR started_at IS NULL)
    );  -- 끝난 방문에만 종료 시각이 있고, 작업 중에는 시작 시각이 있음
ALTER TABLE visit
    ADD CONSTRAINT ck_visit_count CHECK (
        collected_qty >= 0 AND deployed_qty >= 0 AND (NOT is_relocation_counted OR (status = 'DONE' AND place_type = 'STATION' AND collected_qty + deployed_qty >= 1))
    );  -- 완료 재배치는 정상 회수·배치 확정이 1건 이상인 대여소 방문 완료만

-- visit_task
ALTER TABLE visit_task
    ADD CONSTRAINT ck_task_type CHECK (
        work_type IN ('NORMAL_COLLECT','NORMAL_DEPLOY','BROKEN_RECOVER','CENTER_UNLOAD') AND status IN ('OPEN','DONE','CANCELED') AND origin IN ('AUTO','MANUAL') AND priority BETWEEN 1 AND 3
    );  -- 허용된 값만 저장
ALTER TABLE visit_task
    ADD CONSTRAINT ck_task_qty CHECK (
        assigned_qty >= 0 AND done_qty >= 0 AND assign_seq >= 0
    );  -- 수량과 순서의 범위. 권장 수량은 강제하지 않으므로 확정 수량이 넘을 수 있음
ALTER TABLE visit_task
    ADD CONSTRAINT ck_task_place CHECK (
        (work_type IN ('NORMAL_COLLECT','NORMAL_DEPLOY') AND station_id IS NOT NULL) OR (work_type = 'CENTER_UNLOAD' AND station_id IS NULL) OR work_type = 'BROKEN_RECOVER'
    );  -- 정상 작업은 대여소에서만, 센터 하차는 대여소 없이
ALTER TABLE visit_task
    ADD CONSTRAINT ck_task_rule CHECK (
        (applied_rule IS NULL OR applied_rule IN ('AI_TARGET','LEGACY_RULE')) AND (applied_rule IS NULL OR work_type IN ('NORMAL_COLLECT','NORMAL_DEPLOY'))
    );  -- 규칙은 정상 작업에만 남김
ALTER TABLE visit_task
    ADD CONSTRAINT ck_task_closed CHECK (
        (status = 'OPEN') = (closed_at IS NULL) AND (status <> 'DONE' OR visit_id IS NOT NULL) AND (unassigned_reason IS NULL OR visit_id IS NULL)
    );  -- 끝난 작업에만 종료 시각이 있음. 완료는 배정된 작업만. 미배정 사유는 미배정일 때만

-- task_bike
CREATE UNIQUE INDEX uq_tbike_pending ON task_bike (bike_no)
    WHERE status = 'PENDING';  -- 자전거 한 대는 진행 중인 회수 작업 하나에만 듦. 자동 편성과 수동 배정, 두 기사에게 겹쳐 배정되지 않음
ALTER TABLE task_bike
    ADD CONSTRAINT ck_tbike_status CHECK (
        bike_no ~ '^[0-9]{3}-[0-9]{6}$' AND status IN ('PENDING','RECOVERED','NOT_FOUND','RELEASED') AND (status = 'PENDING') = (closed_at IS NULL)
    );  -- 허용된 값. 끝난 대상에만 종료 시각이 있음

-- task_assignment_change
ALTER TABLE task_assignment_change
    ADD CONSTRAINT ck_tchg_type CHECK (
        change_type IN ('ASSIGN','RELEASE','DESTINATION','QUANTITY') AND cause IN ('AUTO','ADMIN','ADMIN_URGENT','SKIP') AND assign_seq >= 1
    );  -- 허용된 값만 저장
ALTER TABLE task_assignment_change
    ADD CONSTRAINT ck_tchg_detail CHECK (
        (change_type <> 'QUANTITY' OR (old_qty IS NOT NULL AND new_qty IS NOT NULL AND old_qty <> new_qty)) AND (change_type <> 'DESTINATION' OR (old_station_id IS NOT NULL AND new_station_id IS NOT NULL)) AND (cause NOT IN ('ADMIN','ADMIN_URGENT') OR operator_id IS NOT NULL) AND (cause <> 'ADMIN_URGENT' OR valid_until IS NOT NULL)
    );  -- 수량 변경에는 이전·새 수량이, 목적지 변경에는 이전·새 목적지가, 수동 배정에는 관리자가, 긴급 회수에는 유효 시각이 있음

-- intake
CREATE UNIQUE INDEX uq_intake_processing ON intake (bike_no)
    WHERE status = 'PROCESSING';  -- 자전거당 진행 중 입고 하나. 기사 하차와 관리자 오프라인 입고가 겹치지 않음
CREATE UNIQUE INDEX uq_intake_request ON intake (operator_id, request_key)
    WHERE request_key IS NOT NULL;  -- 같은 관리자 요청을 다시 보내도 입고 번호를 새로 만들지 않음
ALTER TABLE intake
    ADD CONSTRAINT ck_intake_status CHECK (
        bike_no ~ '^[0-9]{3}-[0-9]{6}$' AND source IN ('DRIVER_UNLOAD','DIRECT','OFFLINE','CLOSURE') AND status IN ('PROCESSING','CONFIRMED','FAILED') AND (status = 'CONFIRMED') = (completed_at IS NOT NULL) AND (status = 'FAILED') = (fail_code IS NOT NULL)
    );  -- 허용된 값. 확정에만 입고 시각이, 실패에만 사유가 있음
ALTER TABLE intake
    ADD CONSTRAINT ck_intake_source CHECK (
        (source IN ('DRIVER_UNLOAD','DIRECT') AND driver_id IS NOT NULL AND operator_id IS NULL) OR (source IN ('OFFLINE','CLOSURE') AND operator_id IS NOT NULL AND evidence_memo IS NOT NULL)
    );  -- 기사 입고에는 기사가, 관리자·인계 입고에는 확인자와 증빙이 있음
ALTER TABLE intake
    ADD CONSTRAINT ck_intake_pickup CHECK (
        pickup_step IN ('NONE','PENDING','CONFIRMED') AND (pickup_step = 'NONE') = (pickup_request_id IS NULL) AND (pickup_step = 'NONE' OR source = 'OFFLINE') AND (source <> 'OFFLINE' OR request_key IS NOT NULL) AND (status <> 'CONFIRMED' OR pickup_step <> 'PENDING')
    );  -- 앞 단계는 오프라인 입고에만 있고, 앞 단계가 끝나야 입고를 확정

-- scan
CREATE UNIQUE INDEX uq_scan_bike_processing ON scan (bike_no)
    WHERE status = 'PROCESSING';  -- 자전거당 처리 중 스캔 하나. 결과를 모르는 동안 같은 자전거의 다른 스캔과 미발견 보고를 막음
ALTER TABLE scan
    ADD CONSTRAINT uq_scan_intake UNIQUE (intake_id);  -- 입고 번호 하나는 스캔 하나에만 붙음
ALTER TABLE scan
    ADD CONSTRAINT ck_scan_type CHECK (
        bike_no ~ '^[0-9]{3}-[0-9]{6}$' AND scan_type IN ('NORMAL_COLLECT','NORMAL_DEPLOY','FIRST_DOCK','RECOVER','CENTER_LOAD','CENTER_UNLOAD','CENTER_INTAKE','DIRECT_INTAKE','FAULT_FOUND') AND status IN ('PROCESSING','CONFIRMED','FAILED') AND check_count >= 0
    );  -- 허용된 값만 저장
ALTER TABLE scan
    ADD CONSTRAINT ck_scan_settled CHECK (
        (status = 'PROCESSING') = (settled_at IS NULL) AND (status = 'FAILED') = (fail_code IS NOT NULL) AND (load_type IS NULL OR (status = 'CONFIRMED' AND load_type IN ('NORMAL','BROKEN'))) AND (rental_station_status IS NULL OR status = 'FAILED')
    );  -- 정리한 스캔에만 정리 시각이, 실패에만 사유가, 확정에만 적재 구분이 있음
ALTER TABLE scan
    ADD CONSTRAINT ck_scan_place CHECK (
        (scan_type IN ('CENTER_INTAKE','DIRECT_INTAKE')) = (intake_id IS NOT NULL) AND (scan_type NOT IN ('NORMAL_COLLECT','NORMAL_DEPLOY','FIRST_DOCK') OR station_id IS NOT NULL) AND (scan_type NOT IN ('CENTER_LOAD','CENTER_UNLOAD','CENTER_INTAKE','DIRECT_INTAKE') OR center_id IS NOT NULL) AND (scan_type = 'FAULT_FOUND') = (fault_note IS NOT NULL)
    );  -- 입고 스캔에는 입고 번호가, 대여소 스캔에는 대여소가, 센터 스캔에는 센터가, 고장 발견에는 고장 내용이 있음
ALTER TABLE scan
    ADD CONSTRAINT ck_scan_gps CHECK (
        (device_latitude IS NULL) = (device_longitude IS NULL) AND (device_latitude IS NULL OR (device_latitude BETWEEN -90 AND 90 AND device_longitude BETWEEN -180 AND 180))
    );  -- 좌표는 함께 있고 범위 안

-- not_found_report
ALTER TABLE not_found_report
    ADD CONSTRAINT uq_nf_request UNIQUE (driver_id, request_key);  -- 같은 요청을 다시 보내도 보고 번호를 새로 만들지 않음
CREATE UNIQUE INDEX uq_nf_bike_open ON not_found_report (bike_no)
    WHERE status = 'PROCESSING';  -- 자전거당 처리 중 보고 하나
ALTER TABLE not_found_report
    ADD CONSTRAINT ck_nf_status CHECK (
        bike_no ~ '^[0-9]{3}-[0-9]{6}$' AND status IN ('PROCESSING','REFLECTED','FAILED') AND (status = 'PROCESSING') = (settled_at IS NULL) AND (status = 'FAILED') = (fail_code IS NOT NULL) AND char_length(memo) >= 5
    );  -- 허용된 값. 정리한 보고에만 정리 시각이, 실패에만 사유가 있음. 메모는 5자 이상

-- tenant_snapshot
ALTER TABLE tenant_snapshot
    ADD CONSTRAINT ck_tenant_singleton CHECK (
        singleton_id = 1
    );  -- 한 행만 둠
ALTER TABLE tenant_snapshot
    ADD CONSTRAINT ck_tenant_status CHECK (
        current_status IN ('REGISTERED','READY','ACTIVE','PAUSED','ENDED') AND applied_no >= 0 AND latest_change_no >= applied_no AND history_checked_no >= 0 AND history_checked_no <= applied_no
    );  -- 허용된 상태와 번호의 앞뒤
ALTER TABLE tenant_snapshot
    ADD CONSTRAINT ck_tenant_schedule CHECK (
        (reservation_no IS NULL AND scheduled_status IS NULL AND scheduled_at IS NULL) OR (reservation_no IS NOT NULL AND scheduled_status IS NOT NULL AND scheduled_status IN ('REGISTERED','READY','ACTIVE','PAUSED','ENDED') AND scheduled_at IS NOT NULL)
    );  -- 예정 칸은 함께 있거나 함께 빔. 유효한 예정은 한 건
ALTER TABLE tenant_snapshot
    ADD CONSTRAINT ck_tenant_closure CHECK (
        (closure_applied_no IS NULL) = (closure_reflected_at IS NULL) AND (closure_applied_no IS NULL OR (current_status = 'ENDED' AND closure_applied_no <= applied_no))
    );  -- 종료 반영은 현재 상태가 운영 종료일 때만
ALTER TABLE tenant_snapshot
    ADD CONSTRAINT ck_tenant_cleanup CHECK (
        cleanup_done_at IS NULL OR closure_applied_no IS NOT NULL
    );  -- 정리 완료 시각은 종료를 반영한 뒤에만

-- tenant_active_period
CREATE UNIQUE INDEX uq_tperiod_open ON tenant_active_period (singleton_id)
    WHERE end_applied_no IS NULL;  -- 열린 기간은 하나
ALTER TABLE tenant_active_period
    ADD CONSTRAINT ck_tperiod_range CHECK (
        (end_applied_no IS NULL) = (end_date IS NULL) AND (end_applied_no IS NULL OR (end_applied_no > start_applied_no AND end_date >= start_date))
    );  -- 끝은 시작보다 뒤

-- closure_handover
ALTER TABLE closure_handover
    ADD CONSTRAINT ck_hand_status CHECK (
        bike_no ~ '^[0-9]{3}-[0-9]{6}$' AND load_type IN ('NORMAL','BROKEN') AND status IN ('WAITING','PROCESSING','DONE') AND (status = 'DONE') = (done_at IS NOT NULL)
    );  -- 허용된 값. 끝난 행에만 완료 시각이 있음
ALTER TABLE closure_handover
    ADD CONSTRAINT ck_hand_confirm CHECK (
        status = 'WAITING' OR (center_id IS NOT NULL AND evidence_memo IS NOT NULL AND confirmed_by IS NOT NULL AND confirmed_at IS NOT NULL AND action IS NOT NULL)
    );  -- 증빙을 확인해야 rental 반영으로 넘어감
ALTER TABLE closure_handover
    ADD CONSTRAINT ck_hand_action CHECK (
        action IS NULL OR (action = 'UNLOAD' AND unload_request_id IS NOT NULL AND intake_id IS NULL AND load_type = 'NORMAL') OR (action = 'INTAKE' AND intake_id IS NOT NULL)
    );  -- 정상 하차에는 작업 번호가, 고장 입고에는 입고 번호가 있음. 고장 적재는 입고만

-- relocation_departure_time
ALTER TABLE relocation_departure_time
    ADD CONSTRAINT ck_dep_time CHECK (
        EXTRACT(SECOND FROM departure_time) = 0
    );  -- 분 단위(HH:mm)만 저장

-- copy_sync
ALTER TABLE copy_sync
    ADD CONSTRAINT ck_csync_target CHECK (
        target IN ('STATION','CENTER','DRIVER','TENANT')
    );  -- 허용된 대상만 저장

-- assignment_audit
ALTER TABLE assignment_audit
    ADD CONSTRAINT ck_assignment_audit_target_type CHECK (
        target_type IN ('REGIONS','DRIVER','DEPARTURE_TIMES')
    );  -- 허용된 감사 대상 구분만 저장

-- not_found_request_key
ALTER TABLE not_found_request_key
    ADD CONSTRAINT ck_nf_req_key_value CHECK (
        char_length(request_key) >= 1
        AND bike_no ~ '^[0-9]{3}-[0-9]{6}$'
        AND char_length(memo) >= 5
    );  -- 빈 키·잘못된 번호·짧은 메모 차단

-- 03  외래 키(같은 스키마 안에서만)

ALTER TABLE center_region
    ADD CONSTRAINT fk_center_region_center_copy FOREIGN KEY (center_id)
    REFERENCES center_copy (center_id);  -- 담당 권역
ALTER TABLE center_region
    ADD CONSTRAINT fk_center_region_region_district FOREIGN KEY (district_code, region_level)
    REFERENCES region_district (district_code, assign_level);  -- 자치구별 단위
ALTER TABLE station_copy
    ADD CONSTRAINT fk_station_copy_center_copy FOREIGN KEY (center_id)
    REFERENCES center_copy (center_id);  -- 자동 편입
ALTER TABLE driver
    ADD CONSTRAINT fk_driver_center_copy FOREIGN KEY (center_id)
    REFERENCES center_copy (center_id);  -- 소속 기사
ALTER TABLE driver_session
    ADD CONSTRAINT fk_driver_session_driver FOREIGN KEY (driver_id)
    REFERENCES driver (driver_id);  -- 업무 세션
ALTER TABLE driver_stop_lock
    ADD CONSTRAINT fk_driver_stop_lock_driver FOREIGN KEY (driver_id)
    REFERENCES driver (driver_id);  -- 중지 잠금
ALTER TABLE carried_bike
    ADD CONSTRAINT fk_carried_bike_driver FOREIGN KEY (driver_id)
    REFERENCES driver (driver_id);  -- 운반 자전거
ALTER TABLE center_state
    ADD CONSTRAINT fk_center_state_center_copy FOREIGN KEY (center_id)
    REFERENCES center_copy (center_id);  -- 센터 상태
ALTER TABLE center_state
    ADD CONSTRAINT fk_center_state_ai_plan FOREIGN KEY (center_id, current_ai_plan_id)
    REFERENCES ai_plan (center_id, ai_plan_id);  -- 유효한 계획
ALTER TABLE ai_plan
    ADD CONSTRAINT fk_ai_plan_center_copy FOREIGN KEY (center_id)
    REFERENCES center_copy (center_id);  -- 받은 계획
ALTER TABLE station_stock_basis
    ADD CONSTRAINT fk_station_stock_basis_ai_plan FOREIGN KEY (center_id, ai_plan_id)
    REFERENCES ai_plan (center_id, ai_plan_id) ON DELETE CASCADE;  -- 대여소별 기준
ALTER TABLE station_stock_basis
    ADD CONSTRAINT fk_station_stock_basis_station_copy FOREIGN KEY (station_id)
    REFERENCES station_copy (station_id);  -- 재고 기준
ALTER TABLE truck_target
    ADD CONSTRAINT fk_truck_target_station_copy FOREIGN KEY (station_id)
    REFERENCES station_copy (station_id);  -- 트럭 목표
ALTER TABLE judgment_round
    ADD CONSTRAINT fk_judgment_round_center_copy FOREIGN KEY (center_id)
    REFERENCES center_copy (center_id);  -- 판단 회차
ALTER TABLE station_status
    ADD CONSTRAINT fk_station_status_station_copy FOREIGN KEY (station_id)
    REFERENCES station_copy (station_id);  -- 현장 현황
ALTER TABLE visit
    ADD CONSTRAINT fk_visit_driver FOREIGN KEY (driver_id)
    REFERENCES driver (driver_id);  -- 기사 노선
ALTER TABLE visit
    ADD CONSTRAINT fk_visit_driver_session FOREIGN KEY (session_id)
    REFERENCES driver_session (session_id);  -- 세션의 방문
ALTER TABLE visit
    ADD CONSTRAINT fk_visit_station_copy FOREIGN KEY (station_id)
    REFERENCES station_copy (station_id);  -- 방문지
ALTER TABLE visit_task
    ADD CONSTRAINT fk_visit_task_visit FOREIGN KEY (visit_id)
    REFERENCES visit (visit_id);  -- 세부 작업
ALTER TABLE visit_task
    ADD CONSTRAINT fk_visit_task_station_copy FOREIGN KEY (station_id)
    REFERENCES station_copy (station_id);  -- 대여소 작업
ALTER TABLE task_bike
    ADD CONSTRAINT fk_task_bike_visit_task FOREIGN KEY (task_id)
    REFERENCES visit_task (task_id);  -- 회수 대상
ALTER TABLE task_assignment_change
    ADD CONSTRAINT fk_task_assignment_change_visit_task FOREIGN KEY (task_id)
    REFERENCES visit_task (task_id);  -- 배정 변경
ALTER TABLE task_assignment_change
    ADD CONSTRAINT fk_task_assignment_change_driver FOREIGN KEY (driver_id)
    REFERENCES driver (driver_id);  -- 기사별 변경
ALTER TABLE skip_cooldown
    ADD CONSTRAINT fk_skip_cooldown_driver FOREIGN KEY (driver_id)
    REFERENCES driver (driver_id);  -- 재할당 제외
ALTER TABLE skip_cooldown
    ADD CONSTRAINT fk_skip_cooldown_visit FOREIGN KEY (visit_id)
    REFERENCES visit (visit_id);  -- 건너뛴 방문
ALTER TABLE intake
    ADD CONSTRAINT fk_intake_center_copy FOREIGN KEY (center_id)
    REFERENCES center_copy (center_id);  -- 입고 센터
ALTER TABLE scan
    ADD CONSTRAINT fk_scan_driver FOREIGN KEY (driver_id)
    REFERENCES driver (driver_id);  -- 기사의 스캔
ALTER TABLE scan
    ADD CONSTRAINT fk_scan_visit FOREIGN KEY (visit_id)
    REFERENCES visit (visit_id);  -- 방문의 스캔
ALTER TABLE scan
    ADD CONSTRAINT fk_scan_intake FOREIGN KEY (intake_id)
    REFERENCES intake (intake_id);  -- 입고 스캔
ALTER TABLE not_found_report
    ADD CONSTRAINT fk_not_found_report_driver FOREIGN KEY (driver_id)
    REFERENCES driver (driver_id);  -- 기사의 보고
ALTER TABLE not_found_report
    ADD CONSTRAINT fk_not_found_report_visit FOREIGN KEY (visit_id)
    REFERENCES visit (visit_id);  -- 방문의 보고
ALTER TABLE not_found_report
    ADD CONSTRAINT fk_not_found_report_task_bike FOREIGN KEY (task_id, bike_no)
    REFERENCES task_bike (task_id, bike_no);  -- 대상 자전거
ALTER TABLE not_found_request_key
    ADD CONSTRAINT fk_nf_req_key_report FOREIGN KEY (not_found_id)
    REFERENCES not_found_report (not_found_id) ON DELETE CASCADE;  -- 연결된 미발견 보고
ALTER TABLE not_found_request_key
    ADD CONSTRAINT fk_nf_req_key_driver FOREIGN KEY (driver_id)
    REFERENCES driver (driver_id);  -- 기사의 요청 키
ALTER TABLE tenant_active_period
    ADD CONSTRAINT fk_tenant_active_period_tenant_snapshot FOREIGN KEY (singleton_id)
    REFERENCES tenant_snapshot (singleton_id);  -- 활성 기간
ALTER TABLE closure_handover
    ADD CONSTRAINT fk_closure_handover_driver FOREIGN KEY (driver_id)
    REFERENCES driver (driver_id);  -- 기사의 잔여 자전거
ALTER TABLE closure_handover
    ADD CONSTRAINT fk_closure_handover_center_copy FOREIGN KEY (center_id)
    REFERENCES center_copy (center_id);  -- 인계 센터
ALTER TABLE closure_handover
    ADD CONSTRAINT fk_closure_handover_intake FOREIGN KEY (intake_id)
    REFERENCES intake (intake_id);  -- 고장 입고

-- 04  색인

CREATE INDEX ix_cregion_center ON center_region (center_id);  -- 센터의 담당 권역 조회
CREATE INDEX ix_station_center ON station_copy (center_id)
    WHERE status = 'OPERATING';  -- 센터의 운영 대여소 목록(노선 후보, 운행 현황)
CREATE INDEX ix_station_region ON station_copy (district_code, admin_dong_code);  -- 권역 저장 때 편입 대상 찾기
CREATE INDEX ix_driver_center ON driver (center_id);  -- 센터별 기사 목록
CREATE INDEX ix_driver_working ON driver (center_id)
    WHERE active_session_id IS NOT NULL;  -- 센터의 `업무 중` 기사(노선 편성, 운행 현황)
CREATE INDEX ix_dsess_driver ON driver_session (driver_id, started_at);  -- 기사별 이력과 당일 실적
CREATE INDEX ix_carry_driver ON carried_bike (driver_id);  -- 기사의 적재 목록
CREATE INDEX ix_aplan_window ON ai_plan (center_id, window_end);  -- 끝난 계획 찾기(보존 정리)
CREATE INDEX ix_basis_station ON station_stock_basis (station_id);  -- 대여소의 기준 조회
CREATE INDEX ix_ttarget_center ON truck_target (center_id, policy_seq);  -- 센터의 이번 회차 목표
CREATE INDEX ix_rtarget_station ON recovery_target (station_id);  -- 대여소별 회수 대상(고장 재고 표시, 후보 편성)
CREATE INDEX ix_visit_route ON visit (driver_id, visit_seq)
    WHERE status IN ('PLANNED','WORKING');  -- 기사의 노선(버스 노선도)
CREATE INDEX ix_visit_station_open ON visit (station_id)
    WHERE status IN ('PLANNED','WORKING');  -- 대여소의 미완료 방문(작업 중 여부, 권역 변경 때 이관 대기)
CREATE INDEX ix_visit_center ON visit (center_id, status);  -- 센터의 방문 현황과 잔여 작업 수
CREATE INDEX ix_visit_relocation ON visit (closed_at)
    WHERE is_relocation_counted;  -- 날짜별 완료 재배치 건수와 완료 방문 목록
CREATE INDEX ix_visit_driver_closed ON visit (driver_id, closed_at);  -- 기사별 이력과 업무 통계
CREATE INDEX ix_task_visit ON visit_task (visit_id);  -- 방문의 세부 작업
CREATE INDEX ix_task_station_open ON visit_task (station_id, work_type)
    WHERE status = 'OPEN';  -- 같은 방향의 미완료 배정량 `P`와 운행 현황의 잔량
CREATE INDEX ix_task_unassigned ON visit_task (center_id)
    WHERE status = 'OPEN' AND visit_id IS NULL;  -- 센터의 미배정 업무
CREATE INDEX ix_tbike_bike ON task_bike (bike_no);  -- 자전거의 회수 이력
CREATE INDEX ix_tchg_driver ON task_assignment_change (driver_id, task_id, assign_seq);  -- 기사별 마지막 반영 순서
CREATE INDEX ix_skip_expires ON skip_cooldown (expires_at);  -- 만료된 행 정리
CREATE INDEX ix_intake_bike ON intake (bike_no, completed_at);  -- 자전거의 입고 이력과 증빙 찾기
CREATE INDEX ix_scan_processing ON scan (created_at)
    WHERE status = 'PROCESSING';  -- 30초 자동 확인이 15초(안)를 넘긴 미확정 스캔을 찾음
CREATE INDEX ix_scan_driver ON scan (driver_id, scanned_at);  -- 기사별 이력·당일 실적·업무 통계, 마지막 QR 위치
CREATE INDEX ix_scan_visit ON scan (visit_id);  -- 방문의 스캔과 남은 미확정 스캔 확인
CREATE INDEX ix_scan_bike ON scan (bike_no, scanned_at);  -- 자전거의 스캔 이력
CREATE INDEX ix_nf_reported ON not_found_report (reported_at);  -- 미발견 보고 이력 조회
CREATE INDEX ix_nf_req_key_report ON not_found_request_key (not_found_id);  -- 미발견 보고별 연결 키 조회
CREATE INDEX ix_hand_open ON closure_handover (closure_applied_no)
    WHERE status <> 'DONE';  -- 인계 미확인 또는 미반영 자전거 수

-- 05  공통 테이블(공통 API·DB 규격 10장). 쓰지 않는 공통 테이블은 만들지 않는다(FieldOps_ERD.md 5장).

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

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON center_copy
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON region_district
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON center_region
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON station_copy
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON driver
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON driver_session
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON driver_stop_lock
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON carried_bike
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON center_state
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON ai_plan
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON station_stock_basis
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON truck_target
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON judgment_round
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON station_status
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON recovery_target
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON visit
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON visit_task
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON task_bike
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON task_assignment_change
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON skip_cooldown
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON intake
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON scan
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON not_found_report
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON tenant_snapshot
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON tenant_active_period
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON closure_handover
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON relocation_departure_time
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON copy_sync
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON outbox_event
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();

COMMIT;
