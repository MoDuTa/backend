SET LOCAL lock_timeout = '5s';
-- ERD 3.17 승인 때의 단말 응답에서 얻은 이른 쪽은 확실한 값이라, 뒤에 온 LTE 메시지로 되돌아가지 않게 따로 둔다
ALTER TABLE device_boot_anchor
    ADD COLUMN approved_boot_from timestamptz;

COMMENT ON COLUMN device_boot_anchor.approved_boot_from IS '승인 때의 단말 응답에서 얻은 이른 쪽(허가 토큰 발급 시각 − 경과 시간). 승인이 없었으면 NULL [F-RNT-01·03·16]';
COMMENT ON COLUMN device_boot_anchor.boot_from IS '그 부팅이 시작된 시각의 범위(이른 쪽). LTE 메시지에서 얻은 값. 수신 시각 − 경과 시간으로 좁힘 [F-RNT-03·16]';
COMMENT ON COLUMN rent_request.pass_mark_result IS 'billing 이용권 사용 표시 결과. NULL이면 다시 받을 때 billing에서 결과부터 확인하고, 기록이 없으면 표시를 다시 요청(D-RNT-03) [F-RNT-01]';
