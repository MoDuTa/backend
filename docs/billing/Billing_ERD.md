# 청구(billing) 서비스 ERD

- 서비스와 담당 · billing(청구) / 규성
- 기준 · [청구 기능명세서](./Billing_기능명세서.md) `50c4f14`에 D-BIL-49~55·57을 더한 것 · F-BIL-01~23, D-BIL-01~55·57
- 배포와 소유 범위 · 중앙 / 스키마 `central_billing` / DB 계정 `central_billing_app`
- 실행용 정의 · [Billing_ERD.sql](./Billing_ERD.sql). 이 문서의 3장과 같은 정의에서 함께 만든 파일입니다

[공통 API·DB 규격](../공통_API·DB규격.md) 5·7·10장을 따릅니다. "(안)"은 작성자 제안값입니다. 업무 규칙과 흐름은 기능명세서의 번호로 가리키고 여기에 다시 쓰지 않습니다.

## 1. 전체 그림

테이블 25개를 여섯 묶음으로 봅니다.

| 묶음 | 테이블 | 다루는 기능 |
|---|---|---|
| 회원 | `member`, `withdrawal_lock` | 대여 제한, 탈퇴 잠금(F-BIL-13·20) |
| 구매와 이용권 | `purchase_order`, `pass`, `pass_usage`, `pass_refund` | 구매·발급(F-BIL-01·02·18), 사용(F-BIL-10·11·15·16), 환불(F-BIL-04·19) |
| 승계 | `succession_request`, `succession_alias` | 이용권 승계(F-BIL-23) |
| 요금과 미납 | `rental_charge`, `charge_revision`, `arrears`, `arrears_payment`, `arrears_payment_item`, `arrears_payment_key`, `charge_correction`, `diff_refund` | 요금 확정(F-BIL-17), 납부(F-BIL-06·18), 정정과 차액 환불(F-BIL-12·19·21) |
| 운영 확인 | `ops_case`, `ops_case_history`, `billing_operator` | 수동 확인과 배정(F-BIL-21), 이상 건 |
| 사본과 알림 | `tenant_snapshot`, `closure_notice_job`, `closure_notice_sent`, `policy_copy`, `pass_product`, `policy_sync` | 지자체 상태(F-BIL-22), 상품 사본(F-BIL-14) |

```mermaid
erDiagram
    purchase_order ||--o{ pass : "주문 없는 구매 이용권이 "
    succession_request ||--o{ pass : "승계 요청 없는 승계 이용"
    pass ||--o{ pass_usage : "없는 이용권의 사용 기록이"
    pass ||--o{ pass_refund : "없는 이용권의 환불이 생기"
    succession_request ||--o{ succession_alias : "처음 건 없이 연결만 남지"
    rental_charge ||--o{ charge_revision : "요금 확정 결과 없는 차수"
    rental_charge ||--o{ arrears : "요금 확정 없는 미납이 생"
    arrears_payment ||--o{ arrears : "진행 중 표시는 실제 결제"
    arrears_payment ||--o{ arrears_payment_item : "요청 없는 항목이 생기지 "
    arrears ||--o{ arrears_payment_item : "없는 미납을 결제하지 않음"
    arrears_payment ||--o{ arrears_payment_key : "요청 없이 고유값만 남지 않음"
    charge_revision ||--o{ charge_correction : "받은 차수의 정정만 기록"
    arrears ||--o{ charge_correction : "대상 미납이 있어야 함"
    charge_correction ||--o{ diff_refund : "정정 없는 차액 환불이 생"
    ops_case ||--o{ ops_case_history : "건 없는 이력이 생기지 않"
    closure_notice_job ||--o{ closure_notice_sent : "작업 없는 요청 기록이 생"
    policy_copy ||--o{ pass_product : "버전을 지우면 상품도 함께"
    member {
        varchar user_id PK
    }
    withdrawal_lock {
        varchar user_id PK
        varchar withdrawal_request_id PK
        varchar status
    }
    purchase_order {
        varchar order_id PK
        varchar status
    }
    pass {
        varchar pass_id PK
        varchar order_id FK
        varchar succession_request_id FK
        varchar status
    }
    pass_usage {
        varchar rent_request_id PK
        varchar pass_id FK
        varchar status
    }
    pass_refund {
        varchar refund_attempt_id PK
        varchar pass_id FK
        varchar status
    }
    succession_request {
        varchar request_id PK
        varchar outcome
    }
    succession_alias {
        varchar alias_request_id PK
        varchar request_id FK
    }
    rental_charge {
        varchar rental_id PK
    }
    charge_revision {
        varchar rental_id PK, FK
        bigint revision PK
        varchar result
    }
    arrears {
        varchar arrears_id PK
        varchar rental_id FK
        varchar status
        varchar active_request_id FK
    }
    arrears_payment {
        varchar request_id PK
        varchar status
    }
    arrears_payment_item {
        varchar request_id PK, FK
        varchar arrears_id PK, FK
    }
    arrears_payment_key {
        varchar user_id PK
        varchar request_key PK
        varchar request_id FK
    }
    charge_correction {
        varchar rental_id PK, FK
        bigint revision PK, FK
        varchar arrears_id FK
        varchar status
    }
    diff_refund {
        varchar refund_reason_id PK
        varchar rental_id FK
        bigint revision FK
        varchar status
    }
    ops_case {
        varchar case_id PK
        varchar status
    }
    ops_case_history {
        bigint history_id PK
        varchar case_id FK
    }
    billing_operator {
        varchar account_id PK
        varchar status
    }
    tenant_snapshot {
        varchar tenant_id PK
    }
    closure_notice_job {
        varchar tenant_id PK
        bigint applied_no PK
        varchar job_status
    }
    closure_notice_sent {
        varchar tenant_id PK, FK
        bigint applied_no PK, FK
        varchar user_id PK
    }
    policy_copy {
        varchar tenant_id PK
        varchar policy_version PK
    }
    pass_product {
        varchar tenant_id PK, FK
        varchar policy_version PK, FK
        varchar product_id PK
    }
    policy_sync {
        varchar tenant_id PK
    }
```

그림에는 PK, FK, 상태 컬럼만 넣었습니다. `member`는 회원 번호로 다른 테이블과 이어지지만 FK를 걸지 않습니다. 잠금 대상일 뿐이고, 회원 행이 생기기 전에 이벤트가 먼저 올 수 있기 때문입니다. `ops_case`는 여러 종류의 대상을 가리켜 FK가 없습니다. 회원 번호, 지자체 번호, 결제 번호와 결제 항목 번호, 대여 번호와 대여 요청 번호, 상품 번호와 정책 버전, 탈퇴 요청 번호, 반영 요청 번호는 다른 서비스의 값이라 FK 없이 ID만 저장합니다(4장). `outbox_event`는 공통 테이블이라 그림에서 뺐습니다(5장).

## 2. 테이블 목록

| 테이블 | 뜻 | 기능명세서 0.2 데이터 | 스키마 | 예상 건수와 근거 |
|---|---|---|---|---|
| `member` | 회원 한 명의 청구 상태. 회원 단위 처리의 잠금 대상 | 대여 제한 | `central_billing` | 청구 기록이 한 번이라도 생긴 회원 수 |
| `withdrawal_lock` | 탈퇴 요청 한 건에 대한 청구 쪽 잠금과 결과 | 회원 탈퇴 요청 | `central_billing` | 탈퇴를 시도한 횟수 |
| `purchase_order` | 이용권 구매 요청 한 건과 결제 결과 | 구매 주문 | `central_billing` | 구매 시도 수. 취소된 주문도 남음 |
| `pass` | 발급된 이용권 한 장 | 이용권 | `central_billing` | 완료된 구매 주문 수 + 발급된 승계 건수 |
| `pass_usage` | 대여 요청 하나가 이용권을 쓴 기록 | 이용권 사용 기록 | `central_billing` | 대여 요청 수(실패한 요청 포함) |
| `pass_refund` | 시민의 이용권 환불 신청 한 건 | 이용권 환불 요청 | `central_billing` | 환불 신청 수. 거절된 신청도 남음 |
| `succession_request` | integration이 보낸 기존 이용권 한 장의 반영 요청과 결과 | 승계 요청 | `central_billing` | 이관 회원 수 × 회원당 기존 이용권 수 |
| `succession_alias` | 원본이 같아 처음 건으로 본 다른 반영 요청 번호 | 승계 요청 | `central_billing` | 드묾. integration이 같은 원본을 다른 번호로 다시 보낸 횟수 |
| `rental_charge` | 대여 하나의 요금 확정 결과(가장 최근에 반영한 차수) | 대여 요금 확정 기록 | `central_billing` | 끝난 대여 수. 0원 확정도 한 행 |
| `charge_revision` | 받은 확정 차수 하나의 처리 결과 | 대여 요금 확정 기록, 보관한 정정 | `central_billing` | 대여 수 + 정정 횟수 |
| `arrears` | 대여 하나의 초과·도난 요금 채권 | 미납 | `central_billing` | 0원보다 큰 요금이 확정된 대여 수 |
| `arrears_payment` | 한 지자체의 미납을 묶어 납부하는 시도 한 번 | 미납 결제 요청 | `central_billing` | 미납 납부 시도 수. 납부 없이 끝난 시도도 남음 |
| `arrears_payment_item` | 미납 결제 요청에 담은 미납 한 건과 금액 | 미납 결제 요청 | `central_billing` | 미납 결제 요청 수 × 평균 대상 수 |
| `arrears_payment_key` | 진행 중인 미납 결제 요청을 안내받은 다른 요청의 고유값 | 미납 결제 요청 | `central_billing` | 드묾. 결제를 확인 중인 미납을 다른 요청으로 다시 낸 횟수 |
| `charge_correction` | 반영한 도난 요금 정정 한 건과 차액 환불의 진행 | 도난 요금 정정·차액 환불 | `central_billing` | 도난 요금이나 관리자 반납 보정 요금이 감액된 횟수. 드묾 |
| `diff_refund` | 차액 환불을 payment에 요청한 시도 한 번 | 도난 요금 정정·차액 환불 | `central_billing` | 차액이 생긴 정정 수 + 실패 뒤 다시 시도한 횟수 |
| `ops_case` | 사람이 확인해야 하는 건 하나. 수동 확인의 배정도 여기에 | 수동 확인 배정 | `central_billing` | 드묾. 이상 건과 수동 확인 건 |
| `ops_case_history` | 확인 건의 배정·대조·재시작 이력 | 수동 확인 배정 | `central_billing` | 확인 건마다 2~5줄 |
| `billing_operator` | 청구 담당 계정의 상태 사본 | 수동 확인 배정 | `central_billing` | 청구 운영 담당자 수. 수십 명 이하 |
| `tenant_snapshot` | 지자체 상태와 이름의 사본 | 지자체 상태 사본 | `central_billing` | 지자체 수. 최대 999 |
| `closure_notice_job` | 운영 중지·종료 한 번에 대한 보유자 알림 작업 | 운영 중지·종료 알림 작업 | `central_billing` | 지자체의 운영 중지·종료 횟수 |
| `closure_notice_sent` | 운영 중지·종료 알림을 요청한 회원 | 운영 중지·종료 알림 작업 | `central_billing` | 운영 중지·종료 횟수 × 그 지자체의 보유자 수 |
| `policy_copy` | 지자체 정책 버전 하나의 환불 기준과 시행 시각 | 이용권 상품 사본 | `central_billing` | 지자체 수 × (시행 중 1 + 시행 예정 몇 건). 지난 버전도 남음 |
| `pass_product` | 정책 버전에 담긴 이용권 상품 하나 | 이용권 상품 사본 | `central_billing` | 정책 버전 수 × 지자체의 상품 수 |
| `policy_sync` | 지자체별로 마지막에 반영한 정책 변경 순서 | 이용권 상품 사본 | `central_billing` | 지자체 수 |

실제 숫자는 이용 규모 가정이 정해지면 채웁니다(7장).

## 3. 테이블 정의

'쓰는 기능'의 번호는 아래 기능을 가리킵니다.

| 번호 | 기능 |
|---|---|
| F-BIL-01 | 이용권 구매 가능 여부 확인 |
| F-BIL-02 | 이용권 구매 및 발급 |
| F-BIL-03 | 내 이용권 목록 및 선택 지자체 상태 조회 |
| F-BIL-04 | 이용권 환불 |
| F-BIL-05 | 내 미납 내역 조회 |
| F-BIL-06 | 미납 요금 납부 |
| F-BIL-07 | 대여별 청구 상태 조회 |
| F-BIL-08 | 결제별 청구 반영 결과 조회 |
| F-BIL-09 | 지자체 이용자 미납 현황과 미수금 조회 |
| F-BIL-10 | 대여 자격 사전 확인 |
| F-BIL-11 | 대여 직전 자격 확인과 이용권 사용 표시 |
| F-BIL-12 | 도난 요금 정정과 차액 환불 요청 |
| F-BIL-13 | 회원 탈퇴 전 청구 확인 |
| F-BIL-14 | 이용권 상품 사본 갱신 |
| F-BIL-15 | 이용권 사용 표시 해제 |
| F-BIL-16 | 대여 확정과 이용권 유효기간 시작 |
| F-BIL-17 | 대여 요금 확정과 미납 등록 |
| F-BIL-18 | 결제 종료와 청구 반영 |
| F-BIL-19 | 환불 결과 반영 |
| F-BIL-20 | 회원 탈퇴 취소와 확정 |
| F-BIL-21 | 미결 결제·환불 상태 확인 |
| F-BIL-22 | 지자체 상태 사본 갱신과 운영 중지·종료 시 이용권 보유자 알림 |
| F-BIL-23 | 이용권 승계 |

billing이 발급하는 번호(구매 주문, 이용권, 환불 시도, 미납, 미납 결제 요청, 승계 저장 번호, 원인 번호)는 UUIDv7 36자입니다(규격 1장). 대여 번호는 rental이 지자체 번호를 앞에 붙여 만든 40자입니다. 차액 환불의 환불 사유 번호만 세 값을 합친 형식이라 80자로 둡니다(D-BIL-49).

**pod 2개에서 중복을 막는 장치.** 세 가지를 씁니다. 표의 '보장할 동작' 칸에 어느 것인지 적었습니다.

1. 유일 제약. 같은 요청, 같은 원 업무, 같은 원본이 두 번 들어가지 않게 합니다.
2. 조건을 건 갱신. `UPDATE … WHERE 번호 = ? AND status = 이전 상태`처럼 읽은 값을 조건에 넣고, 바뀐 행이 1일 때만 다음 일(이용권 발급, 이벤트 기록)을 합니다. 이벤트 처리와 1분 주기 확인이 같은 건을 동시에 끝내려 해도 한쪽만 성공합니다. 스케줄은 ShedLock으로 한 pod만 실행하지만 이 조건은 그대로 둡니다(공통 규격 10장 `shedlock`).
3. 회원 행 잠금. 여러 테이블에 걸친 조건(지자체당 이용권 한 장, 전국 미납, 탈퇴 잠금)은 `member` 행을 잡고 확인합니다(3.1).

### 3.1 member

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `user_id` | varchar(40) | N | 없음 | 회원 번호. account가 발급 | F-BIL-01~03·05·06·08·10~13·16~20·23 |
| `unpaid_count` | integer | N | 0 | 전국의 미납 상태 건수. 0보다 크면 대여 제한 중(R-BIL-01) | F-BIL-01~03·05·08·10~12·17·18 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_member` | `user_id` | 회원당 한 행 | R-BIL-01 |
| CHECK | `ck_member_unpaid` | `unpaid_count >= 0` | 건수가 음수가 되지 않음 | R-BIL-01, NF-BIL-01 |

**회원 단위로 줄 세우는 방법.** 지자체당 이용권 한 장, 전국 미납, 탈퇴 잠금은 여러 테이블에 걸친 조건이라 유일 제약 하나로 막을 수 없습니다. 그래서 회원의 청구 상태를 바꾸는 처리(구매 주문, 사용 표시, 환불 접수, 탈퇴 잠금, 미납 등록·납부·취소, 승계, 이벤트 반영)는 먼저 이 행을 `SELECT … FOR UPDATE`로 잡고, 조건을 다시 읽은 뒤 같은 트랜잭션에서 저장합니다(부록 B.1). 행이 없으면 `INSERT … ON CONFLICT DO NOTHING`으로 만든 뒤 잡습니다. pod 2개에 같은 회원의 요청이 동시에 와도 한 줄로 처리됩니다. payment 호출처럼 바깥을 부르는 동안에는 이 잠금을 잡지 않습니다. 원 업무 기록을 먼저 커밋한 뒤 부릅니다.

`unpaid_count`는 `arrears`의 미납 상태 건수와 같은 트랜잭션에서 함께 바꿉니다. 0이 되는 갱신이 대여 제한 해제이고, 마지막 미납 두 건이 동시에 납부돼도 이 행의 잠금 때문에 한 번만 0이 됩니다(NF-BIL-01).

### 3.2 withdrawal_lock

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `user_id` | varchar(40) | N | 없음 | 회원 번호 | F-BIL-01·02·04·06·10·11·13·20·23 |
| `withdrawal_request_id` | varchar(40) | N | 없음 | 탈퇴 요청 번호. account가 발급 | F-BIL-13·20·23 |
| `status` | varchar(20) | N | 없음 | 진행 상태 | F-BIL-01·02·04·06·10~13·17·20·23 |
| `accepted_at` | timestamptz | Y | 없음 | account가 탈퇴를 접수한 시각. 취소가 잠금보다 먼저 온 행은 NULL | F-BIL-13 |
| `remaining_pass_count` | integer | Y | 없음 | 잠금 때 돌려준 남은 이용권 수(D-BIL-14) | F-BIL-13 |
| `closed_at` | timestamptz | Y | 없음 | 취소·확정·교체된 시각 | F-BIL-12·13·17·20 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_withdrawal_lock` | `user_id, withdrawal_request_id` | 같은 회원의 서로 다른 탈퇴 시도를 구별 | D-BIL-07 |
| UNIQUE | `uq_wlock_active` | `(user_id) WHERE status = 'PROCESSING'` | 회원당 진행 중 잠금 하나 | D-BIL-07 |
| CHECK | `ck_wlock_status` | `status IN ('PROCESSING','CANCELED','CONFIRMED','REPLACED')` | 허용된 상태만 저장 | 0.3 |
| CHECK | `ck_wlock_closed` | `(status = 'PROCESSING') = (closed_at IS NULL)` | 진행 중일 때만 종료 시각이 빔 | 0.3 |
| CHECK | `ck_wlock_accepted` | `status <> 'PROCESSING' OR accepted_at IS NOT NULL` | 잠금에는 접수 시각이 있음. 새 요청과 앞뒤를 비교하는 기준 | D-BIL-07 |
| INDEX | `ix_wlock_confirmed` | `(user_id) WHERE status = 'CONFIRMED'` | 탈퇴가 확정된 회원인지 확인(F-BIL-23 2단계, F-BIL-12·17의 이용권 소멸) | D-BIL-35·64 |

상태는 `UPDATE … WHERE user_id = ? AND withdrawal_request_id = ? AND status = 'PROCESSING'`으로만 바꿉니다. 취소가 바꾼 행이 0이면 `INSERT … ON CONFLICT DO NOTHING`으로 `CANCELED` 행을 넣습니다. 이미 끝난 요청이면 행이 있어 아무것도 바뀌지 않습니다. 확정의 `closed_at`에는 account의 확정 시각을 넣습니다(D-BIL-64). 다른 요청 번호의 확정은 바뀐 행이 0이라 이용권을 소멸시키지 않고 `ops_case`에 남깁니다(F-BIL-20 E1). 접수 시각이 더 늦은 새 요청이 오면 앞 요청의 행을 먼저 `REPLACED`로 닫고, 새 요청이 청구 확인을 통과한 때만 새 행을 넣습니다. 그 회원의 다른 행 가운데 `accepted_at`이 같거나 더 늦은 것 또는 `CONFIRMED`가 있으면 아무 행도 바꾸지 않습니다(D-BIL-63).

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `status` | PROCESSING | 탈퇴 처리 중 | 0.3 |
| `status` | CANCELED | 탈퇴 취소. 취소가 먼저 온 경우도 이 값으로 먼저 넣어 늦은 잠금을 막음 | 0.3, F-BIL-20 1단계 |
| `status` | CONFIRMED | 탈퇴 확정. 새 구매와 대여를 계속 막음 | 0.3, R-BIL-05 |
| `status` | REPLACED | 접수 시각이 더 늦은 새 요청이 와서 끝남. 새 요청이 거절돼도 이 값으로 닫음. 화면에는 탈퇴 취소와 같게 보임 | 0.3, F-BIL-13 E2, D-BIL-63 |

### 3.3 purchase_order

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `order_id` | varchar(40) | N | 없음 | 구매 주문 번호. billing이 발급. payment에는 원 업무 번호와 원 업무 항목 번호로 줌(D-BIL-49) | F-BIL-02·08·18·21 |
| `user_id` | varchar(40) | N | 없음 | 회원 번호 | F-BIL-01·02·08·13·18 |
| `tenant_id` | varchar(3) | N | 없음 | 지자체 번호 | F-BIL-01·02·08·09·13·18 |
| `request_key` | varchar(80) | N | 없음 | 시민이 보낸 요청 고유값 | F-BIL-02 |
| `product_id` | varchar(40) | N | 없음 | 상품 번호. policy의 값 | F-BIL-02 |
| `product_name` | varchar(100) | N | 없음 | 주문할 때의 상품 이름 | F-BIL-02·03 |
| `policy_version` | varchar(40) | N | 없음 | 주문에 적용한 지자체 정책 버전 | F-BIL-02·18 |
| `confirmed_change_seq` | bigint | N | 없음 | 시민이 F-BIL-01에서 확인하고 보낸 변경 순서. 같은 요청 고유값의 입력 비교에 씀 | F-BIL-02 |
| `price` | integer | N | 없음 | 주문 금액(원). 0이면 무료 이용권 | F-BIL-02·18 |
| `ride_minutes` | integer | N | 없음 | 1회 이용 시간(분) | F-BIL-02·18 |
| `valid_days` | integer | N | 없음 | 유효기간(일) | F-BIL-02·18 |
| `refund_window_days` | integer | N | 없음 | 미사용 환불 신청 기한(일). 구매 당시 정책 버전의 값 | F-BIL-02·18 |
| `partial_refund` | varchar(20) | N | 없음 | 사용 후 부분환불 방식. 구매 당시 정책 버전의 값 | F-BIL-02·18 |
| `status` | varchar(20) | N | 'PENDING' | 주문 상태 | F-BIL-01·02·08·13·18·21·23 |
| `payment_id` | varchar(40) | Y | 없음 | 결제 번호. payment가 결제 생성에 답한 값. 무료 이용권과 응답을 받지 못한 주문은 NULL | F-BIL-02·08·18·21 |
| `is_delay_guided` | boolean | N | false | 시민에게 '확인 중'으로 안내했는지. 최종 결과 알림을 보낼지 정함(D-BIL-47) | F-BIL-02·18·21 |
| `requested_at` | timestamptz | N | 없음 | 요청 시각. 확인을 시작하는 5분의 기준 | F-BIL-02·21 |
| `paid_at` | timestamptz | Y | 없음 | 결제 성공 시각(payment의 결제 종료 시각). 환불 신청 기한의 기준 | F-BIL-18 |
| `closed_at` | timestamptz | Y | 없음 | 완료 또는 취소로 끝난 시각 | F-BIL-02·18·21 |
| `cancel_reason` | varchar(30) | Y | 없음 | 취소 사유. 같은 요청 고유값의 재요청에도 같은 사유를 답함(D-BIL-57). 취소된 주문만 있음 | F-BIL-02·18·21 |
| `check_count` | integer | N | 0 | payment에 같은 요청을 다시 불러 확인한 횟수. 결제 번호를 받으면 0부터 다시 셈(D-BIL-24) | F-BIL-21 |
| `next_check_at` | timestamptz | Y | 없음 | 다음 확인 시각. 결과가 확정되면 NULL | F-BIL-21 |
| `ops_alerted_at` | timestamptz | Y | 없음 | 확인 10회나 20분을 넘겨 ROOT 운영 경보 요청을 보낸 시각. 한 번만 보내는 표시 | F-BIL-21 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_purchase_order` | `order_id` | 주문 식별 | R-BIL-06 |
| UNIQUE | `uq_order_request` | `(user_id, request_key)` | 같은 구매 요청은 주문 하나(F-BIL-02 A1) | NF-BIL-01 |
| UNIQUE | `uq_order_pending` | `(user_id, tenant_id) WHERE status = 'PENDING'` | 같은 회원·지자체의 결제 대기 주문은 하나. 동시 구매 50건에서도 한 건만 들어감 | R-BIL-02, NF-BIL-01 |
| UNIQUE | `uq_order_payment` | `(payment_id) WHERE payment_id IS NOT NULL` | 결제 번호 하나에 주문 하나 | R-BIL-06 |
| CHECK | `ck_order_tenant` | `tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |
| CHECK | `ck_order_terms` | `price >= 0 AND ride_minutes > 0 AND valid_days > 0 AND refund_window_days >= 0 AND partial_refund IN ('NONE','PRORATED')` | 상품 조건과 환불 기준의 범위 | R-BIL-04 |
| CHECK | `ck_order_status` | `status IN ('PENDING','COMPLETED','CANCELED')` | 허용된 상태만 저장 | 0.3 |
| CHECK | `ck_order_closed` | `(status = 'PENDING') = (closed_at IS NULL)` | 결제 대기일 때만 종료 시각이 빔 | 0.3 |
| CHECK | `ck_order_cancel` | `(status = 'CANCELED') = (cancel_reason IS NOT NULL) AND (cancel_reason IS NULL OR cancel_reason IN ('PAYMENT_CREATE_REJECTED','PAYMENT_NOT_COMPLETED'))` | 취소된 주문에만 정해진 사유가 있음 | D-BIL-57 |
| CHECK | `ck_order_paid` | `paid_at IS NULL OR status = 'COMPLETED'` | 결제 성공 시각은 완료 주문에만 있음 | D-BIL-09 |
| INDEX | `ix_order_user` | `(user_id, requested_at DESC)` | 회원의 주문 조회 | F-BIL-08 |
| INDEX | `ix_order_tenant_user` | `(tenant_id, user_id)` | 그 지자체에서 이용권을 산 적이 있는 회원 찾기 | D-BIL-08 |
| INDEX | `ix_order_check` | `(next_check_at) WHERE status = 'PENDING'` | 미결 결제 확인 대상 | D-BIL-04·24 |

**상태를 바꾸는 방법.** `UPDATE … WHERE order_id = ? AND status = 'PENDING'`. 결제 종료 이벤트(F-BIL-18)와 1분 주기 확인(F-BIL-21)이 같은 주문을 동시에 끝내려 해도 바뀐 행이 1인 쪽만 이용권을 발급합니다. 바뀐 행이 0이면 저장된 상태와 결제 번호를 봅니다. 이미 같은 결제 번호의 성공으로 `COMPLETED`이면 같은 결과가 두 경로로 온 것이라 아무것도 하지 않습니다. 취소된 주문에 성공이 왔거나 결제 번호·금액이 다르면 `ops_case`에 남깁니다(F-BIL-18 E1).

**payment에 다시 확인하는 방법.** `diff_refund`(3.15)처럼 부르기 전에 `check_count`와 `next_check_at`을 바꾸고, 바뀐 행이 1인 쪽만 부릅니다. 조건은 `status = 'PENDING'`이고 `next_check_at`, `check_count`, `payment_id`가 모두 읽은 값 그대로인 것입니다. 목록을 읽은 뒤 결제 번호를 받으면 `next_check_at`은 그대로이고 횟수만 0이 될 수 있어, 시각만 비교하면 새로 센 횟수를 옛 값으로 덮기 때문입니다. 결제 번호를 저장할 때는 `check_count`를 0으로 되돌리고 `next_check_at`을 요청 5분 뒤로 잡습니다. 이미 잡아 둔 시각이 더 늦으면 그대로 둡니다. 앞당기면 같은 회차에 다른 pod가 다시 집기 때문입니다. `ops_alerted_at`은 부르기 전에 저장한 `check_count`가 그대로일 때만 남깁니다. 부르는 사이 결제 번호를 받았으면 0으로 돌아가 있으므로, 다음 회차가 다시 판정합니다.

무료 이용권은 같은 트랜잭션에서 주문을 `COMPLETED`로 넣고 이용권을 발급합니다. `payment_id`와 `paid_at`은 NULL입니다(D-BIL-03).

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `status` | PENDING | 결제 대기 | 0.3 |
| `status` | COMPLETED | 완료 | 0.3 |
| `status` | CANCELED | 취소 | 0.3 |
| `cancel_reason` | PAYMENT_CREATE_REJECTED | 결제 생성이 명시적으로 거절됨 | D-BIL-57 |
| `cancel_reason` | PAYMENT_NOT_COMPLETED | 결제 실패·취소·만료 | D-BIL-57 |
| `partial_refund` | NONE | 사용 후 부분환불 안 함 | R-BIL-04 |
| `partial_refund` | PRORATED | 남은 일수 비례 | R-BIL-04 |

### 3.4 pass

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `pass_id` | varchar(40) | N | 없음 | 이용권 번호. billing이 발급 | F-BIL-01~04·10·11·13·16·18~20·22·23 |
| `user_id` | varchar(40) | N | 없음 | 회원 번호 | F-BIL-01~04·10·11·13·20·22 |
| `tenant_id` | varchar(3) | N | 없음 | 지자체 번호 | F-BIL-01~04·10·11·22·23 |
| `issue_type` | varchar(20) | N | 없음 | 발급 경로 | F-BIL-03·04·23 |
| `order_id` | varchar(40) | Y | 없음 | 구매 주문 번호. 구매로 발급한 이용권만 | F-BIL-02·18 |
| `succession_request_id` | varchar(40) | Y | 없음 | 승계 요청의 반영 요청 번호. 승계 이용권만 | F-BIL-23 |
| `payment_id` | varchar(40) | Y | 없음 | 원 결제 번호. 무료·승계 이용권은 NULL | F-BIL-04·18·19 |
| `payment_item_id` | varchar(40) | Y | 없음 | 원 결제 항목 번호. payment가 결제 종료에 담아 준 값 | F-BIL-04·18·19 |
| `product_name` | varchar(100) | N | 없음 | 상품 이름. 승계는 integration이 보낸 값 | F-BIL-03 |
| `price` | integer | N | 없음 | 가격(원). 승계 이용권은 0 | F-BIL-03·04 |
| `ride_minutes` | integer | N | 없음 | 1회 이용 시간(분) | F-BIL-03·10·11 |
| `valid_days` | integer | N | 없음 | 유효기간(일) | F-BIL-03·04·16 |
| `refund_window_days` | integer | Y | 없음 | 미사용 환불 신청 기한(일). 승계 이용권은 NULL | F-BIL-03·04 |
| `partial_refund` | varchar(20) | Y | 없음 | 사용 후 부분환불 방식. 승계 이용권은 NULL | F-BIL-03·04 |
| `paid_at` | timestamptz | Y | 없음 | 결제 성공 시각. 무료·승계 이용권은 NULL | F-BIL-03·04 |
| `issued_at` | timestamptz | N | 없음 | 발급 시각 | F-BIL-03·22 |
| `started_at` | timestamptz | Y | 없음 | 유효기간 시작 시각. 첫 유효 대여의 시작 시각. 사용 전이면 NULL | F-BIL-03·04·16·17·19 |
| `expires_at` | timestamptz | Y | 없음 | 만료 시각. `started_at + valid_days × 24시간`. 사용 전이면 NULL | F-BIL-01~04·10·11·13·16~20·22·23 |
| `is_expiry_fixed` | boolean | N | false | 이미 쓰기 시작한 승계 이용권이라 원래 시작·만료 시각을 그대로 두는지(D-BIL-30) | F-BIL-16·17·19·23 |
| `valid_use_count` | integer | N | 0 | 유효 대여 횟수. `pass_usage`의 사용 확정 건수 | F-BIL-03·04·12·16·17·19 |
| `status` | varchar(20) | N | 'ISSUED' | 저장 상태. 만료·사용 불가 같은 화면 상태는 조회할 때 계산(R-BIL-03) | F-BIL-01~04·10~13·17~23 |
| `ended_at` | timestamptz | Y | 없음 | 환불 또는 소멸로 효력이 끝난 시각 | F-BIL-12·17·19·20 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_pass` | `pass_id` | 이용권 식별 | D-BIL-01 |
| FK | `fk_pass_purchase_order` | `order_id → purchase_order(order_id)` | 주문 없는 구매 이용권이 생기지 않음 | F-BIL-18 |
| FK | `fk_pass_succession_request` | `succession_request_id → succession_request(request_id)` | 승계 요청 없는 승계 이용권이 생기지 않음 | D-BIL-31 |
| UNIQUE | `uq_pass_order` | `(order_id) WHERE order_id IS NOT NULL` | 주문 하나에 이용권 한 장. 결제 종료가 여러 번 와도 한 장 | NF-BIL-01 |
| UNIQUE | `uq_pass_succession` | `(succession_request_id) WHERE succession_request_id IS NOT NULL` | 승계 요청 하나에 이용권 한 장 | D-BIL-41 |
| CHECK | `ck_pass_tenant` | `tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |
| CHECK | `ck_pass_source` | `(issue_type = 'PURCHASE' AND order_id IS NOT NULL AND succession_request_id IS NULL) OR (issue_type = 'SUCCESSION' AND order_id IS NULL AND succession_request_id IS NOT NULL AND price = 0 AND payment_id IS NULL)` | 구매 이용권은 주문에, 승계 이용권은 승계 요청에 연결. 승계는 0원이고 원 결제가 없음 | R-BIL-08 |
| CHECK | `ck_pass_payment` | `(payment_id IS NULL) = (payment_item_id IS NULL) AND (payment_id IS NULL OR price > 0)` | 원 결제와 항목은 함께 있고 유상 이용권에만 있음 | D-BIL-03 |
| CHECK | `ck_pass_terms` | `price >= 0 AND ride_minutes > 0 AND valid_days > 0 AND valid_use_count >= 0 AND (partial_refund IS NULL OR partial_refund IN ('NONE','PRORATED'))` | 상품 조건의 범위 | R-BIL-04 |
| CHECK | `ck_pass_period` | `(started_at IS NULL) = (expires_at IS NULL) AND (is_expiry_fixed OR (valid_use_count = 0) = (expires_at IS NULL))` | 시작과 만료는 함께 있음. 일반 이용권은 유효 대여가 있을 때만 유효기간이 있음(D-BIL-15) | R-BIL-03 |
| CHECK | `ck_pass_fixed` | `NOT is_expiry_fixed OR (issue_type = 'SUCCESSION' AND expires_at IS NOT NULL)` | 만료 시각 고정은 쓰기 시작한 승계 이용권뿐 | D-BIL-30·32 |
| CHECK | `ck_pass_status` | `status IN ('ISSUED','REFUNDING','REFUNDED','VOID')` | 허용된 상태만 저장 | 0.3 |
| CHECK | `ck_pass_ended` | `(status IN ('REFUNDED','VOID')) = (ended_at IS NOT NULL)` | 효력이 끝난 이용권에만 종료 시각이 있음 | 0.3 |
| INDEX | `ix_pass_user` | `(user_id, tenant_id, status)` | 회원의 이용권 목록, 그 지자체의 유효 이용권 확인 | F-BIL-03·10·11 |
| INDEX | `ix_pass_holder` | `(tenant_id, user_id) WHERE status IN ('ISSUED','REFUNDING')` | 운영 중지·종료 알림의 보유자를 회원 번호 순서로 찾기 | D-BIL-13·27 |

**지자체당 한 장(D-BIL-01).** '만료 전'은 시각에 따라 달라져 유일 제약으로 걸 수 없습니다. 발급과 구매 주문 생성은 `member` 행을 잡은 뒤 `ix_pass_user`로 그 지자체의 만료 전 발급·환불 중 이용권과 `uq_order_pending`의 결제 대기 주문을 확인하고 넣습니다. 결제 대기 주문끼리는 `uq_order_pending`이 한 번 더 막습니다. 유효기간을 다시 계산해 만료된 이용권이 다시 유효해지면 그사이 산 이용권이 있어도 되돌리므로, 이때만 만료 전 이용권이 여러 장일 수 있습니다. 먼저 쓸 것은 D-BIL-59의 순서로 고릅니다.

**유효기간을 다시 계산하는 방법.** 사용 기록이 확정·무효로 바뀔 때마다 같은 트랜잭션에서 그 이용권의 사용 확정 건을 세어 `valid_use_count`에 넣고, 가장 이른 대여 시작 시각으로 `started_at`과 `expires_at`을 다시 넣습니다. 0건이면 둘 다 NULL로 돌려 사용 전이 됩니다. `is_expiry_fixed`가 참이면 두 시각을 건드리지 않습니다(D-BIL-15·30).

상태는 `UPDATE … WHERE pass_id = ? AND status = ?`로 바꿉니다. 환불 접수(`ISSUED → REFUNDING`)와 사용 표시는 둘 다 `member` 행을 잡고 하므로 같은 이용권에서 양쪽이 함께 성공하지 않습니다(NF-BIL-01). 탈퇴 확정은 `member` 행을 잡고 `UPDATE … SET status = 'VOID', ended_at = :확정 시각 WHERE user_id = ? AND status = 'ISSUED' AND (expires_at IS NULL OR expires_at > :확정 시각)`으로 전국의 이용권을 한 번에 소멸시킵니다(D-BIL-64). 대여를 무효로 바꿔 유효기간을 다시 계산한 뒤에는, 그 회원의 `CONFIRMED` 탈퇴 잠금이 있으면 그 `closed_at`을 확정 시각으로 써서 그 이용권 한 장에 같은 조건을 다시 적용합니다. 탈퇴 확정보다 요금 없이 종료가 늦게 와도 결과가 같습니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `issue_type` | PURCHASE | 구매(무료 이용권 포함) | 0.2 |
| `issue_type` | SUCCESSION | 승계 | R-BIL-08 |
| `status` | ISSUED | 발급 | 0.3 |
| `status` | REFUNDING | 환불 중 | 0.3 |
| `status` | REFUNDED | 환불 | 0.3 |
| `status` | VOID | 소멸 | 0.3 |

### 3.5 pass_usage

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `rent_request_id` | varchar(40) | N | 없음 | 대여 요청 번호. rental이 발급 | F-BIL-04·10·11·15·16·17 |
| `pass_id` | varchar(40) | N | 없음 | 이용권 번호 | F-BIL-04·11·15·16·17·19 |
| `user_id` | varchar(40) | N | 없음 | 회원 번호 | F-BIL-11·16 |
| `tenant_id` | varchar(3) | N | 없음 | 지자체 번호 | F-BIL-11·16 |
| `status` | varchar(20) | N | 없음 | 사용 상태 | F-BIL-04·10·11·15~17·19 |
| `rental_id` | varchar(40) | Y | 없음 | 대여 번호. 대여 확정(EV-RNT-01)이나 요금 확정(EV-RNT-02)으로 받음 | F-BIL-04·12·16·17·19 |
| `ride_started_at` | timestamptz | Y | 없음 | 대여 시작 시각. rental이 준 값 | F-BIL-16·17·19 |
| `is_confirm_held` | boolean | N | false | 이용권이 환불 중일 때 받은 대여 확정을 보관 중인지(F-BIL-16 E2) | F-BIL-04·16·17·19 |
| `marked_at` | timestamptz | Y | 없음 | 사용 표시 시각. 해제가 먼저 온 행은 NULL | F-BIL-11·15 |
| `closed_at` | timestamptz | Y | 없음 | 해제·확정·무효로 마지막에 바뀐 시각 | F-BIL-15·16·17·19 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_pass_usage` | `rent_request_id` | 대여 요청 하나에 사용 기록 하나. rental의 재호출과 순서가 뒤바뀐 이벤트가 같은 행으로 모임 | D-BIL-06 |
| FK | `fk_pass_usage_pass` | `pass_id → pass(pass_id)` | 없는 이용권의 사용 기록이 생기지 않음 | D-BIL-06 |
| UNIQUE | `uq_usage_rental` | `(rental_id) WHERE rental_id IS NOT NULL` | 대여 하나는 유효 사용으로 한 번만 기록. EV-RNT-01과 EV-RNT-02가 둘 다 와도 한 번 | D-BIL-28, NF-BIL-01 |
| CHECK | `ck_usage_tenant` | `tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |
| CHECK | `ck_usage_status` | `status IN ('MARKED','USED','RELEASED','INVALID')` | 허용된 상태만 저장 | 0.3 |
| CHECK | `ck_usage_used` | `status <> 'USED' OR (rental_id IS NOT NULL AND ride_started_at IS NOT NULL)` | 사용 확정에는 대여 번호와 시작 시각이 있음 | F-BIL-16 |
| CHECK | `ck_usage_held` | `NOT is_confirm_held OR (status IN ('MARKED','RELEASED') AND rental_id IS NOT NULL AND ride_started_at IS NOT NULL)` | 보관한 확정은 아직 확정되지 않은 행에만 있고 대여 번호와 시작 시각을 함께 둠 | D-BIL-29 |
| INDEX | `ix_usage_pass` | `(pass_id, status)` | 이용권의 유효 대여 수와 진행 중 사용 표시 확인 | R-BIL-04·05 |
| INDEX | `ix_usage_stale` | `(marked_at) WHERE status = 'MARKED'` | 24시간 넘게 남은 사용 표시 찾기(하루 한 번) | D-BIL-28 |

**상태를 바꾸는 방법.** `INSERT … ON CONFLICT (rent_request_id) DO NOTHING` 뒤에 `UPDATE … WHERE rent_request_id = ? AND status IN (허용된 이전 상태)`. 해제가 사용 표시보다 먼저 오면 `RELEASED` 행이 먼저 생기므로 늦게 온 사용 표시는 넣지 못하고 거절됩니다(F-BIL-11 E1). 사용 확정 뒤에 온 해제는 이전 상태 조건에 맞지 않아 무시됩니다(D-BIL-29). 탈퇴 확정으로 회원 번호를 지운 대여 요청의 해제는 EV-RNT-08의 `userId`가 null입니다. 이때 `INSERT`의 `user_id`에는 `passId`로 찾은 `pass.user_id`를 넣습니다. `user_id`가 NOT NULL이라 그대로 넣으면 이미 있는 사용 표시도 해제하지 못하기 때문입니다(Rent D-RNT-199).

환불 중인 이용권의 대여 확정은 상태를 바꾸지 않고 `rental_id`, `ride_started_at`, `is_confirm_held = true`만 넣어 둡니다. 환불이 거절되면 `USED`로 바꾸고, 환불이 확정되면 보관 표시를 지우고 `ops_case`에 남깁니다(F-BIL-19 1·3단계).

진행 중 대여와 해제 대기(R-BIL-04)는 그 이용권에 `MARKED` 행이 있거나, `USED`인데 `rental_id`가 같은 `rental_charge` 행이 아직 없는 행이 있는 것으로 봅니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `status` | MARKED | 사용 표시 | 0.3 |
| `status` | USED | 사용 확정 | 0.3 |
| `status` | RELEASED | 해제됨 | 0.3 |
| `status` | INVALID | 무효 | 0.3 |

### 3.6 pass_refund

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `refund_attempt_id` | varchar(40) | N | 없음 | 환불 시도 번호. billing이 발급. payment에는 환불 사유 번호로 줌 | F-BIL-04·19·21 |
| `pass_id` | varchar(40) | N | 없음 | 이용권 번호 | F-BIL-04·19 |
| `user_id` | varchar(40) | N | 없음 | 회원 번호 | F-BIL-04·13 |
| `tenant_id` | varchar(3) | N | 없음 | 지자체 번호 | F-BIL-04·21 |
| `request_key` | varchar(80) | N | 없음 | 시민이 보낸 요청 고유값 | F-BIL-04 |
| `payment_id` | varchar(40) | N | 없음 | 원 결제 번호 | F-BIL-04·19·21 |
| `payment_item_id` | varchar(40) | N | 없음 | 원 결제 항목 번호 | F-BIL-04·19·21 |
| `amount` | integer | N | 없음 | 확정 요청액(원). 접수할 때 산정해 고정 | F-BIL-04·19·21 |
| `refund_rule` | varchar(20) | N | 없음 | 적용한 환불 기준 | F-BIL-04 |
| `status` | varchar(20) | N | 'CHECKING' | 처리 상태 | F-BIL-04·13·19·21 |
| `payment_refund_id` | varchar(40) | Y | 없음 | payment의 환불 번호 | F-BIL-19 |
| `card_cancel_amount` | integer | Y | 없음 | 카드 취소액(원). 환불 완료에서 받음 | F-BIL-04·19 |
| `mileage_restore_amount` | integer | Y | 없음 | 마일리지 복구액(P). 환불 완료에서 받음 | F-BIL-04·19 |
| `fail_reason` | varchar(30) | Y | 없음 | 거절·실패 사유. payment가 준 값 | F-BIL-04·19 |
| `is_processing_guided` | boolean | N | false | 시민에게 '처리 중'으로 안내했는지. 환불 요청의 응답으로 확정된 거절·실패를 푸시로 알릴지 정함(D-BIL-47). 1분 주기 확인까지 넘어가면 안내한 것으로 봄. EV-PAY-03으로 온 거절·실패는 이 값과 관계없이 알림(D-BIL-67) | F-BIL-04·19·21 |
| `requested_at` | timestamptz | N | 없음 | 신청을 받은 시각. 신청 기한과 남은 일수의 기준(D-BIL-09) | F-BIL-04·21 |
| `closed_at` | timestamptz | Y | 없음 | 완료 또는 거절로 끝난 시각 | F-BIL-19·21 |
| `check_count` | integer | N | 0 | payment에 같은 요청을 다시 불러 확인한 횟수 | F-BIL-21 |
| `next_check_at` | timestamptz | Y | 없음 | 다음 확인 시각. 결과가 확정되면 NULL | F-BIL-21 |
| `ops_alerted_at` | timestamptz | Y | 없음 | 확인 10회나 20분을 넘겨 ROOT 운영 경보 요청을 보낸 시각. 한 번만 보내는 표시 | F-BIL-21 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_pass_refund` | `refund_attempt_id` | 환불 시도 식별. payment의 `uq_refund_reason`과 짝 | R-BIL-06 |
| FK | `fk_pass_refund_pass` | `pass_id → pass(pass_id)` | 없는 이용권의 환불이 생기지 않음 | F-BIL-04 |
| UNIQUE | `uq_prefund_request` | `(user_id, request_key)` | 같은 환불 요청은 시도 하나(F-BIL-04 A1) | NF-BIL-01 |
| UNIQUE | `uq_prefund_active` | `(pass_id) WHERE status = 'CHECKING'` | 이용권 하나에 진행 중 환불은 하나. 이중 환불 방지 | NF-BIL-01 |
| CHECK | `ck_prefund_tenant` | `tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |
| CHECK | `ck_prefund_amount` | `amount > 0 AND refund_rule IN ('FULL','PRORATED')` | 0원 환불을 만들지 않음 | R-BIL-04 |
| CHECK | `ck_prefund_status` | `status IN ('CHECKING','COMPLETED','REJECTED')` | 허용된 상태만 저장 | 0.3 |
| CHECK | `ck_prefund_closed` | `(status = 'CHECKING') = (closed_at IS NULL)` | 확인 중일 때만 종료 시각이 빔 | 0.3 |
| CHECK | `ck_prefund_split` | `status <> 'COMPLETED' OR (card_cancel_amount IS NOT NULL AND mileage_restore_amount IS NOT NULL AND card_cancel_amount >= 0 AND mileage_restore_amount >= 0 AND card_cancel_amount + mileage_restore_amount = amount)` | 완료된 환불의 두 몫을 더하면 요청액과 같음. 다르면 반영하지 않고 운영 확인으로 넘김(F-BIL-19 E1) | D-BIL-03 |
| INDEX | `ix_prefund_check` | `(next_check_at) WHERE status = 'CHECKING'` | 미결 환불 확인 대상 | D-BIL-25 |

**상태를 바꾸는 방법.** `UPDATE … WHERE refund_attempt_id = ? AND status = 'CHECKING'`. payment의 즉시 완료 응답과 EV-PAY-02가 둘 다 와도 바뀐 행이 1인 쪽만 이용권을 환불로 바꾸고 알림을 요청합니다(D-BIL-45). `next_check_at`은 신청 1분 뒤로 넣고, 1분 주기 확인이 행을 집을 때 `is_processing_guided`를 참으로 바꿉니다(D-BIL-67). 거절이 확정된 뒤의 새 신청은 새 환불 시도 번호로 새 행을 만듭니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `status` | CHECKING | 환불 확인 중 | 0.3 |
| `status` | COMPLETED | 환불 완료 | 0.3 |
| `status` | REJECTED | 환불 거절 | 0.3 |
| `refund_rule` | FULL | 전액(미사용, 신청 기한 안) | R-BIL-04 |
| `refund_rule` | PRORATED | 남은 일수 비례 | R-BIL-04 |

### 3.7 succession_request

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `request_id` | varchar(40) | N | 없음 | 반영 요청 번호. integration이 발급 | F-BIL-23 |
| `user_id` | varchar(40) | N | 없음 | 모두타 회원 번호 | F-BIL-03·20·23 |
| `tenant_id` | varchar(3) | N | 없음 | 지자체 번호 | F-BIL-03·23 |
| `source_system_id` | varchar(40) | N | 없음 | 원천 시스템 식별값(`sourceSystemId`). integration이 고정해 관리 | F-BIL-23 |
| `source_pass_id` | varchar(80) | N | 없음 | 원 이용권 번호. 기존 시스템의 값 | F-BIL-23 |
| `content_hash` | varchar(64) | N | 없음 | 받은 내용의 SHA-256. 같은 번호나 같은 원본으로 다시 왔을 때 내용이 같은지 비교 | F-BIL-23 |
| `product_name` | varchar(100) | N | 없음 | 상품 이름. 받은 값 | F-BIL-03·23 |
| `is_used` | boolean | N | 없음 | 기존 시스템에서 이미 쓰기 시작했는지 | F-BIL-23 |
| `ride_minutes` | integer | Y | 없음 | 1회 이용 시간(분). 받은 값. 조건 오류로 보류한 건은 비어 있을 수 있음 | F-BIL-23 |
| `valid_days` | integer | Y | 없음 | 유효기간(일). 받은 값. 조건 오류로 보류한 건은 비어 있을 수 있음 | F-BIL-23 |
| `source_started_at` | timestamptz | Y | 없음 | 원래 시작 시각. 미사용이면 NULL | F-BIL-23 |
| `source_expires_at` | timestamptz | Y | 없음 | 원래 만료 시각. 미사용이면 NULL | F-BIL-03·23 |
| `source_status` | varchar(20) | N | 없음 | 기존 이용권의 상태. 받은 값 | F-BIL-23 |
| `outcome` | varchar(20) | N | 없음 | 요청을 어떻게 끝냈는지 | F-BIL-23 |
| `succession_id` | varchar(40) | Y | 없음 | 저장 번호. 저장한 건에만 billing이 발급. 이용권 번호와 다름 | F-BIL-23 |
| `initial_state` | varchar(20) | Y | 없음 | 최초 발급 상태. 응답으로 돌려준 뒤 바꾸지 않음 | F-BIL-23 |
| `current_state` | varchar(20) | Y | 없음 | 지금 상태. 승계 대기의 발급·소멸을 따라감 | F-BIL-03·20·23 |
| `withdrawal_request_id` | varchar(40) | Y | 없음 | '탈퇴 처리 중'으로 거절할 때 접수돼 있던 탈퇴 요청 번호 | F-BIL-20·23 |
| `reject_reason` | varchar(30) | Y | 없음 | 최종 거절 사유 | F-BIL-20·23 |
| `hold_reason` | varchar(30) | Y | 없음 | 조건 오류로 보류한 사유. 요청과 저장 결과 조회에 같은 값으로 답함(D-BIL-50) | F-BIL-23 |
| `received_at` | timestamptz | N | 없음 | 요청을 처음 받은 시각. 승계 대기를 받은 순서대로 발급하는 기준(R-BIL-08) | F-BIL-23 |
| `issued_at` | timestamptz | Y | 없음 | 이용권을 발급한 시각. 승계 대기 뒤 발급도 여기에 | F-BIL-23 |
| `closed_at` | timestamptz | Y | 없음 | 승계 대기가 소멸·만료로 끝났거나 최종 거절한 시각 | F-BIL-20·23 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_succession_request` | `request_id` | 같은 반영 요청 번호는 한 건 | D-BIL-41 |
| UNIQUE | `uq_succ_id` | `(succession_id) WHERE succession_id IS NOT NULL` | 저장 번호가 겹치지 않음 | D-BIL-35 |
| UNIQUE | `uq_succ_origin` | `(tenant_id, source_system_id, source_pass_id) WHERE outcome = 'STORED'` | 같은 원본은 한 번만 저장. 반영 요청 번호가 달라도, 다른 회원으로 와도 두 번째는 들어가지 않음 | D-BIL-41 |
| CHECK | `ck_succ_tenant` | `tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |
| CHECK | `ck_succ_source` | `source_system_id ~ '^[A-Z0-9_]{1,40}$' AND source_status IN ('ACTIVE','EXPIRED','CANCELED','REFUNDED') AND (outcome = 'HELD' OR (ride_minutes IS NOT NULL AND valid_days IS NOT NULL AND ride_minutes > 0 AND valid_days > 0))` | 원천 시스템 식별값의 형식과 받은 조건의 범위. 조건이 빠졌거나 0 이하인 건은 보류로만 남길 수 있음 | D-BIL-41, F-BIL-23 E3 |
| CHECK | `ck_succ_used` | `outcome = 'HELD' OR (is_used AND source_started_at IS NOT NULL AND source_expires_at IS NOT NULL) OR (NOT is_used AND source_started_at IS NULL AND source_expires_at IS NULL)` | 쓰기 시작한 이용권에만 원래 시작·만료 시각이 있음 | R-BIL-08 |
| CHECK | `ck_succ_outcome` | `(outcome = 'STORED' AND succession_id IS NOT NULL AND initial_state IS NOT NULL AND current_state IS NOT NULL AND reject_reason IS NULL AND hold_reason IS NULL) OR (outcome = 'WITHDRAWING' AND succession_id IS NULL AND initial_state IS NULL AND current_state IS NULL AND withdrawal_request_id IS NOT NULL AND reject_reason IS NULL AND hold_reason IS NULL) OR (outcome = 'REJECTED' AND succession_id IS NULL AND initial_state IS NULL AND current_state IS NULL AND reject_reason IS NOT NULL AND hold_reason IS NULL) OR (outcome = 'HELD' AND succession_id IS NULL AND initial_state IS NULL AND current_state IS NULL AND reject_reason IS NULL AND hold_reason IS NOT NULL)` | 저장한 건에만 저장 번호와 발급 상태가 있고, 저장하지 않은 건은 탈퇴 요청 번호, 거절 사유, 보류 사유 가운데 하나를 가짐 | D-BIL-35·48·50 |
| CHECK | `ck_succ_state` | `(initial_state IS NULL OR initial_state IN ('ISSUED','WAITING','EXPIRED')) AND (current_state IS NULL OR current_state IN ('ISSUED','WAITING','EXPIRED','LAPSED','VOID')) AND (reject_reason IS NULL OR reject_reason IN ('WITHDRAWAL_CONFIRMED')) AND (hold_reason IS NULL OR hold_reason IN ('INVALID_TERMS','OWNED_BY_OTHER','UNSUPPORTED_CONDITION'))` | 허용된 값만 저장 | R-BIL-08 |
| INDEX | `ix_succ_waiting` | `(user_id, tenant_id, received_at) WHERE current_state = 'WAITING'` | 승계 대기를 받은 순서대로 찾기. 1분 주기 발급과 내 이용권 목록 | D-BIL-33 |
| INDEX | `ix_succ_withdrawing` | `(user_id) WHERE outcome = 'WITHDRAWING'` | 탈퇴 확정 때 미저장 건을 최종 거절로 바꾸기 | D-BIL-35 |

**같은 요청을 다시 받았을 때.** `request_id`로 찾고, 없으면 `succession_alias`에서 찾고, 그래도 없으면 `uq_succ_origin`의 세 값으로 찾습니다. 원본이 같고 `content_hash`와 회원이 같으면 새 번호를 `succession_alias`에 넣고 처음 건의 결과를 답합니다. 내용이 다르면 거절합니다(E1). 회원이 다르면 보류입니다(E3). 두 pod가 같은 원본을 서로 다른 번호로 동시에 받으면 한쪽의 INSERT가 `uq_succ_origin`에 걸리고, 걸린 쪽은 다시 읽어 위 순서로 답합니다. 같은 번호는 찾기 전에 `pg_advisory_xact_lock`으로 잠가 커밋할 때까지 하나씩 처리합니다. 처음 건의 번호와 연결한 번호는 테이블이 달라, 한 회원의 연결 번호와 다른 회원의 새 요청 번호가 같을 때 두 PK만으로는 겹침을 막지 못하기 때문입니다.

`content_hash`는 회원 번호, 지자체 번호, 원천 시스템 식별값, 원 이용권 번호, 상품 이름, 사용 여부(`true`·`false`), 1회 이용 시간, 유효기간, 원래 시작 시각, 원래 만료 시각, 기존 이용권의 상태, 지원하지 않는 조건을 이 순서로 이어 만든 SHA-256의 16진 소문자 64자입니다. 값마다 앞에 UTF-8 바이트 수와 `:`을 붙이고(예: `2:U1`) 구분 문자 없이 이어, 값 안에 어떤 글자가 있어도 항목의 경계가 섞이지 않게 합니다. 없는 값은 `-`이고, 시각은 UTC로 바꿔 마이크로초로 반올림합니다. 지원하지 않는 조건은 사전순으로 정렬해 하나씩 넣고, 없으면 넣지 않습니다. 반영 요청 번호는 넣지 않습니다. 번호가 달라도 같은 원본인지 비교해야 하기 때문입니다.

'탈퇴 처리 중' 행의 재요청은 `UPDATE … WHERE request_id = ? AND outcome = 'WITHDRAWING'`으로 같은 행을 다시 판정한 결과로 바꿉니다. `received_at`은 처음 받은 시각 그대로 둡니다. 같은 원본이 두 번호로 와 모두 `WITHDRAWING`이었다가 한쪽이 먼저 저장되면, 나중에 다시 온 쪽은 자기 행을 지우고 `succession_alias`로 처음 건에 연결합니다. 탈퇴 확정(F-BIL-20 2단계)은 `ix_succ_withdrawing`으로 그 회원의 미저장 건을 `REJECTED`로 바꾸고 승계 대기를 `VOID`로 끝냅니다. 미저장 건은 어느 탈퇴 요청 때 거절했는지 가리지 않습니다. 둘 다 `closed_at`에 확정 시각을 넣습니다(D-BIL-64).

조건 오류로 보류한 요청(E3)은 `HELD` 행으로 남겨, 같은 번호의 재요청과 저장 결과 조회에 같은 보류 사유를 답합니다. 보류 행은 `uq_succ_origin`에 들지 않으므로 관리자가 원본을 바로잡은 뒤 integration이 새 반영 요청 번호로 보내면 새로 판정합니다(D-BIL-50). 내용이 달라 거절한 요청(E1)은 남기지 않습니다. 이미 있는 행을 바꾸지 않는 거절이고 같은 요청이 다시 오면 같은 판정이 나옵니다.

승계 대기 발급(P1)은 `ix_succ_waiting`으로 탈퇴 잠금이 없고, 막는 이용권·주문이 없거나 `source_expires_at`이 지난 승계 대기가 있는 회원·지자체를 찾습니다. 하나씩 회원 행을 잡아 `source_expires_at`이 지난 것을 `LAPSED`로 끝내고, 막는 이용권·주문이 없는지 다시 읽은 뒤 `UPDATE … WHERE request_id = ? AND current_state = 'WAITING'`이 한 행일 때만 `pass`를 넣습니다. 잡은 뒤 구매 주문이나 탈퇴 잠금이 생겼으면 그대로 둡니다(F-BIL-23 E4, D-BIL-65).

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `outcome` | STORED | 저장함. 저장 번호와 최초 발급 상태를 답함 | F-BIL-23 3·4단계 |
| `outcome` | WITHDRAWING | '탈퇴 처리 중'으로 거절해 저장하지 않음. 탈퇴 요청 번호를 답함 | F-BIL-23 E2 |
| `outcome` | REJECTED | 최종 거절 | F-BIL-23 E2, D-BIL-48 |
| `outcome` | HELD | 조건 오류로 보류. 저장 번호와 발급 상태 없이 보류 사유만 답함 | F-BIL-23 E3, D-BIL-50 |
| `hold_reason` | INVALID_TERMS | 1회 이용 시간이나 유효기간이 없거나 0 이하, 또는 유효기간이 36,500일을 넘음 | F-BIL-23 E3, D-BIL-66 |
| `hold_reason` | OWNED_BY_OTHER | 같은 원 이용권 번호가 다른 회원에게 이미 승계됨 | F-BIL-23 E3, D-BIL-41 |
| `hold_reason` | UNSUPPORTED_CONDITION | 횟수 제한처럼 billing에 없는 조건이 붙음 | D-BIL-34 |
| `initial_state / current_state` | ISSUED | 발급 | R-BIL-08 |
| `initial_state / current_state` | WAITING | 승계 대기 | R-BIL-08 |
| `initial_state / current_state` | EXPIRED | 만료 미발급. 받을 때 이미 만료·취소·환불된 이용권 | R-BIL-08 |
| `current_state` | LAPSED | 승계 대기 중에 원래 만료 시각이 지나 발급하지 않음 | F-BIL-23 P1 |
| `current_state` | VOID | 승계 대기 중에 탈퇴가 확정돼 소멸 | F-BIL-23 E5 |
| `reject_reason` | WITHDRAWAL_CONFIRMED | 탈퇴 확정 | D-BIL-35 |
| `source_status` | ACTIVE / EXPIRED / CANCELED / REFUNDED | 사용 가능 / 만료 / 취소 / 환불. `ACTIVE`가 아니면 만료 미발급 | R-BIL-08 |

### 3.8 succession_alias

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `alias_request_id` | varchar(40) | N | 없음 | 나중에 온 반영 요청 번호 | F-BIL-23 |
| `request_id` | varchar(40) | N | 없음 | 처음 건의 반영 요청 번호 | F-BIL-23 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_succession_alias` | `alias_request_id` | 번호 하나는 처음 건 하나에만 연결 | D-BIL-48 |
| FK | `fk_succession_alias_succession_request` | `request_id → succession_request(request_id)` | 처음 건 없이 연결만 남지 않음 | D-BIL-48 |
| INDEX | `ix_alias_request` | `(request_id)` | 처음 건에 연결된 번호 찾기 | D-BIL-48 |

### 3.9 rental_charge

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `rental_id` | varchar(40) | N | 없음 | 대여 번호. rental이 발급(지자체 번호로 시작) | F-BIL-07·12·16·17 |
| `user_id` | varchar(40) | N | 없음 | 회원 번호 | F-BIL-07·17 |
| `tenant_id` | varchar(3) | N | 없음 | 지자체 번호 | F-BIL-07·09·12·17 |
| `applied_revision` | bigint | N | 없음 | 최신 반영 차수. 이보다 큰 차수만 반영 | F-BIL-07·12·17 |
| `amount` | integer | N | 없음 | 최신 반영 차수의 확정 요금(원). 0이면 추가 요금 없음 | F-BIL-07·12·17 |
| `end_reason` | varchar(30) | N | 없음 | 최신 반영 차수의 종료 사유. rental이 준 코드 그대로 | F-BIL-07·12·17 |
| `is_no_charge_end` | boolean | N | false | 요금 없이 종료로 끝났는지(D-BIL-15) | F-BIL-12·16·17 |
| `is_user_withdrawn` | boolean | N | false | 탈퇴한 회원의 대여 표시. 회원 번호가 빈 EV-RNT-02를 받으면 참으로 바꾸고 되돌리지 않음(D-BIL-60) | F-BIL-12·17·19 |
| `first_applied_at` | timestamptz | N | 없음 | 첫 확정을 반영한 시각 | F-BIL-17 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_rental_charge` | `rental_id` | 대여 하나에 요금 확정 결과 하나 | D-BIL-06 |
| CHECK | `ck_charge_tenant` | `tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |
| CHECK | `ck_charge_value` | `applied_revision >= 1 AND amount >= 0 AND (NOT is_no_charge_end OR amount = 0)` | 차수는 1부터, 요금은 0 이상, 요금 없이 종료는 0원 | D-BIL-15 |
| INDEX | `ix_charge_user` | `(user_id, tenant_id)` | 회원·지자체 귀속 대조(F-BIL-07 1단계) | NF-BIL-03 |

**차수를 반영하는 방법.** `UPDATE rental_charge SET applied_revision = :n, … WHERE rental_id = ? AND applied_revision < :n`. 바뀐 행이 0이면 이미 반영한 차수이거나 낮은 차수이므로 금액과 미납을 바꾸지 않고 저장한 결과의 EV-BIL-01만 다시 보냅니다(F-BIL-17 E1).

**회원 번호가 없는 요금 확정·정정(D-BIL-60).** 탈퇴가 확정된 회원의 대여는 EV-RNT-02의 `userId`가 null입니다. 이 테이블에 그 대여가 있으면 `user_id`를, 없으면 `passId`로 찾은 `pass.user_id`를 씁니다. 두 값 모두 저장한 뒤 바뀌지 않으므로 `member` 행을 잡기 전에 읽습니다.

첫 확정이면 `is_user_withdrawn`을 참으로 넣고, 이미 받은 대여면 `UPDATE rental_charge SET is_user_withdrawn = true WHERE rental_id = ? AND tenant_id = :봉투의 지자체 AND NOT is_user_withdrawn`을 그 차수를 처리하는 트랜잭션에서 함께 실행합니다. 정정을 보관할 때(`HELD`)와 같은 차수를 다시 받을 때도 실행합니다. 지자체가 달라 거절하는 차수는 표시하지 않습니다. 요금 정정과 차액 환불 완료 알림은 이 값이 참이거나 `ix_wlock_confirmed`로 탈퇴 확정을 찾으면 보내지 않습니다.

### 3.10 charge_revision

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `rental_id` | varchar(40) | N | 없음 | 대여 번호 | F-BIL-12·17·18 |
| `revision` | bigint | N | 없음 | 확정 차수. rental이 1부터 올림 | F-BIL-12·17·18 |
| `tenant_id` | varchar(3) | N | 없음 | 이벤트에 담긴 지자체 번호. 대여의 지자체와 다르면 최종 거절 | F-BIL-12·17 |
| `amount` | integer | N | 없음 | 이 차수의 확정 요금(원). 그 차수의 전체 금액 | F-BIL-12·17·18 |
| `end_reason` | varchar(30) | N | 없음 | 종료 사유. rental이 준 코드 그대로 | F-BIL-12·17 |
| `correction_cause` | varchar(30) | Y | 없음 | 정정 원인. 차수 2 이상에서 rental이 준 코드 | F-BIL-12·18 |
| `is_no_charge_end` | boolean | N | false | 요금 없이 종료 표시 | F-BIL-12·17·18 |
| `result` | varchar(20) | N | 없음 | 처리 결과 | F-BIL-12·17·18 |
| `reject_reason` | varchar(30) | Y | 없음 | 최종 거절 사유. EV-BIL-01에 담음 | F-BIL-12·17 |
| `received_at` | timestamptz | N | 없음 | 처음 받은 시각 | F-BIL-17 |
| `processed_at` | timestamptz | Y | 없음 | 반영 완료 또는 최종 거절로 결과를 저장한 시각. 보관 중이면 NULL | F-BIL-12·17·18 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_charge_revision` | `rental_id, revision` | 같은 대여·차수는 한 번만 처리. EV-RNT-02가 여러 번 와도 한 행 | NF-BIL-05 |
| FK | `fk_charge_revision_rental_charge` | `rental_id → rental_charge(rental_id)` | 요금 확정 결과 없는 차수 기록이 생기지 않음 | D-BIL-06 |
| UNIQUE | `uq_rev_held` | `(rental_id) WHERE result = 'HELD'` | 대여 하나에 보관한 정정은 하나. 더 큰 차수를 보관하면 앞의 것을 `SUPERSEDED`로 바꿈 | D-BIL-23 |
| CHECK | `ck_rev_tenant` | `tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |
| CHECK | `ck_rev_value` | `revision >= 1 AND amount >= 0 AND (NOT is_no_charge_end OR amount = 0)` | 차수와 금액의 범위 | D-BIL-15 |
| CHECK | `ck_rev_result` | `result IN ('APPLIED','REJECTED','HELD','SUPERSEDED')` | 허용된 결과만 저장 | D-BIL-23 |
| CHECK | `ck_rev_reject` | `(result = 'REJECTED') = (reject_reason IS NOT NULL) AND (reject_reason IS NULL OR reject_reason IN ('TENANT_MISMATCH','NOT_THEFT_CHARGE','AMOUNT_INCREASED','REFUND_OVER_PAID'))` | 최종 거절에만 사유가 있음. 사유 누락 0건 | NF-BIL-05 |
| CHECK | `ck_rev_processed` | `(result IN ('APPLIED','REJECTED')) = (processed_at IS NOT NULL)` | 결과를 저장한 차수에만 처리 시각이 있음. EV-BIL-01을 보낸 차수와 같음 | D-BIL-23 |

기능명세서 0.2의 '보관한 정정'은 따로 테이블을 두지 않고 이 테이블의 `HELD` 행으로 둡니다. 반영하면 같은 행을 `APPLIED`나 `REJECTED`로 바꿉니다. 같은 차수가 다시 오면 PK로 찾아 저장한 결과를 다시 보내고, `HELD`면 아무것도 보내지 않습니다(F-BIL-17 E1).

같은 차수인데 금액이나 종료 사유가 저장한 것과 다르면 이 행을 바꾸지 않고 `ops_case`에 남깁니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `result` | APPLIED | 반영 완료. EV-BIL-01 반영 완료를 보냄 | F-BIL-12 4단계, F-BIL-17 4단계 |
| `result` | REJECTED | 최종 거절. EV-BIL-01 최종 거절과 사유를 보냄 | F-BIL-12 E2·E3 |
| `result` | HELD | 보관한 정정. 미납 결제가 끝나면 반영. EV-BIL-01을 아직 보내지 않음 | F-BIL-12 E1 |
| `result` | SUPERSEDED | 보관 중에 더 큰 차수가 와서 반영하지 않고 끝냄. 보관한 것보다 작은 차수를 뒤늦게 처음 받았을 때도 같음 | F-BIL-12 E1 |
| `reject_reason` | TENANT_MISMATCH | 다른 지자체 | F-BIL-12 E2 |
| `reject_reason` | NOT_THEFT_CHARGE | 정정할 수 있는 요금이 아님. 앞 차수의 종료 사유가 `THEFT_CONVERTED`, `THEFT_REPORTED`, `ADMIN_RETURN`이 아님 | F-BIL-12 E2, D-BIL-17 |
| `reject_reason` | AMOUNT_INCREASED | 금액 증가. 보관한 정정(`HELD`)이 있으면 그 금액과 비교 | F-BIL-12 E2, D-BIL-17 |
| `reject_reason` | REFUND_OVER_PAID | 환불 요청 합계가 최초 납부액을 넘음 | F-BIL-12 E3 |

### 3.11 arrears

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `arrears_id` | varchar(40) | N | 없음 | 미납 번호. billing이 발급. payment에는 원 업무 항목 번호로 줌(D-BIL-49) | F-BIL-05~07·09·12·13·17·18 |
| `rental_id` | varchar(40) | N | 없음 | 대여 번호 | F-BIL-05·07·12·17 |
| `user_id` | varchar(40) | N | 없음 | 회원 번호 | F-BIL-05·06·09·13 |
| `tenant_id` | varchar(3) | N | 없음 | 지자체 번호 | F-BIL-05·06·09·12 |
| `reason` | varchar(30) | N | 없음 | 발생 사유. 첫 확정의 종료 사유 코드 | F-BIL-05·09·12 |
| `occurred_at` | timestamptz | N | 없음 | 발생 시각. 미납을 등록한 시각 | F-BIL-05·09 |
| `initial_amount` | integer | N | 없음 | 최초 청구액(원) | F-BIL-05·09 |
| `amount` | integer | N | 없음 | 현재 확정액(원). 정정으로 줄어듦 | F-BIL-05~07·09·12·17·18 |
| `paid_amount` | integer | Y | 없음 | 최초 납부액(원). 납부될 때 결제 항목에 기록된 금액 | F-BIL-05·07·12·18 |
| `status` | varchar(20) | N | 'UNPAID' | 미납 상태 | F-BIL-01·05~07·09~13·17·18 |
| `active_request_id` | varchar(40) | Y | 없음 | 이 미납을 담고 진행 중인 미납 결제 요청 번호. 없으면 NULL | F-BIL-05·06·12·18 |
| `payment_id` | varchar(40) | Y | 없음 | 납부한 결제 번호 | F-BIL-12·18·19 |
| `payment_item_id` | varchar(40) | Y | 없음 | 원 결제 항목 번호. 차액 환불의 대상 | F-BIL-12·18·19 |
| `paid_at` | timestamptz | Y | 없음 | 납부 완료 시각(payment의 결제 종료 시각) | F-BIL-05·18 |
| `canceled_at` | timestamptz | Y | 없음 | 납부 전에 0원으로 정정돼 취소된 시각 | F-BIL-12 |
| `refund_requested_total` | integer | N | 0 | 환불 예정 총액(원). 차액 환불로 요청한 금액의 합. 실패가 확정된 시도는 다시 요청할 때 한 번만 셈 | F-BIL-05·07·12 |
| `refunded_total` | integer | N | 0 | 환불 완료액(원) | F-BIL-05·07·12·19 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_arrears` | `arrears_id` | 미납 식별 | R-BIL-01 |
| FK | `fk_arrears_rental_charge` | `rental_id → rental_charge(rental_id)` | 요금 확정 없는 미납이 생기지 않음 | F-BIL-17 |
| FK | `fk_arrears_arrears_payment` | `active_request_id → arrears_payment(request_id)` | 진행 중 표시는 실제 결제 요청을 가리킴 | R-BIL-05 |
| UNIQUE | `uq_arrears_rental` | `(rental_id)` | 대여 하나에 미납 하나. 중복 청구 방지 | NF-BIL-05 |
| CHECK | `ck_arrears_tenant` | `tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |
| CHECK | `ck_arrears_amount` | `initial_amount > 0 AND amount >= 0 AND amount <= initial_amount` | 정정은 감액만. 현재 확정액이 최초 청구액을 넘지 않음 | D-BIL-17 |
| CHECK | `ck_arrears_status` | `status IN ('UNPAID','PAID','CANCELED')` | 허용된 상태만 저장 | 0.3 |
| CHECK | `ck_arrears_paid` | `(status = 'PAID') = (paid_amount IS NOT NULL) AND (status = 'PAID') = (payment_item_id IS NOT NULL) AND (status = 'PAID') = (payment_id IS NOT NULL) AND (status = 'PAID') = (paid_at IS NOT NULL)` | 납부 완료에만 납부액과 원 결제 항목이 있음 | F-BIL-18 |
| CHECK | `ck_arrears_canceled` | `(status = 'CANCELED') = (canceled_at IS NOT NULL) AND (status <> 'CANCELED' OR amount = 0)` | 취소는 0원으로 정정된 미납뿐 | F-BIL-12 2단계 |
| CHECK | `ck_arrears_active` | `active_request_id IS NULL OR status = 'UNPAID'` | 진행 중 결제 표시는 미납 상태에만 있음 | R-BIL-05 |
| CHECK | `ck_arrears_refund` | `refunded_total >= 0 AND refunded_total <= refund_requested_total AND (refund_requested_total = 0 OR (paid_amount IS NOT NULL AND refund_requested_total <= paid_amount - amount))` | 환불 요청 합계가 최초 납부액을 넘지 않고, 감액한 만큼만 요청 | D-BIL-21, F-BIL-12 E3 |
| INDEX | `ix_arrears_user` | `(user_id, status, tenant_id, occurred_at)` | 내 미납 내역과 전국·지자체별 합계 | F-BIL-05 |
| INDEX | `ix_arrears_tenant` | `(tenant_id, status, user_id)` | 지자체 미수금과 이용자별 미납 | F-BIL-09 |

**같은 미납이 두 결제에 들어가지 않게 하는 방법.** 미납 결제 요청을 만들 때 대상 미납마다 `UPDATE arrears SET active_request_id = :요청 WHERE arrears_id = ? AND status = 'UNPAID' AND active_request_id IS NULL`을 합니다. 한 건이라도 바뀐 행이 0이면 트랜잭션을 되돌리고 겹친 항목과 진행 중 시도를 안내합니다(F-BIL-06 E2). 결제가 끝나면 같은 트랜잭션에서 `active_request_id`를 비웁니다. 요금 정정은 이 컬럼이 차 있으면 반영하지 않고 보관합니다(F-BIL-12 E1).

납부 완료는 `UPDATE … WHERE arrears_id = ? AND status = 'UNPAID' AND active_request_id = :요청`으로 그 시도의 대상만 바꿉니다. 이전 시도의 늦은 결과는 조건에 맞지 않아 새 시도를 건드리지 못합니다(R-BIL-06).

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `status` | UNPAID | 미납 | 0.3 |
| `status` | PAID | 납부 완료 | 0.3 |
| `status` | CANCELED | 취소 | 0.3 |

### 3.12 arrears_payment

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `request_id` | varchar(40) | N | 없음 | 미납 결제 요청 번호. billing이 발급. payment에는 원 업무 번호로 줌 | F-BIL-06·08·12·13·18·21 |
| `user_id` | varchar(40) | N | 없음 | 회원 번호 | F-BIL-06·08·13 |
| `tenant_id` | varchar(3) | N | 없음 | 지자체 번호. 한 요청에는 한 지자체의 미납만 | F-BIL-06·18·21 |
| `request_key` | varchar(80) | N | 없음 | 시민이 보낸 요청 고유값 | F-BIL-06 |
| `total_amount` | integer | N | 없음 | 전체 결제액(원). 항목 금액의 합 | F-BIL-06·08·18 |
| `status` | varchar(20) | N | 'CHECKING' | 처리 상태 | F-BIL-06·08·12·13·18·21 |
| `payment_id` | varchar(40) | Y | 없음 | 결제 번호. 결제 생성 응답을 받지 못했으면 NULL | F-BIL-06·08·18·21 |
| `is_delay_guided` | boolean | N | false | 시민에게 '확인 중'으로 안내했는지(D-BIL-47) | F-BIL-06·18·21 |
| `requested_at` | timestamptz | N | 없음 | 요청 시각 | F-BIL-06·21 |
| `closed_at` | timestamptz | Y | 없음 | 반영 완료 또는 결제 종료로 끝난 시각 | F-BIL-18·21 |
| `end_reason` | varchar(30) | Y | 없음 | 결제 종료 사유. 같은 요청 고유값의 재요청에도 같은 사유를 답함(D-BIL-57). 결제 종료로 끝난 요청만 있음 | F-BIL-06·18·21 |
| `check_count` | integer | N | 0 | payment에 같은 요청을 다시 불러 확인한 횟수. 결제 번호를 받으면 0부터 다시 셈(D-BIL-24) | F-BIL-21 |
| `next_check_at` | timestamptz | Y | 없음 | 다음 확인 시각. 결과가 확정되면 NULL | F-BIL-21 |
| `ops_alerted_at` | timestamptz | Y | 없음 | 확인 10회나 20분을 넘겨 ROOT 운영 경보 요청을 보낸 시각. 한 번만 보내는 표시 | F-BIL-21 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_arrears_payment` | `request_id` | 시도 식별. payment의 `uq_payment_source`와 짝 | R-BIL-06 |
| UNIQUE | `uq_apay_request` | `(user_id, request_key)` | 같은 납부 요청은 시도 하나(F-BIL-06 A1). 이 시도를 안내받은 다른 고유값은 `arrears_payment_key`(3.25) | NF-BIL-01 |
| UNIQUE | `uq_apay_payment` | `(payment_id) WHERE payment_id IS NOT NULL` | 결제 번호 하나에 시도 하나 | R-BIL-06 |
| CHECK | `ck_apay_tenant` | `tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |
| CHECK | `ck_apay_status` | `total_amount > 0 AND status IN ('CHECKING','APPLIED','ENDED')` | 허용된 상태만 저장 | 0.3 |
| CHECK | `ck_apay_closed` | `(status = 'CHECKING') = (closed_at IS NULL)` | 확인 중일 때만 종료 시각이 빔 | 0.3 |
| CHECK | `ck_apay_end` | `(status = 'ENDED') = (end_reason IS NOT NULL) AND (end_reason IS NULL OR end_reason IN ('PAYMENT_CREATE_REJECTED','PAYMENT_NOT_COMPLETED'))` | 결제 종료로 끝난 요청에만 정해진 사유가 있음 | D-BIL-57 |
| INDEX | `ix_apay_user` | `(user_id, requested_at DESC)` | 회원의 납부 시도 조회 | F-BIL-08 |
| INDEX | `ix_apay_check` | `(next_check_at) WHERE status = 'CHECKING'` | 미결 결제 확인 대상 | D-BIL-04·24 |

상태는 `UPDATE … WHERE request_id = ? AND status = 'CHECKING'`으로 바꿉니다. 바뀐 행이 1일 때만 대상 미납을 납부 완료로 바꾸고 `member.unpaid_count`를 내립니다. payment에 다시 확인하는 방법은 `purchase_order`(3.3)와 같습니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `status` | CHECKING | 결제 확인 중 | 0.3 |
| `status` | APPLIED | 반영 완료 | 0.3 |
| `status` | ENDED | 결제 종료 | 0.3 |
| `end_reason` | PAYMENT_CREATE_REJECTED | 결제 생성이 명시적으로 거절됨 | D-BIL-57 |
| `end_reason` | PAYMENT_NOT_COMPLETED | 결제 실패·취소·만료 | D-BIL-57 |

### 3.13 arrears_payment_item

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `request_id` | varchar(40) | N | 없음 | 미납 결제 요청 번호 | F-BIL-06·08·18 |
| `arrears_id` | varchar(40) | N | 없음 | 미납 번호 | F-BIL-06·08·18 |
| `item_seq` | integer | N | 없음 | 요청 안의 순서(1부터). payment에 준 순서 | F-BIL-06 |
| `amount` | integer | N | 없음 | 건별 결제 금액(원). 요청할 때의 현재 확정액 | F-BIL-06·08·18 |
| `payment_item_id` | varchar(40) | Y | 없음 | payment의 항목 번호. 결제 종료에서 받음 | F-BIL-18 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_arrears_payment_item` | `request_id, arrears_id` | 한 요청에 같은 미납이 두 번 들어가지 않음 | R-BIL-02 |
| FK | `fk_arrears_payment_item_arrears_payment` | `request_id → arrears_payment(request_id)` | 요청 없는 항목이 생기지 않음 | F-BIL-06 |
| FK | `fk_arrears_payment_item_arrears` | `arrears_id → arrears(arrears_id)` | 없는 미납을 결제하지 않음 | F-BIL-06 |
| UNIQUE | `uq_apitem_seq` | `(request_id, item_seq)` | 순서가 겹치지 않음 | F-BIL-06 |
| CHECK | `ck_apitem_amount` | `amount > 0 AND item_seq >= 1` | 0원 항목을 만들지 않음 | Payment D-PAY-02 |
| INDEX | `ix_apitem_arrears` | `(arrears_id)` | 미납의 납부 시도 이력 | F-BIL-05 |

### 3.14 charge_correction

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `rental_id` | varchar(40) | N | 없음 | 대여 번호 | F-BIL-12·19·21 |
| `revision` | bigint | N | 없음 | 정정한 확정 차수(2 이상) | F-BIL-12·19·21 |
| `arrears_id` | varchar(40) | N | 없음 | 대상 미납 번호 | F-BIL-12·19·21 |
| `user_id` | varchar(40) | N | 없음 | 회원 번호 | F-BIL-12·13 |
| `tenant_id` | varchar(3) | N | 없음 | 지자체 번호 | F-BIL-12·21 |
| `before_amount` | integer | N | 없음 | 정정 전 확정액(원) | F-BIL-12 |
| `after_amount` | integer | N | 없음 | 정정 후 확정액(원) | F-BIL-12 |
| `refund_amount` | integer | N | 0 | 돌려줄 차액(원). 납부 전 정정이면 0 | F-BIL-12·19·21 |
| `status` | varchar(20) | N | 없음 | 처리 상태 | F-BIL-12·13·19·21 |
| `attempt_seq` | integer | N | 0 | 차액 환불의 현재 시도 순번. 환불할 차액이 없으면 0 | F-BIL-12·21 |
| `completed_at` | timestamptz | Y | 없음 | 차액 환불이 확정된 시각 | F-BIL-19 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_charge_correction` | `rental_id, revision` | 정정 하나는 한 번만 반영 | D-BIL-21 |
| FK | `fk_charge_correction_charge_revision` | `(rental_id, revision) → charge_revision(rental_id, revision)` | 받은 차수의 정정만 기록 | D-BIL-23 |
| FK | `fk_charge_correction_arrears` | `arrears_id → arrears(arrears_id)` | 대상 미납이 있어야 함 | F-BIL-12 |
| CHECK | `ck_corr_tenant` | `tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |
| CHECK | `ck_corr_amount` | `revision >= 2 AND after_amount >= 0 AND after_amount <= before_amount AND refund_amount >= 0 AND refund_amount <= before_amount - after_amount` | 감액만. 차액은 줄어든 금액을 넘지 않음 | D-BIL-17·21 |
| CHECK | `ck_corr_status` | `status IN ('FIXED','REFUND_WAIT','REFUNDED','MANUAL')` | 허용된 상태만 저장 | 0.3 |
| CHECK | `ck_corr_refund` | `(status = 'FIXED') = (refund_amount = 0) AND (status = 'FIXED') = (attempt_seq = 0) AND (status = 'REFUNDED') = (completed_at IS NOT NULL)` | 차액이 없으면 정정 완료로 끝남. 차액이 있으면 시도 순번이 1 이상 | D-BIL-05 |
| INDEX | `ix_corr_open` | `(user_id) WHERE status IN ('REFUND_WAIT','MANUAL')` | 탈퇴 전 진행 중 차액 환불 확인(F-BIL-13 E1) | D-BIL-14 |
| INDEX | `ix_corr_arrears` | `(arrears_id)` | 미납의 정정 이력 | F-BIL-05 |

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `status` | FIXED | 정정 완료 | 0.3 |
| `status` | REFUND_WAIT | 환불 대기 | 0.3 |
| `status` | REFUNDED | 환불 완료 | 0.3 |
| `status` | MANUAL | 수동 확인 필요 | 0.3 |

### 3.15 diff_refund

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `refund_reason_id` | varchar(80) | N | 없음 | 환불 사유 번호. `{대여 번호}:{확정 차수}:{시도 순번}`(D-BIL-49) | F-BIL-12·19·21 |
| `rental_id` | varchar(40) | N | 없음 | 대여 번호 | F-BIL-12·19·21 |
| `revision` | bigint | N | 없음 | 확정 차수 | F-BIL-12·19·21 |
| `attempt_seq` | integer | N | 없음 | 시도 순번(1부터). 앞 시도의 실패가 확정된 뒤에만 올림 | F-BIL-12·21 |
| `tenant_id` | varchar(3) | N | 없음 | 지자체 번호 | F-BIL-21 |
| `payment_id` | varchar(40) | N | 없음 | 원 결제 번호 | F-BIL-12·21 |
| `payment_item_id` | varchar(40) | N | 없음 | 원 결제 항목 번호 | F-BIL-12·19·21 |
| `amount` | integer | N | 없음 | 환불할 차액(원). 시도가 바뀌어도 같은 금액 | F-BIL-12·19·21 |
| `status` | varchar(20) | N | 'WAITING' | 시도의 상태 | F-BIL-12·19·21 |
| `payment_refund_id` | varchar(40) | Y | 없음 | payment의 환불 번호 | F-BIL-19 |
| `card_cancel_amount` | integer | Y | 없음 | 카드 취소액(원) | F-BIL-19 |
| `mileage_restore_amount` | integer | Y | 없음 | 마일리지 복구액(P) | F-BIL-19 |
| `fail_reason` | varchar(30) | Y | 없음 | 실패 사유. payment가 준 값 | F-BIL-19 |
| `decline_reason` | varchar(20) | Y | 없음 | 취소 거절 사유. payment가 EV-PAY-03이나 재호출 응답에 준 값. 실패일 때만 있고 받지 못했으면 NULL. 수동 확인 상세에 보여 줌(D-BIL-54) | F-BIL-19·21 |
| `restarted_by` | varchar(40) | Y | 없음 | 이 시도를 연 청구 운영 담당자의 계정 번호. 첫 시도는 NULL | F-BIL-21 |
| `requested_at` | timestamptz | Y | 없음 | payment에 처음 요청한 시각 | F-BIL-21 |
| `closed_at` | timestamptz | Y | 없음 | 완료 또는 실패가 확정된 시각 | F-BIL-19 |
| `operator_alerted_at` | timestamptz | Y | 없음 | 확인 10회나 20분을 넘겨 배정된 담당자에게 알린 시각. 한 번만. 배정 알림과 종류 코드를 달리해 보냄(notification은 같은 업무·배정 순서·종류를 한 건으로 봄) | F-BIL-21 |
| `check_count` | integer | N | 0 | payment에 같은 요청을 다시 불러 확인한 횟수 | F-BIL-21 |
| `next_check_at` | timestamptz | Y | 없음 | 다음 확인 시각. 결과가 확정되면 NULL | F-BIL-21 |
| `ops_alerted_at` | timestamptz | Y | 없음 | 확인 10회나 20분을 넘겨 ROOT 운영 경보 요청을 보낸 시각. 한 번만 보내는 표시 | F-BIL-21 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_diff_refund` | `refund_reason_id` | 환불 사유 번호 하나에 시도 하나. payment의 `uq_refund_reason`과 짝 | D-BIL-05 |
| FK | `fk_diff_refund_charge_correction` | `(rental_id, revision) → charge_correction(rental_id, revision)` | 정정 없는 차액 환불이 생기지 않음 | D-BIL-05 |
| UNIQUE | `uq_drefund_seq` | `(rental_id, revision, attempt_seq)` | 정정 하나에 같은 순번이 두 번 생기지 않음 | D-BIL-21 |
| UNIQUE | `uq_drefund_open` | `(rental_id, revision) WHERE status IN ('WAITING','REQUESTED')` | 정정 하나에 진행 중 시도는 하나. 미확정 중에는 새 순번을 열 수 없음 | F-BIL-21 E2 |
| CHECK | `ck_drefund_tenant` | `tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |
| CHECK | `ck_drefund_id` | `refund_reason_id = rental_id \|\| ':' \|\| revision::text \|\| ':' \|\| attempt_seq::text AND attempt_seq >= 1 AND amount > 0` | 환불 사유 번호가 세 값과 어긋나지 않음 | D-BIL-49 |
| CHECK | `ck_drefund_status` | `status IN ('WAITING','REQUESTED','COMPLETED','FAILED')` | 허용된 상태만 저장 | D-BIL-05 |
| CHECK | `ck_drefund_decline` | `decline_reason IS NULL OR (fail_reason IS NOT NULL AND decline_reason IN ('NOT_APPROVED','OVER_AMOUNT','ANOMALY'))` | 취소 거절 사유는 실패 사유가 있는 시도에만 있고 payment의 세 값만 저장. 실패 뒤 늦게 완료돼도 남음 | D-BIL-54 |
| CHECK | `ck_drefund_restart` | `(attempt_seq = 1) = (restarted_by IS NULL)` | 두 번째 시도부터는 연 담당자가 남음 | D-BIL-36 |
| INDEX | `ix_drefund_check` | `(next_check_at) WHERE status IN ('WAITING','REQUESTED')` | 차액 환불 요청과 확인 대상 | D-BIL-25 |

정정을 반영하는 트랜잭션에서 `charge_correction`과 첫 시도(`attempt_seq = 1`, `WAITING`)를 함께 넣습니다. payment 호출은 그 뒤 1분 주기 확인이 합니다. 정정 반영이 payment 응답에 묶이지 않습니다(D-BIL-05).

**payment에 요청하는 방법.** 부르기 전에 `UPDATE … SET status = 'REQUESTED', check_count = …, next_check_at = :다음 확인 시각 WHERE refund_reason_id = ? AND status IN ('WAITING','REQUESTED') AND next_check_at = :읽은 값`을 커밋합니다. 바뀐 행이 1인 쪽만 부르므로 pod 2개가 같은 건을 집어도 한 번만 요청하고, 부르다 멈춰도 다음 확인 시각에 이어집니다. 다음 확인 시각은 요청한 시각이 아니라 회차가 시작된 분에서 셉니다. 요청한 시각에서 세면 매분 0초에 도는 다음 회차가 그 건을 건너뜁니다. 첫 요청(`WAITING`)은 `requested_at`만 채우고 `check_count`를 올리지 않습니다.

시도가 `COMPLETED`가 되면 같은 트랜잭션에서 `charge_correction.status`를 `REFUNDED`로, `arrears.refunded_total`을 올립니다. `FAILED`가 되면 정정을 `MANUAL`로 바꾸고 `ops_case`를 엽니다. 그 정정의 앞 시도에서 연 건이 열려 있으면 새로 열지 않고 그 건을 씁니다(3.16의 다시 실패했을 때, D-BIL-68). 실패로 닫힌 시도에 뒤늦게 완료가 오면 `UPDATE … WHERE refund_reason_id = ? AND status = 'FAILED'`로 완료 처리하고 열려 있던 `ops_case`를 닫습니다(0.3의 수동 확인 필요 → 환불 완료).

**다시 시작하는 방법.** 회원 행을 잡은 뒤 `charge_correction`을 `UPDATE … SET status = 'REFUND_WAIT', attempt_seq = attempt_seq + 1 WHERE rental_id = ? AND revision = ? AND attempt_seq = :실패한 순번 AND status = 'MANUAL'`로 바꿉니다. 바뀐 행이 1일 때만 같은 트랜잭션에서 다음 시도를 `WAITING`으로 넣고 `restarted_by`에 담당 계정을, `ops_case_history`에 `CHECKED`(원거래 대조 결과)와 `RESTARTED`(조치 사유)를 남깁니다. 금액과 원 결제 항목은 앞 시도의 값을 그대로 씁니다.

**미확정을 담당자에게 알리는 방법.** 그 정정의 열린 `DIFF_REFUND_FAILED` 건에 담당 계정이 있고, 그 계정이 사용 중이고 차단되지 않았고 버전이 배정 당시와 같을 때만 `operator_alerted_at`을 채우고 EV-BIL-03을 넣습니다. 그런 계정이 없으면 비워 두고 다음 확인 때 다시 봅니다. `ops_alerted_at`과 따로 판단합니다(F-BIL-21 E2).

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `status` | WAITING | 저장만 하고 payment에 아직 요청하지 않음 | F-BIL-12 3단계 |
| `status` | REQUESTED | payment에 요청함. 결과를 기다림 | F-BIL-21 3단계 |
| `status` | COMPLETED | 환불 완료 | F-BIL-19 2단계 |
| `status` | FAILED | 실패 확정. 정정은 수동 확인 필요가 됨 | F-BIL-19 3단계 |

### 3.16 ops_case

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `case_id` | varchar(40) | N | 없음 | 원인 번호. billing이 발급. EV-BIL-03과 EV-COM-01의 원인 번호이고, EV-BIL-03에는 업무 번호로도 같은 값을 담음 | F-BIL-12·16~21 |
| `case_type` | varchar(30) | N | 없음 | 확인할 일의 종류 | F-BIL-12·16~21 |
| `handling` | varchar(10) | N | 없음 | 누가 처리하는지 | F-BIL-21 |
| `target_type` | varchar(20) | N | 없음 | 대상 종류 | F-BIL-12·16~21 |
| `target_id` | varchar(80) | N | 없음 | 대상 번호. 종류마다 한 건만 열리게 하는 기준 | F-BIL-12·16~21 |
| `tenant_id` | varchar(3) | Y | 없음 | 지자체 번호. 회원 단위 건은 NULL | F-BIL-21 |
| `user_id` | varchar(40) | Y | 없음 | 관련 회원 번호 | F-BIL-21 |
| `detail` | jsonb | Y | 없음 | 받은 값과 저장한 값의 차이처럼 확인에 필요한 내용 | F-BIL-12·17~20 |
| `status` | varchar(10) | N | 'OPEN' | 열림 / 닫힘 | F-BIL-12·16·17·19~21 |
| `assignee_id` | varchar(40) | Y | 없음 | 현재 담당 계정 번호. 배정 대기면 NULL | F-BIL-21 |
| `assignee_version` | bigint | Y | 없음 | 배정 당시의 계정 상태 버전 | F-BIL-21 |
| `assign_seq` | bigint | N | 0 | 배정 변경 순서. 배정·해제·재배정마다 1씩 올림. EV-BIL-03에 담음 | F-BIL-21 |
| `assigned_by` | varchar(40) | Y | 없음 | 배정한 중앙 MASTER의 계정 번호 | F-BIL-21 |
| `assigned_at` | timestamptz | Y | 없음 | 배정한 시각 | F-BIL-21 |
| `opened_at` | timestamptz | N | 없음 | 연 시각 | F-BIL-21 |
| `closed_at` | timestamptz | Y | 없음 | 닫은 시각 | F-BIL-12·16·17·19~21 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_ops_case` | `case_id` | 원인 번호 식별 | D-BIL-36 |
| UNIQUE | `uq_case_target` | `(case_type, target_type, target_id)` | 같은 일로 건과 경보가 두 번 생기지 않음. 같은 정정·같은 확정이 다시 와도 한 건. 다시 온 탈퇴 확정의 재경보는 아래 "탈퇴 확정 충돌 건에 넣는 값"을 따름 | F-BIL-12 E2 |
| CHECK | `ck_case_tenant` | `tenant_id IS NULL OR tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |
| CHECK | `ck_case_type` | `case_type IN ('LATE_SUCCESS','RESULT_MISMATCH','DIFF_REFUND_FAILED','CORRECTION_REJECTED','CHARGE_CONFLICT','REFUNDED_PASS_RIDE','WITHDRAWAL_CONFLICT') AND handling IN ('ASSIGN','ROOT','RECORD') AND target_type IN ('ORDER','ARREARS_PAYMENT','PASS_REFUND','DIFF_REFUND','CHARGE_REVISION','PASS_USAGE','WITHDRAWAL') AND status IN ('OPEN','CLOSED')` | 허용된 값만 저장 | R-BIL-07 |
| CHECK | `ck_case_closed` | `(status = 'CLOSED') = (closed_at IS NOT NULL)` | 닫힌 건에만 닫은 시각이 있음 | D-BIL-36 |
| CHECK | `ck_case_assign` | `(assignee_id IS NULL) = (assignee_version IS NULL) AND (assignee_id IS NULL) = (assigned_by IS NULL) AND (assignee_id IS NULL) = (assigned_at IS NULL) AND (assignee_id IS NULL OR handling = 'ASSIGN') AND assign_seq >= 0` | 배정 정보는 함께 있거나 함께 비고, 수동 확인 건에만 있음 | D-BIL-42·46 |
| INDEX | `ix_case_waiting` | `(opened_at) WHERE handling = 'ASSIGN' AND status = 'OPEN' AND assignee_id IS NULL` | 중앙 MASTER의 배정 대기 목록 | D-BIL-42 |
| INDEX | `ix_case_assignee` | `(assignee_id) WHERE status = 'OPEN'` | 담당자의 배정 건 조회, 담당 계정이 중지됐을 때 해제할 건 찾기 | D-BIL-46 |

**배정을 바꾸는 방법.** 배정·재배정·해제는 `UPDATE … SET assignee_id = ?, assign_seq = assign_seq + 1 WHERE case_id = ? AND assign_seq = :읽은 값 AND status = 'OPEN'`. 바뀐 행이 1일 때만 같은 트랜잭션에서 `ops_case_history` 한 줄과 EV-BIL-03을 넣습니다. 담당 계정이 중지되거나 버전이 올라가면 `ix_case_assignee`로 그 계정의 열린 건을 찾아 같은 방식으로 해제합니다(D-BIL-46). 배정과 재배정은 같은 트랜잭션에서 새 담당 계정의 `billing_operator` 행을 `FOR SHARE`로 먼저 잡고, 사용 중이고 차단되지 않았는지와 버전을 읽은 뒤 건을 바꿉니다. 중지와 버전 반영은 `billing_operator` 행을 먼저 바꾸고 그다음 문장에서 열린 건을 찾습니다. 이 순서가 아니면 배정과 중지가 겹쳤을 때 중지된 계정에 배정이 남고 배정 대기 목록에도 나오지 않습니다.

**다시 시작한 차액 환불이 또 실패했을 때.** `DIFF_REFUND_FAILED`의 `target_id`는 그 정정에서 처음 실패한 시도의 환불 사유 번호이고 재시작해도 바꾸지 않습니다. 또 실패하면 그 정정의 열린 건을 찾아 잡고, 담당 계정이 있으면 같은 계정에 다시 배정한 것으로 다룹니다. `assign_seq`를 1 올리고 `ops_case_history`에 `ASSIGNED`(처리 주체 `SYSTEM`, 이전과 새 담당 계정이 같음)와 EV-BIL-03 `ASSIGNED`를 넣습니다. `assigned_by`와 `assigned_at`은 중앙 MASTER가 배정한 값을 그대로 둡니다. 배정 대기면 건을 바꾸지 않습니다(D-BIL-68).

**잡는 순서.** 회원 행(`member`) → `billing_operator` → `ops_case` 순으로 잡습니다. 필요 없는 것은 건너뛰되 순서를 바꾸지 않습니다. 재시작, 환불 결과 반영, 배정, 계정 중지가 겹쳐도 서로를 기다리다 멈추지 않게 하기 위해서입니다.

**건을 닫는 방법.** 종료된 시도의 성공과 결과 불일치 건은 배정받은 담당자가 `UPDATE … SET status = 'CLOSED', closed_at = now() WHERE case_id = ? AND status = 'OPEN' AND assignee_id = :본인`으로 닫고, 바뀐 행이 1일 때만 같은 트랜잭션에서 `ops_case_history`에 `CHECKED`(대조 결과)와 `CLOSED`(조치 사유)를 넣습니다. 차액 환불 실패 건은 환불 완료를 반영하는 트랜잭션이 닫습니다(D-BIL-51).

배정하지 않는 건은 시스템이 닫습니다(D-BIL-70). `CORRECTION_REJECTED`, `CHARGE_CONFLICT`, `REFUNDED_PASS_RIDE`와 이미 탈퇴가 확정된 회원의 `WITHDRAWAL_CONFLICT`는 `status = 'CLOSED'`, `closed_at = opened_at`으로 넣고 `ops_case_history`에 `OPENED`와 `CLOSED`를 함께 남깁니다. 그 밖의 `WITHDRAWAL_CONFLICT`는 맞는 탈퇴 확정을 반영하는 트랜잭션이 회원 행을 잡은 채 `UPDATE … SET status = 'CLOSED', closed_at = :처리 시각 WHERE case_type = 'WITHDRAWAL_CONFLICT' AND user_id = ? AND status = 'OPEN'`으로 모두 닫고 건마다 `CLOSED`를 남깁니다. `uq_case_target`의 첫 컬럼이 `case_type`이라 몇 건 되지 않는 충돌 건만 읽습니다. 처리 주체는 모두 `SYSTEM`입니다.

**탈퇴 확정 충돌 건에 넣는 값.** `WITHDRAWAL_CONFLICT`의 `target_type`은 `WITHDRAWAL`, `target_id`는 확정으로 온 탈퇴 요청 번호입니다. 같은 확정이 다시 와도 `uq_case_target`으로 건은 하나만 생깁니다. 회원 단위 건이라 `tenant_id`는 NULL입니다. `detail`에는 `lockedWithdrawalRequestId`로 그 회원의 진행 중(`PROCESSING`) 잠금의 탈퇴 요청 번호를 넣고, 진행 중인 잠금이 없으면 null을 넣습니다(D-BIL-40).

건이 열린 채 같은 확정이 다시 와도 충돌이면 이벤트의 `occurredAt`을 `detail`의 `lastReplayedAt`(없으면 `opened_at`)과 비교합니다. 더 늦을 때만 `lastReplayedAt`에 그 값을, `lockedWithdrawalRequestId`에 지금 진행 중인 잠금의 번호를 넣고 EV-COM-01을 다시 보냅니다. 비교와 갱신은 `UPDATE` 한 문장이라 같은 이벤트가 겹쳐 와도 경보는 하나입니다.

상세 조회와 종료·재시작 직전에는 `assignee_id`가 본인인지, `billing_operator`가 사용 중인지, Gateway가 준 계정 상태 버전·`billing_operator.state_version`·`assignee_version` 세 값이 같은지 확인합니다(F-BIL-21 E3). 본인 배정 건 목록도 `assignee_id`와 `assignee_version`을 함께 조건으로 겁니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `case_type` | LATE_SUCCESS | 종료된 결제 시도에 성공이 옴 | S1 E2, F-BIL-18 E1 |
| `case_type` | RESULT_MISMATCH | 결제·환불 결과의 대상이나 금액이 저장한 것과 다름 | F-BIL-18 E1, F-BIL-19 E1 |
| `case_type` | DIFF_REFUND_FAILED | 차액 환불 실패 확정 | F-BIL-19 3단계 |
| `case_type` | CORRECTION_REJECTED | 요금 정정을 최종 거절함 | F-BIL-12 E2·E3 |
| `case_type` | CHARGE_CONFLICT | 같은 차수인데 금액이나 종료 사유가 다름 | F-BIL-17 E1 |
| `case_type` | REFUNDED_PASS_RIDE | 환불된 이용권에 늦은 대여 확정이 옴(이상 건) | F-BIL-16 E2, D-BIL-18 |
| `case_type` | WITHDRAWAL_CONFLICT | 진행 중인 잠금과 맞지 않는 탈퇴 확정이 옴(다른 요청 번호, 기록 없음, 이미 취소·교체된 요청) | F-BIL-20 E1 |
| `handling` | ASSIGN | 중앙 MASTER가 청구 운영 담당자에게 배정. `LATE_SUCCESS`, `RESULT_MISMATCH`, `DIFF_REFUND_FAILED` | D-BIL-36·42 |
| `handling` | ROOT | ROOT에 운영 경보 요청(EV-COM-01)을 한 번 보냄. `CORRECTION_REJECTED`, `CHARGE_CONFLICT`, `WITHDRAWAL_CONFLICT`. `WITHDRAWAL_CONFLICT`는 담당자가 다시 보낸 확정도 충돌이면 다시 보내고, 이미 탈퇴가 확정된 회원이면 보내지 않음 | D-BIL-40·70 |
| `handling` | RECORD | 기록만 남김. `REFUNDED_PASS_RIDE` | D-BIL-18 |
| `status` | OPEN | 열림 | D-BIL-36 |
| `status` | CLOSED | 닫힘 | D-BIL-36 |

### 3.17 ops_case_history

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `history_id` | bigint | N | 자동 증가 | 이력 순번. 바깥에 내보내지 않음 | F-BIL-21 |
| `case_id` | varchar(40) | N | 없음 | 원인 번호 | F-BIL-21 |
| `action` | varchar(20) | N | 없음 | 한 일 | F-BIL-21 |
| `actor_type` | varchar(10) | N | 없음 | 처리 주체 | F-BIL-21 |
| `actor_id` | varchar(40) | Y | 없음 | 사람이면 계정 번호. 시스템이면 NULL | F-BIL-21 |
| `assign_seq` | bigint | Y | 없음 | 이 일로 바뀐 배정 변경 순서 | F-BIL-21 |
| `from_assignee_id` | varchar(40) | Y | 없음 | 이전 담당 계정 번호 | F-BIL-21 |
| `to_assignee_id` | varchar(40) | Y | 없음 | 새 담당 계정 번호 | F-BIL-21 |
| `reason` | text | Y | 없음 | 조치 사유. 재시작에는 필수(D-BIL-36) | F-BIL-21 |
| `check_result` | text | Y | 없음 | 원거래 대조 결과 | F-BIL-21 |
| `occurred_at` | timestamptz | N | 없음 | 일어난 시각 | F-BIL-21 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_ops_case_history` | `history_id` | 이력 식별 | D-BIL-36 |
| FK | `fk_ops_case_history_ops_case` | `case_id → ops_case(case_id)` | 건 없는 이력이 생기지 않음 | D-BIL-36 |
| CHECK | `ck_chist_value` | `action IN ('OPENED','ASSIGNED','RELEASED','CHECKED','RESTARTED','CLOSED') AND actor_type IN ('SYSTEM','MASTER','OPERATOR')` | 허용된 값만 저장 | D-BIL-36 |
| CHECK | `ck_chist_actor` | `(actor_type = 'SYSTEM') = (actor_id IS NULL) AND (action <> 'RESTARTED' OR reason IS NOT NULL)` | 사람의 처리에는 계정 번호가, 재시작에는 조치 사유가 남음 | D-BIL-36 |
| INDEX | `ix_chist_case` | `(case_id, occurred_at)` | 건별 이력 조회 | D-BIL-36 |

넣기만 하고 고치거나 지우지 않습니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `action` | OPENED | 건을 엶 | D-BIL-36 |
| `action` | ASSIGNED | 배정·재배정. 다시 시작한 차액 환불이 또 실패해 같은 담당 계정에 다시 알린 것도 포함하며 이때 처리 주체는 SYSTEM | D-BIL-42·68 |
| `action` | RELEASED | 담당 계정 중지·버전 변경으로 배정 해제 | D-BIL-46 |
| `action` | CHECKED | 원거래 대조 | D-BIL-36 |
| `action` | RESTARTED | 차액 환불을 새 시도 순번으로 다시 시작 | F-BIL-21 3단계 |
| `action` | CLOSED | 건을 닫음 | D-BIL-36 |
| `actor_type` | SYSTEM | 이벤트 처리와 스케줄 | D-BIL-46 |
| `actor_type` | MASTER | 중앙 MASTER | D-BIL-42 |
| `actor_type` | OPERATOR | 청구 운영 담당자 | D-BIL-36 |

### 3.18 billing_operator

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `account_id` | varchar(40) | N | 없음 | 계정 번호. account가 발급 | F-BIL-21 |
| `status` | varchar(10) | N | 없음 | 계정 상태 | F-BIL-21 |
| `state_version` | bigint | N | 없음 | 계정 상태 버전. 더 큰 값만 반영 | F-BIL-21 |
| `is_blocked` | boolean | N | false | 같은 버전인데 상태가 다르게 와서 확인 전까지 수동 처리를 막는지 | F-BIL-21 |
| `synced_at` | timestamptz | N | 없음 | 통지나 대조로 마지막에 맞춘 시각 | F-BIL-21 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_billing_operator` | `account_id` | 계정당 한 행 | D-BIL-46 |
| CHECK | `ck_operator_status` | `status IN ('ACTIVE','STOPPED') AND state_version >= 0` | 허용된 상태만 저장 | D-BIL-46 |

`INSERT … ON CONFLICT (account_id) DO UPDATE SET …, is_blocked = false WHERE billing_operator.state_version < EXCLUDED.state_version`으로 사본에 없는 계정은 넣고, 늦은 통지는 버리고, 더 큰 버전을 받으면 차단을 풉니다(F-BIL-21 담당자 상태 확인). 통지의 버전이 사본과 같은데 상태가 다르면 `status`는 두고 `is_blocked`만 참으로 바꿉니다.

**하루 한 번 대조.** 첫 쪽을 부르기 전에 `account_id`와 `state_version`, `status`를 모두 읽어 둡니다. 받은 계정은 하나씩 따로 위와 같이 반영해, 하나가 실패해도 나머지를 계속합니다. 버전이 사본과 같으면 `UPDATE … SET status = :받은 상태, is_blocked = false, synced_at = now() WHERE account_id = ? AND state_version = :받은 버전 AND status = :읽어 둔 상태`로 원본 상태에 맞춥니다. account는 상태를 바꿀 때마다 버전을 올리므로 같은 버전의 상태는 원본이 맞습니다. 읽어 둔 버전이 받은 버전과 다르거나 읽어 둔 계정에 없던 행이면 이 갱신을 하지 않습니다. 상태까지 비교하는 것은 원본에서 계정이 지워진 날 두 pod의 대조가 겹칠 때, 지워지기 전의 목록을 받은 쪽이 중지로 바뀐 계정을 다시 사용으로 되돌리지 않게 하기 위해서입니다. 마지막 쪽까지 받은 뒤에는 읽어 둔 계정 가운데 받은 목록에 없는 계정을 `UPDATE … SET status = 'STOPPED', synced_at = now() WHERE account_id = ? AND state_version = :읽어 둔 버전 AND status = 'ACTIVE'`로 중지로 바꿉니다. `state_version`은 올리지 않습니다. 바뀐 행이 1일 때만 같은 트랜잭션에서 그 계정의 열린 건을 해제하므로(3.16) 두 pod가 함께 대조해도 해제와 EV-BIL-03은 한 번입니다. 읽어 둔 계정에 없던 행과 마지막 쪽까지 받지 못한 대조에서는 이 갱신을 하지 않습니다. `created_at`과 대조 시작 시각을 비교해 가리지 않습니다. DB 시각이 뒤로 가면 대조하는 사이에 발급된 계정이 앞선 것으로 보일 수 있습니다([디렉터리 설계](../백엔드_디렉터리_설계.md) 4.7, D-BIL-46).

중앙 MASTER의 배정할 수 있는 담당 계정 목록은 이 테이블에서 `status = 'ACTIVE' AND NOT is_blocked`인 행을 계정 번호 순서로 읽습니다. account를 부르지 않고, 수십 행이라 색인을 따로 두지 않습니다(D-BIL-52).

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `status` | ACTIVE | 사용 | D-BIL-46 |
| `status` | STOPPED | 중지 | D-BIL-46 |

### 3.19 tenant_snapshot

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `tenant_id` | varchar(3) | N | 없음 | 지자체 번호 | F-BIL-01·02·03·18·22 |
| `tenant_name` | text | Y | 없음 | 지자체 이름. EV-TNT-03으로 받음. 원본(tenant)처럼 길이를 제한하지 않음 | F-BIL-22 |
| `info_change_no` | bigint | Y | 없음 | 이름에 반영한 정보 변경 번호 | F-BIL-22 |
| `current_status` | varchar(16) | Y | 없음 | 적용 확정된 현재 상태. 이름만 먼저 받은 지자체는 NULL이고 사본에 없는 지자체로 봄 | F-BIL-01·02·03·18·22 |
| `is_purchase_allowed` | boolean | Y | 없음 | 현재 상태의 이용권 구매 판정값 | F-BIL-01·02·03 |
| `applied_no` | bigint | Y | 없음 | 현재 적용 번호. 보유자 알림의 중복 기준 | F-BIL-18·22 |
| `applied_at` | timestamptz | Y | 없음 | 현재 상태가 적용된 시각 | F-BIL-22 |
| `latest_change_no` | bigint | Y | 없음 | 예정 등록·교체·취소를 포함한 최신 변경 번호 | F-BIL-22 |
| `reservation_no` | bigint | Y | 없음 | 남은 예정의 예약 번호 | F-BIL-22 |
| `scheduled_status` | varchar(16) | Y | 없음 | 예정 상태 | F-BIL-01·02·03·22 |
| `is_scheduled_purchase_allowed` | boolean | Y | 없음 | 예정 상태의 이용권 구매 판정값 | F-BIL-01·02·03 |
| `scheduled_at` | timestamptz | Y | 없음 | 예정의 적용 시각. 지났으면 예정 상태의 판정값으로 구매를 판정(D-BIL-22) | F-BIL-01·02·03·22 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_tenant_snapshot` | `tenant_id` | 지자체당 한 행 | D-BIL-22 |
| CHECK | `ck_tenant_tenant` | `tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |
| CHECK | `ck_tenant_status` | `(current_status IS NULL AND is_purchase_allowed IS NULL AND applied_no IS NULL AND applied_at IS NULL AND latest_change_no IS NULL) OR (current_status IS NOT NULL AND current_status IN ('REGISTERED','READY','ACTIVE','PAUSED','ENDED') AND is_purchase_allowed IS NOT NULL AND applied_no IS NOT NULL AND applied_at IS NOT NULL AND latest_change_no IS NOT NULL)` | 상태를 받기 전에는 상태 칸이 모두 비고, 받은 뒤에는 모두 참 | F-BIL-22 |
| CHECK | `ck_tenant_schedule` | `(reservation_no IS NULL AND scheduled_status IS NULL AND is_scheduled_purchase_allowed IS NULL AND scheduled_at IS NULL) OR (current_status IS NOT NULL AND reservation_no IS NOT NULL AND scheduled_status IS NOT NULL AND scheduled_status IN ('REGISTERED','READY','ACTIVE','PAUSED','ENDED') AND is_scheduled_purchase_allowed IS NOT NULL AND scheduled_at IS NOT NULL)` | 예정 칸은 함께 있거나 함께 빔 | 공통 설계 8장 |
| CHECK | `ck_tenant_name` | `(tenant_name IS NULL) = (info_change_no IS NULL)` | 이름과 정보 변경 번호는 함께 있음 | F-BIL-22 |

한 트랜잭션에서 먼저 예정과 최신 변경 번호를 `UPDATE … WHERE tenant_id = ? AND (latest_change_no IS NULL OR latest_change_no < :받은 번호)`로, 다음에 적용 확정이면 현재 상태를 `… AND (applied_no IS NULL OR applied_no < :받은 현재 적용 번호)`로 바꿉니다. 지자체의 행을 `SELECT … FOR UPDATE`로 잡고 두 번호를 비교한 뒤 한 문장으로 바꿔도 같습니다. 처음 받아 상태 칸이 모두 비어 있으면 받은 변경의 종류와 관계없이 함께 온 현재 상태까지 한 문장으로 채웁니다. 이름은 `info_change_no` 조건으로 바꿉니다. 현재 상태의 바뀐 행이 0이면 알림 작업도 만들지 않습니다(F-BIL-22 E1). 다음 예정보다 늦게 온 적용 확정과 하루 한 번 대조로 찾은 적용 누락도 같은 문장으로 반영됩니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `current_status / scheduled_status` | REGISTERED | 등록 대기 | Tenant R-TNT-01 |
| `current_status / scheduled_status` | READY | 준비 | Tenant R-TNT-01 |
| `current_status / scheduled_status` | ACTIVE | 활성 | Tenant R-TNT-01 |
| `current_status / scheduled_status` | PAUSED | 운영 중지 | Tenant R-TNT-01 |
| `current_status / scheduled_status` | ENDED | 운영 종료 | Tenant R-TNT-01 |

### 3.20 closure_notice_job

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `tenant_id` | varchar(3) | N | 없음 | 지자체 번호 | F-BIL-18·22 |
| `applied_no` | bigint | N | 없음 | 운영 중지·종료가 적용된 현재 적용 번호 | F-BIL-18·22 |
| `notice_status` | varchar(16) | N | 없음 | 알릴 상태 | F-BIL-22 |
| `job_status` | varchar(16) | N | 'RUNNING' | 작업 상태 | F-BIL-22 |
| `last_user_id` | varchar(40) | Y | 없음 | 마지막으로 처리한 회원 번호. 멈추면 이 번호 다음부터 | F-BIL-22 |
| `finished_at` | timestamptz | Y | 없음 | 끝난 시각 | F-BIL-22 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_closure_notice_job` | `tenant_id, applied_no` | 적용 확정 하나에 작업 하나. 같은 이벤트가 여러 번 와도 한 건 | D-BIL-13·27 |
| CHECK | `ck_njob_tenant` | `tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |
| CHECK | `ck_njob_status` | `notice_status IN ('PAUSED','ENDED') AND job_status IN ('RUNNING','DONE','STOPPED')` | 허용된 값만 저장 | D-BIL-27 |
| CHECK | `ck_njob_finished` | `(job_status = 'RUNNING') = (finished_at IS NULL)` | 진행 중일 때만 종료 시각이 빔 | D-BIL-27 |
| INDEX | `ix_njob_running` | `(tenant_id) WHERE job_status = 'RUNNING'` | 이어서 처리할 작업 찾기 | D-BIL-27 |

묶음 하나는 한 트랜잭션입니다. 먼저 `tenant_snapshot` 행을 `FOR SHARE`로 잡아 현재 적용 번호가 작업과 같고 `created_at`부터 72시간(안)이 지나지 않았는지 봅니다. 아니면 `STOPPED`로 끝냅니다(D-BIL-69). `ix_pass_holder`로 `last_user_id` 다음 회원 1,000명(안)을 읽고 `UPDATE … SET last_user_id = :끝 WHERE tenant_id = ? AND applied_no = ? AND job_status = 'RUNNING' AND last_user_id IS NOT DISTINCT FROM :읽은 값`을 한 뒤 `closure_notice_sent`에 넣고, 새로 들어간 회원만 아웃박스에 넣습니다. 두 pod가 같은 묶음을 집으면 한쪽은 바뀐 행이 0이라 아무것도 넣지 않습니다. 스케줄은 ShedLock으로 한 pod만 실행하고, 이 조건은 잠금이 풀린 뒤 다시 돌 때를 위해 둡니다. 남은 작업은 회차마다 순서를 섞어 시작합니다. 오래 걸리거나 계속 실패하는 작업이 늘 앞에 서면 뒤의 지자체가 차례를 받지 못하기 때문입니다. 작업 행은 `FOR UPDATE`로 잡지 않습니다. 발급 뒤 알림(F-BIL-18)이 `closure_notice_sent`의 FK 때문에 작업 행을 함께 잡으므로 서로 기다리다 멈출 수 있습니다.

이용권을 발급하는 쪽(무료 구매, 결제 반영, 승계)은 커밋할 때까지 `tenant_snapshot` 행을 `FOR SHARE`로 잡습니다. 운영 중지·종료를 반영하는 쪽은 같은 행을 `FOR UPDATE`로 잡으므로, 먼저 발급한 이용권은 작업이 저장되기 전에 커밋돼 보유자로 찾습니다. 잡지 않으면 작업이 그 회원 번호를 지나간 뒤에 커밋돼 안내가 빠집니다. 구매는 행을 잡은 뒤에 시각을 읽어 판정합니다. 기다리는 동안 예정된 적용 시각이 지날 수 있기 때문입니다. 무료인지는 시각을 읽어야 알 수 있어 유료 구매도 잡습니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `notice_status` | PAUSED | 운영 중지 | D-BIL-13 |
| `notice_status` | ENDED | 운영 종료 | D-BIL-13 |
| `job_status` | RUNNING | 진행 중 | F-BIL-22 2·3단계 |
| `job_status` | DONE | 모든 보유자 처리 | F-BIL-22 3단계 |
| `job_status` | STOPPED | 더 큰 적용 번호가 반영됐거나 저장한 때부터 72시간(안)이 지나 남은 발송을 멈춤 | F-BIL-22 E2 |

### 3.21 closure_notice_sent

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `tenant_id` | varchar(3) | N | 없음 | 지자체 번호 | F-BIL-18·22 |
| `applied_no` | bigint | N | 없음 | 현재 적용 번호 | F-BIL-18·22 |
| `user_id` | varchar(40) | N | 없음 | 알림을 요청한 회원 번호 | F-BIL-18·22 |
| `requested_by` | varchar(10) | N | 없음 | 어느 흐름이 요청했는지 | F-BIL-18·22 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_closure_notice_sent` | `tenant_id, applied_no, user_id` | 같은 적용 확정으로 한 회원에게 한 번만. 알림 작업과 발급 뒤 알림(F-BIL-18)이 겹쳐도 한 번 | D-BIL-13·20 |
| FK | `fk_closure_notice_sent_closure_notice_job` | `(tenant_id, applied_no) → closure_notice_job(tenant_id, applied_no)` | 작업 없는 요청 기록이 생기지 않음 | D-BIL-13 |
| CHECK | `ck_nsent_by` | `requested_by IN ('JOB','ISSUE')` | 허용된 값만 저장 | D-BIL-20 |

`INSERT … ON CONFLICT DO NOTHING`으로 넣고, 들어간 행에 대해서만 EV-BIL-03을 아웃박스에 넣습니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `requested_by` | JOB | 알림 작업(F-BIL-22) | D-BIL-27 |
| `requested_by` | ISSUE | 운영 중지·종료 뒤 승인된 구매의 발급(F-BIL-18 1단계) | D-BIL-20 |

### 3.22 policy_copy

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `tenant_id` | varchar(3) | N | 없음 | 지자체 번호 | F-BIL-01·02·14 |
| `policy_version` | varchar(40) | N | 없음 | 지자체 정책 버전. policy의 값 | F-BIL-01·02·14 |
| `change_seq` | bigint | N | 없음 | 이 버전을 마지막으로 받은 변경 순서. 시행 중인 버전의 값을 F-BIL-01이 돌려주고 F-BIL-02가 비교함(D-BIL-19) | F-BIL-01·02·14 |
| `effective_at` | timestamptz | N | 없음 | 시행 시각. 지난 것 가운데 가장 늦은 버전이 현재 버전(같으면 변경 순서가 큰 것) | F-BIL-01·02·14 |
| `refund_window_days` | integer | Y | 없음 | 미사용 환불 신청 기한(일). 지자체의 첫 기본 정책은 환불 기준이 비어 옴(Policy F-POL-11). 비어 있는 버전에는 판매 상품이 없음 | F-BIL-01·02·04·14 |
| `partial_refund` | varchar(20) | Y | 없음 | 사용 후 부분환불 방식. 환불 신청 기한과 함께 비어 옴 | F-BIL-01·02·04·14 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_policy_copy` | `tenant_id, policy_version` | 같은 버전은 한 행 | D-BIL-08 |
| CHECK | `ck_policy_tenant` | `tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |
| CHECK | `ck_policy_refund` | `num_nonnulls(refund_window_days, partial_refund) IN (0, 2) AND (refund_window_days IS NULL OR (refund_window_days >= 0 AND partial_refund IN ('NONE','PRORATED'))) AND change_seq >= 0` | 환불 기준의 범위 | D-BIL-02 |
| INDEX | `ix_policy_current` | `(tenant_id, effective_at DESC, change_seq DESC)` | 현재 버전 찾기 | F-BIL-14 1단계 |

예약 취소(EV-POL-03)와 사본 복구는 이 행을 지웁니다. 상품 행은 FK의 `ON DELETE CASCADE`로 함께 지워집니다. 확정한 주문과 이용권은 조건을 자기 행에 복사해 두므로 영향이 없습니다(D-BIL-44).

### 3.23 pass_product

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `tenant_id` | varchar(3) | N | 없음 | 지자체 번호 | F-BIL-01·02·14 |
| `policy_version` | varchar(40) | N | 없음 | 지자체 정책 버전 | F-BIL-01·02·14 |
| `product_id` | varchar(40) | N | 없음 | 상품 번호. policy `pass_product.product_code`의 값 | F-BIL-01·02·14 |
| `product_name` | varchar(100) | N | 없음 | 상품 이름 | F-BIL-01·02 |
| `price` | integer | N | 없음 | 가격(원) | F-BIL-01·02·14 |
| `ride_minutes` | integer | N | 없음 | 1회 이용 시간(분) | F-BIL-01·02·14 |
| `valid_days` | integer | N | 없음 | 유효기간(일) | F-BIL-01·02·14 |
| `is_on_sale` | boolean | N | 없음 | 판매 여부 | F-BIL-01·02·14 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_pass_product` | `tenant_id, policy_version, product_id` | 버전 안에서 상품은 한 행 | D-BIL-08 |
| FK | `fk_pass_product_policy_copy` | `(tenant_id, policy_version) → policy_copy(tenant_id, policy_version) ON DELETE CASCADE` | 버전을 지우면 상품도 함께 지움 | D-BIL-26·44 |
| CHECK | `ck_product_terms` | `price >= 0 AND ride_minutes > 0 AND valid_days > 0` | 상품 조건의 범위 | R-BIL-04 |

### 3.24 policy_sync

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `tenant_id` | varchar(3) | N | 없음 | 지자체 번호 | F-BIL-01·02·14 |
| `last_change_seq` | bigint | N | 없음 | 마지막으로 반영한 변경 순서. 등록과 예약 취소 모두 이 값보다 클 때만 반영 | F-BIL-14 |
| `synced_at` | timestamptz | N | 없음 | 전체 대조를 마지막으로 마친 시각. 다음 대조를 시작할 때를 정함. 이벤트 반영과 한 지자체의 복구로는 바꾸지 않음 | F-BIL-14 |
| `retry_at` | timestamptz | Y | 없음 | policy가 응답하지 않아 복구를 다시 시도할 시각 | F-BIL-14 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_policy_sync` | `tenant_id` | 지자체당 한 행 | D-BIL-26 |
| CHECK | `ck_psync_tenant` | `tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |
| CHECK | `ck_psync_seq` | `last_change_seq >= 0` | 변경 순서의 범위 | D-BIL-26 |

`UPDATE … WHERE tenant_id = ? AND last_change_seq < :받은 값`이 성공했을 때만 같은 트랜잭션에서 `policy_copy`와 `pass_product`를 바꿉니다. 취소보다 늦게 온 등록은 변경 순서가 작아 반영되지 않습니다(F-BIL-14 2단계). 통째 교체는 지자체의 이 행을 `SELECT … FOR UPDATE`로 잡고 `last_change_seq <= :받은 값`일 때 합니다. 그사이 더 큰 변경 순서를 반영했으면 바꾸지 않고, 같으면 현재 버전이 빠진 사본을 채워야 하므로 바꿉니다(4단계). 이벤트 반영도 같은 행을 먼저 잡고 받은 값이 바로 다음 순서인지 확인합니다. 행이 없으면 변경 순서 0과 `synced_at` 1970-01-01(아직 대조한 적 없음)로 만든 뒤 잡습니다.

`synced_at`이나 `retry_at`으로 대조할 때를 정합니다. 행이 하나도 없거나 `COALESCE(retry_at, synced_at + 1일)`이 지난 행이 있으면 전체를 대조합니다. policy가 답하지 않으면 `retry_at`에 1시간(안) 뒤를 적고, 전체 대조를 마치면 `synced_at`을 지금으로 바꾸고 `retry_at`을 비웁니다(F-BIL-14 E2). 한 지자체를 복구하면 그 행의 `retry_at`만 비웁니다. 다만 복구를 시작한 뒤에 다른 복구가 실패해 적은 `retry_at`은 비우거나 미루지 않습니다. 그 시각을 믿고 끝낸 이벤트가 있을 수 있기 때문입니다. `retry_at`이 아직 되지 않은 행은 그 지자체의 이벤트를 받거나 다른 지자체 때문에 대조가 시작돼도 복구하지 않고 두 값도 그대로 둡니다. 행이 하나도 없으면 `retry_at`을 적을 곳이 없으므로 다음 확인 때 바로 다시 묻습니다.

`synced_at`을 이벤트로도 바꾸면 변경이 잦은 지자체가 대조를 계속 미뤄, 첫 이벤트를 놓쳐 행이 없는 지자체를 찾지 못합니다.

### 3.25 arrears_payment_key

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `user_id` | varchar(40) | N | 없음 | 회원 번호 | F-BIL-06 |
| `request_key` | varchar(80) | N | 없음 | 진행 중인 시도를 안내받은 요청의 고유값 | F-BIL-06 |
| `request_id` | varchar(40) | N | 없음 | 안내한 미납 결제 요청 번호 | F-BIL-06 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_arrears_payment_key` | `user_id, request_key` | 고유값 하나는 시도 하나에만 연결(F-BIL-06 A1) | NF-BIL-01 |
| FK | `fk_arrears_payment_key_arrears_payment` | `request_id → arrears_payment(request_id)` | 요청 없이 고유값만 남지 않음 | F-BIL-06 |
| INDEX | `ix_apkey_request` | `(request_id)` | 요청에 연결된 고유값 찾기. 보존 기간이 끝난 요청과 함께 지울 때 | 6장 |

시도를 만든 요청의 고유값은 `arrears_payment.request_key`에 있고 여기에는 넣지 않습니다. 두 테이블에 같은 고유값이 함께 들어가지 않게 `member` 행을 잡은 뒤 둘 다 확인하고 넣습니다. 입력은 따로 저장하지 않고 연결된 시도의 지자체와 대상 미납으로 비교합니다. 대상 전체가 일치한 요청만 연결하기 때문입니다.

## 4. 다른 서비스의 사본

| 사본 테이블 | 원본 서비스·ID | 수신 이벤트·초기 조회 | 버전 컬럼과 비교 범위 | 누락 대조 기능 |
|---|---|---|---|---|
| `tenant_snapshot` | tenant · 지자체 번호 | EV-TNT-02 지자체 상태 변경, EV-TNT-03 지자체 정보 변경. 사본에 없는 지자체의 구매 가능 여부 확인·구매 요청·선택 지자체 안내를 받으면 그 지자체만 Tenant F-TNT-14로 한 번 조회 | 상태는 `latest_change_no`(예정 포함)와 `applied_no`(적용 확정), 이름은 `info_change_no`. 지자체마다 더 큰 값만 반영 | F-BIL-22 4단계. 하루 한 번 Tenant F-TNT-14·15 |
| `policy_copy`, `pass_product`, `policy_sync` | policy · 지자체 정책 버전, 상품 번호 | EV-POL-01 지자체 운영 정책 새 버전, EV-POL-03 예약 취소 | `policy_sync.last_change_seq`. 지자체마다 더 큰 변경 순서만 반영 | F-BIL-14 3·4단계. 하루 한 번 Policy F-POL-14로 마지막 변경 순서를 비교하고 다른 지자체만 통째로 교체 |
| `billing_operator` | account · 계정 번호 | EV-ACC-08 청구 운영 담당자 계정 상태 변경 | `state_version`. 계정마다 더 큰 값만 반영. 대조에서 값이 같으면 원본 상태로 맞춤(3.18) | F-BIL-21. 하루 한 번 account의 담당 계정 목록과 대조 |

아래 값은 사본 테이블 없이 받은 값을 그대로 저장합니다. 원본이 바뀌어도 맞추지 않습니다.

| 저장 위치 | 원본 서비스·ID | 받는 경로 |
|---|---|---|
| `payment_id`, `payment_item_id`, `payment_refund_id`, 카드 취소액, 마일리지 복구액 | payment · 결제 번호, 항목 번호, 환불 번호 | Payment F-PAY-05·06의 응답, EV-PAY-01·02·03 |
| `rental_id`, `rent_request_id`, `ride_started_at`, `end_reason`, `correction_cause` | rental · 대여 번호, 대여 요청 번호 | F-BIL-11 호출, EV-RNT-01·02·08 |
| `withdrawal_request_id`, `accepted_at` | account · 탈퇴 요청 번호 | F-BIL-13 호출, EV-ACC-03·04 |
| `succession_request`의 받은 조건 | integration · 반영 요청 번호, 원천 시스템 식별값, 원 이용권 번호 | F-BIL-23 호출 |
| `purchase_order`와 `pass`의 상품 조건·환불 기준 | policy · 구매 당시 정책 버전의 값 | 주문할 때 `policy_copy`·`pass_product`에서 복사(R-BIL-04) |

정책 버전 번호는 policy `document_version.version_id`(40자), 상품 번호는 policy `pass_product.product_code`(40자), 상품 이름은 100자입니다. 부분환불 코드는 policy의 `NONE`·`PRORATED`를 그대로 씁니다. 청구 담당자 상태는 account의 `ACTIVE`·`STOPPED`입니다.

`rental_charge`·`charge_revision`의 `end_reason`과 `correction_cause`의 코드 목록은 [Rent ERD](../rental/Rent_ERD.md)의 `rental_fee`가 원본입니다. 종료 사유는 `RETURNED`, `ADMIN_RETURN`, `THEFT_CONVERTED`, `THEFT_REPORTED`, `ADMIN_CLOSED` 다섯 값이고 billing은 앞 차수가 `THEFT_CONVERTED`, `THEFT_REPORTED`, `ADMIN_RETURN`일 때만 정정을 받습니다(F-BIL-12). 정정 원인 코드는 제안값이라 CHECK로 묶지 않고 30자로 받습니다.

billing이 다른 서비스에 주는 번호는 받는 쪽 ERD가 같은 길이로 저장합니다. payment의 `source_id`에는 구매 주문 번호 또는 미납 결제 요청 번호, `source_item_id`에는 구매 주문 번호 또는 미납 번호, `refund_reason_id`에는 환불 시도 번호 또는 차액 환불의 환불 사유 번호가 들어갑니다(D-BIL-49, [Payment ERD](../payment/Payment_ERD.md) 4장).

## 5. 공통 테이블

[공통 테이블 정의](../공통_API·DB규격.md#10-공통-테이블)를 참조합니다.

| 테이블 | 사용 여부 | 적용 업무 또는 대체 제약 |
|---|---|---|
| `outbox_event` | 사용 | EV-BIL-01·03과 EV-COM-01. 업무 변경과 같은 트랜잭션에서 넣음. EV-BIL-01과 EV-BIL-03을 따로 발행하려고 `ix_outbox_pending_type (event_type, next_attempt_at) WHERE status = 'PENDING'`을 billing 스키마에 하나 더 둠(D-BIL-27, NF-BIL-05). 대량 알림이 쌓여도 같은 토픽·같은 키의 앞 줄을 빨리 찾으려고 `ix_outbox_pending_key (topic, message_key, event_id) WHERE status = 'PENDING'`도 둠(D-BIL-27, 백엔드 디렉터리 설계 4.12). 공통 정의의 컬럼은 그대로 |
| `processed_event` | 사용하지 않음 | 받는 이벤트 모두 업무 번호와 차수·버전·상태로 중복과 순서를 가림. EV-RNT-02는 `pk_charge_revision`, EV-RNT-01·08은 `pk_pass_usage`와 이전 상태 조건, EV-PAY-01은 주문·미납 결제 요청의 `status` 조건, EV-PAY-02·03은 환불 시도의 `status` 조건, EV-ACC-03·04는 `pk_withdrawal_lock`과 `status` 조건(충돌한 EV-ACC-04의 재경보는 `ops_case.detail`의 `lastReplayedAt` 비교, 3.16), EV-TNT-02·03과 EV-POL-01·03과 담당 계정 상태는 번호 비교 |
| `idempotency_key` | 사용하지 않음 | 시민의 요청 고유값은 업무 테이블에 저장(`uq_order_request`, `uq_apay_request`와 `pk_arrears_payment_key`, `uq_prefund_request`). 24시간 뒤에도 같은 키가 새 거래를 만들지 않음. 내부 호출은 업무 번호로 막음: 사용 표시는 `pk_pass_usage`, 탈퇴 잠금은 `pk_withdrawal_lock`, 승계는 `pk_succession_request`와 `uq_succ_origin`. 배정과 재시작은 `assign_seq` 조건과 `uq_drefund_open` |

## 6. 보존과 삭제

| 테이블 | 보존 시작점·기간 | 만료·탈퇴·철거 처리 | 근거 |
|---|---|---|---|
| `purchase_order`, `pass`, `pass_usage`, `pass_refund` | 이용권의 효력이 끝난 시각(만료·환불·소멸)부터 5년(안). 취소된 주문은 취소 시각부터 | 탈퇴 확정 때 지우지 않고 이용권만 소멸로 바꿈. 회원 번호는 그대로 둠(개인 식별 정보는 account에만 있음). 중앙 스키마라 지자체 철거와 무관하고, 운영 종료 뒤에도 환불과 이력 조회를 계속 제공 | 0.1, F-BIL-20 2단계, 부록 B.5 |
| `rental_charge`, `charge_revision`, `arrears`, `arrears_payment`, `arrears_payment_item`, `arrears_payment_key`, `charge_correction`, `diff_refund` | 미납이 납부·취소된 시각부터 5년(안). 미납 상태인 채권은 기간과 관계없이 둠 | 위와 같음. 미납이 남은 회원은 탈퇴 잠금에서 거절되므로 탈퇴로 채권이 없어지지 않음. 탈퇴 잠금 뒤에 처음 등록한 미납도 탈퇴 확정 뒤에 그대로 둠(D-BIL-60) | F-BIL-13 E1, 부록 B.5 |
| `succession_request`, `succession_alias` | 받은 시각부터 5년(안) | integration과 tenant가 철거 전 저장 결과 조회로 대조하므로(D-BIL-56) 그 지역의 철거 확인이 끝나기 전에는 지우지 않음. 발급한 이용권이 남아 있으면 그 이용권의 보존이 끝날 때까지 둠 | D-BIL-43·48 |
| `member`, `withdrawal_lock` | 그 회원의 다른 청구 기록이 모두 지워질 때까지 | 탈퇴 확정 뒤에도 승계 거절과 늦게 온 요금 없이 종료의 이용권 소멸 판정에 `withdrawal_lock`의 확정 기록을 씀 | D-BIL-35·64 |
| `ops_case`, `ops_case_history` | 닫은 시각부터 5년(안). 종류마다 닫는 때는 3.16 | 대상 기록과 함께 삭제. 풀리지 않은 탈퇴 확정 충돌 건은 열린 채로 둠 | D-BIL-36·70 |
| `billing_operator`, `tenant_snapshot`, `policy_sync` | 계속 둠 | 원본에서 없어진 계정은 하루 한 번 대조에서 중지로 맞춤. 목록을 마지막 쪽까지 받았고, 대조를 시작하기 전에 사본에 있었고, 그사이 버전이 바뀌지 않은 계정만 바꿈(3.18). 지자체 사본은 지우지 않음(운영 종료 뒤에도 이름을 표시) | D-BIL-46, F-BIL-22 |
| `policy_copy`, `pass_product` | 시행이 끝난 버전은 다음 버전의 시행 시각부터 30일(안). 사본을 통째로 바꾸면(F-BIL-14 4단계) 그 전에도 지움 | 주문과 이용권이 조건을 복사해 두므로 지워도 거래에 영향 없음 | R-BIL-04, D-BIL-44 |
| `closure_notice_job`, `closure_notice_sent` | 작업이 끝난 시각부터 90일(안) | 그 적용 번호로 다시 알림을 만들 일이 없어진 뒤 삭제 | D-BIL-13 |
| `outbox_event` | 공통 규격 10장 | 공통 규격 10장 | 규격 10장 |

## 7. 미정

| 질문 | 영향받는 테이블·계약 | 협의 대상 | 확정 시점 |
|---|---|---|---|
| 원 이용권 번호의 최대 길이. 기존 시스템의 값이라 80자로 잡음 | `succession_request.source_pass_id` | 환우(integration) | integration과 계약 대조 때 |
| 보존 기간 5년과 지우는 주기·실행 주체. payment와 같은 값으로 잡음 | 6장 전체 | 규성, 인프라팀 | 구현 전 |
| 예상 건수의 실제 숫자 | 2장, 색인 | 기획·운영 | 이용 규모 가정이 정해질 때 |
