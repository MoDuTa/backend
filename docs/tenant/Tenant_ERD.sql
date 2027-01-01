-- Tenant / 832abea + 연동 합의 / PostgreSQL
-- 빈 전용 스키마에서 1회 실행. Flyway 적용 시 자체 트랜잭션 사용.
CREATE SCHEMA IF NOT EXISTS central_tenant;
SET search_path = central_tenant, pg_catalog;

CREATE FUNCTION stamp_update() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  NEW.updated_at := clock_timestamp();
  RETURN NEW;
END;
$$;

CREATE TABLE tenant (
  tenant_id varchar(3) NOT NULL,
  tenant_name text NOT NULL,
  official_code text NOT NULL,
  south_latitude numeric(10,7) NOT NULL,
  west_longitude numeric(10,7) NOT NULL,
  north_latitude numeric(10,7) NOT NULL,
  east_longitude numeric(10,7) NOT NULL,
  operation_status varchar(32) NOT NULL,
  status_reason text,
  status_actor_role varchar(32),
  termination_type varchar(32),
  ended_at timestamptz,
  cleanup_completed_at timestamptz,
  deployment_status varchar(32) NOT NULL,
  current_deployment_job_id varchar(40),
  master_issuance_status varchar(32) NOT NULL,
  version bigint NOT NULL DEFAULT 1,
  info_change_no bigint NOT NULL DEFAULT 1,
  latest_status_change_no bigint NOT NULL DEFAULT 1,
  applied_status_change_no bigint NOT NULL DEFAULT 1,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_tenant PRIMARY KEY (tenant_id),
  CONSTRAINT ck_tenant_tenant_id CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000'),
  CONSTRAINT ck_tenant_operation_status CHECK (operation_status IN ('REGISTERED', 'READY', 'ACTIVE', 'PAUSED', 'ENDED')),
  CONSTRAINT ck_tenant_status_actor_role CHECK (status_actor_role IN ('CENTRAL_MASTER', 'TENANT_MASTER')),
  CONSTRAINT ck_tenant_termination_type CHECK (termination_type IN ('CANCEL_REGISTRATION', 'NORMAL')),
  CONSTRAINT ck_tenant_deployment_status CHECK (deployment_status IN ('WAITING', 'FAILED', 'COMPLETED')),
  CONSTRAINT ck_tenant_master_issuance_status CHECK (master_issuance_status IN ('NOT_ISSUED', 'UNKNOWN', 'ISSUED')),
  CONSTRAINT ck_tenant_version_range CHECK (version BETWEEN 0 AND 9007199254740991),
  CONSTRAINT ck_tenant_info_change_no_range CHECK (info_change_no BETWEEN 0 AND 9007199254740991),
  CONSTRAINT ck_tenant_latest_status_change_no_range CHECK (latest_status_change_no BETWEEN 0 AND 9007199254740991),
  CONSTRAINT ck_tenant_applied_status_change_no_range CHECK (applied_status_change_no BETWEEN 0 AND 9007199254740991),
  CONSTRAINT ck_tenant_bounds CHECK (south_latitude >= -90 AND north_latitude <= 90 AND south_latitude < north_latitude AND west_longitude >= -180 AND east_longitude <= 180 AND west_longitude < east_longitude),
  CONSTRAINT ck_tenant_identity CHECK (btrim(tenant_name) <> '' AND btrim(official_code) <> ''),
  CONSTRAINT ck_tenant_reason CHECK ((operation_status IN ('PAUSED','ENDED')) = (status_reason IS NOT NULL) AND (status_reason IS NULL) = (status_actor_role IS NULL)),
  CONSTRAINT ck_tenant_end CHECK ((operation_status='ENDED')=(ended_at IS NOT NULL) AND (ended_at IS NULL)=(termination_type IS NULL) AND (cleanup_completed_at IS NULL OR (ended_at IS NOT NULL AND cleanup_completed_at>=ended_at)) AND (termination_type IS DISTINCT FROM 'CANCEL_REGISTRATION' OR cleanup_completed_at IS NOT NULL)),
  CONSTRAINT ck_tenant_order CHECK (version>0 AND info_change_no>=1 AND latest_status_change_no>=applied_status_change_no AND applied_status_change_no>=1),
  CONSTRAINT ck_tenant_ready CHECK (operation_status NOT IN ('READY','ACTIVE','PAUSED') OR (deployment_status='COMPLETED' AND master_issuance_status='ISSUED')),
  CONSTRAINT ck_tenant_issue CHECK (master_issuance_status='NOT_ISSUED' OR operation_status='ENDED' OR deployment_status='COMPLETED')
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON tenant FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE tenant IS '번호별 현재 원본 · F-TNT-01, F-TNT-03, F-TNT-04, F-TNT-05, F-TNT-06, F-TNT-07, F-TNT-08, F-TNT-10, F-TNT-11, F-TNT-12, F-TNT-13, F-TNT-14, F-TNT-15, F-TNT-16, F-TNT-17, F-TNT-19 · D-TNT-02 · D-TNT-03 · D-TNT-04 · D-TNT-05 · D-TNT-18 · D-TNT-28 · D-TNT-29 · D-TNT-30 · D-TNT-33 · D-TNT-36 · D-TNT-39';
COMMENT ON COLUMN tenant.tenant_id IS '내부 지자체 번호';
COMMENT ON COLUMN tenant.tenant_name IS '표시 이름';
COMMENT ON COLUMN tenant.official_code IS '공식 행정 코드, 앞자리 보존';
COMMENT ON COLUMN tenant.south_latitude IS '남단 위도';
COMMENT ON COLUMN tenant.west_longitude IS '서단 경도';
COMMENT ON COLUMN tenant.north_latitude IS '북단 위도';
COMMENT ON COLUMN tenant.east_longitude IS '동단 경도';
COMMENT ON COLUMN tenant.operation_status IS '현재 운영 상태';
COMMENT ON COLUMN tenant.status_reason IS '중지·종료 사유';
COMMENT ON COLUMN tenant.status_actor_role IS '중지·종료를 요청한 역할';
COMMENT ON COLUMN tenant.termination_type IS '준비 이력에 따른 종료 유형';
COMMENT ON COLUMN tenant.ended_at IS '실제 종료 확정 시각';
COMMENT ON COLUMN tenant.cleanup_completed_at IS '정리 완료 시각, 철거와 별개';
COMMENT ON COLUMN tenant.deployment_status IS '현재 배포 결과 사본';
COMMENT ON COLUMN tenant.current_deployment_job_id IS '최초 배포 행 생성 후 같은 트랜잭션에서 연결';
COMMENT ON COLUMN tenant.master_issuance_status IS '발급 확인 상태';
COMMENT ON COLUMN tenant.version IS '상세 저장 충돌 감지';
COMMENT ON COLUMN tenant.info_change_no IS '이름·코드·영역 전파 순서';
COMMENT ON COLUMN tenant.latest_status_change_no IS '예약 포함 최신 변경 순서';
COMMENT ON COLUMN tenant.applied_status_change_no IS '실제 적용한 변경 번호';
COMMENT ON COLUMN tenant.created_at IS '생성 시각';
COMMENT ON COLUMN tenant.updated_at IS '최종 변경 시각';

CREATE TABLE infrastructure_job (
  job_id varchar(40) NOT NULL,
  tenant_id varchar(3) NOT NULL,
  job_type varchar(32) NOT NULL,
  status varchar(32) NOT NULL,
  requested_at timestamptz NOT NULL,
  checked_at timestamptz,
  failure_reason text,
  recovery_notified_at timestamptz,
  cancel_requested_at timestamptz,
  issuance_notice_at timestamptz,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_infrastructure_job PRIMARY KEY (job_id),
  CONSTRAINT ck_infrastructure_job_tenant_id CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000'),
  CONSTRAINT ck_infrastructure_job_job_type CHECK (job_type IN ('DEPLOY', 'TEARDOWN')),
  CONSTRAINT ck_infrastructure_job_status CHECK (status IN ('WAITING', 'FAILED', 'COMPLETED')),
  CONSTRAINT uq_infrastructure_job_scope UNIQUE (tenant_id,job_id),
  CONSTRAINT ck_infrastructure_job_deploy_only CHECK (job_type='DEPLOY' OR (recovery_notified_at IS NULL AND cancel_requested_at IS NULL)),
  CONSTRAINT ck_infrastructure_job_notice CHECK (issuance_notice_at IS NULL OR (job_type='DEPLOY' AND status='COMPLETED' AND issuance_notice_at>=requested_at)),
  CONSTRAINT ck_infrastructure_job_result CHECK ((status='WAITING')=(checked_at IS NULL) AND (status='FAILED')=(failure_reason IS NOT NULL))
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON infrastructure_job FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE infrastructure_job IS '배포·철거 시도별 원본 · F-TNT-01, F-TNT-08, F-TNT-12, F-TNT-15, F-TNT-16, F-TNT-17, F-TNT-19 · D-TNT-33 · D-TNT-35 · D-TNT-40 · D-TNT-49';
COMMENT ON COLUMN infrastructure_job.job_id IS '인프라와 대조하는 작업 번호';
COMMENT ON COLUMN infrastructure_job.tenant_id IS '작업 관할';
COMMENT ON COLUMN infrastructure_job.job_type IS '인프라 작업 종류';
COMMENT ON COLUMN infrastructure_job.status IS '결과';
COMMENT ON COLUMN infrastructure_job.requested_at IS '요청 생성';
COMMENT ON COLUMN infrastructure_job.checked_at IS '결과 확인';
COMMENT ON COLUMN infrastructure_job.failure_reason IS '실패 근거';
COMMENT ON COLUMN infrastructure_job.recovery_notified_at IS '해당 배포에서 처음 수신한 EV-INF-02의 장애 해소 시각(recoveredAt). 실패 결과보다 먼저 와도 보관';
COMMENT ON COLUMN infrastructure_job.cancel_requested_at IS '해당 배포의 첫 중단 요청 시각. 중단 회신 전에도 재배포 차단';
COMMENT ON COLUMN infrastructure_job.issuance_notice_at IS 'EV-TNT-05 최초 발송 요청 시각. 발송 재시도로 갱신하지 않음';
COMMENT ON COLUMN infrastructure_job.created_at IS '생성 시각';
COMMENT ON COLUMN infrastructure_job.updated_at IS '최종 변경 시각';
COMMENT ON CONSTRAINT uq_infrastructure_job_scope ON infrastructure_job IS 'D 33 · 구현 제안 · 같은 지역의 작업 참조';

CREATE TABLE activation_request (
  request_id varchar(40) NOT NULL,
  tenant_id varchar(3) NOT NULL,
  request_type varchar(32) NOT NULL,
  status varchar(32) NOT NULL,
  reason text NOT NULL,
  submitted_by varchar(40) NOT NULL,
  submitted_at timestamptz NOT NULL,
  is_policy_ready boolean NOT NULL,
  pass_count integer NOT NULL,
  return_station_count integer NOT NULL,
  rentable_station_count integer NOT NULL,
  driver_count integer NOT NULL,
  migration_check varchar(32) NOT NULL,
  migration_reason text,
  policy_source_revision bigint,
  import_version_id varchar(40),
  accepted_migration_check varchar(32),
  accepted_source_revision bigint,
  accepted_import_version_id varchar(40),
  handled_by varchar(40),
  handled_at timestamptz,
  reject_reason text,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_activation_request PRIMARY KEY (request_id),
  CONSTRAINT ck_activation_request_tenant_id CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000'),
  CONSTRAINT ck_activation_request_request_type CHECK (request_type IN ('ACTIVATE', 'RESUME')),
  CONSTRAINT ck_activation_request_status CHECK (status IN ('PENDING', 'ACCEPTED', 'REJECTED', 'CANCELLED', 'INVALID')),
  CONSTRAINT ck_activation_request_pass_count_range CHECK (pass_count >= 0),
  CONSTRAINT ck_activation_request_return_station_count_range CHECK (return_station_count >= 0),
  CONSTRAINT ck_activation_request_rentable_station_count_range CHECK (rentable_station_count >= 0),
  CONSTRAINT ck_activation_request_driver_count_range CHECK (driver_count >= 0),
  CONSTRAINT ck_activation_request_migration_check CHECK (migration_check IN ('PASS', 'NOT_TARGET', 'SKIPPED')),
  CONSTRAINT uq_activation_request_scope UNIQUE (tenant_id,request_id),
  CONSTRAINT ck_activation_request_submitted CHECK (btrim(reason) <> ''),
  CONSTRAINT ck_activation_request_passed CHECK (is_policy_ready AND pass_count BETWEEN 1 AND 20 AND return_station_count>0 AND rentable_station_count>0 AND driver_count>0 AND (request_type='RESUME')=(migration_check='SKIPPED')),
  CONSTRAINT ck_activation_request_submission_import CHECK ((migration_check='PASS' AND policy_source_revision IS NOT NULL AND policy_source_revision BETWEEN 1 AND 9007199254740991 AND import_version_id IS NOT NULL AND btrim(import_version_id)<>'') OR (migration_check<>'PASS' AND policy_source_revision IS NULL AND import_version_id IS NULL)),
  CONSTRAINT ck_activation_request_acceptance_import CHECK ((status<>'ACCEPTED' AND num_nonnulls(accepted_migration_check,accepted_source_revision,accepted_import_version_id)=0) OR (status='ACCEPTED' AND accepted_migration_check IS NOT NULL AND accepted_migration_check IN ('PASS','NOT_TARGET','SKIPPED') AND (request_type='RESUME')=(accepted_migration_check='SKIPPED') AND ((accepted_migration_check='PASS' AND accepted_source_revision IS NOT NULL AND accepted_source_revision BETWEEN 1 AND 9007199254740991 AND accepted_import_version_id IS NOT NULL AND btrim(accepted_import_version_id)<>'' AND (migration_check<>'PASS' OR accepted_source_revision>policy_source_revision OR (accepted_source_revision=policy_source_revision AND accepted_import_version_id=import_version_id))) OR (accepted_migration_check<>'PASS' AND accepted_source_revision IS NULL AND accepted_import_version_id IS NULL)))),
  CONSTRAINT ck_activation_request_decision CHECK ((status='PENDING')=(handled_at IS NULL) AND (reject_reason IS NULL OR (status='REJECTED' AND btrim(reject_reason)<>'')) AND (status IN ('PENDING','INVALID'))=(handled_by IS NULL))
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON activation_request FOR EACH ROW EXECUTE FUNCTION stamp_update();
-- 제출 증빙을 수락 재점검 값으로 덮어쓰지 않는다.
CREATE FUNCTION keep_activation_evidence() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF (OLD.tenant_id,OLD.request_type,OLD.migration_check,OLD.policy_source_revision,OLD.import_version_id)
     IS DISTINCT FROM (NEW.tenant_id,NEW.request_type,NEW.migration_check,NEW.policy_source_revision,NEW.import_version_id)
     OR (OLD.status='ACCEPTED' AND (OLD.status,OLD.accepted_migration_check,OLD.accepted_source_revision,OLD.accepted_import_version_id)
     IS DISTINCT FROM (NEW.status,NEW.accepted_migration_check,NEW.accepted_source_revision,NEW.accepted_import_version_id))
  THEN RAISE EXCEPTION 'immutable activation evidence' USING ERRCODE='23514'; END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER trg_activation_evidence BEFORE UPDATE ON activation_request FOR EACH ROW EXECUTE FUNCTION keep_activation_evidence();
COMMENT ON TABLE activation_request IS '제출을 통과한 활성화·재개 요청 · F-TNT-03, F-TNT-04, F-TNT-08, F-TNT-09, F-TNT-19 · D-TNT-08 · D-TNT-09 · D-TNT-10 · D-TNT-19 · D-TNT-26 · D-TNT-42 · D-TNT-54';
COMMENT ON COLUMN activation_request.request_id IS '요청 번호';
COMMENT ON COLUMN activation_request.tenant_id IS '대상 지역';
COMMENT ON COLUMN activation_request.request_type IS '요청 종류';
COMMENT ON COLUMN activation_request.status IS '심사 상태';
COMMENT ON COLUMN activation_request.reason IS '제출 사유';
COMMENT ON COLUMN activation_request.submitted_by IS 'Account 신청자';
COMMENT ON COLUMN activation_request.submitted_at IS '제출 시각';
COMMENT ON COLUMN activation_request.is_policy_ready IS '운영 정책 존재 확인';
COMMENT ON COLUMN activation_request.pass_count IS '판매 상품 수';
COMMENT ON COLUMN activation_request.return_station_count IS '고정 비콘 운영 대여소 수';
COMMENT ON COLUMN activation_request.rentable_station_count IS '실제 대여 가능 지점 수';
COMMENT ON COLUMN activation_request.driver_count IS '사용 중 기사 계정 수';
COMMENT ON COLUMN activation_request.migration_check IS 'Integration 제출 직전 결과. 전환 지역의 PASS는 제출 수준(계정 사전 등록 완료, D-TNT-54) 통과';
COMMENT ON COLUMN activation_request.migration_reason IS '검증 근거. API-ITG-08 사유(남은 단계)';
COMMENT ON COLUMN activation_request.policy_source_revision IS '제출 당시 최신 확정 원본 차수';
COMMENT ON COLUMN activation_request.import_version_id IS '제출 당시 Policy 이관 확정 버전';
COMMENT ON COLUMN activation_request.accepted_migration_check IS '수락 직전 전환 판정. 전환 지역의 PASS는 이관 준비 완료';
COMMENT ON COLUMN activation_request.accepted_source_revision IS '수락 당시 최신 확정 원본 차수';
COMMENT ON COLUMN activation_request.accepted_import_version_id IS '수락 당시 Policy 이관 확정 버전';
COMMENT ON COLUMN activation_request.handled_by IS 'Account 처리자, 시스템 무효 시 없음';
COMMENT ON COLUMN activation_request.handled_at IS '처리 시각';
COMMENT ON COLUMN activation_request.reject_reason IS '반려 근거';
COMMENT ON COLUMN activation_request.created_at IS '생성 시각';
COMMENT ON COLUMN activation_request.updated_at IS '최종 변경 시각';
COMMENT ON CONSTRAINT uq_activation_request_scope ON activation_request IS 'D 08 · 구현 제안 · 요청과 이력의 관할 일치';

CREATE TABLE status_reservation (
  tenant_id varchar(3) NOT NULL,
  reservation_no bigint NOT NULL,
  previous_reservation_no bigint,
  target_status varchar(32) NOT NULL,
  status varchar(32) NOT NULL,
  effective_at timestamptz NOT NULL,
  requested_by varchar(40) NOT NULL,
  reason text NOT NULL,
  closed_change_no bigint,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_status_reservation PRIMARY KEY (tenant_id,reservation_no),
  CONSTRAINT ck_status_reservation_tenant_id CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000'),
  CONSTRAINT ck_status_reservation_reservation_no_range CHECK (reservation_no BETWEEN 0 AND 9007199254740991),
  CONSTRAINT ck_status_reservation_previous_reservation_no_range CHECK (previous_reservation_no BETWEEN 0 AND 9007199254740991),
  CONSTRAINT ck_status_reservation_target_status CHECK (target_status IN ('PAUSED', 'ENDED')),
  CONSTRAINT ck_status_reservation_status CHECK (status IN ('RESERVED', 'REPLACED', 'CANCELLED', 'APPLIED')),
  CONSTRAINT ck_status_reservation_closed_change_no_range CHECK (closed_change_no BETWEEN 0 AND 9007199254740991),
  CONSTRAINT uq_status_reservation_successor UNIQUE (tenant_id,previous_reservation_no),
  CONSTRAINT ck_status_reservation_prev CHECK (reservation_no>0 AND (previous_reservation_no IS NULL OR previous_reservation_no<reservation_no)),
  CONSTRAINT ck_status_reservation_closed CHECK ((status='RESERVED')=(closed_change_no IS NULL) AND closed_change_no>reservation_no)
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON status_reservation FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE status_reservation IS '중지·종료 예정의 한 세대 · F-TNT-05, F-TNT-06, F-TNT-08, F-TNT-14, F-TNT-19 · D-TNT-11 · D-TNT-30 · D-TNT-31 · D-TNT-45';
COMMENT ON COLUMN status_reservation.tenant_id IS '대상 지역';
COMMENT ON COLUMN status_reservation.reservation_no IS '등록·교체 당시 변경 번호';
COMMENT ON COLUMN status_reservation.previous_reservation_no IS '교체 전 예약 번호';
COMMENT ON COLUMN status_reservation.target_status IS '예정 상태';
COMMENT ON COLUMN status_reservation.status IS '예약 상태';
COMMENT ON COLUMN status_reservation.effective_at IS '예정 적용 시각';
COMMENT ON COLUMN status_reservation.requested_by IS 'Account 요청자';
COMMENT ON COLUMN status_reservation.reason IS '예약 사유';
COMMENT ON COLUMN status_reservation.closed_change_no IS '취소·교체·적용한 번호';
COMMENT ON COLUMN status_reservation.created_at IS '생성 시각';
COMMENT ON COLUMN status_reservation.updated_at IS '최종 변경 시각';
COMMENT ON CONSTRAINT uq_status_reservation_successor ON status_reservation IS 'D 11 · 구현 제안 · 직접 후속 최대 하나';

CREATE TABLE operation_history (
  history_id bigint GENERATED ALWAYS AS IDENTITY NOT NULL,
  tenant_id varchar(3) NOT NULL,
  operation_type varchar(32) NOT NULL,
  actor_role varchar(32) NOT NULL,
  actor_id varchar(40),
  request_id varchar(40),
  reservation_no bigint,
  job_id varchar(40),
  change_no bigint,
  info_change_no bigint,
  reason text,
  document_no text,
  received_on date,
  before_value jsonb,
  after_value jsonb,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_operation_history PRIMARY KEY (history_id),
  CONSTRAINT ck_operation_history_tenant_id CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000'),
  CONSTRAINT ck_operation_history_operation_type CHECK (operation_type IN ('REGISTER', 'SUBMIT', 'ACCEPT', 'REJECT', 'WITHDRAW', 'INVALIDATE', 'SCHEDULE', 'REPLACE', 'CANCEL', 'APPLY', 'EDIT', 'CORRECT', 'NAME_ALERT', 'ISSUE', 'PREPARE', 'CLEANUP', 'JOB_REQUEST', 'JOB_RESULT', 'ACK')),
  CONSTRAINT ck_operation_history_correction CHECK (operation_type NOT IN ('CORRECT','NAME_ALERT') OR (actor_role='SYSTEM' AND info_change_no IS NOT NULL AND info_change_no>1 AND reason IS NOT NULL AND btrim(reason)<>'')),
  CONSTRAINT ck_operation_history_actor_role CHECK (actor_role IN ('CENTRAL_MASTER', 'TENANT_MASTER', 'SYSTEM', 'ROOT')),
  CONSTRAINT ck_operation_history_reservation_no_range CHECK (reservation_no BETWEEN 0 AND 9007199254740991),
  CONSTRAINT ck_operation_history_change_no_range CHECK (change_no BETWEEN 0 AND 9007199254740991),
  CONSTRAINT ck_operation_history_info_change_no_range CHECK (info_change_no BETWEEN 0 AND 9007199254740991),
  CONSTRAINT uq_operation_history_scope UNIQUE (tenant_id,history_id),
  CONSTRAINT uq_operation_history_change UNIQUE (tenant_id,change_no),
  CONSTRAINT uq_operation_history_apply UNIQUE (tenant_id,history_id,change_no),
  CONSTRAINT ck_operation_history_actor CHECK ((actor_role='SYSTEM')=(actor_id IS NULL)),
  CONSTRAINT ck_operation_history_document CHECK ((document_no IS NULL)=(received_on IS NULL) AND (operation_type<>'REGISTER' OR document_no IS NOT NULL)),
  CONSTRAINT ck_operation_history_notice CHECK (actor_role<>'CENTRAL_MASTER' OR operation_type NOT IN ('SCHEDULE','REPLACE','CANCEL') OR document_no IS NOT NULL),
  CONSTRAINT ck_operation_history_links CHECK ((operation_type IN ('SUBMIT','ACCEPT','REJECT','WITHDRAW','INVALIDATE'))=(request_id IS NOT NULL) AND (operation_type IN ('SCHEDULE','REPLACE','CANCEL','APPLY'))=(reservation_no IS NOT NULL) AND (operation_type IN ('JOB_REQUEST','JOB_RESULT'))=(job_id IS NOT NULL)),
  CONSTRAINT ck_operation_history_event CHECK ((operation_type='CLEANUP' OR (operation_type IN ('REGISTER','PREPARE','ACCEPT','SCHEDULE','REPLACE','CANCEL','APPLY'))=(change_no IS NOT NULL)) AND (change_no IS NULL OR change_no>0))
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON operation_history FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE operation_history IS '감사 작업 한 건 · F-TNT-01, F-TNT-03, F-TNT-04, F-TNT-05, F-TNT-06, F-TNT-07, F-TNT-08, F-TNT-11, F-TNT-12, F-TNT-15, F-TNT-16, F-TNT-17, F-TNT-19, F-TNT-20 · D-TNT-02 · D-TNT-08 · D-TNT-11 · D-TNT-30 · D-TNT-31 · D-TNT-35 · D-TNT-45 · D-TNT-46 · D-TNT-48';
COMMENT ON COLUMN operation_history.history_id IS '내부 이력 키';
COMMENT ON COLUMN operation_history.tenant_id IS '대상 지역';
COMMENT ON COLUMN operation_history.operation_type IS '작업 종류';
COMMENT ON COLUMN operation_history.actor_role IS '수행 주체';
COMMENT ON COLUMN operation_history.actor_id IS 'Account 처리자, 시스템은 비움';
COMMENT ON COLUMN operation_history.request_id IS '활성화·재개 관련';
COMMENT ON COLUMN operation_history.reservation_no IS '예약 관련';
COMMENT ON COLUMN operation_history.job_id IS '인프라 관련';
COMMENT ON COLUMN operation_history.change_no IS '상태 변경 번호. 정리 완료는 지도에서 사라질 때만 부여';
COMMENT ON COLUMN operation_history.info_change_no IS '정보 변경 당시 번호';
COMMENT ON COLUMN operation_history.reason IS '사유';
COMMENT ON COLUMN operation_history.document_no IS '공문 번호';
COMMENT ON COLUMN operation_history.received_on IS '공문 접수일';
COMMENT ON COLUMN operation_history.before_value IS '작업 직전 상태 요약, 인적 정보 제외';
COMMENT ON COLUMN operation_history.after_value IS '작업 결과 요약, 자격 정보 제외';
COMMENT ON COLUMN operation_history.created_at IS '생성 시각';
COMMENT ON COLUMN operation_history.updated_at IS '최종 변경 시각';
COMMENT ON CONSTRAINT uq_operation_history_scope ON operation_history IS 'D 02 · 구현 제안 · 상세 관할 일치';
COMMENT ON CONSTRAINT uq_operation_history_change ON operation_history IS 'D 30 · 구현 제안 · 상태 전달 식별';
COMMENT ON CONSTRAINT uq_operation_history_apply ON operation_history IS 'D 30 · 구현 제안 · 적용 이력의 번호 일치';

CREATE TABLE operation_change_detail (
  history_id bigint NOT NULL,
  tenant_id varchar(3) NOT NULL,
  field_code varchar(32) NOT NULL,
  old_value jsonb NOT NULL,
  new_value jsonb NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_operation_change_detail PRIMARY KEY (history_id,field_code),
  CONSTRAINT ck_operation_change_detail_tenant_id CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000'),
  CONSTRAINT ck_operation_change_detail_field_code CHECK (field_code IN ('NAME', 'OFFICIAL_CODE', 'MAP_BOUNDS')),
  CONSTRAINT ck_operation_change_detail_changed CHECK (old_value<>new_value)
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON operation_change_detail FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE operation_change_detail IS '기본 정보 변경 항목 한 건 · F-TNT-07, F-TNT-08 · D-TNT-18 · D-TNT-29 · D-TNT-39';
COMMENT ON COLUMN operation_change_detail.history_id IS '상위 작업 번호';
COMMENT ON COLUMN operation_change_detail.tenant_id IS '대상 지역';
COMMENT ON COLUMN operation_change_detail.field_code IS '변경 필드';
COMMENT ON COLUMN operation_change_detail.old_value IS '변경 전 값 또는 영역 좌표';
COMMENT ON COLUMN operation_change_detail.new_value IS '변경 후 값 또는 영역 좌표';
COMMENT ON COLUMN operation_change_detail.created_at IS '생성 시각';
COMMENT ON COLUMN operation_change_detail.updated_at IS '최종 변경 시각';

CREATE TABLE status_history (
  history_id bigint NOT NULL,
  tenant_id varchar(3) NOT NULL,
  applied_no bigint NOT NULL,
  previous_applied_no bigint,
  operation_status varchar(32) NOT NULL,
  applied_at timestamptz NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_status_history PRIMARY KEY (history_id),
  CONSTRAINT ck_status_history_tenant_id CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000'),
  CONSTRAINT ck_status_history_applied_no_range CHECK (applied_no BETWEEN 0 AND 9007199254740991),
  CONSTRAINT ck_status_history_previous_applied_no_range CHECK (previous_applied_no BETWEEN 0 AND 9007199254740991),
  CONSTRAINT ck_status_history_operation_status CHECK (operation_status IN ('REGISTERED', 'READY', 'ACTIVE', 'PAUSED', 'ENDED')),
  CONSTRAINT uq_status_history_applied UNIQUE (tenant_id,applied_no),
  CONSTRAINT uq_status_history_chain UNIQUE (tenant_id,previous_applied_no),
  CONSTRAINT ck_status_history_chain CHECK ((applied_no=1)=(previous_applied_no IS NULL) AND previous_applied_no<applied_no AND (operation_status='REGISTERED')=(applied_no=1))
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON status_history FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE status_history IS '실제 전이 한 건 · F-TNT-01, F-TNT-04, F-TNT-11, F-TNT-12, F-TNT-14, F-TNT-18, F-TNT-19 · D-TNT-04 · D-TNT-30 · D-TNT-45 · D-TNT-47 · D-TNT-55';
COMMENT ON COLUMN status_history.history_id IS '적용 작업';
COMMENT ON COLUMN status_history.tenant_id IS '대상 지역';
COMMENT ON COLUMN status_history.applied_no IS '실제 적용 번호';
COMMENT ON COLUMN status_history.previous_applied_no IS '직전 실제 적용 번호';
COMMENT ON COLUMN status_history.operation_status IS '적용 결과';
COMMENT ON COLUMN status_history.applied_at IS '실제 확정 시각. 처음 ACTIVE가 된 행의 값이 서비스 개시 시각';
COMMENT ON COLUMN status_history.created_at IS '생성 시각';
COMMENT ON COLUMN status_history.updated_at IS '최종 변경 시각';
COMMENT ON CONSTRAINT uq_status_history_applied ON status_history IS 'D 30 · 구현 제안 · 적용 번호 복구';
COMMENT ON CONSTRAINT uq_status_history_chain ON status_history IS 'D 47 · 구현 제안 · 직전 기준 분기 방지';

CREATE TABLE status_delivery_ack (
  tenant_id varchar(3) NOT NULL,
  change_no bigint NOT NULL,
  event_id uuid NOT NULL,
  first_sent_at timestamptz,
  effective_at timestamptz,
  ack_at timestamptz,
  attempt_count integer NOT NULL DEFAULT 0,
  next_attempt_at timestamptz,
  alerted_at timestamptz,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_status_delivery_ack PRIMARY KEY (tenant_id,change_no),
  CONSTRAINT ck_status_delivery_ack_tenant_id CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000'),
  CONSTRAINT ck_status_delivery_ack_change_no_range CHECK (change_no BETWEEN 0 AND 9007199254740991),
  CONSTRAINT ck_status_delivery_ack_attempt_count_range CHECK (attempt_count >= 0)
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON status_delivery_ack FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE status_delivery_ack IS '지역 Rental 저장 확인 한 건 · F-TNT-19, F-TNT-20 · D-TNT-30 · D-TNT-46';
COMMENT ON COLUMN status_delivery_ack.tenant_id IS '대상 지역';
COMMENT ON COLUMN status_delivery_ack.change_no IS '전파한 변경 번호';
COMMENT ON COLUMN status_delivery_ack.event_id IS '최초 발행 이벤트 · 저장 회신까지 원본 보존';
COMMENT ON COLUMN status_delivery_ack.first_sent_at IS 'EV-TNT-02 최초 발행 성공 시각 · 운영 재전송 시에도 유지';
COMMENT ON COLUMN status_delivery_ack.effective_at IS '적용 기준 시각';
COMMENT ON COLUMN status_delivery_ack.ack_at IS 'EV-RNT-13 수신';
COMMENT ON COLUMN status_delivery_ack.attempt_count IS '재전송 횟수';
COMMENT ON COLUMN status_delivery_ack.next_attempt_at IS '차기 재전송';
COMMENT ON COLUMN status_delivery_ack.alerted_at IS 'ROOT 통보';
COMMENT ON COLUMN status_delivery_ack.created_at IS '생성 시각';
COMMENT ON COLUMN status_delivery_ack.updated_at IS '최종 변경 시각';

CREATE TABLE decommission_check_history (
  check_id bigint GENERATED ALWAYS AS IDENTITY NOT NULL,
  tenant_id varchar(3) NOT NULL,
  job_id varchar(40),
  check_type varchar(32) NOT NULL,
  target_key text NOT NULL,
  end_applied_no bigint,
  legacy_org_id varchar(40),
  migration_id varchar(40),
  handover_count bigint,
  list_version bigint,
  guidance_count bigint,
  is_handover_verified boolean,
  is_list_verified boolean,
  deadline_on date,
  status varchar(32) NOT NULL,
  evidence_ref text,
  checked_at timestamptz,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_decommission_check_history PRIMARY KEY (check_id),
  CONSTRAINT ck_decommission_check_history_tenant_id CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000'),
  CONSTRAINT ck_decommission_check_history_check_type CHECK (check_type IN ('HANDOVER', 'ACCOUNT_PROOF', 'PRESERVE', 'READBACK', 'MILEAGE', 'STATISTICS', 'GATEWAY', 'FINAL')),
  CONSTRAINT ck_decommission_check_history_status CHECK (status IN ('PENDING', 'PASS', 'FAIL')),
  CONSTRAINT ck_decommission_check_history_check CHECK ((status='PENDING')=(checked_at IS NULL) AND (status<>'PASS' OR evidence_ref IS NOT NULL)),
  CONSTRAINT ck_decommission_check_history_proof CHECK ((check_type<>'ACCOUNT_PROOF' AND num_nonnulls(end_applied_no,legacy_org_id,migration_id,handover_count,list_version,guidance_count,is_handover_verified,is_list_verified)=0) OR (check_type='ACCOUNT_PROOF' AND target_key='ACCOUNT' AND end_applied_no IS NOT NULL AND legacy_org_id IS NOT NULL AND btrim(legacy_org_id)<>'' AND migration_id IS NOT NULL AND btrim(migration_id)<>'' AND handover_count>=0 AND guidance_count>=0 AND list_version BETWEEN 1 AND 9007199254740991 AND (status<>'PASS' OR (is_handover_verified IS TRUE AND is_list_verified IS TRUE AND num_nonnulls(handover_count,list_version,guidance_count)=3)))),
  CONSTRAINT fk_decommission_check_history_status_history FOREIGN KEY (tenant_id,end_applied_no) REFERENCES status_history (tenant_id,applied_no) ON DELETE RESTRICT,
  CONSTRAINT ck_decommission_check_history_deadline CHECK (status<>'PASS' OR (btrim(evidence_ref)<>'' AND (check_type NOT IN ('MILEAGE','STATISTICS') OR (deadline_on IS NOT NULL AND ((check_type='MILEAGE' AND target_key='MILEAGE') OR (check_type='STATISTICS' AND target_key IN ('RENTAL','FIELD_OPS')))))))
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON decommission_check_history FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE decommission_check_history IS '철거 검증 항목별 시도 제안 · F-TNT-12, F-TNT-15 · D-TNT-35 · D-TNT-49';
COMMENT ON COLUMN decommission_check_history.end_applied_no IS '실제 종료 적용 번호';
COMMENT ON COLUMN decommission_check_history.legacy_org_id IS '기존 기관';
COMMENT ON COLUMN decommission_check_history.migration_id IS '이관 번호';
COMMENT ON COLUMN decommission_check_history.handover_count IS '인수 건수';
COMMENT ON COLUMN decommission_check_history.list_version IS '최신 안내 명단 버전';
COMMENT ON COLUMN decommission_check_history.guidance_count IS '안내 명단 고유 건수';
COMMENT ON COLUMN decommission_check_history.is_handover_verified IS '요청 집합·인수 증빙 일치 여부';
COMMENT ON COLUMN decommission_check_history.is_list_verified IS '명단 버전·건수 일치와 양쪽 검증 완료 여부';
CREATE INDEX ix_decommission_check_history_proof ON decommission_check_history (tenant_id,end_applied_no,legacy_org_id,migration_id,check_id DESC) WHERE check_type='ACCOUNT_PROOF';
COMMENT ON INDEX ix_decommission_check_history_proof IS 'D 49 · 종료 건·기관·이관별 최신 시도';
COMMENT ON COLUMN decommission_check_history.check_id IS '검증 착수 시 발급한 내부 순번';
COMMENT ON COLUMN decommission_check_history.tenant_id IS '원래 지역';
COMMENT ON COLUMN decommission_check_history.job_id IS '철거 작업 생성 후 연결';
COMMENT ON COLUMN decommission_check_history.check_type IS '검증 영역';
COMMENT ON COLUMN decommission_check_history.target_key IS '필수 마감 대조 대상은 MILEAGE·RENTAL, FIELD_OPS는 과거 증빙 이력에만 남음. 이관 결과는 종료 건·기관·이관·서비스·업무별 키, 그 외 서비스 또는 인스턴스';
COMMENT ON COLUMN decommission_check_history.deadline_on IS '대조 마감일';
COMMENT ON COLUMN decommission_check_history.status IS '검증 결과';
COMMENT ON COLUMN decommission_check_history.evidence_ref IS '증빙 참조';
COMMENT ON COLUMN decommission_check_history.checked_at IS '검증 완료';
COMMENT ON COLUMN decommission_check_history.created_at IS '생성 시각';
COMMENT ON COLUMN decommission_check_history.updated_at IS '최종 변경 시각';

-- #259 연동 설계. 기존 배포에는 #246·261·262에서 새 Flyway로 적용한다.
CREATE TABLE deployment_cancel_request (
  request_event_id uuid NOT NULL CONSTRAINT pk_deployment_cancel_request PRIMARY KEY,
  job_id varchar(40) NOT NULL REFERENCES infrastructure_job (job_id) ON DELETE RESTRICT,
  requested_at timestamptz NOT NULL,
  result varchar(32),
  failure_reason text,
  checked_at timestamptz,
  CONSTRAINT ck_cancel_outcome CHECK (
    (result IS NULL AND failure_reason IS NULL AND checked_at IS NULL)
    OR (result IS NOT NULL AND result IN ('CANCELLED','ALREADY_COMPLETED','ALREADY_FAILED','CANCEL_FAILED')
        AND checked_at IS NOT NULL))
);
CREATE INDEX ix_cancel_job ON deployment_cancel_request (job_id,requested_at);
COMMENT ON TABLE deployment_cancel_request IS '배포 중단 요청과 최초 결과 · F-TNT-19 운영 중지·종료 예정 적용 · D-TNT-59';
COMMENT ON COLUMN deployment_cancel_request.request_event_id IS 'EV-TNT-07의 eventId';
COMMENT ON COLUMN deployment_cancel_request.job_id IS '대상 배포 작업';
COMMENT ON COLUMN deployment_cancel_request.requested_at IS '해당 중단 요청 시각';
COMMENT ON COLUMN deployment_cancel_request.result IS '최초 중단 결과';
COMMENT ON COLUMN deployment_cancel_request.failure_reason IS '최초 중단 결과의 사유';
COMMENT ON COLUMN deployment_cancel_request.checked_at IS '최초 결과 확인 시각';

-- F-TNT-12 정리 확인 · D-TNT-60. 종료 이력 하나에 갱신을 한 번만 선점한다.
CREATE TABLE rental_handover_check (
  history_id bigint NOT NULL,
  attempt_no bigint NOT NULL,
  attempt_started_at timestamptz NOT NULL,
  status varchar(32) NOT NULL,
  rental_checked_at timestamptz,
  verify_round integer,
  is_passed boolean,
  verified_at timestamptz,
  source_count integer,
  received_count integer,
  missing_count integer,
  mismatch_count integer,
  query_results jsonb,
  is_switched boolean,
  switched_at timestamptz,
  invalidated_at timestamptz,
  has_linked_rides boolean,
  has_viewable_rides boolean,
  tenant_id varchar(3) NOT NULL,
  end_applied_no bigint NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_rental_handover_check PRIMARY KEY (history_id),
  CONSTRAINT uq_rental_handover_check_end UNIQUE (tenant_id,end_applied_no),
  CONSTRAINT fk_rental_handover_check_history FOREIGN KEY (history_id) REFERENCES status_history (history_id) ON DELETE RESTRICT,
  CONSTRAINT ck_rental_check_attempt CHECK (attempt_no > 0 AND status IN ('CHECKING','CHECKED','NO_RECORD','MISMATCH','INVALID','FAILED')
    AND (status <> 'CHECKED' OR rental_checked_at IS NOT NULL)),
  CONSTRAINT ck_rental_check_snapshot CHECK (
    (rental_checked_at IS NULL AND num_nonnulls(verify_round,is_passed,verified_at,source_count,received_count,missing_count,
      mismatch_count,query_results,is_switched,switched_at,invalidated_at,has_linked_rides,has_viewable_rides)=0)
    OR (rental_checked_at IS NOT NULL AND num_nulls(verify_round,is_passed,verified_at,source_count,received_count,missing_count,
      mismatch_count,query_results,is_switched,has_linked_rides,has_viewable_rides)=0
      AND verify_round>0 AND verified_at<=rental_checked_at AND least(source_count,received_count,missing_count,mismatch_count)>=0
      AND (NOT is_passed OR (source_count=received_count AND missing_count=0 AND mismatch_count=0))
      AND (NOT has_viewable_rides OR has_linked_rides)
      AND jsonb_typeof(query_results)='object' AND query_results ?& ARRAY['citizen','tenantAdmin','centralAdmin']
      AND is_switched=(switched_at IS NOT NULL)
      AND (switched_at IS NULL OR (is_passed AND invalidated_at IS NULL AND switched_at BETWEEN verified_at AND rental_checked_at))
      AND (invalidated_at IS NULL OR (is_passed AND invalidated_at BETWEEN verified_at AND rental_checked_at))))
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON rental_handover_check FOR EACH ROW EXECUTE FUNCTION stamp_update();

CREATE FUNCTION guard_rental_check_scope() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF NOT EXISTS (SELECT FROM status_history h WHERE h.history_id=NEW.history_id
                 AND h.tenant_id=NEW.tenant_id AND h.applied_no=NEW.end_applied_no AND h.operation_status='ENDED')
     OR (TG_OP='UPDATE' AND NEW.history_id<>OLD.history_id) THEN
    RAISE EXCEPTION 'invalid rental handover scope' USING ERRCODE='23514';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER trg_rental_check_scope BEFORE INSERT OR UPDATE OF history_id,tenant_id,end_applied_no
  ON rental_handover_check FOR EACH ROW EXECUTE FUNCTION guard_rental_check_scope();

COMMENT ON TABLE rental_handover_check IS '중앙 Rental 인수 검증 확인 · F-TNT-12 정리 확인';
COMMENT ON COLUMN rental_handover_check.tenant_id IS '이전 지자체 번호';
COMMENT ON COLUMN rental_handover_check.end_applied_no IS '실제 종료 적용 번호';
COMMENT ON COLUMN rental_handover_check.created_at IS '생성 시각';
COMMENT ON COLUMN rental_handover_check.updated_at IS '갱신 시각';
COMMENT ON COLUMN rental_handover_check.history_id IS '실제 종료 적용 이력';
COMMENT ON COLUMN rental_handover_check.attempt_no IS '종료 건별 갱신 시도 번호';
COMMENT ON COLUMN rental_handover_check.attempt_started_at IS '최근 갱신 시작 시각';
COMMENT ON COLUMN rental_handover_check.status IS '최근 갱신 결과 또는 진행 상태';
COMMENT ON COLUMN rental_handover_check.rental_checked_at IS 'Tenant 마지막 정상 확인 시각';
COMMENT ON COLUMN rental_handover_check.verify_round IS '중앙 인수 검증 차수';
COMMENT ON COLUMN rental_handover_check.is_passed IS '검증 당시 통과 여부';
COMMENT ON COLUMN rental_handover_check.verified_at IS '중앙 인수 검증 시각';
COMMENT ON COLUMN rental_handover_check.source_count IS '원본 건수';
COMMENT ON COLUMN rental_handover_check.received_count IS '중앙 인수 건수';
COMMENT ON COLUMN rental_handover_check.missing_count IS '누락 건수';
COMMENT ON COLUMN rental_handover_check.mismatch_count IS '불일치 건수';
COMMENT ON COLUMN rental_handover_check.query_results IS '시민·지자체 관리자·중앙 관리자별 검증 건수와 성공 여부';
COMMENT ON COLUMN rental_handover_check.is_switched IS '조회 전환 여부';
COMMENT ON COLUMN rental_handover_check.switched_at IS '조회 전환 시각';
COMMENT ON COLUMN rental_handover_check.invalidated_at IS '검증 무효화 시각';
COMMENT ON COLUMN rental_handover_check.has_linked_rides IS '확인 당시 회원 연결 대여 존재 여부';
COMMENT ON COLUMN rental_handover_check.has_viewable_rides IS '확인 당시 시민 상세 조회 가능 대여 존재 여부';

-- 검증 완료 이벤트는 Pod별로 명세의 9개 필드만 허용한다. 시각 형식과 실제 관측은 수신 단계에서 대조한다.
CREATE FUNCTION valid_gateway_result(r jsonb, verification_type varchar) RETURNS boolean
LANGUAGE sql IMMUTABLE STRICT AS $$
  SELECT jsonb_typeof(r)='object'
    AND jsonb_typeof(r->'podUid')='string' AND r->>'podUid' ~ '^[^[:space:]]+$'
    AND jsonb_typeof(r->'configVersion')='string' AND r->>'configVersion' ~ '^[^[:space:]]+$'
    AND jsonb_typeof(r->'checkedAt')='string' AND btrim(r->>'checkedAt')<>''
    AND r - ARRAY['podUid','configVersion','checkedAt']::text[] =
      '{"regionalDetailStatus":410,"regionalForwardCount":0,"centralRouteVerified":true,"otherTenantsPassed":true}'::jsonb
      || CASE
           WHEN verification_type='WITH_HISTORY'
             THEN '{"centralDetailStatus":200,"centralResponseCode":null}'::jsonb
           WHEN verification_type IN ('ZERO_HISTORY','WITHDRAWN_ONLY','EXPIRED_ONLY')
             THEN '{"centralDetailStatus":404,"centralResponseCode":"RNT_RIDE_NOT_FOUND"}'::jsonb
           WHEN verification_type='NEVER_DEPLOYED'
             THEN '{"centralDetailStatus":409,"centralResponseCode":"RNT_DETAIL_NOT_SWITCHED"}'::jsonb
         END
$$;

CREATE TABLE gateway_evidence (
  gateway_check_id bigint GENERATED ALWAYS AS IDENTITY NOT NULL CONSTRAINT pk_gateway_evidence PRIMARY KEY,
  history_id bigint NOT NULL REFERENCES status_history (history_id) ON DELETE RESTRICT,
  verification_type varchar(32),
  verify_round bigint,
  observation_id text,
  deployment_evidence_id text,
  evidence_id text NOT NULL,
  gateway_results jsonb,
  verified_at timestamptz,
  invalidation_reason varchar(32),
  invalidated_at timestamptz,
  CONSTRAINT uq_gateway_evidence UNIQUE (history_id,evidence_id),
  CONSTRAINT ck_gateway_scope CHECK (
    evidence_id ~ '[^[:space:]]'
    AND (verify_round IS NULL OR verify_round BETWEEN 1 AND 9007199254740991)
    AND (verify_round IS NULL)=(verification_type IS NOT DISTINCT FROM 'NEVER_DEPLOYED')
    AND CASE WHEN verified_at IS NULL THEN
      -- EV-INF-05에는 유형과 대조 번호가 없다. 차수가 null일 때만 미배포로 구분한다.
      (verification_type IS NULL OR verification_type='NEVER_DEPLOYED')
      AND observation_id IS NULL AND deployment_evidence_id IS NULL
    ELSE
      verification_type IS NOT NULL AND observation_id IS NOT NULL AND observation_id ~ '[^[:space:]]'
      AND (deployment_evidence_id IS NOT NULL)=(verification_type='NEVER_DEPLOYED')
      AND (deployment_evidence_id IS NULL OR deployment_evidence_id ~ '[^[:space:]]')
    END),
  CONSTRAINT ck_gateway_invalidation CHECK (
    (invalidated_at IS NULL)=(invalidation_reason IS NULL)
    AND (invalidation_reason IS NULL OR invalidation_reason IN ('CONFIG_CHANGED','ROLLBACK','POD_REPLACED','HISTORY_ACCESS_CHANGED'))),
  CONSTRAINT ck_gateway_results CHECK (
    (verified_at IS NOT NULL OR invalidated_at IS NOT NULL)
    AND (verified_at IS NULL)=(gateway_results IS NULL)
    AND (gateway_results IS NULL OR (
      jsonb_typeof(gateway_results)='array' AND jsonb_array_length(gateway_results)=2
      AND valid_gateway_result(gateway_results->0, verification_type) IS TRUE
      AND valid_gateway_result(gateway_results->1, verification_type) IS TRUE
      AND gateway_results #>> '{0,configVersion}' = gateway_results #>> '{1,configVersion}'
      AND gateway_results #>> '{0,podUid}' <> gateway_results #>> '{1,podUid}')))
);
COMMENT ON TABLE gateway_evidence IS 'Gateway 검증과 무효화 · F-TNT-12 정리 확인 · D-TNT-60';
COMMENT ON COLUMN gateway_evidence.gateway_check_id IS '증빙 행 번호';
COMMENT ON COLUMN gateway_evidence.history_id IS '실제 종료 적용 이력';
COMMENT ON COLUMN gateway_evidence.verification_type IS '검증 유형, 실제 차수의 무효화 선도착 시 미상';
COMMENT ON COLUMN gateway_evidence.verify_round IS '중앙 인수 검증 차수, NEVER_DEPLOYED만 NULL';
COMMENT ON COLUMN gateway_evidence.observation_id IS '독립 관측 참조, 완료 시 필수';
COMMENT ON COLUMN gateway_evidence.deployment_evidence_id IS '미배포 증빙 참조, 미배포 완료 증빙에만 필수';
COMMENT ON COLUMN gateway_evidence.evidence_id IS '인프라 증빙 번호';
COMMENT ON COLUMN gateway_evidence.gateway_results IS '두 Pod별 지역 차단·유형별 중앙 응답·타 지역 검증';
COMMENT ON COLUMN gateway_evidence.verified_at IS '인프라 최종 확인 시각';
COMMENT ON COLUMN gateway_evidence.invalidation_reason IS '증빙 무효화 사유, HISTORY_ACCESS_CHANGED 포함';
COMMENT ON COLUMN gateway_evidence.invalidated_at IS '증빙 무효화 시각';

CREATE TABLE teardown_approval (
  approval_id bigint GENERATED ALWAYS AS IDENTITY NOT NULL CONSTRAINT pk_teardown_approval PRIMARY KEY,
  job_id varchar(40) NOT NULL REFERENCES infrastructure_job (job_id) ON DELETE RESTRICT,
  gateway_check_id bigint NOT NULL REFERENCES gateway_evidence (gateway_check_id) ON DELETE RESTRICT,
  approved_at timestamptz NOT NULL,
  CONSTRAINT uq_teardown_approval_evidence UNIQUE (gateway_check_id)
);
CREATE INDEX ix_teardown_approval_latest ON teardown_approval (job_id,approval_id DESC);
-- 발급한 번호는 다시 사용하지 않는다. 동일 종료 건의 재승인은 같은 작업 안에서만 한다.
CREATE UNIQUE INDEX uq_teardown_once ON infrastructure_job (tenant_id) WHERE job_type='TEARDOWN';
COMMENT ON TABLE teardown_approval IS '철거 승인 이력 · F-TNT-12 정리 확인 · D-TNT-60';
COMMENT ON COLUMN teardown_approval.approval_id IS '승인 순번';
COMMENT ON COLUMN teardown_approval.job_id IS '동일 종료 건의 철거 작업';
COMMENT ON COLUMN teardown_approval.gateway_check_id IS '승인한 검증 증빙';
COMMENT ON COLUMN teardown_approval.approved_at IS 'Tenant 승인 시각';

-- 중단 결과와 무효화는 한 번만 확정한다. 원본 이벤트의 식별자를 바꾸지 않는다.
CREATE FUNCTION guard_infra_record() RETURNS trigger LANGUAGE plpgsql
SET search_path=central_tenant,pg_catalog AS $$
BEGIN
  IF TG_TABLE_NAME='deployment_cancel_request' THEN
    IF TG_OP='UPDATE' AND (OLD.result IS NOT NULL OR
        (NEW.request_event_id,NEW.job_id,NEW.requested_at) IS DISTINCT FROM
        (OLD.request_event_id,OLD.job_id,OLD.requested_at))
    THEN RAISE EXCEPTION 'immutable cancellation' USING ERRCODE='23514'; END IF;
    IF NOT EXISTS (SELECT FROM infrastructure_job WHERE job_id=NEW.job_id AND job_type='DEPLOY')
    THEN RAISE EXCEPTION 'expected deployment' USING ERRCODE='23514'; END IF;
  ELSIF TG_TABLE_NAME='gateway_evidence' THEN
    IF TG_OP='UPDATE' AND (OLD.invalidated_at IS NOT NULL OR NEW.invalidated_at IS NULL OR
        (NEW.gateway_check_id,NEW.history_id,NEW.verification_type,NEW.verify_round,
         NEW.observation_id,NEW.deployment_evidence_id,NEW.evidence_id,NEW.gateway_results,NEW.verified_at)
        IS DISTINCT FROM
        (OLD.gateway_check_id,OLD.history_id,OLD.verification_type,OLD.verify_round,
         OLD.observation_id,OLD.deployment_evidence_id,OLD.evidence_id,OLD.gateway_results,OLD.verified_at))
    THEN RAISE EXCEPTION 'immutable evidence' USING ERRCODE='23514'; END IF;
    IF NOT EXISTS (SELECT FROM status_history WHERE history_id=NEW.history_id AND operation_status='ENDED')
    THEN RAISE EXCEPTION 'expected termination' USING ERRCODE='23514'; END IF;
  END IF;
  RETURN NEW;
END;
$$;
CREATE TRIGGER trg_guard_cancel BEFORE INSERT OR UPDATE ON deployment_cancel_request
  FOR EACH ROW EXECUTE FUNCTION guard_infra_record();
CREATE TRIGGER trg_guard_evidence BEFORE INSERT OR UPDATE ON gateway_evidence
  FOR EACH ROW EXECUTE FUNCTION guard_infra_record();

CREATE TABLE pending_preparation (
  tenant_id varchar(3) NOT NULL,
  event_id uuid NOT NULL,
  changed_at timestamptz NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_pending_preparation PRIMARY KEY (tenant_id),
  CONSTRAINT ck_pending_preparation_tenant_id CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000'),
  CONSTRAINT uq_pending_preparation_event UNIQUE (event_id)
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON pending_preparation FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE pending_preparation IS '배포 완료보다 먼저 온 EV-ACC-07 보류 · F-TNT-11, F-TNT-17 · D-TNT-04 · D-TNT-40';
COMMENT ON COLUMN pending_preparation.tenant_id IS '대상 지역';
COMMENT ON COLUMN pending_preparation.event_id IS '최초 변경 이벤트';
COMMENT ON COLUMN pending_preparation.changed_at IS '최초 비밀번호 변경 시각';
COMMENT ON COLUMN pending_preparation.created_at IS '생성 시각';
COMMENT ON COLUMN pending_preparation.updated_at IS '최종 변경 시각';
COMMENT ON CONSTRAINT uq_pending_preparation_event ON pending_preparation IS 'D 04 · 구현 제안 · 재수신 차단';

CREATE TABLE tenant_counter (
  counter_id integer NOT NULL,
  last_issued integer NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_tenant_counter PRIMARY KEY (counter_id),
  CONSTRAINT ck_tenant_counter_counter_id_range CHECK (counter_id >= 0),
  CONSTRAINT ck_tenant_counter_last_issued_range CHECK (last_issued >= 0),
  CONSTRAINT ck_tenant_counter_one CHECK (counter_id=1 AND last_issued<=999)
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON tenant_counter FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE tenant_counter IS '번호를 발급하는 잠금 행 · F-TNT-01 · D-TNT-02 · D-TNT-34';
COMMENT ON COLUMN tenant_counter.counter_id IS '발급기 키 1';
COMMENT ON COLUMN tenant_counter.last_issued IS '마지막 부여 번호, 최초 0';
COMMENT ON COLUMN tenant_counter.created_at IS '생성 시각';
COMMENT ON COLUMN tenant_counter.updated_at IS '최종 변경 시각';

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


ALTER TABLE tenant ADD CONSTRAINT fk_tenant_infrastructure_job FOREIGN KEY (tenant_id,current_deployment_job_id) REFERENCES infrastructure_job (tenant_id,job_id) ON DELETE RESTRICT;
ALTER TABLE infrastructure_job ADD CONSTRAINT fk_infrastructure_job_tenant FOREIGN KEY (tenant_id) REFERENCES tenant (tenant_id) ON DELETE RESTRICT;
ALTER TABLE activation_request ADD CONSTRAINT fk_activation_request_tenant FOREIGN KEY (tenant_id) REFERENCES tenant (tenant_id) ON DELETE RESTRICT;
ALTER TABLE status_reservation ADD CONSTRAINT fk_status_reservation_tenant FOREIGN KEY (tenant_id) REFERENCES tenant (tenant_id) ON DELETE RESTRICT;
ALTER TABLE status_reservation ADD CONSTRAINT fk_status_reservation_status_reservation FOREIGN KEY (tenant_id,previous_reservation_no) REFERENCES status_reservation (tenant_id,reservation_no) ON DELETE RESTRICT;
ALTER TABLE operation_history ADD CONSTRAINT fk_operation_history_tenant FOREIGN KEY (tenant_id) REFERENCES tenant (tenant_id) ON DELETE RESTRICT;
ALTER TABLE operation_history ADD CONSTRAINT fk_operation_history_activation_request FOREIGN KEY (tenant_id,request_id) REFERENCES activation_request (tenant_id,request_id) ON DELETE RESTRICT;
ALTER TABLE operation_history ADD CONSTRAINT fk_operation_history_status_reservation FOREIGN KEY (tenant_id,reservation_no) REFERENCES status_reservation (tenant_id,reservation_no) ON DELETE RESTRICT;
ALTER TABLE operation_history ADD CONSTRAINT fk_operation_history_infrastructure_job FOREIGN KEY (tenant_id,job_id) REFERENCES infrastructure_job (tenant_id,job_id) ON DELETE RESTRICT;
ALTER TABLE operation_change_detail ADD CONSTRAINT fk_operation_change_detail_operation_history FOREIGN KEY (tenant_id,history_id) REFERENCES operation_history (tenant_id,history_id) ON DELETE RESTRICT;
ALTER TABLE status_history ADD CONSTRAINT fk_status_history_operation_history FOREIGN KEY (tenant_id,history_id,applied_no) REFERENCES operation_history (tenant_id,history_id,change_no) ON DELETE RESTRICT;
ALTER TABLE status_history ADD CONSTRAINT fk_status_history_status_history FOREIGN KEY (tenant_id,previous_applied_no) REFERENCES status_history (tenant_id,applied_no) ON DELETE RESTRICT;
ALTER TABLE status_delivery_ack ADD CONSTRAINT fk_status_delivery_ack_operation_history FOREIGN KEY (tenant_id,change_no) REFERENCES operation_history (tenant_id,change_no) ON DELETE RESTRICT;
ALTER TABLE decommission_check_history ADD CONSTRAINT fk_decommission_check_history_tenant FOREIGN KEY (tenant_id) REFERENCES tenant (tenant_id) ON DELETE RESTRICT;
ALTER TABLE decommission_check_history ADD CONSTRAINT fk_decommission_check_history_infrastructure_job FOREIGN KEY (tenant_id,job_id) REFERENCES infrastructure_job (tenant_id,job_id) ON DELETE RESTRICT;
ALTER TABLE pending_preparation ADD CONSTRAINT fk_pending_preparation_tenant FOREIGN KEY (tenant_id) REFERENCES tenant (tenant_id) ON DELETE RESTRICT;

CREATE UNIQUE INDEX uq_tenant_name ON tenant (tenant_name) WHERE cleanup_completed_at IS NULL;
CREATE UNIQUE INDEX uq_tenant_code ON tenant (official_code) WHERE cleanup_completed_at IS NULL;

-- D-TNT-52. 한 작업의 최초 요청만 기록한다. Outbox 정리 후에도 작업 이력에 표식이 남는다.
CREATE FUNCTION record_issuance_notice() RETURNS trigger LANGUAGE plpgsql SET search_path=central_tenant,pg_catalog AS $$
DECLARE job_ref text := NEW.payload #>> '{params,jobId}';
BEGIN
  IF NEW.message_key IS DISTINCT FROM NEW.tenant_id||':'||job_ref
     OR NEW.payload->>'causeId' IS DISTINCT FROM NEW.message_key
     OR NEW.payload #>> '{params,tenantId}' IS DISTINCT FROM NEW.tenant_id
     OR NEW.payload->'targetRoles' IS DISTINCT FROM '["CENTRAL_MASTER"]'::jsonb
     OR (NEW.payload->>'occurredAt')::timestamptz IS DISTINCT FROM NEW.occurred_at
     OR (NEW.payload->>'validUntil')::timestamptz IS DISTINCT FROM NEW.occurred_at+interval '24 hours'
  THEN RAISE EXCEPTION 'invalid issuance notice' USING ERRCODE='23514'; END IF;
  PERFORM 1 FROM tenant WHERE tenant_id=NEW.tenant_id AND current_deployment_job_id=job_ref
    AND operation_status='REGISTERED' AND deployment_status='COMPLETED' AND master_issuance_status='NOT_ISSUED'
    FOR UPDATE;
  IF NOT FOUND THEN RAISE EXCEPTION 'not issuable' USING ERRCODE='23514'; END IF;
  UPDATE infrastructure_job SET issuance_notice_at=NEW.occurred_at
    WHERE tenant_id=NEW.tenant_id AND job_id=job_ref AND job_type='DEPLOY'
      AND status='COMPLETED' AND issuance_notice_at IS NULL;
  IF NOT FOUND THEN RAISE EXCEPTION 'duplicate or inactive deployment' USING ERRCODE='23514'; END IF;
  RETURN NEW;
END;
$$;
CREATE TRIGGER trg_issue_notice AFTER INSERT ON outbox_event FOR EACH ROW
  WHEN (NEW.event_type='EV-TNT-05') EXECUTE FUNCTION record_issuance_notice();

-- F-TNT-20 지역 대여 사본 저장 확인. 운영 재전송도 sent_at을 비우므로 성공 시점에 기록한다.
CREATE FUNCTION record_first_status_send() RETURNS trigger LANGUAGE plpgsql SET search_path=central_tenant,pg_catalog AS $$
BEGIN
  UPDATE status_delivery_ack SET first_sent_at=NEW.sent_at
    WHERE tenant_id=NEW.tenant_id AND event_id=NEW.event_id AND first_sent_at IS NULL;
  RETURN NEW;
END;
$$;
CREATE TRIGGER trg_first_status_send AFTER UPDATE OF sent_at ON outbox_event FOR EACH ROW
  WHEN (NEW.event_type='EV-TNT-02' AND NEW.status='SENT' AND NEW.sent_at IS NOT NULL)
  EXECUTE FUNCTION record_first_status_send();

-- 공통 보관 기한이 지나도 같은 이벤트 번호와 본문으로 다시 보낼 수 있어야 한다.
CREATE FUNCTION retain_unconfirmed_status() RETURNS trigger LANGUAGE plpgsql SET search_path=central_tenant,pg_catalog AS $$
BEGIN
  IF EXISTS (SELECT 1 FROM status_delivery_ack
             WHERE tenant_id=OLD.tenant_id AND event_id=OLD.event_id AND ack_at IS NULL)
  THEN RETURN NULL; END IF;
  RETURN OLD;
END;
$$;
CREATE TRIGGER trg_retain_unconfirmed_status BEFORE DELETE ON outbox_event FOR EACH ROW
  WHEN (OLD.event_type='EV-TNT-02' AND OLD.status='SENT')
  EXECUTE FUNCTION retain_unconfirmed_status();

CREATE FUNCTION keep_issuance_notice() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF OLD.issuance_notice_at IS NOT NULL AND NEW.issuance_notice_at IS DISTINCT FROM OLD.issuance_notice_at
  THEN RAISE EXCEPTION 'immutable issuance notice' USING ERRCODE='23514'; END IF;
  RETURN NEW;
END;
$$;
CREATE TRIGGER trg_keep_notice BEFORE UPDATE ON infrastructure_job FOR EACH ROW EXECUTE FUNCTION keep_issuance_notice();
COMMENT ON INDEX uq_tenant_name IS 'D 18 · 색인 제안 · 정리 전 이름 중복 차단';
COMMENT ON INDEX uq_tenant_code IS 'D 18 · 색인 제안 · 정리 전 공식 코드 중복 차단';
CREATE INDEX ix_infrastructure_job_waiting ON infrastructure_job (requested_at) WHERE status='WAITING';
COMMENT ON INDEX ix_infrastructure_job_waiting IS 'D 33 · 색인 제안 · 미회신 작업 복구';
CREATE UNIQUE INDEX uq_activation_request_open ON activation_request (tenant_id) WHERE status='PENDING';
CREATE INDEX ix_activation_request_list ON activation_request (tenant_id,submitted_at DESC);
COMMENT ON INDEX uq_activation_request_open IS 'D 08 · 색인 제안 · 대기 요청 최대 한 건';
COMMENT ON INDEX ix_activation_request_list IS 'D 08 · 색인 제안 · 최근 신청 목록';
CREATE UNIQUE INDEX uq_status_reservation_one ON status_reservation (tenant_id) WHERE status='RESERVED';
CREATE INDEX ix_status_reservation_due ON status_reservation (effective_at) WHERE status='RESERVED';
COMMENT ON INDEX uq_status_reservation_one IS 'D 11 · 색인 제안 · 지역당 유효 예약 한 건 제안';
COMMENT ON INDEX ix_status_reservation_due IS 'D 11 · 색인 제안 · 도래한 예정 선점';
CREATE UNIQUE INDEX uq_operation_history_register ON operation_history (tenant_id) WHERE operation_type='REGISTER';
CREATE INDEX ix_operation_history_recent ON operation_history (tenant_id,created_at DESC,history_id DESC);
CREATE UNIQUE INDEX uq_operation_history_once_apply ON operation_history (tenant_id,reservation_no) WHERE operation_type='APPLY';
COMMENT ON INDEX uq_operation_history_register IS 'D 02 · 색인 제안 · 최초 공문 한 건';
COMMENT ON INDEX ix_operation_history_recent IS 'D 02 · 색인 제안 · 지역별 시간순 감사';
COMMENT ON INDEX uq_operation_history_once_apply IS 'D 30·45 · F-TNT-19 · 예약 한 건은 한 번만 적용';
CREATE UNIQUE INDEX uq_operation_history_name_event ON operation_history (tenant_id,info_change_no,operation_type) WHERE operation_type IN ('CORRECT','NAME_ALERT');
COMMENT ON INDEX uq_operation_history_name_event IS 'D 48 · 정정 번호별 정정과 재발 경보 각각 한 번';
CREATE INDEX ix_status_delivery_ack_retry ON status_delivery_ack (next_attempt_at) WHERE ack_at IS NULL;
COMMENT ON INDEX ix_status_delivery_ack_retry IS 'D 46 · 색인 제안 · 미회신 대상만 탐색';
CREATE INDEX ix_decommission_check_history_last ON decommission_check_history (tenant_id,check_type,target_key,check_id DESC);
COMMENT ON INDEX ix_decommission_check_history_last IS 'D 49 · 색인 제안 · 대상별 마지막 시도';

-- F-TNT-15 E3 · D-TNT-48. 관할 검증과 공통 중복 기록 뒤 호출한다. 철거 완료도 같은 지자체 행을 잠근다.
CREATE FUNCTION apply_name_conflict(p_tenant_id varchar, p_info_no bigint, p_event_id uuid)
RETURNS text LANGUAGE plpgsql SET search_path=central_tenant,pg_catalog AS $$
DECLARE current_no bigint; action_code text;
BEGIN
  SELECT info_change_no INTO current_no FROM tenant WHERE tenant_id=p_tenant_id FOR UPDATE;
  IF NOT FOUND OR current_no IS DISTINCT FROM p_info_no OR EXISTS (
    SELECT FROM infrastructure_job WHERE tenant_id=p_tenant_id AND job_type='TEARDOWN' AND status='COMPLETED'
  ) THEN RETURN 'IGNORE'; END IF;

  IF NOT EXISTS (SELECT FROM processed_event WHERE event_id=p_event_id AND event_type='EV-STN-03') THEN
    RAISE EXCEPTION 'EV-STN-03 processing record required' USING ERRCODE='23514';
  END IF;

  IF EXISTS (SELECT FROM operation_history WHERE tenant_id=p_tenant_id
      AND info_change_no=current_no AND operation_type='CORRECT') THEN
    action_code := 'NAME_ALERT';
  ELSE
    UPDATE tenant SET info_change_no=current_no+1 WHERE tenant_id=p_tenant_id
      RETURNING info_change_no INTO current_no;
    action_code := 'CORRECT';
  END IF;
  INSERT INTO operation_history(tenant_id,operation_type,actor_role,info_change_no,reason)
    VALUES (p_tenant_id,action_code,'SYSTEM',current_no,'EV-STN-03 ' || p_event_id)
    ON CONFLICT (tenant_id,info_change_no,operation_type) WHERE operation_type IN ('CORRECT','NAME_ALERT') DO NOTHING;
  IF NOT FOUND THEN
    IF action_code='CORRECT' THEN RAISE EXCEPTION 'correction number reused' USING ERRCODE='23514'; END IF;
    RETURN 'IGNORE';
  END IF;
  RETURN action_code;
END;
$$;
COMMENT ON FUNCTION apply_name_conflict(varchar,bigint,uuid) IS 'D-TNT-48 · 공통 처리기의 EV-STN-03 기록과 정정·재발 이력, 아웃박스를 한 트랜잭션에서 처리';

-- 기존 직접 호출은 처리 기록을 직접 남긴다. 중복 기록과 지자체 잠금 순서는 공통 처리기와 같다.
CREATE OR REPLACE FUNCTION record_name_conflict(p_tenant_id varchar, p_info_no bigint, p_event_id uuid)
RETURNS text LANGUAGE plpgsql SET search_path=central_tenant,pg_catalog AS $$
BEGIN
  INSERT INTO processed_event(event_id,event_type,processed_at)
    SELECT p_event_id,'EV-STN-03',now() FROM tenant
    WHERE tenant_id=p_tenant_id AND info_change_no=p_info_no
      AND NOT EXISTS (SELECT FROM infrastructure_job WHERE tenant_id=p_tenant_id AND job_type='TEARDOWN' AND status='COMPLETED')
    ON CONFLICT (event_id) DO NOTHING;
  IF NOT FOUND THEN RETURN 'IGNORE'; END IF;
  RETURN apply_name_conflict(p_tenant_id,p_info_no,p_event_id);
END;
$$;
COMMENT ON FUNCTION record_name_conflict(varchar,bigint,uuid) IS 'CORRECT → EV-TNT-03, NAME_ALERT → EV-COM-01, IGNORE → 발행 없음';
CREATE INDEX ix_outbox_pending ON outbox_event (next_attempt_at) WHERE status='PENDING';
-- 작업 유형 교차 검증. 연결 FK는 지역도 함께 검증한다.
CREATE FUNCTION guard_job_type() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF TG_TABLE_NAME = 'infrastructure_job' THEN
    IF NEW.job_type <> OLD.job_type THEN RAISE EXCEPTION 'immutable job type' USING ERRCODE='23514'; END IF;
  ELSIF TG_TABLE_NAME = 'tenant' THEN
    IF NEW.current_deployment_job_id IS NOT NULL AND EXISTS
      (SELECT 1 FROM central_tenant.infrastructure_job WHERE job_id=NEW.current_deployment_job_id AND job_type<>'DEPLOY')
    THEN RAISE EXCEPTION 'expected deployment' USING ERRCODE='23514'; END IF;
  ELSE
    IF NEW.job_id IS NOT NULL AND EXISTS
      (SELECT 1 FROM central_tenant.infrastructure_job WHERE job_id=NEW.job_id AND job_type<>'TEARDOWN')
    THEN RAISE EXCEPTION 'expected teardown' USING ERRCODE='23514'; END IF;
  END IF;
  RETURN NEW;
END;
$$;
CREATE TRIGGER trg_job_kind BEFORE UPDATE OF job_type ON infrastructure_job FOR EACH ROW EXECUTE FUNCTION guard_job_type();
CREATE TRIGGER trg_deployment BEFORE INSERT OR UPDATE OF current_deployment_job_id ON tenant FOR EACH ROW EXECUTE FUNCTION guard_job_type();
CREATE TRIGGER trg_teardown BEFORE INSERT OR UPDATE OF job_id ON decommission_check_history FOR EACH ROW EXECUTE FUNCTION guard_job_type();

-- 정리 완료는 최초 활성화 여부와 별도다. 선택 및 지도 조회는 현재값에서 유도한다.
CREATE VIEW tenant_visibility AS
SELECT t.tenant_id, t.tenant_name, t.south_latitude,t.west_longitude,t.north_latitude,t.east_longitude,
       (t.operation_status='ACTIVE') AS is_selectable,
       (t.operation_status IN ('ACTIVE','PAUSED') OR
         (t.operation_status='ENDED' AND t.cleanup_completed_at IS NULL AND EXISTS
          (SELECT 1 FROM status_history h WHERE h.tenant_id=t.tenant_id AND h.operation_status='ACTIVE'))) AS is_visible
FROM tenant t;


INSERT INTO tenant_counter(counter_id,last_issued) VALUES(1,0);
CREATE FUNCTION allocate_tenant_id() RETURNS varchar LANGUAGE plpgsql SET search_path=central_tenant,pg_catalog AS $$
DECLARE issued integer;
BEGIN
  UPDATE tenant_counter SET last_issued=last_issued+1 WHERE counter_id=1 AND last_issued<999 RETURNING last_issued INTO issued;
  IF NOT FOUND THEN RAISE EXCEPTION 'tenant number exhausted or counter missing' USING ERRCODE='23514'; END IF;
  RETURN lpad(issued::text,3,'0');
END;
$$;
CREATE FUNCTION validate_transition() RETURNS trigger LANGUAGE plpgsql SET search_path=central_tenant,pg_catalog AS $$
DECLARE op text; target text;
BEGIN
  IF TG_TABLE_NAME='operation_history' THEN
    IF NEW.operation_type<>OLD.operation_type THEN RAISE EXCEPTION 'immutable operation' USING ERRCODE='23514'; END IF;
    IF OLD.operation_type IN ('CORRECT','NAME_ALERT') AND
       (OLD.tenant_id,OLD.info_change_no) IS DISTINCT FROM (NEW.tenant_id,NEW.info_change_no)
    THEN RAISE EXCEPTION 'immutable correction key' USING ERRCODE='23514'; END IF;
  ELSIF TG_TABLE_NAME='status_history' THEN
    SELECT h.operation_type,r.target_status INTO op,target FROM operation_history h
      LEFT JOIN status_reservation r USING(tenant_id,reservation_no)
      WHERE h.history_id=NEW.history_id AND h.tenant_id=NEW.tenant_id AND h.change_no=NEW.applied_no FOR SHARE OF h;
    IF op IS NULL OR NEW.operation_status IS DISTINCT FROM
      (CASE op WHEN 'REGISTER' THEN 'REGISTERED' WHEN 'PREPARE' THEN 'READY' WHEN 'ACCEPT' THEN 'ACTIVE' WHEN 'APPLY' THEN target END)
    THEN RAISE EXCEPTION 'invalid applied transition' USING ERRCODE='23514'; END IF;
  ELSE
    PERFORM 1 FROM operation_history WHERE tenant_id=NEW.tenant_id AND change_no=NEW.change_no
      AND operation_type IN ('SCHEDULE','REPLACE','CANCEL','ACCEPT','PREPARE','APPLY') FOR SHARE;
    IF NOT FOUND THEN RAISE EXCEPTION 'not an EV-TNT-02 operation' USING ERRCODE='23514'; END IF;
  END IF;
  RETURN NEW;
END;
$$;
CREATE TRIGGER trg_history_kind BEFORE UPDATE ON operation_history FOR EACH ROW EXECUTE FUNCTION validate_transition();
CREATE TRIGGER trg_apply BEFORE INSERT OR UPDATE ON status_history FOR EACH ROW EXECUTE FUNCTION validate_transition();
CREATE TRIGGER trg_ack BEFORE INSERT OR UPDATE ON status_delivery_ack FOR EACH ROW EXECUTE FUNCTION validate_transition();
-- F-TNT-16, F-TNT-17. 지자체를 잠근 뒤 그 지자체의 현재 배포 작업을 대조한다.
CREATE FUNCTION verify_deployment() RETURNS trigger LANGUAGE plpgsql SET search_path=central_tenant,pg_catalog AS $$
BEGIN
 IF TG_TABLE_NAME='tenant' THEN
   IF NEW.operation_status<>'ENDED' AND (NEW.deployment_status='COMPLETED' OR NEW.master_issuance_status<>'NOT_ISSUED')
      AND NOT EXISTS (SELECT FROM infrastructure_job j WHERE j.job_id=NEW.current_deployment_job_id
       AND j.tenant_id=NEW.tenant_id AND j.job_type='DEPLOY' AND j.status='COMPLETED' FOR SHARE)
   THEN RAISE EXCEPTION 'current deployment not complete' USING ERRCODE='23514'; END IF;
   IF TG_OP='UPDATE' AND NEW.operation_status='ENDED' AND NEW.master_issuance_status<>OLD.master_issuance_status
   THEN RAISE EXCEPTION 'ended' USING ERRCODE='23514'; END IF;
 ELSIF OLD.status='COMPLETED' AND NEW.status<>'COMPLETED' THEN
   RAISE EXCEPTION 'use new deployment job' USING ERRCODE='23514';
 END IF;
 RETURN NEW;
END;
$$;
CREATE TRIGGER trg_current_job BEFORE INSERT OR UPDATE ON tenant FOR EACH ROW EXECUTE FUNCTION verify_deployment();
CREATE TRIGGER trg_final_job BEFORE UPDATE ON infrastructure_job FOR EACH ROW EXECUTE FUNCTION verify_deployment();

CREATE FUNCTION check_reservation_apply() RETURNS trigger LANGUAGE plpgsql SET search_path=central_tenant,pg_catalog AS $$
BEGIN
 IF TG_TABLE_NAME='operation_history' THEN
   IF TG_OP='UPDATE' AND NEW.operation_type='APPLY' AND
       (OLD.tenant_id,OLD.reservation_no,OLD.change_no) IS DISTINCT FROM (NEW.tenant_id,NEW.reservation_no,NEW.change_no)
   THEN RAISE EXCEPTION 'immutable application' USING ERRCODE='23514'; END IF;
   IF NEW.operation_type='APPLY' AND NOT EXISTS(SELECT FROM status_reservation
     WHERE tenant_id=NEW.tenant_id AND reservation_no=NEW.reservation_no AND status='APPLIED'
       AND closed_change_no=NEW.change_no AND effective_at<=clock_timestamp() FOR SHARE)
   THEN RAISE EXCEPTION 'no matching applied reservation' USING ERRCODE='23514'; END IF;
 ELSE
   IF TG_OP='UPDATE' AND OLD.status<>'RESERVED' AND NEW IS DISTINCT FROM OLD THEN
     RAISE EXCEPTION 'closed reservation' USING ERRCODE='23514';
   END IF;
   IF NEW.status='APPLIED' AND (TG_OP='INSERT' OR NEW.effective_at>clock_timestamp()
       OR (NEW.tenant_id,NEW.reservation_no,NEW.target_status,NEW.effective_at) IS DISTINCT FROM
          (OLD.tenant_id,OLD.reservation_no,OLD.target_status,OLD.effective_at)
       OR NOT EXISTS (SELECT FROM tenant t WHERE t.tenant_id=NEW.tenant_id AND t.operation_status<>'ENDED'
         AND (NEW.target_status='ENDED' OR t.operation_status='ACTIVE')
         AND t.latest_status_change_no>=NEW.reservation_no AND NEW.closed_change_no=t.latest_status_change_no+1 FOR UPDATE))
   THEN RAISE EXCEPTION 'reservation no longer applicable' USING ERRCODE='23514'; END IF;
 END IF;
 RETURN NEW;
END;
$$;
CREATE TRIGGER trg_valid_apply BEFORE INSERT OR UPDATE ON operation_history FOR EACH ROW EXECUTE FUNCTION check_reservation_apply();
CREATE TRIGGER trg_valid_close BEFORE INSERT OR UPDATE ON status_reservation FOR EACH ROW EXECUTE FUNCTION check_reservation_apply();
CREATE FUNCTION verify_applied_bundle() RETURNS trigger LANGUAGE plpgsql SET search_path=central_tenant,pg_catalog AS $$
BEGIN
 IF NEW.status='APPLIED' AND NOT EXISTS (
 SELECT FROM operation_history o JOIN status_history h USING(tenant_id,history_id) JOIN tenant t USING(tenant_id)
 WHERE o.tenant_id=NEW.tenant_id AND o.reservation_no=NEW.reservation_no AND o.operation_type='APPLY'
 AND h.applied_no=NEW.closed_change_no AND h.operation_status=NEW.target_status
 AND t.applied_status_change_no=h.applied_no AND t.operation_status=h.operation_status)
 THEN RAISE EXCEPTION 'incomplete state application' USING ERRCODE='23514'; END IF;
 RETURN NULL;
END;
$$;
CREATE CONSTRAINT TRIGGER trg_bundle AFTER UPDATE ON status_reservation DEFERRABLE INITIALLY DEFERRED
FOR EACH ROW EXECUTE FUNCTION verify_applied_bundle();

-- F-TNT-12 정리 확인 · D-TNT-51. 인계와 경로 전환 등 다른 철거 조건은 별도 확인한다.
CREATE FUNCTION cutoffs_verified(area varchar) RETURNS boolean LANGUAGE sql
SET search_path=central_tenant,pg_catalog AS $$
 SELECT count(*) FILTER (
   WHERE h.status='PASS' AND h.deadline_on=(t.cleanup_completed_at AT TIME ZONE 'Asia/Seoul')::date
 )=2
 FROM tenant t
 CROSS JOIN (VALUES ('MILEAGE','MILEAGE'), ('STATISTICS','RENTAL')) AS n(kind,target)
 CROSS JOIN LATERAL (
   SELECT status,deadline_on FROM decommission_check_history
   WHERE tenant_id=t.tenant_id AND check_type=n.kind AND target_key=n.target
   ORDER BY check_id DESC LIMIT 1
 ) h
 WHERE t.tenant_id=area AND t.operation_status='ENDED' AND t.cleanup_completed_at IS NOT NULL;
$$;

-- F-TNT-12. 호출자가 양쪽의 지역·종료 번호와 전체 범위 집합을 먼저 확인한다.
-- 한 범위의 응답은 대조 후 폐기하고 검증 이력에는 요약과 증빙 참조만 남긴다.
-- 인수 당시 저장 결과 7종을 인정한다. WAITING과 NONE은 계정 등록·회원 이관 성공으로 세지 않는다.
CREATE FUNCTION account_proof_matches(regional jsonb,central jsonb) RETURNS boolean
LANGUAGE plpgsql SET search_path=central_tenant,pg_catalog AS $$
DECLARE n bigint;
BEGIN
 IF (jsonb_typeof(regional->'items')='array' AND jsonb_typeof(central->'items')='array'
   AND jsonb_typeof(regional->'legacyOrgId')='string' AND btrim(regional->>'legacyOrgId')<>''
   AND jsonb_typeof(regional->'migrationRef')='string' AND btrim(regional->>'migrationRef')<>''
   AND regional->'legacyOrgId'=central->'legacyOrgId' AND regional->'migrationRef'=central->'migrationRef'
   AND jsonb_typeof(regional->'totalCount')='string' AND regional->'totalCount'=central->'totalCount') IS NOT TRUE
 THEN RETURN false; END IF;
 n:=jsonb_array_length(regional->'items');
 IF n::text<>regional->>'totalCount' OR n<>jsonb_array_length(central->'items')
   OR n<>(SELECT count(DISTINCT x->>'accountRequestId') FROM jsonb_array_elements(regional->'items') x)
   OR n<>(SELECT count(DISTINCT x->>'accountRequestId') FROM jsonb_array_elements(central->'items') x)
 THEN RETURN false; END IF;
 RETURN NOT EXISTS (
   SELECT FROM jsonb_array_elements(regional->'items') l
   LEFT JOIN jsonb_array_elements(central->'items') c ON c->'accountRequestId'=l->'accountRequestId'
   WHERE (jsonb_typeof(l->'accountRequestId')='string' AND btrim(l->>'accountRequestId')<>''
     AND c->'isTakenOver'='true'::jsonb AND jsonb_typeof(c->'handoverRef')='string'
     AND btrim(c->>'handoverRef')<>'' AND l->'handoverRef'=c->'handoverRef'
     AND c->>'storedResult' IN ('WAITING','CREATED','LINKED','HELD','REJECTED','CLOSED','NONE')
     AND isfinite((l->>'receivedAt')::timestamptz) AND isfinite((l->>'lookupVerifiedAt')::timestamptz)
     AND (l->>'receivedAt')::timestamptz=(c->>'receivedAt')::timestamptz
     AND (l->>'lookupVerifiedAt')::timestamptz>=(l->>'receivedAt')::timestamptz) IS NOT TRUE);
EXCEPTION WHEN data_exception THEN RETURN false;
END $$;

CREATE FUNCTION guidance_matches(regional jsonb,central jsonb) RETURNS boolean
LANGUAGE sql IMMUTABLE AS $$
 SELECT (regional->'isVerified'='true'::jsonb AND central->'isVerified'='true'::jsonb
   AND jsonb_typeof(regional->'listVersion')='number' AND regional->'listVersion'=central->'listVersion'
   AND regional->>'listVersion' ~ '^[1-9][0-9]{0,15}$' AND regional->'listVersion'<='9007199254740991'::jsonb
   AND jsonb_typeof(regional->'totalCount')='string' AND regional->'totalCount'=central->'totalCount'
   AND regional->>'totalCount' ~ '^(0|[1-9][0-9]*)$') IS TRUE
$$;

CREATE FUNCTION check_proof_end() RETURNS trigger LANGUAGE plpgsql SET search_path=central_tenant,pg_catalog AS $$
BEGIN
 IF NOT EXISTS (SELECT FROM status_history h JOIN tenant t USING(tenant_id)
    WHERE h.tenant_id=NEW.tenant_id AND h.applied_no=NEW.end_applied_no AND h.operation_status='ENDED'
      AND t.applied_status_change_no=h.applied_no AND t.operation_status='ENDED' AND t.cleanup_completed_at IS NOT NULL)
 THEN RAISE EXCEPTION 'expected cleaned up termination' USING ERRCODE='23514'; END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER trg_proof_end BEFORE INSERT OR UPDATE ON decommission_check_history
 FOR EACH ROW WHEN (NEW.check_type='ACCOUNT_PROOF') EXECUTE FUNCTION check_proof_end();

CREATE FUNCTION guard_teardown_approval() RETURNS trigger LANGUAGE plpgsql
SET search_path=central_tenant,pg_catalog AS $$
BEGIN
  IF TG_OP='UPDATE' OR NOT EXISTS (
    SELECT FROM infrastructure_job j JOIN tenant t USING (tenant_id)
    JOIN status_history h ON h.tenant_id=t.tenant_id AND h.applied_no=t.applied_status_change_no
    JOIN gateway_evidence e ON e.history_id=h.history_id
    WHERE j.job_id=NEW.job_id AND j.job_type='TEARDOWN' AND j.status='WAITING'
      AND t.operation_status='ENDED' AND h.operation_status='ENDED' AND t.cleanup_completed_at IS NOT NULL
      AND e.gateway_check_id=NEW.gateway_check_id AND e.verified_at IS NOT NULL AND e.invalidated_at IS NULL
      AND EXISTS (SELECT FROM decommission_check_history c WHERE c.tenant_id=t.tenant_id
        AND c.job_id=j.job_id AND c.check_type='FINAL' AND c.status='PASS' AND c.evidence_ref=e.evidence_id)
    FOR SHARE OF j,t,e)
  THEN RAISE EXCEPTION 'expected current teardown and valid evidence' USING ERRCODE='23514'; END IF;
  RETURN NEW;
END;
$$;
CREATE TRIGGER trg_guard_approval BEFORE INSERT OR UPDATE ON teardown_approval
  FOR EACH ROW EXECUTE FUNCTION guard_teardown_approval();

-- 결과가 올 때까지 같은 eventId와 요청 시각을 보존한다.
CREATE UNIQUE INDEX uq_teardown_resend ON outbox_event (tenant_id,(payload->>'jobId'))
  WHERE event_type='EV-TNT-08';
CREATE FUNCTION retain_teardown_resend() RETURNS trigger LANGUAGE plpgsql
SET search_path=central_tenant,pg_catalog AS $$
BEGIN
  IF EXISTS (SELECT FROM infrastructure_job WHERE tenant_id=OLD.tenant_id
      AND job_id=OLD.payload->>'jobId' AND job_type='TEARDOWN' AND status='WAITING')
  THEN RETURN NULL; END IF;
  RETURN OLD;
END;
$$;
CREATE TRIGGER trg_retain_teardown_resend BEFORE DELETE ON outbox_event FOR EACH ROW
  WHEN (OLD.event_type='EV-TNT-08' AND OLD.status='SENT')
  EXECUTE FUNCTION retain_teardown_resend();

RESET search_path;
