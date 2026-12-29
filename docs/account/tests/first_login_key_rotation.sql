-- PostgreSQL 16의 빈 DB에 Account_ERD.sql 적용 후 psql -v ON_ERROR_STOP=1 -f 로 실행한다.
-- F-ACC-30 이관 회원 첫 로그인 · 키 교체 뒤 부분 보류. 암호문과 버전별 HMAC은 서로 구별되는 시험값이다.
BEGIN;
SET LOCAL search_path = central_account, pg_catalog;

INSERT INTO account(account_id,role_code,status) VALUES ('pending01','CITIZEN','FIRST_LOGIN');
INSERT INTO citizen_profile(account_id,role_code,phone_key,phone_key_version,phone_cipher)
VALUES ('pending01','CITIZEN',repeat('3',64),1,decode('01'||repeat('aa',48),'hex'));

-- 서울(012)은 이름만 v2, 대전(013)은 생년월일만 v1로 남아 있다. 기관 원문은 없다.
DO $$
DECLARE t text; outcome text;
BEGIN
  FOREACH t IN ARRAY ARRAY['012','013'] LOOP
    INSERT INTO tenant_followup(tenant_id,applied_no,latest_no,is_ready_confirmed,service_opened_at)
    VALUES (t,1,1,true,now()-interval '1 day');
    INSERT INTO migration_agency(tenant_id,legacy_org_id,retention_until)
    VALUES (t,'ORG'||t,now()-interval '1 day'+interval '3 years');
    INSERT INTO migration_scope(tenant_id,migration_id,legacy_org_id) VALUES (t,'m'||t,'ORG'||t);
    INSERT INTO migration_check(check_id,tenant_id,legacy_org_id,service_name,closure_ref,status,snapshot_version)
    VALUES ('c'||t,t,'ORG'||t,'s'||t,'ref'||t,'DONE','v1');
    INSERT INTO migration_source(source_id,tenant_id,source_system_id,legacy_member_key,retention_years,retention_final_id,retention_previous_id,retention_source_version)
    VALUES ('s'||t,t,'L'||t,repeat('a',61)||t,3,'final1','roster','v1');
    INSERT INTO migration_match(check_id,source_id,tenant_id,phone_key,phone_key_version,
                                identity_key,identity_key_version,birth_date_key,birth_date_key_version,result,input_hash)
    VALUES ('c'||t,'s'||t,t,repeat('3',64),1,
            CASE WHEN t='012' THEN repeat('a',64) END,CASE WHEN t='012' THEN 2 END,
            CASE WHEN t='013' THEN repeat('f',64) END,CASE WHEN t='013' THEN 1 END,'CLEAR',repeat('d',61)||t);
    outcome := CASE WHEN t='012' THEN 'CREATED' ELSE 'LINKED' END;
    INSERT INTO migration_request(request_id,tenant_id,migration_id,check_id,source_id,input_hash,
                                  first_result,status,account_id,final_result)
    VALUES ('r'||t,t,'m'||t,'c'||t,'s'||t,repeat('d',61)||t,outcome,'REGISTERED','pending01',outcome);
    -- 서울만 있으면 이름은 기관의 v2, 제공받지 않은 생년월일은 최신 버전을 쓴다.
    IF t='012' AND NOT EXISTS (SELECT FROM first_login_key_versions('pending01',3,2)
                               WHERE identity_key_version=2 AND birth_date_key_version=2)
    THEN RAISE EXCEPTION 'expected source version for name and latest version for absent birth date';
    END IF;
  END LOOP;
END $$;

-- 잠금 뒤 확정 시각에 만료된 건은 없다. 회원 생년월일의 대조값은 v1에서 b, v2에서 e로 시작한다.
DO $$
DECLARE versions record;
BEGIN
  PERFORM 1 FROM account WHERE account_id='pending01' FOR UPDATE;
  PERFORM 1 FROM migration_source WHERE source_id IN ('s012','s013') ORDER BY source_id FOR UPDATE;
  PERFORM 1 FROM migration_request WHERE account_id='pending01' ORDER BY request_id FOR UPDATE;
  SELECT * INTO STRICT versions FROM first_login_key_versions('pending01',2,2);
  UPDATE citizen_profile SET verified_at=now(),identity_key_source='PHONE_NAME',
    name_cipher=decode('01'||repeat('bb',48),'hex'),birth_date_cipher=decode('01'||repeat('cc',48),'hex'),
    identity_key=repeat('a',64),identity_key_version=versions.identity_key_version,
    birth_date_key=repeat(CASE versions.birth_date_key_version WHEN 1 THEN 'b' WHEN 2 THEN 'e' END,64),
    birth_date_key_version=versions.birth_date_key_version
  WHERE account_id='pending01';

  UPDATE migration_request SET hold_reason='BIRTH_DATE_MISMATCH',held_at=now() WHERE request_id='r013';
  UPDATE account SET status='ACTIVE',login_id='pending01',password_hash='$argon2id$v=19$fixture',joined_at=now()
  WHERE account_id='pending01';
  UPDATE migration_request SET first_login_event_id=gen_random_uuid(),first_login_completed_at=now()
  WHERE request_id='r012';

  -- 보류와 완료 검사가 모두 끝난 뒤 회원 프로필만 최신 버전으로 저장한다.
  UPDATE citizen_profile SET birth_date_key=repeat('e',64),birth_date_key_version=2 WHERE account_id='pending01';
  -- 최신 프로필과 v1 자료를 직접 비교해 불일치를 확정하는 우회는 허용하지 않는다.
  IF NOT EXISTS (SELECT FROM citizen_profile p CROSS JOIN migration_match m
                 WHERE p.account_id='pending01' AND m.source_id='s013'
                   AND migration_identity_result(p,m)='UNVERIFIABLE')
  THEN RAISE EXCEPTION 'cross-version comparison must remain unverifiable';
  END IF;
  IF NOT EXISTS (SELECT FROM account JOIN citizen_profile USING(account_id)
                 WHERE account_id='pending01' AND status='ACTIVE' AND identity_key_version=2
                   AND birth_date_key_version=2 AND birth_date_key=repeat('e',64))
     OR NOT EXISTS (SELECT FROM migration_request WHERE request_id='r012' AND hold_reason IS NULL
                    AND first_login_completed_at=now() AND first_login_event_id IS NOT NULL)
     OR NOT EXISTS (SELECT FROM migration_request JOIN migration_match USING(tenant_id,check_id,source_id)
                    WHERE request_id='r013' AND status='REGISTERED' AND hold_reason='BIRTH_DATE_MISMATCH'
                      AND held_at IS NOT NULL AND first_login_event_id IS NULL AND first_login_completed_at IS NULL
                      AND birth_date_key_version=1 AND birth_date_key=repeat('f',64))
  THEN RAISE EXCEPTION 'expected active account, Seoul complete and Daejeon held with original v1 evidence';
  END IF;
END $$;
SET CONSTRAINTS ALL IMMEDIATE;
ROLLBACK;
