SET LOCAL lock_timeout = '5s';

ALTER TABLE pending_list DROP CONSTRAINT ck_pending_scope,
ADD CONSTRAINT ck_pending_scope CHECK (
        end_applied_no BETWEEN 1 AND 9007199254740991
        AND legacy_org_id COLLATE "C" ~ '^[A-Z0-9_]{1,40}$' AND migration_ref ~ '[^[:space:]]'
        AND operation IN ('BILLING_SUCCESSION','RENTAL_HISTORY','PAYMENT_HISTORY','MILEAGE_MIGRATION','MILEAGE_ADJUSTMENT')
    );
COMMENT ON COLUMN pending_list.operation IS '이용권 승계, 과거 대여, 기존 결제, 마일리지 최초 이관 또는 정정 [F-ITG-11]';

CREATE OR REPLACE FUNCTION check_pending_scope() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, ${flyway:defaultSchema}, pg_temp AS $scope$
DECLARE
    scope_row pending_list%ROWTYPE;
    n integer;
BEGIN
    IF TG_OP = 'INSERT' THEN scope_row := NEW; ELSE scope_row := OLD; END IF;
    SELECT count(*) INTO n FROM pending_list AS p
        WHERE p.end_applied_no = scope_row.end_applied_no AND p.legacy_org_id = scope_row.legacy_org_id
          AND p.migration_ref = scope_row.migration_ref;
    IF n NOT IN (0, 5) THEN
        RAISE EXCEPTION '기관과 이관별로 다섯 업무를 모두 기록하거나 함께 파기해야 합니다.' USING ERRCODE = '23514';
    END IF;
    RETURN NULL;
END;
$scope$;
