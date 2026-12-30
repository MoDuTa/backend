# 자전거(bike) 서비스 ERD

- 작성일 2026-12-18 · 수정일 2026-12-23 · 검토용 초안
- 담당 최환우 · [PostgreSQL 테이블 생성 SQL](./Bike_ERD.sql)
- 기준 [자전거 기능명세서](./Bike_기능명세서.md) · F-BIK-01~10, D-BIK-01~45
- PostgreSQL 지역 스키마 `r{지자체 번호}_bike` · 예시 `r001_bike` · DB 계정 `r001_bike_app`
- [공통 API·DB 규격](../공통_API·DB규격.md) 5·7·10장을 적용한다. 단말 이전 시 검수 범위는 7장, 후속 작업과 검증은 부록을 참조한다. 업무상 지자체 번호는 지역 스키마에서 식별하며 다른 지역과 조인하지 않는다.

## 1. 전체 그림

```mermaid
erDiagram
    bike ||--o{ bike_type_change : "종류 변경"
    bike ||--o{ device_binding : "단말 연결"
    bike ||--o{ bike_reason : "점검과 단말 확인"
    bike_reason ||--|{ reason_change : "순번별 처리"
    maintenance_center ||--|{ center_change : "버전별 변경"
    maintenance_center ||--o{ repair_task : "고장 입고"
    bike ||--o{ repair_task : "반복 입고"
    repair_task ||--o{ repair_submission : "결과 제출"
    repair_submission |o--o| repair_submission : "직전 거절 확인"
    repair_submission ||--o{ submission_reason : "해제 대상 선택"
    bike_reason ||--o{ submission_reason : "선택 순번"
    repair_submission |o--o{ reason_change : "정비로 해제"
    bike_import_job ||--|{ bike_import_batch : "접수 묶음"
    bike_import_batch ||--|{ bike_import_row : "원본 행"
    bike_import_row ||--o{ bike_import_attempt : "저장과 재개"
    bike |o--o| bike_import_row : "등록 성공"
    tenant_snapshot ||--o| registration_block : "종료 시 차단"
    bike {
        varchar bike_id PK
    }
    bike_type_change {
        varchar change_id PK
        varchar bike_id FK
    }
    device_binding {
        varchar binding_id PK
        varchar bike_id FK
    }
    bike_reason {
        varchar reason_id PK
        varchar bike_id FK
    }
    reason_change {
        varchar change_id PK
        varchar reason_id FK
        varchar submission_id FK
    }
    maintenance_center {
        varchar center_id PK
    }
    center_change {
        varchar center_id PK, FK
        bigint center_version PK
    }
    repair_task {
        varchar intake_id PK
        varchar bike_id FK
        varchar center_id FK
    }
    repair_submission {
        varchar submission_id PK
        varchar intake_id FK
        varchar reviewed_submission_id FK, UK
    }
    submission_reason {
        varchar submission_id PK, FK
        varchar reason_id PK, FK
    }
    bike_import_job {
        varchar job_id PK
    }
    bike_import_batch {
        varchar job_id PK, FK
        integer batch_no PK
    }
    bike_import_row {
        varchar job_id PK, FK
        integer row_no PK
        integer batch_no FK
        varchar bike_id FK
    }
    bike_import_attempt {
        varchar job_id PK, FK
        integer row_no PK, FK
        bigint resume_seq PK
    }
    tenant_snapshot {
        smallint singleton_id PK
    }
    registration_block {
        smallint singleton_id PK, FK
    }
    ops_alert {
        varchar alert_id PK
    }
```

그림은 지역 내부 관계만 표시한다. 공통 테이블은 5장에 적는다. 사유 이력은 정비 제출 없이도 만들어지며, 정비로 해제한 이력만 해당 제출을 참조한다. 일괄 등록 한 행에는 성공했을 때만 자전거 한 대가 연결된다.

## 2. 테이블 목록

| 테이블 | 뜻 | 기능명세서 0.2의 데이터 | 스키마 | 예상 건수 |
|---|---|---|---|---|
| `bike` | 등록된 자전거 한 대 | 자전거 | `r{지자체 번호}_bike` | 직접 등록 + 일괄 등록 성공 대수 |
| `bike_type_change` | 실제로 종류가 바뀐 기록 한 건 | 자전거 | `r{지자체 번호}_bike` | 종류 변경 횟수 |
| `device_binding` | 단말과 자전거의 연결 한 번, 종료된 연결도 보존 | 단말 연결 | `r{지자체 번호}_bike` | 최초 연결 + 실제 교체 횟수 |
| `bike_reason` | 사유 하나의 마지막 순번과 현재 상태. 미회수는 근거별 한 건 | 자전거·미회수 전환 근거 | `r{지자체 번호}_bike` | 자전거별 받은 사유 수와 별개 미회수 근거 수의 합 |
| `reason_change` | 수신한 순번별 반영 판단 또는 정비에 따른 실제 해제 한 건 | 자전거·미회수 전환 근거 | `r{지자체 번호}_bike` | 신규 반영 순번 수 + 정비 해제 횟수 |
| `maintenance_center` | 정비센터 한 곳의 최신 정보 | 정비센터 | `r{지자체 번호}_bike` | 등록된 센터 수 |
| `center_change` | 생성 및 각 변경 시점의 센터 원본 한 건 | 정비센터 | `r{지자체 번호}_bike` | 센터별 실제 버전의 합 |
| `repair_task` | 고장 입고 한 건에서 시작한 정비 작업 | 정비 작업 | `r{지자체 번호}_bike` | 중복 제거한 유효 고장 입고 수 |
| `repair_submission` | 관리자의 정비 결과 제출 한 번과 최초 응답 | 정비 작업 | `r{지자체 번호}_bike` | 각 입고의 실제 제출 횟수 합계 |
| `submission_reason` | 특정 제출에서 선택한 점검 사유와 그때의 순번 | 정비 작업·미회수 전환 근거 | `r{지자체 번호}_bike` | 제출마다 선택한 사유 수의 합. 선택 없이도 제출 가능 |
| `bike_import_job` | 한 지역에서 자전거 단계로 받은 작업 | 일괄 등록 작업 | `r{지자체 번호}_bike` | 자전거 등록 작업 수 |
| `bike_import_batch` | 작업 안에서 한 번 접수한 묶음 | 일괄 등록 작업 | `r{지자체 번호}_bike` | 작업별 접수 묶음 수의 합 |
| `bike_import_row` | 원본 입력 행과 발급받은 자전거의 대응 | 일괄 등록 작업 | `r{지자체 번호}_bike` | 접수한 원본 행 수 |
| `bike_import_attempt` | 최초 시도 또는 특정 재개 순번에 포함된 한 행 | 일괄 등록 작업·등록 차단 이력 | `r{지자체 번호}_bike` | 최초 대상 행 + 각 재개 대상 행 수 |
| `tenant_snapshot` | 이 지역의 적용 상태와 다음 예약 한 건 | 지자체 상태와 예정 | `r{지자체 번호}_bike` | 초기 동기화 후 지역마다 한 건 |
| `registration_block` | 실제 운영 종료를 확인한 뒤의 등록 차단 근거 | 등록 차단 이력 | `r{지자체 번호}_bike` | 종료 전 0건, 종료 뒤 1건 |
| `ops_alert` | 같은 업무 원인에 대한 최초 경보 요청 한 건 | 운영 경보 요청 | `r{지자체 번호}_bike` | 경보 사유별 고유 원인 수 |

단말 연결·교체는 저장 결과만 5장의 공통 멱등 키로 확인한다. 정비 결과의 처리 단계는 3.9의 제출 기록으로 구분한다. 실제 운영 대수와 누적 기간은 부록의 검증에서 측정한다. NF-BIK-04의 45,000대는 대량 등록 검증 조건으로만 쓴다.

## 3. 테이블 정의

일반 업무 번호는 발급 서비스가 생성한 UUIDv7 문자열을 `varchar(40)`에 저장한다. 고유 형식이 있는 업무 번호는 발급 측 기준을 따른다. 물리 PK·FK 이름은 `pk_{table}`, `fk_{table}_{target}`으로 정하며, 타 서비스 번호는 논리 참조로 둔다(공통 1장·7.1).

모든 테이블의 `created_at`, `updated_at`은 각각 `timestamptz NOT NULL DEFAULT now()`이며, 변경 시 `updated_at`을 갱신한다. 컬럼 표에서는 생략한다. ‘쓰는 기능’에는 각 컬럼을 직접 기록·변경하거나 조회·대조하는 기능의 F-BIK- 뒤 두 자리 번호를 적는다. 예를 들어 등록 차단을 추가하는 기능은 10이고, 01·07은 차단 기록의 존재와 시각을 읽는다. 단일 기능 전용 이력은 모든 컬럼이 같은 기능에 속한다. N은 필수, Y는 비어 있을 수 있음, —는 기본값 없음이다. 업무 번호는 서비스가 발급하고 외부 관리자의 번호는 논리 참조만 한다. FK 삭제는 일괄 삭제 없이 제한한다. 상태·종류는 아래 목록만 CHECK로 허용한다. 여러 행을 확인하는 조건은 같은 트랜잭션에서 검증한다.

### 3.1 bike

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
|---|---|---|---|---|---|
| `bike_id` | varchar(40) | N | — | Bike가 발급하는 내부 자전거 ID | 01~04·06~09 |
| `bike_no` | varchar(10) | N | — | 몸체·QR·단말에 공통으로 쓰는 고정 식별번호 | 01~04·06~09 |
| `bike_type` | varchar(16) | N | — | 요금과 무관한 자산 종류 | 01·02·07 |
| `operation_status` | varchar(20) | N | `ACTIVE` | 현재 사유를 요약한 운영 상태 | 01·02·03·04·06·07·08 |
| `bike_version` | bigint | N | `1` | Rental·Simulator에 보낸 자산 사본의 기준 버전 | 01·03·04·06·07·08 |
| `registered_by` | varchar(40) | Y | — | 직접 등록 관리자 번호. 일괄은 3.13의 작업·원본 행으로 추적 | 01 |
| `registration_request_id` | varchar(40) | Y | — | 직접 등록 요청의 최초 Idempotency-Key(UUIDv7) | 01 |
| `registration_bike_type` | varchar(16) | Y | — | 직접 등록 당시의 정규화한 종류. 현재 종류가 바뀌어도 유지 | 01 |

- **PK** `bike_id`
- **유일 제약** `uq_bike_no (bike_no)`. 지역 번호는 배포 때 고정하고, 예를 들어 001 지역은 `bike_no ~ '^001-[0-9]{6}$'`와 일련번호 `000000` 제외를 함께 검사한다. 복구 시에도 같은 제약을 적용한다. 자전거 식별번호는 두 Pod가 같은 지역의 일련번호를 중복 발급하지 않도록 공유 시퀀스에서 번호를 받아 서비스가 접두사와 조합한다. `bike_no_seq`는 1~999999를 순환 없이 발급한다. 소진 시 해당 지역의 새 번호 발급을 중단하며 기존 번호는 변경·재사용하지 않는다. 지역별 고유 접두사와 지역 안의 유일 제약을 함께 써야 전국에서 중복되지 않는다(R-BIK-01, D-BIK-01·09).
- **직접 등록 중복 방지** `uq_bike_registration_request (registered_by, registration_request_id)`를 지역별로 유지한다. 직접 등록은 관리자·요청 고유값·최초 종류가 모두 필수이고 일괄 등록은 모두 NULL이다. 일괄 등록의 중복은 작업·원본 행으로 구분한다. 최초 종류는 저장할 때 현재 종류와 같아야 한다. 자전거 ID·등록 관리자·요청 고유값·최초 종류는 변경할 수 없다.
- **재요청** 공통 멱등 기록이 만료돼도 먼저 위 키로 자전거를 찾는다. 최초 종류가 같으면 원래 ID·식별번호를 돌려주고 다르면 거절한다. 종류 수정 이력이 있어도 현재 종류로 재판정하지 않는다. 두 Pod가 동시에 최초 등록을 시도하면 유일 제약으로 하나만 저장한다. 충돌한 쪽은 기존 행을 다시 읽어 같은 기준을 적용하며 EV-BIK-01도 한 번만 기록한다(F-BIK-01 자전거 신규 등록 E1·E4, 공통 규격 10장).
- **검사·값 목록** `bike_version >= 1`. `bike_type`은 `STANDARD` 일반형, `ELECTRIC` 전기형이다. `operation_status`는 `INSPECTION` 점검, `DEVICE_CHECK` 단말 확인 필요, `ACTIVE` 운영 순으로 사유를 평가한다. 단말 없는 ‘운영’도 허용한다. Rental의 ‘미배치’나 ‘대기’를 이 칸에 저장하지 않는다(D-BIK-02·04·35).
- **색인** `ix_bike_status_no (operation_status, bike_no)`로 상태별 대수와 식별번호순 목록을 읽는다(D-BIK-32). 식별번호 중간 부분 검색은 이 색인만으로 빨라진다고 가정하지 않는다.
- **동시 갱신** 자전거 행을 잠근 뒤 사유·단말을 갱신하고 남은 사유에서 운영 상태를 계산한다. 사본 값이나 반영 순번이 달라지면 변경 한 건에 버전을 1 올리고 EV-BIK-01을 함께 기록한다. 종류만 바꾸거나 같은 순번을 재통지할 때는 올리지 않는다. 종류를 수정할 때는 사본 버전 대신 조회한 종류를 잠금 후 현재 값과 대조한다(D-BIK-20·25·26).

### 3.2 bike_type_change

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
|---|---|---|---|---|---|
| `change_id` | varchar(40) | N | — | 변경 기록 번호 | 02 |
| `bike_id` | varchar(40) | N | — | 변경한 자전거 | 02 |
| `before_type` | varchar(16) | N | — | 변경 전 종류 | 02 |
| `after_type` | varchar(16) | N | — | 변경 후 종류 | 02 |
| `changed_by` | varchar(40) | N | — | 수정한 지역 관리자 번호 | 02 |
| `change_reason` | text | N | — | 관리자가 남긴 수정 이유 | 02 |

- **PK** `change_id`
- **FK** `bike_id → bike.bike_id`. **검사** 종류는 3.1 값만 허용한다. `before_type <> after_type`이고 이유는 공백일 수 없다. 수정 시각은 `created_at`이다. 같은 종류로 정규화되면 이력을 남기지 않는다. 수정 이유는 점검 사유와 분리한다(F-BIK-02 4단계, D-BIK-35).
- **색인** `ix_type_change_bike (bike_id, created_at DESC)`로 자전거별 변경 근거를 확인한다(D-BIK-32·35).

### 3.3 device_binding

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
|---|---|---|---|---|---|
| `binding_id` | varchar(40) | N | — | 소속 자전거 상세와 단말 교체에서 대조하는 연결 이력 번호 | 02·03·07 |
| `bike_id` | varchar(40) | N | — | 단말을 연결한 자전거 | 02·03·04·06·07·08 |
| `device_id` | varchar(40) | Y | — | 직접 연결·교체 시 필수인 새 단말 번호. 파일 최초 연결 시 없음 | 02·03·07 |
| `key_fingerprint` | varchar(64) | N | — | 공개키 32바이트의 SHA-256 소문자 16진수. 분실·탈취 키의 재연결 차단에 사용 | 03·07 |
| `public_key` | bytea | Y | — | 검증에 쓰는 공개키. 폐기·만료 정리 시 제거 | 03·04·06·07·08 |
| `key_state` | varchar(12) | N | `CURRENT` | 현재·직전·재사용 보류·사용 종료 구분 | 02·03·04·06·07·08 |
| `bound_at` | timestamptz | N | — | 연결을 저장한 시각 | 02·03·07 |
| `unbound_at` | timestamptz | Y | — | 교체 또는 단독 차단으로 현재 연결이 끝난 시각 | 03 |
| `expires_at` | timestamptz | Y | — | 직전 키의 고정 만료 시각 | 02·03·04·06·08 |
| `revoked_at` | timestamptz | Y | — | 사고 교체나 단독 차단으로 기존 키의 검증을 중단한 시각. 정상 만료 시 없음 | 03 |
| `revocation_reason` | varchar(16) | Y | — | LOST·STOLEN은 사고 단말 키, PREV_LOST·PREV_STOLEN은 함께 제외한 직전 키 | 03·07 |
| `change_kind` | varchar(16) | N | — | 최초 연결 또는 교체 구분 | 03·07 |
| `change_reason` | text | Y | — | 교체일 때 필수인 사유 | 03 |
| `bound_by` | varchar(40) | Y | — | 직접 연결·교체를 요청한 관리자 번호. 파일 최초 연결 시 없음 | 03 |
| `incident_request_id` | varchar(40) | Y | — | 단독 차단에 성공한 요청 키(UUIDv7) | 03 |
| `incident_by` | varchar(40) | Y | — | 단독 차단을 요청한 소속 관리자 번호 | 03 |
| `incident_kind` | varchar(16) | Y | — | 해당 연결 자체의 단독 사고 구분 LOST·STOLEN | 03 |
| `incident_at` | timestamptz | Y | — | 단독 차단 시각. 재사용 보류 뒤 분실했다면 최초 중단 시각과 다름 | 03 |

- **PK** `binding_id`
- **FK** `bike_id → bike.bike_id`. 새 연결의 `change_kind`는 `INITIAL` 최초, `REPLACE` 일반 교체, `LOST` 분실 교체, `STOLEN` 탈취 교체다. 직접 연결·교체는 `device_id`와 인증된 관리자 `bound_by` 모두 필수이며 공백을 허용하지 않는다. 두 값 모두 없는 경우는 파일 최초 연결뿐이다. 교체 시 비어 있지 않은 `change_reason`도 필수다(D-BIK-11).
- **키 검증** `CURRENT`는 공개키만 있고 해제·만료 시각이 없다. `PREVIOUS`는 공개키와 두 시각이 있고 `expires_at = unbound_at + interval '24 hours'`이다. 두 상태 모두 공개키 바이트와 지문을 대조한다. `HELD`(재사용 보류)와 `RETIRED`(사용 종료)는 공개키가 없고 해제 시각이 있다. 정상 만료는 `revoked_at`과 `revocation_reason`을 모두 비운다.
- **분실·탈취 교체** 교체 저장 시각을 기존 현재 키의 `unbound_at`과 `revoked_at`에 기록한다. 이 키는 `RETIRED`와 `LOST` 또는 `STOLEN`을 기록하고 영구 차단한다. 유효한 직전 키도 같은 시각에 검증을 중단하되 기존 해제·만료 시각을 보존하고 `HELD`와 `PREV_LOST` 또는 `PREV_STOLEN`을 기록한다. 두 키의 원문을 즉시 지운다. 새 키는 중단 이력 없이 `CURRENT`로 둔다. `guard_binding_fingerprint`는 원문을 지울 때도 지문 변경을 막는다. `guard_revoked_binding`은 중단 이력 삭제와 중단 정보 변경을 막는다(D-BIK-11).
- **교체 없는 사고 차단** API-BIK-20은 소속과 권한을 확인하고 자전거와 지정한 연결을 잠근다. 현재 키는 교체와 같은 방식으로 제외하되 새 연결은 만들지 않는다. 직전 키가 사고 대상이면 현재 키는 유지하고 해당 행만 즉시 `RETIRED`로 바꾼다. 유효한 직전 키는 원문을 제거하고 기존 해제·만료 시각을 보존하며 `revoked_at`·`revocation_reason`에 이번 사고를 기록한다. `HELD` 상태에서 원래 만료 전 사고가 나면 최초 중단 근거는 보존하고 단독 차단 이력만 추가한다. 자전거를 잠근 뒤 읽은 DB 시각을 `incident_at`에 기록하고, `guard_revoked_binding`도 이 시각이 `expires_at`보다 이른지 확인한다(D-BIK-11). 이후에는 만료 정리로도 지문을 해제하지 않는다.
- **단독 차단 이력** `ck_incident`에 따라 네 필드는 모두 없거나 모두 있다. 성공은 `uq_incident_request (incident_by, incident_request_id)`로 한 번만 저장한다. 동일 자전거·연결·사고 구분이면 당시 차단 결과만 반환한다. 다르면 거절한다. 사고 이력은 삭제하거나 변경하지 않는다. 유효 키 목록이 변경될 때만 자전거 버전과 EV-BIK-01을 함께 한 번 저장한다(D-BIK-39).
- **유일 제약** `uq_binding_slot (bike_id, key_state)`는 현재와 직전 각 한 개, `uq_binding_device (device_id)`는 번호가 있는 현재 단말 한 건을 허용한다. `uq_binding_key (key_fingerprint)`는 현재·직전·보류 또는 `revocation_reason IN ('LOST','STOLEN')`이거나 `incident_at`이 있는 지문을 같은 지역에서 한 번만 허용한다. 두 Pod의 직접 연결·교체와 일괄 등록·재개가 경합해도 같은 키를 중복 저장할 수 없다(D-BIK-05·11).
- **지역 간 대조 범위** [공통 API·DB 규격 5장](../공통_API·DB규격.md#5-db와-redis)에 따라 다른 지자체의 스키마는 읽지 않는다. [Simulator ERD 3.1](../simulator/Simulator_ERD.md#31-virtual_device)의 `uq_vdev_fingerprint`는 같은 키를 두 번 적재하지 못하게 한다. [자전거 사본](../simulator/Simulator_ERD.md#39-bike_copy)의 지문은 현재 연결을 찾는 값이다. 이 두 테이블만으로는 지자체 간 단말 번호 중복이나 과거 분실·탈취 이력을 확인할 수 없다(D-SIM-20, [7장](#7-미정)).
- **교체·재사용** 3.1의 잠금 전에 요청 지문을 점유한 자전거도 찾아 자전거 ID 순으로 잠근다. 잠금 후 현재 연결과 지문·만료를 다시 확인한다. 만료 전 일반 재교체는 거절한다. 따로 사고가 없는 직전·보류 키는 기한 경과 후 10분 주기 정리(`ix_binding_expiry`) 전에도 `RETIRED`로 바꿔 재사용을 허용한다. 직전 키는 원문도 비우고 원래 자전거의 버전 변경과 EV-BIK-01을 함께 기록한다. 이미 제외한 보류 키의 정리만으로는 발행하지 않는다. 같은 자전거의 정리와 교체는 한 번에 저장·발행한다. 발행 실패 시 저장한 이벤트만 재전송한다(D-BIK-11·19·20·25).

### 3.4 bike_reason

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
|---|---|---|---|---|---|
| `reason_id` | varchar(40) | N | — | 순번을 따로 비교할 사유 기록 번호 | 02·04·06·08 |
| `bike_id` | varchar(40) | N | — | 대상 자전거 | 02·04·06·08 |
| `reason_type` | varchar(24) | N | — | 점검 또는 단말 확인 사유 | 02·04·06·08 |
| `basis_id` | varchar(40) | Y | — | 도난 전환·대여자 도난 신고는 대여 번호, 미발견은 Report의 결정 이력 번호, 회수 실패 신고는 Field Ops의 보고 번호 | 02·04·06·08 |
| `last_seq` | bigint | N | — | 이 범위에서 마지막으로 반영한 Rental 지정 순번 | 04·06·08 |
| `reason_state` | varchar(24) | N | — | 활성·해제·도난 전환 정정 여부 | 02·04·06·08 |
| `assigned_at` | timestamptz | Y | — | 현재 사유를 처음 지정한 시각. 사유가 없으면 비움 | 02·04·06 |

- **PK** `reason_id`
- **FK** `bike_id → bike.bike_id`. **검사** `last_seq > 0`. `UNRECOVERED`는 `basis_id`가 필수다. 빈 문자열과 공백만 있는 값은 허용하지 않고, 다른 사유는 NULL로 둔다. EV-RNT-10에서 받은 40자 이하의 원본 번호를 그대로 보존한다([Rent D-RNT-154](../rental/Rent_기능명세서.md#51-결정-목록)). 활성일 때만 `assigned_at`이 있다.
- **유일 제약** `uq_reason_single (bike_id, reason_type) WHERE basis_id IS NULL`과 `uq_reason_basis (bike_id, reason_type, basis_id) WHERE basis_id IS NOT NULL`로 NULL 중복과 서로 다른 근거의 순번 간섭을 막는다. 해제 후에도 행을 남긴다(D-BIK-16·26).
- **색인** `ix_reason_open (reason_type, bike_id) WHERE reason_state = 'ACTIVE'`로 현재 남은 사유를 찾는다. 같은 자전거에 미회수 근거가 여러 개여도 목록과 대수는 자전거 기준으로 한 번만 센다(D-BIK-32).
- **값 목록** `reason_type`은 `BREAKDOWN_REPORT` 고장 신고, `FIELD_FAULT` 현장 고장, `BAD_SIGNATURE` 서명 불일치, `COMM_FAULT` 통신 이상, `POST_RIDE_CHECK` 종료 후 점검, `UNRECOVERED` 미회수 전환, `LTE_FAULT` LTE 이상이다. 마지막 값만 단말 확인 사유다(R-BIK-03, D-BIK-18).
- `reason_state`는 `ACTIVE` 지정 중, `INACTIVE` 해제 또는 순번만 반영, `CORRECTED` 정정 해제, `RELEASED_FIRST` 먼저 해제됨이다. 뒤의 두 값은 도난 전환을 정상 반납으로 정정할 때 같은 대여 번호에만 쓴다. 해당 지정이 늦게 와도 다시 걸지 않는다. 대여자의 도난 신고·미발견·회수 실패 신고는 센터 정비에서만 해제한다(D-BIK-16·28, D-RNT-143·154).

### 3.5 reason_change

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
|---|---|---|---|---|---|
| `change_id` | varchar(40) | N | — | 사유 처리 이력 번호 | 04·06 |
| `reason_id` | varchar(40) | N | — | 순번을 판단한 사유 | 04·06 |
| `applied_seq` | bigint | N | — | 지정·해제 순번. 정비라면 해제 당시의 반영 순번 | 04·06 |
| `source_kind` | varchar(12) | N | — | Rental 요청 또는 정비 제출 | 04·06 |
| `action_code` | varchar(12) | N | — | 해당 시점에 받은 동작 | 04·06 |
| `origin_ref` | varchar(80) | Y | — | 미회수 전환에만 받는 대여 번호, 결정 이력 번호 또는 보고 번호 | 06 |
| `occurred_at` | timestamptz | N | — | Rental이 지정한 발생 시각 또는 정비 처리 시각 | 04·06 |
| `outcome` | varchar(20) | N | — | 사유 처리 결과 | 04·06 |
| `state_after` | varchar(24) | N | — | 처리한 순번에서의 실제 사유 상태 | 04·06 |
| `submission_id` | varchar(40) | Y | — | 정비로 해제할 때만 해당 제출을 참조 | 04 |

- **PK** `change_id`
- **FK** `reason_id → bike_reason.reason_id`, `submission_id → repair_submission.submission_id`. **유일 제약** `uq_reason_change_seq (reason_id, applied_seq, source_kind)`로 같은 지정의 접수와 이후 정비 해제를 별도로 남긴다. 같은 번호를 두 Pod가 반영하면 한 건만 기록한다(D-BIK-22·26).
- **검사·값 목록** `applied_seq > 0`. `submission_id`는 정비 해제에만 필수이며 Rental 요청에서는 비운다. `ck_change_action`은 아래 조합만 허용한다. 정비 제출을 검증할 때는 해당 순번에 사유가 활성 상태였는지 이력에서 확인한다.

| 출처 | 동작 | 결과 | 처리 후 상태(`state_after`) |
|---|---|---|---|
| `RENTAL` | `ASSIGN` 지정 | `APPLIED` 상태 반영 | `ACTIVE` |
| `RENTAL` | `ASSIGN` 지정 | `SEQ_ONLY` 순번만 반영 | 3.4의 기존 상태 유지. 처음 받은 과거 고장은 `INACTIVE` |
| `RENTAL` | `RELEASE` 해제 | `APPLIED` 상태 반영 | `INACTIVE`, `CORRECTED`, `RELEASED_FIRST` |
| `RENTAL` | `RELEASE` 해제 | `SEQ_ONLY` 순번만 반영 | 위 세 상태 중 기존 상태 유지. LTE 이상 해제가 지정에 앞서면 `INACTIVE` |
| `RENTAL` | `RELEASE` 해제 | `INVALID_RELEASE` 잘못된 해제 | 3.4의 기존 상태 유지 |
| `REPAIR` | `RELEASE` 해제 | `APPLIED` 상태 반영 | `INACTIVE` |

- **상태 대조** 순번만 반영하거나 잘못된 해제일 때는 서비스가 사유 행을 잠그고 처리 전후 상태가 같은지 확인한다. `CORRECTED`와 `RELEASED_FIRST`는 미회수 전환에만 쓴다(F-BIK-06 점검·단말 확인 사유 적용).
- **순서 역전** 마지막보다 작은 순번은 무시하고, 같으면 이력 추가 없이 현재 사본만 다시 보낸다. 고장 신고·현장 고장이 마지막 완료 작업의 입고보다 일찍 발생했다면 순번만 반영한다. 미회수 해제의 근거 누락은 개별 근거에 연결하지 않고 3.17에 기록한다(F-BIK-06 E2·E3·E7, D-BIK-26·28).

### 3.6 maintenance_center

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
|---|---|---|---|---|---|
| `center_id` | varchar(40) | N | — | 정비센터 번호. 지역 Field Ops와 공유 | 04·05·08·09 |
| `center_name` | text | N | — | 센터 이름 | 05·08 |
| `address` | text | N | — | 소재지 주소 | 05·08 |
| `latitude` | numeric(10,7) | N | — | 위도 (-90~90) | 05·08 |
| `longitude` | numeric(10,7) | N | — | 경도 (-180~180) | 05·08 |
| `use_status` | varchar(12) | N | `ENABLED` | 센터 사용 상태 | 05·08 |
| `center_version` | bigint | N | `1` | 센터별 정보 변경 버전 | 05·08 |

- **PK** `center_id`
- **검사·값 목록** 위도는 −90~90, 경도는 −180~180, 이름과 주소는 공백이 아니며 `center_version >= 1`이다. `ENABLED` 사용, `DISABLED` 사용 중지다. 중지하더라도 입고·정비 근거는 유지한다.
- **동시 갱신** 센터 행을 잠그고 요청에 담긴 조회 버전이 일치하는지 확인한다. 바뀐 값이 있을 때만 버전 1회 증가, 변경 이력과 EV-BIK-02 저장을 한 번에 처리한다. 센터 번호별 조회·대조는 PK를 쓴다. 별도 명칭 유일 제약은 없다(D-BIK-06·30).

### 3.7 center_change

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
|---|---|---|---|---|---|
| `center_id` | varchar(40) | N | — | 변경 대상 센터 | 05 |
| `center_version` | bigint | N | — | 해당 변경 직후 버전 | 05 |
| `changed_by` | varchar(40) | N | — | 지역 관리자 번호 | 05 |
| `change_reason` | text | Y | — | 수정 이유. 최초 등록은 생략 | 05 |
| `center_snapshot` | jsonb | N | — | 그 버전의 이름·주소·좌표·사용 상태 | 05 |
| `registration_key` | varchar(40) | Y | — | 최초 등록의 관리자 요청 키(UUIDv7), 2판부터 없음 | 05 |
| `registration_hash` | varchar(64) | Y | — | 최초 등록 대상·내용의 SHA-256 소문자 16진수, 2판부터 없음 | 05 |

- **PK** `center_id, center_version`
- **FK** `center_id → maintenance_center.center_id`. **검사** 버전은 1 이상이며, 2부터 수정 이유가 필수다. 변경 시각은 `created_at`이다. 동일 버전 기록을 중복 생성하지 않도록 복합 PK를 쓴다(D-BIK-06, NF-BIK-03).
- **이력 근거** 화면 검색은 현재 테이블에서 처리한다. 이벤트 보관 기한이 지나도 당시 값을 복구할 수 있도록 변경 직후 상태를 별도로 남긴다. `ck_center_snapshot`은 `centerName`·`address`(공백이 아닌 문자열), `latitude`·`longitude`(3.6 범위의 숫자), `useStatus`(`ENABLED` 또는 `DISABLED`) 다섯 키만 있는 JSON 객체를 허용한다. 값은 모두 필수다.
- **센터 재전송** 버전 1은 `ENABLED`이고 두 등록 필드가 필수다. 이후 버전에는 두 값을 두지 않는다. `uq_center_registration (changed_by, registration_key)`로 같은 지역의 같은 관리자가 보낸 최초 등록을 찾고 비교값과 버전 1의 실제 값을 함께 대조한다. 당시 응답은 소속·센터 번호·버전 1과 해당 스냅샷으로 복원한다. `guard_first_center_change`로 최초 이력의 수정·삭제를 막는다. 등록 경합은 새 센터와 발행 기록을 포함해 취소하고 먼저 저장된 최초 이력과 다시 대조한다(D-BIK-41).

### 3.8 repair_task

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
|---|---|---|---|---|---|
| `intake_id` | varchar(40) | N | — | Field Ops가 부여한 입고 번호 | 04·06·09·10 |
| `bike_id` | varchar(40) | N | — | 입고된 자전거 | 04·06·09 |
| `center_id` | varchar(40) | N | — | 입고된 센터 | 04·09 |
| `received_at` | timestamptz | N | — | 현장 입고 시각. 늦은 신고 판정 기준 | 04·06·09 |
| `task_status` | varchar(20) | N | `READY` | 작업 진행 상태 | 04·06·09·10 |
| `completed_at` | timestamptz | Y | — | Rental의 미배치 전환 성공을 확인한 시각 | 04·06 |
| `evidence_closed_at` | timestamptz | Y | — | 운영 종료에 따른 증빙 마감 시각 | 04·09·10 |
| `handover_ref` | varchar(40) | Y | — | 증빙 마감 시 해당 작업의 입고 번호(`intake_id`)를 그대로 저장. 그 외 NULL | 04·09·10 |

- **PK** `intake_id`
- **FK** `bike_id → bike.bike_id`, `center_id → maintenance_center.center_id`. **유일성** EV-FOP-02의 입고 번호가 PK다. 같은 자전거와 센터라도 다른 입고라면 새 작업이다. 동일 번호에 자전거·센터·입고 시각·지역이 다르면 기존 작업을 보존하고 경보를 보낸다(D-BIK-29).
- **검사·값 목록** `READY` 정비 대기, `PROCESSING` 처리 중, `VERIFYING` 확인 대기, `COMPLETED` 완료다. 완료일 때만 `completed_at`이 있다. 증빙 마감은 `READY`에서만 가능하다. `ck_task_evidence`는 마감 전 두 값이 모두 NULL이고, 마감 시 `evidence_closed_at`과 같은 행의 `intake_id`를 담은 `handover_ref`가 모두 있어야 통과한다. 마감된 건은 대기 목록에서 제외한다. 완료와 마감은 동시에 성립하지 않는다(D-BIK-38).
- **증빙 원본** EV-FOP-02로 받은 입고 번호로 Field Ops가 기사 하차 스캔·관리자 오프라인 입고 증빙·종료 인계 기록을 보관하고 찾는다. Bike는 별도 증빙 필드를 받지 않는다. 같은 입고를 다시 받아도 기존 마감 기록을 유지한다([Field Ops D-FOP-20](../field-ops/FieldOps_기능명세서.md#51-결정-목록)).
- **색인** `ix_task_queue (center_id, received_at) WHERE task_status = 'READY' AND evidence_closed_at IS NULL`로 센터별 대기를 찾는다(D-BIK-33). `ix_task_last (bike_id, completed_at DESC) WHERE task_status = 'COMPLETED'`로 마지막 완료 작업을 찾는다. 고장 발생 시각은 그 작업의 입고 시각 `received_at`과 비교한다(D-BIK-28).
- **입고별 상태 조회** 입고 번호로 작업과 가장 최근의 유효 제출을 동일한 읽기 시점에서 조회한다. `evidence_closed_at`이 있으면 증빙 마감, 그 외는 `task_status`다. 마감 전 READY 작업 중 직전 거절이 E7인 건은 일반 제출을 막고 조치 확인이 필요한 상태로 표시한다. 나머지 마감 전 READY는 일반 제출을 허용한다. 마감·진행·완료 작업은 둘 다 허용하지 않는다. 최초 검증 단계에서 거절한 E1·E5·E6은 작업 진행을 바꾸지 않는다. 접수 후 미확정 제출이 있으면 이를 우선하고, 없으면 실제 처리한 제출 중 확정 시각·제출 번호 역순 첫 건을 표시한다. 선택된 제출의 번호와 결과를 반환하고 거절이면 `result_snapshot`에서 `rejectionReason`을 읽는다. 이전 제출의 정비 메모나 제출자 정보는 반환하지 않는다(D-BIK-40).

### 3.9 repair_submission

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
|---|---|---|---|---|---|
| `submission_id` | varchar(40) | N | — | 정비 제출 번호. 동일한 재시도는 한 건 | 04 |
| `intake_id` | varchar(40) | N | — | 센터 정비 작업의 입고 번호 | 04 |
| `reviewed_submission_id` | varchar(40) | Y | — | 조치를 확인한 같은 입고의 직전 거절 제출 번호. E7 뒤 새 제출에만 기록 | 04 |
| `submitted_by` | varchar(40) | N | — | 제출한 지역 관리자 번호 | 04 |
| `cleared_event_id` | uuid | Y | — | EV-BIK-03 최초 이벤트 번호 | 04 |
| `next_clear_at` | timestamptz | Y | — | 다음 재전달 시각. 미대상 또는 완료 시 NULL | 04 |
| `submitted_at` | timestamptz | N | — | 최초 제출 시각. 신고 종결 범위의 기준 | 04 |
| `repair_note` | text | N | — | 관리자가 제출한 실제 정비 결과 | 04 |
| `request_hash` | varchar(64) | N | — | 작업·자전거·센터·결과·직전 거절 확인 번호·선택한 사유 및 순번의 비교값 | 04 |
| `repair_no` | varchar(40) | Y | — | Rental에 실제 완료를 요청할 때 발급하는 정비 번호 | 04 |
| `initial_bike_version` | bigint | Y | — | 첫 요청 당시 자전거 버전 | 04 |
| `first_requested_at` | timestamptz | Y | — | 첫 전송을 예약한 시각. 1시간 지연 판단 | 04 |
| `retry_count` | integer | N | `0` | 같은 정비 번호의 재시도 횟수 | 04 |
| `next_retry_at` | timestamptz | Y | — | 미확정 제출의 다음 재시도 시각. 첫 전송 전에 예약하고 확정 시 비움 | 04 |
| `retry_reason` | varchar(24) | Y | — | 결과 불명 또는 재요청 가능한 거절 사유 | 04 |
| `result_code` | varchar(16) | Y | — | 최종 결과. 확인 중이면 `NULL` | 04·10 |
| `resolved_at` | timestamptz | Y | — | 최종 결과 확정 시각 | 04·10 |
| `result_snapshot` | jsonb | Y | — | 당시 남은 사유·근거·거절 사유와 처리 결과를 담은 최초 응답의 data 객체 | 04 |

- **PK** `submission_id`
- **FK** `intake_id → repair_task.intake_id`. **유일 제약** `uq_submit_repair_no (repair_no)`로 발급한 번호만 유일하게 관리한다. 지역 번호와 재사용하지 않는 지역 일련번호의 조합이다. `uq_submit_open (intake_id) WHERE result_code IS NULL`로 작업마다 진행 중인 제출 하나만 허용한다(D-BIK-08·22·33).
- **거절 후 새 제출** `fk_submit_review`는 `(intake_id, reviewed_submission_id)`가 같은 입고의 기존 제출을 가리키도록 한다. 참조 대상은 `uq_submit_intake_id`의 두 컬럼이다. 자기 참조는 금지하며 한 거절에 대한 후속 제출은 최대 한 건이다. 조치를 확인한 관리자는 새 제출의 `submitted_by`, 확인한 건은 `reviewed_submission_id`로 남긴다.
- **거절 사유** `ck_submit_rejection`은 거절이면 정비 번호와 `result_snapshot.rejectionReason`을 요구한다. `NOT_IN_MAINTENANCE`는 E4, `BIKE_NOT_REGISTERED`와 `RENTAL_REQUEST_ERROR`는 E7이다. 다른 결과에는 거절 사유가 없다.
- **검사·값 목록** 정비 번호·최초 버전·최초 요청 시각은 함께 비거나 모두 있고, `retry_count >= 0`이다. 결과·확정 시각·응답도 함께 채운다. `COMPLETED` 완료는 정비 번호가 필수, `PARTIAL` 부분 해결은 요청 전이면 번호가 없고 요청 후라면 유지한다. `REJECTED` 거절도 기존 제출을 변경하지 않는다. `retry_reason`은 `NO_REPLY` 응답 유실·일시 오류(Rental이 동시 요청에서 졌다고 답한 경우 포함, D-BIK-43), `KEY_PENDING` 공개키 미반영, `LIMIT_PENDING` 사용 제한 미반영이다.
- **재시도 예약** `ck_submit_retry_schedule`은 결과가 미확정(`result_code IS NULL`)이면 `repair_no`와 `next_retry_at`을 필수로 하고, 확정되면 `next_retry_at`을 비우도록 한다. 첫 전송 전에 작업 상태(`PROCESSING`)와 정비 번호·최초 버전·최초 요청 시각·다음 재시도 시각을 한 트랜잭션으로 저장한다. 이때 `retry_reason`은 비워 둔다(F-BIK-04 센터 정비 완료).
- **검사** `ck_repair_clear_due`는 재전달 예약에 최초 발행 이벤트 번호를 요구한다. 최초 발행 시각은 `resolved_at`이다.
- **색인** `ix_repair_clear_due (next_clear_at) WHERE next_clear_at IS NOT NULL`로 재전달 대상을 찾는다. `ix_submit_retry (next_retry_at) WHERE result_code IS NULL`로 재시도 시각이 된 건을 찾는다(D-BIK-12·33). `ix_submit_task (intake_id, submitted_at)`로 한 작업의 부분 해결과 완료 순서를 확인한다(D-BIK-22).
- **재시작 후 복구** 기존 제출을 잠그고 미확정 여부와 예정 시각을 다시 확인한다. 직전 요청의 결과를 모르면 같은 정비 번호와 최초 버전으로 결과부터 확인한다(E2). 일시 거절을 확인한 경우에만 재요청 직전에 해제 범위를 다시 검사하고, 다른 점검이 남으면 부분 해결로 확정한다(E3). 재요청할 때는 전송 전에 재시도 횟수와 다음 시각을 갱신하고 직전 거절 사유를 `NO_REPLY`로 바꾼다. 응답을 저장하기 전에 Pod가 멈춰도 직전 거절을 새 요청의 결과로 오인하지 않는다(D-BIK-33).
- **동시 제출** 최초 결과 대조 후 작업을 잠그고 같은 번호를 다시 확인한다. 사유·근거별로 정렬한 목록과 최초 입력값, 직전 거절 확인 번호(생략 시 null)를 함께 비교한다. 새 번호에서만 3.8의 최근 제출을 다시 읽는다. 직전 거절이 E7이면 그 제출 번호를 요구하고 나머지는 확인 번호를 허용하지 않는다. 불일치하면 저장 없이 거절한다. 같은 작업의 결과 확정 시각은 작업 잠금 후 이전 확정 시각보다 늦게 기록한다. 다른 본문은 기존 결과를 건드리지 않는다. 성공·부분 해결·최종 거절은 당시 응답을 그대로 반환한다. 네트워크 응답을 기다리는 동안 잠금을 유지하지 않는다. 회신 후 작업·자전거를 다시 잠그고 결과와 사유 해제·발송 기록을 함께 확정한다(B.1, D-BIK-19·20·22).
- **신고 종결** 고장 신고 사유를 실제 해제한 제출만 EV-BIK-03을 발행한다. 재발행 때 자전거 번호와 최초 제출 시각은 그대로 둔다. 재전달 시각은 최초 발행(`resolved_at`) 10분 뒤, 1시간 뒤, 1일·2일·3일 뒤다. 최초 발행과 함께 repair_submission에 이벤트 번호와 다음 재전달 시각을 저장한다. 주기 작업은 해당 행을 잠그고 같은 아웃박스 이벤트를 다시 대기시킨다. 이미 대기 중이면 추가로 발행하지 않으며, 지난 회차는 한 번으로 합친다(D-BIK-34, B.2).

### 3.10 submission_reason

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
|---|---|---|---|---|---|
| `submission_id` | varchar(40) | N | — | 해당 제출 번호 | 04 |
| `reason_id` | varchar(40) | N | — | 선택한 사유. 미회수는 해당 근거까지 구분 | 04 |
| `selected_seq` | bigint | N | — | 관리자 화면에서 실제 확인한 순번 | 04 |
| `is_eligible` | boolean | N | — | 제출 시 해제 대상으로 인정됐는지 | 04 |
| `is_released` | boolean | N | `false` | 확정 시점에 실제 해제했는지 | 04 |

- **PK** `submission_id, reason_id`
- **FK** `submission_id → repair_submission.submission_id`, `reason_id → bike_reason.reason_id`. **검사** `selected_seq > 0`, `NOT is_released OR is_eligible`. 복합 PK로 같은 제출 안에서 한 사유를 한 번만 선택한다(D-BIK-22).
- **시점 검증** 작업과 사유가 같은 자전거에 속하는지, 그 순번의 지정 이력이 있는지 3.5에서 확인한다. LTE 이상·미래 순번·이미 해제한 사유는 거절한다. 제출 시 유효했던 사유도 결과 확정 때 해당 순번으로 남아 있어야 해제한다. 확정 응답이 늦어져도 더 최근에 지정한 사유는 남는다(F-BIK-04 E6, D-BIK-33).
- **입력 오류(E6)** 새 제출에서 지정 이력이 없거나 순번이 잘못됐으면 접수 전에 409 `BIK_INVALID_SELECTION`을 반환한다. 제출·선택 내역을 만들지 않고, 최근 접수 결과와 E7 조치 확인 대상은 그대로 둔다. 웹은 작업과 점검 사유를 다시 조회해 수정한 내용을 새 제출 번호로 보낸다. 기존에 접수한 번호의 재시도는 입력을 다시 판단하기 전에 3.9에서 대조한다.

### 3.11 bike_import_job

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
|---|---|---|---|---|---|
| `job_id` | varchar(40) | N | — | Integration 작업 번호 | 07·10 |
| `source_submission_id` | varchar(40) | N | — | 원래 자동 접수 제출 번호 | 07 |
| `batch_count` | integer | N | — | 받아야 할 전체 묶음 수 | 07 |
| `last_resume_seq` | bigint | N | `0` | 마지막으로 접수한 재개 순번 | 07 |

- **PK** `job_id`
- **검사** `batch_count > 0`, `last_resume_seq >= 0`. 작업 번호는 이 지역의 자전거 단계에서만 사용한다. 저장된 제출 번호와 전체 묶음 수가 다르면 같은 작업 번호를 재사용할 수 없다(D-BIK-21).
- **조회** 작업 PK로 시작해 실제 접수 묶음 수, 행별 최종 시도 결과를 계산한다. 별도 완료 건수를 병행 갱신하지 않는다. 제출 번호와 원본 구분값만으로 다른 작업과 합치지 않는다(D-BIK-07·21).

### 3.12 bike_import_batch

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
|---|---|---|---|---|---|
| `job_id` | varchar(40) | N | — | 자전거 작업 번호 | 07 |
| `batch_no` | integer | N | — | 전송 묶음 순번 | 07 |
| `content_hash` | varchar(64) | N | — | 최초 묶음의 행 순서와 정규화한 입력 전체의 대조값 | 07 |
| `row_count` | integer | N | — | 실제 접수한 행 수 | 07 |

- **PK** `job_id, batch_no`
- **FK** `job_id → bike_import_job.job_id`. **검사** `batch_no >= 1`, `row_count BETWEEN 1 AND 5000`. 전체 묶음 수 이내인지, 실제 행 수가 맞는지 작업을 잠그고 비교한다. 묶음과 행을 함께 저장한다.
- **중복 방지** 작업별 묶음 번호가 같으면 최초 행 수와 `content_hash`를 대조한다. 최초 요청 순서대로 행 번호·앞뒤 공백을 뺀 원본 구분값(앞자리 0 유지)·종류 코드·디코딩한 공개키 32바이트를 같은 형식으로 묶어 계산한다. 필드와 행의 경계를 구분하고 행을 다시 정렬하지 않는다. 입력이나 순서가 다르면 거절한다. 마지막 누락 묶음의 원본 저장과 최초 대기 행 생성을 함께 커밋한다. 모든 묶음이 도착한 뒤에만 자전거 자산 등록을 시작한다. 복합 PK로 누락 번호도 확인한다(D-BIK-07·21).

### 3.13 bike_import_row

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
|---|---|---|---|---|---|
| `job_id` | varchar(40) | N | — | 작업 번호 | 07 |
| `row_no` | integer | N | — | Integration이 보낸 CSV 원본 행 번호(`asset_row.line_no` → `rows[].rowNo`). 헤더 1번·첫 데이터 2번, 따옴표 안 줄바꿈은 같은 레코드 | 07·10 |
| `batch_no` | integer | N | — | 해당 작업의 묶음 번호 | 07 |
| `source_bike_ref` | text | N | — | 그 파일 안에서만 유효한 원본 자전거 구분값. 앞뒤 공백을 뺀 UTF-8 1~2,048바이트 | 07 |
| `bike_type` | varchar(16) | N | — | 정규화한 입력 종류 | 07 |
| `source_public_key` | bytea | Y | — | 일괄 입력용 공개키 사본. 해당 행의 등록 성공과 함께 비움 | 07 |
| `bike_id` | varchar(40) | Y | — | 성공 시 발급한 자전거. 실패·미처리 시 없음 | 07·10 |

- **PK** `job_id, row_no`
- **FK** `(job_id, batch_no) → bike_import_batch(job_id, batch_no)`, `bike_id → bike.bike_id`. **검사** `row_no >= 2`, 종류는 3.1의 값이다. 원본 구분값은 비울 수 없다. 묶음이 달라져도 행 번호를 새로 매기지 않는다. 재개할 때는 작업과 원본 구분값으로 최초 행을 찾는다.
- **유일 제약** JSON을 해석한 필드에 널 문자(U+0000)가 있으면 저장 전에 요청을 거절한다. `uq_import_ref (job_id, source_bike_ref)`로 작업 안의 행을 구별한다. `uq_import_bike (bike_id)`는 등록에 성공한 자전거가 다른 행에서도 성공으로 연결되는 것을 막는다. 다른 작업의 같은 원본 번호라는 이유만으로 기존 자산으로 간주하지 않는다(D-BIK-21). 등록에 성공하면 `bike_id`·단말 연결·성공 결과·발행 기록을 저장하는 같은 트랜잭션에서 해당 행의 `source_public_key`만 NULL로 바꾼다. 저장 실패 시 함께 롤백한다. 미완료·실패 행의 입력과 `device_binding`은 이 정리에서 제외한다. 성공 후에도 묶음·행의 업무 키와 3.12의 대조값을 유지한다.
- **조회** 복합 PK로 작업별 원래 순서대로 최대 5,000행씩 이어 읽는다. 전달받은 조회 위치가 지금 작업에 속하는지 확인한다(D-BIK-07).

### 3.14 bike_import_attempt

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
|---|---|---|---|---|---|
| `job_id` | varchar(40) | N | — | 작업 번호 | 07·10 |
| `row_no` | integer | N | — | 대상 원본 행 | 07·10 |
| `resume_seq` | bigint | N | — | 최초 0, 재개마다 증가하는 순번 | 07·10 |
| `attempt_status` | varchar(16) | N | `QUEUED` | 행별 저장 단계와 결과 | 07·10 |
| `started_at` | timestamptz | Y | — | 종료 차단을 검사하고 실제 저장을 시작한 시각 | 07·10 |
| `finished_at` | timestamptz | Y | — | 실제 성공·실패·차단을 확인한 시각 | 07·10 |
| `failure_reason` | text | Y | — | 실패 또는 거절 사유 | 07·10 |

- **PK** `job_id, row_no, resume_seq`
- **FK** `(job_id, row_no) → bike_import_row(job_id, row_no)`. **검사·값 목록** `resume_seq >= 0`. `QUEUED` 처리 대기, `WRITING` 저장 중, `HELD` 종료 차단 이력 확인 대기, `SUCCEEDED` 등록 성공, `FAILED` 실패, `REJECTED` 거절, `BLOCKED` 종료 차단이다. 실패·거절·보류는 사유가 필요하다. 완료 전에는 종료 시각이 없다.
- **제약과 색인** `uq_attempt_success (job_id, row_no) WHERE attempt_status = 'SUCCEEDED'`로 한 행에 성공 한 번만 허용한다. `ix_attempt_set (job_id, resume_seq, row_no)`로 재개 대상 집합을 대조한다. `ix_attempt_work (attempt_status, job_id, row_no)`로 대기·저장 중 건을 찾는다(D-BIK-21·27).
- **재개** 작업을 잠그고 같은 순번이면 원본 구분값 집합을 비교한다. 최초 0과 재개별 대상은 이 테이블에서 보존한다. 기존 성공·미확정 행을 포함한 새 재개 요청은 전체를 거절하고 시도 행과 마지막 처리 순번을 바꾸지 않는다. Integration은 거절된 순번을 보존하고 이전 결과를 끝까지 대조한 뒤 원인이 해소된 미등록 행에만 새 순번을 부여한다. 새 순번은 실패·거절한 미등록 행 1~5,000개에만 부여한다. 순번은 제출 전체에서 증가하므로 자전거 단계에 연속된 순번을 요구하지 않는다. 행 잠금 후 자전거·단말 연결·성공 결과·EV-BIK-01을 한 트랜잭션으로 기록한다. 저장 중 상태를 따로 커밋하지 않는다. 재개 접수와 대상의 QUEUED 생성은 원자적으로 처리한다. 차단 근거를 읽지 못하면 쓰기를 롤백한 뒤 미완료 행만 HELD로 남긴다. 보류 표시도 남길 수 없으면 원래 대기 행을 유지한다. 대기·보류 행은 처리기가 시작하거나 다시 작업을 가져올 때 행 잠금으로 선점한다. 중단되면 롤백된 행을 같은 순번으로 다시 잡는다. 실제 저장 개시와 종료 차단은 3.16에서 순서를 보장한다.
- **공개키 충돌** 최초 저장·재개 때마다 3.3의 지문을 대조한다. 사용 중·재사용 보류는 `BIK_PUBLIC_KEY_CONFLICT`, 분실·탈취 영구 차단은 `BIK_ROW_KEY_REVOKED`로 해당 행만 실패한다. 유일 색인에서 뒤늦게 충돌해도 해당 행의 자산·발행 기록을 되돌리고 사유를 다시 확인해 실패 결과를 남긴다(D-BIK-11).

### 3.15 tenant_snapshot

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
|---|---|---|---|---|---|
| `singleton_id` | smallint | N | `1` | 지역 안의 단일 사본 | 04·09·10 |
| `current_status` | varchar(16) | Y | — | 실제 적용 상태 | 04·09·10 |
| `is_registration_allowed` | boolean | Y | — | 현재 적용된 자산 등록 판정값 | 10 |
| `applied_no` | bigint | Y | — | 현재 상태가 적용된 번호 | 04·09·10 |
| `applied_at` | timestamptz | Y | — | 현재 상태가 적용된 시각 | 10 |
| `latest_change_no` | bigint | N | — | 예약 조작을 포함한 최신 변경 번호 | 10 |
| `reservation_no` | bigint | Y | — | 남은 예약 번호. EV-TNT-02의 예약 번호(예약을 등록한 변경 번호, 숫자) | 10 |
| `scheduled_status` | varchar(16) | Y | — | 예정 상태 | 10 |
| `is_scheduled_registration_allowed` | boolean | Y | — | 예정된 등록 판정값 | 10 |
| `scheduled_at` | timestamptz | Y | — | 예약 적용 예정 시각 | 10 |
| `is_recheck_needed` | boolean | N | `false` | 적용 누락이 의심되어 대조가 필요한지 | 10 |

- **PK** `singleton_id`
- **검사·값 목록** `singleton_id = 1`. 유효한 예약은 한 건까지다. 예약 번호는 Tenant 원본의 범위(0~9,007,199,254,740,991)를 따른다. 현재 상태 다섯 가지 중 예약 대상은 운영 중지(`PAUSED`)와 운영 종료(`ENDED`)뿐이다. 더 큰 변경 번호의 예정 등록·교체·취소는 번호·예정 상태·판정·시각을 통지의 예정으로 통째로 바꾸고, 예정이 없으면 함께 비운다. 닫힌 예약 번호가 저장된 예약 번호와 같은지는 조건으로 쓰지 않는다(D-BIK-42). 상태는 `REGISTERED` 등록 대기, `READY` 준비, `ACTIVE` 활성, `PAUSED` 운영 중지, `ENDED` 운영 종료다. 등록 취소도 운영 종료에 속한다(R-TNT-01, D-BIK-27).
- **대조** 더 큰 변경 번호로만 예약을 변경한다. 실제 상태는 별도 적용 번호로 검증한다. 적용 누락을 복구할 때 같은 변경 번호더라도 새 적용 번호를 반영할 수 있게 하고, 대조 중 받은 더 최신 정보는 보존한다. 사본은 신규 등록의 허가 근거가 아니다(F-BIK-10 E4, D-BIK-27).
- **초기 사본** 첫 적용 확정이나 원본 확인 전에 예약 통지를 받으면 현재 상태·판정·적용 번호·적용 시각 네 값은 함께 비워 둔다. 최신 예약을 저장하고 원본 대조가 필요하다고 표시한다.

### 3.16 registration_block

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
|---|---|---|---|---|---|
| `singleton_id` | smallint | N | — | 종료가 확정된 이 지역의 사본 | 01·04·07·09·10 |
| `end_applied_no` | bigint | N | — | 최초로 확인한 실제 종료 적용 번호 | 04·09·10 |
| `ended_at` | timestamptz | N | — | Tenant가 확정한 실제 종료 시각 | 04·09·10 |
| `blocked_at` | timestamptz | N | — | Bike에서 추가 저장을 막기 시작한 시각 | 01·04·07·09·10 |

- **PK** `singleton_id`
- **FK** `singleton_id → tenant_snapshot.singleton_id`. PK로 최초 차단만 기록한다. 사본의 현재 상태가 운영 종료로 확인된 경우에만 생성하고, 향후 다른 번호로 재참여해도 기존 결과를 이전하지 않는다(D-BIK-27).
- **읽기 범위** 01·07은 Bike의 등록 차단 이력만 확인한다. 등록 허용 여부는 각각 Bike와 Integration이 Tenant에 확인한다. 04·09는 실제 종료가 적용된 사본과 차단 근거를 대조한다. 종료된 지역의 정비 대기 건은 입고·인계 증빙을 남겨 마감하고, 이미 전송한 정비 요청은 결과를 확인한다. 10만 사본과 차단 이력을 갱신한다.
- **동시성** 차단 행은 종료 전에 존재하지 않는다. 01·07은 저장 직전 지역 스키마의 `registration_block`에 `SHARE` 잠금을 잡고 같은 트랜잭션의 다음 문장에서 차단 이력을 읽는다(READ COMMITTED). 10은 차단 행을 삽입하고 사본·종료 후속 처리를 함께 확정한다. 이 방식은 등록끼리 동시에 진행하도록 허용하고 차단 행 삽입과는 순서를 정한다. 먼저 시작한 저장의 결과를 확인한다. 원래 지역의 실제 종료·신규 차단·진행 중인 쓰기 0건·해당 성공 이력 없음이 모두 확인돼야 최종 미등록으로 답한다(F-BIK-07 A3, B.3).

### 3.17 ops_alert

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
|---|---|---|---|---|---|
| `alert_id` | varchar(40) | N | — | Notification에 보낼 고정 원인 번호 | 04·06·09 |
| `alert_type` | varchar(24) | N | — | ROOT 경보 종류 | 04·06·09 |
| `source_key` | text | N | — | 정비 번호 또는 자전거 식별번호와 사유·순번의 조합. 입고 오류는 유효한 UUIDv7 입고 번호를 쓰고, 누락·형식 오류 시 원본 이벤트 번호를 쓴다. 이벤트 봉투의 지자체가 관할과 다르면 선택한 번호 앞에 FOREIGN:을 붙여 저장한다. 발행하는 업무 번호에는 접두어를 붙이지 않는다. | 04·06·09 |
| `invalid_seq` | bigint | Y | — | 근거 번호가 누락된 잘못된 미회수 해제 요청의 반영 순번 | 06 |
| `outbox_event_id` | uuid | N | — | 최초 발행 기록을 찾는 참조 | 04·06·09 |
| `sent_at` | timestamptz | Y | — | 경보 발행 확인 시각. 미발행이면 없음 | 04·06·09 |

- **PK** `alert_id`
- **유일 제약** `uq_alert_source (alert_type, source_key)`로 같은 장애의 중복 발행을 막는다. 미등록 자전거나 잘못된 입고도 경보 대상이므로 업무 원인에 자전거·센터 FK를 강제하지 않는다. 임시 발송 기록과 보관 기간이 다르므로 이벤트 번호도 논리 참조다(D-BIK-37).
- **검사·값 목록** `UNKNOWN_BIKE` 미등록 자전거, `INVALID_RELEASE` 잘못된 해제, `BAD_INTAKE` 입고 정보 오류, `REPAIR_DELAY` 정비 결과 반영이 1시간 지연됐거나 요청 형식·내용 오류가 확정된 경우다. 정비 완료 요청을 Rental이 사본에 없는 자전거로 거절하면 `UNKNOWN_BIKE`, 400·409로 거절하면 `REPAIR_DELAY`로 남기고 `source_key`는 정비 번호다(F-BIK-04 E7, D-BIK-43). 근거 누락의 순번은 어떤 대여의 마지막 순번도 바꾸지 않는다. 정상 정정 해제는 발행 대상에서 제외한다(F-BIK-06 E2, D-BIK-37).

## 4. 다른 서비스의 사본

| 테이블 | 원본 서비스 | 받는 이벤트 | 버전 컬럼 | 대조 기능 |
|---|---|---|---|---|
| `tenant_snapshot` | 중앙 Tenant | EV-TNT-02 지자체 상태 변경 | `latest_change_no`, `applied_no` | F-BIK-10 지자체 상태 변경 반영 · 기동 시 사본이 없거나 누락·불일치가 있을 때와 하루 한 번 F-TNT-14 지자체 최신 상태 확인 |

- 자산 등록 직전 직접 등록은 Bike, 일괄 등록은 Integration이 허용 여부를 확인한다. 예정 통지 자체로 진행 중인 저장을 차단하지 않는다. 운영 중지와 운영 종료는 구분한다(D-BIK-27).
- EV-RNT-10의 사유와 EV-FOP-02의 입고는 Bike가 처리할 업무 입력이다. Rental의 이용 상태·대여소 배치·GPS 판정, Field Ops의 배송 기록과 Report의 신고 원문은 복제하지 않는다.
- 단말마다 서명 확인용 공개키 하나만 등록한다. 단말 개인키, 난수와 함께 발급하는 임시 키, 세션 키, [요청 증명과 세션 종료 증거](Bike_API명세서.md#bik-device-proof)는 Bike DB에 저장하지 않는다(R-BIK-04, D-BIK-45, Rent D-RNT-171).
- F-BIK-08 사본 대조용 조회에서 자전거와 정비센터의 번호·버전 및 상세를 제공한다. Rental과 Field Ops는 각각 자신의 사본을 대조하며 이곳에 외부 FK를 두지 않는다(D-BIK-06·30).

## 5. 공통 테이블

공통 멱등 키를 사용하는 경우 검증된 호출 주체를 `actor_type`과 `actor_id`로 구분하고, 대상 지자체와 경로 변수를 요청 해시에 포함한다. 업무 유일 제약과 재판정 기준은 해당 기능 정의를 따른다(공통 3장·7.2·10장).

| 테이블 | 사용 | 중복과 재시도 기준 |
|---|---|---|
| `outbox_event` | 사용 | 자산·센터·정비 변경과 EV-BIK-01·02·03 및 EV-COM-01 발행 기록을 같은 트랜잭션에 남긴다. 발송 기한 컬럼을 두지 않는다. Bike는 최초 요청 시 `payload.priority`에 `URGENT`, `payload.validUntil`에 최초 요청 시각에서 24시간 뒤를 저장한다. 재발행해도 이 값은 유지하며 만료는 수신 측에서 판정한다. 일괄 등록은 대량 토픽으로 보낸다. 발행 대상 선택은 공통 10장의 행 잠금을 따른다(D-BIK-20·31·34·37). |
| `processed_event` | 관할 EV-FOP-02·EV-TNT-02의 eventId 중복 처리 방지 | 입고 번호가 누락되거나 UUIDv7 형식이 아닌 EV-FOP-02 등은 이벤트 ID로 오류 처리와 경보 요청을 함께 기록한다. 관할 EV-FOP-02와 EV-TNT-02는 봉투의 eventId로 중복을 먼저 거른 뒤 각각 입고 번호와 상태 변경 번호로 업무 결과를 판정한다. 다른 지역의 입고 통지는 관할 오류 경보로 처리한다. EV-RNT-10은 eventId로 거르지 않고 사유·근거별 지정 순번으로 판단한다. 같은 지정 순번의 사본 재통지를 단순 메시지 중복으로 없애지 않는다(D-BIK-26·27·29·37). |
| `idempotency_key` | 사용 | 0.2의 **단말 연결·교체·차단 요청**과 자전거 직접 등록에서 지역·관리자·API·요청 키를 묶어 본문을 대조한다. 연결·교체와 단독 차단은 별도 API다. 정비센터 등록에도 같은 규칙을 쓴다. 성공과 최종 거절만 최초 결과를 고정한다. 응답 코드가 비었다는 이유로 처리 중이라고 답하지 않는다. 직접 등록은 Tenant 확인 전까지 잠금을 잡지 않는다. 로컬 저장 트랜잭션에서 같은 키의 삽입 충돌을 기다리거나 기존 행을 잠그고 본문·확정 결과를 다시 대조한다. 단말 변경을 저장한 뒤 발행만 실패한 경우 기존 이벤트만 재발행한다. 직접 등록에 성공하면 3.1의 업무 유일 제약을 멱등 키 만료 뒤에도 유지한다. 센터 최초 등록(3.7)과 단독 사고 차단(3.3)도 공통 키 만료 뒤 업무 키로 대조한다. 정비 제출과 일괄 등록은 별도 업무 키를 쓴다(D-BIK-19·21·22). |

## 6. 보존과 삭제

| 테이블 | 보존 기간 | 지우는 방법 | 근거 |
|---|---|---|---|
| `bike`, `bike_type_change` | 폐기·재사용 없음. 철거 후 상세 이력 보존 기간은 후속 확인 대상(부록) | 일반 삭제 경로 없음. 기존 번호와 이력은 보존 대상에 포함 | D-BIK-01·09, NF-BIK-03 |
| `device_binding` | 일반 교체 직전 키는 최대 24시간. 사고 키 지문과 중단 시각·사유·단독 차단 근거는 해당 지역에서 영구 보존. 일반 이력 보존 기간은 후속 확인 대상(부록) | 정상 만료는 10분 주기로 원문을 비운다. 분실·탈취는 즉시 기존 원문을 지우고 함께 제외한 직전 키의 재사용만 원래 만료까지 보류한다 | D-BIK-11 |
| `bike_reason`, `reason_change` | 해제 후에도 순번·근거 보존. 종료 후 보존 기간은 후속 확인 대상(부록) | 비활성으로 전환해 늦은 지정을 차단한다. 근거별 마지막 순번을 지우지 않는다 | D-BIK-16·26 |
| `maintenance_center`, `center_change` | 기존 입고의 근거로 보존. 보존 기간은 후속 확인 대상(부록) | 사용 중지 처리. 최초 요청 근거와 버전 1 원본은 센터 이력과 함께 유지 | D-BIK-06, NF-BIK-03 |
| `repair_task`, `repair_submission`, `submission_reason` | 재확인·인계 중 보존. 이후 보존 기간은 후속 확인 대상(부록) | 결과 미확정 건의 재확인은 계속한다. 종료 후 대기 건은 완료로 바꾸지 않고 증빙을 남겨 마감한다 | D-BIK-22·33·38 |
| `bike_import_job`, `bike_import_batch`, `bike_import_row`, `bike_import_attempt` | 등록 결과와 미확정 이력은 철거 전에 조회 검증. 이후 보존 기간은 후속 확인 대상(부록) | 작업·행별 결과·발급 번호와 묶음 대조값을 보존한다. 3.13에 따라 성공한 행의 입력용 공개키 사본만 성공 저장 시 비운다 | D-BIK-21·27, B.3 |
| `tenant_snapshot`, `registration_block` | 유효 예약은 최대 1건. 실제 종료 기록은 철거 검증까지 유지 | 취소된 예약만 비운다. 새 지자체 번호에 이어 붙이지 않는다 | D-BIK-27 |
| `ops_alert` | 동일 원인 중복 방지에 필요. 보존 기간은 후속 확인 대상(부록) | 종료·재처리 가능 기간을 확인한 뒤 정리한다 | D-BIK-37 |
| `outbox_event`, `processed_event`, `idempotency_key` | 발송 성공 후 7일, 수신 처리 후 30일, 멱등 키 24시간(공통안) | 미발송·진행 중 건은 보존하고 확정된 만료 건만 정리한다 | 공통 10장, D-BIK-19·20 |

## 7. 미정

| 질문 | 영향받는 테이블·계약 | 협의 대상 | 확정 시점 |
| --- | --- | --- | --- |
| [#267](https://github.com/MoDuTa/backend/issues/267) 지역 이동 시 초기화와 신규 키 설정을 누가 검수하는가? | 단말 연결·교체 및 일괄 등록 절차 | Bike·Rental·Simulator·Integration | 단말 이전 전 |

**지역 이동과 재참여** · [R-BIK-04](Bike_기능명세서.md#bike-device-move)에 따라 초기화한 실물 단말을 새 키로 연결할 수 있다. 지역별 유일 제약과 사고 공개키 지문 차단은 유지한다. 다른 지역의 사용·차단 이력은 알 수 없으며 배정 이력이나 소속 확인 결과를 저장하지 않는다.

## 부록. 후속 작업과 검증

- **Bike 발신 기준(파트 확정)** · EV-COM-01의 `priority`는 `URGENT`, `validUntil`은 최초 경보 요청 시각에서 24시간 뒤다. 재발행해도 기한을 연장하지 않는다. 경보 종류와 ROOT 전용 전달은 [Notification 0.6](../notification/Notification_기능명세서.md#ntf-ops)과 일치한다.
- **Notification·운영 후속 확인** · 경보 연동 검증 전에 ROOT 운영 채널이 위 긴급도와 전달 기한을 그대로 적용하는지 확인한다. 기본 채널 장애 시 보조 채널로 전환하는 기준은 Notification의 제안(D-NTF-44)이다.
- **Rental 실측** · [Rental F-RNT-03](../rental/Rent_기능명세서.md#f-rnt-03--자전거-반납)에서 약 5m에 해당하는 비콘 수신 세기와 GPS 수평 오차·대여소 기준 거리(각각 50m·100m 제안)를 실측 후 조정한다. 단말 전송 항목과 반납 계산 방식은 R-BIK-04를 따른다. Bike 서버는 이 값을 받거나 반납을 판정하지 않는다.
- **지역별 검사** · 지역 스키마의 유일 색인으로는 다른 지자체의 단말 번호·공개키와 사고 키 지문을 대조할 수 없다. 같은 지자체에서 직접 연결·교체와 일괄 등록·재개에 같은 차단 기준을 적용하는지 검증한다.
- **이력** · 철거 전 조회 검증 후 인수 위치와 보존 기간을 확인한다. 직접 등록 성공 건의 중복 방지 근거는 3.1의 자전거와 함께 보존한다. 단말 서명 검증에 제공하는 키는 3.3의 유효 키로 한정한다.
- **검증** · 실제 운영 대수·누적 기간·조회 빈도를 측정한다. 두 Pod의 동시 등록·교체·정비 재시도, 종료 차단과 저장 경합, 부분 문자열 검색과 상태별 집계의 실행 계획은 실DB에서 검증해야 한다. 이 문서는 설계안이며 실행 결과를 나타내지 않는다.
