SET LOCAL lock_timeout = '5s';

-- D-BIL-64 늦게 온 요금 없이 종료도 탈퇴 확정을 보고 이용권을 소멸시킨다. D-BIL-70 배정하지 않는 확인 건은 시스템이 닫는다.
COMMENT ON COLUMN withdrawal_lock.status IS '진행 상태 [F-BIL-01·02·04·06·10~13·17·20·23]';
COMMENT ON COLUMN withdrawal_lock.closed_at IS '취소·확정·교체된 시각 [F-BIL-12·13·17·20]';
COMMENT ON COLUMN pass.status IS '저장 상태. 만료·사용 불가 같은 화면 상태는 조회할 때 계산(R-BIL-03) [F-BIL-01~04·10~13·17~23]';
COMMENT ON COLUMN pass.ended_at IS '환불 또는 소멸로 효력이 끝난 시각 [F-BIL-12·17·19·20]';
COMMENT ON COLUMN ops_case.status IS '열림 / 닫힘 [F-BIL-12·16·17·19~21]';
COMMENT ON COLUMN ops_case.closed_at IS '닫은 시각 [F-BIL-12·16·17·19~21]';
