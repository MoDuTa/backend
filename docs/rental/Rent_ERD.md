# 대여(rental) 서비스 ERD

- 서비스와 담당 · rental(대여) / 규성
- 기준 · [대여 기능명세서](./Rent_기능명세서.md) `ac66d04` · F-RNT-01~35, D-RNT-01~158
- 배포와 소유 범위 · 지역 rental은 지자체마다 스키마 `r{지자체 번호}_rental`(예시 `r001_rental`, DB 계정 `r001_rental_app`), 중앙 rental은 스키마 `central_rental`(DB 계정 `central_rental_app`)
- 실행용 정의 · 지역 [Rent_ERD.sql](./Rent_ERD.sql), 중앙 [Rent_Central_ERD.sql](./Rent_Central_ERD.sql). 이 문서의 3장과 같은 정의에서 함께 만든 파일입니다

[공통 API·DB 규격](../공통_API·DB규격.md) 5·7·10장을 따릅니다. "(안)"은 작성자 제안값입니다. 업무 규칙과 흐름은 기능명세서의 번호로 가리키고 여기에 다시 쓰지 않습니다. 지역 스키마의 SQL은 지자체 001용 예시입니다. 업무상 지자체 번호는 지역 스키마에서 식별하며 다른 지역과 조인하지 않습니다.

## 1. 전체 그림

rental은 두 곳에 나뉘어 배포됩니다(D-RNT-123). 지자체 안에서 끝나는 것(대여 요청, 대여, 자전거 이용 상태, 단말 사건, 신고, 재고, 사본)은 지역 rental이, 이용자 한 명을 전국에서 봐야 하는 것(이용자 선점 자리, 반영 대기 요금, 탈퇴 잠금, 이용 내역 목록)은 중앙 rental이 가집니다. 두 스키마 사이에는 FK가 없고 동기 호출(F-RNT-33)과 이벤트(EV-RNT-02·03·11·12)로만 이어집니다.

### 1.1 지역 rental · 테이블 35개

| 묶음 | 테이블 | 다루는 기능 |
|---|---|---|
| 대여 시작 | `rent_ticket`, `rent_request`, `permit_token` | 사전 조회와 승인(F-RNT-01), 결과 확인(F-RNT-02·08·19) |
| 대여와 요금 | `rental`, `rental_fee`, `rental_end_record`, `notice_sent`, `temp_unlock_request`, `lock_judgement` | 반납(F-RNT-03), 임시잠금 해제(F-RNT-04), 연체·도난 전환(F-RNT-18), 요금 처리 결과(F-RNT-22), 날짜별 집계(F-RNT-32) |
| 자전거 | `bike_copy`, `bike_usage`, `bike_last_seen`, `bike_usage_history`, `usage_restriction`, `restriction_seq` | 이용 상태(F-RNT-09·13·14·24), 단말 상태 감시(F-RNT-20), 점검 요청(F-RNT-25) |
| 단말 | `device_cursor`, `device_boot_anchor`, `device_event`, `signature_mismatch_report` | 단말 메시지 수신(F-RNT-16), 서명 불일치 집계(F-RNT-17) |
| 신고·현장 요청·이상 건 | `user_report`, `external_request`, `anomaly`, `comm_outage` | 신고 반영과 처리(F-RNT-05·06·07), 현장 작업(F-RNT-21·24·25), 예외 목록(F-RNT-15) |
| 재고 | `station_stock`, `beacon_check_notice` | 재고 변경과 다시 보내기(F-RNT-30), 비콘 점검 필요(F-RNT-20) |
| 사본 | `station_copy`, `station_beacon_copy`, `policy_copy`, `policy_sync`, `tenant_snapshot`, `copy_sync_request`, `copy_reconcile_log` | 사본 갱신·대조(F-RNT-26), 지자체 상태(F-RNT-28) |
| 이관·탈퇴 | `migrated_rental`, `migration_request`, `withdrawal_done` | 이관된 과거 대여(F-RNT-35), 탈퇴 확정 정리(F-RNT-27) |

```mermaid
erDiagram
    rent_request ||--o{ rental : "대여 요청"
    rental ||--o{ rental_fee : "대여"
    rental ||--o{ rental_end_record : "대여"
    rental ||--o{ temp_unlock_request : "대여"
    bike_copy ||--o{ bike_usage : "자전거 사본"
    bike_usage ||--o{ bike_last_seen : "자전거 이용 정보"
    bike_usage ||--o{ bike_usage_history : "자전거 이용 정보"
    bike_copy ||--o{ usage_restriction : "자전거 사본"
    device_cursor ||--o{ device_boot_anchor : "단말"
    station_copy ||--o{ station_beacon_copy : "대여소 사본"
    migrated_rental ||--o{ migration_request : "이관 대여"
    rent_ticket {
        varchar rent_request_id PK
        varchar status
    }
    rent_request {
        varchar rent_request_id PK
        varchar status
    }
    permit_token {
        varchar request_id PK
        integer issue_no PK
    }
    rental {
        varchar rental_id PK, FK
        varchar status
    }
    rental_fee {
        varchar rental_id PK, FK
        integer revision PK
    }
    rental_end_record {
        varchar rental_id PK, FK
    }
    notice_sent {
        varchar cause_id PK
    }
    temp_unlock_request {
        varchar unlock_request_id PK
        varchar rental_id FK
        varchar status
    }
    lock_judgement {
        bigint judgement_id PK
        varchar result
    }
    bike_copy {
        varchar bike_no PK
    }
    bike_usage {
        varchar bike_no PK, FK
    }
    bike_last_seen {
        varchar bike_no PK, FK
    }
    bike_usage_history {
        bigint history_id PK
        varchar bike_no FK
    }
    usage_restriction {
        bigint restriction_id PK
        varchar bike_no FK
        varchar status
    }
    restriction_seq {
        varchar bike_no PK
        varchar reason_type PK
    }
    device_cursor {
        bytea device_key PK
    }
    device_boot_anchor {
        bytea device_key PK, FK
        bigint boot_no PK
    }
    device_event {
        bytea device_key PK
        bigint event_seq PK
    }
    signature_mismatch_report {
        bigint report_id PK
    }
    user_report {
        varchar report_id PK
        varchar status
    }
    external_request {
        varchar request_type PK
        varchar request_id PK
        jsonb result
    }
    anomaly {
        varchar anomaly_id PK
        varchar status
    }
    comm_outage {
        bigint outage_id PK
    }
    station_stock {
        varchar station_id PK
    }
    beacon_check_notice {
        varchar station_id PK
        date check_date PK
    }
    station_copy {
        varchar station_id PK
        varchar status
    }
    station_beacon_copy {
        varchar beacon_id PK
        varchar station_id FK
    }
    policy_copy {
        varchar policy_version PK
    }
    policy_sync {
        smallint singleton_id PK
    }
    tenant_snapshot {
        smallint singleton_id PK
    }
    copy_sync_request {
        varchar target_type PK
        varchar target_id PK
    }
    copy_reconcile_log {
        bigint log_id PK
    }
    migrated_rental {
        varchar history_id PK
    }
    migration_request {
        varchar reflect_request_id PK
        varchar outcome
        varchar history_id FK
    }
    withdrawal_done {
        varchar user_id PK
        varchar withdrawal_request_id PK
    }
```

그림에는 PK, FK, 상태 컬럼만 넣었습니다. 대여 요청·대여·신고·이관 대여는 자전거와 대여소를 번호로만 가리키고 FK를 걸지 않습니다. 사본이 늦게 오거나 다시 맞춰지는 동안에도 대여 기록이 막히지 않아야 하기 때문입니다. FK는 rental이 직접 만드는 행 사이(대여 요청 → 대여 → 요금·종료 기록)와 사본 안(대여소 → 비콘)에만 있습니다.

### 1.2 중앙 rental · 테이블 9개

| 묶음 | 테이블 | 다루는 기능 |
|---|---|---|
| 자리와 요금 | `user_slot`, `slot_release`, `rental_fee_state`, `withdrawal_lock` | 이용자 선점 자리와 반영 대기 요금(F-RNT-33), 탈퇴 잠금(F-RNT-27) |
| 이용 내역 | `ride_history`, `ride_fee_history`, `ride_report_history`, `handover_verification`, `handover_digest` | 중앙 이용 내역과 철거 전 보존(F-RNT-34), 이용 내역 조회(F-RNT-11) |

```mermaid
erDiagram
    ride_history ||--o{ ride_fee_history : "중앙 이용 내역"
    ride_history ||--o{ ride_report_history : "중앙 이용 내역"
    user_slot {
        varchar user_id PK
    }
    slot_release {
        varchar rent_request_id PK
        integer slot_seq PK
    }
    rental_fee_state {
        varchar rental_id PK
    }
    withdrawal_lock {
        varchar user_id PK
        varchar withdrawal_request_id PK
        varchar status
    }
    ride_history {
        varchar ride_id PK
    }
    ride_fee_history {
        varchar ride_id PK, FK
        integer revision PK
    }
    ride_report_history {
        varchar ride_id PK, FK
        varchar report_id PK
        varchar status
    }
    handover_verification {
        varchar prev_tenant_id PK
        bigint end_applied_no PK
        integer verify_round PK
    }
    handover_digest {
        varchar prev_tenant_id PK
        bigint end_applied_no PK
        integer verify_round PK
        timestamptz base_at PK
        varchar ride_id PK
    }
```

## 2. 테이블 목록

지역 rental

| 테이블 | 뜻 | 기능명세서 0.2 데이터 | 스키마 | 예상 건수와 근거 |
|---|---|---|---|---|
| `rent_ticket` | 대여 시도권. 사전 조회가 통과한 조건을 60초 동안 묶어 둠 | 대여 시도권 | `r001_rental` | 사전 조회 통과 횟수. 무효·만료는 하루 뒤 삭제 |
| `rent_request` | 대여 요청. 첫 승인부터 대여 확정이나 실패까지 | 대여 요청 | `r001_rental` | 승인된 대여 시도 수 |
| `permit_token` | 허가 토큰 발급 이력과 그 토큰으로 발급한 허가값 | 대여 요청(허가값별 단말 난수·발급 시각) | `r001_rental` | 대여 요청·예비 경로 해제·상태 확인마다 1~3건. 요청이 끝나고 30일 뒤 삭제 |
| `rental` | 대여. 대여 확정부터 종료까지 | 대여 | `r001_rental` | 대여 확정 건수 |
| `rental_fee` | 대여 한 건의 차수별 확정 요금과 billing 처리 결과 | 대여(차수별 확정 요금·billing 처리 결과) | `r001_rental` | 끝난 대여마다 1건, 정정마다 1건 |
| `rental_end_record` | 대여 종료를 처음 알린 때의 값과 날짜별 대조용 기록일 | 대여(최초 종료 발행 당시 값과 기록일·정정 재전송 기록일) | `r001_rental` | 끝난 대여마다 1건 |
| `notice_sent` | 보낸 알림. 같은 알림을 한 번만 보내기 위한 기록 | 대여(보낸 알림) | `r001_rental` | 대여마다 1~5건 |
| `temp_unlock_request` | 예비 경로의 임시잠금 해제 요청 | 임시잠금 해제 요청 | `r001_rental` | 예비 경로 해제 시도 수 |
| `lock_judgement` | 잠금 결과 한 건에 대한 반납 판정과 그 근거 | 대여(반납 판정에 쓴 비콘·GPS·가운데 위치·거리) | `r001_rental` | 대여 중 잠금 횟수. 대여마다 1~3건 |
| `bike_copy` | 자전거 사본. bike가 원본 | 사본(자전거) | `r001_rental` | 지자체의 자전거 수(전국 34만 대 기준 지자체당 수천 대) |
| `bike_usage` | 자전거 이용 정보. 이용 상태와 현재 대여소 | 자전거 이용 정보 | `r001_rental` | 지자체의 자전거 수 |
| `bike_last_seen` | 상태 보고로 받은 마지막 위치와 수신 시각 | 자전거 이용 정보(마지막 위치·위치 확인 시각·LTE 수신 시각) | `r001_rental` | 지자체의 자전거 수. 자전거마다 10분에 한 번 갱신 |
| `bike_usage_history` | 이용 상태 변경 이력 | 이용 상태 변경 이력 | `r001_rental` | 자전거마다 하루 수 건. 1년 보존(미회수인 동안의 미회수 이력은 더 둠) |
| `usage_restriction` | rental이 bike에 요청한 사용 제한(점검·단말 확인 필요 지정) | 요청한 사용 제한 | `r001_rental` | 자전거마다 연 수 건 |
| `restriction_seq` | 자전거·사유별 마지막 지정 순번 | 사용 제한 순번 | `r001_rental` | 자전거 수 × 써 본 사유 수 |
| `device_cursor` | 단말별 확인 순번과 마지막 부팅 번호 | 단말 사건 기록(확인 순번·부팅 번호) | `r001_rental` | 단말 수. 교체하면 새 행 |
| `device_boot_anchor` | 부팅별 시각 기준점 | 단말 사건 기록(시각 기준점) | `r001_rental` | 단말마다 부팅 횟수 |
| `device_event` | 단말 사건 기록 | 단말 사건 기록 | `r001_rental` | 대여마다 수 건. 90일 보존(예외는 6장) |
| `signature_mismatch_report` | 앱이 보낸 서명 불일치 보고 | 서명 불일치 보고 | `r001_rental` | 드묾. 90일 보존 |
| `user_report` | report가 전달한 잠금 해제 실패·반납 확인 실패 신고와 처리 | 이용자 신고 | `r001_rental` | 대여 수의 1% 미만(가정) |
| `external_request` | report·field-ops·bike가 번호를 붙여 보낸 요청의 처리 결과 | report 요청 멱등, field-ops 스캔 멱등 | `r001_rental` | 현장 스캔 수 + 신고 수 |
| `anomaly` | 이상 건. 관리자 예외 목록에 보이는 것 | 이상 건 | `r001_rental` | 대여 수의 1% 미만(가정). 처리 후 1년 보존 |
| `comm_outage` | 지자체 통신 장애 기간 | 지자체 통신 장애 | `r001_rental` | 연 수 건 |
| `station_stock` | 대여소별 대여 가능 자전거 수와 직전 발행 차수 | 대여소별 재고 | `r001_rental` | 지자체의 대여소 수 |
| `beacon_check_notice` | 대여소에 보낸 비콘 점검 필요 | 대여소별 재고(비콘 점검 필요 하루 1회) | `r001_rental` | 대여소마다 하루 최대 1건 |
| `station_copy` | 대여소 사본. station이 원본 | 사본(대여소) | `r001_rental` | 지자체의 대여소 수 |
| `station_beacon_copy` | 대여소에 설치된 비콘 사본 | 사본(설치 비콘) | `r001_rental` | 대여소마다 1~수 개 |
| `policy_copy` | 운영 정책 버전 사본. policy가 원본 | 사본(운영 정책) | `r001_rental` | 정책 변경 횟수. 연 수 건 |
| `policy_sync` | 운영 정책 사본에 반영한 마지막 변경 순서 | 사본(운영 정책) | `r001_rental` | 1행 |
| `tenant_snapshot` | 이 지자체의 상태 사본. tenant가 원본 | 사본(지자체 상태) | `r001_rental` | 1행 |
| `copy_sync_request` | 판정을 막았거나 신고받은 사본 한 건을 원본에 물은 시각 | 다시 보내기 제한 시각(단건 사본 조회) | `r001_rental` | 거절이나 신고가 생긴 자전거·대여소 수. 하루 뒤 삭제 |
| `copy_reconcile_log` | 사본 대조 한 번의 결과 | 사본 대조 기록 | `r001_rental` | 하루 4건 + 정책 대조 하루 24건. 90일(안) 보존 |
| `migrated_rental` | 이관 대여. 기존 지역 서비스에서 반납이 끝난 과거 대여 | 이관 대여 | `r001_rental` | 이관 회원 수 × 과거 대여 수 |
| `migration_request` | 이관 대여 저장 요청 번호별 확정 결과 | 이관 대여(반영 요청 번호, 거절 기록, 다른 번호 연결) | `r001_rental` | 이관 대여 수와 거의 같음 |
| `withdrawal_done` | 탈퇴 확정을 처리한 기록 | 탈퇴 확정 처리 기록 | `r001_rental` | 이 지자체에 기록이 있는 탈퇴 회원 수 |

중앙 rental

| 테이블 | 뜻 | 기능명세서 0.2 데이터 | 스키마 | 예상 건수와 근거 |
|---|---|---|---|---|
| `user_slot` | 이용자 선점 자리. 이용자 한 명이 전국에서 대여 하나만 갖게 하는 행 | 이용자 선점 자리 | `central_rental` | 대여를 한 번이라도 시도했거나 탈퇴를 접수한 회원 수 |
| `slot_release` | 해제한 대여 요청 번호와 해제 이력 | 이용자 선점 자리(해제한 대여 요청 번호, 해제 이력) | `central_rental` | 대여 요청 수 |
| `rental_fee_state` | 대여별 반영 대기 요금과 billing이 반영한 차수 | 이용자별 반영 대기 요금 | `central_rental` | 요금이 있는 대여 수 + 반영 완료를 받은 대여 수 |
| `withdrawal_lock` | 탈퇴 요청별 잠금 기록 | 탈퇴 잠금 | `central_rental` | 탈퇴를 시도한 횟수 |
| `ride_history` | 중앙 이용 내역. 종료된 대여와 이관 대여를 이용자별로 모은 것 | 중앙 이용 내역 | `central_rental` | 전국의 끝난 대여 수 + 이관 대여 수 |
| `ride_fee_history` | 철거 전 보존으로 넘겨받은 차수별 요금 정정 이력 | 중앙 이용 내역(요금 정정 이력) | `central_rental` | 철거한 지자체의 대여 수 × 평균 차수 |
| `ride_report_history` | 철거 전 보존으로 넘겨받은 이용자 신고와 처리 결과 | 중앙 이용 내역(신고와 처리 결과) | `central_rental` | 철거한 지자체의 신고 수 |
| `handover_verification` | 철거 전 상세 인수의 검증 기록 | 철거 전 인수 검증 | `central_rental` | 철거한 지자체 수 × 검증 차수 |
| `handover_digest` | 인수 검증에서 나눠 받은 원본의 번호와 최종 차수 | 철거 전 인수 검증(나눠 받은 원본의 번호와 최종 차수) | `central_rental` | 검증 중인 지자체의 대여 수. 대조를 확정하면 0 |

실제 숫자는 이용 규모 가정이 정해지면 채웁니다(7장).

테이블로 만들지 않은 것

| 0.2의 데이터 | 두는 곳 | 이유 |
|---|---|---|
| 대여 시도권의 '만료' 상태 | `rent_ticket.issued_at`으로 계산 | 60초마다 상태를 바꾸는 작업을 두지 않음 |
| 상태 보고 원문 | 저장하지 않음 | 마지막 위치와 수신 시각만 `bike_last_seen`에 둠(D-RNT-110) |
| 사전 조회 횟수 제한 | Gateway의 요청 한도 | rental은 Redis를 쓰지 않음(부록 B.3) |
| 서버 서명 개인키, 봉인 개인키, 세션 키 암호화 키 | 배포 비밀값(Vault). 지자체마다 따로 둠(D-RNT-172). 환경 변수 이름과 형식은 [인프라 전달 목록](../인프라_전달_목록.md) 2.2 | 테이블에는 암호문(`session_key_enc`)과 키 ID만 둠. 같은 요청으로 다시 승인하면 `session_key_enc`를 풀어 같은 세션 키를 씀(D-RNT-171). `server_key_id`에는 지자체 번호가 들어 있음(D-RNT-174) |
| 단말 임시 공개키 | 저장하지 않음 | 승인할 때 세션 키를 암호화하는 데만 씀(D-RNT-171). 같은 단말 난수로 다시 오면 저장한 `permit_value`를 그대로 돌려줌 |
| 다른 지역 건 복구 요청(F-RNT-33의 8) | 저장하지 않음 | 요청만으로 막기를 풀지 않고, 실패하면 다음 시도 때 다시 확인함. 1분에 한 번 제한은 원래 지역의 `release_resent_at`, `fee_resent_at` |
| 장기 미회수 표시, 신호 끊김 표시 | `bike_usage`의 컬럼 | 이용 상태가 아니라 자전거에 붙는 표시(D-RNT-99) |

## 3. 테이블 정의

'쓰는 기능'의 번호는 아래 기능을 가리킵니다. 공통 흐름 S1~S4는 그 흐름을 부르는 기능 번호로 적었습니다.

| 번호 | 기능 |
|---|---|
| F-RNT-01 | 자전거 대여 |
| F-RNT-02 | 대여 결과 확인 |
| F-RNT-03 | 자전거 반납 |
| F-RNT-04 | 임시잠금 해제 |
| F-RNT-05 | 잠금 해제 실패 신고 반영 |
| F-RNT-06 | 반납 확인 실패 신고 반영 |
| F-RNT-07 | 신고 처리 반영 |
| F-RNT-08 | 결과 확인 중 대여 요청 처리 |
| F-RNT-09 | 발견 처리 |
| F-RNT-10 | 진행 중 대여 조회 |
| F-RNT-11 | 이용 내역 조회 |
| F-RNT-12 | 대여·반납 내역 조회 |
| F-RNT-13 | 자전거 목록·상태 이력 조회 |
| F-RNT-14 | 도난·분실 목록 조회 |
| F-RNT-15 | 관리자 예외 목록 |
| F-RNT-16 | 단말 메시지 수신 |
| F-RNT-17 | 서명 불일치 보고 집계 |
| F-RNT-18 | 연체·도난 전환 |
| F-RNT-19 | 결과 확인 중 관리자 이관 |
| F-RNT-20 | 단말 상태 감시 |
| F-RNT-21 | 대여자 도난 신고 반영 |
| F-RNT-22 | 요금 처리 결과 반영 |
| F-RNT-24 | 현장 작업 반영 |
| F-RNT-25 | 고장 신고·미발견·위치 정정 반영 |
| F-RNT-26 | 사본 갱신·대조 |
| F-RNT-27 | 탈퇴 잠금 |
| F-RNT-28 | 지자체 상태 변경 반영 |
| F-RNT-29 | 정리 전 남은 대여 수 조회 |
| F-RNT-30 | 대여소별 재고 다시 보내기 |
| F-RNT-31 | 현장 현황 조회 |
| F-RNT-32 | 날짜별 대여 집계 조회 |
| F-RNT-33 | 이용자 선점 자리와 반영 대기 요금 제공(중앙) |
| F-RNT-34 | 중앙 이용 내역 반영(중앙) |
| F-RNT-35 | 이관된 과거 대여 저장 |

번호의 형식. 대여 요청 번호(= 대여 번호), 임시잠금 해제 요청 번호, 이관 대여의 이력 번호는 '지자체 번호-UUIDv7' 40자입니다(D-RNT-68). 자전거 식별번호는 '지자체 번호-6자리' 10자이고, 대여소 번호와 비콘 식별번호는 station의 값 40자, 회원 번호는 account의 값 40자입니다. 지역 스키마의 테이블에는 `tenant_id`를 두지 않습니다(규격 7.1).

**pod 2개에서 중복을 막는 장치.** 세 가지를 씁니다. 스케줄(F-RNT-17~20·22·26·28·30)은 ShedLock으로 한 pod만 실행하지만, 잠금이 풀린 뒤 다시 돌아도 결과가 같도록 이 세 가지를 그대로 둡니다(D-RNT-140, [공통 규격 10장](../공통_API·DB규격.md#10-공통-테이블) `shedlock`).

1. 유일 제약. 같은 단말 사건, 같은 신고·스캔, 같은 알림, 같은 차수가 두 번 들어가지 않게 합니다. `INSERT … ON CONFLICT DO NOTHING`이 1건일 때만 다음 일을 합니다.
2. 조건을 건 갱신. `UPDATE … WHERE 번호 = ? AND status = 이전 상태`처럼 읽은 값을 조건에 넣고, 바뀐 행이 1일 때만 같은 트랜잭션에서 이벤트와 알림을 넣습니다. 두 pod의 스케줄이 같은 대여를 잡아도 한쪽만 1건이 됩니다.
3. 행 잠금. 대여소별 재고의 수량과 차수는 `station_stock` 행을 잡고 바꿉니다(D-RNT-107). 신고 처리 결정은 대여, 자전거, 신고 행을, 신고 접수는 대여(없으면 대여 요청)와 자전거 행을 잡고 판정합니다(D-RNT-178·234, 세션 종료 증거가 있을 때의 순서는 3.21). 잠금 결과의 반영과 요금 미확정 대여의 첫 확정은 대여 행을 잡고 판정합니다(D-RNT-181, 3.4). 중앙의 자리 잡기, 다시 잡기, 해제는 `user_slot` 행을 잡고 해제 기록을 확인합니다(D-RNT-211, 3.36). 탈퇴 처리와 이용 내역의 회원 번호 저장도 이 행을 먼저 잡습니다(D-RNT-202, 3.40). 한 지자체의 철거 전 상세 보존, 검증 확정, 조회 전환은 지자체 번호로 트랜잭션 advisory 잠금을 잡아 차례로 처리합니다(D-RNT-210, 3.43).

### 지역 rental

### 3.1 rent_ticket

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `rent_request_id` | varchar(40) | N | 없음 | 대여 요청 번호. '지자체 번호-UUIDv7' 40자. 승인되면 대여 요청과 대여의 번호가 됨(D-RNT-68) | F-RNT-01 |
| `user_id` | varchar(40) | N | 없음 | 회원 번호 | F-RNT-01 |
| `bike_no` | varchar(10) | N | 없음 | 자전거 식별번호 | F-RNT-01 |
| `station_id` | varchar(40) | N | 없음 | 사전 조회 때 자전거가 있던 대여소 | F-RNT-01 |
| `policy_version` | varchar(40) | N | 없음 | 사전 조회 때의 운영 정책 버전 | F-RNT-01 |
| `pass_id` | varchar(40) | N | 없음 | billing이 대여 자격 확인에서 준 이용권 번호 | F-RNT-01 |
| `ride_minutes` | integer | N | 없음 | 1회 이용 시간(분). billing이 준 값(D-RNT-76) | F-RNT-01 |
| `status` | varchar(10) | N | 'VALID' | 상태. 만료는 저장하지 않고 발급 시각으로 계산 | F-RNT-01 |
| `issued_at` | timestamptz | N | 없음 | 발급 시각. 60초가 지나면 만료로 봄 | F-RNT-01 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_rent_ticket` | `rent_request_id` | 시도권 하나 | D-RNT-02 |
| UNIQUE | `uq_ticket_user_valid` | `(user_id) WHERE status = 'VALID'` | 이용자당 유효한 시도권 하나. 새 사전 조회는 앞의 것을 무효로 바꾼 뒤 넣음 | D-RNT-02 |
| CHECK | `ck_ticket_status` | `status IN ('VALID','USED','VOID')` | 허용된 상태만 저장 | 0.3 |
| CHECK | `ck_ticket_minutes` | `ride_minutes > 0` | 이용 시간은 양수 | D-RNT-76 |
| INDEX | `ix_ticket_user` | `(user_id)` | 탈퇴 확정 때 그 회원의 시도권 모두 지우기 | D-RNT-206 |
| INDEX | `ix_ticket_issued` | `(issued_at) WHERE status <> 'USED'` | 하루 한 번 정리 배치 | 부록 B.3 |

첫 승인은 `UPDATE rent_ticket SET status = 'USED' WHERE rent_request_id = ? AND status = 'VALID' AND issued_at > :승인 요청을 받은 시각 - interval '60 seconds'`, `rent_request` 넣기, `bike_usage` 선점을 한 트랜잭션으로 합니다. 트랜잭션 시작 시각인 `now()`로 비교하면 마감 전에 받은 승인도 거절될 수 있어 쓰지 않습니다(R-RNT-03). 하나라도 바뀐 행이 0이면 모두 되돌립니다(부록 B.1).

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `status` | VALID | 유효 | 0.3 |
| `status` | USED | 사용됨. 첫 승인에서 대여 요청이 된 것 | F-RNT-01 |
| `status` | VOID | 무효. 같은 이용자의 새 사전 조회가 덮어씀 | D-RNT-02 |

탈퇴 확정(EV-ACC-04) 때는 그 회원의 행을 상태와 상관없이 지웁니다(D-RNT-206). `user_id`가 필수이고 사용된 행의 번호가 대여 번호라, 남겨 두면 회원 번호를 지운 대여를 다시 회원과 이을 수 있습니다.

### 3.2 rent_request

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `rent_request_id` | varchar(40) | N | 없음 | 대여 요청 번호. 대여가 확정되면 대여 번호와 같음 | F-RNT-01·02·05·08·19 |
| `user_id` | varchar(40) | Y | 없음 | 회원 번호. 탈퇴 확정 때 NULL로 바꿈(D-RNT-35) | F-RNT-01·02·27 |
| `bike_no` | varchar(10) | N | 없음 | 자전거 식별번호 | F-RNT-01·08 |
| `device_key` | bytea | N | 없음 | 첫 승인 때 서명을 확인한 단말 공개키(32바이트). 단말을 다른 자전거로 옮긴 뒤 온 이 대여의 사건을 알아보고(D-RNT-189), 이 단말의 응답과 상태 보고만 미실행 증명으로 쓰는 데 씀(D-RNT-190) | F-RNT-01·16 |
| `station_id` | varchar(40) | N | 없음 | 승인 때 자전거가 있던 대여소. 확정되면 대여 대여소 | F-RNT-01 |
| `policy_version` | varchar(40) | N | 없음 | 운영 정책 버전 | F-RNT-01 |
| `pass_id` | varchar(40) | N | 없음 | 이용권 번호 | F-RNT-01 |
| `ride_minutes` | integer | N | 없음 | 1회 이용 시간(분) | F-RNT-01 |
| `status` | varchar(16) | N | 'PENDING_UNLOCK' | 상태 | F-RNT-01·02·05·08·19 |
| `slot_result` | varchar(10) | Y | 없음 | 중앙 rental 자리 잡기 결과. 응답을 기록하기 전에는 NULL | F-RNT-01 |
| `pass_mark_result` | varchar(10) | Y | 없음 | billing 이용권 사용 표시 결과. NULL이면 다시 받을 때 billing에서 결과부터 확인하고(API-BIL-22), 기록이 없으면 표시를 다시 요청(D-RNT-03) | F-RNT-01 |
| `approved_at` | timestamptz | N | 없음 | 첫 승인 시각 | F-RNT-01 |
| `last_permit_at` | timestamptz | Y | 없음 | 마지막 허가값 발급 시각. 관리자 확정이면 대여 시작 시각(D-RNT-32) | F-RNT-01·08 |
| `attempt_deadline_at` | timestamptz | Y | 없음 | 시도 마감. 대여 요청 번호 발급 + 60초. 허가값을 다시 받아도 바꾸지 않음 | F-RNT-01·02·19 |
| `escalated_at` | timestamptz | Y | 없음 | 관리자에게 이관한 시각 | F-RNT-08·19 |
| `decision_basis` | varchar(30) | Y | 없음 | 확정·실패의 판정 근거 | F-RNT-02·08 |
| `fail_reason` | varchar(30) | Y | 없음 | 실패 사유 | F-RNT-02 |
| `decided_at` | timestamptz | Y | 없음 | 확정 또는 실패한 시각. 실패면 자전거의 `bike_usage.state_changed_at`에도 같은 값을 넣음(D-RNT-152). 실패 뒤 늦은 열림으로 확정되면 그 시각으로 바꿈 | F-RNT-02·08·16 |
| `decided_by` | varchar(40) | Y | 없음 | 관리자가 처리했으면 그 계정 번호 | F-RNT-08 |
| `decision_memo` | varchar(500) | Y | 없음 | 관리자가 처리할 때 적은 현장 확인 메모. 관리자 처리가 아니면 NULL | F-RNT-08 |
| `is_released_by_report` | boolean | N | false | 잠금 해제 실패 신고로 자리를 비웠는지 | F-RNT-05 |
| `slot_seq` | integer | N | 0 | 자리 차수. 자리 다시 잡기를 부르기 전과 대여 확정 전의 자리 해제마다 1씩 올리고 그 값을 함께 보냄. 확정 뒤에는 바꾸지 않음(D-RNT-211) | F-RNT-01·02·05·08·16·19·33 |
| `release_resent_at` | timestamptz | Y | 없음 | 자리 해제를 마지막으로 다시 보낸 시각. 1분(안)에 한 번으로 제한 | F-RNT-01·33 |
| `session_key_enc` | bytea | Y | 없음 | 애플리케이션 키로 암호화한 세션 키. 해제 대기를 벗어나면 지움(D-RNT-40) | F-RNT-01 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_rent_request` | `rent_request_id` | 대여 요청 하나. 같은 시도권으로 두 번 승인되지 않음 | NF-RNT-02 |
| UNIQUE | `uq_request_bike_pending` | `(bike_no) WHERE status = 'PENDING_UNLOCK'` | 한 자전거에 해제 대기 요청 하나 | NF-RNT-03 |
| CHECK | `ck_request_status` | `status IN ('PENDING_UNLOCK','CONFIRMED','FAILED')` | 허용된 상태만 저장 | 0.3 |
| CHECK | `ck_request_decided` | `(status = 'PENDING_UNLOCK') = (decided_at IS NULL) AND (status = 'PENDING_UNLOCK' OR decision_basis IS NOT NULL) AND (status <> 'FAILED' OR fail_reason IS NOT NULL)` | 끝난 요청에는 시각과 근거가, 실패에는 사유가 있음 | R-RNT-08 |
| CHECK | `ck_request_results` | `(slot_result IS NULL OR slot_result IN ('TAKEN','REJECTED')) AND (pass_mark_result IS NULL OR pass_mark_result IN ('MARKED','REJECTED'))` | 허용된 결과만 저장 | D-RNT-124 |
| CHECK | `ck_request_permit` | `last_permit_at IS NULL OR (slot_result IS NOT NULL AND slot_result = 'TAKEN' AND pass_mark_result IS NOT NULL AND pass_mark_result = 'MARKED')` | 두 결과가 기록되기 전에는 허가값을 발급하지 않음 | D-RNT-03 |
| CHECK | `ck_request_key` | `status = 'PENDING_UNLOCK' OR session_key_enc IS NULL` | 해제 대기를 벗어나면 세션 키가 없음 | D-RNT-40 |
| CHECK | `ck_request_minutes` | `ride_minutes > 0` | 이용 시간은 양수 | D-RNT-76 |
| CHECK | `ck_request_device_key` | `octet_length(device_key) = 32` | 키 길이 | D-RNT-189 |
| CHECK | `ck_request_slot_seq` | `slot_seq >= 0` | 첫 자리 잡기가 0이고 그 뒤로 커지기만 함 | D-RNT-211 |
| INDEX | `ix_request_deadline` | `(attempt_deadline_at) WHERE status = 'PENDING_UNLOCK'` | 1분 주기로 마감에서 10초(안)가 지난, 허가값 없는 해제 대기 찾기 | F-RNT-19, D-RNT-111 |
| INDEX | `ix_request_user` | `(user_id, approved_at DESC)` | 번호 없는 대여 결과 확인과 신고 대상 찾기 | F-RNT-02·05 |
| INDEX | `ix_request_escalated` | `(escalated_at) WHERE status = 'PENDING_UNLOCK' AND escalated_at IS NOT NULL` | 관리자의 결과 확인 중 목록 | F-RNT-08·15 |
| INDEX | `ix_request_escalated_decided` | `(escalated_at, rent_request_id) WHERE status <> 'PENDING_UNLOCK' AND escalated_at IS NOT NULL` | 관리자 예외 목록의 처리된 이관 요청. 없으면 5년치 대여 요청을 모두 읽음 | F-RNT-15 |

상태는 조건을 건 갱신으로만 바꿉니다. 확정은 `UPDATE rent_request SET status = 'CONFIRMED', … WHERE rent_request_id = ? AND status IN ('PENDING_UNLOCK','FAILED')`가 1건일 때만 `rental`을 넣고 대여 확정(EV-RNT-01)을 아웃박스에 넣습니다. 실패한 요청이면 3.11의 자전거 갱신도 1건이어야 합니다(D-RNT-152). 허가값을 발급할 때 `last_permit_at`도 `status = 'PENDING_UNLOCK'`일 때만 바꾸고, 0건이면 `permit_token`에도 허가값을 저장하지 않습니다(D-RNT-111). 이때 대여 요청을 다시 읽어 `CONFIRMED`면 확정으로, `FAILED`면 거절로 답합니다(D-RNT-173). 실패는 `status = 'PENDING_UNLOCK'`일 때만 바꾸고 같은 트랜잭션에서 `decided_at`과 같은 값을 `bike_usage.state_changed_at`에 넣으며 자전거 선점을 풀고 `slot_seq`를 1 올린 자리 해제(EV-RNT-11, 3.11)와 이용권 사용 표시 해제(EV-RNT-08)를 넣습니다. 1분 스케줄 두 개가 같은 요청을 잡아도 한쪽만 1건이 됩니다(D-RNT-140).

단말 응답이나 상태 보고로 미실행을 증명해(R-RNT-05 2번·3번) 실패로 바꿀 때는 대여 요청 행을 `SELECT … FOR UPDATE`로 잡은 뒤, 센서 오류나 열림 증거를 이미 받았는지 먼저 봅니다. `dedupe_key`가 `SENSOR_ERROR:{대여 요청 번호}`나 `OPEN_AFTER_FAIL:{대여 요청 번호}`인 이상 건이 있으면(닫힌 건 포함) 바꾸지 않고 해제 대기로 둡니다(D-RNT-192). 상태 보고는 원문을 저장하지 않으므로 `device_event`로는 알 수 없습니다. `slot_seq`로도 보지 않습니다. 관리자의 대여 확정(F-RNT-08)과 신고도 이 값을 바꾸고, 확정을 미룬 열림 증거는 단말이 확인을 받을 때까지 지우지 않아 보고에 계속 실립니다. 이 두 이상 건을 넣을 때도 대여 요청 행을 먼저 잡습니다.

관리자가 대여로 확정할 때(F-RNT-08)는 `is_released_by_report`가 true인 요청만 중앙 자리를 다시 잡고, 3.11의 두 트랜잭션과 표를 그대로 씁니다. 두 트랜잭션 모두 행을 잡은 뒤 `OPEN_AFTER_FAIL:{대여 요청 번호}` 이상 건이 있으면(닫힌 건 포함) 확정하지 않습니다(F-RNT-08 E3, D-RNT-199). `user_id`가 NULL이면 중앙을 부르지 않고 거절합니다(E2). 중앙이 자리를 주지 않아 거절할 때는 이상 건을 넣지 않고 자리 해제만 넣습니다. 이상 건을 넣으면 자리가 빈 뒤의 확정과 뒤에 처음 온 열림 증거가 막힙니다. 자리 해제를 넣지 않으면, 앞서 응답이 없던 호출이 다른 대여가 끝난 뒤에 처리돼 자리를 채울 수 있습니다(D-RNT-211).

`user_id`가 NULL인 요청을 실패로 바꿀 때는 자리 해제(EV-RNT-11)를 넣지 않고, 이용권 사용 표시 해제(EV-RNT-08)는 `userId`를 비워 넣습니다(D-RNT-199).

판정 근거와 실패 사유의 코드 목록은 제안값입니다. API 명세서에서 응답 코드와 함께 확정합니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `status` | PENDING_UNLOCK | 해제 대기 | 0.3 |
| `status` | CONFIRMED | 대여 확정 | 0.3 |
| `status` | FAILED | 실패. 늦은 열림 증거가 왔을 때 실패 뒤 자전거의 상태와 대여소가 그대로이면 대여 확정으로 바뀔 수 있음 | R-RNT-08, D-RNT-152 |
| `slot_result / pass_mark_result` | TAKEN / MARKED | 성공 | D-RNT-124 |
| `slot_result / pass_mark_result` | REJECTED | 거절 | D-RNT-124 |
| `decision_basis` | UNLOCK_EVIDENCE | 단말의 열림 증거(안) | R-RNT-08 |
| `decision_basis` | NOT_EXECUTED | 단말의 미실행 증거(안) | R-RNT-08 |
| `decision_basis` | LTE_REPORT | 상태 보고로 미실행 인정(안) | D-RNT-82 |
| `decision_basis` | PRECHECK | 자리 잡기·이용권 사용 표시 거절이나 무응답(안) | D-RNT-124 |
| `decision_basis` | NO_PERMIT | 허가값 없이 시도 마감에서 10초(안)가 지남(안) | D-RNT-111 |
| `decision_basis` | ADMIN | 관리자 처리(안) | D-RNT-32 |
| `decision_basis` | LATE_EVIDENCE | 실패나 신고 뒤 늦은 열림 증거(안) | D-RNT-62·152 |
| `fail_reason` | SLOT_REJECTED / PASS_REJECTED / CALL_TIMEOUT | 자리 잡기 거절, 이용권 사용 표시 거절, 호출 무응답(안) | D-RNT-124 |
| `fail_reason` | NOT_EXECUTED / NO_PERMIT / ADMIN_FAILED | 열리지 않음, 허가값을 받지 않음, 관리자 실패 확정(안) | R-RNT-08 |

### 3.3 permit_token

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `request_id` | varchar(40) | N | 없음 | 요청 번호. 용도에 따라 대여 요청 번호, 임시잠금 해제 요청 번호, 상태 확인 번호 | F-RNT-01·04 |
| `issue_no` | integer | N | 없음 | 발급 번호. 같은 요청 안에서 몇 번째 토큰인지 | F-RNT-01·04 |
| `purpose` | varchar(16) | N | 없음 | 용도 | F-RNT-01·04 |
| `bike_no` | varchar(10) | N | 없음 | 자전거 식별번호 | F-RNT-01·04 |
| `server_key_id` | varchar(40) | N | 없음 | 서명에 쓴 서버 키 ID | F-RNT-01 |
| `token_issued_at` | timestamptz | N | 없음 | 토큰 발급 시각. 시각 기준점과 미실행 증명 판정에 씀. 대여·임시잠금 해제 토큰은 시도 마감까지, 상태 확인 토큰은 발급 + 60초까지 유효 | F-RNT-01·04 |
| `device_nonce` | bytea | Y | 없음 | 단말 응답에 담긴 단말 난수. 승인 전에는 NULL | F-RNT-01·04 |
| `permit_issued_at` | timestamptz | Y | 없음 | 허가값 발급 시각. 같은 요청의 허가값은 발급 번호 순서로만 발급함(R-RNT-03) | F-RNT-01·04·08 |
| `permit_value` | bytea | Y | 없음 | 발급한 허가값(서명 대상과 서명). 같은 난수로 다시 승인하면 그대로 돌려줌. 미실행 증명의 `permitRef`는 이 허가값 서명의 Base64 문자열과 대조(D-RNT-165) | F-RNT-01·04 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_permit_token` | `request_id, issue_no` | 요청 안의 발급 한 번 | 부록 B.1 |
| UNIQUE | `uq_permit_nonce` | `(request_id, device_nonce) WHERE device_nonce IS NOT NULL` | 같은 단말 난수에는 허가값 하나. 같은 허가값으로 두 번 열리지 않음 | NF-RNT-04 |
| CHECK | `ck_permit_purpose` | `purpose IN ('RENT','TEMP_UNLOCK','STATUS_CHECK') AND issue_no > 0` | 허용된 용도와 양수 발급 번호 | D-RNT-04 |
| CHECK | `ck_permit_issued` | `num_nonnulls(device_nonce, permit_issued_at, permit_value) IN (0, 3)` | 난수, 허가값, 발급 시각은 함께 있음 | 부록 B.1 |
| CHECK | `ck_permit_status_check` | `purpose <> 'STATUS_CHECK' OR permit_value IS NULL` | 상태 확인 토큰으로는 허가값을 발급하지 않음 | D-RNT-81 |
| INDEX | `ix_permit_issued` | `(token_issued_at)` | 정리 배치 | 부록 B.3 |

요청 번호는 용도에 따라 가리키는 테이블이 달라 FK를 걸지 않습니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `purpose` | RENT | 대여 요청 | D-RNT-04 |
| `purpose` | TEMP_UNLOCK | 임시잠금 해제(예비 경로) | D-RNT-25 |
| `purpose` | STATUS_CHECK | 상태 확인. 이전 대여가 안 끝난 자전거의 잠금 결과를 받으려는 것 | D-RNT-81 |

### 3.4 rental

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `rental_id` | varchar(40) | N | 없음 | 대여 번호. 대여 요청 번호와 같음 | F-RNT-01·03·10·11·12 |
| `user_id` | varchar(40) | Y | 없음 | 회원 번호. 탈퇴 확정 때 NULL로 바꿈(D-RNT-35) | F-RNT-01·10·11·27 |
| `bike_no` | varchar(10) | N | 없음 | 자전거 식별번호 | F-RNT-01·03·12 |
| `status` | varchar(10) | N | 'RIDING' | 상태 | F-RNT-03·10·18 |
| `started_at` | timestamptz | N | 없음 | 대여 시작 시각 | F-RNT-01·03·32 |
| `due_at` | timestamptz | N | 없음 | 반납 예정 시각. 시작 + 1회 이용 시간 | F-RNT-01·18 |
| `pass_id` | varchar(40) | N | 없음 | 이용권 번호 | F-RNT-01 |
| `rent_station_id` | varchar(40) | N | 없음 | 대여 대여소 | F-RNT-01·12 |
| `policy_version` | varchar(40) | Y | 없음 | 요금 항목을 고정한 운영 정책 버전. 요금 항목 없이 시작했으면 NULL이고 MASTER가 지정하면 채움(D-RNT-141) | F-RNT-01·15 |
| `charge_unit_minutes` | integer | Y | 없음 | 과금 단위(분). 대여 시작 때 고정 | F-RNT-01·03 |
| `unit_fee` | integer | Y | 없음 | 단위 요금(원) | F-RNT-01·03 |
| `grace_minutes` | integer | Y | 없음 | 유예시간(분) | F-RNT-01·03 |
| `fee_cap` | integer | Y | 없음 | 요금 상한(원). NULL이면 상한 없음(D-RNT-93) | F-RNT-01·03 |
| `theft_hours` | integer | Y | 없음 | 도난 기준(시간). 반납 예정 시각에 더해 도난 전환 예정 시각을 구함 | F-RNT-01·18 |
| `end_reason` | varchar(30) | Y | 없음 | 종료 사유. 최신 차수의 값 | F-RNT-03·07·18·21 |
| `ended_at` | timestamptz | Y | 없음 | 종료 시각. 최신 차수의 값 | F-RNT-03·11·12 |
| `return_station_id` | varchar(40) | Y | 없음 | 반납 대여소. 도난 전환처럼 반납이 아니면 NULL | F-RNT-03·12 |
| `is_late_return` | boolean | Y | 없음 | 늦은 반납 표시. 종료 시각이 반납 예정 시각 + 유예시간을 넘김(D-RNT-133). 종료 전에는 NULL | F-RNT-03·32 |
| `theft_converted_at` | timestamptz | Y | 없음 | 도난 전환한 시각. 반납으로 정정돼도 남김(D-RNT-84) | F-RNT-03·18 |
| `fee_revision` | integer | N | 0 | 마지막 확정 차수. 0이면 요금 미확정 | F-RNT-03·07·22 |
| `is_fee_pending` | boolean | N | false | 끝났지만 요금 항목이 없어 첫 확정을 미룬 대여(S3 E1) | F-RNT-03·15·29 |
| `is_no_charge` | boolean | N | false | 요금 없이 종료(F-RNT-07 A2) | F-RNT-07·32 |
| `is_theft_hold` | boolean | N | false | 도난 보류. 처리 전 신고가 있어 도난 전환을 미룸(D-RNT-22) | F-RNT-05·06·07·18 |
| `fee_resent_at` | timestamptz | Y | 없음 | 막힌 이용자의 재시도로 요금 확정을 다시 보낸 시각. 1분(안)에 한 번(D-RNT-134) | F-RNT-01·33 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_rental` | `rental_id` | 대여 요청 하나에 대여 하나 | NF-RNT-02 |
| FK | `fk_rental_request` | `rental_id → rent_request(rent_request_id)` | 대여 요청 | D-RNT-68 |
| UNIQUE | `uq_rental_bike_open` | `(bike_no) WHERE status <> 'ENDED'` | 한 자전거에 진행 중 대여 하나 | NF-RNT-03 |
| UNIQUE | `uq_rental_user_open` | `(user_id) WHERE status <> 'ENDED'` | 이 지자체에서 이용자당 진행 중 대여 하나. 전국 기준은 중앙의 이용자 선점 자리 | NF-RNT-03 |
| CHECK | `ck_rental_status` | `status IN ('RIDING','OVERDUE','ENDED')` | 허용된 상태만 저장 | 0.3 |
| CHECK | `ck_rental_end` | `(status = 'ENDED') = (ended_at IS NOT NULL) AND (ended_at IS NULL) = (end_reason IS NULL) AND (ended_at IS NULL) = (is_late_return IS NULL) AND (end_reason IS NULL OR end_reason IN ('RETURNED','ADMIN_RETURN','THEFT_CONVERTED','THEFT_REPORTED','ADMIN_CLOSED'))` | 끝난 대여에만 종료 값이 있음 | 0.3 |
| CHECK | `ck_rental_fee_items` | `num_nonnulls(policy_version, charge_unit_minutes, unit_fee, grace_minutes, theft_hours) IN (0, 5) AND (fee_cap IS NULL OR policy_version IS NOT NULL)` | 요금 항목은 한꺼번에 고정 | D-RNT-93·141 |
| CHECK | `ck_rental_amounts` | `due_at > started_at AND fee_revision >= 0 AND (unit_fee IS NULL OR unit_fee >= 0) AND (charge_unit_minutes IS NULL OR charge_unit_minutes > 0) AND (fee_cap IS NULL OR fee_cap >= 0)` | 시각의 앞뒤와 음수 금지 | R-RNT-10 |
| CHECK | `ck_rental_pending` | `NOT is_fee_pending OR (status = 'ENDED' AND fee_revision = 0)` | 요금 미확정 표시는 끝났고 확정 차수가 없는 대여에만 | D-RNT-141 |
| CHECK | `ck_rental_hold` | `NOT is_theft_hold OR status <> 'ENDED'` | 도난 보류는 진행 중인 대여에만 | D-RNT-22 |
| INDEX | `ix_rental_due` | `(due_at) WHERE status = 'RIDING'` | 1분 주기 연체 전환과 종료 15분 전 알림 | F-RNT-18 |
| INDEX | `ix_rental_overdue` | `(due_at) WHERE status = 'OVERDUE'` | 1분 주기 도난 전환과 30분 전 알림 | F-RNT-18 |
| INDEX | `ix_rental_user` | `(user_id, started_at DESC)` | 지역 상세 조회와 신고 대상 찾기 | F-RNT-06·11 |
| INDEX | `ix_rental_started` | `(started_at DESC)` | 관리자 대여·반납 내역 | F-RNT-12 |
| INDEX | `ix_rental_bike` | `(bike_no, started_at DESC)` | 자전거별 대여 내역과 소속 확인 | F-RNT-12·16 |
| INDEX | `ix_rental_remaining` | `(rental_id) WHERE status <> 'ENDED' OR fee_revision = 0 OR end_reason = 'THEFT_CONVERTED'` | 정리 전 남은 대여 수. 없으면 운영을 마친 지자체의 대여 전체를 읽어 tenant의 응답 제한 3초를 넘길 수 있음 | F-RNT-29 |

연체 전환은 `UPDATE rental SET status = 'OVERDUE' WHERE rental_id = ? AND status = 'RIDING' AND due_at <= now()`, 도난 전환은 `… SET status = 'ENDED', end_reason = 'THEFT_CONVERTED', … WHERE rental_id = ? AND status = 'OVERDUE' AND NOT is_theft_hold`입니다. 1건이 바뀐 pod만 같은 트랜잭션에서 요금 차수, 자전거 이용 상태, 사용 제한, 이벤트와 알림을 넣습니다(D-RNT-140). 도난 전환은 대여 행을 `SELECT … FOR UPDATE`로 잡은 뒤 DB 시각을 읽어 상태, 보류, 기한을 다시 보고, 그 시각을 `ended_at`과 `theft_converted_at`에 같이 저장합니다. 잡기 전의 시각을 쓰면 기다리는 동안 잠근 기록이 전환 뒤의 잠금으로 판정될 수 있습니다. `theft_hours`가 NULL이면 `policy_copy`에서 지금 시행 중인 버전의 값을 씁니다(D-RNT-237).

반납도 같은 방식입니다. 잠금 결과 하나는 `lock_judgement`에 한 번만 들어가고, 반납으로 판정한 pod가 `status <> 'ENDED'` 조건으로 대여를 끝냅니다.

종료 사유, 종료 시각, 반납 대여소는 정정으로 바뀔 수 있습니다. 바뀌기 전 값은 `rental_fee`의 앞 차수와 `rental_end_record`에 남습니다.

초과 요금은 `due_at`에 `theft_hours`를 더한 시각까지만 계산합니다(R-RNT-10, D-RNT-182). `theft_hours`는 요금 항목과 함께 고정되므로 새 컬럼이 필요 없습니다. `ended_at`에는 실제 종료 시각을 그대로 저장합니다.

관리자 반납 보정으로 끝난 대여에 늦게 온 잠금(F-RNT-03 A4)은 `rental` 행을 `SELECT … FOR UPDATE`로 잡은 뒤 `lock_judgement`와 `device_event`로 조건을 확인합니다. 맞으면 `UPDATE rental SET ended_at = :잠근 시각, … WHERE rental_id = ? AND end_reason = 'ADMIN_RETURN' AND ended_at > :잠근 시각`이 1건일 때만 같은 트랜잭션에서 `rental_fee`의 다음 차수와 EV-RNT-02를 넣습니다. `fee_revision`이 0이면 `ended_at`과 `is_late_return`만 바꿉니다.

`ended_at`은 `started_at`보다 이를 수 없습니다. 잠근 시각을 계산할 때 `started_at`을 하한으로 둡니다(R-RNT-06, D-RNT-183). 요금 항목이 없는 대여의 `is_late_return`은 유예시간을 0분으로 보고 정하고, 첫 확정(F-RNT-15) 때 지정한 버전의 유예시간으로 다시 정합니다(D-RNT-133).

잠금 결과를 반영하는 트랜잭션은 반납 판정 결과와 상관없이 `rental` 행을 먼저 잡고, 잡은 뒤에 읽은 상태로 기본 흐름, A3, A4, E4 가운데 하나를 고릅니다. 사건 저장과 이 처리는 한 트랜잭션입니다. 잡기 전에 읽은 상태로 고르면 그사이 신고 처리가 끝난 대여의 잠금이 감액도 이상 건도 없이 묻힙니다. 요금 미확정 대여의 첫 확정(F-RNT-15)도 `rental` 행을 잡은 뒤의 `ended_at`으로 계산합니다. 잡기 전의 값으로 계산하면 A4가 앞당기기 전의 종료 시각으로 요금이 확정됩니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `status` | RIDING | 이용 중 | 0.3 |
| `status` | OVERDUE | 연체 | 0.3 |
| `status` | ENDED | 종료 | 0.3 |
| `end_reason` | RETURNED | 반납 | 0.3 종료 사유 |
| `end_reason` | ADMIN_RETURN | 관리자 반납 보정 | F-RNT-07 |
| `end_reason` | THEFT_CONVERTED | 도난 전환 | F-RNT-18, D-RNT-23 |
| `end_reason` | THEFT_REPORTED | 대여자 도난 신고 | F-RNT-21, D-RNT-24 |
| `end_reason` | ADMIN_CLOSED | 관리자 종료 보정 | F-RNT-07 |

### 3.5 rental_fee

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `rental_id` | varchar(40) | N | 없음 | 대여 번호 | F-RNT-03·07·22 |
| `revision` | integer | N | 없음 | 확정 차수. 1부터, 정정마다 1씩 올림(D-RNT-19) | F-RNT-03·07·22 |
| `amount` | integer | N | 없음 | 확정 요금(원). 그 차수의 전체 금액. 0원도 저장(D-RNT-18) | F-RNT-03·07·22 |
| `end_reason` | varchar(30) | N | 없음 | 그 차수의 종료 사유 | F-RNT-03·07 |
| `ended_at` | timestamptz | N | 없음 | 그 차수의 종료 시각 | F-RNT-03·07 |
| `return_station_id` | varchar(40) | Y | 없음 | 그 차수의 반납 대여소 | F-RNT-03·07 |
| `is_no_charge` | boolean | N | false | 요금 없이 종료 표시. billing이 이용권 사용에서 뺌(D-RNT-91) | F-RNT-07 |
| `correction_cause` | varchar(30) | Y | 없음 | 정정 원인. 차수 2 이상에만 있음 | F-RNT-03·07 |
| `confirmed_at` | timestamptz | N | 없음 | 확정한 시각 | F-RNT-03·07 |
| `billing_result` | varchar(10) | Y | 없음 | billing 처리 결과. 받기 전에는 NULL | F-RNT-22 |
| `reject_reason` | varchar(60) | Y | 없음 | 최종 거절 사유. billing이 준 값 그대로 | F-RNT-22 |
| `result_at` | timestamptz | Y | 없음 | 결과를 받은 시각. 더 큰 차수의 반영 완료로 멈춘 차수는 그 시각 | F-RNT-22 |
| `send_count` | integer | N | 1 | 요금 확정·정정(EV-RNT-02)을 처음 보낸 것과 스케줄이 다시 보낸 횟수. 막힌 이용자의 재시도로 보낸 것은 세지 않음(D-RNT-232) | F-RNT-22 |
| `next_send_at` | timestamptz | Y | 없음 | 다음에 다시 보낼 시각. 결과를 받으면 NULL | F-RNT-22 |
| `delay_alerted_at` | timestamptz | Y | 없음 | 요금 반영 지연을 ROOT 운영 알림에 담아 알린 시각. 지연됐어도 아직 알리지 않았으면 비어 있음. 이상 건을 남긴 시각이 아님(D-RNT-231) | F-RNT-22 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_rental_fee` | `rental_id, revision` | 같은 차수는 한 번만 확정 | D-RNT-19 |
| FK | `fk_fee_rental` | `rental_id → rental(rental_id)` | 대여 | D-RNT-19 |
| CHECK | `ck_fee_amount` | `revision >= 1 AND amount >= 0 AND send_count >= 1` | 차수는 1부터, 금액은 0 이상 | D-RNT-18·19 |
| CHECK | `ck_fee_cause` | `(revision = 1) = (correction_cause IS NULL)` | 정정 원인은 차수 2부터 | S4 |
| CHECK | `ck_fee_reason` | `end_reason IN ('RETURNED','ADMIN_RETURN','THEFT_CONVERTED','THEFT_REPORTED','ADMIN_CLOSED') AND (correction_cause IS NULL OR correction_cause IN ('EVIDENCE_RETURN','REPORT_RETURN','REPORT_NO_CHARGE','REPORT_END'))` | 허용된 코드만 저장 | 0.3 |
| CHECK | `ck_fee_result` | `(billing_result IS NULL OR billing_result IN ('APPLIED','REJECTED','SUPERSEDED')) AND (billing_result IS NULL) = (result_at IS NULL) AND (billing_result IS NULL OR next_send_at IS NULL) AND ((billing_result IS NOT NULL AND billing_result = 'REJECTED') = (reject_reason IS NOT NULL))` | 결과를 받으면 재전송이 멈추고, 거절에만 사유가 있음 | D-RNT-74 |
| INDEX | `ix_fee_resend` | `(next_send_at) WHERE billing_result IS NULL` | 1분 주기로 다시 보낼 차수 찾기(한 번에 500건(안)) | D-RNT-113 |
| INDEX | `ix_fee_unsettled` | `(rental_id) WHERE billing_result IS NULL` | 정리 전 남은 대여 수와 반영 지연 확인 | F-RNT-29, D-RNT-57 |
| INDEX | `ix_fee_delay_alerted` | `(delay_alerted_at) WHERE delay_alerted_at IS NOT NULL` | 마지막으로 알린 시각과 그때 반영 전이던 대여 수 찾기(1분 주기) | D-RNT-231 |

요금 처리 결과(EV-BIL-01)는 `UPDATE rental_fee SET billing_result = ?, … WHERE rental_id = ? AND revision = ? AND billing_result IS NULL`로 반영합니다. 반영 완료면 같은 트랜잭션에서 `revision < ?`이고 결과가 없는 차수를 `SUPERSEDED`로 닫습니다. 최종 거절은 그 차수만 닫습니다. '요금 정정 최종 거절' 이상 건은 이 갱신의 결과와 관계없이 `dedupe_key = '{대여 번호}:{차수}'`로 `INSERT … ON CONFLICT DO NOTHING`을 합니다. 더 큰 차수가 먼저 반영돼 이미 `SUPERSEDED`인 차수의 거절도 기록되고, 대여·차수당 한 번입니다. 그 대여에 없는 차수면 아무 차수도 바꾸지 않고 '모르는 대여 번호' 이상 건만 넣습니다(D-RNT-233).

다시 보내기(F-RNT-22 E3)는 읽은 `next_send_at`을 조건에 넣은 갱신이 1행일 때만 EV-RNT-02를 넣습니다. 이 갱신은 `send_count`를 1 올리고 `next_send_at`을 다음 시각으로 옮깁니다. 막힌 이용자의 재시도는 `rental.fee_resent_at`만 바꾸고 두 컬럼은 건드리지 않습니다(D-RNT-232).

반영 지연 확인은 두 pod가 함께 알리지 않게 advisory 잠금을 잡습니다. 마지막으로 알린 시각은 가장 늦은 `delay_alerted_at`입니다. 그 뒤 1시간(안)이 지나지 않았으면 아무것도 바꾸지 않습니다. 지났으면 아직 알리지 않은 반영 전 지연의 `delay_alerted_at`을 채우고, 채운 차수가 있을 때 같은 트랜잭션에서 EV-COM-01을 넣습니다. 반영 전 대여가 1,000건(안)을 넘으면 마지막으로 알릴 때도 넘었는지 봅니다. 그 시각까지 알린 차수 가운데 그때 반영 전이던(`billing_result IS NULL`이거나 `result_at`이 그 시각 이후) 대여가 1,000건(안) 이하였으면 1시간(안)을 기다리지 않습니다(D-RNT-231). '요금 반영 지연' 이상 건은 반영 전인 차수의 행을 잠그고 넣어, 그사이 결과를 받은 대여에는 남지 않습니다. 그 대여에 열린 '요금 반영 지연'이 있으면 더 넣지 않습니다.

종료 사유와 정정 원인은 요금 확정·정정(EV-RNT-02)에 이 코드 그대로 담습니다. billing은 앞 차수의 `end_reason`이 `THEFT_CONVERTED`, `THEFT_REPORTED`, `ADMIN_RETURN`일 때만 정정을 받습니다(Billing F-BIL-12). 정정 원인 코드는 제안값입니다.

`rental.user_id`가 NULL인 대여(탈퇴 확정)는 EV-RNT-02의 `userId`를 null로 보냅니다. 첫 확정과 다시 보내기도 같습니다(D-RNT-184).

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `billing_result` | APPLIED | 반영 완료 | D-RNT-74 |
| `billing_result` | REJECTED | 최종 거절. 그 차수만 재전송을 멈추고 이상 건을 남김 | D-RNT-74 |
| `billing_result` | SUPERSEDED | 더 큰 차수의 반영 완료로 재전송을 멈춤 | D-RNT-74 |
| `correction_cause` | EVIDENCE_RETURN | 늦게 온 단말 잠금 기록으로 종료 시각을 앞당김(안). 도난 전환 전에 잠근 증거면 `end_reason`이 `RETURNED`로 바뀌고, 관리자 반납 보정 뒤 늦게 온 잠금이면 `ADMIN_RETURN` 그대로 | F-RNT-03 A3-1·A4, D-RNT-84·181 |
| `correction_cause` | REPORT_RETURN | 신고 처리의 반납 보정(안) | F-RNT-07 |
| `correction_cause` | REPORT_NO_CHARGE | 신고 처리의 요금 없이 종료(안) | F-RNT-07 A2 |
| `correction_cause` | REPORT_END | 신고 처리의 종료 후 점검, 늦게 도착한 대여자 도난 신고(안) | F-RNT-07 A3, F-RNT-21 E4 |
| `end_reason` | RETURNED | 반납 | 0.3 종료 사유 |
| `end_reason` | ADMIN_RETURN | 관리자 반납 보정 | F-RNT-07 |
| `end_reason` | THEFT_CONVERTED | 도난 전환 | F-RNT-18, D-RNT-23 |
| `end_reason` | THEFT_REPORTED | 대여자 도난 신고 | F-RNT-21, D-RNT-24 |
| `end_reason` | ADMIN_CLOSED | 관리자 종료 보정 | F-RNT-07 |

### 3.6 rental_end_record

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `rental_id` | varchar(40) | N | 없음 | 대여 번호 | F-RNT-03·32 |
| `started_on` | date | N | 없음 | 대여 시작 날짜(KST). 건수 대조와 다시 집계의 기준 | F-RNT-32 |
| `first_recorded_on` | date | N | 없음 | 대여 종료(EV-RNT-03)를 처음 기록한 날짜(KST). 적립 대조의 기준 | F-RNT-32 |
| `first_ended_at` | timestamptz | N | 없음 | 처음 종료 때의 종료 시각 | F-RNT-32 |
| `first_end_reason` | varchar(30) | N | 없음 | 처음 종료 때의 종료 사유 | F-RNT-32 |
| `first_return_station_id` | varchar(40) | Y | 없음 | 처음 종료 때의 반납 대여소 | F-RNT-32 |
| `is_first_late_return` | boolean | N | 없음 | 처음 종료 때의 늦은 반납 표시 | F-RNT-32 |
| `is_first_no_charge` | boolean | N | 없음 | 처음부터 요금 없이 종료였는지. 건수 대조에서 뺌 | F-RNT-32 |
| `resent_on` | date | Y | 없음 | '정정' 표시로 대여 종료를 다시 보낸 기록일(KST). 도난 전환이 반납으로 바뀔 때만(D-RNT-102) | F-RNT-03·32 |
| `unused_fixed_on` | date | Y | 없음 | 이미 끝난 대여를 요금 없이 종료로 바꾼 날짜(KST). 대여마다 한 번 | F-RNT-07·32 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_rental_end_record` | `rental_id` | 대여마다 한 건. 정정돼도 처음 값은 바꾸지 않음 | D-RNT-102 |
| FK | `fk_endrec_rental` | `rental_id → rental(rental_id)` | 대여 | D-RNT-117 |
| CHECK | `ck_endrec_reason` | `first_end_reason IN ('RETURNED','ADMIN_RETURN','THEFT_CONVERTED','THEFT_REPORTED','ADMIN_CLOSED')` | 허용된 종료 사유 | 0.3 |
| CHECK | `ck_endrec_unused` | `unused_fixed_on IS NULL OR NOT is_first_no_charge` | 처음부터 요금 없이 종료한 건은 미이용 정정에 넣지 않음 | F-RNT-32 |
| INDEX | `ix_endrec_started` | `(started_on, rental_id)` | 날짜별 건수와 다시 집계 목록을 이어 받기 | F-RNT-32 |
| INDEX | `ix_endrec_recorded` | `(first_recorded_on, rental_id)` | 적립 대조 목록을 이어 받기 | F-RNT-32 |
| INDEX | `ix_endrec_resent` | `(resent_on, rental_id) WHERE resent_on IS NOT NULL` | 정정 재전송 대조 | F-RNT-32 |
| INDEX | `ix_endrec_unused` | `(unused_fixed_on, rental_id) WHERE unused_fixed_on IS NOT NULL` | 미이용 정정 대조 | F-RNT-32 |

정정 재전송은 `UPDATE rental_end_record SET resent_on = :오늘 WHERE rental_id = ? AND resent_on IS NULL`, 미이용 정정은 `unused_fixed_on IS NULL` 조건으로 한 번만 기록합니다. 전송 재시도는 날짜를 바꾸지 않아 두 번 세지 않습니다. `rental.user_id`가 NULL인 대여(탈퇴 확정)는 정정으로 다시 보내지 않으므로 `resent_on`도 채우지 않습니다(D-RNT-184).

날짜별 대여 목록(API-RNT-41)은 이 표에서 날짜로 찾아 `rental`과 이어 읽습니다. `rental.user_id`가 NULL인 대여(탈퇴 확정)도 빼지 않고 이용자만 비워 주므로 목록의 수가 전체 건수와 같습니다(D-RNT-222).

### 3.7 notice_sent

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `cause_id` | varchar(100) | N | 없음 | 알림 원인 번호. '대여 번호:알림 종류:차수'. 반납 불가와 잠금 미완료의 차수는 그 잠금의 '사건 순번-단말 공개키 앞 4바이트의 16진수'(D-RNT-227). 지자체 통신 장애는 '지자체 번호:장애 시작 시각' | F-RNT-03·18·19·20·28 |
| `notice_type` | varchar(30) | N | 없음 | 알림 종류 | F-RNT-03·18·19·20·28 |
| `rental_id` | varchar(40) | Y | 없음 | 대여 번호 또는 대여 요청 번호 | F-RNT-03·18·19·28 |
| `valid_until` | timestamptz | N | 없음 | 유효 시각. 알림 요청(EV-RNT-07)에 담음 | F-RNT-03·18 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_notice_sent` | `cause_id` | 같은 원인의 알림은 한 번 | R-RNT-12, D-RNT-140 |
| CHECK | `ck_notice_type` | `notice_type IN ('RETURN_DONE','RETURN_DENIED','LOCK_INCOMPLETE','DUE_SOON','OVERDUE_STARTED','THEFT_SOON','THEFT_CONVERTED','ADMIN_CHECKING','LATE_CONFIRMED','TENANT_STOPPED','COMM_OUTAGE')` | 허용된 알림 종류 | R-RNT-12 |
| INDEX | `ix_notice_rental` | `(rental_id)` | 대여의 알림 이력 | F-RNT-12 |

알림은 `INSERT … ON CONFLICT DO NOTHING`이 1건일 때만 아웃박스에 알림 요청(EV-RNT-07)을 넣습니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `notice_type` | RETURN_DONE | 반납 완료 | R-RNT-12 |
| `notice_type` | RETURN_DENIED | 반납 불가 | R-RNT-12 |
| `notice_type` | LOCK_INCOMPLETE | 잠금 미완료 | R-RNT-12 |
| `notice_type` | DUE_SOON | 종료 15분 전 | R-RNT-12 |
| `notice_type` | OVERDUE_STARTED | 연체 시작 | R-RNT-12 |
| `notice_type` | THEFT_SOON | 도난 전환 30분 전 | R-RNT-12 |
| `notice_type` | THEFT_CONVERTED | 도난 전환 | R-RNT-12 |
| `notice_type` | ADMIN_CHECKING | 관리자 확인 중 | D-RNT-79 |
| `notice_type` | LATE_CONFIRMED | 뒤늦은 대여 확정 | D-RNT-139·150 |
| `notice_type` | TENANT_STOPPED | 지자체 운영 중지·종료. 차수 자리에 현재 적용 번호를 씀 | D-RNT-56 |
| `notice_type` | COMM_OUTAGE | 지자체 통신 장애(관리자에게) | F-RNT-20 |

### 3.8 temp_unlock_request

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `unlock_request_id` | varchar(40) | N | 없음 | 임시잠금 해제 요청 번호. '지자체 번호-UUIDv7' | F-RNT-04 |
| `rental_id` | varchar(40) | N | 없음 | 대여 번호 | F-RNT-04 |
| `reason` | varchar(16) | N | 없음 | 예비 경로를 쓰는 사유 | F-RNT-04 |
| `status` | varchar(16) | N | 'ISSUED' | 상태 | F-RNT-04 |
| `issued_at` | timestamptz | N | 없음 | 시도권 발급 시각. 60초 유효. 늦게 도착한 서명 불일치 보고를 가릴 때도 씀(D-RNT-253) | F-RNT-04·17 |
| `attempt_deadline_at` | timestamptz | Y | 없음 | 시도 마감. 해제 요청 번호 발급 + 60초(D-RNT-25). 허가값을 다시 받아도 바꾸지 않음 | F-RNT-04 |
| `decided_at` | timestamptz | Y | 없음 | 해제됨·실패·무효가 된 시각 | F-RNT-04 |
| `session_key_enc` | bytea | Y | 없음 | 암호화한 새 세션 키. 해제 대기를 벗어나면 지움 | F-RNT-04 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_temp_unlock_request` | `unlock_request_id` | 요청 하나 | F-RNT-04 |
| FK | `fk_unlock_rental` | `rental_id → rental(rental_id)` | 대여 | F-RNT-04 |
| UNIQUE | `uq_unlock_open` | `(rental_id) WHERE status IN ('ISSUED','PENDING_UNLOCK')` | 대여마다 진행 중인 예비 경로 요청 하나 | F-RNT-04 |
| CHECK | `ck_unlock_status` | `status IN ('ISSUED','PENDING_UNLOCK','UNLOCKED','FAILED','VOID') AND reason IN ('NO_SESSION','KEY_LOST')` | 허용된 값만 저장 | 0.3, D-RNT-26 |
| CHECK | `ck_unlock_decided` | `(status IN ('ISSUED','PENDING_UNLOCK')) = (decided_at IS NULL) AND (status = 'PENDING_UNLOCK' OR session_key_enc IS NULL)` | 끝난 요청에 시각이 있고 세션 키는 해제 대기에만 | D-RNT-40 |
| INDEX | `ix_unlock_deadline` | `(attempt_deadline_at) WHERE status = 'PENDING_UNLOCK'` | 마감이 지난 해제 대기 찾기 | D-RNT-25 |

세션 키로 푸는 기본 경로는 요청을 만들지 않습니다. 단말이 서명한 해제 사건(`device_event`)으로 이용 상태만 바꿉니다(D-RNT-27).

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `status` | ISSUED | 시도권만 발급 | F-RNT-04 |
| `status` | PENDING_UNLOCK | 해제 대기 | 0.3 |
| `status` | UNLOCKED | 해제됨 | 0.3 |
| `status` | FAILED | 실패 | 0.3 |
| `status` | VOID | 무효. 60초 안에 승인하지 않았거나 새 요청이 덮어씀 | F-RNT-04 |
| `reason` | NO_SESSION | 단말에 세션이 없음 | D-RNT-26 |
| `reason` | KEY_LOST | 앱이 세션 키를 잃음 | D-RNT-26 |

### 3.9 lock_judgement

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `judgement_id` | bigint | N | 자동 증가 | 판정 번호 | F-RNT-03 |
| `device_key` | bytea | N | 없음 | 잠금 결과를 서명한 단말 공개키 | F-RNT-03·16 |
| `event_seq` | bigint | N | 없음 | 그 단말의 사건 순번 | F-RNT-03·16 |
| `bike_no` | varchar(10) | N | 없음 | 자전거 식별번호 | F-RNT-03·09 |
| `rental_id` | varchar(40) | Y | 없음 | 잠금 결과에 담긴 대여 번호. 대여 없이 잠긴 미회수 자전거는 NULL | F-RNT-03·09 |
| `result` | varchar(16) | N | 없음 | 판정 결과 | F-RNT-03·09 |
| `deny_reason` | varchar(30) | Y | 없음 | 반납 불가 사유 | F-RNT-03 |
| `beacon_id` | varchar(40) | Y | 없음 | 고른 자기 지자체 비콘(D-RNT-07) | F-RNT-03 |
| `station_id` | varchar(40) | Y | 없음 | 그 비콘이 설치된 대여소 | F-RNT-03 |
| `gps_usable_count` | integer | N | 0 | 수평 오차 50m(안) 이하인 위치 수 | F-RNT-03 |
| `center_latitude` | numeric(10,7) | Y | 없음 | 쓸 수 있는 위치의 가운데 값(위도). 3개 미만이면 NULL | F-RNT-03 |
| `center_longitude` | numeric(10,7) | Y | 없음 | 가운데 값(경도) | F-RNT-03 |
| `distance_m` | integer | Y | 없음 | 가운데 위치와 대여소 좌표 사이 거리(m) | F-RNT-03 |
| `other_tenant_id` | varchar(3) | Y | 없음 | 함께 인식한 다른 지자체 비콘의 지자체 번호. 안내에만 씀(D-RNT-65) | F-RNT-03·09 |
| `other_beacon_id` | varchar(40) | Y | 없음 | 그 비콘 식별번호 | F-RNT-03·09 |
| `locked_at` | timestamptz | N | 없음 | 잠근 시각. 단말 경과 시간과 기준점으로 계산 | F-RNT-03 |
| `judged_at` | timestamptz | N | 없음 | 판정한 시각 | F-RNT-03 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_lock_judgement` | `judgement_id` | 판정 하나 | D-RNT-09 |
| UNIQUE | `uq_judge_event` | `(device_key, event_seq)` | 잠금 한 건에 한 번만 판정하고 뒤집지 않음. LTE와 앱 경유가 함께 와도 한 건 | D-RNT-09, NF-RNT-02 |
| CHECK | `ck_judge_result` | `result IN ('RETURNED','TEMP_LOCKED','FOUND','RECORDED') AND (result = 'TEMP_LOCKED') = (deny_reason IS NOT NULL)` | 반납 불가에만 사유가 있음 | F-RNT-03 |
| CHECK | `ck_judge_deny` | `deny_reason IS NULL OR deny_reason IN ('NO_BEACON','BEACON_UNKNOWN','STATION_CLOSED','GPS_TOO_FAR','OTHER_TENANT')` | 허용된 사유 | F-RNT-03 |
| CHECK | `ck_judge_gps` | `gps_usable_count >= 0 AND (center_latitude IS NULL) = (center_longitude IS NULL) AND (distance_m IS NULL OR (center_latitude IS NOT NULL AND station_id IS NOT NULL AND distance_m >= 0))` | 거리는 가운데 위치와 대여소가 있을 때만 | D-RNT-09·51 |
| CHECK | `ck_judge_returned` | `result <> 'RETURNED' OR (station_id IS NOT NULL AND rental_id IS NOT NULL)` | 반납에는 대여와 대여소가 있음 | F-RNT-03 |
| INDEX | `ix_judge_rental` | `(rental_id, locked_at)` | 대여의 반납 판정 근거와 신고 처리 화면 | F-RNT-07·12 |
| INDEX | `ix_judge_beacon` | `(judged_at) WHERE deny_reason IN ('NO_BEACON','BEACON_UNKNOWN')` | 비콘 이상 의심(최근 2시간)과 단말 비콘 인식 이상(하루)을 셀 잠금 찾기. 이 잠금에는 `station_id`가 없어 가운데 위치로 대여소를 정함 | D-RNT-16·61·249 |

사건 기록은 90일(예외는 6장) 뒤 지우지만 판정은 대여와 함께 남기므로 `device_event`에 FK를 걸지 않습니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `result` | RETURNED | 반납. 도난 전환으로 끝난 대여의 잠금이 반납 판정을 통과한 것 포함(전환 앞뒤 모두) | F-RNT-03 5단계·A3 |
| `result` | TEMP_LOCKED | 반납 불가(임시잠금) | F-RNT-03 |
| `result` | FOUND | 자동 발견·신호 복구로 대기 | F-RNT-09 A1·A2 |
| `result` | RECORDED | 상태를 바꾸지 않고 기록만(끝난 대여의 잠금, 늦게 온 앞 잠금 등). 도난 전환으로 끝난 대여의 반납 불가 잠금도 이 값이고 `deny_reason`은 비움. 레버가 덜 잠긴 잠금은 판정하지 않아 행을 만들지 않음. 관리자 반납 보정 뒤 늦게 온 잠금으로 종료 시각을 앞당겨도 이 값 | D-RNT-64·181 |
| `deny_reason` | NO_BEACON | 비콘을 인식하지 못함 | D-RNT-53 |
| `deny_reason` | BEACON_UNKNOWN | 비콘 확인 불가(사본에 없는 비콘) | D-RNT-66 |
| `deny_reason` | STATION_CLOSED | 운영하지 않는 대여소 | D-RNT-15 |
| `deny_reason` | GPS_TOO_FAR | GPS 거리 100m(안) 초과 | D-RNT-09 |
| `deny_reason` | OTHER_TENANT | 다른 지자체 대여소 | D-RNT-65 |

### 3.10 bike_copy

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `bike_no` | varchar(10) | N | 없음 | 자전거 식별번호 '지자체 번호-6자리' | F-RNT-01·16·24·26 |
| `bike_version` | bigint | N | 없음 | 자전거 버전. 더 큰 값만 반영(D-RNT-103) | F-RNT-24·26 |
| `operation_status` | varchar(16) | N | 없음 | bike의 운영 상태 | F-RNT-01·24·26 |
| `current_public_key` | bytea | Y | 없음 | 현재 단말 공개키(32바이트). 없으면 거치 거절·재고 제외(D-RNT-136) | F-RNT-01·16·24 |
| `previous_public_key` | bytea | Y | 없음 | 일반 교체의 이전 공개키 | F-RNT-16 |
| `previous_key_expires_at` | timestamptz | Y | 없음 | bike가 준 이전 키 만료 시각. 지나면 사본에 있어도 거절(D-RNT-146) | F-RNT-16 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_bike_copy` | `bike_no` | 자전거당 한 행 | D-RNT-60 |
| CHECK | `ck_bcopy_no` | `bike_no ~ '^[0-9]{3}-[0-9]{6}$'` | 식별번호 형식 | D-RNT-60 |
| CHECK | `ck_bcopy_status` | `operation_status IN ('ACTIVE','INSPECTION','DEVICE_CHECK') AND bike_version > 0` | 허용된 운영 상태와 양수 버전 | Bike 0.3 |
| CHECK | `ck_bcopy_keys` | `(current_public_key IS NULL OR octet_length(current_public_key) = 32) AND (previous_public_key IS NULL OR octet_length(previous_public_key) = 32) AND (previous_public_key IS NULL) = (previous_key_expires_at IS NULL)` | 키는 32바이트이고 이전 키에는 만료 시각이 있음 | D-RNT-146 |

`INSERT … ON CONFLICT (bike_no) DO UPDATE … WHERE bike_copy.bike_version < EXCLUDED.bike_version`으로 받습니다. 키 세 컬럼은 받은 값으로 통째로 바꾸므로 교체 없이 차단된 단말은 현재 키가 NULL이 됩니다(D-RNT-105).

단말 메시지로 `bike_last_seen`을 바꾸기 직전에 `WHERE bike_no = ? AND current_public_key = :단말 키 FOR NO KEY UPDATE`로 이 행을 잠그고, 행이 없으면 바꾸지 않습니다. 잠그지 않으면 현재 키로 판정한 뒤에 단말이 교체돼 앞 단말의 보고가 새 단말의 값을 덮을 수 있습니다(D-RNT-186).

bike의 사유별 반영 순번은 사본에 두지 않고, 받은 이벤트로 `usage_restriction`의 반영 표시만 바꿉니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `operation_status` | ACTIVE | 운영 | Bike 0.3 |
| `operation_status` | INSPECTION | 점검 | Bike 0.3 |
| `operation_status` | DEVICE_CHECK | 단말 확인 필요(LTE 이상만 걸린 상태) | Bike 0.3 |

### 3.11 bike_usage

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `bike_no` | varchar(10) | N | 없음 | 자전거 식별번호 | F-RNT-01·03·09·13·24·31 |
| `usage_status` | varchar(16) | N | 'UNPLACED' | 이용 상태 | F-RNT-01·03·04·09·13·18·20·24 |
| `unrecovered_reason` | varchar(16) | Y | 없음 | 미회수의 회수 사유 | F-RNT-09·14·18·20·21 |
| `current_station_id` | varchar(40) | Y | 없음 | 현재 대여소. 대여 중과 임시잠금이면 비움. 임시잠금을 판정한 대여소는 `lock_judgement.station_id`에 둠 | F-RNT-03·24·30·31 |
| `rent_request_id` | varchar(40) | Y | 없음 | 자전거를 선점한 대여 요청 번호 | F-RNT-01·08 |
| `rental_id` | varchar(40) | Y | 없음 | 진행 중인 대여 번호 | F-RNT-01·03·16 |
| `lost_cause` | varchar(16) | Y | 없음 | 분실 원인 | F-RNT-09·14·20·25 |
| `pre_lost_station_id` | varchar(40) | Y | 없음 | 분실 전 대여소. 대기 자전거가 미회수가 될 때 넣음. 신호 복구와 한 번의 회수에는 자동 분실(`AUTO`)일 때만 씀(D-RNT-96·99) | F-RNT-09·14·20·24·25·31 |
| `is_signal_lost` | boolean | N | false | 신호 끊김 표시. 1분마다 계산해 달라진 것만 바꿈. 자동 분실은 이용 상태와 함께 켜고, 현장 작업과 발견은 끔(D-RNT-243) | F-RNT-13·20·31 |
| `lte_fault_at` | timestamptz | Y | 없음 | LTE 이상을 지정한 시각 | F-RNT-20 |
| `is_long_unrecovered` | boolean | N | false | 장기 미회수 표시(D-RNT-99) | F-RNT-09·14·24·31 |
| `recovery_failed_at` | timestamptz | Y | 없음 | 회수 실패 신고 시각 | F-RNT-14·24 |
| `long_change_seq` | bigint | N | 0 | 장기 미회수 변경 차수. EV-RNT-04의 중복 기준 | F-RNT-09·24 |
| `long_resend_at` | timestamptz | Y | 없음 | 장기 미회수 Y를 다음에 다시 보낼 시각. N이 되면 NULL | F-RNT-09·24 |
| `state_changed_at` | timestamptz | N | 없음 | 이용 상태나 현재 대여소를 마지막으로 바꿔 저장한 시각. 늦은 미발견·회수 실패를 가리고(D-RNT-122), 실패한 대여의 늦은 열림을 확정할지 정하는 기준(D-RNT-152) | F-RNT-16·24·25 |
| `state_device_key` | bytea | Y | 없음 | 이용 상태 반영 순번의 단말 | F-RNT-16 |
| `state_event_seq` | bigint | Y | 없음 | 이용 상태를 대여 중 ↔ 임시잠금으로 마지막으로 바꾼 사건 순번. 뒤 사건인데 상태가 이미 같으면 순번만 올림. 늦게 온 앞 사건은 상태를 되돌리지 않음(D-RNT-28) | F-RNT-16 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_bike_usage` | `bike_no` | 자전거당 한 행 | D-RNT-41 |
| FK | `fk_usage_bike` | `bike_no → bike_copy(bike_no)` | 자전거 사본. 사본을 받을 때 미배치로 만듦 | D-RNT-41 |
| CHECK | `ck_usage_status` | `usage_status IN ('UNPLACED','IDLE','RENT_PENDING','RIDING','TEMP_LOCKED','IN_TRANSIT','IN_REPAIR','UNRECOVERED')` | 허용된 이용 상태 | 0.3 |
| CHECK | `ck_usage_unrecovered` | `(usage_status = 'UNRECOVERED') = (unrecovered_reason IS NOT NULL) AND (unrecovered_reason IS NULL OR unrecovered_reason IN ('THEFT','LOST','UNLOCK_FAIL')) AND (NOT is_long_unrecovered OR usage_status = 'UNRECOVERED')` | 회수 사유와 장기 미회수는 미회수에만 | D-RNT-99 |
| CHECK | `ck_usage_refs` | `(usage_status = 'RENT_PENDING') = (rent_request_id IS NOT NULL) AND (usage_status IN ('RIDING','TEMP_LOCKED')) = (rental_id IS NOT NULL) AND (usage_status <> 'IDLE' OR current_station_id IS NOT NULL)` | 선점에는 대여 요청이, 대여 중·임시잠금에는 대여가, 대기에는 대여소가 있음 | 부록 B.1 |
| CHECK | `ck_usage_lost` | `(lost_cause IS NULL OR (lost_cause IN ('AUTO','NOT_FOUND','RECOVERY_FAIL') AND unrecovered_reason IS NOT NULL AND unrecovered_reason = 'LOST')) AND long_change_seq >= 0 AND (state_device_key IS NULL) = (state_event_seq IS NULL)` | 분실 원인은 분실에만 | D-RNT-95 |
| INDEX | `ix_usage_station` | `(current_station_id) WHERE usage_status = 'IDLE'` | 대여소별 재고 세기와 현장 현황 | F-RNT-30·31 |
| INDEX | `ix_usage_status` | `(usage_status, bike_no)` | 자전거 목록과 도난·분실 목록 | F-RNT-13·14 |
| INDEX | `ix_usage_long_resend` | `(long_resend_at) WHERE long_resend_at IS NOT NULL` | 장기 미회수 다시 보내기 | EV-RNT-04 |

모든 변경은 이용 상태를 조건에 넣은 갱신입니다. 선점은 `UPDATE bike_usage SET usage_status = 'RENT_PENDING', rent_request_id = ? WHERE bike_no = ? AND usage_status = 'IDLE'`이고, 현장 작업·미발견·발견·도난 전환·반납도 같습니다. 0건이면 현재 상태를 돌려주고 끝냅니다(D-RNT-33, 부록 B.1).

실패한 대여의 늦은 열림은 `UPDATE bike_usage SET usage_status = 'RIDING', … WHERE bike_no = ? AND usage_status = 'IDLE' AND state_changed_at = :실패 시각`이 1건일 때만 확정합니다. 실패 시각은 `rent_request.decided_at`을 확정 시각으로 바꾸기 전에 읽은 값입니다. 0건이면 트랜잭션을 되돌린 뒤 대여 요청을 다시 읽습니다. 되돌리지 않고 읽으면 자기가 방금 쓴 확정이 보입니다. 다른 처리가 이미 확정했으면 그 결과를 쓰고, 여전히 실패면 이상 건(`OPEN_AFTER_FAIL`)과 자리 해제만 남깁니다. 이 대여 요청의 `OPEN_AFTER_FAIL` 이상 건이 이미 있으면 중앙 자리를 다시 잡지 않고 확정하지 않습니다(3.22 `dedupe_key`). 앞뒤가 아니라 같은지로 비교해, DB 시계가 뒤로 가도 그사이의 변경을 놓치지 않습니다(D-RNT-152).

중앙 자리를 다시 잡아 확정할 때는 트랜잭션을 둘로 나눕니다(D-RNT-191·211).

1. 대여 요청 행을 `SELECT … FOR UPDATE`로 잡고 상태, 이상 건, 자전거 조건을 봅니다. 맞으면 `rent_request.slot_seq`를 1 올리고 커밋합니다. 올린 값과 이때의 상태를 3에서 씁니다.
2. 트랜잭션 밖에서 올린 값을 `slotSeq`에 담아 API-RNT-49를 부릅니다. 응답이 없어도 3으로 갑니다.
3. 같은 행을 다시 잡고 아래 표를 위에서부터 보아 처음 맞는 줄대로 합니다.

| 3에서 읽은 대여 요청 | 중앙의 답 | 처리 |
|---|---|---|
| 이미 `CONFIRMED` | 무엇이든 | 그 결과를 씁니다. 관리자의 대여 확정이면 F-RNT-08 E1입니다. 자리 해제를 넣지 않습니다. 확정한 쪽의 차수가 더 뒤라 자리는 그 대여의 것입니다 |
| 관리자의 대여 확정인데 `FAILED` | 무엇이든 | F-RNT-08 E1로 답합니다. 실패를 확정한 쪽이 더 뒤 차수로 해제를 넣었으므로 더 넣지 않습니다 |
| `OPEN_AFTER_FAIL` 이상 건이 있음 | 무엇이든 | 확정하지 않습니다. 관리자의 대여 확정이면 F-RNT-08 E3입니다. 이상 건을 남긴 쪽이 더 뒤 차수로 해제를 넣었으므로 더 넣지 않습니다 |
| 상태나 `slot_seq`가 1에서 저장한 것과 다름 | 무엇이든 | 이번 답을 버리고 1부터 한 번 다시 봅니다. 두 번째에도 다르면 확정을 미룹니다. 나중에 바꾼 쪽이 더 뒤 차수로 자리를 잡거나 해제하므로 자리 해제를 넣지 않습니다.(F-RNT-16 E10, F-RNT-08 E5) |
| 1과 같음 | `TAKEN` | 확정합니다. 실패한 요청이면 위의 자전거 갱신도 1건이어야 합니다 |
| 1과 같음 | `SLOT_OCCUPIED`, `WITHDRAW_LOCKED` | 열림 증거면 이상 건과 자리 해제를 넣습니다(F-RNT-16 E5·E9). 관리자의 대여 확정이면 자리 해제만 넣고 거절합니다(F-RNT-08 E2) |
| 1과 같음 | 응답 없음, `ALREADY_RELEASED` | 자리 해제를 넣고 확정을 미룹니다(F-RNT-16 E6, F-RNT-08 E4) |

확정을 미룰 때는 그 사건을 `device_event`에 넣지 않습니다. 앱이 전달한 증거면 `DEFERRED`로 답합니다(D-RNT-194). 열림 기록이 다시 오면 1부터 봅니다.

대여가 확정되지 않은 요청의 자리 해제(EV-RNT-11)는 모두 대여 요청 행을 잡은 트랜잭션에서 `slot_seq`를 1 올리고 그 값을 담아 넣습니다. 실패 확정, 신고(F-RNT-05), 위 표의 해제, 유실 복구가 해당합니다. 확정된 뒤에는 `slot_seq`를 올리지 않습니다. 대여 종료의 해제와 그것을 다시 보낸 것이 같은 값이어야 중앙이 요금을 한 번만 등록하고, 확정한 자리가 어느 차수인지 달라지지 않습니다(D-RNT-211).

실패한 요청이나 신고로 자리를 비운 해제 대기 요청을 확정하지 않고 이상 건만 남기기로 하면, 자리를 다시 잡으려 한 적이 없어도 같은 행을 잡은 트랜잭션에서 이상 건과 자리 해제(EV-RNT-11)를 넣습니다. 해제 대기 요청의 해제 사유는 `REPORT_RELEASED`입니다. 탈퇴 확정으로 `user_id`가 NULL이면 이상 건만 넣고 자리 해제는 넣지 않습니다(D-RNT-199). 자리 해제 복구(F-RNT-01 E1, API-RNT-46)도 행을 먼저 잡고 상태를 봅니다. 끝난 대여면 `slot_seq`를 그대로, 실패했거나 신고로 자리를 비운 해제 대기 요청이면 1 올려 넣고, 이상 건은 넣지 않습니다. 진행 중인 대여와 신고하지 않은 해제 대기 요청이면 넣지 않습니다. 모두 대여 요청 행을 먼저 잡으므로 확정과 해제가 겹쳐도 한쪽만 됩니다.

`slot_seq`는 줄이지 않습니다. 확정된 대여의 값이 0보다 크면 자리를 다시 잡아 확정한 것입니다. 이런 대여의 반납이면 반납 완료 알림(EV-RNT-07 `RETURN_DONE`)의 `lockReceivedAt`을 null로 보냅니다(D-RNT-139).

대여 중 ↔ 임시잠금을 바꾸는 사건은 `state_device_key`가 같으면 `state_event_seq`보다 뒤일 때만 반영합니다. `state_device_key`가 그 자전거에 지금 달린 단말(`bike_copy.current_public_key`)인데 다른 단말의 사건이 오면 교체된 단말의 앞 사건이므로 반영하지 않고 `STALE`로 남깁니다(부록 B.1).

회수 실패 신고를 반영하면 `long_resend_at`에 10분 뒤를 넣습니다. 다시 보내는 작업은 `UPDATE bike_usage SET long_resend_at = :다음 시각 WHERE bike_no = ? AND long_resend_at = :읽은 시각 AND is_long_unrecovered`가 1건일 때만 EV-RNT-04를 보냅니다. 다음 시각은 그 자전거의 마지막 회수 실패 신고를 반영한 시각(`external_request.processed_at`)에서 1시간, 1일, 2일, 3일(안) 뒤 가운데 아직 지나지 않은 첫 시각이고, 없으면 NULL입니다.

이용 상태가 바뀌는 갱신은 같은 트랜잭션에서 `bike_usage_history` 한 건을 넣고, 대기 자전거 수가 바뀌면 `station_stock`의 그 대여소 행을 잠가 수량과 차수를 바꿉니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `usage_status` | UNPLACED | 미배치 | 0.3 |
| `usage_status` | IDLE | 대기 | 0.3 |
| `usage_status` | RENT_PENDING | 대여 처리 중 | 0.3 |
| `usage_status` | RIDING | 대여 중 | 0.3 |
| `usage_status` | TEMP_LOCKED | 임시잠금 | 0.3 |
| `usage_status` | IN_TRANSIT | 운송 중 | 0.3 |
| `usage_status` | IN_REPAIR | 정비 중 | 0.3 |
| `usage_status` | UNRECOVERED | 미회수 | 0.3 |
| `unrecovered_reason` | THEFT | 도난 | 0.3 |
| `unrecovered_reason` | LOST | 분실 | 0.3 |
| `unrecovered_reason` | UNLOCK_FAIL | 해제 실패 | 0.3 |
| `lost_cause` | AUTO | 자동 분실(신호 끊김 기준 초과) | D-RNT-95 |
| `lost_cause` | NOT_FOUND | 관리자의 미발견 처리 | F-RNT-25 |
| `lost_cause` | RECOVERY_FAIL | 배송기사의 회수 실패 신고 | F-RNT-24 |

### 3.12 bike_last_seen

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `bike_no` | varchar(10) | N | 없음 | 자전거 식별번호 | F-RNT-16·20·31 |
| `last_latitude` | numeric(10,7) | Y | 없음 | 마지막 위치(위도). GPS가 없고 자기 지자체 대여소 비콘만 있으면 그 대여소의 좌표. 둘 다 없는 보고는 위치를 그대로 둠(D-RNT-29) | F-RNT-14·16·31 |
| `last_longitude` | numeric(10,7) | Y | 없음 | 마지막 위치(경도) | F-RNT-14·16·31 |
| `located_at` | timestamptz | Y | 없음 | 마지막 위치 확인 시각. 신호 끊김과 자동 분실의 기준 | F-RNT-16·20·31 |
| `lte_received_at` | timestamptz | Y | 없음 | 마지막 LTE 수신 시각. LTE 이상(25분)의 기준 | F-RNT-16·20 |
| `status_device_key` | bytea | Y | 없음 | 반영한 마지막 상태 보고를 보낸 단말의 공개키. 단말을 교체하면 부팅 번호가 다시 시작하므로 같은 키끼리만 순서를 비교함 | F-RNT-16 |
| `status_boot_no` | bigint | Y | 없음 | 그 보고의 부팅 번호. 경과 시간과 함께 먼저 보낸 상태 보고가 늦게 오면 가려냄 | F-RNT-16 |
| `status_elapsed_ms` | bigint | Y | 없음 | 그 보고의 부팅 후 경과 시간(ms) | F-RNT-16 |
| `seen_beacon_id` | varchar(40) | Y | 없음 | 상태 보고에 담긴 자기 지자체 대표 비콘. 움직이면 단말이 지워 NULL로 옴 | F-RNT-09·16 |
| `beacon_seen_at` | timestamptz | Y | 없음 | 그 비콘을 인식한 시각. 미회수가 된 뒤의 인식만 자동 발견에 씀(D-RNT-63) | F-RNT-09·16 |
| `other_tenant_id` | varchar(3) | Y | 없음 | 다른 지자체 안내용 비콘의 지자체 번호 | F-RNT-09·16 |
| `other_beacon_id` | varchar(40) | Y | 없음 | 그 비콘 식별번호 | F-RNT-09·16 |
| `is_locked` | boolean | Y | 없음 | 보고 때의 잠금 상태 | F-RNT-09·16 |
| `battery_percent` | smallint | Y | 없음 | 배터리 잔량(%) | F-RNT-13·16 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_bike_last_seen` | `bike_no` | 자전거당 한 행 | D-RNT-110 |
| FK | `fk_seen_usage` | `bike_no → bike_usage(bike_no)` | 자전거 이용 정보 | D-RNT-110 |
| CHECK | `ck_seen_position` | `(last_latitude IS NULL) = (last_longitude IS NULL) AND (last_latitude IS NULL OR (last_latitude BETWEEN -90 AND 90 AND last_longitude BETWEEN -180 AND 180))` | 위치는 한 쌍이고 범위 안 | D-RNT-29 |
| CHECK | `ck_seen_beacon` | `(seen_beacon_id IS NULL) = (beacon_seen_at IS NULL) AND (other_tenant_id IS NULL) = (other_beacon_id IS NULL) AND (battery_percent IS NULL OR battery_percent BETWEEN 0 AND 100)` | 비콘과 인식 시각은 함께 있음 | D-RNT-63·65 |
| CHECK | `ck_seen_status_order` | `(status_device_key IS NULL) = (status_boot_no IS NULL) AND (status_device_key IS NULL) = (status_elapsed_ms IS NULL)` | 단말과 순서는 함께 있음 | F-RNT-16 |
| INDEX | `ix_seen_lte` | `(lte_received_at)` | 5분 주기 LTE 이상 확인과 통신 장애 판정 | F-RNT-20 |
| INDEX | `ix_seen_located` | `(located_at)` | 신호 끊김과 자동 분실 확인 | F-RNT-20 |

상태 보고 원문은 저장하지 않습니다. 초당 수백 건의 갱신이 이용 상태 행의 잠금과 부딪히지 않게 `bike_usage`와 나눴습니다(D-RNT-110, NF-RNT-10).

`UPDATE … WHERE bike_no = ? AND (status_device_key IS DISTINCT FROM :단말 키 OR (status_boot_no, status_elapsed_ms) < (:부팅 번호, :경과 시간))`으로 늦게 온 앞 보고가 새 값을 덮지 않게 합니다. 순서는 단말이 보고에 적은 부팅 번호와 경과 시간으로 가립니다. 받은 시각이나 기준점(3.17)으로 계산한 시각은 전송 지연만큼 늦을 수 있어, 재부팅 전후의 보고나 기준점이 좁혀지기 전후의 보고에서 앞뒤가 뒤집힙니다. 단말을 교체하면 부팅 번호가 다시 시작하므로 키가 다르면 비교하지 않고 반영합니다. 상태 보고의 값은 현재 키로 온 것만 반영하고(D-RNT-186) 현재 키인지는 `bike_copy` 행을 잠그고 보므로(3.10) 앞 단말의 보고가 새 단말의 값을 덮지 않습니다. `lte_received_at`과 `located_at`은 사건 메시지(API-RNT-11)와 상태 보고가 모두 단말이 보낸 시각으로 올리고 되돌리지 않습니다. 부팅 번호가 `device_cursor.last_boot_no`보다 작은 메시지로는 올리지 않습니다. 재부팅 전 메시지가 늦게 왔을 때 그 부팅의 기준점이 없으면 보낸 시각을 알 수 없기 때문입니다(3.17). 상태 보고의 순서를 `lte_received_at`으로 가리면, 거의 같은 때 보낸 사건 메시지가 먼저 반영됐을 때 상태 보고의 값을 잃습니다. `beacon_seen_at`은 비콘을 인식한 부팅의 기준점으로 계산한 이른 쪽이고, 그 부팅의 기준점이 없으면 `seen_beacon_id`와 함께 비웁니다.

### 3.13 bike_usage_history

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `history_id` | bigint | N | 자동 증가 | 이력 번호 | F-RNT-13 |
| `bike_no` | varchar(10) | N | 없음 | 자전거 식별번호 | F-RNT-13 |
| `from_status` | varchar(16) | Y | 없음 | 바뀌기 전 이용 상태. 처음 만든 행은 NULL | F-RNT-13 |
| `to_status` | varchar(16) | N | 없음 | 바뀐 뒤 이용 상태 | F-RNT-13 |
| `to_reason` | varchar(16) | Y | 없음 | 미회수가 됐을 때의 회수 사유 | F-RNT-13·14 |
| `from_station_id` | varchar(40) | Y | 없음 | 바뀌기 전 대여소 | F-RNT-13 |
| `to_station_id` | varchar(40) | Y | 없음 | 바뀐 뒤 대여소 | F-RNT-13 |
| `cause_type` | varchar(30) | N | 없음 | 바뀐 계기. 대여, 반납, 현장 작업 종류, 스케줄, 관리자 처리 등 | F-RNT-13 |
| `cause_id` | varchar(80) | Y | 없음 | 계기의 번호. 대여 번호, 스캔 고유값, 결정 이력 번호 등 | F-RNT-13 |
| `actor_id` | varchar(40) | Y | 없음 | 사람이 한 처리면 그 계정 번호 | F-RNT-13 |
| `memo` | varchar(500) | Y | 없음 | 관리자가 발견 처리할 때 적은 메모. 적지 않았거나 다른 계기면 NULL | F-RNT-09 |
| `changed_at` | timestamptz | N | 없음 | 바뀐 시각 | F-RNT-13 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_bike_usage_history` | `history_id` | 이력 한 건 | NF-RNT-15 |
| FK | `fk_uhist_usage` | `bike_no → bike_usage(bike_no)` | 자전거 이용 정보 | NF-RNT-15 |
| INDEX | `ix_uhist_bike` | `(bike_no, changed_at DESC)` | 자전거 상태 이력 조회 | F-RNT-13 |
| INDEX | `ix_uhist_changed` | `(changed_at)` | 1년 지난 이력 정리 | NF-RNT-15 |

넣기만 하고 고치지 않습니다. `cause_type`은 코드 목록을 제약으로 묶지 않았습니다. 계기가 늘어날 때마다 제약을 바꾸지 않기 위해서이고, 목록은 API 명세서의 조회 응답에서 정합니다.

### 3.14 usage_restriction

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `restriction_id` | bigint | N | 자동 증가 | 제한 번호 | F-RNT-20·24·25 |
| `bike_no` | varchar(10) | N | 없음 | 자전거 식별번호 | F-RNT-01·17·18·20·24·25 |
| `reason_type` | varchar(20) | N | 없음 | 사유. bike의 사유 코드와 같음 | F-RNT-01·17·18·20·24·25 |
| `basis_id` | varchar(40) | Y | 없음 | 근거 번호. 미회수 전환에만. 도난 전환·대여자 도난 신고는 대여 번호, 미발견은 결정 이력 번호, 회수 실패는 보고 번호(D-RNT-154) | F-RNT-03·18·21·24·25 |
| `status` | varchar(10) | N | 'ACTIVE' | 상태 | F-RNT-01·24 |
| `set_seq` | bigint | N | 없음 | 지정을 보낸 지정 순번 | F-RNT-20 |
| `occurred_at` | timestamptz | N | 없음 | 지정 사유가 생긴 시각 | F-RNT-20·25 |
| `requested_at` | timestamptz | N | 없음 | 지정을 요청한 시각 | F-RNT-20 |
| `clear_seq` | bigint | Y | 없음 | rental이 해제를 보냈으면 그 해제에 담은 새 순번(지정 때의 순번보다 큼). bike의 정비 완료로 풀린 것은 NULL | F-RNT-03·20·24 |
| `cleared_at` | timestamptz | Y | 없음 | 풀린 시각 | F-RNT-03·20·24 |
| `applied_seq` | bigint | N | 0 | bike가 이 사유(미회수 전환은 이 근거)에 반영했다고 알린 마지막 순번(EV-BIK-01) | F-RNT-20·26 |
| `repeat_station_id` | varchar(40) | Y | 없음 | LTE 반복 끊김이 된 LTE 이상 지정이면 그때의 현재 대여소. 반복 끊김이 아니거나 현재 대여소가 없었으면 NULL(D-RNT-244) | F-RNT-20 |
| `next_send_at` | timestamptz | Y | 없음 | 반영되지 않아 다음에 다시 보낼 시각. 10분마다(안) | F-RNT-20 |
| `ops_alerted_at` | timestamptz | Y | 없음 | 1시간(안) 넘게 반영되지 않아 운영 경보를 요청한 시각. 해제를 새로 요청하면 비움 | F-RNT-16·20 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_usage_restriction` | `restriction_id` | 지정 한 번 | D-RNT-108 |
| FK | `fk_restr_bike` | `bike_no → bike_copy(bike_no)` | 자전거 사본 | D-RNT-108 |
| UNIQUE | `uq_restr_active` | `(bike_no, reason_type, COALESCE(basis_id, '')) WHERE status = 'ACTIVE'` | 자전거·사유별(미회수 전환은 근거별) 활성 지정 하나. 풀린 뒤의 새 지정은 허용 | D-RNT-140 |
| UNIQUE | `uq_restr_seq` | `(bike_no, reason_type, set_seq)` | 같은 순번으로 두 번 지정하지 않음 | D-RNT-104 |
| CHECK | `ck_restr_reason` | `reason_type IN ('BREAKDOWN_REPORT','FIELD_FAULT','BAD_SIGNATURE','COMM_FAULT','POST_RIDE_CHECK','UNRECOVERED','LTE_FAULT') AND (reason_type = 'UNRECOVERED') = (basis_id IS NOT NULL)` | 허용된 사유. 근거 번호는 미회수 전환에만 | D-RNT-154 |
| CHECK | `ck_restr_status` | `status IN ('ACTIVE','CLEARED') AND (status = 'CLEARED') = (cleared_at IS NOT NULL) AND (clear_seq IS NULL OR (status = 'CLEARED' AND clear_seq > set_seq)) AND set_seq > 0 AND applied_seq >= 0` | 풀린 지정에 시각이 있고 해제 순번은 지정 순번보다 큼 | D-RNT-104 |
| CHECK | `ck_restr_repeat` | `repeat_station_id IS NULL OR reason_type = 'LTE_FAULT'` | 반복 끊김의 대여소는 LTE 이상에만 | D-RNT-244 |
| INDEX | `ix_restr_bike_active` | `(bike_no) WHERE status = 'ACTIVE'` | 대여 자격·재고·거치 판정에서 반영을 기다리는 제한(`applied_seq < set_seq`)이 있는지 확인 | F-RNT-01·24·30 |
| INDEX | `ix_restr_resend` | `(next_send_at) WHERE next_send_at IS NOT NULL` | 반영되지 않은 요청 다시 보내기 | D-RNT-118 |
| INDEX | `ix_restr_lte` | `(bike_no, requested_at) WHERE reason_type = 'LTE_FAULT'` | 최근 7일 LTE 이상 지정 횟수 | D-RNT-97 |

지정은 `restriction_seq`에서 순번을 받아 한 행을 넣고 같은 트랜잭션에서 점검·단말 확인 필요 지정(EV-RNT-10)을 아웃박스에 넣습니다. `uq_restr_active`에 걸려 0건이면 이미 걸린 것이라 아무것도 하지 않습니다. 스케줄이 두 pod에서 같은 자전거를 잡아도 한 건만 생깁니다(D-RNT-140).

고장 신고와 현장 고장은 이미 걸려 있어도 새 순번을 받아 그 행의 `set_seq`를 바꾸고 다시 보냅니다(R-RNT-14). bike는 정비를 제출할 때 본 순번까지만 풀므로, 순번을 올리지 않으면 정비 중에 들어온 고장이 함께 풀립니다(Bike F-BIK-04). 앞의 지정이 반영 전(`applied_seq < set_seq`)이면 `occurred_at`은 두 시각 중 늦은 것으로 하고, `requested_at`과 `ops_alerted_at`은 그대로 둬 반영되지 않은 기간을 처음부터 셉니다.

해제는 `UPDATE … SET status = 'CLEARED', clear_seq = ?, cleared_at = now() WHERE restriction_id = ? AND status = 'ACTIVE'`가 1건일 때만 해제를 보냅니다. bike의 센터 정비 완료(F-RNT-24)는 그 자전거의 활성 지정을 `clear_seq` 없이 닫습니다. `LTE_FAULT`는 통신이 회복돼야 풀리므로 남깁니다(D-RNT-196).

`applied_seq`는 EV-BIK-01의 사유별 반영 순번을 받아 `applied_seq < :받은 순번`일 때만 올립니다. 보낸 순번(`set_seq` 또는 `clear_seq`)에 닿으면 `next_send_at`을 비웁니다.

반영되지 않은 요청은 `next_send_at`을 읽은 값과 순번을 조건에 넣어 10분(안) 뒤로 옮긴 pod만 같은 순번으로 다시 보냅니다. 지정(해제했으면 해제)을 요청한 지 1시간(안)이 지났고 `ops_alerted_at`이 비어 있으면 같은 갱신에서 채우고 운영 경보 요청(EV-COM-01)을 넣습니다(D-RNT-118). 같은 사유(미회수 전환은 같은 근거)에 더 큰 순번의 지정이 있으면 앞의 해제는 다시 보내지 않고 경보도 요청하지 않습니다. bike가 더 큰 순번만 반영하기 때문입니다. 고른 뒤에 다시 지정될 수 있어 갱신 조건에서도 확인합니다.

LTE 반복 끊김은 최근 7일의 `LTE_FAULT` 지정 가운데 `COMM_FAULT`가 마지막으로 풀린 뒤의 것을 세고, `requested_at`의 25분 전부터 `cleared_at`까지가 통신 장애(3.23)와 겹친 것은 뺍니다(D-RNT-97·242). LTE 음영 의심은 최근 7일에 `repeat_station_id`가 같은 서로 다른 자전거 수로 셉니다. 반복 끊김으로 남긴 뒤에 통신 장애가 판정될 수 있어, 셀 때 장애와 겹친 것을 같은 기준으로 다시 뺍니다.

대여를 막는 '요청한 사용 제한'은 `status = 'ACTIVE' AND applied_seq < set_seq`인 행입니다. bike가 반영한 뒤로는 `bike_copy`의 운영 상태로 막습니다(R-RNT-14). 행은 해제를 요청할 때 필요하므로 `ACTIVE`로 둡니다. bike가 반영한 사유를 이미 풀었다고 알리면(`active = false`) `clear_seq` 없이 닫습니다. 열어 두면 같은 사유의 다음 지정이 `uq_restr_active`에 걸려 무시됩니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `status` | ACTIVE | 지정 중. bike가 반영하기 전에도 바로 대여를 막고, 반영한 뒤로는 운영 상태 사본으로 막음 | D-RNT-108 |
| `status` | CLEARED | 풀림 | D-RNT-94 |
| `reason_type` | BREAKDOWN_REPORT | 고장 신고 | D-RNT-120 |
| `reason_type` | FIELD_FAULT | 현장 고장 | D-RNT-120 |
| `reason_type` | BAD_SIGNATURE | 서명 불일치 | D-RNT-05 |
| `reason_type` | COMM_FAULT | 통신 이상 | D-RNT-95·97 |
| `reason_type` | POST_RIDE_CHECK | 종료 후 점검 | D-RNT-31 |
| `reason_type` | UNRECOVERED | 미회수 전환 | D-RNT-94 |
| `reason_type` | LTE_FAULT | LTE 이상(단말 확인 필요) | D-RNT-88 |

### 3.15 restriction_seq

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `bike_no` | varchar(10) | N | 없음 | 자전거 식별번호 | F-RNT-20·24·25 |
| `reason_type` | varchar(20) | N | 없음 | 사유 | F-RNT-20·24·25 |
| `last_seq` | bigint | N | 없음 | 마지막으로 보낸 지정 순번. 지정과 해제를 보낼 때마다 1씩 올림 | F-RNT-20·24·25 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_restriction_seq` | `bike_no, reason_type` | 자전거·사유마다 순번 하나 | D-RNT-104 |
| CHECK | `ck_rseq_seq` | `last_seq > 0 AND reason_type IN ('BREAKDOWN_REPORT','FIELD_FAULT','BAD_SIGNATURE','COMM_FAULT','POST_RIDE_CHECK','UNRECOVERED','LTE_FAULT')` | 양수 순번과 허용된 사유 | D-RNT-104 |

`INSERT … ON CONFLICT (bike_no, reason_type) DO UPDATE SET last_seq = restriction_seq.last_seq + 1 RETURNING last_seq`로 순번을 받습니다. 사용 제한 행을 정리해도 이 행은 지우지 않아 순번이 되돌아가지 않습니다.

### 3.16 device_cursor

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `device_key` | bytea | N | 없음 | 단말 공개키(32바이트). 단말을 교체하면 순번이 1부터 다시 시작하므로 자전거가 아니라 키로 묶음 | F-RNT-16 |
| `bike_no` | varchar(10) | N | 없음 | 이 키를 처음 받았을 때의 자전거 식별번호 | F-RNT-16 |
| `ack_seq` | bigint | N | 0 | 확인 순번. 빈 곳 없이 처리하거나 버린 마지막 사건 순번. LTE 응답과 다음 허가값에 실음 | F-RNT-01·16 |
| `last_boot_no` | bigint | Y | 없음 | 마지막으로 본 부팅 번호 | F-RNT-16 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_device_cursor` | `device_key` | 단말당 한 행 | 부록 B.1 |
| CHECK | `ck_cursor_key` | `octet_length(device_key) = 32 AND ack_seq >= 0` | 키 길이와 음수 금지 | 부록 B.1 |
| INDEX | `ix_cursor_bike` | `(bike_no)` | 자전거의 단말 찾기 | F-RNT-16 |

확인 순번은 `UPDATE device_cursor SET ack_seq = :새 값 WHERE device_key = ? AND ack_seq < :새 값`으로만 올립니다. 새 값은 지금 확인 순번 다음부터 `device_event`나 `lock_judgement`에 있거나(사건을 지운 뒤에도 잠금 판정은 남음, 6장) 이번 메시지에서 서명 오류로 버린 순번이 빈 곳 없이 이어지는 마지막 순번입니다. 같은 단말의 메시지는 이 행을 잠그고 차례로 처리합니다.

### 3.17 device_boot_anchor

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `device_key` | bytea | N | 없음 | 단말 공개키 | F-RNT-16 |
| `boot_no` | bigint | N | 없음 | 부팅 번호 | F-RNT-16 |
| `boot_from` | timestamptz | N | 없음 | 그 부팅이 시작된 시각의 범위(이른 쪽). LTE 메시지에서 얻은 값. 수신 시각 − 경과 시간으로 좁힘 | F-RNT-03·16 |
| `boot_to` | timestamptz | N | 없음 | 범위의 늦은 쪽 | F-RNT-03·16 |
| `approved_boot_from` | timestamptz | Y | 없음 | 승인 때의 단말 응답에서 얻은 이른 쪽(허가 토큰 발급 시각 − 경과 시간). 승인이 없었으면 NULL | F-RNT-01·03·16 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_device_boot_anchor` | `device_key, boot_no` | 부팅마다 기준점 하나 | 부록 B.3 |
| FK | `fk_anchor_cursor` | `device_key → device_cursor(device_key)` | 단말 | 부록 B.3 |
| CHECK | `ck_anchor_range` | `boot_from <= boot_to` | 범위의 앞뒤 | NF-RNT-07 |

메시지 하나의 범위는 `받은 시각 − 경과 시간 − 전송 지연 상한(10초(안))`부터 `받은 시각 − 경과 시간`까지입니다. 같은 부팅의 메시지가 여러 개면 가장 덜 늦게 온 메시지의 범위를 씁니다(D-RNT-185). 그래서 `boot_from`과 `boot_to`를 모두 `LEAST(…)`로 바꾸며, 도착한 순서와 관계없이 결과가 같습니다. 사건의 시각은 이 범위에 경과 시간을 더해 구합니다. 범위가 바뀌면 같은 단말·부팅의 `device_event`도 다시 계산합니다(3.18). 최근 부팅의 기준점은 사건 원문을 지운 뒤에도 둡니다.

메시지의 부팅 번호가 `device_cursor.last_boot_no`보다 작으면 이미 있는 행만 바꾸고 새로 넣지 않습니다. 재부팅 뒤에 온 늦은 메시지라 얼마나 늦었는지 알 수 없고, 새로 넣으면 그 부팅의 사건과 비콘 인식 시각이 늦은 만큼 뒤로 잡힙니다(D-RNT-185).

승인 때의 단말 응답으로 얻는 이른 쪽(허가 토큰 발급 시각)은 확실한 값이라 뒤에 온 LTE 메시지로 되돌리면 안 됩니다. 그래서 `boot_from`과 다른 컬럼 `approved_boot_from`에 두고, 같은 부팅의 승인이 여러 개면 가장 늦은 값을 씁니다(`GREATEST`). 늦은 쪽(승인 요청을 받은 시각 − 경과 시간)도 확실하므로 `boot_to`를 `LEAST(…)`로 좁히며, `boot_from`이 그보다 늦어지지 않게 함께 바꿉니다. 재부팅 뒤의 메시지를 이미 받았어도 언제 만든 응답인지 알므로 기준점을 만듭니다.

실제로 쓰는 이른 쪽은 아래와 같습니다. 도착한 순서와 관계없이 결과가 같습니다.

| 경우 | 이른 쪽 |
|---|---|
| `approved_boot_from`이 NULL | `boot_from` |
| `boot_from = boot_to` | `approved_boot_from`. LTE 메시지가 아직 없거나 10초보다 늦게 온 것뿐이라 `boot_from`이 알려 주는 것이 없음 |
| 그 밖 | 둘 가운데 늦은 값 |

### 3.18 device_event

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `device_key` | bytea | N | 없음 | 사건을 서명한 단말 공개키 | F-RNT-16 |
| `event_seq` | bigint | N | 없음 | 그 단말의 사건 순번 | F-RNT-16 |
| `bike_no` | varchar(10) | N | 없음 | 사건이 일어난 자전거. 소속이 맞는 대여의 사건이면 그 대여의 자전거, 대여 번호가 없거나 소속 오류면 메시지를 보낸 자전거(D-RNT-189) | F-RNT-16 |
| `event_type` | varchar(30) | N | 없음 | 사건 종류(해제 실행, 잠금 결과, 세션 키 해제, 세션 종료, 잠금 미완료 등). 단말 규격의 값 그대로 | F-RNT-03·04·16 |
| `rental_id` | varchar(40) | Y | 없음 | 사건에 담긴 대여 번호 | F-RNT-03·16 |
| `request_id` | varchar(40) | Y | 없음 | 사건에 담긴 요청 번호 | F-RNT-01·04·16 |
| `boot_no` | bigint | N | 없음 | 부팅 번호 | F-RNT-16 |
| `elapsed_ms` | bigint | N | 없음 | 부팅 뒤 경과 시간(ms) | F-RNT-16 |
| `occurred_from` | timestamptz | Y | 없음 | 계산한 사건 시각의 범위(이른 쪽). 기준점이 없으면 NULL | F-RNT-03·16 |
| `occurred_to` | timestamptz | Y | 없음 | 범위의 늦은 쪽 | F-RNT-03·16 |
| `content` | jsonb | N | 없음 | 사건 내용. 잠금 결과면 비콘과 GPS 목록 | F-RNT-03·07·16 |
| `received_via` | varchar(12) | N | 없음 | 받은 경로 | F-RNT-16 |
| `received_at` | timestamptz | N | 없음 | 처음 받은 시각 | F-RNT-16 |
| `handling` | varchar(16) | N | 없음 | 처리 결과 | F-RNT-15·16 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_device_event` | `device_key, event_seq` | 같은 단말 사건은 한 번만 반영. LTE와 앱 경유가 함께 와도 한 건 | NF-RNT-02, 부록 B.1 |
| CHECK | `ck_event_via` | `received_via IN ('LTE','APP','APP_SEALED') AND handling IN ('APPLIED','RECORDED','STALE','NOT_OWNED') AND elapsed_ms >= 0` | 허용된 값만 저장 | F-RNT-16 |
| CHECK | `ck_event_range` | `(occurred_from IS NULL) = (occurred_to IS NULL) AND (occurred_from IS NULL OR occurred_from <= occurred_to)` | 시각 범위는 한 쌍 | NF-RNT-07 |
| INDEX | `ix_event_bike` | `(bike_no, received_at DESC)` | 자전거의 최근 사건과 신고 처리 근거 | F-RNT-07·13 |
| INDEX | `ix_event_rental` | `(rental_id) WHERE rental_id IS NOT NULL` | 대여의 단말 증거 | F-RNT-07·08 |
| INDEX | `ix_event_request` | `(request_id) WHERE request_id IS NOT NULL` | 대여 요청의 열림·미실행 증거 | F-RNT-02·08 |
| INDEX | `ix_event_received` | `(received_at)` | 90일 지난 원문 정리 | D-RNT-110 |

`INSERT … ON CONFLICT (device_key, event_seq) DO NOTHING`이 1건일 때만 판정과 상태 변경을 합니다. 서명이 틀린 메시지는 저장하지 않습니다.

`occurred_from`과 `occurred_to`는 저장할 때의 기준점(3.17)으로 계산합니다. 그 뒤 기준점이 바뀌면 같은 트랜잭션에서 다시 계산합니다. 판정에 이미 쓴 사건(`APPLIED`)과 시각을 비워 둔 사건은 바꾸지 않습니다. `content`와 `received_at`도 그대로 둡니다.

자전거에 FK를 걸지 않았습니다. 수신량이 많고(NF-RNT-10) 90일 뒤 지우는 기록이기 때문입니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `received_via` | LTE | 단말이 LTE로 보냄 | F-RNT-16 |
| `received_via` | APP | 앱이 증거를 전달 | S2 |
| `received_via` | APP_SEALED | 앱이 봉인된 사건 기록 묶음을 전달 | S2 |
| `handling` | APPLIED | 상태나 판정에 반영. 해제 실행(`UNLOCK_EXEC`)은 열린 것으로 보고 반영했을 때(R-RNT-04 실행 중 재부팅)만 이 값이고, 관리자 보정의 종료 시각(S3)은 이 값인 해제 실행만 풀린 기록으로 봄. 먼저 저장해 둔 해제 실행은 확정할 때 이 값으로 바꾸고, 열림 증거로 확정한 뒤에 온 해제 실행은 해제 결과가 아직 없으면 이 값으로 저장함. 해제 결과가 뒤따라 와도 같은 열림이라 S3의 결과는 같음 | F-RNT-16 |
| `handling` | RECORDED | 기록만 함(세션 종료 증거, 이상 건만 남긴 대여 요청의 잠금 결과 등) | D-RNT-75·199 |
| `handling` | STALE | 이용 상태 반영 순번보다 앞이라 상태를 바꾸지 않음 | D-RNT-28 |
| `handling` | NOT_OWNED | 대여·요청 번호가 그 자전거의 것도 그 단말이 승인한 것도 아님. 이상 건(소속 오류) | 부록 B.1, D-RNT-189 |

### 3.19 signature_mismatch_report

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `report_id` | bigint | N | 자동 증가 | 보고 번호 | F-RNT-17 |
| `bike_no` | varchar(10) | N | 없음 | 자전거 식별번호 | F-RNT-17 |
| `user_id` | varchar(40) | Y | 없음 | 보고한 회원 번호. 탈퇴 확정 때 NULL | F-RNT-17·27 |
| `rent_request_id` | varchar(40) | Y | 없음 | 보고 때의 대여 요청 번호. 임시잠금 해제 중의 보고면 임시잠금 해제 요청 번호(D-RNT-253) | F-RNT-17 |
| `candidate_results` | jsonb | N | 없음 | 후보별 신호 세기와 마지막 실패 응답. 응답이 없던 후보는 응답이 비어 있음 | F-RNT-17 |
| `recheck_result` | varchar(10) | N | 없음 | 서버가 다시 확인한 결과 | F-RNT-17 |
| `is_counted` | boolean | N | 없음 | 집계에 세는 보고인지. 한 이용자의 24시간 3대째부터(D-RNT-86), 확인할 수 없거나 늦게 도착한 보고(D-RNT-248)는 세지 않음 | F-RNT-17 |
| `reported_at` | timestamptz | N | 없음 | 보고 시각 | F-RNT-17 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_signature_mismatch_report` | `report_id` | 보고 한 건 | D-RNT-05 |
| CHECK | `ck_sigrep_recheck` | `recheck_result IN ('MISMATCH','MATCH')` | 허용된 결과 | D-RNT-05 |
| UNIQUE | `uq_sigrep_request` | `(rent_request_id)` | 같은 요청 번호의 보고는 한 번. 다시 오면 처음 결과를 답함 | F-RNT-17 E7 |
| INDEX | `ix_sigrep_bike` | `(bike_no, reported_at) WHERE is_counted` | 24시간에 서로 다른 이용자 2명인지 집계 | D-RNT-05 |
| INDEX | `ix_sigrep_user` | `(user_id, reported_at)` | 한 이용자가 24시간에 보고한 자전거 수. 다시 확인하니 서명이 맞은 보고는 뺌 | D-RNT-86 |

집계는 보고를 넣는 트랜잭션에서 `ix_sigrep_bike`로 셉니다. 회원 번호로 트랜잭션 advisory 잠금을 먼저 잡고(탈퇴 확정과 같은 잠금, 3.35) 자전거 행을 잡은 뒤에 셉니다. 회원 잠금은 한 이용자가 여러 자전거를 함께 보고할 때 3대째를 세지 않게 하고, 탈퇴 확정이 회원 번호를 지운 뒤에 보고가 들어가지 않게 합니다. 자전거 행을 잡으므로 두 이용자의 보고가 동시에 와도 뒤의 보고가 앞의 보고를 보고 지정은 한 번만 합니다. 활성 지정이 이미 있으면 순번을 올리지 않습니다.

셀 때는 24시간 전과 이 자전거의 서명 불일치 지정이 마지막으로 풀린 시각(`usage_restriction.cleared_at`) 가운데 늦은 쪽보다 뒤에 온 보고만 봅니다. 탈퇴 확정으로 회원 번호가 지워진 보고는 서로 다른 이용자인지 알 수 없어 세지 않습니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `recheck_result` | MISMATCH | 다시 확인해도 틀렸거나 확인할 수 없음(F-RNT-17 E5). 집계에 셌는지는 `is_counted`로 판단 | D-RNT-05·248 |
| `recheck_result` | MATCH | 다시 확인하니 맞음 | D-RNT-05 |

### 3.20 user_report

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `report_id` | varchar(40) | N | 없음 | report가 발급한 신고 번호 | F-RNT-05·06·07 |
| `report_type` | varchar(16) | N | 없음 | 신고 종류 | F-RNT-05·06·07 |
| `target_type` | varchar(16) | N | 없음 | 신고 대상의 종류 | F-RNT-05·06·07 |
| `target_id` | varchar(40) | N | 없음 | 대상의 번호(대여 요청 번호 또는 대여 번호) | F-RNT-05·06·07 |
| `user_id` | varchar(40) | Y | 없음 | 신고한 회원 번호. 탈퇴 확정 때 NULL | F-RNT-05·06·27 |
| `reported_at` | timestamptz | N | 없음 | report가 저장한 신고 시각. 늦게 도착해도 이 시각으로 처리(D-RNT-114) | F-RNT-05·06 |
| `content` | text | Y | 없음 | 신고 내용 | F-RNT-07 |
| `latitude` | numeric(10,7) | Y | 없음 | 신고 위치(위도). 반납 확인 실패는 필수 | F-RNT-06·07 |
| `longitude` | numeric(10,7) | Y | 없음 | 신고 위치(경도) | F-RNT-06·07 |
| `locked_station_id` | varchar(40) | Y | 없음 | 이용자가 잠갔다고 알린 대여소. 받은 번호 그대로라 대여소 사본에 없는 번호일 수 있음(D-RNT-106) | F-RNT-06·07 |
| `is_theft_hold` | boolean | N | false | 이 신고로 도난 보류를 걸었는지 | F-RNT-05·06·18 |
| `is_slot_released` | boolean | N | false | 이 신고로 이용자 선점 자리를 비웠는지. 24시간 3회 제한의 집계 대상 | F-RNT-05 |
| `status` | varchar(10) | N | 'RECEIVED' | 상태 | F-RNT-05·06·07·29 |
| `resolution` | varchar(20) | Y | 없음 | 처리 방식 | F-RNT-07 |
| `decision_id` | varchar(40) | Y | 없음 | report의 결정 이력 번호 | F-RNT-07 |
| `resolved_by` | varchar(40) | Y | 없음 | 처리한 관리자 계정 번호 | F-RNT-07 |
| `resolved_at` | timestamptz | Y | 없음 | 처리 시각 | F-RNT-07 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_user_report` | `report_id` | 같은 신고는 한 번만 반영 | NF-RNT-02, D-RNT-119 |
| UNIQUE | `uq_report_target_open` | `(target_id) WHERE status = 'RECEIVED'` | 같은 대상에 처리 전 신고 하나 | F-RNT-05·06 |
| UNIQUE | `uq_report_decision` | `(decision_id) WHERE decision_id IS NOT NULL` | 같은 결정은 한 번만 반영 | D-RNT-119 |
| CHECK | `ck_report_type` | `report_type IN ('UNLOCK_FAIL','RETURN_FAIL') AND target_type IN ('RENT_REQUEST','RENTAL') AND (report_type <> 'RETURN_FAIL' OR target_type = 'RENTAL')` | 허용된 종류. 반납 확인 실패의 대상은 대여 | D-RNT-22 |
| CHECK | `ck_report_status` | `status IN ('RECEIVED','FIXED','CLOSED') AND (status = 'RECEIVED') = (resolved_at IS NULL) AND (status = 'RECEIVED') = (resolution IS NULL) AND (resolution IS NULL OR resolution IN ('RETURN_FIX','NO_CHARGE_END','END_AND_CHECK','NO_FIX'))` | 처리된 신고에만 처리 방식과 시각이 있음 | D-RNT-31 |
| CHECK | `ck_report_position` | `(latitude IS NULL) = (longitude IS NULL) AND (latitude IS NULL OR (latitude BETWEEN -90 AND 90 AND longitude BETWEEN -180 AND 180)) AND (report_type <> 'RETURN_FAIL' OR latitude IS NOT NULL)` | 위치는 한 쌍이고 범위 안. 반납 확인 실패는 필수 | 결정 기록 2장 묶음 3 |
| INDEX | `ix_report_open` | `(reported_at) WHERE status = 'RECEIVED'` | 처리 전 신고 목록과 정리 전 남은 수 | F-RNT-15·29 |
| INDEX | `ix_report_user` | `(user_id)` | 탈퇴 확정 때 그 회원의 신고에서 회원 번호 지우기 | D-RNT-35 |
| INDEX | `ix_report_target` | `(target_id)` | 이용 내역과 대여·반납 내역 상세의 신고와 처리 결과. 처리한 신고도 찾음 | F-RNT-11·12 |
| INDEX | `ix_report_user_release` | `(user_id, reported_at) WHERE is_slot_released` | 24시간 3회 제한 집계 | D-RNT-78 |

처리는 `UPDATE user_report SET status = ?, resolution = ?, decision_id = ?, … WHERE report_id = ? AND status = 'RECEIVED'`가 1건일 때만 대여 보정, 요금 정정, 도난 보류 해제를 같은 트랜잭션에서 합니다. 거절하면 이 행은 바꾸지 않고, 수락과 거절의 처음 응답은 `external_request`에 결정 이력 번호로 남깁니다(D-RNT-178). 다시 결정하면 번호가 달라 옛 거절이 돌아오지 않습니다(D-RNT-119).

대여 요청이 대상인 신고가 처리되기 전에 대여가 확정되면, 확정하는 트랜잭션에서 `rental.is_theft_hold`와 이 표의 `is_theft_hold`를 함께 켭니다(D-RNT-247). 확정은 대여 요청을 잡고 하므로 신고 접수와 순서가 섞이지 않습니다.

신고의 원본과 답변, 알림은 report가 갖습니다. 여기에는 rental이 판정과 보정에 쓰는 값만 둡니다(D-RNT-101).

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `report_type` | UNLOCK_FAIL | 잠금 해제 실패 | F-RNT-05 |
| `report_type` | RETURN_FAIL | 반납 확인 실패 | F-RNT-06 |
| `status` | RECEIVED | 접수 | 0.3 |
| `status` | FIXED | 보정 완료 | 0.3 |
| `status` | CLOSED | 종료 | 0.3 |
| `resolution` | RETURN_FIX | 반납 보정 | D-RNT-31 |
| `resolution` | NO_CHARGE_END | 요금 없이 종료 | D-RNT-31 |
| `resolution` | END_AND_CHECK | 종료 후 점검 | D-RNT-31 |
| `resolution` | NO_FIX | 보정 없이 종료 | D-RNT-31 |

### 3.21 external_request

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `request_type` | varchar(20) | N | 없음 | 요청 종류 | F-RNT-05·06·07·21·24·25 |
| `request_id` | varchar(80) | N | 없음 | 요청의 번호. 종류마다 다름 | F-RNT-05·06·07·21·24·25 |
| `bike_no` | varchar(10) | Y | 없음 | 대상 자전거 | F-RNT-05·06·07·21·24·25 |
| `observed_at` | timestamptz | Y | 없음 | 현장에서 확인하거나 신고한 시각. 그 뒤 이용 상태가 바뀌었으면 거절하는 기준(D-RNT-122). 신고 처리 결정이면 관리자의 현장 확인 시각(D-RNT-177) | F-RNT-05·06·07·21·24·25 |
| `content_hash` | varchar(64) | Y | 없음 | 받은 내용의 해시. 같은 번호가 다른 내용으로 오면 거절. 신고 처리 결정에는 반드시 있고(D-RNT-178) 현장 작업(D-RNT-195)과 report의 다른 요청(D-RNT-234)에도 넣음 | F-RNT-05·06·07·21·24·25 |
| `result_code` | varchar(30) | N | 없음 | 확정한 결과 코드. 거절이면 거절 사유 | F-RNT-05·06·07·21·24·25 |
| `result` | jsonb | Y | 없음 | 처음 돌려준 응답. 같은 번호로 다시 오면 그대로 돌려줌 | F-RNT-05·06·07·21·24·25 |
| `processed_at` | timestamptz | N | 없음 | 처리 시각 | F-RNT-05·06·07·21·24·25 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_external_request` | `request_type, request_id` | 같은 스캔·신고·정비 완료는 한 번만 반영 | NF-RNT-02, 부록 B.1 |
| CHECK | `ck_extreq_type` | `request_type IN ('UNLOCK_FAIL','RETURN_FAIL','THEFT_REPORT','BREAKDOWN','NOT_FOUND','LOCATION_FIX','SCAN','INBOUND','RECOVERY_FAIL','FIELD_FAULT','REPAIR_DONE','REPORT_DECISION')` | 허용된 요청 종류 | 부록 B.1 |
| CHECK | `ck_extreq_decision` | `request_type <> 'REPORT_DECISION' OR (content_hash IS NOT NULL AND result IS NOT NULL)` | 신고 처리 결정에는 대조할 해시와 돌려줄 응답이 있음 | D-RNT-178 |
| INDEX | `ix_extreq_bike` | `(bike_no, processed_at DESC)` | 자전거의 현장 작업 이력 | F-RNT-13 |

확정한 결과만 저장합니다. 사본이 늦어 '다시 시도'로 답한 요청은 남기지 않아 같은 번호로 다시 판정할 수 있습니다(공통 API·DB 규격 3장). 이용 상태 갱신과 이 행의 저장은 한 트랜잭션입니다.

**신고 처리 결정(`REPORT_DECISION`)의 처리 순서.** 같은 결정이 동시에 두 번 오면 한쪽은 거절을 저장하고 다른 쪽은 보정을 반영할 수 있어, 아래 순서를 한 트랜잭션에서 지킵니다(D-RNT-178).

1. `user_report`에서 대상 번호를 잠그지 않고 읽습니다.
2. 대상이 대여 요청이면 `rent_request`를 먼저 잡고, 대여가 있으면 `rental`, `bike_usage`, `user_report` 순서로 잡습니다. 단말 사건을 반영하는 트랜잭션도 대여 요청, 대여, 자전거 순서로 잡아 교착을 피합니다. 대여 요청을 잡고 있는 동안에는 대여가 새로 확정되지 않습니다.
3. 저장된 결과를 찾습니다. 있으면 `content_hash`를 대조해 같으면 `result`를 그대로 돌려주고, 다르면 409입니다.
4. 없으면 그때의 상태로 판정합니다. 단말 사건은 자전거 행을 잡은 뒤에 읽습니다.
5. 대여·요금·신고 변경, 아웃박스, 이 행의 저장을 함께 커밋합니다. 이 행이 이미 있어 저장되지 않으면 앞의 변경도 되돌리고 1단계부터 다시 합니다.

200으로 답한 수락과 거절만 저장하고 400·404·409·5xx는 저장하지 않습니다. 해시는 신고 번호, 처리 방식, 반납 대여소, 현장 확인 시각(없으면 빈 값)을 이 순서로 줄바꿈(LF)으로 이어 만든 SHA-256의 16진 소문자 64자입니다. 시각은 아래 현장 작업과 같이 적습니다. 처리자는 판정에 영향이 없어 넣지 않습니다.

**현장 작업(`SCAN`, `INBOUND`, `RECOVERY_FAIL`, `FIELD_FAULT`, `REPAIR_DONE`)의 처리 순서.** 한 트랜잭션에서 `bike_copy`, `bike_usage`를 잠근 뒤 저장된 결과를 찾고, 없으면 판정해 상태 변경, 아웃박스, 이 행을 함께 커밋합니다(D-RNT-195). 같은 번호가 동시에 와 이 행을 넣지 못하면 먼저 저장된 행과 대조합니다. 내용이 다르면(다른 자전거 등) 모두 되돌리고 409, 내용과 결과가 같으면(사본에 없는 자전거라 잠글 행이 없는 때) 그 결과로 답합니다. 내용은 같은데 그사이 사본이 와서 결과가 달라졌으면 모두 되돌리고 503으로 답하며, 다시 오면 처음 결과를 돌려줍니다. 해시는 아래 값을 이 순서로 줄바꿈(LF)으로 이어 만든 SHA-256의 16진 소문자 64자입니다. 없는 값은 빈 값이고, 시각은 UTC로 바꿔 마이크로초로 반올림합니다.

| 요청 종류 | 해시에 넣는 값 |
|---|---|
| `SCAN` | 자전거, 스캔 종류, 작업 번호, 대여소, 정비센터, 스캔 시각 |
| `INBOUND` | 자전거, 정비센터, 입고 시각 |
| `RECOVERY_FAIL` | 자전거, 작업 번호, 신고 시각 |
| `FIELD_FAULT` | 자전거, 작업 번호, 발견 시각, 고장 내용 |
| `REPAIR_DONE` | 자전거, 자전거 버전 |

**report의 다른 요청(`UNLOCK_FAIL`, `RETURN_FAIL`, `THEFT_REPORT`, `BREAKDOWN`, `NOT_FOUND`, `LOCATION_FIX`)의 처리 순서.** 한 트랜잭션에서 판정할 행을 잠근 뒤 저장된 결과를 찾고, 없으면 판정해 신고·대여·자전거의 변경, 아웃박스, 이 행을 함께 커밋합니다(D-RNT-234). 200으로 답한 결과는 접수와 거절은 물론 처리 전 신고가 있다는 답(`ALREADY_PENDING`)까지 모두 저장합니다. report는 이 답을 받으면 신고를 닫으므로, 늦게 도착한 같은 요청이 나중에 새로 접수되면 안 됩니다.

- **잠그는 순서**: `UNLOCK_FAIL`, `RETURN_FAIL`, `THEFT_REPORT`는 신고 처리 결정의 2단계와 같이 대여 요청(대상이 대여 요청일 때), 대여, 자전거 순서로 잡습니다. 나머지는 현장 작업과 같습니다.
- **세션 종료 증거가 있는 `RETURN_FAIL`**: 증거를 남기는 S2(API-RNT-04)와 같이 단말(`device_cursor`), 대여 요청, 대여, 자전거 순서로 잡고, 증거도 같은 트랜잭션에서 남깁니다. 중앙에 자리를 물어야 해서 확정을 미룬 사건만 S2와 같이 커밋한 뒤 다시 훑어 남깁니다(D-RNT-191). 순서가 다르면 같은 단말의 사건을 반영하는 트랜잭션과 서로 기다립니다. 증거를 따로 커밋하면 그사이에 멈췄을 때 다시 온 요청이 처음 결과만 돌려받아 증거가 남지 않습니다. 서명과 소속은 잠그기 전에 확인합니다.
- **같은 번호가 동시에 온 때**: 현장 작업과 같이 먼저 저장된 행과 대조합니다.
- **`user_report`와의 관계**: 저장된 결과가 없는데 `user_report`에 같은 신고 번호가 있으면 다른 내용이 같은 번호로 온 것이므로 모두 되돌리고 409로 답합니다. 신고가 남아 있는 동안에는 처음 결과도 지우지 않기 때문입니다(6장).
- **`NOT_FOUND`와 `LOCATION_FIX`**: 같은 결정 이력 번호가 서로 다른 종류로 올 수 있으므로 저장된 결과를 두 종류에서 함께 찾습니다.

해시를 만드는 방법은 현장 작업과 같습니다. 신고 위치는 소수점 7자리로 반올림해(0.5는 0에서 먼 쪽으로) 7자리를 모두 적습니다(예: `37.5665000`). 신고자 회원 번호는 넣지 않습니다. 넣으면 탈퇴 확정 뒤에 `withdrawal_done`의 회원 번호로 해시를 다시 만들어 보는 방법으로 누구의 신고인지 알 수 있습니다.

| 요청 종류 | 해시에 넣는 값 |
|---|---|
| `UNLOCK_FAIL` | 대상 종류, 대여 요청 번호, 대여 번호, 시도한 해제 경로, 위도, 경도, 신고 시각, 신고 내용 |
| `RETURN_FAIL` | 대여 번호, 잠근 대여소, 위도, 경도, 세션 종료 증거의 `signedPayload`, `signature`, 신고 시각, 신고 내용 |
| `THEFT_REPORT` | 대여 번호, 신고 시각 |
| `BREAKDOWN` | 자전거, 고장 세부 유형, 신고 시각 |
| `NOT_FOUND`, `LOCATION_FIX` | 자전거, 신고 번호, 현장 확인 결과, 정정할 대여소, 현장 확인 시각 |

공통 `idempotency_key`는 24시간(안) 뒤 만료되므로 쓰지 않습니다. 스캔과 신고는 며칠 뒤에 다시 올 수 있습니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `request_type` | UNLOCK_FAIL | 잠금 해제 실패 신고. report의 신고 번호 | F-RNT-05, D-RNT-234 |
| `request_type` | RETURN_FAIL | 반납 확인 실패 신고. report의 신고 번호 | F-RNT-06, D-RNT-234 |
| `request_type` | THEFT_REPORT | 대여자 도난 신고. 번호는 report의 신고 번호 | F-RNT-21 |
| `request_type` | BREAKDOWN | 고장 신고. 신고 번호 | F-RNT-25 |
| `request_type` | NOT_FOUND | 미발견. 결정 이력 번호 | F-RNT-25 |
| `request_type` | LOCATION_FIX | 위치 정정. 결정 이력 번호 | F-RNT-25 |
| `request_type` | SCAN | 수거·회수·거치·센터 상차·하차 스캔. 스캔 고유값 | F-RNT-24 |
| `request_type` | INBOUND | 정비센터 입고. 입고 번호 | F-RNT-24 |
| `request_type` | RECOVERY_FAIL | 회수 실패 신고. 보고 번호 | F-RNT-24 |
| `request_type` | FIELD_FAULT | 작업 중 고장 발견. 스캔 고유값 | F-RNT-24 |
| `request_type` | REPAIR_DONE | 센터 정비 완료. bike의 정비 번호 | D-RNT-69 |
| `request_type` | REPORT_DECISION | 신고 처리 결정. report의 결정 이력 번호 | F-RNT-07, D-RNT-178 |

### 3.22 anomaly

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `anomaly_id` | varchar(40) | N | 없음 | 이상 건 번호(UUIDv7) | F-RNT-15 |
| `anomaly_type` | varchar(30) | N | 없음 | 종류 | F-RNT-15 |
| `bike_no` | varchar(10) | Y | 없음 | 자전거 식별번호 | F-RNT-15 |
| `station_id` | varchar(40) | Y | 없음 | 대여소 | F-RNT-15 |
| `related_id` | varchar(80) | Y | 없음 | 관련 번호. 대여 번호, 대여 요청 번호, 신고 번호 등 | F-RNT-15 |
| `dedupe_key` | varchar(120) | Y | 없음 | 한 번만 남겨야 하는 이상 건의 키. 예: '대여 번호:차수', '대여소:날짜'. 단말 메시지의 서명 불일치·소속 오류·무단 열림은 '종류:자전거:날짜'(D-RNT-187), 실패 후 열림 증거는 '종류:대여 요청 번호'(D-RNT-152), 센서 오류는 '종류:요청 번호'(D-RNT-193), 서명 불일치 반복 보고는 '종류:요청 번호'(F-RNT-17 E4), 요금 반영 지연과 모르는 대여 번호는 '종류:대여 번호:차수'(D-RNT-231·233), 다른 지자체 대여소에서 발견은 '종류:자전거:미회수가 된 시각:발견된 지자체'(D-RNT-239), 재고 수량 어긋남은 '종류:대여소:바로잡은 차수'(D-RNT-107), 비콘 이상 의심은 '종류:대여소:이상 종류:날짜'(D-RNT-250), 단말 비콘 인식 이상은 '종류:자전거:날짜'(D-RNT-251) | F-RNT-09·15·16·17·20·22·30 |
| `evidence` | jsonb | N | 없음 | 근거 | F-RNT-15 |
| `status` | varchar(10) | N | 'OPEN' | 처리 상태 | F-RNT-15 |
| `closed_by` | varchar(40) | Y | 없음 | 처리한 관리자 계정 번호. 시스템이 닫았으면 'SYSTEM' | F-RNT-15·22 |
| `closed_at` | timestamptz | Y | 없음 | 닫은 시각 | F-RNT-15 |
| `close_memo` | varchar(500) | Y | 없음 | 관리자가 확인 후 닫을 때 적은 메모. 적지 않았거나 다른 방법으로 닫았으면 NULL | F-RNT-15 |
| `occurred_at` | timestamptz | N | 없음 | 생긴 시각 | F-RNT-15 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_anomaly` | `anomaly_id` | 이상 건 하나 | F-RNT-15 |
| UNIQUE | `uq_anomaly_dedupe` | `(dedupe_key) WHERE dedupe_key IS NOT NULL` | 같은 원인의 이상 건은 한 번. 요금 정정 최종 거절은 대여·차수당, LTE 음영 의심은 대여소·날짜당, 서명 불일치·소속 오류·무단 열림은 자전거·날짜당, 실패 후 열림 증거는 대여 요청당, 센서 오류는 요청 번호당, 서명 불일치 반복 보고는 요청 번호당, 다른 지자체 대여소에서 발견은 자전거가 미회수가 된 한 번에 지자체당, 재고 수량 어긋남은 대여소·바로잡은 차수당, 비콘 이상 의심은 대여소·이상 종류·날짜당, 단말 비콘 인식 이상은 자전거·날짜당 | D-RNT-74·98·107·152·187·193·239·250·251 |
| CHECK | `ck_anomaly_type` | `anomaly_type IN ('UNAUTHORIZED_OPEN','BAD_SIGNATURE','NOT_OWNED','OPEN_AFTER_FAIL','SENSOR_ERROR','GPS_TOO_FAR','GPS_SHORT','BEACON_NOT_INSTALLED','BEACON_SCAN_FAULT','UNLOCK_AFTER_END','LOCK_AFTER_END','AUTO_FOUND','TIME_GAP','FEE_DELAY','FEE_REJECTED','STOCK_MISMATCH','SIGNATURE_REPEAT','LTE_SHADOW','BEACON_SUSPECT','FOUND_OTHER_TENANT','NO_FEE_ITEMS','UNKNOWN_RENTAL','RECOVERY_FAIL')` | 0.3의 23가지 | 0.3 |
| CHECK | `ck_anomaly_status` | `status IN ('OPEN','CLOSED') AND (status = 'CLOSED') = (closed_at IS NOT NULL) AND (closed_at IS NULL) = (closed_by IS NULL)` | 닫은 건에 처리자와 시각이 있음 | F-RNT-15 |
| INDEX | `ix_anomaly_open` | `(anomaly_type, occurred_at DESC) WHERE status = 'OPEN'` | 관리자 예외 목록 | F-RNT-15 |
| INDEX | `ix_anomaly_bike` | `(bike_no, occurred_at DESC)` | 자전거의 이상 건 | F-RNT-13·15 |
| INDEX | `ix_anomaly_closed` | `(closed_at) WHERE status = 'CLOSED'` | 처리 후 1년 지난 건 정리 | 부록 B.3 |

`dedupe_key`가 있는 건은 `INSERT … ON CONFLICT DO NOTHING`으로 넣습니다. 스케줄이 두 pod에서 돌아도 한 건입니다. 센서 오류의 요청 번호는 대여 요청 번호나 예비 경로의 임시잠금 해제 요청 번호이고, 닫힌 건이 있어도 다시 넣지 않습니다. 세션 키로 한 임시잠금 해제의 센서 오류는 요청 번호가 없고 `pk_device_event`로 한 번만 처리하므로 키를 비웁니다(D-RNT-193). 잠금 결과에서 남기는 GPS 거리 초과·GPS 부족·설치되지 않은 비콘·종료된 대여의 잠금·시각 추정 차이와 세션 키로 푼 종료된 대여의 임시잠금 해제도 같은 이유로 키를 비웁니다. 자동 발견은 미회수에서 대기로 바꾼 트랜잭션에서 한 번만 남기므로 키를 비웁니다. 요금 반영 지연은 반영 전인 차수가 더 없으면 시스템이 닫습니다(D-RNT-85).

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `anomaly_type` | UNAUTHORIZED_OPEN | 무단 열림 | 0.3 |
| `anomaly_type` | BAD_SIGNATURE | 서명 불일치 | 0.3 |
| `anomaly_type` | NOT_OWNED | 소속 오류 | 0.3 |
| `anomaly_type` | OPEN_AFTER_FAIL | 실패 후 열림 증거 | 0.3 |
| `anomaly_type` | SENSOR_ERROR | 센서 오류 | 0.3 |
| `anomaly_type` | GPS_TOO_FAR | GPS 거리 초과 | 0.3 |
| `anomaly_type` | GPS_SHORT | GPS 부족 | 0.3 |
| `anomaly_type` | BEACON_NOT_INSTALLED | 설치되지 않은 비콘 | 0.3 |
| `anomaly_type` | BEACON_SCAN_FAULT | 단말 비콘 인식 이상 | 0.3 |
| `anomaly_type` | UNLOCK_AFTER_END | 종료된 대여의 임시잠금 해제 | 0.3 |
| `anomaly_type` | LOCK_AFTER_END | 종료된 대여의 잠금 | 0.3, F-RNT-03 E4 |
| `anomaly_type` | AUTO_FOUND | 자동 발견 | 0.3 |
| `anomaly_type` | TIME_GAP | 시각 추정 차이 | 0.3 |
| `anomaly_type` | FEE_DELAY | 요금 반영 지연 | 0.3 |
| `anomaly_type` | FEE_REJECTED | 요금 정정 최종 거절 | 0.3 |
| `anomaly_type` | STOCK_MISMATCH | 재고 수량 어긋남 | 0.3 |
| `anomaly_type` | SIGNATURE_REPEAT | 서명 불일치 반복 보고 | 0.3 |
| `anomaly_type` | LTE_SHADOW | LTE 음영 의심 | 0.3 |
| `anomaly_type` | BEACON_SUSPECT | 비콘 이상 의심 | 0.3 |
| `anomaly_type` | FOUND_OTHER_TENANT | 다른 지자체 대여소에서 발견 | 0.3 |
| `anomaly_type` | NO_FEE_ITEMS | 요금 항목 없음 | 0.3 |
| `anomaly_type` | UNKNOWN_RENTAL | 모르는 대여 번호 | 0.3 |
| `anomaly_type` | RECOVERY_FAIL | 회수 실패 | 0.3 |
| `status` | OPEN | 처리 전 | F-RNT-15 |
| `status` | CLOSED | 처리됨 | F-RNT-15 |

### 3.23 comm_outage

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `outage_id` | bigint | N | 자동 증가 | 장애 번호 | F-RNT-20 |
| `started_at` | timestamptz | N | 없음 | 시작 시각. 그때 끊긴 자전거들의 마지막 LTE 수신(그 뒤에 이용 상태나 현재 대여소가 바뀌었으면 바뀐 때) 가운데 가장 늦은 시각이고, 직전 장애의 `ended_at`보다 앞서지 않음(D-RNT-242). 알림 원인 번호에 씀 | F-RNT-20 |
| `ended_at` | timestamptz | Y | 없음 | 끝 시각. 진행 중이면 NULL | F-RNT-20 |
| `lost_bike_count` | integer | N | 없음 | 시작 때 함께 끊긴 자전거 수 | F-RNT-20 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_comm_outage` | `outage_id` | 장애 한 번 | D-RNT-109 |
| UNIQUE | `uq_outage_open` | `((true)) WHERE ended_at IS NULL` | 진행 중인 장애는 하나. 두 pod가 동시에 판정해도 한 건 | D-RNT-109·140 |
| CHECK | `ck_outage_range` | `(ended_at IS NULL OR ended_at >= started_at) AND lost_bike_count >= 0` | 시각의 앞뒤 | D-RNT-109 |
| INDEX | `ix_outage_started` | `(started_at DESC)` | 장애 기간과 겹치는 끊김을 LTE 이상 횟수에서 빼기 | D-RNT-109 |

장애 중에는 LTE 이상 지정, 자동 분실, 반복 횟수 집계를 멈춥니다. 판정은 1분 작업과 5분 작업이 함께 하므로 트랜잭션 advisory 잠금으로 한 번에 하나씩 하고, 잠근 뒤에 비율을 셉니다. 시작을 넣은 pod만 지자체 관리자 알림과 운영 경보 요청(EV-COM-01)을 넣습니다.

### 3.24 station_stock

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `station_id` | varchar(40) | N | 없음 | 대여소 번호 | F-RNT-03·24·30 |
| `available_count` | integer | N | 0 | 대여 가능 자전거 수. 대기 + 운영 + 요청한 사용 제한 없음 + 단말 공개키 있음(D-RNT-70) | F-RNT-03·24·30 |
| `stock_seq` | bigint | N | 0 | 재고 차수. 수량이 바뀔 때마다 1씩 올림. EV-RNT-05의 순서 기준 | F-RNT-03·24·30 |
| `changed_at` | timestamptz | N | 없음 | 수량이 마지막으로 바뀐 시각 | F-RNT-30 |
| `recounted_at` | timestamptz | Y | 없음 | 마지막으로 다시 센 시각. 보낼 것이 없던 대여소도 남김 | F-RNT-30 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_station_stock` | `station_id` | 대여소당 한 행. 수량과 차수는 이 행을 잠근 상태에서만 바꿈 | D-RNT-107 |
| CHECK | `ck_stock_count` | `available_count >= 0 AND stock_seq >= 0` | 음수 금지 | D-RNT-70 |

수량을 바꾸는 트랜잭션은 `SELECT … FOR UPDATE`로 이 행을 잡고 수량과 차수를 함께 바꾼 뒤 재고 변경(EV-RNT-05)을 아웃박스에 넣습니다. 같은 차수에 다른 수량이 나가지 않습니다. 수량이 0이라 줄이지 못할 때도 행을 먼저 잡고 봅니다. 잡을 행이 없으면 수량 0, 차수 0인 행을 만들어 잡습니다. 잡지 않으면 다시 세기가 0대를 바로잡거나 행을 처음 만드는 중에 나간 자전거가 재고에 남습니다.

1시간(안)마다 다시 세는 작업은 먼저 재고 행이 없는 대여소(폐쇄 제외)에 수량 0, 차수 0인 행을 만듭니다. 행이 없으면 실제로 빌릴 수 있는 자전거가 있어도 세지 못하기 때문입니다. 그다음 대여소마다 트랜잭션을 나눠 행을 잡고, `UPDATE station_stock SET recounted_at = now() WHERE station_id = ? AND (recounted_at IS NULL OR recounted_at < now() - interval '50 minutes')`가 1건인 pod만 그 대여소를 셉니다. 수량은 행을 잡은 뒤 별도 문장으로 세고 자전거 행은 잠그지 않습니다. 자전거를 바꾸는 기능은 자전거를 먼저 잡고 재고 행을 나중에 잡으므로, 여기서 자전거를 잡으면 서로 기다립니다. 센 값이 같으면 같은 차수에 '다시 보내기' 표시를 달아 새 이벤트 번호로 보내고, 다르면 차수를 올려 새 값을 보내고 재고 수량 어긋남 이상 건을 남깁니다(D-RNT-107·155). 차수가 0이고 센 값도 0이면 보내지 않습니다. 스케줄은 ShedLock으로 한 pod만 실행하고, 이 조건은 잠금이 풀린 뒤 다시 돌 때를 위해 둡니다.

대여소 사본에 FK를 걸지 않았습니다. 대여소 사본이 늦게 와도 거치 스캔이 재고 행을 먼저 만들 수 있어야 합니다.

### 3.25 beacon_check_notice

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `station_id` | varchar(40) | N | 없음 | 대여소 번호 | F-RNT-20 |
| `check_date` | date | N | 없음 | 점검 기준일(KST). 근거가 된 잠금 가운데 가장 늦게 판정한 날짜(D-RNT-250) | F-RNT-20 |
| `fault_kind` | varchar(20) | N | 없음 | 먼저 충족된 이상 종류 하나(D-RNT-156) | F-RNT-20 |
| `case_count` | integer | N | 없음 | 그 종류의 건수 | F-RNT-20 |
| `evidence` | jsonb | N | 없음 | 근거가 된 판정 번호 목록. 글자의 배열 | F-RNT-20 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_beacon_check_notice` | `station_id, check_date` | 같은 대여소는 하루 1회 | D-RNT-16·156·250 |
| CHECK | `ck_bcheck_kind` | `fault_kind IN ('NO_BEACON','BEACON_UNKNOWN') AND case_count > 0` | 허용된 이상 종류 | D-RNT-16 |

`INSERT … ON CONFLICT DO NOTHING`이 1건일 때만 비콘 점검 필요(EV-RNT-09)를 아웃박스에 넣습니다. 같은 날 다른 종류가 충족되면 `anomaly`의 비콘 이상 의심으로만 남깁니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `fault_kind` | NO_BEACON | 반경 50m 안에서 비콘 없는 임시잠금 3건 | D-RNT-16 |
| `fault_kind` | BEACON_UNKNOWN | 비콘 확인 불가 2건 | D-RNT-16 |

### 3.26 station_copy

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `station_id` | varchar(40) | N | 없음 | 대여소 번호 | F-RNT-03·06·07·24·25·26 |
| `station_version` | bigint | N | 없음 | 대여소 버전. 더 큰 값만 반영 | F-RNT-26 |
| `latitude` | numeric(10,7) | N | 없음 | 등록 위도. 반납 GPS와 비교 | F-RNT-03 |
| `longitude` | numeric(10,7) | N | 없음 | 등록 경도 | F-RNT-03 |
| `status` | varchar(16) | N | 없음 | 운영 상태 | F-RNT-03·24 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_station_copy` | `station_id` | 대여소당 한 행 | D-RNT-106 |
| CHECK | `ck_scopy_status` | `status IN ('WAIT_INSTALL','OPERATING','PAUSED','CLOSED') AND station_version > 0` | 허용된 운영 상태 | Station EV-STN-01 |
| CHECK | `ck_scopy_position` | `latitude BETWEEN -90 AND 90 AND longitude BETWEEN -180 AND 180` | 좌표 범위 | Station EV-STN-01 |

대여소 행과 비콘 목록은 한 트랜잭션에서 바꿉니다. `UPDATE … WHERE station_version < :받은 버전`이 1건(또는 새 행)일 때만 `station_beacon_copy`의 그 대여소 행을 지우고 받은 목록으로 다시 넣습니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `status` | WAIT_INSTALL | 설치 대기 | Station EV-STN-01 |
| `status` | OPERATING | 운영. 이 값일 때만 반납과 거치를 받음 | D-RNT-15 |
| `status` | PAUSED | 일시 중지 | Station EV-STN-01 |
| `status` | CLOSED | 폐쇄. 이전 상태로 되돌리지 않음 | Station EV-STN-01 |

### 3.27 station_beacon_copy

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `beacon_id` | varchar(40) | N | 없음 | 비콘 식별번호(고정 번호). '지자체 번호-…' | F-RNT-03·09 |
| `station_id` | varchar(40) | N | 없음 | 설치된 대여소 | F-RNT-03·09 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_station_beacon_copy` | `beacon_id` | 비콘은 한 대여소에만 설치 | D-RNT-48 |
| FK | `fk_beacon_station` | `station_id → station_copy(station_id) ON DELETE CASCADE` | 대여소 사본 | D-RNT-54 |
| INDEX | `ix_beacon_station` | `(station_id)` | 대여소의 비콘 목록 | F-RNT-26 |

비콘이 다른 대여소로 옮겨진 변경이 옛 대여소의 철거보다 먼저 오면 `ON CONFLICT (beacon_id) DO UPDATE`로 새 대여소에 붙입니다. 그 뒤 옛 대여소의 앞선 변경이 늦게 오면 비콘이 옛 대여소로 돌아갔다가 철거 때 사라집니다. 그래서 이벤트로 비콘을 다른 대여소에서 옮겼으면 트랜잭션을 끝낸 뒤 그 비콘의 지금 대여소를 원본에 물어 맞춥니다. 원본이 응답하지 않아 남은 것은, 막힌 판정의 사본을 바로 맞출 때 `station_version`이 같아도 비콘 목록을 다시 써서 되돌립니다(D-RNT-180).

### 3.28 policy_copy

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `policy_version` | varchar(40) | N | 없음 | 지자체 정책 버전 | F-RNT-01·26 |
| `change_seq` | bigint | N | 없음 | 이 버전을 받은 변경 순서 | F-RNT-26 |
| `effective_at` | timestamptz | N | 없음 | 시행 시각. 지난 것 가운데 가장 늦은 버전이 현재 버전(같으면 변경 순서가 큰 것) | F-RNT-01·26 |
| `charge_unit_minutes` | integer | Y | 없음 | 과금 단위(분) | F-RNT-01·03 |
| `unit_fee` | integer | Y | 없음 | 단위 요금(원) | F-RNT-01·03 |
| `grace_minutes` | integer | Y | 없음 | 유예시간(분) | F-RNT-01·03 |
| `fee_cap` | integer | Y | 없음 | 요금 상한(원). NULL이면 상한 없음 | F-RNT-01·03 |
| `theft_hours` | integer | Y | 없음 | 도난 기준(시간). 기본 4 | F-RNT-01·18 |
| `loss_hours` | integer | Y | 없음 | 분실 기준(시간). 기본 24. 신호 끊김과 자동 분실의 기준 | F-RNT-20 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_policy_copy` | `policy_version` | 같은 버전은 한 행 | D-RNT-90 |
| CHECK | `ck_policy_values` | `(charge_unit_minutes IS NULL OR charge_unit_minutes > 0) AND (unit_fee IS NULL OR unit_fee >= 0) AND (grace_minutes IS NULL OR grace_minutes >= 0) AND (fee_cap IS NULL OR fee_cap >= 0) AND (theft_hours IS NULL OR theft_hours > 0) AND (loss_hours IS NULL OR loss_hours > 0)` | 값의 범위 | Policy 운영 규칙 |
| INDEX | `ix_policy_effective` | `(effective_at DESC, change_seq DESC)` | 현재 버전 찾기 | F-RNT-01 |

요금 항목은 받은 그대로 두므로 비어 있을 수 있습니다. 비어 있는 버전으로 시작한 대여는 요금 항목 없이 끝나고 이상 건(요금 항목 없음)에서 MASTER가 버전을 지정합니다(D-RNT-141).

예약 취소(EV-POL-03)는 시행 시각이 지났는지 보지 않고 그 버전의 행을 지웁니다. 취소가 늦게 오면 시행 시각이 이미 지나 있을 수 있고, 남겨 두면 취소된 버전이 현재 버전이 됩니다. 통째로 바꿀 때(API-POL-19)는 받은 목록에 없으면서 현재 버전보다 늦게 시행하는 행을 지웁니다(D-RNT-180). 이미 대여가 고정한 값은 `rental`에 복사돼 있어 영향이 없습니다.

### 3.29 policy_sync

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `singleton_id` | smallint | N | 1 | 한 행만 두기 위한 고정값 | F-RNT-26 |
| `last_change_seq` | bigint | N | 0 | 마지막으로 반영한 변경 순서. 더 큰 것만 반영 | F-RNT-26 |
| `checked_at` | timestamptz | Y | 없음 | 원본과 마지막으로 비교한 시각. 1시간마다(안) | F-RNT-26 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_policy_sync` | `singleton_id` | 한 행 | D-RNT-116 |
| CHECK | `ck_psync_single` | `singleton_id = 1 AND last_change_seq >= 0` | 한 행만 허용 | D-RNT-116 |

이벤트 처리와 대조는 이 행을 `FOR UPDATE`로 잠근 뒤 `policy_copy`를 바꿉니다. 이벤트는 받은 순서가 `last_change_seq + 1`일 때만 반영하고, 같거나 작으면 버립니다. 건너뛰었으면 API-POL-19로 통째로 바꿉니다. 통째로 바꿀 때는 응답의 `lastChangeNo`가 `last_change_seq`보다 작으면 버립니다.

### 3.30 tenant_snapshot

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `singleton_id` | smallint | N | 1 | 한 행만 두기 위한 고정값 | F-RNT-01·28 |
| `current_status` | varchar(16) | N | 없음 | 적용 확정된 현재 상태 | F-RNT-01·28·29 |
| `is_rental_allowed` | boolean | N | 없음 | 현재 상태의 '대여 시작 가능' 판정값 | F-RNT-01 |
| `applied_no` | bigint | N | 없음 | 현재 적용 번호 | F-RNT-28 |
| `applied_at` | timestamptz | N | 없음 | 현재 상태가 적용된 시각 | F-RNT-28 |
| `latest_change_no` | bigint | N | 없음 | 예정 등록·교체·취소를 포함한 최신 변경 번호 | F-RNT-26·28 |
| `reservation_no` | bigint | Y | 없음 | 남은 예정의 예약 번호 | F-RNT-28 |
| `scheduled_status` | varchar(16) | Y | 없음 | 예정 상태 | F-RNT-01·28 |
| `is_scheduled_rental_allowed` | boolean | Y | 없음 | 예정 상태의 판정값 | F-RNT-01 |
| `scheduled_at` | timestamptz | Y | 없음 | 예정의 적용 시각. 지났으면 예정의 판정값으로 새 대여를 판정(D-RNT-55) | F-RNT-01·28 |
| `schedule_asked_at` | timestamptz | Y | 없음 | 적용 시각 뒤 5분(안)이 지나 tenant에 한 번 물은 시각(D-RNT-137) | F-RNT-28 |
| `notified_applied_no` | bigint | Y | 없음 | 대여 중 시민에게 운영 중지·종료를 알린 적용 번호(D-RNT-56) | F-RNT-28 |
| `cleanup_completed_at` | timestamptz | Y | 없음 | 정리 완료 시각. 하루 한 번 대조 때 Tenant F-TNT-14 응답으로 받음. 이 시각이 든 날짜가 대조 마감 날짜(D-RNT-144) | F-RNT-29·32 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_tenant_snapshot` | `singleton_id` | 지역 스키마에 한 행 | D-RNT-55 |
| CHECK | `ck_tenant_single` | `singleton_id = 1 AND current_status IN ('REGISTERED','READY','ACTIVE','PAUSED','ENDED') AND latest_change_no >= applied_no` | 한 행만 허용, 허용된 상태 | Tenant R-TNT-01 |
| CHECK | `ck_tenant_schedule` | `num_nonnulls(reservation_no, scheduled_status, is_scheduled_rental_allowed, scheduled_at) IN (0, 4) AND (scheduled_status IS NULL OR scheduled_status IN ('REGISTERED','READY','ACTIVE','PAUSED','ENDED')) AND (schedule_asked_at IS NULL OR scheduled_at IS NOT NULL)` | 예정의 네 값은 함께 있음 | D-RNT-137 |
| CHECK | `ck_tenant_cleanup` | `cleanup_completed_at IS NULL OR current_status = 'ENDED'` | 정리 완료는 운영 종료 뒤에만 | D-RNT-144 |

예정과 현재 상태를 한 트랜잭션의 두 갱신으로 따로 바꿉니다. 먼저 예정과 최신 변경 번호를 `UPDATE tenant_snapshot SET latest_change_no = :받은 번호, (예정 네 값) … WHERE latest_change_no < :받은 번호`로, 다음에 적용 확정이면 현재 상태를 `… SET applied_no = :현재 적용 번호, … WHERE applied_no < :현재 적용 번호`로 바꿉니다. 이 순서여야 `ck_tenant_single`의 `latest_change_no >= applied_no`를 어기지 않습니다. 다음 예정보다 늦게 온 적용 확정은 앞의 갱신이 0건이어도 뒤의 갱신으로 반영됩니다. 현재 상태는 적용 확정을 받았을 때만 바꾸고, 적용 시각이 지났다고 예정을 스스로 옮기지 않습니다(D-RNT-137). 저장 회신(EV-RNT-13)은 같은 트랜잭션에서 아웃박스에 넣습니다.

운영 중지·종료 알림은 `UPDATE … SET notified_applied_no = applied_no WHERE notified_applied_no IS DISTINCT FROM applied_no AND current_status IN ('PAUSED','ENDED')`가 1건인 pod만 대여 중 시민의 알림을 만듭니다.

사본이 아직 없으면 행이 없습니다. 그때만 tenant에 묻습니다(D-RNT-55). 처음 받은 이벤트가 적용 확정이 아니어도 그 이벤트의 현재 상태·적용 번호·적용 시각으로 행을 만듭니다. EV-TNT-02는 어느 변경에나 지금의 현재 상태를 담습니다.

저장 회신의 번호는 받은 변경의 번호입니다. 더 최신인 변경을 먼저 저장한 뒤 온 이벤트에는 `latest_change_no`가 아니라 그 이벤트의 번호로 답합니다. tenant가 번호가 같은 건만 확인으로 바꾸기 때문입니다(Tenant F-TNT-20). `cleanup_completed_at`은 두 번호가 같은 대조에서도 저장합니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `current_status / scheduled_status` | REGISTERED | 등록 대기 | Tenant R-TNT-01 |
| `current_status / scheduled_status` | READY | 준비 | Tenant R-TNT-01 |
| `current_status / scheduled_status` | ACTIVE | 활성 | Tenant R-TNT-01 |
| `current_status / scheduled_status` | PAUSED | 운영 중지 | Tenant R-TNT-01 |
| `current_status / scheduled_status` | ENDED | 운영 종료 | Tenant R-TNT-01 |

### 3.31 copy_sync_request

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `target_type` | varchar(10) | N | 없음 | 대상 종류 | F-RNT-01·03·06·07·24·25·26 |
| `target_id` | varchar(40) | N | 없음 | 대상 번호. 자전거 식별번호, 대여소 번호. 정책은 'POLICY' | F-RNT-01·03·06·07·24·25·26 |
| `requested_at` | timestamptz | N | 없음 | 마지막으로 원본에 물은 시각 | F-RNT-01·03·06·07·24·25·26 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_copy_sync_request` | `target_type, target_id` | 대상마다 한 행 | D-RNT-106·135 |
| CHECK | `ck_csync_type` | `target_type IN ('BIKE','STATION','POLICY')` | 허용된 대상 | D-RNT-135 |

`INSERT … ON CONFLICT (target_type, target_id) DO UPDATE SET requested_at = now() WHERE copy_sync_request.requested_at < now() - interval '10 minutes'`가 1건일 때만 원본에 묻습니다. 사본에 아직 없는 자전거와 대여소도 제한해야 해서 사본 테이블의 컬럼이 아니라 따로 둡니다.

### 3.32 copy_reconcile_log

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `log_id` | bigint | N | 자동 증가 | 기록 번호 | F-RNT-26 |
| `target_type` | varchar(10) | N | 없음 | 대조 대상 | F-RNT-26 |
| `reconcile_date` | date | N | 없음 | 대조 기준일(KST) | F-RNT-26 |
| `slot_no` | smallint | N | 0 | 그 날의 몇 번째 대조인지. 하루 한 번이면 0, 정책은 시(0~23) | F-RNT-26 |
| `started_at` | timestamptz | N | 없음 | 시작 시각 | F-RNT-26 |
| `finished_at` | timestamptz | Y | 없음 | 끝난 시각 | F-RNT-26 |
| `changed_count` | integer | Y | 없음 | 끝낸 대조에서 다시 받아 바꾼 건수. 운영 경보는 이 값이 아니라 버전을 비교한 건수로 정함 | F-RNT-26 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_copy_reconcile_log` | `log_id` | 기록 한 건 | D-RNT-116 |
| UNIQUE | `uq_recon_slot` | `(target_type, reconcile_date, slot_no)` | 같은 대조를 두 pod가 함께 돌지 않음 | D-RNT-116·140 |
| CHECK | `ck_recon_type` | `target_type IN ('BIKE','STATION','POLICY','TENANT') AND (finished_at IS NULL) = (changed_count IS NULL) AND (changed_count IS NULL OR changed_count >= 0)` | 허용된 대상. 끝난 대조에 건수가 있음 | D-RNT-116 |

대조는 이 행을 먼저 넣고 시작합니다. 넣지 못한 pod는 건너뜁니다. 원본이 응답하지 않았거나, 계약과 다른 값이 있었거나, 도중에 멈춘 대조는 `finished_at`이 빈 채 남습니다. 시작한 지 1시간(안)이 지나면 `started_at`을 바꾸는 갱신이 1건인 pod가 같은 행으로 다시 합니다(F-RNT-26 E2·E3). 대조는 큰 버전만 반영하므로 다시 돌려도 결과가 같습니다. `changed_count`는 끝낸 대조에서 바꾼 건수입니다. 다시 한 대조는 앞서 바꾼 것을 세지 않으므로 이 값으로 경보를 정하지 않습니다. 경보는 버전을 비교해 원본과 다른 건수가 기준을 넘으면 사본을 바꾸기 전에 요청합니다(D-RNT-116). 다시 해도 같은 경보가 되도록 원인 번호의 시작 시각에는 `created_at`을 씁니다. 그래서 `created_at`에는 처음의 `started_at`과 같은 값을 넣습니다. 마지막 `finished_at` 뒤에 끝내지 못한 첫 행의 `created_at`에서 3시간(안)이 지나면 대조 실패 경보를 요청합니다(F-RNT-26 E4). 그날 끝내지 못한 것은 다음 날 대조가 메웁니다.

정리 확인에 답한 뒤 바로 하는 지자체 상태 대조(F-RNT-29)는 실패했을 때만 행을 남깁니다. 그날의 마지막 `TENANT` 행이 이미 끝나 있으면 `slot_no`가 하나 큰 행을 `finished_at`이 빈 채로 넣습니다. 그날의 대조는 `slot_no`가 가장 큰 행으로 이어서 하므로, 위의 규칙대로 1시간(안) 뒤 다시 하고 3시간(안) 뒤 경보합니다. 끝난 행을 다시 열지 않습니다. 마지막으로 성공한 시각이 사라져, 전날 끝내지 못한 행부터 이어진 장애로 세기 때문입니다. 마지막 행이 끝나지 않았으면 그 행이 이어서 하므로 새로 넣지 않습니다. 성공하면 끝나지 않은 마지막 행을 닫습니다.

### 3.33 migrated_rental

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `history_id` | varchar(40) | N | 없음 | 이력 번호. '지자체 번호-UUIDv7' | F-RNT-11·35 |
| `legacy_org_id` | varchar(40) | N | 없음 | 기존 기관 식별값(`legacyOrgId`). 영문 대문자·숫자·밑줄 | F-RNT-35 |
| `legacy_rental_id` | varchar(80) | N | 없음 | 기존 대여 번호. API-RNT-44도 80자 이하로 받음(D-RNT-166) | F-RNT-35 |
| `user_id` | varchar(40) | Y | 없음 | 회원 번호. 탈퇴 확정 때 NULL | F-RNT-11·27·35 |
| `bike_no` | varchar(10) | N | 없음 | 자전거 식별번호 | F-RNT-35 |
| `rent_station_id` | varchar(40) | N | 없음 | 출발 대여소 | F-RNT-35 |
| `return_station_id` | varchar(40) | N | 없음 | 반납 대여소 | F-RNT-35 |
| `started_at` | timestamptz | N | 없음 | 대여 시각 | F-RNT-35 |
| `ended_at` | timestamptz | N | 없음 | 반납 시각 | F-RNT-35 |
| `end_reason` | varchar(30) | N | 없음 | 종료 사유. integration이 모두타의 다섯 코드로 바꿔 준 값 | F-RNT-35 |
| `legacy_fee` | integer | Y | 없음 | 기존 서비스의 요금. 보여 주기만 하고 미납·정산에 넣지 않음 | F-RNT-11·35 |
| `legacy_fee_unit` | varchar(10) | Y | 없음 | 그 요금의 단위. `KRW`만 받음(D-RNT-166) | F-RNT-11·35 |
| `content_hash` | varchar(64) | N | 없음 | 받은 내용의 해시. 같은 원본이 다른 내용으로 오면 거절 | F-RNT-35 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_migrated_rental` | `history_id` | 이관 대여 하나 | F-RNT-35 |
| UNIQUE | `uq_mig_origin` | `(legacy_org_id, legacy_rental_id)` | 같은 원본은 한 번만 저장. 지자체는 스키마로 정해짐 | D-RNT-147 |
| CHECK | `ck_mig_org` | `legacy_org_id ~ '^[A-Z0-9_]{1,40}$'` | 기존 기관 식별값 형식 | D-RNT-147 |
| CHECK | `ck_mig_values` | `(legacy_fee IS NULL) = (legacy_fee_unit IS NULL) AND (legacy_fee IS NULL OR legacy_fee >= 0) AND (legacy_fee_unit IS NULL OR legacy_fee_unit = 'KRW') AND ended_at >= started_at` | 요금과 단위는 함께 있고 단위는 KRW뿐이며 반납이 대여보다 뒤 | F-RNT-35, D-RNT-166 |
| CHECK | `ck_mig_reason` | `end_reason IN ('RETURNED','ADMIN_RETURN','THEFT_CONVERTED','THEFT_REPORTED','ADMIN_CLOSED')` | 허용된 종료 사유 | 0.3 |
| INDEX | `ix_mig_user` | `(user_id, started_at DESC)` | 지역 상세 조회 | F-RNT-11 |
| INDEX | `ix_mig_started` | `(started_at DESC)` | 관리자 대여·반납 내역 | F-RNT-12, D-RNT-215 |

대여 요청·대여와 따로 둡니다. 자전거 이용 상태, 재고, 대여 확정·요금 확정·대여 종료 이벤트와 날짜별 집계에 잡히지 않습니다. 저장한 트랜잭션에서 이관 대여 저장(EV-RNT-12)만 아웃박스에 넣습니다.

자전거와 대여소에 FK를 걸지 않았습니다. 저장할 때 사본에 있는지만 확인하고, 없으면 보류로 답하고 아무것도 남기지 않습니다(F-RNT-35 E3).

### 3.34 migration_request

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `reflect_request_id` | varchar(40) | N | 없음 | integration의 반영 요청 번호 | F-RNT-35 |
| `outcome` | varchar(10) | N | 없음 | 확정한 결과 | F-RNT-35 |
| `history_id` | varchar(40) | Y | 없음 | 저장했거나 연결한 이관 대여의 이력 번호 | F-RNT-35 |
| `reject_reason` | varchar(20) | Y | 없음 | 거절 사유 | F-RNT-35 |
| `content_hash` | varchar(64) | N | 없음 | 받은 내용의 해시. 같은 번호가 다른 내용으로 오면 거절 | F-RNT-35 |
| `received_at` | timestamptz | N | 없음 | 받은 시각 | F-RNT-35 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_migration_request` | `reflect_request_id` | 같은 반영 요청 번호는 처음 결과를 돌려줌 | D-RNT-147 |
| FK | `fk_migreq_rental` | `history_id → migrated_rental(history_id)` | 이관 대여 | D-RNT-157 |
| UNIQUE | `uq_migreq_saved` | `(history_id) WHERE outcome = 'SAVED'` | 이관 대여를 저장한 요청은 하나 | D-RNT-147 |
| CHECK | `ck_migreq_outcome` | `outcome IN ('SAVED','LINKED','REJECTED') AND (outcome = 'REJECTED') = (history_id IS NULL) AND (outcome = 'REJECTED') = (reject_reason IS NOT NULL) AND (reject_reason IS NULL OR reject_reason IN ('WITHDRAWN'))` | 저장·연결에는 이력 번호가, 거절에는 사유가 있음 | D-RNT-157·158 |
| INDEX | `ix_migreq_history` | `(history_id)` | 이관 대여에 연결된 번호 | D-RNT-157 |

저장 결과 조회는 이 테이블을 번호 목록으로 읽습니다. 행이 없을 때만 '없음'입니다(D-RNT-149). 내용 충돌(E1)과 보류(E3)는 확정 결과가 아니라서 남기지 않습니다.

두 테이블의 해시는 같은 값으로 만듭니다. 회원 번호, 기존 기관 식별값, 기존 대여 번호, 자전거, 출발 대여소, 반납 대여소, 대여 시각, 반납 시각, 종료 사유, 기존 요금, 요금 단위를 이 순서로 줄바꿈(LF)으로 이어 만든 SHA-256의 16진 소문자 64자입니다. 없는 값은 빈 값이고, 시각은 UTC로 바꿔 마이크로초로 반올림합니다(D-RNT-195와 같음). 반영 요청 번호는 넣지 않습니다. 넣으면 같은 원본이 다른 번호로 왔을 때 내용이 다르다고 봅니다.

내용이 같은 요청은 회원 번호도 같아 3.35의 회원별 잠금에서 차례로 처리됩니다. 그래서 같은 번호나 같은 원본이 동시에 와 행을 넣지 못했으면 내용이 다른 것이고, E1로 거절합니다.

확정 결과를 찾는 것이 탈퇴 판정보다 먼저입니다. 행이 있으면 탈퇴한 회원의 요청이라도 처음 결과를 그대로 돌려줍니다(D-RNT-147).

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `outcome` | SAVED | 이 번호로 이관 대여를 저장 | F-RNT-35 |
| `outcome` | LINKED | 원본이 같아 처음 저장한 건에 연결. 저장 결과 조회에서 같은 이력 번호와 값을 답함 | D-RNT-157 |
| `outcome` | REJECTED | 최종 거절. 대여 내용은 저장하지 않음 | D-RNT-158 |
| `reject_reason` | WITHDRAWN | 탈퇴 확정 | D-RNT-158 |

### 3.35 withdrawal_done

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `user_id` | varchar(40) | N | 없음 | 회원 번호 | F-RNT-27·35 |
| `withdrawal_request_id` | varchar(40) | N | 없음 | 탈퇴 요청 번호 | F-RNT-27 |
| `confirmed_at` | timestamptz | N | 없음 | 탈퇴가 확정된 시각(EV-ACC-04) | F-RNT-27 |
| `cleaned_at` | timestamptz | Y | 없음 | 이 지역의 본인 조회 연결과 개인정보 정리를 마친 시각 | F-RNT-27 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_withdrawal_done` | `user_id, withdrawal_request_id` | 같은 탈퇴 확정은 한 번만 처리 | D-RNT-35 |
| INDEX | `ix_wdone_pending` | `(confirmed_at) WHERE cleaned_at IS NULL` | 정리하다 멈춘 건 이어 하기 | D-RNT-35 |

탈퇴 확정을 받으면 이 행을 넣고 같은 트랜잭션에서 그 회원의 `rent_ticket` 행을 먼저 지운 뒤 `user_id`를 NULL로 바꿉니다(`rent_request`, `rental`, `user_report`, `signature_mismatch_report`, `migrated_rental`, D-RNT-206). 시도권을 나중에 지우면 안 됩니다. 승인은 시도권을 바꾼 뒤 대여 요청을 넣으므로(3.1), 시도권을 먼저 지워야 진행 중인 승인이 끝나기를 기다렸다가 그 승인이 넣은 대여 요청까지 볼 수 있습니다. 대여와 요금 기록은 보존 기간까지 남습니다. 이미 있는 행이면 아무것도 하지 않습니다.

이관 대여 저장(F-RNT-35)은 확정 결과가 없는 요청에만 이 테이블에서 회원이 탈퇴했는지 확인합니다. 지역에는 회원마다 하나인 행이 없으므로, 저장과 탈퇴 확정은 먼저 회원 번호로 트랜잭션 advisory 잠금(`pg_advisory_xact_lock`)을 잡아 차례로 처리합니다. 잡지 않으면 동시에 온 저장이 확정을 못 본 채 회원 번호를 남길 수 있습니다. 회원 번호만 남기는 것이라 개인정보 정리와 부딪히지 않습니다.

### 중앙 rental

중앙 테이블에는 지자체별 데이터에 `tenant_id`를 둡니다. 번호는 3.35에서 이어집니다.

### 3.36 user_slot

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `user_id` | varchar(40) | N | 없음 | 회원 번호 | F-RNT-27·33 |
| `slot_status` | varchar(16) | N | 'EMPTY' | 자리 상태 | F-RNT-27·33 |
| `tenant_id` | varchar(3) | Y | 없음 | 자리를 차지한 지자체 번호 | F-RNT-10·33 |
| `rent_request_id` | varchar(40) | Y | 없음 | 자리를 차지한 대여 요청 번호(= 대여 번호) | F-RNT-10·33 |
| `slot_seq` | integer | N | 0 | 자리를 잡은 자리 차수. 첫 자리 잡기는 0. 이보다 앞 차수의 해제는 자리를 비우지 않음(D-RNT-211) | F-RNT-33 |
| `occupied_at` | timestamptz | Y | 없음 | 자리에 들어온 시각 | F-RNT-33 |
| `withdrawal_request_id` | varchar(40) | Y | 없음 | 자리를 잠근 탈퇴 요청 번호 | F-RNT-27 |
| `withdrawal_accepted_at` | timestamptz | Y | 없음 | 그 탈퇴의 접수 시각. 더 이른 접수의 잠금만 덮음 | F-RNT-27 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_user_slot` | `user_id` | 이용자당 한 행. 자리 잡기·해제·탈퇴 잠금이 모두 이 행의 조건부 갱신 | NF-RNT-03, 부록 B.1 |
| UNIQUE | `uq_slot_request` | `(rent_request_id) WHERE rent_request_id IS NOT NULL` | 대여 요청 하나가 두 자리를 차지하지 않음 | D-RNT-123 |
| CHECK | `ck_slot_status` | `slot_status IN ('EMPTY','OCCUPIED','WITHDRAW_LOCKED')` | 허용된 상태만 저장 | 0.3 |
| CHECK | `ck_slot_occupied` | `(slot_status = 'OCCUPIED') = (rent_request_id IS NOT NULL) AND num_nonnulls(tenant_id, rent_request_id, occupied_at) IN (0, 3) AND slot_seq >= 0 AND (slot_status = 'OCCUPIED' OR slot_seq = 0)` | 대여 요청·대여가 차지했을 때만 지자체, 번호, 차수가 있음 | D-RNT-131·211 |
| CHECK | `ck_slot_withdraw` | `(slot_status = 'WITHDRAW_LOCKED') = (withdrawal_request_id IS NOT NULL) AND (withdrawal_request_id IS NULL) = (withdrawal_accepted_at IS NULL)` | 탈퇴 잠금일 때만 탈퇴 요청 번호가 있음 | D-RNT-72 |
| CHECK | `ck_slot_tenant` | `tenant_id IS NULL OR tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |

자리 잡기, 다시 잡기, 해제는 모두 `INSERT … ON CONFLICT DO NOTHING`으로 행을 만들고 `SELECT … FOR UPDATE`로 그 행을 잡은 뒤, **다음 문장에서** 해제 기록과 막는 요금을 확인합니다(D-RNT-211). 한 문장에서 잠금을 기다리며 함께 확인하면, READ COMMITTED에서는 기다리는 동안 커밋된 `slot_release` 행이 보이지 않습니다. 그러면 방금 해제한 번호로 자리를 채우고, 해제 기록이 이미 있어 다시 보낸 해제도 그 자리를 비우지 못합니다(PostgreSQL 16에서 확인).

자리 잡기: `UPDATE user_slot SET slot_status = 'OCCUPIED', tenant_id = ?, rent_request_id = ?, … WHERE user_id = ? AND slot_status = 'EMPTY' AND NOT EXISTS (그 회원의 막는 요금) AND NOT EXISTS (그 번호의 해제 기록)`. 0건이면 자리에 든 값을 읽어 같은 번호면 처음 결과를, 아니면 거절 사유를 돌려줍니다. 자리 다시 잡기는 요금을 보지 않고 `UPDATE user_slot SET slot_status = 'OCCUPIED', slot_seq = GREATEST(slot_seq, :차수), … WHERE user_id = ? AND (slot_status = 'EMPTY' OR rent_request_id = :번호) AND NOT EXISTS (그 번호의 slot_seq >= :차수인 해제 기록)`으로 채웁니다. 같은 번호가 들어 있을 때도 차수를 올려, 늦게 온 앞 차수의 해제가 자리를 비우지 않게 합니다.

자리 해제: `UPDATE … SET slot_status = 'EMPTY', slot_seq = 0, … WHERE user_id = ? AND rent_request_id = :번호 AND slot_seq <= :차수`. 0건이어도 `slot_release`에는 남깁니다. 탈퇴가 확정된 회원이면 남기지 않습니다(3.37). 탈퇴 잠금: `WHERE user_id = ? AND (slot_status = 'EMPTY' OR (slot_status = 'WITHDRAW_LOCKED' AND withdrawal_accepted_at < :접수 시각)) AND NOT EXISTS (그 회원의 막는 요금)`. 행이 없으면 자리 잡기처럼 빈 자리를 먼저 만듭니다.

자리 해제와 요금 등록은 한 트랜잭션(EV-RNT-11 하나)으로 처리해, 자리가 비는 순간에는 요금이 이미 걸려 있게 합니다(D-RNT-125).

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `slot_status` | EMPTY | 비어 있음 | 0.3 |
| `slot_status` | OCCUPIED | 대여 요청·대여가 차지 | 0.3 |
| `slot_status` | WITHDRAW_LOCKED | 탈퇴 잠금. 탈퇴 확정 뒤에도 보존 기간까지 유지 | D-RNT-35 |

### 3.37 slot_release

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `rent_request_id` | varchar(40) | N | 없음 | 해제한 대여 요청 번호 | F-RNT-33 |
| `slot_seq` | integer | N | 없음 | 해제의 자리 차수. 이 차수까지 잡은 자리를 비움(D-RNT-211) | F-RNT-33 |
| `user_id` | varchar(40) | N | 없음 | 회원 번호 | F-RNT-33 |
| `tenant_id` | varchar(3) | N | 없음 | 지자체 번호 | F-RNT-33 |
| `release_reason` | varchar(20) | N | 없음 | 해제 사유 | F-RNT-33 |
| `fee_revision` | integer | Y | 없음 | 대여 종료면 최초 해제에 담긴 확정 차수. 미확정이면 NULL | F-RNT-33 |
| `fee_amount` | integer | Y | 없음 | 그 확정 요금(원) | F-RNT-33 |
| `was_occupied` | boolean | N | 없음 | 해제 때 그 번호가 자리에 있었는지. 없었어도 기록함(E4) | F-RNT-33 |
| `released_at` | timestamptz | N | 없음 | 처음 해제를 처리한 시각 | F-RNT-33 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_slot_release` | `rent_request_id, slot_seq` | 같은 해제가 다시 와도 한 건. 차수가 다른 해제는 따로 처리 | D-RNT-126·132·211 |
| CHECK | `ck_release_reason` | `release_reason IN ('RENTAL_ENDED','REQUEST_FAILED','REPORT_RELEASED')` | 허용된 해제 사유 | EV-RNT-11 |
| CHECK | `ck_release_fee` | `(fee_revision IS NULL) = (fee_amount IS NULL) AND (fee_revision IS NULL OR (fee_revision >= 1 AND fee_amount >= 0 AND release_reason = 'RENTAL_ENDED'))` | 요금과 차수는 함께 있고 대여 종료에만 | D-RNT-125 |
| CHECK | `ck_release_seq` | `slot_seq >= 0` | 차수의 범위 | D-RNT-211 |
| CHECK | `ck_release_tenant` | `tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |
| INDEX | `ix_release_user` | `(user_id, released_at DESC)` | 이용자의 해제 이력. 탈퇴 확정 때 삭제 | F-RNT-27·33 |

자리 해제(EV-RNT-11)는 `user_slot` 행을 잡은 뒤(3.36) `INSERT … ON CONFLICT DO NOTHING`이 1건일 때만 자리 비우기와 반영 대기 요금 등록을 합니다. 끝난 대여의 해제를 다시 보낸 것은 차수가 같아 0건이고 아무것도 바꾸지 않습니다. 실패했거나 신고로 비운 대여 요청의 해제를 다시 보낸 것은 차수가 올라 1건이지만, 요금이 없고 그 번호가 자리에 없으면 기록만 남습니다.

자리 잡기는 그 대여 요청 번호의 행이 하나라도 있으면 거절합니다. 실패를 확정하고 보낸 해제가 자리 잡기보다 먼저 온 경우입니다(F-RNT-33 E2). 자리 다시 잡기는 그 번호의 `slot_seq`가 요청한 차수 이상인 행이 있으면 거절합니다. 응답이 없던 호출이 뒤 차수의 해제보다 늦게 처리된 경우입니다. 채우면 그 해제는 이미 처리했으므로 자리를 비울 수 없습니다(F-RNT-33 E8, D-RNT-211).

탈퇴 확정(EV-ACC-04)은 그 회원의 행을 모두 지웁니다. 회원 번호와 대여 요청 번호가 함께 있어, 남기면 회원 번호를 지운 이용 내역을 다시 회원과 이을 수 있기 때문입니다(D-RNT-206). 지워도 자리는 탈퇴 잠금으로 남아 자리 잡기와 다시 잡기를 모두 거절합니다. 자리 해제는 `user_slot` 행을 잠근 뒤 `withdrawal_lock`에서 탈퇴 확정을 확인하고, 확정됐으면 이 행과 반영 대기 요금을 넣지 않습니다. 넣으면 지운 연결이 다시 생깁니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `release_reason` | RENTAL_ENDED | 대여 종료 | S3 |
| `release_reason` | REQUEST_FAILED | 대여 요청 실패 확정 | R-RNT-08 |
| `release_reason` | REPORT_RELEASED | 해제 대기 중 잠금 해제 실패 신고. 그 요청의 자리를 다시 잡으려 했지만 확정하지 못했을 때와 유실 복구 때도 같음 | F-RNT-05·08·16 |

### 3.38 rental_fee_state

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `rental_id` | varchar(40) | N | 없음 | 대여 번호 | F-RNT-22·33 |
| `tenant_id` | varchar(3) | N | 없음 | 지자체 번호. 대여 번호 앞 3자리 | F-RNT-33 |
| `user_id` | varchar(40) | Y | 없음 | 회원 번호. 반영 완료만 먼저 받은 모르는 대여는 NULL(E6) | F-RNT-33 |
| `first_amount` | integer | Y | 없음 | 첫 확정(차수 1)의 요금(원). 받기 전에는 NULL | F-RNT-33 |
| `is_blocking` | boolean | N | false | 이 대여가 새 대여를 막는지. 차수 1이 0원보다 크고 반영 전일 때만 참 | F-RNT-01·27·33 |
| `applied_revision` | integer | Y | 없음 | billing이 반영 완료를 알린 가장 큰 차수. 최종 거절은 기록하지 않음 | F-RNT-22·33 |
| `registered_at` | timestamptz | Y | 없음 | 막기를 건 시각 | F-RNT-33 |
| `cleared_at` | timestamptz | Y | 없음 | 막기를 푼 시각 | F-RNT-33 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_rental_fee_state` | `rental_id` | 대여당 한 행. 요금과 반영 완료가 어느 순서로 와도 결과가 같음 | D-RNT-126 |
| CHECK | `ck_feestate_block` | `NOT is_blocking OR (user_id IS NOT NULL AND first_amount IS NOT NULL AND first_amount > 0 AND applied_revision IS NULL AND registered_at IS NOT NULL)` | 막는 요금은 0원보다 큰 첫 확정이고 반영 전 | D-RNT-113 |
| CHECK | `ck_feestate_values` | `(first_amount IS NULL OR first_amount >= 0) AND (applied_revision IS NULL OR applied_revision >= 1) AND (cleared_at IS NULL OR registered_at IS NOT NULL)` | 값의 범위 | D-RNT-113 |
| CHECK | `ck_feestate_tenant` | `tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |
| INDEX | `ix_feestate_user` | `(user_id) WHERE is_blocking` | 이용자에게 막는 요금이 있는지 확인. 대여 가능 조회, 자리 잡기, 탈퇴 잠금 | F-RNT-27·33 |
| INDEX | `ix_feestate_unlink` | `(user_id) WHERE user_id IS NOT NULL` | 탈퇴 확정 때 그 회원의 행에서 회원 번호를 지움 | F-RNT-27, D-RNT-206 |

요금 등록(자리 해제의 차수 1, 또는 미뤘던 첫 확정의 EV-RNT-02): `INSERT … (is_blocking = first_amount > 0) ON CONFLICT (rental_id) DO UPDATE SET user_id = …, first_amount = …, is_blocking = (EXCLUDED.first_amount > 0 AND rental_fee_state.applied_revision IS NULL), … WHERE rental_fee_state.first_amount IS NULL`. 반영 완료가 먼저 와 있으면 막지 않습니다(E5). 차수 2 이상은 이 테이블을 바꾸지 않습니다(D-RNT-113). `userId`가 null인 첫 확정(탈퇴 확정)도 이 테이블을 바꾸지 않습니다. 막을 회원이 없고, 넣으면 `ck_feestate_block`에 걸립니다(D-RNT-184). 탈퇴 확정 전에 보낸 첫 확정이 늦게 와 `userId`가 있어도, `user_slot` 행을 잠근 뒤 `withdrawal_lock`에서 탈퇴 확정을 확인해 확정됐으면 바꾸지 않습니다(D-RNT-206).

탈퇴 확정(EV-ACC-04)은 그 회원의 행에서 `user_id`를 NULL로 바꿉니다. 탈퇴를 잠근 뒤 미뤘던 첫 확정이 와서 막고 있던 행은 `is_blocking`을 거짓으로 바꾸고 `cleared_at`을 채웁니다. 막을 회원이 없고, 탈퇴 잠금이 남아 새 대여는 계속 거절됩니다(D-RNT-206).

반영 완료(EV-BIL-01): `INSERT … (applied_revision) ON CONFLICT DO UPDATE SET applied_revision = GREATEST(…), is_blocking = false, cleared_at = …`. 어느 차수든 막기를 풉니다. 최종 거절은 아무것도 바꾸지 않습니다(D-RNT-74).

### 3.39 withdrawal_lock

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `user_id` | varchar(40) | N | 없음 | 회원 번호 | F-RNT-27 |
| `withdrawal_request_id` | varchar(40) | N | 없음 | 탈퇴 요청 번호. account가 발급 | F-RNT-27 |
| `status` | varchar(10) | N | 없음 | 상태 | F-RNT-27·34 |
| `accepted_at` | timestamptz | Y | 없음 | 탈퇴 접수 시각. 해제가 잠금보다 먼저 온 행은 NULL | F-RNT-27 |
| `closed_at` | timestamptz | Y | 없음 | 해제되거나 확정된 시각 | F-RNT-27 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_withdrawal_lock` | `user_id, withdrawal_request_id` | 같은 잠금 요청은 한 번만 처리. 해제된 요청 번호의 늦은 잠금을 거절 | D-RNT-72 |
| UNIQUE | `uq_wlock_active` | `(user_id) WHERE status = 'LOCKED'` | 회원당 걸려 있는 잠금 하나 | D-RNT-72 |
| CHECK | `ck_wlock_status` | `status IN ('LOCKED','RELEASED','CONFIRMED') AND (status = 'LOCKED') = (closed_at IS NULL) AND (status = 'RELEASED' OR accepted_at IS NOT NULL)` | 걸려 있을 때만 종료 시각이 빔 | D-RNT-72 |
| INDEX | `ix_wlock_confirmed` | `(user_id) WHERE status = 'CONFIRMED'` | 탈퇴가 확정된 회원인지 확인. 그 뒤의 이관 대여 저장을 넣지 않음 | F-RNT-34 E3 |

잠금·해제·확정은 3.40의 순서대로 `user_slot` 행을 먼저 잡습니다. 대여 중이거나 막는 요금이 있으면 아무 행도 바꾸지 않고 거절합니다. 잠글 때는 이 행을 넣고 같은 트랜잭션에서 자리를 탈퇴 잠금으로 바꿉니다. 그 회원의 다른 행 가운데 `accepted_at`이 같거나 더 늦은 것이 있으면 이미 끝난 요청으로 거절하고, 없으면 앞 요청의 `LOCKED` 행을 `RELEASED`로 닫고 바꿉니다(D-RNT-205). 해제는 `status = 'LOCKED'` 조건으로 바꾸고 자리를 비웁니다. 확정할 `LOCKED` 행이 없으면 되돌리고 오류로 끝냅니다(D-RNT-207).

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `status` | LOCKED | 잠금 | F-RNT-27 |
| `status` | RELEASED | 해제(EV-ACC-03). 해제가 먼저 오면 이 값으로 먼저 넣음. 나중에 접수한 새 요청이 잠글 때 앞 요청도 이 값으로 닫음 | D-RNT-72·205 |
| `status` | CONFIRMED | 탈퇴 확정(EV-ACC-04). 자리의 잠금은 보존 기간까지 유지 | D-RNT-35 |

### 3.40 ride_history

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `ride_id` | varchar(40) | N | 없음 | 대여 번호 또는 이관 대여의 이력 번호. 앞 3자리는 지자체 번호 | F-RNT-11·34 |
| `tenant_id` | varchar(3) | N | 없음 | 지자체 번호. 철거 뒤에는 이전 지자체 번호로 남음 | F-RNT-11·34 |
| `user_id` | varchar(40) | Y | 없음 | 회원 번호. 요금만 먼저 받은 행과 탈퇴로 연결을 끊은 행은 NULL | F-RNT-11·34 |
| `bike_no` | varchar(10) | Y | 없음 | 자전거 식별번호 | F-RNT-11·34 |
| `started_at` | timestamptz | Y | 없음 | 시작 시각 | F-RNT-11·34 |
| `due_at` | timestamptz | Y | 없음 | 반납 예정 시각. 대여 종료(EV-RNT-03)나 철거 전 보존으로 받음. 이관 대여와 요금만 먼저 받은 행은 NULL(D-RNT-169) | F-RNT-12·34 |
| `ended_at` | timestamptz | Y | 없음 | 종료 시각. 최신 차수의 값 | F-RNT-11·34 |
| `rent_station_id` | varchar(40) | Y | 없음 | 대여 대여소 | F-RNT-11·34 |
| `return_station_id` | varchar(40) | Y | 없음 | 반납 대여소 | F-RNT-11·34 |
| `rent_station_name` | text | Y | 없음 | 철거 전 보존 때 받은 대여 대여소 이름. station 원본과 같이 길이 제한 없이 원문 그대로 둠(D-RNT-167). 철거 뒤에는 station에 물을 수 없음 | F-RNT-34 |
| `return_station_name` | text | Y | 없음 | 철거 전 보존 때 받은 반납 대여소 이름. 원문 그대로(D-RNT-167) | F-RNT-34 |
| `end_reason` | varchar(30) | Y | 없음 | 종료 사유. 최신 차수의 값 | F-RNT-11·34 |
| `is_late_return` | boolean | Y | 없음 | 철거 전 보존 때 받은 늦은 반납 표시. 보존 전의 행과 이관 대여는 NULL(D-RNT-214) | F-RNT-12·34 |
| `fee_revision` | integer | Y | 없음 | 반영한 확정 차수. 요금 미확정이면 NULL | F-RNT-11·34 |
| `fee_amount` | integer | Y | 없음 | 확정 요금(원). 이관 대여는 기존 서비스의 요금 | F-RNT-11·34 |
| `legacy_fee_unit` | varchar(10) | Y | 없음 | 이관 대여의 기존 요금 단위. 지역 rental이 `KRW`만 받아 저장한 값을 그대로 옮김(D-RNT-166). 화면에는 구분 없이 보여 줌(D-RNT-129) | F-RNT-11·34 |
| `is_end_received` | boolean | N | false | 대여 종료, 이관 대여 저장, 철거 전 상세 보존 가운데 하나로 내역을 받았는지. 요금만 먼저 온 행은 거짓이고 목록에 보이지 않음 | F-RNT-34 |
| `is_detail_preserved` | boolean | N | false | 철거 전 상세 보존으로 지역의 상세를 넘겨받았는지 | F-RNT-34 |
| `retention_until` | timestamptz | Y | 없음 | 원본에서 승계한 보존 만료 시각. 복사나 재전송으로 늘리지 않음(D-RNT-153) | F-RNT-34 |
| `unlinked_at` | timestamptz | Y | 없음 | 탈퇴 확정으로 본인 조회 연결을 끊은 시각 | F-RNT-34 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_ride_history` | `ride_id` | 같은 번호의 대여 종료·이관 대여·철거 전 재전송을 한 건으로 합침 | F-RNT-34 E1 |
| CHECK | `ck_ride_end` | `NOT is_end_received OR (started_at IS NOT NULL AND ended_at IS NOT NULL AND end_reason IS NOT NULL AND bike_no IS NOT NULL AND ended_at >= started_at)` | 종료를 받은 행에는 내역 값이 있음 | F-RNT-34 |
| CHECK | `ck_ride_due` | `due_at IS NULL OR (started_at IS NOT NULL AND due_at > started_at)` | 반납 예정 시각은 시작 시각 뒤 | D-RNT-169 |
| CHECK | `ck_ride_fee` | `(fee_revision IS NULL OR fee_revision >= 1) AND (fee_amount IS NULL OR fee_amount >= 0) AND (legacy_fee_unit IS NULL OR (fee_amount IS NOT NULL AND fee_revision IS NULL)) AND (fee_revision IS NULL OR fee_amount IS NOT NULL)` | 차수가 있으면 요금이 있고, 이관 대여의 요금에는 차수가 없음 | D-RNT-129 |
| CHECK | `ck_ride_id` | `left(ride_id, 3) = tenant_id` | 번호 앞자리와 지자체 번호가 같음 | D-RNT-68 |
| CHECK | `ck_ride_tenant` | `tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |
| INDEX | `ix_ride_user` | `(user_id, started_at DESC) WHERE is_end_received` | 시민의 이용 내역 목록(기본 3개월, 한 번에 최대 1년, 20건(안)씩) | F-RNT-11, D-RNT-38 |
| INDEX | `ix_ride_tenant` | `(tenant_id, started_at DESC) WHERE is_detail_preserved` | 철거된 지자체의 관리자 대여·반납 내역 조회 | F-RNT-12, D-RNT-59 |
| INDEX | `ix_ride_retention` | `(retention_until) WHERE retention_until IS NOT NULL` | 보존 만료 정리 | D-RNT-153 |

대여 종료(EV-RNT-03): `INSERT … ON CONFLICT (ride_id) DO UPDATE SET (내역 값) … WHERE NOT ride_history.is_end_received`. 먼저 받은 요금 값은 건드리지 않고, `fee_revision`이 있으면 종료 사유·종료 시각·반납 대여소도 먼저 받은 값을 둡니다. '정정' 표시가 있으면 이 문장을 실행하지 않습니다. 이벤트의 순서가 바뀌어 최초 종료보다 먼저 올 수 있고, 바뀐 내용은 요금 확정·정정(EV-RNT-02)이 반영합니다(D-RNT-102).

요금 확정·정정(EV-RNT-02): `INSERT … ON CONFLICT DO UPDATE SET fee_revision = …, fee_amount = …, end_reason = …, ended_at = …, return_station_id = … WHERE ride_history.fee_revision IS NULL OR ride_history.fee_revision < EXCLUDED.fee_revision`. 대여 종료보다 먼저 오면 요금만 든 행이 생깁니다(E2). `user_id`는 바꾸지 않으므로, 탈퇴로 연결을 끊은 행은 끊긴 채로 요금만 바뀝니다(D-RNT-184).

철거 전 보존도 같은 키로 합칩니다. 최신 차수를 유지하고 `is_detail_preserved`와 대여소 이름, 늦은 반납 표시, 비어 있던 반납 예정 시각, 보존 만료 시각을 채웁니다. 새로 넣는 행과 요금만 먼저 받은 행은 내역 값도 채우고 `is_end_received`를 참으로 둡니다. 거짓이면 시민의 이용 내역 목록에 나오지 않습니다. 이관 대여와 미확정의 차수 0은 NULL로 저장합니다(`ck_ride_fee`). 이벤트는 다시 보내지 않습니다.

철거 전 보존의 회원 연결(D-RNT-202)은 아래와 같습니다. 이 뒤에는 `user_id`가 있거나 `unlinked_at`이 있습니다. 둘 다 NULL인 행은 요금만 먼저 받고 아직 보존하지 않은 것이라, 인수 검증(3.43)에서 불일치로 셉니다.

| 받은 회원 번호 | `unlinked_at` | 처리 |
|---|---|---|
| 있음. 탈퇴가 확정되지 않음 | NULL | `user_id`가 NULL이면 채움 |
| 있음. 탈퇴가 확정됨(`withdrawal_lock.status = 'CONFIRMED'`) | NULL | `user_id`가 남아 있어도 NULL로 바꾸고 `unlinked_at`에 저장 시각을 넣음 |
| 없음 | NULL | 위와 같음. 지역은 탈퇴 확정 때만 회원 번호를 지우므로 탈퇴로 봄 |
| 상관없음 | 있음 | 둘 다 그대로 둠. 다시 연결하지 않음 |

탈퇴 확정(EV-ACC-04)은 그 회원의 행에서 `user_id`를 NULL로 바꾸고 `unlinked_at`을 채웁니다. 행은 보존 만료까지 남습니다. 그 뒤에 온 대여 종료(EV-RNT-03)는 `user_id`를 NULL로 두고 `unlinked_at`에 저장 시각을 넣습니다(D-RNT-206). 이관 대여 저장(EV-RNT-12)은 넣지 않습니다(F-RNT-34 E3).

**회원 번호 저장과 탈퇴 확정의 순서(D-RNT-202).** 둘이 겹치면 저장은 탈퇴 확정을 보지 못하고 탈퇴 확정은 새 행을 보지 못해, 탈퇴한 회원의 번호가 남을 수 있습니다. 탈퇴 확정이 인수 검증보다 늦게 커밋되면 인수 검증도 이 행을 찾지 못합니다. 그래서 회원마다 한 행인 `user_slot`을 먼저 잠가 차례로 처리합니다.

| 처리 | 순서 |
|---|---|
| 철거 전 보존(API-RNT-52) | 지자체의 advisory 잠금(3.43)을 먼저 잡고, `user_slot` 행을 `SELECT … FOR KEY SHARE`로 잡은 뒤 `withdrawal_lock`에서 탈퇴 확정을 확인하고 저장. 한 묶음에 회원이 여럿이므로 회원 번호 순서로 잡음 |
| 대여 종료(EV-RNT-03), 이관 대여 저장(EV-RNT-12) | `user_slot` 행을 `SELECT … FOR UPDATE`로 잡은 뒤 `withdrawal_lock`에서 탈퇴 확정을 확인하고 저장 |
| 탈퇴 잠금(API-RNT-51), 해제(EV-ACC-03), 확정(EV-ACC-04) | `user_slot` 행을 `SELECT … FOR UPDATE`로 잡은 뒤 `withdrawal_lock`을 바꿈(3.39). 확정은 `ride_history`, `slot_release`, `rental_fee_state`도 바꿈 |

행이 없으면 모두 자리 잡기(3.36)처럼 빈 자리를 먼저 만듭니다. 나중에 잡은 쪽은 앞 트랜잭션이 커밋한 결과를 봅니다. 잠금을 잡은 뒤의 조회와 갱신은 별도 문장이어야 하고, 격리 수준은 기본값(READ COMMITTED)입니다. `FOR KEY SHARE`끼리는 서로 막지 않지만 자리 잡기와 해제가 쓰는 `FOR UPDATE`(3.36)와는 함께 잡을 수 없습니다. 그래서 다른 지역에서 대여하려는 회원은 자기가 든 보존 묶음이 커밋될 때까지 기다립니다. 묶음마다 커밋하며, PostgreSQL 16의 시험 DB에서 500건 한 묶음이 0.1초쯤 걸려(12/30) 자리 잡기의 제한 시간 1초(안)를 넘기지 않습니다. 대여 종료와 이관 대여 저장은 한 번에 한 회원만 짧게 잡으므로 `FOR UPDATE`를 씁니다.

종료한 지 1년이 지났다고 행을 지우거나 값을 비우지 않습니다. 시민 목록에서 1년이 지난 대여는 `fee_amount`가 1 이상이고 `ended_at`부터 5년이 지나지 않은 행만 조회 조건으로 고르고, 자전거·대여소·종료 사유는 응답에서 비웁니다. 1년이 지나지 않은 대여에는 이 조건을 걸지 않습니다(D-RNT-197).

### 3.41 ride_fee_history

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `ride_id` | varchar(40) | N | 없음 | 대여 번호 | F-RNT-34 |
| `revision` | integer | N | 없음 | 확정 차수 | F-RNT-34 |
| `amount` | integer | N | 없음 | 그 차수의 확정 요금(원) | F-RNT-34 |
| `end_reason` | varchar(30) | N | 없음 | 그 차수의 종료 사유 | F-RNT-34 |
| `ended_at` | timestamptz | N | 없음 | 그 차수의 종료 시각 | F-RNT-34 |
| `correction_cause` | varchar(30) | Y | 없음 | 정정 원인 | F-RNT-34 |
| `confirmed_at` | timestamptz | N | 없음 | 확정한 시각 | F-RNT-34 |
| `billing_result` | varchar(10) | Y | 없음 | billing 처리 결과 | F-RNT-34 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_ride_fee_history` | `ride_id, revision` | 같은 차수의 재전송을 한 건으로 합침 | D-RNT-153 |
| FK | `fk_ridefee_ride` | `ride_id → ride_history(ride_id) ON DELETE CASCADE` | 중앙 이용 내역 | D-RNT-153 |
| CHECK | `ck_ridefee_values` | `revision >= 1 AND amount >= 0` | 값의 범위 | D-RNT-19 |

지역의 `rental_fee`를 그대로 옮긴 것입니다. 운영 중인 지자체의 정정 이력은 지역에만 있고 중앙에는 최신 차수만 둡니다.

### 3.42 ride_report_history

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `ride_id` | varchar(40) | N | 없음 | 대여 번호 | F-RNT-34 |
| `report_id` | varchar(40) | N | 없음 | 신고 번호 | F-RNT-34 |
| `report_type` | varchar(16) | N | 없음 | 신고 종류 | F-RNT-34 |
| `reported_at` | timestamptz | N | 없음 | 신고 시각 | F-RNT-34 |
| `status` | varchar(10) | N | 없음 | 상태 | F-RNT-34 |
| `resolution` | varchar(20) | Y | 없음 | 처리 방식 | F-RNT-34 |
| `resolved_at` | timestamptz | Y | 없음 | 처리 시각 | F-RNT-34 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_ride_report_history` | `ride_id, report_id` | 같은 신고의 재전송을 한 건으로 합침 | D-RNT-153 |
| FK | `fk_riderep_ride` | `ride_id → ride_history(ride_id) ON DELETE CASCADE` | 중앙 이용 내역 | D-RNT-153 |

지역의 `user_report`에서 판정 결과만 옮깁니다. 신고 내용과 위치, 답변은 report의 보존 절차를 따르고 여기에 두지 않습니다. 이관 대여에는 신고가 없으므로 만들지 않습니다.

### 3.43 handover_verification

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `prev_tenant_id` | varchar(3) | N | 없음 | 이전 지자체 번호 | F-RNT-34 |
| `end_applied_no` | bigint | N | 없음 | 운영 종료의 적용 번호 | F-RNT-34 |
| `verify_round` | integer | N | 없음 | 검증 차수. 다시 검증할 때마다 1씩 올림 | F-RNT-34 |
| `base_at` | timestamptz | N | 없음 | 원본을 읽은 기준 시각 | F-RNT-34 |
| `source_count` | integer | N | 없음 | 원본 건수 | F-RNT-34 |
| `received_count` | integer | N | 없음 | 인수한 건수 | F-RNT-34 |
| `missing_count` | integer | N | 없음 | 누락 수 | F-RNT-34 |
| `mismatch_count` | integer | N | 없음 | 불일치 수. 최종 차수가 다른 건, 원본에 없는데 중앙에 있는 건, 회원 연결이 맞지 않는 건(D-RNT-202) | F-RNT-34 |
| `query_results` | jsonb | N | 없음 | 권한별 조회 결과(시민 본인, 지자체 관리자, 중앙 관리자마다 조회 건수와 성공 여부, D-RNT-162). 개인정보를 담지 않음 | F-RNT-34 |
| `verified_at` | timestamptz | N | 없음 | 검증 시각 | F-RNT-34 |
| `verified_by` | varchar(40) | N | 없음 | 검증한 담당자 계정 번호 | F-RNT-34 |
| `is_passed` | boolean | N | 없음 | 일치와 조회 성공을 모두 확인했는지 | F-RNT-34 |
| `invalidated_at` | timestamptz | Y | 없음 | 검증을 무효로 한 시각. 원본이 바뀌었거나 회원과 연결된 건이 하나도 남지 않았을 때(D-RNT-203) | F-RNT-34 |
| `switched_at` | timestamptz | Y | 없음 | 이 검증으로 조회처를 중앙으로 전환한 시각 | F-RNT-11·34 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_handover_verification` | `prev_tenant_id, end_applied_no, verify_round` | 종료 적용 번호와 검증 차수별 한 건 | D-RNT-153 |
| UNIQUE | `uq_verify_switched` | `(prev_tenant_id) WHERE switched_at IS NOT NULL` | 지자체마다 유효한 전환은 하나 | D-RNT-138 |
| CHECK | `ck_verify_counts` | `verify_round >= 1 AND source_count >= 0 AND received_count >= 0 AND missing_count >= 0 AND mismatch_count >= 0` | 음수 금지 | D-RNT-153 |
| CHECK | `ck_verify_pass` | `(NOT is_passed OR (missing_count = 0 AND mismatch_count = 0 AND source_count = received_count)) AND (switched_at IS NULL OR (is_passed AND invalidated_at IS NULL))` | 통과는 누락·불일치가 0일 때만, 전환은 유효한 통과 검증으로만 | D-RNT-153 |
| CHECK | `ck_verify_tenant` | `prev_tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |

`received_count`는 `is_detail_preserved`와 상관없이 그 지자체 번호의 `ride_history` 행을 모두 셉니다. `missing_count`는 원본에 있는데 행이 없거나 `is_detail_preserved`가 거짓인 건입니다. `mismatch_count`는 최종 차수가 다른 건(중앙의 NULL은 0으로 비교), 원본에 없는데 중앙에 있는 건, `user_id`와 `unlinked_at`이 모두 NULL인 건, `user_id`가 탈퇴가 확정된 회원(`withdrawal_lock.status = 'CONFIRMED'`)인 건입니다. 이용 내역이 0건이어도 한 행을 남깁니다(D-RNT-202).

`query_results`는 중앙이 마지막 묶음에서 직접 실행한 결과이고 [API-RNT-53](Rent_API명세서.md#api-rnt-53) 응답의 `queryResults`와 같은 모양입니다. 1년이 지난 대여의 표시 기준을 적용하지 않고 조회한 건수입니다(D-RNT-201). `is_passed`가 참이고 `source_count`가 1 이상인데 시민의 `checkedCount`가 0이면, `verified_at`에 회원과 연결된 건이 하나도 없고 그 이유가 모두 탈퇴라는 뜻입니다.

그 지자체에 `end_applied_no`가 다른 행이 이미 있으면 보존과 검증을 거절합니다(`RNT_HANDOVER_NOT_READY`, D-RNT-200).

**대조의 확정(D-RNT-208~210).** 마지막 묶음은 아래 순서로 처리합니다.

1. 마지막 묶음도 `handover_digest`(3.44)에 넣고 커밋합니다.
2. 새 트랜잭션을 REPEATABLE READ로 엽니다. 기본값(READ COMMITTED)은 문장마다 다른 시점을 보므로, 건수와 조회 결과 사이에 탈퇴가 끼어들 수 있습니다.
3. 그 차수가 그사이 확정됐는지 이 트랜잭션에서 다시 확인합니다. 확정됐으면 이미 확정한 차수로 다시 온 요청과 같게 답합니다. 이 확인이 없으면 앞 요청이 확정하면서 묶음을 지운 뒤라, 4번에서 묶음이 빠진 것으로 잘못 봅니다.
4. 요청과 `base_at`이 같은 `handover_digest`의 행을 셉니다. `source_count`와 다르면 되돌리고 400으로 답합니다. 넣어 둔 묶음은 그대로 둡니다.
5. `ride_history`와 대조하고 권한별 조회를 실행한 뒤 이 트랜잭션을 끝냅니다. 조회가 DB 오류로 끊기면 확정하지 않고 5xx로 답합니다.
6. 새 트랜잭션을 기본값(READ COMMITTED)으로 열고, 지자체 번호로 트랜잭션 advisory 잠금(`pg_advisory_xact_lock`)을 잡습니다. 대조하는 트랜잭션에서 잡지 않는 것은, REPEATABLE READ에서는 잠금을 기다리는 동안 커밋된 전환이 다음 문장에서도 보이지 않기 때문입니다.
7. 그 차수가 그사이 확정됐는지 다시 확인합니다. 같은 차수의 확정이 겹쳤을 때의 늦은 쪽이면 이미 확정한 차수로 다시 온 요청과 같게 답합니다. 확정되지 않았는데 그 지자체에 `switched_at`이 있는 행이 있으면 되돌리고 `RNT_HANDOVER_SWITCHED`로 거절합니다(D-RNT-210).
8. 이 테이블에 한 행을 넣고, 같은 트랜잭션에서 그 차수의 `handover_digest` 행을 `base_at`과 상관없이 모두 지웁니다.

상세 보존(API-RNT-52)과 조회 전환·무효(API-RNT-54)도 이 잠금을 먼저 잡고, 다음 문장부터 판정합니다. 잡지 않으면 새 차수를 대조하는 사이에 앞 차수로 전환되어, 앞 차수의 전환과 통과하지 못한 새 차수가 함께 남을 수 있습니다. 이때 API-RNT-55는 전환한 앞 차수로 답하므로 tenant가 통과하지 못한 새 차수를 알 수 없습니다(12/30).

이미 확정한 차수로 다시 오면 `base_at`과 `source_count`를 비교합니다. `missing_count`와 `mismatch_count`에 해당하는 번호는 저장하지 않으므로 돌려주지 않습니다.

이 대조를 위한 색인은 더하지 않습니다. `ix_ride_tenant`는 상세를 넘겨받은 행만 담고 있어 쓸 수 없지만, `tenant_id` 조건에 `ride_id`의 범위(`{지자체 번호}-00000000-0000-0000-0000-000000000000`부터 `{지자체 번호}-ffffffff-ffff-ffff-ffff-ffffffffffff`까지)를 함께 걸면 `pk_ride_history`로 그 지자체의 행만 읽을 수 있습니다. PostgreSQL 16에 대여 400만 건을 넣고 한 지자체의 100만 건을 대조하는 데 2.2초가 걸렸습니다(12/29).

검증 뒤 원본이 바뀌면 앞 차수에 `invalidated_at`을 채우고 다음 차수로 다시 검증합니다. 회원 탈퇴와 대여가 1년이 지난 것은 원본이 바뀐 것으로 보지 않습니다. 회원과 연결된 행이 하나도 남지 않았을 때만 다시 검증합니다(D-RNT-203). 전환한 지자체의 상세 조회는 `ride_history`의 `is_detail_preserved` 행으로 답합니다.

무효로 할 때는 `UPDATE handover_verification SET invalidated_at = now(), switched_at = NULL WHERE prev_tenant_id = ? AND end_applied_no = ? AND verify_round = ? AND is_passed AND invalidated_at IS NULL` 한 문장으로 바꿉니다. 전환한 차수에 `invalidated_at`만 넣으면 `ck_verify_pass`에 걸립니다. 0건이면 그 차수를 읽어, 이미 무효면 처음 무효로 한 시각을 돌려줍니다. 다른 차수의 행은 바꾸지 않습니다.

조회 전환은 `UPDATE handover_verification v SET switched_at = now() WHERE v.prev_tenant_id = ? AND v.end_applied_no = ? AND v.verify_round = ? AND v.is_passed AND v.invalidated_at IS NULL AND v.switched_at IS NULL AND NOT EXISTS (SELECT 1 FROM handover_verification o WHERE o.prev_tenant_id = v.prev_tenant_id AND (o.verify_round > v.verify_round OR o.invalidated_at >= v.base_at))` 한 문장으로 기록합니다. 더 큰 차수가 있거나, 마지막으로 무효로 한 시각까지 읽은 원본이면 0건입니다(D-RNT-210). 새 차수를 확정하는 중이면 위의 잠금을 기다렸다가 그 차수를 보고 판정합니다. 0건이면 그 차수를 읽어, 이미 전환돼 있으면 저장된 시각을 돌려주고 아니면 거절합니다.

tenant는 이 행을 [API-RNT-55](Rent_API명세서.md#api-rnt-55)로 읽습니다. `verified_by`는 주지 않습니다. 같은 응답의 `hasLinkedRides`와 `hasViewableRides`는 저장하지 않고 요청할 때 `ride_history`에서 읽습니다(D-RNT-212). 인프라 담당자에게는 이 행의 건수와 결과만 전달합니다(F-RNT-34 철거 전 4단계).

두 값은 해당하는 건을 하나라도 찾으면 바로 답하지만, 없다는 것을 알려면 그 지자체의 행을 모두 읽어야 합니다. `hasLinkedRides`는 위의 대조처럼 `ride_id`의 범위를 함께 걸고, `hasViewableRides`는 상세를 넘겨받은 행만 보므로 `ix_ride_tenant`를 쓸 수 있습니다. 회원과 연결된 건이 없으면 `hasViewableRides`는 읽지 않고 거짓으로 답합니다. PostgreSQL 16에 대여 400만 건을 넣고 해당하는 건이 하나도 없는 지자체를 조회하니 100만 건이면 0.3~0.7초, 1만 건이면 0.1초 안에 답했습니다(12/30). 제한 시간 3초 안이므로 색인을 더하지 않습니다.

### 3.44 handover_digest

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `prev_tenant_id` | varchar(3) | N | 없음 | 이전 지자체 번호 | F-RNT-34 |
| `end_applied_no` | bigint | N | 없음 | 운영 종료의 적용 번호 | F-RNT-34 |
| `verify_round` | integer | N | 없음 | 검증 차수 | F-RNT-34 |
| `base_at` | timestamptz | N | 없음 | 원본을 읽은 기준 시각. 원본을 다시 읽으면 바뀜 | F-RNT-34 |
| `ride_id` | varchar(40) | N | 없음 | 대여 번호 또는 이관 대여의 이력 번호 | F-RNT-34 |
| `fee_revision` | integer | N | 없음 | 원본의 최종 차수. 이관 대여와 미확정은 0 | F-RNT-34 |
| `created_at` | timestamptz | N | now() | 생성 시각. 남은 행을 지우는 기준 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_handover_digest` | `prev_tenant_id, end_applied_no, verify_round, base_at, ride_id` | 같은 묶음이 다시 와도 한 번만 넣음. 원본을 다시 읽어 보낸 묶음과 섞이지 않음 | D-RNT-208 |
| CHECK | `ck_digest_values` | `verify_round >= 1 AND fee_revision >= 0` | 값의 범위 | D-RNT-208 |
| CHECK | `ck_digest_ride` | `left(ride_id, 3) = prev_tenant_id` | 번호 앞자리와 지자체 번호가 같음 | D-RNT-68 |
| CHECK | `ck_digest_tenant` | `prev_tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |

마지막 묶음까지 모으는 동안에만 쓰는 테이블입니다. 회원 번호와 요금은 담지 않습니다. 묶음은 `INSERT … ON CONFLICT DO NOTHING`으로 넣습니다. 이미 확정한 차수의 묶음과, 조회를 전환한 동안 온 새 차수의 묶음은 넣지 않습니다.

확정(3.43)이 그 차수의 행을 모두 지우므로 보통은 비어 있습니다. 남는 것은 확정하지 않고 멈춘 차수의 묶음과, 확정과 겹쳐 늦게 커밋된 묶음입니다. 둘 다 다시 쓰지 않으며 정리 배치가 지웁니다(6장).

## 4. 다른 서비스의 사본

| 사본 테이블 | 원본 서비스·ID | 수신 이벤트·초기 조회 | 버전 컬럼과 비교 범위 | 누락 대조 기능 |
|---|---|---|---|---|
| `bike_copy` | bike · 자전거 식별번호 | [EV-BIK-01 자전거 자산 변경](../bike/Bike_API명세서.md). 사전 조회가 '찾을 수 없음'으로 거절하면 그 한 대만 Bike F-BIK-08로 조회(10분에 한 번(안), D-RNT-135) | `bike_version`. 자전거마다 더 큰 값만 반영 | F-RNT-26. 하루 한 번 버전 목록을 비교해 다른 행만 다시 받음 |
| `station_copy`, `station_beacon_copy` | station · 대여소 번호, 비콘 식별번호 | [EV-STN-01 대여소 변경](../station/Station_API명세서.md)(두 토픽). 반납이나 거치를 대여소 사유로 막거나, 신고의 잠근 대여소, 반납 보정의 반납 대여소, 위치 정정의 대여소가 사본에 없으면 그 대여소만 조회(D-RNT-106) | `station_version`. 비콘 목록은 받은 것으로 통째로 교체 | F-RNT-26. 하루 한 번 |
| `policy_copy`, `policy_sync` | policy · 지자체 정책 버전 | EV-POL-01 지자체 운영 정책 새 버전, EV-POL-03 예약 취소. '운영 정책 확인 중'으로 거절하면 Policy F-POL-14로 조회 | `policy_sync.last_change_seq`. 더 큰 변경 순서만 반영 | F-RNT-26. 1시간마다(안) 마지막 변경 순서 비교 |
| `tenant_snapshot` | tenant · 지자체 번호 | EV-TNT-02 지자체 상태 변경(예정 등록·교체·취소·적용 확정). 사본이 없을 때와 적용 시각 뒤 5분(안)이 지나도록 적용 확정이 없을 때만 조회 | `latest_change_no`(예정 포함)와 `applied_no`(적용 확정) | F-RNT-26. 하루 한 번 Tenant F-TNT-14로 번호 대조. tenant는 저장 회신(EV-RNT-13)이 없는 번호를 다시 보냄 |

아래 값은 사본 테이블 없이 받은 값을 그대로 저장합니다. 원본이 바뀌어도 맞추지 않습니다.

| 저장 위치 | 원본 서비스·ID | 받는 경로 |
|---|---|---|
| `pass_id`, `ride_minutes` | billing · 이용권 번호, 1회 이용 시간 | Billing F-BIL-10 대여 자격 확인과 F-BIL-11 이용권 사용 표시의 응답 |
| `rental_fee.billing_result`, `reject_reason`, 중앙 `rental_fee_state.applied_revision` | billing · 대여 번호 + 확정 차수 | EV-BIL-01 요금 처리 결과(지역과 중앙이 모두 받음, D-RNT-127) |
| `user_report`의 신고 번호, 결정 이력 번호, 신고 시각 | report · 신고 번호 | Report F-RPT-01·03의 호출 |
| `external_request`의 신고 번호, 결정 이력 번호 | report · 신고 번호, 결정 이력 번호 | Report F-RPT-01·03의 호출 |
| `external_request`의 스캔 고유값, 입고 번호, 보고 번호, 정비 번호 | field-ops, bike | F-RNT-24 호출 |
| `migrated_rental`, `migration_request` | integration · 반영 요청 번호, `legacyOrgId`, 기존 대여 번호 | F-RNT-35 호출 |
| `withdrawal_done`, 중앙 `withdrawal_lock` | account · 탈퇴 요청 번호 | F-RNT-27 호출, EV-ACC-03·04 |

rental이 다른 서비스에 주는 값

- 종료 사유와 정정 원인은 `rental_fee`의 코드 그대로 요금 확정·정정(EV-RNT-02)과 대여 종료(EV-RNT-03)에 담습니다. [Billing ERD](../billing/Billing_ERD.md)의 `end_reason`·`correction_cause`(30자)가 이 값을 저장합니다.
- 사용 제한의 사유 코드는 [Bike ERD](../bike/Bike_ERD.md)의 `reason_type` 일곱 값과 같고, 근거 번호는 40자 이하입니다(D-RNT-154).
- 지자체 상태 코드는 billing·bike 사본과 같은 다섯 값으로 잡았습니다. Tenant ERD의 코드와 다른 점은 7장에 적었습니다.

## 5. 공통 테이블

[공통 테이블 정의](../공통_API·DB규격.md#10-공통-테이블)를 참조합니다.

| 테이블 | 지역 rental | 중앙 rental | 적용 업무 또는 대체 제약 |
|---|---|---|---|
| `outbox_event` | 사용 | 사용하지 않음 | 지역: EV-RNT-01~05·07~13과 EV-COM-01. 업무 변경과 같은 트랜잭션에서 넣음. 중앙은 보내는 이벤트가 없음(원래 지역에 대한 재전송 요청은 동기 호출) |
| `processed_event` | 사용하지 않음 | 사용하지 않음 | 받는 이벤트를 모두 업무 번호와 차수·버전으로 가림. 지역: EV-BIL-01은 `rental_fee`의 결과 조건, EV-BIK-01·EV-STN-01은 버전, EV-POL-01·03은 변경 순서, EV-TNT-02는 변경 번호, EV-ACC-04는 `pk_withdrawal_done`. 중앙: EV-RNT-11은 `pk_slot_release`, EV-RNT-02는 차수, EV-RNT-03·12는 `pk_ride_history`, EV-BIL-01은 반영 차수, EV-ACC-03·04는 `withdrawal_lock`의 상태 조건 |
| `idempotency_key` | 사용하지 않음 | 사용하지 않음 | 시민의 대여 요청은 대여 요청 번호, 단말 사건은 `pk_device_event`, 신고·스캔·정비 완료는 `pk_user_report`와 `pk_external_request`, 이관 대여는 `pk_migration_request`, 자리 잡기는 대여 요청 번호로 막음. 24시간 뒤에도 같은 번호가 새 처리를 만들지 않음. 관리자의 처리(F-RNT-08·09)는 이용 상태 조건부 갱신이라 다시 보내면 현재 상태를 돌려줌 |

## 6. 보존과 삭제

기능명세서 부록 B.3의 표를 테이블에 대응시켰습니다. 기간은 모두 (안)입니다. 삭제는 하루 한 번 정리 배치가 하고, 지난 시각과 대여·신고의 지금 상태만 조건으로 쓰므로 두 pod가 함께 돌아도 결과가 같습니다.

| 테이블 | 보존 시작점·기간 | 만료·탈퇴·철거 처리 | 근거 |
|---|---|---|---|
| `rent_ticket` | 사용됨은 대여 요청과 함께. 무효·만료는 발급 1일 뒤 삭제 | 탈퇴 확정 때 그 회원의 행을 모두 삭제 | 부록 B.3, D-RNT-206 |
| `permit_token` | 대여 요청이 끝나고 30일 | — | 부록 B.3 |
| `rent_request`, `rental`, `rental_fee`, `rental_end_record`, `notice_sent`, `temp_unlock_request`, `lock_judgement`, `user_report` | 대여 종료 시각부터 5년(안). billing·payment와 같은 값 | 탈퇴 확정 때 `user_id`를 NULL로 바꾸고 행은 둠. 철거 전에 중앙 `ride_history`로 상세를 넘김 | D-RNT-35·153 |
| `bike_copy`, `bike_usage`, `bike_last_seen`, `usage_restriction`, `restriction_seq` | 자전거 자산이 남는 동안 | 풀린 사용 제한은 풀린 시각부터 1년 | 부록 B.3 |
| `bike_usage_history` | 1년. 자전거가 미회수인 동안에는 미회수가 된 이력을 더 둠(이 표 아래) | — | NF-RNT-15, D-RNT-223 |
| `device_event` | 받은 시각부터 90일. 잠금 해제·세션 종료 기록(`UNLOCK_EXEC`, `UNLOCK_RESULT`, `TEMP_UNLOCK`, `SESSION_END`)은 이 표 아래의 조건에 들면 더 둠. `LOCK_RESULT`는 위치가 들어 있어 예외 없이 90일 | `device_cursor`와 최근 부팅의 `device_boot_anchor`는 계속 둠 | D-RNT-110 |
| `signature_mismatch_report` | 90일 | 탈퇴 확정 때 `user_id`를 NULL로 | 부록 B.3 |
| `anomaly` | 처리 후 1년. `SENSOR_ERROR`와 `OPEN_AFTER_FAIL`은 그 대여 요청이 아직 해제 대기면 더 둠. 지우면 뒤에 온 상태 보고로 실패가 확정됨(3.2) | — | 부록 B.3, D-RNT-192 |
| `external_request` | 처리 시각부터 1년(안). 신고 접수(`UNLOCK_FAIL`, `RETURN_FAIL`)와 신고 처리 결정(`REPORT_DECISION`)은 대상 신고가 `user_report`에 남아 있으면 더 둠(이 표 아래) | 회원 번호를 저장하지도 해시에 넣지도 않으므로 탈퇴 처리는 없음 | 부록 B.3, D-RNT-178·234 |
| `comm_outage`, `beacon_check_notice`, `copy_reconcile_log` | 처리 시각부터 1년(안). 대조 기록은 90일(안) | — | 부록 B.3 |
| `station_stock`, `station_copy`, `station_beacon_copy`, `policy_sync`, `tenant_snapshot` | 계속 둠 | 폐쇄된 대여소의 사본도 과거 대여의 표시에 쓰므로 지우지 않음 | D-RNT-106 |
| `policy_copy` | 시행이 끝난 버전은 다음 버전의 시행 시각부터 1년(안) | 대여가 값을 복사해 두므로 지워도 요금에 영향 없음 | D-RNT-93 |
| `copy_sync_request` | 물은 시각부터 1일 | — | D-RNT-135 |
| `migrated_rental`, `migration_request` | 저장 시각부터 5년(안) | 철거 전 저장 결과 조회로 대조하므로 정리 완료 전에는 지우지 않음. 탈퇴 확정 때 `user_id`를 NULL로 | D-RNT-149 |
| `withdrawal_done` | 탈퇴 확정 뒤 이용자 데이터 보존 기간 | — | D-RNT-35 |
| 중앙 `user_slot`, `withdrawal_lock` | 탈퇴 확정 뒤 이용자 데이터 보존 기간 | 탈퇴 잠금은 보존 기간까지 유지 | D-RNT-35 |
| 중앙 `slot_release`, `rental_fee_state` | 해제·반영 시각부터 1년(안). 막는 요금이 남은 행은 기간과 관계없이 둠 | 탈퇴 확정 때 `slot_release`는 그 회원의 행을 모두 삭제. `rental_fee_state`는 `user_id`를 NULL로 바꾸고 막기를 푼 뒤 보존 만료까지 둠 | D-RNT-126·206 |
| 중앙 `ride_history`, `ride_fee_history`, `ride_report_history` | 종료 시각부터 5년(안). 철거 전 보존분은 원본의 남은 기간을 승계(`retention_until`) | 탈퇴 확정 때 `user_id`를 NULL로 바꾸고 보존 만료까지 둠. 시민에게는 1년이 지나면 요금이 1원 이상인 것만 5년까지 보여 주므로(D-RNT-197), 이 기간을 줄이면 표시 기간도 함께 고침 | D-RNT-153·197 |
| 중앙 `handover_verification` | 계속 둠 | 철거 증빙 | D-RNT-153 |
| 중앙 `handover_digest` | 대조를 확정할 때 그 차수의 행을 모두 삭제. 확정하지 않고 남은 행은 `created_at`부터 1일(안)이 지나면 매일 04:40(안)에 삭제 | 회원 번호가 없어 탈퇴 처리는 없음 | D-RNT-208 |
| `outbox_event` | 공통 규격 10장 | 공통 규격 10장 | 규격 10장 |

**90일이 지나도 남기는 단말 기록(D-RNT-110).** 대여가 아래 가운데 하나면 그 대여의 잠금 해제·세션 종료 기록을 지우지 않습니다. 해제 기록이 먼저 지워지면 신고 처리(F-RNT-07)가 다시 타기 전의 잠금 시각으로 대여를 끝냅니다. 조건이 풀리면 다음 정리 배치가 지웁니다. 새 스케줄은 두지 않습니다.

- 끝나지 않은 대여(`rental.status`가 `ENDED`가 아님)
- 도난 전환으로 끝난 뒤 반납 확인 실패 신고 기간(7일)이 남은 대여
- 처리 전 신고(`user_report.status = 'RECEIVED'`)가 있는 대여. 신고의 대상 번호는 대여 번호와 같음

지울 기록은 `ix_event_received`로 찾고 대여는 PK, 신고는 `uq_report_target_open`으로 확인하므로 새 인덱스가 필요 없습니다.

**1년이 지나도 남기는 미회수 이력(D-RNT-223).** 자전거의 `bike_usage.usage_status`가 `UNRECOVERED`이면 그 자전거의 `to_status = 'UNRECOVERED'` 이력 가운데 가장 최근 것을 지우지 않습니다. 도난·분실 목록(API-RNT-17)의 미회수가 된 시각과 원인을 여기서 읽고 두 값은 비울 수 없기 때문입니다. 미회수에서 벗어나면 다음 정리 배치가 지웁니다. 최근 이력은 `ix_uhist_bike`로 찾으므로 새 인덱스가 필요 없습니다.

**1년이 지나도 남기는 신고 접수와 처리 결정(D-RNT-178·234).** `UNLOCK_FAIL`과 `RETURN_FAIL` 행은 요청 번호가 신고 번호이므로 그 번호가 `user_report`에 없을 때만 지웁니다. `REPORT_DECISION` 행은 저장한 응답(`result`)의 신고 번호로 `user_report`를 찾아 없을 때만 지웁니다. 신고보다 먼저 지우면 같은 결정 이력 번호가 다시 왔을 때 그때의 상태로 새로 판정해 처음 결과가 바뀝니다. 신고가 지워진 뒤에는 3.21의 1단계에서 신고를 찾지 못해 404로 끝나므로 다시 판정하지 않습니다. 신고는 PK로 찾으므로 새 인덱스가 필요 없습니다.

지역 철거. 모든 서비스의 검증이 끝나면 인프라가 그 지자체의 스키마를 통째로 철거합니다(F-RNT-34 철거 전 5단계). 철거 뒤에는 중앙의 `ride_history`만 남습니다.

## 7. 미정

| 질문 | 영향받는 테이블·계약 | 협의 대상 | 확정 시점 |
|---|---|---|---|
| 판정 근거·실패 사유·정정 원인·알림 종류의 코드 목록. 이 문서의 값은 제안 | `rent_request`, `rental_fee`, `notice_sent`, EV-RNT-02·07 | 규성, 한일(notification) | API 명세서 작성 때 |
| 철거한 지자체의 신고 내용·답변을 어디에 보존하는지. 중앙 rental에는 판정 결과만 둠 | `ride_report_history`, Report ERD | 규성(report) | report와 함께 |
| `rental` 등 큰 테이블의 분할. 단말 사건(`device_event`)은 90일 보존이라 일 단위 범위 분할이 맞음. 다만 90일이 지나도 남기는 기록(6장)이 있어 분할을 통째로 지우려면 그 기록을 먼저 옮겨야 함. 생성 도구가 분할을 표현하지 못해 DDL에는 넣지 않음 | `device_event`, `bike_usage_history` | 규성, 인프라팀 | 구현 전(튜닝 과제) |
| 보존 기간 5년과 지우는 주기·실행 주체 | 6장 전체 | 규성, 인프라팀 | 구현 전 |
| 실물 단말의 시계 오차. 기준점(3.17)은 이른 쪽으로만 바뀌므로 단말 시계가 느리면 오래 켜 둔 단말의 사건 시각이 실제보다 조금씩 앞서게 됨. 가상 단말에는 없음 | `device_boot_anchor`, `device_event` | 규성 | 실물 단말을 쓰게 될 때 |
| 예상 건수의 실제 숫자 | 2장, 색인 | 기획·운영 | 이용 규모 가정이 정해질 때 |
