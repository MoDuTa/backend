SET LOCAL lock_timeout = '5s';
-- D-PRD-36·39·42 API마다 달라진 상태와 순번은 prediction_api_state로 옮겼고, 운행 현황 없음의 운영 경보는 트럭 중단에 합쳤다. 시민 지도의 마지막 갱신 시각만 새로 둔다. 예측 갱신(F-PRD-05)이 아직 없어 이 표에는 행이 없다
ALTER TABLE prediction_state
    DROP CONSTRAINT ck_pstate_status,
    DROP CONSTRAINT ck_pstate_seq,
    DROP CONSTRAINT ck_pstate_ops_alert,
    DROP COLUMN refresh_status,
    DROP COLUMN last_success_base_at,
    DROP COLUMN status_changed_at,
    DROP COLUMN last_policy_seq,
    DROP COLUMN first_fail_alerted_at,
    DROP COLUMN ops_missing_since_base_at,
    DROP COLUMN ops_missing_alerted_at,
    ADD COLUMN last_truck_saved_base_at timestamptz;

COMMENT ON TABLE prediction_state IS '이 지자체의 예측 갱신에서 API를 가리지 않는 값';
COMMENT ON COLUMN prediction_state.last_truck_saved_base_at IS '재고 기준이나 트럭 목표를 마지막으로 저장한 회차의 예측 기준 시각. 시민 지도의 마지막 갱신 시각. 저장한 적이 없으면 NULL(D-PRD-42) [F-PRD-01·05·06]';
