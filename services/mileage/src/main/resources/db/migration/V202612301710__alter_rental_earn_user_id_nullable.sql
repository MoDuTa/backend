SET LOCAL lock_timeout = '5s';
-- D-MIL-50 적립 대조에서 회원 번호가 비어서 온 대여(탈퇴 확정)를 적립 없이 처리를 끝낸 기록으로 남긴다.
-- skip_reason IS NOT NULL이 없으면 사유가 NULL일 때 검사 결과도 NULL이 되어 통과한다
ALTER TABLE rental_earn
    ALTER COLUMN user_id DROP NOT NULL,
    ADD CONSTRAINT ck_earn_user CHECK (
        user_id IS NOT NULL OR (status = 'DONE' AND skip_reason IS NOT NULL AND skip_reason = 'WITHDRAWN')
    );
COMMENT ON COLUMN rental_earn.user_id IS '회원 번호. 적립 대조에서 비어서 온 대여(탈퇴 확정)만 NULL(D-MIL-50) [F-MIL-04·06·12]';
