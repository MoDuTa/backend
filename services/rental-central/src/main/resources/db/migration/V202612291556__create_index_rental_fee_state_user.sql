SET LOCAL lock_timeout = '5s';

-- F-RNT-27, D-RNT-206. 탈퇴 확정 때 그 회원의 요금 기록에서 회원 번호를 지운다. ix_feestate_user는 막는 요금만 담아 쓸 수 없다.
CREATE INDEX ix_feestate_unlink ON rental_fee_state (user_id)
    WHERE user_id IS NOT NULL;
