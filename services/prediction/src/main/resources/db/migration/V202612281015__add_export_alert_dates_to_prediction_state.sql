SET LOCAL lock_timeout = '5s';
-- D-PRD-36 내보내기 실패의 운영 경보를 자료마다 하루 한 번만 보내기 위해 마지막으로 보낸 날을 남긴다
ALTER TABLE prediction_state
    ADD COLUMN forecast_error_alert_date date,
    ADD COLUMN station_master_alert_date date;

COMMENT ON COLUMN prediction_state.forecast_error_alert_date IS '예측 오차 자료의 내보내기 실패로 운영 경보를 마지막으로 보낸 날(한국 날짜). 보낸 적이 없으면 NULL(D-PRD-36) [F-PRD-08]';
COMMENT ON COLUMN prediction_state.station_master_alert_date IS '대여소 기준정보 파일의 내보내기 실패로 운영 경보를 마지막으로 보낸 날(한국 날짜). 보낸 적이 없으면 NULL(D-PRD-36) [F-PRD-08]';
