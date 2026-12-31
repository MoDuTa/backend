SET LOCAL lock_timeout = '5s';

-- F-ACC-24 미완료 가입·만료 자료 정리, F-ACC-32 시민 전화번호 변경, F-ACC-33 시민 계정 복구
COMMENT ON COLUMN migration_source.legacy_member_cipher IS '원천 반환에 필요한 회원번호 암호문. 종료한 원천은 파기 때 NULL';
