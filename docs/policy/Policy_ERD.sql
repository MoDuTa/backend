-- Policy / 832abea + 기존 서비스 정책 이관 + 월별 운영시간(D-POL-12) / PostgreSQL
-- 빈 전용 스키마에서 1회 실행. Flyway 적용 시 자체 트랜잭션 사용.
CREATE SCHEMA IF NOT EXISTS central_policy;
SET search_path = central_policy, pg_catalog;

CREATE FUNCTION stamp_update() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  NEW.updated_at := clock_timestamp();
  RETURN NEW;
END;
$$;

CREATE TABLE tenant_snapshot (
  tenant_id varchar(3) NOT NULL,
  tenant_name text,
  info_change_no bigint,
  applied_no bigint,
  latest_no bigint,
  ended_at timestamptz,
  reconciled_at timestamptz,
  is_end_pending boolean NOT NULL DEFAULT false,
  scheduled_end_at timestamptz,
  is_import_open boolean NOT NULL DEFAULT false,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_tenant_snapshot PRIMARY KEY (tenant_id),
  CONSTRAINT ck_tenant_snapshot_tenant_id CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000'),
  CONSTRAINT ck_tenant_snapshot_info_change_no_range CHECK (info_change_no BETWEEN 0 AND 9007199254740991),
  CONSTRAINT ck_tenant_snapshot_applied_no_range CHECK (applied_no BETWEEN 0 AND 9007199254740991),
  CONSTRAINT ck_tenant_snapshot_latest_no_range CHECK (latest_no BETWEEN 0 AND 9007199254740991),
  CONSTRAINT ck_tenant_snapshot_name CHECK ((info_change_no IS NULL)=(tenant_name IS NULL)),
  CONSTRAINT ck_tenant_snapshot_order CHECK (latest_no>=applied_no AND (ended_at IS NULL OR applied_no IS NOT NULL) AND (reconciled_at IS NULL OR ended_at IS NOT NULL)),
  CONSTRAINT ck_tenant_snapshot_import_open CHECK (NOT is_import_open OR (applied_no IS NOT NULL AND applied_no>0 AND ended_at IS NULL AND NOT is_end_pending)),
  CONSTRAINT ck_tenant_snapshot_end_pending CHECK (NOT is_end_pending OR ended_at IS NULL)
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON tenant_snapshot FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE tenant_snapshot IS '지자체별 사본 및 종료 처리 지점 · F-POL-01, F-POL-03, F-POL-06, F-POL-10, F-POL-11, F-POL-13, F-POL-16 · D-POL-06 · D-POL-15 · D-POL-18';
COMMENT ON COLUMN tenant_snapshot.tenant_id IS 'Tenant 지역';
COMMENT ON COLUMN tenant_snapshot.tenant_name IS '사본 수신 전 비움';
COMMENT ON COLUMN tenant_snapshot.info_change_no IS '이름 버전';
COMMENT ON COLUMN tenant_snapshot.applied_no IS '실제 반영 번호';
COMMENT ON COLUMN tenant_snapshot.latest_no IS '예정 포함 최신 번호';
COMMENT ON COLUMN tenant_snapshot.ended_at IS '실제 종료 시각';
COMMENT ON COLUMN tenant_snapshot.reconciled_at IS '예약 취소 대조 완료';
COMMENT ON COLUMN tenant_snapshot.is_end_pending IS '종료는 확인했으나 실제 종료 시각 미확정. 예이면 그 번호의 예약 시행 기록을 보류(F-POL-13, F-POL-16 E3)';
COMMENT ON COLUMN tenant_snapshot.scheduled_end_at IS '유효한 종료 예정의 적용 시각. 없으면 NULL(F-POL-16)';
COMMENT ON COLUMN tenant_snapshot.is_import_open IS '실제 READY 반영 후에만 초안 접수·검토 허용. 확정에는 F-TNT-14 별도 판정';
COMMENT ON COLUMN tenant_snapshot.created_at IS '생성 시각';
COMMENT ON COLUMN tenant_snapshot.updated_at IS '최종 변경 시각';

CREATE TABLE document_version (
  version_id varchar(40) NOT NULL,
  tenant_id varchar(3),
  document_type varchar(32) NOT NULL,
  change_kind varchar(32) NOT NULL,
  body text NOT NULL,
  summary text NOT NULL,
  registered_by varchar(40),
  reservation_id varchar(40),
  direct_changes jsonb, -- F-POL-08 상품별 직접 변경 필드는 directProductFields에 상품 코드별로 보관한다.
  previous_version_id varchar(40),
  effective_at timestamptz NOT NULL,
  recorded_status varchar(32) NOT NULL,
  cancelled_at timestamptz,
  cancel_reason text,
  change_no bigint NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_document_version PRIMARY KEY (version_id),
  CONSTRAINT ck_document_version_tenant_id CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000'),
  CONSTRAINT ck_document_version_document_type CHECK (document_type IN ('TERMS', 'LOCAL')),
  CONSTRAINT ck_document_version_change_kind CHECK (change_kind IN ('INITIAL', 'GENERAL', 'ADVERSE')),
  CONSTRAINT ck_document_version_recorded_status CHECK (recorded_status IN ('PLANNED', 'ACTIVE', 'PAST', 'CANCELLED')),
  CONSTRAINT ck_document_version_change_no_range CHECK (change_no BETWEEN 1 AND 9007199254740991),
  CONSTRAINT uq_document_version_scope UNIQUE (tenant_id,version_id),
  CONSTRAINT ck_document_version_local CHECK ((document_type='LOCAL')=(tenant_id IS NOT NULL)),
  CONSTRAINT ck_document_version_cancel CHECK ((recorded_status='CANCELLED')=(cancelled_at IS NOT NULL) AND (cancelled_at IS NULL)=(cancel_reason IS NULL)),
  CONSTRAINT ck_document_version_self CHECK (previous_version_id IS DISTINCT FROM version_id),
  CONSTRAINT ck_document_version_plan CHECK (recorded_status<>'PLANNED' OR reservation_id IS NOT NULL)
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON document_version FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE document_version IS '원문과 시행 시점별 불변 버전 · F-POL-01, F-POL-02, F-POL-03, F-POL-04, F-POL-05, F-POL-06, F-POL-07, F-POL-08, F-POL-09, F-POL-10, F-POL-11, F-POL-13, F-POL-14, F-POL-16 · D-POL-01 · D-POL-04 · D-POL-05 · D-POL-06 · D-POL-11 · D-POL-12 · D-POL-13 · D-POL-17 · D-POL-18';
COMMENT ON COLUMN document_version.version_id IS '버전 식별자';
COMMENT ON COLUMN document_version.tenant_id IS '지자체 정책에만 존재';
COMMENT ON COLUMN document_version.document_type IS '대상';
COMMENT ON COLUMN document_version.change_kind IS '고지 분류';
COMMENT ON COLUMN document_version.body IS '당시 원문';
COMMENT ON COLUMN document_version.summary IS '변경 요약';
COMMENT ON COLUMN document_version.registered_by IS 'Account 등록자, 기본 정책은 시스템';
COMMENT ON COLUMN document_version.reservation_id IS '예약 세대 묶음, 즉시 시행 시 생략 가능';
COMMENT ON COLUMN document_version.direct_changes IS '재계산할 직접 변경 항목';
COMMENT ON COLUMN document_version.previous_version_id IS '교체·재계산 이전 원문';
COMMENT ON COLUMN document_version.effective_at IS '시행 기준';
COMMENT ON COLUMN document_version.recorded_status IS '마지막 처리 상태, 현재 판정은 시간 기준';
COMMENT ON COLUMN document_version.cancelled_at IS '취소 처리 기록';
COMMENT ON COLUMN document_version.cancel_reason IS '철회·교체·종료 근거';
COMMENT ON COLUMN document_version.change_no IS '버전 등록 순서. 재계산 후 제공 순서는 version_order에서 조회';
COMMENT ON COLUMN document_version.created_at IS '생성 시각';
COMMENT ON COLUMN document_version.updated_at IS '최종 변경 시각';
COMMENT ON CONSTRAINT uq_document_version_scope ON document_version IS 'D 01 · 구현 제안 · 요금·상품의 관할 일치';

-- D-POL-12 신규 대여 월별 운영시간과 휴무. 월 오름차순으로 보관해 같은 달을 중복 지정하지 않는다.
CREATE FUNCTION valid_monthly_operating_hours(hours jsonb) RETURNS boolean
LANGUAGE plpgsql IMMUTABLE STRICT SET search_path = pg_catalog AS $$
DECLARE
  slot jsonb;
  previous_month integer := 0;
BEGIN
  IF jsonb_typeof(hours) <> 'array' THEN RETURN false; END IF;
  IF jsonb_array_length(hours) > 12 THEN RETURN false; END IF;
  FOR slot IN SELECT value FROM jsonb_array_elements(hours) LOOP
    IF jsonb_typeof(slot) <> 'object' THEN RETURN false; END IF;
    IF jsonb_typeof(slot->'month') IS DISTINCT FROM 'number'
       OR slot->>'month' !~ '^([1-9]|1[0-2])$' THEN
      RETURN false;
    END IF;
    IF slot ? 'isClosed' THEN
      IF slot - 'month' <> '{"isClosed":true}'::jsonb THEN RETURN false; END IF;
    ELSIF slot - ARRAY['month', 'startTime', 'endTime'] <> '{}'::jsonb
       OR jsonb_typeof(slot->'startTime') IS DISTINCT FROM 'string'
       OR jsonb_typeof(slot->'endTime') IS DISTINCT FROM 'string'
       OR slot->>'startTime' !~ '^([01][0-9]|2[0-3]):[0-5][0-9]$'
       OR slot->>'endTime' !~ '^(([01][0-9]|2[0-3]):[0-5][0-9]|24:00)$'
       OR slot->>'startTime' = slot->>'endTime' THEN
      RETURN false;
    END IF;
    IF (slot->>'month')::integer <= previous_month THEN RETURN false; END IF;
    previous_month := (slot->>'month')::integer;
  END LOOP;
  RETURN true;
END;
$$;

CREATE TABLE operating_rule (
  version_id varchar(40) NOT NULL,
  tenant_id varchar(3) NOT NULL,
  charge_unit_minutes integer,
  unit_fee integer,
  grace_minutes integer,
  fee_cap integer,
  theft_hours integer NOT NULL DEFAULT 4,
  loss_hours integer NOT NULL DEFAULT 24,
  refund_days integer,
  refund_type varchar(32),
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  monthly_operating_hours jsonb NOT NULL DEFAULT '[]'::jsonb,
  CONSTRAINT pk_operating_rule PRIMARY KEY (version_id),
  CONSTRAINT ck_operating_rule_tenant_id CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000'),
  CONSTRAINT ck_operating_rule_charge_unit_minutes_range CHECK (charge_unit_minutes >= 0),
  CONSTRAINT ck_operating_rule_unit_fee_range CHECK (unit_fee >= 0),
  CONSTRAINT ck_operating_rule_grace_minutes_range CHECK (grace_minutes >= 0),
  CONSTRAINT ck_operating_rule_fee_cap_range CHECK (fee_cap >= 0),
  CONSTRAINT ck_operating_rule_theft_hours_range CHECK (theft_hours >= 0),
  CONSTRAINT ck_operating_rule_loss_hours_range CHECK (loss_hours >= 0),
  CONSTRAINT ck_operating_rule_refund_days_range CHECK (refund_days >= 0),
  CONSTRAINT ck_operating_rule_refund_type CHECK (refund_type IN ('NONE', 'PRORATED')),
  CONSTRAINT uq_operating_rule_scope UNIQUE (tenant_id,version_id),
  CONSTRAINT ck_operating_rule_limits CHECK ((charge_unit_minutes IS NULL OR charge_unit_minutes>0) AND theft_hours>0 AND loss_hours BETWEEN 1 AND 72),
  CONSTRAINT ck_operating_rule_fee_items CHECK (num_nonnulls(charge_unit_minutes,unit_fee,grace_minutes) IN (0,3)),
  CONSTRAINT ck_operating_rule_refund CHECK ((refund_days IS NULL)=(refund_type IS NULL)),
  CONSTRAINT ck_operating_rule_monthly_hours CHECK (valid_monthly_operating_hours(monthly_operating_hours))
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON operating_rule FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE operating_rule IS '정책별 수치 규칙과 월별 운영시간 · F-POL-01, F-POL-02, F-POL-06, F-POL-07, F-POL-08, F-POL-10, F-POL-11, F-POL-14, F-POL-17 · D-POL-04 · D-POL-08 · D-POL-12 · D-POL-13 · D-POL-18';
COMMENT ON COLUMN operating_rule.version_id IS '원문 버전';
COMMENT ON COLUMN operating_rule.tenant_id IS '관할';
COMMENT ON COLUMN operating_rule.charge_unit_minutes IS '과금 단위 분';
COMMENT ON COLUMN operating_rule.unit_fee IS '단위 요금 원';
COMMENT ON COLUMN operating_rule.grace_minutes IS '유예 분';
COMMENT ON COLUMN operating_rule.fee_cap IS '대여당 상한(원). NULL은 제한 없음, 0은 상한 0원';
COMMENT ON COLUMN operating_rule.theft_hours IS '도난 기준 시간';
COMMENT ON COLUMN operating_rule.loss_hours IS '분실 기준 시간';
COMMENT ON COLUMN operating_rule.refund_days IS '미사용 환불 기한 일, 기본 정책 없음';
COMMENT ON COLUMN operating_rule.refund_type IS '사용 후 부분환불';
COMMENT ON COLUMN operating_rule.created_at IS '생성 시각';
COMMENT ON COLUMN operating_rule.updated_at IS '최종 변경 시각';
COMMENT ON COLUMN operating_rule.monthly_operating_hours IS '신규 대여 월별 운영시간·휴무. 한국 시간, 시작 포함·종료 제외, isClosed=true는 해당 월 휴무, 미설정 월은 24시간 운영';
COMMENT ON CONSTRAINT uq_operating_rule_scope ON operating_rule IS 'D 04 · 구현 제안 · 상품과 정책의 지역 일치';

CREATE TABLE pass_product (
  version_id varchar(40) NOT NULL,
  tenant_id varchar(3) NOT NULL,
  product_code varchar(40) NOT NULL,
  product_name varchar(100) NOT NULL,
  product_type varchar(64) NOT NULL,
  price integer NOT NULL,
  ride_minutes integer NOT NULL,
  validity_days integer NOT NULL,
  sale_status varchar(32) NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_pass_product PRIMARY KEY (version_id,product_code),
  CONSTRAINT ck_pass_product_tenant_id CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000'),
  CONSTRAINT ck_pass_product_product_type CHECK (product_type ~ '^[A-Z][A-Z0-9_]*$'),
  CONSTRAINT ck_pass_product_price_range CHECK (price >= 0),
  CONSTRAINT ck_pass_product_ride_minutes_range CHECK (ride_minutes >= 0),
  CONSTRAINT ck_pass_product_validity_days_range CHECK (validity_days >= 0),
  CONSTRAINT ck_pass_product_sale_status CHECK (sale_status IN ('SELLING', 'STOPPED')),
  CONSTRAINT ck_pass_product_length CHECK (ride_minutes>0 AND validity_days>0)
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON pass_product FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE pass_product IS '정책 버전 속 상품 한 종 · F-POL-02, F-POL-06, F-POL-07, F-POL-08, F-POL-10, F-POL-11, F-POL-14 · D-POL-04 · D-POL-08 · D-POL-12 · D-POL-19';
COMMENT ON COLUMN pass_product.version_id IS '적용 버전';
COMMENT ON COLUMN pass_product.tenant_id IS '관할';
COMMENT ON COLUMN pass_product.product_code IS '버전 내 상품 코드';
COMMENT ON COLUMN pass_product.product_name IS '판매명';
COMMENT ON COLUMN pass_product.product_type IS '상품 종류, 정책 상품 코드 사전 연동';
COMMENT ON COLUMN pass_product.price IS '판매가 원';
COMMENT ON COLUMN pass_product.ride_minutes IS '회당 이용 분';
COMMENT ON COLUMN pass_product.validity_days IS '기간 일수, 시작은 Billing 판정';
COMMENT ON COLUMN pass_product.sale_status IS '판매 상태';
COMMENT ON COLUMN pass_product.created_at IS '생성 시각';
COMMENT ON COLUMN pass_product.updated_at IS '최종 변경 시각';

CREATE TABLE policy_change (
  change_id varchar(40) NOT NULL,
  tenant_id varchar(3),
  version_id varchar(40) NOT NULL,
  change_no bigint NOT NULL,
  action varchar(32) NOT NULL,
  actor_id varchar(40),
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_policy_change PRIMARY KEY (change_id),
  CONSTRAINT ck_policy_change_tenant_id CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000'),
  CONSTRAINT ck_policy_change_change_no_range CHECK (change_no BETWEEN 1 AND 9007199254740991),
  CONSTRAINT ck_policy_change_action CHECK (action IN ('REGISTER', 'RECALCULATE', 'REPLACE', 'CANCEL', 'TERMINATE')),
  CONSTRAINT uq_policy_change_publish UNIQUE (change_id,version_id,change_no)
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON policy_change FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE policy_change IS '대상별 등록·취소 순서 원장 · F-POL-05, F-POL-07, F-POL-08, F-POL-11, F-POL-13, F-POL-14, F-POL-16 · D-POL-06 · D-POL-11 · D-POL-16 · D-POL-17 · D-POL-20';
COMMENT ON COLUMN policy_change.change_id IS '변경 식별자';
COMMENT ON COLUMN policy_change.tenant_id IS '약관이면 없음';
COMMENT ON COLUMN policy_change.version_id IS '대상 버전';
COMMENT ON COLUMN policy_change.change_no IS '취소도 포함한 대상 내 순번';
COMMENT ON COLUMN policy_change.action IS '작업';
COMMENT ON COLUMN policy_change.actor_id IS '관리자, 시스템 처리 시 없음';
COMMENT ON COLUMN policy_change.created_at IS '생성 시각';
COMMENT ON COLUMN policy_change.updated_at IS '최종 변경 시각';
COMMENT ON CONSTRAINT uq_policy_change_publish ON policy_change IS 'D 20 · 구현 제안 · 공지 버전과 원인 변경 일치';

CREATE TABLE notice_dispatch (
  change_id varchar(40) NOT NULL,
  tenant_id varchar(3),
  reservation_id varchar(40) NOT NULL,
  version_id varchar(40) NOT NULL,
  change_no bigint NOT NULL,
  action varchar(32) NOT NULL,
  first_requested_at timestamptz NOT NULL,
  completed_at timestamptz,
  next_attempt_at timestamptz,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_notice_dispatch PRIMARY KEY (change_id),
  CONSTRAINT ck_notice_dispatch_tenant_id CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000'),
  CONSTRAINT ck_notice_dispatch_change_no_range CHECK (change_no BETWEEN 1 AND 9007199254740991),
  CONSTRAINT ck_notice_dispatch_action CHECK (action IN ('PUBLISH', 'REPLACE', 'REMOVE')),
  CONSTRAINT uq_notice_dispatch_notice UNIQUE (reservation_id,version_id,change_no,action)
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON notice_dispatch FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE notice_dispatch IS 'EV-POL-04 처리 회신 추적 제안 · F-POL-05, F-POL-07, F-POL-08, F-POL-16 · D-POL-05 · D-POL-14 · D-POL-20';
COMMENT ON COLUMN notice_dispatch.change_id IS '공지 대상 변경';
COMMENT ON COLUMN notice_dispatch.tenant_id IS '약관이면 없음';
COMMENT ON COLUMN notice_dispatch.reservation_id IS 'Notification 예약 참조';
COMMENT ON COLUMN notice_dispatch.version_id IS '게시·철회 대상 버전';
COMMENT ON COLUMN notice_dispatch.change_no IS '요청 순서';
COMMENT ON COLUMN notice_dispatch.action IS '요청 작업';
COMMENT ON COLUMN notice_dispatch.first_requested_at IS '최초 요청';
COMMENT ON COLUMN notice_dispatch.completed_at IS 'Notification 완료 확인';
COMMENT ON COLUMN notice_dispatch.next_attempt_at IS '미확인 재시도';
COMMENT ON COLUMN notice_dispatch.created_at IS '생성 시각';
COMMENT ON COLUMN notice_dispatch.updated_at IS '최종 변경 시각';
COMMENT ON CONSTRAINT uq_notice_dispatch_notice ON notice_dispatch IS 'D 20 · 구현 제안 · 요청 단위 중복 방지';

CREATE TABLE presentation (
  presentation_id varchar(40) NOT NULL,
  flow_type varchar(32) NOT NULL,
  flow_id varchar(40) NOT NULL,
  presented_at timestamptz NOT NULL,
  expires_at timestamptz NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_presentation PRIMARY KEY (presentation_id),
  CONSTRAINT ck_presentation_flow_type CHECK (flow_type IN ('PHONE', 'FIRST_LOGIN')),
  CONSTRAINT ck_presentation_expiry CHECK (expires_at=presented_at+interval '30 minutes')
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON presentation FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE presentation IS '일회 가입 화면 · F-POL-04, F-POL-09 · D-POL-02 · D-POL-03 · D-POL-07';
COMMENT ON COLUMN presentation.presentation_id IS '목록 번호';
COMMENT ON COLUMN presentation.flow_type IS 'PHONE 번호 가입, FIRST_LOGIN 이관 신규 첫 로그인. 기관 동의와 별개';
COMMENT ON COLUMN presentation.flow_id IS 'Account 가입 절차';
COMMENT ON COLUMN presentation.presented_at IS '서버 제시 시각';
COMMENT ON COLUMN presentation.expires_at IS '30분 경계';
COMMENT ON COLUMN presentation.created_at IS '생성 시각';
COMMENT ON COLUMN presentation.updated_at IS '최종 변경 시각';

CREATE TABLE presentation_item (
  presentation_id varchar(40) NOT NULL,
  version_id varchar(40) NOT NULL,
  tenant_id varchar(3),
  item_code text NOT NULL,
  is_required boolean NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_presentation_item PRIMARY KEY (presentation_id,version_id,item_code),
  CONSTRAINT ck_presentation_item_tenant_id CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000')
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON presentation_item FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE presentation_item IS '제시 당시 버전별 항목 · F-POL-04, F-POL-09 · D-POL-02 · D-POL-07';
COMMENT ON COLUMN presentation_item.presentation_id IS '목록';
COMMENT ON COLUMN presentation_item.version_id IS '당시 문서';
COMMENT ON COLUMN presentation_item.tenant_id IS '약관은 비움';
COMMENT ON COLUMN presentation_item.item_code IS '항목 키';
COMMENT ON COLUMN presentation_item.is_required IS '필수 여부';
COMMENT ON COLUMN presentation_item.created_at IS '생성 시각';
COMMENT ON COLUMN presentation_item.updated_at IS '최종 변경 시각';

CREATE TABLE consent_request (
  signup_request_id varchar(40) NOT NULL,
  account_id varchar(40) NOT NULL,
  presentation_id varchar(40),
  input_hash varchar(64),
  status varchar(32) NOT NULL,
  agreed_at timestamptz,
  cleared_at timestamptz,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_consent_request PRIMARY KEY (signup_request_id),
  CONSTRAINT ck_consent_request_status CHECK (status IN ('RECORDED', 'CLEARED')),
  CONSTRAINT ck_consent_request_state CHECK ((status='CLEARED')=(cleared_at IS NOT NULL) AND (status<>'RECORDED' OR (agreed_at IS NOT NULL AND presentation_id IS NOT NULL AND input_hash IS NOT NULL)))
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON consent_request FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE consent_request IS '가입 단위 결과와 선도착 정리 표식 · F-POL-03, F-POL-09, F-POL-12, F-POL-15 · D-POL-02 · D-POL-03 · D-POL-07';
COMMENT ON COLUMN consent_request.signup_request_id IS 'Account 가입 요청';
COMMENT ON COLUMN consent_request.account_id IS 'Account 회원';
COMMENT ON COLUMN consent_request.presentation_id IS '최초 제시 목록 참조값, 정리 선도착 시 없음';
COMMENT ON COLUMN consent_request.input_hash IS '최초 제출 검증값';
COMMENT ON COLUMN consent_request.status IS '처리 결과';
COMMENT ON COLUMN consent_request.agreed_at IS '기록 시각';
COMMENT ON COLUMN consent_request.cleared_at IS '정리 시각';
COMMENT ON COLUMN consent_request.created_at IS '생성 시각';
COMMENT ON COLUMN consent_request.updated_at IS '최종 변경 시각';

CREATE TABLE consent_choice (
  signup_request_id varchar(40) NOT NULL,
  version_id varchar(40) NOT NULL,
  tenant_id varchar(3),
  item_code text NOT NULL,
  is_agreed boolean NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_consent_choice PRIMARY KEY (signup_request_id,version_id,item_code),
  CONSTRAINT ck_consent_choice_tenant_id CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000')
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON consent_choice FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE consent_choice IS '회원이 제출한 버전별 선택 · F-POL-03, F-POL-09, F-POL-12, F-POL-15 · D-POL-02 · D-POL-07';
COMMENT ON COLUMN consent_choice.signup_request_id IS '가입 요청';
COMMENT ON COLUMN consent_choice.version_id IS '동의 당시 원문';
COMMENT ON COLUMN consent_choice.tenant_id IS '지역 문서에만 기록';
COMMENT ON COLUMN consent_choice.item_code IS '제시된 항목';
COMMENT ON COLUMN consent_choice.is_agreed IS '선택값';
COMMENT ON COLUMN consent_choice.created_at IS '생성 시각';
COMMENT ON COLUMN consent_choice.updated_at IS '최종 변경 시각';

CREATE TABLE withdrawal_cleanup (
  withdrawal_id varchar(40) NOT NULL,
  account_id varchar(40),
  confirmed_at timestamptz NOT NULL,
  status varchar(32) NOT NULL,
  retention_basis text,
  expires_at timestamptz,
  purged_at timestamptz,
  block_key varchar(64) NOT NULL,
  purged_count integer,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_withdrawal_cleanup PRIMARY KEY (withdrawal_id),
  CONSTRAINT ck_withdrawal_cleanup_status CHECK (status IN ('SEPARATED', 'PURGED')),
  CONSTRAINT ck_withdrawal_cleanup_retention CHECK ((status='PURGED')=(purged_at IS NOT NULL) AND (status<>'SEPARATED' OR (retention_basis IS NOT NULL AND expires_at IS NOT NULL))),
  CONSTRAINT ck_withdrawal_cleanup_purged_count_range CHECK (purged_count >= 0),
  CONSTRAINT ck_withdrawal_cleanup_purge CHECK ((status='PURGED')=(purged_count IS NOT NULL) AND (status='PURGED')=(account_id IS NULL)),
  CONSTRAINT uq_withdrawal_cleanup_block UNIQUE (block_key)
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON withdrawal_cleanup FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE withdrawal_cleanup IS '탈퇴 후 처리 단위 · F-POL-15 · D-POL-02';
COMMENT ON COLUMN withdrawal_cleanup.withdrawal_id IS 'EV-ACC-04 요청';
COMMENT ON COLUMN withdrawal_cleanup.account_id IS '정리 대상, 파기 후 비움';
COMMENT ON COLUMN withdrawal_cleanup.confirmed_at IS '탈퇴 확정';
COMMENT ON COLUMN withdrawal_cleanup.status IS '증빙 상태';
COMMENT ON COLUMN withdrawal_cleanup.retention_basis IS '보존 승인 근거';
COMMENT ON COLUMN withdrawal_cleanup.expires_at IS '승인된 보존 만료';
COMMENT ON COLUMN withdrawal_cleanup.purged_at IS '파기 완료';
COMMENT ON COLUMN withdrawal_cleanup.block_key IS '회원 번호별 지연 동의 차단 대조값(보존 범위 제안)';
COMMENT ON COLUMN withdrawal_cleanup.purged_count IS '증빙 파기 건수, 승인된 파기 단위별 집계';
COMMENT ON COLUMN withdrawal_cleanup.created_at IS '생성 시각';
COMMENT ON COLUMN withdrawal_cleanup.updated_at IS '최종 변경 시각';
COMMENT ON CONSTRAINT uq_withdrawal_cleanup_block ON withdrawal_cleanup IS 'D 02 · F-POL-15 · 탈퇴한 동일 회원의 새 동의 차단';

CREATE TABLE retained_evidence (
  withdrawal_id varchar(40) NOT NULL,
  evidence_no bigint NOT NULL,
  tenant_id varchar(3),
  evidence_cipher bytea NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_retained_evidence PRIMARY KEY (withdrawal_id,evidence_no),
  CONSTRAINT ck_retained_evidence_evidence_no_range CHECK (evidence_no BETWEEN 0 AND 9007199254740991),
  CONSTRAINT ck_retained_evidence_tenant_id CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000')
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON retained_evidence FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE retained_evidence IS '분리 보관 승인된 최소 증빙 · F-POL-15 · D-POL-02';
COMMENT ON COLUMN retained_evidence.withdrawal_id IS '탈퇴 처리';
COMMENT ON COLUMN retained_evidence.evidence_no IS '증빙 순번';
COMMENT ON COLUMN retained_evidence.tenant_id IS '지역 자료 범위';
COMMENT ON COLUMN retained_evidence.evidence_cipher IS '접근을 제한하는 증빙 암호문';
COMMENT ON COLUMN retained_evidence.created_at IS '생성 시각';
COMMENT ON COLUMN retained_evidence.updated_at IS '최종 변경 시각';

CREATE TABLE audit_receipt (
  event_id uuid NOT NULL,
  tenant_id varchar(3),
  audit_type varchar(20) NOT NULL,
  change_id varchar(40),
  confirmed_at timestamptz,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_audit_receipt PRIMARY KEY (event_id),
  CONSTRAINT ck_audit_receipt_type CHECK ((audit_type='CHANGE' AND change_id IS NOT NULL) OR (audit_type='ACCESS_DENIED' AND change_id IS NULL)),
  CONSTRAINT ck_audit_receipt_tenant_id CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000')
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON audit_receipt FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE audit_receipt IS 'EV-POL-02 대조 근거 제안 · F-POL-05, F-POL-06, F-POL-07, F-POL-08, F-POL-16 · D-POL-05 · D-POL-17 · D-POL-21';
COMMENT ON COLUMN audit_receipt.event_id IS '최초 봉투';
COMMENT ON COLUMN audit_receipt.tenant_id IS '관할';
COMMENT ON COLUMN audit_receipt.audit_type IS 'EV-POL-02 감사 구분. 접근 거부는 원장 변경이 없음';
COMMENT ON COLUMN audit_receipt.change_id IS '대상 변경';
COMMENT ON COLUMN audit_receipt.confirmed_at IS '인프라 수집 확인';
COMMENT ON COLUMN audit_receipt.created_at IS '생성 시각';
COMMENT ON COLUMN audit_receipt.updated_at IS '최종 변경 시각';

CREATE TABLE reservation_scope (
  reservation_id varchar(40) NOT NULL,
  tenant_id varchar(3),
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_reservation_scope PRIMARY KEY (reservation_id),
  CONSTRAINT ck_reservation_scope_tenant_id CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000')
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON reservation_scope FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE reservation_scope IS '예약 교체 후에도 유지되는 관할 원본(제안) · F-POL-05, F-POL-07, F-POL-08, F-POL-16 · D-POL-17 · D-POL-20';
COMMENT ON COLUMN reservation_scope.reservation_id IS 'Policy 전역 예약 번호';
COMMENT ON COLUMN reservation_scope.tenant_id IS '플랫폼 약관만 비움';
COMMENT ON COLUMN reservation_scope.created_at IS '생성 시각';
COMMENT ON COLUMN reservation_scope.updated_at IS '최종 변경 시각';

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


ALTER TABLE document_version ADD CONSTRAINT fk_document_version_tenant_snapshot FOREIGN KEY (tenant_id) REFERENCES tenant_snapshot (tenant_id) ON DELETE RESTRICT;
ALTER TABLE document_version ADD CONSTRAINT fk_document_version_document_version FOREIGN KEY (previous_version_id) REFERENCES document_version (version_id) ON DELETE RESTRICT;
ALTER TABLE document_version ADD CONSTRAINT fk_document_version_reservation_scope FOREIGN KEY (reservation_id) REFERENCES reservation_scope (reservation_id) ON DELETE RESTRICT;
ALTER TABLE operating_rule ADD CONSTRAINT fk_operating_rule_document_version FOREIGN KEY (tenant_id,version_id) REFERENCES document_version (tenant_id,version_id) ON DELETE RESTRICT;
ALTER TABLE pass_product ADD CONSTRAINT fk_pass_product_operating_rule FOREIGN KEY (tenant_id,version_id) REFERENCES operating_rule (tenant_id,version_id) ON DELETE RESTRICT;
ALTER TABLE policy_change ADD CONSTRAINT fk_policy_change_document_version FOREIGN KEY (version_id) REFERENCES document_version (version_id) ON DELETE RESTRICT;
ALTER TABLE notice_dispatch ADD CONSTRAINT fk_notice_dispatch_policy_change FOREIGN KEY (change_id,version_id,change_no) REFERENCES policy_change (change_id,version_id,change_no) ON DELETE RESTRICT;
ALTER TABLE presentation_item ADD CONSTRAINT fk_presentation_item_presentation FOREIGN KEY (presentation_id) REFERENCES presentation (presentation_id) ON DELETE RESTRICT;
ALTER TABLE presentation_item ADD CONSTRAINT fk_presentation_item_document_version FOREIGN KEY (version_id) REFERENCES document_version (version_id) ON DELETE RESTRICT;
ALTER TABLE consent_choice ADD CONSTRAINT fk_consent_choice_consent_request FOREIGN KEY (signup_request_id) REFERENCES consent_request (signup_request_id) ON DELETE RESTRICT;
ALTER TABLE consent_choice ADD CONSTRAINT fk_consent_choice_document_version FOREIGN KEY (version_id) REFERENCES document_version (version_id) ON DELETE RESTRICT;
ALTER TABLE retained_evidence ADD CONSTRAINT fk_retained_evidence_withdrawal_cleanup FOREIGN KEY (withdrawal_id) REFERENCES withdrawal_cleanup (withdrawal_id) ON DELETE RESTRICT;
ALTER TABLE audit_receipt ADD CONSTRAINT fk_audit_receipt_policy_change FOREIGN KEY (change_id) REFERENCES policy_change (change_id) ON DELETE RESTRICT;
ALTER TABLE reservation_scope ADD CONSTRAINT fk_reservation_scope_tenant_snapshot FOREIGN KEY (tenant_id) REFERENCES tenant_snapshot (tenant_id) ON DELETE RESTRICT;

CREATE UNIQUE INDEX uq_document_version_same ON document_version (coalesce(tenant_id,'000'),effective_at) WHERE reservation_id IS NOT NULL AND cancelled_at IS NULL;
CREATE UNIQUE INDEX uq_document_version_initial ON document_version (coalesce(tenant_id,'000')) WHERE change_kind='INITIAL';
CREATE UNIQUE INDEX uq_document_version_order ON document_version (coalesce(tenant_id,'000'),change_no);
CREATE INDEX ix_document_version_due ON document_version (effective_at) WHERE recorded_status='PLANNED';
CREATE INDEX ix_document_version_current ON document_version (tenant_id,effective_at DESC,change_no DESC) WHERE cancelled_at IS NULL;
CREATE UNIQUE INDEX uq_document_version_reservation ON document_version (reservation_id) WHERE reservation_id IS NOT NULL AND cancelled_at IS NULL;
COMMENT ON INDEX uq_document_version_same IS 'D 17 · 색인 제안 · 같은 대상·시각의 유효 예약 한 건';
COMMENT ON INDEX uq_document_version_initial IS 'D 18 · 색인 제안 · 최초 버전 중복 생성 방지';
COMMENT ON INDEX uq_document_version_order IS 'D 17 · 색인 제안 · 지역·약관 단위 변경 경합';
COMMENT ON INDEX ix_document_version_due IS 'D 01 · 색인 제안 · 시행 표시 갱신';
COMMENT ON INDEX ix_document_version_current IS 'D 01 · 색인 제안 · 도래한 버전 탐색';
COMMENT ON INDEX uq_document_version_reservation IS 'D 17 · 색인 제안 · 예약별 유효 버전 한 건(제안)';
CREATE UNIQUE INDEX uq_policy_change_sequence ON policy_change (coalesce(tenant_id,'000'),change_no);
CREATE INDEX ix_policy_change_latest ON policy_change (tenant_id,change_no DESC);
COMMENT ON INDEX uq_policy_change_sequence IS 'D 11 · 색인 제안 · 마지막 변경 순서 및 대조';
COMMENT ON INDEX ix_policy_change_latest IS 'D 16 · 색인 제안 · F-POL-14 지역별 마지막 순서';
CREATE INDEX ix_notice_dispatch_pending ON notice_dispatch (next_attempt_at) WHERE completed_at IS NULL;
COMMENT ON INDEX ix_notice_dispatch_pending IS 'D 20 · 색인 제안 · 누락 재전송';
CREATE INDEX ix_presentation_expire ON presentation (expires_at);
COMMENT ON INDEX ix_presentation_expire IS 'D 07 · 색인 제안 · 유효 기간 경과 정리';
CREATE INDEX ix_consent_request_member ON consent_request (account_id,agreed_at DESC);
COMMENT ON INDEX ix_consent_request_member IS 'D 02 · 색인 제안 · 본인 동의 조회';
CREATE INDEX ix_withdrawal_cleanup_expiry ON withdrawal_cleanup (expires_at) WHERE status='SEPARATED';
COMMENT ON INDEX ix_withdrawal_cleanup_expiry IS 'D 02 · 색인 제안 · 승인 기간 만료 점검';
CREATE INDEX ix_audit_receipt_pending ON audit_receipt (created_at) WHERE confirmed_at IS NULL;
COMMENT ON INDEX ix_audit_receipt_pending IS '대응 D 미정 · F-POL-05·07·08 · EV-POL-02 · 제안 · 발신 측 누락 대조';
CREATE INDEX ix_outbox_pending ON outbox_event (next_attempt_at) WHERE status='PENDING';
-- 시행 상태 표시 작업이 늦어도 실제 시행 시각과 종료 시각을 비교한다.
CREATE VIEW current_document AS
SELECT DISTINCT ON (d.tenant_id) d.*
FROM document_version d LEFT JOIN tenant_snapshot t ON d.tenant_id=t.tenant_id
WHERE d.cancelled_at IS NULL AND d.effective_at<=statement_timestamp()
  AND (t.ended_at IS NULL OR d.effective_at<t.ended_at)
ORDER BY d.tenant_id,d.effective_at DESC,d.change_no DESC;


CREATE FUNCTION guard_scope() RETURNS trigger LANGUAGE plpgsql SET search_path=central_policy,pg_catalog AS $$
DECLARE d document_version%ROWTYPE; a text;
BEGIN
  IF TG_TABLE_NAME='document_version' THEN
    IF NEW.reservation_id IS NOT NULL AND NOT EXISTS(SELECT 1 FROM reservation_scope s WHERE s.reservation_id=NEW.reservation_id AND s.tenant_id IS NOT DISTINCT FROM NEW.tenant_id) THEN RAISE EXCEPTION 'reservation scope mismatch' USING ERRCODE='23514'; END IF;
    IF TG_OP='UPDATE' AND (OLD.tenant_id,OLD.reservation_id,OLD.version_id) IS DISTINCT FROM (NEW.tenant_id,NEW.reservation_id,NEW.version_id)
      THEN RAISE EXCEPTION 'immutable document scope' USING ERRCODE='23514'; END IF;
    IF TG_OP='UPDATE' AND (OLD.document_type,OLD.change_kind,OLD.body,OLD.summary,OLD.effective_at) IS DISTINCT FROM (NEW.document_type,NEW.change_kind,NEW.body,NEW.summary,NEW.effective_at)
      THEN RAISE EXCEPTION 'immutable document content' USING ERRCODE='23514'; END IF;
  ELSE
    SELECT * INTO d FROM document_version WHERE version_id=NEW.version_id FOR SHARE;
    IF NOT FOUND OR NEW.tenant_id IS DISTINCT FROM d.tenant_id THEN
      RAISE EXCEPTION 'invalid scope including terms' USING ERRCODE='23514'; END IF;
    IF TG_TABLE_NAME='notice_dispatch' THEN
      SELECT action INTO a FROM policy_change WHERE change_id=NEW.change_id AND version_id=NEW.version_id AND change_no=NEW.change_no FOR SHARE;
      IF d.reservation_id IS DISTINCT FROM NEW.reservation_id OR NOT FOUND OR
         (CASE a WHEN 'REGISTER' THEN 'PUBLISH' WHEN 'REPLACE' THEN 'REPLACE'
           WHEN 'CANCEL' THEN 'REMOVE' WHEN 'TERMINATE' THEN 'REMOVE' END) IS DISTINCT FROM NEW.action
      THEN RAISE EXCEPTION 'reservation or action mismatch' USING ERRCODE='23514'; END IF;
    END IF;
  END IF;
  RETURN NEW;
END;
$$;
CREATE TRIGGER trg_scope BEFORE INSERT OR UPDATE ON document_version FOR EACH ROW EXECUTE FUNCTION guard_scope();
CREATE TRIGGER trg_change BEFORE INSERT OR UPDATE ON policy_change FOR EACH ROW EXECUTE FUNCTION guard_scope();
CREATE TRIGGER trg_dispatch BEFORE INSERT OR UPDATE ON notice_dispatch FOR EACH ROW EXECUTE FUNCTION guard_scope();
CREATE TRIGGER trg_item BEFORE INSERT OR UPDATE ON presentation_item FOR EACH ROW EXECUTE FUNCTION guard_scope();
-- F-POL-07 E3, F-POL-08 E2. 판매 중 상품은 환불 기준이 있는 버전에만 둔다.
CREATE FUNCTION guard_selling() RETURNS trigger LANGUAGE plpgsql SET search_path=central_policy,pg_catalog AS $$
BEGIN
  IF NEW.sale_status='SELLING' AND NOT EXISTS (SELECT 1 FROM operating_rule r WHERE r.version_id=NEW.version_id AND r.refund_days IS NOT NULL FOR SHARE)
  THEN RAISE EXCEPTION 'selling product needs refund rule' USING ERRCODE='23514'; END IF;
  RETURN NEW;
END;
$$;
CREATE TRIGGER trg_selling BEFORE INSERT OR UPDATE ON pass_product FOR EACH ROW EXECUTE FUNCTION guard_selling();
CREATE FUNCTION keep_ledger() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN RAISE EXCEPTION 'append-only policy change' USING ERRCODE='23514'; END;
$$;
CREATE TRIGGER trg_reservation_scope BEFORE UPDATE ON reservation_scope FOR EACH ROW EXECUTE FUNCTION keep_ledger();
CREATE TRIGGER trg_ledger BEFORE UPDATE OR DELETE ON policy_change FOR EACH ROW EXECUTE FUNCTION keep_ledger();

-- D-POL-11. 같은 관할의 두 작업기가 같은 순번을 건너뛰지 않도록 직렬화한다.
CREATE FUNCTION check_change_sequence() RETURNS trigger LANGUAGE plpgsql SET search_path=central_policy,pg_catalog AS $$
DECLARE scope_key text := coalesce(NEW.tenant_id,'000');
        previous_change policy_change%ROWTYPE;
BEGIN
  PERFORM pg_advisory_xact_lock(24017,scope_key::integer);
  SELECT * INTO previous_change FROM policy_change
    WHERE coalesce(tenant_id,'000')=scope_key ORDER BY change_no DESC LIMIT 1;
  IF NEW.change_no<>coalesce(previous_change.change_no,0)+1 THEN
    RAISE EXCEPTION 'non-contiguous policy change' USING ERRCODE='23514';
  END IF;
  IF NEW.action='REPLACE' AND NEW.tenant_id IS NOT NULL AND
     (previous_change.action IS DISTINCT FROM 'CANCEL' OR NOT EXISTS (
       SELECT FROM document_version old_doc JOIN document_version new_doc USING (reservation_id)
       WHERE old_doc.version_id=previous_change.version_id AND new_doc.version_id=NEW.version_id
         AND old_doc.version_id<>new_doc.version_id AND new_doc.change_no=NEW.change_no
         AND old_doc.recorded_status='CANCELLED')) THEN
    RAISE EXCEPTION 'expected cancellation for this reservation' USING ERRCODE='23514';
  END IF;
  RETURN NEW;
END;
$$;
CREATE TRIGGER trg_change_sequence BEFORE INSERT ON policy_change FOR EACH ROW EXECUTE FUNCTION check_change_sequence();

CREATE FUNCTION check_audit_change() RETURNS trigger LANGUAGE plpgsql SET search_path=central_policy,pg_catalog AS $$
BEGIN
  IF NEW.change_id IS NOT NULL AND NOT EXISTS (
    SELECT FROM policy_change WHERE change_id=NEW.change_id AND tenant_id IS NOT DISTINCT FROM NEW.tenant_id
  ) THEN RAISE EXCEPTION 'audit scope mismatch' USING ERRCODE='23514'; END IF;
  RETURN NEW;
END;
$$;
CREATE TRIGGER trg_audit_change BEFORE INSERT OR UPDATE OF change_id, tenant_id ON audit_receipt
  FOR EACH ROW EXECUTE FUNCTION check_audit_change();
CREATE VIEW version_order AS
 SELECT d.version_id,d.tenant_id,d.reservation_id,greatest(d.change_no,max(c.change_no)) AS latest_change_no
 FROM document_version d LEFT JOIN policy_change c USING(version_id) GROUP BY d.version_id;

CREATE FUNCTION guard_consent() RETURNS trigger LANGUAGE plpgsql SET search_path=central_policy,pg_catalog AS $$
DECLARE req consent_request%ROWTYPE;
BEGIN
  IF TG_TABLE_NAME='consent_request' THEN
    IF OLD.status='CLEARED' OR NEW.status<>'CLEARED' OR EXISTS(SELECT 1 FROM consent_choice WHERE signup_request_id=OLD.signup_request_id) THEN
      RAISE EXCEPTION 'clear choices first, never reopen' USING ERRCODE='23514'; END IF;
  ELSE
    IF TG_OP='UPDATE' THEN RAISE EXCEPTION 'immutable selection' USING ERRCODE='23514'; END IF;
    SELECT * INTO req FROM consent_request WHERE signup_request_id=NEW.signup_request_id FOR UPDATE;
    IF NOT FOUND OR req.status<>'RECORDED' OR NOT EXISTS (
      SELECT 1 FROM presentation_item i JOIN presentation p USING(presentation_id)
      WHERE p.presentation_id=req.presentation_id AND p.expires_at>clock_timestamp()
        AND i.version_id=NEW.version_id AND i.tenant_id IS NOT DISTINCT FROM NEW.tenant_id
        AND i.item_code=NEW.item_code AND (NOT i.is_required OR NEW.is_agreed))
    THEN RAISE EXCEPTION 'invalid selection' USING ERRCODE='23514'; END IF;
  END IF;
  RETURN NEW;
END;
$$;
CREATE TRIGGER trg_choice BEFORE INSERT OR UPDATE ON consent_choice FOR EACH ROW EXECUTE FUNCTION guard_consent();
CREATE TRIGGER trg_clear BEFORE UPDATE ON consent_request FOR EACH ROW EXECUTE FUNCTION guard_consent();
CREATE FUNCTION verify_consent_set() RETURNS trigger LANGUAGE plpgsql SET search_path=central_policy,pg_catalog AS $$
DECLARE req consent_request%ROWTYPE;
BEGIN
  SELECT * INTO req FROM consent_request WHERE signup_request_id=CASE WHEN TG_OP='DELETE' THEN OLD.signup_request_id ELSE NEW.signup_request_id END FOR UPDATE;
  IF FOUND AND req.status='RECORDED' AND (TG_OP='DELETE' OR
     NOT EXISTS (SELECT 1 FROM presentation_item WHERE presentation_id=req.presentation_id) OR
     EXISTS(SELECT 1 FROM presentation_item i WHERE i.presentation_id=req.presentation_id AND NOT EXISTS (
       SELECT 1 FROM consent_choice c WHERE c.signup_request_id=req.signup_request_id
         AND c.version_id=i.version_id AND c.item_code=i.item_code AND i.tenant_id IS NOT DISTINCT FROM c.tenant_id
         AND (NOT i.is_required OR c.is_agreed))))
  THEN RAISE EXCEPTION 'incomplete selection' USING ERRCODE='23514'; END IF;
  RETURN NULL;
END;
$$;
CREATE CONSTRAINT TRIGGER trg_complete AFTER INSERT ON consent_request DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION verify_consent_set();
CREATE CONSTRAINT TRIGGER trg_delete AFTER DELETE ON consent_choice DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION verify_consent_set();
-- 변경 순서가 증가해야 하는 동일 문서 계보. 약관의 NULL 관할도 비교한다.
CREATE FUNCTION guard_predecessor() RETURNS trigger LANGUAGE plpgsql SET search_path=central_policy,pg_catalog AS $$
BEGIN
 IF TG_OP='UPDATE' AND (OLD.previous_version_id,OLD.change_no) IS DISTINCT FROM (NEW.previous_version_id,NEW.change_no)
 THEN RAISE EXCEPTION 'immutable predecessor and registration order' USING ERRCODE='23514'; END IF;
 IF NEW.previous_version_id IS NOT NULL AND NOT EXISTS (
 SELECT FROM document_version p WHERE p.version_id=NEW.previous_version_id
 AND p.tenant_id IS NOT DISTINCT FROM NEW.tenant_id AND p.document_type=NEW.document_type
 AND p.change_no<NEW.change_no FOR SHARE)
 THEN RAISE EXCEPTION 'previous version outside lineage' USING ERRCODE='23514'; END IF;
 RETURN NEW;
END;
$$;
CREATE TRIGGER trg_predecessor BEFORE INSERT OR UPDATE ON document_version FOR EACH ROW EXECUTE FUNCTION guard_predecessor();

CREATE FUNCTION member_guard_key(member varchar) RETURNS text LANGUAGE sql IMMUTABLE STRICT AS $$
 SELECT encode(sha256(convert_to('policy-consent/'||member,'UTF8')),'hex');
$$;
CREATE FUNCTION guard_withdrawal() RETURNS trigger LANGUAGE plpgsql SET search_path=central_policy,pg_catalog AS $$
DECLARE member varchar; removed integer;
BEGIN
 IF TG_TABLE_NAME='consent_request' THEN
   IF TG_OP='UPDATE' AND (OLD.account_id,OLD.signup_request_id) IS DISTINCT FROM (NEW.account_id,NEW.signup_request_id)
   THEN RAISE EXCEPTION 'immutable application owner' USING ERRCODE='23514'; END IF;
   IF NEW.status='RECORDED' THEN
     PERFORM pg_advisory_xact_lock(hashtextextended(NEW.account_id,3001));
     IF EXISTS (SELECT FROM withdrawal_cleanup WHERE block_key=member_guard_key(NEW.account_id))
     THEN RAISE EXCEPTION 'withdrawn member' USING ERRCODE='23514'; END IF;
   END IF;
 ELSIF TG_TABLE_NAME='retained_evidence' THEN
   IF TG_OP='UPDATE' OR NOT EXISTS(SELECT FROM withdrawal_cleanup WHERE withdrawal_id=NEW.withdrawal_id
     AND status='SEPARATED' AND expires_at>clock_timestamp() FOR UPDATE)
   THEN RAISE EXCEPTION 'no valid retention window' USING ERRCODE='23514'; END IF;
 ELSE
   IF TG_OP='INSERT' THEN
     IF NEW.account_id IS NULL THEN RAISE EXCEPTION 'member required for cleanup' USING ERRCODE='23514'; END IF;
     member:=NEW.account_id;
     PERFORM pg_advisory_xact_lock(hashtextextended(member,3001));
     NEW.block_key:=member_guard_key(member);
     DELETE FROM consent_choice c USING consent_request r
       WHERE c.signup_request_id=r.signup_request_id AND r.account_id=member;
     UPDATE consent_request SET status='CLEARED',cleared_at=clock_timestamp(),presentation_id=NULL,input_hash=NULL,agreed_at=NULL
       WHERE account_id=member AND status='RECORDED';
     DELETE FROM consent_request WHERE account_id=member AND status='CLEARED';
   ELSIF OLD.status='PURGED' OR NEW.status<>'PURGED' OR OLD.expires_at>clock_timestamp()
      OR (NEW.withdrawal_id,NEW.block_key,NEW.confirmed_at,NEW.expires_at,NEW.retention_basis)
         IS DISTINCT FROM (OLD.withdrawal_id,OLD.block_key,OLD.confirmed_at,OLD.expires_at,OLD.retention_basis)
   THEN RAISE EXCEPTION 'invalid purge' USING ERRCODE='23514'; END IF;
   IF NEW.status='PURGED' THEN
     DELETE FROM retained_evidence WHERE withdrawal_id=NEW.withdrawal_id;
     GET DIAGNOSTICS removed=ROW_COUNT;
     NEW.purged_count:=removed; NEW.purged_at:=clock_timestamp(); NEW.account_id:=NULL;
   END IF;
 END IF;
 RETURN NEW;
END;
$$;
CREATE TRIGGER trg_withdrawn BEFORE INSERT OR UPDATE ON consent_request FOR EACH ROW EXECUTE FUNCTION guard_withdrawal();
CREATE TRIGGER trg_retention BEFORE INSERT OR UPDATE ON retained_evidence FOR EACH ROW EXECUTE FUNCTION guard_withdrawal();
CREATE TRIGGER trg_cleanup BEFORE INSERT OR UPDATE ON withdrawal_cleanup FOR EACH ROW EXECUTE FUNCTION guard_withdrawal();

-- D-POL-02 · F-POL-15 탈퇴 확정 차단. 증빙 분리와 파기 상태를 만들지 않는다.
CREATE TABLE withdrawal_block (
  withdrawal_id varchar(40) NOT NULL,
  block_key varchar(64) NOT NULL,
  confirmed_at timestamptz NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_withdrawal_block PRIMARY KEY (withdrawal_id),
  CONSTRAINT uq_withdrawal_block_member UNIQUE (block_key)
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON withdrawal_block FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE withdrawal_block IS '탈퇴 확정 회원 동의 차단 · F-POL-15 · D-POL-02';
COMMENT ON COLUMN withdrawal_block.withdrawal_id IS 'EV-ACC-04 탈퇴 요청 번호';
COMMENT ON COLUMN withdrawal_block.block_key IS '회원 번호 단방향 대조값 (UNIQUE)';
COMMENT ON COLUMN withdrawal_block.confirmed_at IS 'Account 최초 탈퇴 확정 시각';
COMMENT ON COLUMN withdrawal_block.created_at IS '생성 시각';
COMMENT ON COLUMN withdrawal_block.updated_at IS '최종 변경 시각';

CREATE FUNCTION consent_blocked(member varchar) RETURNS boolean LANGUAGE sql STABLE STRICT
SET search_path=central_policy,pg_catalog AS $$
 SELECT EXISTS (SELECT FROM withdrawal_block WHERE block_key=member_guard_key(member))
     OR EXISTS (SELECT FROM withdrawal_cleanup WHERE block_key=member_guard_key(member));
$$;

-- 이전 판의 신청 정리나 직접 쓰기도 차단 이후에는 원본을 바꾸지 못한다.
CREATE FUNCTION protect_blocked_consent() RETURNS trigger LANGUAGE plpgsql SET search_path=central_policy,pg_catalog AS $$
DECLARE member varchar;
BEGIN
 IF TG_TABLE_NAME='consent_choice' THEN
   SELECT account_id INTO member FROM consent_request
    WHERE signup_request_id=CASE WHEN TG_OP='DELETE' THEN OLD.signup_request_id ELSE NEW.signup_request_id END;
 ELSIF TG_OP='DELETE' THEN
   member:=OLD.account_id;
 ELSE
   member:=NEW.account_id;
 END IF;
 PERFORM pg_advisory_xact_lock(hashtextextended(member,3001));
 IF TG_TABLE_NAME='withdrawal_cleanup' THEN
   PERFORM pg_advisory_xact_lock(hashtextextended(NEW.withdrawal_id,3003));
   IF EXISTS (SELECT FROM withdrawal_block WHERE withdrawal_id=NEW.withdrawal_id)
   THEN RAISE EXCEPTION 'withdrawal on hold' USING ERRCODE='23514'; END IF;
 END IF;
 IF EXISTS (SELECT FROM withdrawal_block WHERE block_key=member_guard_key(member))
 THEN RAISE EXCEPTION 'withdrawal on hold' USING ERRCODE='23514'; END IF;
 IF TG_OP='DELETE' THEN RETURN OLD; END IF;
 RETURN NEW;
END;
$$;
CREATE TRIGGER trg_block_request BEFORE INSERT OR UPDATE OR DELETE ON consent_request
  FOR EACH ROW EXECUTE FUNCTION protect_blocked_consent();
CREATE TRIGGER trg_block_choice BEFORE INSERT OR UPDATE OR DELETE ON consent_choice
  FOR EACH ROW EXECUTE FUNCTION protect_blocked_consent();
-- 같은 종류의 트리거는 이름순으로 실행된다. 원본 삭제를 수행하는 trg_cleanup보다 먼저 검사한다.
CREATE TRIGGER trg_block_cleanup BEFORE INSERT ON withdrawal_cleanup
  FOR EACH ROW EXECUTE FUNCTION protect_blocked_consent();

CREATE TABLE policy_import (
  tenant_id varchar(3) NOT NULL,
  source_revision bigint NOT NULL,
  ready_applied_no bigint NOT NULL,
  sources jsonb NOT NULL,
  base_version_id varchar(40),
  base_change_no bigint,
  reviews jsonb,
  confirmed_by varchar(40),
  confirmed_at timestamptz,
  confirmed_version_id varchar(40),
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_policy_import PRIMARY KEY (tenant_id,source_revision),
  CONSTRAINT fk_policy_import_tenant_snapshot FOREIGN KEY (tenant_id) REFERENCES tenant_snapshot (tenant_id) ON DELETE RESTRICT,
  CONSTRAINT fk_policy_import_document_version_base FOREIGN KEY (tenant_id,base_version_id) REFERENCES document_version (tenant_id,version_id) ON DELETE RESTRICT,
  CONSTRAINT fk_policy_import_document_version FOREIGN KEY (tenant_id,confirmed_version_id) REFERENCES document_version (tenant_id,version_id) ON DELETE RESTRICT,
  CONSTRAINT uq_policy_import_confirmed UNIQUE (confirmed_version_id),
  CONSTRAINT ck_policy_import_tenant_id CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id<>'000'),
  CONSTRAINT ck_policy_import_order CHECK (source_revision BETWEEN 1 AND 9007199254740991 AND ready_applied_no BETWEEN 1 AND 9007199254740991 AND base_change_no BETWEEN 1 AND 9007199254740990),
  CONSTRAINT ck_policy_import_sources CHECK (jsonb_typeof(sources)='array' AND jsonb_array_length(sources)>0),
  CONSTRAINT ck_policy_import_confirmation CHECK (num_nonnulls(base_version_id,base_change_no,reviews,confirmed_by,confirmed_at,confirmed_version_id) IN (0,6) AND btrim(confirmed_by)<>'' AND base_version_id<>confirmed_version_id AND jsonb_typeof(reviews)='array')
);
CREATE TRIGGER trg_stamp BEFORE UPDATE ON policy_import FOR EACH ROW EXECUTE FUNCTION stamp_update();
COMMENT ON TABLE policy_import IS '준비 단계 지자체별 정책 원본과 관리자 확정 근거 · F-POL-10·17·18 · D-POL-22·23';
COMMENT ON COLUMN policy_import.tenant_id IS '대상 지자체';
COMMENT ON COLUMN policy_import.source_revision IS '지역 전체 원본 차수';
COMMENT ON COLUMN policy_import.ready_applied_no IS '수집 시점의 준비 적용 번호';
COMMENT ON COLUMN policy_import.sources IS '기관별 원본 참조·변환 후보·확인 항목';
COMMENT ON COLUMN policy_import.base_version_id IS '확정 직전 기준 정책 버전';
COMMENT ON COLUMN policy_import.base_change_no IS '비교한 최신 변경 순서';
COMMENT ON COLUMN policy_import.reviews IS '항목별 관리자 선택과 사유';
COMMENT ON COLUMN policy_import.confirmed_by IS '확정한 관할 관리자 계정 번호';
COMMENT ON COLUMN policy_import.confirmed_at IS '확정 시각과 즉시 시행 시각';
COMMENT ON COLUMN policy_import.confirmed_version_id IS '확정으로 생성한 정책 버전';
COMMENT ON COLUMN policy_import.created_at IS '접수 시각';
COMMENT ON COLUMN policy_import.updated_at IS '최종 변경 시각';

-- API-POL-20 접수와 API-POL-22 확정은 정책 원장과 같은 관할 잠금을 먼저 잡는다.
-- 내부 수신 시 상태 사본만 읽는다. 확정 시점의 F-TNT-14 판정과 사용자 권한 검사는 서비스 책임이다.
CREATE FUNCTION guard_policy_import() RETURNS trigger LANGUAGE plpgsql SET search_path=central_policy,pg_catalog AS $$
DECLARE
  required_keys text[];
  supplied_keys text[];
  sale_count integer;
BEGIN
  PERFORM pg_advisory_xact_lock(24017,NEW.tenant_id::integer);
  IF NOT EXISTS (SELECT FROM tenant_snapshot WHERE tenant_id=NEW.tenant_id
      AND is_import_open AND applied_no=NEW.ready_applied_no AND ended_at IS NULL FOR SHARE)
  THEN RAISE EXCEPTION 'unconfirmed tenant state' USING ERRCODE='23514'; END IF;
  IF EXISTS (SELECT FROM policy_import WHERE tenant_id=NEW.tenant_id AND source_revision>NEW.source_revision)
  THEN RAISE EXCEPTION 'stale policy import' USING ERRCODE='23514'; END IF;

  IF TG_OP='INSERT' THEN
    IF NEW.confirmed_version_id IS NOT NULL OR jsonb_typeof(NEW.sources)<>'array'
    THEN RAISE EXCEPTION 'draft required' USING ERRCODE='23514'; END IF;
    IF EXISTS (SELECT FROM jsonb_array_elements(NEW.sources) s WHERE
      (jsonb_typeof(s)='object' AND jsonb_typeof(s->'legacyOrgId')='string'
       AND jsonb_typeof(s->'sourceSystemId')='string' AND jsonb_typeof(s->'sourceRef')='string'
       AND length(btrim(s->>'legacyOrgId')) BETWEEN 1 AND 40
       AND length(btrim(s->>'sourceSystemId')) BETWEEN 1 AND 40
       AND length(btrim(s->>'sourceRef')) BETWEEN 1 AND 40
       AND jsonb_typeof(s->'rule')='object' AND jsonb_typeof(s->'products')='array'
       AND jsonb_typeof(s->'issues')='array' AND jsonb_typeof(s->'referenceText') IN ('null','string')
       AND s - ARRAY['legacyOrgId','sourceSystemId','sourceRef','referenceText','rule','products','issues']='{}'::jsonb) IS NOT TRUE)
       OR EXISTS (SELECT FROM jsonb_array_elements(NEW.sources) s
          GROUP BY s->>'legacyOrgId',s->>'sourceSystemId' HAVING count(*)>1)
    THEN RAISE EXCEPTION 'invalid import scope' USING ERRCODE='23514'; END IF;
    IF EXISTS (SELECT FROM jsonb_array_elements(NEW.sources) s, jsonb_array_elements(s->'issues') i
       WHERE (jsonb_typeof(i->'issueKey')='string' AND btrim(i->>'issueKey')<>'' AND
         i->>'issueKey' NOT IN ('REFUND','THEFT','LOSS') AND jsonb_typeof(i->'reason')='string'
         AND btrim(i->>'reason')<>'') IS NOT TRUE)
       OR EXISTS (SELECT FROM jsonb_array_elements(NEW.sources) s, jsonb_array_elements(s->'issues') i
         GROUP BY i->>'issueKey' HAVING count(*)>1)
    THEN RAISE EXCEPTION 'invalid review key' USING ERRCODE='23514'; END IF;
    RETURN NEW;
  END IF;

  IF OLD.confirmed_version_id IS NOT NULL OR NEW.confirmed_version_id IS NULL
     OR (OLD.tenant_id,OLD.source_revision,OLD.ready_applied_no,OLD.sources,OLD.created_at)
        IS DISTINCT FROM (NEW.tenant_id,NEW.source_revision,NEW.ready_applied_no,NEW.sources,NEW.created_at)
     OR jsonb_typeof(NEW.reviews) IS DISTINCT FROM 'array'
  THEN RAISE EXCEPTION 'immutable policy import' USING ERRCODE='23514'; END IF;
  SELECT array_agg(k ORDER BY k) INTO required_keys FROM (
    SELECT unnest(ARRAY['REFUND','THEFT','LOSS']) AS k
    UNION ALL SELECT i->>'issueKey' FROM jsonb_array_elements(NEW.sources) s, jsonb_array_elements(s->'issues') i
  ) keys;
  SELECT array_agg(r->>'key' ORDER BY r->>'key') INTO supplied_keys FROM jsonb_array_elements(NEW.reviews) r;
  IF required_keys IS DISTINCT FROM supplied_keys OR EXISTS (
    SELECT FROM jsonb_array_elements(NEW.reviews) r WHERE
      (r->>'action' IN ('CONFIRM','ADJUST','EXCLUDE') AND jsonb_typeof(r->'reason')='string'
       AND btrim(r->>'reason')<>'' AND
       CASE WHEN r->>'key' IN ('REFUND','THEFT','LOSS') THEN r->>'action'<>'EXCLUDE'
            ELSE r->>'action'<>'CONFIRM' END) IS NOT TRUE)
  THEN RAISE EXCEPTION 'incomplete policy review' USING ERRCODE='23514'; END IF;

  -- 같은 트랜잭션에서 새 버전·상품·변경 원장을 먼저 쓰고 마지막에 확정 근거를 연결한다.
  IF NOT EXISTS (
    SELECT FROM document_version d JOIN operating_rule r USING(tenant_id,version_id)
    JOIN policy_change c USING(tenant_id,version_id,change_no)
    WHERE d.tenant_id=NEW.tenant_id AND d.version_id=NEW.confirmed_version_id
      AND d.document_type='LOCAL' AND d.recorded_status='ACTIVE' AND d.reservation_id IS NULL
      AND d.previous_version_id=NEW.base_version_id AND d.change_no=NEW.base_change_no+1
      AND NEW.base_version_id=(SELECT prior.version_id FROM document_version prior
        WHERE prior.tenant_id=NEW.tenant_id AND prior.change_no<=NEW.base_change_no
          AND prior.cancelled_at IS NULL AND prior.effective_at<=NEW.confirmed_at
        ORDER BY prior.effective_at DESC,prior.change_no DESC LIMIT 1)
      AND d.registered_by=NEW.confirmed_by AND c.actor_id=NEW.confirmed_by AND c.action='REGISTER'
      AND d.effective_at=NEW.confirmed_at AND d.effective_at<=clock_timestamp()
      AND r.refund_type IS NOT NULL AND r.charge_unit_minutes IS NOT NULL
      AND NOT EXISTS (SELECT FROM policy_change z WHERE z.tenant_id=d.tenant_id AND z.change_no>d.change_no))
  THEN RAISE EXCEPTION 'missing published policy' USING ERRCODE='23514'; END IF;
  SELECT count(*) INTO sale_count FROM pass_product WHERE tenant_id=NEW.tenant_id
    AND version_id=NEW.confirmed_version_id AND sale_status='SELLING';
  IF sale_count NOT BETWEEN 1 AND 20 THEN RAISE EXCEPTION 'invalid sale count' USING ERRCODE='23514'; END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER trg_policy_import BEFORE INSERT OR UPDATE ON policy_import FOR EACH ROW EXECUTE FUNCTION guard_policy_import();

-- API-POL-17은 이 뷰와 현재 시행 버전·판매 수를 같은 스냅숏에서 읽는다.
CREATE VIEW latest_policy_import AS
SELECT t.tenant_id,p.source_revision,p.confirmed_version_id,
  CASE WHEN p.source_revision IS NULL THEN 'MISSING' WHEN p.confirmed_version_id IS NULL THEN 'PENDING'
       ELSE 'CONFIRMED' END AS import_status
FROM tenant_snapshot t LEFT JOIN LATERAL (
  SELECT source_revision,confirmed_version_id FROM policy_import
  WHERE tenant_id=t.tenant_id ORDER BY source_revision DESC LIMIT 1
) p ON true;

RESET search_path;
