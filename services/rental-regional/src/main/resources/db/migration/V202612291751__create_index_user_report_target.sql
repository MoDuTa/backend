SET LOCAL lock_timeout = '5s';

-- F-RNT-11·12. 대여 한 건의 신고와 처리 결과. uq_report_target_open은 처리 전 신고만 담아 처리한 신고를 찾지 못한다.
CREATE INDEX ix_report_target ON user_report (target_id);
