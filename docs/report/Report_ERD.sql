-- 모두타 데이터베이스 설계안 · PostgreSQL
-- 사용법   새 DB 또는 비어 있는 대상 스키마에서 파일 전체를 단독으로 실행한다.
-- 주의     현재 운영 중인 DB의 변경 스크립트로 사용하지 않는다.
-- 범위     데이터 삭제, 계정 발급, 권한 부여, 외부 서비스 호출은 포함하지 않는다.
--          애플리케이션은 서비스 전용 계정(r001_report_app)과 이 스키마만 사용한다.

BEGIN;

-- 모두타   /   Report · 신고   /   r001_report
-- 기준  Report_ERD.md · 공통 API·DB 규격 5·7·10장
-- 업무 7개, 공통 1개(outbox_event). 다른 서비스의 번호는 참조값으로만 저장한다.
-- 같은 이름의 테이블이 이미 있으면 실패한다.

CREATE SCHEMA IF NOT EXISTS r001_report;
SET LOCAL search_path TO r001_report;

-- 01  업무 테이블

-- 3.1  시민이 등록한 신고 한 건. 접수 반영, 현재 상태, 공개 답변, 종결 결과를 함께 가짐
CREATE TABLE report (
    report_id                           varchar(40) NOT NULL,
    request_key                         varchar(80) NOT NULL,
    reporter_id                         varchar(40) NOT NULL,
    report_type                         varchar(16) NOT NULL,
    sub_type                            varchar(16),
    is_riding_at_report                 boolean DEFAULT false NOT NULL,
    is_loss_in_use                      boolean DEFAULT false NOT NULL,
    bike_no                             varchar(10),
    rental_id                           varchar(40),
    rent_request_id                     varchar(40),
    unlock_target                       varchar(16),
    content                             varchar(500),
    location_lat                        numeric(10,7),
    location_lng                        numeric(10,7),
    locked_station_id                   varchar(40),
    session_end_evidence                jsonb,
    received_at                         timestamptz NOT NULL,
    status                              varchar(16) DEFAULT 'RECEIVED' NOT NULL,
    version                             bigint DEFAULT 1 NOT NULL,
    intake_status                       varchar(12) NOT NULL,
    intake_result                       varchar(30),
    intake_reject_code                  varchar(60),
    is_pending_guided                   boolean DEFAULT false NOT NULL,
    intake_resolved_at                  timestamptz,
    is_theft_hold                       boolean DEFAULT false NOT NULL,
    hold_released_at                    timestamptz,
    final_decision                      varchar(20),
    public_reply                        varchar(500),
    replied_at                          timestamptz,
    reply_seq                           integer DEFAULT 0 NOT NULL,
    close_reason                        varchar(20),
    closed_at                           timestamptz,
    closure_event_id                    bigint,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_report PRIMARY KEY (report_id)
);
COMMENT ON TABLE report IS '시민이 등록한 신고 한 건. 접수 반영, 현재 상태, 공개 답변, 종결 결과를 함께 가짐';
COMMENT ON COLUMN report.report_id IS '신고 번호. report가 발급(UUIDv7). rental의 접수 반영(F-RNT-05·06·21·25)에 멱등 키로 줌 [F-RPT-01~07·09]';
COMMENT ON COLUMN report.request_key IS '시민 앱이 보낸 요청 고유값 [F-RPT-01]';
COMMENT ON COLUMN report.reporter_id IS '신고자 회원 번호. Gateway가 붙인 X-User-ID [F-RPT-01·02·04]';
COMMENT ON COLUMN report.report_type IS '신고 유형 [F-RPT-01~07]';
COMMENT ON COLUMN report.sub_type IS '세부 구분. 이용·반납 문제와 고장에만 있음 [F-RPT-01~04·06]';
COMMENT ON COLUMN report.is_riding_at_report IS '신고 당시 대여 진행 중 여부. 대여에 연결된 신고에서만 참이 될 수 있고 고장·기타 문의·비이용 중 분실은 항상 거짓(D-RPT-23). 도난 처리로 대여가 끝나도 바꾸지 않음 [F-RPT-01]';
COMMENT ON COLUMN report.is_loss_in_use IS '이용 중 분실 여부. 접수 때 정하고 바꾸지 않음 [F-RPT-01]';
COMMENT ON COLUMN report.bike_no IS '대상 자전거 식별번호. 고장·비이용 중 분실은 시민 입력, 대여에 연결된 신고는 rental이 답한 값 [F-RPT-01~04·06·07]';
COMMENT ON COLUMN report.rental_id IS '대여 번호. rental의 값 [F-RPT-01·02·04]';
COMMENT ON COLUMN report.rent_request_id IS '대여 요청 번호. 대여 시작 때의 잠금 해제 실패에만 있음 [F-RPT-01·02]';
COMMENT ON COLUMN report.unlock_target IS '잠금 해제 실패의 대상 구분 [F-RPT-01]';
COMMENT ON COLUMN report.content IS '신고 내용. 이용·반납 문제는 선택. 입력하면 5~500자(D-RPT-22) [F-RPT-01·02·04·06]';
COMMENT ON COLUMN report.location_lat IS '신고 위치 위도. 이용·반납 문제 전용(안, 7장) [F-RPT-01·02·04]';
COMMENT ON COLUMN report.location_lng IS '신고 위치 경도 [F-RPT-01·02·04]';
COMMENT ON COLUMN report.locked_station_id IS '시민이 고른 잠근 대여소. 반납 확인 실패에만. station의 값 [F-RPT-01]';
COMMENT ON COLUMN report.session_end_evidence IS '시민 앱이 낸 세션 종료 증거 원문. rental에 그대로 전달하려고 둠 [F-RPT-01]';
COMMENT ON COLUMN report.received_at IS '접수 시각. report가 신고를 처음 저장한 시각이며 rental에 신고 시각으로 줌. 뒤에 바꾸지 않음 [F-RPT-01·02·04·05·07·09]';
COMMENT ON COLUMN report.status IS '신고 상태(0.3) [F-RPT-01~09]';
COMMENT ON COLUMN report.version IS '신고 버전. 상태·결정·답변이 바뀔 때마다 1 증가 [F-RPT-03·07]';
COMMENT ON COLUMN report.intake_status IS 'rental 접수 반영 상태(D-RPT-18) [F-RPT-01·02·04~06·08]';
COMMENT ON COLUMN report.intake_result IS 'rental이 답한 반영 결과 코드(자리 비움, 도난 보류, 신고만 접수 등). 값 목록은 rental API에서 정함 [F-RPT-01]';
COMMENT ON COLUMN report.intake_reject_code IS 'rental이 거절한 사유 코드 [F-RPT-01]';
COMMENT ON COLUMN report.is_pending_guided IS '시민에게 ''처리 중''으로 안내했는지. 뒤늦은 미등록 거절을 EV-RPT-04로 알릴지 정함 [F-RPT-01]';
COMMENT ON COLUMN report.intake_resolved_at IS '접수 반영이 확정 또는 거절로 끝난 시각 [F-RPT-01]';
COMMENT ON COLUMN report.is_theft_hold IS '접수 때 rental이 도난 보류를 실제로 걸었는지 [F-RPT-01·09]';
COMMENT ON COLUMN report.hold_released_at IS 'rental이 신고 처리(F-RNT-07)를 받아들여 보류가 끝난 시각 [F-RPT-03·09]';
COMMENT ON COLUMN report.final_decision IS '최종 처리 결정. 수락된 결정의 값 [F-RPT-02·03·06]';
COMMENT ON COLUMN report.public_reply IS '현재 시민 공개 답변 [F-RPT-02~04]';
COMMENT ON COLUMN report.replied_at IS '답변 시각. 마지막으로 쓰거나 고친 시각 [F-RPT-02~04]';
COMMENT ON COLUMN report.reply_seq IS '답변 차수. report_reply의 마지막 차수. 0이면 미답변 [F-RPT-03]';
COMMENT ON COLUMN report.close_reason IS '종료 사유 [F-RPT-01~03·07]';
COMMENT ON COLUMN report.closed_at IS '종결 시각 [F-RPT-02·07]';
COMMENT ON COLUMN report.closure_event_id IS '이 신고를 닫은 종결 사건. 입고 센터와 기준 시각은 그 행에서 읽음 [F-RPT-02·07]';
COMMENT ON COLUMN report.created_at IS '생성 시각';
COMMENT ON COLUMN report.updated_at IS '최종 변경 시각';

-- 3.2  처리 담당자의 처리 결정 한 번과 rental 반영 결과
CREATE TABLE report_decision (
    decision_id                         varchar(40) NOT NULL,
    report_id                           varchar(40) NOT NULL,
    decision                            varchar(20) NOT NULL,
    handling_method                     varchar(20),
    return_station_id                   varchar(40),
    site_result                         varchar(12),
    site_checked_at                     timestamptz,
    site_station_id                     varchar(40),
    memo                                varchar(300),
    public_reply                        varchar(500),
    actor_id                            varchar(40) NOT NULL,
    actor_role                          varchar(16) NOT NULL,
    request_id                          varchar(80) NOT NULL,
    decided_at                          timestamptz NOT NULL,
    status                              varchar(12) NOT NULL,
    status_before                       varchar(16) NOT NULL,
    status_after                        varchar(16),
    rental_result                       varchar(30),
    reject_code                         varchar(60),
    result_detail                       jsonb,
    check_count                         integer DEFAULT 0 NOT NULL,
    resolved_at                         timestamptz,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_report_decision PRIMARY KEY (decision_id)
);
COMMENT ON TABLE report_decision IS '처리 담당자의 처리 결정 한 번과 rental 반영 결과';
COMMENT ON COLUMN report_decision.decision_id IS '결정 이력 번호. report가 발급(UUIDv7). rental의 F-RNT-07·25에 멱등 키로 주고, 미발견은 미회수 전환의 근거 번호가 됨(Rent D-RNT-154) [F-RPT-02·03]';
COMMENT ON COLUMN report_decision.report_id IS '신고 번호 [F-RPT-02·03]';
COMMENT ON COLUMN report_decision.decision IS '처리 결정 [F-RPT-02·03]';
COMMENT ON COLUMN report_decision.handling_method IS 'rental F-RNT-07에 보낼 처리 방식. 이용·반납 문제의 결정에만 있음 [F-RPT-03]';
COMMENT ON COLUMN report_decision.return_station_id IS '반납 보정의 반납 대여소 [F-RPT-03]';
COMMENT ON COLUMN report_decision.site_result IS '대여소 현장 확인 결과 [F-RPT-03]';
COMMENT ON COLUMN report_decision.site_checked_at IS '현장 확인 시각. 반납 보정에서는 선택(D-RPT-25) [F-RPT-03]';
COMMENT ON COLUMN report_decision.site_station_id IS '위치 정정에서 확인한 대여소 [F-RPT-03]';
COMMENT ON COLUMN report_decision.memo IS '내부 메모. 처리 담당자만 봄 [F-RPT-02·03]';
COMMENT ON COLUMN report_decision.public_reply IS '이 결정과 함께 낸 시민 공개 답변. 결정이 수락될 때 report_reply로 옮김 [F-RPT-03]';
COMMENT ON COLUMN report_decision.actor_id IS '담당자 계정 번호 [F-RPT-02·03]';
COMMENT ON COLUMN report_decision.actor_role IS '담당자 역할 [F-RPT-03]';
COMMENT ON COLUMN report_decision.request_id IS '요청 추적 번호(X-Request-ID). rental 호출에도 넘김 [F-RPT-03]';
COMMENT ON COLUMN report_decision.decided_at IS '처리 시각. 결정을 저장한 시각 [F-RPT-02·03]';
COMMENT ON COLUMN report_decision.status IS '결정의 반영 상태 [F-RPT-03]';
COMMENT ON COLUMN report_decision.status_before IS '결정 전 신고 상태 [F-RPT-03]';
COMMENT ON COLUMN report_decision.status_after IS '수락된 뒤의 신고 상태 [F-RPT-03]';
COMMENT ON COLUMN report_decision.rental_result IS 'rental이 답한 처리 결과 코드. ''정정 접수됨''도 수락이라 신고를 닫음(D-RPT-21). 값 목록은 rental API에서 정함 [F-RPT-03]';
COMMENT ON COLUMN report_decision.reject_code IS 'rental이 거절한 사유 코드 [F-RPT-03]';
COMMENT ON COLUMN report_decision.result_detail IS '처리 결과의 대여·요금 변경 내용, 거절이면 반환된 현재 상태 [F-RPT-03]';
COMMENT ON COLUMN report_decision.check_count IS '같은 결정 이력 번호로 rental에 다시 확인한 횟수 [F-RPT-03]';
COMMENT ON COLUMN report_decision.resolved_at IS '수락 또는 거절로 끝난 시각 [F-RPT-03]';
COMMENT ON COLUMN report_decision.created_at IS '생성 시각';
COMMENT ON COLUMN report_decision.updated_at IS '최종 변경 시각';

-- 3.3  시민 공개 답변을 새로 쓰거나 고친 한 번
CREATE TABLE report_reply (
    report_id                           varchar(40) NOT NULL,
    reply_seq                           integer NOT NULL,
    reply_text                          varchar(500) NOT NULL,
    change_kind                         varchar(8) NOT NULL,
    decision_id                         varchar(40),
    actor_id                            varchar(40) NOT NULL,
    actor_role                          varchar(16) NOT NULL,
    request_id                          varchar(80) NOT NULL,
    status_at_reply                     varchar(16) NOT NULL,
    replied_at                          timestamptz NOT NULL,
    event_id                            uuid NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_report_reply PRIMARY KEY (report_id, reply_seq)
);
COMMENT ON TABLE report_reply IS '시민 공개 답변을 새로 쓰거나 고친 한 번';
COMMENT ON COLUMN report_reply.report_id IS '신고 번호 [F-RPT-02~04]';
COMMENT ON COLUMN report_reply.reply_seq IS '답변 차수. 1부터 [F-RPT-03]';
COMMENT ON COLUMN report_reply.reply_text IS '그때 저장한 공개 답변 [F-RPT-02~04]';
COMMENT ON COLUMN report_reply.change_kind IS '새 답변인지 수정인지. EV-RPT-02의 구분값 [F-RPT-03]';
COMMENT ON COLUMN report_reply.decision_id IS '결정과 함께 낸 답변이면 그 결정 이력 번호. 답변만 저장했으면 NULL [F-RPT-03]';
COMMENT ON COLUMN report_reply.actor_id IS '담당자 계정 번호 [F-RPT-03]';
COMMENT ON COLUMN report_reply.actor_role IS '담당자 역할 [F-RPT-03]';
COMMENT ON COLUMN report_reply.request_id IS '요청 추적 번호 [F-RPT-03]';
COMMENT ON COLUMN report_reply.status_at_reply IS '답변을 저장할 때의 신고 상태. 답변만으로는 상태를 바꾸지 않음 [F-RPT-03]';
COMMENT ON COLUMN report_reply.replied_at IS '답변 시각 [F-RPT-02~04]';
COMMENT ON COLUMN report_reply.event_id IS '이 답변으로 넣은 EV-RPT-02의 이벤트 번호 [F-RPT-03]';
COMMENT ON COLUMN report_reply.created_at IS '생성 시각';
COMMENT ON COLUMN report_reply.updated_at IS '최종 변경 시각';

-- 3.4  신고 하나에 한 번만 보내는 알림 요청의 기록
CREATE TABLE report_notice (
    report_id                           varchar(40) NOT NULL,
    notice_type                         varchar(20) NOT NULL,
    requested_at                        timestamptz NOT NULL,
    event_id                            uuid NOT NULL,
    realert_scope                       varchar(20),
    close_reason                        varchar(20),
    channel                             varchar(12),
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_report_notice PRIMARY KEY (report_id, notice_type)
);
COMMENT ON TABLE report_notice IS '신고 하나에 한 번만 보내는 알림 요청의 기록';
COMMENT ON COLUMN report_notice.report_id IS '신고 번호 [F-RPT-01·07·09]';
COMMENT ON COLUMN report_notice.notice_type IS '알림 종류 [F-RPT-01·07·09]';
COMMENT ON COLUMN report_notice.requested_at IS '요청 시각. 재알림이면 재알림 요청 시각 [F-RPT-01·07·09]';
COMMENT ON COLUMN report_notice.event_id IS '함께 넣은 아웃박스 이벤트 번호 [F-RPT-01·07·09]';
COMMENT ON COLUMN report_notice.realert_scope IS '재알림을 요청한 시점의 수신 범위 [F-RPT-09]';
COMMENT ON COLUMN report_notice.close_reason IS '종료 안내에 담은 종료 사유 [F-RPT-01·07]';
COMMENT ON COLUMN report_notice.channel IS '종료 안내의 전달 수단 [F-RPT-01·07]';
COMMENT ON COLUMN report_notice.created_at IS '생성 시각';
COMMENT ON COLUMN report_notice.updated_at IS '최종 변경 시각';

-- 3.5  자전거의 장기 미회수 표시가 바뀐 한 번
CREATE TABLE unrecovered_change (
    bike_no                             varchar(10) NOT NULL,
    change_seq                          bigint NOT NULL,
    is_unrecovered                      boolean NOT NULL,
    changed_at                          timestamptz NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_unrecovered_change PRIMARY KEY (bike_no, change_seq)
);
COMMENT ON TABLE unrecovered_change IS '자전거의 장기 미회수 표시가 바뀐 한 번';
COMMENT ON COLUMN unrecovered_change.bike_no IS '자전거 식별번호 [F-RPT-07]';
COMMENT ON COLUMN unrecovered_change.change_seq IS '변경 차수. rental이 자전거마다 매김 [F-RPT-07]';
COMMENT ON COLUMN unrecovered_change.is_unrecovered IS '장기 미회수 표시. 참이 Y [F-RPT-07]';
COMMENT ON COLUMN unrecovered_change.changed_at IS '바뀐 시각. 회수 실패로 Y가 된 것은 회수 실패 신고 시각 [F-RPT-07]';
COMMENT ON COLUMN unrecovered_change.created_at IS '생성 시각';
COMMENT ON COLUMN unrecovered_change.updated_at IS '최종 변경 시각';

-- 3.6  신고를 일괄 종료시키는 사건 한 건(입고 완료, 장기 미회수 Y, 고장 신고 사유 해제)
CREATE TABLE closure_event (
    closure_event_id                    bigint GENERATED ALWAYS AS IDENTITY NOT NULL,
    cause                               varchar(20) NOT NULL,
    bike_no                             varchar(10) NOT NULL,
    basis_at                            timestamptz NOT NULL,
    intake_id                           varchar(40),
    center_id                           varchar(40),
    change_seq                          bigint,
    source_event_id                     uuid NOT NULL,
    closed_count                        integer DEFAULT 0 NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_closure_event PRIMARY KEY (closure_event_id)
);
COMMENT ON TABLE closure_event IS '신고를 일괄 종료시키는 사건 한 건(입고 완료, 장기 미회수 Y, 고장 신고 사유 해제)';
COMMENT ON COLUMN closure_event.closure_event_id IS '종결 사건 순번. 바깥에 내보내지 않음 [F-RPT-02·07]';
COMMENT ON COLUMN closure_event.cause IS '회수 종결 사유 [F-RPT-02·07]';
COMMENT ON COLUMN closure_event.bike_no IS '자전거 식별번호 [F-RPT-07]';
COMMENT ON COLUMN closure_event.basis_at IS '기준 시각. 입고는 현장 입고 종결 시각, 장기 미회수는 Y로 바뀐 시각, 사유 해제는 정비 결과 제출 시각. 메시지 도착 시각은 쓰지 않음 [F-RPT-02·07]';
COMMENT ON COLUMN closure_event.intake_id IS '입고 번호. field-ops의 값(FieldOps D-FOP-17) [F-RPT-07]';
COMMENT ON COLUMN closure_event.center_id IS '입고 정비센터 번호 [F-RPT-02·07]';
COMMENT ON COLUMN closure_event.change_seq IS '장기 미회수 변경 차수 [F-RPT-07]';
COMMENT ON COLUMN closure_event.source_event_id IS '처음 받은 이벤트의 번호. 추적용 [F-RPT-07]';
COMMENT ON COLUMN closure_event.closed_count IS '이 사건으로 닫은 신고 수 [F-RPT-07]';
COMMENT ON COLUMN closure_event.created_at IS '생성 시각';
COMMENT ON COLUMN closure_event.updated_at IS '최종 변경 시각';

-- 3.7  이 지역의 지자체 상태 사본과 예정 한 건
CREATE TABLE tenant_snapshot (
    singleton_id                        smallint DEFAULT 1 NOT NULL,
    current_status                      varchar(16) NOT NULL,
    applied_no                          bigint NOT NULL,
    applied_at                          timestamptz NOT NULL,
    reflected_at                        timestamptz NOT NULL,
    latest_change_no                    bigint NOT NULL,
    reservation_no                      bigint,
    scheduled_status                    varchar(16),
    scheduled_at                        timestamptz,
    is_recheck_needed                   boolean DEFAULT false NOT NULL,
    created_at                          timestamptz DEFAULT now() NOT NULL,
    updated_at                          timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_tenant_snapshot PRIMARY KEY (singleton_id)
);
COMMENT ON TABLE tenant_snapshot IS '이 지역의 지자체 상태 사본과 예정 한 건';
COMMENT ON COLUMN tenant_snapshot.singleton_id IS '지역 안의 단일 사본. 지자체 번호는 스키마가 정함 [F-RPT-08]';
COMMENT ON COLUMN tenant_snapshot.current_status IS '적용 확정된 현재 상태. ENDED이면 운영 종료 반영 완료 [F-RPT-02·03·08·09]';
COMMENT ON COLUMN tenant_snapshot.applied_no IS '반영한 현재 적용 번호. 정리 확인에서 받은 실제 종료 확정 번호와 비교 [F-RPT-08]';
COMMENT ON COLUMN tenant_snapshot.applied_at IS 'tenant가 확정한 적용 시각 [F-RPT-08]';
COMMENT ON COLUMN tenant_snapshot.reflected_at IS '반영 시각. report가 현재 상태를 저장한 시각 [F-RPT-08]';
COMMENT ON COLUMN tenant_snapshot.latest_change_no IS '예정 등록·교체·취소를 포함한 최신 변경 번호. 줄이지 않음 [F-RPT-08]';
COMMENT ON COLUMN tenant_snapshot.reservation_no IS '남은 예정의 예약 번호 [F-RPT-08]';
COMMENT ON COLUMN tenant_snapshot.scheduled_status IS '예정 상태 [F-RPT-08]';
COMMENT ON COLUMN tenant_snapshot.scheduled_at IS '예정의 적용 시각 [F-RPT-08]';
COMMENT ON COLUMN tenant_snapshot.is_recheck_needed IS '정리 확인에서 적용 누락이 드러나 tenant에 다시 물어야 하는지 [F-RPT-08]';
COMMENT ON COLUMN tenant_snapshot.created_at IS '생성 시각';
COMMENT ON COLUMN tenant_snapshot.updated_at IS '최종 변경 시각';

-- 02  유일 제약과 검사 제약

-- report
ALTER TABLE report
    ADD CONSTRAINT uq_report_request UNIQUE (reporter_id, request_key);  -- 같은 제출은 신고 하나. 두 pod에 동시에 와도 한 건
CREATE UNIQUE INDEX uq_report_rental ON report (reporter_id, rental_id, report_type)
    WHERE rental_id IS NOT NULL AND intake_status <> 'REJECTED';  -- 같은 시민·같은 대여 번호·같은 유형은 한 건. 접수 반영 확인 중인 건도 자리를 차지함
CREATE UNIQUE INDEX uq_report_rent_request ON report (reporter_id, rent_request_id, report_type)
    WHERE rent_request_id IS NOT NULL AND intake_status <> 'REJECTED';  -- 같은 시민·같은 대여 요청 번호의 잠금 해제 실패는 한 건
CREATE UNIQUE INDEX uq_report_bike_open ON report (bike_no, report_type)
    WHERE report_type IN ('BREAKDOWN','LOSS') AND rental_id IS NULL AND status IN ('RECEIVED','IN_PROGRESS');  -- 같은 자전거·같은 유형의 미종결 고장·비이용 중 분실은 한 건. 기타 문의는 막지 않음
ALTER TABLE report
    ADD CONSTRAINT ck_report_type CHECK (
        report_type IN ('USAGE_RETURN','BREAKDOWN','LOSS','INQUIRY') AND ((report_type = 'USAGE_RETURN' AND sub_type IS NOT NULL AND sub_type IN ('RETURN_ISSUE','UNLOCK_FAIL')) OR (report_type = 'BREAKDOWN' AND sub_type IS NOT NULL AND sub_type IN ('BRAKE','PEDAL','LOCK','OTHER')) OR (report_type IN ('LOSS','INQUIRY') AND sub_type IS NULL))
    );  -- 유형 4종과 유형별 세부 구분. 세부 구분이 필수인 유형은 비울 수 없음
ALTER TABLE report
    ADD CONSTRAINT ck_report_target CHECK (
        (report_type = 'USAGE_RETURN' AND sub_type IS NOT NULL AND sub_type = 'RETURN_ISSUE' AND rental_id IS NOT NULL AND rent_request_id IS NULL AND unlock_target IS NULL) OR (report_type = 'USAGE_RETURN' AND sub_type IS NOT NULL AND sub_type = 'UNLOCK_FAIL' AND unlock_target IS NOT NULL AND ((unlock_target = 'RENT_REQUEST' AND rent_request_id IS NOT NULL AND rental_id IS NULL) OR (unlock_target = 'TEMP_LOCK' AND rental_id IS NOT NULL AND rent_request_id IS NULL))) OR (report_type = 'BREAKDOWN' AND bike_no IS NOT NULL AND rental_id IS NULL AND rent_request_id IS NULL AND unlock_target IS NULL) OR (report_type = 'LOSS' AND rent_request_id IS NULL AND unlock_target IS NULL AND (rental_id IS NOT NULL OR bike_no IS NOT NULL)) OR (report_type = 'INQUIRY' AND bike_no IS NULL AND rental_id IS NULL AND rent_request_id IS NULL AND unlock_target IS NULL)
    );  -- 유형별 대상. 반납 확인 실패·임시잠금 해제 실패·이용 중 분실은 대여 번호, 대여 시작 해제 실패는 대여 요청 번호, 고장·비이용 중 분실은 자전거, 기타 문의는 대상 없음
ALTER TABLE report
    ADD CONSTRAINT ck_report_riding CHECK (
        is_loss_in_use = (report_type = 'LOSS' AND rental_id IS NOT NULL) AND (NOT is_loss_in_use OR is_riding_at_report)
    );  -- 이용 중 분실 표시는 대여에 연결된 분실에만 있고, 그때는 대여 진행 중
ALTER TABLE report
    ADD CONSTRAINT ck_report_bike_no CHECK (
        bike_no IS NULL OR bike_no ~ '^[0-9]{3}-[0-9]{6}$'
    );  -- 자전거 식별번호 형식
ALTER TABLE report
    ADD CONSTRAINT ck_report_content CHECK (
        (report_type = 'USAGE_RETURN' OR content IS NOT NULL) AND (content IS NULL OR char_length(btrim(content)) > 0)
    );  -- 이용·반납 문제 외에는 신고 내용 필수
ALTER TABLE report
    ADD CONSTRAINT ck_report_location CHECK (
        (location_lat IS NULL) = (location_lng IS NULL) AND (location_lat IS NULL OR (location_lat BETWEEN -90 AND 90 AND location_lng BETWEEN -180 AND 180)) AND (report_type = 'USAGE_RETURN' OR location_lat IS NULL) AND (sub_type IS NULL OR sub_type <> 'RETURN_ISSUE' OR location_lat IS NOT NULL)
    );  -- 위치는 이용·반납 문제에만 있고 반납 확인 실패는 필수
ALTER TABLE report
    ADD CONSTRAINT ck_report_evidence CHECK (
        (sub_type IS NOT NULL AND sub_type = 'RETURN_ISSUE') OR (locked_station_id IS NULL AND session_end_evidence IS NULL)
    );  -- 잠근 대여소와 세션 종료 증거는 반납 확인 실패에만 있음
ALTER TABLE report
    ADD CONSTRAINT ck_report_status CHECK (
        status IN ('RECEIVED','IN_PROGRESS','CLOSED') AND intake_status IN ('PENDING','CONFIRMED','REJECTED') AND (intake_status <> 'PENDING' OR status = 'RECEIVED') AND (intake_status <> 'REJECTED' OR status = 'CLOSED') AND version >= 1
    );  -- 허용된 상태만 저장. 반영 확인 중이면 접수, 거절이면 종료
ALTER TABLE report
    ADD CONSTRAINT ck_report_intake CHECK (
        (intake_status = 'PENDING') = (intake_resolved_at IS NULL) AND (intake_status = 'REJECTED') = (intake_reject_code IS NOT NULL) AND (intake_status = 'CONFIRMED' OR NOT (report_type = 'INQUIRY' OR (report_type = 'LOSS' AND rental_id IS NULL)))
    );  -- 확인 중일 때만 끝난 시각이 빔. 거절에는 사유가 있음. rental을 부르지 않는 기타 문의·비이용 중 분실은 바로 확정
ALTER TABLE report
    ADD CONSTRAINT ck_report_hold CHECK (
        (NOT is_theft_hold OR (report_type = 'USAGE_RETURN' AND intake_status = 'CONFIRMED')) AND (hold_released_at IS NULL OR is_theft_hold)
    );  -- 도난 보류는 접수가 확정된 이용·반납 문제에만 있음
ALTER TABLE report
    ADD CONSTRAINT ck_report_decision CHECK (
        (final_decision IS NULL OR final_decision IN ('RECOVERY_NEEDED','CORRECTION','SITE_CHECK','ANSWERED','NO_ISSUE')) AND (status <> 'RECEIVED' OR final_decision IS NULL) AND (status <> 'IN_PROGRESS' OR final_decision IS NULL OR final_decision IN ('RECOVERY_NEEDED','CORRECTION'))
    );  -- 접수 상태에는 최종 결정이 없고, 처리 중은 회수 필요 또는 보정 대기뿐
ALTER TABLE report
    ADD CONSTRAINT ck_report_reply CHECK (
        reply_seq >= 0 AND (reply_seq = 0) = (public_reply IS NULL) AND (public_reply IS NULL) = (replied_at IS NULL)
    );  -- 답변, 답변 시각, 답변 차수는 함께 있음
ALTER TABLE report
    ADD CONSTRAINT ck_report_close CHECK (
        (status = 'CLOSED') = (closed_at IS NOT NULL) AND (status = 'CLOSED') = (close_reason IS NOT NULL) AND (close_reason IS NULL OR close_reason IN ('ADMIN','UNREGISTERED_BIKE','INTAKE_REJECTED','INTAKE_DONE','LONG_UNRECOVERED','BREAKDOWN_CLEARED')) AND (closure_event_id IS NOT NULL) = (close_reason IS NOT NULL AND close_reason IN ('INTAKE_DONE','LONG_UNRECOVERED','BREAKDOWN_CLEARED')) AND (intake_status = 'REJECTED') = (close_reason IS NOT NULL AND close_reason IN ('UNREGISTERED_BIKE','INTAKE_REJECTED')) AND (close_reason IS NULL OR close_reason <> 'UNREGISTERED_BIKE' OR report_type = 'BREAKDOWN') AND (close_reason IS NULL OR close_reason <> 'ADMIN' OR final_decision IS NOT NULL) AND (closure_event_id IS NULL OR report_type IN ('BREAKDOWN','LOSS')) AND (close_reason IS NULL OR close_reason <> 'BREAKDOWN_CLEARED' OR report_type = 'BREAKDOWN')
    );  -- 종료일 때만 종결 시각과 사유가 있음. 일괄 종료는 고장·분실에만, 고장 사유 해제는 고장에만. 관리자 종결에는 결정이 있음

-- report_decision
CREATE UNIQUE INDEX uq_decision_live ON report_decision (report_id)
    WHERE status IN ('PENDING','ACCEPTED');  -- 신고 하나에 진행 중이거나 수락된 결정은 하나. 결과가 불확실한 동안의 반대 결정과 수락 뒤의 번복을 막음
ALTER TABLE report_decision
    ADD CONSTRAINT uq_decision_report_pair UNIQUE (report_id, decision_id);  -- 답변 이력이 같은 신고의 결정만 가리키게 하는 참조 대상
ALTER TABLE report_decision
    ADD CONSTRAINT ck_decision_kind CHECK (
        decision IN ('RECOVERY_NEEDED','CORRECTION','SITE_CHECK','ANSWERED','NO_ISSUE') AND actor_role IN ('TENANT_MASTER','TENANT_GENERAL','CENTRAL_MASTER')
    );  -- 허용된 결정과 역할만 저장. 중앙 GENERAL은 결정할 수 없음
ALTER TABLE report_decision
    ADD CONSTRAINT ck_decision_method CHECK (
        (handling_method IS NULL OR handling_method IN ('RETURN_CORRECTION','END_NO_CHARGE','END_AND_INSPECT','CLOSE_ONLY')) AND (decision <> 'CORRECTION' OR (handling_method IS NOT NULL AND handling_method <> 'CLOSE_ONLY')) AND (handling_method IS NULL OR decision = 'CORRECTION' OR (decision = 'NO_ISSUE' AND handling_method = 'CLOSE_ONLY')) AND (return_station_id IS NOT NULL) = (handling_method IS NOT NULL AND handling_method = 'RETURN_CORRECTION')
    );  -- 보정 연계에는 처리 방식이 있고 반납 보정에는 대여소가 있음. 이상 없음은 보정 없이 종료로만 rental에 감
ALTER TABLE report_decision
    ADD CONSTRAINT ck_decision_site CHECK (
        (decision = 'SITE_CHECK') = (site_result IS NOT NULL) AND (site_result IS NULL OR site_result IN ('NO_CHANGE','NOT_FOUND','RELOCATED')) AND (site_result IS NULL OR site_result = 'NO_CHANGE' OR site_checked_at IS NOT NULL) AND (site_checked_at IS NULL OR site_result IS NOT NULL OR (handling_method IS NOT NULL AND handling_method = 'RETURN_CORRECTION')) AND (site_station_id IS NOT NULL) = (site_result IS NOT NULL AND site_result = 'RELOCATED')
    );  -- 현장 확인 결정에만 결과가 있음. 미발견·위치 정정에는 확인 시각이, 위치 정정에는 대여소가 있음. 반납 보정에는 확인 시각만 선택으로 있음(D-RPT-25)
ALTER TABLE report_decision
    ADD CONSTRAINT ck_decision_reply CHECK (
        (decision NOT IN ('ANSWERED','NO_ISSUE') OR public_reply IS NOT NULL) AND (public_reply IS NULL OR char_length(btrim(public_reply)) > 0)
    );  -- 답변 완료·이상 없음에는 공개 답변 필수
ALTER TABLE report_decision
    ADD CONSTRAINT ck_decision_status CHECK (
        status IN ('PENDING','ACCEPTED','REJECTED') AND (status = 'PENDING') = (resolved_at IS NULL) AND (status = 'REJECTED') = (reject_code IS NOT NULL) AND (status = 'ACCEPTED') = (status_after IS NOT NULL) AND (status = 'ACCEPTED' OR handling_method IS NOT NULL OR (site_result IS NOT NULL AND site_result IN ('NOT_FOUND','RELOCATED'))) AND status_before IN ('RECEIVED','IN_PROGRESS') AND (status_after IS NULL OR status_after IN ('IN_PROGRESS','CLOSED')) AND check_count >= 0
    );  -- 확인 중과 거절은 rental을 부르는 결정에만 있음. 끝난 결정에만 종료 시각이, 수락된 결정에만 바뀐 상태가 있음

-- report_reply
CREATE UNIQUE INDEX uq_reply_decision ON report_reply (decision_id)
    WHERE decision_id IS NOT NULL;  -- 결정 하나가 답변을 두 번 만들지 않음
ALTER TABLE report_reply
    ADD CONSTRAINT uq_reply_event UNIQUE (event_id);  -- 답변 한 번에 알림 요청 하나
ALTER TABLE report_reply
    ADD CONSTRAINT ck_reply_kind CHECK (
        reply_seq >= 1 AND change_kind IN ('NEW','EDIT') AND (reply_seq = 1) = (change_kind = 'NEW') AND char_length(btrim(reply_text)) > 0 AND actor_role IN ('TENANT_MASTER','TENANT_GENERAL','CENTRAL_MASTER') AND status_at_reply IN ('RECEIVED','IN_PROGRESS','CLOSED')
    );  -- 첫 차수만 새 답변이고 나머지는 수정. 빈 답변은 저장하지 않음

-- report_notice
ALTER TABLE report_notice
    ADD CONSTRAINT uq_notice_event UNIQUE (event_id);  -- 기록 하나에 이벤트 하나
ALTER TABLE report_notice
    ADD CONSTRAINT ck_notice_type CHECK (
        notice_type IN ('NEW_REPORT','THEFT_HOLD_REALERT','CLOSE_NOTICE') AND (notice_type = 'THEFT_HOLD_REALERT') = (realert_scope IS NOT NULL) AND (realert_scope IS NULL OR realert_scope IN ('TENANT_AND_CENTRAL','CENTRAL_ONLY'))
    );  -- 재알림에만 수신 범위가 있음
ALTER TABLE report_notice
    ADD CONSTRAINT ck_notice_close CHECK (
        (notice_type = 'CLOSE_NOTICE') = (close_reason IS NOT NULL) AND (notice_type = 'CLOSE_NOTICE') = (channel IS NOT NULL) AND (close_reason IS NULL OR close_reason IN ('INTAKE_DONE','LONG_UNRECOVERED','BREAKDOWN_CLEARED','UNREGISTERED_BIKE')) AND (channel IS NULL OR channel IN ('INBOX','INBOX_PUSH')) AND (channel IS NULL OR (channel = 'INBOX_PUSH') = (close_reason IS NOT NULL AND close_reason = 'UNREGISTERED_BIKE'))
    );  -- 종료 안내에만 사유와 전달 수단이 있음. 미등록 거절만 알림함과 푸시, 나머지는 알림함만

-- unrecovered_change
ALTER TABLE unrecovered_change
    ADD CONSTRAINT ck_unrec_bike_no CHECK (
        bike_no ~ '^[0-9]{3}-[0-9]{6}$' AND change_seq >= 0
    );  -- 자전거 식별번호 형식과 차수 범위

-- closure_event
CREATE UNIQUE INDEX uq_closure_intake ON closure_event (intake_id)
    WHERE intake_id IS NOT NULL;  -- 같은 입고 번호의 EV-FOP-02는 한 번만 처리
CREATE UNIQUE INDEX uq_closure_unrecovered ON closure_event (bike_no, change_seq)
    WHERE change_seq IS NOT NULL;  -- 같은 자전거·차수의 Y는 한 번만 처리
CREATE UNIQUE INDEX uq_closure_cleared ON closure_event (bike_no, basis_at)
    WHERE cause = 'BREAKDOWN_CLEARED';  -- 같은 자전거·제출 시각의 EV-BIK-03은 한 번만 처리
ALTER TABLE closure_event
    ADD CONSTRAINT ck_closure_cause CHECK (
        cause IN ('INTAKE_DONE','LONG_UNRECOVERED','BREAKDOWN_CLEARED') AND (cause = 'INTAKE_DONE') = (intake_id IS NOT NULL) AND (cause = 'INTAKE_DONE') = (center_id IS NOT NULL) AND (cause = 'LONG_UNRECOVERED') = (change_seq IS NOT NULL) AND bike_no ~ '^[0-9]{3}-[0-9]{6}$' AND closed_count >= 0
    );  -- 사유별로 필요한 근거만 있음

-- tenant_snapshot
ALTER TABLE tenant_snapshot
    ADD CONSTRAINT ck_tenant_singleton CHECK (
        singleton_id = 1
    );  -- 한 행만 둠
ALTER TABLE tenant_snapshot
    ADD CONSTRAINT ck_tenant_status CHECK (
        current_status IN ('REGISTERED','READY','ACTIVE','PAUSED','ENDED')
    );  -- 허용된 상태만 저장
ALTER TABLE tenant_snapshot
    ADD CONSTRAINT ck_tenant_schedule CHECK (
        (reservation_no IS NULL AND scheduled_status IS NULL AND scheduled_at IS NULL) OR (reservation_no IS NOT NULL AND scheduled_status IS NOT NULL AND scheduled_status IN ('REGISTERED','READY','ACTIVE','PAUSED','ENDED') AND scheduled_at IS NOT NULL)
    );  -- 예정 칸은 함께 있거나 함께 빔

-- 03  외래 키(같은 스키마 안에서만)

ALTER TABLE report
    ADD CONSTRAINT fk_report_closure_event FOREIGN KEY (closure_event_id)
    REFERENCES closure_event (closure_event_id);  -- 일괄 종료의 근거. 종결 사건 없는 일괄 종료가 생기지 않음
ALTER TABLE report_decision
    ADD CONSTRAINT fk_report_decision_report FOREIGN KEY (report_id)
    REFERENCES report (report_id);  -- 신고의 결정. 신고 없는 결정이 생기지 않음
ALTER TABLE report_reply
    ADD CONSTRAINT fk_report_reply_report FOREIGN KEY (report_id)
    REFERENCES report (report_id);  -- 신고의 답변. 신고 없는 답변이 생기지 않음
ALTER TABLE report_reply
    ADD CONSTRAINT fk_report_reply_report_decision FOREIGN KEY (report_id, decision_id)
    REFERENCES report_decision (report_id, decision_id);  -- 결정과 낸 답변. 같은 신고의 결정만 가리킴
ALTER TABLE report_notice
    ADD CONSTRAINT fk_report_notice_report FOREIGN KEY (report_id)
    REFERENCES report (report_id);  -- 신고별 알림. 신고 없는 알림 요청이 생기지 않음
ALTER TABLE closure_event
    ADD CONSTRAINT fk_closure_event_unrecovered_change FOREIGN KEY (bike_no, change_seq)
    REFERENCES unrecovered_change (bike_no, change_seq);  -- Y로 바뀐 차수. 받은 변경 이력에 있는 차수만 종결 사건이 됨

-- 04  색인

CREATE INDEX ix_report_reporter ON report (reporter_id, received_at DESC);  -- 내 신고 목록
CREATE INDEX ix_report_received ON report (received_at DESC);  -- 관리자 목록. 접수 시각 최신순
CREATE INDEX ix_report_open ON report (received_at)
    WHERE status IN ('RECEIVED','IN_PROGRESS') AND intake_status = 'CONFIRMED';  -- 미처리·장기 미처리 건수와 잔여 미종결 신고 수
CREATE INDEX ix_report_bike_open ON report (bike_no, received_at)
    WHERE status IN ('RECEIVED','IN_PROGRESS') AND bike_no IS NOT NULL;  -- 종결 사건의 자전거와 기준 시각으로 닫을 신고 찾기
CREATE INDEX ix_report_recovery ON report (report_id)
    WHERE status = 'IN_PROGRESS' AND final_decision = 'RECOVERY_NEEDED';  -- 회수 필요 신고 목록
CREATE INDEX ix_report_hold ON report (received_at)
    WHERE is_theft_hold AND hold_released_at IS NULL AND status IN ('RECEIVED','IN_PROGRESS');  -- 도난 보류 재알림 대상 찾기
CREATE INDEX ix_report_intake_pending ON report (received_at)
    WHERE intake_status = 'PENDING';  -- 10분 확인에서 접수 반영이 확인 중인 신고 찾기
CREATE INDEX ix_decision_report ON report_decision (report_id, decided_at);  -- 신고 상세의 결정 이력
CREATE INDEX ix_decision_pending ON report_decision (decided_at)
    WHERE status = 'PENDING';  -- 10분 확인에서 결과가 확인 중인 결정 찾기
CREATE INDEX ix_closure_bike ON closure_event (bike_no, basis_at);  -- 뒤늦게 접수가 확정된 신고가 이미 지난 종결 사건에 해당하는지 확인

-- 05  공통 테이블(공통 API·DB 규격 10장). 쓰지 않는 공통 테이블은 만들지 않는다(Report_ERD.md 5장).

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

CREATE TRIGGER trg_updated_at BEFORE UPDATE ON report
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON report_decision
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON report_reply
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON report_notice
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON unrecovered_change
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON closure_event
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON tenant_snapshot
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();
CREATE TRIGGER trg_updated_at BEFORE UPDATE ON outbox_event
    FOR EACH ROW EXECUTE FUNCTION touch_updated_at();

COMMIT;
