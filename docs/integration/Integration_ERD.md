# 데이터 연동(integration) 서비스 ERD

- 작성: 2026-12-18 · 2026-12-19 검토용 초안 · 2026-12-20 회원 이관 방식 단일화 반영 · 2026-12-21 계정 사전 등록과 첫 로그인 뒤 권리 반영
- 담당 최환우 · [PostgreSQL 테이블 생성 SQL](./Integration_ERD.sql)
- 기준: [Integration 기능명세서](Integration_기능명세서.md) (2026-12-24 대여소 공개 자료 번호 조회)와 [Policy](../policy/Policy_API명세서.md)·[Tenant](../tenant/Tenant_API명세서.md) 연동 기준 · F-ITG-01~16, R-ITG-01~08, D-ITG-01~61
- 스키마: 지역별 `r{지자체 번호}_integration` · 예시 `r001_integration`, DB 계정 `r001_integration_app`. PostgreSQL 지역 스키마가 지자체 범위를 정하므로 지역 테이블에 `tenant_id`를 중복 저장하지 않는다.
- 형식: [공통 API·DB 규격](../공통_API·DB규격.md) 5·7·10장을 적용한다. 연동 결정이 필요한 항목은 7장에, 운영 준비와 물리 설계 검증은 부록에 정리한다.

## 1. 전체 그림

회원 이관 방식은 하나다. 기존 기관이 종료 전에 회원에게 이전 사실과 거부 방법을 알리고, 거부한 회원을 거부 마감일의 마감 명단(`ROSTER`)에서, 그 뒤 거부·철회·탈퇴한 회원과 그 회원의 이용권·대여·지갑 자료를 종료 확정본(`FINAL`)에서 뺀다. Integration은 마감 명단의 전원을 지자체 준비 상태에서 Account에 미리 등록하고, 종료 확정본으로 마감 뒤 가입한 회원을 추가 등록하며 빠진 회원을 종료 요청(`MEMBER_CLOSE`)으로 닫는다(D-ITG-49). 이용권·마일리지·완료 대여 이력은 서비스 개시(`tenant_state.service_opened_at`) 뒤 첫 로그인 대기가 아닌 회원 것만 보내고(D-ITG-50), 개시 뒤 회원별 1년 또는 3년이 되면 기한 내 첫 로그인 여부를 다시 확인해 파기 또는 후속 처리를 결정한다(D-ITG-51·58). 회원의 수락 여부나 그 시각은 받지 않는다. `migration_member`에는 종료 확정본 뒤 정정본 REVOKED로 확인한 철회 시각을 두고 해당 건을 WITHDRAWN으로 종료한다. Account는 원천별로 정상 연결·가입 대기·PASS 보류 등을 구분한다. 원본에 있는 이름·생년월일의 대조가 불가능하거나 불일치하거나 탈퇴 처리 중이면 해당 회원만 보류한다. 가입 중은 WAITING으로 정상 접수한다.

자산 등록은 `asset_submission`에서 파일·행·시도별로 확인한다. 회원 이관은 `migration`에서 원천 회원과 승계 항목, 저장 요청을 따라간다. 같은 원본이 다른 파일로 다시 도착할 수 있어 원본 식별 기록과 파일별 검증 결과를 구분했다. 정책 초안은 `policy_delivery`에 지역별 전달 차수와 접수 근거만 남긴다.

```mermaid
erDiagram
    source_config ||--o{ asset_submission : "접수설정"
    asset_submission |o--o{ asset_submission : "정정원본"
    asset_submission ||--o{ asset_stage : "등록단계"
    asset_stage ||--o{ asset_batch : "최초묶음"
    asset_stage ||--o{ asset_row : "입력행"
    asset_batch |o--o{ asset_row : "전송대상"
    asset_stage ||--o{ asset_resume : "재개단계"
    asset_resume ||--o{ asset_resume_row : "대상지정"
    asset_row ||--o{ asset_resume_row : "재개내역"
    source_config ||--o{ conversion : "변환설정"
    asset_submission |o--o{ conversion : "제출연결"
    conversion ||--o{ converted_field : "항목근거"
    asset_row |o--o{ converted_field : "변환결과"
    asset_identity |o--o{ converted_field : "대여소번호정정"
    converted_field |o--o{ converted_field : "이전정정근거"
    asset_row |o--o{ asset_identity : "발급근거"
    migration |o--o{ migration : "이전버전"
    migration ||--o{ migration_file : "구성파일"
    source_config ||--o{ migration_file : "원천설정"
    migration ||--o{ migration_member : "회원별처리"
    member_origin ||--o{ migration_member : "원천회원"
    member_origin ||--o{ item_origin : "실소유자"
    migration_file ||--o{ migration_item : "항목출처"
    migration_file |o--o{ exception_case : "오류파일"
    migration_member |o--o{ migration_item : "대조대상"
    item_origin |o--o{ migration_item : "원본대조"
    migration_member ||--o{ transfer_request : "회원요청"
    item_origin |o--o{ transfer_request : "저장대상"
    transfer_request |o--o{ transfer_request : "정정근거"
    transfer_request |o--o{ transfer_request : "계정근거"
    migration_file ||--o{ temporary_record : "임시자료"
    migration_member |o--o{ temporary_record : "임시소유자"
    migration_item |o--o{ temporary_record : "항목내용"
    transfer_request |o--o| temporary_record : "재전송입력"
    transfer_request ||--o{ pass_rejection : "거절시도"
    withdrawal_notice |o--o{ pass_rejection : "취소확정대조"
    item_origin ||--o| wallet_progress : "지갑차수"
    transfer_request ||--o| wallet_progress : "최초저장"
    transfer_request ||--o| wallet_correction : "정정전송"
    wallet_progress ||--o{ wallet_correction : "지갑정정"
    recovery_task |o--o{ recovery_history : "복구시도"
    exception_case |o--o{ recovery_history : "정정근거"
    exception_case |o--o| alert_request : "원본정정"
    guidance_list ||--o{ guidance_member : "최신 안내 대상"

    policy_delivery |o--o{ policy_delivery : "충돌근거"
    policy_delivery {
        bigint source_revision PK
        bigint conflict_revision FK
    }
    pending_list {
        bigint end_applied_no PK
        varchar legacy_org_id PK
        varchar migration_ref PK
        varchar operation PK
    }
    tenant_state {
        integer singleton_id PK
        timestamptz service_opened_at
    }
    source_config {
        varchar config_id PK
    }
    asset_submission {
        varchar submission_id PK
        varchar config_id FK
        varchar previous_id FK
    }
    asset_stage {
        varchar stage_id PK
        varchar submission_id FK
    }
    asset_batch {
        varchar batch_id PK
        varchar stage_id FK
    }
    asset_row {
        varchar row_id PK
        varchar stage_id FK
        varchar batch_id FK
    }
    asset_resume {
        varchar submission_id FK
        varchar resume_id PK
        varchar stage_id FK
    }
    asset_resume_row {
        varchar stage_id FK
        varchar resume_id PK, FK
        varchar row_id PK, FK
    }
    conversion {
        varchar conversion_id PK
        varchar config_id FK
        varchar submission_id FK
    }
    converted_field {
        varchar field_id PK
        varchar conversion_id FK
        varchar row_id FK
        varchar station_identity_id FK
        timestamptz effective_at
        timestamptz approved_at
        varchar supersedes_field_id FK
    }
    asset_identity {
        varchar identity_id PK
        varchar row_id FK
    }
    migration {
        varchar migration_id PK
        varchar previous_id FK
        varchar phase
    }
    migration_file {
        varchar file_id PK
        varchar migration_id FK
        varchar legacy_org_id FK
        varchar config_id FK
        varchar config_kind FK
    }
    member_origin {
        varchar origin_id PK
        boolean is_first_login_pending
        timestamptz first_login_confirmed_at
        varchar first_login_source
        timestamptz first_login_completed_at
        boolean was_first_login_pending
        timestamptz login_checked_at
        timestamptz purge_check_started_at
        boolean purge_login_verified
        timestamptz account_hold_changed_at
    }
    migration_member {
        varchar member_id PK
        varchar migration_id FK
        varchar origin_id FK
        timestamptz transfer_refused_at
        varchar end_reason
    }
    item_origin {
        varchar item_id PK
        varchar origin_id FK
    }
    migration_item {
        varchar import_item_id PK
        varchar file_id FK
        varchar member_id FK
        varchar item_id FK
    }
    transfer_request {
        varchar request_id PK
        varchar member_id FK
        varchar origin_id FK
        varchar item_id FK
        varchar previous_id FK
        varchar account_request_id FK
        varchar close_reason
        varchar close_type
    }
    temporary_record {
        varchar record_id PK
        varchar file_id FK
        varchar member_id FK
        varchar import_item_id FK
        varchar request_id FK
    }
    withdrawal_notice {
        varchar notice_id PK
    }
    pass_rejection {
        varchar rejection_id PK
        varchar request_id FK
        varchar notice_id FK
    }
    wallet_progress {
        varchar item_id PK, FK
        varchar first_request_id FK
    }
    wallet_correction {
        varchar request_id PK, FK
        varchar item_id FK
    }
    closure_review {
        varchar review_id PK
    }
    guidance_list {
        varchar legacy_org_id PK
        varchar migration_ref PK
        bigint list_version
    }
    guidance_member {
        varchar legacy_org_id PK, FK
        varchar migration_ref PK, FK
        varchar account_request_id PK
        bigint list_version FK
    }
    recovery_task {
        varchar task_id PK
    }
    exception_case {
        varchar exception_id PK
        varchar file_id FK
    }
    recovery_history {
        varchar history_id PK
        varchar task_id FK
        varchar exception_id FK
    }
    alert_request {
        varchar cause_id PK
        varchar exception_id FK
    }
```

공통 테이블은 5장에서 다룬다. 다른 서비스의 번호·접수 전 거절·철거 후 인계는 논리 참조다. 관계의 최소 수는 처리 도중의 상태까지 포함한다. 예를 들어 검증에 실패한 파일은 전송 묶음이 없을 수 있다. 지역 DB에서 외부 서비스의 테이블을 조인하거나 참조 무결성 제약을 걸지 않는다.

API-ITG-09 관할 자료 목록 조회는 기존 `asset_submission`, 미제출 `conversion`, `migration`과 접수 전 `exception_case`를 사용한다. 변환 기관은 `source_config`에서 확인한다. 접수 전 `bundle_ref`에는 승인된 업무 구분·기관·묶음·판의 참조를 보존한다. 업무 구분이나 관할을 확인할 수 없는 통지는 노출하지 않는다. 목록과 상세는 같은 승인 기한을 적용한다(D-ITG-43).

## 2. 테이블 목록

| 테이블 | 뜻 | 기능명세서 0.2의 데이터 | 스키마 | 예상 건수 |
|---|---|---|---|---|
| `tenant_state` | 현재 지자체 상태와 적용 전 예약 | 후속 처리 기록·지역별 자료 설정 | `r001_integration` | 지역별 0~1건 |
| `tenant_followup` | 실제 적용 후속 작업 예약 | 적용 번호·작업 종류 | `r001_integration` | 실제 적용별 작업당 1건 |
| `source_config` | 승인된 기관·시스템·종류별 읽기 설정 한 판 | 지역별 자료 설정 | `r001_integration` | 원천별 규격 버전 수 |
| `asset_submission` | 자산 종류별 완료 목록으로 접수한 등록 요청 | 제출 건 | `r001_integration` | 접수한 묶음·버전당 1건 |
| `asset_stage` | 파일 하나의 검증 및 등록 단계 | 제출 건 | `r001_integration` | 제출당 1~2건 |
| `asset_batch` | 원본 단계에서 순서를 고정한 최초 전송 단위 | 행별 검증·적용 결과 | `r001_integration` | 단계별 대상 행 수를 5,000으로 나눠 올림 |
| `asset_row` | 파일의 원본 한 행과 마지막 판정 | 행별 검증·적용 결과 | `r001_integration` | 제출별 파일 데이터 행 수 합 |
| `asset_resume` | 재개할 단계와 대상 집합을 확정한 요청 | 후속 처리 기록 | `r001_integration` | 단계별 재개 횟수 |
| `asset_resume_row` | 재개 시점의 대상 행을 보존하는 연결 | 행별 검증·적용 결과 | `r001_integration` | 각 재개에 포함된 미등록 행의 합 |
| `conversion` | 대여소 공개 자료 한 버전의 변환 | 공개 자료 변환 기록 | `r001_integration` | 검토한 자료 버전 수 |
| `converted_field` | 공개 자료 한 행의 항목별 근거 | 공개 자료 변환 기록 | `r001_integration` | 입력 행별 검토 항목 수 합 |
| `asset_identity` | 기존 고정 번호에 대응하는 한 시점의 모두타 자산 | 자산 번호 대응 | `r001_integration` | 확인한 번호별 유효 구간 수 |
| `migration` | 기관의 준비본·마감 명단·종료 확정본·후속 정정본 | 이관 건 | `r001_integration` | 기관별 수집 버전 수 |
| `migration_file` | 이관 판에 포함된 원천별 검증 목록 | 이관 건 | `r001_integration` | 수집한 구성 파일 수 |
| `member_origin` | 원천 회원과 모두타 회원번호의 연결 | 회원별 계정 결과 | `r001_integration` | 판 중복을 제외한 원천 회원 수 |
| `migration_member` | 한 자료 판의 원천 회원 한 명과 처리 상태 | 회원별 임시 기록 | `r001_integration` | 자료 판별 이관 대상 회원 수 합 |
| `item_origin` | 이용권·완료 대여·지갑·과거 결제의 파일 공통 식별 근거 | 항목별 처리 결과 | `r001_integration` | 중복 제외 원본 수 |
| `migration_item` | 자료 버전별 항목 한 건의 처리·대조 상태 | 항목별 처리 결과 | `r001_integration` | 항목 파일의 원본 행 수 |
| `payment_check` | 기존 결제 보관 만료와 조회 예약 | 결제 대조 일정 | `r001_integration` | 결제 반영 요청별 최대 한 행 |
| `transfer_request` | 계정 등록·등록 뒤 종료 요청·권리 저장·정정의 회원별 또는 항목별 요청과 최초 결과 | 회원별 계정 결과·항목별 처리 결과 | `r001_integration` | 서로 다른 업무 요청 번호 수 |
| `temporary_record` | 항목별 변환값과 재전송·대조에 필요한 한시 자료 | 회원별 임시 기록 | `r001_integration` | 미대조 회원 및 항목별 임시 자료 수 |
| `withdrawal_notice` | 응답보다 먼저 올 수 있는 탈퇴 취소·확정 통지 | 이용권 승계 거절 이력 | `r001_integration` | 탈퇴 요청별 수신 종류 수 |
| `pass_rejection` | Billing의 탈퇴 처리 중 거절을 받은 시도 한 번 | 이용권 승계 거절 이력 | `r001_integration` | 해당 사유로 거절된 시도 수 |
| `wallet_progress` | 정정 순서를 판단하는 지갑별 기준 | 마일리지 정정 기록 | `r001_integration` | 최초 저장 지갑당 최대 1건 |
| `wallet_correction` | 한 지갑에 전달한 정정판 한 건 | 마일리지 정정 기록 | `r001_integration` | 지갑별 검증 후 전송한 정정판 수 |
| `closure_review` | 전송 뒤 결과를 잃은 요청의 종료 대조·인계 | 운영 종료 뒤 확인 기록 | `r001_integration` | 종료 당시 미확정 요청 수 |
| `recovery_task` | 동일 범위의 자동 복구와 다음 실행 근거 | 후속 처리 기록·복구·예외 이력 | `r001_integration` | 복구 대상 단계·업무 번호별 1건 |
| `exception_case` | 한 번의 원본 정정 또는 업무 확인이 필요한 예외 | 복구·예외 이력 | `r001_integration` | 대상별 독립 예외 수 |
| `recovery_history` | 자동 복구 시도 또는 MASTER·ROOT의 조치 근거 한 건 | 복구·예외 이력 | `r001_integration` | 실행·조치 횟수 합 |
| `alert_request` | 재발행 때 유지할 업무 원인 번호와 최초 요청 | 알림 요청 기록 | `r001_integration` | 서로 다른 알림 원인 수 |
| `guidance_list` | 기관·이관별 최신 안내 명단과 검증 근거 | 종료 안내 명단 | `r001_integration` | 0건 포함 이관 범위 수 |
| `guidance_member` | 최신 안내 명단의 계정 요청 번호 | 종료 안내 명단 | `r001_integration` | 범위별 미완료 고유 요청 수 |
| `policy_delivery` | 지역 전체의 기존 정책 초안 한 차수와 접수 결과 | 정책 초안 전달 기록 | `r001_integration` | 지역별 수집·정정 차수 합 |
| `pending_list` | Tenant가 재조회할 업무별 최신 번호 목록 | 운영 종료 뒤 확인 기록 | `r001_integration` | 실제 종료별 기관·이관 한 쌍당 5건 |

위 스키마는 001 지역 예시다. 예상 건수는 산정 단위로 표시하고 실제 업무량은 부하 시험에서 측정한다.

## 3. 테이블 정의

일반 업무 번호는 발급 서비스가 생성한 UUIDv7 문자열을 `varchar(40)`에 저장한다. 고유 형식이 있는 업무 번호는 발급 측 기준을 따른다. 물리 PK·FK 이름은 `pk_{table}`, `fk_{table}_{target}`으로 정하며, 타 서비스 번호는 논리 참조로 둔다(공통 1장·7.1).

모든 테이블의 `created_at`, `updated_at`은 각각 `timestamptz NOT NULL DEFAULT now()`이며, 변경 시 `updated_at`을 갱신한다. 컬럼 표에서는 생략한다. ‘쓰는 기능’에는 해당 컬럼을 직접 기록·변경하거나 조회·대조하는 기능을 함께 적었다. 숫자는 [기능명세서 1장](Integration_기능명세서.md#1장-기능-목록)에서 `F-ITG-` 뒤의 두 자리 번호다. 범위는 양 끝 번호를 포함한다. 예를 들어 `asset_row.final_proof`는 F-ITG-14에서 기록하고 F-ITG-02에서 조회하므로 `02·14`로 표시한다. 모든 PK는 NOT NULL이다. FK는 삭제 제한을 기본으로 하고 6장의 순서로 정리한다. 열거된 상태·종류는 CHECK로 제한한다. 별도 색인이 없으면 PK와 유일 제약의 색인을 먼저 사용한다.

### 3.1 tenant_state

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
|---|---|---|---|---|---|
| `singleton_id` | integer | N | `1` | 지역 안에서 한 자리만 사용 | 04·05·06·08·09·10·11·14·15 |
| `status` | varchar(24) | N | — | 실제 상태 | 04·05·08·09·10·11·14·15·16 |
| `decision_flags` | jsonb | N | — | F-TNT-14의 현재 업무별 허용값 | 04·05·09·10·15·16 |
| `applied_no` | bigint | N | — | 실제 적용 번호 | 05·15·16 |
| `applied_at` | timestamptz | N | — | 실제 효력 발생 시각 | 05·15 |
| `change_no` | bigint | N | — | 예약 변경·취소도 포함한 최신 번호 | 05·15 |
| `reservation_no` | bigint | Y | — | 남아 있는 예약 번호. EV-TNT-02의 예약 번호(예약을 등록한 변경 번호, 숫자) | 05·15 |
| `scheduled_status` | varchar(24) | Y | — | 적용 전 상태 | 05·15 |
| `scheduled_flags` | jsonb | Y | — | 예약된 판정값 | 05·15 |
| `scheduled_at` | timestamptz | Y | — | 예정 시각 | 05·15 |
| `checked_at` | timestamptz | Y | — | 원본과 마지막으로 대조한 시각 | 05·15·16 |
| `migration_scope` | varchar(16) | N | `'UNKNOWN'` | 승인된 전환 대상 유무. 이관할 회원 수와 별개이며 미확인은 UNKNOWN | 06·08·15·16 |
| `scope_org_ids` | jsonb | Y | — | 승인된 기존 운영기관 코드 목록. 대상 없음은 빈 배열 | 06·08·15·16 |
| `scope_ref` | text | Y | — | 지역별 전환 대상·전국 코드 대조 결과를 포함하는 승인 판 참조 | 06·08·15·16 |
| `scope_confirmed_at` | timestamptz | Y | — | 대상 목록 또는 대상 없음을 확인한 시각 | 06·08·15·16 |
| `service_opened_at` | timestamptz | Y | — | 서비스 개시 시각. 최초 활성 전환의 실제 적용 시각을 한 번만 기록. 회원 기한은 이 값에서 1년 또는 3년 | 05·08·09·10·15 |

- **PK**: `singleton_id`
- **검사 제약**: singleton_id = 1. 예약 네 값은 전부 NULL 또는 전부 필수다. 예약 번호는 Tenant 원본의 범위(0~9,007,199,254,740,991)를 따른다. 현재 상태 다섯 가지 중 예약 대상은 운영 중지(`PAUSED`)와 운영 종료(`ENDED`)뿐이다. 두 번호는 서로 다른 의미이므로 하나로 합치지 않는다(D-ITG-21).
- **전환 대상**: F-ITG-06은 해당 지역의 승인 근거·판을 확인하고 중복 없는 기관 코드 문자열 목록, 대상 구분과 확인 시각을 한 트랜잭션으로 저장한다. `UNKNOWN`은 세 근거가 모두 NULL이다. `NONE`은 빈 배열, `REQUIRED`는 한 곳 이상이며 둘 다 승인 근거와 확인 시각이 필수다. 승인 철회 시 UNKNOWN으로 되돌린다. Tenant 상태 동기화나 재기동 시 이 네 열을 초기화하지 않는다. 전국 코드 대조에 실패했거나 승인 판을 확인할 수 없다면 해당 원천을 읽거나 전송하지 않는다. F-ITG-08은 전환 대상 기관의 검증을 통과시키지 않는다.
- **전환 조회**: F-ITG-08은 승인된 목록과 각 기관의 최신 승인 판을 같은 시점에 읽는다. 유효한 NONE만 대상 없음이다. 지역·근거가 모순되거나 대상 자체를 확인할 수 없으면 확인 불가다. 목록에 있는 기관의 설정·자료가 없다고 그 기관을 집계에서 빼지 않는다(D-ITG-34).
- **마감 명단·확정본 검증 조건** · `guard_final_scope`는 `ROSTER`·`FINAL` 판의 검증 시작(`CONVERTING`)과 검증 완료(`VERIFIED`)를 전환 대상이 `REQUIRED`이고 승인 목록에 있는 기관에만 허용한다. 준비본·마감 명단·종료 확정본은 같은 이관 번호에서 서로 바꾸지 않는다. 전환 대상이 없는 신규 지역은 마감 명단과 확정본을 받지 않는다.
- **서비스 개시 시각** · F-ITG-05가 EV-TNT-02의 활성 적용 확정을 처음 반영할 때 그 실제 적용 시각을 `service_opened_at`에 한 번 기록한다. `ck_tenant_opened`는 활성·운영 중지·운영 종료에서만 값을 허용하고, `guard_service_opened`는 기록한 값을 바꾸거나 비우지 못하게 한다. 운영 중지 뒤 재개로 다시 활성이 돼도 바꾸지 않는다. 회원별 보관 연수(1년 또는 3년)를 별도 내부 API로 Account에 전달하고 양쪽에서 최초 개시 시각에 해당 연수를 더해 판정한다(D-ITG-49·51, D-ACC-67).
- **조건부 갱신**: 더 큰 변경 번호의 예정 등록·교체·취소는 예약 네 값을 통지의 예정으로 통째로 바꾸고 예정이 없으면 함께 비운다(D-ITG-44). 현재 상태는 최신 변경 번호와 별도로 현재 적용 번호가 더 클 때만 바꾸고 직전 적용 번호를 확인한다. 적용 확정과 해당 후속 처리 예약을 한 트랜잭션으로 저장한다. 누락·역전은 F-TNT-14로 대조한다. 이 사본만으로 등록을 허가하지 않는다(D-ITG-02·14·35).
- **등록 대기 코드**: Tenant의 ‘등록 대기’는 이 테이블과 Bike·Station의 `tenant_snapshot` 모두 tenant 원본 코드 `REGISTERED`로 저장한다.

**값 목록**

| 컬럼 | 값 | 기능명세서의 이름 |
|---|---|---|
| `status` | `REGISTERED` | 등록 대기 |
| `migration_scope` | `UNKNOWN` | 대상 확인 불가 |
| `migration_scope` | `NONE` | 기존 운영기관 없음 확인 |
| `migration_scope` | `REQUIRED` | 전환 대상 기관 있음 |
| `status` | `READY` | 준비 |
| `status` | `ACTIVE` | 활성 |
| `status` | `PAUSED` | 운영 중지 |
| `status` | `ENDED` | 운영 종료 |
| `scheduled_status` | `PAUSED` | 운영 중지 |
| `scheduled_status` | `ENDED` | 운영 종료 |

#### 3.1.1 tenant_followup · 실제 적용 후속 작업

상태 적용 트랜잭션에서는 예약만 남긴다. 실행기는 미완료 예약을 3.25의 `recovery_task`에 TENANT·적용 번호·작업 종류로 한 번만 이관한다. 실행 선점·재시도는 복구 작업에서만 관리하며 예약의 `completed_at`은 업무 완료 후에 기록한다.

지역은 스키마로 구분한다. `applied_no`(실제 적용 번호), `task`(작업 종류)를 기본 키로 사용한다. `reserved_at`은 예약 시각이고 `completed_at`은 완료 전까지 비어 있다. 적용 확정과 예약은 함께 커밋하며 예약의 등록·교체·취소만으로는 작업을 추가하지 않는다. 뒤늦은 적용 확정이 더 최신인 예정을 덮지 않는다. 최신 사본보다 늦게 도착한 APPLY 통지는 통지의 적용 번호와 상태로 누락 작업만 예약하고 사본을 되돌리지 않는다. 원본 대조 시 기존 사본의 적용 번호도 확인해 운영 종료를 포함한 누락 예약을 복구하며 완료 기록은 유지한다.

| 상태 | 예약 작업 |
|---|---|
| REGISTERED | 없음 |
| READY | 자산 확인, 정책 초안 준비, 회원 자료 준비 |
| ACTIVE | 누락 보충, 계정 등록 재개, 권리 전송 조건 확인 |
| PAUSED | 정책·회원 처리 중지. 자산 접수는 유지 |
| ENDED | 등록 차단, 기발송 자산 결과 확인, 회원 임시 본문 파기(회원번호 없는 대기·보류는 D-ITG-55 대조 후) |

전환 대상이 없으면 정책·회원 준비와 계정·권리 재개를 생략한다. 대상 미확인 시 예약은 실행 허가를 뜻하지 않는다. 실행자는 해당 작업의 선행 조건, 최신 상태와 기처리 결과를 다시 확인한다.

준비·활성 시 자산 대조는 유효한 지역 설정별로 미접수 여부를 확인한다. 이미 접수한 제출은 설정 기한이 끝나도 대조한다. 접수 근거가 없거나 유효한 미접수 거절 기록 또는 처리 중인 제출이 남아 있으면 완료하지 않는다. 검증 실패는 정정본이 필요하다. 반영 보류는 이전 제출에서 미등록 행을 재개해 성공하거나 뒤이은 정정 이력에서 같은 단계·같은 원천 구분값의 성공을 확인해야 한다. 설치 매핑에서 비콘 번호가 바뀌었다면 같은 대여소의 설치 행이 원래 단계와 정정 단계에 각각 한 건일 때만 정정 성공으로 인정한다. 철거 행이나 설치 대상이 여러 개인 경우에는 이 예외를 적용하지 않는다. 게시 기록에 따른 재통지는 자료 준비 작업이 맡는다. 전송과 누락 보충은 F-ITG-04의 기존 반영 작업에서만 실행하고, CHECK_ASSETS와 FILL_MISSING은 결과 대조 후에만 완료 시각을 기록한다.

### 3.2 source_config

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
|---|---|---|---|---|---|
| `config_id` | varchar(40) | N | — | 지역 설정 번호 | 01·02·03·06·07·08·13·15·16 |
| `legacy_org_id` | varchar(40) | N | — | 기존 운영기관 고정 코드 | 01·02·06·07·08·09·12·13·15·16 |
| `source_system_id` | varchar(40) | N | — | 원천 시스템 고정 코드 | 01·06~11·13·15·16 |
| `data_kind` | varchar(24) | N | — | 읽을 수 있는 자료 구분 | 01·03·06·07·08·13·15·16 |
| `format_version` | varchar(40) | N | — | 승인한 파일 규격 버전 | 01·03·06·07·08·13·15·16 |
| `mapping_version` | varchar(40) | N | — | 원천 코드·열·단위 대응표 버전 | 03·06·07·08·13·15·16 |
| `location_ref` | text | N | — | 비공개 S3에서 승인한 지역·종류의 위치 참조. 인증 정보 제외([경로안](Integration_기능명세서.md#itg-migration-s3)) | 01·03·06·07·13·15·16 |
| `valid_from` | timestamptz | N | — | 수집 허용 시작 | 01·06·07·13·15·16 |
| `valid_until` | timestamptz | Y | — | 수집 허용 종료가 정해졌을 때 | 01·06·07·13·15·16 |
| `is_number_reused` | boolean | N | — | 회원번호 재사용 가능 여부. 재사용하지 않는다는 근거가 없으면 참 | 06·07·08·09 |

- **PK**: `config_id`
- **유일 제약**: `uq_cfg_version (source_system_id, data_kind, format_version, mapping_version, valid_from)`. 동일 설정 중복 생성 방지(D-ITG-30). 한 시스템의 소속 기관 변경과 같은 종류의 기간 중첩은 설정 적용 시 시스템별 직렬 검사로 차단한다(R-ITG-05). 지역 스키마만으로 다른 지역과의 충돌을 막을 수 없다. 배포 전 Integration 담당자는 전체 지역의 승인 목록에서 기존 기관·시스템 조합이 동일한 실제 원천에만 할당되며 재참여한 원천이 기존 코드를 유지하는지 확인한다. 지갑 번호가 지역별로 겹치는 별도 원천에는 시스템 코드를 분리한다. 지역 서비스는 이 검사를 통과한 승인 판과 자신의 설정을 대조한다. 타 지역 DB는 읽지 않는다.
- **검사 제약**: 기관·시스템 코드는 대문자 영문·숫자·밑줄 1~40자. valid_until이 있으면 valid_from보다 뒤다. 선택한 설정 버전은 새 설정으로 덮어쓰지 않는다. 복구 시 승인된 위치·버전·기한을 모두 대조한다(D-ITG-30).

**값 목록**

| 컬럼 | 값 | 기능명세서의 이름 |
|---|---|---|
| `data_kind` | `DATASET` | 대여소·자전거 |
| `data_kind` | `BEACON` | 비콘 목록 |
| `data_kind` | `MAPPING` | 설치 매핑 |
| `data_kind` | `PUBLIC` | 공개 자료 |
| `data_kind` | `MEMBER` | 이관 대상 회원·권리 |
| `data_kind` | `POLICY` | 개인 자료를 제외한 운영 정책·요금제·판매 상품 |

### 3.3 asset_submission

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
|---|---|---|---|---|---|
| `submission_id` | varchar(40) | N | — | 접수 번호 | 01~06·13·14·15 |
| `config_id` | varchar(40) | N | — | 승인된 설정 | 01·03·06·15 |
| `correction_ref` | text | Y | — | 정정 사유 근거. 이전 제출이 있으면 필수, 최초 제출은 비움 | 01·02·15 |
| `previous_id` | varchar(40) | Y | — | 원본 내용 변경 시 이전 제출 | 01·02·03·13·15 |
| `legacy_org_id` | varchar(40) | N | — | 입력의 소속 기관. 설정의 소속과 일치 확인 | 01·02·06 |
| `kind` | varchar(24) | N | — | 제출 유형 | 01·02·03·04·06·13·14·15 |
| `bundle_id` | varchar(40) | N | — | 게시한 자료 묶음 번호 | 01·02·06 |
| `source_version` | varchar(40) | N | — | 자료 버전 | 01·02·03·06·13·15 |
| `content_hash` | varchar(64) | N | — | 원래 완료 목록의 내용 확인값 | 01·03·06·15 |
| `notice_hash` | varchar(64) | Y | — | API-ITG-12 키·목록 SHA-256·만료 시각의 확인값. 기존 로컬 접수는 NULL | 01 |
| `accepted_at` | timestamptz | N | — | 접수 시각 | 01·02 |
| `accepted_change_no` | bigint | Y | — | 접수 당시 Tenant 최신 변경 번호(양수). 도입 전 접수만 NULL | 01 |
| `status` | varchar(24) | N | `RECEIVED` | 제출 전체 상태 | 01~06·13·14·15 |
| `job_id` | varchar(40) | Y | — | 최초 등록 때 고정하는 단계 공통 작업 번호 | 02·04·05·14·15 |
| `resume_seq` | bigint | N | `0` | 최초 0, 제출을 재개할 때만 증가 | 02·04·14·15 |
| `read_failures` | integer | N | `0` | 파일 읽기 실패 횟수 | 03·15 |
| `save_failures` | integer | N | `0` | 검증 결과 저장 실패 횟수 | 03·15 |
| `next_attempt_at` | timestamptz | Y | — | 대기 중인 자동 복구 시각 | 02·03·04·05·15 |

- **PK**: `submission_id`
- **FK**: `config_id → source_config.config_id`, `previous_id → asset_submission.submission_id`
- **유일 제약**: `uq_sub_input (legacy_org_id, kind, bundle_id, source_version)`. 같은 키의 확인값이 다르면 거절하고 같으면 최초 번호를 쓴다. `uq_sub_job (job_id)`로 작업을 한 제출에 고정한다(D-ITG-09·20).
- **색인**: `ix_sub_retry (next_attempt_at) WHERE next_attempt_at IS NOT NULL`. 미처리 제출만 찾는다(D-ITG-35).
- **검사 제약**: 순번·실패 수는 0 이상, 자기 정정 참조 금지. 정정 전후의 기관과 자료 종류는 복합 FK로 고정한다. 이전 판과의 순환은 같은 묶음을 잠그고 검사한다. 반영 중·반영 완료 또는 재개 순번이 부여된 제출에는 작업 번호가 필요하다. 검증에 진입할 때 다음 복구 시각을 남긴다. F-ITG-15가 기동과 5분 점검 때 지난 작업을 확인한다. 원본 판·상태·기록한 복구 시각이 여전히 같을 때만 행 잠금 아래 후속 작업을 맡는다. 이미 끝난 시도의 늦은 결과는 버린다. 검증 결과와 READY 전환은 VALIDATING 조건으로 함께 저장한다(D-ITG-12).

**값 목록**

| 컬럼 | 값 | 기능명세서의 이름 |
|---|---|---|
| `kind` | `DATASET` | 대여소·자전거 |
| `kind` | `BEACON` | 비콘 목록 |
| `kind` | `MAPPING` | 설치 매핑 |
| `status` | `RECEIVED` | 접수 |
| `status` | `VALIDATING` | 검증 중 |
| `status` | `INVALID` | 검증 실패 |
| `status` | `READY` | 반영 대기 |
| `status` | `APPLYING` | 반영 중 |
| `status` | `HELD` | 반영 보류 |
| `status` | `COMPLETE` | 반영 완료 |

- **자산을 등록할 때 주고받는 번호** Integration이 부여한 작업 번호(`job_id`), 묶음 번호(`batch_no`), 재개 순번(`resume_seq`)은 Bike와 Station에서도 그대로 쓴다. `asset_row.line_no`를 두 서비스의 `rows[].rowNo`로 보내고 수신 측은 `row_no`로 보관한다. CSV의 첫 논리 레코드가 헤더 1번, 첫 데이터가 2번이다. 인용부호 안의 줄바꿈은 새 레코드로 세지 않는다. 파일을 나눠 보내도 행 번호를 다시 매기지 않는다. 이 번호들은 서비스 간 결과를 대조하는 값이며 다른 서비스의 테이블에 외래키를 걸지 않는다.

### 3.4 asset_stage

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
|---|---|---|---|---|---|
| `stage_id` | varchar(40) | N | — | 단계 번호 | 01~05·14·15 |
| `submission_id` | varchar(40) | N | — | 접수 번호 | 01~05·14·15 |
| `kind` | varchar(24) | N | — | 단계 구분 | 01~05·14·15 |
| `file_ref` | text | N | — | 허용 위치 내부의 불변 파일 참조 | 01·02·03·15 |
| `file_bytes` | bigint | N | — | 원본 바이트 수 | 01·03·06 |
| `file_hash` | varchar(64) | N | — | 파일 재확인용 값 | 01·03·06·15 |
| `row_count` | integer | N | — | 원본 데이터 행 수 | 01·03·04·06·14 |
| `batch_count` | integer | N | `0` | 최초 전송 전 확정한 묶음 수 | 04·15 |
| `status` | varchar(24) | N | `WAITING` | 등록 단계의 처리 상태 | 01~05·14·15 |
| `last_seq` | bigint | Y | — | 상대 서비스가 확인한 마지막 순번. 미확인과 0 구분 | 04·14·15 |
| `next_cursor` | text | Y | — | 결과의 다음 위치. 순번 변경 시 초기화 | 04·14·15 |
| `confirmed_rows` | integer | N | `0` | 진행 정체 감지용 마지막 확정 행 수 | 04·14·15 |
| `progress_at` | timestamptz | Y | — | 처리 개시 또는 확정 행 수 최종 증가 시각 | 04·15 |
| `timeout_count` | integer | N | `0` | 연속 무응답 수. 처리 중 응답은 제외 | 04·15 |
| `last_checked_at` | timestamptz | Y | — | 최종 결과 조회 시각 | 04·05·14·15 |
| `next_check_at` | timestamptz | Y | — | 처리 중·미확정 결과의 다음 확인 시각 | 02·04·05·14·15 |

- **PK**: `stage_id`
- **FK**: `submission_id → asset_submission.submission_id`
- **유일 제약**: `uq_stage_file (submission_id, kind)`. 작업 번호가 같아도 대여소와 자전거의 진행률과 결과를 분리한다(D-ITG-09·16).
- **색인**: `ix_stage_poll (next_check_at) WHERE next_check_at IS NOT NULL`. 처리 중 조회와 운영 종료 후 대조에 사용한다(D-ITG-15·32).
- **검사 제약**: 건수·크기는 0 이상, 확정 행 수는 전체 입력 행 수 이하다. SKIPPED는 행·묶음 수가 모두 0이다. SENDING·PROCESSING에는 다음 확인 시각이 필수다. 최초 전송 전에 같은 트랜잭션으로 대상·순서·요청 시작 시각과 복구 시각을 남긴다. 전송 직전에 중단돼도 결과부터 조회한다. 접수 트랜잭션에서 서비스가 제출 종류별 단계 집합을 확인한다. DATASET은 STATION·BIKE 두 단계, BEACON과 MAPPING은 각각 같은 이름의 한 단계만 둔다. SQL의 유일 제약은 단계 중복만 막는다. 한쪽이 빈 정정본도 두 단계를 만들고 R-ITG-02 조건에서만 빈 단계를 SKIPPED로 둔다. 파일당 10,000,000바이트 시험 상한은 접수 시 검사한다(D-ITG-11).

**값 목록**

| 컬럼 | 값 | 기능명세서의 이름 |
|---|---|---|
| `kind` | `STATION` | 대여소 |
| `kind` | `BIKE` | 자전거 |
| `kind` | `BEACON` | 비콘 등록 |
| `kind` | `MAPPING` | 설치·철거 |
| `status` | `WAITING` | 대기 |
| `status` | `SKIPPED` | 해당 없음 |
| `status` | `SENDING` | 전송 중 |
| `status` | `PROCESSING` | 처리 중 |
| `status` | `UNKNOWN` | 결과 미확정 |
| `status` | `FINISHED` | 모든 행 판정 완료 |

### 3.5 asset_batch

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
|---|---|---|---|---|---|
| `batch_id` | varchar(40) | N | — | 묶음 내부 번호 | 04·14·15 |
| `stage_id` | varchar(40) | N | — | 대상 단계 | 04·14·15 |
| `batch_no` | integer | N | — | 전송용 묶음 순서 | 02·04·14·15 |
| `row_count` | integer | N | — | 포함된 행 수 | 04·15 |
| `payload_hash` | varchar(64) | N | — | 최초 전송 대상과 값의 확인값 | 04·15 |
| `sent_at` | timestamptz | Y | — | 최초 요청 시각 | 04·14·15 |
| `accepted_at` | timestamptz | Y | — | 상대 서비스의 접수 확인 시각 | 04·15 |

- **PK**: `batch_id`
- **FK**: `stage_id → asset_stage.stage_id`
- **유일 제약**: `uq_batch_no (stage_id, batch_no)`. 같은 묶음을 다시 보낼 때 대상과 확인값을 고정한다(D-ITG-04·09).
- **검사 제약**: 묶음 순서는 1 이상, 접수 확인 시각은 최초 전송 시각 이상, 행 수는 1~5,000. 행 목록과 실제 건수는 발송 전에 대조한다(B.1). 접수 시각만으로 성공을 집계하지 않는다.

### 3.6 asset_row

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
|---|---|---|---|---|---|
| `row_id` | varchar(40) | N | — | 내부 행 번호 | 02·03·04·14·15 |
| `stage_id` | varchar(40) | N | — | 검증 대상 단계 | 01·02·03·04·14·15 |
| `batch_id` | varchar(40) | Y | — | 검증 통과 후 묶음 배정 | 04·14·15 |
| `line_no` | integer | N | — | 자산 CSV 논리 레코드 번호. 헤더 1, 데이터 2부터 | 02·03·04·14·15 |
| `source_key` | text | Y | — | 앞뒤 공백을 뺀 파일 내부 구분값(UTF-8 1~2,048바이트) 또는 고정 비콘 번호 | 01·03·04·14·15 |
| `device_key_hash` | varchar(64) | Y | — | 자전거 공개키 중복 대조용 값 | 03 |
| `validated_data` | jsonb | Y | — | 통과한 입력만 재구성할 수 있는 값 | 02·03·04·15 |
| `status` | varchar(24) | N | — | 검증·등록 결과 | 01·02·03·04·14·15 |
| `assigned_id` | varchar(40) | Y | — | 발급된 자전거·대여소 번호 또는 비콘 식별값 | 01·02·04·14·15 |
| `beacon_status` | varchar(16) | Y | — | 비콘 목록·설치 매핑 성공 시점의 상태. UNINSTALLED 미설치, INSTALLED 설치, REMOVED 철거 | 02·04·14 |
| `result_seq` | bigint | Y | — | 판정을 받았던 순번 | 04·14·15 |
| `reason_code` | varchar(40) | Y | — | 행 실패 또는 미등록 사유 | 02·03·04·14·15 |
| `final_proof` | text | Y | — | 종료 뒤 마지막 저장 가능성도 없음을 확인한 근거 | 02·14 |
| `checked_at` | timestamptz | Y | — | 해당 행의 결과 확인 시각 | 04·14·15 |

- **PK**: `row_id`
- **FK**: `stage_id → asset_stage.stage_id`, `batch_id → asset_batch.batch_id`
- **유일 제약**: `uq_row_line (stage_id, line_no)`. 같은 파일의 오류 행을 반복 저장하지 않는다(D-ITG-12). `uq_row_key (stage_id, source_key), uq_row_pubkey (stage_id, device_key_hash)`는 각각 검증 통과 행에만 적용하는 부분 유일 색인이다. 조건은 validated_data IS NOT NULL이며 공개키는 값이 있는 경우만 비교한다(D-ITG-08).
- **색인**: `ix_row_batch (batch_id, line_no)`로 누락된 묶음을 같은 순서로 복원한다(D-ITG-09).
- **검사 제약**: 행 번호는 2 이상이다. 헤더·파일 오류는 예외 기록으로 남긴다. 검증 실패 외에는 원본 구분값과 검증값이 필요하다. 검증 전에 모든 CSV 필드에서 U+0000을 검사한다. 손상된 헤더는 열 번호만 남긴다. 구분값이 비었거나 2,048바이트를 넘거나 데이터 행에 U+0000이 있으면 해당 행을 기록할 때 INVALID로 남기고 구분값·검증값을 NULL로 둔다. 행과 열·실패 사유는 예외에서 찾는다. 원본 키를 잘라서 중복을 판정하지 않는다. 성공·실패에는 묶음·결과 순번·확인 시각이 필요하다. 성공만 발급 번호를 가지며 실패에는 사유가 있어야 한다. 최종 미등록에는 묶음·확인 시각·공백이 아닌 근거가 필요하다. 비콘 상태는 비콘 관련 단계의 성공에만 필수이며 단계는 서비스가 함께 대조한다. 원본 CSV를 복제하지 않는다. 입력 오류는 같은 구분값이어도 별도 행으로 남긴다. 단계별 검증값은 대여소의 이름·주소·좌표·행정 코드·거치대 수·선택 운영시간·휴무, 자전거의 일반형·전기형과 공개키, 고정 비콘 번호 또는 설치·철거와 대여소 번호다. 비밀키는 받지 않는다(D-ITG-01·06·17).
- 묶음이 속한 단계와 행의 단계가 같은지, 해당 응답이 현재 처리 순번인지 한 트랜잭션에서 검사한다. 성공한 번호는 유지하고 최종 미등록은 원본의 증거가 있어야 한다. 같은 대여소의 교체 두 행을 대여소 번호만으로 막지 않는다(D-ITG-03·32).

**값 목록**

| 컬럼 | 값 | 기능명세서의 이름 |
|---|---|---|
| `status` | `INVALID` | 검증 오류 |
| `status` | `VALID` | 검증 통과 |
| `status` | `PENDING` | 처리 중 |
| `status` | `SUCCESS` | 등록 성공 |
| `status` | `FAILED` | 등록 실패 |
| `status` | `UNKNOWN` | 결과 미확정 |
| `status` | `NOT_REGISTERED` | 최종 미등록 |

### 3.7 asset_resume

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
|---|---|---|---|---|---|
| `submission_id` | varchar(40) | N | — | 재개 순번을 올리는 제출 | 02·04·14·15 |
| `row_count` | integer | N | — | 고정한 대상 행 수 | 04·15 |
| `resume_id` | varchar(40) | N | — | 재개 처리 번호 | 02·04·14·15 |
| `stage_id` | varchar(40) | N | — | 대상 단계 | 02·04·14·15 |
| `resume_seq` | bigint | N | — | 제출에서 부여한 순번 | 02·04·14·15 |
| `row_set_hash` | varchar(64) | N | — | 대상 행과 원본값을 고정한 확인값 | 04·15 |
| `reason_ref` | text | N | — | 통신 복구 또는 오류 해소 근거 | 02·04·15 |
| `requested_at` | timestamptz | Y | — | 최초 전송 | 02·04·14·15 |
| `accepted_at` | timestamptz | Y | — | 수신 확인. 유실 시 같은 순번으로 복구 | 02·04·14·15 |
| `rejected_at` | timestamptz | Y | — | 재개 전체 거절 확인 시각. 접수 응답 유실과 구분 | 04·14·15 |

- **PK**: `resume_id`
- **FK**: `stage_id → asset_stage.stage_id`
- **유일 제약**: `uq_resume_seq (submission_id, resume_seq)`. 등록 단계와 제출을 고정한다. 제출을 잠그고 재개 순번을 한 번만 증가시킨 뒤 대상 집합과 함께 저장한다. 조회에는 재개 순번을 넣지 않는다(D-ITG-13).
- **검사 제약**: 순번은 양수다. 대상은 1~5,000행이다. 앞 순번 대조를 끝내고 지점의 비콘 교체 단위를 보존해 다음 순번에 담는다. 서비스가 재개 대상을 확정할 때 성공한 행을 제외하고 미등록 확인과 사유 해소를 대조한다. 대상 수와 실제 연결 행 수를 저장 전에 대조한다. 제출과 단계는 복합 FK로 묶는다. 접수 확인은 최초 요청 시각보다 이를 수 없다. 운영 종료 후 미확정 요청은 재전송하지 않는다(D-ITG-32).
- **재개 거절**: 최초 전송 이후의 접수·거절 확인 시각은 동시에 기록할 수 없다. 응답이 없으면 둘 다 비운다. 명시적으로 전체 거절된 순번은 재전송하거나 해당 단계의 처리 순번으로 세지 않는다. 거절 시도에 행 결과를 추가하지 않고, 기존 결과를 조회해 미등록 및 원인 해소가 확인된 행만 새 순번에 담는다. 응답 유실은 원래 순번과 행 집합으로 확인한다.

### 3.8 asset_resume_row

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
|---|---|---|---|---|---|
| `stage_id` | varchar(40) | N | — | 요청과 원본 행의 공통 단계 | 04·14·15 |
| `resume_id` | varchar(40) | N | — | 재개 요청 | 02·04·14·15 |
| `row_id` | varchar(40) | N | — | 미등록이 확인된 행 | 02·04·14·15 |
| `result_code` | varchar(24) | Y | — | 해당 순번의 최종 판정 | 02·04·14·15 |
| `confirmed_at` | timestamptz | Y | — | 해당 시도의 결과 확인 시각 | 02·04·14·15 |

- **PK**: `resume_id`, `row_id`
- **FK**: `(resume_id, stage_id) → asset_resume(resume_id, stage_id)`, `(row_id, stage_id) → asset_row(row_id, stage_id)`
- 복합 PK로 한 재개 안에서 중복을 막는다. 재개 요청·행의 단계가 같고 원본이 같아야 한다. 결과 코드와 확인 시각은 함께 기록한다. 한 행의 여러 차례 재개 결과는 덮어쓰지 않는다(D-ITG-03·13).
- **색인**: `ix_rr_row (row_id, resume_id)`. 최종 미등록 여부를 확인할 때 과거 시도를 찾는다(D-ITG-32).

**값 목록**

| 컬럼 | 값 | 기능명세서의 이름 |
|---|---|---|
| `result_code` | `SUCCESS` | 성공 |
| `result_code` | `FAILED` | 실패 |
| `result_code` | `NOT_REGISTERED` | 최종 미등록 |

### 3.9 conversion

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
|---|---|---|---|---|---|
| `conversion_id` | varchar(40) | N | — | 변환 번호 | 01·02·13 |
| `bundle_id` | varchar(40) | N | — | 접수 전 자료 묶음 번호 | 01·02·13 |
| `source_version` | varchar(40) | N | — | 원본 자료 버전 | 01·02·13 |
| `config_id` | varchar(40) | N | — | 적용한 지역별 자료 설정 | 02·13 |
| `submission_id` | varchar(40) | Y | — | 접수 후 연결된 번호 | 01·02·13 |
| `source_ref` | text | N | — | 원본 출처와 버전 식별 자료 | 01·02·13 |
| `as_of` | timestamptz | N | — | 원천 기준 시각 | 01·02·13 |
| `region_ref` | varchar(40) | N | — | 공개기관 지역 코드. 현재 지역 설정으로 확인 | 01·02·13 |
| `mapping_version` | varchar(40) | N | — | 대조한 행정 코드 대응표 | 02·13 |
| `status` | varchar(24) | N | — | 검토 결과 | 01·02·13 |
| `output_hash` | varchar(64) | Y | — | 등록용으로 변환한 파일의 확인값 | 01·13 |

- **PK**: `conversion_id`
- **FK**: `config_id → source_config.config_id`, `submission_id → asset_submission.submission_id`
- **유일 제약**: `uq_conversion_source (config_id, source_ref, as_of, mapping_version)`. 같은 판·같은 기준의 재시작 시 기존 결과를 찾는다. 참조는 불변 원본 버전을 포함한다(D-ITG-30·31).
- `as_of`는 원천 자료의 기준 시각이다. 대여소 번호 정정의 승인과 적용은 [항목별 근거](#310-converted_field)에 기록한다. 변환 상태만으로 승인 여부를 판단하지 않는다.
- **색인**: `ix_conversion_bundle (bundle_id, source_version)`으로 제출 전에도 결과를 찾는다. READY와 자전거만 남은 정정본의 NO_NEW는 접수 시 제출 번호를 연결한다. `ix_conversion_submission (submission_id)`. 접수 자료의 출처를 역추적한다(D-ITG-18).

**값 목록**

| 컬럼 | 값 | 기능명세서의 이름 |
|---|---|---|
| `status` | `READY` | 제출 가능 |
| `status` | `INCOMPLETE` | 보완 필요 |
| `status` | `REFERENCE` | 참고 전용 |
| `status` | `NO_NEW` | 이미 등록돼 신규 대상이 없음 |

### 3.10 converted_field

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
|---|---|---|---|---|---|
| `field_id` | varchar(40) | N | — | 항목 근거 번호 | 02·13 |
| `conversion_id` | varchar(40) | N | — | 변환 번호 | 01·02·13 |
| `line_no` | integer | N | — | 원천 행 위치 | 01·02·13 |
| `field_name` | text | N | — | 검토 항목 이름 | 01·02·13 |
| `source_ref` | text | N | — | 해당 필드의 출처·원본 위치 | 02·13 |
| `source_value` | text | Y | — | 원본값. 누락 시 NULL | 02·13 |
| `converted_value` | text | Y | — | 단위를 맞춘 값. 변환 불가 시 NULL | 01·02·13 |
| `unit` | text | Y | — | 적용할 단위 | 02·13 |
| `disposition` | varchar(24) | N | — | 입력 행의 검토 구분 | 01·02·13 |
| `explanation` | text | Y | — | 보완 근거·실패 사유·참고식과 관측 기간 | 02·13 |
| `row_id` | varchar(40) | Y | — | 실제 제출로 이어진 경우의 행 | 02·03·13 |
| `station_identity_id` | varchar(40) | Y | — | 공개 자료 번호를 정정할 기존 대여소 연결 | 04·13 |
| `effective_at` | timestamptz | Y | — | 정정 적용 시작 시각(포함) | 04·13 |
| `approved_at` | timestamptz | Y | — | 정정 승인 시각. 승인 전에는 NULL | 04·13 |
| `supersedes_field_id` | varchar(40) | Y | — | 같은 연결·적용 시각에 대체하는 이전 정정 근거 번호 | 04·13 |

- **PK**: `field_id`
- **FK**: `conversion_id → conversion.conversion_id`, `row_id → asset_row.row_id`
- **정정 대상** · `station_identity_id → asset_identity.identity_id`. 기등록 대여소의 `stationNo` 정정 행에만 대상과 적용 시각을 함께 넣고 `row_id`는 비운다. 최초 등록과 다른 항목에는 정정용 네 칸을 모두 비운다(`ck_conv_station_revision`).
- **대체 관계** · `(supersedes_field_id, station_identity_id, effective_at)`는 같은 표의 `(field_id, station_identity_id, effective_at)`를 참조한다(`uq_conv_station_revision`). 같은 연결·같은 적용 시각의 이전 근거만 지정하며 자기 참조를 금지한다. 승인할 때 해당 연결을 잠그고 승인된 이전 근거가 맞는지, 순환이 없는지 확인한다. 승인된 근거는 덮어쓰지 않는다.
- **색인** · `ix_conv_station_revision (station_identity_id, effective_at DESC)`로 연결별 승인된 정정을 찾는다.
- **유일 제약**: `uq_conv_field (conversion_id, line_no, field_name, source_ref)`. 자료별 필드 근거를 구분한다. 한 행의 검토 구분은 동일하게 저장하고, 합계는 고유 행 수로 대조한다. 참고값으로 등록 수량을 만들지 않는다(D-ITG-18·31).

**값 목록**

| 컬럼 | 값 | 기능명세서의 이름 |
|---|---|---|
| `disposition` | `CANDIDATE` | 등록 후보 |
| `disposition` | `EXISTING` | 기등록 제외 |
| `disposition` | `INCOMPLETE` | 보완 필요 |
| `disposition` | `REFERENCE` | 참고 전용 |

### 3.11 asset_identity

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
|---|---|---|---|---|---|
| `identity_id` | varchar(40) | N | — | 검증한 대응 번호 | 01·04·09·10·11·13 |
| `row_id` | varchar(40) | Y | — | 일괄 등록 근거. 직접 등록은 별도 증거 | 01·04·13 |
| `source_system_id` | varchar(40) | N | — | 원천 시스템 | 01·04·09·10·11·13·15 |
| `asset_kind` | varchar(24) | N | — | 자산 구분 | 01·04·09·10·11·13·15 |
| `legacy_asset_id` | text | N | — | 원천 고정 번호. 파일 내부 행 구분값과 다름 | 01·04·09·10·11·13·15 |
| `moduta_asset_id` | varchar(40) | N | — | 대여소는 `station_id`, 자전거는 몸체·QR의 `bike_no`. Bike 내부 `bike_id`는 쓰지 않음 | 01·04·09·10·11·13·15 |
| `valid_from` | timestamptz | N | — | 연결 시작 시각 | 01·04·09·11·13·15 |
| `valid_until` | timestamptz | Y | — | 연결 종료 시각. 현재 사용 중이면 NULL | 01·04·09·11·13·15 |
| `mapping_version` | varchar(40) | N | — | 대응 자료 버전 | 01·04·09·11·13 |
| `evidence_ref` | text | N | — | 등록 결과 또는 기관이 확인한 직접 등록 근거 | 01·04·13 |

- **PK**: `identity_id`
- **FK**: `row_id → asset_row.row_id`
- **유일 제약**: `uq_asset_time (source_system_id, asset_kind, legacy_asset_id, valid_from)`. 최초 등록 시에도 같은 번호의 시작 시각을 중복 허용하지 않는다(D-ITG-18·25).
- **[대여소 공개 자료 번호 조회](Integration_API명세서.md#api-itg-11)(F-ITG-04, D-ITG-61)** · 지역 스키마에서 `asset_kind = 'STATION'`인 행만 사용한다. `legacy_asset_id`와 `moduta_asset_id`가 각각 원천 고정 번호와 Station 발급 번호다. 일괄 등록은 `row_id`로 연결한 성공 행의 `asset_row.validated_data`와 변환 근거를 대조한다. 공개 자료에서 추출한 번호는 `converted_field`에 `field_name = 'stationNo'`로 남기고 `source_ref`에 원천 판과 행, `source_value`에 추출 전 값, `converted_value`에 검증된 번호를 기록한다. 이 항목은 등록 CSV로 보내지 않는다.
- **기등록 대여소의 번호 보완** · F-ITG-13은 정정 자료의 지자체·원천 시스템·고정 번호로 적용 시각에 유효한 대여소 연결 한 건을 확인한다. [정정 근거](#310-converted_field)의 `station_identity_id`에 그 `identity_id`를 기록한다. 신규 등록 행이 섞인 판에서도 기존 등록 행과 발급 번호, 최초 근거는 유지한다.
- **등록 원천 판정** · 같은 `moduta_asset_id`에 유효한 연결이 여럿이면 대여소를 등록한 연결만 고른다. 일괄 등록은 `asset_identity.row_id`로 찾은 대여소 등록 행의 `status = 'SUCCESS'`, `assigned_id = moduta_asset_id`와 변환 근거의 원천 시스템·고정 번호 쌍이 모두 일치해야 한다. 직접 등록은 `evidence_ref`의 승인 자료가 해당 발급 번호의 등록 원천으로 그 쌍을 명시해야 한다. 과거 대여 이관용 대응만으로는 등록 근거가 되지 않는다. 후보가 없거나 둘 이상이면 대여소 번호만 남긴다. 연결 시각이나 행 순서로 고르지 않는다.
- **조회 시점** · API-ITG-11은 조회 시작 시각에 `valid_from` 이상, `valid_until` 미만(종료 미정 포함)인 연결을 읽는다. 원천의 `mapping_version`과 증빙 참조는 응답에 넣지 않는다.
- **근거 선택** · `station_identity_id`가 등록 연결의 `identity_id`와 같은 정정 중 `approved_at`과 `effective_at`이 모두 조회 시작 시각 이하인 것만 남긴다. 해당 정정이 없으면 최초 등록 근거를 사용한다. 직접 등록은 `evidence_ref`의 승인 자료에서 같은 원천·고정 번호·유효 구간을 확인한다.
- **같은 시각의 정정** · 가장 늦은 `effective_at`의 후보 중 다른 후보의 `supersedes_field_id`가 가리키는 이전 근거를 제외한다. 남은 근거가 한 건이면 `converted_value`를 사용한다. 값이 비었거나 후보가 하나로 정해지지 않으면 이전 번호로 되돌리지 않고 `stationNo`를 `null`로 반환한다.
- **검사 제약**: 종료가 있으면 시작보다 뒤다. 같은 자산의 연결을 바꾸는 순간이 두 구간에 모두 속하지 않도록 시작 시각은 포함하고 종료 시각은 제외한다. 같은 자산 키를 잠근 상태에서 구간이 겹치는지 확인한다. 대여 당시 한 건으로 특정되지 않으면 해당 대여만 보류한다. 위 유일 색인을 시점 조회에도 쓴다(R-ITG-05).
- **자전거 번호**: `asset_kind = 'BIKE'`이면 `moduta_asset_id`에 지자체 번호 세 자리와 일련번호 여섯 자리를 하이픈으로 연결한 값만 허용한다. 예를 들어 `001-000123`은 유효하고 Bike 내부 UUID는 거절한다(공통 1장, [Bike ERD 3.1](../bike/Bike_ERD.md#31-bike)).

**값 목록**

| 컬럼 | 값 | 기능명세서의 이름 |
|---|---|---|
| `asset_kind` | `STATION` | 대여소 |
| `asset_kind` | `BIKE` | 자전거 |

### 3.12 migration

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
|---|---|---|---|---|---|
| `migration_id` | varchar(40) | N | — | 이관 번호 | 05~12·15 |
| `previous_id` | varchar(40) | Y | — | 준비본·마감 명단·이전 확정본 또는 원래 자료 | 07·08·09·11·12·15 |
| `correction_ref` | text | Y | — | 정정 사유의 승인된 비식별 참조. 단순 준비본 전환에는 없음 | 07·08·12·15 |
| `bundle_ref` | varchar(40) | N | — | 승인된 완료 목록의 자료 묶음 번호. 여러 판을 구분할 때 기관·버전을 함께 사용 | 06·07·09·12 |
| `legacy_org_id` | varchar(40) | N | — | 전체 전화번호 검사를 묶는 기관 번호 | 05~12·15 |
| `phase` | varchar(24) | N | — | 자료 단계 | 06~12·15 |
| `transfer_scope_ref` | text | N | — | 자료 제공 범위와 이관 대상 목록을 대조할 승인 판 참조 | 06~11·15 |
| `is_current` | boolean | N | `false` | 기관·단계별 현재 승인 판. 검증 통과 여부와 구분 | 07·08·09·10·12·15 |
| `cutoff_at` | timestamptz | N | — | 마감 기준 시각 | 06·07·08·09·11·15 |
| `source_version` | varchar(40) | N | — | 해당 기관 준비본·마감 명단·종료 확정본의 버전 | 06~12·15 |
| `manifest_hash` | varchar(64) | N | — | 완료 목록 확인값 | 06·07·08·15 |
| `status` | varchar(24) | N | `COLLECTING` | 준비 진행 상태 | 05·07~12·15 |
| `closure_id` | varchar(40) | Y | — | 종료 확정본은 기존 서비스 거래 종료 확인 번호, 마감 명단은 명단 확정 번호. API-ACC-61의 `closureRef` | 06·07·08·11 |
| `closed_at` | timestamptz | Y | — | 종료 확정본은 실제 거래 마감 시각, 마감 명단은 명단 확정 시각. API-ACC-61의 `closureConfirmedAt` | 06·07·08·09·15 |
| `open_trades` | integer | Y | — | 미완료 거래 수. 마감 명단에는 없음 | 07·08 |
| `closing_members` | integer | Y | — | 기존 기관의 마감 집계에 적힌 마감 회원 수. 마감 명단, 종료 확정본과 그 정정본에만 있음 | 07·08·11·12 |
| `org_excluded_members` | integer | Y | — | 기존 기관이 이전 거부·철회·기존 서비스 탈퇴로 그 판에서 뺀 회원 수. 신원은 받지 않음 | 07·08·11·12 |
| `verified_at` | timestamptz | Y | — | 전체 검사 통과 시각 | 08·09·10·12·15 |
| `precheck_failed_at` | timestamptz | Y | — | 종료 확정본 전체 검사 실패 확정 시각. 정정본은 허용하고 등록과 보관 기간 통지에서 제외 | 08·09 |
| `precheck_started_at` | timestamptz | Y | — | API-ACC-61 최초 전송 직전에 기록한 시각 | 09·11·15 |
| `phone_checked_version` | varchar(40) | Y | — | Account가 중복 검사를 마친 판 | 09·15 |
| `phone_checked_at` | timestamptz | Y | — | 기관 내 이관 대상 회원 전체의 전화번호 중복 판정 완료 | 09·15 |
| `reason_code` | varchar(40) | Y | — | 기관 전체 준비 보류 원인 | 07·08·12·15 |
| `revoked_at` | timestamptz | Y | — | 승인 철회·조기 종료 시각. 이후 같은 판의 조회·전송 차단 | 05·07~12·15 |

- **PK**: `migration_id`
- **FK**: `previous_id → migration.migration_id`
- **이관 범위** · `transfer_scope_ref`는 공백이 없는 승인 판 참조다. 기관·원천별 자료와 회원·권리의 소유 관계를 대조할 때 사용한다. 마감 명단과 종료 확정본에 있는 회원은 모두 이관 대상이다(D-ITG-47).
- **자료 단계** · 준비본(`PRELIMINARY`)은 형식 검사에만, 마감 명단(`ROSTER`)은 계정 사전 등록에만 쓴다. 최초 종료 확정본(`FINAL`)은 `previous_id`로 같은 기관의 검증된 마감 명단을 참조해야 한다. 이 명단이 없으면 종료 확정본을 검증 완료로 바꾸거나 회원을 등록할 수 없다. 정정본은 직전 검증된 종료 확정본을 참조한다. 종료 확정본은 추가 등록·종료 요청 대상과 권리 자료를 확정하는 근거다(D-ITG-49).
- **유일 제약**: `uq_mig_source (legacy_org_id, phase, cutoff_at, source_version)`. 같은 판의 확인값이 다르면 충돌이다. 원본 정정은 이전 판을 가리키는 새 판으로 받는다. 이전 준비본에서 마감 명단으로, 마감 명단에서 최초 확정본으로 전환할 때는 사유가 없다. 같은 단계의 정정판은 접수 시 이전 이관 번호와 정정 사유 참조를 모두 검사한다(D-ITG-22·24·29).
- **마감 집계** · `ck_mig_closing`은 검증 완료 전에는 두 수를 함께 비울 수 있지만 VERIFIED에서는 두 수가 모두 필수다. `ROSTER`·`FINAL`에서 0 이상이고 제외한 수가 마감 회원 수 이하인지 확인한다. 최초 FINAL은 검증된 ROSTER, 정정 FINAL은 직전 검증 FINAL을 참조한다. F-ITG-08은 이 판의 회원 파일 `migration_file.actual_rows` 합계가 `closing_members - org_excluded_members`와 같은지 검산하고, 다르면 `ITG_BUNDLE_MISMATCH`로 묶음을 격리한다(D-ITG-47).
- **색인**: ix_mig_gate (legacy_org_id, phase, verified_at DESC). 최초 활성화 점검 두 시점에 현재 판의 준비 결과를 찾는다(D-ITG-34).
- **유일 제약과 색인**: `uq_mig_current (legacy_org_id, phase) WHERE is_current`, `ix_mig_bundle (bundle_ref, legacy_org_id, source_version)`. 기관·단계별로 현재 판을 하나만 둔다. 직전 판이 현재인지 대조하고 한 트랜잭션에서 교체한다. 검증한 확정본의 이전 판은 바꾸지 않는다. `uq_mig_verified_next (previous_id)`는 같은 이전 판을 가리키는 검증 완료 확정본을 하나만 허용한다. 승인 만료·철회, 검증 전이거나 보류된 새 확정본은 활성화와 신규 전송에서 제외한다. 예전 성공 판으로 대체하지 않는다(D-ITG-34·42).
- **검사 제약**: VERIFIED이면 ROSTER 또는 FINAL이고 확정 번호·확정 시각·검증 시각·마감 집계가 필수다. FINAL은 미완료 거래 0건이어야 하고 ROSTER는 미완료 거래 수를 비운다. 임의 버전 문자열의 사전순으로 최신을 고르지 않는다. 이전 판과 기관이 같고 순환하지 않아야 한다. 승인한 최신 판의 참조는 같은 기관 안에서 한 번에 한 작업만 바꿀 수 있다.
- **보관 기한과 원본 대조** · 최초 서비스 개시 시각을 기준으로 대여 이력은 1년, 마일리지·옛 결제·실제 종료일이 없는 미사용 이용권은 3년 보관한다. 종료일이 정해진 이용권은 해당 종료일까지 보관한다. 3년 대상 자료가 하나라도 있는 회원은 3년, 나머지 회원은 1년이다. 정정본은 개시 시각을 바꾸지 않는다. 종료 확정본 검증 후 개시 전에 가입 대기·PASS 보류를 포함하여 기존 계정 요청 번호별 보관 연수를 별도 내부 일괄 API로 전달한다. API-ACC-62 등록 내용은 유지한다. 판 식별자와 직전 판 참조로 순서를 확인하며 동일 판 재처리는 중복 반영하지 않는다. API-ACC-96으로 미연결 회원을 판마다 최대 100명씩 전달한다. 보관 연수가 같아도 현재 판과 직전 판 번호를 함께 보낸다.
- **계정 검사** · 마감 명단과 종료 확정본의 회원 중 입력 검사를 통과한 대상만 Account에 보낸다. 기관 내 모든 원천을 합쳐 API-ACC-61로 전화번호 중복을 먼저 확인한다. 종료 확정본은 새 판으로 다시 검사하고 이미 등록한 회원은 그대로 둔다. 검사를 통과한 회원을 API-ACC-62로 최대 500명씩 보낸다. 대상 0명은 마감·검증 근거만 남기고 두 API를 호출하지 않는다. 전환 대상 자체가 없는 지역과 구별한다(D-ITG-34·47).
- **검사 제약**: PREPARED는 PRELIMINARY만 가능하다. 검사 판과 시각(`phone_checked_version`·`phone_checked_at`, `ck_mig_phone`)은 함께 비우거나 검증한 현재 자료의 버전과 검증 이후 시각으로 기록한다. HELD일 때만 `reason_code`를 둔다. API 6.2의 `ITG_`를 붙여 MIGRATION_CONFLICT, MIGRATION_INCOMPLETE, TRADE_OPEN, BUNDLE_MISMATCH, SCHEMA_INVALID, CLOSE_CHECK_FAILED, STAGING_INTERRUPTED, COLLECTION_BLOCKED, SOURCE_INVALID, MANIFEST_MISSING, SOURCE_VERSION_CONFLICT 중 하나를 쓴다.
- `ck_precheck_failure`는 사전 검사를 시작했고 완료되지 않은 종료 확정본에만 실패 시각을 허용한다.
- **철거 전 범위** · `ck_mig_precheck`는 사전 검사 시도를 검증된 마감 명단과 종료 확정본으로 제한한다. `precheck_started_at`은 재시도 때 유지하며, 검사 완료 시각은 이 값 이상이어야 한다. `migration_id`가 `migrationRef`다. 종료 요청(API-ACC-93)에는 그 회원을 등록할 때 쓴 판의 `migration_id`를 그대로 보낸다. 사전 검사 응답 유실은 이관 범위가 없다는 근거가 될 수 없다.

**값 목록**

| 컬럼 | 값 | 기능명세서의 이름 |
|---|---|---|
| `phase` | `PRELIMINARY` | 준비본 |
| `phase` | `ROSTER` | 마감 명단 |
| `phase` | `FINAL` | 종료 확정본 |
| `status` | `COLLECTING` | 수집 중 |
| `status` | `CONVERTING` | 변환 중 |
| `status` | `PREPARED` | 준비본 보관 |
| `status` | `VERIFIED` | 마감 명단 검증 완료 또는 종료 확정본 검증 완료 |
| `status` | `HELD` | 준비 보류 |

### 3.13 migration_file

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
|---|---|---|---|---|---|
| `file_id` | varchar(40) | N | — | 완료 목록의 비식별 파일 번호(UUIDv7). 원천과 판이 같아도 파일마다 고유 | 07·08·11·12·15 |
| `migration_id` | varchar(40) | N | — | 해당 기관 판 | 06·07·08·11·12·15 |
| `legacy_org_id` | varchar(40) | N | — | 이관 판과 설정에 공통인 기존 운영기관 코드 | 06·07·08 |
| `config_id` | varchar(40) | N | — | 해당 원천 시스템의 승인 설정 | 06·07·08·15 |
| `config_kind` | varchar(24) | N | `'MEMBER'` | 회원 이관용 읽기 설정으로 고정 | 06·07·08 |
| `kind` | varchar(24) | N | — | 자료 구분 | 06·07·08·11·12·15 |
| `object_ref` | text | N | — | 허용된 버전 참조. ACCOUNT는 인계 대조용으로만 사용. 회원 원문이나 접근 토큰 제외 | 06·07·08·15 |
| `content_hash` | varchar(64) | N | — | 완료 목록 파일 확인값 | 06·07·08·15 |
| `expected_rows` | integer | N | — | 기준 건수 | 06·07·08·11·12 |
| `actual_rows` | integer | Y | — | 이 파일에서 오류 행까지 포함해 확인한 건수 | 07·08·11·12 |
| `eligible_rows` | integer | Y | — | 회원 파일에서 입력 검사를 통과해 이관 대상이 된 행 수. 전화번호 검사 전 | 08·09·11 |
| `invalid_rows` | integer | Y | — | 회원 파일에서 입력 오류로 보류한 행 수 | 08·11·12 |
| `totals_check` | jsonb | Y | — | 단위별 합계 일치 여부만 저장. 금액 원문 제외 | 08·11 |
| `verified_at` | timestamptz | Y | — | 파일·건수·소속 검사 완료 | 07·08·15 |

- **PK**: `file_id`
- **FK**: `(migration_id, legacy_org_id) → migration`의 `uq_mig_org`, `(config_id, legacy_org_id, config_kind) → source_config`의 `uq_cfg_scope`. 두 기관이 같아야 하며 `config_kind`는 MEMBER로 고정한다. 개별 파일의 `kind`는 아래 목록에 따라 구분한다. 서비스에서 원천 시스템과 승인 판·유효 기간까지 대조한다.
- **유일 제약**: `uq_mfile_object (migration_id, config_id, object_ref)`. 같은 파일 중복 합산 방지. 구성 누락, 소속 불일치, 미완료 거래는 기관 전체 보류 사유다. 회원·계정·권리 자료는 확정본에 있는 회원의 범위만 대조한다. 0건도 마감 근거가 필요하다(D-ITG-24·47). 같은 완료 목록의 재통지는 같은 파일 번호를 사용한다. 정정판에는 새 번호를 부여한다. 오류 파일을 대조하기 위해 파일 번호와 종류의 조합도 유일하게 둔다(`uq_mfile_kind`).
- **검사 제약**: 예상·실제 건수는 0 이상이며 검증 완료 시 두 값이 모두 있고 같아야 한다. Account 전용 자료는 인계 여부와 목록만 대조한다. 재사용되는 원본 번호와 완료 목록 버전을 구분한다.
- **회원 파일 집계** · `ck_mfile_counts`는 검증이 끝난 `MEMBER` 파일에서 `actual_rows = eligible_rows + invalid_rows`를 확인한다. 두 수치는 음수가 될 수 없고 다른 종류의 파일에서는 모두 NULL이다. 기존 기관이 뺀 이전 거부·철회·탈퇴 회원은 행으로 오지 않으므로 어느 수치에도 들어가지 않는다. 기관의 마감 집계(마감 회원 수 − 기관이 제외한 수 = 그 판의 행 수)는 F-ITG-07에서 `actual_rows`와 대조하며 따로 저장하지 않는다. 전화번호 중복과 계정 충돌은 입력 검사 후 별도로 대조한다. 예를 들어 마감 명단 100명 중 원천 회원 참조 오류가 1명이면 99명이 전화번호 검사를 받는다.
- **빠진 회원 사유 목록** · 종료 확정본과 정정본에는 `DROPPED` 파일이 하나 온다(안). 직전 판(최초 확정본은 마감 명단)에서 이번 판에 빠진 회원의 원천 회원 참조와 사유(`REFUSED`·`REVOKED`·`LEGACY_LEFT`)만 담고 이름·전화번호·생년월일·권리 자료는 담지 않는다. F-ITG-08은 이번 판과 직전 판의 회원 차이가 이 목록과 같은지 확인하고, 다르거나 사유가 없으면 `ITG_BUNDLE_MISMATCH`로 그 판을 보류한다. 빠진 회원이 없으면 0행 파일로 받는다. 보류 1건은 파일과 행 번호로 추적한다.
- **최종 대조** · 파일과 원본 기록을 중복 없이 세고 이용권·반납 완료 이력·마일리지별로 원본, 반영, 제외, 보류 건수와 사유를 확인한다. 기존 대여 요금(`KRW`)과 마일리지 잔액(`POINT`)은 각 단위 안에서 따로 합산한다. 원본과 결과를 대조한 뒤 `totals_check`에는 단위별 일치 여부만 저장한다. 보고서에는 개인별 금액과 회원 원문을 제외하고 단위별 원본 합계·반영 합계·보류 합계·차이를 구분한다. 운영 경보에는 개인정보와 금액을 싣지 않는다.

**값 목록**

| 컬럼 | 값 | 기능명세서의 이름 |
|---|---|---|
| `kind` | `MEMBER` | 회원 참조 |
| `kind` | `ACCOUNT` | 계정 전용 |
| `kind` | `PASS` | 이용권 |
| `kind` | `RENTAL` | 완료 대여 |
| `kind` | `PAYMENT` | 과거 결제 |
| `kind` | `WALLET` | 마일리지 |
| `kind` | `DROPPED` | 종료 확정본에서 빠진 회원의 사유 목록(안) |

### 3.14 member_origin

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
|---|---|---|---|---|---|
| `origin_id` | varchar(40) | N | — | 원천 회원 참조의 내부 번호 | 08~12·15 |
| `source_system_id` | varchar(40) | N | — | 원천 시스템 | 08·09·10·11·15 |
| `legacy_member_id` | text | N | — | 앞자리 0을 보존한 원천 회원번호 | 08·09·11·15 |
| `issue_seq` | varchar(40) | Y | — | 회원 발급 차수. 1~40자 문자열, 앞자리 0 유지, 미재사용 보장 시 NULL | 08·09·11·15 |
| `user_id` | varchar(40) | Y | — | Account가 확인한 회원번호. 동일 계정에 여러 원천 회원 연결 가능. 첫 로그인 대기인 행만 EV-ACC-12의 `previousUserId` 또는 등록 재확인 응답으로 다른 회원번호로 바꿈(D-ITG-54) | 09·10·11·15 |
| `is_first_login_pending` | boolean | Y | — | 가입 대기는 회원번호 없이 true, PASS 보류는 NULL, 정상 연결은 false. 종전 계정은 기존 값 유지 | 09·10·11·15 |
| `first_login_confirmed_at` | timestamptz | Y | — | 첫 로그인 완료 결과를 수신·검증한 시각. 실제 완료 시각 `first_login_completed_at`과 구분 | 09·10·12·15 |
| `was_first_login_pending` | boolean | N | false | 첫 로그인 대기를 거친 이력. 정상 계정 직접 연결과 완료 근거 누락을 구분하며 true에서 false로 되돌리지 않음 | 09·15 |
| `first_login_completed_at` | timestamptz | Y | — | Account firstLoginCompletedAt·EV-ACC-12 completedAt. 기한 내 로그인 판정의 실제 시각. 확인 시각으로 대체하지 않음 | 09·10·15 |
| `login_checked_at` | timestamptz | Y | — | 보관 기한 도래 후 파기 직전에 Account 결과 또는 미등록 확정 근거를 검증한 시각 | 15 |
| `purge_check_started_at` | timestamptz | Y | — | 파기 전 첫 확인 불가 시각. 7일(안) 경보의 시작점 | 15 |
| `purge_login_verified` | boolean | N | false | 기한 내 미로그인 또는 미등록을 확인함. 무응답·판정할 수 없는 보류·근거 누락은 false | 15 |
| `first_login_source` | varchar(16) | Y | — | 첫 로그인 완료를 확인한 경로 | 09·15 |
| `account_hold_changed_at` | timestamptz | Y | — | EV-ACC-13으로 반영한 마지막 보류 변경 시각(`changedAt`). 이보다 늦은 통지만 반영 | 09·12·15 |
| `terminated_at` | timestamptz | Y | — | 탈퇴 등으로 이 원천의 처리를 끝낸 시각 | 09·10·11·12·15 |

- **PK**: `origin_id`
- **유일 제약**: `uq_origin_seq (source_system_id, legacy_member_id, issue_seq) WHERE issue_seq IS NOT NULL, uq_origin_single (source_system_id, legacy_member_id) WHERE issue_seq IS NULL`. NULL끼리도 중복되지 않게 분리한다. 기존 회원번호와 제공한 차수에 빈 값은 금지한다. 재사용 정책을 원천별로 고정해 차수 없는 건과 있는 건의 혼용을 차단한다(R-ITG-05, D-ITG-25).
- **색인**: `ix_origin_user (user_id) WHERE user_id IS NOT NULL`. 탈퇴 확정 및 본인 조회의 지역 대조용이다(D-ITG-34·37). 전화번호·이름·생년월일은 저장하지 않는다. `ix_origin_pending (user_id) WHERE is_first_login_pending`으로 본인 조회 때 다시 확인할 건과 하루 한 번의 보관 기한 파기 대상을 찾는다.
- **가입 대기·PASS 보류의 최초 연결** · 신규 원천의 회원번호는 비워 둔다. 지역과 계정 요청 번호 및 원천을 확인한 뒤 EV-ACC-12 또는 API-ACC-62 재확인으로 열린 가입 대기·PASS 보류 건에만 최초 번호를 한 번 넣고 대기를 해제한다. Account의 완료 시각과 지역의 확인 시각·경로를 구분한다. 가입 당시 원천 확인 장애가 복구돼 연결되면 `first_login_completed_at`에는 가입 확정 시각을 기록한다. 가입 대기 뒤 불일치로 보류된 건, 이미 확정된 다른 번호나 종료된 원천에는 반영하지 않는다. PASS 보류 해제 시 해당 사유만 해제한다.
- **종전 계정 첫 로그인 완료 확인** · 등록 응답의 `isFirstLoginPending`을 `is_first_login_pending`에 둔다. 정상 계정에 연결된 건은 처음부터 거짓이고 확인 시각이 없다. EV-ACC-12를 받으면 봉투의 지자체 번호와 `accountRequestIds`의 요청이 이 원천의 계정 요청인지, `userId`가 `user_id`와 같은지 대조한 뒤 거짓으로 바꾸고 실제 완료 시각(`completedAt`), 확인 시각과 경로(`EVENT`)를 함께 기록한다. 본인 조회(API-ITG-07) 때 기존 내역이 있어도 API-ACC-94로 누락을 대조한다. 누락·대기 건은 같은 계정 요청과 새 묶음 키로 API-ACC-62를 다시 확인하고, 완료 시 `firstLoginCompletedAt`과 확인 시각·경로(`RECHECK`)를 기록한다(D-ITG-59). 참인 행만 조건을 걸어 바꾸므로 같은 통지가 다시 와도 한 번만 반영한다. 재확인에서 종전 정책의 `HELD / PHONE_INVALID`가 확인되면 대기 값을 그대로 두고 기존 보류를 복구한다(D-ITG-50·57).
- **회원번호 교체** · 번호 변경으로 정상 계정이 첫 로그인 전 계정의 이관 건을 넘겨받으면(Account D-ACC-72) EV-ACC-12에 `previousUserId`가 함께 온다. `user_id`가 `previousUserId`와 같고 대기 값이 참인 행만 `user_id`를 `userId`로 바꾸고 대기를 풀며 인수 확정 시각, 확인 시각과 경로(`EVENT`)를 기록한다. 통지를 놓친 건은 등록 재확인 응답의 `userId`로 같은 조건에서 바꾸고 `RECHECK`로 기록한다. `guard_origin_user`(트리거 `trg_origin_user`)는 이미 받은 회원번호를 다른 번호로 바꾸는 갱신을 대기 값이 참이고 권리 전송 요청(`transfer_request`의 `ACCOUNT`·`MEMBER_CLOSE` 밖의 목적)이 없는 원천에만 허용한다. 처음 회원번호를 저장하는 갱신은 막지 않는다. 번호를 NULL로 비웠다가 바꾸는 우회도 막고 처리 종료 뒤 파기만 허용하며 종료한 원천은 다시 연결하지 않는다(D-ITG-54).
- **보류 변경 통지** · EV-ACC-13(안)은 첫 로그인 부분 불일치와 종전 번호 보류의 통지 및 정정 후 해제에 쓴다. 중복 번호로 가입·변경·복구가 거절돼도 기존 번호와 이관 상태는 그대로다(D-ACC-63·74, D-ITG-57). 회원번호와 계정 요청 번호가 맞고 대기 값이 참인 행만 `account_hold_changed_at IS NULL OR account_hold_changed_at < changedAt` 조건으로 갱신하고, 갱신한 때에만 같은 트랜잭션에서 같은 원천 회원의 현재 검증 판(종료 확정본 우선, 없으면 마감 명단)의 `migration_member`를 `HELD`와 해당 사유(`ITG_NAME_MISMATCH`·`ITG_BIRTH_DATE_MISMATCH`·종전 `ITG_PHONE_INVALID`)로 바꾸거나(`HELD`) 같은 사유의 보류를 푼다(`RELEASED`). 재전송은 원래 변경 시각을 유지한다. 같은 통지와 늦게 온 이전 통지는 0행이다. 이름·전화번호·생년월일은 받지 않고 저장하지 않는다. `ck_origin_hold_changed`는 회원번호 없이 이 시각을 둘 수 없게 한다.
- **가입 대기 건 불일치 보류** · [EV-ACC-14(안)](../account/Account_API명세서.md#ev-acc-14)는 회원번호 없이 자기 지역의 `transfer_request`에서 `purpose=ACCOUNT`, `request_id=accountRequestId`인 요청을 찾는다. `origin_id`로 찾은 `member_origin`을 먼저 잠그고 최초 가입 대기 이력과 현재 상태를 다시 확인한다. `user_id` 또는 `terminated_at`이 있거나 해당 요청이 종료·철회됐으면 변경하지 않는다. `user_id`는 비워 두고 `is_first_login_pending`은 NULL로 바꾼다. 등록 응답 전 통지라도 최초 가입 대기를 확인하면 `was_first_login_pending=true`를 기록하고 유지한다. `heldAt`은 EV-ACC-13 전용 `account_hold_changed_at`에 쓰지 않는다(D-ITG-64).
- **검사 제약**: `ck_origin_first_login`은 대기 값이 거짓이면 회원번호를 요구한다. 회원번호가 없으면 대기 값은 참 또는 NULL이다. 확인 시각과 경로는 함께 두며, 확인 시각이 있으면 대기 값이 거짓이어야 한다.

**값 목록**

| 컬럼 | 값 | 기능명세서의 이름 |
|---|---|---|
| `first_login_source` | `EVENT` | EV-ACC-12 수신 |
| `first_login_source` | `RECHECK` | 이관 진행 조회 때 등록 재확인 |

### 3.15 migration_member

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
|---|---|---|---|---|---|
| `member_id` | varchar(40) | N | — | 이관 안의 회원 처리 번호 | 08~12·15 |
| `migration_id` | varchar(40) | N | — | 소속 판 | 05·08~12·15 |
| `origin_id` | varchar(40) | N | — | 원천 회원 | 08~12·15 |
| `retention_years` | smallint | Y | — | 확정본 기준 1년 또는 3년. 미판정 시 NULL | 09·15 |
| `retention_request_id` | varchar(40) | Y | — | 이 판의 보관 기간 전달 결과를 확인한 Account 회원 등록 요청 번호 | 09·15 |
| `retention_result` | varchar(24) | Y | — | API-ACC-96 결과(APPLIED, UNCHANGED, ALREADY_LINKED, ALREADY_CLOSED) | 09·15 |
| `retention_notified_at` | timestamptz | Y | — | 전달 결과 확인 시각 | 09·15 |
| `refusal_received_at` | timestamptz | Y | — | 명단 대비 제외된 회원의 REFUSED 접수 시각 | 08 |
| `transfer_refused_at` | timestamptz | Y | — | 종료 확정본 뒤 정정본의 `REVOKED`를 확인해 신규 전송을 멈춘 시각. Integration이 기록 | 09~12·15 |
| `status` | varchar(24) | N | — | 처리 상태 | 05·08~12·15 |
| `hold_reason` | varchar(40) | Y | — | 사전 검사·등록 단계의 회원별 오류 분류. 시민 응답에는 허용한 문구만 사용 | 08~12·15 |
| `compared_at` | timestamptz | Y | — | 실제 원본 대조 완료 시각 | 09·11·12·15 |
| `ended_at` | timestamptz | Y | — | 업무를 마감한 시각 | 05·09·10·11·12·15 |
| `end_reason` | varchar(24) | Y | — | 처리 종료 사유. 종전 기록은 비어 있을 수 있음 | 09·11·12·15 |

- **PK**: `member_id`
- **FK**: `migration_id → migration.migration_id`, `origin_id → member_origin.origin_id`
- **입력 검사** · 마감 명단과 확정본의 회원 행에는 회원의 수락 여부나 그 시각 항목이 없다. 원천 회원 참조 등 필수 열 누락은 파일 검증을 보류하고 잘못된 값은 해당 행만 보류한다. 파일 번호·행 번호와 오류 분류를 `exception_case`에 남긴다.
- **대상 선정** · 기존 기관은 종료 전에 이전 사실과 거부 방법을 알리고, 거부 마감일까지 거부한 사람을 마감 명단에서, 그 뒤 거부·철회·탈퇴한 사람과 그 사람의 이용권·대여·지갑 자료를 종료 확정본에서 뺀다. 각 판에 남은 전원이 대상이다. 기존 기관이 뺀 사람은 원문·회원·권리 행이나 계정 요청을 만들지 않는다. `guard_member_basis`는 전환 대상이 `REQUIRED`이고 승인 목록에 있는 기관의 판에만 회원 행을 받는다.
- **정정판의 새 회원** · `guard_member_basis`는 같은 판의 회원 구성(`migration_id`, `origin_id`)을 고정한다. 기존 기관이 정정판에 새로 넣은 회원은 F-ITG-12가 이전 판과 정정 근거를 연결한 새 판에서 새 대상으로 처리한다. 새 대상까지 포함해 다시 검사하고 이미 저장한 자료는 중복 반영하지 않는다.
- **확정본 이후 철회** · 정정본의 `REVOKED`를 확인하면 같은 트랜잭션에서 `transfer_refused_at`을 기록하고 신규 전송·재시도 예약을 취소한다. 미전송 본문은 파기하고 회원 행은 `ENDED`·`WITHDRAWN`으로 닫는다. 이미 반영된 결과는 유지하고 늦게 도착한 결과는 대조만 한다. `ix_member_stop (origin_id) WHERE transfer_refused_at IS NOT NULL`로 이전 판의 중단도 확인한다(D-ITG-60).
- **유일 제약**: `uq_member_origin (migration_id, origin_id)`. 같은 회원을 한 판에서 한 번만 처리한다. 원천 참조 자체를 특정할 수 없는 행은 예외 위치로 보류한다(D-ITG-24·34).
- **색인**: `ix_member_work (migration_id, status, member_id)`. 500명 단위 작업을 상태로 나누고 완료된 회원은 제외한다(D-ITG-34·35). 같은 기관·판의 `serviceName`과 전체 자료 참조는 승인된 완료 목록에서 복원한다. 시스템 코드와 표시명은 구분하며 원본을 복구할 수 없으면 전송을 멈춘다.
- 이관 완료는 원본 대조와 모든 대상 처리 확인을 전제로 한다. 개별 항목 보류가 다른 정상 회원까지 막지 않는다. 계정만 있는 경우에도 대조가 필요하다(D-ITG-27·28). API-ACC-61에서 `INVALID`이면 `ITG_PHONE_INVALID`, `DUPLICATE`·`CONFLICT`이면 `ITG_MEMBER_CONFLICT`로 해당 회원만 보류한다. API-ACC-62의 `HELD / NAME_MISMATCH`는 `ITG_NAME_MISMATCH`다. 검사에서 걸린 회원의 신규 `transfer_request`는 만들지 않는다. 하위 항목에 회원 오류를 복제하지 않고 회원 상태로 후속 전송을 막는다. API-ACC-62의 대응 사유는 같은 분류를 쓴다. 대조값만 다른 경우 원본 정정 확인 전까지 알림 요청을 만들지 않는다. 생년월일 사유 세 가지는 API 6.2에 따라 원 사유에 `ITG_`를 붙인다. 사전 검사의 날짜 오류는 등록 묶음에서 제외한다. 최초 성공 요청 번호가 있는 불일치는 등록 뒤 보류이므로 미등록 근거에서 제외한다.
- **검사 제약**: ENDED일 때만 `ended_at`, HELD일 때만 `hold_reason`이 필수다. 보류 사유는 API 6.2의 `ITG_`를 붙여 SCHEMA_INVALID, CLOSE_CHECK_FAILED, ACCOUNT_DEFERRED, PHONE_INVALID, NAME_MISMATCH, BIRTH_DATE_INVALID, BIRTH_DATE_MISMATCH, IDENTITY_INCOMPLETE, MEMBER_CONFLICT, ACCOUNT_REPLY_MISSING, MEMBER_CLOSE_REJECTED, FIRST_LOGIN_MISMATCH, PRECHECK_INCOMPLETE, TRANSFER_BLOCKED, TRANSFER_CONFLICT, TRANSFER_TIMEOUT, TRANSFER_RESULT_INVALID, COUNT_MISMATCH, RESULT_MISMATCH, COMPARISON_PENDING, REQUEST_UNRECOVERABLE, RECOVERY_STOPPED, RETRY_EXHAUSTED 중 하나를 쓴다. 항목별 오류는 `migration_item`에 남긴다. 화면에는 승인한 사유만 표시한다(D-ITG-24·34). `end_reason`은 ENDED일 때만 둔다(`ck_member_end_reason`).
- **권리 보관** · 가입 대기와 연결 회원은 `KEEPING`으로 두고 종료 확정본의 이용권·완료 대여·지갑 자료를 `temporary_record`에 보관한다. PASS 보류는 HELD로 두고 전송하지 않는다. 서비스 개시 뒤 정상 회원번호가 있고 `member_origin.is_first_login_pending`이 거짓인 회원만 `APPLYING`으로 넘긴다(D-ITG-50).
- **가입 대기 뒤 불일치** · 원천의 대기 상태를 바꾸는 같은 트랜잭션에서 현재 검증 판(종료 확정본 우선, 없으면 마감 명단)의 해당 회원만 `status=HELD`, `hold_reason=ITG_NAME_MISMATCH` 또는 `ITG_BIRTH_DATE_MISMATCH`로 갱신한다. 현재 집계는 등록에서 보류로 한 번만 옮긴다. 보관한 권리 자료는 유지하되 본인 조회·권리 전송에서 제외한다. 늦은 `WAITING` 응답이 와도 보류 상태와 사유를 유지한다.
- **종료 요청으로 닫기** · 마감 명단으로 등록한 뒤 종료 확정본에서 빠진 회원은 등록한 판의 회원 행에서 `MEMBER_CLOSE` 요청(3.18)을 보내고, `CLOSED`를 받으면 최초 등록 결과는 유지한 채 해당 회원 행을 `ENDED`·`MEMBER_CLOSED`로 닫으며 같은 트랜잭션에서 임시 자료를 지우고 복구 예약을 취소한다. 모든 판에서 계정 등록 요청이 없거나 미전송만 확인된 회원은 예약을 취소하고 종료 요청 없이 같은 사유로 닫는다(D-ITG-49).
- **기한 후 처리(D-ITG-58)** · 보관 기한 전에 첫 로그인을 마친 회원은 보관 기한부터 30일(안)이 지나기 전까지 처리를 이어 간다. Account의 firstLoginCompletedAt(번호 변경 인수 시 확정 시각)을 기준으로 하고 통지 수신 시각으로 대신하지 않는다. 완료 시각이 보관 만료와 같거나 더 늦으면 기한 내 완료가 아니다. 처음부터 정상 계정에 연결돼 대기한 적 없는 회원도 기존 처리 자격을 유지한다. 운영 중지로 첫 전송을 못 한 회원을 포함한다. 요청을 만들 때와 실제 전송 직전에 지자체 상태가 ACTIVE인지 확인한다. 먼저 기존 요청 번호로 저장 결과를 조회하고, 제공자 계약에 따라 미저장이 확인된 항목만 같은 번호·내용으로 보낸다. 한 번도 보내지 않은 항목은 번호를 한 번 발급해 최초 전송하며 미전송을 조회 결과 없음과 구분한다. 운영 종료 뒤에는 결과 조회·인계만 하며 전송하지 않는다. 30일(안)에 도달하면 미완료 건의 전송을 멈추고 ROOT에 원인별 한 번 알린다. 전송 결과가 불분명한 건만 기존 요청 번호로 조회한다. 미전송·미저장 확정 건은 조회하지 않는다. 경보만으로 완료·파기하거나 `RETENTION_EXPIRED`로 닫지 않는다. 최종 판정·종료 사유·파기 기한은 [기능명세서 5.2](Integration_기능명세서.md#52-미정)에서 협의한다.
- **미등록 근거(D-ITG-51)** · 같은 `origin_id`의 모든 판을 대조한다. 등록 요청을 만들지 않았거나, 모든 `ACCOUNT` 요청이 미전송(`WAITING` 또는 전송 전 `HELD`, `attempt_no = 0`, `first_sent_at`과 `batch_key` 모두 NULL)이면 지역에서 확인한다. 전송한 경우에는 실제로 보낸 마지막 요청과 원천 회원 참조가 일치하고 `responded_at`이 기록된 `firstRequestId`가 null인 `HELD`(`NAME_MISMATCH`·`BIRTH_DATE_MISMATCH`·`BIRTH_DATE_INVALID`·`IDENTITY_INCOMPLETE`) 또는 `REJECTED / PHONE_INVALID` 응답을 확인한다.
- **미등록 오판 방지** · 등록 성공·인수·종료 이력, 진행 중인 전송이나 결과 미확정 등 상충하는 근거가 없어야 한다. `user_id IS NULL`, `hold_reason`이나 새 판의 미전송 정정 요청만으로 판단하지 않는다. 종전 정책에서 등록 뒤 보류된 `HELD / PHONE_INVALID`는 미등록 근거에서 제외한다.
- **파기 전 재확인(D-ITG-51)** · 기존 하루 한 번 작업에서 등록 결과 미확정·첫 로그인 대기·가입 대기 뒤 불일치 보류 건의 실제 전송 요청만 새 묶음 키로 API-ACC-62에서 재확인한다. 가입 대기 뒤 불일치 보류는 대기 값이 NULL이어도 최초 `WAITING` 이력과 현재 보류 사유로 찾는다. 만료 시 `CLOSED / MIGRATION_CLOSED`를 확인해야 미연결 만료로 파기할 수 있다. 미전송 요청에는 키를 부여하지 않으며, 전송 여부가 불분명하면 파기를 유예한다. 원천 회원 참조·계정 요청 번호·현재 소유자·대기·종료 여부와 첫 로그인 완료 시각을 검증한다. 기한 내 완료는 D-ITG-58로 넘기고 종료 건은 해당 사유를 따른다. 무응답·판정할 수 없는 보류·참조 불일치·완료 근거 누락은 파기를 유예해 다음 날 다시 확인한다. 최초 확인 불가부터 7일(안)을 넘기면 ROOT에 한 번 알리고 계속 확인한다. 운영 중지 중 전송 금지와 기한 뒤 계정 재시도 금지의 예외이며 운영 종료 뒤에는 재호출하지 않는다.
- **보관 기한 만료** · 1년 만료 건은 API-ACC-93에 기존 계정 요청 번호와 원천 참조, RETENTION_EXPIRED를 보내고 최초 종료 유형·시각을 확인한다. 3년 만료는 Account 자체 종료 후 API-ACC-62로 확인한다. 기한 전 연결·미도래·보류·무응답이면 파기하지 않는다.
- **운영 종료 때의 미전송 종료(D-ITG-55)** · 종료 적용 확정 시 원천을 잠그고 현재 검증 판에서 아직 닫히지 않았으며 권리 요청(`PASS`·`RENTAL`·`WALLET`)을 보낸 적이 없는 건만 다시 확인한다. 다음 세 조건 중 하나를 만족해야 한다.
  1. `member_origin.is_first_login_pending IS TRUE`. 회원번호 없는 가입 대기와 종전 번호 오류 보류도 포함한다.
  2. `user_id IS NULL`, `is_first_login_pending IS NULL`이고 같은 원천에 최초 `ACCOUNT` 요청의 `status=STORED`·`account_result=WAITING` 이력이 있으며 현재 `migration_member.status=HELD`, `hold_reason`이 `ITG_NAME_MISMATCH` 또는 `ITG_BIRTH_DATE_MISMATCH`다. 최초 등록 때부터 불일치한 건은 제외한다.
  3. `member_origin.user_id IS NULL`이고 현재 유효한 `ACCOUNT` 요청이 `status=HELD`, `reason_code=ITG_PASS_REQUIRED`다. 가입 대기 이력은 요구하지 않는다.
- 회원번호 없는 1~3번 후보는 최신 안내 명단 검증 뒤 Integration 전용 API-ACC-97(#957 제안)에서 해당 요청의 `CLOSED_UNLINKED`를 확인해야 한다. `LINKED_BEFORE_END`는 안내 대상을 재계산하고 명단 교체 시 새 판 검증 후 다시 조회한다. `UNCONFIRMED`나 대조 미완료는 파기·종료를 보류하고 API-ITG-10에서 409로 답한다. F-ITG-15에 따라 파기 직전 원천을 잠그고 최신 판·요청·대기 또는 보류 사유·미연결·미전송·미종료를 재확인한다.
- 위 대상 중 연결이 확인된 회원만 파기 전에 `guidance_list`·`guidance_member`에 계정 요청 번호를 남긴다. 지역 `user_id`가 비어 있는 대기·보류 건은 Account의 연결 근거가 없으면 명단에서 제외한다. `LINKED_BEFORE_END`로 확인된 건은 F-ITG-11의 안내 조건을 충족하면 계정 요청 번호로 포함한다. 회원번호를 추정하거나 채우지 않는다. 위 대조와 재확인까지 마친 종료 대상만 임시 자료를 파기하고 `status=ENDED`, `end_reason=TENANT_ENDED`, `ended_at`을 기록하며 `hold_reason`은 NULL로 비운다(`ck_member_hold`). `pending_list`와 계정 인수에는 넣지 않는다.
- 미전송 종료 수는 해당 지역·기관·이관 범위에서 `status=ENDED`이고 `end_reason=TENANT_ENDED`인 원천을 `origin_id`별 한 번만 센다. 종료 뒤 대기 값이나 지운 보류 사유로 다시 거르지 않는다. 재실행 시 닫힌 건은 바꾸지 않는다.

**값 목록**

| 컬럼 | 값 | 기능명세서의 이름 |
|---|---|---|
| `status` | `STAGED` | 준비본 분리 |
| `status` | `WAITING` | 계정 등록 대기 |
| `status` | `REGISTERING` | 계정 등록 중 |
| `status` | `KEEPING` | 권리 보관 |
| `status` | `APPLYING` | 반영 중 |
| `status` | `COMPARING` | 대조 중 |
| `status` | `COMPLETED` | 이관 완료 |
| `status` | `HELD` | 보류 |
| `status` | `ENDED` | 처리 종료 |
| `end_reason` | `MEMBER_CLOSED` | 종료 요청으로 닫음(종료 확정본에서 빠짐) |
| `end_reason` | `RETENTION_EXPIRED` | 보관 기한 만료(서비스 개시 뒤 1년 또는 3년 미로그인) |
| `end_reason` | `WITHDRAWN` | 탈퇴 확정 또는 종료 확정본 뒤 철회(`transfer_refused_at`으로 구분) |
| `end_reason` | `SOURCE_REVOKED` | 기관의 자료 처리 승인 철회 |
| `end_reason` | `TENANT_ENDED` | 지자체 운영 종료 |
| `end_reason` | `SUPERSEDED` | 새 판의 회원 행이 이어받음 |

### 3.16 item_origin

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
|---|---|---|---|---|---|
| `item_id` | varchar(40) | N | — | 원본 연결 번호 | 08~12·15 |
| `origin_id` | varchar(40) | N | — | 현재 보유자 또는 대여 이용자 | 08~12·15 |
| `kind` | varchar(24) | N | — | 원본 권리 종류 | 08~12·15 |
| `legacy_org_id` | varchar(40) | N | — | 기존 기관 | 08·09·10·11·15 |
| `source_system_id` | varchar(40) | N | — | 원천 시스템 | 08·09·10·11·15 |
| `source_item_id` | text | N | — | 원 이용권 번호·기존 대여 번호·원 지갑 번호·기존 결제 번호. 1~80자, 자르지 않음 | 08·09·10·11·15 |
| `wallet_seq` | varchar(40) | Y | — | 지갑 발급 차수. 1~40자 문자열, 앞자리 0 유지, 미제공 시 NULL | 08·10·11·15 |
| `wallet_unit` | varchar(40) | Y | — | 지갑은 `POINT`만 사용 | 08·10·11·15 |
| `first_hash` | varchar(64) | N | — | 최초 정상 자료의 확인값. 소유자·내용 충돌 대조 | 08·09·10·15 |

- **PK**: `item_id`
- **FK**: `origin_id → member_origin.origin_id`
- **유일 제약**: `uq_item_pass (source_system_id, source_item_id) WHERE kind = 'PASS', uq_item_ride (legacy_org_id, source_item_id) WHERE kind = 'RENTAL'`. 기관 안의 서로 다른 시스템에 같은 대여 번호가 있으면 먼저 도착한 행도 자동 승인하지 않는다. 원천 시스템·소유자가 다르면 기존 연결을 보존한다(D-ITG-25·27).
- 과거 결제는 `uq_item_payment`로 기관·원천 시스템·원 결제 번호 중복을 막는다.
- **유일 제약**: `uq_item_wallet (legacy_org_id, source_system_id, source_item_id, COALESCE(wallet_seq, ''), wallet_unit) WHERE kind = 'WALLET'`. 새 파일이 들어와도 같은 지갑이다. 차수의 빈 문자열은 금지한다. 재참여 등 다른 지역 스키마까지 걸친 최종 중복 방지는 중앙 Mileage가 맡는다(R-ITG-05, D-ITG-29).
- **검사 제약**: 지갑 단위는 `POINT`만 허용한다. 단위가 다르면 `item_origin`에 등록하기 전에 원천 행을 보류한다(D-MIL-46). 다른 종류에는 지갑 차수·단위가 없다. 새 지갑 번호로 보이는 자료도 소유권이 불명확하면 원천 항목 행에서 먼저 보류한다.

**값 목록**

| 컬럼 | 값 | 기능명세서의 이름 |
|---|---|---|
| `kind` | `PASS` | 이용권 |
| `kind` | `RENTAL` | 완료 대여 |
| `kind` | `PAYMENT` | 과거 결제 |
| `kind` | `WALLET` | 마일리지 지갑 |

### 3.17 migration_item

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
|---|---|---|---|---|---|
| `import_item_id` | varchar(40) | N | — | 이관 대상 행 번호 | 08~12·15 |
| `file_id` | varchar(40) | N | — | 입력 파일 | 08·11·12 |
| `line_no` | integer | N | — | 회원 파일의 논리 레코드 번호. 헤더가 있으면 헤더부터 1로 계산 | 08·11·12 |
| `member_id` | varchar(40) | Y | — | 해당 파일에서 소유자를 확인한 회원 | 08~12·15 |
| `item_id` | varchar(40) | Y | — | 동일 원본 검증 후 연결 | 08~12·15 |
| `status` | varchar(24) | N | — | 검증·저장·대조 상태 | 05·08~12·15 |
| `reason_code` | varchar(40) | Y | — | 사전 제외·보류·종료 사유. `INACTIVE_PASS`는 취소·환불 또는 종료 확정 시각까지 만료된 이용권이다. 미사용이라도 만료 시각이 있으면 적용한다. `CLOSED_WITHOUT_RETURN`은 반납 없이 종결된 이력의 내부 제외 사유 | 05·08~12·15 |
| `compared_at` | timestamptz | Y | — | 원본과 대조한 시각 | 09·11·12·15 |

- **PK**: `import_item_id`
- **FK**: `file_id → migration_file.file_id`, `member_id → migration_member.member_id`, `item_id → item_origin.item_id`
- **유일 제약**: `uq_mitem_row (file_id, line_no)`. 같은 지갑이 반복 표시돼도 원본 행은 추적한다. 집계는 동일 지갑당 한 번이다(D-ITG-24·27).
- **색인**: `ix_mitem_member (member_id, status)`로 회원별 누락·종료 확인, `ix_mitem_source (item_id)`로 후속 판의 원본 비교(D-ITG-25·29).
- **검사 제약**: 입력 파일·회원은 같은 판, 원천 소유자는 회원과 일치해야 한다. 행 번호는 양수다. HELD·EXCLUDED·ENDED에는 사유, 나머지에는 회원과 항목 연결이 필수다. CONFIRMED는 대조 시각을 기록한다. 사전 제외·보류 자료도 파일 건수 대조에 포함하되 식별 실패 행으로 승계를 요청하지 않는다. 미확정 인계와 회원의 이관 완료를 분리한다. 요청을 만들기 전에 파일이 속한 판과 회원의 판, 항목 종류·소유자·기관·원천 시스템을 같은 트랜잭션에서 대조한다.
- **보류 사유**: `reason_code`의 HELD 값과 조치는 3.25를 따른다. EXCLUDED·ENDED의 사유는 재시도 지시로 사용하지 않는다.
- **과거 대여** · [Rental F-RNT-35](../rental/Rent_기능명세서.md#rnt-이관-대여)는 반납이 끝난 건만 받는다. F-ITG-08에서 마감과 전체 대조를 마치고 원본으로 반납 없는 종결을 확인한 경우에만 대여 파일의 해당 행에 `EXCLUDED`와 `CLOSED_WITHOUT_RETURN`을 함께 기록한다. 파일·행·제외 사유를 보존하고 F-ITG-11에서 이 근거를 대조한다. `transfer_request`·정정 예외·재시도 예약을 만들지 않는다. 사전 제외는 저장 성공이 아니며 대상 자료 대조 완료를 막지 않는다.
- **원본 보류와 사본 누락** · 종결은 확인했지만 반납 여부가 불확실하거나 반납처가 누락된 이력은 `HELD`와 `ITG_RENTAL_MAPPING_UNKNOWN`으로 남긴다. 다른 정상 건은 계속 처리한다. 반납처를 확인해 보낸 뒤 Rental 사본에만 자산이 없으면 기존 요청을 `ITG_RENTAL_COPY_PENDING`으로 재시도한다.

**값 목록**

| 컬럼 | 값 | 기능명세서의 이름 |
|---|---|---|
| `status` | `WAITING` | 대기 |
| `status` | `PROCESSING` | 반영 중 |
| `status` | `RETRY` | 재시도 대기 |
| `status` | `HELD` | 보류 |
| `status` | `CONFIRMED` | 반영 확인 |
| `status` | `EXCLUDED` | 사전 제외 |
| `status` | `ENDED` | 처리 종료 |

### 3.18 transfer_request

기존 결제의 결과 확인 일정은 `payment_check`에 반영 요청 번호(`request_id`, PK·FK)별로 보존한다. `expires_at`은 결제·환불 중 늦은 시각부터 한국 시간으로 5년 뒤이며 회원 보관 기한과 별개다. `next_check_at`으로 조회를 선점하고 `failures`로 연속 실패를 센다.


| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
|---|---|---|---|---|---|
| `request_id` | varchar(40) | N | — | 회원별 계정 요청 번호 또는 항목별 반영·정정 요청 번호 | 05·09·10·11·12·15 |
| `member_id` | varchar(40) | N | — | 전송하는 판의 회원 처리 번호 | 05·09·10·11·12·15 |
| `origin_id` | varchar(40) | N | — | 판이 바뀌어도 동일한 원천 회원. 항목 소유자 대조에도 사용 | 09·10·11·15 |
| `item_id` | varchar(40) | Y | — | 계정 등록 외 필수. 판을 넘어 중복 확인 | 09·10·11·12·15 |
| `previous_id` | varchar(40) | Y | — | 정정 시 이전 요청 또는 최초 이관 요청 | 09·10·11·12·15 |
| `account_request_id` | varchar(40) | Y | — | 확인한 회원 계정의 최초 요청. 지갑 이관과 종료 요청에 필요 | 09·10·11·15 |
| `purpose` | varchar(24) | N | — | 받는 서비스와 목적 | 05·09·10·11·12·15 |
| `request_hash` | varchar(64) | N | — | 변경 불가 업무 입력의 확인값 | 09·10·11·15 |
| `status` | varchar(24) | N | `WAITING` | 요청 상태 | 05·09·10·11·12·15 |
| `first_sent_at` | timestamptz | Y | — | 최초 전송 직전 기록 시각. 실제 도착 여부와 구분 | 05·09·10·11·15 |
| `attempt_no` | integer | N | `0` | 전송 직전 저장하는 시도 순번. 재시도 때도 요청 번호는 유지 | 09·10·15 |
| `account_check_until` | timestamptz | Y | — | 재확인 선점 만료 시각 | 09·15 |
| `account_received_at` | timestamptz | Y | — | Account 최초 접수 시각. 미제공 시 확정 시각 기준 | 09·15 |
| `waiting_retry_at` | timestamptz | Y | — | 다음 통신 재시도 시각 | 09·15 |
| `waiting_retry_hash` | varchar(64) | Y | — | 재시도 요청 본문 SHA-256 | 09·15 |
| `waiting_retry_count` | integer | N | 0 | 연속 통신 실패 횟수 | 09·15 |
| `waiting_checked_at` | timestamptz | Y | — | 마지막 가입 대기 대조 시각. 파기 근거로 사용하지 않음 | 09·15 |
| `batch_key` | varchar(40) | Y | — | 계정 등록의 최근 전송 묶음 HTTP 키. Integration이 UUIDv7 36자로 발급하며 최신 상태 재확인 또는 묶음 재편성 때 교체 | 09·15 |
| `responded_at` | timestamptz | Y | — | 마지막 유효 응답 수신 | 05·09·10·11·15 |
| `result_ref` | varchar(40) | Y | — | 저장 번호 또는 회원번호. 가입 대기 또는 미저장 시 NULL | 09·10·11·12·15 |
| `first_request_ref` | varchar(40) | Y | — | 최초 요청 번호. 원본 중복에 대한 제공자의 연결 응답에서만 기록 | 10·11·15 |
| `result_hash` | varchar(64) | Y | — | 최초 결과 확인값 | 09·10·11·15 |
| `account_result` | varchar(24) | Y | — | 계정 정상 접수 결과. WAITING 가입 대기, LINKED 연결, CREATED 종전 생성 기록 | 09·11·12 |
| `pass_result` | varchar(24) | Y | — | Billing이 준 최초 발급 상태 | 10·11·12 |
| `original_expires_at` | timestamptz | Y | — | 만료 미발급(`EXPIRED`)으로 확정된 이용권의 원래 만료 시각. 본인 이관 진행 조회의 안내에만 씀. 그 밖에는 NULL(`ck_transfer_request_original_expiry`) | 09·10 |
| `close_reason` | varchar(24) | Y | — | 종료 요청(API-ACC-93)의 `closeReason`. 개시 뒤 첫 로그인 전 철회는 `REVOKED`를 `POST_OPEN_REVOKED`로 변환 | 09·15 |
| `close_type` | varchar(24) | Y | — | Account가 준 종료 구분(`closeType`). 종료 결과를 받았을 때만 | 09·11·12 |
| `reason_code` | varchar(40) | Y | — | 처리 결과 또는 보류 사유 | 09·10·11·12·15 |
| `finalized_at` | timestamptz | Y | — | 저장·최종 거절·종료 확정 시각 | 05·09·10·11·15 |

- **PK**: `request_id`
- **FK**: `(member_id, origin_id) → migration_member`, `(item_id, origin_id) → item_origin`, `(previous_id, origin_id)`와 `(account_request_id, origin_id) → transfer_request(request_id, origin_id)`. FK 대상 키는 `uq_member_ref`·`uq_item_owner`·`uq_tr_origin_ref`다. 이전 요청은 같은 업무의 이전 판 또는 원 지갑 요청이어야 한다. 전송 전 `WALLET`은 같은 원천 회원의 `ACCOUNT` 저장 건을, `MEMBER_CLOSE`는 실제로 보낸 `ACCOUNT` 요청을 참조하는지 확인한다. 종료 요청은 등록 보류·거절·응답 유실도 포함한다.
- **유일 제약**: `uq_tr_account (member_id) WHERE purpose = 'ACCOUNT'`. 한 판의 한 회원에게 등록 번호 하나만 만든다. 이전 판의 성공 이력은 원천 회원으로 찾는다. 미등록 확정 또는 등록 뒤 부분 불일치나 종전 번호 보류가 확인되면 새 판에서만 새 번호를 부여한다(D-ITG-27·34).
- **보류 사유**: `reason_code`의 HELD 값과 조치는 3.25를 따른다. `HELD / NAME_MISMATCH`는 `ITG_NAME_MISMATCH`로 기록한다. REJECTED의 최종 거절 사유는 원본 서비스의 결과로 보존한다.
- **전화번호 정정과 최초 이력 보존** · 등록 뒤 번호 정정은 종전 정책에서 이미 보류된 첫 로그인 전 회원만 대상이다. 생성·연결 모두 직전 등록 성공 요청(`ACCOUNT`·`STORED`)을 보존하고 새 정정 요청의 `transfer_request.previous_id`로 참조한다. `guard_transfer_target`은 첫 로그인 대기 중에 새 종료 확정본의 `migration.previous_id`가 가리키는 검증 판에서 같은 원천 회원의 `HELD`와 종전 번호 오류 또는 이름·생년월일 불일치 사유를 확인한다. 마감 명단에서 등록하고 종료 확정본에서 종전 보류를 복구했다면 두 참조가 가리키는 판은 서로 다르다. 부분 불일치 정정은 Account가 같은 원천·소유자와 현재 프로필 일치를 확인한다. 해제 뒤 API-ACC-62로 전송 조건을 다시 확인한다.
- **계정 요청의 잠금 순서** · 판 교체·보류 변경·최초 전송과 정정·재시도·응답 반영·파기 시 호출자가 먼저 `member_origin`을 `SELECT … FOR UPDATE`로 잠근다. 여러 원천이면 `origin_id` 오름차순으로 모두 잠근 뒤 `migration_member`, `transfer_request` 순서로 확인하고 쓴다. 따라서 `guard_transfer_target`이 회원 행을 읽을 때 원천 행은 이미 잠겨 있다. 전송 전 기록을 커밋한 뒤 Account를 호출하고 응답을 반영할 때 같은 순서로 다시 잠가 선점 차수와 최신 상태를 대조한다.
- **계정 결과 저장** · API-ACC-62 가입 대기는 `status=STORED`, `account_result=WAITING`, `result_ref=NULL`이다. 전송 전 상태인 `status=WAITING`과 구분한다. PASS 보류는 `status=HELD`, `reason_code=ITG_PASS_REQUIRED`이고 결과와 회원번호는 NULL이다. 연결 확정 시 같은 요청을 STORED·LINKED로 바꾸고 회원번호를 저장한다.
- **가입 대기 분할 대조(D-ITG-64)** · 현재 검증 판의 `migration_member`와 `member_origin`을 `origin_id`로 대조한다. 최초 `ACCOUNT` 요청이 위 가입 대기 결과이고 `user_id`가 비어 있으며 `is_first_login_pending=true`인 열린 건만 고른다. 연결·확정 불일치·PASS 대기·철회·종료 건은 제외한다. 최초 접수 시각은 해당 요청의 `finalized_at`이다. 이 시각부터 24시간이 지난 건만 정기 대조하며 재확인으로 기준 시각을 늦추지 않는다.
- **중복·누락 방지** · `request_id`로 나눈 7개 고정 그룹 중 한국 날짜로 하루 한 그룹을 대조한다. 다음 기동 때 누락 그룹을 우선 보충한다. 같은 요청을 중복 선점하지 않는다. 서로 다른 묶음도 순차 처리하며 정기 대조의 동시 호출은 지역별 Pod 2개 합산 최대 1건이다. 호출 후 최신 묶음 키와 현재 판·대기 상태를 다시 대조한다. `WAITING` 또는 `HELD / SOURCE_UNAVAILABLE`이면 해당 회차의 응답만 확인하고 가입 대기를 유지한다. 원천 확인 장애 응답의 `isFirstLoginPending=null`로 기존 대기 값 true를 덮어쓰지 않는다. 무응답을 완료로 기록하지 않는다. 분할 대조 이력은 파기 직전 확인 근거(`login_checked_at`·`purge_login_verified`)를 대신하지 않는다.
- **가입 대기 뒤 보류 이력** · 최초 `ACCOUNT` 요청의 `STORED`·`WAITING`·`result_ref=NULL`은 보존한다. 현재 보류는 `migration_member`에서 판정한다. [API-ACC-62 재확인](Integration_API명세서.md#itg-signup-hold)의 `firstRequestId`는 같은 원천의 최초 `request_id`와 대조하며 `ACCOUNT` 요청의 `first_request_ref`는 비워 둔다. 등록 응답 전 통지라면 재확인으로 최초 접수를 확인한 뒤 접수 이력과 현재 보류를 함께 기록한다.
- **기한 내 정정 연결** · 실제 첫 로그인 시각과 경로가 없고 대기 이력이 있으면, 같은 원천의 등록 성공 요청을 `previous_id`로 가리키는 정정 요청의 상태가 `STORED`이고 결과가 `CREATED` 또는 `LINKED`이며 `responded_at`이 회원별 보관 기한 전인 경우에만 정상 연결 근거로 인정한다. API-ACC-62는 정정 후에도 최초 생성·연결 결과를 유지한다. 대기 해제와 소유자 일치를 확인하고 D-ITG-58의 30일(안) 이내에만 후속 전송한다. 대기 이력은 보존하고 로그인 시각을 만들어 넣지 않는다.
- **판 교체와 보류 반영 순서** · 직전 정정 요청도 불일치로 `HELD`이면 그 요청만 같은 트랜잭션에서 `ENDED`로 먼저 닫는다. 최초 성공 요청은 `STORED`로, 직전 판의 회원은 새 요청 기록까지 `HELD`로 유지한다. 새 정정 요청은 새 판을 현재 판으로 바꾼 뒤, 직전 판의 회원 행을 `SUPERSEDED`로 닫기 전에 같은 트랜잭션에서 기록한다. 정정 없이 판만 바뀌면 유효한 보류를 새 판에 이어받는다. 해제된 보류와 더 오래된 판의 보류는 근거로 쓸 수 없다. `uq_tr_origin`은 같은 원천 회원의 미확정 요청을 한 건으로 제한한다.
- **유일 제약**: `uq_tr_origin (origin_id) WHERE purpose = 'ACCOUNT' AND status NOT IN ('STORED','REJECTED','ENDED')`. 다른 판의 미확정·보류 요청이 있으면 같은 원천 회원에게 두 번째 번호를 발급하지 않는다. 원본 정정은 미등록 확인 또는 등록 뒤 부분 불일치나 종전 번호 보류를 확인한 뒤 새 판에 연결한다. 정정·종료 시에도 최초 성공 요청은 `STORED`로 유지한다. 탈퇴 확정·종료 요청·보관 기한 만료 건은 다시 열지 않는다(D-ITG-27·42).
- `uq_payment_request`는 한 결제 항목에 거절·종료 외 요청을 하나만 허용한다.
- **유일 제약**: `uq_tr_open (item_id) WHERE purpose IN ('PASS','RENTAL','WALLET') AND status NOT IN ('REJECTED','ENDED')`. 최초 저장 또는 진행 중 요청을 한 건만 허용한다. 거절된 원본은 근거와 변경 입력을 확인할 때만 새 요청을 연결한다. 탈퇴 처리 중으로 저장되지 않은 이용권의 내용이 정정되면 최초 요청을 ENDED로 닫는 트랜잭션에서 `previous_id`로 연결한 새 요청을 만든다(D-ITG-66, 구현 전). 정정은 별도 버전 제약을 둔다(D-ITG-27·29).
- **색인**: `ix_tr_member (member_id, purpose)`. 회원별 대조·전송 차단에 쓴다(D-ITG-34·39). `ix_tr_origin_all (origin_id)`은 회원의 이관 완료를 판정할 때 전송 목적과 상태에 관계없이 같은 원천의 요청을 찾는 데 쓴다.
- **전송과 연결** · `guard_transfer_target`은 목적별로 새 전송과 재시도를 제한한다. 계정 등록(`ACCOUNT`)과 종료 요청(`MEMBER_CLOSE`)은 준비·활성 상태에서 검증된 마감 명단 또는 종료 확정본의 회원에 한해 보낸다. 서비스 개시 시각에 회원별 보관 연수를 더한 시각부터 계정 신규 등록·등록 뒤 정정·일반 재시도를 막는다. 파기 전 재확인(D-ITG-51)은 실제로 보낸 건에 한해 기존 요청 번호·내용·등록 시도 순번을 유지하고 새 묶음 키로 조회하며, 이미 보낸 요청의 응답은 기록한다. 30일(안) 후속 처리(D-ITG-58)는 권리 자료에만 적용한다. 개시 전 종료 요청은 결과를 받아야 준비 완료다. 개시 뒤에는 첫 로그인 전 철회 요청과 탈퇴 처리로 보류됐던 종료 요청의 재전송도 가능하다. 권리 저장과 정정(`PASS`·`RENTAL`·`WALLET`·`CORRECTION`)은 검증된 종료 확정본의 회원이고, ACTIVE이며 보관 기한 안 또는 D-ITG-58의 30일(안) 후속 처리 범위이고, 회원번호가 있고 첫 로그인 대기가 거짓일 때만 보낸다. 준비본·이전 거부와 철회·탈퇴 확정·처리 종료 건은 권리 전송을 차단한다. 정상 계정은 LINKED, 가입 대기는 WAITING, 전화번호 단독은 PASS_REQUIRED로 기록한다. CREATED는 종전 이력이다. 이름·생년월일 대조 실패, 기관 내 중복이나 원천 소유자 충돌은 해당 회원만 보류한다.
- **종료 요청** · `MEMBER_CLOSE`는 항목 없이 `account_request_id`로 그 회원의 계정 요청을 가리키고 `close_reason`이 필수다(`ck_tr_close`). API-ACC-93에는 계정 요청의 `request_id`를 `accountRequestId`로, 등록한 판의 `migration_id`를 `migrationRef`로 보내며 새 계정 요청 번호를 만들지 않는다. `uq_tr_close (origin_id) WHERE purpose = 'MEMBER_CLOSE' AND status NOT IN ('REJECTED','ENDED')`로 원천 회원마다 한 건만 둔다. `CLOSED`는 STORED와 `close_type`, `HELD / WITHDRAWING`은 HELD·`ITG_ACCOUNT_DEFERRED`, `REJECTED`(`REF_MISMATCH`·`NOT_FOUND`)는 HELD·`ITG_MEMBER_CLOSE_REJECTED`로 기록한다. 개시 뒤 첫 로그인 전 철회는 `POST_OPEN_REVOKED`로 요청한다. `NOT_FIRST_LOGIN_PENDING`이면 계정은 유지하고 탈퇴를 안내한다. `SERVICE_NOT_STARTED`이면 개시 상태를 확인하고 성공으로 기록하지 않는다. 무응답은 같은 본문으로 다시 보낸다.
- **종료 결과와 등록 이력** · `CLOSED` 확인 시 같은 트랜잭션에서 `MEMBER_CLOSE`에 `STORED`·`close_type`·응답 및 확정 시각을 기록하고 회원 행은 `ENDED`·`MEMBER_CLOSED`로 닫는다. 이미 철회로 닫았으면 `WITHDRAWN`과 전송 중단을 유지한다. 원래 `ACCOUNT`의 성공 결과(`STORED`, `result_ref`, `account_result`, 최초 확정 시각)와 최종 거절(`REJECTED`)은 그대로 둔다. 종료가 확인된 미확정·보류 요청만 `ENDED`로 바꾸고 `finalized_at`을 기록한다. 종료 구분으로 최초 생성·연결 결과를 추정하지 않는다(`ck_tr_result`·`ck_tr_stored`, D-ITG-49·60).
- **전송 전 검사** · 상품명(100자 이하)·사용 여부·사용 기간·상태 코드와 `unsupportedConditions`는 승인 기간 중 임시 자료의 `normalized_data`에서 복원한다. 요청 본문 비교에 조건 목록을 포함한다. 이용권·대여·지갑 원본 번호는 공백 없는 유효값 1~80자까지 원형으로 보존한다. 반납 완료 건의 기존 번호가 80자를 넘으면 원천 행만 보류한다. 지역 Rental의 [API-RNT-44](../rental/Rent_API명세서.md#api-rnt-44)와 저장 기준이 같다(D-RNT-166). 요금이 있으면 승인된 원화의 0 이상 정수와 `KRW`를 함께 보낸다. 승인 범위 밖의 종료 사유·요금 단위·지갑 단위도 해당 항목만 보류한다. 원천 기록 번호(1~80자), 지갑 단위(`POINT`), 소멸 조건(최대 200자), 정정 사유(최대 300자), 금액과 영문 필드명은 API 3장에 따른다.
- **이용권 전송 순서**: `ix_origin_user`로 같은 지역·모두타 회원의 모든 원천을 찾고 `ix_tr_pass_pending`으로 그 원천의 이용권 요청 중 진행 건을 확인한다. 대상은 계정 연결과 전송 조건이 확인된 권리다. 현재 판에서 같은 원본은 한 건만 선택한다. `temporary_record.normalized_data`에서 사용 여부와 원래 만료 시각을 읽는다. 이미 사용 중인 것을 만료가 이른 순으로, 이후 미사용권을 선택한다. 동률은 `item_origin.source_system_id`와 `source_item_id`의 UTF-8 바이트 오름차순으로 정한다. 미사용권에 임의 만료 시각을 만들지 않는다.
- **이용권 전송의 동시 실행**: 첫 시도와 복구 모두 전송 대상 결정 트랜잭션에서 지역과 모두타 회원번호로 같은 PostgreSQL 트랜잭션 자문 잠금을 얻는다. 잠금 뒤 새 조회로 이전 요청과 현재 전송 후보를 다시 읽는다. 이미 전송한 미확정·처리 중·재시도·탈퇴 취소 대기가 있으면 그 건만 복구하며 뒤의 요청은 WAITING으로 유지한다. 정정으로 보류된 건(`ITG_COMPARISON_PENDING`)과, 탈퇴 취소를 확인했으나 현재 확정본에서 제외·보류돼 다시 보낼 항목이 없는 미저장 건은 뒤의 요청을 막지 않는다. 이미 전송한 건끼리 겹치면 처리 중·미확정 건을 탈퇴 취소 대기 건보다 먼저 복구하고, 탈퇴 취소 대기 건끼리는 최초 전송 시각(`first_sent_at`), 같으면 요청 번호 순으로 복구해 서로 기다리지 않게 한다. 최초 후보 하나만 PROCESSING과 복구 예약을 함께 저장한 뒤 잠금을 풀고 Billing을 호출한다. 네트워크 응답을 기다리며 잠금을 잡지 않는다.
- **다음 이용권**: 저장(승계 대기 포함), 미저장 확정 거절 또는 미지원 조건처럼 해당 건만 보류할 수 있는 확정 응답이면 다음 후보를 고른다. 결과를 알 수 없는 HELD는 뒤의 전송을 막는다. 탈퇴 확정·운영 종료·전송 가능 기한 만료(D-ITG-58) 시 추가 전송을 차단한다. 기존 미확정 건은 허용된 조회와 인계만 한다. 사후 연결·정정으로 새로 확인된 권리는 미전송분에만 포함한다. 최초 처리와 재시도에는 같은 선점 차수 검사와 D-ITG-37의 탈퇴 대조를 적용한다(D-ITG-28·42).
- **전송과 복구**: `ix_tr_batch (batch_key) WHERE batch_key IS NOT NULL`로 최근 계정 묶음을 찾는다. 같은 묶음의 통신 재시도는 요청 번호순으로 본문을 복원하고 저장한 키를 재사용한다. 이미 보낸 계정 요청의 [최신 상태 재확인](Integration_API명세서.md#itg-signup-hold)은 등록 시도 순번·요청 번호·원천 참조·내용을 유지하고 새 `Idempotency-Key`를 쓴다. 같은 지역에서 원래 등록의 공통 필드 6개가 같은 건만 요청당 최대 500명씩 묶는다. 정기 대조는 일일 인원 상한 없이 해당 그룹 전체를 처리한다. Account의 수신 한도는 80자이며 Integration이 발급하는 36자는 이 열의 한도 40자 안에 들어간다. 일부 응답이 확정·파기됐거나 대상이 바뀐 경우 남은 회원만 새 묶음 키로 편성한다. 미전송은 시도 0이며 전송 묶음 키를 비운다. 계정 근거에 자기 요청 번호는 금지한다. 최신 상태 확인을 제외한 전송 직전에는 시도 순번을 1 올리고 첫 전송 시각·계정 묶음 키·PROCESSING과 `recovery_task` 선점을 함께 커밋한다. 요청 목적과 항목 종류가 같은지 확인하고 CORRECTION은 같은 지갑의 최초 WALLET 저장 요청으로 추적한다. 최신 미완료 시도와 선점 차수가 모두 맞을 때만 응답을 적용한다. 전송 가능 기한 만료(D-ITG-58)·탈퇴 확정·지역 종료와 경합하면 쓰기를 닫고 종료 확인 근거만 남긴다(D-ITG-35·42).
- **검사 제약**: 계정 요청과 종료 요청이면 item_id는 NULL, 나머지는 필수다. 종료 요청의 저장 성공에는 저장 번호 대신 종료 구분이 필수다. 요청과 회원 원천이 일치해야 한다. 최초 저장 성공에는 저장 번호, 계정 성공에는 생성·연결, 이용권 성공에는 최초 발급 상태가 필수다. 승계 대기도 저장 성공이다. `pass_result`의 WAITING은 Billing이 반환한 발급 대기이며 `status`의 WAITING(아직 보내지 않음)과 다르다. 원본 중복이면 제공자가 응답한 다른 최초 요청 번호만 first_request_ref에 둔다. 응답 전·계정에는 쓰지 않는다. `previous_id`는 정정·재개 등 선행 요청이므로 대체하지 않는다. 저장·최종 거절은 응답 시각이 필요하며 종료를 포함한 세 상태에만 확정 시각을 둔다. HELD와 REJECTED에는 사유를 남긴다. 이전 지갑 요청 없는 정정은 금지한다(D-ITG-28·29). 원래 만료 시각은 이용권 요청의 최초 발급 상태가 만료 미발급일 때만 둔다(D-ITG-56). 대조가 끝나 임시 자료를 지운 뒤에도 이 값은 요청 행에 남는다.
- **복구**: 전송 전에 번호·임시 입력을 함께 고정한다. 같은 번호의 내용이 달라지면 차단한다. 묶음이 바뀌어도 회원별 번호는 유지한다. 일시 보류와 처리 중을 최초 확정 결과로 고정하지 않는다. 종료한 계정의 늦은 성공으로 후속 전송을 열지 않는다(D-ITG-27·35·37).

**값 목록**

| 컬럼 | 값 | 기능명세서의 이름 |
|---|---|---|
| `purpose` | `ACCOUNT` | 계정 등록 |
| `purpose` | `MEMBER_CLOSE` | 등록 뒤 종료 요청 |
| `purpose` | `PASS` | 이용권 승계 |
| `purpose` | `RENTAL` | 과거 대여 |
| `purpose` | `PAYMENT` | 과거 결제 |
| `purpose` | `WALLET` | 최초 잔액 |
| `purpose` | `CORRECTION` | 잔액 정정 |
| `status` | `WAITING` | 대기 |
| `status` | `PROCESSING` | 처리 중 |
| `status` | `UNKNOWN` | 응답 미확정 |
| `status` | `HELD` | 보류 |
| `status` | `RETRY` | 재시도 대기 |
| `status` | `STORED` | 저장 확인 |
| `status` | `REJECTED` | 최종 거절 |
| `status` | `ENDED` | 처리 종료 |
| `account_result` | `CREATED` | 생성 |
| `account_result` | `LINKED` | 연결 |
| `pass_result` | `ISSUED` | 발급 |
| `pass_result` | `WAITING` | 승계 대기. 요청 상태는 저장 성공인 STORED로 구분 |
| `pass_result` | `EXPIRED` | 만료 미발급 |
| `close_reason` | `REFUSED` | 이전 거부 |
| `close_reason` | `REVOKED` | 기존 서비스 종료 전 철회 |
| `close_reason` | `POST_OPEN_REVOKED` | 개시 뒤 첫 로그인 전 철회(Account API-ACC-93) |
| `close_reason` | `LEGACY_LEFT` | 기존 서비스 탈퇴 |
| `close_type` | `ACCOUNT_PURGED` | 첫 로그인 전 계정 파기 |
| `close_type` | `LINK_CLOSED` | 연결만 종료 |
| `close_type` | `REQUEST_CLOSED` | 대기 요청 종료 |

#### 3.18.1 payment_check

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
|---|---|---|---|---|---|
| `request_id` | varchar(40) | N | — | PK, transfer_request 참조 | F-ITG-10 |
| `expires_at` | timestamptz | N | — | 결제 보관 만료 시각 | F-ITG-15 |
| `next_check_at` | timestamptz | N | now() | 조회 선점과 다음 확인 시각 | F-ITG-15 |
| `failures` | integer | N | 0 | 연속 실패 횟수, 0 이상 | F-ITG-15 |
| `linked_hash` | varchar(64) | Y | — | 동일 지역 LINKED의 결제 번호와 저장 내용 대조값 | F-ITG-10 |
| `checked_hash` | varchar(64) | Y | — | 최초 요청 번호의 SAVED 대조값. linked_hash가 있을 때만 기록 | F-ITG-15 |

동일 지역에서 연결되면 최초 요청 번호와 `linked_hash`를 함께 저장한다. `checked_hash`가 비어 있으면 최초 번호로 다시 조회한다. 무응답·NONE은 재조회하며 두 대조값이 다르면 양쪽 증빙을 보존한다. 최초 지역이 다르면 보조 조회를 하지 않는다.

### 3.19 temporary_record

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
|---|---|---|---|---|---|
| `record_id` | varchar(40) | N | — | 임시 자료 번호 | 07~11·15 |
| `file_id` | varchar(40) | N | — | 원본 구성 파일 | 05·07·08·11 |
| `line_no` | integer | N | — | 파일의 논리 레코드 번호. 헤더가 있으면 헤더부터 1로 계산 | 07·08·11 |
| `member_id` | varchar(40) | Y | — | 유효한 이관 근거를 확인한 회원의 처리 번호 | 05·08·09·10·11·15 |
| `import_item_id` | varchar(40) | Y | — | 이용권·대여·지갑·과거 결제 원본 행이면 연결 | 08·09·10·11·15 |
| `request_id` | varchar(40) | Y | — | 요청을 준비했을 때만 연결 | 09·10·11·15 |
| `account_ref` | text | Y | — | [회원별 등록·재확인](Integration_API명세서.md#itg-s3-input)에 쓰는 최초 판의 불투명 참조(`memberDataRef`). 원문 파기 후에도 가입 대기·PASS 보류의 연결 또는 종료 대조까지 유지 | 07·08·09·15 |
| `minutes_per_use` | integer | Y | — | 이용권 1회 사용 시간(분) | 08·10 |
| `raw_balance` | text | Y | — | 지갑 금액의 정밀도·단위 변환 전 문자열. 400.9도 그대로 유지 | 08·10·11·15 |
| `normalized_data` | jsonb | Y | — | 대조용 변환값. 비밀번호·전화번호·이름·생년월일 원문 제외 | 08·09·10·11·15 |
| `request_data` | jsonb | Y | — | 해당 회원·항목의 고정 요청값. 등록 당시 `serviceName`과 판·기관·원천 회원·요청 번호를 `account_ref`와 함께 복원한다. 이후 판으로 덮어쓰지 않고 회원별 대조 뒤 파기한다. 일괄 전송 전체는 보관하지 않음 | 09·10·11·15 |
| `response_data` | jsonb | Y | — | 대조 전의 항목별 상세 응답 | 09·10·11·12·15 |
| `expires_at` | timestamptz | Y | — | D-ITG-51의 자료별 만료 시각. 이용권은 지정된 종료일, 대여는 1년, 지갑·옛 결제·종료일 없는 미사용 이용권은 3년. 재전송으로 연장하지 않음 | 07~11·15 |

- **PK**: `record_id`
- **FK**: `file_id → migration_file.file_id`, `member_id → migration_member.member_id`, `import_item_id → migration_item.import_item_id`, `(request_id, member_id) → transfer_request`의 `uq_tr_member_ref`. 행 번호는 양수이며 요청을 연결할 때 같은 회원이 필수다.
- **유일 제약**: `uq_tmp_line (file_id, line_no), uq_tmp_request (request_id)`. 단일 원본으로 중복 요청 본문을 만들지 않는다. 요청 전이나 제외 행은 번호가 비어 있다(D-ITG-07·27).
- **색인**: `ix_tmp_expiry (expires_at), ix_tmp_member (member_id)`. 종료 요청 결과나 회원 대조 완료 시 즉시 파기한다. 보관 기한 도래 시에는 3.15의 파기 확인과 후속 처리 기준을 먼저 적용한다. 서비스 개시 전과 첫 로그인 전에는 권리 자료를 이 테이블에만 두고 Billing·Rental·Mileage에 보내지 않는다(D-ITG-07·34·50·51).
- **검사 제약**: 표준화된 이용 시간이 있으면 양수. 대여는 시점별 자산 대조 뒤 대여·반납 시각, 종료 사유, 원천에 있는 경우에만 요금·단위를 담는다. 이용권은 원래 기간·시작·만료·사용 여부, 지갑은 기록 번호·단위·소멸 조건을 담는다. JSON은 재생에 필요한 구조가 다른 일시 자료에 한정한다. 조회·중복 판정은 별도 열과 키를 사용한다(0.6, D-ITG-25·26).
- 원천 잔액은 소수 넷째 자리까지 그대로 보낸다. [Mileage](../mileage/Mileage_API명세서.md#api-mil-12)에서 1포인트를 1P로 환산하고 1P 미만을 버린 뒤 저장한 정수 P로 대조한다. 최초 0P는 전후 잔액 없이 번호와 0P 결과로 확인한다. 대조 후 상세 응답·금액 원문을 즉시 지운다(R-ITG-04·06).

### 3.20 withdrawal_notice

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
|---|---|---|---|---|---|
| `notice_id` | varchar(40) | N | — | 지역 통지 기록 번호 | 09·10·11·15 |
| `user_id` | varchar(40) | N | — | Account 회원번호 | 09·10·11·15 |
| `withdrawal_id` | varchar(40) | N | — | 탈퇴 신청 번호 | 09·10·11·15 |
| `kind` | varchar(24) | N | — | 통지 유형 | 09·10·11·15 |
| `occurred_at` | timestamptz | N | — | 취소는 이벤트 봉투 occurredAt, 확정은 Account 최초 확정 시각 | 09·10·15 |

- **PK**: `notice_id`
- **유일 제약**: `uq_notice_kind (user_id, withdrawal_id, kind)`. EV-ACC-04는 봉투의 `tenantId`가 자기 지역과 일치할 때만 처리한다. 회원번호가 아직 연결되지 않았다면 `accountRequestIds[]`를 자기 지역의 `transfer_request` 중 `purpose=ACCOUNT`인 행의 `request_id`와 대조한다. 번호 목록을 복제하지 않고 일치하는 요청의 종결과 탈퇴 기록을 한 트랜잭션에서 처리한다. 중복 통지는 기존 기록을 사용한다(D-ITG-37·39·45).
- **색인**: `ix_notice_final (user_id) WHERE kind = 'CONFIRMED'`. 늦은 성공 응답·취소를 처리하기 전에 종료 기록을 대조한다. 계정 응답이 없어도 통지를 받을 수 있어 회원 FK를 요구하지 않는다(D-ITG-39).

**값 목록**

| 컬럼 | 값 | 기능명세서의 이름 |
|---|---|---|
| `kind` | `CANCELED` | 탈퇴 취소 |
| `kind` | `CONFIRMED` | 탈퇴 확정 |

### 3.21 pass_rejection

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
|---|---|---|---|---|---|
| `rejection_id` | varchar(40) | N | — | 거절 번호 | 10·15 |
| `request_id` | varchar(40) | N | — | 이용권 승계 요청 | 10·11·15 |
| `attempt_no` | integer | N | — | 같은 요청의 시도 순번 | 10·15 |
| `user_id` | varchar(40) | N | — | 거절된 회원번호 | 10·15 |
| `withdrawal_id` | varchar(40) | N | — | Billing이 그 시도에 반환한 탈퇴 요청 번호 | 10·11·15 |
| `rejected_at` | timestamptz | N | — | 응답 시각 | 10·15 |
| `notice_id` | varchar(40) | Y | — | 정확히 일치한 취소 또는 확정 근거 | 10·11·15 |
| `retried_at` | timestamptz | Y | — | 이 거절을 해소하기 위해 실제 재요청한 시각 | 10·15 |
| `retry_result` | varchar(40) | Y | — | 다음 응답의 결과 구분 | 10·11·15 |

- **PK**: `rejection_id`
- **FK**: `request_id → transfer_request.request_id`, `notice_id → withdrawal_notice.notice_id`
- **유일 제약**: `uq_pass_attempt (request_id, attempt_no)`. 시도 순번은 양수다. 정확한 취소 통지와 최신 PASS 거절 시도가 일치한 때만 재요청하고, 시각과 뒤따른 응답 결과를 연결한다. 저장된 이용권에는 재전송을 예약하지 않는다(D-ITG-37). 예약은 취소 통지의 `notice_id`가 있고 `retried_at`이 빈 최신 거절로 나타내며, 요청은 실제로 다시 보낼 때까지 HELD로 둔다.
- **색인**: `ix_pass_cancel (user_id, withdrawal_id) WHERE retried_at IS NULL`. 동일 신청의 취소를 찾아 최신 미저장 거절만 다시 보낸다. 새 탈퇴 번호로 거절되면 이전 예약을 닫는다. 탈퇴 확정이 우선이다(D-ITG-37·39).

### 3.22 wallet_progress

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
|---|---|---|---|---|---|
| `item_id` | varchar(40) | N | — | 원 지갑 연결 번호 | 08·11·12·15 |
| `first_request_id` | varchar(40) | N | — | 최초 저장을 확인한 이 지역의 WALLET 요청 번호. result_ref가 이관 내역 번호 | 08·11·12·15 |
| `verified_version` | bigint | N | — | 검증을 통과한 최신 정정 차수 | 08·12·15 |
| `accepted_version` | bigint | N | — | 보류를 포함한 최신 유효 접수 차수 | 11·12·15 |
| `sent_hash` | varchar(64) | Y | — | 저장 결과 확인 후 기록하는 원본 기록 번호와 금액의 해시. 두 값의 변경 대조 | 11 |
| `applied_version` | bigint | N | — | 실제 반영한 최종 차수 | 11·12·15 |

- **PK**: `item_id`
- **FK**: `item_id → item_origin.item_id`, `first_request_id → transfer_request.request_id`
- **유일 제약**: `uq_wallet_first (first_request_id)`. 최초 이관 번호를 확인한 지갑만 정정할 수 있다(D-ITG-29). 다른 지역의 기존 이관과 연결된 경우에도 `first_request_id`는 이 지역에서 저장 결과를 받은 `transfer_request.request_id`다. Mileage의 `migrationId`는 그 행의 `result_ref`, 외부의 다른 `firstRequestId`는 `first_request_ref`에만 둔다.
- **검사 제약**: verified_version ≥ accepted_version ≥ applied_version ≥ 0. 원천 순서와 검증된 판의 대응을 고정한다. 최초 저장 직후 세 차수는 모두 0이다. 정정 내역에는 양수만 사용한다. 지갑 행을 잠그고 최신 유효 판을 조건으로 갱신한다(D-ITG-29).

### 3.23 wallet_correction

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
|---|---|---|---|---|---|
| `request_id` | varchar(40) | N | — | 정정 요청 번호 | 11·12·15 |
| `item_id` | varchar(40) | N | — | 지갑별 기준 | 11·12·15 |
| `revision` | bigint | N | — | 원천의 정정 순서 | 08·11·12·15 |
| `source_version` | varchar(40) | N | — | 정정 자료 판 | 08·11·12·15 |
| `content_hash` | varchar(64) | N | — | 최종 잔액·원천 단위·사유 등 동일 내용 대조 | 08·15 |
| `correction_id` | varchar(40) | Y | — | Mileage 정정 번호. 잔액 부족 보류 때도 보존 | 11·12·15 |
| `review_ref` | text | Y | — | 잔액 부족 후 재심사 근거 참조 | 12·15 |
| `applied_at` | timestamptz | Y | — | 반영 또는 거절을 확정한 시각. 보류 중에는 NULL | 11·12·15 |
| `compared_at` | timestamptz | Y | — | 실제 반영 차액의 대조 완료 시각 | 11·12 |

- **PK**: `request_id`
- **FK**: `request_id → transfer_request.request_id`, `item_id → wallet_progress.item_id`
- **유일 제약**: `uq_correction_rev (item_id, revision), uq_correction_ver (item_id, source_version)`. 같은 판의 요청 번호를 다시 만들지 않는다. 지갑별 내부 정정 차수는 3.22, 기존 기관의 원천 판 순서 검증은 부록을 따른다(D-ITG-29).
- **검사 제약**: 차수는 양수다. 정정 번호가 없으면 확정 시각을 넣을 수 없다. 공백 번호와 확정 전 대조는 금지한다. 지갑을 잠그고 `transfer_request`의 처리 결과와 다음 값을 함께 저장한다. 최초 지갑과 일치하는 정정 요청만 연결한다. 대조 전 최종 잔액은 temporary_record, 단위는 item_origin이 가진다. 400점에서 350점으로 바뀌면 350점을 보내고 중앙 Mileage가 계산한 차액만 검증한다. 잔액 부족 시 처음 번호와 같은 내용으로 최신 보류 건만 재심사한다(D-ITG-29·39).

| Mileage 판정 | correction_id | applied_at | compared_at |
|---|---|---|---|
| 첫 응답 대기 | NULL | NULL | NULL |
| HELD 잔액 부족 | 응답의 adjustmentId | NULL | NULL |
| REJECTED 최종 거절 | 같은 정정의 adjustmentId | decidedAt | NULL |
| APPLIED 반영 | 같은 정정의 adjustmentId | decidedAt | 차액 대조 성공 후에만 기록 |

`LINKED`는 원래 정정 건의 `linkedOutcome`을 따른다. 재심사 중 무응답이면 이미 받은 정정 번호를 유지한다. 번호가 충돌하거나 필수값이 빠지면 기존 결과를 덮지 않는다. 이전 판의 늦은 보류 응답은 확정된 판을 되돌리지 못한다. 실제 반영·거절 구분은 연결된 요청의 처리 결과로 확인한다.
- API-ITG-02 이관 진행 집계 조회는 선택한 판의 `migration_member` 중 COMPLETED만 이관 완료 수로 센다. 지갑 정정은 해당 판의 `migration_item`에서 원 지갑을 찾아 `wallet_correction`의 판과 요청을 대조한다. 전송 전 정정 대상도 대기에 포함하고 재요청이나 반복 표시로 건수를 늘리지 않는다(D-ITG-29).

### 3.24 closure_review

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
|---|---|---|---|---|---|
| `review_id` | varchar(40) | N | — | 종료 확인 기록 번호 | 05·11 |
| `legacy_org_id` | varchar(40) | N | — | 대상 기관 | 05·11 |
| `migration_ref` | varchar(40) | N | — | 원래 이관 번호. 임시 본문 파기 뒤에도 인계 시 사용 | 05·11 |
| `request_ref` | varchar(40) | N | — | 기존 요청 번호. 인계 후에도 독립적으로 조회 | 05·11 |
| `target` | varchar(24) | N | — | 조회 또는 인수 주체 | 05·11 |
| `purpose` | varchar(24) | N | — | 업무 구분 | 05·11 |
| `status` | varchar(24) | N | — | 확인 상태 | 05·11·15 |
| `checked_at` | timestamptz | Y | — | 최종 대조 시각. 계정은 재조회하지 않음 | 11 |
| `withdrawal_ref` | varchar(40) | Y | — | Billing이 탈퇴 처리 중 미저장으로 회신한 탈퇴 요청 번호 | 11 |
| `billing_hold_reason` | varchar(40) | Y | — | Billing 조건 보류 코드. 탈퇴 처리 중 미저장과 구분 | 11 |
| `first_request_ref` | varchar(40) | Y | — | 조회한 번호와 다른 최초 요청 번호. Billing·Rental·Mileage가 연결한 경우만 기록 | 11 |
| `rejection_reason` | varchar(40) | Y | — | 최종 거절 응답의 비식별 사유 코드 | 11 |
| `unknown_reason` | varchar(40) | Y | — | 미확정 사유. 계정 인계 시 `NO_RESPONSE`·`HELD`·`REF_MISMATCH` 중 하나 | 05·11·15 |
| `handoff_ref` | text | Y | — | 계정 인수 또는 Tenant 재조회 증빙 참조 | 11 |
| `accepted_at` | timestamptz | Y | — | 계정 인수 시각 또는 Tenant가 재조회 증빙을 남긴 시각 | 11 |
| `lookup_verified_at` | timestamptz | Y | — | 계정 인수 또는 Tenant의 재조회 증빙을 확인한 시각 | 11 |
| `finished_at` | timestamptz | Y | — | 지역 확인 업무를 마감한 시각 | 11 |

- **PK**: `review_id`
- **유일 제약**: `uq_review_request (target, purpose, request_ref)`. 임시 자료를 파기해도 인계 근거가 남도록 원래 번호를 논리 참조한다. 원래 지역은 인계 시 지역 스키마 설정에서 꺼내 전달한다(D-ITG-38).
- **색인**: `ix_review_open (target, purpose, request_ref) WHERE finished_at IS NULL`. 조회 시 유형별 요청 번호만 최대 100개씩 묶는다. 수신 상한이 더 낮으면 그 값을 적용한다. 계정은 포함하지 않는다(D-ITG-38).
- **조회 번호와 최초 번호** · `request_ref`는 보낸 번호다. API-BIL-25의 `firstSuccessionRequestId`, API-RNT-45의 `firstReflectRequestId`, API-MIL-14의 `linkedRequestId`가 별도 최초 요청을 가리키면 `first_request_ref`에 기록한다. 조회한 번호와 같거나 공백인 연결 번호는 비정상 응답으로 분리한다. 원본이 같은 별도 번호에 대한 결과를 두 번 세지 않는다. 최초 저장 번호와는 별개다. ACCOUNT와 기록 없음·미확인에는 연결 번호를 두지 않는다. 번호만 기록하며 탈퇴자의 회원번호나 이미 지운 자료를 복원하지 않는다.
- **검사 제약**: ACCOUNT는 계정, BILLING은 PASS, RENTAL은 과거 대여, MILEAGE는 WALLET·CORRECTION에 대응한다. 이관 번호와 원래 요청 번호는 공백일 수 없다. 계정 미확정 건은 지역에서 별도로 조회하지 않고 UNKNOWN에서 HANDOFF로만 넘긴다. 최종 거절은 REJECTED와 제공자별 사유를 기록한다. 지역 Rental의 탈퇴 확정도 최종 거절이다. Billing의 탈퇴 처리 중과 조건 보류는 모두 HELD지만 각각 탈퇴 요청 번호와 보류 사유 중 하나만 남긴다. 필수값 누락·모순은 UNKNOWN으로 분리한다. HANDOFF로 바꿔도 이 근거는 보존한다. Mileage만 PROCESSING을 쓰고 잔액 부족 보류는 정정에만 허용한다. 마감 시 확인 시각이 필요하며 STORED·REJECTED 이외에는 HANDOFF로 전환해 원래 사유·증빙·인수와 조회 검증 시각을 남겨야 한다. 응답의 ‘없음’은 미등록으로 단정하지 않는다. 저장·재심사·계정 재등록은 금지한다. 업무 마감은 시민의 이관 완료를 뜻하지 않는다(D-ITG-38).
- **계정 인수 확인** · [Account F-ACC-29 P2](../account/Account_API명세서.md#api-acc-63)는 인수 기록을 다시 읽어 회신한다. API-ACC-63으로 같은 지역·기관·이관 번호별 1~100건을 보낸다. `request_ref`가 `accountRequestId`이고 `checked_at`은 보낸 `lastCheckedAt`이다. 번호별로 `isTakenOver=true`, 유효한 `handoverRef`와 `receivedAt`, `storedResult` 6종(`CREATED`·`LINKED`·`HELD`·`REJECTED`·`CLOSED`·`NONE`) 중 하나를 모두 확인한다. 저장 결과 코드는 별도 복제하지 않는다. 인수 확인과 안내 명단 검증은 분리한다. API-ACC-63에는 `userId`가 없으므로 후속 승계를 재개하지 않는다. 안내 여부는 3.30에서 원래 계정 요청 번호로 확인한다. `NONE`을 포함해 어떤 인수 결과도 이관 성공 집계를 바꾸지 않는다.
- **계정 인수 기록** · `unknown_reason`이 `NO_RESPONSE`·`HELD`·`REF_MISMATCH` 중 하나이고 인수를 검증한 번호만 `handoff_ref`에 인수 참조 번호, `accepted_at`에 인수 시각, `lookup_verified_at`에 회신을 검증한 시각을 함께 저장하고 `HANDOFF`로 전환한다. 검증 시각이 인수 시각보다 이르거나 필수 근거가 빠지면 `UNKNOWN`을 유지한다. 같은 증빙으로 두 번 마감하지 않는다.
- **계정 외 검증** · [공통 설계 10.1](../공통_설계문서.md#101-바로-묻거나-요청하는-것feign)에 따라 Tenant가 Billing·지역 Rental·Mileage·Payment의 미확정 번호로 결과를 직접 재조회한다. 각 서비스에 별도 인수 API는 없다. Integration이 자체 조회한 시각으로 `accepted_at`이나 `lookup_verified_at`을 채우지 않는다. [API-ITG-10](Integration_API명세서.md#api-itg-10)에 계정 증빙·안내 명단과 구분한 번호 목록을 두는 안이다. 미확정 범위의 원 요청 번호는 [3.32](#332-pending_list)의 `pendingLists`로 제공한다. 최초 요청 번호로 바꾸거나 회원·원본·금액을 함께 보내지 않는다. 재조회 증빙을 확인할 수 있을 때까지 미확정 사유와 상태를 유지한다(D-ITG-48).

**값 목록**

| 컬럼 | 값 | 기능명세서의 이름 |
|---|---|---|
| `target` | `ACCOUNT` | 중앙 계정 |
| `target` | `BILLING` | 중앙 청구 |
| `target` | `RENTAL` | 지역 Rental이 철거되기 전에 결과 확인 |
| `target` | `MILEAGE` | 중앙 마일리지 |
| `purpose` | `ACCOUNT` | 계정 |
| `purpose` | `PASS` | 이용권 |
| `purpose` | `RENTAL` | 과거 대여 |
| `purpose` | `WALLET` | 최초 잔액 |
| `purpose` | `CORRECTION` | 잔액 정정 |
| `status` | `UNKNOWN` | 저장 여부 미확정 |
| `status` | `STORED` | 저장 확인 |
| `status` | `REJECTED` | 최종 거절 |
| `status` | `HELD` | 보류 |
| `status` | `PROCESSING` | 처리 중 |
| `status` | `ABSENT` | 기록 없음. 조회 시점의 결과로만 기록. 미이관 확정 금지 |
| `billing_hold_reason` | `INVALID_TERMS`·`OWNED_BY_OTHER`·`UNSUPPORTED_CONDITION` | Billing 조건 보류. 탈퇴 처리 중은 이 열을 비우고 withdrawal_ref만 사용 |
| `rejection_reason` | `WITHDRAWAL_CONFIRMED` | Billing 최종 거절 |
| `rejection_reason` | `WITHDRAWN` | Rental 또는 Mileage 탈퇴 확정 거절 |
| `rejection_reason` | `ORIGIN_CONFLICT` | Mileage 최초 이관의 원본 충돌 |
| `rejection_reason` | `STALE_VERSION`·`VERSION_CONFLICT` | Mileage 정정의 과거 판·동일 판 충돌 |
| `status` | `HANDOFF` | 미확정 인계 |

### 3.25 recovery_task

`TENANT`의 `target_ref`는 적용 번호, `step_code`는 3.1.1의 작업 종류다. `uq_recovery_target`으로 중복 생성을 막고 실행기는 선점 번호와 기한을 확인하고 `next_attempt_at`이 된 작업만 재시도한다. 최초 실패 후 1초·5초·30초, 이후 5분 간격으로 총 10회 재시도한다. 조건 대기는 5분 뒤 재확인하며 실패 횟수에 더하지 않는다.

Tenant 원본의 연결 실패·시간 초과 등 연속 무응답은 `timeout_count`로 센다. HTTP 응답을 받으면 초기화한다. 503 등 5xx 응답은 재시도하되 연속 무응답 경보에는 포함하지 않는다(F-ITG-15 5단계). 최초 요청과 추가 10회가 모두 무응답이면 `ITG_RETRY_EXHAUSTED`를 기록한다. 같은 트랜잭션에서 작업 번호(`task_id`)·단계·오류 분류(`ITG_STATE_UNAVAILABLE`)별로 `alert_request`와 EV-COM-01을 한 번만 저장한다. ROOT 경보는 최초 요청 후 24시간까지 유효하다. 경보 후에도 지자체 상태는 5분 간격으로 재확인한다.

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
|---|---|---|---|---|---|
| `task_id` | varchar(40) | N | — | 복구 번호 | 02~12·14·15·16 |
| `target_kind` | varchar(24) | N | — | 중단된 업무 종류 | 02~12·14·15·16 |
| `target_ref` | varchar(40) | N | — | 대상의 내부 번호 또는 접수 전 자료 통지 번호 | 02~12·14·15·16 |
| `step_code` | varchar(40) | N | — | 중단 단계 | 02~12·14·15·16 |
| `status` | varchar(24) | N | — | 스케줄 상태 | 02~12·14·15·16 |
| `attempts` | integer | N | `0` | 실행 횟수 | 03·04·06~11·14·15·16 |
| `timeout_count` | integer | N | `0` | 연속 무응답 수 | 04·09·10·11·15·16 |
| `next_attempt_at` | timestamptz | Y | — | 복구 시각. 근거 대기이면 비움 | 02~12·14·15·16 |
| `checkpoint` | text | Y | — | 마지막 성공 위치나 재개 시점. 원본·금액 제외 | 03·04·07~11·14·15·16 |
| `reason_code` | varchar(40) | Y | — | 실패·보류 사유 | 03~11·14·15·16 |
| `lease_until` | timestamptz | Y | — | 담당 Pod가 중단되었을 때 재선점 가능 시각 | 09·10·15·16 |
| `claim_no` | bigint | N | `0` | 이전 작업자의 늦은 결과를 막는 선점 차수 | 09·10·15·16 |

- **PK**: `task_id`
- **유일 제약**: `uq_recovery_target (target_kind, target_ref, step_code)`. 접수 단계와 실제 저장 단계가 다른 작업은 분리하고 같은 단계의 실행은 합친다. 대상이 여러 종류이므로 논리 참조하며 제거 전에 같은 트랜잭션에서 예약을 해제한다(D-ITG-05·35).
- **색인**: `ix_recovery_due (next_attempt_at, task_id) WHERE status = 'WAITING', ix_recovery_lease (lease_until) WHERE status = 'RUNNING'`. 주기 점검 시 전수 조회와 중복 선점을 피한다(D-ITG-35).
- **검사 제약**: 횟수는 음수 불가. WAITING일 때만 다음 실행 시각, RUNNING일 때만 선점 만료 시각을 둔다. 선점·재선점마다 차수를 1 올린다. PAUSED·CLOSED는 두 시각을 모두 비운다. DB 현재 시각 기준으로 실행 시각이 된 WAITING 또는 선점이 만료된 RUNNING만 `FOR UPDATE SKIP LOCKED`로 선점하고 커밋 뒤 호출한다. 작업별 호출 제한 시간보다 긴 선점 기간을 적용하고 장기 작업은 만료 전 같은 차수에서만 연장한다. 응답은 RUNNING이고 `claim_no`가 같고 `lease_until`이 DB 현재 시각보다 늦을 때만 반영한다. 중단 뒤 재선점해도 원래 업무 번호를 사용한다. 자산은 누락된 묶음·재개 외에는 조회, 회원은 조건을 다시 확인하고 같은 번호·내용으로 복구한다. 접수 전 거절에는 자동 재접수 예약을 만들지 않는다(D-ITG-14·35).

**보류 사유와 복구 분기**

기관과 회원의 허용값은 각각 3.12·3.15에 있다. 아래 값에는 `ITG_`를 붙인다. API 6.2의 사유별 처리 조건과 F-ITG-15를 함께 적용한다. 원본 응답 누락과 업무 거절을 구분한다.

| 대상 | `reason_code` 허용값 |
|---|---|
| `migration_item`·`transfer_request`의 HELD 공통 | TRANSFER_BLOCKED, TRANSFER_CONFLICT, TRANSFER_TIMEOUT, TERMS_UNSUPPORTED, RENTAL_COPY_PENDING, PASS_WITHDRAWAL_PENDING, TRANSFER_RESULT_INVALID, COUNT_MISMATCH, RESULT_MISMATCH, COMPARISON_PENDING, HANDOVER_PENDING, REQUEST_UNRECOVERABLE, RECOVERY_STOPPED, RETRY_EXHAUSTED, WALLET_HELD |
| `migration_item`의 HELD 추가 | SCHEMA_INVALID, CLOSE_CHECK_FAILED, RENTAL_MAPPING_UNKNOWN, MEMBER_CONFLICT |
| `transfer_request`의 HELD 추가 | ACCOUNT_DEFERRED, PHONE_INVALID, NAME_MISMATCH, BIRTH_DATE_INVALID, BIRTH_DATE_MISMATCH, IDENTITY_INCOMPLETE, MEMBER_CONFLICT, ACCOUNT_REPLY_MISSING, PRECHECK_INCOMPLETE, MEMBER_CLOSE_REJECTED, FIRST_LOGIN_MISMATCH |
| `recovery_task`의 PAUSED | API 6.2의 작업 사유 중 신규 접수 거절(INTAKE_DENIED)·무시한 통지(CHANGE_IGNORED)를 제외한 코드. 원인이 남은 작업에만 사용. ITG_PASS_REQUIRED는 기존 작업을 멈출 때만 사용하며 고객센터 상태를 조회하는 새 작업은 만들지 않는다 |

| 조건 | 다음 처리 |
|---|---|
| 일시 누락·통신 장애·저장 응답 유실 | 기존 입력과 번호로 상태부터 확인한다. 재실행이 허용되면 WAITING에 다음 시각을 기록한다. RETRY_EXHAUSTED는 ROOT 경보 후 자산은 조회, 회원은 허용 범위에서 장기 재시도한다. |
| ACCOUNT_DEFERRED·RENTAL_COPY_PENDING | 회원 또는 매핑이 유효한 항목만 기동 시와 5분마다 재확인한다. |
| 종료 확정본 뒤 철회 | 신규 전송·재시도 예약을 취소하고 미전송 본문을 파기한 뒤 `ENDED`·`WITHDRAWN`으로 닫는다. 늦은 회신은 결과만 대조한다. |
| PASS_WITHDRAWAL_PENDING·상태에 따른 쓰기 중지 | 같은 탈퇴 번호의 취소 또는 허용 상태 회복을 기다린다. 신호가 오기 전에는 쓰기를 예약하지 않는다. |
| 원본·소유자·내용 불일치, 잘못된 필수값, 지원하지 않는 조건, WALLET_HELD | 자동 재전송을 멈춘다. 원본 정정·관리자 근거·잔액 변동 등 해당 사유에 맞는 근거를 확인한 뒤 가능한 작업만 재개한다. |
| 참여 종료·기관 승인 철회·탈퇴 확정·전송 가능 기한 만료(D-ITG-58) | 기존 쓰기를 종료한다. 미확정 전송은 허용된 조회·인계만 수행한다. |

**값 목록**

| 컬럼 | 값 | 기능명세서의 이름 |
|---|---|---|
| `target_kind` | `NOTICE` | 접수 전 통지 |
| `target_kind` | `SUBMISSION` | 제출 |
| `target_kind` | `STAGE` | 등록 단계 |
| `target_kind` | `MIGRATION` | 자료 묶음 |
| `target_kind` | `MEMBER` | 회원 |
| `target_kind` | `REQUEST` | 항목 요청 |
| `target_kind` | `TENANT` | 상태 후속처리 |
| `target_kind` | `POLICY` | 지역 전체 정책 초안 전달. `target_ref`는 원본 차수의 10진 문자열 |
| `status` | `WAITING` | 재시도 대기 |
| `status` | `RUNNING` | 실행 중 |
| `status` | `PAUSED` | 근거 대기 |
| `status` | `CLOSED` | 종료 |

### 3.26 exception_case

운영 종료 후 제출의 마지막 `ITG_ASSET_RESULT_CONFLICT`가 `RESOLVED`로 바뀌면 `trg_asset_recheck`가 같은 트랜잭션에서 제출의 다음 조회를 예약한다. `CLOSED`는 예약하지 않는다(F-ITG-14).

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
|---|---|---|---|---|---|
| `exception_id` | varchar(40) | N | — | 예외 번호 | 01·02·03·04·06~15 |
| `target_kind` | varchar(24) | N | — | 업무 대상 | 01·02·03·04·06~15 |
| `target_ref` | varchar(40) | N | — | 업무 번호 또는 최초 통지 번호 | 01·02·03·04·06~15 |
| `stage_code` | varchar(40) | N | — | 실패 단계 | 01·02·03·04·06~15 |
| `occurrence_key` | varchar(64) | N | — | 판·파일 번호·행·열·오류 원인을 구분한 확인값 | 01·03·04·06~11·13·14·15 |
| `error_class` | varchar(40) | N | — | 오류 분류 | 01·02·03·04·06~15 |
| `file_kind` | varchar(24) | Y | — | 원본 파일 종류. 파일 무관 예외이면 생략 | 01·02·03·04·06~15 |
| `file_id` | varchar(40) | Y | — | 특정 회원 이관 파일을 식별한 경우 완료 목록의 파일 번호. 자산·파일 특정 불가 시 NULL | 07~12·15 |
| `action_status` | varchar(24) | N | — | 이 예외의 현재 조치 상태 | 02·12·15 |
| `required_evidence` | varchar(24) | Y | — | 현재 새로 받을 수 있는 근거의 종류 | 02·12·15 |
| `bundle_ref` | text | Y | — | 접수 전 거절의 업무 구분·기관·자료 묶음·버전 참조. 재통지 때 게시 기록과 대조(안) | 01·02·06·07·12·13·15 |
| `input_hash` | varchar(64) | Y | — | 접수 전 자료 내용 확인값 | 01·06·07·13·15 |
| `last_notice_at` | timestamptz | Y | — | 완료 목록의 마지막 통지 시각 | 01·06·07·15 |
| `notice_reason` | varchar(24) | Y | — | ITG_INTAKE_DENIED 내부 사유. DENIED·STALE·WRONG_REGION 및 재확인 대상 UNAVAILABLE·INCOMPLETE·CONTRADICTION. 정정본도 is_correction=false | 01·15 |
| `notice_expires_at` | timestamptz | Y | — | 자산 완료 목록 유효 기한. 접수 전 거절은 NOTICE / ASSET_PERMISSION으로 기록 | 01·15 |
| `registration_allowed_at` | timestamptz | Y | — | 거절 후 등록 허용을 확인한 시각. 접수 성공 시에만 예외를 해결 처리 | 01·15 |
| `line_no` | integer | Y | — | 회원·자산의 파일별 논리 레코드 번호. 헤더 포함 1부터, 파일 전체 오류는 NULL | 02·03·04·08~15 |
| `field_name` | text | Y | — | 잘못된 항목이나 열 이름. 헤더가 손상되면 열 번호 문자열 | 02·03·08~13·15 |
| `is_correction` | boolean | N | — | 원본을 고쳐야 하는 예외인지 여부 | 02·12·15 |
| `opened_at` | timestamptz | N | — | 최초 확인 시각 | 01·02·03·04·06~15 |
| `resolved_at` | timestamptz | Y | — | 근거 검증과 조치가 끝난 시각 | 02·12·15 |

- **PK**: `exception_id`
- **유일 제약**: `uq_exception_open (target_kind, target_ref, stage_code, occurrence_key) WHERE resolved_at IS NULL`. 같은 진행 중 예외에 새 번호를 발급하지 않는다. 형식 오류로 접수 번호가 없어도 묶음의 통지 근거를 보존한다(D-ITG-14·23·40). 회원 파일 오류의 비교값에는 파일 번호를 포함해 다른 파일의 동일 행 오류가 합쳐지지 않게 한다.
- **원본 위치**: `(file_id, file_kind) → migration_file(file_id, kind)`. 파일 단위 회원 이관 예외는 이관 판과 관할을 확인한 뒤 두 값을 함께 저장한다. 해당 파일의 `config_id`가 가리키는 승인 설정에서 `source_system_id`를 읽어 두 번호를 함께 표시한다. 파일을 특정하지 못하면 파일 번호와 원천 코드 모두 NULL로 표시한다. 오류 행 번호는 양수이며 파일 종류를 함께 기록한다. 원본 파일마다 첫 논리 레코드는 1번이다. 헤더가 있으면 포함하고 인용된 줄바꿈은 같은 레코드로 센다. 분할·재처리 시 다시 매기지 않는다. 회원 이관 파일의 오류 행에는 파일 번호도 필수다. 원문과 저장 위치를 복사하지 않는다.
- **색인**: ix_exception_work (target_kind, opened_at DESC) WHERE resolved_at IS NULL. 관할 MASTER의 미처리 예외 목록에 쓴다(D-ITG-23).
- **값 목록**: `file_kind`는 회원 MEMBER·ACCOUNT·PASS·RENTAL·WALLET·PAYMENT·DROPPED(빠진 회원 사유 목록) 또는 자산 STATION·BIKE·BEACON·MAPPING·PUBLIC이다. `action_status`는 NEEDED(근거 필요) → RECEIVED(접수) → CHECKING(확인 중) → RESOLVED(해결)·CLOSED(종료)다. 새 근거가 필요하면 NEEDED로 돌아간다. 자동 확인은 CHECKING에서 시작할 수 있다. NEEDED일 때만 `required_evidence`를 두며 3.27의 세 종류 중 하나를 쓴다. 해결·종료 시에만 `resolved_at`을 기록한다. BALANCE_CHANGE는 `ITG_WALLET_HELD`에만 쓴다(D-ITG-41).
- **검사 제약**: 대상이 여러 유형이라 실제 업무와 함께 논리 참조를 검사한다. 접수 전 자료의 묶음·버전·내용 확인값·최종 통지 시각은 NOTICE에서 필요하다. 화면에는 개인 식별값과 원본을 싣지 않는다. 비회원 자료의 검증 오류도 한 행에 여러 건 기록할 수 있다.

**값 목록**

| 컬럼 | 값 | 기능명세서의 이름 |
|---|---|---|
| `target_kind` | `NOTICE` | 접수 전 통지 |
| `target_kind` | `SUBMISSION` | 제출 |
| `target_kind` | `ROW` | 자산 행 |
| `target_kind` | `CONVERSION` | 공개 변환 |
| `target_kind` | `MIGRATION` | 기관 자료 |
| `target_kind` | `MEMBER` | 회원 |
| `target_kind` | `ITEM` | 항목 |
| `target_kind` | `REQUEST` | 전송 |

### 3.27 recovery_history

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
|---|---|---|---|---|---|
| `history_id` | varchar(40) | N | — | 처리 기록 번호 | 02·04·12·14·15 |
| `task_id` | varchar(40) | Y | — | 자동 복구 작업 | 04·14·15 |
| `exception_id` | varchar(40) | Y | — | 예외에 대한 조치 | 02·12·15 |
| `action_ref` | varchar(40) | N | — | 동일 조치의 재실행을 구분하는 번호 | 02·04·12·14·15 |
| `actor_id` | varchar(40) | Y | — | 소속 MASTER 또는 종료 후 결과 모순을 해결한 ROOT 번호. 자동 실행이면 없음 | 02·12 |
| `occurred_at` | timestamptz | N | — | 처리 시각 | 02·04·12·14·15 |
| `result_code` | varchar(40) | N | — | 실행 결과 분류 | 02·04·12·14·15 |
| `reason_code` | varchar(40) | Y | — | 관리자가 선택한 처리 사유. 자동 처리 시 없음 | 02·12 |
| `evidence_type` | varchar(24) | Y | — | 근거 종류. 관리자 접수 시 필수 | 02·12·15 |
| `evidence_ref` | text | Y | — | 정정 근거 또는 확인한 파일 판의 참조 | 02·12·15 |
| `resume_point` | text | Y | — | 해당 시도의 마지막 성공 위치 | 04·14·15 |

- **PK**: `history_id`
- **FK**: `task_id → recovery_task.task_id`, `exception_id → exception_case.exception_id`
- **유일 제약**: `uq_history_action (action_ref)`. 서버에서 발급하며 HTTP 키와 구분한다. 같은 자동 실행 차수 또는 관리자 요청의 결과는 한 건이다. 별개의 재시도는 새 이력이다(D-ITG-05·23). 지자체 후속 작업에서 실행 조건만 재확인한 대기(WAIT_CONDITION)는 재시도가 아니므로 이력을 추가하지 않는다.
- **유일 제약**: `uq_history_evidence (exception_id, evidence_type, evidence_ref) WHERE actor_id IS NOT NULL`. API-ITG-06의 호출 키가 달라지거나 만료돼도 같은 예외의 같은 근거에는 최초 이력과 접수 시각을 반환한다. 예외 행을 잠그고 최초 접수 이력·현재 조치 상태·확인 예약을 함께 저장한다. 후속 결과는 별도 이력이다(D-ITG-41).
- **검사 제약**: task_id와 exception_id 중 최소 하나는 필수다. MASTER 조치는 예외와 근거가 필요하다. 증빙 원문 대신 승인된 참조만 저장한다.
- **값 목록**: 관리자 사유와 근거는 SOURCE_CORRECTED·SOURCE_VERSION(정정판), CONFLICT_RESOLVED·SERVICE_RECORD(조치 기록), FUNDS_RELEASED·BALANCE_CHANGE(차감 여건 변경)로 짝을 고정한다. 승인 참조는 1~40자다. 예외 이력의 `result_code`는 RECEIVED(관리자 접수), CHECKING(확인 중), HELD(재보류), RESOLVED(해결), ENDED(종료)다. 자동 실행에는 관리자 사유가 없다(D-ITG-41).
- **색인**: `ix_history_exception (exception_id, occurred_at), ix_history_task (task_id, occurred_at)`. 예외별 조치 과정을 복구 시도와 구분해 추적한다(D-ITG-23·35).

### 3.28 alert_request

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
|---|---|---|---|---|---|
| `cause_id` | varchar(40) | N | — | 고정 원인 번호 | 04·14·15 |
| `exception_id` | varchar(40) | Y | — | 원본 정정 대상 | 15 |
| `kind` | varchar(24) | N | — | 발송 사유 | 04·14·15 |
| `work_ref` | varchar(40) | N | — | 작업 또는 예외 번호 | 04·14·15 |
| `step_code` | varchar(40) | N | — | 업무 단계 | 04·14·15 |
| `error_class` | varchar(40) | N | — | 발송 문구용 오류 분류 | 04·14·15 |
| `occurred_at` | timestamptz | N | — | 업무 발생 시각 | 04·14·15 |
| `requested_at` | timestamptz | N | — | 최초 요청 시각 | 04·14·15 |
| `valid_until` | timestamptz | N | — | 업무 알림 발송 기한 | 04·14·15 |
| `published_at` | timestamptz | Y | — | 최초 발행 확인. 알림함 열람 시각과 무관 | 04·14·15 |

- **PK**: `cause_id`
- **FK**: `exception_id → exception_case.exception_id`
- **유일 제약**: `uq_alert_fix (exception_id) WHERE kind = 'CORRECTION', uq_alert_unknown (work_ref, step_code) WHERE kind = 'UNRESOLVED', uq_alert_failure (kind, work_ref, step_code, error_class) WHERE kind IN ('STALLED','EXHAUSTED')`. 철거 후 불명 건은 행 수나 오류 종류로 나누지 않는다(D-ITG-36·40).
- **검사 제약**: CORRECTION일 때만 예외 번호가 필요하며 작업 참조도 예외 번호와 일치해야 한다. 최초 요청 시각 + 24시간을 업무 기록과 payload에 고정한다. ROOT 경보의 긴급도는 URGENT다. Notification이 이 시각부터 발송을 중단한다. 공통 아웃박스에 별도 기한 열은 없다. 업무 기록과 outbox_event를 한 트랜잭션으로 생성한다. ROOT 전용 경보와 MASTER의 웹 알림함을 분리한다(D-ITG-36·40).

**값 목록**

| 컬럼 | 값 | 기능명세서의 이름 |
|---|---|---|
| `kind` | `STALLED` | 1시간 진행 정체 |
| `kind` | `EXHAUSTED` | 복구 한도 초과 |
| `kind` | `UNRESOLVED` | 철거 후 등록 결과 미확정 |
| `kind` | `CORRECTION` | 원본 정정 |

### 3.29 guidance_list

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
| --- | --- | --- | --- | --- | --- |
| `legacy_org_id` | varchar(40) | N | — | 원래 운영기관 코드 | 11 |
| `migration_ref` | varchar(40) | N | — | 최초 계정 요청이 속한 원래 이관 번호 | 11 |
| `end_applied_no` | bigint | N | — | 실제 종료 적용 번호 | 05·11 |
| `list_version` | bigint | N | — | 범위별 최신 명단 버전 | 11 |
| `total_count` | bigint | N | — | 중복을 제거한 대상 번호 수. 0건도 명시 | 11 |
| `request_key` | varchar(80) | N | — | 같은 버전·내용으로 API-ACC-78을 재시도할 멱등 키 | 11 |
| `verified_at` | timestamptz | Y | — | 지역에서 최신 명단 전체를 검증한 시각. 대기·충돌 시 null | 11 |
| `expires_at` | timestamptz | N | — | 기관이 허용한 명단 보관 상한. 재시도로 연장하지 않음 | 11 |

- **PK** · `(legacy_org_id, migration_ref)`. 원래 지역은 스키마로 분리하고 재참여는 새 지역이므로 범위당 현재 버전 한 건만 둔다. `uq_guidance_version`은 기관·이관·버전의 복합 FK용이며 `uq_guidance_key`는 동일 키의 중복 사용을 막는다. 원본 파기와 인수·안내의 기한이 달라 원본과는 논리 참조만 둔다.
- **검사·색인** · 기관 코드와 번호·키의 빈 값 금지, 종료 적용 번호·버전은 1~9007199254740991, 건수는 0 이상이다. 검증 시각은 생성 시각 이상·승인 기한 미만이다. `ix_guidance_expiry (expires_at)`로 파기 대상을 찾는다.
- **[API-ITG-10](Integration_API명세서.md#api-itg-10)** · 실제 종료 상태와 `tenant_state.applied_no`를 확인한다. 사전 검사 시도 이력과 완료 근거, 계정 요청, 인계 및 명단 기록을 한 시점에서 대조한다. 최신 판이나 인수된 건으로만 범위를 정하지 않는다. 미확정 범위는 보류한다. 원본 정리 후에도 승인된 최소 범위 근거로 전체임을 입증할 수 있어야 한다.
- 범위별 `closure_review`의 `target=ACCOUNT`인 인계 대상(`UNKNOWN` 포함)을 `request_ref`별로 읽는다. 지역은 `handoff_ref`·`accepted_at`·`lookup_verified_at`을 반환한다. 인수 당시 `stored_result`는 [Account](../account/Account_ERD.md#316-migration_request)에만 둔다. 대상이 0건이어도 안내 명단을 조회한다. 명단이 없으면 `guidance=null`이다. 명단을 파기했거나 기한이 끝났으면 검증을 통과시키지 않는다. 검증 시각과 현재 대조 근거가 모두 유효할 때만 지역 검증 완료다.

### 3.30 guidance_member

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
| --- | --- | --- | --- | --- | --- |
| `legacy_org_id` | varchar(40) | N | — | 명단의 기존 기관 | 11 |
| `migration_ref` | varchar(40) | N | — | 명단의 원래 이관 번호 | 11 |
| `list_version` | bigint | N | — | 부모 명단과 같은 버전 | 11 |
| `account_request_id` | varchar(40) | N | — | 연결된 계정 요청 번호. 공백 금지 | 11 |

- **PK** · `(legacy_org_id, migration_ref, account_request_id)`. **FK** · 기관·이관·버전 → `guidance_list`의 같은 세 값. 자식이 있으면 부모 삭제와 버전 교체를 막는다. 인계할 계정이 없어도 안내 대상은 있을 수 있으므로 `closure_review`를 부모로 두지 않는다.
- **대상** · 계정 등록에 성공한 원래 요청을 기준으로 `migration_member`·`transfer_request`·`migration_item`·`wallet_correction`의 미전송·보류·미결 정정을 합친다. 사전 제외까지 대조한 완료 건, 미연결·탈퇴 확정·이전 거부와 철회 건은 뺀다. 항목 여러 건은 한 번호로 묶는다. 미완료 항목의 정정판이 달라도 계정을 등록한 판에 귀속한다. 0건이면 부모만 남긴다.
- **인수 때 처음 확인한 결과** · API-ACC-62 응답을 받지 못했다면 인수 증빙을 `HANDOFF`로 기록하고 같은 트랜잭션에서 해당 범위의 명단 검증을 초기화한다. API-ACC-63의 `CREATED` 또는 `LINKED`이고 이관 자격과 미완료 항목이 확인되면 원래 요청 번호로 안내 대상을 정한다. 거절·철회·탈퇴 확정 건은 제외한다. 증빙이 불충분하면 명단 검증을 보류하며 0건으로 처리하지 않는다.
- **명단 포함 조건** · 원천 참조·회원 자격·미완료 항목을 모두 확인한 경우에만 원래 계정 요청 번호를 명단에 반영한다. 증빙이 없거나 충돌하면 `guidance_list.verified_at`을 비워 둔다. 계정 인수 완료를 취소하거나 회원번호를 추정하지 않고 권리 승계도 재개하지 않는다.
- **전송·검증** · 범위별 잠금 아래 최신 버전·전체 건수·키와 대상 번호를 한 트랜잭션으로 저장한 후 외부 호출한다. 같은 버전은 같은 정렬·본문·키로 재현한다. 회신은 다시 잠근 뒤 현재 범위·버전·키가 같고 건수·고유 수·요청 번호 집합이 일치하며 상대 검증도 완료됐을 때만 `verified_at`을 기록한다. SQL의 행별 제약만으로 전체 응답 일치를 판단할 수 없다.
- **변경** · 늦은 연결·정정·탈퇴·이전 거부와 철회가 대상에 영향을 주면 즉시 검증을 무효화한다. 같은 버전 충돌 또는 대상 변경 시 한 트랜잭션에서 기존 대상 삭제 → 부모의 버전 증가·키 교체·건수 변경·검증 시각 초기화 → 새 대상 전체 기록 순으로 처리한다. 과거 회신은 덮어쓰지 못한다. 승인 만료·철회 시 대상 번호 전송을 멈춘다. 파기한 명단을 0건으로 간주하지 않는다.

### 3.31 policy_delivery

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
|---|---|---|---|---|---|
| `source_revision` | bigint | N | — | 해당 지역의 전체 정책 원본 차수. 기관별 버전과 별도 | 08·15·16 |
| `ready_applied_no` | bigint | N | — | 전송을 허용한 준비 적용 번호 | 08·15·16 |
| `scope_ref` | text | N | — | 해당 차수의 승인 판 참조. 기관·시스템 전체 범위 대조에 사용 | 08·15·16 |
| `manifest_ref` | varchar(40) | N | — | 정정 통지·승인 판 변경 시 먼저 발급하는 완료 목록 참조 번호 | 06·15·16 |
| `conflict_revision` | bigint | Y | — | 같은 참조로 다른 내용이 도착한 기존 차수 | 06·08·15·16 |
| `manifest_hash` | varchar(64) | Y | — | 기관·시스템별 파일 참조와 설정 판을 포함한 완료 목록 확인값 | 15·16 |
| `source_count` | integer | Y | — | 목록과 승인 범위를 대조한 기관·시스템 조합 수 | 15·16 |
| `request_key` | varchar(40) | Y | — | 초안 전송 시 고정하는 Idempotency-Key | 15·16 |
| `request_ref` | text | Y | — | 개인 자료를 제거한 고정 본문 버전 참조. 파일 접근 정보 제외 | 15·16 |
| `request_hash` | varchar(64) | Y | — | 재시도 전에 검증하는 요청 본문 확인값 | 15·16 |
| `status` | varchar(24) | N | `'COLLECTING'` | 현재 차수의 전달 상태. 관리자 확정 여부와 별도 | 08·15·16 |
| `received_at` | timestamptz | Y | — | 같은 원본 차수와 PENDING 응답을 확인한 시각 | 08·15·16 |

- **PK** · `source_revision`은 1~9,007,199,254,740,991 범위이며 지역 안에서 증가한다. 준비 적용 번호도 같은 숫자 범위로 제한한다. 두 Pod는 `tenant_state` 한 행을 잠그고 정정 통지나 승인 판 변경을 확인한 즉시 다음 차수와 완료 목록 참조 번호를 발급해 `COLLECTING`으로 저장한다. 목록 도착 후 같은 참조인지 대조한 뒤 확인값을 채운다. 이전 성공 차수로 되돌아가지 않는다(D-ITG-46).
- **유일 제약** · `uq_policy_source (ready_applied_no, manifest_ref)`로 동일 자료의 중복 수집을 막고 `uq_policy_request (request_key)`로 동일 요청 키의 재사용을 막는다. `guard_policy_source`가 최초 참조·확인값과 고정된 요청을 보호한다. 정정은 새 완료 목록·차수·키로 전체를 다시 보낸다(D-ITG-46).
- **충돌과 FK** · `conflict_revision → policy_delivery.source_revision`. 같은 참조의 확인값이 달라지면 기존 증빙을 유지하고 더 큰 차수·새 참조를 발급해 `BLOCKED`로 기록한다. 같은 준비 적용 번호의 기존 차수와 다른 확인값을 남기고 이 행은 전송하지 않는다. `uq_policy_conflict (conflict_revision, manifest_hash)`는 같은 충돌 통지에 차수를 반복 발급하지 않게 한다(D-ITG-46).
- **원본 확인** · 승인 범위와 `data_kind=POLICY`의 설정 판을 완료 목록에서 복원한다. 기관·시스템 조합이 중복 없이 정확히 같아야 한다. 자료가 없는 원천은 미제공 근거가 있는 경우만 포함한다. 건수만으로는 통과시키지 않는다. 출처·변환 근거·허용 항목과 개인정보를 제거한 참고 문구만 재현한다. 동의 근거·회원·결제 자료는 어떤 경우에도 정책 본문에 싣지 않는다.
- **검사 제약** · 전달을 준비한 뒤에는 완료 목록 확인값·양수인 원천 수·요청 키·본문 참조·본문 확인값이 모두 필요하다. 두 확인값은 64자리 16진수다. 전송은 커밋 후에 시작한다. 응답이 없을 때 `recovery_task`가 같은 키와 본문으로 재시도한다. `received_at`은 [API-POL-20](../policy/Policy_API명세서.md#api-pol-20)이 같은 차수의 접수 결과를 반환한 경우에만 저장한다.
- **점검 근거** · F-ITG-08은 PK 역순의 첫 행을 읽는다. 전환 지역은 현재 준비 적용 번호와 승인 판이 일치하고 접수 확인이 끝나야 정책 전달 조건을 만족한다. 준비 완료가 되지 않은 새 차수도 조회에서 빼지 않는다. 늦은 이전 차수 응답은 이 조건을 바꾸지 못한다. [관리자 확정 확인](../policy/Policy_API명세서.md#api-pol-17)은 Tenant가 별도로 수행한다(D-TNT-53).

**값 목록**

| 컬럼 | 값 | 기능명세서의 이름 |
|---|---|---|
| `status` | `COLLECTING` | 수집 중 |
| `status` | `READY` | 전송 준비 |
| `status` | `RETRY` | 재시도 대기 |
| `status` | `RECEIVED` | 초안 접수 확인 |
| `status` | `BLOCKED` | 전달 보류 |

### 3.32 pending_list

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
|---|---|---|---|---|---|
| `end_applied_no` | bigint | N | — | 실제 운영 종료 적용 번호. 예정 변경 번호와 구분 | 05·11 |
| `legacy_org_id` | varchar(40) | N | — | 원래 기관 번호 | 11 |
| `migration_ref` | varchar(40) | N | — | 원래 이관 번호 | 11 |
| `operation` | varchar(24) | N | — | Tenant가 다시 조회할 업무 | 11 |
| `list_version` | bigint | N | `1` | 해당 업무의 목록 버전. API의 `listVersion`은 정수 | 11 |
| `total_count` | bigint | N | — | 요청 번호 수. API의 `totalCount`는 10진 문자열 | 11 |
| `request_ids` | jsonb | N | — | 확정한 번호 집합의 정렬된 문자열 배열. API의 `requestIds` | 11 |

- **PK** · `(end_applied_no, legacy_org_id, migration_ref, operation)`. 원래 지역은 스키마로 구분한다. 실제 종료 적용 번호·버전은 1~9,007,199,254,740,991의 정수다. 계정 인수나 안내 대상 수와 무관하므로 `guidance_list`를 부모로 두지 않는다(D-ITG-48).
- **선정** · F-ITG-11이 확인한 전체 기관·이관 범위를 기준으로, 종료 전에 전송한 계정·결제 외 요청 중 `closure_review`의 미마감 `UNKNOWN`·`HELD`·`PROCESSING`·`ABSENT`의 `request_ref`를 모은다. 결제(`PAYMENT_HISTORY`)는 `closure_review`를 사용하지 않는다. 해당 범위의 `transfer_request`에서 종료 전에 전송한 `PAYMENT` 중 미확정 상태(`UNKNOWN`·`RETRY`·`PROCESSING`·`HELD`)의 `request_id`를 선정한다. `payment_check`로 조회 일정을 관리하며 최초 요청 번호 대조가 남은 동일 지역의 `LINKED` 건은 `first_request_ref`를 선정한다. 원천이 같아도 대조 대상은 실제 요청 번호다. 계정 인수 및 미확정 건이 모두 0건이어도 확인된 각 범위에 다섯 행을 기록한다. 범위 미확인이나 자료 유실을 빈 목록으로 바꾸지 않는다.
- **동시 변경** · 실제 종료 적용 번호를 확인한 뒤 해당 지역의 `tenant_state`를 잠그고 기관·이관별로 다섯 업무를 한 트랜잭션에 대조한다. `trg_pending_scope`는 커밋할 때 범위당 다섯 행이 모두 있거나 파기 후 모두 없는지 검사한다. 한 업무가 빠지거나 같은 범위가 누락되면 검증을 중단한다. 검증 중에는 삭제 후 재생성하지 않는다.
- **버전과 건수** · `guard_pending_list`는 중복·공백 없는 1~40자 문자열만 받아 바이트순으로 정렬한다. 정렬된 값만 저장하고 배열 길이와 건수가 같아야 한다. 업무별 최초 버전은 빈 목록도 1이다. 순서만 다르면 그대로 유지하고 번호 집합이 바뀌면 건수가 같더라도 해당 업무 버전만 1 올린다. 재시도와 조회는 버전을 올리지 않는다. 상세 응답·회원 정보·금액은 저장하지 않는다. 이용권 승계 번호는 Billing이 받는 UUIDv7 형식인지 원 요청을 만들 때와 목록을 확정하기 전에 확인한다.
- **검증** · [API-ITG-10](Integration_API명세서.md#api-itg-10)의 `data.pendingLists[]`는 계정 관련 `data.scopes[]`와 별도로 다섯 업무의 최신 목록을 전량 제공하는 안이다. 각 항목에 `legacyOrgId`·`migrationRef`·`operation`·`listVersion`·`totalCount`·`requestIds`를 담는다. 업무별 0건은 `"0"`과 `[]`로 제공한다. 기관·이관 범위 자체가 없다고 검증한 때만 `pendingLists=[]`다. GET 요청은 목록·버전을 갱신하지 않는다. 원래 범위와 다섯 목록의 최신성을 검증하고 변경 전 버전의 증빙으로 철거하지 않는다. [Tenant가 직접 재조회](../tenant/Tenant_API명세서.md#tnt-migration-readback)한 결과와 조회 시각은 Tenant가 보관한다.

**값 목록**

| 컬럼 | 값 | 기능명세서의 이름 |
|---|---|---|
| `operation` | `BILLING_SUCCESSION` | 이용권 승계 · BILLING/PASS → API-BIL-25 |
| `operation` | `RENTAL_HISTORY` | 과거 대여 · RENTAL/RENTAL → API-RNT-45 |
| `operation` | `MILEAGE_MIGRATION` | 마일리지 최초 이관 · MILEAGE/WALLET → API-MIL-14 MIGRATION |
| `operation` | `PAYMENT_HISTORY` | 기존 결제 반영 요청 번호 → API-PAY-16 |
| `operation` | `MILEAGE_ADJUSTMENT` | 마일리지 정정 · MILEAGE/CORRECTION → API-MIL-14 ADJUSTMENT |

## 4. 다른 서비스의 사본

| 테이블 | 원본 서비스 | 받는 이벤트 | 버전 컬럼 | 대조 기능 |
|---|---|---|---|---|
| `tenant_state`의 운영 상태·예약·서비스 개시 시각 | Tenant | EV-TNT-02 | `change_no`, `applied_no` | F-ITG-05·15에서 F-TNT-14로 누락·모순 복구 및 하루 한 번 대조. 같은 대조에서 보관 기한이 지난 미로그인 회원 자료를 파기 |
| `member_origin`의 첫 로그인 대기·완료 확인 | Account | EV-ACC-12(안) | 별도 버전 없음. 회원번호와 계정 요청 번호로 대조하고 대기인 행만 바꿈. `previousUserId`가 오면 그 번호로 저장된 대기 행의 회원번호도 함께 바꿈(D-ITG-54) | F-ITG-09 P1. 일반 누락은 본인 조회 때 API-ACC-94·62로 복구한다. 미연결 가입 대기는 P2의 기존 일일 점검에서도 확인한다. |
| `member_origin.account_hold_changed_at`과 회원 보류 | Account | EV-ACC-13(안) | 부분 불일치와 종전 보류의 통지·재전송·정정 후 해제만 원래 `changedAt`이 저장한 값보다 늦을 때 반영 | F-ITG-09·12·15. 놓친 통지는 같은 계정 요청의 API-ACC-62 재확인 응답으로 복구(D-ITG-57) |
| `migration_member`의 가입 대기 뒤 불일치 보류 | Account | EV-ACC-14(안) | 별도 버전 없음. 지역·계정 요청 번호로 최초 가입 대기와 같은 원천인지 확인하고 열린 미연결 건만 보류 | F-ITG-09 P2·F-ITG-12·F-ITG-15. 등록 응답 전 도착·누락 시 기존 요청 번호·본문과 새 묶음 키로 API-ACC-62를 재확인한다. 원천 확인 장애 자체에는 통지 없이 미연결 가입 대기를 분할 대조한다(D-ITG-64). |
| `withdrawal_notice` | Account | EV-ACC-03·04 | 별도 버전 없음. `withdrawal_id`와 `kind`로 대조 | F-ITG-09·10·15의 계정 결과·이용권 거절 대조. 탈퇴 확정 우선 |

Station·Bike의 발급 번호와 최초 저장 결과는 이관 건에 대한 증빙으로만 사용한다. Billing의 현재 발급 상태, Rental의 현재 재고, Mileage의 현재 잔액은 동기화하지 않는다. 운영 종료 전후의 결과 재확인은 F-ITG-11·14를 따른다.

## 5. 공통 테이블

공통 멱등 키를 사용하는 경우 검증된 호출 주체를 `actor_type`과 `actor_id`로 구분하고, 대상 지자체와 경로 변수를 요청 해시에 포함한다. 업무 유일 제약과 재판정 기준은 해당 기능 정의를 따른다(공통 3장·7.2·10장).

| 공통 테이블 | 쓰는지 | 쓰임 |
|---|---|---|
| `outbox_event` | 씀 | EV-ITG-01 원본 정정 및 EV-COM-01 운영 경보 요청. 최초 원인 번호를 재사용한다(D-ITG-36·40). |
| `processed_event` | 쓰지 않음 | EV-TNT-02는 적용·변경 번호, EV-ACC-03·04는 회원·탈퇴 요청·종류의 유일 제약으로, EV-ACC-12는 첫 로그인 대기인 행만 바꾸는 조건부 갱신으로, EV-ACC-13은 변경 시각이 더 늦을 때만 바꾸는 조건부 갱신으로 처리한다. EV-ACC-14는 원천을 잠근 뒤 해당 지역·요청의 가입 대기 건만 보류로 바꾼다. 같은 `eventId`의 재전송과 다른 `eventId`의 같은 요청 모두 두 번째부터 변경 0건이다. 업무 갱신과 수신 근거를 함께 저장한다. |
| `idempotency_key` | 씀 | API-ITG-06 정정 근거 등록에서 호출자·키별 본문 충돌과 최초 응답을 확인한다. 기한 뒤에도 `uq_history_evidence`가 같은 근거의 이중 접수를 막는다(D-ITG-41). 자동 복구는 기존 업무 키를 쓴다. 전송 묶음의 HTTP 키와 회원별 업무 번호는 구분한다(D-ITG-20·23·27). |

공통 정의는 공통 API·DB 규격 10장을 따른다. 동일 대상 선점과 상태 변경만 지역 트랜잭션으로 묶고 외부 호출 중 DB 잠금을 유지하지 않는다. 두 Pod의 실행이 겹치면 유일 제약 충돌 시 기존 건을 읽어 내용과 진행 단계를 대조한다. 같은 원본의 충돌은 보류하며 강제로 덮어쓰지 않는다.

## 6. 보존과 삭제

| 테이블 | 보존 기간 | 지우는 방법 | 근거 |
|---|---|---|---|
| `tenant_state`, `source_config` | 해당 지역 운용과 철거 전 확인까지. 설정 이력은 운영 승인 기간 적용(부록) | 종료 직후 전송 차단. 기록 인계와 참조 정리 후 삭제 | D-ITG-19·21·30 |
| `asset_submission`, `asset_stage`, `asset_batch`, `asset_row`, `asset_resume`, `asset_resume_row` | 종료 후 결과 확인과 증빙 보존까지. 업무별 보존 기준 적용(부록) | 성공 이력을 남긴다. 미확정 결과는 별도 증빙을 먼저 확보하고 재개 연결·행·묶음·단계·제출 순으로 정리 | D-ITG-03·07·32 |
| `conversion`, `converted_field`, `asset_identity` | 변환 근거와 과거 대여의 시점 검증에 필요한 기간. 기관별 보관 상한 적용(부록) | 기존 기관에서 원래 자산 번호를 재사용하면 이전 대응 구간만 닫는다. 참조 중인 대응표·근거는 보존 후 정리 | D-ITG-18·25·31 |
| `migration`, `migration_file` | 준비본은 확정본 검증·대체 시점까지, 마감 명단과 최종 판의 최소 근거는 회원별 보관 기한(서비스 개시 뒤 1년 또는 3년) 이내. 3.15의 예외 적용 | 지역 파일 사본은 회원별 분리·검증 직후 제거한다. 보관 기한에 파일 기록을 지우기 전에 연관된 알림·조치 이력·예외부터 정리한다. 대체된 버전의 본문과 접근 수단을 없애고 판 연결에 필요한 최소 기록만 둔다 | R-ITG-04, D-ITG-24 |
| `temporary_record` | 회원별 대조 완료와 종료 요청 결과·이전 거부·철회·회원별 보관 기한(서비스 개시 뒤 1년 또는 3년) 만료·승인 철회·탈퇴 확정·참여 종료 중 먼저 오는 시점. 기한 도래 시 3.15에 따라 파기를 유예하거나 후속 처리에 필요한 최소 본문만 보존한다. 참여 종료 시에는 3.15의 D-ITG-55에 따라 해당 회원의 최신 명단 검증·Account 종료 대조와 파기 직전 잠금 후 재확인이 끝날 때까지 미전송 본문을 포함한 보관 자료의 파기를 유예한다 | 상세값을 물리 삭제한다. 용도별 대조가 끝난 금액·응답은 즉시 지운다. 대조가 남은 다른 회원 때문에 연장하지 않는다. 종료일이 정해진 이용권은 해당 종료일까지 보관한다 | R-ITG-04, B.3, D-ITG-51·55·58 |
| `payment_check` | 반영 요청과 함께 보존 | 전송 요청 삭제 시 함께 삭제한다. 결제 만료만으로 미확정 근거를 삭제하지 않는다 | D-ITG-58 |
| `member_origin`, `migration_member`, `item_origin`, `migration_item`, `transfer_request` | 대조 후 중복 방지·정정에 필요한 최소 근거만 보관 기한과 3.15의 예외 범위에서 보존. 종료 요청·보관 기한 만료로 닫은 건은 재반영을 막는 번호와 결과만 남김 | 개인별 상태와 참조를 제한한다. 종료 시 재전송을 차단하고 인계에 필요한 번호만 분리한 뒤 의존 행부터 삭제한다 | R-ITG-04·05, D-ITG-27·38 |
| `withdrawal_notice`, `pass_rejection`, `wallet_progress`, `wallet_correction` | 보관 기한과 3.15의 예외 범위에서 취소 대조·정정·재처리 차단에 필요한 동안 | 거절·정정 근거를 먼저 정리한다. 금액·신원 원문을 장기 기록에 복제하지 않는다. `pass_rejection`이 참조하지 않는 `CANCELED` 통지는 이관 대상이 아닌 회원의 것도 있어 회원별 보관 기한 대신 받은 시각(`created_at`)부터 30일(안) 뒤 매일 정기 작업으로 지운다(구현 전) | D-ITG-29·37·39·67 |
| `closure_review` | 인수·조회 확인까지. 인수 증빙은 승인된 보존 기간 적용(부록) | 승계 3종은 요청 번호만 제공하고 계정 인수와 구분해 검증한 후 승인 절차로 삭제한다. 개인별 권리는 임의 소멸시키지 않는다 | D-ITG-38 |
| `guidance_member`, `guidance_list` | 기관 승인 상한 이내. 상세 기한은 7장 협의 | 탈퇴 확정·이전 거부와 철회 시 해당 번호 즉시 제외. 철회·만료 시 대상 행부터 파기하고 명단을 정리한다. 검증 전 근거가 사라지면 철거를 보류한다. 인수 증빙은 별도 관리 | D-ITG-45, D-ACC-56 |
| `recovery_task`, `exception_case`, `recovery_history`, `alert_request` | 해당 업무의 보존 기준 이내. 운영 증빙 기간은 배포 전 점검(부록) | 예약 취소 후 이력·발송 원인·업무 순으로 정리한다. 24시간은 발송 기한이며 이력 보관 기한이 아니다 | D-ITG-35·36·40 |
| `policy_delivery` | 승인 기간 안에서 최신 접수 검증과 재시도에 필요한 동안 | 본문 사본과 접근 수단은 목적 달성 시 지우고, 전환 점검에 필요한 최소 전달 증빙은 승인 기간에 맞춰 충돌 기록부터 파기 | D-ITG-46 |
| `pending_list` | 지역 철거 전 재조회 증빙 검증까지 승인 기간 안에서 보존 | 다섯 업무를 범위별로 함께 파기한다. 검증 전 승인 만료 시 누락으로 보고 전환과 철거를 보류한다 | D-ITG-48 |
| `outbox_event`, `idempotency_key` | 공통 규격 10장의 보존 기간(안) | 만료된 전송 완료 기록과 응답을 공통 기준대로 삭제한다 | 공통 규격 10장 |

**철회·준비본 운영 기준** · 종료 확정본 뒤 철회는 직전 판을 참조하는 정정본과 빠진 회원 사유 목록의 `REVOKED`로 받는다(3.15·3.18). 이미 반영된 이용권·마일리지·대여 이력은 유지하고, 결과가 불명확한 전송은 기존 요청 번호·상태 등 최소 근거만 남겨 대조한다. 전체 삭제 요청은 모두타 탈퇴로 안내한다. 거부 마감 전에는 가상 자료로 열·형식만 검증하고 실제 회원 자료나 Account 전용 참조를 받지 않는다. 거부 마감 직후 거부자를 제외한 실제 준비본과 마감 명단을 받는다. 실제 자료 수령은 법적 전제 확인 후에만 진행하며 준비본은 계정·권리 등록 근거로 쓰지 않는다. 기존 기관의 마감 직후 수령 가능 일정은 확인 필요다.

## 7. 미정

| 질문 | 영향받는 테이블·계약 | 협의 대상 | 확정 시점 |
|---|---|---|---|
| 새 업무를 도입할 때 `requeueImplemented()`에 해당 단계와 지자체 상태 조건을 추가한다. F-ITG-15 정기 실행에서 Integration이 완전히 구현된 단계만 재개한다(준비 시 CHECK_ASSETS, 활성 시 FILL_MISSING, 종료 후 STOP_REGISTRATION과 CHECK_SENT_ASSETS). TENANT 작업 중 PAUSED이고 마지막 `recovery_history.result_code`가 UNSUPPORTED인 건만 대상으로 현재 적용 번호·실행 조건·미완료 여부를 재검증한 뒤 재예약한다. 충돌·전송 자격 소멸을 뜻하는 ITG_RECOVERY_STOPPED만으로 판단하지 않는다. | recovery_task, recovery_history, tenant_followup | Integration·운영 | 각 업무 도입 전 |
| 철회 정정본 제공 기한과 기존 기관 접수 종료 뒤 철회 접수 창구·본인 확인·전달 절차는? REVOKED 정정본·반영분 유지·미전송분 파기·처리 종료는 확정이다. | `migration_member` · D-ITG-47 | 기존 기관·Account·승계 서비스 | 회원 자료 수집 전 |
| 종료 확정본의 빠진 회원 사유 목록(`DROPPED`)을 어떤 형식으로 받을까? 등록 응답을 잃은 회원이 빠졌을 때 종료 요청의 `NOT_FOUND`는 어떻게 닫을까? | `migration_file`, `transfer_request` · API-ACC-93 | 기존 기관·Account | 회원 자료 수집 전 |
| Account 최신 EV-ACC-12·13·14 및 API-ACC-62·93·94의 통합 시험은? 필드·경로는 제공자 원본을 따른다. | `member_origin`·`migration_member` · EV-ACC-12·13·14, API-ACC-62 | Account·인프라 | 실자료 연동 전 |
| 운영 종료 미전송 종료(D-ITG-55) 및 30일(안) 후속 처리(D-ITG-58)의 서비스 간 통합 시험과 안내 증빙은? | `temporary_record`, `pending_list` · D-ITG-51 | Account·Tenant | 지역 철거 절차 확정 전 |
| 기한 뒤 30일(안)에 남은 권리의 최종 판정 주체·종료 사유, 원본과 대조 근거의 파기 기산점·최장 기한은? | `migration_member`, `temporary_record`, `transfer_request` · D-ITG-58 · 기능명세서 5.2 | 기존 기관·지자체·개인정보 담당·Billing·Rental·Mileage | 실제 회원 자료 수령 전 |
| 기관별 형식·단위와 미제공 증빙은 어떤 대응표로 검증할까? | `source_config`·`policy_delivery` · API-POL-20 | 기존 기관·Policy | 정책 초안 통합 시험 전 |
| 최초 활성화 점검 두 조회 사이에 정책 정정이 들어온 경우 차수 비교가 필요한가? | `policy_delivery` · API-ITG-08, API-POL-17 | Tenant·Policy·공통 설계 | 최초 활성화 통합 시험 전 |
| 대량 분할이 필요할 때 전량 검증과 인프라 최종 확인을 어떻게 기록할까? | `closure_review`, `guidance_list` · API-ITG-10, API-ACC-77·78 | Tenant·Account·인프라 | 철거 전 부하 시험 전 |
| 명단과 검증 근거를 각각 언제 파기하며 승인 기한이 먼저 끝나면 어떤 대체 증빙을 인정할까? | `guidance_list`, `guidance_member` · [보존·파기 협의안](Integration_API명세서.md#itg-bulk-plan) | Account·Tenant·기관·개인정보 담당 | 실자료 연동 전 |
| 다섯 업무 목록의 필드·전량 확인 방식·조회 상한과 Tenant 재조회 증빙의 보존·접근 기준은? | `pending_list`·`closure_review` · API-ITG-10, F-TNT-12 | Tenant | 철거 전 인계 시험 전 |
| [지역 통지](Integration_API명세서.md#itg-region-topics) 구독·재처리 시 다른 지역의 회원 조회·저장·파기가 차단되는가? | `withdrawal_notice`, `member_origin`, `transfer_request` · EV-ACC-04·12·13·14 | Account·인프라 | 계정 사전 등록 전 |
| 지역 서비스를 함께 철거할 때 미확정 자산의 최종 대조와 미발행 경보를 누가 인수하고 어떤 증빙으로 확인할까? | `asset_stage`, `asset_row`, `alert_request` · F-ITG-14, F-TNT-12 | Tenant·인프라·운영 | 지역 철거 절차 확정 전 |

## 부록. 후속 작업과 검증

- 승인 목록에 없는 기관이나 전환 대상이 확인되지 않은 지역의 마감 명단·확정본 검증이 거절되는지 확인한다. 기존 기관이 뺀 이전 거부·철회·탈퇴 회원이 회원 행과 집계에 없는지, 각 판의 전원이 대상이 되는지 확인한다. 유효한 대상 0건과 자료 누락을 구분한다.
- 12/21 당시 제약은 PostgreSQL 16에서 확인했다. 아래의 기한 만료 검증은 D-ITG-58 도입 전의 결과다. 준비 상태에서 `service_opened_at` 기록 거절, 기록한 개시 시각 변경 거절, 미완료 거래 수가 든 마감 명단 검증 거절, 마감 명단 회원의 계정 요청 허용과 권리 요청 거절, 개시 전·첫 로그인 대기 중 권리 요청 거절과 완료 확인 뒤 허용, 사유 없는 종료 요청·같은 원천의 두 번째 종료 요청 거절, 3년 전과 첫 로그인을 마친 회원의 보관 기한 만료 종료 거절, 3년 뒤 새 권리 요청 거절이다.
- 계정 연결·신규 생성 두 결과, 정정판에 새로 들어온 회원, 재시도 직전 이전 거부·철회와 이관 완료 후 탈퇴를 시험한다. 이관 대상이 0명이어도 전환 지역의 정책 검증은 수행한다.
- 정책 초안 접수 후 원본을 정정하고 이전 회신이 늦게 도착해도 새 차수 접수 전까지 준비 완료가 되지 않는지 확인한다. 같은 건수의 다른 원천, 중복 통지, 3초 무응답 후 같은 키 재시도도 시험한다.
- API-ACC-63에서 처음 확인한 `LINKED`나 `CREATED`는 원래 요청 번호로 안내 대상을 대조한다. 인수 근거만으로 미이관 권리를 지급하지 않으며 거절·철회·탈퇴 확정 건은 안내 대상에서 빠져야 한다.
- 기관·이관별 다섯 업무 중 한 행 누락, 최초 빈 목록, 중복 번호, 순서만 변경, 같은 건수에서 번호 교체와 이전 버전 재조회 증빙을 구분한다.
- 계정 인수 0건·안내 1건, 양쪽 0건·미수신, 같은 건수의 다른 번호, 늦은 이전 버전, 파기 뒤 조회를 각각 구분해 시험한다.

| 구분 | 설계 기준과 검증 방법 |
|---|---|
| 계정과 시민 조회 | 지역 토픽으로 받은 계정 요청 번호 목록으로 해당 지역의 요청과 연결한다. 계정 인수 기록과 시민 안내 대상을 따로 검증한다. 회원별 보관 기한(서비스 개시 뒤 1년 또는 3년)과 조기 종료가 앱 조회·중앙 안내에 적용되는지, 본인 조회 때 첫 로그인 대기 건을 계정 요청 번호로 중복 제거하는지 확인한다. 등록 당시 기관·이관 번호·판이 같은 건만 최대 500명씩 묶어 묶음마다 한 번만 재확인한다(D-ITG-59). |
| 결과 대조·인수 | 승계 3종의 저장 결과 조회는 서비스·요청 종류별 최대 100개로 분할하고 수신 상한이 더 낮으면 그 값을 적용한다. ‘없음’은 미확정으로 남긴다. 인계 검증이 끝나기 전에는 철거하지 않는다(F-TNT-12). 세 서비스는 Tenant의 재조회 증빙으로 대조한다. |
| 보관·파기 | 운영 적용 전 인프라와 운영 담당이 지역별 S3 접근·파기 기준, 6장의 업무별 보존 기한·인수처·증빙을 검토한다. 계정 원문과 자산 등록 증빙을 분리한다. 발송 기한을 이력 보존 기간으로 쓰지 않는다. |
| 원천 자료 | 자료를 받기 전에 기존 기관별 자산 대응표, 미처리 원문 보관 상한, 문의처와 복구 기한을 확인한다. 지갑은 `POINT`만 받는다. 다른 단위는 정정 또는 환산 기준 합의 전까지 보류한다. 소멸 조건과 정정판의 순서는 기관별 규격으로 검증한다. 순서가 확인되지 않은 판으로 기존 값을 덮어쓰지 않는다. |
| 경보 | ROOT 전용 채널의 긴급도와 발송 기한, 인프라 장애와 자산 결과 미확정의 구분, 동일 원인 중복 방지를 시험한다. |
| 물리 설계 | 공통 규격 1·7.1에 따라 일반 업무 ID는 소문자 하이픈 표기 UUIDv7 36자를 쓴다. 원본·복합 번호는 발급 측의 형식과 길이를 유지한다. 실제 부하에서 3.25의 선점 기간, 재시도·만료·목록 조회 색인의 실행 계획과 쓰기 비용, 동시 처리 및 장애 복구를 시험한다. |
