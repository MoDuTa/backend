-- 모두타 데이터베이스 설계안 · PostgreSQL
-- 사용법   새 DB 또는 비어 있는 대상 스키마에서 파일 전체를 단독으로 실행한다.
-- 주의     현재 운영 중인 DB의 변경 스크립트로 사용하지 않는다.
-- 범위     데이터 삭제, 계정 발급, 권한 부여, 외부 서비스 호출은 포함하지 않는다.
--          애플리케이션은 서비스 전용 계정(r001_rental_app)과 이 스키마만 사용한다.

BEGIN;

-- 모두타   /   Rental · 대여(지역)   /   r001_rental
-- 기준  Rent_ERD.md · 공통 API·DB 규격 5·7·10장
-- 업무 35개, 공통 1개(outbox_event). 다른 서비스의 번호는 참조값으로만 저장한다.
-- 같은 이름의 테이블이 이미 있으면 실패한다.
-- 지자체 001용 설계 예시다. 다른 지역에는 세 자리 지역 번호와 스키마 접두어를 함께 바꾼다.
-- 중앙 rental(central_rental)의 테이블은 Rent_Central_ERD.sql에 있다.
CREATE SCHEMA IF NOT EXISTS r001_rental;
SET LOCAL search_path TO r001_rental;

-- 01  업무 테이블

-- 3.1  대여 시도권. 사전 조회가 통과한 조건을 60초 동안 묶어 둠
CREATE TABLE rent_ticket (
    rent_request_id                     varchar(40) NOT NULL,
    user_id                             varchar(40) NOT NULL,
    bike_no                             varchar(10) NOT NULL,
    station_id                          varchar(40) NOT NULL,
    policy_version                      varchar(40) NOT NULL,
    pass_id                             varchar(40) NOT NULL,
    ride_minutes                        integer NOT NULL,
    status                              varchar(10) DEFAULT 'VALID' NOT NULL,
    issued_at                           timestamptz NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_rent_ticket PRIMARY KEY (rent_request_id)
);
COMMENT ON TABLE rent_ticket IS '대여 시도권. 사전 조회가 통과한 조건을 60초 동안 묶어 둠';
COMMENT ON COLUMN rent_ticket.rent_request_id IS '대여 요청 번호. ''지자체 번호-UUIDv7'' 40자. 승인되면 대여 요청과 대여의 번호가 됨(D-RNT-68) [F-RNT-01]';
COMMENT ON COLUMN rent_ticket.user_id IS '회원 번호 [F-RNT-01]';
COMMENT ON COLUMN rent_ticket.bike_no IS '자전거 식별번호 [F-RNT-01]';
COMMENT ON COLUMN rent_ticket.station_id IS '사전 조회 때 자전거가 있던 대여소 [F-RNT-01]';
COMMENT ON COLUMN rent_ticket.policy_version IS '사전 조회 때의 운영 정책 버전 [F-RNT-01]';
COMMENT ON COLUMN rent_ticket.pass_id IS 'billing이 대여 자격 확인에서 준 이용권 번호 [F-RNT-01]';
COMMENT ON COLUMN rent_ticket.ride_minutes IS '1회 이용 시간(분). billing이 준 값(D-RNT-76) [F-RNT-01]';
COMMENT ON COLUMN rent_ticket.status IS '상태. 만료는 저장하지 않고 발급 시각으로 계산 [F-RNT-01]';
COMMENT ON COLUMN rent_ticket.issued_at IS '발급 시각. 60초가 지나면 만료로 봄 [F-RNT-01]';
COMMENT ON COLUMN rent_ticket.created_at IS '생성 시각';
COMMENT ON COLUMN rent_ticket.updated_at IS '최종 변경 시각';

-- 3.2  대여 요청. 첫 승인부터 대여 확정이나 실패까지
CREATE TABLE rent_request (
    rent_request_id                     varchar(40) NOT NULL,
    user_id                             varchar(40),
    bike_no                             varchar(10) NOT NULL,
    device_key                          bytea NOT NULL,
    station_id                          varchar(40) NOT NULL,
    policy_version                      varchar(40) NOT NULL,
    pass_id                             varchar(40) NOT NULL,
    ride_minutes                        integer NOT NULL,
    status                              varchar(16) DEFAULT 'PENDING_UNLOCK' NOT NULL,
    slot_result                         varchar(10),
    pass_mark_result                    varchar(10),
    approved_at                         timestamptz NOT NULL,
    last_permit_at                      timestamptz,
    attempt_deadline_at                 timestamptz,
    escalated_at                        timestamptz,
    decision_basis                      varchar(30),
    fail_reason                         varchar(30),
    decided_at                          timestamptz,
    decided_by                          varchar(40),
    decision_memo                       varchar(500),
    is_released_by_report               boolean DEFAULT false NOT NULL,
    slot_seq                            integer DEFAULT 0 NOT NULL,
    release_resent_at                   timestamptz,
    session_key_enc                     bytea,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_rent_request PRIMARY KEY (rent_request_id)
);
COMMENT ON TABLE rent_request IS '대여 요청. 첫 승인부터 대여 확정이나 실패까지';
COMMENT ON COLUMN rent_request.rent_request_id IS '대여 요청 번호. 대여가 확정되면 대여 번호와 같음 [F-RNT-01·02·05·08·19]';
COMMENT ON COLUMN rent_request.user_id IS '회원 번호. 탈퇴 확정 때 NULL로 바꿈(D-RNT-35) [F-RNT-01·02·27]';
COMMENT ON COLUMN rent_request.bike_no IS '자전거 식별번호 [F-RNT-01·08]';
COMMENT ON COLUMN rent_request.device_key IS '첫 승인 때 서명을 확인한 단말 공개키(32바이트). 단말을 다른 자전거로 옮긴 뒤 온 이 대여의 사건을 알아보고(D-RNT-189), 이 단말의 응답과 상태 보고만 미실행 증명으로 쓰는 데 씀(D-RNT-190) [F-RNT-01·16]';
COMMENT ON COLUMN rent_request.station_id IS '승인 때 자전거가 있던 대여소. 확정되면 대여 대여소 [F-RNT-01]';
COMMENT ON COLUMN rent_request.policy_version IS '운영 정책 버전 [F-RNT-01]';
COMMENT ON COLUMN rent_request.pass_id IS '이용권 번호 [F-RNT-01]';
COMMENT ON COLUMN rent_request.ride_minutes IS '1회 이용 시간(분) [F-RNT-01]';
COMMENT ON COLUMN rent_request.status IS '상태 [F-RNT-01·02·05·08·19]';
COMMENT ON COLUMN rent_request.slot_result IS '중앙 rental 자리 잡기 결과. 응답을 기록하기 전에는 NULL [F-RNT-01]';
COMMENT ON COLUMN rent_request.pass_mark_result IS 'billing 이용권 사용 표시 결과. NULL이면 다시 받을 때 billing에서 결과부터 확인하고, 기록이 없으면 표시를 다시 요청(D-RNT-03) [F-RNT-01]';
COMMENT ON COLUMN rent_request.approved_at IS '첫 승인 시각 [F-RNT-01]';
COMMENT ON COLUMN rent_request.last_permit_at IS '마지막 허가값 발급 시각. 관리자 확정이면 대여 시작 시각(D-RNT-32) [F-RNT-01·08]';
COMMENT ON COLUMN rent_request.attempt_deadline_at IS '시도 마감. 대여 요청 번호 발급 + 60초. 허가값을 다시 받아도 바꾸지 않음 [F-RNT-01·02·19]';
COMMENT ON COLUMN rent_request.escalated_at IS '관리자에게 이관한 시각 [F-RNT-08·19]';
COMMENT ON COLUMN rent_request.decision_basis IS '확정·실패의 판정 근거 [F-RNT-02·08]';
COMMENT ON COLUMN rent_request.fail_reason IS '실패 사유 [F-RNT-02]';
COMMENT ON COLUMN rent_request.decided_at IS '확정 또는 실패한 시각. 실패면 자전거의 bike_usage.state_changed_at에도 같은 값을 넣음(D-RNT-152). 실패 뒤 늦은 열림으로 확정되면 그 시각으로 바꿈 [F-RNT-02·08·16]';
COMMENT ON COLUMN rent_request.decided_by IS '관리자가 처리했으면 그 계정 번호 [F-RNT-08]';
COMMENT ON COLUMN rent_request.decision_memo IS '관리자가 처리할 때 적은 현장 확인 메모. 관리자 처리가 아니면 NULL [F-RNT-08]';
COMMENT ON COLUMN rent_request.is_released_by_report IS '잠금 해제 실패 신고로 자리를 비웠는지 [F-RNT-05]';
COMMENT ON COLUMN rent_request.slot_seq IS '자리 차수. 자리 다시 잡기를 부르기 전과 대여 확정 전의 자리 해제마다 1씩 올리고 그 값을 함께 보냄. 확정 뒤에는 바꾸지 않음(D-RNT-211) [F-RNT-01·02·05·08·16·19·33]';
COMMENT ON COLUMN rent_request.release_resent_at IS '자리 해제를 마지막으로 다시 보낸 시각. 1분(안)에 한 번으로 제한 [F-RNT-01·33]';
COMMENT ON COLUMN rent_request.session_key_enc IS '애플리케이션 키로 암호화한 세션 키. 해제 대기를 벗어나면 지움(D-RNT-40) [F-RNT-01]';
COMMENT ON COLUMN rent_request.created_at IS '생성 시각';
COMMENT ON COLUMN rent_request.updated_at IS '최종 변경 시각';

-- 3.3  허가 토큰 발급 이력과 그 토큰으로 발급한 허가값
CREATE TABLE permit_token (
    request_id                          varchar(40) NOT NULL,
    issue_no                            integer NOT NULL,
    purpose                             varchar(16) NOT NULL,
    bike_no                             varchar(10) NOT NULL,
    server_key_id                       varchar(40) NOT NULL,
    token_issued_at                     timestamptz NOT NULL,
    device_nonce                        bytea,
    permit_issued_at                    timestamptz,
    permit_value                        bytea,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_permit_token PRIMARY KEY (request_id, issue_no)
);
COMMENT ON TABLE permit_token IS '허가 토큰 발급 이력과 그 토큰으로 발급한 허가값';
COMMENT ON COLUMN permit_token.request_id IS '요청 번호. 용도에 따라 대여 요청 번호, 임시잠금 해제 요청 번호, 상태 확인 번호 [F-RNT-01·04]';
COMMENT ON COLUMN permit_token.issue_no IS '발급 번호. 같은 요청 안에서 몇 번째 토큰인지 [F-RNT-01·04]';
COMMENT ON COLUMN permit_token.purpose IS '용도 [F-RNT-01·04]';
COMMENT ON COLUMN permit_token.bike_no IS '자전거 식별번호 [F-RNT-01·04]';
COMMENT ON COLUMN permit_token.server_key_id IS '서명에 쓴 서버 키 ID [F-RNT-01]';
COMMENT ON COLUMN permit_token.token_issued_at IS '토큰 발급 시각. 시각 기준점과 미실행 증명 판정에 씀. 대여·임시잠금 해제 토큰은 시도 마감까지, 상태 확인 토큰은 발급 + 60초까지 유효 [F-RNT-01·04]';
COMMENT ON COLUMN permit_token.device_nonce IS '단말 응답에 담긴 단말 난수. 승인 전에는 NULL [F-RNT-01·04]';
COMMENT ON COLUMN permit_token.permit_issued_at IS '허가값 발급 시각 [F-RNT-01·04·08]';
COMMENT ON COLUMN permit_token.permit_value IS '발급한 허가값(서명 대상과 서명). 같은 난수로 다시 승인하면 그대로 돌려줌. 미실행 증명의 permitRef는 이 허가값 서명의 Base64 문자열과 대조(D-RNT-165) [F-RNT-01·04]';
COMMENT ON COLUMN permit_token.created_at IS '생성 시각';
COMMENT ON COLUMN permit_token.updated_at IS '최종 변경 시각';

-- 3.4  대여. 대여 확정부터 종료까지
CREATE TABLE rental (
    rental_id                           varchar(40) NOT NULL,
    user_id                             varchar(40),
    bike_no                             varchar(10) NOT NULL,
    status                              varchar(10) DEFAULT 'RIDING' NOT NULL,
    started_at                          timestamptz NOT NULL,
    due_at                              timestamptz NOT NULL,
    pass_id                             varchar(40) NOT NULL,
    rent_station_id                     varchar(40) NOT NULL,
    policy_version                      varchar(40),
    charge_unit_minutes                 integer,
    unit_fee                            integer,
    grace_minutes                       integer,
    fee_cap                             integer,
    theft_hours                         integer,
    end_reason                          varchar(30),
    ended_at                            timestamptz,
    return_station_id                   varchar(40),
    is_late_return                      boolean,
    theft_converted_at                  timestamptz,
    fee_revision                        integer DEFAULT 0 NOT NULL,
    is_fee_pending                      boolean DEFAULT false NOT NULL,
    is_no_charge                        boolean DEFAULT false NOT NULL,
    is_theft_hold                       boolean DEFAULT false NOT NULL,
    fee_resent_at                       timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_rental PRIMARY KEY (rental_id)
);
COMMENT ON TABLE rental IS '대여. 대여 확정부터 종료까지';
COMMENT ON COLUMN rental.rental_id IS '대여 번호. 대여 요청 번호와 같음 [F-RNT-01·03·10·11·12]';
COMMENT ON COLUMN rental.user_id IS '회원 번호. 탈퇴 확정 때 NULL로 바꿈(D-RNT-35) [F-RNT-01·10·11·27]';
COMMENT ON COLUMN rental.bike_no IS '자전거 식별번호 [F-RNT-01·03·12]';
COMMENT ON COLUMN rental.status IS '상태 [F-RNT-03·10·18]';
COMMENT ON COLUMN rental.started_at IS '대여 시작 시각 [F-RNT-01·03·32]';
COMMENT ON COLUMN rental.due_at IS '반납 예정 시각. 시작 + 1회 이용 시간 [F-RNT-01·18]';
COMMENT ON COLUMN rental.pass_id IS '이용권 번호 [F-RNT-01]';
COMMENT ON COLUMN rental.rent_station_id IS '대여 대여소 [F-RNT-01·12]';
COMMENT ON COLUMN rental.policy_version IS '요금 항목을 고정한 운영 정책 버전. 요금 항목 없이 시작했으면 NULL이고 MASTER가 지정하면 채움(D-RNT-141) [F-RNT-01·15]';
COMMENT ON COLUMN rental.charge_unit_minutes IS '과금 단위(분). 대여 시작 때 고정 [F-RNT-01·03]';
COMMENT ON COLUMN rental.unit_fee IS '단위 요금(원) [F-RNT-01·03]';
COMMENT ON COLUMN rental.grace_minutes IS '유예시간(분) [F-RNT-01·03]';
COMMENT ON COLUMN rental.fee_cap IS '요금 상한(원). NULL이면 상한 없음(D-RNT-93) [F-RNT-01·03]';
COMMENT ON COLUMN rental.theft_hours IS '도난 기준(시간). 반납 예정 시각에 더해 도난 전환 예정 시각을 구함 [F-RNT-01·18]';
COMMENT ON COLUMN rental.end_reason IS '종료 사유. 최신 차수의 값 [F-RNT-03·07·18·21]';
COMMENT ON COLUMN rental.ended_at IS '종료 시각. 최신 차수의 값 [F-RNT-03·11·12]';
COMMENT ON COLUMN rental.return_station_id IS '반납 대여소. 도난 전환처럼 반납이 아니면 NULL [F-RNT-03·12]';
COMMENT ON COLUMN rental.is_late_return IS '늦은 반납 표시. 종료 시각이 반납 예정 시각 + 유예시간을 넘김(D-RNT-133). 종료 전에는 NULL [F-RNT-03·32]';
COMMENT ON COLUMN rental.theft_converted_at IS '도난 전환한 시각. 반납으로 정정돼도 남김(D-RNT-84) [F-RNT-03·18]';
COMMENT ON COLUMN rental.fee_revision IS '마지막 확정 차수. 0이면 요금 미확정 [F-RNT-03·07·22]';
COMMENT ON COLUMN rental.is_fee_pending IS '끝났지만 요금 항목이 없어 첫 확정을 미룬 대여(S3 E1) [F-RNT-03·15·29]';
COMMENT ON COLUMN rental.is_no_charge IS '요금 없이 종료(F-RNT-07 A2) [F-RNT-07·32]';
COMMENT ON COLUMN rental.is_theft_hold IS '도난 보류. 처리 전 신고가 있어 도난 전환을 미룸(D-RNT-22) [F-RNT-05·06·07·18]';
COMMENT ON COLUMN rental.fee_resent_at IS '막힌 이용자의 재시도로 요금 확정을 다시 보낸 시각. 1분(안)에 한 번(D-RNT-134) [F-RNT-01·33]';
COMMENT ON COLUMN rental.created_at IS '생성 시각';
COMMENT ON COLUMN rental.updated_at IS '최종 변경 시각';

-- 3.5  대여 한 건의 차수별 확정 요금과 billing 처리 결과
CREATE TABLE rental_fee (
    rental_id                           varchar(40) NOT NULL,
    revision                            integer NOT NULL,
    amount                              integer NOT NULL,
    end_reason                          varchar(30) NOT NULL,
    ended_at                            timestamptz NOT NULL,
    return_station_id                   varchar(40),
    is_no_charge                        boolean DEFAULT false NOT NULL,
    correction_cause                    varchar(30),
    confirmed_at                        timestamptz NOT NULL,
    billing_result                      varchar(10),
    reject_reason                       varchar(60),
    result_at                           timestamptz,
    send_count                          integer DEFAULT 1 NOT NULL,
    next_send_at                        timestamptz,
    delay_alerted_at                    timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_rental_fee PRIMARY KEY (rental_id, revision)
);
COMMENT ON TABLE rental_fee IS '대여 한 건의 차수별 확정 요금과 billing 처리 결과';
COMMENT ON COLUMN rental_fee.rental_id IS '대여 번호 [F-RNT-03·07·22]';
COMMENT ON COLUMN rental_fee.revision IS '확정 차수. 1부터, 정정마다 1씩 올림(D-RNT-19) [F-RNT-03·07·22]';
COMMENT ON COLUMN rental_fee.amount IS '확정 요금(원). 그 차수의 전체 금액. 0원도 저장(D-RNT-18) [F-RNT-03·07·22]';
COMMENT ON COLUMN rental_fee.end_reason IS '그 차수의 종료 사유 [F-RNT-03·07]';
COMMENT ON COLUMN rental_fee.ended_at IS '그 차수의 종료 시각 [F-RNT-03·07]';
COMMENT ON COLUMN rental_fee.return_station_id IS '그 차수의 반납 대여소 [F-RNT-03·07]';
COMMENT ON COLUMN rental_fee.is_no_charge IS '요금 없이 종료 표시. billing이 이용권 사용에서 뺌(D-RNT-91) [F-RNT-07]';
COMMENT ON COLUMN rental_fee.correction_cause IS '정정 원인. 차수 2 이상에만 있음 [F-RNT-03·07]';
COMMENT ON COLUMN rental_fee.confirmed_at IS '확정한 시각 [F-RNT-03·07]';
COMMENT ON COLUMN rental_fee.billing_result IS 'billing 처리 결과. 받기 전에는 NULL [F-RNT-22]';
COMMENT ON COLUMN rental_fee.reject_reason IS '최종 거절 사유. billing이 준 값 그대로 [F-RNT-22]';
COMMENT ON COLUMN rental_fee.result_at IS '결과를 받은 시각. 더 큰 차수의 반영 완료로 멈춘 차수는 그 시각 [F-RNT-22]';
COMMENT ON COLUMN rental_fee.send_count IS '요금 확정·정정(EV-RNT-02)을 처음 보낸 것과 스케줄이 다시 보낸 횟수. 막힌 이용자의 재시도로 보낸 것은 세지 않음(D-RNT-232) [F-RNT-22]';
COMMENT ON COLUMN rental_fee.next_send_at IS '다음에 다시 보낼 시각. 결과를 받으면 NULL [F-RNT-22]';
COMMENT ON COLUMN rental_fee.delay_alerted_at IS '요금 반영 지연을 ROOT 운영 알림에 담아 알린 시각. 지연됐어도 아직 알리지 않았으면 비어 있음. 이상 건을 남긴 시각이 아님(D-RNT-231) [F-RNT-22]';
COMMENT ON COLUMN rental_fee.created_at IS '생성 시각';
COMMENT ON COLUMN rental_fee.updated_at IS '최종 변경 시각';

-- 3.6  대여 종료를 처음 알린 때의 값과 날짜별 대조용 기록일
CREATE TABLE rental_end_record (
    rental_id                           varchar(40) NOT NULL,
    started_on                          date NOT NULL,
    first_recorded_on                   date NOT NULL,
    first_ended_at                      timestamptz NOT NULL,
    first_end_reason                    varchar(30) NOT NULL,
    first_return_station_id             varchar(40),
    is_first_late_return                boolean NOT NULL,
    is_first_no_charge                  boolean NOT NULL,
    resent_on                           date,
    unused_fixed_on                     date,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_rental_end_record PRIMARY KEY (rental_id)
);
COMMENT ON TABLE rental_end_record IS '대여 종료를 처음 알린 때의 값과 날짜별 대조용 기록일';
COMMENT ON COLUMN rental_end_record.rental_id IS '대여 번호 [F-RNT-03·32]';
COMMENT ON COLUMN rental_end_record.started_on IS '대여 시작 날짜(KST). 건수 대조와 다시 집계의 기준 [F-RNT-32]';
COMMENT ON COLUMN rental_end_record.first_recorded_on IS '대여 종료(EV-RNT-03)를 처음 기록한 날짜(KST). 적립 대조의 기준 [F-RNT-32]';
COMMENT ON COLUMN rental_end_record.first_ended_at IS '처음 종료 때의 종료 시각 [F-RNT-32]';
COMMENT ON COLUMN rental_end_record.first_end_reason IS '처음 종료 때의 종료 사유 [F-RNT-32]';
COMMENT ON COLUMN rental_end_record.first_return_station_id IS '처음 종료 때의 반납 대여소 [F-RNT-32]';
COMMENT ON COLUMN rental_end_record.is_first_late_return IS '처음 종료 때의 늦은 반납 표시 [F-RNT-32]';
COMMENT ON COLUMN rental_end_record.is_first_no_charge IS '처음부터 요금 없이 종료였는지. 건수 대조에서 뺌 [F-RNT-32]';
COMMENT ON COLUMN rental_end_record.resent_on IS '''정정'' 표시로 대여 종료를 다시 보낸 기록일(KST). 도난 전환이 반납으로 바뀔 때만(D-RNT-102) [F-RNT-03·32]';
COMMENT ON COLUMN rental_end_record.unused_fixed_on IS '이미 끝난 대여를 요금 없이 종료로 바꾼 날짜(KST). 대여마다 한 번 [F-RNT-07·32]';
COMMENT ON COLUMN rental_end_record.created_at IS '생성 시각';
COMMENT ON COLUMN rental_end_record.updated_at IS '최종 변경 시각';

-- 3.7  보낸 알림. 같은 알림을 한 번만 보내기 위한 기록
CREATE TABLE notice_sent (
    cause_id                            varchar(100) NOT NULL,
    notice_type                         varchar(30) NOT NULL,
    rental_id                           varchar(40),
    valid_until                         timestamptz NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_notice_sent PRIMARY KEY (cause_id)
);
COMMENT ON TABLE notice_sent IS '보낸 알림. 같은 알림을 한 번만 보내기 위한 기록';
COMMENT ON COLUMN notice_sent.cause_id IS '알림 원인 번호. ''대여 번호:알림 종류:차수''. 지자체 통신 장애는 ''지자체 번호:장애 시작 시각'' [F-RNT-03·18·19·20·28]';
COMMENT ON COLUMN notice_sent.notice_type IS '알림 종류 [F-RNT-03·18·19·20·28]';
COMMENT ON COLUMN notice_sent.rental_id IS '대여 번호 또는 대여 요청 번호 [F-RNT-03·18·19·28]';
COMMENT ON COLUMN notice_sent.valid_until IS '유효 시각. 알림 요청(EV-RNT-07)에 담음 [F-RNT-03·18]';
COMMENT ON COLUMN notice_sent.created_at IS '생성 시각';
COMMENT ON COLUMN notice_sent.updated_at IS '최종 변경 시각';

-- 3.8  예비 경로의 임시잠금 해제 요청
CREATE TABLE temp_unlock_request (
    unlock_request_id                   varchar(40) NOT NULL,
    rental_id                           varchar(40) NOT NULL,
    reason                              varchar(16) NOT NULL,
    status                              varchar(16) DEFAULT 'ISSUED' NOT NULL,
    issued_at                           timestamptz NOT NULL,
    attempt_deadline_at                 timestamptz,
    decided_at                          timestamptz,
    session_key_enc                     bytea,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_temp_unlock_request PRIMARY KEY (unlock_request_id)
);
COMMENT ON TABLE temp_unlock_request IS '예비 경로의 임시잠금 해제 요청';
COMMENT ON COLUMN temp_unlock_request.unlock_request_id IS '임시잠금 해제 요청 번호. ''지자체 번호-UUIDv7'' [F-RNT-04]';
COMMENT ON COLUMN temp_unlock_request.rental_id IS '대여 번호 [F-RNT-04]';
COMMENT ON COLUMN temp_unlock_request.reason IS '예비 경로를 쓰는 사유 [F-RNT-04]';
COMMENT ON COLUMN temp_unlock_request.status IS '상태 [F-RNT-04]';
COMMENT ON COLUMN temp_unlock_request.issued_at IS '시도권 발급 시각. 60초 유효. 늦게 도착한 서명 불일치 보고를 가릴 때도 씀(D-RNT-253) [F-RNT-04·17]';
COMMENT ON COLUMN temp_unlock_request.attempt_deadline_at IS '시도 마감. 해제 요청 번호 발급 + 60초(D-RNT-25). 허가값을 다시 받아도 바꾸지 않음 [F-RNT-04]';
COMMENT ON COLUMN temp_unlock_request.decided_at IS '해제됨·실패·무효가 된 시각 [F-RNT-04]';
COMMENT ON COLUMN temp_unlock_request.session_key_enc IS '암호화한 새 세션 키. 해제 대기를 벗어나면 지움 [F-RNT-04]';
COMMENT ON COLUMN temp_unlock_request.created_at IS '생성 시각';
COMMENT ON COLUMN temp_unlock_request.updated_at IS '최종 변경 시각';

-- 3.9  잠금 결과 한 건에 대한 반납 판정과 그 근거
CREATE TABLE lock_judgement (
    judgement_id                        bigint GENERATED ALWAYS AS IDENTITY NOT NULL,
    device_key                          bytea NOT NULL,
    event_seq                           bigint NOT NULL,
    bike_no                             varchar(10) NOT NULL,
    rental_id                           varchar(40),
    result                              varchar(16) NOT NULL,
    deny_reason                         varchar(30),
    beacon_id                           varchar(40),
    station_id                          varchar(40),
    gps_usable_count                    integer DEFAULT 0 NOT NULL,
    center_latitude                     numeric(10,7),
    center_longitude                    numeric(10,7),
    distance_m                          integer,
    other_tenant_id                     varchar(3),
    other_beacon_id                     varchar(40),
    locked_at                           timestamptz NOT NULL,
    judged_at                           timestamptz NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_lock_judgement PRIMARY KEY (judgement_id)
);
COMMENT ON TABLE lock_judgement IS '잠금 결과 한 건에 대한 반납 판정과 그 근거';
COMMENT ON COLUMN lock_judgement.judgement_id IS '판정 번호 [F-RNT-03]';
COMMENT ON COLUMN lock_judgement.device_key IS '잠금 결과를 서명한 단말 공개키 [F-RNT-03·16]';
COMMENT ON COLUMN lock_judgement.event_seq IS '그 단말의 사건 순번 [F-RNT-03·16]';
COMMENT ON COLUMN lock_judgement.bike_no IS '자전거 식별번호 [F-RNT-03·09]';
COMMENT ON COLUMN lock_judgement.rental_id IS '잠금 결과에 담긴 대여 번호. 대여 없이 잠긴 미회수 자전거는 NULL [F-RNT-03·09]';
COMMENT ON COLUMN lock_judgement.result IS '판정 결과 [F-RNT-03·09]';
COMMENT ON COLUMN lock_judgement.deny_reason IS '반납 불가 사유 [F-RNT-03]';
COMMENT ON COLUMN lock_judgement.beacon_id IS '고른 자기 지자체 비콘(D-RNT-07) [F-RNT-03]';
COMMENT ON COLUMN lock_judgement.station_id IS '그 비콘이 설치된 대여소 [F-RNT-03]';
COMMENT ON COLUMN lock_judgement.gps_usable_count IS '수평 오차 50m(안) 이하인 위치 수 [F-RNT-03]';
COMMENT ON COLUMN lock_judgement.center_latitude IS '쓸 수 있는 위치의 가운데 값(위도). 3개 미만이면 NULL [F-RNT-03]';
COMMENT ON COLUMN lock_judgement.center_longitude IS '가운데 값(경도) [F-RNT-03]';
COMMENT ON COLUMN lock_judgement.distance_m IS '가운데 위치와 대여소 좌표 사이 거리(m) [F-RNT-03]';
COMMENT ON COLUMN lock_judgement.other_tenant_id IS '함께 인식한 다른 지자체 비콘의 지자체 번호. 안내에만 씀(D-RNT-65) [F-RNT-03·09]';
COMMENT ON COLUMN lock_judgement.other_beacon_id IS '그 비콘 식별번호 [F-RNT-03·09]';
COMMENT ON COLUMN lock_judgement.locked_at IS '잠근 시각. 단말 경과 시간과 기준점으로 계산 [F-RNT-03]';
COMMENT ON COLUMN lock_judgement.judged_at IS '판정한 시각 [F-RNT-03]';
COMMENT ON COLUMN lock_judgement.created_at IS '생성 시각';
COMMENT ON COLUMN lock_judgement.updated_at IS '최종 변경 시각';

-- 3.10  자전거 사본. bike가 원본
CREATE TABLE bike_copy (
    bike_no                             varchar(10) NOT NULL,
    bike_version                        bigint NOT NULL,
    operation_status                    varchar(16) NOT NULL,
    current_public_key                  bytea,
    previous_public_key                 bytea,
    previous_key_expires_at             timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_bike_copy PRIMARY KEY (bike_no)
);
COMMENT ON TABLE bike_copy IS '자전거 사본. bike가 원본';
COMMENT ON COLUMN bike_copy.bike_no IS '자전거 식별번호 ''지자체 번호-6자리'' [F-RNT-01·16·24·26]';
COMMENT ON COLUMN bike_copy.bike_version IS '자전거 버전. 더 큰 값만 반영(D-RNT-103) [F-RNT-24·26]';
COMMENT ON COLUMN bike_copy.operation_status IS 'bike의 운영 상태 [F-RNT-01·24·26]';
COMMENT ON COLUMN bike_copy.current_public_key IS '현재 단말 공개키(32바이트). 없으면 거치 거절·재고 제외(D-RNT-136) [F-RNT-01·16·24]';
COMMENT ON COLUMN bike_copy.previous_public_key IS '일반 교체의 이전 공개키 [F-RNT-16]';
COMMENT ON COLUMN bike_copy.previous_key_expires_at IS 'bike가 준 이전 키 만료 시각. 지나면 사본에 있어도 거절(D-RNT-146) [F-RNT-16]';
COMMENT ON COLUMN bike_copy.created_at IS '생성 시각';
COMMENT ON COLUMN bike_copy.updated_at IS '최종 변경 시각';

-- 3.11  자전거 이용 정보. 이용 상태와 현재 대여소
CREATE TABLE bike_usage (
    bike_no                             varchar(10) NOT NULL,
    usage_status                        varchar(16) DEFAULT 'UNPLACED' NOT NULL,
    unrecovered_reason                  varchar(16),
    current_station_id                  varchar(40),
    rent_request_id                     varchar(40),
    rental_id                           varchar(40),
    lost_cause                          varchar(16),
    pre_lost_station_id                 varchar(40),
    is_signal_lost                      boolean DEFAULT false NOT NULL,
    lte_fault_at                        timestamptz,
    is_long_unrecovered                 boolean DEFAULT false NOT NULL,
    recovery_failed_at                  timestamptz,
    long_change_seq                     bigint DEFAULT 0 NOT NULL,
    long_resend_at                      timestamptz,
    state_changed_at                    timestamptz NOT NULL,
    state_device_key                    bytea,
    state_event_seq                     bigint,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_bike_usage PRIMARY KEY (bike_no)
);
COMMENT ON TABLE bike_usage IS '자전거 이용 정보. 이용 상태와 현재 대여소';
COMMENT ON COLUMN bike_usage.bike_no IS '자전거 식별번호 [F-RNT-01·03·09·13·24·31]';
COMMENT ON COLUMN bike_usage.usage_status IS '이용 상태 [F-RNT-01·03·04·09·13·18·20·24]';
COMMENT ON COLUMN bike_usage.unrecovered_reason IS '미회수의 회수 사유 [F-RNT-09·14·18·20·21]';
COMMENT ON COLUMN bike_usage.current_station_id IS '현재 대여소. 대기와 임시잠금 판정 대여소에 씀 [F-RNT-03·24·30·31]';
COMMENT ON COLUMN bike_usage.rent_request_id IS '자전거를 선점한 대여 요청 번호 [F-RNT-01·08]';
COMMENT ON COLUMN bike_usage.rental_id IS '진행 중인 대여 번호 [F-RNT-01·03·16]';
COMMENT ON COLUMN bike_usage.lost_cause IS '분실 원인 [F-RNT-09·14·20·25]';
COMMENT ON COLUMN bike_usage.pre_lost_station_id IS '분실 전 대여소. 대기 자전거가 미회수가 될 때 넣음. 신호 복구와 한 번의 회수에는 자동 분실(AUTO)일 때만 씀(D-RNT-96·99) [F-RNT-09·14·20·24·25·31]';
COMMENT ON COLUMN bike_usage.is_signal_lost IS '신호 끊김 표시. 1분마다 계산해 달라진 것만 바꿈. 자동 분실은 이용 상태와 함께 켜고, 현장 작업과 발견은 끔(D-RNT-243) [F-RNT-13·20·31]';
COMMENT ON COLUMN bike_usage.lte_fault_at IS 'LTE 이상을 지정한 시각 [F-RNT-20]';
COMMENT ON COLUMN bike_usage.is_long_unrecovered IS '장기 미회수 표시(D-RNT-99) [F-RNT-09·14·24·31]';
COMMENT ON COLUMN bike_usage.recovery_failed_at IS '회수 실패 신고 시각 [F-RNT-14·24]';
COMMENT ON COLUMN bike_usage.long_change_seq IS '장기 미회수 변경 차수. EV-RNT-04의 중복 기준 [F-RNT-09·24]';
COMMENT ON COLUMN bike_usage.long_resend_at IS '장기 미회수 Y를 다음에 다시 보낼 시각. N이 되면 NULL [F-RNT-09·24]';
COMMENT ON COLUMN bike_usage.state_changed_at IS '이용 상태나 현재 대여소를 마지막으로 바꿔 저장한 시각. 늦은 미발견·회수 실패를 가리고(D-RNT-122), 실패한 대여의 늦은 열림을 확정할지 정하는 기준(D-RNT-152) [F-RNT-16·24·25]';
COMMENT ON COLUMN bike_usage.state_device_key IS '이용 상태 반영 순번의 단말 [F-RNT-16]';
COMMENT ON COLUMN bike_usage.state_event_seq IS '이용 상태를 대여 중 ↔ 임시잠금으로 마지막으로 바꾼 사건 순번. 늦게 온 앞 사건은 상태를 되돌리지 않음(D-RNT-28) [F-RNT-16]';
COMMENT ON COLUMN bike_usage.created_at IS '생성 시각';
COMMENT ON COLUMN bike_usage.updated_at IS '최종 변경 시각';

-- 3.12  상태 보고로 받은 마지막 위치와 수신 시각
CREATE TABLE bike_last_seen (
    bike_no                             varchar(10) NOT NULL,
    last_latitude                       numeric(10,7),
    last_longitude                      numeric(10,7),
    located_at                          timestamptz,
    lte_received_at                     timestamptz,
    status_device_key                   bytea,
    status_boot_no                      bigint,
    status_elapsed_ms                   bigint,
    seen_beacon_id                      varchar(40),
    beacon_seen_at                      timestamptz,
    other_tenant_id                     varchar(3),
    other_beacon_id                     varchar(40),
    is_locked                           boolean,
    battery_percent                     smallint,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_bike_last_seen PRIMARY KEY (bike_no)
);
COMMENT ON TABLE bike_last_seen IS '상태 보고로 받은 마지막 위치와 수신 시각';
COMMENT ON COLUMN bike_last_seen.bike_no IS '자전거 식별번호 [F-RNT-16·20·31]';
COMMENT ON COLUMN bike_last_seen.last_latitude IS '마지막 위치(위도). GPS가 없고 자기 지자체 대여소 비콘만 있으면 그 대여소의 좌표. 둘 다 없는 보고는 위치를 그대로 둠(D-RNT-29) [F-RNT-14·16·31]';
COMMENT ON COLUMN bike_last_seen.last_longitude IS '마지막 위치(경도) [F-RNT-14·16·31]';
COMMENT ON COLUMN bike_last_seen.located_at IS '마지막 위치 확인 시각. 신호 끊김과 자동 분실의 기준 [F-RNT-16·20·31]';
COMMENT ON COLUMN bike_last_seen.lte_received_at IS '마지막 LTE 수신 시각. LTE 이상(25분)의 기준 [F-RNT-16·20]';
COMMENT ON COLUMN bike_last_seen.status_device_key IS '반영한 마지막 상태 보고를 보낸 단말의 공개키. 단말을 교체하면 부팅 번호가 다시 시작하므로 같은 키끼리만 순서를 비교함 [F-RNT-16]';
COMMENT ON COLUMN bike_last_seen.status_boot_no IS '그 보고의 부팅 번호. 경과 시간과 함께 먼저 보낸 상태 보고가 늦게 오면 가려냄 [F-RNT-16]';
COMMENT ON COLUMN bike_last_seen.status_elapsed_ms IS '그 보고의 부팅 후 경과 시간(ms) [F-RNT-16]';
COMMENT ON COLUMN bike_last_seen.seen_beacon_id IS '상태 보고에 담긴 자기 지자체 대표 비콘. 움직이면 단말이 지워 NULL로 옴 [F-RNT-09·16]';
COMMENT ON COLUMN bike_last_seen.beacon_seen_at IS '그 비콘을 인식한 시각. 미회수가 된 뒤의 인식만 자동 발견에 씀(D-RNT-63) [F-RNT-09·16]';
COMMENT ON COLUMN bike_last_seen.other_tenant_id IS '다른 지자체 안내용 비콘의 지자체 번호 [F-RNT-09·16]';
COMMENT ON COLUMN bike_last_seen.other_beacon_id IS '그 비콘 식별번호 [F-RNT-09·16]';
COMMENT ON COLUMN bike_last_seen.is_locked IS '보고 때의 잠금 상태 [F-RNT-09·16]';
COMMENT ON COLUMN bike_last_seen.battery_percent IS '배터리 잔량(%) [F-RNT-13·16]';
COMMENT ON COLUMN bike_last_seen.created_at IS '생성 시각';
COMMENT ON COLUMN bike_last_seen.updated_at IS '최종 변경 시각';

-- 3.13  이용 상태 변경 이력
CREATE TABLE bike_usage_history (
    history_id                          bigint GENERATED ALWAYS AS IDENTITY NOT NULL,
    bike_no                             varchar(10) NOT NULL,
    from_status                         varchar(16),
    to_status                           varchar(16) NOT NULL,
    to_reason                           varchar(16),
    from_station_id                     varchar(40),
    to_station_id                       varchar(40),
    cause_type                          varchar(30) NOT NULL,
    cause_id                            varchar(80),
    actor_id                            varchar(40),
    memo                                varchar(500),
    changed_at                          timestamptz NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_bike_usage_history PRIMARY KEY (history_id)
);
COMMENT ON TABLE bike_usage_history IS '이용 상태 변경 이력';
COMMENT ON COLUMN bike_usage_history.history_id IS '이력 번호 [F-RNT-13]';
COMMENT ON COLUMN bike_usage_history.bike_no IS '자전거 식별번호 [F-RNT-13]';
COMMENT ON COLUMN bike_usage_history.from_status IS '바뀌기 전 이용 상태. 처음 만든 행은 NULL [F-RNT-13]';
COMMENT ON COLUMN bike_usage_history.to_status IS '바뀐 뒤 이용 상태 [F-RNT-13]';
COMMENT ON COLUMN bike_usage_history.to_reason IS '미회수가 됐을 때의 회수 사유 [F-RNT-13·14]';
COMMENT ON COLUMN bike_usage_history.from_station_id IS '바뀌기 전 대여소 [F-RNT-13]';
COMMENT ON COLUMN bike_usage_history.to_station_id IS '바뀐 뒤 대여소 [F-RNT-13]';
COMMENT ON COLUMN bike_usage_history.cause_type IS '바뀐 계기. 대여, 반납, 현장 작업 종류, 스케줄, 관리자 처리 등 [F-RNT-13]';
COMMENT ON COLUMN bike_usage_history.cause_id IS '계기의 번호. 대여 번호, 스캔 고유값, 결정 이력 번호 등 [F-RNT-13]';
COMMENT ON COLUMN bike_usage_history.actor_id IS '사람이 한 처리면 그 계정 번호 [F-RNT-13]';
COMMENT ON COLUMN bike_usage_history.memo IS '관리자가 발견 처리할 때 적은 메모. 적지 않았거나 다른 계기면 NULL [F-RNT-09]';
COMMENT ON COLUMN bike_usage_history.changed_at IS '바뀐 시각 [F-RNT-13]';
COMMENT ON COLUMN bike_usage_history.created_at IS '생성 시각';
COMMENT ON COLUMN bike_usage_history.updated_at IS '최종 변경 시각';

-- 3.14  rental이 bike에 요청한 사용 제한(점검·단말 확인 필요 지정)
CREATE TABLE usage_restriction (
    restriction_id                      bigint GENERATED ALWAYS AS IDENTITY NOT NULL,
    bike_no                             varchar(10) NOT NULL,
    reason_type                         varchar(20) NOT NULL,
    basis_id                            varchar(40),
    status                              varchar(10) DEFAULT 'ACTIVE' NOT NULL,
    set_seq                             bigint NOT NULL,
    occurred_at                         timestamptz NOT NULL,
    requested_at                        timestamptz NOT NULL,
    clear_seq                           bigint,
    cleared_at                          timestamptz,
    applied_seq                         bigint DEFAULT 0 NOT NULL,
    repeat_station_id                   varchar(40),
    next_send_at                        timestamptz,
    ops_alerted_at                      timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_usage_restriction PRIMARY KEY (restriction_id)
);
COMMENT ON TABLE usage_restriction IS 'rental이 bike에 요청한 사용 제한(점검·단말 확인 필요 지정)';
COMMENT ON COLUMN usage_restriction.restriction_id IS '제한 번호 [F-RNT-20·24·25]';
COMMENT ON COLUMN usage_restriction.bike_no IS '자전거 식별번호 [F-RNT-01·17·18·20·24·25]';
COMMENT ON COLUMN usage_restriction.reason_type IS '사유. bike의 사유 코드와 같음 [F-RNT-01·17·18·20·24·25]';
COMMENT ON COLUMN usage_restriction.basis_id IS '근거 번호. 미회수 전환에만. 도난 전환·대여자 도난 신고는 대여 번호, 미발견은 결정 이력 번호, 회수 실패는 보고 번호(D-RNT-154) [F-RNT-03·18·21·24·25]';
COMMENT ON COLUMN usage_restriction.status IS '상태 [F-RNT-01·24]';
COMMENT ON COLUMN usage_restriction.set_seq IS '지정을 보낸 지정 순번 [F-RNT-20]';
COMMENT ON COLUMN usage_restriction.occurred_at IS '지정 사유가 생긴 시각 [F-RNT-20·25]';
COMMENT ON COLUMN usage_restriction.requested_at IS '지정을 요청한 시각 [F-RNT-20]';
COMMENT ON COLUMN usage_restriction.clear_seq IS 'rental이 해제를 보냈으면 그 해제에 담은 새 순번(지정 때의 순번보다 큼). bike의 정비 완료로 풀린 것은 NULL [F-RNT-03·20·24]';
COMMENT ON COLUMN usage_restriction.cleared_at IS '풀린 시각 [F-RNT-03·20·24]';
COMMENT ON COLUMN usage_restriction.applied_seq IS 'bike가 이 사유(미회수 전환은 이 근거)에 반영했다고 알린 마지막 순번(EV-BIK-01) [F-RNT-20·26]';
COMMENT ON COLUMN usage_restriction.repeat_station_id IS 'LTE 반복 끊김이 된 LTE 이상 지정이면 그때의 현재 대여소. 반복 끊김이 아니거나 현재 대여소가 없었으면 NULL(D-RNT-244) [F-RNT-20]';
COMMENT ON COLUMN usage_restriction.next_send_at IS '반영되지 않아 다음에 다시 보낼 시각. 10분마다(안) [F-RNT-20]';
COMMENT ON COLUMN usage_restriction.ops_alerted_at IS '1시간(안) 넘게 반영되지 않아 운영 경보를 요청한 시각. 해제를 새로 요청하면 비움 [F-RNT-16·20]';
COMMENT ON COLUMN usage_restriction.created_at IS '생성 시각';
COMMENT ON COLUMN usage_restriction.updated_at IS '최종 변경 시각';

-- 3.15  자전거·사유별 마지막 지정 순번
CREATE TABLE restriction_seq (
    bike_no                             varchar(10) NOT NULL,
    reason_type                         varchar(20) NOT NULL,
    last_seq                            bigint NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_restriction_seq PRIMARY KEY (bike_no, reason_type)
);
COMMENT ON TABLE restriction_seq IS '자전거·사유별 마지막 지정 순번';
COMMENT ON COLUMN restriction_seq.bike_no IS '자전거 식별번호 [F-RNT-20·24·25]';
COMMENT ON COLUMN restriction_seq.reason_type IS '사유 [F-RNT-20·24·25]';
COMMENT ON COLUMN restriction_seq.last_seq IS '마지막으로 보낸 지정 순번. 지정과 해제를 보낼 때마다 1씩 올림 [F-RNT-20·24·25]';
COMMENT ON COLUMN restriction_seq.created_at IS '생성 시각';
COMMENT ON COLUMN restriction_seq.updated_at IS '최종 변경 시각';

-- 3.16  단말별 확인 순번과 마지막 부팅 번호
CREATE TABLE device_cursor (
    device_key                          bytea NOT NULL,
    bike_no                             varchar(10) NOT NULL,
    ack_seq                             bigint DEFAULT 0 NOT NULL,
    last_boot_no                        bigint,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_device_cursor PRIMARY KEY (device_key)
);
COMMENT ON TABLE device_cursor IS '단말별 확인 순번과 마지막 부팅 번호';
COMMENT ON COLUMN device_cursor.device_key IS '단말 공개키(32바이트). 단말을 교체하면 순번이 1부터 다시 시작하므로 자전거가 아니라 키로 묶음 [F-RNT-16]';
COMMENT ON COLUMN device_cursor.bike_no IS '이 키를 처음 받았을 때의 자전거 식별번호 [F-RNT-16]';
COMMENT ON COLUMN device_cursor.ack_seq IS '확인 순번. 빈 곳 없이 처리하거나 버린 마지막 사건 순번. LTE 응답과 다음 허가값에 실음 [F-RNT-01·16]';
COMMENT ON COLUMN device_cursor.last_boot_no IS '마지막으로 본 부팅 번호 [F-RNT-16]';
COMMENT ON COLUMN device_cursor.created_at IS '생성 시각';
COMMENT ON COLUMN device_cursor.updated_at IS '최종 변경 시각';

-- 3.17  부팅별 시각 기준점
CREATE TABLE device_boot_anchor (
    device_key                          bytea NOT NULL,
    boot_no                             bigint NOT NULL,
    boot_from                           timestamptz NOT NULL,
    boot_to                             timestamptz NOT NULL,
    approved_boot_from                  timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_device_boot_anchor PRIMARY KEY (device_key, boot_no)
);
COMMENT ON TABLE device_boot_anchor IS '부팅별 시각 기준점';
COMMENT ON COLUMN device_boot_anchor.device_key IS '단말 공개키 [F-RNT-16]';
COMMENT ON COLUMN device_boot_anchor.boot_no IS '부팅 번호 [F-RNT-16]';
COMMENT ON COLUMN device_boot_anchor.boot_from IS '그 부팅이 시작된 시각의 범위(이른 쪽). LTE 메시지에서 얻은 값. 수신 시각 − 경과 시간으로 좁힘 [F-RNT-03·16]';
COMMENT ON COLUMN device_boot_anchor.boot_to IS '범위의 늦은 쪽 [F-RNT-03·16]';
COMMENT ON COLUMN device_boot_anchor.approved_boot_from IS '승인 때의 단말 응답에서 얻은 이른 쪽(허가 토큰 발급 시각 − 경과 시간). 승인이 없었으면 NULL [F-RNT-01·03·16]';
COMMENT ON COLUMN device_boot_anchor.created_at IS '생성 시각';
COMMENT ON COLUMN device_boot_anchor.updated_at IS '최종 변경 시각';

-- 3.18  단말 사건 기록
CREATE TABLE device_event (
    device_key                          bytea NOT NULL,
    event_seq                           bigint NOT NULL,
    bike_no                             varchar(10) NOT NULL,
    event_type                          varchar(30) NOT NULL,
    rental_id                           varchar(40),
    request_id                          varchar(40),
    boot_no                             bigint NOT NULL,
    elapsed_ms                          bigint NOT NULL,
    occurred_from                       timestamptz,
    occurred_to                         timestamptz,
    content                             jsonb NOT NULL,
    received_via                        varchar(12) NOT NULL,
    received_at                         timestamptz NOT NULL,
    handling                            varchar(16) NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_device_event PRIMARY KEY (device_key, event_seq)
);
COMMENT ON TABLE device_event IS '단말 사건 기록';
COMMENT ON COLUMN device_event.device_key IS '사건을 서명한 단말 공개키 [F-RNT-16]';
COMMENT ON COLUMN device_event.event_seq IS '그 단말의 사건 순번 [F-RNT-16]';
COMMENT ON COLUMN device_event.bike_no IS '사건이 일어난 자전거. 소속이 맞는 대여의 사건이면 그 대여의 자전거, 대여 번호가 없거나 소속 오류면 메시지를 보낸 자전거(D-RNT-189) [F-RNT-16]';
COMMENT ON COLUMN device_event.event_type IS '사건 종류(해제 실행, 잠금 결과, 세션 키 해제, 세션 종료, 잠금 미완료 등). 단말 규격의 값 그대로 [F-RNT-03·04·16]';
COMMENT ON COLUMN device_event.rental_id IS '사건에 담긴 대여 번호 [F-RNT-03·16]';
COMMENT ON COLUMN device_event.request_id IS '사건에 담긴 요청 번호 [F-RNT-01·04·16]';
COMMENT ON COLUMN device_event.boot_no IS '부팅 번호 [F-RNT-16]';
COMMENT ON COLUMN device_event.elapsed_ms IS '부팅 뒤 경과 시간(ms) [F-RNT-16]';
COMMENT ON COLUMN device_event.occurred_from IS '계산한 사건 시각의 범위(이른 쪽). 기준점이 없으면 NULL [F-RNT-03·16]';
COMMENT ON COLUMN device_event.occurred_to IS '범위의 늦은 쪽 [F-RNT-03·16]';
COMMENT ON COLUMN device_event.content IS '사건 내용. 잠금 결과면 비콘과 GPS 목록 [F-RNT-03·07·16]';
COMMENT ON COLUMN device_event.received_via IS '받은 경로 [F-RNT-16]';
COMMENT ON COLUMN device_event.received_at IS '처음 받은 시각 [F-RNT-16]';
COMMENT ON COLUMN device_event.handling IS '처리 결과 [F-RNT-15·16]';
COMMENT ON COLUMN device_event.created_at IS '생성 시각';
COMMENT ON COLUMN device_event.updated_at IS '최종 변경 시각';

-- 3.19  앱이 보낸 서명 불일치 보고
CREATE TABLE signature_mismatch_report (
    report_id                           bigint GENERATED ALWAYS AS IDENTITY NOT NULL,
    bike_no                             varchar(10) NOT NULL,
    user_id                             varchar(40),
    rent_request_id                     varchar(40),
    candidate_results                   jsonb NOT NULL,
    recheck_result                      varchar(10) NOT NULL,
    is_counted                          boolean NOT NULL,
    reported_at                         timestamptz NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_signature_mismatch_report PRIMARY KEY (report_id)
);
COMMENT ON TABLE signature_mismatch_report IS '앱이 보낸 서명 불일치 보고';
COMMENT ON COLUMN signature_mismatch_report.report_id IS '보고 번호 [F-RNT-17]';
COMMENT ON COLUMN signature_mismatch_report.bike_no IS '자전거 식별번호 [F-RNT-17]';
COMMENT ON COLUMN signature_mismatch_report.user_id IS '보고한 회원 번호. 탈퇴 확정 때 NULL [F-RNT-17·27]';
COMMENT ON COLUMN signature_mismatch_report.rent_request_id IS '보고 때의 대여 요청 번호. 임시잠금 해제 중의 보고면 임시잠금 해제 요청 번호(D-RNT-253) [F-RNT-17]';
COMMENT ON COLUMN signature_mismatch_report.candidate_results IS '후보별 신호 세기와 마지막 실패 응답. 응답이 없던 후보는 응답이 비어 있음 [F-RNT-17]';
COMMENT ON COLUMN signature_mismatch_report.recheck_result IS '서버가 다시 확인한 결과 [F-RNT-17]';
COMMENT ON COLUMN signature_mismatch_report.is_counted IS '집계에 세는 보고인지. 한 이용자의 24시간 3대째부터(D-RNT-86), 확인할 수 없거나 늦게 도착한 보고(D-RNT-248)는 세지 않음 [F-RNT-17]';
COMMENT ON COLUMN signature_mismatch_report.reported_at IS '보고 시각 [F-RNT-17]';
COMMENT ON COLUMN signature_mismatch_report.created_at IS '생성 시각';
COMMENT ON COLUMN signature_mismatch_report.updated_at IS '최종 변경 시각';

-- 3.20  report가 전달한 잠금 해제 실패·반납 확인 실패 신고와 처리
CREATE TABLE user_report (
    report_id                           varchar(40) NOT NULL,
    report_type                         varchar(16) NOT NULL,
    target_type                         varchar(16) NOT NULL,
    target_id                           varchar(40) NOT NULL,
    user_id                             varchar(40),
    reported_at                         timestamptz NOT NULL,
    content                             text,
    latitude                            numeric(10,7),
    longitude                           numeric(10,7),
    locked_station_id                   varchar(40),
    is_theft_hold                       boolean DEFAULT false NOT NULL,
    is_slot_released                    boolean DEFAULT false NOT NULL,
    status                              varchar(10) DEFAULT 'RECEIVED' NOT NULL,
    resolution                          varchar(20),
    decision_id                         varchar(40),
    resolved_by                         varchar(40),
    resolved_at                         timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_user_report PRIMARY KEY (report_id)
);
COMMENT ON TABLE user_report IS 'report가 전달한 잠금 해제 실패·반납 확인 실패 신고와 처리';
COMMENT ON COLUMN user_report.report_id IS 'report가 발급한 신고 번호 [F-RNT-05·06·07]';
COMMENT ON COLUMN user_report.report_type IS '신고 종류 [F-RNT-05·06·07]';
COMMENT ON COLUMN user_report.target_type IS '신고 대상의 종류 [F-RNT-05·06·07]';
COMMENT ON COLUMN user_report.target_id IS '대상의 번호(대여 요청 번호 또는 대여 번호) [F-RNT-05·06·07]';
COMMENT ON COLUMN user_report.user_id IS '신고한 회원 번호. 탈퇴 확정 때 NULL [F-RNT-05·06·27]';
COMMENT ON COLUMN user_report.reported_at IS 'report가 저장한 신고 시각. 늦게 도착해도 이 시각으로 처리(D-RNT-114) [F-RNT-05·06]';
COMMENT ON COLUMN user_report.content IS '신고 내용 [F-RNT-07]';
COMMENT ON COLUMN user_report.latitude IS '신고 위치(위도). 반납 확인 실패는 필수 [F-RNT-06·07]';
COMMENT ON COLUMN user_report.longitude IS '신고 위치(경도) [F-RNT-06·07]';
COMMENT ON COLUMN user_report.locked_station_id IS '이용자가 잠갔다고 알린 대여소. 받은 번호 그대로라 대여소 사본에 없는 번호일 수 있음(D-RNT-106) [F-RNT-06·07]';
COMMENT ON COLUMN user_report.is_theft_hold IS '이 신고로 도난 보류를 걸었는지 [F-RNT-05·06·18]';
COMMENT ON COLUMN user_report.is_slot_released IS '이 신고로 이용자 선점 자리를 비웠는지. 24시간 3회 제한의 집계 대상 [F-RNT-05]';
COMMENT ON COLUMN user_report.status IS '상태 [F-RNT-05·06·07·29]';
COMMENT ON COLUMN user_report.resolution IS '처리 방식 [F-RNT-07]';
COMMENT ON COLUMN user_report.decision_id IS 'report의 결정 이력 번호 [F-RNT-07]';
COMMENT ON COLUMN user_report.resolved_by IS '처리한 관리자 계정 번호 [F-RNT-07]';
COMMENT ON COLUMN user_report.resolved_at IS '처리 시각 [F-RNT-07]';
COMMENT ON COLUMN user_report.created_at IS '생성 시각';
COMMENT ON COLUMN user_report.updated_at IS '최종 변경 시각';

-- 3.21  report·field-ops·bike가 번호를 붙여 보낸 요청의 처리 결과
CREATE TABLE external_request (
    request_type                        varchar(20) NOT NULL,
    request_id                          varchar(80) NOT NULL,
    bike_no                             varchar(10),
    observed_at                         timestamptz,
    content_hash                        varchar(64),
    result_code                         varchar(30) NOT NULL,
    result                              jsonb,
    processed_at                        timestamptz NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_external_request PRIMARY KEY (request_type, request_id)
);
COMMENT ON TABLE external_request IS 'report·field-ops·bike가 번호를 붙여 보낸 요청의 처리 결과';
COMMENT ON COLUMN external_request.request_type IS '요청 종류 [F-RNT-05·06·07·21·24·25]';
COMMENT ON COLUMN external_request.request_id IS '요청의 번호. 종류마다 다름 [F-RNT-05·06·07·21·24·25]';
COMMENT ON COLUMN external_request.bike_no IS '대상 자전거 [F-RNT-05·06·07·21·24·25]';
COMMENT ON COLUMN external_request.observed_at IS '현장에서 확인하거나 신고한 시각. 그 뒤 이용 상태가 바뀌었으면 거절하는 기준(D-RNT-122). 신고 처리 결정이면 관리자의 현장 확인 시각(D-RNT-177) [F-RNT-05·06·07·21·24·25]';
COMMENT ON COLUMN external_request.content_hash IS '받은 내용의 해시. 같은 번호가 다른 내용으로 오면 거절. 신고 처리 결정에는 반드시 있고(D-RNT-178) 현장 작업(D-RNT-195)과 report의 다른 요청(D-RNT-234)에도 넣음 [F-RNT-05·06·07·21·24·25]';
COMMENT ON COLUMN external_request.result_code IS '확정한 결과 코드. 거절이면 거절 사유 [F-RNT-05·06·07·21·24·25]';
COMMENT ON COLUMN external_request.result IS '처음 돌려준 응답. 같은 번호로 다시 오면 그대로 돌려줌 [F-RNT-05·06·07·21·24·25]';
COMMENT ON COLUMN external_request.processed_at IS '처리 시각 [F-RNT-05·06·07·21·24·25]';
COMMENT ON COLUMN external_request.created_at IS '생성 시각';
COMMENT ON COLUMN external_request.updated_at IS '최종 변경 시각';

-- 3.22  이상 건. 관리자 예외 목록에 보이는 것
CREATE TABLE anomaly (
    anomaly_id                          varchar(40) NOT NULL,
    anomaly_type                        varchar(30) NOT NULL,
    bike_no                             varchar(10),
    station_id                          varchar(40),
    related_id                          varchar(80),
    dedupe_key                          varchar(120),
    evidence                            jsonb NOT NULL,
    status                              varchar(10) DEFAULT 'OPEN' NOT NULL,
    closed_by                           varchar(40),
    closed_at                           timestamptz,
    close_memo                          varchar(500),
    occurred_at                         timestamptz NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_anomaly PRIMARY KEY (anomaly_id)
);
COMMENT ON TABLE anomaly IS '이상 건. 관리자 예외 목록에 보이는 것';
COMMENT ON COLUMN anomaly.anomaly_id IS '이상 건 번호(UUIDv7) [F-RNT-15]';
COMMENT ON COLUMN anomaly.anomaly_type IS '종류 [F-RNT-15]';
COMMENT ON COLUMN anomaly.bike_no IS '자전거 식별번호 [F-RNT-15]';
COMMENT ON COLUMN anomaly.station_id IS '대여소 [F-RNT-15]';
COMMENT ON COLUMN anomaly.related_id IS '관련 번호. 대여 번호, 대여 요청 번호, 신고 번호 등 [F-RNT-15]';
COMMENT ON COLUMN anomaly.dedupe_key IS '한 번만 남겨야 하는 이상 건의 키. 예: ''대여 번호:차수'', ''대여소:날짜''. 단말 메시지의 서명 불일치·소속 오류·무단 열림은 ''종류:자전거:날짜''(D-RNT-187), 실패 후 열림 증거는 ''종류:대여 요청 번호''(D-RNT-152), 센서 오류는 ''종류:요청 번호''(D-RNT-193), 서명 불일치 반복 보고는 ''종류:요청 번호''(F-RNT-17 E4), 요금 반영 지연과 모르는 대여 번호는 ''종류:대여 번호:차수''(D-RNT-231·233), 다른 지자체 대여소에서 발견은 ''종류:자전거:미회수가 된 시각:발견된 지자체''(D-RNT-239), 재고 수량 어긋남은 ''종류:대여소:바로잡은 차수''(D-RNT-107), 비콘 이상 의심은 ''종류:대여소:이상 종류:날짜''(D-RNT-250), 단말 비콘 인식 이상은 ''종류:자전거:날짜''(D-RNT-251) [F-RNT-09·15·16·17·20·22·30]';
COMMENT ON COLUMN anomaly.evidence IS '근거 [F-RNT-15]';
COMMENT ON COLUMN anomaly.status IS '처리 상태 [F-RNT-15]';
COMMENT ON COLUMN anomaly.closed_by IS '처리한 관리자 계정 번호. 시스템이 닫았으면 ''SYSTEM'' [F-RNT-15·22]';
COMMENT ON COLUMN anomaly.closed_at IS '닫은 시각 [F-RNT-15]';
COMMENT ON COLUMN anomaly.close_memo IS '관리자가 확인 후 닫을 때 적은 메모. 적지 않았거나 다른 방법으로 닫았으면 NULL [F-RNT-15]';
COMMENT ON COLUMN anomaly.occurred_at IS '생긴 시각 [F-RNT-15]';
COMMENT ON COLUMN anomaly.created_at IS '생성 시각';
COMMENT ON COLUMN anomaly.updated_at IS '최종 변경 시각';

-- 3.23  지자체 통신 장애 기간
CREATE TABLE comm_outage (
    outage_id                           bigint GENERATED ALWAYS AS IDENTITY NOT NULL,
    started_at                          timestamptz NOT NULL,
    ended_at                            timestamptz,
    lost_bike_count                     integer NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_comm_outage PRIMARY KEY (outage_id)
);
COMMENT ON TABLE comm_outage IS '지자체 통신 장애 기간';
COMMENT ON COLUMN comm_outage.outage_id IS '장애 번호 [F-RNT-20]';
COMMENT ON COLUMN comm_outage.started_at IS '시작 시각. 그때 끊긴 자전거들의 마지막 LTE 수신(그 뒤에 이용 상태나 현재 대여소가 바뀌었으면 바뀐 때) 가운데 가장 늦은 시각이고, 직전 장애의 ended_at보다 앞서지 않음(D-RNT-242). 알림 원인 번호에 씀 [F-RNT-20]';
COMMENT ON COLUMN comm_outage.ended_at IS '끝 시각. 진행 중이면 NULL [F-RNT-20]';
COMMENT ON COLUMN comm_outage.lost_bike_count IS '시작 때 함께 끊긴 자전거 수 [F-RNT-20]';
COMMENT ON COLUMN comm_outage.created_at IS '생성 시각';
COMMENT ON COLUMN comm_outage.updated_at IS '최종 변경 시각';

-- 3.24  대여소별 대여 가능 자전거 수와 직전 발행 차수
CREATE TABLE station_stock (
    station_id                          varchar(40) NOT NULL,
    available_count                     integer DEFAULT 0 NOT NULL,
    stock_seq                           bigint DEFAULT 0 NOT NULL,
    changed_at                          timestamptz NOT NULL,
    recounted_at                        timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_station_stock PRIMARY KEY (station_id)
);
COMMENT ON TABLE station_stock IS '대여소별 대여 가능 자전거 수와 직전 발행 차수';
COMMENT ON COLUMN station_stock.station_id IS '대여소 번호 [F-RNT-03·24·30]';
COMMENT ON COLUMN station_stock.available_count IS '대여 가능 자전거 수. 대기 + 운영 + 요청한 사용 제한 없음 + 단말 공개키 있음(D-RNT-70) [F-RNT-03·24·30]';
COMMENT ON COLUMN station_stock.stock_seq IS '재고 차수. 수량이 바뀔 때마다 1씩 올림. EV-RNT-05의 순서 기준 [F-RNT-03·24·30]';
COMMENT ON COLUMN station_stock.changed_at IS '수량이 마지막으로 바뀐 시각 [F-RNT-30]';
COMMENT ON COLUMN station_stock.recounted_at IS '마지막으로 다시 센 시각. 보낼 것이 없던 대여소도 남김 [F-RNT-30]';
COMMENT ON COLUMN station_stock.created_at IS '생성 시각';
COMMENT ON COLUMN station_stock.updated_at IS '최종 변경 시각';

-- 3.25  대여소에 보낸 비콘 점검 필요
CREATE TABLE beacon_check_notice (
    station_id                          varchar(40) NOT NULL,
    check_date                          date NOT NULL,
    fault_kind                          varchar(20) NOT NULL,
    case_count                          integer NOT NULL,
    evidence                            jsonb NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_beacon_check_notice PRIMARY KEY (station_id, check_date)
);
COMMENT ON TABLE beacon_check_notice IS '대여소에 보낸 비콘 점검 필요';
COMMENT ON COLUMN beacon_check_notice.station_id IS '대여소 번호 [F-RNT-20]';
COMMENT ON COLUMN beacon_check_notice.check_date IS '점검 기준일(KST). 근거가 된 잠금 가운데 가장 늦게 판정한 날짜(D-RNT-250) [F-RNT-20]';
COMMENT ON COLUMN beacon_check_notice.fault_kind IS '먼저 충족된 이상 종류 하나(D-RNT-156) [F-RNT-20]';
COMMENT ON COLUMN beacon_check_notice.case_count IS '그 종류의 건수 [F-RNT-20]';
COMMENT ON COLUMN beacon_check_notice.evidence IS '근거가 된 판정 번호 목록. 글자의 배열 [F-RNT-20]';
COMMENT ON COLUMN beacon_check_notice.created_at IS '생성 시각';
COMMENT ON COLUMN beacon_check_notice.updated_at IS '최종 변경 시각';

-- 3.26  대여소 사본. station이 원본
CREATE TABLE station_copy (
    station_id                          varchar(40) NOT NULL,
    station_version                     bigint NOT NULL,
    latitude                            numeric(10,7) NOT NULL,
    longitude                           numeric(10,7) NOT NULL,
    status                              varchar(16) NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_station_copy PRIMARY KEY (station_id)
);
COMMENT ON TABLE station_copy IS '대여소 사본. station이 원본';
COMMENT ON COLUMN station_copy.station_id IS '대여소 번호 [F-RNT-03·06·07·24·25·26]';
COMMENT ON COLUMN station_copy.station_version IS '대여소 버전. 더 큰 값만 반영 [F-RNT-26]';
COMMENT ON COLUMN station_copy.latitude IS '등록 위도. 반납 GPS와 비교 [F-RNT-03]';
COMMENT ON COLUMN station_copy.longitude IS '등록 경도 [F-RNT-03]';
COMMENT ON COLUMN station_copy.status IS '운영 상태 [F-RNT-03·24]';
COMMENT ON COLUMN station_copy.created_at IS '생성 시각';
COMMENT ON COLUMN station_copy.updated_at IS '최종 변경 시각';

-- 3.27  대여소에 설치된 비콘 사본
CREATE TABLE station_beacon_copy (
    beacon_id                           varchar(40) NOT NULL,
    station_id                          varchar(40) NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_station_beacon_copy PRIMARY KEY (beacon_id)
);
COMMENT ON TABLE station_beacon_copy IS '대여소에 설치된 비콘 사본';
COMMENT ON COLUMN station_beacon_copy.beacon_id IS '비콘 식별번호(고정 번호). ''지자체 번호-…'' [F-RNT-03·09]';
COMMENT ON COLUMN station_beacon_copy.station_id IS '설치된 대여소 [F-RNT-03·09]';
COMMENT ON COLUMN station_beacon_copy.created_at IS '생성 시각';
COMMENT ON COLUMN station_beacon_copy.updated_at IS '최종 변경 시각';

-- 3.28  운영 정책 버전 사본. policy가 원본
CREATE TABLE policy_copy (
    policy_version                      varchar(40) NOT NULL,
    change_seq                          bigint NOT NULL,
    effective_at                        timestamptz NOT NULL,
    charge_unit_minutes                 integer,
    unit_fee                            integer,
    grace_minutes                       integer,
    fee_cap                             integer,
    theft_hours                         integer,
    loss_hours                          integer,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_policy_copy PRIMARY KEY (policy_version)
);
COMMENT ON TABLE policy_copy IS '운영 정책 버전 사본. policy가 원본';
COMMENT ON COLUMN policy_copy.policy_version IS '지자체 정책 버전 [F-RNT-01·26]';
COMMENT ON COLUMN policy_copy.change_seq IS '이 버전을 받은 변경 순서 [F-RNT-26]';
COMMENT ON COLUMN policy_copy.effective_at IS '시행 시각. 지난 것 가운데 가장 늦은 버전이 현재 버전(같으면 변경 순서가 큰 것) [F-RNT-01·26]';
COMMENT ON COLUMN policy_copy.charge_unit_minutes IS '과금 단위(분) [F-RNT-01·03]';
COMMENT ON COLUMN policy_copy.unit_fee IS '단위 요금(원) [F-RNT-01·03]';
COMMENT ON COLUMN policy_copy.grace_minutes IS '유예시간(분) [F-RNT-01·03]';
COMMENT ON COLUMN policy_copy.fee_cap IS '요금 상한(원). NULL이면 상한 없음 [F-RNT-01·03]';
COMMENT ON COLUMN policy_copy.theft_hours IS '도난 기준(시간). 기본 4 [F-RNT-01·18]';
COMMENT ON COLUMN policy_copy.loss_hours IS '분실 기준(시간). 기본 24. 신호 끊김과 자동 분실의 기준 [F-RNT-20]';
COMMENT ON COLUMN policy_copy.created_at IS '생성 시각';
COMMENT ON COLUMN policy_copy.updated_at IS '최종 변경 시각';

-- 3.29  운영 정책 사본에 반영한 마지막 변경 순서
CREATE TABLE policy_sync (
    singleton_id                        smallint DEFAULT 1 NOT NULL,
    last_change_seq                     bigint DEFAULT 0 NOT NULL,
    checked_at                          timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_policy_sync PRIMARY KEY (singleton_id)
);
COMMENT ON TABLE policy_sync IS '운영 정책 사본에 반영한 마지막 변경 순서';
COMMENT ON COLUMN policy_sync.singleton_id IS '한 행만 두기 위한 고정값 [F-RNT-26]';
COMMENT ON COLUMN policy_sync.last_change_seq IS '마지막으로 반영한 변경 순서. 더 큰 것만 반영 [F-RNT-26]';
COMMENT ON COLUMN policy_sync.checked_at IS '원본과 마지막으로 비교한 시각. 1시간마다(안) [F-RNT-26]';
COMMENT ON COLUMN policy_sync.created_at IS '생성 시각';
COMMENT ON COLUMN policy_sync.updated_at IS '최종 변경 시각';

-- 3.30  이 지자체의 상태 사본. tenant가 원본
CREATE TABLE tenant_snapshot (
    singleton_id                        smallint DEFAULT 1 NOT NULL,
    current_status                      varchar(16) NOT NULL,
    is_rental_allowed                   boolean NOT NULL,
    applied_no                          bigint NOT NULL,
    applied_at                          timestamptz NOT NULL,
    latest_change_no                    bigint NOT NULL,
    reservation_no                      bigint,
    scheduled_status                    varchar(16),
    is_scheduled_rental_allowed         boolean,
    scheduled_at                        timestamptz,
    schedule_asked_at                   timestamptz,
    notified_applied_no                 bigint,
    cleanup_completed_at                timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_tenant_snapshot PRIMARY KEY (singleton_id)
);
COMMENT ON TABLE tenant_snapshot IS '이 지자체의 상태 사본. tenant가 원본';
COMMENT ON COLUMN tenant_snapshot.singleton_id IS '한 행만 두기 위한 고정값 [F-RNT-01·28]';
COMMENT ON COLUMN tenant_snapshot.current_status IS '적용 확정된 현재 상태 [F-RNT-01·28·29]';
COMMENT ON COLUMN tenant_snapshot.is_rental_allowed IS '현재 상태의 ''대여 시작 가능'' 판정값 [F-RNT-01]';
COMMENT ON COLUMN tenant_snapshot.applied_no IS '현재 적용 번호 [F-RNT-28]';
COMMENT ON COLUMN tenant_snapshot.applied_at IS '현재 상태가 적용된 시각 [F-RNT-28]';
COMMENT ON COLUMN tenant_snapshot.latest_change_no IS '예정 등록·교체·취소를 포함한 최신 변경 번호. 저장 회신(EV-RNT-13)에 담음 [F-RNT-26·28]';
COMMENT ON COLUMN tenant_snapshot.reservation_no IS '남은 예정의 예약 번호 [F-RNT-28]';
COMMENT ON COLUMN tenant_snapshot.scheduled_status IS '예정 상태 [F-RNT-01·28]';
COMMENT ON COLUMN tenant_snapshot.is_scheduled_rental_allowed IS '예정 상태의 판정값 [F-RNT-01]';
COMMENT ON COLUMN tenant_snapshot.scheduled_at IS '예정의 적용 시각. 지났으면 예정의 판정값으로 새 대여를 판정(D-RNT-55) [F-RNT-01·28]';
COMMENT ON COLUMN tenant_snapshot.schedule_asked_at IS '적용 시각 뒤 5분(안)이 지나 tenant에 한 번 물은 시각(D-RNT-137) [F-RNT-28]';
COMMENT ON COLUMN tenant_snapshot.notified_applied_no IS '대여 중 시민에게 운영 중지·종료를 알린 적용 번호(D-RNT-56) [F-RNT-28]';
COMMENT ON COLUMN tenant_snapshot.cleanup_completed_at IS '정리 완료 시각. 하루 한 번 대조 때 Tenant F-TNT-14 응답으로 받음. 이 시각이 든 날짜가 대조 마감 날짜(D-RNT-144) [F-RNT-29·32]';
COMMENT ON COLUMN tenant_snapshot.created_at IS '생성 시각';
COMMENT ON COLUMN tenant_snapshot.updated_at IS '최종 변경 시각';

-- 3.31  판정을 막았거나 신고받은 사본 한 건을 원본에 물은 시각
CREATE TABLE copy_sync_request (
    target_type                         varchar(10) NOT NULL,
    target_id                           varchar(40) NOT NULL,
    requested_at                        timestamptz NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_copy_sync_request PRIMARY KEY (target_type, target_id)
);
COMMENT ON TABLE copy_sync_request IS '판정을 막았거나 신고받은 사본 한 건을 원본에 물은 시각';
COMMENT ON COLUMN copy_sync_request.target_type IS '대상 종류 [F-RNT-01·03·06·07·24·25·26]';
COMMENT ON COLUMN copy_sync_request.target_id IS '대상 번호. 자전거 식별번호, 대여소 번호. 정책은 ''POLICY'' [F-RNT-01·03·06·07·24·25·26]';
COMMENT ON COLUMN copy_sync_request.requested_at IS '마지막으로 원본에 물은 시각 [F-RNT-01·03·06·07·24·25·26]';
COMMENT ON COLUMN copy_sync_request.created_at IS '생성 시각';
COMMENT ON COLUMN copy_sync_request.updated_at IS '최종 변경 시각';

-- 3.32  사본 대조 한 번의 결과
CREATE TABLE copy_reconcile_log (
    log_id                              bigint GENERATED ALWAYS AS IDENTITY NOT NULL,
    target_type                         varchar(10) NOT NULL,
    reconcile_date                      date NOT NULL,
    slot_no                             smallint DEFAULT 0 NOT NULL,
    started_at                          timestamptz NOT NULL,
    finished_at                         timestamptz,
    changed_count                       integer,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_copy_reconcile_log PRIMARY KEY (log_id)
);
COMMENT ON TABLE copy_reconcile_log IS '사본 대조 한 번의 결과';
COMMENT ON COLUMN copy_reconcile_log.log_id IS '기록 번호 [F-RNT-26]';
COMMENT ON COLUMN copy_reconcile_log.target_type IS '대조 대상 [F-RNT-26]';
COMMENT ON COLUMN copy_reconcile_log.reconcile_date IS '대조 기준일(KST) [F-RNT-26]';
COMMENT ON COLUMN copy_reconcile_log.slot_no IS '그 날의 몇 번째 대조인지. 하루 한 번이면 0, 정책은 시(0~23) [F-RNT-26]';
COMMENT ON COLUMN copy_reconcile_log.started_at IS '시작 시각 [F-RNT-26]';
COMMENT ON COLUMN copy_reconcile_log.finished_at IS '끝난 시각 [F-RNT-26]';
COMMENT ON COLUMN copy_reconcile_log.changed_count IS '끝낸 대조에서 다시 받아 바꾼 건수. 운영 경보는 이 값이 아니라 버전을 비교한 건수로 정함 [F-RNT-26]';
COMMENT ON COLUMN copy_reconcile_log.created_at IS '생성 시각';
COMMENT ON COLUMN copy_reconcile_log.updated_at IS '최종 변경 시각';

-- 3.33  이관 대여. 기존 지역 서비스에서 반납이 끝난 과거 대여
CREATE TABLE migrated_rental (
    history_id                          varchar(40) NOT NULL,
    legacy_org_id                       varchar(40) NOT NULL,
    legacy_rental_id                    varchar(80) NOT NULL,
    user_id                             varchar(40),
    bike_no                             varchar(10) NOT NULL,
    rent_station_id                     varchar(40) NOT NULL,
    return_station_id                   varchar(40) NOT NULL,
    started_at                          timestamptz NOT NULL,
    ended_at                            timestamptz NOT NULL,
    end_reason                          varchar(30) NOT NULL,
    legacy_fee                          integer,
    legacy_fee_unit                     varchar(10),
    content_hash                        varchar(64) NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_migrated_rental PRIMARY KEY (history_id)
);
COMMENT ON TABLE migrated_rental IS '이관 대여. 기존 지역 서비스에서 반납이 끝난 과거 대여';
COMMENT ON COLUMN migrated_rental.history_id IS '이력 번호. ''지자체 번호-UUIDv7'' [F-RNT-11·35]';
COMMENT ON COLUMN migrated_rental.legacy_org_id IS '기존 기관 식별값(legacyOrgId). 영문 대문자·숫자·밑줄 [F-RNT-35]';
COMMENT ON COLUMN migrated_rental.legacy_rental_id IS '기존 대여 번호. API-RNT-44도 80자 이하로 받음(D-RNT-166) [F-RNT-35]';
COMMENT ON COLUMN migrated_rental.user_id IS '회원 번호. 탈퇴 확정 때 NULL [F-RNT-11·27·35]';
COMMENT ON COLUMN migrated_rental.bike_no IS '자전거 식별번호 [F-RNT-35]';
COMMENT ON COLUMN migrated_rental.rent_station_id IS '출발 대여소 [F-RNT-35]';
COMMENT ON COLUMN migrated_rental.return_station_id IS '반납 대여소 [F-RNT-35]';
COMMENT ON COLUMN migrated_rental.started_at IS '대여 시각 [F-RNT-35]';
COMMENT ON COLUMN migrated_rental.ended_at IS '반납 시각 [F-RNT-35]';
COMMENT ON COLUMN migrated_rental.end_reason IS '종료 사유. integration이 모두타의 다섯 코드로 바꿔 준 값 [F-RNT-35]';
COMMENT ON COLUMN migrated_rental.legacy_fee IS '기존 서비스의 요금. 보여 주기만 하고 미납·정산에 넣지 않음 [F-RNT-11·35]';
COMMENT ON COLUMN migrated_rental.legacy_fee_unit IS '그 요금의 단위. KRW만 받음(D-RNT-166) [F-RNT-11·35]';
COMMENT ON COLUMN migrated_rental.content_hash IS '받은 내용의 해시. 같은 원본이 다른 내용으로 오면 거절 [F-RNT-35]';
COMMENT ON COLUMN migrated_rental.created_at IS '생성 시각';
COMMENT ON COLUMN migrated_rental.updated_at IS '최종 변경 시각';

-- 3.34  이관 대여 저장 요청 번호별 확정 결과
CREATE TABLE migration_request (
    reflect_request_id                  varchar(40) NOT NULL,
    outcome                             varchar(10) NOT NULL,
    history_id                          varchar(40),
    reject_reason                       varchar(20),
    content_hash                        varchar(64) NOT NULL,
    received_at                         timestamptz NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_migration_request PRIMARY KEY (reflect_request_id)
);
COMMENT ON TABLE migration_request IS '이관 대여 저장 요청 번호별 확정 결과';
COMMENT ON COLUMN migration_request.reflect_request_id IS 'integration의 반영 요청 번호 [F-RNT-35]';
COMMENT ON COLUMN migration_request.outcome IS '확정한 결과 [F-RNT-35]';
COMMENT ON COLUMN migration_request.history_id IS '저장했거나 연결한 이관 대여의 이력 번호 [F-RNT-35]';
COMMENT ON COLUMN migration_request.reject_reason IS '거절 사유 [F-RNT-35]';
COMMENT ON COLUMN migration_request.content_hash IS '받은 내용의 해시. 같은 번호가 다른 내용으로 오면 거절 [F-RNT-35]';
COMMENT ON COLUMN migration_request.received_at IS '받은 시각 [F-RNT-35]';
COMMENT ON COLUMN migration_request.created_at IS '생성 시각';
COMMENT ON COLUMN migration_request.updated_at IS '최종 변경 시각';

-- 3.35  탈퇴 확정을 처리한 기록
CREATE TABLE withdrawal_done (
    user_id                             varchar(40) NOT NULL,
    withdrawal_request_id               varchar(40) NOT NULL,
    confirmed_at                        timestamptz NOT NULL,
    cleaned_at                          timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_withdrawal_done PRIMARY KEY (user_id, withdrawal_request_id)
);
COMMENT ON TABLE withdrawal_done IS '탈퇴 확정을 처리한 기록';
COMMENT ON COLUMN withdrawal_done.user_id IS '회원 번호 [F-RNT-27·35]';
COMMENT ON COLUMN withdrawal_done.withdrawal_request_id IS '탈퇴 요청 번호 [F-RNT-27]';
COMMENT ON COLUMN withdrawal_done.confirmed_at IS '탈퇴가 확정된 시각(EV-ACC-04) [F-RNT-27]';
COMMENT ON COLUMN withdrawal_done.cleaned_at IS '이 지역의 본인 조회 연결과 개인정보 정리를 마친 시각 [F-RNT-27]';
COMMENT ON COLUMN withdrawal_done.created_at IS '생성 시각';
COMMENT ON COLUMN withdrawal_done.updated_at IS '최종 변경 시각';

-- 02  유일 제약과 검사 제약

-- rent_ticket
CREATE UNIQUE INDEX uq_ticket_user_valid ON rent_ticket (user_id)
    WHERE status = 'VALID';  -- 이용자당 유효한 시도권 하나. 새 사전 조회는 앞의 것을 무효로 바꾼 뒤 넣음
ALTER TABLE rent_ticket
    ADD CONSTRAINT ck_ticket_status CHECK (
        status IN ('VALID','USED','VOID')
    );  -- 허용된 상태만 저장
ALTER TABLE rent_ticket
    ADD CONSTRAINT ck_ticket_minutes CHECK (
        ride_minutes > 0
    );  -- 이용 시간은 양수

-- rent_request
CREATE UNIQUE INDEX uq_request_bike_pending ON rent_request (bike_no)
    WHERE status = 'PENDING_UNLOCK';  -- 한 자전거에 해제 대기 요청 하나
ALTER TABLE rent_request
    ADD CONSTRAINT ck_request_status CHECK (
        status IN ('PENDING_UNLOCK','CONFIRMED','FAILED')
    );  -- 허용된 상태만 저장
ALTER TABLE rent_request
    ADD CONSTRAINT ck_request_decided CHECK (
        (status = 'PENDING_UNLOCK') = (decided_at IS NULL) AND (status = 'PENDING_UNLOCK' OR decision_basis IS NOT NULL) AND (status <> 'FAILED' OR fail_reason IS NOT NULL)
    );  -- 끝난 요청에는 시각과 근거가, 실패에는 사유가 있음
ALTER TABLE rent_request
    ADD CONSTRAINT ck_request_results CHECK (
        (slot_result IS NULL OR slot_result IN ('TAKEN','REJECTED')) AND (pass_mark_result IS NULL OR pass_mark_result IN ('MARKED','REJECTED'))
    );  -- 허용된 결과만 저장
ALTER TABLE rent_request
    ADD CONSTRAINT ck_request_permit CHECK (
        last_permit_at IS NULL OR (slot_result IS NOT NULL AND slot_result = 'TAKEN' AND pass_mark_result IS NOT NULL AND pass_mark_result = 'MARKED')
    );  -- 두 결과가 기록되기 전에는 허가값을 발급하지 않음
ALTER TABLE rent_request
    ADD CONSTRAINT ck_request_key CHECK (
        status = 'PENDING_UNLOCK' OR session_key_enc IS NULL
    );  -- 해제 대기를 벗어나면 세션 키가 없음
ALTER TABLE rent_request
    ADD CONSTRAINT ck_request_minutes CHECK (
        ride_minutes > 0
    );  -- 이용 시간은 양수
ALTER TABLE rent_request
    ADD CONSTRAINT ck_request_device_key CHECK (
        octet_length(device_key) = 32
    );  -- 키 길이
ALTER TABLE rent_request
    ADD CONSTRAINT ck_request_slot_seq CHECK (
        slot_seq >= 0
    );  -- 첫 자리 잡기가 0이고 그 뒤로 커지기만 함

-- permit_token
CREATE UNIQUE INDEX uq_permit_nonce ON permit_token (request_id, device_nonce)
    WHERE device_nonce IS NOT NULL;  -- 같은 단말 난수에는 허가값 하나. 같은 허가값으로 두 번 열리지 않음
ALTER TABLE permit_token
    ADD CONSTRAINT ck_permit_purpose CHECK (
        purpose IN ('RENT','TEMP_UNLOCK','STATUS_CHECK') AND issue_no > 0
    );  -- 허용된 용도와 양수 발급 번호
ALTER TABLE permit_token
    ADD CONSTRAINT ck_permit_issued CHECK (
        num_nonnulls(device_nonce, permit_issued_at, permit_value) IN (0, 3)
    );  -- 난수, 허가값, 발급 시각은 함께 있음
ALTER TABLE permit_token
    ADD CONSTRAINT ck_permit_status_check CHECK (
        purpose <> 'STATUS_CHECK' OR permit_value IS NULL
    );  -- 상태 확인 토큰으로는 허가값을 발급하지 않음

-- rental
CREATE UNIQUE INDEX uq_rental_bike_open ON rental (bike_no)
    WHERE status <> 'ENDED';  -- 한 자전거에 진행 중 대여 하나
CREATE UNIQUE INDEX uq_rental_user_open ON rental (user_id)
    WHERE status <> 'ENDED';  -- 이 지자체에서 이용자당 진행 중 대여 하나. 전국 기준은 중앙의 이용자 선점 자리
ALTER TABLE rental
    ADD CONSTRAINT ck_rental_status CHECK (
        status IN ('RIDING','OVERDUE','ENDED')
    );  -- 허용된 상태만 저장
ALTER TABLE rental
    ADD CONSTRAINT ck_rental_end CHECK (
        (status = 'ENDED') = (ended_at IS NOT NULL) AND (ended_at IS NULL) = (end_reason IS NULL) AND (ended_at IS NULL) = (is_late_return IS NULL) AND (end_reason IS NULL OR end_reason IN ('RETURNED','ADMIN_RETURN','THEFT_CONVERTED','THEFT_REPORTED','ADMIN_CLOSED'))
    );  -- 끝난 대여에만 종료 값이 있음
ALTER TABLE rental
    ADD CONSTRAINT ck_rental_fee_items CHECK (
        num_nonnulls(policy_version, charge_unit_minutes, unit_fee, grace_minutes, theft_hours) IN (0, 5) AND (fee_cap IS NULL OR policy_version IS NOT NULL)
    );  -- 요금 항목은 한꺼번에 고정
ALTER TABLE rental
    ADD CONSTRAINT ck_rental_amounts CHECK (
        due_at > started_at AND fee_revision >= 0 AND (unit_fee IS NULL OR unit_fee >= 0) AND (charge_unit_minutes IS NULL OR charge_unit_minutes > 0) AND (fee_cap IS NULL OR fee_cap >= 0)
    );  -- 시각의 앞뒤와 음수 금지
ALTER TABLE rental
    ADD CONSTRAINT ck_rental_pending CHECK (
        NOT is_fee_pending OR (status = 'ENDED' AND fee_revision = 0)
    );  -- 요금 미확정 표시는 끝났고 확정 차수가 없는 대여에만
ALTER TABLE rental
    ADD CONSTRAINT ck_rental_hold CHECK (
        NOT is_theft_hold OR status <> 'ENDED'
    );  -- 도난 보류는 진행 중인 대여에만

-- rental_fee
ALTER TABLE rental_fee
    ADD CONSTRAINT ck_fee_amount CHECK (
        revision >= 1 AND amount >= 0 AND send_count >= 1
    );  -- 차수는 1부터, 금액은 0 이상
ALTER TABLE rental_fee
    ADD CONSTRAINT ck_fee_cause CHECK (
        (revision = 1) = (correction_cause IS NULL)
    );  -- 정정 원인은 차수 2부터
ALTER TABLE rental_fee
    ADD CONSTRAINT ck_fee_reason CHECK (
        end_reason IN ('RETURNED','ADMIN_RETURN','THEFT_CONVERTED','THEFT_REPORTED','ADMIN_CLOSED') AND (correction_cause IS NULL OR correction_cause IN ('EVIDENCE_RETURN','REPORT_RETURN','REPORT_NO_CHARGE','REPORT_END'))
    );  -- 허용된 코드만 저장
ALTER TABLE rental_fee
    ADD CONSTRAINT ck_fee_result CHECK (
        (billing_result IS NULL OR billing_result IN ('APPLIED','REJECTED','SUPERSEDED')) AND (billing_result IS NULL) = (result_at IS NULL) AND (billing_result IS NULL OR next_send_at IS NULL) AND ((billing_result IS NOT NULL AND billing_result = 'REJECTED') = (reject_reason IS NOT NULL))
    );  -- 결과를 받으면 재전송이 멈추고, 거절에만 사유가 있음

-- rental_end_record
ALTER TABLE rental_end_record
    ADD CONSTRAINT ck_endrec_reason CHECK (
        first_end_reason IN ('RETURNED','ADMIN_RETURN','THEFT_CONVERTED','THEFT_REPORTED','ADMIN_CLOSED')
    );  -- 허용된 종료 사유
ALTER TABLE rental_end_record
    ADD CONSTRAINT ck_endrec_unused CHECK (
        unused_fixed_on IS NULL OR NOT is_first_no_charge
    );  -- 처음부터 요금 없이 종료한 건은 미이용 정정에 넣지 않음

-- notice_sent
ALTER TABLE notice_sent
    ADD CONSTRAINT ck_notice_type CHECK (
        notice_type IN ('RETURN_DONE','RETURN_DENIED','LOCK_INCOMPLETE','DUE_SOON','OVERDUE_STARTED','THEFT_SOON','THEFT_CONVERTED','ADMIN_CHECKING','LATE_CONFIRMED','TENANT_STOPPED','COMM_OUTAGE')
    );  -- 허용된 알림 종류

-- temp_unlock_request
CREATE UNIQUE INDEX uq_unlock_open ON temp_unlock_request (rental_id)
    WHERE status IN ('ISSUED','PENDING_UNLOCK');  -- 대여마다 진행 중인 예비 경로 요청 하나
ALTER TABLE temp_unlock_request
    ADD CONSTRAINT ck_unlock_status CHECK (
        status IN ('ISSUED','PENDING_UNLOCK','UNLOCKED','FAILED','VOID') AND reason IN ('NO_SESSION','KEY_LOST')
    );  -- 허용된 값만 저장
ALTER TABLE temp_unlock_request
    ADD CONSTRAINT ck_unlock_decided CHECK (
        (status IN ('ISSUED','PENDING_UNLOCK')) = (decided_at IS NULL) AND (status = 'PENDING_UNLOCK' OR session_key_enc IS NULL)
    );  -- 끝난 요청에 시각이 있고 세션 키는 해제 대기에만

-- lock_judgement
ALTER TABLE lock_judgement
    ADD CONSTRAINT uq_judge_event UNIQUE (device_key, event_seq);  -- 잠금 한 건에 한 번만 판정하고 뒤집지 않음. LTE와 앱 경유가 함께 와도 한 건
ALTER TABLE lock_judgement
    ADD CONSTRAINT ck_judge_result CHECK (
        result IN ('RETURNED','TEMP_LOCKED','FOUND','RECORDED') AND (result = 'TEMP_LOCKED') = (deny_reason IS NOT NULL)
    );  -- 반납 불가에만 사유가 있음
ALTER TABLE lock_judgement
    ADD CONSTRAINT ck_judge_deny CHECK (
        deny_reason IS NULL OR deny_reason IN ('NO_BEACON','BEACON_UNKNOWN','STATION_CLOSED','GPS_TOO_FAR','OTHER_TENANT')
    );  -- 허용된 사유
ALTER TABLE lock_judgement
    ADD CONSTRAINT ck_judge_gps CHECK (
        gps_usable_count >= 0 AND (center_latitude IS NULL) = (center_longitude IS NULL) AND (distance_m IS NULL OR (center_latitude IS NOT NULL AND station_id IS NOT NULL AND distance_m >= 0))
    );  -- 거리는 가운데 위치와 대여소가 있을 때만
ALTER TABLE lock_judgement
    ADD CONSTRAINT ck_judge_returned CHECK (
        result <> 'RETURNED' OR (station_id IS NOT NULL AND rental_id IS NOT NULL)
    );  -- 반납에는 대여와 대여소가 있음

-- bike_copy
ALTER TABLE bike_copy
    ADD CONSTRAINT ck_bcopy_no CHECK (
        bike_no ~ '^[0-9]{3}-[0-9]{6}$'
    );  -- 식별번호 형식
ALTER TABLE bike_copy
    ADD CONSTRAINT ck_bcopy_status CHECK (
        operation_status IN ('ACTIVE','INSPECTION','DEVICE_CHECK') AND bike_version > 0
    );  -- 허용된 운영 상태와 양수 버전
ALTER TABLE bike_copy
    ADD CONSTRAINT ck_bcopy_keys CHECK (
        (current_public_key IS NULL OR octet_length(current_public_key) = 32) AND (previous_public_key IS NULL OR octet_length(previous_public_key) = 32) AND (previous_public_key IS NULL) = (previous_key_expires_at IS NULL)
    );  -- 키는 32바이트이고 이전 키에는 만료 시각이 있음

-- bike_usage
ALTER TABLE bike_usage
    ADD CONSTRAINT ck_usage_status CHECK (
        usage_status IN ('UNPLACED','IDLE','RENT_PENDING','RIDING','TEMP_LOCKED','IN_TRANSIT','IN_REPAIR','UNRECOVERED')
    );  -- 허용된 이용 상태
ALTER TABLE bike_usage
    ADD CONSTRAINT ck_usage_unrecovered CHECK (
        (usage_status = 'UNRECOVERED') = (unrecovered_reason IS NOT NULL) AND (unrecovered_reason IS NULL OR unrecovered_reason IN ('THEFT','LOST','UNLOCK_FAIL')) AND (NOT is_long_unrecovered OR usage_status = 'UNRECOVERED')
    );  -- 회수 사유와 장기 미회수는 미회수에만
ALTER TABLE bike_usage
    ADD CONSTRAINT ck_usage_refs CHECK (
        (usage_status = 'RENT_PENDING') = (rent_request_id IS NOT NULL) AND (usage_status IN ('RIDING','TEMP_LOCKED')) = (rental_id IS NOT NULL) AND (usage_status <> 'IDLE' OR current_station_id IS NOT NULL)
    );  -- 선점에는 대여 요청이, 대여 중·임시잠금에는 대여가, 대기에는 대여소가 있음
ALTER TABLE bike_usage
    ADD CONSTRAINT ck_usage_lost CHECK (
        (lost_cause IS NULL OR (lost_cause IN ('AUTO','NOT_FOUND','RECOVERY_FAIL') AND unrecovered_reason IS NOT NULL AND unrecovered_reason = 'LOST')) AND long_change_seq >= 0 AND (state_device_key IS NULL) = (state_event_seq IS NULL)
    );  -- 분실 원인은 분실에만

-- bike_last_seen
ALTER TABLE bike_last_seen
    ADD CONSTRAINT ck_seen_position CHECK (
        (last_latitude IS NULL) = (last_longitude IS NULL) AND (last_latitude IS NULL OR (last_latitude BETWEEN -90 AND 90 AND last_longitude BETWEEN -180 AND 180))
    );  -- 위치는 한 쌍이고 범위 안
ALTER TABLE bike_last_seen
    ADD CONSTRAINT ck_seen_beacon CHECK (
        (seen_beacon_id IS NULL) = (beacon_seen_at IS NULL) AND (other_tenant_id IS NULL) = (other_beacon_id IS NULL) AND (battery_percent IS NULL OR battery_percent BETWEEN 0 AND 100)
    );  -- 비콘과 인식 시각은 함께 있음
ALTER TABLE bike_last_seen
    ADD CONSTRAINT ck_seen_status_order CHECK (
        (status_device_key IS NULL) = (status_boot_no IS NULL) AND (status_device_key IS NULL) = (status_elapsed_ms IS NULL)
    );  -- 단말과 순서는 함께 있음

-- usage_restriction
CREATE UNIQUE INDEX uq_restr_active ON usage_restriction (bike_no, reason_type, COALESCE(basis_id, ''))
    WHERE status = 'ACTIVE';  -- 자전거·사유별(미회수 전환은 근거별) 활성 지정 하나. 풀린 뒤의 새 지정은 허용
ALTER TABLE usage_restriction
    ADD CONSTRAINT uq_restr_seq UNIQUE (bike_no, reason_type, set_seq);  -- 같은 순번으로 두 번 지정하지 않음
ALTER TABLE usage_restriction
    ADD CONSTRAINT ck_restr_reason CHECK (
        reason_type IN ('BREAKDOWN_REPORT','FIELD_FAULT','BAD_SIGNATURE','COMM_FAULT','POST_RIDE_CHECK','UNRECOVERED','LTE_FAULT') AND (reason_type = 'UNRECOVERED') = (basis_id IS NOT NULL)
    );  -- 허용된 사유. 근거 번호는 미회수 전환에만
ALTER TABLE usage_restriction
    ADD CONSTRAINT ck_restr_status CHECK (
        status IN ('ACTIVE','CLEARED') AND (status = 'CLEARED') = (cleared_at IS NOT NULL) AND (clear_seq IS NULL OR (status = 'CLEARED' AND clear_seq > set_seq)) AND set_seq > 0 AND applied_seq >= 0
    );  -- 풀린 지정에 시각이 있고 해제 순번은 지정 순번보다 큼
ALTER TABLE usage_restriction
    ADD CONSTRAINT ck_restr_repeat CHECK (
        repeat_station_id IS NULL OR reason_type = 'LTE_FAULT'
    );  -- 반복 끊김의 대여소는 LTE 이상에만

-- restriction_seq
ALTER TABLE restriction_seq
    ADD CONSTRAINT ck_rseq_seq CHECK (
        last_seq > 0 AND reason_type IN ('BREAKDOWN_REPORT','FIELD_FAULT','BAD_SIGNATURE','COMM_FAULT','POST_RIDE_CHECK','UNRECOVERED','LTE_FAULT')
    );  -- 양수 순번과 허용된 사유

-- device_cursor
ALTER TABLE device_cursor
    ADD CONSTRAINT ck_cursor_key CHECK (
        octet_length(device_key) = 32 AND ack_seq >= 0
    );  -- 키 길이와 음수 금지

-- device_boot_anchor
ALTER TABLE device_boot_anchor
    ADD CONSTRAINT ck_anchor_range CHECK (
        boot_from <= boot_to
    );  -- 범위의 앞뒤

-- device_event
ALTER TABLE device_event
    ADD CONSTRAINT ck_event_via CHECK (
        received_via IN ('LTE','APP','APP_SEALED') AND handling IN ('APPLIED','RECORDED','STALE','NOT_OWNED') AND elapsed_ms >= 0
    );  -- 허용된 값만 저장
ALTER TABLE device_event
    ADD CONSTRAINT ck_event_range CHECK (
        (occurred_from IS NULL) = (occurred_to IS NULL) AND (occurred_from IS NULL OR occurred_from <= occurred_to)
    );  -- 시각 범위는 한 쌍

-- signature_mismatch_report
ALTER TABLE signature_mismatch_report
    ADD CONSTRAINT ck_sigrep_recheck CHECK (
        recheck_result IN ('MISMATCH','MATCH')
    );  -- 허용된 결과

-- user_report
CREATE UNIQUE INDEX uq_report_target_open ON user_report (target_id)
    WHERE status = 'RECEIVED';  -- 같은 대상에 처리 전 신고 하나
CREATE UNIQUE INDEX uq_report_decision ON user_report (decision_id)
    WHERE decision_id IS NOT NULL;  -- 같은 결정은 한 번만 반영
ALTER TABLE user_report
    ADD CONSTRAINT ck_report_type CHECK (
        report_type IN ('UNLOCK_FAIL','RETURN_FAIL') AND target_type IN ('RENT_REQUEST','RENTAL') AND (report_type <> 'RETURN_FAIL' OR target_type = 'RENTAL')
    );  -- 허용된 종류. 반납 확인 실패의 대상은 대여
ALTER TABLE user_report
    ADD CONSTRAINT ck_report_status CHECK (
        status IN ('RECEIVED','FIXED','CLOSED') AND (status = 'RECEIVED') = (resolved_at IS NULL) AND (status = 'RECEIVED') = (resolution IS NULL) AND (resolution IS NULL OR resolution IN ('RETURN_FIX','NO_CHARGE_END','END_AND_CHECK','NO_FIX'))
    );  -- 처리된 신고에만 처리 방식과 시각이 있음
ALTER TABLE user_report
    ADD CONSTRAINT ck_report_position CHECK (
        (latitude IS NULL) = (longitude IS NULL) AND (latitude IS NULL OR (latitude BETWEEN -90 AND 90 AND longitude BETWEEN -180 AND 180)) AND (report_type <> 'RETURN_FAIL' OR latitude IS NOT NULL)
    );  -- 위치는 한 쌍이고 범위 안. 반납 확인 실패는 필수

-- external_request
ALTER TABLE external_request
    ADD CONSTRAINT ck_extreq_type CHECK (
        request_type IN ('UNLOCK_FAIL','RETURN_FAIL','THEFT_REPORT','BREAKDOWN','NOT_FOUND','LOCATION_FIX','SCAN','INBOUND','RECOVERY_FAIL','FIELD_FAULT','REPAIR_DONE','REPORT_DECISION')
    );  -- 허용된 요청 종류
ALTER TABLE external_request
    ADD CONSTRAINT ck_extreq_decision CHECK (
        request_type <> 'REPORT_DECISION' OR (content_hash IS NOT NULL AND result IS NOT NULL)
    );  -- D-RNT-178 신고 처리 결정에는 대조할 해시와 돌려줄 응답이 있음

-- anomaly
CREATE UNIQUE INDEX uq_anomaly_dedupe ON anomaly (dedupe_key)
    WHERE dedupe_key IS NOT NULL;  -- 같은 원인의 이상 건은 한 번. 요금 정정 최종 거절은 대여·차수당, LTE 음영 의심은 대여소·날짜당, 서명 불일치·소속 오류·무단 열림은 자전거·날짜당, 실패 후 열림 증거는 대여 요청당, 센서 오류는 요청 번호당, 서명 불일치 반복 보고는 요청 번호당, 다른 지자체 대여소에서 발견은 자전거가 미회수가 된 한 번에 지자체당, 재고 수량 어긋남은 대여소·바로잡은 차수당, 비콘 이상 의심은 대여소·이상 종류·날짜당, 단말 비콘 인식 이상은 자전거·날짜당
ALTER TABLE anomaly
    ADD CONSTRAINT ck_anomaly_type CHECK (
        anomaly_type IN ('UNAUTHORIZED_OPEN','BAD_SIGNATURE','NOT_OWNED','OPEN_AFTER_FAIL','SENSOR_ERROR','GPS_TOO_FAR','GPS_SHORT','BEACON_NOT_INSTALLED','BEACON_SCAN_FAULT','UNLOCK_AFTER_END','LOCK_AFTER_END','AUTO_FOUND','TIME_GAP','FEE_DELAY','FEE_REJECTED','STOCK_MISMATCH','SIGNATURE_REPEAT','LTE_SHADOW','BEACON_SUSPECT','FOUND_OTHER_TENANT','NO_FEE_ITEMS','UNKNOWN_RENTAL','RECOVERY_FAIL')
    );  -- 0.3의 23가지
ALTER TABLE anomaly
    ADD CONSTRAINT ck_anomaly_status CHECK (
        status IN ('OPEN','CLOSED') AND (status = 'CLOSED') = (closed_at IS NOT NULL) AND (closed_at IS NULL) = (closed_by IS NULL)
    );  -- 닫은 건에 처리자와 시각이 있음

-- comm_outage
CREATE UNIQUE INDEX uq_outage_open ON comm_outage ((true))
    WHERE ended_at IS NULL;  -- 진행 중인 장애는 하나. 두 pod가 동시에 판정해도 한 건
ALTER TABLE comm_outage
    ADD CONSTRAINT ck_outage_range CHECK (
        (ended_at IS NULL OR ended_at >= started_at) AND lost_bike_count >= 0
    );  -- 시각의 앞뒤

-- station_stock
ALTER TABLE station_stock
    ADD CONSTRAINT ck_stock_count CHECK (
        available_count >= 0 AND stock_seq >= 0
    );  -- 음수 금지

-- beacon_check_notice
ALTER TABLE beacon_check_notice
    ADD CONSTRAINT ck_bcheck_kind CHECK (
        fault_kind IN ('NO_BEACON','BEACON_UNKNOWN') AND case_count > 0
    );  -- 허용된 이상 종류

-- station_copy
ALTER TABLE station_copy
    ADD CONSTRAINT ck_scopy_status CHECK (
        status IN ('WAIT_INSTALL','OPERATING','PAUSED','CLOSED') AND station_version > 0
    );  -- 허용된 운영 상태
ALTER TABLE station_copy
    ADD CONSTRAINT ck_scopy_position CHECK (
        latitude BETWEEN -90 AND 90 AND longitude BETWEEN -180 AND 180
    );  -- 좌표 범위

-- policy_copy
ALTER TABLE policy_copy
    ADD CONSTRAINT ck_policy_values CHECK (
        (charge_unit_minutes IS NULL OR charge_unit_minutes > 0) AND (unit_fee IS NULL OR unit_fee >= 0) AND (grace_minutes IS NULL OR grace_minutes >= 0) AND (fee_cap IS NULL OR fee_cap >= 0) AND (theft_hours IS NULL OR theft_hours > 0) AND (loss_hours IS NULL OR loss_hours > 0)
    );  -- 값의 범위

-- policy_sync
ALTER TABLE policy_sync
    ADD CONSTRAINT ck_psync_single CHECK (
        singleton_id = 1 AND last_change_seq >= 0
    );  -- 한 행만 허용

-- tenant_snapshot
ALTER TABLE tenant_snapshot
    ADD CONSTRAINT ck_tenant_single CHECK (
        singleton_id = 1 AND current_status IN ('REGISTERED','READY','ACTIVE','PAUSED','ENDED') AND latest_change_no >= applied_no
    );  -- 한 행만 허용, 허용된 상태
ALTER TABLE tenant_snapshot
    ADD CONSTRAINT ck_tenant_schedule CHECK (
        num_nonnulls(reservation_no, scheduled_status, is_scheduled_rental_allowed, scheduled_at) IN (0, 4) AND (scheduled_status IS NULL OR scheduled_status IN ('REGISTERED','READY','ACTIVE','PAUSED','ENDED')) AND (schedule_asked_at IS NULL OR scheduled_at IS NOT NULL)
    );  -- 예정의 네 값은 함께 있음
ALTER TABLE tenant_snapshot
    ADD CONSTRAINT ck_tenant_cleanup CHECK (
        cleanup_completed_at IS NULL OR current_status = 'ENDED'
    );  -- 정리 완료는 운영 종료 뒤에만

-- copy_sync_request
ALTER TABLE copy_sync_request
    ADD CONSTRAINT ck_csync_type CHECK (
        target_type IN ('BIKE','STATION','POLICY')
    );  -- 허용된 대상

-- copy_reconcile_log
ALTER TABLE copy_reconcile_log
    ADD CONSTRAINT uq_recon_slot UNIQUE (target_type, reconcile_date, slot_no);  -- 같은 대조를 두 pod가 함께 돌지 않음
ALTER TABLE copy_reconcile_log
    ADD CONSTRAINT ck_recon_type CHECK (
        target_type IN ('BIKE','STATION','POLICY','TENANT') AND (finished_at IS NULL) = (changed_count IS NULL) AND (changed_count IS NULL OR changed_count >= 0)
    );  -- 허용된 대상. 끝난 대조에 건수가 있음

-- migrated_rental
ALTER TABLE migrated_rental
    ADD CONSTRAINT uq_mig_origin UNIQUE (legacy_org_id, legacy_rental_id);  -- 같은 원본은 한 번만 저장. 지자체는 스키마로 정해짐
ALTER TABLE migrated_rental
    ADD CONSTRAINT ck_mig_org CHECK (
        legacy_org_id ~ '^[A-Z0-9_]{1,40}$'
    );  -- 기존 기관 식별값 형식
ALTER TABLE migrated_rental
    ADD CONSTRAINT ck_mig_values CHECK (
        (legacy_fee IS NULL) = (legacy_fee_unit IS NULL) AND (legacy_fee IS NULL OR legacy_fee >= 0) AND (legacy_fee_unit IS NULL OR legacy_fee_unit = 'KRW') AND ended_at >= started_at
    );  -- 요금과 단위는 함께 있고 단위는 KRW뿐이며 반납이 대여보다 뒤
ALTER TABLE migrated_rental
    ADD CONSTRAINT ck_mig_reason CHECK (
        end_reason IN ('RETURNED','ADMIN_RETURN','THEFT_CONVERTED','THEFT_REPORTED','ADMIN_CLOSED')
    );  -- 허용된 종료 사유

-- migration_request
CREATE UNIQUE INDEX uq_migreq_saved ON migration_request (history_id)
    WHERE outcome = 'SAVED';  -- 이관 대여를 저장한 요청은 하나
ALTER TABLE migration_request
    ADD CONSTRAINT ck_migreq_outcome CHECK (
        outcome IN ('SAVED','LINKED','REJECTED') AND (outcome = 'REJECTED') = (history_id IS NULL) AND (outcome = 'REJECTED') = (reject_reason IS NOT NULL) AND (reject_reason IS NULL OR reject_reason IN ('WITHDRAWN'))
    );  -- 저장·연결에는 이력 번호가, 거절에는 사유가 있음

-- 03  외래 키(같은 스키마 안에서만)

ALTER TABLE rental
    ADD CONSTRAINT fk_rental_request FOREIGN KEY (rental_id)
    REFERENCES rent_request (rent_request_id);  -- 대여 요청
ALTER TABLE rental_fee
    ADD CONSTRAINT fk_fee_rental FOREIGN KEY (rental_id)
    REFERENCES rental (rental_id);  -- 대여
ALTER TABLE rental_end_record
    ADD CONSTRAINT fk_endrec_rental FOREIGN KEY (rental_id)
    REFERENCES rental (rental_id);  -- 대여
ALTER TABLE temp_unlock_request
    ADD CONSTRAINT fk_unlock_rental FOREIGN KEY (rental_id)
    REFERENCES rental (rental_id);  -- 대여
ALTER TABLE bike_usage
    ADD CONSTRAINT fk_usage_bike FOREIGN KEY (bike_no)
    REFERENCES bike_copy (bike_no);  -- 자전거 사본. 사본을 받을 때 미배치로 만듦
ALTER TABLE bike_last_seen
    ADD CONSTRAINT fk_seen_usage FOREIGN KEY (bike_no)
    REFERENCES bike_usage (bike_no);  -- 자전거 이용 정보
ALTER TABLE bike_usage_history
    ADD CONSTRAINT fk_uhist_usage FOREIGN KEY (bike_no)
    REFERENCES bike_usage (bike_no);  -- 자전거 이용 정보
ALTER TABLE usage_restriction
    ADD CONSTRAINT fk_restr_bike FOREIGN KEY (bike_no)
    REFERENCES bike_copy (bike_no);  -- 자전거 사본
ALTER TABLE device_boot_anchor
    ADD CONSTRAINT fk_anchor_cursor FOREIGN KEY (device_key)
    REFERENCES device_cursor (device_key);  -- 단말
ALTER TABLE station_beacon_copy
    ADD CONSTRAINT fk_beacon_station FOREIGN KEY (station_id)
    REFERENCES station_copy (station_id) ON DELETE CASCADE;  -- 대여소 사본
ALTER TABLE migration_request
    ADD CONSTRAINT fk_migreq_rental FOREIGN KEY (history_id)
    REFERENCES migrated_rental (history_id);  -- 이관 대여

-- 04  색인

CREATE INDEX ix_ticket_user ON rent_ticket (user_id);  -- 탈퇴 확정 때 그 회원의 시도권 모두 지우기(D-RNT-206)
CREATE INDEX ix_ticket_issued ON rent_ticket (issued_at)
    WHERE status <> 'USED';  -- 하루 한 번 정리 배치
CREATE INDEX ix_request_deadline ON rent_request (attempt_deadline_at)
    WHERE status = 'PENDING_UNLOCK';  -- 1분 주기로 마감이 지난 해제 대기 찾기
CREATE INDEX ix_request_user ON rent_request (user_id, approved_at DESC);  -- 번호 없는 대여 결과 확인과 신고 대상 찾기
CREATE INDEX ix_request_escalated ON rent_request (escalated_at)
    WHERE status = 'PENDING_UNLOCK' AND escalated_at IS NOT NULL;  -- 관리자의 결과 확인 중 목록
CREATE INDEX ix_request_escalated_decided ON rent_request (escalated_at, rent_request_id)
    WHERE status <> 'PENDING_UNLOCK' AND escalated_at IS NOT NULL;  -- 관리자 예외 목록의 처리된 이관 요청
CREATE INDEX ix_permit_issued ON permit_token (token_issued_at);  -- 정리 배치
CREATE INDEX ix_rental_due ON rental (due_at)
    WHERE status = 'RIDING';  -- 1분 주기 연체 전환과 종료 15분 전 알림
CREATE INDEX ix_rental_overdue ON rental (due_at)
    WHERE status = 'OVERDUE';  -- 1분 주기 도난 전환과 30분 전 알림
CREATE INDEX ix_rental_user ON rental (user_id, started_at DESC);  -- 지역 상세 조회와 신고 대상 찾기
CREATE INDEX ix_rental_started ON rental (started_at DESC);  -- 관리자 대여·반납 내역
CREATE INDEX ix_rental_bike ON rental (bike_no, started_at DESC);  -- 자전거별 대여 내역과 소속 확인
CREATE INDEX ix_rental_remaining ON rental (rental_id)
    WHERE status <> 'ENDED' OR fee_revision = 0 OR end_reason = 'THEFT_CONVERTED';  -- 정리 전 남은 대여 수
CREATE INDEX ix_fee_resend ON rental_fee (next_send_at)
    WHERE billing_result IS NULL;  -- 1분 주기로 다시 보낼 차수 찾기(한 번에 500건(안))
CREATE INDEX ix_fee_unsettled ON rental_fee (rental_id)
    WHERE billing_result IS NULL;  -- 정리 전 남은 대여 수와 반영 지연 확인
CREATE INDEX ix_fee_delay_alerted ON rental_fee (delay_alerted_at)
    WHERE delay_alerted_at IS NOT NULL;  -- 마지막으로 알린 시각과 그때 반영 전이던 대여 수 찾기(D-RNT-231)
CREATE INDEX ix_endrec_started ON rental_end_record (started_on, rental_id);  -- 날짜별 건수와 다시 집계 목록을 이어 받기
CREATE INDEX ix_endrec_recorded ON rental_end_record (first_recorded_on, rental_id);  -- 적립 대조 목록을 이어 받기
CREATE INDEX ix_endrec_resent ON rental_end_record (resent_on, rental_id)
    WHERE resent_on IS NOT NULL;  -- 정정 재전송 대조
CREATE INDEX ix_endrec_unused ON rental_end_record (unused_fixed_on, rental_id)
    WHERE unused_fixed_on IS NOT NULL;  -- 미이용 정정 대조
CREATE INDEX ix_notice_rental ON notice_sent (rental_id);  -- 대여의 알림 이력
CREATE INDEX ix_unlock_deadline ON temp_unlock_request (attempt_deadline_at)
    WHERE status = 'PENDING_UNLOCK';  -- 마감이 지난 해제 대기 찾기
CREATE INDEX ix_judge_rental ON lock_judgement (rental_id, locked_at);  -- 대여의 반납 판정 근거와 신고 처리 화면
CREATE INDEX ix_judge_beacon ON lock_judgement (judged_at)
    WHERE deny_reason IN ('NO_BEACON','BEACON_UNKNOWN');  -- 비콘 이상 의심과 단말 비콘 인식 이상을 셀 잠금(D-RNT-249)
CREATE INDEX ix_usage_station ON bike_usage (current_station_id)
    WHERE usage_status = 'IDLE';  -- 대여소별 재고 세기와 현장 현황
CREATE INDEX ix_usage_status ON bike_usage (usage_status, bike_no);  -- 자전거 목록과 도난·분실 목록
CREATE INDEX ix_usage_long_resend ON bike_usage (long_resend_at)
    WHERE long_resend_at IS NOT NULL;  -- 장기 미회수 다시 보내기
CREATE INDEX ix_seen_lte ON bike_last_seen (lte_received_at);  -- 5분 주기 LTE 이상 확인과 통신 장애 판정
CREATE INDEX ix_seen_located ON bike_last_seen (located_at);  -- 신호 끊김과 자동 분실 확인
CREATE INDEX ix_uhist_bike ON bike_usage_history (bike_no, changed_at DESC);  -- 자전거 상태 이력 조회
CREATE INDEX ix_uhist_changed ON bike_usage_history (changed_at);  -- 1년 지난 이력 정리
CREATE INDEX ix_restr_bike_active ON usage_restriction (bike_no)
    WHERE status = 'ACTIVE';  -- 대여 자격·재고·거치 판정에서 제한이 걸렸는지 확인
CREATE INDEX ix_restr_resend ON usage_restriction (next_send_at)
    WHERE next_send_at IS NOT NULL;  -- 반영되지 않은 요청 다시 보내기
CREATE INDEX ix_restr_lte ON usage_restriction (bike_no, requested_at)
    WHERE reason_type = 'LTE_FAULT';  -- 최근 7일 LTE 이상 지정 횟수
CREATE INDEX ix_cursor_bike ON device_cursor (bike_no);  -- 자전거의 단말 찾기
CREATE INDEX ix_event_bike ON device_event (bike_no, received_at DESC);  -- 자전거의 최근 사건과 신고 처리 근거
CREATE INDEX ix_event_rental ON device_event (rental_id)
    WHERE rental_id IS NOT NULL;  -- 대여의 단말 증거
CREATE INDEX ix_event_request ON device_event (request_id)
    WHERE request_id IS NOT NULL;  -- 대여 요청의 열림·미실행 증거
CREATE INDEX ix_event_received ON device_event (received_at);  -- 90일 지난 원문 정리
CREATE UNIQUE INDEX uq_sigrep_request ON signature_mismatch_report (rent_request_id);  -- 같은 요청 번호의 보고는 한 번
CREATE INDEX ix_sigrep_bike ON signature_mismatch_report (bike_no, reported_at)
    WHERE is_counted;  -- 24시간에 서로 다른 이용자 2명인지 집계
CREATE INDEX ix_sigrep_user ON signature_mismatch_report (user_id, reported_at);  -- 한 이용자가 24시간에 보고한 자전거 수. 다시 확인하니 서명이 맞은 보고는 뺌
CREATE INDEX ix_report_open ON user_report (reported_at)
    WHERE status = 'RECEIVED';  -- 처리 전 신고 목록과 정리 전 남은 수
CREATE INDEX ix_report_user ON user_report (user_id);  -- 탈퇴 확정 때 그 회원의 신고에서 회원 번호 지우기(D-RNT-35)
CREATE INDEX ix_report_target ON user_report (target_id);  -- 대여 한 건의 신고와 처리 결과
CREATE INDEX ix_report_user_release ON user_report (user_id, reported_at)
    WHERE is_slot_released;  -- 24시간 3회 제한 집계
CREATE INDEX ix_extreq_bike ON external_request (bike_no, processed_at DESC);  -- 자전거의 현장 작업 이력
CREATE INDEX ix_anomaly_open ON anomaly (anomaly_type, occurred_at DESC)
    WHERE status = 'OPEN';  -- 관리자 예외 목록
CREATE INDEX ix_anomaly_bike ON anomaly (bike_no, occurred_at DESC);  -- 자전거의 이상 건
CREATE INDEX ix_anomaly_closed ON anomaly (closed_at)
    WHERE status = 'CLOSED';  -- 처리 후 1년 지난 건 정리
CREATE INDEX ix_outage_started ON comm_outage (started_at DESC);  -- 장애 기간과 겹치는 끊김을 LTE 이상 횟수에서 빼기
CREATE INDEX ix_beacon_station ON station_beacon_copy (station_id);  -- 대여소의 비콘 목록
CREATE INDEX ix_policy_effective ON policy_copy (effective_at DESC, change_seq DESC);  -- 현재 버전 찾기
CREATE INDEX ix_mig_user ON migrated_rental (user_id, started_at DESC);  -- 지역 상세 조회
CREATE INDEX ix_mig_started ON migrated_rental (started_at DESC);  -- 관리자 대여·반납 내역
CREATE INDEX ix_migreq_history ON migration_request (history_id);  -- 이관 대여에 연결된 번호
CREATE INDEX ix_wdone_pending ON withdrawal_done (confirmed_at)
    WHERE cleaned_at IS NULL;  -- 정리하다 멈춘 건 이어 하기

-- 05  공통 테이블(공통 API·DB 규격 10장). 쓰지 않는 공통 테이블은 만들지 않는다(Rent_ERD.md 5장).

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
COMMENT ON TABLE outbox_event IS '보낼 이벤트. 업무 변경과 같은 트랜잭션에서 넣는다';
ALTER TABLE outbox_event
    ADD CONSTRAINT ck_outbox_status CHECK (
        status IN ('PENDING', 'SENT', 'FAILED') AND attempt_count >= 0
        AND (tenant_id IS NULL OR tenant_id ~ '^[0-9]{3}$')
    );
CREATE INDEX ix_outbox_pending ON outbox_event (next_attempt_at)
    WHERE status = 'PENDING';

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

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON rent_ticket
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON rent_request
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON permit_token
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON rental
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON rental_fee
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON rental_end_record
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON notice_sent
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON temp_unlock_request
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON lock_judgement
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON bike_copy
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON bike_usage
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON bike_last_seen
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON bike_usage_history
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON usage_restriction
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON restriction_seq
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON device_cursor
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON device_boot_anchor
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON device_event
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON signature_mismatch_report
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON user_report
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON external_request
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON anomaly
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON comm_outage
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON station_stock
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON beacon_check_notice
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON station_copy
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON station_beacon_copy
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON policy_copy
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON policy_sync
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON tenant_snapshot
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON copy_sync_request
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON copy_reconcile_log
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON migrated_rental
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON migration_request
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON withdrawal_done
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON outbox_event
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();

COMMIT;
