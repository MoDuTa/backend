SET LOCAL lock_timeout = '5s';
-- F-RNT-08 4단계 처리자와 함께 남기는 현장 확인 메모
ALTER TABLE rent_request
    ADD COLUMN decision_memo varchar(500);

COMMENT ON COLUMN rent_request.decision_memo IS '관리자가 처리할 때 적은 현장 확인 메모. 관리자 처리가 아니면 NULL [F-RNT-08]';
