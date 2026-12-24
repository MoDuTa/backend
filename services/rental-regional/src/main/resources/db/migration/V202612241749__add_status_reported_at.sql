SET LOCAL lock_timeout = '5s';
-- F-RNT-16 상태 보고끼리의 순서를 따로 남긴다. 사건 메시지가 먼저 반영돼도 그 전에 보낸 상태 보고의 값을 잃지 않는다. NULL을 허용해 앞 판의 코드도 그대로 돈다
ALTER TABLE bike_last_seen
    ADD COLUMN status_reported_at timestamptz;

COMMENT ON COLUMN bike_last_seen.status_reported_at IS '반영한 마지막 상태 보고를 단말이 보낸 시각. 먼저 보낸 상태 보고가 늦게 오면 가려냄 [F-RNT-16]';
COMMENT ON COLUMN usage_restriction.ops_alerted_at IS '1시간(안) 넘게 반영되지 않아 운영 경보를 요청한 시각. 해제를 새로 요청하면 비움 [F-RNT-16·20]';
COMMENT ON COLUMN device_cursor.ack_seq IS '확인 순번. 빈 곳 없이 처리하거나 버린 마지막 사건 순번. LTE 응답과 다음 허가값에 실음 [F-RNT-01·16]';
COMMENT ON COLUMN anomaly.dedupe_key IS '한 번만 남겨야 하는 이상 건의 키. 예: ''대여 번호:차수'', ''대여소:날짜''. 단말 메시지의 이상 건은 ''종류:자전거:날짜''(D-RNT-187) [F-RNT-15·16·22·30]';
