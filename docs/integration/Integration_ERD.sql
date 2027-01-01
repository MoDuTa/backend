-- 모두타 데이터베이스 설계안 · PostgreSQL
-- 사용법   새 DB 또는 비어 있는 대상 스키마에서 파일 전체를 단독으로 실행한다.
-- 주의     지자체 001용 설계 예시다. 다른 지역에는 세 자리 지역 번호와 스키마 접두어를 함께 바꾼다.
--          현재 운영 중인 DB의 변경 스크립트로 사용하지 않는다.
-- 범위     데이터 삭제, 계정 발급, 권한 부여, 외부 서비스 호출은 포함하지 않는다.
--          애플리케이션은 서비스별 전용 계정과 해당 지역의 스키마를 사용한다.

BEGIN;

-- 모두타   /   Integration · 데이터 연동   /   r001_integration
-- 기준  Integration_ERD.md · Integration 8505552, Policy·Tenant 6efeae5 및 Tenant e873209 기반 검토본 · 2026-12-20 회원 이관 방식 단일화 · 2026-12-21 사전 등록·첫 로그인 뒤 권리 반영 · 공통 API·DB 규격 5·7·10장
-- 업무 33개, 공통 2개. 다른 서비스의 번호는 참조값으로만 저장한다.
-- 지역 001의 초기 설치 예시. 같은 이름의 테이블이 이미 있으면 실패한다.
CREATE SCHEMA IF NOT EXISTS r001_integration;
SET LOCAL search_path TO r001_integration;

-- 01  업무 테이블

-- 3.1  현재 지자체 상태와 적용 전 예약
CREATE TABLE tenant_state (
    singleton_id                        integer DEFAULT 1 NOT NULL,
    status                              varchar(24) NOT NULL,
    decision_flags                      jsonb NOT NULL,
    applied_no                          bigint NOT NULL,
    applied_at                          timestamptz NOT NULL,
    change_no                           bigint NOT NULL,
    reservation_no                      bigint,
    scheduled_status                    varchar(24),
    scheduled_flags                     jsonb,
    scheduled_at                        timestamptz,
    checked_at                          timestamptz,
    migration_scope                     varchar(16) DEFAULT 'UNKNOWN' NOT NULL,
    scope_org_ids                       jsonb,
    scope_ref                           text,
    scope_confirmed_at                  timestamptz,
    service_opened_at                   timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_tenant_state PRIMARY KEY (singleton_id)
);
COMMENT ON TABLE tenant_state IS '현재 지자체 상태와 적용 전 예약';
COMMENT ON COLUMN tenant_state.singleton_id IS '지역 안에서 한 자리만 사용 [F-ITG-04·05·06·08·09·10·11·14·15]';
COMMENT ON COLUMN tenant_state.status IS '실제 상태 [F-ITG-04·05·08·09·10·11·14·15·16]';
COMMENT ON COLUMN tenant_state.decision_flags IS 'F-TNT-14의 현재 업무별 허용값 [F-ITG-04·05·09·10·15·16]';
COMMENT ON COLUMN tenant_state.applied_no IS '실제 적용 번호 [F-ITG-05·15·16]';
COMMENT ON COLUMN tenant_state.applied_at IS '실제 효력 발생 시각 [F-ITG-05·15]';
COMMENT ON COLUMN tenant_state.change_no IS '예약 변경·취소도 포함한 최신 번호 [F-ITG-05·15]';
COMMENT ON COLUMN tenant_state.reservation_no IS '남아 있는 예약 번호. EV-TNT-02의 예약 번호(예약을 등록한 변경 번호, 숫자) [F-ITG-05·15]';
COMMENT ON COLUMN tenant_state.scheduled_status IS '적용 전 상태 [F-ITG-05·15]';
COMMENT ON COLUMN tenant_state.scheduled_flags IS '예약된 판정값 [F-ITG-05·15]';
COMMENT ON COLUMN tenant_state.scheduled_at IS '예정 시각 [F-ITG-05·15]';
COMMENT ON COLUMN tenant_state.checked_at IS '원본과 마지막으로 대조한 시각 [F-ITG-05·15·16]';
COMMENT ON COLUMN tenant_state.migration_scope IS '승인된 전환 대상 유무. 미확인은 UNKNOWN [F-ITG-06·08·15·16]';
COMMENT ON COLUMN tenant_state.scope_org_ids IS '승인된 기존 운영기관 코드 목록. 대상 없음은 빈 배열 [F-ITG-06·08·15·16]';
COMMENT ON COLUMN tenant_state.scope_ref IS '지역별 전환 대상·전국 코드 대조 결과를 포함하는 승인 판 참조 [F-ITG-06·08·15·16]';
COMMENT ON COLUMN tenant_state.scope_confirmed_at IS '대상 목록 또는 대상 없음을 확인한 시각 [F-ITG-06·08·15·16]';
COMMENT ON COLUMN tenant_state.service_opened_at IS '서비스 개시 시각. 최초 활성 전환의 실제 적용 시각을 한 번만 기록. 보관 기한은 이 값 + 3년 [F-ITG-05·08·09·10·15]';
COMMENT ON COLUMN tenant_state.created_at IS '최초 생성 시각';
COMMENT ON COLUMN tenant_state.updated_at IS '마지막 변경 시각';

-- 3.2  승인된 기관·시스템·종류별 읽기 설정 한 판
CREATE TABLE source_config (
    config_id                           varchar(40) NOT NULL,
    legacy_org_id                       varchar(40) NOT NULL,
    source_system_id                    varchar(40) NOT NULL,
    data_kind                           varchar(24) NOT NULL,
    format_version                      varchar(40) NOT NULL,
    mapping_version                     varchar(40) NOT NULL,
    location_ref                        text NOT NULL,
    valid_from                          timestamptz NOT NULL,
    valid_until                         timestamptz,
    is_number_reused                    boolean NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_source_config PRIMARY KEY (config_id)
);
COMMENT ON TABLE source_config IS '승인된 기관·시스템·종류별 읽기 설정 한 판';
COMMENT ON COLUMN source_config.config_id IS '지역 설정 번호 [F-ITG-01·02·03·06·07·08·13·15·16]';
COMMENT ON COLUMN source_config.legacy_org_id IS '기존 운영기관 고정 코드 [F-ITG-01·02·06·07·08·09·12·13·15·16]';
COMMENT ON COLUMN source_config.source_system_id IS '원천 시스템 고정 코드 [F-ITG-01·06~11·13·15·16]';
COMMENT ON COLUMN source_config.data_kind IS '읽을 수 있는 자료 구분 [F-ITG-01·03·06·07·08·13·15·16]';
COMMENT ON COLUMN source_config.format_version IS '승인한 파일 규격 버전 [F-ITG-01·03·06·07·08·13·15·16]';
COMMENT ON COLUMN source_config.mapping_version IS '원천 코드·열·단위 대응표 버전 [F-ITG-03·06·07·08·13·15·16]';
COMMENT ON COLUMN source_config.location_ref IS '비공개 S3의 허용 위치 참조. 인증 정보 제외 [F-ITG-01·03·06·07·13·15·16]';
COMMENT ON COLUMN source_config.valid_from IS '수집 허용 시작 [F-ITG-01·06·07·13·15·16]';
COMMENT ON COLUMN source_config.valid_until IS '수집 허용 종료가 정해졌을 때 [F-ITG-01·06·07·13·15·16]';
COMMENT ON COLUMN source_config.is_number_reused IS '회원번호 재사용 가능 여부. 재사용하지 않는다는 근거가 없으면 참 [F-ITG-06·07·08·09]';
COMMENT ON COLUMN source_config.created_at IS '최초 생성 시각';
COMMENT ON COLUMN source_config.updated_at IS '마지막 변경 시각';

-- 3.3  자산 종류별 완료 목록으로 접수한 등록 요청
CREATE TABLE asset_submission (
    submission_id                       varchar(40) NOT NULL,
    config_id                           varchar(40) NOT NULL,
    correction_ref                      text,
    previous_id                         varchar(40),
    legacy_org_id                       varchar(40) NOT NULL,
    kind                                varchar(24) NOT NULL,
    bundle_id                           varchar(40) NOT NULL,
    source_version                      varchar(40) NOT NULL,
    content_hash                        varchar(64) NOT NULL,
    notice_hash                         varchar(64),
    accepted_at                         timestamptz NOT NULL,
    accepted_change_no                  bigint CHECK (accepted_change_no > 0),
    status                              varchar(24) DEFAULT 'RECEIVED' NOT NULL,
    job_id                              varchar(40),
    resume_seq                          bigint DEFAULT 0 NOT NULL,
    read_failures                       integer DEFAULT 0 NOT NULL,
    save_failures                       integer DEFAULT 0 NOT NULL,
    next_attempt_at                     timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_asset_submission PRIMARY KEY (submission_id)
);
COMMENT ON TABLE asset_submission IS '자산 종류별 완료 목록으로 접수한 등록 요청';
COMMENT ON COLUMN asset_submission.correction_ref IS '이전 제출을 정정하는 사유의 근거 참조 [F-ITG-01·02·15]';
COMMENT ON COLUMN asset_submission.submission_id IS '접수 번호 [F-ITG-01~06·13·14·15]';
COMMENT ON COLUMN asset_submission.config_id IS '승인된 설정 [F-ITG-01·03·06·15]';
COMMENT ON COLUMN asset_submission.previous_id IS '원본 내용 변경 시 이전 제출 [F-ITG-01·02·03·13·15]';
COMMENT ON COLUMN asset_submission.legacy_org_id IS '입력의 소속 기관. 설정의 소속과 일치 확인 [F-ITG-01·02·06]';
COMMENT ON COLUMN asset_submission.kind IS '제출 유형 [F-ITG-01·02·03·04·06·13·14·15]';
COMMENT ON COLUMN asset_submission.bundle_id IS '게시한 자료 묶음 번호 [F-ITG-01·02·06]';
COMMENT ON COLUMN asset_submission.source_version IS '자료 버전 [F-ITG-01·02·03·06·13·15]';
COMMENT ON COLUMN asset_submission.content_hash IS '원래 완료 목록의 내용 확인값 [F-ITG-01·03·06·15]';
COMMENT ON COLUMN asset_submission.notice_hash IS 'API-ITG-12 최초 통지 확인값. 기존 로컬 접수는 비어 있음';
COMMENT ON COLUMN asset_submission.accepted_at IS '접수 시각 [F-ITG-01·02]';
COMMENT ON COLUMN asset_submission.accepted_change_no IS '접수 당시 Tenant 원본 최신 변경 번호. 도입 전 접수는 NULL [F-ITG-01]';
COMMENT ON COLUMN asset_submission.status IS '제출 전체 상태 [F-ITG-01~06·13·14·15]';
COMMENT ON COLUMN asset_submission.job_id IS '최초 등록 때 고정하는 단계 공통 작업 번호 [F-ITG-02·04·05·14·15]';
COMMENT ON COLUMN asset_submission.resume_seq IS '최초 0, 제출을 재개할 때만 증가 [F-ITG-02·04·14·15]';
COMMENT ON COLUMN asset_submission.read_failures IS '파일 읽기 실패 횟수 [F-ITG-03·15]';
COMMENT ON COLUMN asset_submission.save_failures IS '검증 결과 저장 실패 횟수 [F-ITG-03·15]';
COMMENT ON COLUMN asset_submission.next_attempt_at IS '대기 중인 자동 복구 시각 [F-ITG-02·03·04·05·15]';
COMMENT ON COLUMN asset_submission.created_at IS '최초 생성 시각';
COMMENT ON COLUMN asset_submission.updated_at IS '마지막 변경 시각';

-- 3.4  파일 하나의 검증 및 등록 단계
CREATE TABLE asset_stage (
    stage_id                            varchar(40) NOT NULL,
    submission_id                       varchar(40) NOT NULL,
    kind                                varchar(24) NOT NULL,
    file_ref                            text NOT NULL,
    file_bytes                          bigint NOT NULL,
    file_hash                           varchar(64) NOT NULL,
    row_count                           integer NOT NULL,
    batch_count                         integer DEFAULT 0 NOT NULL,
    status                              varchar(24) DEFAULT 'WAITING' NOT NULL,
    last_seq                            bigint,
    next_cursor                         text,
    confirmed_rows                      integer DEFAULT 0 NOT NULL,
    progress_at                         timestamptz,
    timeout_count                       integer DEFAULT 0 NOT NULL,
    last_checked_at                     timestamptz,
    next_check_at                       timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_asset_stage PRIMARY KEY (stage_id)
);
COMMENT ON TABLE asset_stage IS '파일 하나의 검증 및 등록 단계';
COMMENT ON COLUMN asset_stage.stage_id IS '단계 번호 [F-ITG-01~05·14·15]';
COMMENT ON COLUMN asset_stage.submission_id IS '접수 번호 [F-ITG-01~05·14·15]';
COMMENT ON COLUMN asset_stage.kind IS '단계 구분 [F-ITG-01~05·14·15]';
COMMENT ON COLUMN asset_stage.file_ref IS '허용 위치 내부의 불변 파일 참조 [F-ITG-01·02·03·15]';
COMMENT ON COLUMN asset_stage.file_bytes IS '원본 바이트 수 [F-ITG-01·03·06]';
COMMENT ON COLUMN asset_stage.file_hash IS '파일 재확인용 값 [F-ITG-01·03·06·15]';
COMMENT ON COLUMN asset_stage.row_count IS '원본 데이터 행 수 [F-ITG-01·03·04·06·14]';
COMMENT ON COLUMN asset_stage.batch_count IS '최초 전송 전 확정한 묶음 수 [F-ITG-04·15]';
COMMENT ON COLUMN asset_stage.status IS '등록 단계의 처리 상태 [F-ITG-01~05·14·15]';
COMMENT ON COLUMN asset_stage.last_seq IS '상대 서비스가 확인한 마지막 순번. 미확인과 0 구분 [F-ITG-04·14·15]';
COMMENT ON COLUMN asset_stage.next_cursor IS '결과의 다음 위치. 순번 변경 시 초기화 [F-ITG-04·14·15]';
COMMENT ON COLUMN asset_stage.confirmed_rows IS '진행 정체 감지용 마지막 확정 행 수 [F-ITG-04·14·15]';
COMMENT ON COLUMN asset_stage.progress_at IS '처리 개시 또는 확정 행 수 최종 증가 시각 [F-ITG-04·15]';
COMMENT ON COLUMN asset_stage.timeout_count IS '연속 무응답 수. 처리 중 응답은 제외 [F-ITG-04·15]';
COMMENT ON COLUMN asset_stage.last_checked_at IS '최종 결과 조회 시각 [F-ITG-04·05·14·15]';
COMMENT ON COLUMN asset_stage.next_check_at IS '처리 중·미확정 결과의 다음 확인 시각 [F-ITG-02·04·05·14·15]';
COMMENT ON COLUMN asset_stage.created_at IS '최초 생성 시각';
COMMENT ON COLUMN asset_stage.updated_at IS '마지막 변경 시각';

-- 3.5  원본 단계에서 순서를 고정한 최초 전송 단위
CREATE TABLE asset_batch (
    batch_id                            varchar(40) NOT NULL,
    stage_id                            varchar(40) NOT NULL,
    batch_no                            integer NOT NULL,
    row_count                           integer NOT NULL,
    payload_hash                        varchar(64) NOT NULL,
    sent_at                             timestamptz,
    accepted_at                         timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_asset_batch PRIMARY KEY (batch_id)
);
COMMENT ON TABLE asset_batch IS '원본 단계에서 순서를 고정한 최초 전송 단위';
COMMENT ON COLUMN asset_batch.batch_id IS '묶음 내부 번호 [F-ITG-04·14·15]';
COMMENT ON COLUMN asset_batch.stage_id IS '대상 단계 [F-ITG-04·14·15]';
COMMENT ON COLUMN asset_batch.batch_no IS '전송용 묶음 순서 [F-ITG-02·04·14·15]';
COMMENT ON COLUMN asset_batch.row_count IS '포함된 행 수 [F-ITG-04·15]';
COMMENT ON COLUMN asset_batch.payload_hash IS '최초 전송 대상과 값의 확인값 [F-ITG-04·15]';
COMMENT ON COLUMN asset_batch.sent_at IS '최초 요청 시각 [F-ITG-04·14·15]';
COMMENT ON COLUMN asset_batch.accepted_at IS '상대 서비스의 접수 확인 시각 [F-ITG-04·15]';
COMMENT ON COLUMN asset_batch.created_at IS '최초 생성 시각';
COMMENT ON COLUMN asset_batch.updated_at IS '마지막 변경 시각';

-- 3.6  파일의 원본 한 행과 마지막 판정
CREATE TABLE asset_row (
    row_id                              varchar(40) NOT NULL,
    stage_id                            varchar(40) NOT NULL,
    batch_id                            varchar(40),
    line_no                             integer NOT NULL,
    source_key                          text,
    device_key_hash                     varchar(64),
    validated_data                      jsonb,
    status                              varchar(24) NOT NULL,
    assigned_id                         varchar(40),
    beacon_status                       varchar(16),
    result_seq                          bigint,
    reason_code                         varchar(40),
    final_proof                         text,
    checked_at                          timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_asset_row PRIMARY KEY (row_id)
);
COMMENT ON TABLE asset_row IS '파일의 원본 한 행과 마지막 판정';
COMMENT ON COLUMN asset_row.row_id IS '내부 행 번호 [F-ITG-02·03·04·14·15]';
COMMENT ON COLUMN asset_row.stage_id IS '검증 대상 단계 [F-ITG-01·02·03·04·14·15]';
COMMENT ON COLUMN asset_row.batch_id IS '검증 통과 후 묶음 배정 [F-ITG-04·14·15]';
COMMENT ON COLUMN asset_row.line_no IS '자산 CSV 논리 레코드 번호. 헤더 1, 데이터 2부터 [F-ITG-02·03·04·14·15]';
COMMENT ON COLUMN asset_row.source_key IS '파일 내부 구분값 또는 고정 비콘 번호 [F-ITG-01·03·04·14·15]';
COMMENT ON COLUMN asset_row.device_key_hash IS '자전거 공개키 중복 대조용 값 [F-ITG-03]';
COMMENT ON COLUMN asset_row.validated_data IS '통과한 입력만 재구성할 수 있는 값 [F-ITG-02·03·04·15]';
COMMENT ON COLUMN asset_row.status IS '검증·등록 결과 [F-ITG-01·02·03·04·14·15]';
COMMENT ON COLUMN asset_row.assigned_id IS '발급된 자전거·대여소 번호 또는 비콘 식별값 [F-ITG-01·02·04·14·15]';
COMMENT ON COLUMN asset_row.beacon_status IS '비콘 성공 시 처리 당시 설치 상태 [F-ITG-02·04·14]';
COMMENT ON COLUMN asset_row.result_seq IS '판정을 받았던 순번 [F-ITG-04·14·15]';
COMMENT ON COLUMN asset_row.reason_code IS '행 실패 또는 미등록 사유 [F-ITG-02·03·04·14·15]';
COMMENT ON COLUMN asset_row.final_proof IS '종료 뒤 마지막 저장 가능성도 없음을 확인한 근거 [F-ITG-02·14]';
COMMENT ON COLUMN asset_row.checked_at IS '해당 행의 결과 확인 시각 [F-ITG-04·14·15]';
COMMENT ON COLUMN asset_row.created_at IS '최초 생성 시각';
COMMENT ON COLUMN asset_row.updated_at IS '마지막 변경 시각';

-- 3.7  재개할 단계와 대상 집합을 확정한 요청
CREATE TABLE asset_resume (
    submission_id                       varchar(40) NOT NULL,
    row_count                           integer NOT NULL,
    resume_id                           varchar(40) NOT NULL,
    stage_id                            varchar(40) NOT NULL,
    resume_seq                          bigint NOT NULL,
    row_set_hash                        varchar(64) NOT NULL,
    reason_ref                          text NOT NULL,
    requested_at                        timestamptz,
    accepted_at                         timestamptz,
    rejected_at                         timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_asset_resume PRIMARY KEY (resume_id)
);
COMMENT ON TABLE asset_resume IS '재개할 단계와 대상 집합을 확정한 요청';
COMMENT ON COLUMN asset_resume.submission_id IS '제출 전체에서 순번을 할당하는 기준 [F-ITG-02·04·14·15]';
COMMENT ON COLUMN asset_resume.row_count IS '요청에 고정한 재개 대상 수 [F-ITG-04·15]';
COMMENT ON COLUMN asset_resume.resume_id IS '재개 처리 번호 [F-ITG-02·04·14·15]';
COMMENT ON COLUMN asset_resume.stage_id IS '대상 단계 [F-ITG-02·04·14·15]';
COMMENT ON COLUMN asset_resume.resume_seq IS '제출에서 부여한 순번 [F-ITG-02·04·14·15]';
COMMENT ON COLUMN asset_resume.row_set_hash IS '대상 행과 원본값을 고정한 확인값 [F-ITG-04·15]';
COMMENT ON COLUMN asset_resume.reason_ref IS '통신 복구 또는 오류 해소 근거 [F-ITG-02·04·15]';
COMMENT ON COLUMN asset_resume.requested_at IS '최초 전송 [F-ITG-02·04·14·15]';
COMMENT ON COLUMN asset_resume.accepted_at IS '수신 확인. 유실 시 같은 순번으로 복구 [F-ITG-02·04·14·15]';
COMMENT ON COLUMN asset_resume.rejected_at IS '재개 전체 거절 확인 시각. 접수 응답 유실과 구분 [F-ITG-04·14·15]';
COMMENT ON COLUMN asset_resume.created_at IS '최초 생성 시각';
COMMENT ON COLUMN asset_resume.updated_at IS '마지막 변경 시각';

-- 3.8  재개 시점의 대상 행을 보존하는 연결
CREATE TABLE asset_resume_row (
    stage_id                            varchar(40) NOT NULL,
    resume_id                           varchar(40) NOT NULL,
    row_id                              varchar(40) NOT NULL,
    result_code                         varchar(24),
    confirmed_at                        timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_asset_resume_row PRIMARY KEY (resume_id, row_id)
);
COMMENT ON TABLE asset_resume_row IS '재개 시점의 대상 행을 보존하는 연결';
COMMENT ON COLUMN asset_resume_row.stage_id IS '재개 요청과 원본 행이 공유해야 하는 단계 [F-ITG-04·14·15]';
COMMENT ON COLUMN asset_resume_row.resume_id IS '재개 요청 [F-ITG-02·04·14·15]';
COMMENT ON COLUMN asset_resume_row.row_id IS '미등록이 확인된 행 [F-ITG-02·04·14·15]';
COMMENT ON COLUMN asset_resume_row.result_code IS '해당 순번의 최종 판정 [F-ITG-02·04·14·15]';
COMMENT ON COLUMN asset_resume_row.confirmed_at IS '해당 시도의 결과 확인 시각 [F-ITG-02·04·14·15]';
COMMENT ON COLUMN asset_resume_row.created_at IS '최초 생성 시각';
COMMENT ON COLUMN asset_resume_row.updated_at IS '마지막 변경 시각';

-- 3.9  대여소 공개 자료 한 버전의 변환
CREATE TABLE conversion (
    conversion_id                       varchar(40) NOT NULL,
    bundle_id                           varchar(40) NOT NULL,
    source_version                      varchar(40) NOT NULL,
    config_id                           varchar(40) NOT NULL,
    submission_id                       varchar(40),
    source_ref                          text NOT NULL,
    as_of                               timestamptz NOT NULL,
    region_ref                          varchar(40) NOT NULL,
    mapping_version                     varchar(40) NOT NULL,
    status                              varchar(24) NOT NULL,
    output_hash                         varchar(64),
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_conversion PRIMARY KEY (conversion_id)
);
COMMENT ON TABLE conversion IS '대여소 공개 자료 한 버전의 변환';
COMMENT ON COLUMN conversion.bundle_id IS '제출 전에도 조회 가능한 자료 묶음 번호 [F-ITG-01·02·13]';
COMMENT ON COLUMN conversion.source_version IS '완료 목록의 원본 판 [F-ITG-01·02·13]';
COMMENT ON COLUMN conversion.conversion_id IS '변환 번호 [F-ITG-01·02·13]';
COMMENT ON COLUMN conversion.config_id IS '적용한 지역별 자료 설정 [F-ITG-02·13]';
COMMENT ON COLUMN conversion.submission_id IS '접수 후 연결된 번호 [F-ITG-01·02·13]';
COMMENT ON COLUMN conversion.source_ref IS '원본 출처와 버전 식별 자료 [F-ITG-01·02·13]';
COMMENT ON COLUMN conversion.as_of IS '원천 기준 시각 [F-ITG-01·02·13]';
COMMENT ON COLUMN conversion.region_ref IS '공개기관 지역 코드. 현재 지역 설정으로 확인 [F-ITG-01·02·13]';
COMMENT ON COLUMN conversion.mapping_version IS '대조한 행정 코드 대응표 [F-ITG-02·13]';
COMMENT ON COLUMN conversion.status IS '검토 결과 [F-ITG-01·02·13]';
COMMENT ON COLUMN conversion.output_hash IS '등록용으로 변환한 파일의 확인값 [F-ITG-01·13]';
COMMENT ON COLUMN conversion.created_at IS '최초 생성 시각';
COMMENT ON COLUMN conversion.updated_at IS '마지막 변경 시각';

-- 3.10  공개 자료 한 행의 항목별 근거
CREATE TABLE converted_field (
    field_id                            varchar(40) NOT NULL,
    conversion_id                       varchar(40) NOT NULL,
    line_no                             integer NOT NULL,
    field_name                          text NOT NULL,
    source_ref                          text NOT NULL,
    source_value                        text,
    converted_value                     text,
    unit                                text,
    disposition                         varchar(24) NOT NULL,
    explanation                         text,
    row_id                              varchar(40),
    station_identity_id                 varchar(40),
    effective_at                        timestamptz,
    approved_at                         timestamptz,
    supersedes_field_id                 varchar(40),
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_converted_field PRIMARY KEY (field_id)
);
COMMENT ON TABLE converted_field IS '공개 자료 한 행의 항목별 근거';
COMMENT ON COLUMN converted_field.field_id IS '항목 근거 번호 [F-ITG-02·13]';
COMMENT ON COLUMN converted_field.conversion_id IS '변환 번호 [F-ITG-01·02·13]';
COMMENT ON COLUMN converted_field.line_no IS '원천 행 위치 [F-ITG-01·02·13]';
COMMENT ON COLUMN converted_field.field_name IS '검토 항목 이름 [F-ITG-01·02·13]';
COMMENT ON COLUMN converted_field.source_ref IS '해당 필드의 출처·원본 위치 [F-ITG-02·13]';
COMMENT ON COLUMN converted_field.source_value IS '원본값. 누락 시 NULL [F-ITG-02·13]';
COMMENT ON COLUMN converted_field.converted_value IS '단위를 맞춘 값. 변환 불가 시 NULL [F-ITG-01·02·13]';
COMMENT ON COLUMN converted_field.unit IS '적용할 단위 [F-ITG-02·13]';
COMMENT ON COLUMN converted_field.disposition IS '입력 행의 검토 구분 [F-ITG-01·02·13]';
COMMENT ON COLUMN converted_field.explanation IS '보완 근거·실패 사유·참고식과 관측 기간 [F-ITG-02·13]';
COMMENT ON COLUMN converted_field.row_id IS '실제 제출로 이어진 경우의 행 [F-ITG-02·03·13]';
COMMENT ON COLUMN converted_field.station_identity_id IS '공개 자료 번호 정정 대상인 기존 대여소 연결 [F-ITG-04·13]';
COMMENT ON COLUMN converted_field.effective_at IS '공개 자료 번호 정정 적용 시작 시각 [F-ITG-04·13]';
COMMENT ON COLUMN converted_field.approved_at IS '정정 승인 시각. 승인 전에는 NULL [F-ITG-04·13]';
COMMENT ON COLUMN converted_field.supersedes_field_id IS '같은 연결·적용 시각에 대체하는 이전 정정 근거 번호 [F-ITG-04·13]';
COMMENT ON COLUMN converted_field.created_at IS '최초 생성 시각';
COMMENT ON COLUMN converted_field.updated_at IS '마지막 변경 시각';

-- 3.11  기존 고정 번호에 대응하는 한 시점의 모두타 자산
CREATE TABLE asset_identity (
    identity_id                         varchar(40) NOT NULL,
    row_id                              varchar(40),
    source_system_id                    varchar(40) NOT NULL,
    asset_kind                          varchar(24) NOT NULL,
    legacy_asset_id                     text NOT NULL,
    moduta_asset_id                     varchar(40) NOT NULL,
    valid_from                          timestamptz NOT NULL,
    valid_until                         timestamptz,
    mapping_version                     varchar(40) NOT NULL,
    evidence_ref                        text NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_asset_identity PRIMARY KEY (identity_id)
);
COMMENT ON TABLE asset_identity IS '기존 고정 번호에 대응하는 한 시점의 모두타 자산';
COMMENT ON COLUMN asset_identity.identity_id IS '검증한 대응 번호 [F-ITG-01·04·09·10·11·13]';
COMMENT ON COLUMN asset_identity.row_id IS '일괄 등록 근거. 직접 등록은 별도 증거 [F-ITG-01·04·13]';
COMMENT ON COLUMN asset_identity.source_system_id IS '원천 시스템 [F-ITG-01·04·09·10·11·13·15]';
COMMENT ON COLUMN asset_identity.asset_kind IS '자산 구분 [F-ITG-01·04·09·10·11·13·15]';
COMMENT ON COLUMN asset_identity.legacy_asset_id IS '원천 고정 번호. 파일 내부 행 구분값과 다름 [F-ITG-01·04·09·10·11·13·15]';
COMMENT ON COLUMN asset_identity.moduta_asset_id IS '대여소는 station_id, 자전거는 몸체·QR의 bike_no. Bike 내부 bike_id는 쓰지 않음 [F-ITG-01·04·09·10·11·13·15]';
COMMENT ON COLUMN asset_identity.valid_from IS '연결 시작 시각 [F-ITG-01·04·09·11·13·15]';
COMMENT ON COLUMN asset_identity.valid_until IS '연결 종료 시각. 현재 사용 중이면 NULL [F-ITG-01·04·09·11·13·15]';
COMMENT ON COLUMN asset_identity.mapping_version IS '대응 자료 버전 [F-ITG-01·04·09·11·13]';
COMMENT ON COLUMN asset_identity.evidence_ref IS '등록 결과 또는 기관이 확인한 직접 등록 근거 [F-ITG-01·04·13]';
COMMENT ON COLUMN asset_identity.created_at IS '최초 생성 시각';
COMMENT ON COLUMN asset_identity.updated_at IS '마지막 변경 시각';

-- 3.12  기관의 준비본·마감 명단·종료 확정본·후속 정정본
CREATE TABLE migration (
    migration_id                        varchar(40) NOT NULL,
    previous_id                         varchar(40),
    correction_ref                      text,
    bundle_ref                          varchar(40) NOT NULL,
    legacy_org_id                       varchar(40) NOT NULL,
    phase                               varchar(24) NOT NULL,
    transfer_scope_ref                  text NOT NULL,
    is_current                          boolean DEFAULT false NOT NULL,
    cutoff_at                           timestamptz NOT NULL,
    source_version                      varchar(40) NOT NULL,
    manifest_hash                       varchar(64) NOT NULL,
    status                              varchar(24) DEFAULT 'COLLECTING' NOT NULL,
    closure_id                          varchar(40),
    closed_at                           timestamptz,
    open_trades                         integer,
    closing_members                     integer,
    org_excluded_members                integer,
    verified_at                         timestamptz,
    precheck_started_at                 timestamptz,
    precheck_failed_at                  timestamptz,
    phone_checked_version               varchar(40),
    phone_checked_at                    timestamptz,
    reason_code                         varchar(40),
    revoked_at                          timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_migration PRIMARY KEY (migration_id)
);
COMMENT ON TABLE migration IS '기관의 준비본·마감 명단·종료 확정본·후속 정정본';
COMMENT ON COLUMN migration.migration_id IS '이관 번호 [F-ITG-05~12·15]';
COMMENT ON COLUMN migration.previous_id IS '준비본·마감 명단·이전 확정본 또는 원래 자료 [F-ITG-07·08·09·11·12·15]';
COMMENT ON COLUMN migration.correction_ref IS '정정 사유의 승인된 비식별 참조. 단순 준비본 전환에는 없음 [F-ITG-07·08·12·15]';
COMMENT ON COLUMN migration.bundle_ref IS '승인된 완료 목록의 자료 묶음 번호. 여러 판을 구분할 때 기관·버전을 함께 사용 [F-ITG-06·07·09·12]';
COMMENT ON COLUMN migration.legacy_org_id IS '전체 전화번호 검사를 묶는 기관 번호 [F-ITG-05~12·15]';
COMMENT ON COLUMN migration.transfer_scope_ref IS '자료 제공 범위와 이관 대상 목록을 대조할 승인 판 참조 [F-ITG-06~11·15]';
COMMENT ON COLUMN migration.phase IS '자료 단계. PRELIMINARY 준비본, ROSTER 마감 명단, FINAL 종료 확정본 [F-ITG-06~12·15]';
COMMENT ON COLUMN migration.is_current IS '기관·단계별 현재 승인 판. 검증 통과 여부와 구분 [F-ITG-07·08·09·10·12·15]';
COMMENT ON COLUMN migration.cutoff_at IS '마감 기준 시각 [F-ITG-06·07·08·09·11·15]';
COMMENT ON COLUMN migration.source_version IS '해당 기관 준비본·마감 명단·종료 확정본의 버전 [F-ITG-06~12·15]';
COMMENT ON COLUMN migration.manifest_hash IS '완료 목록 확인값 [F-ITG-06·07·08·15]';
COMMENT ON COLUMN migration.status IS '준비 진행 상태 [F-ITG-05·07~12·15]';
COMMENT ON COLUMN migration.closure_id IS '종료 확정본은 기존 서비스 거래 종료 확인 번호, 마감 명단은 명단 확정 번호. API-ACC-61의 closureRef [F-ITG-06·07·08·11]';
COMMENT ON COLUMN migration.closed_at IS '종료 확정본은 실제 거래 마감 시각, 마감 명단은 명단 확정 시각. API-ACC-61의 closureConfirmedAt [F-ITG-06·07·08·09·15]';
COMMENT ON COLUMN migration.open_trades IS '미완료 거래 수. 마감 명단에는 없음 [F-ITG-07·08]';
COMMENT ON COLUMN migration.closing_members IS '기존 기관의 마감 집계에 적힌 마감 회원 수. 마감 명단, 종료 확정본과 그 정정본에만 있음 [F-ITG-07·08·11·12]';
COMMENT ON COLUMN migration.org_excluded_members IS '기존 기관이 이전 거부·철회·기존 서비스 탈퇴로 그 판에서 뺀 회원 수. 신원은 받지 않음 [F-ITG-07·08·11·12]';
COMMENT ON COLUMN migration.verified_at IS '전체 검사 통과 시각 [F-ITG-08·09·10·12·15]';
COMMENT ON COLUMN migration.precheck_failed_at IS 'F-ITG-08 확정본 전체 검사 실패 확정 시각. 정정본 접수는 허용하고 등록과 보관 기간 통지에서 제외';
COMMENT ON COLUMN migration.precheck_started_at IS 'API-ACC-61 최초 전송을 준비한 시각. 미응답을 범위 없음으로 오인하지 않는다 [F-ITG-09·11·15]';
COMMENT ON COLUMN migration.phone_checked_version IS 'Account가 중복 검사를 마친 판 [F-ITG-09·15]';
COMMENT ON COLUMN migration.phone_checked_at IS '기관 내 이관 대상 회원 전체의 전화번호 중복 판정 완료 [F-ITG-09·15]';
COMMENT ON COLUMN migration.reason_code IS '기관 전체 준비 보류 원인 [F-ITG-07·08·12·15]';
COMMENT ON COLUMN migration.revoked_at IS '승인 철회·조기 종료 시각. 이후 같은 판의 조회·전송 차단 [F-ITG-05·07~12·15]';
COMMENT ON COLUMN migration.created_at IS '최초 생성 시각';
COMMENT ON COLUMN migration.updated_at IS '마지막 변경 시각';

-- 3.13  이관 판에 포함된 원천별 검증 목록
CREATE TABLE migration_file (
    file_id                             varchar(40) NOT NULL,
    migration_id                        varchar(40) NOT NULL,
    legacy_org_id                       varchar(40) NOT NULL,
    config_id                           varchar(40) NOT NULL,
    config_kind                         varchar(24) DEFAULT 'MEMBER' NOT NULL,
    kind                                varchar(24) NOT NULL,
    object_ref                          text NOT NULL,
    content_hash                        varchar(64) NOT NULL,
    expected_rows                       integer NOT NULL,
    actual_rows                         integer,
    eligible_rows                       integer,
    invalid_rows                        integer,
    totals_check                        jsonb,
    verified_at                         timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_migration_file PRIMARY KEY (file_id)
);
COMMENT ON TABLE migration_file IS '이관 판에 포함된 원천별 검증 목록';
COMMENT ON COLUMN migration_file.file_id IS '완료 목록의 비식별 파일 번호 [F-ITG-07·08·11·12·15]';
COMMENT ON COLUMN migration_file.migration_id IS '해당 기관 판 [F-ITG-06·07·08·11·12·15]';
COMMENT ON COLUMN migration_file.legacy_org_id IS '이관 판과 설정에 공통인 기존 운영기관 코드 [F-ITG-06·07·08]';
COMMENT ON COLUMN migration_file.config_id IS '해당 원천 시스템의 승인 설정 [F-ITG-06·07·08·15]';
COMMENT ON COLUMN migration_file.config_kind IS '회원 이관용 읽기 설정으로 고정 [F-ITG-06·07·08]';
COMMENT ON COLUMN migration_file.kind IS '자료 구분 [F-ITG-06·07·08·11·12·15]';
COMMENT ON COLUMN migration_file.object_ref IS '허용된 버전 참조. 회원 원문이나 접근 토큰 제외 [F-ITG-06·07·08·15]';
COMMENT ON COLUMN migration_file.content_hash IS '완료 목록 파일 확인값 [F-ITG-06·07·08·15]';
COMMENT ON COLUMN migration_file.expected_rows IS '기준 건수 [F-ITG-06·07·08·11·12]';
COMMENT ON COLUMN migration_file.actual_rows IS '오류 행을 포함해 실제 확인한 건수 [F-ITG-07·08·11·12]';
COMMENT ON COLUMN migration_file.eligible_rows IS '회원 파일에서 입력 검사를 통과해 이관 대상이 된 행 수. 전화번호 검사 전 [F-ITG-08·09·11]';
COMMENT ON COLUMN migration_file.invalid_rows IS '회원 파일에서 입력 오류로 보류한 행 수 [F-ITG-08·11·12]';
COMMENT ON COLUMN migration_file.totals_check IS '단위별 합계 일치 여부만 저장. 금액 원문 제외 [F-ITG-08·11]';
COMMENT ON COLUMN migration_file.verified_at IS '파일·건수·소속 검사 완료 [F-ITG-07·08·15]';
COMMENT ON COLUMN migration_file.created_at IS '최초 생성 시각';
COMMENT ON COLUMN migration_file.updated_at IS '마지막 변경 시각';

-- 3.14  원천 회원과 모두타 회원번호의 연결
CREATE TABLE member_origin (
    origin_id                           varchar(40) NOT NULL,
    source_system_id                    varchar(40) NOT NULL,
    legacy_member_id                    text NOT NULL,
    issue_seq                           varchar(40),
    user_id                             varchar(40),
    is_first_login_pending              boolean,
    first_login_confirmed_at            timestamptz,
    first_login_source                  varchar(16),
    first_login_completed_at            timestamptz,
    was_first_login_pending             boolean DEFAULT false NOT NULL,
    login_checked_at                    timestamptz,
    purge_check_started_at              timestamptz,
    purge_login_verified                boolean DEFAULT false NOT NULL,
    account_hold_changed_at             timestamptz,
    terminated_at                       timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_member_origin PRIMARY KEY (origin_id)
);
COMMENT ON TABLE member_origin IS '원천 회원과 모두타 회원번호의 연결';
COMMENT ON COLUMN member_origin.origin_id IS '원천 회원 참조의 내부 번호 [F-ITG-08~12·15]';
COMMENT ON COLUMN member_origin.source_system_id IS '원천 시스템 [F-ITG-08·09·10·11·15]';
COMMENT ON COLUMN member_origin.legacy_member_id IS '앞자리 0을 보존한 원천 회원번호 [F-ITG-08·09·11·15]';
COMMENT ON COLUMN member_origin.issue_seq IS '회원 발급 차수. 1~40자 문자열, 앞자리 0 유지, 미재사용 보장 시 NULL [F-ITG-08·09·11·15]';
COMMENT ON COLUMN member_origin.user_id IS 'Account가 확인한 회원번호. 동일 계정에 여러 원천 회원 연결 가능. 첫 로그인 대기인 행만 EV-ACC-12의 previousUserId 또는 등록 재확인 응답으로 다른 회원번호로 바꿈(D-ITG-54) [F-ITG-09·10·11·15]';
COMMENT ON COLUMN member_origin.is_first_login_pending IS '가입 대기는 회원번호 없이 true, PASS 보류는 NULL, 정상 연결은 false. 종전 계정은 기존 값 유지 [F-ITG-09·10·11·15]';
COMMENT ON COLUMN member_origin.first_login_confirmed_at IS '첫 로그인 완료 결과를 수신·검증한 시각. 실제 완료 시각 first_login_completed_at과 구분 [F-ITG-09·10·12·15]';
COMMENT ON COLUMN member_origin.was_first_login_pending IS '첫 로그인 대기를 거친 적 있음. 최초 정상 계정 연결과 완료 근거 누락을 구분 [F-ITG-09·15]';
COMMENT ON COLUMN member_origin.first_login_completed_at IS 'Account의 실제 첫 로그인 완료·인수 확정 시각. 통지 수신 시각으로 대체하지 않음 [F-ITG-09·15]';
COMMENT ON COLUMN member_origin.login_checked_at IS '파기 직전 Account 최신 결과 또는 미등록 확정 근거를 대조한 시각 [F-ITG-15]';
COMMENT ON COLUMN member_origin.purge_check_started_at IS '파기 확인 불가 시작. 7일(안) 초과 ROOT 경보 [F-ITG-15]';
COMMENT ON COLUMN member_origin.purge_login_verified IS '기한 내 미로그인 또는 미등록 확인. 응답 불명·등록 여부가 불분명한 보류·근거 누락은 false [F-ITG-15]';
COMMENT ON COLUMN member_origin.first_login_source IS '첫 로그인 완료를 확인한 경로 [F-ITG-09·15]';
COMMENT ON COLUMN member_origin.account_hold_changed_at IS 'EV-ACC-13으로 반영한 마지막 보류 변경 시각(changedAt). 이보다 늦은 통지만 반영 [F-ITG-09·12·15]';
COMMENT ON COLUMN member_origin.terminated_at IS '탈퇴 등으로 이 원천의 처리를 끝낸 시각 [F-ITG-09·10·11·12·15]';
COMMENT ON COLUMN member_origin.created_at IS '최초 생성 시각';
COMMENT ON COLUMN member_origin.updated_at IS '마지막 변경 시각';

-- 3.15  한 자료 판의 원천 회원 한 명과 처리 상태
CREATE TABLE migration_member (
    retention_years smallint CHECK (retention_years IN (1,3)),
    retention_request_id varchar(40),
    retention_result varchar(24) CHECK (retention_result IN ('APPLIED','UNCHANGED','ALREADY_LINKED','ALREADY_CLOSED')),
    retention_notified_at timestamptz,
    member_id                           varchar(40) NOT NULL,
    migration_id                        varchar(40) NOT NULL,
    origin_id                           varchar(40) NOT NULL,
    refusal_received_at timestamptz,
    transfer_refused_at                 timestamptz,
    status                              varchar(24) NOT NULL,
    hold_reason                         varchar(40),
    compared_at                         timestamptz,
    ended_at                            timestamptz,
    end_reason                          varchar(24),
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_migration_member PRIMARY KEY (member_id)
);
COMMENT ON TABLE migration_member IS '한 자료 판의 원천 회원 한 명과 처리 상태';
COMMENT ON COLUMN migration_member.retention_years IS '확정본 기준 회원별 보관 연수(1 또는 3) [F-ITG-09·15]';
COMMENT ON COLUMN migration_member.retention_request_id IS '전달 결과를 확인한 계정 등록 요청 번호 [F-ITG-09·15]';
COMMENT ON COLUMN migration_member.retention_result IS 'API-ACC-96 회원별 처리 결과 [F-ITG-09·15]';
COMMENT ON COLUMN migration_member.retention_notified_at IS '보관 연수 전달 결과 확인 시각 [F-ITG-09·15]';
COMMENT ON COLUMN migration_member.member_id IS '이관 안의 회원 처리 번호 [F-ITG-08~12·15]';
COMMENT ON COLUMN migration_member.migration_id IS '소속 판 [F-ITG-05·08~12·15]';
COMMENT ON COLUMN migration_member.origin_id IS '원천 회원 [F-ITG-08~12·15]';
-- 마감 명단과 종료 확정본의 회원 행은 모두 이관 대상이다. 기존 기관이 뺀 회원은 행으로 오지 않는다.
COMMENT ON COLUMN migration_member.refusal_received_at IS '명단 대비 제외된 회원의 REFUSED 접수 시각. 종료 확정 후 철회 시각과 구분 [F-ITG-08]';
COMMENT ON COLUMN migration_member.transfer_refused_at IS '종료 확정본 이후 REVOKED 정정본으로 철회를 확인한 시각. 미전송 파기·처리 종료, 이미 반영된 자료는 유지 [F-ITG-09~12·15]';
COMMENT ON COLUMN migration_member.status IS '처리 상태 [F-ITG-05·08~12·15]';
COMMENT ON COLUMN migration_member.hold_reason IS '사전 검사·등록 단계의 회원별 오류 분류. 시민 응답에는 허용한 문구만 사용 [F-ITG-08~12·15]';
COMMENT ON COLUMN migration_member.compared_at IS '실제 원본 대조 완료 시각 [F-ITG-09·11·12·15]';
COMMENT ON COLUMN migration_member.ended_at IS '업무를 마감한 시각 [F-ITG-05·09·10·11·12·15]';
COMMENT ON COLUMN migration_member.end_reason IS '처리 종료 사유. 종료 요청·보관 기한 만료·탈퇴 확정·기관 승인 철회·운영 종료·새 판 대체 [F-ITG-09·11·12·15]';
COMMENT ON COLUMN migration_member.created_at IS '최초 생성 시각';
COMMENT ON COLUMN migration_member.updated_at IS '마지막 변경 시각';

-- 3.16  이용권·완료 대여·지갑의 파일 공통 식별 근거
CREATE TABLE item_origin (
    item_id                             varchar(40) NOT NULL,
    origin_id                           varchar(40) NOT NULL,
    kind                                varchar(24) NOT NULL,
    legacy_org_id                       varchar(40) NOT NULL,
    source_system_id                    varchar(40) NOT NULL,
    source_item_id                      text NOT NULL,
    wallet_seq                          varchar(40),
    wallet_unit                         varchar(40),
    first_hash                          varchar(64) NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_item_origin PRIMARY KEY (item_id)
);
COMMENT ON TABLE item_origin IS '이용권·완료 대여·지갑의 파일 공통 식별 근거';
COMMENT ON COLUMN item_origin.item_id IS '원본 연결 번호 [F-ITG-08~12·15]';
COMMENT ON COLUMN item_origin.origin_id IS '현재 보유자 또는 대여 이용자 [F-ITG-08~12·15]';
COMMENT ON COLUMN item_origin.kind IS '원본 권리 종류 [F-ITG-08~12·15]';
COMMENT ON COLUMN item_origin.legacy_org_id IS '기존 기관 [F-ITG-08·09·10·11·15]';
COMMENT ON COLUMN item_origin.source_system_id IS '원천 시스템 [F-ITG-08·09·10·11·15]';
COMMENT ON COLUMN item_origin.source_item_id IS '원 이용권 번호·기존 대여 번호·원 지갑 번호. 1~80자, 자르지 않음 [F-ITG-08·09·10·11·15]';
COMMENT ON COLUMN item_origin.wallet_seq IS '지갑 발급 차수. 1~40자 문자열, 앞자리 0 유지, 미제공 시 NULL [F-ITG-08·10·11·15]';
COMMENT ON COLUMN item_origin.wallet_unit IS '지갑에 필수인 단위. 현재 POINT만 허용 [F-ITG-08·10·11·15]';
COMMENT ON COLUMN item_origin.first_hash IS '최초 정상 자료의 확인값. 소유자·내용 충돌 대조 [F-ITG-08·09·10·15]';
COMMENT ON COLUMN item_origin.created_at IS '최초 생성 시각';
COMMENT ON COLUMN item_origin.updated_at IS '마지막 변경 시각';

-- 3.17  자료 버전별 항목 한 건의 처리·대조 상태
CREATE TABLE migration_item (
    import_item_id                      varchar(40) NOT NULL,
    file_id                             varchar(40) NOT NULL,
    line_no                             integer NOT NULL,
    member_id                           varchar(40),
    item_id                             varchar(40),
    status                              varchar(24) NOT NULL,
    reason_code                         varchar(40),
    compared_at                         timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_migration_item PRIMARY KEY (import_item_id)
);
COMMENT ON TABLE migration_item IS '자료 버전별 항목 한 건의 처리·대조 상태';
COMMENT ON COLUMN migration_item.import_item_id IS '이관 대상 행 번호 [F-ITG-08~12·15]';
COMMENT ON COLUMN migration_item.file_id IS '입력 파일 [F-ITG-08·11·12]';
COMMENT ON COLUMN migration_item.line_no IS '회원 파일의 논리 레코드 번호. 헤더가 있으면 헤더부터 1로 계산 [F-ITG-08·11·12]';
COMMENT ON COLUMN migration_item.member_id IS '해당 파일에서 소유자를 확인한 회원 [F-ITG-08~12·15]';
COMMENT ON COLUMN migration_item.item_id IS '동일 원본 검증 후 연결 [F-ITG-08~12·15]';
COMMENT ON COLUMN migration_item.status IS '검증·저장·대조 상태 [F-ITG-05·08~12·15]';
COMMENT ON COLUMN migration_item.reason_code IS '사전 제외·보류·종료 사유. CLOSED_WITHOUT_RETURN은 실제 반납 없이 종결된 대여의 사전 제외 근거 [F-ITG-05·08~12·15]';
COMMENT ON COLUMN migration_item.compared_at IS '원본과 대조한 시각 [F-ITG-09·11·12·15]';
COMMENT ON COLUMN migration_item.created_at IS '최초 생성 시각';
COMMENT ON COLUMN migration_item.updated_at IS '마지막 변경 시각';

-- 3.18  계정 등록·권리 저장·정정의 회원별 또는 항목별 요청과 최초 결과
CREATE TABLE transfer_request (
    account_check_until timestamptz,
    waiting_checked_at timestamptz,
    CONSTRAINT ck_account_check_target CHECK (purpose='ACCOUNT' OR (account_check_until IS NULL AND waiting_checked_at IS NULL)),
    request_id                          varchar(40) NOT NULL,
    member_id                           varchar(40) NOT NULL,
    origin_id                           varchar(40) NOT NULL,
    item_id                             varchar(40),
    previous_id                         varchar(40),
    account_request_id                  varchar(40),
    purpose                             varchar(24) NOT NULL,
    request_hash                        varchar(64) NOT NULL,
    status                              varchar(24) DEFAULT 'WAITING' NOT NULL,
    first_sent_at                       timestamptz,
    attempt_no                          integer DEFAULT 0 NOT NULL,
    batch_key                           varchar(40),
    responded_at                        timestamptz,
    result_ref                          varchar(40),
    first_request_ref                   varchar(40),
    result_hash                         varchar(64),
    account_result                      varchar(24),
    pass_result                         varchar(24),
    original_expires_at                 timestamptz,
    close_reason                        varchar(24),
    close_type                          varchar(24),
    reason_code                         varchar(40),
    finalized_at                        timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_transfer_request PRIMARY KEY (request_id)
);
COMMENT ON TABLE transfer_request IS '계정 등록·등록 뒤 종료 요청·권리 저장·정정의 회원별 또는 항목별 요청과 최초 결과';
COMMENT ON COLUMN transfer_request.request_id IS '회원별 계정 요청 번호 또는 항목별 반영·정정 요청 번호 [F-ITG-05·09·10·11·12·15]';
COMMENT ON COLUMN transfer_request.member_id IS '전송하는 판의 회원 처리 번호 [F-ITG-05·09·10·11·12·15]';
COMMENT ON COLUMN transfer_request.origin_id IS '판이 바뀌어도 동일한 원천 회원. 항목 소유자 대조에도 사용 [F-ITG-09·10·11·15]';
COMMENT ON COLUMN transfer_request.item_id IS '계정 등록 외 필수. 판을 넘어 중복 확인 [F-ITG-09·10·11·12·15]';
COMMENT ON COLUMN transfer_request.previous_id IS '정정 시 이전 요청 또는 최초 이관 요청 [F-ITG-09·10·11·12·15]';
COMMENT ON COLUMN transfer_request.account_request_id IS '확인한 회원 계정의 최초 요청. 지갑 이관과 종료 요청에 필요 [F-ITG-10·11·15]';
COMMENT ON COLUMN transfer_request.purpose IS '받는 서비스와 목적 [F-ITG-05·09·10·11·12·15]';
COMMENT ON COLUMN transfer_request.request_hash IS '변경 불가 업무 입력의 확인값 [F-ITG-09·10·11·15]';
COMMENT ON COLUMN transfer_request.status IS '요청 상태 [F-ITG-05·09·10·11·12·15]';
COMMENT ON COLUMN transfer_request.first_sent_at IS '최초 전송 직전 기록 시각. 실제 도착 여부와 구분 [F-ITG-05·09·10·11·15]';
COMMENT ON COLUMN transfer_request.attempt_no IS '전송 직전 저장하는 시도 순번. 재시도 때도 요청 번호는 유지 [F-ITG-09·10·15]';
COMMENT ON COLUMN transfer_request.batch_key IS '계정 등록 묶음의 UUIDv7 키. 같은 전송의 통신 재시도는 유지하고 최신 상태 확인·재편성 때 교체 [F-ITG-09·15]';
COMMENT ON COLUMN transfer_request.responded_at IS '마지막 유효 응답 수신 [F-ITG-05·09·10·11·15]';
COMMENT ON COLUMN transfer_request.result_ref IS '저장 번호 또는 회원번호. 미저장 시 없음 [F-ITG-09·10·11·12·15]';
COMMENT ON COLUMN transfer_request.first_request_ref IS '최초 요청 번호. 원본 중복에 대한 제공자의 연결 응답에서만 기록 [F-ITG-10·11·15]';
COMMENT ON COLUMN transfer_request.result_hash IS '최초 결과 확인값 [F-ITG-09·10·11·15]';
COMMENT ON COLUMN transfer_request.account_result IS '계정 정상 접수 결과. WAITING 가입 대기, LINKED 연결, CREATED 종전 생성 기록 [F-ITG-09·11·12]';
COMMENT ON COLUMN transfer_request.pass_result IS 'Billing이 준 최초 발급 상태 [F-ITG-10·11·12]';
CREATE TABLE payment_check (
    request_id varchar(40) PRIMARY KEY REFERENCES transfer_request(request_id) ON DELETE CASCADE,
    expires_at timestamptz NOT NULL,
    next_check_at timestamptz NOT NULL DEFAULT now(),
    failures integer NOT NULL DEFAULT 0 CHECK (failures >= 0),
    linked_hash varchar(64),
    checked_hash varchar(64),
    CONSTRAINT ck_payment_link_evidence CHECK (checked_hash IS NULL OR linked_hash IS NOT NULL)
);
COMMENT ON TABLE payment_check IS '기존 결제 미확정 요청별 Payment 보관 만료와 결과 재확인 일정 [F-ITG-10·15]';

COMMENT ON COLUMN transfer_request.original_expires_at IS '만료 미발급(EXPIRED)으로 확정된 이용권의 원래 만료 시각. 본인 이관 진행 조회의 안내에만 씀. 그 밖에는 NULL [F-ITG-09·10]';
COMMENT ON COLUMN transfer_request.close_reason IS '종료 요청(API-ACC-93) 사유. 개시 뒤 첫 로그인 전 철회만 REVOKED를 POST_OPEN_REVOKED로 변환 [F-ITG-09·15]';
COMMENT ON COLUMN transfer_request.close_type IS 'Account가 준 종료 구분(closeType). 종료 결과를 받았을 때만 [F-ITG-09·11·12]';
COMMENT ON COLUMN transfer_request.reason_code IS '처리 결과 또는 보류 사유 [F-ITG-09·10·11·12·15]';
COMMENT ON COLUMN transfer_request.finalized_at IS '저장·최종 거절·종료 확정 시각 [F-ITG-05·09·10·11·15]';
COMMENT ON COLUMN transfer_request.created_at IS '최초 생성 시각';
COMMENT ON COLUMN transfer_request.updated_at IS '마지막 변경 시각';

-- 3.19  항목별 변환값과 재전송·대조에 필요한 한시 자료
CREATE TABLE temporary_record (
    record_id                           varchar(40) NOT NULL,
    file_id                             varchar(40) NOT NULL,
    line_no                             integer NOT NULL,
    member_id                           varchar(40),
    import_item_id                      varchar(40),
    request_id                          varchar(40),
    account_ref                         text,
    minutes_per_use                     integer,
    raw_balance                         text,
    normalized_data                     jsonb,
    request_data                        jsonb,
    response_data                       jsonb,
    expires_at                          timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_temporary_record PRIMARY KEY (record_id)
);
COMMENT ON TABLE temporary_record IS '항목별 변환값과 재전송·대조에 필요한 한시 자료';
COMMENT ON COLUMN temporary_record.record_id IS '임시 자료 번호 [F-ITG-07~11·15]';
COMMENT ON COLUMN temporary_record.file_id IS '원본 구성 파일 [F-ITG-05·07·08·11]';
COMMENT ON COLUMN temporary_record.line_no IS '파일의 논리 레코드 번호. 헤더가 있으면 헤더부터 1로 계산 [F-ITG-07·08·11]';
COMMENT ON COLUMN temporary_record.member_id IS '확인된 자료의 회원 처리 번호 [F-ITG-05·08·09·10·11·15]';
COMMENT ON COLUMN temporary_record.import_item_id IS '이용권·대여·지갑 원본 행이면 연결 [F-ITG-08·09·10·11·15]';
COMMENT ON COLUMN temporary_record.request_id IS '요청을 준비했을 때만 연결 [F-ITG-09·10·11·15]';
COMMENT ON COLUMN temporary_record.account_ref IS 'Account 전용 회원 자료의 불투명 참조 [F-ITG-07·08·09·15]';
COMMENT ON COLUMN temporary_record.minutes_per_use IS '이용권 1회 사용 시간(분) [F-ITG-08·10]';
COMMENT ON COLUMN temporary_record.raw_balance IS '지갑 금액의 정밀도·단위 변환 전 문자열. 400.9도 그대로 유지 [F-ITG-08·10·11·15]';
COMMENT ON COLUMN temporary_record.normalized_data IS '대조용 변환값. 비밀번호·전화번호·이름·생년월일 원문 제외 [F-ITG-08·09·10·11·15]';
COMMENT ON COLUMN temporary_record.request_data IS '해당 회원·항목의 고정 요청값. 일괄 전송 전체를 보관하지 않음 [F-ITG-09·10·11·15]';
COMMENT ON COLUMN temporary_record.response_data IS '대조 전의 항목별 상세 응답 [F-ITG-09·10·11·12·15]';
COMMENT ON COLUMN temporary_record.expires_at IS '자료별 보관 기한(D-ITG-51). 개시 전 NULL. 파기 전 확인·기한 후 처리(D-ITG-51·58)에도 이 기준 시각은 유지 [F-ITG-07~11·15]';
COMMENT ON COLUMN temporary_record.created_at IS '최초 생성 시각';
COMMENT ON COLUMN temporary_record.updated_at IS '마지막 변경 시각';

-- 3.20  응답보다 먼저 올 수 있는 탈퇴 취소·확정 통지
CREATE TABLE withdrawal_notice (
    notice_id                           varchar(40) NOT NULL,
    user_id                             varchar(40) NOT NULL,
    withdrawal_id                       varchar(40) NOT NULL,
    kind                                varchar(24) NOT NULL,
    occurred_at                         timestamptz NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_withdrawal_notice PRIMARY KEY (notice_id)
);
COMMENT ON TABLE withdrawal_notice IS '응답보다 먼저 올 수 있는 탈퇴 취소·확정 통지';
COMMENT ON COLUMN withdrawal_notice.notice_id IS '지역 통지 기록 번호 [F-ITG-09·10·11·15]';
COMMENT ON COLUMN withdrawal_notice.user_id IS 'Account 회원번호 [F-ITG-09·10·11·15]';
COMMENT ON COLUMN withdrawal_notice.withdrawal_id IS '탈퇴 신청 번호 [F-ITG-09·10·11·15]';
COMMENT ON COLUMN withdrawal_notice.kind IS '통지 유형 [F-ITG-09·10·11·15]';
COMMENT ON COLUMN withdrawal_notice.occurred_at IS '취소는 이벤트 봉투 occurredAt, 확정은 Account 최초 확정 시각 [F-ITG-09·10·15]';
COMMENT ON COLUMN withdrawal_notice.created_at IS '최초 생성 시각';
COMMENT ON COLUMN withdrawal_notice.updated_at IS '마지막 변경 시각';

-- 3.21  Billing의 탈퇴 처리 중 거절을 받은 시도 한 번
CREATE TABLE pass_rejection (
    rejection_id                        varchar(40) NOT NULL,
    request_id                          varchar(40) NOT NULL,
    attempt_no                          integer NOT NULL,
    user_id                             varchar(40) NOT NULL,
    withdrawal_id                       varchar(40) NOT NULL,
    rejected_at                         timestamptz NOT NULL,
    notice_id                           varchar(40),
    retried_at                          timestamptz,
    retry_result                        varchar(40),
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_pass_rejection PRIMARY KEY (rejection_id)
);
COMMENT ON TABLE pass_rejection IS 'Billing의 탈퇴 처리 중 거절을 받은 시도 한 번';
COMMENT ON COLUMN pass_rejection.rejection_id IS '거절 번호 [F-ITG-10·15]';
COMMENT ON COLUMN pass_rejection.request_id IS '이용권 승계 요청 [F-ITG-10·11·15]';
COMMENT ON COLUMN pass_rejection.attempt_no IS '같은 요청의 시도 순번 [F-ITG-10·15]';
COMMENT ON COLUMN pass_rejection.user_id IS '거절된 회원번호 [F-ITG-10·15]';
COMMENT ON COLUMN pass_rejection.withdrawal_id IS 'Billing이 그 시도에 반환한 탈퇴 요청 번호 [F-ITG-10·11·15]';
COMMENT ON COLUMN pass_rejection.rejected_at IS '응답 시각 [F-ITG-10·15]';
COMMENT ON COLUMN pass_rejection.notice_id IS '정확히 일치한 취소 또는 확정 근거 [F-ITG-10·11·15]';
COMMENT ON COLUMN pass_rejection.retried_at IS '이 거절을 해소하기 위해 실제 재요청한 시각 [F-ITG-10·15]';
COMMENT ON COLUMN pass_rejection.retry_result IS '다음 응답의 결과 구분 [F-ITG-10·11·15]';
COMMENT ON COLUMN pass_rejection.created_at IS '최초 생성 시각';
COMMENT ON COLUMN pass_rejection.updated_at IS '마지막 변경 시각';

-- 3.22  정정 순서를 판단하는 지갑별 기준
CREATE TABLE wallet_progress (
    item_id                             varchar(40) NOT NULL,
    first_request_id                    varchar(40) NOT NULL,
    verified_version                    bigint NOT NULL,
    accepted_version                    bigint NOT NULL,
    sent_hash varchar(64),
    applied_version                     bigint NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_wallet_progress PRIMARY KEY (item_id)
);
COMMENT ON TABLE wallet_progress IS '정정 순서를 판단하는 지갑별 기준';
COMMENT ON COLUMN wallet_progress.item_id IS '원 지갑 연결 번호 [F-ITG-08·11·12·15]';
COMMENT ON COLUMN wallet_progress.first_request_id IS '최초 저장을 확인한 이 지역의 WALLET 요청 번호. result_ref가 이관 내역 번호 [F-ITG-08·11·12·15]';
COMMENT ON COLUMN wallet_progress.verified_version IS '검증을 통과한 최신 정정 차수 [F-ITG-08·12·15]';
COMMENT ON COLUMN wallet_progress.accepted_version IS '보류를 포함한 최신 유효 접수 차수 [F-ITG-11·12·15]';
COMMENT ON COLUMN wallet_progress.sent_hash IS '저장 결과 확인 후 기록하는 원본 기록 번호와 금액의 해시. 두 값의 변경 대조 [F-ITG-11]';
COMMENT ON COLUMN wallet_progress.applied_version IS '실제 반영한 최종 차수 [F-ITG-11·12·15]';
COMMENT ON COLUMN wallet_progress.created_at IS '최초 생성 시각';
COMMENT ON COLUMN wallet_progress.updated_at IS '마지막 변경 시각';

-- 3.23  한 지갑에 전달한 정정판 한 건
CREATE TABLE wallet_correction (
    request_id                          varchar(40) NOT NULL,
    item_id                             varchar(40) NOT NULL,
    revision                            bigint NOT NULL,
    source_version                      varchar(40) NOT NULL,
    content_hash                        varchar(64) NOT NULL,
    correction_id                       varchar(40),
    review_ref                          text,
    applied_at                          timestamptz,
    compared_at                         timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_wallet_correction PRIMARY KEY (request_id)
);
COMMENT ON TABLE wallet_correction IS '한 지갑에 전달한 정정판 한 건';
COMMENT ON COLUMN wallet_correction.request_id IS '정정 요청 번호 [F-ITG-11·12·15]';
COMMENT ON COLUMN wallet_correction.item_id IS '지갑별 기준 [F-ITG-11·12·15]';
COMMENT ON COLUMN wallet_correction.revision IS '원천의 정정 순서 [F-ITG-08·11·12·15]';
COMMENT ON COLUMN wallet_correction.source_version IS '정정 자료 판 [F-ITG-08·11·12·15]';
COMMENT ON COLUMN wallet_correction.content_hash IS '최종 잔액·원천 단위·사유 등 동일 내용 대조 [F-ITG-08·15]';
COMMENT ON COLUMN wallet_correction.correction_id IS 'Mileage 정정 번호. 잔액 부족 보류 때도 보존 [F-ITG-11·12·15]';
COMMENT ON COLUMN wallet_correction.review_ref IS '잔액 부족 후 재심사 근거 참조 [F-ITG-12·15]';
COMMENT ON COLUMN wallet_correction.applied_at IS '반영 또는 거절을 확정한 시각. 보류 중에는 NULL [F-ITG-11·12·15]';
COMMENT ON COLUMN wallet_correction.compared_at IS '실제 반영 차액의 대조 완료 시각 [F-ITG-11·12]';
COMMENT ON COLUMN wallet_correction.created_at IS '최초 생성 시각';
COMMENT ON COLUMN wallet_correction.updated_at IS '마지막 변경 시각';

-- 3.24  전송 뒤 결과를 잃은 요청의 종료 대조·인계
CREATE TABLE closure_review (
    review_id                           varchar(40) NOT NULL,
    legacy_org_id                       varchar(40) NOT NULL,
    migration_ref                       varchar(40) NOT NULL,
    request_ref                         varchar(40) NOT NULL,
    target                              varchar(24) NOT NULL,
    purpose                             varchar(24) NOT NULL,
    status                              varchar(24) NOT NULL,
    checked_at                          timestamptz,
    withdrawal_ref                      varchar(40),
    billing_hold_reason                 varchar(40),
    first_request_ref                   varchar(40),
    rejection_reason                    varchar(40),
    unknown_reason                      varchar(40),
    handoff_ref                         text,
    accepted_at                         timestamptz,
    lookup_verified_at                  timestamptz,
    finished_at                         timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_closure_review PRIMARY KEY (review_id)
);
COMMENT ON TABLE closure_review IS '전송 뒤 결과를 잃은 요청의 종료 대조·인계';
COMMENT ON COLUMN closure_review.review_id IS '종료 확인 기록 번호 [F-ITG-05·11]';
COMMENT ON COLUMN closure_review.legacy_org_id IS '대상 기관 [F-ITG-05·11]';
COMMENT ON COLUMN closure_review.migration_ref IS '원래 이관 번호. 임시 본문 파기 뒤에도 인계 시 사용 [F-ITG-05·11]';
COMMENT ON COLUMN closure_review.request_ref IS '기존 요청 번호. 인계 후에도 독립적으로 조회 [F-ITG-05·11]';
COMMENT ON COLUMN closure_review.target IS '조회 또는 인수 주체 [F-ITG-05·11]';
COMMENT ON COLUMN closure_review.purpose IS '업무 구분 [F-ITG-05·11]';
COMMENT ON COLUMN closure_review.status IS '확인 상태 [F-ITG-05·11·15]';
COMMENT ON COLUMN closure_review.checked_at IS '최종 대조 시각. 계정은 재조회하지 않음 [F-ITG-11]';
COMMENT ON COLUMN closure_review.withdrawal_ref IS 'Billing이 탈퇴 처리 중 미저장으로 회신한 탈퇴 요청 번호 [F-ITG-11]';
COMMENT ON COLUMN closure_review.billing_hold_reason IS 'Billing 조건 보류 코드. 탈퇴 처리 중 미저장과 구분 [F-ITG-11]';
COMMENT ON COLUMN closure_review.first_request_ref IS '조회한 번호와 다른 최초 요청 번호. Billing·Rental·Mileage가 연결한 경우만 기록 [F-ITG-11]';
COMMENT ON COLUMN closure_review.rejection_reason IS '최종 거절 응답의 비식별 사유 코드 [F-ITG-11]';
COMMENT ON COLUMN closure_review.unknown_reason IS '미확정 사유. 계정 인계 시 NO_RESPONSE·HELD·REF_MISMATCH 중 하나 [F-ITG-05·11·15]';
COMMENT ON COLUMN closure_review.handoff_ref IS '계정 인수 또는 Tenant 재조회 증빙 참조 [F-ITG-11]';
COMMENT ON COLUMN closure_review.accepted_at IS '계정은 API-ACC-63의 receivedAt, 그 외는 Tenant의 재조회 증빙 기록 시각 [F-ITG-11]';
COMMENT ON COLUMN closure_review.lookup_verified_at IS '계정 인수 또는 Tenant의 재조회 증빙을 확인한 시각 [F-ITG-11]';
COMMENT ON COLUMN closure_review.finished_at IS '지역 확인 업무를 마감한 시각 [F-ITG-11]';
COMMENT ON COLUMN closure_review.created_at IS '최초 생성 시각';
COMMENT ON COLUMN closure_review.updated_at IS '마지막 변경 시각';

-- 3.25  동일 범위의 자동 복구와 다음 실행 근거
CREATE TABLE recovery_task (
    task_id                             varchar(40) NOT NULL,
    target_kind                         varchar(24) NOT NULL,
    target_ref                          varchar(40) NOT NULL,
    step_code                           varchar(40) NOT NULL,
    status                              varchar(24) NOT NULL,
    attempts                            integer DEFAULT 0 NOT NULL,
    timeout_count                       integer DEFAULT 0 NOT NULL,
    next_attempt_at                     timestamptz,
    checkpoint                          text,
    reason_code                         varchar(40),
    lease_until                         timestamptz,
    claim_no                            bigint DEFAULT 0 NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_recovery_task PRIMARY KEY (task_id)
);
COMMENT ON TABLE recovery_task IS '동일 범위의 자동 복구와 다음 실행 근거';
COMMENT ON COLUMN recovery_task.task_id IS '복구 번호 [F-ITG-02~12·14·15·16]';
COMMENT ON COLUMN recovery_task.target_kind IS '중단된 업무 종류 [F-ITG-02~12·14·15·16]';
COMMENT ON COLUMN recovery_task.target_ref IS '대상의 내부 번호 또는 접수 전 자료 통지 번호 [F-ITG-02~12·14·15·16]';
COMMENT ON COLUMN recovery_task.step_code IS '중단 단계 [F-ITG-02~12·14·15·16]';
COMMENT ON COLUMN recovery_task.status IS '스케줄 상태 [F-ITG-02~12·14·15·16]';
COMMENT ON COLUMN recovery_task.attempts IS '실행 횟수 [F-ITG-03·04·06~11·14·15·16]';
COMMENT ON COLUMN recovery_task.timeout_count IS '연속 무응답 수 [F-ITG-04·09·10·11·15·16]';
COMMENT ON COLUMN recovery_task.next_attempt_at IS '복구 시각. 근거 대기이면 비움 [F-ITG-02~12·14·15·16]';
COMMENT ON COLUMN recovery_task.checkpoint IS '마지막 성공 위치나 재개 시점. 원본·금액 제외 [F-ITG-03·04·07~11·14·15·16]';
COMMENT ON COLUMN recovery_task.reason_code IS '실패·보류 사유 [F-ITG-03~11·14·15·16]';
COMMENT ON COLUMN recovery_task.lease_until IS '담당 Pod가 중단되었을 때 재선점 가능 시각 [F-ITG-09·10·15·16]';
COMMENT ON COLUMN recovery_task.claim_no IS '이전 작업자의 늦은 결과를 막는 선점 차수 [F-ITG-09·10·15·16]';
COMMENT ON COLUMN recovery_task.created_at IS '최초 생성 시각';
COMMENT ON COLUMN recovery_task.updated_at IS '마지막 변경 시각';

-- 3.26  한 번의 원본 정정 또는 업무 확인이 필요한 예외
CREATE TABLE exception_case (
    exception_id                        varchar(40) NOT NULL,
    target_kind                         varchar(24) NOT NULL,
    target_ref                          varchar(40) NOT NULL,
    stage_code                          varchar(40) NOT NULL,
    occurrence_key                      varchar(64) NOT NULL,
    error_class                         varchar(40) NOT NULL,
    file_kind                           varchar(24),
    file_id                             varchar(40),
    action_status                       varchar(24) NOT NULL,
    required_evidence                   varchar(24),
    bundle_ref                          text,
    input_hash                          varchar(64),
    last_notice_at                      timestamptz,
    line_no                             integer,
    field_name                          text,
    is_correction                       boolean NOT NULL,
    opened_at                           timestamptz NOT NULL,
    resolved_at                         timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_exception_case PRIMARY KEY (exception_id)
);
COMMENT ON TABLE exception_case IS '한 번의 원본 정정 또는 업무 확인이 필요한 예외';
COMMENT ON COLUMN exception_case.exception_id IS '예외 번호 [F-ITG-01·02·03·04·06~15]';
COMMENT ON COLUMN exception_case.target_kind IS '업무 대상 [F-ITG-01·02·03·04·06~15]';
COMMENT ON COLUMN exception_case.target_ref IS '업무 번호 또는 최초 통지 번호 [F-ITG-01·02·03·04·06~15]';
COMMENT ON COLUMN exception_case.stage_code IS '실패 단계 [F-ITG-01·02·03·04·06~15]';
COMMENT ON COLUMN exception_case.occurrence_key IS '판·파일 번호·행·열·오류 원인을 구분한 확인값 [F-ITG-01·03·04·06~11·13·14·15]';
COMMENT ON COLUMN exception_case.error_class IS '오류 분류 [F-ITG-01·02·03·04·06~15]';
COMMENT ON COLUMN exception_case.file_kind IS '원본 파일 종류. 파일 무관 예외이면 생략 [F-ITG-01·02·03·04·06~13·15]';
COMMENT ON COLUMN exception_case.file_id IS '확인된 회원 이관 오류 파일의 비식별 번호. 원천 시스템은 파일의 승인 설정에서 확인 [F-ITG-07~12·15]';
COMMENT ON COLUMN exception_case.action_status IS '이 예외의 현재 조치 상태 [F-ITG-02·12·15]';
COMMENT ON COLUMN exception_case.required_evidence IS '현재 새로 받을 수 있는 근거의 종류 [F-ITG-02·12·15]';
COMMENT ON COLUMN exception_case.bundle_ref IS '접수 전 거절의 업무 구분·기관·자료 묶음·버전 참조 [F-ITG-01·02·06·07·12·13·15]';
COMMENT ON COLUMN exception_case.input_hash IS '접수 전 자료 내용 확인값 [F-ITG-01·06·07·13·15]';
COMMENT ON COLUMN exception_case.last_notice_at IS '완료 목록의 마지막 통지 시각 [F-ITG-01·06·07·15]';
COMMENT ON COLUMN exception_case.line_no IS '회원·자산의 파일별 논리 레코드 번호. 헤더 포함 1부터, 파일 전체 오류는 NULL [F-ITG-02·03·04·08~15]';
COMMENT ON COLUMN exception_case.field_name IS '잘못된 항목이나 열 이름. 헤더가 손상되면 열 번호 문자열 [F-ITG-02·03·08~13·15]';
COMMENT ON COLUMN exception_case.is_correction IS '원본을 고쳐야 하는 예외인지 여부 [F-ITG-02·12·15]';
COMMENT ON COLUMN exception_case.opened_at IS '최초 확인 시각 [F-ITG-01·02·03·04·06~15]';
COMMENT ON COLUMN exception_case.resolved_at IS '근거 검증과 조치가 끝난 시각 [F-ITG-02·12·15]';
COMMENT ON COLUMN exception_case.created_at IS '최초 생성 시각';
COMMENT ON COLUMN exception_case.updated_at IS '마지막 변경 시각';

-- 3.27  자동 복구 시도 또는 MASTER·ROOT의 조치 근거 한 건
CREATE TABLE recovery_history (
    history_id                          varchar(40) NOT NULL,
    task_id                             varchar(40),
    exception_id                        varchar(40),
    action_ref                          varchar(40) NOT NULL,
    actor_id                            varchar(40),
    occurred_at                         timestamptz NOT NULL,
    result_code                         varchar(40) NOT NULL,
    reason_code                         varchar(40),
    evidence_type                       varchar(24),
    evidence_ref                        text,
    resume_point                        text,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_recovery_history PRIMARY KEY (history_id)
);
COMMENT ON TABLE recovery_history IS '자동 복구 시도 또는 MASTER·ROOT의 조치 근거 한 건';
COMMENT ON COLUMN recovery_history.history_id IS '처리 기록 번호 [F-ITG-02·04·12·14·15]';
COMMENT ON COLUMN recovery_history.task_id IS '자동 복구 작업 [F-ITG-04·14·15]';
COMMENT ON COLUMN recovery_history.exception_id IS '예외에 대한 조치 [F-ITG-02·12·15]';
COMMENT ON COLUMN recovery_history.action_ref IS '동일 조치의 재실행을 구분하는 번호 [F-ITG-02·04·12·14·15]';
COMMENT ON COLUMN recovery_history.actor_id IS '소속 MASTER 또는 종료 후 결과 모순을 해결한 ROOT 번호. 자동 실행이면 없음 [F-ITG-02·12]';
COMMENT ON COLUMN recovery_history.occurred_at IS '처리 시각 [F-ITG-02·04·12·14·15]';
COMMENT ON COLUMN recovery_history.result_code IS '실행 결과 분류 [F-ITG-02·04·12·14·15]';
COMMENT ON COLUMN recovery_history.reason_code IS '관리자가 선택한 처리 사유. 자동 처리 시 없음 [F-ITG-02·12]';
COMMENT ON COLUMN recovery_history.evidence_type IS '근거 종류. 관리자 접수 시 필수 [F-ITG-02·12·15]';
COMMENT ON COLUMN recovery_history.evidence_ref IS '정정 근거 또는 확인한 파일 판의 참조 [F-ITG-02·12·15]';
COMMENT ON COLUMN recovery_history.resume_point IS '해당 시도의 마지막 성공 위치 [F-ITG-04·14·15]';
COMMENT ON COLUMN recovery_history.created_at IS '최초 생성 시각';
COMMENT ON COLUMN recovery_history.updated_at IS '마지막 변경 시각';

-- 3.28  재발행 때 유지할 업무 원인 번호와 최초 요청
CREATE TABLE alert_request (
    cause_id                            varchar(40) NOT NULL,
    exception_id                        varchar(40),
    kind                                varchar(24) NOT NULL,
    work_ref                            varchar(40) NOT NULL,
    step_code                           varchar(40) NOT NULL,
    error_class                         varchar(40) NOT NULL,
    occurred_at                         timestamptz NOT NULL,
    requested_at                        timestamptz NOT NULL,
    valid_until                         timestamptz NOT NULL,
    published_at                        timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_alert_request PRIMARY KEY (cause_id)
);
COMMENT ON TABLE alert_request IS '재발행 때 유지할 업무 원인 번호와 최초 요청';
COMMENT ON COLUMN alert_request.cause_id IS '고정 원인 번호 [F-ITG-04·14·15]';
COMMENT ON COLUMN alert_request.exception_id IS '원본 정정 대상 [F-ITG-15]';
COMMENT ON COLUMN alert_request.kind IS '발송 사유 [F-ITG-04·14·15]';
COMMENT ON COLUMN alert_request.work_ref IS '작업 또는 예외 번호 [F-ITG-04·14·15]';
COMMENT ON COLUMN alert_request.step_code IS '업무 단계 [F-ITG-04·14·15]';
COMMENT ON COLUMN alert_request.error_class IS '발송 문구용 오류 분류 [F-ITG-04·14·15]';
COMMENT ON COLUMN alert_request.occurred_at IS '업무 발생 시각 [F-ITG-04·14·15]';
COMMENT ON COLUMN alert_request.requested_at IS '최초 요청 시각 [F-ITG-04·14·15]';
COMMENT ON COLUMN alert_request.valid_until IS '업무 알림 발송 기한 [F-ITG-04·14·15]';
COMMENT ON COLUMN alert_request.published_at IS '최초 발행 확인. 알림함 열람 시각과 무관 [F-ITG-04·14·15]';
COMMENT ON COLUMN alert_request.created_at IS '최초 생성 시각';
COMMENT ON COLUMN alert_request.updated_at IS '마지막 변경 시각';

-- 3.29  철거 전 기관·이관별 최신 안내 명단. 인수 0건과 명단 0건을 분리한다.
CREATE TABLE guidance_list (
    legacy_org_id                       varchar(40) NOT NULL,
    migration_ref                       varchar(40) NOT NULL,
    end_applied_no                      bigint NOT NULL,
    list_version                        bigint NOT NULL,
    total_count                         bigint NOT NULL,
    request_key                         varchar(80) NOT NULL,
    verified_at                         timestamptz,
    expires_at                          timestamptz NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_guidance_list PRIMARY KEY (legacy_org_id, migration_ref)
);

COMMENT ON TABLE guidance_list IS '운영 종료 후 미완료 회원 안내 명단 최신 버전과 지역 검증 근거 [F-ITG-11]';
COMMENT ON COLUMN guidance_list.legacy_org_id IS '원래 운영기관 코드 [F-ITG-11]';
COMMENT ON COLUMN guidance_list.migration_ref IS '계정 요청을 보낸 원래 이관 번호 [F-ITG-11]';
COMMENT ON COLUMN guidance_list.end_applied_no IS '지역의 실제 운영 종료 적용 번호 [F-ITG-05·11]';
COMMENT ON COLUMN guidance_list.list_version IS '범위별 최신 안내 명단 버전 [F-ITG-11]';
COMMENT ON COLUMN guidance_list.total_count IS '전송할 전체 고유 계정 요청 수. 명시한 0건 포함 [F-ITG-11]';
COMMENT ON COLUMN guidance_list.request_key IS '같은 명단 재전송에 사용하는 API-ACC-78 멱등 키 [F-ITG-11]';
COMMENT ON COLUMN guidance_list.verified_at IS '최신 명단과 회신 범위·고유 번호 집합 대조 완료 시각. 대기·충돌은 미확인 [F-ITG-11]';
COMMENT ON COLUMN guidance_list.expires_at IS '명단 보관 승인 상한. 버전 교체나 재시도로 연장 금지 [F-ITG-11]';
COMMENT ON COLUMN guidance_list.created_at IS '범위별 최초 기록 시각';
COMMENT ON COLUMN guidance_list.updated_at IS '마지막 수정 시각';

-- 3.30  빈 명단이면 대상 행이 없다. 전체 교체는 같은 트랜잭션에서 처리한다.
CREATE TABLE guidance_member (
    legacy_org_id                       varchar(40) NOT NULL,
    migration_ref                       varchar(40) NOT NULL,
    list_version                        bigint NOT NULL,
    account_request_id                  varchar(40) NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_guidance_member PRIMARY KEY (legacy_org_id, migration_ref, account_request_id)
);

COMMENT ON TABLE guidance_member IS '최신 안내 대상의 고유 계정 요청 번호. 개인 원문 제외 [F-ITG-11]';
COMMENT ON COLUMN guidance_member.legacy_org_id IS '명단의 기존 기관 [F-ITG-11]';
COMMENT ON COLUMN guidance_member.migration_ref IS '명단의 원래 이관 번호 [F-ITG-11]';
COMMENT ON COLUMN guidance_member.list_version IS '전송할 명단 버전 [F-ITG-11]';
COMMENT ON COLUMN guidance_member.account_request_id IS '같은 기관과 이관 범위에 등록된 계정 요청 번호 [F-ITG-11]';
COMMENT ON COLUMN guidance_member.created_at IS '기록 시각';
COMMENT ON COLUMN guidance_member.updated_at IS '마지막 수정 시각';

-- 3.31  지역 전체 정책 초안 전달 기록
CREATE TABLE policy_delivery (
    source_revision                     bigint NOT NULL,
    ready_applied_no                    bigint NOT NULL,
    scope_ref                           text NOT NULL,
    manifest_ref                        varchar(40) NOT NULL,
    conflict_revision                   bigint,
    manifest_hash                       varchar(64),
    source_count                        integer,
    request_key                         varchar(40),
    request_ref                         text,
    request_hash                        varchar(64),
    status                              varchar(24) DEFAULT 'COLLECTING' NOT NULL,
    received_at                         timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_policy_delivery PRIMARY KEY (source_revision)
);
COMMENT ON TABLE policy_delivery IS '지역의 정책 초안 전달 차수와 Policy의 접수 증빙. 관리자 확정은 Policy 소유';
COMMENT ON COLUMN policy_delivery.source_revision IS '해당 지역의 전체 정책 원본 차수. 기관별 버전과 별도 [F-ITG-08·15·16]';
COMMENT ON COLUMN policy_delivery.ready_applied_no IS '전송을 허용한 준비 적용 번호 [F-ITG-08·15·16]';
COMMENT ON COLUMN policy_delivery.scope_ref IS '해당 차수의 승인 판 참조. 기관·시스템 전체 범위 대조에 사용 [F-ITG-08·15·16]';
COMMENT ON COLUMN policy_delivery.manifest_ref IS '정정 통지·승인 판 변경 시 먼저 발급하는 완료 목록 참조 번호 [F-ITG-06·15·16]';
COMMENT ON COLUMN policy_delivery.conflict_revision IS '같은 참조의 다른 내용이 확인된 기존 차수. 그보다 큰 차수로 전달 보류 [F-ITG-06·08·15·16]';
COMMENT ON COLUMN policy_delivery.manifest_hash IS '기관·시스템별 파일 참조와 설정 판을 포함한 완료 목록 확인값 [F-ITG-15·16]';
COMMENT ON COLUMN policy_delivery.source_count IS '목록과 승인 범위를 대조한 기관·시스템 조합 수 [F-ITG-15·16]';
COMMENT ON COLUMN policy_delivery.request_key IS '초안 전송 시 고정하는 Idempotency-Key [F-ITG-15·16]';
COMMENT ON COLUMN policy_delivery.request_ref IS '개인 자료를 제거한 고정 본문 버전 참조. 파일 접근 정보 제외 [F-ITG-15·16]';
COMMENT ON COLUMN policy_delivery.request_hash IS '재시도 전에 검증하는 요청 본문 확인값 [F-ITG-15·16]';
COMMENT ON COLUMN policy_delivery.status IS '현재 차수의 전달 상태. 관리자 확정 여부와 별도 [F-ITG-08·15·16]';
COMMENT ON COLUMN policy_delivery.received_at IS '같은 원본 차수와 PENDING 응답을 확인한 시각 [F-ITG-08·15·16]';
COMMENT ON COLUMN policy_delivery.created_at IS '최초 생성 시각';
COMMENT ON COLUMN policy_delivery.updated_at IS '마지막 변경 시각';

-- 3.32  지역·실제 종료 적용 번호 안에서 기관과 이관별로 다섯 업무의 최신 번호 집합을 유지한다.
CREATE TABLE pending_list (
    end_applied_no                      bigint NOT NULL,
    legacy_org_id                       varchar(40) NOT NULL,
    migration_ref                       varchar(40) NOT NULL,
    operation                           varchar(24) NOT NULL,
    list_version                        bigint DEFAULT 1 NOT NULL,
    total_count                         bigint NOT NULL,
    request_ids                         jsonb NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_pending_list PRIMARY KEY (end_applied_no, legacy_org_id, migration_ref, operation)
);
COMMENT ON TABLE pending_list IS 'Tenant 재조회를 위한 업무별 미확정 요청 번호 목록. 계정 인수 및 안내와 분리 [F-ITG-11]';
COMMENT ON COLUMN pending_list.end_applied_no IS '실제 운영 종료 적용 번호 [F-ITG-05·11]';
COMMENT ON COLUMN pending_list.legacy_org_id IS '원래 기관 번호 [F-ITG-11]';
COMMENT ON COLUMN pending_list.migration_ref IS '원래 이관 번호 [F-ITG-11]';
COMMENT ON COLUMN pending_list.operation IS '이용권 승계, 과거 대여, 기존 결제, 마일리지 최초 이관 또는 정정 [F-ITG-11]';
COMMENT ON COLUMN pending_list.list_version IS '업무별 최초 1. 번호 집합이 달라질 때만 1 증가 [F-ITG-11]';
COMMENT ON COLUMN pending_list.total_count IS '중복 없는 번호 개수. API에서는 10진 문자열 [F-ITG-11]';
COMMENT ON COLUMN pending_list.request_ids IS '정렬한 원 요청 번호만 포함한 배열. 명시적 0건은 빈 배열 [F-ITG-11]';
COMMENT ON COLUMN pending_list.created_at IS '최초 생성 시각';
COMMENT ON COLUMN pending_list.updated_at IS '마지막 변경 시각';

-- 02  이 서비스에서 사용하는 공통 테이블

-- 공통 10장  업무와 함께 저장한 발송 대상 이벤트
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

-- 확정 응답의 코드만 저장한다. 처리 중인 요청에는 본문도 없다.
-- 204처럼 본문이 없는 확정 응답은 허용한다.
ALTER TABLE idempotency_key
    ADD CONSTRAINT ck_idem_actor CHECK (actor_type IN ('USER', 'SERVICE')),
    ADD CONSTRAINT ck_idem_result CHECK (
        (response_status IS NULL AND response_body IS NULL)
        OR (response_status IS NOT NULL AND response_status BETWEEN 100 AND 599)
    );
CREATE INDEX ix_idem_expires ON idempotency_key (expires_at);

-- 03  업무 제약과 색인

-- 3.1~3.2  지자체 상태와 승인된 설정
-- 기관별 수집 기간이 겹치는지는 원천 시스템별로 잠근 뒤 서비스에서 대조한다.
-- F-ITG-06은 승인된 지역·판과 기관 코드 목록을 검증하여 한 번에 저장한다.
-- Tenant 상태 동기화는 전환 대상을 덮어쓰지 않는다. 설정·수집 자료가 없어도 NONE을 추론하지 않는다.
ALTER TABLE tenant_state
    ADD CONSTRAINT ck_tenant_singleton CHECK (singleton_id = 1),
    ADD CONSTRAINT ck_tenant_scope CHECK (
        (migration_scope = 'UNKNOWN' AND num_nonnulls(scope_org_ids, scope_ref, scope_confirmed_at) = 0)
        OR (scope_ref IS NOT NULL AND scope_ref ~ '[^[:space:]]' AND scope_confirmed_at IS NOT NULL
            AND scope_org_ids IS NOT NULL AND
            CASE WHEN jsonb_typeof(scope_org_ids) = 'array' THEN
                (migration_scope = 'NONE' AND jsonb_array_length(scope_org_ids) = 0)
                OR (migration_scope = 'REQUIRED' AND jsonb_array_length(scope_org_ids) > 0)
            ELSE false END)
    ),
    ADD CONSTRAINT ck_tenant_reservation CHECK (
        num_nonnulls(reservation_no, scheduled_status, scheduled_flags, scheduled_at) IN (0, 4)
        AND (reservation_no IS NULL OR reservation_no BETWEEN 0 AND 9007199254740991)
    ),
    ADD CONSTRAINT ck_tenant_opened CHECK (
        service_opened_at IS NULL OR (isfinite(service_opened_at) AND status IN ('ACTIVE', 'PAUSED', 'ENDED'))
    ),
    ADD CONSTRAINT ck_tenant_state_status CHECK (status IN (
        'REGISTERED', 'READY', 'ACTIVE', 'PAUSED', 'ENDED'
    )),
    ADD CONSTRAINT ck_tenant_state_scheduled_status CHECK (scheduled_status IN (
        'PAUSED', 'ENDED'
    ));

ALTER TABLE source_config
    ADD CONSTRAINT uq_cfg_version UNIQUE (source_system_id, data_kind, format_version, mapping_version, valid_from),
    ADD CONSTRAINT uq_cfg_scope UNIQUE (config_id, legacy_org_id, data_kind),
    ADD CONSTRAINT ck_cfg_org CHECK (legacy_org_id COLLATE "C" ~ '^[A-Z0-9_]{1,40}$'),
    ADD CONSTRAINT ck_cfg_system CHECK (source_system_id COLLATE "C" ~ '^[A-Z0-9_]{1,40}$'),
    ADD CONSTRAINT ck_cfg_period CHECK (valid_until > valid_from),
    ADD CONSTRAINT ck_source_config_data_kind CHECK (data_kind IN (
        'DATASET', 'BEACON', 'MAPPING', 'PUBLIC', 'MEMBER', 'POLICY'
    ));

-- 3.3~3.8  자산 접수와 전송
-- 설정의 기관·자료 종류, 묶음의 단계가 일치해야 한다. 재개 대상 단계는 복합 FK로, 대상 건수·원문과 성공 시 자산별 결과는 전송·결과 저장 트랜잭션에서 대조한다.
ALTER TABLE asset_submission
    ADD CONSTRAINT uq_sub_input UNIQUE (legacy_org_id, kind, bundle_id, source_version),
    ADD CONSTRAINT uq_sub_job UNIQUE (job_id),
    ADD CONSTRAINT ck_sub_counts CHECK (resume_seq >= 0 AND read_failures >= 0 AND save_failures >= 0),
    ADD CONSTRAINT ck_sub_previous CHECK (previous_id <> submission_id),
    ADD CONSTRAINT ck_sub_wakeup CHECK (status <> 'VALIDATING' OR next_attempt_at IS NOT NULL),
    ADD CONSTRAINT ck_sub_correction CHECK (
        (previous_id IS NULL AND correction_ref IS NULL) OR
        (previous_id IS NOT NULL AND correction_ref IS NOT NULL AND correction_ref ~ '[^[:space:]]')
    ),
    ADD CONSTRAINT uq_sub_scope UNIQUE (submission_id, legacy_org_id, kind),
    ADD CONSTRAINT ck_sub_job CHECK ((status NOT IN ('APPLYING', 'COMPLETE') AND resume_seq = 0) OR job_id IS NOT NULL),
    ADD CONSTRAINT fk_asset_submission_source_config FOREIGN KEY (config_id, legacy_org_id, kind)
        REFERENCES source_config (config_id, legacy_org_id, data_kind) ON DELETE RESTRICT,
    ADD CONSTRAINT fk_asset_submission_asset_submission FOREIGN KEY (previous_id, legacy_org_id, kind)
        REFERENCES asset_submission (submission_id, legacy_org_id, kind) ON DELETE RESTRICT,
    ADD CONSTRAINT ck_asset_submission_kind CHECK (kind IN ('DATASET', 'BEACON', 'MAPPING')),
    ADD CONSTRAINT ck_asset_submission_status CHECK (status IN (
        'RECEIVED', 'VALIDATING', 'INVALID', 'READY', 'APPLYING', 'HELD', 'COMPLETE'
    ));
CREATE INDEX ix_sub_retry ON asset_submission (next_attempt_at)
    WHERE next_attempt_at IS NOT NULL;

-- 접수 트랜잭션에서 서비스가 단계 집합 전체를 대조한다. DATASET은 STATION·BIKE, BEACON과 MAPPING은 각각 해당 한 단계다.
-- 허용된 정정본의 빈 단계도 SKIPPED로 남긴다. uq_stage_file은 같은 단계의 중복만 막는다.
ALTER TABLE asset_stage
    ADD CONSTRAINT uq_stage_file UNIQUE (submission_id, kind),
    ADD CONSTRAINT uq_stage_sub UNIQUE (stage_id, submission_id),
    ADD CONSTRAINT ck_stage_size CHECK (file_bytes BETWEEN 0 AND 10000000 AND row_count >= 0 AND batch_count >= 0),
    ADD CONSTRAINT ck_stage_skip CHECK (status <> 'SKIPPED' OR (row_count = 0 AND batch_count = 0)),
    ADD CONSTRAINT ck_stage_wakeup CHECK (status NOT IN ('SENDING','PROCESSING') OR next_check_at IS NOT NULL),
    ADD CONSTRAINT ck_stage_counts CHECK (
        confirmed_rows BETWEEN 0 AND row_count
        AND timeout_count >= 0 AND last_seq >= 0
    ),
    ADD CONSTRAINT fk_asset_stage_asset_submission FOREIGN KEY (submission_id)
        REFERENCES asset_submission (submission_id) ON DELETE RESTRICT,
    ADD CONSTRAINT ck_asset_stage_kind CHECK (kind IN ('STATION', 'BIKE', 'BEACON', 'MAPPING')),
    ADD CONSTRAINT ck_asset_stage_status CHECK (status IN (
        'WAITING', 'SKIPPED', 'SENDING', 'PROCESSING', 'UNKNOWN', 'FINISHED'
    ));
CREATE INDEX ix_stage_poll ON asset_stage (next_check_at)
    WHERE next_check_at IS NOT NULL;

ALTER TABLE asset_batch
    ADD CONSTRAINT uq_batch_no UNIQUE (stage_id, batch_no),
    ADD CONSTRAINT uq_batch_stage UNIQUE (batch_id, stage_id),
    ADD CONSTRAINT ck_batch_time CHECK (accepted_at IS NULL OR (sent_at IS NOT NULL AND accepted_at >= sent_at)),
    ADD CONSTRAINT ck_batch_limits CHECK (batch_no >= 1 AND row_count BETWEEN 1 AND 5000),
    ADD CONSTRAINT fk_asset_batch_asset_stage FOREIGN KEY (stage_id)
        REFERENCES asset_stage (stage_id) ON DELETE RESTRICT;

-- 검증 실패 행은 같은 구분값이나 공개키를 여러 번 기록할 수 있다.
ALTER TABLE asset_row
    ADD CONSTRAINT uq_row_line UNIQUE (stage_id, line_no),
    ADD CONSTRAINT uq_row_stage UNIQUE (row_id, stage_id),
    ADD CONSTRAINT ck_row_line CHECK (line_no >= 2),
    -- U+0000은 text·jsonb로 변환할 수 없으므로 애플리케이션이 DB에 전달하기 전에 검사한다.
    ADD CONSTRAINT ck_row_key CHECK (
        (source_key IS NULL OR (octet_length(source_key) BETWEEN 1 AND 2048 AND source_key !~ '^[[:space:]]|[[:space:]]$'))
        AND ((status = 'INVALID' AND validated_data IS NULL)
             OR (status <> 'INVALID' AND source_key IS NOT NULL AND validated_data IS NOT NULL))
    ),
    ADD CONSTRAINT ck_row_seq CHECK (result_seq >= 0),
    ADD CONSTRAINT ck_row_result CHECK (
        status NOT IN ('SUCCESS','FAILED') OR
        (result_seq IS NOT NULL AND checked_at IS NOT NULL AND batch_id IS NOT NULL)
    ),
    ADD CONSTRAINT ck_row_success CHECK (
        (status = 'SUCCESS' AND assigned_id IS NOT NULL AND assigned_id ~ '[^[:space:]]' AND reason_code IS NULL)
        OR (status <> 'SUCCESS' AND assigned_id IS NULL)
    ),
    ADD CONSTRAINT ck_row_failure CHECK (status <> 'FAILED' OR (reason_code IS NOT NULL AND reason_code ~ '[^[:space:]]')),
    ADD CONSTRAINT ck_row_beacon CHECK (beacon_status IS NULL OR (status = 'SUCCESS' AND beacon_status IN ('INSTALLED','UNINSTALLED','REMOVED'))),
    ADD CONSTRAINT ck_row_final CHECK (status <> 'NOT_REGISTERED' OR
        (final_proof IS NOT NULL AND final_proof ~ '[^[:space:]]' AND checked_at IS NOT NULL AND batch_id IS NOT NULL)),
    ADD CONSTRAINT fk_asset_row_asset_stage FOREIGN KEY (stage_id)
        REFERENCES asset_stage (stage_id) ON DELETE RESTRICT,
    ADD CONSTRAINT fk_asset_row_asset_batch FOREIGN KEY (batch_id, stage_id)
        REFERENCES asset_batch (batch_id, stage_id) ON DELETE RESTRICT,
    ADD CONSTRAINT ck_asset_row_status CHECK (status IN (
        'INVALID', 'VALID', 'PENDING', 'SUCCESS', 'FAILED', 'UNKNOWN', 'NOT_REGISTERED'
    ));
CREATE UNIQUE INDEX uq_row_key ON asset_row (stage_id, source_key)
    WHERE validated_data IS NOT NULL;
CREATE UNIQUE INDEX uq_row_pubkey ON asset_row (stage_id, device_key_hash)
    WHERE validated_data IS NOT NULL AND device_key_hash IS NOT NULL;
CREATE INDEX ix_row_batch ON asset_row (batch_id, line_no);

ALTER TABLE asset_resume
    ADD CONSTRAINT uq_resume_seq UNIQUE (submission_id, resume_seq),
    ADD CONSTRAINT uq_resume_stage UNIQUE (resume_id, stage_id),
    ADD CONSTRAINT ck_resume_count CHECK (row_count BETWEEN 1 AND 5000),
    ADD CONSTRAINT ck_resume_time CHECK (accepted_at IS NULL OR (requested_at IS NOT NULL AND accepted_at >= requested_at)),
    ADD CONSTRAINT ck_resume_rejected CHECK (
        rejected_at IS NULL OR (requested_at IS NOT NULL AND accepted_at IS NULL AND rejected_at >= requested_at)
    ),
    ADD CONSTRAINT ck_resume_seq CHECK (resume_seq > 0),
    ADD CONSTRAINT fk_asset_resume_asset_stage FOREIGN KEY (stage_id, submission_id)
        REFERENCES asset_stage (stage_id, submission_id) ON DELETE RESTRICT;

-- 새 순번의 행을 확정할 때 서비스가 해당 단계를 잠그고 성공 행은 제외한다. 미등록 확인·원인 해소·행 수를 함께 검사한다.
-- 이후 성공한 행의 과거 재개 이력은 유지한다.
ALTER TABLE asset_resume_row
    ADD CONSTRAINT ck_rr_confirm CHECK ((result_code IS NULL) = (confirmed_at IS NULL)),
    ADD CONSTRAINT fk_asset_resume_row_asset_resume FOREIGN KEY (resume_id, stage_id)
        REFERENCES asset_resume (resume_id, stage_id) ON DELETE RESTRICT,
    ADD CONSTRAINT fk_asset_resume_row_asset_row FOREIGN KEY (row_id, stage_id)
        REFERENCES asset_row (row_id, stage_id) ON DELETE RESTRICT,
    ADD CONSTRAINT ck_asset_resume_row_result_code CHECK (result_code IN (
        'SUCCESS', 'FAILED', 'NOT_REGISTERED'
    ));
CREATE INDEX ix_rr_row ON asset_resume_row (row_id, resume_id);

-- 3.9~3.11  공개 자료 변환과 자산 번호 대응
-- 같은 자산 번호의 유효 기간 중첩은 자산 키별로 잠근 뒤 서비스에서 확인한다.
ALTER TABLE conversion
    ADD CONSTRAINT uq_conversion_source UNIQUE (config_id, source_ref, as_of, mapping_version),
    ADD CONSTRAINT fk_conversion_source_config FOREIGN KEY (config_id)
        REFERENCES source_config (config_id) ON DELETE RESTRICT,
    ADD CONSTRAINT fk_conversion_asset_submission FOREIGN KEY (submission_id)
        REFERENCES asset_submission (submission_id) ON DELETE RESTRICT,
    ADD CONSTRAINT ck_conversion_status CHECK (status IN ('READY', 'INCOMPLETE', 'REFERENCE', 'NO_NEW')),
    ADD CONSTRAINT ck_conversion_link CHECK (status in ('READY','NO_NEW') OR submission_id IS NULL),
    ADD CONSTRAINT ck_conversion_source CHECK (bundle_id ~ '[^[:space:]]' AND source_version ~ '[^[:space:]]');
CREATE INDEX ix_conversion_bundle ON conversion (bundle_id, source_version);
CREATE INDEX ix_conversion_submission ON conversion (submission_id);

ALTER TABLE converted_field
    ADD CONSTRAINT uq_conv_field UNIQUE (conversion_id, line_no, field_name, source_ref),
    ADD CONSTRAINT uq_conv_station_revision UNIQUE (field_id, station_identity_id, effective_at),
    ADD CONSTRAINT fk_conv_station_identity FOREIGN KEY (station_identity_id)
        REFERENCES asset_identity (identity_id) ON DELETE RESTRICT,
    ADD CONSTRAINT fk_conv_station_previous FOREIGN KEY (supersedes_field_id, station_identity_id, effective_at)
        REFERENCES converted_field (field_id, station_identity_id, effective_at) ON DELETE RESTRICT,
    ADD CONSTRAINT ck_conv_station_revision CHECK (
        (station_identity_id IS NULL AND effective_at IS NULL AND approved_at IS NULL AND supersedes_field_id IS NULL)
        OR (field_name = 'stationNo' AND station_identity_id IS NOT NULL AND effective_at IS NOT NULL
            AND row_id IS NULL AND (supersedes_field_id IS NULL OR supersedes_field_id <> field_id))
    ),
    ADD CONSTRAINT fk_converted_field_conversion FOREIGN KEY (conversion_id)
        REFERENCES conversion (conversion_id) ON DELETE RESTRICT,
    ADD CONSTRAINT fk_converted_field_asset_row FOREIGN KEY (row_id)
        REFERENCES asset_row (row_id) ON DELETE RESTRICT,
    ADD CONSTRAINT ck_converted_field_disposition CHECK (disposition IN (
        'CANDIDATE', 'EXISTING', 'INCOMPLETE', 'REFERENCE'
    ));

CREATE INDEX ix_conv_station_revision ON converted_field (station_identity_id, effective_at DESC)
    WHERE station_identity_id IS NOT NULL AND approved_at IS NOT NULL;

ALTER TABLE asset_identity
    ADD CONSTRAINT uq_asset_time UNIQUE (source_system_id, asset_kind, legacy_asset_id, valid_from),
    ADD CONSTRAINT ck_asset_period CHECK (valid_until > valid_from),
    ADD CONSTRAINT fk_asset_identity_asset_row FOREIGN KEY (row_id)
        REFERENCES asset_row (row_id) ON DELETE RESTRICT,
    ADD CONSTRAINT ck_asset_identity_asset_kind CHECK (asset_kind IN ('STATION', 'BIKE'));

-- 3.12~3.15  자료 판과 원천 회원
-- 이전 판의 기관은 복합 FK로 확인한다. 여러 판을 경유하는 순환은 기관별로 잠근 뒤 확인한다.
ALTER TABLE migration
    ADD CONSTRAINT uq_mig_source UNIQUE (legacy_org_id, phase, cutoff_at, source_version),
    ADD CONSTRAINT uq_mig_org UNIQUE (migration_id, legacy_org_id),
    ADD CONSTRAINT ck_mig_scope CHECK (transfer_scope_ref ~ '[^[:space:]]'),
    ADD CONSTRAINT ck_mig_previous CHECK (previous_id <> migration_id),
    ADD CONSTRAINT ck_mig_closing CHECK (
        (closing_members IS NULL AND org_excluded_members IS NULL)
        OR (phase IN ('ROSTER', 'FINAL') AND closing_members >= 0 AND org_excluded_members >= 0
            AND org_excluded_members <= closing_members)
    ),
    ADD CONSTRAINT ck_mig_bundle CHECK (btrim(bundle_ref) <> '' AND btrim(source_version) <> ''),
    ADD CONSTRAINT ck_mig_correction CHECK (
        correction_ref IS NULL OR (previous_id IS NOT NULL AND btrim(correction_ref) <> '')
    ),
    ADD CONSTRAINT ck_mig_open CHECK (open_trades >= 0),
    ADD CONSTRAINT ck_mig_prepared CHECK (status <> 'PREPARED' OR phase = 'PRELIMINARY'),
    ADD CONSTRAINT ck_precheck_failure CHECK (precheck_failed_at IS NULL OR
        (precheck_started_at IS NOT NULL AND phone_checked_at IS NULL AND phase='FINAL')),
    ADD CONSTRAINT ck_mig_precheck CHECK (
        precheck_started_at IS NULL OR
        (phase IN ('ROSTER', 'FINAL') AND verified_at IS NOT NULL AND precheck_started_at >= verified_at)
    ),
    ADD CONSTRAINT ck_mig_phone CHECK (
        (phone_checked_version IS NULL AND phone_checked_at IS NULL)
        OR (status = 'VERIFIED' AND phone_checked_at IS NOT NULL
            AND phone_checked_version IS NOT NULL AND phone_checked_version = source_version
            AND precheck_started_at IS NOT NULL AND phone_checked_at >= precheck_started_at)
    ),
    ADD CONSTRAINT ck_mig_hold CHECK ((status = 'HELD') = (reason_code IS NOT NULL)),
    ADD CONSTRAINT ck_mig_reason CHECK (reason_code IN (
        'ITG_MIGRATION_CONFLICT', 'ITG_MIGRATION_INCOMPLETE', 'ITG_TRADE_OPEN',
        'ITG_BUNDLE_MISMATCH', 'ITG_SCHEMA_INVALID', 'ITG_CLOSE_CHECK_FAILED',
        'ITG_STAGING_INTERRUPTED', 'ITG_COLLECTION_BLOCKED', 'ITG_SOURCE_INVALID',
        'ITG_MANIFEST_MISSING', 'ITG_SOURCE_VERSION_CONFLICT'
    )),
    ADD CONSTRAINT ck_mig_verified CHECK (
        status <> 'VERIFIED'
        OR (phase IN ('ROSTER', 'FINAL')
            AND closure_id IS NOT NULL
            AND closed_at IS NOT NULL
            AND verified_at IS NOT NULL
            AND closing_members IS NOT NULL
            AND org_excluded_members IS NOT NULL
            AND (phase <> 'FINAL' OR previous_id IS NOT NULL)
            AND ((phase = 'ROSTER' AND open_trades IS NULL)
                OR (phase = 'FINAL' AND open_trades IS NOT DISTINCT FROM 0)))
    ),
    ADD CONSTRAINT fk_migration_migration FOREIGN KEY (previous_id, legacy_org_id)
        REFERENCES migration (migration_id, legacy_org_id) ON DELETE RESTRICT,
    ADD CONSTRAINT ck_migration_phase CHECK (phase IN ('PRELIMINARY', 'ROSTER', 'FINAL')),
    ADD CONSTRAINT ck_migration_status CHECK (status IN (
        'COLLECTING', 'CONVERTING', 'PREPARED', 'VERIFIED', 'HELD'
    ));
CREATE INDEX ix_mig_gate ON migration (legacy_org_id, phase, verified_at DESC);
CREATE UNIQUE INDEX uq_mig_current ON migration (legacy_org_id, phase) WHERE is_current;
-- 검증된 종료 확정본은 같은 직전 판에서 둘로 갈라질 수 없다.
CREATE UNIQUE INDEX uq_mig_verified_next ON migration (previous_id)
    WHERE phase = 'FINAL' AND status = 'VERIFIED';
CREATE INDEX ix_mig_bundle ON migration (bundle_ref, legacy_org_id, source_version);

ALTER TABLE migration_file
    ADD CONSTRAINT uq_mfile_object UNIQUE (migration_id, config_id, object_ref),
    ADD CONSTRAINT uq_mfile_kind UNIQUE (file_id, kind),
    ADD CONSTRAINT ck_mfile_rows CHECK (expected_rows >= 0 AND actual_rows >= 0),
    ADD CONSTRAINT ck_mfile_counts CHECK (
        (num_nonnulls(eligible_rows, invalid_rows) = 0
            AND (kind <> 'MEMBER' OR verified_at IS NULL))
        OR (kind = 'MEMBER' AND num_nonnulls(eligible_rows, invalid_rows) = 2
            AND actual_rows IS NOT NULL AND eligible_rows >= 0 AND invalid_rows >= 0
            AND eligible_rows::bigint + invalid_rows = actual_rows)
    ),
    ADD CONSTRAINT ck_mfile_verified CHECK (
        verified_at IS NULL OR (actual_rows IS NOT NULL AND expected_rows = actual_rows)
    ),
    ADD CONSTRAINT ck_mfile_config_kind CHECK (config_kind = 'MEMBER'),
    ADD CONSTRAINT fk_migration_file_migration FOREIGN KEY (migration_id, legacy_org_id)
        REFERENCES migration (migration_id, legacy_org_id) ON DELETE RESTRICT,
    ADD CONSTRAINT fk_migration_file_source_config FOREIGN KEY (config_id, legacy_org_id, config_kind)
        REFERENCES source_config (config_id, legacy_org_id, data_kind) ON DELETE RESTRICT,
    ADD CONSTRAINT ck_migration_file_kind CHECK (kind IN (
        'MEMBER', 'ACCOUNT', 'PASS', 'RENTAL', 'WALLET', 'DROPPED', 'PAYMENT'));

-- 회원번호 재사용 정책은 원천별로 고정하며 발급 차수가 없는 경우도 중복을 막는다.
ALTER TABLE member_origin ADD CONSTRAINT ck_origin_number CHECK (
    legacy_member_id ~ '[^[:space:]]' AND (issue_seq IS NULL OR issue_seq ~ '[^[:space:]]')
);
CREATE UNIQUE INDEX uq_origin_seq ON member_origin (source_system_id, legacy_member_id, issue_seq)
    WHERE issue_seq IS NOT NULL;
CREATE UNIQUE INDEX uq_origin_single ON member_origin (source_system_id, legacy_member_id)
    WHERE issue_seq IS NULL;
ALTER TABLE member_origin
    ADD CONSTRAINT ck_origin_completion CHECK (first_login_completed_at IS NULL OR (isfinite(first_login_completed_at) AND is_first_login_pending IS FALSE)),
    ADD CONSTRAINT ck_origin_purge_check CHECK (NOT purge_login_verified OR login_checked_at IS NOT NULL),
    ADD CONSTRAINT ck_origin_first_login CHECK (
        (is_first_login_pending IS NOT FALSE OR user_id IS NOT NULL)
        AND ((first_login_confirmed_at IS NULL) = (first_login_source IS NULL))
        AND (first_login_confirmed_at IS NULL
            OR (isfinite(first_login_confirmed_at) AND is_first_login_pending IS FALSE))
    ),
    ADD CONSTRAINT ck_member_origin_first_login_source CHECK (first_login_source IN ('EVENT', 'RECHECK')),
    ADD CONSTRAINT ck_origin_hold_changed CHECK (
        account_hold_changed_at IS NULL OR (user_id IS NOT NULL AND isfinite(account_hold_changed_at))
    );
CREATE INDEX ix_origin_user ON member_origin (user_id)
    WHERE user_id IS NOT NULL;
-- 서비스 개시 뒤 첫 로그인 대기로 남은 건. 본인 조회 때의 재확인과 하루 한 번 보관 기한 파기가 찾는다.
CREATE INDEX ix_origin_pending ON member_origin (user_id)
    WHERE is_first_login_pending;

ALTER TABLE migration_member
    ADD CONSTRAINT uq_member_origin UNIQUE (migration_id, origin_id),
    ADD CONSTRAINT uq_member_ref UNIQUE (member_id, origin_id),
    ADD CONSTRAINT ck_member_stop CHECK (
        transfer_refused_at IS NULL OR (
            isfinite(transfer_refused_at)
            AND status = 'ENDED' AND end_reason = 'WITHDRAWN'
        )
    ),
    ADD CONSTRAINT ck_member_ended CHECK ((status = 'ENDED') = (ended_at IS NOT NULL)),
    ADD CONSTRAINT ck_member_end_reason CHECK (end_reason IS NULL OR status = 'ENDED'),
    ADD CONSTRAINT ck_migration_member_end_reason CHECK (end_reason IN (
        'MEMBER_CLOSED', 'RETENTION_EXPIRED', 'WITHDRAWN', 'SOURCE_REVOKED', 'TENANT_ENDED', 'SUPERSEDED'
    )),
    ADD CONSTRAINT ck_member_hold CHECK ((status = 'HELD') = (hold_reason IS NOT NULL)),
    ADD CONSTRAINT ck_member_reason CHECK (hold_reason IN (
        'ITG_SCHEMA_INVALID', 'ITG_CLOSE_CHECK_FAILED', 'ITG_ACCOUNT_DEFERRED',
        'ITG_PASS_REQUIRED', 'ITG_PHONE_INVALID', 'ITG_NAME_MISMATCH',
        'ITG_BIRTH_DATE_INVALID', 'ITG_BIRTH_DATE_MISMATCH', 'ITG_IDENTITY_INCOMPLETE', 'ITG_MEMBER_CONFLICT', 'ITG_ACCOUNT_REPLY_MISSING',
        'ITG_MEMBER_CLOSE_REJECTED', 'ITG_FIRST_LOGIN_MISMATCH',
        'ITG_PRECHECK_INCOMPLETE', 'ITG_TRANSFER_BLOCKED', 'ITG_TRANSFER_CONFLICT',
        'ITG_TRANSFER_TIMEOUT', 'ITG_TRANSFER_RESULT_INVALID', 'ITG_COUNT_MISMATCH',
        'ITG_RESULT_MISMATCH', 'ITG_COMPARISON_PENDING', 'ITG_REQUEST_UNRECOVERABLE',
        'ITG_RECOVERY_STOPPED', 'ITG_RETRY_EXHAUSTED'
    )),
    ADD CONSTRAINT ck_member_completed CHECK (status <> 'COMPLETED' OR compared_at IS NOT NULL),
    ADD CONSTRAINT fk_migration_member_migration FOREIGN KEY (migration_id)
        REFERENCES migration (migration_id) ON DELETE RESTRICT,
    ADD CONSTRAINT fk_migration_member_member_origin FOREIGN KEY (origin_id)
        REFERENCES member_origin (origin_id) ON DELETE RESTRICT,
    ADD CONSTRAINT ck_migration_member_status CHECK (status IN (
        'STAGED', 'WAITING', 'REGISTERING', 'KEEPING', 'APPLYING', 'COMPARING', 'COMPLETED', 'HELD', 'ENDED'
    ));
CREATE INDEX ix_member_work ON migration_member (migration_id, status, member_id);
CREATE INDEX ix_member_stop ON migration_member (origin_id)
    WHERE transfer_refused_at IS NOT NULL;

-- 3.16~3.19  원본 항목과 이관 요청
-- 소유자를 특정하지 못한 항목도 보류할 수 있다. 파일·회원의 판과 원천 소유자 일치는 전송 전에 대조한다.
ALTER TABLE item_origin
    ADD CONSTRAINT uq_item_owner UNIQUE (item_id, origin_id),
    -- 원본 번호는 송수신 양쪽이 모두 저장 가능한 길이만 사용한다. 긴 번호는 원본 행 오류로 분리한다.
    ADD CONSTRAINT ck_item_number CHECK (
        char_length(source_item_id) BETWEEN 1 AND 80 AND source_item_id ~ '[^[:space:]]'
    ),
    ADD CONSTRAINT ck_item_wallet CHECK (
        (kind = 'WALLET'
            AND wallet_unit IS NOT NULL
            AND wallet_unit = 'POINT'
            AND (wallet_seq IS NULL OR wallet_seq ~ '[^[:space:]]'))
        OR (kind <> 'WALLET'
            AND wallet_seq IS NULL
            AND wallet_unit IS NULL)
    ),
    ADD CONSTRAINT fk_item_origin_member_origin FOREIGN KEY (origin_id)
        REFERENCES member_origin (origin_id) ON DELETE RESTRICT,
    ADD CONSTRAINT ck_item_origin_kind CHECK (kind IN ('PASS', 'RENTAL', 'WALLET', 'PAYMENT'));
CREATE UNIQUE INDEX uq_item_pass ON item_origin (source_system_id, source_item_id)
    WHERE kind = 'PASS';
CREATE UNIQUE INDEX uq_item_ride ON item_origin (legacy_org_id, source_item_id)
    WHERE kind = 'RENTAL';
CREATE UNIQUE INDEX uq_item_wallet
    ON item_origin (legacy_org_id, source_system_id, source_item_id, (COALESCE(wallet_seq, '')), wallet_unit)
    WHERE kind = 'WALLET';

ALTER TABLE migration_item
    ADD CONSTRAINT uq_mitem_row UNIQUE (file_id, line_no),
    ADD CONSTRAINT ck_mitem_line CHECK (line_no > 0),
    ADD CONSTRAINT ck_mitem_hold_reason CHECK (status <> 'HELD' OR (reason_code IS NOT NULL AND reason_code IN (
        'ITG_TRANSFER_BLOCKED', 'ITG_TRANSFER_CONFLICT', 'ITG_TRANSFER_TIMEOUT',
        'ITG_TERMS_UNSUPPORTED', 'ITG_RENTAL_COPY_PENDING', 'ITG_PASS_WITHDRAWAL_PENDING', 'ITG_PASS_OWNED_BY_OTHER',
        'ITG_TRANSFER_RESULT_INVALID', 'ITG_COUNT_MISMATCH', 'ITG_RESULT_MISMATCH',
        'ITG_COMPARISON_PENDING', 'ITG_HANDOVER_PENDING', 'ITG_REQUEST_UNRECOVERABLE',
        'ITG_RECOVERY_STOPPED', 'ITG_RETRY_EXHAUSTED', 'ITG_WALLET_HELD',
        'ITG_SCHEMA_INVALID', 'ITG_CLOSE_CHECK_FAILED', 'ITG_RENTAL_MAPPING_UNKNOWN',
        'ITG_MEMBER_CONFLICT'
    ))),
    ADD CONSTRAINT ck_mitem_state CHECK (
        (status IN ('HELD','EXCLUDED','ENDED') AND nullif(btrim(reason_code), '') IS NOT NULL)
        OR (status NOT IN ('HELD','EXCLUDED','ENDED') AND member_id IS NOT NULL AND item_id IS NOT NULL)
    ),
    ADD CONSTRAINT ck_mitem_no_return CHECK (
        reason_code IS DISTINCT FROM 'CLOSED_WITHOUT_RETURN' OR status = 'EXCLUDED'
    ),
    ADD CONSTRAINT ck_mitem_compare CHECK (status <> 'CONFIRMED' OR compared_at IS NOT NULL),
    ADD CONSTRAINT uq_mitem_ref UNIQUE (import_item_id, file_id, line_no),
    ADD CONSTRAINT fk_migration_item_migration_file FOREIGN KEY (file_id)
        REFERENCES migration_file (file_id) ON DELETE RESTRICT,
    ADD CONSTRAINT fk_migration_item_migration_member FOREIGN KEY (member_id)
        REFERENCES migration_member (member_id) ON DELETE RESTRICT,
    ADD CONSTRAINT fk_migration_item_item_origin FOREIGN KEY (item_id)
        REFERENCES item_origin (item_id) ON DELETE RESTRICT,
    ADD CONSTRAINT ck_migration_item_status CHECK (status IN (
        'WAITING', 'PROCESSING', 'RETRY', 'HELD', 'CONFIRMED', 'EXCLUDED', 'ENDED'
    ));
CREATE INDEX ix_mitem_member ON migration_item (member_id, status);
CREATE INDEX ix_mitem_source ON migration_item (item_id);

ALTER TABLE transfer_request
    ADD CONSTRAINT uq_tr_item_ref UNIQUE (request_id, item_id),
    ADD CONSTRAINT ck_tr_hold_reason CHECK ((reason_code IS DISTINCT FROM 'ITG_PASS_REQUIRED' OR purpose = 'ACCOUNT') AND (status <> 'HELD' OR (reason_code IS NOT NULL AND reason_code IN (
        'ITG_TRANSFER_BLOCKED', 'ITG_TRANSFER_CONFLICT', 'ITG_TRANSFER_TIMEOUT',
        'ITG_TERMS_UNSUPPORTED', 'ITG_RENTAL_COPY_PENDING', 'ITG_PASS_WITHDRAWAL_PENDING', 'ITG_PASS_OWNED_BY_OTHER',
        'ITG_TRANSFER_RESULT_INVALID', 'ITG_COUNT_MISMATCH', 'ITG_RESULT_MISMATCH',
        'ITG_COMPARISON_PENDING', 'ITG_HANDOVER_PENDING', 'ITG_REQUEST_UNRECOVERABLE',
        'ITG_RECOVERY_STOPPED', 'ITG_RETRY_EXHAUSTED', 'ITG_WALLET_HELD',
        'ITG_ACCOUNT_DEFERRED', 'ITG_PASS_REQUIRED', 'ITG_PHONE_INVALID', 'ITG_NAME_MISMATCH',
        'ITG_BIRTH_DATE_INVALID', 'ITG_BIRTH_DATE_MISMATCH', 'ITG_IDENTITY_INCOMPLETE', 'ITG_MEMBER_CONFLICT',
        'ITG_ACCOUNT_REPLY_MISSING', 'ITG_PRECHECK_INCOMPLETE',
        'ITG_MEMBER_CLOSE_REJECTED', 'ITG_FIRST_LOGIN_MISMATCH'
    )))),
    ADD CONSTRAINT ck_tr_item CHECK ((purpose IN ('ACCOUNT', 'MEMBER_CLOSE')) = (item_id IS NULL)),
    ADD CONSTRAINT ck_tr_close CHECK (
        (purpose = 'MEMBER_CLOSE' AND close_reason IS NOT NULL AND (close_type IS NULL OR status = 'STORED'))
        OR (purpose <> 'MEMBER_CLOSE' AND close_reason IS NULL AND close_type IS NULL)
    ),
    ADD CONSTRAINT ck_transfer_request_close_reason CHECK (close_reason IN ('REFUSED', 'REVOKED', 'LEGACY_LEFT', 'POST_OPEN_REVOKED', 'RETENTION_EXPIRED')),
    ADD CONSTRAINT ck_transfer_request_close_type CHECK (close_type IN ('ACCOUNT_PURGED', 'LINK_CLOSED', 'REQUEST_CLOSED')),
    ADD CONSTRAINT ck_tr_previous CHECK (previous_id <> request_id),
    ADD CONSTRAINT ck_tr_account CHECK (
        (purpose = 'ACCOUNT' AND account_request_id IS NULL)
        OR (purpose <> 'ACCOUNT' AND batch_key IS NULL)
    ),
    ADD CONSTRAINT ck_tr_attempt CHECK (
        (first_sent_at IS NULL AND attempt_no = 0 AND batch_key IS NULL AND status IN ('WAITING','ENDED','HELD'))
        OR (first_sent_at IS NOT NULL AND attempt_no > 0 AND status <> 'WAITING'
            AND (purpose <> 'ACCOUNT' OR batch_key IS NOT NULL))
    ),
    ADD CONSTRAINT ck_tr_result CHECK (
        (status = 'STORED' OR (result_ref IS NULL AND account_result IS NULL AND pass_result IS NULL))
        AND (account_result IS NULL OR purpose = 'ACCOUNT')
        AND (pass_result IS NULL OR purpose = 'PASS')
        AND ((status IN ('STORED','REJECTED','ENDED')) = (finalized_at IS NOT NULL))
        AND (status NOT IN ('STORED','REJECTED') OR responded_at IS NOT NULL)
        AND (status NOT IN ('HELD','REJECTED') OR nullif(btrim(reason_code), '') IS NOT NULL)
        AND (responded_at IS NULL OR (first_sent_at IS NOT NULL AND responded_at >= first_sent_at))
    ),
    ADD CONSTRAINT ck_tr_correction CHECK (purpose <> 'CORRECTION' OR previous_id IS NOT NULL),
    ADD CONSTRAINT ck_tr_wallet CHECK (
        (purpose NOT IN ('WALLET', 'MEMBER_CLOSE') OR account_request_id IS NOT NULL)
        AND account_request_id IS DISTINCT FROM request_id
    ),
    ADD CONSTRAINT ck_tr_first_request CHECK (
        first_request_ref IS NULL OR (
            purpose <> 'ACCOUNT' AND first_request_ref ~ '[^[:space:]]'
            AND first_request_ref <> request_id AND responded_at IS NOT NULL
        )
    ),
    ADD CONSTRAINT ck_tr_stored CHECK (
        status <> 'STORED'
        OR (purpose = 'MEMBER_CLOSE' AND close_type IS NOT NULL)
        OR (purpose = 'ACCOUNT' AND account_result IS NOT DISTINCT FROM 'WAITING' AND result_ref IS NULL)
        OR (purpose <> 'MEMBER_CLOSE' AND account_result IS DISTINCT FROM 'WAITING' AND result_ref IS NOT NULL
            AND (purpose <> 'ACCOUNT' OR account_result IS NOT NULL)
            AND (purpose <> 'PASS' OR pass_result IS NOT NULL))
    ),
    ADD CONSTRAINT fk_transfer_request_migration_member FOREIGN KEY (member_id, origin_id)
        REFERENCES migration_member (member_id, origin_id) ON DELETE RESTRICT,
    ADD CONSTRAINT fk_transfer_request_item_origin FOREIGN KEY (item_id, origin_id)
        REFERENCES item_origin (item_id, origin_id) ON DELETE RESTRICT,
    ADD CONSTRAINT uq_tr_member_ref UNIQUE (request_id, member_id),
    ADD CONSTRAINT uq_tr_origin_ref UNIQUE (request_id, origin_id),
    ADD CONSTRAINT fk_transfer_request_transfer_request_previous FOREIGN KEY (previous_id, origin_id)
        REFERENCES transfer_request (request_id, origin_id) ON DELETE RESTRICT,
    ADD CONSTRAINT fk_transfer_request_transfer_request_account_request FOREIGN KEY (account_request_id, origin_id)
        REFERENCES transfer_request (request_id, origin_id) ON DELETE RESTRICT,
    ADD CONSTRAINT ck_transfer_request_purpose CHECK (purpose IN (
        'ACCOUNT', 'MEMBER_CLOSE', 'PASS', 'RENTAL', 'WALLET', 'CORRECTION', 'PAYMENT')),
    ADD CONSTRAINT ck_transfer_request_status CHECK (status IN (
        'WAITING', 'PROCESSING', 'UNKNOWN', 'HELD', 'RETRY', 'STORED', 'REJECTED', 'ENDED'
    )),
    ADD CONSTRAINT ck_transfer_request_account_result CHECK (account_result IN ('CREATED', 'LINKED', 'WAITING')),
    ADD CONSTRAINT ck_transfer_request_pass_result CHECK (pass_result IN ('ISSUED', 'WAITING', 'EXPIRED')),
    ADD CONSTRAINT ck_transfer_request_original_expiry CHECK (
        original_expires_at IS NULL
        OR (purpose = 'PASS' AND pass_result = 'EXPIRED' AND isfinite(original_expires_at))
    );
CREATE UNIQUE INDEX uq_tr_account ON transfer_request (member_id)
    WHERE purpose = 'ACCOUNT';
CREATE UNIQUE INDEX uq_tr_origin ON transfer_request (origin_id)
    WHERE purpose = 'ACCOUNT' AND status NOT IN ('STORED', 'REJECTED', 'ENDED');
-- 같은 원천 회원의 종료 요청은 진행 중이거나 종료된 한 건만 둔다. 재전송은 같은 요청 번호로 한다.
CREATE UNIQUE INDEX uq_tr_close ON transfer_request (origin_id)
    WHERE purpose = 'MEMBER_CLOSE' AND status NOT IN ('REJECTED', 'ENDED');
CREATE INDEX ix_tr_batch ON transfer_request (batch_key) WHERE batch_key IS NOT NULL;
CREATE UNIQUE INDEX uq_tr_open ON transfer_request (item_id)
    WHERE purpose IN ('PASS', 'RENTAL', 'WALLET') AND status NOT IN ('REJECTED', 'ENDED');
CREATE INDEX ix_tr_origin_all ON transfer_request (origin_id);
CREATE INDEX ix_tr_member ON transfer_request (member_id, purpose);
-- 같은 지역·회원번호로 전송 대상을 정할 때 모든 원천을 ix_origin_user로 찾는다.
-- 전송 직전 지역·회원 단위 트랜잭션 잠금 후 아래 대상과 최초 후보를 다시 대조한다(ERD 3.18).
CREATE INDEX ix_tr_pass_pending ON transfer_request (origin_id, status)
    WHERE purpose = 'PASS' AND status IN ('WAITING','PROCESSING','UNKNOWN','HELD','RETRY');

-- 대조가 끝난 회원의 임시 자료를 파기해도 원본과 요청의 최소 기록은 남는다.
ALTER TABLE temporary_record
    ADD CONSTRAINT uq_tmp_line UNIQUE (file_id, line_no),
    ADD CONSTRAINT uq_tmp_request UNIQUE (request_id),
    ADD CONSTRAINT ck_tmp_minutes CHECK (minutes_per_use > 0),
    ADD CONSTRAINT ck_tmp_ref CHECK (
        line_no > 0 AND (request_id IS NULL OR member_id IS NOT NULL)
    ),
    ADD CONSTRAINT fk_temporary_record_migration_file FOREIGN KEY (file_id)
        REFERENCES migration_file (file_id) ON DELETE RESTRICT,
    ADD CONSTRAINT fk_temporary_record_migration_member FOREIGN KEY (member_id)
        REFERENCES migration_member (member_id) ON DELETE RESTRICT,
    ADD CONSTRAINT fk_temporary_record_migration_item FOREIGN KEY (import_item_id, file_id, line_no)
        REFERENCES migration_item (import_item_id, file_id, line_no) ON DELETE RESTRICT,
    ADD CONSTRAINT fk_temporary_record_transfer_request FOREIGN KEY (request_id, member_id)
        REFERENCES transfer_request (request_id, member_id) ON DELETE RESTRICT;
CREATE INDEX ix_tmp_expiry ON temporary_record (expires_at);
CREATE INDEX ix_tmp_member ON temporary_record (member_id);

-- 3.20~3.23  탈퇴 통지, 이용권 거절 및 지갑 정정
-- 통지는 계정 응답보다 먼저 도착할 수 있다. 거절에 연결하는 통지만 회원과 탈퇴 신청 번호를 대조한다.
ALTER TABLE withdrawal_notice
    ADD CONSTRAINT uq_notice_kind UNIQUE (user_id, withdrawal_id, kind),
    ADD CONSTRAINT uq_notice_ref UNIQUE (notice_id, user_id, withdrawal_id),
    ADD CONSTRAINT ck_withdrawal_notice_kind CHECK (kind IN ('CANCELED', 'CONFIRMED'));
CREATE INDEX ix_notice_final ON withdrawal_notice (user_id)
    WHERE kind = 'CONFIRMED';

ALTER TABLE pass_rejection
    ADD CONSTRAINT uq_pass_attempt UNIQUE (request_id, attempt_no),
    ADD CONSTRAINT ck_pass_attempt CHECK (attempt_no > 0),
    ADD CONSTRAINT ck_pass_retry CHECK (
        (retried_at IS NULL AND retry_result IS NULL)
        OR (notice_id IS NOT NULL AND retried_at >= rejected_at AND retried_at IS NOT NULL)
    ),
    ADD CONSTRAINT fk_pass_rejection_transfer_request FOREIGN KEY (request_id)
        REFERENCES transfer_request (request_id) ON DELETE RESTRICT,
    ADD CONSTRAINT fk_pass_rejection_withdrawal_notice FOREIGN KEY (notice_id, user_id, withdrawal_id)
        REFERENCES withdrawal_notice (notice_id, user_id, withdrawal_id) ON DELETE RESTRICT;
CREATE INDEX ix_pass_cancel ON pass_rejection (user_id, withdrawal_id)
    WHERE retried_at IS NULL;

-- 요청과 지갑의 항목 번호를 함께 대조한다. 요청 목적과 최초 저장 결과는 지갑을 잠근 뒤 확인한다.
ALTER TABLE wallet_progress
    ADD CONSTRAINT uq_wallet_first UNIQUE (first_request_id),
    ADD CONSTRAINT ck_wallet_versions CHECK (
        verified_version >= accepted_version
        AND accepted_version >= applied_version
        AND applied_version >= 0
    ),
    ADD CONSTRAINT fk_wallet_progress_item_origin FOREIGN KEY (item_id)
        REFERENCES item_origin (item_id) ON DELETE RESTRICT,
    ADD CONSTRAINT fk_wallet_progress_transfer_request FOREIGN KEY (first_request_id, item_id)
        REFERENCES transfer_request (request_id, item_id) ON DELETE RESTRICT;

ALTER TABLE wallet_correction
    ADD CONSTRAINT uq_correction_rev UNIQUE (item_id, revision),
    ADD CONSTRAINT uq_correction_ver UNIQUE (item_id, source_version),
    ADD CONSTRAINT ck_correction_rev CHECK (revision > 0),
    ADD CONSTRAINT ck_correction_result CHECK (
        (correction_id IS NULL OR correction_id ~ '[^[:space:]]')
        AND (applied_at IS NULL OR correction_id IS NOT NULL)
        AND (compared_at IS NULL OR (applied_at IS NOT NULL AND compared_at >= applied_at))
    ),
    ADD CONSTRAINT fk_wallet_correction_transfer_request FOREIGN KEY (request_id, item_id)
        REFERENCES transfer_request (request_id, item_id) ON DELETE RESTRICT,
    ADD CONSTRAINT fk_wallet_correction_wallet_progress FOREIGN KEY (item_id)
        REFERENCES wallet_progress (item_id) ON DELETE RESTRICT;

-- 3.24~3.28  종료 인계, 복구 및 알림
-- 인계 번호와 복구·예외의 업무 대상은 원래 업무를 지운 뒤에도 확인할 수 있도록 논리 참조로 둔다.
ALTER TABLE closure_review
    ADD CONSTRAINT uq_review_request UNIQUE (target, purpose, request_ref),
    ADD CONSTRAINT ck_review_proof CHECK (
        migration_ref ~ '[^[:space:]]' AND request_ref ~ '[^[:space:]]'
        AND (target <> 'ACCOUNT' OR status IN ('UNKNOWN','HANDOFF'))
        AND (target <> 'ACCOUNT' OR status <> 'HANDOFF' OR (
            unknown_reason IN ('NO_RESPONSE','HELD','REF_MISMATCH')
            AND handoff_ref IS NOT NULL AND accepted_at IS NOT NULL
            AND lookup_verified_at IS NOT NULL AND lookup_verified_at >= accepted_at
        ))
        AND (status <> 'HANDOFF' OR unknown_reason ~ '[^[:space:]]')
        AND (handoff_ref IS NULL OR handoff_ref ~ '[^[:space:]]')
        AND (rejection_reason IS NULL OR rejection_reason ~ '[^[:space:]]')
        AND (withdrawal_ref IS NULL OR withdrawal_ref ~ '[^[:space:]]')
    ),
    ADD CONSTRAINT ck_review_target CHECK (
        (target = 'ACCOUNT' AND purpose = 'ACCOUNT')
        OR (target = 'BILLING' AND purpose = 'PASS')
        OR (target = 'RENTAL' AND purpose = 'RENTAL')
        OR (target = 'MILEAGE' AND purpose IN ('WALLET','CORRECTION'))
    ),
    -- 원본에 연결된 번호는 조회한 번호를 덮어쓰지 않는다. 보류는 인계해도 근거를 잃지 않는다.
    ADD CONSTRAINT ck_review_first_request CHECK (
        first_request_ref IS NULL OR (
            target <> 'ACCOUNT' AND first_request_ref ~ '[^[:space:]]'
            AND first_request_ref <> request_ref
            AND status IN ('STORED','HELD','REJECTED','PROCESSING','HANDOFF')
        )
    ),
    ADD CONSTRAINT ck_review_bill_hold CHECK (
        (billing_hold_reason IS NULL OR (
            target = 'BILLING' AND status IN ('HELD','HANDOFF')
            AND billing_hold_reason IN ('INVALID_TERMS','OWNED_BY_OTHER','UNSUPPORTED_CONDITION')
        ))
        AND num_nonnulls(withdrawal_ref,billing_hold_reason) <= 1
        AND (status <> 'HELD' OR (target = 'MILEAGE' AND purpose = 'CORRECTION')
             OR (target = 'BILLING' AND num_nonnulls(withdrawal_ref,billing_hold_reason) = 1))
        AND (status <> 'PROCESSING' OR target = 'MILEAGE')
    ),
    ADD CONSTRAINT ck_review_rejection CHECK (
        (status = 'REJECTED') = (rejection_reason IS NOT NULL)
        AND (status <> 'REJECTED' OR
             (target = 'BILLING' AND rejection_reason = 'WITHDRAWAL_CONFIRMED')
             OR (target = 'RENTAL' AND rejection_reason = 'WITHDRAWN')
             OR (target = 'MILEAGE' AND purpose = 'WALLET'
                 AND rejection_reason IN ('WITHDRAWN','ORIGIN_CONFLICT'))
             OR (target = 'MILEAGE' AND purpose = 'CORRECTION'
                 AND rejection_reason IN ('WITHDRAWN','STALE_VERSION','VERSION_CONFLICT')))
        AND (withdrawal_ref IS NULL OR (target = 'BILLING' AND status IN ('HELD','HANDOFF')))
    ),
    ADD CONSTRAINT ck_review_handoff CHECK (
        (status <> 'HANDOFF' OR (unknown_reason IS NOT NULL AND checked_at IS NOT NULL))
        AND (finished_at IS NULL OR (checked_at IS NOT NULL AND finished_at >= checked_at AND (
            status IN ('STORED','REJECTED')
            OR (status = 'HANDOFF' AND nullif(btrim(handoff_ref), '') IS NOT NULL
                AND accepted_at IS NOT NULL AND lookup_verified_at IS NOT NULL
                AND lookup_verified_at >= accepted_at AND finished_at >= lookup_verified_at)
        )))
    ),
    ADD CONSTRAINT ck_closure_review_target CHECK (target IN (
        'ACCOUNT', 'BILLING', 'RENTAL', 'MILEAGE'
    )),
    ADD CONSTRAINT ck_closure_review_purpose CHECK (purpose IN (
        'ACCOUNT', 'PASS', 'RENTAL', 'WALLET', 'CORRECTION'
    )),
    ADD CONSTRAINT ck_closure_review_status CHECK (status IN (
        'UNKNOWN', 'STORED', 'REJECTED', 'HELD', 'PROCESSING', 'ABSENT', 'HANDOFF'
    ));
CREATE INDEX ix_review_open ON closure_review (target, purpose, request_ref)
    WHERE finished_at IS NULL;

ALTER TABLE recovery_task
    ADD CONSTRAINT uq_recovery_target UNIQUE (target_kind, target_ref, step_code),
    ADD CONSTRAINT ck_recovery_counts CHECK (attempts >= 0 AND timeout_count >= 0 AND claim_no >= 0),
    ADD CONSTRAINT ck_recovery_wait CHECK ((status = 'WAITING') = (next_attempt_at IS NOT NULL)),
    ADD CONSTRAINT ck_recovery_hold_reason CHECK (status <> 'PAUSED' OR (reason_code IS NOT NULL AND reason_code IN (
        'ITG_ACCOUNT_DEFERRED', 'ITG_ACCOUNT_REPLY_MISSING', 'ITG_ASSET_MAPPING_INCOMPLETE',
        'ITG_ASSET_PAUSED', 'ITG_ASSET_REPLY_MISSING', 'ITG_ASSET_RESULT_CONFLICT',
        'ITG_ASSET_STALLED', 'ITG_ASSET_UNRESOLVED', 'ITG_BUNDLE_INCOMPLETE',
        'ITG_BUNDLE_MISMATCH', 'ITG_CLOSE_CHECK_FAILED', 'ITG_CLOSURE_PENDING',
        'ITG_COLLECTION_BLOCKED', 'ITG_COMPARISON_PENDING', 'ITG_CONVERSION_BLOCKED',
        'ITG_COUNT_MISMATCH', 'ITG_DEVICE_KEY_CONFLICT', 'ITG_DEVICE_KEY_REVOKED',
        'ITG_PASS_REQUIRED', 'ITG_PHONE_INVALID', 'ITG_NAME_MISMATCH',
        'ITG_BIRTH_DATE_INVALID', 'ITG_BIRTH_DATE_MISMATCH', 'ITG_IDENTITY_INCOMPLETE', 'ITG_MEMBER_CLOSE_REJECTED', 'ITG_FIRST_LOGIN_MISMATCH',
        'ITG_ESTIMATE_UNAVAILABLE', 'ITG_FILE_READ_FAILED',
        'ITG_HANDOVER_PENDING', 'ITG_INPUT_BLOCKED', 'ITG_INVALID_CSV',
        'ITG_JOB_CONTENT_CONFLICT', 'ITG_JOB_REGION_MISMATCH', 'ITG_MANIFEST_MISSING',
        'ITG_MEMBER_CONFLICT', 'ITG_MIGRATION_CONFLICT', 'ITG_MIGRATION_INCOMPLETE',
        'ITG_PASS_WITHDRAWAL_PENDING', 'ITG_PRECHECK_INCOMPLETE', 'ITG_RECOVERY_STOPPED',
        'ITG_RENTAL_COPY_PENDING', 'ITG_RENTAL_MAPPING_UNKNOWN', 'ITG_REQUEST_UNRECOVERABLE',
        'ITG_RESULT_MISMATCH', 'ITG_RETRY_EXHAUSTED', 'ITG_SCHEMA_INVALID',
        'ITG_SOURCE_INVALID', 'ITG_SOURCE_VERSION_CONFLICT', 'ITG_STAGING_INTERRUPTED',
        'ITG_STATE_GAP', 'ITG_STATE_UNAVAILABLE', 'ITG_STATION_ROW_FAILED',
        'ITG_SUBMISSION_REPLAY', 'ITG_TERMS_UNSUPPORTED', 'ITG_TRADE_OPEN',
        'ITG_TRANSFER_BLOCKED', 'ITG_TRANSFER_CONFLICT', 'ITG_TRANSFER_RESULT_INVALID',
        'ITG_TRANSFER_TIMEOUT', 'ITG_UNSAFE_INPUT', 'ITG_VALIDATION_WRITE_UNKNOWN',
        'ITG_WALLET_HELD'
    ))),
    ADD CONSTRAINT ck_recovery_lease CHECK ((status = 'RUNNING') = (lease_until IS NOT NULL) AND (status <> 'RUNNING' OR claim_no > 0)),
    ADD CONSTRAINT ck_recovery_task_target_kind CHECK (target_kind IN (
        'NOTICE', 'SUBMISSION', 'STAGE', 'MIGRATION', 'MEMBER', 'REQUEST', 'TENANT', 'POLICY'
    )),
    ADD CONSTRAINT ck_recovery_task_status CHECK (status IN (
        'WAITING', 'RUNNING', 'PAUSED', 'CLOSED'
    ));
CREATE INDEX ix_recovery_due ON recovery_task (next_attempt_at, task_id)
    WHERE status = 'WAITING';
CREATE INDEX ix_recovery_lease ON recovery_task (lease_until)
    WHERE status = 'RUNNING';

ALTER TABLE exception_case
    ADD CONSTRAINT fk_exception_case_migration_file FOREIGN KEY (file_id, file_kind)
        REFERENCES migration_file (file_id, kind) ON DELETE RESTRICT,
    ADD CONSTRAINT ck_exception_file_reference CHECK (
        (file_id IS NULL OR (file_kind IS NOT NULL AND nullif(btrim(file_id), '') IS NOT NULL))
        AND (line_no IS NULL OR (line_no > 0 AND file_kind IS NOT NULL))
        AND (line_no IS NULL
             OR file_kind NOT IN ('MEMBER','ACCOUNT','PASS','RENTAL','WALLET','PAYMENT','DROPPED') OR file_id IS NOT NULL)
    ),
    ADD CONSTRAINT ck_exception_file CHECK (file_kind IN (
        'MEMBER','ACCOUNT','PASS','RENTAL','WALLET','DROPPED','STATION','BIKE','BEACON','MAPPING','PUBLIC', 'PAYMENT')),
    ADD CONSTRAINT ck_exception_action CHECK (
        action_status IN ('NEEDED','RECEIVED','CHECKING','RESOLVED','CLOSED')
        AND ((action_status IN ('RESOLVED','CLOSED')) = (resolved_at IS NOT NULL))
        AND ((action_status = 'NEEDED') = (required_evidence IS NOT NULL))
        AND (required_evidence IS NULL OR required_evidence IN ('SOURCE_VERSION','SERVICE_RECORD','BALANCE_CHANGE'))
        AND (required_evidence IS DISTINCT FROM 'BALANCE_CHANGE' OR error_class = 'ITG_WALLET_HELD')
        AND (resolved_at IS NULL OR resolved_at >= opened_at)
    ),
    ADD CONSTRAINT ck_exception_notice CHECK (
        target_kind <> 'NOTICE'
        OR (bundle_ref IS NOT NULL
            AND input_hash IS NOT NULL
            AND last_notice_at IS NOT NULL)
    ),
    ADD CONSTRAINT ck_exception_case_target_kind CHECK (target_kind IN (
        'NOTICE', 'SUBMISSION', 'ROW', 'CONVERSION', 'MIGRATION', 'MEMBER', 'ITEM', 'REQUEST'
    ));
CREATE UNIQUE INDEX uq_exception_open
    ON exception_case (target_kind, target_ref, stage_code, occurrence_key)
    WHERE resolved_at IS NULL;
CREATE INDEX ix_exception_work ON exception_case (target_kind, opened_at DESC)
    WHERE resolved_at IS NULL;

ALTER TABLE recovery_history
    ADD CONSTRAINT uq_history_action UNIQUE (action_ref),
    ADD CONSTRAINT ck_history_source CHECK (task_id IS NOT NULL OR exception_id IS NOT NULL),
    ADD CONSTRAINT ck_history_master CHECK (
        (actor_id IS NULL AND reason_code IS NULL)
        OR (actor_id IS NOT NULL AND exception_id IS NOT NULL
            AND result_code = 'RECEIVED' AND evidence_type IS NOT NULL AND reason_code IS NOT NULL
            AND evidence_ref IS NOT NULL AND char_length(evidence_ref) BETWEEN 1 AND 40
            AND btrim(evidence_ref) <> ''
            AND (reason_code, evidence_type) IN (
                ('SOURCE_CORRECTED','SOURCE_VERSION'),
                ('CONFLICT_RESOLVED','SERVICE_RECORD'),
                ('FUNDS_RELEASED','BALANCE_CHANGE')
            ))
    ),
    ADD CONSTRAINT ck_history_evidence CHECK (
        evidence_type IN ('SOURCE_VERSION','SERVICE_RECORD','BALANCE_CHANGE')
        AND (evidence_type IS NULL OR evidence_ref IS NOT NULL)
        AND (exception_id IS NULL OR result_code IN ('RECEIVED','CHECKING','HELD','RESOLVED','ENDED'))
    ),
    ADD CONSTRAINT fk_recovery_history_recovery_task FOREIGN KEY (task_id)
        REFERENCES recovery_task (task_id) ON DELETE RESTRICT,
    ADD CONSTRAINT fk_recovery_history_exception_case FOREIGN KEY (exception_id)
        REFERENCES exception_case (exception_id) ON DELETE RESTRICT;
CREATE UNIQUE INDEX uq_history_evidence ON recovery_history (exception_id, evidence_type, evidence_ref)
    WHERE actor_id IS NOT NULL;
CREATE INDEX ix_history_exception ON recovery_history (exception_id, occurred_at);
CREATE INDEX ix_history_task ON recovery_history (task_id, occurred_at);

ALTER TABLE alert_request
    ADD CONSTRAINT ck_alert_correction CHECK (
        ((kind = 'CORRECTION') = (exception_id IS NOT NULL))
        AND (exception_id IS NULL OR work_ref = exception_id)
        AND valid_until = requested_at + INTERVAL '24 hours'
    ),
    ADD CONSTRAINT fk_alert_request_exception_case FOREIGN KEY (exception_id)
        REFERENCES exception_case (exception_id) ON DELETE RESTRICT,
    ADD CONSTRAINT ck_alert_request_kind CHECK (kind IN (
        'STALLED', 'EXHAUSTED', 'UNRESOLVED', 'CORRECTION'
    ));
CREATE UNIQUE INDEX uq_alert_fix ON alert_request (exception_id)
    WHERE kind = 'CORRECTION';
CREATE UNIQUE INDEX uq_alert_unknown ON alert_request (work_ref, step_code)
    WHERE kind = 'UNRESOLVED';
CREATE UNIQUE INDEX uq_alert_failure ON alert_request (kind, work_ref, step_code, error_class)
    WHERE kind IN ('STALLED', 'EXHAUSTED');

-- 원천 자료의 소속 코드는 연동 설정이 교체된 뒤에도 같은 형식을 유지한다.
-- asset_submission은 설정에 대한 복합 외래키가 형식도 함께 보장한다.
ALTER TABLE asset_identity ADD CONSTRAINT ck_asset_identity_bike_no
    CHECK (asset_kind <> 'BIKE' OR moduta_asset_id ~ '^[0-9]{3}-[0-9]{6}$');
ALTER TABLE asset_identity ADD CONSTRAINT ck_asset_identity_source
    CHECK (source_system_id COLLATE "C" ~ '^[A-Z0-9_]{1,40}$');
ALTER TABLE migration ADD CONSTRAINT ck_migration_org
    CHECK (legacy_org_id COLLATE "C" ~ '^[A-Z0-9_]{1,40}$');
ALTER TABLE member_origin ADD CONSTRAINT ck_origin_source
    CHECK (source_system_id COLLATE "C" ~ '^[A-Z0-9_]{1,40}$');
ALTER TABLE item_origin
    ADD CONSTRAINT ck_item_source CHECK (source_system_id COLLATE "C" ~ '^[A-Z0-9_]{1,40}$'),
    ADD CONSTRAINT ck_item_org CHECK (legacy_org_id COLLATE "C" ~ '^[A-Z0-9_]{1,40}$');
ALTER TABLE closure_review ADD CONSTRAINT ck_review_org
    CHECK (legacy_org_id COLLATE "C" ~ '^[A-Z0-9_]{1,40}$');

-- 3.29~3.30  범위와 버전이 다른 번호를 섞지 않는다. 집합 대조는 F-ITG-11이 수행한다.
ALTER TABLE guidance_list
    ADD CONSTRAINT uq_guidance_version UNIQUE (legacy_org_id, migration_ref, list_version),
    ADD CONSTRAINT uq_guidance_key UNIQUE (request_key),
    ADD CONSTRAINT ck_guidance_scope CHECK (
        legacy_org_id COLLATE "C" ~ '^[A-Z0-9_]{1,40}$'
        AND migration_ref ~ '[^[:space:]]' AND request_key ~ '[^[:space:]]'
    ),
    ADD CONSTRAINT ck_guidance_numbers CHECK (
        end_applied_no BETWEEN 1 AND 9007199254740991
        AND list_version BETWEEN 1 AND 9007199254740991 AND total_count >= 0
    ),
    ADD CONSTRAINT ck_guidance_expiry CHECK (
        expires_at > created_at
        AND (verified_at IS NULL OR (verified_at >= created_at AND verified_at < expires_at))
    );
CREATE INDEX ix_guidance_expiry ON guidance_list (expires_at);

ALTER TABLE guidance_member
    ADD CONSTRAINT ck_guidance_request CHECK (account_request_id ~ '[^[:space:]]'),
    ADD CONSTRAINT fk_guidance_member_guidance_list FOREIGN KEY (legacy_org_id, migration_ref, list_version)
        REFERENCES guidance_list (legacy_org_id, migration_ref, list_version) ON DELETE RESTRICT;

-- 3.31  D-ITG-46. 최신 차수는 지역 PK의 최댓값이다. 새 차수가 보류 중이면 이전 접수를 쓰지 않는다.
ALTER TABLE policy_delivery
    ADD CONSTRAINT uq_policy_source UNIQUE (ready_applied_no, manifest_ref),
    ADD CONSTRAINT uq_policy_request UNIQUE (request_key),
    ADD CONSTRAINT fk_policy_delivery_policy_delivery FOREIGN KEY (conflict_revision)
        REFERENCES policy_delivery (source_revision) ON DELETE RESTRICT,
    ADD CONSTRAINT uq_policy_conflict UNIQUE (conflict_revision, manifest_hash),
    ADD CONSTRAINT ck_policy_conflict CHECK (
        conflict_revision IS NULL OR (source_revision > conflict_revision AND status = 'BLOCKED'
            AND manifest_hash IS NOT NULL AND request_key IS NULL)
    ),
    ADD CONSTRAINT ck_policy_scope CHECK (
        source_revision BETWEEN 1 AND 9007199254740991
        AND ready_applied_no BETWEEN 1 AND 9007199254740991
        AND scope_ref ~ '[^[:space:]]' AND manifest_ref ~ '[^[:space:]]'
    ),
    ADD CONSTRAINT ck_policy_status CHECK (
        status IN ('COLLECTING','READY','RETRY','RECEIVED','BLOCKED')
        AND ((status = 'RECEIVED') = (received_at IS NOT NULL))
    ),
    ADD CONSTRAINT ck_policy_source CHECK (
        (manifest_hash IS NULL OR manifest_hash COLLATE "C" ~ '^[0-9a-fA-F]{64}$')
        AND (source_count IS NULL OR source_count > 0)
    ),
    ADD CONSTRAINT ck_policy_request CHECK (
        (status IN ('COLLECTING','BLOCKED') AND num_nonnulls(request_key,request_ref,request_hash) = 0)
        OR (status <> 'COLLECTING' AND manifest_hash IS NOT NULL AND source_count IS NOT NULL
            AND num_nonnulls(request_key,request_ref,request_hash) = 3
            AND request_key ~ '[^[:space:]]' AND request_ref ~ '[^[:space:]]'
            AND request_hash COLLATE "C" ~ '^[0-9a-fA-F]{64}$')
    );

-- 최초 통지에서 확보한 참조로 수집한다. 확인값이 달라지면 기존 증빙을 덮지 않고 상위 차수를 차단한다.
CREATE FUNCTION guard_policy_source() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, r001_integration, pg_temp AS $policy$
BEGIN
    IF TG_OP = 'UPDATE' AND (
        (OLD.source_revision, OLD.ready_applied_no, OLD.scope_ref, OLD.manifest_ref, OLD.conflict_revision)
            IS DISTINCT FROM
        (NEW.source_revision, NEW.ready_applied_no, NEW.scope_ref, NEW.manifest_ref, NEW.conflict_revision)
        OR (OLD.status = 'RECEIVED' AND (OLD.status, OLD.received_at) IS DISTINCT FROM (NEW.status, NEW.received_at))
        OR (OLD.manifest_hash IS NOT NULL AND OLD.manifest_hash IS DISTINCT FROM NEW.manifest_hash)
        OR (OLD.request_key IS NOT NULL AND (OLD.request_key, OLD.request_ref, OLD.request_hash)
            IS DISTINCT FROM (NEW.request_key, NEW.request_ref, NEW.request_hash))
    ) THEN
        RAISE EXCEPTION '정정은 새 원본 차수로 처리해야 합니다.' USING ERRCODE = '23514';
    END IF;
    IF NEW.conflict_revision IS NOT NULL AND NOT EXISTS (
        SELECT 1 FROM policy_delivery p
        WHERE p.source_revision = NEW.conflict_revision AND p.ready_applied_no = NEW.ready_applied_no
          AND p.manifest_hash <> NEW.manifest_hash
    ) THEN
        RAISE EXCEPTION '충돌한 기존 차수와 확인값을 대조해 주세요.' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$policy$;
CREATE TRIGGER trg_policy_source BEFORE INSERT OR UPDATE ON policy_delivery
    FOR EACH ROW EXECUTE FUNCTION guard_policy_source();

-- 3.32  D-ITG-48. F-ITG-11이 종료 범위와 대상 번호 전체를 확인하고 다섯 행을 한 트랜잭션에 저장한다.
ALTER TABLE pending_list
    ADD CONSTRAINT ck_pending_scope CHECK (
        end_applied_no BETWEEN 1 AND 9007199254740991
        AND legacy_org_id COLLATE "C" ~ '^[A-Z0-9_]{1,40}$' AND migration_ref ~ '[^[:space:]]'
        AND operation IN ('BILLING_SUCCESSION','RENTAL_HISTORY','PAYMENT_HISTORY','MILEAGE_MIGRATION','MILEAGE_ADJUSTMENT')
    ),
    ADD CONSTRAINT ck_pending_version CHECK (list_version BETWEEN 1 AND 9007199254740991),
    ADD CONSTRAINT ck_pending_count CHECK (total_count >= 0 AND total_count = jsonb_array_length(request_ids));

CREATE FUNCTION guard_pending_list() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog AS $pending$
DECLARE
    sorted_ids jsonb;
    expected_version bigint := 1;
BEGIN
    IF jsonb_typeof(NEW.request_ids) IS DISTINCT FROM 'array' OR EXISTS (
        SELECT 1 FROM jsonb_array_elements(NEW.request_ids) AS ids(v)
        WHERE jsonb_typeof(v) <> 'string' OR char_length(v #>> '{}') NOT BETWEEN 1 AND 40
           OR (v #>> '{}') ~ '[[:space:]]'
    ) THEN
        RAISE EXCEPTION '유효한 요청 번호의 배열이 필요합니다.' USING ERRCODE = '23514';
    END IF;
    SELECT coalesce(jsonb_agg(id ORDER BY id), '[]'::jsonb) INTO sorted_ids
        FROM (SELECT DISTINCT value COLLATE "C" AS id FROM jsonb_array_elements_text(NEW.request_ids)) AS ids;
    IF jsonb_array_length(sorted_ids) <> jsonb_array_length(NEW.request_ids) THEN
        RAISE EXCEPTION '같은 목록에 중복 요청 번호가 있습니다.' USING ERRCODE = '23514';
    END IF;
    NEW.request_ids := sorted_ids;
    IF TG_OP = 'UPDATE' THEN
        IF (NEW.end_applied_no, NEW.legacy_org_id, NEW.migration_ref, NEW.operation) IS DISTINCT FROM
           (OLD.end_applied_no, OLD.legacy_org_id, OLD.migration_ref, OLD.operation) THEN
            RAISE EXCEPTION '목록의 대상 범위를 변경할 수 없습니다.' USING ERRCODE = '23514';
        END IF;
        expected_version := OLD.list_version + CASE WHEN OLD.request_ids = sorted_ids THEN 0 ELSE 1 END;
    END IF;
    IF NEW.list_version IS DISTINCT FROM expected_version THEN
        RAISE EXCEPTION '최초 버전은 1이며 번호 집합이 변경될 때만 1 증가합니다.' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$pending$;
CREATE TRIGGER trg_pending_list BEFORE INSERT OR UPDATE ON pending_list
    FOR EACH ROW EXECUTE FUNCTION guard_pending_list();

CREATE FUNCTION check_pending_scope() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, r001_integration, pg_temp AS $scope$
DECLARE
    scope_row pending_list%ROWTYPE;
    n integer;
BEGIN
    IF TG_OP = 'INSERT' THEN scope_row := NEW; ELSE scope_row := OLD; END IF;
    SELECT count(*) INTO n FROM pending_list AS p
        WHERE p.end_applied_no = scope_row.end_applied_no AND p.legacy_org_id = scope_row.legacy_org_id
          AND p.migration_ref = scope_row.migration_ref;
    IF n NOT IN (0, 5) THEN
        RAISE EXCEPTION '기관과 이관별로 다섯 업무를 모두 기록하거나 함께 파기해야 합니다.' USING ERRCODE = '23514';
    END IF;
    RETURN NULL;
END;
$scope$;
CREATE CONSTRAINT TRIGGER trg_pending_scope AFTER INSERT OR DELETE ON pending_list
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION check_pending_scope();

-- 마감 명단과 종료 확정본은 승인된 전환 기관의 것만 검증한다. 자료 단계는 서로 바꾸지 않는다.
CREATE FUNCTION guard_final_scope() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, r001_integration, pg_temp AS $final$
DECLARE
    cfg tenant_state%ROWTYPE;
BEGIN
    IF TG_OP = 'UPDATE' AND NEW.phase IS DISTINCT FROM OLD.phase THEN
        RAISE EXCEPTION '준비본·마감 명단·종료 확정본은 별도 이관 번호로 접수하세요.' USING ERRCODE = '23514';
    END IF;
    IF TG_OP = 'UPDATE' AND OLD.phase = 'FINAL' AND OLD.status = 'VERIFIED'
       AND NEW.previous_id IS DISTINCT FROM OLD.previous_id THEN
        RAISE EXCEPTION '검증한 확정본의 이전 판은 변경할 수 없습니다.' USING ERRCODE = '23514';
    END IF;
    IF NEW.phase IN ('ROSTER','FINAL') AND NEW.status IN ('CONVERTING','VERIFIED') THEN
        IF NEW.phase = 'FINAL' AND NOT EXISTS (SELECT 1 FROM migration prior
            WHERE prior.migration_id = NEW.previous_id AND prior.legacy_org_id = NEW.legacy_org_id
              AND prior.phase IN ('ROSTER','FINAL') AND prior.status = 'VERIFIED') THEN
            RAISE EXCEPTION '최초 확정본은 검증된 마감 명단, 정정본은 직전 확정본을 참조해야 합니다.' USING ERRCODE = '23514';
        END IF;
        SELECT * INTO cfg FROM tenant_state WHERE singleton_id = 1 FOR SHARE;
        IF NOT FOUND OR cfg.migration_scope <> 'REQUIRED'
           OR NOT (cfg.scope_org_ids ? NEW.legacy_org_id) THEN
            RAISE EXCEPTION '마감 명단과 확정본을 검증하려면 승인된 전환 기관이어야 합니다.' USING ERRCODE = '23514';
        END IF;
    END IF;
    RETURN NEW;
END;
$final$;
CREATE TRIGGER trg_final_scope BEFORE INSERT OR UPDATE OF phase, status, legacy_org_id, previous_id ON migration
    FOR EACH ROW EXECUTE FUNCTION guard_final_scope();

-- 마감 명단과 확정본의 회원 행은 모두 이관 대상이다. 입력이 잘못된 행은 파일·행 번호로 보류하고 회원 기록에 넣지 않는다.
CREATE FUNCTION member_deadline(origin_key text, opened timestamptz) RETURNS timestamptz
LANGUAGE sql STABLE SET search_path = pg_catalog, r001_integration, pg_temp AS $deadline$
 SELECT opened + make_interval(years => coalesce(max(m.retention_years),3)::int)
 FROM migration_member m JOIN migration b USING(migration_id)
 WHERE m.origin_id=origin_key AND b.phase='FINAL' AND b.is_current AND b.status='VERIFIED' AND b.revoked_at IS NULL;
$deadline$;

CREATE FUNCTION refresh_retention() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, r001_integration, pg_temp AS $retention$
DECLARE opened timestamptz;
BEGIN
 SELECT service_opened_at INTO opened FROM tenant_state WHERE singleton_id=1;
 IF TG_TABLE_NAME='migration' THEN
 UPDATE migration_member m SET retention_years=CASE WHEN EXISTS(
 SELECT FROM migration_item i JOIN item_origin a USING(item_id)
 LEFT JOIN temporary_record r USING(import_item_id)
 WHERE i.member_id=m.member_id AND i.status NOT IN ('ENDED','EXCLUDED') AND
 (a.kind IN ('PAYMENT','WALLET') OR (a.kind='PASS' AND r.normalized_data->>'used'='false'
 AND nullif(r.normalized_data->>'expiresAt','') IS NULL))) THEN 3 ELSE 1 END
 WHERE m.migration_id=NEW.migration_id AND m.retention_years IS NULL;
 END IF;
 UPDATE temporary_record r SET expires_at=CASE
 WHEN f.kind='PASS' AND nullif(r.normalized_data->>'expiresAt','') IS NOT NULL THEN (r.normalized_data->>'expiresAt')::timestamptz
 WHEN f.kind='RENTAL' THEN opened + interval '1 year'
 WHEN f.kind IN ('PAYMENT','WALLET','PASS') THEN opened + interval '3 years'
 ELSE member_deadline(m.origin_id,opened) END
 FROM migration_file f,migration_member m
 WHERE r.file_id=f.file_id AND r.member_id=m.member_id AND m.status NOT IN ('COMPLETED','ENDED')
 AND (r.expires_at IS NULL OR f.kind='MEMBER');
 RETURN NEW;
END;
$retention$;
CREATE TRIGGER set_retention_final AFTER UPDATE OF is_current,status ON migration
 FOR EACH ROW WHEN (NEW.phase='FINAL' AND NEW.is_current AND NEW.status='VERIFIED' AND NEW.revoked_at IS NULL)
 EXECUTE FUNCTION refresh_retention();
CREATE TRIGGER set_retention_open AFTER INSERT OR UPDATE OF service_opened_at ON tenant_state
 FOR EACH ROW WHEN (NEW.service_opened_at IS NOT NULL) EXECUTE FUNCTION refresh_retention();

CREATE FUNCTION guard_member_basis() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, r001_integration, pg_temp AS $basis$
DECLARE
    batch migration%ROWTYPE;
    cfg tenant_state%ROWTYPE;
    owner member_origin%ROWTYPE;
    expires_at timestamptz;
BEGIN
    IF NEW.transfer_refused_at IS NOT NULL
       AND (NEW.status IS DISTINCT FROM 'ENDED' OR NEW.end_reason IS DISTINCT FROM 'WITHDRAWN') THEN
        RAISE EXCEPTION '철회 확인은 전송 중단·파기 후 WITHDRAWN 처리 종료로 기록하세요.' USING ERRCODE = '23514';
    END IF;
    IF TG_OP = 'UPDATE' AND (
       (NEW.migration_id, NEW.origin_id) IS DISTINCT FROM (OLD.migration_id, OLD.origin_id)
       OR (OLD.transfer_refused_at IS NOT NULL AND OLD.transfer_refused_at IS DISTINCT FROM NEW.transfer_refused_at)) THEN
        RAISE EXCEPTION '회원의 판·원천 또는 기록한 철회 시각은 변경할 수 없습니다.' USING ERRCODE = '23514';
    END IF;
    -- D-ITG-51. 만료 전 응답이나 전날의 미확정 결과로는 파기할 수 없다.
    IF NEW.end_reason = 'RETENTION_EXPIRED'
       AND (TG_OP = 'INSERT' OR OLD.end_reason IS DISTINCT FROM 'RETENTION_EXPIRED') THEN
        SELECT member_deadline(NEW.origin_id,service_opened_at) INTO expires_at
            FROM tenant_state WHERE singleton_id = 1 FOR SHARE;
        SELECT * INTO owner FROM member_origin WHERE origin_id = NEW.origin_id FOR SHARE;
        IF NOT FOUND OR expires_at IS NULL OR owner.purge_login_verified IS NOT TRUE
           OR owner.login_checked_at IS NULL OR owner.login_checked_at < expires_at
           OR owner.login_checked_at < statement_timestamp() - interval '1 day'
           OR owner.login_checked_at > statement_timestamp()
           OR (owner.is_first_login_pending IS FALSE AND
               (owner.first_login_completed_at IS NULL OR owner.first_login_completed_at < expires_at)) THEN
            RAISE EXCEPTION '기한이 지난 뒤 기한 내 첫 로그인이 없음을 확인해야 파기할 수 있습니다.' USING ERRCODE = '23514';
        END IF;
    END IF;
    IF TG_OP = 'UPDATE' THEN RETURN NEW; END IF;
    SELECT * INTO batch FROM migration WHERE migration_id = NEW.migration_id FOR SHARE;
    IF NOT FOUND THEN RETURN NEW; END IF; -- 외래 키에서 거절
    SELECT * INTO cfg FROM tenant_state WHERE singleton_id = 1 FOR SHARE;
    IF NOT FOUND OR cfg.migration_scope <> 'REQUIRED'
       OR NOT (cfg.scope_org_ids ? batch.legacy_org_id) THEN
        RAISE EXCEPTION '승인된 전환 기관의 회원만 회원 기록에 넣을 수 있습니다.' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$basis$;
CREATE TRIGGER trg_member_basis BEFORE INSERT OR UPDATE ON migration_member
    FOR EACH ROW EXECUTE FUNCTION guard_member_basis();

-- Account의 CREATED·LINKED를 모두 인정한다. 정상적인 늦은 회신 기록과 새 전송을 구분한다.
-- 계정 등록은 검증된 마감 명단·종료 확정본에서, 개시 후 첫 로그인 전 철회도 MEMBER_CLOSE로 보낸다.
-- 권리 자료와 정정은 ACTIVE·기한 이내 또는 D-ITG-58의 30일(안) 후속 처리 대상만 보낸다. 저장 결과 조회는 별도 경로다.
CREATE FUNCTION guard_transfer_target() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, r001_integration, pg_temp AS $target$
DECLARE
    m migration_member%ROWTYPE;
    opened timestamptz;
    operation_status varchar(24);
    owner member_origin%ROWTYPE;
BEGIN
    IF TG_OP = 'UPDATE' AND (NEW.member_id,NEW.origin_id) IS DISTINCT FROM (OLD.member_id,OLD.origin_id) THEN
        RAISE EXCEPTION '같은 요청의 원천 회원을 바꿀 수 없습니다.' USING ERRCODE = '23514';
    END IF;
    -- 기존 결과의 조회·저장은 등록 재시도가 아니다. 조회만 할 때는 묶음 키만 바꾸고 등록 시도 순번을 유지한다.
    IF TG_OP = 'UPDATE' AND NEW.purpose = 'ACCOUNT' AND OLD.purpose = 'ACCOUNT'
       AND NEW.status = OLD.status AND NEW.attempt_no = OLD.attempt_no
       AND NEW.first_sent_at = OLD.first_sent_at AND NEW.request_id = OLD.request_id
       AND NEW.previous_id IS NOT DISTINCT FROM OLD.previous_id
       AND NEW.batch_key IS DISTINCT FROM OLD.batch_key AND NEW.request_hash = OLD.request_hash THEN
        RETURN NEW;
    END IF;
    IF TG_OP = 'UPDATE' AND NEW.status NOT IN ('WAITING','PROCESSING','RETRY')
       AND (NEW.purpose <> 'ACCOUNT' OR NEW.attempt_no = OLD.attempt_no) THEN
        RETURN NEW;
    END IF;
    SELECT * INTO m FROM migration_member
        WHERE member_id = NEW.member_id AND origin_id = NEW.origin_id FOR SHARE;
    IF NOT FOUND THEN RETURN NEW; END IF; -- 복합 외래 키에서 거절
    IF (NEW.purpose <> 'MEMBER_CLOSE' AND (m.status = 'ENDED' OR m.transfer_refused_at IS NOT NULL
       OR EXISTS (SELECT 1 FROM migration_member prior_member
                  WHERE prior_member.origin_id = m.origin_id AND prior_member.transfer_refused_at IS NOT NULL)))
       OR NOT EXISTS (
            SELECT 1 FROM migration b CROSS JOIN tenant_state t
            WHERE b.migration_id = m.migration_id AND b.status = 'VERIFIED'
              AND (b.phase = 'FINAL' OR (b.phase = 'ROSTER' AND NEW.purpose IN ('ACCOUNT', 'MEMBER_CLOSE')))
              AND b.revoked_at IS NULL AND t.singleton_id = 1
              AND t.migration_scope = 'REQUIRED' AND t.scope_org_ids ? b.legacy_org_id
       ) THEN
        RAISE EXCEPTION '검증된 마감 명단·확정본의 유효한 이관 대상만 전송할 수 있습니다.' USING ERRCODE = '23514';
    END IF;
    SELECT service_opened_at, status INTO opened, operation_status
        FROM tenant_state WHERE singleton_id = 1 FOR SHARE;
    IF NEW.purpose IN ('ACCOUNT', 'MEMBER_CLOSE') AND operation_status NOT IN ('READY', 'ACTIVE') THEN
        RAISE EXCEPTION '계정 등록과 종료 요청은 준비·활성 상태에서만 보낼 수 있습니다.' USING ERRCODE = '23514';
    END IF;
    -- 30일(안) 후속 처리는 권리 자료에만 적용한다. 종료 요청은 별도다.
    IF NEW.purpose = 'ACCOUNT' AND opened IS NOT NULL
       AND statement_timestamp() >= member_deadline(m.origin_id,opened) THEN
        RAISE EXCEPTION '보관 기한부터 계정 신규 등록·정정·재시도는 허용되지 않습니다.' USING ERRCODE = '23514';
    END IF;
    -- 원천 행 잠금으로 정정 요청과 소유자 변경을 직렬화한다.
    SELECT * INTO owner FROM member_origin WHERE origin_id = m.origin_id FOR UPDATE;
    IF NEW.purpose <> 'MEMBER_CLOSE' AND owner.terminated_at IS NOT NULL THEN
        RAISE EXCEPTION '처리 종료한 원천 회원은 종료 요청만 보낼 수 있습니다.' USING ERRCODE = '23514';
    END IF;
    IF NEW.purpose = 'ACCOUNT' AND TG_OP = 'INSERT' THEN
        IF EXISTS (SELECT 1 FROM transfer_request q WHERE q.origin_id = m.origin_id
                   AND q.purpose = 'ACCOUNT' AND q.status = 'STORED') THEN
            -- 계정 요청은 마감 명단에, 등록 뒤 보류 근거는 그 뒤의 확정본에 있을 수 있다.
            -- 요청의 previous_id는 직전 등록 성공을, 새 판의 previous_id는 보류를 확인한 판을 가리킨다.
            IF owner.is_first_login_pending IS NOT TRUE OR NEW.previous_id IS NULL OR NOT EXISTS (
                SELECT 1
                  FROM migration current_batch
                  JOIN migration prior_batch ON prior_batch.migration_id = current_batch.previous_id
                  JOIN migration_member held ON held.migration_id = prior_batch.migration_id
                                            AND held.origin_id = m.origin_id
                  JOIN transfer_request q ON q.request_id = NEW.previous_id AND q.origin_id = held.origin_id
                  JOIN migration_member registered ON registered.member_id = q.member_id
                  JOIN migration registration ON registration.migration_id = registered.migration_id
                 WHERE current_batch.migration_id = m.migration_id
                   AND current_batch.phase = 'FINAL' AND current_batch.is_current
                   AND prior_batch.phase IN ('ROSTER','FINAL') AND prior_batch.status = 'VERIFIED'
                   AND prior_batch.revoked_at IS NULL
                   AND held.status = 'HELD' AND held.hold_reason IN (
                       'ITG_PHONE_INVALID', 'ITG_NAME_MISMATCH', 'ITG_BIRTH_DATE_MISMATCH')
                   AND q.purpose = 'ACCOUNT' AND q.status = 'STORED'
                   AND registration.legacy_org_id = current_batch.legacy_org_id
                   AND registration.migration_id <> current_batch.migration_id
                 FOR SHARE OF current_batch, prior_batch, held
            ) OR EXISTS (SELECT 1 FROM transfer_request later_q
                         WHERE later_q.origin_id = m.origin_id AND later_q.purpose = 'ACCOUNT'
                           AND later_q.previous_id = NEW.previous_id
                           AND later_q.status NOT IN ('REJECTED','ENDED')) THEN
                RAISE EXCEPTION '등록 후 정정은 종전 번호 오류 또는 이름·생년월일 불일치 보류 근거·새 판·직전 성공 요청 참조가 필요합니다.' USING ERRCODE = '23514';
            END IF;
        END IF;
    END IF;
    -- 개시 후 첫 로그인 전 철회와 기존 종료 요청의 재확인은 권리 전송에 해당하지 않는다.
    IF NEW.purpose NOT IN ('ACCOUNT', 'MEMBER_CLOSE') THEN
        IF operation_status IS DISTINCT FROM 'ACTIVE' OR opened IS NULL
           OR owner.user_id IS NULL OR owner.is_first_login_pending IS DISTINCT FROM FALSE
           OR (statement_timestamp() >= member_deadline(m.origin_id,opened) AND (
               statement_timestamp() >= member_deadline(m.origin_id,opened) + interval '30 days'
               OR (owner.first_login_completed_at IS NOT NULL
                   AND owner.first_login_completed_at >= member_deadline(m.origin_id,opened))
               OR (owner.first_login_completed_at IS NULL AND (
                   owner.first_login_source IS NOT NULL
                   OR ((owner.was_first_login_pending
                        OR EXISTS (SELECT 1 FROM transfer_request q WHERE q.origin_id = m.origin_id
                                   AND q.purpose = 'ACCOUNT' AND q.account_result = 'CREATED'))
                       -- 실제 로그인 시각 대신 기한 내 정상 계정 연결을 입증하는 정정 성공만 인정한다.
                       AND NOT EXISTS (
                           SELECT 1 FROM transfer_request fixed
                           JOIN transfer_request original ON original.request_id = fixed.previous_id
                             AND original.origin_id = fixed.origin_id
                             AND original.purpose = 'ACCOUNT' AND original.status = 'STORED'
                           WHERE fixed.origin_id = m.origin_id AND fixed.purpose = 'ACCOUNT'
                             AND fixed.status = 'STORED' AND fixed.account_result IN ('CREATED', 'LINKED')
                             AND fixed.responded_at < member_deadline(m.origin_id,opened)
                       ))))
           )) THEN
            RAISE EXCEPTION '권리 자료는 ACTIVE·첫 로그인 완료·기한 또는 기한 후 30일(안) 조건을 충족해야 합니다.' USING ERRCODE = '23514';
        END IF;
    END IF;
    RETURN NEW;
END;
$target$;
CREATE TRIGGER trg_transfer_target BEFORE INSERT OR UPDATE ON transfer_request
    FOR EACH ROW EXECUTE FUNCTION guard_transfer_target();

-- 받은 회원번호는 첫 로그인 대기인 원천만 다른 회원번호로 바꾼다(D-ITG-54).
-- 로그인한 회원이 번호 변경으로 첫 로그인 전 계정의 이관 건을 넘겨받은 경우다(Account F-ACC-32 A3, D-ACC-72).
-- 권리 전송 요청이 이미 있는 원천은 바꾸지 않는다.
CREATE FUNCTION guard_origin_user() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, r001_integration, pg_temp AS $owner$
BEGIN
    IF TG_OP = 'INSERT' THEN
        NEW.was_first_login_pending := NEW.was_first_login_pending OR NEW.is_first_login_pending IS TRUE;
        RETURN NEW;
    END IF;
    IF OLD.terminated_at IS NOT NULL AND NEW.terminated_at IS DISTINCT FROM OLD.terminated_at THEN
        RAISE EXCEPTION '종료한 원천의 종료 근거는 지우거나 바꿀 수 없습니다.' USING ERRCODE = '23514';
    END IF;
    NEW.was_first_login_pending := OLD.was_first_login_pending OR NEW.was_first_login_pending OR NEW.is_first_login_pending IS TRUE;
    IF OLD.terminated_at IS NOT NULL AND NEW.user_id IS NOT NULL
       AND NEW.user_id IS DISTINCT FROM OLD.user_id THEN
        RAISE EXCEPTION '처리 종료한 원천 회원은 재연결할 수 없습니다.' USING ERRCODE = '23514';
    END IF;
    IF OLD.user_id IS NOT NULL AND NEW.user_id IS DISTINCT FROM OLD.user_id THEN
        -- 처리 종료 뒤 개인정보 파기만 예외이며 재연결은 위에서 막는다.
        IF NEW.user_id IS NULL AND NEW.terminated_at IS NOT NULL THEN RETURN NEW; END IF;
        IF NEW.user_id IS NULL OR OLD.is_first_login_pending IS NOT TRUE
           OR EXISTS (SELECT 1 FROM transfer_request t
                      WHERE t.origin_id = OLD.origin_id
                        AND t.purpose NOT IN ('ACCOUNT', 'MEMBER_CLOSE')) THEN
            RAISE EXCEPTION '회원번호는 첫 로그인 대기이고 권리 전송 요청이 없는 원천만 바꿀 수 있습니다.' USING ERRCODE = '23514';
        END IF;
    END IF;
    RETURN NEW;
END;
$owner$;
CREATE TRIGGER trg_origin_user BEFORE INSERT OR UPDATE ON member_origin
    FOR EACH ROW EXECUTE FUNCTION guard_origin_user();

-- 서비스 개시 시각은 최초 활성 전환 때 한 번만 기록하고 바꾸거나 비우지 않는다.
CREATE FUNCTION guard_service_opened() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, r001_integration, pg_temp AS $opened$
BEGIN
    IF OLD.service_opened_at IS NOT NULL AND NEW.service_opened_at IS DISTINCT FROM OLD.service_opened_at THEN
        RAISE EXCEPTION '서비스 개시 시각은 바꿀 수 없습니다.' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$opened$;
CREATE TRIGGER trg_service_opened BEFORE UPDATE OF service_opened_at ON tenant_state
    FOR EACH ROW EXECUTE FUNCTION guard_service_opened();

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

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON tenant_state
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON source_config
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON asset_submission
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON asset_stage
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON asset_batch
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON asset_row
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON asset_resume
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON asset_resume_row
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON conversion
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON converted_field
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON asset_identity
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON migration
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON migration_file
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON member_origin
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON migration_member
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON item_origin
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON migration_item
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON transfer_request
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON temporary_record
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON withdrawal_notice
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON pass_rejection
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON wallet_progress
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON wallet_correction
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON closure_review
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON recovery_task
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON exception_case
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON recovery_history
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON alert_request
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON guidance_list
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON guidance_member
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON policy_delivery
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON pending_list
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON outbox_event
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON idempotency_key
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();


-- 지역 전용 스키마에서 적용 확정별로 필요한 작업을 한 번만 예약한다.
CREATE TABLE tenant_followup (
    applied_no bigint NOT NULL CHECK (applied_no > 0),
    task varchar(40) NOT NULL,
    reserved_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    completed_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (applied_no, task)
);
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON tenant_followup
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
COMMENT ON TABLE tenant_followup IS 'F-ITG-05 실제 적용 번호별 후속 처리 예약. 예정 변경은 제외';

ALTER TABLE exception_case
    ADD COLUMN notice_reason varchar(24) CHECK (notice_reason IN ('DENIED','UNAVAILABLE','INCOMPLETE','CONTRADICTION','STALE','WRONG_REGION')),
    ADD COLUMN notice_expires_at timestamptz,
    ADD COLUMN registration_allowed_at timestamptz;
COMMENT ON COLUMN exception_case.notice_reason IS 'ITG_INTAKE_DENIED 내부 판정 사유. API에 노출하지 않음 [F-ITG-01·15]';
COMMENT ON COLUMN exception_case.notice_expires_at IS '자산 완료 목록의 유효 기한 [F-ITG-01]';
COMMENT ON COLUMN exception_case.registration_allowed_at IS '거절 후 Tenant의 등록 허용을 확인한 시각. 재통지나 접수 시각이 아님 [F-ITG-15]';
CREATE INDEX ix_asset_notice_pending ON exception_case (notice_expires_at)
    WHERE target_kind='NOTICE' AND stage_code='ASSET_PERMISSION'
    AND resolved_at IS NULL AND registration_allowed_at IS NULL;

CREATE FUNCTION schedule_asset_recheck() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, r001_integration, pg_temp AS $recheck$
BEGIN
    PERFORM 1 FROM asset_submission WHERE submission_id = NEW.target_ref FOR UPDATE;
    UPDATE asset_submission SET next_attempt_at = clock_timestamp()
     WHERE submission_id = NEW.target_ref AND status = 'HELD' AND next_attempt_at IS NULL
       AND EXISTS (SELECT FROM tenant_state WHERE singleton_id = 1 AND status = 'ENDED')
       AND NOT EXISTS (SELECT FROM exception_case WHERE target_kind = 'SUBMISSION'
           AND target_ref = NEW.target_ref AND error_class = 'ITG_ASSET_RESULT_CONFLICT'
           AND resolved_at IS NULL);
    RETURN NEW;
END;
$recheck$;
CREATE TRIGGER trg_asset_recheck AFTER UPDATE OF resolved_at ON exception_case
    FOR EACH ROW WHEN (OLD.resolved_at IS NULL AND NEW.resolved_at IS NOT NULL
        AND NEW.action_status = 'RESOLVED' AND NEW.target_kind = 'SUBMISSION'
        AND NEW.error_class = 'ITG_ASSET_RESULT_CONFLICT')
    EXECUTE FUNCTION schedule_asset_recheck();


CREATE UNIQUE INDEX uq_item_payment ON item_origin(legacy_org_id,source_system_id,source_item_id) WHERE kind='PAYMENT';
CREATE UNIQUE INDEX uq_payment_request ON transfer_request(item_id) WHERE purpose='PAYMENT' AND status NOT IN ('REJECTED','ENDED');



ALTER TABLE transfer_request
 ADD COLUMN waiting_retry_at timestamptz,
 ADD COLUMN waiting_retry_hash varchar(64),
 ADD COLUMN waiting_retry_count integer NOT NULL DEFAULT 0,
 ADD COLUMN account_received_at timestamptz,
 ADD CONSTRAINT ck_waiting_retry CHECK (waiting_retry_count>=0 AND ((waiting_retry_at IS NULL AND waiting_retry_hash IS NULL AND waiting_retry_count=0) OR (purpose='ACCOUNT' AND waiting_retry_at IS NOT NULL AND waiting_retry_hash IS NOT NULL AND waiting_retry_count>0)));
CREATE INDEX ix_waiting_retry ON transfer_request(waiting_retry_at) WHERE waiting_retry_at IS NOT NULL;

COMMIT;
