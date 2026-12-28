SET LOCAL lock_timeout = '5s';

-- F-FOP-04 / D-FOP-37. 재배치 출발 시간 저장(API-FOP-42) 감사 기록을 남기기 위해 target_type 허용값을 확장한다.
ALTER TABLE assignment_audit
    DROP CONSTRAINT assignment_audit_target_type_check;

ALTER TABLE assignment_audit
    ADD CONSTRAINT ck_assignment_audit_target_type CHECK (
        target_type IN ('REGIONS', 'DRIVER', 'DEPARTURE_TIMES')
    );
