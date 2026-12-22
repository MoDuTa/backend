-- 로컬과 시험용 스키마와 계정. 배포에서는 지자체나 서비스를 추가하는 절차가 같은 문장을 쓴다(디렉터리 설계 7.2).
-- 비밀번호는 로컬에서만 쓰는 값이다. 다른 환경의 비밀번호는 Vault에 있다.
DO $$
DECLARE
    schema_name text;
BEGIN
    FOR schema_name IN
        SELECT 'central_' || service
        FROM unnest(ARRAY['account', 'tenant', 'policy', 'notification', 'billing', 'payment', 'settlement', 'mileage', 'statistics', 'simulator', 'rental']) AS service
        UNION ALL
        SELECT 'r' || tenant || '_' || service
        FROM unnest(ARRAY['001', '002']) AS tenant,
             unnest(ARRAY['rental', 'station', 'bike', 'integration', 'field_ops', 'report', 'prediction']) AS service
    LOOP
        -- 실행 계정. 행만 읽고 쓴다
        EXECUTE format('CREATE ROLE %I LOGIN PASSWORD %L', schema_name || '_app', 'local');
        -- 구조 변경 계정. 스키마를 소유하고 Flyway만 쓴다
        EXECUTE format('CREATE ROLE %I LOGIN PASSWORD %L', schema_name || '_flyway', 'local');
        EXECUTE format('CREATE SCHEMA %I AUTHORIZATION %I', schema_name, schema_name || '_flyway');
        EXECUTE format('ALTER ROLE %I SET search_path = %I', schema_name || '_app', schema_name);
        EXECUTE format('ALTER ROLE %I SET search_path = %I', schema_name || '_flyway', schema_name);
        -- 구조 변경 계정이 앞으로 만드는 테이블을 실행 계정이 바로 쓸 수 있게 한다
        EXECUTE format('GRANT USAGE ON SCHEMA %I TO %I', schema_name, schema_name || '_app');
        EXECUTE format('ALTER DEFAULT PRIVILEGES FOR ROLE %I IN SCHEMA %I GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO %I', schema_name || '_flyway', schema_name, schema_name || '_app');
        EXECUTE format('ALTER DEFAULT PRIVILEGES FOR ROLE %I IN SCHEMA %I GRANT USAGE, SELECT ON SEQUENCES TO %I', schema_name || '_flyway', schema_name, schema_name || '_app');
    END LOOP;
END
$$;
