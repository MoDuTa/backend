SET LOCAL lock_timeout = '5s';
-- F-RNT-16 상태 보고끼리의 순서를 단말이 적은 부팅 번호와 경과 시간으로 남긴다. 사건 메시지가 먼저 반영돼도 그 전에 보낸 상태 보고의 값을 잃지 않는다. NULL을 허용해 앞 판의 코드도 그대로 돈다
ALTER TABLE bike_last_seen
    ADD COLUMN status_device_key bytea,
    ADD COLUMN status_boot_no bigint,
    ADD COLUMN status_elapsed_ms bigint,
    ADD CONSTRAINT ck_seen_status_order CHECK (
        (status_device_key IS NULL) = (status_boot_no IS NULL) AND (status_device_key IS NULL) = (status_elapsed_ms IS NULL)
    );  -- 단말과 순서는 함께 있음

COMMENT ON COLUMN bike_last_seen.status_device_key IS '반영한 마지막 상태 보고를 보낸 단말의 공개키. 단말을 교체하면 부팅 번호가 다시 시작하므로 같은 키끼리만 순서를 비교함 [F-RNT-16]';
COMMENT ON COLUMN bike_last_seen.status_boot_no IS '그 보고의 부팅 번호. 경과 시간과 함께 먼저 보낸 상태 보고가 늦게 오면 가려냄 [F-RNT-16]';
COMMENT ON COLUMN bike_last_seen.status_elapsed_ms IS '그 보고의 부팅 후 경과 시간(ms) [F-RNT-16]';
