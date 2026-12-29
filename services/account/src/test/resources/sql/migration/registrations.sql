-- 한 회원을 서울과 대전에 사전 등록한다. 개시 시각과 보관 기한은 시험별로 정한다.
INSERT INTO account (account_id, role_code, status) VALUES ('pending', 'CITIZEN', 'FIRST_LOGIN');
INSERT INTO citizen_profile (account_id, role_code, phone_key, phone_key_version, phone_cipher,
                             verified_at, identity_key, identity_key_version, identity_key_source)
VALUES ('pending', 'CITIZEN', repeat('a',64), 1, decode('01' || repeat('00',37),'hex'),
        now(), repeat('b',64), 1, 'PHONE_NAME');

INSERT INTO tenant_followup (tenant_id, applied_no, latest_no, is_ready_confirmed)
VALUES ('001', 1, 1, true), ('002', 1, 1, true);
INSERT INTO migration_agency (tenant_id, legacy_org_id) VALUES ('001','ORG'), ('002','ORG');
INSERT INTO migration_scope (tenant_id, migration_id, legacy_org_id)
SELECT tenant_id, 'batch', legacy_org_id FROM migration_agency;
INSERT INTO migration_check (check_id, tenant_id, legacy_org_id, service_name, closure_ref, status, snapshot_version)
SELECT tenant_id, tenant_id, legacy_org_id, 'legacy', tenant_id, 'DONE', '1' FROM migration_agency;
INSERT INTO migration_source (source_id, tenant_id, source_system_id, legacy_member_key,retention_years,retention_final_id,retention_previous_id,retention_source_version)
SELECT tenant_id, tenant_id, 'SYS', repeat('c',64),3,'f1','roster','v1' FROM migration_agency;
INSERT INTO migration_match (check_id, source_id, tenant_id, phone_key, phone_key_version,
                             identity_key, identity_key_version, result, input_hash)
SELECT tenant_id, tenant_id, tenant_id, repeat('a',64), 1, repeat('b',64), 1, 'CLEAR', repeat('d',64)
FROM migration_agency;
INSERT INTO migration_request (request_id, tenant_id, migration_id, check_id, source_id, input_hash,
                               first_result, final_result, status, account_id)
SELECT tenant_id, tenant_id, 'batch', check_id, source_id, input_hash,
       CASE tenant_id WHEN '001' THEN 'CREATED' ELSE 'LINKED' END,
       CASE tenant_id WHEN '001' THEN 'CREATED' ELSE 'LINKED' END, 'REGISTERED', 'pending'
FROM migration_match ORDER BY tenant_id;
