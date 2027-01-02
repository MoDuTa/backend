# 시뮬레이터(simulator) 서비스 API 명세서

> **시뮬레이터 콘솔, 앱의 BLE 대체 요청, 결제 시뮬레이터**
>
> 외부 API 15개 · 내부 API 4개 · 보내는 이벤트 0개 · 받는 이벤트 2개

- 담당 · 최규성 · 작성일 2026-12-19 · 초안
- 기준 · [시뮬레이터 기능명세서](./Simulator_기능명세서.md) 0.6·부록 B.4 · 기준 커밋 `e24e18a` · [시뮬레이터 ERD](./Simulator_ERD.md) · [SQL](./Simulator_ERD.sql)
- 적용 · [공통 API·DB 규격](../공통_API·DB규격.md) 1~6장과 8장, [공통 설계 문서](../공통_설계문서.md) 6~8장과 10장
- 경로 · Gateway가 외부 요청에서 `/api`를 뗀 뒤의 서비스 경로입니다. simulator는 중앙 서비스라 `X-Tenant-ID`로 지역을 고르지 않습니다. 내부 호출은 `http://simulator.central`로 직접 옵니다
- 부하 시험 · 여러 서비스의 API를 부르는 순서와 결과 대조 방법은 [부하 시험 API 호출 자료](./Simulator_부하시험_API자료.md)에 있습니다
- 이 문서에서 정한 구현 기준 · 경로와 필드 이름, 앱 요청을 `/me` 구역에 두는 것, 단말 동작의 결과('응답 없음', 거절 등)를 HTTP 오류가 아닌 200의 `result` 값으로 답하는 것, 단말 키 파일의 형식(안), 결제 시뮬레이터가 공통 응답 형식을 쓰고 '거래 없음'을 200의 `NOT_FOUND`로 답하는 것, 승인·취소의 멱등 키를 결제 번호·환불 번호로 두는 것, 행별 오류를 실패 응답의 `details`에 담는 것, 목록의 커서 방식. 서명된 값의 필드 이름과 푼 뒤의 항목은 [Rent API 명세서](../rental/Rent_API명세서.md) 1.3을 따릅니다. 계약에 영향이 큰 것은 [7장](#7-미정)에 적었습니다

"(안)"은 작성자 제안값입니다. 업무 규칙과 흐름은 기능명세서의 번호로 가리키고 여기에 다시 쓰지 않습니다.

[API 목록](#1-api-목록) · [외부 API](#2-외부-api) · [내부 API](#3-내부-api) · [보내는 이벤트](#4-보내는-이벤트) · [받는 이벤트](#5-받는-이벤트) · [오류 코드 전체](#6-오류-코드-전체) · [미정](#7-미정)

## 1. API 목록

세 갈래입니다. ROOT의 시뮬레이터 콘솔(`/ops`), 앱의 BLE 계층이 부르는 요청(`/me`), payment가 부르는 결제 시뮬레이터(`/internal`). 가상 단말이 rental에 보내는 단말 메시지는 rental이 제공하는 API라 [3.5 호출하는 상대 API](#35-호출하는-상대-api)에 적었습니다.

| 번호 | 메서드 | 경로 | 호출자 | 기능 | 멱등 키 |
|---|---|---|---|---|---|
| [API-SIM-01](#api-sim-01) | POST | `/ops/simulator/device-keys` | ROOT | F-SIM-01 단말 키 적재<br>단말 키 파일 적재 | 없음 · 공개키 지문 유일 제약 |
| [API-SIM-02](#api-sim-02) | PUT | `/ops/simulator/server-keys` | ROOT | F-SIM-01 단말 키 적재<br>단말 공통 설정 입력 | 없음 · 넣은 목록으로 그 지자체의 전체 교체 |
| [API-SIM-03](#api-sim-03) | POST | `/ops/simulator/placements` | ROOT | F-SIM-02 가상 자전거 놓기<br>자전거 목록 놓기 | 없음 · 지금 상태 조건 |
| [API-SIM-04](#api-sim-04) | POST | `/ops/simulator/bulk-placements` | ROOT | F-SIM-02 가상 자전거 놓기<br>지자체 일괄 놓기 | 없음 · 창고에 있는 것만 |
| [API-SIM-05](#api-sim-05) | POST | `/ops/simulator/bikes/{bikeNo}/operations` | ROOT | F-SIM-03 가상 자전거 옮기기·잠그기 | 없음 · 지금 상태 조건 |
| [API-SIM-06](#api-sim-06) | POST | `/ops/simulator/anomalies` | ROOT | F-SIM-04 이상 재현<br>켜기·끄기 | 없음 · 대상과 종류 유일 |
| [API-SIM-07](#api-sim-07) | GET | `/ops/simulator/devices` | ROOT | F-SIM-05 시뮬레이터 상태 조회<br>가상 단말 | 없음 |
| [API-SIM-08](#api-sim-08) | GET | `/ops/simulator/beacons` | ROOT | F-SIM-05 시뮬레이터 상태 조회<br>가상 비콘 | 없음 |
| [API-SIM-09](#api-sim-09) | GET | `/ops/simulator/readiness` | ROOT | F-SIM-05 시뮬레이터 상태 조회<br>준비 상태 | 없음 |
| [API-SIM-10](#api-sim-10) | GET | `/ops/simulator/mock-transactions` | ROOT | F-SIM-05 시뮬레이터 상태 조회<br>모의 거래 | 없음 |
| [API-SIM-11](#api-sim-11) | GET | `/ops/simulator/console-actions` | ROOT | F-SIM-05 시뮬레이터 상태 조회<br>조작 기록 | 없음 |
| [API-SIM-12](#api-sim-12) | GET | `/me/simulator/candidates` | 시민·배송기사(앱) | F-SIM-06 근처 단말 찾기 | 없음 |
| [API-SIM-13](#api-sim-13) | POST | `/me/simulator/candidates/{candidateId}/permit-tokens` | 시민·배송기사(앱) | F-SIM-07 단말 응답 주기 | 없음 · 요청 번호마다 난수 하나 |
| [API-SIM-14](#api-sim-14) | POST | `/me/simulator/candidates/{candidateId}/permits` | 시민(앱) | F-SIM-08 허가값으로 잠금 풀기 | 없음 · 단말 난수는 한 번만 실행 |
| [API-SIM-15](#api-sim-15) | POST | `/me/simulator/candidates/{candidateId}/session-requests` | 시민(앱) | F-SIM-09 세션 키 요청 처리 | 없음 · 요청 증명의 난수로 한 번만 실행(D-SIM-27) |
| [API-SIM-16](#api-sim-16) | POST | `/internal/simulator/pg/approvals` | payment | F-SIM-12 결제 승인·취소 응답<br>승인 | 결제 번호(`paymentId`) |
| [API-SIM-17](#api-sim-17) | POST | `/internal/simulator/pg/cancellations` | payment | F-SIM-12 결제 승인·취소 응답<br>부분·전체 취소 | 환불 번호(`refundId`) |
| [API-SIM-18](#api-sim-18) | GET | `/internal/simulator/pg/approvals/{paymentId}` | payment | F-SIM-13 거래 조회 응답<br>승인 확인 | 없음 |
| [API-SIM-19](#api-sim-19) | GET | `/internal/simulator/pg/cancellations/{refundId}` | payment | F-SIM-13 거래 조회 응답<br>취소 확인 | 없음 |

### 1.1 HTTP 요청이 없는 처리와 일정

주기는 아래 세 가지뿐이고 새로 만들지 않습니다. ShedLock으로 한 pod만 실행하고([공통 규격 10장](../공통_API·DB규격.md#10-공통-테이블) `shedlock`), 잠금이 풀린 뒤에도 '다음 시각'을 읽은 값일 때만 바꾸는 갱신이 1행인 pod만 실행합니다(D-SIM-22).

| 기능 | 시작 조건·주기 | 복수 pod에서 한 번만 되게 하는 방법 | 예외 흐름 |
|---|---|---|---|
| S1 사건 기록 보내기 | 사건이 생기면 바로. 확인 순번을 받지 못하면 1분마다 다시 | `virtual_device.next_event_send_at`이 지난 단말을 `FOR UPDATE SKIP LOCKED`로 집으면서 1분 뒤로 미는 갱신. 배포 설정의 지자체(`moduta.tenants`)만 집고, 보내기 직전에 한 번 더 확인함. 다시 보낼 때는 50대씩(안) 함께 보내고, 한 대가 실패해도 나머지를 계속 보냄. 실행 잠금 이름은 `S1`. 같은 사건이 두 번 가도 rental이 (단말 공개키, 순번)으로 한 번만 처리. 지금 연결된 지자체에서 생긴 사건만 보냄(D-SIM-43) | E1 LTE 끊김 재현이면 보내지 않고 쌓아 둠. E2 rental 무응답이면 1분 뒤 다시 |
| S2 비콘 인식 | F-SIM-03 가상 자전거 옮기기·잠그기 4단계, F-SIM-10 상태 보고 보내기 1단계 안에서 실행 | 가상 단말 행 잠금 안에서 실행 | E1 꺼짐 재현이 켜진 비콘은 인식하지 않음 |
| F-SIM-10 상태 보고 보내기 | 1분마다 GPS 측정과 도착 확인, 10분마다 보고. 시작 시각은 단말마다 흩음 | `next_report_at`이 지난 단말을 `FOR UPDATE SKIP LOCKED`로 집으면서 지금보다 뒤인 첫 10분 자리로 미는 갱신(D-SIM-42). 배포 설정의 지자체(`moduta.tenants`)만 집고, 집을 때의 자전거에 그대로 이어져 있을 때만 보냄. 100대씩(안) 함께 보내고, 한 대가 실패해도 나머지를 계속 보냄. 실행 잠금 이름은 `F-SIM-10`. 도착 뒤 잠금은 `virtual_location`의 도착 조건부 갱신이 1행일 때만 F-SIM-03 3~6단계 실행 | E1 LTE 끊김 재현이면 보내지 않음. E2 GPS 없음·어긋남 재현을 보고에 반영. E3 rental 무응답이면 다음 주기에 최신값 |
| F-SIM-11 자산 사본 반영(이벤트) | EV-BIK-01, EV-STN-01 수신([5장](#5-받는-이벤트)) | 사본의 버전이 더 클 때만 바꾸는 갱신. 연결과 해제는 공개키마다 다시 맞춰 두 자전거의 변경이 어느 순서로 와도 결과가 같음(D-SIM-38) | E1 맞는 가상 단말이 없으면 사본만 남김. E2 낮거나 같은 버전은 반영하지 않음. E3 사본을 바꾸기 전에 트랜잭션 밖에서, 이전 단말이 이미 도착했으면 예약한 잠금을 하고 미전송 사건을 S1로 한 번 더 보냄. 그래도 남으면 연결 대기일 때는 [API-SIM-09](#api-sim-09)의 `waitingPendingEventCount`, 다른 자전거에 바로 이어졌을 때는 [API-SIM-07](#api-sim-07)의 `pendingEventCount`에 보임. 이어진 뒤에는 새 자전거의 경로로 다시 보내고, rental이 앞 자전거의 대여로 받음(Rent D-RNT-189). 다른 지자체의 자전거에 이어졌으면 보내지 않고 남겨 둠(D-SIM-43). 예약한 잠금을 하지 못했거나 보내는 사이 도착했으면 연결을 바꾸지 않고 되돌려 이벤트 재시도로 다시 함 |
| F-SIM-11 자산 사본 반영(사본 대조) | 하루 1회, 02:00부터 지자체별로 시각을 나눔(안). 시작 시각은 설정 키로 바꿈(ERD 3.12). 1분마다 배포 설정의 지자체(`moduta.tenants`) 중 대조할 때가 된 곳을 찾고, 꺼져 있어 지나간 대조는 켜진 뒤 바로 함. 보존 기간이 지난 행 삭제도 여기에 얹음(ERD 6장) | `copy_sync.next_sync_at`을 읽은 값일 때만 다음 날로 미는 갱신. 두 번 돌아도 버전 비교라 결과가 같음 | E3 예약한 잠금이 남아 되돌린 자전거가 있으면 나머지를 반영한 뒤 1시간(안) 뒤 다시. E4 bike·station 무응답이면 사본을 그대로 쓰고 1시간(안) 뒤 다시 |

### 1.2 요청과 응답의 공통 기준

- 응답 형식과 HTTP 상태는 공통 규격 6장을 따릅니다. 실패 응답은 `code`, `message`, `requestId`이고, 파일의 행별 오류가 있는 두 오류(`SIM_KEY_FILE_INVALID`, `SIM_KEY_DUPLICATED`)만 `details` 배열을 더합니다. 결제 시뮬레이터가 답하지 않을 때 연결을 닫는 503은 본문이 없습니다([3장](#3-내부-api)).
- `/ops`는 Gateway가 로그인과 ROOT 역할을 확인하고(Gateway D-GWY-07. 허용 IP로는 막지 않음), simulator는 역할을 다시 확인하지 않습니다(R-SIM-05, Gateway D-GWY-26). 조작 기록의 조작자는 `X-User-ID`입니다. 자동 시험(Appium·k6)의 물리 조작도 ROOT 시험 계정으로 같은 API를 부릅니다(D-SIM-09).
- `/me`는 로그인한 시민과 배송기사만 부릅니다. 배송기사는 API-SIM-12·13만 쓸 수 있습니다(R-SIM-05). 역할은 Gateway가 확인합니다. Gateway는 API-SIM-12·13을 탈퇴 처리 중인 시민과 중지 처리 중인 배송기사에게도, API-SIM-14·15를 탈퇴 처리 중인 시민에게도 통과시킵니다([RT-GWY-50](../gateway/Gateway_API명세서.md#rt-gwy-50)·[51](../gateway/Gateway_API명세서.md#rt-gwy-51)). 반납·임시잠금 해제·거치에 필요하기 때문이고, simulator는 세션 종류를 보지 않습니다. simulator는 앱 사용자의 위치와 대여 자격을 보지 않습니다(D-SIM-02, R-SIM-01).
- `/internal`은 payment만 부릅니다. `X-Internal-Service`가 `payment`이고 `X-Internal-Token`이 맞는지 확인합니다.
- **단말 동작의 결과는 200의 `result`로 답합니다.** API-SIM-13~15는 실물 단말의 BLE 응답을 대신하므로, 단말이 답하지 않거나 거절한 것은 API 실패가 아닙니다. `NO_RESPONSE`의 이유(재현, 토큰 불일치, 식별번호 미연결)는 응답으로 구분해 주지 않습니다. 앱의 BLE 계층은 `NO_RESPONSE`를 BLE 응답 없음과 같게 다룹니다. HTTP 오류는 입력 형식에만 씁니다.
- **서명된 값은 rental과 같은 모양으로 옮깁니다.** 허가 토큰, 허가값, 단말 응답, 사건, 봉인된 사건 기록은 [Rent API 명세서 1.3](../rental/Rent_API명세서.md#13-단말이-서명한-값)이 원본입니다. 서명 대상(`signedPayload`)과 서명(`signature`, Ed25519 64바이트)을 각각 Base64 문자열로 싣는 한 쌍이고, 서명 대상은 UTF-8 JSON입니다(봉인된 사건 기록만 암호문). 세션 키와 봉인된 사건 기록의 암호화도 그 절의 암호화 규칙을 따릅니다. 앱은 rental에서 받은 `permitToken`·`permit` 객체를 그대로 simulator에 보내고, simulator에서 받은 객체를 그대로 rental에 전달합니다(아래 표). simulator는 실물 단말처럼 그 안의 항목을 풀어 확인하고 서명합니다.

| simulator가 주는 값 | 앱이 전달하는 rental API | rental의 필드 |
|---|---|---|
| API-SIM-13 `deviceResponse` | [API-RNT-03](../rental/Rent_API명세서.md#api-rnt-03) 대여 승인, [API-RNT-08](../rental/Rent_API명세서.md#api-rnt-08) 임시잠금 해제 승인, [API-RNT-05](../rental/Rent_API명세서.md#api-rnt-05) 서명 불일치 보고 | `deviceResponse`, `candidates[].lastResponse`. API-RNT-04에는 `kind = DEVICE_RESPONSE` |
| API-SIM-13 `sealedRecords` | API-RNT-03·08, [API-RNT-04](../rental/Rent_API명세서.md#api-rnt-04) 단말 증거 전달 | API-RNT-03·08은 `sealedRecords`에 받은 객체 그대로. API-RNT-04는 `kind = SEALED_RECORDS`의 `signedPayload`(암호문)·`signature` |
| API-SIM-12 `rssi` | API-RNT-05 | `candidates[].rssi` |
| API-SIM-14 `unlockResult` | API-RNT-04 | `kind = EVENT`(`UNLOCK_RESULT`) |
| API-SIM-14 `notExecutedProof` | API-RNT-04 | `kind = NOT_EXECUTED_PROOF`. 순번이 붙는 사건이 아니라 따로 서명한 증명. `permitRef`는 받은 `permit.signature`의 Base64 문자열 그대로(D-SIM-28) |
| API-SIM-15 `evidence`(임시잠금 해제, 잠금 결과) | API-RNT-04 | `kind = EVENT`(`TEMP_UNLOCK`, `LOCK_RESULT`) |
| API-SIM-15 `evidence`(세션 종료 증거) | API-RNT-04, [API-RNT-29](../rental/Rent_API명세서.md#api-rnt-29) 반납 확인 실패 신고 반영(report를 거침) | 세션 종료 증거는 서명한 단말 응답이므로 `kind = DEVICE_RESPONSE`, API-RNT-29의 `sessionEndEvidence`. 허가 토큰 없이 만든 응답이라 `issueNo`, `deviceNonce`, `ephemeralPublicKey`가 없음(D-SIM-28) |

- **요청 증명 `proof`는 서명이 아닙니다.** 앱이 세션 키로 만들어 API-SIM-15에 보내는 값이고 rental에는 전달하지 않습니다. 계산과 재전송 규칙은 [API-SIM-15](#api-sim-15)에 있습니다(D-SIM-27).
- 개인키와 세션 키는 어떤 응답에도 넣지 않습니다(R-SIM-02).
- 번호 형식: 가상 단말 번호(`deviceId`)는 UUIDv7 36자, 자전거 식별번호(`bikeNo`)는 `001-000123`, 대여소 번호(`stationId`)와 대여 번호(`rentalId`)는 40자, 고정 비콘 식별번호(`beaconId`)는 40자 이하, 결제 번호와 환불 번호는 payment가 발급한 36자입니다. 좌표는 도 단위이고 소수 7자리까지 저장합니다.
- 목록의 `cursor`는 서버가 준 불투명 문자열입니다. 같은 조건에서만 다시 씁니다. `size`는 1~200, 기본 50입니다(안).

## 2. 외부 API

### 2.1 API-SIM-01 단말 키 파일 적재
<a id="api-sim-01" name="api-sim-01"></a>

- POST `/ops/simulator/device-keys` · F-SIM-01 단말 키 적재 · D-SIM-03, D-SIM-16, D-SIM-20
- ROOT만 부릅니다. 파일 전체를 검증하고 한 트랜잭션에서 넣습니다. 한 행이라도 틀리면 아무것도 적재하지 않습니다. 같은 파일을 다시 올리면 `SIM_KEY_DUPLICATED`로 전체를 거절하므로 두 번 적재되지 않습니다. Gateway의 본문 한도는 이 경로만 25MB(안), 응답 대기는 60초(안)입니다(Gateway 0.5).
- 행별 오류는 한 행에 하나만 답합니다. 형식, 짝, 파일 안에서 겹침 순서로 먼저 걸린 것이고, 겹친 공개키는 두 번째 행부터 답합니다. 이미 적재한 공개키는 파일에 틀린 행이 없을 때 확인합니다.
- 단말 키 파일 형식(안): UTF-8 CSV, 첫 줄은 `publicKey,privateKey`. `publicKey`는 Ed25519 공개키 32바이트의 Base64 44자로 자전거 CSV의 단말 공개키 열과 같은 표기입니다. `privateKey`는 그 짝인 개인키 32바이트의 Base64 44자입니다. 파일은 10,000,000바이트 이하입니다. 파일은 저장하지 않습니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | Content-Type | string | Y | `multipart/form-data` | |
| form | file | file | Y | 단말 키 파일 | CSV, 10,000,000바이트 이하, 1행 이상 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.loadedCount | integer | N | 적재한 가상 단말 수 |
| 200 | data.linkedCount | integer | N | 받아 둔 자전거 사본과 공개키가 맞아 바로 연결한 수 |
| 200 | data.waitingCount | integer | N | 맞는 자전거 사본이 아직 없어 연결 대기로 둔 수. 오류가 아니며 사본이 오면 F-SIM-11 자산 사본 반영이 연결함(E3) |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | SIM_KEY_FILE_INVALID | 형식이 틀리거나 공개키와 개인키가 짝이 아닌 행, 파일 안에서 겹친 공개키가 있음. `details[]`에 `row`(2부터)와 `reason`(`FORMAT`, `KEY_PAIR_MISMATCH`, `DUPLICATED_IN_FILE`) | F-SIM-01 E1 |
| 409 | SIM_KEY_DUPLICATED | 이미 적재한 공개키와 겹침. `details[]`에 `row`와 `reason`(`ALREADY_LOADED`) | F-SIM-01 E2 |
| 400 | SIM_INVALID_REQUEST | 파일 없음, CSV가 아님, 크기 초과 | F-SIM-01 입력 |

```http
POST /ops/simulator/device-keys HTTP/1.1
Authorization: Bearer <access-token>
Content-Type: multipart/form-data; boundary=----sim

------sim
Content-Disposition: form-data; name="file"; filename="device-keys-001.csv"
Content-Type: text/csv

publicKey,privateKey
11qYAYKxCrfVS/7TyWQHOg7hcvPapiMlrwIaaPcHURo=,<private-key-base64>
------sim--
```

```json
{
  "data": {
    "loadedCount": 1200,
    "linkedCount": 1150,
    "waitingCount": 50
  }
}
```

실패 응답 예시(E1):

```json
{
  "code": "SIM_KEY_FILE_INVALID",
  "message": "단말 키 파일에 틀린 행이 있어 적재하지 않았습니다.",
  "requestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632901",
  "details": [
    { "row": 17, "reason": "KEY_PAIR_MISMATCH" }
  ]
}
```

### 2.2 API-SIM-02 단말 공통 설정 입력
<a id="api-sim-02" name="api-sim-02"></a>

- PUT `/ops/simulator/server-keys` · F-SIM-01 단말 키 적재 A1 · D-SIM-16, D-SIM-24, D-SIM-29, D-SIM-32, Bike D-BIK-23
- ROOT가 지자체 하나를 정해 그 지역 rental의 서버 서명 공개키와 키 ID의 목록, 서버 봉인 공개키를 넣습니다. 넣은 값이 그 지자체에 저장된 단말 공통 설정 전체를 바꿉니다. 다른 지자체의 키는 바꾸지 않습니다(D-SIM-29). 목록에 있는 키 ID는 넣거나 값을 바꾸고, 목록에 없는 키 ID의 서명 공개키는 지웁니다. 봉인 공개키는 지자체마다 한 건만 두고 덮어씁니다. 같은 요청을 다시 보내도 결과가 같습니다.
- 옛 서버 서명 공개키를 빼는 API는 따로 없습니다. 서버 키 교체 중에는 옛 키와 새 키를 함께 넣고, 교체가 끝나면 새 키만 넣어 옛 키를 뺍니다(D-SIM-24). 빠진 키 ID로 서명한 허가 토큰은 '응답 없음'입니다(F-SIM-07 E1).
- 서명 키 ID는 `rnt-{지자체 번호}-sign-{yyyymm}-v{n}` 형식입니다(Rent D-RNT-174). 목록에 형식이 틀리거나 지자체 번호가 `tenantId`와 다른 키 ID가 하나라도 있으면 전체를 거절하고 저장된 키를 바꾸지 않습니다(D-SIM-32).
- `tenantId`가 배포 설정에 있는지는 확인하지 않습니다. 배포 설정에 지자체를 더하기 전에도 키를 먼저 넣을 수 있게 하기 위해서입니다. 넣은 뒤에는 API-SIM-09의 `serverKeys[]`에서 넣으려던 지자체의 `signKeyIds`가 이번에 넣은 목록과 같은지 확인합니다.
- `tenantId`와 키 ID의 지자체 번호를 함께 잘못 넣거나 공개키 값만 틀린 것은 막지 못합니다. 다른 기존 지자체의 키를 이렇게 바꾸면 그 지자체의 가상 단말이 모두 답하지 않게 되고 `isConfigured`로도 드러나지 않습니다. 이때는 두 지자체 모두 맞는 키를 다시 넣습니다.
- 지우기와 넣기는 한 트랜잭션에서 합니다. 두 요청이 겹치면 트랜잭션 동안 `server_key`를 잡아 하나씩 처리하고 나중 요청의 목록이 남습니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| body | tenantId | string | Y | 키를 쓰는 지역 rental의 지자체 번호 | 숫자 3자리 |
| body | signKeys | object[] | Y | 서버 서명 공개키의 전체 목록 | 1~5개(안). 키 ID가 겹치면 안 됨 |
| body | signKeys[].signKeyId | string | Y | 서버 서명 키 ID. 허가 토큰과 허가값에 담겨 오는 값 | `rnt-{지자체 번호}-sign-{yyyymm}-v{n}`. 지자체 번호는 `tenantId`와 같아야 함. 40자 이하 |
| body | signKeys[].signPublicKey | string | Y | 서버 서명 공개키(Ed25519) | Base64 44자, 32바이트 |
| body | sealPublicKey | string | Y | 서버 봉인 공개키(X25519) | Base64 44자, 32바이트 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.tenantId | string | N | 지자체 번호 |
| 200 | data.signKeyIds | string[] | N | 그 지자체에 지금 저장된 서명 키 ID 전체 |
| 200 | data.hasSealKey | boolean | N | 봉인 공개키가 있는지. 항상 true |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | SIM_INVALID_REQUEST | 필수값 누락, 지자체 번호 형식이 틀림, 키 길이·형식이 틀림, 서명 공개키 목록이 비었거나 키 ID가 겹침, 서명 키 ID의 형식이 틀리거나 지자체 번호가 `tenantId`와 다름 | F-SIM-01 입력, E4 |

```http
PUT /ops/simulator/server-keys HTTP/1.1
Authorization: Bearer <access-token>
Content-Type: application/json

{
  "tenantId": "001",
  "signKeys": [
    {
      "signKeyId": "rnt-001-sign-202612-v1",
      "signPublicKey": "PUAXw+hDiVqStwqnTRt+vJyYLM8uxJaMwM1V8Sr0Zgw="
    }
  ],
  "sealPublicKey": "hSDwCYkwp1R0i33ctD73Wg2/Og0mOBr066SpjqqbTmo="
}
```

```json
{
  "data": {
    "tenantId": "001",
    "signKeyIds": ["rnt-001-sign-202612-v1"],
    "hasSealKey": true
  }
}
```

### 2.3 API-SIM-03 자전거 목록 놓기
<a id="api-sim-03" name="api-sim-03"></a>

- POST `/ops/simulator/placements` · F-SIM-02 가상 자전거 놓기 · D-SIM-10, D-SIM-11
- ROOT가 고른 자전거를 대여소·정비센터·창고에 놓습니다. 잠금 결과를 만들지 않고 rental 상태도 바뀌지 않습니다(F-SIM-02 P1의 첫 거치는 배송기사 계정으로 업무를 시작한 뒤 field-ops의 거치 스캔으로 하고 simulator에 기능을 두지 않습니다, D-SIM-13). 놓지 못한 자전거는 오류가 아니라 200의 `failures`로 답합니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| body | bikeNos | string[] | Y | 놓을 자전거 식별번호 | 1~500개(안). 같은 번호가 겹치면 한 번만 놓음 |
| body | placeType | string | Y | 놓을 곳. `STATION` 대여소, `CENTER` 정비센터, `WAREHOUSE` 창고 | 세 값 중 하나 |
| body | stationId | string | 조건부 | 대여소 번호 | `STATION`일 때만 주고 필수. 대여소 사본에 있어야 함 |
| body | latitude | number | N | 정비센터 위도 | `CENTER`일 때만. −90~90. 없으면 마지막 좌표 |
| body | longitude | number | N | 정비센터 경도 | 위도와 함께만. −180~180 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.placedCount | integer | N | 놓은 수 |
| 200 | data.failures | object[] | N | 놓지 못한 자전거. 없으면 빈 배열 |
| 200 | data.failures[].bikeNo | string | N | 자전거 식별번호 |
| 200 | data.failures[].reason | string | N | `NOT_LINKED` 식별번호가 연결된 가상 단말이 없음, '자산 사본 없음'(E1). `OPEN_OR_IN_SESSION` 열려 있거나 세션이 있음(재부팅으로 세션 키를 버렸어도 대여 번호가 남아 있으면 포함). 옮기기(API-SIM-05)를 안내(E2) |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 404 | SIM_STATION_NOT_FOUND | 대여소 사본에 없는 대여소. 전체 거절 | F-SIM-02 E3 |
| 400 | SIM_INVALID_REQUEST | 필수값 누락, 형식·범위가 틀림 | F-SIM-02 입력 |

```http
POST /ops/simulator/placements HTTP/1.1
Authorization: Bearer <access-token>
Content-Type: application/json

{
  "bikeNos": ["001-000123", "001-000124"],
  "placeType": "STATION",
  "stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001"
}
```

```json
{
  "data": {
    "placedCount": 1,
    "failures": [
      { "bikeNo": "001-000124", "reason": "OPEN_OR_IN_SESSION" }
    ]
  }
}
```

### 2.4 API-SIM-04 지자체 일괄 놓기
<a id="api-sim-04" name="api-sim-04"></a>

- POST `/ops/simulator/bulk-placements` · F-SIM-02 가상 자전거 놓기 A1 · D-SIM-11
- 그 지자체에서 창고에 있는 가상 단말을 운영(`OPERATING`) 대여소에 거치대 수 안에서 고르게 나눕니다. 지금 놓인 가상 자전거가 가장 적은 대여소부터(같으면 번호순) 한 대씩 놓습니다. 넘치는 자전거는 창고에 남깁니다. 창고에 있는 것만 놓으므로 다시 불러도 이미 놓은 자전거는 움직이지 않습니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| body | tenantId | string | Y | 지자체 번호 | 숫자 3자리 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.placedCount | integer | N | 놓은 수 |
| 200 | data.stationCount | integer | N | 놓은 대여소 수 |
| 200 | data.remainingCount | integer | N | 거치대가 모자라 창고에 남긴 수(A1-2) |
| 200 | data.failures | object[] | N | 창고에 있지만 놓지 못한 자전거. API-SIM-03과 같은 형식(E2). 식별번호가 없는 가상 단말은 대상이 아니라 여기에 나오지 않음(E1) |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | SIM_INVALID_REQUEST | 지자체 번호 형식이 틀림 | F-SIM-02 입력 |

```http
POST /ops/simulator/bulk-placements HTTP/1.1
Authorization: Bearer <access-token>
Content-Type: application/json

{
  "tenantId": "001"
}
```

```json
{
  "data": {
    "placedCount": 1150,
    "stationCount": 120,
    "remainingCount": 30,
    "failures": []
  }
}
```

### 2.5 API-SIM-05 가상 자전거 옮기기·잠그기
<a id="api-sim-05" name="api-sim-05"></a>

- POST `/ops/simulator/bikes/{bikeNo}/operations` · F-SIM-03 가상 자전거 옮기기·잠그기 · D-SIM-04, D-SIM-10, D-SIM-15, D-SIM-17, D-SIM-22, D-SIM-23, D-SIM-41
- 시민의 주행·반납과 배송기사의 운반을 대신합니다. 잠그면 S2 비콘 인식 뒤 잠금 결과를 S1 사건 기록 보내기로 rental에 보냅니다. 응답은 rental의 확인을 기다리지 않습니다. 이 API로 잠금을 풀 수는 없습니다.
- 이동 시간을 준 `MOVE_LOCK`은 바로 응답하고, 도착 시각이 지나면 F-SIM-10 상태 보고 보내기의 1분 주기가 잠급니다(D-SIM-22). 잠금은 `lock_state`가 `OPEN`일 때만 바꾸는 갱신이라 같은 요청이 두 번 와도 잠금 결과는 한 번만 생깁니다.
- 아직 도착하지 않은 이동 중의 가상 단말에 `MOVE`, `LOCK`, `MOVE_LOCK`이 다시 오면 409 `SIM_DEVICE_MOVING`으로 거절합니다(E4). 도착 시각이 지났으면 도착을 확정하고 예약한 잠금까지 한 뒤 처리합니다(D-SIM-41). 이때 온 조작이 `LOCK`이면 예약한 잠금의 결과를 `lockOutcome`으로 답하고 한 번 더 잠그지 않습니다.
- `STOP`은 이동 중인 가상 단말을 지금 좌표에서 멈춥니다(A3). 출발 좌표와 도착 좌표를 지난 시간만큼 나눈 좌표를 넣어 가상 위치를 `STREET`(길 위)로 바꾸고, 도착 뒤 잠금 예약(`PENDING_ARRIVAL`)을 지웁니다. 잠금 상태는 바꾸지 않습니다. `location_type`이 `MOVING`이고 도착 시각이 읽은 값일 때만 바꾸는 갱신이라 두 번 와도 한 번만 멈춥니다. 이동 중이 아니면 아무것도 바꾸지 않고 지금 상태를 200으로 답하며 조작 기록도 남기지 않습니다. 멈춘 자리에서 잠그려면 이어서 `LOCK`을 보냅니다(D-SIM-23).

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | bikeNo | string | Y | 자전거 식별번호 | `{지자체 번호}-{6자리}`. 연결된 가상 단말이 있어야 함 |
| body | operation | string | Y | `MOVE` 옮기기, `LOCK` 잠그기, `MOVE_LOCK` 옮긴 뒤 잠그기, `STOP` 지금 좌표에서 멈춤 | 네 값 중 하나 |
| body | destination | object | 조건부 | 도착 위치 | `MOVE`, `MOVE_LOCK`일 때 필수. `LOCK`, `STOP`에는 주지 않음 |
| body | destination.type | string | 조건부 | `STATION` 대여소, `POINT` 좌표(도착하면 길 위), `VEHICLE` 차량, `CENTER` 정비센터 | 네 값 중 하나 |
| body | destination.stationId | string | 조건부 | 도착 대여소 번호 | `STATION`일 때 필수. 대여소 사본에 있어야 함. 다른 종류에는 주지 않음 |
| body | destination.latitude | number | 조건부 | 도착 위도 | `POINT`일 때 필수, `VEHICLE`·`CENTER`는 선택(없으면 마지막 좌표). 창고에서 이동 시간을 주고 `VEHICLE`·`CENTER`로 옮길 때는 필수. `STATION`에는 주지 않음. −90~90 |
| body | destination.longitude | number | 조건부 | 도착 경도 | 위도와 함께만. −180~180 |
| body | travelSeconds | integer | N | 이동 시간(초). 없거나 0이면 바로 도착. `MOVE`, `MOVE_LOCK`에만 | 0~86,400(안) |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.bikeNo | string | N | 자전거 식별번호 |
| 200 | data.locationType | string | N | 바뀐 가상 위치. `WAREHOUSE`, `STATION`, `MOVING`, `VEHICLE`, `CENTER`, `STREET` |
| 200 | data.stationId | string | Y | 대여소에 있을 때의 대여소 번호 |
| 200 | data.arriveAt | string | Y | 이동 중일 때의 도착 시각 |
| 200 | data.lockState | string | N | `LOCKED` 잠김, `OPEN` 열림 |
| 200 | data.lockOutcome | string | Y | 잠그기의 결과. `LOCKED` 잠그고 잠금 결과를 만듦. `HALF_LOCKED` 레버 덜 잠김 재현으로 열림 그대로 두고 '완전히 잠기지 않음' 잠금 결과를 만듦(A2). `ALREADY_LOCKED` 이미 잠겨 있어 잠그지 않고 잠금 결과도 만들지 않음(E1). `PENDING_ARRIVAL` 도착 뒤 잠글 예정. `MOVE`와 `STOP`이면 null(A1·A3) |
| 200 | data.ownBeaconId | string | Y | 이 요청에서 잠근 곳에서 인식한 자기 지자체 대표 비콘. 잠그지 않았거나 인식하지 못했으면 null |
| 200 | data.otherBeaconTenantId | string | Y | 안내용 다른 지자체 대표 비콘의 지자체 번호 |
| 200 | data.otherBeaconId | string | Y | 그 비콘의 고정 식별번호 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 404 | SIM_DEVICE_NOT_LINKED | 그 식별번호가 연결된 가상 단말이 없음 | F-SIM-03 E2 |
| 404 | SIM_STATION_NOT_FOUND | 도착 대여소가 대여소 사본에 없음 | F-SIM-03 E3 |
| 409 | SIM_DEVICE_MOVING | 아직 도착하지 않은 이동 중의 단말에 `MOVE`·`LOCK`·`MOVE_LOCK`이 다시 옴. `STOP`으로 멈춘 뒤 하거나 도착한 뒤 다시 | F-SIM-03 E4 |
| 400 | SIM_INVALID_REQUEST | 필수값 누락, 형식·범위가 틀림, `LOCK`·`STOP`에 도착 위치나 이동 시간을 줌, 도착 위치의 종류에 맞지 않는 대여소 번호나 좌표를 줌, 창고에서 좌표 없이 이동 시간을 주고 `VEHICLE`·`CENTER`로 옮김 | F-SIM-03 입력 |

```http
POST /ops/simulator/bikes/001-000123/operations HTTP/1.1
Authorization: Bearer <access-token>
Content-Type: application/json

{
  "operation": "MOVE_LOCK",
  "destination": {
    "type": "STATION",
    "stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001"
  }
}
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

### 2.6 API-SIM-06 이상 재현 켜기·끄기
<a id="api-sim-06" name="api-sim-06"></a>

- POST `/ops/simulator/anomalies` · F-SIM-04 이상 재현 · D-SIM-08, R-SIM-06
- 가상 단말·가상 비콘·결제 시뮬레이터에 이상 상황을 켜고 끕니다. 무단 열림(`FORCE_OPEN`)과 재부팅(`REBOOT`)은 켜는 즉시 한 번 일어나고 설정을 남기지 않습니다(A1). LTE 끊김을 끄면 쌓인 미전송 사건을 바로 보냅니다(4단계).
- 대상 가상 단말은 가상 단말 번호(`deviceId`)로 가리킵니다. 재현은 자전거가 아니라 단말에 걸리고, 단말을 교체해도 따라가지 않습니다. 가상 단말 번호는 API-SIM-07에서 얻습니다.
- 이미 켜져 있는 것을 켜거나 꺼져 있는 것을 꺼도 오류가 아니고 200의 `outcome`으로 답합니다. 같은 요청을 다시 보내도 결과가 같습니다. 한 번 일어나는 재현만 부를 때마다 다시 일어납니다.
- 대상이 모두 있는지 먼저 확인한 뒤 대상마다 따로 반영합니다. 도중에 5xx로 끝나도 앞의 대상은 이미 반영돼 있습니다. 켜기·끄기는 같은 요청을 다시 보내 나머지를 마칩니다. 재부팅과 무단 열림은 다시 보내면 한 번 더 일어나므로, API-SIM-11 조작 기록에 `REBOOT`, `FORCE_OPEN`이 없는 대상만 다시 보냅니다.
- 504면 아직 처리하는 중일 수 있어, 다시 보내거나 반대로 바꾸기 전에 잠시 뒤 결과를 확인합니다. 켜기·끄기는 API-SIM-07~09의 켜진 재현으로, 재부팅과 무단 열림은 API-SIM-11 조작 기록으로 확인합니다.
- 가상 비콘은 그 대여소에 이미 도착한 자전거의 예약한 잠금을 먼저 한 뒤에 바꿉니다(D-SIM-41). 잠그지 못하면 그 비콘을 바꾸지 않고 5xx로 끝납니다.
- 자전거가 연결되지 않은 가상 단말에도 켜고 끌 수 있습니다. 조작 기록은 바꾼 대상만 남깁니다(`TURNED_ON`, `TURNED_OFF`, `DONE`).

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| body | targetType | string | Y | `DEVICE` 가상 단말, `BEACON` 가상 비콘, `PG` 결제 시뮬레이터 | 세 값 중 하나 |
| body | targetIds | string[] | 조건부 | 가상 단말 번호 또는 고정 비콘 식별번호 | `DEVICE`·`BEACON`일 때 필수, 1~100개(안). `PG`면 보내지 않음 |
| body | anomalyType | string | Y | 재현 종류(아래 표) | 대상에 맞는 값 |
| body | enabled | boolean | Y | true 켬, false 끔 | `FORCE_OPEN`·`REBOOT`는 true만 |

| 대상 | anomalyType | 뜻(R-SIM-06) |
|---|---|---|
| DEVICE | `LTE_DOWN` / `BLE_NO_RESPONSE` / `UNLOCK_BLOCKED` / `UNLOCK_SENSOR_ERROR` / `LEVER_HALF_LOCKED` | LTE 끊김 / BLE 응답 없음 / 해제 안 됨 / 해제 센서 오류 / 레버 덜 잠김 |
| DEVICE | `SIGNATURE_MISMATCH` / `FAKE_CANDIDATE` / `GPS_NONE` / `GPS_OFFSET` | 서명 불일치 / 가짜 후보 / GPS 없음 / GPS 어긋남 |
| DEVICE | `FORCE_OPEN` / `REBOOT` | 무단 열림(한 번) / 재부팅(한 번) |
| BEACON | `BEACON_OFF` | 꺼짐 |
| PG | `CANCEL_DECLINE` / `CANCEL_NO_RESPONSE` / `ALL_NO_RESPONSE` | 취소 거절 / 취소 응답 없음 / 전체 응답 없음 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.results | object[] | N | 대상별 결과. `PG`면 한 건 |
| 200 | data.results[].targetId | string | N | 대상 번호. 결제 시뮬레이터는 `PG` |
| 200 | data.results[].outcome | string | N | `TURNED_ON` 켬. `ALREADY_ON` 이미 켜져 있어 그대로 둠(E2). `TURNED_OFF` 끔. `NOT_ON` 켜져 있지 않아 바꾼 것이 없음. `DONE` 한 번 일어나는 재현을 실행함. `ALREADY_OPEN` 이미 열려 있어 무단 열림을 하지 않음(E3) |
| 200 | data.results[].turnedOnAt | string | Y | 켠 시각. `TURNED_ON`, `ALREADY_ON`일 때만 |
| 200 | data.activeAnomalies | object[] | N | 요청한 대상들에 지금 켜져 있는 이상 재현 전체 |
| 200 | data.activeAnomalies[].targetType | string | N | 대상 종류 |
| 200 | data.activeAnomalies[].targetId | string | N | 대상 번호 |
| 200 | data.activeAnomalies[].anomalyType | string | N | 재현 종류 |
| 200 | data.activeAnomalies[].turnedOnAt | string | N | 켠 시각 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | SIM_ANOMALY_TARGET_MISMATCH | 대상에 맞지 않는 재현(예: 가상 비콘에 LTE 끊김), 한 번 일어나는 재현에 끔 | F-SIM-04 E1 |
| 404 | SIM_TARGET_NOT_FOUND | 없는 가상 단말·가상 비콘이 하나라도 있음. 전체 거절 | F-SIM-04 2단계 |
| 400 | SIM_INVALID_REQUEST | 필수값 누락, 형식이 틀림 | F-SIM-04 입력 |

```http
POST /ops/simulator/anomalies HTTP/1.1
Authorization: Bearer <access-token>
Content-Type: application/json

{
  "targetType": "DEVICE",
  "targetIds": ["0193d4e7-1da0-7fa4-a501-f4c7b1632011"],
  "anomalyType": "LTE_DOWN",
  "enabled": true
}
```

```json
{
  "data": {
    "results": [
      {
        "targetId": "0193d4e7-1da0-7fa4-a501-f4c7b1632011",
        "outcome": "TURNED_ON",
        "turnedOnAt": "2026-12-19T14:00:00+09:00"
      }
    ],
    "activeAnomalies": [
      {
        "targetType": "DEVICE",
        "targetId": "0193d4e7-1da0-7fa4-a501-f4c7b1632011",
        "anomalyType": "LTE_DOWN",
        "turnedOnAt": "2026-12-19T14:00:00+09:00"
      }
    ]
  }
}
```

### 2.7 API-SIM-07 가상 단말 조회
<a id="api-sim-07" name="api-sim-07"></a>

- GET `/ops/simulator/devices` · F-SIM-05 시뮬레이터 상태 조회 · R-SIM-02
- 지자체, 자전거 식별번호, 대여소 중 하나 이상으로 찾습니다. 식별번호가 연결된 가상 단말만 나옵니다. 연결 대기 수와 거기에 남은 미전송 사건 수는 API-SIM-09가 답합니다. 개인키는 주지 않고 공개키 지문만 줍니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| query | tenantId | string | 조건부 | 지자체 번호 | 숫자 3자리. 세 조건 중 하나 이상 필수 |
| query | bikeNo | string | 조건부 | 자전거 식별번호 | `{지자체 번호}-{6자리}` |
| query | stationId | string | 조건부 | 놓인 대여소 번호 | 40자 이하 |
| query | cursor | string | N | 다음 위치 | 직전 `page.nextCursor` |
| query | size | integer | N | 조회 상한 | 1~200, 기본 50(안) |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data | object[] | N | 자전거 식별번호 오름차순. 찾는 대상이 없으면 빈 배열(E1) |
| 200 | data[].deviceId | string | N | 가상 단말 번호 |
| 200 | data[].bikeNo | string | N | 자전거 식별번호 |
| 200 | data[].tenantId | string | N | 지자체 번호 |
| 200 | data[].locationType | string | N | 가상 위치. `WAREHOUSE`, `STATION`, `MOVING`, `VEHICLE`, `CENTER`, `STREET`. 도착 시각이 지났으면 도착한 곳 |
| 200 | data[].stationId | string | Y | 대여소에 있을 때의 대여소 번호 |
| 200 | data[].latitude | number | Y | 지금 좌표의 위도. 창고면 null. 이동 중이면 계산한 값 |
| 200 | data[].longitude | number | Y | 지금 좌표의 경도 |
| 200 | data[].lockState | string | N | `LOCKED`, `OPEN` |
| 200 | data[].hasSession | boolean | N | 세션 보유 |
| 200 | data[].pendingEventCount | integer | N | 미전송 사건 수. 다른 지자체에서 생겨 보내지 않고 남겨 둔 사건도 셈(D-SIM-43) |
| 200 | data[].ackedSeq | integer | N | 마지막 확인 순번 |
| 200 | data[].lastReportAt | string | Y | rental이 마지막으로 받은 상태 보고의 시각 |
| 200 | data[].anomalies | object[] | N | 켜진 이상 재현. `anomalyType`, `turnedOnAt` |
| 200 | data[].keyFingerprint | string | N | 공개키 지문(SHA-256 소문자 16진수 64자) |
| 200 | page.nextCursor | string | Y | 다음 위치. 끝이면 null |
| 200 | page.size | integer | N | 적용한 상한 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | SIM_INVALID_REQUEST | 조건이 하나도 없음, 형식·커서가 틀림 | F-SIM-05 1단계 |

```http
GET /ops/simulator/devices?bikeNo=001-000123 HTTP/1.1
Authorization: Bearer <access-token>
```

```json
{
  "data": [
    {
      "deviceId": "0193d4e7-1da0-7fa4-a501-f4c7b1632011",
      "bikeNo": "001-000123",
      "tenantId": "001",
      "locationType": "STATION",
      "stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
      "latitude": 37.5665,
      "longitude": 126.978,
      "lockState": "LOCKED",
      "hasSession": false,
      "pendingEventCount": 0,
      "ackedSeq": 42,
      "lastReportAt": "2026-12-19T13:57:10+09:00",
      "anomalies": [],
      "keyFingerprint": "9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08"
    }
  ],
  "page": { "nextCursor": null, "size": 50 }
}
```

### 2.8 API-SIM-08 가상 비콘 조회
<a id="api-sim-08" name="api-sim-08"></a>

- GET `/ops/simulator/beacons` · F-SIM-05 시뮬레이터 상태 조회 · D-SIM-07

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| query | tenantId | string | 조건부 | 지자체 번호 | 숫자 3자리. 두 조건 중 하나 이상 필수 |
| query | stationId | string | 조건부 | 설치 대여소 번호 | 40자 이하 |
| query | cursor | string | N | 다음 위치 | 직전 `page.nextCursor` |
| query | size | integer | N | 조회 상한 | 1~200, 기본 50(안) |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data | object[] | N | 고정 비콘 식별번호 오름차순. 없으면 빈 배열(E1) |
| 200 | data[].beaconId | string | N | 고정 비콘 식별번호 |
| 200 | data[].tenantId | string | N | 광고하는 지자체 번호 |
| 200 | data[].stationId | string | N | 설치 대여소 번호. 철거 뒤에는 마지막 대여소 |
| 200 | data[].status | string | N | `INSTALLED` 설치, `REMOVED` 철거 |
| 200 | data[].anomalies | object[] | N | 켜진 이상 재현. `anomalyType`, `turnedOnAt` |
| 200 | page.nextCursor | string | Y | 다음 위치. 끝이면 null |
| 200 | page.size | integer | N | 적용한 상한 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | SIM_INVALID_REQUEST | 조건이 하나도 없음, 형식·커서가 틀림 | F-SIM-05 1단계 |

```http
GET /ops/simulator/beacons?stationId=001-0193d4e7-1da0-7fa4-a501-f4c7b1632001 HTTP/1.1
Authorization: Bearer <access-token>
```

```json
{
  "data": [
    {
      "beaconId": "001-B017",
      "tenantId": "001",
      "stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
      "status": "INSTALLED",
      "anomalies": [
        { "anomalyType": "BEACON_OFF", "turnedOnAt": "2026-12-19T13:50:00+09:00" }
      ]
    }
  ],
  "page": { "nextCursor": null, "size": 50 }
}
```

### 2.9 API-SIM-09 준비 상태 조회
<a id="api-sim-09" name="api-sim-09"></a>

- GET `/ops/simulator/readiness` · F-SIM-05 시뮬레이터 상태 조회 · F-SIM-01 E3
- 시연 준비가 됐는지 봅니다. 새 지자체는 `serverKeys[]`에서 키 등록을 빠뜨렸는지 확인합니다. `isConfigured`가 false인 지자체는 배포 설정에 없는 번호입니다. 배포 전에 미리 등록했는지, 철거했는지, 번호를 잘못 넣었는지는 ROOT가 확인합니다(D-SIM-29). 결제 시뮬레이터에 켜진 이상 재현과 사본 대조의 마지막 시각도 여기서 봅니다. 요청 값이 없습니다.

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.waitingDeviceCount | integer | N | 연결 대기 가상 단말 수 |
| 200 | data.waitingPendingEventCount | integer | N | 연결 대기 가상 단말에 남은 미전송 사건 수. 식별번호를 뗄 때 보내지 못한 것이고, 그 사건이 생긴 지자체의 자전거에 다시 연결되면 보냄(F-SIM-11 E3, D-SIM-43) |
| 200 | data.linkedDeviceCount | integer | N | 식별번호가 연결된 가상 단말 수 |
| 200 | data.serverKeys | object[] | N | 지자체별 단말 공통 설정. 배포 설정의 지자체 목록(`MODUTA_TENANTS`)과 키가 저장된 지자체를 합쳐 지자체마다 하나, 번호 순. 이벤트를 아직 받지 않았거나 키를 넣지 않은 지자체도 나옴(D-SIM-29) |
| 200 | data.serverKeys[].tenantId | string | N | 지자체 번호 |
| 200 | data.serverKeys[].isConfigured | boolean | N | 배포 설정의 지자체 목록에 있는지. false면 미리 등록한 것, 철거한 것, 잘못 넣은 것 중 하나 |
| 200 | data.serverKeys[].signKeyIds | string[] | N | 저장된 서버 서명 키 ID. 비어 있으면 단말 공통 설정이 없어 그 지자체의 가상 단말이 답하지 않음 |
| 200 | data.serverKeys[].hasSealKey | boolean | N | 서버 봉인 공개키가 있는지 |
| 200 | data.pgAnomalies | object[] | N | 결제 시뮬레이터에 켜진 이상 재현. `anomalyType`, `turnedOnAt` |
| 200 | data.copySyncs | object[] | N | 지자체별 사본 대조 기록. 배포 설정에서 뺀 지자체의 기록도 남아 있으며 더 대조하지 않음(ERD 3.12) |
| 200 | data.copySyncs[].tenantId | string | N | 지자체 번호 |
| 200 | data.copySyncs[].source | string | N | `BIKE`, `STATION` |
| 200 | data.copySyncs[].lastSyncedAt | string | Y | 마지막으로 대조를 끝낸 시각 |
| 200 | data.copySyncs[].failCount | integer | N | 이어진 무응답 횟수 |

이 API에는 고유 오류가 없습니다.

```http
GET /ops/simulator/readiness HTTP/1.1
Authorization: Bearer <access-token>
```

```json
{
  "data": {
    "waitingDeviceCount": 50,
    "waitingPendingEventCount": 0,
    "linkedDeviceCount": 1150,
    "serverKeys": [
      { "tenantId": "001", "isConfigured": true, "signKeyIds": ["rnt-001-sign-202612-v1"], "hasSealKey": true }
    ],
    "pgAnomalies": [],
    "copySyncs": [
      { "tenantId": "001", "source": "BIKE", "lastSyncedAt": "2026-12-19T02:00:12+09:00", "failCount": 0 },
      { "tenantId": "001", "source": "STATION", "lastSyncedAt": "2026-12-19T02:00:15+09:00", "failCount": 0 }
    ]
  }
}
```

### 2.10 API-SIM-10 모의 거래 조회
<a id="api-sim-10" name="api-sim-10"></a>

- GET `/ops/simulator/mock-transactions` · F-SIM-05 시뮬레이터 상태 조회 · R-SIM-04
- 결제 번호나 환불 번호 하나로 찾습니다. 결제 번호로 찾으면 그 결제의 승인 기록과 취소 기록 전체를, 환불 번호로 찾으면 그 취소 기록과 원 결제의 승인 기록을 줍니다. 늦은 승인 카드의 기록은 거래 조회(API-SIM-18)에 보이기 전에도 여기에는 보입니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| query | paymentId | string | 조건부 | 결제 번호 | 둘 중 하나만 |
| query | refundId | string | 조건부 | 환불 번호 | 둘 중 하나만 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.payment | object | Y | 승인 기록. 없으면 null(E1) |
| 200 | data.payment.paymentId | string | N | 결제 번호 |
| 200 | data.payment.amount | integer | N | 승인액(원) |
| 200 | data.payment.mockCard | string | N | 모의 카드. `APPROVE`, `DECLINE`, `NO_RESPONSE_APPROVE`, `NO_RESPONSE_DECLINE`, `LATE_APPROVE` |
| 200 | data.payment.result | string | N | `APPROVED` 승인, `DECLINED` 거절 |
| 200 | data.payment.requestedAt | string | N | 승인 요청을 받은 시각(처리 시각) |
| 200 | data.payment.visibleAt | string | N | 거래 조회에 보이기 시작하는 시각 |
| 200 | data.payment.canceledTotal | integer | N | 취소됨 누계(원) |
| 200 | data.cancels | object[] | N | 취소 기록. 처리 시각 순. 없으면 빈 배열(E1) |
| 200 | data.cancels[].refundId | string | N | 환불 번호 |
| 200 | data.cancels[].paymentId | string | N | 결제 번호 |
| 200 | data.cancels[].cancelAmount | integer | N | 취소액(원) |
| 200 | data.cancels[].result | string | N | `CANCELED` 취소됨, `CANCEL_DECLINED` 취소 거절 |
| 200 | data.cancels[].declineReason | string | Y | 거절일 때만. `NOT_APPROVED`, `OVER_AMOUNT`, `ANOMALY` |
| 200 | data.cancels[].processedAt | string | N | 처리 시각 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | SIM_INVALID_REQUEST | 조건이 없거나 둘 다 줌 | F-SIM-05 1단계 |

```http
GET /ops/simulator/mock-transactions?paymentId=0193d4e7-1da0-7fa4-a501-f4c7b1632101 HTTP/1.1
Authorization: Bearer <access-token>
```

```json
{
  "data": {
    "payment": {
      "paymentId": "0193d4e7-1da0-7fa4-a501-f4c7b1632101",
      "amount": 5000,
      "mockCard": "APPROVE",
      "result": "APPROVED",
      "requestedAt": "2026-12-19T14:00:00+09:00",
      "visibleAt": "2026-12-19T14:00:00+09:00",
      "canceledTotal": 2000
    },
    "cancels": [
      {
        "refundId": "0193d4e7-1da0-7fa4-a501-f4c7b1632201",
        "paymentId": "0193d4e7-1da0-7fa4-a501-f4c7b1632101",
        "cancelAmount": 2000,
        "result": "CANCELED",
        "declineReason": null,
        "processedAt": "2026-12-19T15:00:00+09:00"
      }
    ]
  }
}
```

### 2.11 API-SIM-11 조작 기록 조회
<a id="api-sim-11" name="api-sim-11"></a>

- GET `/ops/simulator/console-actions` · F-SIM-05 시뮬레이터 상태 조회 · R-SIM-05
- 최근 조작부터 줍니다. 조건이 없으면 전체입니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| query | bikeNo | string | N | 조작 당시 연결돼 있던 자전거 식별번호 | `{지자체 번호}-{6자리}` |
| query | targetType | string | N | `DEVICE`, `BEACON`, `PG`, `TENANT`, `NONE` | `targetId`를 주면 필수 |
| query | targetId | string | N | 가상 단말 번호, 고정 비콘 식별번호, 지자체 번호 | 40자 이하 |
| query | cursor | string | N | 다음 위치 | 직전 `page.nextCursor` |
| query | size | integer | N | 조회 상한 | 1~200, 기본 50(안) |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data | object[] | N | 조작 시각 내림차순. 없으면 빈 배열(E1) |
| 200 | data[].operatorId | string | N | 조작한 ROOT의 계정 번호 |
| 200 | data[].actionType | string | N | `KEY_LOAD`, `COMMON_KEY_SET`, `PLACE`, `PLACE_BULK`, `MOVE`, `LOCK`, `MOVE_LOCK`, `STOP`, `ANOMALY_ON`, `ANOMALY_OFF`, `FORCE_OPEN`, `REBOOT` |
| 200 | data[].targetType | string | N | `DEVICE`, `BEACON`, `PG`, `TENANT`, `NONE` |
| 200 | data[].targetId | string | Y | 대상 번호. `PG`, `NONE`이면 null |
| 200 | data[].bikeNo | string | Y | 조작 당시 그 가상 단말에 연결돼 있던 자전거 식별번호 |
| 200 | data[].detail | object | Y | 조작 내용과 결과(놓을 곳, 도착 위치, 재현 종류, 적재·연결·실패 수 등). 키는 조작 종류마다 다름 |
| 200 | data[].actedAt | string | N | 조작 시각 |
| 200 | page.nextCursor | string | Y | 다음 위치. 끝이면 null |
| 200 | page.size | integer | N | 적용한 상한 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | SIM_INVALID_REQUEST | 형식·커서가 틀림 | F-SIM-05 1단계 |

```http
GET /ops/simulator/console-actions?bikeNo=001-000123&size=1 HTTP/1.1
Authorization: Bearer <access-token>
```

```json
{
  "data": [
    {
      "operatorId": "0193d4e7-1da0-7fa4-a501-f4c7b1632301",
      "actionType": "MOVE_LOCK",
      "targetType": "DEVICE",
      "targetId": "0193d4e7-1da0-7fa4-a501-f4c7b1632011",
      "bikeNo": "001-000123",
      "detail": {
        "destinationType": "STATION",
        "stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
        "lockOutcome": "LOCKED"
      },
      "actedAt": "2026-12-19T14:10:00+09:00"
    }
  ],
  "page": { "nextCursor": "eyJhIjoxMjM0fQ", "size": 1 }
}
```

### 2.12 API-SIM-12 근처 단말 찾기
<a id="api-sim-12" name="api-sim-12"></a>

- GET `/me/simulator/candidates` · F-SIM-06 근처 단말 찾기 · D-SIM-02
- 앱의 BLE 광고 검색을 대신합니다. 시민과 배송기사가 부릅니다. 앱 사용자의 위치는 보지 않습니다. 가상 단말의 상태는 바뀌지 않습니다.
- `candidateId`는 불투명 문자열이고 앱은 해석하지 않습니다. 진짜와 가짜 후보를 번호로 가릴 수 없게 만듭니다. 앱은 `order` 순서로 API-SIM-13~15에 이 값을 담습니다. 번호는 저장하지 않고 가상 단말 번호를 암호화해 만듭니다(ERD 2장). 배포 비밀값을 바꾸면 이전 번호는 없는 후보가 되고 앱이 다시 찾습니다.
- `rssi`는 모든 후보가 같은 고정값입니다. 설정 `moduta.simulator.ble.rssi`(기본 -60)(안)로 바꿉니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| query | bikeNo | string | Y | QR로 읽은 자전거 식별번호 | `{지자체 번호}-{6자리}` |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data | object[] | N | 후보 목록. 연결된 가상 단말이 없으면 빈 배열이고 앱은 근처에 기기가 없을 때와 같게 처리(E1). 가짜 후보 재현이 켜져 있으면 다른 키로 서명하는 후보가 하나 더 앞에 있음(3단계) |
| 200 | data[].candidateId | string | N | 후보 번호. 64자 이하 |
| 200 | data[].rssi | integer | N | 모의 신호 세기 값(dBm). rental의 서명 불일치 보고에 그대로 씀(Rent F-RNT-17) |
| 200 | data[].order | integer | N | 연결할 순서. 1부터 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | SIM_INVALID_REQUEST | 식별번호 형식이 틀림 | F-SIM-06 입력 |

```http
GET /me/simulator/candidates?bikeNo=001-000123 HTTP/1.1
Authorization: Bearer <access-token>
```

```json
{
  "data": [
    { "candidateId": "c_5f1d0c8a7b2e4d0f9a3b6c1e2d4f7a90", "rssi": -60, "order": 1 }
  ]
}
```

### 2.13 API-SIM-13 허가 토큰 전달
<a id="api-sim-13" name="api-sim-13"></a>

- POST `/me/simulator/candidates/{candidateId}/permit-tokens` · F-SIM-07 단말 응답 주기 · D-SIM-02, D-SIM-05, D-SIM-31, Rent D-RNT-81
- 앱이 rental에서 받은 허가 토큰을 후보에 보내고 서명된 단말 응답을 받습니다. 시민과 배송기사가 부릅니다. 대여 요청·임시잠금 해제 용도면 단말 난수(10초)와 단말 임시 키(D-SIM-30)가 생기고, 해제를 실행하지 않은 같은 요청 번호로 다시 오면 이전 난수와 임시 키를 버립니다. 상태 확인 용도면 난수를 내지 않습니다(A1).
- 이미 해제를 실행한 요청 번호로 다시 오면 `OK`로 답하되 난수와 임시 키를 내지 않고, 그 요청의 해제 실행과 결과를 `recentEvents[]`에 담습니다(A2, D-SIM-31). `issueNo`는 이번에 받은 허가 토큰의 값입니다. 앱은 이 응답도 그대로 rental에 보냅니다.
- `recentEvents[]`에는 지금 답하는 요청의 사건만 담습니다. 이미 해제를 실행한 요청이 아니면 빈 배열입니다. 다른 대여의 사건은 이 응답에 평문으로 싣지 않고, rental이 아직 확인하지 않았으면 `sealedRecords`로만 전달합니다(D-SIM-39).
- 가짜 후보는 허가 토큰을 같은 방식으로 확인하고 다른 키로 서명해 답합니다. 진짜 가상 단말의 난수와 해제 기록은 바꾸지 않고 `sealedRecords`는 null입니다(D-SIM-40). 서명 불일치 재현은 단말 응답의 서명만 다른 키로 하고 `sealedRecords`의 서명은 원래 키로 합니다(D-SIM-25).

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | candidateId | string | Y | API-SIM-12가 준 후보 번호 | 64자 이하 |
| body | permitToken | object | Y | rental이 서명한 허가 토큰. rental이 준 객체 그대로 | `signedPayload`, `signature` 모두 Base64 |
| body | permitToken.signedPayload | string | Y | 서명 대상. 푼 항목은 Rent API 명세서 1.3(`formatVersion`, `purpose`, `bikeNo`, `requestId`, `issueNo`, `serverKeyId`) | Base64 |
| body | permitToken.signature | string | Y | 서버 서명 | Base64 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.result | string | N | `OK` 단말 응답을 줌. `NO_RESPONSE` 응답 없음: 서버 서명이 틀림, 모르는 키 ID, 다른 식별번호, 모르는 용도(E1), BLE 응답 없음 재현(E2), 없는 후보나 식별번호를 뗀 가상 단말(R-SIM-01). 앱은 Rent S1 E1처럼 다음 후보로 감 |
| 200 | data.deviceResponse | object | Y | 서명된 단말 응답. `OK`일 때만. 서명 불일치·가짜 후보 재현이면 다른 키로 서명한 값이 오고 앱이 서명을 확인해 걸러 냄(E3) |
| 200 | data.deviceResponse.signedPayload | string | N | 서명 대상. 푼 항목은 Rent API 명세서 1.3(`purpose`, `bikeNo`, `requestId`, `issueNo`, `deviceNonce`, `ephemeralPublicKey`, `lockState`, `hasSession`, `recentEvents[]`, `bootNo`, `elapsedMs`). 상태 확인 용도이거나 이미 해제를 실행한 요청이면 `deviceNonce`와 `ephemeralPublicKey`가 없음. Base64 |
| 200 | data.deviceResponse.signature | string | N | 단말 서명. Base64 |
| 200 | data.sealedRecords | object | Y | 봉인된 사건 기록. 미전송 사건이 있을 때만 |
| 200 | data.sealedRecords.signedPayload | string | N | 그 지자체의 서버 봉인 공개키로 묶은 미전송 사건 묶음(암호문, Rent API 명세서 1.3의 암호화 규칙). Base64 |
| 200 | data.sealedRecords.signature | string | N | 단말 서명. Base64 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | SIM_INVALID_REQUEST | 허가 토큰이 없거나 두 값이 Base64가 아님 | F-SIM-07 입력 |

```http
POST /me/simulator/candidates/c_5f1d0c8a7b2e4d0f9a3b6c1e2d4f7a90/permit-tokens HTTP/1.1
Authorization: Bearer <access-token>
Content-Type: application/json

{
  "permitToken": {
    "signedPayload": "eyJmb3JtYXRWZXJzaW9uIjoxLCJwdXJwb3NlIjoiUkVOVCIsImJpa2VObyI6IjAwMS0wMDAxMjMiLCJyZXF1ZXN0SWQiOiIwMDEtMDE5M2Q0ZTctMWRhMC03ZmE0LWE1MDEtZjRjN2IxNjMyMDAxIiwiaXNzdWVObyI6MSwic2VydmVyS2V5SWQiOiJybnQtMDAxLXNpZ24tMjAyNjEyLXYxIn0=",
    "signature": "KKdst06jkbWLhgrts0gPSJ8DNP2Nv/0aE+lYq2mr7AS2CRYIGP6UvHA9M+RwE1+eouBT8WIUgNZEe0VshBt9Aw=="
  }
}
```

```json
{
  "data": {
    "result": "OK",
    "deviceResponse": {
      "signedPayload": "eyJwdXJwb3NlIjoiUkVOVCIsImJpa2VObyI6IjAwMS0wMDAxMjMiLCJyZXF1ZXN0SWQiOiIwMDEtMDE5M2Q0ZTctMWRhMC03ZmE0LWE1MDEtZjRjN2IxNjMyMDAxIiwiaXNzdWVObyI6MSwiZGV2aWNlTm9uY2UiOiJvS0dpbzZTbHBxZW9xYXFycksydXJ3PT0iLCJlcGhlbWVyYWxQdWJsaWNLZXkiOiIzcDdiZlh0OXdiVFRXMkhDN09RMU56K0RROGhiZUdkTnJmeCtGRytJSzA4PSIsImxvY2tTdGF0ZSI6IkxPQ0tFRCIsImhhc1Nlc3Npb24iOmZhbHNlLCJyZWNlbnRFdmVudHMiOltdLCJib290Tm8iOjMsImVsYXBzZWRNcyI6NzIwMDAwMH0=",
      "signature": "VYMfUZFczK8LWrqty/cyPRcrwluley30WqaepngkHElxLB7S/yeyn1CnOnasQE+He6pqjNJSGfU7D0A6hhXBDQ=="
    },
    "sealedRecords": {
      "signedPayload": "etKh9nvUbMQdL0+ikB1oLugFgAFKRGyauneJ3iI/ijlST+mDHJYBmvE/9B/SP1iU9oEFwhHckCzyhad4C2FlcVIfotJ18/6by3x5SxkXKnFHk1Wzgv+BQj4nSh8D+E4KLJ8FsRDsqDw4ZwxG9Hcvm2wTmlBXnkjSrpmwbc7NnD4wOsqF89rmRlwGUVpXSbGXC9ttBnBFQhhQnHrWHMEgkDJyuNf9CkcrFJCfVBVV7NOWwONbniJfCBEbxMbuU6FptXknwHKAVYrMl9yA1rU0Iy3lxBHoL1pwT2qTQPCUfBPuMSYGzBIISLL2HImKhcqHfirjlQBNFrcdahSt4coY1KU+Y7OnArcAT/p24wG6lWb9J1qwkT6vrAllVlLA9iNcp4TADhQg0uTJGt50PwYhQDa5r1dS2RYWgaNgMDj3j0DSRRiUCRxxSubCkvvWFPEjECwFgpdYM05hiwaa7H7YfOu1pm1lefy5Vgy79C65h0Wmul5Cejcn/luXpoxVxBlWVH+yFhKE19E4u01V4cRmKTeDO0oJk2hsbqVQhJDpAVDJF6zX21h77geYDl9lmmLvSgMFEVE3m560Y/TXfpKWH2Dg7AXELhgtT/pVKdBgHQG18tWigouHliw0kAfJkeETNRFp/krbrvYBJHpmD8F5fQ2yqAT0fSBoKld4PrJIhGb5X2CdiXxEKT1XxY+6xG6UZD727M0RPu+INZftD7f2y1QvqzkC/Ub8tZVM/W5BALTk6JZbfVWaDDaHGM7naLGmaGmWopCu2jHNND5UpfLQS/1Yfh7NkYzGrCCBOXRATmbru/obxmF8t4IegYrED1dh9LGYeq37v+gxDRypu+QFsBV6znTUZ6ku5QHeLX7Kk98=",
      "signature": "TDwX6J5lqLwwTAWIs+pa4ca9N7UTrPDDAv8/CerUHGBJxNkUQOroqjzSptKu+2BNk/5Ds3EdhS7YoIZ3Q6JQBg=="
    }
  }
}
```

### 2.14 API-SIM-14 허가값 전달
<a id="api-sim-14" name="api-sim-14"></a>

- POST `/me/simulator/candidates/{candidateId}/permits` · F-SIM-08 허가값으로 잠금 풀기 · D-SIM-05, D-SIM-18
- 앱이 rental에서 받은 허가값을 전달하면 가상 단말이 확인하고 잠금을 풉니다. 시민만 부릅니다. 해제 실행과 해제 결과는 S1 사건 기록 보내기로 rental에도 갑니다. 응답은 rental의 확인을 기다리지 않습니다.
- 단말 난수는 한 번만 실행됩니다. 같은 허가값이 두 pod에 동시에 와도 한쪽만 잠금을 엽니다. 이미 실행한 허가값이 다시 오면 `REJECTED`이고 저장한 해제 결과를 다시 돌려주지 않습니다(E6, D-SIM-26). 첫 응답을 놓친 앱은 단말 응답(API-SIM-13)의 최근 해제 기록으로 확인합니다(Rent F-RNT-01 A1). 그 결과는 상태 보고의 최근 해제 실행 기록으로도 rental에 전달됩니다.
- 확인은 서명·식별번호·용도(E1), 단말 난수와 기한(E2·E6), 세션 키(E7), 해제 안 됨 재현(E4) 순서입니다. 허가값의 `ackSeq`는 잠금을 여는 트랜잭션에서만 반영하므로, `OK`가 아니면 미전송 사건도 그대로입니다(D-SIM-40). 미실행 증명은 서명 불일치 재현 중에도 원래 키로 서명합니다(D-SIM-25).

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | candidateId | string | Y | 단말 난수를 받은 후보 번호 | 64자 이하 |
| body | permit | object | Y | rental이 서명한 허가값. rental이 준 객체 그대로 | `signedPayload`, `signature` 모두 Base64 |
| body | permit.signedPayload | string | Y | 서명 대상. 푼 항목은 Rent API 명세서 1.3(`purpose`, `bikeNo`, `rentalId`, `requestId`, `deviceNonce`, `sessionKeyEnc`, `sessionValidSeconds`, `ackSeq`, `serverKeyId`) | Base64 |
| body | permit.signature | string | Y | 서버 서명 | Base64 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.result | string | N | `OK` 잠금을 풀고 해제 결과를 줌. 해제 센서 오류 재현이면 `OK`이고 해제 결과의 내용이 센서 오류임(E5). `REJECTED` 서명·식별번호·용도가 맞지 않거나(E1) 세션 키를 풀 수 없어(E7) 잠금을 풀지 않음, 단말 난수를 확인할 수 없어 증명 없이 거절(E2), 또는 이미 실행한 허가값(E6). `NOT_EXECUTED` 단말 난수가 10초를 지나 풀지 않았고 미실행 증명을 줌(E2). `NO_RESPONSE` BLE 응답 없음 재현이나 가짜 후보(E3), 해제 안 됨 재현으로 이전 세션을 그대로 두고 답하지 않음(E4), 없는 후보나 식별번호를 뗀 가상 단말 |
| 200 | data.unlockResult | object | Y | 서명된 해제 결과 사건(`UNLOCK_RESULT`, `content.result`가 `OPEN_CONFIRMED` 열림 확인 또는 `SENSOR_ERROR` 센서 오류). `OK`일 때만. `signedPayload`, `signature` |
| 200 | data.notExecutedProof | object | Y | 요청 번호·허가값과 그 단말 난수에 묶인 서명된 미실행 증명. `NOT_EXECUTED`일 때만. `signedPayload`, `signature`. 푼 항목은 Rent API 명세서 1.3(`purpose`, `bikeNo`, `requestId`, `deviceNonce`, `permitRef`, `bootNo`, `elapsedMs`)이고, `permitRef`는 요청으로 받은 `permit.signature`의 Base64 문자열 그대로(88자)임(D-SIM-28). 앱은 rental에 `kind = NOT_EXECUTED_PROOF`로 전달하고 Rent F-RNT-01 A1로 감 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | SIM_INVALID_REQUEST | 허가값이 없거나 두 값이 Base64가 아님 | F-SIM-08 입력 |

```http
POST /me/simulator/candidates/c_5f1d0c8a7b2e4d0f9a3b6c1e2d4f7a90/permits HTTP/1.1
Authorization: Bearer <access-token>
Content-Type: application/json

{
  "permit": {
    "signedPayload": "eyJwdXJwb3NlIjoiUkVOVCIsImJpa2VObyI6IjAwMS0wMDAxMjMiLCJyZW50YWxJZCI6IjAwMS0wMTkzZDRlNy0xZGEwLTdmYTQtYTUwMS1mNGM3YjE2MzIwMDEiLCJyZXF1ZXN0SWQiOiIwMDEtMDE5M2Q0ZTctMWRhMC03ZmE0LWE1MDEtZjRjN2IxNjMyMDAxIiwiZGV2aWNlTm9uY2UiOiJvS0dpbzZTbHBxZW9xYXFycksydXJ3PT0iLCJzZXNzaW9uS2V5RW5jIjoiRi9IbDJ4bmVVbU43VGZPTHRORjZVMVA1c25EcS9ORC96T1MwV3pHSVBCYXhYV1BBWlFlOTJVSTBiU2JMRC9yd0RNTldvK1NVRnliWlNZZjU1K2c5ZnNZTFU2WFVtZDh4Sm9ZVk1yR3A1ajQ9Iiwic2Vzc2lvblZhbGlkU2Vjb25kcyI6MTgwMDAsImFja1NlcSI6NDEsInNlcnZlcktleUlkIjoicm50LTAwMS1zaWduLTIwMjYxMi12MSJ9",
    "signature": "1Ii3Q3Afw0cBtOyf2mXPANPB0BERpT/3sc0kC026yTmhCGo+VhHVfyffWAvpWImQF19Q0h/a5bzAOH5BacJNBQ=="
  }
}
```

```json
{
  "data": {
    "result": "OK",
    "unlockResult": {
      "signedPayload": "eyJldmVudFNlcSI6NDMsImV2ZW50VHlwZSI6IlVOTE9DS19SRVNVTFQiLCJyZW50YWxJZCI6IjAwMS0wMTkzZDRlNy0xZGEwLTdmYTQtYTUwMS1mNGM3YjE2MzIwMDEiLCJyZXF1ZXN0SWQiOiIwMDEtMDE5M2Q0ZTctMWRhMC03ZmE0LWE1MDEtZjRjN2IxNjMyMDAxIiwiYm9vdE5vIjozLCJlbGFwc2VkTXMiOjcyMDM0MDAsImNvbnRlbnQiOnsicHVycG9zZSI6IlJFTlQiLCJyZXN1bHQiOiJPUEVOX0NPTkZJUk1FRCIsImRldmljZU5vbmNlIjoib0tHaW82U2xwcWVvcWFxcnJLMnVydz09In19",
      "signature": "9ELOxjQro6rxegs2lb1ZSGV0kZ7OhiPnt6Wo6oDD8YhMJ8FKNGVJ8uCk5fdO7qGqdgyGU0gJda+aB3smzbUwCw=="
    },
    "notExecutedProof": null
  }
}
```

### 2.15 API-SIM-15 세션 키 요청
<a id="api-sim-15" name="api-sim-15"></a>

- POST `/me/simulator/candidates/{candidateId}/session-requests` · F-SIM-09 세션 키 요청 처리 · D-SIM-12, D-SIM-18, D-SIM-27, D-SIM-28
- 앱이 세션 키로 임시잠금 해제, 세션 종료(A1), 잠금 결과 받기(A2)를 요청합니다. 시민만 부릅니다. 해제와 세션 종료는 지금 유효한 세션 키로만, 잠금 결과 받기는 그 마지막 잠금에 묶인 키로만 받아 줍니다.
- 이미 열린 단말의 임시잠금 해제는 `REJECTED`(E3), 이미 버린 세션의 종료는 `NO_SESSION`(E1)이고 요청을 기록하지 않습니다(D-SIM-40). 잠금 결과 받기는 상태를 바꾸지 않아 몇 번이든 같은 값을 줍니다.
- 임시잠금 해제와 세션 종료는 이미 기록한 요청(A3), 세션 없음(E1), 대여 번호와 증명(E3), 세션 유효 시간(E2), 이미 열린 단말(E3) 순서로 확인합니다.
- **요청 증명 `proof`의 계산(D-SIM-27).** 앱은 새 요청마다 보안 난수 `N` 16바이트를 만들고 아래대로 계산합니다. `K`는 그 세션의 `sessionKey`(API-RNT-03·08)를 Base64로 푼 바이트, `rentalId`는 대여 번호(API-RNT-03 응답의 `rentRequestId`와 같은 값이고 허가값의 `rentalId`. API-RNT-08로 다시 허가받아도 임시잠금 해제 요청 번호로 바꾸지 않음), `LF`는 한 바이트 `0x0A`, `||`는 바이트 연결입니다. HMAC-SHA-256의 32바이트 결과를 그대로 쓰므로 `proof`는 48바이트를 표준 Base64로 적은 64자입니다. 세션 키는 요청에 싣지 않습니다.

```text
M = UTF8("MODUTA-SESSION-V1" + LF + requestType + LF + rentalId + LF) || N
tag = HMAC-SHA-256(K, M)
proof = Base64(N || tag)
```

- **확인.** 가상 단말은 `proof`를 풀어 앞 16바이트를 난수로, 뒤 32바이트를 태그로 읽고 같은 입력으로 계산한 태그와 상수 시간으로 비교합니다. Base64가 아니거나 48바이트가 아니면 400 `SIM_INVALID_REQUEST`, 태그가 맞지 않으면 `REJECTED`입니다.
- **다시 보내기.** 앱은 응답을 받지 못하면 새 난수를 만들지 않고 같은 `proof`를 다시 보냅니다. 가상 단말은 임시잠금 해제와 세션 종료를 실행하기 전에 대여 번호·난수·요청 종류를 한 번만 기록하므로 같은 요청으로 두 번 풀지 않습니다. 이미 끝낸 요청이 같은 `proof`로 다시 오면 다시 실행하지 않고 보관한 증거를 그대로 돌려줍니다(세션 종료 뒤에도 같음). 같은 난수인데 요청 종류나 태그가 다르면 `REJECTED`입니다. 이전 세션의 키로 만든 새 요청은 지금 세션 키와 맞지 않아 `REJECTED`입니다.
- **세션 종료.** 세션 종료 사건(`SESSION_END`)의 `content.reason`은 `APP_REQUEST` 하나입니다. 돌려주는 세션 종료 증거는 서명한 단말 응답이고 허가 토큰 없이 만들므로 `issueNo`, `deviceNonce`, `ephemeralPublicKey`를 넣지 않습니다. `purpose`는 `SESSION_END`, `requestId`는 그 세션을 만든 허가값의 `requestId`입니다. API-RNT-03으로 만든 세션이면 대여 요청 번호, API-RNT-08로 만든 세션이면 임시잠금 해제 요청 번호입니다(D-SIM-28).

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | candidateId | string | Y | 후보 번호 | 64자 이하 |
| body | requestType | string | Y | `TEMP_UNLOCK` 임시잠금 해제, `SESSION_END` 세션 종료, `LOCK_RESULT` 잠금 결과 받기 | 세 값 중 하나 |
| body | rentalId | string | Y | 대여 번호 | 40자 |
| body | proof | string | Y | 세션 키로 만든 요청 증명. 요청 종류와 대여 번호에 묶임. `Base64(N \|\| tag)`(위 계산) | 표준 Base64 64자(푼 값 48바이트) |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.result | string | N | `OK` 처리하고 증거를 줌. 해제 센서 오류 재현이면 `OK`이고 임시잠금 해제 사건의 내용이 센서 오류임(E5). `NO_SESSION` 세션 없음(재부팅으로 버린 경우 포함). 앱은 Rent F-RNT-04 A1 예비 경로로 감(E1). `SESSION_EXPIRED` 세션 유효 시간이 지나 해제를 거부(E2). `REJECTED` 증명이 세션 키와 맞지 않음, 이미 쓴 난수가 다른 요청 종류나 다른 태그로 다시 옴, 잠금 결과 받기에 맞는 마지막 잠금 결과가 없음, 이미 열린 단말의 임시잠금 해제(E3). `NO_RESPONSE` BLE 응답 없음 재현이나 가짜 후보(E4), 없는 후보나 식별번호를 뗀 가상 단말 |
| 200 | data.evidenceType | string | Y | `OK`일 때 준 증거. `TEMP_UNLOCK` 임시잠금 해제 사건, `SESSION_END` 세션 종료 증거, `LOCK_RESULT` 마지막 잠금 결과 |
| 200 | data.evidenceKind | string | Y | 앱이 API-RNT-04에 전달할 때의 `kind`. 임시잠금 해제 사건과 잠금 결과는 `EVENT`, 세션 종료 증거는 `DEVICE_RESPONSE` |
| 200 | data.evidence | object | Y | 서명된 증거. `signedPayload`, `signature`. 잠금 결과는 rental에 보낸 것과 같은 바이트. 같은 `proof`가 다시 오면 처음 준 것과 같은 바이트. 세션 종료 증거를 푼 항목에는 `issueNo`, `deviceNonce`, `ephemeralPublicKey`가 없음 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | SIM_INVALID_REQUEST | 필수값 누락, 모르는 요청 종류, `proof`가 Base64가 아니거나 푼 값이 48바이트가 아님 | F-SIM-09 입력 |

```http
POST /me/simulator/candidates/c_5f1d0c8a7b2e4d0f9a3b6c1e2d4f7a90/session-requests HTTP/1.1
Authorization: Bearer <access-token>
Content-Type: application/json

{
  "requestType": "TEMP_UNLOCK",
  "rentalId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
  "proof": "oKGio6SlpqeoqaqrrK2ur9tE0JNwe67P18S08/kqmVPIhsN4oqmttyxJATo/UCxs"
}
```

```json
{
  "data": {
    "result": "OK",
    "evidenceType": "TEMP_UNLOCK",
    "evidenceKind": "EVENT",
    "evidence": {
      "signedPayload": "eyJldmVudFNlcSI6NDQsImV2ZW50VHlwZSI6IlRFTVBfVU5MT0NLIiwicmVudGFsSWQiOiIwMDEtMDE5M2Q0ZTctMWRhMC03ZmE0LWE1MDEtZjRjN2IxNjMyMDAxIiwicmVxdWVzdElkIjpudWxsLCJib290Tm8iOjMsImVsYXBzZWRNcyI6ODQwMDAwMCwiY29udGVudCI6eyJyZXN1bHQiOiJPUEVOX0NPTkZJUk1FRCJ9fQ==",
      "signature": "VoN9bpRttof72y0QbnzY0eear1hp9+ug/datD/mIgOsVC8FGgmifn2uhVT+1pECdjfvKln5f0yUxIgExhRAtCQ=="
    }
  }
}
```

## 3. 내부 API

결제 시뮬레이터입니다. payment만 부릅니다. payment는 상대가 실물 결제 대행사인지 구분하지 않습니다(0.1).

- **답하지 않음.** 응답 없음 카드, 도달 실패 카드, 늦은 승인 카드, 취소 응답 없음 재현, 전체 응답 없음 재현에서는 결과를 보내지 않습니다. payment의 응답 대기(10초)보다 긴 15초 동안 연결을 잡았다가 본문 없는 503으로 닫습니다(D-SIM-35). payment는 10초에 먼저 끊으며, 503을 받아도 무응답과 같게 다룹니다. payment는 승인 중·처리 중으로 두고 거래 조회로 확정합니다(Payment F-PAY-07 미결 결제·환불 확인).
- **멱등 키는 업무 번호입니다.** 승인은 결제 번호, 취소는 환불 번호이고 `Idempotency-Key` 헤더를 받지 않습니다(ERD 5장). 같은 번호가 다시 오면 새 거래를 만들지 않고 처음 결과를 답합니다. 취소 누계(`canceledTotal`)만 답하는 때의 값입니다(D-SIM-34). 내용이 처음과 다르면 처음에 답했는지와 관계없이 409로 거절합니다(F-SIM-12 E3·E4). 이미 거래가 있는 결제 번호에 도달 실패 카드가 와도 같습니다. 기록하고 답하지 않은 요청은 같은 내용으로 다시 와도 답하지 않고, 기록하지 않은 요청(도달 실패 카드, 전체 응답 없음 재현)이 다시 오면 새 요청으로 처리합니다. 취소 응답 없음 재현은 새 취소에만 적용합니다. 전체 응답 없음 재현이 켜져 있는 동안에는 이 규칙보다 무응답이 먼저라서, 이미 답한 요청이나 내용이 다른 요청이 다시 와도 답하지 않습니다(D-SIM-36).
- 거절은 결제 대행사의 정상 응답이므로 200의 `result`로 답합니다. 응답 시간 목표는 1초 안(안)입니다(NF-SIM-03).

### 3.1 API-SIM-16 승인
<a id="api-sim-16" name="api-sim-16"></a>

- POST `/internal/simulator/pg/approvals` · F-SIM-12 결제 승인·취소 응답 · D-SIM-08, D-SIM-21, D-SIM-35, D-SIM-36, R-SIM-04
- 부르는 서비스 · payment(Payment F-PAY-01 4단계). 무응답이면 payment가 결제를 승인 중으로 두고 API-SIM-18로 확정합니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Internal-Service | string | Y | 호출 서비스 | `payment` |
| header | X-Internal-Token | string | Y | 내부 인증 | 공통 규격 3장 |
| header | X-Request-ID | string | Y | 요청 추적 번호 | 원 요청에서 유지 |
| body | paymentId | string | Y | 결제 번호. 멱등 키 | payment가 발급한 번호, 40자 이하 |
| body | amount | integer | Y | 승인액(원). payment의 카드 결제액 | 1 이상 |
| body | mockCard | string | Y | 모의 카드 | `APPROVE`, `DECLINE`, `NO_RESPONSE_APPROVE`, `NO_RESPONSE_DECLINE`, `UNREACHABLE`, `LATE_APPROVE` |

| mockCard | 이 API의 응답 | 남는 기록 |
|---|---|---|
| `APPROVE` | 200 `APPROVED` | 승인 |
| `DECLINE` | 200 `DECLINED` | 거절 |
| `NO_RESPONSE_APPROVE` | 답하지 않음 | 승인 |
| `NO_RESPONSE_DECLINE` | 답하지 않음 | 거절 |
| `UNREACHABLE` | 답하지 않음. 이미 거래가 있는 결제 번호면 409 | 기록 없음. 이미 있는 거래는 그대로 둠 |
| `LATE_APPROVE` | 답하지 않음 | 승인. 거래 조회에는 요청 뒤 5분(안)부터 보임 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.paymentId | string | N | 결제 번호 |
| 200 | data.result | string | N | `APPROVED` 승인, `DECLINED` 거절 |
| 200 | data.amount | integer | N | 승인액(원). 거절이어도 요청한 금액 |
| 200 | data.requestedAt | string | N | 처음 승인 요청을 받은 시각. 같은 번호로 다시 와도 처음 값 |
| 응답 없음 | — | — | — | 위 표의 '답하지 않음' 카드(같은 결제 번호·금액·모의 카드로 다시 와도 같음, D-SIM-36), 전체 응답 없음 재현(E2, 기록하지 않음) |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 409 | SIM_PAYMENT_MISMATCH | 같은 결제 번호에 처음과 다른 금액이나 모의 카드. 처음 거래는 그대로 둠. 전체 응답 없음 재현 중에는 답하지 않음(D-SIM-36) | F-SIM-12 E3 |
| 400 | SIM_INVALID_REQUEST | 필수값 누락, 금액이 0 이하, 모르는 모의 카드 | F-SIM-12 제공 범위 |
| 401 | SIM_INTERNAL_AUTH_REQUIRED | 내부 인증 정보가 없거나 payment가 아님 | R-SIM-05 |

```http
POST /internal/simulator/pg/approvals HTTP/1.1
X-Internal-Service: payment
X-Internal-Token: <internal-token>
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632501
Content-Type: application/json

{
  "paymentId": "0193d4e7-1da0-7fa4-a501-f4c7b1632101",
  "amount": 5000,
  "mockCard": "APPROVE"
}
```

```json
{
  "data": {
    "paymentId": "0193d4e7-1da0-7fa4-a501-f4c7b1632101",
    "result": "APPROVED",
    "amount": 5000,
    "requestedAt": "2026-12-19T14:00:00+09:00"
  }
}
```

거절 카드(`DECLINE`)

```json
{
  "data": {
    "paymentId": "0193d4e7-1da0-7fa4-a501-f4c7b1632102",
    "result": "DECLINED",
    "amount": 5000,
    "requestedAt": "2026-12-19T14:00:00+09:00"
  }
}
```

### 3.2 API-SIM-17 부분·전체 취소
<a id="api-sim-17" name="api-sim-17"></a>

- POST `/internal/simulator/pg/cancellations` · F-SIM-12 결제 승인·취소 응답 · D-SIM-08, D-SIM-33~36, D-SIM-46, R-SIM-04, R-SIM-06
- 부르는 서비스 · payment(Payment F-PAY-06 4단계, F-PAY-07 3·4단계와 E2의 이상 취소). 무응답이면 payment가 환불을 처리 중으로 두고 API-SIM-19로 확정합니다.
- 승인된 결제이고 취소 누계가 승인액 이하면 취소됨입니다. 거절한 취소도 기록으로 남기고 거래 조회에서 같은 결과를 답합니다. 서로 다른 환불 번호의 취소가 동시에 와도 누계가 승인액을 넘지 않습니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Internal-Service | string | Y | 호출 서비스 | `payment` |
| header | X-Internal-Token | string | Y | 내부 인증 | 공통 규격 3장 |
| header | X-Request-ID | string | Y | 요청 추적 번호 | 원 요청에서 유지 |
| body | refundId | string | Y | 환불 번호. 멱등 키. 이상 취소는 payment가 새로 만든 번호 | 40자 이하 |
| body | paymentId | string | Y | 취소할 결제 번호 | 40자 이하 |
| body | cancelAmount | integer | Y | 취소액(원). 전체 취소면 남은 승인액 전부 | 1 이상 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.refundId | string | N | 환불 번호 |
| 200 | data.paymentId | string | N | 결제 번호 |
| 200 | data.result | string | N | `CANCELED` 취소됨, `CANCEL_DECLINED` 취소 거절 |
| 200 | data.declineReason | string | Y | 거절일 때만. `NOT_APPROVED` 승인되지 않았거나 기록이 없는 결제(늦은 승인 카드의 기록이 아직 보이지 않는 동안 포함), `OVER_AMOUNT` 취소 누계가 승인액을 넘음(E1). `ANOMALY` 취소 거절 재현(R-SIM-06). 재현이 켜져 있으면 앞의 두 경우도 `ANOMALY`(D-SIM-33) |
| 200 | data.cancelAmount | integer | N | 요청한 취소액(원) |
| 200 | data.canceledTotal | integer | Y | 답하는 때의 취소됨 누계(원). 처음 응답이면 이 취소까지 반영한 값(D-SIM-34). 승인 거절된 결제면 0. 원 결제 기록이 없거나 늦은 승인 카드의 기록이 아직 보이지 않으면 null |
| 200 | data.processedAt | string | N | 처음 처리한 시각 |
| 응답 없음 | — | — | — | 새 취소가 취소 응답 없음 재현에 걸림(위 판정대로 기록하고 답하지 않음), 처음에 답하지 않은 취소가 같은 내용으로 다시 옴(D-SIM-36), 전체 응답 없음 재현(E2, 기록하지 않음) |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 409 | SIM_CANCEL_MISMATCH | 같은 환불 번호에 처음과 다른 결제 번호나 취소액. 처음 기록은 그대로 둠(D-SIM-46). 전체 응답 없음 재현 중에는 답하지 않음(D-SIM-36) | F-SIM-12 E4 |
| 400 | SIM_INVALID_REQUEST | 필수값 누락, 취소액이 0 이하 | F-SIM-12 제공 범위 |
| 401 | SIM_INTERNAL_AUTH_REQUIRED | 내부 인증 정보가 없거나 payment가 아님 | R-SIM-05 |

```http
POST /internal/simulator/pg/cancellations HTTP/1.1
X-Internal-Service: payment
X-Internal-Token: <internal-token>
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632502
Content-Type: application/json

{
  "refundId": "0193d4e7-1da0-7fa4-a501-f4c7b1632201",
  "paymentId": "0193d4e7-1da0-7fa4-a501-f4c7b1632101",
  "cancelAmount": 2000
}
```

```json
{
  "data": {
    "refundId": "0193d4e7-1da0-7fa4-a501-f4c7b1632201",
    "paymentId": "0193d4e7-1da0-7fa4-a501-f4c7b1632101",
    "result": "CANCELED",
    "declineReason": null,
    "cancelAmount": 2000,
    "canceledTotal": 2000,
    "processedAt": "2026-12-19T15:00:00+09:00"
  }
}
```

승인액 5,000원 가운데 2,000원을 취소한 뒤 새 환불 번호로 4,000원을 취소

```json
{
  "data": {
    "refundId": "0193d4e7-1da0-7fa4-a501-f4c7b1632202",
    "paymentId": "0193d4e7-1da0-7fa4-a501-f4c7b1632101",
    "result": "CANCEL_DECLINED",
    "declineReason": "OVER_AMOUNT",
    "cancelAmount": 4000,
    "canceledTotal": 2000,
    "processedAt": "2026-12-19T15:10:00+09:00"
  }
}
```

### 3.3 API-SIM-18 승인 확인
<a id="api-sim-18" name="api-sim-18"></a>

- GET `/internal/simulator/pg/approvals/{paymentId}` · F-SIM-13 거래 조회 응답 · D-SIM-08, D-SIM-21, D-SIM-35
- 부르는 서비스 · payment(Payment F-PAY-07 2단계와 E2). 무응답이면 payment가 다음 확인 시각에 다시 조회합니다(Payment F-PAY-07 E3).
- '거래 없음'은 payment가 실패 확정에 쓰는 업무 결과이므로 404가 아니라 200의 `NOT_FOUND`로 답합니다. 경로가 없거나 서비스가 죽어서 나는 404·5xx와 섞이지 않게 하려는 것입니다. 늦은 승인 카드의 기록은 보이기 시작하는 시각 전까지 `NOT_FOUND`입니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Internal-Service | string | Y | 호출 서비스 | `payment` |
| header | X-Internal-Token | string | Y | 내부 인증 | 공통 규격 3장 |
| header | X-Request-ID | string | Y | 요청 추적 번호 | 원 요청에서 유지 |
| path | paymentId | string | Y | 결제 번호 | 40자 이하 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.paymentId | string | N | 결제 번호 |
| 200 | data.result | string | N | `APPROVED` 승인, `DECLINED` 거절, `NOT_FOUND` 거래 없음 |
| 200 | data.amount | integer | Y | 승인액(원). 거래 없음이면 null |
| 200 | data.canceledTotal | integer | Y | 취소됨 누계(원). 거래 없음이면 null |
| 200 | data.requestedAt | string | Y | 승인 요청을 받은 시각. 거래 없음이면 null |
| 응답 없음 | — | — | — | 전체 응답 없음 재현(E1) |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | SIM_INVALID_REQUEST | 결제 번호가 40자를 넘음 | F-SIM-13 제공 범위 |
| 401 | SIM_INTERNAL_AUTH_REQUIRED | 내부 인증 정보가 없거나 payment가 아님 | R-SIM-05 |

```http
GET /internal/simulator/pg/approvals/0193d4e7-1da0-7fa4-a501-f4c7b1632101 HTTP/1.1
X-Internal-Service: payment
X-Internal-Token: <internal-token>
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632503
```

```json
{
  "data": {
    "paymentId": "0193d4e7-1da0-7fa4-a501-f4c7b1632101",
    "result": "APPROVED",
    "amount": 5000,
    "canceledTotal": 2000,
    "requestedAt": "2026-12-19T14:00:00+09:00"
  }
}
```

거래 없음

```json
{
  "data": {
    "paymentId": "0193d4e7-1da0-7fa4-a501-f4c7b1632103",
    "result": "NOT_FOUND",
    "amount": null,
    "canceledTotal": null,
    "requestedAt": null
  }
}
```

### 3.4 API-SIM-19 취소 확인
<a id="api-sim-19" name="api-sim-19"></a>

- GET `/internal/simulator/pg/cancellations/{refundId}` · F-SIM-13 거래 조회 응답 · D-SIM-08, D-SIM-35
- 부르는 서비스 · payment(Payment F-PAY-07 4단계와 E2). 무응답이면 payment가 다음 확인 시각에 다시 조회합니다.
- '취소 기록 없음'도 200의 `NOT_FOUND`입니다. payment는 이 값을 받으면 거래 없음 확정 대기시간 뒤 같은 환불 번호로 취소를 다시 요청합니다(Payment R-PAY-03).

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Internal-Service | string | Y | 호출 서비스 | `payment` |
| header | X-Internal-Token | string | Y | 내부 인증 | 공통 규격 3장 |
| header | X-Request-ID | string | Y | 요청 추적 번호 | 원 요청에서 유지 |
| path | refundId | string | Y | 환불 번호 | 40자 이하 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.refundId | string | N | 환불 번호 |
| 200 | data.result | string | N | `CANCELED` 취소됨, `CANCEL_DECLINED` 취소 거절, `NOT_FOUND` 취소 기록 없음 |
| 200 | data.paymentId | string | Y | 결제 번호. 기록 없음이면 null |
| 200 | data.cancelAmount | integer | Y | 취소액(원). 기록 없음이면 null |
| 200 | data.declineReason | string | Y | 거절일 때만. `NOT_APPROVED`, `OVER_AMOUNT`, `ANOMALY` |
| 200 | data.processedAt | string | Y | 처리 시각. 기록 없음이면 null |
| 응답 없음 | — | — | — | 전체 응답 없음 재현(E1) |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | SIM_INVALID_REQUEST | 환불 번호가 40자를 넘음 | F-SIM-13 제공 범위 |
| 401 | SIM_INTERNAL_AUTH_REQUIRED | 내부 인증 정보가 없거나 payment가 아님 | R-SIM-05 |

```http
GET /internal/simulator/pg/cancellations/0193d4e7-1da0-7fa4-a501-f4c7b1632201 HTTP/1.1
X-Internal-Service: payment
X-Internal-Token: <internal-token>
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632504
```

```json
{
  "data": {
    "refundId": "0193d4e7-1da0-7fa4-a501-f4c7b1632201",
    "result": "CANCELED",
    "paymentId": "0193d4e7-1da0-7fa4-a501-f4c7b1632101",
    "cancelAmount": 2000,
    "declineReason": null,
    "processedAt": "2026-12-19T15:00:00+09:00"
  }
}
```

취소 기록 없음

```json
{
  "data": {
    "refundId": "0193d4e7-1da0-7fa4-a501-f4c7b1632203",
    "result": "NOT_FOUND",
    "paymentId": null,
    "cancelAmount": null,
    "declineReason": null,
    "processedAt": null
  }
}
```

### 3.5 호출하는 상대 API

요청·응답은 제공하는 서비스의 문서가 원본입니다.

| 제공 서비스 | 기능 | 상대 문서·API 번호 | 쓰는 목적 | 무응답 처리 |
|---|---|---|---|---|
| 지역 rental(Gateway의 `/device`를 거침) | Rent F-RNT-16 단말 메시지 수신 | [API-RNT-11](../rental/Rent_API명세서.md#api-rnt-11) 단말 사건 기록 수신<br>POST `/device/rental/bikes/{bikeNo}/events` | S1 사건 기록 보내기. 미전송 사건을 순번 순으로 한 번에 100건(안)까지 보내고, 응답의 `ackSeq`까지 지움. 확인 순번이 나아갔고 사건이 남았으면 바로 이어서 보냄 | 3초(안)를 기다려 답이 없으면 미전송 사건으로 두고 1분 뒤 다시(S1 E2). 401 `RNT_DEVICE_SIGNATURE_INVALID`, 404 `RNT_BIKE_NOT_FOUND`, Gateway의 410도 확인 순번을 받지 못한 것이라 같게 다시 보냄 |
| 지역 rental(Gateway의 `/device`를 거침) | Rent F-RNT-16 단말 메시지 수신 | [API-RNT-12](../rental/Rent_API명세서.md#api-rnt-12) 단말 상태 보고 수신<br>POST `/device/rental/bikes/{bikeNo}/status-reports` | F-SIM-10 상태 보고 보내기. 미전송 사건이 있으면 `events`에 함께 실음. 응답의 `ackSeq`까지 지움 | 다시 보내지 않고 다음 10분 주기에 최신값(F-SIM-10 E3). 오류 응답도 같음 |
| 지역 bike | Bike F-BIK-08 사본 대조용 조회 | [API-BIK-16](../bike/Bike_API명세서.md#api-bik-16) 자전거 식별번호·버전 목록 | F-SIM-11 자산 사본 반영 5단계. 지자체의 번호·버전 목록을 자전거 사본과 비교 | 그 지자체는 지금 사본을 그대로 쓰고 1시간(안) 뒤 다시(F-SIM-11 E4) |
| 지역 bike | Bike F-BIK-08 사본 대조용 조회 | [API-BIK-17](../bike/Bike_API명세서.md#api-bik-17) 지정한 자전거 사본 대조 | 없거나 버전이 낮은 자전거만 200건씩 받아 EV-BIK-01과 같게 반영 | 위와 같음 |
| 지역 station | Station F-STN-11 사본 대조용 조회 | [API-STN-15](../station/Station_API명세서.md#api-stn-15) 대여소 번호와 버전 목록 | F-SIM-11 자산 사본 반영 5단계. 지자체의 번호·버전 목록을 대여소 사본과 비교 | 위와 같음 |
| 지역 station | Station F-STN-11 사본 대조용 조회 | [API-STN-16](../station/Station_API명세서.md#api-stn-16) 대여소 사본 상세 일괄 조회 | 없거나 버전이 낮은 대여소만 200건씩 받아 EV-STN-01과 같게 반영 | 위와 같음 |

- **단말 메시지의 경로.** 가상 단말은 CloudFront와 ALB를 거치지 않고 Gateway의 내부 주소로 `/device` 구역을 부릅니다. 위 표의 경로는 `/api`를 뗀 표기이고, 내부 주소로 부를 때도 외부 요청처럼 `/api`를 붙입니다. 실제로 부르는 경로는 `/api/device/rental/bikes/{bikeNo}/events`와 `/api/device/rental/bikes/{bikeNo}/status-reports`입니다. `/api`가 없으면 Gateway가 404로 답하고 rental에 보내지 않습니다. Gateway는 `/api`를 떼고(Gateway D-GWY-13) 자전거 식별번호 앞자리로 지역 rental을 고르며, 내용은 바꾸지 않습니다. 서명은 지역 rental이 확인합니다(Gateway D-GWY-15, Simulator D-SIM-16). 이 호출에는 로그인 정보와 `X-Internal-*`를 붙이지 않습니다. 실물 단말과 같은 요청이어야 하기 때문입니다.
- **중앙에서 지역을 부르는 방법.** bike·station 호출은 한 번에 한 지역씩 `X-Tenant-ID`로 지정하고 `X-Internal-Service: simulator`를 넣습니다. 대조할 지자체는 배포 설정의 지자체(`moduta.tenants`) 전부입니다(D-SIM-45).
- **단말 메시지에 싣는 값.** 필드 이름과 푼 뒤의 항목은 Rent API 명세서 1.3과 API-RNT-11·12가 원본입니다. simulator가 채우는 값과 simulator ERD의 대응은 아래와 같습니다. ERD와 이름이나 값이 다른 것은 보낼 때 rental의 이름과 값으로 바꿉니다.

| rental의 값 | simulator가 채우는 방법 | 근거 |
|---|---|---|
| 두 API의 `deviceKey` | 가상 단말의 공개키(Base64 44자). 서명 불일치 재현이어도 원래 공개키를 실음 | S1, `virtual_device.public_key` |
| API-RNT-11 `signedPayload`를 푼 `bikeNo`, `bootNo`, `elapsedMs`, `eventSeqs[]` | 보내는 시점의 부팅 번호와 경과 시간, 함께 실은 사건 순번. 메시지마다 새로 서명 | S1 2단계 |
| `events[]`의 사건(`eventSeq`, `eventType`, `rentalId`, `requestId`, `bootNo`, `elapsedMs`, `content`) | 미전송 사건(`pending_event`)의 저장한 원문과 서명을 그대로. `eventType`은 ERD 값(`UNLOCK_EXEC`, `UNLOCK_RESULT`, `TEMP_UNLOCK`, `LOCK_RESULT`, `SESSION_END`)과 같음 | S1 1단계, D-SIM-17 |
| `UNLOCK_EXEC`의 `content.purpose`, `deviceNonce` | `unlock_attempt.purpose`(`RENT`, `TEMP_UNLOCK`)와 실행한 단말 난수 | F-SIM-08 5단계 |
| `UNLOCK_RESULT`의 `content.result` | `OPEN_CONFIRMED`, `SENSOR_ERROR`. 난수 만료로 실행하지 않은 것은 사건이 아니라 미실행 증명으로 줌(API-SIM-14) | F-SIM-08 6단계·E5 |
| `TEMP_UNLOCK`의 `content.result` | `OPEN_CONFIRMED`, 해제 센서 오류 재현이면 `SENSOR_ERROR` | F-SIM-09 3단계·E5 |
| `LOCK_RESULT`의 `content.isLeverLocked` | `lock_result.is_fully_locked`. 레버 덜 잠김 재현이면 false | F-SIM-03 A2 |
| `LOCK_RESULT`의 `content.isSessionDiscarded` | 이 잠금에서 세션을 버렸는지(같은 지자체 비콘을 인식한 잠금만 true) | F-SIM-03 5단계 |
| `LOCK_RESULT`의 `content.beacon`, `otherBeacon` | S2의 자기 지자체 대표 한 쌍과 다른 지자체 안내용 한 쌍(`tenantId`, `beaconId`, `rssi`). `rssi`는 고정한 모의 수신 세기. 인식하지 못한 쪽은 null | S2, D-SIM-17 |
| `LOCK_RESULT`의 `content.gps[]` | `lock_gps_point`의 최근 5개까지. `h_accuracy_m`을 `horizontalErrorM`으로 실음. GPS 없음 재현이면 빈 배열 | D-SIM-15 |
| `SESSION_END`의 `content.reason` | `APP_REQUEST` 고정. 앱 요청으로 끝낸 것 한 가지뿐 | F-SIM-09 A1, D-SIM-28 |
| API-RNT-12 상태 보고의 `bikeNo`, `bootNo`, `elapsedMs`, `lockState`, `hasSession` | 보고 시점의 값. `lockState`는 `LOCKED`, `OPEN` | F-SIM-10 2단계 |
| 상태 보고의 `batteryPercent` | 100 고정(안) | 0.5 |
| 상태 보고의 `gps[]` | 지난 10분의 1분 간격 좌표를 가상 위치에서 계산. 그사이 위치가 바뀌었거나 재부팅했으면 그 뒤의 좌표만(안). 수평 오차는 8m(안). 창고거나 GPS 없음 재현이면 빈 배열, GPS 어긋남 재현이면 어긋난 좌표 | F-SIM-10 1단계·E2 |
| 상태 보고의 `unlockRecords[]`(`requestId`, `isExecuted`, `result`) | `unlock_attempt`의 최근 하루(안) 행과, 해제 사건을 rental이 아직 확인하지 않은 행. `status = EXECUTED`면 `isExecuted = true`, `result`가 비어 있으면 `NONE`으로 바꿔 실음 | D-SIM-17 |
| 상태 보고의 `beacon`, `otherBeacon` | `virtual_location`의 최근 인식 비콘과 인식 당시의 부팅 번호·경과 시간. 움직였거나, 인식한 뒤 재부팅했으면 null | S2 4단계 |
| 상태 보고의 `eventSeqs[]`, `events[]` | 미전송 사건이 있을 때 | F-SIM-10 2단계 |
| 응답의 `ackSeq` | 더 큰 값일 때만 `virtual_device.acked_seq`에 반영하고 그 순번까지 미전송 사건을 지움 | S1 3단계 |
| 응답의 `discardedSeqs[]` | 쓰지 않음. 버려진 사건도 `ackSeq`가 넘어가면 지움 | Rent F-RNT-16 E1 |

## 4. 보내는 이벤트

없습니다(기능명세서 0.6). 공통 `outbox_event`도 쓰지 않습니다.

rental에 보내는 사건 기록과 상태 보고는 Kafka 이벤트가 아니라 실물 단말과 같은 통로의 단말 메시지(API-RNT-11·12)입니다([3.5](#35-호출하는-상대-api)). 미전송 사건(`pending_event`)이 실물 단말의 보관함 노릇을 하고, 확인 순번을 받을 때까지 1분마다 다시 보냅니다(S1).

## 5. 받는 이벤트

payload는 보내는 서비스의 명세서가 원본입니다. simulator는 중앙 서비스지만 지역 토픽을 지자체 구분 없이 모두 받습니다. 컨슈머 그룹은 `simulator-central`입니다. 공통 `processed_event`를 쓰지 않고 업무 번호와 버전으로 중복과 순서를 가립니다(ERD 5장).

| 이벤트·원본 링크 | 발행 서비스 | 사용하는 필드 | 중복·순서 판정 | 처리 기능·누락 복구 |
|---|---|---|---|---|
| [EV-BIK-01 자전거 자산 변경](../bike/Bike_API명세서.md#ev-bik-01)<br>`{tenantId}.bike.asset-changed`, `{tenantId}.bike.asset-changed-bulk` | 지역 bike | `bikeNo`, `tenantId`, `bikeVersion`, `currentPublicKey`. `previousPublicKey`, `previousKeyExpiresAt`, `operationStatus`, `reasons`는 쓰지 않음(D-SIM-20) | `bikeNo`별 `bikeVersion`이 사본(`bike_copy.bike_version`)보다 클 때만 반영. 같거나 낮으면 버림(F-SIM-11 E2). 두 토픽의 순서가 섞여도 큰 버전만 남음 | F-SIM-11 자산 사본 반영 1~2단계. `currentPublicKey`를 Base64로 풀어 SHA-256 지문을 만들고 같은 지문의 가상 단말에 식별번호를 연결. 키가 바뀌었으면 이전 단말에서 떼고 새 단말에 연결. null이면 떼기만 함(D-SIM-19). 뗀 단말과 같은 공개키의 자전거 사본이 따로 있으면 그 자전거에 연결(D-SIM-38). 맞는 가상 단말이 없으면 사본만 남김(E1). 누락은 하루 한 번 API-BIK-16·17로 대조 |
| [EV-STN-01 대여소 변경](../station/Station_API명세서.md#ev-stn-01)<br>`{tenantId}.station.station-changed`, `{tenantId}.station.station-changed-bulk` | 지역 station | `tenantId`, `stationId`, `stationVersion`, `latitude`, `longitude`, `rackCount`, `status`, `beaconIds`. `districtCode`, `adminDongCode`는 쓰지 않음 | `stationId`별 `stationVersion`이 사본(`station_copy.station_version`)보다 클 때만 반영. 비콘 목록도 그 버전으로 통째로 바꿈 | F-SIM-11 자산 사본 반영 3~4단계. 대여소 사본을 갱신하고(`rackCount`는 `capacity`에 저장), `beaconIds`에 있는 번호는 가상 비콘을 만들거나 설치로, 그 대여소의 설치 비콘 중 목록에 없는 번호는 철거로 바꿈. 빈 배열이면 모두 철거. 누락은 하루 한 번 API-STN-15·16으로 대조 |

- 사본 대조 기록(`copy_sync`)은 이벤트와 상관없이 배포 설정의 지자체마다 만듭니다(D-SIM-45, ERD 3.12).
- 처리에 실패하면 공통 규격 4.3의 간격으로 다시 하고, 그래도 안 되면 실패 토픽으로 보냅니다. 재시도 토픽으로 옮겨 같은 파티션의 다른 지자체를 막지 않습니다(부록 B.2).
- 지자체 상태 변경(EV-TNT-02)은 받지 않습니다. simulator는 지자체 상태로 막는 일이 없고, 대여와 이용권 구매는 rental과 billing이 자기 사본으로 막습니다(공통 설계 8장).

## 6. 오류 코드 전체

단말 동작의 결과(`NO_RESPONSE`, `REJECTED`, `NOT_EXECUTED`, `NO_SESSION`, `SESSION_EXPIRED`)와 결제 결과(`DECLINED`, `CANCEL_DECLINED`, `NOT_FOUND`)는 오류 코드가 아니라 200 응답의 값입니다(1.2, 3장). 로그인하지 않았거나 세션이 끝난 요청, 역할이 맞지 않는 `/ops` 요청은 Gateway가 먼저 거절합니다.

| 코드 | HTTP | 시민·호출자 안내 | API·예외 | 재시도 |
|---|---|---|---|---|
| SIM_INVALID_REQUEST | 400 | 요청 값이 올바르지 않습니다. | 전체 API · 입력 검증 | 값을 고쳐 다시 |
| SIM_KEY_FILE_INVALID | 400 | 단말 키 파일에 틀린 행이 있어 적재하지 않았습니다. | API-SIM-01 · F-SIM-01 E1 | `details`의 행을 고쳐 파일 전체를 다시 |
| SIM_KEY_DUPLICATED | 409 | 이미 적재한 단말 키가 있어 적재하지 않았습니다. | API-SIM-01 · F-SIM-01 E2 | 겹친 행을 빼고 다시 |
| SIM_ANOMALY_TARGET_MISMATCH | 400 | 그 대상에는 쓸 수 없는 이상 재현입니다. | API-SIM-06 · F-SIM-04 E1 | 대상과 종류 확인 |
| SIM_INTERNAL_AUTH_REQUIRED | 401 | 내부 인증이 필요합니다. | API-SIM-16~19 · R-SIM-05 | 하지 않음 |
| SIM_STATION_NOT_FOUND | 404 | 대여소 사본에 없는 대여소입니다. | API-SIM-03 · F-SIM-02 E3, API-SIM-05 · F-SIM-03 E3 | 대여소 번호 확인. 방금 등록한 대여소면 사본이 온 뒤 다시 |
| SIM_DEVICE_NOT_LINKED | 404 | 그 자전거에 연결된 가상 단말이 없습니다. | API-SIM-05 · F-SIM-03 E2 | 키 적재와 자산 사본 확인 뒤 다시 |
| SIM_TARGET_NOT_FOUND | 404 | 없는 가상 단말 또는 가상 비콘입니다. | API-SIM-06 · F-SIM-04 2단계 | 대상 번호 확인 |
| SIM_DEVICE_MOVING | 409 | 이동 중인 가상 자전거입니다. 멈춘 뒤나 도착한 뒤 다시 해 주세요. | API-SIM-05 · F-SIM-03 E4 | `STOP`으로 멈춘 뒤, 또는 도착 시각 뒤 다시 |
| SIM_PAYMENT_MISMATCH | 409 | 같은 결제 번호의 처음 요청과 내용이 다릅니다. | API-SIM-16 · F-SIM-12 E3 | 하지 않음. 처음 거래 확인 |
| SIM_CANCEL_MISMATCH | 409 | 같은 환불 번호의 처음 요청과 내용이 다릅니다. | API-SIM-17 · F-SIM-12 E4 | 하지 않음. 처음 기록 확인 |

## 7. 미정

| 질문 | 영향받는 API·이벤트 | 협의 대상 | 확정 시점 |
|---|---|---|---|
| 단말 동작의 결과를 200의 `result`로 답하는 것과 `candidateId`를 불투명 문자열로 두는 것. 앱의 BLE 계층을 simulator API로 바꾼 빌드가 이 값들을 BLE 결과에 대응시키고, 1.2 표대로 rental에 전달해야 함(기능명세서 5.2) | API-SIM-12~15 | 프론트엔드 | 앱 BLE 대체 빌드 전 |
| 단말 키 파일 형식(안): `publicKey,privateKey` 두 열의 CSV, Base64 표기. 자전거 CSV의 단말 공개키 열과 같은 표기여야 지문이 맞음 | API-SIM-01 | 데이터셋을 만드는 쪽, 환우(bike·integration) | 가상 도시 데이터셋을 만들기 전 |
| 한 번에 받는 대상 수(놓기 500, 이상 재현 100), 목록 상한 200, 이동 시간 상한 하루, 서버 서명 공개키 목록 5개. 모두 (안) | API-SIM-02·03·05·06·07·08·11 | 규성 | 가상 도시 데이터셋의 크기가 정해질 때 |
| RQ-101 '모의 여부 표시'. simulator API는 모의 표시를 따로 주지 않음. 결제는 payment가 모의 거래로 표시(기능명세서 5.2) | API-SIM-16~19 | 요구사항명세서 | 요구사항명세서 갱신 때 |
