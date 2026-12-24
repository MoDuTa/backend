SET LOCAL lock_timeout = '5s';

-- F-NTF-03 알림 저장 및 전송 · D-NTF-51. 기존 행과 직전 버전의 LOGIN_ID_ADDED를 유지하고 SOCIAL_UNLINKED를 추가한다.
-- 새 쓰기는 즉시 검사하고, 기존 행 검사는 배타 잠금을 놓은 뒤 다음 마이그레이션에서 수행한다.
ALTER TABLE send_request DROP CONSTRAINT ck_send_request_security;
ALTER TABLE send_request ADD CONSTRAINT ck_send_request_security CHECK (kind<>'ACCOUNT_SECURITY' OR (source_service='ACCOUNT' AND target_type='APP' AND tenant_id IS NULL AND priority='NORMAL' AND expires_at IS NOT NULL AND expires_at=requested_at+interval '24 hours' AND jsonb_typeof(payload)='object' AND payload ? 'action' AND payload-'action'='{}'::jsonb AND coalesce(payload->>'action','') IN ('SOCIAL_LINKED','SOCIAL_UNLINKED','PHONE_CHANGED','PASSWORD_RESET','ACCOUNT_RECOVERED','RECOVERY_CODE_REISSUED','LOGIN_ID_ADDED','PHONE_DETACHED','MIGRATION_LINKED'))) NOT VALID;
COMMENT ON CONSTRAINT ck_send_request_security ON send_request IS 'EV-ACC-11 · 본인 앱에 변경 종류만 전달. 인증·복구 자료 제외. LOGIN_ID_ADDED는 구버전 호환용';
COMMENT ON COLUMN send_request.payload IS '최소 표시 변수와 사유. 보안 알림은 변경 종류만 저장. LOGIN_ID_ADDED는 구버전 호환용';
