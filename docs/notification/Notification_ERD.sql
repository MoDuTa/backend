-- Notification / df53bff + 연동 합의 / PostgreSQL
-- 빈 전용 스키마에서 1회 실행. Flyway 적용 시 자체 트랜잭션 사용.
CREATE SCHEMA IF NOT EXISTS central_notification;
SET search_path = central_notification, pg_catalog;

CREATE FUNCTION stamp_update() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  NEW.updated_at := clock_timestamp();
  RETURN NEW;
END;
$$;

CREATE TABLE app_preference (
  account_id varchar(40) NOT NULL,
  device_id text NOT NULL,
  choice varchar(32) NOT NULL,
  os_permission varchar(32) NOT NULL,
  revision bigint NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_app_preference PRIMARY KEY (account_id,device_id),
  CONSTRAINT ck_app_preference_choice CHECK (choice IN ('UNSET', 'ON', 'OFF')),
  CONSTRAINT ck_app_preference_os_permission CHECK (os_permission IN ('UNKNOWN', 'GRANTED', 'DENIED')),
  CONSTRAINT ck_app_preference_revision_range CHECK (revision BETWEEN 0 AND 9007199254740991)
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON app_preference FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE app_preference IS '앱의 기기별 선택 · F-NTF-01, F-NTF-03, F-NTF-04 · D-NTF-03 · D-NTF-04 · D-NTF-08';
COMMENT ON COLUMN app_preference.account_id IS 'Account 수신 계정';
COMMENT ON COLUMN app_preference.device_id IS '앱 설치 식별값';
COMMENT ON COLUMN app_preference.choice IS '앱 수신 선택';
COMMENT ON COLUMN app_preference.os_permission IS '최근 OS 권한';
COMMENT ON COLUMN app_preference.revision IS '기기 변경 순서 제안';
COMMENT ON COLUMN app_preference.created_at IS '생성 시각';
COMMENT ON COLUMN app_preference.updated_at IS '최종 변경 시각';

CREATE TABLE push_registration (
  device_id text NOT NULL,
  account_id varchar(40) NOT NULL,
  session_id varchar(40) NOT NULL,
  absolute_expires_at timestamptz NOT NULL,
  token_key varchar(64) NOT NULL,
  token_cipher bytea NOT NULL,
  revision bigint NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_push_registration PRIMARY KEY (device_id),
  CONSTRAINT ck_push_registration_revision_range CHECK (revision BETWEEN 0 AND 9007199254740991),
  CONSTRAINT uq_push_registration_choice UNIQUE (account_id,device_id),
  CONSTRAINT uq_push_registration_token UNIQUE (token_key)
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON push_registration FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE push_registration IS '유효 연결 · F-NTF-01, F-NTF-03, F-NTF-04 · D-NTF-03 · D-NTF-04 · D-NTF-08 · D-NTF-35 · D-NTF-42';
COMMENT ON COLUMN push_registration.device_id IS '현재 기기';
COMMENT ON COLUMN push_registration.account_id IS '현재 계정';
COMMENT ON COLUMN push_registration.session_id IS 'Gateway 검증 세션';
COMMENT ON COLUMN push_registration.absolute_expires_at IS '세션 절대 만료';
COMMENT ON COLUMN push_registration.token_key IS '토큰 중복 검색값';
COMMENT ON COLUMN push_registration.token_cipher IS '발송 토큰 암호문';
COMMENT ON COLUMN push_registration.revision IS '늦은 갱신 비교값';
COMMENT ON COLUMN push_registration.created_at IS '생성 시각';
COMMENT ON COLUMN push_registration.updated_at IS '최종 변경 시각';
COMMENT ON CONSTRAINT uq_push_registration_choice ON push_registration IS 'D 03 · 구현 제안 · 현재 설정 한 건당 연결 최대 한 건';
COMMENT ON CONSTRAINT uq_push_registration_token ON push_registration IS 'D 08 · 구현 제안 · 한 토큰의 동시 연결 방지';

CREATE TABLE session_block (
  account_id varchar(40) NOT NULL,
  session_id varchar(40) NOT NULL,
  ended_at timestamptz NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_session_block PRIMARY KEY (account_id,session_id)
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON session_block FOR EACH ROW EXECUTE FUNCTION stamp_update();

CREATE TABLE account_block (
  account_id varchar(40) NOT NULL,
  withdrawn_at timestamptz NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_account_block PRIMARY KEY (account_id)
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON account_block FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE account_block IS '탈퇴 확정 계정의 지연 등록 방지 · F-NTF-03, F-NTF-04 · R-NTF-04';
COMMENT ON COLUMN account_block.account_id IS 'EV-ACC-04 탈퇴 확정 계정';
COMMENT ON COLUMN account_block.withdrawn_at IS '탈퇴 확정 시각';
COMMENT ON COLUMN account_block.created_at IS '생성 시각';
COMMENT ON COLUMN account_block.updated_at IS '최종 변경 시각';
COMMENT ON TABLE session_block IS '종료 세션의 지연 등록 방지 제안 · F-NTF-03, F-NTF-04 · D-NTF-04 · D-NTF-35 · D-NTF-42';
COMMENT ON COLUMN session_block.account_id IS 'Account 계정';
COMMENT ON COLUMN session_block.session_id IS 'EV-ACC-02 종료 세션';
COMMENT ON COLUMN session_block.ended_at IS '종료 확인';
COMMENT ON COLUMN session_block.created_at IS '생성 시각';
COMMENT ON COLUMN session_block.updated_at IS '최종 변경 시각';

CREATE TABLE web_preference (
  account_id varchar(40) NOT NULL,
  is_popup_enabled boolean NOT NULL DEFAULT true,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_web_preference PRIMARY KEY (account_id)
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON web_preference FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE web_preference IS '웹 팝업 설정 · F-NTF-01, F-NTF-02, F-NTF-03 · D-NTF-03 · D-NTF-05 · D-NTF-06 · D-NTF-37';
COMMENT ON COLUMN web_preference.account_id IS 'Account 관리자';
COMMENT ON COLUMN web_preference.is_popup_enabled IS '팝업 켜짐, 행 부재 시에도 켜짐';
COMMENT ON COLUMN web_preference.created_at IS '생성 시각';
COMMENT ON COLUMN web_preference.updated_at IS '최종 변경 시각';

CREATE TABLE web_connection (
  connection_id varchar(40) NOT NULL,
  account_id varchar(40) NOT NULL,
  session_id varchar(40) NOT NULL,
  role_code varchar(32) NOT NULL,
  tenant_id varchar(3),
  login_state_version bigint,
  last_seen_at timestamptz NOT NULL,
  expires_at timestamptz NOT NULL,
  closed_at timestamptz,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_web_connection PRIMARY KEY (connection_id),
  CONSTRAINT ck_web_connection_role CHECK (role_code IN ('CENTRAL_MASTER','CENTRAL_GENERAL','TENANT_MASTER','TENANT_GENERAL','BILLING_OPERATOR')),
  CONSTRAINT ck_web_connection_scope CHECK ((role_code IN ('TENANT_MASTER','TENANT_GENERAL'))=(tenant_id IS NOT NULL) AND (tenant_id IS NULL OR (tenant_id ~ '^[0-9]{3}$' AND tenant_id<>'000'))),
  CONSTRAINT ck_web_connection_version CHECK ((role_code='BILLING_OPERATOR')=(login_state_version IS NOT NULL) AND login_state_version BETWEEN 0 AND 9007199254740991),
  CONSTRAINT ck_web_connection_time CHECK (last_seen_at<expires_at AND (closed_at IS NULL OR closed_at>=last_seen_at))
);
COMMENT ON TABLE web_connection IS '관리자 웹 팝업 접속 · F-NTF-03 · D-NTF-49';
COMMENT ON COLUMN web_connection.connection_id IS '접속마다 새로 발급한 번호';
COMMENT ON COLUMN web_connection.account_id IS 'Gateway가 확인한 관리자 계정';
COMMENT ON COLUMN web_connection.session_id IS '등록 세션';
COMMENT ON COLUMN web_connection.role_code IS '접속 당시 역할';
COMMENT ON COLUMN web_connection.tenant_id IS '지자체 관리자 소속. 중앙·청구 담당자는 없음';
COMMENT ON COLUMN web_connection.login_state_version IS '청구 운영 담당자의 로그인 당시 계정 상태 버전';
COMMENT ON COLUMN web_connection.last_seen_at IS '접속 등록 또는 마지막 유효 조회 시각';
COMMENT ON COLUMN web_connection.expires_at IS '무응답 종료 기준. 이 시각부터 만료';
COMMENT ON COLUMN web_connection.closed_at IS '접속 종료 시각';
COMMENT ON COLUMN web_connection.created_at IS '생성 시각';
COMMENT ON COLUMN web_connection.updated_at IS '최종 변경 시각';
CREATE INDEX ix_web_connection_active ON web_connection (account_id,expires_at) WHERE closed_at IS NULL;
COMMENT ON INDEX ix_web_connection_active IS 'D-NTF-49 · 최초 저장 당시 열린 접속';
CREATE TRIGGER trg_stamp BEFORE UPDATE ON web_connection FOR EACH ROW EXECUTE FUNCTION stamp_update();
CREATE FUNCTION guard_connection() RETURNS trigger LANGUAGE plpgsql SET search_path=central_notification,pg_catalog AS $$
BEGIN
  IF (NEW.connection_id,NEW.account_id,NEW.session_id,NEW.role_code,NEW.tenant_id,NEW.login_state_version)
       IS DISTINCT FROM (OLD.connection_id,OLD.account_id,OLD.session_id,OLD.role_code,OLD.tenant_id,OLD.login_state_version)
     OR OLD.closed_at IS NOT NULL OR NEW.last_seen_at<OLD.last_seen_at
     OR (NEW.closed_at IS NULL AND (OLD.expires_at<=clock_timestamp() OR NEW.last_seen_at>=OLD.expires_at))
  THEN RAISE EXCEPTION 'closed or changed connection' USING ERRCODE='23514'; END IF;
  RETURN NEW;
END;
$$;
CREATE TRIGGER trg_connection BEFORE UPDATE ON web_connection FOR EACH ROW EXECUTE FUNCTION guard_connection();

CREATE TABLE billing_operator (
  account_id varchar(40) NOT NULL,
  status varchar(32) NOT NULL,
  state_version bigint NOT NULL,
  checked_at timestamptz NOT NULL,
  is_conflicted boolean NOT NULL DEFAULT false,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_billing_operator PRIMARY KEY (account_id),
  CONSTRAINT ck_billing_operator_status CHECK (status IN ('ACTIVE', 'STOPPED')),
  CONSTRAINT ck_billing_operator_state_version_range CHECK (state_version BETWEEN 0 AND 9007199254740991)
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON billing_operator FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE billing_operator IS '청구 담당자 사용 여부 · F-NTF-01, F-NTF-02, F-NTF-03 · D-NTF-43 · D-NTF-46';
COMMENT ON COLUMN billing_operator.account_id IS 'Account 전용 계정';
COMMENT ON COLUMN billing_operator.status IS '사용 상태';
COMMENT ON COLUMN billing_operator.state_version IS '최신 계정 버전';
COMMENT ON COLUMN billing_operator.checked_at IS '대조 시각';
COMMENT ON COLUMN billing_operator.is_conflicted IS '동일 상태 버전의 값이 다르면 대조까지 팝업 차단';
COMMENT ON COLUMN billing_operator.created_at IS '생성 시각';
COMMENT ON COLUMN billing_operator.updated_at IS '최종 변경 시각';

CREATE TABLE field_assignment (
  tenant_id varchar(3) NOT NULL,
  task_id varchar(40) NOT NULL,
  driver_id varchar(40) NOT NULL,
  assignment_no bigint NOT NULL,
  action varchar(32) NOT NULL,
  assigned_at timestamptz NOT NULL,
  processed_at timestamptz,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_field_assignment PRIMARY KEY (tenant_id,task_id,driver_id),
  CONSTRAINT ck_field_assignment_tenant_id CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000'),
  CONSTRAINT ck_field_assignment_assignment_no_range CHECK (assignment_no BETWEEN 0 AND 9007199254740991),
  CONSTRAINT ck_field_assignment_action CHECK (action IN ('ASSIGN', 'RELEASE', 'QUANTITY', 'DESTINATION'))
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON field_assignment FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE field_assignment IS '현장 작업·기사별 순서 · F-NTF-02, F-NTF-03 · D-NTF-38 · D-NTF-43';
COMMENT ON COLUMN field_assignment.tenant_id IS '관할 지역';
COMMENT ON COLUMN field_assignment.task_id IS 'FieldOps 작업';
COMMENT ON COLUMN field_assignment.driver_id IS '기사 계정';
COMMENT ON COLUMN field_assignment.assignment_no IS '기사별 최신 배정 순서';
COMMENT ON COLUMN field_assignment.action IS '업무 변경';
COMMENT ON COLUMN field_assignment.assigned_at IS '배정 저장 시각';
COMMENT ON COLUMN field_assignment.processed_at IS '해제 등 처리 시각';
COMMENT ON COLUMN field_assignment.created_at IS '생성 시각';
COMMENT ON COLUMN field_assignment.updated_at IS '최종 변경 시각';

CREATE TABLE billing_assignment (
  task_id varchar(40) NOT NULL,
  tenant_id varchar(3),
  assignment_no bigint NOT NULL,
  operator_id varchar(40),
  assigned_state_version bigint,
  assigned_at timestamptz NOT NULL,
  is_pending boolean NOT NULL DEFAULT false,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_billing_assignment PRIMARY KEY (task_id),
  CONSTRAINT ck_billing_assignment_tenant_id CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000'),
  CONSTRAINT ck_billing_assignment_assignment_no_range CHECK (assignment_no BETWEEN 0 AND 9007199254740991),
  CONSTRAINT ck_billing_assignment_assigned_state_version_range CHECK (assigned_state_version BETWEEN 0 AND 9007199254740991),
  CONSTRAINT ck_billing_assignment_assigned CHECK ((operator_id IS NULL)=(assigned_state_version IS NULL)),
  CONSTRAINT ck_billing_assignment_pending CHECK (NOT is_pending OR (operator_id IS NULL AND assigned_state_version IS NULL))
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON billing_assignment FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE billing_assignment IS '청구 업무별 최신 배정 · F-NTF-02, F-NTF-03 · D-NTF-43 · D-NTF-46';
COMMENT ON COLUMN billing_assignment.task_id IS 'Billing 수동 확인 업무';
COMMENT ON COLUMN billing_assignment.tenant_id IS '해당 지역';
COMMENT ON COLUMN billing_assignment.assignment_no IS '최신 업무 변경 순서';
COMMENT ON COLUMN billing_assignment.operator_id IS '지정 계정, 해제 시 없음';
COMMENT ON COLUMN billing_assignment.assigned_state_version IS '배정 당시 계정 상태 버전';
COMMENT ON COLUMN billing_assignment.assigned_at IS '변경 시각';
COMMENT ON COLUMN billing_assignment.is_pending IS '필수 정보가 부족한 신규 배정';
COMMENT ON COLUMN billing_assignment.created_at IS '생성 시각';
COMMENT ON COLUMN billing_assignment.updated_at IS '최종 변경 시각';

CREATE TABLE notice (
  notice_id varchar(40) NOT NULL,
  tenant_id varchar(3),
  notice_type varchar(32) NOT NULL,
  title text NOT NULL,
  body text NOT NULL,
  audience jsonb NOT NULL,
  posted_at timestamptz NOT NULL,
  posted_by varchar(40),
  status varchar(32) NOT NULL,
  removed_at timestamptz,
  removed_by varchar(40),
  reservation_id varchar(40),
  version_id varchar(40),
  change_no bigint,
  effective_at timestamptz,
  document_ref text,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_notice PRIMARY KEY (notice_id),
  CONSTRAINT ck_notice_tenant_id CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000'),
  CONSTRAINT ck_notice_notice_type CHECK (notice_type IN ('GENERAL', 'IMPORTANT', 'TERMS', 'POLICY')),
  CONSTRAINT ck_notice_status CHECK (status IN ('POSTED', 'REMOVED')),
  CONSTRAINT ck_notice_change_no_range CHECK (change_no BETWEEN 0 AND 9007199254740991),
  CONSTRAINT ck_notice_end CHECK ((status='REMOVED')=(removed_at IS NOT NULL) AND removed_at>=posted_at),
  CONSTRAINT ck_notice_policy CHECK ((notice_type IN ('TERMS','POLICY'))=(reservation_id IS NOT NULL) AND (reservation_id IS NULL OR (version_id IS NOT NULL AND change_no IS NOT NULL AND effective_at IS NOT NULL AND document_ref IS NOT NULL)))
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON notice FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE notice IS '게시된 원문 한 건 · F-NTF-02, F-NTF-03, F-NTF-05, F-NTF-06 · D-NTF-18 · D-NTF-19 · D-NTF-20 · D-NTF-21 · D-NTF-41';
COMMENT ON COLUMN notice.notice_id IS '게시글 번호';
COMMENT ON COLUMN notice.tenant_id IS '지역 범위';
COMMENT ON COLUMN notice.notice_type IS '글 분류';
COMMENT ON COLUMN notice.title IS '제목';
COMMENT ON COLUMN notice.body IS '공지 본문';
COMMENT ON COLUMN notice.audience IS '게시 당시 범위·중요 공지 발송 기한';
COMMENT ON COLUMN notice.posted_at IS '실제 게시';
COMMENT ON COLUMN notice.posted_by IS '수동 게시 운영자';
COMMENT ON COLUMN notice.status IS '게시 상태';
COMMENT ON COLUMN notice.removed_at IS '게시 종료';
COMMENT ON COLUMN notice.removed_by IS '직접 내린 운영자';
COMMENT ON COLUMN notice.reservation_id IS 'Policy 예약 번호';
COMMENT ON COLUMN notice.version_id IS 'Policy 원문 버전';
COMMENT ON COLUMN notice.change_no IS 'Policy 예약 변경 순서';
COMMENT ON COLUMN notice.effective_at IS '정책 시행 시각';
COMMENT ON COLUMN notice.document_ref IS '원문 참조';
COMMENT ON COLUMN notice.created_at IS '생성 시각';
COMMENT ON COLUMN notice.updated_at IS '최종 변경 시각';

CREATE TABLE policy_receipt (
  reservation_id varchar(40) NOT NULL,
  version_id varchar(40) NOT NULL,
  change_no bigint NOT NULL,
  action varchar(32) NOT NULL,
  tenant_id varchar(3),
  notice_id varchar(40),
  result varchar(32) NOT NULL,
  processed_at timestamptz,
  replied_at timestamptz,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_policy_receipt PRIMARY KEY (reservation_id,version_id,change_no,action),
  CONSTRAINT ck_policy_receipt_change_no_range CHECK (change_no BETWEEN 1 AND 9007199254740991),
  CONSTRAINT ck_policy_receipt_action CHECK (action IN ('PUBLISH', 'REPLACE', 'REMOVE')),
  CONSTRAINT ck_policy_receipt_tenant_id CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000'),
  CONSTRAINT ck_policy_receipt_result CHECK (result IN ('PENDING', 'DONE', 'IGNORED')),
  CONSTRAINT ck_policy_receipt_processed CHECK ((result='PENDING')=(processed_at IS NULL) AND (replied_at IS NULL OR (processed_at IS NOT NULL AND replied_at>=processed_at))),
  CONSTRAINT uq_policy_receipt_step UNIQUE (reservation_id,change_no)
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON policy_receipt FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE policy_receipt IS '예약별 요청 처리 이력 · F-NTF-06 · D-NTF-21 · D-NTF-41';
COMMENT ON COLUMN policy_receipt.processed_at IS 'EV-NTF-01 최초 처리 시각. 결과 재회신 시 유지';
COMMENT ON COLUMN policy_receipt.reservation_id IS 'Policy 대상 예약';
COMMENT ON COLUMN policy_receipt.version_id IS '요청 원문 버전';
COMMENT ON COLUMN policy_receipt.change_no IS '예약 안의 변경 순서';
COMMENT ON COLUMN policy_receipt.action IS '작업';
COMMENT ON COLUMN policy_receipt.tenant_id IS '지역 정책';
COMMENT ON COLUMN policy_receipt.notice_id IS '기존 글이 없으면 비움';
COMMENT ON COLUMN policy_receipt.result IS '발행 결과';
COMMENT ON COLUMN policy_receipt.replied_at IS '비동기 회신 시각';
COMMENT ON COLUMN policy_receipt.created_at IS '생성 시각';
COMMENT ON COLUMN policy_receipt.updated_at IS '최종 변경 시각';
COMMENT ON CONSTRAINT uq_policy_receipt_step ON policy_receipt IS 'D 21·41 · F-NTF-06 · 예약의 각 순서에 한 버전·한 작업만 허용(제안)';

CREATE TABLE audience_source (
  notice_id varchar(40) NOT NULL,
  source_service varchar(64) NOT NULL,
  scope_key text NOT NULL,
  tenant_id varchar(3),
  batch_total integer,
  received_at timestamptz,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_audience_source PRIMARY KEY (notice_id,source_service,scope_key),
  CONSTRAINT ck_audience_source_source_service CHECK (source_service ~ '^[A-Z][A-Z0-9_]*$'),
  CONSTRAINT ck_audience_source_tenant_id CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000'),
  CONSTRAINT ck_audience_source_batch_total_range CHECK (batch_total >= 0)
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON audience_source FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE audience_source IS '제공처별 예상 묶음 · F-NTF-03, F-NTF-05 · D-NTF-18 · D-NTF-41';
COMMENT ON COLUMN audience_source.notice_id IS '대상 글';
COMMENT ON COLUMN audience_source.source_service IS '대상 제공 서비스';
COMMENT ON COLUMN audience_source.scope_key IS '요청한 제공 범위 키';
COMMENT ON COLUMN audience_source.tenant_id IS '원본 지역';
COMMENT ON COLUMN audience_source.batch_total IS '전체 묶음 수, 미수신은 NULL, 대상 없음은 0';
COMMENT ON COLUMN audience_source.received_at IS '전체 수 또는 0명 회신';
COMMENT ON COLUMN audience_source.created_at IS '생성 시각';
COMMENT ON COLUMN audience_source.updated_at IS '최종 변경 시각';

CREATE TABLE audience_batch (
  notice_id varchar(40) NOT NULL,
  source_service varchar(64) NOT NULL,
  scope_key text NOT NULL,
  tenant_id varchar(3),
  batch_no integer NOT NULL,
  payload_hash varchar(64) NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_audience_batch PRIMARY KEY (notice_id,source_service,scope_key,batch_no),
  CONSTRAINT ck_audience_batch_source_service CHECK (source_service ~ '^[A-Z][A-Z0-9_]*$'),
  CONSTRAINT ck_audience_batch_tenant_id CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000'),
  CONSTRAINT ck_audience_batch_batch_no_range CHECK (batch_no >= 0)
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON audience_batch FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE audience_batch IS '수신 묶음 확인 · F-NTF-03, F-NTF-05 · D-NTF-18 · D-NTF-41';
COMMENT ON COLUMN audience_batch.notice_id IS '대상 글';
COMMENT ON COLUMN audience_batch.source_service IS '대상 제공 서비스';
COMMENT ON COLUMN audience_batch.scope_key IS '제공 범위';
COMMENT ON COLUMN audience_batch.tenant_id IS '원본 지역';
COMMENT ON COLUMN audience_batch.batch_no IS '묶음 순번';
COMMENT ON COLUMN audience_batch.payload_hash IS '재전달 비교용';
COMMENT ON COLUMN audience_batch.created_at IS '생성 시각';
COMMENT ON COLUMN audience_batch.updated_at IS '최종 변경 시각';

CREATE TABLE audience_member (
  notice_id varchar(40) NOT NULL,
  account_id varchar(40) NOT NULL,
  tenant_id varchar(3),
  source_service varchar(64) NOT NULL,
  scope_key text NOT NULL,
  batch_no integer NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_audience_member PRIMARY KEY (notice_id,account_id),
  CONSTRAINT ck_audience_member_tenant_id CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000'),
  CONSTRAINT ck_audience_member_source_service CHECK (source_service ~ '^[A-Z][A-Z0-9_]*$'),
  CONSTRAINT ck_audience_member_batch_no_range CHECK (batch_no >= 0)
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON audience_member FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE audience_member IS '실제 영향받은 대상의 합집합 · F-NTF-03, F-NTF-05 · D-NTF-18 · D-NTF-41';
COMMENT ON COLUMN audience_member.notice_id IS '대상 글';
COMMENT ON COLUMN audience_member.account_id IS 'Account 수신자';
COMMENT ON COLUMN audience_member.tenant_id IS '최초 제공 지역';
COMMENT ON COLUMN audience_member.source_service IS '최초 포함 서비스';
COMMENT ON COLUMN audience_member.scope_key IS '최초 제공 범위';
COMMENT ON COLUMN audience_member.batch_no IS '최초 포함 묶음';
COMMENT ON COLUMN audience_member.created_at IS '생성 시각';
COMMENT ON COLUMN audience_member.updated_at IS '최종 변경 시각';

CREATE TABLE send_request (
  request_id varchar(40) NOT NULL,
  source_service varchar(64) NOT NULL,
  kind varchar(64) NOT NULL,
  cause_id text NOT NULL,
  tenant_id varchar(3),
  target_type varchar(32) NOT NULL,
  target_id text NOT NULL,
  assignment_no bigint,
  notice_id varchar(40),
  business_ref text,
  occurred_at timestamptz NOT NULL,
  requested_at timestamptz NOT NULL,
  priority varchar(32) NOT NULL,
  expires_at timestamptz,
  payload jsonb NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_send_request PRIMARY KEY (request_id),
  CONSTRAINT ck_send_request_source_service CHECK (source_service ~ '^[A-Z][A-Z0-9_]*$'),
  CONSTRAINT ck_send_request_kind CHECK (kind ~ '^[A-Z][A-Z0-9_]*$'),
  CONSTRAINT ck_send_request_tenant_id CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000'),
  CONSTRAINT ck_send_request_target_type CHECK (target_type IN ('APP', 'WEB_ROLE', 'WEB_OPERATOR', 'OPS')),
  CONSTRAINT ck_send_request_app_scope CHECK (target_type<>'APP' OR NOT (source_service IN ('RENTAL','REPORT','FIELD_OPS')) OR tenant_id IS NOT NULL),
  CONSTRAINT ck_send_request_assignment_no_range CHECK (assignment_no BETWEEN 0 AND 9007199254740991),
  CONSTRAINT ck_send_request_priority CHECK (priority IN ('URGENT', 'NORMAL', 'BULK')),
  CONSTRAINT ck_send_request_security CHECK (kind<>'ACCOUNT_SECURITY' OR (source_service='ACCOUNT' AND target_type='APP' AND tenant_id IS NULL AND priority='NORMAL' AND expires_at IS NOT NULL AND expires_at=requested_at+interval '24 hours' AND jsonb_typeof(payload)='object' AND payload ? 'action' AND payload-'action'='{}'::jsonb AND coalesce(payload->>'action','') IN ('SOCIAL_LINKED','SOCIAL_UNLINKED','PHONE_CHANGED','PASSWORD_RESET','ACCOUNT_RECOVERED','RECOVERY_CODE_REISSUED','LOGIN_ID_ADDED','PHONE_DETACHED','MIGRATION_LINKED'))),
  CONSTRAINT ck_send_request_bike_ops CHECK (source_service<>'BIKE' OR (target_type='OPS' AND tenant_id IS NOT NULL AND kind IN ('BIK_REPAIR_DELAY','BIK_INVALID_RELEASE','BIK_UNKNOWN_BIKE','BIK_BAD_INTAKE') AND priority='URGENT' AND expires_at IS NOT NULL AND expires_at=requested_at+interval '24 hours')),
  CONSTRAINT ck_send_request_operator CHECK (target_type<>'WEB_OPERATOR' OR (assignment_no IS NOT NULL AND business_ref IS NOT NULL AND btrim(business_ref)<>'' AND source_service='BILLING')),
  CONSTRAINT ck_send_request_target CHECK (btrim(target_id)<>'' AND btrim(cause_id)<>'')
);
COMMENT ON CONSTRAINT ck_send_request_security ON send_request IS 'EV-ACC-11 · 본인 앱에 변경 종류만 전달. 인증·복구 자료 제외. LOGIN_ID_ADDED는 구버전 호환용';
CREATE TRIGGER trg_stamp BEFORE UPDATE ON send_request FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON CONSTRAINT ck_send_request_bike_ops ON send_request IS 'EV-COM-01 · 최초 요청 시각은 Bike validUntil에서 24시간을 뺀 값. 경보 조건 발생·수신 시각과 구분';
COMMENT ON TABLE send_request IS '원인과 수신 범위별 최초 요청 · F-NTF-02, F-NTF-03, F-NTF-05 · D-NTF-01 · D-NTF-02 · D-NTF-18 · D-NTF-29 · D-NTF-31 · D-NTF-36 · D-NTF-39 · D-NTF-40 · D-NTF-43 · D-NTF-44 · D-NTF-45 · D-NTF-46 · D-NTF-47 · D-NTF-48';
COMMENT ON COLUMN send_request.request_id IS '내부 요청 키';
COMMENT ON COLUMN send_request.source_service IS '발신 서비스';
COMMENT ON COLUMN send_request.kind IS '업무 알림 코드, 0.6 목록';
COMMENT ON COLUMN send_request.cause_id IS '원인 키. 발신 값 유지. 지역 APP 유일 키에서 지자체를 별도로 대조';
COMMENT ON COLUMN send_request.tenant_id IS '지역 범위';
COMMENT ON COLUMN send_request.target_type IS '수신 형태';
COMMENT ON COLUMN send_request.target_id IS '계정 번호·역할 코드·운영 채널';
COMMENT ON COLUMN send_request.assignment_no IS '청구 재배정 구분 순번';
COMMENT ON COLUMN send_request.notice_id IS '중요 공지';
COMMENT ON COLUMN send_request.business_ref IS '상세 이동 업무 식별값';
COMMENT ON COLUMN send_request.occurred_at IS '업무 발생';
COMMENT ON COLUMN send_request.requested_at IS '최초 요청, 재전송으로 갱신 금지';
COMMENT ON COLUMN send_request.priority IS '처리 우선순위';
COMMENT ON COLUMN send_request.expires_at IS '저장·발송 기한, 기한 없는 유형만 비움';
COMMENT ON COLUMN send_request.payload IS '최소 표시 변수와 사유. RETURN_DONE은 params.lockReceivedAt(잠금 결과 최초 수신 시각)을 최상위 키 lockReceivedAt에 저장하고 재전송·복구 시 유지. 보안 알림은 변경 종류만 저장. LOGIN_ID_ADDED는 구버전 호환용';
COMMENT ON COLUMN send_request.created_at IS '생성 시각';
COMMENT ON COLUMN send_request.updated_at IS '최종 변경 시각';

CREATE TABLE inbox_item (
  notification_id varchar(40) NOT NULL,
  tenant_id varchar(3),
  request_id varchar(40) NOT NULL,
  title text NOT NULL,
  body text NOT NULL,
  received_at timestamptz NOT NULL,
  corrects_id varchar(40),
  marked_at timestamptz,
  mark_reason text,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_inbox_item PRIMARY KEY (notification_id),
  CONSTRAINT ck_inbox_item_tenant_id CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000'),
  CONSTRAINT uq_inbox_item_once UNIQUE (request_id)
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON inbox_item FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE inbox_item IS '수신 범위가 공유하는 표시 한 건 · F-NTF-02, F-NTF-03, F-NTF-05 · D-NTF-02 · D-NTF-05 · D-NTF-07 · D-NTF-29 · D-NTF-37 · D-NTF-43';
COMMENT ON COLUMN inbox_item.notification_id IS '알림 번호';
COMMENT ON COLUMN inbox_item.tenant_id IS '지역 범위';
COMMENT ON COLUMN inbox_item.request_id IS '원인·대상';
COMMENT ON COLUMN inbox_item.title IS '제목';
COMMENT ON COLUMN inbox_item.body IS '내용';
COMMENT ON COLUMN inbox_item.received_at IS '최초 저장 시각';
COMMENT ON COLUMN inbox_item.corrects_id IS '정정 대상';
COMMENT ON COLUMN inbox_item.marked_at IS '정정·재배정·해제 표시';
COMMENT ON COLUMN inbox_item.mark_reason IS '이력 표시 사유';
COMMENT ON COLUMN inbox_item.created_at IS '생성 시각';
COMMENT ON COLUMN inbox_item.updated_at IS '최종 변경 시각';
COMMENT ON CONSTRAINT uq_inbox_item_once ON inbox_item IS 'D 02 · 구현 제안 · 최초 수신 시각 보존';

CREATE TABLE read_receipt (
  notification_id varchar(40) NOT NULL,
  account_id varchar(40) NOT NULL,
  tenant_id varchar(3),
  read_at timestamptz NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_read_receipt PRIMARY KEY (notification_id,account_id),
  CONSTRAINT ck_read_receipt_tenant_id CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000')
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON read_receipt FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE read_receipt IS '계정별 최초 열람 · F-NTF-02 · D-NTF-05 · D-NTF-07 · D-NTF-37';
COMMENT ON COLUMN read_receipt.notification_id IS '알림';
COMMENT ON COLUMN read_receipt.account_id IS '열람한 계정';
COMMENT ON COLUMN read_receipt.tenant_id IS '공유 범위';
COMMENT ON COLUMN read_receipt.read_at IS '최초 읽음';
COMMENT ON COLUMN read_receipt.created_at IS '생성 시각';
COMMENT ON COLUMN read_receipt.updated_at IS '최종 변경 시각';

CREATE TABLE delivery (
  delivery_id varchar(40) NOT NULL,
  request_id varchar(40) NOT NULL,
  tenant_id varchar(3),
  channel varchar(32) NOT NULL,
  destination_key varchar(64) NOT NULL,
  recipient_id varchar(40),
  session_id varchar(40),
  registration_revision bigint,
  token_key varchar(64),
  expires_at timestamptz,
  status varchar(32) NOT NULL,
  next_attempt_at timestamptz,
  login_state_version bigint,
  connection_id varchar(40),
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_delivery PRIMARY KEY (delivery_id),
  CONSTRAINT fk_delivery_web_connection FOREIGN KEY (connection_id) REFERENCES web_connection (connection_id) ON DELETE RESTRICT,
  CONSTRAINT ck_delivery_connection CHECK ((channel='POPUP')=(connection_id IS NOT NULL) AND (channel<>'POPUP' OR (session_id IS NOT NULL AND recipient_id IS NOT NULL))),
  CONSTRAINT ck_delivery_tenant_id CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000'),
  CONSTRAINT ck_delivery_channel CHECK (channel IN ('PUSH', 'POPUP', 'OPS', 'BACKUP')),
  CONSTRAINT ck_delivery_registration_revision_range CHECK (registration_revision BETWEEN 0 AND 9007199254740991),
  CONSTRAINT ck_delivery_status CHECK (status IN ('PENDING', 'ACCEPTED', 'SKIPPED', 'TEMP_FAILED', 'PERM_FAILED', 'UNKNOWN')),
  CONSTRAINT uq_delivery_channel UNIQUE (request_id,channel,destination_key),
  CONSTRAINT ck_delivery_retry CHECK (next_attempt_at IS NULL OR (status IN ('PENDING','TEMP_FAILED') AND (expires_at IS NULL OR next_attempt_at<expires_at))),
  CONSTRAINT ck_delivery_login_state_version_range CHECK (login_state_version BETWEEN 0 AND 9007199254740991)
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON delivery FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE delivery IS '실제 채널·수신지 단위 전달 · F-NTF-01, F-NTF-02, F-NTF-03, F-NTF-04, F-NTF-05 · D-NTF-06 · D-NTF-08 · D-NTF-09 · D-NTF-35 · D-NTF-36 · D-NTF-38 · D-NTF-39 · D-NTF-42 · D-NTF-44 · D-NTF-46';
COMMENT ON COLUMN delivery.delivery_id IS '전달 키';
COMMENT ON COLUMN delivery.request_id IS '발송 요청';
COMMENT ON COLUMN delivery.tenant_id IS '원인 지역';
COMMENT ON COLUMN delivery.channel IS '전달 수단';
COMMENT ON COLUMN delivery.destination_key IS '수신 기기·접속·채널 대조값';
COMMENT ON COLUMN delivery.recipient_id IS '실제 수신 계정, 운영 채널은 비움';
COMMENT ON COLUMN delivery.session_id IS '발송 당시 세션·웹 접속';
COMMENT ON COLUMN delivery.registration_revision IS '발송 당시 기기 버전';
COMMENT ON COLUMN delivery.token_key IS '영구 실패 때 현재 토큰과 대조';
COMMENT ON COLUMN delivery.expires_at IS '개별 전달 기한, 저장 기한과 구분';
COMMENT ON COLUMN delivery.status IS '최근 결과';
COMMENT ON COLUMN delivery.next_attempt_at IS '신규·재시도 시각';
COMMENT ON COLUMN delivery.login_state_version IS 'Gateway 검증 로그인 당시 상태 버전';
COMMENT ON COLUMN delivery.connection_id IS '팝업 최초 접속 번호';
COMMENT ON COLUMN delivery.created_at IS '생성 시각';
COMMENT ON COLUMN delivery.updated_at IS '최종 변경 시각';
COMMENT ON CONSTRAINT uq_delivery_channel ON delivery IS 'D 06 · 구현 제안 · 같은 통지 중복 전달 차단';

CREATE TABLE delivery_attempt (
  delivery_id varchar(40) NOT NULL,
  attempt_no integer NOT NULL,
  tenant_id varchar(3),
  attempted_at timestamptz NOT NULL,
  finished_at timestamptz,
  result varchar(32) NOT NULL,
  reason text,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_delivery_attempt PRIMARY KEY (delivery_id,attempt_no),
  CONSTRAINT ck_delivery_attempt_attempt_no_range CHECK (attempt_no >= 0),
  CONSTRAINT ck_delivery_attempt_tenant_id CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000'),
  CONSTRAINT ck_delivery_attempt_result CHECK (result IN ('PENDING', 'ACCEPTED', 'SKIPPED', 'TEMP_FAILED', 'PERM_FAILED', 'UNKNOWN')),
  CONSTRAINT ck_delivery_attempt_attempt CHECK (attempt_no>0 AND finished_at>=attempted_at)
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON delivery_attempt FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE delivery_attempt IS '외부 전송 시도 한 회 · F-NTF-03 · D-NTF-08 · D-NTF-09 · D-NTF-39 · D-NTF-44';
COMMENT ON COLUMN delivery_attempt.delivery_id IS '대상별 전송';
COMMENT ON COLUMN delivery_attempt.attempt_no IS '시도 순번';
COMMENT ON COLUMN delivery_attempt.tenant_id IS '원인 지역';
COMMENT ON COLUMN delivery_attempt.attempted_at IS '시작 시각';
COMMENT ON COLUMN delivery_attempt.finished_at IS '종료 시각';
COMMENT ON COLUMN delivery_attempt.result IS '시도 결과';
COMMENT ON COLUMN delivery_attempt.reason IS '생략·실패 코드, 토큰 금지';
COMMENT ON COLUMN delivery_attempt.created_at IS '생성 시각';
COMMENT ON COLUMN delivery_attempt.updated_at IS '최종 변경 시각';

CREATE TABLE device_cursor (
  device_id text NOT NULL,
  revision bigint NOT NULL,
  is_revoked boolean NOT NULL,
  last_expiry timestamptz NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_device_cursor PRIMARY KEY (device_id),
  CONSTRAINT ck_device_cursor_revision_range CHECK (revision BETWEEN 0 AND 9007199254740991)
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON device_cursor FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE device_cursor IS '기기별 마지막 유효 등록 순서와 해제 표식(제안) · F-NTF-01, F-NTF-03, F-NTF-04 · D-NTF-04 · D-NTF-35 · D-NTF-42';
COMMENT ON COLUMN device_cursor.device_id IS '앱 기기 식별값';
COMMENT ON COLUMN device_cursor.revision IS '마지막 수락한 기기 변경 순서';
COMMENT ON COLUMN device_cursor.is_revoked IS '이전 등록 복원 금지';
COMMENT ON COLUMN device_cursor.last_expiry IS '원래 세션 절대 만료';
COMMENT ON COLUMN device_cursor.created_at IS '생성 시각';
COMMENT ON COLUMN device_cursor.updated_at IS '최종 변경 시각';

CREATE TABLE outbox_event (
  event_id uuid NOT NULL,
  event_type varchar(60) NOT NULL,
  schema_version integer NOT NULL,
  topic varchar(120) NOT NULL,
  message_key varchar(80) NOT NULL,
  tenant_id varchar(3),
  payload jsonb NOT NULL,
  occurred_at timestamptz NOT NULL,
  status varchar(20) NOT NULL,
  attempt_count integer NOT NULL,
  next_attempt_at timestamptz,
  sent_at timestamptz,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_outbox_event PRIMARY KEY (event_id),
  CONSTRAINT ck_outbox_event_schema_version_range CHECK (schema_version >= 0),
  CONSTRAINT ck_outbox_event_tenant_id CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000'),
  CONSTRAINT ck_outbox_event_status CHECK (status IN ('PENDING', 'SENT', 'FAILED')),
  CONSTRAINT ck_outbox_event_attempt_count_range CHECK (attempt_count >= 0)
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON outbox_event FOR EACH ROW EXECUTE FUNCTION stamp_update();

CREATE TABLE processed_event (
  event_id uuid NOT NULL,
  event_type varchar(60) NOT NULL,
  processed_at timestamptz NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_processed_event PRIMARY KEY (event_id)
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON processed_event FOR EACH ROW EXECUTE FUNCTION stamp_update();

CREATE TABLE idempotency_key (
  idempotency_key varchar(80) NOT NULL,
  api_id varchar(20) NOT NULL,
  actor_type varchar(10) NOT NULL,
  actor_id varchar(80) NOT NULL,
  request_hash varchar(64) NOT NULL,
  response_status integer,
  response_body jsonb,
  expires_at timestamptz NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_idempotency_key PRIMARY KEY (api_id,actor_type,actor_id,idempotency_key),
  CONSTRAINT ck_idempotency_key_actor_type CHECK (actor_type IN ('USER', 'SERVICE')),
  CONSTRAINT ck_idempotency_key_response_status_range CHECK (response_status >= 0)
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON idempotency_key FOR EACH ROW EXECUTE FUNCTION stamp_update();


ALTER TABLE push_registration ADD CONSTRAINT fk_push_registration_app_preference FOREIGN KEY (account_id,device_id) REFERENCES app_preference (account_id,device_id) ON DELETE RESTRICT;
ALTER TABLE push_registration ADD CONSTRAINT fk_push_registration_device_cursor FOREIGN KEY (device_id) REFERENCES device_cursor (device_id) ON DELETE RESTRICT;
ALTER TABLE policy_receipt ADD CONSTRAINT fk_policy_receipt_notice FOREIGN KEY (notice_id) REFERENCES notice (notice_id) ON DELETE RESTRICT;
ALTER TABLE audience_source ADD CONSTRAINT fk_audience_source_notice FOREIGN KEY (notice_id) REFERENCES notice (notice_id) ON DELETE RESTRICT;
ALTER TABLE audience_batch ADD CONSTRAINT fk_audience_batch_audience_source FOREIGN KEY (notice_id,source_service,scope_key) REFERENCES audience_source (notice_id,source_service,scope_key) ON DELETE RESTRICT;
ALTER TABLE audience_member ADD CONSTRAINT fk_audience_member_audience_batch FOREIGN KEY (notice_id,source_service,scope_key,batch_no) REFERENCES audience_batch (notice_id,source_service,scope_key,batch_no) ON DELETE RESTRICT;
ALTER TABLE send_request ADD CONSTRAINT fk_send_request_notice FOREIGN KEY (notice_id) REFERENCES notice (notice_id) ON DELETE RESTRICT;
ALTER TABLE inbox_item ADD CONSTRAINT fk_inbox_item_send_request FOREIGN KEY (request_id) REFERENCES send_request (request_id) ON DELETE RESTRICT;
ALTER TABLE inbox_item ADD CONSTRAINT fk_inbox_item_inbox_item FOREIGN KEY (corrects_id) REFERENCES inbox_item (notification_id) ON DELETE RESTRICT;
ALTER TABLE read_receipt ADD CONSTRAINT fk_read_receipt_inbox_item FOREIGN KEY (notification_id) REFERENCES inbox_item (notification_id) ON DELETE RESTRICT;
ALTER TABLE delivery ADD CONSTRAINT fk_delivery_send_request FOREIGN KEY (request_id) REFERENCES send_request (request_id) ON DELETE RESTRICT;
ALTER TABLE delivery_attempt ADD CONSTRAINT fk_delivery_attempt_delivery FOREIGN KEY (delivery_id) REFERENCES delivery (delivery_id) ON DELETE RESTRICT;

-- F-NTF-01 알림 수신 설정 · D-NTF-03 · API-NTF-01~03
CREATE INDEX ix_app_preference_device ON app_preference (device_id);
COMMENT ON INDEX ix_app_preference_device IS 'device_cursor가 없을 때 계정 전환을 포함해 기기별 최대 revision 조회';
CREATE INDEX ix_push_registration_session ON push_registration (account_id,session_id);
CREATE INDEX ix_push_registration_expires ON push_registration (absolute_expires_at);
COMMENT ON INDEX ix_push_registration_session IS 'D 42 · 색인 제안 · 세션 종료·탈퇴 정리';
COMMENT ON INDEX ix_push_registration_expires IS 'D 35 · 색인 제안 · 만료 등록 제거';
CREATE UNIQUE INDEX uq_notice_active ON notice (reservation_id) WHERE reservation_id IS NOT NULL AND status='POSTED';
CREATE INDEX ix_notice_board ON notice (posted_at DESC,notice_id) WHERE status='POSTED';
COMMENT ON INDEX uq_notice_active IS 'D 21 · 색인 제안 · 예약별 유효 글 최대 한 건';
COMMENT ON INDEX ix_notice_board IS 'D 19 · 색인 제안 · 공지 목록, 14일 제한 제외';
CREATE INDEX ix_policy_receipt_latest ON policy_receipt (reservation_id,change_no DESC);
COMMENT ON INDEX ix_policy_receipt_latest IS 'D 41 · 색인 제안 · 예약별 역순 차단';
CREATE UNIQUE INDEX uq_send_request_notice ON send_request (notice_id,target_id) WHERE notice_id IS NOT NULL AND target_type='APP';
CREATE INDEX ix_send_request_notice_stop ON send_request (notice_id) WHERE notice_id IS NOT NULL;
CREATE INDEX ix_send_request_target ON send_request (target_type,target_id,tenant_id,requested_at DESC);
CREATE UNIQUE INDEX uq_send_request_app ON send_request (source_service,kind,cause_id,target_id,(CASE WHEN source_service IN ('RENTAL','REPORT','FIELD_OPS') THEN tenant_id ELSE '000' END)) WHERE target_type='APP';
CREATE UNIQUE INDEX uq_send_request_role ON send_request (source_service,kind,cause_id,target_id,coalesce(tenant_id,'000')) WHERE target_type='WEB_ROLE';
CREATE UNIQUE INDEX uq_send_request_operator ON send_request (source_service,kind,business_ref,assignment_no,target_id) WHERE target_type='WEB_OPERATOR';
CREATE UNIQUE INDEX uq_send_request_ops ON send_request (source_service,kind,cause_id,target_id,coalesce(tenant_id,'000')) WHERE target_type='OPS';
COMMENT ON INDEX uq_send_request_notice IS 'R-NTF-03 · D 18 · 중요 공지 계정별 한 건';
COMMENT ON INDEX ix_send_request_notice_stop IS 'R-NTF-06 · F-NTF-05 A2 · 중요 공지 게시 종료 시 수신 형태와 관계없이 연결된 발송 요청 조회';
COMMENT ON INDEX ix_send_request_target IS 'D 02 · 색인 제안 · 역할·관할 또는 개인별 후보';
COMMENT ON INDEX uq_send_request_app IS 'R-NTF-03 · D 02 · D-NTF-49 · 지역별 동일 원인 중복 제거';
COMMENT ON INDEX uq_send_request_role IS 'R-NTF-03 · D 02 · 관할별 역할 알림 한 건';
COMMENT ON INDEX uq_send_request_operator IS 'R-NTF-03 · D 46 · 업무·배정별 담당자 한 건';
COMMENT ON INDEX uq_send_request_ops IS 'R-NTF-03 · D 44 · 운영 경보 원인별 한 건';
CREATE INDEX ix_inbox_item_recent ON inbox_item (received_at DESC,notification_id);
COMMENT ON INDEX ix_inbox_item_recent IS 'D 07 · 색인 제안 · 14일 미만 최신순';
CREATE INDEX ix_delivery_retry ON delivery (next_attempt_at) WHERE status IN ('PENDING','TEMP_FAILED');
COMMENT ON INDEX ix_delivery_retry IS 'D 09 · 색인 제안 · 재시도 대상 선점';
CREATE INDEX ix_device_cursor_expiry ON device_cursor (last_expiry) WHERE is_revoked;
COMMENT ON INDEX ix_device_cursor_expiry IS 'D 04·42 · R-NTF-04 · 등록 해제 뒤 재처리 기한 검토';
CREATE INDEX ix_outbox_pending ON outbox_event (next_attempt_at) WHERE status='PENDING';

CREATE FUNCTION guard_destination() RETURNS trigger LANGUAGE plpgsql SET search_path=central_notification,pg_catalog AS $$
DECLARE r send_request%ROWTYPE;
BEGIN
  IF TG_TABLE_NAME='send_request' THEN
    IF (OLD.source_service,OLD.kind,OLD.cause_id,OLD.target_type,OLD.target_id,OLD.tenant_id,OLD.assignment_no,OLD.business_ref)
       IS DISTINCT FROM (NEW.source_service,NEW.kind,NEW.cause_id,NEW.target_type,NEW.target_id,NEW.tenant_id,NEW.assignment_no,NEW.business_ref)
    THEN RAISE EXCEPTION 'immutable target' USING ERRCODE='23514'; END IF;
    IF OLD.source_service='BIKE' AND
        (NEW.requested_at,NEW.expires_at) IS DISTINCT FROM (OLD.requested_at,OLD.expires_at)
    THEN RAISE EXCEPTION 'immutable bike alert window' USING ERRCODE='23514'; END IF;
    RETURN NEW;
  END IF;
  SELECT * INTO r FROM send_request WHERE request_id=NEW.request_id FOR SHARE;
  IF r.tenant_id IS DISTINCT FROM NEW.tenant_id THEN RAISE EXCEPTION 'delivery tenant mismatch' USING ERRCODE='23514'; END IF;
  IF TG_TABLE_NAME='inbox_item' THEN
    IF r.target_type='OPS' THEN RAISE EXCEPTION 'OPS has no inbox' USING ERRCODE='23514'; END IF;
    IF TG_OP='INSERT' AND r.target_type='WEB_OPERATOR' AND NOT EXISTS(SELECT 1 FROM billing_assignment b WHERE
       b.task_id=r.business_ref AND b.tenant_id IS NOT DISTINCT FROM r.tenant_id AND b.assignment_no=r.assignment_no
       AND b.operator_id=r.target_id AND NOT b.is_pending FOR SHARE)
    THEN RAISE EXCEPTION 'assignment not current' USING ERRCODE='23514'; END IF;
  ELSE
    IF NEW.channel='POPUP' AND NEW.status IN ('PENDING','TEMP_FAILED','ACCEPTED')
       AND NOT EXISTS (
         SELECT FROM web_connection c
          WHERE c.connection_id=NEW.connection_id AND c.account_id=NEW.recipient_id
            AND c.session_id=NEW.session_id AND c.closed_at IS NULL AND c.expires_at>clock_timestamp()
            AND c.login_state_version IS NOT DISTINCT FROM NEW.login_state_version
            AND (c.tenant_id IS NULL OR c.tenant_id=NEW.tenant_id)
            AND ((r.target_type='WEB_OPERATOR' AND c.role_code='BILLING_OPERATOR')
              OR (r.target_type='WEB_ROLE' AND c.role_code=r.target_id))
            AND NOT EXISTS (SELECT FROM web_preference w WHERE w.account_id=c.account_id AND NOT w.is_popup_enabled)
          FOR SHARE OF c)
    THEN RAISE EXCEPTION 'popup outside original connection' USING ERRCODE='23514'; END IF;
    IF (r.target_type='OPS')<>(NEW.channel IN ('OPS','BACKUP')) OR (NEW.channel='BACKUP' AND r.priority<>'URGENT')
      OR (r.source_service='BIKE' AND NEW.expires_at IS DISTINCT FROM r.expires_at)
      OR (r.target_type='WEB_OPERATOR' AND (NEW.channel<>'POPUP' OR NEW.connection_id IS NULL OR NEW.session_id IS NULL
         OR NEW.login_state_version IS NULL OR NEW.recipient_id IS DISTINCT FROM r.target_id))
    THEN RAISE EXCEPTION 'delivery scope' USING ERRCODE='23514'; END IF;
  END IF;
  RETURN NEW;
END;
$$;
CREATE TRIGGER trg_request BEFORE UPDATE ON send_request FOR EACH ROW EXECUTE FUNCTION guard_destination();
CREATE TRIGGER trg_inbox BEFORE INSERT OR UPDATE ON inbox_item FOR EACH ROW EXECUTE FUNCTION guard_destination();
CREATE TRIGGER trg_delivery BEFORE INSERT OR UPDATE ON delivery FOR EACH ROW EXECUTE FUNCTION guard_destination();
CREATE FUNCTION merge_operator(a varchar,v bigint,s varchar,authoritative boolean DEFAULT false)
RETURNS void LANGUAGE sql SET search_path=central_notification,pg_catalog AS $$
  INSERT INTO billing_operator AS b(account_id,status,state_version,checked_at) VALUES(a,s,v,clock_timestamp())
  ON CONFLICT(account_id) DO UPDATE SET
    is_conflicted=CASE WHEN v>b.state_version OR authoritative THEN false ELSE b.is_conflicted OR b.status<>s END,
    status=CASE WHEN v>b.state_version OR authoritative THEN s ELSE b.status END,
    state_version=v,checked_at=clock_timestamp() WHERE v>=b.state_version;
$$;
CREATE FUNCTION operator_popup_allowed(did varchar,conn varchar,sid varchar,login_version bigint)
RETURNS boolean LANGUAGE sql SET search_path=central_notification,pg_catalog AS $$
  SELECT EXISTS (SELECT 1 FROM delivery d JOIN send_request r USING(request_id)
    JOIN billing_assignment b ON b.task_id=r.business_ref AND b.tenant_id IS NOT DISTINCT FROM r.tenant_id
    JOIN billing_operator o ON o.account_id=b.operator_id
    JOIN web_connection c ON c.connection_id=d.connection_id AND c.account_id=d.recipient_id
      AND c.session_id=d.session_id AND c.closed_at IS NULL AND c.expires_at>clock_timestamp()
    LEFT JOIN web_preference w ON w.account_id=o.account_id
    WHERE d.delivery_id=did AND d.channel='POPUP' AND d.status IN ('PENDING','TEMP_FAILED')
      AND r.target_type='WEB_OPERATOR' AND r.target_id=b.operator_id AND r.assignment_no=b.assignment_no
      AND d.connection_id=conn AND d.session_id=sid AND login_version=d.login_state_version
      AND login_version=b.assigned_state_version AND login_version=o.state_version
      AND NOT b.is_pending AND NOT o.is_conflicted AND o.status='ACTIVE' AND coalesce(w.is_popup_enabled,true)
      AND (d.expires_at IS NULL OR d.expires_at>clock_timestamp()) AND (r.expires_at IS NULL OR r.expires_at>clock_timestamp()));
$$;
CREATE FUNCTION lock_scope() RETURNS trigger LANGUAGE plpgsql SET search_path=central_notification,pg_catalog AS $$
DECLARE area varchar;
BEGIN
 IF TG_TABLE_NAME='read_receipt' THEN
   SELECT tenant_id INTO area FROM inbox_item WHERE notification_id=NEW.notification_id FOR SHARE;
 ELSIF TG_TABLE_NAME='delivery_attempt' THEN
   SELECT tenant_id INTO area FROM delivery WHERE delivery_id=NEW.delivery_id FOR SHARE;
 ELSE
   IF TG_OP='UPDATE' AND NEW.request_id<>OLD.request_id THEN
     RAISE EXCEPTION 'immutable source request' USING ERRCODE='23514'; END IF;
   RETURN NEW;
 END IF;
 IF NEW.tenant_id IS DISTINCT FROM area THEN RAISE EXCEPTION 'scope mismatch' USING ERRCODE='23514'; END IF;
 RETURN NEW;
END;
$$;
CREATE TRIGGER trg_scope BEFORE INSERT OR UPDATE ON read_receipt FOR EACH ROW EXECUTE FUNCTION lock_scope();
CREATE TRIGGER trg_attempt_scope BEFORE INSERT OR UPDATE ON delivery_attempt FOR EACH ROW EXECUTE FUNCTION lock_scope();
CREATE TRIGGER trg_inbox_source BEFORE UPDATE ON inbox_item FOR EACH ROW EXECUTE FUNCTION lock_scope();
CREATE TRIGGER trg_delivery_source BEFORE UPDATE ON delivery FOR EACH ROW EXECUTE FUNCTION lock_scope();

-- F-NTF-03 알림 저장 및 전송 4단계·E3. 생략으로 갱신해 잠근 전달에만 사용한다.
-- VOLATILE 함수 안에서 별도 문장으로 읽어 잠금 대기 중 커밋된 시도까지 포함한다.
CREATE FUNCTION next_popup_attempt_no(did varchar) RETURNS integer
LANGUAGE sql VOLATILE SET search_path=central_notification,pg_catalog AS $$
  SELECT coalesce(max(attempt_no),0)+1 FROM delivery_attempt WHERE delivery_id=did;
$$;

CREATE FUNCTION guard_assignment() RETURNS trigger LANGUAGE plpgsql SET search_path=central_notification,pg_catalog AS $$
BEGIN
 IF NEW.task_id<>OLD.task_id OR NEW.assignment_no<OLD.assignment_no OR
    (NEW.assignment_no=OLD.assignment_no AND NOT (OLD.is_pending AND NOT NEW.is_pending
        AND OLD.tenant_id IS NOT DISTINCT FROM NEW.tenant_id AND NEW.operator_id IS NOT NULL))
 THEN RAISE EXCEPTION 'stale or repeated assignment' USING ERRCODE='23514'; END IF;
 IF NEW.assignment_no>OLD.assignment_no THEN
    WITH skipped AS (
      UPDATE delivery d SET status='SKIPPED',next_attempt_at=NULL FROM send_request r
      WHERE d.request_id=r.request_id AND r.business_ref=OLD.task_id AND r.target_type='WEB_OPERATOR'
        AND r.assignment_no<NEW.assignment_no AND d.channel='POPUP' AND d.status IN ('PENDING','TEMP_FAILED')
      RETURNING d.delivery_id,d.tenant_id
    )
    INSERT INTO delivery_attempt(delivery_id,attempt_no,tenant_id,attempted_at,finished_at,result,reason)
    SELECT s.delivery_id,next_popup_attempt_no(s.delivery_id),
           s.tenant_id,statement_timestamp(),clock_timestamp(),'SKIPPED','ASSIGNMENT_CHANGED'
    FROM skipped s;
    UPDATE inbox_item i SET marked_at=clock_timestamp(),
     mark_reason=CASE WHEN NEW.operator_id IS NULL THEN 'RELEASED' ELSE 'REASSIGNED' END
     FROM send_request r WHERE i.request_id=r.request_id AND r.business_ref=OLD.task_id
       AND r.target_type='WEB_OPERATOR' AND r.assignment_no<NEW.assignment_no AND i.marked_at IS NULL;
 END IF;
 RETURN NEW;
END;
$$;
CREATE TRIGGER trg_assignment BEFORE UPDATE ON billing_assignment FOR EACH ROW EXECUTE FUNCTION guard_assignment();

CREATE FUNCTION cancel_popups() RETURNS trigger LANGUAGE plpgsql SET search_path=central_notification,pg_catalog AS $$
BEGIN
 IF TG_TABLE_NAME='web_preference' THEN
   IF NEW.is_popup_enabled THEN RETURN NEW; END IF;
 ELSE
   IF NEW.status='ACTIVE' AND (TG_OP='INSERT' OR NEW.state_version=OLD.state_version) THEN RETURN NEW; END IF;
 END IF;
 WITH skipped AS (
   UPDATE delivery SET status='SKIPPED',next_attempt_at=NULL
   WHERE channel='POPUP' AND recipient_id=NEW.account_id AND status IN ('PENDING','TEMP_FAILED')
   RETURNING delivery_id,tenant_id
 )
 INSERT INTO delivery_attempt(delivery_id,attempt_no,tenant_id,attempted_at,finished_at,result,reason)
 SELECT s.delivery_id,next_popup_attempt_no(s.delivery_id),
        s.tenant_id,statement_timestamp(),clock_timestamp(),'SKIPPED',
        CASE WHEN TG_TABLE_NAME='web_preference' THEN 'POPUP_OFF' ELSE 'VERSION_MISMATCH' END
 FROM skipped s;
 RETURN NEW;
END;
$$;
CREATE TRIGGER trg_pref AFTER INSERT OR UPDATE ON web_preference FOR EACH ROW EXECUTE FUNCTION cancel_popups();
CREATE TRIGGER trg_operator AFTER INSERT OR UPDATE ON billing_operator FOR EACH ROW EXECUTE FUNCTION cancel_popups();
CREATE FUNCTION guard_popup() RETURNS trigger LANGUAGE plpgsql SET search_path=central_notification,pg_catalog AS $$
BEGIN
 IF TG_OP='UPDATE' AND OLD.channel='POPUP' AND (OLD.status='SKIPPED' AND NEW.status<>'SKIPPED' OR
    (NEW.recipient_id,NEW.channel,NEW.session_id,NEW.connection_id,NEW.login_state_version) IS DISTINCT FROM
    (OLD.recipient_id,OLD.channel,OLD.session_id,OLD.connection_id,OLD.login_state_version))
 THEN RAISE EXCEPTION 'no popup resurrection' USING ERRCODE='23514'; END IF;
 IF NEW.channel='POPUP' AND NEW.status IN ('PENDING','TEMP_FAILED') AND
     EXISTS(SELECT FROM send_request WHERE request_id=NEW.request_id AND target_type='WEB_OPERATOR')
     AND NOT operator_popup_allowed(NEW.delivery_id,NEW.connection_id,NEW.session_id,NEW.login_state_version)
 THEN RAISE EXCEPTION 'ineligible popup' USING ERRCODE='23514'; END IF;
 RETURN NEW;
END;
$$;
CREATE TRIGGER trg_popup AFTER INSERT OR UPDATE ON delivery FOR EACH ROW EXECUTE FUNCTION guard_popup();

CREATE FUNCTION guard_publication() RETURNS trigger LANGUAGE plpgsql SET search_path=central_notification,pg_catalog AS $$
BEGIN
 IF NEW.reservation_id IS NULL THEN
   IF TG_OP='UPDATE' AND OLD.reservation_id IS NOT NULL THEN RAISE EXCEPTION 'immutable reservation' USING ERRCODE='23514'; END IF;
   RETURN NEW;
 END IF;
 PERFORM pg_advisory_xact_lock(hashtextextended(NEW.reservation_id,4001));
 IF TG_TABLE_NAME='notice' THEN
   IF TG_OP='UPDATE' AND ((OLD.status='REMOVED' AND NEW.status='POSTED') OR
      (OLD.reservation_id,OLD.version_id,OLD.tenant_id,OLD.change_no) IS DISTINCT FROM
      (NEW.reservation_id,NEW.version_id,NEW.tenant_id,NEW.change_no)) THEN
      RAISE EXCEPTION 'removed notice' USING ERRCODE='23514'; END IF;
   IF NEW.status='POSTED' AND (
      (NEW.notice_type='POLICY')<>(NEW.tenant_id IS NOT NULL)
      OR EXISTS(SELECT FROM policy_receipt r WHERE r.reservation_id=NEW.reservation_id AND
        (r.change_no>NEW.change_no OR r.tenant_id IS DISTINCT FROM NEW.tenant_id OR
        (r.change_no=NEW.change_no AND (r.action='REMOVE' OR r.version_id<>NEW.version_id OR r.result<>'PENDING'))))
      OR NOT EXISTS(SELECT FROM policy_receipt r WHERE r.reservation_id=NEW.reservation_id AND r.change_no=NEW.change_no
         AND r.action IN ('PUBLISH','REPLACE') AND r.version_id=NEW.version_id AND r.result='PENDING')
      OR EXISTS(SELECT FROM notice n WHERE n.reservation_id=NEW.reservation_id AND n.change_no>=NEW.change_no AND n.notice_id<>NEW.notice_id))
   THEN RAISE EXCEPTION 'expired or unknown publication' USING ERRCODE='23514'; END IF;
 ELSE
   IF TG_OP='UPDATE' AND OLD.result<>'PENDING' AND
      (OLD.processed_at,OLD.notice_id) IS DISTINCT FROM (NEW.processed_at,NEW.notice_id)
   THEN RAISE EXCEPTION 'first receipt is immutable' USING ERRCODE='23514'; END IF;
   IF TG_OP='UPDATE' AND ((OLD.reservation_id,OLD.change_no,OLD.version_id,OLD.action,OLD.tenant_id) IS DISTINCT FROM
     (NEW.reservation_id,NEW.change_no,NEW.version_id,NEW.action,NEW.tenant_id) OR (OLD.result<>'PENDING' AND OLD.result<>NEW.result))
   THEN RAISE EXCEPTION 'immutable receipt' USING ERRCODE='23514'; END IF;
   -- 회신 시각만 쓰는 갱신(F-NTF-06 흐름 4, E2)은 순서·게시 상태를 다시 검사하지 않는다.
   IF TG_OP='UPDATE' AND NEW.result IS NOT DISTINCT FROM OLD.result THEN RETURN NEW; END IF;
   IF EXISTS(SELECT FROM policy_receipt r WHERE r.reservation_id=NEW.reservation_id
     AND (r.tenant_id IS DISTINCT FROM NEW.tenant_id OR (r.change_no>NEW.change_no AND NEW.result<>'IGNORED')))
   THEN RAISE EXCEPTION 'stale receipt' USING ERRCODE='23514'; END IF;
   IF NEW.result='DONE' AND ((NEW.action='REMOVE' AND EXISTS(SELECT FROM notice WHERE reservation_id=NEW.reservation_id AND status='POSTED'))
    OR (NEW.action<>'REMOVE' AND NOT EXISTS(SELECT FROM notice n WHERE n.reservation_id=NEW.reservation_id
       AND n.notice_id=NEW.notice_id AND n.version_id=NEW.version_id AND n.change_no=NEW.change_no AND n.status='POSTED')))
   THEN RAISE EXCEPTION 'incomplete publication' USING ERRCODE='23514'; END IF;
 END IF;
 RETURN NEW;
END;
$$;
CREATE TRIGGER trg_post BEFORE INSERT OR UPDATE ON notice FOR EACH ROW EXECUTE FUNCTION guard_publication();
CREATE TRIGGER trg_receipt BEFORE INSERT OR UPDATE ON policy_receipt FOR EACH ROW EXECUTE FUNCTION guard_publication();

CREATE FUNCTION guard_device() RETURNS trigger LANGUAGE plpgsql SET search_path=central_notification,pg_catalog AS $$
BEGIN
 IF TG_TABLE_NAME='session_block' THEN
   -- 표식만 먼저 커밋한다. 등록 삭제는 다음 트랜잭션에서 하고, 실패해도 표식이 발송을 막는다(D-NTF-53).
   PERFORM pg_advisory_xact_lock(hashtextextended(NEW.session_id,4002));
 ELSIF TG_TABLE_NAME='app_preference' THEN
   IF NEW.revision<=OLD.revision THEN RAISE EXCEPTION 'stale preference' USING ERRCODE='23514'; END IF;
   IF NEW.choice<>'ON' OR NEW.os_permission<>'GRANTED' THEN
     DELETE FROM push_registration WHERE device_id=NEW.device_id AND account_id=NEW.account_id;
   END IF;
 ELSIF TG_OP='DELETE' THEN
   UPDATE device_cursor SET is_revoked=true WHERE device_id=OLD.device_id;
   RETURN OLD;
 ELSE
   IF TG_OP='UPDATE' AND NEW.device_id<>OLD.device_id THEN RAISE EXCEPTION 'device mismatch' USING ERRCODE='23514'; END IF;
   PERFORM pg_advisory_xact_lock(hashtextextended(NEW.session_id,4002));
   IF NEW.absolute_expires_at<=clock_timestamp()
     OR EXISTS (SELECT FROM session_block WHERE account_id=NEW.account_id AND session_id=NEW.session_id)
     OR EXISTS (SELECT FROM account_block WHERE account_id=NEW.account_id)
     OR NOT EXISTS (SELECT FROM app_preference WHERE device_id=NEW.device_id AND account_id=NEW.account_id
       AND revision=NEW.revision AND choice='ON' AND os_permission='GRANTED' FOR UPDATE)
   THEN RAISE EXCEPTION 'obsolete preference or session' USING ERRCODE='23514'; END IF;
   INSERT INTO device_cursor AS c(device_id,revision,is_revoked,last_expiry)
   VALUES(NEW.device_id,NEW.revision,false,NEW.absolute_expires_at)
   ON CONFLICT(device_id) DO UPDATE SET revision=EXCLUDED.revision,is_revoked=false,last_expiry=EXCLUDED.last_expiry
     WHERE c.revision<EXCLUDED.revision;
   IF NOT FOUND THEN RAISE EXCEPTION 'obsolete device registration' USING ERRCODE='23514'; END IF;
 END IF;
 RETURN NEW;
END;
$$;
CREATE TRIGGER trg_device BEFORE INSERT OR UPDATE OR DELETE ON push_registration FOR EACH ROW EXECUTE FUNCTION guard_device();
CREATE TRIGGER trg_unlink BEFORE UPDATE ON app_preference FOR EACH ROW EXECUTE FUNCTION guard_device();
CREATE TRIGGER trg_session BEFORE INSERT ON session_block FOR EACH ROW EXECUTE FUNCTION guard_device();

-- F-NTF-05 A2 · R-NTF-06. 공지 삭제와 개인 알림 저장·전송 시작을 같은 공지 행에서 직렬화한다.
CREATE FUNCTION guard_notice_send() RETURNS trigger LANGUAGE plpgsql SET search_path=central_notification,pg_catalog AS $$
DECLARE nid varchar(40);
BEGIN
  IF TG_TABLE_NAME='send_request' THEN
    nid := NEW.notice_id;
    IF TG_OP='UPDATE' AND OLD.notice_id IS DISTINCT FROM nid THEN
      RAISE EXCEPTION 'immutable notice reference' USING ERRCODE='23514';
    END IF;
  ELSIF TG_TABLE_NAME='delivery_attempt' THEN
    SELECT r.notice_id INTO nid FROM delivery d JOIN send_request r USING(request_id)
      WHERE d.delivery_id=NEW.delivery_id AND d.tenant_id IS NOT DISTINCT FROM NEW.tenant_id;
  ELSE
    SELECT notice_id INTO nid FROM send_request
      WHERE request_id=NEW.request_id AND tenant_id IS NOT DISTINCT FROM NEW.tenant_id;
  END IF;
  IF nid IS NULL THEN RETURN NEW; END IF;

  -- 전달 행을 먼저 잡은 재시도는 삭제가 그 행을 기다리는 동안 공지 잠금을 기다리지 않는다.
  IF TG_OP='UPDATE' THEN
    PERFORM 1 FROM notice WHERE notice_id=nid AND status='POSTED' FOR SHARE NOWAIT;
  ELSE
    PERFORM 1 FROM notice WHERE notice_id=nid AND status='POSTED' FOR SHARE;
  END IF;
  IF NOT FOUND THEN RAISE EXCEPTION 'notice removed' USING ERRCODE='23514'; END IF;
  RETURN NEW;
END;
$$;
CREATE TRIGGER trg_notice_request BEFORE INSERT OR UPDATE OF notice_id ON send_request
  FOR EACH ROW EXECUTE FUNCTION guard_notice_send();
CREATE TRIGGER trg_notice_inbox BEFORE INSERT ON inbox_item
  FOR EACH ROW EXECUTE FUNCTION guard_notice_send();
CREATE TRIGGER trg_notice_delivery BEFORE INSERT ON delivery
  FOR EACH ROW WHEN (NEW.status IN ('PENDING','TEMP_FAILED','ACCEPTED','UNKNOWN'))
  EXECUTE FUNCTION guard_notice_send();
-- 삭제 전 시작한 전송의 접수 결과(UNKNOWN → ACCEPTED)는 기록할 수 있다.
CREATE TRIGGER trg_notice_retry BEFORE UPDATE ON delivery
  FOR EACH ROW WHEN (NEW.status IN ('PENDING','TEMP_FAILED') OR
    (OLD.status IN ('PENDING','TEMP_FAILED','SKIPPED') AND NEW.status IN ('UNKNOWN','ACCEPTED')))
  EXECUTE FUNCTION guard_notice_send();
CREATE TRIGGER trg_active_notice_attempt BEFORE INSERT ON delivery_attempt
  FOR EACH ROW WHEN (NEW.result<>'SKIPPED') EXECUTE FUNCTION guard_notice_send();

RESET search_path;
