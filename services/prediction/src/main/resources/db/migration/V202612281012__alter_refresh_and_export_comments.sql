SET LOCAL lock_timeout = '5s';
-- D-PRD-19·21·23·33·34·35 입력을 모으는 시각, 정책 유효 구간, 내보내기 기준을 바꾼 결정에 맞춰 설명만 바꾼다
COMMENT ON COLUMN prediction_state.is_full_plan_needed IS '다음 회차에 전체 계획을 다시 요청해야 하는지(F-PRD-05 E5·E6). 나머지 조건은 회차를 시작할 때 계산함(D-PRD-34) [F-PRD-05]';
COMMENT ON COLUMN refresh_run.snapshot_at IS '입력을 모으는 시각. 재고와 이용 건수를 센 끝(제외). 예측 기준 시각 2분 전(D-PRD-19) [F-PRD-05]';
COMMENT ON COLUMN refresh_run.is_partial IS '일부 센터나 대여소를 버리고 유효한 부분만 저장·발행했는지(F-PRD-05 E6·E7) [F-PRD-02·05]';
COMMENT ON COLUMN refresh_run.policy_model_version IS '정책 모델 버전. 정책을 적용하는 대여소가 없는 회차는 NULL이고 이벤트에는 NONE(안)을 담음(D-PRD-35) [F-PRD-02·05]';
COMMENT ON COLUMN refresh_run.policy_valid_from IS '마일리지 정책 유효 구간의 시작(포함). 예측 기준 시각. 응답을 그 뒤에 받았으면 결과를 저장한 시각이고 소급하지 않음(D-PRD-19) [F-PRD-01·05]';
COMMENT ON COLUMN refresh_run.omitted_station_count IS '입력에서 뺀 대여소 수. 재고 기록이나 담당 센터가 없는 대여소와, 전체 목표 회차에 계획이 없는 센터의 대여소(D-PRD-33·34) [F-PRD-02·05]';
COMMENT ON COLUMN refresh_run.is_usage_lagged IS '이용 이벤트(EV-RNT-01·03) 소비가 입력을 모으는 시각까지 따라오지 못해 모든 대여소의 직전 10·30·60분 건수를 빈 값(null)으로 보낸 회차인지(D-PRD-27) [F-PRD-02·05]';
COMMENT ON COLUMN refresh_run.started_at IS '회차를 잡은 시각. 예측 기준 시각 2분 전(D-PRD-19) [F-PRD-02·05]';
COMMENT ON COLUMN ops_snapshot.is_stale IS '현황 시각이 유효 시간 밖이라 ''현황 없음''으로 보냈는지. 예측 기준 시각보다 10분(안) 이상 앞서거나 그보다 늦으면 참 [F-PRD-05]';
COMMENT ON COLUMN ops_snapshot.free_capacity IS '남은 적재 공간 합계. field-ops가 계산한 값 그대로. 수동 회수로 실을 예정인 대수는 빠져 있음. 음수면 AI에는 0으로 보냄 [F-PRD-05]';
COMMENT ON COLUMN ops_snapshot.manual_recovery_vehicle_count IS '업무 중 차량 가운데 대여소 밖 수동 회수 방문이 남아 자동 노선에 바로 쓸 수 없는 차량 수(FieldOps D-FOP-26). AI에는 보내지 않음(D-PRD-21) [F-PRD-05]';
COMMENT ON COLUMN truck_target.valid_from IS '유효 구간의 시작(포함). 예측 기준 시각. 응답을 그 뒤에 받았으면 결과를 저장한 시각(D-PRD-19) [F-PRD-05·06]';
COMMENT ON COLUMN forecast.horizon_min IS '구간(분). 30·60, 전체 계획 회차에는 120도 [F-PRD-01·02·05]';
COMMENT ON COLUMN export_run.started_at IS '실행을 잡은 시각. 대여소 기준정보 파일은 이 시각 10분(안) 전부터 바뀐 사본이 있으면 다음 날 다시 만듦 [F-PRD-08]';
COMMENT ON COLUMN export_run.object_key IS '올린 파일의 이름(보관처 안의 경로). 지자체 번호와 날짜로 고정 [F-PRD-08]';
COMMENT ON COLUMN export_run.attempt_count IS '이 날짜를 만든 횟수. 예측 오차 자료의 실패한 날짜를 다시 만들면 1 오름 [F-PRD-08]';
