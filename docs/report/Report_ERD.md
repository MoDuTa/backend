# 신고(report) 서비스 ERD

- 서비스와 담당 · report(신고) / 규성
- 기준 · [신고 기능명세서](./Report_기능명세서.md) `ac66d04`에 D-RPT-18~24를 더한 것 · F-RPT-01~09, D-RPT-01~24
- 배포와 소유 범위 · 지역(지자체마다 따로 배포) / 스키마 `r{지자체 번호}_report` · 예시 `r001_report` / DB 계정 `r001_report_app`
- 실행용 정의 · [Report_ERD.sql](./Report_ERD.sql). 이 문서의 3장과 같은 정의에서 함께 만든 파일입니다. 지자체 001용 예시이고, 다른 지역에는 스키마 이름의 세 자리만 바꿔 같은 내용을 적용합니다

[공통 API·DB 규격](../공통_API·DB규격.md) 5·7·10장을 따릅니다. "(안)"은 작성자 제안값입니다. 업무 규칙과 흐름은 기능명세서의 번호로 가리키고 여기에 다시 쓰지 않습니다. 지역 스키마라 업무 테이블에 `tenant_id`를 두지 않습니다(규격 7.1). 신고의 지자체 번호는 스키마가 정하고, 다른 지역과 조인하지 않습니다.

## 1. 전체 그림

테이블 7개를 세 묶음으로 봅니다.

| 묶음 | 테이블 | 다루는 기능 |
|---|---|---|
| 신고와 처리 | `report`, `report_decision`, `report_reply`, `report_notice` | 접수(F-RPT-01), 조회(F-RPT-02·04·05·06), 결정과 답변(F-RPT-03), 재알림(F-RPT-09) |
| 회수 종결 | `unrecovered_change`, `closure_event` | 회수 종결 결과 반영(F-RPT-07) |
| 지자체 상태 | `tenant_snapshot` | 운영 종료 반영과 정리 확인(F-RPT-08), 처리 담당자 전환(R-RPT-01) |

```mermaid
erDiagram
    closure_event ||--o{ report : "일괄 종료의 근거"
    report ||--o{ report_decision : "신고의 결정"
    report ||--o{ report_reply : "신고의 답변"
    report_decision ||--o{ report_reply : "결정과 낸 답변"
    report ||--o{ report_notice : "신고별 알림"
    unrecovered_change ||--o{ closure_event : "Y로 바뀐 차수"
    report {
        varchar report_id PK
        varchar status
        bigint closure_event_id FK
    }
    report_decision {
        varchar decision_id PK
        varchar report_id FK
        varchar status
    }
    report_reply {
        varchar report_id PK, FK
        integer reply_seq PK
        varchar decision_id FK
    }
    report_notice {
        varchar report_id PK, FK
        varchar notice_type PK
    }
    unrecovered_change {
        varchar bike_no PK
        bigint change_seq PK
    }
    closure_event {
        bigint closure_event_id PK
        varchar bike_no FK
        bigint change_seq FK
    }
    tenant_snapshot {
        smallint singleton_id PK
    }
```

그림에는 PK, FK, 상태 컬럼만 넣었습니다. 회원 번호, 대여 번호와 대여 요청 번호, 자전거 식별번호, 대여소 번호, 정비센터 번호, 입고 번호는 다른 서비스의 값이라 FK 없이 값만 저장합니다(4장). `outbox_event`는 공통 테이블이라 그림에서 뺐습니다(5장).

## 2. 테이블 목록

| 테이블 | 뜻 | 기능명세서 0.2 데이터 | 스키마 | 예상 건수와 근거 |
|---|---|---|---|---|
| `report` | 시민이 등록한 신고 한 건. 접수 반영, 현재 상태, 공개 답변, 종결 결과를 함께 가짐 | 신고, 신고 연동 기록(접수 반영·도난 보류), 회수 종결 요약 | `r001_report` | 시민이 낸 신고 수. rental이 거절해 접수되지 않은 건도 남음 |
| `report_decision` | 처리 담당자의 처리 결정 한 번과 rental 반영 결과 | 신고 처리 결정 이력, 신고 연동 기록(결정 반영) | `r001_report` | 관리자가 결정을 제출한 횟수. 거절된 뒤 다시 한 결정도 한 건씩 |
| `report_reply` | 시민 공개 답변을 새로 쓰거나 고친 한 번 | 신고(시민 공개 답변·답변 시각) | `r001_report` | 답변을 쓰거나 고친 횟수 |
| `report_notice` | 신고 하나에 한 번만 보내는 알림 요청의 기록 | 신고 연동 기록(기한 알림·알림 중복 방지) | `r001_report` | 접수 확정 신고 수 + 재알림 건수 + 시스템이 닫은 신고 수 |
| `unrecovered_change` | 자전거의 장기 미회수 표시가 바뀐 한 번 | 장기 미회수 변경 이력 | `r001_report` | rental이 보낸 장기 미회수 변경 수. 재전송은 늘지 않음 |
| `closure_event` | 신고를 일괄 종료시키는 사건 한 건(입고 완료, 장기 미회수 Y, 고장 신고 사유 해제) | 회수 종결 요약 | `r001_report` | 입고 건수 + 장기 미회수 Y 횟수 + 고장 신고 사유 해제 횟수 |
| `tenant_snapshot` | 이 지역의 지자체 상태 사본과 예정 한 건 | 지자체 종료 반영 이력 | `r001_report` | 지역마다 한 건 |

실제 숫자는 이용 규모 가정이 정해지면 채웁니다(7장). 기능명세서 0.2의 '신고 연동 기록'은 따로 테이블을 두지 않고 일어나는 곳에 나눠 담았습니다. 접수 반영과 도난 보류는 `report`, 결정 반영은 `report_decision`, 재알림 요청 시각과 알림 중복 방지는 `report_notice`입니다.

## 3. 테이블 정의

'쓰는 기능'의 번호는 아래 기능을 가리킵니다.

| 번호 | 기능 |
|---|---|
| F-RPT-01 | 시민 신고 등록 · 접수 |
| F-RPT-02 | 신고 목록 · 상세 조회 |
| F-RPT-03 | 신고 확인 · 처리 결정 · 답변 |
| F-RPT-04 | 내 신고 내역 · 답변 조회 |
| F-RPT-05 | 지자체별 미처리 · 장기 미처리 신고 집계 조회 |
| F-RPT-06 | 회수 대상 신고 상태 조회 |
| F-RPT-07 | 회수 종결 결과 반영 |
| F-RPT-08 | 지자체 운영 종료 반영 및 정리 확인 조회 |
| F-RPT-09 | 도난 보류 신고 재알림 |

report가 발급하는 번호(신고 번호, 결정 이력 번호)는 UUIDv7 36자입니다(규격 1장). 대여 번호는 rental이 지자체 번호를 앞에 붙여 만든 40자, 자전거 식별번호는 `{지자체 번호}-{6자리}` 10자입니다. 종결 사건 순번은 바깥에 내보내지 않는 내부 순번이라 `bigint`입니다.

**pod 2개에서 중복을 막는 장치.** 두 가지를 씁니다. 표의 '보장할 동작' 칸에 어느 것인지 적었습니다.

1. 유일 제약. 같은 제출, 같은 대여·자전거의 같은 유형, 같은 종결 사건, 같은 알림이 두 번 들어가지 않게 합니다.
2. 조건을 건 갱신. `UPDATE … WHERE 번호 = ? AND 읽은 상태·버전`처럼 읽은 값을 조건에 넣고, 바뀐 행이 1일 때만 다음 일(rental 호출, 이벤트 기록)을 합니다. 10분 주기 재알림, 같은 주기에 얹은 확인 중 건의 재확인(D-RPT-20), 하루 한 번 대조는 ShedLock으로 한 pod만 실행하지만 이 조건은 그대로 둡니다(공통 규격 10장 `shedlock`). rental 호출처럼 바깥을 부르는 동안에는 트랜잭션을 열어 두지 않고, 자기 기록을 먼저 커밋한 뒤 부릅니다.

### 3.1 report

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `report_id` | varchar(40) | N | 없음 | 신고 번호. report가 발급(UUIDv7). rental의 접수 반영(F-RNT-05·06·21·25)에 멱등 키로 줌 | F-RPT-01~07·09 |
| `request_key` | varchar(80) | N | 없음 | 시민 앱이 보낸 요청 고유값 | F-RPT-01 |
| `reporter_id` | varchar(40) | N | 없음 | 신고자 회원 번호. Gateway가 붙인 `X-User-ID` | F-RPT-01·02·04 |
| `report_type` | varchar(16) | N | 없음 | 신고 유형 | F-RPT-01~07 |
| `sub_type` | varchar(16) | Y | 없음 | 세부 구분. 이용·반납 문제와 고장에만 있음 | F-RPT-01~04·06 |
| `is_riding_at_report` | boolean | N | false | 신고 당시 대여 진행 중 여부. 대여에 연결된 신고에서만 참이 될 수 있고 고장·기타 문의·비이용 중 분실은 항상 거짓(D-RPT-23). 도난 처리로 대여가 끝나도 바꾸지 않음 | F-RPT-01 |
| `is_loss_in_use` | boolean | N | false | 이용 중 분실 여부. 접수 때 정하고 바꾸지 않음 | F-RPT-01 |
| `bike_no` | varchar(10) | Y | 없음 | 대상 자전거 식별번호. 고장·비이용 중 분실은 시민 입력, 대여에 연결된 신고는 rental이 답한 값 | F-RPT-01~04·06·07 |
| `rental_id` | varchar(40) | Y | 없음 | 대여 번호. rental의 값 | F-RPT-01·02·04 |
| `rent_request_id` | varchar(40) | Y | 없음 | 대여 요청 번호. 대여 시작 때의 잠금 해제 실패에만 있음 | F-RPT-01·02 |
| `unlock_target` | varchar(16) | Y | 없음 | 잠금 해제 실패의 대상 구분 | F-RPT-01 |
| `content` | varchar(500) | Y | 없음 | 신고 내용. 이용·반납 문제는 선택. 입력하면 5~500자(D-RPT-22) | F-RPT-01·02·04·06 |
| `location_lat` | numeric(10,7) | Y | 없음 | 신고 위치 위도. 이용·반납 문제 전용(안, 7장) | F-RPT-01·02·04 |
| `location_lng` | numeric(10,7) | Y | 없음 | 신고 위치 경도 | F-RPT-01·02·04 |
| `locked_station_id` | varchar(40) | Y | 없음 | 시민이 고른 잠근 대여소. 반납 확인 실패에만. station의 값 | F-RPT-01 |
| `session_end_evidence` | jsonb | Y | 없음 | 시민 앱이 낸 세션 종료 증거 원문. rental에 그대로 전달하려고 둠 | F-RPT-01 |
| `received_at` | timestamptz | N | 없음 | 접수 시각. report가 신고를 처음 저장한 시각이며 rental에 신고 시각으로 줌. 뒤에 바꾸지 않음 | F-RPT-01·02·04·05·07·09 |
| `status` | varchar(16) | N | 'RECEIVED' | 신고 상태(0.3) | F-RPT-01~09 |
| `version` | bigint | N | 1 | 신고 버전. 상태·결정·답변이 바뀔 때마다 1 증가 | F-RPT-03·07 |
| `intake_status` | varchar(12) | N | 없음 | rental 접수 반영 상태(D-RPT-18) | F-RPT-01·02·04~06·08 |
| `intake_result` | varchar(30) | Y | 없음 | rental이 답한 반영 결과 코드(자리 비움, 도난 보류, 신고만 접수 등). 값 목록은 rental API에서 정함 | F-RPT-01 |
| `intake_reject_code` | varchar(60) | Y | 없음 | rental이 거절한 사유 코드 | F-RPT-01 |
| `is_pending_guided` | boolean | N | false | 시민에게 '처리 중'으로 안내했는지. 뒤늦은 미등록 거절을 EV-RPT-04로 알릴지 정함 | F-RPT-01 |
| `intake_resolved_at` | timestamptz | Y | 없음 | 접수 반영이 확정 또는 거절로 끝난 시각 | F-RPT-01 |
| `is_theft_hold` | boolean | N | false | 접수 때 rental이 도난 보류를 실제로 걸었는지 | F-RPT-01·09 |
| `hold_released_at` | timestamptz | Y | 없음 | rental이 신고 처리(F-RNT-07)를 받아들여 보류가 끝난 시각 | F-RPT-03·09 |
| `final_decision` | varchar(20) | Y | 없음 | 최종 처리 결정. 수락된 결정의 값 | F-RPT-02·03·06 |
| `public_reply` | varchar(500) | Y | 없음 | 현재 시민 공개 답변 | F-RPT-02~04 |
| `replied_at` | timestamptz | Y | 없음 | 답변 시각. 마지막으로 쓰거나 고친 시각 | F-RPT-02~04 |
| `reply_seq` | integer | N | 0 | 답변 차수. `report_reply`의 마지막 차수. 0이면 미답변 | F-RPT-03 |
| `close_reason` | varchar(20) | Y | 없음 | 종료 사유 | F-RPT-01~03·07 |
| `closed_at` | timestamptz | Y | 없음 | 종결 시각 | F-RPT-02·07 |
| `closure_event_id` | bigint | Y | 없음 | 이 신고를 닫은 종결 사건. 입고 센터와 기준 시각은 그 행에서 읽음 | F-RPT-02·07 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_report` | `report_id` | 신고 식별 | R-RPT-02 |
| FK | `fk_report_closure_event` | `closure_event_id → closure_event(closure_event_id)` | 일괄 종료의 근거. 종결 사건 없는 일괄 종료가 생기지 않음 | D-RPT-04 |
| UNIQUE | `uq_report_request` | `(reporter_id, request_key)` | 같은 제출은 신고 하나. 두 pod에 동시에 와도 한 건 | R-RPT-04, NF-RPT-04 |
| UNIQUE | `uq_report_rental` | `(reporter_id, rental_id, report_type) WHERE rental_id IS NOT NULL AND intake_status <> 'REJECTED'` | 같은 시민·같은 대여 번호·같은 유형은 한 건. 접수 반영 확인 중인 건도 자리를 차지함 | R-RPT-04 ①, D-RPT-07 |
| UNIQUE | `uq_report_rent_request` | `(reporter_id, rent_request_id, report_type) WHERE rent_request_id IS NOT NULL AND intake_status <> 'REJECTED'` | 같은 시민·같은 대여 요청 번호의 잠금 해제 실패는 한 건 | R-RPT-04 ①, D-RPT-07 |
| UNIQUE | `uq_report_bike_open` | `(bike_no, report_type) WHERE report_type IN ('BREAKDOWN','LOSS') AND rental_id IS NULL AND status IN ('RECEIVED','IN_PROGRESS')` | 같은 자전거·같은 유형의 미종결 고장·비이용 중 분실은 한 건. 기타 문의는 막지 않음 | R-RPT-04 ②·③ |
| CHECK | `ck_report_type` | `report_type IN ('USAGE_RETURN','BREAKDOWN','LOSS','INQUIRY') AND ((report_type = 'USAGE_RETURN' AND sub_type IS NOT NULL AND sub_type IN ('RETURN_ISSUE','UNLOCK_FAIL')) OR (report_type = 'BREAKDOWN' AND sub_type IS NOT NULL AND sub_type IN ('BRAKE','PEDAL','LOCK','OTHER')) OR (report_type IN ('LOSS','INQUIRY') AND sub_type IS NULL))` | 유형 4종과 유형별 세부 구분. 세부 구분이 필수인 유형은 비울 수 없음 | R-RPT-02, D-RPT-07 |
| CHECK | `ck_report_target` | `(report_type = 'USAGE_RETURN' AND sub_type IS NOT NULL AND sub_type = 'RETURN_ISSUE' AND rental_id IS NOT NULL AND rent_request_id IS NULL AND unlock_target IS NULL) OR (report_type = 'USAGE_RETURN' AND sub_type IS NOT NULL AND sub_type = 'UNLOCK_FAIL' AND unlock_target IS NOT NULL AND ((unlock_target = 'RENT_REQUEST' AND rent_request_id IS NOT NULL AND rental_id IS NULL) OR (unlock_target = 'TEMP_LOCK' AND rental_id IS NOT NULL AND rent_request_id IS NULL))) OR (report_type = 'BREAKDOWN' AND bike_no IS NOT NULL AND rental_id IS NULL AND rent_request_id IS NULL AND unlock_target IS NULL) OR (report_type = 'LOSS' AND rent_request_id IS NULL AND unlock_target IS NULL AND (rental_id IS NOT NULL OR bike_no IS NOT NULL)) OR (report_type = 'INQUIRY' AND bike_no IS NULL AND rental_id IS NULL AND rent_request_id IS NULL AND unlock_target IS NULL)` | 유형별 대상. 반납 확인 실패·임시잠금 해제 실패·이용 중 분실은 대여 번호, 대여 시작 해제 실패는 대여 요청 번호, 고장·비이용 중 분실은 자전거, 기타 문의는 대상 없음 | R-RPT-02, F-RPT-01 입력 |
| CHECK | `ck_report_riding` | `is_loss_in_use = (report_type = 'LOSS' AND rental_id IS NOT NULL) AND (NOT is_loss_in_use OR is_riding_at_report)` | 이용 중 분실 표시는 대여에 연결된 분실에만 있고, 그때는 대여 진행 중 | D-RPT-13 |
| CHECK | `ck_report_bike_no` | `bike_no IS NULL OR bike_no ~ '^[0-9]{3}-[0-9]{6}$'` | 자전거 식별번호 형식 | 규격 1장 |
| CHECK | `ck_report_content` | `(report_type = 'USAGE_RETURN' OR content IS NOT NULL) AND (content IS NULL OR char_length(btrim(content)) > 0)` | 이용·반납 문제 외에는 신고 내용 필수 | D-RPT-08, F-RPT-01 E1 |
| CHECK | `ck_report_location` | `(location_lat IS NULL) = (location_lng IS NULL) AND (location_lat IS NULL OR (location_lat BETWEEN -90 AND 90 AND location_lng BETWEEN -180 AND 180)) AND (report_type = 'USAGE_RETURN' OR location_lat IS NULL) AND (sub_type IS NULL OR sub_type <> 'RETURN_ISSUE' OR location_lat IS NOT NULL)` | 위치는 이용·반납 문제에만 있고 반납 확인 실패는 필수 | D-RPT-08 |
| CHECK | `ck_report_evidence` | `(sub_type IS NOT NULL AND sub_type = 'RETURN_ISSUE') OR (locked_station_id IS NULL AND session_end_evidence IS NULL)` | 잠근 대여소와 세션 종료 증거는 반납 확인 실패에만 있음 | F-RPT-01 A1 |
| CHECK | `ck_report_status` | `status IN ('RECEIVED','IN_PROGRESS','CLOSED') AND intake_status IN ('PENDING','CONFIRMED','REJECTED') AND (intake_status <> 'PENDING' OR status = 'RECEIVED') AND (intake_status <> 'REJECTED' OR status = 'CLOSED') AND version >= 1` | 허용된 상태만 저장. 반영 확인 중이면 접수, 거절이면 종료 | 0.3, D-RPT-18 |
| CHECK | `ck_report_intake` | `(intake_status = 'PENDING') = (intake_resolved_at IS NULL) AND (intake_status = 'REJECTED') = (intake_reject_code IS NOT NULL) AND (intake_status = 'CONFIRMED' OR NOT (report_type = 'INQUIRY' OR (report_type = 'LOSS' AND rental_id IS NULL)))` | 확인 중일 때만 끝난 시각이 빔. 거절에는 사유가 있음. rental을 부르지 않는 기타 문의·비이용 중 분실은 바로 확정 | D-RPT-18, F-RPT-01 A3 |
| CHECK | `ck_report_hold` | `(NOT is_theft_hold OR (report_type = 'USAGE_RETURN' AND intake_status = 'CONFIRMED')) AND (hold_released_at IS NULL OR is_theft_hold)` | 도난 보류는 접수가 확정된 이용·반납 문제에만 있음 | R-RPT-02, D-RPT-10 |
| CHECK | `ck_report_decision` | `(final_decision IS NULL OR final_decision IN ('RECOVERY_NEEDED','CORRECTION','SITE_CHECK','ANSWERED','NO_ISSUE')) AND (status <> 'RECEIVED' OR final_decision IS NULL) AND (status <> 'IN_PROGRESS' OR final_decision IS NULL OR final_decision IN ('RECOVERY_NEEDED','CORRECTION'))` | 접수 상태에는 최종 결정이 없고, 처리 중은 회수 필요 또는 보정 대기뿐 | 0.3, R-RPT-03 |
| CHECK | `ck_report_reply` | `reply_seq >= 0 AND (reply_seq = 0) = (public_reply IS NULL) AND (public_reply IS NULL) = (replied_at IS NULL)` | 답변, 답변 시각, 답변 차수는 함께 있음 | D-RPT-06 |
| CHECK | `ck_report_close` | `(status = 'CLOSED') = (closed_at IS NOT NULL) AND (status = 'CLOSED') = (close_reason IS NOT NULL) AND (close_reason IS NULL OR close_reason IN ('ADMIN','UNREGISTERED_BIKE','INTAKE_REJECTED','INTAKE_DONE','LONG_UNRECOVERED','BREAKDOWN_CLEARED')) AND (closure_event_id IS NOT NULL) = (close_reason IS NOT NULL AND close_reason IN ('INTAKE_DONE','LONG_UNRECOVERED','BREAKDOWN_CLEARED')) AND (intake_status = 'REJECTED') = (close_reason IS NOT NULL AND close_reason IN ('UNREGISTERED_BIKE','INTAKE_REJECTED')) AND (close_reason IS NULL OR close_reason <> 'UNREGISTERED_BIKE' OR report_type = 'BREAKDOWN') AND (close_reason IS NULL OR close_reason <> 'ADMIN' OR final_decision IS NOT NULL) AND (closure_event_id IS NULL OR report_type IN ('BREAKDOWN','LOSS')) AND (close_reason IS NULL OR close_reason <> 'BREAKDOWN_CLEARED' OR report_type = 'BREAKDOWN')` | 종료일 때만 종결 시각과 사유가 있음. 일괄 종료는 고장·분실에만, 고장 사유 해제는 고장에만. 관리자 종결에는 결정이 있음 | 0.3, D-RPT-04·15 |
| INDEX | `ix_report_reporter` | `(reporter_id, received_at DESC)` | 내 신고 목록 | F-RPT-04 |
| INDEX | `ix_report_received` | `(received_at DESC)` | 관리자 목록. 접수 시각 최신순 | F-RPT-02 |
| INDEX | `ix_report_open` | `(received_at) WHERE status IN ('RECEIVED','IN_PROGRESS') AND intake_status = 'CONFIRMED'` | 미처리·장기 미처리 건수와 잔여 미종결 신고 수 | D-RPT-05·09 |
| INDEX | `ix_report_bike_open` | `(bike_no, received_at) WHERE status IN ('RECEIVED','IN_PROGRESS') AND bike_no IS NOT NULL` | 종결 사건의 자전거와 기준 시각으로 닫을 신고 찾기 | D-RPT-04 |
| INDEX | `ix_report_recovery` | `(report_id) WHERE status = 'IN_PROGRESS' AND final_decision = 'RECOVERY_NEEDED'` | 회수 필요 신고 목록 | D-RPT-03 |
| INDEX | `ix_report_hold` | `(received_at) WHERE is_theft_hold AND hold_released_at IS NULL AND status IN ('RECEIVED','IN_PROGRESS')` | 도난 보류 재알림 대상 찾기 | D-RPT-17 |
| INDEX | `ix_report_intake_pending` | `(received_at) WHERE intake_status = 'PENDING'` | 10분 확인에서 접수 반영이 확인 중인 신고 찾기 | D-RPT-20 |

**접수(F-RPT-01).** 검증과 중복 확인을 통과하면 `INSERT … ON CONFLICT DO NOTHING`으로 넣습니다. 같은 요청 고유값이면 `uq_report_request`에 걸려 기존 행을 읽고 그 `intake_status`대로 이어갑니다. rental을 부르는 유형은 `PENDING`으로 먼저 커밋한 뒤 부르고, 답을 받으면 `UPDATE … SET intake_status = 'CONFIRMED' WHERE report_id = ? AND intake_status = 'PENDING'`을 합니다. 이 트랜잭션은 먼저 `pg_advisory_xact_lock(hashtext(bike_no))`로 자전거별 잠금을 잡습니다(자전거 번호가 있는 신고만. 아래 3.6의 종결 사건과 줄을 세움). 바뀐 행이 1일 때만 같은 트랜잭션에서 `report_notice`의 `NEW_REPORT`와 EV-RPT-01을 넣습니다. 응답이 끊기면 `PENDING`으로 두고 같은 신고 번호로 다시 확인합니다. 시민이 같은 요청 고유값으로 다시 보낼 때와, 다시 보내지 않아도 재알림(F-RPT-09)의 10분 확인에서 `ix_report_intake_pending`으로 접수 후 10분이 지난 `PENDING` 건을 읽어 확인합니다(D-RPT-20). 두 pod가 함께 불러도 rental이 같은 신고 번호에 처음 결과를 답하고, 위 조건을 건 갱신에 성공한 쪽만 이벤트를 넣습니다. 이용 중 분실에서 rental의 도난 처리만 끝난 경우도 이 행이 남아 있어 재시도가 비이용 중 제보로 새로 만들어지지 않습니다(R-RPT-02).

rental이 거절하면 `UPDATE … SET intake_status = 'REJECTED', status = 'CLOSED', close_reason = … WHERE report_id = ? AND intake_status = 'PENDING'`으로 닫습니다. 미등록 고장 거절이고 `is_pending_guided`가 참이면 같은 트랜잭션에서 `report_notice`의 `CLOSE_NOTICE`와 EV-RPT-04를 넣습니다(D-RPT-15). 거절된 행은 유일 색인에서 빠지므로 시민이 번호를 고쳐 새 요청으로 다시 신고할 수 있습니다.

**결정 선점(F-RPT-03).** `UPDATE report SET version = version + 1 WHERE report_id = ? AND version = :읽은 값 AND status = 'RECEIVED' AND intake_status = 'CONFIRMED'`이 1행일 때만 같은 트랜잭션에서 `report_decision`을 넣습니다. 두 관리자가 동시에 결정해도 한쪽만 통과하고, 통과한 뒤에는 `uq_decision_live`가 다른 결정을 막습니다. 답변만 고칠 때도 `version` 조건을 겁니다.

**일괄 종료(F-RPT-07).** `UPDATE report SET status = 'CLOSED', close_reason = …, closed_at = :기준 시각, closure_event_id = …, version = version + 1 WHERE bike_no = ? AND report_type IN (…) AND status IN ('RECEIVED','IN_PROGRESS') AND intake_status = 'CONFIRMED' AND received_at < :기준 시각 RETURNING report_id`. 입고 완료는 `<=`입니다. 돌아온 신고마다 `report_notice`의 `CLOSE_NOTICE`와 EV-RPT-04를 넣습니다. 이미 닫힌 신고와 기준 시각 뒤의 신고는 조건에 걸리지 않습니다.

경과 시간, 장기 미처리 여부, 회수 배정 가능 여부는 저장하지 않고 `received_at`, `status`, `final_decision`으로 계산합니다(0.2). 운영 종료 반영 뒤의 잔여 미종결 신고 수는 `ix_report_open`의 건수이고, 접수 확인 중 신고 수는 `ix_report_intake_pending`의 건수입니다(D-RPT-24). 두 건수는 SQL 한 문장으로 함께 셉니다. 따로 세면 그 사이 `PENDING`에서 `CONFIRMED`로 바뀐 신고가 양쪽에서 빠져 둘 다 0건으로 보일 수 있습니다. `SELECT (SELECT count(*) FROM report WHERE status IN ('RECEIVED','IN_PROGRESS') AND intake_status = 'CONFIRMED'), (SELECT count(*) FROM report WHERE intake_status = 'PENDING')`.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `report_type` | USAGE_RETURN | 이용·반납 문제 | R-RPT-02 |
| `report_type` | BREAKDOWN | 고장 | R-RPT-02 |
| `report_type` | LOSS | 분실(도난 포함) | R-RPT-02 |
| `report_type` | INQUIRY | 기타 문의 | R-RPT-02 |
| `sub_type` | RETURN_ISSUE | 반납 문제 발생(반납 확인 실패) | 부록 B.4 |
| `sub_type` | UNLOCK_FAIL | 잠금 해제 실패 | 부록 B.4 |
| `sub_type` | BRAKE / PEDAL / LOCK / OTHER | 브레이크 / 페달 / 잠금장치 / 기타 | 부록 B.4 |
| `unlock_target` | RENT_REQUEST | 대여 시작 때의 해제 실패. 대여 요청 번호로 연결 | Rent F-RNT-05 |
| `unlock_target` | TEMP_LOCK | 임시잠금 해제 실패. 대여 번호로 연결 | Rent F-RNT-05 |
| `status` | RECEIVED | 접수 | 0.3 |
| `status` | IN_PROGRESS | 처리 중 | 0.3 |
| `status` | CLOSED | 종료 | 0.3 |
| `intake_status` | PENDING | rental 반영 결과 확인 중. 목록·집계·회수 대상·잔여 수에서 빠지고 중복 차단에는 포함 | D-RPT-18, F-RPT-01 E4 |
| `intake_status` | CONFIRMED | 접수 확정. EV-RPT-01을 한 번 보낸 신고 | F-RPT-01 5단계 |
| `intake_status` | REJECTED | rental이 거절해 닫음 | F-RPT-01 E4 |
| `final_decision` | RECOVERY_NEEDED / CORRECTION / SITE_CHECK / ANSWERED / NO_ISSUE | 회수 필요 / 이용·반납 보정 연계 / 대여소 현장 확인 / 답변 완료 / 이상 없음 | R-RPT-03 |
| `close_reason` | ADMIN | 관리자 종결 | F-RPT-03 |
| `close_reason` | UNREGISTERED_BIKE | 미등록 고장 신고 마감. 본인 내역에는 보임 | D-RPT-01·15 |
| `close_reason` | INTAKE_REJECTED | 그 밖의 rental 거절. 접수되지 않은 제출의 기록이며 어느 조회에도 나오지 않음 | F-RPT-01 E4 |
| `close_reason` | INTAKE_DONE | 입고 완료(EV-FOP-02) | D-RPT-04 |
| `close_reason` | LONG_UNRECOVERED | 장기 미회수(EV-RNT-04의 Y) | D-RPT-04 |
| `close_reason` | BREAKDOWN_CLEARED | 고장 신고 사유 해제(EV-BIK-03) | D-RPT-04 |

### 3.2 report_decision

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `decision_id` | varchar(40) | N | 없음 | 결정 이력 번호. report가 발급(UUIDv7). rental의 F-RNT-07·25에 멱등 키로 주고, 미발견은 미회수 전환의 근거 번호가 됨(Rent D-RNT-154) | F-RPT-02·03 |
| `report_id` | varchar(40) | N | 없음 | 신고 번호 | F-RPT-02·03 |
| `decision` | varchar(20) | N | 없음 | 처리 결정 | F-RPT-02·03 |
| `handling_method` | varchar(20) | Y | 없음 | rental F-RNT-07에 보낼 처리 방식. 이용·반납 문제의 결정에만 있음 | F-RPT-03 |
| `return_station_id` | varchar(40) | Y | 없음 | 반납 보정의 반납 대여소 | F-RPT-03 |
| `site_result` | varchar(12) | Y | 없음 | 대여소 현장 확인 결과 | F-RPT-03 |
| `site_checked_at` | timestamptz | Y | 없음 | 현장 확인 시각. 반납 보정에서는 선택(D-RPT-25) | F-RPT-03 |
| `site_station_id` | varchar(40) | Y | 없음 | 위치 정정에서 확인한 대여소 | F-RPT-03 |
| `memo` | varchar(300) | Y | 없음 | 내부 메모. 처리 담당자만 봄 | F-RPT-02·03 |
| `public_reply` | varchar(500) | Y | 없음 | 이 결정과 함께 낸 시민 공개 답변. 결정이 수락될 때 `report_reply`로 옮김(대기 중 별도 최신 답변이 이미 저장되었으면 덮어쓰지 않음, D-RPT-26) | F-RPT-03 |
| `actor_id` | varchar(40) | N | 없음 | 담당자 계정 번호 | F-RPT-02·03 |
| `actor_role` | varchar(16) | N | 없음 | 담당자 역할 | F-RPT-03 |
| `request_id` | varchar(80) | N | 없음 | 요청 추적 번호(`X-Request-ID`). rental 호출에도 넘김 | F-RPT-03 |
| `decided_at` | timestamptz | N | 없음 | 처리 시각. 결정을 저장한 시각 | F-RPT-02·03 |
| `status` | varchar(12) | N | 없음 | 결정의 반영 상태 | F-RPT-03 |
| `status_before` | varchar(16) | N | 없음 | 결정 전 신고 상태 | F-RPT-03 |
| `status_after` | varchar(16) | Y | 없음 | 수락된 뒤의 신고 상태 | F-RPT-03 |
| `rental_result` | varchar(30) | Y | 없음 | rental이 답한 처리 결과 코드. '정정 접수됨'도 수락이라 신고를 닫음(D-RPT-21). 값 목록은 rental API에서 정함 | F-RPT-03 |
| `reject_code` | varchar(60) | Y | 없음 | rental이 거절한 사유 코드 | F-RPT-03 |
| `result_detail` | jsonb | Y | 없음 | 처리 결과의 대여·요금 변경 내용, 거절이면 반환된 현재 상태 | F-RPT-03 |
| `check_count` | integer | N | 0 | 같은 결정 이력 번호로 rental에 다시 확인한 횟수 | F-RPT-03 |
| `resolved_at` | timestamptz | Y | 없음 | 수락 또는 거절로 끝난 시각 | F-RPT-03 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_report_decision` | `decision_id` | 결정 식별 | D-RPT-02 |
| FK | `fk_report_decision_report` | `report_id → report(report_id)` | 신고의 결정. 신고 없는 결정이 생기지 않음 | D-RPT-02 |
| UNIQUE | `uq_decision_live` | `(report_id) WHERE status IN ('PENDING','ACCEPTED')` | 신고 하나에 진행 중이거나 수락된 결정은 하나. 결과가 불확실한 동안의 반대 결정과 수락 뒤의 번복을 막음 | R-RPT-03, NF-RPT-04 |
| UNIQUE | `uq_decision_report_pair` | `(report_id, decision_id)` | 답변 이력이 같은 신고의 결정만 가리키게 하는 참조 대상 | D-RPT-06 |
| CHECK | `ck_decision_kind` | `decision IN ('RECOVERY_NEEDED','CORRECTION','SITE_CHECK','ANSWERED','NO_ISSUE') AND actor_role IN ('TENANT_MASTER','TENANT_GENERAL','CENTRAL_MASTER')` | 허용된 결정과 역할만 저장. 중앙 GENERAL은 결정할 수 없음 | R-RPT-01·03 |
| CHECK | `ck_decision_method` | `(handling_method IS NULL OR handling_method IN ('RETURN_CORRECTION','END_NO_CHARGE','END_AND_INSPECT','CLOSE_ONLY')) AND (decision <> 'CORRECTION' OR (handling_method IS NOT NULL AND handling_method <> 'CLOSE_ONLY')) AND (handling_method IS NULL OR decision = 'CORRECTION' OR (decision = 'NO_ISSUE' AND handling_method = 'CLOSE_ONLY')) AND (return_station_id IS NOT NULL) = (handling_method IS NOT NULL AND handling_method = 'RETURN_CORRECTION')` | 보정 연계에는 처리 방식이 있고 반납 보정에는 대여소가 있음. 이상 없음은 보정 없이 종료로만 rental에 감 | F-RPT-03 A1 |
| CHECK | `ck_decision_site` | `(decision = 'SITE_CHECK') = (site_result IS NOT NULL) AND (site_result IS NULL OR site_result IN ('NO_CHANGE','NOT_FOUND','RELOCATED')) AND (site_result IS NULL OR site_result = 'NO_CHANGE' OR site_checked_at IS NOT NULL) AND (site_checked_at IS NULL OR site_result IS NOT NULL OR (handling_method IS NOT NULL AND handling_method = 'RETURN_CORRECTION')) AND (site_station_id IS NOT NULL) = (site_result IS NOT NULL AND site_result = 'RELOCATED')` | 현장 확인 결정에만 결과가 있음. 미발견·위치 정정에는 확인 시각이, 위치 정정에는 대여소가 있음. 반납 보정에는 확인 시각만 선택으로 있음 | F-RPT-03 A1·A2, D-RPT-25 |
| CHECK | `ck_decision_reply` | `(decision NOT IN ('ANSWERED','NO_ISSUE') OR public_reply IS NOT NULL) AND (public_reply IS NULL OR char_length(btrim(public_reply)) > 0)` | 답변 완료·이상 없음에는 공개 답변 필수 | R-RPT-03, D-RPT-06 |
| CHECK | `ck_decision_status` | `status IN ('PENDING','ACCEPTED','REJECTED') AND (status = 'PENDING') = (resolved_at IS NULL) AND (status = 'REJECTED') = (reject_code IS NOT NULL) AND (status = 'ACCEPTED') = (status_after IS NOT NULL) AND (status = 'ACCEPTED' OR handling_method IS NOT NULL OR (site_result IS NOT NULL AND site_result IN ('NOT_FOUND','RELOCATED'))) AND status_before IN ('RECEIVED','IN_PROGRESS') AND (status_after IS NULL OR status_after IN ('IN_PROGRESS','CLOSED')) AND check_count >= 0` | 확인 중과 거절은 rental을 부르는 결정에만 있음. 끝난 결정에만 종료 시각이, 수락된 결정에만 바뀐 상태가 있음 | F-RPT-03 E3 |
| INDEX | `ix_decision_report` | `(report_id, decided_at)` | 신고 상세의 결정 이력 | F-RPT-02 |
| INDEX | `ix_decision_pending` | `(decided_at) WHERE status = 'PENDING'` | 10분 확인에서 결과가 확인 중인 결정 찾기 | D-RPT-20 |

rental을 부르지 않는 결정(회수 필요, 답변 완료, rental 대상이 아닌 이상 없음, 바꿀 것 없는 현장 확인)은 선점과 같은 트랜잭션에서 `ACCEPTED`로 넣고 신고 상태를 바꿉니다. rental을 부르는 결정은 `PENDING`으로 커밋한 뒤 부르고, 결과는 `UPDATE … WHERE decision_id = ? AND status = 'PENDING'`으로 한 번만 반영합니다. 바뀐 행이 1일 때만 신고 상태, `final_decision`, `hold_released_at`, 답변과 EV-RPT-02를 함께 저장합니다.

응답이 끊기면 `PENDING`으로 남고, 누가 다시 결정하려 해도 이 행의 번호로 rental에 확인부터 합니다(같은 결정 이력 번호면 rental이 처음 결과를 답함). 이용·반납 보정 연계는 그동안 신고를 `IN_PROGRESS`(보정 대기, `final_decision`은 비어 있음)로 둡니다. 다음 결정 요청이 없어도 재알림(F-RPT-09)의 10분 확인에서 `ix_decision_pending`으로 저장 후 10분이 지난 `PENDING` 결정을 읽어 같은 번호로 확인합니다(D-RPT-20). 따로 스케줄을 두지 않습니다.

확인 결과가 수락이면 위와 같이 반영합니다. '정정 접수됨'도 수락이라 신고를 닫습니다. 명시적 거절이면 결정을 `REJECTED`로 바꾸는 트랜잭션에서 `UPDATE report SET status = 'RECEIVED', version = version + 1 WHERE report_id = ? AND status = 'IN_PROGRESS' AND final_decision IS NULL`로 보정 대기이던 신고를 접수로 되돌립니다(D-RPT-21). `uq_decision_live`에서 빠지므로 새 번호로 다시 결정할 수 있습니다.

감사 기록(NF-RPT-03)은 이 행이 겸합니다. 담당자, 사유(`memo`), 변경 전후 상태, 요청 추적 번호가 결정과 같은 트랜잭션에 남습니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `decision` | RECOVERY_NEEDED | 회수 필요 | R-RPT-03 |
| `decision` | CORRECTION | 이용·반납 보정 연계 | R-RPT-03 |
| `decision` | SITE_CHECK | 대여소 현장 확인 | R-RPT-03 |
| `decision` | ANSWERED | 답변 완료 | R-RPT-03 |
| `decision` | NO_ISSUE | 이상 없음 | R-RPT-03 |
| `handling_method` | RETURN_CORRECTION | 반납 보정 | Rent F-RNT-07 |
| `handling_method` | END_NO_CHARGE | 요금 없이 종료 | Rent F-RNT-07 |
| `handling_method` | END_AND_INSPECT | 종료 후 점검 | Rent F-RNT-07 |
| `handling_method` | CLOSE_ONLY | 보정 없이 종료. 이용·반납 문제의 이상 없음 | Rent F-RNT-07 A4 |
| `site_result` | NO_CHANGE | 바꿀 것 없음. rental을 부르지 않음 | F-RPT-03 A2 |
| `site_result` | NOT_FOUND | 미발견 | Rent F-RNT-25 |
| `site_result` | RELOCATED | 위치 정정 | Rent F-RNT-25 |
| `actor_role` | TENANT_MASTER / TENANT_GENERAL | 지자체 MASTER / GENERAL. 운영 종료 확정 전 | R-RPT-01 |
| `actor_role` | CENTRAL_MASTER | 중앙 MASTER. 운영 종료 확정 뒤 정리 완료 전 | D-RPT-11 |
| `status` | PENDING | rental 결과 확인 중. 선점이 걸린 상태 | F-RPT-03 E3 |
| `status` | ACCEPTED | 수락됨. 번복하지 않음 | R-RPT-03 |
| `status` | REJECTED | rental이 명시적으로 거절. 선점이 풀려 새 번호로 다시 결정할 수 있음 | F-RPT-03 E2·E3 |

### 3.3 report_reply

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `report_id` | varchar(40) | N | 없음 | 신고 번호 | F-RPT-02~04 |
| `reply_seq` | integer | N | 없음 | 답변 차수. 1부터 | F-RPT-03 |
| `reply_text` | varchar(500) | N | 없음 | 그때 저장한 공개 답변 | F-RPT-02~04 |
| `change_kind` | varchar(8) | N | 없음 | 새 답변인지 수정인지. EV-RPT-02의 구분값 | F-RPT-03 |
| `decision_id` | varchar(40) | Y | 없음 | 결정과 함께 낸 답변이면 그 결정 이력 번호. 답변만 저장했으면 NULL | F-RPT-03 |
| `actor_id` | varchar(40) | N | 없음 | 담당자 계정 번호 | F-RPT-03 |
| `actor_role` | varchar(16) | N | 없음 | 담당자 역할 | F-RPT-03 |
| `request_id` | varchar(80) | N | 없음 | 요청 추적 번호 | F-RPT-03 |
| `status_at_reply` | varchar(16) | N | 없음 | 답변을 저장할 때의 신고 상태. 답변만으로는 상태를 바꾸지 않음 | F-RPT-03 |
| `replied_at` | timestamptz | N | 없음 | 답변 시각 | F-RPT-02~04 |
| `event_id` | uuid | N | 없음 | 이 답변으로 넣은 EV-RPT-02의 이벤트 번호 | F-RPT-03 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_report_reply` | `report_id, reply_seq` | 답변 차수마다 한 행. 동시에 고쳐도 같은 차수는 한 건 | D-RPT-06 |
| FK | `fk_report_reply_report` | `report_id → report(report_id)` | 신고의 답변. 신고 없는 답변이 생기지 않음 | D-RPT-06 |
| FK | `fk_report_reply_report_decision` | `(report_id, decision_id) → report_decision(report_id, decision_id)` | 결정과 낸 답변. 같은 신고의 결정만 가리킴 | D-RPT-06 |
| UNIQUE | `uq_reply_decision` | `(decision_id) WHERE decision_id IS NOT NULL` | 결정 하나가 답변을 두 번 만들지 않음 | D-RPT-06 |
| UNIQUE | `uq_reply_event` | `(event_id)` | 답변 한 번에 알림 요청 하나 | D-RPT-13 |
| CHECK | `ck_reply_kind` | `reply_seq >= 1 AND change_kind IN ('NEW','EDIT') AND (reply_seq = 1) = (change_kind = 'NEW') AND char_length(btrim(reply_text)) > 0 AND actor_role IN ('TENANT_MASTER','TENANT_GENERAL','CENTRAL_MASTER') AND status_at_reply IN ('RECEIVED','IN_PROGRESS','CLOSED')` | 첫 차수만 새 답변이고 나머지는 수정. 빈 답변은 저장하지 않음 | D-RPT-06·13 |

답변은 `UPDATE report SET public_reply = :새 값, replied_at = …, reply_seq = reply_seq + 1, version = version + 1 WHERE report_id = ? AND version = :읽은 값 AND public_reply IS DISTINCT FROM :새 값`이 1행일 때만 이 행과 EV-RPT-02를 넣습니다. 내용이 같은 재요청은 바뀐 행이 0이라 알림을 다시 만들지 않습니다. 종료된 신고에도 답변할 수 있습니다(R-RPT-03).

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `change_kind` | NEW | 새 답변 | D-RPT-13 |
| `change_kind` | EDIT | 수정 | D-RPT-13 |

### 3.4 report_notice

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `report_id` | varchar(40) | N | 없음 | 신고 번호 | F-RPT-01·07·09 |
| `notice_type` | varchar(20) | N | 없음 | 알림 종류 | F-RPT-01·07·09 |
| `requested_at` | timestamptz | N | 없음 | 요청 시각. 재알림이면 재알림 요청 시각 | F-RPT-01·07·09 |
| `event_id` | uuid | N | 없음 | 함께 넣은 아웃박스 이벤트 번호 | F-RPT-01·07·09 |
| `realert_scope` | varchar(20) | Y | 없음 | 재알림을 요청한 시점의 수신 범위 | F-RPT-09 |
| `close_reason` | varchar(20) | Y | 없음 | 종료 안내에 담은 종료 사유 | F-RPT-01·07 |
| `channel` | varchar(12) | Y | 없음 | 종료 안내의 전달 수단 | F-RPT-01·07 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_report_notice` | `report_id, notice_type` | 신고마다 종류별 한 번. 두 pod가 동시에 넣어도 한 건 | D-RPT-15·17, NF-RPT-02 |
| FK | `fk_report_notice_report` | `report_id → report(report_id)` | 신고별 알림. 신고 없는 알림 요청이 생기지 않음 | D-RPT-15 |
| UNIQUE | `uq_notice_event` | `(event_id)` | 기록 하나에 이벤트 하나 | 규격 4.3 |
| CHECK | `ck_notice_type` | `notice_type IN ('NEW_REPORT','THEFT_HOLD_REALERT','CLOSE_NOTICE') AND (notice_type = 'THEFT_HOLD_REALERT') = (realert_scope IS NOT NULL) AND (realert_scope IS NULL OR realert_scope IN ('TENANT_AND_CENTRAL','CENTRAL_ONLY'))` | 재알림에만 수신 범위가 있음 | D-RPT-10 |
| CHECK | `ck_notice_close` | `(notice_type = 'CLOSE_NOTICE') = (close_reason IS NOT NULL) AND (notice_type = 'CLOSE_NOTICE') = (channel IS NOT NULL) AND (close_reason IS NULL OR close_reason IN ('INTAKE_DONE','LONG_UNRECOVERED','BREAKDOWN_CLEARED','UNREGISTERED_BIKE')) AND (channel IS NULL OR channel IN ('INBOX','INBOX_PUSH')) AND (channel IS NULL OR (channel = 'INBOX_PUSH') = (close_reason IS NOT NULL AND close_reason = 'UNREGISTERED_BIKE'))` | 종료 안내에만 사유와 전달 수단이 있음. 미등록 거절만 알림함과 푸시, 나머지는 알림함만 | D-RPT-15 |

`INSERT … ON CONFLICT DO NOTHING`으로 넣고, 들어간 행에 대해서만 같은 트랜잭션에서 아웃박스에 이벤트를 넣습니다. 재알림(F-RPT-09)은 10분마다 잠금(ShedLock)을 잡은 pod가 `ix_report_hold`에서 접수 후 24시간을 넘긴 건을 읽고 이 행을 넣습니다. 먼저 넣은 쪽만 EV-RPT-03을 남깁니다(D-RPT-17). 이 PK는 잠금이 풀린 뒤 두 pod가 함께 돌 때를 위해 둡니다. 넣기 직전에 신고가 아직 미종결이고 보류가 유지되는지를 같은 트랜잭션에서 다시 읽습니다.

수신 범위는 요청 시점의 `tenant_snapshot.current_status`로 정합니다. 그 뒤 운영 종료가 확정돼도 다시 보내지 않습니다(신고당 한 번).

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `notice_type` | NEW_REPORT | EV-RPT-01 신규 신고 알림 요청 | F-RPT-01 5단계 |
| `notice_type` | THEFT_HOLD_REALERT | EV-RPT-03 도난 보류 신고 재알림 요청 | D-RPT-10·17 |
| `notice_type` | CLOSE_NOTICE | EV-RPT-04 신고 종료 안내 요청 | D-RPT-15 |
| `realert_scope` | TENANT_AND_CENTRAL | 관할 지자체 관리자에게 상세, 중앙 MASTER에게 집계. 운영 종료 확정 전 | F-RPT-09 2단계 |
| `realert_scope` | CENTRAL_ONLY | 중앙 MASTER에게만 상세. 운영 종료 확정 뒤 | F-RPT-09 2단계 |
| `channel` | INBOX | 알림함만 | D-RPT-15 |
| `channel` | INBOX_PUSH | 알림함과 푸시 | D-RPT-15 |

### 3.5 unrecovered_change

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `bike_no` | varchar(10) | N | 없음 | 자전거 식별번호 | F-RPT-07 |
| `change_seq` | bigint | N | 없음 | 변경 차수. rental이 자전거마다 매김 | F-RPT-07 |
| `is_unrecovered` | boolean | N | 없음 | 장기 미회수 표시. 참이 Y | F-RPT-07 |
| `changed_at` | timestamptz | N | 없음 | 바뀐 시각. 회수 실패로 Y가 된 것은 회수 실패 신고 시각 | F-RPT-07 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_unrecovered_change` | `bike_no, change_seq` | 같은 자전거·같은 차수는 한 번만 반영. 재전송과 두 pod의 동시 처리를 막음 | F-RPT-07 E1 |
| CHECK | `ck_unrec_bike_no` | `bike_no ~ '^[0-9]{3}-[0-9]{6}$' AND change_seq >= 0` | 자전거 식별번호 형식과 차수 범위 | 규격 1장 |

현재 표시는 그 자전거의 가장 큰 `change_seq` 행입니다. 뒤늦게 온 과거 차수는 행만 채우고 현재 표시를 바꾸지 않습니다. N은 신고를 닫거나 다시 열지 않습니다(F-RPT-07 1단계).

### 3.6 closure_event

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `closure_event_id` | bigint | N | 자동 증가 | 종결 사건 순번. 바깥에 내보내지 않음 | F-RPT-02·07 |
| `cause` | varchar(20) | N | 없음 | 회수 종결 사유 | F-RPT-02·07 |
| `bike_no` | varchar(10) | N | 없음 | 자전거 식별번호 | F-RPT-07 |
| `basis_at` | timestamptz | N | 없음 | 기준 시각. 입고는 현장 입고 종결 시각, 장기 미회수는 Y로 바뀐 시각, 사유 해제는 정비 결과 제출 시각. 메시지 도착 시각은 쓰지 않음 | F-RPT-02·07 |
| `intake_id` | varchar(40) | Y | 없음 | 입고 번호. field-ops의 값(FieldOps D-FOP-17) | F-RPT-07 |
| `center_id` | varchar(40) | Y | 없음 | 입고 정비센터 번호 | F-RPT-02·07 |
| `change_seq` | bigint | Y | 없음 | 장기 미회수 변경 차수 | F-RPT-07 |
| `source_event_id` | uuid | N | 없음 | 처음 받은 이벤트의 번호. 추적용 | F-RPT-07 |
| `closed_count` | integer | N | 0 | 이 사건으로 닫은 신고 수 | F-RPT-07 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_closure_event` | `closure_event_id` | 종결 사건 식별 | D-RPT-04 |
| FK | `fk_closure_event_unrecovered_change` | `(bike_no, change_seq) → unrecovered_change(bike_no, change_seq)` | Y로 바뀐 차수. 받은 변경 이력에 있는 차수만 종결 사건이 됨 | D-RPT-04 |
| UNIQUE | `uq_closure_intake` | `(intake_id) WHERE intake_id IS NOT NULL` | 같은 입고 번호의 EV-FOP-02는 한 번만 처리 | F-RPT-07 E1, FieldOps D-FOP-17 |
| UNIQUE | `uq_closure_unrecovered` | `(bike_no, change_seq) WHERE change_seq IS NOT NULL` | 같은 자전거·차수의 Y는 한 번만 처리 | F-RPT-07 E1 |
| UNIQUE | `uq_closure_cleared` | `(bike_no, basis_at) WHERE cause = 'BREAKDOWN_CLEARED'` | 같은 자전거·제출 시각의 EV-BIK-03은 한 번만 처리 | F-RPT-07 E1, Bike D-BIK-34 |
| CHECK | `ck_closure_cause` | `cause IN ('INTAKE_DONE','LONG_UNRECOVERED','BREAKDOWN_CLEARED') AND (cause = 'INTAKE_DONE') = (intake_id IS NOT NULL) AND (cause = 'INTAKE_DONE') = (center_id IS NOT NULL) AND (cause = 'LONG_UNRECOVERED') = (change_seq IS NOT NULL) AND bike_no ~ '^[0-9]{3}-[0-9]{6}$' AND closed_count >= 0` | 사유별로 필요한 근거만 있음 | D-RPT-04 |
| INDEX | `ix_closure_bike` | `(bike_no, basis_at)` | 뒤늦게 접수가 확정된 신고가 이미 지난 종결 사건에 해당하는지 확인 | D-RPT-18 |

이벤트를 받으면 한 트랜잭션에서 `pg_advisory_xact_lock(hashtext(bike_no))`를 먼저 잡고, 이어지는 문장에서 이 행을 `INSERT … ON CONFLICT DO NOTHING`으로 넣고, 들어갔을 때만 신고를 닫고 EV-RPT-04를 넣습니다(3.1의 일괄 종료). 같은 이벤트가 다시 오거나 두 pod가 함께 받아도 유일 색인에 걸린 쪽은 아무것도 하지 않습니다. 장기 미회수는 `unrecovered_change`를 먼저 넣고, Y일 때만 이 행을 넣습니다.

접수 반영이 `PENDING`이던 신고가 나중에 확정되면, 확정하는 트랜잭션에서 `ix_closure_bike`로 그 신고의 접수 시각 뒤 종결 사건이 있는지 보고 있으면 바로 닫습니다. 확정과 종결 사건이 동시에 오면 서로의 저장하지 않은 행을 보지 못해 신고가 열린 채 남을 수 있으므로, 두 트랜잭션은 같은 자전거별 잠금을 첫 문장으로 잡습니다. 뒤에 잡은 쪽이 앞의 결과를 읽고 닫습니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `cause` | INTAKE_DONE | 입고 완료(EV-FOP-02, 오프라인 입고 증빙 포함). 그때까지 접수된 미종결 고장·분실 | 0.2, F-RPT-07 |
| `cause` | LONG_UNRECOVERED | 장기 미회수(EV-RNT-04의 Y). 그 시각 전에 접수된 미종결 고장·분실 | 0.2, F-RPT-07 |
| `cause` | BREAKDOWN_CLEARED | 고장 신고 사유 해제(EV-BIK-03). 그 시각 전에 접수된 미종결 고장만 | 0.2, F-RPT-07 |

### 3.7 tenant_snapshot

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `singleton_id` | smallint | N | 1 | 지역 안의 단일 사본. 지자체 번호는 스키마가 정함 | F-RPT-08 |
| `current_status` | varchar(16) | N | 없음 | 적용 확정된 현재 상태. `ENDED`이면 운영 종료 반영 완료 | F-RPT-02·03·08·09 |
| `applied_no` | bigint | N | 없음 | 반영한 현재 적용 번호. 정리 확인에서 받은 실제 종료 확정 번호와 비교 | F-RPT-08 |
| `applied_at` | timestamptz | N | 없음 | tenant가 확정한 적용 시각 | F-RPT-08 |
| `reflected_at` | timestamptz | N | 없음 | 반영 시각. report가 현재 상태를 저장한 시각 | F-RPT-08 |
| `latest_change_no` | bigint | N | 없음 | 예정 등록·교체·취소를 포함한 최신 변경 번호. 줄이지 않음 | F-RPT-08 |
| `reservation_no` | bigint | Y | 없음 | 남은 예정의 예약 번호 | F-RPT-08 |
| `scheduled_status` | varchar(16) | Y | 없음 | 예정 상태 | F-RPT-08 |
| `scheduled_at` | timestamptz | Y | 없음 | 예정의 적용 시각 | F-RPT-08 |
| `is_recheck_needed` | boolean | N | false | 정리 확인에서 적용 누락이 드러나 tenant에 다시 물어야 하는지 | F-RPT-08 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_tenant_snapshot` | `singleton_id` | 지역마다 한 행 | D-RPT-09 |
| CHECK | `ck_tenant_singleton` | `singleton_id = 1` | 한 행만 둠 | 규격 7.1 |
| CHECK | `ck_tenant_status` | `current_status IN ('REGISTERED','READY','ACTIVE','PAUSED','ENDED')` | 허용된 상태만 저장 | 공통 설계 5.1 |
| CHECK | `ck_tenant_schedule` | `(reservation_no IS NULL AND scheduled_status IS NULL AND scheduled_at IS NULL) OR (reservation_no IS NOT NULL AND scheduled_status IS NOT NULL AND scheduled_status IN ('REGISTERED','READY','ACTIVE','PAUSED','ENDED') AND scheduled_at IS NOT NULL)` | 예정 칸은 함께 있거나 함께 빔 | 공통 설계 8장 |

예정 등록·교체·취소는 `UPDATE … WHERE latest_change_no < :받은 번호`로, 적용 확정은 `UPDATE … WHERE applied_no < :받은 적용 번호`로 반영합니다. 같은 번호나 작은 번호는 바뀐 행이 0이라 아무것도 하지 않습니다(F-RPT-08 E1). 예정만으로는 `current_status`를 바꾸지 않으므로 처리 담당자도 바뀌지 않습니다(R-RPT-01). 행이 없으면 처음 받은 적용 확정이나 Tenant F-TNT-14의 답으로 `INSERT … ON CONFLICT DO NOTHING`을 합니다.

정리 확인(F-RPT-08)의 '운영 종료 반영 완료'는 `current_status = 'ENDED' AND applied_no >= :받은 실제 종료 확정 번호`로 계산합니다. 받은 번호가 더 크면 `false`로 답하면서 `is_recheck_needed`를 참으로 바꾸고, 응답과 따로 Tenant F-TNT-14를 한 번 부른 뒤 거짓으로 돌립니다. 그 호출이 실패해도 하루 한 번 대조가 이 표시를 보고 채웁니다(F-RPT-08 E2). 하루 한 번 대조는 두 pod가 함께 돌아도 위 조건부 갱신 때문에 결과가 같습니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `current_status / scheduled_status` | REGISTERED | 등록 대기 | Tenant R-TNT-01 |
| `current_status / scheduled_status` | READY | 준비 | Tenant R-TNT-01 |
| `current_status / scheduled_status` | ACTIVE | 활성 | Tenant R-TNT-01 |
| `current_status / scheduled_status` | PAUSED | 운영 중지 | Tenant R-TNT-01 |
| `current_status / scheduled_status` | ENDED | 운영 종료 | Tenant R-TNT-01 |

## 4. 다른 서비스의 사본

| 사본 테이블 | 원본 서비스·ID | 수신 이벤트·초기 조회 | 버전 컬럼과 비교 범위 | 누락 대조 기능 |
|---|---|---|---|---|
| `tenant_snapshot` | tenant · 지자체 번호(스키마가 정함) | EV-TNT-02 지자체 상태 변경(예정 등록·교체·취소, 적용 확정). 행이 없으면 Tenant F-TNT-14로 한 번 조회 | 예정은 `latest_change_no`, 현재 상태는 `applied_no`. 각각 더 큰 값만 반영 | F-RPT-08 3단계. 하루 한 번 Tenant F-TNT-14. 정리 확인에서 적용 누락이 드러나면 그 응답 뒤 한 번 더 |
| `unrecovered_change` | 지역 rental · 자전거 식별번호 | EV-RNT-04 장기 미회수 변경 | `change_seq`. 자전거마다 가장 큰 차수가 현재 표시 | 없음. rental이 마지막 Y를 10분·1시간 뒤, 그 뒤 3일(안) 동안 하루 한 번 다시 보냄(F-RPT-07 E1) |

아래 값은 사본 테이블 없이 받은 값을 그대로 저장합니다. 원본이 바뀌어도 맞추지 않습니다.

| 저장 위치 | 원본 서비스·ID | 받는 경로 |
|---|---|---|
| `report.reporter_id`, `report_decision.actor_id`, `report_reply.actor_id` | account · 계정 번호 | Gateway가 붙인 `X-User-ID`, `X-User-Role` |
| `report.rental_id`, `rent_request_id`, `intake_result`, `intake_reject_code`, `is_theft_hold` | 지역 rental · 대여 번호, 대여 요청 번호 | 시민 앱의 입력, Rent F-RNT-05·06·21·25의 응답 |
| `report.bike_no` | bike · 자전거 식별번호 | 시민의 입력(고장·비이용 중 분실), rental의 응답(대여에 연결된 신고). bike에 묻지 않음(D-RPT-01·13) |
| `report.locked_station_id`, `report_decision.return_station_id`, `site_station_id` | station · 대여소 번호 | 시민 앱과 관리자 화면의 입력. report는 있는 대여소인지 확인하지 않고 rental이 판정 |
| `report_decision.rental_result`, `reject_code`, `result_detail` | 지역 rental | Rent F-RNT-07·25의 응답 |
| `closure_event.intake_id`, `center_id`, `basis_at` | field-ops · 입고 번호, bike · 정비센터 번호 | EV-FOP-02, EV-BIK-03, EV-RNT-04 |

report가 다른 서비스에 주는 번호는 받는 쪽이 같은 길이로 저장합니다. rental의 접수 반영에는 신고 번호를, 처리 반영과 미발견·위치 정정에는 결정 이력 번호를 멱등 키로 줍니다. 미발견의 결정 이력 번호는 미회수 전환의 근거 번호로 bike까지 갑니다(Rent D-RNT-154).

## 5. 공통 테이블

[공통 테이블 정의](../공통_API·DB규격.md#10-공통-테이블)를 참조합니다.

| 테이블 | 사용 여부 | 적용 업무 또는 대체 제약 |
|---|---|---|
| `outbox_event` | 사용 | EV-RPT-01·02·03·04. 업무 변경과 같은 트랜잭션에서 넣음. 발송 유효 시각은 `payload`에 담음. 공통 정의의 컬럼은 그대로 |
| `processed_event` | 사용하지 않음 | 받는 이벤트 모두 업무 번호로 중복과 순서를 가림(아래 표) |
| `idempotency_key` | 사용하지 않음 | 시민의 요청 고유값은 `uq_report_request`로 업무 테이블에 저장. 24시간 뒤에도 같은 키가 새 신고를 만들지 않음. 관리자 결정은 `version` 조건과 `uq_decision_live`, 답변은 `version` 조건과 `pk_report_reply`로 막음. 접수 반영의 '확인 중'은 진행 상태라 공통 테이블이 아니라 `report.intake_status`와 `report_decision.status`에 둠(규격 10장) |

받는 이벤트마다 중복과 순서 역전을 가리는 값입니다.

| 이벤트 | 보내는 서비스 | 중복을 가리는 값 | 순서가 뒤집혀도 되는 이유 |
|---|---|---|---|
| EV-FOP-02 정비센터 입고 완료 | field-ops | 입고 번호 · `uq_closure_intake` | 닫을 신고를 도착 순서가 아니라 입고 시각과 접수 시각의 비교로 고름. 이미 닫힌 신고는 바꾸지 않음 |
| EV-RNT-04 장기 미회수 변경 | 지역 rental | 자전거 식별번호 + 변경 차수 · `pk_unrecovered_change`, `uq_closure_unrecovered` | 현재 표시는 가장 큰 차수. 뒤늦은 과거 Y는 그때의 대상만 닫고 표시를 되돌리지 않음 |
| EV-BIK-03 고장 신고 사유 해제 | bike | 자전거 식별번호 + 정비 결과 제출 시각 · `uq_closure_cleared` | 제출 시각 전에 접수된 고장 신고만 닫음. 재전송은 같은 자전거·같은 제출 시각으로 옴 |
| EV-TNT-02 지자체 상태 변경 | tenant | 상태 변경 번호 · `latest_change_no`와 `applied_no`의 조건부 갱신 | 더 큰 번호만 반영. 예정과 적용 확정을 따로 비교 |

## 6. 보존과 삭제

| 테이블 | 보존 시작점·기간 | 만료·탈퇴·철거 처리 | 근거 |
|---|---|---|---|
| `report`, `report_decision`, `report_reply`, `report_notice` | 신고가 종료된 시각부터 3년 | 탈퇴 확정 때 지우지 않음. report는 EV-ACC-04를 받지 않고 신고를 회원 번호로 보관함(개인 식별 정보는 account에만 있음). `session_end_evidence`는 접수 반영이 확정되거나 거절되면 비움(안). 지역 스키마라 정리 확인이 끝나 지역을 철거할 때 함께 없어지며, 철거 뒤 보존이 필요한지는 7장 | Account D-ACC-14, D-RPT-09 |
| `closure_event`, `unrecovered_change` | 받은 시각부터 3년. 그 사건으로 닫은 신고가 남아 있으면 그 신고와 함께 | 재전송 기간(3일(안))이 지나기 전에는 지우지 않음 | F-RPT-07 E1 |
| `tenant_snapshot` | 계속 둠 | 지역 철거 때 스키마와 함께 삭제. 재참여는 새 지자체 번호라 이어 붙이지 않음 | D-RPT-09 |
| `outbox_event` | 공통 규격 10장 | 공통 규격 10장 | 규격 10장 |

## 7. 미정

| 질문 | 영향받는 테이블·계약 | 협의 대상 | 확정 시점 |
|---|---|---|---|
| 신고 위치의 형식. rental과 같은 위도·경도로 잡음 | `report.location_lat`, `location_lng`, Rent F-RNT-05·06 | 규성(rental ERD), 앱 | rental ERD 작성 때 |
| rental이 접수 반영과 처리 반영에 답하는 결과 코드와 거절 사유 코드의 목록. 받은 값을 30자·60자로 그대로 저장함 | `report.intake_result`, `intake_reject_code`, `report_decision.rental_result`, `reject_code` | 규성(rental API) | rental API 명세서 작성 때 |
| 세션 종료 증거의 구조와 크기. 원문 그대로 `jsonb`로 잡음. Rent F-RNT-05의 선택 입력 '시도한 해제 경로'는 시민 신고에서 받지 않아 컬럼을 두지 않음(D-RPT-22) | `report.session_end_evidence`, Rent F-RNT-05·06 | 규성(rental), 앱 | rental API 명세서 작성 때 |
| 지역 철거 뒤 신고 기록의 보존. 3년 보관(Account D-ACC-14)과 지역 스키마 철거가 겹침. 중앙 사본은 두지 않음(D-RPT-14) | 6장 전체 | 규성, 인프라팀 | 철거 절차 확정 때 |
| 신규 신고·답변 구분값과 EV-RPT-04 종료 사유 구분값의 이름(기능명세서 5.2). 3장의 코드를 그대로 쓰는 것으로 제안 | `report_notice.close_reason`, `report_reply.change_kind` | 한일(notification) | API 명세서 작성 때 |
| 예상 건수의 실제 숫자 | 2장, 색인 | 기획·운영 | 이용 규모 가정이 정해질 때 |
