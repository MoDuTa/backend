SET LOCAL lock_timeout = '5s';
-- D-PRD-33 담당 센터를 모르는 대여소의 누락 사유(NO_CENTER)와, 예측 API를 부르지 않고 실패한 회차의 사유(NO_CENTER, NO_STOCK)를 받는다. 허용 값을 넓히기만 한다
ALTER TABLE refresh_run
    DROP CONSTRAINT ck_run_reason,
    ADD CONSTRAINT ck_run_reason CHECK (
        (status = 'RUNNING' AND reason IS NULL) OR (status = 'SUCCEEDED' AND (reason IS NULL OR reason = 'NO_TARGET_STATION')) OR (status = 'FAILED' AND reason IS NOT NULL AND reason IN ('API_TIMEOUT','API_ERROR','BAD_RESPONSE','ABANDONED','NO_CENTER','NO_STOCK')) OR (status = 'SKIPPED' AND reason IS NOT NULL AND reason = 'TENANT_NOT_TARGET')
    );
ALTER TABLE refresh_omission
    DROP CONSTRAINT ck_omit_reason,
    ADD CONSTRAINT ck_omit_reason CHECK (
        (stage = 'INPUT' AND reason IN ('NO_STOCK','NO_CENTER','NO_OPS','STALE_OPS')) OR (stage = 'RESPONSE' AND reason IN ('BAD_STANDARD','BAD_TARGET','DUPLICATE','NOT_IN_RESPONSE','CENTER_NOT_IN_RESPONSE','PLAN_MISMATCH'))
    );
