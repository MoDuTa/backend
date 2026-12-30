-- 모두타 데이터베이스 설계안 · PostgreSQL
-- 사용법   새 DB 또는 비어 있는 대상 스키마에서 파일 전체를 단독으로 실행한다.
-- 주의     현재 운영 중인 DB의 변경 스크립트로 사용하지 않는다.
-- 범위     데이터 삭제, 계정 발급, 권한 부여, 외부 서비스 호출은 포함하지 않는다.
--          애플리케이션은 서비스 전용 계정(central_rental_app)과 이 스키마만 사용한다.

BEGIN;

-- 모두타   /   Rental · 대여(중앙)   /   central_rental
-- 기준  Rent_ERD.md · 공통 API·DB 규격 5·7·10장
-- 업무 9개, 공통 0개(없음). 다른 서비스의 번호는 참조값으로만 저장한다.
-- 같은 이름의 테이블이 이미 있으면 실패한다.
-- 지역 rental(r{지자체 번호}_rental)의 테이블은 Rent_ERD.sql에 있다.
CREATE SCHEMA IF NOT EXISTS central_rental;
SET LOCAL search_path TO central_rental;

-- 01  업무 테이블

-- 3.36  이용자 선점 자리. 이용자 한 명이 전국에서 대여 하나만 갖게 하는 행
CREATE TABLE user_slot (
    user_id                             varchar(40) NOT NULL,
    slot_status                         varchar(16) DEFAULT 'EMPTY' NOT NULL,
    tenant_id                           varchar(3),
    rent_request_id                     varchar(40),
    slot_seq                            integer DEFAULT 0 NOT NULL,
    occupied_at                         timestamptz,
    withdrawal_request_id               varchar(40),
    withdrawal_accepted_at              timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_user_slot PRIMARY KEY (user_id)
);
COMMENT ON TABLE user_slot IS '이용자 선점 자리. 이용자 한 명이 전국에서 대여 하나만 갖게 하는 행';
COMMENT ON COLUMN user_slot.user_id IS '회원 번호 [F-RNT-27·33]';
COMMENT ON COLUMN user_slot.slot_status IS '자리 상태 [F-RNT-27·33]';
COMMENT ON COLUMN user_slot.tenant_id IS '자리를 차지한 지자체 번호 [F-RNT-10·33]';
COMMENT ON COLUMN user_slot.rent_request_id IS '자리를 차지한 대여 요청 번호(= 대여 번호) [F-RNT-10·33]';
COMMENT ON COLUMN user_slot.slot_seq IS '자리를 잡은 자리 차수. 첫 자리 잡기는 0. 이보다 앞 차수의 해제는 자리를 비우지 않음(D-RNT-211) [F-RNT-33]';
COMMENT ON COLUMN user_slot.occupied_at IS '자리에 들어온 시각 [F-RNT-33]';
COMMENT ON COLUMN user_slot.withdrawal_request_id IS '자리를 잠근 탈퇴 요청 번호 [F-RNT-27]';
COMMENT ON COLUMN user_slot.withdrawal_accepted_at IS '그 탈퇴의 접수 시각. 더 이른 접수의 잠금만 덮음 [F-RNT-27]';
COMMENT ON COLUMN user_slot.created_at IS '생성 시각';
COMMENT ON COLUMN user_slot.updated_at IS '최종 변경 시각';

-- 3.37  해제한 대여 요청 번호와 해제 이력
CREATE TABLE slot_release (
    rent_request_id                     varchar(40) NOT NULL,
    slot_seq                            integer NOT NULL,
    user_id                             varchar(40) NOT NULL,
    tenant_id                           varchar(3) NOT NULL,
    release_reason                      varchar(20) NOT NULL,
    fee_revision                        integer,
    fee_amount                          integer,
    was_occupied                        boolean NOT NULL,
    released_at                         timestamptz NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_slot_release PRIMARY KEY (rent_request_id, slot_seq)
);
COMMENT ON TABLE slot_release IS '해제한 대여 요청 번호와 해제 이력';
COMMENT ON COLUMN slot_release.rent_request_id IS '해제한 대여 요청 번호 [F-RNT-33]';
COMMENT ON COLUMN slot_release.slot_seq IS '해제의 자리 차수. 이 차수까지 잡은 자리를 비움(D-RNT-211) [F-RNT-33]';
COMMENT ON COLUMN slot_release.user_id IS '회원 번호 [F-RNT-33]';
COMMENT ON COLUMN slot_release.tenant_id IS '지자체 번호 [F-RNT-33]';
COMMENT ON COLUMN slot_release.release_reason IS '해제 사유 [F-RNT-33]';
COMMENT ON COLUMN slot_release.fee_revision IS '대여 종료면 최초 해제에 담긴 확정 차수. 미확정이면 NULL [F-RNT-33]';
COMMENT ON COLUMN slot_release.fee_amount IS '그 확정 요금(원) [F-RNT-33]';
COMMENT ON COLUMN slot_release.was_occupied IS '해제 때 그 번호가 자리에 있었는지. 없었어도 기록함(E4) [F-RNT-33]';
COMMENT ON COLUMN slot_release.released_at IS '처음 해제를 처리한 시각 [F-RNT-33]';
COMMENT ON COLUMN slot_release.created_at IS '생성 시각';
COMMENT ON COLUMN slot_release.updated_at IS '최종 변경 시각';

-- 3.38  대여별 반영 대기 요금과 billing이 반영한 차수
CREATE TABLE rental_fee_state (
    rental_id                           varchar(40) NOT NULL,
    tenant_id                           varchar(3) NOT NULL,
    user_id                             varchar(40),
    first_amount                        integer,
    is_blocking                         boolean DEFAULT false NOT NULL,
    applied_revision                    integer,
    registered_at                       timestamptz,
    cleared_at                          timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_rental_fee_state PRIMARY KEY (rental_id)
);
COMMENT ON TABLE rental_fee_state IS '대여별 반영 대기 요금과 billing이 반영한 차수';
COMMENT ON COLUMN rental_fee_state.rental_id IS '대여 번호 [F-RNT-22·33]';
COMMENT ON COLUMN rental_fee_state.tenant_id IS '지자체 번호. 대여 번호 앞 3자리 [F-RNT-33]';
COMMENT ON COLUMN rental_fee_state.user_id IS '회원 번호. 반영 완료만 먼저 받은 모르는 대여는 NULL(E6) [F-RNT-33]';
COMMENT ON COLUMN rental_fee_state.first_amount IS '첫 확정(차수 1)의 요금(원). 받기 전에는 NULL [F-RNT-33]';
COMMENT ON COLUMN rental_fee_state.is_blocking IS '이 대여가 새 대여를 막는지. 차수 1이 0원보다 크고 반영 전일 때만 참 [F-RNT-01·27·33]';
COMMENT ON COLUMN rental_fee_state.applied_revision IS 'billing이 반영 완료를 알린 가장 큰 차수. 최종 거절은 기록하지 않음 [F-RNT-22·33]';
COMMENT ON COLUMN rental_fee_state.registered_at IS '막기를 건 시각 [F-RNT-33]';
COMMENT ON COLUMN rental_fee_state.cleared_at IS '막기를 푼 시각 [F-RNT-33]';
COMMENT ON COLUMN rental_fee_state.created_at IS '생성 시각';
COMMENT ON COLUMN rental_fee_state.updated_at IS '최종 변경 시각';

-- 3.39  탈퇴 요청별 잠금 기록
CREATE TABLE withdrawal_lock (
    user_id                             varchar(40) NOT NULL,
    withdrawal_request_id               varchar(40) NOT NULL,
    status                              varchar(10) NOT NULL,
    accepted_at                         timestamptz,
    closed_at                           timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_withdrawal_lock PRIMARY KEY (user_id, withdrawal_request_id)
);
COMMENT ON TABLE withdrawal_lock IS '탈퇴 요청별 잠금 기록';
COMMENT ON COLUMN withdrawal_lock.user_id IS '회원 번호 [F-RNT-27]';
COMMENT ON COLUMN withdrawal_lock.withdrawal_request_id IS '탈퇴 요청 번호. account가 발급 [F-RNT-27]';
COMMENT ON COLUMN withdrawal_lock.status IS '상태 [F-RNT-27·34]';
COMMENT ON COLUMN withdrawal_lock.accepted_at IS '탈퇴 접수 시각. 해제가 잠금보다 먼저 온 행은 NULL [F-RNT-27]';
COMMENT ON COLUMN withdrawal_lock.closed_at IS '해제되거나 확정된 시각 [F-RNT-27]';
COMMENT ON COLUMN withdrawal_lock.created_at IS '생성 시각';
COMMENT ON COLUMN withdrawal_lock.updated_at IS '최종 변경 시각';

-- 3.40  중앙 이용 내역. 종료된 대여와 이관 대여를 이용자별로 모은 것
CREATE TABLE ride_history (
    ride_id                             varchar(40) NOT NULL,
    tenant_id                           varchar(3) NOT NULL,
    user_id                             varchar(40),
    bike_no                             varchar(10),
    started_at                          timestamptz,
    due_at                              timestamptz,
    ended_at                            timestamptz,
    rent_station_id                     varchar(40),
    return_station_id                   varchar(40),
    rent_station_name                   text,
    return_station_name                 text,
    end_reason                          varchar(30),
    is_late_return                      boolean,
    fee_revision                        integer,
    fee_amount                          integer,
    legacy_fee_unit                     varchar(10),
    is_end_received                     boolean DEFAULT false NOT NULL,
    is_detail_preserved                 boolean DEFAULT false NOT NULL,
    retention_until                     timestamptz,
    unlinked_at                         timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_ride_history PRIMARY KEY (ride_id)
);
COMMENT ON TABLE ride_history IS '중앙 이용 내역. 종료된 대여와 이관 대여를 이용자별로 모은 것';
COMMENT ON COLUMN ride_history.ride_id IS '대여 번호 또는 이관 대여의 이력 번호. 앞 3자리는 지자체 번호 [F-RNT-11·34]';
COMMENT ON COLUMN ride_history.tenant_id IS '지자체 번호. 철거 뒤에는 이전 지자체 번호로 남음 [F-RNT-11·34]';
COMMENT ON COLUMN ride_history.user_id IS '회원 번호. 요금만 먼저 받은 행과 탈퇴로 연결을 끊은 행은 NULL [F-RNT-11·34]';
COMMENT ON COLUMN ride_history.bike_no IS '자전거 식별번호 [F-RNT-11·34]';
COMMENT ON COLUMN ride_history.started_at IS '시작 시각 [F-RNT-11·34]';
COMMENT ON COLUMN ride_history.due_at IS '반납 예정 시각. 대여 종료(EV-RNT-03)나 철거 전 보존으로 받음. 이관 대여와 요금만 먼저 받은 행은 NULL(D-RNT-169) [F-RNT-12·34]';
COMMENT ON COLUMN ride_history.ended_at IS '종료 시각. 최신 차수의 값 [F-RNT-11·34]';
COMMENT ON COLUMN ride_history.rent_station_id IS '대여 대여소 [F-RNT-11·34]';
COMMENT ON COLUMN ride_history.return_station_id IS '반납 대여소 [F-RNT-11·34]';
COMMENT ON COLUMN ride_history.rent_station_name IS '철거 전 보존 때 받은 대여 대여소 이름. station 원본과 같이 길이 제한 없이 원문 그대로 둠(D-RNT-167). 철거 뒤에는 station에 물을 수 없음 [F-RNT-34]';
COMMENT ON COLUMN ride_history.return_station_name IS '철거 전 보존 때 받은 반납 대여소 이름. 원문 그대로(D-RNT-167) [F-RNT-34]';
COMMENT ON COLUMN ride_history.end_reason IS '종료 사유. 최신 차수의 값 [F-RNT-11·34]';
COMMENT ON COLUMN ride_history.is_late_return IS '철거 전 보존 때 받은 늦은 반납 표시. 보존 전의 행과 이관 대여는 NULL(D-RNT-214) [F-RNT-12·34]';
COMMENT ON COLUMN ride_history.fee_revision IS '반영한 확정 차수. 요금 미확정이면 NULL [F-RNT-11·34]';
COMMENT ON COLUMN ride_history.fee_amount IS '확정 요금(원). 이관 대여는 기존 서비스의 요금 [F-RNT-11·34]';
COMMENT ON COLUMN ride_history.legacy_fee_unit IS '이관 대여의 기존 요금 단위. 지역 rental이 KRW만 받아 저장한 값을 그대로 옮김(D-RNT-166). 화면에는 구분 없이 보여 줌(D-RNT-129) [F-RNT-11·34]';
COMMENT ON COLUMN ride_history.is_end_received IS '대여 종료, 이관 대여 저장, 철거 전 상세 보존 가운데 하나로 내역을 받았는지. 요금만 먼저 온 행은 거짓이고 목록에 보이지 않음 [F-RNT-34]';
COMMENT ON COLUMN ride_history.is_detail_preserved IS '철거 전 상세 보존으로 지역의 상세를 넘겨받았는지 [F-RNT-34]';
COMMENT ON COLUMN ride_history.retention_until IS '원본에서 승계한 보존 만료 시각. 복사나 재전송으로 늘리지 않음(D-RNT-153) [F-RNT-34]';
COMMENT ON COLUMN ride_history.unlinked_at IS '탈퇴 확정으로 본인 조회 연결을 끊은 시각 [F-RNT-34]';
COMMENT ON COLUMN ride_history.created_at IS '생성 시각';
COMMENT ON COLUMN ride_history.updated_at IS '최종 변경 시각';

-- 3.41  철거 전 보존으로 넘겨받은 차수별 요금 정정 이력
CREATE TABLE ride_fee_history (
    ride_id                             varchar(40) NOT NULL,
    revision                            integer NOT NULL,
    amount                              integer NOT NULL,
    end_reason                          varchar(30) NOT NULL,
    ended_at                            timestamptz NOT NULL,
    correction_cause                    varchar(30),
    confirmed_at                        timestamptz NOT NULL,
    billing_result                      varchar(10),
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_ride_fee_history PRIMARY KEY (ride_id, revision)
);
COMMENT ON TABLE ride_fee_history IS '철거 전 보존으로 넘겨받은 차수별 요금 정정 이력';
COMMENT ON COLUMN ride_fee_history.ride_id IS '대여 번호 [F-RNT-34]';
COMMENT ON COLUMN ride_fee_history.revision IS '확정 차수 [F-RNT-34]';
COMMENT ON COLUMN ride_fee_history.amount IS '그 차수의 확정 요금(원) [F-RNT-34]';
COMMENT ON COLUMN ride_fee_history.end_reason IS '그 차수의 종료 사유 [F-RNT-34]';
COMMENT ON COLUMN ride_fee_history.ended_at IS '그 차수의 종료 시각 [F-RNT-34]';
COMMENT ON COLUMN ride_fee_history.correction_cause IS '정정 원인 [F-RNT-34]';
COMMENT ON COLUMN ride_fee_history.confirmed_at IS '확정한 시각 [F-RNT-34]';
COMMENT ON COLUMN ride_fee_history.billing_result IS 'billing 처리 결과 [F-RNT-34]';
COMMENT ON COLUMN ride_fee_history.created_at IS '생성 시각';
COMMENT ON COLUMN ride_fee_history.updated_at IS '최종 변경 시각';

-- 3.42  철거 전 보존으로 넘겨받은 이용자 신고와 처리 결과
CREATE TABLE ride_report_history (
    ride_id                             varchar(40) NOT NULL,
    report_id                           varchar(40) NOT NULL,
    report_type                         varchar(16) NOT NULL,
    reported_at                         timestamptz NOT NULL,
    status                              varchar(10) NOT NULL,
    resolution                          varchar(20),
    resolved_at                         timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_ride_report_history PRIMARY KEY (ride_id, report_id)
);
COMMENT ON TABLE ride_report_history IS '철거 전 보존으로 넘겨받은 이용자 신고와 처리 결과';
COMMENT ON COLUMN ride_report_history.ride_id IS '대여 번호 [F-RNT-34]';
COMMENT ON COLUMN ride_report_history.report_id IS '신고 번호 [F-RNT-34]';
COMMENT ON COLUMN ride_report_history.report_type IS '신고 종류 [F-RNT-34]';
COMMENT ON COLUMN ride_report_history.reported_at IS '신고 시각 [F-RNT-34]';
COMMENT ON COLUMN ride_report_history.status IS '상태 [F-RNT-34]';
COMMENT ON COLUMN ride_report_history.resolution IS '처리 방식 [F-RNT-34]';
COMMENT ON COLUMN ride_report_history.resolved_at IS '처리 시각 [F-RNT-34]';
COMMENT ON COLUMN ride_report_history.created_at IS '생성 시각';
COMMENT ON COLUMN ride_report_history.updated_at IS '최종 변경 시각';

-- 3.43  철거 전 상세 인수의 검증 기록
CREATE TABLE handover_verification (
    prev_tenant_id                      varchar(3) NOT NULL,
    end_applied_no                      bigint NOT NULL,
    verify_round                        integer NOT NULL,
    base_at                             timestamptz NOT NULL,
    source_count                        integer NOT NULL,
    received_count                      integer NOT NULL,
    missing_count                       integer NOT NULL,
    mismatch_count                      integer NOT NULL,
    query_results                       jsonb NOT NULL,
    verified_at                         timestamptz NOT NULL,
    verified_by                         varchar(40) NOT NULL,
    is_passed                           boolean NOT NULL,
    invalidated_at                      timestamptz,
    switched_at                         timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_handover_verification PRIMARY KEY (prev_tenant_id, end_applied_no, verify_round)
);
COMMENT ON TABLE handover_verification IS '철거 전 상세 인수의 검증 기록';
COMMENT ON COLUMN handover_verification.prev_tenant_id IS '이전 지자체 번호 [F-RNT-34]';
COMMENT ON COLUMN handover_verification.end_applied_no IS '운영 종료의 적용 번호 [F-RNT-34]';
COMMENT ON COLUMN handover_verification.verify_round IS '검증 차수. 다시 검증할 때마다 1씩 올림 [F-RNT-34]';
COMMENT ON COLUMN handover_verification.base_at IS '원본을 읽은 기준 시각 [F-RNT-34]';
COMMENT ON COLUMN handover_verification.source_count IS '원본 건수 [F-RNT-34]';
COMMENT ON COLUMN handover_verification.received_count IS '인수한 건수 [F-RNT-34]';
COMMENT ON COLUMN handover_verification.missing_count IS '누락 수 [F-RNT-34]';
COMMENT ON COLUMN handover_verification.mismatch_count IS '불일치 수. 최종 차수가 다른 건, 원본에 없는데 중앙에 있는 건, 회원 연결이 맞지 않는 건(D-RNT-202) [F-RNT-34]';
COMMENT ON COLUMN handover_verification.query_results IS '권한별 조회 결과(시민 본인, 지자체 관리자, 중앙 관리자마다 조회 건수와 성공 여부, D-RNT-162). 개인정보를 담지 않음 [F-RNT-34]';
COMMENT ON COLUMN handover_verification.verified_at IS '검증 시각 [F-RNT-34]';
COMMENT ON COLUMN handover_verification.verified_by IS '검증한 담당자 계정 번호 [F-RNT-34]';
COMMENT ON COLUMN handover_verification.is_passed IS '일치와 조회 성공을 모두 확인했는지 [F-RNT-34]';
COMMENT ON COLUMN handover_verification.invalidated_at IS '검증을 무효로 한 시각. 원본이 바뀌었거나 회원과 연결된 건이 하나도 남지 않았을 때(D-RNT-203) [F-RNT-34]';
COMMENT ON COLUMN handover_verification.switched_at IS '이 검증으로 조회처를 중앙으로 전환한 시각 [F-RNT-11·34]';
COMMENT ON COLUMN handover_verification.created_at IS '생성 시각';
COMMENT ON COLUMN handover_verification.updated_at IS '최종 변경 시각';

-- 3.44  인수 검증에서 나눠 받은 원본의 번호와 최종 차수
CREATE TABLE handover_digest (
    prev_tenant_id                      varchar(3) NOT NULL,
    end_applied_no                      bigint NOT NULL,
    verify_round                        integer NOT NULL,
    base_at                             timestamptz NOT NULL,
    ride_id                             varchar(40) NOT NULL,
    fee_revision                        integer NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_handover_digest PRIMARY KEY (prev_tenant_id, end_applied_no, verify_round, base_at, ride_id)
);
COMMENT ON TABLE handover_digest IS '인수 검증에서 나눠 받은 원본의 번호와 최종 차수. 대조를 확정하면 지움';
COMMENT ON COLUMN handover_digest.prev_tenant_id IS '이전 지자체 번호 [F-RNT-34]';
COMMENT ON COLUMN handover_digest.end_applied_no IS '운영 종료의 적용 번호 [F-RNT-34]';
COMMENT ON COLUMN handover_digest.verify_round IS '검증 차수 [F-RNT-34]';
COMMENT ON COLUMN handover_digest.base_at IS '원본을 읽은 기준 시각. 원본을 다시 읽으면 바뀜 [F-RNT-34]';
COMMENT ON COLUMN handover_digest.ride_id IS '대여 번호 또는 이관 대여의 이력 번호 [F-RNT-34]';
COMMENT ON COLUMN handover_digest.fee_revision IS '원본의 최종 차수. 이관 대여와 미확정은 0 [F-RNT-34]';
COMMENT ON COLUMN handover_digest.created_at IS '생성 시각. 남은 행을 지우는 기준';
COMMENT ON COLUMN handover_digest.updated_at IS '최종 변경 시각';

-- 02  유일 제약과 검사 제약

-- user_slot
CREATE UNIQUE INDEX uq_slot_request ON user_slot (rent_request_id)
    WHERE rent_request_id IS NOT NULL;  -- 대여 요청 하나가 두 자리를 차지하지 않음
ALTER TABLE user_slot
    ADD CONSTRAINT ck_slot_status CHECK (
        slot_status IN ('EMPTY','OCCUPIED','WITHDRAW_LOCKED')
    );  -- 허용된 상태만 저장
ALTER TABLE user_slot
    ADD CONSTRAINT ck_slot_occupied CHECK (
        (slot_status = 'OCCUPIED') = (rent_request_id IS NOT NULL) AND num_nonnulls(tenant_id, rent_request_id, occupied_at) IN (0, 3) AND slot_seq >= 0 AND (slot_status = 'OCCUPIED' OR slot_seq = 0)
    );  -- 대여 요청·대여가 차지했을 때만 지자체, 번호, 차수가 있음
ALTER TABLE user_slot
    ADD CONSTRAINT ck_slot_withdraw CHECK (
        (slot_status = 'WITHDRAW_LOCKED') = (withdrawal_request_id IS NOT NULL) AND (withdrawal_request_id IS NULL) = (withdrawal_accepted_at IS NULL)
    );  -- 탈퇴 잠금일 때만 탈퇴 요청 번호가 있음
ALTER TABLE user_slot
    ADD CONSTRAINT ck_slot_tenant CHECK (
        tenant_id IS NULL OR tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식

-- slot_release
ALTER TABLE slot_release
    ADD CONSTRAINT ck_release_reason CHECK (
        release_reason IN ('RENTAL_ENDED','REQUEST_FAILED','REPORT_RELEASED')
    );  -- 허용된 해제 사유
ALTER TABLE slot_release
    ADD CONSTRAINT ck_release_fee CHECK (
        (fee_revision IS NULL) = (fee_amount IS NULL) AND (fee_revision IS NULL OR (fee_revision >= 1 AND fee_amount >= 0 AND release_reason = 'RENTAL_ENDED'))
    );  -- 요금과 차수는 함께 있고 대여 종료에만
ALTER TABLE slot_release
    ADD CONSTRAINT ck_release_seq CHECK (
        slot_seq >= 0
    );  -- 차수의 범위
ALTER TABLE slot_release
    ADD CONSTRAINT ck_release_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식

-- rental_fee_state
ALTER TABLE rental_fee_state
    ADD CONSTRAINT ck_feestate_block CHECK (
        NOT is_blocking OR (user_id IS NOT NULL AND first_amount IS NOT NULL AND first_amount > 0 AND applied_revision IS NULL AND registered_at IS NOT NULL)
    );  -- 막는 요금은 0원보다 큰 첫 확정이고 반영 전
ALTER TABLE rental_fee_state
    ADD CONSTRAINT ck_feestate_values CHECK (
        (first_amount IS NULL OR first_amount >= 0) AND (applied_revision IS NULL OR applied_revision >= 1) AND (cleared_at IS NULL OR registered_at IS NOT NULL)
    );  -- 값의 범위
ALTER TABLE rental_fee_state
    ADD CONSTRAINT ck_feestate_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식

-- withdrawal_lock
CREATE UNIQUE INDEX uq_wlock_active ON withdrawal_lock (user_id)
    WHERE status = 'LOCKED';  -- 회원당 걸려 있는 잠금 하나
ALTER TABLE withdrawal_lock
    ADD CONSTRAINT ck_wlock_status CHECK (
        status IN ('LOCKED','RELEASED','CONFIRMED') AND (status = 'LOCKED') = (closed_at IS NULL) AND (status = 'RELEASED' OR accepted_at IS NOT NULL)
    );  -- 걸려 있을 때만 종료 시각이 빔

-- ride_history
ALTER TABLE ride_history
    ADD CONSTRAINT ck_ride_end CHECK (
        NOT is_end_received OR (started_at IS NOT NULL AND ended_at IS NOT NULL AND end_reason IS NOT NULL AND bike_no IS NOT NULL AND ended_at >= started_at)
    );  -- 종료를 받은 행에는 내역 값이 있음
ALTER TABLE ride_history
    ADD CONSTRAINT ck_ride_due CHECK (
        due_at IS NULL OR (started_at IS NOT NULL AND due_at > started_at)
    );  -- 반납 예정 시각은 시작 시각 뒤
ALTER TABLE ride_history
    ADD CONSTRAINT ck_ride_fee CHECK (
        (fee_revision IS NULL OR fee_revision >= 1) AND (fee_amount IS NULL OR fee_amount >= 0) AND (legacy_fee_unit IS NULL OR (fee_amount IS NOT NULL AND fee_revision IS NULL)) AND (fee_revision IS NULL OR fee_amount IS NOT NULL)
    );  -- 차수가 있으면 요금이 있고, 이관 대여의 요금에는 차수가 없음
ALTER TABLE ride_history
    ADD CONSTRAINT ck_ride_id CHECK (
        left(ride_id, 3) = tenant_id
    );  -- 번호 앞자리와 지자체 번호가 같음
ALTER TABLE ride_history
    ADD CONSTRAINT ck_ride_tenant CHECK (
        tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식

-- ride_fee_history
ALTER TABLE ride_fee_history
    ADD CONSTRAINT ck_ridefee_values CHECK (
        revision >= 1 AND amount >= 0
    );  -- 값의 범위

-- handover_verification
CREATE UNIQUE INDEX uq_verify_switched ON handover_verification (prev_tenant_id)
    WHERE switched_at IS NOT NULL;  -- 지자체마다 유효한 전환은 하나
ALTER TABLE handover_verification
    ADD CONSTRAINT ck_verify_counts CHECK (
        verify_round >= 1 AND source_count >= 0 AND received_count >= 0 AND missing_count >= 0 AND mismatch_count >= 0
    );  -- 음수 금지
ALTER TABLE handover_verification
    ADD CONSTRAINT ck_verify_pass CHECK (
        (NOT is_passed OR (missing_count = 0 AND mismatch_count = 0 AND source_count = received_count)) AND (switched_at IS NULL OR (is_passed AND invalidated_at IS NULL))
    );  -- 통과는 누락·불일치가 0일 때만, 전환은 유효한 통과 검증으로만
ALTER TABLE handover_verification
    ADD CONSTRAINT ck_verify_tenant CHECK (
        prev_tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식

-- handover_digest
ALTER TABLE handover_digest
    ADD CONSTRAINT ck_digest_values CHECK (
        verify_round >= 1 AND fee_revision >= 0
    );  -- 값의 범위
ALTER TABLE handover_digest
    ADD CONSTRAINT ck_digest_ride CHECK (
        left(ride_id, 3) = prev_tenant_id
    );  -- 번호 앞자리와 지자체 번호가 같음
ALTER TABLE handover_digest
    ADD CONSTRAINT ck_digest_tenant CHECK (
        prev_tenant_id ~ '^[0-9]{3}$'
    );  -- 지자체 번호 형식

-- 03  외래 키(같은 스키마 안에서만)

ALTER TABLE ride_fee_history
    ADD CONSTRAINT fk_ridefee_ride FOREIGN KEY (ride_id)
    REFERENCES ride_history (ride_id) ON DELETE CASCADE;  -- 중앙 이용 내역
ALTER TABLE ride_report_history
    ADD CONSTRAINT fk_riderep_ride FOREIGN KEY (ride_id)
    REFERENCES ride_history (ride_id) ON DELETE CASCADE;  -- 중앙 이용 내역

-- 04  색인

CREATE INDEX ix_release_user ON slot_release (user_id, released_at DESC);  -- 이용자의 해제 이력. 탈퇴 확정 때 삭제
CREATE INDEX ix_feestate_user ON rental_fee_state (user_id)
    WHERE is_blocking;  -- 이용자에게 막는 요금이 있는지 확인. 대여 가능 조회, 자리 잡기, 탈퇴 잠금
CREATE INDEX ix_feestate_unlink ON rental_fee_state (user_id)
    WHERE user_id IS NOT NULL;  -- 탈퇴 확정 때 그 회원의 행에서 회원 번호를 지움
CREATE INDEX ix_wlock_confirmed ON withdrawal_lock (user_id)
    WHERE status = 'CONFIRMED';  -- 탈퇴가 확정된 회원인지 확인. 그 뒤의 이관 대여 저장을 넣지 않음
CREATE INDEX ix_ride_user ON ride_history (user_id, started_at DESC)
    WHERE is_end_received;  -- 시민의 이용 내역 목록(기본 3개월, 한 번에 최대 1년, 20건(안)씩)
CREATE INDEX ix_ride_tenant ON ride_history (tenant_id, started_at DESC)
    WHERE is_detail_preserved;  -- 철거된 지자체의 관리자 대여·반납 내역 조회
CREATE INDEX ix_ride_retention ON ride_history (retention_until)
    WHERE retention_until IS NOT NULL;  -- 보존 만료 정리

-- 05  공통 테이블(공통 API·DB 규격 10장). 쓰지 않는 공통 테이블은 만들지 않는다(Rent_ERD.md 5장).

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

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON user_slot
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON slot_release
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON rental_fee_state
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON withdrawal_lock
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON ride_history
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON ride_fee_history
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON ride_report_history
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON handover_verification
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON handover_digest
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();

COMMIT;
