# 현장 작업(field-ops) 서비스 ERD

- 서비스와 담당 · field-ops(현장 작업) / 규성(원 담당 예림)
- 기준 · [현장 작업 기능명세서](./FieldOps_기능명세서.md) (2026-12-29 개정) · F-FOP-01~13, D-FOP-01~38
- 배포와 소유 범위 · 지역(지자체마다 따로 배포) / 스키마 `r{지자체 번호}_field_ops` · 예시 `r001_field_ops` / DB 계정 `r001_field_ops_app`
- 실행용 정의 · [FieldOps_ERD.sql](./FieldOps_ERD.sql). 지자체 001의 예시이고, 이 문서의 3장과 같은 정의에서 함께 만든 파일입니다

[공통 API·DB 규격](../공통_API·DB규격.md) 5·7·10장을 따릅니다. 지역 스키마라 테이블에 `tenant_id`를 두지 않습니다(규격 7.1). 지자체 번호는 스키마와 이벤트 봉투로 정해지고, 다른 지역과 조인하지 않습니다. "(안)"은 작성자 제안값입니다. 업무 규칙과 흐름은 기능명세서의 번호로 가리키고 여기에 다시 쓰지 않습니다.

## 1. 전체 그림

테이블 30개를 여섯 묶음으로 봅니다.

| 묶음 | 테이블 | 다루는 기능 |
|---|---|---|
| 센터·권역·대여소 | `center_copy`, `region_district`, `center_region`, `station_copy` | 담당 권역과 자동 편입(F-FOP-01), 사본(F-FOP-11) |
| 배송기사 | `driver`, `driver_session`, `driver_stop_lock`, `carried_bike` | 소속(F-FOP-02), 업무 세션(F-FOP-05), 중지 잠금(F-FOP-10), 적재(F-FOP-07·08) |
| AI 계획과 판단 | `center_state`, `ai_plan`, `station_stock_basis`, `truck_target`, `judgment_round`, `station_status`, `recovery_target` | 계획·목표 수신과 10분 판단(F-FOP-09), 현황 조회(F-FOP-03·06) |
| 방문과 작업 | `visit`, `visit_task`, `task_bike`, `task_assignment_change`, `skip_cooldown` | 노선 편성(F-FOP-09), 수동 재배정(F-FOP-03), 건너뛰기(F-FOP-06), 운행 현황(F-FOP-13) |
| 스캔·입고·미발견 | `scan`, `intake`, `not_found_report`, `not_found_request_key` | QR 스캔(S1, F-FOP-07·08), 자동 확인(F-FOP-11), 오프라인 입고(F-FOP-03) |
| 운영 종료·출발 시간·감사·대조 | `tenant_snapshot`, `tenant_active_period`, `closure_handover`, `relocation_departure_time`, `copy_sync`, `assignment_audit` | 운영 종료 정리(F-FOP-10), 재배치 출발 시간(F-FOP-04·05·09), 관리자 변경 감사(F-FOP-01·02·04), 사본 대조(F-FOP-11) |

```mermaid
erDiagram
    center_copy ||--o{ center_region : "담당 권역"
    region_district ||--o{ center_region : "자치구별 단위"
    center_copy ||--o{ station_copy : "자동 편입"
    center_copy ||--o{ driver : "소속 기사"
    driver ||--o{ driver_session : "업무 세션"
    driver ||--o{ driver_stop_lock : "중지 잠금"
    driver ||--o{ carried_bike : "운반 자전거"
    center_copy ||--o{ center_state : "센터 상태"
    ai_plan ||--o{ center_state : "유효한 계획"
    center_copy ||--o{ ai_plan : "받은 계획"
    ai_plan ||--o{ station_stock_basis : "대여소별 기준"
    station_copy ||--o{ station_stock_basis : "재고 기준"
    station_copy ||--o{ truck_target : "트럭 목표"
    center_copy ||--o{ judgment_round : "판단 회차"
    station_copy ||--o{ station_status : "현장 현황"
    driver ||--o{ visit : "기사 노선"
    driver_session ||--o{ visit : "세션의 방문"
    station_copy ||--o{ visit : "방문지"
    visit ||--o{ visit_task : "세부 작업"
    station_copy ||--o{ visit_task : "대여소 작업"
    visit_task ||--o{ task_bike : "회수 대상"
    visit_task ||--o{ task_assignment_change : "배정 변경"
    driver ||--o{ task_assignment_change : "기사별 변경"
    driver ||--o{ skip_cooldown : "재할당 제외"
    visit ||--o{ skip_cooldown : "건너뛴 방문"
    center_copy ||--o{ intake : "입고 센터"
    driver ||--o{ scan : "기사의 스캔"
    visit ||--o{ scan : "방문의 스캔"
    intake ||--o{ scan : "입고 스캔"
    driver ||--o{ not_found_report : "기사의 보고"
    visit ||--o{ not_found_report : "방문의 보고"
    task_bike ||--o{ not_found_report : "대상 자전거"
    not_found_report ||--o{ not_found_request_key : "요청 키 매핑"
    driver ||--o{ not_found_request_key : "기사의 요청 키"
    tenant_snapshot ||--o{ tenant_active_period : "활성 기간"
    driver ||--o{ closure_handover : "기사의 잔여 자전거"
    center_copy ||--o{ closure_handover : "인계 센터"
    intake ||--o{ closure_handover : "고장 입고"
    center_copy {
        varchar center_id PK
    }
    region_district {
        varchar district_code PK
    }
    center_region {
        varchar region_code PK
        varchar region_level FK
        varchar district_code FK
        varchar center_id FK
    }
    station_copy {
        varchar station_id PK
        varchar status
        varchar center_id FK
    }
    driver {
        varchar driver_id PK
        varchar center_id FK
    }
    driver_session {
        varchar session_id PK
        varchar driver_id FK
        varchar status
    }
    driver_stop_lock {
        varchar stop_request_id PK
        varchar driver_id FK
        varchar status
    }
    carried_bike {
        varchar bike_no PK
        varchar driver_id FK
    }
    center_state {
        varchar center_id PK, FK
        varchar current_ai_plan_id FK
    }
    ai_plan {
        varchar center_id PK, FK
        varchar ai_plan_id PK
    }
    station_stock_basis {
        varchar center_id PK, FK
        varchar ai_plan_id PK, FK
        varchar station_id PK, FK
    }
    truck_target {
        varchar station_id PK, FK
    }
    judgment_round {
        varchar center_id PK, FK
        timestamptz round_at PK
        varchar result
    }
    station_status {
        varchar station_id PK, FK
    }
    recovery_target {
        varchar bike_no PK
    }
    visit {
        varchar visit_id PK
        varchar driver_id FK
        varchar session_id FK
        varchar station_id FK
        varchar status
    }
    visit_task {
        varchar task_id PK
        varchar station_id FK
        varchar visit_id FK
        varchar status
    }
    task_bike {
        varchar task_id PK, FK
        varchar bike_no PK
        varchar status
    }
    task_assignment_change {
        varchar task_id PK, FK
        bigint assign_seq PK
        varchar driver_id PK, FK
    }
    skip_cooldown {
        varchar driver_id PK, FK
        varchar station_id PK
        varchar visit_id FK
    }
    intake {
        varchar intake_id PK
        varchar center_id FK
        varchar status
    }
    scan {
        varchar scan_id PK
        varchar driver_id FK
        varchar status
        varchar visit_id FK
        varchar intake_id FK
    }
    not_found_report {
        varchar not_found_id PK
        varchar driver_id FK
        varchar visit_id FK
        varchar task_id FK
        varchar bike_no FK
        varchar status
    }
    not_found_request_key {
        varchar driver_id PK, FK
        varchar request_key PK
        varchar not_found_id FK
    }
    tenant_snapshot {
        smallint singleton_id PK
    }
    tenant_active_period {
        bigint start_applied_no PK
        smallint singleton_id FK
    }
    closure_handover {
        bigint closure_applied_no PK
        varchar bike_no PK
        varchar driver_id FK
        varchar status
        varchar center_id FK
        varchar intake_id FK
    }
    relocation_departure_time {
        time departure_time PK
    }
    copy_sync {
        varchar target PK
    }
    assignment_audit {
        bigint audit_id PK
        varchar target_type
    }
```

그림에는 PK, FK, 상태 컬럼만 넣었습니다. `driver.active_session_id`, `scan.session_id`·`task_id`, `visit.center_id`, `visit_task.center_id`, `truck_target.center_id`·`ai_plan_id`, `judgment_round.ai_plan_id`, `recovery_target.station_id`는 같은 스키마의 값이지만 FK를 걸지 않았습니다. 서로를 가리키는 순환이거나, 통째로 바꾸는 사본이거나, 가리키는 행이 보존 기간 뒤에 먼저 지워질 수 있어서입니다. 자전거 식별번호, 신고 번호, 중지 요청 번호, 관리자 계정 번호, AI 계획 번호와 정책 번호, 예약 번호는 다른 서비스의 값이라 FK 없이 값만 저장합니다(4장). `outbox_event`는 공통 테이블이라 그림에서 뺐습니다(5장).

## 2. 테이블 목록

| 테이블 | 뜻 | 기능명세서 0.2 데이터 | 스키마 | 예상 건수와 근거 |
|---|---|---|---|---|
| `center_copy` | 정비센터 한 곳의 사본 | 외부 사본(정비센터) | `r001_field_ops` | 지자체의 정비센터 수. 수 곳~수십 곳 |
| `region_district` | 자치구 하나를 어느 단위로 나눠 맡겼는지 | 센터 담당 권역 | `r001_field_ops` | 권역에 들어간 자치구 수. 수십 개 |
| `center_region` | 센터가 맡은 행정구역 하나 | 센터 담당 권역 | `r001_field_ops` | 자치구 수~행정동 수. 수십~수백 |
| `station_copy` | 대여소 한 곳의 사본과 담당 센터 | 외부 사본(대여소) | `r001_field_ops` | 지자체의 대여소 수. 폐쇄 포함 |
| `driver` | 배송기사 한 명의 계정 사본, 소속 센터, 적재량, 잠금. 기사 단위 처리의 기준 행 | 배송기사 운행 · 업무 세션, 외부 사본(배송기사 계정) | `r001_field_ops` | 지자체의 배송기사 계정 수 |
| `driver_session` | 업무 세션 한 번 | 배송기사 운행 · 업무 세션 | `r001_field_ops` | 기사 수 × 근무일 |
| `driver_stop_lock` | 중지 요청 번호 하나에 대한 잠금 판정 결과 | 배송기사 운행 · 업무 세션(잠금 상태·중지 요청 번호) | `r001_field_ops` | 기사 중지 시도 수 |
| `carried_bike` | 지금 기사 트럭에 실려 있는 자전거 한 대 | QR 작업 이력 · 운반 자전거 | `r001_field_ops` | 기사 수 × 최대 15 |
| `center_state` | 센터 하나의 지금 유효한 AI 계획과 노선 계획 버전 | AI 재고 기준 · 트럭 목표 사본, 예정 작업 · 추천 경로(계획 버전) | `r001_field_ops` | 센터 수 |
| `ai_plan` | 센터가 받은 2시간 전체 계획 한 건 | AI 재고 기준 · 트럭 목표 사본 | `r001_field_ops` | 센터 수 × 하루 12건 × 보존 일수 |
| `station_stock_basis` | 계획 한 건에 담긴 대여소 하나의 재고 기준 | AI 재고 기준 · 트럭 목표 사본 | `r001_field_ops` | 계획 수 × 센터의 대여소 수 |
| `truck_target` | 대여소 하나의 가장 최근 트럭 목표 | AI 재고 기준 · 트럭 목표 사본 | `r001_field_ops` | 정책을 적용하는 대여소 수 |
| `judgment_round` | 센터의 10분 판단 한 회차 | 재배치 판단 회차 기록 | `r001_field_ops` | 센터 수 × 하루 144회 × 보존 일수 |
| `station_status` | 대여소 하나의 마지막 현장 현황과 판단 결과 | 현장 현황 사본(대여 가능 수량·기준 시각), AI 재고 기준 · 트럭 목표 사본(대여소별 적용 규칙과 사유) | `r001_field_ops` | 대여소 수 |
| `recovery_target` | 마지막 현장 현황에 든 회수 대상 자전거 한 대 | 현장 현황 사본(회수 대상 자전거 목록) | `r001_field_ops` | 점검·미회수 자전거 수. 수십~수백 |
| `visit` | 기사의 방문 한 번(대여소, 소속 센터, 대여소 밖 위치) | 예정 작업 · 추천 경로, 대여소 밖 수동 회수 방문 | `r001_field_ops` | 업무 중 기사 수 × 하루 수십 건 |
| `visit_task` | 세부 작업 한 건(작업 번호) | 예정 작업 · 추천 경로(세부 작업, 배정 예정 수량, 작업 번호·배정 변경 순서, 미배정 사유) | `r001_field_ops` | 방문 수의 1~2배와 미배정 후보 |
| `task_bike` | 회수 작업의 대상 자전거 한 대 | 예정 작업 · 추천 경로(고장·신고 회수 대상 자전거 목록·연결 신고 번호), 대여소 밖 수동 회수 방문 | `r001_field_ops` | 회수 작업 수 × 1~수 대 |
| `task_assignment_change` | 작업의 배정 변경 한 건을 기사별로 남긴 기록 | 예정 작업 · 추천 경로(작업별 배정 변경 순서와 기사별 마지막 반영 순서) | `r001_field_ops` | 작업 수 × 변경 횟수 × 1~2 |
| `skip_cooldown` | 기사가 건너뛴 대여소의 재할당 제외 | 예정 작업 · 추천 경로(건너뛰기 재할당 제외 만료 시각) | `r001_field_ops` | 기사 수 × 건너뛴 대여소 수 |
| `intake` | 정비센터 입고 한 건(입고 번호) | QR 작업 이력 · 운반 자전거(센터 하차), 종료 인계 기록(입고 번호) | `r001_field_ops` | 고장·신고 회수 대수 |
| `scan` | QR 스캔 한 건 | QR 작업 이력 · 운반 자전거 | `r001_field_ops` | 기사 수 × 하루 수백 건 |
| `not_found_report` | 자전거별 현장 미발견 보고 한 건 | 회수 미발견 기록 | `r001_field_ops` | 회수 대상의 일부. 하루 수 건 |
| `not_found_request_key` | 미발견 보고 요청 고유값(최초 키·복구 키) 매핑 | 회수 미발견 기록 | `r001_field_ops` | 미발견 보고 건수 × 1~2 |
| `tenant_snapshot` | 이 지역의 지자체 상태 사본과 종료 반영·정리 기록 | 외부 사본 · 지자체 활성 기간 이력(종료 반영 여부) | `r001_field_ops` | 1행 |
| `tenant_active_period` | 지자체가 실제로 활성이던 기간 하나 | 외부 사본 · 지자체 활성 기간 이력 | `r001_field_ops` | 활성으로 바뀐 횟수. 수 건 |
| `closure_handover` | 운영 종료 확정 때 트럭에 남아 있던 자전거 한 대의 인계 | 종료 인계 기록 | `r001_field_ops` | 종료 확정 때의 적재 대수. 기사 수 × 최대 15 |
| `relocation_departure_time` | 지자체가 설정한 배송기사 재배치 작업 출발 시간 하나 | 재배치 출발 시간 | `r001_field_ops` | 지자체당 하루 출발 회차 수. 수 건 |
| `copy_sync` | 하루 한 번 사본 대조의 대상별 진행 | 외부 사본 · 지자체 활성 기간 이력 | `r001_field_ops` | 4행 |
| `assignment_audit` | 권역·기사 소속·재배치 출발 시간 변경 한 건의 감사 기록 | 관리자 변경 감사 기록 | `r001_field_ops` | 관리자 설정·배정 변경 건수 |

실제 숫자는 지자체별 대여소·기사 수 가정이 정해지면 채웁니다(7장). 기능명세서 0.2의 추가 회수 가능량과 미배정 행정구역은 계산값이라 테이블이 없습니다.

## 3. 테이블 정의

'쓰는 기능'의 번호는 아래 기능을 가리킵니다. S1 QR 현장 스캔 공통 검증 및 멱등 확정은 F-FOP-07·08에 넣었습니다.

| 번호 | 기능 |
|---|---|
| F-FOP-01 | 센터 담당 권역 및 운영 요약 관리 |
| F-FOP-02 | 배송기사 소속 센터 · 현황 관리 |
| F-FOP-03 | 재배치 · 고장 회수 · 미발견 이력 조회 및 수동 재배정 · 오프라인 입고 기록 |
| F-FOP-04 | 재배치 출발 시간 관리 · 업무 통계 조회 |
| F-FOP-05 | 배송기사 업무 세션 시작 · 종료 및 홈 조회 |
| F-FOP-06 | 추천 동선 · 지도 조회 · 방문지 건너뛰기 · 이력 조회 |
| F-FOP-07 | 재배치 QR 스캔 (정상 회수 · 배치 · 미배치 거치 · 고장 발견) |
| F-FOP-08 | 고장 · 신고 회수 QR 스캔 · 소속 센터 하차 · 자전거별 미발견 보고 |
| F-FOP-09 | 2시간 정기 작업 업데이트 · 10분 실시간 재고·점검 자전거·신고 비교 · OR-Tools 최적화 |
| F-FOP-10 | 배송기사 중지 잠금 및 지자체 운영 종료 정리 |
| F-FOP-11 | 미확정 QR 스캔 자동 확인 및 기준 사본 동기화 |
| F-FOP-13 | 운행 현황 제공 |

field-ops가 발급하는 번호(세션, 방문, 작업, 입고, 미발견, 오프라인 입고의 앞 단계 요청, 종료 인계의 하차 요청)는 UUIDv7 36자입니다(규격 1장). 스캔 고유값은 기사 앱이 만든 UUID입니다. 자전거는 내부 ID가 아니라 QR에 든 자전거 식별번호(`001-000123`, 10자)로 저장합니다. rental 호출과 EV-FOP-02가 이 값을 쓰기 때문입니다. AI 계획 번호와 정책 번호는 AI가 만든 값이라 길이를 80자로 잡았습니다(7장).

**pod 2개에서 중복을 막는 장치.** 세 가지를 씁니다. 표의 '보장할 동작' 칸에 어느 것인지 적었습니다. 스케줄은 ShedLock으로 한 pod만 실행하지만 이 세 가지는 그대로 둡니다(공통 규격 10장 `shedlock`).

1. 유일 제약. 같은 스캔, 같은 회차, 같은 입고, 같은 요청이 두 번 들어가지 않게 합니다.
2. 조건을 건 갱신. `UPDATE … WHERE 번호 = ? AND status = 이전 상태`처럼 읽은 값을 조건에 넣고, 바뀐 행이 1일 때만 다음 일(적재량 반영, 이벤트 기록)을 합니다. 즉시 응답과 30초 자동 확인이 같은 스캔을 동시에 끝내려 해도 한쪽만 성공합니다(D-FOP-14).
3. 기준 행. 기사 단위의 일(업무 시작, 중지 잠금, 소속 변경, 적재 15대)은 `driver` 행의 조건을 건 갱신으로(3.5), 센터 단위의 편성은 `center_state.plan_version`으로(3.9) 한 번에 하나만 통과시킵니다.

상태 전이와 기능명세서 0.3의 대응은 다음과 같습니다.

| 0.3의 상태 | 저장 위치 | 전이를 막는 장치 |
|---|---|---|
| 업무 세션: 비활성 ↔ 업무 중 | `driver.active_session_id`, `driver_session.status` | `driver`의 조건을 건 갱신, `uq_dsess_active` |
| 방문: 예정 작업 → 작업 중 → 완료 / 건너뜀 / 취소 | `visit.status` | `WHERE status = 이전 상태` 갱신, `uq_visit_working`, `ck_visit_time` |
| 회수 미발견 반영: 처리 중 → 반영 완료 / 실패 | `not_found_report.status` | `WHERE status = 'PROCESSING'` 갱신, `uq_nf_bike_open` |
| 기사 잠금: 정상 ↔ 중지 처리 중 | `driver.lock_status`, `driver_stop_lock.status` | `driver`의 조건을 건 갱신, `pk_driver_stop_lock`, `uq_dlock_locked` |
| 스캔: 처리 중 → 확정 / 실패 | `scan.status` | `WHERE status = 'PROCESSING'` 갱신(D-FOP-14) |

### 3.1 center_copy

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `center_id` | varchar(40) | N | 없음 | 정비센터 번호. bike가 발급(UUIDv7) | F-FOP-01~03·05~11·13 |
| `center_name` | text | N | 없음 | 센터 이름 | F-FOP-01~03 |
| `address` | text | N | 없음 | 소재지 주소 | F-FOP-01 |
| `latitude` | numeric(10,7) | N | 없음 | 위도. 노선의 출발·종료 좌표 | F-FOP-01·09 |
| `longitude` | numeric(10,7) | N | 없음 | 경도 | F-FOP-01·09 |
| `use_status` | varchar(12) | N | 없음 | 사용 여부. 사용 중지면 새 권역·기사 배정에서 뺌 | F-FOP-01·02·11 |
| `center_version` | bigint | N | 없음 | bike의 센터별 버전(EV-BIK-02의 centerVersion). 더 큰 값만 반영 | F-FOP-11 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_center_copy` | `center_id` | 센터당 한 행 | D-FOP-01 |
| CHECK | `ck_center_status` | `use_status IN ('ENABLED','DISABLED')` | 허용된 값만 저장 | Bike EV-BIK-02 |
| CHECK | `ck_center_coord` | `latitude BETWEEN -90 AND 90 AND longitude BETWEEN -180 AND 180 AND center_version >= 1` | 좌표와 버전의 범위 | 규격 7.1 |

이벤트와 하루 한 번 대조 모두 `INSERT … ON CONFLICT (center_id) DO UPDATE … WHERE center_copy.center_version < EXCLUDED.center_version`으로 반영합니다. 같은 버전이나 오래된 버전은 바뀐 행이 0입니다(F-FOP-11 E2).

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `use_status` | ENABLED | 사용 | Bike F-BIK-05 |
| `use_status` | DISABLED | 사용 중지 | Bike F-BIK-05 |

### 3.2 region_district

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `district_code` | varchar(5) | N | 없음 | 자치구 코드. 숫자 5자리, 앞자리 0 유지(D-FOP-21) | F-FOP-01 |
| `assign_level` | varchar(10) | N | 없음 | 이 자치구를 통째로 맡겼는지 행정동으로 나눠 맡겼는지 | F-FOP-01 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_region_district` | `district_code` | 자치구당 한 행 | R-FOP-02 |
| UNIQUE | `uq_rdist_level` | `(district_code, assign_level)` | `center_region`의 FK가 가리키는 대상. 자치구 하나에 단위 하나만 있게 함 | R-FOP-02 |
| CHECK | `ck_rdist_code` | `district_code ~ '^[0-9]{5}$' AND assign_level IN ('DISTRICT','DONG')` | 코드 형식과 허용된 단위 | D-FOP-21 |

**상·하위 행정구역의 겹침을 막는 장치.** 자치구를 통째로 맡긴 행과 그 자치구의 행정동을 맡긴 행이 함께 있으면 안 됩니다(F-FOP-01 E1). `center_region`의 모든 행이 `(district_code, region_level)`로 이 테이블을 가리키므로 한 자치구 아래에는 한 단위의 행만 들어갑니다. 두 관리자가 같은 자치구를 서로 다른 단위로 동시에 저장하면 한쪽이 이 테이블의 PK나 FK에 걸립니다. 단위를 바꿀 때는 그 자치구의 `center_region` 행을 먼저 지우고 이 행을 바꾼 뒤 다시 넣습니다(한 트랜잭션).

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `assign_level` | DISTRICT | 자치구 통째 | R-FOP-02 |
| `assign_level` | DONG | 행정동으로 나눔 | R-FOP-02 |

### 3.3 center_region

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `region_code` | varchar(10) | N | 없음 | 행정구역 코드. 자치구면 5자리, 행정동이면 10자리. station 관할 기준표(API-STN-18)의 값 | F-FOP-01·09·11 |
| `region_level` | varchar(10) | N | 없음 | 코드의 단위 | F-FOP-01·11 |
| `district_code` | varchar(5) | N | 없음 | 이 행정구역이 속한 자치구 코드. 행정동이면 관할 기준표에서 같은 쌍으로 받은 값 | F-FOP-01·11 |
| `center_id` | varchar(40) | N | 없음 | 맡은 센터 | F-FOP-01·09·11 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_center_region` | `region_code` | 행정구역 하나는 한 센터만 맡음. 다른 센터와의 중복 배정을 막음 | R-FOP-02, F-FOP-01 E1 |
| FK | `fk_center_region_center_copy` | `center_id → center_copy(center_id)` | 담당 권역 | D-FOP-01 |
| FK | `fk_center_region_region_district` | `(district_code, region_level) → region_district(district_code, assign_level)` | 자치구별 단위 | R-FOP-02 |
| CHECK | `ck_cregion_code` | `(region_level = 'DISTRICT' AND region_code = district_code) OR (region_level = 'DONG' AND region_code ~ '^[0-9]{10}$')` | 자치구 행은 코드가 자치구 코드와 같고, 행정동 행은 10자리 | D-FOP-21 |
| INDEX | `ix_cregion_center` | `(center_id)` | 센터의 담당 권역 조회 | F-FOP-01 |

한 센터의 권역 저장은 그 센터의 행을 지우고 다시 넣는 한 트랜잭션입니다. 같은 트랜잭션에서 `station_copy.center_id`를 다시 정하고(진행 중 방문이 있는 대여소는 `is_transfer_pending`), 옮겨지는 대여소의 미착수 방문을 취소합니다(D-FOP-16). 미배정 행정구역과 한글 명칭은 저장하지 않고 화면이 관할 기준표와 맞대어 보여 줍니다(0.2).

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `region_level` | DISTRICT | 자치구 | R-FOP-02 |
| `region_level` | DONG | 행정동 | R-FOP-02 |

### 3.4 station_copy

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `station_id` | varchar(40) | N | 없음 | 대여소 번호. station이 발급(지자체 번호-UUIDv7, 40자) | F-FOP-01·03·06~09·11·13 |
| `district_code` | varchar(5) | N | 없음 | 자치구 코드. EV-STN-01의 값 | F-FOP-01·11 |
| `admin_dong_code` | varchar(10) | N | 없음 | 행정동 코드. EV-STN-01의 값 | F-FOP-01·11 |
| `latitude` | numeric(10,7) | N | 없음 | 위도 | F-FOP-06·09 |
| `longitude` | numeric(10,7) | N | 없음 | 경도 | F-FOP-06·09 |
| `rack_count` | integer | N | 없음 | 거치대 수. 수용량으로 씀(400% 이상이면 포화 긴급, 재고 기준 상한) | F-FOP-03·09 |
| `status` | varchar(24) | N | 없음 | 대여소 운영 상태. 운영만 자동 노선 후보 | F-FOP-01·03·09·11·13 |
| `station_version` | bigint | N | 없음 | station의 대여소별 버전. 더 큰 값만 반영 | F-FOP-11 |
| `center_id` | varchar(40) | Y | 없음 | 지금 이 대여소를 맡은 센터. 권역에 없는 대여소는 NULL(미배정 지역) | F-FOP-01·03·06·09·11·13 |
| `is_transfer_pending` | boolean | N | false | 이관 대기. 권역이 바뀌었지만 `작업 중` 방문이 끝나지 않아 옛 센터에 남아 있음 | F-FOP-01·07·08·09 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_station_copy` | `station_id` | 대여소당 한 행 | D-FOP-11 |
| FK | `fk_station_copy_center_copy` | `center_id → center_copy(center_id)` | 자동 편입 | R-FOP-02 |
| CHECK | `ck_station_status` | `status IN ('WAIT_INSTALL','OPERATING','PAUSED','CLOSED')` | 허용된 상태만 저장 | Station EV-STN-01 |
| CHECK | `ck_station_code` | `district_code ~ '^[0-9]{5}$' AND admin_dong_code ~ '^[0-9]{10}$'` | 행정구역 코드 형식 | D-FOP-21 |
| CHECK | `ck_station_range` | `latitude BETWEEN -90 AND 90 AND longitude BETWEEN -180 AND 180 AND rack_count >= 1 AND station_version >= 1` | 좌표·거치대 수·버전의 범위 | Station EV-STN-01 |
| CHECK | `ck_station_transfer` | `NOT is_transfer_pending OR center_id IS NOT NULL` | 이관 대기는 옛 센터가 있을 때만 | D-FOP-16 |
| INDEX | `ix_station_center` | `(center_id) WHERE status = 'OPERATING'` | 센터의 운영 대여소 목록(노선 후보, 운행 현황) | F-FOP-09·13 |
| INDEX | `ix_station_region` | `(district_code, admin_dong_code)` | 권역 저장 때 편입 대상 찾기 | F-FOP-01 |

이벤트와 하루 한 번 대조 모두 `… ON CONFLICT (station_id) DO UPDATE … WHERE station_copy.station_version < EXCLUDED.station_version`으로 반영하고, 같은 트랜잭션에서 두 코드로 `center_region`을 찾아 `center_id`를 정합니다(행정동 행이 있으면 그것, 없으면 자치구 행). 주소나 좌표로 코드를 추정하지 않습니다(R-FOP-02).

이관 대기는 `UPDATE … SET center_id = :새 센터, is_transfer_pending = false WHERE station_id = ? AND is_transfer_pending`을 그 대여소의 `작업 중` 방문을 완료로 바꾸는 트랜잭션에서 실행합니다(D-FOP-16).

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `status` | WAIT_INSTALL | 설치 대기 | Station 0.3 |
| `status` | OPERATING | 운영 | Station 0.3 |
| `status` | PAUSED | 일시 중지 | Station 0.3 |
| `status` | CLOSED | 폐쇄 | Station 0.3 |

### 3.5 driver

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `driver_id` | varchar(40) | N | 없음 | 배송기사 번호. account의 계정 번호 | F-FOP-02~11 |
| `driver_name` | varchar(100) | N | 없음 | 이름. EV-ACC-05의 값. 연락처는 저장하지 않음 | F-FOP-02·03 |
| `account_status` | varchar(16) | N | 없음 | 계정 상태 사본 | F-FOP-02·05·10·11 |
| `account_version` | bigint | N | 없음 | account의 계정 변경 버전. 더 큰 값만 반영 | F-FOP-10·11 |
| `center_id` | varchar(40) | Y | 없음 | 소속 센터. 배정 전이면 NULL | F-FOP-01~03·05~09 |
| `lock_status` | varchar(16) | N | 'NORMAL' | 잠금 상태 | F-FOP-05·09·10 |
| `stop_request_id` | varchar(40) | Y | 없음 | 잠금을 건 중지 요청 번호. account가 발급 | F-FOP-10·11 |
| `active_session_id` | varchar(40) | Y | 없음 | 지금 `업무 중`인 세션 번호. 없으면 `비활성` | F-FOP-01~03·05~10·13 |
| `normal_load` | integer | N | 0 | 정상 적재량(대). 세션이 끝나도 유지 | F-FOP-01~03·05~10·13 |
| `broken_load` | integer | N | 0 | 고장 적재량(대). 세션이 끝나도 유지 | F-FOP-01~03·05~10·13 |
| `pending_load` | integer | N | 0 | `처리 중`인 수거·회수·센터 상차 스캔이 잡아 둔 적재 자리(대) | F-FOP-07·08·11 |
| `last_latitude` | numeric(10,7) | Y | 없음 | 최근 앱 위치의 위도. `업무 중`일 때만 갱신하고 세션이 끝나면 비움(NF-FOP-02) | F-FOP-05·06·09 |
| `last_longitude` | numeric(10,7) | Y | 없음 | 최근 앱 위치의 경도 | F-FOP-05·06·09 |
| `gps_updated_at` | timestamptz | Y | 없음 | 위치 갱신 시각 | F-FOP-05·06·09 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_driver` | `driver_id` | 기사당 한 행 | D-FOP-02 |
| FK | `fk_driver_center_copy` | `center_id → center_copy(center_id)` | 소속 기사 | F-FOP-02 |
| CHECK | `ck_driver_status` | `account_status IN ('ACTIVE','STOPPING','STOPPED') AND lock_status IN ('NORMAL','STOP_PENDING') AND account_version >= 0` | 허용된 값만 저장 | 0.3, Account EV-ACC-05 |
| CHECK | `ck_driver_load` | `normal_load >= 0 AND broken_load >= 0 AND pending_load >= 0 AND normal_load + broken_load + pending_load <= 15` | 적재 15대 한도. 처리 중인 스캔이 잡은 자리까지 합쳐 넘지 않음 | R-FOP-03, NF-FOP-05 |
| CHECK | `ck_driver_lock` | `(lock_status = 'STOP_PENDING') = (stop_request_id IS NOT NULL)` | 잠금에는 중지 요청 번호가 있음 | D-FOP-07 |
| CHECK | `ck_driver_session` | `active_session_id IS NULL OR (center_id IS NOT NULL AND lock_status = 'NORMAL')` | 소속 센터가 있고 잠기지 않은 기사만 `업무 중` | F-FOP-05 E1, F-FOP-10 |
| CHECK | `ck_driver_gps` | `(last_latitude IS NULL) = (last_longitude IS NULL) AND (last_latitude IS NULL) = (gps_updated_at IS NULL) AND (last_latitude IS NULL OR (last_latitude BETWEEN -90 AND 90 AND last_longitude BETWEEN -180 AND 180))` | 위치 세 값은 함께 있거나 함께 빔 | NF-FOP-02 |
| INDEX | `ix_driver_center` | `(center_id)` | 센터별 기사 목록 | F-FOP-02 |
| INDEX | `ix_driver_working` | `(center_id) WHERE active_session_id IS NOT NULL` | 센터의 `업무 중` 기사(노선 편성, 운행 현황) | F-FOP-09·13 |

**기사 단위로 줄 세우는 방법.** 업무 시작, 중지 잠금, 소속 변경, 적재량 변경은 모두 이 행의 조건을 건 갱신 한 번으로 합니다. 읽고 나서 판단하지 않습니다.

- 업무 시작: `UPDATE driver SET active_session_id = :새 세션 WHERE driver_id = ? AND active_session_id IS NULL AND lock_status = 'NORMAL' AND center_id IS NOT NULL AND account_status = 'ACTIVE'`. 바뀐 행이 1일 때만 `driver_session`을 넣습니다.
- 중지 잠금: `UPDATE driver SET lock_status = 'STOP_PENDING', stop_request_id = :번호 WHERE driver_id = ? AND lock_status = 'NORMAL' AND active_session_id IS NULL AND normal_load + broken_load + pending_load = 0`. 업무 시작과 잠금이 동시에 와도 한쪽만 성공합니다(F-FOP-10 E1).
- 소속 변경: `… SET center_id = ? WHERE driver_id = ? AND active_session_id IS NULL AND normal_load + broken_load + pending_load = 0`(F-FOP-02 E2).
- 스캔 선저장: 수거·회수·센터 상차는 `pending_load = pending_load + 1`을 먼저 하고 `ck_driver_load`에 걸리면 거절합니다. 확정되면 `pending_load - 1`과 `normal_load + 1`(점검이면 `broken_load + 1`)을, 실패면 `pending_load - 1`만 합니다. 14대에서 두 스캔이 동시에 `처리 중`이 돼도 16대가 되지 않습니다.

계정 사본은 `UPDATE … WHERE driver_id = ? AND account_version < :받은 값`으로 바꿉니다. 재개는 받은 '마지막으로 재개한 중지 요청 번호'가 `stop_request_id`와 같을 때만 같은 문장에서 잠금을 풉니다(F-FOP-11 2단계).

위치는 숫자로 저장합니다. 위치 값은 컬럼 단위로 암호화하지 않고 저장소 암호화와 DB 계정 접근 제한으로 보호하며, 전송 구간은 [디렉터리 설계 7.7](../백엔드_디렉터리_설계.md#77-주소와-네임스페이스)의 구간별 보호 기준을 따릅니다(D-FOP-32).

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `lock_status` | NORMAL | 정상 | 0.3 |
| `lock_status` | STOP_PENDING | 중지 처리 중 | 0.3 |
| `account_status` | ACTIVE | 사용 | Account 0.3 |
| `account_status` | STOPPING | 중지 처리 중(account) | Account 0.3 |
| `account_status` | STOPPED | 사용 중지 | Account 0.3 |
| `active_session_id` | NULL / 값 있음 | 비활성 / 업무 중 | 0.3 배송기사 업무 세션 상태 |

### 3.6 driver_session

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `session_id` | varchar(40) | N | 없음 | 세션 번호. field-ops가 발급 | F-FOP-02·03·05~10 |
| `driver_id` | varchar(40) | N | 없음 | 배송기사 번호 | F-FOP-05·10 |
| `center_id` | varchar(40) | N | 없음 | 시작할 때의 소속 센터. 그날 운행의 출발·종료 기준 | F-FOP-05·09 |
| `status` | varchar(16) | N | 'ACTIVE' | 세션 상태 | F-FOP-05·10 |
| `started_at` | timestamptz | N | 없음 | 업무 시작 시각 | F-FOP-04·05 |
| `scheduled_departure_at` | timestamptz | Y | 없음 | 업무 시작 시 `[출발 시각 − 30분(안), 출발 시각]` 구간에 해당할 때 배정된 예정 출발 시각. 구간 밖 시작이면 NULL | F-FOP-05·06·09·13 |
| `last_plan_departure_at` | timestamptz | Y | 없음 | 직전 확정 노선 편성(`F-FOP-09`)에서 이 세션의 `eta_at` 계산에 실제로 적용한 예정 출발 시각. 편성 시점의 현재 시각을 썼거나 확정 계획이 없으면 NULL(API-FOP-22 `departureAt`과 `etaAt` 기준 일치용) | F-FOP-06·09 |
| `ended_at` | timestamptz | Y | 없음 | 종료 시각 | F-FOP-05·10 |
| `end_reason` | varchar(16) | Y | 없음 | 종료 사유 | F-FOP-05·10 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_driver_session` | `session_id` | 세션당 한 행 | D-FOP-02 |
| FK | `fk_driver_session_driver` | `driver_id → driver(driver_id)` | 업무 세션 | D-FOP-02 |
| UNIQUE | `uq_dsess_active` | `(driver_id) WHERE status = 'ACTIVE'` | 기사당 활성 세션 하나. `driver.active_session_id` 조건과 함께 이중으로 막음 | R-FOP-03, 0.5 |
| CHECK | `ck_dsess_status` | `status IN ('ACTIVE','ENDED') AND (status = 'ACTIVE') = (ended_at IS NULL) AND (ended_at IS NULL) = (end_reason IS NULL) AND (end_reason IS NULL OR end_reason IN ('DRIVER','TENANT_ENDED'))` | 진행 중일 때만 종료 시각과 사유가 빔 | 0.3 |
| CHECK | `ck_dsess_departure` | `(scheduled_departure_at IS NULL OR scheduled_departure_at >= started_at) AND (last_plan_departure_at IS NULL OR (scheduled_departure_at IS NOT NULL AND last_plan_departure_at = scheduled_departure_at))` | 예정 출발 시각은 시작 시각 이상이고, 계획 적용 출발 시각은 예정 출발 시각이 있을 때 그 값과 같거나 NULL | D-FOP-37 |
| INDEX | `ix_dsess_driver` | `(driver_id, started_at)` | 기사별 이력과 당일 실적 | F-FOP-05·06 |

종료는 `UPDATE driver_session SET status = 'ENDED' … WHERE session_id = ? AND status = 'ACTIVE'`와 `UPDATE driver SET active_session_id = NULL, last_latitude = NULL … WHERE active_session_id = :세션`을 한 트랜잭션에서 합니다. 종료 전에 `작업 중` 방문과 `처리 중` 스캔이 없는지 확인합니다(F-FOP-05 E2). 운영 종료의 일괄 종료는 이 확인 없이 닫습니다. 그때 남은 `작업 중` 방문은 취소하지 않고 시스템이 완료로 닫습니다(D-FOP-29, `visit`).

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `status` | ACTIVE | 업무 중 | 0.3 |
| `status` | ENDED | 비활성(종료한 세션) | 0.3 |
| `end_reason` | DRIVER | 기사가 업무 종료 | F-FOP-05 A1 |
| `end_reason` | TENANT_ENDED | 지자체 운영 종료의 적용 확정으로 종료 | F-FOP-10 1단계 |

### 3.7 driver_stop_lock

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `stop_request_id` | varchar(40) | N | 없음 | 중지 요청 번호. account가 발급 | F-FOP-10·11 |
| `driver_id` | varchar(40) | N | 없음 | 배송기사 번호 | F-FOP-10 |
| `status` | varchar(16) | N | 없음 | 판정과 그 뒤 상태 | F-FOP-10·11 |
| `active_session_count` | integer | N | 없음 | 판정할 때의 활성 세션 수. 거절 응답에 그대로 다시 줌 | F-FOP-10 |
| `load_count` | integer | N | 없음 | 판정할 때의 적재 대수(정상 + 고장 + 처리 중) | F-FOP-10 |
| `decided_at` | timestamptz | N | 없음 | 판정 시각 | F-FOP-10 |
| `released_at` | timestamptz | Y | 없음 | 재개로 잠금을 푼 시각 | F-FOP-11 |
| `released_version` | bigint | Y | 없음 | 잠금을 푼 재개의 계정 변경 버전 | F-FOP-11 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_driver_stop_lock` | `stop_request_id` | 같은 번호의 재요청에는 처음 결과만 답함. 풀린 잠금을 다시 만들지 않음 | D-FOP-07 |
| FK | `fk_driver_stop_lock_driver` | `driver_id → driver(driver_id)` | 중지 잠금 | D-FOP-07 |
| UNIQUE | `uq_dlock_locked` | `(driver_id) WHERE status = 'LOCKED'` | 기사당 걸린 잠금 하나. 다른 번호의 잠금 요청은 거절 | F-FOP-10 E1 |
| CHECK | `ck_dlock_status` | `status IN ('LOCKED','RELEASED','REJECTED') AND active_session_count >= 0 AND load_count >= 0` | 허용된 값만 저장 | F-FOP-10 |
| CHECK | `ck_dlock_released` | `(status = 'RELEASED') = (released_at IS NOT NULL) AND (released_at IS NULL) = (released_version IS NULL)` | 풀린 잠금에만 해제 시각과 버전이 있음 | F-FOP-10 기사 재개 반영 |
| CHECK | `ck_dlock_allowed` | `status = 'REJECTED' OR (active_session_count = 0 AND load_count = 0)` | 세션이 없고 적재가 0일 때만 잠금 허용 | F-FOP-10 |

`INSERT … ON CONFLICT (stop_request_id) DO NOTHING`이 0행이면 저장된 결과를 그대로 답합니다. 1행이면 같은 트랜잭션에서 `driver`의 잠금 갱신을 하고, 그 갱신이 0행이면 이 행을 `REJECTED`로 넣습니다. 거절은 `driver`를 바꾸지 않습니다. 거절도 남기는 이유는 account가 거절을 받고 계정을 사용으로 되돌린 뒤 같은 번호가 다시 왔을 때 잠금이 새로 걸리지 않게 하려는 것입니다(Account R-ACC-11).

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `status` | LOCKED | 허용. 중지 처리 중으로 잠김 | F-FOP-10 |
| `status` | RELEASED | 허용했고 재개로 풀림 | F-FOP-10, F-FOP-11 |
| `status` | REJECTED | 거절. 잠금을 남기지 않음 | F-FOP-10 E1 |

### 3.8 carried_bike

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `bike_no` | varchar(10) | N | 없음 | 자전거 식별번호(`001-000123`) | F-FOP-03·07·08·10 |
| `driver_id` | varchar(40) | N | 없음 | 싣고 있는 기사 | F-FOP-07·08·10 |
| `load_type` | varchar(8) | N | 없음 | 적재 구분 | F-FOP-07·08·10 |
| `loaded_scan_id` | varchar(40) | N | 없음 | 실은 스캔의 고유값 | F-FOP-07·08 |
| `loaded_at` | timestamptz | N | 없음 | 실은 시각 | F-FOP-07·08 |
| `reclassified_scan_id` | varchar(40) | Y | 없음 | 정상에서 고장으로 바꾼 스캔의 고유값(고장 발견, 점검 거절). 한 번만 바꿈 | F-FOP-07·08·11 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_carried_bike` | `bike_no` | 자전거 한 대는 한 트럭에만 실림 | R-FOP-03 |
| FK | `fk_carried_bike_driver` | `driver_id → driver(driver_id)` | 운반 자전거 | R-FOP-03 |
| CHECK | `ck_carry_type` | `bike_no ~ '^[0-9]{3}-[0-9]{6}$' AND load_type IN ('NORMAL','BROKEN') AND (reclassified_scan_id IS NULL OR load_type = 'BROKEN')` | 식별번호 형식과 적재 구분. 재분류한 자전거는 고장 | D-FOP-19 |
| INDEX | `ix_carry_driver` | `(driver_id)` | 기사의 적재 목록 | F-FOP-05·08·10 |

행의 추가·삭제·재분류는 `driver`의 적재량 갱신과 같은 트랜잭션에서 합니다. 재분류는 `UPDATE … SET load_type = 'BROKEN', reclassified_scan_id = ? WHERE bike_no = ? AND load_type = 'NORMAL'`이 1행일 때만 `normal_load - 1, broken_load + 1`을 합니다. 같은 거절이 즉시 응답과 30초 자동 확인에서 두 번 와도 한 번만 바뀝니다(D-FOP-19).

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `load_type` | NORMAL | 정상 | R-FOP-03 |
| `load_type` | BROKEN | 고장 | R-FOP-03 |

### 3.9 center_state

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `center_id` | varchar(40) | N | 없음 | 센터 번호 | F-FOP-03·06·09·13 |
| `current_ai_plan_id` | varchar(80) | Y | 없음 | 지금 유효한 AI 계획 번호. 받은 적이 없으면 NULL | F-FOP-09 |
| `last_policy_seq` | bigint | N | 0 | 마지막으로 반영한 정책 순번. EV-PRD-02·03 모두 이 값보다 클 때만 반영 | F-FOP-09 |
| `plan_version` | bigint | N | 0 | 계획 버전. 이 센터의 방문·작업 편성을 바꿀 때마다 1 올림 | F-FOP-03·06·09·13 |
| `plan_confirmed_at` | timestamptz | Y | 없음 | 마지막으로 편성을 확정한 시각. 운행 현황의 현황 시각 | F-FOP-09·13 |
| `recalc_requested_seq` | bigint | N | 0 | 재계산을 요청받은 횟수(세션 시작·종료, 작업 완료, 건너뛰기, 거치 거절) | F-FOP-05~09 |
| `recalc_done_seq` | bigint | N | 0 | 재계산에 반영한 요청 횟수 | F-FOP-09 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_center_state` | `center_id` | 센터당 한 행 | D-FOP-01 |
| FK | `fk_center_state_center_copy` | `center_id → center_copy(center_id)` | 센터 상태 | D-FOP-01 |
| FK | `fk_center_state_ai_plan` | `(center_id, current_ai_plan_id) → ai_plan(center_id, ai_plan_id)` | 유효한 계획 | F-FOP-09 1단계 |
| CHECK | `ck_cstate_range` | `last_policy_seq >= 0 AND plan_version >= 0 AND recalc_done_seq >= 0 AND recalc_done_seq <= recalc_requested_seq` | 순번과 버전의 범위 | NF-FOP-06 |

**AI 이벤트의 순서.** `UPDATE center_state SET last_policy_seq = :받은 순번 … WHERE center_id = ? AND last_policy_seq < :받은 순번`으로 순번을 먼저 잡고, 1행일 때만 같은 트랜잭션에서 나머지를 바꿉니다. EV-PRD-02는 `ai_plan`을 넣은 뒤 `center_state.current_ai_plan_id`를 그 계획으로 바꾸고 `station_stock_basis`·`truck_target`을 바꿉니다. 계획을 넣기 전에 `current_ai_plan_id`를 바꾸면 외래 키에 걸립니다. EV-PRD-03은 순번을 잡는 조건에 `current_ai_plan_id = :받은 계획 번호`를 더하고 `truck_target`만 바꿉니다. 같거나 오래된 순번, 다른 계획의 목표는 0행이라 버립니다(F-FOP-09 E1).

**계획 버전.** 방문과 작업의 편성(생성·순서·수량·취소·재배정)을 바꾸는 트랜잭션은 `UPDATE center_state SET plan_version = plan_version + 1, plan_confirmed_at = now() WHERE center_id = ? AND plan_version = :읽은 값`으로 시작합니다. 0행이면 편성을 저장하지 않고 기존 계획을 둡니다(F-FOP-09 E3). 자동 판단, 수동 재배정, 건너뛰기가 같은 센터에 동시에 와도 한 번에 하나만 편성을 바꿉니다. 스캔은 편성을 바꾸지 않으므로 버전을 올리지 않고 방문·작업 행의 조건을 건 갱신으로 반영합니다.

**재계산 요청의 병합.** 요청은 `recalc_requested_seq + 1`만 합니다. 재계산은 읽은 `recalc_requested_seq`를 편성 저장과 같은 트랜잭션에서 `recalc_done_seq`에 씁니다. 그사이 요청이 더 왔으면 값이 달라 한 번 더 돌고, 몰린 요청은 한 번의 계산에 묶입니다(F-FOP-09 2단계). 놓친 요청은 다음 10분 판단이 반영합니다.

### 3.10 ai_plan

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `center_id` | varchar(40) | N | 없음 | 센터 번호 | F-FOP-09 |
| `ai_plan_id` | varchar(80) | N | 없음 | AI 계획 번호. AI가 만든 값을 prediction이 전달 | F-FOP-09 |
| `policy_seq` | bigint | N | 없음 | 이 계획을 받은 회차의 정책 순번 | F-FOP-09 |
| `policy_id` | varchar(80) | N | 없음 | 정책 번호 | F-FOP-09 |
| `policy_version` | varchar(40) | Y | 없음 | 정책 모델 버전 | F-FOP-09 |
| `window_start` | timestamptz | N | 없음 | 적용 시간대의 시작(2시간 단위, 포함) | F-FOP-03·06·09 |
| `window_end` | timestamptz | N | 없음 | 적용 시간대의 끝(제외) | F-FOP-03·06·09 |
| `initial_target_until` | timestamptz | Y | 없음 | 초기 트럭 목표의 유효 시각 끝(다음 10분 경계). 정책 미적용뿐이거나 조회로 복구한 계획이면 NULL(D-FOP-31) | F-FOP-09 |
| `source` | varchar(8) | N | 없음 | 받은 경로 | F-FOP-09 |
| `received_at` | timestamptz | N | 없음 | 받은 시각 | F-FOP-09 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_ai_plan` | `center_id, ai_plan_id` | 센터의 계획 한 건. 같은 계획을 다시 받아도 한 행 | D-FOP-13 |
| FK | `fk_ai_plan_center_copy` | `center_id → center_copy(center_id)` | 받은 계획 | D-FOP-13 |
| CHECK | `ck_aplan_range` | `policy_seq > 0 AND window_start < window_end AND source IN ('EVENT','QUERY') AND (initial_target_until IS NULL OR initial_target_until > window_start)` | 순번·시간대·경로의 범위 | F-FOP-09 1단계 |
| INDEX | `ix_aplan_window` | `(center_id, window_end)` | 끝난 계획 찾기(보존 정리) | 6장 |

재고 기준이 유효한지는 `center_state.current_ai_plan_id`가 가리키는 행의 `window_start <= 지금 < window_end`로 봅니다. 끝났으면 예측 미수신입니다(F-FOP-09 E5).

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `source` | EVENT | EV-PRD-02로 받음 | F-FOP-09 1단계 |
| `source` | QUERY | Prediction F-PRD-06 계획 최신 상태 제공으로 받음 | F-FOP-09 E5 |

### 3.11 station_stock_basis

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `center_id` | varchar(40) | N | 없음 | 센터 번호 | F-FOP-09 |
| `ai_plan_id` | varchar(80) | N | 없음 | AI 계획 번호 | F-FOP-09 |
| `station_id` | varchar(40) | N | 없음 | 대여소 번호 | F-FOP-03·06·09 |
| `min_qty` | integer | N | 없음 | 최소 수량(대) | F-FOP-03·06·09 |
| `target_qty` | integer | N | 없음 | 적정 수량(대) | F-FOP-03·06·09 |
| `max_qty` | integer | N | 없음 | 최대 수량(대) | F-FOP-03·06·09 |
| `is_policy_applied` | boolean | N | 없음 | AI가 이 대여소에 정책을 적용하는지. false면 `정책 미적용`이라 처음부터 기존 규칙 | F-FOP-09 |
| `recommended_qty` | integer | Y | 없음 | AI 권장 수량(대). 2시간 계획의 참고값. 조회(API-PRD-07)로 복구한 계획은 NULL(D-FOP-31) | F-FOP-03·09 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_station_stock_basis` | `center_id, ai_plan_id, station_id` | 계획 안에서 대여소는 한 행. 목록에 두 번 든 대여소는 받지 않음 | F-FOP-09 1단계 |
| FK | `fk_station_stock_basis_ai_plan` | `(center_id, ai_plan_id) → ai_plan(center_id, ai_plan_id) ON DELETE CASCADE` | 대여소별 기준 | D-FOP-03 |
| FK | `fk_station_stock_basis_station_copy` | `station_id → station_copy(station_id)` | 재고 기준 | F-FOP-09 1단계 |
| CHECK | `ck_basis_range` | `0 <= min_qty AND min_qty <= target_qty AND target_qty <= max_qty AND (recommended_qty IS NULL OR recommended_qty >= 0)` | `0 ≤ 최소 ≤ 적정 ≤ 최대` | R-FOP-04 |
| INDEX | `ix_basis_station` | `(station_id)` | 대여소의 기준 조회 | F-FOP-03·06 |

`최대 ≤ 수용량`은 다른 테이블의 값이라 받을 때 `station_copy.rack_count`와 비교하고, 어긋난 대여소는 넣지 않습니다. 그 대여소는 재고 기준이 없는 것으로 판단합니다.

### 3.12 truck_target

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `station_id` | varchar(40) | N | 없음 | 대여소 번호 | F-FOP-03·06·09 |
| `center_id` | varchar(40) | N | 없음 | 이 목표를 받은 센터 | F-FOP-09 |
| `ai_plan_id` | varchar(80) | N | 없음 | 이 목표가 속한 AI 계획 번호 | F-FOP-09 |
| `policy_seq` | bigint | N | 없음 | 정책 순번. 더 큰 값만 반영 | F-FOP-09 |
| `policy_id` | varchar(80) | N | 없음 | 정책 번호 | F-FOP-09 |
| `direction` | varchar(8) | N | 없음 | 트럭 방향 | F-FOP-03·06·09 |
| `target_stock` | integer | Y | 없음 | 트럭 목표 재고(대). 방향이 `없음`이면 NULL | F-FOP-03·06·09 |
| `valid_from` | timestamptz | N | 없음 | 유효 구간의 시작(포함). prediction이 그 회차의 결과를 저장한 시각(Prediction D-PRD-19) | F-FOP-09 |
| `valid_until` | timestamptz | N | 없음 | 유효 구간의 끝(제외). 다음 10분 경계 | F-FOP-09 |
| `source` | varchar(8) | N | 없음 | 받은 경로 | F-FOP-09 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_truck_target` | `station_id` | 대여소당 최신 목표 한 행 | D-FOP-12 |
| FK | `fk_truck_target_station_copy` | `station_id → station_copy(station_id)` | 트럭 목표 | D-FOP-12 |
| CHECK | `ck_ttarget_direction` | `direction IN ('DEPLOY','COLLECT','NONE') AND (direction = 'NONE') = (target_stock IS NULL) AND (target_stock IS NULL OR target_stock >= 0)` | `없음`이 아니면 목표 재고가 있음 | R-FOP-04 |
| CHECK | `ck_ttarget_range` | `policy_seq > 0 AND valid_from < valid_until AND source IN ('PLAN','TARGET','QUERY')` | 순번·유효 구간·경로의 범위 | F-FOP-09 1단계 |
| INDEX | `ix_ttarget_center` | `(center_id, policy_seq)` | 센터의 이번 회차 목표 | F-FOP-09 3단계 |

`INSERT … ON CONFLICT (station_id) DO UPDATE … WHERE truck_target.policy_seq < EXCLUDED.policy_seq`로 바꿉니다. 이번 목록에 없는 대여소의 행은 지우지 않고 둡니다. 그 행은 `policy_seq`가 센터의 `last_policy_seq`보다 작거나 `valid_until`이 지나 '목표 누락'으로 읽히고 기존 규칙 대상이 됩니다. 누락을 `NONE`으로 바꿔 넣지 않습니다(F-FOP-09 1단계).

유효한 목표의 조건은 `ai_plan_id = center_state.current_ai_plan_id AND valid_from <= 지금 < valid_until`입니다. 배치는 `최소~적정`, 수거는 `적정~최대` 안인지를 받을 때 `station_stock_basis`와 비교하고 어긋나면 넣지 않습니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `direction` | DEPLOY | 배치 | R-FOP-04 |
| `direction` | COLLECT | 수거 | R-FOP-04 |
| `direction` | NONE | 없음 | R-FOP-04 |
| `source` | PLAN | EV-PRD-02의 초기 트럭 목표 | F-FOP-09 |
| `source` | TARGET | EV-PRD-03 | F-FOP-09 |
| `source` | QUERY | Prediction F-PRD-06 계획 최신 상태 제공 | F-FOP-09 E5 |

### 3.13 judgment_round

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `center_id` | varchar(40) | N | 없음 | 센터 번호 | F-FOP-09 |
| `round_at` | timestamptz | N | 없음 | 회차. 10분 경계 시각 | F-FOP-09 |
| `trigger_type` | varchar(16) | N | 없음 | 이 회차를 시작한 계기 | F-FOP-09 |
| `ai_plan_id` | varchar(80) | Y | 없음 | 판단에 쓴 AI 계획 번호 | F-FOP-09 |
| `policy_id` | varchar(80) | Y | 없음 | 판단에 쓴 정책 번호 | F-FOP-09 |
| `policy_seq` | bigint | Y | 없음 | 판단에 쓴 정책 순번 | F-FOP-09 |
| `result` | varchar(16) | Y | 없음 | 센터의 판단 결과. 진행 중이면 NULL | F-FOP-03·09 |
| `reason` | varchar(30) | Y | 없음 | 기존 규칙·보류·실패의 사유 코드 | F-FOP-03·09 |
| `ai_station_count` | integer | N | 0 | AI 목표를 적용한 대여소 수 | F-FOP-03·09 |
| `legacy_station_count` | integer | N | 0 | 기존 규칙으로 판단한 대여소 수 | F-FOP-03·09 |
| `hold_station_count` | integer | N | 0 | 보류한 대여소 수 | F-FOP-03·09 |
| `unassigned_qty` | integer | N | 0 | 배정 불가·적재 제약으로 미배정된 수량(대) | F-FOP-03·09 |
| `plan_version` | bigint | Y | 없음 | 이 회차가 확정한 계획 버전 | F-FOP-09·13 |
| `started_at` | timestamptz | N | 없음 | 시작 시각 | F-FOP-09 |
| `finished_at` | timestamptz | Y | 없음 | 끝난 시각 | F-FOP-09 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_judgment_round` | `center_id, round_at` | 같은 센터·같은 회차는 먼저 넣은 쪽만 진행. pod 2개와 이벤트 재전달에도 한 번 | D-FOP-13, F-FOP-09 E6 |
| FK | `fk_judgment_round_center_copy` | `center_id → center_copy(center_id)` | 판단 회차 | D-FOP-13 |
| CHECK | `ck_round_result` | `trigger_type IN ('PLAN_EVENT','TARGET_EVENT','DEADLINE') AND (result IS NULL OR result IN ('AI_TARGET','LEGACY_RULE','HOLD','FAILED')) AND (result IS NULL) = (finished_at IS NULL)` | 허용된 값. 끝난 회차에만 결과가 있음 | 0.2 |
| CHECK | `ck_round_reason` | `result IS NULL OR result = 'AI_TARGET' OR reason IS NOT NULL` | 기존 규칙·보류·실패에는 사유가 있음 | F-FOP-09 5단계 |
| CHECK | `ck_round_count` | `ai_station_count >= 0 AND legacy_station_count >= 0 AND hold_station_count >= 0 AND unassigned_qty >= 0` | 수의 범위 | 0.2 |

`INSERT … ON CONFLICT (center_id, round_at) DO NOTHING`이 1행인 쪽만 판단을 진행합니다. EV-PRD-03 처리와 수신 마감 스케줄이 같은 회차를 함께 잡아도, 스케줄이 두 pod에서 돌아도 한 번입니다. 스케줄은 ShedLock으로 한 pod만 실행하고, 이 조건은 잠금이 풀린 뒤 다시 돌 때를 위해 둡니다.

넣은 pod가 도중에 멈춘 회차는 `result`가 빈 채로 남습니다. 다시 돌리지 않고 다음 회차가 전체 목록으로 판단합니다(D-FOP-13). 세션 시작·작업 완료 같은 계기의 재계산은 회차가 아니므로 이 테이블에 넣지 않고 `center_state`의 재계산 요청으로 처리합니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `trigger_type` | PLAN_EVENT | EV-PRD-02 수신 | F-FOP-09 |
| `trigger_type` | TARGET_EVENT | EV-PRD-03 수신 | F-FOP-09 |
| `trigger_type` | DEADLINE | 수신 마감 스케줄(10분 경계 + 2분(안)) | F-FOP-09 E4 |
| `result` | AI_TARGET | AI 목표 적용 | 0.2 |
| `result` | LEGACY_RULE | 기존 규칙 | 0.2 |
| `result` | HOLD | 보류(예측 미수신) | 0.2 |
| `result` | FAILED | 실패(조회·계산 실패, 계획 버전 충돌) | F-FOP-09 E3 |
| `reason` | TARGET_LATE / TARGET_INVALID / POLICY_UNAPPLIED | 기존 규칙의 사유: 수신 마감까지 목표 없음 / 목표가 무효 / 모든 대여소가 정책 미적용 | F-FOP-09 E4·E7 |
| `reason` | BASIS_MISSING / DEPARTURE_TIME_MISSING | 보류의 사유: 재고 기준 없음·만료 / 재배치 출발 시간 미설정 | F-FOP-09 E5·E8 |
| `reason` | NO_DRIVER / RENTAL_FAILED / REPORT_FAILED / SOLVER_FAILED / VERSION_CONFLICT | 실패·미편성의 사유 | F-FOP-09 E2·E3 |

### 3.14 station_status

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `station_id` | varchar(40) | N | 없음 | 대여소 번호 | F-FOP-03·06·09 |
| `available_count` | integer | N | 없음 | 대여 가능 자전거 수(정상 재고). Rent F-RNT-31 현장 현황 조회의 값 | F-FOP-03·06·09 |
| `stock_as_of` | timestamptz | N | 없음 | rental이 준 기준 시각. 더 늦은 값만 반영 | F-FOP-03·06·09 |
| `applied_rule` | varchar(16) | Y | 없음 | 마지막 판단에서 이 대여소에 쓴 규칙. 판단 전이면 NULL | F-FOP-03·06·09 |
| `rule_reason` | varchar(30) | Y | 없음 | 기존 규칙·보류의 사유 코드 | F-FOP-03·09 |
| `judged_round_at` | timestamptz | Y | 없음 | 그 판단의 회차 | F-FOP-03·09 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_station_status` | `station_id` | 대여소당 한 행. 이력은 두지 않음 | D-FOP-22 |
| FK | `fk_station_status_station_copy` | `station_id → station_copy(station_id)` | 현장 현황 | D-FOP-22 |
| CHECK | `ck_sstat_rule` | `available_count >= 0 AND (applied_rule IS NULL OR applied_rule IN ('AI_TARGET','LEGACY_RULE','HOLD')) AND (applied_rule IS NULL) = (judged_round_at IS NULL)` | 허용된 값. 판단한 대여소에만 회차가 있음 | 0.2 |
| CHECK | `ck_sstat_reason` | `applied_rule IS NULL OR applied_rule = 'AI_TARGET' OR rule_reason IS NOT NULL` | 기존 규칙·보류에는 사유가 있음 | F-FOP-09 3단계 |

`… ON CONFLICT (station_id) DO UPDATE … WHERE station_status.stock_as_of < EXCLUDED.stock_as_of`로 바꿉니다. 화면(F-FOP-03·06)은 이 값을 읽고 rental을 따로 부르지 않습니다(D-FOP-22). 스캔할 때의 실제 상태는 rental이 다시 확인합니다(Rent F-RNT-31).

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `applied_rule` | AI_TARGET | AI 목표 | 0.2 |
| `applied_rule` | LEGACY_RULE | 기존 규칙 | 0.2 |
| `applied_rule` | HOLD | 보류 | 0.2 |
| `rule_reason` | TARGET_MISSING / TARGET_EXPIRED / TARGET_INVALID / POLICY_UNAPPLIED | 기존 규칙의 사유: 목표 누락 / 만료 / 무효 / 정책 미적용 | R-FOP-04 판단표 |
| `rule_reason` | BASIS_MISSING / BASIS_EXPIRED | 보류의 사유: 재고 기준 미수신 / 만료 | R-FOP-04 판단표 |

### 3.15 recovery_target

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `bike_no` | varchar(10) | N | 없음 | 자전거 식별번호 | F-FOP-03·06·09 |
| `location_type` | varchar(8) | N | 없음 | 대여소에 있는지 대여소 밖인지 | F-FOP-03·09 |
| `station_id` | varchar(40) | Y | 없음 | 거치된 대여소(자동 분실이면 분실 전 대여소) | F-FOP-03·09 |
| `reason` | varchar(30) | N | 없음 | rental이 준 회수 사유 코드 | F-FOP-03·09 |
| `last_latitude` | numeric(10,7) | Y | 없음 | 대여소 밖 대상의 마지막 위치 위도 | F-FOP-03·06 |
| `last_longitude` | numeric(10,7) | Y | 없음 | 대여소 밖 대상의 마지막 위치 경도 | F-FOP-03·06 |
| `location_checked_at` | timestamptz | Y | 없음 | 마지막 위치를 확인한 시각 | F-FOP-03·06 |
| `report_id` | varchar(40) | Y | 없음 | Report F-RPT-06이 준 `회수 필요` 신고의 번호. 자전거 식별번호로 맞댄 한 건. 같은 자전거에 `회수 필요` 신고가 여러 건이면 `receivedAt`이 가장 늦은 신고 1건을 연결한다 | F-FOP-03·08·09 |
| `report_summary` | varchar(300) | Y | 없음 | 신고 내용 요약 | F-FOP-03·06 |
| `snapshot_at` | timestamptz | N | 없음 | 이 값을 받은 현장 현황의 기준 시각 | F-FOP-03·09 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_recovery_target` | `bike_no` | 자전거당 한 행. rental 목록과 report 목록을 자전거 식별번호로 합쳐 중복을 없앰 | D-FOP-06 |
| CHECK | `ck_rtarget_place` | `bike_no ~ '^[0-9]{3}-[0-9]{6}$' AND location_type IN ('STATION','OUTSIDE') AND ((location_type = 'STATION' AND station_id IS NOT NULL) OR (location_type = 'OUTSIDE' AND station_id IS NULL AND last_latitude IS NOT NULL AND last_longitude IS NOT NULL AND location_checked_at IS NOT NULL))` | 대여소 대상에는 대여소가, 대여소 밖 대상에는 위치와 확인 시각이 있음 | D-FOP-08 |
| CHECK | `ck_rtarget_coord` | `(last_latitude IS NULL) = (last_longitude IS NULL) AND (last_latitude IS NULL OR (last_latitude BETWEEN -90 AND 90 AND last_longitude BETWEEN -180 AND 180))` | 좌표는 함께 있고 범위 안 | 규격 7.1 |
| INDEX | `ix_rtarget_station` | `(station_id)` | 대여소별 회수 대상(고장 재고 표시, 후보 편성) | F-FOP-03·09 |

판단마다 통째로 바꿉니다. 받은 목록을 넣고(`ON CONFLICT (bike_no) DO UPDATE … WHERE recovery_target.snapshot_at < EXCLUDED.snapshot_at`) `snapshot_at`이 이번 기준 시각보다 이른 행을 지웁니다. rental 조회나 report 조회가 실패한 회차에는 바꾸지 않고 기존 값을 둡니다(F-FOP-09 E3). 신호 끊김·장기 미회수 Y는 rental이 목록에서 빼고 주므로 여기에 없습니다(Rent F-RNT-31).

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `location_type` | STATION | 대여소에 거치됨. 자동 노선 후보 | R-FOP-04 |
| `location_type` | OUTSIDE | 대여소 밖. 관리자 수동 배정에만 씀 | D-FOP-08 |

### 3.16 visit

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `visit_id` | varchar(40) | N | 없음 | 방문 번호. field-ops가 발급. EV-FOP-01의 메시지 키 | F-FOP-03·06~09 |
| `driver_id` | varchar(40) | N | 없음 | 배송기사 번호 | F-FOP-03·06~09 |
| `session_id` | varchar(40) | N | 없음 | 이 방문이 속한 업무 세션 | F-FOP-05~09 |
| `center_id` | varchar(40) | N | 없음 | 편성한 센터 | F-FOP-03·09·13 |
| `place_type` | varchar(8) | N | 없음 | 방문지 종류 | F-FOP-03·06~09 |
| `station_id` | varchar(40) | Y | 없음 | 방문할 대여소. 센터·대여소 밖이면 NULL | F-FOP-03·06~09·13 |
| `target_latitude` | numeric(10,7) | Y | 없음 | 대여소 밖 방문의 위치 위도. 배정할 때의 마지막 위치 | F-FOP-03·06·08 |
| `target_longitude` | numeric(10,7) | Y | 없음 | 대여소 밖 방문의 위치 경도 | F-FOP-03·06·08 |
| `location_checked_at` | timestamptz | Y | 없음 | 그 위치를 확인한 시각 | F-FOP-03·06 |
| `visit_seq` | integer | N | 없음 | 기사 노선 안의 방문 순서 | F-FOP-03·06·09 |
| `status` | varchar(16) | N | 'PLANNED' | 방문 상태 | F-FOP-03·05~10·13 |
| `origin` | varchar(8) | N | 없음 | 자동 편성인지 관리자 수동 배정인지 | F-FOP-03·06·09 |
| `is_arrival_protected` | boolean | N | false | 도착 임박 보호(목적지 반경 500m(안) 안). 마지막 편성에서 정한 값 | F-FOP-09·13 |
| `eta_at` | timestamptz | Y | 없음 | 도착 예정 시각. 기준 시작 시각(세션의 `scheduled_departure_at` 이전이고 현 세션에 `작업 중`·`완료` 방문이 없으면 `scheduled_departure_at`, 그 외에는 현재 시각)에 직선 거리 × 1.3과 트럭 이동 속도, 앞 방문 순서, 진행 중인 작업의 잔여 시간, 앞 방문지의 상하차 시간을 더해 계산(D-FOP-27·37). 계산할 수 없으면 NULL | F-FOP-09·13 |
| `plan_version` | bigint | N | 없음 | 이 방문을 마지막으로 편성한 계획 버전 | F-FOP-06·09 |
| `started_at` | timestamptz | Y | 없음 | 첫 QR이 성공해 `작업 중`이 된 시각 | F-FOP-07·08 |
| `closed_at` | timestamptz | Y | 없음 | 완료·건너뜀·취소 시각. 완료면 EV-FOP-01의 완료 시각 | F-FOP-04·06~10 |
| `close_reason` | varchar(30) | Y | 없음 | 취소·건너뜀·QR 없는 완료·운영 종료 마감 완료의 사유 코드 | F-FOP-03·06~10 |
| `skip_note` | varchar(200) | Y | 없음 | 기사가 적은 건너뛰기 사유 | F-FOP-06 |
| `collected_qty` | integer | N | 0 | 이 방문에서 확정한 정상 회수 대수. EV-FOP-01의 정상 수거 확정 대수(D-FOP-25) | F-FOP-04·07 |
| `deployed_qty` | integer | N | 0 | 이 방문에서 확정한 정상 배치 대수(센터에서 실어 온 것 포함, 미배치 최초 거치 제외) | F-FOP-04·07 |
| `is_relocation_counted` | boolean | N | false | 완료 재배치 1건으로 세는 방문. EV-FOP-01을 보낸 방문 | F-FOP-04·07 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_visit` | `visit_id` | 방문당 한 행 | D-FOP-05 |
| FK | `fk_visit_driver` | `driver_id → driver(driver_id)` | 기사 노선 | R-FOP-03 |
| FK | `fk_visit_driver_session` | `session_id → driver_session(session_id)` | 세션의 방문 | F-FOP-05 |
| FK | `fk_visit_station_copy` | `station_id → station_copy(station_id)` | 방문지 | R-FOP-04 |
| UNIQUE | `uq_visit_working` | `(driver_id) WHERE status = 'WORKING'` | 기사당 `작업 중` 방문 하나. 앞 대여소를 완료하지 않으면 다음 대여소의 첫 스캔이 걸림 | R-FOP-05, S1 E2 |
| UNIQUE | `uq_visit_open_station` | `(driver_id, station_id) WHERE status IN ('PLANNED','WORKING')` | 기사의 같은 대여소 미완료 방문은 하나. 정상 작업과 고장 회수를 한 방문에 묶음 | R-FOP-04 |
| CHECK | `ck_visit_status` | `status IN ('PLANNED','WORKING','DONE','SKIPPED','CANCELED') AND origin IN ('AUTO','MANUAL') AND visit_seq >= 0 AND plan_version >= 0` | 허용된 값만 저장 | 0.3 |
| CHECK | `ck_visit_place` | `place_type IN ('STATION','CENTER','OUTSIDE') AND (place_type = 'STATION') = (station_id IS NOT NULL) AND (place_type = 'OUTSIDE') = (target_latitude IS NOT NULL) AND (target_latitude IS NULL) = (target_longitude IS NULL) AND (target_latitude IS NULL) = (location_checked_at IS NULL) AND (place_type <> 'OUTSIDE' OR origin = 'MANUAL')` | 대여소 방문에는 대여소가, 대여소 밖 방문에는 위치와 확인 시각이 있음. 대여소 밖 방문은 수동 배정만 | D-FOP-08 |
| CHECK | `ck_visit_time` | `(status IN ('PLANNED','WORKING')) = (closed_at IS NULL) AND (status <> 'WORKING' OR started_at IS NOT NULL) AND (status NOT IN ('SKIPPED','CANCELED') OR close_reason IS NOT NULL) AND (status <> 'PLANNED' OR started_at IS NULL)` | 끝난 방문에만 종료 시각이 있고, 작업 중에는 시작 시각이 있음 | 0.3 |
| CHECK | `ck_visit_count` | `collected_qty >= 0 AND deployed_qty >= 0 AND (NOT is_relocation_counted OR (status = 'DONE' AND place_type = 'STATION' AND collected_qty + deployed_qty >= 1))` | 완료 재배치는 정상 회수·배치 확정이 1건 이상인 대여소 방문 완료만 | R-FOP-06, D-FOP-05 |
| INDEX | `ix_visit_route` | `(driver_id, visit_seq) WHERE status IN ('PLANNED','WORKING')` | 기사의 노선(버스 노선도) | F-FOP-06·09 |
| INDEX | `ix_visit_station_open` | `(station_id) WHERE status IN ('PLANNED','WORKING')` | 대여소의 미완료 방문(작업 중 여부, 권역 변경 때 이관 대기) | F-FOP-01·09·13 |
| INDEX | `ix_visit_center` | `(center_id, status)` | 센터의 방문 현황과 잔여 작업 수 | F-FOP-03·10 |
| INDEX | `ix_visit_relocation` | `(closed_at) WHERE is_relocation_counted` | 날짜별 완료 재배치 건수 조회 | F-FOP-04 |
| INDEX | `ix_visit_driver_closed` | `(driver_id, closed_at)` | 기사별 이력과 업무 통계 | F-FOP-04·06 |

**상태 전이는 조건을 건 갱신으로만 합니다.**
- 첫 스캔 확정: `UPDATE visit SET status = 'WORKING', started_at = ? WHERE visit_id = ? AND status = 'PLANNED'`. rental이 이미 자전거를 옮긴 뒤 방문이 취소돼 있지 않도록, 선저장과 취소는 방문 행 잠금으로 줄을 세웁니다(D-FOP-35).
  - 스캔 선저장: `SELECT status FROM visit WHERE visit_id = ? FOR UPDATE`로 `PLANNED`·`WORKING`인지 보고 같은 트랜잭션에서 `scan`을 `PROCESSING`으로 넣습니다. 취소가 먼저였으면 스캔을 거절합니다(S1 E2).
  - 취소: 먼저 방문 행을 `FOR UPDATE`로 잡고, 이어지는 별도 문장에서 `UPDATE visit SET status = 'CANCELED' … WHERE visit_id = ? AND status = 'PLANNED' AND NOT EXISTS (SELECT 1 FROM scan WHERE scan.visit_id = visit.visit_id AND scan.status = 'PROCESSING')`를 실행합니다. 한 문장으로 합치면 잠금을 기다리는 동안 들어온 스캔을 보지 못합니다. 0행이면 이번에는 취소하지 않고 다음 판단에서 다시 봅니다. 건너뛰기와 수동 재배정도 같은 조건이고, 0행이면 `FOP_SCAN_PENDING`으로 거절합니다
- 대여소 작업 완료: `… SET status = 'DONE', closed_at = ?, is_relocation_counted = (collected_qty + deployed_qty >= 1 AND place_type = 'STATION') WHERE visit_id = ? AND status = 'WORKING'`이 1행일 때만 같은 트랜잭션에서 EV-FOP-01을 아웃박스에 넣습니다. 완료 버튼이 두 번 눌려도 한 건입니다. 그 방문의 `처리 중` 스캔이 남아 있으면 완료하지 않습니다(F-FOP-07 E3).
- 건너뛰기: `… SET status = 'SKIPPED' … WHERE visit_id = ? AND driver_id = :본인 AND status = 'PLANNED'`(F-FOP-06 E1).

`collected_qty`와 `deployed_qty`는 스캔을 확정하는 트랜잭션에서 올립니다. 미배치 최초 거치, 고장·신고 회수, 센터 상·하차는 올리지 않습니다(R-FOP-06). `is_relocation_counted`가 참인 방문은 완료 시 `EV-FOP-01` 발행과 `F-FOP-04` 완료 재배치 건수 집계에 씁니다.

방문 순서(`visit_seq`)에는 유일 제약을 두지 않습니다. 순서를 통째로 다시 매길 때 중간 상태가 겹치기 때문이고, 편성은 계획 버전으로 한 번에 하나만 바뀝니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `status` | PLANNED | 예정 작업 | 0.3 |
| `status` | WORKING | 작업 중 | 0.3 |
| `status` | DONE | 완료 | 0.3 |
| `status` | SKIPPED | 건너뜀 | 0.3 |
| `status` | CANCELED | 취소 | 0.3 |
| `place_type` | STATION | 대여소 | R-FOP-04 |
| `place_type` | CENTER | 소속 센터(상·하차, 중간 하차) | R-FOP-04 |
| `place_type` | OUTSIDE | 대여소 밖 수동 회수 위치. 끝나지 않은 방문이 있는 업무 중 기사는 운행 현황의 수동 회수 중 차량으로 셈 | D-FOP-08·26 |
| `close_reason` | NOT_NEEDED / STATION_CLOSED / SESSION_ENDED / TENANT_ENDED / REGION_CHANGED / ADMIN | 취소 사유: 작업 불필요 / 대여소 일시 중지·폐쇄 거절 / 업무 종료 / 지자체 운영 종료(미완료 `예정 작업`만) / 권역 변경 / 관리자 수동 재배정 | 0.3, D-FOP-04·16·29 |
| `close_reason` | TENANT_ENDED (완료) | 운영 종료 적용 확정 때 `작업 중`이던 방문을 시스템이 완료로 닫음. 취소하지 않음 | D-FOP-29 |
| `close_reason` | DRIVER_SKIP | 건너뜀 | F-FOP-06 |
| `close_reason` | ALL_NOT_FOUND / MANUAL_RECOVERED | QR 없는 완료: 전량 미발견 / 수동 회수 확정 | 0.3 |

### 3.17 visit_task

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `task_id` | varchar(40) | N | 없음 | 작업 번호. field-ops가 발급. 기사가 바뀌어도 같은 번호. rental 호출의 작업 번호, EV-FOP-03의 작업 번호 | F-FOP-03·06~09 |
| `center_id` | varchar(40) | N | 없음 | 센터 번호 | F-FOP-03·09 |
| `station_id` | varchar(40) | Y | 없음 | 작업할 대여소. 센터 하차와 대여소 밖 회수는 NULL | F-FOP-03·06~09·13 |
| `work_type` | varchar(16) | N | 없음 | 작업 유형 | F-FOP-03·06~09·13 |
| `visit_id` | varchar(40) | Y | 없음 | 지금 배정된 방문. 기사에게 배정하지 못했으면 NULL(미배정) | F-FOP-03·06~09 |
| `status` | varchar(16) | N | 'OPEN' | 작업 상태 | F-FOP-03·06~10 |
| `assigned_qty` | integer | N | 없음 | 권장 수량이자 배정 예정 수량(대). 회수는 대상 자전거 수, 센터 하차는 편성할 때의 고장 적재량 | F-FOP-03·06·09·13 |
| `done_qty` | integer | N | 0 | 확정한 수량(대) | F-FOP-07·08·09·13 |
| `priority` | smallint | N | 없음 | 우선 배정 순위. 1 완전 고갈·포화, 2 고장·신고 회수, 3 일반 재배치 | F-FOP-09 |
| `applied_rule` | varchar(16) | Y | 없음 | 수량을 정한 규칙. 정상 수거·배치에만 | F-FOP-03·09 |
| `origin` | varchar(8) | N | 없음 | 자동 편성인지 관리자 수동 배정인지 | F-FOP-03·09 |
| `assign_seq` | bigint | N | 0 | 배정 변경 순서. 배정·해제·목적지·수량이 바뀔 때마다 1 올림. 계획 버전과 따로 셈 | F-FOP-03·09 |
| `unassigned_reason` | varchar(30) | Y | 없음 | 미배정 사유 코드 | F-FOP-03·09 |
| `closed_at` | timestamptz | Y | 없음 | 완료·취소 시각 | F-FOP-07~10 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_visit_task` | `task_id` | 작업당 한 행 | D-FOP-18 |
| FK | `fk_visit_task_visit` | `visit_id → visit(visit_id)` | 세부 작업 | R-FOP-04 |
| FK | `fk_visit_task_station_copy` | `station_id → station_copy(station_id)` | 대여소 작업 | R-FOP-04 |
| CHECK | `ck_task_type` | `work_type IN ('NORMAL_COLLECT','NORMAL_DEPLOY','BROKEN_RECOVER','CENTER_UNLOAD') AND status IN ('OPEN','DONE','CANCELED') AND origin IN ('AUTO','MANUAL') AND priority BETWEEN 1 AND 3` | 허용된 값만 저장 | 0.2, F-FOP-09 |
| CHECK | `ck_task_qty` | `assigned_qty >= 0 AND done_qty >= 0 AND assign_seq >= 0` | 수량과 순서의 범위. 권장 수량은 강제하지 않으므로 확정 수량이 넘을 수 있음 | R-FOP-05 |
| CHECK | `ck_task_place` | `(work_type IN ('NORMAL_COLLECT','NORMAL_DEPLOY') AND station_id IS NOT NULL) OR (work_type = 'CENTER_UNLOAD' AND station_id IS NULL) OR work_type = 'BROKEN_RECOVER'` | 정상 작업은 대여소에서만, 센터 하차는 대여소 없이 | R-FOP-04 |
| CHECK | `ck_task_rule` | `(applied_rule IS NULL OR applied_rule IN ('AI_TARGET','LEGACY_RULE')) AND (applied_rule IS NULL OR work_type IN ('NORMAL_COLLECT','NORMAL_DEPLOY'))` | 규칙은 정상 작업에만 남김 | D-FOP-12 |
| CHECK | `ck_task_closed` | `(status = 'OPEN') = (closed_at IS NULL) AND (status <> 'DONE' OR visit_id IS NOT NULL) AND (unassigned_reason IS NULL OR visit_id IS NULL)` | 끝난 작업에만 종료 시각이 있음. 완료는 배정된 작업만. 미배정 사유는 미배정일 때만 | 0.2 |
| INDEX | `ix_task_visit` | `(visit_id)` | 방문의 세부 작업 | F-FOP-06~08 |
| INDEX | `ix_task_station_open` | `(station_id, work_type) WHERE status = 'OPEN'` | 같은 방향의 미완료 배정량 `P`와 운행 현황의 잔량 | R-FOP-04, F-FOP-13 |
| INDEX | `ix_task_unassigned` | `(center_id) WHERE status = 'OPEN' AND visit_id IS NULL` | 센터의 미배정 업무 | F-FOP-03 |

**배정 예정 수량.** 따로 합계 행을 두지 않습니다. 같은 방향의 미완료 배정량 `P`는 `SUM(assigned_qty - done_qty) … WHERE station_id = ? AND work_type = ? AND status = 'OPEN' AND visit_id IS NOT NULL`입니다(음수는 0으로). 아직 기사에게 배정하지 못한 작업(`visit_id IS NULL`)은 넣지 않습니다(R-FOP-04). 여러 기사에게 나눈 분할 작업은 작업마다 한 행입니다. 편성은 계획 버전으로 한 번에 하나만 저장되므로 두 계산이 같은 필요량에 각각 배정을 더하지 못합니다.

**배정 변경 순서.** 배정·해제·목적지·수량을 바꿀 때 `UPDATE visit_task SET assign_seq = assign_seq + 1, … WHERE task_id = ? AND assign_seq = :읽은 값`을 하고, 1행일 때만 같은 트랜잭션에서 `task_assignment_change`와 EV-FOP-03을 넣습니다. 수동 재배정 요청은 화면이 읽은 순서를 함께 보내므로, 같은 요청이 두 번 와도 두 번째는 0행이라 현재 배정을 그대로 답합니다(멱등 키 없이 막음). 단, 기사 본인이 직접 방문을 건너뛰어(`API-FOP-24`) 작업을 미배정으로 푸는 경우는 본인에게 해제 알림을 보낼 필요가 없으므로 `assign_seq`만 올리고 `task_assignment_change`·EV-FOP-03을 남기지 않으며, 이후 `F-FOP-09`가 다른 기사에게 재배정할 때 `cause = 'SKIP'`으로 이력과 알림을 남깁니다.

스캔 확정은 `done_qty = done_qty + 1`만 합니다. 작업의 완료·취소는 방문을 닫는 트랜잭션에서 `… WHERE task_id = ? AND status = 'OPEN'`으로 함께 닫습니다. 건너뛴 방문의 작업은 닫지 않고 `visit_id`를 다른 기사의 방문으로 옮기거나 NULL(미배정)로 둡니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `work_type` | NORMAL_COLLECT | 정상 회수(수거) | 0.2 |
| `work_type` | NORMAL_DEPLOY | 정상 배치 | 0.2 |
| `work_type` | BROKEN_RECOVER | 고장·신고 회수. 대상은 `task_bike` | 0.2 |
| `work_type` | CENTER_UNLOAD | 소속 센터 하차 | 0.2 |
| `status` | OPEN | 진행 전·진행 중. 방문이 있으면 그 방문의 상태(예정 작업·작업 중)를 따름 | 0.3 |
| `status` | DONE | 완료 | 0.3 |
| `status` | CANCELED | 취소·해제 | 0.3 |
| `unassigned_reason` | NO_DRIVER / CAPACITY / TIME_LIMIT / COOLDOWN | 미배정 사유: 업무 중 기사 없음 / 적재 제약 / 탐색 시간 초과 / 건너뛰기 재할당 제외 | F-FOP-09 E2, OR-Tools 출력 |

### 3.18 task_bike

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `task_id` | varchar(40) | N | 없음 | 작업 번호 | F-FOP-03·06·08·09 |
| `bike_no` | varchar(10) | N | 없음 | 자전거 식별번호 | F-FOP-03·06·08·09 |
| `report_id` | varchar(40) | Y | 없음 | 연결 신고 번호. report의 값 | F-FOP-03·08 |
| `report_summary` | varchar(300) | Y | 없음 | 신고 내용 요약. 기사 앱에 표시 | F-FOP-06 |
| `status` | varchar(16) | N | 'PENDING' | 대상 자전거의 처리 상태 | F-FOP-03·06·08·09 |
| `closed_at` | timestamptz | Y | 없음 | 회수·미발견·해제 시각 | F-FOP-08·09 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_task_bike` | `task_id, bike_no` | 작업 안에서 자전거는 한 행 | D-FOP-06 |
| FK | `fk_task_bike_visit_task` | `task_id → visit_task(task_id)` | 회수 대상 | D-FOP-06 |
| UNIQUE | `uq_tbike_pending` | `(bike_no) WHERE status = 'PENDING'` | 자전거 한 대는 진행 중인 회수 작업 하나에만 듦. 자동 편성과 수동 배정, 두 기사에게 겹쳐 배정되지 않음 | F-FOP-03 A3, NF-FOP-05 |
| CHECK | `ck_tbike_status` | `bike_no ~ '^[0-9]{3}-[0-9]{6}$' AND status IN ('PENDING','RECOVERED','NOT_FOUND','RELEASED') AND (status = 'PENDING') = (closed_at IS NULL)` | 허용된 값. 끝난 대상에만 종료 시각이 있음 | F-FOP-08 |
| INDEX | `ix_tbike_bike` | `(bike_no)` | 자전거의 회수 이력 | F-FOP-03 |

회수 스캔 확정과 미발견 반영은 `UPDATE task_bike SET status = … WHERE task_id = ? AND bike_no = ? AND status = 'PENDING'`이 1행일 때만 다음 일을 합니다. 이미 회수한 자전거의 미발견 보고는 0행이라 거절됩니다(F-FOP-08 E3). 방문의 대상이 모두 미발견이고 다른 작업이 없으면 그 방문을 `ALL_NOT_FOUND`로 완료합니다(0.3).

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `status` | PENDING | 회수 전 | F-FOP-08 |
| `status` | RECOVERED | 회수 스캔 확정 | F-FOP-08 2단계 |
| `status` | NOT_FOUND | 미발견 보고가 rental에 반영됨 | F-FOP-08 A1 |
| `status` | RELEASED | 대상에서 빠짐(현장 현황에서 사라짐, 작업 취소) | F-FOP-09 |

### 3.19 task_assignment_change

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `task_id` | varchar(40) | N | 없음 | 작업 번호 | F-FOP-03·09 |
| `assign_seq` | bigint | N | 없음 | 배정 변경 순서. 같은 변경의 해제와 배정은 같은 값 | F-FOP-03·09 |
| `driver_id` | varchar(40) | N | 없음 | 이 변경을 알릴 기사 | F-FOP-03·09 |
| `change_type` | varchar(16) | N | 없음 | 기사에게 일어난 변경 | F-FOP-03·09 |
| `cause` | varchar(16) | N | 없음 | 변경 원인 | F-FOP-03·06·09 |
| `old_qty` | integer | Y | 없음 | 이전 권장 수량 | F-FOP-09 |
| `new_qty` | integer | Y | 없음 | 새 권장 수량 | F-FOP-03·09 |
| `old_station_id` | varchar(40) | Y | 없음 | 이전 목적지. 목적지 변경일 때 | F-FOP-09 |
| `new_station_id` | varchar(40) | Y | 없음 | 새 목적지 | F-FOP-03·09 |
| `plan_version` | bigint | N | 없음 | 이 변경을 저장한 계획 버전 | F-FOP-03·09 |
| `valid_until` | timestamptz | Y | 없음 | 알림의 발송 유효 시각. 긴급 회수는 배정 저장부터 10분 | F-FOP-03 |
| `operator_id` | varchar(40) | Y | 없음 | 수동 재배정한 관리자 계정 번호 | F-FOP-03 |
| `occurred_at` | timestamptz | N | 없음 | 변경 시각 | F-FOP-03·09 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_task_assignment_change` | `task_id, assign_seq, driver_id` | 작업·순서·기사별 한 행. 한 기사의 새 배정이 다른 기사의 해제를 지우지 않음 | D-FOP-18 |
| FK | `fk_task_assignment_change_visit_task` | `task_id → visit_task(task_id)` | 배정 변경 | D-FOP-18 |
| FK | `fk_task_assignment_change_driver` | `driver_id → driver(driver_id)` | 기사별 변경 | D-FOP-18 |
| CHECK | `ck_tchg_type` | `change_type IN ('ASSIGN','RELEASE','DESTINATION','QUANTITY') AND cause IN ('AUTO','ADMIN','ADMIN_URGENT','SKIP') AND assign_seq >= 1` | 허용된 값만 저장 | D-FOP-10·18 |
| CHECK | `ck_tchg_detail` | `(change_type <> 'QUANTITY' OR (old_qty IS NOT NULL AND new_qty IS NOT NULL AND old_qty <> new_qty)) AND (change_type <> 'DESTINATION' OR (old_station_id IS NOT NULL AND new_station_id IS NOT NULL)) AND (cause NOT IN ('ADMIN','ADMIN_URGENT') OR operator_id IS NOT NULL) AND (cause <> 'ADMIN_URGENT' OR valid_until IS NOT NULL)` | 수량 변경에는 이전·새 수량이, 목적지 변경에는 이전·새 목적지가, 수동 배정에는 관리자가, 긴급 회수에는 유효 시각이 있음 | D-FOP-10·18 |
| INDEX | `ix_tchg_driver` | `(driver_id, task_id, assign_seq)` | 기사별 마지막 반영 순서 | D-FOP-18 |

EV-FOP-03은 이 행 하나에 한 건입니다. 행과 아웃박스를 같은 트랜잭션에서 넣으므로 재전송은 아웃박스가 같은 이벤트를 다시 보내는 것이고 순서를 올리지 않습니다. 변경이 없으면 행도 이벤트도 만들지 않습니다(F-FOP-09 5단계). 처음 배정할 때는 알리지 않으므로 행을 만들지 않고(순서 0), 기사가 앱에서 노선을 받습니다. 미발견 보고의 관리자 참고 알림은 작업 배정 변경이 아니라 `not_found_report`에서 나갑니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `change_type` | ASSIGN | 배정 | D-FOP-18 |
| `change_type` | RELEASE | 해제 | D-FOP-18 |
| `change_type` | DESTINATION | 목적지 변경 | D-FOP-10 |
| `change_type` | QUANTITY | 권장 수량 변경(알림함만, 푸시 없음) | D-FOP-18 |
| `cause` | AUTO | 자동 판단 | F-FOP-09 |
| `cause` | ADMIN | 관리자 수동 재배정 | F-FOP-03 |
| `cause` | ADMIN_URGENT | 관리자 긴급 회수 배정(대여소 밖 수동 회수) | F-FOP-03 A3 |
| `cause` | SKIP | 기사 건너뛰기에 따른 재배정 | F-FOP-06 |

### 3.20 skip_cooldown

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `driver_id` | varchar(40) | N | 없음 | 배송기사 번호 | F-FOP-06·09 |
| `station_id` | varchar(40) | N | 없음 | 건너뛴 대여소 | F-FOP-06·09 |
| `visit_id` | varchar(40) | N | 없음 | 건너뛴 방문 번호 | F-FOP-06 |
| `expires_at` | timestamptz | N | 없음 | 재할당 제외가 끝나는 시각. 건너뛴 시각 + 30분(안) | F-FOP-06·09 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_skip_cooldown` | `driver_id, station_id` | 기사·대여소당 한 행. 다시 건너뛰면 만료 시각을 늘림 | D-FOP-04 |
| FK | `fk_skip_cooldown_driver` | `driver_id → driver(driver_id)` | 재할당 제외 | D-FOP-04 |
| FK | `fk_skip_cooldown_visit` | `visit_id → visit(visit_id)` | 건너뛴 방문 | F-FOP-06 |
| INDEX | `ix_skip_expires` | `(expires_at)` | 만료된 행 정리 | 6장 |

방문을 `SKIPPED`로 바꾸는 트랜잭션에서 `INSERT … ON CONFLICT (driver_id, station_id) DO UPDATE SET expires_at = EXCLUDED.expires_at, visit_id = EXCLUDED.visit_id`를 합니다. 편성은 `expires_at > 지금`인 행만 제약으로 씁니다.

### 3.21 intake

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `intake_id` | varchar(40) | N | 없음 | 입고 번호. field-ops가 rental 요청 전에 발급(UUIDv7). rental 입고 요청, EV-FOP-02, bike의 정비 작업이 같은 값을 씀. 증빙 참조를 겸함(D-FOP-20) | F-FOP-03·08·10·11 |
| `bike_no` | varchar(10) | N | 없음 | 자전거 식별번호 | F-FOP-03·08·10 |
| `center_id` | varchar(40) | N | 없음 | 입고한 정비센터 | F-FOP-03·08·10 |
| `source` | varchar(16) | N | 없음 | 입고 경로 | F-FOP-03·08·10 |
| `status` | varchar(16) | N | 'PROCESSING' | 입고 상태 | F-FOP-03·08·10·11 |
| `driver_id` | varchar(40) | Y | 없음 | 하차한 기사. 관리자 오프라인 입고는 NULL | F-FOP-08·10 |
| `operator_id` | varchar(40) | Y | 없음 | 증빙을 확인한 관리자 계정 번호(지자체 관리자 또는 중앙 MASTER) | F-FOP-03·10 |
| `request_key` | varchar(80) | Y | 없음 | 관리자 오프라인 입고 요청의 요청 고유값 | F-FOP-03 |
| `evidence_memo` | varchar(300) | Y | 없음 | 증빙 메모 | F-FOP-03·10 |
| `pickup_step` | varchar(16) | N | 'NONE' | 오프라인 입고의 앞 단계(`미회수 → 운송 중`) 진행 | F-FOP-03 |
| `pickup_request_id` | varchar(40) | Y | 없음 | 앞 단계 요청의 작업 번호(단계별 요청 키). field-ops가 발급 | F-FOP-03 |
| `completed_at` | timestamptz | Y | 없음 | 입고 시각. EV-FOP-02의 completed_at | F-FOP-03·08·10 |
| `fail_code` | varchar(30) | Y | 없음 | rental이 준 미반영 사유 코드 | F-FOP-03·08 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_intake` | `intake_id` | 입고당 한 행. 받는 쪽(bike·report)의 중복 기준 | D-FOP-17 |
| FK | `fk_intake_center_copy` | `center_id → center_copy(center_id)` | 입고 센터 | D-FOP-06 |
| UNIQUE | `uq_intake_processing` | `(bike_no) WHERE status = 'PROCESSING'` | 자전거당 진행 중 입고 하나. 기사 하차와 관리자 오프라인 입고가 겹치지 않음 | NF-FOP-05 |
| UNIQUE | `uq_intake_request` | `(operator_id, request_key) WHERE request_key IS NOT NULL` | 같은 관리자 요청을 다시 보내도 입고 번호를 새로 만들지 않음 | F-FOP-03 E3 |
| CHECK | `ck_intake_status` | `bike_no ~ '^[0-9]{3}-[0-9]{6}$' AND source IN ('DRIVER_UNLOAD','DIRECT','OFFLINE','CLOSURE') AND status IN ('PROCESSING','CONFIRMED','FAILED') AND (status = 'CONFIRMED') = (completed_at IS NOT NULL) AND (status = 'FAILED') = (fail_code IS NOT NULL)` | 허용된 값. 확정에만 입고 시각이, 실패에만 사유가 있음 | D-FOP-06 |
| CHECK | `ck_intake_source` | `(source IN ('DRIVER_UNLOAD','DIRECT') AND driver_id IS NOT NULL AND operator_id IS NULL) OR (source IN ('OFFLINE','CLOSURE') AND operator_id IS NOT NULL AND evidence_memo IS NOT NULL)` | 기사 입고에는 기사가, 관리자·인계 입고에는 확인자와 증빙이 있음 | D-FOP-09·20 |
| CHECK | `ck_intake_pickup` | `pickup_step IN ('NONE','PENDING','CONFIRMED') AND (pickup_step = 'NONE') = (pickup_request_id IS NULL) AND (pickup_step = 'NONE' OR source = 'OFFLINE') AND (source <> 'OFFLINE' OR request_key IS NOT NULL) AND (status <> 'CONFIRMED' OR pickup_step <> 'PENDING')` | 앞 단계는 오프라인 입고에만 있고, 앞 단계가 끝나야 입고를 확정 | F-FOP-03 A2 |
| INDEX | `ix_intake_bike` | `(bike_no, completed_at)` | 자전거의 입고 이력과 증빙 찾기 | D-FOP-20 |

입고 번호를 넣는 트랜잭션을 먼저 커밋한 뒤 rental을 부릅니다. 확정은 `UPDATE intake SET status = 'CONFIRMED', completed_at = ? WHERE intake_id = ? AND status = 'PROCESSING'`이 1행일 때만 같은 트랜잭션에서 EV-FOP-02 아웃박스와 아래의 적재 반영을 함께 합니다. `DRIVER_UNLOAD`는 적재량을 1 줄이고 `carried_bike`를 지웁니다. `DIRECT`는 트럭에 실은 적이 없어 바꾸지 않습니다. `OFFLINE`은 `carried_bike`에 행이 있을 때만(이미 `운송 중`이던 자전거) 그 기사의 적재량을 1 줄이고 행을 지웁니다. `CLOSURE`는 여기서 바꾸지 않고 `closure_handover`의 완료 갱신에서 한 번만 뺍니다(3.26). 즉시 응답, 재확인, 30초 자동 확인이 같은 입고를 함께 끝내려 해도 EV-FOP-02는 한 건입니다.

오프라인 입고의 두 단계는 요청 키가 다릅니다. 앞 단계는 `pickup_request_id`, 입고는 `intake_id`입니다. 응답이 없으면 끝나지 않은 단계만 같은 키로 다시 부릅니다(F-FOP-03 E3). 인계·오프라인 입고의 증빙 원본은 이 행의 `evidence_memo`와 `operator_id`이고, 기사 하차의 증빙은 `scan`의 해당 행입니다(D-FOP-20).

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `source` | DRIVER_UNLOAD | 기사 소속 센터 하차 스캔(`운송 중 → 정비 중`) | F-FOP-08 4단계 |
| `source` | DIRECT | 센터 직접 입고(`미배치 → 정비 중`, 적재 불변) | F-FOP-08 A3 |
| `source` | OFFLINE | 관리자 오프라인 입고 기록 | F-FOP-03 A2 |
| `source` | CLOSURE | 운영 종료 인계 중 고장 입고 | F-FOP-10 3단계 |
| `status` | PROCESSING | 처리 중(선저장) | D-FOP-06 |
| `status` | CONFIRMED | 입고 확정. EV-FOP-02 발행 | D-FOP-06 |
| `status` | FAILED | rental이 미반영 실패로 답함 | F-FOP-03 E3 |
| `pickup_step` | NONE | 앞 단계 없음(이미 운송 중이거나 다른 경로) | F-FOP-03 A2 |
| `pickup_step` | PENDING | 회수 요청 중 | F-FOP-03 A2 |
| `pickup_step` | CONFIRMED | 회수 확정. 입고가 실패해도 되돌리지 않음 | F-FOP-03 E3 |

### 3.22 scan

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `scan_id` | varchar(40) | N | 없음 | 스캔 고유값. 기사 앱이 만든 UUID. rental 호출의 멱등 키 | F-FOP-07·08·11 |
| `driver_id` | varchar(40) | N | 없음 | 배송기사 번호 | F-FOP-02~11 |
| `session_id` | varchar(40) | N | 없음 | 스캔한 업무 세션 | F-FOP-05·07·08 |
| `bike_no` | varchar(10) | N | 없음 | 자전거 식별번호 | F-FOP-03·07·08·11 |
| `scan_type` | varchar(16) | N | 없음 | 스캔 구분 | F-FOP-07·08·11 |
| `status` | varchar(16) | N | 'PROCESSING' | 스캔 상태 | F-FOP-05·07·08·10·11 |
| `visit_id` | varchar(40) | Y | 없음 | 이 스캔이 속한 방문 | F-FOP-07·08·11 |
| `task_id` | varchar(40) | Y | 없음 | rental에 준 작업 번호. 예정에 없던 작업이면 NULL | F-FOP-07·08 |
| `station_id` | varchar(40) | Y | 없음 | 스캔한 대여소 | F-FOP-07·08 |
| `center_id` | varchar(40) | Y | 없음 | 스캔한 센터 | F-FOP-07·08 |
| `intake_id` | varchar(40) | Y | 없음 | 센터 입고 스캔이 먼저 발급한 입고 번호 | F-FOP-08·11 |
| `load_type` | varchar(8) | Y | 없음 | 확정한 뒤 이 자전거의 적재 구분. 적재가 바뀌지 않는 스캔은 NULL | F-FOP-07·08 |
| `is_inspection` | boolean | N | false | 점검 자전거였는지(수거·회수 응답의 점검, 거치·센터 상하차의 점검 거절) | F-FOP-07·08·11 |
| `is_reclassified` | boolean | N | false | 이 스캔으로 정상 적재를 고장으로 바꿨는지. 스캔당 한 번 | F-FOP-07·11 |
| `fail_code` | varchar(30) | Y | 없음 | 실패 사유 코드. rental의 거절 사유 | F-FOP-07·08·11 |
| `rental_station_status` | varchar(24) | Y | 없음 | 운영하지 않는 대여소 거절 때 rental이 준 대여소 운영 상태 | F-FOP-07 |
| `fault_note` | varchar(200) | Y | 없음 | 고장 내용(작업 중 고장 발견) | F-FOP-07 |
| `device_latitude` | numeric(10,7) | Y | 없음 | 단말 GPS 위도. 누락이면 NULL | F-FOP-07·08 |
| `device_longitude` | numeric(10,7) | Y | 없음 | 단말 GPS 경도 | F-FOP-07·08 |
| `is_manual_place` | boolean | N | false | GPS 없이 기사가 대여소를 직접 고른 스캔 | F-FOP-07·08 |
| `scanned_at` | timestamptz | N | 없음 | 스캔 시각(단말) | F-FOP-04·06~08·11 |
| `settled_at` | timestamptz | Y | 없음 | 확정·실패로 정리한 시각 | F-FOP-07·08·11 |
| `check_count` | integer | N | 0 | 30초 자동 확인이 rental을 다시 부른 횟수 | F-FOP-11 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_scan` | `scan_id` | 같은 스캔 고유값은 한 번만 저장. 10번 와도 1번 반영 | R-FOP-05, NF-FOP-05 |
| FK | `fk_scan_driver` | `driver_id → driver(driver_id)` | 기사의 스캔 | R-FOP-05 |
| FK | `fk_scan_visit` | `visit_id → visit(visit_id)` | 방문의 스캔 | R-FOP-05 |
| FK | `fk_scan_intake` | `intake_id → intake(intake_id)` | 입고 스캔 | D-FOP-06 |
| UNIQUE | `uq_scan_bike_processing` | `(bike_no) WHERE status = 'PROCESSING'` | 자전거당 처리 중 스캔 하나. 결과를 모르는 동안 같은 자전거의 다른 스캔과 미발견 보고를 막음 | S1 E2, F-FOP-08 E3 |
| UNIQUE | `uq_scan_intake` | `(intake_id)` | 입고 번호 하나는 스캔 하나에만 붙음 | D-FOP-17 |
| CHECK | `ck_scan_type` | `bike_no ~ '^[0-9]{3}-[0-9]{6}$' AND scan_type IN ('NORMAL_COLLECT','NORMAL_DEPLOY','FIRST_DOCK','RECOVER','CENTER_LOAD','CENTER_UNLOAD','CENTER_INTAKE','DIRECT_INTAKE','FAULT_FOUND') AND status IN ('PROCESSING','CONFIRMED','FAILED') AND check_count >= 0` | 허용된 값만 저장 | 0.2 |
| CHECK | `ck_scan_settled` | `(status = 'PROCESSING') = (settled_at IS NULL) AND (status = 'FAILED') = (fail_code IS NOT NULL) AND (load_type IS NULL OR (status = 'CONFIRMED' AND load_type IN ('NORMAL','BROKEN'))) AND (rental_station_status IS NULL OR status = 'FAILED')` | 정리한 스캔에만 정리 시각이, 실패에만 사유가, 확정에만 적재 구분이 있음 | 0.2 |
| CHECK | `ck_scan_place` | `(scan_type IN ('CENTER_INTAKE','DIRECT_INTAKE')) = (intake_id IS NOT NULL) AND (scan_type NOT IN ('NORMAL_COLLECT','NORMAL_DEPLOY','FIRST_DOCK') OR station_id IS NOT NULL) AND (scan_type NOT IN ('CENTER_LOAD','CENTER_UNLOAD','CENTER_INTAKE','DIRECT_INTAKE') OR center_id IS NOT NULL) AND (scan_type = 'FAULT_FOUND') = (fault_note IS NOT NULL)` | 입고 스캔에는 입고 번호가, 대여소 스캔에는 대여소가, 센터 스캔에는 센터가, 고장 발견에는 고장 내용이 있음 | F-FOP-07·08 |
| CHECK | `ck_scan_gps` | `(device_latitude IS NULL) = (device_longitude IS NULL) AND (device_latitude IS NULL OR (device_latitude BETWEEN -90 AND 90 AND device_longitude BETWEEN -180 AND 180))` | 좌표는 함께 있고 범위 안 | 규격 7.1 |
| INDEX | `ix_scan_processing` | `(created_at) WHERE status = 'PROCESSING'` | 30초 자동 확인이 15초(안)를 넘긴 미확정 스캔을 찾음 | F-FOP-11 1단계 |
| INDEX | `ix_scan_driver` | `(driver_id, scanned_at)` | 기사별 이력·당일 실적·업무 통계, 마지막 QR 위치 | F-FOP-04~06 |
| INDEX | `ix_scan_visit` | `(visit_id)` | 방문의 스캔과 남은 미확정 스캔 확인 | F-FOP-07 E3 |
| INDEX | `ix_scan_bike` | `(bike_no, scanned_at)` | 자전거의 스캔 이력 | F-FOP-03 |

**2단계 스캔.** ① 선저장 트랜잭션: `INSERT … ON CONFLICT (scan_id) DO NOTHING`(0행이면 저장된 결과를 답함), 수거·회수·센터 상차면 `driver.pending_load + 1`, 센터 입고면 `intake`도 함께 넣습니다. 커밋합니다. ② rental을 스캔 고유값으로 부릅니다. ③ 정리 트랜잭션: `driver` → `visit` → `tenant_snapshot`(`FOR SHARE`) 순서로 잠근 뒤(3.24), `UPDATE scan SET status = 'CONFIRMED'(또는 'FAILED'), settled_at = ? … WHERE scan_id = ? AND status = 'PROCESSING'`이 **1행일 때만** 적재량, `carried_bike`, 방문 상태와 수량, 작업의 `done_qty`, 대상 자전거 상태, 입고 확정과 이벤트를 함께 반영합니다. 운영 종료를 반영한 뒤 확정된 수거·회수·센터 상차면 같은 트랜잭션에서 `closure_handover`에도 넣고, 반대로 지연 확정된 거치(`NORMAL_DEPLOY`)·센터 하차(`CENTER_UNLOAD`)·센터 입고(`CENTER_INTAKE`)면 같은 `closure_applied_no`의 `status = 'WAITING'` 인계 행을 삭제합니다. 점검 거절(`INSPECTION`)이나 작업 중 고장 발견(`FAULT_FOUND`)으로 고장 재분류되면 `WAITING` 인계 행의 `load_type`을 `BROKEN`으로 맞추며 `action`과 `unload_request_id`를 비웁니다(3.26, D-FOP-29). 운영 종료를 반영했고 그 방문에 `처리 중` 스캔이 더 없으면 방문도 여기서 닫습니다. rental의 즉시 응답, 재확인, F-FOP-11 자동 확인이 모두 이 정리 트랜잭션을 거칩니다.

**30초 자동 확인의 복수 pod 처리(D-FOP-14).** 두 pod가 같은 `처리 중` 스캔을 함께 다시 불러도 rental은 같은 스캔 고유값에 처음 결과를 답하고, ③의 조건을 건 갱신은 한 pod만 1행입니다. 0행인 pod는 아무것도 하지 않습니다. 30초 스케줄은 ShedLock으로 한 pod만 실행하고(D-FOP-14), 선점 컬럼은 두지 않습니다. `check_count`는 참고값이라 두 pod가 함께 올려도 됩니다.

점검 거절(`fail_code = 'INSPECTION'`)로 실패한 거치·센터 하차 스캔은 ③에서 `carried_bike`의 재분류 갱신이 1행일 때 `is_reclassified = true`로 남깁니다. 운영하지 않는 대여소 거절은 그 방문을 `STATION_CLOSED`로 취소하고 재계산을 요청합니다(F-FOP-07 E5).

대여소 작업 완료와 업무 종료는 `ix_scan_visit`과 `ix_scan_processing`으로 남은 `처리 중` 스캔이 없는지 확인합니다. 위치는 숫자로 저장합니다(7장).

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `status` | PROCESSING | 처리 중 | 0.2 |
| `status` | CONFIRMED | 확정 | 0.2 |
| `status` | FAILED | 실패 | 0.2 |
| `scan_type` | NORMAL_COLLECT | 정상 회수(`대기 → 운송 중`) | 0.2 |
| `scan_type` | NORMAL_DEPLOY | 정상 배치(`운송 중 → 대기`) | 0.2 |
| `scan_type` | FIRST_DOCK | 미배치 최초 거치(`미배치 → 대기`) | 0.2 |
| `scan_type` | RECOVER | 고장·신고 회수(`대기·미회수 → 운송 중`) | 0.2 |
| `scan_type` | CENTER_LOAD | 센터 상차(정상, `미배치 → 운송 중`) | 0.2 |
| `scan_type` | CENTER_UNLOAD | 센터 하차(정상, `운송 중 → 미배치`) | 0.2 |
| `scan_type` | CENTER_INTAKE | 센터 하차(고장 입고, `운송 중 → 정비 중`) | 0.2, F-FOP-08 |
| `scan_type` | DIRECT_INTAKE | 센터 직접 입고(`미배치 → 정비 중`) | F-FOP-08 A3 |
| `scan_type` | FAULT_FOUND | 작업 중 고장 발견 | F-FOP-07 A2 |
| `fail_code` | INSPECTION / STATION_NOT_OPERATING / DEVICE_UNLINKED | 점검 자전거(Rent F-RNT-24 E8) / 운영하지 않는 대여소(E3) / 단말 미연결(E9) | F-FOP-07 E4~E6 |
| `fail_code` | NOT_TASK_BIKE / STATE_MISMATCH / CONFLICT | 이 작업 자전거 아님(E1) / 이용 상태 불일치(E2) / 동시 요청(E7) | F-FOP-07 E1 |

### 3.23 not_found_report

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `not_found_id` | varchar(40) | N | 없음 | 미발견 번호. field-ops가 발급. rental에 보고 번호로 주고, rental이 미회수 전환의 근거 번호로 씀(Rent D-RNT-154) | F-FOP-03·08 |
| `request_key` | varchar(80) | N | 없음 | 기사 앱이 보낸 요청 고유값 | F-FOP-08 |
| `driver_id` | varchar(40) | N | 없음 | 배송기사 번호 | F-FOP-08 |
| `visit_id` | varchar(40) | N | 없음 | 방문 번호 | F-FOP-08 |
| `task_id` | varchar(40) | N | 없음 | rental에 준 작업 번호 | F-FOP-08 |
| `bike_no` | varchar(10) | N | 없음 | 대상 자전거 식별번호 | F-FOP-03·08 |
| `report_id` | varchar(40) | Y | 없음 | 연결 신고 번호 | F-FOP-03·08 |
| `memo` | varchar(300) | N | 없음 | 미발견 메모(5~300자) | F-FOP-03·08 |
| `reported_at` | timestamptz | N | 없음 | 보고 시각. rental에 신고 시각으로 줌 | F-FOP-03·08 |
| `status` | varchar(16) | N | 'PROCESSING' | rental 장기 미회수 반영 상태 | F-FOP-03·08 |
| `settled_at` | timestamptz | Y | 없음 | 반영 완료·실패로 정리한 시각 | F-FOP-08 |
| `fail_code` | varchar(30) | Y | 없음 | rental이 준 거절 사유 코드 | F-FOP-08 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_not_found_report` | `not_found_id` | 보고당 한 행 | R-FOP-06 |
| FK | `fk_not_found_report_driver` | `driver_id → driver(driver_id)` | 기사의 보고 | F-FOP-08 |
| FK | `fk_not_found_report_visit` | `visit_id → visit(visit_id)` | 방문의 보고 | F-FOP-08 |
| FK | `fk_not_found_report_task_bike` | `(task_id, bike_no) → task_bike(task_id, bike_no)` | 대상 자전거 | F-FOP-08 A1 |
| UNIQUE | `uq_nf_request` | `(driver_id, request_key)` | 같은 요청을 다시 보내도 보고 번호를 새로 만들지 않음 | F-FOP-08 E4 |
| UNIQUE | `uq_nf_bike_open` | `(bike_no) WHERE status = 'PROCESSING'` | 자전거당 처리 중 보고 하나 | NF-FOP-05 |
| CHECK | `ck_nf_status` | `bike_no ~ '^[0-9]{3}-[0-9]{6}$' AND status IN ('PROCESSING','REFLECTED','FAILED') AND (status = 'PROCESSING') = (settled_at IS NULL) AND (status = 'FAILED') = (fail_code IS NOT NULL) AND char_length(memo) >= 5` | 허용된 값. 정리한 보고에만 정리 시각이, 실패에만 사유가 있음. 메모는 5자 이상 | 0.3, 부록 B.4 |
| INDEX | `ix_nf_reported` | `(reported_at)` | 미발견 보고 이력 조회 | F-FOP-03 |

선저장할 때 그 자전거의 `처리 중` 스캔이 없고 `task_bike`가 `PENDING`인지 확인합니다(F-FOP-08 E3). 반영 완료는 `UPDATE not_found_report SET status = 'REFLECTED' … WHERE not_found_id = ? AND status = 'PROCESSING'`이 1행일 때만 같은 트랜잭션에서 `task_bike`를 `NOT_FOUND`로 바꾸고 관리자 참고 알림(EV-FOP-03)을 아웃박스에 넣습니다. 응답이 없으면 같은 미발견 번호로 한 번 다시 부르고, 그래도 모르면 `처리 중`으로 두고 기사가 다시 시도합니다(F-FOP-08 E4). 최초 요청 키를 잃어 새 요청 고유값으로 다시 보내더라도 같은 기사·방문·자전거에 `처리 중` 보고가 남아 있으면 복구 키도 `not_found_request_key`에 연결해 저장한 뒤 기존 미발견 번호와 보고 시각으로 rental을 다시 확인합니다. 30초 자동 확인의 대상이 아닙니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `status` | PROCESSING | 처리 중 | 0.3 |
| `status` | REFLECTED | 장기 미회수 반영 완료 | 0.3 |
| `status` | FAILED | 실패 | 0.3 |

### 3.24 tenant_snapshot

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `singleton_id` | smallint | N | 1 | 지역 스키마 안의 단일 행 표시 | F-FOP-04·05·10·11 |
| `current_status` | varchar(16) | N | 없음 | 적용 확정된 현재 상태 | F-FOP-05·10·11 |
| `applied_no` | bigint | N | 없음 | 현재 적용 번호 | F-FOP-10·11 |
| `applied_at` | timestamptz | N | 없음 | 현재 상태의 실제 적용 시각 | F-FOP-10·11 |
| `latest_change_no` | bigint | N | 없음 | 예정 등록·교체·취소를 포함한 최신 변경 번호. 줄이지 않음 | F-FOP-10·11 |
| `reservation_no` | bigint | Y | 없음 | 남은 예정의 예약 번호 | F-FOP-11 |
| `scheduled_status` | varchar(16) | Y | 없음 | 예정 상태. 운영 종료 예정이면 기사 앱에 하차 안내 | F-FOP-05·10·11 |
| `scheduled_at` | timestamptz | Y | 없음 | 예정의 적용 시각 | F-FOP-05·10·11 |
| `history_checked_no` | bigint | N | 없음 | 활성 기간 이력까지 반영한 마지막 적용 번호 | F-FOP-11 |
| `closure_applied_no` | bigint | Y | 없음 | 운영 종료를 반영한(세션 종료·작업 취소를 마친) 적용 번호. 실제 종료 확정 번호와 비교 | F-FOP-10 |
| `closure_reflected_at` | timestamptz | Y | 없음 | 운영 종료를 반영한 시각 | F-FOP-10 |
| `cleanup_done_at` | timestamptz | Y | 없음 | 정리 조건(잔여 0건)을 처음 충족한 시각 | F-FOP-10 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_tenant_snapshot` | `singleton_id` | 지역당 한 행 | 공통 설계 8장 |
| CHECK | `ck_tenant_singleton` | `singleton_id = 1` | 한 행만 둠 | 규격 7.1 |
| CHECK | `ck_tenant_status` | `current_status IN ('REGISTERED','READY','ACTIVE','PAUSED','ENDED') AND applied_no >= 0 AND latest_change_no >= applied_no AND history_checked_no >= 0 AND history_checked_no <= applied_no` | 허용된 상태와 번호의 앞뒤 | F-FOP-11 2단계 |
| CHECK | `ck_tenant_schedule` | `(reservation_no IS NULL AND scheduled_status IS NULL AND scheduled_at IS NULL) OR (reservation_no IS NOT NULL AND scheduled_status IS NOT NULL AND scheduled_status IN ('REGISTERED','READY','ACTIVE','PAUSED','ENDED') AND scheduled_at IS NOT NULL)` | 예정 칸은 함께 있거나 함께 빔. 유효한 예정은 한 건 | 공통 설계 8장 |
| CHECK | `ck_tenant_closure` | `(closure_applied_no IS NULL) = (closure_reflected_at IS NULL) AND (closure_applied_no IS NULL OR (current_status = 'ENDED' AND closure_applied_no <= applied_no))` | 종료 반영은 현재 상태가 운영 종료일 때만 | F-FOP-10 1단계 |
| CHECK | `ck_tenant_cleanup` | `cleanup_done_at IS NULL OR closure_applied_no IS NOT NULL` | 정리 완료 시각은 종료를 반영한 뒤에만 | F-FOP-10 |

지역 서비스라 `tenant_id` 컬럼이 없습니다. 예정은 `UPDATE … WHERE latest_change_no < :받은 번호`로, 적용 확정은 `UPDATE … WHERE applied_no < :받은 현재 적용 번호`로 따로 비교합니다. 최신 예정 뒤에 도착한 적용 확정도 빠지지 않고, `latest_change_no`는 `GREATEST`로만 올립니다(F-FOP-11 2단계). 판정값 컬럼은 두지 않습니다. field-ops에는 '적용 시각이 지난 예정'으로 막는 기능이 없고(공통 설계 8장), 업무 시작은 `current_status`가 `READY` 또는 `ACTIVE`일 때만 받습니다(F-FOP-05 E3, D-FOP-28).

**운영 종료 반영.** 적용 확정이고 상태가 운영 종료인 갱신이 1행일 때 세션 종료, 미완료 `예정 작업` 방문 취소, `작업 중` 방문의 완료 마감, `closure_handover` 생성을 하고 `closure_applied_no`를 씁니다. 스캔 정리 트랜잭션이 `driver` → `visit` → `tenant_snapshot`(`FOR SHARE`) 순서로 잠그므로, 종료 반영 트랜잭션도 `tenant_snapshot`을 `driver`보다 먼저 잠가 교착이 생기지 않도록 대상 `driver`(PK 오름차순) → `visit`(PK 오름차순) → `tenant_snapshot` 순서로 잠급니다. `처리 중` 스캔이 있는 `예정 작업` 방문은 바로 취소하지 않습니다. 그 스캔을 정리할 때, 확정이면 `WORKING`으로 바뀌어 아래와 같이 완료로 닫고 실패면 `CANCELED`로 바꿉니다(D-FOP-35). `작업 중` 방문은 취소하지 않습니다. 그 방문의 `처리 중` 스캔이 없으면 같은 트랜잭션에서, 있으면 마지막 스캔을 정리하는 트랜잭션에서 `UPDATE visit SET status = 'DONE', closed_at = now(), close_reason = 'TENANT_ENDED', is_relocation_counted = (collected_qty + deployed_qty >= 1 AND place_type = 'STATION') WHERE visit_id = ? AND status = 'WORKING'`이 1행일 때만 EV-FOP-01을 아웃박스에 넣습니다. 마지막 스캔은 rental의 즉시 응답으로도, 재확인이나 F-FOP-11의 30초 자동 확인으로도 정리될 수 있고 어느 쪽이든 방문을 닫습니다. 종료 반영과 스캔 정리는 같은 잠금 순서로 방문 행과 `tenant_snapshot`을 잠근 뒤 남은 `처리 중` 스캔과 종료 반영 여부를 확인하므로, 교착 없이 나중에 잠근 쪽이 방문을 닫습니다. 닫기 전까지는 정리 확인의 잔여 방문으로 셉니다(D-FOP-29). 같은 이벤트가 다시 와도 0행입니다(F-FOP-10 E2). 정리 확인 응답의 '반영 완료'는 `closure_applied_no >= :받은 실제 종료 확정 번호`입니다.

**정리 완료 시각.** 정리 확인이나 인계 완료 때 잔여가 0이면 `UPDATE … SET cleanup_done_at = now() WHERE cleanup_done_at IS NULL AND closure_applied_no IS NOT NULL`을 합니다. 처음 충족한 시각만 남습니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `current_status / scheduled_status` | REGISTERED | 등록 대기 | Tenant R-TNT-01 |
| `current_status / scheduled_status` | READY | 준비 | Tenant R-TNT-01 |
| `current_status / scheduled_status` | ACTIVE | 활성 | Tenant R-TNT-01 |
| `current_status / scheduled_status` | PAUSED | 운영 중지 | Tenant R-TNT-01 |
| `current_status / scheduled_status` | ENDED | 운영 종료 | Tenant R-TNT-01 |

### 3.25 tenant_active_period

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `start_applied_no` | bigint | N | 없음 | 활성으로 바뀐 적용 확정의 적용 번호 | F-FOP-11 |
| `singleton_id` | smallint | N | 1 | `tenant_snapshot`의 단일 행 | F-FOP-11 |
| `start_date` | date | N | 없음 | 활성 시작일. 실제 적용 시각의 날짜(KST) | F-FOP-04·11 |
| `end_applied_no` | bigint | Y | 없음 | 활성이 끝난 적용 확정의 적용 번호 | F-FOP-11 |
| `end_date` | date | Y | 없음 | 활성 종료일. 실제 적용 시각의 날짜(KST) | F-FOP-04·11 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_tenant_active_period` | `start_applied_no` | 같은 적용 확정이 다시 와도 기간을 두 번 열지 않음 | F-FOP-11 2단계 |
| FK | `fk_tenant_active_period_tenant_snapshot` | `singleton_id → tenant_snapshot(singleton_id)` | 활성 기간 | F-FOP-11 |
| UNIQUE | `uq_tperiod_open` | `(singleton_id) WHERE end_applied_no IS NULL` | 열린 기간은 하나 | F-FOP-11 2단계 |
| CHECK | `ck_tperiod_range` | `(end_applied_no IS NULL) = (end_date IS NULL) AND (end_applied_no IS NULL OR (end_applied_no > start_applied_no AND end_date >= start_date))` | 끝은 시작보다 뒤 | F-FOP-11 |

적용 이력을 적용 번호 순서대로 반영합니다. 활성으로 바뀌면 `INSERT … ON CONFLICT DO NOTHING`, 활성에서 벗어나면 `UPDATE … SET end_applied_no = ?, end_date = ? WHERE end_applied_no IS NULL`입니다. 반영한 번호는 같은 트랜잭션에서 `tenant_snapshot.history_checked_no`에 `WHERE history_checked_no = :직전 적용 번호` 조건으로 씁니다. 직전 적용 번호가 다르면 빠진 이력을 Tenant F-TNT-18로 받아 차례로 채웁니다. 같은 날 중지와 재개가 되풀이되면 기간이 여러 행이 되고, 활성 운영일은 날짜로 세어 하루입니다(R-FOP-06).

### 3.26 closure_handover

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `closure_applied_no` | bigint | N | 없음 | 종료 확정 번호(운영 종료를 적용 확정한 상태 변경 번호) | F-FOP-10 |
| `bike_no` | varchar(10) | N | 없음 | 자전거 식별번호 | F-FOP-10 |
| `driver_id` | varchar(40) | N | 없음 | 싣고 있던 기사 | F-FOP-10 |
| `load_type` | varchar(8) | N | 없음 | 종료 확정 때의 적재 구분 | F-FOP-10 |
| `status` | varchar(16) | N | 'WAITING' | 인계와 반영의 진행 | F-FOP-10 |
| `center_id` | varchar(40) | Y | 없음 | 인계받은 센터 | F-FOP-10 |
| `evidence_memo` | varchar(300) | Y | 없음 | 인계 증빙 | F-FOP-10 |
| `confirmed_by` | varchar(40) | Y | 없음 | 확인한 중앙 MASTER 계정 번호 | F-FOP-10 |
| `confirmed_at` | timestamptz | Y | 없음 | 확인 시각 | F-FOP-10 |
| `action` | varchar(8) | Y | 없음 | rental에 요청한 처리 | F-FOP-10 |
| `unload_request_id` | varchar(40) | Y | 없음 | 정상 하차 요청의 작업 번호. field-ops가 발급 | F-FOP-10 |
| `intake_id` | varchar(40) | Y | 없음 | 고장 입고의 입고 번호 | F-FOP-10 |
| `last_reject_code` | varchar(30) | Y | 없음 | 마지막 거절 사유 코드(증빙 누락, 상태 불일치 등) | F-FOP-10 |
| `done_at` | timestamptz | Y | 없음 | 증빙과 rental 반영을 모두 확인하고 적재 목록에서 뺀 시각 | F-FOP-10 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_closure_handover` | `closure_applied_no, bike_no` | 종료 확정 번호와 자전거당 한 행. 잔여는 자전거별 한 번만 셈 | D-FOP-09 |
| FK | `fk_closure_handover_driver` | `driver_id → driver(driver_id)` | 기사의 잔여 자전거 | D-FOP-09 |
| FK | `fk_closure_handover_center_copy` | `center_id → center_copy(center_id)` | 인계 센터 | D-FOP-09 |
| FK | `fk_closure_handover_intake` | `intake_id → intake(intake_id)` | 고장 입고 | D-FOP-17·20 |
| CHECK | `ck_hand_status` | `bike_no ~ '^[0-9]{3}-[0-9]{6}$' AND load_type IN ('NORMAL','BROKEN') AND status IN ('WAITING','PROCESSING','DONE') AND (status = 'DONE') = (done_at IS NOT NULL)` | 허용된 값. 끝난 행에만 완료 시각이 있음 | F-FOP-10 |
| CHECK | `ck_hand_confirm` | `status = 'WAITING' OR (center_id IS NOT NULL AND evidence_memo IS NOT NULL AND confirmed_by IS NOT NULL AND confirmed_at IS NOT NULL AND action IS NOT NULL)` | 증빙을 확인해야 rental 반영으로 넘어감 | F-FOP-10 2단계 |
| CHECK | `ck_hand_action` | `action IS NULL OR (action = 'UNLOAD' AND unload_request_id IS NOT NULL AND intake_id IS NULL AND load_type = 'NORMAL') OR (action = 'INTAKE' AND intake_id IS NOT NULL)` | 정상 하차에는 작업 번호가, 고장 입고에는 입고 번호가 있음. 고장 적재는 입고만 | F-FOP-10 3단계 |
| INDEX | `ix_hand_open` | `(closure_applied_no) WHERE status <> 'DONE'` | 인계 미확인 또는 미반영 자전거 수 | F-FOP-10 정리 확인 |

운영 종료를 반영하는 트랜잭션에서 `carried_bike`의 행마다 `INSERT … ON CONFLICT DO NOTHING`으로 만듭니다. 그때 `처리 중`이던 수거 스캔이 종료 반영 뒤 확정되면, 스캔을 정리하는 트랜잭션이 `driver` → `visit` → `tenant_snapshot`(`FOR SHARE`) 순서로 잠가 `closure_applied_no`가 있으면 그 자전거의 행을 같은 방식으로 넣습니다. 반대로 종료 반영 때 `처리 중`이던 거치(`NORMAL_DEPLOY`)·센터 하차(`CENTER_UNLOAD`)·센터 입고(`CENTER_INTAKE`) 스캔이 종료 반영 뒤 확정되면, 같은 `FOR SHARE` 조회로 확인한 `closure_applied_no`의 `closure_handover`에서 `status = 'WAITING'`인 행을 삭제해 이미 내린 자전거가 잔여로 남지 않게 합니다(`PROCESSING`·`DONE`과 다른 종료 번호의 행은 건드리지 않음). 또한 종료 반영 뒤 점검 거절(`INSPECTION`)이나 작업 중 고장 발견(`FAULT_FOUND`)으로 `carried_bike`가 정상에서 고장으로 재분류되면, `status = 'WAITING'`이고 `load_type = 'NORMAL'`인 `closure_handover`의 `load_type`을 `BROKEN`으로 맞추면서 `action`과 `unload_request_id`도 함께 `NULL`로 비웁니다(이전 정상 하차 거절로 `action = 'UNLOAD'`가 남아 있을 때 `ck_hand_action` 제약에 걸리지 않게 함). 종료 반영도 `driver` → `visit` → `tenant_snapshot` 순서로 잠근 뒤 `tenant_snapshot` 행을 갱신하므로(3.24) 교착 없이 둘 중 늦은 쪽이 반드시 정합성을 맞춥니다. 인계 확인(API-FOP-34)은 해당 `driver` 행을 먼저 잠근 뒤 그 자전거에 `status = 'PROCESSING'`인 스캔(`scan`)이 남아 있으면 `FOP_BIKE_SCAN_PENDING`으로 거절해, 인계가 `PROCESSING`이 된 뒤 지연 거치·하차가 확정되며 `STATE_MISMATCH` 거절이 반복되는 충돌을 막습니다. 완료는 `UPDATE closure_handover SET status = 'DONE', done_at = ? WHERE closure_applied_no = ? AND bike_no = ? AND status = 'PROCESSING'`이 1행일 때만 `carried_bike` 삭제와 적재량 감소를 합니다. 같은 확인이 두 번 와도 한 번만 뺍니다(F-FOP-10 4단계).

**거절과 다시 시도(E5, D-FOP-36).** 응답이 불명확하면 `PROCESSING`으로 두고 같은 작업 번호나 입고 번호로 다시 확인합니다. rental이 최종 거절하면 `UPDATE … SET status = 'WAITING', last_reject_code = ? WHERE … AND status = 'PROCESSING'`으로 돌리고 잔여로 셉니다. 고장 입고였으면 그 `intake`를 같은 트랜잭션에서 `FAILED`로 바꿉니다. 중앙 MASTER가 다시 확인하면 새 `unload_request_id`나 새 `intake` 행의 번호로 바꿔 요청합니다. rental은 같은 번호에 처음 결과(거절)를 답하므로 이전 번호를 다시 쓰지 않습니다. 새 번호는 `status = 'WAITING'` 조건을 건 갱신이 1행일 때만 저장해, 같은 확인이 겹쳐도 요청은 하나입니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `status` | WAITING | 인계 미확인, 또는 rental이 최종 거절해 다시 확인해야 함(`last_reject_code`가 있음) | F-FOP-10 2단계, E5 |
| `status` | PROCESSING | 증빙 확인됨. rental 반영 중이거나 결과 미확정 | F-FOP-10 3단계 |
| `status` | DONE | 반영 확인. 적재 목록에서 뺌 | F-FOP-10 4단계 |
| `action` | UNLOAD | 정상 자전거 센터 하차(`운송 중 → 미배치`) | F-FOP-10 3단계 |
| `action` | INTAKE | 고장 입고(`운송 중 → 정비 중`). 점검으로 하차가 거절된 정상 적재도 이 값으로 바꿈 | F-FOP-10 3단계 |

### 3.27 relocation_departure_time

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `departure_time` | time | N | 없음 | 재배치 작업 출발 시간(KST `HH:mm:00`). 하루 복수 설정 | F-FOP-04·05·06·09 |
| `updated_by` | varchar(40) | N | 없음 | 마지막으로 설정·수정한 관리자 계정 번호 | F-FOP-04 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_relocation_departure_time` | `departure_time` | 같은 출발 시각이 중복 저장되지 않음. 시간순 조회 | D-FOP-37 |
| CHECK | `ck_dep_time` | `EXTRACT(SECOND FROM departure_time) = 0` | 분 단위(`HH:mm`)만 저장 | D-FOP-37 |

`PUT /admin/field-ops/departure-times`(API-FOP-42)는 한 트랜잭션에서 먼저 트랜잭션 단위 권고 잠금(`pg_advisory_xact_lock`, 담당 권역 저장과 같은 직렬화 방식)을 잡아 동시 저장을 줄 세운 뒤, 기존 행을 지우고 새 출발 시간 목록(최소 1개 이상)을 넣습니다. 두 요청이 동시에 들어와도 시각이 섞이거나 같은 목록 재요청에서 PK 중복 오류가 나지 않습니다. 빈 목록 저장은 거절합니다(F-FOP-04 E1). 테이블이 비어 있는 초기 지자체는 `F-FOP-05` 업무 시작과 `F-FOP-09` 자동 배차를 차단합니다(D-FOP-37). 출발 시간 교체 즉시 새 업무 시작(`API-FOP-20`) 제한은 변경된 목록의 가장 이른 출발 시각 − 30분(안)을 따르며, 이미 활성 중인 세션과 `작업 중` 방문은 보호하고 센터별 `recalc_requested_seq`를 올려 다음 `F-FOP-09` 계산에 새 설정을 반영합니다.

### 3.28 copy_sync

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `target` | varchar(16) | N | 없음 | 대조 대상 | F-FOP-11 |
| `last_run_on` | date | Y | 없음 | 마지막으로 대조를 시작한 날짜(KST) | F-FOP-11 |
| `resume_cursor` | varchar(200) | Y | 없음 | 실패한 구간의 시작 위치. 끝까지 마쳤으면 NULL | F-FOP-11 |
| `last_success_at` | timestamptz | Y | 없음 | 마지막으로 끝까지 마친 시각 | F-FOP-11 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_copy_sync` | `target` | 대상당 한 행 | D-FOP-11·17 |
| CHECK | `ck_csync_target` | `target IN ('STATION','CENTER','DRIVER','TENANT')` | 허용된 대상만 저장 | F-FOP-11 |

하루 한 번 스케줄이 두 pod에서 함께 돌 때 `UPDATE copy_sync SET last_run_on = :오늘 WHERE target = ? AND (last_run_on IS NULL OR last_run_on < :오늘)`이 1행인 pod만 대조합니다. 두 번 돌아도 사본은 버전 비교로 같은 결과가 되므로 이 행은 불필요한 조회를 줄이는 용도입니다. 응답이 없어 중단하면 `resume_cursor`에 실패한 구간을 남기고 다음 실행이 그 구간부터 이어 갑니다(F-FOP-11 E3). 새 주기 스케줄은 만들지 않습니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `target` | STATION | 대여소 사본(Station F-STN-11) | D-FOP-11 |
| `target` | CENTER | 정비센터 사본(Bike F-BIK-08). 대여소 대조와 같은 실행 | D-FOP-17 |
| `target` | DRIVER | 배송기사 계정 사본(Account F-ACC-28) | D-FOP-07 |
| `target` | TENANT | 지자체 현재 적용 번호와 적용 이력(Tenant F-TNT-14·18) | F-FOP-11 |

### 3.29 assignment_audit

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `audit_id` | bigint | N | GENERATED ALWAYS AS IDENTITY | 감사 기록 번호 | F-FOP-01·02·04 |
| `request_id` | text | N | 없음 | 요청 추적 번호(`X-Request-ID`) | NF-FOP-03 |
| `operator_id` | varchar(40) | N | 없음 | 변경한 관리자 계정 번호 | F-FOP-01·02·04 |
| `target_type` | varchar(16) | N | 없음 | 변경 대상 구분 | F-FOP-01·02·04 |
| `target_id` | varchar(40) | N | 없음 | 변경 대상 번호(권역은 센터 번호, 기사 소속은 기사 번호, 출발 시간은 지자체 번호) | F-FOP-01·02·04 |
| `before_value` | jsonb | N | 없음 | 변경 전 값 스냅샷 | F-FOP-01·02·04 |
| `after_value` | jsonb | N | 없음 | 변경 후 값 스냅샷 | F-FOP-01·02·04 |
| `created_at` | timestamptz | N | now() | 기록 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_assignment_audit` | `audit_id` | 변경 한 건당 감사 기록 하나 | NF-FOP-03 |
| CHECK | `ck_assignment_audit_target_type` | `target_type IN ('REGIONS','DRIVER','DEPARTURE_TIMES')` | 허용된 감사 대상 구분만 저장 | NF-FOP-03, D-FOP-37 |

권역 전체 교체(`F-FOP-01`), 기사 소속 센터 변경(`F-FOP-02`), 재배치 출발 시간 저장(`F-FOP-04`)이 커밋되는 같은 트랜잭션 안에서 추가 전용(append-only)으로 남깁니다(`updated_at` 없음). 저장이 거절되거나 롤백되면 감사 기록도 함께 롤백됩니다(NF-FOP-03).

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `target_type` | REGIONS | 센터 담당 권역 전체 교체(`API-FOP-04`) | F-FOP-01, NF-FOP-03 |
| `target_type` | DRIVER | 배송기사 소속 센터 배정·변경(`API-FOP-06`) | F-FOP-02, NF-FOP-03 |
| `target_type` | DEPARTURE_TIMES | 재배치 작업 출발 시간 전체 교체(`API-FOP-42`) | F-FOP-04, D-FOP-37, NF-FOP-03 |

### 3.30 not_found_request_key

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `driver_id` | varchar(40) | N | 없음 | 배송기사 번호 | F-FOP-08 |
| `request_key` | varchar(80) | N | 없음 | 기사 앱이 보낸 요청 고유값(최초 요청 또는 `PROCESSING` 복구 요청) | F-FOP-08 |
| `not_found_id` | varchar(40) | N | 없음 | 연결된 미발견 번호 | F-FOP-08 |
| `visit_id` | varchar(40) | N | 없음 | 그 요청 고유값으로 보낸 방문 번호(내용 충돌 판정용) | F-FOP-08 |
| `bike_no` | varchar(10) | N | 없음 | 그 요청 고유값으로 보낸 자전거 식별번호(내용 충돌 판정용) | F-FOP-08 |
| `memo` | varchar(300) | N | 없음 | 그 요청 고유값으로 보낸 미발견 메모(내용 충돌 판정용) | F-FOP-08 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_not_found_request_key` | `(driver_id, request_key)` | 기사별 요청 고유값은 하나의 미발견 보고에만 연결 | F-FOP-08 E4 |
| FK | `fk_nf_req_key_report` | `not_found_id → not_found_report(not_found_id) ON DELETE CASCADE` | 연결된 미발견 보고 | F-FOP-08 |
| FK | `fk_nf_req_key_driver` | `driver_id → driver(driver_id)` | 기사의 요청 키 | F-FOP-08 |
| CHECK | `ck_nf_req_key_value` | `char_length(request_key) >= 1 AND bike_no ~ '^[0-9]{3}-[0-9]{6}$' AND char_length(memo) >= 5` | 빈 키·잘못된 번호·짧은 메모 차단 | F-FOP-08 |
| INDEX | `ix_nf_req_key_report` | `(not_found_id)` | 미발견 보고별 연결 키 조회 | F-FOP-08 |

최초 요청 키와 키 유실 복구 시 사용한 새 키를 모두 같은 `not_found_id`에 연결해 두는 추가 전용(append-only) 매핑입니다(`updated_at` 없음). 복구 응답이 유실돼 새 키나 원래 키로 재전송하더라도 저장된 결과를 그대로 답하고, 각 키로 보낸 `(visit_id, bike_no, memo)`가 다르면 `FOP_IDEMPOTENCY_CONFLICT`를 반환합니다(API-FOP-32).

## 4. 다른 서비스의 사본

| 사본 테이블 | 원본 서비스·ID | 수신 이벤트·초기 조회 | 버전 컬럼과 비교 범위 | 누락 대조 기능 |
|---|---|---|---|---|
| `center_copy` | bike · 정비센터 번호 | EV-BIK-02 정비센터 변경 | `center_version`. 센터마다 더 큰 값만 반영 | F-FOP-11 2단계. 하루 한 번 대여소 대조와 같은 실행에서 Bike F-BIK-08의 번호·버전 목록과 비교(D-FOP-17) |
| `station_copy` | station · 대여소 번호 | EV-STN-01 대여소 변경(일반·대량 두 토픽) | `station_version`. 대여소마다 더 큰 값만 반영 | F-FOP-11 2단계. 하루 한 번 Station F-STN-11로 번호·버전 목록을 대조하고 다른 지점만 상세 조회(D-FOP-11) |
| `driver`의 계정 칸 | account · 계정 번호 | EV-ACC-05 배송기사 계정 상태 변경 | `account_version`. 기사마다 더 큰 값만 반영. 재개는 받은 '마지막으로 재개한 중지 요청 번호'가 `stop_request_id`와 같을 때만 잠금 해제 | F-FOP-11 2단계. 하루 한 번 Account F-ACC-28로 번호·버전 비교 후 다른 기사만 단건 조회 |
| `tenant_snapshot`, `tenant_active_period` | tenant · 상태 변경 번호 | EV-TNT-02 지자체 상태 변경 | 예정은 `latest_change_no`, 적용 확정은 `applied_no`, 활성 기간 이력은 `history_checked_no`(직전 적용 번호와 이어지는지) | F-FOP-11 2단계, F-FOP-10 E4. 하루 한 번 Tenant F-TNT-14로 현재 적용 번호를 대조하고 빠진 이력은 Tenant F-TNT-18로 순서대로 받음 |
| `ai_plan`, `station_stock_basis`, `truck_target` | prediction · AI 계획 번호, 정책 순번 | EV-PRD-02 재배치 전체 계획, EV-PRD-03 재배치 전체 목표 | `center_state.last_policy_seq`(센터마다 더 큰 값만), EV-PRD-03은 `current_ai_plan_id`가 같을 때만. 대여소별 목표는 `truck_target.policy_seq` | 주기 대조 없음. 재고 기준이 없거나 끝났을 때만 10분 판단 안에서 Prediction F-PRD-06 계획 최신 상태 제공을 한 번 부름(D-FOP-13) |
| `station_status`, `recovery_target` | rental · 대여소 번호, 자전거 식별번호 / report · 신고 번호 | 이벤트 없음. 10분 판단이 Rent F-RNT-31 현장 현황 조회와 Report F-RPT-06 회수 대상 신고 상태 조회를 부른 결과 | `stock_as_of`, `snapshot_at`(rental의 기준 시각). 더 늦은 값만 반영 | 다음 10분 판단이 통째로 바꿈. 실패한 회차는 기존 값을 둠(D-FOP-22) |

아래 값은 사본 테이블 없이 받은 값을 그대로 저장합니다. 원본이 바뀌어도 맞추지 않습니다.

| 저장 위치 | 원본 서비스·ID | 받는 경로 |
|---|---|---|
| `bike_no`(여러 테이블) | bike · 자전거 식별번호 | 기사 앱의 QR, Rent F-RNT-31의 응답, 관리자 입력. 자전거 사본은 두지 않고 스캔할 때 rental이 확인 |
| `report_id`, `report_summary` | report · 신고 번호 | Report F-RPT-06의 목록과 단건 검증 |
| `stop_request_id` | account · 중지 요청 번호 | F-FOP-10 잠금 확인 호출, EV-ACC-05 |
| `operator_id`, `updated_by`, `confirmed_by` | account · 관리자 계정 번호 | Gateway가 넘긴 헤더 |
| `fail_code`, `rental_station_status`, `is_inspection`, `recovery_target.reason` | rental · 거절 사유, 대여소 운영 상태, 점검 여부, 회수 사유 | Rent F-RNT-24 현장 작업 반영의 응답, Rent F-RNT-31의 응답 |
| `reservation_no` | tenant · 예약 번호 | EV-TNT-02 |

field-ops가 다른 서비스에 주는 번호는 받는 쪽이 같은 길이로 저장합니다. rental에는 스캔 고유값(`scan_id`), 작업 번호(`task_id`, 오프라인 입고의 앞 단계는 `pickup_request_id`, 종료 인계의 하차는 `unload_request_id`), 입고 번호(`intake_id`), 보고 번호(`not_found_id`)를 줍니다(Rent F-RNT-24). bike의 `repair_task.intake_id`와 report는 EV-FOP-02의 입고 번호를, prediction은 EV-FOP-01의 방문 번호(`visit_id`)를, notification은 EV-FOP-03의 작업 번호와 배정 변경 순서를 받습니다. 모두 40자 이하입니다.

## 5. 공통 테이블

[공통 테이블 정의](../공통_API·DB규격.md#10-공통-테이블)를 참조합니다.

| 테이블 | 사용 여부 | 적용 업무 또는 대체 제약 |
|---|---|---|
| `outbox_event` | 사용 | EV-FOP-01~03. 업무 변경과 같은 트랜잭션에서 넣음. `tenant_id`에는 이 지역의 지자체 번호를 넣음. EV-FOP-01은 방문 완료 갱신, EV-FOP-02는 입고 확정 갱신, EV-FOP-03은 `task_assignment_change` 행 또는 미발견 반영 완료 갱신과 함께 넣어 한 번만 생김 |
| `processed_event` | 사용하지 않음 | 받는 이벤트 모두 업무 번호와 버전으로 중복과 순서를 가림(아래 표) |
| `idempotency_key` | 사용하지 않음 | 요청 고유값을 업무 테이블에 저장하거나 업무 번호·읽은 값으로 막음. 스캔은 `pk_scan`, 미발견 보고는 `uq_nf_request`·`pk_not_found_request_key`, 오프라인 입고는 `uq_intake_request`, 수동 재배정과 수동 회수 배정은 `visit_task.assign_seq` 조건과 `uq_tbike_pending`, 건너뛰기·작업 완료·업무 시작·종료는 상태 조건, 중지 잠금은 `pk_driver_stop_lock`, 종료 인계는 `pk_closure_handover`, 권역·소속·출발 시간 저장은 같은 값을 다시 저장해도 결과가 같음 |

받는 이벤트마다 중복과 순서 역전을 가리는 기준입니다.

| 이벤트 | 중복·순서 기준 | 같은 것·오래된 것이 오면 |
|---|---|---|
| EV-PRD-02 재배치 전체 계획 | `center_state.last_policy_seq < 받은 정책 순번`인 갱신이 1행. 계획은 `pk_ai_plan` | 0행. 버림(F-FOP-09 E1) |
| EV-PRD-03 재배치 전체 목표 | 위 조건에 `current_ai_plan_id = 받은 계획 번호`를 더함. 대여소별로는 `truck_target.policy_seq`. 판단 실행은 `pk_judgment_round` | 0행. 버림. 다른 계획의 목표도 버림. 같은 회차의 판단은 먼저 넣은 쪽만(E6) |
| EV-STN-01 대여소 변경 | `station_copy.station_version < 받은 버전` | 0행. 덮어쓰지 않음(F-FOP-11 E2) |
| EV-BIK-02 정비센터 변경 | `center_copy.center_version < 받은 버전` | 0행. 덮어쓰지 않음 |
| EV-ACC-05 배송기사 계정 상태 변경 | `driver.account_version < 받은 버전`. 잠금 해제는 중지 요청 번호까지 같을 때 | 0행. 번호가 다른 재개는 사본만 바꾸고 잠금은 둠(F-FOP-10 E2) |
| EV-TNT-02 지자체 상태 변경 | 예정은 `latest_change_no`, 적용 확정은 `applied_no`, 활성 기간은 `pk_tenant_active_period`와 `history_checked_no` | 0행. 운영 종료 반영(세션 종료·예정 작업 취소·작업 중 방문의 완료 마감)도 다시 하지 않음 |

## 6. 보존과 삭제

지역 스키마는 지자체를 철거할 때 통째로 없어집니다. 철거는 정리 조건 충족(F-FOP-10, 잔여 현장 작업 0건) 뒤에 합니다. 아래 기간은 운영 중의 기준입니다.

| 테이블 | 보존 시작점·기간 | 만료·탈퇴·철거 처리 | 근거 |
|---|---|---|---|
| `scan`, `visit`, `visit_task`, `task_bike`, `task_assignment_change`, `not_found_report`, `not_found_request_key` | 방문이 끝난 시각(스캔은 정리 시각)부터 5년(안) | 업무 통계의 조회 기간이 최대 1년이고 현장 이력 추적을 위해 그보다 길게 둠. 스캔의 단말 GPS는 1년(안) 뒤 NULL로 지움. 철거 전에 입고·인계 증빙(`intake`, `closure_handover`와 입고 번호가 있는 `scan`)만 따로 내보내고, 나머지는 지역 DB와 함께 삭제함(D-FOP-23) | F-FOP-04, D-FOP-23, 부록 B.3 |
| `intake`, `closure_handover` | 입고·인계 확정 시각부터 5년(안) | bike가 입고 번호를 증빙 참조로 남기므로 그 정비 작업이 남아 있는 동안 지우지 않음. 철거 전에 입고 번호를 키로 관련 `scan`과 함께 인프라 보관처에 내보냄(D-FOP-23). 보관처 연결 방식과 보존 연수는 인프라팀과 맞춤 | D-FOP-20, D-FOP-23 |
| `driver_session`, `driver_stop_lock` | 종료·판정 시각부터 5년(안) | 기사 계정이 없어져도 기사 번호만 남음(이름은 `driver`에만 있음) | D-FOP-02·07 |
| `assignment_audit` | 기록 시각(`created_at`)부터 5년(안) | 관리자 설정·배정 변경 감사 추적용. 지역 스키마 철거 시 함께 삭제 | NF-FOP-03 |
| `driver`, `carried_bike` | 계속 둠 | 계정 사용 중지 뒤에도 적재량과 이력 연결을 위해 행을 둠. 위치는 세션 종료 때 비움. 이름은 account에서 계정이 지워지면 하루 한 번 대조에서 함께 비우는 것으로 잡음(7장) | NF-FOP-02, R-FOP-03 |
| `ai_plan`, `station_stock_basis` | 적용 시간대가 끝난 시각부터 7일(안) | 지금 유효한 계획(`center_state.current_ai_plan_id`)은 지우지 않음. 계획을 지우면 기준도 함께 지움 | D-FOP-13 |
| `judgment_round` | 회차 시각부터 90일(안) | 1월 9일 실험의 비교와 적용 결과 추적에 쓰는 기간 | D-FOP-12 |
| `truck_target`, `station_status`, `recovery_target` | 최신 값만 둠 | 다음 수신·다음 판단이 덮어씀. 폐쇄된 대여소의 행은 하루 한 번 대조에서 지움 | D-FOP-12·22 |
| `skip_cooldown` | 만료 시각부터 1일(안) | 만료된 행 삭제 | D-FOP-04 |
| `center_copy`, `region_district`, `center_region`, `station_copy`, `center_state`, `tenant_snapshot`, `tenant_active_period`, `relocation_departure_time`, `copy_sync` | 계속 둠 | 폐쇄 대여소와 사용 중지 센터도 지우지 않음(이력이 가리킴). 출발 시간은 현재 설정을 유지 | D-FOP-11·17·37 |
| `outbox_event` | 공통 규격 10장 | 공통 규격 10장 | 규격 10장 |

## 7. 미정

| 질문 | 영향받는 테이블·계약 | 협의 대상 | 확정 시점 |
|---|---|---|---|
| AI 계획 번호·정책 번호·모델 버전의 형식과 길이. 80자·40자 문자열로 잡음 | `ai_plan`, `truck_target`, `judgment_round`, `center_state` | AI팀, 규성(prediction ERD) | AI팀 API 입출력 명세 대조 때 |
| Rent F-RNT-24의 거절 사유 코드와 Rent F-RNT-31의 회수 사유 코드 목록. 30자 문자열로 받아 그대로 저장함. 3장의 코드 이름은 제안값 | `scan.fail_code`, `intake.fail_code`, `not_found_report.fail_code`, `recovery_target.reason` | 규성(rental ERD·API) | rental API 명세서 작성 때 |
| 배송기사 이름의 보존. EV-ACC-05로 받은 이름을 화면 표시용으로 저장함. 계정이 지워진 뒤 비우는 기준 | `driver.driver_name` | 한일(account) | account API 명세서 작성 때 |
| 다음 도착 예정 시각 계산에 쓸 트럭 이동 속도 20km/h(안)와 대당 상하차 시간 1분(안)(D-FOP-27·33). AI팀과 공통 시험 사례로 맞춘 뒤 확정. 계산한 결과만 `visit.eta_at`에 저장하므로 구조는 그대로 | `visit.eta_at` | 규성, AI팀 | OR-Tools 설정 초안의 공통 시험 뒤 |
| 보존 기간 5년과 지우는 주기·실행 주체 | 6장 전체 | 규성, 인프라팀 | 구현 전 |
| 예상 건수의 실제 숫자 | 2장, 색인 | 기획·운영 | 지자체별 대여소·기사 수 가정이 정해질 때 |
