-- F-NTF-03 알림 저장 및 전송. 기존 행이 보존된 경우에만 시험 자료 한 건을 회수한다.
-- 다른 통합 시험의 초기 데이터에는 포함되지 않는다.
DO $$
BEGIN
    DELETE FROM send_request
    WHERE request_id = 'test-legacy-login' AND kind = 'ACCOUNT_SECURITY'
      AND target_id = 'member' AND payload = '{"action":"LOGIN_ID_ADDED"}'::jsonb;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'F-NTF-03: legacy security alert missing or changed after upgrade';
    END IF;
END
$$;
