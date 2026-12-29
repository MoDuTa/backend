-- 모두타 데이터베이스 설계안 · PostgreSQL
-- 사용법   새 DB 또는 비어 있는 대상 스키마에서 파일 전체를 단독으로 실행한다.
-- 주의     지자체 001용 설계 예시다. 다른 지역에는 세 자리 지역 번호와 스키마 접두어를 함께 바꾼다.
--          현재 운영 중인 DB의 변경 스크립트로 사용하지 않는다.
-- 범위     데이터 삭제, 계정 발급, 권한 부여, 외부 서비스 호출은 포함하지 않는다.
--          애플리케이션은 서비스별 전용 계정과 해당 지역의 스키마를 사용한다.

BEGIN;

-- 모두타   /   Bike · 자전거   /   r001_bike
-- 기준  Bike_ERD.md · Bike_기능명세서.md · 공통 API·DB 규격 5·7·10장
-- 업무 17개, 공통 3개. 다른 서비스의 번호는 참조값으로만 저장한다.
-- 지역 001의 초기 설치 예시. 같은 이름의 테이블이 이미 있으면 실패한다.
CREATE SCHEMA IF NOT EXISTS r001_bike;
SET LOCAL search_path TO r001_bike;

-- 01  업무 테이블

-- 3.1  등록된 자전거 한 대
CREATE TABLE bike (
    bike_id                             varchar(40) NOT NULL,
    bike_no                             varchar(10) NOT NULL,
    bike_type                           varchar(16) NOT NULL,
    operation_status                    varchar(20) DEFAULT 'ACTIVE' NOT NULL,
    bike_version                        bigint DEFAULT 1 NOT NULL,
    registered_by                       varchar(40),
    registration_request_id             varchar(40),
    registration_bike_type              varchar(16),
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_bike PRIMARY KEY (bike_id)
);
COMMENT ON TABLE bike IS '등록된 자전거 한 대';
COMMENT ON COLUMN bike.bike_id IS 'Bike가 발급하는 내부 자전거 ID [F-BIK-01~04·06~09]';
COMMENT ON COLUMN bike.bike_no IS '몸체·QR·단말에 공통으로 쓰는 고정 식별번호 [F-BIK-01~04·06~09]';
COMMENT ON COLUMN bike.bike_type IS '요금과 무관한 자산 종류 [F-BIK-01·02·07]';
COMMENT ON COLUMN bike.operation_status IS '현재 사유를 요약한 운영 상태 [F-BIK-01·02·03·04·06·07·08]';
COMMENT ON COLUMN bike.bike_version IS 'Rental·Simulator에 보낸 자산 사본의 기준 버전 [F-BIK-01·03·04·06·07·08]';
COMMENT ON COLUMN bike.registered_by IS '직접 등록 관리자 번호. 일괄은 3.13의 작업·원본 행으로 추적 [F-BIK-01]';
COMMENT ON COLUMN bike.registration_request_id IS '직접 등록 때 받은 최초 Idempotency-Key. 일괄 등록은 NULL [F-BIK-01]';
COMMENT ON COLUMN bike.registration_bike_type IS '직접 등록 당시 정규화한 자전거 종류. 등록 후 수정해도 최초 값 유지 [F-BIK-01]';
COMMENT ON COLUMN bike.created_at IS '최초 생성 시각';
COMMENT ON COLUMN bike.updated_at IS '마지막 변경 시각';

-- 3.2  실제로 종류가 바뀐 기록 한 건
CREATE TABLE bike_type_change (
    change_id                           varchar(40) NOT NULL,
    bike_id                             varchar(40) NOT NULL,
    before_type                         varchar(16) NOT NULL,
    after_type                          varchar(16) NOT NULL,
    changed_by                          varchar(40) NOT NULL,
    change_reason                       text NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_bike_type_change PRIMARY KEY (change_id)
);
COMMENT ON TABLE bike_type_change IS '실제로 종류가 바뀐 기록 한 건';
COMMENT ON COLUMN bike_type_change.change_id IS '변경 기록 번호 [F-BIK-02]';
COMMENT ON COLUMN bike_type_change.bike_id IS '변경한 자전거 [F-BIK-02]';
COMMENT ON COLUMN bike_type_change.before_type IS '변경 전 종류 [F-BIK-02]';
COMMENT ON COLUMN bike_type_change.after_type IS '변경 후 종류 [F-BIK-02]';
COMMENT ON COLUMN bike_type_change.changed_by IS '수정한 지역 관리자 번호 [F-BIK-02]';
COMMENT ON COLUMN bike_type_change.change_reason IS '관리자가 남긴 수정 이유 [F-BIK-02]';
COMMENT ON COLUMN bike_type_change.created_at IS '최초 생성 시각';
COMMENT ON COLUMN bike_type_change.updated_at IS '마지막 변경 시각';

-- 3.3  단말과 자전거의 연결 한 번, 종료된 연결도 보존
CREATE TABLE device_binding (
    binding_id                          varchar(40) NOT NULL,
    bike_id                             varchar(40) NOT NULL,
    device_id                           varchar(40),
    key_fingerprint                     varchar(64) NOT NULL,
    public_key                          bytea,
    key_state                           varchar(12) DEFAULT 'CURRENT' NOT NULL,
    bound_at                            timestamptz NOT NULL,
    unbound_at                          timestamptz,
    expires_at                          timestamptz,
    revoked_at                          timestamptz,
    revocation_reason                   varchar(16),
    change_kind                         varchar(16) NOT NULL,
    change_reason                       text,
    bound_by                            varchar(40),
    incident_request_id                 varchar(40),
    incident_by                         varchar(40),
    incident_kind                       varchar(16),
    incident_at                         timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_device_binding PRIMARY KEY (binding_id)
);
COMMENT ON COLUMN device_binding.incident_request_id IS '단독 차단에 성공한 관리자 요청 키 [F-BIK-03]';
COMMENT ON COLUMN device_binding.incident_by IS '단독 차단한 관리자 번호 [F-BIK-03]';
COMMENT ON COLUMN device_binding.incident_kind IS '단독 차단한 연결의 실제 사고 구분 [F-BIK-03]';
COMMENT ON COLUMN device_binding.incident_at IS '단독 차단한 시각. 재사용 보류 후 사고라면 검증 중단과 별개 [F-BIK-03]';
COMMENT ON TABLE device_binding IS '단말과 자전거의 연결 한 번, 종료된 연결도 보존';
COMMENT ON COLUMN device_binding.binding_id IS '연결 이력 번호 [F-BIK-02·03·07]';
COMMENT ON COLUMN device_binding.bike_id IS '단말을 연결한 자전거 [F-BIK-02·03·04·06·07·08]';
COMMENT ON COLUMN device_binding.device_id IS '직접 연결·교체 시 필수인 새 단말 번호. 파일 최초 연결 시 없음 [F-BIK-02·03·07]';
COMMENT ON COLUMN device_binding.key_fingerprint IS '공개키 32바이트의 SHA-256 소문자 16진수. 분실·탈취 키의 재연결 차단에 사용 [F-BIK-03·07]';
COMMENT ON COLUMN device_binding.public_key IS '검증에 쓰는 공개키. 폐기·만료 정리 시 제거 [F-BIK-03·04·06·07·08]';
COMMENT ON COLUMN device_binding.key_state IS '현재·직전·재사용 보류·사용 종료 구분 [F-BIK-02·03·04·06·07·08]';
COMMENT ON COLUMN device_binding.bound_at IS '연결을 저장한 시각 [F-BIK-02·03·07]';
COMMENT ON COLUMN device_binding.unbound_at IS '다른 단말로 교체하거나 단독 차단한 시각 [F-BIK-03]';
COMMENT ON COLUMN device_binding.expires_at IS '직전 키의 고정 만료 시각 [F-BIK-02·03·04·06·08]';
COMMENT ON COLUMN device_binding.revoked_at IS '사고 교체나 단독 차단으로 기존 키의 검증을 중단한 시각. 정상 만료 시 없음 [F-BIK-03]';
COMMENT ON COLUMN device_binding.revocation_reason IS 'LOST·STOLEN은 사고 단말 키, PREV_LOST·PREV_STOLEN은 함께 제외한 직전 키 [F-BIK-03·07]';
COMMENT ON COLUMN device_binding.change_kind IS '최초 연결 또는 교체 구분 [F-BIK-03·07]';
COMMENT ON COLUMN device_binding.change_reason IS '교체일 때 필수인 사유 [F-BIK-03]';
COMMENT ON COLUMN device_binding.bound_by IS '직접 연결·교체를 요청한 관리자 번호. 파일 최초 연결 시 없음 [F-BIK-03]';
COMMENT ON COLUMN device_binding.created_at IS '최초 생성 시각';
COMMENT ON COLUMN device_binding.updated_at IS '마지막 변경 시각';

-- 3.4  사유 하나의 마지막 순번과 현재 상태. 미회수는 근거별 한 건
CREATE TABLE bike_reason (
    reason_id                           varchar(40) NOT NULL,
    bike_id                             varchar(40) NOT NULL,
    reason_type                         varchar(24) NOT NULL,
    basis_id                            varchar(40),
    last_seq                            bigint NOT NULL,
    reason_state                        varchar(24) NOT NULL,
    assigned_at                         timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_bike_reason PRIMARY KEY (reason_id)
);
COMMENT ON TABLE bike_reason IS '사유 하나의 마지막 순번과 현재 상태. 미회수는 근거별 한 건';
COMMENT ON COLUMN bike_reason.reason_id IS '순번을 따로 비교할 사유 기록 번호 [F-BIK-02·04·06·08]';
COMMENT ON COLUMN bike_reason.bike_id IS '대상 자전거 [F-BIK-02·04·06·08]';
COMMENT ON COLUMN bike_reason.reason_type IS '점검 또는 단말 확인 사유 [F-BIK-02·04·06·08]';
COMMENT ON COLUMN bike_reason.basis_id IS '미회수 전환만 필수. 도난 전환·대여자 도난 신고는 대여 번호, 미발견은 Report의 결정 이력 번호, 회수 실패 신고는 Field Ops의 보고 번호 [F-BIK-02·04·06·08, D-RNT-154]';
COMMENT ON COLUMN bike_reason.last_seq IS '이 범위에서 마지막으로 반영한 Rental 지정 순번 [F-BIK-04·06·08]';
COMMENT ON COLUMN bike_reason.reason_state IS '활성·해제·도난 전환 정정 여부 [F-BIK-02·04·06·08]';
COMMENT ON COLUMN bike_reason.assigned_at IS '현재 사유를 처음 지정한 시각. 사유가 없으면 비움 [F-BIK-02·04·06]';
COMMENT ON COLUMN bike_reason.created_at IS '최초 생성 시각';
COMMENT ON COLUMN bike_reason.updated_at IS '마지막 변경 시각';

-- 3.5  수신한 순번별 반영 판단 또는 정비에 따른 실제 해제 한 건
CREATE TABLE reason_change (
    change_id                           varchar(40) NOT NULL,
    reason_id                           varchar(40) NOT NULL,
    applied_seq                         bigint NOT NULL,
    source_kind                         varchar(12) NOT NULL,
    action_code                         varchar(12) NOT NULL,
    origin_ref                          varchar(80),
    occurred_at                         timestamptz NOT NULL,
    outcome                             varchar(20) NOT NULL,
    state_after                         varchar(24) NOT NULL,
    submission_id                       varchar(40),
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_reason_change PRIMARY KEY (change_id)
);
COMMENT ON TABLE reason_change IS '수신한 순번별 반영 판단 또는 정비에 따른 실제 해제 한 건';
COMMENT ON COLUMN reason_change.change_id IS '사유 처리 이력 번호 [F-BIK-04·06]';
COMMENT ON COLUMN reason_change.reason_id IS '순번을 판단한 사유 [F-BIK-04·06]';
COMMENT ON COLUMN reason_change.applied_seq IS '지정·해제 순번. 정비라면 해제 당시의 반영 순번 [F-BIK-04·06]';
COMMENT ON COLUMN reason_change.source_kind IS 'Rental 요청 또는 정비 제출 [F-BIK-04·06]';
COMMENT ON COLUMN reason_change.action_code IS '해당 시점에 받은 동작 [F-BIK-04·06]';
COMMENT ON COLUMN reason_change.origin_ref IS '원본 요청의 신고·스캔·대여 등 근거 번호 [F-BIK-06]';
COMMENT ON COLUMN reason_change.occurred_at IS 'Rental이 지정한 발생 시각 또는 정비 처리 시각 [F-BIK-04·06]';
COMMENT ON COLUMN reason_change.outcome IS '사유 처리 결과 [F-BIK-04·06]';
COMMENT ON COLUMN reason_change.state_after IS '처리한 순번에서의 실제 사유 상태 [F-BIK-04·06]';
COMMENT ON COLUMN reason_change.submission_id IS '정비로 해제할 때만 해당 제출을 참조 [F-BIK-04]';
COMMENT ON COLUMN reason_change.created_at IS '최초 생성 시각';
COMMENT ON COLUMN reason_change.updated_at IS '마지막 변경 시각';

-- 3.6  정비센터 한 곳의 최신 정보
CREATE TABLE maintenance_center (
    center_id                           varchar(40) NOT NULL,
    center_name                         text NOT NULL,
    address                             text NOT NULL,
    latitude                            numeric(10,7) NOT NULL,
    longitude                           numeric(10,7) NOT NULL,
    use_status                          varchar(12) DEFAULT 'ENABLED' NOT NULL,
    center_version                      bigint DEFAULT 1 NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_maintenance_center PRIMARY KEY (center_id)
);
COMMENT ON TABLE maintenance_center IS '정비센터 한 곳의 최신 정보';
COMMENT ON COLUMN maintenance_center.center_id IS '정비센터 번호. 지역 Field Ops와 공유 [F-BIK-04·05·08·09]';
COMMENT ON COLUMN maintenance_center.center_name IS '센터 이름 [F-BIK-05·08]';
COMMENT ON COLUMN maintenance_center.address IS '소재지 주소 [F-BIK-05·08]';
COMMENT ON COLUMN maintenance_center.latitude IS '위도 (-90~90) [F-BIK-05·08]';
COMMENT ON COLUMN maintenance_center.longitude IS '경도 (-180~180) [F-BIK-05·08]';
COMMENT ON COLUMN maintenance_center.use_status IS '센터 사용 상태 [F-BIK-05·08]';
COMMENT ON COLUMN maintenance_center.center_version IS '센터별 정보 변경 버전 [F-BIK-05·08]';
COMMENT ON COLUMN maintenance_center.created_at IS '최초 생성 시각';
COMMENT ON COLUMN maintenance_center.updated_at IS '마지막 변경 시각';

-- 3.7  생성 및 각 변경 시점의 센터 원본 한 건
CREATE TABLE center_change (
    center_id                           varchar(40) NOT NULL,
    center_version                      bigint NOT NULL,
    changed_by                          varchar(40) NOT NULL,
    change_reason                       text,
    center_snapshot                     jsonb NOT NULL,
    registration_key                    varchar(40),
    registration_hash                   varchar(64),
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_center_change PRIMARY KEY (center_id, center_version)
);
COMMENT ON TABLE center_change IS '생성 및 각 변경 시점의 센터 원본 한 건';
COMMENT ON COLUMN center_change.center_id IS '변경 대상 센터 [F-BIK-05]';
COMMENT ON COLUMN center_change.center_version IS '해당 변경 직후 버전 [F-BIK-05]';
COMMENT ON COLUMN center_change.changed_by IS '지역 관리자 번호 [F-BIK-05]';
COMMENT ON COLUMN center_change.change_reason IS '수정 이유. 최초 등록은 생략 [F-BIK-05]';
COMMENT ON COLUMN center_change.center_snapshot IS '그 버전의 이름·주소·좌표·사용 상태 [F-BIK-05]';
COMMENT ON COLUMN center_change.registration_key IS '센터 최초 등록의 관리자 요청 키 [F-BIK-05]';
COMMENT ON COLUMN center_change.registration_hash IS '센터 최초 등록의 정규화한 원문 비교값 [F-BIK-05]';
COMMENT ON COLUMN center_change.created_at IS '최초 생성 시각';
COMMENT ON COLUMN center_change.updated_at IS '마지막 변경 시각';

-- 3.8  고장 입고 한 건에서 시작한 정비 작업
CREATE TABLE repair_task (
    intake_id                           varchar(40) NOT NULL,
    bike_id                             varchar(40) NOT NULL,
    center_id                           varchar(40) NOT NULL,
    received_at                         timestamptz NOT NULL,
    task_status                         varchar(20) DEFAULT 'READY' NOT NULL,
    completed_at                        timestamptz,
    evidence_closed_at                  timestamptz,
    handover_ref                        varchar(40),
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_repair_task PRIMARY KEY (intake_id)
);
COMMENT ON TABLE repair_task IS '고장 입고 한 건에서 시작한 정비 작업';
COMMENT ON COLUMN repair_task.intake_id IS 'Field Ops가 부여한 입고 번호 [F-BIK-04·06·09·10]';
COMMENT ON COLUMN repair_task.bike_id IS '입고된 자전거 [F-BIK-04·06·09]';
COMMENT ON COLUMN repair_task.center_id IS '입고된 센터 [F-BIK-04·09]';
COMMENT ON COLUMN repair_task.received_at IS '현장 입고 시각. 늦은 신고 판정 기준 [F-BIK-04·06·09]';
COMMENT ON COLUMN repair_task.task_status IS '작업 진행 상태 [F-BIK-04·06·09·10]';
COMMENT ON COLUMN repair_task.completed_at IS 'Rental의 미배치 전환 성공을 확인한 시각 [F-BIK-04·06]';
COMMENT ON COLUMN repair_task.evidence_closed_at IS '운영 종료에 따른 증빙 마감 시각 [F-BIK-04·09·10]';
COMMENT ON COLUMN repair_task.handover_ref IS '증빙 마감 시 EV-FOP-02의 입고 번호(intake_id)를 그대로 기록. 원본은 Field Ops가 보관 [F-BIK-04·09·10, D-FOP-20]';
COMMENT ON COLUMN repair_task.created_at IS '최초 생성 시각';
COMMENT ON COLUMN repair_task.updated_at IS '마지막 변경 시각';

-- 3.9  관리자의 정비 결과 제출 한 번과 최초 응답
CREATE TABLE repair_submission (
    submission_id                       varchar(40) NOT NULL,
    intake_id                           varchar(40) NOT NULL,
    reviewed_submission_id              varchar(40),
    submitted_by                        varchar(40) NOT NULL,
    submitted_at                        timestamptz NOT NULL,
    repair_note                         text NOT NULL,
    request_hash                        varchar(64) NOT NULL,
    repair_no                           varchar(40),
    initial_bike_version                bigint,
    first_requested_at                  timestamptz,
    retry_count                         integer DEFAULT 0 NOT NULL,
    next_retry_at                       timestamptz,
    retry_reason                        varchar(24),
    result_code                         varchar(16),
    resolved_at                         timestamptz,
    result_snapshot                     jsonb,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_repair_submission PRIMARY KEY (submission_id)
);
ALTER TABLE repair_submission
    ADD COLUMN cleared_event_id uuid,
    ADD COLUMN next_clear_at timestamptz,
    ADD CONSTRAINT ck_repair_clear_due CHECK (next_clear_at IS NULL OR cleared_event_id IS NOT NULL);
CREATE INDEX ix_repair_clear_due ON repair_submission(next_clear_at) WHERE next_clear_at IS NOT NULL;
COMMENT ON COLUMN repair_submission.cleared_event_id IS 'EV-BIK-03 최초 아웃박스 이벤트 번호 [D-BIK-34]';
COMMENT ON COLUMN repair_submission.next_clear_at IS '최초 제출 기준 다음 재전달 시각. 미대상 또는 완료 시 NULL [D-BIK-34]';
COMMENT ON TABLE repair_submission IS '관리자의 정비 결과 제출 한 번과 최초 응답';
COMMENT ON COLUMN repair_submission.submission_id IS '정비 제출 번호. 동일한 재시도는 한 건 [F-BIK-04]';
COMMENT ON COLUMN repair_submission.intake_id IS '센터 정비 작업의 입고 번호 [F-BIK-04]';
COMMENT ON COLUMN repair_submission.reviewed_submission_id IS '조치를 확인한 같은 입고의 직전 거절 제출 번호. E7 뒤 새 제출에만 기록 [F-BIK-04]';
COMMENT ON COLUMN repair_submission.submitted_by IS '제출한 지역 관리자 번호 [F-BIK-04]';
COMMENT ON COLUMN repair_submission.submitted_at IS '최초 제출 시각. 신고 종결 범위의 기준 [F-BIK-04]';
COMMENT ON COLUMN repair_submission.repair_note IS '관리자가 제출한 실제 정비 결과 [F-BIK-04]';
COMMENT ON COLUMN repair_submission.request_hash IS '작업·자전거·센터·결과·직전 거절 확인 번호·선택한 사유 및 순번의 비교값 [F-BIK-04]';
COMMENT ON COLUMN repair_submission.repair_no IS 'Rental에 실제 완료를 요청할 때 발급하는 정비 번호 [F-BIK-04]';
COMMENT ON COLUMN repair_submission.initial_bike_version IS '첫 요청 당시 자전거 버전 [F-BIK-04]';
COMMENT ON COLUMN repair_submission.first_requested_at IS '첫 전송을 예약한 시각. 1시간 지연 판단 [F-BIK-04]';
COMMENT ON COLUMN repair_submission.retry_count IS '같은 정비 번호의 재시도 횟수 [F-BIK-04]';
COMMENT ON COLUMN repair_submission.next_retry_at IS '미확정 제출의 다음 재시도 시각. 첫 전송 전에 예약하고 확정 시 비움 [F-BIK-04]';
COMMENT ON COLUMN repair_submission.retry_reason IS '결과 불명 또는 재요청 가능한 거절 사유 [F-BIK-04]';
COMMENT ON COLUMN repair_submission.result_code IS '최종 결과. 아직 확인 중이면 미정 [F-BIK-04·10]';
COMMENT ON COLUMN repair_submission.resolved_at IS '최종 결과 확정 시각 [F-BIK-04·10]';
COMMENT ON COLUMN repair_submission.result_snapshot IS '당시 남은 사유·근거·거절 사유와 처리 결과를 담은 최초 응답의 data 객체 [F-BIK-04]';
COMMENT ON COLUMN repair_submission.created_at IS '최초 생성 시각';
COMMENT ON COLUMN repair_submission.updated_at IS '마지막 변경 시각';

-- 3.10  특정 제출에서 선택한 점검 사유와 그때의 순번
CREATE TABLE submission_reason (
    submission_id                       varchar(40) NOT NULL,
    reason_id                           varchar(40) NOT NULL,
    selected_seq                        bigint NOT NULL,
    is_eligible                         boolean NOT NULL,
    is_released                         boolean DEFAULT false NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_submission_reason PRIMARY KEY (submission_id, reason_id)
);
COMMENT ON TABLE submission_reason IS '특정 제출에서 선택한 점검 사유와 그때의 순번';
COMMENT ON COLUMN submission_reason.submission_id IS '해당 제출 번호 [F-BIK-04]';
COMMENT ON COLUMN submission_reason.reason_id IS '선택한 사유. 미회수는 해당 근거까지 구분 [F-BIK-04]';
COMMENT ON COLUMN submission_reason.selected_seq IS '관리자 화면에서 실제 확인한 순번 [F-BIK-04]';
COMMENT ON COLUMN submission_reason.is_eligible IS '제출 시 해제 대상으로 인정됐는지 [F-BIK-04]';
COMMENT ON COLUMN submission_reason.is_released IS '확정 시점에 실제 해제했는지 [F-BIK-04]';
COMMENT ON COLUMN submission_reason.created_at IS '최초 생성 시각';
COMMENT ON COLUMN submission_reason.updated_at IS '마지막 변경 시각';

-- 3.11  한 지역에서 자전거 단계로 받은 작업
CREATE TABLE bike_import_job (
    job_id                              varchar(40) NOT NULL,
    source_submission_id                varchar(40) NOT NULL,
    batch_count                         integer NOT NULL,
    last_resume_seq                     bigint  DEFAULT 0 NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_bike_import_job PRIMARY KEY (job_id)
);
COMMENT ON TABLE bike_import_job IS '한 지역에서 자전거 단계로 받은 작업';
COMMENT ON COLUMN bike_import_job.job_id IS 'Integration 작업 번호 [F-BIK-07·10]';
COMMENT ON COLUMN bike_import_job.source_submission_id IS '원래 자동 접수 제출 번호 [F-BIK-07]';
COMMENT ON COLUMN bike_import_job.batch_count IS '받아야 할 전체 묶음 수 [F-BIK-07]';
COMMENT ON COLUMN bike_import_job.last_resume_seq IS '마지막으로 접수한 재개 순번 [F-BIK-07]';
COMMENT ON COLUMN bike_import_job.created_at IS '최초 생성 시각';
COMMENT ON COLUMN bike_import_job.updated_at IS '마지막 변경 시각';

-- 3.12  작업 안에서 한 번 접수한 묶음
CREATE TABLE bike_import_batch (
    job_id                              varchar(40) NOT NULL,
    batch_no                            integer NOT NULL,
    content_hash                        varchar(64) NOT NULL,
    row_count                           integer NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_bike_import_batch PRIMARY KEY (job_id, batch_no)
);
COMMENT ON TABLE bike_import_batch IS '작업 안에서 한 번 접수한 묶음';
COMMENT ON COLUMN bike_import_batch.job_id IS '자전거 작업 번호 [F-BIK-07]';
COMMENT ON COLUMN bike_import_batch.batch_no IS '전송 묶음 순번 [F-BIK-07]';
COMMENT ON COLUMN bike_import_batch.content_hash IS '최초 묶음의 행 순서와 정규화한 입력 전체의 대조값 [F-BIK-07]';
COMMENT ON COLUMN bike_import_batch.row_count IS '실제 접수한 행 수 [F-BIK-07]';
COMMENT ON COLUMN bike_import_batch.created_at IS '최초 생성 시각';
COMMENT ON COLUMN bike_import_batch.updated_at IS '마지막 변경 시각';

-- 3.13  원본 입력 행과 발급받은 자전거의 대응
CREATE TABLE bike_import_row (
    job_id                              varchar(40) NOT NULL,
    row_no                              integer NOT NULL,
    batch_no                            integer NOT NULL,
    source_bike_ref                     text NOT NULL,
    bike_type                           varchar(16) NOT NULL,
    source_public_key                   bytea,
    bike_id                             varchar(40),
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_bike_import_row PRIMARY KEY (job_id, row_no)
);
COMMENT ON TABLE bike_import_row IS '원본 입력 행과 발급받은 자전거의 대응';
COMMENT ON COLUMN bike_import_row.job_id IS '작업 번호 [F-BIK-07]';
COMMENT ON COLUMN bike_import_row.row_no IS 'Integration의 rows[].rowNo. CSV 헤더 1번·첫 데이터 2번. 따옴표 안 줄바꿈은 같은 레코드이며 묶음 분할 시에도 번호 유지 [F-BIK-07·10]';
COMMENT ON COLUMN bike_import_row.batch_no IS '해당 작업의 묶음 번호 [F-BIK-07]';
COMMENT ON COLUMN bike_import_row.source_bike_ref IS '그 파일 안에서만 유효한 원본 자전거 구분값 [F-BIK-07]';
COMMENT ON COLUMN bike_import_row.bike_type IS '정규화한 입력 종류 [F-BIK-07]';
COMMENT ON COLUMN bike_import_row.source_public_key IS '일괄 입력용 공개키 사본. 해당 행의 등록 성공과 함께 비움 [F-BIK-07]';
COMMENT ON COLUMN bike_import_row.bike_id IS '성공 시 발급한 자전거. 실패·미처리 시 없음 [F-BIK-07·10]';
COMMENT ON COLUMN bike_import_row.created_at IS '최초 생성 시각';
COMMENT ON COLUMN bike_import_row.updated_at IS '마지막 변경 시각';

-- 3.14  최초 시도 또는 특정 재개 순번에 포함된 한 행
CREATE TABLE bike_import_attempt (
    job_id                              varchar(40) NOT NULL,
    row_no                              integer NOT NULL,
    resume_seq                          bigint  NOT NULL,
    attempt_status                      varchar(16) DEFAULT 'QUEUED' NOT NULL,
    started_at                          timestamptz,
    finished_at                         timestamptz,
    failure_reason                      text,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_bike_import_attempt PRIMARY KEY (job_id, row_no, resume_seq)
);
COMMENT ON TABLE bike_import_attempt IS '최초 시도 또는 특정 재개 순번에 포함된 한 행';
COMMENT ON COLUMN bike_import_attempt.job_id IS '작업 번호 [F-BIK-07·10]';
COMMENT ON COLUMN bike_import_attempt.row_no IS '대상 원본 행 [F-BIK-07·10]';
COMMENT ON COLUMN bike_import_attempt.resume_seq IS '최초 0, 재개마다 증가하는 순번 [F-BIK-07·10]';
COMMENT ON COLUMN bike_import_attempt.attempt_status IS '행별 저장 단계와 결과 [F-BIK-07·10]';
COMMENT ON COLUMN bike_import_attempt.started_at IS '종료 차단을 검사하고 실제 저장을 시작한 시각 [F-BIK-07·10]';
COMMENT ON COLUMN bike_import_attempt.finished_at IS '실제 성공·실패·차단을 확인한 시각 [F-BIK-07·10]';
COMMENT ON COLUMN bike_import_attempt.failure_reason IS '실패 또는 거절 사유 [F-BIK-07·10]';
COMMENT ON COLUMN bike_import_attempt.created_at IS '최초 생성 시각';
COMMENT ON COLUMN bike_import_attempt.updated_at IS '마지막 변경 시각';

-- 3.15  이 지역의 적용 상태와 다음 예약 한 건
CREATE TABLE tenant_snapshot (
    singleton_id                        smallint DEFAULT 1 NOT NULL,
    current_status                      varchar(16),
    is_registration_allowed             boolean,
    applied_no                          bigint,
    applied_at                          timestamptz,
    latest_change_no                    bigint NOT NULL,
    reservation_no                      bigint,
    scheduled_status                    varchar(16),
    is_scheduled_registration_allowed   boolean,
    scheduled_at                        timestamptz,
    is_recheck_needed                   boolean DEFAULT false NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_tenant_snapshot PRIMARY KEY (singleton_id)
);
COMMENT ON TABLE tenant_snapshot IS '이 지역의 적용 상태와 다음 예약 한 건';
COMMENT ON COLUMN tenant_snapshot.singleton_id IS '지역 안의 단일 사본 [F-BIK-04·09·10]';
COMMENT ON COLUMN tenant_snapshot.current_status IS '실제 적용 상태 [F-BIK-04·09·10]';
COMMENT ON COLUMN tenant_snapshot.is_registration_allowed IS '현재 적용된 자산 등록 판정값 [F-BIK-10]';
COMMENT ON COLUMN tenant_snapshot.applied_no IS '현재 상태가 적용된 번호 [F-BIK-04·09·10]';
COMMENT ON COLUMN tenant_snapshot.applied_at IS '현재 상태가 적용된 시각 [F-BIK-10]';
COMMENT ON COLUMN tenant_snapshot.latest_change_no IS '예약 조작을 포함한 최신 변경 번호 [F-BIK-10]';
COMMENT ON COLUMN tenant_snapshot.reservation_no IS '남은 예약 번호. EV-TNT-02의 예약 번호(예약을 등록한 변경 번호, 숫자) [F-BIK-10]';
COMMENT ON COLUMN tenant_snapshot.scheduled_status IS '예정 상태 [F-BIK-10]';
COMMENT ON COLUMN tenant_snapshot.is_scheduled_registration_allowed IS '예정된 등록 판정값 [F-BIK-10]';
COMMENT ON COLUMN tenant_snapshot.scheduled_at IS '예약 적용 예정 시각 [F-BIK-10]';
COMMENT ON COLUMN tenant_snapshot.is_recheck_needed IS '적용 누락이 의심되어 대조가 필요한지 [F-BIK-10]';
COMMENT ON COLUMN tenant_snapshot.created_at IS '최초 생성 시각';
COMMENT ON COLUMN tenant_snapshot.updated_at IS '마지막 변경 시각';

-- 3.16  실제 운영 종료를 확인한 뒤의 등록 차단 근거
CREATE TABLE registration_block (
    singleton_id                        smallint NOT NULL,
    end_applied_no                      bigint NOT NULL,
    ended_at                            timestamptz NOT NULL,
    blocked_at                          timestamptz NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_registration_block PRIMARY KEY (singleton_id)
);
COMMENT ON TABLE registration_block IS '실제 운영 종료를 확인한 뒤의 등록 차단 근거';
COMMENT ON COLUMN registration_block.singleton_id IS '종료가 확정된 이 지역의 사본 [F-BIK-01·04·07·09·10]';
COMMENT ON COLUMN registration_block.end_applied_no IS '최초로 확인한 실제 종료 적용 번호 [F-BIK-04·09·10]';
COMMENT ON COLUMN registration_block.ended_at IS 'Tenant가 확정한 실제 종료 시각 [F-BIK-04·09·10]';
COMMENT ON COLUMN registration_block.blocked_at IS 'Bike에서 추가 저장을 막기 시작한 시각 [F-BIK-01·04·07·09·10]';
COMMENT ON COLUMN registration_block.created_at IS '최초 생성 시각';
COMMENT ON COLUMN registration_block.updated_at IS '마지막 변경 시각';

-- 3.17  같은 업무 원인에 대한 최초 경보 요청 한 건
CREATE TABLE ops_alert (
    alert_id                            varchar(40) NOT NULL,
    alert_type                          varchar(24) NOT NULL,
    source_key                          text NOT NULL,
    invalid_seq                         bigint,
    outbox_event_id                     uuid NOT NULL,
    sent_at                             timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_ops_alert PRIMARY KEY (alert_id)
);
COMMENT ON TABLE ops_alert IS '같은 업무 원인에 대한 최초 경보 요청 한 건';
COMMENT ON COLUMN ops_alert.alert_id IS 'Notification에 보낼 고정 원인 번호 [F-BIK-04·06·09]';
COMMENT ON COLUMN ops_alert.alert_type IS 'ROOT 경보 종류 [F-BIK-04·06·09]';
COMMENT ON COLUMN ops_alert.source_key IS '정비 번호 또는 자전거 식별번호와 사유·순번의 조합. 입고 오류는 유효한 UUIDv7 입고 번호를 쓰고, 누락·형식 오류 시 원본 이벤트 번호를 쓴다. 이벤트 봉투의 지자체가 관할과 다르면 선택한 번호 앞에 FOREIGN:을 붙여 저장한다. 발행하는 업무 번호에는 접두어를 붙이지 않는다. [F-BIK-04·06·09]';
COMMENT ON COLUMN ops_alert.invalid_seq IS '근거 번호가 누락된 잘못된 미회수 해제 요청의 반영 순번 [F-BIK-06]';
COMMENT ON COLUMN ops_alert.outbox_event_id IS '최초 발행 기록을 찾는 참조 [F-BIK-04·06·09]';
COMMENT ON COLUMN ops_alert.sent_at IS '경보 발행 확인 시각. 미발행이면 없음 [F-BIK-04·06·09]';
COMMENT ON COLUMN ops_alert.created_at IS '최초 생성 시각';
COMMENT ON COLUMN ops_alert.updated_at IS '마지막 변경 시각';

-- 02  이 서비스에서 사용하는 공통 테이블

-- 공통 10장  업무와 함께 저장한 발송 대상 이벤트
-- 발송 기한은 payload.validUntil로 전달하고 수신자가 판정한다.
CREATE TABLE outbox_event (
    event_id                            uuid NOT NULL,
    event_type                          varchar(60) NOT NULL,
    schema_version                      integer NOT NULL,
    topic                               varchar(120) NOT NULL,
    message_key                         varchar(80) NOT NULL,
    tenant_id                           varchar(3),
    payload                             jsonb NOT NULL,
    occurred_at                         timestamptz NOT NULL,
    status                              varchar(20) NOT NULL,
    attempt_count                       integer NOT NULL,
    next_attempt_at                     timestamptz,
    sent_at                             timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_outbox_event PRIMARY KEY (event_id)
);
COMMENT ON TABLE outbox_event IS '업무와 함께 저장한 발송 대상 이벤트';
COMMENT ON COLUMN outbox_event.event_id IS '이벤트 봉투의 eventId. PK';
COMMENT ON COLUMN outbox_event.event_type IS '이벤트 봉투의 eventType';
COMMENT ON COLUMN outbox_event.schema_version IS '이벤트 봉투의 schemaVersion';
COMMENT ON COLUMN outbox_event.topic IS '보낼 토픽';
COMMENT ON COLUMN outbox_event.message_key IS 'Kafka 메시지 키';
COMMENT ON COLUMN outbox_event.tenant_id IS '이벤트 봉투의 tenantId';
COMMENT ON COLUMN outbox_event.payload IS '이벤트 봉투의 payload';
COMMENT ON COLUMN outbox_event.occurred_at IS '이벤트 봉투의 occurredAt';
COMMENT ON COLUMN outbox_event.status IS 'PENDING / SENT / FAILED(재시도를 다 쓰고 실패 토픽으로 보낸 것)';
COMMENT ON COLUMN outbox_event.attempt_count IS '보낸 횟수';
COMMENT ON COLUMN outbox_event.next_attempt_at IS '다음에 보낼 시각';
COMMENT ON COLUMN outbox_event.sent_at IS '보낸 시각';
COMMENT ON COLUMN outbox_event.created_at IS '최초 생성 시각';
COMMENT ON COLUMN outbox_event.updated_at IS '마지막 변경 시각';

-- 공통 10장  업무 번호만으로 중복을 구분할 수 없는 수신 이벤트
CREATE TABLE processed_event (
    event_id                            uuid NOT NULL,
    event_type                          varchar(60) NOT NULL,
    processed_at                        timestamptz NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_processed_event PRIMARY KEY (event_id)
);
COMMENT ON TABLE processed_event IS '업무 번호만으로 중복을 구분할 수 없는 수신 이벤트';
COMMENT ON COLUMN processed_event.event_id IS '받은 이벤트의 eventId. PK';
COMMENT ON COLUMN processed_event.event_type IS '이벤트 종류';
COMMENT ON COLUMN processed_event.processed_at IS '처리한 시각';
COMMENT ON COLUMN processed_event.created_at IS '최초 생성 시각';
COMMENT ON COLUMN processed_event.updated_at IS '마지막 변경 시각';

-- 공통 10장  호출 주체별 요청 본문 비교값과 최초 확정 응답
CREATE TABLE idempotency_key (
    idempotency_key                     varchar(80) NOT NULL,
    api_id                              varchar(20) NOT NULL,
    actor_type                          varchar(10) NOT NULL,
    actor_id                            varchar(80) NOT NULL,
    request_hash                        varchar(64) NOT NULL,
    response_status                     integer,
    response_body                       jsonb,
    expires_at                          timestamptz NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_idempotency_key PRIMARY KEY (api_id, actor_type, actor_id, idempotency_key)
);
COMMENT ON TABLE idempotency_key IS '호출 주체별 요청 본문 비교값과 최초 확정 응답';
COMMENT ON COLUMN idempotency_key.idempotency_key IS '요청이 보낸 키';
COMMENT ON COLUMN idempotency_key.api_id IS 'API 번호(API-PAY-01)';
COMMENT ON COLUMN idempotency_key.actor_type IS 'USER 또는 SERVICE';
COMMENT ON COLUMN idempotency_key.actor_id IS '검증한 계정 번호 또는 호출 서비스 식별자. 중앙은 central.billing, 지역은 001.rental처럼 배포 범위를 포함';
COMMENT ON COLUMN idempotency_key.request_hash IS '요청 본문의 해시. 같은 키에 다른 본문이면 거절';
COMMENT ON COLUMN idempotency_key.response_status IS '처음 확정 응답의 상태 코드. 처리 중이거나 나중에 다시 판정할 응답이면 NULL(3장 4번)';
COMMENT ON COLUMN idempotency_key.response_body IS '처음 응답';
COMMENT ON COLUMN idempotency_key.expires_at IS '지울 시각. 24시간(안)';
COMMENT ON COLUMN idempotency_key.created_at IS '최초 생성 시각';
COMMENT ON COLUMN idempotency_key.updated_at IS '마지막 변경 시각';

-- 공통 10장  발행 대기 이벤트와 요청 중복 방지
ALTER TABLE outbox_event
    ADD CONSTRAINT ck_outbox_tenant CHECK (tenant_id ~ '^[0-9]{3}$'),
    ADD CONSTRAINT ck_outbox_status CHECK (status IN ('PENDING', 'SENT', 'FAILED')),
    ADD CONSTRAINT ck_outbox_attempts CHECK (attempt_count >= 0);
CREATE INDEX ix_outbox_pending ON outbox_event (next_attempt_at) WHERE status = 'PENDING';

-- 확정 응답의 코드·본문만 저장한다. NULL은 미확정이며 진행 단계가 아니다.
-- 직접 등록·단말 연결은 같은 키 행을 잠그고 확정 여부를 다시 확인한다. 정비 진행은 repair_submission에서 읽는다.
-- 204처럼 본문이 없는 확정 응답은 허용한다.
ALTER TABLE idempotency_key
    ADD CONSTRAINT ck_idem_actor CHECK (actor_type IN ('USER', 'SERVICE')),
    ADD CONSTRAINT ck_idem_result CHECK (
        (response_status IS NULL AND response_body IS NULL)
        OR (response_status IS NOT NULL AND response_status BETWEEN 100 AND 599)
    );
CREATE INDEX ix_idem_expires ON idempotency_key (expires_at);

-- 03  업무 제약과 색인

-- 3.1 자전거 식별번호와 운영 상태
-- 서비스가 지역별 시퀀스의 nextval을 받아 지역 번호와 결합한다.
-- 자전거 일련번호는 앞을 0으로 채워 6자리로 만든다. 소진 시 순환하지 않는다.
CREATE SEQUENCE bike_no_seq AS integer MINVALUE 1 MAXVALUE 999999 NO CYCLE;
CREATE SEQUENCE repair_no_seq AS bigint MINVALUE 1 NO CYCLE;

ALTER TABLE bike
    ADD CONSTRAINT uq_bike_no UNIQUE (bike_no),
    -- 지역 스키마·등록 관리자·요청 고유값 단위. 일괄 행의 두 NULL은 서로 충돌하지 않는다.
    ADD CONSTRAINT uq_bike_registration_request UNIQUE (registered_by, registration_request_id),
    ADD CONSTRAINT ck_bike_registration_source CHECK (
        (registered_by IS NULL AND registration_request_id IS NULL AND registration_bike_type IS NULL)
        OR (registered_by IS NOT NULL AND registered_by ~ '[^[:space:]]'
            AND registration_request_id IS NOT NULL
            AND registration_request_id ~ '^[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$'
            AND registration_bike_type IS NOT NULL AND registration_bike_type IN ('STANDARD', 'ELECTRIC'))
    ),
    ADD CONSTRAINT ck_bike_no CHECK (bike_no ~ '^001-[0-9]{6}$' AND right(bike_no, 6) <> '000000'),
    ADD CONSTRAINT ck_bike_type CHECK (bike_type IN ('STANDARD', 'ELECTRIC')),
    ADD CONSTRAINT ck_bike_status CHECK (operation_status IN ('INSPECTION', 'DEVICE_CHECK', 'ACTIVE')),
    ADD CONSTRAINT ck_bike_version CHECK (bike_version >= 1);

CREATE INDEX ix_bike_status_no ON bike (operation_status, bike_no);

-- 공통 멱등 키를 지운 뒤에도 등록 당시의 키·종류·반환할 ID를 보존한다.
CREATE FUNCTION guard_bike_registration() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'INSERT' THEN
        IF NEW.registration_bike_type IS NOT NULL AND NEW.registration_bike_type IS DISTINCT FROM NEW.bike_type THEN
            RAISE EXCEPTION '직접 등록 시 최초 종류와 등록 종류가 일치해야 합니다.' USING ERRCODE = '23514';
        END IF;
    ELSIF ROW(NEW.bike_id, NEW.registered_by, NEW.registration_request_id, NEW.registration_bike_type)
          IS DISTINCT FROM ROW(OLD.bike_id, OLD.registered_by, OLD.registration_request_id, OLD.registration_bike_type) THEN
        RAISE EXCEPTION '자전거 ID와 최초 등록 근거는 변경할 수 없습니다.' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER guard_bike_registration_origin
    BEFORE INSERT OR UPDATE OF bike_id, registered_by, registration_request_id, registration_bike_type ON bike
    FOR EACH ROW EXECUTE FUNCTION guard_bike_registration();

-- 번호를 변경하거나 자전거를 삭제한 뒤 같은 번호를 다시 쓰는 일을 막는다.
CREATE FUNCTION reject_issued_number_change() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION '% 테이블의 발급 번호를 변경하거나 삭제할 수 없습니다.', TG_TABLE_NAME
        USING ERRCODE = '23514';
END;
$$;

CREATE TRIGGER guard_bike_no
    BEFORE UPDATE OF bike_no ON bike
    FOR EACH ROW WHEN (OLD.bike_no IS DISTINCT FROM NEW.bike_no)
    EXECUTE FUNCTION reject_issued_number_change();

CREATE TRIGGER guard_bike_delete
    BEFORE DELETE ON bike
    FOR EACH ROW EXECUTE FUNCTION reject_issued_number_change();

-- 3.2 자전거 종류 변경 이력
ALTER TABLE bike_type_change
    ADD CONSTRAINT fk_bike_type_change_bike FOREIGN KEY (bike_id) REFERENCES bike (bike_id) ON DELETE RESTRICT,
    ADD CONSTRAINT ck_type_change_before CHECK (before_type IN ('STANDARD', 'ELECTRIC')),
    ADD CONSTRAINT ck_type_change_after CHECK (after_type IN ('STANDARD', 'ELECTRIC')),
    ADD CONSTRAINT ck_type_change_different CHECK (before_type <> after_type),
    ADD CONSTRAINT ck_type_change_reason CHECK (change_reason ~ '[^[:space:]]');

CREATE INDEX ix_type_change_bike ON bike_type_change (bike_id, created_at DESC);

-- 3.3 단말 연결과 교체
-- 교체 종류는 새 연결에, 검증 중단 시각·사유는 기존 연결에 기록한다(D-BIK-11).
ALTER TABLE device_binding
    ADD CONSTRAINT fk_device_binding_bike FOREIGN KEY (bike_id) REFERENCES bike (bike_id) ON DELETE RESTRICT,
    ADD CONSTRAINT ck_binding_kind CHECK (change_kind IN ('INITIAL', 'REPLACE', 'LOST', 'STOLEN')),
    ADD CONSTRAINT ck_binding_reason CHECK (
        (change_kind = 'INITIAL' AND change_reason IS NULL)
        OR (change_kind <> 'INITIAL' AND change_reason IS NOT NULL AND change_reason ~ '[^[:space:]]')
    ),
    ADD CONSTRAINT ck_binding_actor CHECK (
        (change_kind = 'INITIAL' AND device_id IS NULL AND bound_by IS NULL)
        OR (device_id IS NOT NULL AND device_id ~ '^[^[:space:]]+$'
            AND bound_by IS NOT NULL AND bound_by ~ '^[^[:space:]]+$')
    ),
    ADD CONSTRAINT ck_binding_fingerprint CHECK (
        key_fingerprint ~ '^[0-9a-f]{64}$'
        AND (public_key IS NULL OR (octet_length(public_key) = 32
            AND key_fingerprint = encode(sha256(public_key), 'hex')))
    ),
    ADD CONSTRAINT ck_binding_times CHECK (
        (unbound_at IS NULL OR unbound_at >= bound_at)
        AND (expires_at IS NULL OR (unbound_at IS NOT NULL AND expires_at = unbound_at + INTERVAL '24 hours'))
        AND (revoked_at IS NULL OR (unbound_at IS NOT NULL AND revoked_at >= unbound_at))
        AND (revoked_at IS NULL) = (revocation_reason IS NULL)
    ),
    ADD CONSTRAINT uq_incident_request UNIQUE (incident_by, incident_request_id),
    ADD CONSTRAINT ck_incident CHECK (
        num_nonnulls(incident_request_id, incident_by, incident_kind, incident_at) = 0
        OR (num_nonnulls(incident_request_id, incident_by, incident_kind, incident_at) = 4
            AND incident_request_id ~ '^[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$'
            AND incident_by ~ '[^[:space:]]' AND incident_kind IN ('LOST','STOLEN')
            AND key_state = 'RETIRED' AND revoked_at IS NOT NULL
            AND ((incident_kind = revocation_reason AND incident_at = revoked_at)
                OR (revocation_reason IN ('PREV_LOST','PREV_STOLEN') AND incident_at >= revoked_at))
            AND (expires_at IS NULL OR incident_at < expires_at))
    ),
    ADD CONSTRAINT ck_binding_state CHECK (
        (key_state = 'CURRENT' AND public_key IS NOT NULL
            AND unbound_at IS NULL AND expires_at IS NULL AND revoked_at IS NULL)
        OR (key_state = 'PREVIOUS' AND public_key IS NOT NULL
            AND unbound_at IS NOT NULL AND expires_at IS NOT NULL AND revoked_at IS NULL)
        OR (key_state = 'RETIRED' AND public_key IS NULL AND expires_at IS NOT NULL AND revoked_at IS NULL)
        OR (key_state = 'RETIRED' AND public_key IS NULL AND expires_at IS NULL
            AND revoked_at IS NOT NULL AND revoked_at = unbound_at AND revocation_reason IN ('LOST', 'STOLEN'))
        OR (key_state = 'RETIRED' AND public_key IS NULL AND expires_at IS NOT NULL
            AND incident_at IS NOT NULL AND revocation_reason IN ('LOST','STOLEN'))
        OR (key_state IN ('HELD', 'RETIRED') AND public_key IS NULL AND expires_at IS NOT NULL
            AND revoked_at IS NOT NULL AND revoked_at < expires_at AND revocation_reason IN ('PREV_LOST', 'PREV_STOLEN'))
    );

CREATE UNIQUE INDEX uq_binding_slot ON device_binding (bike_id, key_state)
    WHERE key_state IN ('CURRENT', 'PREVIOUS');
CREATE UNIQUE INDEX uq_binding_device ON device_binding (device_id)
    WHERE key_state = 'CURRENT' AND device_id IS NOT NULL;
-- 사고 단말은 종료 후에도 지문을 점유한다. 같이 제외한 별도 사고가 없는 직전 키만 원래 만료 뒤 해제한다.
CREATE UNIQUE INDEX uq_binding_key ON device_binding (key_fingerprint)
    WHERE key_state IN ('CURRENT', 'PREVIOUS', 'HELD') OR incident_at IS NOT NULL OR revocation_reason IN ('LOST', 'STOLEN');
CREATE INDEX ix_binding_expiry ON device_binding (expires_at) WHERE key_state IN ('PREVIOUS', 'HELD');

-- 키 정리나 이력 삭제로 사고 키의 지문을 다시 사용할 수 없게 한다.
CREATE FUNCTION guard_revoked_binding() RETURNS trigger
LANGUAGE plpgsql AS $guard$
BEGIN
    IF TG_OP = 'DELETE' OR NEW.key_fingerprint IS DISTINCT FROM OLD.key_fingerprint
        OR NEW.binding_id IS DISTINCT FROM OLD.binding_id
        OR NEW.bike_id IS DISTINCT FROM OLD.bike_id
        OR NEW.unbound_at IS DISTINCT FROM OLD.unbound_at
        OR (OLD.incident_at IS NOT NULL AND
            ROW(NEW.incident_request_id, NEW.incident_by, NEW.incident_kind, NEW.incident_at)
            IS DISTINCT FROM ROW(OLD.incident_request_id, OLD.incident_by, OLD.incident_kind, OLD.incident_at))
        OR (OLD.incident_at IS NULL AND NEW.incident_at IS NOT NULL AND OLD.key_state <> 'HELD')
        OR NEW.revoked_at IS DISTINCT FROM OLD.revoked_at
        OR NEW.revocation_reason IS DISTINCT FROM OLD.revocation_reason
        OR NEW.expires_at IS DISTINCT FROM OLD.expires_at
        OR (NEW.key_state IS DISTINCT FROM OLD.key_state AND NOT (
            OLD.key_state = 'HELD' AND NEW.key_state = 'RETIRED' AND ((NEW.incident_at IS NULL AND OLD.expires_at <= clock_timestamp())
                OR (NEW.incident_at IS NOT NULL AND OLD.expires_at > NEW.incident_at))
        )) THEN
        RAISE EXCEPTION '검증 중단 이력과 재사용 차단을 변경할 수 없습니다.' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$guard$;

CREATE TRIGGER guard_revoked_binding
    BEFORE UPDATE OR DELETE ON device_binding
    FOR EACH ROW WHEN (OLD.revoked_at IS NOT NULL)
    EXECUTE FUNCTION guard_revoked_binding();

-- 공개키 원문을 지우는 바로 그 갱신에서도 원래 지문을 보존한다.
CREATE TRIGGER guard_binding_fingerprint
    BEFORE UPDATE OF key_fingerprint ON device_binding
    FOR EACH ROW WHEN (OLD.key_fingerprint IS DISTINCT FROM NEW.key_fingerprint)
    EXECUTE FUNCTION guard_revoked_binding();

-- 3.4 사유별 현재 상태와 마지막 순번
ALTER TABLE bike_reason
    ADD CONSTRAINT fk_bike_reason_bike FOREIGN KEY (bike_id) REFERENCES bike (bike_id) ON DELETE RESTRICT,
    ADD CONSTRAINT ck_reason_type CHECK (reason_type IN (
        'BREAKDOWN_REPORT', 'FIELD_FAULT', 'BAD_SIGNATURE', 'COMM_FAULT',
        'POST_RIDE_CHECK', 'UNRECOVERED', 'LTE_FAULT'
    )),
    ADD CONSTRAINT ck_reason_seq CHECK (last_seq > 0),
    ADD CONSTRAINT ck_reason_basis CHECK (
        (reason_type = 'UNRECOVERED' AND basis_id IS NOT NULL AND basis_id ~ '[^[:space:]]')
        OR (reason_type <> 'UNRECOVERED' AND basis_id IS NULL)
    ),
    ADD CONSTRAINT ck_reason_state CHECK (
        reason_state IN ('ACTIVE', 'INACTIVE')
        OR (reason_type = 'UNRECOVERED' AND reason_state IN ('CORRECTED', 'RELEASED_FIRST'))
    ),
    ADD CONSTRAINT ck_reason_assigned CHECK ((reason_state = 'ACTIVE') = (assigned_at IS NOT NULL));

CREATE UNIQUE INDEX uq_reason_single ON bike_reason (bike_id, reason_type) WHERE basis_id IS NULL;
CREATE UNIQUE INDEX uq_reason_basis ON bike_reason (bike_id, reason_type, basis_id) WHERE basis_id IS NOT NULL;
CREATE INDEX ix_reason_open ON bike_reason (reason_type, bike_id) WHERE reason_state = 'ACTIVE';

-- 3.5 지정과 정비 해제는 같은 순번에 별도 이력으로 기록한다.
ALTER TABLE reason_change
    ADD CONSTRAINT fk_reason_change_bike_reason FOREIGN KEY (reason_id) REFERENCES bike_reason (reason_id) ON DELETE RESTRICT,
    ADD CONSTRAINT fk_reason_change_repair_submission FOREIGN KEY (submission_id)
        REFERENCES repair_submission (submission_id) ON DELETE RESTRICT,
    ADD CONSTRAINT uq_reason_change_seq UNIQUE (reason_id, applied_seq, source_kind),
    ADD CONSTRAINT ck_change_seq CHECK (applied_seq > 0),
    ADD CONSTRAINT ck_change_state CHECK (state_after IN ('ACTIVE', 'INACTIVE', 'CORRECTED', 'RELEASED_FIRST')),
    ADD CONSTRAINT ck_change_action CHECK (
        (source_kind = 'REPAIR' AND submission_id IS NOT NULL
            AND action_code = 'RELEASE' AND outcome = 'APPLIED' AND state_after = 'INACTIVE')
        OR (source_kind = 'RENTAL' AND submission_id IS NULL AND (
            (action_code = 'ASSIGN' AND (
                (outcome = 'APPLIED' AND state_after = 'ACTIVE') OR outcome = 'SEQ_ONLY'
            ))
            OR (action_code = 'RELEASE' AND (
                (outcome IN ('APPLIED', 'SEQ_ONLY') AND state_after <> 'ACTIVE')
                OR outcome = 'INVALID_RELEASE'
            ))
        ))
    );

-- 3.6~3.7 정비센터와 버전별 원본
ALTER TABLE maintenance_center
    ADD CONSTRAINT ck_center_name CHECK (center_name ~ '[^[:space:]]'),
    ADD CONSTRAINT ck_center_address CHECK (address ~ '[^[:space:]]'),
    ADD CONSTRAINT ck_center_latitude CHECK (latitude BETWEEN -90 AND 90),
    ADD CONSTRAINT ck_center_longitude CHECK (longitude BETWEEN -180 AND 180),
    ADD CONSTRAINT ck_center_status CHECK (use_status IN ('ENABLED', 'DISABLED')),
    ADD CONSTRAINT ck_center_version CHECK (center_version >= 1);

-- 변경 직후의 업무 값 다섯 개만 JSON에 담는다. 센터 번호와 버전은 PK에 있다.
ALTER TABLE center_change
    ADD CONSTRAINT fk_center_change_maintenance_center FOREIGN KEY (center_id)
        REFERENCES maintenance_center (center_id) ON DELETE RESTRICT,
    ADD CONSTRAINT ck_center_change_version CHECK (center_version >= 1),
    ADD CONSTRAINT uq_center_registration UNIQUE (changed_by, registration_key),
    ADD CONSTRAINT ck_center_registration CHECK (
        (center_version = 1 AND registration_key IS NOT NULL AND registration_hash IS NOT NULL
         AND registration_key ~ '^[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$'
         AND registration_hash ~ '^[0-9a-f]{64}$' AND center_snapshot ->> 'useStatus' = 'ENABLED')
        OR (center_version > 1 AND registration_key IS NULL AND registration_hash IS NULL)
    ),
    ADD CONSTRAINT ck_center_change_reason CHECK (
        center_version = 1 OR (change_reason IS NOT NULL AND change_reason ~ '[^[:space:]]')
    ),
    ADD CONSTRAINT ck_center_snapshot CHECK (
        jsonb_typeof(center_snapshot) = 'object'
        AND center_snapshot ?& ARRAY['centerName', 'address', 'latitude', 'longitude', 'useStatus']
        AND center_snapshot - ARRAY['centerName', 'address', 'latitude', 'longitude', 'useStatus'] = '{}'::jsonb
        AND jsonb_typeof(center_snapshot -> 'centerName') = 'string'
        AND center_snapshot ->> 'centerName' ~ '[^[:space:]]'
        AND jsonb_typeof(center_snapshot -> 'address') = 'string'
        AND center_snapshot ->> 'address' ~ '[^[:space:]]'
        AND jsonb_typeof(center_snapshot -> 'latitude') = 'number'
        AND center_snapshot -> 'latitude' BETWEEN '-90'::jsonb AND '90'::jsonb
        AND jsonb_typeof(center_snapshot -> 'longitude') = 'number'
        AND center_snapshot -> 'longitude' BETWEEN '-180'::jsonb AND '180'::jsonb
        AND center_snapshot -> 'useStatus' IN ('"ENABLED"'::jsonb, '"DISABLED"'::jsonb)
    );

-- 센터가 변경돼도 최초 등록 이력은 멱등 응답의 원본으로 유지한다.
CREATE FUNCTION guard_first_center_change() RETURNS trigger
LANGUAGE plpgsql AS $guard$
BEGIN
    IF TG_OP = 'DELETE' OR (to_jsonb(NEW) - 'updated_at') IS DISTINCT FROM (to_jsonb(OLD) - 'updated_at') THEN
        RAISE EXCEPTION '정비센터 최초 등록 이력을 덮어쓰거나 삭제할 수 없습니다.' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$guard$;
CREATE TRIGGER guard_first_center_change
    BEFORE UPDATE OR DELETE ON center_change FOR EACH ROW
    WHEN (OLD.center_version = 1)
    EXECUTE FUNCTION guard_first_center_change();

-- 3.8 고장 입고별 작업과 운영 종료에 따른 증빙 마감
ALTER TABLE repair_task
    ADD CONSTRAINT fk_repair_task_bike FOREIGN KEY (bike_id) REFERENCES bike (bike_id) ON DELETE RESTRICT,
    ADD CONSTRAINT fk_repair_task_maintenance_center FOREIGN KEY (center_id)
        REFERENCES maintenance_center (center_id) ON DELETE RESTRICT,
    ADD CONSTRAINT ck_task_status CHECK (task_status IN ('READY', 'PROCESSING', 'VERIFYING', 'COMPLETED')),
    ADD CONSTRAINT ck_task_completed CHECK ((task_status = 'COMPLETED') = (completed_at IS NOT NULL)),
    ADD CONSTRAINT ck_task_evidence CHECK (
        (evidence_closed_at IS NULL AND handover_ref IS NULL)
        OR (task_status = 'READY' AND evidence_closed_at IS NOT NULL
            AND handover_ref IS NOT NULL AND handover_ref = intake_id
            AND handover_ref ~ '[^[:space:]]')
    );

CREATE INDEX ix_task_queue ON repair_task (center_id, received_at)
    WHERE task_status = 'READY' AND evidence_closed_at IS NULL;
CREATE INDEX ix_task_last ON repair_task (bike_id, completed_at DESC) WHERE task_status = 'COMPLETED';

-- 3.9 정비 결과 제출
-- Rental 요청 전 부분 해결은 정비 번호 없이 확정할 수 있다. E4·E7 최종 거절에는 최초 정비 번호가 필요하다.
ALTER TABLE repair_submission
    ADD CONSTRAINT fk_repair_submission_repair_task FOREIGN KEY (intake_id) REFERENCES repair_task (intake_id) ON DELETE RESTRICT,
    ADD CONSTRAINT uq_submit_intake_id UNIQUE (intake_id, submission_id),
    ADD CONSTRAINT uq_submit_review UNIQUE (reviewed_submission_id),
    ADD CONSTRAINT ck_submit_review CHECK (reviewed_submission_id <> submission_id),
    ADD CONSTRAINT fk_submit_review FOREIGN KEY (intake_id, reviewed_submission_id)
        REFERENCES repair_submission (intake_id, submission_id) ON DELETE RESTRICT,
    ADD CONSTRAINT uq_submit_repair_no UNIQUE (repair_no),
    ADD CONSTRAINT ck_submit_repair_no CHECK (repair_no ~ '^001-[0-9]+$'),
    ADD CONSTRAINT ck_submit_request CHECK (
        num_nonnulls(repair_no, initial_bike_version, first_requested_at) IN (0, 3)
    ),
    ADD CONSTRAINT ck_submit_version CHECK (initial_bike_version >= 1),
    ADD CONSTRAINT ck_submit_retries CHECK (retry_count >= 0),
    ADD CONSTRAINT ck_submit_retry_reason CHECK (retry_reason IN ('NO_REPLY', 'KEY_PENDING', 'LIMIT_PENDING')),
    ADD CONSTRAINT ck_submit_result CHECK (result_code IN ('COMPLETED', 'PARTIAL', 'REJECTED')),
    ADD CONSTRAINT ck_submit_rejection CHECK (
        CASE WHEN result_code = 'REJECTED' THEN
            repair_no IS NOT NULL AND COALESCE(result_snapshot ->> 'rejectionReason', '') IN
                ('NOT_IN_MAINTENANCE', 'BIKE_NOT_REGISTERED', 'RENTAL_REQUEST_ERROR')
        ELSE (result_snapshot ->> 'rejectionReason') IS NULL END
    ),
    ADD CONSTRAINT ck_submit_resolved CHECK (
        num_nonnulls(result_code, resolved_at, result_snapshot) IN (0, 3)
    ),
    ADD CONSTRAINT ck_submit_retry_schedule CHECK (
        (result_code IS NULL AND repair_no IS NOT NULL AND next_retry_at IS NOT NULL)
        OR (result_code IS NOT NULL AND next_retry_at IS NULL)
    ),
    ADD CONSTRAINT ck_submit_completed CHECK (result_code <> 'COMPLETED' OR repair_no IS NOT NULL);

CREATE TRIGGER guard_repair_no
    BEFORE UPDATE OF repair_no ON repair_submission
    FOR EACH ROW WHEN (OLD.repair_no IS NOT NULL AND OLD.repair_no IS DISTINCT FROM NEW.repair_no)
    EXECUTE FUNCTION reject_issued_number_change();

CREATE UNIQUE INDEX uq_submit_open ON repair_submission (intake_id) WHERE result_code IS NULL;
CREATE INDEX ix_submit_retry ON repair_submission (next_retry_at) WHERE result_code IS NULL;
CREATE INDEX ix_submit_task ON repair_submission (intake_id, submitted_at);

-- 3.10 제출 시 선택한 사유와 실제 해제 여부
-- 선택 오류(E6)는 접수 전 검증에서 거절한다. 제출·선택 행을 만들지 않으며 E7 확인 대상을 유지한다.
ALTER TABLE submission_reason
    ADD CONSTRAINT fk_submission_reason_repair_submission FOREIGN KEY (submission_id)
        REFERENCES repair_submission (submission_id) ON DELETE RESTRICT,
    ADD CONSTRAINT fk_submission_reason_bike_reason FOREIGN KEY (reason_id) REFERENCES bike_reason (reason_id) ON DELETE RESTRICT,
    ADD CONSTRAINT ck_selection_seq CHECK (selected_seq > 0),
    ADD CONSTRAINT ck_selection_release CHECK (NOT is_released OR is_eligible);

-- 3.11~3.13 일괄 등록 작업, 묶음과 원본 행
ALTER TABLE bike_import_job
    ADD CONSTRAINT ck_import_batch_count CHECK (batch_count > 0),
    ADD CONSTRAINT ck_import_last_resume CHECK (last_resume_seq >= 0);

ALTER TABLE bike_import_batch
    ADD CONSTRAINT fk_bike_import_batch_bike_import_job FOREIGN KEY (job_id)
        REFERENCES bike_import_job (job_id) ON DELETE RESTRICT,
    ADD CONSTRAINT ck_import_batch_no CHECK (batch_no >= 1),
    ADD CONSTRAINT ck_import_row_count CHECK (row_count BETWEEN 1 AND 5000);

ALTER TABLE bike_import_row
    ADD CONSTRAINT fk_bike_import_row_bike_import_batch FOREIGN KEY (job_id, batch_no)
        REFERENCES bike_import_batch (job_id, batch_no) ON DELETE RESTRICT,
    ADD CONSTRAINT fk_bike_import_row_bike FOREIGN KEY (bike_id) REFERENCES bike (bike_id) ON DELETE RESTRICT,
    ADD CONSTRAINT uq_import_ref UNIQUE (job_id, source_bike_ref),
    ADD CONSTRAINT uq_import_bike UNIQUE (bike_id),
    ADD CONSTRAINT ck_import_row_no CHECK (row_no >= 2),
    ADD CONSTRAINT ck_import_bike_type CHECK (bike_type IN ('STANDARD', 'ELECTRIC')),
    -- U+0000은 text·jsonb로 변환할 수 없으므로 애플리케이션이 DB에 전달하기 전에 검사한다.
    ADD CONSTRAINT ck_import_ref CHECK (octet_length(source_bike_ref) BETWEEN 1 AND 2048 AND source_bike_ref !~ '^[[:space:]]|[[:space:]]$');

-- 3.14 최초 저장과 재개 시도
-- 재개 대상은 같은 작업·순번에 1~5,000행. WRITING 전환과 성공·실패 처리는 한 트랜잭션이다.
-- 종료 차단 또는 입력 거절은 실제 저장을 시작하기 전에도 확정될 수 있다.
ALTER TABLE bike_import_attempt
    ADD CONSTRAINT fk_bike_import_attempt_bike_import_row FOREIGN KEY (job_id, row_no)
        REFERENCES bike_import_row (job_id, row_no) ON DELETE RESTRICT,
    ADD CONSTRAINT ck_attempt_seq CHECK (resume_seq >= 0),
    ADD CONSTRAINT ck_attempt_status CHECK (
        attempt_status IN ('QUEUED', 'WRITING', 'HELD', 'SUCCEEDED', 'FAILED', 'REJECTED', 'BLOCKED')
    ),
    ADD CONSTRAINT ck_attempt_failure CHECK (
        attempt_status NOT IN ('FAILED', 'REJECTED', 'HELD')
        OR (failure_reason IS NOT NULL AND failure_reason ~ '[^[:space:]]')
    ),
    ADD CONSTRAINT ck_attempt_finished CHECK (
        (attempt_status IN ('QUEUED', 'WRITING', 'HELD')) = (finished_at IS NULL)
    );

CREATE UNIQUE INDEX uq_attempt_success ON bike_import_attempt (job_id, row_no)
    WHERE attempt_status = 'SUCCEEDED';
CREATE INDEX ix_attempt_set ON bike_import_attempt (job_id, resume_seq, row_no);
CREATE INDEX ix_attempt_work ON bike_import_attempt (attempt_status, job_id, row_no);

-- 3.15~3.16 지역 상태 사본과 실제 종료에 따른 차단
-- 예약 변경 번호와 실제 적용 번호는 각각 비교한다. 예약만으로 등록을 차단하지 않는다.
-- 01·07은 저장 직전 같은 트랜잭션에서 registration_block에 SHARE 잠금을 잡고
-- 다음 문장으로 차단 이력을 확인한다(READ COMMITTED). 10의 최초 차단 INSERT와 직렬화한다.
-- 04·09는 사본의 실제 종료와 차단 근거를 대조해 정비 대기 건을 증빙 마감한다.
ALTER TABLE tenant_snapshot
    ADD CONSTRAINT ck_tenant_singleton CHECK (singleton_id = 1),
    ADD CONSTRAINT ck_bike_tenant_current_values CHECK (
        num_nonnulls(current_status, is_registration_allowed, applied_no, applied_at) IN (0, 4)
    ),
    ADD CONSTRAINT ck_tenant_status CHECK (
        current_status IN ('REGISTERED', 'READY', 'ACTIVE', 'PAUSED', 'ENDED')
    ),
    ADD CONSTRAINT ck_tenant_scheduled_status CHECK (
        scheduled_status IN ('PAUSED', 'ENDED')
    ),
    ADD CONSTRAINT ck_tenant_reservation CHECK (
        num_nonnulls(reservation_no, scheduled_status, is_scheduled_registration_allowed, scheduled_at) IN (0, 4)
        AND (reservation_no IS NULL OR reservation_no BETWEEN 0 AND 9007199254740991)
    );

ALTER TABLE registration_block
    ADD CONSTRAINT fk_registration_block_tenant_snapshot FOREIGN KEY (singleton_id)
        REFERENCES tenant_snapshot (singleton_id) ON DELETE RESTRICT;

-- 3.17 운영 경보
-- 미등록 자전거나 근거 누락도 경보 대상이다. 원인과 발행 이벤트는 논리 참조로 둔다.
ALTER TABLE ops_alert
    ADD CONSTRAINT uq_alert_source UNIQUE (alert_type, source_key),
    ADD CONSTRAINT ck_alert_type CHECK (
        alert_type IN ('UNKNOWN_BIKE', 'INVALID_RELEASE', 'BAD_INTAKE', 'REPAIR_DELAY')
    );

-- 04  수정 시각 관리
-- 애플리케이션이 변경 시각을 직접 갱신하지 않은 경우에만 보완한다.
-- 같은 값으로 재시도할 때는 수정 시각을 바꾸지 않는다.
CREATE FUNCTION touch_updated_at() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog
AS $touch$
BEGIN
    IF NEW.updated_at IS NOT DISTINCT FROM OLD.updated_at AND NEW IS DISTINCT FROM OLD THEN
        NEW.updated_at := statement_timestamp();
    END IF;
    RETURN NEW;
END;
$touch$;

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON bike
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON bike_type_change
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON device_binding
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON bike_reason
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON reason_change
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON maintenance_center
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON center_change
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON repair_task
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON repair_submission
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON submission_reason
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON bike_import_job
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON bike_import_batch
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON bike_import_row
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON bike_import_attempt
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON tenant_snapshot
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON registration_block
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON ops_alert
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON outbox_event
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON processed_event
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON idempotency_key
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();

COMMIT;
