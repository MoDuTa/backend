SET LOCAL lock_timeout = '5s';
-- D-PRD-07·11·16·41 AI가 주지 않는 적용 구분과 권장 수량을 지우고 목표를 정한 정책과 버전을 남긴다. 목표가 재고 기준의 범위 안인지는 더 보지 않는다. 예측 갱신(F-PRD-05)이 아직 없어 이 표에는 행이 없다
ALTER TABLE relocation_plan_station
    DROP CONSTRAINT ck_plst_standard,
    DROP CONSTRAINT ck_plst_direction,
    DROP COLUMN apply_type,
    DROP COLUMN recommended_qty,
    ALTER COLUMN min_stock SET NOT NULL,
    ALTER COLUMN optimal_stock SET NOT NULL,
    ALTER COLUMN max_stock SET NOT NULL,
    ADD COLUMN policy varchar(40),
    ADD COLUMN policy_version varchar(40),
    ADD COLUMN policy_reason varchar(40),
    ADD COLUMN intervention_percent integer,
    ADD CONSTRAINT ck_plst_standard CHECK (
        0 <= min_stock AND min_stock <= optimal_stock AND optimal_stock <= max_stock
    ),
    ADD CONSTRAINT ck_plst_direction CHECK (
        (direction IS NULL AND num_nonnulls(truck_target_stock, policy, policy_version, policy_reason, intervention_percent) = 0) OR (direction IS NOT NULL AND direction IN ('DEPLOY','COLLECT','NONE') AND (direction = 'NONE') = (truck_target_stock IS NULL) AND (truck_target_stock IS NULL OR truck_target_stock >= 0) AND policy IS NOT NULL AND policy_version IS NOT NULL)
    );

COMMENT ON COLUMN relocation_plan_station.min_stock IS '최소 정상 재고 [F-PRD-01·05·06]';
COMMENT ON COLUMN relocation_plan_station.direction IS '초기 방향. 초기 목표가 보류되거나 버려진 대여소는 NULL [F-PRD-01·05·06]';
COMMENT ON COLUMN relocation_plan_station.policy IS '초기 목표를 정한 정책이나 규칙의 이름. AI가 준 값. 초기 목표가 없으면 NULL(D-PRD-11) [F-PRD-05]';
COMMENT ON COLUMN relocation_plan_station.policy_version IS '그 정책이나 규칙의 버전. 초기 목표가 없으면 NULL [F-PRD-05]';
COMMENT ON COLUMN relocation_plan_station.policy_reason IS '규칙으로 대체했거나 근무 외라 작업이 없을 때 AI가 준 사유 코드. 정상이면 NULL [F-PRD-01·05]';
COMMENT ON COLUMN relocation_plan_station.intervention_percent IS '트럭 정책이 정한 개입률(%). 규칙으로 정했으면 NULL. 이벤트에는 담지 않음 [F-PRD-05]';
