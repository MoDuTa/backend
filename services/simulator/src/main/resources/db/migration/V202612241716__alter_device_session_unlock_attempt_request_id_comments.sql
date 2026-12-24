SET LOCAL lock_timeout = '5s';
-- D-SIM-28 요청 번호는 허가 토큰과 허가값에 담겨 온 값이라 임시잠금 해제 요청 번호일 수도 있다. 설명만 바꾼다
COMMENT ON COLUMN device_session.request_id IS '이 세션을 만든 허가값의 요청 번호. 대여 요청 번호 또는 임시잠금 해제 요청 번호. 세션 종료 증거의 requestId로 담음(D-SIM-28) [F-SIM-08·09]';
COMMENT ON TABLE unlock_attempt IS '요청 번호 하나에 낸 단말 난수와 그 해제 실행·결과';
COMMENT ON COLUMN unlock_attempt.request_id IS '요청 번호. 허가 토큰에 담겨 옴. 용도에 따라 대여 요청 번호 또는 임시잠금 해제 요청 번호 [F-SIM-07·08·10]';
