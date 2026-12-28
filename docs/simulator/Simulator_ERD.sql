-- 모두타 데이터베이스 설계안 · PostgreSQL
-- 사용법   새 DB 또는 비어 있는 대상 스키마에서 파일 전체를 단독으로 실행한다.
-- 주의     현재 운영 중인 DB의 변경 스크립트로 사용하지 않는다.
-- 범위     데이터 삭제, 계정 발급, 권한 부여, 외부 서비스 호출은 포함하지 않는다.
--          애플리케이션은 서비스 전용 계정(central_simulator_app)과 이 스키마만 사용한다.

BEGIN;

-- 모두타   /   Simulator · 시뮬레이터   /   central_simulator
-- 기준  Simulator_ERD.md · 공통 API·DB 규격 5·7·10장
-- 업무 17개, 공통 0개(없음). 다른 서비스의 번호는 참조값으로만 저장한다.
-- 같은 이름의 테이블이 이미 있으면 실패한다.

CREATE SCHEMA IF NOT EXISTS central_simulator;
SET LOCAL search_path TO central_simulator;

-- 01  업무 테이블

-- 3.1  자전거 한 대의 단말을 대신하는 기록. 단말 단위 처리의 잠금 대상
CREATE TABLE virtual_device (
    device_id                           varchar(40) NOT NULL,
    public_key                          bytea NOT NULL,
    key_fingerprint                     varchar(64) NOT NULL,
    private_key_enc                     bytea NOT NULL,
    enc_key_id                          varchar(20) NOT NULL,
    bike_no                             varchar(10),
    tenant_id                           varchar(3),
    linked_at                           timestamptz,
    lock_state                          varchar(10) DEFAULT 'LOCKED' NOT NULL,
    boot_no                             bigint DEFAULT 1 NOT NULL,
    booted_at                           timestamptz DEFAULT now() NOT NULL,
    last_event_seq                      bigint DEFAULT 0 NOT NULL,
    acked_seq                           bigint DEFAULT 0 NOT NULL,
    next_event_send_at                  timestamptz,
    next_report_at                      timestamptz,
    last_report_at                      timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_virtual_device PRIMARY KEY (device_id)
);
COMMENT ON TABLE virtual_device IS '자전거 한 대의 단말을 대신하는 기록. 단말 단위 처리의 잠금 대상';
COMMENT ON COLUMN virtual_device.device_id IS '가상 단말 번호. simulator가 발급(UUIDv7). 후보 번호(F-SIM-06)도 이 값에서 만듦 [F-SIM-01~11]';
COMMENT ON COLUMN virtual_device.public_key IS '단말 공개키(Ed25519, 32바이트). rental이 사건을 구별하는 값 [F-SIM-01·05·07~11]';
COMMENT ON COLUMN virtual_device.key_fingerprint IS '공개키의 SHA-256 소문자 16진수. 콘솔에 보이는 지문이고 자전거 사본과 잇는 값(Bike ERD device_binding.key_fingerprint와 같은 계산) [F-SIM-01·05·11]';
COMMENT ON COLUMN virtual_device.private_key_enc IS '암호화한 단말 개인키. 평문은 저장하지 않고 어떤 API도 돌려주지 않음(R-SIM-02) [F-SIM-01·07~10]';
COMMENT ON COLUMN virtual_device.enc_key_id IS '개인키, 단말 임시 개인키, 세션 키를 암호화한 배포 비밀값의 이름(v1). 비밀값을 바꿀 때 어느 값으로 풀지 가림 [F-SIM-01]';
COMMENT ON COLUMN virtual_device.bike_no IS '연결된 자전거 식별번호(001-000123). NULL이면 연결 대기 [F-SIM-01~11]';
COMMENT ON COLUMN virtual_device.tenant_id IS '연결된 자전거의 지자체 번호. 식별번호와 함께 넣고 함께 뗌 [F-SIM-02·05·10·11]';
COMMENT ON COLUMN virtual_device.linked_at IS '식별번호를 연결한 시각 [F-SIM-01·11]';
COMMENT ON COLUMN virtual_device.lock_state IS '잠금 상태(0.3) [F-SIM-02~05·07~10]';
COMMENT ON COLUMN virtual_device.boot_no IS '부팅 번호. 재부팅 재현마다 1 오름 [F-SIM-04·07~10]';
COMMENT ON COLUMN virtual_device.booted_at IS '마지막 부팅 시각. 경과 시간은 지금 시각과의 차로 계산하고 저장하지 않음 [F-SIM-04·07~10]';
COMMENT ON COLUMN virtual_device.last_event_seq IS '마지막으로 붙인 사건 순번. 단말마다 1부터(S1) [F-SIM-03·04·08·09]';
COMMENT ON COLUMN virtual_device.acked_seq IS 'rental이 돌려준 마지막 확인 순번. 여기까지의 미전송 사건은 지움 [F-SIM-03·05·08·10]';
COMMENT ON COLUMN virtual_device.next_event_send_at IS '미전송 사건을 다음에 보낼 시각(1분 간격). 보낼 것이 없거나 연결 대기면 NULL [F-SIM-03·04·08~11]';
COMMENT ON COLUMN virtual_device.next_report_at IS '다음 상태 보고 시각. 연결할 때 단말마다 10분 안에서 흩어 정함. 연결 대기면 NULL [F-SIM-10·11]';
COMMENT ON COLUMN virtual_device.last_report_at IS '마지막으로 rental이 받은 상태 보고의 시각 [F-SIM-05·10]';
COMMENT ON COLUMN virtual_device.created_at IS '생성 시각';
COMMENT ON COLUMN virtual_device.updated_at IS '최종 변경 시각';

-- 3.2  가상 단말이 지금 있는 곳과 최근 인식 비콘
CREATE TABLE virtual_location (
    device_id                           varchar(40) NOT NULL,
    location_type                       varchar(12) DEFAULT 'WAREHOUSE' NOT NULL,
    station_id                          varchar(40),
    latitude                            numeric(10,7),
    longitude                           numeric(10,7),
    move_from_latitude                  numeric(10,7),
    move_from_longitude                 numeric(10,7),
    move_to_type                        varchar(12),
    move_to_station_id                  varchar(40),
    move_to_latitude                    numeric(10,7),
    move_to_longitude                   numeric(10,7),
    move_started_at                     timestamptz,
    move_arrive_at                      timestamptz,
    is_lock_on_arrival                  boolean DEFAULT false NOT NULL,
    stopped_at                          timestamptz,
    own_beacon_id                       varchar(40),
    own_beacon_seen_at                  timestamptz,
    other_beacon_tenant_id              varchar(3),
    other_beacon_id                     varchar(40),
    other_beacon_seen_at                timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_virtual_location PRIMARY KEY (device_id)
);
COMMENT ON TABLE virtual_location IS '가상 단말이 지금 있는 곳과 최근 인식 비콘';
COMMENT ON COLUMN virtual_location.device_id IS '가상 단말 번호 [F-SIM-02·03·05·10·11]';
COMMENT ON COLUMN virtual_location.location_type IS '위치 종류(0.3) [F-SIM-02·03·05·10]';
COMMENT ON COLUMN virtual_location.station_id IS '놓인 대여소 번호. 대여소일 때만. 좌표는 대여소 사본에서 읽음 [F-SIM-02·03·10]';
COMMENT ON COLUMN virtual_location.latitude IS '차량·정비센터의 위도. ROOT가 넣지 않으면 직전 위치의 값을 옮겨 적음 [F-SIM-02·03·10]';
COMMENT ON COLUMN virtual_location.longitude IS '차량·정비센터의 경도 [F-SIM-02·03·10]';
COMMENT ON COLUMN virtual_location.move_from_latitude IS '출발 위도. 창고에서 떠나면 도착 좌표와 같게 넣음(안) [F-SIM-03·10]';
COMMENT ON COLUMN virtual_location.move_from_longitude IS '출발 경도 [F-SIM-03·10]';
COMMENT ON COLUMN virtual_location.move_to_type IS '도착 위치의 종류 [F-SIM-03]';
COMMENT ON COLUMN virtual_location.move_to_station_id IS '도착 대여소 번호. 도착 위치가 대여소일 때만 [F-SIM-03]';
COMMENT ON COLUMN virtual_location.move_to_latitude IS '도착 위도. 대여소면 그때의 대여소 사본 값 [F-SIM-03·10]';
COMMENT ON COLUMN virtual_location.move_to_longitude IS '도착 경도 [F-SIM-03·10]';
COMMENT ON COLUMN virtual_location.move_started_at IS '이동을 시작한 시각 [F-SIM-03·10]';
COMMENT ON COLUMN virtual_location.move_arrive_at IS '도착할 시각. 이동 중 좌표는 두 시각 사이를 나눠 계산하고 저장하지 않음 [F-SIM-03·10]';
COMMENT ON COLUMN virtual_location.is_lock_on_arrival IS '''옮긴 뒤 잠그기''에 이동 시간을 준 경우. 도착을 확정할 때 이어서 잠금(D-SIM-22) [F-SIM-03·10]';
COMMENT ON COLUMN virtual_location.stopped_at IS '지금 위치에 멈춘 시각. 잠금 GPS를 재기 시작하는 기준. 다시 움직이면 비움 [F-SIM-03]';
COMMENT ON COLUMN virtual_location.own_beacon_id IS '최근 인식한 자기 지자체 대표 비콘(S2) [F-SIM-03·10]';
COMMENT ON COLUMN virtual_location.own_beacon_seen_at IS '그 비콘의 인식 시각 [F-SIM-03·10]';
COMMENT ON COLUMN virtual_location.other_beacon_tenant_id IS '최근 인식한 다른 지자체 대표 비콘의 지자체 번호. 안내용 [F-SIM-03·10]';
COMMENT ON COLUMN virtual_location.other_beacon_id IS '그 비콘의 고정 식별번호 [F-SIM-03·10]';
COMMENT ON COLUMN virtual_location.other_beacon_seen_at IS '그 비콘의 인식 시각 [F-SIM-03·10]';
COMMENT ON COLUMN virtual_location.created_at IS '생성 시각';
COMMENT ON COLUMN virtual_location.updated_at IS '최종 변경 시각';

-- 3.3  가상 단말이 지금 들고 있는 대여 세션
CREATE TABLE device_session (
    device_id                           varchar(40) NOT NULL,
    rental_id                           varchar(40) NOT NULL,
    session_key_enc                     bytea,
    valid_seconds                       integer NOT NULL,
    received_at                         timestamptz NOT NULL,
    expires_at                          timestamptz NOT NULL,
    request_id                          varchar(40) NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_device_session PRIMARY KEY (device_id)
);
COMMENT ON TABLE device_session IS '가상 단말이 지금 들고 있는 대여 세션';
COMMENT ON COLUMN device_session.device_id IS '가상 단말 번호 [F-SIM-02~05·07~10]';
COMMENT ON COLUMN device_session.rental_id IS '대여 번호. 허가값에 담겨 옴 [F-SIM-03·08·09]';
COMMENT ON COLUMN device_session.session_key_enc IS '암호화한 세션 키. 재부팅 재현으로 버리면 NULL이고 대여 번호만 남음 [F-SIM-04·08·09]';
COMMENT ON COLUMN device_session.valid_seconds IS '세션 유효 시간(초). 허가값에 담겨 옴 [F-SIM-08·09]';
COMMENT ON COLUMN device_session.received_at IS '허가값을 받은 시각. 유효 시간을 세는 시작점 [F-SIM-08·09]';
COMMENT ON COLUMN device_session.expires_at IS '세션 키로 해제를 받아 주는 마지막 시각. 지나도 행은 남고 잠금 결과에 대여 번호를 계속 담음 [F-SIM-09]';
COMMENT ON COLUMN device_session.request_id IS '이 세션을 만든 허가값의 요청 번호. 대여 요청 번호 또는 임시잠금 해제 요청 번호. 세션 종료 증거의 requestId로 담음(D-SIM-28) [F-SIM-08·09]';
COMMENT ON COLUMN device_session.created_at IS '생성 시각';
COMMENT ON COLUMN device_session.updated_at IS '최종 변경 시각';

-- 3.4  요청 번호 하나에 낸 단말 난수와 그 해제 실행·결과
CREATE TABLE unlock_attempt (
    device_id                           varchar(40) NOT NULL,
    request_id                          varchar(40) NOT NULL,
    purpose                             varchar(16) NOT NULL,
    issue_no                            integer NOT NULL,
    nonce                               bytea,
    ephemeral_private_key_enc           bytea,
    nonce_issued_at                     timestamptz NOT NULL,
    nonce_expires_at                    timestamptz NOT NULL,
    boot_no                             bigint NOT NULL,
    status                              varchar(12) DEFAULT 'ISSUED' NOT NULL,
    rental_id                           varchar(40),
    executed_at                         timestamptz,
    exec_event_seq                      bigint,
    result                              varchar(16),
    result_event_seq                    bigint,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_unlock_attempt PRIMARY KEY (device_id, request_id)
);
COMMENT ON TABLE unlock_attempt IS '요청 번호 하나에 낸 단말 난수와 그 해제 실행·결과';
COMMENT ON COLUMN unlock_attempt.device_id IS '가상 단말 번호 [F-SIM-07·08·10]';
COMMENT ON COLUMN unlock_attempt.request_id IS '요청 번호. 허가 토큰에 담겨 옴. 용도에 따라 대여 요청 번호 또는 임시잠금 해제 요청 번호 [F-SIM-07·08·10]';
COMMENT ON COLUMN unlock_attempt.purpose IS '허가 토큰의 용도. 상태 확인 용도는 난수를 내지 않아 행을 만들지 않음 [F-SIM-07·08]';
COMMENT ON COLUMN unlock_attempt.issue_no IS '난수를 낸 허가 토큰의 발급 번호. 단말 응답에는 이번에 받은 토큰의 값을 담음 [F-SIM-07]';
COMMENT ON COLUMN unlock_attempt.nonce IS '단말 난수. 해제를 실행하거나 재부팅으로 버리면 NULL [F-SIM-07·08]';
COMMENT ON COLUMN unlock_attempt.ephemeral_private_key_enc IS '암호화한 단말 임시 개인키. 난수와 함께 만들고 함께 버림 [F-SIM-07·08]';
COMMENT ON COLUMN unlock_attempt.nonce_issued_at IS '난수를 낸 시각 [F-SIM-07·08]';
COMMENT ON COLUMN unlock_attempt.nonce_expires_at IS '난수 유효시간 끝(낸 시각 + 10초) [F-SIM-08]';
COMMENT ON COLUMN unlock_attempt.boot_no IS '난수를 낸 때의 부팅 번호 [F-SIM-07·08]';
COMMENT ON COLUMN unlock_attempt.status IS '진행 상태 [F-SIM-07·08·10]';
COMMENT ON COLUMN unlock_attempt.rental_id IS '허가값의 대여 번호. 해제를 실행한 행에만 [F-SIM-08·10]';
COMMENT ON COLUMN unlock_attempt.executed_at IS '해제를 실행한 시각 [F-SIM-08·10]';
COMMENT ON COLUMN unlock_attempt.exec_event_seq IS '해제 실행 사건의 순번 [F-SIM-08]';
COMMENT ON COLUMN unlock_attempt.result IS '해제 결과. 실행했는데 NULL이면 결과 없음 [F-SIM-08·10]';
COMMENT ON COLUMN unlock_attempt.result_event_seq IS '해제 결과 사건의 순번 [F-SIM-08]';
COMMENT ON COLUMN unlock_attempt.created_at IS '생성 시각';
COMMENT ON COLUMN unlock_attempt.updated_at IS '최종 변경 시각';

-- 3.5  세션 키 요청에서 실행한 요청 증명과 그때 돌려준 증거
CREATE TABLE session_request (
    device_id                           varchar(40) NOT NULL,
    rental_id                           varchar(40) NOT NULL,
    proof_nonce                         bytea NOT NULL,
    request_type                        varchar(16) NOT NULL,
    proof_tag                           bytea NOT NULL,
    evidence_body                       bytea NOT NULL,
    evidence_signature                  bytea NOT NULL,
    executed_at                         timestamptz NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_session_request PRIMARY KEY (device_id, rental_id, proof_nonce)
);
COMMENT ON TABLE session_request IS '세션 키 요청에서 실행한 요청 증명과 그때 돌려준 증거';
COMMENT ON COLUMN session_request.device_id IS '가상 단말 번호 [F-SIM-09]';
COMMENT ON COLUMN session_request.rental_id IS '요청에 담긴 대여 번호. 그 세션의 요청임을 가림 [F-SIM-09]';
COMMENT ON COLUMN session_request.proof_nonce IS '요청 증명 proof의 앞 16바이트. 앱이 새 요청마다 만든 난수 [F-SIM-09]';
COMMENT ON COLUMN session_request.request_type IS '요청 종류. 잠금 결과 받기는 상태를 바꾸지 않아 남기지 않음 [F-SIM-09]';
COMMENT ON COLUMN session_request.proof_tag IS '요청 증명의 뒤 32바이트(HMAC-SHA-256). 처음 받을 때 세션 키로 확인한 값 [F-SIM-09]';
COMMENT ON COLUMN session_request.evidence_body IS '돌려준 증거의 서명 대상 원문. 임시잠금 해제 사건 또는 세션 종료 증거(단말 응답) [F-SIM-09]';
COMMENT ON COLUMN session_request.evidence_signature IS '그 증거의 단말 서명(64바이트) [F-SIM-09]';
COMMENT ON COLUMN session_request.executed_at IS '요청을 실행한 시각 [F-SIM-09]';
COMMENT ON COLUMN session_request.created_at IS '생성 시각';
COMMENT ON COLUMN session_request.updated_at IS '최종 변경 시각';

-- 3.6  rental의 확인 순번을 아직 받지 못한 사건 기록
CREATE TABLE pending_event (
    device_id                           varchar(40) NOT NULL,
    event_seq                           bigint NOT NULL,
    tenant_id                           varchar(3) NOT NULL,
    event_type                          varchar(16) NOT NULL,
    rental_id                           varchar(40),
    request_id                          varchar(40),
    boot_no                             bigint NOT NULL,
    elapsed_ms                          bigint NOT NULL,
    signed_body                         bytea NOT NULL,
    signature                           bytea NOT NULL,
    occurred_at                         timestamptz NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_pending_event PRIMARY KEY (device_id, event_seq)
);
COMMENT ON TABLE pending_event IS 'rental의 확인 순번을 아직 받지 못한 사건 기록';
COMMENT ON COLUMN pending_event.device_id IS '가상 단말 번호 [F-SIM-03·04·05·07~11]';
COMMENT ON COLUMN pending_event.event_seq IS '사건 순번. 단말마다 1부터 [F-SIM-03·08·09]';
COMMENT ON COLUMN pending_event.tenant_id IS '사건이 생긴 때에 연결된 지자체 번호. 이 지자체의 rental에만 보냄 [F-SIM-03·07~11]';
COMMENT ON COLUMN pending_event.event_type IS '사건 종류 [F-SIM-03·08·09]';
COMMENT ON COLUMN pending_event.rental_id IS '대여 번호. 대여 없이 잠근 잠금 결과는 NULL [F-SIM-03·08·09]';
COMMENT ON COLUMN pending_event.request_id IS '요청 번호. 해제 실행·해제 결과에만 [F-SIM-08]';
COMMENT ON COLUMN pending_event.boot_no IS '사건 당시의 부팅 번호 [F-SIM-03·08·09]';
COMMENT ON COLUMN pending_event.elapsed_ms IS '사건 당시의 부팅 후 경과 시간(밀리초) [F-SIM-03·08·09]';
COMMENT ON COLUMN pending_event.signed_body IS '서명한 사건 원문. 다시 보낼 때 같은 바이트를 보냄 [F-SIM-03·07~10]';
COMMENT ON COLUMN pending_event.signature IS '단말 서명(Ed25519, 64바이트). 서명 불일치 재현이면 다른 키로 만든 값 [F-SIM-03·07~10]';
COMMENT ON COLUMN pending_event.occurred_at IS '사건이 일어난 시각. 콘솔 표시용이고 rental에는 보내지 않음 [F-SIM-05]';
COMMENT ON COLUMN pending_event.created_at IS '생성 시각';
COMMENT ON COLUMN pending_event.updated_at IS '최종 변경 시각';

-- 3.7  가상 단말의 마지막 잠금 결과
CREATE TABLE lock_result (
    device_id                           varchar(40) NOT NULL,
    event_seq                           bigint NOT NULL,
    locked_at                           timestamptz NOT NULL,
    is_fully_locked                     boolean NOT NULL,
    rental_id                           varchar(40),
    own_beacon_id                       varchar(40),
    other_beacon_tenant_id              varchar(3),
    other_beacon_id                     varchar(40),
    signed_body                         bytea NOT NULL,
    signature                           bytea NOT NULL,
    verify_key_enc                      bytea,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_lock_result PRIMARY KEY (device_id)
);
COMMENT ON TABLE lock_result IS '가상 단말의 마지막 잠금 결과';
COMMENT ON COLUMN lock_result.device_id IS '가상 단말 번호 [F-SIM-03·07·09]';
COMMENT ON COLUMN lock_result.event_seq IS '이 잠금 결과의 사건 순번 [F-SIM-03·09]';
COMMENT ON COLUMN lock_result.locked_at IS '레버를 잠근 시각 [F-SIM-03]';
COMMENT ON COLUMN lock_result.is_fully_locked IS '완전히 잠겼는지. 레버 덜 잠김 재현이면 false [F-SIM-03]';
COMMENT ON COLUMN lock_result.rental_id IS '잠글 때 세션에 있던 대여 번호 [F-SIM-03·09]';
COMMENT ON COLUMN lock_result.own_beacon_id IS '반납 판정용 자기 지자체 대표 비콘. 인식하지 못했으면 NULL [F-SIM-03]';
COMMENT ON COLUMN lock_result.other_beacon_tenant_id IS '안내용 다른 지자체 대표 비콘의 지자체 번호 [F-SIM-03]';
COMMENT ON COLUMN lock_result.other_beacon_id IS '그 비콘의 고정 식별번호 [F-SIM-03]';
COMMENT ON COLUMN lock_result.signed_body IS '서명한 잠금 결과 원문. 재전송과 보조 반납 확인이 같은 바이트를 씀 [F-SIM-03·09]';
COMMENT ON COLUMN lock_result.signature IS '단말 서명(64바이트) [F-SIM-03·09]';
COMMENT ON COLUMN lock_result.verify_key_enc IS '이 잠금 결과를 받아 갈 수 있는 세션 키(암호화). 해제·세션 종료에는 쓰지 못함 [F-SIM-09]';
COMMENT ON COLUMN lock_result.created_at IS '생성 시각';
COMMENT ON COLUMN lock_result.updated_at IS '최종 변경 시각';

-- 3.8  마지막 잠금 결과에 담은 GPS 위치 하나
CREATE TABLE lock_gps_point (
    device_id                           varchar(40) NOT NULL,
    point_seq                           integer NOT NULL,
    latitude                            numeric(10,7) NOT NULL,
    longitude                           numeric(10,7) NOT NULL,
    h_accuracy_m                        numeric(7,2) NOT NULL,
    measured_at                         timestamptz NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_lock_gps_point PRIMARY KEY (device_id, point_seq)
);
COMMENT ON TABLE lock_gps_point IS '마지막 잠금 결과에 담은 GPS 위치 하나';
COMMENT ON COLUMN lock_gps_point.device_id IS '가상 단말 번호 [F-SIM-03·09]';
COMMENT ON COLUMN lock_gps_point.point_seq IS '잰 순서. 1이 가장 먼저 잰 것 [F-SIM-03]';
COMMENT ON COLUMN lock_gps_point.latitude IS '위도 [F-SIM-03]';
COMMENT ON COLUMN lock_gps_point.longitude IS '경도 [F-SIM-03]';
COMMENT ON COLUMN lock_gps_point.h_accuracy_m IS '수평 오차(m) [F-SIM-03]';
COMMENT ON COLUMN lock_gps_point.measured_at IS '잰 시각 [F-SIM-03]';
COMMENT ON COLUMN lock_gps_point.created_at IS '생성 시각';
COMMENT ON COLUMN lock_gps_point.updated_at IS '최종 변경 시각';

-- 3.9  bike가 보낸 자전거의 현재 단말 공개키 사본
CREATE TABLE bike_copy (
    bike_no                             varchar(10) NOT NULL,
    tenant_id                           varchar(3) NOT NULL,
    key_fingerprint                     varchar(64),
    bike_version                        bigint NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_bike_copy PRIMARY KEY (bike_no)
);
COMMENT ON TABLE bike_copy IS 'bike가 보낸 자전거의 현재 단말 공개키 사본';
COMMENT ON COLUMN bike_copy.bike_no IS '자전거 식별번호. bike가 발급 [F-SIM-01·11]';
COMMENT ON COLUMN bike_copy.tenant_id IS '소속 지자체 번호 [F-SIM-01·11]';
COMMENT ON COLUMN bike_copy.key_fingerprint IS 'EV-BIK-01의 ''현재'' 공개키의 SHA-256. 공개키가 비어 오면 NULL. ''이전'' 공개키는 저장하지 않음 [F-SIM-01·11]';
COMMENT ON COLUMN bike_copy.bike_version IS '반영한 자전거 버전 [F-SIM-11]';
COMMENT ON COLUMN bike_copy.created_at IS '생성 시각';
COMMENT ON COLUMN bike_copy.updated_at IS '최종 변경 시각';

-- 3.10  station이 보낸 대여소 사본
CREATE TABLE station_copy (
    station_id                          varchar(40) NOT NULL,
    tenant_id                           varchar(3) NOT NULL,
    latitude                            numeric(10,7) NOT NULL,
    longitude                           numeric(10,7) NOT NULL,
    status                              varchar(24) NOT NULL,
    capacity                            integer NOT NULL,
    station_version                     bigint NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_station_copy PRIMARY KEY (station_id)
);
COMMENT ON TABLE station_copy IS 'station이 보낸 대여소 사본';
COMMENT ON COLUMN station_copy.station_id IS '대여소 번호. station이 발급 [F-SIM-02·03·10·11]';
COMMENT ON COLUMN station_copy.tenant_id IS '소속 지자체 번호 [F-SIM-02·11]';
COMMENT ON COLUMN station_copy.latitude IS '위도 [F-SIM-02·03·10·11]';
COMMENT ON COLUMN station_copy.longitude IS '경도 [F-SIM-02·03·10·11]';
COMMENT ON COLUMN station_copy.status IS '운영 상태. station의 코드 그대로 [F-SIM-02·11]';
COMMENT ON COLUMN station_copy.capacity IS '거치대 수 [F-SIM-02·11]';
COMMENT ON COLUMN station_copy.station_version IS '반영한 대여소 버전 [F-SIM-11]';
COMMENT ON COLUMN station_copy.created_at IS '생성 시각';
COMMENT ON COLUMN station_copy.updated_at IS '최종 변경 시각';

-- 3.11  대여소에 설치된 비콘 하나를 대신하는 기록
CREATE TABLE virtual_beacon (
    beacon_id                           varchar(40) NOT NULL,
    tenant_id                           varchar(3) NOT NULL,
    station_id                          varchar(40) NOT NULL,
    status                              varchar(10) DEFAULT 'INSTALLED' NOT NULL,
    station_version                     bigint NOT NULL,
    removed_at                          timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_virtual_beacon PRIMARY KEY (beacon_id)
);
COMMENT ON TABLE virtual_beacon IS '대여소에 설치된 비콘 하나를 대신하는 기록';
COMMENT ON COLUMN virtual_beacon.beacon_id IS '고정 비콘 식별번호. station의 값(지자체 번호로 시작) [F-SIM-03·04·05·10·11]';
COMMENT ON COLUMN virtual_beacon.tenant_id IS '광고하는 지자체 번호 [F-SIM-03·10·11]';
COMMENT ON COLUMN virtual_beacon.station_id IS '설치 대여소 번호. 철거 뒤에도 마지막 대여소를 남김 [F-SIM-03·05·10·11]';
COMMENT ON COLUMN virtual_beacon.status IS '설치 상태 [F-SIM-03·10·11]';
COMMENT ON COLUMN virtual_beacon.station_version IS '이 상태를 정한 대여소 버전 [F-SIM-11]';
COMMENT ON COLUMN virtual_beacon.removed_at IS '철거를 반영한 시각 [F-SIM-11]';
COMMENT ON COLUMN virtual_beacon.created_at IS '생성 시각';
COMMENT ON COLUMN virtual_beacon.updated_at IS '최종 변경 시각';

-- 3.12  지자체별 사본 대조의 다음 실행 시각과 결과
CREATE TABLE copy_sync (
    tenant_id                           varchar(3) NOT NULL,
    source                              varchar(10) NOT NULL,
    next_sync_at                        timestamptz NOT NULL,
    last_synced_at                      timestamptz,
    fail_count                          integer DEFAULT 0 NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_copy_sync PRIMARY KEY (tenant_id, source)
);
COMMENT ON TABLE copy_sync IS '지자체별 사본 대조의 다음 실행 시각과 결과';
COMMENT ON COLUMN copy_sync.tenant_id IS '지자체 번호 [F-SIM-11]';
COMMENT ON COLUMN copy_sync.source IS '대조할 원본 [F-SIM-11]';
COMMENT ON COLUMN copy_sync.next_sync_at IS '다음 대조 시각. 02:00부터 지자체별로 나눈 시각(안). 응답이 없으면 1시간(안) 뒤 [F-SIM-11]';
COMMENT ON COLUMN copy_sync.last_synced_at IS '마지막으로 대조를 끝낸 시각 [F-SIM-05·11]';
COMMENT ON COLUMN copy_sync.fail_count IS '이어진 무응답 횟수. 대조를 끝내면 0 [F-SIM-11]';
COMMENT ON COLUMN copy_sync.created_at IS '생성 시각';
COMMENT ON COLUMN copy_sync.updated_at IS '최종 변경 시각';

-- 3.13  지자체마다 그 지자체의 가상 단말이 쓰는 지역 rental의 공개키
CREATE TABLE server_key (
    tenant_id                           varchar(3) NOT NULL,
    key_use                             varchar(10) NOT NULL,
    key_id                              varchar(40) NOT NULL,
    public_key                          bytea NOT NULL,
    registered_by                       varchar(40) NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_server_key PRIMARY KEY (tenant_id, key_use, key_id)
);
COMMENT ON TABLE server_key IS '지자체마다 그 지자체의 가상 단말이 쓰는 지역 rental의 공개키';
COMMENT ON COLUMN server_key.tenant_id IS '이 키를 쓰는 지역 rental의 지자체 번호 [F-SIM-01·05·07~09]';
COMMENT ON COLUMN server_key.key_use IS '키의 쓰임 [F-SIM-01·07~09]';
COMMENT ON COLUMN server_key.key_id IS '서버 키 ID. 허가 토큰과 허가값에 담겨 옴. 봉인 공개키는 SEAL로 고정 [F-SIM-01·07·08]';
COMMENT ON COLUMN server_key.public_key IS '공개키 32바이트(서명은 Ed25519, 봉인은 X25519) [F-SIM-01·07~09]';
COMMENT ON COLUMN server_key.registered_by IS '넣은 ROOT의 계정 번호 [F-SIM-01]';
COMMENT ON COLUMN server_key.created_at IS '생성 시각';
COMMENT ON COLUMN server_key.updated_at IS '최종 변경 시각';

-- 3.14  가상 단말·가상 비콘·결제 시뮬레이터에 켜 둔 이상 상황
CREATE TABLE anomaly_setting (
    target_type                         varchar(10) NOT NULL,
    target_id                           varchar(40) NOT NULL,
    anomaly_type                        varchar(24) NOT NULL,
    turned_on_at                        timestamptz DEFAULT now() NOT NULL,
    turned_on_by                        varchar(40) NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_anomaly_setting PRIMARY KEY (target_type, target_id, anomaly_type)
);
COMMENT ON TABLE anomaly_setting IS '가상 단말·가상 비콘·결제 시뮬레이터에 켜 둔 이상 상황';
COMMENT ON COLUMN anomaly_setting.target_type IS '대상 종류 [F-SIM-04·05]';
COMMENT ON COLUMN anomaly_setting.target_id IS '가상 단말 번호 또는 고정 비콘 식별번호. 결제 시뮬레이터는 PG [F-SIM-04·05]';
COMMENT ON COLUMN anomaly_setting.anomaly_type IS '재현 종류(R-SIM-06) [F-SIM-03~10·12·13]';
COMMENT ON COLUMN anomaly_setting.turned_on_at IS '켠 시각 [F-SIM-04·05]';
COMMENT ON COLUMN anomaly_setting.turned_on_by IS '켠 ROOT의 계정 번호 [F-SIM-04]';
COMMENT ON COLUMN anomaly_setting.created_at IS '생성 시각';
COMMENT ON COLUMN anomaly_setting.updated_at IS '최종 변경 시각';

-- 3.15  결제 시뮬레이터가 받은 승인 요청과 결과
CREATE TABLE mock_payment (
    payment_id                          varchar(40) NOT NULL,
    amount                              integer NOT NULL,
    mock_card                           varchar(40) NOT NULL,
    result                              varchar(10) NOT NULL,
    is_responded                        boolean NOT NULL,
    requested_at                        timestamptz NOT NULL,
    visible_at                          timestamptz NOT NULL,
    canceled_total                      integer DEFAULT 0 NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_mock_payment PRIMARY KEY (payment_id)
);
COMMENT ON TABLE mock_payment IS '결제 시뮬레이터가 받은 승인 요청과 결과';
COMMENT ON COLUMN mock_payment.payment_id IS '결제 번호. payment가 발급. 승인의 멱등 키 [F-SIM-05·12·13]';
COMMENT ON COLUMN mock_payment.amount IS '승인액(원). payment의 카드 결제액 [F-SIM-12]';
COMMENT ON COLUMN mock_payment.mock_card IS '모의 카드. payment가 넘긴 값 그대로(D-SIM-21) [F-SIM-05·12]';
COMMENT ON COLUMN mock_payment.result IS '승인 결과 [F-SIM-05·12·13]';
COMMENT ON COLUMN mock_payment.is_responded IS '승인 요청에 답했는지. 응답 없음·늦은 승인 카드는 false [F-SIM-12]';
COMMENT ON COLUMN mock_payment.requested_at IS '승인 요청을 받은 시각. 콘솔의 처리 시각 [F-SIM-05·12]';
COMMENT ON COLUMN mock_payment.visible_at IS '거래 조회에 보이기 시작하는 시각. 늦은 승인 카드만 요청 뒤 5분(안), 나머지는 요청 시각 [F-SIM-13]';
COMMENT ON COLUMN mock_payment.canceled_total IS '취소됨 누계(원) [F-SIM-12]';
COMMENT ON COLUMN mock_payment.created_at IS '생성 시각';
COMMENT ON COLUMN mock_payment.updated_at IS '최종 변경 시각';

-- 3.16  결제 시뮬레이터가 받은 취소 요청과 결과
CREATE TABLE mock_cancel (
    refund_id                           varchar(40) NOT NULL,
    payment_id                          varchar(40) NOT NULL,
    cancel_amount                       integer NOT NULL,
    result                              varchar(16) NOT NULL,
    decline_reason                      varchar(16),
    is_responded                        boolean NOT NULL,
    processed_at                        timestamptz NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_mock_cancel PRIMARY KEY (refund_id)
);
COMMENT ON TABLE mock_cancel IS '결제 시뮬레이터가 받은 취소 요청과 결과';
COMMENT ON COLUMN mock_cancel.refund_id IS '환불 번호. payment가 발급. 취소의 멱등 키 [F-SIM-05·12·13]';
COMMENT ON COLUMN mock_cancel.payment_id IS '결제 번호. 기록이 없는 결제의 취소도 거절로 남기므로 FK를 걸지 않음 [F-SIM-05·12]';
COMMENT ON COLUMN mock_cancel.cancel_amount IS '취소액(원) [F-SIM-05·12]';
COMMENT ON COLUMN mock_cancel.result IS '취소 결과 [F-SIM-05·12·13]';
COMMENT ON COLUMN mock_cancel.decline_reason IS '취소 거절의 이유 [F-SIM-05·12]';
COMMENT ON COLUMN mock_cancel.is_responded IS '취소 요청에 답했는지. 취소 응답 없음 재현이면 false [F-SIM-12]';
COMMENT ON COLUMN mock_cancel.processed_at IS '처리 시각 [F-SIM-05·12·13]';
COMMENT ON COLUMN mock_cancel.created_at IS '생성 시각';
COMMENT ON COLUMN mock_cancel.updated_at IS '최종 변경 시각';

-- 3.17  ROOT가 시뮬레이터 콘솔에서 한 조작
CREATE TABLE console_action (
    action_id                           bigint GENERATED ALWAYS AS IDENTITY NOT NULL,
    operator_id                         varchar(40) NOT NULL,
    action_type                         varchar(20) NOT NULL,
    target_type                         varchar(10) NOT NULL,
    target_id                           varchar(40),
    bike_no                             varchar(10),
    detail                              jsonb,
    acted_at                            timestamptz DEFAULT now() NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_console_action PRIMARY KEY (action_id)
);
COMMENT ON TABLE console_action IS 'ROOT가 시뮬레이터 콘솔에서 한 조작';
COMMENT ON COLUMN console_action.action_id IS '기록 순번. 밖에 내보내지 않는 내부 번호 [F-SIM-05]';
COMMENT ON COLUMN console_action.operator_id IS '조작한 ROOT의 계정 번호. Gateway가 넘긴 값 [F-SIM-01~05]';
COMMENT ON COLUMN console_action.action_type IS '조작 종류 [F-SIM-01~05]';
COMMENT ON COLUMN console_action.target_type IS '대상 종류 [F-SIM-01~05]';
COMMENT ON COLUMN console_action.target_id IS '가상 단말 번호, 고정 비콘 식별번호, 지자체 번호. 파일 적재·결제 시뮬레이터는 NULL [F-SIM-01~05]';
COMMENT ON COLUMN console_action.bike_no IS '조작 당시 그 가상 단말에 연결돼 있던 자전거 식별번호 [F-SIM-02~05]';
COMMENT ON COLUMN console_action.detail IS '조작 내용과 결과(놓을 곳, 도착 위치, 재현 종류, 적재·연결·실패 수 등). 개인키와 세션 키는 넣지 않음 [F-SIM-01~05]';
COMMENT ON COLUMN console_action.acted_at IS '조작 시각 [F-SIM-01~05]';
COMMENT ON COLUMN console_action.created_at IS '생성 시각';
COMMENT ON COLUMN console_action.updated_at IS '최종 변경 시각';

-- 02  유일 제약과 검사 제약

-- virtual_device
ALTER TABLE virtual_device
    ADD CONSTRAINT uq_vdev_fingerprint UNIQUE (key_fingerprint);  -- 같은 공개키를 두 번 적재하지 못함. 두 pod가 같은 파일을 동시에 올려도 한쪽 전체가 실패
CREATE UNIQUE INDEX uq_vdev_bike ON virtual_device (bike_no)
    WHERE bike_no IS NOT NULL;  -- 자전거 한 대에 가상 단말 하나. 단말 교체 때 이전 단말에서 떼지 않고는 새 단말에 넣을 수 없음
ALTER TABLE virtual_device
    ADD CONSTRAINT ck_vdev_key CHECK (
        octet_length(public_key) = 32 AND key_fingerprint ~ '^[0-9a-f]{64}$' AND octet_length(private_key_enc) > 32
    );  -- 공개키 길이와 지문 형식. 평문 개인키(32바이트)가 그대로 들어가지 않음
ALTER TABLE virtual_device
    ADD CONSTRAINT ck_vdev_link CHECK (
        (bike_no IS NULL AND tenant_id IS NULL AND linked_at IS NULL) OR (bike_no IS NOT NULL AND tenant_id IS NOT NULL AND linked_at IS NOT NULL AND bike_no ~ '^[0-9]{3}-[0-9]{6}$' AND tenant_id = left(bike_no, 3))
    );  -- 식별번호·지자체 번호·연결 시각은 함께 있거나 함께 없음. 식별번호 앞 세 자리가 지자체 번호
ALTER TABLE virtual_device
    ADD CONSTRAINT ck_vdev_lock CHECK (
        lock_state IN ('LOCKED','OPEN')
    );  -- 허용된 잠금 상태만 저장
ALTER TABLE virtual_device
    ADD CONSTRAINT ck_vdev_seq CHECK (
        boot_no >= 1 AND acked_seq >= 0 AND acked_seq <= last_event_seq
    );  -- 확인 순번이 붙인 순번을 넘지 않음
ALTER TABLE virtual_device
    ADD CONSTRAINT ck_vdev_unlinked CHECK (
        bike_no IS NOT NULL OR (next_report_at IS NULL AND next_event_send_at IS NULL)
    );  -- 연결 대기 단말은 rental에 아무것도 보내지 않음

-- virtual_location
ALTER TABLE virtual_location
    ADD CONSTRAINT ck_vloc_type CHECK (
        location_type IN ('WAREHOUSE','STATION','MOVING','VEHICLE','CENTER','STREET')
    );  -- 위치 종류 여섯 가지만 저장
ALTER TABLE virtual_location
    ADD CONSTRAINT ck_vloc_station CHECK (
        (location_type = 'STATION') = (station_id IS NOT NULL)
    );  -- 대여소일 때만, 그리고 대여소면 반드시 대여소 번호가 있음
ALTER TABLE virtual_location
    ADD CONSTRAINT ck_vloc_coord CHECK (
        (location_type IN ('VEHICLE','CENTER','STREET') OR (latitude IS NULL AND longitude IS NULL)) AND (location_type <> 'STREET' OR latitude IS NOT NULL) AND (latitude IS NULL OR latitude BETWEEN -90 AND 90) AND (longitude IS NULL OR longitude BETWEEN -180 AND 180) AND (latitude IS NULL) = (longitude IS NULL)
    );  -- 창고는 좌표가 없고 대여소·이동 중은 다른 컬럼에서 읽음. 위도·경도는 함께 있고 범위 안
ALTER TABLE virtual_location
    ADD CONSTRAINT ck_vloc_move CHECK (
        (location_type = 'MOVING' AND move_started_at IS NOT NULL AND move_arrive_at IS NOT NULL AND move_arrive_at >= move_started_at AND move_to_type IS NOT NULL AND move_from_latitude IS NOT NULL AND move_from_longitude IS NOT NULL AND move_to_latitude IS NOT NULL AND move_to_longitude IS NOT NULL) OR (location_type <> 'MOVING' AND move_started_at IS NULL AND move_arrive_at IS NULL AND move_to_type IS NULL AND move_to_station_id IS NULL AND move_from_latitude IS NULL AND move_from_longitude IS NULL AND move_to_latitude IS NULL AND move_to_longitude IS NULL AND NOT is_lock_on_arrival)
    );  -- 이동 기록은 이동 중일 때만, 그리고 빠짐없이 있음
ALTER TABLE virtual_location
    ADD CONSTRAINT ck_vloc_move_to CHECK (
        (move_to_type IS NULL OR move_to_type IN ('STATION','VEHICLE','CENTER','POINT')) AND (move_to_type IS NOT DISTINCT FROM 'STATION') = (move_to_station_id IS NOT NULL) AND (move_from_latitude IS NULL OR move_from_latitude BETWEEN -90 AND 90) AND (move_from_longitude IS NULL OR move_from_longitude BETWEEN -180 AND 180) AND (move_from_latitude IS NULL) = (move_from_longitude IS NULL) AND (move_to_latitude IS NULL OR move_to_latitude BETWEEN -90 AND 90) AND (move_to_longitude IS NULL OR move_to_longitude BETWEEN -180 AND 180) AND (move_to_latitude IS NULL) = (move_to_longitude IS NULL)
    );  -- 도착 위치의 종류와 좌표 범위. 도착이 대여소일 때만 도착 대여소 번호가 있음
ALTER TABLE virtual_location
    ADD CONSTRAINT ck_vloc_beacon CHECK (
        (location_type = 'STATION' OR (own_beacon_id IS NULL AND other_beacon_id IS NULL)) AND (own_beacon_id IS NULL) = (own_beacon_seen_at IS NULL) AND (other_beacon_id IS NULL) = (other_beacon_seen_at IS NULL) AND (other_beacon_id IS NULL) = (other_beacon_tenant_id IS NULL) AND (other_beacon_tenant_id IS NULL OR other_beacon_tenant_id ~ '^[0-9]{3}$')
    );  -- 대여소를 떠나면 최근 인식 비콘이 남지 않음. 비콘과 인식 시각은 함께 있음

-- device_session
ALTER TABLE device_session
    ADD CONSTRAINT ck_sess_valid CHECK (
        valid_seconds > 0 AND expires_at > received_at
    );  -- 유효 시간은 양수

-- unlock_attempt
ALTER TABLE unlock_attempt
    ADD CONSTRAINT ck_unlock_status CHECK (
        status IN ('ISSUED','EXECUTED','DISCARDED') AND purpose IN ('RENT','TEMP_UNLOCK')
    );  -- 허용된 상태와 용도만 저장
ALTER TABLE unlock_attempt
    ADD CONSTRAINT ck_unlock_nonce CHECK (
        (status = 'ISSUED') = (nonce IS NOT NULL) AND nonce_expires_at > nonce_issued_at AND (nonce IS NULL OR octet_length(nonce) BETWEEN 16 AND 64)
    );  -- 쓸 수 있는 난수는 발급 상태에만 있음. 실행하거나 버린 난수는 남기지 않음
ALTER TABLE unlock_attempt
    ADD CONSTRAINT ck_unlock_ephemeral CHECK (
        (nonce IS NULL) = (ephemeral_private_key_enc IS NULL) AND (ephemeral_private_key_enc IS NULL OR octet_length(ephemeral_private_key_enc) > 32)
    );  -- D-SIM-30 임시 개인키는 난수와 함께 있고 함께 지워짐. 평문 개인키는 저장하지 않음
ALTER TABLE unlock_attempt
    ADD CONSTRAINT ck_unlock_issue_no CHECK (
        issue_no > 0
    );  -- 발급 번호는 양수
ALTER TABLE unlock_attempt
    ADD CONSTRAINT ck_unlock_exec CHECK (
        (status = 'EXECUTED') = (executed_at IS NOT NULL) AND (status = 'EXECUTED') = (rental_id IS NOT NULL) AND (status = 'EXECUTED') = (exec_event_seq IS NOT NULL)
    );  -- 해제를 실행한 행에만 실행 시각·대여 번호·사건 순번이 있음
ALTER TABLE unlock_attempt
    ADD CONSTRAINT ck_unlock_result CHECK (
        (result IS NULL AND result_event_seq IS NULL) OR (result IS NOT NULL AND result_event_seq IS NOT NULL AND status = 'EXECUTED' AND result IN ('OPEN_CONFIRMED','SENSOR_ERROR'))
    );  -- 결과는 실행한 행에만 있고 두 값 중 하나

-- session_request
ALTER TABLE session_request
    ADD CONSTRAINT ck_sreq_proof CHECK (
        request_type IN ('TEMP_UNLOCK','SESSION_END') AND octet_length(proof_nonce) = 16 AND octet_length(proof_tag) = 32
    );  -- 실행하는 요청 두 가지만 남김. 난수 16바이트, 태그 32바이트
ALTER TABLE session_request
    ADD CONSTRAINT ck_sreq_sign CHECK (
        octet_length(evidence_signature) = 64 AND octet_length(evidence_body) > 0
    );  -- 서명 길이

-- pending_event
ALTER TABLE pending_event
    ADD CONSTRAINT ck_pevt_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식
ALTER TABLE pending_event
    ADD CONSTRAINT ck_pevt_type CHECK (
        event_seq >= 1 AND boot_no >= 1 AND elapsed_ms >= 0 AND event_type IN ('UNLOCK_EXEC','UNLOCK_RESULT','TEMP_UNLOCK','LOCK_RESULT','SESSION_END')
    );  -- 사건 종류 다섯 가지만 저장
ALTER TABLE pending_event
    ADD CONSTRAINT ck_pevt_ref CHECK (
        (event_type IN ('UNLOCK_EXEC','UNLOCK_RESULT')) = (request_id IS NOT NULL) AND (event_type = 'LOCK_RESULT' OR rental_id IS NOT NULL)
    );  -- 해제 실행·결과에는 요청 번호가, 잠금 결과 말고는 대여 번호가 있음
ALTER TABLE pending_event
    ADD CONSTRAINT ck_pevt_sign CHECK (
        octet_length(signature) = 64 AND octet_length(signed_body) > 0
    );  -- 서명 길이

-- lock_result
ALTER TABLE lock_result
    ADD CONSTRAINT ck_lockres_ref CHECK (
        event_seq >= 1 AND (verify_key_enc IS NULL OR rental_id IS NOT NULL) AND (other_beacon_id IS NULL) = (other_beacon_tenant_id IS NULL) AND (other_beacon_tenant_id IS NULL OR other_beacon_tenant_id ~ '^[0-9]{3}$')
    );  -- 검증 자료는 대여가 있던 잠금에만 있음. 다른 지자체 비콘은 지자체 번호와 한 쌍
ALTER TABLE lock_result
    ADD CONSTRAINT ck_lockres_sign CHECK (
        octet_length(signature) = 64 AND octet_length(signed_body) > 0
    );  -- 서명 길이

-- lock_gps_point
ALTER TABLE lock_gps_point
    ADD CONSTRAINT ck_lgps_seq CHECK (
        point_seq BETWEEN 1 AND 5
    );  -- 최근 최대 5개
ALTER TABLE lock_gps_point
    ADD CONSTRAINT ck_lgps_coord CHECK (
        latitude BETWEEN -90 AND 90 AND longitude BETWEEN -180 AND 180 AND h_accuracy_m >= 0
    );  -- 좌표 범위와 오차

-- bike_copy
ALTER TABLE bike_copy
    ADD CONSTRAINT ck_bike_no CHECK (
        bike_no ~ '^[0-9]{3}-[0-9]{6}$' AND tenant_id = left(bike_no, 3) AND bike_version >= 1 AND (key_fingerprint IS NULL OR key_fingerprint ~ '^[0-9a-f]{64}$')
    );  -- 식별번호 형식과 소속, 지문 형식

-- station_copy
ALTER TABLE station_copy
    ADD CONSTRAINT ck_stn_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식
ALTER TABLE station_copy
    ADD CONSTRAINT ck_stn_value CHECK (
        tenant_id = left(station_id, 3) AND status IN ('WAIT_INSTALL','OPERATING','PAUSED','CLOSED') AND capacity >= 0 AND station_version >= 1 AND latitude BETWEEN -90 AND 90 AND longitude BETWEEN -180 AND 180
    );  -- 소속, 운영 상태 코드, 거치대 수, 좌표 범위

-- virtual_beacon
ALTER TABLE virtual_beacon
    ADD CONSTRAINT ck_beacon_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식
ALTER TABLE virtual_beacon
    ADD CONSTRAINT ck_beacon_value CHECK (
        status IN ('INSTALLED','REMOVED') AND (status = 'REMOVED') = (removed_at IS NOT NULL) AND station_version >= 1 AND left(beacon_id, 4) = tenant_id || '-' AND left(station_id, 3) = tenant_id
    );  -- 설치 상태와 철거 시각이 맞음. 비콘 번호와 설치 대여소가 같은 지자체

-- copy_sync
ALTER TABLE copy_sync
    ADD CONSTRAINT ck_sync_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식
ALTER TABLE copy_sync
    ADD CONSTRAINT ck_sync_source CHECK (
        source IN ('BIKE','STATION') AND fail_count >= 0
    );  -- 원본 두 가지만

-- server_key
ALTER TABLE server_key
    ADD CONSTRAINT ck_skey_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식
ALTER TABLE server_key
    ADD CONSTRAINT ck_skey_use CHECK (
        key_use IN ('SIGN','SEAL') AND (key_use = 'SIGN' OR key_id = 'SEAL') AND octet_length(public_key) = 32
    );  -- 쓰임 두 가지. 봉인 공개키는 지자체마다 하나만 둠

-- anomaly_setting
ALTER TABLE anomaly_setting
    ADD CONSTRAINT ck_anom_target CHECK (
        (target_type = 'DEVICE' AND anomaly_type IN ('LTE_DOWN','BLE_NO_RESPONSE','UNLOCK_BLOCKED','UNLOCK_SENSOR_ERROR','LEVER_HALF_LOCKED','SIGNATURE_MISMATCH','FAKE_CANDIDATE','GPS_NONE','GPS_OFFSET')) OR (target_type = 'BEACON' AND anomaly_type = 'BEACON_OFF') OR (target_type = 'PG' AND target_id = 'PG' AND anomaly_type IN ('CANCEL_DECLINE','CANCEL_NO_RESPONSE','ALL_NO_RESPONSE'))
    );  -- 대상에 맞는 재현만 저장. 무단 열림·재부팅은 한 번 일어나고 끝나 저장하지 않음

-- mock_payment
ALTER TABLE mock_payment
    ADD CONSTRAINT ck_mpay_card CHECK (
        mock_card IN ('APPROVE','DECLINE','NO_RESPONSE_APPROVE','NO_RESPONSE_DECLINE','LATE_APPROVE') AND result IN ('APPROVED','DECLINED') AND (mock_card IN ('APPROVE','NO_RESPONSE_APPROVE','LATE_APPROVE')) = (result = 'APPROVED') AND is_responded = (mock_card IN ('APPROVE','DECLINE'))
    );  -- 기록하는 카드 다섯 가지와 그 결과. 도달 실패 카드는 기록하지 않음
ALTER TABLE mock_payment
    ADD CONSTRAINT ck_mpay_amount CHECK (
        amount > 0 AND canceled_total >= 0 AND canceled_total <= amount AND (result = 'APPROVED' OR canceled_total = 0)
    );  -- 취소 누계가 승인액을 넘지 않음. 승인되지 않은 결제는 취소 누계가 0
ALTER TABLE mock_payment
    ADD CONSTRAINT ck_mpay_visible CHECK (
        visible_at >= requested_at AND (mock_card = 'LATE_APPROVE' OR visible_at = requested_at)
    );  -- 늦은 승인 카드만 조회에 늦게 보임

-- mock_cancel
ALTER TABLE mock_cancel
    ADD CONSTRAINT ck_mcancel_result CHECK (
        cancel_amount > 0 AND result IN ('CANCELED','CANCEL_DECLINED') AND (result = 'CANCEL_DECLINED') = (decline_reason IS NOT NULL) AND (decline_reason IS NULL OR decline_reason IN ('NOT_APPROVED','OVER_AMOUNT','ANOMALY'))
    );  -- 결과 두 가지. 거절에만 이유가 있음

-- console_action
ALTER TABLE console_action
    ADD CONSTRAINT ck_action_type CHECK (
        action_type IN ('KEY_LOAD','COMMON_KEY_SET','PLACE','PLACE_BULK','MOVE','LOCK','MOVE_LOCK','STOP','ANOMALY_ON','ANOMALY_OFF','FORCE_OPEN','REBOOT') AND target_type IN ('DEVICE','BEACON','PG','TENANT','NONE') AND (target_type IN ('PG','NONE')) = (target_id IS NULL)
    );  -- 조작 종류와 대상 종류. 대상이 하나로 정해지는 조작에만 대상 번호가 있음

-- 03  외래 키(같은 스키마 안에서만)

ALTER TABLE virtual_location
    ADD CONSTRAINT fk_virtual_location_virtual_device FOREIGN KEY (device_id)
    REFERENCES virtual_device (device_id);  -- 단말의 위치. 단말을 적재할 때 창고로 함께 만듦
ALTER TABLE virtual_location
    ADD CONSTRAINT fk_virtual_location_station_copy FOREIGN KEY (station_id)
    REFERENCES station_copy (station_id);  -- 놓인 대여소. 대여소 사본에 없는 대여소에는 놓지 못함
ALTER TABLE virtual_location
    ADD CONSTRAINT fk_virtual_location_station_copy_to FOREIGN KEY (move_to_station_id)
    REFERENCES station_copy (station_id);  -- 도착 대여소. 사본에 있는 대여소만
ALTER TABLE device_session
    ADD CONSTRAINT fk_device_session_virtual_device FOREIGN KEY (device_id)
    REFERENCES virtual_device (device_id);  -- 단말의 세션
ALTER TABLE unlock_attempt
    ADD CONSTRAINT fk_unlock_attempt_virtual_device FOREIGN KEY (device_id)
    REFERENCES virtual_device (device_id);  -- 난수를 낸 단말
ALTER TABLE session_request
    ADD CONSTRAINT fk_session_request_virtual_device FOREIGN KEY (device_id)
    REFERENCES virtual_device (device_id);  -- 요청을 받은 단말
ALTER TABLE pending_event
    ADD CONSTRAINT fk_pending_event_virtual_device FOREIGN KEY (device_id)
    REFERENCES virtual_device (device_id);  -- 사건을 만든 단말
ALTER TABLE lock_result
    ADD CONSTRAINT fk_lock_result_virtual_device FOREIGN KEY (device_id)
    REFERENCES virtual_device (device_id);  -- 잠근 단말
ALTER TABLE lock_gps_point
    ADD CONSTRAINT fk_lock_gps_point_lock_result FOREIGN KEY (device_id)
    REFERENCES lock_result (device_id) ON DELETE CASCADE;  -- 잠금 결과의 GPS 목록. 잠금 결과 없이 남지 않음
ALTER TABLE virtual_beacon
    ADD CONSTRAINT fk_virtual_beacon_station_copy FOREIGN KEY (station_id)
    REFERENCES station_copy (station_id);  -- 설치 대여소. 대여소 사본과 같은 트랜잭션에서 넣음

-- 04  색인

CREATE INDEX ix_vdev_report ON virtual_device (next_report_at)
    WHERE next_report_at IS NOT NULL;  -- 보고할 때가 된 단말 찾기(F-SIM-10)
CREATE INDEX ix_vdev_event_send ON virtual_device (next_event_send_at)
    WHERE next_event_send_at IS NOT NULL;  -- 미전송 사건을 다시 보낼 단말 찾기(S1 E2)
CREATE INDEX ix_vdev_tenant ON virtual_device (tenant_id, bike_no)
    WHERE bike_no IS NOT NULL;  -- 콘솔의 지자체별 목록과 일괄 놓기 대상 찾기
CREATE INDEX ix_vdev_waiting ON virtual_device (created_at)
    WHERE bike_no IS NULL;  -- 연결 대기 가상 단말 수(F-SIM-05 준비 상태)
CREATE INDEX ix_vloc_station ON virtual_location (station_id)
    WHERE location_type = 'STATION';  -- 대여소에 놓인 가상 자전거 수. 일괄 놓기의 거치대 수 확인
CREATE INDEX ix_vloc_arrival ON virtual_location (move_arrive_at)
    WHERE location_type = 'MOVING' AND is_lock_on_arrival;  -- 도착해서 잠가야 할 가상 단말 찾기
CREATE INDEX ix_unlock_recent ON unlock_attempt (device_id, executed_at DESC)
    WHERE status = 'EXECUTED';  -- 상태 보고에 담을 최근 해제 실행 기록
CREATE INDEX ix_unlock_purge ON unlock_attempt (nonce_issued_at);  -- 하루 지난 행 지우기(6장)
CREATE INDEX ix_sreq_purge ON session_request (executed_at);  -- 하루 지났고 유효한 세션이 없는 행 지우기(6장)
CREATE INDEX ix_bike_fingerprint ON bike_copy (key_fingerprint)
    WHERE key_fingerprint IS NOT NULL;  -- 키를 적재할 때 같은 공개키의 자전거 찾기(F-SIM-01 4단계)
CREATE INDEX ix_stn_tenant ON station_copy (tenant_id, station_id)
    WHERE status = 'OPERATING';  -- 일괄 놓기 대상인 운영 대여소 찾기
CREATE INDEX ix_beacon_station ON virtual_beacon (station_id, beacon_id)
    WHERE status = 'INSTALLED';  -- 대여소에 설치된 비콘 읽기(S2 2단계). 식별번호가 작은 순
CREATE INDEX ix_sync_due ON copy_sync (next_sync_at);  -- 대조할 때가 된 지자체 찾기
CREATE INDEX ix_anom_type ON anomaly_setting (anomaly_type, target_id);  -- 종류별로 켜진 대상 찾기(상태 보고에서 LTE 끊김 단말 거르기 등)
CREATE INDEX ix_mcancel_payment ON mock_cancel (payment_id, processed_at);  -- 결제 번호로 취소 내역 보기(F-SIM-05)
CREATE INDEX ix_action_time ON console_action (acted_at DESC);  -- 최근 조작부터 보기
CREATE INDEX ix_action_target ON console_action (target_type, target_id, acted_at DESC)
    WHERE target_id IS NOT NULL;  -- 대상별 조작 기록

-- 05  공통 테이블(공통 API·DB 규격 10장). 쓰지 않는 공통 테이블은 만들지 않는다(Simulator_ERD.md 5장).

-- 06  updated_at 보완 트리거. 애플리케이션이 updated_at을 바꾸지 않고 다른 값만 바꿨을 때 채운다.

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

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON virtual_device
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON virtual_location
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON device_session
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON unlock_attempt
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON session_request
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON pending_event
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON lock_result
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON lock_gps_point
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON bike_copy
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON station_copy
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON virtual_beacon
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON copy_sync
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON server_key
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON anomaly_setting
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON mock_payment
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON mock_cancel
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON console_action
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();

COMMIT;
