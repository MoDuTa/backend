SET LOCAL lock_timeout = '5s';
-- D-SIM-43 사건을 생긴 지자체의 rental에만 보낸다. 첫 배포 전이라 채울 행이 없다
ALTER TABLE pending_event
    ADD COLUMN tenant_id varchar(3) NOT NULL;

ALTER TABLE pending_event
    ADD CONSTRAINT ck_pevt_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식

COMMENT ON COLUMN pending_event.tenant_id IS '사건이 생긴 때에 연결된 지자체 번호. 이 지자체의 rental에만 보냄 [F-SIM-03·07~11]';
