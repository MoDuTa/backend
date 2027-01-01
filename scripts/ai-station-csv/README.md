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
python3 -B scripts/ai-station-csv/fill_station_copy.py <결과 폴더>/001.csv <결과 폴더>/002.csv
```

- 로컬에만 쓴다. DB 주소를 받지 않고 `local/compose.yaml`의 PostgreSQL 컨테이너 안에서 넣는다. 지자체는 파일의 대여소 번호로 정하고, 시험용 번호가 아니거나 담당 센터 번호가 없으면 넣기 전에 멈춘다.
- 다시 돌리면 시험용 대여소를 모두 지우고 파일의 값으로 되돌린다. 다른 대여소는 그대로 둔다.
- 대여소 버전은 1이고, `changedAt`은 재고가 바뀐 시각으로도 쓴다.
- **재고는 가정한 값이다.** 번호로 정하므로 같은 대여소는 늘 같다. 대부분 0~거치대 수 사이이고, 스무 곳에 한 곳쯤은 초과 거치를 보려고 거치대 수의 2·3·4배로 둔다. 4배는 field-ops의 포화 긴급 기준(400%)이다. 재고가 없으면 AI 서버가 모든 대여소를 보류하고(`INVENTORY_UNAVAILABLE`), 부족한 곳과 남는 곳이 섞여야 마일리지와 재고 기준을 여러 경우로 볼 수 있다. 트럭 목표까지 보려면 field-ops의 운행 현황도 있어야 한다. 없으면 AI 서버가 트럭 목표를 보류한다(`OPERATIONS_UNAVAILABLE`).
- 지자체 상태가 `없음`이나 활성·운영 중지가 아닌 값으로 나오면 예측 갱신이 돌지 않는다. 로컬 tenant의 상태가 prediction에 들어왔는지 확인한다. 지자체 상태는 이 스크립트가 채우지 않는다.
- 예측 갱신은 field-ops의 응답으로 담당 센터를 다시 맞춘다. 로컬 field-ops에 시험용 대여소를 등록했으면 센터 번호가 파일의 `centerId`와 같은지 확인한다(D-PRD-33).

## 테스트

`fill_station_copy.py`의 테스트는 PostgreSQL 컨테이너를 하나 띄우므로 Docker가 켜져 있어야 한다.

```bash
python3 -B -m unittest discover -s scripts/ai-station-csv -p 'test_*.py'
```
