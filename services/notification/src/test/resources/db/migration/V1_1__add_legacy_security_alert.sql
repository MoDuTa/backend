-- F-NTF-03 알림 저장 및 전송. 시험 DB에서만 V1의 허용값으로 기존 알림을 만든다.
INSERT INTO send_request (request_id, source_service, kind, cause_id, target_type, target_id,
                          occurred_at, requested_at, priority, expires_at, payload)
VALUES ('test-legacy-login', 'ACCOUNT', 'ACCOUNT_SECURITY', 'test-legacy-login', 'APP', 'member',
        now(), now(), 'NORMAL', now() + interval '24 hours', '{"action":"LOGIN_ID_ADDED"}');
