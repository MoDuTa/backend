SET LOCAL lock_timeout = '5s';
-- D-PRD-34·39·42 어느 API의 응답에서 빠졌는지 남기고 사유를 새 계약에 맞춘다. 재고 기록이 없는 대여소는 이제 빼지 않는다. 예측 갱신(F-PRD-05)이 아직 없어 이 표에는 행이 없다
DROP INDEX uq_omit_station;
DROP INDEX uq_omit_center;
ALTER TABLE refresh_omission
    DROP CONSTRAINT ck_omit_reason,
    DROP CONSTRAINT ck_omit_target,
    ADD COLUMN api_type varchar(16),
    ADD CONSTRAINT ck_omit_reason CHECK (
        (stage = 'INPUT' AND api_type IS NULL AND reason IN ('NO_CENTER','NO_OPS','STALE_OPS')) OR (stage = 'RESPONSE' AND api_type IS NOT NULL AND ((api_type IN ('FORECAST','MILEAGE','TRUCK') AND reason IN ('DUPLICATE','NOT_IN_RESPONSE')) OR (api_type IN ('FORECAST','MILEAGE') AND reason = 'BAD_VALUE') OR (api_type = 'TRUCK' AND reason IN ('BAD_STANDARD','BAD_TARGET','NO_STANDARD','BAD_PLAN','PLAN_MISMATCH'))))
    ),
    ADD CONSTRAINT ck_omit_target CHECK (
        (reason IN ('NO_OPS','STALE_OPS','NO_STANDARD','BAD_PLAN','PLAN_MISMATCH') AND center_id IS NOT NULL AND station_id IS NULL) OR (reason NOT IN ('NO_OPS','STALE_OPS','NO_STANDARD','BAD_PLAN','PLAN_MISMATCH') AND station_id IS NOT NULL)
    );
CREATE UNIQUE INDEX uq_omit_station ON refresh_omission (base_at, api_type, reason, station_id) NULLS NOT DISTINCT
    WHERE station_id IS NOT NULL;
CREATE UNIQUE INDEX uq_omit_center ON refresh_omission (base_at, api_type, reason, center_id) NULLS NOT DISTINCT
    WHERE station_id IS NULL;

COMMENT ON COLUMN refresh_omission.omission_id IS '내부 순번 [F-PRD-01·02·05]';
COMMENT ON COLUMN refresh_omission.base_at IS '예측 기준 시각 [F-PRD-01·02·05]';
COMMENT ON COLUMN refresh_omission.stage IS '빠진 단계 [F-PRD-01·02·05]';
COMMENT ON COLUMN refresh_omission.api_type IS '어느 예측 API의 응답에서 빠졌는지. 세 요청이 함께 쓰는 입력을 만들 때 빠진 것은 NULL [F-PRD-01·02·05]';
COMMENT ON COLUMN refresh_omission.reason IS '빠진 사유 [F-PRD-01·02·05]';
COMMENT ON COLUMN refresh_omission.station_id IS '대여소 번호. 센터 단위 누락이면 NULL [F-PRD-01·05]';
