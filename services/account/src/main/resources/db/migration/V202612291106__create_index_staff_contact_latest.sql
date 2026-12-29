SET LOCAL lock_timeout = '5s';

-- D-ACC-88 · F-ACC-12 관리자 계정 조회, F-ACC-15 배송기사 계정 조회
CREATE INDEX ix_staff_contact_latest ON staff_contact (account_id, contact_id DESC);
COMMENT ON INDEX ix_staff_contact_latest IS 'D-ACC-88 · 교체·종료 이력을 포함한 계정별 마지막 담당자 조회';
