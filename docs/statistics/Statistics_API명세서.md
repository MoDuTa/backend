# 통계(statistics) 서비스 API 명세서

> **전국·지자체별 이용 현황과 재배치 절감 효과 조회, 일일 대조의 마감 결과 제공**
>
> 외부 API 2개 · 내부 API 1개 · 보내는 이벤트 0개 · 받는 이벤트 6개

- 담당 · 최규성 · 작성일 2026-12-19
- 기준 · [통계 기능명세서](./Statistics_기능명세서.md) 0.6·부록 B.4 · 기준 커밋 `e24e18a` · [통계 ERD](./Statistics_ERD.md) · [SQL](./Statistics_ERD.sql)
- 적용 · [공통 API·DB 규격](../공통_API·DB규격.md) 1~6장과 8장, [공통 설계](../공통_설계문서.md) 6~8장과 10장
- 경로 · Gateway가 외부 요청에서 `/api`를 뗀 뒤의 서비스 경로다. statistics는 중앙 서비스이고 내부 주소는 `http://statistics.central`이다
- 상대 문서 · [Rent API 명세서](../rental/Rent_API명세서.md)(API-RNT-40·41·42, EV-RNT-03), [FieldOps API 명세서](../field-ops/FieldOps_API명세서.md)(API-FOP-37·38·39, EV-FOP-01·04)에 맞췄다(3.2, 5장)
- 이 문서에서 정한 구현 기준 · 쿼리·응답 필드 이름, 기간 프리셋의 시작일 계산, 산출 불가를 `null`과 사유 코드로 답하는 방식, 증감률·기대 건수·FTE의 소수 자릿수, 안내 코드, 전체 조회의 추이 범위, 지자체 목록을 나누지 않고 한 번에 주는 것, 내부 API-STT-03의 응답 필드 이름. 계약에 영향이 큰 것은 7장에 적었다

"(안)"은 기능명세서의 제안값을 그대로 옮긴 것이다.

## 1. API 목록

기능명세서 부록 B.4와 0.6을 대조했다. statistics는 값을 바꾸는 API가 없어 멱등 키를 쓰지 않는다(ERD 5장).

| 번호 | 메서드 | 경로 | 호출자 | 기능 | 멱등 키 |
|---|---|---|---|---|---|
| API-STT-01 | GET | `/central/statistics/usage` | 중앙 MASTER, 중앙 GENERAL | F-STT-01 전국 · 지자체별 이용 현황 조회 | 없음 |
| API-STT-02 | GET | `/central/statistics/relocation-impact` | 중앙 MASTER, 중앙 GENERAL | F-STT-02 전국 · 지자체별 재배치 절감 효과 조회 | 없음 |
| API-STT-03 | GET | `/internal/statistics/recon-scopes/{tenantId}` | tenant | F-STT-04 일 1회 실제 기록 대조 · 보정(E3의 대조 마감 결과 제공, D-STT-10·18) | 없음 |

API-STT-03은 철거 전 확인(Tenant F-TNT-12 정리 확인)이 '마감 날짜까지 대조 완료' 기록을 읽는 조회다(D-STT-18, [Tenant API 명세서](../tenant/Tenant_API명세서.md) 3.5).

### 1.1 HTTP 요청이 없는 처리와 일정

| 기능 | 시작 조건·주기 | 복수 pod에서 한 번만 되게 하는 방법 |
|---|---|---|
| F-STT-03 통계 사전 집계 반영 | EV-RNT-03, EV-TNT-01·02·03, EV-FOP-01·04 수신(5장) | 대여 번호·방문 번호·기준 버전·적용 번호의 유일 제약과 번호 조건을 건 갱신으로 가린다. 한 날짜의 집계는 그날의 `usage_daily` 또는 `relocation_daily` 행을 잡고 실제로 새로 들어간 만큼만 올린다(D-STT-15, ERD 3장) |
| F-STT-04 일 1회 실제 기록 대조 · 보정 | 매일 새벽 02:00(안). 전날과 최근 14일(안), 이전 실패일, 두 정정 목록에서 찾은 원래 시작일, 늦은 이벤트 날짜 | `(지자체, 대조 구분, 대상 일자, 배치 날짜)` 유일 제약(`uq_recon_batch`)으로 대상 하나를 한 번만 확인한다. 스케줄은 ShedLock으로 한 pod만 실행하고, 이 조건은 잠금이 풀린 뒤 다시 돌 때를 위해 둔다. 재구성은 `REBUILDING` 행을 `DONE`으로 바꾼 쪽만 한다(D-STT-16) |
| F-STT-04 일 1회 실제 기록 대조 · 보정(보관 기간 정리) | 같은 스케줄의 끝. 익명 키 24개월, 반영 완료 업무 번호 90일(안), 대조 이력 1년(안) | 날짜 조건의 삭제라 두 번 돌아도 결과가 같다. 새 스케줄을 만들지 않는다(D-STT-17) |
| F-STT-04 일 1회 실제 기록 대조 · 보정(지자체 사본 대조) | 같은 스케줄. Tenant F-TNT-15 지자체 기본 정보 목록 조회(API-TNT-30)로 대상을 찾고 F-TNT-14 지자체 최신 상태 확인(API-TNT-29)의 두 번호를 비교, 빠진 적용 이력은 F-TNT-18 실제 상태 변경 이력 제공(API-TNT-31) | 더 큰 번호만 반영하는 조건부 갱신. 활성 기간은 연속 이력 확인 번호가 직전 적용 번호와 같을 때만 나아간다(D-STT-13) |

### 1.2 요청과 응답의 공통 기준

- 외부 API는 Gateway가 로그인과 역할을 확인하고 `X-User-ID`, `X-User-Role`, `X-Session-ID`, `X-Request-ID`를 붙여 넘긴다. statistics는 역할이 중앙 MASTER 또는 중앙 GENERAL인지 다시 확인한다(R-STT-01). 중앙 업무라 `X-Tenant-ID`로 대상을 정하지 않고, 지자체를 고를 때는 쿼리 `tenantId`를 쓴다.
- 조회할 때 다른 서비스를 부르지 않는다(0.6). 모든 값은 자기 DB의 사전 집계와 사본에서 구한다. Redis를 쓰지 않는다(부록 B.3).
- 응답에는 지자체별·전국 합계 수치만 담는다. 이용자 번호, 익명 키, 개별 대여·방문 번호는 어떤 응답에도 넣지 않는다(R-STT-02).
- 날짜는 한국 기준 `YYYY-MM-DD`, 시각은 ISO 8601 한국 시간대다. 건수·대수·인원·일수는 JSON 정수, 증감률(%)·기대 건수·FTE는 JSON number, 인건비(원)는 합계라 10진 문자열이다(공통 규격 1장).
- 산출할 수 없는 값은 `0`이 아니라 `null`로 주고, 같은 묶음의 `…UnavailableReason`에 사유 코드를 담는다. 화면은 사유 코드로 `산출 불가(…)` 문구를 고른다.

| 사유 코드 | 기능명세서의 표시 | 쓰는 API |
|---|---|---|
| RETENTION_EXPIRED | 산출 불가(보관 기간 경과) | API-STT-01 |
| NO_PREVIOUS | 산출 불가(직전 실적 없음) | API-STT-01 |
| STANDARD_NOT_REGISTERED | 산출 불가(기준 미등록) | API-STT-02 |
| NO_ACTIVE_DAYS | 선택한 기간에 활성 운영일이 없습니다(산출 불가) | API-STT-02 |
| NO_EXPECTED | 산출 불가(전국 기대 건수 합계 0) | API-STT-02 |

- 지자체 상태 코드는 tenant 원본과 같다. `REGISTERED` 등록 대기, `READY` 준비, `ACTIVE` 활성, `PAUSED` 운영 중지, `ENDED` 운영 종료(ERD 3.1).
- 기간은 프리셋(`period`)과 직접 설정(`startDate`·`endDate`) 중 하나만 받는다. 프리셋의 종료일은 오늘(KST), 시작일은 종료일에서 1·3·6·12개월 전 날짜의 다음 날이다(예: 오늘이 12월 19일이면 `1M`은 11월 20일~12월 19일). 직접 설정의 최대 1년도 같은 계산으로, 시작일이 종료일의 1년 전 날짜의 다음 날보다 이르면 거절한다.

## 2. 외부 API

<a id="api-stt-01" name="api-stt-01"></a>

### 2.1 API-STT-01 전국 · 지자체별 이용 현황 조회

- GET `/central/statistics/usage` · F-STT-01 전국 · 지자체별 이용 현황 조회 · D-STT-01·04·05·06·07·11·15·20
- 중앙 MASTER, 중앙 GENERAL. `tenantId`를 비우면 전국 합계 요약, 전국 추이, 지자체별 목록을 준다. `tenantId`를 주면 그 지자체의 요약과 추이만 주고 `tenants`는 빈 배열이다. 전체 조회의 지자체별 목록은 기간 합계만 담고 지자체별 구간 추이는 주지 않는다. 지자체별 추이는 지자체를 지정해 조회한다(D-STT-20).
- 직전 동기간은 조회 기간과 같은 일수의 바로 앞 기간(`시작일 − 조회 일수 ~ 시작일 − 1일`)이다(R-STT-03).
- 전국 대여 합계는 목록에 없는 지자체의 대여도 포함한다. 전국 실이용자 수는 지자체를 빼고 중복 없이 센다(R-STT-03·05).
- 지자체별 목록은 처음 활성이 된 적 있는 지자체만, 지자체 번호 오름차순으로 한 번에 준다(최대 999개라 나누지 않는다). 운영 중지·종료가 돼도 목록에 남는다(R-STT-05).
- 목록에 없는 지자체(등록 대기·준비만 거침)나 사본이 없는 번호를 지정하면 거절하지 않고 0건으로 답한다(R-STT-05). 사본이 없으면 이름과 상태는 `null`이다.
- 추이의 구간은 조회 기간 안의 날짜만 센다. 주는 월요일~일요일(ISO 주), 첫 구간과 끝 구간은 조회 기간에서 잘린다.

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | Authorization | string | Y | 로그인 토큰 | Gateway가 확인 |
| query | period | string | 조건부 | 기간 프리셋 | `1M`, `3M`, `6M`, `1Y`. `startDate`·`endDate`와 함께 쓰지 않음 |
| query | startDate | string | 조건부 | 조회 시작일(KST) | `YYYY-MM-DD`. `period`가 없으면 `endDate`와 함께 필수 |
| query | endDate | string | 조건부 | 조회 종료일(KST) | `YYYY-MM-DD`. 시작일 이상, 오늘 이하, 시작일부터 최대 1년 |
| query | unit | string | Y | 추이 단위 | `DAY`, `WEEK`, `MONTH` |
| query | tenantId | string | N | 조회 지역 | 숫자 세 자리. 비우면 전체 |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.scope | string | N | `NATIONAL` 전체 조회, `TENANT` 지자체 지정 |
| 200 | data.period.startDate | string | N | 적용한 조회 시작일 |
| 200 | data.period.endDate | string | N | 적용한 조회 종료일 |
| 200 | data.period.days | integer | N | 조회 일수 |
| 200 | data.period.previousStartDate | string | N | 직전 동기간 시작일 |
| 200 | data.period.previousEndDate | string | N | 직전 동기간 종료일 |
| 200 | data.period.unit | string | N | 추이 단위 |
| 200 | data.summary.tenantId | string | Y | 지정한 지자체 번호. 전체 조회면 null |
| 200 | data.summary.tenantName | string | Y | 지자체 이름 사본. 전체 조회이거나 사본이 없으면 null |
| 200 | data.summary.tenantStatus | string | Y | 지자체 현재 상태 사본. 전체 조회이거나 상태를 받기 전이면 null |
| 200 | data.summary.rentalCount | integer | N | 조회 기간 총 대여 건수 |
| 200 | data.summary.uniqueUsers | integer | Y | 기간 전체에서 중복을 뺀 실이용자 수. 조회 기간에 익명 키 보관 기간(2년)이 지난 날짜가 있으면 null |
| 200 | data.summary.uniqueUsersUnavailableReason | string | Y | `RETENTION_EXPIRED` 또는 null |
| 200 | data.summary.previousRentalCount | integer | N | 직전 동기간 대여 건수 |
| 200 | data.summary.rentalCountChange | integer | N | 대여 건수 증감(현재 − 직전). 직전이 0건이어도 그대로 줌 |
| 200 | data.summary.rentalCountChangeRate | number | Y | 대여 건수 증감률(%). 소수 첫째 자리까지. 직전이 0건이면 null |
| 200 | data.summary.rentalCountChangeRateUnavailableReason | string | Y | `NO_PREVIOUS` 또는 null |
| 200 | data.summary.previousUniqueUsers | integer | Y | 직전 동기간 실이용자 수. 직전 동기간에 보관 기간이 지난 날짜가 있으면 null |
| 200 | data.summary.uniqueUsersChange | integer | Y | 실이용자 수 증감. 조회 기간이나 직전 동기간에 보관 기간이 지난 날짜가 있으면 null. 직전이 0명이면 그대로 줌 |
| 200 | data.summary.uniqueUsersChangeRate | number | Y | 실이용자 수 증감률(%). 소수 첫째 자리까지. 직전이 0명이거나 보관 기간이 지났으면 null |
| 200 | data.summary.uniqueUsersChangeUnavailableReason | string | Y | `RETENTION_EXPIRED`(증감과 증감률 모두 null), `NO_PREVIOUS`(증감률만 null) 또는 null |
| 200 | data.summary.reflectedAt | string | Y | 조회 범위의 최종 집계 반영 시각. 집계 행이 없으면 null |
| 200 | data.trend | object[] | N | 조회 범위(전국 또는 지정 지자체)의 구간별 추이. 구간 시작일 오름차순 |
| 200 | data.trend[].bucketStartDate | string | N | 구간에서 조회 기간에 든 첫 날짜 |
| 200 | data.trend[].bucketEndDate | string | N | 구간에서 조회 기간에 든 끝 날짜 |
| 200 | data.trend[].rentalCount | integer | N | 구간 대여 건수 |
| 200 | data.trend[].uniqueUsers | integer | Y | 구간 안에서 중복을 뺀 실이용자 수. 구간에 보관 기간이 지난 날짜가 있으면 null |
| 200 | data.trend[].uniqueUsersUnavailableReason | string | Y | `RETENTION_EXPIRED` 또는 null |
| 200 | data.tenants | object[] | N | 전체 조회의 지자체별 목록. 지자체 지정이면 빈 배열 |
| 200 | data.tenants[].tenantId | string | N | 지자체 번호 |
| 200 | data.tenants[].tenantName | string | Y | 지자체 이름 사본. 이름을 받기 전이면 null |
| 200 | data.tenants[].tenantStatus | string | N | 지자체 현재 상태 사본 |
| 200 | data.tenants[].rentalCount | integer | N | 조회 기간 그 지자체의 대여 건수 |
| 200 | data.tenants[].uniqueUsers | integer | Y | 조회 기간 그 지자체의 실이용자 수. 보관 기간이 지난 날짜가 있으면 null |
| 200 | data.tenants[].uniqueUsersUnavailableReason | string | Y | `RETENTION_EXPIRED` 또는 null |
| 200 | data.tenants[].reflectedAt | string | Y | 그 지자체의 최종 집계 반영 시각. 집계 행이 없으면 null |

`reflectedAt`은 자료 지연을 가늠하는 참고 시각이다. 지연을 추정해 합계에서 빼지 않는다(R-STT-05).

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | STT_INVALID_PERIOD | 시작일이 종료일보다 늦음, 최대 1년 초과, 종료일이 오늘(KST)보다 미래 | F-STT-01 E1 |
| 400 | STT_INVALID_INPUT | 날짜·`unit`·`period`·`tenantId` 형식 오류, `period`와 날짜를 함께 주거나 둘 다 없음 | F-STT-01 입력 · 공통 설계 6.3 |
| 403 | STT_FORBIDDEN | 역할이 중앙 MASTER·중앙 GENERAL이 아님 | R-STT-01 · 공통 설계 6.3 |

2년 보관 기간 경과와 직전 실적 0건은 오류가 아니라 200의 `null`과 사유 코드로 답한다(F-STT-01 기본 흐름 3).

**요청 예시**

```http
GET /central/statistics/usage?period=1M&unit=MONTH HTTP/1.1
Authorization: Bearer <access-token>
```

**응답 예시**

```json
{
  "data": {
    "scope": "NATIONAL",
    "period": {
      "startDate": "2026-11-20",
      "endDate": "2026-12-19",
      "days": 30,
      "previousStartDate": "2026-10-21",
      "previousEndDate": "2026-11-19",
      "unit": "MONTH"
    },
    "summary": {
      "tenantId": null,
      "tenantName": null,
      "tenantStatus": null,
      "rentalCount": 18250,
      "uniqueUsers": 5400,
      "uniqueUsersUnavailableReason": null,
      "previousRentalCount": 17000,
      "rentalCountChange": 1250,
      "rentalCountChangeRate": 7.4,
      "rentalCountChangeRateUnavailableReason": null,
      "previousUniqueUsers": 5200,
      "uniqueUsersChange": 200,
      "uniqueUsersChangeRate": 3.8,
      "uniqueUsersChangeUnavailableReason": null,
      "reflectedAt": "2026-12-19T13:58:41+09:00"
    },
    "trend": [
      {
        "bucketStartDate": "2026-11-20",
        "bucketEndDate": "2026-11-30",
        "rentalCount": 7000,
        "uniqueUsers": 2900,
        "uniqueUsersUnavailableReason": null
      },
      {
        "bucketStartDate": "2026-12-01",
        "bucketEndDate": "2026-12-19",
        "rentalCount": 11250,
        "uniqueUsers": 4100,
        "uniqueUsersUnavailableReason": null
      }
    ],
    "tenants": [
      {
        "tenantId": "001",
        "tenantName": "서울특별시",
        "tenantStatus": "ACTIVE",
        "rentalCount": 12000,
        "uniqueUsers": 4100,
        "uniqueUsersUnavailableReason": null,
        "reflectedAt": "2026-12-19T13:58:41+09:00"
      },
      {
        "tenantId": "002",
        "tenantName": "대전광역시",
        "tenantStatus": "ACTIVE",
        "rentalCount": 6250,
        "uniqueUsers": 1500,
        "uniqueUsersUnavailableReason": null,
        "reflectedAt": "2026-12-19T13:57:02+09:00"
      }
    ]
  }
}
```

<a id="api-stt-02" name="api-stt-02"></a>

### 2.2 API-STT-02 전국 · 지자체별 재배치 절감 효과 조회

- GET `/central/statistics/relocation-impact` · F-STT-02 전국 · 지자체별 재배치 절감 효과 조회 · D-STT-02·03·04·06·12·15·19
- 중앙 MASTER, 중앙 GENERAL. `tenantId`를 비우면 전국 요약(`national`)과 조회 기간에 활성 운영일이 1일 이상인 지자체의 비교 목록을 준다. `tenantId`를 주면 `national`은 null이고 `tenants`에 그 지자체 한 건만 담는다.
- 활성 운영일은 지자체 활성 기간 이력과 조회 기간이 겹치는 날짜를 중복 없이 센 것이고, 실적은 그 날짜의 것만 센다. 기대 건수는 활성 운영일마다 그날 유효한 도입 전 월평균 건수를 30으로 나눠 더한다. 적용 시작일이 오지 않은 기준은 쓰지 않는다(R-STT-04).
- 증감률은 전국과 지자체 모두 `(완료 − 기대) ÷ 기대 × 100`이고 방향을 함께 준다. 반올림은 응답에 담을 때만 하고 계산은 반올림 전 값으로 한다.
- 예외가 아닌 갈래는 200의 값으로 답한다.

| 갈래 | 응답 |
|---|---|
| F-STT-02 A1 재배치 건수 증가 | `changeDirection`이 `INCREASE`, `savableFte`는 0, `savableLaborCost`는 `"0"`. 목록과 전국 건수 합계에 그대로 포함 |
| F-STT-02 A2-1 기준 미등록(활성일 1일 이상) | 목록에 두고 `unavailableReason`이 `STANDARD_NOT_REGISTERED`. 기대 건수·증감률·절감 추정치는 null. 전국 합계의 기대·완료·증감률·실제 이동 대수에서 제외하고 `excludedTenantCount`에 셈(D-STT-19) |
| F-STT-02 A2-2 활성 운영일 0일 | 전체 조회에서는 목록과 전국 합계에서 제외. 지정 조회에서는 `activeDays` 0, `unavailableReason`이 `NO_ACTIVE_DAYS` |

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | Authorization | string | Y | 로그인 토큰 | Gateway가 확인 |
| query | period | string | 조건부 | 기간 프리셋 | `1M`, `3M`, `6M`, `1Y`. `startDate`·`endDate`와 함께 쓰지 않음 |
| query | startDate | string | 조건부 | 조회 시작일(KST) | `YYYY-MM-DD`. `period`가 없으면 `endDate`와 함께 필수 |
| query | endDate | string | 조건부 | 조회 종료일(KST) | `YYYY-MM-DD`. 시작일 이상, 오늘 이하, 시작일부터 최대 1년 |
| query | tenantId | string | N | 조회 지역 | 숫자 세 자리. 비우면 전체 |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.scope | string | N | `NATIONAL` 전체 조회, `TENANT` 지자체 지정 |
| 200 | data.period.startDate | string | N | 적용한 조회 시작일 |
| 200 | data.period.endDate | string | N | 적용한 조회 종료일 |
| 200 | data.period.days | integer | N | 조회 일수 |
| 200 | data.period.includesToday | boolean | N | 조회 기간에 오늘(KST)이 드는지. 참이면 현재 반영 시각까지의 집계를 포함 |
| 200 | data.notices | string[] | N | 화면에 함께 보일 안내 코드. `SIMULATION_DATA`(시뮬레이션 데이터로 계산한 결과)와 `LABOR_COST_ESTIMATE`(재배치 감소 지자체 기준 절감 가능 인력·인건비 추정치)는 항상, `TODAY_IN_PROGRESS`(오늘 진행 중 데이터 포함)는 `includesToday`가 참일 때, `STANDARD_MISSING_EXCLUDED`(기준 미등록 지자체를 전국 합계에서 뺌, 코드 이름은 안)는 전체 조회에서 `excludedTenantCount`가 1 이상일 때 |
| 200 | data.national | object | Y | 전국 요약. 지자체 지정이면 null |
| 200 | data.national.comparedTenantCount | integer | N | 비교 대상 지자체 수(목록 중 기준 미등록 제외) |
| 200 | data.national.excludedTenantCount | integer | N | 기준 미등록이라 전국 합계(기대·완료 건수, 증감률, 실제 이동 대수)에서 뺀 지자체 수. 목록의 지자체 수 − `comparedTenantCount`(D-STT-19) |
| 200 | data.national.expectedCount | number | N | 비교 대상 지자체의 도입 전 기대 건수 합계. 소수 둘째 자리까지 |
| 200 | data.national.completedCount | integer | N | 비교 대상 지자체의 도입 후 완료 재배치 건수 합계(대여소 방문 완료 기준) |
| 200 | data.national.changeRate | number | Y | 전국 합계 기준 증감률(%). 소수 첫째 자리까지. 기대 건수 합계가 0이면 null |
| 200 | data.national.changeDirection | string | Y | `INCREASE` 증가, `DECREASE` 감소, `UNCHANGED` 변동 없음. 증감률이 null이면 null |
| 200 | data.national.unavailableReason | string | Y | `NO_EXPECTED` 또는 null |
| 200 | data.national.movedBikeCount | integer | N | 비교 대상 지자체의 실제 이동 대수 합계(참고치, 대여소 정상 배치 확정 대수 기준). 기대·완료 건수와 같은 범위라 기준 미등록 지자체의 대수는 넣지 않음(D-STT-19) |
| 200 | data.national.savableFte | number | N | 재배치 감소 지자체의 절감 가능 인력(FTE) 합계. 소수 둘째 자리까지 |
| 200 | data.national.savableLaborCost | string | N | 재배치 감소 지자체의 절감 가능 인건비 합계(원, 추정). 원 미만은 버림 |
| 200 | data.national.reflectedAt | string | Y | 전체 최종 집계 반영 시각. 집계 행이 없으면 null |
| 200 | data.tenants | object[] | N | 지자체별 비교 목록. 지자체 번호 오름차순. 지정 조회면 한 건 |
| 200 | data.tenants[].tenantId | string | N | 지자체 번호 |
| 200 | data.tenants[].tenantName | string | Y | 지자체 이름 사본. 받기 전이면 null |
| 200 | data.tenants[].tenantStatus | string | Y | 지자체 현재 상태 사본. 지정한 번호의 사본이 없으면 null |
| 200 | data.tenants[].activeDays | integer | N | 실제 활성 비교 일수 |
| 200 | data.tenants[].expectedCount | number | Y | 도입 전 기대 건수(날짜별 유효 기준의 일할 합산). 소수 둘째 자리까지. 산출 불가면 null |
| 200 | data.tenants[].completedCount | integer | N | 활성 운영일의 도입 후 완료 재배치 건수 |
| 200 | data.tenants[].changeRate | number | Y | 지자체별 증감률(%). 소수 첫째 자리까지. 산출 불가면 null |
| 200 | data.tenants[].changeDirection | string | Y | `INCREASE`, `DECREASE`, `UNCHANGED`. 산출 불가면 null |
| 200 | data.tenants[].unavailableReason | string | Y | `STANDARD_NOT_REGISTERED`, `NO_ACTIVE_DAYS` 또는 null |
| 200 | data.tenants[].movedBikeCount | integer | N | 활성 운영일의 실제 이동 대수(참고치) |
| 200 | data.tenants[].savableFte | number | Y | 절감 가능 인력(FTE). `기간 가중 평균 계약 인력 × 감소율`. 증가·유지면 0, 산출 불가면 null |
| 200 | data.tenants[].savableLaborCost | string | Y | 절감 가능 인건비(원, 추정). `일별 유효 월 인건비 ÷ 30의 합 × 감소율`. 원 미만은 버림. 증가·유지면 `"0"`, 산출 불가면 null |
| 200 | data.tenants[].reflectedAt | string | Y | 그 지자체의 최종 집계 반영 시각. 집계 행이 없으면 null |

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | STT_INVALID_PERIOD | 시작일이 종료일보다 늦음, 최대 1년 초과, 종료일이 오늘(KST)보다 미래 | F-STT-02 E1 |
| 400 | STT_INVALID_INPUT | 날짜·`period`·`tenantId` 형식 오류, `period`와 날짜를 함께 주거나 둘 다 없음 | F-STT-02 입력 · 공통 설계 6.3 |
| 403 | STT_FORBIDDEN | 역할이 중앙 MASTER·중앙 GENERAL이 아님 | R-STT-01 · 공통 설계 6.3 |

**요청 예시**

```http
GET /central/statistics/relocation-impact?period=1M HTTP/1.1
Authorization: Bearer <access-token>
```

**응답 예시**

```json
{
  "data": {
    "scope": "NATIONAL",
    "period": {
      "startDate": "2026-11-20",
      "endDate": "2026-12-19",
      "days": 30,
      "includesToday": true
    },
    "notices": ["SIMULATION_DATA", "LABOR_COST_ESTIMATE", "TODAY_IN_PROGRESS"],
    "national": {
      "comparedTenantCount": 2,
      "excludedTenantCount": 0,
      "expectedCount": 420.0,
      "completedCount": 456,
      "changeRate": 8.6,
      "changeDirection": "INCREASE",
      "unavailableReason": null,
      "movedBikeCount": 1910,
      "savableFte": 0.8,
      "savableLaborCost": "2400000",
      "reflectedAt": "2026-12-19T13:40:12+09:00"
    },
    "tenants": [
      {
        "tenantId": "001",
        "tenantName": "서울특별시",
        "tenantStatus": "ACTIVE",
        "activeDays": 30,
        "expectedCount": 120.0,
        "completedCount": 96,
        "changeRate": -20.0,
        "changeDirection": "DECREASE",
        "unavailableReason": null,
        "movedBikeCount": 410,
        "savableFte": 0.8,
        "savableLaborCost": "2400000",
        "reflectedAt": "2026-12-19T13:40:12+09:00"
      },
      {
        "tenantId": "002",
        "tenantName": "대전광역시",
        "tenantStatus": "ACTIVE",
        "activeDays": 30,
        "expectedCount": 300.0,
        "completedCount": 360,
        "changeRate": 20.0,
        "changeDirection": "INCREASE",
        "unavailableReason": null,
        "movedBikeCount": 1500,
        "savableFte": 0,
        "savableLaborCost": "0",
        "reflectedAt": "2026-12-19T13:31:55+09:00"
      }
    ]
  }
}
```

## 3. 내부 API

<a id="api-stt-03" name="api-stt-03"></a>

### 3.1 API-STT-03 일일 대조의 마감 결과 조회

- GET `/internal/statistics/recon-scopes/{tenantId}` · F-STT-04 일 1회 실제 기록 대조 · 보정(E3) · D-STT-10, D-STT-18, Rent D-RNT-144, FieldOps D-FOP-15
- 부르는 서비스는 tenant다. 철거 전 확인(Tenant F-TNT-12 정리 확인의 마감 대조 증빙)에서 대여 통계와 재배치 실적·운영 기준의 '마감 날짜까지 대조 완료' 기록을 읽는다.
- statistics는 `recon_scope`에 저장한 값만 답한다. 이 요청 안에서 대조를 돌리거나 다른 서비스를 부르지 않는다. 철거 뒤에도 이전 지자체 번호로 답한다(ERD 6장).
- 증빙은 `scopeStatus`가 `COMPLETED`인 원천뿐이다. `ACTIVE`(마감 표시만 받았거나 아직 대조 중)와 `NO_RESPONSE`(무응답 제외)는 완료가 아니다. 원천 둘(`RENTAL`, `FIELD_OPS`)이 모두 `COMPLETED`여야 statistics 쪽 증빙이 갖춰진다.
- 무응답이면 tenant는 완료로 보지 않고 철거를 보류한 채 다음 확인 때 다시 묻는다. 조회라서 그대로 다시 불러도 된다.

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Internal-Service | string | Y | 호출 서비스 | tenant |
| header | X-Internal-Token | string | Y | 내부 인증 | 공통 규격 3장 |
| header | X-Request-ID | string | Y | 추적 번호 | 상위 호출에서 이어받음 |
| path | tenantId | string | Y | 대상 지자체 번호. 철거 뒤에도 이전 번호 그대로 | 숫자 세 자리 |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.tenantId | string | N | 지자체 번호 |
| 200 | data.isAllCompleted | boolean | N | 원천 둘이 모두 `COMPLETED`인지 |
| 200 | data.sources | object[] | N | 원천별 대조 대상 상태. 대조 대상에 든 적 없는 원천은 넣지 않음(0~2건) |
| 200 | data.sources[].sourceService | string | N | `RENTAL` rental(F-RNT-32)의 대여와 두 정정 목록, `FIELD_OPS` field-ops(F-FOP-12)의 재배치와 운영 기준 |
| 200 | data.sources[].scopeStatus | string | N | `ACTIVE` 대조 대상, `COMPLETED` 마감 날짜까지 대조 완료, `NO_RESPONSE` 무응답 제외(마감 날짜 미수신, 완료 증빙 제외) |
| 200 | data.sources[].closingDate | string | Y | 원천이 '대조 마감' 표시와 함께 준 마감 날짜. 받기 전이면 null |
| 200 | data.sources[].lastDoneDate | string | Y | 원천이 응답해 대조를 마친 가장 늦은 대상 일자 |
| 200 | data.sources[].pendingCount | integer | N | 다시 대조해야 할 날짜로 남은 건수. 0이 아니면 완료가 아님 |
| 200 | data.sources[].closedAt | string | Y | 대상에서 뺀 시각. 대조 완료 시각 또는 무응답 제외 시각. `ACTIVE`면 null |

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | STT_INVALID_INPUT | 지자체 번호 형식 오류 | 공통 설계 6.3 |
| 403 | STT_FORBIDDEN | 허용하지 않은 호출 서비스 또는 내부 인증 실패 | 공통 규격 3장 |
| 404 | STT_TENANT_NOT_FOUND | statistics에 그 지자체의 사본이 없음 | 공통 규격 6장(대상 없음) |

F-STT-04 E3의 두 결과(마감 날짜까지 대조 완료, 무응답 제외)는 오류가 아니라 `scopeStatus` 값으로 답한다.

**요청 예시**

```http
GET /internal/statistics/recon-scopes/001 HTTP/1.1
X-Internal-Service: tenant
X-Internal-Token: <internal-token>
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632001
```

**응답 예시**

```json
{
  "data": {
    "tenantId": "001",
    "isAllCompleted": false,
    "sources": [
      {
        "sourceService": "RENTAL",
        "scopeStatus": "COMPLETED",
        "closingDate": "2026-12-10",
        "lastDoneDate": "2026-12-10",
        "pendingCount": 0,
        "closedAt": "2026-12-11T02:07:31+09:00"
      },
      {
        "sourceService": "FIELD_OPS",
        "scopeStatus": "ACTIVE",
        "closingDate": "2026-12-12",
        "lastDoneDate": "2026-12-11",
        "pendingCount": 1,
        "closedAt": null
      }
    ]
  }
}
```

### 3.2 호출하는 상대 API

요청·응답·오류는 제공 서비스의 명세서가 정의한다. 모두 조회이고 F-STT-04 일 1회 실제 기록 대조 · 보정(F-TNT-18만 F-STT-03 통계 사전 집계 반영 3단계에서도)에서 부른다. 중앙 관리자 조회(API-STT-01·02) 중에는 부르지 않는다.

| 제공 서비스 | 기능 번호와 이름 | 상대 API | 쓰는 목적 | 무응답 처리 |
|---|---|---|---|---|
| 지역 rental | F-RNT-32 날짜별 대여 집계 조회(건수 대조) | [API-RNT-40](../rental/Rent_API명세서.md#api-rnt-40) GET `/internal/rental/daily-rentals/counts` | `from`~`to`의 대여 시작일별 `endedCount`를 `usage_daily.rental_count`와 비교(F-STT-04 2단계). 한 번에 최대 31일(안)이라 그보다 긴 범위와 기간 밖 날짜는 나눠 부름 | 그 지자체·일자만 `FAILED`(`NO_RESPONSE`)로 남기고 기존 집계를 유지, 다음 날 같은 대조에서 다시(F-STT-04 E1) |
| 지역 rental | F-RNT-32 날짜별 대여 집계 조회(다시 집계) | [API-RNT-41](../rental/Rent_API명세서.md#api-rnt-41) GET `/internal/rental/daily-rentals` · `usage=RECOUNT` | 차이·정정이 확인된 대여 시작일의 종료 목록을 `page.nextCursor`가 null일 때까지 받아 `isNoCharge`가 참인 건을 빼고 그날의 익명 이용자 집합과 건수를 재구성(F-STT-04 2단계) | 끝까지 받지 못했으면 덮어쓰지 않고 `FAILED`(`PARTIAL_LIST`), 받은 건수가 `totalCount`와 다르면 `FAILED`(`COUNT_MISMATCH`). 보류를 풀고 다음 날 전체를 다시(F-STT-04 E2) |
| 지역 rental | F-RNT-32 날짜별 대여 집계 조회(정정 재전송 대조) | [API-RNT-41](../rental/Rent_API명세서.md#api-rnt-41) GET `/internal/rental/daily-rentals` · `usage=CORRECTED` | 정정 재전송일별 `totalCount`와 목록을 받아 `startedAt`의 한국 날짜(원래 시작일)를 대조 대상에 넣음(F-STT-04 1단계) | 목록이 빠지거나 `totalCount`와 맞지 않으면 그 정정일을 `FAILED`(`PARTIAL_LIST`·`COUNT_MISMATCH`)로 남기고 다시 조회(F-STT-04 E2) |
| 지역 rental | F-RNT-32 날짜별 대여 집계 조회(미이용 정정 대조) | [API-RNT-42](../rental/Rent_API명세서.md#api-rnt-42) GET `/internal/rental/daily-rentals/unused-fixes` | 미이용 정정일별 `totalCount`와 `rentalId`·`originalStartDate` 목록에서 재구성할 날짜를 찾음(F-STT-04 1단계) | 위와 같음(F-STT-04 E2) |
| 지역 field-ops | F-FOP-12 통계 일 1회 실제 재배치 기록 · 운영 기준 이력 대조용 조회(일자별 실적) | [API-FOP-37](../field-ops/FieldOps_API명세서.md#api-fop-37) GET `/internal/field-ops/daily-relocation-summary` | `from`~`to`의 일자별 `relocationCount`·`movedBikeCount`를 `relocation_daily`와 비교(F-STT-04 3단계) | 그 지자체·일자만 `FAILED`(`NO_RESPONSE`)로 남기고 기존 실적 유지, 다음 날 다시(F-STT-04 E1) |
| 지역 field-ops | F-FOP-12 통계 일 1회 실제 재배치 기록 · 운영 기준 이력 대조용 조회(완료 방문 목록) | [API-FOP-38](../field-ops/FieldOps_API명세서.md#api-fop-38) GET `/internal/field-ops/completed-visits` | 실적이 다른 날짜의 `visitId`·`completedAt`·`deployedQty`를 끝까지 받아 그날 실적을 재구성(F-STT-04 3단계). 전체 건수 필드가 없어 받은 건수와 `deployedQty` 합을 API-FOP-37의 그날 값과 맞춰 봄 | 끝까지 받지 못했으면 덮어쓰지 않고 `FAILED`(`PARTIAL_LIST`), API-FOP-37의 값과 다르면 `FAILED`(`COUNT_MISMATCH`). 다음 날 처음부터 다시(F-STT-04 E2) |
| 지역 field-ops | F-FOP-12 통계 일 1회 실제 재배치 기록 · 운영 기준 이력 대조용 조회(운영 기준 이력) | [API-FOP-39](../field-ops/FieldOps_API명세서.md#api-fop-39) GET `/internal/field-ops/relocation-baselines` | 모든 기준 버전을 받아 빠진 `baselineVersion`을 운영 기준 이력 사본에 넣음(F-STT-04 3단계) | 기존 기준 이력 유지, 다음 날 다시(F-STT-04 E1) |
| tenant | F-TNT-15 지자체 기본 정보 목록 조회 | [API-TNT-30](../tenant/Tenant_API명세서.md#api-tnt-30) GET `/internal/tenant/tenants` | 쿼리 없이 전체를 받아 `tenants[].tenantId`로 대조할 지자체를 찾고 `tenantName`·`infoChangeNo`를 사본과 대조. 더 큰 `infoChangeNo`만 반영. `totalCount`가 받은 건수와 다르면 전체로 보지 않고 이번 대조에 쓰지 않음 | 무응답과 503 `TNT_SOURCE_UNAVAILABLE`은 기존 이름과 대상을 유지, 다음 날 다시 |
| tenant | F-TNT-14 지자체 최신 상태 확인 | [API-TNT-29](../tenant/Tenant_API명세서.md#api-tnt-29) GET `/internal/tenant/tenants/{tenantId}/status` | `appliedNo`와 `latestChangeNo`를 사본과 각각 비교해 더 클 때만 `operationStatus`·`appliedAt`과 유효 예정 한 건(`reservation.reservationNo`·`targetStatus`·`effectiveAt`, null이면 지움)을 복원. `flags`와 `reservationNo` 쿼리는 쓰지 않음. 철거 뒤에도 이전 번호로 대조 | 무응답과 503은 기존 상태 사본 유지, 다음 날 다시. 404 `TNT_TENANT_NOT_FOUND`는 사본을 바꾸지 않음 |
| tenant | F-TNT-18 실제 상태 변경 이력 제공 | [API-TNT-31](../tenant/Tenant_API명세서.md#api-tnt-31) GET `/internal/tenant/tenants/{tenantId}/status-histories` | `afterAppliedNo`에 연속 이력 확인 번호(`history_confirmed_no`, 처음이면 0)를 넣어 그 뒤의 실제 전이 `histories[]`(`previousAppliedNo`·`appliedNo`·`operationStatus`·`appliedAt`)를 받아 활성 기간 이력을 채움(F-STT-03 3단계, F-STT-04). 기간(`from`·`to`)은 쓰지 않음 | 무응답, 503, 200의 `isComplete = false`면 `previousAppliedNo`가 이어지는 지점까지만 반영하고 확인 번호를 유지, 다음 대조에서 이어감 |

- rental과 field-ops는 지역 서비스라 지자체마다 `http://rental.region-{지자체 번호}`, `http://field-ops.region-{지자체 번호}`로 부르고 `X-Internal-Service: statistics`, `X-Internal-Token`, `X-Tenant-ID`, `X-Request-ID`를 넣는다. 응답하지 않는 지자체가 있어도 다른 지자체의 대조는 계속한다(F-STT-04 E1).
- 무응답으로 보는 것은 제한 시간 초과와 503 `RNT_TEMPORARILY_UNAVAILABLE`(Rent F-RNT-32 E1)이다. 400(`RNT_INVALID_REQUEST`, `FOP_PERIOD_INVALID`)과 403(`FOP_TENANT_MISMATCH`)도 그 지자체·일자를 `FAILED`(`NO_RESPONSE`)로 남기고 다음 날 다시 한다. 조회만 하므로 멱등 키는 없다.
- 목록은 rental이 한 번에 1,000건(안), field-ops가 500건(안)씩 준다. 받는 동안 DB 잠금을 잡지 않는다(ERD 3.10).

**대조 마감 표시**

| 원천(`recon_scope.source_service`) | 표시와 마감 날짜 | 담기는 응답 |
|---|---|---|
| `RENTAL` | `data.isReconClosed`, `data.reconClosedDate` | API-RNT-40·41·42 모두 |
| `FIELD_OPS` | `data.isReconcileClosed`, `data.reconcileClosedOn` | API-FOP-37만 |

표시가 참이면 마감 날짜를 `recon_scope.closing_date`에 저장하고 그 날짜까지 대조를 마친 뒤 표시를 준 쪽의 대상에서 뺀다. 운영 종료가 적용 확정된 지자체가 표시 없이 7일(안) 연속 응답하지 않으면 `NO_RESPONSE`로 뺀다(F-STT-04 E3, D-STT-10).

**받은 값과 저장하는 컬럼**

| 상대 필드 | statistics 컬럼 | 바꾸는 방법 |
|---|---|---|
| `rentalId` | `reflected_rental.rental_id` | 그대로 |
| `userId` | `daily_user.anon_key` | 받자마자 익명 키로 바꾸고 버림(R-STT-02) |
| `startedAt` | `reflected_rental.start_date`, `usage_daily.use_date` | 한국 날짜 |
| `isNoCharge` | `reflected_rental.is_counted` | 참이면 거짓으로 저장 |
| `originalStartDate` | `recon_pending.target_date` | 그대로 |
| `visitId` | `reflected_visit.visit_id` | 그대로 |
| `completedAt` | `reflected_visit.work_date`, `relocation_daily.work_date` | 한국 날짜 |
| `deployedQty` | `reflected_visit.moved_bike_count` | 그대로 |
| `relocationCount` | `recon_run.source_count`(재배치) | 그대로 |
| `baselineVersion` | `relocation_standard.standard_version` | 그대로 |
| `effectiveDate` | `relocation_standard.apply_start_date` | 그대로 |
| `monthlyAvgCount` | `relocation_standard.monthly_avg_visits` | 소수 둘째 자리까지 그대로 저장(`numeric(9,2)`) |
| `contractFte` | `relocation_standard.contract_fte` | 그대로(`numeric(7,2)`) |
| `monthlyLaborCost` | `relocation_standard.monthly_labor_cost` | 10진 문자열을 `bigint`로 |
| `tenantName`, `infoChangeNo` | `tenant_snapshot.tenant_name`, `info_change_no` | 그대로. API-TNT-30, EV-TNT-01·03 |
| `operationStatus` | `tenant_snapshot.current_status`, `tenant_status_history`의 상태 | 같은 코드(1.2). API-TNT-29·31, EV-TNT-01·02 |
| `appliedNo`, `appliedAt` | `tenant_snapshot.applied_no`, `applied_at` | 그대로 |
| `latestChangeNo`(EV-TNT-02는 `changeNo`) | `tenant_snapshot.latest_change_no` | 그대로 |
| `reservation.reservationNo`, `reservation.targetStatus`, `reservation.effectiveAt` | `tenant_snapshot.reservation_no`, `scheduled_status`, `scheduled_at` | 이름을 옮겨 저장. `reservation`이 null이면 셋 다 비움 |
| `previousAppliedNo` | `tenant_status_history`의 직전 적용 번호, `tenant_snapshot.history_confirmed_no`와 비교 | 그대로 |

## 4. 보내는 이벤트

없음. statistics는 이벤트를 보내지 않는다(0.6, ERD 5장). 운영 종료 지자체의 무응답 제외에 대한 운영 경보도 같은 조건에서 mileage가 요청한다(D-STT-10, Mileage D-MIL-34).

## 5. 받는 이벤트

컨슈머 그룹은 `statistics-central`이다. EV-RNT-03과 EV-FOP-01·04는 지역 서비스의 토픽이라 모든 지자체의 토픽을 구독한다. payload는 보내는 서비스의 명세서가 정의한다. tenant의 토픽과 필드 이름은 [Tenant API 명세서](../tenant/Tenant_API명세서.md) 4장의 것이다. `processed_event`를 쓰지 않고 업무 번호와 번호 비교로 중복과 순서를 가린다(ERD 5장).

| 이벤트·원본 링크 | 발행 서비스 | 사용하는 필드 | 중복·순서 판정 | 처리 기능·누락 복구 |
|---|---|---|---|---|
| [EV-RNT-03 대여 종료](../rental/Rent_API명세서.md#ev-rnt-03) · 토픽 `{tenantId}.rental.ride-ended` | 지역 rental | 봉투의 `tenantId`, `rentalId`, `userId`(받자마자 익명 키로 바꾸고 버림), `startedAt`, `isNoCharge`, `isCorrection`. `bikeNo`, `rentStationId`, `dueAt`, `endedAt`, `returnStationId`, `endReason`, `isLateReturn`은 읽지 않음 | `rentalId` 유일 제약(`pk_reflected_rental`). 일일 대조가 먼저 넣은 번호도 같은 제약에 걸림. `isCorrection`이 참인 것은 버림. 순서와 무관 | F-STT-03 통계 사전 집계 반영 1단계. 누락과 사후 미이용 정정은 F-STT-04 일 1회 실제 기록 대조 · 보정이 API-RNT-40·41·42로 맞춤 |
| [EV-FOP-01 재배치 작업 완료](../field-ops/FieldOps_API명세서.md#ev-fop-01) · 토픽 `{tenantId}.field-ops.relocation-completed` | 지역 field-ops | `tenantId`, `visitId`, `completedAt`, `deployedQty`. 12/19에 더해진 `stationId`·`collectedQty`는 prediction용이라 읽지 않음 | `(tenantId, visitId)` 유일 제약(`pk_reflected_visit`). 순서와 무관 | F-STT-03 통계 사전 집계 반영 5단계. 누락은 F-STT-04가 API-FOP-37·38로 맞춤 |
| [EV-FOP-04 재배치 운영 기준 변경](../field-ops/FieldOps_API명세서.md#ev-fop-04) · 토픽 `{tenantId}.field-ops.relocation-baseline-changed` | 지역 field-ops | `tenantId`, `baselineVersion`, `effectiveDate`, `monthlyAvgCount`, `contractFte`, `monthlyLaborCost` | `(tenantId, baselineVersion)` 유일 제약(`pk_relocation_standard`). 이력으로 쌓아 순서 역전이 없음. 없는 버전만 넣음 | F-STT-03 통계 사전 집계 반영 6단계. 빠진 버전은 F-STT-04가 API-FOP-39로 채움 |
| [EV-TNT-01 지자체 생성](../tenant/Tenant_API명세서.md#ev-tnt-01) · 토픽 `central.tenant.created` | tenant | `tenantId`, `tenantName`, `infoChangeNo`, `operationStatus`(`REGISTERED`), `appliedNo`(1), `latestChangeNo`, `appliedAt`. `flags`는 읽지 않음 | `tenantId`(`pk_tenant_snapshot`). 먼저 온 상태·이름을 덮지 않음. 이름은 `infoChangeNo`, 상태는 `appliedNo`·`latestChangeNo`가 사본보다 클 때만 채움 | F-STT-03 통계 사전 집계 반영 2단계. 등록의 첫 적용 이력(`appliedNo`, `appliedAt`)을 이 이벤트로 만듦. 누락은 F-STT-04가 Tenant F-TNT-15(API-TNT-30) 목록으로 찾고 첫 이력은 API-TNT-31로 채움 |
| [EV-TNT-02 지자체 상태 변경](../tenant/Tenant_API명세서.md#ev-tnt-02) · 토픽 `central.tenant.status-changed` | tenant | `tenantId`, `changeType`(`SCHEDULE`·`REPLACE`·`CANCEL`·`APPLY`), `changeNo`, `appliedNo`, `previousAppliedNo`, `operationStatus`, `appliedAt`, `reservation.reservationNo`·`targetStatus`·`effectiveAt`, `closedReservationNo`. `flags`, `reservation.flags`, `terminationType`, `endedAt`은 읽지 않음 | 예정 한 건은 `changeNo`가 사본의 `latest_change_no`보다 클 때만 `reservation`으로 통째로 바꿈(null이면 지움). 현재 상태는 `APPLY`이고 `appliedNo`가 사본의 `applied_no`보다 클 때만 따로 바꿈. 활성 기간은 `APPLY`일 때만 바꾸고, 활성 기간은 `previousAppliedNo`가 연속 이력 확인 번호와 같을 때만 나아감(D-STT-13) | F-STT-03 통계 사전 집계 반영 3단계. `previousAppliedNo`가 이어지지 않으면 바로 Tenant F-TNT-18(API-TNT-31), 하루 대조는 F-STT-04가 Tenant F-TNT-14·15(API-TNT-29·30)로 |
| [EV-TNT-03 지자체 이름 등 기본 정보 변경](../tenant/Tenant_API명세서.md#ev-tnt-03) · 토픽 `central.tenant.info-changed` | tenant | `tenantId`, `tenantName`, `infoChangeNo`. `changedFields`, `isCorrection`은 읽지 않음 | `infoChangeNo`가 더 클 때만 반영. `changeNo`와 따로 비교 | F-STT-03 통계 사전 집계 반영 4단계. 누락은 F-STT-04가 Tenant F-TNT-15(API-TNT-30)로 대조 |

- 받은 필드를 저장하는 컬럼은 3.2의 '받은 값과 저장하는 컬럼' 표와 같다(API-RNT-41, API-FOP-38·39의 항목이 이벤트와 같은 이름이다).
- 일일 대조가 재구성 중인 지자체·날짜의 EV-RNT-03과 EV-FOP-01은 반영하지 않고 실패로 돌려 공통 재시도(공통 규격 4.3의 6번)로 다시 받는다. 따로 저장하지 않는다. 재구성 중 표시는 10분(안) 뒤 만료되고, 만료된 표시는 다음 이벤트가 풀고 그 날짜를 다음 일일 대조 대상으로 남긴다(F-STT-03 E3, D-STT-16).
- 반영 완료 업무 번호 보관 기간 90일(안)보다 오래된 날짜의 EV-RNT-03·EV-FOP-01은 더하지 않고 그 날짜를 다음 일일 대조 대상으로 남긴다(D-STT-17).
- EV-TNT-02·03이 EV-TNT-01보다 먼저 오면 이벤트의 지자체 번호로 사본을 만들고 각 번호 기준으로 반영한다(F-STT-03 E2).
- 이관 대여 저장(EV-RNT-12)은 받지 않는다(공통 설계 10.2).

## 6. 오류 코드 전체

| 코드 | HTTP | 시민·호출자 안내 | API·예외 | 재시도 |
|---|---|---|---|---|
| STT_INVALID_PERIOD | 400 | 조회 기간은 최대 1년, 오늘까지 입력할 수 있습니다. | API-STT-01 F-STT-01 E1, API-STT-02 F-STT-02 E1 | 기간을 고쳐 다시 |
| STT_INVALID_INPUT | 400 | 입력 형식이 올바르지 않습니다. | API-STT-01·02·03 공통 설계 6.3 | 입력을 고쳐 다시 |
| STT_FORBIDDEN | 403 | 조회 권한이 없습니다. | API-STT-01·02 R-STT-01, API-STT-03 공통 규격 3장 | 하지 않음 |
| STT_TENANT_NOT_FOUND | 404 | 지자체를 찾을 수 없습니다. | API-STT-03 | 번호 확인 |

로그인 실패(401), 경로 권한(403), 요청 한도(429)는 Gateway가 답하고 코드의 원본은 Gateway가 관리한다.

### 오류 응답을 만들지 않는 예외와 갈래

| 기능·예외 | 응답과 처리 |
|---|---|
| F-STT-01 기본 흐름 3의 직전 실적 0건, 2년 보관 경과 | API-STT-01의 200. 값은 null, 사유는 `NO_PREVIOUS`·`RETENTION_EXPIRED` |
| F-STT-02 A1 | API-STT-02의 200. `changeDirection`이 `INCREASE`, 절감 추정치 0 |
| F-STT-02 A2 | API-STT-02의 200. `unavailableReason`이 `STANDARD_NOT_REGISTERED` 또는 `NO_ACTIVE_DAYS`. 전체 조회에서 활성 운영일 0일 지자체는 목록에서 빠짐 |
| F-STT-03 E1 | 이벤트 처리. 유일 제약에 걸린 중복은 변경 없이 수신 완료 |
| F-STT-03 E2 | 이벤트 처리. 생성보다 먼저 온 상태·정보 변경으로 사본을 만들고 뒤에 온 생성은 덮지 않음 |
| F-STT-03 E3 | 이벤트 처리. 재구성 중이면 공통 재시도로 다시 받고, 이미 대조에 든 번호는 무시, 확인할 수 없는 날짜는 다음 일일 대조 대상으로 남김 |
| F-STT-04 E1 | 스케줄. 그 지자체·일자를 `FAILED`(`NO_RESPONSE`)로 남기고 다음 날 다시 |
| F-STT-04 E2 | 스케줄. `FAILED`(`PARTIAL_LIST`·`COUNT_MISMATCH`)로 남기고 기존 집계와 익명 이용자 집합을 유지 |
| F-STT-04 E3 | 스케줄. 결과는 API-STT-03의 `scopeStatus`(`COMPLETED`·`NO_RESPONSE`)로 읽음 |

## 7. 미정

| 질문 | 영향받는 API·이벤트 | 협의 대상 | 확정 시점 |
|---|---|---|---|
| 지역 토픽(`{tenantId}.rental.ride-ended`, `{tenantId}.field-ops.relocation-completed`, `{tenantId}.field-ops.relocation-baseline-changed`)을 중앙 statistics가 구독하는 방법. 지자체를 추가할 때 구독 대상을 늘리는 절차(패턴 구독 또는 배포 설정) | EV-RNT-03, EV-FOP-01·04 | 인프라팀, 규성 | 구현 전 |
| 증감률 소수 첫째 자리, 기대 건수·FTE 소수 둘째 자리, 인건비 원 미만 버림, 안내·사유 코드 이름, 프리셋 기간의 시작일 계산 | API-STT-01·02 | 프론트 | 화면 설계 때 |
