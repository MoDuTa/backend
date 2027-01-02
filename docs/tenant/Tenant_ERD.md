# Tenant ERD

- 담당 · 한일 / 중앙 `central_tenant` / 전용 계정 `central_tenant_app` (인프라에서 권한 구성)
- 기준 · [Tenant 기능명세서](./Tenant_기능명세서.md) · `832abea` 및 이번 연동 합의 / [공통 규격](../공통_API·DB규격.md) / [공통 설계](../공통_설계문서.md)
- [실행 SQL](Tenant_ERD.sql) · 원문 미정 사항과 물리 구현 선택은 검토안이다.

## 1. 전체 그림

실선은 부모 PK 전체가 자식 PK에 포함되는 식별 관계다. 점선은 비식별 관계다. 다른 서비스 ID는 논리 참조로 둔다. 공통 테이블은 5장에서 설명한다.

```mermaid
erDiagram
    tenant {
        varchar tenant_id PK, FK
        varchar current_deployment_job_id FK
    }
    infrastructure_job |o..o| tenant : "현재배포"
    infrastructure_job {
        varchar job_id PK
        varchar tenant_id FK
    }
    tenant ||..|{ infrastructure_job : "소속"
    activation_request {
        varchar request_id PK
        varchar tenant_id FK
    }
    tenant ||..o{ activation_request : "제출"
    status_reservation {
        varchar tenant_id PK, FK
        bigint reservation_no PK
        bigint previous_reservation_no FK
    }
    tenant ||--o{ status_reservation : "예약"
    status_reservation |o..o| status_reservation : "교체대상"
    operation_history {
        bigint history_id PK
        varchar tenant_id FK
        varchar request_id FK
        bigint reservation_no FK
        varchar job_id FK
    }
    tenant ||..|{ operation_history : "감사"
    activation_request |o..|{ operation_history : "심사"
    status_reservation |o..|{ operation_history : "예약기록"
    infrastructure_job |o..|{ operation_history : "작업기록"
    operation_change_detail {
        bigint history_id PK, FK
        varchar tenant_id FK
        varchar field_code PK
    }
    operation_history ||--o{ operation_change_detail : "항목"
    status_history {
        bigint history_id PK, FK
        varchar tenant_id FK
        bigint applied_no FK
        bigint previous_applied_no FK
    }
    operation_history ||--o| status_history : "적용근거"
    status_history |o..o| status_history : "직전적용"
    status_delivery_ack {
        varchar tenant_id PK, FK
        bigint change_no PK, FK
    }
    operation_history ||..o| status_delivery_ack : "전파"
    decommission_check_history {
        bigint check_id PK
        varchar tenant_id FK
        varchar job_id FK
        bigint end_applied_no FK
    }
    tenant ||..o{ decommission_check_history : "사전확인"
    infrastructure_job |o..o{ decommission_check_history : "철거근거"
    status_history |o..o{ decommission_check_history : "종료적용근거"
    pending_preparation {
        varchar tenant_id PK, FK
    }
    tenant ||--o| pending_preparation : "보류"
    tenant_counter {
        integer counter_id PK
    }
    deployment_cancel_request {
        uuid request_event_id PK
        varchar job_id FK
    }
    infrastructure_job ||..o{ deployment_cancel_request : "대상 배포 작업"
    rental_handover_check {
        bigint history_id PK, FK
        varchar tenant_id UK
        bigint end_applied_no UK
    }
    status_history ||--o| rental_handover_check : "중앙 인수 검증 확인"
    gateway_evidence {
        bigint gateway_check_id PK
        bigint history_id FK
    }
    status_history ||..o{ gateway_evidence : "실제 종료 적용 이력"
    teardown_approval {
        bigint approval_id PK
        varchar job_id FK
        bigint gateway_check_id FK
    }
    infrastructure_job ||..o{ teardown_approval : "동일 종료 건의 철거 작업"
    gateway_evidence ||..o| teardown_approval : "승인한 검증 증빙"
```

### 관계와 선택성

정방향은 부모 한 건에 대한 자식 수다. 최소 한 건인 경우 생성 트랜잭션이 책임진다. 복합 FK의 선택 컬럼이 NULL이면 링크가 없다. 모든 물리 FK의 삭제 규칙은 RESTRICT다.

| 부모 | 자식 | 정방향 | 역방향 | 형태 | 자식 → 부모 | 목적 |
|---|---|---|---|---|---|---|
| infrastructure_job | tenant | 0..1 | 0..1 | 비식별 | `tenant_id,current_deployment_job_id` → `tenant_id,job_id` | 현재배포 |
| tenant | infrastructure_job | 1..N | 1 | 비식별 | `tenant_id` → `tenant_id` | 소속 |
| tenant | activation_request | 0..N | 1 | 비식별 | `tenant_id` → `tenant_id` | 제출 |
| tenant | status_reservation | 0..N | 1 | 식별 | `tenant_id` → `tenant_id` | 예약 |
| status_reservation | status_reservation | 0..1 | 0..1 | 비식별 | `tenant_id,previous_reservation_no` → `tenant_id,reservation_no` | 교체대상 |
| tenant | operation_history | 1..N | 1 | 비식별 | `tenant_id` → `tenant_id` | 감사 |
| activation_request | operation_history | 1..N | 0..1 | 비식별 | `tenant_id,request_id` → `tenant_id,request_id` | 심사 |
| status_reservation | operation_history | 1..N | 0..1 | 비식별 | `tenant_id,reservation_no` → `tenant_id,reservation_no` | 예약기록 |
| infrastructure_job | operation_history | 1..N | 0..1 | 비식별 | `tenant_id,job_id` → `tenant_id,job_id` | 작업기록 |
| operation_history | operation_change_detail | 0..N | 1 | 식별 | `tenant_id,history_id` → `tenant_id,history_id` | 항목 |
| operation_history | status_history | 0..1 | 1 | 식별 | `tenant_id,history_id,applied_no` → `tenant_id,history_id,change_no` | 적용근거 |
| status_history | status_history | 0..1 | 0..1 | 비식별 | `tenant_id,previous_applied_no` → `tenant_id,applied_no` | 직전적용 |
| operation_history | status_delivery_ack | 0..1 | 1 | 비식별 | `tenant_id,change_no` → `tenant_id,change_no` | 전파 |
| tenant | decommission_check_history | 0..N | 1 | 비식별 | `tenant_id` → `tenant_id` | 사전확인 |
| infrastructure_job | decommission_check_history | 0..N | 0..1 | 비식별 | `tenant_id,job_id` → `tenant_id,job_id` | 철거근거 |
| status_history | decommission_check_history | 0..N | 0..1 | 비식별 | `tenant_id,end_applied_no` → `tenant_id,applied_no` | 계정 검증 시 실제 종료 건 필수 |
| tenant | pending_preparation | 0..1 | 1 | 식별 | `tenant_id` → `tenant_id` | 보류 |
| infrastructure_job | deployment_cancel_request | 0..N | 1 | 비식별 | job_id → job_id | 대상 배포 작업 |
| status_history | rental_handover_check | 0..1 | 1 | 식별 | history_id → history_id | 실제 종료 건별 최신 확인 |
| status_history | gateway_evidence | 0..N | 1 | 비식별 | history_id → history_id | 실제 종료 적용 이력 |
| infrastructure_job | teardown_approval | 0..N | 1 | 비식별 | job_id → job_id | 동일 종료 건의 철거 작업 |
| gateway_evidence | teardown_approval | 0..1 | 1 | 비식별 | gateway_check_id → gateway_check_id | 승인한 검증 증빙 |

## 2. 테이블 목록

| 테이블 | 한 행의 뜻 | 명세 0.2 또는 보조 업무 | 스키마 | 예상 건수 산정 근거 |
|---|---|---|---|---|
| `tenant` | 번호별 현재 원본 | 지자체·대표계정발급 | central_tenant | 누적 등록 건수, 최대 999 |
| `infrastructure_job` | 배포·철거 시도별 원본 | 지역서비스배포 | central_tenant | 최초 배포 + 재작업 + 철거 |
| `activation_request` | 제출을 통과한 활성화·재개 요청 | 활성화·재개요청 | central_tenant | 제출 누계 |
| `status_reservation` | 중지·종료 예정의 한 세대 | 운영변경예정 | central_tenant | 최초 예약 + 교체 건수 |
| `operation_history` | 감사 작업 한 건 | 작업이력·공문 | central_tenant | 수행 작업 누계 |
| `operation_change_detail` | 기본 정보 변경 항목 한 건 | 작업이력 | central_tenant | 수정 작업별 1~3개 |
| `status_history` | 실제 전이 한 건 | 적용이력 | central_tenant | 등록과 실제 전이 누계 |
| `status_delivery_ack` | 지역 Rental 저장 확인 한 건 | 사본저장확인 | central_tenant | 확인 대상 변경 수 |
| `decommission_check_history` | 철거 검증 항목별 시도와 계정 인수·명단 대조 요약, 이관 결과 증빙 참조 | 지역서비스배포 | central_tenant | 지역별 검증 횟수 |
| `pending_preparation` | 배포 완료보다 먼저 온 EV-ACC-07 보류 | 대표계정발급 | central_tenant | 선도착 지역 수 |
| `tenant_counter` | 번호를 발급하는 잠금 행 | 지자체번호 | central_tenant | 고정 1행 |
| `deployment_cancel_request` | 배포 중단 요청과 최초 결과 | F-TNT-19 운영 중지·종료 예정 적용 | central_tenant | 중단 요청 번호당 한 행 |
| `rental_handover_check` | 중앙 rental 인수 검증 확인 | F-TNT-12 정리 확인 | central_tenant | 실제 종료 이력당 한 행 |
| `gateway_evidence` | Gateway 검증과 무효화 | F-TNT-12 정리 확인 | central_tenant | 종료 건별 증빙 번호당 한 행 |
| `teardown_approval` | 철거 승인 이력 | F-TNT-12 정리 확인 | central_tenant | 최초 승인 + 재승인 |

### 기능별 연결

| 기능 | 이름 | 데이터 연결 |
|---|---|---|
| [F-TNT-01](Tenant_기능명세서.md#f-tnt-01--지자체-등록) | 지자체 등록 | tenant, infrastructure_job, operation_history, status_history, tenant_counter |
| [F-TNT-03](Tenant_기능명세서.md#f-tnt-03--활성화재개-요청) | 활성화·재개 요청 | tenant, activation_request, operation_history |
| [F-TNT-04](Tenant_기능명세서.md#f-tnt-04--활성화재개-요청-처리) | 활성화·재개 요청 처리 | tenant, activation_request, operation_history, status_history |
| [F-TNT-05](Tenant_기능명세서.md#f-tnt-05--운영-중지-예정-관리) | 운영 중지 예정 관리 | tenant, status_reservation, operation_history |
| [F-TNT-06](Tenant_기능명세서.md#f-tnt-06--운영-종료-예정-관리) | 운영 종료 예정 관리 | tenant, status_reservation, operation_history |
| [F-TNT-07](Tenant_기능명세서.md#f-tnt-07--지자체-정보-수정) | 지자체 정보 수정 | tenant, operation_history, operation_change_detail |
| [F-TNT-08](Tenant_기능명세서.md#f-tnt-08--지자체-목록상세관리자) | 지자체 목록·상세(관리자) | tenant, infrastructure_job, activation_request, status_reservation, operation_history, operation_change_detail |
| [F-TNT-09](Tenant_기능명세서.md#f-tnt-09--활성화재개-요청-목록상세) | 활성화·재개 요청 목록·상세 | activation_request |
| [F-TNT-10](Tenant_기능명세서.md#f-tnt-10--지자체-선택-목록지도용-목록) | 지자체 선택 목록·지도용 목록 | tenant |
| [F-TNT-11](Tenant_기능명세서.md#f-tnt-11--준비-전환) | 준비 전환 | tenant, operation_history, status_history, pending_preparation |
| [F-TNT-12](Tenant_기능명세서.md#f-tnt-12--정리-확인) | 정리 확인 | tenant, infrastructure_job, operation_history, status_history, decommission_check_history, rental_handover_check, gateway_evidence, teardown_approval |
| [F-TNT-13](Tenant_기능명세서.md#f-tnt-13--redis-지자체-상태-갱신복구) | Redis 지자체 상태 갱신·복구 | tenant |
| [F-TNT-14](Tenant_기능명세서.md#f-tnt-14--지자체-최신-상태-확인) | 지자체 최신 상태 확인 | tenant, status_reservation, status_history |
| [F-TNT-15](Tenant_기능명세서.md#f-tnt-15--지자체-기본-정보-목록-조회) | 지자체 기본 정보 목록 조회 | tenant, infrastructure_job, operation_history, decommission_check_history |
| [F-TNT-16](Tenant_기능명세서.md#f-tnt-16--지자체-master-계정-발급) | 지자체 MASTER 계정 발급 | tenant, infrastructure_job, operation_history |
| [F-TNT-17](Tenant_기능명세서.md#f-tnt-17--지역-서비스-배포-결과-반영) | 지역 서비스 배포 결과 반영 | tenant, infrastructure_job, operation_history, pending_preparation |
| [F-TNT-18](Tenant_기능명세서.md#f-tnt-18--실제-상태-변경-이력-제공) | 실제 상태 변경 이력 제공 | status_history |
| [F-TNT-19](Tenant_기능명세서.md#f-tnt-19--운영-중지종료-예정-적용) | 운영 중지·종료 예정 적용 | tenant, infrastructure_job, activation_request, status_reservation, operation_history, status_history, status_delivery_ack, deployment_cancel_request |
| [F-TNT-20](Tenant_기능명세서.md#f-tnt-20--지역-대여-사본-저장-확인) | 지역 대여 사본 저장 확인 | operation_history, status_delivery_ack |

## 3. 테이블 정의

¹ 숫자는 F-TNT- 접미사로 해당 데이터의 생성·조회·검증 범위다. ² D는 D-TNT- 접미사다. 결정은 업무 근거이며 물리 제약과 인덱스는 설계안이다. 생성·갱신 시각은 공통 규격 5장, 타입은 7.1을 따른다. 내부 이력 순번은 IDENTITY가 발급한다. 업데이트 시 공통 트리거가 updated_at을 기록한다.
등록은 allocate_tenant_id()와 첫 작업·이력·발행 기록을 함께 커밋한다. 899 경보는 제안이다. F-TNT-16은 기준 버전과 현재 배포 성공을 대조한다. F-TNT-19는 지자체 잠금 후 유효 예약을 APPLIED로 갱신하고 APPLY·적용 이력·현재 상태·발행 기록을 함께 확정한다. F-TNT-12는 지도 변화가 있을 때만 CLEANUP 번호를 부여한다. `cutoffs_verified(area)`는 운영 종료·정리 완료된 지자체의 `MILEAGE / MILEAGE`와 `STATISTICS / RENTAL`에서 각각 가장 큰 `check_id`의 행을 확인한다. 두 행이 모두 `PASS`이고 각 `deadline_on`이 실제 정리 완료일(KST)과 일치할 때만 참이다(D-TNT-51). 전체 철거 승인은 별도다.

### 3.1 tenant

번호별 현재 원본<br>
F-TNT-01 · F-TNT-03 · F-TNT-04 · F-TNT-05 · F-TNT-06 · F-TNT-07 · F-TNT-08 · F-TNT-10 · F-TNT-11 · F-TNT-12 · F-TNT-13 · F-TNT-14 · F-TNT-15 · F-TNT-16 · F-TNT-17 · F-TNT-19<br>
D-TNT-02 · D-TNT-03 · D-TNT-04 · D-TNT-05 · D-TNT-18 · D-TNT-28 · D-TNT-29 · D-TNT-30 · D-TNT-33 · D-TNT-36 · D-TNT-39

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `tenant_id` PK·FK | varchar(3) | N | 없음 | 내부 지자체 번호 | 01·03·04·05·06·07·08·10·11·12·13·14·15·16·17·19 |
| `tenant_name` | text | N | 없음 | 표시 이름 | 01·07·08·10·15 |
| `official_code` | text | N | 없음 | 공식 행정 코드, 앞자리 보존 | 01·07·08·10·15 |
| `south_latitude` | numeric(10,7) | N | 없음 | 남단 위도 | 01·07·08·10 |
| `west_longitude` | numeric(10,7) | N | 없음 | 서단 경도 | 01·07·08·10 |
| `north_latitude` | numeric(10,7) | N | 없음 | 북단 위도 | 01·07·08·10 |
| `east_longitude` | numeric(10,7) | N | 없음 | 동단 경도 | 01·07·08·10 |
| `operation_status` | varchar(32) | N | 없음 | 현재 운영 상태 | 01·03·04·05·06·07·08·10·11·12·13·14·15·16·17·19 |
| `status_reason` | text | Y | 없음 | 중지·종료 사유 | 04·05·06·08·19 |
| `status_actor_role` | varchar(32) | Y | 없음 | 중지·종료를 요청한 역할 | 05·06·08·19 |
| `termination_type` | varchar(32) | Y | 없음 | 준비 이력에 따른 종료 유형 | 01·06·08·10·12·13·14·19 |
| `ended_at` | timestamptz | Y | 없음 | 실제 종료 확정 시각 | 01·06·08·10·12·13·14·19 |
| `cleanup_completed_at` | timestamptz | Y | 없음 | 정리 완료 시각, 철거와 별개 | 01·06·08·10·12·13·14·19 |
| `deployment_status` | varchar(32) | N | 없음 | 현재 배포 결과 사본 | 01·08·12·16·17 |
| `current_deployment_job_id` FK | varchar(40) | Y | 없음 | 최초 배포 행 생성 후 같은 트랜잭션에서 연결 | 01·08·12·16·17 |
| `master_issuance_status` | varchar(32) | N | 없음 | 발급 확인 상태 | 01·08·11·16 |
| `version` | bigint | N | 1 | 상세 저장 충돌 감지 | 05·06·07·08·16 |
| `info_change_no` | bigint | N | 1 | 이름·코드·영역 전파 순서 | 01·07·15 |
| `latest_status_change_no` | bigint | N | 1 | 예약 포함 최신 변경 순서 | 01·04·05·06·11·12·13·14·19 |
| `applied_status_change_no` | bigint | N | 1 | 실제 적용한 변경 번호 | 01·04·05·06·11·12·13·14·19 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_tenant` | `PRIMARY KEY (tenant_id)` | 행 식별 | 공통 규격 5장 · 식별 설계안 |
| CHECK | `ck_tenant_tenant_id` | `CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000')` | 지자체 001~999 | 공통 규격 1·7.1 |
| CHECK | `ck_tenant_operation_status` | `CHECK (operation_status IN ('REGISTERED', 'READY', 'ACTIVE', 'PAUSED', 'ENDED'))` | 허용된 코드만 사용 | D 30 · 구현 제안 |
| CHECK | `ck_tenant_status_actor_role` | `CHECK (status_actor_role IN ('CENTRAL_MASTER', 'TENANT_MASTER'))` | 허용된 코드만 사용 | D 30 · 구현 제안 |
| CHECK | `ck_tenant_termination_type` | `CHECK (termination_type IN ('CANCEL_REGISTRATION', 'NORMAL'))` | 허용된 코드만 사용 | D 02 · 구현 제안 |
| CHECK | `ck_tenant_deployment_status` | `CHECK (deployment_status IN ('WAITING', 'FAILED', 'COMPLETED'))` | 허용된 코드만 사용 | D 33 · 구현 제안 |
| CHECK | `ck_tenant_master_issuance_status` | `CHECK (master_issuance_status IN ('NOT_ISSUED', 'UNKNOWN', 'ISSUED'))` | 허용된 코드만 사용 | D 36 · 구현 제안 |
| CHECK | `ck_tenant_version_range` | `CHECK (version BETWEEN 0 AND 9007199254740991)` | 음수 차단 및 JSON 안전 범위 | 공통 규격 1·7.1 |
| CHECK | `ck_tenant_info_change_no_range` | `CHECK (info_change_no BETWEEN 0 AND 9007199254740991)` | 음수 차단 및 JSON 안전 범위 | 공통 규격 1·7.1 |
| CHECK | `ck_tenant_latest_status_change_no_range` | `CHECK (latest_status_change_no BETWEEN 0 AND 9007199254740991)` | 음수 차단 및 JSON 안전 범위 | 공통 규격 1·7.1 |
| CHECK | `ck_tenant_applied_status_change_no_range` | `CHECK (applied_status_change_no BETWEEN 0 AND 9007199254740991)` | 음수 차단 및 JSON 안전 범위 | 공통 규격 1·7.1 |
| FK | `fk_tenant_infrastructure_job` | `FOREIGN KEY (tenant_id,current_deployment_job_id) REFERENCES infrastructure_job (tenant_id,job_id) ON DELETE RESTRICT` | 현재배포 · 삭제 제한 | D 02 · 관계 제안 |
| CHECK | `ck_tenant_bounds` | `CHECK (south_latitude >= -90 AND north_latitude <= 90 AND south_latitude < north_latitude AND west_longitude >= -180 AND east_longitude <= 180 AND west_longitude < east_longitude)` | 같은 행의 값·상태 일관성 | D 29 · 검사식 제안 |
| CHECK | `ck_tenant_identity` | `CHECK (btrim(tenant_name) <> '' AND btrim(official_code) <> '')` | 같은 행의 값·상태 일관성 | D 02 · 검사식 제안 |
| CHECK | `ck_tenant_reason` | `CHECK ((operation_status IN ('PAUSED','ENDED')) = (status_reason IS NOT NULL) AND (status_reason IS NULL) = (status_actor_role IS NULL))` | 같은 행의 값·상태 일관성 | D 02 · 검사식 제안 |
| CHECK | `ck_tenant_end` | `CHECK ((operation_status='ENDED')=(ended_at IS NOT NULL) AND (ended_at IS NULL)=(termination_type IS NULL) AND (cleanup_completed_at IS NULL OR (ended_at IS NOT NULL AND cleanup_completed_at>=ended_at)) AND (termination_type IS DISTINCT FROM 'CANCEL_REGISTRATION' OR cleanup_completed_at IS NOT NULL))` | 같은 행의 값·상태 일관성 | D 02 · 검사식 제안 |
| CHECK | `ck_tenant_order` | `CHECK (version>0 AND info_change_no>=1 AND latest_status_change_no>=applied_status_change_no AND applied_status_change_no>=1)` | 같은 행의 값·상태 일관성 | D 02 · 검사식 제안 |
| CHECK | `ck_tenant_ready` | `CHECK (operation_status NOT IN ('READY','ACTIVE','PAUSED') OR (deployment_status='COMPLETED' AND master_issuance_status='ISSUED'))` | 같은 행의 값·상태 일관성 | D 02 · 검사식 제안 |
| UNIQUE INDEX | `uq_tenant_name` | `(tenant_name) WHERE cleanup_completed_at IS NULL` | 정리 전 이름 중복 차단 | D 18 · 색인 제안 |
| UNIQUE INDEX | `uq_tenant_code` | `(official_code) WHERE cleanup_completed_at IS NULL` | 정리 전 공식 코드 중복 차단 | D 18 · 색인 제안 |
| CHECK | `ck_tenant_issue` | `CHECK (master_issuance_status='NOT_ISSUED' OR operation_status='ENDED' OR deployment_status='COMPLETED')` | 같은 행의 값·상태 일관성 | D 05·36 |

| 컬럼 | 저장 코드 | 한글 의미 | 근거 |
|---|---|---|---|
| operation_status | REGISTERED | 등록대기 | F 01·03·04·05·06·07·08·10·11·12·13·14·15·16·17·19 · 저장 코드 제안 |
| operation_status | READY | 준비 | F 01·03·04·05·06·07·08·10·11·12·13·14·15·16·17·19 · 저장 코드 제안 |
| operation_status | ACTIVE | 활성 | F 01·03·04·05·06·07·08·10·11·12·13·14·15·16·17·19 · 저장 코드 제안 |
| operation_status | PAUSED | 운영중지 | F 01·03·04·05·06·07·08·10·11·12·13·14·15·16·17·19 · 저장 코드 제안 |
| operation_status | ENDED | 운영종료 | F 01·03·04·05·06·07·08·10·11·12·13·14·15·16·17·19 · 저장 코드 제안 |
| status_actor_role | CENTRAL_MASTER | 중앙MASTER | F 05·06·08·19 · 저장 코드 제안 |
| status_actor_role | TENANT_MASTER | 지자체MASTER | F 05·06·08·19 · 저장 코드 제안 |
| termination_type | CANCEL_REGISTRATION | 등록취소 | F 01·06·08·10·12·13·14·19 · 저장 코드 제안 |
| termination_type | NORMAL | 일반종료 | F 01·06·08·10·12·13·14·19 · 저장 코드 제안 |
| deployment_status | WAITING | 결과대기 | F 01·08·12·16·17 · 저장 코드 제안 |
| deployment_status | FAILED | 실패 | F 01·08·12·16·17 · 저장 코드 제안 |
| deployment_status | COMPLETED | 완료 | F 01·08·12·16·17 · 저장 코드 제안 |
| master_issuance_status | NOT_ISSUED | 미발급 | F 01·08·11·16 · 저장 코드 제안 |
| master_issuance_status | UNKNOWN | 발급결과미확인 | F 01·08·11·16 · 저장 코드 제안 |
| master_issuance_status | ISSUED | 발급됨 | F 01·08·11·16 · 저장 코드 제안 |

### 3.2 infrastructure_job

배포·철거 시도별 원본<br>
F-TNT-01 · F-TNT-08 · F-TNT-12 · F-TNT-15 · F-TNT-16 · F-TNT-17 · F-TNT-19<br>
D-TNT-33 · D-TNT-35 · D-TNT-40 · D-TNT-49 · D-TNT-58

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `job_id` PK | varchar(40) | N | 없음 | 인프라와 대조하는 작업 번호 | 01·08·12·15·16·17·19 |
| `tenant_id` FK | varchar(3) | N | 없음 | 작업 관할 | 01·08·12·15·16·17·19 |
| `job_type` | varchar(32) | N | 없음 | 인프라 작업 종류 | 01·08·12·15·16·17·19 |
| `status` | varchar(32) | N | 없음 | 결과 | 01·08·12·15·16·17·19 |
| `requested_at` | timestamptz | N | 없음 | 요청 생성 | 01·12·17 |
| `checked_at` | timestamptz | Y | 없음 | 결과 확인 | 08·12·17 |
| `failure_reason` | text | Y | 없음 | 실패 근거 | 08·12·17 |
| `recovery_notified_at` | timestamptz | Y | 없음 | 해당 배포에서 처음 수신한 EV-INF-02의 장애 해소 시각(recoveredAt). 실패 결과보다 먼저 와도 보관 | 17 |
| `cancel_requested_at` | timestamptz | Y | 없음 | 해당 배포의 첫 중단 요청 시각. 중단 회신 전에도 재배포 차단 | 17·19 |
| `issuance_notice_at` | timestamptz | Y | 없음 | EV-TNT-05 최초 요청 시각. 작업과 발행 대기 행을 함께 저장 | 17 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_infrastructure_job` | `PRIMARY KEY (job_id)` | 행 식별 | 공통 규격 5장 · 식별 설계안 |
| CHECK | `ck_infrastructure_job_tenant_id` | `CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000')` | 지자체 001~999 | 공통 규격 1·7.1 |
| CHECK | `ck_infrastructure_job_job_type` | `CHECK (job_type IN ('DEPLOY', 'TEARDOWN'))` | 허용된 코드만 사용 | D 33 · 구현 제안 |
| UNIQUE INDEX | `uq_teardown_once` | `tenant_id` WHERE `job_type=TEARDOWN` | 종료 번호별 최초 철거 작업 하나 | D-TNT-60 |
| CHECK | `ck_infrastructure_job_status` | `CHECK (status IN ('WAITING', 'FAILED', 'COMPLETED'))` | 허용된 코드만 사용 | D 33 · 구현 제안 |
| FK | `fk_infrastructure_job_tenant` | `FOREIGN KEY (tenant_id) REFERENCES tenant (tenant_id) ON DELETE RESTRICT` | 소속 · 삭제 제한 | D 33 · 관계 제안 |
| UNIQUE | `uq_infrastructure_job_scope` | `UNIQUE (tenant_id,job_id)` | 같은 지역의 작업 참조 | D 33 · 구현 제안 |
| CHECK | `ck_infrastructure_job_result` | `CHECK ((status='WAITING')=(checked_at IS NULL) AND (status='FAILED')=(failure_reason IS NOT NULL))` | 같은 행의 값·상태 일관성 | D 33 · 검사식 제안 |
| CHECK | `ck_infrastructure_job_deploy_only` | `CHECK (job_type='DEPLOY' OR (recovery_notified_at IS NULL AND cancel_requested_at IS NULL))` | 철거 작업에는 해소·중단 시각을 기록하지 않음 | D-TNT-58 |
| CHECK | `ck_infrastructure_job_notice` | `CHECK (issuance_notice_at IS NULL OR (job_type='DEPLOY' AND status='COMPLETED' AND issuance_notice_at>=requested_at))` | trg_issue_notice가 현재 배포·등록 대기·미발급을 확인하고 최초 시각만 기록 | D-TNT-52 |
| INDEX | `ix_infrastructure_job_waiting` | `(requested_at) WHERE status='WAITING'` | 미회신 작업 복구 | D 33 · 색인 제안 |

| 컬럼 | 저장 코드 | 한글 의미 | 근거 |
|---|---|---|---|
| job_type | DEPLOY | 배포 | F 01·08·12·15·16·17·19 · 저장 코드 제안 |
| job_type | TEARDOWN | 철거 | F 01·08·12·15·16·17·19 · 저장 코드 제안 |
| status | WAITING | 결과대기 | F 01·08·12·15·16·17·19 · 저장 코드 제안 |
| status | FAILED | 실패 | F 01·08·12·15·16·17·19 · 저장 코드 제안 |
| status | COMPLETED | 완료 | F 01·08·12·15·16·17·19 · 저장 코드 제안 |

### 3.3 activation_request

제출을 통과한 활성화·재개 요청<br>
F-TNT-03 · F-TNT-04 · F-TNT-08 · F-TNT-09 · F-TNT-19<br>
D-TNT-08 · D-TNT-09 · D-TNT-10 · D-TNT-19 · D-TNT-26 · D-TNT-42 · D-TNT-54

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `request_id` PK | varchar(40) | N | 없음 | 요청 번호 | 03·04·08·09·19 |
| `tenant_id` FK | varchar(3) | N | 없음 | 대상 지역 | 03·04·08·09·19 |
| `request_type` | varchar(32) | N | 없음 | 요청 종류 | 03·04·08·09·19 |
| `status` | varchar(32) | N | 없음 | 심사 상태 | 03·04·08·09·19 |
| `reason` | text | N | 없음 | 제출 사유 | 03·04·08·09·19 |
| `submitted_by` | varchar(40) | N | 없음 | Account 신청자 | 03·04·09 |
| `submitted_at` | timestamptz | N | 없음 | 제출 시각 | 03·04·09 |
| `is_policy_ready` | boolean | N | 없음 | 운영 정책 존재 확인 | 03·04·08·09 |
| `pass_count` | integer | N | 없음 | 판매 상품 수 | 03·04·08·09 |
| `return_station_count` | integer | N | 없음 | 고정 비콘 운영 대여소 수 | 03·04·08·09 |
| `rentable_station_count` | integer | N | 없음 | 실제 대여 가능 지점 수 | 03·04·08·09 |
| `driver_count` | integer | N | 없음 | 사용 중 기사 계정 수 | 03·04·08·09 |
| `migration_check` | varchar(32) | N | 없음 | Integration 제출 직전 결과. 전환 지역의 PASS는 제출 수준(계정 사전 등록 완료, D-TNT-54) 통과 | 03·04·08·09 |
| `migration_reason` | text | Y | 없음 | 검증 근거. API-ITG-08 사유(남은 단계) | 03·04·08·09 |
| `policy_source_revision` | bigint | Y | 없음 | 제출 당시 최신 확정 원본 차수 | 03·04·08·09 |
| `import_version_id` | varchar(40) | Y | 없음 | 제출 당시 Policy 이관 확정 버전 | 03·04·08·09 |
| `accepted_migration_check` | varchar(32) | Y | 없음 | 수락 직전 전환 판정. 전환 지역의 PASS는 이관 준비 완료 | 03·04·08·09 |
| `accepted_source_revision` | bigint | Y | 없음 | 수락 당시 최신 확정 원본 차수 | 03·04·08·09 |
| `accepted_import_version_id` | varchar(40) | Y | 없음 | 수락 당시 Policy 이관 확정 버전 | 03·04·08·09 |
| `handled_by` | varchar(40) | Y | 없음 | Account 처리자, 시스템 무효 시 없음 | 03·04·09·19 |
| `handled_at` | timestamptz | Y | 없음 | 처리 시각 | 03·04·09·19 |
| `reject_reason` | text | Y | 없음 | 반려 근거 | 03·04·09·19 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_activation_request` | `PRIMARY KEY (request_id)` | 행 식별 | 공통 규격 5장 · 식별 설계안 |
| CHECK | `ck_activation_request_tenant_id` | `CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000')` | 지자체 001~999 | 공통 규격 1·7.1 |
| CHECK | `ck_activation_request_request_type` | `CHECK (request_type IN ('ACTIVATE', 'RESUME'))` | 허용된 코드만 사용 | D 08 · 구현 제안 |
| CHECK | `ck_activation_request_status` | `CHECK (status IN ('PENDING', 'ACCEPTED', 'REJECTED', 'CANCELLED', 'INVALID'))` | 허용된 코드만 사용 | D 08 · 구현 제안 |
| CHECK | `ck_activation_request_pass_count_range` | `CHECK (pass_count >= 0)` | 음수 차단 | D 09 · 구현 제안 |
| CHECK | `ck_activation_request_return_station_count_range` | `CHECK (return_station_count >= 0)` | 음수 차단 | D 19 · 구현 제안 |
| CHECK | `ck_activation_request_rentable_station_count_range` | `CHECK (rentable_station_count >= 0)` | 음수 차단 | D 19 · 구현 제안 |
| CHECK | `ck_activation_request_driver_count_range` | `CHECK (driver_count >= 0)` | 음수 차단 | D 09 · 구현 제안 |
| CHECK | `ck_activation_request_migration_check` | `CHECK (migration_check IN ('PASS', 'NOT_TARGET', 'SKIPPED'))` | 허용된 코드만 사용 | D 42 · 구현 제안 |
| FK | `fk_activation_request_tenant` | `FOREIGN KEY (tenant_id) REFERENCES tenant (tenant_id) ON DELETE RESTRICT` | 제출 · 삭제 제한 | D 08 · 관계 제안 |
| UNIQUE | `uq_activation_request_scope` | `UNIQUE (tenant_id,request_id)` | 요청과 이력의 관할 일치 | D 08 · 구현 제안 |
| UNIQUE INDEX | `uq_activation_request_open` | `(tenant_id) WHERE status='PENDING'` | 대기 요청 최대 한 건 | D 08 · 색인 제안 |
| CHECK | `ck_activation_request_submitted` | `CHECK (btrim(reason) <> '')` | 같은 행의 값·상태 일관성 | D 08 · 검사식 제안 |
| CHECK | `ck_activation_request_passed` | `CHECK (is_policy_ready AND pass_count BETWEEN 1 AND 20 AND return_station_count>0 AND rentable_station_count>0 AND driver_count>0 AND (request_type='RESUME')=(migration_check='SKIPPED'))` | 같은 행의 값·상태 일관성 | D 08 · 검사식 제안 |
| CHECK | `ck_activation_request_decision` | `CHECK ((status='PENDING')=(handled_at IS NULL) AND (reject_reason IS NULL OR (status='REJECTED' AND btrim(reject_reason)<>'')) AND (status IN ('PENDING','INVALID'))=(handled_by IS NULL))` | 같은 행의 값·상태 일관성 | D 08 · 검사식 제안 |
| CHECK | `ck_activation_request_submission_import` | `CHECK ((migration_check='PASS' AND policy_source_revision IS NOT NULL AND policy_source_revision BETWEEN 1 AND 9007199254740991 AND import_version_id IS NOT NULL AND btrim(import_version_id)<>'') OR (migration_check<>'PASS' AND policy_source_revision IS NULL AND import_version_id IS NULL))` | 전환 제출 때만 확정 근거 필수 | D 53 |
| CHECK | `ck_activation_request_acceptance_import` | `CHECK ((status<>'ACCEPTED' AND num_nonnulls(accepted_migration_check,accepted_source_revision,accepted_import_version_id)=0) OR (status='ACCEPTED' AND accepted_migration_check IS NOT NULL AND accepted_migration_check IN ('PASS','NOT_TARGET','SKIPPED') AND (request_type='RESUME')=(accepted_migration_check='SKIPPED') AND ((accepted_migration_check='PASS' AND accepted_source_revision IS NOT NULL AND accepted_source_revision BETWEEN 1 AND 9007199254740991 AND accepted_import_version_id IS NOT NULL AND btrim(accepted_import_version_id)<>'' AND (migration_check<>'PASS' OR accepted_source_revision>policy_source_revision OR (accepted_source_revision=policy_source_revision AND accepted_import_version_id=import_version_id))) OR (accepted_migration_check<>'PASS' AND accepted_source_revision IS NULL AND accepted_import_version_id IS NULL))))` | 수락 시 새 판정 필수. 같은 차수의 확정 버전 변경·역행 차단 | D 53 |
| INDEX | `ix_activation_request_list` | `(tenant_id,submitted_at DESC)` | 최근 신청 목록 | D 08 · 색인 제안 |

| 컬럼 | 저장 코드 | 한글 의미 | 근거 |
|---|---|---|---|
| request_type | ACTIVATE | 최초활성화 | F 03·04·08·09·19 · 저장 코드 제안 |
| request_type | RESUME | 재개 | F 03·04·08·09·19 · 저장 코드 제안 |
| status | PENDING | 대기 | F 03·04·08·09·19 · 저장 코드 제안 |
| status | ACCEPTED | 수락 | F 03·04·08·09·19 · 저장 코드 제안 |
| status | REJECTED | 반려 | F 03·04·08·09·19 · 저장 코드 제안 |
| status | CANCELLED | 취소 | F 03·04·08·09·19 · 저장 코드 제안 |
| status | INVALID | 무효 | F 03·04·08·09·19 · 저장 코드 제안 |
| migration_check | PASS | 충족 | F 03·04·08·09 · 저장 코드 제안 |
| migration_check | NOT_TARGET | 전환대상없음 | F 03·04·08·09 · 저장 코드 제안 |
| migration_check | SKIPPED | 재개생략 | F 03·04·08·09 · 저장 코드 제안 |
| accepted_migration_check | PASS | 전환 지역 수락. 제출과 별도 판정 | F 04 · D 53 |
| accepted_migration_check | NOT_TARGET | 전환 대상 없음 | F 04 · D 53 |
| accepted_migration_check | SKIPPED | 재개 | F 04 · D 53 |

### 3.4 status_reservation

중지·종료 예정의 한 세대<br>
F-TNT-05 · F-TNT-06 · F-TNT-08 · F-TNT-14 · F-TNT-19<br>
D-TNT-11 · D-TNT-30 · D-TNT-31 · D-TNT-45

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `tenant_id` PK·FK | varchar(3) | N | 없음 | 대상 지역 | 05·06·08·14·19 |
| `reservation_no` PK | bigint | N | 없음 | 등록·교체 당시 변경 번호 | 05·06·08·14·19 |
| `previous_reservation_no` FK | bigint | Y | 없음 | 교체 전 예약 번호 | 05·06·08·14·19 |
| `target_status` | varchar(32) | N | 없음 | 예정 상태 | 05·06·08·14·19 |
| `status` | varchar(32) | N | 없음 | 예약 상태 | 05·06·08·14·19 |
| `effective_at` | timestamptz | N | 없음 | 예정 적용 시각 | 05·06·08·14·19 |
| `requested_by` | varchar(40) | N | 없음 | Account 요청자 | 05·06·08·14·19 |
| `reason` | text | N | 없음 | 예약 사유 | 05·06·08·14·19 |
| `closed_change_no` | bigint | Y | 없음 | 취소·교체·적용한 번호 | 05·06·08·14·19 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_status_reservation` | `PRIMARY KEY (tenant_id,reservation_no)` | 행 식별 | 공통 규격 5장 · 식별 설계안 |
| CHECK | `ck_status_reservation_tenant_id` | `CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000')` | 지자체 001~999 | 공통 규격 1·7.1 |
| CHECK | `ck_status_reservation_reservation_no_range` | `CHECK (reservation_no BETWEEN 0 AND 9007199254740991)` | 음수 차단 및 JSON 안전 범위 | 공통 규격 1·7.1 |
| CHECK | `ck_status_reservation_previous_reservation_no_range` | `CHECK (previous_reservation_no BETWEEN 0 AND 9007199254740991)` | 음수 차단 및 JSON 안전 범위 | 공통 규격 1·7.1 |
| CHECK | `ck_status_reservation_target_status` | `CHECK (target_status IN ('PAUSED', 'ENDED'))` | 허용된 코드만 사용 | D 11 · 구현 제안 |
| CHECK | `ck_status_reservation_status` | `CHECK (status IN ('RESERVED', 'REPLACED', 'CANCELLED', 'APPLIED'))` | 허용된 코드만 사용 | D 11 · 구현 제안 |
| CHECK | `ck_status_reservation_closed_change_no_range` | `CHECK (closed_change_no BETWEEN 0 AND 9007199254740991)` | 음수 차단 및 JSON 안전 범위 | 공통 규격 1·7.1 |
| FK | `fk_status_reservation_tenant` | `FOREIGN KEY (tenant_id) REFERENCES tenant (tenant_id) ON DELETE RESTRICT` | 예약 · 삭제 제한 | D 11 · 관계 제안 |
| FK | `fk_status_reservation_status_reservation` | `FOREIGN KEY (tenant_id,previous_reservation_no) REFERENCES status_reservation (tenant_id,reservation_no) ON DELETE RESTRICT` | 교체대상 · 삭제 제한 | D 11 · 관계 제안 |
| UNIQUE | `uq_status_reservation_successor` | `UNIQUE (tenant_id,previous_reservation_no)` | 직접 후속 최대 하나 | D 11 · 구현 제안 |
| UNIQUE INDEX | `uq_status_reservation_one` | `(tenant_id) WHERE status='RESERVED'` | 지역당 유효 예약 한 건 제안 | D 11 · 색인 제안 |
| CHECK | `ck_status_reservation_prev` | `CHECK (reservation_no>0 AND (previous_reservation_no IS NULL OR previous_reservation_no<reservation_no))` | 같은 행의 값·상태 일관성 | D 11 · 검사식 제안 |
| CHECK | `ck_status_reservation_closed` | `CHECK ((status='RESERVED')=(closed_change_no IS NULL) AND closed_change_no>reservation_no)` | 같은 행의 값·상태 일관성 | D 11 · 검사식 제안 |
| INDEX | `ix_status_reservation_due` | `(effective_at) WHERE status='RESERVED'` | 도래한 예정 선점 | D 11 · 색인 제안 |

| 컬럼 | 저장 코드 | 한글 의미 | 근거 |
|---|---|---|---|
| target_status | PAUSED | 중지 | F 05·06·08·14·19 · 저장 코드 제안 |
| target_status | ENDED | 종료 | F 05·06·08·14·19 · 저장 코드 제안 |
| status | RESERVED | 예약중 | F 05·06·08·14·19 · 저장 코드 제안 |
| status | REPLACED | 교체됨 | F 05·06·08·14·19 · 저장 코드 제안 |
| status | CANCELLED | 취소 | F 05·06·08·14·19 · 저장 코드 제안 |
| status | APPLIED | 적용확정 | F 05·06·08·14·19 · 저장 코드 제안 |

### 3.5 operation_history

감사 작업 한 건<br>
F-TNT-01 · F-TNT-03 · F-TNT-04 · F-TNT-05 · F-TNT-06 · F-TNT-07 · F-TNT-08 · F-TNT-11 · F-TNT-12 · F-TNT-15 · F-TNT-16 · F-TNT-17 · F-TNT-19 · F-TNT-20<br>
D-TNT-02 · D-TNT-08 · D-TNT-11 · D-TNT-30 · D-TNT-31 · D-TNT-35 · D-TNT-45 · D-TNT-46 · D-TNT-48

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `history_id` PK | bigint | N | IDENTITY | 내부 이력 키 | 01·03·04·05·06·07·08·11·12·15·16·17·19·20 |
| `tenant_id` FK | varchar(3) | N | 없음 | 대상 지역 | 01·03·04·05·06·07·08·11·12·15·16·17·19·20 |
| `operation_type` | varchar(32) | N | 없음 | 작업 종류 | 01·03·04·05·06·07·08·11·12·15·16·17·19·20 |
| `actor_role` | varchar(32) | N | 없음 | 수행 주체 | 01·03·04·05·06·07·08·11·12·15·16·17·19·20 |
| `actor_id` | varchar(40) | Y | 없음 | Account 처리자, 시스템은 비움 | 01·03·04·05·06·07·08·11·12·15·16·17·19·20 |
| `request_id` FK | varchar(40) | Y | 없음 | 활성화·재개 관련 | 03·04·08·19 |
| `reservation_no` FK | bigint | Y | 없음 | 예약 관련 | 05·06·08·19 |
| `job_id` FK | varchar(40) | Y | 없음 | 인프라 관련 | 01·12·17 |
| `change_no` | bigint | Y | 없음 | 상태 변경 번호. 정리 완료는 지도에서 사라질 때만 부여 | 01·04·05·06·11·12·19·20 |
| `info_change_no` | bigint | Y | 없음 | 정보 변경 당시 번호 | 01·07·15 |
| `reason` | text | Y | 없음 | 사유 | 01·03·04·05·06·07·08·11·12·15·16·17·19·20 |
| `document_no` | text | Y | 없음 | 공문 번호 | 01·04·05·06·07·08·16 |
| `received_on` | date | Y | 없음 | 공문 접수일 | 01·04·05·06·07·08·16 |
| `before_value` | jsonb | Y | 없음 | 작업 직전 상태 요약, 인적 정보 제외 | 04·05·06·07·08·11·12·16·17·19 |
| `after_value` | jsonb | Y | 없음 | 작업 결과 요약, 자격 정보 제외 | 04·05·06·07·08·11·12·16·17·19 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_operation_history` | `PRIMARY KEY (history_id)` | 행 식별 | 공통 규격 5장 · 식별 설계안 |
| CHECK | `ck_operation_history_tenant_id` | `CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000')` | 지자체 001~999 | 공통 규격 1·7.1 |
| CHECK | `ck_operation_history_operation_type` | `CHECK (operation_type IN ('REGISTER', 'SUBMIT', 'ACCEPT', 'REJECT', 'WITHDRAW', 'INVALIDATE', 'SCHEDULE', 'REPLACE', 'CANCEL', 'APPLY', 'EDIT', 'CORRECT', 'NAME_ALERT', 'ISSUE', 'PREPARE', 'CLEANUP', 'JOB_REQUEST', 'JOB_RESULT', 'ACK'))` | 허용된 코드만 사용 | D 02 · 구현 제안 |
| CHECK | `ck_operation_history_actor_role` | `CHECK (actor_role IN ('CENTRAL_MASTER', 'TENANT_MASTER', 'SYSTEM', 'ROOT'))` | 허용된 코드만 사용 | D 02 · 구현 제안 |
| CHECK | `ck_operation_history_reservation_no_range` | `CHECK (reservation_no BETWEEN 0 AND 9007199254740991)` | 음수 차단 및 JSON 안전 범위 | 공통 규격 1·7.1 |
| CHECK | `ck_operation_history_change_no_range` | `CHECK (change_no BETWEEN 0 AND 9007199254740991)` | 음수 차단 및 JSON 안전 범위 | 공통 규격 1·7.1 |
| CHECK | `ck_operation_history_info_change_no_range` | `CHECK (info_change_no BETWEEN 0 AND 9007199254740991)` | 음수 차단 및 JSON 안전 범위 | 공통 규격 1·7.1 |
| FK | `fk_operation_history_tenant` | `FOREIGN KEY (tenant_id) REFERENCES tenant (tenant_id) ON DELETE RESTRICT` | 감사 · 삭제 제한 | D 02 · 관계 제안 |
| FK | `fk_operation_history_activation_request` | `FOREIGN KEY (tenant_id,request_id) REFERENCES activation_request (tenant_id,request_id) ON DELETE RESTRICT` | 심사 · 삭제 제한 | D 08 · 관계 제안 |
| FK | `fk_operation_history_status_reservation` | `FOREIGN KEY (tenant_id,reservation_no) REFERENCES status_reservation (tenant_id,reservation_no) ON DELETE RESTRICT` | 예약기록 · 삭제 제한 | D 02 · 관계 제안 |
| FK | `fk_operation_history_infrastructure_job` | `FOREIGN KEY (tenant_id,job_id) REFERENCES infrastructure_job (tenant_id,job_id) ON DELETE RESTRICT` | 작업기록 · 삭제 제한 | D 35 · 관계 제안 |
| UNIQUE | `uq_operation_history_scope` | `UNIQUE (tenant_id,history_id)` | 상세 관할 일치 | D 02 · 구현 제안 |
| UNIQUE | `uq_operation_history_change` | `UNIQUE (tenant_id,change_no)` | 상태 전달 식별 | D 30 · 구현 제안 |
| UNIQUE | `uq_operation_history_apply` | `UNIQUE (tenant_id,history_id,change_no)` | 적용 이력의 번호 일치 | D 30 · 구현 제안 |
| UNIQUE INDEX | `uq_operation_history_register` | `(tenant_id) WHERE operation_type='REGISTER'` | 최초 공문 한 건 | D 02 · 색인 제안 |
| INDEX | `ix_operation_history_recent` | `(tenant_id,created_at DESC,history_id DESC)` | 지역별 시간순 감사 | D 02 · 색인 제안 |
| CHECK | `ck_operation_history_actor` | `CHECK ((actor_role='SYSTEM')=(actor_id IS NULL))` | 같은 행의 값·상태 일관성 | D 02 · 검사식 제안 |
| CHECK | `ck_operation_history_document` | `CHECK ((document_no IS NULL)=(received_on IS NULL) AND (operation_type<>'REGISTER' OR document_no IS NOT NULL))` | 같은 행의 값·상태 일관성 | D 11 · 검사식 제안 |
| CHECK | `ck_operation_history_notice` | `CHECK (actor_role<>'CENTRAL_MASTER' OR operation_type NOT IN ('SCHEDULE','REPLACE','CANCEL') OR document_no IS NOT NULL)` | 같은 행의 값·상태 일관성 | D 02 · 검사식 제안 |
| CHECK | `ck_operation_history_links` | `CHECK ((operation_type IN ('SUBMIT','ACCEPT','REJECT','WITHDRAW','INVALIDATE'))=(request_id IS NOT NULL) AND (operation_type IN ('SCHEDULE','REPLACE','CANCEL','APPLY'))=(reservation_no IS NOT NULL) AND (operation_type IN ('JOB_REQUEST','JOB_RESULT'))=(job_id IS NOT NULL))` | 같은 행의 값·상태 일관성 | D 02 · 검사식 제안 |
| CHECK | `ck_operation_history_event` | `CHECK ((operation_type='CLEANUP' OR (operation_type IN ('REGISTER','PREPARE','ACCEPT','SCHEDULE','REPLACE','CANCEL','APPLY'))=(change_no IS NOT NULL)) AND (change_no IS NULL OR change_no>0))` | 같은 행의 값·상태 일관성 | D 02 · 검사식 제안 |
| UNIQUE INDEX | `uq_operation_history_once_apply` | `(tenant_id,reservation_no) WHERE operation_type='APPLY'` | 예약 한 건은 한 번만 적용 | D 30·45 · F-TNT-19 |
| CHECK | `ck_operation_history_correction` | `CHECK (operation_type NOT IN ('CORRECT','NAME_ALERT') OR (actor_role='SYSTEM' AND info_change_no IS NOT NULL AND info_change_no>1 AND reason IS NOT NULL AND btrim(reason)<>''))` | 시스템 작업·정정 번호·사유 필수 | D 48 |
| UNIQUE INDEX | `uq_operation_history_name_event` | `(tenant_id,info_change_no,operation_type) WHERE operation_type IN ('CORRECT','NAME_ALERT')` | 정정·재발 경보 각각 한 번 | D 48 |

| 컬럼 | 저장 코드 | 한글 의미 | 근거 |
|---|---|---|---|
| operation_type | REGISTER | 등록 | F 01·03·04·05·06·07·08·11·12·15·16·17·19·20 · 저장 코드 제안 |
| operation_type | SUBMIT | 제출 | F 01·03·04·05·06·07·08·11·12·15·16·17·19·20 · 저장 코드 제안 |
| operation_type | ACCEPT | 수락 | F 01·03·04·05·06·07·08·11·12·15·16·17·19·20 · 저장 코드 제안 |
| operation_type | REJECT | 반려 | F 01·03·04·05·06·07·08·11·12·15·16·17·19·20 · 저장 코드 제안 |
| operation_type | WITHDRAW | 취소 | F 01·03·04·05·06·07·08·11·12·15·16·17·19·20 · 저장 코드 제안 |
| operation_type | INVALIDATE | 무효 | F 01·03·04·05·06·07·08·11·12·15·16·17·19·20 · 저장 코드 제안 |
| operation_type | SCHEDULE | 예정 | F 01·03·04·05·06·07·08·11·12·15·16·17·19·20 · 저장 코드 제안 |
| operation_type | REPLACE | 교체 | F 01·03·04·05·06·07·08·11·12·15·16·17·19·20 · 저장 코드 제안 |
| operation_type | CANCEL | 예정취소 | F 01·03·04·05·06·07·08·11·12·15·16·17·19·20 · 저장 코드 제안 |
| operation_type | APPLY | 예정확정 | F 01·03·04·05·06·07·08·11·12·15·16·17·19·20 · 저장 코드 제안 |
| operation_type | EDIT | 수정 | F 01·03·04·05·06·07·08·11·12·15·16·17·19·20 · 저장 코드 제안 |
| operation_type | CORRECT | 정정 | F 01·03·04·05·06·07·08·11·12·15·16·17·19·20 · 저장 코드 제안 |
| operation_type | NAME_ALERT | 정정본 반영 후 이름 충돌 재발 경보 | F 15 · D 48 |
| operation_type | ISSUE | 발급확인 | F 01·03·04·05·06·07·08·11·12·15·16·17·19·20 · 저장 코드 제안 |
| operation_type | PREPARE | 준비 | F 01·03·04·05·06·07·08·11·12·15·16·17·19·20 · 저장 코드 제안 |
| operation_type | CLEANUP | 정리 | F 01·03·04·05·06·07·08·11·12·15·16·17·19·20 · 저장 코드 제안 |
| operation_type | JOB_REQUEST | 인프라요청 | F 01·03·04·05·06·07·08·11·12·15·16·17·19·20 · 저장 코드 제안 |
| operation_type | JOB_RESULT | 인프라결과 | F 01·03·04·05·06·07·08·11·12·15·16·17·19·20 · 저장 코드 제안 |
| operation_type | ACK | 사본확인 | F 01·03·04·05·06·07·08·11·12·15·16·17·19·20 · 저장 코드 제안 |
| actor_role | CENTRAL_MASTER | 중앙MASTER | F 01·03·04·05·06·07·08·11·12·15·16·17·19·20 · 저장 코드 제안 |
| actor_role | TENANT_MASTER | 지역MASTER | F 01·03·04·05·06·07·08·11·12·15·16·17·19·20 · 저장 코드 제안 |
| actor_role | SYSTEM | 시스템 | F 01·03·04·05·06·07·08·11·12·15·16·17·19·20 · 저장 코드 제안 |
| actor_role | ROOT | 운영자 | F 01·03·04·05·06·07·08·11·12·15·16·17·19·20 · 저장 코드 제안 |

### 3.6 operation_change_detail

기본 정보 변경 항목 한 건<br>
F-TNT-07 · F-TNT-08<br>
D-TNT-18 · D-TNT-29 · D-TNT-39

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `history_id` PK·FK | bigint | N | 없음 | 상위 작업 번호 | 07·08 |
| `tenant_id` FK | varchar(3) | N | 없음 | 대상 지역 | 07·08 |
| `field_code` PK | varchar(32) | N | 없음 | 변경 필드 | 07·08 |
| `old_value` | jsonb | N | 없음 | 변경 전 값 또는 영역 좌표 | 07·08 |
| `new_value` | jsonb | N | 없음 | 변경 후 값 또는 영역 좌표 | 07·08 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_operation_change_detail` | `PRIMARY KEY (history_id,field_code)` | 행 식별 | 공통 규격 5장 · 식별 설계안 |
| CHECK | `ck_operation_change_detail_tenant_id` | `CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000')` | 지자체 001~999 | 공통 규격 1·7.1 |
| CHECK | `ck_operation_change_detail_field_code` | `CHECK (field_code IN ('NAME', 'OFFICIAL_CODE', 'MAP_BOUNDS'))` | 허용된 코드만 사용 | D 18 · 구현 제안 |
| FK | `fk_operation_change_detail_operation_history` | `FOREIGN KEY (tenant_id,history_id) REFERENCES operation_history (tenant_id,history_id) ON DELETE RESTRICT` | 항목 · 삭제 제한 | D 18 · 관계 제안 |
| CHECK | `ck_operation_change_detail_changed` | `CHECK (old_value<>new_value)` | 같은 행의 값·상태 일관성 | D 18 · 검사식 제안 |

| 컬럼 | 저장 코드 | 한글 의미 | 근거 |
|---|---|---|---|
| field_code | NAME | 이름 | F 07·08 · 저장 코드 제안 |
| field_code | OFFICIAL_CODE | 공식코드 | F 07·08 · 저장 코드 제안 |
| field_code | MAP_BOUNDS | 지도영역 | F 07·08 · 저장 코드 제안 |

### 3.7 status_history

실제 전이 한 건<br>
F-TNT-01 · F-TNT-04 · F-TNT-11 · F-TNT-12 · F-TNT-14 · F-TNT-18 · F-TNT-19<br>
D-TNT-04 · D-TNT-30 · D-TNT-45 · D-TNT-47 · D-TNT-55

서비스 개시 시각(API-TNT-29 `firstActivatedAt`)은 컬럼을 따로 두지 않고 이 테이블에서 `operation_status = 'ACTIVE'`인 가장 작은 `applied_no`의 `applied_at`으로 답한다. 행은 등록부터 중앙에 계속 두므로(6장) 재개와 운영 종료 뒤에도 같은 값이다. `uq_status_history_applied`로 지자체 한 곳의 행만 읽는다.

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `history_id` PK·FK | bigint | N | 없음 | 적용 작업 | 01·04·11·12·14·18·19 |
| `tenant_id` FK | varchar(3) | N | 없음 | 대상 지역 | 01·04·11·12·14·18·19 |
| `applied_no` FK | bigint | N | 없음 | 실제 적용 번호 | 01·04·11·12·14·18·19 |
| `previous_applied_no` FK | bigint | Y | 없음 | 직전 실제 적용 번호 | 04·11·18·19 |
| `operation_status` | varchar(32) | N | 없음 | 적용 결과 | 01·04·11·12·14·18·19 |
| `applied_at` | timestamptz | N | 없음 | 실제 확정 시각. 처음 ACTIVE가 된 행의 값이 서비스 개시 시각 | 01·04·11·14·18·19 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_status_history` | `PRIMARY KEY (history_id)` | 행 식별 | 공통 규격 5장 · 식별 설계안 |
| CHECK | `ck_status_history_tenant_id` | `CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000')` | 지자체 001~999 | 공통 규격 1·7.1 |
| CHECK | `ck_status_history_applied_no_range` | `CHECK (applied_no BETWEEN 0 AND 9007199254740991)` | 음수 차단 및 JSON 안전 범위 | 공통 규격 1·7.1 |
| CHECK | `ck_status_history_previous_applied_no_range` | `CHECK (previous_applied_no BETWEEN 0 AND 9007199254740991)` | 음수 차단 및 JSON 안전 범위 | 공통 규격 1·7.1 |
| CHECK | `ck_status_history_operation_status` | `CHECK (operation_status IN ('REGISTERED', 'READY', 'ACTIVE', 'PAUSED', 'ENDED'))` | 허용된 코드만 사용 | D 04 · 구현 제안 |
| FK | `fk_status_history_operation_history` | `FOREIGN KEY (tenant_id,history_id,applied_no) REFERENCES operation_history (tenant_id,history_id,change_no) ON DELETE RESTRICT` | 적용근거 · 삭제 제한 | D 04 · 관계 제안 |
| FK | `fk_status_history_status_history` | `FOREIGN KEY (tenant_id,previous_applied_no) REFERENCES status_history (tenant_id,applied_no) ON DELETE RESTRICT` | 직전적용 · 삭제 제한 | D 04 · 관계 제안 |
| UNIQUE | `uq_status_history_applied` | `UNIQUE (tenant_id,applied_no)` | 적용 번호 복구 | D 30 · 구현 제안 |
| UNIQUE | `uq_status_history_chain` | `UNIQUE (tenant_id,previous_applied_no)` | 직전 기준 분기 방지 | D 47 · 구현 제안 |
| CHECK | `ck_status_history_chain` | `CHECK ((applied_no=1)=(previous_applied_no IS NULL) AND previous_applied_no<applied_no AND (operation_status='REGISTERED')=(applied_no=1))` | 같은 행의 값·상태 일관성 | D 47 · 검사식 제안 |

| 컬럼 | 저장 코드 | 한글 의미 | 근거 |
|---|---|---|---|
| operation_status | REGISTERED | 등록대기 | F 01·04·11·12·14·18·19 · 저장 코드 제안 |
| operation_status | READY | 준비 | F 01·04·11·12·14·18·19 · 저장 코드 제안 |
| operation_status | ACTIVE | 활성 | F 01·04·11·12·14·18·19 · 저장 코드 제안 |
| operation_status | PAUSED | 운영중지 | F 01·04·11·12·14·18·19 · 저장 코드 제안 |
| operation_status | ENDED | 운영종료 | F 01·04·11·12·14·18·19 · 저장 코드 제안 |

### 3.8 status_delivery_ack

지역 Rental 저장 확인 한 건<br>
F-TNT-19 · F-TNT-20<br>
D-TNT-30 · D-TNT-46

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `tenant_id` PK·FK | varchar(3) | N | 없음 | 대상 지역 | 19·20 |
| `change_no` PK·FK | bigint | N | 없음 | 전파한 변경 번호 | 19·20 |
| `event_id` | uuid | N | 없음 | 최초 발행 이벤트 · 저장 회신까지 원본 보존 | 19·20 |
| `first_sent_at` | timestamptz | Y | 없음 | EV-TNT-02 최초 발행 성공 시각 · 운영 재전송 시에도 유지 | 20 |
| `effective_at` | timestamptz | Y | 없음 | 적용 기준 시각 | 19·20 |
| `ack_at` | timestamptz | Y | 없음 | EV-RNT-13 수신 | 19·20 |
| `attempt_count` | integer | N | 0 | 재전송 횟수 | 20 |
| `next_attempt_at` | timestamptz | Y | 없음 | 차기 재전송 | 20 |
| `alerted_at` | timestamptz | Y | 없음 | ROOT 통보 | 20 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_status_delivery_ack` | `PRIMARY KEY (tenant_id,change_no)` | 행 식별 | 공통 규격 5장 · 식별 설계안 |
| CHECK | `ck_status_delivery_ack_tenant_id` | `CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000')` | 지자체 001~999 | 공통 규격 1·7.1 |
| CHECK | `ck_status_delivery_ack_change_no_range` | `CHECK (change_no BETWEEN 0 AND 9007199254740991)` | 음수 차단 및 JSON 안전 범위 | 공통 규격 1·7.1 |
| CHECK | `ck_status_delivery_ack_attempt_count_range` | `CHECK (attempt_count >= 0)` | 음수 차단 | D 46 · 구현 제안 |
| FK | `fk_status_delivery_ack_operation_history` | `FOREIGN KEY (tenant_id,change_no) REFERENCES operation_history (tenant_id,change_no) ON DELETE RESTRICT` | 전파 · 삭제 제한 | D 46 · 관계 제안 |
| INDEX | `ix_status_delivery_ack_retry` | `(next_attempt_at) WHERE ack_at IS NULL` | 미회신 대상만 탐색 | D 46 · 색인 제안 |

F-TNT-20 지역 대여 사본 저장 확인은 Tenant의 `outbox_event`에서 EV-TNT-02만 따로 처리한다. `trg_first_status_send`는 처음 발행에 성공할 때 `first_sent_at`을 채운다. `trg_retain_unconfirmed_status`는 지자체와 이벤트 번호가 일치하는 미회신 원본을 정리 대상에서 제외한다. 회신 후에는 공통 보관 기한에 따라 정리한다.

### 3.9 decommission_check_history

철거 검증 항목별 시도 제안<br>
F-TNT-12 · F-TNT-15<br>
D-TNT-35 · D-TNT-49

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `check_id` PK | bigint | N | IDENTITY | 검증 착수 시 발급한 내부 순번 | 12·15 |
| `tenant_id` FK | varchar(3) | N | 없음 | 원래 지역 | 12·15 |
| `job_id` FK | varchar(40) | Y | 없음 | 철거 작업 생성 후 같은 트랜잭션에서 연결 | 12·15 |
| `check_type` | varchar(32) | N | 없음 | 검증 영역 | 12·15 |
| `target_key` | text | N | 없음 | 필수 마감 대조 대상은 MILEAGE·RENTAL, FIELD_OPS는 과거 증빙 이력에만 남음. 이관 결과는 종료 건·기관·이관·서비스·업무별 키, 그 외 서비스 또는 인스턴스 | 12·15 |
| `end_applied_no` FK | bigint | Y | 없음 | 실제 종료 적용 번호 | 12 |
| `legacy_org_id` | varchar(40) | Y | 없음 | 기존 기관 | 12 |
| `migration_id` | varchar(40) | Y | 없음 | 이관 번호 | 12 |
| `handover_count` | bigint | Y | 없음 | 인수 건수 | 12 |
| `list_version` | bigint | Y | 없음 | 최신 안내 명단 버전 | 12 |
| `guidance_count` | bigint | Y | 없음 | 안내 명단 고유 건수 | 12 |
| `is_handover_verified` | boolean | Y | 없음 | 요청 집합·인수 증빙 일치 여부 | 12 |
| `is_list_verified` | boolean | Y | 없음 | 명단 버전·건수 일치와 양쪽 검증 완료 여부 | 12 |
| `deadline_on` | date | Y | 없음 | 대조 마감일 | 12·15 |
| `status` | varchar(32) | N | 없음 | 검증 결과 | 12·15 |
| `evidence_ref` | text | Y | 없음 | 검증 시도별 증빙 참조. 이관 결과는 목록 버전·건수 및 요청별 마지막 코드·조회 시각을 담은 자료를 참조 | 12·15 |
| `checked_at` | timestamptz | Y | 없음 | 검증 완료 | 12·15 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_decommission_check_history` | `PRIMARY KEY (check_id)` | 행 식별 | 공통 규격 5장 · 식별 설계안 |
| CHECK | `ck_decommission_check_history_tenant_id` | `CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000')` | 지자체 001~999 | 공통 규격 1·7.1 |
| CHECK | `ck_decommission_check_history_check_type` | `CHECK (check_type IN ('HANDOVER', 'ACCOUNT_PROOF', 'PRESERVE', 'READBACK', 'MILEAGE', 'STATISTICS', 'GATEWAY', 'FINAL'))` | 허용된 코드만 사용 | D 35 · 구현 제안 |
| CHECK | `ck_decommission_check_history_status` | `CHECK (status IN ('PENDING', 'PASS', 'FAIL'))` | 허용된 코드만 사용 | D 35 · 구현 제안 |
| FK | `fk_decommission_check_history_tenant` | `FOREIGN KEY (tenant_id) REFERENCES tenant (tenant_id) ON DELETE RESTRICT` | 사전확인 · 삭제 제한 | D 35 · 관계 제안 |
| FK | `fk_decommission_check_history_infrastructure_job` | `FOREIGN KEY (tenant_id,job_id) REFERENCES infrastructure_job (tenant_id,job_id) ON DELETE RESTRICT` | 철거근거 · 삭제 제한 | D 35 · 관계 제안 |
| CHECK | `ck_decommission_check_history_check` | `CHECK ((status='PENDING')=(checked_at IS NULL) AND (status<>'PASS' OR evidence_ref IS NOT NULL))` | 같은 행의 값·상태 일관성 | D 35 · 검사식 제안 |
| INDEX | `ix_decommission_check_history_last` | `(tenant_id,check_type,target_key,check_id DESC)` | 대상별 마지막 시도 | D 49 · 색인 제안 |
| CHECK | `ck_decommission_check_history_deadline` | `CHECK (status<>'PASS' OR (btrim(evidence_ref)<>'' AND (check_type NOT IN ('MILEAGE','STATISTICS') OR (deadline_on IS NOT NULL AND ((check_type='MILEAGE' AND target_key='MILEAGE') OR (check_type='STATISTICS' AND target_key IN ('RENTAL','FIELD_OPS')))))))` | 같은 행의 값·상태 일관성 | D 35·49 · F-TNT-12 |
| FK | `fk_decommission_check_history_status_history` | `FOREIGN KEY (tenant_id,end_applied_no) REFERENCES status_history (tenant_id,applied_no) ON DELETE RESTRICT` | 정리 완료된 종료 적용 번호만 허용 | D 49 |
| CHECK | `ck_decommission_check_history_proof` | `CHECK ((check_type<>'ACCOUNT_PROOF' AND num_nonnulls(end_applied_no,legacy_org_id,migration_id,handover_count,list_version,guidance_count,is_handover_verified,is_list_verified)=0) OR (check_type='ACCOUNT_PROOF' AND target_key='ACCOUNT' AND end_applied_no IS NOT NULL AND legacy_org_id IS NOT NULL AND btrim(legacy_org_id)<>'' AND migration_id IS NOT NULL AND btrim(migration_id)<>'' AND handover_count>=0 AND guidance_count>=0 AND list_version BETWEEN 1 AND 9007199254740991 AND (status<>'PASS' OR (is_handover_verified IS TRUE AND is_list_verified IS TRUE AND num_nonnulls(handover_count,list_version,guidance_count)=3))))` | 계정 검증은 두 결과 모두 참일 때만 통과 | D 49 |
| INDEX | `ix_decommission_check_history_proof` | `(tenant_id,end_applied_no,legacy_org_id,migration_id,check_id DESC) WHERE check_type='ACCOUNT_PROOF'` | 같은 종료 건·기관·이관의 최신 시도 | D 49 |

| 컬럼 | 저장 코드 | 한글 의미 | 근거 |
|---|---|---|---|
| check_type | HANDOVER | 인계 | F 12·15 · 저장 코드 제안 |
| check_type | ACCOUNT_PROOF | 계정 인수와 미완료 안내 명단 독립 검증 | F 12 · D 49 |
| check_type | PRESERVE | 보존 | F 12·15 · 저장 코드 제안 |
| check_type | READBACK | 재조회. 계정 이외의 미확정 이관은 저장 결과 직접 조회 | F 12·15 · 저장 코드 제안 |
| check_type | MILEAGE | 마일리지 | F 12·15 · 저장 코드 제안 |
| check_type | STATISTICS | 통계 | F 12·15 · 저장 코드 제안 |
| check_type | GATEWAY | 경로 | F 12·15 · 저장 코드 제안 |
| check_type | FINAL | 인프라확인 | F 12·15 · 저장 코드 제안 |
| status | PENDING | 확인중 | F 12·15 · 저장 코드 제안 |
| status | PASS | 통과 | F 12·15 · 저장 코드 제안 |
| status | FAIL | 실패 | F 12·15 · 저장 코드 제안 |

### 3.10 pending_preparation

배포 완료보다 먼저 온 EV-ACC-07 보류<br>
F-TNT-11 · F-TNT-17<br>
D-TNT-04 · D-TNT-40

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `tenant_id` PK·FK | varchar(3) | N | 없음 | 대상 지역 | 11·17 |
| `event_id` | uuid | N | 없음 | 최초 변경 이벤트 | 11·17 |
| `changed_at` | timestamptz | N | 없음 | 최초 비밀번호 변경 시각 | 11·17 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_pending_preparation` | `PRIMARY KEY (tenant_id)` | 행 식별 | 공통 규격 5장 · 식별 설계안 |
| CHECK | `ck_pending_preparation_tenant_id` | `CHECK (tenant_id ~ '^[0-9]{3}$' AND tenant_id <> '000')` | 지자체 001~999 | 공통 규격 1·7.1 |
| FK | `fk_pending_preparation_tenant` | `FOREIGN KEY (tenant_id) REFERENCES tenant (tenant_id) ON DELETE RESTRICT` | 보류 · 삭제 제한 | D 04 · 관계 제안 |
| UNIQUE | `uq_pending_preparation_event` | `UNIQUE (event_id)` | 재수신 차단 | D 04 · 구현 제안 |

### 3.11 tenant_counter

번호를 발급하는 잠금 행<br>
F-TNT-01<br>
D-TNT-02 · D-TNT-34

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `counter_id` PK | integer | N | 없음 | 발급기 키 1 | 01 |
| `last_issued` | integer | N | 없음 | 마지막 부여 번호, 최초 0 | 01 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 5장 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 5장 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 동작 및 조회 | 근거² |
|---|---|---|---|---|
| PK | `pk_tenant_counter` | `PRIMARY KEY (counter_id)` | 행 식별 | 공통 규격 5장 · 식별 설계안 |
| CHECK | `ck_tenant_counter_counter_id_range` | `CHECK (counter_id >= 0)` | 음수 차단 | D 02 · 구현 제안 |
| CHECK | `ck_tenant_counter_last_issued_range` | `CHECK (last_issued >= 0)` | 음수 차단 | D 34 · 구현 제안 |
| CHECK | `ck_tenant_counter_one` | `CHECK (counter_id=1 AND last_issued<=999)` | 같은 행의 값·상태 일관성 | D 02 · 검사식 제안 |

### 3.12 deployment_cancel_request

배포 중단 요청과 최초 결과 · F-TNT-19 운영 중지·종료 예정 적용 · D-TNT-59

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `request_event_id` PK | uuid | N | 없음 | EV-TNT-07의 eventId | 19 |
| `job_id` FK | varchar(40) | N | 없음 | 대상 배포 작업 | 19 |
| `requested_at` | timestamptz | N | 없음 | 해당 중단 요청 시각 | 19 |
| `result` | varchar(32) | Y | 없음 | 최초 중단 결과 | 19 |
| `failure_reason` | text | Y | 없음 | 최초 중단 결과의 사유 | 19 |
| `checked_at` | timestamptz | Y | 없음 | 최초 결과 확인 시각 | 19 |

등록 취소 시 원래 배포 작업의 첫 중단 요청 시각은 유지한다. 시도별로 아웃박스와 함께 한 행을 기록한다. `job_id`로 지자체와 DEPLOY 유형을 대조하고 회신은 요청 번호·작업 번호와 `result IS NULL` 조건으로 한 번만 갱신한다. `ck_cancel_outcome`은 대기 중 결과 필드를 모두 비워 두고 회신 시 결과·확인 시각을 요구한다. `ix_cancel_job`으로 한 작업의 시도를 찾는다.

### 3.13 gateway_evidence

Gateway 검증과 무효화 · F-TNT-12 정리 확인 · D-TNT-60

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `gateway_check_id` PK | bigint | N | IDENTITY | 증빙 행 번호 | 12 |
| `history_id` FK | bigint | N | 없음 | 실제 종료 적용 이력 | 12 |
| `verification_type` | varchar(32) | Y | 없음 | 검증 유형, 실제 차수의 무효화 선도착 시 미상 | 12 |
| `verify_round` | bigint | Y | 없음 | 중앙 인수 검증 차수, NEVER_DEPLOYED만 NULL | 12 |
| `observation_id` | text | Y | 없음 | 독립 관측 참조, 완료 시 필수 | 12 |
| `deployment_evidence_id` | text | Y | 없음 | 미배포 증빙 참조, 미배포 완료 증빙에만 필수 | 12 |
| `evidence_id` | text | N | 없음 | 인프라 증빙 번호 | 12 |
| `gateway_results` | jsonb | Y | 없음 | 두 Pod별 지역 차단·유형별 중앙 응답·타 지역 검증 | 12 |
| `verified_at` | timestamptz | Y | 없음 | 인프라 최종 확인 시각 | 12 |
| `invalidation_reason` | varchar(32) | Y | 없음 | 증빙 무효화 사유, HISTORY_ACCESS_CHANGED 포함 | 12 |
| `invalidated_at` | timestamptz | Y | 없음 | 증빙 무효화 시각 | 12 |

지자체·종료 적용 번호로 `status_history`의 실제 종료 행을 찾는다. `uq_gateway_evidence`로 같은 종료 건과 증빙 번호를 한 번만 저장한다. 같은 차수에서 증빙을 교체해도 이전 번호의 이력을 유지한다.

- `ck_gateway_scope`는 [EV-INF-04](Tenant_API명세서.md#gateway-evidence)의 검증 유형과 차수·독립 관측·미배포 참조를 검사한다. `NEVER_DEPLOYED`만 차수가 없고 완료 시 미배포 증빙이 필요하다. 나머지는 1 이상 9007199254740991 이하의 실제 차수다.
- `ck_gateway_results`는 완료 시각과 함께 서로 다른 두 UID와 동일 설정 버전을 요구한다. `valid_gateway_result`는 Pod마다 9개 필드로 지역 410·전달 0건, 중앙 실제 처리, 타 지역 성공을 확인한다. 중앙 상태와 업무 코드는 `WITH_HISTORY` 200·null, `ZERO_HISTORY`·`WITHDRAWN_ONLY`·`EXPIRED_ONLY` 404·`RNT_RIDE_NOT_FOUND`, `NEVER_DEPLOYED` 409·`RNT_DETAIL_NOT_SWITCHED`만 허용한다. 완료 수신 시에는 유형별 응답과 시각 형식·순서를 확인한다. 저장한 증빙을 철거 승인에 사용할 때 [유형별 근거](Tenant_API명세서.md#api-tnt-35)와 대조한다. 관측 번호만 있거나 승인 설정·대상 Pod·처리 기록을 독립적으로 확인할 수 없으면 승인하지 않는다.
- `ck_gateway_invalidation`은 무효화 시각과 사유(`CONFIG_CHANGED`, `ROLLBACK`, `POD_REPLACED`, `HISTORY_ACCESS_CHANGED`)를 함께 요구한다. EV-INF-05가 먼저 오면 완료 시각·결과·두 참조는 비운다. 명시적 null 차수는 미배포 유형으로만 구분하고 실제 차수면 유형을 비운다. 이 행은 미배포 판정이나 승인 근거가 될 수 없다. `trg_guard_evidence`는 완료 내용 변경과 무효화 후 갱신을 막는다. 지연·중복 완료로 복원하지 않는다.

### 3.14 teardown_approval

철거 승인 이력 · F-TNT-12 정리 확인 · D-TNT-60

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 뜻·단위·원본 | 사용 기능¹ |
|---|---|---|---|---|---|
| `approval_id` PK | bigint | N | IDENTITY | 승인 순번 | 12 |
| `job_id` FK | varchar(40) | N | 없음 | 동일 종료 건의 철거 작업 | 12 |
| `gateway_check_id` FK | bigint | N | 없음 | 승인한 검증 증빙 | 12 |
| `approved_at` | timestamptz | N | 없음 | Tenant 승인 시각 | 12 |

`uq_teardown_once`는 번호를 재사용하지 않는 지자체에 철거 작업 하나만 허용한다. `uq_teardown_approval_evidence`로 한 증빙의 중복 승인을 막는다. 지자체 행 잠금 후 같은 작업에 새 승인 행을 추가한다. `ix_teardown_approval_latest`로 가장 큰 승인 순번 한 건을 먼저 찾고, 그 뒤에 무효화 여부를 검사한다. 무효화 시 과거 승인으로 돌아가지 않는다. 현재 검증 유형·차수(미배포는 별도 증빙)와 설정, 업무별 선행 조건은 승인·재승인·실행 직전 조회마다 다시 확인한다.

**연동 이력 보호**

- 배포 중단 요청의 `trg_guard_cancel`은 `guard_infra_record`로 대상이 배포 작업(`DEPLOY`)인지 확인한다. 요청 번호·작업 번호·요청 시각을 유지한 미회신 건만 갱신할 수 있다.
- Gateway 증빙의 `trg_guard_evidence`는 `guard_gateway_evidence`로 연결된 `status_history`가 실제 종료(`ENDED`) 이력인지 확인한다. 갱신은 무효화 사유와 시각을 처음 기록할 때만 허용하며 완료 내용을 포함한 나머지 값은 그대로 둔다.
- 철거 승인의 `trg_guard_approval`은 `guard_teardown_approval`로 FINAL 통과 이력의 작업·증빙을 대조하고 같은 지자체의 정리 완료·최신 종료 이력과 유효한 증빙이 연결된 대기 작업에만 이력을 추가한다. 승인 시 서비스가 지자체와 작업·증빙을 같은 순서로 잠그고 [API-TNT-34](Tenant_API명세서.md#api-tnt-34)의 나머지 조건을 검사한다. 승인과 실제 삭제 사이에 바뀐 상태는 삭제 직전에 다시 대조한다.

**선행 조건 대조(안)** · HANDOVER·PRESERVE는 전체 확인(ALL)을 포함해 대상별 최신 시도가 모두 통과해야 한다. HANDOVER의 SCOPES는 두 제공자의 전체 범위를 대조한 참조로, `[종료 적용 번호, [[기관, 이관], …]]`을 기관·이관순으로 정렬한 PostgreSQL `jsonb::text`다. 계정 증빙과 집합이 같아야 하며 양쪽 모두 범위가 없을 때만 빈 배열을 쓴다. 각 범위의 READBACK 키는 같은 형식의 `["MIGRATION", 종료 적용 번호, 기관, 이관, 서비스, 업무]`다. BILLING·RENTAL·PAYMENT·MILEAGE의 MIGRATION과 MILEAGE의 ADJUSTMENT를 각각 확인한다. 누락은 0건으로 간주하지 않는다. 마감·인계·보존·계정·이관 증빙은 정리 완료 이후부터 인프라 최종 확인까지의 자료를 사용한다.

독립 관측을 EV-INF-04와 대조한 GATEWAY 시도는 대상 키 `OBS:<gateway_check_id>`와 관측 참조를 남긴다. FINAL의 대상은 INFRA이며 작업 번호와 증빙 번호를 연결한다. `uq_teardown_resend`는 EV-TNT-08을 지자체·철거 작업당 하나로 제한하고 `trg_retain_teardown_resend`가 결과 대기 중 발송 원본의 정리를 막는다.

### 3.15 rental_handover_check

| 열 | 타입 | NULL | 기본값 | 설명 | 기능 |
|---|---|---|---|---|---|
| `history_id` PK·FK | bigint | N | 없음 | 실제 종료 적용 이력 | 12 |
| `attempt_no` | bigint | N | 없음 | 종료 건별 갱신 시도 번호 | 12 |
| `attempt_started_at` | timestamptz | N | 없음 | 최근 갱신 시작 시각 | 12 |
| `status` | varchar(32) | N | 없음 | 최근 갱신 결과 또는 진행 상태 | 12 |
| `rental_checked_at` | timestamptz | Y | 없음 | Tenant 마지막 정상 확인 시각 | 12 |
| `verify_round` | integer | Y | 없음 | 중앙 인수 검증 차수 | 12 |
| `is_passed` | boolean | Y | 없음 | 검증 당시 통과 여부 | 12 |
| `verified_at` | timestamptz | Y | 없음 | 중앙 인수 검증 시각 | 12 |
| `source_count` | integer | Y | 없음 | 원본 건수 | 12 |
| `received_count` | integer | Y | 없음 | 중앙 인수 건수 | 12 |
| `missing_count` | integer | Y | 없음 | 누락 건수 | 12 |
| `mismatch_count` | integer | Y | 없음 | 불일치 건수 | 12 |
| `query_results` | jsonb | Y | 없음 | 시민·지자체 관리자·중앙 관리자별 검증 건수와 성공 여부 | 12 |
| `is_switched` | boolean | Y | 없음 | 조회 전환 여부 | 12 |
| `switched_at` | timestamptz | Y | 없음 | 조회 전환 시각 | 12 |
| `invalidated_at` | timestamptz | Y | 없음 | 검증 무효화 시각 | 12 |
| `has_linked_rides` | boolean | Y | 없음 | 확인 당시 회원 연결 대여 존재 여부 | 12 |
| `has_viewable_rides` | boolean | Y | 없음 | 확인 당시 시민 상세 조회 가능 대여 존재 여부 | 12 |
| `tenant_id` UK | varchar(3) | N | 없음 | 이전 지자체 번호 | 12 |
| `end_applied_no` UK | bigint | N | 없음 | 실제 종료 적용 번호 | 12 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 12 |
| `updated_at` | timestamptz | N | now() | 갱신 시각 | 12 |

`uq_rental_handover_check_end`는 지자체·종료 적용 번호 쌍의 중복을 막는다. `trg_rental_check_scope`는 두 값이 같은 종료 이력을 가리키는지 확인하고 다른 이력으로 바꾸지 못하게 한다.

실제 종료 건은 `status_history`의 유일한 지자체 번호·적용 번호 쌍으로 찾는다. `history_id`를 PK와 FK로 함께 쓴다. 갱신 전과 저장 직전에 현재 종료 이력·정리 완료를 대조한다. 시도 번호가 다른 응답과 과거 차수는 반영하지 않는다.

`CHECKING`은 확인 중, `CHECKED`는 정상 확인, `NO_RECORD`는 기록 없음, `MISMATCH`는 대상 불일치, `INVALID`는 응답 모순·누락, `FAILED`는 호출 실패다. 정상 확인 이외에는 이전 정상 자료와 확인 시각을 그대로 두고 판정에서 제외한다. 정상 확인도 [유효성 조건](Tenant_API명세서.md#tnt-rental-check)을 따로 확인한다.

## 4. 다른 서비스의 사본

| 저장 위치 | 원본·ID | 수신·초기 조회 | 비교 기준 | 복구 |
|---|---|---|---|---|
| rental_handover_check | 중앙 rental | API-RNT-55 | 실제 종료 건·검증 차수·갱신 시도와 확인 시각 | 다음 요청에서 별도 갱신, 이전 성공으로 승인하지 않음 |
| pending_preparation | Account 지자체 MASTER | EV-ACC-07 | 지자체 번호·이벤트 ID | F-TNT-11·17에서 재검사 |
| activation_request | Policy 원본 차수·확정 버전, Integration 전환 판정 | API-POL-17·API-ITG-08 | 제출·수락 각각 검증. 전환 지역은 제출 때 계정 사전 등록 완료, 수락 때 이관 준비 완료(`READY`)를 요구하고(D-TNT-54) 제출 때의 사유는 `migration_reason`에 남김. 같은 차수의 버전 변경이나 차수 역행은 확인 불가 | 수락 실패 시 대기 유지 후 다시 조회. trg_activation_evidence로 제출·수락 근거 고정 |
| status_delivery_ack | 지역 Rental | EV-RNT-13 | 지역·변경 번호 | F-TNT-20 재전송 |
| infrastructure_job | 인프라 작업 | EV-INF-01 배포·철거 결과 | 지자체·현재 작업 일치 | F-TNT-17 또는 동일 작업 결과 재확인 |
| decommission_check_history | Rental·Report·FieldOps 종료 반영과 인프라 증빙 | F-TNT-12, 실제 종료 확정 번호 | 검증 대상·시도 번호·마감일 | 최신 시도 대기·무응답 시 철거 차단, 인계·재조회 및 경로 확인(방식 제안) |
| operation_history | Station EV-STN-03 | F-TNT-15 E3 | 지자체·정정 번호·작업 종류 | 최초 EV-TNT-03, 정정 후 재발 EV-COM-01 한 번. 이전 번호·중복 무시 |
| decommission_check_history | 지역 integration·중앙 account → tenant | F-TNT-12, API-ACC-77과 지역 증빙 조회(제안) | ACCOUNT_PROOF는 종료 적용 번호·기관·이관별 최신 check_id와 evidence_ref 사용 | 양쪽 전체 범위를 먼저 대조한다. `account_proof_matches`로 건수·번호 집합·인수 참조·시각과 인수 당시 저장 결과 7종을 확인한다. `WAITING`과 `NONE`도 증빙이 맞으면 인수 건수에 포함하되 계정 등록·회원 이관 성공으로 세지 않는다. 인수 0건도 `guidance_matches`로 두 명단 요약을 검증한다. 계정 요청 번호·회원 원문은 저장하지 않는다 |
| decommission_check_history | tenant → billing·mileage·지역 rental·payment | [F-TNT-12 이관 결과 검증](Tenant_API명세서.md#tnt-migration-readback) | READBACK의 target_key는 이관 검증 전용 접두어와 실제 종료 적용 번호·기관·이관·서비스·업무의 조합. 마일리지 이관과 정정 분리 | 계정 전용 열은 NULL이다. 같은 대상의 가장 큰 check_id가 PASS이고 evidence_ref의 목록 버전·건수와 요청별 결과가 검증돼야 한다. 0건도 증빙 필수. 검증 통과와 이관 성공을 구분한다. 지역 rental은 철거 전만 조회한다 |

## 5. 공통 테이블

[공통 규격 10장](../공통_API·DB규격.md#10-공통-테이블)에 따른 서비스별 독립 테이블이다. 쓰기 성공과 같은 트랜잭션에 넣는다.

| 테이블 | 사용 | 적용 업무 |
|---|---|---|
| outbox_event | 사용 | EV-TNT-01~04, 발급 가능 EV-TNT-05(내부 채택, 공통 표기는 안), 지역 서비스 배포·철거 요청 EV-TNT-06, 배포 중단 요청 EV-TNT-07 및 경보. 상태는 DB 확정 후 Redis에 반영 |
| processed_event | 사용 | 동일 이벤트 ID 차단. 다른 봉투로 재전송된 건은 업무 키와 버전도 검사 |
| idempotency_key | 사용 | 고유 업무 키가 없는 변경의 확정 응답만 보관. 인증 비밀과 일회 비밀번호는 저장 금지 |

| 수신 또는 변경 | 중복·순서 판정 키 | 재처리 기준 |
|---|---|---|
| EV-ACC-07 | processed_event와 pending_preparation.tenant_id | 발급 결과 선도착 대조 후 준비 전환 한 번 |
| EV-RNT-13 | status_delivery_ack(tenant_id, change_no) | 해당 변경의 미확인 건만 닫음 |
| EV-TNT-04·05 | 최초 발생 시각부터 24시간 미만. 배포 안내는 tenant_id·job_id로 식별 | 발행 대기 행은 최초 한 번만 생성한다. 재전송은 기존 봉투와 기한을 유지한다 |
| 배포 장애 해소와 실패 결과 | tenant_id, current_deployment_job_id, recovery_notified_at | F-TNT-17에서 지자체 행을 잠그고 둘 다 확인한 현재 실패 작업만 한 번 교체. 중단·종료·철거 차단 기록을 확인하고 이전 작업의 실패 근거와 해소 시각은 유지 |
| 배포 결과 및 변경 API | 현재 job_id와 지자체, 화면 version | F-TNT-17의 이전 작업 무시. F-TNT-05·06·07·16은 기준 버전 충돌 거절 |
| 이름 충돌 복구 | 발신 관할과 봉투를 대조하고 공통 처리기가 `processed_event`를 한 번 기록한다. `apply_name_conflict`는 같은 트랜잭션에서 지자체 행을 잠그고 원본을 확인한다. 철거 완료 기록도 같은 잠금을 쓴다. 기존 직접 호출용 `record_name_conflict`는 중복을 거른 뒤 같은 함수를 호출한다 | 종료·정리 후에도 철거 완료 전까지 허용. 현재 번호만 처리해 정보 번호만 증가. `CORRECT`·`NAME_ALERT` 결과별 outbox를 같은 트랜잭션에서 저장. `IGNORE`는 발행 없음 |

## 6. 보존과 삭제

| 대상 | 보존 기준 | 만료·탈퇴·철거 처리 | 근거 |
|---|---|---|---|
| 지자체·작업 및 적용 이력 · tenant, operation_history, status_history | 등록부터 중앙 유지 | 번호 재사용 금지. 철거 시에도 중앙 기록 유지. 구체 기간 협의 | D-TNT-02·35·47 |
| 요청·예약·인프라·검증·전달 확인 · activation_request, status_reservation, infrastructure_job, decommission_check_history, status_delivery_ack | 감사·복구 기간 미정 | 결과 확정 뒤 증빙과 함께 보존, 일괄 연쇄 삭제 금지 | D-TNT-35·46·49 |
| 선도착 보류 · pending_preparation | 유효한 재검사까지 | 처리 또는 종료 확정과 함께 제거 | F-TNT-11·17 |
| tenant_counter | 서비스 존속 중 고정 | 지역 철거·재등록 때 초기화하거나 삭제하지 않음 | D-TNT-02·34 |
| status_delivery_ack | 수신·대조 완료까지 최소 유지 | 지연 회신은 같은 변경 번호만 닫음. 정리 뒤 원본 이력보다 먼저 파기 가능, 기한 협의 | D-TNT-46 |
| deployment_cancel_request, gateway_evidence, teardown_approval | 중단 결과 재전송과 철거 이력 대조 | 철거 뒤에도 최초 결과·무효화·승인 이력을 보존한다. 시민 식별값·인증정보는 저장하지 않는다. 원본 보존 기한은 별도 협의 | D-TNT-59·60 |
| operation_change_detail | 부모 작업 감사 기한 | 원본 공문은 외부 관리. 변경 상세와 적용 사슬을 먼저 검토한 후 승인 범위만 파기 | D-TNT-35·47 |
| outbox_event / processed_event / idempotency_key | 공통 규격 10장 기한은 제안 | 처리 중 행 제외. 재수신 시 업무 키·버전·폐쇄 여부를 다시 검사한다. 확정 응답에서 비밀·단기 자격 제외 | 공통 규격 10장 |
| 공통 | 전송 후 7일 · 수신 후 30일 · 멱등 키 24시간 모두 제안 | 만료 배치. 미전송 또는 미해결 건 제외 | 공통 규격 10장 |

## 7. 미정 및 협의 제안

| 검토 사항 | 영향 범위 | 협의 대상 | 시점 |
|---|---|---|---|
| 지역 증빙 조회 규격과 분할 방식, 독립 관측·미배포 증빙 전달과 원본 보존 기간·권한 | decommission_check_history, gateway_evidence | 인프라·지역 서비스 | 실연동 전 |
| [제안] 정정본 도착 전 지역 준비 완료 보류와 동시 변경 검증 | activation_request | Integration·공통 설계 | 전환 시험 전 |
| 제출 직전은 계정 사전 등록 완료, 수락 직전은 이관 준비 완료를 요구(D-TNT-54, 12/22 확정). `migration_check`의 `PASS`를 제출 수준과 개시 수준으로 나눌지 검토 | activation_request | 규성·Integration | 전환 시험 전 |
| [제안] 30초 하한, 1분 갱신, 경보·재전송 기한, 이름 정정 재발행 | 예약·사본 확인·이력 | Rental·Station·인프라 | 연동 시험 전 |
| [제안] 적용 이력 보존 기간·지역 정리 검증 보관 | status_history 등 | 운영·감사 | 파기 정책 확정 전 |
| [제안] 899 경보와 공통 설계의 EV-TNT-05 표기 | 경보 기준·공통 계약 상태 | 인프라·공통 설계 | 발행 시험 전 |
