SET LOCAL lock_timeout = '5s';
-- D-RNT-234 잠금 해제 실패·반납 확인 실패 신고의 처음 결과를 신고 번호로 저장한다. 앞 판의 코드가 쓰는 요청 종류는 그대로 저장된다
ALTER TABLE external_request
    DROP CONSTRAINT ck_extreq_type;
ALTER TABLE external_request
    ADD CONSTRAINT ck_extreq_type CHECK (
        request_type IN ('UNLOCK_FAIL','RETURN_FAIL','THEFT_REPORT','BREAKDOWN','NOT_FOUND','LOCATION_FIX','SCAN','INBOUND','RECOVERY_FAIL','FIELD_FAULT','REPAIR_DONE','REPORT_DECISION')
    );  -- 허용된 요청 종류

COMMENT ON COLUMN external_request.request_type IS '요청 종류 [F-RNT-05·06·07·21·24·25]';
COMMENT ON COLUMN external_request.request_id IS '요청의 번호. 종류마다 다름 [F-RNT-05·06·07·21·24·25]';
COMMENT ON COLUMN external_request.bike_no IS '대상 자전거 [F-RNT-05·06·07·21·24·25]';
COMMENT ON COLUMN external_request.observed_at IS '현장에서 확인하거나 신고한 시각. 그 뒤 이용 상태가 바뀌었으면 거절하는 기준(D-RNT-122). 신고 처리 결정이면 관리자의 현장 확인 시각(D-RNT-177) [F-RNT-05·06·07·21·24·25]';
COMMENT ON COLUMN external_request.content_hash IS '받은 내용의 해시. 같은 번호가 다른 내용으로 오면 거절. 신고 처리 결정에는 반드시 있고(D-RNT-178) 현장 작업(D-RNT-195)과 report의 다른 요청(D-RNT-234)에도 넣음 [F-RNT-05·06·07·21·24·25]';
COMMENT ON COLUMN external_request.result_code IS '확정한 결과 코드. 거절이면 거절 사유 [F-RNT-05·06·07·21·24·25]';
COMMENT ON COLUMN external_request.result IS '처음 돌려준 응답. 같은 번호로 다시 오면 그대로 돌려줌 [F-RNT-05·06·07·21·24·25]';
COMMENT ON COLUMN external_request.processed_at IS '처리 시각 [F-RNT-05·06·07·21·24·25]';
