SET LOCAL lock_timeout = '5s';

-- D-FOP-37. 세션에 배정된 예정 출발 시각과 직전 확정 계획의 적용 출발 시각.
ALTER TABLE driver_session
    ADD COLUMN scheduled_departure_at timestamptz,
    ADD COLUMN last_plan_departure_at timestamptz;

ALTER TABLE driver_session
    ADD CONSTRAINT ck_dsess_departure CHECK (
        (scheduled_departure_at IS NULL OR scheduled_departure_at >= started_at)
            AND (last_plan_departure_at IS NULL
                OR (scheduled_departure_at IS NOT NULL AND last_plan_departure_at = scheduled_departure_at))
    );

COMMENT ON COLUMN driver_session.scheduled_departure_at IS '업무 시작 시 [출발 시각 - 30분(안), 출발 시각] 구간에 해당할 때 배정된 예정 출발 시각. 구간 밖 시작이면 NULL [F-FOP-05·06·09·13]';
COMMENT ON COLUMN driver_session.last_plan_departure_at IS '직전 확정 노선 편성(F-FOP-09)에서 이 세션의 eta_at 계산에 실제로 적용한 예정 출발 시각. 편성 시점의 현재 시각을 썼거나 확정 계획이 없으면 NULL [F-FOP-06·09]';
