# 마일리지(mileage) 서비스 API 명세서

> [공통 규격](../공통_API·DB규격.md) 1~6장과 8장을 적용합니다. 외부 API 10개 · 내부 API 4개 · 보내는 이벤트 2개 · 받는 이벤트 6개

- 담당 · 최규성 · 작성일 2026-12-19
- 기준 · [마일리지 기능명세서](./Mileage_기능명세서.md) 0.6·부록 B.4 / 커밋 `e24e18a` / [마일리지 ERD](./Mileage_ERD.md) · [SQL](./Mileage_ERD.sql)
- 경로 · Gateway가 외부 요청에서 `/api`를 뗀 뒤의 서비스 경로입니다. 중앙 서비스라 내부 호출은 `http://mileage.central`로 받습니다
- 이 문서에서 정한 구현 기준 · 필드 이름과 오류 코드, 시민 지도용 대여소별 대상 조회를 조회 전용 POST로 받는 것(`POST /mileage/station-target-queries`, 200곳(안)), 저장 결과 조회의 경로(`POST /internal/mileage/migration-result-queries`), 관리자 저장의 `expected…` 대조값, 예산 현황 조회를 한 회계연도 안의 연월 범위로 받는 것, 내역 목록의 커서 방식, 정책 효과 조회 기간 상한 366일(안), 내부 호출의 `Idempotency-Key` 구성, 이관 저장·정정의 최종 거절을 200의 `outcome`으로 답하는 것, 이벤트 토픽 이름과 알림 요청의 `alertType`·`causeId`·`validUntil`(안)입니다. 계약에 영향이 큰 것은 7장에 적었습니다

"(안)"은 기능명세서의 제안값을 그대로 옮긴 것입니다. 기능명세서 예외 흐름의 번호(E1 등)는 오류 표와 응답 표에 붙였습니다.

## 1. API 목록

기능명세서 부록 B.4와 0.6을 옮겼습니다. payment가 부르는 것은 보류(API-MIL-11) 하나입니다. 사용 확정과 보류 해제는 호출이 아니라 결제 종료(EV-PAY-01) 수신으로 처리합니다(5장). API-MIL-15는 철거 전 확인(Tenant F-TNT-12 정리 확인)이 적립 대조의 '마감 날짜까지 대조 완료' 기록을 읽는 조회입니다(D-MIL-44, [Tenant API 명세서](../tenant/Tenant_API명세서.md) 3.5).

| 번호 | 메서드 | 경로 | 호출자 | 기능 | 멱등 키 |
|---|---|---|---|---|---|
| API-MIL-01 | GET | `/central/mileage/rules` | 중앙 MASTER·GENERAL | F-MIL-01 마일리지 지급 기준 관리 · 기준과 이력 조회 | 없음 |
| API-MIL-02 | PUT | `/central/mileage/rules` | 중앙 MASTER | F-MIL-01 마일리지 지급 기준 관리 · 기준 설정 | `expectedRuleId` 대조 |
| API-MIL-03 | GET | `/central/mileage/budgets` | 중앙 MASTER·GENERAL | F-MIL-02 마일리지 총예산·지자체 월 예산 관리 · 집행 현황 조회 | 없음 |
| API-MIL-04 | PUT | `/central/mileage/budgets` | 중앙 MASTER | F-MIL-02 마일리지 총예산·지자체 월 예산 관리 · 당월 지자체 예산 조정 | `expectedAllocated` 대조 |
| API-MIL-05 | PUT | `/central/mileage/annual-budgets` | 중앙 MASTER | F-MIL-02 마일리지 총예산·지자체 월 예산 관리 · 총예산 등록·변경 | `expectedTotalBudget` 대조 |
| API-MIL-06 | GET | `/me/mileage` | 시민 본인 | F-MIL-03 내 마일리지 조회 | 없음 |
| API-MIL-07 | POST | `/mileage/station-target-queries` | 시민(비로그인 포함)·관리자 | F-MIL-04 정책 효과 · 화면용 마일리지 조회 · 대여소별 대상 | 없음 · 조회 전용 |
| API-MIL-08 | GET | `/me/mileage/rentals/{rentalId}` | 시민 본인 | F-MIL-04 정책 효과 · 화면용 마일리지 조회 · 대여별 적립 내역 | 없음 |
| API-MIL-09 | GET | `/admin/mileage/summary` | 지자체 MASTER·GENERAL | F-MIL-04 정책 효과 · 화면용 마일리지 조회 · 소속 지자체 집계 | 없음 |
| API-MIL-10 | GET | `/central/mileage/summary` | 중앙 MASTER·GENERAL | F-MIL-04 정책 효과 · 화면용 마일리지 조회 · 지자체별 집계 | 없음 |
| API-MIL-11 | POST | `/internal/mileage/reservations` | payment | F-MIL-07 결제 마일리지 보류 · 확정 · 복구 · 승인 요청 때 보류 | Idempotency-Key · 결제 번호와 요청 차수 |
| API-MIL-12 | POST | `/internal/mileage/migrations` | integration | F-MIL-13 기존 서비스 마일리지 이관 저장 · 금액 정정 · 이관 저장 | Idempotency-Key · 반영 요청 번호 |
| API-MIL-13 | POST | `/internal/mileage/migrations/{migrationId}/adjustments` | integration | F-MIL-13 기존 서비스 마일리지 이관 저장 · 금액 정정 · 금액 정정 | Idempotency-Key · 정정 요청 번호 |
| API-MIL-14 | POST | `/internal/mileage/migration-result-queries` | integration, tenant | F-MIL-13 기존 서비스 마일리지 이관 저장 · 금액 정정 · 저장 결과 조회 | 없음 · 조회 전용 |
| API-MIL-15 | GET | `/internal/mileage/recon-scopes/{tenantId}` | tenant | F-MIL-12 적립 대조(E2의 대조 마감 결과 제공, D-MIL-34·44) | 없음 |

### 1.1 HTTP 요청이 없는 기능

스케줄은 ShedLock으로 한 pod만 실행합니다([공통 규격 10장](../공통_API·DB규격.md#10-공통-테이블) `shedlock`). 잠금이 풀린 뒤 다시 돌아도 '할 일이 남은 행'을 찾아 조건을 건 갱신과 유일 제약으로 끝내므로 결과가 같습니다(ERD 3장).

| 기능 | 시작 계기·주기 | 복수 pod에서 한 번만 되게 하는 방법 |
|---|---|---|
| F-MIL-05 마일리지 대상 대여소 판정 | EV-PRD-01·EV-TNT-02 수신, 월 예산 증액(API-MIL-04)과 자동 배정 뒤 재판정, 하루 한 번 지자체 상태 사본 대조(F-MIL-12 적립 대조와 같은 때) | 정책은 `tenant_policy.last_policy_seq`보다 큰 순번만 반영. 일괄 변경은 `uq_target_decision`. 사본은 최신 변경 번호·현재 적용 번호가 더 클 때만 갱신 |
| F-MIL-06 반납 완료 마일리지 적립 | EV-RNT-03 수신, 배정 저장 뒤 적립 대기 처리(F-MIL-10 지자체 월 예산 자동 배정), 이력 복구 뒤 재개(F-MIL-12 적립 대조) | `pk_rental_earn`으로 대여 번호당 한 행. 대여 행 잠금 뒤 `status = 'WAITING'` 조건 갱신. 적립은 `uq_ledger_earn` |
| F-MIL-07 결제 마일리지 보류 · 확정 · 복구 | EV-PAY-01·EV-PAY-02 수신 | `payment_mileage.is_closed` 조건 갱신, `uq_ledger_use`, `uq_ledger_refund` |
| F-MIL-08 미종결 결제 보류 자동 대사 | 1분마다. 보류 뒤 5분이 지나고 다음 확인 시각이 된 건을 지자체별로 번갈아 최대 100건(안) | 끝내기는 `payment_mileage.is_closed` 조건 갱신. 미루기는 `check_count = 읽은 값` 조건 갱신 |
| F-MIL-09 회원 탈퇴 마일리지 소멸 | EV-ACC-04 수신 | 회원 계정 행 잠금 뒤 `NOT is_withdrawn` 조건 갱신, `uq_ledger_withdrawal` |
| F-MIL-10 지자체 월 예산 자동 배정 | 매월 1일 00:00 KST, 빠진 곳 채우기 1분마다, 총예산 등록(API-MIL-05) | 계획은 `pk_month_plan`에 `ON CONFLICT DO NOTHING`. 지자체별 저장은 `NOT is_saved` 조건 갱신과 `pk_tenant_month_budget` |
| F-MIL-11 환불 복구 대조 | 매일 03:00 KST(안). 실패한 지자체는 5분(안) 뒤 다시 | `pk_refund_reconcile`, 빠진 환불은 `uq_ledger_refund`, 불일치 경보는 `status = 'PENDING'` 조건 갱신이 1행일 때만(E2), 지연 경보는 `delay_alerted_at IS NULL` 조건 갱신이 1행일 때만(E1) |
| F-MIL-12 적립 대조 | 매일 03:30 KST(안). 지자체마다 시각을 나눔 | `pk_earn_reconcile_day`, 빠진 대여 종료는 `pk_rental_earn`, 보완은 `pk_earn_recheck`, 마감·제외는 `status = 'ACTIVE'` 조건 갱신 |

### 1.2 요청과 응답의 공통 기준

- 외부 요청은 Gateway가 로그인·역할·세션을 확인하고 신뢰 헤더(`X-User-ID`, `X-User-Role`, `X-User-Tenant-ID`, `X-Request-ID`)를 붙여 넘깁니다([Gateway 기능명세서](../gateway/Gateway_기능명세서.md) R-GWY-01·02, D-GWY-26). API별 역할은 Gateway가 확인하고, mileage는 본인 데이터인지와 자료·본문을 봐야 아는 권한만 확인합니다. 역할 코드는 account의 `CENTRAL_MASTER`, `CENTRAL_GENERAL`, `TENANT_MASTER`, `TENANT_GENERAL`, `CITIZEN`입니다
- mileage는 중앙 서비스입니다. 대상 지자체는 `X-Tenant-ID`가 아니라 쿼리나 본문의 `tenantId`로 받습니다. 지자체 관리자의 조회(API-MIL-09)는 `X-User-Tenant-ID`로 고정합니다
- 번호는 문자열입니다. 단건 포인트(`amount`, 한도, 지급액)는 JSON 정수, DB의 `bigint`에 해당하는 잔액·예산·누계·합계는 10진 문자열입니다(공통 규격 1장). 요청 차수·버전·순번은 JSON 정수입니다
- 시각은 ISO 8601 한국 시간, 날짜는 `YYYY-MM-DD`, 대상 연월은 `YYYY-MM`, 회계연도는 정수 `YYYY`입니다. 날짜와 달은 한국 시간으로 나눕니다
- 중앙 관리자 응답에는 회원 번호와 개별 이용 내역을 넣지 않습니다(R-MIL-05)
- 내부 API는 `X-Internal-Service`, `X-Internal-Token`을 확인합니다. 기본 제한 시간은 3초이고, 호출받은 요청 안에서 다른 서비스를 부르지 않습니다(공통 규격 3.2)
- 실패 응답은 공통 규격 6장의 `code`, `message`, `requestId`입니다. 금액 안내가 필요한 거절은 `message`에 담습니다

## 2. 외부 API

<a id="api-mil-01" name="api-mil-01"></a>

### 2.1 API-MIL-01 지급 기준과 이력 조회

- GET `/central/mileage/rules` · F-MIL-01 마일리지 지급 기준 관리(기본 흐름 1, A1) · D-MIL-02·14
- 중앙 MASTER·GENERAL. 지금 유효한 기준과 변경 이력을 최신순으로 줍니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| query | size | integer | N | 이력 한 번에 받을 건수 | 기본 20, 최대 50 |
| query | cursor | string | N | 다음 이력 위치 | 서버가 준 값 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.current | object | N | 지금 유효한 기준. 배포 때 넣은 첫 기준이 있어 비지 않음 |
| 200 | data.current.ruleId | string | N | 기준 번호 |
| 200 | data.current.minPayout | integer | N | 최소 지급 기준(P) |
| 200 | data.current.maxPayout | integer | N | 건당 최대 지급 상한(P) |
| 200 | data.current.rideLimit | integer | N | 1회 적립 한도(P). 대여 건과 반납 건의 합 |
| 200 | data.current.dailyLimit | integer | N | 하루 적립 한도(P) |
| 200 | data.current.monthlyLimit | integer | N | 한 달 적립 한도(P) |
| 200 | data.current.changeReason | string | Y | 변경 사유 |
| 200 | data.current.effectiveAt | string | N | 적용 시각 |
| 200 | data.history | object[] | N | 변경 이력. `data.current`와 같은 필드, 최신순. 지금 기준도 첫 줄에 포함 |
| 200 | page.nextCursor | string | Y | 다음 위치. 더 없으면 null |
| 200 | page.size | integer | N | 적용한 건수 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 403 | MIL_FORBIDDEN | 중앙 MASTER·GENERAL이 아님 | R-MIL-01 |

```http
GET /central/mileage/rules?size=20 HTTP/1.1
Authorization: Bearer <access-token>
```

```json
{
  "data": {
    "current": {
      "ruleId": "0193d4e7-1da0-7fa4-a501-f4c7b1632001",
      "minPayout": 10,
      "maxPayout": 300,
      "rideLimit": 300,
      "dailyLimit": 600,
      "monthlyLimit": 6000,
      "changeReason": null,
      "effectiveAt": "2026-12-01T00:00:00+09:00"
    },
    "history": [
      {
        "ruleId": "0193d4e7-1da0-7fa4-a501-f4c7b1632001",
        "minPayout": 10,
        "maxPayout": 300,
        "rideLimit": 300,
        "dailyLimit": 600,
        "monthlyLimit": 6000,
        "changeReason": null,
        "effectiveAt": "2026-12-01T00:00:00+09:00"
      }
    ]
  },
  "page": { "nextCursor": null, "size": 20 }
}
```

<a id="api-mil-02" name="api-mil-02"></a>

### 2.2 API-MIL-02 지급 기준 설정

- PUT `/central/mileage/rules` · F-MIL-01 마일리지 지급 기준 관리(기본 흐름 2~4) · D-MIL-02·14
- 중앙 MASTER만. 기존 기준을 고치지 않고 새 기준을 이력으로 넣습니다. 새 기준은 저장한 시각부터 이후의 판정(F-MIL-05 마일리지 대상 대여소 판정)과 적립(F-MIL-06 반납 완료 마일리지 적립)에 쓰입니다(P1).
- 화면이 읽은 기준 번호를 `expectedRuleId`로 보냅니다. 그사이 다른 저장이 있었으면 거절합니다. 같은 값으로 다시 저장해도 새 이력이 한 줄 생기므로 응답을 받지 못했으면 API-MIL-01로 먼저 확인합니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| body | minPayout | integer | Y | 최소 지급 기준(P) | 1 이상 |
| body | maxPayout | integer | Y | 건당 최대 지급 상한(P) | `minPayout` 이상, `rideLimit` 이하 |
| body | rideLimit | integer | Y | 1회 적립 한도(P) | `maxPayout` 이상 |
| body | dailyLimit | integer | Y | 하루 적립 한도(P) | `rideLimit` 이상 |
| body | monthlyLimit | integer | Y | 한 달 적립 한도(P) | `dailyLimit` 이상 |
| body | changeReason | string | N | 변경 사유 | 최대 300자 |
| body | expectedRuleId | string | Y | 화면이 읽은 지금 기준 번호 | UUIDv7 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data | object | N | 저장한 새 기준. API-MIL-01의 `data.current`와 같은 필드 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | MIL_RULE_RANGE_INVALID | 최소 기준이 1P 미만, 최대 상한이 최소 기준 미만이거나 1회 한도 초과, `1회 ≤ 하루 ≤ 한 달` 위반 | F-MIL-01 E1 |
| 403 | MIL_FORBIDDEN | 중앙 MASTER가 아님 | R-MIL-01 |
| 409 | MIL_RULE_CHANGED | `expectedRuleId`가 지금 기준과 다름 | 동시 저장(ERD 5장) |

```http
PUT /central/mileage/rules HTTP/1.1
Authorization: Bearer <access-token>
Content-Type: application/json

{"minPayout":10,"maxPayout":200,"rideLimit":300,"dailyLimit":600,"monthlyLimit":6000,"changeReason":"실험 금액 조정","expectedRuleId":"0193d4e7-1da0-7fa4-a501-f4c7b1632001"}
```

```json
{
  "data": {
    "ruleId": "0193d4e7-1da0-7fa4-a501-f4c7b1632002",
    "minPayout": 10,
    "maxPayout": 200,
    "rideLimit": 300,
    "dailyLimit": 600,
    "monthlyLimit": 6000,
    "changeReason": "실험 금액 조정",
    "effectiveAt": "2026-12-19T10:00:00+09:00"
  }
}
```

<a id="api-mil-03" name="api-mil-03"></a>

### 2.3 API-MIL-03 예산 집행 현황 조회

- GET `/central/mileage/budgets` · F-MIL-02 마일리지 총예산·지자체 월 예산 관리(기본 흐름 1, A1) · D-MIL-01·12·15·28
- 중앙 MASTER·GENERAL. 한 회계연도 안의 연월 범위로 조회합니다. 회계연도 남은 예산과 미배정 남은 예산은 조회할 때 계산합니다. 지자체 수 × 12달 이하라 나눠 받지 않습니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| query | fromMonth | string | Y | 조회 시작 연월 | `YYYY-MM`. `toMonth`보다 늦지 않음 |
| query | toMonth | string | Y | 조회 끝 연월(포함) | `YYYY-MM`. `fromMonth`와 같은 회계연도 |
| query | tenantId | string | N | 지자체 하나만 볼 때 | 숫자 3자리 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.annual.fiscalYear | integer | N | 회계연도 |
| 200 | data.annual.totalBudget | string | Y | 총예산(P). 등록 전이면 null |
| 200 | data.annual.remainingBudget | string | Y | 회계연도 남은 예산(P) = 총예산 − 그 연도 지급 총액 + 적립분 소멸 총액. 총예산 등록 전이면 null |
| 200 | data.annual.unallocatedRemaining | string | Y | 미배정 남은 예산(P). 올해 회계연도일 때만, 그 밖은 null |
| 200 | data.annual.expiredEarnedTotal | string | N | 회계연도 적립분 소멸 총액(P, 전국) |
| 200 | data.annual.registeredAt | string | Y | 총예산을 처음 등록한 시각 |
| 200 | data.annual.changedAt | string | Y | 총예산을 마지막으로 바꾼 시각 |
| 200 | data.months | object[] | N | 달마다 한 줄. 연월 오름차순 |
| 200 | data.months[].targetMonth | string | N | 대상 연월 |
| 200 | data.months[].planStatus | string | Y | PLANNED 계획 저장됨, NO_BUDGET 총예산 없음, 계획 전이면 null |
| 200 | data.months[].nationalLimit | string | Y | 그달 전국 한도(P) |
| 200 | data.months[].allocated | string | N | 그달 배정 예산의 전국 합계(P) |
| 200 | data.months[].paidTotal | string | N | 지급 총액의 전국 합계(P) |
| 200 | data.months[].usedTotal | string | N | 사용 총액(환불 차감)의 전국 합계(P). 음수일 수 있음 |
| 200 | data.months[].potentialTotal | string | N | 잠재 지급액의 전국 합계(P) |
| 200 | data.months[].tenants | object[] | N | 지자체별 줄. 지자체 번호 오름차순. `tenantId`를 주면 그 지자체만 |
| 200 | data.months[].tenants[].tenantId | string | N | 지자체 번호 |
| 200 | data.months[].tenants[].allocated | string | Y | 배정 예산(P). 계획에 있는데 저장 전이거나 예산 없이 사용·환불만 있으면 null |
| 200 | data.months[].tenants[].allocType | string | Y | AUTO 자동, ADJUSTED 조정 |
| 200 | data.months[].tenants[].plannedAmount | string | Y | 월 배정 계획의 배정액(P). 계획에 없으면 null |
| 200 | data.months[].tenants[].paidTotal | string | N | 지급 총액(P) |
| 200 | data.months[].tenants[].usedTotal | string | N | 사용 총액(P, 환불 차감) |
| 200 | data.months[].tenants[].potentialTotal | string | N | 잠재 지급액(P) |
| 200 | data.months[].tenants[].exhaustionRate | number | Y | 소진율(%) = 지급 총액 ÷ 배정 예산 × 100, 소수 첫째 자리까지. 배정 예산이 없거나 0이면 null |
| 200 | data.months[].tenants[].status | string | Y | NORMAL 정상, EXHAUSTED 소진 중단(적립 중단) |
| 200 | data.months[].tenants[].exhaustedAt | string | Y | 마지막으로 소진 중단이 된 시각 |
| 200 | data.migrationTotals | object[] | N | 지자체별 이관 집계. 월 예산·남은 예산과 분리한 참고 지표 |
| 200 | data.migrationTotals[].tenantId | string | N | 옮겨 온 지자체 번호 |
| 200 | data.migrationTotals[].migratedTotal | string | N | 이관 가용 누적액(P) |
| 200 | data.migrationTotals[].expiredTotal | string | N | 이관 소멸 총액(P) |
| 200 | data.migratedUnusedTotal | string | N | 전국 이관 미사용 잔액 합계(P, 결제 보류 중인 이관분 포함). 조회 조건의 `tenantId`와 무관한 전국 참고 지표(D-MIL-49) |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | MIL_PERIOD_INVALID | 시작이 끝보다 늦음, 두 연월의 회계연도가 다름 | F-MIL-02 E2 |
| 403 | MIL_FORBIDDEN | 중앙 MASTER·GENERAL이 아님 | R-MIL-01 |

```http
GET /central/mileage/budgets?fromMonth=2026-12&toMonth=2026-12 HTTP/1.1
Authorization: Bearer <access-token>
```

```json
{
  "data": {
    "annual": {
      "fiscalYear": 2026,
      "totalBudget": "120000000",
      "remainingBudget": "9500000",
      "unallocatedRemaining": "1200000",
      "expiredEarnedTotal": "3400",
      "registeredAt": "2026-01-02T09:00:00+09:00",
      "changedAt": null
    },
    "months": [
      {
        "targetMonth": "2026-12",
        "planStatus": "PLANNED",
        "nationalLimit": "10000000",
        "allocated": "10000000",
        "paidTotal": "1700000",
        "usedTotal": "820000",
        "potentialTotal": "2100000",
        "tenants": [
          {
            "tenantId": "001",
            "allocated": "7000000",
            "allocType": "AUTO",
            "plannedAmount": "7000000",
            "paidTotal": "1700000",
            "usedTotal": "820000",
            "potentialTotal": "2100000",
            "exhaustionRate": 24.3,
            "status": "NORMAL",
            "exhaustedAt": null
          }
        ]
      }
    ],
    "migrationTotals": [
      { "tenantId": "001", "migratedTotal": "5400000", "expiredTotal": "12000" }
    ],
    "migratedUnusedTotal": "4120000"
  }
}
```

<a id="api-mil-04" name="api-mil-04"></a>

### 2.4 API-MIL-04 당월 지자체 예산 조정

- PUT `/central/mileage/budgets` · F-MIL-02 마일리지 총예산·지자체 월 예산 관리(기본 흐름 2~4, A2, A3) · D-MIL-01·03·19·20·38
- 중앙 MASTER만. 지자체가 있는지와 상태는 지자체 상태 사본으로 확인하고 tenant를 부르지 않습니다(D-MIL-19). 월 배정 계획에 없는 지자체(달 중간에 활성이 된 곳)는 이 요청으로 예산을 처음 넣을 수 있습니다.
- 저장 뒤 남은 금액이 최소 지급 기준보다 적으면 `status`가 EXHAUSTED로 바뀌고(A2) EV-MIL-02(소진)를 한 번 넣습니다. 소진 중단 중에 증액해 기준 이상이 되면 NORMAL로 돌아옵니다(A3). 두 경우 모두 정상 응답입니다. 대여소 대상의 일괄 변경은 응답과 따로 진행합니다(D-MIL-21).
- 화면이 읽은 배정 예산을 `expectedAllocated`로 보냅니다(예산이 없던 지자체는 null). 응답을 받지 못했으면 같은 본문으로 다시 보냅니다. 이미 반영됐으면 MIL_BUDGET_CHANGED가 오므로 API-MIL-03으로 확인합니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| body | tenantId | string | Y | 지자체 번호 | 숫자 3자리 |
| body | targetMonth | string | Y | 대상 연월 | `YYYY-MM`. 요청을 처리하는 시각의 달(KST)과 같아야 함 |
| body | allocated | string | Y | 조정 후 당월 예산(P) | 0 이상의 정수 문자열 |
| body | changeReason | string | N | 변경 사유 | 최대 300자 |
| body | expectedAllocated | string | 조건부 | 화면이 읽은 배정 예산(P) | 예산이 없던 지자체면 null |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.tenantId | string | N | 지자체 번호 |
| 200 | data.targetMonth | string | N | 대상 연월 |
| 200 | data.allocated | string | N | 저장한 배정 예산(P) |
| 200 | data.allocType | string | N | ADJUSTED |
| 200 | data.paidTotal | string | N | 그달 지급 총액(P) |
| 200 | data.status | string | N | NORMAL 정상(A3 포함), EXHAUSTED 소진 중단(A2) |
| 200 | data.unallocatedRemaining | string | N | 저장 뒤의 미배정 남은 예산(P) |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | MIL_BUDGET_AMOUNT_INVALID | 음수이거나 정수가 아닌 금액 | F-MIL-02 E2 |
| 400 | MIL_TARGET_MONTH_INVALID | 대상 연월이 당월이 아님 | F-MIL-02 E2 |
| 403 | MIL_FORBIDDEN | 중앙 MASTER가 아님 | R-MIL-01 |
| 409 | MIL_TENANT_ENDED | 운영 종료 지자체 | F-MIL-02 E1 |
| 409 | MIL_BUDGET_BELOW_PAID | 그달 이미 지급한 금액보다 작은 조정 | F-MIL-02 E2 |
| 409 | MIL_BUDGET_NOT_READY | 지자체 상태 사본에 없음, 그달 월 배정 계획이 아직 없음, 계획에 있는데 배정 저장 전 | F-MIL-02 E3 |
| 409 | MIL_UNALLOCATED_EXCEEDED | 증액분이 미배정 남은 예산보다 큼. `message`에 미배정 남은 예산을 담음 | F-MIL-02 E4 |
| 409 | MIL_BUDGET_CHANGED | `expectedAllocated`가 지금 값과 다름 | 동시 저장(ERD 3.6) |

```http
PUT /central/mileage/budgets HTTP/1.1
Authorization: Bearer <access-token>
Content-Type: application/json

{"tenantId":"001","targetMonth":"2026-12","allocated":"8000000","changeReason":"연말 이용 증가","expectedAllocated":"7000000"}
```

```json
{
  "data": {
    "tenantId": "001",
    "targetMonth": "2026-12",
    "allocated": "8000000",
    "allocType": "ADJUSTED",
    "paidTotal": "1700000",
    "status": "NORMAL",
    "unallocatedRemaining": "200000"
  }
}
```

<a id="api-mil-05" name="api-mil-05"></a>

### 2.5 API-MIL-05 총예산 등록·변경

- PUT `/central/mileage/annual-budgets` · F-MIL-02 마일리지 총예산·지자체 월 예산 관리(A4) · D-MIL-15
- 중앙 MASTER만. 이미 배정한 달은 그대로 두고 다음 달 1일 배정부터 반영합니다. 그달 자동 배정이 총예산이 없어 건너뛰어졌으면 저장과 함께 F-MIL-10 지자체 월 예산 자동 배정을 시작합니다. 배정 저장은 지자체마다 따로 이어지므로 응답 시점에는 끝나지 않았을 수 있습니다.
- 화면이 읽은 총예산을 `expectedTotalBudget`으로 보냅니다(등록 전이면 null).

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| body | fiscalYear | integer | Y | 회계연도 | `YYYY`. 올해 이상 |
| body | totalBudget | string | Y | 총예산(P) | 0 이상의 정수 문자열 |
| body | changeReason | string | N | 변경 사유 | 최대 300자 |
| body | expectedTotalBudget | string | 조건부 | 화면이 읽은 총예산(P) | 등록 전이면 null |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.fiscalYear | integer | N | 회계연도 |
| 200 | data.totalBudget | string | N | 저장한 총예산(P) |
| 200 | data.remainingBudget | string | N | 회계연도 남은 예산(P) |
| 200 | data.unallocatedRemaining | string | Y | 미배정 남은 예산(P). 올해 회계연도일 때만 |
| 200 | data.changeType | string | N | REGISTER 최초 등록, CHANGE 변경 |
| 200 | data.isAllocationStarted | boolean | N | 미등록으로 빠진 당월 배정을 이 저장으로 시작했는지 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | MIL_BUDGET_AMOUNT_INVALID | 음수이거나 정수가 아닌 금액 | F-MIL-02 E2 |
| 400 | MIL_FISCAL_YEAR_INVALID | 지난 회계연도 | F-MIL-02 E2 |
| 403 | MIL_FORBIDDEN | 중앙 MASTER가 아님 | R-MIL-01 |
| 409 | MIL_UNALLOCATED_EXCEEDED | 총예산을 줄여 미배정 남은 예산이 음수가 됨. `message`에 미배정 남은 예산을 담음 | F-MIL-02 E4 |
| 409 | MIL_BUDGET_CHANGED | `expectedTotalBudget`이 지금 값과 다름 | 동시 저장(ERD 3.2) |

```http
PUT /central/mileage/annual-budgets HTTP/1.1
Authorization: Bearer <access-token>
Content-Type: application/json

{"fiscalYear":2027,"totalBudget":"120000000","changeReason":null,"expectedTotalBudget":null}
```

```json
{
  "data": {
    "fiscalYear": 2027,
    "totalBudget": "120000000",
    "remainingBudget": "120000000",
    "unallocatedRemaining": null,
    "changeType": "REGISTER",
    "isAllocationStarted": false
  }
}
```

<a id="api-mil-06" name="api-mil-06"></a>

### 2.6 API-MIL-06 내 마일리지 조회

- GET `/me/mileage` · F-MIL-03 내 마일리지 조회 · D-MIL-04·14
- 시민 본인(`X-User-ID`). 잔액은 전국 통합 하나로 주고 적립분·이관분 분담은 내보내지 않습니다. 실제 적립 0P는 내역에 없습니다(D-MIL-04). 내역은 발생 최신순입니다.
- 탈퇴가 확정된 회원은 Gateway에서 세션이 끝나 이 조회를 부를 수 없습니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| query | from | string | N | 내역 조회 시작일 | `YYYY-MM-DD`. `to`보다 늦지 않음 |
| query | to | string | N | 내역 조회 종료일(포함) | `YYYY-MM-DD` |
| query | entryType | string | N | 내역 구분 필터 | EARN, MIGRATE, MIGRATE_ADJUST, USE, REFUND_RESTORE, EXPIRE 중 하나 |
| query | size | integer | N | 한 번에 받을 건수 | 기본 20, 최대 50 |
| query | cursor | string | N | 다음 위치 | 서버가 준 값. 조건을 바꾸면 처음부터 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.summary.availableBalance | string | N | 사용 가능 잔액(P) = 총 잔액 − 결제 보류액 |
| 200 | data.summary.totalBalance | string | N | 총 잔액(P). 적립 잔액과 이관 가용 잔액의 합 |
| 200 | data.summary.heldAmount | string | N | 결제 보류액(P) |
| 200 | data.summary.rideLimit | integer | N | 1회 한도(P) |
| 200 | data.summary.dailyLimit | integer | N | 하루 한도(P) |
| 200 | data.summary.monthlyLimit | integer | N | 한 달 한도(P) |
| 200 | data.summary.todayEarned | integer | N | 오늘 누적 적립액(P). 반납 확정 날짜 기준. 이관 포인트는 세지 않음 |
| 200 | data.summary.todayRemaining | integer | N | 오늘 남은 한도(P) |
| 200 | data.summary.monthEarned | integer | N | 이번 달 누적 적립액(P) |
| 200 | data.summary.monthRemaining | integer | N | 이번 달 남은 한도(P) |
| 200 | data.entries | object[] | N | 마일리지 내역. 없으면 빈 배열 |
| 200 | data.entries[].entryId | string | N | 내역 번호 |
| 200 | data.entries[].entryType | string | N | EARN 적립, MIGRATE 이관, MIGRATE_ADJUST 이관 정정, USE 사용, REFUND_RESTORE 환불 복구, EXPIRE 소멸 |
| 200 | data.entries[].amount | integer | N | 변동 포인트(P). 더하면 양수, 빼면 음수 |
| 200 | data.entries[].occurredAt | string | N | 발생 시각 |
| 200 | data.entries[].tenantId | string | Y | 지자체 번호. 적립은 대여 지자체, 사용·환불은 결제 지자체, 이관·이관 정정은 옮겨 온 지자체. 탈퇴 소멸은 null |
| 200 | data.entries[].stationId | string | Y | 대여소 번호. 적립에만 |
| 200 | data.entries[].earnSide | string | Y | RENT 대여 건, RETURN 반납 건. 적립에만 |
| 200 | data.entries[].rentalId | string | Y | 대여 번호. 적립에만 |
| 200 | data.entries[].paymentId | string | Y | 결제 번호. 사용·환불 복구에 |
| 200 | data.entries[].migrationId | string | Y | 이관 내역 번호. 이관·이관 정정에 |
| 200 | data.entries[].adjustmentId | string | Y | 정정 번호. 이관 정정에 |
| 200 | page.nextCursor | string | Y | 다음 위치. 더 없으면 null |
| 200 | page.size | integer | N | 적용한 건수 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | MIL_PERIOD_INVALID | 조회 시작일이 종료일보다 늦음 | F-MIL-03 E1 |

```http
GET /me/mileage?from=2026-12-01&to=2026-12-19&size=20 HTTP/1.1
Authorization: Bearer <access-token>
```

```json
{
  "data": {
    "summary": {
      "availableBalance": "1350",
      "totalBalance": "1850",
      "heldAmount": "500",
      "rideLimit": 300,
      "dailyLimit": 600,
      "monthlyLimit": 6000,
      "todayEarned": 200,
      "todayRemaining": 400,
      "monthEarned": 1400,
      "monthRemaining": 4600
    },
    "entries": [
      {
        "entryId": "0193d4e7-1da0-7fa4-a501-f4c7b1632011",
        "entryType": "EARN",
        "amount": 100,
        "occurredAt": "2026-12-19T09:12:00+09:00",
        "tenantId": "001",
        "stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632021",
        "earnSide": "RETURN",
        "rentalId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632031",
        "paymentId": null,
        "migrationId": null,
        "adjustmentId": null
      }
    ]
  },
  "page": { "nextCursor": null, "size": 20 }
}
```

<a id="api-mil-07" name="api-mil-07"></a>

### 2.7 API-MIL-07 대여소별 마일리지 대상 조회

- POST `/mileage/station-target-queries` · F-MIL-04 정책 효과 · 화면용 마일리지 조회(시민 지도 · 지자체 재고 현황) · D-MIL-18·25
- 대여소 번호가 40자라 200곳을 쿼리에 담으면 CloudFront의 URL 길이 한도(8,192바이트)를 넘습니다. 그래서 Prediction [API-PRD-01](../prediction/Prediction_API명세서.md#api-prd-01) 지도용 포화도 조회와 같이 번호 목록을 본문으로 받는 조회 전용 POST로 둡니다. 아무것도 저장하지 않으므로 멱등 키가 없고 같은 요청을 다시 보내도 됩니다. 기능명세서 부록 B.4의 `GET /mileage/stations/targets`를 이 경로로 바꾼 것입니다.
- 로그인 없이 부를 수 있습니다. 공개 조회의 IP 한도는 WAF가 맡습니다(Gateway D-GWY-13). 포화도 단계는 주지 않고 앱이 Prediction F-PRD-01 예측 현황 조회로 따로 받습니다(D-MIL-18).
- 요청한 대여소마다 한 줄을 요청 순서대로 답합니다(중복한 번호는 한 줄). 지금 시각을 유효 구간에 담은 판정이 없는 대여소(정책이 오지 않음, 판정한 적 없음)는 `targetType`을 NONE으로 답합니다(F-MIL-05 마일리지 대상 대여소 판정 E1, D-MIL-17·25). 예산 소진 중단, 운영 중지·종료, AI 정책 미적용 지역도 NONE입니다. HTTP 오류가 아닙니다.
- 조회 중에 tenant, prediction, Redis를 보지 않습니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| body | tenantId | string | Y | 지도에서 보고 있는 지자체 | 숫자 3자리 |
| body | stationIds | string[] | Y | 대여소 번호 목록 | 1~200곳(안), 각 40자 이하. 모두 `tenantId`로 시작. 중복은 하나로 봄 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data | object[] | N | 대여소마다 한 줄 |
| 200 | data[].stationId | string | N | 대여소 번호 |
| 200 | data[].targetType | string | N | NONE 없음, RENT 대여 시, RETURN 반납 시, BOTH 대여와 반납 |
| 200 | data[].expectedRent | integer | N | 대여 예상 지급량(P). 대상이 아니면 0 |
| 200 | data[].expectedReturn | integer | N | 반납 예상 지급량(P). 대상이 아니면 0 |
| 200 | data[].validFrom | string | Y | 유효 구간의 시작(포함). 정책이면 그 회차의 예측 기준 시각이고, AI 응답이 늦었으면 prediction이 결과를 저장한 시각. 지금 유효한 판정이 없으면 null |
| 200 | data[].validTo | string | Y | 유효 구간의 끝(제외). 이 시각부터는 다시 조회 |
| 200 | data[].decidedAt | string | Y | 판정 시각 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | MIL_STATION_LIST_INVALID | 대여소가 0곳이거나 200곳(안) 초과, 번호가 `tenantId`로 시작하지 않음 | 입력 검증(부록 B.4) |

```http
POST /mileage/station-target-queries HTTP/1.1
Content-Type: application/json

{"tenantId":"001","stationIds":["001-0193d4e7-1da0-7fa4-a501-f4c7b1632021","001-0193d4e7-1da0-7fa4-a501-f4c7b1632022"]}
```

```json
{
  "data": [
    {
      "stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632021",
      "targetType": "RETURN",
      "expectedRent": 0,
      "expectedReturn": 100,
      "validFrom": "2026-12-19T09:10:00+09:00",
      "validTo": "2026-12-19T09:20:00+09:00",
      "decidedAt": "2026-12-19T09:10:01+09:00"
    },
    {
      "stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632022",
      "targetType": "NONE",
      "expectedRent": 0,
      "expectedReturn": 0,
      "validFrom": null,
      "validTo": null,
      "decidedAt": null
    }
  ]
}
```

<a id="api-mil-08" name="api-mil-08"></a>

### 2.8 API-MIL-08 대여별 적립 내역 조회

- GET `/me/mileage/rentals/{rentalId}` · F-MIL-04 정책 효과 · 화면용 마일리지 조회(시민 이용 내역 상세) · D-MIL-04·33
- 시민 본인. 대여 건과 반납 건을 나눠 줍니다. 한쪽에 보완 적립(F-MIL-12 적립 대조)이 있으면 그 쪽 합계로 주고 시각은 처음 적립한 시각입니다.
- 적립이 없으면 `earns`가 빈 배열입니다. 0P로 끝난 대여(F-MIL-06 반납 완료 마일리지 적립 E1·E2), 적립 대기 중인 대여(E3·E4), mileage가 모르는 대여 번호, 본인 대여가 아닌 번호가 모두 같은 응답이라 남의 대여가 있는지를 알 수 없습니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | rentalId | string | Y | 대여 번호 | `{지자체 번호}-{UUIDv7}` 40자 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.rentalId | string | N | 대여 번호 |
| 200 | data.totalAmount | integer | N | 이 대여의 적립 합계(P). 없으면 0 |
| 200 | data.earns | object[] | N | 적립한 쪽만. 대여 건, 반납 건 순 |
| 200 | data.earns[].earnSide | string | N | RENT 대여 건, RETURN 반납 건(지급 방향) |
| 200 | data.earns[].amount | integer | N | 적립 포인트(P) |
| 200 | data.earns[].stationId | string | N | 대여소 번호. 대여 건은 대여 대여소, 반납 건은 반납 대여소 |
| 200 | data.earns[].occurredAt | string | N | 적립 시각 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | MIL_INVALID_REQUEST | 대여 번호 형식이 틀림 | 공통 설계 6.3 |

```http
GET /me/mileage/rentals/001-0193d4e7-1da0-7fa4-a501-f4c7b1632031 HTTP/1.1
Authorization: Bearer <access-token>
```

```json
{
  "data": {
    "rentalId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632031",
    "totalAmount": 200,
    "earns": [
      {
        "earnSide": "RENT",
        "amount": 100,
        "stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632022",
        "occurredAt": "2026-12-19T09:12:00+09:00"
      },
      {
        "earnSide": "RETURN",
        "amount": 100,
        "stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632021",
        "occurredAt": "2026-12-19T09:12:00+09:00"
      }
    ]
  }
}
```

<a id="api-mil-09" name="api-mil-09"></a>

### 2.9 API-MIL-09 지자체 정책 효과용 마일리지 집계

- GET `/admin/mileage/summary` · F-MIL-04 정책 효과 · 화면용 마일리지 조회(지자체 정책 효과) · D-MIL-01
- 지자체 MASTER·GENERAL. 대상은 `X-User-Tenant-ID`의 소속 지자체로 고정하고 요청에 다른 지자체를 넣어도 쓰지 않습니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| query | from | string | Y | 조회 시작일 | `YYYY-MM-DD`. `to`보다 늦지 않음 |
| query | to | string | Y | 조회 종료일(포함) | `YYYY-MM-DD`. 시작일부터 366일(안) 안 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.tenantId | string | N | 지자체 번호 |
| 200 | data.from | string | N | 조회 시작일 |
| 200 | data.to | string | N | 조회 종료일 |
| 200 | data.paidTotal | string | N | 마일리지 지급액(P). 그 기간에 적립한 합계 |
| 200 | data.usedTotal | string | N | 사용액(P). 사용 확정에서 환불 복구를 뺀 값. 음수일 수 있음 |
| 200 | data.rentEarnCount | integer | N | 대여 지급(대여 시) 적립 건수 |
| 200 | data.returnEarnCount | integer | N | 반납 지급(반납 시) 적립 건수 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | MIL_PERIOD_INVALID | 시작일이 종료일보다 늦음, 기간이 366일(안)을 넘음 | F-MIL-04 E1 |
| 403 | MIL_FORBIDDEN | 지자체 MASTER·GENERAL이 아님 | R-MIL-01 |

```http
GET /admin/mileage/summary?from=2026-12-01&to=2026-12-19 HTTP/1.1
Authorization: Bearer <access-token>
```

```json
{
  "data": {
    "tenantId": "001",
    "from": "2026-12-01",
    "to": "2026-12-19",
    "paidTotal": "1700000",
    "usedTotal": "820000",
    "rentEarnCount": 6200,
    "returnEarnCount": 10800
  }
}
```

<a id="api-mil-10" name="api-mil-10"></a>

### 2.10 API-MIL-10 중앙 정책 효과용 마일리지 집계

- GET `/central/mileage/summary` · F-MIL-04 정책 효과 · 화면용 마일리지 조회(중앙 정책 효과) · D-MIL-01
- 중앙 MASTER·GENERAL. 지자체별 합계와 전국 합계만 주고 회원 번호와 개별 내역은 넣지 않습니다(R-MIL-05).

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| query | from | string | Y | 조회 시작일 | `YYYY-MM-DD`. `to`보다 늦지 않음 |
| query | to | string | Y | 조회 종료일(포함) | `YYYY-MM-DD`. 시작일부터 366일(안) 안 |
| query | tenantId | string | N | 지자체 하나만 볼 때 | 숫자 3자리 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.from | string | N | 조회 시작일 |
| 200 | data.to | string | N | 조회 종료일 |
| 200 | data.total | object | N | 전국 합계. `tenantId`를 주면 그 지자체의 값 |
| 200 | data.total.paidTotal | string | N | 마일리지 지급액(P) |
| 200 | data.total.usedTotal | string | N | 사용액(P, 환불 차감) |
| 200 | data.total.rentEarnCount | integer | N | 대여 지급 적립 건수 |
| 200 | data.total.returnEarnCount | integer | N | 반납 지급 적립 건수 |
| 200 | data.tenants | object[] | N | 지자체별 줄. 지자체 번호 오름차순. 기간에 변동이 없는 지자체는 빠짐 |
| 200 | data.tenants[].tenantId | string | N | 지자체 번호 |
| 200 | data.tenants[].paidTotal | string | N | 마일리지 지급액(P) |
| 200 | data.tenants[].usedTotal | string | N | 사용액(P, 환불 차감) |
| 200 | data.tenants[].rentEarnCount | integer | N | 대여 지급 적립 건수 |
| 200 | data.tenants[].returnEarnCount | integer | N | 반납 지급 적립 건수 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | MIL_PERIOD_INVALID | 시작일이 종료일보다 늦음, 기간이 366일(안)을 넘음 | F-MIL-04 E1 |
| 403 | MIL_FORBIDDEN | 중앙 MASTER·GENERAL이 아님 | R-MIL-01 |

```http
GET /central/mileage/summary?from=2026-12-01&to=2026-12-19 HTTP/1.1
Authorization: Bearer <access-token>
```

```json
{
  "data": {
    "from": "2026-12-01",
    "to": "2026-12-19",
    "total": {
      "paidTotal": "1700000",
      "usedTotal": "820000",
      "rentEarnCount": 6200,
      "returnEarnCount": 10800
    },
    "tenants": [
      {
        "tenantId": "001",
        "paidTotal": "1700000",
        "usedTotal": "820000",
        "rentEarnCount": 6200,
        "returnEarnCount": 10800
      }
    ]
  }
}
```

## 3. 내부 API

내부 호출의 중복은 공통 `idempotency_key` 테이블이 아니라 업무 번호로 막습니다(ERD 5장). `Idempotency-Key` 헤더는 공통 규격 3.2에 따라 받되 본문의 업무 번호와 같은 값이어야 하고, 다르면 MIL_IDEMPOTENCY_KEY_MISMATCH로 거절합니다. 같은 번호·같은 내용으로 다시 오면 확정된 결과(성공, 최종 거절)를 그대로 답하고, 잔액 부족 보류처럼 확정되지 않은 결과는 그때의 상태로 다시 판정합니다.

<a id="api-mil-11" name="api-mil-11"></a>

### 3.1 API-MIL-11 결제 마일리지 보류

- POST `/internal/mileage/reservations` · F-MIL-07 결제 마일리지 보류 · 확정 · 복구(제공 범위) · D-MIL-06·23·28
- 부르는 서비스는 payment(`central.payment`)입니다. 시민이 승인을 요청할 때 사용액이 1P 이상이면 한 번 부릅니다. 0P면 부르지 않습니다.
- 이미 반영한 차수보다 큰 차수가 오면 앞 차수의 보류를 풀고 새 금액으로 보류합니다. 이관 가용 잔액에서 먼저, 부족분을 적립 잔액에서 묶습니다. 분담액은 응답에 넣지 않습니다.
- 같은 결제 번호·요청 차수로 다시 오면 처음 결과(보류 또는 거절)를 그대로 답합니다. 같은 차수에 금액이 다르면 MIL_HOLD_CONFLICT입니다.
- 무응답일 때: payment는 결제를 결제 대기로 두고 시민에게 다시 요청하게 합니다(Payment F-PAY-01 E3). mileage가 이미 보류했더라도 다음 차수의 요청이 앞 보류를 풀고, 다음 요청이 없으면 결제 종료(EV-PAY-01)나 F-MIL-08 미종결 결제 보류 자동 대사가 풉니다. 별도 결과 조회 API는 없습니다(부록 B.1).
- 사용 확정과 해제는 이 API가 아니라 EV-PAY-01로 합니다(5장).

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Internal-Service | string | Y | 호출자 | payment |
| header | X-Internal-Token | string | Y | 내부 인증 | 공통 규격 3장 |
| header | Idempotency-Key | string | Y | `{paymentId}:{requestSeq}` | 본문과 같아야 함 |
| body | paymentId | string | Y | 결제 번호 | payment가 발급한 번호 |
| body | requestSeq | integer | Y | 요청 차수 | 1 이상 |
| body | userId | string | Y | 이용자 회원 번호 | 같은 결제의 앞 차수와 같아야 함 |
| body | tenantId | string | Y | 결제 지자체 번호 | 숫자 3자리 |
| body | amount | integer | Y | 사용할 마일리지 금액(P) | 1 이상 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.paymentId | string | N | 결제 번호 |
| 200 | data.requestSeq | integer | N | 요청 차수 |
| 200 | data.status | string | N | HELD 보류 중. 결제가 끝난 뒤에는 같은 차수로 다시 물어도 MIL_PAYMENT_CLOSED로 답함(E2) |
| 200 | data.amount | integer | N | 보류한 금액(P) |
| 200 | data.heldAt | string | N | 보류 시각 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | MIL_INVALID_REQUEST | 필수값 누락, 금액이 1P 미만 | 공통 설계 6.3 |
| 400 | MIL_IDEMPOTENCY_KEY_MISMATCH | 헤더의 키가 본문의 결제 번호·요청 차수와 다름 | 공통 규격 3.2 |
| 409 | MIL_BALANCE_INSUFFICIENT | 사용 가능 잔액 부족. 같은 차수의 재호출에도 같은 답 | F-MIL-07 E1 |
| 409 | MIL_PAYMENT_CLOSED | 이미 끝난 결제 번호. 차수와 관계없이 거절 | F-MIL-07 E2 |
| 409 | MIL_HOLD_SEQ_STALE | 이미 반영한 차수보다 작은 차수가 늦게 도착 | F-MIL-07 제공 범위 |
| 409 | MIL_HOLD_CONFLICT | 같은 결제 번호·요청 차수에 다른 금액·이용자·지자체 | F-MIL-07 제공 범위 |
| 409 | MIL_USER_WITHDRAWN | 탈퇴한 이용자 | D-MIL-08 |

```http
POST /internal/mileage/reservations HTTP/1.1
X-Internal-Service: payment
X-Internal-Token: <internal-token>
Idempotency-Key: 0193d4e7-1da0-7fa4-a501-f4c7b1632041:2
Content-Type: application/json

{"paymentId":"0193d4e7-1da0-7fa4-a501-f4c7b1632041","requestSeq":2,"userId":"0193d4e7-1da0-7fa4-a501-f4c7b1632051","tenantId":"001","amount":500}
```

```json
{
  "data": {
    "paymentId": "0193d4e7-1da0-7fa4-a501-f4c7b1632041",
    "requestSeq": 2,
    "status": "HELD",
    "amount": 500,
    "heldAt": "2026-12-19T10:00:01+09:00"
  }
}
```

<a id="api-mil-12" name="api-mil-12"></a>

### 3.2 API-MIL-12 기존 서비스 마일리지 이관 저장

- POST `/internal/mileage/migrations` · F-MIL-13 기존 서비스 마일리지 이관 저장 · 금액 정정(흐름 1·2) · D-MIL-26·27·36·42
- 부르는 서비스는 원 지자체의 integration입니다(`X-Internal-Service: integration`, 지역은 `X-Tenant-ID`). 호출자의 지역과 `tenantId`가 다르면 거절합니다. 호출은 account에서 회원 연결이 확정되고 지자체 서비스 개시·활성 조건을 충족하면 별도 첫 로그인 완료를 기다리지 않고 확정된 회원번호 단위로 오며, 개시 뒤 3년(보관 기한)에 걸쳐 흩어져 올 수 있습니다. 보관 기한 전에 회원 연결이 완료된 건은 기한 뒤 30일(안) 안에도 올 수 있습니다(Account F-ACC-29·30, Integration F-ITG-09·10, D-ITG-51·58·63).
- 중복은 두 가지로 막습니다. 같은 반영 요청 번호(`requestId`), 그리고 다른 번호로 온 같은 기존 서비스 포인트 기록 `(legacyOrgId, sourceSystemId, walletId, walletSeq, walletUnit)`입니다. 지자체 번호는 중복 판단에 쓰지 않습니다(Integration R-ITG-05).
- 환산은 1점 = 1P, 1P 미만 버림, 무기한(탈퇴 시에만 소멸)이고 `conversionRule`은 `V1`입니다. 1인 적립 한도와 지자체 월 예산은 적용하지 않습니다.
- `walletUnit`은 mileage의 환산 기준표에 등록된 단위만 받습니다. 처음에는 `POINT`(1포인트 = 1P) 하나입니다. 대문자 코드 그대로 비교하고, 목록에 없으면 `MIL_MIGRATION_INPUT_INVALID`로 거절합니다. 다른 단위는 integration이 실자료에서 확인한 뒤 환산 비율과 함께 더합니다(D-MIL-46).
- 응답의 금액과 잔액은 **최초 저장 당시 값**입니다. 다시 물어도, 그 뒤 결제로 잔액이 바뀌어도 같은 값을 답합니다(E4).
- 정상 응답의 `outcome`으로 답하는 것: 환산 0P 저장(E3, `initialPoints` 0, 잔액과 시민 내역 변동 없음), 같은 기존 서비스 포인트 기록의 다른 번호(LINKED), 탈퇴 확정 회원(E1, REJECTED·WITHDRAWN), 같은 기존 서비스 포인트 기록인데 소유자나 내용이 다름(E2, REJECTED·ORIGIN_CONFLICT). REJECTED는 그 번호의 최종 결과로 남아 다시 물어도 같습니다.
- 탈퇴 접수 중에도 보류 없이 받습니다. 탈퇴 확정과는 회원 단위로 차례대로 처리합니다(D-MIL-36).
- 무응답일 때: integration은 그 지갑만 같은 번호·같은 내용으로 다시 보냅니다. 운영 종료 뒤에는 다시 보내지 않고 API-MIL-14로만 대조합니다(D-MIL-37).

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Internal-Service | string | Y | 호출자 | integration |
| header | X-Internal-Token | string | Y | 내부 인증 | 공통 규격 3장 |
| header | X-Tenant-ID | string | Y | 원 지자체 번호 | 본문 `tenantId`와 같아야 함 |
| header | Idempotency-Key | string | Y | 반영 요청 번호 | 본문 `requestId`와 같아야 함 |
| body | requestId | string | Y | 반영 요청 번호 | integration이 발급. 40자 이하 |
| body | tenantId | string | Y | 원 지자체 번호 | 숫자 3자리 |
| body | legacyOrgId | string | Y | 기존 기관 식별값 | 대문자·숫자·밑줄 1~40자 |
| body | sourceSystemId | string | Y | 기존 서비스명(원천 시스템 식별값) | 대문자·숫자·밑줄 1~40자 |
| body | closureRef | string | Y | 종료 확인 번호 | 40자 이하 |
| body | closureConfirmedAt | string | Y | 종료 확인 시각 | ISO 8601 |
| body | sourceVersion | string | Y | 확정본의 판. 받은 그대로 보관 | 40자 이하 |
| body | versionNo | integer | Y | 확정본 버전. 정정과 앞뒤를 비교하는 정수 | 0 이상. 최초 저장은 0(안) |
| body | migrationRef | string | Y | 이관 번호(integration의 이관 작업 번호) | 40자 이하 |
| body | userId | string | Y | 모두타 회원 번호 | account가 연결한 번호 |
| body | accountRequestId | string | Y | 계정 요청 번호 | 40자 이하 |
| body | sourceRecordId | string | Y | 기존 서비스 포인트 기록 번호 | 80자 이하 |
| body | walletId | string | Y | 기존 지갑 번호 | 1~80자 |
| body | walletSeq | string | N | 발급 차수. 없으면 null이나 생략 | 40자 이하. 빈 문자열은 받지 않음 |
| body | walletUnit | string | Y | 단위 | 환산 기준표에 등록된 단위. 지금은 `POINT`만(D-MIL-46). 그 밖의 값은 거절 |
| body | sourceAmount | string | Y | 종료 확정 잔액(원금) | 0 이상의 10진 문자열. 소수 4자리까지 |
| body | originalExpiry | string | N | 원래 소멸 조건. 참고용으로만 보관 | 200자 이하 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.requestId | string | N | 반영 요청 번호 |
| 200 | data.outcome | string | N | STORED 저장함, LINKED 같은 기존 서비스 포인트 기록이라 처음 건에 연결함(처음 건의 값을 답함), REJECTED 최종 거절 |
| 200 | data.rejectReason | string | Y | REJECTED일 때 WITHDRAWN 탈퇴 확정, ORIGIN_CONFLICT 소유자·내용 충돌 |
| 200 | data.migrationId | string | Y | 최초 이관 내역 번호(저장 번호). REJECTED면 null |
| 200 | data.firstRequestId | string | Y | 처음 저장한 반영 요청 번호. REJECTED면 null |
| 200 | data.sourceRecordId | string | Y | 기존 서비스 포인트 기록 번호. 처음 저장한 값 |
| 200 | data.userId | string | Y | 소유자(모두타 회원 번호) |
| 200 | data.storedAt | string | Y | 최초 저장 시각 |
| 200 | data.sourceAmount | string | Y | 원금 |
| 200 | data.walletUnit | string | Y | 단위. `POINT` |
| 200 | data.conversionRule | string | Y | 적용한 환산·반올림·소멸 기준의 버전. `V1` |
| 200 | data.initialPoints | integer | Y | 환산 P. 0일 수 있음(E3) |
| 200 | data.availableBefore | string | Y | 최초 저장 직전의 사용 가능 잔액(P) |
| 200 | data.availableAfter | string | Y | 최초 저장 직후의 사용 가능 잔액(P) |
| 200 | data.heldAtStore | string | Y | 최초 저장 당시의 결제 보류액(P) |

REJECTED이면 `requestId`, `outcome`, `rejectReason`만 값이 있고 나머지는 null입니다. ORIGIN_CONFLICT에서는 먼저 저장된 건의 번호·소유자·금액을 답하지 않습니다(타인 자료 미노출).

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | MIL_MIGRATION_INPUT_INVALID | 필수값 누락, 지원하지 않는 단위, 음수 금액, 형식 오류. 기록을 만들지 않음 | F-MIL-13 E2 |
| 400 | MIL_IDEMPOTENCY_KEY_MISMATCH | 헤더의 키가 `requestId`와 다름 | 공통 규격 3.2 |
| 403 | MIL_FORBIDDEN | 호출자가 integration이 아니거나 호출 지역이 `tenantId`와 다름 | F-MIL-13 흐름(권한·원 지자체 확인) |
| 409 | MIL_MIGRATION_REQUEST_CONFLICT | 이미 기록이 있는 반영 요청 번호에 다른 내용. 기존 기록을 바꾸지 않음 | F-MIL-13 E2 |

```http
POST /internal/mileage/migrations HTTP/1.1
X-Internal-Service: integration
X-Internal-Token: <internal-token>
X-Tenant-ID: 001
Idempotency-Key: 0193d4e7-1da0-7fa4-a501-f4c7b1632061
Content-Type: application/json

{"requestId":"0193d4e7-1da0-7fa4-a501-f4c7b1632061","tenantId":"001","legacyOrgId":"SEOUL_FACILITIES","sourceSystemId":"TTAREUNGI","closureRef":"0193d4e7-1da0-7fa4-a501-f4c7b1632062","closureConfirmedAt":"2026-12-18T00:00:00+09:00","sourceVersion":"2026-12-18-01","versionNo":0,"migrationRef":"0193d4e7-1da0-7fa4-a501-f4c7b1632063","userId":"0193d4e7-1da0-7fa4-a501-f4c7b1632051","accountRequestId":"0193d4e7-1da0-7fa4-a501-f4c7b1632064","sourceRecordId":"PT-000123","walletId":"W-778812","walletSeq":null,"walletUnit":"POINT","sourceAmount":"400.5","originalExpiry":"적립 후 2년"}
```

```json
{
  "data": {
    "requestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632061",
    "outcome": "STORED",
    "rejectReason": null,
    "migrationId": "0193d4e7-1da0-7fa4-a501-f4c7b1632065",
    "firstRequestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632061",
    "sourceRecordId": "PT-000123",
    "userId": "0193d4e7-1da0-7fa4-a501-f4c7b1632051",
    "storedAt": "2026-12-19T10:00:02+09:00",
    "sourceAmount": "400.5",
    "walletUnit": "POINT",
    "conversionRule": "V1",
    "initialPoints": 400,
    "availableBefore": "1350",
    "availableAfter": "1750",
    "heldAtStore": "500"
  }
}
```

<a id="api-mil-13" name="api-mil-13"></a>

### 3.3 API-MIL-13 이관 금액 정정

- POST `/internal/mileage/migrations/{migrationId}/adjustments` · F-MIL-13 기존 서비스 마일리지 이관 저장 · 금액 정정(흐름 3) · D-MIL-30·39·40·42
- 부르는 서비스는 원 지자체의 integration입니다. 정정 후 **원본 최종 잔액**을 받고 차액은 mileage가 계산합니다. 차액을 입력으로 받지 않습니다.
- 이관 내역 번호별로 차례대로 처리합니다. 보류를 포함한 최신 접수 버전보다 큰 `versionNo`만 새로 접수합니다.
- 정상 응답의 `outcome`으로 답하는 것
  - APPLIED: 차액을 반영함. 차액 0P도 APPLIED이고 잔액은 바뀌지 않습니다.
  - HELD: 활성 회원의 감액인데 차감할 이관 가용 잔액(결제 보류 중인 이관분 제외)이 부족함(E5, 잔액 부족 · 관리자 확인 필요). 잔액을 음수로 만들지 않고 적립 잔액에서 대신 빼지 않습니다. `migratedAvailable`과 `heldAmount`를 함께 답합니다. integration이 **같은 정정 요청 번호·같은 내용**으로 다시 요청할 때만 그때의 잔액으로 재심사합니다(E4). 주기 재심사는 없습니다.
  - LINKED: 보류 중인 정정과 버전·내용이 같은 다른 정정 요청 번호. 연결한 건의 지금 결과를 `linkedOutcome`과 나머지 필드로 답합니다.
  - REJECTED: 탈퇴 확정 회원의 새 요청·재심사와 탈퇴 확정 때 남아 있던 보류(E1, WITHDRAWN), 보류를 포함한 최신 접수 버전보다 오래된 버전(E2, STALE_VERSION), 같은 버전에 다른 내용(E2, VERSION_CONFLICT). 그 번호의 최종 결과로 남습니다.
- 같은 번호·같은 내용으로 다시 오면 APPLIED와 REJECTED는 처음 결과를 그대로 답합니다(E4).
- 무응답일 때: integration은 그 정정만 같은 번호·같은 내용으로 다시 보내고, 앞 응답을 확인하기 전에는 더 높은 판을 보내지 않습니다. 운영 종료 뒤에는 API-MIL-14로만 대조합니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Internal-Service | string | Y | 호출자 | integration |
| header | X-Internal-Token | string | Y | 내부 인증 | 공통 규격 3장 |
| header | X-Tenant-ID | string | Y | 원 지자체 번호 | 본문 `tenantId`와 같아야 함 |
| header | Idempotency-Key | string | Y | 정정 요청 번호 | 본문 `requestId`와 같아야 함 |
| path | migrationId | string | Y | 최초 이관 내역 번호(저장 번호) | API-MIL-12가 답한 값 |
| body | requestId | string | Y | 정정 요청 번호 | integration이 발급. 40자 이하 |
| body | tenantId | string | Y | 원 지자체 번호 | 숫자 3자리 |
| body | legacyOrgId | string | Y | 기존 기관 식별값 | 이관 기록과 같아야 함 |
| body | userId | string | Y | 모두타 회원 번호 | 이관 기록의 소유자와 같아야 함 |
| body | versionNo | integer | Y | 확정본 버전 | 1 이상 |
| body | sourceVersion | string | Y | 정정 자료의 판. 받은 그대로 보관 | 40자 이하 |
| body | finalAmount | string | Y | 원본의 정정 후 최종 잔액 | 0 이상의 10진 문자열. 소수 4자리까지 |
| body | walletUnit | string | Y | 단위 | 환산 기준표에 등록된 단위(지금은 `POINT`만, D-MIL-46)이고 이관 기록과 같아야 함 |
| body | reason | string | N | 정정 사유 | 300자 이하 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.requestId | string | N | 정정 요청 번호 |
| 200 | data.adjustmentId | string | N | 정정 번호 |
| 200 | data.migrationId | string | N | 최초 이관 내역 번호 |
| 200 | data.userId | string | N | 소유자(모두타 회원 번호) |
| 200 | data.outcome | string | N | APPLIED 정정 완료, HELD 잔액 부족 · 관리자 확인 필요, LINKED 보류 건에 연결, REJECTED 거절·종료 |
| 200 | data.rejectReason | string | Y | WITHDRAWN, STALE_VERSION, VERSION_CONFLICT |
| 200 | data.linkedRequestId | string | Y | LINKED일 때 연결한 처음 정정 요청 번호 |
| 200 | data.linkedOutcome | string | Y | LINKED일 때 연결한 건의 지금 결과(HELD, APPLIED, REJECTED) |
| 200 | data.appliedVersion | integer | N | 지금 실제로 반영된 확정본 버전 |
| 200 | data.receivedVersion | integer | N | 보류를 포함한 최신 접수 버전 |
| 200 | data.pointsBefore | integer | Y | 정정 전 환산 P |
| 200 | data.pointsAfter | integer | Y | 정정 후 환산 P |
| 200 | data.diffPoints | integer | Y | 반영 차액(P). 감액이면 음수. APPLIED일 때만 |
| 200 | data.availableBefore | string | Y | 정정 당시 직전의 사용 가능 잔액(P). APPLIED일 때만 |
| 200 | data.availableAfter | string | Y | 정정 당시 직후의 사용 가능 잔액(P). APPLIED일 때만 |
| 200 | data.migratedAvailable | string | Y | 마지막 심사 때 차감할 수 있던 이관 가용 잔액(P). HELD일 때 |
| 200 | data.heldAmount | string | Y | 마지막 심사 때의 결제 보류액(P) |
| 200 | data.decidedAt | string | Y | 반영이나 거절을 확정한 시각(최초 정정 시각). HELD면 null |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | MIL_MIGRATION_INPUT_INVALID | 필수값 누락, 지원하지 않는 단위, 음수 금액, 형식 오류. 기록을 만들지 않음 | F-MIL-13 E2 |
| 400 | MIL_IDEMPOTENCY_KEY_MISMATCH | 헤더의 키가 `requestId`와 다름 | 공통 규격 3.2 |
| 403 | MIL_FORBIDDEN | 호출자가 integration이 아니거나 호출 지역이 `tenantId`와 다름 | F-MIL-13 흐름(권한·원 지자체 확인) |
| 404 | MIL_MIGRATION_NOT_FOUND | 없는 이관 내역 번호. 지자체·기관·소유자·단위가 이관 기록과 다를 때도 같은 답(타인 자료 미노출) | F-MIL-13 E2 |
| 409 | MIL_MIGRATION_REQUEST_CONFLICT | 이미 기록이 있는 정정 요청 번호에 다른 내용. 기존 기록을 바꾸지 않음 | F-MIL-13 E2 |

```http
POST /internal/mileage/migrations/0193d4e7-1da0-7fa4-a501-f4c7b1632065/adjustments HTTP/1.1
X-Internal-Service: integration
X-Internal-Token: <internal-token>
X-Tenant-ID: 001
Idempotency-Key: 0193d4e7-1da0-7fa4-a501-f4c7b1632071
Content-Type: application/json

{"requestId":"0193d4e7-1da0-7fa4-a501-f4c7b1632071","tenantId":"001","legacyOrgId":"SEOUL_FACILITIES","userId":"0193d4e7-1da0-7fa4-a501-f4c7b1632051","versionNo":1,"sourceVersion":"2026-12-19-01","finalAmount":"350","walletUnit":"POINT","reason":"종료 확정 자료 수정"}
```

```json
{
  "data": {
    "requestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632071",
    "adjustmentId": "0193d4e7-1da0-7fa4-a501-f4c7b1632072",
    "migrationId": "0193d4e7-1da0-7fa4-a501-f4c7b1632065",
    "userId": "0193d4e7-1da0-7fa4-a501-f4c7b1632051",
    "outcome": "APPLIED",
    "rejectReason": null,
    "linkedRequestId": null,
    "linkedOutcome": null,
    "appliedVersion": 1,
    "receivedVersion": 1,
    "pointsBefore": 400,
    "pointsAfter": 350,
    "diffPoints": -50,
    "availableBefore": "1750",
    "availableAfter": "1700",
    "migratedAvailable": null,
    "heldAmount": "500",
    "decidedAt": "2026-12-19T11:00:00+09:00"
  }
}
```

<a id="api-mil-14" name="api-mil-14"></a>

### 3.4 API-MIL-14 이관 저장 결과 조회

- POST `/internal/mileage/migration-result-queries` · F-MIL-13 기존 서비스 마일리지 이관 저장 · 금액 정정(저장 결과 조회) · D-MIL-37·42·47
- 부르는 서비스는 원 지자체의 integration과 중앙 tenant입니다. integration은 운영 종료 뒤 결과를 확인하지 못한 번호를 다시 보내지 않고 대조하는 데 씁니다. tenant는 철거 전 확인(Tenant F-TNT-12 정리 확인)에서 integration이 미확정으로 넘긴 번호를 직접 다시 물어 마지막 결과를 증빙으로 남깁니다(`X-Internal-Service: tenant`, `X-Tenant-ID`는 원 지자체 번호). 응답은 두 호출자에게 같습니다. 미확정 건을 넘겨받는 인수 API는 따로 없습니다(D-MIL-47).
- mileage는 중앙 서비스라 지역이 철거된 뒤에도 원 지자체 번호로 같은 답을 줍니다.
- 읽기만 합니다. 아무것도 저장하지 않고 잔액을 바꾸지 않으며 저장·재심사를 시작하지 않습니다. 번호 목록을 본문으로 받으려고 POST를 씁니다. 회원 자료는 받지 않습니다.
- 요청 종류 하나에 번호를 100개(안)까지 받습니다. 넘으면 호출자가 나눠 요청합니다. 최초 이관(반영 요청 번호)과 정정(정정 요청 번호)은 따로 묻습니다.
- 응답은 요청한 번호마다 한 줄, 요청 순서입니다. 원 지자체가 다른 번호는 NOT_FOUND로 답합니다.
- NOT_FOUND는 조회한 때에 저장된 것이 없다는 뜻입니다. 먼저 보낸 요청이 늦게 저장될 수 있으므로 integration은 그 건을 미이관으로 끝내지 않고 미확정으로 인계합니다(D-MIL-37). 회원 연결 대기(`WAITING`·보류 등)로 integration이 아직 보내지 않은 건도 mileage에는 기록이 없어 NOT_FOUND입니다. 보낸 건과 보내지 않은 건의 구분은 integration이 자기 기록으로 합니다(Integration D-ITG-63). 지자체 운영 종료로 integration이 ‘미전송 종료’로 닫고 파기한 건은 이관 요청 자체가 오지 않으며, 미확정 인계와 tenant의 철거 전 재조회 대상이 아니라 이 API로 묻지 않습니다(D-MIL-37·47).
- 무응답일 때: integration이 같은 조회를 다시 합니다. 답을 받지 못한 번호는 미확정으로 둡니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Internal-Service | string | Y | 호출자 | `integration` 또는 `tenant` |
| header | X-Internal-Token | string | Y | 내부 인증 | 공통 규격 3장 |
| header | X-Tenant-ID | string | Y | 원 지자체 번호 | 본문 `tenantId`와 같아야 함. tenant가 부를 때는 확인 대상 지자체 번호 |
| body | tenantId | string | Y | 원 지자체 번호 | 숫자 3자리 |
| body | requestType | string | Y | 요청 종류 | MIGRATION 최초 이관, ADJUSTMENT 정정 |
| body | requestIds | string[] | Y | 반영 요청 번호 또는 정정 요청 번호 목록 | 1~100개(안). 중복 없이 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.requestType | string | N | 요청 종류 |
| 200 | data.results | object[] | N | 번호마다 한 줄 |
| 200 | data.results[].requestId | string | N | 물어본 번호 |
| 200 | data.results[].result | string | N | STORED 저장함(최초 이관), APPLIED 정정 완료, REJECTED 최종 거절, HELD 잔액 부족 보류(미확정), PROCESSING 처리 중(미확정), NOT_FOUND 없음 |
| 200 | data.results[].rejectReason | string | Y | REJECTED일 때. 최초 이관은 WITHDRAWN·ORIGIN_CONFLICT, 정정은 WITHDRAWN·STALE_VERSION·VERSION_CONFLICT |
| 200 | data.results[].linkedRequestId | string | Y | 처음 건에 연결한 번호였으면 처음 건의 요청 번호. 이때 `result`와 아래 값은 처음 건의 것 |
| 200 | data.results[].migrationId | string | Y | 이관 내역 번호(저장 번호) |
| 200 | data.results[].adjustmentId | string | Y | 정정 번호. 정정을 물었을 때 |
| 200 | data.results[].decidedAt | string | Y | 결과를 확정한 시각. 미확정이면 null |
| 200 | data.results[].stored | object | Y | 최초 이관의 최초 확정 결과. API-MIL-12의 `data`와 같은 필드. STORED일 때만 |
| 200 | data.results[].adjustment | object | Y | 정정의 결과. API-MIL-13의 `data`와 같은 필드. APPLIED·HELD·REJECTED일 때 |

이관 저장과 정정은 한 트랜잭션으로 끝나 지금 구조에서는 PROCESSING으로 남는 기록이 없습니다(ERD 3.22). 값은 기능명세서의 '처리 중'에 맞춰 두고, 받는 쪽은 HELD와 같이 미확정으로 다룹니다.

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | MIL_RESULT_QUERY_INVALID | 번호가 0개이거나 100개(안) 초과, 모르는 요청 종류 | F-MIL-13 제공 범위(저장 결과 조회) |
| 403 | MIL_FORBIDDEN | 호출자가 integration·tenant가 아니거나 `X-Tenant-ID`가 `tenantId`와 다름 | F-MIL-13 흐름(권한·원 지자체 확인) |

```http
POST /internal/mileage/migration-result-queries HTTP/1.1
X-Internal-Service: integration
X-Internal-Token: <internal-token>
X-Tenant-ID: 001
Content-Type: application/json

{"tenantId":"001","requestType":"ADJUSTMENT","requestIds":["0193d4e7-1da0-7fa4-a501-f4c7b1632073","0193d4e7-1da0-7fa4-a501-f4c7b1632074"]}
```

```json
{
  "data": {
    "requestType": "ADJUSTMENT",
    "results": [
      {
        "requestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632073",
        "result": "REJECTED",
        "rejectReason": "WITHDRAWN",
        "linkedRequestId": null,
        "migrationId": "0193d4e7-1da0-7fa4-a501-f4c7b1632065",
        "adjustmentId": "0193d4e7-1da0-7fa4-a501-f4c7b1632075",
        "decidedAt": "2026-12-19T12:00:00+09:00",
        "stored": null,
        "adjustment": {
          "requestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632073",
          "adjustmentId": "0193d4e7-1da0-7fa4-a501-f4c7b1632075",
          "migrationId": "0193d4e7-1da0-7fa4-a501-f4c7b1632065",
          "userId": "0193d4e7-1da0-7fa4-a501-f4c7b1632051",
          "outcome": "REJECTED",
          "rejectReason": "WITHDRAWN",
          "linkedRequestId": null,
          "linkedOutcome": null,
          "appliedVersion": 1,
          "receivedVersion": 2,
          "pointsBefore": 350,
          "pointsAfter": 100,
          "diffPoints": null,
          "availableBefore": null,
          "availableAfter": null,
          "migratedAvailable": "120",
          "heldAmount": "0",
          "decidedAt": "2026-12-19T12:00:00+09:00"
        }
      },
      {
        "requestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632074",
        "result": "NOT_FOUND",
        "rejectReason": null,
        "linkedRequestId": null,
        "migrationId": null,
        "adjustmentId": null,
        "decidedAt": null,
        "stored": null,
        "adjustment": null
      }
    ]
  }
}
```

<a id="api-mil-15" name="api-mil-15"></a>

### 3.5 API-MIL-15 적립 대조의 마감 결과 조회

- GET `/internal/mileage/recon-scopes/{tenantId}` · F-MIL-12 적립 대조(4단계, E2) · D-MIL-34, D-MIL-44, Rent D-RNT-144
- 부르는 서비스는 tenant입니다. 철거 전 확인(Tenant F-TNT-12 정리 확인의 마감 대조 증빙)에서 적립 대조의 '마감 날짜까지 대조 완료' 기록을 읽습니다. 모양은 [API-STT-03](../statistics/Statistics_API명세서.md#api-stt-03)과 같게 했습니다. mileage의 원천은 지역 rental 하나라 원천 목록 없이 한 건으로 답합니다.
- mileage는 `earn_reconcile_tenant`와 `earn_reconcile_day`에 저장한 값만 답합니다. 이 요청 안에서 대조를 돌리거나 다른 서비스를 부르지 않습니다. 철거 뒤에도 이전 지자체 번호로 답합니다(ERD 6장: `CLOSED` 행은 계속 둠).
- 증빙은 `scopeStatus`가 `COMPLETED`일 때뿐입니다. `ACTIVE`(마감 표시만 받았거나 아직 대조 중)와 `NO_RESPONSE`(무응답 제외)는 완료가 아닙니다(D-MIL-34).
- 저장 코드는 응답 값으로 바꿔 답합니다. `earn_reconcile_tenant.status`의 `ACTIVE` → `ACTIVE`, `CLOSED` → `COMPLETED`, `EXCLUDED` → `NO_RESPONSE`입니다. tenant가 API-STT-03과 같은 값으로 읽게 하려는 것입니다.
- 무응답일 때: tenant는 완료로 보지 않고 철거를 보류한 채 다음 확인 때 다시 묻습니다. 조회라서 그대로 다시 불러도 됩니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Internal-Service | string | Y | 호출자 | tenant |
| header | X-Internal-Token | string | Y | 내부 인증 | 공통 규격 3장 |
| header | X-Request-ID | string | Y | 추적 번호 | 상위 호출에서 이어받음 |
| path | tenantId | string | Y | 대상 지자체 번호. 철거 뒤에도 이전 번호 그대로 | 숫자 3자리 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.tenantId | string | N | 지자체 번호 |
| 200 | data.isCompleted | boolean | N | `scopeStatus`가 `COMPLETED`인지. 대조 대상에 든 적이 없으면 거짓 |
| 200 | data.scopeStatus | string | Y | `ACTIVE` 대조 대상, `COMPLETED` 마감 날짜까지 대조 완료, `NO_RESPONSE` 무응답 제외(마감 날짜 미수신, 완료 증빙 제외). 대조 대상에 든 적이 없으면(`earn_reconcile_tenant` 행 없음) null |
| 200 | data.closingDate | string | Y | rental이 '대조 마감' 표시와 함께 준 마감 날짜(`close_date`). 받기 전이거나 무응답 제외면 null |
| 200 | data.lastDoneDate | string | Y | 끊기지 않고 대조를 끝낸 마지막 날짜(`last_done_date`) |
| 200 | data.pendingCount | integer | N | 끝내지 못한 대조 날짜 수(`earn_reconcile_day`의 `PENDING`). 적용 이력 확인을 기다리는 날짜 포함. 0이 아니면 완료가 아님 |
| 200 | data.noResponseDays | integer | N | 연속으로 응답하지 않은 날 수. 응답하면 0 |
| 200 | data.closedAt | string | Y | 대상에서 뺀 시각. 대조 완료 시각 또는 무응답 제외 시각. `ACTIVE`면 null |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | MIL_INVALID_REQUEST | 지자체 번호 형식 오류 | 공통 설계 6.3 |
| 403 | MIL_FORBIDDEN | 호출자가 tenant가 아니거나 내부 인증 실패 | 공통 규격 3장 |
| 404 | MIL_TENANT_NOT_FOUND | mileage에 그 지자체의 사본(`tenant_snapshot`)이 없음 | 공통 규격 6장(대상 없음) |

F-MIL-12 적립 대조 E2의 무응답 제외와 4단계의 대조 완료는 오류가 아니라 `scopeStatus` 값으로 답합니다.

```http
GET /internal/mileage/recon-scopes/001 HTTP/1.1
X-Internal-Service: tenant
X-Internal-Token: <internal-token>
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632095
```

```json
{
  "data": {
    "tenantId": "001",
    "isCompleted": true,
    "scopeStatus": "COMPLETED",
    "closingDate": "2026-12-10",
    "lastDoneDate": "2026-12-10",
    "pendingCount": 0,
    "noResponseDays": 0,
    "closedAt": "2026-12-11T03:41:12+09:00"
  }
}
```

### 3.6 호출하는 상대 API

요청·응답은 제공하는 서비스의 문서가 정하고 이 문서는 그 경로·필드 이름·코드 값을 따릅니다. 모든 호출은 한 단계이고 잠금을 잡은 채로 부르지 않습니다. 서킷 브레이커가 열린 경우와 503은 응답 없음과 같게 처리합니다(부록 B.1).

| 제공 서비스 | 기능 번호와 이름 | 상대 문서 | 쓰는 목적 | 무응답 처리 |
|---|---|---|---|---|
| payment | F-PAY-08 결제 상태 조회 | [API-PAY-09](../payment/Payment_API명세서.md#api-pay-09) `POST /internal/payment/payment-status-queries` | F-MIL-08 미종결 결제 보류 자동 대사. 보류 뒤 5분이 지난 결제 번호를 `paymentIds`에 최대 100건(안) 담아 묻고 `isFound`, `status`, `closedAt`, `mileageLastSeq`를 받음. `isFound = false`면 보류 해제 | 보류 상태를 그대로 두고 다음 확인 시각(1분 → 5분 → 10분, 그 뒤 10분마다(안))에 다시 물음(F-MIL-08 E1) |
| payment | F-PAY-09 월 대사·환불 대조 자료 제공(하루 환불 합계) | [API-PAY-13](../payment/Payment_API명세서.md#api-pay-13) `GET /internal/payment/daily-refund-summaries` | F-MIL-11 환불 복구 대조. `tenantId`, `date`로 지자체·날짜마다 묻고 `refundCount`, `mileageRestoreAmountTotal`을 자기 환불 복구 건수·합계와 비교 | 그 지자체만 5분(안) 뒤 다시. 그날 끝내지 못하면 다음 날 그 날짜도 함께(F-MIL-11 E1) |
| payment | F-PAY-09 월 대사·환불 대조 자료 제공(하루 환불 목록) | [API-PAY-14](../payment/Payment_API명세서.md#api-pay-14) `GET /internal/payment/daily-refunds` | F-MIL-11 환불 복구 대조. 합계가 다를 때만 `size` 1,000(안)씩 `page.nextCursor`로 이어 받아 `refundReasonId`로 빠진 환불을 찾고 `paymentId`, `userId`, `tenantId`, `mileageRestoreAmount`, `completedAt`으로 복구를 채움 | 위와 같음 |
| 지역 rental | F-RNT-32 날짜별 대여 집계 조회(적립 대조, 정정 재전송 대조) | [API-RNT-41](../rental/Rent_API명세서.md#api-rnt-41) `GET /internal/rental/daily-rentals` | F-MIL-12 적립 대조. 지자체마다 `X-Tenant-ID`를 붙여 따로 부름. `usage=FIRST_END`로 전날 최초 종료를, `usage=CORRECTED`로 전날 정정 재전송을 `size` 1,000(안)씩 받음. `totalCount`를 자기 기록 건수와 비교하고 `items[]`(EV-RNT-03과 같은 필드)로 빠진 대여 종료를 채움. `items[].userId`는 탈퇴가 확정된 회원의 대여면 null이고(Rent D-RNT-222), 이런 건은 적립하지 않고 대조용 기록만 남김(D-MIL-50). 필수 값이 빠진 응답으로 보지 않음. `isReconClosed`, `reconClosedDate`로 대조 마감을 확인 | 다음 날 그 날짜도 함께 대조. 다른 지자체는 계속(F-MIL-12 E1). 운영 종료가 적용 확정된 지자체가 대조 마감 표시 없이 7일(안) 연속 무응답이면 대상에서 빼고 EV-COM-01(F-MIL-12 E2) |
| tenant | F-TNT-14 지자체 최신 상태 확인 | [API-TNT-29](../tenant/Tenant_API명세서.md#api-tnt-29) `GET /internal/tenant/tenants/{tenantId}/status` | F-MIL-05 마일리지 대상 대여소 판정의 하루 한 번 사본 대조. `appliedNo`, `latestChangeNo`를 사본과 각각 비교해 더 클 때만 `operationStatus`, `flags.isRentalAllowed`, `appliedAt`, `reservation`(`reservationNo`, `targetStatus`, `effectiveAt`, `flags.isRentalAllowed`)을 반영. `reservation`이 null이면 예정을 지움. `reservationNo` 쿼리는 쓰지 않음. 사본에 없는 지자체의 EV-PRD-01을 받으면 그 지자체만 한 번 | 무응답과 503 `TNT_SOURCE_UNAVAILABLE`은 지금 사본을 그대로 쓰고 다음 날 다시. 404 `TNT_TENANT_NOT_FOUND`면 사본을 만들지 않고 그 지자체의 정책을 반영하지 않음 |
| tenant | F-TNT-18 실제 상태 변경 이력 제공 | [API-TNT-31](../tenant/Tenant_API명세서.md#api-tnt-31) `GET /internal/tenant/tenants/{tenantId}/status-histories` | F-MIL-05 마일리지 대상 대여소 판정의 누락 감지 뒤와 F-MIL-12 적립 대조에서 `afterAppliedNo`에 마지막 연속 확인 번호(`verified_applied_no`)를 넣어 그 뒤의 실제 전이 `histories[]`(`previousAppliedNo`, `appliedNo`, `operationStatus`, `appliedAt`)를 받음. 한 번도 맞추지 못했으면 쿼리 없이 등록부터 받음. 기간(`from`·`to`)은 쓰지 않음. `previousAppliedNo`가 이어지는 데까지만 연속 확인 번호를 올림. 판정 트랜잭션 밖에서 부름 | 무응답, 503, 200의 `isComplete = false`(`incompleteAfterAppliedNo` 뒤 구간)는 연속 확인 지점을 그대로 두고, 미확인 구간에 걸린 적립은 대기로 둔 뒤 다음 대조에서 다시 확인. 이력을 확인하기 전에는 그날 대조를 마감하지 않음 |

상대의 코드 값을 mileage ERD의 값으로 바꿔 저장하는 것은 아래와 같습니다. 상대 문서의 값이 원본입니다.

| 상대 값 | 나오는 곳 | mileage가 저장하는 값 |
|---|---|---|
| `status` SUCCEEDED | API-PAY-09, EV-PAY-01 | `payment_mileage.pay_result` SUCCESS |
| `status` FAILED · CANCELED · EXPIRED | API-PAY-09, EV-PAY-01 | 같은 이름 |
| `isFound = false` | API-PAY-09 | `pay_result` NOT_FOUND |
| `status` PENDING · APPROVING | API-PAY-09 | 저장하지 않음. 아직 끝나지 않은 결제라 다음 확인 시각으로 미룸 |
| `endReason` 다섯 값, `usage` FIRST_END · CORRECTED | API-RNT-41, EV-RNT-03 | `endReason`은 같은 이름. `usage`는 최초 종료 기록과 정정 기록으로 나눠 저장 |
| `items[].userId` null | API-RNT-41 | 새 대여면 `rental_earn.user_id` NULL, `skip_reason` WITHDRAWN. 이미 있는 대여의 `user_id`와 판정 결과는 바꾸지 않음(D-MIL-50) |
| `operationStatus` REGISTERED · READY · ACTIVE · PAUSED · ENDED | API-TNT-29, EV-TNT-02 | `tenant_snapshot.current_status`. 같은 코드 |
| `flags.isRentalAllowed` | API-TNT-29, EV-TNT-02 | `tenant_snapshot.is_earn_allowed`. 판정값 7개 가운데 이것만 저장 |
| `appliedNo`, `appliedAt`, `latestChangeNo`(이벤트는 `changeNo`) | API-TNT-29, EV-TNT-02 | `applied_no`, `applied_at`, `latest_change_no` |
| `reservation.reservationNo`, `reservation.targetStatus`, `reservation.effectiveAt`, `reservation.flags.isRentalAllowed` | API-TNT-29, EV-TNT-02 | `reservation_no`, `scheduled_status`, `scheduled_at`, `is_scheduled_earn_allowed`. 저장만 하고 판정에 쓰지 않음(D-MIL-10) |
| `histories[].previousAppliedNo`, `appliedNo`, `operationStatus`, `appliedAt` | API-TNT-31 | `tenant_status_history`의 `previous_applied_no`, `applied_no`, `status`, `applied_at`. `source`는 `LOOKUP`(EV-TNT-02의 `APPLY`로 넣은 행은 `EVENT`) |
| (없음) 이력의 판정값 | API-TNT-31 | `tenant_status_history.is_earn_allowed`. API-TNT-31은 판정값을 담지 않으므로 `operationStatus`가 `ACTIVE`면 참, 아니면 거짓으로 채움(Tenant R-TNT-01 상태표) |

## 4. 보내는 이벤트

공통 봉투는 공통 규격 4.2를 따릅니다. 업무 변경과 같은 트랜잭션에서 아웃박스에 넣습니다. 다시 보낼 때 처음의 `eventId`, 발생 시각, 본문을 그대로 씁니다. 알림 요청의 여덟 항목은 공통 설계 10.3을 따르고, 필드 이름은 먼저 올라온 [Station API 명세서](../station/Station_API명세서.md) 4.2와 [Bike API 명세서](../bike/Bike_API명세서.md) 4.4의 것을 썼습니다. 수신 계정을 찾는 일과 채널(알림함만)은 notification이 정합니다. notification은 두 이벤트를 고치지 않고 그대로 읽습니다([Notification API 명세서](../notification/Notification_API명세서.md) 5.1~5.4). `targetRoles`는 account 역할 코드이고, 업무값을 이은 `causeId`는 200자 이하(안)로 받습니다.

<a id="ev-mil-02" name="ev-mil-02"></a>

### 4.1 EV-MIL-02 마일리지 적립·예산 알림 요청

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `central.mileage.alert-requested` | 적립은 `targetUserId`(회원 번호), 예산 알림은 `causeId` | 1 | 아래 세 가지 | notification(F-NTF-03 알림 저장 및 전송) |

| alertType | 발행 시점 | 한 번만 보내는 기준 | 받는 사람 |
|---|---|---|---|
| MIL_EARNED | 대여 번호별 최초 1P 이상 적립 확정. 적립 대조의 보완으로 처음 지급된 경우 포함(F-MIL-06 반납 완료 마일리지 적립 6단계, F-MIL-12 적립 대조 3단계) | `rental_earn.is_notified`. 대여 번호당 한 번 | 시민(알림함만) |
| MIL_ALLOCATION_FAILED | 총예산 미등록으로 그달 배정 실패(F-MIL-10 지자체 월 예산 자동 배정 E1) | `month_plan`의 NO_BUDGET 행을 넣은 때. 대상 월별 한 번 | 중앙 MASTER(웹 알림함만) |
| MIL_BUDGET_EXHAUSTED | 지자체 월 예산이 소진 중단으로 전환(F-MIL-02 A2, F-MIL-06 E1, F-MIL-10 7단계) | `tenant_month_budget.exhaust_seq`를 올린 때. 중단으로 들어갈 때마다 한 번. 재개 뒤 다시 소진되면 새 원인 번호 | 중앙 MASTER(웹 알림함만) |

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| alertType | string | Y | MIL_EARNED, MIL_ALLOCATION_FAILED, MIL_BUDGET_EXHAUSTED |
| priority | string | Y | NORMAL 보통 |
| targetUserId | string | 조건부 | MIL_EARNED일 때 시민의 회원 번호 |
| targetRoles | string[] | 조건부 | 예산 알림일 때 `["CENTRAL_MASTER"]` |
| targetTenantId | string | N | 수신 대상의 지자체 번호. 중앙 MASTER는 소속 지자체가 없어 null. 시민 알림에는 넣지 않음 |
| occurredAt | string | Y | 업무 발생 시각. 적립 확정, 배정 실패 기록, 소진 중단 전환 시각 |
| validUntil | string | Y | 발송 유효 시각. 적립은 발생 뒤 24시간(안), 예산 알림은 대상 연월의 다음 달 1일 00:00 KST(안) |
| causeId | string | Y | 원인 번호. 적립은 대여 번호, 배정 실패는 `ALLOCATION_FAILED:{대상 연월}`, 소진은 `{대상 연월}:{지자체 번호}:{소진 중단 횟수}` |
| businessId | string | Y | 업무 번호. 적립은 대여 번호, 예산 알림은 `causeId`와 같은 값 |
| params | object | Y | 문구에 필요한 값 |
| params.rentalId | string | 조건부 | MIL_EARNED. 대여 번호 |
| params.tenantId | string | 조건부 | MIL_EARNED는 대여 지자체, MIL_BUDGET_EXHAUSTED는 소진된 지자체 |
| params.rentPaid | integer | 조건부 | MIL_EARNED. 대여 지급분의 실제 적립액(P). 한도·예산으로 줄어든 뒤의 값. 지급하지 않은 쪽은 0 |
| params.returnPaid | integer | 조건부 | MIL_EARNED. 반납 지급분의 실제 적립액(P). 지급하지 않은 쪽은 0 |
| params.totalPaid | integer | 조건부 | MIL_EARNED. 두 값의 합(P). 1 이상 |
| params.targetMonth | string | 조건부 | 예산 알림. 대상 연월 `YYYY-MM` |
| params.fiscalYear | integer | 조건부 | MIL_ALLOCATION_FAILED. 총예산이 없는 회계연도 |
| params.remaining | string | 조건부 | MIL_BUDGET_EXHAUSTED. 전환 때의 당월 남은 예산(P) |
| params.exhaustSeq | integer | 조건부 | MIL_BUDGET_EXHAUSTED. 그달 소진 중단으로 들어간 횟수 |

- 봉투의 `tenantId`는 적립이면 대여 지자체, 소진이면 그 지자체, 배정 실패면 null입니다.
- 적립 알림의 금액은 처음 보낼 때의 값입니다. 알림을 보낸 뒤 보완 적립이 더 생겨도 다시 보내지 않습니다(F-MIL-12 적립 대조 3단계). 실제 적립 0P는 보내지 않습니다(D-MIL-04).
- 대여·반납 양쪽 금액을 0P인 쪽까지 담습니다(D-MIL-38). 시민 한 명의 알림은 회원 번호를 키로 써서 순서를 지킵니다.

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1632081",
  "eventType": "EV-MIL-02",
  "schemaVersion": 1,
  "occurredAt": "2026-12-19T09:12:00+09:00",
  "tenantId": "001",
  "payload": {
    "alertType": "MIL_EARNED",
    "priority": "NORMAL",
    "targetUserId": "0193d4e7-1da0-7fa4-a501-f4c7b1632051",
    "occurredAt": "2026-12-19T09:12:00+09:00",
    "validUntil": "2026-12-20T09:12:00+09:00",
    "causeId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632031",
    "businessId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632031",
    "params": {
      "rentalId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632031",
      "tenantId": "001",
      "rentPaid": 100,
      "returnPaid": 0,
      "totalPaid": 100
    }
  }
}
```

<a id="ev-com-01" name="ev-com-01"></a>

### 4.2 EV-COM-01 운영 경보 요청

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `central.mileage.ops-alert-requested` | `causeId` | 1 | 아래 네 가지 | notification(ROOT 운영 채널) |

| alertType | 발행 시점 | 한 번만 보내는 기준 | causeId |
|---|---|---|---|
| MIL_NO_ANNUAL_BUDGET | 그 회계연도 총예산이 없어 그달을 배정하지 않음(F-MIL-10 지자체 월 예산 자동 배정 E1). EV-MIL-02의 배정 실패와 따로 보냄 | `month_plan`의 NO_BUDGET 행을 넣은 때 | `NO_ANNUAL_BUDGET:{대상 연월}` |
| MIL_REFUND_RECONCILE_DELAYED | 환불 대조가 payment 무응답 등으로 시작 시각(`refund_reconcile.created_at`)부터 1시간이 지나도 끝나지 않음(F-MIL-11 환불 복구 대조 E1, D-MIL-48). 5분 재시도는 계속 | `refund_reconcile.delay_alerted_at`을 NULL에서 채운 때 | `REFUND_RECONCILE_DELAYED:{지자체 번호}:{날짜}` |
| MIL_REFUND_MISMATCH | 환불 대조에서 채운 뒤에도 건수·합계가 다르거나 같은 환불 사유 번호인데 금액이 다름(F-MIL-11 환불 복구 대조 E2). 잔액은 바꾸지 않음 | `refund_reconcile.status`를 MISMATCH로 바꾼 때 | `REFUND_MISMATCH:{지자체 번호}:{날짜}` |
| MIL_EARN_RECONCILE_EXCLUDED | 운영 종료가 적용 확정된 지자체가 대조 마감 표시 없이 7일(안) 연속 응답하지 않아 적립 대조 대상에서 뺌(F-MIL-12 적립 대조 E2) | `earn_reconcile_tenant.status`를 EXCLUDED로 바꾼 때 | `EARN_RECONCILE_EXCLUDED:{지자체 번호}` |

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| alertType | string | Y | 위 네 값 |
| target | string | Y | ROOT 고정 |
| priority | string | Y | URGENT 즉시 |
| occurredAt | string | Y | 경보 조건을 확인한 시각 |
| validUntil | string | Y | 처음 요청한 시각에서 24시간 뒤(안). 다시 보내도 늘리지 않음 |
| causeId | string | Y | 위 표의 값. 같은 원인은 한 번 |
| businessId | string | Y | `causeId`와 같은 값 |
| params | object | Y | 경보 문구에 필요한 값. 회원 번호와 개별 내역은 넣지 않음 |
| params.tenantId | string | 조건부 | 환불 대조와 적립 대조 경보의 지자체 번호 |
| params.targetMonth | string | 조건부 | MIL_NO_ANNUAL_BUDGET. 대상 연월 |
| params.targetDate | string | 조건부 | MIL_REFUND_MISMATCH·MIL_REFUND_RECONCILE_DELAYED. 환불 완료 날짜 |
| params.delayedMinutes | integer | 조건부 | MIL_REFUND_RECONCILE_DELAYED. 대조 시작 시각부터 경과한 분 |
| params.paymentCount | integer | 조건부 | MIL_REFUND_MISMATCH. payment가 답한 환불 건수 |
| params.paymentSum | string | 조건부 | MIL_REFUND_MISMATCH. payment가 답한 마일리지 복구액 합계(P) |
| params.localCount | integer | 조건부 | MIL_REFUND_MISMATCH. mileage의 환불 복구 건수 |
| params.localSum | string | 조건부 | MIL_REFUND_MISMATCH. mileage의 복구액 합계(P) |
| params.noResponseDays | integer | 조건부 | MIL_EARN_RECONCILE_EXCLUDED. 연속 무응답 날 수 |
| params.lastDoneDate | string | 조건부 | MIL_EARN_RECONCILE_EXCLUDED. 끊기지 않고 대조를 끝낸 마지막 날짜. 없으면 null |

- 봉투의 `tenantId`는 지자체가 있는 경보면 그 번호, 총예산 경보면 null입니다.
- `priority`와 `validUntil`은 bike·integration의 EV-COM-01과 같은 값으로 잡았습니다.

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1632091",
  "eventType": "EV-COM-01",
  "schemaVersion": 1,
  "occurredAt": "2026-12-19T03:20:00+09:00",
  "tenantId": "001",
  "payload": {
    "alertType": "MIL_REFUND_MISMATCH",
    "target": "ROOT",
    "priority": "URGENT",
    "occurredAt": "2026-12-19T03:20:00+09:00",
    "validUntil": "2026-12-20T03:20:00+09:00",
    "causeId": "REFUND_MISMATCH:001:2026-12-18",
    "businessId": "REFUND_MISMATCH:001:2026-12-18",
    "params": {
      "tenantId": "001",
      "targetDate": "2026-12-18",
      "paymentCount": 12,
      "paymentSum": "4300",
      "localCount": 11,
      "localSum": "4000"
    }
  }
}
```

## 5. 받는 이벤트

컨슈머 그룹은 `mileage-central`입니다. 지역 서비스의 토픽(`{지자체 번호}.rental.…`, `{지자체 번호}.prediction.…`)은 모든 지자체 것을 받습니다. 공통 `processed_event`를 쓰지 않고 업무 번호와 순번·상태로 중복과 순서를 가립니다(ERD 5장). 처리에 실패하면 1초·5초·30초·5분 간격으로 최대 10번 다시 하고 실패 토픽으로 보냅니다. 적립 실패가 반납 완료를 되돌리지 않습니다. payload는 보내는 서비스의 명세서가 정합니다. 상대 API 명세서 4장의 토픽과 필드 이름을 그대로 적었습니다.

| 이벤트·원본 링크 | 발행 서비스 | 사용하는 필드 | 중복·순서 판정 | 처리 기능·누락 복구 |
|---|---|---|---|---|
| [EV-PRD-01 마일리지 정책](../prediction/Prediction_API명세서.md#ev-prd-01)<br>`{tenantId}.prediction.mileage-policy` | 지역 prediction | `tenantId`, `baseAt`, `policySeq`(지자체 단위로 한 값), `policyId`, `policyModelVersion`(정책을 적용하는 대여소가 없는 회차는 `NONE`(안)), `validFrom`(포함. 예측 기준 시각. AI 응답이 늦었으면 prediction이 결과를 저장한 시각), `validUntil`(제외. 다음 10분 경계. `station_target.valid_to`로 저장), `stations[].stationId`, `stations[].isRentPaid`, `stations[].rentAmount`, `stations[].isReturnPaid`, `stations[].returnAmount` | 지자체마다 `tenant_policy.last_policy_seq`보다 큰 순번만 반영. 같거나 작으면 버림. 대여소별 판정은 `uq_target_decision` | F-MIL-05 마일리지 대상 대여소 판정. 빠진 회차는 채우지 않음. 유효 구간이 지나면 그 대여소는 '없음'이고 `validFrom` 전의 대여·반납에는 소급하지 않음(D-MIL-25). 금액은 제안 금액이고 1인 한도는 mileage가 적용(D-MIL-45). 운행 현황이 없어 AI가 정책을 보류한 대여소는 `false`·0으로 옴. 사본에 없는 지자체면 Tenant F-TNT-14 지자체 최신 상태 확인(API-TNT-29)을 한 번 부름 |
| [EV-TNT-02 지자체 상태 변경](../tenant/Tenant_API명세서.md#ev-tnt-02)<br>`central.tenant.status-changed` | tenant | `tenantId`, `changeType`(`SCHEDULE`·`REPLACE`·`CANCEL`·`APPLY`), `changeNo`, `appliedNo`, `previousAppliedNo`, `operationStatus`, `flags.isRentalAllowed`, `appliedAt`, `reservation.reservationNo`, `reservation.targetStatus`, `reservation.effectiveAt`, `reservation.flags.isRentalAllowed`, `closedReservationNo`(확인·기록용. 반영 조건이 아님). `flags`의 나머지 여섯 값, `terminationType`, `endedAt`은 쓰지 않음. 저장하는 컬럼은 3.6의 대응표 | 예정은 `changeNo`가 사본의 `latest_change_no`보다 클 때만 `reservation`으로 통째로 바꾸고 null이면 지움. 현재 상태·판정값·`applied_no`는 `APPLY`이고 `appliedNo`가 사본의 `applied_no`보다 클 때만 따로 바꿈. `appliedNo`가 더 크지 않은 늦은 `APPLY`는 이력(`pk_tenant_status_history`)만 채우고 현재 상태를 되돌리지 않음. `APPLY`의 `previousAppliedNo`가 연속 확인 번호(`verified_applied_no`)와 이어지지 않으면 누락으로 표시(`is_history_gap`) | F-MIL-05 마일리지 대상 대여소 판정(`APPLY` 때만 대상 재판정, 판정 시각은 `appliedAt`), F-MIL-10 지자체 월 예산 자동 배정(배정 대상). 놓친 변경은 하루 한 번 Tenant F-TNT-14 지자체 최신 상태 확인(API-TNT-29)으로, 빠진 적용 이력은 Tenant F-TNT-18 실제 상태 변경 이력 제공(API-TNT-31)으로 채움 |
| [EV-RNT-03 대여 종료](../rental/Rent_API명세서.md#ev-rnt-03)<br>`{tenantId}.rental.ride-ended` | 지역 rental | 봉투의 `tenantId`·`occurredAt`, `rentalId`, `userId`, `startedAt`, `rentStationId`, `dueAt`, `endedAt`, `returnStationId`, `endReason`(`RETURNED`만 적립 대상), `isLateReturn`, `isCorrection` | 대여 번호당 한 행(`pk_rental_earn`). 최초 종료와 정정을 따로 기록. 정정은 적립하지 않았던 대여만 한 번 다시 판정. 정정이 먼저 오면 정정 값으로 한 번 판정하고 늦은 최초 종료는 대조용 기록만 채움. 적립 대조가 회원 번호 없이 먼저 남긴 대여(D-MIL-50)도 대조용 기록만 채움. 적립은 `uq_ledger_earn` | F-MIL-06 반납 완료 마일리지 적립. 빠진 이벤트는 F-MIL-12 적립 대조가 다음 날 Rent F-RNT-32 날짜별 대여 집계 조회(API-RNT-41)로 채움 |
| [EV-PAY-01 결제 종료](../payment/Payment_API명세서.md#ev-pay-01)<br>`central.payment.payment-closed` | payment | `paymentId`, `userId`, `tenantId`, `status`(3.6의 대응표대로 저장), `closedAt`, `items[].mileageAmount`(합계가 사용 확정액), `mileageLastSeq` | `payment_mileage.is_closed`가 거짓일 때만 끝냄. 사용은 `uq_ledger_use`. 보류 호출보다 먼저 오면 끝난 결제로 기록해 늦은 보류를 거절. 마일리지 마지막 차수가 없는 결제는 보류를 요청한 적이 없어 넘김 | F-MIL-07 결제 마일리지 보류 · 확정 · 복구 1·2단계. 성공이면 마지막 차수의 보류를 사용 확정하고 앞 차수 보류를 풂. 아니면 해제(탈퇴 뒤면 소멸). 빠진 이벤트는 F-MIL-08 미종결 결제 보류 자동 대사가 보류 5분 뒤부터 Payment F-PAY-08 결제 상태 조회(API-PAY-09)로 채움 |
| [EV-PAY-02 환불 완료](../payment/Payment_API명세서.md#ev-pay-02)<br>`central.payment.refund-completed` | payment | `paymentId`, `refundReasonId`, `userId`, `tenantId`, `mileageRestoreAmount`, `completedAt` | 환불 사유 번호(`uq_ledger_refund`). 환불끼리는 순서와 무관. 복구액 0P는 넘김. 탈퇴 확정과의 앞뒤는 회원 계정 행 잠금과 탈퇴 표시 | F-MIL-07 결제 마일리지 보류 · 확정 · 복구 3단계. 탈퇴한 이용자면 복구하지 않고 소멸로 기록(E3). 빠진 이벤트는 F-MIL-11 환불 복구 대조가 다음 날 Payment F-PAY-09 월 대사·환불 대조 자료 제공(API-PAY-13·14)으로 채움(E4) |
| [EV-ACC-04 탈퇴 확정](../account/Account_API명세서.md#ev-acc-04)<br>`central.account.withdrawal-confirmed` | account | `userId`, `confirmedAt`(다시 와도 처음 값). `withdrawalRequestId`는 저장하지 않음. 지역 토픽 `central.account.withdrawal-confirmed-region`(안)은 구독하지 않음 | `mileage_account.is_withdrawn`이 거짓일 때만 처리. `uq_ledger_withdrawal`. 이관 저장·정정과는 회원 계정 행 잠금으로 차례대로(D-MIL-36) | F-MIL-09 회원 탈퇴 마일리지 소멸. 잔액 소멸, 잔액 부족 보류 정정의 거절 확정, 이관분의 지자체 배분(D-MIL-43). 이후 API-MIL-11·12·13은 거절. 누락 복구는 따로 없고 공통 재시도와 실패 토픽을 따름 |

## 6. 오류 코드 전체

401(로그인 필요)과 경로 구역의 역할 거절은 Gateway가 답합니다. 400의 `message`에는 틀린 항목을 적습니다.

| 코드 | HTTP | 시민·호출자 안내 | API·예외 | 재시도 |
|---|---|---|---|---|
| MIL_INVALID_REQUEST | 400 | 입력 형식이 올바르지 않습니다. | API-MIL-01~05·08·11·15 · 공통 설계 6.3 | 입력을 고쳐 다시 |
| MIL_PERIOD_INVALID | 400 | 조회 기간을 다시 선택해 주세요. | API-MIL-03 F-MIL-02 E2, API-MIL-06 F-MIL-03 E1, API-MIL-09·10 F-MIL-04 E1 | 기간을 고쳐 다시 |
| MIL_RULE_RANGE_INVALID | 400 | 지급 기준의 허용 범위를 확인해 주세요. | API-MIL-02 F-MIL-01 E1 | 값을 고쳐 다시 |
| MIL_BUDGET_AMOUNT_INVALID | 400 | 금액을 0 이상의 정수로 입력해 주세요. | API-MIL-04·05 F-MIL-02 E2 | 금액을 고쳐 다시 |
| MIL_TARGET_MONTH_INVALID | 400 | 이번 달 예산만 조정할 수 있습니다. | API-MIL-04 F-MIL-02 E2 | 당월로 다시 |
| MIL_FISCAL_YEAR_INVALID | 400 | 지난 회계연도의 총예산은 바꿀 수 없습니다. | API-MIL-05 F-MIL-02 E2 | 연도를 고쳐 다시 |
| MIL_STATION_LIST_INVALID | 400 | 대여소는 한 지자체의 1~200곳(안)까지 조회할 수 있습니다. | API-MIL-07 입력 검증 | 나눠서 다시 |
| MIL_MIGRATION_INPUT_INVALID | 400 | 이관 요청의 입력값이 올바르지 않습니다. | API-MIL-12·13 F-MIL-13 E2 | 자동 재전송 중단. 입력 확인 |
| MIL_RESULT_QUERY_INVALID | 400 | 요청 종류와 번호 목록(100개(안) 이하)을 확인해 주세요. | API-MIL-14 F-MIL-13 저장 결과 조회 | 나눠서 다시 |
| MIL_IDEMPOTENCY_KEY_MISMATCH | 400 | 멱등 키가 요청 본문의 번호와 다릅니다. | API-MIL-11·12·13 · 공통 규격 3.2 | 키를 본문에 맞춰 다시 |
| MIL_FORBIDDEN | 403 | 권한이 없습니다. | API-MIL-01~05·09·10 R-MIL-01, API-MIL-12~14 F-MIL-13 권한·원 지자체 확인, API-MIL-15 공통 규격 3장 | 하지 않음 |
| MIL_TENANT_NOT_FOUND | 404 | 지자체를 찾을 수 없습니다. | API-MIL-15 · 공통 규격 6장 | 번호 확인 |
| MIL_MIGRATION_NOT_FOUND | 404 | 이관 내역을 찾을 수 없습니다. | API-MIL-13 F-MIL-13 E2 | 이관 내역 번호 확인 |
| MIL_RULE_CHANGED | 409 | 다른 저장이 먼저 반영됐습니다. 다시 조회해 주세요. | API-MIL-02 동시 저장 | 다시 조회한 뒤 |
| MIL_BUDGET_CHANGED | 409 | 다른 저장이 먼저 반영됐습니다. 다시 조회해 주세요. | API-MIL-04·05 동시 저장 | 다시 조회한 뒤 |
| MIL_TENANT_ENDED | 409 | 예산 배정 대상 지자체가 아닙니다. | API-MIL-04 F-MIL-02 E1 | 하지 않음 |
| MIL_BUDGET_BELOW_PAID | 409 | 이번 달 이미 지급한 금액보다 작게 줄일 수 없습니다. | API-MIL-04 F-MIL-02 E2 | 금액을 고쳐 다시 |
| MIL_BUDGET_NOT_READY | 409 | 아직 배정을 준비하고 있습니다. 잠시 후 다시 시도해 주세요. | API-MIL-04 F-MIL-02 E3 | 잠시 후 다시 |
| MIL_UNALLOCATED_EXCEEDED | 409 | 미배정 남은 예산을 넘습니다(남은 금액을 함께 안내). | API-MIL-04·05 F-MIL-02 E4 | 금액을 고쳐 다시 |
| MIL_BALANCE_INSUFFICIENT | 409 | 사용할 수 있는 마일리지가 부족합니다. | API-MIL-11 F-MIL-07 E1 | payment가 승인하지 않고 시민이 사용액을 다시 고름 |
| MIL_PAYMENT_CLOSED | 409 | 이미 끝난 결제입니다. | API-MIL-11 F-MIL-07 E2 | 하지 않음 |
| MIL_HOLD_SEQ_STALE | 409 | 더 나중의 승인 요청이 이미 반영됐습니다. | API-MIL-11 F-MIL-07 제공 범위 | 하지 않음 |
| MIL_HOLD_CONFLICT | 409 | 같은 요청 차수에 다른 내용이 왔습니다. | API-MIL-11 F-MIL-07 제공 범위 | 하지 않음. 차수를 올려 새로 요청 |
| MIL_USER_WITHDRAWN | 409 | 탈퇴한 이용자입니다. | API-MIL-11 D-MIL-08 | 하지 않음 |
| MIL_MIGRATION_REQUEST_CONFLICT | 409 | 이전 요청과 내용이 다릅니다. | API-MIL-12·13 F-MIL-13 E2 | 자동 재전송 중단. 기존 내용 확인 |

### HTTP 오류가 아닌 예외 흐름

| 예외 흐름 | 답하는 곳 |
|---|---|
| F-MIL-05 마일리지 대상 대여소 판정 E1 | API-MIL-07의 `targetType` NONE, 예상 지급량 0 |
| F-MIL-06 반납 완료 마일리지 적립 E1(예산 부족 미적립, 소진 중단 전환) | 내역과 적립 알림 없음. API-MIL-08의 `earns`에서 빠짐. 소진 중단 전환 때 EV-MIL-02 MIL_BUDGET_EXHAUSTED |
| F-MIL-06 반납 완료 마일리지 적립 E2(자격 없음·한도 0P) | 내역과 적립 알림 없음. API-MIL-06·08에 나오지 않음 |
| F-MIL-06 반납 완료 마일리지 적립 E3·E4(적립 대기) | 처리될 때까지 API-MIL-08의 `earns`가 빈 배열. 처리 뒤 적립되면 EV-MIL-02 MIL_EARNED |
| F-MIL-07 결제 마일리지 보류 · 확정 · 복구 E3(탈퇴한 이용자의 환불) | EV-PAY-02 처리에서 소멸로 기록. 응답 없음 |
| F-MIL-07 결제 마일리지 보류 · 확정 · 복구 E4(환불 완료 이벤트 누락) | F-MIL-11 환불 복구 대조가 다음 날 채움 |
| F-MIL-08 미종결 결제 보류 자동 대사 E1 | 3.6 호출하는 상대 API의 무응답 처리 |
| F-MIL-09 회원 탈퇴 마일리지 소멸 E1(잔액 0P) | 소멸 내역 없이 탈퇴 표시만 저장 |
| F-MIL-10 지자체 월 예산 자동 배정 E1(총예산 없음) | EV-MIL-02 MIL_ALLOCATION_FAILED와 EV-COM-01 MIL_NO_ANNUAL_BUDGET. API-MIL-03의 `planStatus` NO_BUDGET |
| F-MIL-10 지자체 월 예산 자동 배정 E2(이미 배정함) | 다시 배정하지 않음. 응답 없음 |
| F-MIL-11 환불 복구 대조 E1 | 3.6의 무응답 처리 |
| F-MIL-11 환불 복구 대조 E1(1시간 경과) | EV-COM-01 MIL_REFUND_RECONCILE_DELAYED |
| F-MIL-11 환불 복구 대조 E2 | EV-COM-01 MIL_REFUND_MISMATCH |
| F-MIL-12 적립 대조 E1 | 3.6의 무응답 처리 |
| F-MIL-12 적립 대조 E2 | EV-COM-01 MIL_EARN_RECONCILE_EXCLUDED. API-MIL-15의 `scopeStatus` NO_RESPONSE |
| F-MIL-13 기존 서비스 마일리지 이관 저장 · 금액 정정 E1(탈퇴 확정) | API-MIL-12·13의 `outcome` REJECTED, `rejectReason` WITHDRAWN. API-MIL-14의 `result` REJECTED |
| F-MIL-13 E2 가운데 기록으로 남기는 거절(같은 기존 서비스 포인트 기록의 소유자·내용 충돌, 버전 역전, 같은 버전의 다른 내용) | API-MIL-12의 ORIGIN_CONFLICT, API-MIL-13의 STALE_VERSION·VERSION_CONFLICT |
| F-MIL-13 E3(환산 0P) | API-MIL-12의 `outcome` STORED, `initialPoints` 0 |
| F-MIL-13 E4(응답 유실 뒤 재전송) | API-MIL-12·13이 처음 결과를 그대로 답함. HELD만 같은 번호로 재심사 |
| F-MIL-13 E5(잔액 부족) | API-MIL-13의 `outcome` HELD |

## 7. 미정

| 질문 | 영향받는 API·이벤트 | 협의 대상 | 확정 시점 |
|---|---|---|---|
| 확정본 버전을 `versionNo`(앞뒤를 비교하는 정수, 최초 저장 0, 정정 1 이상)와 `sourceVersion`(판 문자열)으로 나눠 받는 것. integration의 `wallet_correction.revision`과 `source_version`에 대응시킴 | API-MIL-12·13 | 환우(integration) | integration API 명세서의 호출 표를 채울 때 |
| 이관 저장·정정의 필드 이름과 길이(`closureRef`, `migrationRef`, `accountRequestId`, `sourceRecordId` 80자, `walletId` 80자, `originalExpiry` 200자), 발급 차수가 없을 때 null로 받는 것. 지원 단위는 `POINT` 하나로 정했고(D-MIL-46) 실자료에 다른 단위가 있으면 단위 코드와 환산 비율을 받아 더함 | API-MIL-12·13 | 환우(integration) | 같음 |
| 최종 거절을 HTTP 오류가 아니라 200의 `outcome` REJECTED로 답하는 것과 integration의 오류 분류(`ITG_TRANSFER_CONFLICT`, `ITG_WALLET_HELD` 등)의 대응 | API-MIL-12·13·14 | 환우(integration) | 같음 |
| API-MIL-11의 요청 필드 이름(`paymentId`, `requestSeq`, `userId`, `tenantId`, `amount`)과 거절 코드, `Idempotency-Key`를 `{paymentId}:{requestSeq}`로 보내는 것 | API-MIL-11 | 규성(payment) | payment API 명세서 대조 때 |
| 관리자 저장의 `expected…` 대조값과 예산 현황을 한 회계연도 안의 연월 범위로 받는 것, 정책 효과 조회 기간 상한 366일(안) | API-MIL-02~05·09·10 | 규성, 웹 | 화면 연동 전 |
