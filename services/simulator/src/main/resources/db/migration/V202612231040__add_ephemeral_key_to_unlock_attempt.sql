SET LOCAL lock_timeout = '5s';
-- D-SIM-30 단말 난수와 함께 만드는 임시 개인키. 이 파일 전에는 난수를 내는 코드가 없어 채울 행이 없다
ALTER TABLE unlock_attempt
    ADD COLUMN ephemeral_private_key_enc bytea;

ALTER TABLE unlock_attempt
    ADD CONSTRAINT ck_unlock_ephemeral CHECK (
        (nonce IS NULL) = (ephemeral_private_key_enc IS NULL) AND (ephemeral_private_key_enc IS NULL OR octet_length(ephemeral_private_key_enc) > 32)
    );  -- D-SIM-30 임시 개인키는 난수와 함께 있고 함께 지워짐. 평문 개인키는 저장하지 않음

COMMENT ON COLUMN unlock_attempt.ephemeral_private_key_enc IS '암호화한 단말 임시 개인키. 난수와 함께 만들고 함께 버림 [F-SIM-07·08]';
COMMENT ON COLUMN virtual_device.enc_key_id IS '개인키, 단말 임시 개인키, 세션 키를 암호화한 배포 비밀값의 이름(안). 비밀값을 바꿀 때 어느 값으로 풀지 가림 [F-SIM-01]';
