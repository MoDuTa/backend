SET LOCAL lock_timeout = '5s';

COMMENT ON TABLE send_request IS '원인과 수신 범위별 최초 요청 · F-NTF-02, F-NTF-03, F-NTF-05 · D-NTF-01 · D-NTF-02 · D-NTF-18 · D-NTF-29 · D-NTF-31 · D-NTF-36 · D-NTF-39 · D-NTF-40 · D-NTF-43 · D-NTF-44 · D-NTF-45 · D-NTF-46 · D-NTF-47 · D-NTF-48';
COMMENT ON COLUMN send_request.payload IS '최소 표시 변수와 사유. RETURN_DONE은 params.lockReceivedAt(잠금 결과 최초 수신 시각)을 최상위 키 lockReceivedAt에 저장하고 재전송·복구 시 유지. 보안 알림은 변경 종류만 저장. LOGIN_ID_ADDED는 구버전 호환용';
