# 시뮬레이터(simulator) 서비스 ERD

- 서비스와 담당 · simulator(시뮬레이터) / 규성
- 기준 · [시뮬레이터 기능명세서](./Simulator_기능명세서.md) `fd5501d`에 D-SIM-10 변경(12/19)과 D-SIM-23~36을 더한 것 · S1·S2, F-SIM-01~13, D-SIM-01~36
- 배포와 소유 범위 · 중앙 / 스키마 `central_simulator` / DB 계정 `central_simulator_app`
- 실행용 정의 · [Simulator_ERD.sql](./Simulator_ERD.sql). 이 문서의 3장과 같은 정의에서 함께 만든 파일입니다

[공통 API·DB 규격](../공통_API·DB규격.md) 5·7·10장을 따릅니다. "(안)"은 작성자 제안값입니다. 업무 규칙과 흐름은 기능명세서의 번호로 가리키고 여기에 다시 쓰지 않습니다.

## 1. 전체 그림

테이블 17개를 다섯 묶음으로 봅니다.

| 묶음 | 테이블 | 다루는 기능 |
|---|---|---|
| 가상 단말 | `virtual_device`, `virtual_location`, `device_session`, `unlock_attempt`, `session_request`, `pending_event`, `lock_result`, `lock_gps_point` | 키 적재(F-SIM-01), 놓기·옮기기·잠그기(F-SIM-02·03), 앱 요청(F-SIM-06~09), 사건 기록과 상태 보고(S1·S2, F-SIM-10) |
| 자산 사본 | `bike_copy`, `station_copy`, `virtual_beacon`, `copy_sync` | 자산 사본 반영과 사본 대조(F-SIM-11), 비콘 인식(S2) |
| 설정 | `server_key`, `anomaly_setting` | 단말 공통 설정(F-SIM-01 A1), 이상 재현(F-SIM-04) |
| 결제 시뮬레이터 | `mock_payment`, `mock_cancel` | 승인·취소(F-SIM-12), 거래 조회(F-SIM-13) |
| 조작 기록 | `console_action` | 콘솔 조작 기록과 조회(F-SIM-01~05) |

```mermaid
erDiagram
    virtual_device ||--o{ virtual_location : "단말의 위치"
    station_copy ||--o{ virtual_location : "놓인 대여소"
    station_copy ||--o{ virtual_location : "도착 대여소"
    virtual_device ||--o{ device_session : "단말의 세션"
    virtual_device ||--o{ unlock_attempt : "난수를 낸 단말"
    virtual_device ||--o{ session_request : "요청을 받은 단말"
    virtual_device ||--o{ pending_event : "사건을 만든 단말"
    virtual_device ||--o{ lock_result : "잠근 단말"
    lock_result ||--o{ lock_gps_point : "잠금 결과의 GPS 목록"
    station_copy ||--o{ virtual_beacon : "설치 대여소"
    virtual_device {
        varchar device_id PK
    }
    virtual_location {
        varchar device_id PK, FK
        varchar station_id FK
        varchar move_to_station_id FK
    }
    device_session {
        varchar device_id PK, FK
    }
    unlock_attempt {
        varchar device_id PK, FK
        varchar request_id PK
        varchar status
        varchar result
    }
    session_request {
        varchar device_id PK, FK
        varchar rental_id PK
        bytea proof_nonce PK
    }
    pending_event {
        varchar device_id PK, FK
        bigint event_seq PK
    }
    lock_result {
        varchar device_id PK, FK
    }
    lock_gps_point {
        varchar device_id PK, FK
        integer point_seq PK
    }
    bike_copy {
        varchar bike_no PK
    }
    station_copy {
        varchar station_id PK
        varchar status
    }
    virtual_beacon {
        varchar beacon_id PK
        varchar station_id FK
        varchar status
    }
    copy_sync {
        varchar tenant_id PK
        varchar source PK
    }
    server_key {
        varchar tenant_id PK
        varchar key_use PK
        varchar key_id PK
    }
    anomaly_setting {
        varchar target_type PK
        varchar target_id PK
        varchar anomaly_type PK
    }
    mock_payment {
        varchar payment_id PK
        varchar result
    }
    mock_cancel {
        varchar refund_id PK
        varchar result
    }
    console_action {
        bigint action_id PK
    }
```

그림에는 PK, FK, 상태 컬럼만 넣었습니다. 가상 단말에 딸린 테이블은 모두 `device_id`로 `virtual_device`에 이어집니다. `bike_copy`와 `virtual_device`는 공개키 지문과 자전거 식별번호로 이어지지만 FK를 걸지 않습니다. 사본과 키 적재 중 어느 쪽이 먼저 올지 정해져 있지 않기 때문입니다(F-SIM-01 E3, F-SIM-11 E1). `anomaly_setting`과 `console_action`은 대상이 여러 종류라 FK가 없습니다. `mock_cancel`은 기록이 없는 결제의 취소도 거절로 남겨야 해서 `mock_payment`에 FK를 걸지 않습니다. 자전거 식별번호, 대여소 번호, 고정 비콘 식별번호, 대여 번호, 요청 번호, 결제 번호, 환불 번호, 계정 번호는 다른 서비스의 값이라 ID만 저장합니다(4장).

## 2. 테이블 목록

| 테이블 | 뜻 | 기능명세서 0.2 데이터 | 스키마 | 예상 건수와 근거 |
|---|---|---|---|---|
| `virtual_device` | 자전거 한 대의 단말을 대신하는 기록. 단말 단위 처리의 잠금 대상 | 가상 단말(키, 식별번호, 잠금 상태, 부팅, 사건 순번) | `central_simulator` | 적재한 단말 키 수. 가상 도시 데이터셋의 자전거 수와 예비 단말 수의 합 |
| `virtual_location` | 가상 단말이 지금 있는 곳과 최근 인식 비콘 | 가상 위치 | `central_simulator` | 가상 단말 수와 같음 |
| `device_session` | 가상 단말이 지금 들고 있는 대여 세션 | 가상 단말의 세션(대여 번호, 요청 번호, 세션 키, 세션 유효 시간, 받은 시각) | `central_simulator` | 대여 중·임시잠금인 자전거 수. 세션을 버리면 행을 지움 |
| `unlock_attempt` | 요청 번호 하나에 낸 단말 난수와 그 해제 실행·결과 | 가상 단말의 요청별 단말 난수와 단말 임시 키, 해제 실행 기록, 요청별 해제 결과 | `central_simulator` | 허가 토큰을 받은 요청 수. 하루(안) 지난 행은 지움 |
| `session_request` | 세션 키 요청에서 실행한 요청 증명과 그때 돌려준 증거 | 가상 단말의 세션 키 요청 기록(요청 난수, 요청 종류, 돌려준 증거) | `central_simulator` | 세션 키로 한 임시잠금 해제·세션 종료 수. 하루(안) 지났고 그 대여의 유효한 세션이 없는 행은 지움 |
| `pending_event` | rental의 확인 순번을 아직 받지 못한 사건 기록 | 미전송 사건 | `central_simulator` | 단말마다 보통 0~2건. LTE 끊김 재현 중에는 그동안의 사건 수만큼 |
| `lock_result` | 가상 단말의 마지막 잠금 결과 | 가상 단말의 마지막 잠금 결과, 마지막 잠금에 한정한 검증 자료 | `central_simulator` | 한 번이라도 잠근 가상 단말 수. 다시 잠그면 덮어씀 |
| `lock_gps_point` | 마지막 잠금 결과에 담은 GPS 위치 하나 | 가상 위치의 정지 후 GPS 좌표와 수평 오차 목록 | `central_simulator` | 잠금 결과 한 건에 0~5행 |
| `bike_copy` | bike가 보낸 자전거의 현재 단말 공개키 사본 | 자전거 사본 | `central_simulator` | 지자체들의 등록 자전거 수 |
| `station_copy` | station이 보낸 대여소 사본 | 대여소 사본 | `central_simulator` | 지자체들의 등록 대여소 수 |
| `virtual_beacon` | 대여소에 설치된 비콘 하나를 대신하는 기록 | 가상 비콘 | `central_simulator` | 지자체들의 설치 비콘 수와 철거된 비콘 수 |
| `copy_sync` | 지자체별 사본 대조의 다음 실행 시각과 결과 | 사본 대조(0.5 기준값) | `central_simulator` | 지자체 수 × 2 |
| `server_key` | 지자체마다 그 지자체의 가상 단말이 쓰는 지역 rental의 공개키 | 단말 공통 설정 | `central_simulator` | 지자체마다 서명 공개키 1~2건(교체 중 2건)과 봉인 공개키 1건 |
| `anomaly_setting` | 가상 단말·가상 비콘·결제 시뮬레이터에 켜 둔 이상 상황 | 이상 재현 설정 | `central_simulator` | 켜 둔 재현 수. 끄면 행을 지움 |
| `mock_payment` | 결제 시뮬레이터가 받은 승인 요청과 결과 | 모의 거래(승인) | `central_simulator` | payment가 승인을 요청한 결제 수. 도달 실패 카드와 전체 응답 없음 재현 중의 요청은 빠짐 |
| `mock_cancel` | 결제 시뮬레이터가 받은 취소 요청과 결과 | 모의 거래(취소) | `central_simulator` | payment가 취소를 요청한 환불 수. 전체 응답 없음 재현 중의 요청은 빠짐 |
| `console_action` | ROOT가 시뮬레이터 콘솔에서 한 조작 | 조작 기록 | `central_simulator` | 콘솔 조작 수. 일괄 조작은 한 건 |

실제 숫자는 가상 도시 데이터셋의 크기가 정해지면 채웁니다(7장).

**테이블로 만들지 않은 것.** 기능명세서 0.2의 항목 중 아래는 계산하거나 설정에 두어 저장하지 않습니다.

| 데이터 | 두는 곳 | 저장하지 않는 이유 |
|---|---|---|
| 경과 시간 | `virtual_device.booted_at`과 지금 시각의 차 | 기능명세서 0.2가 계산값으로 정함. 저장하면 시각이 흐를 때마다 고쳐야 함 |
| 이동 중 좌표 | `virtual_location`의 출발·도착 좌표와 두 시각을 나눠 계산 | 같은 이유. 1분(안) 간격의 좌표를 언제든 다시 만들 수 있음 |
| 상태 보고의 1분 간격 GPS | 보고를 만들 때 `virtual_location`에서 지난 10분의 좌표를 계산 | 가상 단말 전부가 1분마다 한 행씩 쓰면 쓰기만 늘고(NF-SIM-01) 계산한 값과 같음. 10분 안에 위치가 바뀌었으면 바뀐 뒤의 좌표만 담음(안) |
| 상태 보고 자체 | 저장하지 않음. 마지막으로 받은 시각만 `virtual_device.last_report_at` | 응답이 없으면 다음 주기에 최신값을 새로 만들어 보냄(F-SIM-10 E3). 다시 보낼 원문이 필요 없음 |
| 후보와 후보 번호(F-SIM-06) | 가상 단말 번호와 '가짜' 표시를 지금 쓰는 배포 비밀값으로 암호화한 값(AES-256-GCM, 3.1). `c_`와 Base64URL 60자. 표시까지 함께 암호화해 진짜와 가짜를 가릴 수 없고, 찾을 때마다 값이 다름 | 찾을 때마다 `virtual_device`와 `anomaly_setting`에서 다시 만들 수 있음. 가짜 후보는 요청 때마다 임시 키로 서명하고 테이블을 바꾸지 않음(D-SIM-40) |
| 모의 신호 세기·모의 수신 세기 | 고정값(설정) | 모든 후보와 비콘이 같은 값. 순서는 가짜 후보가 앞, 비콘은 식별번호가 작은 순 |
| 봉인된 사건 기록 | 요청 때 `pending_event`를 묶어 만듦 | 미전송 사건이 원본. 묶음은 서버 봉인 공개키로 언제든 다시 만들 수 있음 |
| 임시 세션, 세션 교체 전 복구 자료 | 트랜잭션 | 허가값 확인부터 세션 교체까지가 한 트랜잭션이라 실패하면 이전 세션이 그대로 남음(3.3) |
| 단말 키 파일 | 저장하지 않음 | 전체를 검증한 뒤 한 트랜잭션에서 `virtual_device`로 넣음. 한 행이라도 틀리면 전부 되돌림(F-SIM-01 E1·E2). 파일에는 개인키가 있어 남기지 않음(R-SIM-02) |
| 개인키·세션 키의 암호화 키, Gateway 내부 주소, 기준값(0.5) | 배포 비밀값과 설정 | 배포할 때 정하는 값(D-SIM-16, Gateway D-GWY-15·16) |
| 배터리 | 고정값 100%(안) | 0.5 기준값 |

## 3. 테이블 정의

'쓰는 기능'의 번호는 아래 기능을 가리킵니다. 공통 흐름 S1 사건 기록 보내기는 그것을 쓰는 F-SIM-03·04·08·09·11에, S2 비콘 인식은 F-SIM-03·10에 넣어 적었습니다.

| 번호 | 기능 |
|---|---|
| F-SIM-01 | 단말 키 적재 |
| F-SIM-02 | 가상 자전거 놓기 |
| F-SIM-03 | 가상 자전거 옮기기·잠그기 |
| F-SIM-04 | 이상 재현 |
| F-SIM-05 | 시뮬레이터 상태 조회 |
| F-SIM-06 | 근처 단말 찾기 |
| F-SIM-07 | 단말 응답 주기 |
| F-SIM-08 | 허가값으로 잠금 풀기 |
| F-SIM-09 | 세션 키 요청 처리 |
| F-SIM-10 | 상태 보고 보내기 |
| F-SIM-11 | 자산 사본 반영 |
| F-SIM-12 | 결제 승인·취소 응답 |
| F-SIM-13 | 거래 조회 응답 |

simulator가 발급하는 번호는 가상 단말 번호 하나이고 UUIDv7 36자입니다(규격 1장). 자전거 식별번호는 bike의 10자, 대여소 번호와 고정 비콘 식별번호는 station의 40자 이하, 대여 번호는 rental의 40자, 결제 번호와 환불 번호는 payment의 36자입니다.

**pod 2개에서 중복을 막는 장치.** 세 가지를 씁니다. 표의 '보장할 동작' 칸과 표 아래 설명에 어느 것인지 적었습니다.

1. 유일 제약. 같은 공개키, 같은 자전거, 같은 사건 순번, 같은 결제 번호·환불 번호가 두 번 들어가지 않게 합니다.
2. 조건을 건 갱신. `UPDATE … WHERE 번호 = ? AND 컬럼 = 읽은 값`처럼 읽은 값을 조건에 넣고, 바뀐 행이 1일 때만 다음 일(잠금 열기, 보고 보내기, 사본 대조)을 합니다. 10분 상태 보고, 1분 사건 재전송, 하루 한 번 사본 대조를 두 pod가 함께 돌려도 한쪽만 실행합니다. 스케줄은 ShedLock으로 한 pod만 실행하지만 이 조건은 그대로 둡니다(공통 규격 10장 `shedlock`).
3. 가상 단말 행 잠금. 순번, 세션, 잠금 상태처럼 한 단말의 여러 테이블에 걸친 변경은 `virtual_device` 행을 잡고 합니다(3.1).

Redis를 쓰지 않습니다. 10초짜리 단말 난수도 두 pod가 함께 봐야 해서 `unlock_attempt`에 둡니다.

### 3.1 virtual_device

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `device_id` | varchar(40) | N | 없음 | 가상 단말 번호. simulator가 발급(UUIDv7). 후보 번호(F-SIM-06)도 이 값에서 만듦 | F-SIM-01~11 |
| `public_key` | bytea | N | 없음 | 단말 공개키(Ed25519, 32바이트). rental이 사건을 구별하는 값 | F-SIM-01·05·07~11 |
| `key_fingerprint` | varchar(64) | N | 없음 | 공개키의 SHA-256 소문자 16진수. 콘솔에 보이는 지문이고 자전거 사본과 잇는 값(Bike ERD `device_binding.key_fingerprint`와 같은 계산) | F-SIM-01·05·11 |
| `private_key_enc` | bytea | N | 없음 | 암호화한 단말 개인키(60바이트, 아래 암호화 형식). 평문은 저장하지 않고 어떤 API도 돌려주지 않음(R-SIM-02) | F-SIM-01·07~10 |
| `enc_key_id` | varchar(20) | N | 없음 | 개인키, 단말 임시 개인키, 세션 키를 암호화한 배포 비밀값의 이름(`v1`). 비밀값을 바꿀 때 어느 값으로 풀지 가림 | F-SIM-01 |
| `bike_no` | varchar(10) | Y | 없음 | 연결된 자전거 식별번호(`001-000123`). NULL이면 연결 대기 | F-SIM-01~11 |
| `tenant_id` | varchar(3) | Y | 없음 | 연결된 자전거의 지자체 번호. 식별번호와 함께 넣고 함께 뗌 | F-SIM-02·05·10·11 |
| `linked_at` | timestamptz | Y | 없음 | 식별번호를 연결한 시각 | F-SIM-01·11 |
| `lock_state` | varchar(10) | N | 'LOCKED' | 잠금 상태(0.3) | F-SIM-02~05·07~10 |
| `boot_no` | bigint | N | 1 | 부팅 번호. 재부팅 재현마다 1 오름 | F-SIM-04·07~10 |
| `booted_at` | timestamptz | N | now() | 마지막 부팅 시각. 경과 시간은 지금 시각과의 차로 계산하고 저장하지 않음 | F-SIM-04·07~10 |
| `last_event_seq` | bigint | N | 0 | 마지막으로 붙인 사건 순번. 단말마다 1부터(S1) | F-SIM-03·04·08·09 |
| `acked_seq` | bigint | N | 0 | rental이 돌려준 마지막 확인 순번. 여기까지의 미전송 사건은 지움 | F-SIM-03·05·08·10 |
| `next_event_send_at` | timestamptz | Y | 없음 | 미전송 사건을 다음에 보낼 시각(1분 간격). 보낼 것이 없거나 연결 대기면 NULL | F-SIM-03·04·08~11 |
| `next_report_at` | timestamptz | Y | 없음 | 다음 상태 보고 시각. 연결할 때 단말마다 10분 안에서 흩어 정함. 연결 대기면 NULL | F-SIM-10·11 |
| `last_report_at` | timestamptz | Y | 없음 | 마지막으로 rental이 받은 상태 보고의 시각 | F-SIM-05·10 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_virtual_device` | `device_id` | 가상 단말 식별 | D-SIM-02 |
| UNIQUE | `uq_vdev_fingerprint` | `(key_fingerprint)` | 같은 공개키를 두 번 적재하지 못함. 두 pod가 같은 파일을 동시에 올려도 한쪽 전체가 실패 | F-SIM-01 E2 |
| UNIQUE | `uq_vdev_bike` | `(bike_no) WHERE bike_no IS NOT NULL` | 자전거 한 대에 가상 단말 하나. 단말 교체 때 이전 단말에서 떼지 않고는 새 단말에 넣을 수 없음 | D-SIM-06, D-SIM-19 |
| CHECK | `ck_vdev_key` | `octet_length(public_key) = 32 AND key_fingerprint ~ '^[0-9a-f]{64}$' AND octet_length(private_key_enc) > 32` | 공개키 길이와 지문 형식. 평문 개인키(32바이트)가 그대로 들어가지 않음 | R-SIM-02, D-SIM-16 |
| CHECK | `ck_vdev_link` | `(bike_no IS NULL AND tenant_id IS NULL AND linked_at IS NULL) OR (bike_no IS NOT NULL AND tenant_id IS NOT NULL AND linked_at IS NOT NULL AND bike_no ~ '^[0-9]{3}-[0-9]{6}$' AND tenant_id = left(bike_no, 3))` | 식별번호·지자체 번호·연결 시각은 함께 있거나 함께 없음. 식별번호 앞 세 자리가 지자체 번호 | D-SIM-06, 규격 1장 |
| CHECK | `ck_vdev_lock` | `lock_state IN ('LOCKED','OPEN')` | 허용된 잠금 상태만 저장 | 0.3 |
| CHECK | `ck_vdev_seq` | `boot_no >= 1 AND acked_seq >= 0 AND acked_seq <= last_event_seq` | 확인 순번이 붙인 순번을 넘지 않음 | S1 |
| CHECK | `ck_vdev_unlinked` | `bike_no IS NOT NULL OR (next_report_at IS NULL AND next_event_send_at IS NULL)` | 연결 대기 단말은 rental에 아무것도 보내지 않음 | R-SIM-01, D-SIM-19 |
| INDEX | `ix_vdev_report` | `(next_report_at) WHERE next_report_at IS NOT NULL` | 보고할 때가 된 단말 찾기(F-SIM-10) | NF-SIM-01 |
| INDEX | `ix_vdev_event_send` | `(next_event_send_at) WHERE next_event_send_at IS NOT NULL` | 미전송 사건을 다시 보낼 단말 찾기(S1 E2) | S1 |
| INDEX | `ix_vdev_tenant` | `(tenant_id, bike_no) WHERE bike_no IS NOT NULL` | 콘솔의 지자체별 목록과 일괄 놓기 대상 찾기 | F-SIM-02 A1, F-SIM-05 |
| INDEX | `ix_vdev_waiting` | `(created_at) WHERE bike_no IS NULL` | 연결 대기 가상 단말 수(F-SIM-05 준비 상태) | F-SIM-01 E3 |

**단말 단위로 줄 세우는 방법.** 한 가상 단말에 오는 앱 요청, 콘솔 조작, 상태 보고, 자산 사본 반영은 먼저 이 행을 `SELECT … FOR UPDATE`로 잡고 같은 트랜잭션에서 잠금 상태·순번·세션·사건을 함께 바꿉니다(부록 B.1). pod 2개에 같은 단말의 요청이 동시에 와도 순번과 세션이 엇갈리지 않습니다. rental을 부르는 동안에는 이 잠금을 잡지 않습니다. 사건을 `pending_event`에 넣고 커밋한 뒤 보냅니다.

**주기 일의 중복 방지.** ShedLock으로 한 pod만 실행하고(D-SIM-22), 잠금이 풀린 뒤를 위해 아래 조건을 그대로 둡니다. 상태 보고와 사건 재전송은 배포 설정 `moduta.tenants`에 있는 지자체의 단말만 집습니다. 사건은 남기고 바로 보낼 때와 식별번호를 떼기 전에 보낼 때도 있으므로 보내기 직전에 지금 연결된 지자체를 한 번 더 확인합니다. 상태 보고는 집을 때의 자전거에 그대로 이어져 있을 때만 보냅니다. 집은 뒤에 이어진 자전거는 자기 차례에 보고합니다. 철거해 목록에서 뺀 지자체의 단말은 연결과 미전송 사건을 그대로 두고 보내지 않으며, 다시 넣으면 이어서 보냅니다. 예약한 도착 뒤 잠금은 그대로 하고 그 사건도 남겨 둡니다. 상태 보고는 `next_report_at`이 지난 단말을 오래된 순서로 `FOR UPDATE SKIP LOCKED`로 집으면서, 한 문장으로 읽은 값에 10분씩 더해 지금보다 뒤인 첫 시각으로 밀고 보냅니다. 10분만 더하면 밤새 꺼져 있던 환경이 켜진 뒤 밀린 횟수만큼 1분마다 보고합니다(D-SIM-42). 사건 재전송은 `next_event_send_at`이 지난 단말을 오래된 순서로 `FOR UPDATE SKIP LOCKED`로 집으면서 한 문장으로 다음 1분 주기보다 5초 앞의 시각으로 밀고 보냅니다. DB와 pod의 시계가 조금 달라도 다음 주기를 건너뛰지 않게 하기 위해서입니다. 재전송을 시작한 DB 시각 하나로 판정하므로 한 번 도는 동안 같은 단말을 두 번 집지 않습니다. 두 pod가 같은 단말을 집어도 한쪽만 보내고, 같은 사건이 두 번 가더라도 rental이 (단말 공개키, 순번)으로 한 번만 처리합니다(Rent 부록 B.1).

**확인 순번 반영.** `UPDATE … SET acked_seq = ? WHERE device_id = ? AND acked_seq < ?`로 더 큰 값만 받고, 같은 트랜잭션에서 확인한 지자체의 `pending_event`를 그 순번까지 지웁니다. 늦게 도착한 작은 확인 순번은 둘 다 0행으로 끝납니다. 확인 순번은 지자체의 rental마다 따로 세므로, 다른 지자체에서 더 큰 순번을 받고 돌아온 단말이면 `acked_seq`보다 작은 순번으로도 사건을 지웁니다. 지금 지자체에 보낼 사건이 없으면 `next_event_send_at`을 비웁니다. 붙인 순번(`last_event_seq`)보다 큰 값은 붙인 순번까지로 봅니다(`ck_vdev_seq`). 허가값에 담긴 확인 순번은 잠금을 여는 트랜잭션에서만 반영합니다(D-SIM-40).

**식별번호 연결과 해제(F-SIM-11, D-SIM-19).** 연결은 `UPDATE … SET bike_no = ?, tenant_id = ?, linked_at = now(), next_report_at = ? WHERE device_id = ? AND bike_no IS NULL`입니다. 해제는 식별번호·지자체 번호·연결 시각·두 '다음 시각'을 비우고, 같은 트랜잭션에서 `virtual_location`을 창고로 되돌리고 `device_session`, `unlock_attempt`, `session_request`를 지웁니다(안). 떼기 전에 이 트랜잭션 밖에서, 이미 도착한 단말이면 예약한 잠금을 하고 남은 `pending_event`를 한 번 더 보냅니다. 그래도 남은 것은 지우지 않고 콘솔에 보입니다(F-SIM-11 E3). 단말 행을 잠근 뒤에 뗄 단말 가운데 `is_lock_on_arrival`이고 `move_arrive_at`이 지난 것이 남아 있으면 떼지 않고 이 트랜잭션을 되돌립니다. 예약한 잠금이 실패했거나 보내는 사이 도착한 것이라, 떼면 잠금 결과를 만들 수 없습니다. 사본의 버전도 그대로라 이벤트 재시도와 사본 대조가 처음부터 다시 합니다. 남은 사건은 그 사건이 생긴 지자체의 자전거에 이어졌을 때만 다시 보냅니다(D-SIM-43). 단말 교체는 이전 단말 해제와 새 단말 연결을 한 트랜잭션에서 하고, `uq_vdev_bike`가 순서가 바뀐 처리를 막습니다. 현재 공개키가 비어 온 자전거는 해제만 합니다.

연결할 자전거는 이벤트가 온 자전거가 아니라 자전거 사본에서 정합니다(D-SIM-38). 자전거의 지문이 바뀌면 바뀌기 전 지문과 새 지문의 가상 단말 행을 `device_id` 순서로 `FOR UPDATE`로 잡고, 잡은 뒤에 지문마다 `bike_copy`에서 식별번호가 가장 작은 자전거를 다시 읽습니다. 그 자전거와 지금 연결이 다르면 모두 떼고 나서 연결합니다. 잡기 전에 읽으면 함께 커밋한 다른 자전거의 변경을 놓칩니다. 예를 들어 단말을 자전거 A에서 B로 옮길 때 B의 변경이 먼저 오면 A에 연결된 채로 두었다가, A의 변경이 오면 떼면서 B에 연결합니다.

**암호화(D-SIM-16·30·37).** 개인키, 단말 임시 개인키, 세션 키는 배포 비밀값으로 암호화합니다. 비밀값 자체는 테이블에 두지 않습니다.

| 항목 | 기준 |
|---|---|
| 방식 | AES-256-GCM. 비밀값은 32바이트이고 설정에 Base64로 넣음 |
| 저장 순서 | nonce 12바이트, 암호문(원래 길이), 인증 태그 16바이트. nonce는 암호화할 때마다 새로 만듦 |
| 묶는 값(AAD) | `MODUTA-SIM-V1`, 값의 종류, 가상 단말 번호를 세로줄로 이은 UTF-8. 예: <code>MODUTA-SIM-V1&#124;DEVICE_PRIVATE_KEY&#124;0193d4e7-…</code>. 종류는 `DEVICE_PRIVATE_KEY`, `EPHEMERAL_PRIVATE_KEY`, `SESSION_KEY`. `lock_result.verify_key_enc`로 옮긴 세션 키도 종류가 같아 다시 암호화하지 않음 |
| 비밀값의 이름 | 적재할 때 쓴 이름을 `enc_key_id`에 남기고, 그 단말의 임시 개인키와 세션 키도 같은 이름의 비밀값으로 암호화함. 단말마다 이름이 하나라 다른 테이블에 이름을 두지 않음 |
| 설정 | `moduta.simulator.encryption.current-key-id`(새로 적재할 때 쓰는 이름), `moduta.simulator.encryption.keys.{이름}`. 이름은 소문자와 숫자 20자까지. 지금 쓰는 이름의 비밀값이 없거나 길이가 틀리면 서비스가 뜨지 않음 |

비밀값을 바꿀 때는 새 이름의 비밀값을 더하고 모든 pod가 읽은 뒤 `current-key-id`를 바꿉니다. 옛 비밀값은 그 이름을 쓰는 `enc_key_id`가 없을 때 뺍니다. 이미 적재한 단말을 새 비밀값으로 다시 암호화하는 기능은 두지 않습니다. 시연용 키라 유출되면 키 파일을 새로 만들어 적재합니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `lock_state` | LOCKED | 잠김. 적재 직후의 값 | 0.3 |
| `lock_state` | OPEN | 열림 | 0.3 |

### 3.2 virtual_location

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `device_id` | varchar(40) | N | 없음 | 가상 단말 번호 | F-SIM-02·03·05·10·11 |
| `location_type` | varchar(12) | N | 'WAREHOUSE' | 위치 종류(0.3) | F-SIM-02·03·05·10 |
| `station_id` | varchar(40) | Y | 없음 | 놓인 대여소 번호. 대여소일 때만. 좌표는 대여소 사본에서 읽음 | F-SIM-02·03·10 |
| `latitude` | numeric(10,7) | Y | 없음 | 차량·정비센터의 위도. ROOT가 넣지 않으면 직전 위치의 값을 옮겨 적음 | F-SIM-02·03·10 |
| `longitude` | numeric(10,7) | Y | 없음 | 차량·정비센터의 경도 | F-SIM-02·03·10 |
| `move_from_latitude` | numeric(10,7) | Y | 없음 | 출발 위도. 창고에서 떠나면 도착 좌표와 같게 넣음(안) | F-SIM-03·10 |
| `move_from_longitude` | numeric(10,7) | Y | 없음 | 출발 경도 | F-SIM-03·10 |
| `move_to_type` | varchar(12) | Y | 없음 | 도착 위치의 종류 | F-SIM-03 |
| `move_to_station_id` | varchar(40) | Y | 없음 | 도착 대여소 번호. 도착 위치가 대여소일 때만 | F-SIM-03 |
| `move_to_latitude` | numeric(10,7) | Y | 없음 | 도착 위도. 대여소면 그때의 대여소 사본 값 | F-SIM-03·10 |
| `move_to_longitude` | numeric(10,7) | Y | 없음 | 도착 경도 | F-SIM-03·10 |
| `move_started_at` | timestamptz | Y | 없음 | 이동을 시작한 시각 | F-SIM-03·10 |
| `move_arrive_at` | timestamptz | Y | 없음 | 도착할 시각. 이동 중 좌표는 두 시각 사이를 나눠 계산하고 저장하지 않음 | F-SIM-03·10 |
| `is_lock_on_arrival` | boolean | N | false | '옮긴 뒤 잠그기'에 이동 시간을 준 경우. 도착을 확정할 때 이어서 잠금(D-SIM-22) | F-SIM-03·10 |
| `stopped_at` | timestamptz | Y | 없음 | 지금 위치에 멈춘 시각. 잠금 GPS를 재기 시작하는 기준. 다시 움직이면 비움 | F-SIM-03 |
| `own_beacon_id` | varchar(40) | Y | 없음 | 최근 인식한 자기 지자체 대표 비콘(S2) | F-SIM-03·10 |
| `own_beacon_seen_at` | timestamptz | Y | 없음 | 그 비콘의 인식 시각 | F-SIM-03·10 |
| `other_beacon_tenant_id` | varchar(3) | Y | 없음 | 최근 인식한 다른 지자체 대표 비콘의 지자체 번호. 안내용 | F-SIM-03·10 |
| `other_beacon_id` | varchar(40) | Y | 없음 | 그 비콘의 고정 식별번호 | F-SIM-03·10 |
| `other_beacon_seen_at` | timestamptz | Y | 없음 | 그 비콘의 인식 시각 | F-SIM-03·10 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_virtual_location` | `device_id` | 가상 단말당 한 행 | D-SIM-10 |
| FK | `fk_virtual_location_virtual_device` | `device_id → virtual_device(device_id)` | 단말의 위치. 단말을 적재할 때 창고로 함께 만듦 | F-SIM-01 3단계 |
| FK | `fk_virtual_location_station_copy` | `station_id → station_copy(station_id)` | 놓인 대여소. 대여소 사본에 없는 대여소에는 놓지 못함 | F-SIM-02 E3, F-SIM-03 E3 |
| FK | `fk_virtual_location_station_copy_to` | `move_to_station_id → station_copy(station_id)` | 도착 대여소. 사본에 있는 대여소만 | F-SIM-03 E3 |
| CHECK | `ck_vloc_type` | `location_type IN ('WAREHOUSE','STATION','MOVING','VEHICLE','CENTER','STREET')` | 위치 종류 여섯 가지만 저장 | D-SIM-10 |
| CHECK | `ck_vloc_station` | `(location_type = 'STATION') = (station_id IS NOT NULL)` | 대여소일 때만, 그리고 대여소면 반드시 대여소 번호가 있음 | R-SIM-03 |
| CHECK | `ck_vloc_coord` | `(location_type IN ('VEHICLE','CENTER','STREET') OR (latitude IS NULL AND longitude IS NULL)) AND (location_type <> 'STREET' OR latitude IS NOT NULL) AND (latitude IS NULL OR latitude BETWEEN -90 AND 90) AND (longitude IS NULL OR longitude BETWEEN -180 AND 180) AND (latitude IS NULL) = (longitude IS NULL)` | 창고는 좌표가 없고 대여소·이동 중은 다른 컬럼에서 읽음. 위도·경도는 함께 있고 범위 안 | R-SIM-03 |
| CHECK | `ck_vloc_move` | `(location_type = 'MOVING' AND move_started_at IS NOT NULL AND move_arrive_at IS NOT NULL AND move_arrive_at >= move_started_at AND move_to_type IS NOT NULL AND move_from_latitude IS NOT NULL AND move_from_longitude IS NOT NULL AND move_to_latitude IS NOT NULL AND move_to_longitude IS NOT NULL) OR (location_type <> 'MOVING' AND move_started_at IS NULL AND move_arrive_at IS NULL AND move_to_type IS NULL AND move_to_station_id IS NULL AND move_from_latitude IS NULL AND move_from_longitude IS NULL AND move_to_latitude IS NULL AND move_to_longitude IS NULL AND NOT is_lock_on_arrival)` | 이동 기록은 이동 중일 때만, 그리고 빠짐없이 있음 | R-SIM-03 |
| CHECK | `ck_vloc_move_to` | `(move_to_type IS NULL OR move_to_type IN ('STATION','VEHICLE','CENTER','POINT')) AND (move_to_type IS NOT DISTINCT FROM 'STATION') = (move_to_station_id IS NOT NULL) AND (move_from_latitude IS NULL OR move_from_latitude BETWEEN -90 AND 90) AND (move_from_longitude IS NULL OR move_from_longitude BETWEEN -180 AND 180) AND (move_from_latitude IS NULL) = (move_from_longitude IS NULL) AND (move_to_latitude IS NULL OR move_to_latitude BETWEEN -90 AND 90) AND (move_to_longitude IS NULL OR move_to_longitude BETWEEN -180 AND 180) AND (move_to_latitude IS NULL) = (move_to_longitude IS NULL)` | 도착 위치의 종류와 좌표 범위. 도착이 대여소일 때만 도착 대여소 번호가 있음 | F-SIM-03 입력 |
| CHECK | `ck_vloc_beacon` | `(location_type = 'STATION' OR (own_beacon_id IS NULL AND other_beacon_id IS NULL)) AND (own_beacon_id IS NULL) = (own_beacon_seen_at IS NULL) AND (other_beacon_id IS NULL) = (other_beacon_seen_at IS NULL) AND (other_beacon_id IS NULL) = (other_beacon_tenant_id IS NULL) AND (other_beacon_tenant_id IS NULL OR other_beacon_tenant_id ~ '^[0-9]{3}$')` | 대여소를 떠나면 최근 인식 비콘이 남지 않음. 비콘과 인식 시각은 함께 있음 | R-SIM-03, S2 |
| INDEX | `ix_vloc_station` | `(station_id) WHERE location_type = 'STATION'` | 대여소에 놓인 가상 자전거 수. 일괄 놓기의 거치대 수 확인 | D-SIM-11 |
| INDEX | `ix_vloc_arrival` | `(move_arrive_at) WHERE location_type = 'MOVING' AND is_lock_on_arrival` | 도착해서 잠가야 할 가상 단말 찾기 | D-SIM-22 |

**도착 확정.** 이동 시간이 지나면 도착한 것으로 계산합니다. 단말 조회(API-SIM-07)와 일괄 놓기의 놓인 수도 도착 시각이 지난 행을 도착한 곳에 있는 것으로 봅니다. 대여소에 도착했으면 좌표도 출발할 때 적어 둔 도착 좌표가 아니라 그 대여소의 지금 좌표입니다. 행을 바꾸는 것은 그 단말에 다음 조작이나 앱 요청이 오거나 상태 보고를 만들 때이고, `UPDATE … WHERE device_id = ? AND location_type = 'MOVING' AND move_arrive_at = 읽은 값`으로 한 번만 바꿉니다. 도착 위치가 좌표(`POINT`)면 `STREET`로 바꾸며 도착 좌표를 `latitude`·`longitude`에 옮깁니다. 도착 뒤 잠가야 하는 단말(`is_lock_on_arrival`)은 F-SIM-10의 1분 주기가 `ix_vloc_arrival`로 찾아 같은 조건부 갱신이 1행일 때만 F-SIM-03 3~6단계를 실행합니다. 주기를 새로 만들지 않습니다(D-SIM-22). 주기보다 조작, 앱 요청, 상태 보고가 먼저 와도 도착을 확정한 쪽이 같은 트랜잭션에서 잠금까지 합니다. 가상 비콘의 꺼짐 재현을 켜고 끄기 전에도 그 대여소에 도착한 단말을 같은 방법으로 먼저 잠급니다(F-SIM-04 2단계). `stopped_at`은 도착 시각, `lock_result.locked_at`은 실제로 잠근 시각입니다(D-SIM-41).

**지금 좌표에서 멈춤(F-SIM-03 A3).** `UPDATE … SET location_type = 'STREET', latitude = :지금 좌표, longitude = :지금 좌표, stopped_at = now(), is_lock_on_arrival = false, 이동 컬럼은 모두 NULL WHERE device_id = ? AND location_type = 'MOVING' AND move_arrive_at = 읽은 값`. 지금 좌표는 출발·도착 좌표를 지난 시간만큼 나눠 계산합니다. 바뀐 행이 0이면 이미 멈췄거나 도착한 것이라 아무것도 하지 않습니다. 도착 시각이 지났으면 멈추지 않고 도착을 확정합니다(D-SIM-41). 아직 도착하지 않은 이동 중의 행에 옮기기·잠그기가 오면 바꾸지 않고 거절합니다(D-SIM-23).

**움직이기 시작하면** 최근 인식 비콘 다섯 컬럼과 `stopped_at`을 같은 갱신에서 비웁니다(R-SIM-03). `ck_vloc_beacon`이 대여소를 떠난 행에 비콘이 남는 것을 막습니다.

**일괄 놓기의 거치대 수(F-SIM-02 A1).** 대여소마다 `station_copy` 행을 `FOR UPDATE`로 잡고 창고의 단말 행까지 잡은 다음에 DB 시각을 읽어, 도착 시각이 지난 단말까지 `ix_vloc_station`으로 지금 놓인 수를 센 뒤 남는 만큼만 놓습니다. 단말을 잡기 전에 세면 기다리는 사이 도착한 자전거를 빠뜨립니다. 두 ROOT가 같은 지자체를 동시에 놓아도 거치대 수를 넘지 않습니다. 놓기는 `UPDATE … WHERE device_id = ? AND location_type = 'WAREHOUSE'`가 1행일 때만 센 것으로 칩니다. 지금 놓인 수가 가장 적은 대여소부터(같으면 번호순) 한 대씩 나눕니다.

**놓기의 잠금 순서.** 대여소 행을 먼저, 가상 단말 행을 `device_id` 순서로 나중에 잡습니다. 자전거 목록 놓기와 대여소로 옮기기(F-SIM-03)는 대여소 행을 `FOR KEY SHARE`로 잡아 일괄 놓기가 수를 세는 동안 끼어들지 못합니다. 도착을 확정하면 그 대여소의 외래 키도 잡으므로, 대여소로 가는 단말을 잠그는 조작, 앱 요청, 상태 보고, 1분 주기는 모두 도착 대여소를 `FOR KEY SHARE`로 먼저 잡습니다. 옮기기는 새 도착 대여소와 함께 번호순으로 잡습니다. 기다리는 사이 다른 요청이 목적지를 바꿨으면 대여소를 더 잡지 않고, 저장점(`SAVEPOINT`)으로 되돌려 모두 놓은 뒤 처음부터 다시 잡습니다. 더 잡으면 번호 순서가 뒤바뀌어 일괄 놓기와 서로 기다립니다. 잠금을 기다리는 사이 위치나 세션이 바뀔 수 있으므로 잡은 뒤에 다시 읽어 판정합니다.

1분마다 재는 GPS와 이동 중 좌표는 이 행에서 계산할 수 있어 저장하지 않습니다(2장 '테이블로 만들지 않은 것'). 최근 인식 비콘은 잠글 때와 상태 보고를 만들 때 S2를 실행해 갱신합니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `location_type` | WAREHOUSE | 창고. 적재 직후와 식별번호를 뗀 뒤의 값 | 0.3 |
| `location_type` | STATION | 대여소 | 0.3 |
| `location_type` | MOVING | 이동 중 | 0.3, R-SIM-03 |
| `location_type` | VEHICLE | 차량 | 0.3 |
| `location_type` | CENTER | 정비센터 | 0.3 |
| `location_type` | STREET | 길 위. 도착 위치를 좌표로만 준 이동이 끝난 곳(대여소 밖). 좌표가 반드시 있음 | 0.3, D-SIM-10 |
| `move_to_type` | STATION / VEHICLE / CENTER | 도착하면 그 위치 종류로 바꿈 | F-SIM-03 입력 |
| `move_to_type` | POINT | 좌표만 준 도착 위치(대여소 밖에 세움) | F-SIM-03 입력 |

### 3.3 device_session

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `device_id` | varchar(40) | N | 없음 | 가상 단말 번호 | F-SIM-02~05·07~10 |
| `rental_id` | varchar(40) | N | 없음 | 대여 번호. 허가값에 담겨 옴 | F-SIM-03·08·09 |
| `session_key_enc` | bytea | Y | 없음 | 암호화한 세션 키. 재부팅 재현으로 버리면 NULL이고 대여 번호만 남음 | F-SIM-04·08·09 |
| `valid_seconds` | integer | N | 없음 | 세션 유효 시간(초). 허가값에 담겨 옴 | F-SIM-08·09 |
| `received_at` | timestamptz | N | 없음 | 허가값을 받은 시각. 유효 시간을 세는 시작점 | F-SIM-08·09 |
| `expires_at` | timestamptz | N | 없음 | 세션 키로 해제를 받아 주는 마지막 시각. 지나도 행은 남고 잠금 결과에 대여 번호를 계속 담음 | F-SIM-09 |
| `request_id` | varchar(40) | N | 없음 | 이 세션을 만든 허가값의 요청 번호. 대여 요청 번호 또는 임시잠금 해제 요청 번호. 세션 종료 증거의 `requestId`로 담음(D-SIM-28) | F-SIM-08·09 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_device_session` | `device_id` | 가상 단말당 세션 하나. 새 세션은 이전 세션을 바꿔 넣음 | D-SIM-18 |
| FK | `fk_device_session_virtual_device` | `device_id → virtual_device(device_id)` | 단말의 세션 | F-SIM-08 |
| CHECK | `ck_sess_valid` | `valid_seconds > 0 AND expires_at > received_at` | 유효 시간은 양수 | F-SIM-08 4단계 |

**세션 교체(F-SIM-08 4~5단계, D-SIM-18).** 허가값 확인, 해제 실행 기록, 잠금 열기, 세션 교체는 `virtual_device` 행을 잡은 한 트랜잭션입니다. 해제 안 됨 재현(E4)이면 아무것도 저장하지 않고 끝내므로 이전 세션과 원래 만료가 그대로 남습니다. 그래서 '임시 세션'과 '세션 교체 전 복구 자료'는 따로 저장하지 않습니다.

**세션을 버리는 때.** 같은 지자체 비콘을 인식한 잠금(F-SIM-03 5단계)과 세션 종료(F-SIM-09 A1)에서 행을 지웁니다. 잠금으로 버릴 때는 세션 키를 `lock_result.verify_key_enc`로 옮깁니다. 재부팅 재현은 행을 남기고 `session_key_enc`만 비웁니다. `lock_result.verify_key_enc`는 비우지 않습니다(D-SIM-44). '세션 보유'는 `session_key_enc IS NOT NULL`인 행이 있는지로 답합니다. 놓기(F-SIM-02 E2)는 이 값이 아니라 행이 있는지로 거절합니다. 재부팅으로 세션 키를 버린 단말도 아직 대여 중일 수 있기 때문입니다.

### 3.4 unlock_attempt

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `device_id` | varchar(40) | N | 없음 | 가상 단말 번호 | F-SIM-07·08·10 |
| `request_id` | varchar(40) | N | 없음 | 요청 번호. 허가 토큰에 담겨 옴. 용도에 따라 대여 요청 번호 또는 임시잠금 해제 요청 번호 | F-SIM-07·08·10 |
| `purpose` | varchar(16) | N | 없음 | 허가 토큰의 용도. 상태 확인 용도는 난수를 내지 않아 행을 만들지 않음 | F-SIM-07·08 |
| `issue_no` | integer | N | 없음 | 난수를 낸 허가 토큰의 발급 번호. 단말 응답에는 이번에 받은 토큰의 값을 담음 | F-SIM-07 |
| `nonce` | bytea | Y | 없음 | 단말 난수. 해제를 실행하거나 재부팅으로 버리면 NULL | F-SIM-07·08 |
| `ephemeral_private_key_enc` | bytea | Y | 없음 | 암호화한 단말 임시 개인키. 난수와 함께 만들고 함께 버림 | F-SIM-07·08 |
| `nonce_issued_at` | timestamptz | N | 없음 | 난수를 낸 시각 | F-SIM-07·08 |
| `nonce_expires_at` | timestamptz | N | 없음 | 난수 유효시간 끝(낸 시각 + 10초) | F-SIM-08 |
| `boot_no` | bigint | N | 없음 | 난수를 낸 때의 부팅 번호 | F-SIM-07·08 |
| `status` | varchar(12) | N | 'ISSUED' | 진행 상태 | F-SIM-07·08·10 |
| `rental_id` | varchar(40) | Y | 없음 | 허가값의 대여 번호. 해제를 실행한 행에만 | F-SIM-08·10 |
| `executed_at` | timestamptz | Y | 없음 | 해제를 실행한 시각 | F-SIM-08·10 |
| `exec_event_seq` | bigint | Y | 없음 | 해제 실행 사건의 순번 | F-SIM-08 |
| `result` | varchar(16) | Y | 없음 | 해제 결과. 실행했는데 NULL이면 결과 없음 | F-SIM-08·10 |
| `result_event_seq` | bigint | Y | 없음 | 해제 결과 사건의 순번 | F-SIM-08 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_unlock_attempt` | `device_id, request_id` | 요청 번호마다 한 행. 해제를 실행하지 않은 같은 요청 번호로 난수를 다시 요청하면 이 행의 난수를 바꿔 이전 난수를 버림 | F-SIM-07 3단계 |
| FK | `fk_unlock_attempt_virtual_device` | `device_id → virtual_device(device_id)` | 난수를 낸 단말 | F-SIM-07 |
| CHECK | `ck_unlock_status` | `status IN ('ISSUED','EXECUTED','DISCARDED') AND purpose IN ('RENT','TEMP_UNLOCK')` | 허용된 상태와 용도만 저장 | F-SIM-07·08 |
| CHECK | `ck_unlock_nonce` | `(status = 'ISSUED') = (nonce IS NOT NULL) AND nonce_expires_at > nonce_issued_at AND (nonce IS NULL OR octet_length(nonce) BETWEEN 16 AND 64)` | 쓸 수 있는 난수는 발급 상태에만 있음. 실행하거나 버린 난수는 남기지 않음 | F-SIM-08 7단계, F-SIM-04 A1 |
| CHECK | `ck_unlock_ephemeral` | `(nonce IS NULL) = (ephemeral_private_key_enc IS NULL) AND (ephemeral_private_key_enc IS NULL OR octet_length(ephemeral_private_key_enc) > 32)` | 임시 개인키는 난수와 함께 있고 함께 지워짐. 평문 개인키(32바이트)가 그대로 들어가지 않음 | D-SIM-30 |
| CHECK | `ck_unlock_issue_no` | `issue_no > 0` | 발급 번호는 양수(Rent ERD `permit_token`과 같음) | F-SIM-07 |
| CHECK | `ck_unlock_exec` | `(status = 'EXECUTED') = (executed_at IS NOT NULL) AND (status = 'EXECUTED') = (rental_id IS NOT NULL) AND (status = 'EXECUTED') = (exec_event_seq IS NOT NULL)` | 해제를 실행한 행에만 실행 시각·대여 번호·사건 순번이 있음 | F-SIM-08 5단계 |
| CHECK | `ck_unlock_result` | `(result IS NULL AND result_event_seq IS NULL) OR (result IS NOT NULL AND result_event_seq IS NOT NULL AND status = 'EXECUTED' AND result IN ('OPEN_CONFIRMED','SENSOR_ERROR'))` | 결과는 실행한 행에만 있고 두 값 중 하나 | F-SIM-08 6단계·E5 |
| INDEX | `ix_unlock_recent` | `(device_id, executed_at DESC) WHERE status = 'EXECUTED'` | 상태 보고에 담을 최근 해제 실행 기록. 단말 응답은 그 요청의 행을 기본키로 읽음(D-SIM-39) | D-SIM-17 |
| INDEX | `ix_unlock_purge` | `(nonce_issued_at)` | 하루 지난 행 지우기(6장) | F-SIM-11 5단계 |

**난수 다시 내기와 이미 실행한 요청(F-SIM-07 3단계·A2, D-SIM-31).** `INSERT … ON CONFLICT (device_id, request_id) DO UPDATE SET status = 'ISSUED', issue_no = …, nonce = …, … WHERE unlock_attempt.status <> 'EXECUTED'`로 난수를 냅니다. 0행이면 이미 해제를 실행한 요청이므로 행을 바꾸지 않고, 난수 없이 최근 해제 기록을 담아 답합니다. 해제 실행과 동시에 와도 행 잠금을 기다린 뒤 상태를 다시 보므로 실행 기록이 지워지지 않습니다. 최근 해제 기록은 `pending_event`에 남아 있으면 그 원문의 값을 쓰고, 확인 순번으로 지워졌으면 이 행의 순번·대여 번호·부팅 번호·결과로 만들며 난수는 null입니다. 경과 시간은 부팅 번호가 지금과 같으면 `executed_at`으로 계산하고, 다르면 null입니다. 다른 요청의 기록은 담지 않습니다(D-SIM-39).

**재부팅(F-SIM-04 A1).** `status = 'ISSUED'`인 행만 `DISCARDED`로 바꿉니다. `EXECUTED` 행은 그대로 둡니다.

**세션 키를 먼저 풂(D-SIM-30).** 행을 읽어 난수가 같고 만료 전이면 임시 개인키로 세션 키를 먼저 풉니다. 풀지 못하면 아무것도 바꾸지 않고 거절합니다(F-SIM-08 E7). 만료된 행의 임시 개인키로는 풀지 않습니다.

**허가값은 한 번만 실행.** `UPDATE … SET status = 'EXECUTED', nonce = NULL, ephemeral_private_key_enc = NULL, … WHERE device_id = ? AND request_id = ? AND status = 'ISSUED' AND nonce = ? AND nonce_expires_at > now()`가 1행일 때만 잠금을 열고 사건 두 건과 세션을 저장합니다. 같은 허가값이 두 pod에 동시에 와도 한쪽은 0행입니다.

**0행일 때(F-SIM-08 E2).** 행을 다시 읽어 `ISSUED`이고 난수가 허가값의 것과 같으면 10초가 지난 것이므로 그 난수에 묶인 미실행 증명을 서명해 돌려줍니다. 행이 없거나 `DISCARDED`이거나 난수가 다르면 증명 없이 거절합니다. 미실행 증명의 `permitRef`에는 받은 허가값의 서명(`permit.signature`의 Base64 문자열)을 그대로 담으므로 따로 저장하는 값이 없습니다(D-SIM-28). `EXECUTED`면 이미 실행한 것이므로 증명을 만들지 않고, 결과는 단말 응답과 상태 보고의 최근 해제 실행 기록으로 전달됩니다.

세션 키로 하는 임시잠금 해제(F-SIM-09 기본 흐름)는 요청 번호가 없어 이 테이블에 남기지 않습니다. 사건과 `session_request`로 남깁니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `status` | ISSUED | 단말 난수를 냄. 10초가 지나도 이 값으로 두고 시각으로 만료를 가림 | F-SIM-07 |
| `status` | EXECUTED | 해제 실행. 난수와 임시 개인키는 버림 | F-SIM-08 |
| `status` | DISCARDED | 재부팅 재현으로 난수와 임시 개인키를 버림. 미실행 증명을 만들 수 없음 | F-SIM-04 A1, F-SIM-08 E2 |
| `purpose` | RENT | 대여 요청 | Rent 부록 B.1 |
| `purpose` | TEMP_UNLOCK | 임시잠금 해제(예비 경로) | Rent F-RNT-04 A1 |
| `result` | OPEN_CONFIRMED | 열림 확인 | F-SIM-08 6단계 |
| `result` | SENSOR_ERROR | 센서 오류 | F-SIM-08 E5 |

### 3.5 session_request

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `device_id` | varchar(40) | N | 없음 | 가상 단말 번호 | F-SIM-09 |
| `rental_id` | varchar(40) | N | 없음 | 요청에 담긴 대여 번호. 그 세션의 요청임을 가림 | F-SIM-09 |
| `proof_nonce` | bytea | N | 없음 | 요청 증명 `proof`의 앞 16바이트. 앱이 새 요청마다 만든 난수 | F-SIM-09 |
| `request_type` | varchar(16) | N | 없음 | 요청 종류. 잠금 결과 받기는 상태를 바꾸지 않아 남기지 않음 | F-SIM-09 |
| `proof_tag` | bytea | N | 없음 | 요청 증명의 뒤 32바이트(HMAC-SHA-256). 처음 받을 때 세션 키로 확인한 값 | F-SIM-09 |
| `evidence_body` | bytea | N | 없음 | 돌려준 증거의 서명 대상 원문. 임시잠금 해제 사건 또는 세션 종료 증거(단말 응답) | F-SIM-09 |
| `evidence_signature` | bytea | N | 없음 | 그 증거의 단말 서명(64바이트) | F-SIM-09 |
| `executed_at` | timestamptz | N | 없음 | 요청을 실행한 시각 | F-SIM-09 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_session_request` | `device_id, rental_id, proof_nonce` | 같은 요청 증명으로는 한 번만 실행. 두 pod에 함께 와도 한쪽만 넣음 | D-SIM-27 |
| FK | `fk_session_request_virtual_device` | `device_id → virtual_device(device_id)` | 요청을 받은 단말 | F-SIM-09 |
| CHECK | `ck_sreq_proof` | `request_type IN ('TEMP_UNLOCK','SESSION_END') AND octet_length(proof_nonce) = 16 AND octet_length(proof_tag) = 32` | 실행하는 요청 두 가지만 남김. 난수 16바이트, 태그 32바이트 | D-SIM-27 |
| CHECK | `ck_sreq_sign` | `octet_length(evidence_signature) = 64 AND octet_length(evidence_body) > 0` | 서명 길이 | Rent API 명세서 1.3 |
| INDEX | `ix_sreq_purge` | `(executed_at)` | 하루 지난 행을 찾아, 그 대여의 유효한 세션이 없는 것만 지우기(6장) | F-SIM-11 5단계, D-SIM-27 |

**같은 요청은 한 번만 실행(F-SIM-09 2단계, D-SIM-27).** 새 요청은 세션 키로 태그를 확인한 뒤 `virtual_device` 행을 잡은 한 트랜잭션에서 `INSERT … ON CONFLICT (device_id, rental_id, proof_nonce) DO NOTHING`이 1행일 때만 잠금을 열거나 세션을 버리고, 돌려줄 증거를 이 행에 함께 넣습니다. 기록과 실행이 한 트랜잭션이라 '기록만 있고 결과를 모르는' 행은 남지 않습니다.

**다시 온 요청(응답 유실).** 세션을 확인하기 전에 이 행을 먼저 찾습니다. 요청 종류와 태그가 저장한 값과 같으면 다시 실행하지 않고 `evidence_body`·`evidence_signature`를 그대로 돌려줍니다. 세션 종료 뒤에는 세션 키가 없으므로 태그를 다시 계산하지 않고 저장한 바이트와 비교합니다. 같은 난수인데 요청 종류나 태그가 다르면 거절합니다. 세션의 만료를 판정할 DB 시각은 이 행을 찾은 다음에 읽습니다. 먼저 읽으면 그 사이에 세션이 만료되어 기록이 지워졌을 때 같은 증명을 다시 실행할 수 있습니다.

**지우는 조건(6장, D-SIM-27).** `DELETE … WHERE executed_at < now() - interval '1 day' AND NOT EXISTS (SELECT 1 FROM device_session …)`로 지웁니다. 안쪽 조회의 조건은 `device_id`와 `rental_id`가 같고 `session_key_enc IS NOT NULL AND expires_at >= now()`인 세션입니다. 세션 유효 시간(1회 이용 시간 + 지자체 도난 기준, Rent D-RNT-83)이 하루를 넘어도 세션이 살아 있는 동안에는 기록이 남아 같은 증명이 다시 실행되지 않습니다. 기록을 지운 뒤에는 같은 세션 키의 세션이 다시 생기지 않습니다. rental이 같은 키를 다시 주는 것은 시도 마감(요청 번호 발급 + 60초) 안의 재승인뿐이고, 예비 경로는 새 키를 만들기 때문입니다(Rent D-RNT-171·173, F-RNT-04 A1).

재부팅 재현은 이 행을 지우지 않습니다. 식별번호를 뗄 때는 세션과 함께 지웁니다(안).

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `request_type` | TEMP_UNLOCK | 임시잠금 해제 | F-SIM-09 3단계 |
| `request_type` | SESSION_END | 세션 종료 | F-SIM-09 A1 |

### 3.6 pending_event

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `device_id` | varchar(40) | N | 없음 | 가상 단말 번호 | F-SIM-03·04·05·07~11 |
| `event_seq` | bigint | N | 없음 | 사건 순번. 단말마다 1부터 | F-SIM-03·08·09 |
| `tenant_id` | varchar(3) | N | 없음 | 사건이 생긴 때에 연결된 지자체 번호. 이 지자체의 rental에만 보냄(D-SIM-43) | F-SIM-03·07~11 |
| `event_type` | varchar(16) | N | 없음 | 사건 종류 | F-SIM-03·08·09 |
| `rental_id` | varchar(40) | Y | 없음 | 대여 번호. 대여 없이 잠근 잠금 결과는 NULL | F-SIM-03·08·09 |
| `request_id` | varchar(40) | Y | 없음 | 요청 번호. 해제 실행·해제 결과에만 | F-SIM-08 |
| `boot_no` | bigint | N | 없음 | 사건 당시의 부팅 번호 | F-SIM-03·08·09 |
| `elapsed_ms` | bigint | N | 없음 | 사건 당시의 부팅 후 경과 시간(밀리초) | F-SIM-03·08·09 |
| `signed_body` | bytea | N | 없음 | 서명한 사건 원문. 다시 보낼 때 같은 바이트를 보냄 | F-SIM-03·07~10 |
| `signature` | bytea | N | 없음 | 단말 서명(Ed25519, 64바이트). 서명 불일치 재현이면 다른 키로 만든 값 | F-SIM-03·07~10 |
| `occurred_at` | timestamptz | N | 없음 | 사건이 일어난 시각. 콘솔 표시용이고 rental에는 보내지 않음 | F-SIM-05 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_pending_event` | `device_id, event_seq` | 단말 안에서 순번이 겹치지 않음. rental의 중복 기준 (단말 공개키, 순번)과 같은 단위 | S1 1단계 |
| FK | `fk_pending_event_virtual_device` | `device_id → virtual_device(device_id)` | 사건을 만든 단말 | S1 |
| CHECK | `ck_pevt_tenant` | `tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | D-SIM-43 |
| CHECK | `ck_pevt_type` | `event_seq >= 1 AND boot_no >= 1 AND elapsed_ms >= 0 AND event_type IN ('UNLOCK_EXEC','UNLOCK_RESULT','TEMP_UNLOCK','LOCK_RESULT','SESSION_END')` | 사건 종류 다섯 가지만 저장 | S1 입력 |
| CHECK | `ck_pevt_ref` | `(event_type IN ('UNLOCK_EXEC','UNLOCK_RESULT')) = (request_id IS NOT NULL) AND (event_type = 'LOCK_RESULT' OR rental_id IS NOT NULL)` | 해제 실행·결과에는 요청 번호가, 잠금 결과 말고는 대여 번호가 있음 | S1 입력 |
| CHECK | `ck_pevt_sign` | `octet_length(signature) = 64 AND octet_length(signed_body) > 0` | 서명 길이 | Rent 부록 B.1 |

순번은 `virtual_device` 행을 잡은 채 `last_event_seq + 1`로 붙이고 같은 트랜잭션에서 이 행을 넣습니다. 보내는 묶음은 지금 연결된 지자체에서 생긴 행만 순번 순으로 100건(안)까지 읽습니다(API-RNT-11의 한도, D-SIM-43). 확인 순번이 나아갔고 사건이 남았으면 이어서 보냅니다. 봉인된 사건 기록(F-SIM-07 5단계)은 지금 연결된 지자체에서 생긴 행 전부를 묶어 만들고 저장하지 않습니다.

확인 순번을 받으면 `DELETE … WHERE device_id = ? AND tenant_id = ? AND event_seq <= ?`로 지웁니다(3.1). 허가값에 담긴 확인 순번(F-SIM-08 3단계)도 같은 방식입니다. 재부팅 재현은 이 행들을 지우지 않습니다(F-SIM-04 A1).

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `event_type` | UNLOCK_EXEC | 해제 실행 | F-SIM-08 5단계 |
| `event_type` | UNLOCK_RESULT | 해제 결과 | F-SIM-08 6단계 |
| `event_type` | TEMP_UNLOCK | 임시잠금 해제 | F-SIM-09 3단계 |
| `event_type` | LOCK_RESULT | 잠금 결과 | F-SIM-03 6단계 |
| `event_type` | SESSION_END | 세션 종료. `content.reason`은 `APP_REQUEST`(앱의 종료 요청) 하나 | F-SIM-09 A1, D-SIM-28 |

### 3.7 lock_result

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `device_id` | varchar(40) | N | 없음 | 가상 단말 번호 | F-SIM-03·07·09 |
| `event_seq` | bigint | N | 없음 | 이 잠금 결과의 사건 순번 | F-SIM-03·09 |
| `locked_at` | timestamptz | N | 없음 | 레버를 잠근 시각 | F-SIM-03 |
| `is_fully_locked` | boolean | N | 없음 | 완전히 잠겼는지. 레버 덜 잠김 재현이면 false | F-SIM-03 |
| `rental_id` | varchar(40) | Y | 없음 | 잠글 때 세션에 있던 대여 번호 | F-SIM-03·09 |
| `own_beacon_id` | varchar(40) | Y | 없음 | 반납 판정용 자기 지자체 대표 비콘. 인식하지 못했으면 NULL | F-SIM-03 |
| `other_beacon_tenant_id` | varchar(3) | Y | 없음 | 안내용 다른 지자체 대표 비콘의 지자체 번호 | F-SIM-03 |
| `other_beacon_id` | varchar(40) | Y | 없음 | 그 비콘의 고정 식별번호 | F-SIM-03 |
| `signed_body` | bytea | N | 없음 | 서명한 잠금 결과 원문. 재전송과 보조 반납 확인이 같은 바이트를 씀 | F-SIM-03·09 |
| `signature` | bytea | N | 없음 | 단말 서명(64바이트) | F-SIM-03·09 |
| `verify_key_enc` | bytea | Y | 없음 | 이 잠금 결과를 받아 갈 수 있는 세션 키(암호화). 해제·세션 종료에는 쓰지 못함 | F-SIM-09 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_lock_result` | `device_id` | 가상 단말당 마지막 한 건 | D-SIM-12 |
| FK | `fk_lock_result_virtual_device` | `device_id → virtual_device(device_id)` | 잠근 단말 | F-SIM-03 |
| CHECK | `ck_lockres_ref` | `event_seq >= 1 AND (verify_key_enc IS NULL OR rental_id IS NOT NULL) AND (other_beacon_id IS NULL) = (other_beacon_tenant_id IS NULL) AND (other_beacon_tenant_id IS NULL OR other_beacon_tenant_id ~ '^[0-9]{3}$')` | 검증 자료는 대여가 있던 잠금에만 있음. 다른 지자체 비콘은 지자체 번호와 한 쌍 | D-SIM-18, S2 |
| CHECK | `ck_lockres_sign` | `octet_length(signature) = 64 AND octet_length(signed_body) > 0` | 서명 길이 | Rent 부록 B.1 |

잠글 때 `INSERT … ON CONFLICT (device_id) DO UPDATE`로 덮어쓰고, 이전 GPS 목록(`lock_gps_point`)을 지운 뒤 새로 넣습니다. 이전 잠금에 묶였던 검증 자료도 함께 사라지므로 버린 세션의 키는 '그 마지막 잠금 결과 확인'에만 쓰입니다(D-SIM-18).

`verify_key_enc`에는 잠글 때 세션에 있던 세션 키를 넣습니다. 세션을 버린 잠금(같은 지자체 비콘 인식)이든 남긴 잠금(비콘 없음, 레버 덜 잠김)이든 같습니다. F-SIM-09 A2는 이 값으로만 요청 증명을 확인하며 `session_request`에 남기지 않고, 해제·세션 종료는 `device_session`의 키로만 확인합니다.

이미 잠긴 단말을 다시 잠그면 행을 바꾸지 않습니다(F-SIM-03 E1). `UPDATE virtual_device SET lock_state = 'LOCKED' WHERE device_id = ? AND lock_state = 'OPEN'`이 1행일 때만 잠금 결과를 만듭니다. 레버 덜 잠김 재현(A2)은 잠금 상태를 바꾸지 않고 `is_fully_locked = false`인 잠금 결과만 만듭니다.

### 3.8 lock_gps_point

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `device_id` | varchar(40) | N | 없음 | 가상 단말 번호 | F-SIM-03·09 |
| `point_seq` | integer | N | 없음 | 잰 순서. 1이 가장 먼저 잰 것 | F-SIM-03 |
| `latitude` | numeric(10,7) | N | 없음 | 위도 | F-SIM-03 |
| `longitude` | numeric(10,7) | N | 없음 | 경도 | F-SIM-03 |
| `h_accuracy_m` | numeric(7,2) | N | 없음 | 수평 오차(m) | F-SIM-03 |
| `measured_at` | timestamptz | N | 없음 | 잰 시각 | F-SIM-03 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_lock_gps_point` | `device_id, point_seq` | 잠금 결과 안에서 순서가 겹치지 않음 | D-SIM-15 |
| FK | `fk_lock_gps_point_lock_result` | `device_id → lock_result(device_id) ON DELETE CASCADE` | 잠금 결과의 GPS 목록. 잠금 결과 없이 남지 않음 | D-SIM-15 |
| CHECK | `ck_lgps_seq` | `point_seq BETWEEN 1 AND 5` | 최근 최대 5개 | D-SIM-15, Rent D-RNT-49 |
| CHECK | `ck_lgps_coord` | `latitude BETWEEN -90 AND 90 AND longitude BETWEEN -180 AND 180 AND h_accuracy_m >= 0` | 좌표 범위와 오차 | 규격 7.1 |

멈춘 시각(`virtual_location.stopped_at`)부터 잠근 뒤 3초까지 1초에 하나씩 잰 것으로 계산해, 최근 5개까지 잰 만큼만 넣습니다. 멈추자마자 잠그면 4개 이하입니다(Bike 부록 B.1). GPS 없음 재현이면 한 행도 넣지 않아 빈 목록이 됩니다. 수평 오차는 8m(안)입니다. GPS 어긋남 재현이면 모든 위치를 약 150m(안) 옮겨 수평 오차 50m(안) 이하인 위치를 3개 이상, 가운데 위치가 대여소에서 100m(안)를 넘게 넣습니다(R-SIM-06). 창고에서 잠그면 좌표가 없어 빈 목록입니다.

### 3.9 bike_copy

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `bike_no` | varchar(10) | N | 없음 | 자전거 식별번호. bike가 발급 | F-SIM-01·11 |
| `tenant_id` | varchar(3) | N | 없음 | 소속 지자체 번호 | F-SIM-01·11 |
| `key_fingerprint` | varchar(64) | Y | 없음 | EV-BIK-01의 '현재' 공개키의 SHA-256. 공개키가 비어 오면 NULL. '이전' 공개키는 저장하지 않음 | F-SIM-01·11 |
| `bike_version` | bigint | N | 없음 | 반영한 자전거 버전 | F-SIM-11 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_bike_copy` | `bike_no` | 자전거당 한 행 | D-SIM-20 |
| CHECK | `ck_bike_no` | `bike_no ~ '^[0-9]{3}-[0-9]{6}$' AND tenant_id = left(bike_no, 3) AND bike_version >= 1 AND (key_fingerprint IS NULL OR key_fingerprint ~ '^[0-9a-f]{64}$')` | 식별번호 형식과 소속, 지문 형식 | 규격 1장 |
| INDEX | `ix_bike_fingerprint` | `(key_fingerprint) WHERE key_fingerprint IS NOT NULL` | 키를 적재할 때 같은 공개키의 자전거 찾기(F-SIM-01 4단계) | D-SIM-06 |

**반영.** `INSERT … ON CONFLICT (bike_no) DO NOTHING`이 0행이면 그 행을 `FOR UPDATE`로 잡아 바뀌기 전 지문을 읽고, 버전이 더 클 때만 바꿉니다. 지문이 바뀌었을 때만 같은 트랜잭션에서 가상 단말의 연결을 맞춥니다(3.1). 보통 토픽과 대량 토픽의 순서가 섞이거나 같은 이벤트가 다시 와도 더 큰 버전만 남습니다(F-SIM-11 E2).

맞는 가상 단말이 아직 없으면 사본만 남고(F-SIM-11 E1), 키를 적재할 때 `ix_bike_fingerprint`로 찾아 연결합니다. 키 적재는 `LOCK TABLE bike_copy IN SHARE ROW EXCLUSIVE MODE`를 먼저 잡고 가상 단말을 넣습니다. 그 사이의 자전거 변경은 적재가 커밋한 뒤 반영되어 새 가상 단말을 봅니다(D-SIM-38). 같은 공개키를 가리키는 자전거가 둘이면 식별번호가 작은 쪽 하나만 연결하고 나머지는 연결하지 않습니다(안, 7장).

### 3.10 station_copy

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `station_id` | varchar(40) | N | 없음 | 대여소 번호. station이 발급 | F-SIM-02·03·10·11 |
| `tenant_id` | varchar(3) | N | 없음 | 소속 지자체 번호 | F-SIM-02·11 |
| `latitude` | numeric(10,7) | N | 없음 | 위도 | F-SIM-02·03·10·11 |
| `longitude` | numeric(10,7) | N | 없음 | 경도 | F-SIM-02·03·10·11 |
| `status` | varchar(24) | N | 없음 | 운영 상태. station의 코드 그대로 | F-SIM-02·11 |
| `capacity` | integer | N | 없음 | 거치대 수 | F-SIM-02·11 |
| `station_version` | bigint | N | 없음 | 반영한 대여소 버전 | F-SIM-11 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_station_copy` | `station_id` | 대여소당 한 행 | D-SIM-14 |
| CHECK | `ck_stn_tenant` | `tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |
| CHECK | `ck_stn_value` | `tenant_id = left(station_id, 3) AND status IN ('WAIT_INSTALL','OPERATING','PAUSED','CLOSED') AND capacity >= 0 AND station_version >= 1 AND latitude BETWEEN -90 AND 90 AND longitude BETWEEN -180 AND 180` | 소속, 운영 상태 코드, 거치대 수, 좌표 범위 | Station ERD 3.2 |
| INDEX | `ix_stn_tenant` | `(tenant_id, station_id) WHERE status = 'OPERATING'` | 일괄 놓기 대상인 운영 대여소 찾기 | D-SIM-11 |

**반영.** `bike_copy`와 같이 더 큰 `station_version`만 반영합니다. 바뀐 행이 1일 때만 같은 트랜잭션에서 그 대여소의 `virtual_beacon`을 EV-STN-01의 설치 목록으로 바꿉니다. 행을 지우지 않습니다. 폐쇄된 대여소도 남겨 놓인 가상 자전거의 좌표를 읽습니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `status` | WAIT_INSTALL | 설치 대기 | Station 0.3 |
| `status` | OPERATING | 운영. 일괄 놓기는 이 상태의 대여소에만 | Station 0.3, F-SIM-02 A1 |
| `status` | PAUSED | 일시 중지 | Station 0.3 |
| `status` | CLOSED | 폐쇄 | Station 0.3 |

### 3.11 virtual_beacon

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `beacon_id` | varchar(40) | N | 없음 | 고정 비콘 식별번호. station의 값(지자체 번호로 시작) | F-SIM-03·04·05·10·11 |
| `tenant_id` | varchar(3) | N | 없음 | 광고하는 지자체 번호 | F-SIM-03·10·11 |
| `station_id` | varchar(40) | N | 없음 | 설치 대여소 번호. 철거 뒤에도 마지막 대여소를 남김 | F-SIM-03·05·10·11 |
| `status` | varchar(10) | N | 'INSTALLED' | 설치 상태 | F-SIM-03·10·11 |
| `station_version` | bigint | N | 없음 | 이 상태를 정한 대여소 버전 | F-SIM-11 |
| `removed_at` | timestamptz | Y | 없음 | 철거를 반영한 시각 | F-SIM-11 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_virtual_beacon` | `beacon_id` | 비콘당 한 행. 같은 번호를 다시 받아도 늘지 않음 | D-SIM-07 |
| FK | `fk_virtual_beacon_station_copy` | `station_id → station_copy(station_id)` | 설치 대여소. 대여소 사본과 같은 트랜잭션에서 넣음 | F-SIM-11 4단계 |
| CHECK | `ck_beacon_tenant` | `tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |
| CHECK | `ck_beacon_value` | `status IN ('INSTALLED','REMOVED') AND (status = 'REMOVED') = (removed_at IS NOT NULL) AND station_version >= 1 AND left(beacon_id, 4) = tenant_id \|\| '-' AND left(station_id, 3) = tenant_id` | 설치 상태와 철거 시각이 맞음. 비콘 번호와 설치 대여소가 같은 지자체 | D-SIM-07, Station ERD 3.5 |
| INDEX | `ix_beacon_station` | `(station_id, beacon_id) WHERE status = 'INSTALLED'` | 대여소에 설치된 비콘 읽기(S2 2단계). 식별번호가 작은 순 | S2 |

대여소 버전이 오를 때 목록에 있는 번호는 `INSERT … ON CONFLICT (beacon_id) DO UPDATE … WHERE virtual_beacon.station_version < EXCLUDED.station_version`으로 넣고, 그 대여소의 설치 행 중 목록에 없는 번호는 `REMOVED`로 바꿉니다. station은 철거한 번호를 다시 쓰지 않으므로 보통은 철거된 행이 다시 설치로 돌아오지 않습니다(Station ERD 3.5). 그래도 철거된 번호가 저장된 것보다 높은 대여소 버전의 목록에 오면 원본인 station을 따라 설치로 되돌립니다.

모의 수신 세기는 저장하지 않습니다. 모든 가상 비콘이 같은 세기와 같은 인식 시각이라, 대표 비콘은 식별번호가 가장 작은 것이 됩니다(S2 3단계). 꺼짐 재현이 켜진 비콘은 `anomaly_setting`에서 걸러 냅니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `status` | INSTALLED | 설치. 광고함 | F-SIM-11 4단계 |
| `status` | REMOVED | 철거. 광고하지 않음 | F-SIM-11 4단계 |

### 3.12 copy_sync

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `tenant_id` | varchar(3) | N | 없음 | 지자체 번호 | F-SIM-11 |
| `source` | varchar(10) | N | 없음 | 대조할 원본 | F-SIM-11 |
| `next_sync_at` | timestamptz | N | 없음 | 다음 대조 시각. 시작 시각(기본 02:00)부터 지자체별로 나눈 시각(안). 응답이 없으면 1시간(안) 뒤 | F-SIM-11 |
| `last_synced_at` | timestamptz | Y | 없음 | 마지막으로 대조를 끝낸 시각 | F-SIM-05·11 |
| `fail_count` | integer | N | 0 | 이어진 무응답 횟수. 대조를 끝내면 0 | F-SIM-11 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_copy_sync` | `tenant_id, source` | 지자체와 원본마다 한 행 | D-SIM-14 |
| CHECK | `ck_sync_tenant` | `tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |
| CHECK | `ck_sync_source` | `source IN ('BIKE','STATION') AND fail_count >= 0` | 원본 두 가지만 | F-SIM-11 5단계 |
| INDEX | `ix_sync_due` | `(next_sync_at)` | 대조할 때가 된 지자체 찾기 | F-SIM-11 5단계 |

1분마다 대조할 때가 된 행을 찾기 전에, 배포 설정의 지자체마다 `INSERT … ON CONFLICT DO NOTHING`으로 두 행을 만듭니다. 이미 있는 행은 바꾸지 않습니다. 처음 `next_sync_at`은 만드는 때 뒤의 첫 대조 시각입니다. 이벤트를 한 번도 받지 못한 지자체도 대조하기 위해서입니다(D-SIM-45).

**pod 2개.** `UPDATE … SET next_sync_at = 다음 날 시각 WHERE tenant_id = ? AND source = ? AND next_sync_at = 읽은 값`이 1행인 pod만 대조합니다. 응답이 없거나 받은 값을 반영하지 못하면 `next_sync_at`을 1시간 뒤로, `fail_count`를 1 올립니다(F-SIM-11 E4). 대조가 두 번 돌아도 버전 비교라 결과가 같습니다.

**시각(안).** 시작 시각에 지자체 번호를 60으로 나눈 나머지만큼 분을 더합니다(`001`은 02:01). 시작 시각은 한국 시각이고 설정 `moduta.simulator.copy-sync.start-time`(기본 `02:00`)으로 바꿉니다. 바꾼 값은 다음 시각을 새로 정할 때부터 쓰므로, 이미 정해진 `next_sync_at`은 한 번 그대로 지나갑니다. 1분마다 `ix_sync_due`로 때가 된 행을 찾으므로, 시작 시각에 꺼져 있던 환경은 켜진 뒤 바로 대조합니다. 받은 상세는 자전거나 대여소 한 건마다 한 트랜잭션으로 반영합니다.

**대상.** 배포 설정 `moduta.tenants`에 있는 지자체의 행만 만들고 찾습니다. 지자체를 철거해 목록에서 빼면 행은 그대로 남고 bike와 station을 더 부르지 않습니다. 다시 넣으면 `next_sync_at`이 이미 지났으므로 바로 대조합니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `source` | BIKE | 그 지역 bike의 Bike F-BIK-08 사본 대조용 조회 | F-SIM-11 5단계 |
| `source` | STATION | 그 지역 station의 Station F-STN-11 사본 대조용 조회 | F-SIM-11 5단계 |

### 3.13 server_key

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `tenant_id` | varchar(3) | N | 없음 | 이 키를 쓰는 지역 rental의 지자체 번호 | F-SIM-01·05·07~09 |
| `key_use` | varchar(10) | N | 없음 | 키의 쓰임 | F-SIM-01·07~09 |
| `key_id` | varchar(40) | N | 없음 | 서버 키 ID. 허가 토큰과 허가값에 담겨 옴. 봉인 공개키는 `SEAL`로 고정 | F-SIM-01·07·08 |
| `public_key` | bytea | N | 없음 | 공개키 32바이트(서명은 Ed25519, 봉인은 X25519) | F-SIM-01·07~09 |
| `registered_by` | varchar(40) | N | 없음 | 넣은 ROOT의 계정 번호 | F-SIM-01 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_server_key` | `tenant_id, key_use, key_id` | 지자체의 키 ID마다 한 행. 봉인 공개키는 지자체마다 한 행뿐 | F-SIM-01 A1, D-SIM-29 |
| CHECK | `ck_skey_tenant` | `tenant_id ~ '^[0-9]{3}$'` | 지자체 번호 형식 | 규격 7.1 |
| CHECK | `ck_skey_use` | `key_use IN ('SIGN','SEAL') AND (key_use = 'SIGN' OR key_id = 'SEAL') AND octet_length(public_key) = 32` | 쓰임 두 가지. 봉인 공개키는 지자체마다 하나만 둠 | F-SIM-01 A1, D-BIK-23 |

단말 공통 설정 입력은 지자체 하나의 전체 교체입니다(D-SIM-24·29). 서명 키 ID의 형식과 지자체 번호는 저장하기 전에 확인하고, 틀리면 아무 행도 바꾸지 않습니다(D-SIM-32). 한 트랜잭션에서 `LOCK TABLE server_key IN SHARE ROW EXCLUSIVE MODE`로 겹친 입력을 줄 세운 뒤, 그 지자체의 행 가운데 넣은 목록에 없는 `SIGN` 행을 지우고 목록의 키는 `ON CONFLICT (tenant_id, key_use, key_id) DO UPDATE`로 넣거나 값을 바꿉니다. 봉인 공개키는 같은 방식으로 덮어씁니다. 옛 서명 공개키는 새 목록에 넣지 않으면 빠지므로 빼는 기능을 따로 두지 않습니다. 가상 단말은 `virtual_device.tenant_id`와 토큰의 키 ID로 행을 찾고, 없으면 '응답 없음'입니다(F-SIM-07 E1). 잠금은 ROOT의 입력 한 건 동안만 잡는 트랜잭션 잠금이고 스케줄 실행 잠금이 아닙니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `key_use` | SIGN | 서버 서명 공개키. 키 ID가 다른 것을 함께 둘 수 있음(서버 키 교체 중) | F-SIM-01 A1 |
| `key_use` | SEAL | 서버 봉인 공개키 | F-SIM-01 A1 |

### 3.14 anomaly_setting

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `target_type` | varchar(10) | N | 없음 | 대상 종류 | F-SIM-04·05 |
| `target_id` | varchar(40) | N | 없음 | 가상 단말 번호 또는 고정 비콘 식별번호. 결제 시뮬레이터는 `PG` | F-SIM-04·05 |
| `anomaly_type` | varchar(24) | N | 없음 | 재현 종류(R-SIM-06) | F-SIM-03~10·12·13 |
| `turned_on_at` | timestamptz | N | now() | 켠 시각 | F-SIM-04·05 |
| `turned_on_by` | varchar(40) | N | 없음 | 켠 ROOT의 계정 번호 | F-SIM-04 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_anomaly_setting` | `target_type, target_id, anomaly_type` | 같은 대상에 같은 재현은 한 번만 켜짐. 다시 켜면 충돌로 알고 처음 켠 시각을 돌려줌 | F-SIM-04 E2 |
| CHECK | `ck_anom_target` | `(target_type = 'DEVICE' AND anomaly_type IN ('LTE_DOWN','BLE_NO_RESPONSE','UNLOCK_BLOCKED','UNLOCK_SENSOR_ERROR','LEVER_HALF_LOCKED','SIGNATURE_MISMATCH','FAKE_CANDIDATE','GPS_NONE','GPS_OFFSET')) OR (target_type = 'BEACON' AND anomaly_type = 'BEACON_OFF') OR (target_type = 'PG' AND target_id = 'PG' AND anomaly_type IN ('CANCEL_DECLINE','CANCEL_NO_RESPONSE','ALL_NO_RESPONSE'))` | 대상에 맞는 재현만 저장. 무단 열림·재부팅은 한 번 일어나고 끝나 저장하지 않음 | R-SIM-06, F-SIM-04 E1·A1 |
| INDEX | `ix_anom_type` | `(anomaly_type, target_id)` | 종류별로 켜진 대상 찾기(상태 보고에서 LTE 끊김 단말 거르기 등) | F-SIM-10 E1 |

켬은 `INSERT … ON CONFLICT DO NOTHING`, 끔은 `DELETE`입니다. LTE 끊김을 끈 `DELETE`가 1행일 때만 그 단말의 `next_event_send_at`을 지금으로 당겨 쌓인 사건을 보냅니다(F-SIM-04 4단계). 두 pod가 동시에 꺼도 한 번만 당깁니다. 지금 연결된 지자체에서 생긴 미전송 사건이 없으면 당기지 않습니다.

대상마다 한 트랜잭션입니다. 한 요청에 100대(안)까지 오므로 한꺼번에 잠그면 앱 요청이 오래 기다리고, 도착한 단말의 대여소를 단말보다 먼저 잡는 순서(3.2)도 지킬 수 없습니다. 가상 단말과 가상 비콘은 지우지 않으므로 대상이 있는지는 처음에 한 번만 확인합니다. 상한은 도착 뒤 잠금이 모두 겹쳐도 Gateway의 응답 대기 10초 안에 끝나도록 정했습니다. 가상 단말은 `virtual_device` 행을 잡고 도착과 예약한 잠금을 반영한 뒤에 바꿉니다(D-SIM-41). 가상 비콘은 `move_to_station_id`가 그 비콘의 대여소이고 도착 시각이 지난 단말을 단말마다 한 트랜잭션으로 먼저 잠근 뒤에 바꿉니다.

대상이 세 종류라 FK를 걸지 않습니다. 켤 때 대상이 있는지 확인합니다. 무단 열림과 재부팅은 `virtual_device` 행을 잡은 채 하는 갱신(`lock_state = 'LOCKED'`일 때만 열림, `boot_no` +1과 `booted_at`)과 `console_action` 기록으로 끝납니다. 재부팅은 같은 트랜잭션에서 세션 키(3.3)와 쓰지 않은 난수(3.4)도 버립니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `target_type` | DEVICE | 가상 단말 | R-SIM-06 |
| `target_type` | BEACON | 가상 비콘 | R-SIM-06 |
| `target_type` | PG | 결제 시뮬레이터 | R-SIM-06 |
| `anomaly_type` | LTE_DOWN | LTE 끊김 | R-SIM-06 |
| `anomaly_type` | BLE_NO_RESPONSE | BLE 응답 없음 | R-SIM-06 |
| `anomaly_type` | UNLOCK_BLOCKED | 해제 안 됨 | R-SIM-06 |
| `anomaly_type` | UNLOCK_SENSOR_ERROR | 해제 센서 오류 | R-SIM-06 |
| `anomaly_type` | LEVER_HALF_LOCKED | 레버 덜 잠김 | R-SIM-06 |
| `anomaly_type` | SIGNATURE_MISMATCH | 서명 불일치 | R-SIM-06 |
| `anomaly_type` | FAKE_CANDIDATE | 가짜 후보 | R-SIM-06 |
| `anomaly_type` | GPS_NONE | GPS 없음. GPS 어긋남과 함께 켜져 있으면 이쪽을 따름(안) | R-SIM-06 |
| `anomaly_type` | GPS_OFFSET | GPS 어긋남 | R-SIM-06 |
| `anomaly_type` | BEACON_OFF | 꺼짐 | R-SIM-06 |
| `anomaly_type` | CANCEL_DECLINE | 취소 거절 | R-SIM-06 |
| `anomaly_type` | CANCEL_NO_RESPONSE | 취소 응답 없음 | R-SIM-06 |
| `anomaly_type` | ALL_NO_RESPONSE | 전체 응답 없음 | R-SIM-06 |

### 3.15 mock_payment

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `payment_id` | varchar(40) | N | 없음 | 결제 번호. payment가 발급. 승인의 멱등 키 | F-SIM-05·12·13 |
| `amount` | integer | N | 없음 | 승인액(원). payment의 카드 결제액 | F-SIM-12 |
| `mock_card` | varchar(40) | N | 없음 | 모의 카드. payment가 넘긴 값 그대로(D-SIM-21) | F-SIM-05·12 |
| `result` | varchar(10) | N | 없음 | 승인 결과 | F-SIM-05·12·13 |
| `is_responded` | boolean | N | 없음 | 승인 요청에 답했는지. 응답 없음·늦은 승인 카드는 false | F-SIM-12 |
| `requested_at` | timestamptz | N | 없음 | 승인 요청을 받은 시각. 콘솔의 처리 시각 | F-SIM-05·12 |
| `visible_at` | timestamptz | N | 없음 | 거래 조회에 보이기 시작하는 시각. 늦은 승인 카드만 요청 뒤 5분(안), 나머지는 요청 시각 | F-SIM-13 |
| `canceled_total` | integer | N | 0 | 취소됨 누계(원) | F-SIM-12 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_mock_payment` | `payment_id` | 같은 결제 번호는 한 거래. 다시 요청하면 처음 결과 | R-SIM-04 |
| CHECK | `ck_mpay_card` | `mock_card IN ('APPROVE','DECLINE','NO_RESPONSE_APPROVE','NO_RESPONSE_DECLINE','LATE_APPROVE') AND result IN ('APPROVED','DECLINED') AND (mock_card IN ('APPROVE','NO_RESPONSE_APPROVE','LATE_APPROVE')) = (result = 'APPROVED') AND is_responded = (mock_card IN ('APPROVE','DECLINE'))` | 기록하는 카드 다섯 가지와 그 결과. 도달 실패 카드는 기록하지 않음 | R-SIM-04, D-SIM-21 |
| CHECK | `ck_mpay_amount` | `amount > 0 AND canceled_total >= 0 AND canceled_total <= amount AND (result = 'APPROVED' OR canceled_total = 0)` | 취소 누계가 승인액을 넘지 않음. 승인되지 않은 결제는 취소 누계가 0 | R-SIM-04 |
| CHECK | `ck_mpay_visible` | `visible_at >= requested_at AND (mock_card = 'LATE_APPROVE' OR visible_at = requested_at)` | 늦은 승인 카드만 조회에 늦게 보임 | R-SIM-04 |

**같은 결제 번호.** `INSERT … ON CONFLICT (payment_id) DO NOTHING` 뒤 행을 읽습니다. 금액과 모의 카드가 처음과 같으면 처음 결과로 답하고(`is_responded = false`면 다시 답하지 않음), 다르면 거절하고 처음 거래를 그대로 둡니다(F-SIM-12 E3). 도달 실패 카드는 행을 넣지 않고 같은 결제 번호의 행이 있는지만 보며, 있으면 거절합니다. 두 pod에 같은 승인이 동시에 와도 한 행입니다.

**거래 조회(F-SIM-13).** 늦은 승인 카드는 `visible_at <= ?`일 때만 답하고 그 전에는 '거래 없음'입니다. 나머지 카드는 시각을 비교하지 않고 답합니다. DB의 시계를 맞춰 시각이 조금 뒤로 가도 이미 답한 거래를 '거래 없음'으로 답하지 않게 하려는 것입니다. 늦은 승인을 바꾸는 스케줄이 필요 없습니다.

**판정하는 시각.** `requested_at`과 `visible_at`, 거래 조회와 취소가 `visible_at`과 비교하는 시각은 모두 pod의 시계가 아니라 이 DB의 `clock_timestamp()`입니다([디렉터리 설계](../백엔드_디렉터리_설계.md) 4.7). 두 pod의 시계가 어긋나도, 거래 조회가 승인으로 답한 뒤에 온 취소를 승인되지 않은 결제로 거절하지 않습니다.

지자체 번호는 두지 않습니다. payment가 결제 번호·금액·모의 카드만 넘기고, 결제 시뮬레이터는 지자체를 가리지 않습니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `result` | APPROVED | 승인 | 0.3 |
| `result` | DECLINED | 거절 | 0.3 |
| `mock_card` | APPROVE | 승인 카드 | R-SIM-04 |
| `mock_card` | DECLINE | 거절 카드 | R-SIM-04 |
| `mock_card` | NO_RESPONSE_APPROVE | 응답 없음·승인 카드 | R-SIM-04 |
| `mock_card` | NO_RESPONSE_DECLINE | 응답 없음·거절 카드 | R-SIM-04 |
| `mock_card` | LATE_APPROVE | 늦은 승인 카드 | R-SIM-04 |
| `mock_card` | (UNREACHABLE) | 도달 실패 카드. payment는 이 값을 넘기지만 simulator는 행을 만들지 않음 | R-SIM-04 |

### 3.16 mock_cancel

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `refund_id` | varchar(40) | N | 없음 | 환불 번호. payment가 발급. 취소의 멱등 키 | F-SIM-05·12·13 |
| `payment_id` | varchar(40) | N | 없음 | 결제 번호. 기록이 없는 결제의 취소도 거절로 남기므로 FK를 걸지 않음 | F-SIM-05·12 |
| `cancel_amount` | integer | N | 없음 | 취소액(원) | F-SIM-05·12 |
| `result` | varchar(16) | N | 없음 | 취소 결과 | F-SIM-05·12·13 |
| `decline_reason` | varchar(16) | Y | 없음 | 취소 거절의 이유 | F-SIM-05·12 |
| `is_responded` | boolean | N | 없음 | 취소 요청에 답했는지. 취소 응답 없음 재현이면 false | F-SIM-12 |
| `processed_at` | timestamptz | N | 없음 | 처리 시각 | F-SIM-05·12·13 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_mock_cancel` | `refund_id` | 같은 환불 번호는 한 번만 처리. 다시 요청하면 처음 결과 | R-SIM-04 |
| CHECK | `ck_mcancel_result` | `cancel_amount > 0 AND result IN ('CANCELED','CANCEL_DECLINED') AND (result = 'CANCEL_DECLINED') = (decline_reason IS NOT NULL) AND (decline_reason IS NULL OR decline_reason IN ('NOT_APPROVED','OVER_AMOUNT','ANOMALY'))` | 결과 두 가지. 거절에만 이유가 있음 | R-SIM-04, F-SIM-12 E1 |
| INDEX | `ix_mcancel_payment` | `(payment_id, processed_at)` | 결제 번호로 취소 내역 보기(F-SIM-05) | F-SIM-05 |

**누계 초과 막기.** 한 트랜잭션에서 `UPDATE mock_payment SET canceled_total = canceled_total + ? WHERE payment_id = ? AND result = 'APPROVED' AND (mock_card <> 'LATE_APPROVE' OR visible_at <= ?) AND ? <= amount - canceled_total`을 먼저 하고, 1행이면 `CANCELED`, 0행이면 `CANCEL_DECLINED`로 이 행을 넣습니다. 취소액을 누계에 더해 비교하면 큰 금액에서 integer 범위를 넘으므로 승인액에서 누계를 뺀 값과 비교합니다. 취소 거절 재현이 켜져 있으면 누계를 갱신하지 않고 `ANOMALY`로 넣습니다(D-SIM-33). 서로 다른 환불 번호의 취소가 두 pod에 동시에 와도 누계가 승인액을 넘지 않습니다. `ck_mpay_amount`가 마지막 방어선입니다.

`visible_at`과 비교하는 시각은 이 트랜잭션에서 같은 환불 번호의 행이 있는지 찾은 다음에 한 번 읽고, `processed_at`에도 같은 값을 씁니다(3.15 판정하는 시각). 먼저 읽으면 그 사이에 다른 pod가 취소한 늦은 승인을 아직 보이지 않는 것으로 보아, 취소됨으로 답하면서 취소 누계를 비울 수 있습니다.

이 행은 `INSERT … ON CONFLICT (refund_id) DO NOTHING`으로 넣습니다. 같은 환불 번호가 동시에 오면 늦은 쪽은 0행이므로 트랜잭션 전체(누계 갱신 포함)를 되돌리고, 새 트랜잭션에서 처음 결과와 시각을 다시 읽어 답합니다(처음과 내용이 같고 `is_responded = false`면 다시 답하지 않음, D-SIM-36). 취소 누계는 이 테이블에 저장하지 않고 `mock_payment.canceled_total`의 지금 값으로 답합니다. 원 결제 행이 없거나 늦은 승인 카드의 `visible_at`이 아직 지나지 않았으면 비웁니다(D-SIM-34). 취소액이나 결제 번호가 처음과 다르면 거절하고 처음 기록을 그대로 둡니다(F-SIM-12 E4, D-SIM-46).

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `result` | CANCELED | 취소됨 | 0.3 |
| `result` | CANCEL_DECLINED | 취소 거절 | 0.3 |
| `decline_reason` | NOT_APPROVED | 승인되지 않았거나 기록이 없는 결제 | F-SIM-12 E1 |
| `decline_reason` | OVER_AMOUNT | 취소 누계가 승인액을 넘음 | F-SIM-12 E1 |
| `decline_reason` | ANOMALY | 취소 거절 재현 | R-SIM-06 |

### 3.17 console_action

| 컬럼 | PostgreSQL 타입 | NULL | 기본값 | 의미·단위·원본 | 쓰는 기능 |
|---|---|---|---|---|---|
| `action_id` | bigint | N | 자동 증가 | 기록 순번. 밖에 내보내지 않는 내부 번호 | F-SIM-05 |
| `operator_id` | varchar(40) | N | 없음 | 조작한 ROOT의 계정 번호. Gateway가 넘긴 값 | F-SIM-01~05 |
| `action_type` | varchar(20) | N | 없음 | 조작 종류 | F-SIM-01~05 |
| `target_type` | varchar(10) | N | 없음 | 대상 종류 | F-SIM-01~05 |
| `target_id` | varchar(40) | Y | 없음 | 가상 단말 번호, 고정 비콘 식별번호, 지자체 번호. 파일 적재·결제 시뮬레이터는 NULL | F-SIM-01~05 |
| `bike_no` | varchar(10) | Y | 없음 | 조작 당시 그 가상 단말에 연결돼 있던 자전거 식별번호 | F-SIM-02~05 |
| `detail` | jsonb | Y | 없음 | 조작 내용과 결과(놓을 곳, 도착 위치, 재현 종류, 적재·연결·실패 수 등). 개인키와 세션 키는 넣지 않음 | F-SIM-01~05 |
| `acted_at` | timestamptz | N | now() | 조작 시각 | F-SIM-01~05 |
| `created_at` | timestamptz | N | now() | 생성 시각 | 공통 |
| `updated_at` | timestamptz | N | now() | 최종 변경 시각 | 공통 |

| 구분 | 이름 | 컬럼·조건·참조 대상 | 보장할 동작 또는 조회 | 근거 결정 |
|---|---|---|---|---|
| PK | `pk_console_action` | `action_id` | 조작 기록 식별 | F-SIM-05 |
| CHECK | `ck_action_type` | `action_type IN ('KEY_LOAD','COMMON_KEY_SET','PLACE','PLACE_BULK','MOVE','LOCK','MOVE_LOCK','STOP','ANOMALY_ON','ANOMALY_OFF','FORCE_OPEN','REBOOT') AND target_type IN ('DEVICE','BEACON','PG','TENANT','NONE') AND (target_type IN ('PG','NONE')) = (target_id IS NULL)` | 조작 종류와 대상 종류. 대상이 하나로 정해지는 조작에만 대상 번호가 있음 | R-SIM-05, 0.2 |
| INDEX | `ix_action_time` | `(acted_at DESC)` | 최근 조작부터 보기 | F-SIM-05 |
| INDEX | `ix_action_target` | `(target_type, target_id, acted_at DESC) WHERE target_id IS NOT NULL` | 대상별 조작 기록 | F-SIM-05 |

조작과 같은 트랜잭션에서 넣고 고치지 않습니다. 여러 대를 한 번에 조작하면(목록 놓기, 여러 대상 재현) 대상마다 한 행, 파일 적재와 지자체 일괄 놓기는 수만 `detail`에 담아 한 행입니다.

| 컬럼 | 저장 코드 | 한글 상태·뜻 | 관련 규칙 |
|---|---|---|---|
| `action_type` | KEY_LOAD / COMMON_KEY_SET | 단말 키 파일 적재 / 단말 공통 설정 입력 | F-SIM-01 |
| `action_type` | PLACE / PLACE_BULK | 놓기 / 지자체 일괄 놓기 | F-SIM-02 |
| `action_type` | MOVE / LOCK / MOVE_LOCK / STOP | 옮기기 / 잠그기 / 옮긴 뒤 잠그기 / 지금 좌표에서 멈춤 | F-SIM-03 |
| `action_type` | ANOMALY_ON / ANOMALY_OFF | 이상 재현 켬 / 끔 | F-SIM-04 |
| `action_type` | FORCE_OPEN / REBOOT | 무단 열림 / 재부팅(한 번 일어나는 재현) | F-SIM-04 A1 |
| `target_type` | DEVICE / BEACON / PG | 가상 단말 / 가상 비콘 / 결제 시뮬레이터 | R-SIM-06 |
| `target_type` | TENANT / NONE | 지자체(일괄 놓기, 공통 설정) / 대상 없음(파일 적재) | F-SIM-01·02 |

## 4. 다른 서비스의 사본

| 사본 테이블 | 원본 서비스·ID | 수신 이벤트·초기 조회 | 버전 컬럼과 비교 범위 | 누락 대조 기능 |
|---|---|---|---|---|
| `bike_copy` | 지역 bike · 자전거 식별번호 | EV-BIK-01 자전거 자산 변경(보통 토픽과 대량 토픽). 식별번호, 소속, '현재' 공개키, 자전거 버전만 씀 | `bike_version`. 자전거마다 더 큰 값만 반영 | F-SIM-11 자산 사본 반영 5단계. 하루 한 번 Bike F-BIK-08 사본 대조용 조회 |
| `station_copy`, `virtual_beacon` | 지역 station · 대여소 번호, 고정 비콘 식별번호 | EV-STN-01 대여소 변경(보통 토픽과 대량 토픽). 소속, 좌표, 운영 상태, 거치대 수, 현재 설치된 비콘 목록, 대여소 버전을 씀. 자치구·행정동 코드는 쓰지 않음 | `station_version`. 대여소마다 더 큰 값만 반영하고 비콘 목록도 그 버전으로 통째로 바꿈 | F-SIM-11 자산 사본 반영 5단계. 하루 한 번 Station F-STN-11 사본 대조용 조회 |
| `server_key` | 지역 rental · 지자체 번호와 서버 키 ID | 이벤트 없음. ROOT가 F-SIM-01 단말 키 적재 A1로 넣음(실물 단말의 공장 설정에 해당, Bike D-BIK-23) | 없음. 지자체의 키 ID마다 마지막에 넣은 값 | 없음 |

`copy_sync`는 사본이 아니라 사본 대조의 진행 기록입니다. simulator는 중앙 서비스라 지자체마다 그 지역의 bike·station을 부릅니다.

아래 값은 사본 테이블 없이 받은 값을 그대로 저장합니다. 원본이 바뀌어도 맞추지 않습니다.

| 저장 위치 | 원본 서비스·ID | 받는 경로 |
|---|---|---|
| `device_session`, `unlock_attempt`, `session_request`, `pending_event`, `lock_result`의 `rental_id`, `request_id`, `issue_no`, 세션 유효 시간 | rental · 대여 번호, 요청 번호(대여 요청 번호 또는 임시잠금 해제 요청 번호), 발급 번호 | 앱이 전달한 허가 토큰과 허가값(F-SIM-07·08) |
| `virtual_device.acked_seq` | rental · 확인 순번 | Rent F-RNT-16 단말 메시지 수신의 응답, 허가값(F-SIM-08 3단계) |
| `mock_payment.payment_id`·`amount`·`mock_card`, `mock_cancel.refund_id`·`cancel_amount` | payment · 결제 번호, 환불 번호 | payment의 승인·취소 호출(F-SIM-12) |
| `console_action.operator_id`, `server_key.registered_by`, `anomaly_setting.turned_on_by` | account · 계정 번호 | Gateway가 넘긴 헤더 |

simulator가 다른 서비스에 주는 값은 가상 단말이 서명한 단말 응답·사건 기록·상태 보고와 결제 응답뿐입니다. rental은 사건을 (단말 공개키, 순번)으로, payment는 결제 번호·환불 번호로 가립니다. `mock_card`에 들어오는 값 목록은 3.15의 여섯 가지이고 payment가 같은 값을 40자 안에서 저장합니다([Payment ERD](../payment/Payment_ERD.md) 3.1, D-SIM-21).

## 5. 공통 테이블

[공통 테이블 정의](../공통_API·DB규격.md#10-공통-테이블)를 참조합니다.

| 테이블 | 사용 여부 | 적용 업무 또는 대체 제약 |
|---|---|---|
| `outbox_event` | 사용하지 않음 | 보내는 이벤트가 없음(0.6). rental에 보내는 사건 기록은 Kafka 이벤트가 아니라 단말 메시지이고, `pending_event`가 실물 단말의 보관함 노릇을 함. 확인 순번을 받을 때까지 1분마다 다시 보냄(S1) |
| `processed_event` | 사용하지 않음 | 받는 이벤트 둘 다 업무 번호와 버전으로 중복과 순서를 가림. EV-BIK-01은 `pk_bike_copy`와 `bike_version` 비교, EV-STN-01은 `pk_station_copy`와 `station_version` 비교. 같은 이벤트가 다시 오거나 보통·대량 토픽의 순서가 바뀌어도 더 큰 버전만 남음 |
| `idempotency_key` | 사용하지 않음 | 승인은 `pk_mock_payment`, 취소는 `pk_mock_cancel`로 처음 결과를 답함. 허가값은 `unlock_attempt`의 상태 조건으로 한 번만 실행. 세션 키 요청은 `pk_session_request`로 같은 요청 증명을 한 번만 실행하고 다시 오면 저장한 증거를 답함(D-SIM-27). 키 적재는 `uq_vdev_fingerprint`로 같은 파일을 다시 올리면 전체 거절. 놓기·옮기기·잠그기·이상 재현은 지금 상태를 조건으로 건 갱신과 `pk_anomaly_setting`이라 같은 조작을 다시 해도 결과가 같음 |

## 6. 보존과 삭제

simulator에는 회원의 개인정보가 없습니다. 계정 번호는 ROOT의 것만 남습니다. 지우는 일은 주기를 새로 만들지 않고 하루 한 번 사본 대조(F-SIM-11 5단계)에 얹습니다. 대조한 지자체가 있을 때마다 지우므로 하루에 여러 번 지워도 결과가 같습니다.

| 테이블 | 보존 시작점·기간 | 만료·탈퇴·철거 처리 | 근거 |
|---|---|---|---|
| `virtual_device`, `virtual_location` | 계속 둠 | 지우는 기능이 없음. 지자체가 철거돼도 가상 단말은 연결 대기로 남음 | D-SIM-16, D-SIM-19 |
| `server_key` | 다음 단말 공통 설정 입력까지 | 지자체 단위 전체 교체라 새 목록에 없는 서명 공개키는 그때 지움. 지자체가 철거돼도 남으며 API-SIM-09에 `isConfigured = false`로 보임 | D-SIM-24·29 |
| `device_session` | 세션을 버릴 때까지 | 잠금·세션 종료·세션 교체·식별번호 해제 때 지움 | D-SIM-18 |
| `unlock_attempt` | 난수를 낸 시각부터 하루(안) | 하루 한 번 `ix_unlock_purge`로 찾아 지움. 해제 실행이나 결과 사건이 `pending_event`에 남은 행은 rental이 확인할 때까지 남김. 지우면 같은 요청이 다시 왔을 때 해제하지 않은 것처럼 답함(F-SIM-07 A2). 만료된 난수와 임시 개인키도 이때 함께 지움. 상태 보고의 '최근 해제 실행 기록'은 그 안의 것만 담음 | D-SIM-17·30 |
| `session_request` | 실행한 시각부터 하루(안). 그 뒤에도 같은 단말과 대여의 유효한 세션이 있으면 그 세션이 끝나거나 만료될 때까지 | 하루 한 번 `ix_sreq_purge`로 찾아 지움(3.5). 식별번호를 뗄 때도 지움(안). 지운 뒤에 같은 요청 증명이 다시 오면 유효한 세션이 없어 실행되지 않음 | D-SIM-27 |
| `pending_event` | 확인 순번을 받을 때까지 | 확인 순번까지 지움. 식별번호를 뗀 단말과 다른 지자체의 자전거로 이어진 단말에 남은 것은 콘솔에 보이며 지우지 않음(D-SIM-43) | S1, F-SIM-11 E3 |
| `lock_result`, `lock_gps_point` | 다음 잠금까지 | 다음 잠금 결과로 덮어씀. 식별번호를 뗄 때 지움(안) | D-SIM-12, D-SIM-15 |
| `bike_copy`, `station_copy`, `virtual_beacon`, `copy_sync` | 계속 둠 | 원본에서 없어지지 않는 값. 철거된 비콘과 폐쇄된 대여소도 남김. 지자체가 철거돼도 남기고 사본 대조만 멈춤(3.12) | D-SIM-14, D-SIM-20 |
| `anomaly_setting` | 끌 때까지 | 끄면 지움 | F-SIM-04 |
| `mock_payment` | 승인은 계속 둠. 거절은 요청 시각부터 90일(안) | 거절만 하루 한 번 지움. 부분환불은 유효기간이 남아 있으면 90일 뒤에도 신청할 수 있어(Billing R-BIL-04), 승인을 지우면 그 환불이 원 결제 없음으로 거절됨 | R-SIM-04, F-SIM-12 |
| `mock_cancel` | 승인된 결제의 것은 계속 둠. 승인된 결제가 없는 것은 처리 시각부터 90일(안) | 승인된 결제가 없는 것만 하루 한 번 지움. payment는 결과가 확정될 때까지 기한 없이 같은 환불 번호로 다시 요청하므로(Payment F-PAY-07 4·5단계), 지우면 같은 환불이 취소 누계에 두 번 더해짐. 승인된 결제가 없는 취소는 다시 와도 거절이라 지워도 됨 | R-SIM-04, F-SIM-12 |
| `console_action` | 조작 시각부터 1년(안) | 하루 한 번 지움 | F-SIM-05 |

## 7. 미정

| 질문 | 영향받는 테이블·계약 | 협의 대상 | 확정 시점 |
|---|---|---|---|
| 단말 키 파일의 형식(기능명세서 5.2). 파일은 저장하지 않아 테이블에는 영향 없음 | F-SIM-01 요청 | 데이터셋을 만드는 쪽 | API 명세서 작성 때 |
| 같은 공개키를 가리키는 자전거가 둘일 때(지자체 간 중복). 식별번호가 작은 쪽만 연결하는 것으로 잡음. bike는 지자체 안에서만 중복을 막음 | `bike_copy`, `virtual_device` | 환우(bike) | 여러 지자체에 단말을 배정하기 전 |
| 식별번호를 뗄 때 세션·해제 기록·잠금 결과를 지우는 것(안)과, 10분 안에 위치가 바뀐 경우 상태 보고에 바뀐 뒤 좌표만 담는 것(안). 둘 다 적힌 대로 구현함 | `device_session`, `unlock_attempt`, `session_request`, `lock_result`, F-SIM-10 | 규성 | 구현 전 |
| 보존 기간(하루, 90일, 1년)과 예상 건수의 실제 숫자 | 6장, 2장 | 규성, 기획·운영 | 가상 도시 데이터셋의 크기가 정해질 때 |
| 단말 키 파일의 최대 크기. 10,000,000바이트(11만 1천 행) 적재가 개발 PC에서 40초 걸렸고 그중 30초가 키 짝 계산임. 배포 환경의 CPU가 더 느리면 Gateway의 응답 대기 60초를 넘길 수 있음. 넘겨도 적재는 끝나며, 다시 올리면 전부 겹침으로 거절됨. 파일을 나눠 올리면 됨 | `virtual_device`, API-SIM-01 | 규성 | 가상 도시 데이터셋의 크기가 정해질 때 |
| 상태 보고를 보낼 수 있는 단말 수. 100대 묶음이 모두 끝나야 다음 묶음을 집으므로, 한 지역이 응답하지 않으면 묶음마다 3초를 기다려 1분에 약 1,500대가 한계임. 단말이 1만 5천 대를 넘으면 그동안 다른 지자체의 보고도 10분을 넘겨 늦어짐. 넘을 것 같으면 지자체별로 묶거나 동시 전송 수만 제한 | F-SIM-10 | 규성 | 가상 도시 데이터셋의 크기가 정해질 때 |
