SET LOCAL lock_timeout = '5s';
-- D-PRD-36 첫 예측 실패와 모든 센터의 운행 현황 없음에 운영 경보를 한 번만 보내기 위해 보낸 시각을 남긴다
ALTER TABLE prediction_state
    ADD COLUMN first_fail_alerted_at timestamptz,
    ADD COLUMN ops_missing_since_base_at timestamptz,
    ADD COLUMN ops_missing_alerted_at timestamptz,
    ADD CONSTRAINT ck_pstate_ops_alert CHECK (
        ops_missing_alerted_at IS NULL OR ops_missing_since_base_at IS NOT NULL
    );

COMMENT ON COLUMN prediction_state.first_fail_alerted_at IS '첫 성공 전의 실패가 이어져 운영 경보를 보낸 시각. 보낸 적이 없으면 NULL(D-PRD-36) [F-PRD-05]';
COMMENT ON COLUMN prediction_state.ops_missing_since_base_at IS '요청한 모든 센터가 ''현황 없음''인 상태가 시작된 회차의 예측 기준 시각. 그런 상태가 아니면 NULL(D-PRD-36) [F-PRD-05]';
COMMENT ON COLUMN prediction_state.ops_missing_alerted_at IS '지금 이어지는 ''현황 없음'' 상태로 운영 경보를 보낸 시각. 보내지 않았으면 NULL(D-PRD-36) [F-PRD-05]';
