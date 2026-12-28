SET LOCAL lock_timeout = '5s';
-- D-RNT-189 단말을 다른 자전거로 옮긴 뒤 온 앞 자전거의 사건을 알아보려고 첫 승인의 단말 공개키를 남긴다.
-- 대여 요청을 저장하는 코드가 아직 없어 있던 행이 없으므로 NOT NULL로 더한다
ALTER TABLE rent_request
    ADD COLUMN device_key bytea NOT NULL,
    ADD CONSTRAINT ck_request_device_key CHECK (
        octet_length(device_key) = 32
    );  -- 키 길이

COMMENT ON COLUMN rent_request.device_key IS '첫 승인 때 서명을 확인한 단말 공개키(32바이트). 단말을 다른 자전거로 옮긴 뒤 온 이 대여의 사건을 알아보는 데 씀(D-RNT-189) [F-RNT-01·16]';
