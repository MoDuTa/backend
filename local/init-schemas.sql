-- 로컬과 시험용 스키마와 계정. 배포에서는 지자체나 서비스를 추가하는 절차가 같은 세 문장을 쓴다(디렉터리 설계 7.2).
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
        EXECUTE format('CREATE ROLE %I LOGIN PASSWORD %L', schema_name || '_app', 'local');
        EXECUTE format('CREATE SCHEMA %I AUTHORIZATION %I', schema_name, schema_name || '_app');
        EXECUTE format('ALTER ROLE %I SET search_path = %I', schema_name || '_app', schema_name);
    END LOOP;
END
$$;
