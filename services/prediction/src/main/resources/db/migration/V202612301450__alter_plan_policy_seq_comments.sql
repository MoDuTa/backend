SET LOCAL lock_timeout = '5s';
-- D-PRD-39 정책 순번이 회차가 아니라 API별 호출에 있어 설명만 바꾼다
COMMENT ON COLUMN relocation_plan.base_at IS '이 계획을 받은 회차의 예측 기준 시각. 정책 순번은 그 회차의 트럭 호출(refresh_call)에 있음 [F-PRD-05·06]';
COMMENT ON COLUMN truck_target.base_at IS '이 목표를 받은 회차의 예측 기준 시각. 정책 순번은 그 회차의 트럭 호출(refresh_call)에 있음 [F-PRD-05·06]';
COMMENT ON COLUMN center_plan_state.last_policy_seq IS '이 행에 마지막으로 반영한 트럭 정책 순번 [F-PRD-05·06]';
