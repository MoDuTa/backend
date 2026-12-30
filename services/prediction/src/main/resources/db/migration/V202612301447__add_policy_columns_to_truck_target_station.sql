SET LOCAL lock_timeout = '5s';
-- D-PRD-11 목표를 정한 정책과 버전을 대여소마다 남긴다. 예측 갱신(F-PRD-05)이 아직 없어 이 표에는 행이 없다
ALTER TABLE truck_target_station
    ADD COLUMN policy varchar(40) NOT NULL,
    ADD COLUMN policy_version varchar(40) NOT NULL,
    ADD COLUMN policy_reason varchar(40),
    ADD COLUMN intervention_percent integer;

COMMENT ON COLUMN truck_target_station.policy IS '목표를 정한 정책이나 규칙의 이름. AI가 준 값(D-PRD-11) [F-PRD-05]';
COMMENT ON COLUMN truck_target_station.policy_version IS '그 정책이나 규칙의 버전 [F-PRD-05]';
COMMENT ON COLUMN truck_target_station.policy_reason IS '규칙으로 대체했거나 근무 외라 작업이 없을 때 AI가 준 사유 코드. 정상이면 NULL [F-PRD-01·05]';
COMMENT ON COLUMN truck_target_station.intervention_percent IS '트럭 정책이 정한 개입률(%). 규칙으로 정했으면 NULL. 이벤트에는 담지 않음 [F-PRD-05]';
