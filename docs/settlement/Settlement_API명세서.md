# 정산(settlement) 서비스 API 명세서

> **지자체·정산월별 월 정산 조회, payment 월 대사, 수납·환불 이벤트 반영**
>
> 외부 API 4개 · 내부 API 0개 · 보내는 이벤트 1개 · 받는 이벤트 2개

- 담당 · 최규성 · 작성일 2026-12-19 · 설계안
- 기준 · [정산 기능명세서](Settlement_기능명세서.md) 0.6·부록 B.4 · [정산 ERD](Settlement_ERD.md) · [SQL](Settlement_ERD.sql) · 기준 커밋 `e24e18a`
- 적용 · [공통 API·DB 규격](../공통_API·DB규격.md) 1~6장과 8장, [공통 설계](../공통_설계문서.md) 6~8장과 10장. 경로는 Gateway가 외부 요청에서 `/api`를 뗀 뒤의 서비스 경로입니다. settlement는 중앙 서비스이고 주소는 `http://settlement.central`입니다.
- 이 문서에서 정한 구현 기준 · 경로와 필드 이름, 정산월 표기(`YYYY-MM`), 중앙 조회를 목록(API-SET-02)과 합계(API-SET-03)로 나눈 것, 중앙 목록의 커서 페이지와 정렬, 거래 없는 달의 응답 모양(`hasTransactions`), 보류 내용(`holdDetail`)의 구조, 오류 코드, EV-COM-01의 경보 종류·토픽·원인 번호 구성. 계약에 영향이 큰 것은 7장에 적었습니다.

[API 목록](#1-api-목록) · [외부 API](#2-외부-api) · [내부 API](#3-내부-api) · [보내는 이벤트](#4-보내는-이벤트) · [받는 이벤트](#5-받는-이벤트) · [오류 코드 전체](#6-오류-코드-전체) · [미정](#7-미정)

## 1. API 목록

기능명세서 부록 B.4와 0.6을 대조했습니다. 값을 바꾸는 API는 없습니다. 정산서 내려받기 API도 두지 않습니다(D-SET-12).

| 번호 | 메서드 | 경로 | 호출자 | 기능 | 멱등 키 |
|---|---|---|---|---|---|
| [API-SET-01](#21-api-set-01-지자체-월-정산-조회) | GET | `/admin/settlement/monthly-settlements` | 지자체 MASTER·GENERAL | F-SET-01 지자체 정산 내역 조회 | 없음 |
| [API-SET-02](#22-api-set-02-중앙-지자체별-월-정산-목록-조회) | GET | `/central/settlement/monthly-settlements` | 중앙 MASTER·GENERAL | F-SET-02 중앙 지자체별 월 정산 조회<br>지자체별 월 목록 | 없음 |
| [API-SET-03](#23-api-set-03-중앙-월-정산-합계-조회) | GET | `/central/settlement/monthly-settlements/summary` | 중앙 MASTER·GENERAL | F-SET-02 중앙 지자체별 월 정산 조회<br>조건별 합계 | 없음 |
| [API-SET-04](#24-api-set-04-이상-건-목록-조회) | GET | `/ops/settlement/anomalies` | ROOT | F-SET-06 이상 건 조회 | 없음 |

다른 서비스가 settlement를 부르는 내부 API는 없습니다. settlement가 부르는 payment의 조회는 [3.1](#31-호출하는-상대-api)에 적었습니다.

### 1.1 HTTP 요청이 없는 처리와 일정

| 기능 | 시작 조건·주기 | 복수 pod에서 한 번만 되게 하는 방법 | 결과와 복구 |
|---|---|---|---|
| F-SET-03 월 정산 확정 | 매월 1일 02:00 KST(지난달 대상). 매일 02:00 KST에 지자체 목록을 아직 모두 저장하지 못한 끝난 달의 빠진 지자체 확인과 보류·집계 중으로 남은 끝난 달 재확인 | ShedLock으로 한 pod만 실행합니다(공통 규격 10장 `shedlock`). 잠금이 풀린 뒤 다시 돌아도 확정은 `monthly_settlement`를 비교할 때 읽은 `revision`과 `status IN ('OPEN','HOLD')` 조건으로 갱신해 한쪽만 성공합니다. 빠진 항목 채우기는 수납·환불의 PK가 중복을 막습니다. 7일 알림은 `ops_alerted_at IS NULL` 조건의 갱신이 1행일 때만 보냅니다(ERD 3.1) | 지자체별로 확정 또는 보류. payment 무응답은 나머지 지자체를 끝낸 뒤 그 지자체만 5분(안) 간격 3번(안)까지 다시 부르고 그래도 안 되면 보류 뒤 다음 날 02:00에 다시 비교합니다. 사람이 재실행하는 API는 없습니다(D-SET-05) |
| F-SET-04 수납 반영 | payment의 EV-PAY-01 결제 종료 수신, F-SET-03 월 정산 확정이 payment 항목 목록에서 찾은 빠진 수납 | 항목 번호 PK(`pk_collection_item`)와 원 결제 항목 단위 트랜잭션 잠금(D-SET-16). 결제 하나를 한 트랜잭션으로 처리하고 모든 항목의 잠금을 먼저 잡음(D-SET-22) | 항목마다 한 번 반영. 같은 항목의 대기 환불을 이어서 반영. 이상 건은 격리하고 EV-COM-01을 한 번 보냅니다 |
| F-SET-05 환불 반영 | payment의 EV-PAY-02 환불 완료 수신, F-SET-03 월 정산 확정이 payment 항목 목록에서 찾은 빠진 환불 | 환불 번호 PK(`pk_refund_item`, `pk_pending_refund`)와 원 결제 항목 단위 트랜잭션 잠금(D-SET-16) | 환불마다 한 번 차감. 원 수납이 없으면 대기 환불로 두고 합계에 넣지 않습니다(D-SET-14) |

새 주기 스케줄은 없습니다. 02:00 스케줄 하나가 월 정산, 매일 재확인, 7일 알림, 남은 대기 환불 꺼내기를 함께 합니다. 응답하지 않은 지자체를 5분(안) 뒤에 다시 부르는 것도 이 작업 안에서 기다렸다가 합니다(D-SET-11). 시각은 `moduta.settlement.confirm-cron`, 다시 부르는 간격은 `moduta.settlement.retry-interval`(기본 `5m`)로 바꿀 수 있습니다.

### 1.2 요청과 응답의 공통 기준

- 관리자 웹은 Bearer 토큰을 보냅니다. [Gateway](../gateway/Gateway_기능명세서.md)가 바깥의 신뢰 헤더를 지우고 세션과 역할을 요청마다 확인한 뒤 `X-User-ID`, `X-User-Role`, `X-User-Tenant-ID`, `X-Session-ID`, `X-Request-ID`를 붙입니다. 로그인이 없거나 세션이 끝난 요청(401), 역할이 맞지 않는 요청(403), 요청 한도(429)는 Gateway가 답하고 settlement까지 오지 않습니다. settlement는 역할을 다시 확인하지 않고(Gateway D-GWY-26) 지자체 관리자의 소속 지자체만 확인합니다. 아래 표에는 Gateway의 답을 다시 적지 않습니다.
- settlement는 중앙 서비스라 대상 지자체 헤더(`X-Tenant-ID`)를 쓰지 않습니다. Gateway도 `/admin/settlement`, `/central/settlement`, `/ops/settlement` 요청에 `X-Tenant-ID`를 요구하지 않습니다([Gateway API 명세서](../gateway/Gateway_API명세서.md) RT-GWY-26·27). 지자체 관리자 조회는 `X-User-Tenant-ID`(소속 지자체)로만 한정하고, 요청이 다른 지자체를 지정할 방법을 두지 않습니다(R-SET-04, NF-SET-03). DB의 행 수준 보안(RLS)은 쓰지 않고 이 값을 조회 조건에 넣어 거릅니다(D-SET-19).
- `/ops/settlement`는 ROOT만 씁니다. 허용 IP로 막지 않고 로그인한 역할로만 엽니다(Gateway D-GWY-07).
- 정산월은 KST 달을 `YYYY-MM` 문자열로 주고받습니다. DB의 `settlement_month`(그달 1일의 `date`)와 같은 값입니다.
- 건수는 JSON 정수입니다. 달의 합계 금액은 DB에서 `bigint`라 10진 문자열입니다(공통 규격 1장). 순카드 결제액, 순마일리지 사용액, 월 정산액은 음수일 수 있고 `"-3000"`처럼 씁니다(D-SET-03). 단위는 카드 금액이 원, 마일리지가 P이고 1P는 1원으로 더합니다.
- 상태와 코드는 ERD의 영문 값을 그대로 씁니다. 월 정산 상태는 `OPEN` 집계 중, `HOLD` 보류, `CLOSED` 확정입니다. 항목 종류는 `PASS` 이용권, `ARREARS` 미납 납부입니다.
- 조회는 settlement의 DB만 읽습니다. payment, billing, tenant를 부르지 않습니다(기능명세서 0.6). 현재 미수금은 화면이 Billing F-BIL-09 지자체 이용자 미납 현황과 미수금 조회를, 지자체 이름과 운영 상태는 화면이 tenant의 지자체 목록을 따로 불러 조합합니다(D-SET-06·07).
- 응답에는 개별 결제, 회원 번호, 개인정보가 없습니다(R-SET-04). 모의 표시는 개별 거래에만 붙는 것이라 settlement 응답에는 없습니다. 합계가 실제 이체 없는 모의 정산이라는 안내는 화면이 고정 문구로 보여 줍니다(D-SET-13).
- 실패 응답은 공통 규격 6장의 `code`, `message`, `requestId`입니다. 응답 표의 NULL Y는 `null`을 줄 수 있다는 뜻입니다.

### 1.3 HTTP 오류가 아닌 예외 흐름의 대응

스케줄과 이벤트 처리의 예외는 오류 코드가 아니라 저장한 상태값과 운영 경보로 드러납니다.

| 예외 흐름 | 드러나는 곳 |
|---|---|
| F-SET-01 지자체 정산 내역 조회 A1(거래 없는 달) | API-SET-01의 정상 응답. `hasTransactions`가 `false`이고 금액은 0 |
| F-SET-02 중앙 지자체별 월 정산 조회 A1(결과 없음) | API-SET-02의 빈 목록, API-SET-03의 0원 합계 |
| F-SET-06 이상 건 조회 A1(결과 없음) | API-SET-04의 빈 목록 |
| F-SET-03 월 정산 확정 E1(payment 무응답·오류) | 그 지자체·정산월의 `status`가 `HOLD`, `holdReason`이 `NO_RESPONSE`(지자체의 합계·항목 목록) 또는 `NO_TENANT_LIST`(지자체 목록). API-SET-02의 응답에 그대로(지자체 화면의 API-SET-01은 상태만) 나옵니다. 처리 방법은 3.1 |
| F-SET-03 월 정산 확정 5단계(채운 뒤에도 다르거나 대기 환불이 남음) | `status` `HOLD`, `holdReason` `MISMATCH` 또는 `PENDING_REFUND`, API-SET-02의 `holdDetail` |
| F-SET-03 월 정산 확정 E2(7일 뒤에도 확정하지 못함) | EV-COM-01 운영 경보 요청, `alertType` `SET_UNCLOSED_OVERDUE`(4.1) |
| F-SET-03 월 정산 확정 E3(저장 오류) | 그 지자체만 그 회차에서 빠지고 상태가 바뀌지 않습니다. 다음 날 02:00에 다시 비교합니다. 7일 뒤에도 집계 중이면 E2의 경보로 드러납니다 |
| F-SET-04 수납 반영 E1(같은 번호인데 값이 다름, 금액 확인 실패) | 이상 건 격리와 EV-COM-01 `SET_ANOMALY_ISOLATED`, `params.reason`이 `VALUE_MISMATCH` 또는 `INVALID_AMOUNT`. 같은 항목을 같은 값으로 다시 받은 것은 아무것도 바꾸지 않습니다 |
| F-SET-04 수납 반영 E2(이미 확정한 달) | 이상 건 격리와 EV-COM-01 `SET_ANOMALY_ISOLATED`, `params.reason` `CLOSED_MONTH` |
| F-SET-05 환불 반영 E1(같은 번호인데 값이 다름, 1·2단계 확인 실패) | 이상 건 격리와 EV-COM-01 `SET_ANOMALY_ISOLATED`, `params.reason`이 `VALUE_MISMATCH`, `INVALID_AMOUNT`, `ORIGIN_MISMATCH`, `OVER_LIMIT` 중 하나 |
| F-SET-05 환불 반영 E2(원 수납이 아직 없음) | 대기 환불. 어떤 합계에도 넣지 않고 그 달은 확정하지 않습니다. 월 대사까지 남으면 `holdReason` `PENDING_REFUND` |
| F-SET-05 환불 반영 E3(이미 확정한 달) | 이상 건 격리와 EV-COM-01 `SET_ANOMALY_ISOLATED`, `params.reason` `CLOSED_MONTH` |

## 2. 외부 API

<a id="api-set-01" name="api-set-01"></a>

### 2.1 API-SET-01 지자체 월 정산 조회

- GET `/admin/settlement/monthly-settlements` · F-SET-01 지자체 정산 내역 조회 · D-SET-02·03·07·09·12
- 지자체 MASTER·GENERAL만 허용합니다. 대상은 `X-User-Tenant-ID`의 소속 지자체 하나로 고정합니다.
- 범위 안의 모든 달을 정산월 오름차순으로 한 번에 돌려줍니다. 최대 12개월이라 페이지를 나누지 않습니다. 확정한 달은 저장한 값을, 집계 중·보류인 달은 지금까지 반영한 합계로 계산한 값을 줍니다. 월 정산이 없는 달도 0원으로 채워 줍니다(A1).
- 보류 사유와 보류 내용은 주지 않습니다. 지자체 화면은 상태만 보여 줍니다(F-SET-01 보여 주는 것).

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-ID | string | Y | 계정 번호 | Gateway가 붙임 |
| header | X-User-Role | string | Y | 역할 | `TENANT_MASTER`(지자체 MASTER) 또는 `TENANT_GENERAL`(지자체 GENERAL). account의 역할 코드 |
| header | X-User-Tenant-ID | string | Y | 소속 지자체 번호 | 숫자 3자리 |
| query | fromMonth | string | Y | 조회 시작 정산월 | `YYYY-MM` |
| query | toMonth | string | Y | 조회 종료 정산월 | `YYYY-MM`. `fromMonth` 이상이고 두 달을 포함해 12개월 이내 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data[] | array | N | 범위 안의 달마다 한 건. 정산월 오름차순 |
| 200 | data[].tenantId | string | N | 지자체 번호. 소속 지자체 |
| 200 | data[].settlementMonth | string | N | 정산월 `YYYY-MM` |
| 200 | data[].hasTransactions | boolean | N | 월 정산이 있으면 `true`. `false`면 거래 없는 달이고 아래 금액과 건수는 모두 0(A1) |
| 200 | data[].status | string | Y | `OPEN` 집계 중, `HOLD` 보류, `CLOSED` 확정. 거래 없는 달은 `null` |
| 200 | data[].collectCount | integer | N | 수납 건수 |
| 200 | data[].collectAmount | string | N | 수납 항목 금액 합계(원) |
| 200 | data[].collectCardAmount | string | N | 카드 결제액 합계(원) |
| 200 | data[].collectMileageAmount | string | N | 마일리지 사용액 합계(P) |
| 200 | data[].refundCount | integer | N | 환불 건수. 대기 환불은 세지 않음 |
| 200 | data[].refundAmount | string | N | 환불 금액 합계(원) |
| 200 | data[].refundCardAmount | string | N | 카드 취소액 합계(원) |
| 200 | data[].refundMileageAmount | string | N | 마일리지 복구액 합계(P) |
| 200 | data[].netCardAmount | string | N | 순카드 결제액(원). 음수 가능 |
| 200 | data[].netMileageAmount | string | N | 순마일리지 사용액(P). 음수 가능 |
| 200 | data[].settlementAmount | string | N | 월 정산액(원). 순카드 결제액과 순마일리지 사용액의 합. 음수 가능 |
| 200 | data[].closedAt | string | Y | 확정 시각. 확정일 때만 값이 있음 |
| 200 | data[].itemTotals[] | array | N | 항목 종류별 내역. 거래가 있는 달은 `PASS`, `ARREARS` 두 건을 항상 주고(없는 종류는 0), 거래 없는 달은 빈 배열 |
| 200 | data[].itemTotals[].itemType | string | N | `PASS` 이용권, `ARREARS` 미납 납부 |
| 200 | data[].itemTotals[].collectCount | integer | N | 그 종류의 수납 건수 |
| 200 | data[].itemTotals[].collectAmount | string | N | 그 종류의 수납 항목 금액 합계(원) |
| 200 | data[].itemTotals[].collectCardAmount | string | N | 그 종류의 카드 결제액 합계(원) |
| 200 | data[].itemTotals[].collectMileageAmount | string | N | 그 종류의 마일리지 사용액 합계(P) |
| 200 | data[].itemTotals[].refundCount | integer | N | 그 종류의 환불 건수 |
| 200 | data[].itemTotals[].refundAmount | string | N | 그 종류의 환불 금액 합계(원) |
| 200 | data[].itemTotals[].refundCardAmount | string | N | 그 종류의 카드 취소액 합계(원) |
| 200 | data[].itemTotals[].refundMileageAmount | string | N | 그 종류의 마일리지 복구액 합계(P) |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | SET_INVALID_MONTH_RANGE | 정산월 형식이 틀림, 시작이 종료보다 늦음, 12개월 초과, 필수 값 누락 | F-SET-01 E1 |
| 403 | SET_FORBIDDEN | 소속 지자체 헤더가 없음 | F-SET-01 E1 |

```http
GET /admin/settlement/monthly-settlements?fromMonth=2026-10&toMonth=2026-11 HTTP/1.1
Authorization: Bearer <access-token>
```

```json
{
  "data": [
    {
      "tenantId": "001",
      "settlementMonth": "2026-10",
      "hasTransactions": false,
      "status": null,
      "collectCount": 0,
      "collectAmount": "0",
      "collectCardAmount": "0",
      "collectMileageAmount": "0",
      "refundCount": 0,
      "refundAmount": "0",
      "refundCardAmount": "0",
      "refundMileageAmount": "0",
      "netCardAmount": "0",
      "netMileageAmount": "0",
      "settlementAmount": "0",
      "closedAt": null,
      "itemTotals": []
    },
    {
      "tenantId": "001",
      "settlementMonth": "2026-11",
      "hasTransactions": true,
      "status": "CLOSED",
      "collectCount": 1,
      "collectAmount": "3000",
      "collectCardAmount": "2100",
      "collectMileageAmount": "900",
      "refundCount": 1,
      "refundAmount": "1000",
      "refundCardAmount": "700",
      "refundMileageAmount": "300",
      "netCardAmount": "1400",
      "netMileageAmount": "600",
      "settlementAmount": "2000",
      "closedAt": "2026-12-01T02:00:41+09:00",
      "itemTotals": [
        {
          "itemType": "PASS",
          "collectCount": 1,
          "collectAmount": "3000",
          "collectCardAmount": "2100",
          "collectMileageAmount": "900",
          "refundCount": 1,
          "refundAmount": "1000",
          "refundCardAmount": "700",
          "refundMileageAmount": "300"
        },
        {
          "itemType": "ARREARS",
          "collectCount": 0,
          "collectAmount": "0",
          "collectCardAmount": "0",
          "collectMileageAmount": "0",
          "refundCount": 0,
          "refundAmount": "0",
          "refundCardAmount": "0",
          "refundMileageAmount": "0"
        }
      ]
    }
  ]
}
```

<a id="api-set-02" name="api-set-02"></a>

### 2.2 API-SET-02 중앙 지자체별 월 정산 목록 조회

- GET `/central/settlement/monthly-settlements` · F-SET-02 중앙 지자체별 월 정산 조회 · D-SET-02·03·06·07·09·12
- 중앙 MASTER·GENERAL만 허용합니다. 지자체별 집계만 주고 개별 결제와 개인정보는 주지 않습니다(R-SET-04).
- 월 정산이 있는 지자체·정산월만 돌려줍니다. 거래 없는 달은 목록에 없고, 조건에 맞는 것이 없으면 빈 목록입니다(A1). 지자체 이름과 운영 상태는 주지 않습니다. 화면이 tenant의 지자체 목록과 `tenantId`로 조합합니다(D-SET-06).
- 정렬은 정산월 오름차순, 같은 달 안에서 지자체 번호 오름차순입니다. 커서로 나눠 받습니다. 커서는 서버가 준 불투명 문자열이고 같은 조건과 크기에서만 씁니다. 조건을 바꾸면 첫 페이지부터 조회합니다.
- 집계 중·보류인 달의 금액은 지금까지 반영한 합계로 계산한 값이라 페이지를 넘기는 사이에 바뀔 수 있습니다. 확정한 달은 바뀌지 않습니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-ID | string | Y | 계정 번호 | Gateway가 붙임 |
| header | X-User-Role | string | Y | 역할 | `CENTRAL_MASTER`(중앙 MASTER) 또는 `CENTRAL_GENERAL`(중앙 GENERAL). account의 역할 코드 |
| query | fromMonth | string | Y | 조회 시작 정산월 | `YYYY-MM` |
| query | toMonth | string | Y | 조회 종료 정산월 | `YYYY-MM`. `fromMonth` 이상이고 두 달을 포함해 12개월 이내 |
| query | tenantId | string | N | 지자체 번호. 주면 그 지자체로 한정 | 숫자 3자리. tenant에 등록됐는지는 확인하지 않음 |
| query | status | string | N | 상태. 생략하면 전체 | `OPEN`, `HOLD`, `CLOSED` 중 하나 |
| query | size | integer | N | 한 번에 받을 건수. 기본 50(안) | 1~200(안) |
| query | cursor | string | N | 이어 받을 위치 | 앞 응답의 `page.nextCursor` |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data[] | array | N | 지자체·정산월마다 한 건 |
| 200 | data[].tenantId | string | N | 지자체 번호 |
| 200 | data[].settlementMonth | string | N | 정산월 `YYYY-MM` |
| 200 | data[].status | string | N | `OPEN` 집계 중, `HOLD` 보류, `CLOSED` 확정 |
| 200 | data[].holdReason | string | Y | 보류 사유. 보류일 때만 값이 있음. `MISMATCH` 빠진 항목을 채운 뒤에도 payment 월 합계와 다름, `PENDING_REFUND` 합계는 같거나 남은 대기 환불을 더하면 같지만 원 수납을 찾지 못한 대기 환불이 남음(D-SET-23), `NO_RESPONSE` payment가 그 지자체의 합계나 항목 목록에 답하지 않음, `NO_TENANT_LIST` payment에서 지자체 목록을 받지 못함 |
| 200 | data[].holdStartedAt | string | Y | 보류 시작 시각. 처음 보류로 바뀐 때의 값이고 확정 뒤에도 남음. 보류가 된 적이 없으면 `null` |
| 200 | data[].holdDetail | object | Y | 보류 내용. 보류이고 남긴 내용이 있을 때만 값이 있음. `hold_detail`에 저장한 구조 그대로(D-SET-20) |
| 200 | data[].holdDetail.differences[] | array | N | settlement와 payment의 값이 다른 합계 |
| 200 | data[].holdDetail.differences[].field | string | N | 다른 합계의 이름. `collectCount`, `collectAmount`, `collectCardAmount`, `collectMileageAmount`, `refundCount`, `refundAmount`, `refundCardAmount`, `refundMileageAmount` 중 하나 |
| 200 | data[].holdDetail.differences[].settlementValue | string | N | settlement의 값 |
| 200 | data[].holdDetail.differences[].paymentValue | string | N | payment가 답한 값 |
| 200 | data[].holdDetail.items[] | array | N | 값이 다르거나 payment에 없는 항목. 최대 100건(안) |
| 200 | data[].holdDetail.items[].targetType | string | N | `COLLECTION` 수납 항목, `REFUND` 환불 항목 |
| 200 | data[].holdDetail.items[].targetId | string | N | 수납이면 항목 번호, 환불이면 환불 번호 |
| 200 | data[].holdDetail.items[].paymentItemId | string | N | 원 결제 항목 번호. 수납이면 `targetId`와 같은 값 |
| 200 | data[].holdDetail.items[].amount | integer | N | settlement가 가진 금액(원). 수납이면 항목 금액, 환불이면 환불 금액 |
| 200 | data[].holdDetail.items[].occurredAt | string | N | 수납이면 결제 종료 시각, 환불이면 환불 완료 시각 |
| 200 | data[].holdDetail.items[].kind | string | N | `VALUE_DIFFERENT` 값이 다름, `NOT_IN_PAYMENT` payment 항목 목록에 없음 |
| 200 | data[].holdDetail.isTruncated | boolean | N | 항목이 상한을 넘어 일부만 담았으면 `true` |
| 200 | data[].collectCount | integer | N | 수납 건수 |
| 200 | data[].refundCount | integer | N | 환불 건수. 대기 환불은 세지 않음 |
| 200 | data[].netCardAmount | string | N | 순카드 결제액(원). 음수 가능 |
| 200 | data[].netMileageAmount | string | N | 순마일리지 사용액(P). 음수 가능 |
| 200 | data[].settlementAmount | string | N | 월 정산액(원). 음수 가능 |
| 200 | data[].closedAt | string | Y | 확정 시각. 확정일 때만 값이 있음 |
| 200 | page.nextCursor | string | Y | 다음 페이지의 커서. 마지막이면 `null` |
| 200 | page.size | integer | N | 적용한 건수 상한 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | SET_INVALID_MONTH_RANGE | 정산월 형식이 틀림, 시작이 종료보다 늦음, 12개월 초과, 필수 값 누락 | F-SET-02 E1 |
| 400 | SET_INVALID_FILTER | 지자체 번호 형식이 틀림, 상태 값이 목록에 없음, 크기가 범위를 벗어남 | F-SET-02 E1 |
| 400 | SET_INVALID_CURSOR | 커서를 읽을 수 없거나 다른 조건·크기에서 받은 커서 | F-SET-02 E1 |

```http
GET /central/settlement/monthly-settlements?fromMonth=2026-11&toMonth=2026-11&size=50 HTTP/1.1
Authorization: Bearer <access-token>
```

```json
{
  "data": [
    {
      "tenantId": "001",
      "settlementMonth": "2026-11",
      "status": "CLOSED",
      "holdReason": null,
      "holdStartedAt": null,
      "holdDetail": null,
      "collectCount": 1,
      "refundCount": 1,
      "netCardAmount": "1400",
      "netMileageAmount": "600",
      "settlementAmount": "2000",
      "closedAt": "2026-12-01T02:00:41+09:00"
    },
    {
      "tenantId": "002",
      "settlementMonth": "2026-11",
      "status": "HOLD",
      "holdReason": "MISMATCH",
      "holdStartedAt": "2026-12-01T02:01:10+09:00",
      "holdDetail": {
        "differences": [
          {
            "field": "collectCardAmount",
            "settlementValue": "2100",
            "paymentValue": "2000"
          },
          {
            "field": "collectAmount",
            "settlementValue": "3000",
            "paymentValue": "2900"
          }
        ],
        "items": [
          {
            "targetType": "COLLECTION",
            "targetId": "0193d4e7-1da0-7fa4-a501-f4c7b1632011",
            "paymentItemId": "0193d4e7-1da0-7fa4-a501-f4c7b1632011",
            "amount": 3000,
            "occurredAt": "2026-11-20T10:05:00+09:00",
            "kind": "VALUE_DIFFERENT"
          }
        ],
        "isTruncated": false
      },
      "collectCount": 1,
      "refundCount": 0,
      "netCardAmount": "2100",
      "netMileageAmount": "900",
      "settlementAmount": "3000",
      "closedAt": null
    }
  ],
  "page": {
    "nextCursor": null,
    "size": 50
  }
}
```

<a id="api-set-03" name="api-set-03"></a>

### 2.3 API-SET-03 중앙 월 정산 합계 조회

- GET `/central/settlement/monthly-settlements/summary` · F-SET-02 중앙 지자체별 월 정산 조회 · D-SET-02·03·07·09
- 중앙 MASTER·GENERAL만 허용합니다. API-SET-02와 같은 조건을 받아 조건 전체의 상태별 건수와 금액 합계를 줍니다. 목록의 페이지와 무관합니다.
- `byStatus`는 세 상태를 항상 `OPEN`, `HOLD`, `CLOSED` 순서로 줍니다. `status` 조건을 주면 다른 상태의 건수와 금액은 0입니다. 조건에 맞는 것이 없으면 모두 0입니다(A1).
- 집계 중·보류인 달의 금액은 지금까지 반영한 합계로 계산한 값입니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-ID | string | Y | 계정 번호 | Gateway가 붙임 |
| header | X-User-Role | string | Y | 역할 | `CENTRAL_MASTER`(중앙 MASTER) 또는 `CENTRAL_GENERAL`(중앙 GENERAL). account의 역할 코드 |
| query | fromMonth | string | Y | 조회 시작 정산월 | `YYYY-MM` |
| query | toMonth | string | Y | 조회 종료 정산월 | `YYYY-MM`. `fromMonth` 이상이고 두 달을 포함해 12개월 이내 |
| query | tenantId | string | N | 지자체 번호. 주면 그 지자체로 한정 | 숫자 3자리 |
| query | status | string | N | 상태. 생략하면 전체 | `OPEN`, `HOLD`, `CLOSED` 중 하나 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.fromMonth | string | N | 적용한 조회 시작 정산월 |
| 200 | data.toMonth | string | N | 적용한 조회 종료 정산월 |
| 200 | data.byStatus[] | array | N | 상태별 합계. 항상 세 건 |
| 200 | data.byStatus[].status | string | N | `OPEN`, `HOLD`, `CLOSED` |
| 200 | data.byStatus[].count | integer | N | 그 상태의 월 정산 건수(지자체·정산월 수) |
| 200 | data.byStatus[].netCardAmount | string | N | 순카드 결제액 합계(원). 음수 가능 |
| 200 | data.byStatus[].netMileageAmount | string | N | 순마일리지 사용액 합계(P). 음수 가능 |
| 200 | data.byStatus[].settlementAmount | string | N | 월 정산액 합계(원). 음수 가능 |
| 200 | data.total.count | integer | N | 조건에 맞는 월 정산 건수 |
| 200 | data.total.netCardAmount | string | N | 순카드 결제액 합계(원) |
| 200 | data.total.netMileageAmount | string | N | 순마일리지 사용액 합계(P) |
| 200 | data.total.settlementAmount | string | N | 월 정산액 합계(원) |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | SET_INVALID_MONTH_RANGE | 정산월 형식이 틀림, 시작이 종료보다 늦음, 12개월 초과, 필수 값 누락 | F-SET-02 E1 |
| 400 | SET_INVALID_FILTER | 지자체 번호 형식이 틀림, 상태 값이 목록에 없음 | F-SET-02 E1 |

```http
GET /central/settlement/monthly-settlements/summary?fromMonth=2026-11&toMonth=2026-11 HTTP/1.1
Authorization: Bearer <access-token>
```

```json
{
  "data": {
    "fromMonth": "2026-11",
    "toMonth": "2026-11",
    "byStatus": [
      {
        "status": "OPEN",
        "count": 0,
        "netCardAmount": "0",
        "netMileageAmount": "0",
        "settlementAmount": "0"
      },
      {
        "status": "HOLD",
        "count": 1,
        "netCardAmount": "2100",
        "netMileageAmount": "900",
        "settlementAmount": "3000"
      },
      {
        "status": "CLOSED",
        "count": 1,
        "netCardAmount": "1400",
        "netMileageAmount": "600",
        "settlementAmount": "2000"
      }
    ],
    "total": {
      "count": 2,
      "netCardAmount": "3500",
      "netMileageAmount": "1500",
      "settlementAmount": "5000"
    }
  }
}
```

<a id="api-set-04" name="api-set-04"></a>

### 2.4 API-SET-04 이상 건 목록 조회

- GET `/ops/settlement/anomalies` · F-SET-06 이상 건 조회 · D-SET-15·17
- ROOT만 허용합니다. 읽기 전용입니다. 이상 건을 고치거나 다시 넣거나 닫는 API는 없습니다.
- 정렬은 처음 격리한 시각의 최신순입니다. 커서로 나눠 받습니다. 커서는 서버가 준 불투명 문자열이고 같은 조건과 크기에서만 씁니다.
- settlement의 `anomaly_case`만 읽고 payment를 부르지 않습니다. 받은 값(`received`)에는 번호·시각·금액만 있고 회원 번호와 개인정보는 없습니다(ERD 3.6).
- 지자체나 시각의 형식이 틀린 이벤트는 이상 건이 되지 않고 바로 실패 토픽으로 갑니다(5장). 그래서 `tenantId`와 `settlementMonth`는 지금 들어오는 경로에서 늘 값이 있습니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-ID | string | Y | 계정 번호 | Gateway가 붙임 |
| header | X-User-Role | string | Y | 역할 | `ROOT`. account의 역할 코드 |
| query | tenantId | string | N | 지자체 번호. 주면 그 지자체로 한정 | 숫자 3자리 |
| query | settlementMonth | string | N | 정산월. 주면 그 달로 한정 | `YYYY-MM` |
| query | targetType | string | N | 대상 종류 | `COLLECTION`, `REFUND` 중 하나 |
| query | reason | string | N | 격리 사유 | `VALUE_MISMATCH`, `INVALID_AMOUNT`, `CLOSED_MONTH`, `ORIGIN_MISMATCH`, `OVER_LIMIT` 중 하나 |
| query | targetId | string | N | 대상 번호. 운영 경보의 `businessId` | 40자 이하 |
| query | size | integer | N | 한 번에 받을 건수. 기본 50(안) | 1~200(안) |
| query | cursor | string | N | 이어 받을 위치 | 앞 응답의 `page.nextCursor` |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data[] | array | N | 대상 종류·대상 번호·사유마다 한 건 |
| 200 | data[].targetType | string | N | `COLLECTION` 수납 항목, `REFUND` 환불 항목 |
| 200 | data[].targetId | string | N | 대상 번호. 수납이면 항목 번호, 환불이면 환불 번호 |
| 200 | data[].reason | string | N | 격리 사유. `VALUE_MISMATCH` 번호는 같은데 값이 다름, `INVALID_AMOUNT` 금액 확인 실패, `CLOSED_MONTH` 이미 확정한 달, `ORIGIN_MISMATCH` 환불의 결제 번호·지자체·항목 종류가 원 수납과 다름, `OVER_LIMIT` 누적 취소·복구액이 원 금액을 넘음 |
| 200 | data[].paymentId | string | Y | 받은 결제 번호(환불이면 원 결제 번호) |
| 200 | data[].paymentItemId | string | Y | 받은 항목 번호(환불이면 원 항목 번호) |
| 200 | data[].tenantId | string | Y | 받은 지자체 번호. 형식이 틀렸으면 `null`이고 원래 값은 `received`에 있음 |
| 200 | data[].settlementMonth | string | Y | 받은 시각으로 구한 정산월 `YYYY-MM`. 구할 수 없으면 `null` |
| 200 | data[].source | string | N | `EVENT` 이벤트로 받음, `RECON` 월 대사에서 채우다 발견 |
| 200 | data[].firstSeenAt | string | N | 처음 격리한 시각. 운영 경보를 보낸 때 |
| 200 | data[].lastSeenAt | string | N | 같은 대상·사유를 마지막으로 다시 받은 시각 |
| 200 | data[].seenCount | integer | N | 같은 대상·사유를 받은 횟수 |
| 200 | data[].received | object | N | 받은 값 그대로(번호, 시각, 금액). 필드 이름은 payment의 EV-PAY-01·02와 월 항목 목록의 이름 |
| 200 | page.nextCursor | string | Y | 다음 페이지의 커서. 마지막이면 `null` |
| 200 | page.size | integer | N | 적용한 건수 상한 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | SET_INVALID_FILTER | 지자체 번호·정산월 형식이 틀림, 대상 종류·사유가 목록에 없음, 대상 번호가 40자를 넘음, 크기가 범위를 벗어남 | F-SET-06 E1 |
| 400 | SET_INVALID_CURSOR | 커서를 읽을 수 없거나 다른 조건·크기에서 받은 커서 | F-SET-06 E1 |

```http
GET /ops/settlement/anomalies?targetId=0193d4e7-1da0-7fa4-a501-f4c7b1632033 HTTP/1.1
Authorization: Bearer <access-token>
```

```json
{
  "data": [
    {
      "targetType": "REFUND",
      "targetId": "0193d4e7-1da0-7fa4-a501-f4c7b1632033",
      "reason": "OVER_LIMIT",
      "paymentId": "0193d4e7-1da0-7fa4-a501-f4c7b1632001",
      "paymentItemId": "0193d4e7-1da0-7fa4-a501-f4c7b1632003",
      "tenantId": "001",
      "settlementMonth": "2026-12",
      "source": "EVENT",
      "firstSeenAt": "2026-12-03T10:15:02+09:00",
      "lastSeenAt": "2026-12-03T10:15:02+09:00",
      "seenCount": 1,
      "received": {
        "refundId": "0193d4e7-1da0-7fa4-a501-f4c7b1632033",
        "paymentId": "0193d4e7-1da0-7fa4-a501-f4c7b1632001",
        "paymentItemId": "0193d4e7-1da0-7fa4-a501-f4c7b1632003",
        "tenantId": "001",
        "itemType": "PASS",
        "amount": 3000,
        "cardCancelAmount": 2100,
        "mileageRestoreAmount": 900,
        "completedAt": "2026-12-03T10:15:00+09:00"
      }
    }
  ],
  "page": { "nextCursor": null, "size": 50 }
}
```

## 3. 내부 API

settlement가 제공하는 내부 API(`/internal/settlement/...`)는 없습니다. 다른 서비스는 settlement를 부르지 않고, 월 정산 확정은 내부 스케줄입니다(1.1). 사람이 월 정산을 다시 돌리는 API도 두지 않습니다(D-SET-05).

### 3.1 호출하는 상대 API

요청·응답·오류는 [Payment API 명세서](../payment/Payment_API명세서.md) 3.4~3.6이 정의합니다. 세 호출 모두 GET 조회라 멱등 키가 없고, `X-Internal-Service: settlement`와 `X-Internal-Token`을 넣어 `http://payment.central`로 보냅니다. 제한 시간은 공통 규격 3장의 3초입니다. 대상 월은 `month=YYYY-MM`으로 보냅니다.

| 제공 서비스 | 기능 번호와 이름 | 상대 문서 링크 | 쓰는 목적 | 무응답 처리 |
|---|---|---|---|---|
| payment | F-PAY-09 월 대사·환불 대조 자료 제공<br>거래가 있는 지자체 목록 | [API-PAY-10](../payment/Payment_API명세서.md#api-pay-10)<br>GET `/internal/payment/monthly-tenants` | F-SET-03 월 정산 확정 1단계. 대상 정산월에 성공 결제나 완료 환불이 있는 지자체 번호를 받아, settlement에 월 정산이 있는 지자체와 합쳐 비교 대상을 정합니다. payment에만 있는 지자체는 집계 중 월 정산을 만듭니다. 목록의 월 정산을 모두 만든 달은 `monthly_tenant_list`에 완료로 남기고 다시 부르지 않습니다(ERD 3.8) | 5분(안) 간격으로 그날 3번(안)까지 다시 부릅니다. 그래도 받지 못하면 그 정산월에서 아직 확정하지 않은 월 정산을 `HOLD`, `NO_TENANT_LIST`로 두고 다음 날 02:00에 다시 합니다. 이미 확정한 지자체는 그대로 둡니다(F-SET-03 E1) |
| payment | F-PAY-09 월 대사·환불 대조 자료 제공<br>월 합계 | [API-PAY-11](../payment/Payment_API명세서.md#api-pay-11)<br>GET `/internal/payment/monthly-summaries` | F-SET-03 월 정산 확정 2·3단계. 지자체 하나의 수납 건수와 항목 금액·카드 결제액·마일리지 사용액 합계, 환불 건수와 환불 금액·카드 취소액·마일리지 복구액 합계 여덟 값을 받아 settlement 합계와 비교합니다. 지자체마다 따로, 한 번에 10곳(안)씩 부릅니다(D-SET-11) | 그 지자체만 5분(안) 간격으로 3번(안)까지 다시 부릅니다. 그래도 안 되면 그 지자체만 `HOLD`, `NO_RESPONSE`로 두고 다음 날 다시 비교합니다. 다른 지자체의 확정은 기다리지 않습니다(F-SET-03 E1) |
| payment | F-PAY-09 월 대사·환불 대조 자료 제공<br>월 항목 목록 | [API-PAY-12](../payment/Payment_API명세서.md#api-pay-12)<br>GET `/internal/payment/monthly-records` | F-SET-03 월 정산 확정 3단계. 합계가 다르거나 그 달에 대기 환불이 남았을 때만 부릅니다. `recordType=PAYMENT_ITEM`(성공 결제 항목)과 `recordType=REFUND`(완료 환불)를 따로, 수납을 먼저 받고 환불을 다음에 받습니다. 각각 `page.nextCursor`가 `null`이 될 때까지 1,000건(안)씩 이어 받아, settlement에 없는 수납은 F-SET-04 수납 반영, 없는 환불은 F-SET-05 환불 반영과 같은 규칙과 중복 제거 키로 반영한 뒤 합계를 한 번 더 비교합니다(D-SET-10) | 월 합계와 같습니다. 다시 부를 때는 월 합계부터 다시 비교하고, 그래도 다르면 목록을 처음부터 받습니다. 이미 채운 항목은 건너뜁니다. 그날 안에 끝내지 못하면 받은 데까지는 반영한 채로 두고(같은 키라 다시 받아도 한 번만 반영) 그 지자체를 `HOLD`, `NO_RESPONSE`로 둡니다 |

settlement가 이 세 조회에서 쓰는 필드와 저장하는 곳은 아래와 같습니다. 필드 정의는 payment 문서가 원본입니다.

| 조회 | 보내는 값 | 받아 쓰는 필드 → settlement가 쓰는 곳 |
|---|---|---|
| API-PAY-10 | `month` | `data.tenantIds` → 비교 대상 지자체 |
| API-PAY-11 | `tenantId`, `month` | `data.paymentItemCount` → `pay_collect_count`, `data.itemAmountTotal` → `pay_collect_amount`, `data.cardAmountTotal` → `pay_collect_card_amount`, `data.mileageAmountTotal` → `pay_collect_mileage_amount`, `data.refundCount` → `pay_refund_count`, `data.refundAmountTotal` → `pay_refund_amount`, `data.cardCancelAmountTotal` → `pay_refund_card_amount`, `data.mileageRestoreAmountTotal` → `pay_refund_mileage_amount`(`reconciliation_result`). 같은 순서로 `monthly_settlement`의 `collect_count`~`refund_mileage_amount` 여덟 값과 비교 |
| API-PAY-12 `recordType=PAYMENT_ITEM` | `tenantId`, `month`, `recordType`, `cursor`, `size` | `data[].paymentItemId`, `paymentId`, `tenantId`, `itemType`, `closedAt`, `amount`, `cardAmount`, `mileageAmount` → `collection_item`(`source` `RECON`). `page.nextCursor` |
| API-PAY-12 `recordType=REFUND` | 위와 같음 | `data[].refundId`, `paymentItemId`, `paymentId`, `tenantId`, `itemType`, `completedAt`, `amount`, `cardCancelAmount`, `mileageRestoreAmount` → `refund_item` 또는 `pending_refund`(`source` `RECON`). `page.nextCursor` |

- 거래가 없는 지자체·월에 API-PAY-11은 오류가 아니라 건수 0, 합계 `"0"`으로 답합니다. settlement는 그대로 비교합니다.
- API-PAY-10~12의 400(`PAY_PERIOD_INVALID`, `PAY_INVALID_INPUT`, `PAY_CURSOR_INVALID`)은 settlement가 값을 잘못 보낸 것이라 다시 불러도 같습니다. 무응답과 같이 F-SET-03 월 정산 확정 E1로 처리해 그 지자체를 `HOLD`, `NO_RESPONSE`로 두고(지자체 목록이면 `NO_TENANT_LIST`) 다음 날 다시 합니다. `PAY_CURSOR_INVALID`도 같습니다. 다시 부를 때 커서 없이 처음부터 받습니다.
- payment의 월 항목 목록은 결제 항목이 종료 시각과 항목 번호, 환불이 완료 시각과 환불 번호의 오름차순입니다. settlement는 받은 묶음의 번호들을 PK로 찾아 없는 것만 반영합니다. 한 결제의 항목이 두 묶음에 나뉠 수 있어, 묶음의 마지막 항목과 종료 시각이 같은 결제는 다음 묶음까지 받은 뒤 한 트랜잭션으로 반영합니다(D-SET-22). 다음 묶음을 받지 못하면 그 결제는 한 항목도 반영하지 않습니다. payment에 없는데 settlement에만 있는 항목은 목록을 끝까지 받은 뒤 그 지자체·정산월의 번호 집합과 비교해 찾습니다.
- 월 항목 목록의 `closedAt`, `completedAt`이 KST로 요청한 달이 아니면 계약과 다른 답이라 API-PAY-10·11의 다른 달 응답과 같이 무응답으로 처리합니다(F-SET-03 월 정산 확정 E1).
- 월 항목 목록에 담긴 `userId`, `sourceType`, `sourceId`, `sourceItemId`, `refundReasonId`는 읽지 않고 저장하지 않습니다(ERD 4장).
- 조회만 다시 하는 것이라 pod 2개가 각자 3번씩 불러도 결과가 같습니다. 다시 부른 횟수는 저장하지 않고, pod가 죽으면 다음 날 02:00 재확인이 이어받습니다(ERD 3.1).
- 조회 API(2장)는 payment를 부르지 않습니다. payment가 멈춰도 정산 조회는 됩니다.
- Billing F-BIL-09 지자체 이용자 미납 현황과 미수금 조회([API-BIL-13](../billing/Billing_API명세서.md) GET `/admin/billing/receivables`), tenant의 지자체 목록은 화면이 부릅니다. settlement가 부르는 API가 아니라 이 표에 넣지 않았습니다.

## 4. 보내는 이벤트

settlement가 만든 업무 이벤트(EV-SET-번호)는 없습니다. 팀 공통 운영 경보 요청 하나만 보냅니다(기능명세서 0.6).

<a id="ev-com-01" name="ev-com-01"></a>

### 4.1 EV-COM-01 운영 경보 요청

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| central.settlement.ops-alert-requested | causeId | 1 | F-SET-03 월 정산 확정 E2(보류한 날의 7일 뒤, 또는 정산 시작일의 7일 뒤에도 집계 중. 한국 날짜로 셈). F-SET-04 수납 반영 E1·E2와 F-SET-05 환불 반영 E1·E3에서 이상 건을 처음 격리했을 때 | notification → ROOT 운영 채널 |

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| alertType | string | Y | `SET_UNCLOSED_OVERDUE` 7일 뒤에도 확정하지 못한 월 정산, `SET_ANOMALY_ISOLATED` 수납·환불 이상 건 격리 |
| target | string | Y | `ROOT` 고정 |
| occurredAt | string | Y | 02:00 작업이 7일이 된 것을 확인한 시각(`ops_alerted_at`). 이상 건이면 처음 격리한 시각(`first_seen_at`) |
| validUntil | string | Y | 발송 유효 시각. 최초 요청 시각에서 24시간(안) 뒤. 다시 보내도 늘리지 않음 |
| priority | string | Y | 급한 정도. `SET_UNCLOSED_OVERDUE`는 `NORMAL`, `SET_ANOMALY_ISOLATED`는 `URGENT` |
| causeId | string | Y | 원인 번호. 같은 원인에 한 번만 만든 UUIDv7 |
| businessId | string | Y | 업무 번호. 월 정산이면 `{지자체 번호}:{정산월 YYYY-MM}`, 이상 건이면 대상 번호(수납은 항목 번호, 환불은 환불 번호) |
| params | object | Y | 경보 문구에 필요한 값. 개인정보와 회원 번호 없음 |
| params.tenantId | string | 조건부 | 지자체 번호. 이상 건에서 받은 지자체 번호의 형식이 틀리면 생략 |
| params.settlementMonth | string | 조건부 | 정산월 `YYYY-MM`. 이상 건에서 정산월을 구할 수 없으면 생략 |
| params.status | string | 조건부 | `SET_UNCLOSED_OVERDUE`일 때 필수. 경보 시점의 상태 `OPEN` 또는 `HOLD` |
| params.holdReason | string | 조건부 | `SET_UNCLOSED_OVERDUE`이고 상태가 `HOLD`일 때. 보류 사유 코드(API-SET-02의 `holdReason`) |
| params.holdStartedAt | string | 조건부 | `SET_UNCLOSED_OVERDUE`이고 상태가 `HOLD`일 때. 보류 시작 시각 |
| params.targetType | string | 조건부 | `SET_ANOMALY_ISOLATED`일 때 필수. `COLLECTION` 수납 항목, `REFUND` 환불 항목 |
| params.reason | string | 조건부 | `SET_ANOMALY_ISOLATED`일 때 필수. `VALUE_MISMATCH` 번호는 같은데 값이 다름, `INVALID_AMOUNT` 금액 확인 실패, `CLOSED_MONTH` 이미 확정한 달, `ORIGIN_MISMATCH` 환불의 결제 번호·지자체·항목 종류가 원 수납과 다름, `OVER_LIMIT` 누적 취소·복구액이 원 금액을 넘음 |
| params.source | string | 조건부 | `SET_ANOMALY_ISOLATED`일 때 필수. `EVENT` 이벤트로 받음, `RECON` 월 대사에서 채우다 발견 |

- notification은 이 payload를 그대로 읽습니다([Notification API 명세서](../notification/Notification_API명세서.md) 5.4). `target` `ROOT`는 운영 채널로 보내고, 중복은 발신 서비스·`alertType`·`causeId`·지자체로 가립니다.
- 공통 봉투는 공통 규격 4.2를 따릅니다. 봉투의 `tenantId`는 그 월 정산이나 이상 건의 지자체 번호이고, 이상 건에서 지자체 번호를 쓸 수 없으면 `null`입니다. 형식이 틀린 이벤트는 이상 건이 되지 않으므로(5장) 지금은 지자체 번호와 정산월이 늘 있습니다.
- `SET_UNCLOSED_OVERDUE`는 지자체와 정산월마다 한 번만 보냅니다. `monthly_settlement.ops_alerted_at`이 비어 있을 때만 갱신하고, 바뀐 행이 1일 때 같은 트랜잭션에서 아웃박스에 넣습니다. 보류 7일과 집계 중 7일 중 먼저 충족한 쪽으로 한 번이고, 그 뒤 상태가 바뀌어도 다시 보내지 않습니다. 재확인은 계속합니다(D-SET-05).
- `SET_ANOMALY_ISOLATED`는 대상 종류·대상 번호·사유마다 한 번만 보냅니다. `anomaly_case`의 유일 제약(`uq_anom_target`)으로 새로 넣은 행일 때만 아웃박스에 넣고, 같은 건을 다시 받으면 횟수만 올립니다(D-SET-15).
- 순서를 따질 값이 없습니다. 받은 값의 원문(`anomaly_case.received`)과 보류 내용(`holdDetail`)은 경보에 담지 않습니다. 이상 건이면 ROOT가 경보의 `businessId`를 [API-SET-04](#api-set-04)의 `targetId`에 넣어 확인합니다. 월 정산(`SET_UNCLOSED_OVERDUE`)이면 ROOT는 정산 화면을 볼 수 없으므로 경보의 지자체 번호와 정산월을 중앙 MASTER에게 전달하고, 중앙 MASTER가 API-SET-02에서 보류 사유와 내용을 확인합니다(D-SET-21).
- 경보 발행은 정산 처리와 별개입니다. notification이 멈춰도 반영, 확정, 조회는 계속합니다.

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1632021",
  "eventType": "EV-COM-01",
  "schemaVersion": 1,
  "occurredAt": "2026-12-08T02:00:35+09:00",
  "tenantId": "002",
  "payload": {
    "alertType": "SET_UNCLOSED_OVERDUE",
    "target": "ROOT",
    "occurredAt": "2026-12-08T02:00:35+09:00",
    "validUntil": "2026-12-09T02:00:35+09:00",
    "priority": "NORMAL",
    "causeId": "0193d4e7-1da0-7fa4-a501-f4c7b1632022",
    "businessId": "002:2026-11",
    "params": {
      "tenantId": "002",
      "settlementMonth": "2026-11",
      "status": "HOLD",
      "holdReason": "MISMATCH",
      "holdStartedAt": "2026-12-01T02:01:10+09:00"
    }
  }
}
```

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1632031",
  "eventType": "EV-COM-01",
  "schemaVersion": 1,
  "occurredAt": "2026-12-03T10:15:02+09:00",
  "tenantId": "001",
  "payload": {
    "alertType": "SET_ANOMALY_ISOLATED",
    "target": "ROOT",
    "occurredAt": "2026-12-03T10:15:02+09:00",
    "validUntil": "2026-12-04T10:15:02+09:00",
    "priority": "URGENT",
    "causeId": "0193d4e7-1da0-7fa4-a501-f4c7b1632032",
    "businessId": "0193d4e7-1da0-7fa4-a501-f4c7b1632033",
    "params": {
      "tenantId": "001",
      "settlementMonth": "2026-12",
      "targetType": "REFUND",
      "reason": "OVER_LIMIT",
      "source": "EVENT"
    }
  }
}
```

## 5. 받는 이벤트

컨슈머 그룹은 `settlement-central`입니다. 모든 지자체의 이벤트를 처리하고, 지자체는 이벤트 본문의 값으로 확인합니다. payload는 [Payment API 명세서](../payment/Payment_API명세서.md) 4.1·4.2가 정의합니다. 토픽은 `central.payment.payment-closed`와 `central.payment.refund-completed`이고 메시지 키는 둘 다 `paymentId`입니다(부록 B.2).

| 이벤트·원본 링크 | 발행 서비스 | 사용하는 필드 | 중복·순서 판정 | 처리 기능·누락 복구 |
|---|---|---|---|---|
| [EV-PAY-01 결제 종료](../payment/Payment_API명세서.md#ev-pay-01) | 중앙 payment | `paymentId`, `tenantId`, `status`, `closedAt`, `items[].paymentItemId`, `items[].itemType`, `items[].amount`, `items[].cardAmount`, `items[].mileageAmount`. `userId`, `sourceType`, `sourceId`, `items[].sourceItemId`, `mileageLastSeq`는 쓰지 않음 | `status`가 `SUCCEEDED`가 아니면 아무것도 저장하지 않고 끝냄(`FAILED`, `CANCELED`, `EXPIRED`). 성공이면 `items[].paymentItemId`가 중복 제거 키(`pk_collection_item`). 성공인데 `amount`, `cardAmount`, `mileageAmount` 가운데 `null`이 있거나 항목 금액이 0원이면 금액 확인 실패(`INVALID_AMOUNT`)로 격리. 같은 항목을 같은 값으로 다시 받으면 그대로 둠. 번호는 같은데 값이 다르면 이상 건. 항목은 한 번 확정되면 바뀌지 않아 순서를 가릴 것이 없음. `processed_event`는 쓰지 않음 | F-SET-04 수납 반영. 결제 하나를 한 트랜잭션으로 반영하고 그 항목들을 기다리던 대기 환불을 이어서 반영. 한 항목이 이상 건이어도 나머지 항목은 반영(D-SET-22). 놓친 이벤트는 F-SET-03 월 정산 확정이 payment 월 항목 목록(API-PAY-12)에서 같은 키로 채움(D-SET-10). 나중에 그 이벤트가 와도 더하지 않음 |
| [EV-PAY-02 환불 완료](../payment/Payment_API명세서.md#ev-pay-02) | 중앙 payment | `refundId`, `paymentId`, `paymentItemId`, `tenantId`, `itemType`, `amount`, `cardCancelAmount`, `mileageRestoreAmount`, `completedAt`. `refundReasonId`와 `userId`는 쓰지 않음 | `refundId`가 중복 제거 키(`pk_refund_item`, `pk_pending_refund`). `amount`, `cardCancelAmount`, `mileageRestoreAmount` 가운데 `null`이 있으면 금액 확인 실패(`INVALID_AMOUNT`)로 격리. 같은 환불을 같은 값으로 다시 받으면 그대로 둠. 값이 다르면 이상 건. 원 수납보다 먼저 오면 대기 환불로 두었다가 수납 반영 때 이어서 한 번만 차감(D-SET-14). 수납 반영과는 원 결제 항목 단위 트랜잭션 잠금으로 줄을 세움(D-SET-16) | F-SET-05 환불 반영. 놓친 이벤트는 F-SET-03 월 정산 확정이 payment 월 항목 목록에서 같은 키로 채움. 월 대사까지 남은 대기 환불은 F-SET-03이 원 수납을 찾아 채우고, 찾지 못하면 그 달을 보류 |

- 정산월은 이벤트를 받은 시각이나 봉투의 `occurredAt`이 아니라 payload의 `closedAt`·`completedAt`이 속한 KST 달입니다(D-SET-01). 지자체는 payload의 `tenantId`로 확인합니다. 항목 종류 `PASS`·`ARREARS`는 payment의 값과 ERD의 값이 같아 그대로 저장합니다.
- 처리에 실패하면 1초, 5초, 30초, 5분 간격으로 최대 10번 다시 하고 실패 토픽(DLQ)으로 보냅니다(공통 규격 4.3). 실패한 이벤트는 재시도 토픽으로 옮겨 뒤에 온 이벤트를 막지 않습니다. 실패 토픽으로 간 이벤트에 settlement가 운영 경보 요청을 따로 만들지 않습니다. 적재 감시와 알림은 인프라 경보에 맡기고, 빠진 수납·환불은 F-SET-03 월 정산 확정이 payment 항목 목록에서 채웁니다(D-SET-18). 이상 건 격리는 실패가 아니라 정상 처리로 끝냅니다. 재시도하지 않고 수신 완료로 처리합니다.
- 번호·지자체·시각·상태·항목 종류가 없거나 형식이 틀린 이벤트, 금액이 정수가 아닌 이벤트, 봉투와 payload의 지자체가 다른 이벤트, 성공인데 항목이 없는 결제 종료는 다시 해도 같은 실패라 재시도 없이 바로 실패 토픽으로 보냅니다(공통 규격 4.3). 이상 건으로는 남기지 않고, 빠진 수납·환불은 F-SET-03 월 정산 확정이 채웁니다(D-SET-18).
- 이미 확정한 달로 들어온 이벤트는 반영하지 않고 이상 건(`CLOSED_MONTH`)으로 남깁니다(F-SET-04 E2, F-SET-05 E3).
- 지자체 상태 변경(EV-TNT-02)은 받지 않습니다. 운영 중지·종료 뒤의 미납 납부와 환불도 같은 규칙으로 반영합니다(D-SET-06). EV-PAY-03 환불 실패와 mileage의 이벤트도 받지 않습니다.

## 6. 오류 코드 전체

settlement가 돌려주는 오류는 조회 API의 입력 오류와 소속 지자체 오류뿐입니다. 401, 역할이 맞지 않는 403, 429는 Gateway가 답합니다. 스케줄과 이벤트 처리의 예외는 1.3의 상태값과 경보로 드러납니다.

```json
{
  "code": "SET_INVALID_MONTH_RANGE",
  "message": "조회 기간은 12개월 이내로 선택해 주세요.",
  "requestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632041"
}
```

| 코드 | HTTP | 시민·호출자 안내 | API·예외 | 재시도 |
|---|---|---|---|---|
| SET_INVALID_MONTH_RANGE | 400 | 조회 기간은 12개월 이내로 선택해 주세요. | API-SET-01 F-SET-01 E1<br>API-SET-02·03 F-SET-02 E1 | 기간을 고쳐 다시 요청 |
| SET_INVALID_FILTER | 400 | 조회 조건을 확인해 주세요. | API-SET-02·03 F-SET-02 E1<br>API-SET-04 F-SET-06 E1 | 조건을 고쳐 다시 요청 |
| SET_INVALID_CURSOR | 400 | 목록을 처음부터 다시 조회해 주세요. | API-SET-02 F-SET-02 E1<br>API-SET-04 F-SET-06 E1 | 커서 없이 첫 페이지부터 |
| SET_FORBIDDEN | 403 | 조회 권한이 없습니다. | API-SET-01 F-SET-01 E1 | 다시 시도하지 않음 |

## 7. 미정

| 질문 | 영향받는 API·이벤트 | 협의 대상 | 확정 시점 |
|---|---|---|---|
| 보류 내용(`holdDetail`)의 항목 상한 100건(안)과 이상 건 목록의 페이지 크기 기본 50(안)·최대 200(안) | API-SET-02·04 | 규성, 화면 | 부하 측정 뒤 |
| 중앙 목록의 페이지 크기 기본 50(안)·최대 200(안)과 정렬. 지자체 100곳 × 12개월이면 1,200건 | API-SET-02 | 규성, 화면 | 화면 설계 때 |
| 실패 토픽(DLQ) 적재를 감시해 알리는 인프라 경보의 조건과 수신자. settlement는 경보를 만들지 않음(D-SET-18) | 5장 | 인프라팀 | 배포 설계 때 |
| 이상 건을 ROOT가 확인한 뒤의 운영 절차. 조회(API-SET-04)만 있고 처리 기능은 두지 않음(D-SET-15·17). payment 쪽 값이 바로잡히지 않으면 그 달은 보류로 남음 | API-SET-04, 4.1 | 기획·운영 | 운영 절차를 정할 때 |
| 집계 중·보류·확정의 화면 표기와 '조회 시점 미수금' 표시(기능명세서 5.2) | API-SET-01~03 | 화면 | 화면 설계 때 |
