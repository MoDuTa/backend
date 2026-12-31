SET LOCAL lock_timeout = '5s';

-- D-BIL-67 1분 주기 확인도 이 값을 바꾼다.
COMMENT ON COLUMN pass_refund.is_processing_guided IS '시민에게 ''처리 중''으로 안내했는지. 최종 거절·실패를 푸시로 알릴지 정함(D-BIL-47). 1분 주기 확인까지 넘어가면 안내한 것으로 봄(D-BIL-67) [F-BIL-04·19·21]';
