SET LOCAL lock_timeout = '5s';
-- D-PRD-43 재고 이벤트가 밀려 예측 API를 부르지 않고 실패한 호출의 사유(STOCK_LAGGED)를 받는다. 허용 값을 넓히기만 한다
ALTER TABLE refresh_call
    DROP CONSTRAINT ck_call_reason,
    ADD CONSTRAINT ck_call_reason CHECK (
        (status = 'RUNNING' AND reason IS NULL) OR (status = 'SUCCEEDED' AND (reason IS NULL OR reason = 'NO_TARGET_STATION')) OR (status = 'FAILED' AND reason IS NOT NULL AND reason IN ('API_TIMEOUT','API_ERROR','BAD_RESPONSE','NO_RESULT','ABANDONED','NO_CENTER','NO_BUNDLE','STOCK_LAGGED'))
    );
