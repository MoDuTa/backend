-- 모두타 데이터베이스 설계안 · PostgreSQL
-- 사용법   새 DB 또는 비어 있는 대상 스키마에서 파일 전체를 단독으로 실행한다.
-- 주의     지자체 001용 설계 예시다. 다른 지역에는 세 자리 지역 번호와 스키마 접두어를 함께 바꾼다.
--          현재 운영 중인 DB의 변경 스크립트로 사용하지 않는다.
-- 범위     데이터 삭제, 계정 발급, 권한 부여, 외부 서비스 호출은 포함하지 않는다.
--          애플리케이션은 서비스별 전용 계정과 해당 지역의 스키마를 사용한다.

BEGIN;

-- 모두타   /   Station · 대여소   /   r001_station
-- 기준  Station_ERD.md · 기능명세 df53bff 기반 검토본 · 공통 API·DB 규격 5·7·10장
-- 업무 13개, 공통 2개. 다른 서비스의 번호는 참조값으로만 저장한다.
-- 지역 001의 초기 설치 예시. 같은 이름의 테이블이 이미 있으면 실패한다.
CREATE SCHEMA IF NOT EXISTS r001_station;
SET LOCAL search_path TO r001_station;

-- 01  업무 테이블
-- 업무 컬럼 주석의 조회·기록 번호는 Station_ERD.md 3장과 같다. 기준표는 지역 Station 운영 담당이 적재한다.

-- 3.1  자치구·행정동의 관할 조합 한 쌍
CREATE TABLE admin_area (
    district_code                       varchar(5) NOT NULL,
    admin_dong_code                     varchar(10) NOT NULL,
    district_name                       varchar(100) NOT NULL,
    admin_dong_name                     varchar(100) NOT NULL,
    is_active                           boolean NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_admin_area PRIMARY KEY (district_code, admin_dong_code)
);
COMMENT ON TABLE admin_area IS '자치구·행정동의 관할 조합 한 쌍';
COMMENT ON COLUMN admin_area.district_code IS '자치구 코드. 앞자리 0 유지 (조회 02·03·05·11 / 기록 기준표 적재) [F-STN-02·03·05·11]';
COMMENT ON COLUMN admin_area.admin_dong_code IS '행정동 코드. 앞자리 0 유지 (조회 02·03·05·11 / 기록 기준표 적재) [F-STN-02·03·05·11]';
COMMENT ON COLUMN admin_area.district_name IS '자치구 한글 명칭 (조회 11 / 기록 기준표 적재) [F-STN-11]';
COMMENT ON COLUMN admin_area.admin_dong_name IS '행정동 한글 명칭 (조회 11 / 기록 기준표 적재) [F-STN-11]';
COMMENT ON COLUMN admin_area.is_active IS '신규 입력 시 유효한 조합인지 (조회 02·03·05·11 / 기록 기준표 적재) [F-STN-02·03·05·11]';
COMMENT ON COLUMN admin_area.created_at IS '최초 생성 시각';
COMMENT ON COLUMN admin_area.updated_at IS '마지막 변경 시각';

-- 3.2  지역 내 대여소의 최신 정보
CREATE TABLE station (
    station_id                          varchar(40) NOT NULL,
    station_name                        text NOT NULL,
    address                             text NOT NULL,
    latitude                            numeric(10,7) NOT NULL,
    longitude                           numeric(10,7) NOT NULL,
    district_code                       varchar(5) NOT NULL,
    admin_dong_code                     varchar(10) NOT NULL,
    rack_count                          integer NOT NULL,
    operating_hours                     text,
    closed_days                         text,
    status                              varchar(24) DEFAULT 'WAIT_INSTALL' NOT NULL,
    station_version                     bigint DEFAULT 1 NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_station PRIMARY KEY (station_id)
);
COMMENT ON TABLE station IS '지역 내 대여소의 최신 정보';
COMMENT ON COLUMN station.station_id IS 'Station 발급. 소속 지자체 3자리와 소문자 UUIDv7을 붙임표로 연결한 40자 (조회 01·02·04·05·06·07·08·10·11 / 기록 03·05) [F-STN-01·02·03·04·05·06·07·08·10·11]';
COMMENT ON COLUMN station.station_name IS '대여소 이름 (조회 01·02·04·05·10·11 / 기록 02·03·05) [F-STN-01·02·03·04·05·10·11]';
COMMENT ON COLUMN station.address IS '표시 주소 (조회 01·02 / 기록 02·03·05) [F-STN-01·02·03·05]';
COMMENT ON COLUMN station.latitude IS '등록 위도. 비콘 반납 판정 기준 (-90~90) (조회 01·02·04·05·10·11 / 기록 02·03·05) [F-STN-01·02·03·04·05·10·11]';
COMMENT ON COLUMN station.longitude IS '등록 경도 (-180~180) (조회 01·02·04·05·10·11 / 기록 02·03·05) [F-STN-01·02·03·04·05·10·11]';
COMMENT ON COLUMN station.district_code IS '관할 자치구 (조회 02·10·11 / 기록 02·03·05) [F-STN-02·03·05·10·11]';
COMMENT ON COLUMN station.admin_dong_code IS '관할 행정동 (조회 02·10·11 / 기록 02·03·05) [F-STN-02·03·05·10·11]';
COMMENT ON COLUMN station.rack_count IS '거치대 수. 예측에 전달할 수용량 (조회 01·02·10·11 / 기록 02·03·05) [F-STN-01·02·03·05·10·11]';
COMMENT ON COLUMN station.operating_hours IS '운영시간 안내. 미제공 시 NULL (조회 01·02 / 기록 02·03·05) [F-STN-01·02·03·05]';
COMMENT ON COLUMN station.closed_days IS '휴무 안내. 미제공 시 NULL (조회 01·02 / 기록 02·03·05) [F-STN-01·02·03·05]';
COMMENT ON COLUMN station.status IS '대여소 운영 상태 (조회 01·02·05·07·10·11 / 기록 02·03·05·10) [F-STN-01·02·03·05·07·10·11]';
COMMENT ON COLUMN station.station_version IS '대여소·설치 내역의 최신 버전 (조회 02·10·11 / 기록 02·03·05·10) [F-STN-02·03·05·10·11]';
COMMENT ON COLUMN station.created_at IS '최초 생성 시각';
COMMENT ON COLUMN station.updated_at IS '마지막 변경 시각';

-- 3.3  실제 변경이 일어난 버전 한 건
CREATE TABLE station_change (
    station_id                          varchar(40) NOT NULL,
    station_version                     bigint NOT NULL,
    status                              varchar(24) NOT NULL,
    changed_fields                      jsonb NOT NULL,
    actor_type                          varchar(16) NOT NULL,
    actor_ref                           varchar(40) NOT NULL,
    registration_key                    varchar(80),
    registration_hash                   varchar(64),
    reason                              text NOT NULL,
    changed_at                          timestamptz NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_station_change PRIMARY KEY (station_id, station_version)
);
COMMENT ON TABLE station_change IS '실제 변경이 일어난 버전 한 건';
COMMENT ON COLUMN station_change.station_id IS '변경된 지점 (조회 03·11 / 기록 02·03·05·10) [F-STN-02·03·05·10·11]';
COMMENT ON COLUMN station_change.station_version IS '적용한 대여소 버전 (조회 03·11 / 기록 02·03·05·10) [F-STN-02·03·05·10·11]';
COMMENT ON COLUMN station_change.status IS '해당 버전의 운영 상태 (조회 03 / 기록 02·03·05·10) [F-STN-02·03·05·10]';
COMMENT ON COLUMN station_change.changed_fields IS '바뀐 값의 전후 쌍. 설치·철거 시 장치 번호와 지점 변경 포함. 해당 시 동일 현장 확인 또는 긴급 표시·중지 적용 번호 포함 (기록 02·03·05·10) [F-STN-02·03·05·10]';
COMMENT ON COLUMN station_change.actor_type IS '처리 주체 (조회 03 / 기록 02·03·05·10) [F-STN-02·03·05·10]';
COMMENT ON COLUMN station_change.actor_ref IS '관리자 번호 또는 자동 반영 작업 번호 (조회 03 / 기록 02·03·05·10) [F-STN-02·03·05·10]';
COMMENT ON COLUMN station_change.registration_key IS '관리자 직접 등록의 요청 고유값. 최초 버전에만 저장 (조회 03 / 기록 03) [F-STN-03]';
COMMENT ON COLUMN station_change.registration_hash IS '지역·경로·최초 등록 내용의 비교값. 공통 멱등 키 만료 후에도 유지 (조회 03 / 기록 03) [F-STN-03]';
COMMENT ON COLUMN station_change.reason IS '변경 사유. 자동 등록과 설치는 처리 근거 기록 (기록 02·03·05·10) [F-STN-02·03·05·10]';
COMMENT ON COLUMN station_change.changed_at IS '변경 반영 시각 (조회 11 / 기록 02·03·05·10) [F-STN-02·03·05·10·11]';
COMMENT ON COLUMN station_change.created_at IS '최초 생성 시각';
COMMENT ON COLUMN station_change.updated_at IS '마지막 변경 시각';

-- 3.4  지점별 대여 가능 수량의 최신 사본
CREATE TABLE station_inventory (
    station_id                          varchar(40) NOT NULL,
    available_count                     integer DEFAULT 0 NOT NULL,
    stock_revision                      bigint,
    is_recounted                        boolean DEFAULT false NOT NULL,
    stock_changed_at                    timestamptz,
    applied_at                          timestamptz NOT NULL,
    conflict_revision                   bigint,
    required_revision                   bigint,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_station_inventory PRIMARY KEY (station_id)
);
COMMENT ON TABLE station_inventory IS '지점별 대여 가능 수량의 최신 사본';
COMMENT ON COLUMN station_inventory.station_id IS '대여소 번호 (조회 01·02·06·07 / 기록 03·05) [F-STN-01·02·03·05·06·07]';
COMMENT ON COLUMN station_inventory.available_count IS '마지막 정상 수량. 최초 등록 때는 0 (조회 01·02·06·07 / 기록 03·05·06) [F-STN-01·02·03·05·06·07]';
COMMENT ON COLUMN station_inventory.stock_revision IS 'Rental 반영 차수. 첫 변경 전 NULL (조회 01·02·06 / 기록 06) [F-STN-01·02·06]';
COMMENT ON COLUMN station_inventory.is_recounted IS '현재 차수에서 Rental의 다시 보내기 표시를 확인했는지 (조회 06 / 기록 06) [F-STN-06]';
COMMENT ON COLUMN station_inventory.stock_changed_at IS 'Rental에서 수량을 바꾼 시각. 최초 등록 시 NULL (조회 01·02 / 기록 06) [F-STN-01·02·06]';
COMMENT ON COLUMN station_inventory.applied_at IS 'Station이 저장한 시각. 초기에는 등록 시각 (조회 01·02 / 기록 03·05·06) [F-STN-01·02·03·05·06]';
COMMENT ON COLUMN station_inventory.conflict_revision IS '같은 차수의 수량이 충돌한 경우 그 차수 (조회 01·02·06·07 / 기록 06) [F-STN-01·02·06·07]';
COMMENT ON COLUMN station_inventory.required_revision IS '누락·저장이 실패한 차수 중 복구해야 하는 최댓값 (조회 01·02·06·07 / 기록 06) [F-STN-01·02·06·07]';
COMMENT ON COLUMN station_inventory.created_at IS '최초 생성 시각';
COMMENT ON COLUMN station_inventory.updated_at IS '마지막 변경 시각';

-- 3.5  고정 번호로 등록한 장치 한 대
CREATE TABLE beacon (
    beacon_id                           varchar(40) NOT NULL,
    station_id                          varchar(40),
    installed_at                        timestamptz,
    removed_at                          timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_beacon PRIMARY KEY (beacon_id)
);
COMMENT ON TABLE beacon IS '고정 번호로 등록한 장치 한 대';
COMMENT ON COLUMN beacon.beacon_id IS '지자체 3자리와 지역 고유 번호를 합친 고정값 (조회 02·04·07·10·11 / 기록 10) [F-STN-02·04·07·10·11]';
COMMENT ON COLUMN beacon.station_id IS '설치된 지점. 미설치만 NULL, 철거 후에도 마지막 지점 보존 (조회 01·02·04·07·10·11 / 기록 10) [F-STN-01·02·04·07·10·11]';
COMMENT ON COLUMN beacon.installed_at IS '처음 설치를 반영한 시각 (조회 01·02·04·07·10·11 / 기록 10) [F-STN-01·02·04·07·10·11]';
COMMENT ON COLUMN beacon.removed_at IS '철거를 반영한 시각. 철거 전 NULL (조회 01·02·04·07·10·11 / 기록 10) [F-STN-01·02·04·07·10·11]';
COMMENT ON COLUMN beacon.created_at IS '최초 생성 시각';
COMMENT ON COLUMN beacon.updated_at IS '마지막 변경 시각';

-- 3.6  대여소별 점검 기준일 한 건
CREATE TABLE beacon_inspection (
    inspection_id                       varchar(40) NOT NULL,
    station_id                          varchar(40) NOT NULL,
    inspection_date                     date NOT NULL,
    issue_type                          varchar(24) NOT NULL,
    case_count                          integer NOT NULL,
    evidence                            jsonb NOT NULL,
    received_at                         timestamptz NOT NULL,
    is_prior_open                       boolean NOT NULL,
    status                              varchar(12) DEFAULT 'OPEN' NOT NULL,
    resolution                          varchar(20),
    memo                                text,
    closed_by                           varchar(40),
    closed_at                           timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_beacon_inspection PRIMARY KEY (inspection_id)
);
COMMENT ON TABLE beacon_inspection IS '대여소별 점검 기준일 한 건';
COMMENT ON COLUMN beacon_inspection.inspection_id IS '점검 건 번호. 알림의 업무 번호와 원인 번호 (조회 04·08·10 / 기록 08) [F-STN-04·08·10]';
COMMENT ON COLUMN beacon_inspection.station_id IS '점검 대상 지점 (조회 04·08·10 / 기록 08) [F-STN-04·08·10]';
COMMENT ON COLUMN beacon_inspection.inspection_date IS 'Rental이 정한 점검 기준일 (조회 04·08 / 기록 08) [F-STN-04·08]';
COMMENT ON COLUMN beacon_inspection.issue_type IS '이상 종류 (조회 04 / 기록 08) [F-STN-04·08]';
COMMENT ON COLUMN beacon_inspection.case_count IS 'Rental이 집계한 건수 (조회 04 / 기록 08) [F-STN-04·08]';
COMMENT ON COLUMN beacon_inspection.evidence IS 'Rental 원본 근거. 화면은 기준일·이상 종류·건수로 요약하며 원문은 화면·알림에서 제외 (기록 08) [F-STN-08]';
COMMENT ON COLUMN beacon_inspection.received_at IS '최초 접수 시각. 재처리 때 유지 (조회 04·08 / 기록 08) [F-STN-04·08]';
COMMENT ON COLUMN beacon_inspection.is_prior_open IS '접수 직전 같은 지점에 미해결 건이 있었는지 (조회 08 / 기록 08) [F-STN-08]';
COMMENT ON COLUMN beacon_inspection.status IS '처리 상태 (조회 04·08·10 / 기록 04·08·10) [F-STN-04·08·10]';
COMMENT ON COLUMN beacon_inspection.resolution IS '종료 결과. 열림이면 NULL (조회 04 / 기록 04·10) [F-STN-04·10]';
COMMENT ON COLUMN beacon_inspection.memo IS '관리자 처리 메모. 자동 교체 시 NULL (기록 04) [F-STN-04]';
COMMENT ON COLUMN beacon_inspection.closed_by IS '관리자 번호 또는 자동 설치 작업 번호. 열림이면 NULL (기록 04·10) [F-STN-04·10]';
COMMENT ON COLUMN beacon_inspection.closed_at IS '처리 완료 시각. 열림이면 NULL (조회 04 / 기록 04·10) [F-STN-04·10]';
COMMENT ON COLUMN beacon_inspection.created_at IS '최초 생성 시각';
COMMENT ON COLUMN beacon_inspection.updated_at IS '마지막 변경 시각';

-- 3.7  제출 자료의 한 등록 단계
CREATE TABLE import_job (
    job_id                              varchar(40) NOT NULL,
    submission_id                       varchar(40) NOT NULL,
    stage                               varchar(24) NOT NULL,
    batch_count                         integer NOT NULL,
    received_at                         timestamptz NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_import_job PRIMARY KEY (job_id)
);
COMMENT ON TABLE import_job IS '제출 자료의 한 등록 단계';
COMMENT ON COLUMN import_job.job_id IS 'Integration이 부여한 작업 번호 (조회 05·10 / 기록 05·10) [F-STN-05·10]';
COMMENT ON COLUMN import_job.submission_id IS '제출 번호. 다른 서비스 테이블과 연결하지 않음 (조회 05·10 / 기록 05·10) [F-STN-05·10]';
COMMENT ON COLUMN import_job.stage IS '작업 단계 (조회 05·10 / 기록 05·10) [F-STN-05·10]';
COMMENT ON COLUMN import_job.batch_count IS '첫 묶음에서 확정한 전체 묶음 수 (조회 05·10 / 기록 05·10) [F-STN-05·10]';
COMMENT ON COLUMN import_job.received_at IS '최초 접수 시각 (기록 05·10) [F-STN-05·10]';
COMMENT ON COLUMN import_job.created_at IS '최초 생성 시각';
COMMENT ON COLUMN import_job.updated_at IS '마지막 변경 시각';

-- 3.8  한 작업에서 받은 전송 묶음 하나
CREATE TABLE import_batch (
    job_id                              varchar(40) NOT NULL,
    batch_no                            integer NOT NULL,
    body_hash                           varchar(64) NOT NULL,
    received_at                         timestamptz NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_import_batch PRIMARY KEY (job_id, batch_no)
);
COMMENT ON TABLE import_batch IS '한 작업에서 받은 전송 묶음 하나';
COMMENT ON COLUMN import_batch.job_id IS '작업 번호 (조회 05·10 / 기록 05·10) [F-STN-05·10]';
COMMENT ON COLUMN import_batch.batch_no IS '작업 안에서 1부터 부여한 묶음 번호 (조회 05·10 / 기록 05·10) [F-STN-05·10]';
COMMENT ON COLUMN import_batch.body_hash IS '행 순서를 포함한 묶음 비교값. SHA-256 소문자 16진수 64자 (조회 05·10 / 기록 05·10) [F-STN-05·10]';
COMMENT ON COLUMN import_batch.received_at IS '해당 묶음을 처음 접수한 시각 (기록 05·10) [F-STN-05·10]';
COMMENT ON COLUMN import_batch.created_at IS '최초 생성 시각';
COMMENT ON COLUMN import_batch.updated_at IS '마지막 변경 시각';

-- 3.9  작업 안에서 번호로 다시 찾을 수 있는 입력 한 행
CREATE TABLE import_row (
    job_id                              varchar(40) NOT NULL,
    row_no                              integer NOT NULL,
    batch_no                            integer NOT NULL,
    source_key                          text NOT NULL,
    target_station_id                   varchar(40),
    action                              varchar(12),
    source_fields                       jsonb,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_import_row PRIMARY KEY (job_id, row_no)
);
COMMENT ON TABLE import_row IS '작업 안에서 번호로 다시 찾을 수 있는 입력 한 행';
COMMENT ON COLUMN import_row.job_id IS '작업 번호 (조회 05·10 / 기록 05·10) [F-STN-05·10]';
COMMENT ON COLUMN import_row.row_no IS 'Integration의 CSV 원본 행 번호. 헤더 1행, 첫 데이터 2행. 따옴표 안의 줄바꿈은 같은 행 (조회 05·10 / 기록 05·10) [F-STN-05·10]';
COMMENT ON COLUMN import_row.batch_no IS '입력이 도착한 묶음 (조회 05·10 / 기록 05·10) [F-STN-05·10]';
COMMENT ON COLUMN import_row.source_key IS '원본 대여소 식별값 또는 전체 고정 비콘 번호 (조회 05·10 / 기록 05·10) [F-STN-05·10]';
COMMENT ON COLUMN import_row.target_station_id IS '설치 매핑의 입력 지점 번호. 그 외 NULL (조회 10 / 기록 10) [F-STN-10]';
COMMENT ON COLUMN import_row.action IS '설치 매핑의 구분. 그 외 NULL (조회 10 / 기록 10) [F-STN-10]';
COMMENT ON COLUMN import_row.source_fields IS '대여소 등록 전 검증된 이름·주소·좌표·코드·거치대 등. 장치 행은 NULL (조회 05 / 기록 05) [F-STN-05]';
COMMENT ON COLUMN import_row.created_at IS '최초 생성 시각';
COMMENT ON COLUMN import_row.updated_at IS '마지막 변경 시각';

-- 3.10  최초 실행 또는 재개 요청 한 번
CREATE TABLE import_attempt (
    job_id                              varchar(40) NOT NULL,
    resume_seq                          bigint NOT NULL,
    status                              varchar(20) NOT NULL,
    accepted_at                         timestamptz NOT NULL,
    ended_at                            timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_import_attempt PRIMARY KEY (job_id, resume_seq)
);
COMMENT ON TABLE import_attempt IS '최초 실행 또는 재개 요청 한 번';
COMMENT ON COLUMN import_attempt.job_id IS '작업 번호 (조회 05·10 / 기록 05·10) [F-STN-05·10]';
COMMENT ON COLUMN import_attempt.resume_seq IS '최초 0, 재개 시 Integration이 지정한 순번 (조회 05·10 / 기록 05·10) [F-STN-05·10]';
COMMENT ON COLUMN import_attempt.status IS '이번 실행의 진행 상태 (조회 05·10 / 기록 05·10) [F-STN-05·10]';
COMMENT ON COLUMN import_attempt.accepted_at IS '접수한 시각 (조회 05·10 / 기록 05·10) [F-STN-05·10]';
COMMENT ON COLUMN import_attempt.ended_at IS '이번 실행을 마감한 시각. 진행 중 NULL (조회 05·10 / 기록 05·10) [F-STN-05·10]';
COMMENT ON COLUMN import_attempt.created_at IS '최초 생성 시각';
COMMENT ON COLUMN import_attempt.updated_at IS '마지막 변경 시각';

-- 3.11  실행 순번별 대상 행과 처리 결과
CREATE TABLE import_result (
    job_id                              varchar(40) NOT NULL,
    resume_seq                          bigint NOT NULL,
    row_no                              integer NOT NULL,
    status                              varchar(16) DEFAULT 'PENDING' NOT NULL,
    issued_station_id                   varchar(40),
    beacon_status                       varchar(16),
    failure_reason                      text,
    finished_at                         timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_import_result PRIMARY KEY (job_id, resume_seq, row_no)
);
COMMENT ON TABLE import_result IS '실행 순번별 대상 행과 처리 결과';
COMMENT ON COLUMN import_result.job_id IS '작업 번호 (조회 05·10 / 기록 05·10) [F-STN-05·10]';
COMMENT ON COLUMN import_result.resume_seq IS '해당 실행 순번 (조회 05·10 / 기록 05·10) [F-STN-05·10]';
COMMENT ON COLUMN import_result.row_no IS 'CSV 원본 행 번호 (조회 05·10 / 기록 05·10) [F-STN-05·10]';
COMMENT ON COLUMN import_result.status IS '해당 시도의 행별 상태 (조회 05·10 / 기록 05·10) [F-STN-05·10]';
COMMENT ON COLUMN import_result.issued_station_id IS '대여소 등록 성공 시 발급 번호. 비콘 작업은 원본 고정 번호로 확인 (조회 05 / 기록 05) [F-STN-05]';
COMMENT ON COLUMN import_result.beacon_status IS '비콘 목록과 매핑 성공 당시 상태. 이후 설치·철거해도 유지 (조회 10 / 기록 10) [F-STN-10]';
COMMENT ON COLUMN import_result.failure_reason IS 'API-STN-13의 실패·종료 차단·확인 보류 사유 코드 (조회 05·10 / 기록 05·10) [F-STN-05·10]';
COMMENT ON COLUMN import_result.finished_at IS '실제 결과를 확정한 시각. 미확정이면 NULL (기록 05·10) [F-STN-05·10]';
COMMENT ON COLUMN import_result.created_at IS '최초 생성 시각';
COMMENT ON COLUMN import_result.updated_at IS '마지막 변경 시각';

-- 3.12  재고·점검 통지를 반영하지 못한 원문 한 건
CREATE TABLE deferred_event (
    event_id                            uuid NOT NULL,
    event_type                          varchar(16) NOT NULL,
    reported_region                     varchar(10),
    reported_station_id                 varchar(40),
    stock_revision                      bigint,
    inspection_date                     date,
    event_body                          jsonb NOT NULL,
    previous_count                      integer,
    failure_reason                      text NOT NULL,
    status                              varchar(16) DEFAULT 'PENDING' NOT NULL,
    resolved_at                         timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_deferred_event PRIMARY KEY (event_id)
);
COMMENT ON TABLE deferred_event IS '재고·점검 통지를 반영하지 못한 원문 한 건';
COMMENT ON COLUMN deferred_event.event_id IS '원래 이벤트 식별값 (조회 06·08 / 기록 06·08) [F-STN-06·08]';
COMMENT ON COLUMN deferred_event.event_type IS '수신 종류 (조회 06·08 / 기록 06·08) [F-STN-06·08]';
COMMENT ON COLUMN deferred_event.reported_region IS '메시지에 들어 있던 지역 원문. 값이 빠졌다면 NULL (기록 06·08) [F-STN-06·08]';
COMMENT ON COLUMN deferred_event.reported_station_id IS '원래 지점 번호. 누락 시 NULL (조회 06·08 / 기록 06·08) [F-STN-06·08]';
COMMENT ON COLUMN deferred_event.stock_revision IS '재고 메시지 차수. 해당하지 않거나 확인 불가 시 NULL (조회 06 / 기록 06) [F-STN-06]';
COMMENT ON COLUMN deferred_event.inspection_date IS '점검 메시지의 기준일. 해당하지 않거나 누락 시 NULL (조회 08 / 기록 08) [F-STN-08]';
COMMENT ON COLUMN deferred_event.event_body IS '다시 처리할 수 있도록 보관한 원문과 원래 수량 (조회 06·08 / 기록 06·08) [F-STN-06·08]';
COMMENT ON COLUMN deferred_event.previous_count IS '같은 차수 충돌 시 보존한 기존 수량 (기록 06) [F-STN-06]';
COMMENT ON COLUMN deferred_event.failure_reason IS '실패·확인 보류의 근거 (조회 06·08 / 기록 06·08) [F-STN-06·08]';
COMMENT ON COLUMN deferred_event.status IS '복구 상태 (조회 06·08 / 기록 06·08) [F-STN-06·08]';
COMMENT ON COLUMN deferred_event.resolved_at IS '복구·최신 자료 대체·반영 불가를 확정한 시각 (기록 06·08) [F-STN-06·08]';
COMMENT ON COLUMN deferred_event.created_at IS '최초 생성 시각';
COMMENT ON COLUMN deferred_event.updated_at IS '마지막 변경 시각';

-- 3.13  지역별로 현재 상태·남은 예정·이름을 구분한 사본
CREATE TABLE tenant_snapshot (
    singleton_key                       smallint DEFAULT 1 NOT NULL,
    current_status                      varchar(20),
    current_flags                       jsonb,
    applied_no                          bigint,
    applied_at                          timestamptz,
    latest_change_no                    bigint,
    reservation_no                      bigint,
    scheduled_status                    varchar(20),
    scheduled_flags                     jsonb,
    scheduled_at                        timestamptz,
    ended_at                            timestamptz,
    blocked_at                          timestamptz,
    region_name                         text,
    info_change_no                      bigint,
    is_name_conflict                    boolean DEFAULT false NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_tenant_snapshot PRIMARY KEY (singleton_key)
);
COMMENT ON TABLE tenant_snapshot IS '지역별로 현재 상태·남은 예정·이름을 구분한 사본';
COMMENT ON COLUMN tenant_snapshot.singleton_key IS '한 지역에 한 행을 보장하는 내부 키. 중지·폐쇄는 이 행을 먼저 FOR UPDATE로 잠근 뒤 별도 조회로 대체 반납처 확인 (조회 01·02·03·05·10·12 / 기록 12) [F-STN-01·02·03·05·10·12]';
COMMENT ON COLUMN tenant_snapshot.current_status IS '현재 확정된 상태. 상태를 받기 전 NULL (조회 02·12 / 기록 12) [F-STN-02·12]';
COMMENT ON COLUMN tenant_snapshot.current_flags IS '현재 적용 번호의 Tenant 판정값 묶음 (조회 12 / 기록 12) [F-STN-12]';
COMMENT ON COLUMN tenant_snapshot.applied_no IS '실제 적용된 변경 번호 (조회 02·12 / 기록 12) [F-STN-02·12]';
COMMENT ON COLUMN tenant_snapshot.applied_at IS 'Tenant가 확정한 실제 적용 시각 (조회 12 / 기록 12) [F-STN-12]';
COMMENT ON COLUMN tenant_snapshot.latest_change_no IS '예정의 교체·취소를 포함해 처리한 최신 변경 번호 (조회 12 / 기록 12) [F-STN-12]';
COMMENT ON COLUMN tenant_snapshot.reservation_no IS '남은 유효한 예약 번호. EV-TNT-02의 예약 번호(예약을 등록한 변경 번호, 숫자). 없으면 NULL (조회 12 / 기록 12) [F-STN-12]';
COMMENT ON COLUMN tenant_snapshot.scheduled_status IS '예정 상태 (조회 12 / 기록 12) [F-STN-12]';
COMMENT ON COLUMN tenant_snapshot.scheduled_flags IS '예약한 판정값 묶음 (조회 12 / 기록 12) [F-STN-12]';
COMMENT ON COLUMN tenant_snapshot.scheduled_at IS '예정 적용 시각 (조회 12 / 기록 12) [F-STN-12]';
COMMENT ON COLUMN tenant_snapshot.ended_at IS '최초로 확인한 실제 운영 종료 시각 (조회 02·03·05·10·12 / 기록 12) [F-STN-02·03·05·10·12]';
COMMENT ON COLUMN tenant_snapshot.blocked_at IS 'Station이 신규 자산 저장을 막기 시작한 시각 (조회 03·05·10·12 / 기록 12) [F-STN-03·05·10·12]';
COMMENT ON COLUMN tenant_snapshot.region_name IS '지자체 이름. 상태와 별개로 갱신 (조회 01·12 / 기록 12) [F-STN-01·12]';
COMMENT ON COLUMN tenant_snapshot.info_change_no IS '이름에 적용된 정보 변경 번호 (조회 12 / 기록 12) [F-STN-12]';
COMMENT ON COLUMN tenant_snapshot.is_name_conflict IS '현재 정보 변경 번호에서 이름 충돌을 확인하고 EV-STN-03 발행 기록을 저장했는지 (조회 12 / 기록 12) [F-STN-12]';
COMMENT ON COLUMN tenant_snapshot.created_at IS '최초 생성 시각';
COMMENT ON COLUMN tenant_snapshot.updated_at IS '마지막 변경 시각';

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

-- 3.1 관할 자치구와 행정동
-- 비활성 조합도 기존 대여소가 참조할 수 있다. 지자체 제공 관할표를 적재하고 서비스가 신규 등록과 위치·코드 변경 때 활성 여부를 확인한다.
ALTER TABLE admin_area
    ADD CONSTRAINT ck_admin_area_codes CHECK (
        district_code ~ '^[0-9]{5}$' AND admin_dong_code ~ '^[0-9]{10}$'
    ),
    ADD CONSTRAINT ck_admin_area_names CHECK (
        district_name ~ '[^[:space:]]' AND admin_dong_name ~ '[^[:space:]]'
    );

-- 3.2 대여소
-- API-STN-07과 동일하게 자기 지자체 번호와 소문자 UUIDv7을 붙인다.
-- F-STN-02·10에서 행 잠금 후 이전 상태와 대조한다. 폐쇄가 끝 상태라는 규칙은 서비스에서 보장한다.
ALTER TABLE station
    ADD CONSTRAINT fk_station_admin_area FOREIGN KEY (district_code, admin_dong_code)
        REFERENCES admin_area (district_code, admin_dong_code) ON DELETE RESTRICT,
    ADD CONSTRAINT ck_station_region CHECK (
        station_id ~ '^001-[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$'
    ),
    ADD CONSTRAINT ck_station_name CHECK (station_name ~ '[^[:space:]]'),
    ADD CONSTRAINT ck_station_address CHECK (address ~ '[^[:space:]]'),
    ADD CONSTRAINT ck_station_latitude CHECK (latitude BETWEEN -90 AND 90),
    ADD CONSTRAINT ck_station_longitude CHECK (longitude BETWEEN -180 AND 180),
    ADD CONSTRAINT ck_station_rack_count CHECK (rack_count >= 1),
    ADD CONSTRAINT ck_station_version CHECK (station_version BETWEEN 1 AND 9007199254740991),
    ADD CONSTRAINT ck_station_status CHECK (
        status IN ('WAIT_INSTALL', 'OPERATING', 'PAUSED', 'CLOSED')
    );

CREATE INDEX ix_stn_position ON station (latitude, longitude)
    WHERE status IN ('OPERATING', 'PAUSED');

-- 이름과 좌표가 모두 같은 지점의 등록 거절은 일괄 등록에만 적용한다. 같은 조합을 서비스가 트랜잭션 자문 잠금으로 직렬화하고 다시 대조한다.
CREATE INDEX ix_stn_collision ON station (latitude, longitude)
    WHERE status <> 'CLOSED';

-- 3.3 대여소 변경 이력
ALTER TABLE station_change
    ADD CONSTRAINT fk_station_change_station FOREIGN KEY (station_id)
        REFERENCES station (station_id) ON DELETE RESTRICT,
    ADD CONSTRAINT ck_station_change_version CHECK (station_version BETWEEN 1 AND 9007199254740991),
    ADD CONSTRAINT ck_station_change_status CHECK (
        status IN ('WAIT_INSTALL', 'OPERATING', 'PAUSED', 'CLOSED')
    ),
    ADD CONSTRAINT ck_station_change_actor CHECK (actor_type IN ('ADMIN', 'IMPORT')),
    ADD CONSTRAINT ck_station_change_actor_ref CHECK (actor_ref ~ '[^[:space:]]'),
    ADD CONSTRAINT ck_station_change_registration CHECK (
        (station_version = 1 AND actor_type = 'ADMIN' AND status = 'WAIT_INSTALL'
            AND registration_key IS NOT NULL AND registration_hash IS NOT NULL
            AND registration_key ~ '^[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$'
            AND registration_hash ~ '^[0-9a-f]{64}$')
        OR ((station_version <> 1 OR actor_type <> 'ADMIN')
            AND registration_key IS NULL AND registration_hash IS NULL)
    ),
    ADD CONSTRAINT ck_station_change_reason CHECK (reason ~ '[^[:space:]]'),
    ADD CONSTRAINT ck_station_change_fields CHECK (
        jsonb_typeof(changed_fields) IN ('object', 'array')
        AND changed_fields NOT IN ('{}'::jsonb, '[]'::jsonb)
    );

-- API-STN-07 직접 등록에만 적용한다. 공통 키가 만료돼도 최초 이력으로 재발급을 막는다.
CREATE UNIQUE INDEX uq_schg_registration ON station_change (actor_ref, registration_key)
    WHERE registration_key IS NOT NULL;

-- 3.4 대여소별 재고
-- 최초 0대와 실제 재고 0대를 차수와 원본 시각으로 구분한다. 거치대 수로 상한을 두지 않는다.
ALTER TABLE station_inventory
    ADD CONSTRAINT fk_station_inventory_station FOREIGN KEY (station_id)
        REFERENCES station (station_id) ON DELETE RESTRICT,
    ADD CONSTRAINT ck_inventory_count CHECK (available_count >= 0),
    ADD CONSTRAINT ck_inventory_revision CHECK (
        (stock_revision IS NULL AND stock_changed_at IS NULL AND available_count = 0 AND NOT is_recounted)
        OR (stock_revision IS NOT NULL AND stock_revision BETWEEN 1 AND 9007199254740991
            AND stock_changed_at IS NOT NULL)
    ),
    ADD CONSTRAINT ck_inventory_conflict CHECK (
        conflict_revision IS NULL OR
        (stock_revision IS NOT NULL AND conflict_revision = stock_revision AND NOT is_recounted)
    ),
    ADD CONSTRAINT ck_inventory_required CHECK (
        required_revision IS NULL OR
        (required_revision BETWEEN 1 AND 9007199254740991
            AND (stock_revision IS NULL OR required_revision >= stock_revision))
    );

-- 3.5 비콘
-- 설치 후 지점과 설치 시각의 변경 및 철거한 번호의 재사용은 F-STN-10에서 행 잠금 후 이전 값과 대조해 막는다.
ALTER TABLE beacon
    ADD CONSTRAINT fk_beacon_station FOREIGN KEY (station_id)
        REFERENCES station (station_id) ON DELETE RESTRICT,
    ADD CONSTRAINT ck_beacon_region CHECK (
        left(beacon_id, 3) = '001' AND substr(beacon_id, 4) ~ '^-[^[:space:]]+$'
    ),
    ADD CONSTRAINT ck_beacon_installation CHECK (
        (station_id IS NULL AND installed_at IS NULL AND removed_at IS NULL)
        OR (station_id IS NOT NULL AND installed_at IS NOT NULL
            AND (removed_at IS NULL OR removed_at >= installed_at))
    );

CREATE INDEX ix_beacon_current ON beacon (station_id, beacon_id)
    WHERE removed_at IS NULL AND station_id IS NOT NULL;

-- 3.6 비콘 점검
ALTER TABLE beacon_inspection
    ADD CONSTRAINT fk_beacon_inspection_station FOREIGN KEY (station_id)
        REFERENCES station (station_id) ON DELETE RESTRICT,
    ADD CONSTRAINT uq_inspect_day UNIQUE (station_id, inspection_date),
    ADD CONSTRAINT ck_inspect_issue CHECK (issue_type IN ('NO_BEACON', 'UNVERIFIED')),
    ADD CONSTRAINT ck_inspect_count CHECK (case_count > 0),
    ADD CONSTRAINT ck_inspect_evidence CHECK (
        jsonb_typeof(evidence) = 'object' AND evidence <> '{}'::jsonb
    ),
    ADD CONSTRAINT ck_inspect_closure CHECK (
        (status = 'OPEN' AND resolution IS NULL AND memo IS NULL
            AND closed_by IS NULL AND closed_at IS NULL)
        OR (status = 'CLOSED' AND resolution IS NOT NULL
            AND closed_by IS NOT NULL AND closed_by ~ '[^[:space:]]'
            AND closed_at IS NOT NULL AND closed_at >= received_at
            AND (
                (resolution IN ('NO_ISSUE', 'OTHER') AND memo IS NOT NULL AND memo ~ '[^[:space:]]')
                OR (resolution = 'REPLACED' AND memo IS NULL)
            ))
    );

CREATE INDEX ix_inspect_open ON beacon_inspection (station_id, received_at)
    WHERE status = 'OPEN';

-- 3.7 일괄 등록 작업
ALTER TABLE import_job
    ADD CONSTRAINT uq_ijob_submission UNIQUE (submission_id),
    ADD CONSTRAINT ck_import_job_stage CHECK (stage IN ('STATION', 'BEACON', 'MAPPING')),
    ADD CONSTRAINT ck_import_job_count CHECK (batch_count > 0);

-- 3.8 전송 묶음
-- 접수 트랜잭션에서 작업을 잠근 뒤 묶음 번호의 상한과 묶음당 최대 5,000행을 검사한다.
ALTER TABLE import_batch
    ADD CONSTRAINT fk_import_batch_import_job FOREIGN KEY (job_id)
        REFERENCES import_job (job_id) ON DELETE RESTRICT,
    ADD CONSTRAINT ck_import_batch_hash CHECK (body_hash ~ '^[0-9a-f]{64}$'),
    ADD CONSTRAINT ck_import_batch_no CHECK (batch_no > 0);

-- 3.9 원본 행
-- 미등록 지점의 거절 근거도 남겨야 하므로 입력 지점 번호에는 외래 키를 두지 않는다.
-- 작업 단계별로 대여소는 원본 필드, 매핑은 지점과 동작, 비콘 목록은 세 값 모두 NULL인지 대조한다.
ALTER TABLE import_row
    ADD CONSTRAINT fk_import_row_import_batch FOREIGN KEY (job_id, batch_no)
        REFERENCES import_batch (job_id, batch_no) ON DELETE RESTRICT,
    ADD CONSTRAINT uq_irow_source UNIQUE (job_id, source_key),
    ADD CONSTRAINT ck_irow_no CHECK (row_no >= 2),
    -- U+0000은 text·jsonb로 변환할 수 없으므로 애플리케이션이 DB에 전달하기 전에 검사한다.
    ADD CONSTRAINT ck_irow_source CHECK (octet_length(source_key) BETWEEN 1 AND 2048 AND source_key !~ '^[[:space:]]|[[:space:]]$'),
    ADD CONSTRAINT ck_irow_values CHECK (
        source_fields IS NULL OR (jsonb_typeof(source_fields) = 'object' AND source_fields <> '{}'::jsonb)
    ),
    ADD CONSTRAINT ck_irow_action CHECK (action IN ('INSTALL', 'REMOVE')),
    ADD CONSTRAINT ck_irow_fields CHECK (
        (target_station_id IS NULL AND action IS NULL)
        OR (target_station_id IS NOT NULL AND action IS NOT NULL AND source_fields IS NULL)
    );

CREATE INDEX ix_irow_target ON import_row (job_id, target_station_id)
    WHERE target_station_id IS NOT NULL;

-- 3.10 최초 실행과 재개
ALTER TABLE import_attempt
    ADD CONSTRAINT fk_import_attempt_import_job FOREIGN KEY (job_id)
        REFERENCES import_job (job_id) ON DELETE RESTRICT,
    ADD CONSTRAINT ck_attempt_seq CHECK (resume_seq BETWEEN 0 AND 9007199254740991),
    ADD CONSTRAINT ck_attempt_end CHECK (ended_at >= accepted_at),
    ADD CONSTRAINT ck_attempt_receiving CHECK (status <> 'RECEIVING' OR resume_seq = 0),
    ADD CONSTRAINT ck_attempt_status CHECK (
        (status IN ('RECEIVING', 'READY', 'RUNNING', 'HELD') AND ended_at IS NULL)
        OR (status IN ('FINISHED', 'BLOCKED') AND ended_at IS NOT NULL)
    );

CREATE UNIQUE INDEX uq_attempt_active ON import_attempt (job_id)
    WHERE ended_at IS NULL;
CREATE INDEX ix_attempt_wait ON import_attempt (accepted_at)
    WHERE status IN ('READY', 'RUNNING', 'HELD');

-- 3.11 실행별 결과
-- 성공 결과는 작업 단계에 따라 발급 대여소 번호와 비콘 상태 중 한 값만 기록한다.
ALTER TABLE import_result
    ADD CONSTRAINT fk_import_result_import_attempt FOREIGN KEY (job_id, resume_seq)
        REFERENCES import_attempt (job_id, resume_seq) ON DELETE RESTRICT,
    ADD CONSTRAINT fk_import_result_import_row FOREIGN KEY (job_id, row_no)
        REFERENCES import_row (job_id, row_no) ON DELETE RESTRICT,
    ADD CONSTRAINT fk_import_result_station FOREIGN KEY (issued_station_id)
        REFERENCES station (station_id) ON DELETE RESTRICT,
    ADD CONSTRAINT ck_result_issued CHECK (
        (status = 'SUCCEEDED' AND num_nonnulls(issued_station_id, beacon_status) = 1)
        OR (status <> 'SUCCEEDED' AND issued_station_id IS NULL AND beacon_status IS NULL)
    ),
    ADD CONSTRAINT ck_result_beacon CHECK (beacon_status IN ('UNINSTALLED', 'INSTALLED', 'REMOVED')),
    ADD CONSTRAINT ck_result_reason CHECK (
        (status IN ('PENDING', 'RUNNING', 'SUCCEEDED') AND failure_reason IS NULL)
        OR (status = 'HELD' AND failure_reason IS NOT NULL AND failure_reason = 'STN_ROW_HELD')
        OR (status = 'NOT_REGISTERED' AND failure_reason IS NOT NULL AND failure_reason = 'STN_WRITE_BLOCKED')
        OR (status = 'FAILED' AND failure_reason IS NOT NULL AND failure_reason IN (
            'STN_STATION_DUPLICATE', 'STN_AREA_MISMATCH', 'STN_BEACON_REGION_MISMATCH',
            'STN_BEACON_UNAVAILABLE', 'STN_MAPPING_TARGET_INVALID', 'STN_MAPPING_STATION_NOT_FOUND',
            'STN_LAST_BEACON_REQUIRED'
        ))
    ),
    ADD CONSTRAINT ck_result_status CHECK (
        (status IN ('PENDING', 'RUNNING', 'HELD') AND finished_at IS NULL)
        OR (status IN ('SUCCEEDED', 'FAILED', 'NOT_REGISTERED') AND finished_at IS NOT NULL)
    );

CREATE UNIQUE INDEX uq_result_station ON import_result (issued_station_id)
    WHERE issued_station_id IS NOT NULL;
CREATE UNIQUE INDEX uq_result_success ON import_result (job_id, row_no)
    WHERE status = 'SUCCEEDED';
CREATE INDEX ix_result_latest ON import_result (job_id, row_no, resume_seq DESC);

-- 3.12 미처리 통지
-- 누락·오류가 있는 지역 및 대여소 번호도 원문 그대로 보존한다.
ALTER TABLE deferred_event
    ADD CONSTRAINT ck_deferred_type CHECK (event_type IN ('EV-RNT-05', 'EV-RNT-09')),
    ADD CONSTRAINT ck_deferred_reason CHECK (failure_reason ~ '[^[:space:]]'),
    ADD CONSTRAINT ck_deferred_status CHECK (
        (status = 'PENDING' AND resolved_at IS NULL)
        OR (status IN ('APPLIED', 'SUPERSEDED', 'UNPROCESSABLE') AND resolved_at IS NOT NULL)
    );

CREATE INDEX ix_deferred_station ON deferred_event (reported_station_id, event_type, stock_revision)
    WHERE status = 'PENDING';

-- 3.13 지자체 사본
-- 실제 상태, 남아 있는 예약, 이름은 따로 도착하므로 묶음별로 누락 여부를 검사한다.
ALTER TABLE tenant_snapshot
    ADD CONSTRAINT ck_snapshot_singleton CHECK (singleton_key = 1),
    ADD CONSTRAINT ck_snapshot_status CHECK (
        current_status IN ('REGISTERED', 'READY', 'ACTIVE', 'PAUSED', 'ENDED')
    ),
    ADD CONSTRAINT ck_snapshot_scheduled_status CHECK (
        scheduled_status IN ('PAUSED', 'ENDED')
    ),
    ADD CONSTRAINT ck_snapshot_current CHECK (
        num_nonnulls(current_status, current_flags, applied_no, applied_at, latest_change_no) IN (0, 5)
        AND current_flags IS DISTINCT FROM 'null'::jsonb
    ),
    ADD CONSTRAINT ck_snapshot_order CHECK (applied_no <= latest_change_no),
    ADD CONSTRAINT ck_snapshot_numbers CHECK (
        applied_no BETWEEN 1 AND 9007199254740991 AND latest_change_no BETWEEN 1 AND 9007199254740991
        AND info_change_no BETWEEN 1 AND 9007199254740991
    ),
    ADD CONSTRAINT ck_snapshot_schedule_source CHECK (
        reservation_no IS NULL OR (current_status IS NOT NULL AND current_status <> 'ENDED')
    ),
    ADD CONSTRAINT ck_snapshot_reservation CHECK (
        num_nonnulls(reservation_no, scheduled_status, scheduled_flags, scheduled_at) IN (0, 4)
        AND (reservation_no IS NULL OR reservation_no BETWEEN 0 AND 9007199254740991)
        AND scheduled_flags IS DISTINCT FROM 'null'::jsonb
    ),
    ADD CONSTRAINT ck_snapshot_name CHECK ((region_name IS NULL) = (info_change_no IS NULL)),
    ADD CONSTRAINT ck_snapshot_conflict CHECK (NOT is_name_conflict OR region_name IS NOT NULL),
    ADD CONSTRAINT ck_snapshot_end CHECK (
        (current_status IS NOT DISTINCT FROM 'ENDED') = (ended_at IS NOT NULL)
        AND (ended_at IS NULL) = (blocked_at IS NULL)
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

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON admin_area
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON station
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON station_change
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON station_inventory
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON beacon
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON beacon_inspection
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON import_job
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON import_batch
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON import_row
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON import_attempt
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON import_result
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON deferred_event
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON tenant_snapshot
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON outbox_event
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON idempotency_key
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();

COMMIT;
