SET LOCAL lock_timeout = '5s';
-- D-RNT-178 신고 처리 결정의 처음 결과(수락·거절)를 결정 이력 번호로 저장한다. 앞 판의 코드가 쓰는 요청 종류는 그대로 저장된다
ALTER TABLE external_request
    ADD COLUMN content_hash varchar(64);

ALTER TABLE external_request
    DROP CONSTRAINT ck_extreq_type;
ALTER TABLE external_request
    ADD CONSTRAINT ck_extreq_type CHECK (
        request_type IN ('THEFT_REPORT','BREAKDOWN','NOT_FOUND','LOCATION_FIX','SCAN','INBOUND','RECOVERY_FAIL','FIELD_FAULT','REPAIR_DONE','REPORT_DECISION')
    );  -- 허용된 요청 종류
ALTER TABLE external_request
    ADD CONSTRAINT ck_extreq_decision CHECK (
        request_type <> 'REPORT_DECISION' OR (content_hash IS NOT NULL AND result IS NOT NULL)
    );  -- D-RNT-178 신고 처리 결정에는 대조할 해시와 돌려줄 응답이 있음

COMMENT ON COLUMN external_request.request_type IS '요청 종류 [F-RNT-07·21·24·25]';
COMMENT ON COLUMN external_request.request_id IS '요청의 번호. 종류마다 다름 [F-RNT-07·21·24·25]';
COMMENT ON COLUMN external_request.bike_no IS '대상 자전거 [F-RNT-07·21·24·25]';
COMMENT ON COLUMN external_request.observed_at IS '현장에서 확인하거나 신고한 시각. 그 뒤 이용 상태가 바뀌었으면 거절하는 기준(D-RNT-122). 신고 처리 결정이면 관리자의 현장 확인 시각(D-RNT-177) [F-RNT-07·24·25]';
COMMENT ON COLUMN external_request.content_hash IS '받은 내용의 해시. 같은 번호가 다른 내용으로 오면 거절. 신고 처리 결정에는 반드시 있음(D-RNT-178) [F-RNT-07]';
COMMENT ON COLUMN external_request.result_code IS '확정한 결과 코드. 거절이면 거절 사유 [F-RNT-07·21·24·25]';
COMMENT ON COLUMN external_request.result IS '처음 돌려준 응답. 같은 번호로 다시 오면 그대로 돌려줌 [F-RNT-07·21·24·25]';
COMMENT ON COLUMN external_request.processed_at IS '처리 시각 [F-RNT-07·21·24·25]';
