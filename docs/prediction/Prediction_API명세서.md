# 예측(prediction) 서비스 API 명세서

> [공통 규격](../공통_API·DB규격.md) 1~6장과 8장을 적용합니다. 외부 API 6개 · 내부 API 1개 · 보내는 이벤트 4개 · 받는 이벤트 6개

- 담당 · 최규성 · 작성일 2026-12-19 · 초안
- 기준 · [예측 기능명세서](./Prediction_기능명세서.md) 0.6·부록 B.4 / 커밋 `e24e18a` / [예측 ERD](./Prediction_ERD.md) · [SQL](./Prediction_ERD.sql) · F-PRD-01~08, D-PRD-01~31. 12/19 AI팀 답변(입력 시점, 빈 값, 현황 없는 센터, 내보내기 파일)을 반영했습니다
- 경로 · 외부 `/prediction/...`, `/admin/prediction/...`, `/central/prediction/...`, `/ops/prediction/...`, 내부 `/internal/prediction/...`. Gateway가 `/api`를 뗀 뒤의 경로입니다. 지역 서비스라 모든 요청은 대상 지자체 번호(`X-Tenant-ID`)로 그 지역의 prediction에 옵니다
- 이 문서에서 정한 구현 기준 · 경로와 필드 이름, 시민 지도 조회를 조회 전용 POST로 받는 것과 대여소 200곳(안) 상한, 관리자 조회의 커서 페이지와 크기, 포화도 단계·예측 불가 사유·계획 상태의 영문 코드, 조회 기간의 형식(시작 포함·끝 제외), 토픽 이름, 운영 경보의 종류 코드와 발송 유효 시각 24시간(안), EV-PRD-01에서 정책 순번을 회차 단위 한 값으로 담는 것, AI팀에 내보내는 두 파일의 이름 규칙과 값 표기(3.4). "(안)"은 기능명세서와 같은 뜻입니다

[API 목록](#1-api-목록) · [외부 API](#2-외부-api) · [내부 API](#3-내부-api) · [보내는 이벤트](#4-보내는-이벤트) · [받는 이벤트](#5-받는-이벤트) · [오류 코드 전체](#6-오류-코드-전체) · [미정](#7-미정)

## 1. API 목록

기능명세서 부록 B.4와 0.6을 대조했습니다. 값을 바꾸는 API가 없어 멱등 키를 쓰는 API가 없습니다(ERD 5장).

| 번호 | 메서드 | 경로 | 호출자 | 기능 | 멱등 키 |
|---|---|---|---|---|---|
| [API-PRD-01](#api-prd-01) | POST | `/prediction/saturation-queries` | 시민·비로그인 | F-PRD-01 예측 현황 조회<br>지도용 포화도 조회 | 없음 · 조회 전용 |
| [API-PRD-02](#api-prd-02) | GET | `/admin/prediction/stations` | 지자체 MASTER·GENERAL | F-PRD-01 예측 현황 조회<br>관리자 재고·예측 현황(소속 지자체) | 없음 |
| [API-PRD-03](#api-prd-03) | GET | `/central/prediction/stations` | 중앙 MASTER·GENERAL | F-PRD-01 예측 현황 조회<br>관리자 재고·예측 현황(고른 지자체) | 없음 |
| [API-PRD-04](#api-prd-04) | GET | `/ops/prediction/stations` | ROOT | F-PRD-01 예측 현황 조회<br>관리자 재고·예측 현황(고른 지자체) | 없음 |
| [API-PRD-05](#api-prd-05) | GET | `/ops/prediction/refresh-runs` | ROOT | F-PRD-02 갱신 기록·예측 오차 조회<br>갱신 기록 목록 | 없음 |
| [API-PRD-06](#api-prd-06) | GET | `/ops/prediction/forecast-errors` | ROOT | F-PRD-02 갱신 기록·예측 오차 조회<br>예측 오차 집계 | 없음 |
| [API-PRD-07](#api-prd-07) | GET | `/internal/prediction/centers/{centerId}/plan-state` | field-ops | F-PRD-06 계획 최신 상태 제공 | 없음 |

### 1.1 HTTP 요청이 없는 기능

| 기능 | 시작 계기·주기 | 복수 pod에서 한 번만 되게 하는 방법 |
|---|---|---|
| F-PRD-03 재고·이용 기록 남기기 | EV-RNT-05·01·03, EV-FOP-01 수신 | 유일 제약으로 한 번만 저장합니다. 재고는 `(station_id, stock_seq)`, 이용 기록은 `(rental_id, usage_type)`, 재배치 완료 기록은 `(visit_id)`. 최신 재고는 차수가 더 클 때만 바꿉니다(5장) |
| F-PRD-04 예측 대상 사본 반영 | EV-STN-01(보통·대량 토픽), EV-TNT-02 수신 | 대여소 버전, 현재 적용 번호, 최신 변경 번호를 조건으로 건 갱신. 같거나 작은 값은 바뀐 행이 0입니다(5장) |
| F-PRD-05 예측 갱신 | 스케줄. 10분(안) 경계마다, 경계 시각에 시작(D-PRD-19) | `refresh_run`에 예측 기준 시각을 먼저 넣은 pod만 field-ops와 예측 API를 부릅니다. 결과 저장과 이벤트 기록은 '진행 중'인 줄을 성공으로 바꾼 쪽만 같은 트랜잭션에서 합니다. 스케줄은 ShedLock으로 한 pod만 실행하고, 이 규칙은 잠금이 풀린 뒤 다시 돌 때를 위해 둡니다(D-PRD-18). 7단계의 예측 오차는 `forecast_error`의 PK로 한 번만 남습니다 |
| F-PRD-07 대여소 사본 대조 | 스케줄. 하루 1회 02:00(안)부터 지자체별로 시각을 나눔. station 무응답이면 1시간(안) 뒤 다시. 보존 기간이 지난 행 지우기를 같은 때에 얹음(ERD 6장) | `copy_sync_run`에 `(sync_date, attempt_no)`를 먼저 넣은 pod만 station·tenant를 부릅니다. 반영은 버전 조건을 건 갱신이라 두 번 돌아도 결과가 같습니다 |
| F-PRD-08 AI팀 자료 내보내기 | 스케줄. 하루 1회 03:00(안). 실패한 날짜는 다음 실행 때 최근 7일(안) 안의 것을 함께 다시 만듦 | `export_run`에 `(export_type, target_date)`를 먼저 넣은 pod만 그 자료·날짜를 만듭니다. 파일 이름이 지자체 번호와 날짜로 정해지고 덮어쓰므로 두 번 만들어도 같은 파일입니다(3.4, D-PRD-23) |

### 1.2 요청과 응답의 공통 기준

- 시민 지도 조회(API-PRD-01)는 로그인 없이 씁니다. 나머지 외부 API는 Bearer 토큰과 대상 지자체 번호를 보내고, [Gateway](../gateway/Gateway_기능명세서.md)가 세션과 역할을 확인한 뒤 `X-Tenant-ID`, `X-User-ID`, `X-User-Role`, `X-User-Tenant-ID`, `X-Session-ID`, `X-Request-ID`를 붙여 그 지역의 prediction에 전달합니다(공통 규격 2.2). 아래 요청 표에는 prediction이 검사하는 헤더만 적었습니다
- prediction은 `X-Tenant-ID`가 자기 배포의 지자체 번호인지, 지자체 관리자는 `X-User-Tenant-ID`가 `X-Tenant-ID`와 같은지 다시 확인합니다(R-PRD-04, 공통 설계 6.2)
- 대여소 번호는 station이 발급한 `{지자체 번호}-{UUIDv7}` 40자, 센터 번호는 bike가 발급한 정비센터 번호(UUIDv7 36자), 요청 번호는 prediction이 발급한 UUIDv7입니다. 계획 번호, 정책 번호, 모델 버전은 AI가 주는 값이고 형식이 정해지지 않아 40자 이하 문자열로 다룹니다(ERD 7장)
- 시각은 ISO 8601 한국 시간대 표기, 정책 순번은 JSON 정수, 재고·수량·금액(P)은 JSON 정수입니다. 예측값과 예측 오차는 소수점이 있는 JSON 숫자이고 받은 대로 소수 넷째 자리까지 돌려줍니다. 구간은 모두 시작 포함·끝 제외입니다
- 응답 표의 NULL Y는 값이 `null`로 올 수 있다는 뜻입니다. 목록의 커서는 서버가 준 문자열을 그대로 다시 보내고, 조건이나 크기를 바꾸면 첫 페이지부터 봅니다
- 모든 조회는 저장한 값만 읽고 AI팀 예측 API를 부르지 않습니다(NF-PRD-02·03). 예측 API가 멈춰도 응답합니다
- 6장의 공통 오류(`PRD_INVALID_INPUT`, `PRD_SERVICE_UNAVAILABLE`)는 API별 오류 표에 더해 적용합니다

## 2. 외부 API

<a id="api-prd-01" name="api-prd-01"></a>

### 2.1 API-PRD-01 지도용 포화도 조회

- POST `/prediction/saturation-queries` · F-PRD-01 예측 현황 조회 · D-PRD-03, D-PRD-08
- 로그인 없이 씁니다. 앱이 station 지도 조회가 돌려준 대여소 번호를 보내고, 대여소별 포화도 단계와 예측 기준 시각만 받습니다(R-PRD-02·03). 번호가 길어 조회 전용 POST로 받고 한 번에 200곳(안)까지입니다. 값을 바꾸지 않으므로 멱등 키가 없습니다. 공개 조회의 IP 한도는 WAF가 맡습니다(Gateway D-GWY-13)
- 지자체 예측 상태, 재고 기준, 트럭 작업안, 마일리지 정책은 주지 않습니다(D-PRD-08). 지연·중단이어도 마지막으로 성공한 기준 시각을 그대로 줍니다

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Tenant-ID | string | Y | 대상 지자체 번호 | 3자리, 이 prediction의 지자체 |
| body | stationIds | string[] | Y | 포화도 단계를 볼 대여소 번호 | 1~200개(안), 각 40자 이하. 중복은 하나로 봄 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.baseAt | string | Y | 예측 기준 시각(마지막으로 성공한 갱신의 10분 경계). 한 번도 성공하지 않았으면 null |
| 200 | data.stations | object[] | N | 요청한 대여소마다 한 건. 요청 순서 |
| 200 | data.stations[].stationId | string | N | 대여소 번호 |
| 200 | data.stations[].saturationLevel | string | Y | SATURATED 포화, NORMAL 정상, SHORTAGE 부족, UNAVAILABLE 예측 불가. 예측 대상 대여소가 아니면(사본에 없음, 운영 아님, 지자체 상태가 대상 아님) null. 저장하지 않고 조회할 때 계산 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 403 | PRD_TENANT_MISMATCH | `X-Tenant-ID`가 이 prediction의 지자체가 아님 | F-PRD-01 E1 |
| 400 | PRD_INVALID_INPUT | 대여소 번호가 없거나 200개(안) 초과, 형식 오류 | F-PRD-01 입력 · 공통 설계 6.3 |

예측 불가와 예측 대상 아님은 오류가 아니라 정상 응답의 `saturationLevel` 값으로 답합니다(R-PRD-03, F-PRD-01 3단계).

```http
POST /prediction/saturation-queries HTTP/1.1
X-Tenant-ID: 001
Content-Type: application/json

{"stationIds":["001-0193d4e7-1da0-7fa4-a501-f4c7b1632001","001-0193d4e7-1da0-7fa4-a501-f4c7b1632002","001-0193d4e7-1da0-7fa4-a501-f4c7b1632003"]}
```

```json
{
  "data": {
    "baseAt": "2026-12-19T08:10:00+09:00",
    "stations": [
      {"stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001", "saturationLevel": "SHORTAGE"},
      {"stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632002", "saturationLevel": "UNAVAILABLE"},
      {"stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632003", "saturationLevel": null}
    ]
  }
}
```

<a id="api-prd-02" name="api-prd-02"></a>

### 2.2 API-PRD-02 관리자 재고·예측 현황 조회(지자체 관리자)

- GET `/admin/prediction/stations` · F-PRD-01 예측 현황 조회 · D-PRD-03, D-PRD-16
- 지자체 MASTER·GENERAL이 소속 지자체만 봅니다. 대여소 번호를 비우면 예측 대상 대여소(R-PRD-01) 전부를 대여소 번호순으로 나눠 줍니다. 대여소 번호를 주면 그 대여소만 주고, 예측 대상이 아닌 대여소는 `isTarget=false`와 빈 값으로 줍니다
- 실제 배정된 작업은 field-ops, 실제 적립 대상은 mileage 조회로 화면이 따로 받습니다. 이 API는 두 서비스를 부르지 않습니다

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Tenant-ID | string | Y | 대상 지자체 번호 | 이 prediction의 지자체 |
| header | X-User-Role | string | Y | 역할 | 지자체 MASTER·GENERAL |
| header | X-User-Tenant-ID | string | Y | 소속 지자체 번호 | `X-Tenant-ID`와 같음 |
| query | stationIds | string | N | 대여소 번호. 쉼표로 구분 | 50개(안) 이하. 주면 cursor를 쓰지 않음 |
| query | cursor | string | N | 다음 위치 | 직전 `page.nextCursor` 그대로 |
| query | size | integer | N | 페이지 크기 | 1~500(안), 기본 100(안) |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.refreshStatus | string | Y | 지자체 예측 상태. FRESH 최신, DELAYED 지연, STOPPED 중단. 첫 성공 전이면 null |
| 200 | data.baseAt | string | Y | 예측 기준 시각(마지막으로 성공한 갱신) |
| 200 | data.statusChangedAt | string | Y | 지자체 예측 상태가 마지막으로 바뀐 시각 |
| 200 | data.aiScope | string | Y | AI 적용 범위. 예측 API를 불러 성공한 가장 최근 회차의 값. FORECAST_POLICY 예측과 정책, FORECAST_ONLY 예측만, UNSUPPORTED 미지원(R-PRD-06) |
| 200 | data.stations | object[] | N | 대여소 목록. 대여소 번호 오름차순 |
| 200 | data.stations[].stationId | string | N | 대여소 번호 |
| 200 | data.stations[].isTarget | boolean | N | 예측 대상 대여소인지. false면 아래 값이 모두 null |
| 200 | data.stations[].saturationLevel | string | Y | SATURATED, NORMAL, SHORTAGE, UNAVAILABLE(API-PRD-01과 같음) |
| 200 | data.stations[].unavailableReason | string | Y | 예측 불가 사유. NO_VALID_STANDARD 지금 유효한 재고 기준이 없음(2시간 경계 회차가 끝나기 전에는 직전 재고 기준을 써서 이 사유가 나오지 않음, D-PRD-26), NOT_IN_STANDARD 유효한 재고 기준에 이 대여소가 없음(미지원 대여소 포함), NO_STOCK 재고 기록이 없음. 위에서부터 처음 맞는 것(R-PRD-03) |
| 200 | data.stations[].stockCount | integer | Y | 최신 재고(대여 가능 자전거 수) |
| 200 | data.stations[].stockChangedAt | string | Y | 최신 재고가 바뀐 시각 |
| 200 | data.stations[].centerId | string | Y | 담당 센터 번호. 계획을 받은 적이 없으면 null |
| 200 | data.stations[].planId | string | Y | 지금 유효한 계획 번호 |
| 200 | data.stations[].applyType | string | Y | 대여소의 AI 적용 구분. FORECAST_POLICY, FORECAST_ONLY, UNSUPPORTED |
| 200 | data.stations[].minStock | integer | Y | 최소 재고 |
| 200 | data.stations[].optimalStock | integer | Y | 적정 재고 |
| 200 | data.stations[].maxStock | integer | Y | 최대 재고 |
| 200 | data.stations[].standardValidFrom | string | Y | 재고 기준 적용 구간의 시작 |
| 200 | data.stations[].standardValidUntil | string | Y | 재고 기준 적용 구간의 끝 |
| 200 | data.stations[].direction | string | Y | 계획 최신 상태의 방향. DEPLOY 배치, COLLECT 수거, NONE 없음. 정책 미적용이거나 목표 누락이면 null |
| 200 | data.stations[].truckTargetStock | integer | Y | 트럭 목표 재고. 방향이 NONE이면 null |
| 200 | data.stations[].recommendedQty | integer | Y | 권장 수량. 전체 계획의 초기 작업안에만 있고, 그 뒤 트럭 목표를 받으면 null |
| 200 | data.stations[].targetValidFrom | string | Y | 방향·목표 유효 구간의 시작. 트럭 목표는 그 회차의 결과를 저장한 시각(D-PRD-19) |
| 200 | data.stations[].targetValidUntil | string | Y | 방향·목표 유효 구간의 끝 |
| 200 | data.stations[].isTargetMissing | boolean | Y | 정책 적용 대여소인데 가장 최근 목표에 없음(목표 누락) |
| 200 | data.stations[].mileagePolicy | object | Y | 지금 시각을 담은 유효한 마일리지 정책. 없으면 null |
| 200 | data.stations[].mileagePolicy.policyBasis | string | N | AI AI가 준 값, NOT_APPLIED 정책 미적용('현황 없음' 센터라 AI가 정책을 보류한 대여소 포함, D-PRD-21), MISSING 응답에 없음 |
| 200 | data.stations[].mileagePolicy.isRentPaid | boolean | Y | 대여 지급 여부. policyBasis가 AI일 때만 값이 있음 |
| 200 | data.stations[].mileagePolicy.rentAmount | integer | Y | 대여 지급 금액(P) |
| 200 | data.stations[].mileagePolicy.isReturnPaid | boolean | Y | 반납 지급 여부 |
| 200 | data.stations[].mileagePolicy.returnAmount | integer | Y | 반납 지급 금액(P) |
| 200 | data.stations[].mileagePolicy.validFrom | string | N | 유효 구간의 시작(포함). 그 회차의 결과를 저장한 시각 |
| 200 | data.stations[].mileagePolicy.validUntil | string | N | 유효 구간의 끝(제외). 다음 10분(안) 경계. 경계부터 새 결과를 저장할 때까지는 유효한 정책이 없어 `mileagePolicy`가 null |
| 200 | data.stations[].forecastBaseAt | string | Y | 가장 최근 예측값의 예측 기준 시각 |
| 200 | data.stations[].forecasts | object[] | Y | 가장 최근 예측값. 30·60분 구간. 예측을 지원하지 않는 대여소는 빈 배열 |
| 200 | data.stations[].forecasts[].horizonMin | integer | N | 구간(분) |
| 200 | data.stations[].forecasts[].expectedRent | number | N | 기준 시각부터 구간 끝까지의 누적 예측 대여량 |
| 200 | data.stations[].forecasts[].expectedReturn | number | N | 누적 예측 반납량 |
| 200 | data.stations[].forecasts[].expectedStock | number | N | 구간 끝의 예측 재고. 음수일 수 있음 |
| 200 | page.nextCursor | string | Y | 다음 위치. 더 없으면 null |
| 200 | page.size | integer | N | 이번 조회의 적용 크기 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 403 | PRD_TENANT_MISMATCH | `X-Tenant-ID`가 이 prediction의 지자체가 아니거나 소속 지자체와 다름 | F-PRD-01 E1 |
| 403 | PRD_FORBIDDEN | 이 경로에 허용된 역할이 아님 | R-PRD-04 · 공통 설계 6.3 |
| 400 | PRD_INVALID_INPUT | 대여소 번호 50개(안) 초과, 커서·크기 형식 오류 | F-PRD-01 입력 · 공통 설계 6.3 |

```http
GET /admin/prediction/stations?stationIds=001-0193d4e7-1da0-7fa4-a501-f4c7b1632001 HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
```

```json
{
  "data": {
    "refreshStatus": "FRESH",
    "baseAt": "2026-12-19T08:10:00+09:00",
    "statusChangedAt": "2026-12-19T06:00:00+09:00",
    "aiScope": "FORECAST_POLICY",
    "stations": [
      {
        "stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
        "isTarget": true,
        "saturationLevel": "SHORTAGE",
        "unavailableReason": null,
        "stockCount": 3,
        "stockChangedAt": "2026-12-19T08:07:12+09:00",
        "centerId": "0193d4e7-1da0-7fa4-a501-f4c7b1632051",
        "planId": "plan-20261219-0800",
        "applyType": "FORECAST_POLICY",
        "minStock": 5,
        "optimalStock": 10,
        "maxStock": 18,
        "standardValidFrom": "2026-12-19T08:00:00+09:00",
        "standardValidUntil": "2026-12-19T10:00:00+09:00",
        "direction": "DEPLOY",
        "truckTargetStock": 9,
        "recommendedQty": null,
        "targetValidFrom": "2026-12-19T08:10:21+09:00",
        "targetValidUntil": "2026-12-19T08:20:00+09:00",
        "isTargetMissing": false,
        "mileagePolicy": {
          "policyBasis": "AI",
          "isRentPaid": false,
          "rentAmount": 0,
          "isReturnPaid": true,
          "returnAmount": 100,
          "validFrom": "2026-12-19T08:10:21+09:00",
          "validUntil": "2026-12-19T08:20:00+09:00"
        },
        "forecastBaseAt": "2026-12-19T08:10:00+09:00",
        "forecasts": [
          {"horizonMin": 30, "expectedRent": 4.25, "expectedReturn": 1.5, "expectedStock": 0.25},
          {"horizonMin": 60, "expectedRent": 8.1, "expectedReturn": 3.4, "expectedStock": -1.7}
        ]
      }
    ]
  },
  "page": {"nextCursor": null, "size": 100}
}
```

<a id="api-prd-03" name="api-prd-03"></a>

### 2.3 API-PRD-03 관리자 재고·예측 현황 조회(중앙 관리자)

- GET `/central/prediction/stations` · F-PRD-01 예측 현황 조회 · D-PRD-03, D-PRD-16
- 중앙 MASTER·GENERAL이 화면에서 고른 지자체를 봅니다. Gateway가 `X-Tenant-ID`로 그 지역의 prediction에 보냅니다. 여러 지자체를 함께 보려면 화면이 지자체마다 요청합니다(Rent D-RNT-145와 같은 방식). 소속 지자체 대조가 없는 것만 API-PRD-02와 다릅니다

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Tenant-ID | string | Y | 고른 지자체 번호 | 이 prediction의 지자체 |
| header | X-User-Role | string | Y | 역할 | 중앙 MASTER·GENERAL |
| query | stationIds | string | N | 대여소 번호. 쉼표로 구분 | API-PRD-02와 같음 |
| query | cursor | string | N | 다음 위치 | API-PRD-02와 같음 |
| query | size | integer | N | 페이지 크기 | API-PRD-02와 같음 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data, page | object | N | API-PRD-02의 응답과 필드·값이 같음 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 403 | PRD_TENANT_MISMATCH | `X-Tenant-ID`가 이 prediction의 지자체가 아님 | F-PRD-01 E1 |
| 403 | PRD_FORBIDDEN | 이 경로에 허용된 역할이 아님 | R-PRD-04 · 공통 설계 6.3 |
| 400 | PRD_INVALID_INPUT | 대여소 번호 50개(안) 초과, 커서·크기 형식 오류 | F-PRD-01 입력 · 공통 설계 6.3 |

```http
GET /central/prediction/stations?size=1 HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
```

```json
{
  "data": {
    "refreshStatus": "DELAYED",
    "baseAt": "2026-12-19T08:00:00+09:00",
    "statusChangedAt": "2026-12-19T08:10:20+09:00",
    "aiScope": "FORECAST_ONLY",
    "stations": [
      {
        "stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
        "isTarget": true,
        "saturationLevel": "NORMAL",
        "unavailableReason": null,
        "stockCount": 7,
        "stockChangedAt": "2026-12-19T08:07:12+09:00",
        "centerId": "0193d4e7-1da0-7fa4-a501-f4c7b1632051",
        "planId": "plan-20261219-0800",
        "applyType": "FORECAST_ONLY",
        "minStock": 5,
        "optimalStock": 10,
        "maxStock": 18,
        "standardValidFrom": "2026-12-19T08:00:00+09:00",
        "standardValidUntil": "2026-12-19T10:00:00+09:00",
        "direction": null,
        "truckTargetStock": null,
        "recommendedQty": null,
        "targetValidFrom": null,
        "targetValidUntil": null,
        "isTargetMissing": false,
        "mileagePolicy": null,
        "forecastBaseAt": "2026-12-19T08:00:00+09:00",
        "forecasts": [
          {"horizonMin": 30, "expectedRent": 2.0, "expectedReturn": 2.5, "expectedStock": 7.5},
          {"horizonMin": 60, "expectedRent": 4.2, "expectedReturn": 4.0, "expectedStock": 6.8}
        ]
      }
    ]
  },
  "page": {"nextCursor": "MDAxLTAxOTNkNGU3", "size": 1}
}
```

<a id="api-prd-04" name="api-prd-04"></a>

### 2.4 API-PRD-04 관리자 재고·예측 현황 조회(ROOT)

- GET `/ops/prediction/stations` · F-PRD-01 예측 현황 조회 · D-PRD-03, D-PRD-16
- ROOT가 고른 지자체를 봅니다. `/ops`는 IP로 막지 않고 Gateway가 ROOT 역할을 확인한 뒤 고른 지자체의 지역 prediction으로 보냅니다(Gateway D-GWY-07, [RT-GWY-42](../gateway/Gateway_API명세서.md#rt-gwy-42)). 역할만 API-PRD-03과 다릅니다

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Tenant-ID | string | Y | 고른 지자체 번호 | 이 prediction의 지자체 |
| header | X-User-Role | string | Y | 역할 | ROOT |
| query | stationIds | string | N | 대여소 번호. 쉼표로 구분 | API-PRD-02와 같음 |
| query | cursor | string | N | 다음 위치 | API-PRD-02와 같음 |
| query | size | integer | N | 페이지 크기 | API-PRD-02와 같음 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data, page | object | N | API-PRD-02의 응답과 필드·값이 같음 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 403 | PRD_TENANT_MISMATCH | `X-Tenant-ID`가 이 prediction의 지자체가 아님 | F-PRD-01 E1 |
| 403 | PRD_FORBIDDEN | ROOT가 아님 | R-PRD-04 · 공통 설계 6.3 |
| 400 | PRD_INVALID_INPUT | 대여소 번호 50개(안) 초과, 커서·크기 형식 오류 | F-PRD-01 입력 · 공통 설계 6.3 |

```http
GET /ops/prediction/stations?stationIds=001-0193d4e7-1da0-7fa4-a501-f4c7b1632009 HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
```

```json
{
  "data": {
    "refreshStatus": "FRESH",
    "baseAt": "2026-12-19T08:10:00+09:00",
    "statusChangedAt": "2026-12-19T06:00:00+09:00",
    "aiScope": "FORECAST_POLICY",
    "stations": [
      {
        "stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632009",
        "isTarget": false,
        "saturationLevel": null,
        "unavailableReason": null,
        "stockCount": null,
        "stockChangedAt": null,
        "centerId": null,
        "planId": null,
        "applyType": null,
        "minStock": null,
        "optimalStock": null,
        "maxStock": null,
        "standardValidFrom": null,
        "standardValidUntil": null,
        "direction": null,
        "truckTargetStock": null,
        "recommendedQty": null,
        "targetValidFrom": null,
        "targetValidUntil": null,
        "isTargetMissing": null,
        "mileagePolicy": null,
        "forecastBaseAt": null,
        "forecasts": null
      }
    ]
  },
  "page": {"nextCursor": null, "size": 100}
}
```

<a id="api-prd-05" name="api-prd-05"></a>

### 2.5 API-PRD-05 갱신 기록 목록 조회

- GET `/ops/prediction/refresh-runs` · F-PRD-02 갱신 기록·예측 오차 조회 · D-PRD-10, D-PRD-18
- ROOT만 봅니다. 예측 기준 시각이 조회 기간 안인 회차를 최신순으로 나눠 줍니다. 보존 기간(90일, 안) 밖은 빈 목록입니다

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Tenant-ID | string | Y | 고른 지자체 번호 | 이 prediction의 지자체 |
| header | X-User-Role | string | Y | 역할 | ROOT |
| query | from | string | Y | 조회 기간의 시작(포함). 예측 기준 시각 기준 | ISO 8601. `to`보다 앞 |
| query | to | string | Y | 조회 기간의 끝(제외) | ISO 8601 |
| query | modelVersion | string | N | 모델 버전. 정책 모델 버전이나 예측 모델 버전 가운데 하나가 이 값인 회차만(D-PRD-29) | 40자 이하. 없으면 전체(회차마다 두 버전을 함께 줌) |
| query | cursor | string | N | 다음 위치 | 직전 `page.nextCursor` 그대로 |
| query | size | integer | N | 페이지 크기 | 1~500(안), 기본 144(안, 하루치) |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data | object[] | N | 회차 목록. 예측 기준 시각 내림차순 |
| 200 | data[].baseAt | string | N | 예측 기준 시각 |
| 200 | data[].status | string | N | RUNNING 진행 중, SUCCEEDED 성공, FAILED 실패, SKIPPED 건너뜀 |
| 200 | data[].reason | string | Y | 사유. API_TIMEOUT, API_ERROR, BAD_RESPONSE, ABANDONED(끝나지 않은 채 다음 회차가 닫음), TENANT_NOT_TARGET, NO_TARGET_STATION(대상 대여소가 없어 부르지 않고 성공) |
| 200 | data[].requestId | string | Y | 요청 번호. 예측 API를 부르지 않은 회차는 null |
| 200 | data[].policySeq | integer | Y | 정책 순번 |
| 200 | data[].requestType | string | Y | 요청 종류. FULL_PLAN 전체 계획, TRUCK_TARGETS 전체 목표 |
| 200 | data[].receivedType | string | Y | 받은 종류. FULL_PLAN, TRUCK_TARGETS |
| 200 | data[].attemptCount | integer | N | 예측 API를 부른 횟수. 2면 다시 시도한 회차 |
| 200 | data[].responseMs | integer | Y | 마지막 호출의 응답 시간(밀리초) |
| 200 | data[].policyModelVersion | string | Y | 정책 모델 버전 |
| 200 | data[].forecastModelVersion | string | Y | 예측 모델 버전 |
| 200 | data[].aiScope | string | Y | AI 적용 범위. FORECAST_POLICY, FORECAST_ONLY, UNSUPPORTED |
| 200 | data[].isPartial | boolean | N | 일부 센터나 대여소를 버리고 유효한 부분만 저장·발행했는지 |
| 200 | data[].inputStationCount | integer | N | 갱신 입력에 넣은 대여소 수 |
| 200 | data[].omittedStationCount | integer | N | 재고 기록이 없어 입력에서 빠진 대여소 수 |
| 200 | data[].noOpsCenterCount | integer | N | '현황 없음'으로 보낸 센터 수. 이 센터들은 AI가 마일리지 정책과 트럭 정책을 보류함(D-PRD-21) |
| 200 | data[].isUsageLagged | boolean | N | 이용 이벤트 소비가 밀려 모든 대여소의 이용 건수를 비워(null) 보낸 회차인지(D-PRD-27) |
| 200 | data[].forecastStationCount | integer | N | 예측값을 받은 대여소 수 |
| 200 | data[].planStationCount | integer | N | 작업안(배치·수거)이 있는 대여소 수 |
| 200 | data[].payStationCount | integer | N | 지급 대상 대여소 수 |
| 200 | data[].stateAfter | string | Y | 회차가 끝난 뒤의 지자체 예측 상태. FRESH, DELAYED, STOPPED |
| 200 | data[].isStateChanged | boolean | N | 이 회차에서 지자체 예측 상태가 바뀌었는지. 바뀐 시각은 `finishedAt` |
| 200 | data[].startedAt | string | N | 회차를 잡은 시각. 예측 기준 시각 직후 |
| 200 | data[].finishedAt | string | Y | 끝난 시각. 진행 중이면 null. 성공한 회차는 이 시각이 마일리지 정책과 트럭 목표의 유효 구간 시작 |
| 200 | page.nextCursor | string | Y | 다음 위치. 더 없으면 null |
| 200 | page.size | integer | N | 이번 조회의 적용 크기 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | PRD_INVALID_PERIOD | 조회 시작이 끝보다 늦거나 같음 | F-PRD-02 E1 |
| 403 | PRD_FORBIDDEN | ROOT가 아님 | R-PRD-04 · 공통 설계 6.3 |
| 403 | PRD_TENANT_MISMATCH | `X-Tenant-ID`가 이 prediction의 지자체가 아님 | 공통 설계 6.2 |
| 400 | PRD_INVALID_INPUT | 기간·커서·크기 형식 오류 | F-PRD-02 입력 · 공통 설계 6.3 |

```http
GET /ops/prediction/refresh-runs?from=2026-12-19T08:00:00%2B09:00&to=2026-12-19T08:20:00%2B09:00 HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
```

```json
{
  "data": [
    {
      "baseAt": "2026-12-19T08:10:00+09:00",
      "status": "SUCCEEDED",
      "reason": null,
      "requestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632102",
      "policySeq": 1250,
      "requestType": "TRUCK_TARGETS",
      "receivedType": "TRUCK_TARGETS",
      "attemptCount": 1,
      "responseMs": 8420,
      "policyModelVersion": "rl-2026-12-15",
      "forecastModelVersion": "fc-2026-12-10",
      "aiScope": "FORECAST_POLICY",
      "isPartial": false,
      "inputStationCount": 2698,
      "omittedStationCount": 2,
      "noOpsCenterCount": 0,
      "isUsageLagged": false,
      "forecastStationCount": 2698,
      "planStationCount": 312,
      "payStationCount": 140,
      "stateAfter": "FRESH",
      "isStateChanged": false,
      "startedAt": "2026-12-19T08:10:00+09:00",
      "finishedAt": "2026-12-19T08:10:21+09:00"
    },
    {
      "baseAt": "2026-12-19T08:00:00+09:00",
      "status": "FAILED",
      "reason": "API_TIMEOUT",
      "requestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632101",
      "policySeq": 1249,
      "requestType": "FULL_PLAN",
      "receivedType": null,
      "attemptCount": 2,
      "responseMs": 30000,
      "policyModelVersion": null,
      "forecastModelVersion": null,
      "aiScope": null,
      "isPartial": false,
      "inputStationCount": 2698,
      "omittedStationCount": 2,
      "noOpsCenterCount": 1,
      "isUsageLagged": false,
      "forecastStationCount": 0,
      "planStationCount": 0,
      "payStationCount": 0,
      "stateAfter": "DELAYED",
      "isStateChanged": true,
      "startedAt": "2026-12-19T08:00:00+09:00",
      "finishedAt": "2026-12-19T08:01:02+09:00"
    }
  ],
  "page": {"nextCursor": null, "size": 144}
}
```

<a id="api-prd-06" name="api-prd-06"></a>

### 2.6 API-PRD-06 예측 오차 집계 조회

- GET `/ops/prediction/forecast-errors` · F-PRD-02 갱신 기록·예측 오차 조회 · D-PRD-10, R-PRD-07
- ROOT만 봅니다. 예측 기준 시각이 조회 기간 안인 예측값의 오차로 평균 절대 오차를 계산해 줍니다. 평균은 저장하지 않고 조회할 때 계산합니다. 보존 기간(90일, 안) 밖은 빈 결과입니다
- 모델의 정확도는 대여량·반납량 오차로 봅니다. 재고 오차는 트럭 재배치와 마일리지의 영향이 섞인 참고값입니다
- AI팀은 이 API를 쓰지 않습니다. 예측값과 실제 값을 이은 줄 단위 자료는 하루 한 번 파일로 내보냅니다(3.4, F-PRD-08 AI팀 자료 내보내기)

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Tenant-ID | string | Y | 고른 지자체 번호 | 이 prediction의 지자체 |
| header | X-User-Role | string | Y | 역할 | ROOT |
| query | from | string | Y | 조회 기간의 시작(포함). 예측 기준 시각 기준 | ISO 8601. `to`보다 앞 |
| query | to | string | Y | 조회 기간의 끝(제외) | ISO 8601 |
| query | forecastModelVersion | string | N | 예측 모델 버전. F-PRD-02의 '모델 버전' 조건은 예측 오차에서 이 버전을 가리킴(D-PRD-29) | 40자 이하. 없으면 버전별로 나눠 줌 |
| query | stationId | string | N | 대여소 번호. 한 대여소로 좁힘 | 40자 이하. 없으면 지자체 전체 |
| query | excludeIntervened | boolean | N | 구간 동안 마일리지 지급이 켜졌거나 미완료 배치·수거가 있었거나 트럭 재배치 순재고 변화량이 0이 아닌 표본을 빼는지(안, R-PRD-07) | 기본 false |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.summaries | object[] | N | 구간·예측 모델 버전·산출 범위별 평균 절대 오차 |
| 200 | data.summaries[].horizonMin | integer | N | 구간(분). 30·60·120 |
| 200 | data.summaries[].forecastModelVersion | string | N | 예측 모델 버전 |
| 200 | data.summaries[].calcScope | string | N | 산출 범위(D-PRD-28). ALL 대여량·반납량·재고 오차를 모두 냄, USAGE_ONLY 대여량·반납량 오차만 냄(구간 끝의 실제 재고가 없음) |
| 200 | data.summaries[].errorCount | integer | N | 계산에 쓴 예측값 수 |
| 200 | data.summaries[].rentMae | number | N | 대여량의 평균 절대 오차 |
| 200 | data.summaries[].returnMae | number | N | 반납량의 평균 절대 오차 |
| 200 | data.summaries[].stockMae | number | Y | 재고의 평균 절대 오차(참고값). USAGE_ONLY면 null |
| 200 | data.coverages | object[] | N | 구간·예측 모델 버전별 오차 확보율 |
| 200 | data.coverages[].horizonMin | integer | N | 구간(분) |
| 200 | data.coverages[].forecastModelVersion | string | N | 예측 모델 버전 |
| 200 | data.coverages[].forecastCount | integer | N | 기간 안의 예측값 수 |
| 200 | data.coverages[].errorCount | integer | N | 오차를 남긴 예측값 수 |
| 200 | data.coverages[].pendingCount | integer | N | 아직 구간이 끝나지 않아 빠진 예측값 수 |
| 200 | data.coverages[].coverageRate | number | Y | 오차 확보율. `errorCount / (forecastCount − pendingCount)`. 0~1. 분모가 0이면 null |
| 200 | data.daily | object[] | N | 날짜별 추이. 예측 기준 시각의 한국 날짜 기준 |
| 200 | data.daily[].date | string | N | 날짜(YYYY-MM-DD) |
| 200 | data.daily[].horizonMin | integer | N | 구간(분) |
| 200 | data.daily[].forecastModelVersion | string | N | 예측 모델 버전 |
| 200 | data.daily[].errorCount | integer | N | 계산에 쓴 예측값 수 |
| 200 | data.daily[].rentMae | number | N | 대여량의 평균 절대 오차 |
| 200 | data.daily[].returnMae | number | N | 반납량의 평균 절대 오차 |
| 200 | data.daily[].stockMae | number | Y | 재고의 평균 절대 오차. 재고 오차가 하나도 없으면 null |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | PRD_INVALID_PERIOD | 조회 시작이 끝보다 늦거나 같음 | F-PRD-02 E1 |
| 403 | PRD_FORBIDDEN | ROOT가 아님 | R-PRD-04 · 공통 설계 6.3 |
| 403 | PRD_TENANT_MISMATCH | `X-Tenant-ID`가 이 prediction의 지자체가 아님 | 공통 설계 6.2 |
| 400 | PRD_INVALID_INPUT | 기간·대여소 번호 형식 오류 | F-PRD-02 입력 · 공통 설계 6.3 |

```http
GET /ops/prediction/forecast-errors?from=2026-12-18T00:00:00%2B09:00&to=2026-12-19T00:00:00%2B09:00 HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
```

```json
{
  "data": {
    "summaries": [
      {"horizonMin": 30, "forecastModelVersion": "fc-2026-12-10", "calcScope": "ALL", "errorCount": 388000, "rentMae": 1.42, "returnMae": 1.37, "stockMae": 2.9},
      {"horizonMin": 30, "forecastModelVersion": "fc-2026-12-10", "calcScope": "USAGE_ONLY", "errorCount": 512, "rentMae": 0.4, "returnMae": 0.35, "stockMae": null}
    ],
    "coverages": [
      {"horizonMin": 30, "forecastModelVersion": "fc-2026-12-10", "forecastCount": 388800, "errorCount": 388512, "pendingCount": 0, "coverageRate": 0.9993}
    ],
    "daily": [
      {"date": "2026-12-18", "horizonMin": 30, "forecastModelVersion": "fc-2026-12-10", "errorCount": 388512, "rentMae": 1.42, "returnMae": 1.37, "stockMae": 2.9}
    ]
  }
}
```

## 3. 내부 API

<a id="api-prd-07" name="api-prd-07"></a>

### 3.1 API-PRD-07 계획 최신 상태 조회

- GET `/internal/prediction/centers/{centerId}/plan-state` · F-PRD-06 계획 최신 상태 제공 · D-PRD-14
- 부르는 서비스는 같은 지역의 field-ops입니다. 10분 판단에서 그 센터의 재고 기준이 없거나 적용 구간이 끝났을 때만 한 번 부릅니다(FieldOps F-FOP-09 E5). 주기 호출이 아닙니다. 10분마다 오는 트럭 목표(EV-PRD-03)는 다음 회차로 따라잡으므로 이 조회로 복구하지 않습니다
- 저장해 둔 계획 최신 상태만 답하고 AI팀 예측 API를 새로 부르지 않습니다. 다른 서비스도 부르지 않습니다(공통 규격 3.2)
- 무응답일 때: 조회라서 field-ops는 다시 시도하지 않고 그 센터를 예측 미수신으로 표시해 새 일반 작업 계산을 보류합니다. 다음 10분 판단에서 조건이 같으면 다시 부릅니다. 제한 시간은 기본 3초입니다

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Tenant-ID | string | Y | 대상 지자체 번호 | 이 prediction의 지자체 |
| header | X-Internal-Service | string | Y | 호출 서비스 | field-ops |
| header | X-Internal-Token | string | Y | 내부 인증 | 공통 규격 3장 |
| header | X-Request-ID | string | Y | 추적 번호 | 상위 호출에서 넘겨받음 |
| path | centerId | string | Y | 센터 번호(bike의 정비센터 번호) | 40자 이하 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.centerId | string | N | 센터 번호 |
| 200 | data.planStatus | string | N | VALID 지금 유효한 계획이 있음, NO_PLAN 계획 없음(받은 적이 없거나 적용 구간이 지남). NO_PLAN이면 `refreshStatus`만 값이 있고 나머지는 null |
| 200 | data.refreshStatus | string | Y | 지자체 예측 상태. FRESH, DELAYED, STOPPED. 첫 성공 전이면 null |
| 200 | data.planId | string | Y | 지금 유효한 계획 번호 |
| 200 | data.validFrom | string | Y | 재고 기준 적용 구간의 시작(포함) |
| 200 | data.validUntil | string | Y | 재고 기준 적용 구간의 끝(제외). 복구로 받은 계획도 다음 정기 경계까지 |
| 200 | data.lastPolicySeq | integer | Y | 이 센터에 마지막으로 반영한 정책 순번. field-ops는 자기가 가진 순번보다 클 때만 반영 |
| 200 | data.lastBaseAt | string | Y | 그 순번의 예측 기준 시각 |
| 200 | data.policyId | string | Y | 그 순번 회차의 정책 번호 |
| 200 | data.policyModelVersion | string | Y | 그 순번 회차의 정책 모델 버전 |
| 200 | data.targetSource | string | Y | 방향·목표의 출처. PLAN 전체 계획의 초기 목표, TARGET 가장 최근 트럭 목표 |
| 200 | data.targetValidFrom | string | Y | 방향·목표 유효 구간의 시작(포함). PLAN이면 계획 적용 구간의 시작, TARGET이면 그 회차의 결과를 저장한 시각(D-PRD-19) |
| 200 | data.targetValidUntil | string | Y | 방향·목표 유효 구간의 끝(제외). PLAN이면 초기 목표 유효 시각, TARGET이면 다음 10분(안) 경계. 지났으면 field-ops가 목표를 쓰지 않고 재고 기준만 씀 |
| 200 | data.stations | object[] | Y | 계획에 든 대여소 전부. 대여소 번호 오름차순 |
| 200 | data.stations[].stationId | string | N | 대여소 번호 |
| 200 | data.stations[].applyType | string | N | 적용 구분. FORECAST_POLICY 예측과 정책, FORECAST_ONLY 예측만(정책 미적용), UNSUPPORTED 미지원 |
| 200 | data.stations[].minStock | integer | Y | 최소 재고. 미지원 대여소는 null |
| 200 | data.stations[].optimalStock | integer | Y | 적정 재고 |
| 200 | data.stations[].maxStock | integer | Y | 최대 재고 |
| 200 | data.stations[].direction | string | Y | 가장 최근의 방향. DEPLOY, COLLECT, NONE. 정책 미적용이거나 목표 누락이면 null |
| 200 | data.stations[].truckTargetStock | integer | Y | 트럭 목표 재고. 방향이 NONE이거나 없으면 null |
| 200 | data.stations[].isTargetMissing | boolean | N | 목표 누락 여부. 정책 적용 대여소인데 출처의 목표에 없으면 true. '없음'(NONE)과 다르고, field-ops는 기존 규칙으로 판단 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 403 | PRD_TENANT_MISMATCH | `X-Tenant-ID`가 이 prediction의 지자체가 아님 | F-PRD-06 E1 |
| 403 | PRD_FORBIDDEN | 호출 서비스가 field-ops가 아니거나 내부 인증 실패 | 공통 규격 3.2 |
| 400 | PRD_INVALID_INPUT | 센터 번호 형식 오류 | 공통 설계 6.3 |

'계획 없음'(F-PRD-06 2단계)은 오류가 아니라 정상 응답의 `planStatus=NO_PLAN`입니다. prediction은 센터 사본을 두지 않아(ERD 3.10) 계획을 받은 적이 없는 센터 번호도 NO_PLAN으로 답합니다. F-PRD-06 E1의 거절은 지자체 번호 대조로만 합니다(D-PRD-31).

```http
GET /internal/prediction/centers/0193d4e7-1da0-7fa4-a501-f4c7b1632051/plan-state HTTP/1.1
X-Tenant-ID: 001
X-Internal-Service: field-ops
X-Internal-Token: <internal-token>
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632201
```

```json
{
  "data": {
    "centerId": "0193d4e7-1da0-7fa4-a501-f4c7b1632051",
    "planStatus": "VALID",
    "refreshStatus": "FRESH",
    "planId": "plan-20261219-0800",
    "validFrom": "2026-12-19T08:00:00+09:00",
    "validUntil": "2026-12-19T10:00:00+09:00",
    "lastPolicySeq": 1250,
    "lastBaseAt": "2026-12-19T08:10:00+09:00",
    "policyId": "policy-20261219-0810",
    "policyModelVersion": "rl-2026-12-15",
    "targetSource": "TARGET",
    "targetValidFrom": "2026-12-19T08:10:21+09:00",
    "targetValidUntil": "2026-12-19T08:20:00+09:00",
    "stations": [
      {"stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001", "applyType": "FORECAST_POLICY", "minStock": 5, "optimalStock": 10, "maxStock": 18, "direction": "DEPLOY", "truckTargetStock": 9, "isTargetMissing": false},
      {"stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632002", "applyType": "FORECAST_POLICY", "minStock": 4, "optimalStock": 8, "maxStock": 15, "direction": null, "truckTargetStock": null, "isTargetMissing": true},
      {"stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632003", "applyType": "FORECAST_ONLY", "minStock": 3, "optimalStock": 6, "maxStock": 12, "direction": null, "truckTargetStock": null, "isTargetMissing": false}
    ]
  }
}
```

### 3.2 호출하는 상대 API

요청·응답은 제공하는 서비스의 문서가 정합니다. prediction은 `X-Internal-Service: prediction`으로 부릅니다. 모두 조회라 멱등 키가 없고 통신 계층에서 다시 시도하지 않습니다. 내부 호출에는 `X-Tenant-ID`, `X-Internal-Token`, `X-Request-ID`를 함께 보냅니다.

| 제공 서비스 | 기능 번호와 이름 | 상대 문서 | 쓰는 목적 | 무응답 처리 |
|---|---|---|---|---|
| field-ops(같은 지역) | F-FOP-13 운행 현황 제공 · [API-FOP-40](../field-ops/FieldOps_API명세서.md#api-fop-40) GET `/internal/field-ops/operation-status` | [FieldOps API 명세서](../field-ops/FieldOps_API명세서.md) | F-PRD-05 예측 갱신 2단계. 회차마다 한 번 `centerId`를 비워 지자체의 모든 센터를 받아 `ops_snapshot`·`ops_snapshot_station`에 저장(필드 대응은 아래 표). 확정된 계획이 없는 센터는 오류가 아니라 차량 수·적재량·잔량 0으로 오고(F-FOP-13 E2) 받은 대로 저장. 이 센터는 '현황 있음'이고 운행 중인 차량이 0대인 것으로 AI에 보냄(D-PRD-21) | 무응답과 오류 응답(`FOP_TENANT_MISMATCH` 등) 모두 그 회차의 모든 센터를, 응답에 없는 센터와 `statusAt`이 예측 기준 시각에서 10분(안)보다 오래된 센터는 그 센터만 0대로 바꾸지 않고 '현황 없음'으로 표시해 예측 API를 부름(R-PRD-05). AI가 그 센터의 마일리지 정책과 트럭 정책을 보류함(F-PRD-05 E8). 다시 부르지 않고 다음 회차에 새로 받음 |
| station(같은 지역) | F-STN-11 사본 대조용 조회 · [API-STN-15](../station/Station_API명세서.md#api-stn-15) 대여소 번호와 버전 목록 | [Station API 명세서](../station/Station_API명세서.md) | F-PRD-07 대여소 사본 대조 1단계. 번호·버전 목록을 커서로 나눠 받아 사본과 비교 | F-PRD-07 E1. 지금 사본을 그대로 쓰고 1시간(안) 뒤 다시 |
| station(같은 지역) | F-STN-11 사본 대조용 조회 · [API-STN-16](../station/Station_API명세서.md#api-stn-16) 대여소 사본 상세 일괄 조회 | [Station API 명세서](../station/Station_API명세서.md) | F-PRD-07 대여소 사본 대조 3단계. 없거나 버전이 낮은 대여소만 500개 이하로 나눠 받음. `stationId`, `stationVersion`, `stationName`(→ `station_name`), `changedAt`(→ `changed_at`), `latitude`, `longitude`, `rackCount`, `status`를 씀. 이름과 변경 적용 시각은 EV-STN-01과 같은 원본에서 온 값이라 이벤트로 받았을 때와 같음(Station D-STN-34) | F-PRD-07 E1. 위와 같음 |
| tenant(중앙) | F-TNT-14 지자체 최신 상태 확인 · [API-TNT-29](../tenant/Tenant_API명세서.md#api-tnt-29) GET `/internal/tenant/tenants/{tenantId}/status` | [Tenant API 명세서](../tenant/Tenant_API명세서.md) | F-PRD-07 대여소 사본 대조 4단계(하루 한 번). F-PRD-04 예측 대상 사본 반영 2단계(지자체 사본이 없는데 대여소 변경을 받았을 때 바로 한 번). 경로의 `tenantId`는 이 배포의 지자체 번호(`X-Tenant-ID`와 같은 값)이고 `reservationNo`는 보내지 않음. `operationStatus`, `appliedNo`, `appliedAt`, `latestChangeNo`, `reservation`을 씀(저장 컬럼은 아래 표) | 무응답과 503 `TNT_SOURCE_UNAVAILABLE`, 403·404 모두 지금 사본을 그대로 쓰고 다음 대조에서 다시. 사본이 없는 채면 예측 갱신은 대상 아님으로 건너뜀 |

API-FOP-40의 응답 필드는 field-ops의 이름 그대로 받고, 저장할 때 prediction ERD의 컬럼으로 옮깁니다. 값은 바꾸지 않습니다.

| API-FOP-40 응답 필드 | prediction 저장 컬럼 | 뜻 |
|---|---|---|
| data.centers[].centerId | `ops_snapshot.center_id` | 센터 번호 |
| data.centers[].statusAt | `ops_snapshot.snapshot_at` | 현황 시각. 예측 기준 시각에서 10분(안) 안인지 판정에 씀 |
| data.centers[].planVersion | `ops_snapshot.fieldops_plan_version` | field-ops 계획 버전 |
| data.centers[].workingTruckCount | `ops_snapshot.active_vehicle_count` | 업무 중 차량 수 |
| data.centers[].manualRecoveryTruckCount | `ops_snapshot.manual_recovery_vehicle_count` | 업무 중 차량 가운데 대여소 밖 수동 회수 방문이 남은 차량 수(FieldOps D-FOP-26) |
| data.centers[].normalLoad | `ops_snapshot.normal_load` | 정상 적재량 합계 |
| data.centers[].brokenLoad | `ops_snapshot.broken_load` | 고장 적재량 합계 |
| data.centers[].freeCapacity | `ops_snapshot.free_capacity` | 남은 적재 공간 합계. 수동 회수로 실을 예정인 대수를 뺀 값 |
| data.centers[].stations[].stationId | `ops_snapshot_station.station_id` | 담당 대여소 번호 |
| data.centers[].stations[].remainingDeployQty | `ops_snapshot_station.pending_deploy_qty` | 미완료 배치 잔량 |
| data.centers[].stations[].remainingCollectQty | `ops_snapshot_station.pending_collect_qty` | 미완료 수거 잔량 |
| data.centers[].stations[].isWorking | `ops_snapshot_station.is_working` | 작업 중 여부 |
| data.centers[].stations[].isArrivalProtected | `ops_snapshot_station.is_arrival_protected` | 도착 임박 보호 여부 |
| data.centers[].stations[].nextEtaAt | `ops_snapshot_station.next_arrival_at` | 다음 도착 예정 시각. 계산 기준은 FieldOps D-FOP-27. null 가능 |

API-TNT-29의 응답과 EV-TNT-02의 payload는 tenant의 이름 그대로 받고, 저장할 때 `tenant_snapshot`의 컬럼으로 옮깁니다. 상태 코드(`REGISTERED`·`READY`·`ACTIVE`·`PAUSED`·`ENDED`)는 바꾸지 않습니다.

| tenant의 필드 | API-TNT-29 | EV-TNT-02 | `tenant_snapshot` 컬럼 | 반영 조건 |
|---|---|---|---|---|
| `operationStatus` | data.operationStatus | payload.operationStatus | `current_status`. `is_refresh_target`은 이 값이 `ACTIVE`·`PAUSED`면 참으로 계산(R-PRD-01) | `appliedNo`가 사본의 `applied_no`보다 클 때만. 이벤트는 `changeType = APPLY`일 때만 |
| `appliedNo` | data.appliedNo | payload.appliedNo | `applied_no` | 위와 같음 |
| `appliedAt` | data.appliedAt | payload.appliedAt | `applied_at` | 위와 같음 |
| 최신 변경 번호 | data.latestChangeNo | payload.changeNo | `latest_change_no` | 사본보다 클 때만. 아래 예정 세 값과 함께 바꿈 |
| `reservation.reservationNo` | data.reservation | payload.reservation | `reservation_no` | `reservation`이 null이면 세 컬럼을 비움 |
| `reservation.targetStatus` | 위와 같음 | 위와 같음 | `scheduled_status` | 위와 같음 |
| `reservation.effectiveAt` | 위와 같음 | 위와 같음 | `scheduled_at` | 위와 같음 |

tenant의 판정값(`flags`, `reservation.flags`)에는 예측용이 없어 쓰지 않습니다. `previousAppliedNo`, `closedReservationNo`, `terminationType`, `endedAt`, `cleanupCompletedAt`, `reservationResult`, `checkedAt`도 쓰지 않습니다.

### 3.3 외부 연동: AI팀 예측 API

우리 내부 API가 아니고 AI팀 서버의 API입니다. prediction만 부릅니다(D-PRD-01). 요청·응답의 원본은 AI팀의 AI·FieldOps 연동 설계서(v2.4)이고, 아래는 기능명세서(D-PRD-04·15·19~22·25, 부록 B.6)에 적힌 범위의 요약입니다. 12/19 AI팀 답변으로 합의한 것은 그대로 적고, v2.4 원문과 아직 대조하지 못한 항목 이름에만 "(안)"을 붙였습니다(7장).

| 항목 | 내용 |
|---|---|
| 경로 | `POST /api/v1/tenants/{tenantId}/predict`. 서버 위치와 내부 호출 주소는 AI팀이 인프라팀과 협의해 알려 줌 |
| 쓰는 기능 | F-PRD-05 예측 갱신 4단계. 10분(안) 경계마다 한 번, 자기 지자체 것만 |
| 부르는 시각 | 10분 경계 시각. 그 시각 기준의 재고와 직전 10·30·60분 건수를 모아 부름(D-PRD-19). 08:00 회차면 07:50~08:00, 07:30~08:00, 07:00~08:00과 08:00의 재고 |
| 응답 대기 | 시도마다 30초. AI팀이 실제 처리 시간을 잰 뒤 조정이 필요하면 알려 줌 |
| 다시 시도 | 같은 회차 안에서 1회. 같은 요청 번호와 같은 본문으로 |
| 결과 적용 | 응답을 저장한 즉시 이벤트로 보냄. 마일리지 정책과 트럭 목표는 저장한 시각부터 다음 10분 경계까지만 유효하고, 저장하기 전에 끝난 대여·반납에는 소급하지 않음 |
| 무응답·오류·형식 오류 | F-PRD-05 E1·E2. 다시 시도해도 실패하면 갱신 기록에 실패를 남기고 그 회차는 이벤트를 보내지 않음. 직전 결과를 다시 보내지 않음. 마지막 성공에서 30분(안)이 지나면 중단으로 두고 EV-COM-01을 한 번 보냄 |

| 방향 | 항목 | 내용 |
|---|---|---|
| 요청 | 요청 번호(requestId), 정책 순번(policySeq) | prediction이 회차마다 하나씩 만듦. 정책 순번은 지자체 단위로 1씩 올림. AI가 응답에 그대로 돌려줌 |
| 요청 | 요청 종류 | 전체 계획(FULL_PLAN) 또는 전체 목표(TRUCK_TARGETS). 2시간 경계이거나, 지금 유효한 재고 기준이 없거나, 전체 계획 회차에 '현황 없음'이던 센터의 현황을 다시 받았으면 전체 계획(D-PRD-21) |
| 요청 | 현황 시각 | 예측 기준 시각(10분 경계) |
| 요청 | 대여소별 값 | 대여소 번호, 운영 여부, 거치대 수, 현황 시각의 정상 재고. 재고 기록이 없는 대여소는 넣지 않음. 좌표는 넣지 않음(대여소 기준정보 파일로 줌, 3.4) |
| 요청 | 대여소별 이용 건수(rentals, returns) | 각각 직전 10분·30분·60분 순서의 길이 3 정수 배열. 원소마다 null 허용. 0은 0건임을 확인한 값, null은 확인할 수 없는 값. 예: 최근 10분만 셀 수 있으면 `"rentals": [3, null, null]`(D-PRD-20). 회차를 시작할 때 대여 확정·대여 종료 컨슈머가 예측 기준 시각 − 30초(안)까지 처리하지 못했으면 모든 대여소를 `[null, null, null]`로 보내고 회차에 `is_usage_lagged`를 남김(D-PRD-27) |
| 요청 | 센터별 운행 현황 | 현황을 받았는지(operationsAvailable, 안)와 field-ops F-FOP-13이 답한 값(업무 중 차량 수, 수동 회수 중 차량 수, 적재량, 남은 적재 공간, 대여소별 잔량·작업 중·도착 임박 보호·다음 도착 예정 시각). 받지 못했거나 오래된 센터는 `operationsAvailable=false`이고 값을 넣지 않음. 현황을 받았고 운행 중인 차량이 0대인 센터는 `operationsAvailable=true`와 차량 수 0(D-PRD-21) |
| 요청 | 지금 유효한 계획(currentPlan) | 전체 목표 요청에만. 계획 번호와 대여소별 최소·적정·최대 |
| 요청 | 넣지 않는 것 | 날씨(AI 서버가 직접 수집해 캐싱), 대여소 좌표·고도·주변 대여소, 이용자별 마일리지 지급 이력(D-PRD-22·23) |
| 응답 | 요청 번호, 정책 순번 | 요청의 값 그대로. 다르면 형식 오류로 봄 |
| 응답 | 정책 번호(policyId), 정책 모델 버전(policyVersion), 예측 모델 버전(forecastVersion) | 회차마다 하나 |
| 응답 | 대여소별 예측 지원 여부(predictionAvailable), 정책 지원 여부(rlAvailable) | AI 적용 범위를 정함(R-PRD-06) |
| 응답 | 대여소별 예측값 | 30·60분(전체 계획 회차에는 120분도, 안)의 누적 예측 대여량·반납량과 구간 끝 예측 재고 |
| 응답 | 대여소별 마일리지 정책(mileage) | 대여 지급 여부와 금액, 반납 지급 여부와 금액. 금액은 제안 금액이고 1인 한도는 반영돼 있지 않음. 유효 구간의 끝은 policyUntil(다음 10분 경계)이고 시작은 prediction이 저장한 시각으로 정함 |
| 응답 | 센터별 재배치 계획(전체 계획 응답) | 계획 번호, 적용 구간(validFrom·validUntil), 초기 목표 유효 시각(policyUntil), 대여소별 최소·적정·최대와 방향·트럭 목표 재고·권장 수량 |
| 응답 | 센터별 트럭 목표(전체 목표 응답) | 계획 번호, 유효 구간의 끝, 정책 적용 대여소 전체의 방향과 트럭 목표 재고 |
| 응답 | '현황 없음' 센터의 대여소 | `predictionAvailable=true`, `rlAvailable=false`, `mileage=null`이고 트럭 정책 항목이 없음. 예측값과 재고 기준은 낼 수 있으면 옴. prediction은 '예측만'과 같게 저장하고(`mileage_policy.policy_basis = NOT_APPLIED`) EV-PRD-01에 `false`·0으로 담음(F-PRD-05 E8) |

### 3.4 외부 연동: AI팀에 내보내는 파일

F-PRD-08 AI팀 자료 내보내기가 하루 한 번 객체 보관처(S3)에 올리는 CSV 파일 두 가지입니다(D-PRD-23). AI팀이 파일을 읽어 가고 조회 API는 두지 않습니다. 버킷·경로·권한은 인프라팀과 협의합니다(7장). 파일은 UTF-8, 첫 줄은 머리줄, 시각은 ISO 8601 한국 시간대, 참·거짓은 `true`·`false`, 값이 없는 칸은 빈 칸입니다(안).

| 파일 | 이름(안) | 만드는 때 | 줄의 단위와 순서 |
|---|---|---|---|
| 예측 오차 자료 | `forecast-errors/{tenantId}/{YYYY-MM-DD}.csv`. 날짜는 예측 기준 시각의 한국 날짜 | 날마다 03:00(안)에 전날 치. 실패한 날짜는 다음 실행 때 다시 | 예측값 한 건(회차·대여소·구간). 예측 기준 시각, 대여소 번호, 구간 순 |
| 대여소 기준정보 파일 | `stations/{tenantId}/{YYYY-MM-DD}.csv`. 날짜는 내보낸 날 | 직전에 성공한 내보내기 뒤로 대여소 사본이 바뀐 날만(처음에는 한 번) | 대여소 사본 전부(폐쇄 포함). 대여소 번호순 |

같은 이름으로 다시 올리면 덮어씁니다. 저장해 둔 값만 읽고 순서가 정해져 있어 pod 2개가 함께 만들거나 다시 만들어도 내용이 같습니다.

예측 오차 자료의 열입니다. 이름과 순서는 AI팀이 요청한 그대로입니다.

| 열 | 타입 | 빈 칸 | 뜻 | 원본 |
|---|---|---|---|---|
| tenantId | string | N | 지자체 번호 | 배포 설정 |
| stationId | string | N | 대여소 번호 | `forecast.station_id` |
| baseTime | string | N | 예측 기준 시각 | `forecast.base_at` |
| horizonMinutes | integer | N | 예측 구간(분). 30·60·120. 120은 그 구간을 받은 회차에만 있음(7장) | `forecast.horizon_min` |
| forecastVersion | string | N | 예측 모델 버전 | `refresh_run.forecast_model_version` |
| predictedRental | number | N | 기준 시각부터 구간 끝까지의 누적 예측 대여량 | `forecast.expected_rent` |
| actualRental | integer | Y | 같은 구간의 실제 대여 건수 | `forecast_error.actual_rent` |
| predictedReturn | number | N | 누적 예측 반납량 | `forecast.expected_return` |
| actualReturn | integer | Y | 같은 구간의 실제 반납 건수 | `forecast_error.actual_return` |
| predictedInventory | number | N | 구간 끝의 예측 재고. 음수일 수 있음 | `forecast.expected_stock` |
| actualInventory | integer | Y | 구간 끝의 실제 정상 재고. 그 시각 이전의 재고 기록이 없으면 빈 칸 | `forecast_error.actual_stock` |
| truckNetChange | integer | Y | 구간의 트럭 재배치 순재고 변화량. 구간에 완료된 방문의 정상 배치 확정 대수 − 정상 수거 확정 대수. 방문 완료 시각 기준(D-PRD-24) | `forecast_error.truck_net_change` |
| mileageApplied | boolean | Y | 구간과 겹치는 회차에 그 대여소의 마일리지 정책이 대여나 반납 지급을 켰는지. 실제 적립 여부가 아님 | `forecast_error.is_mileage_on` |
| actualAvailable | boolean | N | 실측값을 확보했는지. 오차를 남긴 줄이면 `true`. `false`면 actualRental부터 mileageApplied까지 빈 칸 | `forecast_error` 행이 있는지 |

```text
tenantId,stationId,baseTime,horizonMinutes,forecastVersion,predictedRental,actualRental,predictedReturn,actualReturn,predictedInventory,actualInventory,truckNetChange,mileageApplied,actualAvailable
001,001-0193d4e7-1da0-7fa4-a501-f4c7b1632001,2026-12-18T08:10:00+09:00,30,fc-2026-12-10,4.25,5,1.5,1,0.25,4,4,true,true
001,001-0193d4e7-1da0-7fa4-a501-f4c7b1632001,2026-12-18T08:10:00+09:00,60,fc-2026-12-10,8.1,,3.4,,-1.7,,,,false
```

대여소 기준정보 파일의 열입니다. 항목은 AI팀이 요청한 여섯 가지이고 열 이름은 제안입니다.

| 열(안) | 타입 | 빈 칸 | 뜻 | 원본 |
|---|---|---|---|---|
| stationId | string | N | 대여소 번호 | `station_copy.station_id` |
| stationName | string | N | 대여소 이름. station이 준 원문 그대로이고 길이를 자르지 않음 | `station_copy.station_name` |
| latitude | number | N | 위도 | `station_copy.latitude` |
| longitude | number | N | 경도 | `station_copy.longitude` |
| capacity | integer | N | 거치대 수 | `station_copy.rack_count` |
| operating | boolean | N | 운영 여부. 대여소 운영 상태가 `OPERATING`이면 `true` | `station_copy.status` |
| changedAt | string | N | 변경 적용 시각. station이 준 그 버전의 `changedAt`(EV-STN-01, API-STN-16) | `station_copy.changed_at` |

## 4. 보내는 이벤트

공통 봉투와 규칙은 공통 규격 4.2·4.3을 따릅니다. 토픽의 `{tenantId}`는 이 배포의 지자체 번호이고 예시는 `001`입니다. 네 이벤트 모두 `refresh_run`을 끝내는 조건부 갱신과 같은 트랜잭션에서 `outbox_event`에 넣습니다. 실패한 회차는 아무것도 넣지 않고 직전 결과를 다시 넣지도 않습니다(D-PRD-06). 아웃박스의 재전송은 처음의 `eventId`와 본문을 그대로 씁니다.

같은 회차의 EV-PRD-01·02·03은 같은 `policySeq`와 `policyId`를 가집니다. 받는 서비스는 저마다 적용 결과를 따로 기록합니다.

<a id="ev-prd-01" name="ev-prd-01"></a>

### 4.1 EV-PRD-01 마일리지 정책

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `{tenantId}.prediction.mileage-policy` | tenantId | 1 | F-PRD-05 예측 갱신 6단계. 예측 API가 성공한 회차마다 지자체 한 건. AI 적용 범위가 미지원인 회차(R-PRD-06)와 대상 대여소가 없는 회차(E4)에는 보내지 않음 | mileage(F-MIL-05 마일리지 대상 대여소 판정) |

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| tenantId | string | Y | 지자체 번호. 봉투와 같음 |
| baseAt | string | Y | 예측 기준 시각 |
| policySeq | integer | Y | 정책 순번. 1 이상. 지자체 단위로 회차마다 1씩 오름. 이 이벤트의 모든 대여소가 같은 순번 |
| policyId | string | Y | 정책 번호. AI가 준 값. 40자 이하 |
| policyModelVersion | string | Y | 정책 모델 버전. 40자 이하 |
| validFrom | string | Y | 유효 구간의 시작(포함). prediction이 이 회차의 결과를 저장한 시각. 예측 기준 시각보다 이르지 않음(D-PRD-19) |
| validUntil | string | Y | 유효 구간의 끝(제외). 다음 10분(안) 경계(예측 기준 시각 + 10분) |
| stations | object[] | Y | 예측 대상 대여소 전부. 대여소마다 한 번 |
| stations[].stationId | string | Y | 대여소 번호 |
| stations[].isRentPaid | boolean | Y | 대여 지급 여부 |
| stations[].rentAmount | integer | Y | 대여 지급 금액(P). 지급 안 함이면 0 |
| stations[].isReturnPaid | boolean | Y | 반납 지급 여부 |
| stations[].returnAmount | integer | Y | 반납 지급 금액(P). 지급 안 함이면 0 |

- 정책 미적용 대여소(예측만), '현황 없음' 센터라 AI가 정책을 보류한 대여소(F-PRD-05 E8), 응답의 마일리지 정책에 없는 대여소(F-PRD-05 E7), 재고 기록이 없어 입력에서 빠진 대여소는 양쪽 모두 `false`·0으로 담습니다. 금액은 AI가 준 값 그대로이고 prediction이 고치지 않습니다
- 순서: mileage는 지자체마다 더 큰 `policySeq`만 반영하고 같거나 작은 것은 버립니다(NF-PRD-04). 빠진 회차는 다시 보내지 않습니다. mileage는 유효 구간이 지난 정책의 신규 적용을 멈춥니다
- 소급 없음: 직전 정책은 경계 시각에 끝나고 이 정책은 `validFrom`부터 유효합니다. 그 사이(보통 수십 초)에 시작한 대여와 확정된 반납은 어느 정책에도 들지 않아 적립 대상이 아닙니다. mileage는 대여 시작 시각과 반납 확정 시각을 `validFrom ≤ 시각 < validUntil`로 비교하므로 따로 처리할 것이 없습니다

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1632301",
  "eventType": "EV-PRD-01",
  "schemaVersion": 1,
  "occurredAt": "2026-12-19T08:10:21+09:00",
  "tenantId": "001",
  "payload": {
    "tenantId": "001",
    "baseAt": "2026-12-19T08:10:00+09:00",
    "policySeq": 1250,
    "policyId": "policy-20261219-0810",
    "policyModelVersion": "rl-2026-12-15",
    "validFrom": "2026-12-19T08:10:21+09:00",
    "validUntil": "2026-12-19T08:20:00+09:00",
    "stations": [
      {"stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001", "isRentPaid": false, "rentAmount": 0, "isReturnPaid": true, "returnAmount": 100},
      {"stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632002", "isRentPaid": false, "rentAmount": 0, "isReturnPaid": false, "returnAmount": 0}
    ]
  }
}
```

<a id="ev-prd-02" name="ev-prd-02"></a>

### 4.2 EV-PRD-02 재배치 전체 계획

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `{tenantId}.prediction.relocation-plan` | centerId | 1 | F-PRD-05 예측 갱신 6단계. 전체 계획 응답마다(2시간 경계와 복구 포함) 센터 한 건. 응답에 없는 센터는 보내지 않음(E7) | field-ops(F-FOP-09) |

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| tenantId | string | Y | 지자체 번호. 봉투와 같음 |
| centerId | string | Y | 센터 번호 |
| planId | string | Y | 계획 번호. AI가 준 값. 40자 이하 |
| baseAt | string | Y | 이 계획을 받은 회차의 예측 기준 시각 |
| policySeq | integer | Y | 정책 순번. 1 이상 |
| policyId | string | Y | 정책 번호. 40자 이하 |
| policyModelVersion | string | Y | 정책 모델 버전. 40자 이하 |
| validFrom | string | Y | 재고 기준 적용 구간의 시작(포함). AI가 준 2시간 구간의 시작(경계 시각). 이벤트는 그보다 조금 늦게 나감 |
| validUntil | string | Y | 적용 구간의 끝(제외). 2시간(안). 복구로 받은 계획은 받은 시각부터 다음 정기 경계까지라 더 짧음(F-PRD-05 E5) |
| initialTargetUntil | string | Y | 초기 트럭 목표의 유효 시각. 다음 10분(안) 경계. 초기 방향·목표는 받은 때부터 이 시각 전까지만 씀 |
| stations | object[] | Y | 재고 기준이 있는 대여소 전부. 대여소마다 한 번 |
| stations[].stationId | string | Y | 대여소 번호 |
| stations[].applyType | string | Y | FORECAST_POLICY 예측과 정책, FORECAST_ONLY 예측만('정책 미적용' 표시) |
| stations[].minStock | integer | Y | 최소 재고. `0 ≤ 최소 ≤ 적정 ≤ 최대 ≤ 거치대 수` |
| stations[].optimalStock | integer | Y | 적정 재고 |
| stations[].maxStock | integer | Y | 최대 재고 |
| stations[].direction | string | N | 초기 방향. DEPLOY 배치, COLLECT 수거, NONE 없음. 정책 미적용이거나 초기 목표가 누락되면 null |
| stations[].truckTargetStock | integer | N | 초기 트럭 목표 재고. 배치는 최소~적정, 수거는 적정~최대. 방향이 NONE이거나 null이면 null |
| stations[].recommendedQty | integer | N | 권장 수량. 0 이상. 방향이 NONE이거나 null이면 null |

- 재고 기준이 범위를 벗어난 대여소, 미지원 대여소, 응답에 없는 대여소는 `stations`에 넣지 않습니다(누락). 재고 기준은 맞고 초기 목표만 범위를 벗어난 대여소는 `direction`을 null로 담습니다. 누락과 null을 `NONE`으로 바꿔 보내지 않습니다(D-PRD-17). field-ops는 누락·null을 작업 취소의 근거로 쓰지 않고 기존 규칙으로 판단합니다
- AI 적용 범위가 예측만인 센터는 모든 대여소가 `FORECAST_ONLY`이고 방향·목표가 없습니다
- 전체 계획 회차에 '현황 없음'이던 센터도 AI가 트럭 정책을 보류해 모든 대여소가 `FORECAST_ONLY`로 갑니다. 이 센터는 현황을 다시 받은 첫 회차에 전체 계획을 다시 요청해 EV-PRD-02를 한 번 더 보냅니다(F-PRD-05 E8, D-PRD-21)
- 순서: 메시지 키가 센터 번호라 같은 센터의 계획과 목표가 한 파티션에 모이지만, 회차마다 따로 저장하므로 도착 순서는 보장하지 않습니다(공통 규격 4.3의 7번). field-ops는 센터마다 더 큰 `policySeq`만 반영하고, 지금 유효한 계획 번호와 다른 목표는 반영하지 않습니다(FieldOps F-FOP-09 E1). 놓친 계획은 prediction이 다시 보내지 않고 field-ops가 API-PRD-07로 한 번 받아 갑니다(D-PRD-14)

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1632302",
  "eventType": "EV-PRD-02",
  "schemaVersion": 1,
  "occurredAt": "2026-12-19T08:00:19+09:00",
  "tenantId": "001",
  "payload": {
    "tenantId": "001",
    "centerId": "0193d4e7-1da0-7fa4-a501-f4c7b1632051",
    "planId": "plan-20261219-0800",
    "baseAt": "2026-12-19T08:00:00+09:00",
    "policySeq": 1249,
    "policyId": "policy-20261219-0800",
    "policyModelVersion": "rl-2026-12-15",
    "validFrom": "2026-12-19T08:00:00+09:00",
    "validUntil": "2026-12-19T10:00:00+09:00",
    "initialTargetUntil": "2026-12-19T08:10:00+09:00",
    "stations": [
      {"stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001", "applyType": "FORECAST_POLICY", "minStock": 5, "optimalStock": 10, "maxStock": 18, "direction": "DEPLOY", "truckTargetStock": 8, "recommendedQty": 5},
      {"stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632002", "applyType": "FORECAST_POLICY", "minStock": 4, "optimalStock": 8, "maxStock": 15, "direction": "NONE", "truckTargetStock": null, "recommendedQty": null},
      {"stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632003", "applyType": "FORECAST_ONLY", "minStock": 3, "optimalStock": 6, "maxStock": 12, "direction": null, "truckTargetStock": null, "recommendedQty": null}
    ]
  }
}
```

<a id="ev-prd-03" name="ev-prd-03"></a>

### 4.3 EV-PRD-03 재배치 전체 목표

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `{tenantId}.prediction.truck-targets` | centerId | 1 | F-PRD-05 예측 갱신 6단계. 전체 목표 응답마다 센터 한 건. 정책 적용 대여소가 없는 센터, '현황 없음'이라 AI가 트럭 정책을 보류한 센터(E8), 응답에 없는 센터(E7), 계획 번호가 지금 유효한 계획과 다른 센터(E6)에는 보내지 않음 | field-ops(F-FOP-09) |

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| tenantId | string | Y | 지자체 번호. 봉투와 같음 |
| centerId | string | Y | 센터 번호 |
| planId | string | Y | 이 목표가 속한 계획 번호. 지금 유효한 계획과 같음 |
| baseAt | string | Y | 예측 기준 시각 |
| policySeq | integer | Y | 정책 순번. 1 이상 |
| policyId | string | Y | 정책 번호. 40자 이하 |
| policyModelVersion | string | Y | 정책 모델 버전. 40자 이하 |
| validFrom | string | Y | 유효 구간의 시작(포함). prediction이 이 회차의 결과를 저장한 시각(D-PRD-19) |
| validUntil | string | Y | 유효 구간의 끝(제외). 다음 10분(안) 경계 |
| stations | object[] | Y | 정책 적용 대여소 전체. 직전 회차와 같아도 매번 전부. 대여소마다 한 번 |
| stations[].stationId | string | Y | 대여소 번호 |
| stations[].direction | string | Y | DEPLOY 배치, COLLECT 수거, NONE 없음 |
| stations[].truckTargetStock | integer | N | 트럭 목표 재고. 재고 기준의 범위 안. 방향이 NONE이면 null |

- 권장 수량과 작업 번호는 담지 않습니다. 응답에서 빠졌거나 중복·범위 오류인 대여소는 `NONE`으로 채우지 않고 뺀 채로 보냅니다('없음'과 누락은 다름, R-PRD-05). 정책 미적용 대여소는 담지 않습니다
- 순서: field-ops는 센터마다 더 큰 `policySeq`이고 `planId`가 지금 유효한 계획과 같을 때만 반영합니다. 한 회차가 빠져도 다음 회차 하나로 따라잡으므로 prediction은 빠진 회차를 다시 보내지 않습니다

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1632303",
  "eventType": "EV-PRD-03",
  "schemaVersion": 1,
  "occurredAt": "2026-12-19T08:10:21+09:00",
  "tenantId": "001",
  "payload": {
    "tenantId": "001",
    "centerId": "0193d4e7-1da0-7fa4-a501-f4c7b1632051",
    "planId": "plan-20261219-0800",
    "baseAt": "2026-12-19T08:10:00+09:00",
    "policySeq": 1250,
    "policyId": "policy-20261219-0810",
    "policyModelVersion": "rl-2026-12-15",
    "validFrom": "2026-12-19T08:10:21+09:00",
    "validUntil": "2026-12-19T08:20:00+09:00",
    "stations": [
      {"stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001", "direction": "DEPLOY", "truckTargetStock": 9},
      {"stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632004", "direction": "NONE", "truckTargetStock": null}
    ]
  }
}
```

<a id="ev-com-01" name="ev-com-01"></a>

### 4.4 EV-COM-01 운영 경보 요청

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `{tenantId}.prediction.ops-alert-requested` | causeId | 1 | F-PRD-05 예측 갱신 E2(지자체 예측 상태가 중단이 될 때)와 6단계(중단에서 최신으로 돌아올 때). 각각 한 번 | notification(ROOT 운영 채널) |

항목은 공통 설계 10.3의 여덟 가지이고 이름은 [Bike API 명세서 4.4](../bike/Bike_API명세서.md#ev-com-01)와 같게 맞췄습니다.

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| alertType | string | Y | PRD_REFRESH_STOPPED 예측 갱신 중단, PRD_REFRESH_RECOVERED 예측 갱신 복구 |
| target | string | Y | ROOT 고정 |
| occurredAt | string | Y | 상태가 바뀐 시각 |
| validUntil | string | Y | 발송 유효 시각. 상태가 바뀐 시각에서 24시간(안) 뒤. 재전송으로 늘리지 않음 |
| priority | string | Y | 급한 정도. PRD_REFRESH_STOPPED는 URGENT 즉시, PRD_REFRESH_RECOVERED는 NORMAL 보통 |
| causeId | string | Y | 원인 번호. 상태 전환 한 번에 하나 만든 UUIDv7 |
| businessId | string | Y | 상태를 바꾼 회차의 예측 기준 시각(ISO 8601 문자열). `refresh_run`의 키 |
| params | object | Y | 문구에 필요한 값 |
| params.tenantId | string | Y | 지자체 번호. 봉투와 같음 |
| params.lastSuccessBaseAt | string | Y | 중단이면 마지막으로 성공한 예측 기준 시각, 복구면 이번에 성공한 예측 기준 시각 |

- 한 번만: `prediction_state`를 중단으로 바꾼 갱신과 중단에서 최신으로 돌린 갱신의 바뀐 행이 1일 때만 같은 트랜잭션에서 넣습니다(ERD 3.7). 지연, 첫 성공 전의 실패, AI 적용 범위 미지원은 경보를 내지 않습니다(R-PRD-06)

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1632304",
  "eventType": "EV-COM-01",
  "schemaVersion": 1,
  "occurredAt": "2026-12-19T08:31:05+09:00",
  "tenantId": "001",
  "payload": {
    "alertType": "PRD_REFRESH_STOPPED",
    "target": "ROOT",
    "occurredAt": "2026-12-19T08:31:05+09:00",
    "validUntil": "2026-12-20T08:31:05+09:00",
    "priority": "URGENT",
    "causeId": "0193d4e7-1da0-7fa4-a501-f4c7b1632305",
    "businessId": "2026-12-19T08:30:00+09:00",
    "params": {
      "tenantId": "001",
      "lastSuccessBaseAt": "2026-12-19T08:00:00+09:00"
    }
  }
}
```

## 5. 받는 이벤트

컨슈머 그룹은 `prediction-{지자체 번호}`(예: `prediction-001`)입니다. payload는 보내는 서비스의 명세서가 정합니다. rental, field-ops, station, tenant의 필드는 네 API 명세서의 이름입니다. `processed_event`는 쓰지 않고 업무 번호와 차수·버전으로 중복과 순서를 가립니다(ERD 5장). 자기 지자체가 아닌 이벤트는 저장 전에 버립니다.

| 이벤트·원본 링크 | 발행 서비스 | 사용하는 필드 | 중복·순서 판정 | 처리 기능·누락 복구 |
|---|---|---|---|---|
| [EV-RNT-05 대여소별 재고 변경](../rental/Rent_API명세서.md#ev-rnt-05) · `{tenantId}.rental.station-stock-changed` | 지역 rental | `stationId`, `availableCount`(→ `stock_count`), `stockSeq`, `changedAt`, `isResend` | 같은 대여소의 같은 `stockSeq`는 이력에 한 번만 남김(`pk_stock_history`). 최신 재고는 `stockSeq`가 더 클 때만 바꿈. 늦게 온 작은 차수는 이력에만 남김. `isResend`가 참이면 같은 차수라도 받은 수량으로 맞춤. 새 이벤트 번호로 오므로 이벤트 번호로 거르지 않음(Rent D-RNT-155) | F-PRD-03 재고·이용 기록 남기기 1단계. 대여소 사본에 없는 대여소도 기록은 남김(E1). 누락은 rental이 1시간(안)마다 다시 세어 보내는 것으로 채움(Rent F-RNT-30 대여소별 재고 다시 보내기) |
| [EV-RNT-01 대여 확정](../rental/Rent_API명세서.md#ev-rnt-01) · `{tenantId}.rental.rent-confirmed` | 지역 rental | `rentalId`, `rentStationId`(→ `station_id`), `startedAt`(→ `occurred_at`) | 같은 대여 번호의 대여 기록은 한 번만(`pk_usage_event`의 `RENT`). 건마다 독립이라 순서와 무관 | F-PRD-03 재고·이용 기록 남기기 2단계. 따로 복구하지 않고 Kafka 재전달에 맡김 |
| [EV-RNT-03 대여 종료](../rental/Rent_API명세서.md#ev-rnt-03) · `{tenantId}.rental.ride-ended` | 지역 rental | `rentalId`, `endReason`, `returnStationId`(→ `station_id`), `endedAt`(→ `occurred_at`), `isCorrection` | 같은 `rentalId`의 반납 기록은 한 번만(`pk_usage_event`의 `RETURN`). `endReason`이 `RETURNED`가 아니거나(`ADMIN_RETURN`, `THEFT_CONVERTED`, `THEFT_REPORTED`, `ADMIN_CLOSED`) `isCorrection`이 참이면 세지 않음 | F-PRD-03 재고·이용 기록 남기기 3단계. 따로 복구하지 않고 Kafka 재전달에 맡김 |
| [EV-FOP-01 재배치 작업 완료](../field-ops/FieldOps_API명세서.md#ev-fop-01) · `{tenantId}.field-ops.relocation-completed` | 지역 field-ops | `visitId`, `stationId`, `completedAt`, `deployedQty`, `collectedQty` | 같은 `visitId`는 한 번만(`pk_relocation_done`). 건마다 독립이라 순서와 무관 | F-PRD-03 재고·이용 기록 남기기 4단계. AI 입력에는 쓰지 않고 예측 오차의 트럭 재배치 순재고 변화량에만 씀(D-PRD-24). 따로 복구하지 않고 Kafka 재전달에 맡김 |
| [EV-STN-01 대여소 변경](../station/Station_API명세서.md#ev-stn-01) | 지역 station | `tenantId`, `stationId`, `stationVersion`, `latitude`, `longitude`, `rackCount`, `status`, `stationName`(→ `station_name`), `changedAt`(→ `changed_at`). 다시 보낸 이벤트에도 처음의 이름과 시각이 그대로 옴 | 보통 토픽(`{tenantId}.station.station-changed`)과 대량 토픽(`…station-changed-bulk`)을 모두 구독. 대여소마다 더 큰 `stationVersion`만 반영하고 같거나 작으면 무시(F-PRD-04 E1) | F-PRD-04 예측 대상 사본 반영 1단계. 누락은 하루 한 번 F-PRD-07 대여소 사본 대조(API-STN-15·16) |
| [EV-TNT-02 지자체 상태 변경](../tenant/Tenant_API명세서.md#ev-tnt-02) · `central.tenant.status-changed` | 중앙 tenant | `tenantId`, `changeType`(`SCHEDULE`·`REPLACE`·`CANCEL`·`APPLY`), `changeNo`, `appliedNo`, `operationStatus`(→ `current_status`), `appliedAt`, `reservation.reservationNo`, `reservation.targetStatus`(→ `scheduled_status`), `reservation.effectiveAt`(→ `scheduled_at`) | 현재 상태는 `changeType`이 `APPLY`이고 `appliedNo`가 사본의 `applied_no`보다 클 때만, 예정은 `changeNo`가 사본의 `latest_change_no`보다 클 때만 따로 반영. 같거나 작으면 무시(F-PRD-04 E2). `eventId`가 달라도 같음. `reservation`이 null이면 예정을 비움 | F-PRD-04 예측 대상 사본 반영 2단계. 누락은 하루 한 번 F-PRD-07 대여소 사본 대조 4단계([API-TNT-29](../tenant/Tenant_API명세서.md#api-tnt-29)). tenant는 다시 보내지 않음 |

## 6. 오류 코드 전체

| 코드 | HTTP | 시민·호출자 안내 | API·예외 | 재시도 |
|---|---|---|---|---|
| PRD_INVALID_INPUT | 400 | 입력을 확인해 주세요. | API-PRD-01~07 입력 형식 · 공통 설계 6.3 | 입력을 고쳐 다시 |
| PRD_INVALID_PERIOD | 400 | 조회 시작이 끝보다 늦습니다. | API-PRD-05·06 F-PRD-02 E1 | 기간을 고쳐 다시 |
| PRD_FORBIDDEN | 403 | 이 조회를 쓸 권한이 없습니다. | API-PRD-02~06 R-PRD-04 · API-PRD-07 호출 서비스 확인 | 역할 확인. 다시 시도하지 않음 |
| PRD_TENANT_MISMATCH | 403 | 이 지자체를 조회할 수 없습니다. | API-PRD-01~04 F-PRD-01 E1 · API-PRD-05·06 지자체 확인 · API-PRD-07 F-PRD-06 E1 | 대상 지자체와 소속 확인. 다시 시도하지 않음 |
| PRD_SERVICE_UNAVAILABLE | 503 | 잠시 후 다시 확인해 주세요. | API-PRD-01~07 일시 장애(저장소 조회 실패) · 공통 규격 6장 | 잠시 뒤 다시. field-ops는 다음 10분 판단에서 |

### 오류 응답을 만들지 않는 예외

| 기능·예외 | 응답 또는 처리 |
|---|---|
| F-PRD-01 예측 현황 조회 3단계(예측 불가, 예측 대상 아님) | 200. `saturationLevel`이 UNAVAILABLE 또는 null, 관리자에게는 `unavailableReason`(API-PRD-01~04) |
| F-PRD-02 갱신 기록·예측 오차 조회(보존 기간 밖) | 200. 빈 목록·빈 집계(API-PRD-05·06) |
| F-PRD-06 계획 최신 상태 제공 2단계(계획 없음) | 200. `planStatus=NO_PLAN`과 `refreshStatus`(API-PRD-07) |
| F-PRD-03 재고·이용 기록 남기기 E1(사본에 없는 대여소) | 기록은 남기고 예측 대상에는 넣지 않음. EV-STN-01이 오면 대상이 됨 |
| F-PRD-04 예측 대상 사본 반영 E1·E2(반영한 버전·번호 이하) | 무시. 조건을 건 갱신의 바뀐 행이 0 |
| F-PRD-05 예측 갱신 E1(예측 API 무응답·오류·형식 오류) | 같은 요청 번호로 한 번 다시 시도. 또 실패하면 회차를 FAILED(`API_TIMEOUT`·`API_ERROR`·`BAD_RESPONSE`)로 남기고 지연. 이벤트 없음. API-PRD-05의 `status`·`reason`으로 보임 |
| F-PRD-05 예측 갱신 E2(갱신 중단 기준 지남) | 중단으로 두고 EV-COM-01(`PRD_REFRESH_STOPPED`) 한 번 |
| F-PRD-05 예측 갱신 E3(다른 pod가 이미 잡음, 앞 회차가 안 끝남) | 이미 잡힌 회차면 이번 실행을 끝냄. 끝나지 않은 앞 회차는 FAILED(`ABANDONED`)로 닫고 이번 회차는 진행. 닫힌 회차의 늦은 응답은 저장·발행하지 않음(D-PRD-18, 12/19 변경) |
| F-PRD-05 예측 갱신 E4(예측 대상 대여소 없음) | 예측 API를 부르지 않고 SUCCEEDED(`NO_TARGET_STATION`). 이벤트 없음 |
| F-PRD-05 예측 갱신 E5(2시간 경계에 전체 계획을 받지 못함) | 다음 회차에 전체 계획을 다시 요청. 받으면 EV-PRD-02의 `validUntil`은 다음 정기 경계. 그동안 API-PRD-07은 NO_PLAN |
| F-PRD-05 예측 갱신 E6(트럭 목표의 계획 번호 불일치) | 그 센터의 EV-PRD-03을 보내지 않고 누락(`PLAN_MISMATCH`)으로 남김. 다음 회차에 지자체 전체를 전체 계획으로 다시 요청. 회차는 `isPartial=true` |
| F-PRD-05 예측 갱신 E7(응답에 없는 센터·대여소) | 센터가 없으면 그 센터의 이벤트 없음. 대여소가 없으면 `stations`에서 뺌. 마일리지 정책에 없으면 EV-PRD-01에 `false`·0으로 담음. 회차는 `isPartial=true` |
| F-PRD-05 예측 갱신 E8('현황 없음'으로 보낸 센터) | 회차는 SUCCEEDED. 그 센터를 `refresh_omission`에 `NO_OPS`·`STALE_OPS`로 남기고 `noOpsCenterCount`에 셈. 그 센터의 대여소는 EV-PRD-01에 `false`·0, EV-PRD-02에는 `FORECAST_ONLY`, EV-PRD-03은 보내지 않음. 전체 계획 회차였으면 현황을 다시 받은 첫 회차에 전체 계획을 다시 요청 |
| F-PRD-05 예측 갱신 1단계(지자체 상태가 대상 아님) | 회차를 SKIPPED(`TENANT_NOT_TARGET`)로 남김. 이벤트 없음 |
| F-PRD-07 대여소 사본 대조 E1(station 무응답) | 지금 사본을 그대로 쓰고 1시간(안) 뒤 다시. `copy_sync_run`에 FAILED |
| F-PRD-08 AI팀 자료 내보내기 E1(객체 보관처에 올리지 못함) | `export_run`에 FAILED. 다음 날 실행 때 최근 7일(안) 안의 실패한 날짜를 다시 만듦. 예측 갱신과 조회에는 영향 없음 |
| F-PRD-08 AI팀 자료 내보내기 E2(대상 날짜에 예측값 없음), 3단계(대여소 사본 변경 없음) | 머리줄만 있는 파일을 올리고 SUCCEEDED. 대여소 기준정보 파일은 만들지 않고 NO_CHANGE |
| Gateway의 거절 | 지자체 번호 누락·형식 오류 400, 없는 지자체 404 `GWY_TENANT_NOT_FOUND`, 철거된 지역 410 `GWY_TENANT_REMOVED`(Gateway D-GWY-14), 로그인 401, 역할 403, 요청 한도 429. 코드의 원본은 Gateway |

## 7. 미정

| 질문 | 영향받는 API·이벤트 | 협의 대상 | 확정 시점 |
|---|---|---|---|
| AI·FieldOps 연동 설계서 v2.4의 요청·응답 JSON 예시·필드 타입·결측 처리 기준과의 대조. 원문이 저장소에 없어 3.3의 항목 이름은 v2.3과 12/19 답변에 나온 것만 반영함. `operationsAvailable`과 수동 회수 중 차량 수의 항목 이름, 응답의 유효 구간 시작 값을 쓰지 않는 것(D-PRD-19)을 함께 확인 | 3.3, EV-PRD-01·02·03 | AI팀 | 설계서 v2.4를 받을 때 |
| 120분 예측값이 모든 회차에 오는지. 지금은 전체 계획 회차에만 온다고 봄(안) | 3.3, 3.4의 `horizonMinutes`, API-PRD-02·06 | AI팀 | 설계서 v2.4를 받을 때 |
| 내보내는 파일의 S3 버킷·경로·권한·보관 기간·세부 주기, 파일 이름 규칙과 값 표기(안) | 3.4 | 인프라팀, AI팀 | 내보내기 구현 전 |
| 예측 API 서버의 주소와 지역 prediction에서 가는 경로 | 3.3 | AI팀, 인프라팀 | 인프라 협의 뒤 |
| 계획 번호·정책 번호·모델 버전의 형식과 길이. prediction ERD는 40자, field-ops ERD는 계획 번호·정책 번호를 80자로 잡음 | EV-PRD-01·02·03, API-PRD-07 | AI팀, 규성(field-ops·mileage) | AI팀 API 입출력 명세가 나올 때 |
| EV-PRD-02의 `initialTargetUntil`. prediction ERD는 항상 값이 있고 field-ops ERD는 정책 미적용뿐인 센터에서 비울 수 있게 함. 예측만인 센터에 AI가 이 값을 주는지 | EV-PRD-02 | AI팀, 규성(field-ops) | AI팀 API 입출력 명세가 나올 때 |
| 시민 지도 조회의 대여소 200곳(안) 상한과 조회 전용 POST. 앱이 station 지도 조회 결과를 나눠 보내야 함 | API-PRD-01 | 앱, 환우(station) | 지도 연동 시험 전 |
| EV-PRD-01의 크기. 대여소 2,700곳이면 한 건이 수백 KB라 토픽의 최대 메시지 크기를 확인해야 함 | EV-PRD-01·02 | 인프라팀 | 부하 측정 전 |
| 운영 경보의 발송 유효 시각 24시간(안). 종류 코드와 항목 이름은 notification이 그대로 읽음(Notification API 명세서 5.4) | EV-COM-01 | 규성, 한일(notification) | 장애 시험 전 |
