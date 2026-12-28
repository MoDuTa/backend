SET LOCAL lock_timeout = '5s';

-- F-ACC-29 이관 회원 일괄 등록. 기존 검사에 없는 목록 참조와 확정 시각은 추정하지 않는다.
ALTER TABLE migration_check ADD COLUMN request_hash varchar(64);
COMMENT ON COLUMN migration_check.request_hash IS '사전 검사 요청의 HMAC. 원본·목록 파기 후 동일 요청 재확인용. 종전 검사는 NULL';
