# Policy ERD

- 담당 · 한일 / 중앙 `central_policy` / 전용 계정 `central_policy_app` (인프라에서 권한 구성)
- 기준 · [Policy 기능명세서](./Policy_기능명세서.md) · `837c59e` 및 12/23 가입 동의 절차 변경(D-POL-02), 12/24 월별 운영시간·휴무(D-POL-12) / [공통 규격](../공통_API·DB규격.md) / [공통 설계](../공통_설계문서.md)
- [실행 SQL](Policy_ERD.sql) · 원문 미정 사항과 물리 구현 선택은 검토안이다.

## 1. 전체 그림

실선은 부모 PK 전체가 자식 PK에 포함되는 식별 관계다. 점선은 비식별 관계다. 다른 서비스 ID는 논리 참조로 둔다. 공통 테이블은 5장에서 설명한다.

```mermaid
erDiagram
    tenant_snapshot {
        varchar tenant_id PK
    }
    document_version {
        varchar version_id PK
        varchar tenant_id FK
        varchar reservation_id FK
        varchar previous_version_id FK
    }
    tenant_snapshot |o..o{ document_version : "관할"
    document_version |o..o{ document_version : "원문보존"
    reservation_scope |o..o{ document_version : "예약범위"
    operating_rule {
        varchar version_id PK, FK
        varchar tenant_id FK
        jsonb monthly_operating_hours
    }
    document_version ||--o| operating_rule : "운영 조건"
    pass_product {
        varchar version_id PK, FK
        varchar tenant_id FK
        text product_code PK
    }
    operating_rule ||--o{ pass_product : "상품"
    policy_change {
        varchar change_id PK
        varchar version_id FK
    }
    document_version ||..o{ policy_change : "변경대상"
    notice_dispatch {
        varchar change_id PK, FK
        varchar version_id FK
        bigint change_no FK
    }
    policy_change ||--o| notice_dispatch : "회신"
    presentation {
        varchar presentation_id PK
    }
    presentation_item {
        varchar presentation_id PK, FK
        varchar version_id PK, FK
        text item_code PK
    }
    presentation ||--o{ presentation_item : "제시"
    document_version ||--o{ presentation_item : "제시문서"
    consent_request {
        varchar signup_request_id PK
    }
    consent_choice {
        varchar signup_request_id PK, FK
        varchar version_id PK, FK
        text item_code PK
    }
    consent_request ||--o{ consent_choice : "제출"
    document_version ||--o{ consent_choice : "동의버전"
    withdrawal_block {
        varchar withdrawal_id PK
        varchar block_key UK
        timestamptz confirmed_at
    }
    withdrawal_cleanup {
        varchar withdrawal_id PK
    }
    retained_evidence {
        varchar withdrawal_id PK, FK
        bigint evidence_no PK
    }
    withdrawal_cleanup ||--o{ retained_evidence : "증빙"
    audit_receipt {
        uuid event_id PK
        varchar change_id FK
    }
    policy_change |o..o{ audit_receipt : "감사"
    reservation_scope {
        varchar reservation_id PK
        varchar tenant_id FK
    }
    tenant_snapshot |o..o{ reservation_scope : "관할고정"
    policy_import {
        varchar tenant_id PK, FK
        bigint source_revision PK
        varchar base_version_id FK
        varchar confirmed_version_id FK
    }
    tenant_snapshot ||--o{ policy_import : "원본차수"
    document_version |o..o{ policy_import : "비교기준"
    document_version |o..o| policy_import : "이관확정"
```

### 관계와 선택성

정방향은 부모 한 건에 대한 자식 수다. 최소 한 건인 경우 생성 트랜잭션이 책임진다. 복합 FK의 선택 컬럼이 NULL이면 링크가 없다. 모든 물리 FK의 삭제 규칙은 RESTRICT다.

| 부모 | 자식 | 정방향 | 역방향 | 형태 | 자식 → 부모 | 목적 |
|---|---|---|---|---|---|---|
| tenant_snapshot | document_version | 0..N | 0..1 | 비식별 | `tenant_id` → `tenant_id` | 관할 |
| document_version | document_version | 0..N | 0..1 | 비식별 | `previous_version_id` → `version_id` | 원문보존 |
| reservation_scope | document_version | 0..N | 0..1 | 비식별 | `reservation_id` → `reservation_id` | 예약범위 |
| document_version | operating_rule | 0..1 | 1 | 식별 | `tenant_id,version_id` → `tenant_id,version_id` | 운영 조건 |
| operating_rule | pass_product | 0..N | 1 | 식별 | `tenant_id,version_id` → `tenant_id,version_id` | 상품 |
| document_version | policy_change | 0..N | 1 | 비식별 | `version_id` → `version_id` | 변경대상 |
| policy_change | notice_dispatch | 0..1 | 1 | 식별 | `change_id,version_id,change_no` → `change_id,version_id,change_no` | 회신 |
| presentation | presentation_item | 0..N | 1 | 식별 | `presentation_id` → `presentation_id` | 제시 |
| document_version | presentation_item | 0..N | 1 | 식별 | `version_id` → `version_id` | 제시문서 |
| consent_request | consent_choice | 0..N | 1 | 식별 | `signup_request_id` → `signup_request_id` | 제출 |
| document_version | consent_choice | 0..N | 1 | 식별 | `version_id` → `version_id` | 동의버전 |
| withdrawal_cleanup | retained_evidence | 0..N | 1 | 식별 | `withdrawal_id` → `withdrawal_id` | 증빙 |
| policy_change | audit_receipt | 0..N | 0..1 | 비식별 | `change_id` → `change_id` | 감사 |
| tenant_snapshot | reservation_scope | 0..N | 0..1 | 비식별 | `tenant_id` → `tenant_id` | 관할고정 |
| tenant_snapshot | policy_import | 0..N | 1 | 식별 | `tenant_id` → `tenant_id` | 지역별 수신 |
| document_version | policy_import | 0..N | 0..1 | 비식별 | `tenant_id,base_version_id` → `tenant_id,version_id` | 확정 전 정책 |
| document_version | policy_import | 0..1 | 0..1 | 비식별 | `tenant_id,confirmed_version_id` → `tenant_id,version_id` | 확정 버전 중복 연결 금지 |

## 2. 테이블 목록

| 테이블 | 한 행의 뜻 | 명세 0.2 또는 보조 업무 | 스키마 | 예상 건수 산정 근거 |
|---|---|---|---|---|
| `tenant_snapshot` | 지자체별 사본 및 종료 처리 지점 | 지자체이름사본·운영종료처리기록 | central_policy | 지자체 수 |
| `document_version` | 원문과 시행 시점별 불변 버전 | 약관버전·지자체정책버전·예약 | central_policy | 최초 + 예약·교체·재계산 |
| `operating_rule` | 정책별 수치 규칙과 월별 운영시간·휴무 | 지자체정책버전 | central_policy | 지역 버전 수 |
| `pass_product` | 정책 버전 속 상품 한 종 | 이용권상품 | central_policy | 버전별 상품 수 합계 |
| `policy_change` | 대상별 등록·취소 순서 원장 | 예약·운영종료처리기록 | central_policy | 버전 등록과 취소 합계 |
| `notice_dispatch` | EV-POL-04 처리 회신 추적 | 공지처리확인 | central_policy | 공지 요청 수 |
| `presentation` | 일회 가입 화면 | 가입제시목록 | central_policy | 미만료 목록 및 처리 중 신청 수 |
| `presentation_item` | 제시 당시 버전별 항목 | 가입제시목록 | central_policy | 목록별 필수·선택 항목 |
| `consent_request` | 가입 단위 결과와 선도착 정리 표식 | 가입동의 | central_policy | 가입 요청 수 |
| `consent_choice` | 회원이 제출한 버전별 선택 | 가입동의 | central_policy | 기록된 항목 수 |
| `withdrawal_block` | 회원별 탈퇴 확정 차단 | 탈퇴정리 | central_policy | 확정 회원 수 |
| `withdrawal_cleanup` | 탈퇴 후 처리 단위 | 탈퇴정리 | central_policy | 탈퇴 통지 수 |
| `retained_evidence` | 분리 보관 승인된 최소 증빙 | 탈퇴정리 | central_policy | 기한 내 근거 수 |
| `audit_receipt` | EV-POL-02 대조 근거 제안 | 작업감사 | central_policy | 감사 이벤트 수 |
| `reservation_scope` | 예약 교체 후에도 유지되는 관할 원본(제안) | 예약식별 | central_policy | 예약 번호 수 |
| `policy_import` | 기존 서비스의 지역별 원본 한 차수와 검토·확정 근거 | 정책 이관 초안 | central_policy | 지역별 전체 원본 수신 차수 |

### 기능별 연결

| 기능 | 이름 | 데이터 연결 |
|---|---|---|
| [F-POL-01](Policy_기능명세서.md#f-pol-01--공개-약관지자체-정책과-변경-이력-열람) | 공개 약관·지자체 정책과 변경 이력 열람 | tenant_snapshot, document_version, operating_rule |
| [F-POL-02](Policy_기능명세서.md#f-pol-02--판매-중-이용권-확인) | 판매 중 이용권 확인 | document_version, operating_rule, pass_product |
| [F-POL-03](Policy_기능명세서.md#f-pol-03--내-가입-동의-이력-조회) | 내 가입 동의 이력 조회 | tenant_snapshot, document_version, consent_request, consent_choice, withdrawal_block, withdrawal_cleanup |
| [F-POL-04](Policy_기능명세서.md#f-pol-04--가입-필수-동의-대상-확인) | 가입 필수 동의 대상 확인 | document_version, presentation, presentation_item |
| [F-POL-05](Policy_기능명세서.md#f-pol-05--플랫폼-약관-등록예약-관리) | 플랫폼 약관 등록·예약 관리 | document_version, policy_change, notice_dispatch, audit_receipt, reservation_scope |
| [F-POL-06](Policy_기능명세서.md#f-pol-06--관리자-약관운영-정책-이력-조회) | 관리자 약관·운영 정책 이력 조회 | tenant_snapshot, document_version, operating_rule, pass_product, audit_receipt |
| [F-POL-07](Policy_기능명세서.md#f-pol-07--지자체-운영-정책-등록예약-관리) | 지자체 운영 정책 등록·예약 관리 | document_version, operating_rule, pass_product, policy_change, notice_dispatch, audit_receipt, reservation_scope |
| [F-POL-08](Policy_기능명세서.md#f-pol-08--이용권-상품-일괄-변경) | 이용권 상품 일괄 변경 | document_version, operating_rule, pass_product, policy_change, notice_dispatch, audit_receipt, reservation_scope |
| [F-POL-09](Policy_기능명세서.md#f-pol-09--가입-필수-동의-기록) | 가입 필수 동의 기록 | document_version, presentation, presentation_item, consent_request, consent_choice, withdrawal_block, withdrawal_cleanup |
| [F-POL-10](Policy_기능명세서.md#f-pol-10--지자체-활성화재개-준비-확인) | 지자체 활성화·재개 준비 확인 | tenant_snapshot, document_version, operating_rule, pass_product, policy_import |
| [F-POL-11](Policy_기능명세서.md#f-pol-11--신규-지자체-기본-정책-생성) | 신규 지자체 기본 정책 생성 | tenant_snapshot, document_version, operating_rule, pass_product, policy_change |
| [F-POL-12](Policy_기능명세서.md#f-pol-12--미완료-가입-동의-정리) | 미완료 가입 동의 정리 | consent_request, consent_choice, withdrawal_block, withdrawal_cleanup |
| [F-POL-13](Policy_기능명세서.md#f-pol-13--시행-시각-도래-버전-기록) | 시행 시각 도래 버전 기록 | tenant_snapshot, document_version, policy_change |
| [F-POL-14](Policy_기능명세서.md#f-pol-14--운영-정책-사본-대조복구) | 운영 정책 사본 대조·복구 | document_version, operating_rule, pass_product, policy_change |
| [F-POL-15](Policy_기능명세서.md#f-pol-15--탈퇴-회원-이력-정리와-만료-파기) | 탈퇴 회원 이력 정리와 만료 파기 | consent_request, consent_choice, withdrawal_block, withdrawal_cleanup(조회만). retained_evidence는 승인 전 미사용 |
| [F-POL-16](Policy_기능명세서.md#f-pol-16--지자체-변경-반영과-정기-대조) | 지자체 변경 반영과 정기 대조 | tenant_snapshot, document_version, policy_change, notice_dispatch, audit_receipt, reservation_scope |
| [F-POL-17](Policy_기능명세서.md#pol-import-review) | 이관 정책 검토·확정 | policy_import, tenant_snapshot, document_version, operating_rule, pass_product, policy_change, audit_receipt |
| [F-POL-18](Policy_기능명세서.md#pol-import-inbound) | 기존 정책 초안 접수 | tenant_snapshot, policy_import |

## 3. 테이블 정의

¹ 숫자는 F-POL- 접미사로 해당 데이터의 생성·조회·검증 범위다. ² D는 D-POL- 접미사다. 결정은 업무 근거이며 물리 제약과 인덱스는 설계안이다. 생성·갱신 시각은 공통 규격 5장, 타입은 7.1을 따른다. 내부 이력 순번은 IDENTITY가 발급한다. 업데이트 시 공통 트리거가 updated_at을 기록한다.
F-POL-07의 fee_cap은 NULL이면 상한 없음이다. F-POL-14는 현재 버전과 재계산을 포함한 version_order를 같은 시점에 읽는다. S1의 이전 버전은 동일 대상의 더 낮은 등록 순서만 참조한다. F-POL-09·12·15는 회원 단위로 직렬화한다. 탈퇴 확정은 차단 표식만 남기고 기존 증빙 분리·파기 트리거를 호출하지 않는다.

### 3.1 tenant_snapshot

지자체별 사본 및 종료 처리 지점<br>
F-POL-01 · F-POL-03 · F-POL-06 · F-POL-10 · F-POL-11 · F-POL-13 · F-POL-16<br>
D-POL-06 · D-POL-15 · D-POL-18

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `tenant_id` PK | varchar(3) | N | 없음 | Tenant 지역 | 01·03·06·10·11·13·16 |
| `tenant_name` | text | Y | 없음 | 사본 수신 전 비움 | 01·06·11·16 |
| `info_change_no` | bigint | Y | 없음 | 이름 버전 | 01·06·11·16 |
| `applied_no` | bigint | Y | 없음 | 실제 반영 번호 | 01·03·06·10·11·13·16 |
| `latest_no` | bigint | Y | 없음 | 예정 포함 최신 번호 | 01·03·06·10·11·13·16 |
| `ended_at` | timestamptz | Y | 없음 | 실제 종료 시각 | 01·03·06·10·11·13·16 |
| `reconciled_at` | timestamptz | Y | 없음 | 예약 취소 대조 완료 | 16 |
| `is_end_pending` | boolean | N | false | 종료는 확인했으나 실제 종료 시각 미확정. 예이면 그 번호의 예약 시행 기록을 보류 | 13·16 |
| `scheduled_end_at` | timestamptz | Y | 없음 | 유효한 종료 예정의 적용 시각 | 16 |
| `is_import_open` | boolean | N | false | 실제 준비 적용 때만 이관 초안 접수·검토 허용 | 16·17·18 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_tenant_snapshot` | `PRIMARY KEY (tenant_id)` | 행 식별 | 공통 규격 5장 · 식별 설계안 |
| CHECK | `ck_tenant_snapshot_tenant_id` | `CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000')` | 지자체 001~999 | 공통 규격 1·7.1 |
| CHECK | `ck_tenant_snapshot_info_change_no_range` | `CHECK (info_change_no BETWEEN 0 AND 9007199254740991)` | 음수 차단 및 JSON 안전 범위 | 공통 규격 1·7.1 |
| CHECK | `ck_tenant_snapshot_applied_no_range` | `CHECK (applied_no BETWEEN 0 AND 9007199254740991)` | 음수 차단 및 JSON 안전 범위 | 공통 규격 1·7.1 |
| CHECK | `ck_tenant_snapshot_latest_no_range` | `CHECK (latest_no BETWEEN 0 AND 9007199254740991)` | 음수 차단 및 JSON 안전 범위 | 공통 규격 1·7.1 |
| CHECK | `ck_tenant_snapshot_name` | `CHECK ((info_change_no IS NULL)=(tenant_name IS NULL))` | 같은 행의 값·상태 일관성 | D 06 · 검사식 제안 |
| CHECK | `ck_tenant_snapshot_order` | `CHECK (latest_no>=applied_no AND (ended_at IS NULL OR applied_no IS NOT NULL) AND (reconciled_at IS NULL OR ended_at IS NOT NULL))` | 같은 행의 값·상태 일관성 | D 06 · 검사식 제안 |
| CHECK | `ck_tenant_snapshot_end_pending` | `CHECK (NOT is_end_pending OR ended_at IS NULL)` | 종료 시각이 정해지면 대기 표시를 내림 | F-POL-16 E3 |
| CHECK | `ck_tenant_snapshot_import_open` | `CHECK (NOT is_import_open OR (applied_no IS NOT NULL AND applied_no>0 AND ended_at IS NULL AND NOT is_end_pending))` | 미반영·종료 시 초안 접근 차단 | D 22 |

### 3.2 document_version

원문과 시행 시점별 불변 버전. 문서 종류·변경 구분·원문·요약·시행 시각은 저장 뒤 바꿀 수 없다(`guard_scope()`)<br>
F-POL-01 · F-POL-02 · F-POL-03 · F-POL-04 · F-POL-05 · F-POL-06 · F-POL-07 · F-POL-08 · F-POL-09 · F-POL-10 · F-POL-11 · F-POL-13 · F-POL-14 · F-POL-16<br>
D-POL-01 · D-POL-04 · D-POL-05 · D-POL-06 · D-POL-11 · D-POL-12 · D-POL-13 · D-POL-17 · D-POL-18

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `version_id` PK | varchar(40) | N | 없음 | 버전 식별자 | 01·02·03·04·05·06·07·08·09·10·11·13·14·16 |
| `tenant_id` FK | varchar(3) | Y | 없음 | 지자체 정책에만 존재 | 01·02·03·04·05·06·07·08·09·10·11·13·14·16 |
| `document_type` | varchar(32) | N | 없음 | 대상 | 01·02·03·04·05·06·07·08·09·10·11·13·14·16 |
| `change_kind` | varchar(32) | N | 없음 | 고지 분류 | 01·02·03·04·05·06·07·08·09·10·11·13·14·16 |
| `body` | text | N | 없음 | 당시 원문 | 01·03·04·05·06·07·08·11 |
| `summary` | text | N | 없음 | 변경 요약 | 01·03·04·05·06·07·08·11 |
| `registered_by` | varchar(40) | Y | 없음 | Account 등록자, 기본 정책은 시스템 | 05·06·07·08·11 |
| `reservation_id` FK | varchar(40) | Y | 없음 | 예약 세대 묶음, 즉시 시행 시 생략 가능 | 05·06·07·08·13·14·16 |
| `direct_changes` | jsonb | Y | 없음 | 재계산할 직접 변경 항목. 지자체 정책은 `directChangeItems`, 개별 요금·환불 등의 필드명 `directChangeFields`, 월별 변경 목록 `directChangeMonths`, 상품 코드별로 직접 바꾼 필드 목록 `directProductFields`를 보관한다. 새 상품은 `productCode`를 포함한 전체 필드를 기록한다. 이전 기록에 개별 필드가 없으면 변경 전 일정과 비교해 구분한다. 휴무로 바꾸거나 설정을 해제한 달도 직접 바꾼 달에 포함한다 | 05·06·07·08·13·14·16 |
| `previous_version_id` FK | varchar(40) | Y | 없음 | 교체·재계산 이전 원문 | 05·06·07·08·13·14·16 |
| `effective_at` | timestamptz | N | 없음 | 시행 기준 | 01·02·03·04·05·06·07·08·09·10·11·13·14·16 |
| `recorded_status` | varchar(32) | N | 없음 | 마지막 처리 상태, 현재 판정은 시간 기준 | 05·06·07·08·11·13·16 |
| `cancelled_at` | timestamptz | Y | 없음 | 취소 처리 기록 | 01·02·03·04·05·06·07·08·09·10·11·13·14·16 |
| `cancel_reason` | text | Y | 없음 | 철회·교체·종료 근거 | 05·06·07·08·16 |
| `change_no` | bigint | N | 없음 | 버전 등록 순서. 재계산 후 제공 순서는 version_order에서 조회 | 05·06·07·08·11·13·14·16 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_document_version` | `PRIMARY KEY (version_id)` | 행 식별 | 공통 규격 5장 · 식별 설계안 |
| CHECK | `ck_document_version_tenant_id` | `CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000')` | 지자체 001~999 | 공통 규격 1·7.1 |
| CHECK | `ck_document_version_document_type` | `CHECK (document_type IN ('TERMS', 'LOCAL'))` | 허용된 코드만 사용 | D 01 · 구현 제안 |
| CHECK | `ck_document_version_change_kind` | `CHECK (change_kind IN ('INITIAL', 'GENERAL', 'ADVERSE'))` | 허용된 코드만 사용 | D 01 · 구현 제안 |
| CHECK | `ck_document_version_recorded_status` | `CHECK (recorded_status IN ('PLANNED', 'ACTIVE', 'PAST', 'CANCELLED'))` | 허용된 코드만 사용 | D 01 · 구현 제안 |
| CHECK | `ck_document_version_change_no_range` | `CHECK (change_no BETWEEN 1 AND 9007199254740991)` | 1부터 시작 및 JSON 안전 범위 | 공통 규격 1·7.1 |
| FK | `fk_document_version_tenant_snapshot` | `FOREIGN KEY (tenant_id) REFERENCES tenant_snapshot (tenant_id) ON DELETE RESTRICT` | 관할 · 삭제 제한 | D 01 · 관계 제안 |
| FK | `fk_document_version_document_version` | `FOREIGN KEY (previous_version_id) REFERENCES document_version (version_id) ON DELETE RESTRICT` | 원문보존 · 삭제 제한 | D 01 · 관계 제안 |
| UNIQUE | `uq_document_version_scope` | `UNIQUE (tenant_id,version_id)` | 요금·상품의 관할 일치 | D 01 · 구현 제안 |
| UNIQUE INDEX | `uq_document_version_same` | `(coalesce(tenant_id,'000'),effective_at) WHERE reservation_id IS NOT NULL AND cancelled_at IS NULL` | 같은 대상·시각의 유효 예약 한 건 | D 17 · 색인 제안 |
| UNIQUE INDEX | `uq_document_version_initial` | `(coalesce(tenant_id,'000')) WHERE change_kind='INITIAL'` | 최초 버전 중복 생성 방지 | D 18 · 색인 제안 |
| UNIQUE INDEX | `uq_document_version_order` | `(coalesce(tenant_id,'000'),change_no)` | 지역·약관 단위 변경 경합 | D 17 · 색인 제안 |
| INDEX | `ix_document_version_due` | `(effective_at) WHERE recorded_status='PLANNED'` | 시행 표시 갱신 | D 01 · 색인 제안 |
| CHECK | `ck_document_version_local` | `CHECK ((document_type='LOCAL')=(tenant_id IS NOT NULL))` | 같은 행의 값·상태 일관성 | D 01 · 검사식 제안 |
| CHECK | `ck_document_version_cancel` | `CHECK ((recorded_status='CANCELLED')=(cancelled_at IS NOT NULL) AND (cancelled_at IS NULL)=(cancel_reason IS NULL))` | 같은 행의 값·상태 일관성 | D 17 · 검사식 제안 |
| CHECK | `ck_document_version_self` | `CHECK (previous_version_id IS DISTINCT FROM version_id)` | 같은 행의 값·상태 일관성 | D 01 · 검사식 제안 |
| INDEX | `ix_document_version_current` | `(tenant_id,effective_at DESC,change_no DESC) WHERE cancelled_at IS NULL` | 도래한 버전 탐색 | D 01 · 색인 제안 |
| CHECK | `ck_document_version_plan` | `CHECK (recorded_status<>'PLANNED' OR reservation_id IS NOT NULL)` | 같은 행의 값·상태 일관성 | D 17 · 검사식 제안 |
| UNIQUE INDEX | `uq_document_version_reservation` | `(reservation_id) WHERE reservation_id IS NOT NULL AND cancelled_at IS NULL` | 예약별 유효 버전 한 건(제안) | D 17 · 색인 제안 |
| FK | `fk_document_version_reservation_scope` | `FOREIGN KEY (reservation_id) REFERENCES reservation_scope (reservation_id) ON DELETE RESTRICT` | 예약범위 · 삭제 제한 | D 17 · 관계 제안 |

| 컬럼 | 저장 코드 | 한글 의미 | 근거 |
|---|---|---|---|
| document_type | TERMS | 플랫폼약관 | F 01·02·03·04·05·06·07·08·09·10·11·13·14·16 · 저장 코드 제안 |
| document_type | LOCAL | 지자체정책 | F 01·02·03·04·05·06·07·08·09·10·11·13·14·16 · 저장 코드 제안 |
| change_kind | INITIAL | 최초 | F 01·02·03·04·05·06·07·08·09·10·11·13·14·16 · 저장 코드 제안 |
| change_kind | GENERAL | 일반 | F 01·02·03·04·05·06·07·08·09·10·11·13·14·16 · 저장 코드 제안 |
| change_kind | ADVERSE | 불리한변경 | F 01·02·03·04·05·06·07·08·09·10·11·13·14·16 · 저장 코드 제안 |
| recorded_status | PLANNED | 시행예정 | F 05·06·07·08·11·13·16 · 저장 코드 제안 |
| recorded_status | ACTIVE | 시행중 | F 05·06·07·08·11·13·16 · 저장 코드 제안 |
| recorded_status | PAST | 이전 | F 05·06·07·08·11·13·16 · 저장 코드 제안 |
| recorded_status | CANCELLED | 취소 | F 05·06·07·08·11·13·16 · 저장 코드 제안 |

### 3.3 operating_rule

정책별 수치 규칙과 월별 운영시간·휴무<br>
F-POL-01 · F-POL-02 · F-POL-06 · F-POL-07 · F-POL-08 · F-POL-10 · F-POL-11 · F-POL-14 · F-POL-17<br>
D-POL-04 · D-POL-08 · D-POL-12 · D-POL-13 · D-POL-18

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `version_id` PK·FK | varchar(40) | N | 없음 | 원문 버전 | 01·02·06·07·08·10·11·14 |
| `tenant_id` FK | varchar(3) | N | 없음 | 관할 | 01·02·06·07·08·10·11·14 |
| `charge_unit_minutes` | integer | Y | 없음 | 과금 단위 분. 첫 기본 정책(F-POL-11)은 세 요금 항목을 함께 비움 | 01·02·06·07·08·10·11·14 |
| `unit_fee` | integer | Y | 없음 | 단위 요금 원. 첫 기본 정책(F-POL-11)은 세 요금 항목을 함께 비움 | 01·02·06·07·08·10·11·14 |
| `grace_minutes` | integer | Y | 없음 | 유예 분. 첫 기본 정책(F-POL-11)은 세 요금 항목을 함께 비움 | 01·02·06·07·08·10·11·14 |
| `fee_cap` | integer | Y | 없음 | 대여당 상한(원). NULL은 제한 없음, 0은 상한 0원 | 01·06·07·11·14 |
| `theft_hours` | integer | N | 4 | 도난 기준 시간 | 01·06·07·11·14 |
| `loss_hours` | integer | N | 24 | 분실 기준 시간 | 01·06·07·11·14 |
| `refund_days` | integer | Y | 없음 | 미사용 환불 기한 일, 기본 정책 없음 | 01·02·06·07·08·11·14 |
| `refund_type` | varchar(32) | Y | 없음 | 사용 후 부분환불 | 01·02·06·07·08·11·14 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |
| `monthly_operating_hours` | jsonb | N | `'[]'::jsonb` | 신규 대여 월별 운영시간·휴무. 한국 시간, 시작 포함·종료 제외, `isClosed=true`는 해당 월 휴무, 미설정 월은 24시간 운영 | 01·06·07·08·11·14·17 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_operating_rule` | `PRIMARY KEY (version_id)` | 행 식별 | 공통 규격 5장 · 식별 설계안 |
| CHECK | `ck_operating_rule_tenant_id` | `CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000')` | 지자체 001~999 | 공통 규격 1·7.1 |
| CHECK | `ck_operating_rule_charge_unit_minutes_range` | `CHECK (charge_unit_minutes >= 0)` | 음수 차단 | D 04 · 구현 제안 |
| CHECK | `ck_operating_rule_unit_fee_range` | `CHECK (unit_fee >= 0)` | 음수 차단 | D 04 · 구현 제안 |
| CHECK | `ck_operating_rule_grace_minutes_range` | `CHECK (grace_minutes >= 0)` | 음수 차단 | D 04 · 구현 제안 |
| CHECK | `ck_operating_rule_fee_cap_range` | `CHECK (fee_cap >= 0)` | 음수 차단 | D 13 · 구현 제안 |
| CHECK | `ck_operating_rule_theft_hours_range` | `CHECK (theft_hours >= 0)` | 음수 차단 | D 04 · 구현 제안 |
| CHECK | `ck_operating_rule_loss_hours_range` | `CHECK (loss_hours >= 0)` | 음수 차단 | D 04 · 구현 제안 |
| CHECK | `ck_operating_rule_refund_days_range` | `CHECK (refund_days >= 0)` | 음수 차단 | D 08 · 구현 제안 |
| CHECK | `ck_operating_rule_refund_type` | `CHECK (refund_type IN ('NONE', 'PRORATED'))` | 허용된 코드만 사용 | D 08 · 구현 제안 |
| FK | `fk_operating_rule_document_version` | `FOREIGN KEY (tenant_id,version_id) REFERENCES document_version (tenant_id,version_id) ON DELETE RESTRICT` | 운영 조건 · 삭제 제한 | D 04 · 관계 제안 |
| UNIQUE | `uq_operating_rule_scope` | `UNIQUE (tenant_id,version_id)` | 상품과 정책의 지역 일치 | D 04 · 구현 제안 |
| CHECK | `ck_operating_rule_limits` | `CHECK ((charge_unit_minutes IS NULL OR charge_unit_minutes>0) AND theft_hours>0 AND loss_hours BETWEEN 1 AND 72)` | 같은 행의 값·상태 일관성 | D 04 · 검사식 제안 |
| CHECK | `ck_operating_rule_fee_items` | `CHECK (num_nonnulls(charge_unit_minutes,unit_fee,grace_minutes) IN (0,3))` | 요금 항목은 셋 다 있거나 셋 다 없음. rental 사본과 같음 | F-POL-11 · Rent D-RNT-141 |
| CHECK | `ck_operating_rule_refund` | `CHECK ((refund_days IS NULL)=(refund_type IS NULL))` | 같은 행의 값·상태 일관성 | D 08 · 검사식 제안 |
| CHECK | `ck_operating_rule_monthly_hours` | `CHECK (valid_monthly_operating_hours(monthly_operating_hours))` | 0~12건, 월·시각·휴무 형식 검사, 중복 월과 시각·휴무 혼용 차단 | D-POL-12 |

`monthly_operating_hours`에는 [API 명세서 1.3](Policy_API명세서.md#pol-version-fields)의 `monthlyOperatingHours` 전체를 월 오름차순으로 저장한다. 각 원소에는 `month`(1~12 정수)와 함께 `startTime`·`endTime` 한 쌍 또는 `isClosed` 하나만 넣는다. 휴무는 `{"month":12,"isClosed":true}`처럼 표시하며 불리언 `true`만 허용한다. 두 시각은 `HH:mm` 형식이며 서로 달라야 한다. 종료만 `24:00`을 허용한다. 시작이 종료보다 늦으면 자정을 넘는 구간이다. 기존 정책과 첫 기본 정책은 빈 배열로 시작한다. 재계산할 때는 `document_version.direct_changes`에서 직접 바꾼 달을 확인한다. 해당 달이 전체 시간표에 없으면 24시간 운영으로 되돌린 것이다.

| 컬럼 | 저장 코드 | 한글 의미 | 근거 |
|---|---|---|---|
| refund_type | NONE | 사용후미환불 | F 01·02·06·07·08·11·14 · 저장 코드 제안 |
| refund_type | PRORATED | 일수비례 | F 01·02·06·07·08·11·14 · 저장 코드 제안 |

### 3.4 pass_product

정책 버전 속 상품 한 종<br>
F-POL-02 · F-POL-06 · F-POL-07 · F-POL-08 · F-POL-10 · F-POL-11 · F-POL-14<br>
D-POL-04 · D-POL-08 · D-POL-12 · D-POL-19

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `version_id` PK·FK | varchar(40) | N | 없음 | 적용 버전 | 02·06·07·08·10·11·14 |
| `tenant_id` FK | varchar(3) | N | 없음 | 관할 | 02·06·07·08·10·11·14 |
| `product_code` PK | varchar(40) | N | 없음 | 버전 내 상품 코드. billing 사본의 상품 번호가 이 값 | 02·06·07·08·10·11·14 |
| `product_name` | varchar(100) | N | 없음 | 판매명 | 02·06·07·08·10·11·14 |
| `product_type` | varchar(64) | N | 없음 | 상품 종류, 정책 상품 코드 사전 연동 | 02·06·07·08·10·11·14 |
| `price` | integer | N | 없음 | 판매가 원 | 02·06·07·08·10·11·14 |
| `ride_minutes` | integer | N | 없음 | 회당 이용 분 | 02·06·07·08·10·11·14 |
| `validity_days` | integer | N | 없음 | 기간 일수, 시작은 Billing 판정 | 02·06·07·08·10·11·14 |
| `sale_status` | varchar(32) | N | 없음 | 판매 상태 | 02·06·07·08·10·11·14 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_pass_product` | `PRIMARY KEY (version_id,product_code)` | 행 식별 | 공통 규격 5장 · 식별 설계안 |
| CHECK | `ck_pass_product_tenant_id` | `CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000')` | 지자체 001~999 | 공통 규격 1·7.1 |
| CHECK | `ck_pass_product_product_type` | `CHECK (product_type ~ '^[A-Z][A-Z0-9_]*$')` | 대문자 업무 코드 | 공통 규격 1·7.1 |
| CHECK | `ck_pass_product_price_range` | `CHECK (price >= 0)` | 음수 차단 | D 04 · 구현 제안 |
| CHECK | `ck_pass_product_ride_minutes_range` | `CHECK (ride_minutes >= 0)` | 음수 차단 | D 04 · 구현 제안 |
| CHECK | `ck_pass_product_validity_days_range` | `CHECK (validity_days >= 0)` | 음수 차단 | D 19 · 구현 제안 |
| CHECK | `ck_pass_product_sale_status` | `CHECK (sale_status IN ('SELLING', 'STOPPED'))` | 허용된 코드만 사용 | D 04 · 구현 제안 |
| FK | `fk_pass_product_operating_rule` | `FOREIGN KEY (tenant_id,version_id) REFERENCES operating_rule (tenant_id,version_id) ON DELETE RESTRICT` | 상품 · 삭제 제한 | D 04 · 관계 제안 |
| CHECK | `ck_pass_product_length` | `CHECK (ride_minutes>0 AND validity_days>0)` | 같은 행의 값·상태 일관성 | D 04 · 검사식 제안 |
| TRIGGER | `trg_selling` | `guard_selling()` | 판매 중 상품은 같은 버전에 환불 기준이 있을 때만 저장 | F-POL-07 E3 · F-POL-08 E2 |

| 컬럼 | 저장 코드 | 한글 의미 | 근거 |
|---|---|---|---|
| sale_status | SELLING | 판매중 | F 02·06·07·08·10·11·14 · 저장 코드 제안 |
| sale_status | STOPPED | 판매중지 | F 02·06·07·08·10·11·14 · 저장 코드 제안 |

### 3.5 policy_change

대상별 등록·취소 순서 원장<br>
F-POL-05 · F-POL-07 · F-POL-08 · F-POL-11 · F-POL-13 · F-POL-14 · F-POL-16<br>
D-POL-06 · D-POL-11 · D-POL-16 · D-POL-17 · D-POL-20

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `change_id` PK | varchar(40) | N | 없음 | 변경 식별자 | 05·07·08·11·13·14·16 |
| `tenant_id` | varchar(3) | Y | 없음 | 약관이면 없음 | 05·07·08·11·13·14·16 |
| `version_id` FK | varchar(40) | N | 없음 | 대상 버전 | 05·07·08·11·13·14·16 |
| `change_no` | bigint | N | 없음 | 취소도 포함한 대상 내 순번 | 05·07·08·11·13·14·16 |
| `action` | varchar(32) | N | 없음 | 작업 | 05·07·08·11·13·14·16 |
| `actor_id` | varchar(40) | Y | 없음 | 관리자, 시스템 처리 시 없음 | 05·07·08·11·16 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_policy_change` | `PRIMARY KEY (change_id)` | 행 식별 | 공통 규격 5장 · 식별 설계안 |
| CHECK | `ck_policy_change_tenant_id` | `CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000')` | 지자체 001~999 | 공통 규격 1·7.1 |
| CHECK | `ck_policy_change_change_no_range` | `CHECK (change_no BETWEEN 1 AND 9007199254740991)` | 1부터 시작 및 JSON 안전 범위 | 공통 규격 1·7.1 |
| CHECK | `ck_policy_change_action` | `CHECK (action IN ('REGISTER', 'RECALCULATE', 'REPLACE', 'CANCEL', 'TERMINATE'))` | 허용된 코드만 사용 | D 06 · 구현 제안 |
| FK | `fk_policy_change_document_version` | `FOREIGN KEY (version_id) REFERENCES document_version (version_id) ON DELETE RESTRICT` | 변경대상 · 삭제 제한 | D 06 · 관계 제안 |
| UNIQUE INDEX | `uq_policy_change_sequence` | `(coalesce(tenant_id,'000'),change_no)` | 마지막 변경 순서 및 대조 | D 11 · 색인 제안 |
| UNIQUE | `uq_policy_change_publish` | `UNIQUE (change_id,version_id,change_no)` | 공지 버전과 원인 변경 일치 | D 20 · 구현 제안 |
| INDEX | `ix_policy_change_latest` | `(tenant_id,change_no DESC)` | F-POL-14 지역별 마지막 순서 | D 16 · 색인 제안 |

| 컬럼 | 저장 코드 | 한글 의미 | 근거 |
|---|---|---|---|
| action | REGISTER | 등록 | F 05·07·08·11·13·14·16 · 저장 코드 제안 |
| action | RECALCULATE | 재계산 | F 05·07·08·11·13·14·16 · 저장 코드 제안 |
| action | REPLACE | 교체 | F 05·07·08·11·13·14·16 · 저장 코드 제안 |
| action | CANCEL | 철회 | F 05·07·08·11·13·14·16 · 저장 코드 제안 |
| action | TERMINATE | 종료취소 | F 05·07·08·11·13·14·16 · 저장 코드 제안 |


D-POL-11 · trg_change_sequence가 약관과 각 지역을 따로 잠가 1부터 연속 기록한다. 지역 정책 교체는 같은 예약에서 종전 버전 CANCEL(n), 새 버전 REPLACE(n+1) 순으로 삽입한다. 두 행과 두 발행 대기 기록은 한 트랜잭션에서 저장한다. 원장은 수정·삭제하지 않는다.
### 3.6 notice_dispatch

EV-POL-04 처리 회신 추적<br>
F-POL-05 · F-POL-07 · F-POL-08 · F-POL-16<br>
D-POL-05 · D-POL-14 · D-POL-20

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `change_id` PK·FK | varchar(40) | N | 없음 | 공지 대상 변경 | 05·07·08·16 |
| `tenant_id` | varchar(3) | Y | 없음 | 약관이면 없음 | 05·07·08·16 |
| `reservation_id` | varchar(40) | N | 없음 | Notification 예약 참조 | 05·07·08·16 |
| `version_id` FK | varchar(40) | N | 없음 | 게시·철회 대상 버전 | 05·07·08·16 |
| `change_no` FK | bigint | N | 없음 | 요청 순서 | 05·07·08·16 |
| `action` | varchar(32) | N | 없음 | 요청 작업 | 05·07·08·16 |
| `first_requested_at` | timestamptz | N | 없음 | 최초 요청 | 05·07·08·16 |
| `completed_at` | timestamptz | Y | 없음 | Notification 완료 확인 | 05·07·08·16 |
| `next_attempt_at` | timestamptz | Y | 없음 | 미확인 재시도 | 05·07·08·16 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_notice_dispatch` | `PRIMARY KEY (change_id)` | 행 식별 | 공통 규격 5장 · 식별 설계안 |
| CHECK | `ck_notice_dispatch_tenant_id` | `CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000')` | 지자체 001~999 | 공통 규격 1·7.1 |
| CHECK | `ck_notice_dispatch_change_no_range` | `CHECK (change_no BETWEEN 1 AND 9007199254740991)` | 1부터 시작 및 JSON 안전 범위 | 공통 규격 1·7.1 |
| CHECK | `ck_notice_dispatch_action` | `CHECK (action IN ('PUBLISH', 'REPLACE', 'REMOVE'))` | 허용된 코드만 사용 | D 05 · 구현 제안 |
| FK | `fk_notice_dispatch_policy_change` | `FOREIGN KEY (change_id,version_id,change_no) REFERENCES policy_change (change_id,version_id,change_no) ON DELETE RESTRICT` | 회신 · 삭제 제한 | D 05 · 관계 제안 |
| UNIQUE | `uq_notice_dispatch_notice` | `UNIQUE (reservation_id,version_id,change_no,action)` | 요청 단위 중복 방지 | D 20 · 구현 제안 |
| INDEX | `ix_notice_dispatch_pending` | `(next_attempt_at) WHERE completed_at IS NULL` | 누락 재전송 | D 20 · 색인 제안 |

| 컬럼 | 저장 코드 | 한글 의미 | 근거 |
|---|---|---|---|
| action | PUBLISH | 게시 | F 05·07·08·16 · 저장 코드 제안 |
| action | REPLACE | 교체 | F 05·07·08·16 · 저장 코드 제안 |
| action | REMOVE | 내림 | F 05·07·08·16 · 저장 코드 제안 |

### 3.7 presentation

일회 가입 화면<br>
F-POL-04 · F-POL-09<br>
D-POL-02 · D-POL-03 · D-POL-07

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `presentation_id` PK | varchar(40) | N | 없음 | 목록 번호 | 04·09 |
| `flow_type` | varchar(32) | N | 없음 | PHONE 번호 가입, FIRST_LOGIN 이관 신규 첫 로그인. 기관 동의와 별개 | 04·09 |
| `flow_id` | varchar(40) | N | 없음 | Account 가입 절차 | 04·09 |
| `presented_at` | timestamptz | N | 없음 | 서버 제시 시각 | 04·09 |
| `expires_at` | timestamptz | N | 없음 | 30분 경계 | 04·09 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_presentation` | `PRIMARY KEY (presentation_id)` | 행 식별 | 공통 규격 5장 · 식별 설계안 |
| CHECK | `ck_presentation_flow_type` | `CHECK (flow_type IN ('PHONE', 'FIRST_LOGIN'))` | 허용된 코드만 사용 | D 02 · 구현 제안 |
| CHECK | `ck_presentation_expiry` | `CHECK (expires_at=presented_at+interval '30 minutes')` | 같은 행의 값·상태 일관성 | D 02 · 검사식 제안 |
| INDEX | `ix_presentation_expire` | `(expires_at)` | 유효 기간 경과 정리 | D 07 · 색인 제안 |

| 컬럼 | 저장 코드 | 한글 의미 | 근거 |
|---|---|---|---|
| flow_type | PHONE | 번호 인증 가입 | F 04·09 · 저장 코드 제안 |
| flow_type | FIRST_LOGIN | 이관첫로그인 | F 04·09 · 저장 코드 제안 |

### 3.8 presentation_item

제시 당시 버전별 항목<br>
F-POL-04 · F-POL-09<br>
D-POL-02 · D-POL-07

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `presentation_id` PK·FK | varchar(40) | N | 없음 | 목록 | 04·09 |
| `version_id` PK·FK | varchar(40) | N | 없음 | 당시 문서 | 04·09 |
| `tenant_id` | varchar(3) | Y | 없음 | 약관은 비움 | 04·09 |
| `item_code` PK | text | N | 없음 | 항목 키 | 04·09 |
| `is_required` | boolean | N | 없음 | 필수 여부 | 04·09 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_presentation_item` | `PRIMARY KEY (presentation_id,version_id,item_code)` | 행 식별 | 공통 규격 5장 · 식별 설계안 |
| CHECK | `ck_presentation_item_tenant_id` | `CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000')` | 지자체 001~999 | 공통 규격 1·7.1 |
| FK | `fk_presentation_item_presentation` | `FOREIGN KEY (presentation_id) REFERENCES presentation (presentation_id) ON DELETE RESTRICT` | 제시 · 삭제 제한 | D 02 · 관계 제안 |
| FK | `fk_presentation_item_document_version` | `FOREIGN KEY (version_id) REFERENCES document_version (version_id) ON DELETE RESTRICT` | 제시문서 · 삭제 제한 | D 02 · 관계 제안 |

### 3.9 consent_request

가입 단위 결과와 선도착 정리 표식<br>
F-POL-03 · F-POL-09 · F-POL-12 · F-POL-15<br>
D-POL-02 · D-POL-03 · D-POL-07

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `signup_request_id` PK | varchar(40) | N | 없음 | Account 가입 요청 | 03·09·12·15 |
| `account_id` | varchar(40) | N | 없음 | Account 회원 | 03·09·12·15 |
| `presentation_id` | varchar(40) | Y | 없음 | 최초 제시 목록 참조값, 정리 선도착 시 없음 | 09·12·15 |
| `input_hash` | varchar(64) | Y | 없음 | 최초 제출 검증값 | 09·12·15 |
| `status` | varchar(32) | N | 없음 | 처리 결과 | 03·09·12·15 |
| `agreed_at` | timestamptz | Y | 없음 | 기록 시각 | 03·09·12·15 |
| `cleared_at` | timestamptz | Y | 없음 | 정리 시각 | 09·12·15 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_consent_request` | `PRIMARY KEY (signup_request_id)` | 행 식별 | 공통 규격 5장 · 식별 설계안 |
| CHECK | `ck_consent_request_status` | `CHECK (status IN ('RECORDED', 'CLEARED'))` | 허용된 코드만 사용 | D 02 · 구현 제안 |
| CHECK | `ck_consent_request_state` | `CHECK ((status='CLEARED')=(cleared_at IS NOT NULL) AND (status<>'RECORDED' OR (agreed_at IS NOT NULL AND presentation_id IS NOT NULL AND input_hash IS NOT NULL)))` | 같은 행의 값·상태 일관성 | D 02 · 검사식 제안 |
| INDEX | `ix_consent_request_member` | `(account_id,agreed_at DESC)` | 본인 동의 조회 | D 02 · 색인 제안 |

| 컬럼 | 저장 코드 | 한글 의미 | 근거 |
|---|---|---|---|
| status | RECORDED | 기록됨 | F 03·09·12·15 · 저장 코드 제안 |
| status | CLEARED | 정리됨 | F 03·09·12·15 · 저장 코드 제안 |

### 3.10 consent_choice

회원이 제출한 버전별 선택<br>
F-POL-03 · F-POL-09 · F-POL-12 · F-POL-15<br>
D-POL-02 · D-POL-07

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `signup_request_id` PK·FK | varchar(40) | N | 없음 | 가입 요청 | 03·09·12·15 |
| `version_id` PK·FK | varchar(40) | N | 없음 | 동의 당시 원문 | 03·09·12·15 |
| `tenant_id` | varchar(3) | Y | 없음 | 지역 문서에만 기록 | 03·09·12·15 |
| `item_code` PK | text | N | 없음 | 제시된 항목 | 03·09·12·15 |
| `is_agreed` | boolean | N | 없음 | 선택값 | 03·09·12·15 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_consent_choice` | `PRIMARY KEY (signup_request_id,version_id,item_code)` | 행 식별 | 공통 규격 5장 · 식별 설계안 |
| CHECK | `ck_consent_choice_tenant_id` | `CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000')` | 지자체 001~999 | 공통 규격 1·7.1 |
| FK | `fk_consent_choice_consent_request` | `FOREIGN KEY (signup_request_id) REFERENCES consent_request (signup_request_id) ON DELETE RESTRICT` | 제출 · 삭제 제한 | D 02 · 관계 제안 |
| FK | `fk_consent_choice_document_version` | `FOREIGN KEY (version_id) REFERENCES document_version (version_id) ON DELETE RESTRICT` | 동의버전 · 삭제 제한 | D 02 · 관계 제안 |

### 3.11 withdrawal_cleanup

탈퇴 후 처리 단위<br>
F-POL-15<br>
D-POL-02

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `withdrawal_id` PK | varchar(40) | N | 없음 | EV-ACC-04 요청 | 15 |
| `account_id` | varchar(40) | Y | 없음 | 정리 대상, 파기 후 비움 | 15 |
| `confirmed_at` | timestamptz | N | 없음 | 탈퇴 확정 | 15 |
| `status` | varchar(32) | N | 없음 | 증빙 상태 | 15 |
| `retention_basis` | text | Y | 없음 | 보존 승인 근거 | 15 |
| `expires_at` | timestamptz | Y | 없음 | 승인된 보존 만료 | 15 |
| `purged_at` | timestamptz | Y | 없음 | 파기 완료 | 15 |
| `block_key` | varchar(64) | N | 없음 | 회원 번호별 지연 동의 차단 대조값(보존 범위 제안) | 15 |
| `purged_count` | integer | Y | 없음 | 증빙 파기 건수, 승인된 파기 단위별 집계 | 15 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_withdrawal_cleanup` | `PRIMARY KEY (withdrawal_id)` | 행 식별 | 공통 규격 5장 · 식별 설계안 |
| CHECK | `ck_withdrawal_cleanup_status` | `CHECK (status IN ('SEPARATED', 'PURGED'))` | 허용된 코드만 사용 | D 02 · 구현 제안 |
| CHECK | `ck_withdrawal_cleanup_retention` | `CHECK ((status='PURGED')=(purged_at IS NOT NULL) AND (status<>'SEPARATED' OR (retention_basis IS NOT NULL AND expires_at IS NOT NULL)))` | 같은 행의 값·상태 일관성 | D 02 · 검사식 제안 |
| INDEX | `ix_withdrawal_cleanup_expiry` | `(expires_at) WHERE status='SEPARATED'` | 승인 기간 만료 점검 | D 02 · 색인 제안 |
| CHECK | `ck_withdrawal_cleanup_purged_count_range` | `CHECK (purged_count >= 0)` | 음수 차단 | D 02 · 구현 제안 |
| CHECK | `ck_withdrawal_cleanup_purge` | `CHECK ((status='PURGED')=(purged_count IS NOT NULL) AND (status='PURGED')=(account_id IS NULL))` | 같은 행의 값·상태 일관성 | D 02 · 구현 제안 |
| UNIQUE | `uq_withdrawal_cleanup_block` | `UNIQUE (block_key)` | 탈퇴한 동일 회원의 새 동의 차단 | D 02 · F-POL-15 |

| 컬럼 | 저장 코드 | 한글 의미 | 근거 |
|---|---|---|---|
| status | SEPARATED | 분리보관중 | F 15 · 저장 코드 제안 |
| status | PURGED | 파기완료 | F 15 · 저장 코드 제안 |

### 3.12 retained_evidence

분리 보관 승인된 최소 증빙<br>
F-POL-15<br>
D-POL-02

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `withdrawal_id` PK·FK | varchar(40) | N | 없음 | 탈퇴 처리 | 15 |
| `evidence_no` PK | bigint | N | 없음 | 증빙 순번 | 15 |
| `tenant_id` | varchar(3) | Y | 없음 | 지역 자료 범위 | 15 |
| `evidence_cipher` | bytea | N | 없음 | 접근을 제한하는 증빙 암호문 | 15 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_retained_evidence` | `PRIMARY KEY (withdrawal_id,evidence_no)` | 행 식별 | 공통 규격 5장 · 식별 설계안 |
| CHECK | `ck_retained_evidence_evidence_no_range` | `CHECK (evidence_no BETWEEN 0 AND 9007199254740991)` | 음수 차단 및 JSON 안전 범위 | 공통 규격 1·7.1 |
| CHECK | `ck_retained_evidence_tenant_id` | `CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000')` | 지자체 001~999 | 공통 규격 1·7.1 |
| FK | `fk_retained_evidence_withdrawal_cleanup` | `FOREIGN KEY (withdrawal_id) REFERENCES withdrawal_cleanup (withdrawal_id) ON DELETE RESTRICT` | 증빙 · 삭제 제한 | D 02 · 관계 제안 |

### 3.13 audit_receipt

EV-POL-02 대조 근거 제안<br>
F-POL-05 · F-POL-07 · F-POL-08 · F-POL-16<br>
D-POL-05 · D-POL-17

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `event_id` PK | uuid | N | 없음 | 최초 봉투 | 05·06·07·08·16 |
| `tenant_id` | varchar(3) | Y | 없음 | 관할 | 05·06·07·08·16 |
| `audit_type` | varchar(20) | N | 없음 | CHANGE 변경, ACCESS_DENIED 접근 거부 | 05·06·07·08 |
| `change_id` FK | varchar(40) | Y | 없음 | 변경이면 같은 관할의 원장 번호 필수, 접근 거부면 NULL | 05·06·07·08 |
| `confirmed_at` | timestamptz | Y | 없음 | 인프라 수집 확인 | 05·06·07·08·16 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_audit_receipt` | `PRIMARY KEY (event_id)` | 행 식별 | F-POL-05·07·08 · 감사 수집 제안 |
| CHECK | `ck_audit_receipt_tenant_id` | `CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000')` | 지자체 001~999 | F-POL-05·07·08 · 감사 수집 제안 |
| CHECK | `ck_audit_receipt_type` | `CHECK ((audit_type='CHANGE' AND change_id IS NOT NULL) OR (audit_type='ACCESS_DENIED' AND change_id IS NULL))` | trg_audit_change가 관할도 대조 | D-POL-21 |
| FK | `fk_audit_receipt_policy_change` | `FOREIGN KEY (change_id) REFERENCES policy_change (change_id) ON DELETE RESTRICT` | 감사 · 삭제 제한 | F-POL-05·07·08 · 감사 수집 제안 |
| INDEX | `ix_audit_receipt_pending` | `(created_at) WHERE confirmed_at IS NULL` | 발신 측 누락 대조 | D-POL-21 · F-POL-05·07·08 · EV-POL-02 · 제안 |

### 3.14 reservation_scope

예약 교체 후에도 유지되는 관할 원본(제안)<br>
F-POL-05 · F-POL-07 · F-POL-08 · F-POL-16<br>
D-POL-17 · D-POL-20

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `reservation_id` PK | varchar(40) | N | 없음 | Policy 전역 예약 번호 | 05·07·08·16 |
| `tenant_id` FK | varchar(3) | Y | 없음 | 플랫폼 약관만 비움 | 05·07·08·16 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_reservation_scope` | `PRIMARY KEY (reservation_id)` | 행 식별 | 공통 규격 5장 · 식별 설계안 |
| CHECK | `ck_reservation_scope_tenant_id` | `CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000')` | 지자체 001~999 | 공통 규격 1·7.1 |
| FK | `fk_reservation_scope_tenant_snapshot` | `FOREIGN KEY (tenant_id) REFERENCES tenant_snapshot (tenant_id) ON DELETE RESTRICT` | 관할고정 · 삭제 제한 | D 17 · 관계 제안 |

### 3.15 policy_import

지자체 단위로 수신한 기관별 요금·상품 자료와 관리자 확정 근거<br>
F-POL-10 · F-POL-17 · F-POL-18<br>
D-POL-22 · D-POL-23

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `tenant_id` PK FK | varchar(3) | N | 없음 | 대상 지자체 | 10·17·18 |
| `source_revision` PK | bigint | N | 없음 | 지역 전체 원본 차수 | 10·17·18 |
| `ready_applied_no` | bigint | N | 없음 | 수집 시점의 준비 적용 번호 | 10·17·18 |
| `sources` | jsonb | N | 없음 | 기관별 원본 참조·변환 후보·확인 항목 | 10·17·18 |
| `base_version_id` FK | varchar(40) | Y | 없음 | 확정 직전 기준 정책 버전 | 10·17·18 |
| `base_change_no` | bigint | Y | 없음 | 비교한 최신 변경 순서 | 10·17·18 |
| `reviews` | jsonb | Y | 없음 | 항목별 관리자 선택과 사유 | 10·17·18 |
| `confirmed_by` | varchar(40) | Y | 없음 | 확정한 관할 관리자 계정 번호 | 10·17·18 |
| `confirmed_at` | timestamptz | Y | 없음 | 확정 시각과 즉시 시행 시각 | 10·17·18 |
| `confirmed_version_id` FK | varchar(40) | Y | 없음 | 확정으로 생성한 정책 버전 | 10·17·18 |
| `created_at` | timestamptz | N | now() | 접수 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_policy_import` | `PRIMARY KEY (tenant_id,source_revision)` | 한 지역의 한 차수는 한 번만 수신 | D 22·23 |
| FK | `fk_policy_import_tenant_snapshot` | `FOREIGN KEY (tenant_id) REFERENCES tenant_snapshot (tenant_id) ON DELETE RESTRICT` | 자체 지역 사본 | D 22·23 |
| FK | `fk_policy_import_document_version_base` | `FOREIGN KEY (tenant_id,base_version_id) REFERENCES document_version (tenant_id,version_id) ON DELETE RESTRICT` | 같은 지역 기준 버전 | D 22·23 |
| FK | `fk_policy_import_document_version` | `FOREIGN KEY (tenant_id,confirmed_version_id) REFERENCES document_version (tenant_id,version_id) ON DELETE RESTRICT` | 같은 지역 확정 버전 | D 22·23 |
| UNIQUE | `uq_policy_import_confirmed` | `UNIQUE (confirmed_version_id)` | 서로 다른 원본 차수가 한 시행 버전을 공유하지 않음 | D 22·23 |
| CHECK | `ck_policy_import_tenant_id` | `CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id<>'000')` | 지역 001~999 | D 22·23 |
| CHECK | `ck_policy_import_order` | `CHECK (source_revision BETWEEN 1 AND 9007199254740991 AND ready_applied_no BETWEEN 1 AND 9007199254740991 AND base_change_no BETWEEN 1 AND 9007199254740990)` | 순서·적용 번호 범위 | D 22·23 |
| CHECK | `ck_policy_import_sources` | `CHECK (jsonb_typeof(sources)='array' AND jsonb_array_length(sources)>0)` | 기관 자료가 하나 이상 | D 22·23 |
| CHECK | `ck_policy_import_confirmation` | `CHECK (num_nonnulls(base_version_id,base_change_no,reviews,confirmed_by,confirmed_at,confirmed_version_id) IN (0,6) AND btrim(confirmed_by)<>'' AND base_version_id<>confirmed_version_id AND jsonb_typeof(reviews)='array')` | 검토 중과 확정 근거 일괄 저장 | D 22·23 |

- 기관별 후보·예외는 [API-POL-20](Policy_API명세서.md#api-pol-20)의 sources, 확인 근거는 [API-POL-22](Policy_API명세서.md#api-pol-22)의 reviews와 대응한다. `sources[].rule.monthlyOperatingHours`가 없으면 미제공·변환 불가 사유를 `issues`에 보관한다. 확인된 연중 24시간 운영은 빈 배열로 구별한다. 확정된 상품은 `pass_product`, 요금·환불·월별 운영시간·휴무는 `operating_rule`에서 관리한다.
- 복합 PK 역순 탐색으로 최신 한 건만 선택한다. latest_policy_import는 행 없음(MISSING), 최신 미확정(PENDING), 최신 확정(CONFIRMED)을 구분한다. 검토 중에는 확정 근거 여섯 칸을 모두 비운다.
- 접수·확정·일반 변경은 같은 지자체 원장 잠금을 사용한다. 지역·권한 검증과 F-TNT-14의 최신 판정은 서비스가 담당한다. 확정은 이전 버전 전환, 새 버전·상품·원장 저장, 초안 확정 근거 연결, 감사·배포 발행 대기까지 한 트랜잭션이다. 하나라도 실패하면 전부 취소한다.

### 3.16 withdrawal_block

탈퇴 확정 회원 동의 차단 · F-POL-15 탈퇴 회원 이력 정리와 만료 파기 · D-POL-02

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `withdrawal_id` PK | varchar(40) | N | 없음 | EV-ACC-04 탈퇴 요청 번호 | 15 |
| `block_key` | varchar(64) | N | 없음 | 회원 번호 단방향 대조값 (UNIQUE) | 03·09·12·15 |
| `confirmed_at` | timestamptz | N | 없음 | Account 최초 탈퇴 확정 시각 | 15 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_withdrawal_block` | `PRIMARY KEY (withdrawal_id)` | 탈퇴 요청당 한 건 | D-POL-02 · F-POL-15 |
| UNIQUE | `uq_withdrawal_block_member` | `UNIQUE (block_key)` | 회원별 중복 방지 | D-POL-02 · F-POL-15 |

회원 번호는 저장하지 않고 기존 `member_guard_key`로 대조한다. 신청이 없어도 차단하고 증빙 처리와 독립적이므로 물리 FK는 없다. `consent_blocked`는 차단과 기존 정리 양쪽을 확인한다. `protect_blocked_consent`는 차단 회원의 신청·선택 변경과 기존 정리 트리거를 통한 삭제를 막는다.

## 4. 다른 서비스의 사본

| 저장 위치 | 원본·ID | 수신·초기 조회 | 비교 기준 | 복구 |
|---|---|---|---|---|
| tenant_snapshot | Tenant 이름·상태 | EV-TNT-01·02·03, F-TNT-14·15 | 정보·최신·적용 번호 분리, READY 적용 때만 이관 열림 | F-POL-16 일일 및 이상 대조 |
| policy_import | 지역 integration의 기관·시스템·자료 참조와 전체 차수 | API-POL-20(제안) | 같은 지자체의 최신 원본 차수 | 응답 유실은 같은 키, 정정은 새 차수 전체 수신. 관리자 번호는 account 논리 참조 |
| consent_request / withdrawal_block / withdrawal_cleanup | Account 회원·가입·탈퇴 번호 | F-POL-09, EV-ACC-01·04 | 회원과 요청 번호 | 먼저 정리된 요청은 재생성 금지 |
| notice_dispatch | Notification 처리 완료 | EV-NTF-01 정책 공지 처리 회신 | 예약·버전·순서·작업 | 미확인 건만 같은 키로 재시도 |
| audit_receipt | 인프라 감사 수집처 | EV-POL-02 | 이벤트 ID와 확인 시각 | 미확인 재시도와 일일 대조, 보관·연결 제안 |

## 5. 공통 테이블

[공통 규격 10장](../공통_API·DB규격.md#10-공통-테이블)에 따른 서비스별 독립 테이블이다. 쓰기 성공과 같은 트랜잭션에 넣는다.

| 테이블 | 사용 | 적용 업무 |
|---|---|---|
| outbox_event | 사용 | EV-POL-01·03 버전, EV-POL-02 감사, EV-POL-04 게시 작업 |
| processed_event | 사용 | 동일 이벤트 ID 차단. 다른 봉투로 재전송된 건은 업무 키와 버전도 검사 |
| idempotency_key | 사용 | 고유 업무 키가 없는 변경의 확정 응답만 보관. 인증 비밀과 일회 비밀번호는 저장 금지 |

| 수신 또는 변경 | 중복·순서 판정 키 | 재처리 기준 |
|---|---|---|
| EV-TNT-01·02·03 | tenant_snapshot의 정보·최신·적용 번호 | 신규 정책은 최초 버전 키, 종료는 실제 적용 기준 |
| EV-ACC-01·04 | 가입 요청 키와 withdrawal_id·block_key | 정리 선도착 및 다른 신청 번호의 지연 재생성 차단 |
| F-POL-09 | signup_request_id·회원·입력 대조값 | 일치하는 결과만 복구 |
| EV-NTF-01 정책 공지 처리 회신 | notice_dispatch 예약·버전·순서·작업 | 미완료 건만 재전송 |
| F-POL-17·18 | idempotency_key와 지자체·원본 차수 | 확정 응답 재사용. 초기 접수 시각과 최초 확정 버전 고정. 변경된 내용에 같은 키 사용 금지 |

## 6. 보존과 삭제

| 대상 | 보존 기준 | 만료·탈퇴·철거 처리 | 근거 |
|---|---|---|---|
| 원문·운영 조건·상품·예약·대조 원장 · document_version, operating_rule, pass_product, policy_change, reservation_scope, tenant_snapshot | 버전 이력 유지 | 새 버전과 취소를 기록하며 당시 거래 원문은 보존 | D-POL-04·06·17 |
| 제시 목록 · presentation, presentation_item | 제시 후 30분 미만 유효 | 미확정 처리 대조 뒤 항목부터 삭제. 동의 원문 참조 유지 | D-POL-07 |
| withdrawal_block | 대조값 보호 방법·기한 협의 필요 | 회원 단위 차단 전용. 원본 신청과 선택은 그대로 두고 만료 조회에서도 제외 | F-POL-15 |
| presentation_item / presentation | 제시 30분, 진행 중 잠금 제외 | 잠금 후 항목부터 삭제. 기존 승인은 요청과 선택으로 대조 | D-POL-07 |
| consent_choice / consent_request | 미완료 신청 정리 또는 탈퇴 후 승인 기준 | 차단 후에는 늦은 정리 요청도 원본을 변경하지 않는다. 증빙 분리·파기는 승인 전 보류 | D-POL-02 · F-POL-12·15 |
| retained_evidence / withdrawal_cleanup | 승인 근거별 만료(확인 필요) | 기존 표식 대조 및 만료 건수 조회만 한다. 증빙 복사·분리·파기와 완료 처리는 보류 | F-POL-15 |
| reservation_scope / notice_dispatch | 버전·회신 대조 기간 | 완료 전 삭제 금지. 해당 버전이 남아 있으면 예약 범위도 유지 | D-POL-17·20 |
| outbox_event / processed_event / idempotency_key | 공통 규격 10장 기한은 제안 | 처리 중 행 제외. 재수신 시 업무 키·버전·폐쇄 여부를 다시 검사한다. 확정 응답에서 비밀·단기 자격 제외 | 공통 규격 10장 |
| policy_import | 기관별 승인 기한과 감사 보존 기준은 협의 | 운영 종료 시 검토 중단. 기한 경과 시 원본 접근 차단 후 승인 기준에 따라 정리한다. 확정된 정책·상품 원장은 독립 보존한다 | D 22·23 |
| audit_receipt | 수집 확인과 장애 대조가 끝날 때까지 | 감사 원본은 통합 수집처. 미회신 재전송과 누락 대조 후 승인 기한에 따라 정리 | EV-POL-02 |
| withdrawal_block.block_key / withdrawal_cleanup.block_key | 재수신 차단에 승인된 기간까지(제안) | 파기 후 계정 번호를 비우고 단방향 대조값만 유지한다. 이 값도 보호 대상이다. 삭제 뒤 원본 검증 없이 이전 회원 신청을 허용하지 않는다. | F-POL-15 |
| 공통 | 전송 후 7일 · 수신 후 30일 · 멱등 키 24시간 모두 제안 | 만료 배치. 미전송 또는 미해결 건 제외 | 공통 규격 10장 |

## 7. 미정 및 협의 제안

| 검토 사항 | 영향 범위 | 협의 대상 | 시점 |
|---|---|---|---|
| [제안] 기관별 변환표·원문 제공 범위 및 보존·파기 기한 | policy_import | integration·기존 운영기관·운영 담당 | 원본 수신 전 |
| [제안] 일반·불리한 변경의 7일·30일 고지 초안 및 상품 종류 사전 | 변경 예약·상품 | 운영·Billing | 정책 입력 전 |
| [제안] 동의 증빙 보존 기간 및 감사 보관 | retained_evidence, audit_receipt | 개인정보 담당·인프라 | 운영 전 |
| [제안] 회원 대조값 보존 기한과 보호 방식, 감사 대조 결과 전달 방식 | withdrawal_block, withdrawal_cleanup, audit_receipt | 개인정보·인프라 | 파기 정책 확정 전 |
