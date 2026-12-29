SET LOCAL lock_timeout = '5s';

-- F-RNT-27, D-RNT-35. 탈퇴 확정 때 그 회원의 신고에서 회원 번호를 지운다. 없으면 탈퇴마다 모든 지역이 테이블 전체를 훑는다.
CREATE INDEX ix_report_user ON user_report (user_id);
