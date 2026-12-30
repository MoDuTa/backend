SET LOCAL lock_timeout = '5s';
-- D-PRD-39 예측 상태와 정책 순번을 예측·마일리지·트럭 API마다 따로 둔다. 원래 있던 prediction_state의 컬럼은 다음 파일에서 지운다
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

ALTER TABLE prediction_api_state
    ADD CONSTRAINT ck_pas_type CHECK (
        api_type IN ('FORECAST','MILEAGE','TRUCK')
    );
ALTER TABLE prediction_api_state
    ADD CONSTRAINT ck_pas_status CHECK (
        (refresh_status IS NULL AND last_success_base_at IS NULL) OR (refresh_status IS NOT NULL AND refresh_status IN ('FRESH','DELAYED','STOPPED') AND last_success_base_at IS NOT NULL AND status_changed_at IS NOT NULL)
    );
ALTER TABLE prediction_api_state
    ADD CONSTRAINT ck_pas_seq CHECK (
        last_policy_seq >= 0
    );

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON prediction_api_state
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
