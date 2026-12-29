SET LOCAL lock_timeout = '5s';

-- F-RNT-27, D-RNT-206. 탈퇴 확정 때 그 회원의 시도권을 모두 지운다. 없으면 탈퇴마다 모든 지역이 테이블 전체를 훑는다.
CREATE INDEX ix_ticket_user ON rent_ticket (user_id);
