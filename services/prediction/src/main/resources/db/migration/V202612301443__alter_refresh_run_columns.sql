SET LOCAL lock_timeout = '5s';
-- D-PRD-39 요청과 결과의 기록은 refresh_call로 옮기고 회차에는 세 호출이 함께 쓰는 값만 남긴다. 예측 갱신(F-PRD-05)이 아직 없어 이 표에는 행이 없다
ALTER TABLE refresh_run
    DROP CONSTRAINT uq_run_request,
    DROP CONSTRAINT uq_run_policy_seq,
    DROP CONSTRAINT ck_run_status,
    DROP CONSTRAINT ck_run_reason,
    DROP CONSTRAINT ck_run_request,
    DROP CONSTRAINT ck_run_success,
    DROP CONSTRAINT ck_run_received,
    DROP CONSTRAINT ck_run_policy_valid,
    DROP CONSTRAINT ck_run_counts,
    DROP CONSTRAINT ck_run_state,
    DROP COLUMN request_id,
    DROP COLUMN policy_seq,
    DROP COLUMN request_type,
    DROP COLUMN attempt_count,
    DROP COLUMN response_ms,
    DROP COLUMN received_type,
    DROP COLUMN is_partial,
    DROP COLUMN ai_scope,
    DROP COLUMN policy_id,
    DROP COLUMN policy_model_version,
    DROP COLUMN forecast_model_version,
    DROP COLUMN policy_valid_from,
    DROP COLUMN policy_valid_until,
    DROP COLUMN forecast_station_count,
    DROP COLUMN plan_station_count,
    DROP COLUMN pay_station_count,
    DROP COLUMN state_after,
    DROP COLUMN is_state_changed,
    ADD CONSTRAINT ck_run_status CHECK (
        status IN ('RUNNING','FINISHED','SKIPPED') AND (status = 'RUNNING') = (finished_at IS NULL)
    ),
    ADD CONSTRAINT ck_run_reason CHECK (
        (status = 'SKIPPED' AND reason IS NOT NULL AND reason = 'TENANT_NOT_TARGET') OR (status <> 'SKIPPED' AND reason IS NULL)
    ),
    ADD CONSTRAINT ck_run_counts CHECK (
        input_station_count >= 0 AND omitted_station_count >= 0 AND no_ops_center_count >= 0
    );

COMMENT ON TABLE refresh_run IS '예측 갱신 한 회차. 세 호출이 함께 쓰는 값';
COMMENT ON COLUMN refresh_run.status IS '회차 상태. API마다의 성공과 실패는 refresh_call에 있음 [F-PRD-02·05]';
COMMENT ON COLUMN refresh_run.reason IS '건너뜀 사유 [F-PRD-02·05]';
COMMENT ON COLUMN refresh_run.input_station_count IS '갱신 입력에 넣은 대여소 수. 세 요청이 같음 [F-PRD-02·05]';
COMMENT ON COLUMN refresh_run.omitted_station_count IS '담당 센터를 몰라 입력에서 뺀 대여소 수(D-PRD-33) [F-PRD-02·05]';
COMMENT ON COLUMN refresh_run.started_at IS '회차를 잡은 시각. 예측 기준 시각 2분 30초(안) 전(D-PRD-19) [F-PRD-02·05]';
COMMENT ON COLUMN refresh_run.finished_at IS '세 호출이 모두 끝나 회차를 닫은 시각. 진행 중이면 NULL [F-PRD-02·05]';
