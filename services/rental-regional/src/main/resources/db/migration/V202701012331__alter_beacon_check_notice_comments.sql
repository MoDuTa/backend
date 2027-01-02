SET LOCAL lock_timeout = '5s';
-- D-RNT-250·251 비콘 점검의 기준일과 근거, 비콘 이상 건의 키에 맞춰 beacon_check_notice와 anomaly의 설명만 바꾼다
COMMENT ON COLUMN anomaly.dedupe_key IS '한 번만 남겨야 하는 이상 건의 키. 예: ''대여 번호:차수'', ''대여소:날짜''. 단말 메시지의 서명 불일치·소속 오류·무단 열림은 ''종류:자전거:날짜''(D-RNT-187), 실패 후 열림 증거는 ''종류:대여 요청 번호''(D-RNT-152), 센서 오류는 ''종류:요청 번호''(D-RNT-193), 서명 불일치 반복 보고는 ''종류:대여 요청 번호''(F-RNT-17 E4), 요금 반영 지연과 모르는 대여 번호는 ''종류:대여 번호:차수''(D-RNT-231·233), 다른 지자체 대여소에서 발견은 ''종류:자전거:미회수가 된 시각:발견된 지자체''(D-RNT-239), 재고 수량 어긋남은 ''종류:대여소:바로잡은 차수''(D-RNT-107), 비콘 이상 의심은 ''종류:대여소:이상 종류:날짜''(D-RNT-250), 단말 비콘 인식 이상은 ''종류:자전거:날짜''(D-RNT-251) [F-RNT-09·15·16·17·20·22·30]';
COMMENT ON COLUMN beacon_check_notice.station_id IS '대여소 번호 [F-RNT-20]';
COMMENT ON COLUMN beacon_check_notice.check_date IS '점검 기준일(KST). 근거가 된 잠금 가운데 가장 늦게 판정한 날짜(D-RNT-250) [F-RNT-20]';
COMMENT ON COLUMN beacon_check_notice.fault_kind IS '먼저 충족된 이상 종류 하나(D-RNT-156) [F-RNT-20]';
COMMENT ON COLUMN beacon_check_notice.case_count IS '그 종류의 건수 [F-RNT-20]';
COMMENT ON COLUMN beacon_check_notice.evidence IS '근거가 된 판정 번호 목록. 글자의 배열 [F-RNT-20]';
