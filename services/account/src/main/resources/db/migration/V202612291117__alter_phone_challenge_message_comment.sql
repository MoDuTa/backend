SET LOCAL lock_timeout = '5s';

-- F-ACC-06 시민 비밀번호 재설정
COMMENT ON COLUMN phone_challenge.message_cipher IS '문자 본문 암호문. FIND_ID와 RESET은 발신 번호도 함께 암호화하고 확인·무효화·만료 시 제거';
