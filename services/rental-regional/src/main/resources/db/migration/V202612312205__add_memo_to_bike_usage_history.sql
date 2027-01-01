SET LOCAL lock_timeout = '5s';
-- F-RNT-09 발견 처리에서 처리한 관리자와 함께 남기는 메모
ALTER TABLE bike_usage_history
    ADD COLUMN memo varchar(500);

COMMENT ON COLUMN bike_usage_history.memo IS '관리자가 발견 처리할 때 적은 메모. 적지 않았거나 다른 계기면 NULL [F-RNT-09]';
