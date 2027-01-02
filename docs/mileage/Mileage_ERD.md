# 마일리지(mileage) 서비스 ERD

- 서비스와 담당 · mileage(마일리지) / 규성
- 기준 · [마일리지 기능명세서](./Mileage_기능명세서.md) `fd5501d`에 D-MIL-43~45를 더한 것 · F-MIL-01~13, D-MIL-01~45
- 배포와 소유 범위 · 중앙 / 스키마 `central_mileage` / DB 계정 `central_mileage_app`
- 실행용 정의 · [Mileage_ERD.sql](./Mileage_ERD.sql). 이 문서의 3장과 같은 정의에서 함께 만든 파일입니다

[공통 API·DB 규격](../공통_API·DB규격.md) 5·7·10장을 따릅니다. "(안)"은 작성자 제안값입니다. 업무 규칙과 흐름은 기능명세서의 번호로 가리키고 여기에 다시 쓰지 않습니다.

## 1. 전체 그림

테이블 24개를 여섯 묶음으로 봅니다.

| 묶음 | 테이블 | 다루는 기능 |
|---|---|---|
| 지급 기준과 예산 | `payout_rule`, `annual_budget`, `budget_change`, `month_plan`, `month_plan_tenant`, `tenant_month_budget`, `tenant_month_usage` | 지급 기준(F-MIL-01), 총예산과 조정(F-MIL-02), 자동 배정(F-MIL-10) |
| 정책과 지자체 상태 | `tenant_policy`, `station_target`, `tenant_snapshot`, `tenant_status_history` | 대상 판정(F-MIL-05), 지도·화면 조회(F-MIL-04) |
| 적립 | `rental_earn`, `earn_recheck`, `earn_reconcile_tenant`, `earn_reconcile_day` | 적립과 적립 대기(F-MIL-06), 적립 대조와 이력 복구(F-MIL-12) |
| 계정과 원장 | `mileage_account`, `mileage_ledger` | 잔액과 내역(F-MIL-03), 모든 변동, 탈퇴 소멸(F-MIL-09) |
| 결제 보류 | `payment_mileage`, `payment_hold`, `refund_reconcile` | 보류·확정·복구(F-MIL-07), 자동 대사(F-MIL-08), 환불 대조(F-MIL-11) |
| 이관 | `migration`, `migration_request`, `migration_adjustment`, `migration_tenant_total` | 이관 저장·정정·저장 결과 조회(F-MIL-13) |

```mermaid
erDiagram
    payout_rule ||--o{ month_plan : "계산에 쓴 기준"
    month_plan ||--o{ month_plan_tenant : "계획 없는 배정액이 생기지"
    payout_rule ||--o{ station_target : "판정에 쓴 기준"
    tenant_snapshot ||--o{ tenant_status_history : "사본 없는 이력이 생기지 "
    rental_earn ||--o{ earn_recheck : "처리한 대여 종료에만 대조"
    earn_reconcile_tenant ||--o{ earn_reconcile_day : "대조 대상 기록이 있는 지"
    payment_mileage ||--o{ payment_hold : "결제 기록 없는 보류가 생"
    migration ||--o{ migration_request : "없는 이관 내역에 연결되지"
    migration ||--o{ migration_adjustment : "없는 이관 내역은 정정하지"
    migration_adjustment ||--o{ migration_adjustment : "연결한 처음 요청이 있음"
    payout_rule {
        varchar rule_id PK
    }
    annual_budget {
        integer fiscal_year PK
    }
    budget_change {
        bigint change_seq PK
    }
    month_plan {
        date target_month PK
        varchar rule_id FK
    }
    month_plan_tenant {
        date target_month PK, FK
        varchar tenant_id PK
    }
    tenant_month_budget {
        date target_month PK
        varchar tenant_id PK
        varchar status
    }
    tenant_month_usage {
        date target_month PK
        varchar tenant_id PK
    }
    tenant_policy {
        varchar tenant_id PK
    }
    station_target {
        bigint target_seq PK
        varchar rule_id FK
    }
    tenant_snapshot {
        varchar tenant_id PK
    }
    tenant_status_history {
        varchar tenant_id PK, FK
        bigint applied_no PK
        varchar status
    }
    rental_earn {
        varchar rental_id PK
        varchar status
    }
    earn_recheck {
        varchar tenant_id PK
        varchar rental_id PK, FK
        varchar earn_side PK
        bigint applied_no PK
        varchar result
    }
    earn_reconcile_tenant {
        varchar tenant_id PK
        varchar status
    }
    earn_reconcile_day {
        varchar tenant_id PK, FK
        date target_date PK
        varchar status
    }
    mileage_account {
        varchar user_id PK
    }
    mileage_ledger {
        varchar entry_id PK
    }
    payment_mileage {
        varchar payment_id PK
    }
    payment_hold {
        varchar payment_id PK, FK
        bigint request_seq PK
        varchar status
    }
    refund_reconcile {
        varchar tenant_id PK
        date target_date PK
        varchar status
    }
    migration {
        varchar migration_id PK
        varchar status
    }
    migration_request {
        varchar request_id PK
        varchar outcome
        varchar migration_id FK
    }
    migration_adjustment {
        varchar request_id PK
        varchar migration_id FK
        varchar outcome
        varchar linked_request_id FK
    }
    migration_tenant_total {
        varchar tenant_id PK
    }
```

그림에는 PK, FK, 상태 컬럼만 넣었습니다. `mileage_account`는 회원 번호로 원장·보류·이관과 이어지지만 FK를 걸지 않습니다. 잠금 대상일 뿐이고, 계정 행이 생기기 전에 대여 종료나 결제 종료가 먼저 올 수 있기 때문입니다. `mileage_ledger`는 여러 종류의 원인(대여, 결제, 환불, 이관)을 가리켜 FK가 없고 구분별 유일 제약으로 묶습니다. `rental_earn`의 판정 근거(`station_target`)는 30일(안) 뒤에 지워지므로 FK를 걸지 않습니다. 회원 번호, 지자체 번호, 대여 번호, 대여소 번호, 결제 번호, 환불 사유 번호, 정책 번호, 반영 요청 번호와 정정 요청 번호는 다른 서비스의 값이라 FK 없이 ID만 저장합니다(4장). `outbox_event`는 공통 테이블이라 그림에서 뺐습니다(5장).

## 2. 테이블 목록

| 테이블 | 뜻 | 기능명세서 0.2 데이터 | 스키마 | 예상 건수와 근거 |
|---|---|---|---|---|
| `payout_rule` | 마일리지 지급 기준의 한 판. 바꿀 때마다 새 행 | 마일리지 지급 기준 | `central_mileage` | 기준을 바꾼 횟수 |
| `annual_budget` | 회계연도 하나의 총예산과 적립분 소멸 누계 | 마일리지 총예산 | `central_mileage` | 회계연도 수 |
| `budget_change` | 총예산과 지자체 월 예산을 넣거나 바꾼 기록 | 마일리지 총예산, 지자체 월 예산 | `central_mileage` | 총예산 변경 수 + 월마다 지자체 수 + 조정 수 |
| `month_plan` | 그달 전국 한도를 한 번 계산한 기록 | 월 배정 계획 | `central_mileage` | 달 수 |
| `month_plan_tenant` | 월 배정 계획의 지자체별 배정액과 저장 여부 | 월 배정 계획 | `central_mileage` | 달 수 × 배정 대상 지자체 수 |
| `tenant_month_budget` | 지자체의 그달 배정 예산과 지급·잠재 지급 누계 | 지자체 월 예산 | `central_mileage` | 달 수 × 예산이 있는 지자체 수 |
| `tenant_month_usage` | 지자체의 그달 마일리지 사용 총액 | 지자체 월 예산(사용 총액) | `central_mileage` | 달 수 × 결제가 있던 지자체 수 |
| `tenant_policy` | 지자체별로 마지막에 받은 마일리지 정책 | 대여소 마일리지 대상 | `central_mileage` | 지자체 수 |
| `station_target` | 대여소 하나의 마일리지 대상 판정 한 번. 이력으로 쌓임 | 대여소 마일리지 대상 | `central_mileage` | 대여소 수 × 하루 144회(10분(안)) × 보관 30일(안) |
| `tenant_snapshot` | 지자체 상태의 사본 | 지자체 상태 사본 | `central_mileage` | 지자체 수. 최대 999 |
| `tenant_status_history` | 지자체의 실제 상태 전이 한 번 | 지자체 적용 이력 | `central_mileage` | 지자체 수 × 상태를 바꾼 횟수 |
| `rental_earn` | 대여 하나의 대여 종료를 받아 판정한 기록. 적립 대기 포함 | 처리한 대여 종료, 적립 대기 | `central_mileage` | 종료된 대여 수 |
| `earn_recheck` | 적용 이력 복구 뒤 다시 판정해 차이가 난 한쪽의 결과 | 이력 복구 대조 결과 | `central_mileage` | 이력 복구로 판정이 달라진 대여 수 × 2 이하 |
| `earn_reconcile_tenant` | 지자체별 적립 대조의 진행과 마감 기록 | 적립 대조 이력 | `central_mileage` | 지자체 수 |
| `earn_reconcile_day` | 지자체·날짜 하나의 적립 대조 결과 | 적립 대조 이력 | `central_mileage` | 지자체 수 × 날 수 |
| `mileage_account` | 이용자 한 명의 전국 통합 마일리지 잔액. 회원 단위 처리의 잠금 대상 | 이용자 마일리지 계정 | `central_mileage` | 마일리지 변동이 한 번이라도 있던 회원 수 |
| `mileage_ledger` | 마일리지 변동 한 건 | 마일리지 내역 | `central_mileage` | 적립 건수 + 결제 건수 + 환불 건수 + 이관 건수 |
| `payment_mileage` | 결제 하나의 마일리지 진행과 종결 표시 | 결제 보류 | `central_mileage` | 마일리지를 쓰려 한 결제 수 |
| `payment_hold` | 결제의 요청 차수 하나에 대한 보류와 그 결과 | 결제 보류 | `central_mileage` | 마일리지를 쓰려 한 승인 요청 수 |
| `refund_reconcile` | 지자체·날짜 하나의 환불 복구 대조 결과 | 환불 대조 기록 | `central_mileage` | 지자체 수 × 날 수 |
| `migration` | 기존 서비스의 지갑 하나를 옮겨 온 기록. 최초 결과를 그대로 보관 | 마일리지 이관 기록 | `central_mileage` | 이관 회원 수 × 회원당 지갑·단위 수 |
| `migration_request` | 이관 저장 요청 번호 하나와 그 결과 | 마일리지 이관 기록 | `central_mileage` | 이관 저장 요청 번호 수(다시 만든 번호와 거절 포함) |
| `migration_adjustment` | 이관 금액 정정 요청 번호 하나와 그 결과 | 마일리지 이관 기록 | `central_mileage` | 정정 요청 번호 수 |
| `migration_tenant_total` | 지자체별 이관 금액과 이관 소멸의 누계 | 지자체별 이관 집계 | `central_mileage` | 이관이 있던 지자체 수 |

실제 숫자는 이용 규모 가정이 정해지면 채웁니다(7장). 기능명세서 0.2가 계산값이라고 적은 것(회계연도 남은 예산, 미배정 남은 예산, 소진율, 사용 가능 잔액, 남은 하루·한 달 한도)은 저장하지 않습니다.

## 3. 테이블 정의

'쓰는 기능'의 번호는 아래 기능을 가리킵니다.

| 번호 | 기능 |
|---|---|
| F-MIL-01 | 마일리지 지급 기준 관리 |
| F-MIL-02 | 마일리지 총예산·지자체 월 예산 관리 |
| F-MIL-03 | 내 마일리지 조회 |
| F-MIL-04 | 정책 효과 · 화면용 마일리지 조회 |
| F-MIL-05 | 마일리지 대상 대여소 판정 |
| F-MIL-06 | 반납 완료 마일리지 적립 |
| F-MIL-07 | 결제 마일리지 보류 · 확정 · 복구 |
| F-MIL-08 | 미종결 결제 보류 자동 대사 |
| F-MIL-09 | 회원 탈퇴 마일리지 소멸 |
| F-MIL-10 | 지자체 월 예산 자동 배정 |
| F-MIL-11 | 환불 복구 대조 |
| F-MIL-12 | 적립 대조 |
| F-MIL-13 | 기존 서비스 마일리지 이관 저장 · 금액 정정 |

mileage가 발급하는 번호(기준 번호, 내역 번호, 이관 내역 번호, 정정 번호)는 UUIDv7 36자입니다(규격 1장). 대여 번호와 대여소 번호는 지자체 번호를 앞에 붙인 40자입니다. 환불 사유 번호는 payment가 80자로 저장하는 값을 그대로 받습니다([Payment ERD](../payment/Payment_ERD.md)). 대상 연월은 그달 1일의 `date`로 저장하고 API에서는 `YYYY-MM`으로 주고받습니다. 달과 날짜는 한국 시간으로 나눕니다.

**pod 2개에서 중복을 막는 장치.** 세 가지를 씁니다. 표의 '보장할 동작' 칸에 어느 것인지 적었습니다.

1. 유일 제약. 같은 대여의 같은 쪽, 같은 결제, 같은 환불, 같은 기존 지갑, 같은 달·지자체가 두 번 들어가지 않게 합니다. 원장(`mileage_ledger`)의 구분별 유일 제약이 마지막 방어선입니다.
2. 조건을 건 갱신. `UPDATE … WHERE … AND status = 이전 상태`, `… AND paid_total + :지급액 <= allocated`, `… AND last_policy_seq < :받은 순번`처럼 읽은 값을 조건에 넣고, 바뀐 행이 1일 때만 다음 일(원장 기록, 이벤트 기록)을 합니다. 이벤트와 스케줄, 두 pod의 같은 스케줄이 같은 건을 함께 끝내려 해도 한쪽만 성공합니다. 스케줄은 ShedLock으로 한 pod만 실행하지만 이 조건은 그대로 둡니다(공통 규격 10장 `shedlock`).
3. 행 잠금. 한 회원의 잔액·한도·탈퇴는 `mileage_account` 행을, 한 대여의 최초 종료·정정·대조는 `rental_earn` 행을, 회계연도의 총예산·조정·배정 계획은 `annual_budget` 행을 `SELECT … FOR UPDATE`로 잡고 확인합니다. 잡는 순서는 대여 행, 회원 계정 행, 이관 내역 행, 지자체 월 예산 행입니다. 탈퇴 확정도 회원 계정 행을 먼저 잡으므로 이관 정정과 서로 기다리지 않습니다. 바깥을 부르는 동안에는 잠금을 잡지 않습니다.

스케줄(F-MIL-08·10·11·12)은 모두 '할 일이 남은 행'을 색인으로 찾아 위 2번으로 끝내므로 두 pod가 함께 돌아도 결과가 같습니다. 새 주기 스케줄, 새 동기 호출, Redis는 없습니다(부록 B.3).

### 3.1 payout_rule

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `rule_id` | varchar(40) | N | 없음 | 기준 번호. mileage가 발급 | F-MIL-01·05·06·10 |
| `rule_seq` | bigint | N | 자동 증가 | 저장 순서. 가장 큰 값의 행이 지금 유효한 기준 | F-MIL-01·05·06·10 |
| `min_payout` | integer | N | 없음 | 최소 지급 기준(P). 이보다 작은 AI 지급액은 0P, 이보다 적은 남은 예산은 소진 중단 | F-MIL-01·02·05·06·10 |
| `max_payout` | integer | N | 없음 | 건당 최대 지급 상한(P). 넘는 AI 지급액은 이 값으로 자름 | F-MIL-01·05·06 |
| `ride_limit` | integer | N | 없음 | 1인 1회 적립 한도(P). 대여 건과 반납 건의 합 | F-MIL-01·06 |
| `daily_limit` | integer | N | 없음 | 1인 하루 적립 한도(P) | F-MIL-01·03·06 |
| `monthly_limit` | integer | N | 없음 | 1인 한 달 적립 한도(P) | F-MIL-01·03·06 |
| `change_reason` | varchar(300) | Y | 없음 | 변경 사유 | F-MIL-01 |
| `changed_by` | varchar(40) | N | 없음 | 저장한 중앙 MASTER의 계정 번호. 배포 때 넣는 첫 행은 `SYSTEM` | F-MIL-01 |
| `effective_at` | timestamptz | N | 없음 | 적용 시각. 저장한 시각 | F-MIL-01 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_payout_rule` | `rule_id` | 기준 한 판에 한 행 | D-MIL-02 |
| UNIQUE | `uq_rule_seq` | `(rule_seq)` | 저장 순서가 겹치지 않음. 두 pod가 동시에 저장해도 순서가 하나로 정해짐 | D-MIL-02 |
| CHECK | `ck_rule_range` | `min_payout >= 1 AND max_payout >= min_payout AND max_payout <= ride_limit AND ride_limit <= daily_limit AND daily_limit <= monthly_limit` | 안전 범위와 한도의 대소 관계(F-MIL-01 E1) | D-MIL-02·14 |

기존 행은 고치지 않고 새 행을 넣습니다. 판정과 적립은 `rule_seq`가 가장 큰 행을 읽고, 어느 기준으로 판정했는지를 `station_target.rule_id`에 남깁니다. 배포할 때 첫 행(10P, 300P, 300P, 600P, 6,000P(안))을 넣습니다(7장).

### 3.2 annual_budget

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `fiscal_year` | integer | N | 없음 | 회계연도(1~12월, KST) | F-MIL-02·07·09·10 |
| `total_budget` | bigint | Y | 없음 | 총예산(P). 등록 전에 소멸 누계만 먼저 생긴 행은 NULL | F-MIL-02·10 |
| `expired_earned_total` | bigint | N | 0 | 적립분 소멸 총액(P). 탈퇴로 소멸한 적립 잔액의 누계. 남은 예산에 더함 | F-MIL-02·07·09·10 |
| `registered_at` | timestamptz | Y | 없음 | 총예산을 처음 등록한 시각 | F-MIL-02 |
| `changed_at` | timestamptz | Y | 없음 | 총예산을 마지막으로 바꾼 시각 | F-MIL-02 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_annual_budget` | `fiscal_year` | 회계연도당 한 행 | D-MIL-15 |
| CHECK | `ck_annual_amount` | `fiscal_year BETWEEN 2000 AND 2999 AND (total_budget IS NULL OR total_budget >= 0) AND expired_earned_total >= 0` | 금액이 음수가 되지 않음 | D-MIL-15 |
| CHECK | `ck_annual_registered` | `(total_budget IS NULL) = (registered_at IS NULL) AND (changed_at IS NULL OR registered_at IS NOT NULL)` | 총예산과 등록 시각은 함께 있음 | D-MIL-15 |

**남은 예산을 지키는 방법.** 회계연도 남은 예산은 저장하지 않고 `total_budget − 그 연도 tenant_month_budget.paid_total의 합 + expired_earned_total`로 계산합니다. 총예산 변경, 지자체 예산 조정, 월 배정 계획 저장은 이 행을 `SELECT … FOR UPDATE`로 잡은 뒤 남은 예산과 미배정 남은 예산을 읽고 같은 트랜잭션에서 저장합니다(부록 B.1). 행이 없으면 `INSERT … ON CONFLICT DO NOTHING`으로 만든 뒤 잡습니다. 적립은 이 행을 잡지 않고 지자체 월 예산 행의 조건을 건 갱신만 씁니다. 배정액의 합이 남은 예산 안에 있으므로 적립이 총예산을 넘지 않습니다(NF-MIL-03).

탈퇴 소멸은 `expired_earned_total = expired_earned_total + :소멸한 적립분`으로 더합니다. 이관분은 여기에 더하지 않습니다(D-MIL-28).

### 3.3 budget_change

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `change_seq` | bigint | N | 자동 증가 | 기록 순번 | F-MIL-02·10 |
| `scope` | varchar(8) | N | 없음 | 무엇을 바꿨는지 | F-MIL-02·10 |
| `fiscal_year` | integer | N | 없음 | 회계연도 | F-MIL-02·10 |
| `target_month` | date | Y | 없음 | 대상 연월(그달 1일). 총예산이면 NULL | F-MIL-02·10 |
| `tenant_id` | varchar(3) | Y | 없음 | 지자체 번호. 총예산이면 NULL | F-MIL-02·10 |
| `change_type` | varchar(10) | N | 없음 | 바꾼 방식 | F-MIL-02·10 |
| `before_amount` | bigint | Y | 없음 | 바꾸기 전 금액(P). 처음 넣은 것이면 NULL | F-MIL-02 |
| `after_amount` | bigint | N | 없음 | 바꾼 뒤 금액(P) | F-MIL-02·10 |
| `change_reason` | varchar(300) | Y | 없음 | 변경 사유 | F-MIL-02 |
| `changed_by` | varchar(40) | Y | 없음 | 바꾼 중앙 MASTER의 계정 번호. 자동 배정은 NULL | F-MIL-02·10 |
| `changed_at` | timestamptz | N | 없음 | 바꾼 시각 | F-MIL-02·10 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_budget_change` | `change_seq` | 기록 한 건 | NF-MIL-05 |
| UNIQUE | `uq_bchg_auto` | `(target_month, tenant_id) WHERE change_type = 'AUTO'` | 같은 달·지자체의 자동 배정 기록은 한 건 | D-MIL-20 |
| CHECK | `ck_bchg_scope` | `(scope = 'ANNUAL' AND target_month IS NULL AND tenant_id IS NULL AND change_type IN ('REGISTER','CHANGE') AND changed_by IS NOT NULL) OR (scope = 'MONTH' AND target_month IS NOT NULL AND EXTRACT(DAY FROM target_month) = 1 AND tenant_id IS NOT NULL AND tenant_id ~ '^[0-9]{3}$' AND change_type IN ('AUTO','ADJUST') AND (change_type = 'AUTO') = (changed_by IS NULL))` | 총예산 기록에는 달과 지자체가 없고, 월 예산 기록에는 둘 다 있음. 사람이 바꾼 것에는 계정 번호가 있음 | NF-MIL-05 |
| CHECK | `ck_bchg_amount` | `after_amount >= 0 AND (before_amount IS NULL OR before_amount >= 0) AND (change_type <> 'CHANGE' OR before_amount IS NOT NULL) AND (change_type NOT IN ('REGISTER','AUTO') OR before_amount IS NULL)` | 금액 범위. 변경에는 이전 금액이 있고 처음 넣은 것에는 없음 | NF-MIL-05 |
| INDEX | `ix_bchg_year` | `(fiscal_year, changed_at)` | 회계연도의 변경 이력 조회 | F-MIL-02 |
| INDEX | `ix_bchg_tenant` | `(tenant_id, target_month) WHERE tenant_id IS NOT NULL` | 지자체·달의 배정과 조정 이력 조회 | F-MIL-02 |

예산을 바꾸는 트랜잭션에서 함께 넣습니다. 지급 기준의 변경 기록은 `payout_rule` 자체가 이력입니다(NF-MIL-05).

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `scope` | ANNUAL | 회계연도 총예산 | F-MIL-02 A4 |
| `scope` | MONTH | 지자체 월 예산 | F-MIL-02, F-MIL-10 |
| `change_type` | REGISTER | 총예산 최초 등록 | F-MIL-02 A4 |
| `change_type` | CHANGE | 총예산 변경 | F-MIL-02 A4 |
| `change_type` | AUTO | 자동 배정 | F-MIL-10 7단계 |
| `change_type` | ADJUST | 중앙 MASTER의 조정 | F-MIL-02 4단계 |

### 3.4 month_plan

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `target_month` | date | N | 없음 | 대상 연월(그달 1일, KST) | F-MIL-02·05·06·10 |
| `fiscal_year` | integer | N | 없음 | 회계연도 | F-MIL-10 |
| `plan_status` | varchar(10) | N | 없음 | 계획 상태 | F-MIL-02·05·06·10 |
| `remaining_budget` | bigint | Y | 없음 | 계산할 때의 회계연도 남은 예산(P) | F-MIL-10 |
| `remaining_months` | integer | Y | 없음 | 회계연도에 남은 달 수(이번 달 포함) | F-MIL-10 |
| `national_limit` | bigint | Y | 없음 | 그달 전국 한도(P) | F-MIL-10 |
| `rule_id` | varchar(40) | Y | 없음 | 계산에 쓴 지급 기준 | F-MIL-10 |
| `no_budget_at` | timestamptz | Y | 없음 | '총예산 없음'으로 기록한 시각. 배정 실패 알림과 운영 경보를 한 번만 보내는 기준 | F-MIL-10 |
| `planned_at` | timestamptz | Y | 없음 | 계획을 저장한 시각 | F-MIL-10 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_month_plan` | `target_month` | 달마다 계획 하나. 두 pod가 동시에 계산해도 한쪽만 들어감 | D-MIL-20 |
| FK | `fk_month_plan_payout_rule` | `rule_id → payout_rule(rule_id)` | 계산에 쓴 기준 | D-MIL-02 |
| CHECK | `ck_plan_month` | `EXTRACT(DAY FROM target_month) = 1 AND fiscal_year = EXTRACT(YEAR FROM target_month)` | 대상 연월은 그달 1일이고 회계연도와 맞음 | R-MIL-03 |
| CHECK | `ck_plan_status` | `(plan_status = 'NO_BUDGET' AND no_budget_at IS NOT NULL AND remaining_budget IS NULL AND remaining_months IS NULL AND national_limit IS NULL AND rule_id IS NULL AND planned_at IS NULL) OR (plan_status = 'PLANNED' AND remaining_budget IS NOT NULL AND remaining_budget >= 0 AND remaining_months IS NOT NULL AND remaining_months BETWEEN 1 AND 12 AND national_limit IS NOT NULL AND national_limit >= 0 AND national_limit <= remaining_budget AND rule_id IS NOT NULL AND planned_at IS NOT NULL)` | '총예산 없음'에는 계산값이 없고, 계획에는 모두 있음. 전국 한도는 남은 예산 안 | D-MIL-15·20 |

**한 번만 계산하는 방법.** `annual_budget` 행을 잡고 `INSERT … ON CONFLICT (target_month) DO NOTHING`을 합니다. 들어간 pod만 같은 트랜잭션에서 `month_plan_tenant`를 넣습니다. 매월 1일 스케줄과 1분 주기 확인이 겹쳐도 계획은 하나입니다. 스케줄은 ShedLock으로 한 pod만 실행하고, 이 조건은 잠금이 풀린 뒤 다시 돌 때를 위해 둡니다.

총예산이 없으면 `NO_BUDGET` 행을 넣고, 들어갔을 때만 EV-MIL-02(배정 실패)와 EV-COM-01을 아웃박스에 한 번씩 넣습니다. 총예산을 등록하면 `UPDATE … SET plan_status = 'PLANNED', … WHERE target_month = ? AND plan_status = 'NO_BUDGET'`이 성공한 쪽만 지자체별 계획을 넣습니다(F-MIL-02 A4). `no_budget_at`은 그대로 둡니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `plan_status` | PLANNED | 계획 저장됨 | F-MIL-10 6단계 |
| `plan_status` | NO_BUDGET | 총예산 없음. 그달 대여 종료는 기다리지 않고 0P | F-MIL-10 E1 |

### 3.5 month_plan_tenant

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `target_month` | date | N | 없음 | 대상 연월 | F-MIL-02·05·06·10 |
| `tenant_id` | varchar(3) | N | 없음 | 지자체 번호 | F-MIL-02·05·06·10 |
| `planned_amount` | bigint | N | 없음 | 배정액(P). 1P 미만은 버림 | F-MIL-02·05·06·10 |
| `station_count` | integer | N | 없음 | 계산에 쓴 대여소 수. 그 지자체의 최신 마일리지 정책에 든 대여소 수 | F-MIL-10 |
| `potential_basis` | bigint | N | 없음 | 계산에 쓴 지난달 잠재 지급액(P). 추정값이면 `is_estimated`가 참 | F-MIL-10 |
| `is_estimated` | boolean | N | 없음 | 지난달 기록이 없어 대여소당 평균으로 추정했는지 | F-MIL-10 |
| `is_saved` | boolean | N | false | 지자체 월 예산으로 저장했는지 | F-MIL-02·05·06·10 |
| `saved_at` | timestamptz | Y | 없음 | 저장한 시각 | F-MIL-10 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_month_plan_tenant` | `target_month, tenant_id` | 달·지자체에 배정액 하나 | D-MIL-20 |
| FK | `fk_month_plan_tenant_month_plan` | `target_month → month_plan(target_month)` | 계획 없는 배정액이 생기지 않음 | D-MIL-20 |
| CHECK | `ck_plant_tenant` | `tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |
| CHECK | `ck_plant_amount` | `planned_amount >= 0 AND station_count >= 0 AND potential_basis >= 0 AND is_saved = (saved_at IS NOT NULL)` | 금액과 수량의 범위. 저장 표시와 저장 시각은 함께 | D-MIL-16·20 |
| INDEX | `ix_plant_unsaved` | `(target_month) WHERE NOT is_saved` | 계획에 있는데 저장되지 않은 지자체 찾기(1분마다). 미배정 남은 예산 계산 | D-MIL-20 |

지자체 하나가 트랜잭션 하나입니다. `UPDATE … SET is_saved = true, saved_at = now() WHERE target_month = ? AND tenant_id = ? AND NOT is_saved`가 1행일 때만 `tenant_month_budget`과 `budget_change`를 넣습니다. `pk_tenant_month_budget`이 한 번 더 막습니다(F-MIL-10 E2). 저장한 뒤 그 지자체의 적립 대기를 받은 순서대로 처리합니다(8단계).

### 3.6 tenant_month_budget

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `target_month` | date | N | 없음 | 대상 연월(그달 1일, KST) | F-MIL-02·05·06·10 |
| `tenant_id` | varchar(3) | N | 없음 | 지자체 번호 | F-MIL-02·05·06·10 |
| `allocated` | bigint | N | 없음 | 배정 예산(P) | F-MIL-02·05·06·10 |
| `alloc_type` | varchar(10) | N | 없음 | 배정 방식 | F-MIL-02·10 |
| `paid_total` | bigint | N | 0 | 지급 총액(P). 적립을 처리한 시각의 달에 더함. 환불과 탈퇴로 되돌리지 않음 | F-MIL-02·06·10 |
| `potential_total` | bigint | N | 0 | 잠재 지급액(P). 대여 번호마다 한 번 더함 | F-MIL-02·06·10 |
| `status` | varchar(10) | N | 없음 | 예산 상태 | F-MIL-02·05·06·10 |
| `exhaust_seq` | integer | N | 0 | 소진 중단으로 들어간 횟수. 소진 알림의 원인 번호와 대상 일괄 변경의 중복 기준 | F-MIL-02·05·06·10 |
| `exhausted_at` | timestamptz | Y | 없음 | 마지막으로 소진 중단이 된 시각 | F-MIL-02·06·10 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_tenant_month_budget` | `target_month, tenant_id` | 달·지자체에 예산 하나. 자동 배정과 조정이 겹쳐도 한 행 | D-MIL-01·20 |
| CHECK | `ck_tbud_tenant` | `tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |
| CHECK | `ck_tbud_month` | `EXTRACT(DAY FROM target_month) = 1` | 대상 연월은 그달 1일로 저장 | R-MIL-03 |
| CHECK | `ck_tbud_amount` | `allocated >= 0 AND paid_total >= 0 AND paid_total <= allocated AND potential_total >= 0 AND exhaust_seq >= 0` | 지급 총액이 배정 예산을 넘지 않음. DB가 마지막으로 막는 곳 | D-MIL-03, NF-MIL-03 |
| CHECK | `ck_tbud_status` | `alloc_type IN ('AUTO','ADJUSTED') AND status IN ('NORMAL','EXHAUSTED') AND (status <> 'EXHAUSTED' OR (exhaust_seq > 0 AND exhausted_at IS NOT NULL))` | 허용된 값만 저장. 소진 중단에는 횟수와 시각이 있음 | 0.3 |

**적립이 예산을 넘지 않게 하는 방법.** 대여 건과 반납 건을 따로 `UPDATE … SET paid_total = paid_total + :지급액 WHERE target_month = ? AND tenant_id = ? AND status = 'NORMAL' AND paid_total + :지급액 <= allocated`로 더합니다. 바뀐 행이 0이면 그 건만 0P입니다(D-MIL-03). 두 pod가 마지막 남은 예산을 동시에 쓰려 해도 한쪽만 성공합니다.

**소진 중단.** 적립이나 조정 뒤에 `UPDATE … SET status = 'EXHAUSTED', exhaust_seq = exhaust_seq + 1, exhausted_at = now() WHERE … AND status = 'NORMAL' AND allocated − paid_total < :최소 지급 기준`이 1행일 때만 EV-MIL-02(소진)를 아웃박스에 넣습니다. 원인 번호는 `{대상 연월}:{지자체 번호}:{exhaust_seq}`라 재개 뒤 다시 소진되면 새 번호가 됩니다(D-MIL-38). 대여소 대상을 '없음'으로 바꾸는 일은 이 트랜잭션을 끝낸 뒤 따로 합니다(D-MIL-21).

조정은 `annual_budget` 행을 잡은 뒤 `UPDATE … SET allocated = :새 금액, alloc_type = 'ADJUSTED' WHERE … AND allocated = :읽은 값 AND paid_total <= :새 금액`으로 합니다. 계획에 없는 지자체는 `INSERT … ON CONFLICT DO NOTHING`으로 넣습니다. 잠금 순서는 회원 계정 행, 지자체 월 예산 행 순입니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `alloc_type` | AUTO | 자동 | F-MIL-10 |
| `alloc_type` | ADJUSTED | 조정 | F-MIL-02 |
| `status` | NORMAL | 정상 | 0.3 |
| `status` | EXHAUSTED | 소진 중단 | 0.3 |

### 3.7 tenant_month_usage

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `target_month` | date | N | 없음 | 대상 연월. 사용은 payment의 결제 종료 시각, 환불은 환불 완료 시각의 달(KST) | F-MIL-02·04·07·11 |
| `tenant_id` | varchar(3) | N | 없음 | 결제 지자체 번호 | F-MIL-02·04·07·11 |
| `used_total` | bigint | N | 0 | 사용 총액(P). 사용 확정에서 더하고 환불 완료에서 뺌. 지난달 결제의 환불이 몰리면 음수가 될 수 있음 | F-MIL-02·04·07·11 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_tenant_month_usage` | `target_month, tenant_id` | 달·지자체에 한 행 | R-MIL-04 |
| CHECK | `ck_tuse_tenant` | `tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |
| CHECK | `ck_tuse_month` | `EXTRACT(DAY FROM target_month) = 1` | 대상 연월은 그달 1일로 저장 | R-MIL-03 |

기능명세서 0.2는 사용 총액을 지자체 월 예산의 항목으로 적었지만 테이블은 나눴습니다. 예산이 없는 달(달 중간에 활성이 된 지자체, 총예산 없음, 운영 중지 뒤의 환불)에도 사용과 환불이 생기고, 결제 반영이 적립의 예산 행과 부딪히지 않게 하려는 것입니다. `INSERT … ON CONFLICT (target_month, tenant_id) DO UPDATE SET used_total = tenant_month_usage.used_total + EXCLUDED.used_total`로 더합니다. 원장의 사용·환불 복구 행과 같은 트랜잭션입니다.

### 3.8 tenant_policy

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `tenant_id` | varchar(3) | N | 없음 | 지자체 번호 | F-MIL-05·10 |
| `last_policy_seq` | bigint | N | 없음 | 마지막으로 반영한 정책 순번. prediction이 지자체 단위로 올림 | F-MIL-05 |
| `policy_id` | varchar(40) | N | 없음 | 정책 번호. prediction의 값 | F-MIL-05 |
| `model_version` | varchar(40) | N | 없음 | 모델 버전 | F-MIL-05 |
| `forecast_at` | timestamptz | N | 없음 | 예측 기준 시각 | F-MIL-05 |
| `valid_from` | timestamptz | N | 없음 | 유효 구간의 시작(포함). 그 회차의 예측 기준 시각. AI 응답이 늦었으면 prediction이 결과를 저장한 시각(Prediction D-PRD-19) | F-MIL-05 |
| `valid_to` | timestamptz | N | 없음 | 유효 구간의 끝(제외) | F-MIL-05 |
| `station_count` | integer | N | 없음 | 그 정책에 든 대여소 수. 월 배정의 대여소 수 비율에 씀 | F-MIL-10 |
| `received_at` | timestamptz | N | 없음 | 받은 시각 | F-MIL-05 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_tenant_policy` | `tenant_id` | 지자체당 한 행 | D-MIL-25 |
| CHECK | `ck_tpol_tenant` | `tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |
| CHECK | `ck_tpol_range` | `last_policy_seq >= 0 AND station_count >= 0 AND valid_from < valid_to` | 순번과 수량의 범위, 유효 구간의 앞뒤 | D-MIL-25 |

EV-PRD-01의 중복과 순서 역전을 여기서 가립니다. `INSERT … ON CONFLICT (tenant_id) DO UPDATE … WHERE tenant_policy.last_policy_seq < EXCLUDED.last_policy_seq`가 1행일 때만 같은 트랜잭션에서 `station_target`에 대여소별 판정을 넣습니다. 같거나 작은 순번은 바뀐 행이 0이라 버립니다(F-MIL-05 1단계).

### 3.9 station_target

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `target_seq` | bigint | N | 자동 증가 | 판정 순번. 같은 대여소에서 큰 값이 나중 판정 | F-MIL-04·05·06 |
| `tenant_id` | varchar(3) | N | 없음 | 지자체 번호 | F-MIL-04·05·06 |
| `station_id` | varchar(40) | N | 없음 | 대여소 번호. station의 값 | F-MIL-04·05·06 |
| `policy_id` | varchar(40) | N | 없음 | 정책 번호 | F-MIL-05 |
| `policy_seq` | bigint | N | 없음 | 정책 순번 | F-MIL-05·06 |
| `model_version` | varchar(40) | N | 없음 | 모델 버전 | F-MIL-05 |
| `valid_from` | timestamptz | N | 없음 | 유효 구간의 시작(포함). 정책이면 그 회차의 예측 기준 시각. AI 응답이 늦었으면 prediction이 결과를 저장한 시각(Prediction D-PRD-19) | F-MIL-04·05·06 |
| `valid_to` | timestamptz | N | 없음 | 유효 구간의 끝(제외) | F-MIL-04·05·06 |
| `ai_rent_amount` | integer | N | 없음 | AI 산정 대여 지급액(P). 안전 범위를 적용한 값. '지급 안 함'·누락·최소 기준 미만은 0 | F-MIL-05·06 |
| `ai_return_amount` | integer | N | 없음 | AI 산정 반납 지급액(P). 안전 범위를 적용한 값 | F-MIL-05·06 |
| `rule_id` | varchar(40) | N | 없음 | 안전 범위에 쓴 지급 기준 | F-MIL-05 |
| `target_type` | varchar(8) | N | 없음 | 대상 구분 | F-MIL-04·05·06 |
| `expected_rent` | integer | N | 없음 | 대여 예상 지급량(P). 대상이 아니면 0 | F-MIL-04·05 |
| `expected_return` | integer | N | 없음 | 반납 예상 지급량(P). 대상이 아니면 0 | F-MIL-04·05 |
| `decide_cause` | varchar(20) | N | 없음 | 이 판정을 만든 계기 | F-MIL-05 |
| `cause_no` | bigint | N | 0 | 계기의 번호. 예산 계기는 `exhaust_seq`, 지자체 상태 계기는 적용 번호, 그 밖은 0 | F-MIL-05 |
| `decided_at` | timestamptz | N | 없음 | 판정 시각. 운영 중지·종료는 실제 적용 시각 | F-MIL-04·05·06 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_station_target` | `target_seq` | 판정 한 번에 한 행 | D-MIL-09 |
| FK | `fk_station_target_payout_rule` | `rule_id → payout_rule(rule_id)` | 판정에 쓴 기준 | D-MIL-02 |
| UNIQUE | `uq_target_decision` | `(tenant_id, station_id, policy_seq, decide_cause, cause_no)` | 같은 정책에 같은 계기의 판정은 한 번. 대상 일괄 변경을 두 pod가 함께 해도 한 건 | D-MIL-21, NF-MIL-02 |
| CHECK | `ck_target_tenant` | `tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |
| CHECK | `ck_target_amount` | `valid_from < valid_to AND policy_seq >= 0 AND cause_no >= 0 AND ai_rent_amount >= 0 AND ai_return_amount >= 0 AND expected_rent IN (0, ai_rent_amount) AND expected_return IN (0, ai_return_amount)` | 예상 지급량은 0이거나 AI 산정 지급액과 같음 | D-MIL-02 |
| CHECK | `ck_target_type` | `target_type IN ('NONE','RENT','RETURN','BOTH') AND (target_type IN ('RENT','BOTH')) = (expected_rent > 0) AND (target_type IN ('RETURN','BOTH')) = (expected_return > 0)` | 대상 구분과 예상 지급량이 맞음 | D-MIL-33 |
| CHECK | `ck_target_cause` | `decide_cause IN ('POLICY','BUDGET_STOP','BUDGET_RESUME','TENANT_STOP','TENANT_RESUME') AND (decide_cause NOT IN ('BUDGET_STOP','TENANT_STOP') OR target_type = 'NONE')` | 허용된 계기만 저장. 소진 중단과 운영 중지·종료의 판정은 '없음' | D-MIL-10·21 |
| INDEX | `ix_target_lookup` | `(tenant_id, station_id, valid_from DESC, target_seq DESC)` | 그 시각을 유효 구간에 담은 판정 찾기. 지도 조회와 적립 | D-MIL-25 |

**현재 값 테이블을 따로 두지 않습니다.** 정책의 유효 구간은 예측 기준 시각(10분 경계)부터 다음 10분 경계까지라 직전 정책과 이어지고, 이벤트는 구간이 시작된 직후에 옵니다. AI 응답이 늦었거나 실패한 회차에는 어느 정책에도 들지 않는 틈이 생깁니다. 새 정책이 오지 않으면 별도 스케줄 없이 '없음'이 돼야 합니다(D-MIL-25). 그래서 조회와 적립 모두 `valid_from <= :시각 AND :시각 < valid_to`인 행 중 `target_seq`가 가장 큰 것을 읽습니다. 없으면 대상이 아닙니다(D-MIL-17).

적립(F-MIL-06)은 대상 구분이 아니라 `ai_rent_amount`와 `ai_return_amount`를 읽습니다. 같은 정책 순번의 행은 계기가 달라도 두 금액이 같습니다. 예산과 운영 상태는 적립할 때 `tenant_month_budget`과 `tenant_status_history`로 따로 확인합니다.

배정이 아직 저장되지 않아 판정을 미룰 때(F-MIL-05 3단계)도 정책의 금액은 `POLICY` 행으로 넣고 대상 구분만 '없음'으로 둡니다. 배정이 저장되면 `BUDGET_RESUME` 행으로 다시 판정합니다. 적립 대기를 처리할 때 그 시각의 정책을 읽을 수 있어야 하기 때문입니다(F-MIL-06 E3).

일괄 변경은 지금 유효한 행을 읽어 `INSERT … SELECT … ON CONFLICT ON CONSTRAINT uq_target_decision DO NOTHING`으로 넣습니다. 예산 행 잠금 밖에서 하고, 넣기 직전에 예산 상태와 지자체 상태를 다시 읽습니다(F-MIL-05 6단계).

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `target_type` | NONE | 없음 | 0.2 |
| `target_type` | RENT | 대여 시 | 0.2 |
| `target_type` | RETURN | 반납 시 | 0.2 |
| `target_type` | BOTH | 대여와 반납 | D-MIL-33 |
| `decide_cause` | POLICY | 마일리지 정책(EV-PRD-01) 수신 | F-MIL-05 1~4단계 |
| `decide_cause` | BUDGET_STOP | 지자체 월 예산 소진 중단 | F-MIL-02 A2, F-MIL-06 E1 |
| `decide_cause` | BUDGET_RESUME | 증액 또는 자동 배정 뒤 재판정 | F-MIL-02 A3, F-MIL-10 8단계 |
| `decide_cause` | TENANT_STOP | 운영 중지·운영 종료 적용 확정 | F-MIL-05 5단계 |
| `decide_cause` | TENANT_RESUME | 운영 재개 적용 확정 | F-MIL-05 5단계 |

### 3.10 tenant_snapshot

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `tenant_id` | varchar(3) | N | 없음 | 지자체 번호 | F-MIL-02·05·10·12 |
| `current_status` | varchar(16) | Y | 없음 | 적용 확정된 현재 상태. 예정만 먼저 받은 지자체는 NULL이고 사본에 없는 지자체로 봄 | F-MIL-02·05·10·12 |
| `is_earn_allowed` | boolean | Y | 없음 | 현재 상태의 판정값. tenant의 '대여 시작 가능'을 받아 적립 대상 판정에 씀(안, 7장) | F-MIL-05·10 |
| `applied_no` | bigint | Y | 없음 | 현재 적용 번호 | F-MIL-05·12 |
| `applied_at` | timestamptz | Y | 없음 | 현재 상태의 실제 적용 시각 | F-MIL-05 |
| `latest_change_no` | bigint | Y | 없음 | 예정 등록·교체·취소를 포함한 최신 변경 번호 | F-MIL-05 |
| `reservation_no` | bigint | Y | 없음 | 남은 예정의 예약 번호 | F-MIL-05 |
| `scheduled_status` | varchar(16) | Y | 없음 | 예정 상태 | F-MIL-05 |
| `is_scheduled_earn_allowed` | boolean | Y | 없음 | 예정 상태의 판정값. 저장만 하고 판정에 쓰지 않음(D-MIL-10) | F-MIL-05 |
| `scheduled_at` | timestamptz | Y | 없음 | 예정의 적용 시각 | F-MIL-05 |
| `verified_applied_no` | bigint | Y | 없음 | 처음부터 끊기지 않고 확인한 마지막 적용 번호. 이력을 한 번도 맞추지 못했으면 NULL | F-MIL-05·06·12 |
| `is_history_gap` | boolean | N | false | 적용 이력에 빠진 구간이 있어 복구를 기다리는지 | F-MIL-05·06·12 |
| `checked_at` | timestamptz | Y | 없음 | 하루 한 번 대조로 tenant와 마지막에 맞춘 시각 | F-MIL-05·12 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_tenant_snapshot` | `tenant_id` | 지자체당 한 행 | D-MIL-19 |
| CHECK | `ck_tenant_tenant` | `tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |
| CHECK | `ck_tenant_status` | `(current_status IS NULL AND is_earn_allowed IS NULL AND applied_no IS NULL AND applied_at IS NULL AND verified_applied_no IS NULL) OR (current_status IS NOT NULL AND current_status IN ('REGISTERED','READY','ACTIVE','PAUSED','ENDED') AND is_earn_allowed IS NOT NULL AND applied_no IS NOT NULL AND applied_at IS NOT NULL AND latest_change_no IS NOT NULL AND latest_change_no >= applied_no AND (verified_applied_no IS NULL OR verified_applied_no <= applied_no))` | 상태를 받기 전에는 상태 칸이 모두 비고, 받은 뒤에는 모두 참. 확인 번호는 현재 적용 번호를 넘지 않음 | F-MIL-05 5단계 |
| CHECK | `ck_tenant_schedule` | `(reservation_no IS NULL AND scheduled_status IS NULL AND is_scheduled_earn_allowed IS NULL AND scheduled_at IS NULL) OR (latest_change_no IS NOT NULL AND reservation_no IS NOT NULL AND scheduled_status IS NOT NULL AND scheduled_status IN ('REGISTERED','READY','ACTIVE','PAUSED','ENDED') AND is_scheduled_earn_allowed IS NOT NULL AND scheduled_at IS NOT NULL)` | 예정 칸은 함께 있거나 함께 빔 | 공통 설계 8장 |

예정은 `UPDATE … WHERE tenant_id = ? AND (latest_change_no IS NULL OR latest_change_no < :받은 번호)`로, 현재 상태는 `… AND (applied_no IS NULL OR applied_no < :받은 현재 적용 번호)`로 바꿉니다. 한 트랜잭션에서 예정을 먼저, 현재 상태를 나중에 바꿉니다. 같은 번호나 작은 번호는 바뀐 행이 0이라 대상 일괄 변경도 하지 않습니다. 현재 적용 번호가 더 크지 않은 늦은 적용 확정은 현재 상태를 되돌리지 않고 `tenant_status_history`에만 넣습니다(Tenant D-TNT-30).

**미확인 구간.** 적용 확정의 직전 적용 번호가 `verified_applied_no`와 다르면 `is_history_gap`을 참으로 둡니다. 그동안 `verified_applied_no` 행의 실제 적용 시각 뒤는 미확인 구간이고, 대여 시작이나 반납 확정이 그 구간에 든 대여 종료는 `rental_earn`에 이력 확인 대기로 둡니다(F-MIL-06 E4). 사본을 처음 만들 때는 `verified_applied_no`가 NULL이라 전체가 미확인입니다. Tenant F-TNT-18로 받은 전이를 넣고 이어진 데까지 `UPDATE … SET verified_applied_no = :새 번호 WHERE tenant_id = ? AND verified_applied_no IS NOT DISTINCT FROM :읽은 값`으로 올립니다. 현재 적용 번호까지 이어지면 `is_history_gap`을 내립니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `current_status / scheduled_status` | REGISTERED | 등록 대기 | Tenant R-TNT-01 |
| `current_status / scheduled_status` | READY | 준비 | Tenant R-TNT-01 |
| `current_status / scheduled_status` | ACTIVE | 활성 | Tenant R-TNT-01 |
| `current_status / scheduled_status` | PAUSED | 운영 중지 | Tenant R-TNT-01 |
| `current_status / scheduled_status` | ENDED | 운영 종료 | Tenant R-TNT-01 |

### 3.11 tenant_status_history

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `tenant_id` | varchar(3) | N | 없음 | 지자체 번호 | F-MIL-05·06·12 |
| `applied_no` | bigint | N | 없음 | 적용 번호 | F-MIL-05·06·12 |
| `previous_applied_no` | bigint | Y | 없음 | 직전 적용 번호. 등록 때의 첫 전이는 NULL | F-MIL-05·12 |
| `status` | varchar(16) | N | 없음 | 그때 적용된 상태 | F-MIL-05·06·12 |
| `is_earn_allowed` | boolean | N | 없음 | 그 상태의 판정값 | F-MIL-06·12 |
| `applied_at` | timestamptz | N | 없음 | 실제 적용 시각. 이 시각부터 다음 전이 직전까지가 이 상태 | F-MIL-05·06·12 |
| `source` | varchar(10) | N | 없음 | 어디서 받았는지 | F-MIL-05·12 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_tenant_status_history` | `tenant_id, applied_no` | 지자체·적용 번호에 전이 하나. 이벤트와 복구 조회가 겹쳐도 한 번만 저장 | D-MIL-41 |
| FK | `fk_tenant_status_history_tenant_snapshot` | `tenant_id → tenant_snapshot(tenant_id)` | 사본 없는 이력이 생기지 않음 | D-MIL-19 |
| CHECK | `ck_thist_value` | `status IN ('REGISTERED','READY','ACTIVE','PAUSED','ENDED') AND source IN ('EVENT','LOOKUP') AND applied_no >= 0 AND (previous_applied_no IS NULL OR previous_applied_no < applied_no)` | 허용된 값만 저장. 직전 번호는 더 작음 | D-MIL-41 |
| INDEX | `ix_thist_time` | `(tenant_id, applied_at)` | 어느 시각의 운영 상태 찾기 | F-MIL-06 3단계 |

`INSERT … ON CONFLICT (tenant_id, applied_no) DO NOTHING`으로 넣습니다. 매월 1일 00:00에 활성이던 지자체(F-MIL-10 3단계)와 대여 시작·반납 확정 시점의 운영 상태(F-MIL-06 3단계)를 이 표에서 읽습니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `status` | REGISTERED | 등록 대기 | Tenant R-TNT-01 |
| `status` | READY | 준비 | Tenant R-TNT-01 |
| `status` | ACTIVE | 활성 | Tenant R-TNT-01 |
| `status` | PAUSED | 운영 중지 | Tenant R-TNT-01 |
| `status` | ENDED | 운영 종료 | Tenant R-TNT-01 |
| `source` | EVENT | EV-TNT-02 적용 확정 | F-MIL-05 5단계 |
| `source` | LOOKUP | Tenant F-TNT-18 실제 상태 변경 이력 제공으로 복구 | D-MIL-41 |

### 3.12 rental_earn

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `rental_id` | varchar(40) | N | 없음 | 대여 번호. rental이 발급 | F-MIL-03·04·06·12 |
| `tenant_id` | varchar(3) | N | 없음 | 지자체 번호 | F-MIL-06·12 |
| `user_id` | varchar(40) | Y | 없음 | 회원 번호. 적립 대조에서 비어서 온 대여(탈퇴 확정)만 NULL(D-MIL-50) | F-MIL-04·06·12 |
| `status` | varchar(10) | N | 없음 | 처리 상태 | F-MIL-06·10·12 |
| `is_waiting_budget` | boolean | N | false | 그달 배정이 저장되기를 기다리는지(E3) | F-MIL-06·10 |
| `is_waiting_history` | boolean | N | false | 지자체 적용 이력의 복구를 기다리는지(E4) | F-MIL-06·12 |
| `received_at` | timestamptz | N | 없음 | 처음 받은 시각. 적립 대기를 받은 순서대로 처리하는 기준 | F-MIL-06·10 |
| `source` | varchar(10) | N | 없음 | 처음 어디서 받았는지 | F-MIL-06·12 |
| `first_received_at` | timestamptz | Y | 없음 | 최초 종료를 받은 시각. 정정이 먼저 온 대여는 NULL | F-MIL-06·12 |
| `first_record_date` | date | Y | 없음 | 종료 기록 날짜. EV-RNT-03의 발생 시각 기준 KST 날짜. 대조로 채운 건은 rental에 물은 날짜 | F-MIL-12 |
| `first_end_reason` | varchar(30) | Y | 없음 | 최초 종료 사유. rental이 준 코드 그대로 | F-MIL-06·12 |
| `correction_received_at` | timestamptz | Y | 없음 | '정정' 표시가 붙은 재전송을 받은 시각 | F-MIL-06·12 |
| `correction_record_date` | date | Y | 없음 | 정정 재전송 기록 날짜(KST) | F-MIL-12 |
| `is_correction_applied` | boolean | N | false | 정정 값으로 판정했는지. 한 번만 참이 됨 | F-MIL-06·12 |
| `end_reason` | varchar(30) | N | 없음 | 판정에 쓰는 종료 사유. 정정을 반영하면 정정 값 | F-MIL-06 |
| `is_late_return` | boolean | N | 없음 | 늦은 반납 표시 | F-MIL-06 |
| `ride_started_at` | timestamptz | N | 없음 | 대여 시작 시각 | F-MIL-06·12 |
| `rent_station_id` | varchar(40) | N | 없음 | 대여 대여소 | F-MIL-04·06 |
| `returned_at` | timestamptz | Y | 없음 | 반납 확정 시각. 반납이 아닌 종료는 NULL | F-MIL-06·12 |
| `return_station_id` | varchar(40) | Y | 없음 | 반납 대여소 | F-MIL-04·06 |
| `due_at` | timestamptz | Y | 없음 | 반납 예정 시각. 받은 값 | F-MIL-06 |
| `skip_reason` | varchar(20) | Y | 없음 | 대여 전체가 적립 자격이 없는 사유. 자격이 있으면 NULL | F-MIL-06·12 |
| `rent_applied_no` | bigint | Y | 없음 | 대여 시작 시점의 지자체 적용 번호 | F-MIL-06·12 |
| `rent_target_seq` | bigint | Y | 없음 | 대여 건의 판정 근거(`station_target.target_seq`). 이력이 없었으면 NULL | F-MIL-06·12 |
| `rent_ai_amount` | integer | Y | 없음 | 대여 건의 AI 산정 지급액(P) | F-MIL-06·12 |
| `rent_paid` | integer | Y | 없음 | 대여 건의 실제 지급액(P). 보완을 포함 | F-MIL-04·06·12 |
| `rent_zero_reason` | varchar(20) | Y | 없음 | 대여 건이 0P인 사유 | F-MIL-06·12 |
| `return_applied_no` | bigint | Y | 없음 | 반납 확정 시점의 지자체 적용 번호 | F-MIL-06·12 |
| `return_target_seq` | bigint | Y | 없음 | 반납 건의 판정 근거 | F-MIL-06·12 |
| `return_ai_amount` | integer | Y | 없음 | 반납 건의 AI 산정 지급액(P) | F-MIL-06·12 |
| `return_paid` | integer | Y | 없음 | 반납 건의 실제 지급액(P). 보완을 포함 | F-MIL-04·06·12 |
| `return_zero_reason` | varchar(20) | Y | 없음 | 반납 건이 0P인 사유 | F-MIL-06·12 |
| `potential_amount` | integer | Y | 없음 | 잠재 지급액에 더한 금액(P). 아직 더하지 않았으면 NULL | F-MIL-06·10 |
| `potential_month` | date | Y | 없음 | 잠재 지급액을 더한 달 | F-MIL-06·10 |
| `is_notified` | boolean | N | false | 적립 알림(EV-MIL-02)을 요청했는지. 대여 번호별 한 번 | F-MIL-06·12 |
| `processed_at` | timestamptz | Y | 없음 | 판정을 끝낸 시각 | F-MIL-06·12 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_rental_earn` | `rental_id` | 대여 번호당 한 행. 같은 이벤트, 최초와 정정, 이벤트와 대조가 겹쳐도 한 행으로 모임 | D-MIL-24·32, NF-MIL-02 |
| CHECK | `ck_earn_tenant` | `tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |
| CHECK | `ck_earn_status` | `(status = 'WAITING' AND (is_waiting_budget OR is_waiting_history) AND processed_at IS NULL AND rent_paid IS NULL AND return_paid IS NULL AND potential_amount IS NULL AND NOT is_notified) OR (status = 'DONE' AND NOT is_waiting_budget AND NOT is_waiting_history AND processed_at IS NOT NULL AND rent_paid IS NOT NULL AND return_paid IS NOT NULL)` | 적립 대기에는 결과가 없고, 처리한 건에는 양쪽 지급액이 있음(0P 포함) | D-MIL-20, F-MIL-06 E3·E4 |
| CHECK | `ck_earn_user` | `user_id IS NOT NULL OR (status = 'DONE' AND skip_reason IS NOT NULL AND skip_reason = 'WITHDRAWN')` | 회원 번호는 탈퇴한 이용자로 처리를 끝낸 대여에서만 비움. 적립했거나 적립 대기인 대여에는 반드시 있음 | D-MIL-50 |
| CHECK | `ck_earn_received` | `source IN ('EVENT','RECONCILE') AND (first_received_at IS NOT NULL OR correction_received_at IS NOT NULL) AND (first_received_at IS NULL) = (first_record_date IS NULL) AND (first_received_at IS NULL) = (first_end_reason IS NULL) AND (correction_received_at IS NULL) = (correction_record_date IS NULL) AND (NOT is_correction_applied OR correction_received_at IS NOT NULL)` | 최초와 정정 가운데 하나는 받았고, 받은 쪽의 기록 날짜가 있음 | D-MIL-32 |
| CHECK | `ck_earn_paid` | `(rent_paid IS NULL OR rent_paid = 0 OR (rent_paid > 0 AND rent_ai_amount IS NOT NULL AND rent_paid <= rent_ai_amount)) AND (return_paid IS NULL OR return_paid = 0 OR (return_paid > 0 AND returned_at IS NOT NULL AND return_station_id IS NOT NULL AND return_ai_amount IS NOT NULL AND return_paid <= return_ai_amount)) AND (rent_ai_amount IS NULL OR rent_ai_amount >= 0) AND (return_ai_amount IS NULL OR return_ai_amount >= 0)` | 지급액은 AI 산정 지급액을 넘지 않음. 반납 건은 반납한 대여에만 | D-MIL-02·33 |
| CHECK | `ck_earn_reason` | `(skip_reason IS NULL OR (skip_reason IN ('NOT_RETURN','LATE_RETURN','SHORT_RIDE','WITHDRAWN') AND COALESCE(rent_paid, 0) = 0 AND COALESCE(return_paid, 0) = 0)) AND (rent_zero_reason IS NULL OR (rent_zero_reason IN ('NO_TARGET','TENANT_STOPPED','NO_BUDGET','BUDGET_SHORT','LIMIT') AND COALESCE(rent_paid, 0) = 0)) AND (return_zero_reason IS NULL OR (return_zero_reason IN ('NO_TARGET','TENANT_STOPPED','NO_BUDGET','BUDGET_SHORT','LIMIT') AND COALESCE(return_paid, 0) = 0))` | 허용된 사유만 저장. 사유가 있는 쪽은 0P | R-MIL-02 |
| CHECK | `ck_earn_potential` | `(potential_amount IS NULL) = (potential_month IS NULL) AND (potential_amount IS NULL OR (potential_amount >= 0 AND EXTRACT(DAY FROM potential_month) = 1)) AND (NOT is_notified OR COALESCE(rent_paid, 0) + COALESCE(return_paid, 0) > 0)` | 잠재 지급액과 반영한 달은 함께 있음. 알림은 1P 이상 적립한 대여에만 | D-MIL-16·38 |
| INDEX | `ix_earn_first` | `(tenant_id, first_record_date) WHERE first_record_date IS NOT NULL` | 날짜별 최초 종료 건수와 대여 번호 대조 | D-MIL-24 |
| INDEX | `ix_earn_correction` | `(tenant_id, correction_record_date) WHERE correction_record_date IS NOT NULL` | 날짜별 정정 재전송 건수 대조 | D-MIL-24 |
| INDEX | `ix_earn_waiting` | `(tenant_id, received_at) WHERE status = 'WAITING'` | 적립 대기를 받은 순서대로 찾기 | D-MIL-20 |
| INDEX | `ix_earn_rent_time` | `(tenant_id, ride_started_at)` | 복구된 구간에 대여 시작이 걸린 대여 찾기 | D-MIL-41 |
| INDEX | `ix_earn_return_time` | `(tenant_id, returned_at) WHERE returned_at IS NOT NULL` | 복구된 구간에 반납 확정이 걸린 대여 찾기 | D-MIL-41 |
| INDEX | `ix_earn_user` | `(user_id, rental_id)` | 본인 대여의 적립 내역 조회 | F-MIL-04 |

**한 번만 판정하는 방법.** `INSERT … ON CONFLICT (rental_id) DO NOTHING` 뒤에 그 행을 `SELECT … FOR UPDATE`로 잡습니다(F-MIL-06 1단계). 최초 종료를 다시 받으면 비어 있던 `first_*`만 채웁니다. 정정은 `UPDATE … SET is_correction_applied = true, (판정에 쓰는 값) = (정정 값) WHERE rental_id = ? AND NOT is_correction_applied AND COALESCE(rent_paid, 0) + COALESCE(return_paid, 0) = 0`이 1행일 때만 다시 판정합니다. 이미 적립했으면 `correction_*`만 채웁니다. 정정이 먼저 오면 정정 값으로 행을 만들고 `is_correction_applied`를 참으로 두므로, 늦게 온 최초 종료는 `first_*`만 채웁니다.

**적립 한 건의 트랜잭션.** 대여 행, 회원 계정 행(`mileage_account`), 지자체 월 예산 행 순으로 잡고 다음을 함께 저장합니다: 이 행의 결과, `tenant_month_budget`의 잠재 지급액과 지급 총액, `mileage_account` 잔액, `mileage_ledger`의 적립 행(대여 건·반납 건 각각), 아웃박스의 적립 알림. `uq_ledger_earn`이 한 번 더 막습니다.

**1인 한도.** 회원 계정 행을 잡은 상태에서 `ix_ledger_limit`로 반납 확정 날짜와 그달의 적립 합계를 읽습니다. 같은 회원의 두 대여가 두 pod에서 동시에 처리돼도 계정 행 잠금 때문에 차례로 계산됩니다. 한도 값이 바뀔 수 있어 누계 컬럼과 검사 제약으로 두지 않았습니다(D-MIL-14).

**적립 대기.** 배정 저장 전(E3)과 적용 이력 미확인(E4)은 `WAITING`으로 두고 받은 값을 이 행에 그대로 둡니다. `UPDATE … SET status = 'DONE', … WHERE rental_id = ? AND status = 'WAITING'`이 1행인 쪽만 적립합니다. F-MIL-10의 배정 저장과 F-MIL-12의 이력 복구가 같은 건을 함께 집어도 한 번만 처리됩니다. 기다리는 이유가 둘이면 둘 다 풀려야 처리합니다.

**회원 번호가 없는 대여.** 적립 대조의 목록(API-RNT-41)에 `userId`가 null인 대여가 오면(탈퇴 확정, Rent D-RNT-222) 회원 계정 행과 예산 행을 잡지 않습니다. 새 대여면 `WAITING`을 거치지 않고 처음부터 `DONE`, `WITHDRAWN`, 양쪽 지급액 0으로 `INSERT … ON CONFLICT (rental_id) DO NOTHING` 합니다. `WAITING`으로 넣으면 `ck_earn_user`에 걸립니다. 이미 있는 대여면 비어 있던 `first_*`나 `correction_*`를 채우고, 기록 날짜가 rental에 물은 날짜와 다르면 그 날짜로 맞춥니다. `user_id`와 판정에 쓰는 값은 바꾸지 않습니다. `user_id`가 NULL인 행에 나중에 정정이 회원 번호와 함께 와도 위의 정정 갱신을 하지 않고 `correction_*`만 채웁니다. 다시 판정하려면 회원 계정이 필요한데 탈퇴한 회원이라 결과가 바뀌지 않기 때문입니다. `ck_earn_user`에 `skip_reason IS NOT NULL`을 따로 둔 것은, 없으면 사유가 NULL일 때 검사 결과도 NULL이 되어 통과하기 때문입니다(D-MIL-50).

날짜별 대조(F-MIL-12)의 최초 종료 건수는 `first_record_date`로, 정정 재전송 건수는 `correction_record_date`로 셉니다. 적립 대기와 회원 번호가 없는 대여도 받은 건수에 들어갑니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `status` | WAITING | 적립 대기. 처리 완료로 보지 않음 | F-MIL-06 E3·E4 |
| `status` | DONE | 판정 끝(0P 포함) | F-MIL-06 |
| `source` | EVENT | 대여 종료(EV-RNT-03) | F-MIL-06 |
| `source` | RECONCILE | 적립 대조로 채움 | F-MIL-12 3단계 |
| `skip_reason` | NOT_RETURN | 종료 사유가 반납이 아님 | F-MIL-06 E2 |
| `skip_reason` | LATE_RETURN | 늦은 반납 | D-MIL-32 |
| `skip_reason` | SHORT_RIDE | 이용 5분 미만 | F-MIL-06 E2 |
| `skip_reason` | WITHDRAWN | 탈퇴한 이용자. 적립 대조에서 회원 번호가 비어서 온 대여 포함 | D-MIL-08·50 |
| `rent_zero_reason / return_zero_reason` | NO_TARGET | 그 시각의 판정 이력이 없거나 AI 산정 지급액이 0 | D-MIL-17 |
| `rent_zero_reason / return_zero_reason` | TENANT_STOPPED | 그 시점에 운영 중지·운영 종료 | F-MIL-06 3단계 |
| `rent_zero_reason / return_zero_reason` | NO_BUDGET | 계획에 없거나 0원이고 조정한 예산도 없음, 총예산 없음 | D-MIL-20 |
| `rent_zero_reason / return_zero_reason` | BUDGET_SHORT | 남은 예산이 지급액보다 적거나 소진 중단 | D-MIL-03 |
| `rent_zero_reason / return_zero_reason` | LIMIT | 남은 1인 한도가 0 | D-MIL-11 |

### 3.13 earn_recheck

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `tenant_id` | varchar(3) | N | 없음 | 지자체 번호 | F-MIL-12 |
| `rental_id` | varchar(40) | N | 없음 | 대여 번호 | F-MIL-12 |
| `earn_side` | varchar(8) | N | 없음 | 대여 건인지 반납 건인지 | F-MIL-12 |
| `applied_no` | bigint | N | 없음 | 그 시점에 실제로 적용돼 있던 적용 번호 | F-MIL-12 |
| `result` | varchar(12) | N | 없음 | 대조 결과 | F-MIL-12 |
| `paid_before` | integer | N | 없음 | 기지급액(P) | F-MIL-12 |
| `rejudged_amount` | integer | N | 없음 | 재판정액(P). 복구된 운영 상태로 다시 구한 지급액 | F-MIL-12 |
| `supplement_amount` | integer | N | 없음 | 보완액(P). 한도와 예산을 적용한 뒤 실제로 더 준 금액 | F-MIL-06·12 |
| `entry_id` | varchar(40) | Y | 없음 | 보완 적립의 마일리지 내역 번호 | F-MIL-12 |
| `anomaly_reason` | varchar(20) | Y | 없음 | 과다 지급의 이상 사유 | F-MIL-12 |
| `checked_at` | timestamptz | N | 없음 | 대조한 시각 | F-MIL-12 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_earn_recheck` | `tenant_id, rental_id, earn_side, applied_no` | 같은 차이를 다시 발견해도 한 건. 보완과 이상 건이 두 번 생기지 않음 | D-MIL-41 |
| FK | `fk_earn_recheck_rental_earn` | `rental_id → rental_earn(rental_id)` | 처리한 대여 종료에만 대조 결과가 있음 | D-MIL-41 |
| CHECK | `ck_rechk_tenant` | `tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |
| CHECK | `ck_rechk_result` | `earn_side IN ('RENT','RETURN') AND paid_before >= 0 AND rejudged_amount >= 0 AND ((result = 'SUPPLEMENTED' AND rejudged_amount > paid_before AND supplement_amount > 0 AND supplement_amount <= rejudged_amount - paid_before AND entry_id IS NOT NULL AND anomaly_reason IS NULL) OR (result = 'LIMITED' AND rejudged_amount > paid_before AND supplement_amount = 0 AND entry_id IS NULL AND anomaly_reason IS NULL) OR (result = 'OVERPAID' AND rejudged_amount < paid_before AND supplement_amount = 0 AND entry_id IS NULL AND anomaly_reason IS NOT NULL AND anomaly_reason IN ('TENANT_STOPPED')))` | 보완에는 내역 번호가 있고 차액 안. 과다 지급에는 이상 사유가 있고 잔액을 바꾸지 않음 | D-MIL-41 |
| INDEX | `ix_rechk_overpaid` | `(tenant_id, checked_at) WHERE result = 'OVERPAID'` | 과다 지급 이상 건 목록 | D-MIL-41 |

대여 행을 잡고 `INSERT … ON CONFLICT DO NOTHING`이 들어갔을 때만 같은 트랜잭션에서 보완 적립(원장, 잔액, 지급 총액, `rental_earn`의 지급액)을 반영합니다. 잠재 지급액은 다시 더하지 않고, 알림은 `rental_earn.is_notified`가 거짓일 때만 넣습니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `earn_side` | RENT | 대여 건 | R-MIL-02 |
| `earn_side` | RETURN | 반납 건 | R-MIL-02 |
| `result` | SUPPLEMENTED | 누락 지급을 보완함 | F-MIL-12 3단계 |
| `result` | LIMITED | 차이는 있으나 1인 한도나 처리 월의 남은 예산 때문에 보완액이 0 | F-MIL-12 3단계 |
| `result` | OVERPAID | 과다 지급. 자동 차감 없이 이상 건으로만 남김 | F-MIL-12 3단계 |
| `anomaly_reason` | TENANT_STOPPED | 그 시점이 운영 중지·운영 종료였는데 지급함 | D-MIL-41 |

### 3.14 earn_reconcile_tenant

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `tenant_id` | varchar(3) | N | 없음 | 원 지자체 번호 | F-MIL-12 |
| `status` | varchar(10) | N | 'ACTIVE' | 대조 대상인지 | F-MIL-12 |
| `last_done_date` | date | Y | 없음 | 끊기지 않고 대조를 끝낸 마지막 날짜 | F-MIL-12 |
| `close_date` | date | Y | 없음 | rental이 '대조 마감' 표시와 함께 준 마감 날짜 | F-MIL-12 |
| `no_response_days` | integer | N | 0 | 연속으로 응답하지 않은 날 수. 응답하면 0 | F-MIL-12 |
| `last_no_response_date` | date | Y | 없음 | 무응답을 마지막으로 센 날짜. 하루에 한 번만 세는 기준 | F-MIL-12 |
| `closed_at` | timestamptz | Y | 없음 | 대조 대상에서 뺀 시각(완료 시각) | F-MIL-12 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_earn_reconcile_tenant` | `tenant_id` | 지자체당 한 행 | D-MIL-34 |
| CHECK | `ck_ertn_tenant` | `tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |
| CHECK | `ck_ertn_status` | `no_response_days >= 0 AND ((status = 'ACTIVE' AND closed_at IS NULL) OR (status = 'CLOSED' AND closed_at IS NOT NULL AND close_date IS NOT NULL AND last_done_date IS NOT NULL AND last_done_date >= close_date) OR (status = 'EXCLUDED' AND closed_at IS NOT NULL AND close_date IS NULL))` | '대조 완료'는 마감 날짜까지 끝낸 뒤에만. '무응답 제외'에는 마감 날짜가 없음 | D-MIL-34 |
| INDEX | `ix_ertn_active` | `(tenant_id) WHERE status = 'ACTIVE'` | 대조 대상 지자체 찾기 | F-MIL-12 |

무응답은 `UPDATE … SET no_response_days = no_response_days + 1, last_no_response_date = :오늘 WHERE tenant_id = ? AND status = 'ACTIVE' AND last_no_response_date IS DISTINCT FROM :오늘`로 하루에 한 번만 셉니다. 운영 종료가 적용 확정된 지자체가 7일(안)에 이르면 `UPDATE … SET status = 'EXCLUDED', closed_at = now() WHERE … AND status = 'ACTIVE'`가 1행일 때만 EV-COM-01을 아웃박스에 넣습니다.

`CLOSED`로 바꾸는 것도 `status = 'ACTIVE'` 조건을 건 갱신입니다. 마감 날짜까지의 `earn_reconcile_day`가 모두 끝났고 이력 확인 대기가 없을 때만 합니다(F-MIL-12 4단계).

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `status` | ACTIVE | 대조 대상 | F-MIL-12 |
| `status` | CLOSED | 마감 날짜까지 대조 완료. 철거 전 확인의 증빙 | D-MIL-34, Rent D-RNT-144 |
| `status` | EXCLUDED | 무응답 제외. 철거 완료 증빙으로 쓰지 않음 | F-MIL-12 E2 |

### 3.15 earn_reconcile_day

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `tenant_id` | varchar(3) | N | 없음 | 지자체 번호 | F-MIL-12 |
| `target_date` | date | N | 없음 | 대조 일자(KST) | F-MIL-12 |
| `status` | varchar(10) | N | 'PENDING' | 대조 상태 | F-MIL-12 |
| `first_count` | integer | Y | 없음 | rental이 답한 최초 종료 건수 | F-MIL-12 |
| `first_local_count` | integer | Y | 없음 | mileage가 받은 최초 종료 건수(0P·적립 대기 포함) | F-MIL-12 |
| `correction_count` | integer | Y | 없음 | rental이 답한 정정 재전송 건수 | F-MIL-12 |
| `correction_local_count` | integer | Y | 없음 | mileage가 받은 정정 재전송 건수 | F-MIL-12 |
| `filled_count` | integer | N | 0 | 대조로 채운 건수 | F-MIL-12 |
| `is_history_checked` | boolean | N | false | 그날의 지자체 적용 이력까지 확인했는지 | F-MIL-12 |
| `completed_at` | timestamptz | Y | 없음 | 대조를 끝낸 시각 | F-MIL-12 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_earn_reconcile_day` | `tenant_id, target_date` | 지자체·날짜에 한 행. 두 pod가 함께 돌아도 한 행 | D-MIL-24 |
| FK | `fk_earn_reconcile_day_earn_reconcile_tenant` | `tenant_id → earn_reconcile_tenant(tenant_id)` | 대조 대상 기록이 있는 지자체만 | D-MIL-34 |
| CHECK | `ck_erday_status` | `filled_count >= 0 AND ((status = 'PENDING' AND completed_at IS NULL) OR (status = 'DONE' AND completed_at IS NOT NULL AND is_history_checked AND first_count IS NOT NULL AND first_local_count IS NOT NULL AND first_count = first_local_count AND correction_count IS NOT NULL AND correction_local_count IS NOT NULL AND correction_count = correction_local_count))` | 건수가 양쪽 모두 맞고 적용 이력을 확인한 뒤에만 끝남 | D-MIL-24·41 |
| INDEX | `ix_erday_open` | `(tenant_id, target_date) WHERE status = 'PENDING'` | 끝내지 못한 날짜를 다음 날 함께 대조 | F-MIL-12 E1 |

스케줄이 `INSERT … ON CONFLICT DO NOTHING`으로 그날 행을 만들고 `PENDING`인 행을 모두 처리합니다. 빠진 대여 종료는 `rental_earn`의 대여 번호로 한 번만 들어가므로 두 pod가 같은 날짜를 함께 처리해도 결과가 같습니다. `UPDATE … SET status = 'DONE' … WHERE … AND status = 'PENDING'`으로 끝냅니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `status` | PENDING | 대조 전이거나 끝내지 못함 | F-MIL-12 E1 |
| `status` | DONE | 대조 완료 | F-MIL-12 |

### 3.16 mileage_account

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `user_id` | varchar(40) | N | 없음 | 회원 번호. account가 발급 | F-MIL-03·06·07·08·09·13 |
| `earned_balance` | bigint | N | 0 | 적립 잔액(P). 결제 보류 중인 적립분을 포함 | F-MIL-03·06·07·09 |
| `migrated_balance` | bigint | N | 0 | 이관 가용 잔액(P). 결제 보류 중인 이관분을 포함 | F-MIL-03·07·09·13 |
| `held_earned` | bigint | N | 0 | 결제 보류액 가운데 적립분(P) | F-MIL-03·07·08·09 |
| `held_migrated` | bigint | N | 0 | 결제 보류액 가운데 이관분(P) | F-MIL-03·07·08·09·13 |
| `is_withdrawn` | boolean | N | false | 탈퇴 확정을 반영했는지 | F-MIL-06·07·09·13 |
| `withdrawn_at` | timestamptz | Y | 없음 | 탈퇴 확정 시각. EV-ACC-04의 값 | F-MIL-09 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_mileage_account` | `user_id` | 회원당 한 행 | R-MIL-03 |
| CHECK | `ck_acct_balance` | `earned_balance >= 0 AND migrated_balance >= 0 AND held_earned >= 0 AND held_migrated >= 0 AND held_earned <= earned_balance AND held_migrated <= migrated_balance` | 잔액이 음수가 되지 않고 보류액이 잔액을 넘지 않음. 사용 가능 잔액이 음수가 되지 않음 | NF-MIL-04, D-MIL-30 |
| CHECK | `ck_acct_withdrawn` | `is_withdrawn = (withdrawn_at IS NOT NULL) AND (NOT is_withdrawn OR (earned_balance = held_earned AND migrated_balance = held_migrated))` | 탈퇴한 회원에게는 결제 보류분 말고 남은 잔액이 없음 | D-MIL-08 |

총 잔액은 `earned_balance + migrated_balance`, 결제 보류액은 `held_earned + held_migrated`, 사용 가능 잔액은 둘의 차로 계산합니다. 차감할 수 있는 이관 가용 잔액은 `migrated_balance − held_migrated`입니다(F-MIL-13 3단계). `F-MIL-02` 예산 조회의 전국 이관 미사용 잔액 합계(`migratedUnusedTotal`)는 별도 누계 테이블을 두지 않고 조회 시 `SUM(migrated_balance)`로 합산합니다(D-MIL-49).

**회원 단위로 줄 세우는 방법.** 잔액을 바꾸는 처리(적립, 결제 보류·확정·해제, 환불 복구, 이관 저장·정정, 탈퇴 소멸)는 먼저 이 행을 `SELECT … FOR UPDATE`로 잡고 조건을 다시 읽은 뒤 같은 트랜잭션에서 원장과 함께 저장합니다(부록 B.1). 행이 없으면 `INSERT … ON CONFLICT DO NOTHING`으로 만든 뒤 잡습니다. 이관 저장과 탈퇴 확정이 동시에 와도 한 줄로 처리돼, 확정 전에 저장된 이관은 함께 소멸하고 뒤에 온 이관은 거절됩니다(D-MIL-36).

탈퇴 확정은 `UPDATE … SET is_withdrawn = true, withdrawn_at = :확정 시각, earned_balance = held_earned, migrated_balance = held_migrated WHERE user_id = ? AND NOT is_withdrawn`이 1행일 때만 소멸 원장, 회계연도 소멸 누계, 이관 기록 전환, 보류 정정의 거절을 함께 저장합니다(F-MIL-09). 같은 이벤트가 다시 와도 바뀐 행이 0입니다.

### 3.17 mileage_ledger

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `entry_id` | varchar(40) | N | 없음 | 내역 번호. mileage가 발급 | F-MIL-03·06·07·09·13 |
| `user_id` | varchar(40) | N | 없음 | 회원 번호 | F-MIL-03·04·06·07·09·13 |
| `entry_type` | varchar(16) | N | 없음 | 구분 | F-MIL-03·04·06·07·09·13 |
| `tenant_id` | varchar(3) | Y | 없음 | 지자체 번호. 적립은 대여 지자체, 사용·환불은 결제 지자체, 이관은 옮겨 온 지자체. 탈퇴 소멸은 NULL | F-MIL-02·03·04·06·07·13 |
| `amount` | bigint | N | 없음 | 변동 포인트(P). 더하면 양수, 빼면 음수 | F-MIL-03·04·06·07·09·13 |
| `earned_delta` | bigint | N | 없음 | 그 가운데 적립분(P) | F-MIL-06·07·09 |
| `migrated_delta` | bigint | N | 없음 | 그 가운데 이관분(P) | F-MIL-07·09·13 |
| `occurred_at` | timestamptz | N | 없음 | 발생 시각 | F-MIL-03·04·06·07·09·13 |
| `rental_id` | varchar(40) | Y | 없음 | 대여 번호. 적립에만 | F-MIL-03·04·06 |
| `earn_side` | varchar(8) | Y | 없음 | 대여 건인지 반납 건인지. 적립에만 | F-MIL-04·06 |
| `station_id` | varchar(40) | Y | 없음 | 대여소. 적립에만 | F-MIL-03·04·06 |
| `limit_date` | date | Y | 없음 | 1인 한도를 세는 날짜. 반납 확정 시각의 KST 날짜 | F-MIL-03·06 |
| `recheck_applied_no` | bigint | Y | 없음 | 보완 적립이면 대조 결과의 적용 번호 | F-MIL-12 |
| `payment_id` | varchar(40) | Y | 없음 | 결제 번호. 사용, 환불 복구, 결제와 얽힌 소멸에 | F-MIL-03·07·11 |
| `refund_reason_id` | varchar(80) | Y | 없음 | 환불 사유 번호. payment가 EV-PAY-02에 담은 값 | F-MIL-07·11 |
| `refund_completed_at` | timestamptz | Y | 없음 | 환불 완료 시각 | F-MIL-07·11 |
| `migration_id` | varchar(40) | Y | 없음 | 이관 내역 번호. 이관과 이관 정정에 | F-MIL-03·13 |
| `adjustment_id` | varchar(40) | Y | 없음 | 정정 번호. 이관 정정에 | F-MIL-03·13 |
| `expire_cause` | varchar(12) | Y | 없음 | 소멸의 원인. 소멸에만 | F-MIL-07·09 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_mileage_ledger` | `entry_id` | 변동 한 건에 한 행 | D-MIL-04 |
| UNIQUE | `uq_ledger_earn` | `(rental_id, earn_side) WHERE entry_type = 'EARN' AND recheck_applied_no IS NULL` | 대여의 대여 건과 반납 건은 각각 한 번만 적립 | D-MIL-33, NF-MIL-02 |
| UNIQUE | `uq_ledger_recheck` | `(rental_id, earn_side, recheck_applied_no) WHERE recheck_applied_no IS NOT NULL` | 보완 적립은 대조 결과 하나에 한 번 | D-MIL-41 |
| UNIQUE | `uq_ledger_use` | `(payment_id) WHERE entry_type = 'USE'` | 결제 하나에 사용 확정은 한 번. 결제 종료 이벤트와 자동 대사가 겹쳐도 한 건 | D-MIL-06·23, NF-MIL-04 |
| UNIQUE | `uq_ledger_refund` | `(refund_reason_id) WHERE refund_reason_id IS NOT NULL` | 환불 하나에 복구(탈퇴 뒤면 소멸)는 한 번. 환불 완료 이벤트와 다음 날 대조가 겹쳐도 한 건 | D-MIL-22 |
| UNIQUE | `uq_ledger_migrate` | `(migration_id) WHERE entry_type = 'MIGRATE'` | 이관 내역 하나에 이관 적립은 한 번 | D-MIL-26 |
| UNIQUE | `uq_ledger_adjust` | `(adjustment_id) WHERE adjustment_id IS NOT NULL` | 정정 하나에 차액 반영은 한 번 | D-MIL-30 |
| UNIQUE | `uq_ledger_withdrawal` | `(user_id) WHERE expire_cause = 'WITHDRAWAL'` | 탈퇴 소멸은 회원당 한 번 | D-MIL-08 |
| UNIQUE | `uq_ledger_hold_expire` | `(payment_id) WHERE expire_cause = 'HOLD'` | 탈퇴 뒤 끝난 결제의 보류 소멸은 결제당 한 번 | D-MIL-28 |
| CHECK | `ck_ledger_amount` | `amount <> 0 AND amount = earned_delta + migrated_delta AND (tenant_id IS NULL OR tenant_id ~ '^[0-9]{3}$') AND (refund_reason_id IS NULL) = (refund_completed_at IS NULL) AND (refund_reason_id IS NULL OR payment_id IS NOT NULL)` | 0P 내역은 남기지 않음. 적립분과 이관분의 합이 변동 포인트. 환불 사유 번호에는 완료 시각과 결제 번호가 함께 있음 | D-MIL-04·28 |
| CHECK | `ck_ledger_type` | `(entry_type = 'EARN' AND amount > 0 AND migrated_delta = 0 AND tenant_id IS NOT NULL AND rental_id IS NOT NULL AND earn_side IS NOT NULL AND earn_side IN ('RENT','RETURN') AND station_id IS NOT NULL AND limit_date IS NOT NULL AND payment_id IS NULL AND migration_id IS NULL AND adjustment_id IS NULL AND expire_cause IS NULL) OR (entry_type = 'MIGRATE' AND amount > 0 AND earned_delta = 0 AND tenant_id IS NOT NULL AND migration_id IS NOT NULL AND adjustment_id IS NULL AND rental_id IS NULL AND earn_side IS NULL AND recheck_applied_no IS NULL AND payment_id IS NULL AND expire_cause IS NULL) OR (entry_type = 'MIGRATE_ADJUST' AND earned_delta = 0 AND tenant_id IS NOT NULL AND migration_id IS NOT NULL AND adjustment_id IS NOT NULL AND rental_id IS NULL AND earn_side IS NULL AND recheck_applied_no IS NULL AND payment_id IS NULL AND expire_cause IS NULL) OR (entry_type = 'USE' AND amount < 0 AND earned_delta <= 0 AND migrated_delta <= 0 AND tenant_id IS NOT NULL AND payment_id IS NOT NULL AND refund_reason_id IS NULL AND rental_id IS NULL AND earn_side IS NULL AND recheck_applied_no IS NULL AND migration_id IS NULL AND adjustment_id IS NULL AND expire_cause IS NULL) OR (entry_type = 'REFUND_RESTORE' AND amount > 0 AND earned_delta >= 0 AND migrated_delta >= 0 AND tenant_id IS NOT NULL AND payment_id IS NOT NULL AND refund_reason_id IS NOT NULL AND rental_id IS NULL AND earn_side IS NULL AND recheck_applied_no IS NULL AND migration_id IS NULL AND adjustment_id IS NULL AND expire_cause IS NULL) OR (entry_type = 'EXPIRE' AND amount < 0 AND earned_delta <= 0 AND migrated_delta <= 0 AND rental_id IS NULL AND earn_side IS NULL AND recheck_applied_no IS NULL AND migration_id IS NULL AND adjustment_id IS NULL AND expire_cause IS NOT NULL AND ((expire_cause = 'WITHDRAWAL' AND payment_id IS NULL AND tenant_id IS NULL) OR (expire_cause = 'HOLD' AND payment_id IS NOT NULL AND refund_reason_id IS NULL AND tenant_id IS NOT NULL) OR (expire_cause = 'REFUND' AND refund_reason_id IS NOT NULL AND tenant_id IS NOT NULL)))` | 구분마다 있어야 할 번호와 부호가 맞음. 적립은 적립분만, 이관과 이관 정정은 이관분만 바꿈 | 0.2, D-MIL-28 |
| INDEX | `ix_ledger_user` | `(user_id, occurred_at DESC)` | 내 마일리지 내역을 발생 최신순으로 조회 | D-MIL-04 |
| INDEX | `ix_ledger_limit` | `(user_id, limit_date) WHERE entry_type = 'EARN'` | 1인 하루·한 달 적립 합계 | D-MIL-14 |
| INDEX | `ix_ledger_payment` | `(payment_id) WHERE payment_id IS NOT NULL` | 원 결제의 사용 분담과 이미 복구한 적립분 찾기 | R-MIL-04 |
| INDEX | `ix_ledger_refund_day` | `(tenant_id, refund_completed_at) WHERE refund_reason_id IS NOT NULL` | 지자체·날짜별 환불 복구 건수와 합계(소멸로 남긴 것 포함) | D-MIL-22 |
| INDEX | `ix_ledger_effect` | `(tenant_id, occurred_at) WHERE entry_type = 'EARN'` | 지자체·기간별 지급액과 대여·반납 적립 건수 | F-MIL-04 |

행을 고치거나 지우지 않습니다. 잔액(`mileage_account`)과 같은 트랜잭션에서 넣고, 여기의 유일 제약이 같은 원인의 두 번째 반영을 막습니다. 이벤트 중복은 따로 기록하지 않고 이 제약으로 가립니다(5장).

**사용과 환불.** 사용 행의 `migrated_delta`와 `earned_delta`가 원 결제의 분담입니다(이관분 먼저). 환불 복구는 `ix_ledger_payment`로 그 결제의 사용 행과 앞선 복구 행을 읽어, 원 결제 적립분에서 이미 복구한 적립분을 뺀 만큼 적립 잔액을 먼저 채우고 남은 몫을 이관 가용 잔액에 넣습니다(R-MIL-04).

**탈퇴한 이용자의 환불(`REFUND`).** 잔액을 바꾸지 않습니다. 복구액을 같은 분담 규칙으로 나눠 음수로 적고, 적립분은 환불 완료 시각이 속한 회계연도의 `annual_budget.expired_earned_total`에, 이관분은 이관 소멸 누계에 더합니다. 환불 대조(F-MIL-11)는 `refund_reason_id`가 있는 행의 건수와 `abs(amount)`의 합을 셉니다.

**정책 효과 집계(F-MIL-04).** 지급액과 대여·반납 적립 건수는 `EARN` 행을 `earn_side`로 나눠 셉니다. 사용액(환불 차감)은 달 단위면 `tenant_month_usage`를 더하고, 기간이 달 중간에서 끊기면 `USE`와 환불 행에서 셉니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `entry_type` | EARN | 적립 | 0.2 |
| `entry_type` | MIGRATE | 이관 | 0.2 |
| `entry_type` | MIGRATE_ADJUST | 이관 정정 | 0.2 |
| `entry_type` | USE | 사용 | 0.2 |
| `entry_type` | REFUND_RESTORE | 환불 복구 | 0.2 |
| `entry_type` | EXPIRE | 소멸 | 0.2 |
| `earn_side` | RENT | 대여 건(대여 시) | R-MIL-02 |
| `earn_side` | RETURN | 반납 건(반납 시) | R-MIL-02 |
| `expire_cause` | WITHDRAWAL | 탈퇴 확정 때 남은 잔액의 소멸 | F-MIL-09 2단계 |
| `expire_cause` | HOLD | 탈퇴 뒤 성공하지 못한 결제의 보류분 소멸 | F-MIL-07 2단계 |
| `expire_cause` | REFUND | 탈퇴한 이용자의 환불. 복구하지 않고 소멸로 기록 | F-MIL-07 E3 |

### 3.18 payment_mileage

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `payment_id` | varchar(40) | N | 없음 | 결제 번호. payment가 발급 | F-MIL-07·08 |
| `user_id` | varchar(40) | N | 없음 | 회원 번호 | F-MIL-07·08 |
| `tenant_id` | varchar(3) | N | 없음 | 결제 지자체 번호 | F-MIL-07·08 |
| `latest_seq` | bigint | N | 없음 | 반영한 가장 큰 요청 차수 | F-MIL-07 |
| `is_closed` | boolean | N | false | 결제가 끝났는지. 참이면 어떤 차수의 보류도 받지 않음(해제 기록) | F-MIL-07·08 |
| `pay_result` | varchar(10) | Y | 없음 | 결제 결과 | F-MIL-07·08 |
| `final_seq` | bigint | Y | 없음 | 결제 성공에 담긴 마일리지 마지막 차수 | F-MIL-07·08 |
| `closed_by` | varchar(10) | Y | 없음 | 무엇으로 끝났는지 | F-MIL-07·08 |
| `closed_at` | timestamptz | Y | 없음 | payment의 결제 종료 시각(응답에 없으면 반영 시각) | F-MIL-07·08 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_payment_mileage` | `payment_id` | 결제당 한 행 | D-MIL-06 |
| CHECK | `ck_pmil_tenant` | `tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |
| CHECK | `ck_pmil_closed` | `latest_seq >= 0 AND ((NOT is_closed AND pay_result IS NULL AND final_seq IS NULL AND closed_by IS NULL AND closed_at IS NULL) OR (is_closed AND pay_result IS NOT NULL AND pay_result IN ('SUCCESS','FAILED','CANCELED','EXPIRED','NOT_FOUND') AND closed_by IS NOT NULL AND closed_by IN ('EVENT','RECONCILE') AND closed_at IS NOT NULL AND (final_seq IS NULL OR pay_result = 'SUCCESS')))` | 끝난 결제에만 결과가 있음. 마지막 차수는 성공에만 | D-MIL-23 |

**차수를 가리는 방법.** 보류 호출은 `INSERT … ON CONFLICT (payment_id) DO NOTHING` 뒤에 회원 계정 행을 잡고 `UPDATE … SET latest_seq = :차수 WHERE payment_id = ? AND NOT is_closed AND latest_seq < :차수`를 합니다. 1행이면 앞 차수의 보류를 풀고 새 `payment_hold`를 넣습니다. 0행이면 끝난 결제는 거절(E2), 같은 차수는 `payment_hold`의 처음 결과, 작은 차수는 거절입니다.

**끝내는 방법.** 결제 종료 이벤트와 자동 대사 모두 `UPDATE … SET is_closed = true, … WHERE payment_id = ? AND NOT is_closed`가 1행일 때만 보류를 확정하거나 풉니다. 두 pod, 이벤트와 대사가 겹쳐도 한 번입니다. 보류 호출보다 결제 종료가 먼저 오면 행을 끝난 상태로 만들어 늦은 보류를 막습니다. 마일리지 마지막 차수가 없는 결제 종료는 보류를 요청한 적이 없는 결제라 행을 만들지 않습니다(Payment D-PAY-18).

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `pay_result` | SUCCESS | 결제 성공 | F-MIL-07 1단계 |
| `pay_result` | FAILED | 결제 실패 | F-MIL-07 2단계 |
| `pay_result` | CANCELED | 사용자 취소 | F-MIL-07 2단계 |
| `pay_result` | EXPIRED | 만료 | F-MIL-07 2단계 |
| `pay_result` | NOT_FOUND | payment가 그 결제를 '없음'으로 답함 | F-MIL-08 3단계 |
| `closed_by` | EVENT | 결제 종료(EV-PAY-01) | F-MIL-07 |
| `closed_by` | RECONCILE | 자동 대사 | F-MIL-08 |

### 3.19 payment_hold

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `payment_id` | varchar(40) | N | 없음 | 결제 번호 | F-MIL-07·08 |
| `request_seq` | bigint | N | 없음 | 요청 차수. payment가 올림 | F-MIL-07 |
| `user_id` | varchar(40) | N | 없음 | 회원 번호 | F-MIL-07·08·09 |
| `tenant_id` | varchar(3) | N | 없음 | 결제 지자체 번호. 대사를 지자체별로 번갈아 고르는 기준 | F-MIL-07·08 |
| `amount` | integer | N | 없음 | 요청한 마일리지 금액(P) | F-MIL-07·08 |
| `migrated_amount` | integer | N | 없음 | 이관분 보류액(P). 이관 가용 잔액에서 먼저 | F-MIL-07·08 |
| `earned_amount` | integer | N | 없음 | 적립분 보류액(P). 부족분 | F-MIL-07·08 |
| `status` | varchar(10) | N | 없음 | 보류 상태 | F-MIL-07·08 |
| `reject_reason` | varchar(16) | Y | 없음 | 보류를 거절한 사유 | F-MIL-07 |
| `close_cause` | varchar(20) | Y | 없음 | 확정하거나 푼 원인 | F-MIL-07·08 |
| `held_at` | timestamptz | Y | 없음 | 보류 시각 | F-MIL-07·08 |
| `closed_at` | timestamptz | Y | 없음 | 확정하거나 푼 시각 | F-MIL-07·08 |
| `check_count` | integer | N | 0 | payment에 물어 확인한 횟수 | F-MIL-08 |
| `next_check_at` | timestamptz | Y | 없음 | 다음 확인 시각. 보류 중일 때만. 처음은 보류 시각 + 5분 | F-MIL-08 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_payment_hold` | `payment_id, request_seq` | 같은 결제 번호·요청 차수는 한 건. 재호출에는 이 행의 결과를 다시 답함 | D-MIL-06 |
| FK | `fk_payment_hold_payment_mileage` | `payment_id → payment_mileage(payment_id)` | 결제 기록 없는 보류가 생기지 않음 | D-MIL-06 |
| UNIQUE | `uq_hold_active` | `(payment_id) WHERE status = 'HELD'` | 결제 하나에 보류 중은 하나. 이중 보류를 막음 | NF-MIL-04 |
| CHECK | `ck_hold_tenant` | `tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |
| CHECK | `ck_hold_amount` | `amount > 0 AND request_seq >= 0 AND check_count >= 0 AND migrated_amount >= 0 AND earned_amount >= 0 AND ((status = 'REJECTED' AND migrated_amount = 0 AND earned_amount = 0) OR (status <> 'REJECTED' AND migrated_amount + earned_amount = amount))` | 이관분과 적립분의 합이 보류 금액. 거절한 요청에는 분담이 없음 | D-MIL-28 |
| CHECK | `ck_hold_status` | `(status = 'HELD' AND held_at IS NOT NULL AND next_check_at IS NOT NULL AND closed_at IS NULL AND close_cause IS NULL AND reject_reason IS NULL) OR (status = 'CONFIRMED' AND held_at IS NOT NULL AND closed_at IS NOT NULL AND close_cause IS NOT NULL AND close_cause = 'PAY_SUCCESS' AND next_check_at IS NULL AND reject_reason IS NULL) OR (status = 'RELEASED' AND held_at IS NOT NULL AND closed_at IS NOT NULL AND close_cause IS NOT NULL AND close_cause IN ('PAY_NOT_COMPLETED','SUPERSEDED','EARLIER_SEQ','EXPIRED_WITHDRAWN') AND next_check_at IS NULL AND reject_reason IS NULL) OR (status = 'REJECTED' AND reject_reason IS NOT NULL AND reject_reason IN ('INSUFFICIENT','WITHDRAWN') AND held_at IS NULL AND closed_at IS NULL AND close_cause IS NULL AND next_check_at IS NULL)` | 상태마다 있어야 할 시각과 원인이 맞음 | 0.3 |
| INDEX | `ix_hold_check` | `(tenant_id, next_check_at) WHERE status = 'HELD'` | 다음 확인 시각이 된 보류를 지자체별로 찾기(1분마다) | D-MIL-23 |
| INDEX | `ix_hold_user` | `(user_id) WHERE status = 'HELD'` | 탈퇴 확정 때 그 회원의 보류 중 결제 찾기 | F-MIL-09 2단계 |

상태는 `UPDATE … WHERE payment_id = ? AND request_seq = ? AND status = 'HELD'`로만 바꿉니다. 보류할 때는 회원 계정 행에서 `held_migrated`, `held_earned`를 올리고, 확정하면 잔액과 보류액을 함께 내리며 원장에 사용 행을 넣습니다. 풀면 보류액만 내립니다. 탈퇴 뒤에 풀면 잔액도 함께 내리고 원장에 소멸 행을 넣습니다.

**자동 대사(F-MIL-08).** `ix_hold_check`로 지자체마다 다음 확인 시각이 된 건을 나눠 읽어 최대 100건(안)을 payment에 한 번에 묻습니다. 두 pod가 같은 건을 물어도 `payment_mileage`의 조건을 건 갱신 때문에 한 번만 끝납니다. 결제 대기·승인 중·무응답이면 `UPDATE … SET check_count = check_count + 1, next_check_at = :다음 시각 WHERE … AND status = 'HELD' AND check_count = :읽은 값`으로 미룹니다. 스케줄은 ShedLock으로 한 pod만 실행하고, 이 조건은 잠금이 풀린 뒤 다시 돌 때를 위해 둡니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `status` | HELD | 보류 중 | 0.3 |
| `status` | CONFIRMED | 사용 확정 | 0.3 |
| `status` | RELEASED | 해제 | 0.3 |
| `status` | REJECTED | 보류하지 못한 요청. 0.3의 상태는 아니고 같은 차수의 재호출에 같은 답을 주려고 남김 | F-MIL-07 E1 |
| `reject_reason` | INSUFFICIENT | 사용 가능 잔액 부족 | F-MIL-07 E1 |
| `reject_reason` | WITHDRAWN | 탈퇴한 이용자 | D-MIL-08 |
| `close_cause` | PAY_SUCCESS | 결제 성공 | F-MIL-07 1단계 |
| `close_cause` | PAY_NOT_COMPLETED | 결제 실패·사용자 취소·만료·없음 | F-MIL-07 2단계, F-MIL-08 3단계 |
| `close_cause` | SUPERSEDED | 더 큰 차수의 보류 요청으로 되돌림 | F-MIL-07 제공 범위 |
| `close_cause` | EARLIER_SEQ | 결제는 성공했으나 마지막 차수보다 앞선 차수의 보류 | D-MIL-23 |
| `close_cause` | EXPIRED_WITHDRAWN | 탈퇴 뒤 성공하지 못한 결제. 복구하지 않고 소멸 | F-MIL-07 2단계 |

### 3.20 refund_reconcile

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `tenant_id` | varchar(3) | N | 없음 | 결제 지자체 번호 | F-MIL-11 |
| `target_date` | date | N | 없음 | 환불 완료 날짜(KST) | F-MIL-11 |
| `status` | varchar(10) | N | 'PENDING' | 대조 상태 | F-MIL-11 |
| `payment_count` | integer | Y | 없음 | payment가 답한 환불 건수(마일리지 복구액 1P 이상) | F-MIL-11 |
| `payment_sum` | bigint | Y | 없음 | payment가 답한 마일리지 복구액 합계(P) | F-MIL-11 |
| `local_count` | integer | Y | 없음 | mileage의 환불 복구 건수(소멸로 남긴 것 포함) | F-MIL-11 |
| `local_sum` | bigint | Y | 없음 | mileage의 복구액 합계(P) | F-MIL-11 |
| `filled_count` | integer | N | 0 | 대조로 채운 건수 | F-MIL-11 |
| `retry_at` | timestamptz | Y | 없음 | payment가 응답하지 않아 다시 물을 시각 | F-MIL-11 |
| `delay_alerted_at` | timestamptz | Y | 없음 | 대조가 1시간 넘게 끝나지 않아 지연 운영 경보를 요청한 시각 | F-MIL-11 |
| `alerted_at` | timestamptz | Y | 없음 | 풀리지 않는 차이로 운영 경보를 요청한 시각 | F-MIL-11 |
| `completed_at` | timestamptz | Y | 없음 | 대조를 끝낸 시각 | F-MIL-11 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_refund_reconcile` | `tenant_id, target_date` | 지자체·날짜에 한 행 | D-MIL-22 |
| CHECK | `ck_rrec_tenant` | `tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |
| CHECK | `ck_rrec_status` | `filled_count >= 0 AND ((status = 'PENDING' AND completed_at IS NULL AND alerted_at IS NULL) OR (status = 'DONE' AND completed_at IS NOT NULL AND alerted_at IS NULL AND payment_count IS NOT NULL AND local_count IS NOT NULL AND payment_count = local_count AND payment_sum IS NOT NULL AND local_sum IS NOT NULL AND payment_sum = local_sum) OR (status = 'MISMATCH' AND completed_at IS NULL AND alerted_at IS NOT NULL))` | 건수와 합계가 모두 맞아야 끝남. 풀리지 않는 차이에는 경보 시각이 있음 | D-MIL-22 |
| INDEX | `ix_rrec_open` | `(target_date) WHERE status = 'PENDING'` | 끝내지 못한 지자체·날짜를 다시 대조 | F-MIL-11 E1 |

빠진 환불은 `uq_ledger_refund` 때문에 한 번만 들어가므로 두 pod가 같은 지자체·날짜를 함께 처리해도 결과가 같습니다. `UPDATE … SET status = 'MISMATCH', alerted_at = now() WHERE … AND status = 'PENDING'`이 1행일 때만 불일치 EV-COM-01을, `UPDATE … SET delay_alerted_at = now() WHERE … AND status = 'PENDING' AND delay_alerted_at IS NULL AND created_at <= :cutoff`가 1행일 때만 지연 EV-COM-01을 아웃박스에 넣습니다(D-MIL-48).

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `status` | PENDING | 대조 전이거나 끝내지 못함 | F-MIL-11 E1 |
| `status` | DONE | 대조 완료 | F-MIL-11 2단계 |
| `status` | MISMATCH | 채운 뒤에도 다름. 잔액을 바꾸지 않고 운영 경보 | F-MIL-11 E2 |

### 3.21 migration

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `migration_id` | varchar(40) | N | 없음 | 이관 내역 번호(저장 번호). mileage가 발급 | F-MIL-03·09·13 |
| `first_request_id` | varchar(40) | N | 없음 | 처음 저장한 반영 요청 번호 | F-MIL-13 |
| `user_id` | varchar(40) | N | 없음 | 모두타 회원 번호. 처음 연결한 값을 유지 | F-MIL-09·13 |
| `account_request_id` | varchar(40) | N | 없음 | 계정 요청 번호. integration이 준 값 | F-MIL-13 |
| `tenant_id` | varchar(3) | N | 없음 | 옮겨 온 지자체 번호. 중복 판단에는 쓰지 않음 | F-MIL-02·03·13 |
| `legacy_org_id` | varchar(40) | N | 없음 | 기존 기관 식별값(`legacyOrgId`) | F-MIL-13 |
| `source_system_id` | varchar(40) | N | 없음 | 기존 서비스명. 원천 시스템 식별값(`sourceSystemId`) | F-MIL-13 |
| `wallet_id` | varchar(80) | N | 없음 | 기존 지갑 번호. 기존 시스템의 값 | F-MIL-13 |
| `wallet_seq` | varchar(40) | N | '' | 발급 차수. 없으면 빈 문자열. '없음'끼리 같은 지갑으로 보려고 NULL을 쓰지 않음 | F-MIL-13 |
| `wallet_unit` | varchar(40) | N | 없음 | 단위. 환산 기준표에 등록된 값(D-MIL-46) | F-MIL-13 |
| `source_record_id` | varchar(80) | N | 없음 | 기존 서비스 포인트 기록 번호 | F-MIL-13 |
| `migration_ref` | varchar(40) | N | 없음 | 이관 번호. integration의 이관 작업 번호 | F-MIL-13 |
| `closure_ref` | varchar(40) | N | 없음 | 종료 확인 번호 | F-MIL-13 |
| `closure_confirmed_at` | timestamptz | N | 없음 | 종료 확인 시각 | F-MIL-13 |
| `source_version` | varchar(40) | N | 없음 | 최초 확정본의 판. 받은 문자열 그대로 | F-MIL-13 |
| `version_no` | bigint | N | 없음 | 최초 확정본 버전. 앞뒤를 비교하는 정수(안, 7장) | F-MIL-13 |
| `content_hash` | varchar(64) | N | 없음 | 받은 내용의 SHA-256. 같은 번호나 같은 지갑으로 다시 왔을 때 내용이 같은지 비교 | F-MIL-13 |
| `source_amount` | numeric(18,4) | N | 없음 | 원금. 기존 서비스의 종료 확정 잔액 | F-MIL-13 |
| `original_expiry` | varchar(200) | Y | 없음 | 원래 소멸 조건. 참고용으로만 보관 | F-MIL-13 |
| `conversion_rule` | varchar(20) | N | 없음 | 적용한 환산·반올림·소멸 기준의 버전 | F-MIL-13 |
| `initial_points` | integer | N | 없음 | 최초 환산 P | F-MIL-13 |
| `current_points` | integer | N | 없음 | 정정을 반영한 지금의 환산 P | F-MIL-13 |
| `applied_version` | bigint | N | 없음 | 현재 반영 확정본 버전 | F-MIL-13 |
| `received_version` | bigint | N | 없음 | 보류를 포함한 최신 접수 버전. 이보다 작거나 같은 새 정정은 거절 | F-MIL-13 |
| `status` | varchar(10) | N | 'AVAILABLE' | 이관 상태 | F-MIL-09·13 |
| `stored_at` | timestamptz | N | 없음 | 최초 저장 시각 | F-MIL-13 |
| `available_before` | bigint | N | 없음 | 최초 저장 직전의 사용 가능 잔액(P) | F-MIL-13 |
| `available_after` | bigint | N | 없음 | 최초 저장 직후의 사용 가능 잔액(P) | F-MIL-13 |
| `held_at_store` | bigint | N | 없음 | 최초 저장 당시의 결제 보류액(P) | F-MIL-13 |
| `adjusted_at` | timestamptz | Y | 없음 | 마지막 정정 반영 시각 | F-MIL-13 |
| `expired_amount` | bigint | N | 0 | 이 기록 몫으로 소멸한 이관분(P). 그 회원의 가용 반영 이관 기록들의 현재 환산 P 비율로 나누고 1P 미만은 가장 최근에 저장한 기록에 붙임(D-MIL-43) | F-MIL-09 |
| `expired_at` | timestamptz | Y | 없음 | 탈퇴 소멸로 바뀐 시각 | F-MIL-09 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_migration` | `migration_id` | 이관 내역 하나 | D-MIL-26 |
| UNIQUE | `uq_mig_first_request` | `(first_request_id)` | 반영 요청 번호 하나가 이관 내역 둘을 만들지 않음 | D-MIL-26 |
| UNIQUE | `uq_mig_origin` | `(legacy_org_id, source_system_id, wallet_id, wallet_seq, wallet_unit)` | 같은 기존 서비스 포인트 기록은 한 번만 저장. 반영 요청 번호가 달라도, 지자체 번호가 바뀌어도, 두 요청이 동시에 와도 한 건 | D-MIL-26, Integration R-ITG-05 |
| CHECK | `ck_mig_tenant` | `tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |
| CHECK | `ck_mig_source` | `legacy_org_id ~ '^[A-Z0-9_]{1,40}$' AND source_system_id ~ '^[A-Z0-9_]{1,40}$' AND wallet_id <> '' AND wallet_unit <> ''` | 기존 기관과 원천 시스템 식별값의 형식. 지갑 번호와 단위는 비지 않음 | D-MIL-26 |
| CHECK | `ck_mig_unit` | `conversion_rule <> 'V1' OR wallet_unit = 'POINT'` | 환산 기준표에 등록된 단위만 저장. 기준 버전 V1은 POINT 하나 | D-MIL-46 |
| CHECK | `ck_mig_points` | `source_amount >= 0 AND initial_points >= 0 AND current_points >= 0 AND (conversion_rule <> 'V1' OR initial_points = trunc(source_amount)) AND available_before >= 0 AND held_at_store >= 0 AND available_after = available_before + initial_points` | 1점 = 1P, 1P 미만 버림. 최초 저장 직후의 사용 가능 잔액은 직전 값에 환산 P를 더한 값 | D-MIL-27 |
| CHECK | `ck_mig_version` | `version_no >= 0 AND applied_version >= version_no AND received_version >= applied_version` | 반영 버전은 최초 버전보다 작지 않고 접수 버전보다 크지 않음 | D-MIL-30 |
| CHECK | `ck_mig_status` | `status IN ('AVAILABLE','EXPIRED') AND (status = 'EXPIRED') = (expired_at IS NOT NULL) AND expired_amount >= 0 AND (status = 'EXPIRED' OR expired_amount = 0)` | 탈퇴 소멸에만 소멸 시각과 소멸 몫이 있음 | 0.3 |
| INDEX | `ix_mig_user` | `(user_id, status)` | 회원의 이관 기록. 탈퇴 확정 때 가용 반영 건 찾기 | F-MIL-09 2단계 |
| INDEX | `ix_mig_tenant` | `(tenant_id, stored_at)` | 원 지자체의 이관 기록 | D-MIL-37 |

**한 번만 저장하는 방법.** 회원 계정 행을 잡고 탈퇴 여부를 다시 읽은 뒤 이 행, `migration_request`, 원장의 이관 행, 잔액, `migration_tenant_total`을 한 트랜잭션에 넣습니다. 같은 지갑의 두 요청이 서로 다른 회원 번호로 동시에 오면 계정 행 잠금으로는 줄이 서지 않으므로 `uq_mig_origin`이 막습니다. 진 쪽은 되돌린 뒤 저장된 행을 읽어 소유자와 내용이 같으면 연결하고 다르면 거절합니다(F-MIL-13 1단계).

최초 응답값(`initial_points`, `available_before`, `available_after`, `held_at_store`, `stored_at`)은 고치지 않습니다. 정정은 `current_points`, `applied_version`, `received_version`, `adjusted_at`만 바꿉니다. 환산 0P도 행은 남깁니다(E3). 이때 원장 행과 잔액 변경은 없습니다.

**버전 역전을 막는 방법.** 새 정정은 `UPDATE … SET received_version = :버전 WHERE migration_id = ? AND received_version < :버전`이 1행일 때만 접수합니다. 0행이면 이전 버전이거나 같은 버전입니다(F-MIL-13 3단계).

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `status` | AVAILABLE | 가용 반영 | 0.3 |
| `status` | EXPIRED | 탈퇴 소멸 | 0.3 |
| `conversion_rule` | V1 | 1점 = 1P, 1P 미만 버림, 무기한(탈퇴 시에만 소멸). 받는 단위는 `POINT` 하나 | D-MIL-27·46 |
| `wallet_unit` | POINT | 기존 서비스 포인트. 1포인트 = 1P | D-MIL-46 |

### 3.22 migration_request

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `request_id` | varchar(40) | N | 없음 | 반영 요청 번호. integration이 발급 | F-MIL-13 |
| `tenant_id` | varchar(3) | N | 없음 | 요청에 담긴 원 지자체 번호. 저장 결과 조회의 확인 기준 | F-MIL-13 |
| `user_id` | varchar(40) | N | 없음 | 요청에 담긴 회원 번호 | F-MIL-13 |
| `content_hash` | varchar(64) | N | 없음 | 받은 내용의 SHA-256 | F-MIL-13 |
| `outcome` | varchar(10) | N | 없음 | 요청을 어떻게 끝냈는지 | F-MIL-13 |
| `migration_id` | varchar(40) | Y | 없음 | 저장했거나 연결한 이관 내역 번호 | F-MIL-13 |
| `reject_reason` | varchar(20) | Y | 없음 | 최종 거절 사유 | F-MIL-13 |
| `decided_at` | timestamptz | N | 없음 | 결과를 확정한 시각 | F-MIL-13 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_migration_request` | `request_id` | 같은 반영 요청 번호는 한 건. 재전송에는 이 행의 결과를 답함 | D-MIL-26 |
| FK | `fk_migration_request_migration` | `migration_id → migration(migration_id)` | 없는 이관 내역에 연결되지 않음 | D-MIL-26 |
| UNIQUE | `uq_mreq_stored` | `(migration_id) WHERE outcome = 'STORED'` | 이관 내역 하나에 처음 저장한 요청은 하나 | D-MIL-26 |
| CHECK | `ck_mreq_tenant` | `tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |
| CHECK | `ck_mreq_outcome` | `(outcome IN ('STORED','LINKED') AND migration_id IS NOT NULL AND reject_reason IS NULL) OR (outcome = 'REJECTED' AND migration_id IS NULL AND reject_reason IS NOT NULL AND reject_reason IN ('WITHDRAWN','ORIGIN_CONFLICT'))` | 저장·연결에는 이관 내역 번호가, 거절에는 사유가 있음. 거절한 요청은 남의 이관 내역을 가리키지 않음 | D-MIL-42 |
| INDEX | `ix_mreq_migration` | `(migration_id) WHERE migration_id IS NOT NULL` | 이관 내역에 연결된 요청 번호 찾기 | D-MIL-26 |

저장 결과 조회(D-MIL-37)는 이 표를 반영 요청 번호와 원 지자체 번호로 읽기만 합니다. 행이 없으면 `없음`입니다. 같은 번호에 다른 내용이 온 충돌과 입력 오류(없는 단위, 음수 금액)는 행을 만들거나 바꾸지 않으므로 조회 결과가 달라지지 않습니다(D-MIL-42). 이관 저장은 한 트랜잭션으로 끝나 '처리 중'으로 남는 행이 없습니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `outcome` | STORED | 저장함. 최초 저장 번호와 당시 값을 답함 | F-MIL-13 2단계 |
| `outcome` | LINKED | 같은 기존 서비스 포인트 기록이라 처음 건에 연결함. 처음 건과 같은 결과를 답함 | F-MIL-13 1단계, D-MIL-42 |
| `outcome` | REJECTED | 최종 거절 | F-MIL-13 E1·E2 |
| `reject_reason` | WITHDRAWN | 탈퇴 확정된 회원 | F-MIL-13 E1 |
| `reject_reason` | ORIGIN_CONFLICT | 같은 기존 서비스 포인트 기록인데 소유자나 내용이 다름 | F-MIL-13 E2 |

### 3.23 migration_adjustment

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `request_id` | varchar(40) | N | 없음 | 정정 요청 번호. integration이 발급 | F-MIL-13 |
| `adjustment_id` | varchar(40) | N | 없음 | 정정 번호. mileage가 발급 | F-MIL-03·13 |
| `migration_id` | varchar(40) | N | 없음 | 이관 내역 번호 | F-MIL-13 |
| `user_id` | varchar(40) | N | 없음 | 회원 번호. 이관 기록의 소유자 | F-MIL-09·13 |
| `tenant_id` | varchar(3) | N | 없음 | 요청에 담긴 원 지자체 번호 | F-MIL-13 |
| `version_no` | bigint | N | 없음 | 확정본 버전 | F-MIL-13 |
| `source_version` | varchar(40) | N | 없음 | 정정 자료의 판. 받은 문자열 그대로 | F-MIL-13 |
| `final_amount` | numeric(18,4) | N | 없음 | 원본의 정정 후 최종 잔액. 차액으로 받지 않음 | F-MIL-13 |
| `wallet_unit` | varchar(40) | N | 없음 | 단위. 환산 기준표에 등록된 값(D-MIL-46) | F-MIL-13 |
| `reason` | varchar(300) | Y | 없음 | 정정 사유 | F-MIL-13 |
| `content_hash` | varchar(64) | N | 없음 | 받은 내용의 SHA-256 | F-MIL-13 |
| `outcome` | varchar(10) | N | 없음 | 정정 결과 | F-MIL-09·13 |
| `reject_reason` | varchar(20) | Y | 없음 | 거절 사유 | F-MIL-09·13 |
| `linked_request_id` | varchar(40) | Y | 없음 | 보류 중인 건과 버전·내용이 같아 연결한 정정 요청 번호 | F-MIL-13 |
| `points_before` | integer | Y | 없음 | 정정 전 환산 P | F-MIL-13 |
| `points_after` | integer | Y | 없음 | 정정 후 환산 P | F-MIL-13 |
| `diff_points` | integer | Y | 없음 | 반영 차액(P). 반영했을 때만 | F-MIL-13 |
| `available_before` | bigint | Y | 없음 | 정정 당시 직전의 사용 가능 잔액(P) | F-MIL-13 |
| `available_after` | bigint | Y | 없음 | 정정 당시 직후의 사용 가능 잔액(P) | F-MIL-13 |
| `migrated_available` | bigint | Y | 없음 | 마지막 심사 때 차감할 수 있던 이관 가용 잔액(P). 결제 보류 중인 이관분 제외 | F-MIL-13 |
| `held_amount` | bigint | Y | 없음 | 마지막 심사 때의 결제 보류액(P) | F-MIL-13 |
| `received_at` | timestamptz | N | 없음 | 처음 받은 시각 | F-MIL-13 |
| `review_count` | integer | N | 0 | 잔액 부족 보류를 다시 심사한 횟수 | F-MIL-13 |
| `decided_at` | timestamptz | Y | 없음 | 반영이나 거절을 확정한 시각(최초 정정 시각) | F-MIL-09·13 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_migration_adjustment` | `request_id` | 같은 정정 요청 번호는 한 건 | D-MIL-30 |
| FK | `fk_migration_adjustment_migration` | `migration_id → migration(migration_id)` | 없는 이관 내역은 정정하지 못함 | D-MIL-30 |
| FK | `fk_migration_adjustment_migration_adjustment` | `linked_request_id → migration_adjustment(request_id)` | 연결한 처음 요청이 있음 | D-MIL-42 |
| UNIQUE | `uq_madj_id` | `(adjustment_id)` | 정정 번호가 겹치지 않음 | D-MIL-30 |
| UNIQUE | `uq_madj_version` | `(migration_id, version_no) WHERE outcome IN ('APPLIED','HELD')` | 이관 내역의 한 버전에 반영하거나 보류한 정정은 하나. 같은 버전에 다른 내용이 들어가지 않음 | D-MIL-30 |
| CHECK | `ck_madj_tenant` | `tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |
| CHECK | `ck_madj_outcome` | `version_no > 0 AND final_amount >= 0 AND review_count >= 0 AND ((outcome = 'APPLIED' AND linked_request_id IS NULL AND reject_reason IS NULL AND decided_at IS NOT NULL AND points_before IS NOT NULL AND points_after IS NOT NULL AND diff_points IS NOT NULL AND diff_points = points_after - points_before AND available_before IS NOT NULL AND available_after IS NOT NULL AND available_after = available_before + diff_points AND held_amount IS NOT NULL) OR (outcome = 'HELD' AND linked_request_id IS NULL AND reject_reason IS NULL AND decided_at IS NULL AND diff_points IS NULL AND points_before IS NOT NULL AND points_after IS NOT NULL AND points_after < points_before AND migrated_available IS NOT NULL AND migrated_available < points_before - points_after AND held_amount IS NOT NULL) OR (outcome = 'LINKED' AND linked_request_id IS NOT NULL AND reject_reason IS NULL AND diff_points IS NULL) OR (outcome = 'REJECTED' AND linked_request_id IS NULL AND reject_reason IS NOT NULL AND reject_reason IN ('WITHDRAWN','STALE_VERSION','VERSION_CONFLICT') AND decided_at IS NOT NULL AND diff_points IS NULL))` | 반영에는 전후 값과 차액이, 보류에는 부족한 잔액이, 거절에는 사유가 있음. 보류는 감액일 때만 | D-MIL-30·40 |
| INDEX | `ix_madj_held` | `(user_id) WHERE outcome = 'HELD'` | 탈퇴 확정 때 그 회원의 잔액 부족 보류를 거절로 끝내기 | D-MIL-40 |
| INDEX | `ix_madj_migration` | `(migration_id, version_no)` | 이관 내역의 정정 이력 | D-MIL-30 |

이관 내역 번호로 `migration.user_id`를 잠금 없이 읽고, 그 회원 계정 행을 `SELECT … FOR UPDATE`로 잡은 뒤 `migration` 행을 `SELECT … FOR UPDATE`로 잡아 소유자, 반영 버전, 환산 P를 다시 읽습니다(F-MIL-13 3단계). 소유자는 저장한 뒤 바뀌지 않습니다. 이관 내역이 없으면 잠그지 않고 E2로 거절합니다. 보류의 재심사와 확정은 `UPDATE … WHERE request_id = ? AND outcome = 'HELD'`로 합니다. 탈퇴 확정은 `ix_madj_held`로 그 회원의 보류를 찾아 같은 트랜잭션에서 `REJECTED`·`WITHDRAWN`으로 바꿉니다(F-MIL-09 3단계). 주기 작업은 없습니다.

더 큰 버전이 접수된 뒤 오래된 보류를 같은 번호로 다시 요청하면 `STALE_VERSION`으로 끝냅니다. 같은 번호에 다른 내용이 오면 행을 바꾸지 않고 거절만 합니다.

저장 결과 조회는 정정 요청 번호로 이 표를 읽습니다. `APPLIED`와 `REJECTED`는 확정 결과, `HELD`는 보류, `LINKED`는 연결한 건의 결과, 행이 없으면 `없음`입니다(D-MIL-37·42).

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `outcome` | APPLIED | 정정 완료(차액 0P 포함) | F-MIL-13 3단계 |
| `outcome` | HELD | 잔액 부족 · 관리자 확인 필요. 같은 번호·내용으로 다시 오면 재심사 | F-MIL-13 E5 |
| `outcome` | LINKED | 보류 중인 정정과 버전·내용이 같은 다른 번호. 연결한 건의 지금 결과를 답함 | F-MIL-13 3단계, D-MIL-42 |
| `outcome` | REJECTED | 거절·종료 | F-MIL-13 E1·E2 |
| `reject_reason` | WITHDRAWN | 탈퇴 확정. 새 요청, 재심사, 탈퇴 확정 때 남아 있던 보류 | D-MIL-40 |
| `reject_reason` | STALE_VERSION | 보류를 포함한 최신 접수 버전보다 오래된 버전 | D-MIL-30 |
| `reject_reason` | VERSION_CONFLICT | 같은 버전에 다른 내용 | D-MIL-30 |

### 3.24 migration_tenant_total

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `tenant_id` | varchar(3) | N | 없음 | 옮겨 온 지자체 번호 | F-MIL-02·09·13 |
| `migrated_total` | bigint | N | 0 | 이관 가용 누적액(P). 저장에서 더하고 정정 차액을 반영 | F-MIL-02·13 |
| `expired_total` | bigint | N | 0 | 이관 소멸 총액(P). 회계연도 남은 예산에 더하지 않음 | F-MIL-02·07·09 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_migration_tenant_total` | `tenant_id` | 지자체당 한 행 | D-MIL-27 |
| CHECK | `ck_mtot_tenant` | `tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |
| CHECK | `ck_mtot_amount` | `migrated_total >= 0 AND expired_total >= 0` | 누계가 음수가 되지 않음 | D-MIL-28 |

`INSERT … ON CONFLICT (tenant_id) DO UPDATE SET migrated_total = migration_tenant_total.migrated_total + EXCLUDED.migrated_total`처럼 더합니다. 이관 저장·정정·소멸의 원장 행과 같은 트랜잭션입니다. 월 예산, 회계연도 남은 예산과 섞지 않습니다(D-MIL-27·28).

## 4. 다른 서비스의 사본

| 사본 테이블 | 원본 서비스·ID | 수신 이벤트·초기 조회 | 버전 컬럼과 비교 범위 | 누락 대조 기능 |
|---|---|---|---|---|
| `tenant_snapshot` | tenant · 지자체 번호 | EV-TNT-02 지자체 상태 변경. 사본에 없는 지자체의 마일리지 정책을 받으면 그 지자체만 Tenant F-TNT-14로 한 번 조회 | 예정은 `latest_change_no`, 현재 상태는 `applied_no`. 지자체마다 더 큰 값만 반영 | F-MIL-05 5단계. 하루 한 번 Tenant F-TNT-14(F-MIL-12와 같은 때) |
| `tenant_status_history` | tenant · 지자체 번호와 적용 번호 | EV-TNT-02의 적용 확정. 직전 적용 번호가 이어지지 않으면 Tenant F-TNT-18로 빠진 구간 조회 | `(tenant_id, applied_no)`가 PK. `tenant_snapshot.verified_applied_no`까지가 끊기지 않고 확인한 구간 | F-MIL-05 5단계, F-MIL-12 1단계(D-MIL-41) |
| `tenant_policy`, `station_target` | prediction · 정책 번호와 정책 순번 | EV-PRD-01 마일리지 정책 | `tenant_policy.last_policy_seq`. 지자체마다 더 큰 순번만 반영 | 없음. 정책은 유효 구간이 지나면 쓰지 않으므로 빠진 회차를 채우지 않음(D-MIL-25) |

아래 값은 사본 테이블 없이 받은 값을 그대로 저장합니다. 원본이 바뀌어도 맞추지 않습니다.

| 저장 위치 | 원본 서비스·ID | 받는 경로 |
|---|---|---|
| `rental_earn`의 대여 번호, 시각, 대여소, 종료 사유, 표시 | rental · 대여 번호 | EV-RNT-03 대여 종료, 빠진 건은 Rent F-RNT-32 날짜별 대여 집계 조회(F-MIL-12) |
| `payment_mileage`, `payment_hold`의 결제 번호, 요청 차수, 결제 결과, 마지막 차수 | payment · 결제 번호 | F-MIL-07 보류 호출, EV-PAY-01 결제 종료, Payment F-PAY-08(F-MIL-08) |
| `mileage_ledger`의 `refund_reason_id`, `refund_completed_at`, 복구액 | payment · 환불 사유 번호 | EV-PAY-02 환불 완료, 빠진 건은 Payment F-PAY-09(F-MIL-11) |
| `mileage_account.is_withdrawn`, `withdrawn_at` | account · 회원 번호 | EV-ACC-04 탈퇴 확정 |
| `migration`, `migration_request`, `migration_adjustment`의 받은 값 | integration · 반영 요청 번호, 정정 요청 번호, 기존 기관·원천 시스템·지갑 식별값 | F-MIL-13 호출 |
| `station_id`, `rent_station_id`, `return_station_id` | station · 대여소 번호 | EV-PRD-01, EV-RNT-03에 담겨 옴. 대여소 사본은 두지 않음 |

mileage가 다른 서비스에 주는 번호는 이관 내역 번호와 정정 번호입니다. integration이 `transfer_request`와 `wallet_correction.correction_id`에 40자로 저장합니다([Integration ERD](../integration/Integration_ERD.md)).

## 5. 공통 테이블

[공통 테이블 정의](../공통_API·DB규격.md#10-공통-테이블)를 참조합니다.

| 테이블 | 사용 여부 | 적용 업무 또는 대체 제약 |
|---|---|---|
| `outbox_event` | 사용 | EV-MIL-02(적립, 배정 실패, 소진)와 EV-COM-01. 업무 변경과 같은 트랜잭션에서 넣음. 한 번만 넣는 기준은 적립이 `rental_earn.is_notified`, 배정 실패가 `month_plan`의 `NO_BUDGET` 행 삽입, 소진이 `tenant_month_budget.exhaust_seq`, 운영 경보가 `refund_reconcile`·`earn_reconcile_tenant`의 상태 전환과 `refund_reconcile.delay_alerted_at` 갱신 |
| `processed_event` | 사용하지 않음 | 받는 이벤트 모두 업무 번호와 순번·상태로 중복과 순서를 가림(아래 표) |
| `idempotency_key` | 사용하지 않음 | 내부 호출은 업무 번호로 막음. 결제 보류는 `pk_payment_hold`(결제 번호 + 요청 차수), 이관 저장은 `pk_migration_request`와 `uq_mig_origin`, 정정은 `pk_migration_adjustment`와 `uq_madj_version`. 잔액 부족 보류처럼 다시 판정할 결과는 업무 테이블의 상태(`HELD`)로 둠(규격 3장 4번, 10장). 관리자의 기준·예산 저장은 읽은 값을 조건에 넣은 갱신으로 겹침을 막음 |

받는 이벤트의 중복과 순서 역전을 가리는 곳은 아래와 같습니다.

| 이벤트 | 중복을 가리는 것 | 순서 역전을 가리는 것 |
|---|---|---|
| EV-PRD-01 마일리지 정책 | `tenant_policy.last_policy_seq`보다 큰 순번만 반영. `uq_target_decision` | 같은 조건. 작은 순번은 버림 |
| EV-TNT-02 지자체 상태 변경 | 예정은 `latest_change_no`, 적용 확정은 `applied_no` 비교. 이력은 `pk_tenant_status_history` | 늦은 적용 확정은 이력만 채우고 현재 상태를 되돌리지 않음. 빠진 구간은 `verified_applied_no`로 감지 |
| EV-RNT-03 대여 종료 | `pk_rental_earn`과 `first_received_at`·`is_correction_applied` 조건. 적립은 `uq_ledger_earn` | 정정이 최초보다 먼저 와도 정정 값으로 한 번만 판정(F-MIL-06 1단계). `user_id`가 NULL인 행은 정정이 와도 다시 판정하지 않음(3.12, D-MIL-50) |
| EV-PAY-01 결제 종료 | `payment_mileage.is_closed` 조건을 건 갱신. 사용은 `uq_ledger_use` | 보류 호출보다 먼저 오면 끝난 결제로 먼저 기록해 늦은 보류를 거절. 보류의 앞뒤는 `latest_seq`와 마지막 차수 |
| EV-PAY-02 환불 완료 | `uq_ledger_refund`(환불 사유 번호) | 환불끼리는 순서와 무관. 탈퇴 확정과의 앞뒤는 회원 계정 행 잠금과 `is_withdrawn`. 원 결제의 `USE` 원장이 아직 없으면 확정하지 않고 예외로 재시도에 넘겨 `EV-PAY-01` 확정 뒤 분담을 계산 |
| EV-ACC-04 탈퇴 확정 | `mileage_account.is_withdrawn` 조건을 건 갱신. `uq_ledger_withdrawal` | 이관 저장·정정과는 회원 계정 행 잠금으로 줄 세움(D-MIL-36) |

## 6. 보존과 삭제

| 테이블 | 보존 시작점·기간 | 만료·탈퇴·철거 처리 | 근거 |
|---|---|---|---|
| `mileage_account`, `mileage_ledger` | 내역은 발생 시각부터 5년(안). 계정은 내역이 모두 지워질 때까지 | 탈퇴 확정 때 지우지 않고 잔액만 소멸. 회원 번호는 그대로 둠(개인 식별 정보는 account에만 있음). 탈퇴 표시는 늦은 적립·이관을 막는 데 계속 씀. 중앙 스키마라 지자체 철거와 무관 | D-MIL-08, NF-MIL-02 |
| `payment_mileage`, `payment_hold` | 결제가 끝난 시각부터 5년(안) | 끝난 결제의 종결 표시는 늦은 보류를 막는 데 씀 | 부록 B.1 |
| `rental_earn`, `earn_recheck` | 판정을 끝낸 시각부터 5년(안). 적립 대기는 처리될 때까지 | 중복 적립을 막는 기록이라 대조 기간보다 길게 둠. 지자체 철거 뒤에도 둠 | D-MIL-24·41 |
| `station_target` | 유효 구간의 끝부터 30일(안) | 그 뒤에 온 대여 종료는 판정 이력이 없어 0P. 적립 대기나 이력 확인 대기가 가리키는 구간은 처리될 때까지 둠 | 부록 B.3, D-MIL-17, F-MIL-12 1단계 |
| `tenant_policy`, `tenant_snapshot`, `tenant_status_history` | 계속 둠 | 지자체 번호는 다시 쓰지 않음. 운영 종료 뒤에도 적립 대조와 과거 구간 판정에 씀 | D-MIL-29·41 |
| `payout_rule`, `annual_budget`, `budget_change`, `month_plan`, `month_plan_tenant`, `tenant_month_budget`, `tenant_month_usage` | 회계연도 종료부터 5년(안) | 감사 기록. 지우지 않고 보관 기간 뒤 함께 삭제 | NF-MIL-05 |
| `migration`, `migration_request`, `migration_adjustment`, `migration_tenant_total` | 저장 시각부터 5년(안) | integration과 tenant가 철거 전 저장 결과 조회로 대조하므로(D-MIL-47) 그 지역의 철거 확인이 끝나기 전에는 지우지 않음. 이미 처리한 이관 권리를 다시 지급하지 않으려면 `uq_mig_origin`이 남아 있어야 하므로 탈퇴로 지우지 않음 | D-MIL-26·37 |
| `earn_reconcile_tenant`, `earn_reconcile_day`, `refund_reconcile` | 대조 완료부터 5년(안). `earn_reconcile_tenant`는 계속 둠 | `CLOSED` 행은 철거 전 확인의 증빙 | D-MIL-34 |
| `outbox_event` | 공통 규격 10장 | 공통 규격 10장 | 규격 10장 |

## 7. 미정

| 질문 | 영향받는 테이블·계약 | 협의 대상 | 확정 시점 |
|---|---|---|---|
| 확정본 버전의 앞뒤를 비교할 값. integration은 정정 순서(`revision`, 정수, 최초 0)와 판 문자열(`source_version`)을 따로 가짐. 비교는 정수(`version_no`)로, 판 문자열은 그대로 보관하는 것으로 잡음 | `migration.version_no`·`source_version`, `migration_adjustment` | 환우(integration) | API 명세서 작성 때 |
| 기존 지갑 번호와 기존 서비스 포인트 기록 번호의 최대 길이. integration은 `text`로 저장함. 유일 제약에 쓰는 값이라 80자로 잡음. 발급 차수는 없으면 빈 문자열로 받음 | `migration.wallet_id`, `source_record_id`, `wallet_seq` | 환우(integration) | integration과 계약 대조 때 |
| 종료 확인 번호, 이관 번호, 계정 요청 번호, 원래 소멸 조건의 형식과 길이. 번호는 40자, 소멸 조건은 200자로 잡음 | `migration` | 환우(integration) | API 명세서 작성 때 |
| 적립 대상 판정에 쓸 tenant의 판정값. tenant의 7개 판정값에 mileage용이 없어 '대여 시작 가능'(활성에서만 예)을 받는 것으로 잡음 | `tenant_snapshot.is_earn_allowed`, `tenant_status_history` | 한일(tenant) | tenant API 명세서 작성 때 |
| 종료 사유의 코드 목록. rental이 EV-RNT-03에 담는 값 그대로 30자로 저장함. mileage는 '반납'만 구분하면 됨 | `rental_earn.end_reason`, `first_end_reason` | 규성(rental ERD) | rental ERD 작성 때 |
| Tenant F-TNT-18 실제 상태 변경 이력 제공의 호출자에 mileage를 넣고, 미완료 적립 대조가 끝날 때까지 이력을 유지하는지(기능명세서 5.2) | `tenant_status_history` | 한일(tenant) | tenant API 명세서 작성 때 |
| `station_target`의 건수가 큼(대여소 수 × 하루 144회 × 30일). 날짜 단위 분할과 '지급 안 함' 행을 줄이는 방법은 부하를 재 본 뒤 정함 | `station_target`, `ix_target_lookup` | 규성 | 구현 중 |
| 보존 기간 5년과 지우는 주기·실행 주체. billing·payment와 같은 값으로 잡음 | 6장 전체 | 규성, 인프라팀 | 구현 전 |
| 예상 건수의 실제 숫자 | 2장, 색인 | 기획·운영 | 이용 규모 가정이 정해질 때 |
