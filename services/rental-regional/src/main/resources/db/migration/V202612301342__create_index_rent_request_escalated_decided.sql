SET LOCAL lock_timeout = '5s';

-- F-RNT-15. 관리자 예외 목록에서 처리된 이관 요청을 이관 시각 순서로 읽는다. 없으면 5년치 대여 요청을 모두 읽는다.
CREATE INDEX ix_request_escalated_decided ON rent_request (escalated_at, rent_request_id)
    WHERE status <> 'PENDING_UNLOCK' AND escalated_at IS NOT NULL;
