SET LOCAL lock_timeout = '5s';

-- F-ACC-01 시민 전화번호 회원가입. 이관 회원의 첫 로그인 전에도 번호를 보호한다.
-- 기존 중복이 있으면 데이터 변경 없이 마이그레이션을 중단한다.
CREATE UNIQUE INDEX uq_citizen_profile_phone_reserved ON citizen_profile (phone_key) WHERE phone_key IS NOT NULL;
DROP INDEX uq_citizen_profile_phone;
ALTER INDEX uq_citizen_profile_phone_reserved RENAME TO uq_citizen_profile_phone;
COMMENT ON INDEX uq_citizen_profile_phone IS 'D-ACC-57·63 · 첫 로그인 전·가입 처리 중·정상·탈퇴 처리 중 계정 전체에 전화번호 하나당 한 계정. 인증만으로 기존 번호를 분리하지 않음';

COMMENT ON COLUMN citizen_profile.phone_key IS '010 번호 검색값(HMAC). 첫 로그인 전 이관 계정까지 한 번호에 한 계정';
COMMENT ON COLUMN citizen_profile.verified_at IS '번호 확인 시각. 미확인이어도 저장된 번호는 중복 등록 불가';
COMMENT ON COLUMN citizen_profile.identity_key IS 'PHONE_NAME은 번호와 공백을 뺀 이름의 HMAC. 불일치해도 기존 번호 유지';
COMMENT ON COLUMN citizen_profile.phone_detached_at IS '과거 번호 분리 시각. 가입 거절 시 변경 없음, 재등록 시 NULL';
COMMENT ON COLUMN social_link.account_id IS '연결된 시민. 비밀번호 재확인 후 선택한 제공자 연결만 삭제';
COMMENT ON COLUMN migration_request.hold_reason IS '기존 PHONE_INVALID 보류는 정정 시 해제. 중복 가입 거절로 새 보류 없음';
