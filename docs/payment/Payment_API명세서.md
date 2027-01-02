# 결제(payment) 서비스 API 명세서

> **결제 승인·취소, 환불 접수, 결제·환불 내역, 대조 자료, 기존 서비스 결제 저장**
>
> 외부 API 6개 · 내부 API 10개 · 보내는 이벤트 4개 · 받는 이벤트 0개

- 담당 · 최규성 · 작성일 2026-12-19 · 초안
- 기준 · [Payment 기능명세서](./Payment_기능명세서.md) 0.6·부록 B.4 · [Payment ERD](./Payment_ERD.md) · [SQL](./Payment_ERD.sql) · 기준 커밋 `e24e18a`
- 적용 · [공통 API·DB 규격](../공통_API·DB규격.md) 1~6장과 8장, [공통 설계](../공통_설계문서.md) 6~8·10장
- 경로 · Gateway가 외부 요청에서 `/api`를 뗀 뒤의 서비스 경로입니다. payment는 중앙 서비스라 내부 호출 주소는 `http://payment.central`입니다
- 이 문서에서 정한 구현 기준 · 경로와 필드 이름, 오류 코드, 승인 요청의 마일리지 거절·무응답을 200 응답의 `pendingReason`으로 답하는 것(mileage의 거절 코드별 처리는 3.9), 본인 결제가 아닐 때 404로 답하는 것, 목록의 커서 방식과 크기, 월 항목 목록을 `recordType`으로 나눠 받는 것, API-PAY-07·08에서 `Idempotency-Key` 헤더 대신 업무 번호로 중복을 막는 것(ERD 5장), 토픽 이름, EV-COM-01의 경보 종류·원인 번호 형식·유효 시각 24시간(안). 계약에 영향이 큰 것은 7장에 적었습니다

"(안)"은 작성자 제안값입니다. 업무 규칙은 기능명세서의 번호로 가리키고 여기에 다시 쓰지 않습니다.

[API 목록](#1-api-목록) · [외부 API](#2-외부-api) · [내부 API](#3-내부-api) · [보내는 이벤트](#4-보내는-이벤트) · [받는 이벤트](#5-받는-이벤트) · [오류 코드 전체](#6-오류-코드-전체) · [미정](#7-미정) · [부록](#부록-기능명세서-대조)

## 1. API 목록

| 번호 | 메서드 | 경로 | 호출자 | 기능 | 멱등 키 |
|---|---|---|---|---|---|
| API-PAY-01 | POST | `/me/payment/payments/{paymentId}/approvals` | 시민 본인 | F-PAY-01 결제 승인 요청 | 결제 번호. 결제 상태와 요청 차수 조건으로 한 번만 승인 |
| API-PAY-02 | POST | `/me/payment/payments/{paymentId}/cancellations` | 시민 본인 | F-PAY-02 결제 화면 취소 | 결제 번호. 결제 상태 조건 |
| API-PAY-03 | GET | `/me/payment/payments` | 시민 본인 | F-PAY-03 내 결제·환불 내역 조회 | 없음 |
| API-PAY-04 | GET | `/admin/payment/payments` | 지자체 MASTER·GENERAL | F-PAY-04 지자체 결제 내역 조회<br>결제 목록 | 없음 |
| API-PAY-05 | GET | `/admin/payment/refunds` | 지자체 MASTER·GENERAL | F-PAY-04 지자체 결제 내역 조회<br>환불 목록 | 없음 |
| API-PAY-06 | GET | `/me/payment/payments/{paymentId}` | 시민 본인 | F-PAY-08 결제 상태 조회<br>시민 한 건 | 없음 |
| API-PAY-07 | POST | `/internal/payment/payments` | billing | F-PAY-05 결제 생성 | 원 업무 종류 + 원 업무 번호 |
| API-PAY-08 | POST | `/internal/payment/refunds` | billing | F-PAY-06 결제 환불 | 환불 사유 번호 |
| API-PAY-09 | POST | `/internal/payment/payment-status-queries` | mileage | F-PAY-08 결제 상태 조회<br>여러 건 | 없음 · 조회 전용 |
| API-PAY-10 | GET | `/internal/payment/monthly-tenants` | settlement | F-PAY-09 월 대사·환불 대조 자료 제공<br>거래가 있는 지자체 목록 | 없음 |
| API-PAY-11 | GET | `/internal/payment/monthly-summaries` | settlement | F-PAY-09 월 대사·환불 대조 자료 제공<br>월 합계 | 없음 |
| API-PAY-12 | GET | `/internal/payment/monthly-records` | settlement | F-PAY-09 월 대사·환불 대조 자료 제공<br>월 항목 목록 | 없음 |
| API-PAY-13 | GET | `/internal/payment/daily-refund-summaries` | mileage | F-PAY-09 월 대사·환불 대조 자료 제공<br>하루 환불 합계 | 없음 |
| API-PAY-14 | GET | `/internal/payment/daily-refunds` | mileage | F-PAY-09 월 대사·환불 대조 자료 제공<br>하루 환불 목록 | 없음 |
| API-PAY-15 | POST | `/internal/payment/migrated-payments` | integration | F-PAY-10 기존 서비스 결제 저장 | 반영 요청 번호. 기존 기관 식별값 + 기존 시스템 식별값 + 기존 결제 번호로도 막음 |
| API-PAY-16 | POST | `/internal/payment/migrated-payments/result-queries` | integration, tenant | F-PAY-10 기존 서비스 결제 저장<br>저장 결과 조회 | 없음 · 조회 전용 |

### 1.1 HTTP 요청이 없는 처리와 스케줄

모두 ShedLock으로 한 pod만 실행합니다([공통 규격 10장](../공통_API·DB규격.md#10-공통-테이블) `shedlock`). 잠금이 풀린 뒤 두 pod가 같은 건을 집어도 ERD 3장의 조건을 건 갱신에서 바뀐 행이 1인 쪽만 상태를 바꾸고 이벤트를 아웃박스에 넣습니다. 결제 시뮬레이터 호출은 결제 번호·환불 번호·취소 번호가 멱등 키라 두 번 나가도 결과가 같습니다(부록 B.1).

| 기능 | 처리 | 주기·시작 조건 | 복수 pod에서 한 번만 되게 하는 방법 |
|---|---|---|---|
| F-PAY-06 결제 환불 | 4~5단계 카드 취소 요청과 결과 반영 | API-PAY-08에 응답한 뒤 별도 작업으로 바로 실행 | `refund.status = 'PROCESSING'` 조건 갱신. 취소 요청의 멱등 키는 환불 번호 |
| F-PAY-07 미결 결제·환불 확인 | 1단계 만료 | 1분마다. `status = 'PENDING'`이고 `expires_at`이 10초(안) 넘게 지난 결제(D-PAY-25). 만료하지 못한 결제는 그 회차에서 빼고 이어 감 | `status = 'PENDING' AND request_seq = 읽은 값` 조건 갱신이 1행일 때만 EV-PAY-01 기록 |
| F-PAY-07 미결 결제·환불 확인 | 2단계 승인 확인 | 1분마다. `next_check_at`이 된 승인 중 결제. 10회까지 1분, 그 뒤 10분, 그다음부터 1시간(안). 운영 경보를 보내기 전에는 20분이 되는 때를 넘기지 않음(D-PAY-13) | `status = 'APPROVING'` 조건 갱신이 1행일 때만 EV-PAY-01 기록 |
| F-PAY-07 미결 결제·환불 확인 | 3·4단계 취소 요청과 취소 확인 | 1분마다. `next_check_at`이 된 처리 중 환불. 접수 뒤 1분이 지나도록 취소를 요청하지 않았으면 요청, 요청했으면 거래 조회 | `status = 'PROCESSING'` 조건 갱신이 1행일 때만 EV-PAY-02·03 기록과 환불 누계 차감 |
| F-PAY-07 미결 결제·환불 확인 | E2 늦은 승인 재조회와 이상 취소 | `late_check_at`(거래 없음으로 끝낸 뒤 10분(안))이 된 결제를 한 번 조회. 응답이 없으면 `check_count`를 이어 세어 2단계와 같은 간격으로 다시 조회(D-PAY-25). 승인이 확인되면 이상 취소를 만들고 3·4단계와 같은 간격으로 취소 요청·확인 | `abnormal_cancel`의 PK(결제 번호)로 한 건만 생성. `result = 'PENDING'` 조건 갱신이 1행일 때만 EV-COM-01 기록. 발견해 기록한 때에는 보내지 않고 결과를 확정한 이 갱신에서 한 번 보냄(D-PAY-22) |
| F-PAY-07 미결 결제·환불 확인 | E1 미결 운영 경보 요청 | 확인 횟수가 10회를 넘거나 20분(기능명세서 0.5)이 지난 승인 중 결제·처리 중 환불·결과를 모르는 이상 취소와, 재조회에 응답이 없는 거래 없음 결제(D-PAY-25) | `ops_alerted_at IS NULL` 조건 갱신이 1행일 때만 EV-COM-01 기록(D-PAY-13·20) |
| 이벤트 발행 | 아웃박스의 EV-PAY-01·02·03, EV-COM-01 발송 | 공통 규격 4.3·10장 | `FOR UPDATE SKIP LOCKED`로 같은 줄을 집지 않음 |

만료 처리와 거래 조회는 따로 돕니다. 한 번에 처리할 건은 지자체별로 번갈아 고르고, 한 건의 실패는 다른 건을 막지 않습니다(D-PAY-13). 스케줄은 만료, 결제의 거래 조회(2단계와 늦은 승인 재조회), 취소 요청·확인(3·4단계와 이상 취소) 셋입니다. 거래 조회와 취소 확인은 한 회차에 최대 100건(안)을 고르고, 시작한 뒤 30초(안)가 지나면 새 건을 시작하지 않습니다(D-PAY-25).

### 1.2 요청과 응답의 공통 기준

- 외부 API는 Gateway가 로그인과 역할을 확인하고 붙인 `X-User-ID`, `X-User-Role`, `X-User-Tenant-ID`, `X-Request-ID`를 씁니다. `X-User-Role`의 값은 account의 역할 코드이고([Account API 명세서](../account/Account_API명세서.md) 1장) payment가 받는 것은 시민 `CITIZEN`, 지자체 MASTER `TENANT_MASTER`, 지자체 GENERAL `TENANT_GENERAL`입니다. payment는 중앙 서비스라 `X-Tenant-ID`로 대상을 정하지 않습니다. 시민 API는 `X-User-ID`가 결제의 회원 번호와 같은지, 관리자 API는 `X-User-Tenant-ID`가 거래의 지자체 번호와 같은지를 payment가 확인합니다(R-PAY-05, NF-PAY-05). DB의 행 수준 보안(RLS)은 쓰지 않고 payment가 이 값을 조회 조건에 넣어 거릅니다(D-PAY-24).
- 세션 종류. API-PAY-01·02·06은 일반 세션과 시민 탈퇴 처리 중 제한 세션에서 통과합니다([Gateway](../gateway/Gateway_기능명세서.md) R-GWY-03). 나머지 외부 API는 일반 세션만 통과합니다.
- payment는 지자체 상태를 확인하지 않습니다. 운영 중지·운영 종료된 지자체의 결제와 환불도 그대로 처리합니다(R-PAY-06).
- 결제 번호, 항목 번호, 환불 번호는 payment가 발급하는 소문자 UUIDv7 36자입니다. 원 업무 번호와 원 업무 항목 번호는 billing이 발급한 UUIDv7 36자이고, 환불 사유 번호는 이용권 환불이면 UUIDv7 36자, 차액 환불이면 `{대여 번호}:{확정 차수}:{시도 순번}`으로 80자 이하입니다(Billing D-BIL-49).
- 금액과 마일리지는 원·P 단위 JSON 정수입니다. 합계(API-PAY-11·13)는 10진 문자열입니다(공통 규격 1장). 요청 차수와 건수는 JSON 정수입니다. 시각은 ISO 8601 한국 시간, 날짜는 `YYYY-MM-DD`, 월은 `YYYY-MM`이고 날짜와 월의 경계는 한국 시간입니다.
- 상태와 코드 값은 ERD의 저장 코드입니다.

| 필드 | 값 | 뜻 |
|---|---|---|
| status(결제) | PENDING / APPROVING / SUCCEEDED / FAILED / CANCELED / EXPIRED | 결제 대기 / 승인 중 / 성공 / 실패 / 사용자 취소 / 만료 |
| status(환불) | PROCESSING / COMPLETED / FAILED | 처리 중 / 완료 / 실패 |
| sourceType | PASS_PURCHASE / ARREARS_PAYMENT / MIGRATED | 이용권 구매 / 미납 결제 / 기존 서비스 결제. `MIGRATED`는 API-PAY-03의 응답에만 있음 |
| itemType | PASS / ARREARS | 이용권 / 미납 납부 |
| failReason(환불) | CANCEL_DECLINED | 결제 시뮬레이터가 취소를 거절 |
| declineReason(환불) | NOT_APPROVED / OVER_AMOUNT / ANOMALY | 취소 거절 사유. 승인되지 않았거나 기록이 없는 결제 / 취소 누계가 승인액을 넘음 / 취소 거절 재현. 결제 시뮬레이터가 준 값 그대로(D-PAY-21) |
| mockCard | APPROVE / DECLINE / NO_RESPONSE_APPROVE / NO_RESPONSE_DECLINE / UNREACHABLE / LATE_APPROVE | 모의 카드 여섯 종류(Simulator R-SIM-04, D-SIM-21) |
| closedAtPrecision, completedAtPrecision(환불), refundCompletedAtPrecision | SECOND / DATE | 기존 서비스 결제의 원본 시각이 초까지 있음 / 날짜까지만 있음. `DATE`면 시각은 그날 한국 시간 0시 |
| methodType | 20자 이하의 영문 대문자·숫자·밑줄(예: `CARD`) | 기존 결제 수단의 공통 분류. 값 목록은 미정(7장) |
| outcome | SAVED / LINKED / REJECTED / NONE | 저장함 / 같은 원본이라 처음 건으로 답함 / 최종 거절 / 저장한 것이 없음. API-PAY-15는 앞의 셋, API-PAY-16은 `SAVED`와 `NONE`만 |

- 목록의 `page.size`는 이번 응답에 적용한 상한입니다. 커서는 payment가 발급한 불투명 문자열이고 같은 API와 같은 조회 조건에서만 다시 씁니다. 첫 요청에는 커서를 생략하고, 마지막이면 `page.nextCursor`가 null입니다.
- 실패 응답은 공통 규격 6장의 형식입니다. 로그인하지 않음(401), 역할이나 소속이 맞지 않음(403)은 Gateway가 먼저 거절합니다(공통 설계 6.3). payment가 일시 장애로 처리하지 못하면 503 `PAY_SERVICE_UNAVAILABLE`로 답하고, 아래 표에는 다시 적지 않습니다.
- `isMock`은 모의 거래 표시입니다. 결제는 카드 결제액이 0원보다 큰 결제, 환불은 카드 취소액이 0원보다 큰 환불이 true입니다. 승인을 요청하기 전이거나 요청하지 않고 취소·만료로 끝난 결제도 카드 결제액만 보고 정합니다. 마일리지로만 낸 결제와 환불은 false입니다(부록 A 모의 거래).

## 2. 외부 API

<a id="api-pay-01" name="api-pay-01"></a>

### 2.1 API-PAY-01 결제 승인 요청

- POST `/me/payment/payments/{paymentId}/approvals` · F-PAY-01 결제 승인 요청 · D-PAY-01·02·04·05·09·11·12·18
- 시민 본인만 부릅니다. 요청을 받으면 요청 차수를 1 올리고, 사용액이 0P보다 크면 mileage에 결제 보류를 요청한 뒤 카드 결제액을 결제 시뮬레이터로 승인합니다. 결제 시뮬레이터 응답 대기는 10초가 상한이고 응답 목표는 p95 5초입니다(D-PAY-11).
- 입력 확인(E1)을 통과한 요청은 200으로 답하고 결과를 `status`로 구분합니다. mileage 잔액 부족(E2)과 mileage 응답 없음(E3)은 HTTP 오류가 아니라 `status = PENDING`과 `pendingReason`으로, 승인 거절(E4)은 `status = FAILED`로, 결제 시뮬레이터 응답 없음(E5)은 `status = APPROVING`으로 답합니다. APPROVING을 받은 앱은 API-PAY-06으로 결과를 확인합니다(P1).
- 이미 승인 중이거나 끝난 결제는 새로 처리하지 않고 현재 상태를 200으로 돌려줍니다(A2). 같은 결제의 승인 요청이 겹치면 나중 차수 하나만 승인으로 가고 나머지는 현재 상태를 받습니다.
- 유효 시각은 요청을 받을 때 한 번 확인합니다. 보류나 승인의 응답을 기다리는 사이에 지나도 이어서 처리합니다. 유효 시각이 된 때부터 거절합니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | paymentId | string | Y | 결제 번호 | UUIDv7. 본인 결제 |
| body | mileageAmount | integer | Y | 마일리지 사용액(P) | 0 이상, 결제 금액 이하 |
| body | mockCard | string | 조건부 | 모의 카드 | 카드 결제액(결제 금액 − mileageAmount)이 0원보다 크면 필수. 1.2의 여섯 값 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.paymentId | string | N | 결제 번호 |
| 200 | data.status | string | N | SUCCEEDED 성공(기본 흐름, A1), FAILED 승인 거절(E4), PENDING 결제 대기(E2·E3), APPROVING 확인 중(E5). A2는 그때의 상태(CANCELED·EXPIRED 포함) |
| 200 | data.pendingReason | string | Y | status가 PENDING일 때만. MILEAGE_INSUFFICIENT 잔액 부족이라 사용액을 다시 고름(E2), MILEAGE_UNAVAILABLE mileage가 응답하지 않아 잠시 후 다시 요청(E3) |
| 200 | data.amount | integer | N | 결제 금액(원) |
| 200 | data.cardAmount | integer | N | 카드 결제액(원). PENDING이면 이번에 요청한 값 |
| 200 | data.mileageAmount | integer | N | 마일리지 사용액(P). PENDING이면 이번에 요청한 값이고 보류되지 않은 것 |
| 200 | data.expiresAt | string | N | 유효 시각. PENDING이면 이 시각까지 다시 요청할 수 있음 |
| 200 | data.closedAt | string | Y | 종료 시각. 결제 종료일 때만 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | PAY_INVALID_INPUT | 형식이 틀림, mockCard가 여섯 값이 아님 | 공통 설계 6.3 |
| 400 | PAY_MILEAGE_EXCEEDS_AMOUNT | 마일리지 사용액이 결제 금액보다 큼 | F-PAY-01 E1 |
| 400 | PAY_MOCK_CARD_REQUIRED | 카드 결제액이 0원보다 큰데 mockCard가 없음 | F-PAY-01 입력 |
| 404 | PAY_PAYMENT_NOT_FOUND | 결제가 없거나 본인 결제가 아님 | F-PAY-01 E1 |
| 409 | PAY_PAYMENT_EXPIRED | 결제 대기인데 유효 시각이 지남. 결제는 F-PAY-07 미결 결제·환불 확인이 만료로 끝냄 | F-PAY-01 E1 |

```http
POST /me/payment/payments/0193d4e7-1da0-7fa4-a501-f4c7b1632001/approvals HTTP/1.1
Authorization: Bearer <access-token>
Content-Type: application/json

{"mileageAmount":1000,"mockCard":"APPROVE"}
```

```json
{
  "data": {
    "paymentId": "0193d4e7-1da0-7fa4-a501-f4c7b1632001",
    "status": "SUCCEEDED",
    "pendingReason": null,
    "amount": 4000,
    "cardAmount": 3000,
    "mileageAmount": 1000,
    "expiresAt": "2026-12-19T10:03:00+09:00",
    "closedAt": "2026-12-19T10:01:12+09:00"
  }
}
```

<a id="api-pay-02" name="api-pay-02"></a>

### 2.2 API-PAY-02 결제 화면 취소

- POST `/me/payment/payments/{paymentId}/cancellations` · F-PAY-02 결제 화면 취소 · D-PAY-09
- 시민 본인만 부릅니다. 결제 대기인 결제를 사용자 취소로 끝내고 EV-PAY-01을 보냅니다. 본문은 없습니다.
- 이미 끝난 결제는 오류가 아니라 현재 상태를 200으로 돌려줍니다(E3). 같은 요청이 두 번 와도 결과가 같습니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | paymentId | string | Y | 결제 번호 | UUIDv7. 본인 결제 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.paymentId | string | N | 결제 번호 |
| 200 | data.status | string | N | CANCELED 사용자 취소. 이미 끝난 결제면 그 상태(E3) |
| 200 | data.closedAt | string | N | 종료 시각 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 404 | PAY_PAYMENT_NOT_FOUND | 결제가 없거나 본인 결제가 아님 | F-PAY-02 E1 |
| 409 | PAY_APPROVAL_IN_PROGRESS | 승인 중. 취소하지 않고 API-PAY-06으로 결과를 기다림 | F-PAY-02 E2 |

```http
POST /me/payment/payments/0193d4e7-1da0-7fa4-a501-f4c7b1632001/cancellations HTTP/1.1
Authorization: Bearer <access-token>
```

```json
{
  "data": {
    "paymentId": "0193d4e7-1da0-7fa4-a501-f4c7b1632001",
    "status": "CANCELED",
    "closedAt": "2026-12-19T10:01:30+09:00"
  }
}
```

<a id="api-pay-03" name="api-pay-03"></a>

### 2.3 API-PAY-03 내 결제·환불 내역 조회

- GET `/me/payment/payments` · F-PAY-03 내 결제·환불 내역 조회 · D-PAY-08·23·26·29
- 시민 본인의 결제를 최신순으로 돌려주고, 결제마다 그 결제의 환불을 함께 담습니다. 환불은 접수 시각과 관계없이 원 결제에 붙습니다.
- 이용권 이름과 미납 내용은 응답에 없습니다. 앱이 `sourceId`(원 업무 번호)나 `paymentId`로 Billing API-BIL-10(F-BIL-08 결제별 청구 반영 결과 조회)을 불러 `productName`을 받고(발급 전이거나 실패한 구매도 답함), 미납 납부 항목은 `sourceItemId`(미납 번호)로 Billing API-BIL-06(F-BIL-05 내 미납 내역 조회)을 불러 조합합니다([Billing API 명세서](../billing/Billing_API명세서.md) 2.10·2.6). payment는 billing을 부르지 않습니다(D-PAY-23). 지자체 이름은 앱이 가진 지자체 목록에서 `tenantId`로 찾습니다.
- 지자체가 모두타로 옮겨 오기 전의 기존 서비스 결제도 함께 담습니다(D-PAY-26·29). `sourceType`이 `MIGRATED`이면 기존 서비스 결제이고, 값이 아래처럼 다릅니다.
  - `productName`에 상품 이름이 있습니다. 앱은 Billing을 부르지 않습니다. 원 업무가 없어 `sourceId`는 null, `items`는 빈 배열입니다.
  - 카드와 마일리지로 나눈 금액을 알 수 없어 `cardAmount`, `mileageAmount`, `refunds[].cardCancelAmount`, `refunds[].mileageRestoreAmount`가 null입니다. 0원으로 보여 주지 않습니다.
  - `status`는 늘 `SUCCEEDED`입니다. 환불한 결제면 `refunds`에 한 건이 있고 그 `status`는 `COMPLETED`입니다. 환불 번호와 항목 번호가 없어 `refunds[].refundId`, `refunds[].paymentItemId`는 null입니다.
  - `createdAt`은 `closedAt`과, `refunds[].acceptedAt`은 `refunds[].completedAt`과 같은 값입니다. `closedAtPrecision`이나 `refunds[].completedAtPrecision`이 `DATE`면 날짜만 보여 줍니다.
  - 이 `paymentId`로 API-PAY-06을 부르면 404입니다. 목록의 값이 전부입니다.
- 조회 기간(`from`, `to`)과 순서는 모두타 결제는 `createdAt`, 기존 서비스 결제는 `closedAt`을 씁니다. 두 값의 최신순이고, 같으면 결제 번호의 내림차순입니다. 커서에는 마지막 줄의 이 시각과 결제 번호, 처음 요청에서 정한 조회 기간을 담습니다. 이어 받을 때는 날짜가 바뀌었어도 커서의 기간을 그대로 써서, `from`이나 `to`를 넣지 않은 목록도 중간에 빠지는 결제가 없습니다. 기간을 넣지 않으면 최근 3개월만 답하므로, 그보다 오래된 기존 서비스 결제는 앱이 `from`을 앞당겨야 나옵니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| query | from | string | N | 조회 시작일 | `YYYY-MM-DD`. 없으면 오늘에서 3개월 전 |
| query | to | string | N | 조회 종료일(그날 포함) | `YYYY-MM-DD`. 없으면 오늘. from 이상 |
| query | cursor | string | N | 이어 받을 위치 | 이전 응답의 `page.nextCursor` |
| query | size | integer | N | 한 번에 받을 건수 | 1~100, 기본 20(안) |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data | object[] | N | 결제 목록. 없으면 빈 배열 |
| 200 | data[].paymentId | string | N | 결제 번호 |
| 200 | data[].sourceType | string | N | 원 업무 종류. 기존 서비스 결제는 `MIGRATED` |
| 200 | data[].sourceId | string | Y | 원 업무 번호. 기존 서비스 결제는 null |
| 200 | data[].productName | string | Y | 상품 이름. 기존 서비스 결제만. 모두타 결제는 null이고 앱이 Billing에서 받음 |
| 200 | data[].tenantId | string | N | 지자체 번호 |
| 200 | data[].amount | integer | N | 결제 금액(원) |
| 200 | data[].cardAmount | integer | Y | 카드 결제액(원). 기존 서비스 결제는 null |
| 200 | data[].mileageAmount | integer | Y | 마일리지 사용액(P). 기존 서비스 결제는 null |
| 200 | data[].legacyMethod | string | Y | 지자체가 적은 결제 수단. 기존 서비스 결제만 |
| 200 | data[].methodType | string | Y | 기존 결제 수단의 공통 분류. 기존 서비스 결제만 |
| 200 | data[].status | string | N | 결제 상태 |
| 200 | data[].isMock | boolean | N | 모의 거래 표시. 기존 서비스 결제는 false |
| 200 | data[].createdAt | string | N | 결제 생성 시각. 기존 서비스 결제는 `closedAt`과 같은 값 |
| 200 | data[].closedAt | string | Y | 종료 시각. 화면의 결제 일시는 이 값, 없으면 생성 시각. 기존 서비스 결제는 결제 시각이고 늘 있음 |
| 200 | data[].closedAtPrecision | string | Y | `closedAt`의 정밀도. 기존 서비스 결제만 |
| 200 | data[].items | object[] | N | 결제 항목. 저장한 순서. 기존 서비스 결제는 빈 배열 |
| 200 | data[].items[].paymentItemId | string | N | 항목 번호 |
| 200 | data[].items[].itemType | string | N | 항목 종류 |
| 200 | data[].items[].sourceItemId | string | N | 원 업무 항목 번호 |
| 200 | data[].items[].amount | integer | N | 항목 금액(원) |
| 200 | data[].refunds | object[] | N | 이 결제의 환불. 접수 시각 최신순. 없으면 빈 배열 |
| 200 | data[].refunds[].refundId | string | Y | 환불 번호. 기존 서비스 결제는 null |
| 200 | data[].refunds[].paymentItemId | string | Y | 환불한 항목 번호. 기존 서비스 결제는 null |
| 200 | data[].refunds[].amount | integer | N | 환불 금액(원) |
| 200 | data[].refunds[].cardCancelAmount | integer | Y | 카드 취소액(원). 기존 서비스 결제는 null |
| 200 | data[].refunds[].mileageRestoreAmount | integer | Y | 마일리지 복구액(P). 기존 서비스 결제는 null |
| 200 | data[].refunds[].status | string | N | 환불 상태 |
| 200 | data[].refunds[].isMock | boolean | N | 모의 거래 표시. 기존 서비스 결제는 false |
| 200 | data[].refunds[].acceptedAt | string | N | 접수 시각. 기존 서비스 결제는 `completedAt`과 같은 값 |
| 200 | data[].refunds[].completedAt | string | Y | 완료 시각. 화면의 환불 일시는 이 값, 없으면 접수 시각 |
| 200 | data[].refunds[].completedAtPrecision | string | Y | `completedAt`의 정밀도. 기존 서비스 결제만 |
| 200 | page.nextCursor | string | Y | 다음 위치. 더 없으면 null |
| 200 | page.size | integer | N | 적용한 상한 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | PAY_PERIOD_INVALID | 날짜 형식이 틀림, from이 to보다 늦음 | F-PAY-03 입력 · 공통 설계 6.3 |
| 400 | PAY_CURSOR_INVALID | 커서가 이 조회 조건의 것이 아님 | 공통 설계 6.3 |

```http
GET /me/payment/payments?from=2026-04-01&to=2026-12-19&size=20 HTTP/1.1
Authorization: Bearer <access-token>
```

```json
{
  "data": [
    {
      "paymentId": "0193d4e7-1da0-7fa4-a501-f4c7b1632001",
      "sourceType": "PASS_PURCHASE",
      "sourceId": "0193d4e7-1da0-7fa4-a501-f4c7b1632002",
      "productName": null,
      "tenantId": "001",
      "amount": 3000,
      "cardAmount": 2100,
      "mileageAmount": 900,
      "legacyMethod": null,
      "methodType": null,
      "status": "SUCCEEDED",
      "isMock": true,
      "createdAt": "2026-12-01T10:00:00+09:00",
      "closedAt": "2026-12-01T10:01:12+09:00",
      "closedAtPrecision": null,
      "items": [
        {
          "paymentItemId": "0193d4e7-1da0-7fa4-a501-f4c7b1632003",
          "itemType": "PASS",
          "sourceItemId": "0193d4e7-1da0-7fa4-a501-f4c7b1632002",
          "amount": 3000
        }
      ],
      "refunds": [
        {
          "refundId": "0193d4e7-1da0-7fa4-a501-f4c7b1632004",
          "paymentItemId": "0193d4e7-1da0-7fa4-a501-f4c7b1632003",
          "amount": 1000,
          "cardCancelAmount": 700,
          "mileageRestoreAmount": 300,
          "status": "COMPLETED",
          "isMock": true,
          "acceptedAt": "2026-12-05T09:00:00+09:00",
          "completedAt": "2026-12-05T09:00:03+09:00",
          "completedAtPrecision": null
        }
      ]
    },
    {
      "paymentId": "0193d4e7-1da0-7fa4-a501-f4c7b1632703",
      "sourceType": "MIGRATED",
      "sourceId": null,
      "productName": "정기권 365일(2시간)",
      "tenantId": "001",
      "amount": 40000,
      "cardAmount": null,
      "mileageAmount": null,
      "legacyMethod": "CARD",
      "methodType": "CARD",
      "status": "SUCCEEDED",
      "isMock": false,
      "createdAt": "2026-04-24T02:05:15+09:00",
      "closedAt": "2026-04-24T02:05:15+09:00",
      "closedAtPrecision": "SECOND",
      "items": [],
      "refunds": [
        {
          "refundId": null,
          "paymentItemId": null,
          "amount": 10000,
          "cardCancelAmount": null,
          "mileageRestoreAmount": null,
          "status": "COMPLETED",
          "isMock": false,
          "acceptedAt": "2026-05-02T00:00:00+09:00",
          "completedAt": "2026-05-02T00:00:00+09:00",
          "completedAtPrecision": "DATE"
        }
      ]
    }
  ],
  "page": { "nextCursor": null, "size": 20 }
}
```

<a id="api-pay-04" name="api-pay-04"></a>

### 2.4 API-PAY-04 지자체 결제 목록

- GET `/admin/payment/payments` · F-PAY-04 지자체 결제 내역 조회 · D-PAY-08
- 지자체 MASTER·GENERAL만 부릅니다. `X-User-Tenant-ID`(소속 지자체)의 결제만 생성 시각의 최신순으로 돌려줍니다. 요청에 다른 지자체 번호를 넣어도 쓰지 않습니다. 중앙 관리자에게는 열지 않습니다(R-PAY-05).
- 이용자는 회원 번호로만 줍니다. 가린 이름은 화면이 Billing API-BIL-11·12(F-BIL-09 지자체 이용자 미납 현황과 미수금 조회)에서 이용자 확인값을 받아 Account [API-ACC-42](../account/Account_API명세서.md#api-acc-42)(F-ACC-21 지자체 이용자 최소 정보 제공)에 넘기고, 그 응답에서 회원 번호로 찾습니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| query | from | string | Y | 조회 시작일(생성 시각 기준) | `YYYY-MM-DD` |
| query | to | string | Y | 조회 종료일(그날 포함) | `YYYY-MM-DD`. from 이상. from과 to를 포함해 12개월 이내(예: 2026-01-01~2026-12-31) |
| query | status | string | N | 결제 상태 | 1.2의 결제 상태 값 |
| query | sourceType | string | N | 원 업무 종류 | PASS_PURCHASE 또는 ARREARS_PAYMENT |
| query | cursor | string | N | 이어 받을 위치 | 이전 응답의 `page.nextCursor` |
| query | size | integer | N | 한 번에 받을 건수 | 1~100, 기본 20(안) |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data | object[] | N | 결제 목록. 없으면 빈 배열 |
| 200 | data[].paymentId | string | N | 결제 번호 |
| 200 | data[].userId | string | N | 회원 번호 |
| 200 | data[].sourceType | string | N | 원 업무 종류 |
| 200 | data[].itemType | string | N | 항목 종류. 한 결제의 항목은 모두 같은 종류 |
| 200 | data[].itemCount | integer | N | 항목 수 |
| 200 | data[].amount | integer | N | 결제 금액(원) |
| 200 | data[].cardAmount | integer | N | 카드 결제액(원) |
| 200 | data[].mileageAmount | integer | N | 마일리지 사용액(P) |
| 200 | data[].status | string | N | 결제 상태 |
| 200 | data[].isMock | boolean | N | 모의 거래 표시 |
| 200 | data[].createdAt | string | N | 결제 생성 시각 |
| 200 | data[].closedAt | string | Y | 종료 시각 |
| 200 | page.nextCursor | string | Y | 다음 위치. 더 없으면 null |
| 200 | page.size | integer | N | 적용한 상한 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | PAY_PERIOD_INVALID | 기간이 없음, 형식이 틀림, from이 to보다 늦음, 12개월을 넘음 | F-PAY-04 입력 · 공통 설계 6.3 |
| 400 | PAY_INVALID_INPUT | status·sourceType이 허용 값이 아님, size 범위 밖 | 공통 설계 6.3 |
| 400 | PAY_CURSOR_INVALID | 커서가 이 조회 조건의 것이 아님 | 공통 설계 6.3 |

```http
GET /admin/payment/payments?from=2026-12-01&to=2026-12-19&status=SUCCEEDED HTTP/1.1
Authorization: Bearer <access-token>
```

```json
{
  "data": [
    {
      "paymentId": "0193d4e7-1da0-7fa4-a501-f4c7b1632001",
      "userId": "0193d4e7-1da0-7fa4-a501-f4c7b1632005",
      "sourceType": "PASS_PURCHASE",
      "itemType": "PASS",
      "itemCount": 1,
      "amount": 3000,
      "cardAmount": 2100,
      "mileageAmount": 900,
      "status": "SUCCEEDED",
      "isMock": true,
      "createdAt": "2026-12-01T10:00:00+09:00",
      "closedAt": "2026-12-01T10:01:12+09:00"
    }
  ],
  "page": { "nextCursor": null, "size": 20 }
}
```

<a id="api-pay-05" name="api-pay-05"></a>

### 2.5 API-PAY-05 지자체 환불 목록

- GET `/admin/payment/refunds` · F-PAY-04 지자체 결제 내역 조회 · D-PAY-08
- 지자체 MASTER·GENERAL만 부릅니다. 소속 지자체의 환불만 접수 시각의 최신순으로 돌려줍니다. 권한 기준은 API-PAY-04와 같습니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| query | from | string | Y | 조회 시작일(접수 시각 기준) | `YYYY-MM-DD` |
| query | to | string | Y | 조회 종료일(그날 포함) | `YYYY-MM-DD`. from 이상. from과 to를 포함해 12개월 이내(예: 2026-01-01~2026-12-31) |
| query | cursor | string | N | 이어 받을 위치 | 이전 응답의 `page.nextCursor` |
| query | size | integer | N | 한 번에 받을 건수 | 1~100, 기본 20(안) |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data | object[] | N | 환불 목록. 없으면 빈 배열 |
| 200 | data[].refundId | string | N | 환불 번호 |
| 200 | data[].paymentId | string | N | 원 결제 번호 |
| 200 | data[].paymentItemId | string | N | 원 결제의 항목 번호 |
| 200 | data[].amount | integer | N | 환불 금액(원) |
| 200 | data[].cardCancelAmount | integer | N | 카드 취소액(원) |
| 200 | data[].mileageRestoreAmount | integer | N | 마일리지 복구액(P) |
| 200 | data[].status | string | N | 환불 상태 |
| 200 | data[].isMock | boolean | N | 모의 거래 표시 |
| 200 | data[].acceptedAt | string | N | 접수 시각 |
| 200 | data[].completedAt | string | Y | 완료 시각 |
| 200 | page.nextCursor | string | Y | 다음 위치. 더 없으면 null |
| 200 | page.size | integer | N | 적용한 상한 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | PAY_PERIOD_INVALID | 기간이 없음, 형식이 틀림, from이 to보다 늦음, 12개월을 넘음 | F-PAY-04 입력 · 공통 설계 6.3 |
| 400 | PAY_INVALID_INPUT | size 범위 밖 | 공통 설계 6.3 |
| 400 | PAY_CURSOR_INVALID | 커서가 이 조회 조건의 것이 아님 | 공통 설계 6.3 |

```http
GET /admin/payment/refunds?from=2026-12-01&to=2026-12-19 HTTP/1.1
Authorization: Bearer <access-token>
```

```json
{
  "data": [
    {
      "refundId": "0193d4e7-1da0-7fa4-a501-f4c7b1632004",
      "paymentId": "0193d4e7-1da0-7fa4-a501-f4c7b1632001",
      "paymentItemId": "0193d4e7-1da0-7fa4-a501-f4c7b1632003",
      "amount": 1000,
      "cardCancelAmount": 700,
      "mileageRestoreAmount": 300,
      "status": "COMPLETED",
      "isMock": true,
      "acceptedAt": "2026-12-05T09:00:00+09:00",
      "completedAt": "2026-12-05T09:00:03+09:00"
    }
  ],
  "page": { "nextCursor": null, "size": 20 }
}
```

<a id="api-pay-06" name="api-pay-06"></a>

### 2.6 API-PAY-06 내 결제 상태 조회

- GET `/me/payment/payments/{paymentId}` · F-PAY-08 결제 상태 조회 · D-PAY-09
- 시민 앱이 API-PAY-01에서 '확인 중'(APPROVING)을 받은 뒤 결과를 확인할 때 부릅니다. 결제 화면을 다시 열 때도 씁니다. 본인 결제 한 건만 답합니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | paymentId | string | Y | 결제 번호 | UUIDv7. 본인 결제 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.paymentId | string | N | 결제 번호 |
| 200 | data.status | string | N | 결제 상태 |
| 200 | data.amount | integer | N | 결제 금액(원) |
| 200 | data.cardAmount | integer | N | 카드 결제액(원). 승인 요청 전이면 결제 금액과 같음 |
| 200 | data.mileageAmount | integer | N | 마일리지 사용액(P). 승인 요청 전이면 0 |
| 200 | data.expiresAt | string | N | 유효 시각 |
| 200 | data.closedAt | string | Y | 종료 시각 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 404 | PAY_PAYMENT_NOT_FOUND | 결제가 없거나 본인 결제가 아님 | F-PAY-08 E1 |

```http
GET /me/payment/payments/0193d4e7-1da0-7fa4-a501-f4c7b1632001 HTTP/1.1
Authorization: Bearer <access-token>
```

```json
{
  "data": {
    "paymentId": "0193d4e7-1da0-7fa4-a501-f4c7b1632001",
    "status": "APPROVING",
    "amount": 4000,
    "cardAmount": 3000,
    "mileageAmount": 1000,
    "expiresAt": "2026-12-19T10:03:00+09:00",
    "closedAt": null
  }
}
```

## 3. 내부 API

- 부르는 서비스는 `X-Internal-Service`와 `X-Internal-Token`을 넣습니다(공통 규격 3장). 인증이 없거나 틀리면 401 `PAY_INTERNAL_AUTH_REQUIRED`, 그 API에 허용되지 않은 서비스면 403 `PAY_INTERNAL_FORBIDDEN`으로 거절합니다. 아래 표에는 이 두 오류를 다시 적지 않습니다.
- payment는 이 요청들 안에서 다른 서비스를 부르지 않습니다. 환불의 카드 취소도 응답한 뒤 별도 작업에서 합니다(부록 B.5).
- 변경 API(API-PAY-07·08)는 `Idempotency-Key` 헤더를 쓰지 않고 본문의 업무 번호로 중복을 막습니다. 유일 제약 `uq_payment_source`, `uq_refund_reason`이 지키므로 키 보관 기간이 지난 재요청에도 한 건만 남습니다(ERD 5장, 공통 규격 3장 4번의 예외). 같은 번호의 재요청에는 처음 결과가 아니라 **그 건의 현재 상태**를 돌려줍니다. billing은 응답을 잃었거나 결과를 확인할 때 같은 번호와 같은 입력으로 다시 부릅니다(Billing D-BIL-04·24).
- 기존 서비스 결제 저장(API-PAY-15)은 공통 규격 3.2대로 `Idempotency-Key` 헤더를 받습니다. 값은 본문의 반영 요청 번호와 같아야 합니다. 저장한 건은 바뀌지 않으므로 재요청에는 처음 결과를 답합니다. 지역 서비스가 부르므로 `X-Tenant-ID`도 받습니다. 지역 서비스의 내부 토큰은 이 지자체 번호로 찾으므로, integration이 API-PAY-15·16을 부르면서 번호를 빠뜨리거나 형식을 틀리면 401 `PAY_INTERNAL_AUTH_REQUIRED`입니다.
- 조회 API(API-PAY-09~14)는 지자체 하나씩 묻습니다. 한 지자체의 응답이 늦거나 실패해도 다른 지자체의 대사는 진행됩니다(D-PAY-15).

<a id="api-pay-07" name="api-pay-07"></a>

### 3.1 API-PAY-07 결제 생성

- POST `/internal/payment/payments` · F-PAY-05 결제 생성 · D-PAY-02·09
- 부르는 서비스 · billing(Billing F-BIL-02 이용권 구매 및 발급, F-BIL-06 미납 요금 납부, F-BIL-21 미결 결제·환불 상태 확인). 결제 대기로 기록만 하고 승인은 하지 않습니다.
- 무응답일 때 · billing은 원 업무를 확인 중으로 두고 같은 원 업무 번호와 같은 입력으로 다시 부릅니다. payment는 새 결제를 만들지 않고 그 결제의 현재 상태를 답합니다. 결제 종료면 종료 시각과 EV-PAY-01과 같은 항목을 함께 답하므로 billing은 이벤트를 놓쳐도 이 응답으로 반영할 수 있습니다.
- 한 결제의 항목은 모두 같은 회원, 같은 지자체입니다. 항목의 순서는 받은 배열 순서 그대로 저장하고 마일리지를 나눌 때 금액이 같은 항목의 순서로 씁니다(D-PAY-05). 같은 원 업무 번호로 다시 부른 요청의 항목은 순서가 달라도 원 업무 항목 번호마다 종류와 금액이 같으면 같은 내용으로 보고, 처음 저장한 순서로 답합니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Internal-Service | string | Y | 호출자 | `billing` |
| header | X-Internal-Token | string | Y | 내부 인증 | 공통 규격 3장 |
| body | sourceType | string | Y | 원 업무 종류 | PASS_PURCHASE 또는 ARREARS_PAYMENT |
| body | sourceId | string | Y | 원 업무 번호. 구매 주문 번호 또는 미납 결제 요청 번호 | UUIDv7 |
| body | userId | string | Y | 회원 번호 | 40자 이하 |
| body | tenantId | string | Y | 지자체 번호 | 숫자 3자리 |
| body | items | object[] | Y | 결제 항목 | 1개 이상. PASS_PURCHASE면 PASS 한 개, ARREARS_PAYMENT면 ARREARS만 |
| body | items[].itemType | string | Y | 항목 종류 | PASS 또는 ARREARS |
| body | items[].sourceItemId | string | Y | 원 업무 항목 번호. 이용권 구매면 구매 주문 번호, 미납 납부면 미납 번호 | UUIDv7. 한 결제 안에서 겹치지 않음 |
| body | items[].amount | integer | Y | 항목 금액(원) | 1 이상 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 201 · 200 | data.paymentId | string | N | 결제 번호. 201은 새로 만든 것, 200은 같은 원 업무 번호의 기존 결제 |
| 201 · 200 | data.sourceType | string | N | 원 업무 종류 |
| 201 · 200 | data.sourceId | string | N | 원 업무 번호 |
| 201 · 200 | data.userId | string | N | 회원 번호 |
| 201 · 200 | data.tenantId | string | N | 지자체 번호 |
| 201 · 200 | data.status | string | N | 결제 상태. 새 결제는 PENDING |
| 201 · 200 | data.expiresAt | string | N | 유효 시각. 생성 시각 + 3분 |
| 201 · 200 | data.closedAt | string | Y | 종료 시각. 결제 종료일 때만 |
| 201 · 200 | data.items | object[] | N | 결제 항목. 받은 순서 |
| 201 · 200 | data.items[].paymentItemId | string | N | 항목 번호. 환불 요청에 씀 |
| 201 · 200 | data.items[].itemType | string | N | 항목 종류 |
| 201 · 200 | data.items[].sourceItemId | string | N | 원 업무 항목 번호 |
| 201 · 200 | data.items[].amount | integer | N | 항목 금액(원) |
| 201 · 200 | data.items[].cardAmount | integer | Y | 항목의 카드 결제액(원). 승인 요청에서 나누기 전이면 null |
| 201 · 200 | data.items[].mileageAmount | integer | Y | 항목의 마일리지 사용액(P). 나누기 전이면 null |
| 201 · 200 | data.mileageLastSeq | integer | Y | 마일리지 마지막 차수. 결제 종료이고 mileage에 보류를 요청한 적이 있을 때만(D-PAY-18) |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | PAY_INVALID_INPUT | 형식이 틀림, 항목이 없음, 원 업무 종류와 항목 종류가 맞지 않음, 원 업무 항목 번호가 겹침, 항목 금액의 합이 integer를 넘음 | 공통 설계 6.3 |
| 400 | PAY_AMOUNT_NOT_POSITIVE | 항목 금액이나 그 합이 0원 이하. 무료 이용권은 billing이 payment 없이 발급 | F-PAY-05 E2 |
| 409 | PAY_SOURCE_CONFLICT | 같은 원 업무 번호에 다른 회원·지자체·항목·금액. billing은 원 업무를 취소 | F-PAY-05 E1 |

```http
POST /internal/payment/payments HTTP/1.1
X-Internal-Service: billing
X-Internal-Token: <internal-token>
Content-Type: application/json

{"sourceType":"ARREARS_PAYMENT","sourceId":"0193d4e7-1da0-7fa4-a501-f4c7b1632010","userId":"0193d4e7-1da0-7fa4-a501-f4c7b1632005","tenantId":"001","items":[{"itemType":"ARREARS","sourceItemId":"0193d4e7-1da0-7fa4-a501-f4c7b1632011","amount":3000},{"itemType":"ARREARS","sourceItemId":"0193d4e7-1da0-7fa4-a501-f4c7b1632012","amount":1000}]}
```

```json
{
  "data": {
    "paymentId": "0193d4e7-1da0-7fa4-a501-f4c7b1632013",
    "sourceType": "ARREARS_PAYMENT",
    "sourceId": "0193d4e7-1da0-7fa4-a501-f4c7b1632010",
    "userId": "0193d4e7-1da0-7fa4-a501-f4c7b1632005",
    "tenantId": "001",
    "status": "PENDING",
    "expiresAt": "2026-12-19T10:03:00+09:00",
    "closedAt": null,
    "items": [
      {
        "paymentItemId": "0193d4e7-1da0-7fa4-a501-f4c7b1632014",
        "itemType": "ARREARS",
        "sourceItemId": "0193d4e7-1da0-7fa4-a501-f4c7b1632011",
        "amount": 3000,
        "cardAmount": null,
        "mileageAmount": null
      },
      {
        "paymentItemId": "0193d4e7-1da0-7fa4-a501-f4c7b1632015",
        "itemType": "ARREARS",
        "sourceItemId": "0193d4e7-1da0-7fa4-a501-f4c7b1632012",
        "amount": 1000,
        "cardAmount": null,
        "mileageAmount": null
      }
    ],
    "mileageLastSeq": null
  }
}
```

<a id="api-pay-08" name="api-pay-08"></a>

### 3.2 API-PAY-08 결제 환불

- POST `/internal/payment/refunds` · F-PAY-06 결제 환불 · D-PAY-03·07·14·17·19
- 부르는 서비스 · billing(Billing F-BIL-04 이용권 환불, F-BIL-21 미결 결제·환불 상태 확인의 차액 환불). 원 결제 항목의 카드 몫과 마일리지 몫으로 나누어 접수하고 바로 답합니다. 결제 시뮬레이터를 기다리지 않습니다.
- 카드 취소액이 0원이면 접수할 때 바로 완료로 기록하고 EV-PAY-02를 보낸 뒤 `status = COMPLETED`로 답합니다(A1). billing은 이 응답과 EV-PAY-02를 같은 환불 사유 번호로 한 번만 반영합니다(Billing D-BIL-25).
- 그 밖의 결과는 EV-PAY-02 환불 완료나 EV-PAY-03 환불 실패로 알립니다. 취소 거절(E2)과 결제 시뮬레이터 응답 없음(E3)은 이 API의 오류가 아닙니다. E2는 EV-PAY-03과 재요청 응답의 `status = FAILED`로, E3은 `status = PROCESSING`으로 보입니다.
- 무응답일 때 · billing은 환불을 확인 중으로 두고 같은 환불 사유 번호와 같은 입력으로 다시 부릅니다. payment는 새 환불을 만들지 않고 저장한 배분과 현재 상태를 답합니다.
- 아래 4xx는 환불을 만들지 않은 최종 거절이고 이벤트도 보내지 않습니다. 실패로 확정된 환불을 다시 시도하려면 billing이 새 환불 사유 번호로 부릅니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Internal-Service | string | Y | 호출자 | `billing` |
| header | X-Internal-Token | string | Y | 내부 인증 | 공통 규격 3장 |
| body | refundReasonId | string | Y | 환불 사유 번호 | 80자 이하. 이용권 환불이면 환불 시도 번호, 차액 환불이면 `{대여 번호}:{확정 차수}:{시도 순번}` |
| body | paymentId | string | Y | 원 결제 번호 | UUIDv7 |
| body | paymentItemId | string | Y | 원 결제의 항목 번호 | UUIDv7. 그 결제의 항목 |
| body | amount | integer | Y | 환불 금액(원) | 1 이상, 항목의 환불 가능 잔액 이하 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 201 · 200 | data.refundId | string | N | 환불 번호. 201은 새로 접수한 것, 200은 같은 환불 사유 번호의 기존 환불 |
| 201 · 200 | data.refundReasonId | string | N | 환불 사유 번호 |
| 201 · 200 | data.paymentId | string | N | 원 결제 번호 |
| 201 · 200 | data.paymentItemId | string | N | 원 결제의 항목 번호 |
| 201 · 200 | data.amount | integer | N | 환불 금액(원) |
| 201 · 200 | data.cardCancelAmount | integer | N | 카드 취소액(원). 접수할 때 정한 배분 |
| 201 · 200 | data.mileageRestoreAmount | integer | N | 마일리지 복구액(P). 접수할 때 정한 배분 |
| 201 · 200 | data.status | string | N | PROCESSING 처리 중(E3 포함), COMPLETED 완료(A1 또는 재요청 때 이미 완료), FAILED 실패(재요청 때 이미 실패, E2) |
| 201 · 200 | data.failReason | string | Y | 실패일 때만. CANCEL_DECLINED |
| 201 · 200 | data.declineReason | string | Y | 취소 거절 사유. 실패일 때만. NOT_APPROVED, OVER_AMOUNT, ANOMALY. 받지 못했으면 null(D-PAY-21) |
| 201 · 200 | data.acceptedAt | string | N | 접수 시각 |
| 201 · 200 | data.completedAt | string | Y | 완료 시각. 카드 취소액이 0원이면 접수 시각과 같음 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | PAY_INVALID_INPUT | 형식이 틀림, 환불 금액이 0원 이하 | 공통 설계 6.3 |
| 404 | PAY_PAYMENT_NOT_FOUND | 원 결제가 없음 | F-PAY-06 E1 |
| 404 | PAY_PAYMENT_ITEM_NOT_FOUND | 그 결제에 항목이 없음 | F-PAY-06 E1 |
| 409 | PAY_PAYMENT_NOT_SUCCEEDED | 원 결제가 성공이 아님 | F-PAY-06 E1 |
| 409 | PAY_REFUND_EXCEEDS_BALANCE | 환불 금액이 항목의 환불 가능 잔액(완료와 처리 중 환불을 뺀 값)보다 큼 | F-PAY-06 E1 |
| 409 | PAY_REFUND_REASON_CONFLICT | 같은 환불 사유 번호에 다른 원 결제·항목·환불 금액 | F-PAY-06 E1 |

```http
POST /internal/payment/refunds HTTP/1.1
X-Internal-Service: billing
X-Internal-Token: <internal-token>
Content-Type: application/json

{"refundReasonId":"0193d4e7-1da0-7fa4-a501-f4c7b1632020","paymentId":"0193d4e7-1da0-7fa4-a501-f4c7b1632001","paymentItemId":"0193d4e7-1da0-7fa4-a501-f4c7b1632003","amount":1000}
```

```json
{
  "data": {
    "refundId": "0193d4e7-1da0-7fa4-a501-f4c7b1632004",
    "refundReasonId": "0193d4e7-1da0-7fa4-a501-f4c7b1632020",
    "paymentId": "0193d4e7-1da0-7fa4-a501-f4c7b1632001",
    "paymentItemId": "0193d4e7-1da0-7fa4-a501-f4c7b1632003",
    "amount": 1000,
    "cardCancelAmount": 700,
    "mileageRestoreAmount": 300,
    "status": "PROCESSING",
    "failReason": null,
    "declineReason": null,
    "acceptedAt": "2026-12-05T09:00:00+09:00",
    "completedAt": null
  }
}
```

<a id="api-pay-09" name="api-pay-09"></a>

### 3.3 API-PAY-09 결제 상태 여러 건 조회

- POST `/internal/payment/payment-status-queries` · F-PAY-08 결제 상태 조회 · D-PAY-18
- 부르는 서비스 · mileage(Mileage F-MIL-08 미종결 결제 보류 자동 대사). 번호 목록을 본문으로 받으려고 POST를 쓰지만 조회 전용이고 아무것도 바꾸지 않습니다.
- 없는 결제 번호는 오류가 아니라 그 번호만 `isFound = false`로 답하고 나머지는 그대로 답합니다(E1). mileage는 '없음'인 보류를 해제합니다.
- 무응답일 때 · mileage는 보류 상태를 그대로 두고 다음 확인 시각에 다시 묻습니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Internal-Service | string | Y | 호출자 | `mileage` |
| header | X-Internal-Token | string | Y | 내부 인증 | 공통 규격 3장 |
| body | paymentIds | string[] | Y | 결제 번호 목록 | 1~100건(안). 각 40자 이하. UUIDv7이 아닌 번호는 형식 오류가 아니라 없는 결제로 답함. 겹친 번호는 한 번만 답함 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data | object[] | N | 요청한 번호마다 한 줄. 요청 순서 |
| 200 | data[].paymentId | string | N | 결제 번호 |
| 200 | data[].isFound | boolean | N | false면 payment에 없는 결제(E1). 아래 필드는 모두 null |
| 200 | data[].status | string | Y | 결제 상태. PENDING·APPROVING이면 아직 끝나지 않은 것 |
| 200 | data[].closedAt | string | Y | 종료 시각. 결제 종료일 때만 |
| 200 | data[].mileageLastSeq | integer | Y | 마일리지 마지막 차수. 결제 종료이고 mileage에 보류를 요청한 적이 있을 때만(D-PAY-18) |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | PAY_INVALID_INPUT | 형식이 틀림, 목록이 비어 있음 | 공통 설계 6.3 |
| 400 | PAY_TOO_MANY_IDS | 100건(안)을 넘음 | F-PAY-08 제공 범위 |

```http
POST /internal/payment/payment-status-queries HTTP/1.1
X-Internal-Service: mileage
X-Internal-Token: <internal-token>
Content-Type: application/json

{"paymentIds":["0193d4e7-1da0-7fa4-a501-f4c7b1632001","0193d4e7-1da0-7fa4-a501-f4c7b1632099"]}
```

```json
{
  "data": [
    {
      "paymentId": "0193d4e7-1da0-7fa4-a501-f4c7b1632001",
      "isFound": true,
      "status": "SUCCEEDED",
      "closedAt": "2026-12-01T10:01:12+09:00",
      "mileageLastSeq": 2
    },
    {
      "paymentId": "0193d4e7-1da0-7fa4-a501-f4c7b1632099",
      "isFound": false,
      "status": null,
      "closedAt": null,
      "mileageLastSeq": null
    }
  ]
}
```

<a id="api-pay-10" name="api-pay-10"></a>

### 3.4 API-PAY-10 거래가 있는 지자체 목록

- GET `/internal/payment/monthly-tenants` · F-PAY-09 월 대사·환불 대조 자료 제공 · D-PAY-06·15
- 부르는 서비스 · settlement(Settlement F-SET-03 1단계). 그 달에 성공 결제나 완료 환불이 있는 지자체 번호를 답합니다. 결제는 종료 시각, 환불은 완료 시각이 속한 달로 셉니다(D-PAY-03).
- 무응답일 때 · settlement는 F-SET-03 E1에 따라 다시 부르고, 받지 못하면 아직 확정하지 않은 지자체를 보류로 둡니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Internal-Service | string | Y | 호출자 | `settlement` |
| header | X-Internal-Token | string | Y | 내부 인증 | 공통 규격 3장 |
| query | month | string | Y | 대상 월(KST) | `YYYY-MM` |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.month | string | N | 대상 월 |
| 200 | data.tenantIds | string[] | N | 지자체 번호 오름차순. 없으면 빈 배열 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | PAY_PERIOD_INVALID | 월 형식이 틀림 | 공통 설계 6.3 |

```http
GET /internal/payment/monthly-tenants?month=2026-12 HTTP/1.1
X-Internal-Service: settlement
X-Internal-Token: <internal-token>
```

```json
{"data":{"month":"2026-12","tenantIds":["001","002"]}}
```

<a id="api-pay-11" name="api-pay-11"></a>

### 3.5 API-PAY-11 월 합계

- GET `/internal/payment/monthly-summaries` · F-PAY-09 월 대사·환불 대조 자료 제공 · D-PAY-06·15
- 부르는 서비스 · settlement(Settlement F-SET-03 2단계). 지자체 하나의 그 달 성공 결제 항목과 완료 환불의 건수와 합계를 답합니다. 이상 취소는 넣지 않습니다(D-PAY-04).
- 무응답일 때 · settlement는 그 지자체만 5분(안) 뒤 다시 부르고, 그날 안에 되지 않으면 보류합니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Internal-Service | string | Y | 호출자 | `settlement` |
| header | X-Internal-Token | string | Y | 내부 인증 | 공통 규격 3장 |
| query | tenantId | string | Y | 지자체 번호 | 숫자 3자리 |
| query | month | string | Y | 대상 월(KST) | `YYYY-MM` |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.tenantId | string | N | 지자체 번호 |
| 200 | data.month | string | N | 대상 월 |
| 200 | data.paymentItemCount | integer | N | 성공 결제 항목의 건수 |
| 200 | data.itemAmountTotal | string | N | 항목 금액 합계(원). 10진 문자열 |
| 200 | data.cardAmountTotal | string | N | 카드 결제액 합계(원) |
| 200 | data.mileageAmountTotal | string | N | 마일리지 사용액 합계(P) |
| 200 | data.refundCount | integer | N | 완료 환불의 건수 |
| 200 | data.refundAmountTotal | string | N | 환불 금액 합계(원) |
| 200 | data.cardCancelAmountTotal | string | N | 카드 취소액 합계(원) |
| 200 | data.mileageRestoreAmountTotal | string | N | 마일리지 복구액 합계(P) |

거래가 없는 지자체·월은 오류가 아니라 건수 0, 합계 `"0"`으로 답합니다.

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | PAY_INVALID_INPUT | 지자체 번호 형식이 틀림 | 공통 설계 6.3 |
| 400 | PAY_PERIOD_INVALID | 월 형식이 틀림 | 공통 설계 6.3 |

```http
GET /internal/payment/monthly-summaries?tenantId=001&month=2026-12 HTTP/1.1
X-Internal-Service: settlement
X-Internal-Token: <internal-token>
```

```json
{
  "data": {
    "tenantId": "001",
    "month": "2026-12",
    "paymentItemCount": 1520,
    "itemAmountTotal": "4560000",
    "cardAmountTotal": "4100000",
    "mileageAmountTotal": "460000",
    "refundCount": 12,
    "refundAmountTotal": "24000",
    "cardCancelAmountTotal": "21000",
    "mileageRestoreAmountTotal": "3000"
  }
}
```

<a id="api-pay-12" name="api-pay-12"></a>

### 3.6 API-PAY-12 월 항목 목록

- GET `/internal/payment/monthly-records` · F-PAY-09 월 대사·환불 대조 자료 제공 · D-PAY-06·15
- 부르는 서비스 · settlement(Settlement F-SET-03 3단계). 합계가 다를 때 빠진 건을 찾는 목록입니다. `recordType`으로 성공 결제 항목과 완료 환불을 따로 받습니다. 값은 EV-PAY-01·02에 담은 값과 같아, settlement는 이벤트와 같은 중복 판별 번호(항목 번호, 환불 번호)로 자기 기록에 채웁니다.
- 결제 항목은 종료 시각과 항목 번호, 환불은 완료 시각과 환불 번호의 오름차순입니다. 끝난 달은 거슬러 들어오는 거래가 없어 나눠 받는 동안 목록이 바뀌지 않습니다(D-PAY-03·04).
- 무응답일 때 · API-PAY-11과 같습니다. 받던 커서부터 다시 받을 수 있습니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Internal-Service | string | Y | 호출자 | `settlement` |
| header | X-Internal-Token | string | Y | 내부 인증 | 공통 규격 3장 |
| query | tenantId | string | Y | 지자체 번호 | 숫자 3자리 |
| query | month | string | Y | 대상 월(KST) | `YYYY-MM` |
| query | recordType | string | Y | 받을 목록 | PAYMENT_ITEM 성공 결제 항목, REFUND 완료 환불 |
| query | cursor | string | N | 이어 받을 위치 | 이전 응답의 `page.nextCursor` |
| query | size | integer | N | 한 번에 받을 건수 | 1~1000, 기본 1000(안) |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data | object[] | N | 목록. 없으면 빈 배열 |
| 200 | data[].paymentId | string | N | 결제 번호(환불이면 원 결제 번호) |
| 200 | data[].paymentItemId | string | N | 항목 번호(환불이면 원 결제의 항목 번호) |
| 200 | data[].userId | string | N | 회원 번호 |
| 200 | data[].tenantId | string | N | 지자체 번호 |
| 200 | data[].itemType | string | N | 항목 종류 |
| 200 | data[].sourceType | string | 조건부 | PAYMENT_ITEM일 때만. 원 업무 종류 |
| 200 | data[].sourceId | string | 조건부 | PAYMENT_ITEM일 때만. 원 업무 번호 |
| 200 | data[].sourceItemId | string | 조건부 | PAYMENT_ITEM일 때만. 원 업무 항목 번호 |
| 200 | data[].amount | integer | N | 항목 금액(원). 환불이면 환불 금액 |
| 200 | data[].cardAmount | integer | 조건부 | PAYMENT_ITEM일 때만. 카드 결제액(원) |
| 200 | data[].mileageAmount | integer | 조건부 | PAYMENT_ITEM일 때만. 마일리지 사용액(P) |
| 200 | data[].closedAt | string | 조건부 | PAYMENT_ITEM일 때만. 결제 종료 시각 |
| 200 | data[].refundId | string | 조건부 | REFUND일 때만. 환불 번호 |
| 200 | data[].refundReasonId | string | 조건부 | REFUND일 때만. 환불 사유 번호 |
| 200 | data[].cardCancelAmount | integer | 조건부 | REFUND일 때만. 카드 취소액(원) |
| 200 | data[].mileageRestoreAmount | integer | 조건부 | REFUND일 때만. 마일리지 복구액(P) |
| 200 | data[].completedAt | string | 조건부 | REFUND일 때만. 환불 완료 시각 |
| 200 | page.nextCursor | string | Y | 다음 위치. 더 없으면 null |
| 200 | page.size | integer | N | 적용한 상한 |

'조건부' 필드는 해당하지 않는 `recordType`에서는 응답에 넣지 않습니다.

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | PAY_INVALID_INPUT | 지자체 번호 형식이 틀림, recordType이 허용 값이 아님, size 범위 밖 | 공통 설계 6.3 |
| 400 | PAY_PERIOD_INVALID | 월 형식이 틀림 | 공통 설계 6.3 |
| 400 | PAY_CURSOR_INVALID | 커서가 이 조회 조건의 것이 아님 | 공통 설계 6.3 |

```http
GET /internal/payment/monthly-records?tenantId=001&month=2026-12&recordType=PAYMENT_ITEM&size=1000 HTTP/1.1
X-Internal-Service: settlement
X-Internal-Token: <internal-token>
```

```json
{
  "data": [
    {
      "paymentId": "0193d4e7-1da0-7fa4-a501-f4c7b1632001",
      "paymentItemId": "0193d4e7-1da0-7fa4-a501-f4c7b1632003",
      "userId": "0193d4e7-1da0-7fa4-a501-f4c7b1632005",
      "tenantId": "001",
      "itemType": "PASS",
      "sourceType": "PASS_PURCHASE",
      "sourceId": "0193d4e7-1da0-7fa4-a501-f4c7b1632002",
      "sourceItemId": "0193d4e7-1da0-7fa4-a501-f4c7b1632002",
      "amount": 3000,
      "cardAmount": 2100,
      "mileageAmount": 900,
      "closedAt": "2026-12-01T10:01:12+09:00"
    }
  ],
  "page": { "nextCursor": null, "size": 1000 }
}
```

<a id="api-pay-13" name="api-pay-13"></a>

### 3.7 API-PAY-13 하루 환불 합계

- GET `/internal/payment/daily-refund-summaries` · F-PAY-09 월 대사·환불 대조 자료 제공 · D-PAY-15
- 부르는 서비스 · mileage(Mileage F-MIL-11 환불 복구 대조). 지자체 하나의 그날 완료된 환불 중 마일리지 복구액이 1P 이상인 것만 셉니다. 날짜는 환불 완료 시각 기준입니다.
- 무응답일 때 · mileage는 그 지자체만 5분(안) 뒤 다시 묻고, 그날 안에 끝내지 못하면 다음 날 그 날짜도 함께 대조합니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Internal-Service | string | Y | 호출자 | `mileage` |
| header | X-Internal-Token | string | Y | 내부 인증 | 공통 규격 3장 |
| query | tenantId | string | Y | 지자체 번호 | 숫자 3자리 |
| query | date | string | Y | 대상 날짜(KST) | `YYYY-MM-DD` |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.tenantId | string | N | 지자체 번호 |
| 200 | data.date | string | N | 대상 날짜 |
| 200 | data.refundCount | integer | N | 마일리지 복구액이 1P 이상인 완료 환불의 건수 |
| 200 | data.mileageRestoreAmountTotal | string | N | 그 환불의 마일리지 복구액 합계(P). 10진 문자열 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | PAY_INVALID_INPUT | 지자체 번호 형식이 틀림 | 공통 설계 6.3 |
| 400 | PAY_PERIOD_INVALID | 날짜 형식이 틀림 | 공통 설계 6.3 |

```http
GET /internal/payment/daily-refund-summaries?tenantId=001&date=2026-12-18 HTTP/1.1
X-Internal-Service: mileage
X-Internal-Token: <internal-token>
```

```json
{"data":{"tenantId":"001","date":"2026-12-18","refundCount":3,"mileageRestoreAmountTotal":"900"}}
```

<a id="api-pay-14" name="api-pay-14"></a>

### 3.8 API-PAY-14 하루 환불 목록

- GET `/internal/payment/daily-refunds` · F-PAY-09 월 대사·환불 대조 자료 제공 · D-PAY-15
- 부르는 서비스 · mileage(Mileage F-MIL-11 환불 복구 대조). API-PAY-13과 같은 조건의 환불 목록입니다. 값은 EV-PAY-02에 담은 값과 같아 mileage는 같은 환불 사유 번호로 빠진 복구를 채웁니다. 완료 시각과 환불 번호의 오름차순입니다.
- 무응답일 때 · API-PAY-13과 같습니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Internal-Service | string | Y | 호출자 | `mileage` |
| header | X-Internal-Token | string | Y | 내부 인증 | 공통 규격 3장 |
| query | tenantId | string | Y | 지자체 번호 | 숫자 3자리 |
| query | date | string | Y | 대상 날짜(KST) | `YYYY-MM-DD` |
| query | cursor | string | N | 이어 받을 위치 | 이전 응답의 `page.nextCursor` |
| query | size | integer | N | 한 번에 받을 건수 | 1~1000, 기본 1000(안) |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data | object[] | N | 환불 목록. 없으면 빈 배열 |
| 200 | data[].refundId | string | N | 환불 번호 |
| 200 | data[].refundReasonId | string | N | 환불 사유 번호 |
| 200 | data[].paymentId | string | N | 원 결제 번호 |
| 200 | data[].paymentItemId | string | N | 원 결제의 항목 번호 |
| 200 | data[].userId | string | N | 회원 번호 |
| 200 | data[].tenantId | string | N | 지자체 번호 |
| 200 | data[].itemType | string | N | 항목 종류 |
| 200 | data[].amount | integer | N | 환불 금액(원) |
| 200 | data[].cardCancelAmount | integer | N | 카드 취소액(원) |
| 200 | data[].mileageRestoreAmount | integer | N | 마일리지 복구액(P). 1 이상 |
| 200 | data[].completedAt | string | N | 환불 완료 시각 |
| 200 | page.nextCursor | string | Y | 다음 위치. 더 없으면 null |
| 200 | page.size | integer | N | 적용한 상한 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | PAY_INVALID_INPUT | 지자체 번호 형식이 틀림, size 범위 밖 | 공통 설계 6.3 |
| 400 | PAY_PERIOD_INVALID | 날짜 형식이 틀림 | 공통 설계 6.3 |
| 400 | PAY_CURSOR_INVALID | 커서가 이 조회 조건의 것이 아님 | 공통 설계 6.3 |

```http
GET /internal/payment/daily-refunds?tenantId=001&date=2026-12-18&size=1000 HTTP/1.1
X-Internal-Service: mileage
X-Internal-Token: <internal-token>
```

```json
{
  "data": [
    {
      "refundId": "0193d4e7-1da0-7fa4-a501-f4c7b1632004",
      "refundReasonId": "0193d4e7-1da0-7fa4-a501-f4c7b1632020",
      "paymentId": "0193d4e7-1da0-7fa4-a501-f4c7b1632001",
      "paymentItemId": "0193d4e7-1da0-7fa4-a501-f4c7b1632003",
      "userId": "0193d4e7-1da0-7fa4-a501-f4c7b1632005",
      "tenantId": "001",
      "itemType": "PASS",
      "amount": 1000,
      "cardCancelAmount": 700,
      "mileageRestoreAmount": 300,
      "completedAt": "2026-12-18T09:00:03+09:00"
    }
  ],
  "page": { "nextCursor": null, "size": 1000 }
}
```

### 3.9 호출하는 상대 API

요청과 응답은 제공 서비스의 API 명세서가 정의합니다. 여기에는 payment가 쓰는 목적과 받은 값을 어떻게 옮기는지만 적습니다. 모든 호출에 `X-Internal-Service: payment`, `X-Internal-Token`, 원 요청의 `X-Request-ID`를 넣습니다.

| 제공 서비스 | 기능 번호와 이름 | 상대 문서 | 쓰는 목적 | 무응답 처리 |
|---|---|---|---|---|
| mileage | API-MIL-11 결제 마일리지 보류<br>POST `/internal/mileage/reservations`<br>F-MIL-07 결제 마일리지 보류 · 확정 · 복구 | [Mileage API 명세서](../mileage/Mileage_API명세서.md) 3.1 | F-PAY-01 결제 승인 요청 3단계. `paymentId`, `requestSeq`, `userId`, `tenantId`, `amount`(사용액, 1P 이상)를 보냄. `Idempotency-Key`는 `{paymentId}:{requestSeq}`. 사용액이 0P면 부르지 않음. 200 `status = HELD`면 4단계로 감 | 응답 대기 3초. 요청 안에서 다시 부르지 않고 결제 대기로 둔 채 `pendingReason = MILEAGE_UNAVAILABLE`로 답함(F-PAY-01 E3). mileage가 이미 보류했더라도 시민이 다시 요청하면 요청 차수를 올려 부르고, 다시 요청하지 않으면 EV-PAY-01의 마지막 차수로 풀림 |
| simulator | [API-SIM-16](../simulator/Simulator_API명세서.md#api-sim-16) 승인<br>POST `/internal/simulator/pg/approvals`<br>F-SIM-12 결제 승인·취소 응답 | [Simulator API 명세서](../simulator/Simulator_API명세서.md) 3.1 | F-PAY-01 결제 승인 요청 4단계. `paymentId`, `amount`(카드 결제액), `mockCard`를 보냄. 멱등 기준은 결제 번호이고 한 결제에 한 번만 보냄 | 응답 대기 10초. 승인 중으로 두고 `status = APPROVING`으로 답함(F-PAY-01 E5). F-PAY-07 미결 결제·환불 확인이 API-SIM-18로 확정 |
| simulator | [API-SIM-17](../simulator/Simulator_API명세서.md#api-sim-17) 부분·전체 취소<br>POST `/internal/simulator/pg/cancellations`<br>F-SIM-12 결제 승인·취소 응답 | [Simulator API 명세서](../simulator/Simulator_API명세서.md) 3.2 | F-PAY-06 결제 환불 4단계, F-PAY-07 미결 결제·환불 확인 3·4단계와 E2의 이상 취소. `refundId`(환불 번호. 이상 취소는 `abnormal_cancel.cancel_id`), `paymentId`, `cancelAmount`(카드 취소액. 이상 취소는 카드 결제액 전부)를 보냄. 멱등 기준은 환불 번호이고 같은 번호에는 늘 같은 결제 번호와 취소액을 보냄 | 응답 대기 10초. 환불을 처리 중으로 두고(F-PAY-06 E3) F-PAY-07이 API-SIM-19로 확정 |
| simulator | [API-SIM-18](../simulator/Simulator_API명세서.md#api-sim-18) 승인 확인<br>GET `/internal/simulator/pg/approvals/{paymentId}`<br>F-SIM-13 거래 조회 응답 | [Simulator API 명세서](../simulator/Simulator_API명세서.md) 3.3 | F-PAY-07 미결 결제·환불 확인 2단계와 E2의 늦은 승인 재조회 | 확인 횟수를 늘리고 다음 확인 시각에 다시 조회(F-PAY-07 E3). 10회나 20분을 넘으면 EV-COM-01을 한 번 보내고 계속 확인(E1) |
| simulator | [API-SIM-19](../simulator/Simulator_API명세서.md#api-sim-19) 취소 확인<br>GET `/internal/simulator/pg/cancellations/{refundId}`<br>F-SIM-13 거래 조회 응답 | [Simulator API 명세서](../simulator/Simulator_API명세서.md) 3.4 | F-PAY-07 미결 결제·환불 확인 4단계와 E2의 이상 취소 확인 | 위와 같음 |

mileage와 결제 시뮬레이터 호출은 시민의 승인 요청(API-PAY-01)과 payment의 별도 작업에서만 일어납니다. 다른 서비스가 부른 내부 API 안에서는 부르지 않습니다.

**API-MIL-11의 응답을 옮기는 방법**

mileage는 거절을 409의 오류 코드로 답합니다. payment는 어느 경우에도 결제 시뮬레이터 승인으로 가지 않고 아래처럼 답합니다.

| mileage 응답 | payment의 처리 | API-PAY-01 응답 |
|---|---|---|
| 200 `status = HELD` | 4단계로 진행 | 승인 결과 |
| 409 `MIL_BALANCE_INSUFFICIENT` | 결제 대기로 둠(F-PAY-01 E2) | 200 `status = PENDING`, `pendingReason = MILEAGE_INSUFFICIENT` |
| 409 `MIL_USER_WITHDRAWN` | 결제 대기로 둠. 탈퇴한 이용자는 쓸 마일리지가 없으므로 잔액 부족과 같게 다룸 | 200 `status = PENDING`, `pendingReason = MILEAGE_INSUFFICIENT` |
| 409 `MIL_PAYMENT_CLOSED` | 결제가 이미 끝난 것(다른 요청이나 만료가 먼저 처리). 결제를 다시 읽음 | 200 현재 상태(A2) |
| 409 `MIL_HOLD_SEQ_STALE` | 같은 결제의 더 나중 차수가 먼저 반영된 것. 이 요청은 버리고 결제를 다시 읽음 | 200 현재 상태(A2). 결제 대기면 `pendingReason` 없이 그대로 |
| 409 `MIL_HOLD_CONFLICT`, 400 `MIL_INVALID_REQUEST`·`MIL_IDEMPOTENCY_KEY_MISMATCH` | payment가 같은 차수에 다른 값을 보낸 것이라 정상이면 생기지 않음. 결제 대기로 두고 오류로 기록 | 200 `status = PENDING`, `pendingReason = MILEAGE_UNAVAILABLE`. 다시 요청하면 새 차수로 부름 |
| 무응답, 5xx | 결제 대기로 둠(F-PAY-01 E3) | 200 `status = PENDING`, `pendingReason = MILEAGE_UNAVAILABLE` |

**API-SIM-16~19의 응답을 옮기는 방법**

결제 시뮬레이터는 업무 결과를 200의 `result`로 답합니다. '거래 없음'과 '취소 기록 없음'도 404가 아니라 200의 `NOT_FOUND`입니다. payment는 404·5xx를 거래 없음으로 보지 않고 무응답과 같게 다룹니다.

| API | simulator 응답 | payment가 저장하는 값 | 근거 |
|---|---|---|---|
| API-SIM-16 | 200 `result = APPROVED` | 결제 `status = SUCCEEDED`, EV-PAY-01 | F-PAY-01 5단계 |
| API-SIM-16 | 200 `result = DECLINED` | 결제 `status = FAILED`, `fail_reason = DECLINED`, EV-PAY-01 | F-PAY-01 E4 |
| API-SIM-16 | 409 `SIM_PAYMENT_MISMATCH`, 400 `SIM_INVALID_REQUEST` | 정상이면 생기지 않음. 결과를 모르는 것으로 보고 승인 중으로 둔 채 API-SIM-18로 확정. 처음 거래의 결과를 따름 | F-PAY-01 E5, R-PAY-03 |
| API-SIM-17 | 200 `result = CANCELED` | 환불 `status = COMPLETED`, EV-PAY-02. 이상 취소면 `result = CANCELED` | F-PAY-06 5단계, F-PAY-07 E2 |
| API-SIM-17 | 200 `result = CANCEL_DECLINED` | 환불 `status = FAILED`, `fail_reason = CANCEL_DECLINED`, `decline_reason`에 `declineReason`(`NOT_APPROVED`·`OVER_AMOUNT`·`ANOMALY`)을 그대로 저장, EV-PAY-03. 이상 취소면 `result = REJECTED`와 `decline_reason` | F-PAY-06 E2, D-PAY-16·21 |
| API-SIM-17 | 409 `SIM_CANCEL_MISMATCH`, 400 `SIM_INVALID_REQUEST` | 정상이면 생기지 않음. 처리 중으로 둔 채 API-SIM-19로 확정 | F-PAY-06 E3 |
| API-SIM-18 | 200 `result = APPROVED` | 승인 중이면 `SUCCEEDED`. 성공이 아닌 종료 결제면 이상 취소 생성 | F-PAY-07 2단계·E2 |
| API-SIM-18 | 200 `result = DECLINED` | 승인 중이면 `FAILED`, `fail_reason = DECLINED` | F-PAY-07 2단계 |
| API-SIM-18 | 200 `result = NOT_FOUND` | 승인 요청 뒤 1분이 지났으면 `FAILED`, `fail_reason = NO_TRANSACTION`, 10분(안) 뒤 한 번 더 조회. 지나지 않았으면 다음 확인 시각에 다시 | R-PAY-03, F-PAY-07 2단계 |
| API-SIM-19 | 200 `result = CANCELED` / `CANCEL_DECLINED` | API-SIM-17과 같음 | F-PAY-07 4단계 |
| API-SIM-19 | 200 `result = NOT_FOUND` | 취소 요청 뒤 1분이 지났으면 같은 번호로 API-SIM-17을 다시 요청. 지나지 않았으면 다음 확인 시각에 다시 | R-PAY-03, F-PAY-07 4단계 |
| 전체 | 무응답(simulator가 15초 뒤 본문 없는 503으로 닫음, Simulator D-SIM-35), 5xx | 상태를 그대로 두고 확인 횟수를 늘려 다음 확인 시각에 다시 | F-PAY-07 E3 |

<a id="api-pay-15" name="api-pay-15"></a>

### 3.10 API-PAY-15 기존 서비스 결제 저장

- POST `/internal/payment/migrated-payments` · F-PAY-10 기존 서비스 결제 저장 · D-PAY-26·27·28·29
- 부르는 서비스 · 지역 integration. 회원이 모두타 계정에 연결된 뒤 기존 서비스의 결제를 한 건씩 보냅니다. 기존 서비스에서 완료된 결제만 보내고 결제 상태는 보내지 않습니다. payment는 저장만 하고 이벤트를 보내지 않습니다.
- 보내지 않는 결제 · 기능명세서 F-PAY-10의 받는 범위를 따릅니다. 환불했지만 환불 시각이나 환불 금액을 모르는 결제도 보내지 않습니다. 환불 정보만 빼고 보내면 payment는 환불한 결제인지 알 수 없어 `SAVED`로 답하고, 나중에 환불 정보를 넣어 다시 보내도 409라 고칠 수 없습니다.
- 멱등 키는 반영 요청 번호입니다(`uq_migpay_request`). 원본(`legacyOrgId`, `sourceSystemId`, `legacyPaymentId`)으로도 중복을 막습니다(`uq_migpay_origin`). 지자체 번호는 원본에 넣지 않습니다. 운영 종료한 지자체가 다시 참여하면 새 지자체 번호를 받기 때문입니다(D-PAY-27). 결과는 200 응답의 `outcome`으로 답하고, 위에서부터 처음 맞는 줄을 씁니다. 내용은 반영 요청 번호, 지자체 번호, 회원 번호, `methodType`을 뺀 모든 값입니다(ERD 3.6 `content_hash`).

| 순서 | 경우 | 답 |
|---|---|---|
| 1 | 같은 반영 요청 번호가 있고 지자체 번호, 회원 번호, 내용이 같음 | 처음 결과 그대로 `SAVED` |
| 2 | 같은 반영 요청 번호가 있고 지자체 번호, 회원 번호, 내용 중 하나라도 다름 | 409 `PAY_MIGRATED_PAYMENT_CONFLICT` |
| 3 | 같은 원본이 있고 회원 번호와 내용이 같음. 지자체 번호와 `methodType`은 달라도 됨 | `LINKED`. 처음 건의 결제 번호, 반영 요청 번호, 저장한 값. 새 번호는 저장하지 않음 |
| 4 | 같은 원본이 있고 내용이 다름 | 409 `PAY_MIGRATED_PAYMENT_CONFLICT` |
| 5 | 같은 원본이 있고 내용은 같은데 회원 번호가 다름 | `REJECTED`, `rejectReason = USER_MISMATCH`. 저장하지 않음. 처음 건의 번호와 값은 답하지 않음 |
| 6 | 처음 온 결제인데 결제 시각과 환불 시각 중 늦은 때부터 5년이 지남 | `REJECTED`, `rejectReason = RETENTION_EXPIRED`. 저장하지 않음 |
| 7 | 처음 온 결제 | 저장하고 `SAVED` |

- 무응답일 때 · integration은 같은 반영 요청 번호와 같은 내용으로 다시 부릅니다. 이미 저장했으면 보관 기간이 지났어도 그 건을 지우기 전까지는 처음 결과를 답합니다. 다시 보내지 않아야 할 때(운영 종료 뒤, 보관 기간이 지난 뒤)는 API-PAY-16으로 확인합니다.
- 탈퇴가 확정된 회원의 결제가 늦게 와도 저장합니다. payment는 탈퇴 확정을 받지 않습니다(D-PAY-10·28).

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Internal-Service | string | Y | 호출자 | `integration` |
| header | X-Internal-Token | string | Y | 내부 인증 | 공통 규격 3장 |
| header | X-Tenant-ID | string | Y | 호출한 지역의 지자체 번호 | 숫자 3자리. 빠뜨리면 401 |
| header | Idempotency-Key | string | Y | 반영 요청 번호 | 본문의 `reflectRequestId`와 같음 |
| body | reflectRequestId | string | Y | 반영 요청 번호 | integration이 발급, UUIDv7 |
| body | userId | string | Y | 모두타 회원 번호 | 40자 이하 |
| body | tenantId | string | Y | 지자체 번호 | `X-Tenant-ID`와 같음 |
| body | legacyOrgId | string | Y | 기존 기관 식별값. API-MIL-12의 `legacyOrgId`와 같은 값 | 영문 대문자·숫자·밑줄 1~40자 |
| body | sourceSystemId | string | Y | 기존 시스템 식별값. API-BIL-24의 `sourceSystemId`와 같은 값 | 영문 대문자·숫자·밑줄 1~40자 |
| body | legacyPaymentId | string | Y | 기존 결제 번호 | 1~80자 |
| body | sourcePassId | string | N(안) | 기존 이용권 번호 | 1~80자 |
| body | productName | string | Y | 상품 이름 | 1~100자 |
| body | amount | integer | Y | 실제로 낸 금액(원) | 1 이상 |
| body | closedAt | string | Y | 결제 시각 | ISO 8601. `closedAtPrecision`이 `DATE`면 한국 시간 0시 |
| body | closedAtPrecision | string | Y | 결제 시각의 정밀도 | SECOND 또는 DATE |
| body | legacyMethod | string | Y | 지자체가 적은 결제 수단 | 1~40자 |
| body | methodType | string | Y | 기존 결제 수단의 공통 분류. 내용 비교에 쓰지 않음 | 영문 대문자·숫자·밑줄 1~20자. 값 목록은 미정(7장) |
| body | refundCompletedAt | string | 조건부 | 환불 시각 | 환불한 결제면 필수. 아래 두 값과 함께 있거나 함께 없음. 결제 시각보다 빠르지 않음. 둘 중 하나라도 정밀도가 `DATE`면 한국 날짜로 비교하고 같은 날은 받음 |
| body | refundCompletedAtPrecision | string | 조건부(안) | 환불 시각의 정밀도 | SECOND 또는 DATE. `DATE`면 `refundCompletedAt`은 한국 시간 0시 |
| body | refundAmount | integer | 조건부 | 환불 금액(원) | 1 이상 `amount` 이하 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.reflectRequestId | string | N | 요청한 반영 요청 번호 |
| 200 | data.outcome | string | N | `SAVED`, `LINKED`, `REJECTED` |
| 200 | data.rejectReason | string | Y | 최종 거절 사유. `RETENTION_EXPIRED` 보관 기간이 지남, `USER_MISMATCH` 같은 결제를 다른 회원 번호로 이미 저장함. `REJECTED`만 |
| 200 | data.paymentId | string | Y | 결제 번호. `LINKED`면 처음 저장한 건의 번호. `REJECTED`면 null |
| 200 | data.firstReflectRequestId | string | Y | 처음 저장한 건의 반영 요청 번호. `LINKED`만 |
| 200 | data.saved | object | Y | 저장한 값. `REJECTED`면 null |
| 200 | data.saved.* | — | — | 요청 본문에서 `reflectRequestId`를 뺀 모든 필드. 받지 않은 값은 null. `LINKED`면 처음 건의 값이라 `tenantId`는 처음 저장한 지자체 번호이고, 다시 참여한 지자체에서는 요청한 번호와 다를 수 있음. `methodType`도 처음 저장한 값이라 요청과 다를 수 있음 |
| 200 | data.saved.savedAt | string | N | 저장한 시각 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | PAY_INVALID_INPUT | 필수값이 없거나 형식이 틀림, 정밀도가 `DATE`인데 한국 시간 0시가 아님, 환불의 세 값이 일부만 있음, 환불 금액이 결제 금액보다 큼, 환불 시각이 결제 시각보다 빠름 | F-PAY-10 기본 흐름 1 |
| 400 | PAY_IDEMPOTENCY_KEY_MISMATCH | `Idempotency-Key`가 없거나 `reflectRequestId`와 다름 | 공통 규격 3.2 |
| 403 | PAY_TENANT_MISMATCH | `tenantId`가 `X-Tenant-ID`와 다름 | F-PAY-10 E1 |
| 409 | PAY_MIGRATED_PAYMENT_CONFLICT | 같은 반영 요청 번호이거나 같은 원본인데 내용이 다름. 같은 반영 요청 번호가 다른 지자체나 다른 회원 번호로 옴. 저장한 건은 바꾸지 않음 | F-PAY-10 E2 |
| 200 | — | 처음 온 결제인데 보관 기간이 지남. `outcome = REJECTED` | F-PAY-10 E3 |
| 200 | — | 같은 원본이고 내용도 같은데 회원 번호가 다름. `outcome = REJECTED` | F-PAY-10 E4 |

```http
POST /internal/payment/migrated-payments HTTP/1.1
X-Internal-Service: integration
X-Internal-Token: <internal-token>
X-Tenant-ID: 001
Idempotency-Key: 0193d4e7-1da0-7fa4-a501-f4c7b1632701
Content-Type: application/json

{
  "reflectRequestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632701",
  "userId": "0193d4e7-1da0-7fa4-a501-f4c7b1632005",
  "tenantId": "001",
  "legacyOrgId": "ORG_0001",
  "sourceSystemId": "SYS_0001",
  "legacyPaymentId": "701572",
  "sourcePassId": "T00001572",
  "productName": "정기권 365일(2시간)",
  "amount": 40000,
  "closedAt": "2026-04-24T02:05:15+09:00",
  "closedAtPrecision": "SECOND",
  "legacyMethod": "CARD",
  "methodType": "CARD",
  "refundCompletedAt": "2026-05-02T00:00:00+09:00",
  "refundCompletedAtPrecision": "DATE",
  "refundAmount": 10000
}
```

```json
{
  "data": {
    "reflectRequestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632701",
    "outcome": "SAVED",
    "rejectReason": null,
    "paymentId": "0193d4e7-1da0-7fa4-a501-f4c7b1632703",
    "firstReflectRequestId": null,
    "saved": {
      "userId": "0193d4e7-1da0-7fa4-a501-f4c7b1632005",
      "tenantId": "001",
      "legacyOrgId": "ORG_0001",
      "sourceSystemId": "SYS_0001",
      "legacyPaymentId": "701572",
      "sourcePassId": "T00001572",
      "productName": "정기권 365일(2시간)",
      "amount": 40000,
      "closedAt": "2026-04-24T02:05:15+09:00",
      "closedAtPrecision": "SECOND",
      "legacyMethod": "CARD",
      "methodType": "CARD",
      "refundCompletedAt": "2026-05-02T00:00:00+09:00",
      "refundCompletedAtPrecision": "DATE",
      "refundAmount": 10000,
      "savedAt": "2026-12-19T02:00:00+09:00"
    }
  }
}
```

같은 원본이 다른 반영 요청 번호(`…2702`)로 오면 `outcome`은 `LINKED`, `paymentId`와 `saved`는 위와 같고 `firstReflectRequestId`는 `…2701`입니다. 다시 참여해 지자체 번호가 `015`로 바뀐 지역이 보내도 같고, `saved.tenantId`는 처음 저장한 `001`입니다. 보관 기간이 지난 결제의 응답은 아래와 같습니다. 회원 번호가 다른 결제의 응답도 `rejectReason`이 `USER_MISMATCH`인 것만 다릅니다.

```json
{
  "data": {
    "reflectRequestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632704",
    "outcome": "REJECTED",
    "rejectReason": "RETENTION_EXPIRED",
    "paymentId": null,
    "firstReflectRequestId": null,
    "saved": null
  }
}
```

<a id="api-pay-16" name="api-pay-16"></a>

### 3.11 API-PAY-16 기존 서비스 결제 저장 결과 조회

- POST `/internal/payment/migrated-payments/result-queries` · F-PAY-10 기존 서비스 결제 저장(저장 결과 조회) · D-PAY-27·28·30
- 부르는 서비스 · 지역 integration, 중앙 tenant. integration은 보관 기한이 지난 뒤 다시 보내기 전에 먼저 확인할 때(Integration D-ITG-58)와, 운영 종료 뒤 다시 보내지 않고 확인만 할 때 씁니다. tenant는 철거 전 확인(Tenant F-TNT-12 정리 확인)에서 integration이 미확정으로 넘긴 반영 요청 번호를 직접 다시 물어 마지막 결과를 증빙으로 남깁니다. 응답은 두 호출자에게 같고, 미확정 건을 넘겨받는 인수 API는 따로 없습니다(D-PAY-30). 아무것도 저장하지 않고 회원 자료를 받지 않습니다. 번호 목록이 길어 POST로 받습니다.
- 철거 뒤의 조회 · payment는 중앙 서비스이고 조회할 때 지자체 상태를 확인하지 않으므로, 지역을 철거한 뒤에도 tenant가 조회할 수 있습니다. 이때도 `X-Tenant-ID`와 본문의 `tenantId`는 원래 지자체 번호입니다. 보관 기간 5년이 지나 지운 건은 `NONE`으로 답합니다.
- `NONE`은 조회한 때에 이 지자체의 그 번호로 저장된 것이 없다는 뜻입니다. API-PAY-15가 `LINKED`나 `REJECTED`로 답한 번호, 다른 지자체의 번호, 보관 기간이 끝나 지운 건도 `NONE`입니다. `LINKED`로 답을 받은 건은 응답의 `firstReflectRequestId`로 묻습니다. 다만 응답의 `saved.tenantId`가 요청한 지자체 번호와 다르면 처음 건이 다른 지자체의 것이라 이 번호로 물어도 `NONE`입니다. 이때는 다시 조회하지 않고 `LINKED` 응답을 받은 때에 결과를 확정합니다(D-PAY-27). 먼저 보낸 요청이 조회한 뒤에 저장될 수도 있습니다. 보관 기간이 지난 결제는 늦게 도착해도 거절되므로 `NONE`을 미확정으로 남기지 않고 마감할 수 있습니다. 다만 보관 기간이 끝나고 하루(안)가 지난 뒤에 조회한 `NONE`만 마감합니다. 기간이 끝나기 직전에 확인을 통과한 요청이 조금 늦게 저장될 수 있기 때문입니다(D-PAY-28).
- 무응답일 때 · 같은 조회를 다시 부릅니다. payment에 남는 것이 없습니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Internal-Service | string | Y | 호출자 | `integration`, `tenant` |
| header | X-Internal-Token | string | Y | 내부 인증 | 공통 규격 3장 |
| header | X-Tenant-ID | string | Y | 확인할 지자체 번호. integration은 자기 지역, tenant는 원래 지자체 번호(철거 뒤에도 같음) | 숫자 3자리. integration이 빠뜨리면 401, tenant가 빠뜨리면 400 |
| body | tenantId | string | Y | 지자체 번호 | `X-Tenant-ID`와 같음 |
| body | reflectRequestIds | string[] | Y | 반영 요청 번호 목록 | 1~100개(안), 중복 없음 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.items | object[] | N | 물어본 번호마다 한 줄. 요청한 순서 |
| 200 | data.items[].reflectRequestId | string | N | 물어본 반영 요청 번호 |
| 200 | data.items[].outcome | string | N | `SAVED` 또는 `NONE` |
| 200 | data.items[].paymentId | string | Y | 결제 번호. `SAVED`만 |
| 200 | data.items[].saved | object | Y | 저장한 값(API-PAY-15의 `saved`). `SAVED`만 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | PAY_INVALID_INPUT | 형식이 틀림, 목록이 비어 있음, 번호가 겹침, tenant의 요청에 `X-Tenant-ID`가 없음(D-PAY-30) | 공통 설계 6.3 |
| 400 | PAY_TOO_MANY_IDS | 100개(안)를 넘음 | F-PAY-10 제공 범위 |
| 403 | PAY_TENANT_MISMATCH | `tenantId`가 `X-Tenant-ID`와 다름 | F-PAY-10 E1 |

```http
POST /internal/payment/migrated-payments/result-queries HTTP/1.1
X-Internal-Service: integration
X-Internal-Token: <internal-token>
X-Tenant-ID: 001
Content-Type: application/json

{"tenantId":"001","reflectRequestIds":["0193d4e7-1da0-7fa4-a501-f4c7b1632701","0193d4e7-1da0-7fa4-a501-f4c7b1632704"]}
```

```json
{
  "data": {
    "items": [
      {
        "reflectRequestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632701",
        "outcome": "SAVED",
        "paymentId": "0193d4e7-1da0-7fa4-a501-f4c7b1632703",
        "saved": {
          "userId": "0193d4e7-1da0-7fa4-a501-f4c7b1632005",
          "tenantId": "001",
          "legacyOrgId": "ORG_0001",
          "sourceSystemId": "SYS_0001",
          "legacyPaymentId": "701572",
          "sourcePassId": "T00001572",
          "productName": "정기권 365일(2시간)",
          "amount": 40000,
          "closedAt": "2026-04-24T02:05:15+09:00",
          "closedAtPrecision": "SECOND",
          "legacyMethod": "CARD",
          "methodType": "CARD",
          "refundCompletedAt": "2026-05-02T00:00:00+09:00",
          "refundCompletedAtPrecision": "DATE",
          "refundAmount": 10000,
          "savedAt": "2026-12-19T02:00:00+09:00"
        }
      },
      {
        "reflectRequestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632704",
        "outcome": "NONE",
        "paymentId": null,
        "saved": null
      }
    ]
  }
}
```

## 4. 보내는 이벤트

공통 규격 4.2의 봉투를 씁니다. 봉투의 `tenantId`는 그 결제의 지자체 번호입니다. 모두 상태 변경과 같은 트랜잭션에서 아웃박스에 넣고(ERD 5장), 재전송은 처음의 `eventId`와 본문을 그대로 씁니다. 필드는 추가만 합니다. 메시지 키는 결제 번호라 한 결제의 종료와 환불 이벤트가 같은 파티션에 들어갑니다(부록 B.2).

<a id="ev-pay-01" name="ev-pay-01"></a>

### 4.1 EV-PAY-01 결제 종료

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `central.payment.payment-closed` | paymentId | 1 | F-PAY-01 결제 승인 요청 5단계·A1·E4, F-PAY-02 결제 화면 취소 2단계, F-PAY-07 미결 결제·환불 확인 1·2단계 | billing, mileage, settlement |

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| paymentId | string | Y | 결제 번호. 받는 쪽의 중복 판별 번호 |
| sourceType | string | Y | 원 업무 종류. PASS_PURCHASE 또는 ARREARS_PAYMENT |
| sourceId | string | Y | 원 업무 번호 |
| userId | string | Y | 회원 번호 |
| tenantId | string | Y | 지자체 번호 |
| status | string | Y | 결과. SUCCEEDED / FAILED / CANCELED / EXPIRED |
| closedAt | string | Y | 종료 시각. settlement가 정산월을 정하는 기준 |
| items | object[] | Y | 결제 항목. 저장한 순서 |
| items[].paymentItemId | string | Y | 항목 번호 |
| items[].itemType | string | Y | 항목 종류. PASS 또는 ARREARS |
| items[].sourceItemId | string | Y | 원 업무 항목 번호 |
| items[].amount | integer | Y | 항목 금액(원) |
| items[].cardAmount | integer | N | 항목의 카드 결제액(원). 성공이면 꼭 있음. 나누기 전에 끝난 결제(사용자 취소, 만료)는 null |
| items[].mileageAmount | integer | N | 항목의 마일리지 사용액(P). 위와 같음. 성공이면 `cardAmount + mileageAmount = amount` |
| mileageLastSeq | integer | N | 마일리지 마지막 차수. 그 결제가 받은 마지막 승인 요청의 요청 차수. mileage에 보류를 한 번도 요청하지 않은 결제는 null(D-PAY-18) |

- 결제 하나에 한 번만 보냅니다. 종료된 결제는 상태가 바뀌지 않으므로 순서를 비교할 버전이 없습니다. 받는 쪽은 결제 번호로 중복을 거릅니다.
- mileage는 `mileageLastSeq`의 보류를 성공이면 사용 확정, 아니면 해제하고 앞 차수의 보류는 풉니다. 마지막 요청의 사용액이 0P여도 그 차수를 담습니다(D-PAY-12).
- 이상 취소는 이 이벤트를 다시 보내지 않습니다(D-PAY-04).

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1632030",
  "eventType": "EV-PAY-01",
  "schemaVersion": 1,
  "occurredAt": "2026-12-01T10:01:12+09:00",
  "tenantId": "001",
  "payload": {
    "paymentId": "0193d4e7-1da0-7fa4-a501-f4c7b1632001",
    "sourceType": "PASS_PURCHASE",
    "sourceId": "0193d4e7-1da0-7fa4-a501-f4c7b1632002",
    "userId": "0193d4e7-1da0-7fa4-a501-f4c7b1632005",
    "tenantId": "001",
    "status": "SUCCEEDED",
    "closedAt": "2026-12-01T10:01:12+09:00",
    "items": [
      {
        "paymentItemId": "0193d4e7-1da0-7fa4-a501-f4c7b1632003",
        "itemType": "PASS",
        "sourceItemId": "0193d4e7-1da0-7fa4-a501-f4c7b1632002",
        "amount": 3000,
        "cardAmount": 2100,
        "mileageAmount": 900
      }
    ],
    "mileageLastSeq": 1
  }
}
```

<a id="ev-pay-02" name="ev-pay-02"></a>

### 4.2 EV-PAY-02 환불 완료

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `central.payment.refund-completed` | paymentId | 1 | F-PAY-06 결제 환불 5단계·A1, F-PAY-07 미결 결제·환불 확인 4단계 | billing, mileage, settlement |

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| refundId | string | Y | 환불 번호. 받는 쪽의 중복 판별 번호 |
| refundReasonId | string | Y | 환불 사유 번호. 80자 이하(Billing D-BIL-49). 환불 번호와 일대일이라 이 값으로 걸러도 결과가 같음 |
| paymentId | string | Y | 원 결제 번호 |
| paymentItemId | string | Y | 원 결제의 항목 번호 |
| userId | string | Y | 회원 번호 |
| tenantId | string | Y | 지자체 번호 |
| itemType | string | Y | 항목 종류. PASS 또는 ARREARS |
| amount | integer | Y | 환불 금액(원). 1 이상 |
| cardCancelAmount | integer | Y | 카드 취소액(원). 0 이상 |
| mileageRestoreAmount | integer | Y | 마일리지 복구액(P). 0 이상. `cardCancelAmount + mileageRestoreAmount = amount` |
| completedAt | string | Y | 완료 시각. 카드 취소가 확정된 시각(카드 취소액이 0원이면 접수 시각). settlement가 차감할 달, mileage가 대조할 날짜의 기준(D-PAY-03) |

환불 하나에 한 번만 보냅니다. 이상 취소는 환불이 아니라 이 이벤트를 보내지 않습니다.

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1632031",
  "eventType": "EV-PAY-02",
  "schemaVersion": 1,
  "occurredAt": "2026-12-05T09:00:03+09:00",
  "tenantId": "001",
  "payload": {
    "refundId": "0193d4e7-1da0-7fa4-a501-f4c7b1632004",
    "refundReasonId": "0193d4e7-1da0-7fa4-a501-f4c7b1632020",
    "paymentId": "0193d4e7-1da0-7fa4-a501-f4c7b1632001",
    "paymentItemId": "0193d4e7-1da0-7fa4-a501-f4c7b1632003",
    "userId": "0193d4e7-1da0-7fa4-a501-f4c7b1632005",
    "tenantId": "001",
    "itemType": "PASS",
    "amount": 1000,
    "cardCancelAmount": 700,
    "mileageRestoreAmount": 300,
    "completedAt": "2026-12-05T09:00:03+09:00"
  }
}
```

<a id="ev-pay-03" name="ev-pay-03"></a>

### 4.3 EV-PAY-03 환불 실패

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `central.payment.refund-failed` | paymentId | 1 | F-PAY-06 결제 환불 E2, F-PAY-07 미결 결제·환불 확인 4단계 | billing |

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| refundId | string | Y | 환불 번호. 받는 쪽의 중복 판별 번호 |
| refundReasonId | string | Y | 환불 사유 번호 |
| paymentId | string | Y | 원 결제 번호 |
| paymentItemId | string | Y | 원 결제의 항목 번호 |
| failReason | string | Y | 사유. CANCEL_DECLINED(결제 시뮬레이터가 취소를 거절) |
| declineReason | string | N | 취소 거절 사유. NOT_APPROVED 승인되지 않았거나 기록이 없는 결제, OVER_AMOUNT 취소 누계가 승인액을 넘음, ANOMALY 취소 거절 재현. 결제 시뮬레이터가 주지 않았으면 null. billing이 수동 확인 화면에 보여 줌(D-PAY-21) |

실패로 바꿀 때 같은 트랜잭션에서 항목의 환불 누계에서 이 환불의 금액을 뺍니다(D-PAY-17). 실패한 환불 번호와 환불 사유 번호는 다시 쓰지 않습니다.

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1632032",
  "eventType": "EV-PAY-03",
  "schemaVersion": 1,
  "occurredAt": "2026-12-05T09:00:03+09:00",
  "tenantId": "001",
  "payload": {
    "refundId": "0193d4e7-1da0-7fa4-a501-f4c7b1632004",
    "refundReasonId": "0193d4e7-1da0-7fa4-a501-f4c7b1632020",
    "paymentId": "0193d4e7-1da0-7fa4-a501-f4c7b1632001",
    "paymentItemId": "0193d4e7-1da0-7fa4-a501-f4c7b1632003",
    "failReason": "CANCEL_DECLINED",
    "declineReason": "ANOMALY"
  }
}
```

<a id="ev-com-01" name="ev-com-01"></a>

### 4.4 EV-COM-01 운영 경보 요청

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `central.payment.ops-alert-requested` | paymentId | 1 | F-PAY-07 미결 결제·환불 확인 E1·E2 | notification(ROOT 운영 채널) |

항목 이름은 [Integration API 명세서](../integration/Integration_API명세서.md) 4.2의 EV-COM-01과 같게 썼습니다(공통 설계 10.3의 여덟 항목). notification은 이 payload를 그대로 읽습니다([Notification API 명세서](../notification/Notification_API명세서.md) 5.4). `target` `ROOT`는 운영 채널로, 업무값을 이은 `causeId`는 200자 이하(안)로 받고 메시지 키는 쓰지 않습니다.

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| alertType | string | Y | 경보 종류. 아래 표의 다섯 값 |
| target | string | Y | `ROOT` |
| occurredAt | string | Y | 조건을 확인한 시각 |
| validUntil | string | Y | 발송 유효 시각. `occurredAt` + 24시간(안) |
| priority | string | Y | `URGENT` |
| causeId | string | Y | 원인 번호. `{alertType}:{businessId}`, 80자 이하. 같은 값은 한 번만 보냄 |
| businessId | string | Y | 업무 번호. 경보 종류에 따라 결제 번호 또는 환불 번호 |
| params | object | Y | 본문 표시용 값 |
| params.paymentId | string | Y | 결제 번호 |
| params.refundId | string | N | 환불 번호. 환불 미결일 때만 |
| params.amount | integer | Y | 대상 금액(원). 결제면 카드 결제액, 환불이면 카드 취소액, 이상 취소면 취소할 승인액 |
| params.checkCount | integer | N | 확인 횟수. 미결 경보일 때만 |
| params.declineReason | string | N | 취소 거절 사유. `PAY_ABNORMAL_CANCEL_REJECTED`일 때만. NOT_APPROVED, OVER_AMOUNT, ANOMALY(D-PAY-21) |

| alertType | 보내는 때 | businessId | 한 번만 보내는 기준 | 근거 |
|---|---|---|---|---|
| PAY_PAYMENT_UNRESOLVED | 승인 중 결제의 확인이 10회를 넘거나 승인을 요청한 뒤 20분이 지남. 거래 없음으로 끝낸 결제의 재조회가 응답을 받지 못한 채 10회를 넘거나 재조회를 시작한 뒤 20분이 지난 때도 같음(D-PAY-25) | 결제 번호 | `payment.ops_alerted_at` | F-PAY-07 E1, D-PAY-13 |
| PAY_REFUND_UNRESOLVED | 처리 중 환불의 확인이 10회를 넘거나 접수한 뒤 20분이 지남 | 환불 번호 | `refund.ops_alerted_at` | F-PAY-07 E1, D-PAY-13 |
| PAY_ABNORMAL_CANCEL_UNRESOLVED | 결과를 모르는 이상 취소의 확인이 10회를 넘거나 발견한 뒤 20분이 지남 | 결제 번호 | `abnormal_cancel.ops_alerted_at` | F-PAY-07 E1, D-PAY-20 |
| PAY_ABNORMAL_CANCELED | 끝난 결제의 늦은 승인을 전체 취소함. 취소 결과를 확정한 때 | 결제 번호 | `abnormal_cancel.result`를 CANCELED로 바꾼 갱신 | F-PAY-07 E2, D-PAY-04·22 |
| PAY_ABNORMAL_CANCEL_REJECTED | 이상 취소가 거절됨. 다시 요청하지 않고 ROOT가 시스템 밖에서 처리 | 결제 번호 | `abnormal_cancel.result`를 REJECTED로 바꾼 갱신 | F-PAY-07 E2, D-PAY-16·22 |

- 종류가 다르면 따로 보냅니다. 미결 경보를 보낸 뒤에도 확인은 간격을 늘려 계속합니다.
- 이상 취소의 경보는 늦은 승인을 발견해 기록한 때가 아니라 취소 결과를 확정한 갱신(취소됨 / 거절)에서 한 번 보냅니다(D-PAY-22).
- 이 경보로 시민 알림이나 개인 알림함을 만들지 않습니다. 이상 취소는 시민에게 안내하지 않습니다(D-PAY-04).

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1632033",
  "eventType": "EV-COM-01",
  "schemaVersion": 1,
  "occurredAt": "2026-12-19T10:20:00+09:00",
  "tenantId": "001",
  "payload": {
    "alertType": "PAY_PAYMENT_UNRESOLVED",
    "target": "ROOT",
    "occurredAt": "2026-12-19T10:20:00+09:00",
    "validUntil": "2026-12-20T10:20:00+09:00",
    "priority": "URGENT",
    "causeId": "PAY_PAYMENT_UNRESOLVED:0193d4e7-1da0-7fa4-a501-f4c7b1632001",
    "businessId": "0193d4e7-1da0-7fa4-a501-f4c7b1632001",
    "params": {
      "paymentId": "0193d4e7-1da0-7fa4-a501-f4c7b1632001",
      "amount": 3000,
      "checkCount": 11
    }
  }
}
```

## 5. 받는 이벤트

받는 이벤트는 없습니다(0.6). 컨슈머 그룹을 두지 않습니다.

| 이벤트·원본 링크 | 발행 서비스 | 사용하는 필드 | 중복·순서 판정 | 처리 기능·누락 복구 |
|---|---|---|---|---|
| 없음 | — | — | — | — |

- 지자체 상태 변경(EV-TNT-02)을 받지 않습니다. 결제를 만들지는 billing이 판단합니다(R-PAY-06).
- 탈퇴 확정(EV-ACC-04)을 받지 않습니다. 결제·환불 기록은 법정 보관 5년 동안 회원 번호로 둡니다(D-PAY-10).

## 6. 오류 코드 전체

HTTP 오류로 답하는 코드입니다. 정상 응답의 값으로 답하는 예외는 표 아래에 따로 적었습니다.

| 코드 | HTTP | 시민·호출자 안내 | API·예외 | 재시도 |
|---|---|---|---|---|
| PAY_INVALID_INPUT | 400 | 입력 값을 확인해 주세요. | 전체 · 공통 설계 6.3 | 고쳐서 다시 |
| PAY_MILEAGE_EXCEEDS_AMOUNT | 400 | 마일리지 사용액이 결제 금액보다 큽니다. | API-PAY-01 · F-PAY-01 E1 | 사용액을 고쳐 다시 |
| PAY_MOCK_CARD_REQUIRED | 400 | 결제할 카드를 골라 주세요. | API-PAY-01 · F-PAY-01 입력 | 모의 카드를 넣어 다시 |
| PAY_PERIOD_INVALID | 400 | 조회 기간을 확인해 주세요. | API-PAY-03·04·05·10~14 · F-PAY-03·04 입력 | 고쳐서 다시 |
| PAY_CURSOR_INVALID | 400 | 처음부터 다시 조회해 주세요. | API-PAY-03·04·05·12·14 · 공통 설계 6.3 | 커서 없이 첫 페이지부터 |
| PAY_TOO_MANY_IDS | 400 | 한 번에 조회할 수 있는 건수를 넘었습니다. | API-PAY-09 · F-PAY-08 제공 범위, API-PAY-16 · F-PAY-10 제공 범위 | 100건(안) 이하로 나눠 다시 |
| PAY_AMOUNT_NOT_POSITIVE | 400 | 결제 금액은 0원보다 커야 합니다. | API-PAY-07 · F-PAY-05 E2 | 하지 않음. 무료 이용권은 billing이 바로 발급 |
| PAY_IDEMPOTENCY_KEY_MISMATCH | 400 | 요청 번호가 맞지 않습니다. | API-PAY-15 · 공통 규격 3.2 | 헤더와 본문의 번호를 맞춰 다시 |
| PAY_INTERNAL_AUTH_REQUIRED | 401 | 내부 인증이 필요합니다. | API-PAY-07~16 · 공통 규격 3장 | 인증 정보 확인 |
| PAY_INTERNAL_FORBIDDEN | 403 | 이 API를 부를 수 없는 서비스입니다. | API-PAY-07~16 · R-PAY-05 | 하지 않음 |
| PAY_TENANT_MISMATCH | 403 | 요청한 지자체가 맞지 않습니다. | API-PAY-15·16 · F-PAY-10 E1 | 하지 않음. 지자체 번호 확인 |
| PAY_PAYMENT_NOT_FOUND | 404 | 결제를 찾을 수 없습니다. | API-PAY-01 · F-PAY-01 E1, API-PAY-02 · F-PAY-02 E1, API-PAY-06 · F-PAY-08 E1, API-PAY-08 · F-PAY-06 E1 | 번호 확인 |
| PAY_PAYMENT_ITEM_NOT_FOUND | 404 | 결제 항목을 찾을 수 없습니다. | API-PAY-08 · F-PAY-06 E1 | 하지 않음. 최종 거절 |
| PAY_PAYMENT_EXPIRED | 409 | 결제 시간이 지났습니다. 처음부터 다시 진행해 주세요. | API-PAY-01 · F-PAY-01 E1 | 하지 않음. billing에서 구매나 미납 결제를 다시 시작 |
| PAY_APPROVAL_IN_PROGRESS | 409 | 결제를 확인하고 있습니다. 잠시만 기다려 주세요. | API-PAY-02 · F-PAY-02 E2 | 취소하지 않고 API-PAY-06으로 결과 확인 |
| PAY_SOURCE_CONFLICT | 409 | 이전 요청과 내용이 다릅니다. | API-PAY-07 · F-PAY-05 E1 | 하지 않음. billing이 원 업무를 취소 |
| PAY_PAYMENT_NOT_SUCCEEDED | 409 | 성공한 결제만 환불할 수 있습니다. | API-PAY-08 · F-PAY-06 E1 | 하지 않음. 최종 거절 |
| PAY_REFUND_EXCEEDS_BALANCE | 409 | 환불할 수 있는 금액을 넘었습니다. | API-PAY-08 · F-PAY-06 E1 | 하지 않음. 최종 거절. 처리 중인 환불이 실패로 확정된 뒤에는 새 환불 사유 번호로 가능 |
| PAY_REFUND_REASON_CONFLICT | 409 | 이전 환불 요청과 내용이 다릅니다. | API-PAY-08 · F-PAY-06 E1 | 하지 않음. 최종 거절 |
| PAY_MIGRATED_PAYMENT_CONFLICT | 409 | 이미 저장한 내용과 다릅니다. | API-PAY-15 · F-PAY-10 E2 | 하지 않음. integration이 보류하고 원본을 확인 |
| PAY_SERVICE_UNAVAILABLE | 503 | 잠시 후 다시 시도해 주세요. | 전체 · payment의 일시 장애 | 같은 번호·같은 입력으로 다시 |

**정상 응답의 값으로 답하는 예외**

| 값 | 위치 | 뜻 | 예외 흐름 | 다음 행동 |
|---|---|---|---|---|
| `status = PENDING`, `pendingReason = MILEAGE_INSUFFICIENT` | API-PAY-01 200 | mileage 잔액 부족. 결제 대기로 남음 | F-PAY-01 E2 | 사용액을 고쳐 유효 시각 안에 다시 요청 |
| `status = PENDING`, `pendingReason = MILEAGE_UNAVAILABLE` | API-PAY-01 200 | mileage 응답 없음. 결제 대기로 남음 | F-PAY-01 E3 | 잠시 후 다시 요청. 사용액을 0P로 고치면 mileage 없이 승인 |
| `status = FAILED` | API-PAY-01 200, EV-PAY-01 | 결제 시뮬레이터가 승인을 거절 | F-PAY-01 E4 | 같은 결제로 다시 승인할 수 없음. billing에서 다시 시작 |
| `status = APPROVING` | API-PAY-01 200 | 결제 시뮬레이터 응답 없음. 확인 중 | F-PAY-01 E5 | API-PAY-06으로 결과 확인. F-PAY-07 미결 결제·환불 확인이 확정 |
| 현재 상태 그대로 | API-PAY-02 200 | 이미 결제 종료 | F-PAY-02 E3 | 없음 |
| `status = FAILED`, `failReason = CANCEL_DECLINED`, `declineReason` | EV-PAY-03, API-PAY-08 재요청 200 | 결제 시뮬레이터가 취소를 거절. 취소 거절 사유를 함께 담음 | F-PAY-06 E2 | billing이 이용권 '환불 중'을 풀거나 차액 환불을 수동 확인 필요로 둠 |
| `status = PROCESSING` | API-PAY-08 201·200 | 카드 취소 결과를 아직 모름 | F-PAY-06 E3 | EV-PAY-02·03을 기다리거나 같은 환불 사유 번호로 다시 확인 |
| `isFound = false` | API-PAY-09 200 | payment에 없는 결제 번호 | F-PAY-08 E1 | mileage가 그 보류를 해제 |
| `outcome = LINKED` | API-PAY-15 200 | 같은 원본을 다른 반영 요청 번호로 이미 저장함 | F-PAY-10 A2 | 처음 건의 결제 번호를 씀. 결과 조회는 `firstReflectRequestId`로. `saved.tenantId`가 요청한 지자체 번호와 다르면 조회하지 않고 이 응답으로 확정 |
| `outcome = REJECTED`, `rejectReason = RETENTION_EXPIRED` | API-PAY-15 200 | 처음 온 결제인데 보관 기간이 지남 | F-PAY-10 E3 | 다시 보내지 않음. 최종 거절 |
| `outcome = REJECTED`, `rejectReason = USER_MISMATCH` | API-PAY-15 200 | 같은 결제를 다른 회원 번호로 이미 저장함. 탈퇴한 뒤 다시 가입한 시민이면 생김 | F-PAY-10 E4 | 다시 보내지 않음. 최종 거절. integration의 마감은 맞출 것(기능명세서 5.2) |
| `outcome = NONE` | API-PAY-16 200 | 이 지자체의 그 번호로 저장된 것이 없음 | F-PAY-10 제공 범위 | 보관 기간이 지난 결제면 다시 보내지 않음. 기간이 끝나고 하루(안)가 지난 뒤에 조회한 `NONE`이면 마감. 그 밖에는 전송이 허용되는 동안 같은 번호와 같은 내용으로 다시 보냄. 운영 종료 뒤에는 늦게 저장될 수 있으므로 미확정으로 인계 |

## 7. 미정

| 질문 | 영향받는 API·이벤트 | 협의 대상 | 확정 시점 |
|---|---|---|---|
| 외부 목록의 기본 20건·최대 100건(안), 대조 목록 1,000건(안), 결제 상태 조회와 기존 서비스 결제 저장 결과 조회 100건(안) | API-PAY-03·04·05·09·12·14·16 | 규성 | 부하 측정 뒤 |
| `methodType`의 값 목록. 정해지기 전에는 형식만 확인하고 받은 값을 그대로 저장함 | API-PAY-03·15·16 | 규성, 환우(integration) | 지자체 자료의 결제 수단 목록을 받은 뒤 |
| `sourcePassId`를 선택값으로 두는 것(안), `refundCompletedAtPrecision`을 더하는 것(안), 환불 시각이나 환불 금액이 없는 환불한 결제를 옮기지 않는 것(안), `NONE`을 마감하기 전에 기다리는 하루(안) | API-PAY-15·16 | 규성, 환우(integration) | integration이 결제 전송을 구현하기 전 |

## 부록. 기능명세서 대조

**부록 B.4와 0.6**

| 기능명세서의 줄 | 이 문서 |
|---|---|
| B.4 F-PAY-01 결제 승인 요청 | API-PAY-01 |
| B.4 F-PAY-02 결제 화면 취소 | API-PAY-02 |
| B.4 F-PAY-03 내 결제·환불 내역 조회 | API-PAY-03 |
| B.4 F-PAY-04 지자체 결제 내역 조회 | API-PAY-04(결제 목록), API-PAY-05(환불 목록) |
| B.4 F-PAY-05 내부: 결제 생성 | API-PAY-07 |
| B.4 F-PAY-06 내부: 결제 환불 | API-PAY-08, 1.1(카드 취소) |
| B.4 F-PAY-07 스케줄: 미결 결제·환불 확인 | 1.1 |
| B.4 F-PAY-08 결제 상태 조회(내부 여러 건·시민 한 건) | API-PAY-09(내부 여러 건), API-PAY-06(시민 한 건) |
| B.4 F-PAY-09 내부: 거래가 있는 지자체 목록, 월 합계, 월 항목 목록, 하루 환불 합계·목록 | API-PAY-10, 11, 12, 13·14 |
| B.4 F-PAY-10 내부: 기존 서비스 결제 저장, 저장 결과 조회 | API-PAY-15, 16 |
| 0.6 보내는 이벤트 EV-PAY-01, EV-PAY-02, EV-PAY-03, EV-COM-01 | 4.1, 4.2, 4.3, 4.4 |
| 0.6 받는 이벤트 없음 | 5장 |
| 0.6 묻는 것: mileage 결제 보류, 결제 시뮬레이터 승인, 부분·전체 취소, 거래 조회 | 3.9의 API-MIL-11, API-SIM-16, API-SIM-17, API-SIM-18·19 |
| 0.6 답하는 것: billing 결제 만들기, billing 환불 접수, mileage 결제 상태, settlement·mileage 대조 자료 | API-PAY-07, 08, 09, 10~14 |
| 0.6 답하는 것: integration 기존 서비스 결제 저장과 저장 결과 조회, tenant 저장 결과 조회 | API-PAY-15, 16 |

**기능 카드의 예외 흐름**

| 예외 흐름 | 이 문서 |
|---|---|
| F-PAY-01 E1 | PAY_PAYMENT_NOT_FOUND, PAY_PAYMENT_EXPIRED, PAY_MILEAGE_EXCEEDS_AMOUNT |
| F-PAY-01 E2 | API-PAY-01 200 `pendingReason = MILEAGE_INSUFFICIENT` |
| F-PAY-01 E3 | API-PAY-01 200 `pendingReason = MILEAGE_UNAVAILABLE` |
| F-PAY-01 E4 | API-PAY-01 200 `status = FAILED`, EV-PAY-01 |
| F-PAY-01 E5 | API-PAY-01 200 `status = APPROVING` |
| F-PAY-02 E1 | PAY_PAYMENT_NOT_FOUND |
| F-PAY-02 E2 | PAY_APPROVAL_IN_PROGRESS |
| F-PAY-02 E3 | API-PAY-02 200 현재 상태 |
| F-PAY-05 E1 | PAY_SOURCE_CONFLICT |
| F-PAY-05 E2 | PAY_AMOUNT_NOT_POSITIVE |
| F-PAY-06 E1 | PAY_PAYMENT_NOT_FOUND, PAY_PAYMENT_ITEM_NOT_FOUND, PAY_PAYMENT_NOT_SUCCEEDED, PAY_REFUND_EXCEEDS_BALANCE, PAY_REFUND_REASON_CONFLICT |
| F-PAY-06 E2 | EV-PAY-03, API-PAY-08 재요청 200 `status = FAILED` |
| F-PAY-06 E3 | API-PAY-08 `status = PROCESSING`, 1.1 |
| F-PAY-07 E1 | EV-COM-01 `PAY_PAYMENT_UNRESOLVED`, `PAY_REFUND_UNRESOLVED`, `PAY_ABNORMAL_CANCEL_UNRESOLVED` |
| F-PAY-07 E2 | 1.1, EV-COM-01 `PAY_ABNORMAL_CANCELED`, `PAY_ABNORMAL_CANCEL_REJECTED` |
| F-PAY-07 E3 | 1.1, 3.9 거래 조회의 무응답 처리 |
| F-PAY-08 E1 | API-PAY-09 200 `isFound = false`, API-PAY-06 PAY_PAYMENT_NOT_FOUND |
| F-PAY-10 E1 | PAY_TENANT_MISMATCH |
| F-PAY-10 E2 | PAY_MIGRATED_PAYMENT_CONFLICT |
| F-PAY-10 E3 | API-PAY-15 200 `outcome = REJECTED`, `rejectReason = RETENTION_EXPIRED` |
| F-PAY-10 E4 | API-PAY-15 200 `outcome = REJECTED`, `rejectReason = USER_MISMATCH` |
