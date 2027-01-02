# AI 연동 시험용 대여소 기준정보 CSV

AI팀의 분리 API 시험과 통합 검증에 쓸 서울·대전 대여소 기준정보 CSV를 공개 자료로 만든다. 형식은 [Prediction API 명세서](../../docs/prediction/Prediction_API명세서.md) 3.4의 대여소 기준정보 파일과 같다. 실제 대여소를 등록한 뒤에는 F-PRD-08 AI팀 자료 내보내기가 만든 파일로 바꾸고 이 파일의 번호는 버린다.

```bash
python3 -B scripts/ai-station-csv/make_station_csv.py 001 <서울 xlsx> <결과 폴더>/001.csv
python3 -B scripts/ai-station-csv/make_station_csv.py 002 <대전 폴더> <결과 폴더>/002.csv
```

전체 수, `stationNo`가 빈 대여소, 뺀 대여소와 이유를 보여 준다. 결과는 저장소 밖에 두고 커밋하지 않는다.

## 원본

| 지자체 | 원본 | 받는 곳 |
|---|---|---|
| 001 서울 | 공공자전거 대여소 정보(26.6월 기준).xlsx | [서울 열린데이터광장 OA-13252](https://data.seoul.go.kr/dataList/OA-13252/F/1/datasetView.do) |
| 002 대전 | 전국 공영자전거 API 대여소 정보의 11월 28일 수집분(`page_*.json.gz`) | AI팀 공유 Drive의 `raw/bike/nationwide/station/2026-11-28/daejeon` |

대전의 공개 위치 파일(15062798)에는 좌표가 없어 쓰지 않는다. 대전은 AI팀이 타슈 기준정보와 대조한 11월 28일 기준 자료만 받고, 다른 기준일이면 멈춘다. 다른 수집분을 쓰려면 먼저 대조하고 스크립트의 `DAEJEON_EDITION`과 `DAEJEON_UNMATCHED`를 고친다.

## 가정한 값

실제 대여소 등록 자료에 쓰지 않는다.

- `stationId`, `centerId`: 시험용 번호. 지자체와 원본 번호로 정해져 다시 만들어도 같다. 시각 자리가 0(`00000000-0000-7…`)이라 실제 번호와 구별된다. 센터는 지자체마다 하나다.
- `capacity`: 서울은 원본의 LCD·QR 설치 수량. 대전은 공개 자료에 없어 모두 10이다.
- `operating`은 모두 `true`, `changedAt`은 모두 2026년 12월 1일 0시다.
- `stationNo`: Integration 원본매핑 1.1의 규칙을 따른다. 대전에서 타슈 기준정보와 대조되지 않은 5곳과, 번호가 `ST`와 숫자로 되어 있지 않은 곳은 비운다. AI 서버도 그런 번호는 받지 않는다.
- 대전의 정비·시험용으로 보이는 7곳은 뺀다. AI팀이 학습 자료에서 뺀 목록과 같다. `ST1220`은 일반 이용이 되는 곳인지 확인되지 않았다.

## 로컬 prediction 채우기

AI 서버와의 통합 검증 전에 로컬 prediction의 대여소 사본과 재고를 AI팀에 준 파일로 채운다. 대여소가 사본과 파일에 다르게 있으면 AI 서버가 그 대여소를 보류한다(`STATION_NOT_FOUND`, `CAPACITY_MISMATCH`).

```bash
docker compose -f local/compose.yaml up -d
./gradlew :services:prediction:bootRun                                    # 테이블이 없을 때 한 번. 뜨면 테이블이 생긴다
./gradlew :services:prediction:bootRun --args='--moduta.tenant-id=002'
python3 -B scripts/ai-station-csv/fill_station_copy.py --prepare-refresh <결과 폴더>/001.csv <결과 폴더>/002.csv
```

- 로컬에만 쓴다. 주소를 받지 않고 `local/compose.yaml`의 PostgreSQL과 Kafka 컨테이너 안에서 넣는다. 지자체는 파일의 대여소 번호로 정하고, 시험용 번호가 아니거나 담당 센터 번호가 없으면 넣기 전에 멈춘다.
- 다시 돌리면 시험용 대여소를 모두 지우고 파일의 값으로 되돌린다. 다른 대여소는 그대로 둔다.
- 대여소 버전은 1이고, `changedAt`은 재고가 바뀐 시각으로도 쓴다.
- **재고는 가정한 값이다.** 번호로 정하므로 같은 대여소는 늘 같다. 대부분 0~거치대 수 사이이고, 스무 곳에 한 곳쯤은 초과 거치를 보려고 거치대 수의 2·3·4배로 둔다. 4배는 field-ops의 포화 긴급 기준(400%)이다. 재고가 없으면 AI 서버가 모든 대여소를 보류하고(`INVENTORY_UNAVAILABLE`), 부족한 곳과 남는 곳이 섞여야 마일리지와 재고 기준을 여러 경우로 볼 수 있다. 트럭 목표까지 보려면 아래의 운행 현황도 있어야 한다.
- `--prepare-refresh`는 예측 갱신이 AI 서버를 부르는 데 필요한 두 가지를 **없을 때만** 채운다. 빼면 대여소와 재고만 채우고 지자체 상태는 보여 주기만 한다.
  - 지자체 상태: 사본이 없으면 활성으로 넣는다. 없으면 예측 갱신이 회차를 건너뛴다(R-PRD-01).
  - rental의 재고·이용 토픽 셋: 로컬 지역 rental을 띄운 적이 없으면 없다. 재고 토픽이 없으면 예측 갱신이 재고가 밀린 것으로 보고 AI 서버를 부르지 않는다(`STOCK_LAGGED`, D-PRD-43). 이용 토픽이 없으면 부르되 대여·반납 건수를 비워 보낸다(D-PRD-27). 로컬 Kafka에는 볼륨이 없어 컨테이너를 새로 만들면 토픽이 사라진다. 그때는 다시 돌린다.
- 채운 지자체 상태의 번호는 0이라 실제 상태(1부터)를 막지 않는다. 로컬 tenant를 함께 띄우면 적용 확정 이벤트나 사본 대조가 실제 상태로 바꾸고, 그 상태가 활성이나 운영 중지가 아니면 예측 갱신은 다시 멈춘다. 예정 등록·교체·취소 이벤트만 오면 현재 상태는 그대로이고 다음 사본 대조가 맞춘다.

## 트럭 목표까지 볼 때: 운행 현황

AI 서버는 field-ops의 운행 현황(API-FOP-40)이 없는 센터의 트럭 목표를 보류한다(`OPERATIONS_UNAVAILABLE`). 수요 예측, 마일리지, 재고 기준만 볼 때는 필요 없다. 로컬 field-ops에는 시험용 센터와 대여소가 없으므로, 같은 포트에서 대신 답하는 서버를 띄워 둔다.

```bash
python3 -B scripts/ai-station-csv/serve_operation_status.py <결과 폴더>/001.csv <결과 폴더>/002.csv
```

- 지자체마다 `local/local.yaml`의 field-ops 포트를 쓴다. 이 PC 안에서만 받는다. 그 포트에 로컬 field-ops가 이미 떠 있으면 오류를 보여 주고 멈춘다.
- **로컬 field-ops를 띄우기 전에 이 서버를 끈다.** 이 서버가 먼저 떠 있으면 리눅스와 WSL에서는 field-ops가 포트가 겹쳐 뜨지 않는다. 맥에서는 오류 없이 함께 뜰 수 있고, 그러면 prediction이 실제 field-ops 대신 이 서버의 가정한 값을 받는다.
- 현황 시각(`statusAt`)은 부를 때마다 PC 시계의 1분 전으로 답한다. prediction은 받은 시각을 DB 시계로 적고 현황 시각이 그보다 늦으면 쓰지 않기 때문이다. 그래도 `refresh_omission`에 `STALE_OPS`가 남으면 DB 시계가 PC보다 1분 넘게 늦거나 30초쯤 넘게 빠른지 확인한다.
- **값은 가정한 것이다.** 센터마다 업무 중 차량 3대, 실은 정상 자전거 6대, 남은 공간 39대이고, 확정된 계획과 남은 작업은 없다. 다른 경우를 보려면 스크립트의 `TRUCKS`와 `NORMAL_LOAD`를 바꾼다.
- 예측 갱신은 이 응답의 센터별 대여소 목록으로 담당 센터를 다시 맞춘다(D-PRD-33). `fill_station_copy.py`에 넣은 것과 같은 파일을 준다.
- 로컬 field-ops를 쓰려면 시험용 대여소를 등록하고 센터 번호가 파일의 `centerId`와 같은지 확인한다.

## 예측 갱신 확인하기

prediction에 AI 서버의 주소와 토큰을 주고 다시 띄운다. 10분 경계 2분 30초 전마다 회차를 시작한다.

```bash
MODUTA_AI_BASE_URL=<AI 서버 주소> MODUTA_AI_TOKEN=<AI 전용 토큰> ./gradlew :services:prediction:bootRun
MODUTA_AI_BASE_URL=<AI 서버 주소> MODUTA_AI_TOKEN=<AI 전용 토큰> ./gradlew :services:prediction:bootRun --args='--moduta.tenant-id=002'
```

호출마다의 결과는 그 지자체 스키마의 `refresh_call`에, 보류한 대여소와 사유는 `refresh_hold`에 남는다.

## AI 서버 없이 시험할 때: 대역 서버

AI 서버의 준비 상태 조회와 예측 API 셋을 정해 둔 값으로 대신 답한다. 503, 응답 지연, 보류처럼 실제 AI 서버로는 원하는 때에 만들 수 없는 응답을 케이스마다 만든다. 로컬에서만 쓰고 이 PC 안에서만 받는다.

```bash
python3 -B scripts/ai-station-csv/serve_ai_predictions.py
```

대여소 사본과 재고, 운행 현황은 위와 같이 준비하고, 다른 터미널에서 prediction을 이 서버로 띄운다. 토큰은 확인하지 않으므로 비워도 된다. 지자체 둘을 함께 띄워도 설정과 받은 요청은 지자체마다 따로다. 포트 8000을 쓰고 있으면 `--port`로 바꾸고 주소도 맞춘다.

```bash
MODUTA_AI_BASE_URL=http://127.0.0.1:8000 ./gradlew :services:prediction:bootRun
```

설정하지 않으면 공통 양식의 시험 데이터 '예측-AI정상응답'과 같은 값으로 답한다.

- 재고 기준은 최소 5, 적정 10, 최대 18이고, 거치대가 그보다 적은 대여소는 거치대 수까지만 준다. 전체 목표는 요청에 담긴 지금 계획의 기준을 쓴다.
- 트럭 목표는 재고가 최소보다 적은 대여소만 배치 8대(최소와 적정 사이를 벗어나면 그 안의 가까운 값)이고 나머지는 작업 없음이다. 대여소-서울A(3대)와 대여소-서울B(12대)의 값이 여기서 나온다.
- 전체 계획의 번호는 `plan-20270108-1000`처럼 날짜와 예측 기준 시각이다. prediction은 같은 센터의 같은 계획 번호를 두 번 저장하지 못한다. 한 번 저장한 번호를 설정으로 다시 주면 트럭 저장이 실패한다.
- 요청의 재고가 비어 있는 대여소는 `INVENTORY_UNAVAILABLE`로 보류하고 재고 기준도 주지 않는다. 지금 계획에 없는 대여소의 전체 목표는 `PLAN_UNAVAILABLE`로 보류한다. 그 밖의 보류는 스스로 하지 않는다. 운행 현황이 없는 센터의 보류(`OPERATIONS_UNAVAILABLE`)도 설정으로 만든다.

### 응답 바꾸기

서버를 켜 둔 채 `/settings/{지자체 번호}`에 보낸다. 보낸 것이 설정의 전부라, 적지 않은 API는 정상으로 답하고 `{}`를 보내면 모두 정상으로 돌아간다. 모르는 항목은 400으로 거절하고 앞 설정을 그대로 둔다. `GET`으로 지금 설정을 본다.

```bash
curl -X PUT http://127.0.0.1:8000/settings/001 -d '{"mileage": {"status": 500}, "truck": {"delay": 40}}'
```

API는 `ready`(준비 상태 조회), `forecast`, `mileage`, `truck`이다. 값이 객체면 바꿀 때까지 계속 그렇게 답한다. 배열이면 요청마다 하나씩 차례로 쓰고, 다 쓰면 정상으로 답한다. prediction이 다시 시도한 요청도 하나로 센다.

배열은 보낸 뒤 처음 온 요청부터 쓰므로, 노린 회차의 바로 앞 회차가 끝난 뒤에 보낸다. 10:00 회차는 09:57:30에 시작하므로 09:50부터 09:57 사이다. 트럭은 전체 계획과 전체 목표가 같은 배열을 쓴다. 전체 계획은 짝수 시 정각 회차와, 앞 회차가 계획을 받지 못했거나 새 대여소가 생겨 계획을 다시 받아야 하는 회차에 요청한다.

| 항목 | 뜻 |
|---|---|
| `status` | HTTP 상태. 없으면 200 |
| `code` | 오류 코드. 없으면 상태에 맞는 값(500은 `INFERENCE_ERROR`, 503은 `BUNDLE_UNAVAILABLE`, 409는 `OUT_OF_ORDER` 등) |
| `delay` | 답하기 전에 기다리는 초 |
| `hold` | 보류할 대여소와 사유. `*`는 모든 대여소. 사유가 `""`이면 사유 없이 보류한다. 전체 계획의 재고 기준은 남는다 |
| `stations` | 대여소의 행에서 바꿀 부분. `*`는 모든 대여소. 대여소에 `null`을 적으면 행을 빼고, 배열을 적으면 그 수만큼 행을 담는다 |
| `body` | 본문에서 바꿀 부분. 형식이 틀린 응답을 만들 때 쓴다 |

`stations`와 `body` 안에서 `null`을 적은 항목은 뺀다. `hold`와 `stations`는 `ready`와 오류 응답에는 쓰지 못한다. 요청에 없는 대여소를 적었으면 서버 화면에 알린다.

| 만들 상황 | 설정 |
|---|---|
| 첫 시도만 500(TC-PRD-05-B06) | `{"mileage": [{"status": 500}]}` |
| 전체 계획 회차는 두 번 모두 500, 다음 회차는 정상(E05). 10:00처럼 전체 계획을 요청하는 회차 앞에 보낸다 | `{"truck": [{"status": 500}, {"status": 500}]}` |
| 08:30은 29초 뒤, 08:40은 두 번 모두 31초 뒤(B05) | `{"mileage": [{"delay": 29}, {"delay": 31}, {"delay": 31}]}` |
| 묶음 버전 없음(E11) | `{"ready": {"status": 503}}` |
| 준비 안 됨이지만 묶음 버전은 있음 | `{"ready": {"status": 503, "body": {"reason": null, "missing": ["mileage"], "bundleVersion": "bundle-001-01"}}}` |
| 묶음 버전이 달라 거절 | `{"truck": {"status": 409, "code": "BUNDLE_MISMATCH"}}` |
| 형식이 틀린 응답 | `{"forecast": {"body": {"bundleVersion": "other"}}}` |
| 행 없음, 같은 행 두 번, 음수 금액(E07) | `{"mileage": {"stations": {"<B>": null, "<D>": [{}, {}], "<신규>": {"mileage": {"value": {"rentalMileage": -1}}}}}}` |
| 목표는 모두 보류하고 재고 기준만(E12). 10:00처럼 전체 계획을 요청하는 회차 앞에 보낸다. 거치대가 15대 이상인 대여소에서 | `{"truck": [{"hold": {"*": "OPERATIONS_UNAVAILABLE"}, "stations": {"*": {"truckPlan": {"minInventory": 2, "targetInventory": 6, "maxInventory": 15}}}}]}` |

### 받은 요청 보기

`/requests/{지자체 번호}`가 API와 예측 기준 시각마다 받은 횟수(`counts`)와, 받은 순서대로의 시각과 본문(`requests`)을 준다. 형식이 틀려 거절한 요청도 남고, 기준 시각을 읽을 수 없으면 `null`로 센다. 케이스를 시작하기 전에 `DELETE`로 비운다. 인증 토큰은 남기지 않는다.

```bash
curl 'http://127.0.0.1:8000/requests/001?api=truck'
curl -X DELETE http://127.0.0.1:8000/requests/001
```

F-PRD-08 AI팀 자료 내보내기는 이 서버로 시험하지 않는다. 객체 보관처(S3)가 필요한데 로컬에는 두지 않는다. 1/8 로컬 통합 시험에서는 자동 테스트로 확인하고, 1/15 AWS 통합 시험에서 실제 버킷으로 실행한다.

## 테스트

`fill_station_copy.py`의 테스트는 PostgreSQL과 Kafka 컨테이너를 띄우므로 Docker가 켜져 있어야 한다.

```bash
python3 -B -m unittest discover -s scripts/ai-station-csv -p 'test_*.py'
```
