-- PostgreSQL 16 · Account_ERD.sql 적용 후 psql -v ON_ERROR_STOP=1 -f 로 실행한다.
-- F-ACC-24 미완료 가입·만료 자료 정리, F-ACC-29 이관 회원 일괄 등록 A1·P5
BEGIN;
SET LOCAL search_path = central_account, pg_catalog;
SET LOCAL TIME ZONE 'UTC';

DO $$
DECLARE
  opened timestamptz := '2024-02-29 01:00:00+09';
  cutoff timestamptz := '2025-02-28 01:00:00+09';
BEGIN
  IF migration_deadline(opened,1) IS DISTINCT FROM cutoff
     OR migration_link_allowed(NULL,NULL,cutoff)
     OR migration_link_allowed(opened,NULL,cutoff)
     OR NOT migration_link_allowed(NULL,1,cutoff)
     OR NOT migration_link_allowed(opened,1,cutoff - interval '1 microsecond')
     OR migration_link_allowed(opened,1,cutoff)
     OR NOT migration_link_allowed(opened,3,cutoff)
     OR migration_link_allowed(opened,3,'2027-02-28 01:00:00+09')
  THEN RAISE EXCEPTION 'expected per-member calendar-year boundaries in Korea'; END IF;
END $$;

INSERT INTO tenant_followup(tenant_id,applied_no,latest_no,is_ready_confirmed,service_opened_at)
VALUES ('014',1,1,true,now()-interval '2 years');
INSERT INTO migration_agency(tenant_id,legacy_org_id,retention_until)
VALUES ('014','ORG',now()+interval '1 year');
INSERT INTO migration_scope(tenant_id,migration_id,legacy_org_id) VALUES ('014','original','ORG');
INSERT INTO migration_check(check_id,tenant_id,legacy_org_id,service_name,closure_ref,status,snapshot_version)
VALUES ('c','014','ORG','service','ref','DONE','initial');
INSERT INTO migration_source(source_id,tenant_id,source_system_id,legacy_member_key,phone_cipher,name_cipher)
VALUES ('s','014','SYS',repeat('a',64),decode('01'||repeat('aa',48),'hex'),decode('01'||repeat('bb',48),'hex'));
INSERT INTO migration_match(check_id,source_id,tenant_id,phone_key,phone_key_version,identity_key,identity_key_version,result,input_hash)
VALUES ('c','s','014',repeat('b',64),1,repeat('c',64),1,'CLEAR',repeat('d',64));
INSERT INTO migration_request(request_id,tenant_id,migration_id,check_id,source_id,input_hash,first_result,status)
VALUES ('r','014','original','c','s',repeat('d',64),'WAITING','WAITING');
INSERT INTO migration_receipt(request_id,tenant_id,migration_id,source_id,check_id,member_ref_hash,first_result)
VALUES ('r','014','original','s','c',repeat('e',64),'WAITING');

-- 같은 검사 판의 다른 원천과 그 대조값은 유지한다.
INSERT INTO migration_source(source_id,tenant_id,source_system_id,legacy_member_key)
VALUES ('other','014','SYS',repeat('f',64));
INSERT INTO migration_match(check_id,source_id,tenant_id,phone_key,phone_key_version,result,input_hash)
VALUES ('c','other','014',repeat('b',64),1,'CLEAR',repeat('f',64));
UPDATE migration_source SET legacy_member_cipher=decode('01'||repeat('cc',48),'hex') WHERE source_id='s';

-- P5. 개시 2년 뒤 처음 기간을 받는다. 가입은 개시 6개월 뒤, 1년 만료 전이었다.
SAVEPOINT late_retention;
INSERT INTO migration_source(source_id,tenant_id,source_system_id,legacy_member_key,phone_cipher,name_cipher)
VALUES ('late','014','SYS',repeat('1',64),decode('01'||repeat('aa',48),'hex'),decode('01'||repeat('bb',48),'hex'));
INSERT INTO migration_match(check_id,source_id,tenant_id,phone_key,phone_key_version,identity_key,identity_key_version,result,input_hash)
VALUES ('c','late','014',repeat('2',64),1,repeat('3',64),1,'CLEAR',repeat('4',64));
INSERT INTO migration_request(request_id,tenant_id,migration_id,check_id,source_id,input_hash,first_result,status,created_at)
VALUES ('late','014','original','c','late',repeat('4',64),'WAITING','WAITING',now()-interval '2 years');
INSERT INTO account(account_id,role_code,status,login_id,password_hash,joined_at)
VALUES ('early','CITIZEN','ACTIVE','early01','$argon2id$v=19$fixture',now()-interval '18 months');
INSERT INTO citizen_profile(account_id,role_code,phone_key,phone_key_version,phone_cipher,
  verified_at,identity_key,identity_key_version,identity_key_source)
VALUES ('early','CITIZEN',repeat('2',64),1,decode('01'||repeat('aa',48),'hex'),
  now()-interval '18 months',repeat('3',64),1,'PHONE_NAME');
UPDATE migration_source SET retention_years=1,retention_final_id='final1',retention_previous_id='original',
  retention_source_version='v1' WHERE source_id='late';
DO $$
BEGIN
  BEGIN
    UPDATE migration_request SET status='REGISTERED',final_result='LINKED',account_id='early',
      first_login_event_id=gen_random_uuid(),first_login_completed_at=(SELECT joined_at FROM account WHERE account_id='early')
      WHERE request_id='late';
    RAISE EXCEPTION 'accepted expired waiting link using past signup time';
  EXCEPTION WHEN check_violation THEN
    IF SQLERRM <> 'first login time mismatch' THEN RAISE; END IF;
  END;
  BEGIN
    UPDATE migration_request SET status='REGISTERED',final_result='LINKED',account_id='early',
      first_login_event_id=gen_random_uuid(),first_login_completed_at=clock_timestamp() WHERE request_id='late';
    RAISE EXCEPTION 'accepted expired waiting link using current time';
  EXCEPTION WHEN check_violation THEN
    IF SQLERRM <> 'ineligible migration completion' THEN RAISE; END IF;
  END;
  IF NOT EXISTS (SELECT FROM migration_request WHERE request_id='late' AND status='WAITING'
      AND first_login_event_id IS NULL AND first_login_completed_at IS NULL AND account_id IS NULL)
  THEN RAISE EXCEPTION 'failed link left completion evidence'; END IF;
END $$;
ROLLBACK TO SAVEPOINT late_retention;
RELEASE SAVEPOINT late_retention;

DO $$
DECLARE linked_at timestamptz;
BEGIN
  BEGIN
    UPDATE migration_source SET retention_years=1 WHERE source_id='s';
    RAISE EXCEPTION 'accepted partial retention';
  EXCEPTION WHEN check_violation THEN NULL; END;
  BEGIN
    UPDATE migration_request SET created_at=now()+interval '1 day' WHERE request_id='r';
    RAISE EXCEPTION 'changed first acceptance time';
  EXCEPTION WHEN check_violation THEN NULL; END;
  UPDATE migration_source SET retention_years=3,retention_final_id='final1',retention_previous_id='original',
    retention_source_version='v1' WHERE source_id='s';
  UPDATE migration_source SET retention_years=3,retention_final_id='final1',retention_previous_id='original',
    retention_source_version='v1' WHERE source_id='s';
  BEGIN
    UPDATE migration_request SET status='CLOSED',close_reason='RETENTION_EXPIRED',
      close_type='REQUEST_CLOSED',closed_at=now() WHERE request_id='r';
    RAISE EXCEPTION 'closed a three-year member after two years';
  EXCEPTION WHEN check_violation THEN NULL; END;
  BEGIN
    UPDATE migration_source SET retention_years=1 WHERE source_id='s';
    RAISE EXCEPTION 'accepted conflicting years in same revision';
  EXCEPTION WHEN check_violation THEN NULL; END;
  BEGIN
    UPDATE migration_source SET retention_final_id='final3',retention_previous_id='final2',
      retention_source_version='v3' WHERE source_id='s';
    RAISE EXCEPTION 'accepted missing predecessor';
  EXCEPTION WHEN check_violation THEN NULL; END;

  -- 과거 가입 시각과 기간을 뒤늦게 수신한 실제 연결 시각은 다르다. 시험 뒤 원천을 복원한다.
  BEGIN
    INSERT INTO account(account_id,role_code,status,login_id,password_hash,joined_at)
      VALUES ('active','CITIZEN','ACTIVE','active01','$argon2id$v=19$fixture',now()-interval '1 hour');
    INSERT INTO citizen_profile(account_id,role_code,phone_key,phone_key_version,phone_cipher,
      verified_at,identity_key,identity_key_version,identity_key_source)
      VALUES ('active','CITIZEN',repeat('b',64),1,decode('01'||repeat('aa',48),'hex'),
        now()-interval '1 hour',repeat('c',64),1,'PHONE_NAME');
    BEGIN
      UPDATE migration_request SET status='HELD',hold_reason='SOURCE_UNAVAILABLE',held_at=now()-interval '1 hour'
        WHERE request_id='r';
      UPDATE migration_request SET status='REGISTERED',final_result='LINKED',account_id='active',
        first_login_event_id=gen_random_uuid(),first_login_completed_at=now(),hold_reason=NULL,held_at=NULL
        WHERE request_id='r';
      RAISE EXCEPTION 'accepted late time for signup retry';
    EXCEPTION WHEN check_violation THEN
      IF SQLERRM <> 'first login time mismatch' THEN RAISE; END IF;
    END;
    BEGIN
      UPDATE migration_request SET status='HELD',hold_reason='SOURCE_UNAVAILABLE',held_at=now()-interval '1 hour'
        WHERE request_id='r';
      UPDATE migration_request SET status='REGISTERED',final_result='LINKED',account_id='active',
        first_login_event_id=gen_random_uuid(),first_login_completed_at=now()-interval '1 hour',hold_reason=NULL,held_at=NULL
        WHERE request_id='r';
      IF NOT EXISTS (SELECT FROM migration_request WHERE request_id='r' AND first_login_completed_at=now()-interval '1 hour')
      THEN RAISE EXCEPTION 'signup retry lost its original time'; END IF;
      RAISE SQLSTATE 'Z0012';
    EXCEPTION WHEN SQLSTATE 'Z0012' THEN NULL; END;
    -- 같은 거래 안에서도 기간을 반영하기 전 시각으로 소급할 수 없다.
    BEGIN
      UPDATE migration_request SET status='REGISTERED',final_result='LINKED',account_id='active',
        first_login_event_id=gen_random_uuid(),first_login_completed_at=transaction_timestamp() WHERE request_id='r';
      RAISE EXCEPTION 'accepted time preceding the retention update';
    EXCEPTION WHEN check_violation THEN
      IF SQLERRM <> 'ineligible migration completion' THEN RAISE; END IF;
    END;
    -- 기간을 미리 받은 뒤 가입과 동시에 연결하면 두 시각이 같아도 된다.
    BEGIN
      linked_at := clock_timestamp();
      UPDATE account SET joined_at=linked_at WHERE account_id='active';
      UPDATE migration_request SET status='REGISTERED',final_result='LINKED',account_id='active',
        first_login_event_id=gen_random_uuid(),first_login_completed_at=linked_at WHERE request_id='r';
      IF NOT FOUND THEN RAISE EXCEPTION 'missing link at signup'; END IF;
      RAISE SQLSTATE 'Z0013';
    EXCEPTION WHEN SQLSTATE 'Z0013' THEN NULL; END;
    linked_at := clock_timestamp();
    UPDATE migration_request SET status='REGISTERED',final_result='LINKED',account_id='active',
      first_login_event_id=gen_random_uuid(),first_login_completed_at=linked_at WHERE request_id='r';
    IF NOT EXISTS (SELECT FROM migration_request WHERE request_id='r' AND first_login_completed_at=linked_at)
    THEN RAISE EXCEPTION 'late connection lost its decision time'; END IF;
    RAISE SQLSTATE 'Z0011';
  EXCEPTION WHEN SQLSTATE 'Z0011' THEN NULL; END;

  -- 최신 정정판에서 1년으로 단축했다. 최초 개시 뒤 이미 2년이므로 즉시 닫는다.
  UPDATE migration_source SET retention_years=1,retention_final_id='final2',retention_previous_id='final1',
    retention_source_version='v2' WHERE source_id='s';
  BEGIN
    UPDATE migration_source SET retention_years=3,retention_final_id='final1',retention_previous_id='original',
      retention_source_version='v1' WHERE source_id='s';
    RAISE EXCEPTION 'accepted stale final';
  EXCEPTION WHEN check_violation THEN NULL; END;
  -- 운영이 끝났으나 안내 명단은 검증되지 않았다. 철회와 달리 만료는 진행한다.
  UPDATE tenant_followup SET ended_at=now()-interval '1 day' WHERE tenant_id='014';
  BEGIN
    UPDATE migration_request SET status='CLOSED',close_reason='POST_OPEN_REVOKED',
      close_type='REQUEST_CLOSED',closed_at=now() WHERE request_id='r';
    RAISE EXCEPTION 'accepted revocation after termination';
  EXCEPTION WHEN check_violation THEN
    IF SQLERRM <> 'expected opened tenant' THEN RAISE; END IF;
  END;
  UPDATE migration_request SET status='CLOSED',close_reason='RETENTION_EXPIRED',
    close_type='REQUEST_CLOSED',closed_at=now() WHERE request_id='r';
  UPDATE migration_receipt SET close_reason='RETENTION_EXPIRED',close_type='REQUEST_CLOSED',closed_at=now()
    WHERE request_id='r';
  BEGIN
    UPDATE migration_receipt SET closed_at=now()+interval '1 day' WHERE request_id='r';
    RAISE EXCEPTION 'changed first closure time';
  EXCEPTION WHEN check_violation THEN NULL; END;
  BEGIN
    UPDATE migration_request SET close_type='LINK_CLOSED' WHERE request_id='r';
    RAISE EXCEPTION 'changed first closure type';
  EXCEPTION WHEN check_violation THEN NULL; END;
  IF NOT EXISTS (SELECT FROM migration_request r JOIN migration_receipt h USING(tenant_id,request_id,source_id)
                 JOIN migration_source m USING(tenant_id,source_id)
                 WHERE r.request_id='r' AND m.is_closed AND m.phone_cipher IS NULL AND m.name_cipher IS NULL
                   AND r.close_reason='RETENTION_EXPIRED' AND h.close_reason=r.close_reason
                   AND r.closed_at=now() AND h.closed_at=r.closed_at
                   AND r.close_type='REQUEST_CLOSED' AND h.close_type=r.close_type)
  THEN RAISE EXCEPTION 'missing expiry proof or retained contact'; END IF;
END $$;
DO $$
BEGIN
  IF NOT EXISTS (SELECT FROM migration_check WHERE tenant_id='014' AND check_id='c'
        AND status='DONE' AND is_replay_purged)
    OR EXISTS (SELECT FROM migration_match WHERE tenant_id='014' AND source_id='s')
    OR NOT EXISTS (SELECT FROM migration_match WHERE tenant_id='014' AND source_id='other')
    OR NOT EXISTS (SELECT FROM migration_request WHERE request_id='r' AND check_id IS NULL
        AND input_hash IS NULL AND created_at=now() AND first_result='WAITING')
    OR EXISTS (SELECT FROM migration_source WHERE source_id='s' AND legacy_member_cipher IS NOT NULL)
  THEN RAISE EXCEPTION 'expected isolated purge and stable waiting time'; END IF;
END $$;
-- 다음 독립 시나리오를 위해 운영 중인 시험 지역으로 되돌린다.
UPDATE tenant_followup SET ended_at=NULL WHERE tenant_id='014';
-- 계정 없이 개시 뒤 철회한 회원은 별도의 접수 증빙이 없어도 대조값을 파기한다.
UPDATE migration_source SET phone_cipher=decode('01'||repeat('aa',48),'hex') WHERE source_id='other';
INSERT INTO migration_request(request_id,tenant_id,migration_id,check_id,source_id,input_hash,
  first_result,first_reason,status,hold_reason,held_at)
VALUES ('pass','014','original','c','other',repeat('f',64),'HELD','PASS_REQUIRED','HELD','PASS_REQUIRED',now());
UPDATE migration_request SET status='CLOSED',close_reason='POST_OPEN_REVOKED',hold_reason=NULL,held_at=NULL,
  close_type='REQUEST_CLOSED',closed_at=now() WHERE request_id='pass';
DO $$
BEGIN
  IF EXISTS (SELECT FROM migration_match WHERE tenant_id='014' AND source_id='other')
    OR NOT EXISTS (SELECT FROM migration_request WHERE request_id='pass' AND check_id IS NULL
      AND input_hash IS NULL AND close_type='REQUEST_CLOSED' AND closed_at=now())
  THEN RAISE EXCEPTION 'PASS hold comparison data remains after revocation'; END IF;
END $$;
SET CONSTRAINTS ALL IMMEDIATE;
ROLLBACK;
