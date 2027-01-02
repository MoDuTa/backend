SET LOCAL lock_timeout = '5s';

-- F-ACC-23 지자체 상태 변경 반영(D-ACC-90)
COMMENT ON COLUMN tenant_followup.pending_work IS 'EV-ACC-07 보존·준비 확인·종료 재처리 중 하나. 완료 시 NULL (Account ERD 3.12, D-ACC-90)';
