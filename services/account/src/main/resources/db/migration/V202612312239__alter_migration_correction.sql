SET LOCAL lock_timeout = '5s';

-- F-ACC-29 이관 회원 일괄 등록 E2·E8. 증빙 번호의 기존 유일 제약과 변경 금지를 함께 적용한다.
ALTER TABLE migration_request DROP CONSTRAINT ck_migration_request_waiting,
  ADD CONSTRAINT ck_migration_request_waiting CHECK (
    (status<>'WAITING' OR (check_id IS NOT NULL AND source_id IS NOT NULL AND first_result='WAITING' AND hold_reason IS NULL))
    AND (status NOT IN ('HELD','WAITING') OR (account_id IS NULL AND final_result IS NULL))
    AND (pass_receipt_id IS NULL OR (btrim(pass_receipt_id)<>'' AND final_result IS NOT DISTINCT FROM 'LINKED'
      AND (first_reason IS NOT DISTINCT FROM 'PASS_REQUIRED' OR
        (first_result='WAITING' AND previous_request_id IS NOT NULL AND first_login_completed_at IS NOT NULL)))));
COMMENT ON COLUMN migration_request.pass_receipt_id IS '고객센터 PASS와 원천 권리를 확인한 일회성 증빙 번호. 전화번호 단독 보류 또는 가입 대기 뒤 불일치 정정에 사용';
ALTER TABLE migration_receipt ADD COLUMN rejected_ref_hash varchar(64),
  ADD CONSTRAINT ck_migration_receipt_ref_error CHECK (
    (rejected_ref_hash IS NULL AND first_reason IS DISTINCT FROM 'DATA_REF_MISMATCH') OR
    (rejected_ref_hash IS NOT NULL AND first_reason IS NOT DISTINCT FROM 'DATA_REF_MISMATCH'
     AND first_result='HELD' AND rejected_ref_hash<>member_ref_hash));
COMMENT ON COLUMN migration_receipt.rejected_ref_hash IS '잘못 보낸 객체 참조의 SHA-256. 경로를 열지 않고 직전 오류 대조에만 사용';
