SET LOCAL lock_timeout = '5s';
-- D-RNT-208 자리를 다시 잡거나 해제한 순서를 숫자로 가린다. 다시 잡은 적이 있던 요청은 1, 나머지는 0이 된다
ALTER TABLE rent_request
    RENAME COLUMN is_reoccupied TO slot_seq;

ALTER TABLE rent_request
    ALTER COLUMN slot_seq DROP DEFAULT,
    ALTER COLUMN slot_seq TYPE integer USING slot_seq::integer;

ALTER TABLE rent_request
    ALTER COLUMN slot_seq SET DEFAULT 0,
    ADD CONSTRAINT ck_request_slot_seq CHECK (
        slot_seq >= 0
    );  -- 첫 자리 잡기가 0이고 그 뒤로 커지기만 함

COMMENT ON COLUMN rent_request.slot_seq IS '자리 차수. 자리 다시 잡기를 부르기 전과 대여 확정 전의 자리 해제마다 1씩 올리고 그 값을 함께 보냄. 확정 뒤에는 바꾸지 않음(D-RNT-208) [F-RNT-01·02·05·08·16·19·33]';
