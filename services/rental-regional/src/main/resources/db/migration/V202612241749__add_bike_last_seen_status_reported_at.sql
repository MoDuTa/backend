SET LOCAL lock_timeout = '5s';
-- F-RNT-16 상태 보고끼리의 순서를 따로 남긴다. 사건 메시지가 먼저 반영돼도 그 전에 보낸 상태 보고의 값을 잃지 않는다. NULL을 허용해 앞 판의 코드도 그대로 돈다
ALTER TABLE bike_last_seen
    ADD COLUMN status_reported_at timestamptz;

COMMENT ON COLUMN bike_last_seen.status_reported_at IS '반영한 마지막 상태 보고를 단말이 보낸 시각. 먼저 보낸 상태 보고가 늦게 오면 가려냄 [F-RNT-16]';
