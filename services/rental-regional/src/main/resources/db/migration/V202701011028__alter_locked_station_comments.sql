SET LOCAL lock_timeout = '5s';
-- D-RNT-106 신고의 잠근 대여소가 사본에 없을 때의 처리에 맞춰 user_report, station_copy, copy_sync_request의 설명만 바꾼다
COMMENT ON COLUMN user_report.locked_station_id IS '이용자가 잠갔다고 알린 대여소. 받은 번호 그대로라 대여소 사본에 없는 번호일 수 있음(D-RNT-106) [F-RNT-06·07]';
COMMENT ON COLUMN station_copy.station_id IS '대여소 번호 [F-RNT-03·06·07·24·25·26]';
COMMENT ON TABLE copy_sync_request IS '판정을 막았거나 신고받은 사본 한 건을 원본에 물은 시각';
COMMENT ON COLUMN copy_sync_request.target_type IS '대상 종류 [F-RNT-01·03·06·07·24·25·26]';
COMMENT ON COLUMN copy_sync_request.target_id IS '대상 번호. 자전거 식별번호, 대여소 번호. 정책은 ''POLICY'' [F-RNT-01·03·06·07·24·25·26]';
COMMENT ON COLUMN copy_sync_request.requested_at IS '마지막으로 원본에 물은 시각 [F-RNT-01·03·06·07·24·25·26]';
