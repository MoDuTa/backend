SET LOCAL lock_timeout = '5s';

-- F-RNT-22 E3. 1분마다 ROOT에 마지막으로 알린 시각과 그때 반영 전이던 대여 수를 찾는다(D-RNT-231).
CREATE INDEX ix_fee_delay_alerted ON rental_fee (delay_alerted_at)
    WHERE delay_alerted_at IS NOT NULL;

-- D-RNT-231·232·233 알림을 묶는 기준, 세는 횟수, 이상 건의 키에 맞춰 설명만 바꾼다
COMMENT ON COLUMN rental_fee.send_count IS '요금 확정·정정(EV-RNT-02)을 처음 보낸 것과 스케줄이 다시 보낸 횟수. 막힌 이용자의 재시도로 보낸 것은 세지 않음(D-RNT-232) [F-RNT-22]';
COMMENT ON COLUMN rental_fee.delay_alerted_at IS '요금 반영 지연을 ROOT 운영 알림에 담아 알린 시각. 지연됐어도 아직 알리지 않았으면 비어 있음. 이상 건을 남긴 시각이 아님(D-RNT-231) [F-RNT-22]';
COMMENT ON COLUMN anomaly.dedupe_key IS '한 번만 남겨야 하는 이상 건의 키. 예: ''대여 번호:차수'', ''대여소:날짜''. 단말 메시지의 서명 불일치·소속 오류·무단 열림은 ''종류:자전거:날짜''(D-RNT-187), 실패 후 열림 증거는 ''종류:대여 요청 번호''(D-RNT-152), 센서 오류는 ''종류:요청 번호''(D-RNT-193), 요금 반영 지연과 모르는 대여 번호는 ''종류:대여 번호:차수''(D-RNT-231·233) [F-RNT-15·16·22·30]';
