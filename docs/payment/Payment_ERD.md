# 결제(payment) 서비스 ERD

- 서비스와 담당 · payment(결제) / 규성
- 기준 · [결제 기능명세서](./Payment_기능명세서.md) `fd5501d`에 D-PAY-20~29를 더한 것 · F-PAY-01~10, D-PAY-01~29
- 배포와 소유 범위 · 중앙 / 스키마 `central_payment` / DB 계정 `central_payment_app`
- 실행용 정의 · [Payment_ERD.sql](./Payment_ERD.sql). 이 문서의 3장과 같은 정의에서 함께 만든 파일입니다

[공통 API·DB 규격](../공통_API·DB규격.md) 5·7·10장을 따릅니다. "(안)"은 작성자 제안값입니다. 업무 규칙과 흐름은 기능명세서의 번호로 가리키고 여기에 다시 쓰지 않습니다.

## 1. 전체 그림

```mermaid
erDiagram
    payment ||--o{ payment_item : "결제의 항목"
    payment ||--o{ refund : "원 결제"
    payment_item ||--o{ refund : "환불 대상 항목"
    payment ||--o{ abnormal_cancel : "이상 취소"
    payment {
        varchar payment_id PK
        varchar status
    }
    payment_item {
        varchar payment_item_id PK
        varchar payment_id FK
        varchar tenant_id FK
    }
    refund {
        varchar refund_id PK
        varchar payment_id FK
        varchar payment_item_id FK
        varchar tenant_id FK
        varchar status
    }
    abnormal_cancel {
        varchar payment_id PK, FK
        varchar tenant_id FK
        varchar result
    }
    status_history {
        bigint history_id PK
    }
    migrated_payment {
        varchar payment_id PK
        varchar status
    }
```

그림에는 PK, FK, 상태 컬럼만 넣었습니다. `status_history`는 결제·환불·이상 취소의 상태 변경을 함께 담아 FK를 걸지 않습니다. `migrated_payment`는 기존 서비스의 결제라 `payment`와 이어지지 않고, 내 결제 내역(F-PAY-03)을 보여 줄 때만 합칩니다(D-PAY-29). `outbox_event`는 공통 테이블이라 그림에서 뺐습니다(5장). 원 업무 번호(`source_id`, `source_item_id`), 환불 사유 번호, 회원 번호, 지자체 번호는 다른 서비스의 값이라 FK 없이 ID만 저장합니다(4장).

## 2. 테이블 목록

| 테이블 | 뜻 | 기능명세서 0.2 데이터 | 스키마 | 예상 건수와 근거 |
|---|---|---|---|---|
| `payment` | billing의 원 업무 하나에 대한 결제 한 건 | 결제 | `central_payment` | 이용권 구매 주문 수 + 미납 결제 요청 수. 실패·취소·만료도 한 건씩 남음 |
| `payment_item` | 결제 안의 이용권 하나 또는 미납 하나 | 결제 항목 | `central_payment` | 결제 수 × 평균 항목 수(이용권 구매는 1, 미납 결제는 1 이상) |
| `refund` | billing의 환불 요청 한 건 | 환불 | `central_payment` | 환불 사유 번호 수. 결제보다 훨씬 적음 |
| `abnormal_cancel` | 끝난 결제에 뒤늦게 확인된 승인을 취소한 기록 | 이상 취소 기록 | `central_payment` | 거래 없음으로 실패 확정한 결제 중 늦은 승인이 확인된 건. 드묾 |
| `status_history` | 결제·환불·이상 취소의 상태 변경 이력 | 상태 변경 이력 | `central_payment` | 결제 한 건에 2~4줄, 환불 한 건에 2줄 |
| `migrated_payment` | 지자체가 모두타로 옮겨 오기 전에 기존 서비스에서 끝난 결제 한 건 | 기존 서비스 결제 | `central_payment` | 옮겨 온 지자체의 완료된 결제 중 보관 기간(5년)이 남고 회원이 모두타 계정에 연결된 것. 개시 뒤에는 늘지 않고 첫 로그인에 따라 3년에 걸쳐 저장 |

실제 숫자는 이용 규모 가정이 정해지면 채웁니다(7장).

## 3. 테이블 정의

'쓰는 기능'의 번호는 아래 기능을 가리킵니다.

| 번호 | 기능 |
|---|---|
| F-PAY-01 | 결제 승인 요청 |
| F-PAY-02 | 결제 화면 취소 |
| F-PAY-03 | 내 결제·환불 내역 조회 |
| F-PAY-04 | 지자체 결제 내역 조회 |
| F-PAY-05 | 결제 생성 |
| F-PAY-06 | 결제 환불 |
| F-PAY-07 | 미결 결제·환불 확인 |
| F-PAY-08 | 결제 상태 조회 |
| F-PAY-09 | 월 대사·환불 대조 자료 제공 |
| F-PAY-10 | 기존 서비스 결제 저장 |

번호는 발급 서비스가 UUIDv7 36자로 만듭니다(규격 1장). `source_id`, `source_item_id`, `refund_reason_id`는 billing이 만든 값을 그대로 저장합니다. 원 업무 번호와 원 업무 항목 번호는 UUIDv7 36자이고, 환불 사유 번호는 이용권 환불이면 UUIDv7 36자, 차액 환불이면 `{대여 번호}:{확정 차수}:{시도 순번}`으로 80자 이하입니다(Billing D-BIL-49).

**pod 2개에서 중복을 막는 장치.** 세 가지를 씁니다. 표의 '보장할 동작' 칸에 어느 것인지 적었습니다.

1. 유일 제약. 같은 원 업무, 같은 환불 사유 번호, 같은 결제의 이상 취소, 같은 원본의 기존 서비스 결제가 두 번 들어가지 않게 합니다.
2. 조건을 건 갱신. 읽은 상태·요청 차수·환불 누계를 `WHERE`에 넣고, 바뀐 행이 1일 때만 다음 일(결제 시뮬레이터 호출, 이벤트 기록)을 합니다. F-PAY-07의 스케줄은 ShedLock으로 한 pod만 실행하지만 이 조건은 그대로 둡니다(공통 규격 10장 `shedlock`).
3. 행 잠금. 승인 요청과 화면 취소는 결제 행을 `FOR UPDATE`로 잠근 뒤 상태와 요청 차수를 확인합니다(3.1).

한 행 안에서 어긋나면 안 되는 조합(상태와 시각, 수단별 금액)은 CHECK로 막습니다. NULL이 될 수 있는 컬럼은 `IS NOT NULL`을 함께 써서 NULL로 빠져나가지 못하게 했습니다.

### 3.1 payment

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `payment_id` | varchar(40) | N | 없음 | 결제 번호. payment가 발급 | F-PAY-01~09 |
| `source_type` | varchar(20) | N | 없음 | 원 업무 종류 | F-PAY-03·04·05·07 |
| `source_id` | varchar(40) | N | 없음 | 원 업무 번호. billing의 구매 주문 번호 또는 미납 결제 요청 번호(Billing D-BIL-49) | F-PAY-05·07 |
| `tenant_id` | varchar(3) | N | 없음 | 지자체 번호. billing이 준 값 | F-PAY-01·04·07·09 |
| `user_id` | varchar(40) | N | 없음 | 회원 번호. billing이 준 값 | F-PAY-01·02·03·08 |
| `amount` | integer | N | 없음 | 결제 금액(원). 항목 금액의 합 | F-PAY-01·05 |
| `mileage_amount` | integer | N | 0 | 마일리지 사용액(P). 가장 최근 승인 요청의 값 | F-PAY-01·08 |
| `card_amount` | integer | N | 없음 | 카드 결제액(원). `amount − mileage_amount` | F-PAY-01·03·04·09 |
| `request_seq` | bigint | N | 0 | 요청 차수. 승인 요청을 받을 때마다 1씩 올림 | F-PAY-01·02·07·08 |
| `last_hold_seq` | bigint | Y | 없음 | mileage에 결제 보류를 마지막으로 요청한 차수. 요청한 적이 없으면 NULL. NULL이 아닐 때만 `request_seq`를 마일리지 마지막 차수로 내보냄(D-PAY-18) | F-PAY-01·02·07·08 |
| `mock_card` | varchar(40) | Y | 없음 | 시민이 고른 모의 카드 값. 결제 시뮬레이터에 넘긴 그대로 | F-PAY-01 |
| `status` | varchar(20) | N | 'PENDING' | 결제 상태 | F-PAY-01~05·07~09 |
| `fail_reason` | varchar(30) | Y | 없음 | 실패 사유. 실패일 때만 값이 있음 | F-PAY-01·07 |
| `expires_at` | timestamptz | N | 없음 | 유효 시각. 생성 시각 + 결제 화면 유효시간(3분) | F-PAY-01·02·05·07 |
| `approval_requested_at` | timestamptz | Y | 없음 | 결제 시뮬레이터에 승인을 요청한 시각. 승인 중으로 바꾸는 갱신에서 함께 기록. 거래 없음 확정 대기시간의 기준 | F-PAY-01·07 |
| `closed_at` | timestamptz | Y | 없음 | 종료 시각. 월 대사의 기준(D-PAY-03) | F-PAY-05·07·09 |
| `check_count` | integer | N | 0 | 거래 조회 확인 횟수. 거래 없음으로 끝낸 뒤의 재조회도 이어서 셈(D-PAY-25) | F-PAY-07 |
| `next_check_at` | timestamptz | Y | 없음 | 다음 확인 시각. 승인 중일 때만 값이 있음 | F-PAY-07 |
| `late_check_at` | timestamptz | Y | 없음 | 거래 없음으로 실패를 확정한 결제를 한 번 더 조회할 시각. 응답이 없으면 다음 재조회 시각으로 미루고, 조회를 마치면 NULL | F-PAY-07 |
| `ops_alerted_at` | timestamptz | Y | 없음 | 확인 10회나 20분을 넘겨 운영 경보 요청을 보낸 시각. 한 번만 보내는 표시 | F-PAY-07 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_payment` | `payment_id` | 결제 식별 | D-PAY-09 |
| UNIQUE | `uq_payment_source` | `(source_type, source_id)` | 원 업무 번호 하나에 결제 하나. pod 2개에서 billing의 재호출이 겹쳐도 한 건만 생김 | R-PAY-01, NF-PAY-02 |
| UNIQUE | `uq_payment_tenant` | `(payment_id, tenant_id)` | 항목·환불·이상 취소의 지자체 번호를 결제와 같게 묶는 FK의 대상 | 0.2, NF-PAY-05 |
| CHECK | `ck_payment_tenant` | `tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |
| CHECK | `ck_payment_source_type` | `source_type IN ('PASS_PURCHASE','ARREARS_PAYMENT')` | 허용된 원 업무 종류만 저장 | R-PAY-01 |
| CHECK | `ck_payment_amount` | `amount > 0` | 0원 결제를 만들지 않음 | D-PAY-02 |
| CHECK | `ck_payment_split` | `mileage_amount >= 0 AND card_amount >= 0 AND mileage_amount + card_amount = amount` | 두 수단의 합이 결제 금액과 같고 카드액이 음수가 되지 않음 | R-PAY-02, D-PAY-05 |
| CHECK | `ck_payment_status` | `status IN ('PENDING','APPROVING','SUCCEEDED','FAILED','CANCELED','EXPIRED')` | 허용된 상태만 저장 | R-PAY-03 |
| CHECK | `ck_payment_count` | `request_seq >= 0 AND check_count >= 0` | 차수와 횟수가 음수가 되지 않음 | D-PAY-13 |
| CHECK | `ck_payment_hold_seq` | `last_hold_seq IS NULL OR (last_hold_seq >= 1 AND last_hold_seq <= request_seq)` | 보류 차수가 요청 차수를 넘지 않음 | D-PAY-18 |
| CHECK | `ck_payment_hold_used` | `mileage_amount = 0 OR (last_hold_seq IS NOT NULL AND last_hold_seq = request_seq)` | 마일리지를 쓰는 요청은 그 차수로 보류를 요청한 기록이 있음. 보류 기록 없이 사용액만 남은 채 종료되지 않음 | R-PAY-01, D-PAY-18 |
| CHECK | `ck_payment_closed` | `(status IN ('SUCCEEDED','FAILED','CANCELED','EXPIRED')) = (closed_at IS NOT NULL)` | 결제 종료에만 종료 시각이 있음. 월 대사에서 빠지는 성공 결제가 없음 | D-PAY-03 |
| CHECK | `ck_payment_fail` | `(status = 'FAILED') = (fail_reason IS NOT NULL) AND (fail_reason IS NULL OR fail_reason IN ('DECLINED','NO_TRANSACTION'))` | 실패에만 사유가 있고 허용된 사유만 저장 | R-PAY-03 |
| CHECK | `ck_payment_approving` | `(status = 'APPROVING') = (next_check_at IS NOT NULL) AND (status NOT IN ('APPROVING','FAILED') OR (card_amount > 0 AND mock_card IS NOT NULL AND approval_requested_at IS NOT NULL AND request_seq >= 1))` | 승인 중이면 다음 확인 시각이 꼭 있어 확인에서 빠지지 않음. 승인 중과 실패는 카드 승인을 요청한 결제뿐 | R-PAY-03, D-PAY-13 |
| CHECK | `ck_payment_succeeded` | `status <> 'SUCCEEDED' OR (request_seq >= 1 AND (card_amount = 0 OR (mock_card IS NOT NULL AND approval_requested_at IS NOT NULL)))` | 성공은 승인 요청을 받은 결제뿐. 카드 결제액이 있으면 승인을 요청한 기록이 있음 | R-PAY-02, D-PAY-02 |
| CHECK | `ck_payment_unapproved` | `status NOT IN ('PENDING','CANCELED','EXPIRED') OR approval_requested_at IS NULL` | 승인을 요청한 결제는 결제 대기로 돌아가거나 사용자 취소·만료로 끝나지 않음 | R-PAY-03, D-PAY-04 |
| CHECK | `ck_payment_late` | `late_check_at IS NULL OR (status = 'FAILED' AND fail_reason IS NOT NULL AND fail_reason = 'NO_TRANSACTION')` | 늦은 승인 재조회는 거래 없음으로 실패한 결제에만 | D-PAY-04 |
| INDEX | `ix_payment_user` | `(user_id, created_at DESC)` | 내 결제 내역 | D-PAY-08 |
| INDEX | `ix_payment_tenant` | `(tenant_id, created_at DESC)` | 지자체 결제 내역 | D-PAY-08 |
| INDEX | `ix_payment_month` | `(tenant_id, closed_at) WHERE status = 'SUCCEEDED'` | 월 합계와 항목 목록 | D-PAY-06·15 |
| INDEX | `ix_payment_expire` | `(expires_at) WHERE status = 'PENDING'` | 만료 처리(F-PAY-07 1단계) | D-PAY-13 |
| INDEX | `ix_payment_check` | `(next_check_at) WHERE status = 'APPROVING'` | 승인 확인(F-PAY-07 2단계) | D-PAY-13 |
| INDEX | `ix_payment_late` | `(late_check_at) WHERE late_check_at IS NOT NULL` | 늦은 승인 재조회(F-PAY-07 E2) | D-PAY-04 |

**상태를 바꾸는 방법.** 승인 요청과 화면 취소는 결제 행을 `SELECT … FOR UPDATE`로 잠근 뒤 상태와 요청 차수를 확인하고 같은 트랜잭션에서 바꿉니다. 상태나 차수가 맞지 않으면 다른 요청이 먼저 처리한 것이므로 현재 상태를 돌려줍니다(부록 B.1, NF-PAY-02). 읽은 차수를 조건으로 건 갱신만 쓰면, 취소하려는 사이 새 승인 요청이 차수를 올렸을 때 결제 대기인데도 취소가 0행이 되므로 행을 먼저 잠급니다. 유효 시각은 잠근 다음에 읽은 DB 시각으로 판정합니다. mileage와 결제 시뮬레이터는 잠금을 푼 뒤(커밋한 뒤) 부릅니다. F-PAY-07은 `UPDATE … WHERE payment_id = ? AND status = ? AND request_seq = ?`처럼 읽은 값을 조건으로 겁니다. 바뀐 행이 0이면 다음 주기에 다시 봅니다. 종료 상태에서는 어떤 갱신도 `status`를 바꾸지 않습니다(R-PAY-03). F-PAY-07의 스케줄은 ShedLock으로 한 pod만 실행하고, 잠금이 풀린 뒤에도 이 조건부 갱신으로 한 번만 반영합니다. 두 pod가 같은 건을 집으면 거래 조회가 두 번 나갈 수 있지만 조회는 상태를 바꾸지 않습니다.

**승인 요청을 기록하는 순서(F-PAY-01 2~4단계).** 2단계는 `request_seq`를 1 올리면서 `mileage_amount`, `card_amount`, `mock_card`를 이번 요청의 값으로 바꾸고, 사용액이 0P보다 크면 `last_hold_seq`를 새 차수로 함께 적습니다(`ck_payment_hold_used`). 이 갱신을 커밋한 뒤 mileage를 부릅니다. 4단계는 행을 다시 잠그고 결제 대기이면서 `request_seq`가 내 차수일 때만 승인 중으로 바꾸면서 `approval_requested_at`과 `next_check_at`을 적고, 같은 트랜잭션에서 항목별 배분을 저장합니다. 카드 결제액이 0원이면 같은 조건으로 바로 성공으로 바꿉니다. 승인 중으로 바꾼 요청만 결제 시뮬레이터를 부르므로, 같은 결제의 승인 요청이 pod 2개에 겹쳐도 나중 차수 하나만 승인으로 갑니다. mileage가 거절하거나 답하지 않은 요청의 사용액은 결제 대기인 행에 남지만 다음 요청이 덮어씁니다. 그대로 사용자 취소나 만료로 끝나면 mileage는 마지막 차수로 보류를 풉니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `source_type` | PASS_PURCHASE | 이용권 구매 | R-PAY-01 |
| `source_type` | ARREARS_PAYMENT | 미납 결제 | R-PAY-01 |
| `status` | PENDING | 결제 대기 | R-PAY-03 |
| `status` | APPROVING | 승인 중 | R-PAY-03 |
| `status` | SUCCEEDED | 성공 | R-PAY-03 |
| `status` | FAILED | 실패 | R-PAY-03 |
| `status` | CANCELED | 사용자 취소 | R-PAY-03 |
| `status` | EXPIRED | 만료 | R-PAY-03 |
| `fail_reason` | DECLINED | 결제 시뮬레이터가 승인을 거절(F-PAY-01 E4) | R-PAY-03 |
| `fail_reason` | NO_TRANSACTION | 거래 조회에 거래가 없어 실패로 확정 | R-PAY-03 |

### 3.2 payment_item

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `payment_item_id` | varchar(40) | N | 없음 | 항목 번호. payment가 발급 | F-PAY-05·06·09 |
| `payment_id` | varchar(40) | N | 없음 | 결제 번호 | F-PAY-01·05·06 |
| `tenant_id` | varchar(3) | N | 없음 | 지자체 번호. 결제와 같은 값 | F-PAY-04·09 |
| `item_seq` | integer | N | 없음 | 결제 안의 순서(1부터). billing이 준 순서 그대로 저장. 마일리지를 나눌 때 금액이 같은 항목의 순서로 씀(D-PAY-05) | F-PAY-01·05 |
| `item_type` | varchar(20) | N | 없음 | 항목 종류 | F-PAY-04·05·09 |
| `source_item_id` | varchar(40) | N | 없음 | 원 업무 항목 번호. billing이 준 값. 이용권 구매면 구매 주문 번호, 미납 납부면 미납 번호(Billing D-BIL-49) | F-PAY-05 |
| `amount` | integer | N | 없음 | 항목 금액(원) | F-PAY-01·05·06·09 |
| `mileage_amount` | integer | Y | 없음 | 이 항목의 마일리지 사용액(P). 승인 요청에서 나누기 전에는 NULL | F-PAY-01·06·09 |
| `card_amount` | integer | Y | 없음 | 이 항목의 카드 결제액(원). 나누기 전에는 NULL | F-PAY-01·06·09 |
| `refunded_card_amount` | integer | N | 0 | 카드 취소액 누계(원). 처리 중과 완료 환불의 카드 취소액을 더한 값(D-PAY-17·19) | F-PAY-06·07 |
| `refunded_mileage_amount` | integer | N | 0 | 마일리지 복구액 누계(P). 처리 중과 완료 환불의 마일리지 복구액을 더한 값(D-PAY-17·19) | F-PAY-06·07 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_payment_item` | `payment_item_id` | 항목 식별 | D-PAY-09 |
| FK | `fk_payment_item_payment` | `(payment_id, tenant_id) → payment(payment_id, tenant_id)` | 결제의 항목. 결제 없는 항목이 생기지 않고 항목의 지자체 번호가 결제와 같음. 삭제는 보존 기간이 끝난 결제와 함께(6장) | D-PAY-09, 0.2 |
| UNIQUE | `uq_item_seq` | `(payment_id, item_seq)` | 한 결제 안에서 순서가 겹치지 않음. 결제의 항목 조회에도 씀 | D-PAY-05 |
| UNIQUE | `uq_item_source` | `(payment_id, source_item_id)` | 같은 원 업무 항목이 한 결제에 두 번 들어가지 않음(F-PAY-05 E1의 입력 비교 기준) | R-PAY-01 |
| UNIQUE | `uq_item_scope` | `(payment_item_id, payment_id, tenant_id)` | 환불이 가리킨 항목이 그 결제의 항목인지 묶는 FK의 대상 | D-PAY-17 |
| CHECK | `ck_item_tenant` | `tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |
| CHECK | `ck_item_type` | `item_type IN ('PASS','ARREARS')` | 허용된 항목 종류만 저장 | 0.2 |
| CHECK | `ck_item_amount` | `amount > 0 AND item_seq >= 1` | 0원 항목을 만들지 않고 순서는 1부터 | D-PAY-02 |
| CHECK | `ck_item_split` | `(mileage_amount IS NULL) = (card_amount IS NULL) AND (mileage_amount IS NULL OR (mileage_amount >= 0 AND card_amount >= 0 AND mileage_amount + card_amount = amount))` | 나누기 전에는 둘 다 비고, 나눈 뒤에는 합이 항목 금액과 같으며 카드액이 음수가 되지 않음. 한쪽만 빈 값은 막음 | R-PAY-02, D-PAY-05, NF-PAY-04 |
| CHECK | `ck_item_refund_card` | `refunded_card_amount >= 0 AND refunded_card_amount <= COALESCE(card_amount, 0)` | 카드 취소 누계가 이 항목의 카드 결제액을 넘지 않음 | R-PAY-04, D-PAY-19 |
| CHECK | `ck_item_refund_mileage` | `refunded_mileage_amount >= 0 AND refunded_mileage_amount <= COALESCE(mileage_amount, 0)` | 마일리지 복구 누계가 이 항목의 마일리지 사용액을 넘지 않음 | R-PAY-04, D-PAY-19 |

두 누계는 항목의 수단별 배분액을 넘지 못하므로 `bigint`가 아닌 `integer`로 둡니다. 두 수단별 제약을 함께 지키면 누계의 합이 항목 금액을 넘지 않습니다(NF-PAY-04). 항목 금액의 합이 결제 금액과 같은지는 여러 행에 걸친 조건이라 F-PAY-05가 결제와 항목을 한 트랜잭션에서 넣을 때 확인합니다. 항목은 넣은 뒤 금액과 종류를 바꾸지 않습니다.

**환불 누계를 바꾸는 방법(F-PAY-06 2~3단계).** 환불 한 건은 한 트랜잭션에서 아래 순서로 접수합니다.

1. 항목의 `card_amount`, `mileage_amount`, 두 누계를 읽어 카드 잔액 C와 포인트 잔액 P를 구합니다. 환불 금액 R이 C + P보다 크면 거절합니다(F-PAY-06 E1).
2. R-PAY-04의 산식으로 마일리지 복구액 m과 카드 취소액 c(= R − m)를 정합니다.
3. `UPDATE payment_item SET refunded_card_amount = refunded_card_amount + :c, refunded_mileage_amount = refunded_mileage_amount + :m WHERE payment_item_id = ? AND refunded_card_amount = :읽은 값 AND refunded_mileage_amount = :읽은 값`. 바뀐 행이 0이면 그사이 다른 환불이 누계를 바꾼 것이므로 F-PAY-06 1단계(같은 환불 사유 번호의 환불이 있는지)부터 다시 합니다.
4. 같은 트랜잭션에서 `refund` 행에 c와 m을 저장합니다. `uq_refund_reason`에 걸리면 3번의 갱신까지 함께 되돌리고 먼저 저장된 환불을 돌려줍니다.

행을 잠가 두지 않고 읽은 값을 조건으로 건 갱신으로 처리합니다. 같은 항목의 환불이 pod 2개에 동시에 와도 한쪽만 3번에 성공하고, 다른 쪽은 바뀐 잔액으로 다시 계산합니다. 그래도 한도를 넘는 값은 두 CHECK가 막습니다. 환불이 실패로 확정되면 그 `refund` 행의 c와 m만큼만 두 누계를 내립니다. 다른 환불의 배분은 바꾸지 않습니다. 같은 환불 사유 번호가 다시 오면 계산하지 않고 `refund`에 저장한 배분을 돌려줍니다(D-PAY-19).

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `item_type` | PASS | 이용권 | 0.2 |
| `item_type` | ARREARS | 미납 납부. 초과 요금과 도난 요금을 나누지 않음 | 0.2 |

### 3.3 refund

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `refund_id` | varchar(40) | N | 없음 | 환불 번호. payment가 발급. 결제 시뮬레이터 취소의 멱등 키 | F-PAY-06·07·09 |
| `refund_reason_id` | varchar(80) | N | 없음 | 환불 사유 번호. billing이 준 값. 이용권 환불이면 환불 시도 번호, 차액 환불이면 `{대여 번호}:{확정 차수}:{시도 순번}`(Billing D-BIL-49) | F-PAY-06·07 |
| `payment_id` | varchar(40) | N | 없음 | 원 결제 번호 | F-PAY-06·09 |
| `payment_item_id` | varchar(40) | N | 없음 | 원 결제의 항목 번호 | F-PAY-06·09 |
| `tenant_id` | varchar(3) | N | 없음 | 지자체 번호. 원 결제와 같은 값 | F-PAY-04·09 |
| `user_id` | varchar(40) | N | 없음 | 회원 번호. 원 결제의 값을 복사 | F-PAY-03 |
| `amount` | integer | N | 없음 | 환불 금액(원) | F-PAY-03·06·09 |
| `card_cancel_amount` | integer | N | 없음 | 카드 취소액(원). 접수할 때 정한 배분 | F-PAY-03·06·09 |
| `mileage_restore_amount` | integer | N | 없음 | 마일리지 복구액(P). 접수할 때 정한 배분 | F-PAY-03·06·09 |
| `status` | varchar(20) | N | 'PROCESSING' | 환불 상태 | F-PAY-03·06·07 |
| `fail_reason` | varchar(30) | Y | 없음 | 실패 사유. EV-PAY-03에 담음 | F-PAY-06·07 |
| `decline_reason` | varchar(20) | Y | 없음 | 취소 거절 사유. 결제 시뮬레이터가 준 값 그대로. 실패일 때만 있고 받지 못했으면 NULL. EV-PAY-03에 담음(D-PAY-21) | F-PAY-06·07 |
| `accepted_at` | timestamptz | N | 없음 | 접수 시각 | F-PAY-06·07·09 |
| `cancel_requested_at` | timestamptz | Y | 없음 | 결제 시뮬레이터에 취소를 마지막으로 요청한 시각. NULL이면 아직 요청하지 않음 | F-PAY-06·07 |
| `completed_at` | timestamptz | Y | 없음 | 완료 시각. 카드 취소가 확정된 시각(카드 취소액이 0원이면 접수 시각). 월 대사와 하루 대조의 기준(D-PAY-03) | F-PAY-06·07·09 |
| `failed_at` | timestamptz | Y | 없음 | 실패로 확정한 시각 | F-PAY-06·07 |
| `check_count` | integer | N | 0 | 거래 조회 확인 횟수 | F-PAY-07 |
| `next_check_at` | timestamptz | Y | 없음 | 다음 확인 시각. 처리 중일 때만 값이 있음. 접수할 때는 접수 시각 + 1분 | F-PAY-07 |
| `ops_alerted_at` | timestamptz | Y | 없음 | 확인 10회나 20분을 넘겨 운영 경보 요청을 보낸 시각 | F-PAY-07 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_refund` | `refund_id` | 환불 식별 | D-PAY-14 |
| FK | `fk_refund_payment` | `payment_id → payment(payment_id)` | 원 결제. 원 결제 없는 환불이 생기지 않음 | D-PAY-14 |
| FK | `fk_refund_payment_item` | `(payment_item_id, payment_id, tenant_id) → payment_item(payment_item_id, payment_id, tenant_id)` | 환불 대상 항목. 항목 단위로 환불을 묶음. 다른 결제의 항목이나 다른 지자체 번호로 환불이 생기지 않음 | D-PAY-17, NF-PAY-05 |
| UNIQUE | `uq_refund_reason` | `(refund_reason_id)` | 환불 사유 번호 하나에 환불 하나. billing의 재호출이 겹쳐도 한 건만 생김 | NF-PAY-02, D-PAY-14 |
| CHECK | `ck_refund_tenant` | `tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |
| CHECK | `ck_refund_split` | `amount > 0 AND card_cancel_amount >= 0 AND mileage_restore_amount >= 0 AND card_cancel_amount + mileage_restore_amount = amount` | 두 몫의 합이 환불 금액과 같음 | R-PAY-04, D-PAY-19 |
| CHECK | `ck_refund_status` | `status IN ('PROCESSING','COMPLETED','FAILED')` | 허용된 상태만 저장 | D-PAY-14 |
| CHECK | `ck_refund_closed` | `(status = 'COMPLETED') = (completed_at IS NOT NULL) AND (status = 'FAILED') = (failed_at IS NOT NULL) AND (status = 'FAILED') = (fail_reason IS NOT NULL) AND (fail_reason IS NULL OR fail_reason = 'CANCEL_DECLINED')` | 완료에만 완료 시각이, 실패에만 실패 시각과 사유가 있음. 대조에서 빠지는 완료 환불이 없음 | D-PAY-03·07 |
| CHECK | `ck_refund_decline` | `decline_reason IS NULL OR (status = 'FAILED' AND decline_reason IN ('NOT_APPROVED','OVER_AMOUNT','ANOMALY'))` | 취소 거절 사유는 실패한 환불에만 있고 허용된 값만 저장 | D-PAY-21 |
| CHECK | `ck_refund_check` | `(status = 'PROCESSING') = (next_check_at IS NOT NULL) AND check_count >= 0` | 처리 중이면 다음 확인 시각이 꼭 있어 취소 요청과 확인에서 빠지지 않음 | D-PAY-13 |
| CHECK | `ck_refund_card` | `(card_cancel_amount > 0 OR (status = 'COMPLETED' AND cancel_requested_at IS NULL AND completed_at IS NOT NULL AND completed_at = accepted_at)) AND (status = 'PROCESSING' OR card_cancel_amount = 0 OR cancel_requested_at IS NOT NULL)` | 카드 취소액이 0원이면 취소 요청 없이 접수 시각에 완료. 카드 취소액이 있으면 취소를 요청한 뒤에만 완료·실패 | R-PAY-04, D-PAY-14 |
| INDEX | `ix_refund_payment` | `(payment_id)` | 결제별 환불 목록 | D-PAY-08 |
| INDEX | `ix_refund_tenant` | `(tenant_id, accepted_at DESC)` | 지자체 환불 내역(F-PAY-04) | D-PAY-08 |
| INDEX | `ix_refund_month` | `(tenant_id, completed_at) WHERE status = 'COMPLETED'` | 월 합계와 하루 환불 대조 | D-PAY-06·15 |
| INDEX | `ix_refund_check` | `(next_check_at) WHERE status = 'PROCESSING'` | 취소 요청과 취소 확인(F-PAY-07 3·4단계) | D-PAY-13 |

**상태를 바꾸는 방법.** `UPDATE … WHERE refund_id = ? AND status = 'PROCESSING'`. 완료나 실패로 바뀐 행이 1일 때만 같은 트랜잭션에서 EV-PAY-02·03을 아웃박스에 넣고, 실패면 항목의 두 누계를 내립니다. 결제 시뮬레이터 취소는 환불 번호가 멱등 키라 두 pod가 같은 건을 집어 요청이 두 번 나가도 결과가 같습니다.

원 결제가 성공인지는 다른 테이블의 조건이라 접수할 때 확인합니다. 성공은 종료 상태라 그 뒤에 바뀌지 않으므로 확인과 저장 사이에 어긋나지 않습니다(R-PAY-03).

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `status` | PROCESSING | 처리 중 | R-PAY-04 |
| `status` | COMPLETED | 완료 | R-PAY-04 |
| `status` | FAILED | 실패 | R-PAY-04 |
| `fail_reason` | CANCEL_DECLINED | 결제 시뮬레이터가 취소를 거절(F-PAY-06 E2) | D-PAY-07 |
| `decline_reason` | NOT_APPROVED | 승인되지 않았거나 기록이 없는 결제 | D-PAY-21 |
| `decline_reason` | OVER_AMOUNT | 취소 누계가 승인액을 넘음 | D-PAY-21 |
| `decline_reason` | ANOMALY | 취소 거절 재현(Simulator R-SIM-04) | D-PAY-21 |

### 3.4 abnormal_cancel

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `payment_id` | varchar(40) | N | 없음 | 늦은 승인이 확인된 결제 번호 | F-PAY-07 |
| `cancel_id` | varchar(40) | N | 없음 | 취소에 쓰는 번호. 환불 번호와 같은 방식으로 발급하지만 `refund`에는 넣지 않음(D-PAY-04) | F-PAY-07 |
| `tenant_id` | varchar(3) | N | 없음 | 지자체 번호. 원 결제와 같은 값 | F-PAY-07 |
| `amount` | integer | N | 없음 | 취소할 승인액(원). 그 결제의 카드 결제액 | F-PAY-07 |
| `detected_at` | timestamptz | N | 없음 | 늦은 승인을 발견한 시각 | F-PAY-07 |
| `cancel_requested_at` | timestamptz | Y | 없음 | 취소를 마지막으로 요청한 시각 | F-PAY-07 |
| `result` | varchar(20) | N | 'PENDING' | 취소 결과 | F-PAY-07 |
| `result_at` | timestamptz | Y | 없음 | 결과를 확정한 시각 | F-PAY-07 |
| `decline_reason` | varchar(20) | Y | 없음 | 취소 거절 사유. 결과가 거절일 때만 있고 받지 못했으면 NULL. 거절 경보의 본문에 담음(D-PAY-21) | F-PAY-07 |
| `check_count` | integer | N | 0 | 확인 횟수 | F-PAY-07 |
| `next_check_at` | timestamptz | Y | 없음 | 다음 확인 시각. 결과가 PENDING일 때만 값이 있음 | F-PAY-07 |
| `ops_alerted_at` | timestamptz | Y | 없음 | 결과를 모른 채 확인 10회나 20분을 넘겨 운영 경보 요청을 보낸 시각. 한 번만 보내는 표시(D-PAY-20) | F-PAY-07 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_abnormal_cancel` | `payment_id` | 결제 하나에 이상 취소 하나. pod 2개가 같은 늦은 승인을 발견해도 한 건만 들어감 | D-PAY-04 |
| FK | `fk_abnormal_cancel_payment` | `(payment_id, tenant_id) → payment(payment_id, tenant_id)` | 이상 취소. 원 결제 없는 이상 취소가 생기지 않고 지자체 번호가 결제와 같음 | D-PAY-04 |
| UNIQUE | `uq_abnormal_cancel_id` | `(cancel_id)` | 취소 번호가 겹치지 않음 | D-PAY-04 |
| CHECK | `ck_abnormal_tenant` | `tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |
| CHECK | `ck_abnormal_result` | `amount > 0 AND result IN ('PENDING','CANCELED','REJECTED')` | 허용된 결과만 저장 | D-PAY-16 |
| CHECK | `ck_abnormal_closed` | `(result = 'PENDING') = (result_at IS NULL) AND (result = 'PENDING') = (next_check_at IS NOT NULL) AND (result = 'PENDING' OR cancel_requested_at IS NOT NULL) AND check_count >= 0` | 결과를 모르는 동안에는 다음 확인 시각이 꼭 있어 취소 요청과 확인에서 빠지지 않음. 취소를 요청한 뒤에만 결과를 확정 | D-PAY-04·13·16 |
| CHECK | `ck_abnormal_decline` | `decline_reason IS NULL OR (result = 'REJECTED' AND decline_reason IN ('NOT_APPROVED','OVER_AMOUNT','ANOMALY'))` | 취소 거절 사유는 거절된 이상 취소에만 있고 허용된 값만 저장 | D-PAY-21 |
| INDEX | `ix_abnormal_check` | `(next_check_at) WHERE result = 'PENDING'` | 취소 요청과 확인(F-PAY-07 E2) | D-PAY-13 |

늦은 승인을 발견하면 `INSERT … ON CONFLICT (payment_id) DO NOTHING`으로 번호를 먼저 저장하고, 같은 트랜잭션에서 `payment.late_check_at`을 비웁니다. 결과는 `UPDATE … WHERE payment_id = ? AND result = 'PENDING'`으로 바꾸고, 바뀐 행이 1일 때만 운영 경보 요청(EV-COM-01)을 아웃박스에 넣습니다. 발견해 번호를 저장한 때에는 경보를 넣지 않습니다(D-PAY-22). 원 결제의 `status`는 바꾸지 않습니다(R-PAY-03). 원 결제가 성공이 아닌 종료인지는 다른 테이블의 조건이라 발견할 때 확인합니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `result` | PENDING | 취소를 요청하지 않았거나 결과를 모름 | D-PAY-04 |
| `result` | CANCELED | 취소됨. ROOT에 운영 경보 요청 | D-PAY-04 |
| `result` | REJECTED | 취소가 거절됨. 다시 요청하지 않고 ROOT에 운영 경보 요청 | D-PAY-16 |
| `decline_reason` | NOT_APPROVED | 승인되지 않았거나 기록이 없는 결제 | D-PAY-21 |
| `decline_reason` | OVER_AMOUNT | 취소 누계가 승인액을 넘음 | D-PAY-21 |
| `decline_reason` | ANOMALY | 취소 거절 재현(Simulator R-SIM-04) | D-PAY-21 |

### 3.5 status_history

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `history_id` | bigint | N | 자동 증가 | 이력 순번. 바깥에 내보내지 않음 | 공통 |
| `target_type` | varchar(20) | N | 없음 | 대상 종류 | F-PAY-01·02·05·06·07 |
| `target_id` | varchar(40) | N | 없음 | 결제 번호, 환불 번호 또는 이상 취소의 결제 번호 | F-PAY-01·02·05·06·07 |
| `tenant_id` | varchar(3) | N | 없음 | 지자체 번호 | 공통 |
| `from_status` | varchar(20) | Y | 없음 | 이전 상태. 처음 만들 때는 NULL | F-PAY-01·02·05·06·07 |
| `to_status` | varchar(20) | N | 없음 | 바뀐 상태 | F-PAY-01·02·05·06·07 |
| `actor_type` | varchar(20) | N | 없음 | 처리 주체 | F-PAY-01·02·05·06·07 |
| `actor_id` | varchar(40) | Y | 없음 | 시민이면 회원 번호. 서비스와 시스템이면 NULL | F-PAY-01·02 |
| `occurred_at` | timestamptz | N | 없음 | 상태가 바뀐 시각 | F-PAY-01·02·05·06·07 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_status_history` | `history_id` | 이력 식별 | NF-PAY-06 |
| CHECK | `ck_history_tenant` | `tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |
| CHECK | `ck_history_type` | `target_type IN ('PAYMENT','REFUND','ABNORMAL_CANCEL') AND actor_type IN ('CITIZEN','BILLING','SYSTEM')` | 허용된 값만 저장 | NF-PAY-06 |
| CHECK | `ck_history_actor` | `(actor_type = 'CITIZEN') = (actor_id IS NOT NULL)` | 시민이 처리한 줄에만 회원 번호가 있고, 시민이 처리한 줄에는 꼭 있음 | NF-PAY-06 |
| INDEX | `ix_history_target` | `(target_type, target_id, occurred_at)` | 대상별 이력 조회 | NF-PAY-06 |

상태를 바꾸는 갱신과 같은 트랜잭션에서 한 줄을 넣습니다. 고치거나 지우지 않으므로 `updated_at`은 생성 시각과 같습니다(NF-PAY-06). 세 대상을 함께 담으므로 FK를 걸지 않습니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `target_type` | PAYMENT | 결제 | NF-PAY-06 |
| `target_type` | REFUND | 환불 | NF-PAY-06 |
| `target_type` | ABNORMAL_CANCEL | 이상 취소 | NF-PAY-06 |
| `actor_type` | CITIZEN | 시민(F-PAY-01·02) | NF-PAY-06 |
| `actor_type` | BILLING | billing의 호출(F-PAY-05·06) | NF-PAY-06 |
| `actor_type` | SYSTEM | 스케줄과 결제 시뮬레이터 응답 처리(F-PAY-01·06·07) | NF-PAY-06 |

### 3.6 migrated_payment

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `payment_id` | varchar(40) | N | 없음 | 결제 번호. payment가 발급하는 UUIDv7. `payment`의 번호와 겹치지 않음 | F-PAY-03·10 |
| `reflect_request_id` | varchar(40) | N | 없음 | 반영 요청 번호. integration이 준 값 | F-PAY-10 |
| `tenant_id` | varchar(3) | N | 없음 | 지자체 번호 | F-PAY-03·10 |
| `user_id` | varchar(40) | N | 없음 | 모두타 회원 번호. 탈퇴한 뒤에도 그대로 둠(D-PAY-28) | F-PAY-03·10 |
| `legacy_org_id` | varchar(40) | N | 없음 | 기존 기관 식별값(`legacyOrgId`). 영문 대문자·숫자·밑줄 | F-PAY-10 |
| `source_system_id` | varchar(40) | N | 없음 | 기존 시스템 식별값. 영문 대문자·숫자·밑줄 | F-PAY-10 |
| `legacy_payment_id` | varchar(80) | N | 없음 | 기존 결제 번호 | F-PAY-10 |
| `source_pass_id` | varchar(80) | Y | 없음 | 기존 이용권 번호. 선택값 | F-PAY-10 |
| `product_name` | varchar(100) | N | 없음 | 상품 이름 | F-PAY-03·10 |
| `amount` | integer | N | 없음 | 실제로 낸 금액(원) | F-PAY-03·10 |
| `closed_at` | timestamptz | N | 없음 | 결제 시각. 원본이 날짜까지만 있으면 그날 한국 시간 0시 | F-PAY-03·10 |
| `closed_at_precision` | varchar(10) | N | 없음 | 결제 시각의 정밀도 | F-PAY-03·10 |
| `legacy_method` | varchar(40) | N | 없음 | 지자체가 적은 결제 수단 | F-PAY-03·10 |
| `method_type` | varchar(20) | N | 없음 | 기존 결제 수단의 공통 분류. 값 목록은 미정(7장) | F-PAY-03·10 |
| `status` | varchar(20) | N | 'SUCCEEDED' | 결제 상태. 늘 성공. 환불한 결제도 같음 | F-PAY-03·10 |
| `refund_completed_at` | timestamptz | Y | 없음 | 환불 시각. 환불한 결제만. 원본이 날짜까지만 있으면 그날 한국 시간 0시 | F-PAY-03·10 |
| `refund_completed_at_precision` | varchar(10) | Y | 없음 | 환불 시각의 정밀도 | F-PAY-03·10 |
| `refund_amount` | integer | Y | 없음 | 환불 금액(원) | F-PAY-03·10 |
| `content_hash` | varchar(64) | N | 없음 | 받은 내용의 해시. 같은 번호나 같은 원본이 다른 내용으로 오면 거절 | F-PAY-10 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_migrated_payment` | `payment_id` | 기존 서비스 결제 식별 | D-PAY-26 |
| UNIQUE | `uq_migpay_request` | `(reflect_request_id)` | 반영 요청 번호 하나에 한 건. 저장 결과 조회에도 씀 | D-PAY-27 |
| UNIQUE | `uq_migpay_origin` | `(legacy_org_id, source_system_id, legacy_payment_id)` | 같은 원본은 한 번만 저장. 반영 요청 번호가 달라도, 지자체 번호가 바뀌어도, 두 요청이 동시에 와도 한 건 | D-PAY-27, NF-PAY-02, Integration R-ITG-05 |
| CHECK | `ck_migpay_tenant` | `tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |
| CHECK | `ck_migpay_code` | `legacy_org_id ~ '^[A-Z0-9_]{1,40}$' AND source_system_id ~ '^[A-Z0-9_]{1,40}$' AND method_type ~ '^[A-Z0-9_]{1,20}$'` | 기존 기관·시스템 식별값과 결제 수단 분류의 형식 | F-PAY-10 |
| CHECK | `ck_migpay_status` | `status = 'SUCCEEDED'` | 완료된 결제만 저장 | D-PAY-26 |
| CHECK | `ck_migpay_amount` | `amount > 0` | 0원 결제를 저장하지 않음 | F-PAY-10 |
| CHECK | `ck_migpay_precision` | `closed_at_precision IN ('SECOND','DATE') AND (closed_at_precision = 'SECOND' OR (closed_at AT TIME ZONE 'Asia/Seoul')::time = '00:00') AND (refund_completed_at_precision IS NULL OR (refund_completed_at_precision IN ('SECOND','DATE') AND (refund_completed_at_precision = 'SECOND' OR (refund_completed_at AT TIME ZONE 'Asia/Seoul')::time = '00:00')))` | 허용된 정밀도만 저장. 날짜까지만 있는 시각은 한국 시간 0시 | D-PAY-29 |
| CHECK | `ck_migpay_refund` | `(refund_completed_at IS NULL) = (refund_amount IS NULL) AND (refund_completed_at IS NULL) = (refund_completed_at_precision IS NULL) AND (refund_amount IS NULL OR (refund_amount > 0 AND refund_amount <= amount))` | 환불의 세 값은 함께 있거나 함께 없음. 환불 금액이 결제 금액을 넘지 않음 | F-PAY-10 |
| CHECK | `ck_migpay_refund_order` | `refund_completed_at IS NULL OR refund_completed_at >= closed_at OR ((closed_at_precision = 'DATE' OR (refund_completed_at_precision IS NOT NULL AND refund_completed_at_precision = 'DATE')) AND (refund_completed_at AT TIME ZONE 'Asia/Seoul')::date >= (closed_at AT TIME ZONE 'Asia/Seoul')::date)` | 환불이 결제보다 빠르지 않음. 하나라도 날짜까지만 있으면 한국 날짜로 비교하고 같은 날은 받음 | D-PAY-29 |
| INDEX | `ix_migpay_user` | `(user_id, closed_at DESC)` | 내 결제 내역 | D-PAY-29 |

`payment`와 FK로 잇지 않습니다. 저장한 뒤 바꾸지 않으므로 `status_history`에 이력을 남기지 않고 아웃박스에도 넣지 않습니다(R-PAY-07). `updated_at`은 생성 시각과 같습니다.

저장은 이 순서로 합니다(D-PAY-27).

1. `reflect_request_id`로 찾고, 없으면 원본 세 컬럼으로 찾습니다. 있으면 `content_hash`를 비교하고 다르면 거절합니다. `reflect_request_id`로 찾은 건은 `tenant_id`와 `user_id`도 비교하고, 하나라도 다르면 거절합니다. 원본으로 찾은 건은 `user_id`를 비교하고, 다르면 최종 거절로 답합니다(F-PAY-10 E4). 모두 같으면 처음 건을 답합니다.
2. 없으면 보관 기간을 확인합니다. `GREATEST(closed_at, refund_completed_at)`에 한국 시간으로 5년을 더한 때가 지났으면 저장하지 않고 최종 거절로 답합니다.
3. `INSERT … ON CONFLICT DO NOTHING`으로 넣습니다. 들어간 행이 0이면 동시에 온 요청이 먼저 저장한 것이므로 1을 다시 합니다.

최종 거절과 다른 반영 요청 번호로 온 같은 원본의 번호는 저장하지 않습니다. 보관 기간이 지난 최종 거절은 integration이 가진 시각으로 알 수 있어 남기지 않습니다(D-PAY-28). 회원 번호가 다른 최종 거절은 저장한 건이 있는 동안 다시 와도 같은 답이 나오고, 그 건을 지운 뒤에는 보관 기간이 지나 역시 최종 거절입니다. 저장 결과 조회는 `tenant_id`와 `reflect_request_id` 목록으로 찾고, 행이 없으면 '없음'입니다.

`content_hash`는 기존 기관 식별값, 기존 시스템 식별값, 기존 결제 번호, 기존 이용권 번호, 상품 이름, 결제 금액, 결제 시각, 결제 시각의 정밀도, 기존 결제 수단, 환불 시각, 환불 시각의 정밀도, 환불 금액을 이 순서로 줄바꿈(LF)으로 이어 만든 SHA-256의 16진 소문자 64자입니다. 없는 값은 빈 값이고, 시각은 UTC로 바꿔 마이크로초로 반올림합니다(Rent ERD 3.34와 같은 방식). 반영 요청 번호는 넣지 않습니다. 넣으면 같은 원본이 다른 번호로 왔을 때 내용이 다르다고 봅니다. 지자체 번호도 넣지 않습니다. 넣으면 다시 참여해 번호가 바뀐 지자체의 같은 결제를 내용이 다르다고 봅니다. 회원 번호는 따로 비교해 사유를 나누고, 결제 수단 분류는 integration의 대응표에 따라 달라질 수 있어 비교하지 않습니다(D-PAY-27).

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `status` | SUCCEEDED | 성공 | D-PAY-26 |
| `closed_at_precision`, `refund_completed_at_precision` | SECOND | 원본에 초까지 있음 | D-PAY-29 |
| `closed_at_precision`, `refund_completed_at_precision` | DATE | 원본에 날짜까지만 있음 | D-PAY-29 |

## 4. 다른 서비스의 사본

사본 테이블이 없습니다. payment는 받는 이벤트가 없고 지자체 상태도 확인하지 않습니다(R-PAY-06). 아래 값은 billing이 결제나 환불을 요청할 때, integration이 기존 서비스 결제를 보낼 때 준 것을 그대로 저장하며, 원본이 바뀌어도 맞추지 않습니다.

| 저장 위치 | 원본 서비스·ID | 받는 경로 | 버전 컬럼과 비교 범위 | 누락 대조 기능 |
|---|---|---|---|---|
| `payment.source_id`, `payment_item.source_item_id` | billing · 원 업무 번호는 구매 주문 번호 또는 미납 결제 요청 번호, 원 업무 항목 번호는 구매 주문 번호 또는 미납 번호(Billing D-BIL-49, [Billing ERD](../billing/Billing_ERD.md) 4장) | F-PAY-05 결제 생성 요청 | 없음. 같은 번호의 재요청은 입력을 비교(F-PAY-05 E1) | 없음 |
| `refund.refund_reason_id` | billing · 환불 사유 번호. 이용권 환불이면 환불 시도 번호, 차액 환불이면 `{대여 번호}:{확정 차수}:{시도 순번}` | F-PAY-06 결제 환불 요청 | 없음. 같은 번호의 재요청은 입력을 비교(F-PAY-06 E1) | F-PAY-09 월 대사·환불 대조 자료 제공으로 billing·settlement가 대조 |
| `tenant_id`, `user_id` | tenant · 지자체 번호, account · 회원 번호 | billing이 요청에 담아 줌. `migrated_payment`는 integration이 담아 줌 | 없음 | 없음 |
| `migrated_payment`의 나머지 받은 값 | integration · 반영 요청 번호와 기존 서비스의 결제 원본 | F-PAY-10 기존 서비스 결제 저장 요청 | 없음. 같은 번호나 같은 원본의 재요청은 `content_hash`와 `user_id`를 비교하고, 같은 번호면 `tenant_id`도 비교. `method_type`은 비교하지 않음(F-PAY-10 E2·E4) | F-PAY-10의 저장 결과 조회로 integration이 확인. 철거 전에는 tenant도 확인(D-PAY-30) |

payment가 발급해 billing에 주는 결제 번호, 항목 번호, 환불 번호는 UUIDv7 36자이고 billing ERD가 `varchar(40)`으로 저장합니다.

## 5. 공통 테이블

[공통 테이블 정의](../공통_API·DB규격.md#10-공통-테이블)를 참조합니다.

| 테이블 | 사용 여부 | 적용 업무 또는 대체 제약 |
|---|---|---|
| `outbox_event` | 사용 | EV-PAY-01·02·03과 EV-COM-01. 상태 변경과 같은 트랜잭션에서 넣음. 메시지 키는 결제 번호(부록 B.2) |
| `processed_event` | 사용하지 않음 | 받는 이벤트가 없음 |
| `idempotency_key` | 사용하지 않음 | 업무 번호의 유일 제약으로 막음. 결제 생성은 `uq_payment_source`, 환불은 `uq_refund_reason`, 이상 취소는 `pk_abnormal_cancel`, 승인 요청과 화면 취소는 상태와 요청 차수 조건, 기존 서비스 결제 저장은 `uq_migpay_request`와 `uq_migpay_origin` |

## 6. 보존과 삭제

| 테이블 | 보존 시작점·기간 | 만료·탈퇴·철거 처리 | 근거 |
|---|---|---|---|
| `payment`, `payment_item` | 종료 시각(`closed_at`)부터 5년 | 5년이 지난 결제를 항목과 함께 삭제. 환불이 남아 있으면 그 환불의 보존이 끝날 때까지 둠. 탈퇴 확정을 받지 않으므로 탈퇴한 회원의 기록도 회원 번호 그대로 둠. 중앙 스키마라 지자체 철거와 무관 | 0.5, D-PAY-10, NF-PAY-06 |
| `refund` | 완료·실패 시각부터 5년 | 5년이 지난 것을 삭제. 탈퇴·철거는 위와 같음 | 0.5, NF-PAY-06 |
| `abnormal_cancel` | 결과 확정 시각부터 5년 | 원 결제와 함께 삭제 | 0.5, D-PAY-04 |
| `status_history` | 대상 기록과 같음 | 대상 기록을 지울 때 함께 삭제 | NF-PAY-06 |
| `migrated_payment` | 결제 시각(`closed_at`)과 환불 시각(`refund_completed_at`) 중 늦은 때부터 5년. 한국 시간으로 셈 | 5년이 지난 것을 삭제. 지운 뒤 같은 요청이 다시 오면 보관 기간이 지나 최종 거절되므로 다시 저장되지 않음. 탈퇴·철거는 `payment`와 같음 | 0.5, D-PAY-28 |
| `outbox_event` | 공통 규격 10장 | 공통 규격 10장 | 규격 10장 |

## 7. 미정

| 질문 | 영향받는 테이블·계약 | 협의 대상 | 확정 시점 |
|---|---|---|---|
| 5년이 지난 기록을 지우는 주기와 실행 주체 | 6장 전체 | 규성, 인프라팀 | 구현 전 |
| 예상 건수의 실제 숫자 | 2장, 색인 | 기획·운영 | 이용 규모 가정이 정해질 때 |
| `mock_card`에 넣는 값의 목록과 길이. 결제 시뮬레이터가 받는 값 그대로 40자로 잡음. 모의 카드는 여섯 종류(Simulator R-SIM-04)이고 코드가 정해지면 CHECK를 더함 | `payment.mock_card`, F-PAY-01 요청 | 규성(simulator ERD) | simulator ERD 작성 때 |
| `method_type`의 값 목록. 정해지면 CHECK를 값 목록으로 바꿈 | `migrated_payment.method_type`, API-PAY-15 | 규성, 환우(integration) | 지자체 자료의 결제 수단 목록을 받은 뒤 |
