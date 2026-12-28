SET LOCAL lock_timeout = '5s';
-- D-MIL-25 정책의 유효 구간이 예측 기준 시각부터 시작하도록 바뀐 것에 맞춰 설명만 바꾼다(Prediction D-PRD-19)
COMMENT ON COLUMN tenant_policy.valid_from IS '유효 구간의 시작(포함). 그 회차의 예측 기준 시각. AI 응답이 늦었으면 prediction이 결과를 저장한 시각(Prediction D-PRD-19) [F-MIL-05]';
COMMENT ON COLUMN station_target.valid_from IS '유효 구간의 시작(포함). 정책이면 그 회차의 예측 기준 시각. AI 응답이 늦었으면 prediction이 결과를 저장한 시각(Prediction D-PRD-19) [F-MIL-04·05·06]';
