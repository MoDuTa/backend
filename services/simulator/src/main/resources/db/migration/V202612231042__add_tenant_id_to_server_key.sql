SET LOCAL lock_timeout = '5s';
-- D-SIM-29 서버 공개키를 지자체마다 둔다. 이 파일 전에는 키를 넣는 API가 없어 채울 행이 없다
ALTER TABLE server_key
    DROP CONSTRAINT pk_server_key,
    ADD COLUMN tenant_id varchar(3) NOT NULL,
    ADD CONSTRAINT pk_server_key PRIMARY KEY (tenant_id, key_use, key_id);

ALTER TABLE server_key
    ADD CONSTRAINT ck_skey_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식

COMMENT ON TABLE server_key IS '지자체마다 그 지자체의 가상 단말이 쓰는 지역 rental의 공개키';
COMMENT ON COLUMN server_key.tenant_id IS '이 키를 쓰는 지역 rental의 지자체 번호 [F-SIM-01·05·07~09]';
COMMENT ON COLUMN console_action.target_id IS '가상 단말 번호, 고정 비콘 식별번호, 지자체 번호. 파일 적재·결제 시뮬레이터는 NULL [F-SIM-01~05]';
