SET LOCAL lock_timeout = '5s';
-- F-RNT-16 단말 메시지 수신에 맞춰 usage_restriction, device_cursor, anomaly의 설명만 바꾼다
COMMENT ON COLUMN usage_restriction.ops_alerted_at IS '1시간(안) 넘게 반영되지 않아 운영 경보를 요청한 시각. 해제를 새로 요청하면 비움 [F-RNT-16·20]';
COMMENT ON COLUMN device_cursor.ack_seq IS '확인 순번. 빈 곳 없이 처리하거나 버린 마지막 사건 순번. LTE 응답과 다음 허가값에 실음 [F-RNT-01·16]';
COMMENT ON COLUMN anomaly.dedupe_key IS '한 번만 남겨야 하는 이상 건의 키. 예: ''대여 번호:차수'', ''대여소:날짜''. 단말 메시지의 이상 건은 ''종류:자전거:날짜''(D-RNT-187) [F-RNT-15·16·22·30]';
