SET LOCAL lock_timeout = '5s';
-- D-RNT-173 시도 마감은 요청 번호 발급 + 60초다. 설명만 바꾸고 저장된 값은 바꾸지 않는다(이 파일 전에는 승인하는 코드가 없음)
COMMENT ON COLUMN rent_request.attempt_deadline_at IS '시도 마감. 대여 요청 번호 발급 + 60초. 허가값을 다시 받아도 바꾸지 않음 [F-RNT-01·02·19]';
COMMENT ON COLUMN permit_token.token_issued_at IS '토큰 발급 시각. 시각 기준점과 미실행 증명 판정에 씀. 대여·임시잠금 해제 토큰은 시도 마감까지, 상태 확인 토큰은 발급 + 60초까지 유효 [F-RNT-01·04]';
COMMENT ON COLUMN temp_unlock_request.attempt_deadline_at IS '시도 마감. 해제 요청 번호 발급 + 60초(D-RNT-25). 허가값을 다시 받아도 바꾸지 않음 [F-RNT-04]';
