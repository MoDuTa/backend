SET LOCAL lock_timeout = '5s';

-- F-NTF-03 알림 저장 및 전송 · D-NTF-51. 기존 보안 알림도 새 허용 범위를 만족하는지 확인한다.
ALTER TABLE send_request VALIDATE CONSTRAINT ck_send_request_security;
