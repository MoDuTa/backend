SET LOCAL lock_timeout = '5s';

-- F-ITG-09·15. 대기 상태, 완료 통지·재확인, 계정 생성 결과로 증명할 수 있는 이력만 옮긴다.
-- first_login_confirmed_at은 확인 시각이다. 실제 완료 시각과 파기 확인 근거는 비워 둔다.
UPDATE member_origin AS o
   SET was_first_login_pending = true
 WHERE o.was_first_login_pending IS FALSE
   AND (o.is_first_login_pending IS TRUE OR o.first_login_source IS NOT NULL
        OR EXISTS (SELECT 1 FROM transfer_request q
                    WHERE q.origin_id = o.origin_id AND q.purpose = 'ACCOUNT'
                      AND q.account_result = 'CREATED'));
