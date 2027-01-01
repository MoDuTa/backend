# 예측(prediction) 서비스 API 명세서

> [공통 규격](../공통_API·DB규격.md) 1~6장과 8장을 적용합니다. 외부 API 6개 · 내부 API 1개 · 보내는 이벤트 4개 · 받는 이벤트 6개

- 담당 · 최규성 · 작성일 2026-12-19 · 초안
- 기준 · [예측 기능명세서](./Prediction_기능명세서.md) 0.6·부록 B.4 / [예측 ERD](./Prediction_ERD.md) · [SQL](./Prediction_ERD.sql) · F-PRD-01~08, D-PRD-01~45. AI팀의 [분리 API 연동 명세](https://github.com/MoDuTa/ai-backend/blob/4a7a2857e60a5380ebdbee9ba1686e8cc861aaba/docs/inference/prediction-v2.md)(12/31)와 AI팀 답변(12/19 빈 값·내보내기 파일, 12/24·12/28 적용 시각·인증·담당 센터·공개 자료 번호, 12/30 입력 시각·보류 처리)을 반영했습니다
- 경로 · 외부 `/prediction/...`, `/admin/prediction/...`, `/central/prediction/...`, `/ops/prediction/...`, 내부 `/internal/prediction/...`. Gateway가 `/api`를 뗀 뒤의 경로입니다. 지역 서비스라 모든 요청은 대상 지자체 번호(`X-Tenant-ID`)로 그 지역의 prediction에 옵니다
- 이 문서에서 정한 구현 기준 · 경로와 필드 이름, 시민 지도 조회를 조회 전용 POST로 받는 것과 대여소 200곳(안) 상한, 관리자 조회의 커서 페이지와 크기, 포화도 단계·예측 불가 사유·계획 상태의 영문 코드, 조회 기간의 형식(시작 포함·끝 제외), 토픽 이름, 운영 경보의 종류 코드와 발송 유효 시각 24시간(안), EV-PRD-01에서 정책 순번을 회차 단위 한 값으로 담는 것과 보류 표시의 이름(`isHeld`), API별 예측 상태와 호출 기록의 모양(`refreshStates`, `calls`), 운영 경보의 문구 값 `apis`, AI팀에 내보내는 두 파일의 값 표기(3.4). "(안)"은 기능명세서와 같은 뜻입니다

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
| F-PRD-05 예측 갱신 | 스케줄. 10분(안) 경계마다, 경계 2분 30초(안) 전에 시작하고 결과는 경계 시각에 저장(D-PRD-19). 08:30 회차는 08:27:30에 시작하고 08:28:05(안)에 예측 API 셋을 함께 부름. 08:28:00까지 보낸 재고·이용 이벤트를 다 처리하지 못했으면 20초(안)까지 기다림(D-PRD-43) | `refresh_run`에 예측 기준 시각을 먼저 넣은 pod만 field-ops와 예측 API를 부릅니다. 같은 트랜잭션에서 API별 호출 줄(`refresh_call`) 셋을 '진행 중'으로 넣습니다. 결과 저장과 이벤트 기록은 그 호출의 '진행 중'인 줄을 끝낸 쪽만 같은 트랜잭션에서 합니다. 세 호출이 모두 끝나면 회차를 닫고, 닫은 쪽만 운영 경보를 보냅니다. 스케줄은 ShedLock으로 한 pod만 실행하고, 이 규칙은 잠금이 풀린 뒤 다시 돌 때를 위해 둡니다(D-PRD-18·39). 경계 시각을 기다리는 동안에는 트랜잭션과 DB 연결을 잡지 않고, 잠금의 최대 시간은 다음 회차가 시작하기 전에 풀리게 둡니다. 7단계의 예측 오차는 재고·이용 이벤트를 다 처리한 회차에만 계산하고(D-PRD-44) `forecast_error`의 PK로 한 번만 남습니다 |
| F-PRD-07 대여소 사본 대조 | 스케줄. 하루 1회 02:00(안)부터 지자체별로 시각을 나눔. 1분마다 때가 됐는지 봄. 시작 시각의 설정 키는 `moduta.prediction.copy-sync.start-time`이고 지자체 번호를 60으로 나눈 나머지만큼 분을 늦춤. 끝내지 못하면 1시간(안) 뒤 다시(E1~E4). 보존 기간이 지난 행 지우기를 같은 때에 얹음(ERD 6장) | `copy_sync_run`에 `(sync_date, attempt_no)`를 먼저 넣은 pod만 station·tenant를 부릅니다. 반영은 버전 조건을 건 갱신이라 두 번 돌아도 결과가 같습니다. ShedLock은 1분마다 보는 주기에 맞춰 최소 30초, 최대 54초로 둡니다. 대조가 이보다 길어도 `copy_sync_run`이 겹치지 않게 합니다 |
| F-PRD-08 AI팀 자료 내보내기 | 스케줄. 하루 1회 03:00(안). 대여소 기준정보 파일을 먼저 만들고 03:50(안)까지만 올림. 예측 오차 자료가 실패했거나 실행하지 못해 기록이 없는 날짜는 다음 실행 때 최근 7일(안) 안의 것을 함께 만듦. 설정 키는 시작 시각 `moduta.prediction.export-cron`, 올리기 마감 `moduta.prediction.export.deadline`(`HH:mm`, 한국 시각), 버킷 이름 `moduta.prediction.export.bucket` | `export_run`에 `(export_type, target_date)`를 먼저 넣은 pod만 그 자료·날짜를 만듭니다. 예측 오차 자료는 이번 대상 날짜를 먼저 넣은 pod만 지난 날짜도 만듭니다. 파일 이름이 지자체 번호와 날짜로 정해지고 덮어쓰므로 두 번 만들어도 같은 이름의 파일 하나만 남습니다(3.4, D-PRD-23) |

### 1.2 요청과 응답의 공통 기준

- 시민 지도 조회(API-PRD-01)는 로그인 없이 씁니다. 나머지 외부 API는 Bearer 토큰과 대상 지자체 번호를 보내고, [Gateway](../gateway/Gateway_기능명세서.md)가 세션과 역할을 확인한 뒤 `X-Tenant-ID`, `X-User-ID`, `X-User-Role`, `X-User-Tenant-ID`, `X-Session-ID`, `X-Request-ID`를 붙여 그 지역의 prediction에 전달합니다(공통 규격 2.2). 아래 요청 표에는 prediction이 검사하는 헤더만 적었습니다
- prediction은 `X-Tenant-ID`가 자기 배포의 지자체 번호인지, 지자체 관리자는 `X-User-Tenant-ID`가 `X-Tenant-ID`와 같은지 다시 확인합니다(R-PRD-04, 공통 설계 6.2)
- 대여소 번호는 station이 발급한 `{지자체 번호}-{UUIDv7}` 40자, 센터 번호는 bike가 발급한 정비센터 번호(UUIDv7 36자), 요청 번호는 prediction이 API마다 발급한 UUIDv7입니다. 계획 번호, 묶음 버전, 정책 이름, 모델 버전은 AI가 주는 40자 이하 문자열입니다(12/28 AI팀 합의). 40자를 넘으면 형식 오류로 봅니다(F-PRD-05 E1)
- 시각은 ISO 8601 한국 시간대 표기, 정책 순번은 JSON 정수, 재고·수량·금액(P)은 JSON 정수입니다. 예측값과 예측 오차는 소수점이 있는 JSON 숫자이고 받은 대로 소수 넷째 자리까지 돌려줍니다. 구간은 모두 시작 포함·끝 제외입니다
- 응답 표의 NULL Y는 값이 `null`로 올 수 있다는 뜻입니다. 목록의 커서는 서버가 준 문자열을 그대로 다시 보내고, 조건이나 크기를 바꾸면 첫 페이지부터 봅니다
- 모든 조회는 저장한 값만 읽고 AI팀 예측 API를 부르지 않습니다(NF-PRD-02·03). 예측 API가 멈춰도 응답합니다
- 6장의 공통 오류(`PRD_INVALID_INPUT`, `PRD_SERVICE_UNAVAILABLE`)는 API별 오류 표에 더해 적용합니다

## 2. 외부 API

<a id="api-prd-01" name="api-prd-01"></a>

### 2.1 API-PRD-01 지도용 포화도 조회

- POST `/prediction/saturation-queries` · F-PRD-01 예측 현황 조회 · D-PRD-03, D-PRD-08
- 로그인 없이 씁니다. 앱이 station 지도 조회가 돌려준 대여소 번호를 보내고, 대여소별 포화도 단계와 마지막 갱신 시각만 받습니다(R-PRD-02·03). 번호가 길어 조회 전용 POST로 받고 한 번에 200곳(안)까지입니다. 값을 바꾸지 않으므로 멱등 키가 없습니다. 공개 조회의 IP 한도는 WAF가 맡습니다(Gateway D-GWY-13)
- 지자체 예측 상태, 재고 기준, 트럭 작업안, 마일리지 정책은 주지 않습니다(D-PRD-08). 트럭 API가 지연·중단이어도 마지막으로 저장한 기준 시각을 그대로 줍니다. 수요 예측이나 마일리지만 실패한 것은 이 응답에 영향이 없습니다

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Tenant-ID | string | Y | 대상 지자체 번호 | 3자리, 이 prediction의 지자체 |
| body | stationIds | string[] | Y | 포화도 단계를 볼 대여소 번호 | 1~200개(안), 각 40자 이하. 중복은 하나로 봄 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.baseAt | string | Y | 재고 기준이나 트럭 목표를 마지막으로 저장한 회차의 예측 기준 시각. 트럭 목표가 모두 보류돼도 재고 기준을 저장했으면 바뀜(D-PRD-42). 저장한 적이 없으면 null |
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

- GET `/admin/prediction/stations` · F-PRD-01 예측 현황 조회 · D-PRD-03, D-PRD-16, D-PRD-41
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
| 200 | data.baseAt | string | Y | 재고 기준이나 트럭 목표를 마지막으로 저장한 회차의 예측 기준 시각(API-PRD-01과 같음) |
| 200 | data.refreshStates | object[] | N | 예측 API별 지자체 예측 상태. 항상 셋이고 FORECAST, MILEAGE, TRUCK 순서(D-PRD-39) |
| 200 | data.refreshStates[].apiType | string | N | FORECAST 수요 예측, MILEAGE 마일리지, TRUCK 트럭 |
| 200 | data.refreshStates[].refreshStatus | string | Y | FRESH 최신, DELAYED 지연, STOPPED 중단. 첫 성공 전이면 null |
| 200 | data.refreshStates[].lastSuccessBaseAt | string | Y | 그 API가 마지막으로 성공한 회차의 예측 기준 시각. 첫 성공 전이면 null |
| 200 | data.refreshStates[].statusChangedAt | string | Y | 그 API의 예측 상태가 마지막으로 바뀐 시각 |
| 200 | data.stations | object[] | N | 대여소 목록. 대여소 번호 오름차순 |
| 200 | data.stations[].stationId | string | N | 대여소 번호 |
| 200 | data.stations[].isTarget | boolean | N | 예측 대상 대여소인지. false면 아래 값이 모두 null |
| 200 | data.stations[].saturationLevel | string | Y | SATURATED, NORMAL, SHORTAGE, UNAVAILABLE(API-PRD-01과 같음) |
| 200 | data.stations[].unavailableReason | string | Y | 예측 불가 사유. NO_VALID_STANDARD 지금 유효한 재고 기준이 없음(2시간 경계 회차의 트럭 호출이 끝나기 전에는, 회차를 아직 시작하지 못했어도 다음 10분(안) 경계까지 직전 재고 기준을 써서 이 사유가 나오지 않음, D-PRD-26), NOT_IN_STANDARD 다른 대여소의 재고 기준은 있는데 이 대여소의 것이 없음(AI가 보류했거나 검증에서 버렸거나 담당 센터를 모름), NO_STOCK 재고 기록이 없음. 위에서부터 처음 맞는 것(R-PRD-03) |
| 200 | data.stations[].stockCount | integer | Y | 최신 재고(대여 가능 자전거 수) |
| 200 | data.stations[].stockChangedAt | string | Y | 최신 재고가 바뀐 시각 |
| 200 | data.stations[].centerId | string | Y | 담당 센터 번호(`station_copy.center_id`). 모르면 null(D-PRD-33) |
| 200 | data.stations[].planId | string | Y | 지금 유효한 계획 번호. 직전 재고 기준으로 포화도 단계만 정하는 동안(D-PRD-26)에는 아래 최소·적정·최대 재고와 적용 구간까지 모두 null |
| 200 | data.stations[].minStock | integer | Y | 최소 재고 |
| 200 | data.stations[].optimalStock | integer | Y | 적정 재고 |
| 200 | data.stations[].maxStock | integer | Y | 최대 재고 |
| 200 | data.stations[].standardValidFrom | string | Y | 재고 기준 적용 구간의 시작 |
| 200 | data.stations[].standardValidUntil | string | Y | 재고 기준 적용 구간의 끝 |
| 200 | data.stations[].direction | string | Y | 계획 최신 상태의 방향. DEPLOY 배치, COLLECT 수거, NONE 없음. 목표가 보류되거나 빠졌으면 null이고 사유는 `truckReason`. 이때 유효 구간은 담당 센터의 것을 그대로 줌. 유효 구간이 끝났으면 방향, 목표 재고, 유효 구간이 모두 null |
| 200 | data.stations[].truckTargetStock | integer | Y | 트럭 목표 재고. 방향이 NONE이거나 null이면 null |
| 200 | data.stations[].targetValidFrom | string | Y | 방향·목표 유효 구간의 시작. 예측 기준 시각이고, 응답이 그보다 늦었으면 결과를 저장한 시각(D-PRD-19). 전체 계획의 초기 목표면 응답이 늦었어도 계획 적용 구간의 시작(API-PRD-07과 같음) |
| 200 | data.stations[].targetValidUntil | string | Y | 방향·목표 유효 구간의 끝 |
| 200 | data.stations[].mileagePolicy | object | Y | 지금 시각을 담은 유효한 마일리지 정책. 없으면 null. 그 회차의 입력을 모은 뒤에 예측 대상이 된 대여소도 다음 회차까지 null |
| 200 | data.stations[].mileagePolicy.isHeld | boolean | N | 보류인지. AI가 보류했거나, 응답에 없거나, 담당 센터를 몰라 요청에서 뺀 대여소(D-PRD-41). true면 지급 여부와 금액이 null이고 사유는 `mileageReason`. 지급은 0P |
| 200 | data.stations[].mileagePolicy.isRentPaid | boolean | Y | 대여 지급 여부. false는 AI가 0P로 정한 것. 보류면 null |
| 200 | data.stations[].mileagePolicy.rentAmount | integer | Y | 대여 지급 금액(P) |
| 200 | data.stations[].mileagePolicy.isReturnPaid | boolean | Y | 반납 지급 여부 |
| 200 | data.stations[].mileagePolicy.returnAmount | integer | Y | 반납 지급 금액(P) |
| 200 | data.stations[].mileagePolicy.validFrom | string | N | 유효 구간의 시작(포함). 예측 기준 시각이고, 응답이 그보다 늦었으면 결과를 저장한 시각(D-PRD-19) |
| 200 | data.stations[].mileagePolicy.validUntil | string | N | 유효 구간의 끝(제외). 다음 10분(안) 경계. 경계 회차의 마일리지 호출이 실패했거나 응답이 늦으면 경계부터 새 결과를 저장할 때까지 유효한 정책이 없어 `mileagePolicy`가 null |
| 200 | data.stations[].forecastBaseAt | string | Y | 가장 최근 예측값의 예측 기준 시각 |
| 200 | data.stations[].forecasts | object[] | Y | 가장 최근 예측값. 30·60·120분 구간. 예측값이 한 번도 없었으면 빈 배열 |
| 200 | data.stations[].forecasts[].horizonMin | integer | N | 구간(분) |
| 200 | data.stations[].forecasts[].expectedRent | number | N | 기준 시각부터 구간 끝까지의 누적 예측 대여량 |
| 200 | data.stations[].forecasts[].expectedReturn | number | N | 누적 예측 반납량 |
| 200 | data.stations[].forecasts[].expectedStock | number | N | 구간 끝의 예측 재고. 음수일 수 있음 |
| 200 | data.stations[].forecastReason | string | Y | 수요 예측의 사유. 가장 최근에 끝난 수요 예측 호출에서 이 대여소가 보류됐거나 빠졌거나 대체 정책으로 정해졌을 때의 코드([3.3](#ai-forecast-api)의 사유 코드). 호출이 `NO_RESULT`로 실패했어도 대여소별 사유를 그대로 줌. 해당 없거나, 응답을 쓰지 못해 대여소별 사유가 없는 실패(`API_TIMEOUT` 등)면 null이고, 그 실패는 `refreshStates`와 API-PRD-05로 봄 |
| 200 | data.stations[].mileageReason | string | Y | 마일리지의 사유. `mileagePolicy`가 있으면 그 정책을 저장한 회차에서, 없으면 가장 최근에 끝난 마일리지 호출에서 고름. 다음 회차의 호출이 예측 기준 시각 전에 먼저 실패해도 지금 유효한 정책의 사유가 바뀌지 않음. 코드와 null의 뜻은 `forecastReason`과 같음 |
| 200 | data.stations[].truckReason | string | Y | 트럭의 사유. 그 센터에 지금 유효한 트럭 목표가 있으면 그 목표를 저장한 회차에서, 없으면 가장 최근에 끝난 트럭 호출에서 고름. 코드와 null의 뜻은 `forecastReason`과 같음. 센터 단위로 버린 경우에는 그 센터의 대여소에 모두 같은 코드. 사유가 둘 이상이면 더 넓게 버린 것부터 고름(센터 단위로 버림, 대여소를 빼거나 버림, AI의 보류, 대체 정책 순서) |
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
    "baseAt": "2026-12-19T08:10:00+09:00",
    "refreshStates": [
      {"apiType": "FORECAST", "refreshStatus": "FRESH", "lastSuccessBaseAt": "2026-12-19T08:10:00+09:00", "statusChangedAt": "2026-12-19T06:00:00+09:00"},
      {"apiType": "MILEAGE", "refreshStatus": "FRESH", "lastSuccessBaseAt": "2026-12-19T08:10:00+09:00", "statusChangedAt": "2026-12-19T06:00:00+09:00"},
      {"apiType": "TRUCK", "refreshStatus": "FRESH", "lastSuccessBaseAt": "2026-12-19T08:10:00+09:00", "statusChangedAt": "2026-12-19T06:00:00+09:00"}
    ],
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
        "minStock": 5,
        "optimalStock": 10,
        "maxStock": 18,
        "standardValidFrom": "2026-12-19T08:00:00+09:00",
        "standardValidUntil": "2026-12-19T10:00:00+09:00",
        "direction": "DEPLOY",
        "truckTargetStock": 9,
        "targetValidFrom": "2026-12-19T08:10:00+09:00",
        "targetValidUntil": "2026-12-19T08:20:00+09:00",
        "mileagePolicy": {
          "isHeld": false,
          "isRentPaid": false,
          "rentAmount": 0,
          "isReturnPaid": true,
          "returnAmount": 100,
          "validFrom": "2026-12-19T08:10:00+09:00",
          "validUntil": "2026-12-19T08:20:00+09:00"
        },
        "forecastBaseAt": "2026-12-19T08:10:00+09:00",
        "forecasts": [
          {"horizonMin": 30, "expectedRent": 4.25, "expectedReturn": 1.5, "expectedStock": 0.25},
          {"horizonMin": 60, "expectedRent": 8.1, "expectedReturn": 3.4, "expectedStock": -1.7},
          {"horizonMin": 120, "expectedRent": 14.6, "expectedReturn": 8.2, "expectedStock": -3.4}
        ],
        "forecastReason": null,
        "mileageReason": null,
        "truckReason": null
      }
    ]
  },
  "page": {"nextCursor": null, "size": 100}
}
```

<a id="api-prd-03" name="api-prd-03"></a>

### 2.3 API-PRD-03 관리자 재고·예측 현황 조회(중앙 관리자)

- GET `/central/prediction/stations` · F-PRD-01 예측 현황 조회 · D-PRD-03, D-PRD-16, D-PRD-41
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

트럭 호출만 실패해 지연이고(목표는 유효 시간이 끝나 비움), 이 대여소의 마일리지는 AI가 보류한 예입니다.

```json
{
  "data": {
    "baseAt": "2026-12-19T08:00:00+09:00",
    "refreshStates": [
      {"apiType": "FORECAST", "refreshStatus": "FRESH", "lastSuccessBaseAt": "2026-12-19T08:10:00+09:00", "statusChangedAt": "2026-12-19T06:00:00+09:00"},
      {"apiType": "MILEAGE", "refreshStatus": "FRESH", "lastSuccessBaseAt": "2026-12-19T08:10:00+09:00", "statusChangedAt": "2026-12-19T06:00:00+09:00"},
      {"apiType": "TRUCK", "refreshStatus": "DELAYED", "lastSuccessBaseAt": "2026-12-19T08:00:00+09:00", "statusChangedAt": "2026-12-19T08:09:32+09:00"}
    ],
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
        "minStock": 5,
        "optimalStock": 10,
        "maxStock": 18,
        "standardValidFrom": "2026-12-19T08:00:00+09:00",
        "standardValidUntil": "2026-12-19T10:00:00+09:00",
        "direction": null,
        "truckTargetStock": null,
        "targetValidFrom": null,
        "targetValidUntil": null,
        "mileagePolicy": {
          "isHeld": true,
          "isRentPaid": null,
          "rentAmount": null,
          "isReturnPaid": null,
          "returnAmount": null,
          "validFrom": "2026-12-19T08:10:00+09:00",
          "validUntil": "2026-12-19T08:20:00+09:00"
        },
        "forecastBaseAt": "2026-12-19T08:10:00+09:00",
        "forecasts": [
          {"horizonMin": 30, "expectedRent": 2.0, "expectedReturn": 2.5, "expectedStock": 7.5},
          {"horizonMin": 60, "expectedRent": 4.2, "expectedReturn": 4.0, "expectedStock": 6.8},
          {"horizonMin": 120, "expectedRent": 8.8, "expectedReturn": 8.1, "expectedStock": 6.3}
        ],
        "forecastReason": null,
        "mileageReason": "NO_MILEAGE_POLICY",
        "truckReason": null
      }
    ]
  },
  "page": {"nextCursor": "MDAxLTAxOTNkNGU3", "size": 1}
}
```

<a id="api-prd-04" name="api-prd-04"></a>

### 2.4 API-PRD-04 관리자 재고·예측 현황 조회(ROOT)

- GET `/ops/prediction/stations` · F-PRD-01 예측 현황 조회 · D-PRD-03, D-PRD-16, D-PRD-41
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
    "baseAt": "2026-12-19T08:10:00+09:00",
    "refreshStates": [
      {"apiType": "FORECAST", "refreshStatus": "FRESH", "lastSuccessBaseAt": "2026-12-19T08:10:00+09:00", "statusChangedAt": "2026-12-19T06:00:00+09:00"},
      {"apiType": "MILEAGE", "refreshStatus": "FRESH", "lastSuccessBaseAt": "2026-12-19T08:10:00+09:00", "statusChangedAt": "2026-12-19T06:00:00+09:00"},
      {"apiType": "TRUCK", "refreshStatus": "FRESH", "lastSuccessBaseAt": "2026-12-19T08:10:00+09:00", "statusChangedAt": "2026-12-19T06:00:00+09:00"}
    ],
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
        "minStock": null,
        "optimalStock": null,
        "maxStock": null,
        "standardValidFrom": null,
        "standardValidUntil": null,
        "direction": null,
        "truckTargetStock": null,
        "targetValidFrom": null,
        "targetValidUntil": null,
        "mileagePolicy": null,
        "forecastBaseAt": null,
        "forecasts": null,
        "forecastReason": null,
        "mileageReason": null,
        "truckReason": null
      }
    ]
  },
  "page": {"nextCursor": null, "size": 100}
}
```

<a id="api-prd-05" name="api-prd-05"></a>

### 2.5 API-PRD-05 갱신 기록 목록 조회

- GET `/ops/prediction/refresh-runs` · F-PRD-02 갱신 기록·예측 오차 조회 · D-PRD-18, D-PRD-29, D-PRD-39
- ROOT만 봅니다. 예측 기준 시각이 조회 기간 안인 회차를 최신순으로 나눠 줍니다. 회차마다 예측 API별 호출 셋을 함께 줍니다. 보존 기간(조회한 때부터 90일 전까지, 안) 밖의 회차는 아직 지우지 않았어도 주지 않습니다

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Tenant-ID | string | Y | 고른 지자체 번호 | 이 prediction의 지자체 |
| header | X-User-Role | string | Y | 역할 | ROOT |
| query | from | string | Y | 조회 기간의 시작(포함). 예측 기준 시각 기준 | ISO 8601. `to`보다 앞 |
| query | to | string | Y | 조회 기간의 끝(제외) | ISO 8601 |
| query | bundleVersion | string | N | 묶음 버전. 이 버전으로 부른 호출이 있는 회차만(D-PRD-29) | 40자 이하. 없으면 전체 |
| query | cursor | string | N | 다음 위치 | 직전 `page.nextCursor` 그대로 |
| query | size | integer | N | 페이지 크기 | 1~500(안), 기본 144(안, 하루치) |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data | object[] | N | 회차 목록. 예측 기준 시각 내림차순 |
| 200 | data[].baseAt | string | N | 예측 기준 시각 |
| 200 | data[].status | string | N | RUNNING 진행 중, FINISHED 끝남(세 호출이 모두 끝남), SKIPPED 건너뜀 |
| 200 | data[].reason | string | Y | 건너뛴 사유. TENANT_NOT_TARGET 지자체 상태가 대상이 아님. 그 밖에는 null |
| 200 | data[].inputStationCount | integer | N | 갱신 입력에 넣은 대여소 수 |
| 200 | data[].omittedStationCount | integer | N | 담당 센터를 몰라 입력에서 뺀 대여소 수(D-PRD-33) |
| 200 | data[].noOpsCenterCount | integer | N | '현황 없음'으로 보낸 센터 수. 이 센터들은 AI가 트럭 목표를 보류함(D-PRD-21) |
| 200 | data[].isUsageLagged | boolean | N | 이용 이벤트 소비가 밀려 모든 대여소의 이용 건수를 비워(null) 보낸 회차인지(D-PRD-27) |
| 200 | data[].startedAt | string | N | 회차를 잡은 시각. 예측 기준 시각 2분 30초(안) 전(D-PRD-19) |
| 200 | data[].finishedAt | string | Y | 세 호출이 모두 끝나 회차를 닫은 시각. 진행 중이면 null |
| 200 | data[].calls | object[] | N | 예측 API별 호출. FORECAST, MILEAGE, TRUCK 순서로 셋. 건너뛴 회차는 빈 배열 |
| 200 | data[].calls[].apiType | string | N | FORECAST 수요 예측, MILEAGE 마일리지, TRUCK 트럭 |
| 200 | data[].calls[].status | string | N | RUNNING 진행 중, SUCCEEDED 성공, FAILED 실패 |
| 200 | data[].calls[].reason | string | Y | 실패 사유. API_TIMEOUT, API_ERROR, BAD_RESPONSE(형식이 맞지 않거나 요청과 다른 값을 돌려줌), NO_RESULT(200이지만 적용할 결과가 하나도 없음. 모두 보류됐거나 검증에서 버림), ABANDONED(끝나지 않은 채 다음 회차가 닫았거나 적용 구간이 끝난 뒤에 응답을 받음), NO_CENTER(담당 센터를 모르는 대여소를 빼니 남은 대여소가 없어 부르지 않음), NO_BUNDLE(묶음 버전을 받지 못해 부르지 않음), STOCK_LAGGED(재고 이벤트가 밀렸거나 밀렸는지 확인하지 못해 부르지 않음, D-PRD-43). 성공인데 대상 대여소가 없어 부르지 않았으면 NO_TARGET_STATION |
| 200 | data[].calls[].requestId | string | Y | 요청 번호. 부르지 않은 호출은 null |
| 200 | data[].calls[].policySeq | integer | Y | 그 API의 정책 순번. API끼리 비교하지 않음 |
| 200 | data[].calls[].requestType | string | Y | 트럭의 요청 종류. FULL_PLAN 전체 계획, TRUCK_TARGETS 전체 목표. 다른 API는 null |
| 200 | data[].calls[].bundleVersion | string | Y | 요청에 담은 묶음 버전(D-PRD-40) |
| 200 | data[].calls[].attemptCount | integer | N | 부른 횟수. 2면 다시 시도함. 부르지 않았으면 0 |
| 200 | data[].calls[].responseMs | integer | Y | 마지막 시도의 응답 시간(밀리초) |
| 200 | data[].calls[].isPartial | boolean | N | 일부 센터나 대여소를 버리고 나머지만 저장·발행했는지. 보류는 세지 않음 |
| 200 | data[].calls[].resultStationCount | integer | N | 적용할 결과를 저장한 대여소 수. 트럭은 목표를 저장한 대여소 수 |
| 200 | data[].calls[].heldStationCount | integer | N | AI가 보류한 대여소 수 |
| 200 | data[].calls[].standardStationCount | integer | N | 재고 기준을 저장한 대여소 수. 트럭의 전체 계획만. NO_RESULT 실패인데 이 값이 0보다 크면 재고 기준만 저장한 회차(D-PRD-42) |
| 200 | data[].calls[].planStationCount | integer | N | 작업안(배치·수거)이 있는 대여소 수. 트럭만 |
| 200 | data[].calls[].payStationCount | integer | N | 지급 대상 대여소 수. 마일리지만 |
| 200 | data[].calls[].stateAfter | string | Y | 호출이 끝난 뒤 그 API의 예측 상태. FRESH, DELAYED, STOPPED. 첫 성공 전이면 null |
| 200 | data[].calls[].isStateChanged | boolean | N | 이 호출에서 그 API의 예측 상태가 바뀌었는지. 바뀐 시각은 `finishedAt` |
| 200 | data[].calls[].finishedAt | string | Y | 끝난 시각. 진행 중이면 null. 성공한 호출은 예측 기준 시각이거나 그 뒤이고, 실패한 호출은 예측 기준 시각보다 앞설 수 있음 |
| 200 | page.nextCursor | string | Y | 다음 위치. 더 없으면 null |
| 200 | page.size | integer | N | 이번 조회의 적용 크기 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | PRD_INVALID_PERIOD | 조회 시작이 끝보다 늦거나 같음 | F-PRD-02 E1 |
| 403 | PRD_FORBIDDEN | ROOT가 아님 | R-PRD-04 · 공통 설계 6.3 |
| 403 | PRD_TENANT_MISMATCH | `X-Tenant-ID`가 이 prediction의 지자체가 아님 | 공통 설계 6.2 |
| 400 | PRD_INVALID_INPUT | 기간·묶음 버전·커서·크기 형식 오류 | F-PRD-02 입력 · 공통 설계 6.3 |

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
      "status": "FINISHED",
      "reason": null,
      "inputStationCount": 2698,
      "omittedStationCount": 2,
      "noOpsCenterCount": 0,
      "isUsageLagged": false,
      "startedAt": "2026-12-19T08:07:30+09:00",
      "finishedAt": "2026-12-19T08:10:00+09:00",
      "calls": [
        {"apiType": "FORECAST", "status": "SUCCEEDED", "reason": null, "requestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632104", "policySeq": 1250, "requestType": null, "bundleVersion": "bundle-2026-12-18", "attemptCount": 1, "responseMs": 2140, "isPartial": false, "resultStationCount": 2696, "heldStationCount": 2, "standardStationCount": 0, "planStationCount": 0, "payStationCount": 0, "stateAfter": "FRESH", "isStateChanged": false, "finishedAt": "2026-12-19T08:10:00+09:00"},
        {"apiType": "MILEAGE", "status": "SUCCEEDED", "reason": null, "requestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632105", "policySeq": 1250, "requestType": null, "bundleVersion": "bundle-2026-12-18", "attemptCount": 1, "responseMs": 3015, "isPartial": false, "resultStationCount": 2696, "heldStationCount": 2, "standardStationCount": 0, "planStationCount": 0, "payStationCount": 140, "stateAfter": "FRESH", "isStateChanged": true, "finishedAt": "2026-12-19T08:10:00+09:00"},
        {"apiType": "TRUCK", "status": "SUCCEEDED", "reason": null, "requestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632106", "policySeq": 1250, "requestType": "TRUCK_TARGETS", "bundleVersion": "bundle-2026-12-18", "attemptCount": 1, "responseMs": 8420, "isPartial": false, "resultStationCount": 2696, "heldStationCount": 2, "standardStationCount": 0, "planStationCount": 312, "payStationCount": 0, "stateAfter": "FRESH", "isStateChanged": false, "finishedAt": "2026-12-19T08:10:00+09:00"}
      ]
    },
    {
      "baseAt": "2026-12-19T08:00:00+09:00",
      "status": "FINISHED",
      "reason": null,
      "inputStationCount": 2698,
      "omittedStationCount": 2,
      "noOpsCenterCount": 1,
      "isUsageLagged": false,
      "startedAt": "2026-12-19T07:57:30+09:00",
      "finishedAt": "2026-12-19T08:00:00+09:00",
      "calls": [
        {"apiType": "FORECAST", "status": "SUCCEEDED", "reason": null, "requestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632101", "policySeq": 1249, "requestType": null, "bundleVersion": "bundle-2026-12-18", "attemptCount": 1, "responseMs": 2207, "isPartial": false, "resultStationCount": 2696, "heldStationCount": 2, "standardStationCount": 0, "planStationCount": 0, "payStationCount": 0, "stateAfter": "FRESH", "isStateChanged": false, "finishedAt": "2026-12-19T08:00:00+09:00"},
        {"apiType": "MILEAGE", "status": "FAILED", "reason": "API_TIMEOUT", "requestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632102", "policySeq": 1249, "requestType": null, "bundleVersion": "bundle-2026-12-18", "attemptCount": 2, "responseMs": 30000, "isPartial": false, "resultStationCount": 0, "heldStationCount": 0, "standardStationCount": 0, "planStationCount": 0, "payStationCount": 0, "stateAfter": "DELAYED", "isStateChanged": true, "finishedAt": "2026-12-19T07:59:06+09:00"},
        {"apiType": "TRUCK", "status": "SUCCEEDED", "reason": null, "requestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632103", "policySeq": 1249, "requestType": "FULL_PLAN", "bundleVersion": "bundle-2026-12-18", "attemptCount": 1, "responseMs": 9120, "isPartial": false, "resultStationCount": 2540, "heldStationCount": 158, "standardStationCount": 2696, "planStationCount": 298, "payStationCount": 0, "stateAfter": "FRESH", "isStateChanged": false, "finishedAt": "2026-12-19T08:00:00+09:00"}
      ]
    }
  ],
  "page": {"nextCursor": null, "size": 144}
}
```

<a id="api-prd-06" name="api-prd-06"></a>

### 2.6 API-PRD-06 예측 오차 집계 조회

- GET `/ops/prediction/forecast-errors` · F-PRD-02 갱신 기록·예측 오차 조회 · D-PRD-10, D-PRD-44, R-PRD-07
- ROOT만 봅니다. 예측 기준 시각이 조회 기간 안인 예측값의 오차로 평균 절대 오차를 계산해 줍니다. 평균은 저장하지 않고 조회할 때 계산합니다. 보존 기간(조회한 때부터 90일 전까지, 안) 밖의 예측값은 아직 지우지 않았어도 계산에 넣지 않습니다
- 모델의 정확도는 대여량·반납량 오차로 봅니다. 재고 오차는 트럭 재배치와 마일리지의 영향이 섞인 참고값입니다
- 평균 절대 오차와 확보율은 소수 다섯째 자리에서 반올림해 넷째 자리까지 줍니다(안)
- 계산은 8초(안) 안에 끝냅니다. Gateway가 10초까지만 기다리기 때문입니다. 지자체 전체는 하루에 예측값이 100만 건을 넘으므로(대여소 2,700곳 기준) 기간이 길면 503이 날 수 있습니다. 긴 기간을 보는 방법은 7장
- AI팀은 이 API를 쓰지 않습니다. 예측값과 실제 값을 이은 줄 단위 자료는 하루 한 번 파일로 내보냅니다(3.4, F-PRD-08 AI팀 자료 내보내기)

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Tenant-ID | string | Y | 고른 지자체 번호 | 이 prediction의 지자체 |
| header | X-User-Role | string | Y | 역할 | ROOT |
| query | from | string | Y | 조회 기간의 시작(포함). 예측 기준 시각 기준 | ISO 8601. `to`보다 앞 |
| query | to | string | Y | 조회 기간의 끝(제외) | ISO 8601 |
| query | forecastModelVersion | string | N | 예측 모델 버전. 묶음 버전이 아니라 예측값마다 온 예측 모델의 버전(D-PRD-29) | 40자 이하. 없으면 버전별로 나눠 줌 |
| query | stationId | string | N | 대여소 번호. 한 대여소로 좁힘 | 40자 이하. 없으면 지자체 전체 |
| query | excludeIntervened | boolean | N | 구간 동안 마일리지 지급이 켜졌거나 미완료 배치·수거가 있었거나 트럭 재배치 순재고 변화량이 0이 아닌 표본을 빼는지(안, R-PRD-07). `summaries`와 `daily`에만 적용. 오차가 없는 예측값은 영향이 있었는지 알 수 없어 `coverages`에는 적용하지 않음 | 기본 false |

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
| 200 | data.coverages[].pendingCount | integer | N | 아직 구간이 끝나지 않아 빠진 예측값 수. 구간은 끝났지만 이벤트가 밀려 아직 계산하지 않은 것은 넣지 않음(D-PRD-44) |
| 200 | data.coverages[].coverageRate | number | Y | 오차 확보율. `errorCount / (forecastCount − pendingCount)`. 0~1. 분모가 0이면 null. 이벤트가 밀린 동안 낮아졌다가 따라잡으면 다시 오름 |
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
| 400 | PRD_INVALID_INPUT | 기간·모델 버전·대여소 번호 형식 오류 | F-PRD-02 입력 · 공통 설계 6.3 |
| 503 | PRD_SERVICE_UNAVAILABLE | 8초(안) 안에 계산하지 못함. 기간이 길 때도 해당 | 공통 규격 6장 |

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
| 200 | data.planStatus | string | N | VALID 지금 유효한 계획이 있음, NO_PLAN 계획 없음(받은 적이 없거나, 적용 구간이 지났거나, 직전 전체 계획에서 그 센터의 계획을 받지 못함). NO_PLAN이면 `refreshStatus`만 값이 있고 나머지는 null |
| 200 | data.refreshStatus | string | Y | 트럭 API의 예측 상태. FRESH, DELAYED, STOPPED. 첫 성공 전이면 null |
| 200 | data.planId | string | Y | 지금 유효한 계획 번호 |
| 200 | data.validFrom | string | Y | 재고 기준 적용 구간의 시작(포함) |
| 200 | data.validUntil | string | Y | 재고 기준 적용 구간의 끝(제외). 복구로 받은 계획도 다음 정기 경계까지 |
| 200 | data.lastPolicySeq | integer | Y | 이 센터에 마지막으로 반영한 트럭 정책 순번. EV-PRD-02·03의 `policySeq`와 같은 순번. field-ops는 자기가 가진 순번보다 클 때만 반영 |
| 200 | data.lastBaseAt | string | Y | 그 순번의 예측 기준 시각 |
| 200 | data.targetSource | string | Y | 방향·목표의 출처. PLAN 전체 계획의 초기 목표, TARGET 가장 최근 트럭 목표 |
| 200 | data.targetValidFrom | string | Y | 방향·목표 유효 구간의 시작(포함). PLAN이면 계획 적용 구간의 시작, TARGET이면 그 회차의 예측 기준 시각(응답이 늦었으면 결과를 저장한 시각, D-PRD-19) |
| 200 | data.targetValidUntil | string | Y | 방향·목표 유효 구간의 끝(제외). PLAN이면 초기 목표 유효 시각, TARGET이면 다음 10분(안) 경계. 지났으면 field-ops가 목표를 쓰지 않고 재고 기준만 씀 |
| 200 | data.stations | object[] | Y | 계획에 든 대여소 전부. 대여소 번호 오름차순 |
| 200 | data.stations[].stationId | string | N | 대여소 번호 |
| 200 | data.stations[].minStock | integer | N | 최소 재고 |
| 200 | data.stations[].optimalStock | integer | N | 적정 재고 |
| 200 | data.stations[].maxStock | integer | N | 최대 재고 |
| 200 | data.stations[].direction | string | Y | 가장 최근의 방향. DEPLOY, COLLECT, NONE. 목표가 보류되거나 빠졌으면 null. 이번 회차에 그 센터의 목표를 하나도 저장하지 못했으면 앞 회차의 값이 남고 `targetValidUntil`이 지나 있음. '없음'(NONE)과 다르고, field-ops는 재고 기준으로 기존 규칙에 따라 판단(R-PRD-06) |
| 200 | data.stations[].truckTargetStock | integer | Y | 트럭 목표 재고. 방향이 NONE이거나 없으면 null |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 403 | PRD_TENANT_MISMATCH | `X-Tenant-ID`가 이 prediction의 지자체가 아님 | F-PRD-06 E1 |
| 403 | PRD_FORBIDDEN | 호출 서비스가 field-ops가 아니거나 내부 인증 실패 | 공통 규격 3.2 |
| 400 | PRD_INVALID_INPUT | 센터 번호 형식 오류 | 공통 설계 6.3 |

'계획 없음'(F-PRD-06 2단계)은 오류가 아니라 정상 응답의 `planStatus=NO_PLAN`입니다. prediction은 센터 사본을 두지 않아(ERD 3.11) 계획을 받은 적이 없는 센터 번호도 NO_PLAN으로 답합니다. F-PRD-06 E1의 거절은 지자체 번호 대조로만 합니다(D-PRD-31).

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
    "targetSource": "TARGET",
    "targetValidFrom": "2026-12-19T08:10:00+09:00",
    "targetValidUntil": "2026-12-19T08:20:00+09:00",
    "stations": [
      {"stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001", "minStock": 5, "optimalStock": 10, "maxStock": 18, "direction": "DEPLOY", "truckTargetStock": 9},
      {"stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632002", "minStock": 4, "optimalStock": 8, "maxStock": 15, "direction": null, "truckTargetStock": null},
      {"stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632003", "minStock": 3, "optimalStock": 6, "maxStock": 12, "direction": null, "truckTargetStock": null}
    ]
  }
}
```

### 3.2 호출하는 상대 API

요청·응답은 제공하는 서비스의 문서가 정합니다. prediction은 `X-Internal-Service: prediction`으로 부릅니다. 모두 조회라 멱등 키가 없고 통신 계층에서 다시 시도하지 않습니다. 내부 호출에는 `X-Tenant-ID`, `X-Internal-Token`, `X-Request-ID`를 함께 보냅니다.

| 제공 서비스 | 기능 번호와 이름 | 상대 문서 | 쓰는 목적 | 무응답 처리 |
|---|---|---|---|---|
| field-ops(같은 지역) | F-FOP-13 운행 현황 제공 · [API-FOP-40](../field-ops/FieldOps_API명세서.md#api-fop-40) GET `/internal/field-ops/operation-status` | [FieldOps API 명세서](../field-ops/FieldOps_API명세서.md) | F-PRD-05 예측 갱신 2단계. 회차마다 한 번 `centerId`를 비워 지자체의 모든 센터를 받아 `ops_snapshot`·`ops_snapshot_station`에 저장(필드 대응은 아래 표). 센터별 `stations[]`의 대여소 번호로 `station_copy.center_id`도 맞춤(D-PRD-33). 확정된 계획이 없는 센터는 오류가 아니라 대여소별 잔량은 0, 다음 도착 예정 시각은 null로 옴. 차량 수·적재량·남은 적재 공간은 계획과 관계없이 실제 값이고 업무 중 기사가 0명이면 0임(F-FOP-13 E2). 받은 대로 저장하고 '현황 있음'으로 AI에 보냄(D-PRD-21). F-PRD-08 AI팀 자료 내보내기 3단계도 하루 한 번 불러 `station_copy.center_id`만 맞춤 | 무응답과 오류 응답(`FOP_TENANT_MISMATCH` 등) 모두 그 회차의 모든 센터를, 응답에 없는 센터, `statusAt`이 비어 있거나 입력을 모으는 시각(예측 기준 시각 2분 전)보다 10분(안) 이상 앞섰거나, `statusAt`이나 응답을 받은 시각이 입력을 모으는 시각과 같거나 그보다 늦은 센터, `statusAt`이 받은 시각보다 늦은 센터, 값이 규칙에 어긋난 센터(음수, `manualRecoveryTruckCount`가 `workingTruckCount`보다 큼, 같은 대여소가 두 번 있거나 다른 센터의 목록에도 있음. `freeCapacity`의 음수는 해당하지 않음)는 그 센터만 0대로 바꾸지 않고 '현황 없음'으로 표시해 예측 API를 부름(R-PRD-05). AI가 그 센터의 트럭 목표를 보류함(F-PRD-05 E8). 응답을 받지 못했거나 값이 어긋난 센터의 담당 센터는 마지막 값을 씀. 다시 부르지 않고 다음 회차에 새로 받음 |
| integration(같은 지역) | F-ITG-04 대여소 공개 자료 번호 조회 · [API-ITG-11](../integration/Integration_API명세서.md#api-itg-11) GET `/internal/integration/station-numbers` | [Integration API 명세서](../integration/Integration_API명세서.md) | F-PRD-08 AI팀 자료 내보내기 3단계(하루 한 번). 지역의 모든 대여소를 한 번에 받아 `stationNo`만 `station_copy.station_no`에 저장. 값이 바뀐 대여소만 고치고, `stationNo`가 null이거나 응답에 없는 대여소는 비움. 빈 목록은 정상 응답. `sourceSystemId`·`sourceStationId`는 쓰지 않음 | 무응답, 오류 응답, 잘못된 응답(다른 지역이거나 형식이 틀린 대여소 번호, 같은 대여소가 두 번, 필수 항목 누락)이면 저장한 번호를 하나도 고치지 않고 마지막 값으로 파일을 만듦(F-PRD-08 E3). 다음 날 다시 |
| station(같은 지역) | F-STN-11 사본 대조용 조회 · [API-STN-15](../station/Station_API명세서.md#api-stn-15) 대여소 번호와 버전 목록 | [Station API 명세서](../station/Station_API명세서.md) | F-PRD-07 대여소 사본 대조 1단계. 번호·버전 목록을 커서로 나눠 받아 사본과 비교 | F-PRD-07 E1. 지금 사본을 그대로 쓰고 1시간(안) 뒤 다시 |
| station(같은 지역) | F-STN-11 사본 대조용 조회 · [API-STN-16](../station/Station_API명세서.md#api-stn-16) 대여소 사본 상세 일괄 조회 | [Station API 명세서](../station/Station_API명세서.md) | F-PRD-07 대여소 사본 대조 3단계. 없거나 버전이 낮은 대여소만 500개 이하로 나눠 받음. `stationId`, `stationVersion`, `stationName`(→ `station_name`), `changedAt`(→ `changed_at`), `latitude`, `longitude`, `rackCount`, `status`를 씀. 이름과 변경 적용 시각은 EV-STN-01과 같은 원본에서 온 값이라 이벤트로 받았을 때와 같음(Station D-STN-34) | F-PRD-07 E1. 위와 같음 |
| tenant(중앙) | F-TNT-14 지자체 최신 상태 확인 · [API-TNT-29](../tenant/Tenant_API명세서.md#api-tnt-29) GET `/internal/tenant/tenants/{tenantId}/status` | [Tenant API 명세서](../tenant/Tenant_API명세서.md) | F-PRD-07 대여소 사본 대조 4단계(하루 한 번). F-PRD-04 예측 대상 사본 반영 2단계(지자체 사본이 없는데 대여소 변경을 받았을 때 바로 한 번). 경로의 `tenantId`는 이 배포의 지자체 번호(`X-Tenant-ID`와 같은 값)이고 `reservationNo`는 보내지 않음. `operationStatus`, `appliedNo`, `appliedAt`, `latestChangeNo`, `reservation`을 씀(저장 컬럼은 아래 표) | 무응답과 503 `TNT_SOURCE_UNAVAILABLE`, 403·404 모두 지금 사본을 그대로 쓰고 다음 대조에서 다시. 사본이 없는 채면 예측 갱신은 대상 아님으로 건너뛰므로, F-PRD-04는 10분(안) 뒤 받는 대여소 변경에서, F-PRD-07은 1시간(안) 뒤 다시 물음(F-PRD-07 E4) |

API-FOP-40의 응답 필드는 field-ops의 이름 그대로 받고, 저장할 때 prediction ERD의 컬럼으로 옮깁니다. 값은 바꾸지 않습니다.

| API-FOP-40 응답 필드 | prediction 저장 컬럼 | 뜻 |
|---|---|---|
| data.centers[].centerId | `ops_snapshot.center_id`, 그 센터 `stations[]`에 든 대여소의 `station_copy.center_id` | 센터 번호. 대여소의 담당 센터(D-PRD-33) |
| data.centers[].statusAt | `ops_snapshot.snapshot_at` | 현황 시각. 입력을 모으는 시각보다 앞서고 그 차이가 10분(안) 미만인지 판정에 씀. null이면 저장하지 않고 '현황 없음'. 응답을 받은 시각은 prediction이 `ops_snapshot.received_at`에 남김 |
| data.centers[].planVersion | `ops_snapshot.fieldops_plan_version` | field-ops 계획 버전 |
| data.centers[].workingTruckCount | `ops_snapshot.active_vehicle_count` | 업무 중 차량 수 |
| data.centers[].manualRecoveryTruckCount | `ops_snapshot.manual_recovery_vehicle_count` | 업무 중 차량 가운데 대여소 밖 수동 회수 방문이 남은 차량 수(FieldOps D-FOP-26). 저장만 하고 AI에는 보내지 않음 |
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

<a id="ai-forecast-api" name="ai-forecast-api"></a>

### 3.3 외부 연동: AI팀 예측 API

우리 내부 API가 아니고 AI팀 서버의 API입니다. prediction만 부릅니다(D-PRD-01). 수요 예측, 마일리지, 트럭 셋으로 나뉘어 있고, 요청과 응답의 원본은 AI팀의 [분리 API 연동 명세](https://github.com/MoDuTa/ai-backend/blob/4a7a2857e60a5380ebdbee9ba1686e8cc861aaba/docs/inference/prediction-v2.md)(커밋 `4a7a2857`)입니다(D-PRD-04). 아래는 우리가 보내는 값과 저장하는 값을 그 문서의 항목마다 대응한 것입니다. AI팀이 형식을 바꾸면 이 절을 먼저 고칩니다. AI 서버는 형식 오류, 중복된 번호, 다른 지자체의 값이 있으면 그 API의 요청 전체를 거절하고, 기준정보에 없거나 거치대 수가 다른 대여소는 그 대여소만 보류합니다.

| 항목 | 내용 |
|---|---|
| 경로 | `POST {주소}/api/v2/tenants/{tenantId}/forecast` 수요 예측, `/mileage` 마일리지, `/truck` 트럭. 준비 상태 조회는 `GET {주소}/readyz/{tenantId}`. 주소는 `http://ai-inference.ai.svc.cluster.local:8000`이고 배포 설정으로 받음(D-PRD-25) |
| 인증 | 네 경로 모두 `X-Internal-Service: prediction`, `X-Internal-Token`(지자체마다 하나씩 만든 AI 전용 토큰), `X-Tenant-ID`, `X-Request-ID`. 예측 API의 `X-Request-ID`는 본문의 `requestId`와 같은 값. prediction의 내부 토큰은 보내지 않음(D-PRD-32, 공통 규격 9장) |
| 쓰는 기능 | F-PRD-05 예측 갱신 2단계(준비 상태 조회)와 4단계(예측 API 셋). 10분(안) 경계마다 자기 지자체 것만 |
| 부르는 시각 | 08:30 회차면 08:27:30(안)에 준비 상태를 조회하고 08:28:05(안)에 세 API를 함께 부름. 재고와 08:18~, 07:58~, 07:28~08:28의 건수를 모아 `baseTime` 08:30으로 보냄(D-PRD-19). 08:28:00까지 보낸 재고·이용 이벤트를 다 처리하지 못했으면 20초(안)까지 기다리고, 그래도 재고 이벤트가 밀렸으면 부르지 않음(D-PRD-43). AI 서버는 `baseTime` 2분 전부터 10분 뒤 전까지의 호출만 받음 |
| 응답 대기 | 예측 API는 시도마다 30초. 준비 상태 조회는 3초(안) |
| 다시 시도 | 네트워크 오류, 30초 무응답, 500, 503일 때만 같은 회차 안에서 그 API만 1회. 같은 요청 번호와 같은 본문으로(D-PRD-25). 준비 상태 조회는 버전을 받지 못했을 때 예측 API를 부르기 직전에 한 번 더 |
| 결과 적용 | API마다 따로 검증하고, 경계 시각까지 기다려 저장하고 즉시 이벤트로 보냄(D-PRD-39). 마일리지 정책과 트럭 목표는 경계 시각부터 다음 10분 경계까지 유효함. 응답을 경계 시각 뒤에 받았으면 저장한 시각부터이고 소급하지 않음 |
| 무응답·오류·형식 오류·모두 보류 | F-PRD-05 E1·E2. 그 API의 호출만 실패로 남기고 이벤트를 보내지 않음. 직전 결과를 다시 보내지 않음. 그 API의 마지막 성공에서 30분(안)이 지나면 중단으로 두고 EV-COM-01을 보냄. 재고 기준만 온 전체 계획은 저장하고 EV-PRD-02를 보냄(E12) |

**준비 상태 조회**

| HTTP | 본문 | 처리 |
|---|---|---|
| 200 | `ready`(true), `missing`(빈 배열), `bundleVersion`, `truckPolicy`(T 또는 RULE) | `bundleVersion`을 세 요청에 담음 |
| 503 | 위와 같은 항목. `ready`가 false이고 `missing`에 준비되지 않은 것(forecast, average, mileage, offer_network, calendar) | `bundleVersion`이 있으면 그 값으로 세 API를 부름. 일부 API만 준비되지 않았을 수 있기 때문임 |
| 503 | `{"ready": false, "reason": "BUNDLE_UNAVAILABLE"}` | 버전이 없으므로 예측 API를 부르기 직전에 한 번 더 조회. 그래도 없으면 세 호출을 `NO_BUNDLE` 실패로 남김(F-PRD-05 E11) |

`missing`과 `truckPolicy`는 로그에만 남깁니다. 401·403·404와 무응답도 버전을 받지 못한 것으로 봅니다.

**공통 요청 본문**

세 API가 같습니다. 시각은 `2026-12-28T08:28:00+09:00`처럼 초와 `+09:00`까지 적습니다. NULL이 Y인 값도 키는 뺄 수 없습니다. 정수 자리에 소수나 문자열을 넣지 않습니다.

| 필드 | 타입 | NULL | 뜻과 규칙 | 우리 값 |
|---|---|---|---|---|
| tenantId | string | N | 지자체 번호. 경로와 헤더와 같음 | 배포 설정 |
| requestId | string | N | 요청 번호. API마다 다른 값. 다시 시도해도 같은 값 | `refresh_call.request_id` |
| policySeq | integer | N | 정책 순번. 지자체와 API마다 1씩 올림. 0 이상이면 받고 우리는 1부터 씀. 트럭의 두 요청 종류는 한 순번을 이어 씀 | `refresh_call.policy_seq` |
| baseTime | string | N | 예측 기준 시각. 10분 경계 | `refresh_run.base_at` |
| bundleVersion | string | N | 묶음 버전. 준비 상태 조회로 받은 값. 세 요청과 다시 시도에 같은 값(D-PRD-40) | `refresh_call.bundle_version` |
| stations | object[] | N | 예측 대상 대여소. 담당 센터를 모르는 대여소만 뺌. 같은 대여소를 두 번 담지 않음 | |
| stations[].stationId | string | N | 대여소 번호 | `station_copy.station_id` |
| stations[].centerId | string | N | 담당 센터 번호. AI 서버의 기준정보보다 이 값이 먼저임 | `station_copy.center_id` |
| stations[].operating | boolean | N | 운영 여부. 예측 대상 대여소만 보내므로 항상 `true`(R-PRD-01) | `station_copy.status` |
| stations[].capacity | integer | N | 거치대 수. 1 이상 | `station_copy.rack_count` |
| stations[].normalInventory | integer | Y | 입력을 모으는 시각 전까지 마지막으로 바뀐 정상 재고. 0 이상. 거치대 수보다 많아도 그대로 보냄. 재고 기록이 없으면 null이고 0으로 바꾸지 않음. null이면 AI가 그 대여소를 보류함. 재고 이벤트가 밀린 회차는 요청을 보내지 않으므로 밀렸다는 이유로 null을 보내지 않음(D-PRD-43) | `station_stock`, `stock_history`(ERD 3.4) |
| stations[].snapshotAt | string | N | 재고의 기준 시각. 입력을 모으는 시각(`baseTime` 2분 전) | `refresh_run.snapshot_at` |
| stations[].receivedAt | string | N | 입력을 만든 시각. AI는 추적용으로만 남기고 유효 여부를 가리지 않음 | 입력을 만든 시각. 저장하지 않음 |
| stations[].rentals, returns | integer[3] | 원소만 Y | 입력을 모으는 시각 직전 10분·30분·60분의 누적 건수. 0은 0건임을 확인한 값, null은 셀 수 없는 값. null이 아닌 값은 뒤로 갈수록 줄지 않음. 예: 최근 10분만 셀 수 있으면 `[3, null, null]`(D-PRD-20). 20초(안)를 기다려도 이용 이벤트 소비가 밀렸으면 모든 대여소가 `[null, null, null]`(D-PRD-27) | `usage_event` |

좌표, 날씨, 고도, 주변 대여소, 이용자별 마일리지 지급 이력, 마일리지 예산과 잔액, 수동 회수 중 차량 수, 대여소 공개 자료 번호는 넣지 않습니다(D-PRD-04·21·22·23).

**트럭 요청에 더하는 항목**

| 필드 | 타입 | NULL | 뜻과 규칙 | 우리 값 |
|---|---|---|---|---|
| planType | string | N | FULL_PLAN 전체 계획, TRUCK_TARGETS 전체 목표. 고르는 조건은 R-PRD-05, D-PRD-34 | `refresh_call.request_type` |
| centers | object[] | N | `stations[]`에 넣은 대여소의 담당 센터 전부. 같은 센터를 두 번 담지 않음 | |
| centers[].centerId | string | N | 센터 번호 | `station_copy.center_id` |
| centers[].operationsAvailable | boolean | N | 현황을 받았는지. 받지 못했거나 유효 시간 밖이면 `false`이고, 그때는 아래 현황 항목(`snapshotAt`부터 `stations`까지)을 뺌. 운행 중인 차량이 0대임을 확인했으면 `true`와 0 | `ops_snapshot`에 행이 있고 `is_stale`이 거짓이면 `true` |
| centers[].snapshotAt | string | N | 현황 시각. field-ops가 준 값 그대로 | `ops_snapshot.snapshot_at` |
| centers[].receivedAt | string | N | prediction이 그 응답을 받은 시각. `snapshotAt`과 함께 입력을 모으는 시각보다 앞서야 함 | `ops_snapshot.received_at` |
| centers[].planVersion | integer | N | field-ops 계획 버전. 0 이상. AI의 `planId`와 다른 값 | `ops_snapshot.fieldops_plan_version` |
| centers[].activeTruckCount | integer | N | 업무 중 차량 수. 수동 회수 중인 차량을 빼지 않은 값 | `ops_snapshot.active_vehicle_count` |
| centers[].normalLoad, damagedLoad | integer | N | 정상·고장 적재량 | `ops_snapshot.normal_load`, `broken_load` |
| centers[].freeCapacity | integer | N | 남은 적재 공간. 0 이상만 받으므로 음수는 0으로 보냄 | `ops_snapshot.free_capacity` |
| centers[].stations | object[] | N | 그 센터의 대여소별 남은 작업. field-ops가 답한 대여소 가운데 `stations[]`에 넣은 그 센터의 대여소만. 작업이 없는 대여소도 0과 `false`, null로 담음 | `ops_snapshot_station` |
| centers[].stations[].stationId | string | N | 대여소 번호 | `station_id` |
| centers[].stations[].pendingDeliveryQty, pendingPickupQty | integer | N | 미완료 배치·수거 대수 | `pending_deploy_qty`, `pending_collect_qty` |
| centers[].stations[].inProgress | boolean | N | 작업 중 여부 | `is_working` |
| centers[].stations[].arrivalProtected | boolean | N | 도착 임박 보호 여부 | `is_arrival_protected` |
| centers[].stations[].nextEta | string | Y | 다음 도착 예정 시각. 없으면 null로 담음 | `next_arrival_at` |
| centers[].currentPlan | object | N | 지금 유효한 계획. 전체 목표 요청에만 담고, '현황 없음' 센터도 담음. 유효한 계획이 없는 센터와 그 계획의 대여소가 `stations[]`에 하나도 없는 센터는 이 항목을 뺌. AI 서버는 대여소 목록이 빈 계획을 받으면 요청 전체를 거절함. 그 센터는 AI가 트럭 목표를 보류함(D-PRD-34) | |
| centers[].currentPlan.planId | string | N | 계획 번호 | `relocation_plan.plan_id` |
| centers[].currentPlan.validFrom, validUntil | string | N | 재고 기준의 적용 구간(2시간). 전체 계획 응답의 `planFrom`, `planUntil`. 10분인 `truck.validUntil`이 아님 | `relocation_plan.valid_from`, `valid_until` |
| centers[].currentPlan.stations | object[] | N | 계획에 든 대여소 가운데 `stations[]`에 넣은 그 센터의 대여소 | `relocation_plan_station` |
| centers[].currentPlan.stations[].stationId | string | N | 대여소 번호 | `station_id` |
| centers[].currentPlan.stations[].minInventory, targetInventory, maxInventory | integer | N | 최소·적정·최대 재고 | `min_stock`, `optimal_stock`, `max_stock` |

아래는 08:30 회차의 트럭 요청입니다. 수요 예측과 마일리지 요청은 `requestId`가 다르고 `policySeq`가 그 API의 값이며, `planType`과 `centers`가 없습니다.

```json
{
  "tenantId": "001",
  "requestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632106",
  "policySeq": 1250,
  "baseTime": "2026-12-28T08:30:00+09:00",
  "bundleVersion": "bundle-001-01",
  "stations": [
    {
      "stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
      "centerId": "0193d4e7-1da0-7fa4-a501-f4c7b1632051",
      "operating": true,
      "snapshotAt": "2026-12-28T08:28:00+09:00",
      "receivedAt": "2026-12-28T08:28:05+09:00",
      "capacity": 20,
      "normalInventory": 3,
      "rentals": [2, 5, 9],
      "returns": [0, 1, 4]
    }
  ],
  "planType": "TRUCK_TARGETS",
  "centers": [
    {
      "centerId": "0193d4e7-1da0-7fa4-a501-f4c7b1632051",
      "operationsAvailable": true,
      "snapshotAt": "2026-12-28T08:27:30+09:00",
      "receivedAt": "2026-12-28T08:27:31+09:00",
      "planVersion": 42,
      "activeTruckCount": 3,
      "normalLoad": 12,
      "damagedLoad": 2,
      "freeCapacity": 31,
      "stations": [
        {
          "stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
          "pendingDeliveryQty": 4,
          "pendingPickupQty": 0,
          "inProgress": false,
          "arrivalProtected": false,
          "nextEta": "2026-12-28T08:45:00+09:00"
        }
      ],
      "currentPlan": {
        "planId": "plan-20261228-0800",
        "validFrom": "2026-12-28T08:00:00+09:00",
        "validUntil": "2026-12-28T10:00:00+09:00",
        "stations": [
          {"stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001", "minInventory": 5, "targetInventory": 10, "maxInventory": 18}
        ]
      }
    }
  ]
}
```

**공통 응답 본문**

| 필드 | 타입 | NULL | 뜻과 규칙 | 저장과 전달 |
|---|---|---|---|---|
| tenantId, requestId, policySeq, baseTime, bundleVersion, planType | 요청과 같음 | N | 요청의 값 그대로. `planType`은 트럭만 | 하나라도 다르면 형식 오류(`BAD_RESPONSE`, F-PRD-05 E1) |
| cutoff | string | N | AI가 쓴 관측 마감. `baseTime` 2분 전 | 로그에만 남김 |
| stations | object[] | N | 요청한 대여소마다 한 행. 순서가 아니라 `stationId`로 맞춤 | 빠졌거나 두 번 온 대여소는 F-PRD-05 E7. 요청하지 않은 대여소의 행은 쓰지 않고 로그에만 남김 |
| stations[].stationId, centerId | string | N | 요청의 값 그대로 | 저장하는 센터는 우리가 요청에 담은 값 |
| stations[].forecast, mileage, truck | object | N | 부른 API의 결과 하나 | |
| 결과.available | boolean | N | 이 대여소에 적용할 결과가 있는지. `false`면 보류 | `false`면 `refresh_hold`에만 남김(R-PRD-06) |
| 결과.reason | string | Y | 보류하거나 대체한 사유 코드(아래 표) | 보류면 `refresh_hold.reason`, 적용이면 결과의 `policy_reason`. 수요 예측에는 대체 규칙이 없어 적용이면 늘 null이고 저장할 컬럼도 없음 |
| 결과.policy, version | string | Y | 결과를 정한 모델이나 규칙과 그 버전. 40자 이하. 보류면 null | 결과의 `policy`, 버전 컬럼. 이벤트에 담지 않음(D-PRD-11) |
| 결과.validFrom, validUntil | string | N | 10분 적용 구간 | 쓰지 않음. 유효 구간은 D-PRD-19로 정함 |
| 결과.value | object | Y | API별 값. 보류면 null | 아래 표 |

위 표의 필수 항목이 없거나, 값의 타입이 다르거나, 40자를 넘는 번호·버전이 하나라도 있으면 응답 전체가 형식 오류(`BAD_RESPONSE`)입니다. 형식은 맞는데 한 대여소의 결과를 쓸 수 없으면 그 대여소만 버리고 `refresh_omission`에 남깁니다. `available`이 `true`인데 `value`·`policy`·`version`이 비었거나, `value` 안에 저장할 항목이 빠졌거나, 값이 아래 규칙에 어긋난 경우입니다. 트럭 `value`의 `planFrom`·`planUntil`과 재고 기준은 저장하지 않으므로 보지 않습니다.

`reason`은 판정에 쓰지 않으므로 이 값 때문에 대여소나 응답을 버리지 않습니다. `available`이 `false`인데 비어 있으면 `NO_REASON`으로, 40자를 넘으면 앞 40자만 저장합니다.

**API별 `value`**

| API | 필드 | 타입 | NULL | 뜻과 규칙 | 저장과 전달 |
|---|---|---|---|---|---|
| 수요 예측 | `"30"`, `"60"`, `"120"` | object | N | 구간별 예측값. 회차마다 셋 다 옴 | `forecast`의 행 셋. 하나라도 규칙에 어긋나면 그 대여소의 예측값을 모두 버림(`BAD_VALUE`) |
| 수요 예측 | rental, return | number | N | `baseTime`부터 구간 끝까지의 누적 예측 대여량·반납량. 0 이상 | `expected_rent`, `expected_return` |
| 수요 예측 | inventory | number | N | 구간 끝의 예측 재고. 요청의 재고 − 대여량 + 반납량. 음수일 수 있음 | `expected_stock` |
| 마일리지 | rentalMileage, returnMileage | integer | N | 제안 금액(P). 0 이상. 1인 한도와 예산은 반영돼 있지 않음 | `mileage_policy.rent_amount`, `return_amount`. 지급 여부는 금액이 0보다 큰지로 정함. 값을 고치지 않고 두 금액의 조합도 확인하지 않음. 음수면 `BAD_VALUE` |
| 트럭 | planId, planFrom, planUntil | string | N | 이 목표가 속한 계획의 번호와 적용 구간 | 전체 목표면 요청의 `currentPlan.planId`와 같아야 함. 다르면 F-PRD-05 E6. 전체 계획이면 같은 대여소의 `truckPlan.planId`와 같아야 하고 다르면 목표만 버림(`BAD_TARGET`) |
| 트럭 | minInventory, targetInventory, maxInventory | integer | N | 재고 기준 | 저장하지 않음. 전체 계획의 기준은 `truckPlan`에서 받음 |
| 트럭 | interventionPercent | integer | Y | AI가 고른 개입률. 0, 50, 100. 규칙으로 정했으면 null | `intervention_percent`. 이벤트에 담지 않음 |
| 트럭 | truckAction | string | N | DELIVERY 배치, PICKUP 수거, NONE 없음 | `direction`에 DEPLOY, COLLECT, NONE으로 저장. 다른 값이면 `BAD_TARGET` |
| 트럭 | truckTargetInventory | integer | Y | 작업 뒤의 목표 재고. 0 이상. NONE일 때만 null | `truck_target_stock`. 재고 기준의 범위 안인지는 확인하지 않음(D-PRD-07). 규칙에 어긋나면 `BAD_TARGET` |

**전체 계획 응답의 `truckPlan`**

`planType`이 FULL_PLAN이면 `stations[]`에 `truck`과 나란히 `truckPlan`이 옵니다. 트럭 목표가 보류여도 옵니다(D-PRD-42).

| 필드 | 타입 | NULL | 뜻과 규칙 | 저장과 전달 |
|---|---|---|---|---|
| truckPlan | object | Y | 재고 기준. 계산할 수 없으면 null | null이면 그 대여소를 EV-PRD-02에서 뺌. 한 센터에 하나도 없으면 `refresh_omission`에 `NO_STANDARD` |
| truckPlan.planId | string | N | 센터의 계획 번호 | `relocation_plan.plan_id`. 한 센터의 대여소끼리 다르면 그 센터의 계획을 버림(`BAD_PLAN`) |
| truckPlan.planFrom, planUntil | string | N | 적용 구간. 시작은 `baseTime`, 끝은 다음 2시간 경계 | `relocation_plan.valid_from`, `valid_until`. 한 센터의 대여소끼리 다르거나, 시작이 `baseTime`이 아니거나, 끝이 다음 2시간 경계가 아니면 `BAD_PLAN` |
| truckPlan.minInventory, targetInventory, maxInventory | integer | N | 최소·적정·최대 재고. `0 ≤ 최소 ≤ 적정 ≤ 최대 ≤ 거치대 수` | `relocation_plan_station`. 어긋나면 그 대여소의 기준과 목표를 모두 버림(`BAD_STANDARD`) |

아래는 08:00 전체 계획 응답에서 한 대여소의 행입니다. 센터의 현황이 없어 목표는 보류됐지만 재고 기준은 왔습니다.

```json
{
  "stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632003",
  "centerId": "0193d4e7-1da0-7fa4-a501-f4c7b1632051",
  "truckPlan": {
    "planId": "plan-20261228-0800",
    "planFrom": "2026-12-28T08:00:00+09:00",
    "planUntil": "2026-12-28T10:00:00+09:00",
    "minInventory": 3,
    "targetInventory": 6,
    "maxInventory": 12
  },
  "truck": {
    "available": false,
    "reason": "OPERATIONS_UNAVAILABLE",
    "policy": null,
    "version": null,
    "validFrom": "2026-12-28T08:00:00+09:00",
    "validUntil": "2026-12-28T08:10:00+09:00",
    "value": null
  }
}
```

**사유 코드**

적용 여부는 `available`로만 정하고 코드로 정하지 않습니다. AI팀이 코드를 더해도 그대로 저장하고 보여 줍니다. 관리자 조회(API-PRD-02~04)의 사유에는 아래 표의 코드가 모두 나올 수 있습니다.

| 구분 | 코드 |
|---|---|
| AI가 보류(공통) | `CLOSED` 운영 중지, `INVENTORY_UNAVAILABLE` 재고를 모름, `STATION_NOT_FOUND` 기준정보에 없는 대여소, `CAPACITY_MISMATCH` 거치대 수가 기준정보와 다름(7장) |
| AI가 사유 없이 보류 | `NO_REASON` AI가 보류했는데 사유를 주지 않음. prediction이 붙이는 코드 |
| AI가 보류(수요 예측) | `MODEL_UNAVAILABLE` 모델이 준비되지 않음, `MODEL_ERROR` 모델 오류, `FORECAST_UNAVAILABLE` 그 대여소의 예측이 없음, `INVALID_FORECAST` 예측값 오류 |
| AI가 보류(마일리지) | `NO_MILEAGE_POLICY` 모델과 대체 규칙 모두 정하지 못함 |
| AI가 보류(트럭) | `OPERATIONS_UNAVAILABLE` 센터 현황이 없음, `PLAN_UNAVAILABLE` 유효한 계획이 없음, `RANGE_UNAVAILABLE` 적정 범위를 정하지 못함 |
| 적용할 결과인데 사유가 있음 | `MILEAGE_FALLBACK` 대체 규칙으로 정한 금액, `TRUCK_FALLBACK` 규칙으로 정한 트럭 목표, `OFF_SHIFT` 근무 시간 밖이라 작업 없음 |
| prediction이 뺌 | `NO_CENTER` 담당 센터를 몰라 요청에 넣지 않음, `NOT_IN_RESPONSE` 응답에 없음, `DUPLICATE` 응답에 두 번 있음, `BAD_VALUE`·`BAD_STANDARD`·`BAD_TARGET` 값이 규칙에 어긋남, `NO_STANDARD`·`BAD_PLAN`·`PLAN_MISMATCH` 센터의 계획을 받지 못했거나 버림 |

센터의 운행 현황이 없어 남긴 `NO_OPS`·`STALE_OPS`(ERD 3.10)는 대여소를 뺀 것이 아니라서 관리자 조회의 사유로 주지 않습니다. 그 때문에 AI가 보류하면 `OPERATIONS_UNAVAILABLE`로 보입니다.

**오류 응답**

본문은 `{"detail": "코드"}`입니다. prediction은 HTTP 상태로만 다시 시도할지 정하고, `detail`은 로그에 남깁니다.

| HTTP | detail | 뜻 | 처리 |
|---|---|---|---|
| 400 | INVALID_REQUEST | 본문이 JSON이 아님 | 다시 시도하지 않음. `API_ERROR` |
| 401·403 | UNAUTHORIZED, FORBIDDEN | AI 전용 토큰이 없거나 다름, 지자체가 다름 | 다시 시도하지 않음. `API_ERROR`(D-PRD-32) |
| 404 | UNKNOWN_TENANT | AI 서버에 없는 지자체 | 다시 시도하지 않음. `API_ERROR` |
| 409 | REQUEST_CONFLICT, OUT_OF_ORDER, BUNDLE_MISMATCH, INVALID_SLOT | 같은 요청 번호나 순번에 다른 본문, 순번이나 회차가 거꾸로 감, 묶음 버전이 다름, 부를 수 있는 시각이 아님 | 다시 시도하지 않음. `API_ERROR`. 다음 회차에 묶음 버전을 새로 받음 |
| 422 | INVALID_REQUEST, WRONG_TENANT, INVALID_STATION_OR_PLAN | 요청 항목이나 값이 규칙과 다름 | 다시 시도하지 않음. `API_ERROR` |
| 500 | INFERENCE_ERROR | 추론 중 오류 | 한 번 다시 시도. 또 실패하면 `API_ERROR` |
| 503 | BUNDLE_UNAVAILABLE, TIMEOUT | 묶음이 준비되지 않음, 처리 시간 초과 | 한 번 다시 시도. 또 실패하면 `API_ERROR` |

### 3.4 외부 연동: AI팀에 내보내는 파일

F-PRD-08 AI팀 자료 내보내기가 하루 한 번 객체 보관처(S3)에 올리는 CSV 파일 두 가지입니다(D-PRD-23). AI팀이 파일을 읽어 가고 조회 API는 두지 않습니다. 버킷 이름과 AI팀 읽기 계정은 인프라팀과 협의하고(7장), 경로와 권한은 [공통 설계](../공통_설계문서.md) 10.4를 따릅니다. prediction은 자기 지자체 경로에 올리기만 하고 AI팀은 읽기만 합니다. 파일은 UTF-8, 첫 줄은 머리줄, 시각은 ISO 8601 한국 시간대, 참·거짓은 `true`·`false`, 값이 없는 칸은 빈 칸입니다(안). 시각은 초까지만 적고, 예측값은 소수 끝의 0을 빼고, 위도·경도는 소수 7자리로 적습니다(안). 줄 끝은 LF입니다(안). 쉼표, 큰따옴표, 줄바꿈이 든 값은 큰따옴표로 감싸고 안의 큰따옴표는 두 번 적습니다(RFC 4180, 안). 대여소 이름에 쉼표가 있어도 열이 밀리지 않게 하려는 것입니다.

| 파일 | 이름 | 만드는 때 | 줄의 단위와 순서 |
|---|---|---|---|
| 예측 오차 자료 | `forecast-errors/{tenantId}/{YYYY-MM-DD}.csv`. 날짜는 예측 기준 시각의 한국 날짜 | 날마다 03:00(안)에 전날 치. 실패했거나 실행하지 못한 날짜는 다음 실행 때 최근 7일(안) 안의 것을 함께. 처음 켠 날에는 지난 7일(안) 치를 함께 | 예측값 한 건(회차·대여소·구간). 예측 기준 시각, 대여소 번호, 구간 순 |
| 대여소 기준정보 파일 | `stations/{tenantId}/{YYYY-MM-DD}.csv`. 날짜는 내보낸 날 | 직전에 성공한 내보내기 뒤로 대여소 사본이 바뀐 날만(처음에는 한 번). 담당 센터나 공개 자료 번호만 바뀐 날도 포함. 03:50(안)까지 올리지 못하면 그날은 올리지 않음. 지난 날짜는 다시 만들지 않음 | 대여소 사본 전부(폐쇄 포함). 대여소 번호순 |

같은 이름으로 다시 올리면 덮어씁니다. 저장해 둔 값만 읽고 순서가 정해져 있어 저장된 값이 그대로면 pod 2개가 함께 만들거나 다시 만들어도 내용이 같습니다. 예측 오차 자료의 지난 날짜를 나중에 만들 때는 그사이 남긴 예측 오차도 들어갑니다.

예측 오차 자료의 열입니다. 이름과 순서는 AI팀이 요청한 그대로입니다.

| 열 | 타입 | 빈 칸 | 뜻 | 원본 |
|---|---|---|---|---|
| tenantId | string | N | 지자체 번호 | 배포 설정 |
| stationId | string | N | 대여소 번호 | `forecast.station_id` |
| baseTime | string | N | 예측 기준 시각 | `forecast.base_at` |
| horizonMinutes | integer | N | 예측 구간(분). 30·60·120 | `forecast.horizon_min` |
| forecastVersion | string | N | 예측 모델 버전. 묶음 버전이 아니라 예측값마다 온 버전(D-PRD-29) | `forecast.forecast_model_version` |
| predictedRental | number | N | 기준 시각부터 구간 끝까지의 누적 예측 대여량 | `forecast.expected_rent` |
| actualRental | integer | Y | 같은 구간의 실제 대여 건수 | `forecast_error.actual_rent` |
| predictedReturn | number | N | 누적 예측 반납량 | `forecast.expected_return` |
| actualReturn | integer | Y | 같은 구간의 실제 반납 건수 | `forecast_error.actual_return` |
| predictedInventory | number | N | 구간 끝의 예측 재고. 음수일 수 있음 | `forecast.expected_stock` |
| actualInventory | integer | Y | 구간 끝의 실제 정상 재고. 그 시각 이전의 재고 기록이 없으면 빈 칸 | `forecast_error.actual_stock` |
| truckNetChange | integer | Y | 구간의 트럭 재배치 순재고 변화량. 구간에 완료된 방문의 정상 배치 확정 대수 − 정상 수거 확정 대수. 방문 완료 시각 기준(D-PRD-24) | `forecast_error.truck_net_change` |
| mileageApplied | boolean | Y | 구간과 겹치는 회차에 그 대여소의 마일리지 정책이 대여나 반납 지급을 켰는지. 실제 적립 여부가 아님 | `forecast_error.is_mileage_on` |
| actualAvailable | boolean | N | 실측값을 확보했는지. 오차를 남긴 줄이면 `true`. `false`면 `actualRental`, `actualReturn`, `actualInventory`, `truckNetChange`, `mileageApplied` 다섯 칸만 비우고 예측값은 그대로 적음. 기록을 모으기 전의 구간이거나, 이 날짜의 자료를 읽을 때까지 이벤트가 밀려 계산하지 못한 구간 등(D-PRD-44) | `forecast_error` 행이 있는지 |

```text
tenantId,stationId,baseTime,horizonMinutes,forecastVersion,predictedRental,actualRental,predictedReturn,actualReturn,predictedInventory,actualInventory,truckNetChange,mileageApplied,actualAvailable
001,001-0193d4e7-1da0-7fa4-a501-f4c7b1632001,2026-12-18T08:10:00+09:00,30,fc-2026-12-10,4.25,5,1.5,1,0.25,4,4,true,true
001,001-0193d4e7-1da0-7fa4-a501-f4c7b1632001,2026-12-18T08:10:00+09:00,60,fc-2026-12-10,8.1,,3.4,,-1.7,,,,false
```

대여소 기준정보 파일의 열입니다. `stationName`의 이름만 (안)이고 나머지는 AI팀과 합의했습니다(12/28, 12/30). 담당 센터와 공개 자료 번호는 끝에 더한 열입니다.

| 열 | 타입 | 빈 칸 | 뜻 | 원본 |
|---|---|---|---|---|
| stationId | string | N | 대여소 번호 | `station_copy.station_id` |
| stationName | string | N | 대여소 이름. station이 준 원문 그대로이고 길이를 자르지 않음 | `station_copy.station_name` |
| latitude | number | N | 위도 | `station_copy.latitude` |
| longitude | number | N | 경도 | `station_copy.longitude` |
| capacity | integer | N | 거치대 수 | `station_copy.rack_count` |
| operating | boolean | N | 운영 여부. 대여소 운영 상태가 `OPERATING`이면 `true` | `station_copy.status` |
| changedAt | string | N | 변경 적용 시각. station이 준 그 버전의 `changedAt`(EV-STN-01, API-STN-16). 담당 센터나 공개 자료 번호만 바뀌면 그대로임 | `station_copy.changed_at` |
| centerId | string | Y | 담당 센터 번호. 모르면 빈 칸(D-PRD-33) | `station_copy.center_id` |
| stationNo | string | Y | 대여소 공개 자료 번호(예: 서울 `102`, 대전 `ST0003`). 확인된 번호가 없으면 빈 칸 | `station_copy.station_no` |

```text
stationId,stationName,latitude,longitude,capacity,operating,changedAt,centerId,stationNo
001-0193d4e7-1da0-7fa4-a501-f4c7b1632001,망원역 1번출구 앞,37.5556488,126.9106293,15,true,2026-12-20T10:00:00+09:00,0193d4e7-1da0-7fa4-a501-f4c7b1632051,102
001-0193d4e7-1da0-7fa4-a501-f4c7b1632002,새 대여소,37.5549500,126.9108350,14,true,2026-12-27T09:00:00+09:00,,
```

AI 서버는 요청의 `baseTime`이 04:00(안) 이후면 그날까지, 이전이면 전날까지의 파일 가운데 가장 최근 것을 씁니다. 그래서 03:50(안) 뒤에는 그날 파일을 올리지 않고 지난 날짜의 파일도 새로 만들지 않습니다. 그래야 AI 서버의 여러 pod가 같은 파일을 고릅니다. 파일이 올라오지 않은 날에는 앞의 파일을 계속 쓰므로 올린 파일을 자동으로 지우지 않습니다(D-PRD-23). 담당 센터나 공개 자료 번호가 언제 바뀌었는지는 파일의 날짜로 압니다.

## 4. 보내는 이벤트

공통 봉투와 규칙은 공통 규격 4.2·4.3을 따릅니다. 토픽의 `{tenantId}`는 이 배포의 지자체 번호이고 예시는 `001`입니다. EV-PRD-01은 마일리지 호출의, EV-PRD-02·03은 트럭 호출의 `refresh_call`을 끝내는 조건부 갱신과 같은 트랜잭션에서 `outbox_event`에 넣습니다(D-PRD-39). EV-COM-01은 세 호출이 모두 끝나 `refresh_run`을 닫는 갱신과 함께, 내보내기 실패의 EV-COM-01은 `export_run`을 끝내는 갱신과 함께 넣습니다. 실패한 호출은 이벤트를 넣지 않고 직전 결과를 다시 넣지도 않습니다(D-PRD-06). 재고 기준을 저장한 전체 계획만 예외로, 목표가 모두 보류돼 실패로 세더라도 EV-PRD-02를 넣습니다(D-PRD-42). 아웃박스의 재전송은 처음의 `eventId`와 본문을 그대로 씁니다.

같은 회차라도 EV-PRD-01과 EV-PRD-02·03은 따로 나가고, 한쪽만 올 수 있습니다. `policySeq`는 EV-PRD-01이 마일리지 API의 순번, EV-PRD-02·03이 트럭 API의 순번이라 서로 비교하지 않습니다. 정책 번호와 정책 모델 버전은 담지 않습니다(D-PRD-11). 받는 서비스는 저마다 적용 결과를 따로 기록합니다.

<a id="ev-prd-01" name="ev-prd-01"></a>

### 4.1 EV-PRD-01 마일리지 정책

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `{tenantId}.prediction.mileage-policy` | tenantId | 1 | F-PRD-05 예측 갱신 6단계. 마일리지 호출이 성공한 회차마다 지자체 한 건. 모든 대여소가 보류돼 실패한 회차(E1)와 대상 대여소가 없는 회차(E4)에는 보내지 않음 | mileage(F-MIL-05 마일리지 대상 대여소 판정) |

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| tenantId | string | Y | 지자체 번호. 봉투와 같음 |
| baseAt | string | Y | 예측 기준 시각 |
| policySeq | integer | Y | 마일리지 API의 정책 순번. 1 이상. 지자체 단위로 부를 때마다 1씩 오름. 이 이벤트의 모든 대여소가 같은 순번 |
| validFrom | string | Y | 유효 구간의 시작(포함). 예측 기준 시각과 같음. 응답을 예측 기준 시각이 지난 뒤에 받았으면 prediction이 결과를 저장한 시각. 예측 기준 시각보다 이르지 않음(D-PRD-19) |
| validUntil | string | Y | 유효 구간의 끝(제외). 다음 10분(안) 경계(예측 기준 시각 + 10분) |
| stations | object[] | Y | 예측 대상 대여소 전부. 대여소마다 한 번 |
| stations[].stationId | string | Y | 대여소 번호 |
| stations[].isHeld | boolean | Y | AI가 금액을 정하지 못했는지. true면 아래 네 값이 null이고 지급은 0P. false면 네 값이 모두 있음 |
| stations[].isRentPaid | boolean | N | 대여 지급 여부. false는 AI가 0P로 정한 것. 보류면 null |
| stations[].rentAmount | integer | N | 대여 지급 금액(P). 0 이상. 지급 안 함이면 0, 보류면 null |
| stations[].isReturnPaid | boolean | N | 반납 지급 여부. 보류면 null |
| stations[].returnAmount | integer | N | 반납 지급 금액(P). 0 이상. 지급 안 함이면 0, 보류면 null |

- AI가 보류한 대여소, 응답에 없거나 값이 규칙에 어긋난 대여소(F-PRD-05 E7), 담당 센터를 몰라 입력에서 뺀 대여소(E9)는 `isHeld=true`로 담습니다. mileage가 대여소 수로 나누는 월 예산 배정(Mileage F-MIL-10)이 틀어지지 않게 빼지 않고 담는 것입니다(D-PRD-41). 보류 사유는 담지 않고 관리자 조회(API-PRD-02~04)로 보여 줍니다. 금액은 AI가 준 값 그대로이고 prediction이 고치지 않습니다
- '현황 없음' 센터의 대여소도 마일리지는 정상으로 옵니다(D-PRD-21)
- 순서: mileage는 지자체마다 더 큰 `policySeq`만 반영하고 같거나 작은 것은 버립니다(NF-PRD-04). 빠진 회차는 다시 보내지 않습니다. mileage는 유효 구간이 지난 정책의 신규 적용을 멈춥니다
- 이어짐과 소급: 보통은 직전 정책의 `validUntil`과 이 정책의 `validFrom`이 같아 빈 시간이 없습니다. 이벤트는 경계 시각이 조금 지나 도착하지만 `validFrom`은 경계 시각이므로, 경계 뒤에 시작한 대여와 확정된 반납은 이 정책으로 판정합니다. 마일리지 호출이 실패하면 그 10분에는 유효한 정책이 없고, 응답이 늦은 회차는 경계부터 `validFrom` 전까지가 빕니다. 빈 시간의 대여와 반납은 적립 대상이 아니며 나중에 소급하지 않습니다. mileage는 대여 시작 시각과 반납 확정 시각을 `validFrom ≤ 시각 < validUntil`로 비교합니다. 경계 직후 이 이벤트보다 먼저 처리된 반납을 어떻게 할지는 7장에 남깁니다

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1632301",
  "eventType": "EV-PRD-01",
  "schemaVersion": 1,
  "occurredAt": "2026-12-19T08:10:00+09:00",
  "tenantId": "001",
  "payload": {
    "tenantId": "001",
    "baseAt": "2026-12-19T08:10:00+09:00",
    "policySeq": 1250,
    "validFrom": "2026-12-19T08:10:00+09:00",
    "validUntil": "2026-12-19T08:20:00+09:00",
    "stations": [
      {"stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001", "isHeld": false, "isRentPaid": false, "rentAmount": 0, "isReturnPaid": true, "returnAmount": 100},
      {"stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632002", "isHeld": false, "isRentPaid": false, "rentAmount": 0, "isReturnPaid": false, "returnAmount": 0},
      {"stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632003", "isHeld": true, "isRentPaid": null, "rentAmount": null, "isReturnPaid": null, "returnAmount": null}
    ]
  }
}
```

<a id="ev-prd-02" name="ev-prd-02"></a>

### 4.2 EV-PRD-02 재배치 전체 계획

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `{tenantId}.prediction.relocation-plan` | centerId | 1 | F-PRD-05 예측 갱신 6단계. 전체 계획 응답마다(2시간 경계와 그 밖의 전체 계획 회차 모두, D-PRD-34) 센터 한 건. 트럭 목표가 모두 보류돼도 재고 기준이 있으면 보냄(D-PRD-42). 재고 기준을 하나도 저장하지 못한 센터는 보내지 않음(E7) | field-ops(F-FOP-09) |

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| tenantId | string | Y | 지자체 번호. 봉투와 같음 |
| centerId | string | Y | 센터 번호 |
| planId | string | Y | 계획 번호. AI가 준 값. 40자 이하 |
| baseAt | string | Y | 이 계획을 받은 회차의 예측 기준 시각 |
| policySeq | integer | Y | 트럭 API의 정책 순번. 1 이상. EV-PRD-03과 한 순번을 이어 씀 |
| validFrom | string | Y | 재고 기준 적용 구간의 시작(포함). AI가 준 값이고 이 회차의 예측 기준 시각과 같음. 이벤트는 그보다 조금 늦게 도착함 |
| validUntil | string | Y | 적용 구간의 끝(제외). 2시간(안). 정기 경계가 아닌 회차에 받은 계획은 그 회차의 예측 기준 시각부터 다음 정기 경계까지라 더 짧음(F-PRD-05 E5, D-PRD-34) |
| initialTargetUntil | string | Y | 초기 트럭 목표의 유효 시각. 다음 10분(안) 경계(예측 기준 시각 + 10분). 목표가 모두 보류된 센터에도 항상 값이 있음. 초기 방향·목표는 받은 때부터 이 시각 전까지만 씀 |
| stations | object[] | Y | 재고 기준이 있는 대여소 전부. 대여소마다 한 번 |
| stations[].stationId | string | Y | 대여소 번호 |
| stations[].minStock | integer | Y | 최소 재고. `0 ≤ 최소 ≤ 적정 ≤ 최대 ≤ 거치대 수` |
| stations[].optimalStock | integer | Y | 적정 재고 |
| stations[].maxStock | integer | Y | 최대 재고 |
| stations[].direction | string | N | 초기 방향. DEPLOY 배치, COLLECT 수거, NONE 없음. 목표가 보류되거나 빠졌으면 null |
| stations[].truckTargetStock | integer | N | 초기 트럭 목표 재고. 0 이상. 재고 기준의 범위 밖일 수 있음(D-PRD-07). 방향이 NONE이거나 null이면 null |

- 재고 기준이 없거나 규칙에 어긋난 대여소와 응답에 없는 대여소는 `stations`에 넣지 않습니다. 재고 기준은 맞고 초기 목표만 보류됐거나 어긋난 대여소는 `direction`을 null로 담습니다. 뺀 것과 null을 `NONE`으로 바꿔 보내지 않습니다(D-PRD-17). field-ops는 이 둘을 작업 취소의 근거로 쓰지 않고, null이면 재고 기준으로 기존 규칙에 따라 판단합니다. 보류 사유는 담지 않습니다(D-PRD-41)
- 재고 기준을 하나도 받지 못한 센터에는 이 이벤트를 보내지 않고, 앞서 보낸 계획이 무효라고 따로 알리지도 않습니다. field-ops는 이미 받은 재고 기준을 `validUntil` 전까지 기존 규칙에 쓰고(FieldOps F-FOP-09 E4), 그 뒤에는 API-PRD-07로 한 번 물어 `NO_PLAN`이면 새 일반 작업을 보류합니다(F-FOP-09 E5). prediction은 그 센터의 계획을 바로 지우므로, `validUntil` 전에 API-PRD-07을 불러도 `NO_PLAN`입니다(D-PRD-34)
- 전체 계획 회차에 '현황 없음'이던 센터는 모든 대여소의 `direction`이 null입니다. 현황을 다시 받으면 다음 회차의 EV-PRD-03부터 목표가 갑니다. 전체 계획을 다시 요청하지 않습니다(F-PRD-05 E8, D-PRD-21)
- 순서: 메시지 키는 센터 번호이지만 계획과 목표는 토픽이 다르고 회차마다 따로 저장하므로 도착 순서는 보장하지 않습니다(공통 규격 4.3의 7번). field-ops는 센터마다 더 큰 `policySeq`만 반영하고, 지금 유효한 계획 번호와 다른 목표는 반영하지 않습니다(FieldOps F-FOP-09 E1). 놓친 계획은 prediction이 다시 보내지 않고 field-ops가 API-PRD-07로 한 번 받아 갑니다(D-PRD-14)

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1632302",
  "eventType": "EV-PRD-02",
  "schemaVersion": 1,
  "occurredAt": "2026-12-19T08:00:00+09:00",
  "tenantId": "001",
  "payload": {
    "tenantId": "001",
    "centerId": "0193d4e7-1da0-7fa4-a501-f4c7b1632051",
    "planId": "plan-20261219-0800",
    "baseAt": "2026-12-19T08:00:00+09:00",
    "policySeq": 1249,
    "validFrom": "2026-12-19T08:00:00+09:00",
    "validUntil": "2026-12-19T10:00:00+09:00",
    "initialTargetUntil": "2026-12-19T08:10:00+09:00",
    "stations": [
      {"stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001", "minStock": 5, "optimalStock": 10, "maxStock": 18, "direction": "DEPLOY", "truckTargetStock": 8},
      {"stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632002", "minStock": 4, "optimalStock": 8, "maxStock": 15, "direction": "NONE", "truckTargetStock": null},
      {"stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632003", "minStock": 3, "optimalStock": 6, "maxStock": 12, "direction": null, "truckTargetStock": null}
    ]
  }
}
```

<a id="ev-prd-03" name="ev-prd-03"></a>

### 4.3 EV-PRD-03 재배치 전체 목표

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `{tenantId}.prediction.truck-targets` | centerId | 1 | F-PRD-05 예측 갱신 6단계. 전체 목표 응답마다 센터 한 건. 모든 대여소의 목표가 보류되거나 빠진 센터(E7. '현황 없음' 센터 E8과 유효한 계획이 없는 센터 포함), 계획 번호가 지금 유효한 계획과 다른 센터(E6)에는 보내지 않음 | field-ops(F-FOP-09) |

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| tenantId | string | Y | 지자체 번호. 봉투와 같음 |
| centerId | string | Y | 센터 번호 |
| planId | string | Y | 이 목표가 속한 계획 번호. 지금 유효한 계획과 같음 |
| baseAt | string | Y | 예측 기준 시각 |
| policySeq | integer | Y | 트럭 API의 정책 순번. 1 이상. EV-PRD-02와 한 순번을 이어 씀 |
| validFrom | string | Y | 유효 구간의 시작(포함). 예측 기준 시각과 같음. 응답을 그 뒤에 받았으면 prediction이 결과를 저장한 시각(D-PRD-19) |
| validUntil | string | Y | 유효 구간의 끝(제외). 다음 10분(안) 경계 |
| stations | object[] | Y | 목표가 보류되지 않은 대여소 전체. 직전 회차와 같아도 매번 전부. 대여소마다 한 번 |
| stations[].stationId | string | Y | 대여소 번호 |
| stations[].direction | string | Y | DEPLOY 배치, COLLECT 수거, NONE 없음 |
| stations[].truckTargetStock | integer | N | 트럭 목표 재고. 0 이상. 재고 기준의 범위 밖일 수 있음(D-PRD-07). 방향이 NONE이면 null |

- 작업 번호는 담지 않습니다. 목표가 보류됐거나, 응답에서 빠졌거나, 중복·값 오류인 대여소는 `NONE`으로 채우지 않고 뺀 채로 보냅니다('없음'과 보류·누락은 다름, R-PRD-05·06). field-ops는 빠진 대여소를 재고 기준으로 기존 규칙에 따라 판단합니다
- 순서: field-ops는 센터마다 더 큰 `policySeq`이고 `planId`가 지금 유효한 계획과 같을 때만 반영합니다. 한 회차가 빠져도 다음 회차 하나로 따라잡으므로 prediction은 빠진 회차를 다시 보내지 않습니다

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1632303",
  "eventType": "EV-PRD-03",
  "schemaVersion": 1,
  "occurredAt": "2026-12-19T08:10:00+09:00",
  "tenantId": "001",
  "payload": {
    "tenantId": "001",
    "centerId": "0193d4e7-1da0-7fa4-a501-f4c7b1632051",
    "planId": "plan-20261219-0800",
    "baseAt": "2026-12-19T08:10:00+09:00",
    "policySeq": 1250,
    "validFrom": "2026-12-19T08:10:00+09:00",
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
| `{tenantId}.prediction.ops-alert-requested` | causeId | 1 | F-PRD-05 예측 갱신의 세 호출이 모두 끝났을 때 E2(중단이 된 API가 있음, 첫 성공 전의 실패가 이어진 API가 있음), 6단계(중단에서 최신으로 돌아온 API가 있음). 종류마다 회차에 한 건이고 해당하는 API를 모두 담음(D-PRD-36). F-PRD-08 AI팀 자료 내보내기 E1·E4(같은 자료가 이틀(안) 이어 실패) | notification(ROOT 운영 채널) |

항목은 공통 설계 10.3의 여덟 가지이고 이름은 [Bike API 명세서 4.4](../bike/Bike_API명세서.md#ev-com-01)와 같게 맞췄습니다.

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| alertType | string | Y | PRD_REFRESH_STOPPED 예측 갱신 중단, PRD_REFRESH_RECOVERED 예측 갱신 복구, PRD_FIRST_REFRESH_FAILED 첫 예측 실패, PRD_EXPORT_FAILED AI팀 자료 내보내기 실패(D-PRD-36) |
| target | string | Y | ROOT 고정 |
| occurredAt | string | Y | 세 호출이 모두 끝나 회차를 닫은 시각이나 내보내기를 끝낸 시각. 세 호출이 모두 예측 기준 시각 전에 실패하면 `businessId`보다 앞설 수 있음 |
| validUntil | string | Y | 발송 유효 시각. `occurredAt`에서 24시간(안) 뒤. 재전송으로 늘리지 않음 |
| priority | string | Y | 급한 정도. PRD_REFRESH_STOPPED·PRD_FIRST_REFRESH_FAILED는 URGENT 즉시, PRD_REFRESH_RECOVERED·PRD_EXPORT_FAILED는 NORMAL 보통 |
| causeId | string | Y | 원인 번호. 경보를 넣을 때마다 하나 만든 UUIDv7 |
| businessId | string | Y | 상태를 바꾸거나 경보 조건이 찬 회차의 예측 기준 시각(ISO 8601 문자열). `refresh_run`의 키. PRD_EXPORT_FAILED는 `{자료 종류}:{대상 날짜}`(예: `STATION_MASTER:2026-12-28`), `export_run`의 키 |
| params | object | Y | 문구에 필요한 값 |
| params.tenantId | string | Y | 지자체 번호. 봉투와 같음 |
| params.apis | object[] | N | PRD_REFRESH_STOPPED·PRD_REFRESH_RECOVERED·PRD_FIRST_REFRESH_FAILED에만. 이번 회차에 그 일이 생긴 API. 1~3개, FORECAST, MILEAGE, TRUCK 순서 |
| params.apis[].api | string | Y | FORECAST 수요 예측, MILEAGE 마일리지, TRUCK 트럭 |
| params.apis[].lastSuccessBaseAt | string | N | 중단이면 그 API가 마지막으로 성공한 예측 기준 시각, 복구면 이번에 성공한 예측 기준 시각 |
| params.apis[].firstFailedBaseAt | string | N | 첫 예측 실패에만. 그 API가 처음 실패한 회차의 예측 기준 시각 |
| params.apis[].reason | string | N | 중단과 첫 예측 실패에만. 이번 회차의 실패 사유(`refresh_call.reason`. 예: `API_ERROR`, `NO_RESULT`, `NO_CENTER`, `STOCK_LAGGED`) |
| params.exportType, params.targetDate | string | N | PRD_EXPORT_FAILED에만. 자료 종류(FORECAST_ERROR, STATION_MASTER)와 대상 날짜(`YYYY-MM-DD`) |

- 한 번만: 호출을 끝낼 때 `prediction_api_state`를 중단으로 바꾸거나, 중단에서 최신으로 돌리거나, 첫 실패 경보를 보낸 시각을 남긴 갱신의 바뀐 행이 1이면 그 호출의 `refresh_call.alert_type`에 종류를 적습니다(ERD 3.22·3.23). 세 호출이 모두 끝나면 `refresh_run`을 끝남으로 바꾼 갱신의 바뀐 행이 1인 쪽만 종류별로 모아 한 건씩 넣습니다. 내보내기 실패는 `export_run`을 실패로 바꾼 갱신의 바뀐 행이 1이고, 바로 전날 치도 성공하지 못했고, `prediction_state`에 그 자료의 경보를 보낸 날을 오늘로 바꾼 갱신의 바뀐 행이 1일 때만 넣습니다. 그래서 같은 날 두 날짜가 실패로 끝나도 자료마다 하루 한 번입니다(ERD 3.21). 지연과 일부 대여소의 보류는 경보를 내지 않습니다. 갱신 중단 기준은 API마다, 시각이 아니라 예측 기준 시각끼리 비교하므로(이번 회차 − 그 API가 마지막으로 성공한 회차 ≥ 30분(안)) 08:00 뒤로 계속 실패하면 08:30 회차가 끝날 때 한 번 냅니다. 먼저 중단된 API가 있는 채로 다른 API가 나중에 중단되면 그 회차에 그 API만 담아 한 건을 더 냅니다

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1632304",
  "eventType": "EV-COM-01",
  "schemaVersion": 1,
  "occurredAt": "2026-12-19T08:30:00+09:00",
  "tenantId": "001",
  "payload": {
    "alertType": "PRD_REFRESH_STOPPED",
    "target": "ROOT",
    "occurredAt": "2026-12-19T08:30:00+09:00",
    "validUntil": "2026-12-20T08:30:00+09:00",
    "priority": "URGENT",
    "causeId": "0193d4e7-1da0-7fa4-a501-f4c7b1632305",
    "businessId": "2026-12-19T08:30:00+09:00",
    "params": {
      "tenantId": "001",
      "apis": [
        {"api": "MILEAGE", "lastSuccessBaseAt": "2026-12-19T08:00:00+09:00", "reason": "API_TIMEOUT"}
      ]
    }
  }
}
```

## 5. 받는 이벤트

컨슈머 그룹은 `prediction-{지자체 번호}`(예: `prediction-001`)입니다. payload는 보내는 서비스의 명세서가 정합니다. rental, field-ops, station, tenant의 필드는 네 API 명세서의 이름입니다. `processed_event`는 쓰지 않고 업무 번호와 차수·버전으로 중복과 순서를 가립니다(ERD 5장). 자기 지자체가 아닌 이벤트는 저장 전에 버립니다. 필수 값이 없거나 범위를 벗어나는 등 계약과 다른 이벤트는 저장하지 않고 바로 실패 토픽으로 보냅니다. EV-TNT-02는 변경 종류와 값이 맞는지도 봅니다. 예정 등록·교체는 `reservation`이 있고 그 번호가 `changeNo`와 같아야 하고, 예정 취소는 `reservation`이 없어야 하고, 적용 확정은 `appliedNo`가 `changeNo`와 같아야 합니다. 어긋난 값을 반영하면 있던 예정이 지워지고 같은 번호로는 되살릴 수 없기 때문입니다.

| 이벤트·원본 링크 | 발행 서비스 | 사용하는 필드 | 중복·순서 판정 | 처리 기능·누락 복구 |
|---|---|---|---|---|
| [EV-RNT-05 대여소별 재고 변경](../rental/Rent_API명세서.md#ev-rnt-05) · `{tenantId}.rental.station-stock-changed` | 지역 rental | `stationId`, `availableCount`(→ `stock_count`), `stockSeq`, `changedAt`, `isResend` | 같은 대여소의 같은 `stockSeq`는 이력에 한 번만 남김(`pk_stock_history`). 최신 재고는 `stockSeq`가 더 클 때만 바꿈. 늦게 온 작은 차수는 이력에만 남김. `isResend`가 참이면 같은 차수라도 받은 수량으로 맞춤. 새 이벤트 번호로 오므로 이벤트 번호로 거르지 않음(Rent D-RNT-155) | F-PRD-03 재고·이용 기록 남기기 1단계. 대여소 사본에 없는 대여소도 기록은 남김(E1). 누락은 rental이 1시간(안)마다 다시 세어 보내는 것으로 채움(Rent F-RNT-30 대여소별 재고 다시 보내기). 처리가 밀린 회차에는 예측 API를 부르지 않음(F-PRD-05 E13) |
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
| F-PRD-05 예측 갱신 E1(예측 API 무응답·오류·형식 오류·적용할 결과 없음) | 네트워크 오류·30초 무응답·500·503은 그 API만 같은 요청 번호로 한 번 다시 시도. 그 밖에는 바로 실패. 그 호출을 FAILED(`API_TIMEOUT`·`API_ERROR`·`BAD_RESPONSE`·`NO_RESULT`)로 남기고 그 API가 최신이었으면 지연으로 둠. 첫 성공 전이면 예측 상태는 null 그대로이고, 이미 지연이나 중단이면 E2에 따름. 그 API의 이벤트 없음. 나머지 API는 그대로 저장·발행. API-PRD-05의 `calls[]`로 보임 |
| F-PRD-05 예측 갱신 E2(갱신 중단 기준 지남) | 그 API를 중단으로 두고, 회차를 닫을 때 이번에 중단된 API를 모아 EV-COM-01(`PRD_REFRESH_STOPPED`) 한 번. 첫 성공 전이면 예측 상태는 만들지 않고 그 API가 처음 실패한 회차에서 30분(안)이 지났을 때 EV-COM-01(`PRD_FIRST_REFRESH_FAILED`) 한 번 |
| F-PRD-05 예측 갱신 E3(다른 pod가 이미 잡음, 앞 회차가 안 끝남) | 이미 잡힌 회차면 이번 실행을 끝냄. 끝나지 않은 앞 회차는 진행 중인 호출만 FAILED(`ABANDONED`)로 닫고 이번 회차는 진행. 이미 저장한 호출은 SUCCEEDED로 남음. 닫힌 호출의 늦은 응답은 저장·발행하지 않음(D-PRD-18) |
| F-PRD-05 예측 갱신 E4(예측 대상 대여소 없음) | 예측 API를 부르지 않고 세 호출을 SUCCEEDED(`NO_TARGET_STATION`). 이벤트 없음 |
| F-PRD-05 예측 갱신 E5(전체 계획을 요청했는데 재고 기준을 하나도 받지 못함) | 트럭 호출은 E1과 같이 FAILED. 다음 회차에 전체 계획을 다시 요청. 받으면 EV-PRD-02의 `validUntil`은 다음 정기 경계. 2시간 경계였으면 그동안 API-PRD-07은 NO_PLAN |
| F-PRD-05 예측 갱신 E6(트럭 목표의 계획 번호 불일치) | 그 센터의 EV-PRD-03을 보내지 않고 누락(`PLAN_MISMATCH`)으로 남김. 다음 회차에 지자체 전체를 전체 계획으로 다시 요청. 트럭 호출은 `isPartial=true` |
| F-PRD-05 예측 갱신 E7(응답에 없거나 검증에서 버린 대여소) | 그 대여소만 빼고 `refresh_omission`에 남김. 마일리지면 EV-PRD-01에 `isHeld=true`로 담고, 트럭 목표면 EV-PRD-03에서 빼거나 EV-PRD-02의 `direction`을 null로 담음. 재고 기준이 하나도 없는 센터는 EV-PRD-02를 보내지 않음. field-ops는 이미 받은 재고 기준을 적용 구간이 끝날 때까지 기존 규칙에 씀(D-PRD-34). 그 호출은 `isPartial=true` |
| F-PRD-05 예측 갱신 E8('현황 없음'으로 보낸 센터) | 그 센터를 `refresh_omission`에 `NO_OPS`·`STALE_OPS`로 남기고 `noOpsCenterCount`에 셈. AI가 그 센터의 트럭 목표만 보류하므로 EV-PRD-01에는 영향이 없고, EV-PRD-02에는 `direction`이 null, EV-PRD-03은 보내지 않음. 모든 센터가 이런 상태면 트럭 호출이 FAILED(`NO_RESULT`) |
| F-PRD-05 예측 갱신 E9(담당 센터를 모르는 대여소) | 요청에서 빼고 `refresh_omission`에 `NO_CENTER`로 남김. EV-PRD-01에는 `isHeld=true`. 남은 대여소가 하나도 없으면 예측 API를 부르지 않고 세 호출을 FAILED(`NO_CENTER`). 지연·중단·경보는 E1·E2와 같음 |
| F-PRD-05 예측 갱신 E10(경계 시각을 기다리는 동안 pod가 꺼짐) | 저장하지 못한 응답을 버림. 다음 회차가 진행 중인 호출을 FAILED(`ABANDONED`)로 닫음. 그 호출의 이벤트 없음 |
| F-PRD-05 예측 갱신 E11(묶음 버전을 받지 못함) | 예측 API를 부르지 않고 세 호출을 FAILED(`NO_BUNDLE`). 이벤트 없음. 지연·중단·경보는 E1·E2와 같음 |
| F-PRD-05 예측 갱신 E12(저장할 목표가 없고 재고 기준만 있음) | 재고 기준을 저장하고 EV-PRD-02를 `direction` null로 보냄. 트럭 호출은 FAILED(`NO_RESULT`)이고 `standardStationCount`가 0보다 큼. 트럭의 예측 상태와 경보는 E1·E2와 같음. API-PRD-01의 `baseAt`이 바뀜 |
| F-PRD-05 예측 갱신 E13(재고·이용 이벤트를 다 처리하지 못함, 소비 위치를 확인하지 못함) | 20초(안)까지 5초(안)마다 다시 보고 따라잡으면 부름. 그래도 재고 이벤트가 밀렸으면 예측 API를 부르지 않고 세 호출을 FAILED(`STOCK_LAGGED`). 이벤트 없음. 지연·중단·경보는 E1·E2와 같음 |
| F-PRD-05 예측 갱신 E14(재고·이용 이벤트를 다 처리하지 못했거나 소비 위치를 확인하지 못한 회차의 7단계) | 예측 오차를 남기지 않음. 호출의 상태와 이벤트는 그대로이고 경보 없음. 그동안 API-PRD-06의 `coverageRate`가 낮아지고, 따라잡은 뒤의 첫 회차가 이어서 계산하면 다시 오름 |
| F-PRD-05 예측 갱신 1단계(지자체 상태가 대상 아님) | 회차를 SKIPPED(`TENANT_NOT_TARGET`)로 남김. 호출 기록 없음. 이벤트 없음 |
| F-PRD-07 대여소 사본 대조 E1(station 무응답, 읽을 수 없는 응답) | 지금 사본을 그대로 쓰고 1시간(안) 뒤 다시. `copy_sync_run`에 FAILED |
| F-PRD-07 대여소 사본 대조 E2(계약과 다른 값, 응답에 없거나 버전 목록보다 낮은 버전으로 온 대여소) | 계약과 다른 대여소만 빼고, 받은 것 가운데 사본보다 새 값은 반영. API-STN-15의 목록에 계약과 다른 줄이 있거나, 반영을 마친 사본의 버전이 그 목록의 버전보다 낮은 대여소가 있으면 `copy_sync_run`에 FAILED, 1시간(안) 뒤 다시 |
| F-PRD-07 대여소 사본 대조 E3(대조하던 pod가 꺼짐) | 시작한 지 1시간(안)이 지나면 그 시도를 FAILED로 닫고 다음 시도 |
| F-PRD-07 대여소 사본 대조 E4(지자체 사본이 없는데 tenant 무응답) | `copy_sync_run`에 `tenant_result = NO_RESPONSE`. 대여소 대조가 SUCCEEDED여도 1시간(안) 뒤 다시 |
| F-PRD-08 AI팀 자료 내보내기 E1(객체 보관처에 올리지 못함) | `export_run`에 FAILED. 바로 전날 치도 성공하지 못했으면 EV-COM-01(`PRD_EXPORT_FAILED`). 자료마다 하루 한 번. 예측 오차 자료는 다음 날 실행 때 최근 7일(안) 안의 실패한 날짜를 다시 만듦. 대여소 기준정보는 다시 만들지 않고 다음 날 파일에 담음. 예측 갱신과 조회에는 영향 없음 |
| F-PRD-08 AI팀 자료 내보내기 E2(대상 날짜에 예측값 없음), 3단계(대여소 사본 변경 없음, 사본이 비어 있음) | 머리줄만 있는 파일을 올리고 SUCCEEDED. 대여소 기준정보 파일은 만들지 않고 NO_CHANGE |
| F-PRD-08 AI팀 자료 내보내기 E3(integration 무응답·오류·잘못된 응답) | 저장한 대여소 공개 자료 번호를 고치지 않고 마지막 값으로 파일을 만듦. field-ops가 답하지 않으면 담당 센터도 마지막 값. `export_run`은 이 이유로 실패하지 않고, WARN 로그를 남김 |
| F-PRD-08 AI팀 자료 내보내기 E4(03:50(안)까지 올리지 못함) | 올리지 않고 `export_run`에 FAILED. 경보는 E1과 같음. 다음 날 파일에 담음 |
| F-PRD-08 AI팀 자료 내보내기 E5(실행하지 못해 기록이 없는 날) | 예측 오차 자료는 다음 실행 때 최근 7일(안) 안의 것을 만들고 `export_run`에 남김. 이것과 이번 대상 날짜가 모두 실패하면 경보는 E1과 같음. 대여소 기준정보는 지난 날짜를 만들지 않음 |
| Gateway의 거절 | 지자체 번호 누락·형식 오류 400, 없는 지자체 404 `GWY_TENANT_NOT_FOUND`, 철거된 지역 410 `GWY_TENANT_REMOVED`(Gateway D-GWY-14), 로그인 401, 역할 403, 요청 한도 429. 코드의 원본은 Gateway |

## 7. 미정

| 질문 | 영향받는 API·이벤트 | 협의 대상 | 확정 시점 |
|---|---|---|---|
| 거치대 수가 바뀐 대여소는 다음 대여소 기준정보 파일이 반영될 때까지(최대 하루) `CAPACITY_MISMATCH`로 보류돼 마일리지가 0P가 됨. AI가 요청에 담은 `capacity`를 그대로 쓸 수 있는지 | 3.3, EV-PRD-01·02·03 | AI팀 | 예측 API 연동 시험 전 |
| 내보내는 파일의 S3 버킷 이름, AI팀 읽기 계정, 예측 오차 자료의 90일 삭제안. 경로와 권한은 정해짐([공통 설계](../공통_설계문서.md) 10.4) | 3.4 | 인프라팀, AI팀 | 내보내기 구현 전 |
| 예측 오차 자료의 값 표기(안) | 3.4 | AI팀 | 내보내기 구현 전 |
| 예측 오차 집계를 긴 기간으로 보는 방법. 지금은 조회할 때마다 예측값을 모두 읽어 8초(안)를 넘으면 503. 날짜별 합계를 하루 한 번 저장해 두고 더하는 방안을 제안함 | API-PRD-06 | 규성 | 대여소 전체로 부하를 측정한 뒤 |
| 10분 경계 직후에 확정된 반납의 이벤트가 그 회차의 EV-PRD-01보다 먼저 처리될 때의 판정. 유효한 정책을 찾지 못해 적립 없음으로 굳지 않게 mileage가 잠시 뒤 다시 판정하는 방안을 제안함 | EV-PRD-01 | 창일(mileage) | Mileage 적립 판정 구현 때 |
| 시민 지도 조회의 대여소 200곳(안) 상한과 조회 전용 POST. 앱이 station 지도 조회 결과를 나눠 보내야 함 | API-PRD-01 | 앱, 환우(station) | 지도 연동 시험 전 |
| EV-PRD-01의 크기. 대여소 2,700곳이면 한 건이 수백 KB라 토픽의 최대 메시지 크기를 확인해야 함 | EV-PRD-01·02 | 인프라팀 | 부하 측정 전 |
| 운영 경보의 발송 유효 시각 24시간(안). 종류 코드와 항목 이름은 notification이 그대로 읽음(Notification API 명세서 5.4). 더한 두 종류(`PRD_FIRST_REFRESH_FAILED`, `PRD_EXPORT_FAILED`)와, 중단·복구의 `params.lastSuccessBaseAt`이 `params.apis[]` 안으로 옮긴 것을 그 목록에 반영해야 함([#251](https://github.com/MoDuTa/backend/issues/251)) | EV-COM-01 | 규성, 한일(notification) | 장애 시험 전 |
