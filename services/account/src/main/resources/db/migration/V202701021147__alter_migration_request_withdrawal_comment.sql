SET LOCAL lock_timeout = '5s';

COMMENT ON COLUMN migration_request.withdrawal_id IS '재반영 방지용 탈퇴 참조. 연결 건과 탈퇴 확정 시 본인 일치한 미연결 보류·가입 대기 건에 기록';
