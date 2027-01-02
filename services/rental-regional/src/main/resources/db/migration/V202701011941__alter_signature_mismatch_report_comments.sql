SET LOCAL lock_timeout = '5s';
-- D-RNT-248 세지 않는 보고와 서명 불일치 반복 보고의 키에 맞춰 설명만 바꾼다
COMMENT ON COLUMN signature_mismatch_report.candidate_results IS '후보별 신호 세기와 마지막 실패 응답. 응답이 없던 후보는 응답이 비어 있음 [F-RNT-17]';
COMMENT ON COLUMN signature_mismatch_report.is_counted IS '집계에 세는 보고인지. 한 이용자의 24시간 3대째부터(D-RNT-86), 확인할 수 없거나 늦게 도착한 보고(D-RNT-248)는 세지 않음 [F-RNT-17]';
COMMENT ON COLUMN anomaly.dedupe_key IS '한 번만 남겨야 하는 이상 건의 키. 예: ''대여 번호:차수'', ''대여소:날짜''. 단말 메시지의 서명 불일치·소속 오류·무단 열림은 ''종류:자전거:날짜''(D-RNT-187), 실패 후 열림 증거는 ''종류:대여 요청 번호''(D-RNT-152), 센서 오류는 ''종류:요청 번호''(D-RNT-193), 서명 불일치 반복 보고는 ''종류:대여 요청 번호''(F-RNT-17 E4), 요금 반영 지연과 모르는 대여 번호는 ''종류:대여 번호:차수''(D-RNT-231·233), 다른 지자체 대여소에서 발견은 ''종류:자전거:미회수가 된 시각:발견된 지자체''(D-RNT-239) [F-RNT-09·15·16·17·22·30]';
