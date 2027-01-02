# 부하 시험 API 호출 자료

- 작성: 2026-12-29 · 고침: 2027-01-02 · 작성자: 규성 · 읽는 사람: k6 스크립트를 만드는 인프라팀
- 쓰는 때: 1/19~20 AWS 부하 시험, 1/8 로컬 연동 확인
- 기준: `develop` 45f8398의 명세와 코드.
- 확인한 것(1/2): 서비스를 로컬에 서울 하나로 띄우고, 로그인부터 Gateway를 거쳐 4장과 6장의 순서를 끝까지 실행했습니다. 5장의 동시 승인, 7장의 조회, 8장의 SQL도 실행했습니다.
- 확인하지 못한 것: 대전, AI 서버를 부르는 예측 갱신, 배송기사 업무로 하는 첫 거치 스캔, 부하를 건 응답 시간.
- 필드의 뜻과 전체 오류 코드는 옮겨 적지 않고 각 API 명세서로 연결합니다. 이 문서와 명세서가 다르면 명세서가 맞습니다.
- "(안)"은 명세서의 제안값, "(제안)"은 이 문서의 제안값입니다.
- 계정, 비밀번호, 토큰은 이 문서에 적지 않습니다. 예시의 `<...>`는 실행할 때 채우는 값입니다.

## 1. 시험과 목표

| 시험 | 재는 것 | 목표 | 부하 |
|---|---|---|---|
| 대여 | API-RNT-01 사전 조회, API-RNT-03 승인, API-RNT-06 결과 확인의 응답 시간 | P99 1초, 3초, 300ms. 중복 대여 0건, 오류율 1% 미만 | 50명(지역당 25명), 30초마다 한 번, 10분, 약 1,000건 |
| 반납 | 잠금 결과를 처음 받은 때부터 알림함에 저장할 때까지 | P99 10초(푸시 제외), 반납 누락 0건 | 대여와 같이 진행 |
| 결제 | API-PAY-01 결제 승인의 응답 시간 | P95 5초, 중복 결제 0건 | 동시 20명, 300건 |
| 예측 | API-PRD-01 포화도 조회의 응답 시간 | 지역별 P95 300ms, 다른 지역 결과 0건, 조회 때문에 생긴 추론 0건 | 50명, 지역별 1,000건 이상 |

대여와 반납은 한 흐름으로 이어서 실행합니다(4장). 반납 시간은 k6가 아니라 DB에 남은 시각으로 잽니다(8.1).

## 2. 공통

### 2.1 주소와 헤더

바깥 주소는 `https://<시험 주소>/api` 뒤에 명세서의 경로를 붙인 것입니다. Gateway가 `/api`를 떼고 서비스로 보냅니다. 아래 표와 예시의 경로에는 `/api`가 빠져 있습니다.

| 헤더 | 넣는 요청 | 값 |
|---|---|---|
| `Authorization` | 로그인이 필요한 모든 요청(`/me`, `/ops`) | `Bearer <access-token>` |
| `X-Tenant-ID` | 지역 서비스로 가는 요청: `/me/rental/**`, `/prediction/**`, `/ops/prediction/**`, `/station/**` | 서울 `001`, 대전 `002`. 앞의 0을 지킨 문자열 |
| `Idempotency-Key` | API-BIL-02 이용권 구매 | 요청 고유값. 만드는 방법은 6장 |
| `Content-Type` | 본문이 있는 요청 | `application/json`. 키 파일을 올리는 API-SIM-01만 `multipart/form-data` |

- 중앙 서비스로 가는 요청(`/account`, `/me/simulator`, `/ops/simulator`, `/me/billing`, `/me/payment`, `/me/rental-history`)에는 `X-Tenant-ID`가 필요 없습니다.
- 지역 서비스로 가는 요청에 `X-Tenant-ID`가 없으면 400 `GWY_TENANT_ID_INVALID`입니다.
- 자전거 번호와 대여 번호의 앞 3자리는 `X-Tenant-ID`와 같아야 합니다. 경로의 번호가 다르면 403 `GWY_TENANT_MISMATCH`, API-RNT-01 본문의 `bikeNo`가 다르면 403 `RNT_TENANT_MISMATCH`입니다.
- `X-User-ID` 같은 이용자 헤더는 Gateway가 붙입니다. k6가 넣어도 지워집니다.

자세한 규칙은 [Gateway API 명세서](../gateway/Gateway_API명세서.md) 1.2~1.5에 있습니다.

### 2.2 로그인과 토큰

| 계정 | API | 토큰 위치 |
|---|---|---|
| 시민 | [API-ACC-08](../account/Account_API명세서.md#api-acc-08) POST `/account/logins/citizen` | `data.session.accessToken`. `data.result`가 `LOGGED_IN`이어야 함 |
| ROOT | [API-ACC-09](../account/Account_API명세서.md#api-acc-09) POST `/account/logins/admin` | `data.accessToken`. `data.sessionType`이 `NORMAL`이어야 함 |

```http
POST /account/logins/citizen HTTP/1.1
Content-Type: application/json

{"loginId":"<Vault에서 받은 아이디>","password":"<Vault에서 받은 비밀번호>","isAutoLogin":false}
```

- **속도**: 로그인은 IP마다 1분 30회까지입니다. 시민과 ROOT의 로그인을 합쳐 셉니다. 1분에 25개씩 보내면 대여용 50개는 약 2분, 결제용 150개는 약 6분 걸립니다. 이 시간은 측정에서 뺍니다. k6의 `setup()`에서 로그인하면 기본 제한 시간 60초를 넘으므로 `setupTimeout`을 늘립니다.
- **유효 시간**: Access 토큰은 30분입니다. 로그인을 마치고 바로 시험하면 다시 받지 않아도 됩니다.
- **토큰이 만료됐을 때**: 다시 로그인하거나 [API-ACC-11](../account/Account_API명세서.md#api-acc-11) 토큰 재발급을 씁니다. 재발급에 쓴 Refresh 토큰은 다시 쓸 수 없습니다. 다시 보내면 세션이 끝나므로 VU 하나에서만 부릅니다.
- **계정마다 세션 하나**: 같은 계정으로 다시 로그인하면 앞의 토큰은 401 `GWY_SESSION_ENDED`가 됩니다. ROOT는 한 번만 로그인해 모든 VU가 같은 토큰을 씁니다. 시험 중에는 아무도 그 ROOT 계정으로 콘솔에 로그인하지 않습니다.
- **결과 파일**: `setup()`이 토큰을 돌려주면 그 값이 `handleSummary()`가 받는 데이터의 `setup_data`에 들어갑니다. 결과를 저장할 때 이 항목을 빼야 토큰이 남지 않습니다. `--http-debug`는 요청 내용을 출력하므로 쓰지 않습니다.

### 2.3 요청 한도와 제한 시간

| 한도 | 값 | 이 시험에서 |
|---|---|---|
| 로그인 | IP마다 1분 30회, IP와 아이디마다 1분 5회. 카운터를 확인할 수 없으면 503 | 1분 25개로 보냄 |
| 대여 사전 조회 | 이용자마다 1분 10회. 지자체가 틀린 요청도 셈 | 30초마다 한 번이면 1분 2회 |
| WAF | IP마다의 요청 수 제한 | 1/19~20 부하 시험 시간에는 전용 부하 발생기의 고정 공인 IP를 집계에서 뺌(12/28 합의). 아래 참고 |
| Gateway 응답 대기 | 결제 승인 15초, 준비 때 쓰는 API-SIM-01 60초(안), 나머지 10초. 넘으면 504 | k6의 제한 시간은 이보다 길게 둠. 20초(제안). API-SIM-01은 k6로 부르지 않으며, 70초(제안)로 따로 둠 |

한도를 넘으면 429 `GWY_RATE_LIMITED`와 `Retry-After`(초)를 줍니다.

**CloudFront를 거치지 않고 Gateway로 바로 보낼 때(1/8 로컬 연동 확인)** 로그인이 503이면 아래를 봅니다.

| 응답 | 이유 | 할 일 |
|---|---|---|
| 503 `GWY_LIMIT_UNAVAILABLE` | Gateway는 CloudFront가 붙이는 `CloudFront-Viewer-Address`로 IP를 알아냄. 이 헤더가 없으면 로그인 한도를 셀 수 없어 거절함 | 로그인 요청에 `CloudFront-Viewer-Address: 203.0.113.10:50000`처럼 `IP:포트`를 넣음. AWS 시험에서는 CloudFront가 붙이므로 넣지 않음 |
| 헤더를 넣어도 503 `GWY_LIMIT_UNAVAILABLE` | Gateway에 `moduta.gateway.limit-key`가 없거나 Redis에 연결되지 않음 | [인프라 전달 목록](../인프라_전달_목록.md) 2.2의 `MODUTA_GATEWAY_LIMIT_KEY`를 로컬용 값으로 넣음. `local/local.yaml`에는 없음 |
| 503 `ACC_TEMPORARY_UNAVAILABLE` | account에 로그인 토큰의 서명 키가 없음 | [인프라 전달 목록](../인프라_전달_목록.md) 2.2의 `MODUTA_ACCOUNT_SIGNING_PRIVATE_KEY`와 `MODUTA_ACCOUNT_SIGNING_KEYS_0_*`를 로컬용 키로 넣음. `local/local.yaml`에는 없음 |

**WAF 예외는 시험 시간에만 있습니다.** 대여 한 번에 약 10개를 부르므로 50명이면 IP 하나에서 1분에 약 1,000개입니다. 결제와 예측은 더 빠릅니다. 그래서 1/19~20 부하 시험 시간에만 전용 부하 발생기의 고정 공인 IP를 WAF의 요청 수 집계에서 빼고, 시험이 끝나면 바로 되돌리기로 인프라팀과 합의했습니다(12/28).

- 부하 시험은 그 부하 발생기에서만 실행합니다. 다른 IP에서 보내면 WAF의 요청 수 제한에 걸릴 수 있습니다.
- WAF의 다른 차단과 Gateway의 로그인 한도(IP마다 1분 30회)는 부하 발생기에도 그대로 적용됩니다.
- WAF가 막은 응답은 Gateway까지 오지 않아 `requestId`가 없습니다. 이런 응답이 나오면 예외가 적용됐는지 확인합니다.

### 2.4 응답을 세는 방법

모든 API에 아래 기준을 씁니다. API마다 다른 값은 4~7장의 표에 있습니다.

| 구분 | 응답 | 오류율 |
|---|---|---|
| 정상 | 명세의 성공 상태이고 결과 값이 기대한 값 | 오류로 세지 않음 |
| 업무 거절 | 명세에 있는 409, 그리고 200으로 오는 거절(`STATUS_CHECK`, `TERMS_CHANGED`) | 오류로 세지 않음. 코드별로 따로 집계 |
| 한도 초과 | 429 | 오류로 세지 않음. 따로 집계 |
| 흐름 실패 | 명세에 있는 200 응답이지만 다음 단계로 갈 수 없는 결과(`NO_RESPONSE`, `REJECTED` 등) | 오류로 세지 않음. 값별로 따로 집계. 이 시험은 이상 재현을 모두 끄므로 0건이어야 하고, 나오면 원인을 찾음(제안) |
| 오류 | 5xx, 시간 초과(연결 실패 포함), 명세와 다른 응답 | **오류로 셈** |
| 준비 잘못(제안) | 400, 401, 403, 404, 410, 413 | 따로 집계. 한 건이라도 나오면 시험 자료나 스크립트가 틀린 것이라 멈추고 고친 뒤 다시 시험 |

- **오류율은 API마다 따로 냅니다(제안).** 분모는 그 API에 보낸 요청 수입니다. 전체를 합치면 1초마다 다시 부르는 조회가 분모를 키워 오류율이 낮아 보입니다. 업무 거절, 한도 초과, 흐름 실패가 많으면 오류율이 낮아도 표본이 모자랍니다. 끝까지 마친 흐름의 수도 함께 냅니다.
- **HTTP 상태만 보면 안 됩니다.** 시뮬레이터와 결제는 실패도 200으로 답하는 경우가 있습니다. `data.result`와 `data.status`를 함께 봅니다.
- 오류 응답의 본문은 `code`, `message`, `requestId`입니다. 원인을 찾을 때 `requestId`를 백엔드에 주면 됩니다.
- 경로에 대여 번호와 결제 번호가 들어갑니다. k6 지표에는 `name` 태그로 API 번호를 넣어, 결과에 실제 번호가 남지 않고 같은 API끼리 묶이게 합니다.

## 3. 시험 준비

### 3.1 준비할 것

| 준비할 것 | 수 | 상태 | 담당 |
|---|---:|---|---|
| 대여·반납 계정 | 50개(서울 25, 대전 25) | 그 지역 이용권 보유 | 계정은 한일, 이용권은 규성 |
| 1/19 결제 계정 | 150개 | 두 지역 모두 이용권 없음 | 한일 |
| 1/20 결제 재시험 계정 | 150개 | 1/19에 쓰지 않은 계정, 두 지역 모두 이용권 없음 | 한일 |
| ROOT 계정 | 1개 | 최초 비밀번호 변경을 마침 | 전달 방법은 한일과 유성이 정함 |
| 자전거 | 50대(서울 25, 대전 25) | 대여소에 잠긴 채 놓이고 첫 거치 스캔을 마침 | CSV와 키는 환우. 첫 거치 스캔에 필요한 배송기사 계정, 소속 센터 배정, 재배치 출발 시간은 준비할 사람이 정해지지 않음(9장). 나머지는 규성 |
| 예측 | 두 지역 | 최근 갱신이 성공함 | 규성 |

**준비하는 순서**: 아직 활성화하지 않은 지자체이면 첫 거치(3.3) → 활성화 → 이용권 구매(3.2) 순서로 합니다. 활성화 점검은 대여할 수 있는 자전거를 요구하고(Tenant R-TNT-02), 이용권은 활성화한 뒤에만 살 수 있습니다(API-BIL-02의 409 `BIL_TENANT_NOT_PURCHASABLE`). 첫 거치는 준비 상태에서도 할 수 있습니다(Tenant D-TNT-27). 이미 활성인 지자체이면 순서와 관계없습니다.

계정 정보는 Vault로 전달합니다. #307의 철거 검증용 계정은 위 350개에 들어 있지 않습니다.

### 3.2 이용권

대여·반납 계정마다 6장의 순서(API-BIL-01 → API-BIL-02 → API-PAY-01 → API-BIL-10)로 자기 지역의 이용권을 하나 삽니다. 1/20에도 쓰므로 유효기간이 2일 이상인 상품이어야 합니다. 유효기간은 첫 대여 때 시작합니다.

[API-BIL-04](../billing/Billing_API명세서.md#api-bil-04) GET `/me/billing/pass-guide?tenantId=001`의 `data.canRide`가 `true`이면 준비된 것입니다.

### 3.3 자전거

| 순서 | 할 일 | API |
|---:|---|---|
| 1 | 단말 키를 적재하고 지자체별 서버 키를 넣음. 단말 키는 JSON이 아니라 파일로 올리고 응답을 60초(안)까지 기다림(2.1, 2.3) | [API-SIM-01](Simulator_API명세서.md#api-sim-01), [API-SIM-02](Simulator_API명세서.md#api-sim-02) |
| 2 | 자전거를 놓을 대여소에 비콘이 있는지 확인함. 비콘이 없는 대여소에서는 잠가도 반납되지 않음(`usageStatus` = `TEMP_LOCKED`) | [API-SIM-08](Simulator_API명세서.md#api-sim-08) GET `/ops/simulator/beacons?stationId=…`. `status`가 `INSTALLED`이고 `anomalies`가 빈 배열인 비콘이 하나 이상 있음 |
| 3 | 가상 자전거를 대여소에 놓음 | [API-SIM-03](Simulator_API명세서.md#api-sim-03) 또는 [API-SIM-04](Simulator_API명세서.md#api-sim-04) |
| 4 | 배송기사 계정으로 첫 거치 스캔을 함. 놓기만 하면 rental에서 미배치라 대여할 수 없음. 스캔 응답이 200이어도 `status`가 `CONFIRMED`일 때만 성공임 | #327의 스크립트. 업무 시작 조건과 순서는 [Simulator 기능명세서](Simulator_기능명세서.md)의 F-SIM-02 P1 |
| 5 | 놓인 대여소와 잠금 상태를 확인하고 k6에 넘길 목록을 만듦 | [API-SIM-07](Simulator_API명세서.md#api-sim-07) GET `/ops/simulator/devices?tenantId=001&size=200`. `page.nextCursor`가 null이 아니면 `cursor`에 넣어 이어서 받음 |

**4번에 쓸 배송기사 계정**은 지자체마다 스크립트 전용으로 하나씩 아래 순서로 준비합니다. 다른 업무에 쓰는 계정이면 스크립트가 업무를 끝낼 때 그 계정에 남은 예정 작업이 해제됩니다([API-FOP-21](../field-ops/FieldOps_API명세서.md#api-fop-21)).

1. [API-ACC-33](../account/Account_API명세서.md#api-acc-33)으로 발급합니다.
2. 임시 비밀번호가 만료되기 전에 [API-ACC-10](../account/Account_API명세서.md#api-acc-10)으로 로그인하고 [API-ACC-20](../account/Account_API명세서.md#api-acc-20)으로 최초 비밀번호를 바꿉니다. 새 비밀번호로 로그인해 `sessionType`이 `NORMAL`인지 확인합니다. 바꾸지 않으면 업무 시작이 403 `GWY_PASSWORD_CHANGE_REQUIRED`로 거절되고 스크립트도 멈춥니다.
3. 발급한 지자체 번호(`tenantId`)와 `driverId`를 센터를 배정할 사람에게 알립니다.
4. [API-FOP-05](../field-ops/FieldOps_API명세서.md#api-fop-05) 기사 목록에 그 기사가 있는지 확인한 뒤 [API-FOP-06](../field-ops/FieldOps_API명세서.md#api-fop-06)으로 센터를 배정합니다. 발급한 직후에는 field-ops에 아직 반영되지 않아 404 `FOP_DRIVER_NOT_FOUND`일 수 있습니다.
5. [API-FOP-42](../field-ops/FieldOps_API명세서.md#api-fop-42)로 재배치 출발 시간을 저장합니다.

k6에 넘길 목록은 이용자 한 명에 자전거 한 대를 고정한 것입니다. 이용자끼리 자전거가 겹치면 대여 시험에 409가 섞입니다.

```json
[
  {"tenantId": "001", "account": "<Vault의 계정 이름>", "bikeNo": "001-000123", "stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001"}
]
```

### 3.4 저장된 예측

API-PRD-01은 저장된 값만 읽습니다. 포화도 단계는 대여소별 재고 기준과 지금 재고를 비교한 값입니다. 재고 기준은 예측 갱신이 AI 서버를 불러 만듭니다. 갱신이 성공하려면 지자체가 운영 중이고, 대여소에 재고 기록과 담당 센터가 있고, AI 서버가 켜져 있어야 합니다.

**재고 기준은 2시간(안)만 쓸 수 있습니다.** 매 짝수 시 정각(안)에 새로 받고, 받지 못하면 늦어도 10분 뒤부터 모든 대여소가 `UNAVAILABLE`이 됩니다. AI 서버가 다시 켜지면 다음 10분 갱신에서 받고, 그 기준도 다음 짝수 시 정각까지만 씁니다. 이때도 `baseAt`은 마지막 값 그대로이므로 `baseAt`만 보고 준비됐다고 판단하지 않습니다.

| 확인할 것 | API | 기대 값 |
|---|---|---|
| 조회할 대여소에 단계가 있는지 | API-PRD-01을 한 번 호출 | `saturationLevel`이 `SATURATED`, `NORMAL`, `SHORTAGE` 중 하나인 대여소가 있음. 한 곳도 없으면(모두 `UNAVAILABLE`이나 null) 준비되지 않은 것 |
| 재고 기준을 언제 저장했는지 | [API-PRD-05](../prediction/Prediction_API명세서.md#api-prd-05) GET `/ops/prediction/refresh-runs?from=…&to=…`(ROOT). 시각의 `+09:00`은 `%2B09:00`으로 씀 | 마지막 짝수 시 정각이거나 그 뒤인 회차 가운데, `calls`의 `apiType`이 `TRUCK`이고 `requestType`이 `FULL_PLAN`이며 `standardStationCount`가 0보다 큰 호출이 있음 |

- 시험은 짝수 시 정각을 넘지 않는 시간에 합니다. 예: 14:10~15:50. 넘겨야 하면 AI 서버가 계속 켜져 있어야 합니다.
- 회차의 `status`가 `FINISHED`인 것은 세 호출이 끝났다는 뜻이고 성공했다는 뜻이 아닙니다. 성공했는지는 `calls`의 `status`로 봅니다.

조회할 대여소 번호는 [API-STN-01](../station/Station_API명세서.md#api-stn-01) 지도 조회에서 얻습니다.

### 3.5 시작 직전 확인

1. [API-SIM-09](Simulator_API명세서.md#api-sim-09) 준비 상태에서 두 지자체의 `signKeyIds`가 비어 있지 않고 `hasSealKey`가 `true`, `pgAnomalies`가 빈 배열입니다.
2. API-SIM-07에서 시험할 자전거가 모두 `locationType` = `STATION`, `lockState` = `LOCKED`, `hasSession` = `false`, `pendingEventCount` = 0, `anomalies` = 빈 배열입니다. 그 자전거들이 놓인 대여소의 비콘도 3.3의 2번처럼 다시 확인합니다.
3. API-SIM-07의 `lastReportAt`이 최근 10분 안입니다. 환경을 껐다 켜면 단말 보고가 끊겨 사전 조회가 409 `RNT_BIKE_DEVICE_CHECK`로 거절될 수 있습니다. 상태 보고는 10분마다 오므로 켠 뒤 기다렸다가 확인합니다. 한 자전거의 보고가 25분 넘게 끊기는 일이 7일에 세 번 있으면 점검으로 바뀌고, 센터 정비를 마칠 때까지 대여할 수 없습니다. 시험 전 일주일 동안 환경을 껐다 켜는 횟수를 줄입니다.
4. 지역마다 이용자 한 명으로 4장의 흐름을 한 번 끝까지 실행합니다. 결제와 예측도 한 건씩 불러 봅니다. 결제를 확인한 계정에는 이용권이 생기므로 150개 밖의 계정이나 대여용 계정의 이용권 준비로 대신합니다.

### 3.6 재시험(1/20)

- 1/19 데이터는 지우지 않습니다. 부하와 상품은 같게 둡니다.
- **결제**: 새 계정 150개를 쓰고, `Idempotency-Key`의 회차를 바꿉니다(6장).
- **대여·반납**: 같은 계정과 자전거를 씁니다. 모든 계정의 자리가 비었는지(API-RNT-23이 `data: null`) 확인하고 3.5를 다시 합니다. 비어 있지 않은 계정은 4.5의 방법으로 먼저 정리합니다.
- **예측**: 3.4를 다시 확인합니다. 전날의 재고 기준은 쓸 수 없습니다.
- 같은 날 다시 시험할 때도 같습니다. 결제는 쓰지 않은 계정이 있을 때만 다시 할 수 있습니다.

## 4. 대여와 반납

### 4.1 호출 순서

`시민`은 그 이용자의 토큰, `ROOT`는 모든 VU가 함께 쓰는 ROOT 토큰입니다.

| 순서 | API | 토큰 | 재는 값 | 다음에 쓰는 값 |
|---:|---|---|---|---|
| 1 | [API-RNT-01](../rental/Rent_API명세서.md#api-rnt-01) 사전 조회<br>POST `/me/rental/rent-tickets` | 시민 | P99 1초 | `rentRequestId`, `permitToken` |
| 2 | [API-SIM-12](Simulator_API명세서.md#api-sim-12) 근처 단말 찾기<br>GET `/me/simulator/candidates?bikeNo=…` | 시민 | — | `order`가 1인 `candidateId` |
| 3 | [API-SIM-13](Simulator_API명세서.md#api-sim-13) 허가 토큰 전달<br>POST `/me/simulator/candidates/{candidateId}/permit-tokens` | 시민 | — | `deviceResponse`, `sealedRecords` |
| 4 | [API-RNT-03](../rental/Rent_API명세서.md#api-rnt-03) 승인<br>POST `/me/rental/rent-requests/{rentRequestId}/approvals` | 시민 | P99 3초 | `permit` |
| 5 | [API-SIM-14](Simulator_API명세서.md#api-sim-14) 허가값 전달(잠금 풀기)<br>POST `/me/simulator/candidates/{candidateId}/permits` | 시민 | — | `unlockResult` |
| 6 | [API-RNT-04](../rental/Rent_API명세서.md#api-rnt-04) 단말 증거 전달<br>POST `/me/rental/bikes/{bikeNo}/device-evidences` | 시민 | — | — |
| 7 | [API-RNT-06](../rental/Rent_API명세서.md#api-rnt-06) 결과 확인<br>GET `/me/rental/rent-requests/{rentRequestId}` | 시민 | P99 300ms | `rental.rentalId` |
| 8 | [API-SIM-05](Simulator_API명세서.md#api-sim-05) 옮긴 뒤 잠그기<br>POST `/ops/simulator/bikes/{bikeNo}/operations` | ROOT | — | — |
| 9 | [API-RNT-09](../rental/Rent_API명세서.md#api-rnt-09) 진행 중 대여 조회<br>GET `/me/rental/rentals/{rentalId}` | 시민 | — | `data: null`이면 반납됨 |
| 10 | [API-RNT-23](../rental/Rent_API명세서.md#api-rnt-23) 자리 확인<br>GET `/me/rental-history/current-slot` | 시민 | — | `data: null`이면 다음 대여 가능 |

**시간 조건**

- 3번부터 5번까지는 쉬지 않고 이어서 부릅니다. 단말 난수는 10초만 유효하고, 허가값은 난수를 받은 뒤 8초 안에 전달해야 합니다.
- 1번부터 5번까지는 60초 안에 끝나야 합니다(`attemptDeadlineAt`).
- 4번에서 허가값을 받은 뒤에는 3번을 다시 부르지 않습니다. 새 단말 응답으로 승인하면 400 `RNT_DEVICE_RESPONSE_INVALID`입니다. 승인을 다시 보낼 때는 앞과 같은 본문을 씁니다.
- 7번이 `CONFIRMED`인 것을 확인하고 8번을 부릅니다. `PENDING_UNLOCK`이면 1초 간격으로 10초까지(제안) 다시 봅니다.
- 7번과 8번 사이는 5초(제안) 둡니다. 대여 시각과 잠근 시각에는 몇 초의 오차가 있을 수 있어, 바로 잠그면 8.3의 겹침 확인이 부정확해집니다.
- 9번과 10번은 `data`가 null이 될 때까지 1초 간격으로 2분까지(제안) 부릅니다. 30초를 넘기면 그만큼 다음 흐름을 늦춥니다. 10번이 null이 되기 전에 다음 대여를 시작하면 사전 조회가 409 `RNT_RETURN_PROCESSING`입니다.
- 앞 흐름의 시작부터 30초가 되면 다음 흐름을 시작합니다. 이용자마다 20번이면 50명이 1,000건입니다.

**반납이 되는 방식**: 반납 API는 없습니다. 8번으로 가상 단말이 잠기면 단말이 잠금 결과를 Gateway를 거쳐 rental에 보내고, rental이 비콘과 위치를 보고 반납으로 판정합니다. 시뮬레이터가 Gateway에 닿지 않으면 반납되지 않고, API-SIM-07의 `pendingEventCount`가 줄지 않습니다. k6는 단말 메시지를 보내지 않습니다. 바깥의 `/api/device/*`는 WAF가 막습니다.

### 4.2 요청과 응답 예시

`signedPayload`와 `signature`는 앞 응답의 객체를 풀거나 고치지 않고 그대로 넣습니다. 서명이 들어간 전체 예시는 각 API 명세서에 있습니다.

**1. 사전 조회**

```http
POST /me/rental/rent-tickets HTTP/1.1
Authorization: Bearer <시민 토큰>
X-Tenant-ID: 001
Content-Type: application/json

{"bikeNo":"001-000123"}
```

```json
{
  "data": {
    "result": "ISSUED",
    "rentRequestId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
    "attemptDeadlineAt": "2026-12-19T14:01:00+09:00",
    "permitToken": {"signedPayload": "<Base64>", "signature": "<Base64>"},
    "devicePublicKeys": ["<Base64>"],
    "passId": "0193d4e7-1da0-7fa4-a501-f4c7b1632010",
    "rideMinutes": 60,
    "returnableTenantId": "001"
  }
}
```

**2. 근처 단말 찾기**

```http
GET /me/simulator/candidates?bikeNo=001-000123 HTTP/1.1
Authorization: Bearer <시민 토큰>
```

```json
{"data": [{"candidateId": "c_5f1d0c8a7b2e4d0f9a3b6c1e2d4f7a90", "rssi": -60, "order": 1}]}
```

**3. 허가 토큰 전달**

```http
POST /me/simulator/candidates/c_5f1d0c8a7b2e4d0f9a3b6c1e2d4f7a90/permit-tokens HTTP/1.1
Authorization: Bearer <시민 토큰>
Content-Type: application/json

{"permitToken": {"signedPayload": "<1번의 값>", "signature": "<1번의 값>"}}
```

```json
{
  "data": {
    "result": "OK",
    "deviceResponse": {"signedPayload": "<Base64>", "signature": "<Base64>"},
    "sealedRecords": null
  }
}
```

**4. 승인.** `sealedRecords`는 3번에서 null이 아닐 때만 넣습니다. 앱은 이 값을 6번의 API로도 보내지만 k6는 보내지 않아도 됩니다. 확인받지 못한 사건은 가상 단말이 1분마다 스스로 다시 보냅니다.

```http
POST /me/rental/rent-requests/001-0193d4e7-1da0-7fa4-a501-f4c7b1632001/approvals HTTP/1.1
Authorization: Bearer <시민 토큰>
X-Tenant-ID: 001
Content-Type: application/json

{"deviceResponse": {"signedPayload": "<3번의 값>", "signature": "<3번의 값>"}}
```

```json
{
  "data": {
    "result": "PERMIT_ISSUED",
    "rentRequestId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
    "permit": {"signedPayload": "<Base64>", "signature": "<Base64>"},
    "sessionKey": "<비밀값>",
    "permitIssuedAt": "2026-12-19T14:00:12+09:00",
    "deliverBy": "2026-12-19T14:00:20+09:00",
    "attemptDeadlineAt": "2026-12-19T14:01:00+09:00",
    "passId": "0193d4e7-1da0-7fa4-a501-f4c7b1632010",
    "rideMinutes": 60,
    "rental": null
  }
}
```

`sessionKey`는 비밀값입니다. 이 시험에서는 쓰지 않으므로 저장하거나 출력하지 않습니다.

**5. 허가값 전달**

```http
POST /me/simulator/candidates/c_5f1d0c8a7b2e4d0f9a3b6c1e2d4f7a90/permits HTTP/1.1
Authorization: Bearer <시민 토큰>
Content-Type: application/json

{"permit": {"signedPayload": "<4번의 값>", "signature": "<4번의 값>"}}
```

```json
{
  "data": {
    "result": "OK",
    "unlockResult": {"signedPayload": "<Base64>", "signature": "<Base64>"},
    "notExecutedProof": null
  }
}
```

**6. 단말 증거 전달.** 5번의 `unlockResult`를 넣습니다. 가상 단말도 같은 사건을 rental에 따로 보냅니다. 어느 쪽이 먼저 도착해도 결과는 같습니다.

```http
POST /me/rental/bikes/001-000123/device-evidences HTTP/1.1
Authorization: Bearer <시민 토큰>
X-Tenant-ID: 001
Content-Type: application/json

{"evidences": [{"clientRef": "ev-1", "kind": "EVENT", "signedPayload": "<5번의 값>", "signature": "<5번의 값>"}]}
```

응답의 `data.results[0].result`가 `ACCEPTED`이면 접수된 것입니다.

**7. 결과 확인**

```http
GET /me/rental/rent-requests/001-0193d4e7-1da0-7fa4-a501-f4c7b1632001 HTTP/1.1
Authorization: Bearer <시민 토큰>
X-Tenant-ID: 001
```

```json
{
  "data": {
    "rentRequestId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
    "status": "CONFIRMED",
    "badge": null,
    "rental": {
      "rentalId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
      "startedAt": "2026-12-19T14:00:12+09:00",
      "dueAt": "2026-12-19T15:00:12+09:00"
    },
    "failReason": null,
    "canReportUnlockFailure": true
  }
}
```

**8. 옮긴 뒤 잠그기.** `stationId`에는 3.3의 목록에 있는 대여소를 넣어 같은 곳에 반납합니다. `travelSeconds`는 넣지 않습니다. 넣으면 도착 뒤 1분 주기로 잠가 반납이 늦어집니다.

```http
POST /ops/simulator/bikes/001-000123/operations HTTP/1.1
Authorization: Bearer <ROOT 토큰>
Content-Type: application/json

{"operation": "MOVE_LOCK", "destination": {"type": "STATION", "stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001"}}
```

```json
{
  "data": {
    "bikeNo": "001-000123",
    "locationType": "STATION",
    "stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
    "arriveAt": null,
    "lockState": "LOCKED",
    "lockOutcome": "LOCKED",
    "ownBeaconId": "001-B017",
    "otherBeaconTenantId": null,
    "otherBeaconId": null
  }
}
```

이 응답은 잠갔다는 뜻이고 반납됐다는 뜻이 아닙니다. 반납은 9번으로 확인합니다.

**9·10. 반납과 자리 확인**

```http
GET /me/rental/rentals/001-0193d4e7-1da0-7fa4-a501-f4c7b1632001 HTTP/1.1
Authorization: Bearer <시민 토큰>
X-Tenant-ID: 001
```

```http
GET /me/rental-history/current-slot HTTP/1.1
Authorization: Bearer <시민 토큰>
```

둘 다 `{"data": null}`이면 끝난 것입니다.

### 4.3 응답 구분

오류, 한도 초과, 준비 잘못은 2.4와 같으므로 적지 않습니다.

| API | 정상 | 업무 거절 | 흐름 실패(200) |
|---|---|---|---|
| API-RNT-01 | `result` = `ISSUED` | `STATUS_CHECK`(200), `RNT_RETURN_PROCESSING`, `RNT_SLOT_*`, `RNT_BIKE_*`, `RNT_FEE_PENDING`, `RNT_UNPAID_EXISTS`, `RNT_PASS_*`, `RNT_TENANT_NOT_RENTABLE`, `RNT_POLICY_NOT_READY` 등 409 | — |
| API-SIM-12 | 후보가 하나 이상 | — | 빈 배열(단말이 연결되지 않음) |
| API-SIM-13 | `result` = `OK` | — | `NO_RESPONSE` |
| API-RNT-03 | `PERMIT_ISSUED`. `CONFIRMED`도 정상이며, 허가값이 없으므로 5번과 6번을 건너뛰고 7번으로 감 | `RNT_BIKE_TAKEN`, `RNT_RETURN_PROCESSING`, `RNT_TICKET_EXPIRED`, `RNT_ATTEMPT_CLOSED`, `RNT_UNAUTHORIZED_OPEN`과 자격 관련 409 | — |
| API-SIM-14 | `result` = `OK` | — | `REJECTED`, `NOT_EXECUTED`, `NO_RESPONSE` |
| API-RNT-04 | `results[0].result` = `ACCEPTED` | — | `DISCARDED`, `DEFERRED` |
| API-RNT-06 | `CONFIRMED`. `PENDING_UNLOCK`은 다시 확인 | — | `data: null`, `FAILED` |
| API-SIM-05 | `lockOutcome` = `LOCKED`이고 `ownBeaconId`가 있음. 다시 부른 요청은 `ALREADY_LOCKED`이고 `ownBeaconId`가 null이어도 정상 | `SIM_DEVICE_MOVING` | 처음 부른 요청이 `HALF_LOCKED`, `PENDING_ARRIVAL`, `ALREADY_LOCKED`이거나 `ownBeaconId`가 null(대여소에 비콘이 없음) |
| API-RNT-09 | `data: null`(반납됨). 진행 중이면 다시 확인 | — | `usageStatus` = `TEMP_LOCKED`(반납 불가로 판정됨) |
| API-RNT-23 | `data: null`. 값이 있으면 다시 확인 | — | — |

API-RNT-01과 API-RNT-03은 처리하는 동안 중앙 rental과 billing을 부릅니다. 둘 중 하나가 제때 답하지 않으면 503 `RNT_DEPENDENCY_UNAVAILABLE`이고 오류로 셉니다. 승인에서는 자리를 잡는 호출과 이용권에 사용을 표시하는 호출을 각각 1초(안)까지만 기다립니다. 이 오류가 많으면 지역 rental보다 중앙 rental과 billing의 응답 시간을 먼저 봅니다.

### 4.4 중간에 실패했을 때

시간 초과나 5xx여도 서버와 단말은 처리를 마쳤을 수 있습니다. 확인하지 않고 멈추면 열린 자전거와 끝나지 않은 대여가 남아, 다음 대여가 409로 막히고 8.2에서 반납 누락으로 세어집니다.

| 실패한 곳 | 할 일 |
|---|---|
| 1~3번 | 이번 흐름을 그만두고 다음 30초에 1번부터 다시 합니다. 아직 자전거와 자리를 잡지 않았습니다 |
| 4번. 409나 503 `RNT_DEPENDENCY_UNAVAILABLE` | 10번이 null인지 확인하고 다음 흐름을 시작합니다. 자리를 잡았더라도 서버가 스스로 풉니다 |
| 4번. 시간 초과나 그 밖의 5xx | 같은 본문으로 4번을 한 번 더 부릅니다. 이미 처리됐으면 같은 허가값을 다시 줍니다. 받은 허가값으로 5번을 이어 갑니다. `CONFIRMED`이면 7번으로 갑니다 |
| 5번. `NOT_EXECUTED` | 응답의 `notExecutedProof`를 6번에 `kind` = `NOT_EXECUTED_PROOF`로 보냅니다. 대여가 실패로 끝나고 자리가 풀립니다. 10번이 null이면 다음 흐름을 시작합니다 |
| 5번. 시간 초과, 5xx, `REJECTED`, `NO_RESPONSE` | 7번을 확인합니다. `CONFIRMED`이면 열린 것이므로 8~10번으로 반납합니다. 10초 안에 바뀌지 않으면 그 VU를 멈춥니다 |
| 6번. 시간 초과, 5xx, `DEFERRED` | 7번으로 넘어갑니다. 가상 단말도 같은 사건을 rental에 따로 보냅니다. `DEFERRED`는 중앙 rental이 답하지 않아 대여 확정을 미뤘다는 뜻이라 7번이 늦게 바뀔 수 있습니다 |
| 8번. 시간 초과나 5xx | 성공할 때까지 세 번(제안) 다시 부릅니다. 다시 부른 요청의 `ALREADY_LOCKED`는 앞 요청이 처리됐다는 뜻이므로 정상입니다. 여러 번 불러도 잠금 결과는 한 번만 생깁니다 |
| 9번. 10초가 지나도 null이 아님 | 계속 기다립니다. 가상 단말이 잠금 결과를 보내지 못하면 1분 뒤에 다시 보냅니다 |
| 9번이 `TEMP_LOCKED`이거나, 9번이나 10번이 2분 안에 null이 되지 않음 | 그 VU를 멈춥니다 |

멈춘 VU는 이번 회차에서 새 대여를 시작하지 않습니다. 멈춘 VU 수와 그 때문에 하지 못한 건수를 결과에 적습니다.

### 4.5 시험 뒤 정리

본 측정이 끝나면 8장의 대조를 하기 전에, 그리고 재시험을 하기 전에 정리합니다. 이용자마다 API-RNT-23을 불러 null이 아니면 그 대여 번호로 API-RNT-06과 API-RNT-09를 확인합니다.

| 상태 | 할 일 |
|---|---|
| API-RNT-09의 `usageStatus`가 `RIDING` | API-SIM-05 `MOVE_LOCK`으로 반납 |
| API-RNT-06이 `PENDING_UNLOCK` | 10분 뒤에 다시 확인. 가상 단말의 상태 보고로 확정이나 실패가 정해짐. `CONFIRMED`가 되면 위와 같이 반납. 그대로이면 규성에게 알림 |
| API-RNT-06이 `FAILED`이거나 API-RNT-09가 null인데 자리가 남음 | 끝난 지 1분이 지난 뒤 사전 조회를 한 번 부름. 거절되지만 rental이 자리 해제를 다시 보냄. 잠시 뒤 API-RNT-23이 null인지 확인 |
| API-RNT-09의 `usageStatus`가 `TEMP_LOCKED` | 반납 불가로 판정된 대여. 대여소에 비콘이 있는지(3.3의 2번) 먼저 보고 규성에게 알림 |

**정리를 시작한 시각을 적어 둡니다.** 정리하며 반납한 대여는 부하가 없을 때 처리돼 P99를 실제보다 좋게 만듭니다. 8.2는 이 시각(`cleanup_from`) 뒤에 잠금 결과를 받은 대여를 P99에서 빼고 건수를 따로 셉니다.

## 5. 같은 자전거에 동시에 승인 요청하기

본 측정이 끝난 뒤 따로 실행합니다. 결과를 4장의 응답 시간과 오류율에 넣지 않습니다.

**준비**: 같은 지역에서 이용권이 있는 시민 두 명과 자전거 한 대를 고릅니다. 4장의 계정과 자전거를 그대로 씁니다. 두 사람 모두 자리가 비어 있어야 합니다(API-RNT-23이 `data: null`). 한 사람으로는 할 수 없습니다. 같은 사람이 사전 조회를 다시 하면 앞의 대여 시도가 무효가 됩니다.

| 순서 | 시민 A | 시민 B |
|---:|---|---|
| 1 | 자전거 X로 사전 조회 | 자전거 X로 사전 조회 |
| 2 | 근처 단말 찾기, 허가 토큰 전달 | 근처 단말 찾기, 허가 토큰 전달 |
| 3 | **승인을 동시에 보냄** | **승인을 동시에 보냄** |
| 4 | 성공한 쪽만 4장의 5~10번을 이어서 해 자전거를 돌려놓음 | |

- 사전 조회는 자전거를 잡아 두지 않으므로 두 사람 모두 `ISSUED`를 받습니다. 자전거는 승인 때 잡힙니다. 단말 난수도 대여 요청마다 따로 생깁니다.
- 2번의 첫 단말 응답부터 3번까지 10초를 넘기지 않습니다. 한 VU에서 `http.batch()`로 두 승인을 보내면 토큰이 다른 두 요청을 함께 보낼 수 있습니다.
- 지역마다 10번(제안) 반복합니다. 이용자마다 사전 조회가 1분 10회를 넘지 않아야 합니다.

| 결과 | 판정 |
|---|---|
| 한 명은 200 `PERMIT_ISSUED`, 다른 한 명은 409 `RNT_BIKE_TAKEN` | 통과 |
| 두 명 모두 200 `PERMIT_ISSUED` | **실패**. 중복 대여 |
| 그 밖의 결과(두 명 모두 거절, 5xx, `RNT_TICKET_EXPIRED` 등) | 동시 승인을 확인하지 못한 것. 원인을 고치고 다시 실행 |

## 6. 결제

### 6.1 호출 순서

시민 150명이 서울과 대전에서 한 번씩 사서 300건입니다. 동시 20명을 유지하고, 한 사람은 로그인 한 번으로 서울 구매를 마친 뒤 대전을 삽니다.

| 순서 | API | 재는 값 | 다음에 쓰는 값 |
|---:|---|---|---|
| 1 | [API-BIL-01](../billing/Billing_API명세서.md#api-bil-01) 구매 가능 확인<br>GET `/me/billing/purchase-eligibility?tenantId=…&productId=…` | — | `changeSeq` |
| 2 | [API-BIL-02](../billing/Billing_API명세서.md#api-bil-02) 이용권 구매<br>POST `/me/billing/orders` | — | `orderId`, `paymentId` |
| 3 | [API-PAY-01](../payment/Payment_API명세서.md#api-pay-01) 결제 승인<br>POST `/me/payment/payments/{paymentId}/approvals` | P95 5초 | — |
| 4 | [API-BIL-10](../billing/Billing_API명세서.md#api-bil-10) 반영 결과 확인<br>GET `/me/billing/payment-results?orderId=…` | — | `applyStatus` = `APPLIED`이면 끝 |

- 3번은 2번 뒤 3분 안에 부릅니다. 지나면 409 `PAY_PAYMENT_EXPIRED`입니다.
- 4번은 `APPLIED`가 될 때까지 1초 간격(제안)으로 부릅니다. 결제 결과가 이벤트로 반영되므로 바로 바뀌지 않을 수 있습니다.
- 상품은 두 지역에서 팔고 있는 유료 상품이어야 합니다. 0원 상품은 결제를 만들지 않아 `paymentId`가 null입니다. 예시의 `PASS_30D`는 명세서의 예시이고, 실제 상품 번호는 준비가 끝나면 규성이 알려 줍니다.

**`Idempotency-Key` 만들기**: `lt-<월일>-<회차>-<UUID>`(제안)로 만듭니다. 예: `lt-0119-1-0193d4e7-1da0-7fa4-a501-f4c7b1632101`. 80자까지이고, 구매 한 건마다 새로 만듭니다. 응답을 받지 못해 같은 구매를 다시 보낼 때만 같은 값을 씁니다. 앞부분으로 회차별 주문을 찾을 수 있습니다(8.4).

### 6.2 요청과 응답 예시

```http
GET /me/billing/purchase-eligibility?tenantId=001&productId=PASS_30D HTTP/1.1
Authorization: Bearer <시민 토큰>
```

`data.isPurchasable`이 `true`이면 `data.changeSeq`를 다음 요청에 넣습니다.

```http
POST /me/billing/orders HTTP/1.1
Authorization: Bearer <시민 토큰>
Idempotency-Key: lt-0119-1-0193d4e7-1da0-7fa4-a501-f4c7b1632101
Content-Type: application/json

{"tenantId": "001", "productId": "PASS_30D", "confirmedChangeSeq": 12}
```

```json
{
  "data": {
    "result": "ORDERED",
    "orderId": "0193d4e7-1da0-7fa4-a501-f4c7b1632001",
    "status": "PENDING",
    "price": 30000,
    "paymentId": "0193d4e7-1da0-7fa4-a501-f4c7b1632002",
    "isDelayGuided": false,
    "passId": null,
    "cancelReason": null,
    "changeSeq": null,
    "currentTerms": null
  }
}
```

```http
POST /me/payment/payments/0193d4e7-1da0-7fa4-a501-f4c7b1632002/approvals HTTP/1.1
Authorization: Bearer <시민 토큰>
Content-Type: application/json

{"mileageAmount": 0, "mockCard": "APPROVE"}
```

```json
{
  "data": {
    "paymentId": "0193d4e7-1da0-7fa4-a501-f4c7b1632002",
    "status": "SUCCEEDED",
    "pendingReason": null,
    "amount": 30000,
    "cardAmount": 30000,
    "mileageAmount": 0,
    "expiresAt": "2026-12-19T10:03:00+09:00",
    "closedAt": "2026-12-19T10:01:12+09:00"
  }
}
```

`mockCard`는 `APPROVE`만 씁니다. 다른 값은 거절이나 무응답을 재현하는 카드라 응답 시간이 달라집니다.

### 6.3 응답 구분

| API | 정상 | 업무 거절 | 흐름 실패(200·201) |
|---|---|---|---|
| API-BIL-01 | `isPurchasable` = `true` | `isPurchasable` = `false`. `blockReasons`를 기록 | — |
| API-BIL-02 | 201 `ORDERED`, `status` = `PENDING`이고 `paymentId`가 있음. 같은 키로 다시 보냈으면 200 | `TERMS_CHANGED`(200), `BIL_PASS_ALREADY_OWNED`, `BIL_ORDER_PENDING`, `BIL_PRODUCT_NOT_AVAILABLE` 등 409 | `paymentId`가 null이고 `isDelayGuided` = `true`(결제 생성 응답을 받지 못함), `status` = `CANCELED` |
| API-PAY-01 | `status` = `SUCCEEDED` | `PAY_PAYMENT_EXPIRED` | `APPROVING`(결제 시뮬레이터가 10초 안에 답하지 않음), `FAILED`, `PENDING` |
| API-BIL-10 | `APPLIED`. `CHECKING`은 다시 확인 | — | `ENDED` |

- 결제 승인이 시간 초과이거나 `APPROVING`이면 [API-PAY-06](../payment/Payment_API명세서.md#api-pay-06) GET `/me/payment/payments/{paymentId}`로 최종 상태를 확인해 따로 적습니다. 새 주문을 만들지 않습니다.
- `BIL_PASS_ALREADY_OWNED`가 나오면 이미 쓴 계정입니다. 계정 목록을 확인합니다.

## 7. 예측

```http
POST /prediction/saturation-queries HTTP/1.1
X-Tenant-ID: 001
Content-Type: application/json

{"stationIds": ["001-0193d4e7-1da0-7fa4-a501-f4c7b1632001", "001-0193d4e7-1da0-7fa4-a501-f4c7b1632002"]}
```

```json
{
  "data": {
    "baseAt": "2026-12-19T08:10:00+09:00",
    "stations": [
      {"stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001", "saturationLevel": "SHORTAGE"},
      {"stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632002", "saturationLevel": "NORMAL"}
    ]
  }
}
```

- [API-PRD-01](../prediction/Prediction_API명세서.md#api-prd-01) 하나만 부릅니다. 로그인하지 않습니다. `Authorization`을 넣지 않습니다.
- `baseAt`은 재고 기준이나 트럭 목표를 마지막으로 저장한 갱신의 기준 시각입니다. 한 번도 저장하지 않았으면 null입니다.
- 지역마다 VU 25명(제안)으로 나누고 결과도 지역별로 냅니다.
- `stationIds`는 200개(안)까지입니다. 같은 번호를 두 번 넣지 않습니다. 중복은 하나로 답하므로 응답 개수가 줄어듭니다. 개수에 따라 응답 시간이 달라지므로 두 지역과 두 날의 개수를 같게 둡니다. 지도 한 화면에 나오는 대여소 수로 정하는 것을 추천합니다.

| 구분 | 응답 |
|---|---|
| 정상 | 200. `baseAt`이 있고, `stations`의 개수와 순서가 요청과 같음 |
| 정상으로 세고 따로 집계 | 단계가 있는 대여소가 한 곳 이상이고, `saturationLevel`이 `UNAVAILABLE`이나 null인 대여소가 섞여 있음. 예측할 수 없거나 대상이 아닌 대여소임 |
| 흐름 실패 | `baseAt`이 null이거나, `saturationLevel`이 `SATURATED`, `NORMAL`, `SHORTAGE` 중 하나인 대여소가 한 곳도 없음. 쓸 수 있는 재고 기준이 없거나 대상 대여소가 아니라는 뜻이므로 멈추고 3.4부터 다시 준비 |
| 오류 | 5xx, 시간 초과, 요청하지 않은 `stationId`가 있음, 개수나 순서가 다름 |

**다른 지역 결과 0건**: 응답의 모든 `stationId`가 요청한 번호와 같고 앞 3자리가 `X-Tenant-ID`와 같아야 합니다. 측정과 따로, `X-Tenant-ID: 001`에 대전 대여소 번호를 하나 섞어 보냅니다. 그 대여소의 `saturationLevel`이 null이면 통과입니다.

**조회 때문에 생긴 추론 0건**: AI 서버의 호출 기록과 예측 갱신 기록을 대조합니다.

1. AI 서버의 기록에서 시험 시작부터 종료까지 받은 예측 호출(`/forecast`, `/mileage`, `/truck`)의 `requestId`와 지자체를 뽑습니다. 준비 상태 조회(`/readyz`)는 추론이 아니므로 뺍니다.
2. API-PRD-05로 갱신 기록을 뽑습니다. `from`은 시험 시작 시각, `to`는 시험 종료 20분 뒤로 넓게 잡습니다. 갱신은 예측 기준 시각(`baseAt`)보다 2분 30초(안) 먼저 시작하기 때문입니다. 요청 번호는 회차마다 `calls`에 API별로 하나씩, 세 개까지 있습니다.
3. 1번의 `requestId`가 모두 2번의 `calls[].requestId`에 있고, 같은 번호의 호출이 그 항목의 `attemptCount`를 넘지 않으면 통과입니다. 갱신이 다시 시도할 때는 같은 번호를 쓰므로 두 번까지는 정상입니다.

갱신 기록만 봐서는 판정할 수 없습니다. 갱신 기록은 10분 경계마다 한 회차만 남고, 다른 경로의 호출은 나타나지 않습니다. AI 서버의 기록을 볼 수 없으면 통과가 아니라 "확인하지 못함"으로 적습니다.

## 8. 결과 대조

DB는 읽기만 합니다. 아래 SQL은 명세의 [rental](../rental/Rent_ERD.sql), [notification](../notification/Notification_ERD.sql), [billing](../billing/Billing_ERD.sql), [payment](../payment/Payment_ERD.sql), [simulator](Simulator_ERD.sql) 스키마를 올린 PostgreSQL 16에서 실행해 확인했습니다. 1/2에는 로컬에서 대여·반납·구매를 실행한 데이터로도 확인했습니다. 뽑은 파일에는 대여 번호가 있으므로 대조가 끝나면 지우고, 결과에는 건수와 시간만 남깁니다.

### 8.1 반납 시간 뽑기

rental과 notification은 DB 계정과 스키마가 달라 한 번에 조인할 수 없습니다. 따로 뽑아 대여 번호로 맞춥니다.

`rental.sql`. 지역마다 한 번씩 실행합니다. `from_at`과 `to_at`은 본 측정의 시작과 끝입니다.

```sql
SELECT :'tenant' AS tenant_id, r.rental_id, r.status, r.end_reason,
       e.received_at AS lock_received_at, q.slot_seq > 0 AS is_reoccupied
FROM :"schema".rental r
JOIN :"schema".rent_request q ON q.rent_request_id = r.rental_id
LEFT JOIN :"schema".lock_judgement j ON j.rental_id = r.rental_id AND j.result = 'RETURNED'
LEFT JOIN :"schema".device_event e ON e.device_key = j.device_key AND e.event_seq = j.event_seq
WHERE r.started_at >= :'from_at' AND r.started_at < :'to_at';
```

`notice.sql`. 중앙에서 한 번 실행합니다.

```sql
SELECT DISTINCT ON (s.tenant_id, s.business_ref)
       s.tenant_id, s.business_ref AS rental_id,
       (s.payload->>'lockReceivedAt')::timestamptz AS lock_received_at,
       i.received_at AS inbox_received_at
FROM central_notification.send_request s
LEFT JOIN central_notification.inbox_item i ON i.request_id = s.request_id
WHERE s.source_service = 'RENTAL' AND s.kind = 'RETURN_DONE'
  AND s.tenant_id IN ('001', '002') AND s.occurred_at >= :'from_at'
ORDER BY s.tenant_id, s.business_ref, s.requested_at;
```

```bash
psql "$RENTAL_001_DB" --csv -v schema=r001_rental -v tenant=001 -v from_at='2027-01-19 14:00+09' -v to_at='2027-01-19 14:10+09' -f rental.sql > rental-001.csv
```

```bash
psql "$RENTAL_002_DB" --csv -v schema=r002_rental -v tenant=002 -v from_at='2027-01-19 14:00+09' -v to_at='2027-01-19 14:10+09' -f rental.sql > rental-002.csv
```

```bash
psql "$NOTIFICATION_DB" --csv -v from_at='2027-01-19 14:00+09' -f notice.sql > notice.csv
```

### 8.2 P99와 반납 누락

시험 DB가 아닌 빈 PostgreSQL에서 실행합니다. `cleanup_from`은 4.5의 정리를 시작한 시각입니다.

```sql
\set cleanup_from '2027-01-19 14:15+09'
CREATE TEMP TABLE target_rental (
    tenant_id text, rental_id text PRIMARY KEY, status text, end_reason text,
    lock_received_at timestamptz, is_reoccupied boolean);
CREATE TEMP TABLE return_notice (
    tenant_id text, rental_id text PRIMARY KEY,
    lock_received_at timestamptz, inbox_received_at timestamptz);
\copy target_rental FROM 'rental-001.csv' WITH (FORMAT csv, HEADER)
\copy target_rental FROM 'rental-002.csv' WITH (FORMAT csv, HEADER)
\copy return_notice FROM 'notice.csv' WITH (FORMAT csv, HEADER)

WITH judged AS (
    SELECT CASE
               WHEN t.status <> 'ENDED' OR t.end_reason IS DISTINCT FROM 'RETURNED' THEN '1 반납 누락'
               WHEN n.rental_id IS NULL THEN '2 알림 요청 미수신'
               WHEN n.inbox_received_at IS NULL THEN '3 알림함 미저장'
               WHEN n.lock_received_at IS NULL AND t.is_reoccupied THEN '4 측정 제외(자리 다시 잡기)'
               WHEN n.lock_received_at IS NULL THEN '5 측정 시작 시각 누락'
               WHEN n.lock_received_at >= :'cleanup_from' THEN '7 정리하며 반납'
               ELSE '6 측정'
           END AS category,
           n.inbox_received_at - n.lock_received_at AS delay
    FROM target_rental t
    LEFT JOIN return_notice n ON n.rental_id = t.rental_id AND n.tenant_id = t.tenant_id
)
SELECT category, count(*) AS cnt,
       percentile_disc(0.99) WITHIN GROUP (ORDER BY delay) AS p99,
       max(delay) AS max_delay
FROM judged
GROUP BY category
ORDER BY category;
```

| 구분 | 뜻 | 통과 |
|---|---|---|
| 1 반납 누락 | 대여가 끝나지 않았거나 반납이 아닌 사유로 끝남 | 0건 |
| 2 알림 요청 미수신 | 반납됐지만 notification에 요청이 없음 | 0건 |
| 3 알림함 미저장 | 요청은 받았지만 알림함에 없음 | 0건 |
| 4 측정 제외 | 중앙 rental에 자리를 다시 잡아 달라고 한 대여. 처음 받은 시각을 알 수 없어 뺌(Rent NF-RNT-11) | 건수만 적음 |
| 5 측정 시작 시각 누락 | 이유 없이 시각이 빔. 처리 방법은 #309에서 정하는 중 | 0건 |
| 6 측정 | P99를 계산한 대여 | P99 10초 이내 |
| 7 정리하며 반납 | 본 측정이 끝난 뒤 4.5에서 반납한 대여. 부하가 없을 때라 P99에서 뺌 | 건수만 적음. k6가 멈춘 VU 수와 맞춰 봄 |

- 4.5의 정리를 끝내고 마지막 잠금 뒤 2분(제안) 기다렸다가 뽑습니다. 단말이 보내지 못한 잠금 결과를 1분마다 다시 보내기 때문입니다.
- k6가 `CONFIRMED`를 받은 대여 수와 `target_rental`의 행 수를 비교합니다. DB가 더 많으면 k6가 응답을 받지 못한 대여이고, 더 적으면 측정 시간이 잘못됐거나 대여가 사라진 것입니다.
- 두 시각은 모두 서버에서 기록합니다. 노드의 시계가 어긋나면 결과도 어긋나므로 시험 전에 시각 동기화를 확인합니다.

### 8.3 중복 대여

지역마다 실행합니다. 같은 자전거나 같은 이용자의 대여 시간이 겹친 수이며, 0이어야 합니다. 둘 중 하나만 이 시간에 시작했어도 셉니다. 5장을 실행한 뒤에도 그 시간으로 한 번 더 봅니다.

```sql
SELECT count(*) AS overlapped
FROM :"schema".rental a
JOIN :"schema".rental b
  ON a.rental_id < b.rental_id
 AND (a.bike_no = b.bike_no OR a.user_id = b.user_id)
 AND a.started_at < COALESCE(b.ended_at, 'infinity')
 AND b.started_at < COALESCE(a.ended_at, 'infinity')
WHERE (a.started_at >= :'from_at' AND a.started_at < :'to_at')
   OR (b.started_at >= :'from_at' AND b.started_at < :'to_at');
```

0이 아니면 두 대여의 시각을 직접 봅니다. 몇 초만 겹치고 앞 대여의 반납이 뒤 대여의 승인보다 먼저 확정됐다면 시각 오차입니다.

### 8.4 중복 결제

`key_prefix`는 6.1에서 정한 앞부분입니다. 예: `lt-0119-1-`.

```sql
-- billing: 한 시민이 한 지자체에서 두 번 산 경우. 0행이어야 함
SELECT user_id, tenant_id, count(*) AS completed
FROM central_billing.purchase_order
WHERE request_key LIKE :'key_prefix' || '%' AND status = 'COMPLETED'
GROUP BY user_id, tenant_id
HAVING count(*) > 1;
```

```sql
-- billing: 상태별 주문 수
SELECT status, count(*)
FROM central_billing.purchase_order
WHERE request_key LIKE :'key_prefix' || '%'
GROUP BY status;
```

```sql
-- payment: 상태별 결제 수
SELECT status, count(*)
FROM central_payment.payment
WHERE source_type = 'PASS_PURCHASE' AND created_at >= :'from_at' AND created_at < :'to_at'
GROUP BY status;
```

```sql
-- simulator: 결제 시뮬레이터가 승인한 수
SELECT result, count(*)
FROM central_simulator.mock_payment
WHERE requested_at >= :'from_at' AND requested_at < :'to_at'
GROUP BY result;
```

첫 SQL이 0행이고 k6가 성공으로 센 결제, `COMPLETED` 주문, `SUCCEEDED` 결제, `APPROVED` 승인의 수가 모두 같으면 통과입니다. k6만 적으면 응답을 받지 못한 결제이므로 API-PAY-06의 결과와 맞춥니다. 결제 한 건을 볼 때는 [API-SIM-10](Simulator_API명세서.md#api-sim-10) GET `/ops/simulator/mock-transactions?paymentId=…`를 씁니다.

## 9. 아직 정해지지 않은 것

| 정할 것 | 추천안 | 정할 사람 |
|---|---|---|
| 첫 거치 스캔(3.3의 4번)에 필요한 지역별 배송기사 계정(최초 비밀번호 변경까지), 소속 센터 배정, 재배치 출발 시간을 준비할 사람. **1/7 전에 정함** | 계정은 한일([API-ACC-33](../account/Account_API명세서.md#api-acc-33)), 센터 배정과 출발 시간은 예림([API-FOP-06](../field-ops/FieldOps_API명세서.md#api-fop-06), [API-FOP-42](../field-ops/FieldOps_API명세서.md#api-fop-42)). 셋 중 하나라도 없으면 업무를 시작할 수 없어 자전거 50대를 대여할 수 없음 | 한일, 예림, 규성 |
| 계정과 ROOT 토큰을 k6에 넣는 방법 | Vault에서 실행 환경에만 넣고 파일로 남기지 않음 | 한일, 유성 |
| 시험 시간에 AI 서버를 켜 둘 수 있는지 | 시험하는 날 켜 둠. 계속 켤 수 없으면 시험 직전에 켜서 갱신을 한 번 성공시키고 다음 짝수 시 정각 전에 시험을 마침. 재고 기준이 없으면 모든 대여소가 `UNAVAILABLE`이라 시험할 수 없음(3.4) | 규성, 유성, AI팀 |
| AI 서버의 호출 기록을 받는 방법(7장) | 시험 시간의 `requestId`, 지자체, 받은 시각만 뽑아 받음 | 규성, AI팀 |
| `lockReceivedAt`이 빈 알림의 처리 | #309의 결정을 따름 | 한일, 규성 |
| 이용권 상품 번호 | 두 지역에서 같은 조건으로 파는 유료 상품 | 규성 |
| 8장의 SQL을 실행할 사람과 읽기 계정 | 인프라팀이 k6 결과와 함께 뽑고 백엔드가 판정을 도움 | 유성, 규성 |
