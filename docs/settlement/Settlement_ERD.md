# 정산(settlement) 서비스 ERD

- 서비스와 담당 · settlement(정산) / 규성
- 기준 · [정산 기능명세서](./Settlement_기능명세서.md) `fd5501d`에 D-SET-16~21과 F-SET-06을 더한 것 · F-SET-01~06, D-SET-01~21
- 배포와 소유 범위 · 중앙 / 스키마 `central_settlement` / DB 계정 `central_settlement_app`
- 실행용 정의 · [Settlement_ERD.sql](./Settlement_ERD.sql). 이 문서의 3장과 같은 정의에서 함께 만든 파일입니다

[공통 API·DB 규격](../공통_API·DB규격.md) 5·7·10장을 따릅니다. "(안)"은 작성자 제안값입니다. 업무 규칙과 흐름은 기능명세서의 번호로 가리키고 여기에 다시 쓰지 않습니다.

## 1. 전체 그림

테이블 8개를 세 묶음으로 봅니다.

| 묶음 | 테이블 | 다루는 기능 |
|---|---|---|
| 월 정산 | `monthly_settlement`, `monthly_item_total`, `monthly_tenant_list` | 조회(F-SET-01·02), 확정과 보류(F-SET-03), 빠진 지자체 찾기(F-SET-03) |
| 원장 | `collection_item`, `refund_item`, `pending_refund` | 수납 반영(F-SET-04), 환불 반영과 대기(F-SET-05), 빠진 항목 채우기(F-SET-03) |
| 이상 건과 대사 기록 | `anomaly_case`, `reconciliation_result` | 격리와 운영 알림(F-SET-04·05), ROOT의 이상 건 조회(F-SET-06), 지자체별 비교 결과(F-SET-03) |

```mermaid
erDiagram
    monthly_settlement ||--o{ monthly_item_total : "항목 종류별 내역"
    monthly_settlement ||--o{ collection_item : "수납이 속한 달"
    collection_item ||--o{ refund_item : "원 수납에 연결"
    monthly_settlement ||--o{ refund_item : "환불이 속한 달"
    monthly_settlement ||--o{ pending_refund : "대기 환불이 속한 달"
    monthly_settlement ||--o{ reconciliation_result : "비교한 월 정산"
    monthly_settlement {
        varchar tenant_id PK
        date settlement_month PK
        varchar status
    }
    monthly_item_total {
        varchar tenant_id PK, FK
        date settlement_month PK, FK
        varchar item_type PK
    }
    collection_item {
        varchar payment_item_id PK
        varchar tenant_id FK
        date settlement_month FK
    }
    refund_item {
        varchar refund_id PK
        varchar payment_item_id FK
        varchar payment_id FK
        varchar tenant_id FK
        varchar item_type FK
        date settlement_month FK
    }
    pending_refund {
        varchar refund_id PK
        varchar tenant_id FK
        date settlement_month FK
    }
    anomaly_case {
        bigint anomaly_id PK
    }
    reconciliation_result {
        varchar tenant_id PK, FK
        date settlement_month PK, FK
        date run_date PK
        varchar outcome
    }
    monthly_tenant_list {
        date settlement_month PK
    }
```

그림에는 PK, FK, 상태 컬럼만 넣었습니다. `anomaly_case`는 반영하지 못한 값을 담으므로 FK가 없습니다. `monthly_tenant_list`는 지자체가 아니라 달마다 한 행이고 거래가 없는 달에도 남기므로 FK가 없습니다. 결제 번호, 항목 번호, 환불 번호, 지자체 번호는 다른 서비스의 값이라 FK 없이 ID만 저장합니다(4장). `outbox_event`는 공통 테이블이라 그림에서 뺐습니다(5장).

## 2. 테이블 목록

| 테이블 | 뜻 | 기능명세서 0.2 데이터 | 스키마 | 예상 건수와 근거 |
|---|---|---|---|---|
| `monthly_settlement` | 지자체·정산월 하나의 정산 상태와 합계 | 월 정산 | `central_settlement` | 거래가 있는 지자체 수 × 달 수. 지자체 100곳이면 한 해 1,200행 |
| `monthly_item_total` | 지자체·정산월의 항목 종류별 합계 | 월 정산(항목 종류별 내역) | `central_settlement` | 월 정산 행 수 × 항목 종류 2 |
| `collection_item` | 반영한 수납 항목 하나 | 수납 항목 | `central_settlement` | 성공한 결제의 항목 수. 5년 보존 |
| `refund_item` | 반영한 환불 항목 하나. 원 수납 항목 하나에 연결됨 | 환불 항목(대기 아님) | `central_settlement` | 완료된 환불 수. 5년 보존 |
| `pending_refund` | 원 수납 항목보다 먼저 도착해 어떤 합계에도 넣지 않은 환불 | 환불 항목(대기) | `central_settlement` | 평소 0에 가까움. 원 수납이 오면 지움 |
| `anomaly_case` | 반영하지 않고 격리한 수납·환불 한 건 | 이상 건 | `central_settlement` | 평소 0. 생기면 ROOT가 확인 |
| `reconciliation_result` | 지자체·정산월을 payment와 비교한 그날의 결과 | 대사 결과 | `central_settlement` | 확정 전인 지자체·달 × 재확인한 날 수. 대부분 한 달에 한 행 |
| `monthly_tenant_list` | 빠진 지자체를 확인할 정산월과, 월 정산을 모두 만든 시각 | 지자체 목록 확인 | `central_settlement` | 끝난 달마다 한 행. 한 해 12행 |

실제 숫자는 이용 규모 가정이 정해지면 채웁니다(7장).

## 3. 테이블 정의

'쓰는 기능'의 번호는 아래 기능을 가리킵니다.

| 번호 | 기능 |
|---|---|
| F-SET-01 | 지자체 정산 내역 조회 |
| F-SET-02 | 중앙 지자체별 월 정산 조회 |
| F-SET-03 | 월 정산 확정 |
| F-SET-04 | 수납 반영 |
| F-SET-05 | 환불 반영 |

settlement가 발급하는 업무 번호는 없습니다. 결제 번호, 항목 번호, 환불 번호는 payment가 발급한 UUIDv7 36자이고 같은 `varchar(40)`으로 저장합니다([Payment ERD](../payment/Payment_ERD.md) 3.1~3.3). 정산월은 KST 그달 1일의 `date`로 저장합니다. 단건 금액은 `integer`, 달의 합계는 `bigint`입니다. 회원 번호는 어느 테이블에도 두지 않습니다(R-SET-04).

**pod 2개에서 중복을 막는 장치.** 네 가지를 씁니다. 표의 '보장할 동작' 칸에 어느 것인지 적었습니다.

1. 유일 제약. 수납은 항목 번호, 환불은 환불 번호가 PK입니다. 이벤트로 받은 것과 F-SET-03 월 정산 확정이 payment 항목 목록에서 채운 것이 같은 키를 쓰므로 어느 쪽이 먼저 와도 한 번만 반영됩니다(D-SET-10).
2. 조건을 건 갱신. 달의 합계는 `monthly_settlement` 한 행을 `status <> 'CLOSED'` 조건으로 바꾸고, 확정은 비교할 때 읽은 `revision`을 조건에 넣습니다. 바뀐 행이 1일 때만 다음 일을 합니다. 02:00 스케줄은 ShedLock으로 한 pod만 실행하지만, 두 pod에서 함께 돌아도 결과가 같도록 이 조건은 그대로 둡니다(공통 규격 10장 `shedlock`).
3. 원 결제 항목 단위의 트랜잭션 잠금. 수납 반영과 환불 반영이 같은 원 항목을 두고 엇갈리지 않게 합니다. 결제 하나에 항목이 여럿이면 모든 항목의 잠금을 먼저 잡습니다(3.3).
4. 확정한 달의 변경을 거절하는 트리거. 2번이 빠졌을 때의 방어선입니다(SQL 05절).

### 3.1 monthly_settlement

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `tenant_id` | varchar(3) | N | 없음 | 지자체 번호. 이벤트 본문의 값 | F-SET-01~05 |
| `settlement_month` | date | N | 없음 | 정산월. KST 그달 1일 | F-SET-01~05 |
| `status` | varchar(20) | N | 'OPEN' | 월 정산 상태 | F-SET-01~05 |
| `revision` | bigint | N | 0 | 반영 순번. 수납·환불·대기 환불이 이 달에 들어오거나 빠질 때마다 1씩 올림. 확정할 때 읽은 값과 비교 | F-SET-03·04·05 |
| `collect_count` | integer | N | 0 | 반영한 수납 항목 건수 | F-SET-01~05 |
| `collect_amount` | bigint | N | 0 | 수납 항목 금액 합계(원) | F-SET-01~05 |
| `collect_card_amount` | bigint | N | 0 | 카드 결제액 합계(원) | F-SET-01~05 |
| `collect_mileage_amount` | bigint | N | 0 | 마일리지 사용액 합계(P). 이관분과 적립분을 나누지 않음(Mileage D-MIL-28) | F-SET-01~05 |
| `refund_count` | integer | N | 0 | 반영한 환불 항목 건수. 대기 환불은 세지 않음 | F-SET-01~05 |
| `refund_amount` | bigint | N | 0 | 환불 금액 합계(원) | F-SET-01~05 |
| `refund_card_amount` | bigint | N | 0 | 카드 취소액 합계(원) | F-SET-01~05 |
| `refund_mileage_amount` | bigint | N | 0 | 마일리지 복구액 합계(P) | F-SET-01~05 |
| `pending_refund_count` | integer | N | 0 | 이 달의 대기 환불 건수. 0이어야 확정(D-SET-14) | F-SET-03·04·05 |
| `net_card_amount` | bigint | Y | 없음 | 순카드 결제액(원). 확정할 때 저장. 음수일 수 있음 | F-SET-01·02·03 |
| `net_mileage_amount` | bigint | Y | 없음 | 순마일리지 사용액(P). 확정할 때 저장. 음수일 수 있음 | F-SET-01·02·03 |
| `settlement_amount` | bigint | Y | 없음 | 월 정산액(원). 확정할 때 저장. 음수일 수 있음 | F-SET-01·02·03 |
| `hold_reason` | varchar(30) | Y | 없음 | 보류 사유. 보류일 때만 값이 있음 | F-SET-02·03 |
| `hold_detail` | jsonb | Y | 없음 | 보류의 내용(F-SET-03 5단계). `differences[]`(값이 다른 합계의 `field`·`settlementValue`·`paymentValue`), `items[]`(값이 다르거나 payment에 없는 항목의 `targetType`·`targetId`·`paymentItemId`·`amount`·`occurredAt`·`kind`, 100건(안)까지), `isTruncated`. API-SET-02가 그대로 줌(D-SET-20). 개인정보 없음 | F-SET-02·03 |
| `hold_started_at` | timestamptz | Y | 없음 | 보류 시작 시각. 처음 보류로 바뀐 때의 값을 유지하고, 확정 뒤에도 남겨 둠 | F-SET-02·03 |
| `closed_at` | timestamptz | Y | 없음 | 확정 시각 | F-SET-01·02·03 |
| `last_compared_at` | timestamptz | Y | 없음 | payment 월 합계와 마지막으로 비교한 시각 | F-SET-03 |
| `ops_alerted_at` | timestamptz | Y | 없음 | 7일 알림(EV-COM-01)을 보낸 시각. 지자체와 달마다 한 번만 보내는 표시 | F-SET-03 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_monthly_settlement` | `tenant_id, settlement_month` | 지자체·정산월마다 한 행. pod 2개가 같은 달의 첫 반영을 동시에 해도 한 행만 생김 | R-SET-03 |
| CHECK | `ck_mset_tenant` | `tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |
| CHECK | `ck_mset_month` | `EXTRACT(DAY FROM settlement_month) = 1` | 정산월은 그달 1일로만 저장 | D-SET-01 |
| CHECK | `ck_mset_status` | `status IN ('OPEN','HOLD','CLOSED')` | 허용된 상태만 저장 | 0.3 |
| CHECK | `ck_mset_collect` | `collect_count >= 0 AND collect_card_amount >= 0 AND collect_mileage_amount >= 0 AND collect_amount = collect_card_amount + collect_mileage_amount` | 수납 합계가 음수가 되지 않고 두 수단의 합과 같음 | R-SET-01, NF-SET-02 |
| CHECK | `ck_mset_refund` | `refund_count >= 0 AND refund_card_amount >= 0 AND refund_mileage_amount >= 0 AND refund_amount = refund_card_amount + refund_mileage_amount` | 환불 합계가 음수가 되지 않고 두 몫의 합과 같음. 환불이 수납보다 커도 됨(D-SET-03) | R-SET-01, NF-SET-02 |
| CHECK | `ck_mset_pending` | `revision >= 0 AND pending_refund_count >= 0 AND (status <> 'CLOSED' OR pending_refund_count = 0)` | 대기 환불이 남은 달은 확정하지 못함 | R-SET-03, D-SET-14 |
| CHECK | `ck_mset_closed` | `(status = 'CLOSED') = (closed_at IS NOT NULL) AND (status = 'CLOSED') = (settlement_amount IS NOT NULL) AND (net_card_amount IS NULL) = (settlement_amount IS NULL) AND (net_mileage_amount IS NULL) = (settlement_amount IS NULL)` | 확정일 때만 확정 시각과 세 금액이 있음 | 0.3, D-SET-04 |
| CHECK | `ck_mset_net` | `settlement_amount IS NULL OR (net_card_amount = collect_card_amount - refund_card_amount AND net_mileage_amount = collect_mileage_amount - refund_mileage_amount AND settlement_amount = net_card_amount + net_mileage_amount)` | 확정한 세 금액이 산식과 같음. 오차 0원 | R-SET-01, D-SET-02, NF-SET-02 |
| CHECK | `ck_mset_hold` | `(status = 'HOLD') = (hold_reason IS NOT NULL) AND (hold_reason IS NULL OR hold_reason IN ('MISMATCH','PENDING_REFUND','NO_RESPONSE','NO_TENANT_LIST')) AND (status <> 'HOLD' OR hold_started_at IS NOT NULL) AND (status <> 'OPEN' OR hold_started_at IS NULL) AND (hold_detail IS NULL OR status = 'HOLD')` | 보류일 때만 사유가 있고 보류 시작 시각이 비지 않음. 집계 중으로 되돌아가지 않음 | 0.3, D-SET-05 |
| INDEX | `ix_mset_month` | `(settlement_month, status)` | 중앙의 지자체별 월 목록과 상태별 합계(F-SET-02) | D-SET-07 |
| INDEX | `ix_mset_unclosed` | `(settlement_month) WHERE status <> 'CLOSED'` | 매일 재확인할 보류·집계 중인 달 찾기(F-SET-03) | D-SET-05 |

**달의 문을 여닫는 행.** 수납·환불·대기 환불을 넣는 트랜잭션은 모두 이 행을 `UPDATE … SET revision = revision + 1, (합계 가감) WHERE tenant_id = ? AND settlement_month = ? AND status <> 'CLOSED'`로 먼저 바꿉니다. 바뀐 행이 0이면 이미 확정한 달이라 그 수납·환불의 다른 행을 바꾸지 않고 같은 트랜잭션에서 이상 건으로 남깁니다(F-SET-04 E2, F-SET-05 E3). 행이 없으면 `INSERT … ON CONFLICT DO NOTHING`으로 집계 중 행을 만든 뒤 같은 갱신을 합니다.

**확정(F-SET-03 4단계).** `UPDATE … SET status = 'CLOSED', closed_at = now(), net_card_amount = …, net_mileage_amount = …, settlement_amount = …, hold_reason = NULL, hold_detail = NULL WHERE tenant_id = ? AND settlement_month = ? AND status IN ('OPEN','HOLD') AND revision = :비교할 때 읽은 값 AND pending_refund_count = 0`. 비교한 뒤 그 달에 새 반영이 들어왔으면 `revision`이 달라 바뀐 행이 0이고, 확정하지 않고 다음 회차에 다시 비교합니다(부록 B.1). pod 2개가 같은 02:00 스케줄을 함께 돌려도 한쪽만 확정하고, 다른 쪽은 바뀐 행 0으로 끝납니다. 평소에는 ShedLock으로 한 pod만 실행하고, 이 조건은 잠금이 풀린 뒤 다시 돌 때를 위해 둡니다.

**보류(5단계, E1).** `UPDATE … SET status = 'HOLD', hold_reason = ?, hold_detail = ?, hold_started_at = COALESCE(hold_started_at, now()) WHERE … AND status IN ('OPEN','HOLD')`. 보류인 달도 `status <> 'CLOSED'`라 늦은 이벤트와 F-SET-03이 채우는 항목을 계속 받습니다.

**7일 알림(E2).** `UPDATE … SET ops_alerted_at = now() WHERE … AND ops_alerted_at IS NULL AND status <> 'CLOSED' AND (hold_started_at의 KST 날짜 <= 오늘(KST) − 7일 OR (status = 'OPEN' AND 오늘(KST) >= 정산월 + 1개월 + 7일))`. 매일 02:00에 확인하므로 시각으로 비교하면 12월 1일 02:01에 보류한 달이 12월 8일 02:00에는 7일이 되지 않아 알림이 하루 늦습니다(D-SET-05). 바뀐 행이 1일 때만 같은 트랜잭션에서 EV-COM-01 운영 경보 요청을 `outbox_event`에 넣습니다.

**확정한 달은 바꾸지 않음.** 위 조건 말고도 트리거 `trg_closed_guard`가 확정 행의 UPDATE를 거절합니다. 조회의 확정 값은 저장한 세 금액을, 집계 중·보류는 합계 컬럼으로 계산한 값을 씁니다(F-SET-01 3단계). 거래가 없는 달은 행이 없고 조회가 0원으로 채웁니다(R-SET-03).

payment를 다시 부른 횟수(5분 간격 3번)는 저장하지 않습니다. 02:00 작업이 끝나지 않고 기다렸다가 다시 부르기 때문입니다(D-SET-11). 조회만 다시 하는 것이라 pod 2개가 각자 3번씩 불러도 결과가 같고, pod가 죽으면 다음 날 02:00 재확인이 이어받습니다(0.5).

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `status` | OPEN | 집계 중 | 0.3 |
| `status` | HOLD | 보류 | 0.3 |
| `status` | CLOSED | 확정 | 0.3 |
| `hold_reason` | MISMATCH | 빠진 항목을 채우고 남은 대기 환불을 더해도 payment 월 합계와 다름 | F-SET-03 5단계, D-SET-23 |
| `hold_reason` | PENDING_REFUND | 합계가 같거나 남은 대기 환불을 더하면 같지만, 원 수납을 찾지 못한 대기 환불이 남음 | F-SET-05 E2, D-SET-23 |
| `hold_reason` | NO_RESPONSE | payment가 그 지자체의 월 합계나 항목 목록에 답하지 않음 | F-SET-03 E1 |
| `hold_reason` | NO_TENANT_LIST | payment에서 거래가 있는 지자체 목록을 받지 못함 | F-SET-03 E1 |

### 3.2 monthly_item_total

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `tenant_id` | varchar(3) | N | 없음 | 지자체 번호 | F-SET-01·04·05 |
| `settlement_month` | date | N | 없음 | 정산월. KST 그달 1일 | F-SET-01·04·05 |
| `item_type` | varchar(20) | N | 없음 | 항목 종류 | F-SET-01·04·05 |
| `collect_count` | integer | N | 0 | 반영한 수납 항목 건수 | F-SET-01·04·05 |
| `collect_amount` | bigint | N | 0 | 수납 항목 금액 합계(원) | F-SET-01·04·05 |
| `collect_card_amount` | bigint | N | 0 | 카드 결제액 합계(원) | F-SET-01·04·05 |
| `collect_mileage_amount` | bigint | N | 0 | 마일리지 사용액 합계(P). 이관분과 적립분을 나누지 않음(Mileage D-MIL-28) | F-SET-01·04·05 |
| `refund_count` | integer | N | 0 | 반영한 환불 항목 건수. 대기 환불은 세지 않음 | F-SET-01·04·05 |
| `refund_amount` | bigint | N | 0 | 환불 금액 합계(원) | F-SET-01·04·05 |
| `refund_card_amount` | bigint | N | 0 | 카드 취소액 합계(원) | F-SET-01·04·05 |
| `refund_mileage_amount` | bigint | N | 0 | 마일리지 복구액 합계(P) | F-SET-01·04·05 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_monthly_item_total` | `tenant_id, settlement_month, item_type` | 달과 항목 종류마다 한 행 | F-SET-01 |
| FK | `fk_monthly_item_total_monthly_settlement` | `(tenant_id, settlement_month) → monthly_settlement(tenant_id, settlement_month)` | 항목 종류별 내역 | R-SET-03 |
| CHECK | `ck_mtot_tenant` | `tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |
| CHECK | `ck_mtot_type` | `item_type IN ('PASS','ARREARS')` | 허용된 항목 종류만 저장 | 0.2 |
| CHECK | `ck_mtot_collect` | `collect_count >= 0 AND collect_card_amount >= 0 AND collect_mileage_amount >= 0 AND collect_amount = collect_card_amount + collect_mileage_amount` | 수납 합계가 음수가 되지 않고 두 수단의 합과 같음 | R-SET-01, NF-SET-02 |
| CHECK | `ck_mtot_refund` | `refund_count >= 0 AND refund_card_amount >= 0 AND refund_mileage_amount >= 0 AND refund_amount = refund_card_amount + refund_mileage_amount` | 환불 합계가 음수가 되지 않고 두 몫의 합과 같음. 환불이 수납보다 커도 됨(D-SET-03) | R-SET-01, NF-SET-02 |

수납·환불을 반영하는 트랜잭션이 `monthly_settlement`를 바꾼 뒤 `INSERT … ON CONFLICT (tenant_id, settlement_month, item_type) DO UPDATE SET collect_count = monthly_item_total.collect_count + 1, …`로 함께 올립니다. 두 종류의 합이 `monthly_settlement`의 합계와 같습니다. 이용권·미납 납부별 수납 합계와 환불 합계(F-SET-01)를 원장을 다시 세지 않고 보여 주려고 둡니다.

트리거 `trg_closed_month`가 확정한 달의 행 추가와 변경을 거절합니다. 트리거는 월 정산 행을 `FOR NO KEY UPDATE`로 잡습니다. `FOR SHARE`로 잡으면 같은 달의 두 반영이 함께 잡은 뒤 서로 그 행을 갱신하려다 교착이 납니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `item_type` | PASS | 이용권 | 0.2 |
| `item_type` | ARREARS | 미납 납부. 초과 요금과 도난 요금 납부를 나누지 않음 | 0.2 |

### 3.3 collection_item

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `payment_item_id` | varchar(40) | N | 없음 | 항목 번호. payment가 발급 | F-SET-03·04·05 |
| `payment_id` | varchar(40) | N | 없음 | 결제 번호. payment가 발급 | F-SET-03·04·05 |
| `tenant_id` | varchar(3) | N | 없음 | 지자체 번호 | F-SET-01·02·04 |
| `item_type` | varchar(20) | N | 없음 | 항목 종류 | F-SET-01·02·04 |
| `closed_at` | timestamptz | N | 없음 | 결제 종료 시각. payment가 성공을 확정한 시각 | F-SET-03·04 |
| `settlement_month` | date | N | 없음 | 정산월. 결제 종료 시각의 KST 달 1일 | F-SET-03·04 |
| `amount` | integer | N | 없음 | 항목 금액(원) | F-SET-01~05 |
| `card_amount` | integer | N | 없음 | 카드 결제액(원). 0원이면 전액 마일리지 결제 | F-SET-01~05 |
| `mileage_amount` | integer | N | 없음 | 마일리지 사용액(P) | F-SET-01~05 |
| `refunded_card_amount` | integer | N | 0 | 이 항목에 반영한 카드 취소액 누계(원). 대기 환불은 넣지 않음 | F-SET-05 |
| `refunded_mileage_amount` | integer | N | 0 | 이 항목에 반영한 마일리지 복구액 누계(P). 대기 환불은 넣지 않음 | F-SET-05 |
| `source` | varchar(10) | N | 없음 | 들어온 경로 | F-SET-03·04 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_collection_item` | `payment_item_id` | 수납의 중복 제거 키. 이벤트와 F-SET-03이 같은 항목을 넣어도 한 번만 반영 | D-SET-10, NF-SET-01 |
| UNIQUE | `uq_coll_origin` | `(payment_item_id, payment_id, tenant_id, item_type)` | 환불 항목이 원 수납의 결제 번호·지자체·항목 종류까지 함께 가리키게 하는 참조 대상 | R-SET-01 |
| FK | `fk_collection_item_monthly_settlement` | `(tenant_id, settlement_month) → monthly_settlement(tenant_id, settlement_month)` | 수납이 속한 달 | R-SET-03 |
| CHECK | `ck_coll_tenant` | `tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |
| CHECK | `ck_coll_month` | `EXTRACT(DAY FROM settlement_month) = 1` | 정산월은 그달 1일로만 저장 | D-SET-01 |
| CHECK | `ck_coll_month_kst` | `settlement_month = (date_trunc('month', closed_at AT TIME ZONE 'Asia/Seoul'))::date` | 정산월이 결제 종료 시각의 KST 달과 같음 | D-SET-01 |
| CHECK | `ck_coll_type` | `item_type IN ('PASS','ARREARS')` | 허용된 항목 종류만 저장 | 0.2 |
| CHECK | `ck_coll_split` | `amount > 0 AND card_amount >= 0 AND mileage_amount >= 0 AND card_amount + mileage_amount = amount` | 항목 금액이 두 수단의 합과 같음(F-SET-04 2단계). 0원 항목은 payment가 만들지 않음 | R-SET-01, D-SET-08 |
| CHECK | `ck_coll_refunded` | `refunded_card_amount >= 0 AND refunded_card_amount <= card_amount AND refunded_mileage_amount >= 0 AND refunded_mileage_amount <= mileage_amount` | 누적 카드 취소액과 누적 마일리지 복구액이 각각 원 금액 이내 | R-SET-01 |
| CHECK | `ck_coll_source` | `source IN ('EVENT','RECON')` | 허용된 경로만 저장 | D-SET-10 |
| INDEX | `ix_coll_month` | `(tenant_id, settlement_month, payment_item_id)` | payment 항목 목록과 나눠 대조(F-SET-03 3단계) | D-SET-10 |
| INDEX | `ix_coll_payment` | `(payment_id)` | 결제 번호로 항목 찾기 | D-SET-08 |

**중복 제거 키.** 기능명세서의 키는 결제 번호·항목 번호입니다. payment의 항목 번호는 그것만으로 유일하므로([Payment ERD](../payment/Payment_ERD.md) `pk_payment_item`) PK는 항목 번호 하나로 둡니다. 같은 항목 번호에 다른 결제 번호가 오면 새 행이 되지 않고 '같은 번호인데 값이 다름'으로 걸립니다(F-SET-04 E1).

**반영 순서(F-SET-04 2~4단계, 결제마다 한 트랜잭션, D-SET-22).** ① 그 결제의 모든 항목 번호로 트랜잭션 잠금을 번호 순서대로 잡습니다(아래 직렬화). ②~④는 항목마다 합니다. ② 금액을 확인하고 항목 번호로 `collection_item`을 읽습니다. 있으면 값을 비교해 같으면 그대로 두고, 다르면 `anomaly_case`에 남깁니다. ③ 없을 때만 `monthly_settlement`를 조건을 건 갱신으로 올립니다(3.1). 바뀐 행이 0이면 `anomaly_case`에 남깁니다. ④ `collection_item`을 넣고 `monthly_item_total`을 올립니다. ⑤ 모든 항목이 끝나면 이 결제의 항목을 기다리는 `pending_refund`를 정산월·환불 번호 순서대로 환불 반영 규칙으로 이어서 처리합니다(3.5). 확인을 모두 통과한 항목만 행을 바꾸므로, 한 항목이 이상 건이어도 되돌리지 않고 나머지 항목을 반영합니다. ②의 조회와 ③의 갱신을 `INSERT`보다 먼저 하는 것은 확정한 달의 트리거(`trg_closed_month`)가 `ON CONFLICT`보다 먼저 돌아서, 확정 뒤 다시 온 같은 수납을 바로 넣으려 하면 중복이 아니라 오류가 되기 때문입니다.

**원 결제 항목 단위 직렬화(부록 B.1, D-SET-16).** 수납 반영과 환불 반영은 `pg_advisory_xact_lock(hashtextextended(:payment_item_id, 0))`로 같은 원 항목끼리 줄을 세웁니다. 아직 없는 수납 행은 잠글 수 없는데, 이 잠금이 없으면 '환불이 원 수납을 못 찾아 대기로 넣는 일'과 '수납이 들어오며 대기 환불을 찾는 일'이 서로를 보지 못해 대기 환불이 남습니다. 잠금은 그 트랜잭션이 끝나면 풀리고, 테이블이나 Redis를 쓰지 않습니다. 이벤트 소비, 재시도 토픽, F-SET-03의 채우기가 pod 2개에서 겹쳐도 한 항목은 한 줄로 처리됩니다. 결제 하나의 항목이 여럿이면 합계를 바꾸기 전에 모두 잡습니다. 하나씩 잡으면서 월 정산 행을 바꾸면, 앞 항목으로 월 정산 행을 쥔 수납이 뒤 항목의 잠금을 기다리고 그 항목의 환불은 월 정산 행을 기다려 교착이 납니다(D-SET-22).

**누계 갱신.** `UPDATE collection_item SET refunded_card_amount = refunded_card_amount + :c, refunded_mileage_amount = refunded_mileage_amount + :m WHERE payment_item_id = ? AND refunded_card_amount + :c <= card_amount AND refunded_mileage_amount + :m <= mileage_amount`. 상한은 원 항목의 잠금을 잡은 뒤 먼저 확인하고, 넘는 환불은 어떤 행도 바꾸지 않고 이상 건으로 남깁니다(F-SET-05 E1). 갱신의 상한 조건은 그 확인이 빠졌을 때의 방어선이라, 바뀐 행이 0이면 오류로 보고 전체를 되돌려 다시 처리합니다. 원 수납의 달이 이미 확정됐어도 이 두 누계는 바뀝니다. 환불은 환불 완료 시각의 달에서 차감하기 때문입니다(D-SET-01).

모의 표시 컬럼은 두지 않습니다. settlement 화면은 개별 거래를 보여 주지 않고(F-SET-01·02), 필요하면 `card_amount > 0`으로 알 수 있습니다(D-SET-13). 회원 번호와 원 업무 항목 번호도 저장하지 않습니다(R-SET-04).

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `item_type` | PASS | 이용권 | 0.2 |
| `item_type` | ARREARS | 미납 납부. 초과 요금과 도난 요금 납부를 나누지 않음 | 0.2 |
| `source` | EVENT | 이벤트로 받음(EV-PAY-01 결제 종료, EV-PAY-02 환불 완료) | F-SET-04·05 |
| `source` | RECON | F-SET-03 월 정산 확정이 payment 항목 목록에서 찾아 채움 | D-SET-10 |

### 3.4 refund_item

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `refund_id` | varchar(40) | N | 없음 | 환불 번호. payment가 발급 | F-SET-03·05 |
| `payment_item_id` | varchar(40) | N | 없음 | 원 결제의 항목 번호 | F-SET-04·05 |
| `payment_id` | varchar(40) | N | 없음 | 원 결제 번호 | F-SET-04·05 |
| `tenant_id` | varchar(3) | N | 없음 | 지자체 번호. 원 수납과 같은 값 | F-SET-01·02·05 |
| `item_type` | varchar(20) | N | 없음 | 항목 종류. 원 수납과 같은 값 | F-SET-01·02·05 |
| `completed_at` | timestamptz | N | 없음 | 환불 완료 시각. payment가 완료를 확정한 시각 | F-SET-03·05 |
| `settlement_month` | date | N | 없음 | 정산월. 환불 완료 시각의 KST 달 1일. 원 수납의 달과 다를 수 있음 | F-SET-03·05 |
| `amount` | integer | N | 없음 | 환불 금액(원) | F-SET-01·02·03·05 |
| `card_cancel_amount` | integer | N | 없음 | 카드 취소액(원) | F-SET-01·02·03·05 |
| `mileage_restore_amount` | integer | N | 없음 | 마일리지 복구액(P) | F-SET-01·02·03·05 |
| `source` | varchar(10) | N | 없음 | 들어온 경로 | F-SET-03·05 |
| `was_pending` | boolean | N | false | 대기 환불로 있다가 반영됐는지. 컬럼 이름은 과거 사실이라 is_ 대신 was_를 씀 | F-SET-04·05 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_refund_item` | `refund_id` | 환불의 중복 제거 키. 환불 하나마다 한 번만 차감 | D-SET-10, NF-SET-01 |
| FK | `fk_refund_item_collection_item` | `(payment_item_id, payment_id, tenant_id, item_type) → collection_item(payment_item_id, payment_id, tenant_id, item_type)` | 원 수납에 연결. 원 수납이 있고 결제 번호·지자체·항목 종류가 같은 환불만 반영 | R-SET-01 |
| FK | `fk_refund_item_monthly_settlement` | `(tenant_id, settlement_month) → monthly_settlement(tenant_id, settlement_month)` | 환불이 속한 달 | R-SET-03 |
| CHECK | `ck_ref_tenant` | `tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |
| CHECK | `ck_ref_month` | `EXTRACT(DAY FROM settlement_month) = 1` | 정산월은 그달 1일로만 저장 | D-SET-01 |
| CHECK | `ck_ref_month_kst` | `settlement_month = (date_trunc('month', completed_at AT TIME ZONE 'Asia/Seoul'))::date` | 정산월이 환불 완료 시각의 KST 달과 같음 | D-SET-01 |
| CHECK | `ck_ref_split` | `amount > 0 AND card_cancel_amount >= 0 AND mileage_restore_amount >= 0 AND card_cancel_amount + mileage_restore_amount = amount` | 환불 금액이 0원보다 크고 두 몫의 합과 같음(F-SET-05 1단계) | R-SET-01, D-SET-08 |
| CHECK | `ck_ref_source` | `source IN ('EVENT','RECON')` | 허용된 경로만 저장 | D-SET-10 |
| INDEX | `ix_ref_month` | `(tenant_id, settlement_month, refund_id)` | payment 항목 목록과 나눠 대조(F-SET-03 3단계) | D-SET-10 |
| INDEX | `ix_ref_origin` | `(payment_item_id)` | 원 항목의 환불 목록 | R-SET-01 |

**반영 순서(F-SET-05, 한 트랜잭션).** ① 원 항목 번호로 트랜잭션 잠금을 잡습니다(3.3). ② 금액을 확인하고, 같은 환불 번호가 `refund_item`이나 `pending_refund`에 있으면 값을 비교해 같으면 끝내고, 다르면 이상 건으로 남깁니다. ③ 원 수납이 없으면 `pending_refund`에 넣습니다(3.5). ④ 있으면 결제 번호·지자체·항목 종류와 누계 상한을 확인합니다. ⑤ `monthly_settlement`의 환불 합계를 조건을 건 갱신으로 올립니다(3.1). ⑥ `collection_item`의 누계를 올리고(3.3) `refund_item`을 넣은 뒤 `monthly_item_total`의 환불 합계를 올립니다. ④의 확인에 실패하거나 ⑤에서 바뀐 행이 0이면 그때까지 바꾼 행이 없으므로 같은 트랜잭션에서 `anomaly_case`에 남기고 끝냅니다.

지자체나 항목 종류가 원 수납과 다른 환불은 FK 때문에 들어가지 못합니다. 애플리케이션이 먼저 확인해 이상 건으로 남기고, FK는 그 확인이 빠졌을 때의 방어선입니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `source` | EVENT | 이벤트로 받음(EV-PAY-01 결제 종료, EV-PAY-02 환불 완료) | F-SET-04·05 |
| `source` | RECON | F-SET-03 월 정산 확정이 payment 항목 목록에서 찾아 채움 | D-SET-10 |

### 3.5 pending_refund

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `refund_id` | varchar(40) | N | 없음 | 환불 번호 | F-SET-03·04·05 |
| `payment_item_id` | varchar(40) | N | 없음 | 기다리는 원 결제의 항목 번호 | F-SET-04·05 |
| `payment_id` | varchar(40) | N | 없음 | 원 결제 번호 | F-SET-04·05 |
| `tenant_id` | varchar(3) | N | 없음 | 지자체 번호. 환불 완료에 담긴 값 | F-SET-03·05 |
| `item_type` | varchar(20) | N | 없음 | 항목 종류. 환불 완료에 담긴 값 | F-SET-05 |
| `completed_at` | timestamptz | N | 없음 | 환불 완료 시각 | F-SET-03·05 |
| `settlement_month` | date | N | 없음 | 정산월. 환불 완료 시각의 KST 달 1일 | F-SET-03·05 |
| `amount` | integer | N | 없음 | 환불 금액(원) | F-SET-05 |
| `card_cancel_amount` | integer | N | 없음 | 카드 취소액(원) | F-SET-05 |
| `mileage_restore_amount` | integer | N | 없음 | 마일리지 복구액(P) | F-SET-05 |
| `source` | varchar(10) | N | 없음 | 들어온 경로 | F-SET-03·05 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_pending_refund` | `refund_id` | 같은 환불을 다시 받아도 대기 한 건 | NF-SET-01 |
| FK | `fk_pending_refund_monthly_settlement` | `(tenant_id, settlement_month) → monthly_settlement(tenant_id, settlement_month)` | 대기 환불이 속한 달 | R-SET-03 |
| CHECK | `ck_pend_tenant` | `tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |
| CHECK | `ck_pend_month` | `EXTRACT(DAY FROM settlement_month) = 1` | 정산월은 그달 1일로만 저장 | D-SET-01 |
| CHECK | `ck_pend_month_kst` | `settlement_month = (date_trunc('month', completed_at AT TIME ZONE 'Asia/Seoul'))::date` | 정산월이 환불 완료 시각의 KST 달과 같음 | D-SET-01 |
| CHECK | `ck_pend_type` | `item_type IN ('PASS','ARREARS')` | 허용된 항목 종류만 저장 | 0.2 |
| CHECK | `ck_pend_split` | `amount > 0 AND card_cancel_amount >= 0 AND mileage_restore_amount >= 0 AND card_cancel_amount + mileage_restore_amount = amount` | 금액 확인(F-SET-05 1단계)을 통과한 환불만 대기로 둠 | R-SET-01 |
| CHECK | `ck_pend_source` | `source IN ('EVENT','RECON')` | 허용된 경로만 저장 | D-SET-10 |
| INDEX | `ix_pend_origin` | `(payment_item_id)` | 수납을 반영할 때 그 항목을 기다리는 환불 찾기(F-SET-04 4단계) | F-SET-05 E2 |
| INDEX | `ix_pend_month` | `(tenant_id, settlement_month)` | 그 달에 남은 대기 환불의 원 수납을 payment 항목 목록에서 찾기(F-SET-03) | F-SET-05 E2 |

대기 환불을 반영된 환불과 다른 테이블에 둡니다. 원 수납이 없어 `refund_item`의 FK를 걸 수 없고, 합계를 내는 조회가 대기 환불을 실수로 더할 일이 없어집니다(0.2, NF-SET-01).

**넣을 때.** 같은 트랜잭션에서 `monthly_settlement`를 `SET revision = revision + 1, pending_refund_count = pending_refund_count + 1 WHERE … AND status <> 'CLOSED'`로 바꿉니다. 그 달의 행이 없으면 집계 중으로 먼저 만듭니다(D-SET-14). 합계 컬럼은 건드리지 않습니다.

**꺼낼 때(F-SET-04 4단계, F-SET-03).** `DELETE FROM pending_refund WHERE refund_id = ? RETURNING *`로 지운 행이 1일 때만 환불 반영을 이어 갑니다. 같은 트랜잭션에서 `refund_item`에 `was_pending = true`로 넣고, 환불 달의 `monthly_settlement`를 `pending_refund_count − 1`과 환불 합계 가산을 한 번의 갱신으로 바꿉니다. 원 수납과 지자체·항목 종류가 다르거나 누계 상한을 넘으면 대기에서 지우고 건수만 내린 뒤 `anomaly_case`에 남깁니다.

원 수납 반영과 대기 환불 넣기가 엇갈려 남은 것이 있더라도 F-SET-03이 그 달을 비교할 때 원 수납이 이미 있는 대기 환불을 같은 방법으로 꺼냅니다. 주기 스케줄을 따로 두지 않습니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `item_type` | PASS | 이용권 | 0.2 |
| `item_type` | ARREARS | 미납 납부. 초과 요금과 도난 요금 납부를 나누지 않음 | 0.2 |
| `source` | EVENT | 이벤트로 받음(EV-PAY-01 결제 종료, EV-PAY-02 환불 완료) | F-SET-04·05 |
| `source` | RECON | F-SET-03 월 정산 확정이 payment 항목 목록에서 찾아 채움 | D-SET-10 |

### 3.6 anomaly_case

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `anomaly_id` | bigint | N | 자동 증가 | 내부 순번 | F-SET-03·04·05·06 |
| `target_type` | varchar(20) | N | 없음 | 격리한 대상의 종류 | F-SET-04·05·06 |
| `target_id` | varchar(40) | N | 없음 | 대상 번호. 수납이면 항목 번호, 환불이면 환불 번호 | F-SET-04·05·06 |
| `reason` | varchar(30) | N | 없음 | 격리 사유 | F-SET-04·05·06 |
| `payment_id` | varchar(40) | Y | 없음 | 받은 결제 번호(환불이면 원 결제 번호) | F-SET-04·05·06 |
| `payment_item_id` | varchar(40) | Y | 없음 | 받은 항목 번호(환불이면 원 항목 번호) | F-SET-04·05·06 |
| `tenant_id` | varchar(3) | Y | 없음 | 받은 지자체 번호. 형식이 틀리면 NULL로 두고 `received`에 원래 값을 남김 | F-SET-03·04·05·06 |
| `settlement_month` | date | Y | 없음 | 받은 시각으로 구한 정산월. 구할 수 없으면 NULL | F-SET-03·04·05·06 |
| `received` | jsonb | N | 없음 | 받은 값 그대로(번호, 시각, 금액). 회원 번호는 빼고 저장 | F-SET-04·05·06 |
| `source` | varchar(10) | N | 없음 | 들어온 경로 | F-SET-03·04·05·06 |
| `first_seen_at` | timestamptz | N | 없음 | 처음 격리한 시각. 이때 EV-COM-01을 보냄 | F-SET-04·05·06 |
| `last_seen_at` | timestamptz | N | 없음 | 같은 대상·사유를 마지막으로 다시 받은 시각 | F-SET-04·05·06 |
| `seen_count` | integer | N | 1 | 같은 대상·사유를 받은 횟수 | F-SET-04·05·06 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_anomaly_case` | `anomaly_id` | 이상 건 식별 | D-SET-15 |
| UNIQUE | `uq_anom_target` | `(target_type, target_id, reason)` | 같은 대상의 같은 사유는 한 건. 이벤트가 다시 오거나 pod 2개가 함께 격리해도 알림은 한 번 | D-SET-15 |
| CHECK | `ck_anom_tenant` | `tenant_id IS NULL OR tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |
| CHECK | `ck_anom_type` | `target_type IN ('COLLECTION','REFUND') AND source IN ('EVENT','RECON')` | 허용된 종류와 경로만 저장 | D-SET-15 |
| CHECK | `ck_anom_reason` | `reason IN ('VALUE_MISMATCH','INVALID_AMOUNT','CLOSED_MONTH','ORIGIN_MISMATCH','OVER_LIMIT')` | 허용된 사유만 저장 | F-SET-04 E1·E2, F-SET-05 E1·E3 |
| CHECK | `ck_anom_seen` | `seen_count >= 1 AND last_seen_at >= first_seen_at AND (settlement_month IS NULL OR EXTRACT(DAY FROM settlement_month) = 1)` | 횟수와 시각의 앞뒤 | D-SET-15 |
| INDEX | `ix_anom_month` | `(tenant_id, settlement_month)` | 보류한 달의 이상 건 찾기 | F-SET-03 5단계 |
| INDEX | `ix_anom_seen` | `(first_seen_at DESC, anomaly_id DESC)` | ROOT의 이상 건 목록. 처음 격리한 시각의 최신순으로 나눠 읽음(F-SET-06) | D-SET-17 |

`INSERT … ON CONFLICT (target_type, target_id, reason) DO UPDATE SET seen_count = anomaly_case.seen_count + 1, last_seen_at = GREATEST(anomaly_case.last_seen_at, :지금 시각)`. 새로 넣은 행일 때만 EV-COM-01 운영 경보 요청을 `outbox_event`에 넣습니다. 둘 다 반영과 같은 트랜잭션입니다. 확인을 모두 통과한 것만 행을 바꾸므로 격리할 때 되돌릴 것이 없습니다(D-SET-22).

지자체나 시각의 형식이 틀린 이벤트는 이상 건으로 남기지 않고 바로 실패 토픽으로 보냅니다(API 명세서 5장). 그래서 `tenant_id`와 `settlement_month`가 비는 이상 건은 지금 경로에서 생기지 않습니다.

이상 건에는 상태가 없습니다. 사람이 고쳐 다시 넣는 절차를 두지 않기 때문입니다(D-SET-05). ROOT는 F-SET-06 이상 건 조회로 이 테이블을 읽기만 합니다(D-SET-17). 이상 건이 있는 달은 payment 월 합계와 달라 보류로 남고, payment 쪽 값이 바로잡혀 합계가 맞으면 매일 재확인에서 확정됩니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `target_type` | COLLECTION | 수납 항목 | F-SET-04 |
| `target_type` | REFUND | 환불 항목 | F-SET-05 |
| `reason` | VALUE_MISMATCH | 이미 반영한 것과 번호는 같은데 값이 다름 | F-SET-04 E1, F-SET-05 E1 |
| `reason` | INVALID_AMOUNT | 금액 확인 실패(비어 있음, 합이 맞지 않음, 음수, 0원) | F-SET-04 2단계, F-SET-05 1단계 |
| `reason` | CLOSED_MONTH | 그 지자체·정산월이 이미 확정됨 | F-SET-04 E2, F-SET-05 E3 |
| `reason` | ORIGIN_MISMATCH | 환불의 결제 번호·지자체·항목 종류가 원 수납과 다름 | F-SET-05 2단계 |
| `reason` | OVER_LIMIT | 누적 카드 취소액이나 누적 마일리지 복구액이 원 금액을 넘음 | F-SET-05 2단계 |
| `source` | EVENT | 이벤트로 받음(EV-PAY-01 결제 종료, EV-PAY-02 환불 완료) | F-SET-04·05 |
| `source` | RECON | F-SET-03 월 정산 확정이 payment 항목 목록에서 찾아 채움 | D-SET-10 |

### 3.7 reconciliation_result

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `tenant_id` | varchar(3) | N | 없음 | 지자체 번호 | F-SET-03 |
| `settlement_month` | date | N | 없음 | 비교한 정산월 | F-SET-03 |
| `run_date` | date | N | 없음 | 비교한 날(KST). 월 정산 스케줄과 매일 재확인이 도는 날 | F-SET-03 |
| `outcome` | varchar(20) | N | 없음 | 그날 마지막 비교의 결과 | F-SET-03 |
| `hold_reason` | varchar(30) | Y | 없음 | 보류였으면 그 사유. `monthly_settlement.hold_reason`과 같은 코드 | F-SET-03 |
| `compare_count` | integer | N | 1 | 그날 이 지자체·달을 비교한 횟수. pod 2개의 실행과 5분 뒤 다시 부르기를 모두 셈. 지자체 목록을 받지 못해 보류하면 목록을 부른 횟수 | F-SET-03 |
| `pay_collect_count` | integer | Y | 없음 | payment가 답한 수납 건수 | F-SET-03 |
| `pay_collect_amount` | bigint | Y | 없음 | payment가 답한 항목 금액 합계(원) | F-SET-03 |
| `pay_collect_card_amount` | bigint | Y | 없음 | payment가 답한 카드 결제액 합계(원) | F-SET-03 |
| `pay_collect_mileage_amount` | bigint | Y | 없음 | payment가 답한 마일리지 사용액 합계(P) | F-SET-03 |
| `pay_refund_count` | integer | Y | 없음 | payment가 답한 환불 건수 | F-SET-03 |
| `pay_refund_amount` | bigint | Y | 없음 | payment가 답한 환불 금액 합계(원) | F-SET-03 |
| `pay_refund_card_amount` | bigint | Y | 없음 | payment가 답한 카드 취소액 합계(원) | F-SET-03 |
| `pay_refund_mileage_amount` | bigint | Y | 없음 | payment가 답한 마일리지 복구액 합계(P) | F-SET-03 |
| `filled_collect_count` | integer | N | 0 | 그날 payment 항목 목록에서 채운 수납 건수 누계 | F-SET-03 |
| `filled_refund_count` | integer | N | 0 | 그날 payment 항목 목록에서 채운 환불 건수 누계 | F-SET-03 |
| `compared_at` | timestamptz | N | 없음 | 마지막으로 비교한 시각 | F-SET-03 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_reconciliation_result` | `tenant_id, settlement_month, run_date` | 지자체·달·날마다 한 행. pod 2개가 같은 날 함께 기록해도 한 행에 모임 | D-SET-11 |
| FK | `fk_reconciliation_result_monthly_settlement` | `(tenant_id, settlement_month) → monthly_settlement(tenant_id, settlement_month)` | 비교한 월 정산 | R-SET-03 |
| CHECK | `ck_recon_tenant` | `tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |
| CHECK | `ck_recon_month` | `EXTRACT(DAY FROM settlement_month) = 1 AND run_date > settlement_month` | 정산월은 1일로 저장하고, 끝난 달만 비교 | R-SET-03 |
| CHECK | `ck_recon_outcome` | `outcome IN ('CLOSED','HOLD','DEFERRED') AND (outcome = 'HOLD') = (hold_reason IS NOT NULL) AND (hold_reason IS NULL OR hold_reason IN ('MISMATCH','PENDING_REFUND','NO_RESPONSE','NO_TENANT_LIST'))` | 허용된 결과만 저장하고 보류일 때만 사유가 있음 | F-SET-03 6단계 |
| CHECK | `ck_recon_pay` | `num_nulls(pay_collect_count, pay_collect_amount, pay_collect_card_amount, pay_collect_mileage_amount, pay_refund_count, pay_refund_amount, pay_refund_card_amount, pay_refund_mileage_amount) IN (0, 8) AND (outcome <> 'CLOSED' OR pay_collect_count IS NOT NULL)` | payment 합계는 여덟 값을 모두 받았거나 모두 비어 있음. 합계 없이 확정으로 기록하지 못함 | D-SET-04 |
| CHECK | `ck_recon_count` | `compare_count >= 1 AND filled_collect_count >= 0 AND filled_refund_count >= 0` | 횟수와 건수의 범위 | D-SET-10 |
| INDEX | `ix_recon_date` | `(run_date, outcome)` | 그날의 지자체별 결과 보기 | F-SET-03 6단계 |

`INSERT … ON CONFLICT (tenant_id, settlement_month, run_date) DO UPDATE SET outcome = …, compare_count = reconciliation_result.compare_count + 1, filled_collect_count = reconciliation_result.filled_collect_count + :이번에 채운 수, …`. 다만 이미 `CLOSED`로 적힌 행은 다른 결과로 덮지 않도록 `WHERE reconciliation_result.outcome <> 'CLOSED'`를 붙입니다. 확정에서 진 pod가 뒤늦게 기록해도 결과가 바뀌지 않습니다. 그 pod가 먼저 채운 것이 있으면 채운 건수 두 컬럼만 더합니다. 채운 건수는 그 실행이 새로 저장한 것만 셉니다. 다른 pod나 이벤트가 먼저 저장한 항목과 이상 건은 세지 않습니다.

운영 확인용 기록입니다. 판정에는 쓰지 않고, 확정과 보류는 `monthly_settlement`의 조건을 건 갱신만으로 정합니다. payment에만 거래가 있는데 월 정산 행을 만들지 못한 지자체(F-SET-03 E3)는 여기에도 행이 없고, 다음 날 지자체 목록에서 다시 찾습니다(3.8).

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `outcome` | CLOSED | 확정 | F-SET-03 4단계 |
| `outcome` | HOLD | 보류 | F-SET-03 5단계, E1 |
| `outcome` | DEFERRED | 비교한 뒤 그 달에 새 반영이 들어와 확정하지 않고 다음 회차로 넘김 | 부록 B.1 |

### 3.8 monthly_tenant_list

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `settlement_month` | date | N | 없음 | 정산월. KST 그달 1일 | F-SET-03 |
| `saved_at` | timestamptz | Y | 없음 | payment의 지자체 목록에 있는 월 정산을 모두 만든 시각. 비어 있으면 아직 모두 만들지 못함 | F-SET-03 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_monthly_tenant_list` | `settlement_month` | 달마다 한 행. pod 2개가 함께 기록해도 한 행 | D-SET-05 |
| CHECK | `ck_mtl_month` | `EXTRACT(DAY FROM settlement_month) = 1` | 정산월은 그달 1일로만 저장 | D-SET-01 |
| CHECK | `ck_mtl_saved` | `(saved_at AT TIME ZONE 'Asia/Seoul')::date >= (settlement_month + INTERVAL '1 month')::date` | 끝나지 않은 달을 완료로 바꾸지 못함. 거래가 더 늘 수 있는 달의 목록은 완료가 아님. 비어 있으면 검사하지 않음 | D-SET-05 |

**빠진 지자체 찾기(F-SET-03 1단계).** 순서가 중요합니다.

1. 확인할 달을 `saved_at` 없이 먼저 커밋합니다. `monthly_settlement`의 가장 이른 정산월(늦어도 지지난달)부터 지난달까지 가운데 여기에 없는 달을 `INSERT … ON CONFLICT DO NOTHING`으로 넣습니다.
2. `saved_at`이 비어 있는 달마다 payment의 지자체 목록을 받아 `INSERT INTO monthly_settlement … ON CONFLICT DO NOTHING`을 지자체마다 따로 커밋합니다.
3. **모두 성공했을 때만** `saved_at`을 채웁니다. 목록에 지자체가 없는 달도 채웁니다.

한 지자체라도 만들지 못했거나 목록을 받지 못했거나 그 사이 pod가 죽으면 `saved_at`이 빈 행이 남으므로, 그 달의 월 정산이 하나도 없고 달이 몇 번 바뀌어도 다음 날 목록부터 다시 봅니다. 실패했을 때 기록하지 않고 확인하기 전에 기록하는 것은, 월 정산을 만들지 못한 까닭이 DB 오류면 실패했다는 기록도 남기지 못하기 때문입니다. 1번을 저장하지 못한 날은 이미 기록된 달만 확인하고 다음 날 다시 넣습니다.

`saved_at`이 있는 달은 목록을 다시 묻지 않습니다. 끝난 달에는 payment의 거래가 거슬러 들어오지 않습니다(Payment API-PAY-12). 확정하지 못한 지자체의 재확인은 이 테이블과 관계없이 `monthly_settlement`의 상태로 정합니다.

찾지 못하는 경우가 하나 있습니다. 달이 끝난 뒤 두 달 동안 1번이 한 번도 저장되지 않았고, 그 달이나 그보다 이른 달의 월 정산도 하나도 없으면 확인할 달에 들어오지 않습니다.

## 4. 다른 서비스의 사본

사본 테이블이 없습니다. 지자체 상태 변경(EV-TNT-02)을 받지 않고, 지자체 이름과 운영 상태는 화면이 tenant 조회로 조합합니다(D-SET-06). 현재 미수금도 화면이 billing F-BIL-09 지자체 이용자 미납 현황과 미수금 조회로 조합합니다(D-SET-07).

아래 값은 받은 값을 그대로 저장합니다. 원본이 바뀌어도 맞추지 않고, 달이 끝난 뒤 F-SET-03 월 정산 확정이 payment의 합계·항목 목록과 대조합니다.

| 저장 위치 | 원본 서비스·ID | 받는 경로 | 중복과 순서를 가리는 것 |
|---|---|---|---|
| `collection_item` | payment · 결제 번호, 항목 번호(`payment.payment_id`, `payment_item.payment_item_id`) | EV-PAY-01 결제 종료(성공만), Payment F-PAY-09 월 대사·환불 대조 자료 제공의 월 항목 목록 | `pk_collection_item`. 순서는 가릴 것이 없음(항목은 한 번 확정되면 바뀌지 않음) |
| `refund_item`, `pending_refund` | payment · 환불 번호(`refund.refund_id`), 원 결제 번호·항목 번호 | EV-PAY-02 환불 완료, Payment F-PAY-09의 월 항목 목록 | `pk_refund_item`, `pk_pending_refund`. 원 수납보다 먼저 오면 `pending_refund`에 두었다가 수납이 오면 반영 |
| `reconciliation_result`의 `pay_*` | payment · 지자체·월 합계 | Payment F-PAY-09의 월 합계 | 지자체·달·날마다 한 행에 마지막 값 |
| `tenant_id` | tenant · 지자체 번호 | 이벤트 본문과 payment 응답. tenant에 묻지 않음 | 없음 |

payment가 주는 값과 길이는 [Payment ERD](../payment/Payment_ERD.md) 3.1~3.3과 같습니다. 항목 종류 코드는 `PASS`, `ARREARS`를 그대로 씁니다. settlement는 EV-PAY-01의 회원 번호, 원 업무 번호, 원 업무 항목 번호, 마일리지 마지막 차수와 EV-PAY-02의 환불 사유 번호, 회원 번호를 저장하지 않습니다. 마일리지 사용액과 복구액은 한 값으로 받고 이관분·적립분으로 나누지 않습니다(Mileage D-MIL-28). mileage의 이벤트는 받지 않습니다.

## 5. 공통 테이블

[공통 테이블 정의](../공통_API·DB규격.md#10-공통-테이블)를 참조합니다.

| 테이블 | 사용 여부 | 적용 업무 또는 대체 제약 |
|---|---|---|
| `outbox_event` | 사용 | EV-COM-01 운영 경보 요청만 보냄. 이상 건을 처음 격리했을 때(`uq_anom_target`), 보류·집계 중 7일 알림(`ops_alerted_at` 조건). 업무 변경과 같은 트랜잭션에서 넣음 |
| `processed_event` | 사용하지 않음 | EV-PAY-01은 `pk_collection_item`, EV-PAY-02는 `pk_refund_item`과 `pk_pending_refund`로 중복을 가림. 성공이 아닌 결제 종료는 아무것도 저장하지 않으므로 다시 받아도 결과가 같음. 순서 역전(환불이 수납보다 먼저)은 `pending_refund`로 받음. 이상 건의 재수신은 `uq_anom_target` |
| `idempotency_key` | 사용하지 않음 | 값을 바꾸는 API가 없음. F-SET-01·02·06은 조회이고 F-SET-03은 내부 스케줄 |

## 6. 보존과 삭제

| 테이블 | 보존 시작점·기간 | 만료·탈퇴·철거 처리 | 근거 |
|---|---|---|---|
| `monthly_settlement`, `monthly_item_total` | 확정 시각부터 5년. 확정하지 못한 달은 기간과 관계없이 둠 | 중앙 스키마라 지자체 운영 종료·철거와 무관. 운영 종료 뒤의 미납 납부와 환불도 계속 반영 | D-SET-06·09, 부록 B.5 |
| `collection_item`, `refund_item` | 그 항목이 속한 달의 확정 시각부터 5년. payment 결제 기록과 같은 기간. 수납 항목은 그 항목의 환불이 속한 달이 모두 5년을 넘긴 뒤에 지움 | 회원 번호가 없어 회원 탈퇴 때 처리할 것이 없음 | D-SET-09, R-SET-04 |
| `pending_refund` | 원 수납을 반영하면 바로 지움. 그때까지는 기간과 관계없이 둠 | 남아 있으면 그 달이 확정되지 않음 | F-SET-05 E2, D-SET-14 |
| `anomaly_case` | 처음 격리한 시각부터 5년(안) | 지우는 것 말고는 바꾸지 않음 | D-SET-15 |
| `reconciliation_result` | 비교한 날부터 5년(안) | 월 정산과 함께 삭제 | F-SET-03 6단계 |
| `monthly_tenant_list` | 그 달과 그보다 이른 달의 `monthly_settlement`를 모두 지울 때까지. `saved_at`이 빈 행은 기간과 관계없이 둠 | 빈 행을 지우면 빠진 지자체를 찾지 못함. 완료한 행을 먼저 지우면 그 달의 목록을 다시 물어, 보존 기간이 지나 지운 월 정산을 다시 만듦 | D-SET-05, 3.8 |
| `outbox_event` | 공통 규격 10장 | 공통 규격 10장 | 규격 10장 |

확정한 달의 삭제는 트리거가 막지 않습니다. 보존 기간이 끝난 행을 지우는 작업은 환불 항목, 수납 항목, 항목 종류별 합계, 대사 결과, 월 정산 순서로 지웁니다(FK 순서). 지자체 목록 확인은 월 정산 다음에 지웁니다.

## 7. 미정

| 질문 | 영향받는 테이블·계약 | 협의 대상 | 확정 시점 |
|---|---|---|---|
| 이상 건을 ROOT가 확인한 뒤의 운영 절차. 조회(F-SET-06 이상 건 조회)만 있고 상태와 처리 기능은 두지 않음(D-SET-15·17). payment 쪽 값이 바로잡히지 않으면 그 달은 보류로 남음 | `anomaly_case`, `monthly_settlement.hold_reason` | 기획·운영 | 운영 절차를 정할 때 |
| 보존 5년이 끝난 행을 지우는 주기와 실행 주체. payment와 같은 값으로 잡음 | 6장 전체 | 규성, 인프라팀 | 구현 전 |
| 예상 건수의 실제 숫자 | 2장, 색인 | 기획·운영 | 이용 규모 가정이 정해질 때 |
