SET LOCAL lock_timeout = '5s';
-- D-PRD-39·40·41 회차 하나에 API별 호출 기록을 두고, AI가 보류한 대여소와 사유를 남긴다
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

ALTER TABLE refresh_call
    ADD CONSTRAINT uq_call_request UNIQUE (request_id);
ALTER TABLE refresh_call
    ADD CONSTRAINT uq_call_policy_seq UNIQUE (api_type, policy_seq);
ALTER TABLE refresh_call
    ADD CONSTRAINT ck_call_status CHECK (
        api_type IN ('FORECAST','MILEAGE','TRUCK') AND status IN ('RUNNING','SUCCEEDED','FAILED') AND (status = 'RUNNING') = (finished_at IS NULL)
    );
ALTER TABLE refresh_call
    ADD CONSTRAINT ck_call_reason CHECK (
        (status = 'RUNNING' AND reason IS NULL) OR (status = 'SUCCEEDED' AND (reason IS NULL OR reason = 'NO_TARGET_STATION')) OR (status = 'FAILED' AND reason IS NOT NULL AND reason IN ('API_TIMEOUT','API_ERROR','BAD_RESPONSE','NO_RESULT','ABANDONED','NO_CENTER','NO_BUNDLE'))
    );
ALTER TABLE refresh_call
    ADD CONSTRAINT ck_call_request CHECK (
        num_nonnulls(request_id, policy_seq, bundle_version) IN (0, 3) AND (request_type IS NOT NULL) = (api_type = 'TRUCK' AND request_id IS NOT NULL) AND (request_type IS NULL OR request_type IN ('FULL_PLAN','TRUCK_TARGETS')) AND (policy_seq IS NULL OR policy_seq >= 1) AND (request_id IS NOT NULL OR attempt_count = 0)
    );
ALTER TABLE refresh_call
    ADD CONSTRAINT ck_call_success CHECK (
        status <> 'SUCCEEDED' OR (request_id IS NULL AND reason IS NOT NULL) OR (request_id IS NOT NULL AND reason IS NULL AND attempt_count >= 1 AND response_ms IS NOT NULL AND result_station_count >= 1)
    );
ALTER TABLE refresh_call
    ADD CONSTRAINT ck_call_received CHECK (
        (status = 'SUCCEEDED' OR result_station_count = 0) AND (status = 'SUCCEEDED' OR reason IS NOT DISTINCT FROM 'NO_RESULT' OR (held_station_count = 0 AND standard_station_count = 0 AND NOT is_partial))
    );
ALTER TABLE refresh_call
    ADD CONSTRAINT ck_call_kind_counts CHECK (
        (standard_station_count = 0 OR request_type IS NOT DISTINCT FROM 'FULL_PLAN') AND plan_station_count BETWEEN 0 AND result_station_count AND pay_station_count BETWEEN 0 AND result_station_count AND (api_type = 'TRUCK' OR plan_station_count = 0) AND (api_type = 'MILEAGE' OR pay_station_count = 0)
    );
ALTER TABLE refresh_call
    ADD CONSTRAINT ck_call_policy_valid CHECK (
        (policy_valid_from IS NOT NULL) = (api_type = 'MILEAGE' AND status = 'SUCCEEDED' AND request_id IS NOT NULL) AND (policy_valid_from IS NULL) = (policy_valid_until IS NULL) AND (policy_valid_from IS NULL OR (policy_valid_from >= base_at AND policy_valid_from < policy_valid_until))
    );
ALTER TABLE refresh_call
    ADD CONSTRAINT ck_call_values CHECK (
        attempt_count BETWEEN 0 AND 2 AND (response_ms IS NULL OR response_ms >= 0) AND result_station_count >= 0 AND held_station_count >= 0 AND standard_station_count >= 0
    );
ALTER TABLE refresh_call
    ADD CONSTRAINT ck_call_state CHECK (
        (state_after IS NULL OR state_after IN ('FRESH','DELAYED','STOPPED')) AND (NOT is_state_changed OR state_after IS NOT NULL) AND (alert_type IS NULL OR alert_type IN ('STOPPED','RECOVERED','FIRST_FAILED'))
    );

ALTER TABLE refresh_call
    ADD CONSTRAINT fk_call_refresh_run FOREIGN KEY (base_at)
    REFERENCES refresh_run (base_at) ON DELETE CASCADE;

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON refresh_call
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();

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

ALTER TABLE refresh_hold
    ADD CONSTRAINT fk_hold_refresh_call FOREIGN KEY (base_at, api_type)
    REFERENCES refresh_call (base_at, api_type) ON DELETE CASCADE;

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON refresh_hold
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
