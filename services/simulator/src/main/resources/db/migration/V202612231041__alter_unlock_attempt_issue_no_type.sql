SET LOCAL lock_timeout = '5s';
-- 허가 토큰의 발급 번호를 rental의 permit_token.issue_no와 같은 정수로 맞춘다(Rent API 명세서 1.3)
ALTER TABLE unlock_attempt
    ALTER COLUMN issue_no TYPE integer USING issue_no::integer;

ALTER TABLE unlock_attempt
    ADD CONSTRAINT ck_unlock_issue_no CHECK (
        issue_no > 0
    );  -- 발급 번호는 양수

COMMENT ON COLUMN unlock_attempt.issue_no IS '난수를 낸 허가 토큰의 발급 번호. 단말 응답에는 이번에 받은 토큰의 값을 담음 [F-SIM-07]';
