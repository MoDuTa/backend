SET LOCAL lock_timeout = '5s';
-- D-RNT-211 자리를 다시 잡거나 해제한 순서를 숫자로 가린다. 다시 잡은 자리와 그 해제는 1, 나머지는 0이 된다
ALTER TABLE user_slot
    DROP CONSTRAINT ck_slot_occupied;

ALTER TABLE user_slot
    RENAME COLUMN is_reoccupied TO slot_seq;

ALTER TABLE user_slot
    ALTER COLUMN slot_seq DROP DEFAULT,
    ALTER COLUMN slot_seq TYPE integer USING slot_seq::integer;

ALTER TABLE user_slot
    ALTER COLUMN slot_seq SET DEFAULT 0,
    ADD CONSTRAINT ck_slot_occupied CHECK (
        (slot_status = 'OCCUPIED') = (rent_request_id IS NOT NULL) AND num_nonnulls(tenant_id, rent_request_id, occupied_at) IN (0, 3) AND slot_seq >= 0 AND (slot_status = 'OCCUPIED' OR slot_seq = 0)
    );  -- 대여 요청·대여가 차지했을 때만 지자체, 번호, 차수가 있음

COMMENT ON COLUMN user_slot.slot_seq IS '자리를 잡은 자리 차수. 첫 자리 잡기는 0. 이보다 앞 차수의 해제는 자리를 비우지 않음(D-RNT-211) [F-RNT-33]';

-- 기본 키 (rent_request_id, is_reoccupied)는 이름과 타입이 바뀐 컬럼을 그대로 따른다
ALTER TABLE slot_release
    RENAME COLUMN is_reoccupied TO slot_seq;

ALTER TABLE slot_release
    ALTER COLUMN slot_seq TYPE integer USING slot_seq::integer;

ALTER TABLE slot_release
    ADD CONSTRAINT ck_release_seq CHECK (
        slot_seq >= 0
    );  -- 차수의 범위

COMMENT ON COLUMN slot_release.slot_seq IS '해제의 자리 차수. 이 차수까지 잡은 자리를 비움(D-RNT-211) [F-RNT-33]';
