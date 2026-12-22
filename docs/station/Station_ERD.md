# 대여소(station) 서비스 ERD

- 작성일 2026-12-18 · 설계 초안
- 담당 최환우 · [PostgreSQL 테이블 생성 SQL](./Station_ERD.sql)
- 기준 [Station 기능명세서](./Station_기능명세서.md) 기준 커밋 `df53bff` 기반 검토본 · F-STN-01~08·10~12, D-STN-01~34. 고정 비콘 전환으로 삭제된 F-STN-09는 제외한다.
- 저장소 PostgreSQL · 지역 스키마 `r{지자체 번호}_station` · 예시 `r001_station`, 계정 `r001_station_app`
- [공통 API·DB 규격](../공통_API·DB규격.md) 5·7·10장을 적용한다. Station의 설계 기준과 연동·운영 검증은 부록에 정리했다.

---

## 1. 전체 그림

```mermaid
erDiagram
    admin_area ||--o{ station : "관할 코드"
    station ||--|{ station_change : "변경 버전"
    station ||--|| station_inventory : "최신 재고"
    station |o--o{ beacon : "설치 이력"
    station ||--o{ beacon_inspection : "점검"
    import_job ||--|{ import_batch : "묶음 접수"
    import_batch ||--|{ import_row : "원본 순서"
    import_job ||--|{ import_attempt : "최초 실행과 재개"
    import_attempt ||--o{ import_result : "처리 대상"
    import_row ||--o{ import_result : "시도별 결과"
    station |o--o| import_result : "일괄 발급"

    admin_area {
        varchar district_code PK
        varchar admin_dong_code PK
    }
    station {
        varchar station_id PK
        varchar district_code FK
        varchar admin_dong_code FK
    }
    station_change {
        varchar station_id PK, FK
        bigint station_version PK
    }
    station_inventory {
        varchar station_id PK, FK
    }
    beacon {
        varchar beacon_id PK
        varchar station_id FK
    }
    beacon_inspection {
        varchar inspection_id PK
        varchar station_id FK
    }
    import_job {
        varchar job_id PK
    }
    import_batch {
        varchar job_id PK, FK
        integer batch_no PK
    }
    import_row {
        varchar job_id PK, FK
        integer row_no PK
        integer batch_no FK
    }
    import_attempt {
        varchar job_id PK, FK
        bigint resume_seq PK
    }
    import_result {
        varchar job_id PK, FK
        bigint resume_seq PK, FK
        integer row_no PK, FK
        varchar issued_station_id FK
    }
    deferred_event {
        uuid event_id PK
    }
    tenant_snapshot {
        smallint singleton_key PK
    }
```

`deferred_event`는 아직 없는 대여소의 통지도 받는다. `tenant_snapshot`은 스키마 전체에 적용되는 한 지역의 자료다. 두 표에는 대여소 FK를 두지 않는다. 직접 등록한 대여소에는 일괄 발급 결과가 없다.

## 2. 테이블 목록

| 테이블 | 뜻 | 기능명세서 0.2의 데이터 | 스키마 | 예상 건수 |
|---|---|---|---|---|
| `admin_area` | 자치구·행정동의 관할 조합 한 쌍 | 대여소 | `r001_station` | 지역 기준표의 코드 쌍 수 |
| `station` | 지역 내 대여소의 최신 정보 | 대여소 | `r001_station` | 직접·일괄 등록 성공 지점 수. 폐쇄 포함 |
| `station_change` | 실제 변경이 일어난 버전 한 건 | 대여소 | `r001_station` | 지점별 등록 1건 + 유효 변경 횟수 |
| `station_inventory` | 지점별 대여 가능 수량의 최신 사본 | 대여소별 재고 | `r001_station` | 대여소당 1행 |
| `beacon` | 고정 번호로 등록한 장치 한 대 | 비콘 | `r001_station` | 철거 포함 누적 장치 수 |
| `beacon_inspection` | 대여소별 점검 기준일 한 건 | 비콘 점검 건 | `r001_station` | 중복 제외 지점·기준일 수 |
| `import_job` | 제출 자료의 한 등록 단계 | 일괄 처리 기록 | `r001_station` | 서로 다른 작업 번호 수 |
| `import_batch` | 한 작업에서 받은 전송 묶음 하나 | 일괄 처리 기록 | `r001_station` | 접수한 묶음 수 |
| `import_row` | 작업 안에서 번호로 다시 찾을 수 있는 입력 한 행 | 일괄 처리 기록 | `r001_station` | 모든 접수 묶음의 행 수 합계 |
| `import_attempt` | 최초 실행 또는 재개 요청 한 번 | 일괄 처리 기록 | `r001_station` | 최초 작업 수 + 서로 다른 재개 횟수 |
| `import_result` | 실행 순번별 대상 행과 처리 결과 | 일괄 처리 기록 | `r001_station` | 최초 대상 행 수 + 재개 대상 행 수 |
| `deferred_event` | 재고·점검 통지를 반영하지 못한 원문 한 건 | 처리하지 못한 이벤트 | `r001_station` | 저장 실패·판정 충돌 등으로 보존하는 통지 수 |
| `tenant_snapshot` | 지역별로 현재 상태·남은 예정·이름을 구분한 사본 | 지자체 변경 기록 | `r001_station` | 지역 스키마당 최대 1행 |

건수는 지역별로 산정한다. 실제 등록·변경량은 부록의 운영 검증에서 측정한다.

## 3. 테이블 정의

일반 업무 번호는 발급 서비스가 생성한 UUIDv7 문자열을 `varchar(40)`에 저장한다. 고유 형식이 있는 업무 번호는 발급 측 기준을 따른다. 물리 PK·FK 이름은 `pk_{table}`, `fk_{table}_{target}`으로 정하며, 타 서비스 번호는 논리 참조로 둔다(공통 1장·7.1). 버전·차수·변경 순번의 상한은 9,007,199,254,740,991이며 API에서는 JSON 정수로 주고받는다.

모든 테이블의 `created_at`, `updated_at`은 각각 `timestamptz NOT NULL DEFAULT now()`이며, 변경 시 `updated_at`을 갱신한다. 컬럼 표에서는 생략한다. 생성 시 두 값을 기록하고 실제 수정 때만 수정 시각을 갱신한다. 쓰는 기능의 숫자는 F-STN 뒤의 번호다. 조회에는 대조·검색·집계·발행에 읽는 값, 기록에는 생성·변경하는 값이 해당한다. 단순 NULL·기본값 초기화와 공통 시각 기록은 생략한다. 기준표 적재는 지역 Station 운영 담당의 초기 입력·갱신 작업이다. NULL은 Y일 때 허용한다. 기본값 —는 지정 없음이다. 지역은 스키마로 구분하므로 업무 테이블마다 `tenant_id`를 반복하지 않는다. 모든 저장 코드의 허용값은 아래 값 목록으로 제한한다.

### 3.1 admin_area

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
|---|---|---|---|---|---|
| `district_code` | varchar(5) | N | — | 자치구 코드. 앞자리 0 유지 | 조회 02·03·05·11 / 기록 기준표 적재 |
| `admin_dong_code` | varchar(10) | N | — | 행정동 코드. 앞자리 0 유지 | 조회 02·03·05·11 / 기록 기준표 적재 |
| `district_name` | varchar(100) | N | — | 자치구 한글 명칭 | 조회 11 / 기록 기준표 적재 |
| `admin_dong_name` | varchar(100) | N | — | 행정동 한글 명칭 | 조회 11 / 기록 기준표 적재 |
| `is_active` | boolean | N | — | 신규 입력 시 유효한 조합인지 | 조회 02·03·05·11 / 기록 기준표 적재 |

- **PK** `(district_code, admin_dong_code)`. 두 값을 따로 검증하면 다른 자치구의 행정동도 들어갈 수 있어 복합키로 대조한다(D-STN-28).
- **DB 검사** 자치구는 숫자 5자리, 행정동은 숫자 10자리다. 두 한글 명칭은 각 1~100자이고 공백만 있으면 거절한다.
- **기준표 적재** 지역 Station 운영 담당이 지자체가 제공한 관할표를 등록 개시 전에 적재하고 변경본을 검증한 뒤 한 번에 갱신한다. 같은 활성 코드의 명칭이 서로 다르거나 중복·누락 등 검증 오류가 있으면 기존 기준표를 유지한다.
- **서비스 검증** 사라진 조합은 비활성으로 보존한다. 신규·위치·코드 변경 시 PK로 활성 조합을 확인한다. F-STN-11의 API-STN-18로 대여소가 없는 곳도 조회할 수 있다. 이름은 기준표에서만 관리하고 대여소 사본은 두 코드로 연결한다.

### 3.2 station

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
|---|---|---|---|---|---|
| `station_id` | varchar(40) | N | — | Station 발급. 소속 지자체 3자리와 소문자 UUIDv7을 붙임표로 연결한 40자 | 조회 01·02·04·05·06·07·08·10·11 / 기록 03·05 |
| `station_name` | text | N | — | 대여소 이름 | 조회 01·02·04·05·10·11 / 기록 02·03·05 |
| `address` | text | N | — | 표시 주소 | 조회 01·02 / 기록 02·03·05 |
| `latitude` | numeric(10,7) | N | — | 등록 위도. 비콘 반납 판정 기준 (-90~90) | 조회 01·02·04·05·10·11 / 기록 02·03·05 |
| `longitude` | numeric(10,7) | N | — | 등록 경도 (-180~180) | 조회 01·02·04·05·10·11 / 기록 02·03·05 |
| `district_code` | varchar(5) | N | — | 관할 자치구 | 조회 02·10·11 / 기록 02·03·05 |
| `admin_dong_code` | varchar(10) | N | — | 관할 행정동 | 조회 02·10·11 / 기록 02·03·05 |
| `rack_count` | integer | N | — | 거치대 수. 예측에 전달할 수용량 | 조회 01·02·10·11 / 기록 02·03·05 |
| `operating_hours` | text | Y | — | 운영시간 안내. 미제공 시 NULL | 조회 01·02 / 기록 02·03·05 |
| `closed_days` | text | Y | — | 휴무 안내. 미제공 시 NULL | 조회 01·02 / 기록 02·03·05 |
| `status` | varchar(24) | N | `WAIT_INSTALL` | 대여소 운영 상태 | 조회 01·02·05·07·10·11 / 기록 02·03·05·10 |
| `station_version` | bigint | N | `1` | 대여소·설치 내역의 최신 버전 | 조회 02·10·11 / 기록 02·03·05·10 |

- **PK** `station_id`. **FK** `(district_code, admin_dong_code) → admin_area`. 번호 앞 세 자리는 현재 지역과 일치해야 한다(R-STN-04·05).
- **검사** 이름·주소는 공백만 허용하지 않는다. 위도 −90~90, 경도 −180~180, 거치대 수·버전은 1 이상이다. 운영시간·휴무는 표시용이다. 운영 상태는 아래 값만 허용한다.
- **색인** `ix_stn_position (latitude, longitude) WHERE status IN ('OPERATING','PAUSED')`는 지도 범위 검색용이다(D-STN-12·24). 화면이 넓으면 전체 스캔과 비교한다. 이름 포함 검색은 선택 지역의 공개 지점에 적용한다. 단순 B-tree를 추가해 부분 문자열 검색이 빨라진다고 가정하지 않는다(D-STN-13).
- **일괄 충돌** `ix_stn_collision (latitude, longitude) WHERE status <> 'CLOSED'`로 같은 좌표의 후보를 찾고 이름을 직접 비교한다. 길이가 가변적인 이름 원문은 색인에 넣지 않는다. 지역 번호·앞뒤 공백을 뺀 이름·소수 7자리로 반올림한 좌표로 잠금 키를 만든다. 같은 조합의 동시 입력은 트랜잭션 자문 잠금으로 직렬화한다. 잠금을 획득한 뒤 별도 조회로 폐쇄되지 않은 기존 지점을 다시 확인한다. 직접 등록·수정도 같은 잠금 기준을 따르며 변경 전후 두 키가 필요하면 키 오름차순으로 잠근다. D-STN-27의 거절 기준은 일괄 등록에만 적용한다. 직접 등록과 수정까지 막는 전역 유일 제약은 두지 않는다.
- **서비스 검증** 폐쇄한 지점은 다시 열 수 없다. 같은 장소에 다시 등록할 때는 새 번호를 발급한다. 대여소 행을 잠근 뒤 관리자가 상세에서 확인한 버전과 현재 버전의 일치 여부, 이전 상태와 실제 변경 여부를 확인한다. 현재 값·변경 이력·발행 기록을 함께 저장한다. 최초 등록 때 재고 행도 만든다. 값이 그대로면 버전 증가와 발행 모두 생략한다(D-STN-09·15).
- **마지막 반납처** F-STN-02는 READ COMMITTED에서 지역 사본 1행을 먼저 잠근다. 중지·폐쇄는 FOR UPDATE, 나머지 변경은 FOR SHARE를 쓴다. 이후 이름·좌표 충돌 키, 지점 행 순으로 잠근다. 잠금을 얻은 다음 별도 쿼리로 대상 외 OPERATING 지점 중 설치 시각이 있고 철거 시각이 없는 비콘이 하나라도 연결된 곳이 있는지 확인한다. 설치 대기 폐쇄는 제외한다. 실제 상태 전환만 검사한다. 운영·일시 중지 지점의 중지·폐쇄에서 대체 지점이 없어도 되는 예외는 마지막 운영 지점의 긴급 일시 중지뿐이다. F-STN-10은 지역 공유 잠금 후 지점별로 설치·철거를 함께 검사한다. 거절하면 지점·이력·발행 기록 모두 변경하지 않는다(D-STN-30).

**값 목록**

| 컬럼 | 값 | 기능명세서의 이름 |
|---|---|---|
| `status` | `WAIT_INSTALL` | 설치 대기 |
| `status` | `OPERATING` | 운영 |
| `status` | `PAUSED` | 일시 중지 |
| `status` | `CLOSED` | 폐쇄 |

### 3.3 station_change

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
|---|---|---|---|---|---|
| `station_id` | varchar(40) | N | — | 변경된 지점 | 조회 03·11 / 기록 02·03·05·10 |
| `station_version` | bigint | N | — | 적용한 대여소 버전 | 조회 03·11 / 기록 02·03·05·10 |
| `status` | varchar(24) | N | — | 해당 버전의 운영 상태 | 조회 03 / 기록 02·03·05·10 |
| `changed_fields` | jsonb | N | — | 바뀐 값의 전후 쌍. 설치·철거 시 장치 번호와 지점 변경 포함. 해당 시 동일 현장 확인 또는 긴급 표시·중지 적용 번호 포함 | 기록 02·03·05·10 |
| `actor_type` | varchar(16) | N | — | 처리 주체 | 조회 03 / 기록 02·03·05·10 |
| `actor_ref` | varchar(40) | N | — | 관리자 번호 또는 자동 반영 작업 번호 | 조회 03 / 기록 02·03·05·10 |
| `registration_key` | varchar(80) | Y | — | 관리자 직접 등록의 요청 고유값. 최초 버전에만 저장 | 조회 03 / 기록 03 |
| `registration_hash` | varchar(64) | Y | — | 지역·경로·최초 등록 내용의 비교값. 공통 멱등 키 만료 후에도 유지 | 조회 03 / 기록 03 |
| `reason` | text | N | — | 변경 사유. 자동 등록과 설치는 처리 근거 기록 | 기록 02·03·05·10 |
| `changed_at` | timestamptz | N | — | 변경 반영 시각 | 조회 11 / 기록 02·03·05·10 |

- **PK** `(station_id, station_version)`. **FK** `station_id → station`. 지점별 PK 역순으로 변경 이력을 조회한다. 상태는 3.2의 값만 허용한다. 버전은 양수, 사유와 전후 기록은 비어 있을 수 없다(NF-STN-04).
- **사본 상세와 발행** F-STN-11 사본 대조용 조회는 지점 번호·현재 버전이 모두 일치하는 변경 이력의 `changed_at`을 `changedAt`으로, 현재 지점의 `station_name`을 `stationName`으로 읽는다. 비콘 목록까지 같은 조회 시점으로 맞춘다. 이력이 없으면 현재 시각을 채우거나 해당 지점을 누락하지 않고 조회를 실패 처리한다. 등록·수정·비콘 변경 시 이 두 값을 해당 버전의 EV-STN-01 본문에도 함께 저장한다. 재발행 때 최신 이름이나 발송 시각으로 교체하지 않는다(D-STN-34).
- **유일 제약** `uq_schg_registration (actor_ref, registration_key) WHERE registration_key IS NOT NULL`. 관리자 직접 등록(`ADMIN`의 버전 1)은 설치 대기 상태로 요청 키(UUIDv7)와 공통 규격 10장의 요청 해시(16진수 64자)를 함께 보존한다. 다른 변경에는 둘 다 NULL이다. 동시 등록이 충돌하면 지점·재고·이력·발행을 모두 롤백하고 최초 이력과 해시를 대조한다. 같은 내용이면 이후 수정·폐쇄와 무관하게 최초 번호·상태·버전을 반환한다(F-STN-03 E1, NF-STN-03).
- 변경된 항목의 조합이 달라 전후 증빙에만 JSON을 쓴다. 지점의 현재 이름과 좌표 등 기본 정보는 3.2에 둔다. 적용 시각은 이력의 `changed_at`을 쓴다. 한 지점의 동시 교체는 최종 버전 한 건으로 기록한다. 대량 이벤트와 일반 이벤트는 같은 버전을 기준으로 정렬한다(D-STN-15·26).

**값 목록**

| 컬럼 | 값 | 기능명세서의 이름 |
|---|---|---|
| `actor_type` | `ADMIN` | 관리자 직접 변경 |
| `actor_type` | `IMPORT` | Integration이 전달한 자료의 자동 반영 |

### 3.4 station_inventory

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
|---|---|---|---|---|---|
| `station_id` | varchar(40) | N | — | 대여소 번호 | 조회 01·02·06·07 / 기록 03·05 |
| `available_count` | integer | N | `0` | 마지막 정상 수량. 최초 등록 때는 0 | 조회 01·02·06·07 / 기록 03·05·06 |
| `stock_revision` | bigint | Y | — | Rental 반영 차수. 첫 변경 전 NULL | 조회 01·02·06 / 기록 06 |
| `is_recounted` | boolean | N | `false` | 현재 차수에서 Rental의 다시 보내기 표시를 확인했는지 | 조회 06 / 기록 06 |
| `stock_changed_at` | timestamptz | Y | — | Rental에서 수량을 바꾼 시각. 최초 등록 시 NULL | 조회 01·02 / 기록 06 |
| `applied_at` | timestamptz | N | — | Station이 저장한 시각. 초기에는 등록 시각 | 조회 01·02 / 기록 03·05·06 |
| `conflict_revision` | bigint | Y | — | 같은 차수의 수량이 충돌한 경우 그 차수 | 조회 01·02·06·07 / 기록 06 |
| `required_revision` | bigint | Y | — | 누락·저장이 실패한 차수 중 복구해야 하는 최댓값 | 조회 01·02·06·07 / 기록 06 |

- **PK·FK** `station_id → station`. 시민·관리자·활성화 점검이 같은 한 행을 읽는다. 최신 수량만 갖고 전체 재고 이력을 만들지 않는다(D-STN-06·11·16).
- **검사** `available_count >= 0`. 초기에는 차수·원본 시각이 모두 NULL이고 수량은 0, 재계산 확인은 false다. 이후에는 양수 차수와 원본 시각이 모두 필수다. 충돌 차수는 재계산 전 현재 차수와 같아야 한다. 복구할 차수는 양수이고 현재 차수 이상이다. 거치대 수는 수량의 상한이 아니다. 실제 0대와 등록 시 0대를 구분한다(R-STN-02).
- **지연 표시** 두 복구 차수 중 하나라도 남아 있으면 현재 수량을 숨긴다. 충돌 내역과 누락·저장 실패의 원인은 3.12에 보관한다. 오래된 시각이나 일시적인 조회 실패를 갱신 지연으로 저장하지 않는다.
- **동시성** 재고 한 행을 잠그고 차수를 비교한다. 더 큰 차수로 교체할 때만 `is_recounted`를 새 통지의 표시로 초기화한다. 이전 차수는 무시한다. 같은 차수의 충돌은 Rental이 다시 세어 보낸 표시가 있거나 더 높은 차수가 와야 해소한다. 같은 차수라도 새 이벤트 번호의 재계산이면 `is_recounted`를 true로 바꾸고 충돌을 지운다. 뒤늦은 같은 차수의 일반 통지는 무시한다(D-RNT-155). 같은 차수·같은 수량이면 두 시각을 바꾸지 않는다. 누락·저장 실패는 확인된 최고 차수 이상이 정상 반영돼야 해제한다. 12차 충돌이 풀려도 13차 저장 실패가 남으면 여전히 지연이다(D-STN-22).

### 3.5 beacon

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
|---|---|---|---|---|---|
| `beacon_id` | varchar(40) | N | — | 지자체 3자리와 지역 고유 번호를 합친 고정값 | 조회 02·04·07·10·11 / 기록 10 |
| `station_id` | varchar(40) | Y | — | 설치된 지점. 미설치만 NULL, 철거 후에도 마지막 지점 보존 | 조회 01·02·04·07·10·11 / 기록 10 |
| `installed_at` | timestamptz | Y | — | 처음 설치를 반영한 시각 | 조회 01·02·04·07·10·11 / 기록 10 |
| `removed_at` | timestamptz | Y | — | 철거를 반영한 시각. 철거 전 NULL | 조회 01·02·04·07·10·11 / 기록 10 |

- **PK** `beacon_id`. **FK** `station_id → station`. 지역 접두어와 붙임표·장치 번호를 검증한다. 같은 번호 재등록은 기존 결과를 반환한다. 철거한 번호는 복구하거나 재사용할 수 없어 설치 기간은 장치당 최대 하나다. 설치 이력을 장치 행에 보존하고 상태는 아래 조건으로 계산한다(D-STN-05·08·10·19).
- **DB 검사** 아래 세 조합만 허용하며 철거 시각은 설치 시각 이상이다.
- **서비스 검증** F-STN-10이 잠금 후 이전 상태와 대조해 설치된 지점·설치 시각 변경과 철거한 번호의 재설치를 막는다. 반납 좌표는 대여소에서 읽는다.
- **색인** `ix_beacon_current (station_id, beacon_id) WHERE removed_at IS NULL AND station_id IS NOT NULL`. 현재 설치 목록과 활성화 점검에 쓴다(D-STN-11·25). 번호 단건 조회도 PK 조회 후 현재 설치 여부를 확인한다.
- **교체** 지점과 장치를 번호순으로 잠그고 같은 지점의 행은 묶음이 달라도 합산한다. 무효 행을 뺀 결과가 운영·일시 중지 지점의 마지막 장치를 없애면 해당 지점 변경 전체를 거부한다. 최초 설치는 설치 대기만 운영으로 바꾼다. 실제 새 설치 때만 열린 점검을 모두 닫는다(D-STN-07·09, F-STN-10 E2~E4).

**값 목록**

| 컬럼 | 값 | 기능명세서의 이름 |
|---|---|---|
| 계산값 | `UNINSTALLED` | 미설치. 지점·설치·철거 시각 없음 |
| 계산값 | `INSTALLED` | 설치. 지점·설치 시각만 있음 |
| 계산값 | `REMOVED` | 철거. 지점·두 시각 모두 있음 |

### 3.6 beacon_inspection

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
|---|---|---|---|---|---|
| `inspection_id` | varchar(40) | N | — | 점검 건 번호. 알림의 업무 번호와 원인 번호 | 조회 04·08·10 / 기록 08 |
| `station_id` | varchar(40) | N | — | 점검 대상 지점 | 조회 04·08·10 / 기록 08 |
| `inspection_date` | date | N | — | Rental이 정한 점검 기준일 | 조회 04·08 / 기록 08 |
| `issue_type` | varchar(24) | N | — | 이상 종류 | 조회 04 / 기록 08 |
| `case_count` | integer | N | — | Rental이 집계한 건수 | 조회 04 / 기록 08 |
| `evidence` | jsonb | N | — | Rental 원본 근거. 화면은 기준일·이상 종류·건수로 요약하며 원문은 화면·알림에서 제외 | 기록 08 |
| `received_at` | timestamptz | N | — | 최초 접수 시각. 재처리 때 유지 | 조회 04·08 / 기록 08 |
| `is_prior_open` | boolean | N | — | 접수 직전 같은 지점에 미해결 건이 있었는지 | 조회 08 / 기록 08 |
| `status` | varchar(12) | N | `OPEN` | 처리 상태 | 조회 04·08·10 / 기록 04·08·10 |
| `resolution` | varchar(20) | Y | — | 종료 결과. 열림이면 NULL | 조회 04 / 기록 04·10 |
| `memo` | text | Y | — | 관리자 처리 메모. 자동 교체 시 NULL | 기록 04 |
| `closed_by` | varchar(40) | Y | — | 관리자 번호 또는 자동 설치 작업 번호. 열림이면 NULL | 기록 04·10 |
| `closed_at` | timestamptz | Y | — | 처리 완료 시각. 열림이면 NULL | 조회 04 / 기록 04·10 |

- **PK** `inspection_id`. **FK** `station_id → station`. **유일 제약** `uq_inspect_day (station_id, inspection_date)`. 날짜가 바뀐 뒤 같은 기준일의 통지가 와도 종료한 건을 다시 열지 않는다. 점검은 지점 단위이므로 특정 비콘 번호를 필수로 받지 않는다(D-STN-17·29).
- **검사** 이상 종류는 먼저 충족된 하나만 쓴다. 건수는 양수, 근거는 빈 값이 아닌 JSON 객체다(D-RNT-156). 열림일 때 네 종료 항목은 모두 NULL이다. 종료 시 결과·처리 주체·종료 시각이 필요하다. 관리자 결과이면 메모도 필수다. 종료 시각은 최초 접수보다 빠를 수 없다.
- **색인과 동시성** `ix_inspect_open (station_id, received_at) WHERE status = 'OPEN'`으로 열린 건을 확인한다. 접수·수동 종료·자동 종료 모두 같은 지점 행을 먼저 잠근다. 직전 미해결 여부는 접수 때 한 번만 판단한다. 점검 근거 요약은 inspection_date·issue_type·case_count로 만들며 원본 evidence를 관리 화면에 전달하지 않는다(D-STN-32). EV-STN-02 발행 기록과 같은 트랜잭션에서 저장해 두 Pod가 동시에 첫 건으로 처리하지 못하게 한다(D-STN-29).

**값 목록**

| 컬럼 | 값 | 기능명세서의 이름 |
|---|---|---|
| `status` | `OPEN` / `CLOSED` | 열림 / 종료 |
| `issue_type` | `NO_BEACON` / `UNVERIFIED` | 비콘 없는 임시잠금 / 비콘 확인 불가 |
| `resolution` | `NO_ISSUE` / `OTHER` | 이상 없음 / 기타 |
| `resolution` | `REPLACED` | 비콘 교체. 보조 장치 추가 포함 |

### 3.7 import_job

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
|---|---|---|---|---|---|
| `job_id` | varchar(40) | N | — | Integration이 부여한 작업 번호 | 조회 05·10 / 기록 05·10 |
| `submission_id` | varchar(40) | N | — | 제출 번호. 다른 서비스 테이블과 연결하지 않음 | 조회 05·10 / 기록 05·10 |
| `stage` | varchar(24) | N | — | 작업 단계 | 조회 05·10 / 기록 05·10 |
| `batch_count` | integer | N | — | 첫 묶음에서 확정한 전체 묶음 수 | 조회 05·10 / 기록 05·10 |
| `received_at` | timestamptz | N | — | 최초 접수 시각 | 기록 05·10 |

- **PK** `job_id`. **유일 제약** `uq_ijob_submission (submission_id)`. 대여소와 자전거는 서로 다른 서비스에서 처리하고 비콘 목록과 매핑은 각각 별도 제출이어서 Station은 한 제출에 한 작업만 받는다. **검사** `batch_count > 0`. 작업의 제출 번호·단계·전체 묶음 수는 불변이다. 처음 접수할 때 첫 묶음과 함께 만든다. PK로 결과를 찾고 마지막 순번은 3.10의 PK 역순으로 얻는다(D-STN-07·14).
- 같은 작업 번호의 다른 요청은 거절한다. 모든 묶음이 도착하기 전에는 업무 저장을 시작하지 않는다. 종료 이후에도 접수 여부와 결과는 조회할 수 있다(S1).

**값 목록**

| 컬럼 | 값 | 기능명세서의 이름 |
|---|---|---|
| `stage` | `STATION` / `BEACON` / `MAPPING` | 대여소 / 비콘 목록 / 설치 매핑 |

### 3.8 import_batch

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
|---|---|---|---|---|---|
| `job_id` | varchar(40) | N | — | 작업 번호 | 조회 05·10 / 기록 05·10 |
| `batch_no` | integer | N | — | 작업 안에서 1부터 부여한 묶음 번호 | 조회 05·10 / 기록 05·10 |
| `body_hash` | varchar(64) | N | — | 행 순서를 포함한 묶음 비교값. SHA-256 소문자 16진수 64자 | 조회 05·10 / 기록 05·10 |
| `received_at` | timestamptz | N | — | 해당 묶음을 처음 접수한 시각 | 기록 05·10 |

- **PK** `(job_id, batch_no)`. **FK** `job_id → import_job`. 1부터 전체 묶음 수까지 허용한다. 작업을 잠그고 동일 묶음의 내용과 행 순서를 비교한다. 같은 번호·같은 내용은 성공으로 답한다(D-STN-07·14).
- 묶음과 원본 행을 함께 저장한다. 묶음당 최대 5,000행이며 PK만으로 누락된 묶음 번호를 찾는다. 지역·작업 번호와 단계·제출 번호·묶음 번호·전체 묶음 수·입력 행을 포함한 요청을 정규화해 `body_hash`를 계산한다. JSON 객체의 필드명은 정렬하고 숫자 표기를 통일하되 배열은 수신 순서를 보존한다. 같은 묶음의 비교값이 다르면 거절한다. 같더라도 원본 행 번호와 저장된 입력값을 함께 대조한다(S1 E1).

### 3.9 import_row

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
|---|---|---|---|---|---|
| `job_id` | varchar(40) | N | — | 작업 번호 | 조회 05·10 / 기록 05·10 |
| `row_no` | integer | N | — | Integration의 CSV 원본 행 번호. 헤더 1행, 첫 데이터 2행. 따옴표 안의 줄바꿈은 같은 행 | 조회 05·10 / 기록 05·10 |
| `batch_no` | integer | N | — | 입력이 도착한 묶음 | 조회 05·10 / 기록 05·10 |
| `source_key` | text | N | — | 원본 대여소 식별값 또는 전체 고정 비콘 번호 | 조회 05·10 / 기록 05·10 |
| `target_station_id` | varchar(40) | Y | — | 설치 매핑의 입력 지점 번호. 그 외 NULL | 조회 10 / 기록 10 |
| `action` | varchar(12) | Y | — | 설치 매핑의 구분. 그 외 NULL | 조회 10 / 기록 10 |
| `source_fields` | jsonb | Y | — | 대여소 등록 전 검증된 이름·주소·좌표·코드·거치대 등. 장치 행은 NULL | 조회 05 / 기록 05 |

- **PK** `(job_id, row_no)`. **복합 FK** `(job_id, batch_no) → import_batch`. **유일 제약** `uq_irow_source (job_id, source_key)`로 같은 작업 안의 원본 중복을 막는다. 다른 제출의 같은 원본값으로 기존 대여소를 자동 연결하지 않는다(D-STN-14·27, F-STN-05).
- **검사** 원본 행 번호는 2 이상이고 JSON을 해석한 필드에 널 문자(U+0000)가 있으면 저장 전에 요청을 거절한다. `source_key`는 앞뒤 공백을 뺀 UTF-8 1~2,048바이트다. 비콘은 더 좁은 고정 번호 규칙도 적용한다. 등록할 대여소는 비어 있지 않은 원본 객체가 필요하다. 매핑만 지점·동작이 필수다. 접수 때 작업 단계와 행 구성을 함께 확인한다. 입력 번호에 자산 FK를 걸면 미등록 대여소 행의 거절 근거를 남기지 못한다. 실제 반영 전에 별도로 검증한다(F-STN-10 E3).
- **색인** `ix_irow_target (job_id, target_station_id) WHERE target_station_id IS NOT NULL`. 같은 대여소의 설치·철거를 여러 묶음에 걸쳐 모은다(D-STN-07).

**값 목록**

| 컬럼 | 값 | 기능명세서의 이름 |
|---|---|---|
| `action` | `INSTALL` / `REMOVE` | 설치 / 철거 |

### 3.10 import_attempt

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
|---|---|---|---|---|---|
| `job_id` | varchar(40) | N | — | 작업 번호 | 조회 05·10 / 기록 05·10 |
| `resume_seq` | bigint | N | — | 최초 0, 재개 시 Integration이 지정한 순번 | 조회 05·10 / 기록 05·10 |
| `status` | varchar(20) | N | — | 이번 실행의 진행 상태 | 조회 05·10 / 기록 05·10 |
| `accepted_at` | timestamptz | N | — | 접수한 시각 | 조회 05·10 / 기록 05·10 |
| `ended_at` | timestamptz | Y | — | 이번 실행을 마감한 시각. 진행 중 NULL | 조회 05·10 / 기록 05·10 |

- **PK** `(job_id, resume_seq)`. **FK** `job_id → import_job`. 순번은 0 이상이며 묶음 수신 중은 0만 허용한다. 종료 시각은 접수 시각 이상이다. 완료·종료 차단으로 마감할 때만 종료 시각을 기록한다(D-STN-14).
- 작업 행을 잠그고 마지막 접수 순번을 확인한다. 재개 대상은 3.11의 행 집합으로 고정한다. 같은 순번으로 다른 행을 보내면 거절하고 이전 순번은 재실행하지 않는다. 새 순번은 앞 실행을 마치고 미등록 확인과 원인 해소가 끝난 행만 1~5,000개씩 받는다. 새 순번에 기존 성공 행이 하나라도 섞이면 요청 전체를 거절하며 실행·결과를 추가하지 않는다. Integration은 거절된 순번을 다시 쓰지 않는다. 기존 결과를 모두 대조한 뒤 원인이 해소된 미등록 행만 새 순번으로 요청한다. 남은 대상이 없으면 재개하지 않는다. 같은 지점의 미등록 교체 행은 한 순번에 둔다. 접수 순번 사이에 거절로 생긴 빈 번호는 허용한다. 묶음 누락은 재개와 구분한다(S1).
- **색인** `ix_attempt_wait (accepted_at) WHERE status IN ('READY','RUNNING','HELD')`는 중단된 작업 검색용이다. **유일 제약** `uq_attempt_active (job_id) WHERE ended_at IS NULL`은 한 작업의 진행 중 실행을 한 건으로 제한한다. 작업의 한 처리 단위마다 3.13의 종료 차단을 확인하고 작업 행을 잠근다. 두 Pod 모두 잠금 뒤 현재 순번·행 결과를 다시 읽는다. 미완료 단위의 실행 중 표시는 자산·행 결과와 같은 트랜잭션에서만 바꾼다. Pod 중단으로 세션이 종료되면 미확정 저장은 롤백되고 잠금이 풀린다. 새 처리자는 잠금을 얻은 뒤 기존 성공을 제외하고 같은 순번을 복구한다. 진행 중인 저장은 실제 저장 트랜잭션 기준으로 확인한다. 실행 상태가 RUNNING이어도 잠금 해제 후 실제 종료 차단을 확인했다면 재개하지 않고 남은 결과를 대조한다. 같은 지점의 교체는 한 단위다. 확인 보류는 원인 해소 뒤에만 복구한다(D-STN-14·26).

**값 목록**

| 컬럼 | 값 | 기능명세서의 이름 |
|---|---|---|
| `status` | `RECEIVING` / `READY` | 묶음 수신 중 / 실행 대기 |
| `status` | `RUNNING` / `HELD` | 처리 중 / 확인 보류 |
| `status` | `FINISHED` / `BLOCKED` | 결과 확정 / 운영 종료로 추가 처리 차단 |

### 3.11 import_result

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
|---|---|---|---|---|---|
| `job_id` | varchar(40) | N | — | 작업 번호 | 조회 05·10 / 기록 05·10 |
| `resume_seq` | bigint | N | — | 해당 실행 순번 | 조회 05·10 / 기록 05·10 |
| `row_no` | integer | N | — | CSV 원본 행 번호 | 조회 05·10 / 기록 05·10 |
| `status` | varchar(16) | N | `PENDING` | 해당 시도의 행별 상태 | 조회 05·10 / 기록 05·10 |
| `issued_station_id` | varchar(40) | Y | — | 대여소 등록 성공 시 발급 번호. 비콘 작업은 원본 고정 번호로 확인 | 조회 05 / 기록 05 |
| `beacon_status` | varchar(16) | Y | — | 비콘 목록과 매핑 성공 당시 상태. 이후 설치·철거해도 유지 | 조회 10 / 기록 10 |
| `failure_reason` | text | Y | — | API-STN-13의 실패·종료 차단·확인 보류 사유 코드 | 조회 05·10 / 기록 05·10 |
| `finished_at` | timestamptz | Y | — | 실제 결과를 확정한 시각. 미확정이면 NULL | 기록 05·10 |

- **PK** `(job_id, resume_seq, row_no)`. **FK** `(job_id, resume_seq) → import_attempt`, `(job_id, row_no) → import_row`, `issued_station_id → station`. 행에 속하는 실행과 원본의 작업 번호가 반드시 일치한다.
- **유일 제약** `uq_result_station (issued_station_id) WHERE issued_station_id IS NOT NULL`로 같은 발급 번호가 다른 등록 행에 붙지 않게 한다(F-STN-05, D-STN-14). `uq_result_success (job_id, row_no) WHERE status = 'SUCCEEDED'`로 재개 횟수와 관계없이 성공을 한 번만 기록한다. 이미 성공한 행의 번호는 최초 결과에서 읽는다. 실제 자산 변경·성공 결과·필요한 발행 기록을 함께 저장한다(D-STN-14·19).
- **색인** `ix_result_latest (job_id, row_no, resume_seq DESC)`. 원본 순서로 각 행의 최신 결과를 읽는다. 커서의 작업·재개 순번이 달라지면 첫 행부터 다시 읽는다(D-STN-07·14).
- **검사** 성공 시 발급 번호와 비콘 상태 중 하나만 허용한다. 저장 시 작업 단계와 대조해 대여소 등록은 발급 번호, 비콘 목록·설치 매핑은 비콘 상태를 기록한다. 그 외 결과에는 둘 다 NULL이다. 실패·최종 미등록·확인 보류만 각 상태에 해당하는 사유 코드가 필수다. 성공·실패·최종 미등록만 완료 시각을 갖는다. 진행 중에는 실패로 단정하지 않는다. 종료 확정·추가 저장 차단·진행 중 저장 0건·기존 성공 없음이 모두 확인될 때만 미등록으로 답한다. 일부 묶음만 접수한 경우에도 해당 단계의 모든 행이 이 조건을 만족해야 단계 전체 미등록으로 답한다(S1 E2).

**값 목록**

| 컬럼 | 값 | 기능명세서의 이름 |
|---|---|---|
| `status` | `PENDING` / `RUNNING` / `HELD` | 대기 / 처리 중 / 확인 보류 |
| `status` | `SUCCEEDED` / `FAILED` / `NOT_REGISTERED` | 성공 / 실패 / 최종 미등록 |
| `beacon_status` | `UNINSTALLED` / `INSTALLED` / `REMOVED` | 처리 당시 미설치 / 설치 / 철거 |
| `failure_reason` | `STN_ROW_HELD` / `STN_WRITE_BLOCKED` | 확인 보류 / 종료로 최종 미등록 |
| `failure_reason` | `STN_STATION_DUPLICATE` / `STN_AREA_MISMATCH` | 지점 중복 / 행정구역 오류 |
| `failure_reason` | `STN_BEACON_REGION_MISMATCH` / `STN_BEACON_UNAVAILABLE` | 비콘 소속 불일치 / 장치 사용 불가 |
| `failure_reason` | `STN_MAPPING_TARGET_INVALID` / `STN_MAPPING_STATION_NOT_FOUND` / `STN_LAST_BEACON_REQUIRED` | 대상 지점 오류 / 미등록 지점 / 마지막 비콘 유지 필요 |

### 3.12 deferred_event

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
|---|---|---|---|---|---|
| `event_id` | uuid | N | — | 원래 이벤트 식별값 | 조회 06·08 / 기록 06·08 |
| `event_type` | varchar(16) | N | — | 수신 종류 | 조회 06·08 / 기록 06·08 |
| `reported_region` | varchar(10) | Y | — | 메시지에 들어 있던 지역 원문. 값이 빠졌다면 NULL | 기록 06·08 |
| `reported_station_id` | varchar(40) | Y | — | 원래 지점 번호. 누락 시 NULL | 조회 06·08 / 기록 06·08 |
| `stock_revision` | bigint | Y | — | 재고 메시지 차수. 해당하지 않거나 확인 불가 시 NULL | 조회 06 / 기록 06 |
| `inspection_date` | date | Y | — | 점검 메시지의 기준일. 해당하지 않거나 누락 시 NULL | 조회 08 / 기록 08 |
| `event_body` | jsonb | N | — | 다시 처리할 수 있도록 보관한 원문과 원래 수량 | 조회 06·08 / 기록 06·08 |
| `previous_count` | integer | Y | — | 같은 차수 충돌 시 보존한 기존 수량 | 기록 06 |
| `failure_reason` | text | N | — | 실패·확인 보류의 근거 | 조회 06·08 / 기록 06·08 |
| `status` | varchar(16) | N | `PENDING` | 복구 상태 | 조회 06·08 / 기록 06·08 |
| `resolved_at` | timestamptz | Y | — | 복구·최신 자료 대체·반영 불가를 확정한 시각 | 기록 06·08 |

- **PK** `event_id`. 등록이 확인되지 않은 지점의 통지도 보존해야 하므로 지점 FK를 두지 않는다. 잘못 온 지역 표시는 증빙용으로만 쓴다. 새 지점이나 점검을 임의로 만들지 않는다(D-STN-17).
- **검사** 대기일 때만 처리 확정 시각이 NULL이다. 지점 확인·저장 장애가 회복되면 재처리한다. 소속 오류·불완전한 원문·지점 등록 불가가 확인되면 `UNPROCESSABLE`로 마감해 다시 읽지 않는다. 자산 추가 차단 후 진행 중인 저장이 0건이고 원본에도 해당 지점이 없으면 등록 불가로 확정한다. 단순 조회 실패나 지연은 제외한다. 점검 요청은 보완 재발행이 없다(D-RNT-156). 과도하게 긴 식별값은 별도 검색 컬럼을 NULL로 두고 원문을 보존한다. 재고 충돌 시 기존 수량과 수신 수량을 함께 남긴다. DB 자체가 응답하지 않아 원문도 남기지 못했다면 수신 처리를 완료하지 않는다.
- **색인** `ix_deferred_station (reported_station_id, event_type, stock_revision) WHERE status = 'PENDING'`. 등록 확인·장애 해소 후 해당 지점의 원래 차수·기준일로 복구한다. 두 Pod의 재처리도 3.4·3.6에서 중복을 차단한다(D-STN-17·22).

**값 목록**

| 컬럼 | 값 | 기능명세서의 이름 |
|---|---|---|
| `event_type` | `EV-RNT-05` / `EV-RNT-09` | 대여소별 재고 변경 / 비콘 점검 필요 |
| `status` | `PENDING` / `APPLIED` / `SUPERSEDED` / `UNPROCESSABLE` | 복구 대기 / 반영 완료 / 최신값으로 대체 / 반영 불가 |

### 3.13 tenant_snapshot

| 컬럼 | 타입 | NULL | 기본값 | 뜻 | 쓰는 기능 |
|---|---|---|---|---|---|
| `singleton_key` | smallint | N | `1` | 한 지역에 한 행을 보장하는 내부 키. 중지·폐쇄는 이 행을 먼저 FOR UPDATE로 잠근 뒤 별도 조회로 대체 반납처 확인 | 조회 01·02·03·05·10·12 / 기록 12 |
| `current_status` | varchar(20) | Y | — | 현재 확정된 상태. 상태를 받기 전 NULL | 조회 02·12 / 기록 12 |
| `current_flags` | jsonb | Y | — | 현재 적용 번호의 Tenant 판정값 묶음 | 조회 12 / 기록 12 |
| `applied_no` | bigint | Y | — | 실제 적용된 변경 번호 | 조회 02·12 / 기록 12 |
| `applied_at` | timestamptz | Y | — | Tenant가 확정한 실제 적용 시각 | 조회 12 / 기록 12 |
| `latest_change_no` | bigint | Y | — | 예정의 교체·취소를 포함해 처리한 최신 변경 번호 | 조회 12 / 기록 12 |
| `reservation_no` | bigint | Y | — | 남은 유효한 예약 번호. EV-TNT-02의 예약 번호(예약을 등록한 변경 번호, 숫자). 없으면 NULL | 조회 12 / 기록 12 |
| `scheduled_status` | varchar(20) | Y | — | 예정 상태 | 조회 12 / 기록 12 |
| `scheduled_flags` | jsonb | Y | — | 예약한 판정값 묶음 | 조회 12 / 기록 12 |
| `scheduled_at` | timestamptz | Y | — | 예정 적용 시각 | 조회 12 / 기록 12 |
| `ended_at` | timestamptz | Y | — | 최초로 확인한 실제 운영 종료 시각 | 조회 02·03·05·10·12 / 기록 12 |
| `blocked_at` | timestamptz | Y | — | Station이 신규 자산 저장을 막기 시작한 시각 | 조회 03·05·10·12 / 기록 12 |
| `region_name` | text | Y | — | 지자체 이름. 상태와 별개로 갱신 | 조회 01·12 / 기록 12 |
| `info_change_no` | bigint | Y | — | 이름에 적용된 정보 변경 번호 | 조회 12 / 기록 12 |
| `is_name_conflict` | boolean | N | `false` | 현재 정보 변경 번호에서 이름 충돌을 확인하고 EV-STN-03 발행 기록을 저장했는지 | 조회 12 / 기록 12 |

- **PK** `singleton_key`, **검사** `singleton_key = 1`. 상태와 이름이 따로 오므로 각 묶음은 처음 받을 때까지 비워 둔다. 현재 상태·판정값·적용 번호·적용 시각·최신 변경 번호는 함께 채우고 `applied_no <= latest_change_no`를 지킨다. 예약 4개 값과 이름·정보 번호도 각 묶음 안에서 함께 입력하거나 비운다. 예약 번호는 Tenant 원본의 범위(0~9,007,199,254,740,991)를 따른다. 현재 상태 다섯 가지 중 예약 대상은 운영 중지(`PAUSED`)와 운영 종료(`ENDED`)뿐이다. 적용·변경 번호는 양수이며 예약은 현재 상태가 확인된 종료 전 지역에만 허용한다. 이름 충돌 표시는 이름이 있을 때만 가능하다. 한 행이므로 추가 색인은 없다(D-STN-23).
- **종료** 최초 요청 전 사본 한 행을 확보한다. 상태가 없으면 F-STN-12에서 원본과 먼저 대조한다. 자산 접수·저장은 사본 행에 공유 잠금을 잡고 차단 여부를 다시 확인한 뒤 결과까지 함께 저장한다. 실제 종료 적용은 같은 행을 배타 잠금으로 갱신해 진행 중인 저장이 끝난 뒤 종료·차단 시각을 남긴다. 진행 중인 저장 수를 확인하지 못했다면 차단 확정 전에는 NULL, 확정 후에는 조회 실패(503)로 답한다. 진행 중인 저장이 없음을 확인한 경우에만 0건으로 답한다. 늦은 활성 통지나 예약 취소로 차단을 풀지 않는다. 같은 기관도 새 지역은 새 스키마를 사용한다(D-STN-01·04).
- **긴급 중지** 지자체 MASTER가 마지막 반납처를 긴급 중지할 때만 잠금 전 F-TNT-14에서 운영 중지 확정을 확인한다. 지역 행을 잠근 뒤 같은 적용 번호와 중지 상태인지 재검사한다. 예정·상태 불명·종료·불일치는 허용하지 않는다. F-STN-01은 화면 범위와 무관한 관내 반납처 유무와 지점 목록을 하나의 조회 시점으로 맞춘다(D-STN-30·31).
- **예정과 이름** 더 큰 변경 번호의 예약 등록·교체·취소는 예약 4개 값을 통지의 예정으로 통째로 바꾸고, 예정이 없으면 함께 비운다. 닫힌 예약 번호가 달라도 교체한다. 통지의 적용 번호(적용 확정은 직전 적용 번호)와 변경 전 사본의 현재 적용 번호가 다르면 원본을 대조한다(D-STN-33). 이름은 더 큰 정보 변경 번호일 때만 덮어쓴다. 같은 번호의 다른 이름은 대조에서 충돌로 남기고 일반 변경이나 정정으로 더 큰 번호를 반영할 때 해소한다(D-STN-23).
- **이름 충돌 통지** 운영 종료 뒤에도 철거 전까지 F-TNT-15로 자기 지역 한 건을 대조한다. 행을 잠근 뒤 `info_change_no`와 `region_name`을 다시 비교한다. 번호가 같은데 이름이 다르고 `is_name_conflict`가 false일 때만 true로 바꾸고 EV-STN-03을 `outbox_event`에 함께 저장한다. 전송 재시도는 같은 이벤트 번호를 쓴다. 더 큰 번호를 적용할 때 표시를 지운다. 새 번호를 먼저 저장했다면 과거 번호의 충돌을 기록하지 않는다. 정정한 번호에서도 같은 조건으로 한 번 통지한다. 정정 이력과 재발 경보는 Tenant가 관리한다(D-TNT-48).

**값 목록**

| 컬럼 | 값 | 기능명세서의 이름 |
|---|---|---|
| `current_status` / `scheduled_status` | `REGISTERED` / `READY` / `ACTIVE` | 등록 대기 / 준비 / 활성 |
| `current_status` / `scheduled_status` | `PAUSED` / `ENDED` | 운영 중지 / 운영 종료 |

## 4. 다른 서비스의 사본

| 테이블 | 원본 서비스 | 받는 이벤트 | 버전 컬럼 | 대조 기능 |
|---|---|---|---|---|
| `station_inventory` | 지역 Rental | EV-RNT-05 대여소별 재고 변경 | `stock_revision` | F-STN-06 대여소별 재고 반영. F-RNT-30의 재계산 확인 표시와 새 차수 사용 |
| `tenant_snapshot` | Tenant | EV-TNT-02 지자체 상태 변경 | `latest_change_no`, `applied_no` | F-STN-12에서 F-TNT-14 지자체 최신 상태 확인. 재시작·누락·모순 및 일일 대조 |
| `tenant_snapshot` | Tenant | EV-TNT-03 지자체 이름 등 기본 정보 변경 | `info_change_no` | F-STN-12에서 F-TNT-15 지자체 기본 정보 목록 조회로 매일 자기 지역 대조 |

- 시민 지도는 Tenant만 쓰는 Redis의 지역 상태·노출 여부를 참고한다. 없거나 모순이면 F-TNT-14로 확인한다. 자산 직접 등록 직전에는 Station이, 파일 등록 작업 직전에는 Integration이 허용 여부를 확인한다. 재고를 Redis에 별도 저장하지 않는다(R-STN-01~03).
- EV-RNT-09로 접수한 점검은 Station의 자체 업무다. 개별 자전거 상태, 잠금 GPS, 포화도와 마일리지 결과는 사본으로 만들지 않는다. 사본 조회 서비스에는 F-STN-11로 지점의 번호·버전 및 요청한 상세를 제공한다(D-STN-02·05·20·25).

## 5. 공통 테이블

공통 멱등 키를 사용하는 경우 검증된 호출 주체를 `actor_type`과 `actor_id`로 구분하고, 대상 지자체와 경로 변수를 요청 해시에 포함한다. 업무 유일 제약과 재판정 기준은 해당 기능 정의를 따른다(공통 3장·7.2·10장).

| 공통 테이블 | 쓰는지 | 쓰임 |
|---|---|---|
| `outbox_event` | 사용 | EV-STN-01 대여소 변경과 EV-STN-02 비콘 점검 접수를 업무 저장과 같은 트랜잭션에 넣는다(D-STN-15·29). F-STN-12의 EV-STN-03 이름 사본 충돌 통지도 같은 방식으로 기록한다(D-STN-23). |
| `processed_event` | 사용 안 함 | 공통 규격 7장에 따라 재고는 지점·차수·재계산 표시, 점검은 지점·기준일 유일 제약, 지역 사본은 상태·정보 변경 번호로 중복을 판별한다. 미처리 통지는 3.12에서 복구한다(D-STN-17·22·23·29). |
| `idempotency_key` | 사용 | F-STN-03 직접 등록은 요청자·기능·요청 고유값으로 중복 발급을 막는다. 성공과 최종 거절만 고정하며 일시적 불허·장애는 재판정한다. 공통 키 만료 후에도 3.3의 최초 등록 이력으로 성공을 대조한다. 같은 키에 다른 내용은 거절한다. 파일은 접수 응답만 고정하며 진행·복구 상태는 3.10·3.11에서 확인한다(부록 B.1, D-STN-14). |

- **발행 순서** EV-STN-01은 저장 시 지점별로 버전을 부여하고 발행할 때 같은 지점의 미전송 선행 버전을 확인한다. 두 Pod가 같은 건을 집지 않도록 공통 규격 10장의 행 잠금을 사용한다. 대량·일반 토픽을 건너 도착 순서가 바뀔 수 있어 수신 측도 더 높은 버전만 반영한다(D-STN-15·26).
- **접수 시점 유지** EV-STN-02에는 점검 건 번호·최초 접수 시각·직전 미해결 유무를 고정해 보낸다. 수신처는 관할 F-STN-04 권한자다. 알림함은 최초 접수 후 24시간 미만, 팝업은 직전 미해결 건이 없고 10분 미만일 때만 권한·접속·설정을 확인한다. 늦게 도착해도 점검 자체를 지우지 않는다(D-STN-29).

## 6. 보존과 삭제

| 테이블 | 보존 기간 | 지우는 방법 | 근거 |
|---|---|---|---|
| `admin_area` | 참조된 조합을 유지 | 기존 지점이 참조하는 동안 삭제를 막고 새 입력만 중지한다. | D-STN-28 |
| `station`, `station_change` | 폐쇄 후에도 유지. 정리 시점은 부록 참조 | 폐쇄해도 원본·버전·처리 이력을 유지한다. 직접 등록 최초 이력은 해당 지역의 요청이 가능한 동안 삭제하지 않는다. 폐쇄는 물리 삭제가 아니다. | D-STN-09·15, NF-STN-04 |
| `station_inventory` | 지점별 최신 한 건 | 유효한 값으로 갱신한다. 별도 전체 재고 이력을 만들지 않는다. | D-STN-16·22, 부록 B.3 |
| `beacon`, `beacon_inspection` | 철거·점검 종료 후에도 유지. 정리 시점은 부록 참조 | 같은 장치 번호를 재사용하지 않는다. 점검 종료·설치 시각과 근거를 남긴다. | D-STN-10·29, NF-STN-04 |
| `import_job`, `import_batch`, `import_row`, `import_attempt`, `import_result` | 재개·최종 결과 확인과 인계가 끝날 때까지 유지. 이후 정리는 부록 참조 | 지역 운영 종료 시 추가 저장만 막는다. 철거 전 미확정 건과 기존 결과를 보존한다. | S1 E2, D-STN-14·19 |
| `deferred_event` | 처리 확인 전 삭제 금지. 복구 후 정리는 부록 참조 | 미처리 원문을 복구·대체·반영 불가 상태로 전환한 뒤 승인된 보존 기준에 따라 정리한다. | D-STN-17 |
| `tenant_snapshot` | 해당 지역 철거 전까지 사용. 이후 정리는 부록 참조 | 예정이 취소되면 통지에 담긴 남은 예정으로 바꾸고 없으면 비운다. 실제 종료 차단 기록을 새 지역에 승계하지 않는다. | D-STN-01·23·33 |
| `outbox_event`, `idempotency_key` | 발행 성공 후 7일·요청 키 24시간(안) | 발행 성공 또는 키 만료를 확인한 건만 공통 규격에 따라 정리한다. | 공통 규격 10장 |

FK는 기본적으로 부모 삭제를 제한한다. 물리 정리 시점은 이력 보존과 인계 기준을 확정한 후 결정한다. 지역 간 데이터 이동이나 다른 서비스 스키마에 대한 FK·직접 조인은 사용하지 않는다.

## 7. 미정

남은 미정은 없다. [중앙 이용 내역](../rental/Rent_ERD.md#340-ride_history)의 `rent_station_name`·`return_station_name`은 길이 제한이 없는 `text`이고 [API-RNT-52](../rental/Rent_API명세서.md#api-rnt-52)도 이름을 자르지 않는다(Rent D-RNT-167).

## 부록. 후속 작업과 검증

**Station이 확정한 저장·발행 기준**

- 이름 사본 충돌은 3.13에 따라 지자체·정보 변경 번호별로 처음 확인했을 때만 표시와 EV-STN-03 발행 기록을 함께 저장한다.
- 좌표는 범위를 먼저 확인한 뒤 소수점 아래 7자리로 반올림해 저장한다(API 1.2). 비콘 설치·철거 시각은 Station이 변경을 반영한 시각이다(F-STN-10). 관할 기준표의 제공·적재 역할은 3.1에 따른다.

**상대 담당자의 후속 작업**

- 관할 기준표를 적재하기 전 해당 지자체와 원본·승인 절차를 확인한다(D-STN-28). Field Ops가 권역 조회·저장 전 각각 API-STN-18을 끝까지 호출하고 페이지 사이에 기준표가 변경되면 저장을 중단하는지 확인한다.
- [Prediction 사본](../prediction/Prediction_ERD.md#31-station_copy)의 `station_copy.station_name`은 Station의 `station.station_name`과 같은 `text`다. 일반·대량 이벤트와 API-STN-16으로 100자·101자 이름을 받아 사본과 기준정보 파일에서 원문이 유지되는지 확인한다. Tenant의 정정본 발행과 재발 경보, 앱의 철거 지역 안내와 적용 시점, Prediction·AI팀의 기초 자료 갱신은 기능명세서 5.3을 따른다.

**실측과 운영 검증**

- 두 Pod가 같은 이름·좌표를 동시에 일괄 등록할 때 한 건만 성공하는지 시험한다. 직접 등록·수정에 일괄 전용 거절 기준이 적용되지 않는지도 검증한다(3.2, D-STN-27).
- 지역별 지점 수·등록 및 변경량·요청량을 측정한다. 운영 환경에 맞춘 PostgreSQL에서 지도 범위와 이름 포함 검색, 동시 설치·재개, 같은 차수 충돌을 시험하고 실행 계획과 쓰기 비용을 비교한다.
- 철거 전 인수 절차를 점검한다. 대여소 변경·비콘 설치와 점검·수신 복구·일괄 작업 이력 및 지자체 사본은 6장의 보존 조건을 지킨다. 각 기록의 추가 보존 기간과 정리 시점은 운영 기준을 확인한 뒤 적용한다.
