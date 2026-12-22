# 통계(statistics) 서비스 ERD

- 서비스와 담당 · statistics(통계) / 규성
- 기준 · [통계 기능명세서](./Statistics_기능명세서.md) `ac66d04`에 D-STT-15~17을 더한 것 · F-STT-01~04, D-STT-01~17
- 배포와 소유 범위 · 중앙 / 스키마 `central_statistics` / DB 계정 `central_statistics_app`
- 실행용 정의 · [Statistics_ERD.sql](./Statistics_ERD.sql). 이 문서의 3장과 같은 정의에서 함께 만든 파일입니다

[공통 API·DB 규격](../공통_API·DB규격.md) 5·7·10장을 따릅니다. "(안)"은 작성자 제안값입니다. 업무 규칙과 흐름은 기능명세서의 번호로 가리키고 여기에 다시 쓰지 않습니다.

## 1. 전체 그림

테이블 12개를 네 묶음으로 봅니다.

| 묶음 | 테이블 | 다루는 기능 |
|---|---|---|
| 지자체 사본 | `tenant_snapshot`, `tenant_status_history`, `tenant_active_period` | 이름·상태·목록 포함(F-STT-03 2~4단계), 활성 운영일(F-STT-02) |
| 이용 집계 | `usage_daily`, `daily_user`, `reflected_rental` | 대여 건수와 실이용자 수(F-STT-01, F-STT-03 1단계) |
| 재배치 | `relocation_daily`, `reflected_visit`, `relocation_standard` | 완료 실적과 도입 전 운영 기준(F-STT-02, F-STT-03 5·6단계) |
| 일일 대조 | `recon_run`, `recon_pending`, `recon_scope` | 대조·재구성·보류·대조 마감(F-STT-04) |

```mermaid
erDiagram
    tenant_snapshot ||--o{ tenant_status_history : "사본 없는 이력이 생기지 "
    tenant_status_history ||--o{ tenant_active_period : "이력 없는 구간이 생기지 "
    recon_run ||--o{ reflected_rental : "확인한 대조를 가리킴"
    recon_run ||--o{ reflected_visit : "확인한 대조를 가리킴"
    tenant_snapshot {
        varchar tenant_id PK
    }
    tenant_status_history {
        varchar tenant_id PK, FK
        bigint applied_no PK
        varchar status
    }
    tenant_active_period {
        bigint period_id PK
        varchar tenant_id FK
        bigint opened_applied_no FK
    }
    usage_daily {
        varchar tenant_id PK
        date use_date PK
    }
    daily_user {
        varchar tenant_id PK
        date use_date PK
        bytea anon_key PK
    }
    reflected_rental {
        varchar rental_id PK
        bigint recon_id FK
    }
    relocation_daily {
        varchar tenant_id PK
        date work_date PK
    }
    reflected_visit {
        varchar tenant_id PK
        varchar visit_id PK
        bigint recon_id FK
    }
    relocation_standard {
        varchar tenant_id PK
        bigint standard_version PK
    }
    recon_run {
        bigint recon_id PK
        varchar status
    }
    recon_pending {
        varchar tenant_id PK
        varchar recon_kind PK
        date target_date PK
    }
    recon_scope {
        varchar tenant_id PK
        varchar source_service PK
    }
```

그림에는 PK, FK, 상태 컬럼만 넣었습니다. 집계 테이블(`usage_daily`, `daily_user`, `reflected_rental`, `relocation_daily`, `reflected_visit`, `relocation_standard`)과 대조 테이블은 지자체 번호로 `tenant_snapshot`과 이어지지만 FK를 걸지 않습니다. 지자체 생성(EV-TNT-01)보다 대여 종료나 재배치 완료가 먼저 올 수 있기 때문입니다. 대여 번호, 방문 번호, 기준 버전, 적용 번호, 예약 번호는 다른 서비스의 값이라 FK 없이 값만 저장합니다(4장).

statistics에는 0.3의 업무 상태가 없습니다. 상태 컬럼은 지자체 상태 사본과 일일 대조의 진행 상태 둘뿐입니다. 증감·증감률, 도입 전 기대 건수, 절감 가능 인력·인건비는 조회할 때 계산하고 저장하지 않습니다(0.2).

## 2. 테이블 목록

| 테이블 | 뜻 | 기능명세서 0.2 데이터 | 스키마 | 예상 건수와 근거 |
|---|---|---|---|---|
| `tenant_snapshot` | 지자체 이름과 현재 상태의 사본. 목록 포함 여부와 이력 확인 지점 | 지자체 상태 · 정보 사본 | `central_statistics` | 지자체 수. 최대 999. 재참여는 새 번호라 새 행 |
| `tenant_status_history` | 실제로 적용된 상태 변경 한 건. tenant 적용 이력의 사본 | 지자체 활성 기간 이력 | `central_statistics` | 지자체 수 × 상태가 실제로 바뀐 횟수 |
| `tenant_active_period` | 지자체가 활성이던 구간 하나 | 지자체 활성 기간 이력 | `central_statistics` | 지자체 수 × 활성으로 바뀐 횟수 |
| `usage_daily` | 지자체의 대여 시작 날짜 하루치 대여 건수와 실이용자 수 | 이용 집계 | `central_statistics` | 지자체 수 × 운영 일수. 지자체당 한 해 365행 |
| `daily_user` | 그날 그 지자체를 실제로 이용한 익명 키 하나 | 일별 익명 이용자 집합 | `central_statistics` | 하루 실이용자 수 × 730일. 2년이 지나면 파기 |
| `reflected_rental` | 집계에 반영한 대여 한 건. 이벤트와 일일 대조의 이중 집계를 막는 기록 | 반영 완료 업무 번호 · 일일 대조 이력 | `central_statistics` | 90일(안) 동안 끝난 대여 수 |
| `relocation_daily` | 지자체의 작업 완료 날짜 하루치 완료 재배치 건수와 실제 이동 대수 | 재배치 실적 집계 | `central_statistics` | 지자체 수 × 운영 일수 |
| `reflected_visit` | 실적에 반영한 대여소 방문 완료 한 건 | 반영 완료 업무 번호 · 일일 대조 이력 | `central_statistics` | 90일(안) 동안의 완료 방문 수 |
| `relocation_standard` | 지자체의 도입 전 재배치 운영 기준 한 버전 | 지자체 재배치 운영 기준 이력 사본 | `central_statistics` | 지자체 수 × 기준을 바꾼 횟수 |
| `recon_run` | 일일 대조에서 지자체·구분·대상 일자 하나를 확인한 결과. 재구성 중 표시를 겸함 | 반영 완료 업무 번호 · 일일 대조 이력 | `central_statistics` | 지자체 수 × 구분 5 × 하루에 보는 날짜 수(대여·재배치는 14일(안)) × 보관 일수 |
| `recon_pending` | 다음 일일 대조에서 다시 볼 지자체·구분·날짜 | 반영 완료 업무 번호 · 일일 대조 이력 | `central_statistics` | 평소 0에 가까움. 실패와 사후 정정이 있을 때만 생김 |
| `recon_scope` | 지자체를 원천별로 일일 대조 대상에 두는지와 대조 마감 결과 | 반영 완료 업무 번호 · 일일 대조 이력 | `central_statistics` | 지자체 수 × 2 |

실제 숫자는 이용 규모 가정이 정해지면 채웁니다(7장).

**0.2 데이터와 테이블의 대응**

| 0.2 데이터 | 테이블 | 달라진 점 |
|---|---|---|
| 이용 집계 | `usage_daily` | 일 단위 지자체 행만 저장. 주·월·전국은 조회할 때 구함(D-STT-15) |
| 일별 익명 이용자 집합 | `daily_user` | 없음 |
| 재배치 실적 집계 | `relocation_daily` | 일 단위만 저장. 월은 합(D-STT-15) |
| 지자체 상태 · 정보 사본 | `tenant_snapshot` | 현재 적용 번호·최신 변경 번호·연속 이력 확인 번호·유효 예정 한 건도 이 행에 둠 |
| 지자체 활성 기간 이력 | `tenant_status_history`, `tenant_active_period` | 받은 적용 이력 네 항목과, 거기서 만든 활성 구간을 나눔(D-STT-14) |
| 지자체 재배치 운영 기준 이력 사본 | `relocation_standard` | 없음 |
| 반영 완료 업무 번호 · 일일 대조 이력 | `reflected_rental`, `reflected_visit`, `recon_run`, `recon_pending`, `recon_scope` | 업무 번호는 대여와 방문으로 나눔. 대조 이력에 재구성 중 표시, 다시 볼 대상, 원천별 마감을 더함(D-STT-10·16) |

## 3. 테이블 정의

'쓰는 기능'의 번호는 아래 기능을 가리킵니다.

| 번호 | 기능 |
|---|---|
| F-STT-01 | 전국 · 지자체별 이용 현황 조회 |
| F-STT-02 | 전국 · 지자체별 재배치 절감 효과 조회 |
| F-STT-03 | 통계 사전 집계 반영 |
| F-STT-04 | 일 1회 실제 기록 대조 · 보정 |

statistics가 발급하는 번호는 이력 번호(`period_id`)와 대조 번호(`recon_id`)뿐이고 밖으로 나가지 않아 `bigint` 자동 증가입니다(규격 7.1). 대여 번호는 rental이 지자체 번호를 앞에 붙여 만든 40자, 방문 번호는 field-ops의 값입니다.

**pod 2개에서 중복을 막는 장치.** 세 가지를 씁니다. 표의 '보장할 동작' 칸에 어느 것인지 적었습니다.

1. 유일 제약. 같은 대여, 같은 방문, 같은 버전, 같은 적용 확정, 같은 대조 대상이 두 번 들어가지 않게 합니다. 받는 이벤트는 모두 이것과 번호 비교로 가리고 `processed_event`를 쓰지 않습니다(5장).
2. 조건을 건 갱신. `UPDATE … WHERE 번호 = ? AND 읽은 값`처럼 읽은 값을 조건에 넣고, 바뀐 행이 1일 때만 다음 일(활성 구간 열기·닫기, 재구성)을 합니다. 일일 대조 스케줄은 ShedLock으로 한 pod만 실행하지만 이 조건은 그대로 둡니다(공통 규격 10장 `shedlock`).
3. 하루 행 잠금. 한 날짜의 건수·실이용자 수·익명 키 집합은 여러 테이블에 걸친 값이라, 그날의 `usage_daily` 또는 `relocation_daily` 행을 잡고 바꿉니다(3.4, 3.7).

**재계산해도 같은 값.** 저장한 수치는 모두 다른 행에서 다시 셀 수 있습니다. `usage_daily.rental_count`는 `reflected_rental`의 셈에 넣는 행 수, `unique_users`는 `daily_user`의 행 수, `relocation_daily`의 두 값은 `reflected_visit`의 행 수와 합, `tenant_active_period`는 `tenant_status_history`에서 나옵니다. 더하기로 쌓는 값이 원본과 어긋나도 재구성 한 번으로 맞고, 같은 재구성을 두 번 해도 결과가 같습니다.

### 3.1 tenant_snapshot

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `tenant_id` | varchar(3) | N | 없음 | 지자체 번호 | F-STT-01~04 |
| `tenant_name` | varchar(100) | Y | 없음 | 지자체 이름. EV-TNT-01·03으로 받음 | F-STT-01~03 |
| `info_change_no` | bigint | Y | 없음 | 이름에 반영한 정보 변경 번호 | F-STT-03·04 |
| `current_status` | varchar(16) | Y | 없음 | 적용 확정된 현재 상태. 이름만 먼저 받은 지자체는 NULL | F-STT-01~03 |
| `applied_no` | bigint | Y | 없음 | 현재 적용 번호 | F-STT-03·04 |
| `applied_at` | timestamptz | Y | 없음 | 현재 상태가 실제로 적용된 시각 | F-STT-03 |
| `latest_change_no` | bigint | Y | 없음 | 예정 등록·교체·취소를 포함한 최신 변경 번호 | F-STT-03·04 |
| `reservation_no` | bigint | Y | 없음 | 남은 유효 예정의 예약 번호 | F-STT-03·04 |
| `scheduled_status` | varchar(16) | Y | 없음 | 예정 상태. 집계에는 쓰지 않고 사본 대조에만 씀 | F-STT-03·04 |
| `scheduled_at` | timestamptz | Y | 없음 | 예정의 적용 시각 | F-STT-03·04 |
| `history_confirmed_no` | bigint | N | 0 | 연속 이력 확인 번호. 등록부터 이 번호까지 `tenant_status_history`가 끊김 없이 이어지고 활성 기간에 반영됨. 0은 아직 없음 | F-STT-02~04 |
| `is_listed` | boolean | N | false | 목록 포함. 한 번이라도 활성이 되면 참이고 다시 끄지 않음(R-STT-05) | F-STT-01~03 |
| `first_active_date` | date | Y | 없음 | 첫 활성일(KST). 이력이 등록부터 이어져 처음 활성을 확인했을 때 채움 | F-STT-02·03 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_tenant_snapshot` | `tenant_id` | 지자체당 한 행. 생성보다 상태·정보 변경이 먼저 와도 한 행만 생김 | D-STT-06, F-STT-03 E2 |
| CHECK | `ck_tenant_tenant` | `tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |
| CHECK | `ck_tenant_status` | `(current_status IS NULL AND applied_no IS NULL AND applied_at IS NULL AND latest_change_no IS NULL) OR (current_status IS NOT NULL AND current_status IN ('REGISTERED','READY','ACTIVE','PAUSED','ENDED') AND applied_no IS NOT NULL AND applied_no >= 1 AND applied_at IS NOT NULL AND latest_change_no IS NOT NULL AND latest_change_no >= applied_no)` | 상태를 받기 전에는 상태 칸이 모두 비고, 받은 뒤에는 모두 참. 최신 변경 번호는 현재 적용 번호보다 작지 않음 | D-STT-13 |
| CHECK | `ck_tenant_schedule` | `(reservation_no IS NULL AND scheduled_status IS NULL AND scheduled_at IS NULL) OR (current_status IS NOT NULL AND reservation_no IS NOT NULL AND scheduled_status IS NOT NULL AND scheduled_status IN ('REGISTERED','READY','ACTIVE','PAUSED','ENDED') AND scheduled_at IS NOT NULL)` | 예정 칸은 함께 있거나 함께 빔. 유효 예정은 한 건 | 공통 설계 8장 |
| CHECK | `ck_tenant_name` | `(tenant_name IS NULL) = (info_change_no IS NULL)` | 이름과 정보 변경 번호는 함께 있음 | D-STT-06 |
| CHECK | `ck_tenant_confirmed` | `history_confirmed_no >= 0 AND (history_confirmed_no = 0 OR (applied_no IS NOT NULL AND history_confirmed_no <= applied_no))` | 이력 확인 번호는 현재 적용 번호를 넘지 않음 | D-STT-13 |
| CHECK | `ck_tenant_listed` | `(first_active_date IS NULL OR is_listed) AND (current_status IS DISTINCT FROM 'ACTIVE' OR is_listed)` | 첫 활성일이 있거나 지금 활성이면 목록에 있음 | R-STT-05 |

번호 세 가지를 따로 비교합니다(D-STT-13). 한 트랜잭션에서 먼저 예정과 최신 변경 번호를 `UPDATE … WHERE tenant_id = ? AND (latest_change_no IS NULL OR latest_change_no < :받은 변경 번호)`로, 다음에 적용 확정이면 현재 상태를 `… AND (applied_no IS NULL OR applied_no < :받은 현재 적용 번호)`로 바꿉니다. 처음 받아 상태 칸이 모두 비어 있으면 한 문장으로 함께 채웁니다. 이름은 `info_change_no` 조건으로 바꿉니다. 같은 번호나 작은 번호는 바뀐 행이 0입니다. 다음 예정보다 늦게 온 적용 확정과 하루 한 번 대조로 찾은 적용 누락도 같은 문장으로 반영됩니다.

이력은 `UPDATE … SET history_confirmed_no = :적용 번호 WHERE tenant_id = ? AND history_confirmed_no = :직전 적용 번호`(등록은 0)가 1행을 바꿨을 때만 같은 트랜잭션에서 `tenant_active_period`를 엽니다·닫습니다. 두 pod가 같은 적용 확정을 동시에 처리해도 한쪽만 성공합니다. 0행이면 직전이 비어 있다는 뜻이라 현재 상태만 바꾸고 Tenant F-TNT-18로 빠진 구간을 받아 순서대로 같은 갱신을 합니다(F-STT-03 3단계).

지자체 생성(EV-TNT-01)은 `INSERT … ON CONFLICT DO NOTHING`입니다. 먼저 온 상태·이름을 덮지 않습니다(F-STT-03 E2). 조회(F-STT-01·02)는 이 테이블만 읽고 tenant를 부르지 않습니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `current_status / scheduled_status` | REGISTERED | 등록 대기 | Tenant R-TNT-01 |
| `current_status / scheduled_status` | READY | 준비 | Tenant R-TNT-01 |
| `current_status / scheduled_status` | ACTIVE | 활성 | Tenant R-TNT-01 |
| `current_status / scheduled_status` | PAUSED | 운영 중지 | Tenant R-TNT-01 |
| `current_status / scheduled_status` | ENDED | 운영 종료 | Tenant R-TNT-01 |

### 3.2 tenant_status_history

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `tenant_id` | varchar(3) | N | 없음 | 지자체 번호 | F-STT-02~04 |
| `applied_no` | bigint | N | 없음 | 적용 번호 | F-STT-03·04 |
| `prev_applied_no` | bigint | Y | 없음 | 직전 적용 번호. 등록은 NULL | F-STT-03·04 |
| `status` | varchar(16) | N | 없음 | 적용된 상태 | F-STT-02~04 |
| `applied_at` | timestamptz | N | 없음 | 실제 적용 시각. 이 시각의 한국 날짜가 활성 시작일·종료일 | F-STT-02~04 |
| `history_source` | varchar(10) | N | 없음 | 어디서 받았는지 | F-STT-03·04 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_tenant_status_history` | `tenant_id, applied_no` | 같은 적용 확정은 한 행. 이벤트와 이력 조회로 두 번 받아도 한 건 | D-STT-13·14 |
| FK | `fk_tenant_status_history_tenant_snapshot` | `tenant_id → tenant_snapshot(tenant_id)` | 사본 없는 이력이 생기지 않음 | F-STT-03 E2 |
| UNIQUE | `uq_thist_chain` | `(tenant_id, prev_applied_no)` | 한 적용 뒤에 이어지는 적용은 하나 | D-STT-13 |
| UNIQUE | `uq_thist_first` | `(tenant_id) WHERE prev_applied_no IS NULL` | 등록은 지자체당 한 건 | D-STT-14 |
| CHECK | `ck_thist_tenant` | `tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |
| CHECK | `ck_thist_chain` | `status IN ('REGISTERED','READY','ACTIVE','PAUSED','ENDED') AND applied_no >= 1 AND (prev_applied_no IS NULL OR prev_applied_no < applied_no) AND (prev_applied_no IS NULL) = (status = 'REGISTERED')` | 직전 번호가 없는 것은 등록뿐이고 직전은 항상 더 작음 | D-STT-14, Tenant F-TNT-18 |
| CHECK | `ck_thist_source` | `history_source IN ('EVENT','LOOKUP')` | 허용된 값만 저장 | F-STT-03 3단계 |

네 항목(직전 적용 번호, 적용 번호, 실제 시각, 상태)을 그대로 둡니다(D-STT-14). 받은 순서와 관계없이 `INSERT … ON CONFLICT DO NOTHING`으로 넣고, 활성 기간에 반영하는 것은 `tenant_snapshot.history_confirmed_no`가 이어질 때만 합니다. 활성 기간은 이 표에서 언제든 다시 만들 수 있습니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `status` | REGISTERED | 등록 대기 | Tenant R-TNT-01 |
| `status` | READY | 준비 | Tenant R-TNT-01 |
| `status` | ACTIVE | 활성 | Tenant R-TNT-01 |
| `status` | PAUSED | 운영 중지 | Tenant R-TNT-01 |
| `status` | ENDED | 운영 종료 | Tenant R-TNT-01 |
| `history_source` | EVENT | EV-TNT-01의 등록, EV-TNT-02의 적용 확정 | F-STT-03 2·3단계 |
| `history_source` | LOOKUP | Tenant F-TNT-18 실제 상태 변경 이력 제공으로 채움 | F-STT-03 3단계, F-STT-04 |

### 3.3 tenant_active_period

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `period_id` | bigint | N | 자동 증가 | 이력 번호 | F-STT-02·03 |
| `tenant_id` | varchar(3) | N | 없음 | 지자체 번호 | F-STT-02·03 |
| `start_date` | date | N | 없음 | 활성 시작일(KST). 활성으로 바뀐 적용 시각의 날짜 | F-STT-02·03 |
| `end_date` | date | Y | 없음 | 활성 종료일(KST). 운영 중지·종료로 바뀐 적용 시각의 날짜. 그날까지 활성 운영일로 셈. 지금 활성이면 NULL | F-STT-02·03 |
| `opened_applied_no` | bigint | N | 없음 | 이 구간을 연 적용 번호 | F-STT-03·04 |
| `closed_applied_no` | bigint | Y | 없음 | 이 구간을 닫은 적용 번호 | F-STT-03·04 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_tenant_active_period` | `period_id` | 구간 하나 | D-STT-12 |
| FK | `fk_tenant_active_period_tenant_status_history` | `(tenant_id, opened_applied_no) → tenant_status_history(tenant_id, applied_no)` | 이력 없는 구간이 생기지 않음 | D-STT-14 |
| UNIQUE | `uq_period_open` | `(tenant_id) WHERE end_date IS NULL` | 지자체당 열린 구간 하나. 활성 재통지로 다시 열지 않음 | D-STT-06 |
| UNIQUE | `uq_period_opened` | `(tenant_id, opened_applied_no)` | 같은 적용 확정으로 구간을 두 번 열지 않음 | D-STT-06 |
| CHECK | `ck_period_tenant` | `tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |
| CHECK | `ck_period_range` | `(end_date IS NULL) = (closed_applied_no IS NULL) AND (end_date IS NULL OR end_date >= start_date) AND (closed_applied_no IS NULL OR closed_applied_no > opened_applied_no)` | 종료일과 닫은 번호는 함께 있고 시작보다 앞서지 않음 | D-STT-12 |
| INDEX | `ix_period_tenant` | `(tenant_id, start_date)` | 조회 기간과 겹치는 구간 찾기(F-STT-02 3단계) | D-STT-12 |

닫을 때는 `UPDATE … SET end_date = ?, closed_applied_no = ? WHERE tenant_id = ? AND end_date IS NULL`입니다. 같은 날 중지와 재개가 반복되면 날짜가 겹치는 구간이 둘 생기므로, 활성 운영일은 구간의 날짜를 펼쳐 중복 없이 셉니다(R-STT-04). 그래서 구간끼리 겹치지 않게 하는 제약은 두지 않습니다.

### 3.4 usage_daily

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `tenant_id` | varchar(3) | N | 없음 | 지자체 번호 | F-STT-01·03·04 |
| `use_date` | date | N | 없음 | 대여 시작 날짜(KST) | F-STT-01·03·04 |
| `rental_count` | integer | N | 0 | 유효 대여 건수. `reflected_rental`에서 이 날짜의 셈에 넣는 행 수와 같음 | F-STT-01·03·04 |
| `unique_users` | integer | Y | 0 | 그날 실이용자 수. `daily_user`에서 이 날짜의 행 수와 같음. 익명 키를 파기한 날짜는 NULL(산출 불가) | F-STT-01·03·04 |
| `reflected_at` | timestamptz | N | now() | 최종 반영 시각 | F-STT-01·03·04 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_usage_daily` | `tenant_id, use_date` | 지자체·날짜당 한 행. 그날 집계를 바꾸는 처리의 잠금 대상 | D-STT-15 |
| CHECK | `ck_usage_tenant` | `tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |
| CHECK | `ck_usage_count` | `rental_count >= 0 AND (unique_users IS NULL OR (unique_users >= 0 AND unique_users <= rental_count))` | 건수는 음수가 아니고 실이용자 수는 대여 건수를 넘지 않음 | R-STT-03 |
| INDEX | `ix_usage_date` | `(use_date)` | 전국 합계와 전체 지자체 목록을 날짜 범위로 읽기(F-STT-01) | D-STT-15 |

**하루 단위로 줄 세우는 방법.** 그날 집계를 바꾸는 처리(대여 종료 이벤트 반영, 일일 대조의 재구성)는 먼저 이 행을 `INSERT … ON CONFLICT DO NOTHING`으로 만든 뒤 `SELECT … FOR UPDATE`로 잡습니다. 그다음 `recon_run`의 재구성 중 표시를 확인하고, `reflected_rental`·`daily_user`에 넣어 **실제로 들어간 행 수만큼만** `rental_count`와 `unique_users`를 올립니다. pod 2개에 같은 대여의 이벤트가 동시에 와도 `pk_reflected_rental`에 한쪽만 들어가 1건만 늘어납니다(NF-STT-02).

주·월·전국의 대여 건수는 이 표를 날짜 범위로 더해서 구합니다. 주·월·전국·임의 기간의 실이용자 수는 `daily_user`에서 조회할 때 중복 없이 셉니다(D-STT-15). 주·월·전국 행을 따로 저장하지 않으므로 하루를 다시 구성하면 그 날짜가 든 주·월·전국 수치도 함께 맞습니다(F-STT-04 2단계).

지자체별 최종 집계 반영 시각은 조회 기간 안에서 그 지자체의 가장 늦은 `reflected_at`, 전체는 그중 가장 늦은 값입니다(R-STT-05).

### 3.5 daily_user

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `tenant_id` | varchar(3) | N | 없음 | 지자체 번호 | F-STT-01·03·04 |
| `use_date` | date | N | 없음 | 대여 시작 날짜(KST) | F-STT-01·03·04 |
| `anon_key` | bytea | N | 없음 | 단방향 해시 익명 키 32바이트. 전국 공통 고정 솔트로 만든 HMAC-SHA-256(안). 이용자 번호는 저장하지 않음 | F-STT-01·03·04 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_daily_user` | `tenant_id, use_date, anon_key` | 같은 사람은 지자체·날짜당 한 행. 같은 날 두 번 타도 1명 | D-STT-07 |
| CHECK | `ck_duser_tenant` | `tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |
| CHECK | `ck_duser_key` | `octet_length(anon_key) = 32` | 해시 길이 | R-STT-02 |
| INDEX | `ix_duser_date` | `(use_date, anon_key)` | 전국 중복 제거와 2년 지난 날짜의 파기 | D-STT-07, R-STT-02 |

대여 번호를 두지 않습니다. 어느 대여가 누구의 것인지 이 스키마에서 이을 수 없습니다(R-STT-02). 그래서 미이용 정정으로 대여 한 건이 빠질 때 키 하나만 지울 수 없고, 그날 종료 목록을 끝까지 받은 뒤 `DELETE … WHERE tenant_id = ? AND use_date = ?`와 다시 넣기를 한 트랜잭션으로 합니다(F-STT-04 2단계). 일부만 받았으면 이 트랜잭션을 시작하지 않습니다(E2).

전국 실이용자는 지자체를 빼고 `count(DISTINCT anon_key)`로 셉니다. 두 지자체를 이용한 사람은 전국에서 1명입니다(R-STT-03).

### 3.6 reflected_rental

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `rental_id` | varchar(40) | N | 없음 | 대여 번호. rental이 발급. 지자체 번호로 시작 | F-STT-03·04 |
| `tenant_id` | varchar(3) | N | 없음 | 지자체 번호 | F-STT-03·04 |
| `start_date` | date | N | 없음 | 대여 시작 날짜(KST). 이 날짜의 건수에 셈 | F-STT-03·04 |
| `is_counted` | boolean | N | 없음 | 셈에 넣는지. '요금 없이 종료'이거나 대조 때 원본 목록에 없던 건은 거짓 | F-STT-03·04 |
| `reflect_source` | varchar(10) | N | 없음 | 처음 넣은 흐름 | F-STT-03·04 |
| `recon_id` | bigint | Y | 없음 | 이 행을 마지막으로 확인한 대조. 재구성 때 원본 목록에 있던 행에 표시 | F-STT-04 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_reflected_rental` | `rental_id` | 대여 한 건은 한 번만 반영. 같은 이벤트 10번, 대조 뒤 늦게 온 이벤트 모두 여기서 걸림 | D-STT-09, NF-STT-02 |
| FK | `fk_reflected_rental_recon_run` | `recon_id → recon_run(recon_id) ON DELETE SET NULL` | 확인한 대조를 가리킴. 대조 이력을 지워도 행은 남음 | D-STT-09 |
| CHECK | `ck_rrental_tenant` | `tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |
| CHECK | `ck_rrental_owner` | `left(rental_id, 4) = tenant_id \|\| '-'` | 대여 번호의 지자체와 행의 지자체가 같음 | 규격 1장 |
| CHECK | `ck_rrental_source` | `reflect_source IN ('EVENT','RECON')` | 허용된 값만 저장 | D-STT-09 |
| INDEX | `ix_rrental_day` | `(tenant_id, start_date) WHERE is_counted` | 그날 유효 건수 다시 세기 | D-STT-15 |
| INDEX | `ix_rrental_purge` | `(start_date)` | 보관 기간이 지난 행 지우기 | D-STT-17 |

이용자 번호와 익명 키를 두지 않습니다. 정정 표시가 붙은 EV-RNT-03은 이 표에 넣지 않고 무시합니다. 새 대여가 아니고, 원래 시작일은 일일 대조의 정정 재전송 목록으로 다시 구성합니다(F-STT-03 1단계, Rent D-RNT-102).

재구성은 받은 목록을 `INSERT … ON CONFLICT (rental_id) DO UPDATE SET is_counted = ?, recon_id = :이번 대조`로 넣고, `UPDATE … SET is_counted = false WHERE tenant_id = ? AND start_date = ? AND recon_id IS DISTINCT FROM :이번 대조`로 목록에 없던 행을 뺀 뒤, `ix_rrental_day`로 다시 세어 `usage_daily.rental_count`에 씁니다. 같은 목록으로 몇 번을 해도 결과가 같습니다.

보관 기간보다 오래된 시작일의 최초 종료 이벤트가 오면 반영 여부를 알 수 없으므로 더하지 않고 `recon_pending`에 그 날짜를 넣습니다(F-STT-03 E3, D-STT-17).

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `reflect_source` | EVENT | 대여 종료(EV-RNT-03)의 최초 종료 | F-STT-03 1단계 |
| `reflect_source` | RECON | 일일 대조의 종료 목록·미이용 정정 목록 | F-STT-04 2단계 |

### 3.7 relocation_daily

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `tenant_id` | varchar(3) | N | 없음 | 지자체 번호 | F-STT-02·03·04 |
| `work_date` | date | N | 없음 | 작업을 완료한 날짜(KST) | F-STT-02·03·04 |
| `visit_count` | integer | N | 0 | 완료 재배치 건수. 대여소 방문 완료 1회가 1건. `reflected_visit`에서 이 날짜의 셈에 넣는 행 수와 같음 | F-STT-02·03·04 |
| `moved_bike_count` | integer | N | 0 | 실제 이동 대수. 대여소 정상 배치 확정 대수의 합 | F-STT-02·03·04 |
| `reflected_at` | timestamptz | N | now() | 최종 반영 시각 | F-STT-02·03·04 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_relocation_daily` | `tenant_id, work_date` | 지자체·날짜당 한 행. 그날 실적을 바꾸는 처리의 잠금 대상 | D-STT-15 |
| CHECK | `ck_reloc_tenant` | `tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |
| CHECK | `ck_reloc_count` | `visit_count >= 0 AND moved_bike_count >= 0 AND (visit_count > 0 OR moved_bike_count = 0)` | 건수와 대수는 음수가 아니고 방문 없이 이동 대수만 있지 않음 | R-STT-04 |
| INDEX | `ix_reloc_date` | `(work_date)` | 전국 합계와 전체 지자체 목록을 날짜 범위로 읽기(F-STT-02) | D-STT-15 |

`usage_daily`와 같은 방법으로 씁니다. 이 행을 잡고, 재구성 중 표시를 확인하고, `reflected_visit`에 실제로 들어갔을 때만 1건과 그 방문의 대수를 더합니다. 월 실적은 날짜 범위의 합입니다(D-STT-15).

### 3.8 reflected_visit

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `tenant_id` | varchar(3) | N | 없음 | 지자체 번호 | F-STT-03·04 |
| `visit_id` | varchar(40) | N | 없음 | 방문 번호. field-ops가 발급 | F-STT-03·04 |
| `work_date` | date | N | 없음 | 완료 시각의 날짜(KST) | F-STT-03·04 |
| `moved_bike_count` | integer | N | 없음 | 정상 배치 확정 대수. 수거만 한 방문은 0 | F-STT-03·04 |
| `is_counted` | boolean | N | 없음 | 셈에 넣는지. 대조 때 원본 목록에 없던 건은 거짓 | F-STT-03·04 |
| `reflect_source` | varchar(10) | N | 없음 | 처음 넣은 흐름 | F-STT-03·04 |
| `recon_id` | bigint | Y | 없음 | 이 행을 마지막으로 확인한 대조 | F-STT-04 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_reflected_visit` | `tenant_id, visit_id` | 방문 한 건은 한 번만 반영 | D-STT-09, NF-STT-02 |
| FK | `fk_reflected_visit_recon_run` | `recon_id → recon_run(recon_id) ON DELETE SET NULL` | 확인한 대조를 가리킴. 대조 이력을 지워도 행은 남음 | D-STT-09 |
| CHECK | `ck_rvisit_tenant` | `tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |
| CHECK | `ck_rvisit_value` | `moved_bike_count >= 0 AND reflect_source IN ('EVENT','RECON')` | 대수는 음수가 아니고 허용된 값만 저장 | R-STT-04 |
| INDEX | `ix_rvisit_day` | `(tenant_id, work_date) WHERE is_counted` | 그날 실적 다시 세기 | D-STT-15 |
| INDEX | `ix_rvisit_purge` | `(work_date)` | 보관 기간이 지난 행 지우기 | D-STT-17 |

재구성은 `reflected_rental`과 같습니다. 목록을 넣고, 목록에 없던 행을 빼고, `count(*)`와 `sum(moved_bike_count)`를 `relocation_daily`에 씁니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `reflect_source` | EVENT | 재배치 작업 완료(EV-FOP-01) | F-STT-03 5단계 |
| `reflect_source` | RECON | 일일 대조의 완료 방문 목록 | F-STT-04 3단계 |

### 3.9 relocation_standard

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `tenant_id` | varchar(3) | N | 없음 | 지자체 번호 | F-STT-02~04 |
| `standard_version` | bigint | N | 없음 | 기준 버전. field-ops가 발급 | F-STT-02~04 |
| `apply_start_date` | date | N | 없음 | 적용 시작일(KST). 이 날짜부터 다음 버전의 시작 전날까지 유효 | F-STT-02~04 |
| `monthly_avg_visits` | numeric(9,2) | N | 없음 | 도입 전 월평균 건수(방문 단위). 0이면 기준 미등록으로 봄 | F-STT-02~04 |
| `contract_fte` | numeric(7,2) | N | 없음 | 계약 인력(FTE) | F-STT-02~04 |
| `monthly_labor_cost` | bigint | N | 없음 | 지자체 전체 월 계약 인건비(원) | F-STT-02~04 |
| `copy_source` | varchar(10) | N | 없음 | 어디서 받았는지 | F-STT-03·04 |
| `synced_at` | timestamptz | N | now() | 갱신 시각 | F-STT-03·04 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_relocation_standard` | `tenant_id, standard_version` | 같은 버전은 한 행. 덮어쓰지 않고 이력으로 쌓음 | D-STT-03 |
| CHECK | `ck_standard_tenant` | `tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |
| CHECK | `ck_standard_value` | `standard_version >= 1 AND monthly_avg_visits >= 0 AND contract_fte >= 0 AND monthly_labor_cost >= 0 AND copy_source IN ('EVENT','RECON')` | 기준값의 범위와 허용된 값 | R-STT-04 |
| INDEX | `ix_standard_effective` | `(tenant_id, apply_start_date, standard_version)` | 그 날짜에 유효한 기준 찾기. 적용 시작일이 그 날짜 이하인 것 중 최신 버전(F-STT-02 3단계) | D-STT-03 |

`INSERT … ON CONFLICT DO NOTHING`입니다. 이력이라 버전이 뒤바뀌어 도착해도 없는 버전이면 넣습니다. 현재 값 하나를 고르는 사본이 아니므로 순서 역전으로 틀어지지 않습니다. 적용 시작일이 아직 오지 않은 버전은 조회할 때 `apply_start_date <= 그 날짜` 조건으로 걸러집니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `copy_source` | EVENT | 재배치 운영 기준 변경(EV-FOP-04) | F-STT-03 6단계 |
| `copy_source` | RECON | 일일 대조에서 빠진 버전을 채움 | F-STT-04 3단계 |

### 3.10 recon_run

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `recon_id` | bigint | N | 자동 증가 | 대조 번호 | F-STT-04 |
| `tenant_id` | varchar(3) | N | 없음 | 지자체 번호 | F-STT-03·04 |
| `recon_kind` | varchar(16) | N | 없음 | 대조 구분 | F-STT-03·04 |
| `target_date` | date | N | 없음 | 대상 일자(KST). 대여는 시작일, 재배치는 완료일, 두 정정 목록은 정정일, 운영 기준은 배치 날짜의 전날 | F-STT-03·04 |
| `batch_date` | date | N | 없음 | 이 확인을 한 일일 대조의 날짜(KST) | F-STT-04 |
| `trigger_reason` | varchar(20) | N | 없음 | 대상에 든 이유 | F-STT-04 |
| `status` | varchar(12) | N | 없음 | 진행 상태 | F-STT-03·04 |
| `hold_expires_at` | timestamptz | Y | 없음 | 재구성 중 표시의 만료 시각. 시작부터 10분(안). 재구성 중일 때만 있음 | F-STT-03·04 |
| `source_count` | integer | Y | 없음 | 담당 서비스의 실제 수치. 대여는 유효 건수, 재배치는 완료 건수, 정정 목록은 그 목록의 건수, 운영 기준은 버전 수 | F-STT-04 |
| `before_count` | integer | Y | 없음 | 보정 전 통계 수치. 정정 목록은 끝까지 받은 목록의 건수, 운영 기준은 갖고 있던 버전 수 | F-STT-04 |
| `after_count` | integer | Y | 없음 | 보정 후 통계 수치. 완료한 대조에서는 실제 수치와 같음 | F-STT-04 |
| `source_quantity` | integer | Y | 없음 | 담당 서비스의 실제 이동 대수. 재배치만 | F-STT-04 |
| `before_quantity` | integer | Y | 없음 | 보정 전 이동 대수. 재배치만 | F-STT-04 |
| `after_quantity` | integer | Y | 없음 | 보정 후 이동 대수. 재배치만 | F-STT-04 |
| `is_adjusted` | boolean | N | false | 보정 여부. 수치가 같아도 정정 때문에 다시 구성했으면 참 | F-STT-04 |
| `fail_reason` | varchar(20) | Y | 없음 | 실패 사유 | F-STT-04 |
| `finished_at` | timestamptz | Y | 없음 | 대조 시각. 끝났을 때 | F-STT-04 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_recon_run` | `recon_id` | 확인 하나 | D-STT-09 |
| UNIQUE | `uq_recon_batch` | `(tenant_id, recon_kind, target_date, batch_date)` | 같은 날 스케줄이 두 pod에서 돌아도 대상 하나는 한 번만 확인. 실행 잠금(ShedLock)이 풀린 뒤 다시 돌 때를 막음 | D-STT-16 |
| UNIQUE | `uq_recon_hold` | `(tenant_id, recon_kind, target_date) WHERE status = 'REBUILDING'` | 지자체·구분·날짜에 재구성 중 표시는 하나. 이벤트가 보류 여부를 여기서 확인 | D-STT-16 |
| CHECK | `ck_recon_tenant` | `tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |
| CHECK | `ck_recon_kind` | `recon_kind IN ('RENTAL','RELOCATION','STANDARD','RESEND_LIST','UNUSED_LIST') AND trigger_reason IN ('DAILY','RETRY','CORRECTION_RESEND','UNUSED_CORRECTION','LATE_EVENT') AND target_date <= batch_date` | 허용된 값만 저장하고 미래 날짜를 대조하지 않음 | D-STT-09 |
| CHECK | `ck_recon_status` | `status IN ('REBUILDING','DONE','FAILED') AND (status = 'REBUILDING') = (hold_expires_at IS NOT NULL) AND (status = 'REBUILDING') = (finished_at IS NULL) AND (status <> 'REBUILDING' OR recon_kind IN ('RENTAL','RELOCATION'))` | 재구성 중일 때만 만료 시각이 있고 끝난 시각이 빔. 보류는 대여와 재배치에만 있음 | D-STT-16 |
| CHECK | `ck_recon_result` | `(status <> 'DONE' OR (source_count IS NOT NULL AND before_count IS NOT NULL AND after_count IS NOT NULL AND after_count = source_count)) AND (status = 'FAILED') = (fail_reason IS NOT NULL) AND (fail_reason IS NULL OR fail_reason IN ('NO_RESPONSE','PARTIAL_LIST','COUNT_MISMATCH','HOLD_EXPIRED')) AND (status = 'DONE' OR NOT is_adjusted)` | 끝난 대조는 수치가 모두 있고 보정 뒤 수치가 원본과 같음. 실패에는 사유가 있고 보정은 완료에만 | NF-STT-05 |
| CHECK | `ck_recon_quantity` | `(recon_kind = 'RELOCATION' OR (source_quantity IS NULL AND before_quantity IS NULL AND after_quantity IS NULL)) AND (recon_kind <> 'RELOCATION' OR status <> 'DONE' OR (source_quantity IS NOT NULL AND before_quantity IS NOT NULL AND after_quantity IS NOT NULL AND after_quantity = source_quantity))` | 이동 대수는 재배치에만 있고 끝난 재배치 대조에는 모두 있음 | R-STT-04 |
| CHECK | `ck_recon_nonneg` | `COALESCE(source_count, 0) >= 0 AND COALESCE(before_count, 0) >= 0 AND COALESCE(after_count, 0) >= 0 AND COALESCE(source_quantity, 0) >= 0 AND COALESCE(before_quantity, 0) >= 0 AND COALESCE(after_quantity, 0) >= 0` | 수치는 음수가 아님 | NF-STT-05 |
| INDEX | `ix_recon_batch_date` | `(batch_date)` | 보관 기간이 지난 이력 지우기 | D-STT-17 |

**수치가 같은 날짜**는 `DONE` 행을 바로 넣습니다. **차이가 있거나 정정 목록에서 찾은 날짜**는 `REBUILDING` 행을 넣어 커밋한 뒤 담당 서비스에서 목록을 끝까지 받고, 한 트랜잭션에서 ① 그날 집계 행(`usage_daily` 또는 `relocation_daily`)을 잡고 ② `UPDATE recon_run SET status = 'DONE', … WHERE recon_id = ? AND status = 'REBUILDING'`이 1행을 바꿨을 때만 ③ 재구성하고 ④ `recon_pending`의 그 대상을 지웁니다. 목록을 받는 동안에는 DB 잠금을 잡지 않습니다.

**보류.** 이벤트 처리는 그날 집계 행을 잡은 뒤 `uq_recon_hold`로 표시를 찾습니다. 만료 전이면 반영하지 않고 실패로 돌려 공통 재시도(공통 API·DB 규격 4.3의 6번)로 다시 받습니다. 보류한 이벤트를 따로 저장하지 않습니다. 재구성이 끝나면 다시 온 이벤트가 `pk_reflected_rental`·`pk_reflected_visit`로 걸러져 새로 생긴 건만 반영됩니다(F-STT-04 4단계). 만료가 지났으면 `UPDATE … SET status = 'FAILED', fail_reason = 'HOLD_EXPIRED', hold_expires_at = NULL, finished_at = now() WHERE recon_id = ? AND status = 'REBUILDING' AND hold_expires_at < now()`로 풀고 `recon_pending`에 넣은 뒤 반영합니다. 멈춘 pod가 뒤늦게 재구성하려 해도 ②에서 0행이라 덮어쓰지 못합니다(D-STT-16).

실패(`NO_RESPONSE`, `PARTIAL_LIST`, `COUNT_MISMATCH`)는 `FAILED`로 닫고 같은 트랜잭션에서 `recon_pending`에 넣습니다. 집계와 익명 키 집합은 건드리지 않습니다(F-STT-04 E2).

지자체 상태 사본의 하루 대조(Tenant F-TNT-14·15·18)는 이 표에 남기지 않습니다. 결과가 `tenant_snapshot`의 번호 세 개에 그대로 남고, 실패하면 번호가 뒤처진 채라 다음 날 다시 맞춥니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `recon_kind` | RENTAL | 대여. 시작일별 유효 건수와 종료 목록 | F-STT-04 2단계 |
| `recon_kind` | RELOCATION | 재배치. 완료일별 건수·이동 대수와 완료 방문 목록 | F-STT-04 3단계 |
| `recon_kind` | STANDARD | 운영 기준 이력 | F-STT-04 3단계 |
| `recon_kind` | RESEND_LIST | 정정 재전송 목록. 정정일별 | F-STT-04 1단계 |
| `recon_kind` | UNUSED_LIST | 미이용 정정 목록. 정정일별 | F-STT-04 1단계 |
| `trigger_reason` | DAILY | 전날과 최근 14일(안) | 0.5 |
| `trigger_reason` | RETRY | 이전 대조 실패일 | F-STT-04 E1·E2 |
| `trigger_reason` | CORRECTION_RESEND | 정정 재전송 목록에서 찾은 원래 시작일 | F-STT-04 1단계 |
| `trigger_reason` | UNUSED_CORRECTION | 미이용 정정 목록에서 찾은 원래 시작일 | F-STT-04 1단계 |
| `trigger_reason` | LATE_EVENT | 반영 여부를 알 수 없는 늦은 이벤트, 만료된 재구성 중 표시 | F-STT-03 E3 |
| `status` | REBUILDING | 재구성 중. 이 지자체·날짜의 실시간 이벤트를 보류 | R-STT-06 |
| `status` | DONE | 대조 완료 | F-STT-04 4단계 |
| `status` | FAILED | 대조 실패. 기존 값 유지 | F-STT-04 E1·E2 |
| `fail_reason` | NO_RESPONSE | 조회 실패·응답 없음 | F-STT-04 E1 |
| `fail_reason` | PARTIAL_LIST | 목록을 끝까지 받지 못함 | F-STT-04 E2 |
| `fail_reason` | COUNT_MISMATCH | 받은 목록의 건수가 함께 받은 건수와 다름 | F-STT-04 E2 |
| `fail_reason` | HOLD_EXPIRED | 재구성이 만료 시각까지 끝나지 않아 이벤트 쪽이 표시를 풂 | D-STT-16 |

### 3.11 recon_pending

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `tenant_id` | varchar(3) | N | 없음 | 지자체 번호 | F-STT-03·04 |
| `recon_kind` | varchar(16) | N | 없음 | 대조 구분. `recon_run`과 같은 값 | F-STT-03·04 |
| `target_date` | date | N | 없음 | 다시 볼 대상 일자(KST). 최근 14일(안) 밖일 수 있음 | F-STT-03·04 |
| `pending_reason` | varchar(20) | N | 없음 | 남은 이유. 다음 대조의 `trigger_reason`이 됨 | F-STT-03·04 |
| `requested_at` | timestamptz | N | now() | 처음 남긴 시각 | F-STT-03·04 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_recon_pending` | `tenant_id, recon_kind, target_date` | 같은 대상은 한 행. 여러 번 남겨도 한 번만 대조 | D-STT-09 |
| CHECK | `ck_pending_tenant` | `tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |
| CHECK | `ck_pending_kind` | `recon_kind IN ('RENTAL','RELOCATION','STANDARD','RESEND_LIST','UNUSED_LIST') AND pending_reason IN ('RETRY','CORRECTION_RESEND','UNUSED_CORRECTION','LATE_EVENT')` | 허용된 값만 저장 | D-STT-09 |

`INSERT … ON CONFLICT DO NOTHING`으로 넣고, 그 대상의 대조가 `DONE`이 되는 트랜잭션에서 지웁니다. 일일 대조의 대상은 '전날과 최근 14일(안)'에 이 표의 행을 더한 것입니다. 두 정정 목록에서 찾은 원래 시작일은 기간 밖이어도 여기에 넣어 재구성합니다(F-STT-04 1단계). 주기 스케줄을 새로 만들지 않습니다.

### 3.12 recon_scope

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `tenant_id` | varchar(3) | N | 없음 | 지자체 번호 | F-STT-04 |
| `source_service` | varchar(10) | N | 없음 | 원천. 대여 쪽과 재배치·운영 기준 쪽을 따로 마감 | F-STT-04 |
| `scope_status` | varchar(16) | N | 'ACTIVE' | 대조 대상 상태 | F-STT-04 |
| `closing_date` | date | Y | 없음 | 원천이 '대조 마감' 표시와 함께 준 마감 날짜 | F-STT-04 |
| `last_done_date` | date | Y | 없음 | 원천이 응답해 대조를 마친 가장 늦은 대상 일자 | F-STT-04 |
| `last_batch_date` | date | Y | 없음 | 응답 여부를 마지막으로 기록한 일일 대조의 날짜 | F-STT-04 |
| `fail_streak` | integer | N | 0 | 연속으로 응답하지 않은 일일 대조 횟수. 응답하면 0 | F-STT-04 |
| `closed_at` | timestamptz | Y | 없음 | 대상에서 뺀 시각. 대조 완료 시각 또는 무응답 제외 시각 | F-STT-04 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_recon_scope` | `tenant_id, source_service` | 지자체·원천당 한 행 | D-STT-10 |
| CHECK | `ck_scope_tenant` | `tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |
| CHECK | `ck_scope_status` | `source_service IN ('RENTAL','FIELD_OPS') AND scope_status IN ('ACTIVE','COMPLETED','NO_RESPONSE') AND fail_streak >= 0 AND (scope_status = 'ACTIVE') = (closed_at IS NULL)` | 허용된 값만 저장하고 대상에서 뺀 행에만 뺀 시각이 있음 | D-STT-10 |
| CHECK | `ck_scope_evidence` | `(scope_status <> 'COMPLETED' OR (closing_date IS NOT NULL AND last_done_date IS NOT NULL AND last_done_date >= closing_date)) AND (scope_status <> 'NO_RESPONSE' OR (closing_date IS NULL AND fail_streak > 0))` | 대조 완료는 마감 날짜를 받고 그 날짜까지 대조를 마친 경우뿐. 무응답 제외는 마감 날짜를 받지 못한 경우뿐 | D-STT-10, Rent D-RNT-144 |
| INDEX | `ix_scope_active` | `(source_service) WHERE scope_status = 'ACTIVE'` | 오늘 대조할 지자체 찾기 | D-STT-10 |

응답 여부는 일일 대조 하루에 한 번만 셉니다. 무응답은 `UPDATE … SET fail_streak = fail_streak + 1, last_batch_date = :오늘 WHERE … AND scope_status = 'ACTIVE' AND (last_batch_date IS NULL OR last_batch_date < :오늘)`, 응답은 같은 조건에 `fail_streak = 0`입니다. 두 pod가 같은 날 돌아도 한 번만 바뀝니다.

마감 날짜를 받으면 `closing_date`에 저장하고 그 날짜까지의 대조를 계속합니다. `UPDATE … SET scope_status = 'COMPLETED', closed_at = now() WHERE … AND scope_status = 'ACTIVE' AND last_done_date >= closing_date AND NOT EXISTS (그 지자체·원천의 recon_pending)`가 성공하면 대상에서 빠집니다. `tenant_snapshot.current_status = 'ENDED'`인 지자체가 마감 날짜 없이 `fail_streak`이 7(안)에 이르면 `NO_RESPONSE`로 뺍니다. 지난 기간의 집계는 그대로 둡니다(F-STT-04 E3).

철거 전 확인(Tenant F-TNT-12)은 `COMPLETED` 행만 증빙으로 봅니다. statistics는 이벤트를 보내지 않으므로 운영 경보는 같은 조건에서 mileage가 요청합니다(D-STT-10, Mileage D-MIL-34).

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `source_service` | RENTAL | rental(F-RNT-32). 대여와 두 정정 목록 | F-STT-04 1·2단계 |
| `source_service` | FIELD_OPS | field-ops(F-FOP-12). 재배치와 운영 기준 | F-STT-04 3단계 |
| `scope_status` | ACTIVE | 대조 대상 | F-STT-04 |
| `scope_status` | COMPLETED | 마감 날짜까지 대조 완료. 철거 전 확인의 증빙 | F-STT-04 E3 |
| `scope_status` | NO_RESPONSE | 무응답 제외(마감 날짜 미수신, 완료 증빙 제외) | F-STT-04 E3 |

## 4. 다른 서비스의 사본

| 사본 테이블 | 원본 서비스·ID | 수신 이벤트·초기 조회 | 버전 컬럼과 비교 범위 | 누락 대조 기능 |
|---|---|---|---|---|
| `tenant_snapshot` | tenant · 지자체 번호 | EV-TNT-01 지자체 생성, EV-TNT-02 지자체 상태 변경, EV-TNT-03 지자체 정보 변경 | 상태는 `latest_change_no`(예정 포함)와 `applied_no`(적용 확정), 이름은 `info_change_no`. 지자체마다 더 큰 값만 반영 | F-STT-04. 하루 한 번 Tenant F-TNT-15 목록으로 대상을 찾고 F-TNT-14로 두 번호를 비교 |
| `tenant_status_history`, `tenant_active_period` | tenant · 지자체 번호와 적용 번호 | EV-TNT-01의 등록, EV-TNT-02의 적용 확정. 직전 적용 번호가 이어지지 않으면 Tenant F-TNT-18 | `tenant_snapshot.history_confirmed_no`. 직전 적용 번호가 이 값과 같을 때만 다음으로 나아감 | F-STT-03 3단계, F-STT-04. `history_confirmed_no`가 `applied_no`보다 뒤처지면 Tenant F-TNT-18로 채움 |
| `relocation_standard` | field-ops · 지자체 번호와 기준 버전 | EV-FOP-04 재배치 운영 기준 변경 | `standard_version`. 없는 버전만 넣음 | F-STT-04 3단계. 하루 한 번 FieldOps F-FOP-12의 운영 기준 이력과 비교해 빠진 버전을 넣음 |

아래 값은 사본이 아니라 집계의 재료입니다. 받은 값을 그대로 저장하고, 원본과의 차이는 일일 대조가 날짜 단위로 맞춥니다.

| 저장 위치 | 원본 서비스·ID | 받는 경로 | 대조 |
|---|---|---|---|
| `reflected_rental`, `usage_daily`, `daily_user` | 지역 rental · 대여 번호 | EV-RNT-03 대여 종료(최초 종료만), Rent F-RNT-32의 종료 목록·미이용 정정 목록 | F-STT-04 1·2단계. 시작일별 유효 건수 비교, 차이·정정 날짜는 목록 전량으로 재구성 |
| `reflected_visit`, `relocation_daily` | 지역 field-ops · 방문 번호 | EV-FOP-01 재배치 작업 완료, FieldOps F-FOP-12의 완료 방문 목록 | F-STT-04 3단계. 완료일별 건수·이동 대수 비교, 차이 날짜는 목록 전량으로 재구성 |
| `recon_scope.closing_date` | 지역 rental, 지역 field-ops | F-RNT-32와 F-FOP-12 응답의 '대조 마감' 표시와 마감 날짜 | F-STT-04 E3 |

EV-RNT-03에서 쓰는 항목은 대여 번호, 지자체 번호, 이용자 번호(받자마자 익명 키로 바꾸고 버림), 대여 시작 시각, '요금 없이 종료' 표시, '정정' 표시입니다. 반납 대여소와 종료 사유는 읽지 않습니다. 이관 대여 저장(EV-RNT-12)은 받지 않습니다(공통 설계 10.2).

## 5. 공통 테이블

[공통 테이블 정의](../공통_API·DB규격.md#10-공통-테이블)를 참조합니다.

| 테이블 | 사용 여부 | 적용 업무 또는 대체 제약 |
|---|---|---|
| `outbox_event` | 사용하지 않음 | statistics는 이벤트를 보내지 않습니다(0.6). 운영 종료 지자체의 무응답 경보도 mileage가 요청합니다(D-STT-10) |
| `processed_event` | 사용하지 않음 | 받는 이벤트 모두 업무 번호나 번호 비교로 중복과 순서를 가림(아래 표) |
| `idempotency_key` | 사용하지 않음 | 값을 바꾸는 API가 없습니다. F-STT-01·02는 조회이고 F-STT-04는 내부 스케줄입니다 |

**받는 이벤트의 중복과 순서**

| 이벤트 | 중복을 가리는 것 | 순서 역전을 가리는 것 |
|---|---|---|
| EV-RNT-03 대여 종료 | `pk_reflected_rental`(대여 번호). 일일 대조가 먼저 넣은 번호도 같은 제약에 걸림 | 순서와 무관. 한 대여의 최초 종료는 한 번이고 '정정' 표시가 붙은 것은 버림. 사후 정정은 일일 대조의 두 정정 목록으로 반영 |
| EV-FOP-01 재배치 작업 완료 | `pk_reflected_visit`(지자체 번호, 방문 번호) | 순서와 무관. 방문 완료는 한 번 |
| EV-FOP-04 재배치 운영 기준 변경 | `pk_relocation_standard`(지자체 번호, 기준 버전) | 이력으로 쌓으므로 역전이 없음. 어느 버전을 쓸지는 조회할 때 적용 시작일과 버전으로 고름 |
| EV-TNT-01 지자체 생성 | `pk_tenant_snapshot`, `uq_thist_first` | 먼저 온 상태·이름을 덮지 않음(`ON CONFLICT DO NOTHING`) |
| EV-TNT-02 지자체 상태 변경 | `latest_change_no` 조건, `pk_tenant_status_history` | 예정은 `latest_change_no`, 현재 상태는 `applied_no`가 각각 더 클 때만. 활성 기간은 `history_confirmed_no`가 직전 적용 번호와 같을 때만 |
| EV-TNT-03 지자체 정보 변경 | `info_change_no` 조건 | `info_change_no`가 더 클 때만 |

일일 대조가 재구성 중인 지자체·날짜의 EV-RNT-03과 EV-FOP-01은 반영하지 않고 공통 재시도로 다시 받습니다(3.10, D-STT-16).

## 6. 보존과 삭제

| 테이블 | 보존 시작점·기간 | 만료·탈퇴·철거 처리 | 근거 |
|---|---|---|---|
| `daily_user` | 대여 시작 날짜부터 24개월 | 일일 대조(F-STT-04) 끝에 `use_date`가 24개월을 넘은 행을 지우고 같은 트랜잭션에서 그 날짜의 `usage_daily.unique_users`를 NULL로 바꿈. 탈퇴한 회원의 키를 따로 지우지 않음(이용자 번호가 없어 찾을 수 없고, 솔트 없이는 되돌릴 수 없음) | R-STT-02, 0.5 |
| `usage_daily`, `relocation_daily` | 계속 둠 | 대여 건수와 재배치 실적은 2년 이전도 조회함. 중앙 스키마라 지자체 철거와 무관하고 운영 종료 뒤에도 지난 기간 집계를 유지 | R-STT-03, D-STT-10 |
| `reflected_rental`, `reflected_visit` | 대여 시작 날짜·작업 완료 날짜부터 90일(안) | 일일 대조 끝에 지움. 그보다 오래된 날짜의 이벤트는 더하지 않고 `recon_pending`에 넣어 목록으로 다시 구성 | D-STT-17 |
| `relocation_standard` | 계속 둠 | 과거 기간을 다시 조회할 때 그날의 기준이 필요함 | D-STT-03 |
| `tenant_snapshot`, `tenant_status_history`, `tenant_active_period` | 계속 둠 | 지자체 사본은 지우지 않음. 운영 종료 뒤에도 이름·상태·활성 기간으로 지난 기간을 조회 | R-STT-05, D-STT-14 |
| `recon_run` | 대조 날짜부터 1년(안) | 일일 대조 끝에 지움. 재구성 중인 행은 지우지 않음 | D-STT-17 |
| `recon_pending` | 그 대상의 대조가 끝날 때까지 | 대조 완료 트랜잭션에서 지움. 대상에서 뺀 지자체·원천의 남은 행은 뺄 때 함께 지움 | D-STT-09 |
| `recon_scope` | 계속 둠 | 철거 전 확인의 증빙이라 철거 뒤에도 둠 | D-STT-10 |

삭제는 모두 이미 있는 일일 대조 스케줄에 얹습니다. `DELETE … WHERE 날짜 < 기준`이라 두 pod가 같이 돌아도 결과가 같습니다.

## 7. 미정

| 질문 | 영향받는 테이블·계약 | 협의 대상 | 확정 시점 |
|---|---|---|---|
| EV-TNT-01 지자체 생성에 등록의 적용 번호·등록 시각·이름·정보 변경 번호가 담기는지. 담기지 않으면 등록 이력을 Tenant F-TNT-18로 받음 | `tenant_snapshot`, `tenant_status_history` | 한일(tenant) | tenant API 명세서 작성 때 |
| 익명 키의 해시 방식(HMAC-SHA-256(안))과 솔트의 보관 위치·교체 금지. 솔트를 바꾸면 그 전후로 같은 사람을 2명으로 셈 | `daily_user.anon_key` | 규성, 인프라팀 | 구현 전 |
| 1년·전국 실이용자 수를 조회할 때 `daily_user`를 세는 비용. 측정해서 p95 2초(안)를 넘으면 월 단위 파티션이나 닫힌 달의 결과 보관을 검토(튜닝 과제) | `daily_user`, F-STT-01 | 규성 | 부하 측정 뒤 |
| 재구성 중 표시의 만료 10분(안), 업무 번호 보관 90일(안), 대조 이력 보관 1년(안), 무응답 제외 7일(안), 대조 기간 14일(안) | `recon_run`, `reflected_rental`, `reflected_visit`, `recon_scope` | 규성 | 구현 전 |
| 예상 건수의 실제 숫자 | 2장, 색인 | 기획·운영 | 이용 규모 가정이 정해질 때 |
