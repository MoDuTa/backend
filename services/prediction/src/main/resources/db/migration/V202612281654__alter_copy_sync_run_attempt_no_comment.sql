SET LOCAL lock_timeout = '5s';

-- station 무응답 말고도 다시 하는 경우가 늘었다(F-PRD-07 E2~E4, D-PRD-37).
COMMENT ON COLUMN copy_sync_run.attempt_no IS '그날의 시도 순번. 끝내지 못해 1시간(안) 뒤 다시 하면 2 [F-PRD-07]';
