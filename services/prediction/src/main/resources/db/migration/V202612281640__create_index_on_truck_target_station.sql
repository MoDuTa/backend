SET LOCAL lock_timeout = '5s';

-- F-PRD-07, ERD 6장. 보존 기간이 지난 계획을 지울 때 함께 지울 목표를 찾는다. 없으면 계획의 대여소마다 센터의 목표 전체를 훑는다.
CREATE INDEX ix_ttst_plan_station ON truck_target_station (center_id, plan_id, station_id);
