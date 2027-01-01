SET LOCAL lock_timeout = '5s';

-- F-PRD-01 관리자 조회. 대여소의 가장 최근 예측값을 찾는다. 없으면 예측이 오래 보류됐거나 한 번도 없었던 대여소마다 보존 기간의 회차를 모두 훑는다.
CREATE INDEX ix_fc_station ON forecast (station_id, base_at DESC);
