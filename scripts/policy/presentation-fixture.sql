-- V1을 적용한 임시 DB 전용. F-POL-04 A1처럼 약관 한 종류만 제시한다.
BEGIN;
INSERT INTO document_version
  (version_id, document_type, change_kind, body, summary, effective_at, recorded_status, change_no)
VALUES ('terms', 'TERMS', 'INITIAL', 'sample', 'sample', now(), 'ACTIVE', 1);

INSERT INTO presentation (presentation_id, flow_type, flow_id, presented_at, expires_at)
SELECT 'p-' || n,
       CASE WHEN :legacy AND n = 1 THEN 'SOCIAL'
            WHEN n % 2 = 0 THEN 'FIRST_LOGIN' ELSE 'PHONE' END,
       'flow-' || n, now(), now() + interval '30 minutes'
FROM generate_series(1, :rows) n;

-- 앞 두 건은 동의 기록까지, 세 번째는 미제출 목록 조회용이다.
INSERT INTO presentation_item (presentation_id, version_id, item_code, is_required)
SELECT 'p-' || n, 'terms', 'TERMS_OF_SERVICE', true FROM generate_series(1, 3) n;
INSERT INTO consent_request
  (signup_request_id, account_id, presentation_id, input_hash, status, agreed_at)
SELECT 'r-' || n, 'a-' || n, 'p-' || n, repeat('a', 64), 'RECORDED', now()
FROM generate_series(1, 2) n;
INSERT INTO consent_choice (signup_request_id, version_id, item_code, is_agreed)
SELECT 'r-' || n, 'terms', 'TERMS_OF_SERVICE', true FROM generate_series(1, 2) n;
COMMIT;

CREATE VIEW invalid_flows AS
SELECT * FROM presentation WHERE flow_type IS NULL OR flow_type NOT IN ('PHONE', 'FIRST_LOGIN');

CREATE VIEW flow_check AS
SELECT pg_get_constraintdef(oid) AS definition FROM pg_constraint
WHERE conrelid = 'presentation'::regclass AND conname = 'ck_presentation_flow_type' AND convalidated;
CREATE TABLE old_check AS TABLE flow_check;

-- 여러 psql 세션이 실제 잠금 대기열에 들어온 뒤에만 다음 단계로 넘어간다.
CREATE FUNCTION wait_for_lock(wanted text, acquired boolean) RETURNS void LANGUAGE plpgsql AS $$
BEGIN
  WHILE NOT EXISTS (
    SELECT FROM pg_locks WHERE relation = 'presentation'::regclass AND locktype = 'relation'
      AND mode = wanted AND granted = acquired AND pid <> pg_backend_pid()
  ) LOOP
    PERFORM pg_sleep(0.002);
  END LOOP;
END;
$$;
