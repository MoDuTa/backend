SET LOCAL lock_timeout = '5s';
-- D-PRD-11·29 예측 모델 버전이 회차가 아니라 대여소마다 온다. 예측 갱신(F-PRD-05)이 아직 없어 이 표에는 행이 없다
ALTER TABLE forecast
    ADD COLUMN policy varchar(40) NOT NULL,
    ADD COLUMN forecast_model_version varchar(40) NOT NULL;

COMMENT ON COLUMN forecast.base_at IS '예측 기준 시각 [F-PRD-01·02·05]';
COMMENT ON COLUMN forecast.horizon_min IS '구간(분). 회차마다 30·60·120 [F-PRD-01·02·05]';
COMMENT ON COLUMN forecast.policy IS '예측에 쓴 모델의 이름. AI가 준 값(D-PRD-11) [F-PRD-05]';
COMMENT ON COLUMN forecast.forecast_model_version IS '그 모델의 버전. 예측 모델 버전(D-PRD-29) [F-PRD-01·02·05·08]';
COMMENT ON COLUMN forecast_error.forecast_model_version IS '예측 모델 버전. forecast의 값을 복사해 버전별 집계에 씀 [F-PRD-02·05]';
