SET LOCAL lock_timeout = '5s';

-- D-BIL-60 탈퇴 확정(EV-ACC-04)보다 정정과 환불 완료가 먼저 와도 탈퇴한 회원에게 알림을 보내지 않게 표시를 남긴다.
ALTER TABLE rental_charge
    ADD COLUMN is_user_withdrawn boolean DEFAULT false NOT NULL;

COMMENT ON COLUMN rental_charge.is_user_withdrawn IS '탈퇴한 회원의 대여 표시. 회원 번호가 빈 EV-RNT-02를 받으면 참으로 바꾸고 되돌리지 않음(D-BIL-60) [F-BIL-12·17·19]';
