-- 첫 로그인 전 회원의 서울 두 기관과 대전 한 기관, 같은 지역의 미연결 건을 함께 둔다.
INSERT INTO account (account_id, role_code, status) VALUES ('0193d4e7-1da0-7fa4-a501-f4c7b1632003', 'CITIZEN', 'FIRST_LOGIN');
INSERT INTO citizen_profile (account_id, role_code, phone_key, phone_key_version, phone_cipher,
                             verified_at, identity_key, identity_key_version, identity_key_source)
SELECT account_id, role_code, repeat('a',64), 1, decode('01' || repeat('00',37),'hex'),
       now(), repeat('b',64), 1, 'PHONE_NAME' FROM account;

INSERT INTO tenant_followup (tenant_id, applied_no, latest_no, is_ready_confirmed)
VALUES ('001', 1, 1, true), ('002', 1, 1, true);
INSERT INTO migration_agency (tenant_id, legacy_org_id) VALUES ('001','A'), ('001','B'), ('002','A');
INSERT INTO migration_scope (tenant_id, migration_id, legacy_org_id)
SELECT tenant_id, 'batch-' || legacy_org_id, legacy_org_id FROM migration_agency;
INSERT INTO migration_check (check_id, tenant_id, legacy_org_id, service_name, closure_ref, status, snapshot_version)
SELECT tenant_id || legacy_org_id, tenant_id, legacy_org_id, 'legacy', tenant_id || legacy_org_id, 'DONE', '1'
FROM migration_agency;
INSERT INTO migration_source (source_id, tenant_id, source_system_id, legacy_member_key,
                              retention_years, retention_final_id, retention_previous_id, retention_source_version)
SELECT check_id, tenant_id, legacy_org_id, repeat('c',64), 3, 'f1', 'roster', 'v1' FROM migration_check;
INSERT INTO migration_match (check_id, source_id, tenant_id, phone_key, phone_key_version,
                             identity_key, identity_key_version, result, input_hash)
SELECT check_id, check_id, tenant_id, repeat('a',64), 1, repeat('b',64), 1, 'CLEAR', repeat('d',64)
FROM migration_check;
INSERT INTO migration_request (request_id, tenant_id, migration_id, check_id, source_id, input_hash,
                               first_result, final_result, status, account_id)
SELECT 'req-' || check_id, migration_check.tenant_id, 'batch-' || legacy_org_id, check_id, check_id, repeat('d',64),
       'LINKED', 'LINKED', 'REGISTERED', account_id
FROM migration_check CROSS JOIN account;

INSERT INTO migration_source (source_id, tenant_id, source_system_id, legacy_member_key, phone_cipher, name_cipher)
SELECT state, '001', 'A', repeat(k,64), decode('01' || repeat('00',37),'hex'),
       CASE WHEN state='WAITING' THEN decode('01' || repeat('00',37),'hex') END
FROM (VALUES ('WAITING','e'), ('HELD','f')) AS pending(state,k);
INSERT INTO migration_match (check_id, source_id, tenant_id, phone_key, phone_key_version,
                             identity_key, identity_key_version, result, input_hash)
SELECT '001A', source_id, tenant_id, legacy_member_key, 1, CASE WHEN source_id='WAITING' THEN repeat('b',64) END,
       CASE WHEN source_id='WAITING' THEN 1 END, 'CLEAR', repeat('d',64)
FROM migration_source WHERE account_id IS NULL;
INSERT INTO migration_request (request_id, tenant_id, migration_id, check_id, source_id, input_hash,
                               first_result, status, first_reason, hold_reason, held_at)
VALUES ('waiting', '001', 'batch-A', '001A', 'WAITING', repeat('d',64), 'WAITING', 'WAITING', NULL, NULL, NULL),
       ('held', '001', 'batch-A', '001A', 'HELD', repeat('d',64), 'HELD', 'HELD', 'PASS_REQUIRED', 'PASS_REQUIRED', now());
