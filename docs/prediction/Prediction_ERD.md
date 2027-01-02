# 예측(prediction) 서비스 ERD

- 서비스와 담당 · prediction(예측) / 규성
- 기준 · [예측 기능명세서](./Prediction_기능명세서.md) F-PRD-01~08, D-PRD-01~45
- 배포와 소유 범위 · 지역(지자체마다 따로 배포) / 스키마 `r{지자체 번호}_prediction`, 예시 `r001_prediction` / DB 계정 `r001_prediction_app`
- 실행용 정의 · [Prediction_ERD.sql](./Prediction_ERD.sql). 이 문서의 3장과 같은 정의에서 함께 만든 파일입니다. 지자체 001용 예시이고, 다른 지역에는 스키마 이름의 세 자리 번호만 바꿔 똑같이 적용합니다

[공통 API·DB 규격](../공통_API·DB규격.md) 5·7·10장을 따릅니다. "(안)"은 작성자 제안값입니다. 업무 규칙과 흐름은 기능명세서의 번호로 가리키고 여기에 다시 쓰지 않습니다. 지역 스키마라 업무 테이블에 지자체 번호 컬럼을 두지 않습니다(규격 7.1). 자기 지자체 번호는 배포 설정에서 읽고, 다른 지자체의 이벤트는 저장 전에 버립니다(F-PRD-04 3단계).

## 1. 전체 그림

테이블 24개를 일곱 묶음으로 봅니다.

| 묶음 | 테이블 | 다루는 기능 |
|---|---|---|
| 사본 | `station_copy`, `tenant_snapshot`, `copy_sync_run` | 예측 대상 사본 반영(F-PRD-04), 대여소 사본 대조(F-PRD-07) |
| 기록 | `station_stock`, `stock_history`, `usage_event`, `relocation_done` | 재고·이용 기록 남기기(F-PRD-03) |
| 갱신 회차 | `prediction_state`, `prediction_api_state`, `refresh_run`, `refresh_call`, `refresh_omission`, `refresh_hold` | 예측 갱신(F-PRD-05)의 회차 잡기, API별 호출·순번·상태, 갱신 기록 조회(F-PRD-02), 예측 현황 조회(F-PRD-01) |
| 운행 현황 | `ops_snapshot`, `ops_snapshot_station` | 예측 갱신(F-PRD-05) 2단계 |
| 계획 | `relocation_plan`, `relocation_plan_station`, `truck_target`, `truck_target_station`, `center_plan_state` | 예측 갱신(F-PRD-05) 5·6단계, 계획 최신 상태 제공(F-PRD-06), 예측 현황 조회(F-PRD-01) |
| 정책과 예측 | `mileage_policy`, `forecast`, `forecast_error` | 예측 갱신(F-PRD-05) 5~7단계, 예측 오차 조회(F-PRD-02) |
| 내보내기 | `export_run` | AI팀 자료 내보내기(F-PRD-08) |

```mermaid
erDiagram
    refresh_run ||--o{ refresh_call : "회차마다 API 셋"
    refresh_call ||--o{ refresh_hold : "호출과 함께 지움"
    refresh_run ||--o{ refresh_omission : "회차와 함께 지움"
    refresh_run ||--o{ ops_snapshot : "회차와 함께 지움"
    ops_snapshot ||--o{ ops_snapshot_station : "현황과 함께 지움"
    refresh_run ||--o{ relocation_plan : "회차와 함께 지움"
    relocation_plan ||--o{ relocation_plan_station : "계획과 함께 지움"
    relocation_plan ||--o{ truck_target : "저장된 계획의 목표만 저장"
    refresh_run ||--o{ truck_target : "회차와 함께 지움"
    truck_target ||--o{ truck_target_station : "목표와 함께 지움"
    relocation_plan_station ||--o{ truck_target_station : "그 계획에 재고 기준이 있"
    relocation_plan ||--o{ center_plan_state : "가리키는 계획이 있어야 함"
    truck_target ||--o{ center_plan_state : "가리키는 목표는 같은 계획"
    refresh_run ||--o{ mileage_policy : "회차와 함께 지움"
    refresh_run ||--o{ forecast : "회차와 함께 지움"
    forecast ||--o{ forecast_error : "예측값과 함께 지움"
    station_copy {
        varchar station_id PK
        varchar status
    }
    tenant_snapshot {
        smallint singleton_id PK
    }
    copy_sync_run {
        date sync_date PK
        integer attempt_no PK
        varchar result
    }
    station_stock {
        varchar station_id PK
    }
    stock_history {
        varchar station_id PK
        bigint stock_seq PK
    }
    usage_event {
        varchar rental_id PK
        varchar usage_type PK
    }
    relocation_done {
        varchar visit_id PK
    }
    prediction_state {
        smallint singleton_id PK
    }
    prediction_api_state {
        varchar api_type PK
        varchar refresh_status
    }
    refresh_run {
        timestamptz base_at PK
        varchar status
    }
    refresh_call {
        timestamptz base_at PK, FK
        varchar api_type PK
        varchar status
    }
    refresh_hold {
        timestamptz base_at PK, FK
        varchar api_type PK, FK
        varchar station_id PK
    }
    refresh_omission {
        bigint omission_id PK
        timestamptz base_at FK
    }
    ops_snapshot {
        varchar center_id PK
        timestamptz base_at PK, FK
    }
    ops_snapshot_station {
        varchar center_id PK, FK
        timestamptz base_at PK, FK
        varchar station_id PK
    }
    relocation_plan {
        varchar center_id PK
        varchar plan_id PK
        timestamptz base_at FK
    }
    relocation_plan_station {
        varchar center_id PK, FK
        varchar plan_id PK, FK
        varchar station_id PK
    }
    truck_target {
        varchar center_id PK, FK
        timestamptz base_at PK, FK
        varchar plan_id FK
    }
    truck_target_station {
        varchar center_id PK, FK
        timestamptz base_at PK, FK
        varchar station_id PK, FK
        varchar plan_id FK
    }
    center_plan_state {
        varchar center_id PK, FK
        varchar plan_id FK
        timestamptz target_base_at FK
    }
    mileage_policy {
        timestamptz base_at PK, FK
        varchar station_id PK
    }
    forecast {
        timestamptz base_at PK, FK
        varchar station_id PK
        integer horizon_min PK
    }
    forecast_error {
        timestamptz base_at PK, FK
        varchar station_id PK, FK
        integer horizon_min PK, FK
    }
    export_run {
        varchar export_type PK
        date target_date PK
        varchar status
    }
```

그림에는 PK, FK, 상태 컬럼만 넣었습니다. AI 결과는 모두 `refresh_run`의 회차(예측 기준 시각)에 매달립니다. 요청 번호, 정책 순번, 묶음 버전, 마일리지 정책의 유효 구간(예측 기준 시각부터 다음 경계까지, D-PRD-19)은 호출마다 하나라 `refresh_call`에만 두고 결과 표에 복사하지 않습니다. 실제로 쓴 모델이나 규칙과 그 버전은 대여소마다 다를 수 있어 결과 행에 둡니다(D-PRD-11. 예측 오차의 예측 모델 버전은 집계용으로 복사). 대여소 번호, 센터 번호, 대여 번호는 다른 서비스의 값이라 FK 없이 값만 저장합니다(4장). `station_stock`·`stock_history`·`usage_event`·`relocation_done`은 대여소 사본에 없는 대여소의 기록도 받아야 해서 `station_copy`에 FK를 걸지 않습니다(F-PRD-03 E1). `outbox_event`는 공통 테이블이라 그림에서 뺐습니다(5장).

## 2. 테이블 목록

S는 이 지자체의 대여소 수입니다. 회차 수는 10분 주기(안)로 하루 144, 그중 전체 계획이 12, 전체 목표가 132입니다.

| 테이블 | 뜻 | 기능명세서 0.2 데이터 | 스키마 | 예상 건수와 근거 |
|---|---|---|---|---|
| `station_copy` | 대여소 한 곳의 사본. 예측 대상 대여소를 고르는 기준 | 대여소 사본 | `r001_prediction` | 이 지자체의 대여소 수(폐쇄 포함). 아래에서 S로 씀 |
| `tenant_snapshot` | 이 지자체의 현재 상태와 남은 예정 한 건 | 지자체 사본 | `r001_prediction` | 지역 스키마에 1행 |
| `copy_sync_run` | 하루 한 번 사본 대조의 실행 한 번 | 대조 기록 | `r001_prediction` | 하루 1~2행 × 90일 |
| `station_stock` | 대여소의 최신 재고 | 재고 기록(최신 값) | `r001_prediction` | S 이하. 재고 변경을 한 번이라도 받은 대여소 수 |
| `stock_history` | 대여소 재고가 바뀐 때와 값 | 재고 기록 | `r001_prediction` | 하루 대여·반납·재배치 건수의 합(재고가 바뀐 횟수) × 90일 |
| `usage_event` | 대여소에서 대여가 시작되거나 반납된 일 한 건 | 이용 기록 | `r001_prediction` | 하루 대여 건수 × 2 × 90일 |
| `relocation_done` | field-ops가 보낸 대여소 방문 한 번의 정상 배치·수거 확정 대수 | 재배치 완료 기록 | `r001_prediction` | 하루 재배치 방문 수 × 90일 |
| `prediction_state` | 이 지자체의 예측 갱신에서 API를 가리지 않는 값 | 갱신 기록(재고 기준을 마지막으로 저장한 시각) | `r001_prediction` | 지역 스키마에 1행 |
| `refresh_run` | 예측 갱신 한 회차. 세 호출이 함께 쓰는 값 | 갱신 기록 | `r001_prediction` | 하루 144행(10분 주기) × 90일 = 약 13,000행 |
| `refresh_omission` | 회차에서 빠진 대여소나 센터 한 건과 사유 | 갱신 기록(누락), 계획 최신 상태(누락 여부) | `r001_prediction` | 평소 0에 가까움. 담당 센터를 모르는 대여소와 '현황 없음' 센터가 이어지면 그 수 × 회차 수 |
| `ops_snapshot` | 회차마다 field-ops가 답한 센터 한 곳의 운행 현황 | 운행 현황 | `r001_prediction` | 센터 수 × 144 × 90일 |
| `ops_snapshot_station` | 운행 현황의 대여소 한 곳 | 운행 현황(대여소별) | `r001_prediction` | S × 144 × 90일. 대여소 1,000곳이면 약 1,300만 행 |
| `relocation_plan` | AI가 준 센터 한 곳의 전체 계획 | 재배치 계획, 재고 기준(적용 구간) | `r001_prediction` | 센터 수 × 12(2시간 주기) × 90일. 복구로 받은 것이 더해짐 |
| `relocation_plan_station` | 전체 계획의 대여소 한 곳. 재고 기준과 초기 트럭 작업안 | 재고 기준, 재배치 계획(대여소별) | `r001_prediction` | S × 12 × 90일. 대여소 1,000곳이면 약 110만 행 |
| `truck_target` | AI가 준 센터 한 곳의 한 회차 트럭 목표 | 트럭 목표 | `r001_prediction` | 센터 수 × 132(전체 목표 회차) × 90일 |
| `truck_target_station` | 트럭 목표의 대여소 한 곳 | 트럭 목표(대여소별) | `r001_prediction` | S × 132 × 90일. 1,000곳이면 약 1,200만 행. 목표가 보류된 대여소는 행이 없음 |
| `center_plan_state` | 센터마다 지금 쓰는 계획과 가장 최근 트럭 목표를 가리키는 행 | 계획 최신 상태 | `r001_prediction` | 센터 수 |
| `mileage_policy` | 한 회차의 대여소 한 곳 마일리지 지급 조건 | 마일리지 정책 | `r001_prediction` | S × 144 × 90일. 대여소 1,000곳이면 약 1,300만 행. 보류된 대여소는 행이 없음 |
| `forecast` | 한 회차의 대여소·구간 하나에 대한 예측값 | 예측값 | `r001_prediction` | S × 144 × 3(30·60·120분) × 90일. 대여소 1,000곳이면 약 3,900만 행 |
| `forecast_error` | 구간이 끝난 예측값 하나를 실제와 맞댄 결과 | 예측 오차 | `r001_prediction` | 예측값 수와 같거나 조금 적음 |
| `export_run` | AI팀 자료 내보내기의 자료 종류·날짜별 실행 한 번 | 내보내기 기록 | `r001_prediction` | 하루 2행 × 90일 |
| `prediction_api_state` | 예측 API 하나의 예측 상태와 순번 발급 | 갱신 기록(마지막 성공 시각), 지자체 예측 상태 | `r001_prediction` | 지역 스키마에 3행 |
| `refresh_call` | 한 회차의 예측 API 호출 하나 | 갱신 기록(API별 호출) | `r001_prediction` | 하루 432행(회차 144 × API 3) × 90일 = 약 39,000행 |
| `refresh_hold` | AI가 보류한 대여소 한 곳과 사유 | 보류 기록 | `r001_prediction` | 평소에는 적음. 상한은 S × 432 × 90일이고, 그만큼 결과 표의 행이 줄어듦 |

**시계열의 크기.** 회차마다 대여소 수만큼 행이 생기는 표가 여섯 개입니다(`ops_snapshot_station`, `truck_target_station`, `mileage_policy`, `forecast`, `forecast_error`, 그리고 2시간마다의 `relocation_plan_station`). 대여소 한 곳이 하루에 만드는 행은 운행 현황 144 + 트럭 목표 132 + 마일리지 정책 144 + 예측값 432 + 예측 오차 432 + 재고 기준 12 = 약 1,300행입니다. 90일(안) 보존이면 대여소 1,000곳인 지자체에 약 1억 1,700만 행, 2,700곳이면 약 3억 1,500만 행입니다. 예측값과 예측 오차가 120분 구간을 회차마다 받으면서 하루 300행에서 432행으로 늘었습니다. 재고 기록과 이용 기록은 이용량에 비례해 하루 대여 10만 건이면 90일에 각각 약 1,800만 행입니다. 표를 날짜로 나누는 일과 보존 기간 조정은 7장에 남겼습니다.

## 3. 테이블 정의

'쓰는 기능'의 번호는 아래 기능을 가리킵니다.

| 번호 | 기능 |
|---|---|
| F-PRD-01 | 예측 현황 조회 |
| F-PRD-02 | 갱신 기록·예측 오차 조회 |
| F-PRD-03 | 재고·이용 기록 남기기 |
| F-PRD-04 | 예측 대상 사본 반영 |
| F-PRD-05 | 예측 갱신 |
| F-PRD-06 | 계획 최신 상태 제공 |
| F-PRD-07 | 대여소 사본 대조 |
| F-PRD-08 | AI팀 자료 내보내기 |

prediction이 발급하는 번호는 요청 번호(UUIDv7 36자)와 정책 순번(bigint)뿐이고, 둘 다 API마다 따로 발급합니다. 대여소 번호와 대여 번호는 지자체 번호를 앞에 붙인 40자, 센터 번호는 bike가 발급한 정비센터 번호(UUIDv7 36자)입니다. 계획 번호, 묶음 버전, 정책 이름, 모델 버전은 AI가 주는 값이고 40자 이하로 받기로 했습니다(12/30 AI팀 명세).

**pod 2개에서 중복을 막는 장치.** 두 가지를 씁니다. 표의 '보장할 동작' 칸에 어느 것인지 적었습니다.

1. 유일 제약. 같은 예측 기준 시각의 회차, 같은 대여소·차수의 재고 기록, 같은 대여 번호의 이용 기록, 같은 예측값의 오차가 두 번 들어가지 않게 합니다. `INSERT … ON CONFLICT DO NOTHING`의 들어간 행 수로 진행 여부를 정합니다.
2. 조건을 건 갱신. `UPDATE … WHERE base_at = ? AND api_type = ? AND status = 'RUNNING'`, `… WHERE station_version < ?`, `… WHERE last_policy_seq < ?`처럼 읽은 값을 조건에 넣고, 바뀐 행이 1일 때만 다음 일(결과 저장, 이벤트 기록, 경보 요청)을 합니다. 스케줄은 ShedLock으로 한 pod만 실행하지만 이 조건은 그대로 둡니다(D-PRD-18, 공통 규격 10장 `shedlock`).

10분 주기 스케줄이 두 pod에서 함께 돌면 `refresh_run`에 먼저 들어간 쪽만 field-ops와 예측 API를 부릅니다. 예측 오차 계산(F-PRD-05 7단계)은 회차를 잡은 pod가 재고·이용 이벤트를 다 처리한 것을 확인한 회차에만 합니다(D-PRD-44). 앞 회차의 7단계가 늦게 끝나 겹치더라도 PK 때문에 예측값마다 한 행만 남습니다.

**기준값을 두는 곳.** 기능명세서 0.5의 기준값(갱신 주기 10분, 회차를 시작하는 시각 2분 30초 전, 입력을 모으는 시각 2분 전, AI를 부르는 시각, 재고·이용 이벤트를 기다리는 시간 20초, 전체 계획 주기 2시간, 응답 대기 30초, 예측값 구간 30·60·120분, 오차 계산 시점, 운행 현황 유효 시간, 갱신 중단 기준 30분, 내보내기 시각 03:00과 올리기 마감 03:50, 보존 90일)은 테이블에 두지 않고 배포 설정에 둡니다. 이유는 셋입니다. 지역마다 다르게 정하거나 화면에서 고치는 기능이 없습니다. 주기처럼 AI팀과 정한 "(안)" 값이 섞여 있어 1월 9일 실험 뒤 모든 지역에 한꺼번에 바뀝니다. 값이 바뀌어도 이미 저장한 행은 그때의 값(유효 구간의 시작과 끝, 구간의 분, 구간 끝 시각)을 행 안에 갖고 있어 다시 계산할 필요가 없습니다. 같은 이유로 검사 제약에 10분·30분·120분 같은 숫자를 넣지 않았습니다.

### 3.1 station_copy

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `station_id` | varchar(40) | N | 없음 | 대여소 번호. station이 발급 | F-PRD-01·03·04·05·07 |
| `latitude` | numeric(10,7) | N | 없음 | 위도 | F-PRD-04·07 |
| `longitude` | numeric(10,7) | N | 없음 | 경도 | F-PRD-04·07 |
| `rack_count` | integer | N | 없음 | 거치대 수. 갱신 입력의 수용량이고 재고 기준 검증의 상한 | F-PRD-04·05·07 |
| `status` | varchar(16) | N | 없음 | 대여소 운영 상태. 운영만 예측 대상(R-PRD-01) | F-PRD-01·04·05·07 |
| `station_version` | bigint | N | 없음 | 반영한 대여소 버전 | F-PRD-04·07 |
| `station_name` | text | Y | 없음 | 대여소 이름 원문. station 원본(`text`)과 같은 길이로 두고 자르지 않음(Station D-STN-34). 대여소 기준정보 파일에만 씀. EV-STN-01과 API-STN-16의 `stationName` | F-PRD-04·07·08 |
| `changed_at` | timestamptz | N | now() | 이 버전의 변경 적용 시각. EV-STN-01과 API-STN-16의 `changedAt` | F-PRD-04·07·08 |
| `center_id` | varchar(40) | Y | 없음 | 담당 센터 번호. field-ops가 정함. API-FOP-40의 센터별 담당 대여소 목록으로 맞추고, 모르면 NULL(D-PRD-33) | F-PRD-01·05·08 |
| `station_no` | text | Y | 없음 | 대여소 공개 자료 번호. API-ITG-11의 `stationNo`. 확인된 번호가 없으면 NULL. 대여소 기준정보 파일에만 씀(D-PRD-23) | F-PRD-08 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_station_copy` | `station_id` | 대여소당 한 행 | R-PRD-01 |
| CHECK | `ck_station_status` | `status IN ('WAIT_INSTALL','OPERATING','PAUSED','CLOSED')` | 허용된 운영 상태만 저장 | Station 0.3 |
| CHECK | `ck_station_values` | `rack_count >= 1 AND station_version >= 1 AND latitude BETWEEN -90 AND 90 AND longitude BETWEEN -180 AND 180` | 거치대 수·버전·좌표의 범위 | 규격 7.1 |
| INDEX | `ix_station_operating` | `(station_id) WHERE status = 'OPERATING'` | 예측 대상 대여소 고르기(F-PRD-05 3단계) | R-PRD-01 |

`INSERT … ON CONFLICT (station_id) DO UPDATE … WHERE station_copy.station_version < EXCLUDED.station_version`으로 반영합니다. 보통 토픽과 대량 토픽의 순서가 섞이거나 이벤트와 하루 한 번 대조(F-PRD-07)가 겹쳐도 큰 버전만 남습니다(F-PRD-04 E1). 지역 스키마라 지자체 번호 컬럼은 두지 않고, 다른 지자체의 대여소 변경은 저장 전에 버립니다.

좌표·이름·변경 적용 시각·공개 자료 번호는 매 회차의 AI 요청에는 넣지 않고 대여소 기준정보 파일(F-PRD-08)에만 씁니다(D-PRD-23). 파일을 다시 만들지는 `updated_at`으로 정합니다(3.21).

`center_id`와 `station_no`는 station의 값이 아니라 대여소 변경(EV-STN-01)과 대조(F-PRD-07)의 반영 문장에 넣지 않습니다. 넣으면 대여소가 바뀔 때마다 지워집니다. 두 컬럼은 값이 달라진 행만 고칩니다(`IS DISTINCT FROM`). 같은 값으로 고치면 `updated_at`이 바뀌어 날마다 파일을 올리게 됩니다. `changed_at`과 `station_version`은 그대로 둡니다.

- `center_id`: F-PRD-05 2단계가 운행 현황 응답을 받으면 그 목록에 든 대여소를 모두 맞춥니다(운영이 아닌 대여소도 포함). 비우는 것은 운영 대여소만이고, 응답의 어느 목록에도 없을 때입니다. 운영 대여소의 지금 `center_id` 가운데 하나라도 응답의 센터에 없거나, 값이 규칙에 어긋난 센터가 있거나, 담당 대여소가 하나도 오지 않았으면 응답이 덜 온 것으로 보고 이번에는 비우지 않습니다. 예측 API를 부르기 전에 커밋합니다. F-PRD-08 3단계도 파일을 만들기 전에 같은 문장으로 맞춥니다(D-PRD-33).
- `station_no`: F-PRD-08 3단계가 하루 한 번 맞춥니다. 응답이 잘못됐으면 한 행도 고치지 않습니다(F-PRD-08 E3).

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `status` | WAIT_INSTALL | 설치 대기 | Station 0.3 |
| `status` | OPERATING | 운영 | Station 0.3 |
| `status` | PAUSED | 일시 중지 | Station 0.3 |
| `status` | CLOSED | 폐쇄 | Station 0.3 |

### 3.2 tenant_snapshot

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `singleton_id` | smallint | N | 1 | 지역 안의 단일 사본 표시. 항상 1 | F-PRD-04·05·07 |
| `current_status` | varchar(16) | N | 없음 | 적용 확정된 현재 상태 | F-PRD-04·05·07 |
| `is_refresh_target` | boolean | N | 없음 | 현재 상태의 예측 갱신 판정값. 활성·운영 중지면 참(R-PRD-01) | F-PRD-01·05 |
| `applied_no` | bigint | N | 없음 | 현재 적용 번호 | F-PRD-04·07 |
| `applied_at` | timestamptz | N | 없음 | 현재 상태가 적용된 시각 | F-PRD-04 |
| `latest_change_no` | bigint | N | 없음 | 예정 등록·교체·취소를 포함한 최신 변경 번호 | F-PRD-04·07 |
| `reservation_no` | bigint | Y | 없음 | 남은 예정의 예약 번호 | F-PRD-04·07 |
| `scheduled_status` | varchar(16) | Y | 없음 | 예정 상태. 예측 대상 판정에는 쓰지 않음 | F-PRD-04·07 |
| `scheduled_at` | timestamptz | Y | 없음 | 예정의 적용 시각 | F-PRD-04·07 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_tenant_snapshot` | `singleton_id` | 지역당 한 행 | D-PRD-13 |
| CHECK | `ck_tenant_singleton` | `singleton_id = 1` | 두 번째 행을 만들지 못함 | D-PRD-12 |
| CHECK | `ck_tenant_status` | `current_status IN ('REGISTERED','READY','ACTIVE','PAUSED','ENDED') AND is_refresh_target = (current_status IN ('ACTIVE','PAUSED')) AND applied_no <= latest_change_no` | 허용된 상태만 저장하고 판정값이 상태와 어긋나지 않음 | R-PRD-01 |
| CHECK | `ck_tenant_schedule` | `(reservation_no IS NULL AND scheduled_status IS NULL AND scheduled_at IS NULL) OR (reservation_no IS NOT NULL AND scheduled_status IS NOT NULL AND scheduled_status IN ('REGISTERED','READY','ACTIVE','PAUSED','ENDED') AND scheduled_at IS NOT NULL)` | 예정 칸은 함께 있거나 함께 빔 | 공통 설계 8장 |

구조는 billing·bike의 `tenant_snapshot`과 같고 판정값만 `is_refresh_target` 하나입니다. tenant가 주는 판정값 7개(Tenant R-TNT-01)에는 예측용이 없어 prediction이 현재 상태에서 계산해 넣습니다. 예정은 저장만 하고 판정에 쓰지 않으므로 예정 쪽 판정값은 두지 않습니다(F-PRD-04 2단계).

현재 상태는 `UPDATE … WHERE applied_no < :받은 현재 적용 번호`로, 예정은 `UPDATE … WHERE latest_change_no < :받은 변경 번호`로 따로 바꿉니다. 적용 확정 이벤트 하나에 두 번호가 함께 오면 한 트랜잭션에서 예정과 `latest_change_no`를 먼저, 현재 상태와 `applied_no`를 나중에 바꿉니다. 순서를 바꾸면 `ck_tenant_status`의 `applied_no <= latest_change_no`에 걸립니다. 같은 번호나 작은 번호는 바뀐 행이 0입니다(F-PRD-04 E2). 하루 한 번 대조(F-PRD-07 4단계)도 같은 조건을 써서 늦게 온 응답이 앞선 값을 덮지 못합니다. 행이 없으면 적용 확정이 아니어도 받은 현재 상태와 두 번호로 첫 행을 만듭니다. 행이 없을 때 대여소 변경을 받으면 그 이벤트의 트랜잭션을 끝낸 뒤 Tenant F-TNT-14로 한 번 물어 같은 방법으로 만듭니다(D-PRD-13). 아직 행이 없을 때도 두 pod가 서로를 덮지 않게, 반영하는 트랜잭션은 이 표를 `LOCK TABLE … IN SHARE ROW EXCLUSIVE MODE`로 잠그고 읽은 뒤 한 문장으로 저장합니다. 읽는 쪽은 막지 않습니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `current_status / scheduled_status` | REGISTERED | 등록 대기 | Tenant R-TNT-01 |
| `current_status / scheduled_status` | READY | 준비 | Tenant R-TNT-01 |
| `current_status / scheduled_status` | ACTIVE | 활성 | Tenant R-TNT-01 |
| `current_status / scheduled_status` | PAUSED | 운영 중지 | Tenant R-TNT-01 |
| `current_status / scheduled_status` | ENDED | 운영 종료 | Tenant R-TNT-01 |

### 3.3 copy_sync_run

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `sync_date` | date | N | 없음 | 대조 날짜(한국 시간) | F-PRD-07 |
| `attempt_no` | integer | N | 없음 | 그날의 시도 순번. 끝내지 못해 1시간(안) 뒤 다시 하면 2(F-PRD-07 E1~E4) | F-PRD-07 |
| `started_at` | timestamptz | N | 없음 | 대조 시각 | F-PRD-07 |
| `finished_at` | timestamptz | Y | 없음 | 끝난 시각. 진행 중이면 NULL | F-PRD-07 |
| `result` | varchar(16) | Y | 없음 | 대여소 대조 결과. 진행 중이면 NULL | F-PRD-07 |
| `fixed_station_count` | integer | N | 0 | 고친 대여소 수 | F-PRD-07 |
| `tenant_result` | varchar(16) | Y | 없음 | 지자체 상태 대조 결과. tenant에 묻기 전이면 NULL | F-PRD-07 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_copy_sync_run` | `sync_date, attempt_no` | 같은 날 같은 시도를 pod 2개 중 먼저 넣은 쪽만 진행 | D-PRD-12 |
| CHECK | `ck_sync_result` | `(result IS NULL) = (finished_at IS NULL) AND (result IS NULL OR result IN ('SUCCEEDED','FAILED'))` | 끝난 실행에만 결과가 있음 | F-PRD-07 |
| CHECK | `ck_sync_tenant` | `tenant_result IS NULL OR tenant_result IN ('SAME','FIXED','NO_RESPONSE')` | 허용된 지자체 대조 결과만 저장 | F-PRD-07 4단계 |
| CHECK | `ck_sync_values` | `attempt_no >= 1 AND fixed_station_count >= 0` | 순번과 건수의 범위 | F-PRD-07 |

대조 자체는 버전 조건을 건 갱신이라 두 번 돌아도 결과가 같습니다. 이 행은 station·tenant를 두 번 부르지 않게 하고 결과를 남기는 용도입니다.

같은 날의 앞 시도 가운데 시작한 지 1시간(안)이 지나지 않은 것도, 성공한 것도 없을 때만 다음 순번을 `INSERT … ON CONFLICT DO NOTHING`으로 넣습니다. 날짜가 바뀌는 때에 전날의 시도가 아직 돌고 있을 수 있으므로, 시작한 지 1시간(안)이 지나지 않았고 `finished_at`이 NULL인 시도가 다른 날짜에 있어도 넣지 않고 1분 뒤 다시 봅니다. 성공했어도 `tenant_result`가 NO_RESPONSE이고 `tenant_snapshot`에 행이 없으면 성공으로 보지 않습니다(F-PRD-07 E4). 다음 시도를 넣을 때 시작한 지 1시간(안)이 지나도록 끝나지 않은 시도는 FAILED로 닫습니다. 끝내는 갱신은 `finished_at IS NULL`을 조건으로 걸어, 닫힌 시도가 뒤늦게 끝나도 결과를 바꾸지 못합니다(E3). 시각은 DB 시각으로 판정합니다. `sync_date`는 지자체별로 나눈 시작 시각이 지나야 그날이 되므로, 그 전까지는 전날의 대조를 이어서 다시 합니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `result` | SUCCEEDED | 성공 | F-PRD-07 |
| `result` | FAILED | 실패(station 무응답·오류, 계약과 다른 값, 목록에서 본 버전에 이르지 못한 대여소가 있음, 끝나지 않은 채 닫힘). `fixed_station_count`에는 그때까지 고친 수를 남김 | F-PRD-07 E1~E3 |
| `tenant_result` | SAME | 사본과 같음 | F-PRD-07 4단계 |
| `tenant_result` | FIXED | 사본을 고침 | F-PRD-07 4단계 |
| `tenant_result` | NO_RESPONSE | tenant 무응답·오류, 계약과 다른 값. 지금 사본을 그대로 씀 | F-PRD-07 4단계, E4 |

### 3.4 station_stock

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `station_id` | varchar(40) | N | 없음 | 대여소 번호. 대여소 사본에 없어도 저장(F-PRD-03 E1) | F-PRD-01·03·05 |
| `stock_count` | integer | N | 없음 | 대여 가능 자전거 수 | F-PRD-01·03·05 |
| `stock_seq` | bigint | N | 없음 | 반영한 가장 큰 재고 차수. rental이 대여소마다 올림 | F-PRD-03 |
| `changed_at` | timestamptz | N | 없음 | 그 차수로 바뀐 시각 | F-PRD-01·03 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_station_stock` | `station_id` | 대여소당 한 행 | D-PRD-05 |
| CHECK | `ck_stock_values` | `stock_count >= 0 AND stock_seq >= 1` | 재고와 차수의 범위 | R-PRD-01 |

`INSERT … ON CONFLICT (station_id) DO UPDATE … WHERE station_stock.stock_seq < EXCLUDED.stock_seq OR (station_stock.stock_seq = EXCLUDED.stock_seq AND :다시 보내기 표시)`. 늦게 온 작은 차수는 이력에만 남고 최신 재고를 바꾸지 않습니다(F-PRD-03 1단계, 부록 B.2). '다시 보내기' 표시가 있으면 같은 차수라도 받은 수량으로 맞춥니다(Rent D-RNT-155). rental은 같은 차수에 다른 수량을 내지 않으므로(Rent D-RNT-107) 평소에는 값이 바뀌지 않습니다.

최신 값을 `stock_history`와 나눈 것은 시민 지도 조회(F-PRD-01)와 갱신 입력(F-PRD-05 3단계)이 대여소마다 한 행만 읽게 하려는 것입니다. 이 행이 없는 대여소는 갱신 입력에 재고를 빈 값(null)으로 넣고, 포화도 단계는 예측 불가로 보입니다(R-PRD-01·03).

갱신 입력의 재고는 입력을 모으는 시각(`refresh_run.snapshot_at`)까지의 값입니다. `station_stock.changed_at < :입력을 모으는 시각`이면 이 행의 값을 쓰고, 그 뒤에 바뀐 대여소만 `stock_history`에서 `changed_at < :입력을 모으는 시각`인 가장 큰 차수를 찾습니다(`ix_shist_station_time`). 그런 행이 없으면 재고 기록이 없는 것으로 봅니다. 이용 건수(3.6)와 끝을 같게 하려는 것입니다(D-PRD-19). 입력을 만드는 때까지 받은 행을 모두 씁니다. 받은 시각은 조건에 넣지 않습니다. 재고 변경 이벤트의 처리가 밀렸는지는 이 표의 `changed_at`이나 `updated_at`으로 가리지 않고 컨슈머의 소비 위치로 봅니다. 대여와 반납이 없으면 며칠 동안 바뀌지 않는 것이 정상이기 때문입니다. 20초(안)를 기다려도 밀렸으면 이 값을 보내지 않고 세 호출을 `FAILED`·`STOCK_LAGGED`로 끝냅니다(D-PRD-43).

### 3.5 stock_history

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `station_id` | varchar(40) | N | 없음 | 대여소 번호 | F-PRD-03·05 |
| `stock_seq` | bigint | N | 없음 | 재고 차수 | F-PRD-03 |
| `stock_count` | integer | N | 없음 | 그 차수의 대여 가능 자전거 수 | F-PRD-03·05 |
| `changed_at` | timestamptz | N | 없음 | 바뀐 시각. 다시 보낸 것도 처음 바뀐 시각 | F-PRD-03·05 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_stock_history` | `station_id, stock_seq` | 같은 대여소의 같은 차수는 한 번만 남김. rental이 1시간마다 다시 보내도 늘지 않음 | D-PRD-05, Rent D-RNT-155 |
| CHECK | `ck_shist_values` | `stock_count >= 0 AND stock_seq >= 1` | 재고와 차수의 범위 | R-PRD-01 |
| INDEX | `ix_shist_station_time` | `(station_id, changed_at DESC)` | 구간 끝 시각의 실제 재고 찾기(R-PRD-07), 입력을 모으는 시각의 재고 찾기(F-PRD-05 3단계) | D-PRD-10 |
| INDEX | `ix_shist_time` | `(changed_at)` | 보존 기간이 지난 행 지우기 | 0.5 |

`INSERT … ON CONFLICT (station_id, stock_seq) DO NOTHING`. 표시가 있는 다시 보내기만 `DO UPDATE SET stock_count`로 받은 수량에 맞춥니다. 수량이 같으면 고치지 않아 1시간마다 온 이벤트가 행을 늘리거나 다시 쓰지 않습니다. 받은 이벤트 번호는 저장하지 않습니다. 다시 보내는 이벤트는 새 이벤트 번호로 오므로 중복 기준이 될 수 없습니다(Rent D-RNT-155).

### 3.6 usage_event

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `rental_id` | varchar(40) | N | 없음 | 대여 번호. rental이 발급 | F-PRD-03 |
| `usage_type` | varchar(8) | N | 없음 | 종류 | F-PRD-03·05 |
| `station_id` | varchar(40) | N | 없음 | 대여를 시작한 대여소 또는 반납 대여소 | F-PRD-03·05 |
| `occurred_at` | timestamptz | N | 없음 | 대여 시작 시각 또는 반납 확정 시각 | F-PRD-03·05 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_usage_event` | `rental_id, usage_type` | 대여 한 건에 대여 기록 하나, 반납 기록 하나. 이벤트가 다시 와도 한 번만 셈 | D-PRD-05 |
| CHECK | `ck_usage_type` | `usage_type IN ('RENT','RETURN')` | 허용된 종류만 저장 | F-PRD-03 |
| INDEX | `ix_usage_station_time` | `(station_id, usage_type, occurred_at)` | 대여소별 직전 10·30·60분 건수와 구간의 실제 건수 세기 | D-PRD-05, 부록 B.1 |
| INDEX | `ix_usage_time` | `(occurred_at)` | 지자체 전체를 한 번에 세기, 보존 기간이 지난 행 지우기 | 0.5 |

`INSERT … ON CONFLICT DO NOTHING`. 건수는 저장하지 않고 호출할 때 `occurred_at >= :입력을 모으는 시각 - 구간 AND occurred_at < :입력을 모으는 시각`으로 셉니다(예측 기준 시각 2분 전, D-PRD-19). 구간 시작이 `prediction_state.collect_started_at`보다 앞서면 그 구간은 세지 않고 빈 값(null)으로 보냅니다(D-PRD-20). 20초(안)를 기다려도 이용 이벤트 컨슈머가 입력을 모으는 시각 30초(안) 전까지 보낸 이벤트를 다 처리하지 못했거나 재시도 토픽에 남은 이용 이벤트가 있으면 세 구간을 모두 세지 않고 빈 값으로 보내고 `refresh_run.is_usage_lagged`를 true로 남깁니다(D-PRD-27). 10·30·60분이 겹치는 누적이라 미리 집계한 표를 두면 구간이 바뀔 때마다 다시 만들어야 합니다. 회차마다 최근 60분 범위만 읽으므로 색인 범위 조회 한 번으로 끝납니다.

반납이 아닌 종료와 '정정' 표시가 붙은 대여 종료는 저장하지 않습니다(F-PRD-03 3단계).

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `usage_type` | RENT | 대여(EV-RNT-01) | F-PRD-03 2단계 |
| `usage_type` | RETURN | 반납(EV-RNT-03, 종료 사유가 반납이고 정정 표시 없음) | F-PRD-03 3단계 |

### 3.7 relocation_done

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `visit_id` | varchar(40) | N | 없음 | 방문 번호. field-ops가 발급 | F-PRD-03 |
| `station_id` | varchar(40) | N | 없음 | 대여소 번호 | F-PRD-03·05 |
| `completed_at` | timestamptz | N | 없음 | 대여소 작업 완료 시각 | F-PRD-03·05 |
| `deployed_qty` | integer | N | 없음 | 정상 배치 확정 대수 | F-PRD-03·05 |
| `collected_qty` | integer | N | 없음 | 정상 수거 확정 대수 | F-PRD-03·05 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_relocation_done` | `visit_id` | 방문 한 번에 한 행. EV-FOP-01이 다시 와도 한 번만 셈 | D-PRD-24 |
| CHECK | `ck_rdone_values` | `deployed_qty >= 0 AND collected_qty >= 0` | 대수는 음수가 아님 | FieldOps D-FOP-25 |
| INDEX | `ix_rdone_station_time` | `(station_id, completed_at)` | 구간의 트럭 재배치 순재고 변화량 세기(R-PRD-07) | D-PRD-24 |
| INDEX | `ix_rdone_time` | `(completed_at)` | 보존 기간이 지난 행 지우기 | 0.5 |

`INSERT … ON CONFLICT (visit_id) DO NOTHING`. AI 입력에는 쓰지 않고 예측 오차의 `truck_net_change`(구간에 완료된 방문의 `deployed_qty − collected_qty` 합)에만 씁니다. 재고 변경 이벤트(EV-RNT-05)에는 원인이 없어 재고 기록으로는 트럭이 옮긴 대수를 가릴 수 없습니다(D-PRD-24). 놓친 이벤트는 따로 채우지 않습니다.

### 3.8 prediction_state

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `singleton_id` | smallint | N | 1 | 지역 안의 단일 행 표시. 항상 1 | F-PRD-01·05·06 |
| `last_truck_saved_base_at` | timestamptz | Y | 없음 | 재고 기준이나 트럭 목표를 마지막으로 저장한 회차의 예측 기준 시각. 시민 지도의 마지막 갱신 시각. 저장한 적이 없으면 NULL(D-PRD-42) | F-PRD-01·05·06 |
| `is_full_plan_needed` | boolean | N | false | 다음 회차에 전체 계획을 다시 요청해야 하는지(F-PRD-05 E5·E6). 나머지 조건은 회차를 시작할 때 계산함(D-PRD-34) | F-PRD-05 |
| `collect_started_at` | timestamptz | N | now() | 이용 기록을 모으기 시작한 시각. 구간 시작이 이보다 앞서면 그 구간의 건수는 0이 아니라 빈 값(null)으로 보냄(D-PRD-20). 소비 지연으로 비우는 것은 `refresh_run.is_usage_lagged`(D-PRD-27) | F-PRD-05 |
| `forecast_error_alert_date` | date | Y | 없음 | 예측 오차 자료의 내보내기 실패로 운영 경보를 마지막으로 보낸 날(한국 날짜). 보낸 적이 없으면 NULL(D-PRD-36) | F-PRD-08 |
| `station_master_alert_date` | date | Y | 없음 | 대여소 기준정보 파일의 내보내기 실패로 운영 경보를 마지막으로 보낸 날(한국 날짜). 보낸 적이 없으면 NULL(D-PRD-36) | F-PRD-08 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_prediction_state` | `singleton_id` | 지역당 한 행 | D-PRD-12 |
| CHECK | `ck_pstate_singleton` | `singleton_id = 1` | 두 번째 행을 만들지 못함 | D-PRD-12 |

최신·지연·중단과 정책 순번은 API마다 따로라 `prediction_api_state`(3.22)에 둡니다(D-PRD-39). 이 행이 없으면 회차를 시작할 때 `INSERT … ON CONFLICT DO NOTHING`으로 만듭니다.

**전체 계획을 요청할지 정하는 법(D-PRD-34).** `is_full_plan_needed`는 트럭 호출을 끝내는 트랜잭션에서 바꿉니다. 전체 계획을 요청한 호출이 계획을 하나도 저장하지 못하고 끝나거나(`ABANDONED` 포함, F-PRD-05 E5), 전체 목표를 요청한 호출의 응답에 계획 번호가 어긋난 센터가 있으면(E6) 참으로 바꿉니다. 계획을 하나라도 저장하면 거짓으로 바꿉니다. 아래에 하나라도 맞으면 전체 계획입니다. `is_full_plan_needed`가 참이거나, 예측 기준 시각이 2시간 경계이거나, 요청에 넣을 센터 가운데 예측 기준 시각에 유효한 계획(`center_plan_state` → `relocation_plan`)이 없는 센터가 있거나, 유효한 계획의 대여소 가운데 `station_copy.center_id`가 다른 센터이거나 `rack_count`가 `max_stock`보다 작은 것이 있거나, 유효한 계획이 있는 센터의 요청 대여소 가운데 재고를 아는데 `relocation_plan_station`에 없는 것이 있을 때입니다. 계획을 저장하면 이번에 계획을 받지 못한 센터의 `center_plan_state` 행을 지우므로(3.17) 옛 계획은 이 조건에 걸리지 않습니다. '직전 전체 계획 회차'는 `api_type = 'TRUCK' AND request_type = 'FULL_PLAN' AND standard_station_count > 0`인 가장 최근 `refresh_call`입니다. 유효한 계획이 없는 센터라도 그 회차의 `refresh_omission`에 `NO_STANDARD`나 `BAD_PLAN`으로 남아 있으면 세지 않고, 전체 목표 요청에 `currentPlan`만 빼고 넣습니다. 계획에 없는 대여소도 그 회차의 트럭 `refresh_hold`나 `refresh_omission`에 남아 있으면 이미 요청했던 것이라 세지 않습니다. 유효한 계획이 있는 센터가 하나도 없으면 전체 계획을 요청합니다.

**시민 지도의 마지막 갱신 시각(D-PRD-42).** 재고 기준이나 트럭 목표를 하나라도 저장하는 트랜잭션에서 `UPDATE prediction_state SET last_truck_saved_base_at = :기준 시각 WHERE last_truck_saved_base_at IS NULL OR last_truck_saved_base_at < :기준 시각`을 실행합니다. 트럭 목표가 모두 보류돼 호출이 실패로 끝나도 재고 기준을 저장했으면 바꿉니다. 그래서 `prediction_api_state`의 트럭 `last_success_base_at`보다 뒤일 수 있습니다.

기준값은 이 표에 두지 않습니다(3장 머리의 '기준값을 두는 곳').

### 3.9 refresh_run

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `base_at` | timestamptz | N | 없음 | 예측 기준 시각. 분 단위 경계 | F-PRD-01·02·05·06 |
| `status` | varchar(16) | N | 'RUNNING' | 회차 상태. API마다의 성공과 실패는 `refresh_call`에 있음 | F-PRD-02·05 |
| `reason` | varchar(24) | Y | 없음 | 건너뜀 사유 | F-PRD-02·05 |
| `snapshot_at` | timestamptz | Y | 없음 | 입력을 모으는 시각. 재고와 이용 건수를 센 끝(제외). 예측 기준 시각 2분 전(D-PRD-19) | F-PRD-05 |
| `input_station_count` | integer | N | 0 | 갱신 입력에 넣은 대여소 수. 세 요청이 같음. 재고 이벤트가 밀렸거나 묶음 버전이 없어 부르지 않은 회차는 넣으려던 대여소 수(D-PRD-46) | F-PRD-02·05 |
| `omitted_station_count` | integer | N | 0 | 담당 센터를 몰라 입력에서 뺀 대여소 수(D-PRD-33). 예측 API를 부르지 않은 회차도 남김(D-PRD-46) | F-PRD-02·05 |
| `no_ops_center_count` | integer | N | 0 | '현황 없음'으로 보낸 센터 수. 재고 이벤트가 밀렸거나 묶음 버전이 없어 부르지 않은 회차는 보내려던 센터 수(D-PRD-46) | F-PRD-02·05 |
| `is_usage_lagged` | boolean | N | false | 이용 이벤트(EV-RNT-01·03) 소비가 입력을 모으는 시각까지 따라오지 못해 모든 대여소의 직전 10·30·60분 건수를 빈 값(null)으로 보낸 회차인지(D-PRD-27) | F-PRD-02·05 |
| `started_at` | timestamptz | N | 없음 | 회차를 잡은 시각. 예측 기준 시각 2분 30초(안) 전(D-PRD-19) | F-PRD-02·05 |
| `finished_at` | timestamptz | Y | 없음 | 세 호출이 모두 끝나 회차를 닫은 시각. 진행 중이면 NULL | F-PRD-02·05 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_refresh_run` | `base_at` | 같은 예측 기준 시각은 pod 2개 중 먼저 넣은 쪽만 진행. 예측 API 호출과 이벤트 발행이 API마다 한 번 | D-PRD-12·18, NF-PRD-05 |
| CHECK | `ck_run_base` | `mod(extract(epoch FROM base_at), 60) = 0` | 기준 시각은 분 단위 경계. 주기(10분, 안)는 제약에 넣지 않음 | D-PRD-02 |
| CHECK | `ck_run_status` | `status IN ('RUNNING','FINISHED','SKIPPED') AND (status = 'RUNNING') = (finished_at IS NULL)` | 허용된 상태만 저장하고 진행 중일 때만 종료 시각이 빔 | D-PRD-18 |
| CHECK | `ck_run_reason` | `(status = 'SKIPPED' AND reason IS NOT NULL AND reason = 'TENANT_NOT_TARGET') OR (status <> 'SKIPPED' AND reason IS NULL)` | 건너뛴 회차에만 사유가 있음 | R-PRD-01 |
| CHECK | `ck_run_counts` | `input_station_count >= 0 AND omitted_station_count >= 0 AND no_ops_center_count >= 0` | 건수는 음수가 아님 | R-PRD-05 |
| INDEX | `ix_run_running` | `(base_at) WHERE status = 'RUNNING'` | 끝나지 않은 앞 회차 찾기(F-PRD-05 E3) | D-PRD-18 |

**회차를 잡는 방법.** `INSERT INTO refresh_run (base_at, started_at) … ON CONFLICT DO NOTHING`. 들어간 행이 1인 pod만 같은 트랜잭션에서 `refresh_call` 세 행(예측·마일리지·트럭)을 '진행 중'으로 넣고 다음 단계로 갑니다. 0이면 다른 pod가 이미 잡은 것이라 끝냅니다(F-PRD-05 E3). 지자체 상태가 대상이 아니면 SKIPPED로 넣고 `refresh_call`은 만들지 않습니다. 스케줄은 ShedLock으로 한 pod만 실행하고, 이 조건은 잠금이 풀린 뒤 다시 돌 때를 위해 둡니다.

**회차를 닫는 방법.** 호출을 끝내는 트랜잭션(3.23)을 커밋할 때마다 따로 `UPDATE refresh_run SET status = 'FINISHED', finished_at = now() WHERE base_at = ? AND status = 'RUNNING' AND NOT EXISTS (SELECT 1 FROM refresh_call WHERE base_at = ? AND status = 'RUNNING')`을 실행합니다. 마지막으로 끝난 호출의 것만 바뀐 행이 1이고, 그 트랜잭션에서 세 호출의 `alert_type`을 모아 운영 경보 요청(EV-COM-01)을 종류마다 한 건 넣습니다(D-PRD-36). 호출을 끝내는 트랜잭션 안에서 하지 않는 것은 두 호출이 함께 끝날 때 서로의 커밋을 보지 못해 아무도 닫지 못할 수 있기 때문입니다.

**끝나지 않은 앞 회차.** 회차를 잡은 뒤(건너뛰는 회차도 포함) 앞 회차(`base_at < :기준 시각`)의 '진행 중'인 `refresh_call`을 예측 기준 시각 순서로 하나씩 `FAILED`·`ABANDONED`로 닫고 그 API의 예측 상태를 바꾼 다음, 위 문장으로 회차를 닫고 경보를 넣습니다. 이미 저장한 호출은 성공으로 남습니다. 세 호출이 모두 끝났는데 회차를 닫기 전에 pod가 꺼진 회차도 이때 닫히므로 경보가 빠지지 않습니다. 닫은 회차가 있어도 이번 회차는 그대로 진행합니다(F-PRD-05 E3). 호출 한 번의 대기가 30초이고 다시 시도가 한 번이며(D-PRD-25) 다음 회차는 예측 기준 시각 7분 30초(안) 뒤에 시작하므로, 그때까지 진행 중인 호출은 멈춘 것으로 봅니다(D-PRD-18).

요청 본문은 저장하지 않습니다. 다시 시도는 같은 실행 안에서 같은 본문으로 하고(R-PRD-05), 실행이 죽으면 그 호출은 실패로 닫히기 때문입니다. 대여소별로 보낸 값은 `station_stock`·`stock_history`·`usage_event`·`ops_snapshot`에서 다시 낼 수 있습니다. 다만 입력을 만든 뒤에 늦게 받은 이벤트도 섞여 나옵니다. 이용 건수를 소비 지연 때문에 비워 보낸 회차는 `is_usage_lagged`로 남겨, 뒤늦게 쌓인 `usage_event`로 다시 센 값과 실제로 보낸 값(null)이 다름을 알 수 있게 합니다(D-PRD-27).

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `status` | RUNNING | 진행 중 | D-PRD-18 |
| `status` | FINISHED | 끝남. 세 호출이 모두 성공이나 실패로 끝남 | D-PRD-39 |
| `status` | SKIPPED | 건너뜀(지자체 상태가 대상 아님) | F-PRD-05 1단계 |
| `reason` | TENANT_NOT_TARGET | 지자체 상태가 활성·운영 중지가 아님 | R-PRD-01 |

### 3.10 refresh_omission

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `omission_id` | bigint | N | 자동 증가 | 내부 순번 | F-PRD-01·02·05 |
| `base_at` | timestamptz | N | 없음 | 예측 기준 시각 | F-PRD-01·02·05 |
| `stage` | varchar(8) | N | 없음 | 빠진 단계 | F-PRD-01·02·05 |
| `api_type` | varchar(16) | Y | 없음 | 어느 예측 API의 응답에서 빠졌는지. 세 요청이 함께 쓰는 입력을 만들 때 빠진 것은 NULL | F-PRD-01·02·05 |
| `reason` | varchar(24) | N | 없음 | 빠진 사유 | F-PRD-01·02·05 |
| `center_id` | varchar(40) | Y | 없음 | 센터 번호. 센터 단위로 빠졌거나 대여소가 속한 센터를 알 때 | F-PRD-05 |
| `station_id` | varchar(40) | Y | 없음 | 대여소 번호. 센터 단위 누락이면 NULL | F-PRD-01·05 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_refresh_omission` | `omission_id` | 누락 한 건 | R-PRD-01 |
| FK | `fk_omit_refresh_run` | `base_at → refresh_run(base_at) ON DELETE CASCADE` | 회차와 함께 지움 | D-PRD-18 |
| UNIQUE | `uq_omit_station` | `(base_at, api_type, reason, station_id) NULLS NOT DISTINCT WHERE station_id IS NOT NULL` | 같은 회차·API·사유·대여소는 한 번만 남김 | R-PRD-01 |
| UNIQUE | `uq_omit_center` | `(base_at, api_type, reason, center_id) NULLS NOT DISTINCT WHERE station_id IS NULL` | 같은 회차·API·사유·센터는 한 번만 남김 | R-PRD-05 |
| CHECK | `ck_omit_reason` | `(stage = 'INPUT' AND api_type IS NULL AND reason IN ('NO_CENTER','NO_OPS','STALE_OPS')) OR (stage = 'RESPONSE' AND api_type IS NOT NULL AND ((api_type IN ('FORECAST','MILEAGE','TRUCK') AND reason IN ('DUPLICATE','NOT_IN_RESPONSE')) OR (api_type IN ('FORECAST','MILEAGE') AND reason = 'BAD_VALUE') OR (api_type = 'TRUCK' AND reason IN ('BAD_STANDARD','BAD_TARGET','NO_STANDARD','BAD_PLAN','PLAN_MISMATCH'))))` | 단계와 API마다 허용된 사유만 저장 | F-PRD-05 3·5단계 |
| CHECK | `ck_omit_target` | `(reason IN ('NO_OPS','STALE_OPS','NO_STANDARD','BAD_PLAN','PLAN_MISMATCH') AND center_id IS NOT NULL AND station_id IS NULL) OR (reason NOT IN ('NO_OPS','STALE_OPS','NO_STANDARD','BAD_PLAN','PLAN_MISMATCH') AND station_id IS NOT NULL)` | 센터 사유에는 센터만, 대여소 사유에는 대여소가 있음 | F-PRD-05 E6·E7 |

prediction이 빼거나 버린 것만 남깁니다. AI가 보류한 대여소는 `refresh_hold`(3.24)에 AI의 사유 코드로 남깁니다. 오류·누락·보류를 방향 '없음'이나 0P로 바꿔 저장하지 않습니다(D-PRD-17·41). 응답을 읽을 수 없으면(필수 항목 누락, 형식이 다름, 40자를 넘는 번호나 버전) 호출 전체가 `BAD_RESPONSE`이고, 읽을 수는 있지만 값이 규칙에 어긋난 대여소만 여기에 남기고 나머지는 저장합니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `stage` | INPUT | 갱신 입력을 만들 때 | F-PRD-05 3단계 |
| `stage` | RESPONSE | 응답을 검증할 때 | F-PRD-05 5단계 |
| `reason` | NO_CENTER | 담당 센터를 몰라 입력에서 뺌 | R-PRD-01, D-PRD-33 |
| `reason` | NO_OPS | 운행 현황을 받지 못했거나, 현황 시각이 비어 있거나, 센터의 값이 규칙에 어긋나 '현황 없음'으로 보냄 | R-PRD-05 |
| `reason` | STALE_OPS | 현황 시각이나 받은 시각이 유효 시간 밖이라 '현황 없음'으로 보냄(3.11 `is_stale`) | R-PRD-05 |
| `reason` | DUPLICATE | 한 응답에 같은 대여소가 두 번 들어 있어 그 대여소를 버림 | F-PRD-05 5단계 |
| `reason` | NOT_IN_RESPONSE | 응답에 그 대여소가 없음 | F-PRD-05 E7 |
| `reason` | BAD_VALUE | 예측값이나 마일리지 금액을 쓸 수 없음. 예측 대여량·반납량이나 금액이 음수이거나, 세 구간 가운데 빠진 것이 있거나, 적용 가능하다고 왔는데 값·정책·버전이 비어 있음 | F-PRD-05 5단계 |
| `reason` | BAD_STANDARD | 재고 기준이 `0 ≤ 최소 ≤ 적정 ≤ 최대 ≤ 거치대 수`를 벗어남 | F-PRD-05 5단계 |
| `reason` | BAD_TARGET | 트럭 목표를 쓸 수 없음. 목표 재고가 음수이거나, 방향 '없음'인데 목표가 있거나 그 반대이거나, 방향 코드를 모르거나, 적용 가능하다고 왔는데 값·정책·버전이 비어 있거나, 그 계획에 이 대여소의 재고 기준이 없거나, 전체 계획 응답에서 목표의 계획 번호가 재고 기준의 계획 번호와 다름 | F-PRD-05 5단계 |
| `reason` | NO_STANDARD | 전체 계획 응답에서 그 센터에 저장할 재고 기준이 하나도 없음. 다음 2시간 경계까지 전체 목표 요청에 그 센터의 `currentPlan`을 넣지 않음(3.8) | F-PRD-05 E7, D-PRD-34 |
| `reason` | BAD_PLAN | 전체 계획 응답에서 한 센터의 대여소끼리 계획 번호나 적용 구간이 다르거나, 적용 구간이 예측 기준 시각부터 다음 2시간 경계까지가 아니라서 그 센터의 계획을 버림. 뒤는 NO_STANDARD와 같음 | F-PRD-05 E7, D-PRD-42 |
| `reason` | PLAN_MISMATCH | 전체 목표의 계획 번호가 지금 유효한 계획과 달라 그 센터의 목표를 버림 | F-PRD-05 E6 |

### 3.11 ops_snapshot

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `center_id` | varchar(40) | N | 없음 | 센터 번호. bike의 정비센터 번호를 field-ops와 함께 씀 | F-PRD-05 |
| `base_at` | timestamptz | N | 없음 | 이 현황을 쓴 회차의 예측 기준 시각 | F-PRD-05 |
| `snapshot_at` | timestamptz | N | 없음 | field-ops가 답한 현황 시각 | F-PRD-05 |
| `received_at` | timestamptz | N | 없음 | prediction이 그 응답을 받은 시각. AI 요청의 `receivedAt` | F-PRD-05 |
| `is_stale` | boolean | N | false | 유효 시간 밖이라 '현황 없음'으로 보냈는지. 입력을 모으는 시각보다 10분(안) 이상 앞선 현황이거나, 현황 시각이나 받은 시각이 입력을 모으는 시각과 같거나 그보다 늦거나, 현황 시각이 받은 시각보다 늦으면 참 | F-PRD-05 |
| `fieldops_plan_version` | bigint | N | 없음 | field-ops의 계획 버전 | F-PRD-05 |
| `active_vehicle_count` | integer | N | 없음 | 업무 중 차량 수 | F-PRD-05 |
| `normal_load` | integer | N | 없음 | 정상 적재량 합계 | F-PRD-05 |
| `broken_load` | integer | N | 없음 | 고장 적재량 합계 | F-PRD-05 |
| `free_capacity` | integer | N | 없음 | 남은 적재 공간 합계. field-ops가 계산한 값 그대로. 수동 회수로 실을 예정인 대수는 빠져 있음. 음수면 AI에는 0으로 보냄 | F-PRD-05 |
| `manual_recovery_vehicle_count` | integer | N | 0 | 업무 중 차량 가운데 대여소 밖 수동 회수 방문이 남아 자동 노선에 바로 쓸 수 없는 차량 수(FieldOps D-FOP-26). AI에는 보내지 않음(D-PRD-21) | F-PRD-05 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_ops_snapshot` | `center_id, base_at` | 센터·회차마다 한 번만 저장 | D-PRD-12 |
| FK | `fk_ops_refresh_run` | `base_at → refresh_run(base_at) ON DELETE CASCADE` | 회차와 함께 지움 | D-PRD-18 |
| CHECK | `ck_ops_values` | `fieldops_plan_version >= 0 AND active_vehicle_count >= 0 AND normal_load >= 0 AND broken_load >= 0 AND manual_recovery_vehicle_count BETWEEN 0 AND active_vehicle_count` | 차량 수와 적재량은 음수가 아님. 수동 회수 중 차량은 업무 중 차량의 일부 | FieldOps F-FOP-13 |

받지 못한 센터와 값이 `ck_ops_values`나 대여소 목록의 규칙에 어긋난 센터는 행을 만들지 않고 `refresh_omission`에 `NO_OPS`로 남깁니다. 저장하기 전에 센터마다 확인하므로 한 센터 때문에 회차가 실패하지 않습니다. 0대로 바꿔 저장하지 않습니다(R-PRD-05). AI 서버는 `입력을 모으는 시각 − 10분 < snapshot_at ≤ received_at < 입력을 모으는 시각`인 현황만 받으므로(API 명세서 3.3) 두 시각은 모두 DB 시계로 적습니다. pod의 시계로 적으면 현황 시각이 받은 시각보다 늦은 것으로 뒤집힐 수 있습니다. 이 표에 행이 있고 `is_stale`이 거짓이면 '현황 있음'이고, 그때 `active_vehicle_count = 0`은 운행 중인 차량이 실제로 0대라는 뜻입니다. AI 요청에는 이 둘을 구분해 담습니다(D-PRD-21). AI 요청의 센터 목록은 이번 요청에 넣은 대여소의 `station_copy.center_id`로 만들고, 그 센터의 행이 없으면 '현황 없음'입니다. 센터의 작업 목록에는 이번 요청에 넣었고 담당 센터가 그 센터인 대여소만 담습니다. 센터 사본은 두지 않습니다.

### 3.12 ops_snapshot_station

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `center_id` | varchar(40) | N | 없음 | 센터 번호 | F-PRD-05 |
| `base_at` | timestamptz | N | 없음 | 예측 기준 시각 | F-PRD-05 |
| `station_id` | varchar(40) | N | 없음 | 센터가 담당하는 대여소 번호 | F-PRD-05 |
| `pending_deploy_qty` | integer | N | 없음 | 미완료 배치 대수 | F-PRD-05 |
| `pending_collect_qty` | integer | N | 없음 | 미완료 수거 대수 | F-PRD-05 |
| `is_working` | boolean | N | 없음 | 작업 중 여부 | F-PRD-05 |
| `is_arrival_protected` | boolean | N | 없음 | 도착 임박 보호 여부 | F-PRD-05 |
| `next_arrival_at` | timestamptz | Y | 없음 | 다음 도착 예정 시각. 예정이 없으면 NULL | F-PRD-05 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_ops_snapshot_station` | `center_id, base_at, station_id` | 센터·회차·대여소마다 한 행 | FieldOps F-FOP-13 |
| FK | `fk_opsst_ops_snapshot` | `(center_id, base_at) → ops_snapshot(center_id, base_at) ON DELETE CASCADE` | 현황과 함께 지움 | FieldOps F-FOP-13 |
| CHECK | `ck_opsst_values` | `pending_deploy_qty >= 0 AND pending_collect_qty >= 0` | 잔량은 음수가 아님 | FieldOps F-FOP-13 |
| INDEX | `ix_opsst_pending` | `(station_id, base_at) WHERE pending_deploy_qty > 0 OR pending_collect_qty > 0` | 예측 오차의 구간에 미완료 배치·수거가 있었는지 확인(R-PRD-07) | D-PRD-10 |

### 3.13 relocation_plan

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `center_id` | varchar(40) | N | 없음 | 센터 번호 | F-PRD-01·05·06 |
| `plan_id` | varchar(40) | N | 없음 | 계획 번호. AI가 준 값 | F-PRD-01·05·06 |
| `base_at` | timestamptz | N | 없음 | 이 계획을 받은 회차의 예측 기준 시각. 정책 순번은 그 회차의 트럭 호출(`refresh_call`)에 있음 | F-PRD-05·06 |
| `valid_from` | timestamptz | N | 없음 | 적용 구간의 시작(포함) | F-PRD-01·05·06 |
| `valid_until` | timestamptz | N | 없음 | 적용 구간의 끝(제외). 복구로 받은 계획도 다음 정기 경계까지 | F-PRD-01·05·06 |
| `initial_target_until` | timestamptz | N | 없음 | 초기 트럭 목표의 유효 시각(첫 10분, 안) | F-PRD-05·06 |
| `is_recovery` | boolean | N | false | 정기 2시간 경계가 아닌 회차에 받은 복구 계획인지. 이벤트는 똑같이 EV-PRD-02 | F-PRD-02·05 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_relocation_plan` | `center_id, plan_id` | 같은 센터·계획 번호는 한 번만 저장하고 덮어쓰지 않음 | 부록 B.1 |
| UNIQUE | `uq_plan_round` | `(center_id, base_at)` | 한 회차에 센터마다 계획 하나 | D-PRD-09 |
| FK | `fk_plan_refresh_run` | `base_at → refresh_run(base_at) ON DELETE CASCADE` | 회차와 함께 지움. 계획 최신 상태가 가리키는 계획은 지워지지 않음 | D-PRD-18 |
| CHECK | `ck_plan_valid` | `valid_from < valid_until AND initial_target_until > valid_from AND initial_target_until <= valid_until` | 적용 구간과 초기 목표 유효 시각의 앞뒤 | D-PRD-15 |

계획 번호와 적용 구간은 대여소마다 오고(`truckPlan`), 담당 센터가 같은 대여소끼리 묶어 센터의 계획 하나로 저장합니다. 센터 번호는 응답이 아니라 요청에 담은 값을 씁니다. 다른 센터와 같은 계획 번호가 와도 받을 수 있게 PK에 센터 번호를 넣었습니다. 저장하기 전에 한 센터의 대여소끼리 번호와 적용 구간이 같은지, 적용 구간이 예측 기준 시각부터 다음 2시간 경계까지인지 확인하고, 어긋나면 그 센터의 계획만 버리고 `refresh_omission`에 `BAD_PLAN`으로 남깁니다(D-PRD-42). 적용 구간은 `planFrom`·`planUntil`이고, 10분짜리인 목표의 `validFrom`·`validUntil`이 아닙니다.

복구 계획은 적용 구간이 2시간보다 짧습니다(F-PRD-05 E5).

### 3.14 relocation_plan_station

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `center_id` | varchar(40) | N | 없음 | 센터 번호 | F-PRD-01·05·06 |
| `plan_id` | varchar(40) | N | 없음 | 계획 번호 | F-PRD-01·05·06 |
| `station_id` | varchar(40) | N | 없음 | 대여소 번호 | F-PRD-01·05·06 |
| `min_stock` | integer | N | 없음 | 최소 정상 재고 | F-PRD-01·05·06 |
| `optimal_stock` | integer | N | 없음 | 적정 정상 재고 | F-PRD-01·05·06 |
| `max_stock` | integer | N | 없음 | 최대 정상 재고 | F-PRD-01·05·06 |
| `direction` | varchar(8) | Y | 없음 | 초기 방향. 초기 목표가 보류되거나 버려진 대여소는 NULL | F-PRD-01·05·06 |
| `truck_target_stock` | integer | Y | 없음 | 초기 트럭 목표 재고. 방향이 없음이면 NULL | F-PRD-01·05·06 |
| `policy` | varchar(40) | Y | 없음 | 초기 목표를 정한 정책이나 규칙의 이름. AI가 준 값. 초기 목표가 없으면 NULL(D-PRD-11) | F-PRD-05 |
| `policy_version` | varchar(40) | Y | 없음 | 그 정책이나 규칙의 버전. 초기 목표가 없으면 NULL | F-PRD-05 |
| `policy_reason` | varchar(40) | Y | 없음 | 규칙으로 대체했거나 근무 외라 작업이 없을 때 AI가 준 사유 코드. 정상이면 NULL | F-PRD-01·05 |
| `intervention_percent` | integer | Y | 없음 | 트럭 정책이 정한 개입률(%). 규칙으로 정했으면 NULL. 이벤트에는 담지 않음 | F-PRD-05 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_relocation_plan_station` | `center_id, plan_id, station_id` | 한 계획에 대여소는 한 번만 | F-PRD-05 5단계 |
| FK | `fk_plst_relocation_plan` | `(center_id, plan_id) → relocation_plan(center_id, plan_id) ON DELETE CASCADE` | 계획과 함께 지움 | 부록 B.1 |
| CHECK | `ck_plst_standard` | `0 <= min_stock AND min_stock <= optimal_stock AND optimal_stock <= max_stock` | 재고 기준은 `0 ≤ 최소 ≤ 적정 ≤ 최대` | F-PRD-05 5단계 |
| CHECK | `ck_plst_direction` | `(direction IS NULL AND num_nonnulls(truck_target_stock, policy, policy_version, policy_reason, intervention_percent) = 0) OR (direction IS NOT NULL AND direction IN ('DEPLOY','COLLECT','NONE') AND (direction = 'NONE') = (truck_target_stock IS NULL) AND (truck_target_stock IS NULL OR truck_target_stock >= 0) AND policy IS NOT NULL AND policy_version IS NOT NULL)` | 배치·수거에는 0 이상의 목표 재고가 있고 '없음'에는 없음. '없음'과 보류(NULL)를 구분. 목표가 재고 기준의 범위 안인지는 보지 않음 | F-PRD-05 5단계, D-PRD-07·41 |
| INDEX | `ix_plst_station` | `(station_id)` | 대여소 번호로 지금 유효한 재고 기준 찾기(F-PRD-01 포화도 단계) | D-PRD-03, NF-PRD-02 |

한 행은 재고 기준(최소·적정·최대)과 초기 트럭 작업안입니다. 재고 기준은 응답의 `truckPlan`에서, 초기 작업안은 `truck`에서 옵니다. 운행 현황이 없어 작업안이 보류돼도 재고 기준은 저장합니다(D-PRD-42). 재고 기준이 오지 않았거나(`truckPlan`이 null) 잘못된 대여소는 행을 만들지 않습니다. `거치대 수` 상한은 저장 전에 `station_copy.rack_count`와 비교하고, 벗어난 대여소는 `refresh_omission`에 `BAD_STANDARD`로 남깁니다. 재고 기준은 맞고 초기 목표만 잘못된 대여소는 방향을 NULL로 저장하고 `BAD_TARGET`을 남깁니다. 저장할 대여소가 하나도 없는 센터는 계획을 저장하지 않고 `NO_STANDARD`로 남깁니다(D-PRD-34).

목표가 재고 기준의 범위(배치 최소~적정, 수거 적정~최대) 밖이어도 저장합니다. 추가로 배정하지 말고 이미 배정한 작업만 유지하라는 목표는 범위 밖일 수 있고, 버리면 field-ops가 기존 규칙으로 더 배정할 수 있기 때문입니다(D-PRD-07).

포화도 단계는 저장하지 않습니다. 조회할 때 `center_plan_state`가 가리키는 계획의 이 행과 `station_stock`을 비교합니다(R-PRD-02).

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `direction` | DEPLOY | 배치. AI의 `DELIVERY` | EV-PRD-02 |
| `direction` | COLLECT | 수거. AI의 `PICKUP` | EV-PRD-02 |
| `direction` | NONE | 없음 | EV-PRD-02 |
| `direction` | (NULL) | 초기 목표가 보류됐거나 잘못돼 버림. 받는 쪽은 기존 규칙 | D-PRD-17·41 |

### 3.15 truck_target

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `center_id` | varchar(40) | N | 없음 | 센터 번호 | F-PRD-05·06 |
| `base_at` | timestamptz | N | 없음 | 이 목표를 받은 회차의 예측 기준 시각. 정책 순번은 그 회차의 트럭 호출(`refresh_call`)에 있음 | F-PRD-05·06 |
| `plan_id` | varchar(40) | N | 없음 | 이 목표가 속한 계획 번호 | F-PRD-05·06 |
| `valid_from` | timestamptz | N | 없음 | 유효 구간의 시작(포함). 예측 기준 시각. 응답을 그 뒤에 받았으면 결과를 저장한 시각(D-PRD-19) | F-PRD-05·06 |
| `valid_until` | timestamptz | N | 없음 | 유효 구간의 끝(제외). 다음 10분(안) 경계 | F-PRD-05·06 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_truck_target` | `center_id, base_at` | 센터·회차마다 목표 하나. 회차와 정책 순번이 1:1이라 부록 B.1의 (센터, 계획 번호, 정책 순번)과 같은 키 | 부록 B.1 |
| UNIQUE | `uq_ttg_plan_round` | `(center_id, plan_id, base_at)` | 대여소 행과 계획 최신 상태가 계획 번호까지 함께 참조하게 함 | F-PRD-05 E6 |
| FK | `fk_ttg_relocation_plan` | `(center_id, plan_id) → relocation_plan(center_id, plan_id) ON DELETE CASCADE` | 저장된 계획의 목표만 저장 | F-PRD-05 E6 |
| FK | `fk_ttg_refresh_run` | `base_at → refresh_run(base_at) ON DELETE CASCADE` | 회차와 함께 지움 | D-PRD-18 |
| CHECK | `ck_ttg_valid` | `valid_from < valid_until` | 유효 구간의 앞뒤 | EV-PRD-03 |

계획 번호가 지금 유효한 계획(`center_plan_state.plan_id`)과 다른 목표는 저장하지 않고 `refresh_omission`에 `PLAN_MISMATCH`로 남깁니다(F-PRD-05 E6). 담당 대여소의 목표가 모두 보류되거나 버려진 센터는 행을 만들지 않고 EV-PRD-03도 보내지 않습니다(R-PRD-06). 전체 목표 응답에 함께 오는 계획의 기간과 재고 기준은 요청에 담아 보낸 값이라 저장하지 않습니다.

### 3.16 truck_target_station

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `center_id` | varchar(40) | N | 없음 | 센터 번호 | F-PRD-05·06 |
| `base_at` | timestamptz | N | 없음 | 예측 기준 시각 | F-PRD-05·06 |
| `station_id` | varchar(40) | N | 없음 | 대여소 번호 | F-PRD-05·06 |
| `plan_id` | varchar(40) | N | 없음 | 계획 번호 | F-PRD-05·06 |
| `direction` | varchar(8) | N | 없음 | 방향 | F-PRD-01·05·06 |
| `truck_target_stock` | integer | Y | 없음 | 트럭 목표 재고. 방향이 없음이면 NULL | F-PRD-01·05·06 |
| `policy` | varchar(40) | N | 없음 | 목표를 정한 정책이나 규칙의 이름. AI가 준 값(D-PRD-11) | F-PRD-05 |
| `policy_version` | varchar(40) | N | 없음 | 그 정책이나 규칙의 버전 | F-PRD-05 |
| `policy_reason` | varchar(40) | Y | 없음 | 규칙으로 대체했거나 근무 외라 작업이 없을 때 AI가 준 사유 코드. 정상이면 NULL | F-PRD-01·05 |
| `intervention_percent` | integer | Y | 없음 | 트럭 정책이 정한 개입률(%). 규칙으로 정했으면 NULL. 이벤트에는 담지 않음 | F-PRD-05 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_truck_target_station` | `center_id, base_at, station_id` | 한 목표에 대여소는 한 번만 | F-PRD-05 5단계 |
| FK | `fk_ttst_truck_target` | `(center_id, plan_id, base_at) → truck_target(center_id, plan_id, base_at) ON DELETE CASCADE` | 목표와 함께 지움 | 부록 B.1 |
| FK | `fk_ttst_relocation_plan_station` | `(center_id, plan_id, station_id) → relocation_plan_station(center_id, plan_id, station_id) ON DELETE CASCADE` | 그 계획에 재고 기준이 있는 대여소만 목표를 가짐 | F-PRD-05 5단계 |
| CHECK | `ck_ttst_direction` | `direction IN ('DEPLOY','COLLECT','NONE') AND (direction = 'NONE') = (truck_target_stock IS NULL) AND (truck_target_stock IS NULL OR truck_target_stock >= 0)` | 배치·수거에는 목표 재고가 있고 '없음'에는 없음 | EV-PRD-03 |
| INDEX | `ix_ttst_plan_station` | `(center_id, plan_id, station_id)` | 보존 기간이 지난 계획을 지울 때 함께 지울 목표 찾기. 없으면 계획의 대여소마다 센터의 목표 전체를 훑음 | 부록 B.1, 6장 |

보류됐거나, 응답에서 빠졌거나, 값이 잘못됐거나, 지금 계획에 재고 기준이 없는 대여소는 행을 만들지 않습니다. '없음'으로 채우지 않습니다(R-PRD-05). 보류는 `refresh_hold`에, 나머지는 `refresh_omission`에 남깁니다. 목표 재고가 재고 기준의 범위 안인지는 보지 않습니다(3.14).

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `direction` | DEPLOY | 배치. AI의 `DELIVERY` | EV-PRD-03 |
| `direction` | COLLECT | 수거. AI의 `PICKUP` | EV-PRD-03 |
| `direction` | NONE | 없음. 보류·누락과 다름 | R-PRD-05 |

### 3.17 center_plan_state

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `center_id` | varchar(40) | N | 없음 | 센터 번호 | F-PRD-01·05·06 |
| `plan_id` | varchar(40) | N | 없음 | 가장 최근에 받은 계획 번호. 유효한지는 그 계획의 적용 구간으로 판단 | F-PRD-01·05·06 |
| `target_base_at` | timestamptz | Y | 없음 | 가장 최근에 받은 트럭 목표의 회차. 계획을 새로 받은 직후에는 NULL이고 계획의 초기 목표를 씀 | F-PRD-01·05·06 |
| `last_policy_seq` | bigint | N | 없음 | 이 행에 마지막으로 반영한 트럭 정책 순번 | F-PRD-05·06 |
| `last_base_at` | timestamptz | N | 없음 | 그 순번의 예측 기준 시각 | F-PRD-05·06 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_center_plan_state` | `center_id` | 센터당 한 행 | D-PRD-14 |
| FK | `fk_cps_relocation_plan` | `(center_id, plan_id) → relocation_plan(center_id, plan_id)` | 가리키는 계획이 있어야 함. 보존 기간이 지나도 가리키는 계획은 지워지지 않음 | D-PRD-14 |
| FK | `fk_cps_truck_target` | `(center_id, plan_id, target_base_at) → truck_target(center_id, plan_id, base_at)` | 가리키는 목표는 같은 계획의 것. 다른 계획의 목표를 가리킬 수 없음 | F-PRD-05 E6 |
| CHECK | `ck_cps_seq` | `last_policy_seq >= 1` | 순번의 범위 | R-PRD-05 |

**바꾸는 방법.** 전체 계획을 받으면 `INSERT … ON CONFLICT (center_id) DO UPDATE SET plan_id = …, target_base_at = NULL, last_policy_seq = …, last_base_at = … WHERE center_plan_state.last_policy_seq < EXCLUDED.last_policy_seq`. 계획을 하나라도 저장했으면 같은 트랜잭션에서 이번 회차에 계획을 저장하지 않은 센터의 행은 지웁니다(D-PRD-34). 하나도 저장하지 못했으면 지우지 않습니다. field-ops에는 알리지 않고, field-ops는 이미 받은 재고 기준을 적용 구간이 끝날 때까지 씁니다. 남겨 두면 담당 센터가 바뀐 대여소의 재고 기준이 두 센터의 계획에서 나옵니다. 닫힌 호출의 늦은 응답은 저장하지 않으므로(3.23) 지운 행이 옛 계획으로 되살아나지 않습니다. 전체 목표를 받으면 `UPDATE … SET target_base_at = :기준 시각, last_policy_seq = :순번, last_base_at = :기준 시각 WHERE center_id = ? AND plan_id = :목표의 계획 번호 AND last_policy_seq < :순번`. 순번이 낮은 응답은 바뀐 행이 0이라 최신 결과를 덮지 못합니다(R-PRD-05). 목표를 하나도 저장하지 못한 센터의 행은 바꾸지 않습니다. 앞 회차의 목표를 계속 가리키지만 그 유효 구간이 끝나 쓰이지 않습니다. 대여소별 값을 이 표에 복사하지 않고 가리키기만 하므로 10분마다 대여소 수만큼 행을 고치지 않습니다.

**F-PRD-06이 답하는 값.** 이 행 → `relocation_plan`(적용 구간) → `relocation_plan_station`(최소·적정·최대) → `truck_target_station`(가장 최근 방향·목표)을 이어 읽습니다. `target_base_at`이 NULL이면 계획의 초기 방향·목표와 초기 목표 유효 시각을 답합니다. 가리키는 목표에 행이 없는 대여소는 방향을 null로 답합니다(보류나 누락). 적용 구간이 지났으면 '계획 없음'으로 답합니다(F-PRD-06 2단계).

보존 기간이 지난 회차를 지울 때 이 행이 가리키는 계획과 목표의 회차는 건너뜁니다(6장).

### 3.18 mileage_policy

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `base_at` | timestamptz | N | 없음 | 예측 기준 시각. 정책 순번·유효 구간은 그 회차의 마일리지 호출(`refresh_call`)에 있음 | F-PRD-01·05 |
| `station_id` | varchar(40) | N | 없음 | 대여소 번호 | F-PRD-01·05 |
| `is_rent_paid` | boolean | N | 없음 | 대여 지급 여부. 금액이 0보다 크면 참 | F-PRD-01·05 |
| `rent_amount` | integer | N | 없음 | 대여 지급 금액(P). AI가 준 값 그대로 | F-PRD-01·05 |
| `is_return_paid` | boolean | N | 없음 | 반납 지급 여부. 금액이 0보다 크면 참 | F-PRD-01·05 |
| `return_amount` | integer | N | 없음 | 반납 지급 금액(P). AI가 준 값 그대로 | F-PRD-01·05 |
| `policy` | varchar(40) | N | 없음 | 금액을 정한 정책이나 규칙의 이름. AI가 준 값(D-PRD-11) | F-PRD-05 |
| `policy_version` | varchar(40) | N | 없음 | 그 정책이나 규칙의 버전 | F-PRD-05 |
| `policy_reason` | varchar(40) | Y | 없음 | 규칙으로 대체했을 때 AI가 준 사유 코드. 정상이면 NULL | F-PRD-01·05 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_mileage_policy` | `base_at, station_id` | 한 회차에 대여소는 한 번만. 회차와 마일리지 정책 순번이 1:1이라 부록 B.1의 (대여소 번호, 정책 순번)과 같은 키 | 부록 B.1, NF-PRD-04 |
| FK | `fk_mpol_refresh_run` | `base_at → refresh_run(base_at) ON DELETE CASCADE` | 회차와 함께 지움 | D-PRD-18 |
| CHECK | `ck_mpol_values` | `rent_amount >= 0 AND return_amount >= 0 AND is_rent_paid = (rent_amount > 0) AND is_return_paid = (return_amount > 0)` | 지급이면 금액이 0보다 크고 지급 안 함이면 0 | R-PRD-06, EV-PRD-01 |
| INDEX | `ix_mpol_station` | `(station_id, base_at DESC)` | 대여소의 지금 유효한 정책 조회, 예측 오차의 구간에 지급이 켜져 있었는지 확인(R-PRD-07) | D-PRD-10 |

AI가 금액을 정한 대여소만 행이 있습니다. 0P로 정한 대여소는 0인 행이 있고, 보류한 대여소는 행이 없습니다(D-PRD-41). 보류를 0으로 바꿔 저장하지 않습니다. 입력에서 뺀 대여소와 응답에서 빠진 대여소도 행이 없습니다. 까닭은 `refresh_hold`와 `refresh_omission`에 있습니다.

EV-PRD-01은 그 회차의 마일리지 호출 행과 이 표의 행으로 만들고, 행이 없는 예측 대상 대여소는 `isHeld=true`로 담습니다. 금액은 AI가 준 값이고 prediction은 고치지 않습니다. 0 이상인지만 확인하고, 실험의 금액 조합(대여나 반납 한쪽에 100P 또는 200P, 안)은 AI팀의 값이라 확인하지 않습니다.

### 3.19 forecast

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `base_at` | timestamptz | N | 없음 | 예측 기준 시각 | F-PRD-01·02·05 |
| `station_id` | varchar(40) | N | 없음 | 대여소 번호 | F-PRD-01·02·05 |
| `horizon_min` | integer | N | 없음 | 구간(분). 회차마다 30·60·120 | F-PRD-01·02·05 |
| `horizon_end_at` | timestamptz | N | 없음 | 구간이 끝나는 시각. 기준 시각 + 구간 | F-PRD-05 |
| `expected_rent` | numeric(12,4) | N | 없음 | 기준 시각부터 구간 끝까지의 누적 예측 대여량 | F-PRD-01·05 |
| `expected_return` | numeric(12,4) | N | 없음 | 누적 예측 반납량 | F-PRD-01·05 |
| `expected_stock` | numeric(12,4) | N | 없음 | 구간 끝의 예측 재고. 음수일 수 있음 | F-PRD-01·05 |
| `policy` | varchar(40) | N | 없음 | 예측에 쓴 모델의 이름. AI가 준 값(D-PRD-11) | F-PRD-05 |
| `forecast_model_version` | varchar(40) | N | 없음 | 그 모델의 버전. 예측 모델 버전(D-PRD-29) | F-PRD-01·02·05·08 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_forecast` | `base_at, station_id, horizon_min` | 회차·대여소·구간마다 한 번만 저장 | 부록 B.1 |
| FK | `fk_fc_refresh_run` | `base_at → refresh_run(base_at) ON DELETE CASCADE` | 회차와 함께 지움 | D-PRD-18 |
| CHECK | `ck_fc_values` | `horizon_min > 0 AND horizon_end_at = base_at + horizon_min * interval '1 minute' AND expected_rent >= 0 AND expected_return >= 0` | 구간 끝 시각이 기준 시각과 구간에 맞고 예측량은 음수가 아님. 구간 값(30·60·120분, 안)은 제약에 넣지 않음 | R-PRD-07 |
| INDEX | `ix_fc_due` | `(horizon_end_at)` | 구간이 끝난 예측값 고르기(F-PRD-05 7단계) | R-PRD-07 |
| INDEX | `ix_fc_station` | `(station_id, base_at DESC)` | 대여소의 가장 최근 예측값 찾기(F-PRD-01 관리자 조회). 없으면 예측이 오래 보류됐거나 한 번도 없었던 대여소마다 보존 기간의 회차를 모두 훑음 | F-PRD-01 |

예측이 보류된 대여소는 행을 만들지 않습니다(R-PRD-06). 소수점은 받은 대로 저장하고 음수인 예측 재고를 0으로 바꾸지 않습니다.

### 3.20 forecast_error

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `base_at` | timestamptz | N | 없음 | 예측 기준 시각 | F-PRD-02·05 |
| `station_id` | varchar(40) | N | 없음 | 대여소 번호 | F-PRD-02·05 |
| `horizon_min` | integer | N | 없음 | 구간(분) | F-PRD-02·05 |
| `forecast_model_version` | varchar(40) | N | 없음 | 예측 모델 버전. `forecast`의 값을 복사해 버전별 집계에 씀 | F-PRD-02·05 |
| `calc_scope` | varchar(16) | N | 없음 | 산출 범위. 재고 오차까지 냈는지(D-PRD-28) | F-PRD-02·05 |
| `actual_rent` | integer | N | 없음 | 구간의 실제 대여 건수 | F-PRD-02·05 |
| `actual_return` | integer | N | 없음 | 구간의 실제 반납 건수 | F-PRD-02·05 |
| `actual_stock` | integer | Y | 없음 | 구간 끝의 실제 재고. 그 시각 이전의 재고 기록이 없으면 NULL | F-PRD-02·05 |
| `rent_error` | numeric(12,4) | N | 없음 | 대여량 오차. 예측 − 실제 | F-PRD-02·05 |
| `return_error` | numeric(12,4) | N | 없음 | 반납량 오차. 예측 − 실제 | F-PRD-02·05 |
| `stock_error` | numeric(12,4) | Y | 없음 | 재고 오차. 예측 − 실제. 참고값 | F-PRD-02·05 |
| `is_mileage_on` | boolean | N | 없음 | 구간 동안 그 대여소의 마일리지 정책이 지급을 켠 적이 있는지. 예측 오차 자료의 `mileageApplied` | F-PRD-02·05·08 |
| `is_truck_pending` | boolean | N | 없음 | 구간 동안 운행 현황에 미완료 배치·수거가 있었는지(안) | F-PRD-02·05 |
| `evaluated_at` | timestamptz | N | 없음 | 오차를 남긴 시각 | F-PRD-02·05 |
| `truck_net_change` | integer | N | 0 | 구간의 트럭 재배치 순재고 변화량. 구간에 완료된 방문의 정상 배치 확정 대수 − 정상 수거 확정 대수. 예측 오차 자료의 `truckNetChange` | F-PRD-05·08 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_forecast_error` | `base_at, station_id, horizon_min` | 예측값 하나에 오차는 한 번만. pod 2개가 같은 예측값을 함께 계산해도 한 행 | R-PRD-07, 부록 B.1 |
| FK | `fk_fcerr_forecast` | `(base_at, station_id, horizon_min) → forecast(base_at, station_id, horizon_min) ON DELETE CASCADE` | 예측값과 함께 지움 | D-PRD-10 |
| CHECK | `ck_fcerr_scope` | `(calc_scope = 'ALL' AND actual_stock IS NOT NULL AND stock_error IS NOT NULL) OR (calc_scope = 'USAGE_ONLY' AND actual_stock IS NULL AND stock_error IS NULL)` | 재고 오차는 실제 재고가 있을 때만 있음 | R-PRD-07 |
| CHECK | `ck_fcerr_values` | `horizon_min > 0 AND actual_rent >= 0 AND actual_return >= 0 AND (actual_stock IS NULL OR actual_stock >= 0)` | 실제 값은 음수가 아님 | R-PRD-07 |
| INDEX | `ix_fcerr_station` | `(station_id, base_at)` | 한 대여소의 오차 조회 | F-PRD-02 |

`INSERT … ON CONFLICT DO NOTHING`. 대상은 `forecast`에서 `horizon_end_at <= :회차의 예측 기준 시각 - 10분(안)`이고 이 표에 행이 없는 것입니다. `now()`와 비교하지 않는 것은 늦게 실행된 회차가 입력을 모으는 시각(`refresh_run.snapshot_at`)보다 뒤에 끝난 구간까지 고르지 않게 하려는 것입니다. 기준 시각이 `prediction_state.collect_started_at`보다 앞선 예측값은 실제 건수를 셀 수 없어 오차를 남기지 않고, 확보율에서 빠진 표본으로 셉니다(R-PRD-07).

입력을 모으는 시각까지 보낸 재고·이용 이벤트를 다 처리하지 못했거나 소비 위치를 확인하지 못한 회차에는 넣지 않습니다(F-PRD-05 E14, D-PRD-44). 그 판단은 회차를 잡은 pod가 실행 중에만 들고 있고 컬럼으로 남기지 않습니다. 건너뛴 예측값은 이 표에 행이 없는 채로 남으므로 따라잡은 뒤의 첫 회차가 위 조건으로 함께 고릅니다. 오래 밀렸다가 따라잡으면 대상이 많으므로 예측 기준 시각이 이른 것부터 회차(`base_at`)마다 나눠 커밋하고, 다음 회차를 시작하기 1분(안) 전이 되면 멈춥니다(D-PRD-45). 하나가 실패해도 로그를 남기고 나머지를 계속합니다. 넣지 못한 것은 다음에 계산하는 회차가 다시 고릅니다.

평균 절대 오차는 저장하지 않고 조회할 때 `avg(abs(rent_error))`처럼 계산합니다(R-PRD-07). 오차를 `forecast`의 컬럼으로 두지 않은 것은 큰 표의 행을 나중에 고치지 않고 넣기만 하려는 것이고, '한 번만'을 PK로 막으려는 것입니다.

`truck_net_change`와 `is_mileage_on`은 오차를 남길 때 한 번 계산해 둡니다. 내보내기(F-PRD-08)가 이 값을 그대로 읽으므로, 이미 남긴 오차는 같은 날짜의 파일을 다시 만들어도 값이 같습니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `calc_scope` | ALL | 대여량·반납량·재고 오차를 모두 냄 | R-PRD-07 |
| `calc_scope` | USAGE_ONLY | 대여량·반납량 오차만 냄. 구간 끝의 실제 재고를 찾지 못함 | R-PRD-07 |

### 3.21 export_run

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `export_type` | varchar(16) | N | 없음 | 자료 종류 | F-PRD-08 |
| `target_date` | date | N | 없음 | 대상 날짜(한국 날짜). 예측 오차 자료는 예측 기준 시각의 날짜, 대여소 기준정보 파일은 내보낸 날짜 | F-PRD-08 |
| `status` | varchar(16) | N | 'RUNNING' | 실행 상태 | F-PRD-08 |
| `started_at` | timestamptz | N | 없음 | 실행을 잡은 시각. 대여소 기준정보 파일은 이 시각 10분(안) 전부터 바뀐 사본이 있으면 다음 날 다시 만듦 | F-PRD-08 |
| `finished_at` | timestamptz | Y | 없음 | 끝난 시각. 진행 중이면 NULL | F-PRD-08 |
| `row_count` | integer | Y | 없음 | 파일의 줄 수(머리줄 제외). 파일을 올린 실행에만 있음 | F-PRD-08 |
| `object_key` | varchar(200) | Y | 없음 | 올린 파일의 이름(보관처 안의 경로). 지자체 번호와 날짜로 고정 | F-PRD-08 |
| `attempt_count` | integer | N | 1 | 이 날짜를 만든 횟수. 예측 오차 자료의 실패한 날짜를 다시 만들면 1 오름 | F-PRD-08 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_export_run` | `export_type, target_date` | 같은 자료·날짜는 pod 2개 중 먼저 넣은 쪽만 진행 | D-PRD-23 |
| CHECK | `ck_exp_type` | `export_type IN ('FORECAST_ERROR','STATION_MASTER')` | 허용된 자료 종류만 저장 | F-PRD-08 |
| CHECK | `ck_exp_status` | `status IN ('RUNNING','SUCCEEDED','NO_CHANGE','FAILED') AND (status = 'RUNNING') = (finished_at IS NULL) AND (status <> 'NO_CHANGE' OR export_type = 'STATION_MASTER')` | 허용된 상태만 저장하고 진행 중일 때만 종료 시각이 빔. '변경 없음'은 대여소 기준정보 파일에만 있음 | F-PRD-08 3단계 |
| CHECK | `ck_exp_file` | `(status = 'SUCCEEDED') = (row_count IS NOT NULL AND object_key IS NOT NULL) AND (row_count IS NULL OR row_count >= 0) AND attempt_count >= 1` | 파일을 올린 실행에만 줄 수와 파일 이름이 있음 | F-PRD-08 4단계 |
| INDEX | `ix_exp_retry` | `(target_date) WHERE status = 'FAILED'` | 실패한 예측 오차 자료의 날짜 찾기. 1단계는 기록이 없는 날짜(E5)도 함께 찾으므로 PK로 봄 | F-PRD-08 E1 |

**잡는 방법.** `INSERT … ON CONFLICT DO NOTHING`이 1행인 pod만 그 자료·날짜를 만듭니다. 예측 오차 자료는 실패로 남은 최근 7일(안) 안의 날짜를 `UPDATE … SET status = 'RUNNING', started_at = now(), finished_at = NULL, attempt_count = attempt_count + 1 WHERE export_type = 'FORECAST_ERROR' AND status = 'FAILED'`의 바뀐 행이 1인 pod만 다시 만듭니다. 그 안에서 행이 없는 날짜(그날 실행하지 못함, E5)도 이때 함께 만들고, 이번 대상 날짜처럼 `INSERT`가 1행일 때만 진행합니다. 최근 7일(안)은 대상 날짜가 실행하는 날의 7일(안) 전부터입니다. 지난 날짜를 만드는 것은 이번 대상 날짜를 `INSERT`한 pod뿐입니다. 이 조건이 없으면 두 pod가 함께 돌 때 한쪽이 다시 만들다 실패로 끝낸 날짜를 다른 쪽이 같은 날 또 잡습니다. 진행 중인 채 남은 지난 행(실행이 죽음)은 두 자료 모두 이번 대상 날짜를 `INSERT`한 pod가 먼저 `FAILED`로 닫습니다. 예측 오차 자료는 닫은 날짜도 위의 방법으로 이어서 다시 만들고, 대여소 기준정보는 지난 날짜를 다시 만들지 않으므로 닫기만 합니다(D-PRD-23). 올리기 직전에 마감 시각(03:50, 안)이 됐는지 다시 보고, 됐으면 올리지 않고 `FAILED`로 끝냅니다(F-PRD-08 E4). 예측 오차 자료는 오래된 날짜부터 만들고 이번 대상 날짜를 마지막에 만듭니다. 스케줄은 ShedLock으로 한 pod만 실행하고, 이 조건은 잠금이 풀린 뒤 다시 돌 때를 위해 둡니다.

**이어지는 실패의 경보(D-PRD-36).** `UPDATE export_run SET status = 'FAILED', finished_at = now() WHERE export_type = ? AND target_date = ? AND status = 'RUNNING'`의 바뀐 행이 1이고, 같은 자료의 바로 전날(`target_date - 1`) 행이 `FAILED`나 `RUNNING`이면 같은 트랜잭션에서 보낸 날을 남깁니다. `STATION_MASTER`는 `UPDATE prediction_state SET station_master_alert_date = :오늘 WHERE station_master_alert_date IS NULL OR station_master_alert_date < :오늘`이고, `FORECAST_ERROR`는 `forecast_error_alert_date`에 같은 문장을 씁니다. 이 갱신의 바뀐 행도 1일 때만 EV-COM-01(`PRD_EXPORT_FAILED`)을 `outbox_event`에 넣습니다. `:오늘`은 대상 날짜가 아니라 실행하는 날(한국 날짜)입니다. 그래서 끝나지 않은 전날 행을 닫으면서 보낸 날에는 이번 대상이 또 실패해도 보내지 않습니다. 아직 예측을 시작하지 않은 지자체는 `prediction_state`에 행이 없을 수 있으므로, 내보내기를 시작할 때도 `INSERT … ON CONFLICT DO NOTHING`으로 만들어 둡니다(3.8). 이 경보는 이번 대상 날짜와, 다음 날 실행이 `FAILED`로 닫는 행에만 적용합니다(F-PRD-08 E1). 지난 날짜를 만들다 실패한 것만으로는 보내지 않습니다. 실행이 날마다 죽어도 다음 날 닫을 때 알게 됩니다. 대여소 기준정보는 전날 행이 없으면(그날 실행하지 못함) 보내지 않습니다. 예측 오차 자료는 전날 행이 없으면 이번 대상 날짜보다 먼저 만들어 행을 남기므로, 둘 다 실패하면 보냅니다. 그래서 기능을 처음 켠 날에도 올리지 못하면 그날 보냅니다.

**같은 파일.** 파일 이름이 자료 종류·지자체 번호·날짜로 정해지고 올릴 때 덮어씁니다. 예측 오차 자료는 `forecast`와 `forecast_error`에 저장된 값만 읽고 정렬 순서가 정해져 있어, 저장된 값이 그대로면 두 번 만들어도 같은 내용입니다(D-PRD-23). 지난 날짜를 나중에 만들 때는 그사이 남긴 오차도 들어갑니다(D-PRD-44).

**대여소 기준정보 파일을 만들지 정하는 법.** 공개 자료 번호를 먼저 맞춘 뒤 봅니다. `station_copy`에 `updated_at`이 직전 `SUCCEEDED`인 `STATION_MASTER` 행의 `started_at` − 10분(안)보다 늦은 행이 있거나 성공한 행이 없으면 만듭니다. 없거나 사본이 비어 있으면 `NO_CHANGE`로 끝냅니다. 10분을 두는 것은 파일을 읽을 때 아직 커밋되지 않은 변경의 `updated_at`이 `started_at`보다 앞설 수 있기 때문입니다. 그래서 바뀐 다음 날 같은 내용을 한 번 더 올릴 수 있습니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `export_type` | FORECAST_ERROR | 예측 오차 자료 | F-PRD-08 |
| `export_type` | STATION_MASTER | 대여소 기준정보 파일 | F-PRD-08 |
| `status` | RUNNING | 진행 중 | F-PRD-08 |
| `status` | SUCCEEDED | 파일을 올림 | F-PRD-08 4단계 |
| `status` | NO_CHANGE | 대여소 사본이 바뀌지 않아 만들지 않음 | F-PRD-08 3단계 |
| `status` | FAILED | 올리지 못함. 예측 오차 자료만 다음 실행 때 다시 만듦. 대여소 기준정보는 다음 날 파일에 담음 | F-PRD-08 E1·E4 |

### 3.22 prediction_api_state

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `api_type` | varchar(16) | N | 없음 | 예측 API 종류 | F-PRD-01·02·05·06 |
| `refresh_status` | varchar(16) | Y | 없음 | 이 API의 지자체 예측 상태. 첫 성공 전이면 NULL | F-PRD-01·02·05·06 |
| `last_success_base_at` | timestamptz | Y | 없음 | 이 API가 마지막으로 성공한 예측 기준 시각 | F-PRD-01·05 |
| `status_changed_at` | timestamptz | Y | 없음 | 상태가 마지막으로 바뀐 시각 | F-PRD-01·05 |
| `last_policy_seq` | bigint | N | 0 | 이 API에 마지막으로 발급한 정책 순번. 1씩 올림. 트럭은 전체 계획과 전체 목표가 한 순번을 이어 씀 | F-PRD-05 |
| `first_fail_alerted_at` | timestamptz | Y | 없음 | 첫 성공 전의 실패가 이어져 운영 경보를 보내기로 한 시각. 없으면 NULL(D-PRD-36) | F-PRD-05 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_prediction_api_state` | `api_type` | API마다 한 행 | D-PRD-39 |
| CHECK | `ck_pas_type` | `api_type IN ('FORECAST','MILEAGE','TRUCK')` | 허용된 API 종류만 저장 | D-PRD-39 |
| CHECK | `ck_pas_status` | `(refresh_status IS NULL AND last_success_base_at IS NULL) OR (refresh_status IS NOT NULL AND refresh_status IN ('FRESH','DELAYED','STOPPED') AND last_success_base_at IS NOT NULL AND status_changed_at IS NOT NULL)` | 첫 성공 전에는 상태가 비고, 그 뒤에는 세 상태 중 하나 | 0.3 |
| CHECK | `ck_pas_seq` | `last_policy_seq >= 0` | 순번이 음수가 되지 않음 | R-PRD-05 |

세 행은 회차를 시작할 때 `INSERT … ON CONFLICT DO NOTHING`으로 만들어 둡니다.

**정책 순번.** `UPDATE prediction_api_state SET last_policy_seq = last_policy_seq + 1 WHERE api_type = ? RETURNING last_policy_seq`를 호출 행에 순번을 적는 트랜잭션에서 실행합니다. 시퀀스와 달리 빈 번호가 생기지 않고, 회차를 잡은 pod만 실행하므로 경합이 없습니다(R-PRD-05). API끼리는 같은 숫자를 쓸 수 있습니다.

**상태 전환.** 아래 문장에는 모두 `api_type = ?`가 붙습니다. 성공은 한 트랜잭션에서 두 문장입니다. ① `UPDATE … SET refresh_status = 'FRESH', status_changed_at = now() WHERE refresh_status = 'STOPPED' AND last_success_base_at < :기준 시각`이 1행이면 중단에서 돌아온 것입니다. ② `UPDATE … SET refresh_status = 'FRESH', last_success_base_at = :기준 시각, status_changed_at = CASE WHEN refresh_status = 'FRESH' THEN status_changed_at ELSE now() END WHERE last_success_base_at IS NULL OR last_success_base_at < :기준 시각`. 실패는 `… SET refresh_status = 'DELAYED', status_changed_at = now() WHERE refresh_status = 'FRESH' AND last_success_base_at < :기준 시각`, 이어서 `… SET refresh_status = 'STOPPED', status_changed_at = now() WHERE refresh_status = 'DELAYED' AND last_success_base_at <= :기준 시각 - 갱신 중단 기준`. 첫 성공 전의 실패는 상태를 만들지 않습니다(0.3).

**첫 예측 실패(D-PRD-36).** 호출을 실패로 바꾼 뒤(`ABANDONED`로 닫을 때 포함) `UPDATE … SET first_fail_alerted_at = now() WHERE refresh_status IS NULL AND first_fail_alerted_at IS NULL AND (SELECT min(base_at) FROM refresh_call WHERE api_type = ? AND status = 'FAILED') <= :기준 시각 - 갱신 중단 기준`. 09:10 회차부터 계속 실패하면 09:40 회차의 호출이 실패로 끝날 때 바뀝니다. 건너뛴 회차(SKIPPED)는 호출 행이 없어 세지 않습니다.

**경보를 한 번만 보내는 법.** 중단으로 바꾼 갱신, 성공의 ①, 첫 예측 실패의 갱신은 바뀐 행이 1일 때만 같은 트랜잭션에서 `refresh_call.alert_type`에 종류를 적습니다. 경보는 회차를 닫을 때 종류마다 한 건으로 모아 보냅니다(3.9). 세 API가 함께 멈춰도 경보가 셋으로 나뉘지 않게 하려는 것입니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `api_type` | FORECAST | 수요 예측 API | D-PRD-39 |
| `api_type` | MILEAGE | 마일리지 API | D-PRD-39 |
| `api_type` | TRUCK | 트럭 API | D-PRD-39 |
| `refresh_status` | FRESH | 최신 | 0.3 |
| `refresh_status` | DELAYED | 지연 | 0.3 |
| `refresh_status` | STOPPED | 중단 | 0.3 |

### 3.23 refresh_call

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `base_at` | timestamptz | N | 없음 | 예측 기준 시각 | F-PRD-01·02·05·06 |
| `api_type` | varchar(16) | N | 없음 | 예측 API 종류 | F-PRD-01·02·05·06 |
| `status` | varchar(16) | N | 'RUNNING' | 호출 상태 | F-PRD-01·02·05 |
| `reason` | varchar(24) | Y | 없음 | 실패 사유, 또는 부르지 않고 성공한 사유 | F-PRD-01·02·05 |
| `request_id` | varchar(40) | Y | 없음 | 요청 번호. prediction이 API마다 발급(UUIDv7). 다시 시도해도 같은 값. 부르지 않았으면 NULL | F-PRD-02·05 |
| `policy_seq` | bigint | Y | 없음 | 정책 순번. API마다 따로 셈. 다시 시도해도 같은 값 | F-PRD-02·05·06 |
| `request_type` | varchar(16) | Y | 없음 | 요청 종류. 트럭만 있음 | F-PRD-01·02·05 |
| `bundle_version` | varchar(40) | Y | 없음 | 요청에 담은 배포 묶음 버전. 한 회차의 세 호출이 같음(D-PRD-40) | F-PRD-02·05 |
| `attempt_count` | integer | N | 0 | 예측 API를 부른 횟수. 2면 다시 시도한 호출 | F-PRD-02·05 |
| `response_ms` | integer | Y | 없음 | 마지막 호출의 응답 시간(밀리초) | F-PRD-02·05 |
| `is_partial` | boolean | N | false | prediction이 일부 센터나 대여소를 버리고 유효한 부분만 저장·발행했는지(F-PRD-05 E6·E7). AI가 보류한 것은 해당하지 않음 | F-PRD-02·05 |
| `policy_valid_from` | timestamptz | Y | 없음 | 마일리지 정책 유효 구간의 시작(포함). 마일리지만 있음. 예측 기준 시각. 응답을 그 뒤에 받았으면 결과를 저장한 시각이고 소급하지 않음(D-PRD-19) | F-PRD-01·05 |
| `policy_valid_until` | timestamptz | Y | 없음 | 마일리지 정책 유효 구간의 끝(제외). 다음 10분(안) 경계 | F-PRD-01·05 |
| `result_station_count` | integer | N | 0 | 결과를 저장한 대여소 수. 트럭은 방향을 저장한 대여소 수 | F-PRD-02·05 |
| `held_station_count` | integer | N | 0 | AI가 보류한 대여소 수 | F-PRD-02·05 |
| `standard_station_count` | integer | N | 0 | 전체 계획에서 재고 기준을 저장한 대여소 수. 트럭만 있음 | F-PRD-01·02·05 |
| `plan_station_count` | integer | N | 0 | 방향이 배치·수거인 작업안이 있는 대여소 수. 트럭만 있음 | F-PRD-02·05 |
| `pay_station_count` | integer | N | 0 | 대여나 반납 지급이 켜진 대여소 수. 마일리지만 있음 | F-PRD-02·05 |
| `state_after` | varchar(16) | Y | 없음 | 이 호출이 끝난 뒤의 그 API 예측 상태 | F-PRD-02·05 |
| `is_state_changed` | boolean | N | false | 이 호출에서 예측 상태가 바뀌었는지. 바뀐 시각은 `finished_at` | F-PRD-02·05 |
| `alert_type` | varchar(16) | Y | 없음 | 이 호출 때문에 보낼 운영 경보의 종류. 회차를 닫을 때 모아 보냄(D-PRD-36) | F-PRD-05 |
| `finished_at` | timestamptz | Y | 없음 | 끝난 시각. 진행 중이면 NULL | F-PRD-02·05 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_refresh_call` | `base_at, api_type` | 한 회차에 API마다 호출 하나 | D-PRD-39 |
| FK | `fk_call_refresh_run` | `base_at → refresh_run(base_at) ON DELETE CASCADE` | 회차와 함께 지움 | D-PRD-18 |
| UNIQUE | `uq_call_request` | `(request_id)` | 요청 번호 하나에 호출 하나 | D-PRD-15 |
| UNIQUE | `uq_call_policy_seq` | `(api_type, policy_seq)` | API 안에서 정책 순번 하나에 호출 하나. 받는 쪽이 순번으로 앞뒤를 가림 | R-PRD-05, NF-PRD-04 |
| CHECK | `ck_call_status` | `api_type IN ('FORECAST','MILEAGE','TRUCK') AND status IN ('RUNNING','SUCCEEDED','FAILED') AND (status = 'RUNNING') = (finished_at IS NULL)` | 허용된 종류와 상태만 저장하고 진행 중일 때만 종료 시각이 빔 | D-PRD-18·39 |
| CHECK | `ck_call_reason` | `(status = 'RUNNING' AND reason IS NULL) OR (status = 'SUCCEEDED' AND (reason IS NULL OR reason = 'NO_TARGET_STATION')) OR (status = 'FAILED' AND reason IS NOT NULL AND reason IN ('API_TIMEOUT','API_ERROR','BAD_RESPONSE','NO_RESULT','ABANDONED','NO_CENTER','NO_BUNDLE','STOCK_LAGGED'))` | 상태마다 허용된 사유만 저장. 실패에는 사유가 있음 | F-PRD-05 E1·E3·E4·E9·E11·E13 |
| CHECK | `ck_call_request` | `num_nonnulls(request_id, policy_seq, bundle_version) IN (0, 3) AND (request_type IS NOT NULL) = (api_type = 'TRUCK' AND request_id IS NOT NULL) AND (request_type IS NULL OR request_type IN ('FULL_PLAN','TRUCK_TARGETS')) AND (policy_seq IS NULL OR policy_seq >= 1) AND (request_id IS NOT NULL OR attempt_count = 0)` | 요청 번호·정책 순번·묶음 버전은 함께 생기고 요청 종류는 트럭에만 있음. 요청을 만들지 않은 호출은 횟수 0 | D-PRD-15·40 |
| CHECK | `ck_call_success` | `status <> 'SUCCEEDED' OR (request_id IS NULL AND reason IS NOT NULL) OR (request_id IS NOT NULL AND reason IS NULL AND attempt_count >= 1 AND response_ms IS NOT NULL AND result_station_count >= 1)` | 불러서 성공한 호출에는 응답 시간과 저장한 결과가 있고, 부르지 않고 성공한 호출에는 사유가 있음 | F-PRD-05 5단계·E4 |
| CHECK | `ck_call_received` | `(status = 'SUCCEEDED' OR result_station_count = 0) AND (status = 'SUCCEEDED' OR reason IS NOT DISTINCT FROM 'NO_RESULT' OR (held_station_count = 0 AND standard_station_count = 0 AND NOT is_partial))` | 실패한 호출에는 저장한 결과가 없음. 재고 기준만 저장한 것은 '적용할 결과 없음'인 전체 계획뿐 | D-PRD-06·42 |
| CHECK | `ck_call_kind_counts` | `(standard_station_count = 0 OR request_type IS NOT DISTINCT FROM 'FULL_PLAN') AND plan_station_count BETWEEN 0 AND result_station_count AND pay_station_count BETWEEN 0 AND result_station_count AND (api_type = 'TRUCK' OR plan_station_count = 0) AND (api_type = 'MILEAGE' OR pay_station_count = 0)` | API마다 그 API의 건수만 있음 | R-PRD-06 |
| CHECK | `ck_call_policy_valid` | `(policy_valid_from IS NOT NULL) = (api_type = 'MILEAGE' AND status = 'SUCCEEDED' AND request_id IS NOT NULL) AND (policy_valid_from IS NULL) = (policy_valid_until IS NULL) AND (policy_valid_from IS NULL OR (policy_valid_from >= base_at AND policy_valid_from < policy_valid_until))` | 유효 구간은 불러서 성공한 마일리지 호출에만 있고 시작이 앞섬. 시작은 예측 기준 시각보다 이르지 않음(소급 없음) | EV-PRD-01, D-PRD-19 |
| CHECK | `ck_call_values` | `attempt_count BETWEEN 0 AND 2 AND (response_ms IS NULL OR response_ms >= 0) AND result_station_count >= 0 AND held_station_count >= 0 AND standard_station_count >= 0` | 같은 회차 안 다시 시도는 한 번. 건수는 음수가 아님 | R-PRD-05 |
| CHECK | `ck_call_state` | `(state_after IS NULL OR state_after IN ('FRESH','DELAYED','STOPPED')) AND (NOT is_state_changed OR state_after IS NOT NULL) AND (alert_type IS NULL OR alert_type IN ('STOPPED','RECOVERED','FIRST_FAILED'))` | 허용된 예측 상태와 경보 종류만 저장 | 0.3, D-PRD-36 |

**결과를 한 번만 저장하는 방법.** 세 호출은 서로 기다리지 않습니다. 응답을 예측 기준 시각 전에 받으면 그 시각까지 기다립니다. 기다리는 동안 트랜잭션과 연결을 잡지 않습니다. 시각은 응답을 받은 때 한 번 비교해 유효 구간의 시작을 정합니다. 예측 기준 시각 전에 받았으면 저장이 몇 밀리초 늦어도 예측 기준 시각이고, 그 뒤에 받았으면 저장하는 시각입니다. 저장하려는 시각이 예측 기준 시각 + 10분이거나 그 뒤면 결과를 버리고 `FAILED`·`ABANDONED`로 끝냅니다. 응답을 저장하는 트랜잭션은 `UPDATE refresh_call SET status = 'SUCCEEDED', … WHERE base_at = ? AND api_type = ? AND status = 'RUNNING'`으로 시작하고, 바뀐 행이 1일 때만 그 API의 결과 저장, `prediction_api_state` 갱신, `outbox_event` 기록을 같은 트랜잭션에서 합니다. 실패 기록도 같은 조건으로 하고 예측 기준 시각을 기다리지 않습니다. 다만 전체 계획에서 저장할 목표가 하나도 없어도 저장할 재고 기준이 있으면, 예측 기준 시각까지 기다렸다가 `FAILED`·`NO_RESULT`로 끝내면서 계획 저장과 EV-PRD-02 기록을 함께 합니다(D-PRD-42). 닫힌 호출의 응답을 뒤늦게 받아도 바뀐 행이 0이라 아무것도 저장하지 않습니다. 예측 기준 시각을 기다리다 꺼진 호출은 다음 회차가 닫습니다(F-PRD-05 E10).

한 API의 저장이 실패해도 다른 API의 트랜잭션은 이미 커밋됐거나 따로 진행되므로 되돌리지 않습니다(D-PRD-39).

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `api_type` | FORECAST / MILEAGE / TRUCK | 수요 예측 / 마일리지 / 트럭 | D-PRD-39 |
| `status` | RUNNING | 진행 중 | D-PRD-18 |
| `status` | SUCCEEDED | 성공. 적용할 결과를 하나라도 저장함 | 0.2 갱신 기록 |
| `status` | FAILED | 실패 | 0.2 갱신 기록 |
| `reason` | API_TIMEOUT | 응답 대기 안에 답하지 않음. 한 번 다시 시도한 뒤 | F-PRD-05 E1 |
| `reason` | API_ERROR | 네트워크 오류이거나 예측 API가 오류를 돌려줌. 네트워크 오류·500·503은 한 번 다시 시도한 뒤 | F-PRD-05 E1 |
| `reason` | BAD_RESPONSE | 200인데 형식이 맞지 않거나 요청과 다른 회차·버전의 응답 | F-PRD-05 E1 |
| `reason` | NO_RESULT | 200인데 적용할 결과가 하나도 없음. 모든 대여소가 보류됐거나 검증에서 버려짐 | D-PRD-06 |
| `reason` | ABANDONED | 끝나지 않은 채 다음 회차가 닫음. 적용 구간이 끝난 뒤에 응답을 받은 것도 포함 | D-PRD-18 |
| `reason` | NO_CENTER | 담당 센터를 모르는 대여소를 빼니 남은 예측 대상 대여소가 없어 부르지 않고 실패. 세 호출이 같음 | F-PRD-05 E9 |
| `reason` | NO_BUNDLE | 묶음 버전을 받지 못해 부르지 않고 실패. 세 호출이 같음 | F-PRD-05 E11, D-PRD-40 |
| `reason` | STOCK_LAGGED | 재고 이벤트가 밀렸거나 밀렸는지 확인하지 못해 부르지 않고 실패. 세 호출이 같음 | F-PRD-05 E13, D-PRD-43 |
| `reason` | NO_TARGET_STATION | 예측 대상 대여소가 없어 부르지 않고 성공. 세 호출이 같음 | F-PRD-05 E4 |
| `request_type` | FULL_PLAN | 전체 계획 | D-PRD-15 |
| `request_type` | TRUCK_TARGETS | 전체 목표 | D-PRD-15 |
| `state_after` | FRESH / DELAYED / STOPPED | 최신 / 지연 / 중단 | 0.3 |
| `alert_type` | STOPPED | 이 호출로 갱신 중단이 됨 | F-PRD-05 E2 |
| `alert_type` | RECOVERED | 이 호출로 중단에서 최신으로 돌아옴 | F-PRD-05 6단계 |
| `alert_type` | FIRST_FAILED | 첫 성공 전의 실패가 갱신 중단 기준만큼 이어짐 | D-PRD-36 |

### 3.24 refresh_hold

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `base_at` | timestamptz | N | 없음 | 예측 기준 시각 | F-PRD-01·05 |
| `api_type` | varchar(16) | N | 없음 | 예측 API 종류 | F-PRD-01·05 |
| `station_id` | varchar(40) | N | 없음 | AI가 결과를 보류한 대여소 번호 | F-PRD-01·05 |
| `reason` | varchar(40) | N | 없음 | AI가 준 보류 사유 코드. 비어 오면 NO_REASON, 40자를 넘으면 앞 40자(D-PRD-41) | F-PRD-01·05 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_refresh_hold` | `base_at, api_type, station_id` | 한 호출에 대여소는 한 번만 | D-PRD-41 |
| FK | `fk_hold_refresh_call` | `(base_at, api_type) → refresh_call(base_at, api_type) ON DELETE CASCADE` | 호출과 함께 지움 | D-PRD-18 |

응답의 `available`이 거짓인 대여소마다 한 행입니다. 결과 표에는 행을 만들지 않으므로 0P·방향 '없음'과 섞이지 않습니다. 호출이 `NO_RESULT`로 실패해도 남깁니다. 왜 모두 보류됐는지 관리자 화면(F-PRD-01)에서 볼 수 있어야 하기 때문입니다. 사유 코드는 AI팀이 정하고 더할 수 있는 값이라 제약으로 막지 않습니다. 코드의 뜻은 API 명세서 3.3에 있습니다.

## 4. 다른 서비스의 사본

| 사본 테이블 | 원본 서비스·ID | 수신 이벤트·초기 조회 | 버전 컬럼과 비교 범위 | 누락 대조 기능 |
|---|---|---|---|---|
| `station_copy` | station · 대여소 번호 | EV-STN-01 대여소 변경(보통 토픽과 대량 토픽) | `station_version`. 대여소마다 더 큰 값만 반영 | F-PRD-07. 하루 한 번 Station F-STN-11(API-STN-15·16)로 번호·버전 목록을 비교하고 다른 대여소만 다시 받음 |
| `station_copy.center_id` | field-ops · 센터 번호 | FieldOps F-FOP-13(API-FOP-40)의 응답(F-PRD-05 2단계, 10분마다) | 없음. 받은 값으로 맞추고 응답을 받지 못하면 마지막 값을 씀 | 없음. 다음 회차가 다시 맞춤 |
| `station_copy.station_no` | integration · 대여소 번호 | Integration F-ITG-04(API-ITG-11)의 응답(F-PRD-08 3단계, 하루 한 번) | 없음. 받은 값으로 맞추고 응답을 받지 못하면 마지막 값을 씀 | 없음. 다음 날 다시 맞춤 |
| `tenant_snapshot` | tenant · 지자체 번호 | EV-TNT-02 지자체 상태 변경. 사본이 없을 때 대여소 변경을 받으면 Tenant F-TNT-14로 한 번 조회 | 현재 상태는 `applied_no`, 예정은 `latest_change_no`. 각각 더 큰 값만 반영 | F-PRD-07 4단계. 하루 한 번 Tenant F-TNT-14 |
| `station_stock`, `stock_history` | rental · 대여소 번호 | EV-RNT-05 대여소별 재고 변경 | `stock_seq`(재고 차수). 대여소마다 더 큰 값이 최신. '다시 보내기' 표시가 있으면 같은 차수도 받은 수량으로 맞춤 | 없음. rental이 1시간마다 다시 세어 보냄(Rent F-RNT-30) |
| `usage_event` | rental · 대여 번호 | EV-RNT-01 대여 확정, EV-RNT-03 대여 종료 | 없음. 대여 번호와 종류로 한 번만 저장 | 없음. Kafka 재전달에 맡김 |
| `relocation_done` | field-ops · 방문 번호 | EV-FOP-01 재배치 작업 완료 | 없음. 방문 번호로 한 번만 저장 | 없음. 분석용 참고값이라 채우지 않음(D-PRD-24) |

아래 값은 사본 테이블 없이 받은 값을 그대로 저장합니다. 원본이 바뀌어도 맞추지 않습니다.

| 저장 위치 | 원본 서비스·ID | 받는 경로 |
|---|---|---|
| `ops_snapshot`, `ops_snapshot_station` | field-ops · 센터 번호, 계획 버전 | FieldOps F-FOP-13 운행 현황 제공의 응답(F-PRD-05 2단계) |
| `refresh_call`의 묶음 버전, `refresh_hold`의 보류 사유, `relocation_plan`·`relocation_plan_station`, `truck_target`·`truck_target_station`, `mileage_policy`, `forecast` | AI팀 예측 API · 계획 번호, 묶음 버전, 정책 이름과 버전 | 예측 API의 응답(F-PRD-05 5단계). 묶음 버전은 준비 상태 조회(2단계) |
| 회차 표의 `center_id` | bike · 정비센터 번호 | field-ops와 예측 API의 응답에 담겨 옴. 센터 사본은 두지 않음 |

prediction이 다른 서비스에 주는 값은 받는 쪽 ERD가 같은 길이로 저장합니다. EV-PRD-01은 mileage가 대여소·정책 순번으로, EV-PRD-02·03은 field-ops가 센터·계획 번호·정책 순번으로 거릅니다(NF-PRD-04).

## 5. 공통 테이블

[공통 테이블 정의](../공통_API·DB규격.md#10-공통-테이블)를 참조합니다.

| 테이블 | 사용 여부 | 적용 업무 또는 대체 제약 |
|---|---|---|
| `outbox_event` | 사용 | EV-PRD-01·02·03은 그 API의 `refresh_call`을 끝내는 조건부 갱신과 같은 트랜잭션에서 넣음. EV-COM-01은 `refresh_run`을 닫는 갱신과 같은 트랜잭션에서 종류마다 한 건 넣음(3.9). 내보내기 실패의 EV-COM-01은 `export_run`을 끝내는 갱신과 함께 넣음(3.21). 메시지 키는 EV-PRD-01이 지자체 번호, EV-PRD-02·03이 센터 번호(부록 B.2). 실패한 호출은 그 API의 이벤트를 넣지 않고 직전 결과를 다시 넣지도 않음(D-PRD-06). 재고 기준만 저장한 전체 계획은 호출이 실패여도 EV-PRD-02를 넣음(D-PRD-42) |
| `processed_event` | 사용하지 않음 | 받는 이벤트 모두 업무 번호와 차수·버전으로 중복과 순서를 가림. 아래 표 참조 |
| `idempotency_key` | 사용하지 않음 | 값을 바꾸는 API가 없음. F-PRD-01·02·06은 조회이고 나머지는 이벤트와 스케줄. 내보내기(F-PRD-08)는 `export_run`의 PK와 날짜로 고정한 파일 이름으로 한 번과 같게 함 |

받는 이벤트마다 중복과 순서 역전을 가리는 장치입니다.

| 받는 이벤트 | 중복을 막는 것 | 순서가 뒤바뀌어도 맞는 이유 |
|---|---|---|
| EV-RNT-05 대여소별 재고 변경 | `pk_stock_history (station_id, stock_seq)` | `station_stock`은 `stock_seq`가 더 클 때만 바꿈. 늦게 온 작은 차수는 이력에만 남음. 다시 보내기는 새 이벤트 번호로 오므로 이벤트 번호로 거르지 않음(Rent D-RNT-155) |
| EV-RNT-01 대여 확정 | `pk_usage_event (rental_id, 'RENT')` | 건마다 독립이라 순서와 무관. 시각은 이벤트에 담긴 대여 시작 시각 |
| EV-RNT-03 대여 종료 | `pk_usage_event (rental_id, 'RETURN')` | 위와 같음. '정정' 표시가 붙은 것과 반납이 아닌 종료는 저장하지 않음 |
| EV-FOP-01 재배치 작업 완료 | `pk_relocation_done (visit_id)` | 건마다 독립이라 순서와 무관. 시각은 이벤트에 담긴 완료 시각 |
| EV-STN-01 대여소 변경 | `station_version` 조건을 건 갱신 | 큰 버전만 남음 |
| EV-TNT-02 지자체 상태 변경 | `applied_no`와 `latest_change_no` 조건을 건 갱신 | 현재와 예정을 따로 비교해 각각 앞선 번호만 반영 |

## 6. 보존과 삭제

| 테이블 | 보존 시작점·기간 | 만료·탈퇴·철거 처리 | 근거 |
|---|---|---|---|
| `refresh_run`과 그 자식(`refresh_call`, `refresh_hold`, `refresh_omission`, `ops_snapshot`, `ops_snapshot_station`, `relocation_plan`, `relocation_plan_station`, `truck_target`, `truck_target_station`, `mileage_policy`, `forecast`, `forecast_error`) | 예측 기준 시각부터 90일. 예측값과 예측 오차의 90일은 AI팀과 합의(D-PRD-10), 나머지는 같은 기간(안) | `refresh_run`의 오래된 행을 회차 단위로 지우면 자식이 함께 지워짐(ON DELETE CASCADE). `center_plan_state`가 가리키는 계획과 목표의 회차는 건너뜀(FK가 막음). 개인정보가 없어 탈퇴와 무관 | 0.5, 부록 B.3 |
| `stock_history` | 바뀐 시각부터 90일(안) | 대여소마다 90일(안)이 지난 행 가운데 가장 큰 차수의 행은 남김. 오래 바뀌지 않은 대여소도, 그러다 방금 바뀐 대여소도 구간 끝의 실제 재고를 찾을 수 있어야 함 | 0.5, R-PRD-07, D-PRD-38 |
| `usage_event` | 일어난 시각부터 90일(안) | 대여 번호만 있고 회원 번호가 없어 탈퇴와 무관 | 0.5 |
| `relocation_done` | 완료 시각부터 90일(안) | 방문 번호만 있고 기사 번호가 없음 | 0.5, D-PRD-24 |
| `copy_sync_run`, `export_run` | 대조 날짜·대상 날짜부터 90일(안) | 날짜 조건으로 삭제. 객체 보관처에 올린 대여소 기준정보 파일은 자동으로 지우지 않음(D-PRD-23). 예측 오차 자료의 90일 삭제안은 7장 | 0.5 |
| `station_copy`, `station_stock`, `tenant_snapshot`, `prediction_state`, `prediction_api_state`, `center_plan_state` | 계속 둠 | 폐쇄된 대여소의 사본도 남김(과거 기록의 대여소 번호를 풀기 위함). `center_plan_state`는 전체 계획을 저장할 때 계획을 받지 못한 센터의 행만 지움(3.17). 지역 철거 때 스키마째 정리 | D-PRD-12, 부록 B.3 |
| `outbox_event` | 공통 규격 10장 | 공통 규격 10장 | 규격 10장, 부록 B.2 |

지우는 일은 하루 한 번 사본 대조(F-PRD-07 5단계)와 같은 때에 얹습니다. 따로 주기 스케줄을 만들지 않습니다. 표마다 따로 커밋하고 `refresh_run`은 회차마다 따로 지워, 하나가 실패해도 나머지는 지웁니다. 조건이 시각이라 두 pod가 함께 돌아도 결과가 같습니다.

## 7. 미정

| 질문 | 영향받는 테이블·계약 | 협의 대상 | 확정 시점 |
|---|---|---|---|
| 시계열 표를 날짜로 나눌지(부록 B.3)와 보존 90일. 회차 자식 표는 PK에 `base_at`이 있어 일 단위 범위 분할로 바꿀 수 있음. 분할하면 지우는 일이 파티션 삭제가 됨. `stock_history`와 `usage_event`는 PK에 시각이 없어 분할하려면 PK에 시각을 더해야 하고 중복 방지를 다시 봐야 함 | 2장의 시계열 표 전체, 6장 | 규성, 인프라팀 | 부하 측정 뒤, 구현 전 |
| 객체 보관처(S3)의 버킷 이름과 AI팀 읽기 계정, 예측 오차 자료의 90일 삭제안. 경로와 권한은 정해짐(공통 설계 10.4) | `export_run.object_key` | 인프라팀, AI팀 | 내보내기 구현 전 |
| 예측 API의 요청·응답 원문을 남길지. 테이블에는 두지 않음. AI팀과 값을 대조할 때는 로그나 객체 저장소가 맞음 | 없음(로그) | AI팀, 인프라팀 | 구현 전 |
| 예상 건수의 실제 숫자(지자체별 대여소 수, 센터 수, 하루 대여 건수) | 2장, 색인 | 기획·운영 | 이용 규모 가정이 정해질 때 |
