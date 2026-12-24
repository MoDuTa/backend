SET LOCAL lock_timeout = '5s';
-- D-SIM-37 암호화 방식 확정. 값의 뜻만 바뀌고 이미 저장한 행은 없다
COMMENT ON COLUMN virtual_device.enc_key_id IS '개인키, 단말 임시 개인키, 세션 키를 암호화한 배포 비밀값의 이름(v1). 비밀값을 바꿀 때 어느 값으로 풀지 가림 [F-SIM-01]';
