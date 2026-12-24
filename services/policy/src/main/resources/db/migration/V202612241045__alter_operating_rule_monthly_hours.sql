SET LOCAL lock_timeout = '5s';

-- D-POL-12 컬럼을 추가한 트랜잭션의 배타 잠금을 푼 뒤 기존 행을 검사한다.
ALTER TABLE operating_rule
  VALIDATE CONSTRAINT ck_operating_rule_hours_present,
  VALIDATE CONSTRAINT ck_operating_rule_monthly_hours;

-- 검증한 임시 제약이 있어 NOT NULL 설정 때 전체 행을 다시 읽지 않는다.
ALTER TABLE operating_rule ALTER COLUMN monthly_operating_hours SET NOT NULL;
ALTER TABLE operating_rule DROP CONSTRAINT ck_operating_rule_hours_present;
