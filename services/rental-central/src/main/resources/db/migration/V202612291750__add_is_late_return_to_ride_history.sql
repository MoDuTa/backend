SET LOCAL lock_timeout = '5s';
-- D-RNT-214 조회를 전환한 뒤에도 관리자 대여 상세가 늦은 반납 표시를 답하도록 철거 전 보존 때 함께 받는다
ALTER TABLE ride_history
    ADD COLUMN is_late_return boolean;

COMMENT ON COLUMN ride_history.is_late_return IS '철거 전 보존 때 받은 늦은 반납 표시. 보존 전의 행과 이관 대여는 NULL(D-RNT-214) [F-RNT-12·34]';
