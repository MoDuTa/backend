# 자전거(Bike) 서비스 API 명세서

> **자전거·단말 등록, 정비 작업, 정비센터와 사본 대조**
>
> 외부 API 14개 · 내부 API 7개 · 발행 이벤트 4개 · 수신 이벤트 3개

- 담당 · 최환우 · 작성일 2026-12-18 · 수정일 2026-12-23 · 설계안
- 기준 · [Bike 기능명세서](Bike_기능명세서.md) 0.6·부록 B.4 · [Bike ERD](Bike_ERD.md) · [SQL](Bike_ERD.sql) · 단말 메시지 기준 [Rent API 1.3](../rental/Rent_API명세서.md#13-단말이-서명한-값) · [메시지 샘플](../rental/Rent_단말메시지_샘플.json)
- 적용 · [공통 API·DB 규격](../공통_API·DB규격.md) 1~6·8~10장, [공통 설계](../공통_설계문서.md) 6~8·10장. 경로·필드·응답 코드와 페이지 기본값은 Bike가 제공하는 API의 설계값이다.
- 경로 · Gateway가 외부 `/api`를 제거한 뒤의 경로다. 예시의 헤더는 클라이언트가 보내는 값이고 경로는 서비스 기준이다. 예시는 각각 독립된 상황이다. `/internal`은 클러스터 안에서만 호출한다.

[API 목록](#1-api-목록) · [외부 API](#2-외부-api) · [내부 API](#3-내부-api) · [보내는 이벤트](#4-보내는-이벤트) · [받는 이벤트](#5-받는-이벤트) · [오류 코드 전체](#6-오류-코드-전체) · [미정](#7-미정) · [후속 작업과 검증](#부록-후속-작업과-검증) · [단말 연동 기준](#bik-device-contract) · [단말 증명 형식](#bik-device-proof)

## 1. API 목록

번호를 누르면 해당 API의 요청·응답과 예외로 이동한다.

| 번호 | 메서드 | 경로 | 호출자 | 기능 | 멱등 키 |
| --- | --- | --- | --- | --- | --- |
| [API-BIK-01](#api-bik-01) | POST | `/admin/bike/bikes` | 지자체 MASTER·GENERAL | F-BIK-01 자전거 신규 등록<br>자전거 한 대 등록 | Idempotency-Key |
| [API-BIK-02](#api-bik-02) | GET | `/admin/bike/bikes` | 지자체 MASTER·GENERAL | F-BIK-02 자전거 조회와 기본 정보 수정<br>소속 자전거 목록과 상태별 대수 | 없음 |
| [API-BIK-03](#api-bik-03) | GET | `/admin/bike/bikes/{bikeRef}` | 지자체 MASTER·GENERAL | F-BIK-02 자전거 조회와 기본 정보 수정<br>소속 자전거 상세 | 없음 |
| [API-BIK-04](#api-bik-04) | PATCH | `/admin/bike/bikes/{bikeRef}` | 지자체 MASTER·GENERAL | F-BIK-02 자전거 조회와 기본 정보 수정<br>자전거 종류 수정 | 대상·저장값 대조 |
| [API-BIK-05](#api-bik-05) | GET | `/central/bike/bikes` | 중앙 MASTER·GENERAL | F-BIK-02 자전거 조회와 기본 정보 수정<br>중앙 관리자용 운영 상태 목록 | 없음 |
| [API-BIK-06](#api-bik-06) | GET | `/central/bike/bikes/{bikeRef}` | 중앙 MASTER·GENERAL | F-BIK-02 자전거 조회와 기본 정보 수정<br>중앙 관리자용 자전거 한 대의 운영 상태 | 없음 |
| [API-BIK-07](#api-bik-07) | POST | `/admin/bike/bikes/{bikeNo}/device-bindings` | 지자체 MASTER·GENERAL | F-BIK-03 자전거 단말 연결·교체<br>단말 연결·교체 | Idempotency-Key |
| [API-BIK-08](#api-bik-08) | GET | `/admin/bike/repair-tasks` | 지자체 MASTER·GENERAL | F-BIK-04 센터 정비 완료<br>센터별 정비 대기 작업 조회 | 없음 |
| [API-BIK-09](#api-bik-09) | POST | `/admin/bike/repair-tasks/{intakeId}/submissions` | 지자체 MASTER·GENERAL | F-BIK-04 센터 정비 완료<br>정비 결과 제출과 같은 제출의 결과 확인 | submissionId |
| [API-BIK-10](#api-bik-10) | GET | `/admin/bike/maintenance-centers` | 지자체 MASTER·GENERAL | F-BIK-05 정비센터 조회·등록·수정<br>정비센터 목록 | 없음 |
| [API-BIK-11](#api-bik-11) | POST | `/admin/bike/maintenance-centers` | 지자체 MASTER·GENERAL | F-BIK-05 정비센터 조회·등록·수정<br>정비센터 등록 | Idempotency-Key |
| [API-BIK-12](#api-bik-12) | PATCH | `/admin/bike/maintenance-centers/{centerId}` | 지자체 MASTER·GENERAL | F-BIK-05 정비센터 조회·등록·수정<br>정비센터 정보·사용 상태 수정 | 대상·저장값 대조 |
| [API-BIK-20](#api-bik-20) | POST | `/admin/bike/bikes/{bikeNo}/device-blocks` | 지자체 MASTER·GENERAL | F-BIK-03 자전거 단말 연결·교체<br>사고 단말 단독 차단 | Idempotency-Key |
| [API-BIK-21](#api-bik-21) | GET | `/admin/bike/repair-tasks/{intakeId}` | 지자체 MASTER·GENERAL | F-BIK-04 센터 정비 완료<br>입고별 정비 진행 조회 | 없음 |
| [API-BIK-13](#api-bik-13) | POST | `/internal/bike/import-jobs/{jobId}/batches` | 같은 지역 Integration | F-BIK-07 검증된 자전거 일괄 등록<br>검증한 자전거 묶음 접수 | Idempotency-Key · 작업·단계·묶음 |
| [API-BIK-14](#api-bik-14) | POST | `/internal/bike/import-jobs/{jobId}/resumptions` | 같은 지역 Integration | F-BIK-07 검증된 자전거 일괄 등록<br>미등록 행 재개 | Idempotency-Key · 작업·단계·재개 순번 |
| [API-BIK-15](#api-bik-15) | GET | `/internal/bike/import-jobs/{jobId}/results` | 같은 지역 Integration | F-BIK-07 검증된 자전거 일괄 등록<br>등록 작업 진행 상황과 행별 결과 조회 | 없음 |
| [API-BIK-16](#api-bik-16) | GET | `/internal/bike/bikes/versions` | 같은 지역 Rental·중앙 Simulator | F-BIK-08 사본 대조용 조회<br>자전거 식별번호·버전 목록 | 없음 |
| [API-BIK-17](#api-bik-17) | GET | `/internal/bike/bikes/snapshots` | 같은 지역 Rental·중앙 Simulator | F-BIK-08 사본 대조용 조회<br>지정한 자전거 사본 대조 | 없음 |
| [API-BIK-18](#api-bik-18) | GET | `/internal/bike/maintenance-centers/versions` | 같은 지역 Field Ops | F-BIK-08 사본 대조용 조회<br>정비센터 번호·버전 전체 목록 | 없음 |
| [API-BIK-19](#api-bik-19) | GET | `/internal/bike/maintenance-centers/snapshots` | 같은 지역 Field Ops | F-BIK-08 사본 대조용 조회<br>지정한 정비센터 사본 대조 | 없음 |

### 1.1 요청과 응답 공통 규칙

지역 Bike는 지정한 한 지역의 원본만 다룬다. 외부 호출은 CloudFront·내부 ALB·Spring Cloud Gateway를 지난다. Gateway는 매 요청에서 세션을 확인하고 외부 신뢰 헤더를 지운 뒤 검증한 값만 전달한다. Bike는 허용 역할과 소속·자원 소유 지역을 다시 대조한다. 중앙 관리자에게 허용한 경로는 API-BIK-05·06의 GET뿐이다. 단말 연결·교체는 정비 사유를 해제하지 않는다. 단말 보고는 Gateway의 `/device`를 통해 Rental이 받는다. [단말 연동 기준](#bik-device-contract)은 앱·Simulator·Rental 사이의 전달 규칙이다. Bike에 별도 단말 수신 API를 만들지 않는다.

| 전달 값 | Bike에서 사용하는 기준 |
| --- | --- |
| X-Tenant-ID | 대상 지역 001~999. 선행 0 유지. 경로·호출 대상·자전거 소속이 일치해야 한다. |
| X-User-ID, X-User-Role, X-User-Tenant-ID | 검증한 관리자 계정·역할·소속이다. /admin은 소속과 대상이 일치해야 한다. /central은 중앙 자격과 지정한 한 지역을 확인한다. |
| X-Session-ID, X-Session-Version, X-Session-Absolute-Expires-At | Gateway의 로그인 세션·검증 버전·절대 만료 시각이다. 일반 세션에 한해 허용한다. |
| X-Request-ID | 검증한 추적 번호를 로그·후속 호출과 오류의 requestId에 쓴다. 인증값과 멱등 키는 별도다. |
| X-Internal-Service, X-Internal-Token | Feign 호출 서비스와 배포 비밀값을 검증한다. 토큰·인증 헤더·공개키 원문은 로그나 오류에 넣지 않는다. |

단건은 `data`, 목록은 `data` 배열과 `page`를 반환한다. `page.nextCursor`가 null이면 마지막이다. 외부 목록은 같은 지역·API·검색 조건에서만 이어지는 커서를 쓴다. 첫 요청에는 커서가 없다. 검색 결과가 없어도 200과 빈 배열을 준다. 요청·응답은 UTF-8 JSON이며 본문은 `Content-Type: application/json`으로 전송한다. 요청의 필수값은 null을 허용하지 않는다. 응답의 NULL은 명시적 null 허용 여부다. HTTP별로 표에 없는 선택지는 반환하지 않는다.

`Idempotency-Key`는 요청별로 발급한다. 지역·API·검증한 호출자·키 단위로 대상과 정규화한 내용도 비교한다. 일반 멱등 키의 보관 기간은 공통 규격의 24시간(안)을 따른다. API-BIK-01·07·11·20은 동시 저장을 직렬화해 확정한 결과만 돌려준다. 공통 키의 응답 없음은 처리 중과 일시 실패를 구별할 수 없어 202로 응답하지 않는다. 응답 유실 시 같은 키·내용으로 다시 확인한다. 별도 제출 기록이 있는 정비는 API-BIK-09를 따른다. 확정 결과만 고정하며 일시 실패는 다시 판단한다. 동시 요청은 한 건만 처리한다. PATCH는 대상별로 현재 저장값을 대조하므로 같은 값에 대한 이력과 이벤트를 중복 생성하지 않는다. 정비는 제출 번호, 일괄 등록은 작업·단계별 묶음 번호 또는 재개 순번을 보존한다. 두 Pod가 같은 업무를 잡아도 같은 기록을 대조한다. 업무별 예외는 각 API에 적었다.

| 값 | 표기와 범위 |
| --- | --- |
| 업무 ID와 시각 | 일반 ID는 소문자 하이픈형 UUIDv7 36자. 대여 번호는 지자체 번호와 붙임표(예시 001-) 뒤에 UUIDv7을 붙인 40자다. 시각은 ISO 8601 한국 시간대(+09:00)다. |
| 자전거 번호 | bikeId는 내부 ID, bikeNo는 지역 번호와 6자리 일련번호를 붙인 식별번호다. 예시는 001-000123이다. 해당 지역의 일련번호(000001~999999)를 모두 쓰면 새 번호 발급을 중단한다. 기존 번호는 변경·재사용하지 않는다. |
| 숫자 | ID는 문자열이다. 버전·지정 순번·재개 순번은 DB의 bigint도 JSON 정수로 전송한다. 수량·페이지 크기·묶음 번호도 JSON 정수다. |
| 자전거 종류 | 관리자 입력은 일반·일반형 → STANDARD, 전기·전기형 → ELECTRIC이다. 앞뒤 공백만 제거한다. 검증된 Integration 자료와 조회에는 코드를 사용한다. |
| 사유 코드 | BREAKDOWN_REPORT 고장 신고, FIELD_FAULT 현장 고장, BAD_SIGNATURE 서명 불일치, COMM_FAULT 통신 이상, POST_RIDE_CHECK 종료 후 점검, UNRECOVERED 미회수 전환, LTE_FAULT LTE 이상. 마지막만 단말 확인 사유다. |
| 운영 상태 | 점검 사유가 하나라도 남으면 INSPECTION, LTE 이상만 남으면 DEVICE_CHECK, 모두 해제되면 ACTIVE다. 대여 가능 여부와 이용 상태는 Rental이 관리한다. |

**미회수 전환의 `basisId`**

EV-RNT-10이 지정한 번호를 그대로 조회·정비 제출·EV-BIK-01에 사용한다. `UNRECOVERED`일 때만 필수인 40자 이하 문자열이다. 자동 분실은 통신 이상에 해당한다. 번호의 길이로 사건 종류를 추정하지 않는다([EV-RNT-10](../rental/Rent_API명세서.md#ev-rnt-10)의 `basisId`, Rent D-RNT-154).

| 전환 사유 | 근거 번호 | 해제 기준 |
| --- | --- | --- |
| 도난 전환 | 대여 번호 | 센터 정비 또는 Rental이 같은 대여 번호로 보낸 정상 반납 정정 |
| 대여자 도난 신고 | 대여 번호 | 센터 정비 |
| 미발견 | Report 결정 이력 번호 | 센터 정비 |
| 회수 실패 신고 | Field Ops 보고 번호 | 센터 정비 |

자전거·사유·근거 번호마다 순번을 비교한다. API-BIK-09에는 API-BIK-08에서 선택한 근거 번호와 해당 근거의 반영 순번을 함께 보낸다. 정정 해제가 지정 전에 도착해도 같은 대여의 지정만 무시한다. 지정의 필수 근거 번호가 없거나 잘못된 경우 사유와 순번을 변경하지 않고 공통 수신 실패 절차를 따른다.

### 1.2 이벤트·예약 작업과 복구

| 기능 | 시작 조건과 처리 |
| --- | --- |
| F-BIK-03 자전거 단말 연결·교체 | 10분마다 만료된 직전 키를 확인해 제거하고 EV-BIK-01을 발행한다. 이미 검증을 중단한 직전 키의 재사용 보류만 풀 때는 발행하지 않는다. |
| F-BIK-04 센터 정비 완료 | E2·E3은 1초, 5초, 30초, 5분을 차례로 기다려 재시도하고 이어서 10분 간격으로 결과가 날 때까지 확인한다. 첫 요청 1시간째 미확정이면 정비 번호당 한 번만 EV-COM-01을 보낸다. 오류 유형이 바뀌어도 경과 시간을 초기화하지 않는다. |
| F-BIK-04 센터 정비 완료 | 고장 신고 사유 해제 시 EV-BIK-03을 처음 보낸 후 10분 뒤, 1시간 뒤, 이후 3일간 매일 한 번 재전달한다. 최초 제출 시각은 고정한다. |
| F-BIK-06 점검·단말 확인 사유 적용 | EV-RNT-10을 수신한다. 사유별 최근 순번과 미회수 근거별 이력을 대조한다. |
| F-BIK-07 검증된 자전거 일괄 등록 | 모든 묶음 접수 후 행별 비동기 등록을 시작한다. 실제 종료 확인 뒤 대기 행 저장은 중단하며 기존 성공과 이미 시작한 쓰기 결과는 보존한다. |
| F-BIK-08 사본 대조용 조회 | 호출자가 하루 한 번 지역별로 시각을 나눠 대조한다. Field Ops는 기존 대여소 대조에 포함한다. Rental은 거절 후 한 대 대조도 수행한다. |
| F-BIK-09 정비 작업 생성 | EV-FOP-02 입고 번호마다 작업 하나를 만든다. 운영 종료 후에는 대기 작업의 입고 번호를 증빙 참조로 기록하고 마감한다. |
| F-BIK-10 지자체 상태 변경 반영 | EV-TNT-02를 처리한다. 재시작 시 기존 사본과 차단 이력을 복원한다. 사본이 없을 때 한 번, 이후 하루 한 번 및 변경 누락 의심 시 [API-TNT-29](../tenant/Tenant_API명세서.md#api-tnt-29)로 Tenant 원본을 대조한다. 운영 중지는 등록을 막지 않는다. 실제 종료와 등록 취소 확정만 차단한다. 남은 정비 대기 작업은 증빙으로 마감하고 진행 중인 정비는 결과부터 확인한다. |

## 2. 외부 API

<a id="api-bik-01" name="api-bik-01"></a>

### 2.1 API-BIK-01 자전거 한 대 등록

- POST `/admin/bike/bikes` · F-BIK-01 자전거 신규 등록 · D-BIK-01·02·19·27·35
- 호출자 · 지자체 MASTER·GENERAL

인증한 관리자와 대상 지자체를 확인한 뒤 종류를 정규화한다. 같은 관리자가 같은 지역에서 같은 키로 보낸 요청은 성공했다면 최초 ID·식별번호와 201, 최종 거절이 남아 있으면 당시 오류를 반환한다(F-BIK-01 E1). 대여소·식별번호·공개키를 입력받지 않는다.

공통 멱등 기록이 24시간(안) 뒤 만료돼도 `bike`에 저장한 등록 관리자·요청 고유값으로 먼저 찾는다. 최초 등록 종류가 같으면 번호 재발급·Tenant 재호출·EV-BIK-01 재발행 없이 기존 결과를 반환한다. 내용이 다르면 409 `BIK_KEY_CONFLICT`로 거절한다. 예를 들어 일반형을 등록한 뒤 종류를 전기형으로 수정해도, 원래 키에 일반형을 보내면 최초 번호를 반환하고 전기형을 보내면 거절한다. 다른 한 대를 등록할 때는 새 키를 쓴다.

새 등록은 식별번호 발급 직전 Tenant에 한 번 묻는다. 유효한 예정까지 반영해 등록이 허용된 준비·활성·운영 중지만 진행한다. 저장 직전 실제 종료 차단 이력을 다시 확인하고 자산과 EV-BIK-01을 함께 저장한다. 운영 상태는 ACTIVE, Rental의 이용 상태는 미배치다. 단말 연결과 첫 거치는 별도다.

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
| --- | --- | --- | --- | --- | --- |
| header | Authorization | string | Y | 관리자 인증 | Bearer 방식의 유효한 일반 세션 |
| header | X-Tenant-ID | string | Y | 대상 지자체 | 001~999, 자기 지역과 일치 |
| header | Idempotency-Key | string | Y | 관리자 웹이 발급한 요청 고유값 | UUIDv7. 같은 작업은 그대로 재사용 |
| body | bikeType | string | Y | 자전거 종류 | 앞뒤 공백 제거 후 일반·일반형 또는 전기·전기형 |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
| --- | --- | --- | --- | --- |
| 201 | data | object | N | 요청 결과 |
| 201 | data.bikeId | string | N | 자전거 ID, UUIDv7 |
| 201 | data.bikeNo | string | N | 몸체·QR 고정 식별번호 |

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
| --- | --- | --- | --- |
| 400 | BIK_INVALID_BIKE_TYPE | 자전거 종류 누락, 공백 또는 미허용 값 | F-BIK-01 E5 |
| 409 | BIK_KEY_CONFLICT | 같은 키에 다른 대상 또는 내용 | F-BIK-01 E4 |
| 409 | BIK_REGISTRATION_BLOCKED | 등록 불허 또는 저장 직전 실제 종료 확인 | F-BIK-01 E2 |
| 503 | BIK_TENANT_UNAVAILABLE | Tenant 무응답·필수값 누락·판정 모순 또는 차단 이력 확인 실패 | F-BIK-01 E3 |
| 400 | BIK_INVALID_REQUEST | 필수값 누락, 허용하지 않은 필드·형식·범위 | F-BIK-01 입력 검증 |
| 403 | BIK_ACCESS_DENIED | 권한·소속 또는 대상 지역 불일치 | F-BIK-01 E2 |

**요청 예시**

```http
POST /admin/bike/bikes HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
Idempotency-Key: 019b38ab-3ec1-7abc-a123-000000000011
Content-Type: application/json

{
  "bikeType": "일반형"
}
```

**응답 예시**

201 · 등록 완료

```json
{
  "data": {
    "bikeId": "019b38ab-3ec1-7abc-a123-000000000001",
    "bikeNo": "001-000123"
  }
}
```

<a id="api-bik-02" name="api-bik-02"></a>

### 2.2 API-BIK-02 소속 자전거 목록과 상태별 대수

- GET `/admin/bike/bikes` · F-BIK-02 자전거 조회와 기본 정보 수정 · D-BIK-01·32·35
- 호출자 · 지자체 MASTER·GENERAL

조건을 모두 만족한 자전거를 식별번호 오름차순으로 조회한다. 조건이 없으면 소속 지역 전체다. 같은 자전거의 미회수 근거가 여러 건이어도 목록과 대수에는 한 번만 포함한다. 대수는 커서 적용 전의 같은 검색 결과에서 계산한다. 이용 상태·대여소·위치는 Rental에서 조회한다.

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
| --- | --- | --- | --- | --- | --- |
| header | Authorization | string | Y | 관리자 인증 | Bearer 방식의 유효한 일반 세션 |
| header | X-Tenant-ID | string | Y | 대상 지자체 | 001~999, 자기 지역과 일치 |
| query | operationStatus | string | N | 운영 상태 | ACTIVE, INSPECTION, DEVICE_CHECK |
| query | reasonType | string | N | 남은 사유 | 1장 사유 중 하나 |
| query | bikeNo | string | N | 식별번호 일부 | 숫자·붙임표 1~10자, 부분 일치 |
| query | bikeType | string | N | 자전거 종류 | STANDARD 또는 ELECTRIC |
| query | cursor | string | N | 다음 조회 시작점 | 첫 요청은 생략, 이후 직전 page.nextCursor |
| query | size | integer | N | 최대 응답 건수 | 1~100, 기본 20 |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
| --- | --- | --- | --- | --- |
| 200 | data | object[] | N | 조회된 자전거 |
| 200 | data[].bikeNo | string | N | 고정 식별번호 |
| 200 | data[].tenantId | string | N | 소속 지자체 번호 |
| 200 | data[].bikeType | string | N | STANDARD 또는 ELECTRIC |
| 200 | data[].operationStatus | string | N | 1장 운영 상태 |
| 200 | data[].reasons | object[] | N | 미해결 사유. 없으면 빈 배열 |
| 200 | data[].reasons[].reasonType | string | N | 1장 사유 코드 |
| 200 | data[].reasons[].basisId | string | Y | 미회수 전환만 1장의 근거 번호(40자 이하), 그 외 null |
| 200 | data[].reasons[].assignedAt | string | N | 해당 사유의 지정 시각 (KST) |
| 200 | counts | object | N | 검색 결과 전체의 상태별 대수 |
| 200 | counts.active | integer | N | 전체 조건 중 운영 대수 |
| 200 | counts.inspection | integer | N | 전체 조건 중 점검 대수 |
| 200 | counts.deviceCheck | integer | N | 전체 조건 중 단말 확인 필요 대수 |
| 200 | page | object | N | 조회 범위와 다음 위치 |
| 200 | page.nextCursor | string | Y | 다음 위치, 끝이면 null |
| 200 | page.size | integer | N | 이번 요청에 적용한 상한. 기본 20, 최대 100 |

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
| --- | --- | --- | --- |
| 400 | BIK_INVALID_CURSOR | 커서 형식·지역·조건 또는 조회 범위 불일치 | F-BIK-02 목록 조건 |
| 400 | BIK_INVALID_REQUEST | 필수값 누락, 허용하지 않은 필드·형식·범위 | F-BIK-02 입력 검증 |
| 403 | BIK_ACCESS_DENIED | 권한·소속 또는 대상 지역 불일치 | F-BIK-02 E2 |

**요청 예시**

```http
GET /admin/bike/bikes?operationStatus=INSPECTION&bikeNo=123&size=20 HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
```

**응답 예시**

```json
{
  "data": [
    {
      "bikeNo": "001-000123",
      "tenantId": "001",
      "bikeType": "STANDARD",
      "operationStatus": "INSPECTION",
      "reasons": [
        {
          "reasonType": "BREAKDOWN_REPORT",
          "basisId": null,
          "assignedAt": "2026-12-18T11:00:00+09:00"
        }
      ]
    }
  ],
  "page": {
    "nextCursor": null,
    "size": 20
  },
  "counts": {
    "active": 0,
    "inspection": 1,
    "deviceCheck": 0
  }
}
```

<a id="api-bik-03" name="api-bik-03"></a>

### 2.3 API-BIK-03 소속 자전거 상세

- GET `/admin/bike/bikes/{bikeRef}` · F-BIK-02 자전거 조회와 기본 정보 수정 · D-BIK-01·32·39
- 호출자 · 지자체 MASTER·GENERAL

미회수 전환은 근거 번호별로 지정 시각을 구분한다. 종류 변경 이력과 단말 공개키는 반환하지 않는다. 사고를 접수할 때는 blockableBindings에서 연결 번호·단말 번호·연결 시각을 확인해 단독 차단한다(API-BIK-20). 파일 최초 연결에는 단말 번호가 없을 수 있다. 이전 연결이 여러 개여도 대상 번호를 자동으로 선택하지 않는다.

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
| --- | --- | --- | --- | --- | --- |
| header | Authorization | string | Y | 관리자 인증 | Bearer 방식의 유효한 일반 세션 |
| header | X-Tenant-ID | string | Y | 대상 지자체 | 001~999, 자기 지역과 일치 |
| path | bikeRef | string | Y | 자전거 조회 키 | 자전거 ID(UUIDv7) 또는 자전거 식별번호 |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
| --- | --- | --- | --- | --- |
| 200 | data | object | N | 요청 결과 |
| 200 | data.bikeNo | string | N | 고정 식별번호 |
| 200 | data.tenantId | string | N | 소속 지자체 번호 |
| 200 | data.bikeType | string | N | STANDARD 또는 ELECTRIC |
| 200 | data.currentBindingId | string | Y | 현재 연결 번호. 미연결이면 null. 단말 일련번호와 다른 값 |
| 200 | data.blockableBindings | object[] | N | 차단 가능한 현재·유효한 직전·재사용 보류 연결. 연결 시각 내림차순, 없으면 빈 배열 |
| 200 | data.blockableBindings[].bindingId | string | N | 대상 연결 번호 UUIDv7 |
| 200 | data.blockableBindings[].deviceId | string | Y | 해당 연결의 단말 번호. 파일 최초 연결이면 null |
| 200 | data.blockableBindings[].boundAt | string | N | 연결 시각(KST) |
| 200 | data.blockableBindings[].keyState | string | N | CURRENT 현재, PREVIOUS 이전, HELD 검증 중단 후 원래 만료까지 재사용 보류 |
| 200 | data.blockableBindings[].expiresAt | string | Y | 원래 만료 시각(KST), 현재 키는 null |
| 200 | data.replaceableAt | string | Y | 일반 재교체 가능 시각(KST). 미연결·제한 없음은 null |
| 200 | data.operationStatus | string | N | 1장 운영 상태 |
| 200 | data.reasons | object[] | N | 미해결 사유. 없으면 빈 배열 |
| 200 | data.reasons[].reasonType | string | N | 1장 사유 코드 |
| 200 | data.reasons[].basisId | string | Y | 미회수 전환만 1장의 근거 번호(40자 이하), 그 외 null |
| 200 | data.reasons[].assignedAt | string | N | 해당 사유의 지정 시각 (KST) |

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
| --- | --- | --- | --- |
| 404 | BIK_NOT_FOUND | 해당 지역에 조회 가능한 대상 없음 | F-BIK-02 E2 |
| 400 | BIK_INVALID_REQUEST | 필수값 누락, 허용하지 않은 필드·형식·범위 | F-BIK-02 입력 검증 |
| 403 | BIK_ACCESS_DENIED | 권한·소속 또는 대상 지역 불일치 | F-BIK-02 E2 |

**요청 예시**

```http
GET /admin/bike/bikes/001-000123 HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
```

**응답 예시**

```json
{
  "data": {
    "bikeNo": "001-000123",
    "tenantId": "001",
    "bikeType": "STANDARD",
    "currentBindingId": "019b38ab-3ec1-7abc-a123-000000000051",
    "blockableBindings": [
      {
        "bindingId": "019b38ab-3ec1-7abc-a123-000000000051",
        "deviceId": null,
        "boundAt": "2026-12-18T09:00:00+09:00",
        "keyState": "CURRENT",
        "expiresAt": null
      }
    ],
    "replaceableAt": null,
    "operationStatus": "INSPECTION",
    "reasons": [
      {
        "reasonType": "BREAKDOWN_REPORT",
        "basisId": null,
        "assignedAt": "2026-12-18T11:00:00+09:00"
      }
    ]
  }
}
```

<a id="api-bik-04" name="api-bik-04"></a>

### 2.4 API-BIK-04 자전거 종류 수정

- PATCH `/admin/bike/bikes/{bikeRef}` · F-BIK-02 자전거 조회와 기본 정보 수정 · D-BIK-01·32·35
- 호출자 · 지자체 MASTER·GENERAL

종류만 변경할 때는 사본 버전을 올리지 않는다. API-BIK-03에서 확인한 종류를 보내고, 저장 시점에 현재 종류가 이미 요청값이면 changed=false로 응답한다. 변경이 필요하지만 조회한 종류가 달라졌다면 409로 거절한다. 정규화한 종류가 바뀔 때만 전후 값·관리자·시각·이유를 저장한다. 같으면 기존 값과 이력을 유지한다. 두 경우 모두 자전거 버전과 운영 상태를 유지하고 EV-BIK-01을 보내지 않는다. 응답 유실 시 상세를 확인해 다른 관리자의 후속 변경을 덮어쓰지 않는다.

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
| --- | --- | --- | --- | --- | --- |
| header | Authorization | string | Y | 관리자 인증 | Bearer 방식의 유효한 일반 세션 |
| header | X-Tenant-ID | string | Y | 대상 지자체 | 001~999, 자기 지역과 일치 |
| path | bikeRef | string | Y | 자전거 조회 키 | 자전거 ID(UUIDv7) 또는 자전거 식별번호 |
| body | expectedBikeType | string | Y | 조회한 종류 코드 | API-BIK-03의 STANDARD 또는 ELECTRIC |
| body | bikeType | string | Y | 새 종류 | 앞뒤 공백 제거 후 일반·일반형 또는 전기·전기형 |
| body | changeReason | string | Y | 수정 이유 | 빈 값·공백만 입력 금지, 내부 공백 허용, 변경 이력에만 저장 |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
| --- | --- | --- | --- | --- |
| 200 | data | object | N | 요청 결과 |
| 200 | data.bikeNo | string | N | 고정 식별번호 |
| 200 | data.bikeType | string | N | 저장된 종류 코드 |
| 200 | data.changed | boolean | N | 실제 변경 여부 |

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
| --- | --- | --- | --- |
| 404 | BIK_NOT_FOUND | 해당 지역에 조회 가능한 대상 없음 | F-BIK-02 E2 |
| 409 | BIK_TYPE_CONFLICT | 조회 후 종류가 달라져 요청한 변경을 적용할 수 없음 | F-BIK-02 E1 |
| 400 | BIK_INVALID_BIKE_TYPE | 자전거 종류 누락, 공백 또는 미허용 값 | F-BIK-02 E1 |
| 400 | BIK_IMMUTABLE_FIELD | 식별번호·소속·공개키·상태·사유 등 변경 시도 | F-BIK-02 E1 |
| 400 | BIK_INVALID_REQUEST | 필수값 누락, 허용하지 않은 필드·형식·범위 | F-BIK-02 입력 검증 |
| 403 | BIK_ACCESS_DENIED | 권한·소속 또는 대상 지역 불일치 | F-BIK-02 E2 |

**요청 예시**

```http
PATCH /admin/bike/bikes/001-000123 HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
Content-Type: application/json

{
  "expectedBikeType": "STANDARD",
  "bikeType": "전기",
  "changeReason": "등록 시 종류 오기 정정"
}
```

**응답 예시**

```json
{
  "data": {
    "bikeNo": "001-000123",
    "bikeType": "ELECTRIC",
    "changed": true
  }
}
```

<a id="api-bik-05" name="api-bik-05"></a>

### 2.5 API-BIK-05 중앙 관리자용 운영 상태 목록

- GET `/central/bike/bikes` · F-BIK-02 자전거 조회와 기본 정보 수정 · D-BIK-32
- 호출자 · 중앙 MASTER·GENERAL

F-BIK-02 A2와 D-GWY-18에 따라 지정 지역 한 곳에서 식별번호순으로 읽는다. 중앙 목록과 상세에는 종류·등록 정보·근거 번호·지정 시각·공개키를 담지 않는다. 종류 검색과 수정도 허용하지 않는다. [RT-GWY-53](../gateway/Gateway_API명세서.md#rt-gwy-53)은 `CENTRAL_MASTER`·`CENTRAL_GENERAL`의 GET만 허용한다. 이용 상태·위치는 웹이 [API-RNT-15 자전거 목록](../rental/Rent_API명세서.md#api-rnt-15)에서 따로 받는다. 두 목록은 조건·커서가 서로 다르다. 같은 `X-Tenant-ID`와 `bikeNo`가 모두 일치할 때만 연결하며, 반대편 목록에 없는 항목은 정상 운영으로 추정하지 않는다.

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
| --- | --- | --- | --- | --- | --- |
| header | Authorization | string | Y | 관리자 인증 | Bearer 방식의 유효한 일반 세션 |
| header | X-Tenant-ID | string | Y | 대상 지자체 | 001~999, 한 지역만 지정 |
| query | operationStatus | string | N | 운영 상태 | ACTIVE, INSPECTION, DEVICE_CHECK |
| query | reasonType | string | N | 남은 사유 | 1장 사유 중 하나 |
| query | bikeNo | string | N | 식별번호 일부 | 숫자·붙임표 1~10자, 부분 일치 |
| query | cursor | string | N | 다음 조회 시작점 | 첫 요청은 생략, 이후 직전 page.nextCursor |
| query | size | integer | N | 최대 응답 건수 | 1~100, 기본 20 |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
| --- | --- | --- | --- | --- |
| 200 | data | object[] | N | 식별번호별 상태와 사유 |
| 200 | data[].bikeNo | string | N | 목록과 상세를 연결하는 고정 식별번호 |
| 200 | data[].operationStatus | string | N | 운영 상태 |
| 200 | data[].reasons | string[] | N | 남은 사유 코드만 중복 없이 반환, 없으면 빈 배열 |
| 200 | page | object | N | 조회 범위와 다음 위치 |
| 200 | page.nextCursor | string | Y | 다음 위치, 끝이면 null |
| 200 | page.size | integer | N | 이번 요청에 적용한 상한. 기본 20, 최대 100 |

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
| --- | --- | --- | --- |
| 400 | BIK_INVALID_CURSOR | 커서 형식·지역·조건 또는 조회 범위 불일치 | F-BIK-02 목록 조건 |
| 400 | BIK_INVALID_REQUEST | 필수값 누락, 허용하지 않은 필드·형식·범위 | F-BIK-02 입력 검증 |
| 403 | BIK_ACCESS_DENIED | 권한·소속 또는 대상 지역 불일치 | F-BIK-02 E2 |

**요청 예시**

```http
GET /central/bike/bikes?reasonType=BREAKDOWN_REPORT HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
```

**응답 예시**

```json
{
  "data": [
    {
      "bikeNo": "001-000123",
      "operationStatus": "INSPECTION",
      "reasons": [
        "BREAKDOWN_REPORT"
      ]
    }
  ],
  "page": {
    "nextCursor": null,
    "size": 20
  }
}
```

<a id="api-bik-06" name="api-bik-06"></a>

### 2.6 API-BIK-06 중앙 관리자용 자전거 한 대의 운영 상태

- GET `/central/bike/bikes/{bikeRef}` · F-BIK-02 자전거 조회와 기본 정보 수정 · D-BIK-32
- 호출자 · 중앙 MASTER·GENERAL

대상 지역 소속을 확인한 뒤 운영 상태와 사유만 제공한다(F-BIK-02 A2). 조회한 자전거를 식별하는 번호 외의 등록 정보는 제외한다. 예를 들어 Rental의 목록에서 한 대를 열 때 해당 `bikeNo`를 `bikeRef`로 사용한다. 두 목록의 페이지를 맞추기 위해 전체를 재조회하지 않는다.

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
| --- | --- | --- | --- | --- | --- |
| header | Authorization | string | Y | 관리자 인증 | Bearer 방식의 유효한 일반 세션 |
| header | X-Tenant-ID | string | Y | 대상 지자체 | 001~999, 한 지역만 지정 |
| path | bikeRef | string | Y | 자전거 조회 키 | 자전거 ID(UUIDv7) 또는 자전거 식별번호 |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
| --- | --- | --- | --- | --- |
| 200 | data | object | N | 요청 결과 |
| 200 | data.bikeNo | string | N | 목록과 상세를 연결하는 고정 식별번호 |
| 200 | data.operationStatus | string | N | 운영 상태 |
| 200 | data.reasons | string[] | N | 남은 사유 코드만 중복 없이 반환, 없으면 빈 배열 |

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
| --- | --- | --- | --- |
| 404 | BIK_NOT_FOUND | 해당 지역에 조회 가능한 대상 없음 | F-BIK-02 E2 |
| 400 | BIK_INVALID_REQUEST | 필수값 누락, 허용하지 않은 필드·형식·범위 | F-BIK-02 입력 검증 |
| 403 | BIK_ACCESS_DENIED | 권한·소속 또는 대상 지역 불일치 | F-BIK-02 E2 |

**요청 예시**

```http
GET /central/bike/bikes/001-000123 HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
```

**응답 예시**

```json
{
  "data": {
    "bikeNo": "001-000123",
    "operationStatus": "INSPECTION",
    "reasons": [
      "BREAKDOWN_REPORT"
    ]
  }
}
```

<a id="api-bik-07" name="api-bik-07"></a>

### 2.7 API-BIK-07 단말 연결·교체

- POST `/admin/bike/bikes/{bikeNo}/device-bindings` · F-BIK-03 자전거 단말 연결·교체 · D-BIK-02·05·11·19·25
- 호출자 · 지자체 MASTER·GENERAL

소속 자전거 상세(API-BIK-03)에서 currentBindingId가 null이면 최초 연결, 값이 있으면 교체를 안내한다. 일반 교체는 replaceableAt부터 허용하고 분실·탈취 교체는 별도로 구분한다. 200은 ‘연결 저장 완료’로만 표시한다. Bike가 발행을 마친 뒤 가동하므로 화면에서는 가동·대여 가능으로 단정하지 않는다. 응답이 끊기면 새 키를 만들지 않고 같은 요청으로 확인한다. 사고 접수 시 교체품이 없거나 설정에 실패하면 새 요청 키로 API-BIK-20을 호출해 먼저 차단한다. 단독 차단 후 다른 키로 재연결할 때는 최신 상세에서 현재 연결이 없는 것을 확인하고 INITIAL로 새 요청을 보낸다.

같은 지역·관리자·API·요청 키에서 자전거, 조회한 연결 번호, 단말, 공개키, 변경 구분과 교체 사유를 비교한다. 최초 확정 결과는 그대로 돌려준다. 처리 중인 요청에 새 연결을 만들지 않는다. 관리자가 단말에 해당 식별번호를 설정하고 웹이 설정 성공 여부를 전달한다. 설정 실패는 일시 결과로 두고 같은 업무 내용으로 다시 확인한다. 설정 성공 여부는 매번 다시 확인하므로 멱등 비교에서 제외한다.

직접 연결·교체에는 deviceId가 필수다. Bike는 검증한 X-User-ID를 연결 관리자(bound_by)로 저장한다. 본문에서 관리자 번호를 받지 않는다. 저장 직전에 기존 연결과 새 공개키의 지문을 다시 확인한다. 같은 지역의 다른 자전거에서 사용 중인 단말이나 현재·직전 키를 중복 연결할 수 없다.

일반 교체는 저장 시각부터 직전 키를 24시간 허용하고 만료 시각부터 재교체할 수 있다. LOST·STOLEN은 저장 즉시 기존 현재 키와 유효한 직전 키의 검증을 중단하고 시각·사유를 각 연결에 기록한다. 사고 단말의 키는 단말 번호·자전거를 바꿔도 같은 지역에서 영구 차단한다. 함께 제외한 직전 키는 별도 사고가 없을 때만 원래 만료 시각부터 재사용할 수 있다. 새 단말의 키는 기존 두 키와 달라야 한다.

연결·결과·EV-BIK-01을 함께 저장한다. 200은 저장 결과이며, 기존 요청을 다시 보내도 최초 응답을 반환한다. 발행이 끝나기 전에는 새 단말을 가동하지 않는다. 발행 실패 시 저장한 이벤트만 다시 보내며 연결·만료 시각을 바꾸지 않는다(F-BIK-03 E3). Rental 수신 확인을 기다리지 않는다.

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
| --- | --- | --- | --- | --- | --- |
| header | Authorization | string | Y | 관리자 인증 | Bearer 방식의 유효한 일반 세션 |
| header | X-Tenant-ID | string | Y | 대상 지자체 | 001~999, 자기 지역과 일치 |
| path | bikeNo | string | Y | 자전거 식별번호 | 대상 지역의 3자리-6자리 |
| header | Idempotency-Key | string | Y | 관리자 웹이 발급한 요청 고유값 | UUIDv7. 같은 작업은 그대로 재사용 |
| body | expectedBindingId | string | 조건부 | 직전에 조회한 연결 번호 | INITIAL은 생략하고 현재 연결 없음 확인. 교체는 API-BIK-03의 currentBindingId 필수, 저장 직전 불일치는 409 |
| body | deviceId | string | Y | 단말 번호 | 외부 번호 1~40자, 공백 금지 |
| body | devicePublicKey | string | Y | 새 단말 공개키 | 32바이트, Base64 44자 |
| body | changeKind | string | Y | 연결·교체 구분 | INITIAL 최초, REPLACE 일반, LOST 분실, STOLEN 탈취 |
| body | changeReason | string | 조건부 | 교체 사유 | 교체 시 빈 값·공백만 입력 금지, 내부 공백 허용, 최초에는 생략 |
| body | configured | boolean | Y | 이번 단말 설정 성공 여부 | true일 때만 연결 저장 |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
| --- | --- | --- | --- | --- |
| 200 | data | object | N | 요청 결과 |
| 200 | data.status | string | N | SAVED 연결 저장 완료 |
| 200 | data.bikeNo | string | N | 설정한 식별번호 |
| 200 | data.previousKeyExpiresAt | string | Y | 직전 키의 고정 만료 시각, 없으면 null |
| 200 | data.replaceableAt | string | Y | 일반 재교체 가능 시각, 즉시 가능하면 null |

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
| --- | --- | --- | --- |
| 404 | BIK_NOT_FOUND | 해당 지역에 조회 가능한 대상 없음 | F-BIK-03 E1 |
| 409 | BIK_BINDING_CONFLICT | 단말·키 중복, 재사용 보류, 등록 불일치 또는 동시 교체 | F-BIK-03 E1 |
| 409 | BIK_KEY_REVOKED | 분실·탈취로 영구 차단한 공개키를 연결하려고 함 | F-BIK-03 E1 |
| 409 | BIK_SETUP_FAILED | 단말에 식별번호 설정 실패, 새 연결 저장 안 함. 사고 시 API-BIK-20 별도 호출 | F-BIK-03 E2 |
| 409 | BIK_PREVIOUS_KEY_ACTIVE | 일반 교체 시 직전 키가 여전히 유효함. message에 만료 시각(KST) 명시 | F-BIK-03 E4 |
| 409 | BIK_KEY_CONFLICT | 같은 키에 다른 대상 또는 내용 | F-BIK-03 E5 |
| 400 | BIK_INVALID_REQUEST | 필수값 누락, 허용하지 않은 필드·형식·범위 | F-BIK-03 입력 검증 |
| 403 | BIK_ACCESS_DENIED | 권한·소속 또는 대상 지역 불일치 | F-BIK-03 사전 조건 |

**요청 예시**

```http
POST /admin/bike/bikes/001-000123/device-bindings HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
Idempotency-Key: 019b38ab-3ec1-7abc-a123-000000000012
Content-Type: application/json

{
  "expectedBindingId": "019b38ab-3ec1-7abc-a123-000000000051",
  "deviceId": "D-00017",
  "devicePublicKey": "11qYAYKxCrfVS/7TyWQHOg7hcvPapiMlrwIaaPcHURo=",
  "changeKind": "REPLACE",
  "changeReason": "잠금장치 교체",
  "configured": true
}
```

**응답 예시**

```json
{
  "data": {
    "status": "SAVED",
    "bikeNo": "001-000123",
    "previousKeyExpiresAt": "2026-12-19T14:00:00+09:00",
    "replaceableAt": "2026-12-19T14:00:00+09:00"
  }
}
```

<a id="api-bik-08" name="api-bik-08"></a>

### 2.8 API-BIK-08 센터별 정비 대기 작업 조회

- GET `/admin/bike/repair-tasks` · F-BIK-04 센터 정비 완료 · D-BIK-22·29·33·38
- 호출자 · 지자체 MASTER·GENERAL

센터별 READY 작업을 입고 시각, 동률이면 입고 번호 오름차순으로 준다. 증빙 마감 건은 제외한다. 센터 사용 중지 후에도 기존 작업은 조회·완료할 수 있다. 같은 자전거와 센터라도 입고마다 별도 작업이다. LTE 이상은 제출 대상에서 제외한다. 입고 건을 열면 주소에 해당 입고 번호를 유지한다. 처음 열거나 다시 들어갈 때 [API-BIK-21](#api-bik-21)로 거절 사유와 제출 가능 여부를 확인한다. 목록에 있다는 이유만으로 제출 버튼을 켜지 않는다.

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
| --- | --- | --- | --- | --- | --- |
| header | Authorization | string | Y | 관리자 인증 | Bearer 방식의 유효한 일반 세션 |
| header | X-Tenant-ID | string | Y | 대상 지자체 | 001~999, 자기 지역과 일치 |
| query | centerId | string | Y | 정비센터 번호 | 소속 지역 UUIDv7 |
| query | cursor | string | N | 다음 조회 시작점 | 첫 요청은 생략, 이후 직전 page.nextCursor |
| query | size | integer | N | 최대 응답 건수 | 1~100, 기본 20 |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
| --- | --- | --- | --- | --- |
| 200 | data | object[] | N | 대기 작업 목록 |
| 200 | data[].intakeId | string | N | 입고 번호 겸 작업 키, UUIDv7 |
| 200 | data[].centerId | string | N | 입고한 센터 번호 |
| 200 | data[].bikeNo | string | N | 정비 대상 식별번호 |
| 200 | data[].receivedAt | string | N | Field Ops 입고 시각 (KST) |
| 200 | data[].inspectionReasons | object[] | N | 미해결 사유. 없으면 빈 배열 |
| 200 | data[].inspectionReasons[].reasonType | string | N | 1장 사유 코드 |
| 200 | data[].inspectionReasons[].basisId | string | Y | 미회수 전환만 1장의 근거 번호(40자 이하), 그 외 null |
| 200 | data[].inspectionReasons[].assignedAt | string | N | 해당 사유의 지정 시각 (KST) |
| 200 | data[].inspectionReasons[].appliedSeq | integer | N | 사유·근거별 반영 순번, 양의 정수 |
| 200 | page | object | N | 조회 범위와 다음 위치 |
| 200 | page.nextCursor | string | Y | 다음 위치, 끝이면 null |
| 200 | page.size | integer | N | 이번 요청에 적용한 상한. 기본 20, 최대 100 |

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
| --- | --- | --- | --- |
| 404 | BIK_NOT_FOUND | 해당 지역에 조회 가능한 대상 없음 | F-BIK-04 사전 조건 |
| 400 | BIK_INVALID_CURSOR | 커서 형식·지역·조건 또는 조회 범위 불일치 | F-BIK-04 1단계 |
| 400 | BIK_INVALID_REQUEST | 필수값 누락, 허용하지 않은 필드·형식·범위 | F-BIK-04 입력 검증 |
| 403 | BIK_ACCESS_DENIED | 권한·소속 또는 대상 지역 불일치 | F-BIK-04 사전 조건 |

**요청 예시**

```http
GET /admin/bike/repair-tasks?centerId=019b38ab-3ec1-7abc-a123-000000000051 HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
```

**응답 예시**

```json
{
  "data": [
    {
      "intakeId": "019b38ab-3ec1-7abc-a123-000000000061",
      "centerId": "019b38ab-3ec1-7abc-a123-000000000051",
      "bikeNo": "001-000123",
      "receivedAt": "2026-12-18T12:00:00+09:00",
      "inspectionReasons": [
        {
          "reasonType": "BREAKDOWN_REPORT",
          "basisId": null,
          "assignedAt": "2026-12-18T11:00:00+09:00",
          "appliedSeq": 3
        },
        {
          "reasonType": "UNRECOVERED",
          "basisId": "001-019b38ab-3ec1-7abc-a123-000000000031",
          "assignedAt": "2026-12-18T10:00:00+09:00",
          "appliedSeq": 1
        }
      ]
    }
  ],
  "page": {
    "nextCursor": null,
    "size": 20
  }
}
```

<a id="api-bik-09" name="api-bik-09"></a>

### 2.9 API-BIK-09 정비 결과 제출과 같은 제출의 결과 확인

- POST `/admin/bike/repair-tasks/{intakeId}/submissions` · F-BIK-04 센터 정비 완료 · D-BIK-03·04·08·12·19·22·25·33·34·38·40·43
- 호출자 · 지자체 MASTER·GENERAL

웹은 제출 직전에 submissionId와 요청 본문을 고정한다. 202·409를 받거나 응답을 잃으면 먼저 입고 번호로 API-BIK-21을 조회한다. repairNo를 넣어 새 요청을 만들지 않는다. 화면이 확인 중인 동안 중복 제출을 막는다. Bike는 웹이 만든 제출 번호로 먼저 대조한다. 같은 지역과 제출 번호에서 입고·자전거·센터·정비 결과·선택 사유·근거별 순번·직전 거절 확인 번호가 같으면 사유의 나열 순서를 무시하고 최초 제출의 진행 상태 또는 확정 결과를 반환한다. 이후 작업이 끝나도 과거 결과를 바꾸지 않는다. 재전송 자체로 해제·발급·Rental 호출·이벤트를 반복하지 않는다(F-BIK-04 A1). 조회만으로 새 제출을 만들지 않는다. 최초 응답 확인이 필요하고 원문을 보유한 경우에만 같은 번호로 재전송한다.

새 제출은 작업을 잠근 뒤 같은 제출 번호를 다시 확인하고 [입고별 진행 조회](#api-bik-21)와 같은 기준으로 검사한다. 직전 제출이 E7로 거절됐으면 사유별 조치를 확인한 관리자가 보낸 `reviewedSubmissionId`가 같은 작업의 직전 거절 제출 번호와 일치해야 한다. 누락·불일치하거나 다른 경우에 이 값을 붙이면 409 `BIK_SUBMISSION_CONFLICT`로 거절한다. 먼저 접수한 제출을 바꾸거나 Rental을 호출하지 않는다. 선택한 사유나 순번이 잘못되면 접수 전 409 `BIK_INVALID_SELECTION`으로 거절한다(E6). 제출·선택 행을 만들지 않으며 `latestSubmissionId`와 E7 확인 대상도 바꾸지 않는다. 웹은 작업과 사유를 새로 읽고, 잘못된 선택을 고친 뒤 새 제출 번호로 보낸다. 지정 이력은 유효해도 순번이 더 커졌거나 처리 도중 정정된 근거는 해제하지 않는다. 현재 선택 순번과 일치하는 점검 사유만 해제 대상으로 정한다. 다른 점검이 남으면 부분 해결하고 최초 판정 때라면 정비 번호를 발급하지 않는다(A2).

모든 점검을 해제할 수 있을 때 최초 자전거 버전·정비 번호·최초 요청 시각을 저장하고 Rental에 미배치 전환을 요청한다. 해당 정비 번호의 성공이 확인되면 실제 해제 시점에도 순번이 일치하는 대상만 푼다. 새 사유는 남겨도 작업은 완료다. 실제 변경 시 EV-BIK-01, 고장 신고 사유를 실제로 풀었으면 EV-BIK-03도 보낸다.

Rental에 전송할 제출은 정비 번호·최초 자전거 버전·최초 요청 시각·다음 재시도 시각과 처리 중 상태를 함께 저장한 뒤 호출한다. 응답이 확정되기 전에 작업 서버가 재시작하면 예약된 시각에 같은 정비 번호로 결과를 확인한다. 최종 결과를 저장하면서 재시도 예약을 지운다.

Rental이 이용 상태 불일치를 확정하면 기존 사유와 상태를 유지한다. 접수된 제출의 최종 거절은 당시 상태를 확인할 수 있도록 200과 REJECTED로 반환한다. 부분 해결·거절이면 작업을 대기로 돌린다. E7은 관리자 확인을 거치며 자동으로 새 제출을 만들지 않는다. 실제 운영 종료가 확인된 경우 증빙으로 마감한다. 대기 중인 호출의 복구는 1장 기준을 따른다.

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
| --- | --- | --- | --- | --- | --- |
| header | Authorization | string | Y | 관리자 인증 | Bearer 방식의 유효한 일반 세션 |
| header | X-Tenant-ID | string | Y | 대상 지자체 | 001~999, 자기 지역과 일치 |
| path | intakeId | string | Y | 정비 작업 입고 번호 | UUIDv7 |
| body | submissionId | string | Y | 정비 제출 번호 | 관리자 웹 생성 UUIDv7, 재전송 때 고정 |
| body | reviewedSubmissionId | string | 조건부 | 조치를 확인한 직전 거절 제출 번호 | E7 뒤 새 제출에만 필수. API-BIK-21의 latestSubmissionId(UUIDv7). 그 외 생략. 같은 제출의 재전송은 최초 값 유지 |
| body | bikeNo | string | Y | 실제 정비한 자전거 | 작업의 식별번호와 일치 |
| body | centerId | string | Y | 실제 정비한 센터 | 작업의 센터 UUIDv7과 일치 |
| body | repairNote | string | Y | 실제 정비 결과 | 빈 값·공백만 입력 금지, 내부 공백 허용 |
| body | resolvedReasons | object[] | 조건부 | 해결한 점검 사유 | 점검 사유가 있으면 1건 이상, 없으면 생략 또는 빈 배열. 같은 사유·근거 중복 금지 |
| body | resolvedReasons[].reasonType | string | Y | 선택한 사유 | LTE_FAULT 제외, 목록에서 선택 |
| body | resolvedReasons[].basisId | string | 조건부 | 미회수 전환 근거 번호 | UNRECOVERED는 조회한 근거 번호(40자 이하) 그대로 필수, 그 외 생략 또는 null |
| body | resolvedReasons[].appliedSeq | integer | Y | 조회한 지정 순번 | 근거별 양의 정수 |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
| --- | --- | --- | --- | --- |
| 200·202 | data | object | N | 요청 결과 |
| 200·202 | data.submissionId | string | N | 처음 받은 제출 번호 |
| 200 | data.repairNo | string | Y | 지역 번호-일련번호. 최초 부분 해결처럼 발급 전에 종결된 경우만 null |
| 202 | data.repairNo | string | N | 미확정 제출을 다시 확인할 때 사용하는 최초 정비 번호 |
| 200 | data.status | string | N | COMPLETED 완료, PARTIAL 부분 해결, REJECTED 거절 |
| 202 | data.status | string | N | PROCESSING 처리 중, VERIFYING 결과 확인 대기 |
| 202 | data.retryReason | string | Y | NO_REPLY 응답 유실·일시 오류·동시 요청 충돌(CONFLICT), KEY_PENDING 키 미반영, LIMIT_PENDING 제한 미반영. 첫 처리 중은 null |
| 200 | data.resolvedAt | string | N | 최초 결과 확정 시각 (KST) |
| 200 | data.operationStatus | string | N | 결과 확정 당시 운영 상태 |
| 200 | data.remainingReasons | object[] | N | 미해결 사유. 없으면 빈 배열 |
| 200 | data.remainingReasons[].reasonType | string | N | 1장 사유 코드 |
| 200 | data.remainingReasons[].basisId | string | Y | 미회수 전환만 1장의 근거 번호(40자 이하), 그 외 null |
| 200 | data.remainingReasons[].assignedAt | string | N | 해당 사유의 지정 시각 (KST) |
| 200 | data.remainingReasons[].appliedSeq | integer | N | 사유·근거별 반영 순번, 양의 정수 |
| 200 | data.rejectionReason | string | Y | REJECTED일 때 NOT_IN_MAINTENANCE 정비 중 아님, BIKE_NOT_REGISTERED Rental 사본에 없는 자전거, RENTAL_REQUEST_ERROR Rental의 400·409 거절. 나머지 null |

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
| --- | --- | --- | --- |
| 404 | BIK_NOT_FOUND | 해당 지역에 조회 가능한 대상 없음 | F-BIK-04 사전 조건 |
| 409 | BIK_TASK_MISMATCH | 작업의 자전거·센터와 제출 불일치 | F-BIK-04 E1 |
| 409 | BIK_SUBMISSION_CONFLICT | 같은 제출 번호에 내용 변경 또는 새 제출 불가, E7 확인 번호 누락·불일치·불필요한 값 | F-BIK-04 E5 |
| 409 | BIK_INVALID_SELECTION | 순번 누락·미래 순번·지정 이력 없음·해제된 사유·LTE 이상 등 선택 오류 | F-BIK-04 E6 |
| 400 | BIK_INVALID_REQUEST | 필수값 누락, 허용하지 않은 필드·형식·범위 | F-BIK-04 입력 검증 |
| 403 | BIK_ACCESS_DENIED | 권한·소속 또는 대상 지역 불일치 | F-BIK-04 사전 조건 |

**요청 예시**

```http
POST /admin/bike/repair-tasks/019b38ab-3ec1-7abc-a123-000000000061/submissions HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
Content-Type: application/json

{
  "submissionId": "019b38ab-3ec1-7abc-a123-000000000062",
  "bikeNo": "001-000123",
  "centerId": "019b38ab-3ec1-7abc-a123-000000000051",
  "repairNote": "브레이크 패드 교체",
  "resolvedReasons": [
    {
      "reasonType": "BREAKDOWN_REPORT",
      "appliedSeq": 3
    }
  ]
}
```

**응답 예시**

```json
{
  "data": {
    "submissionId": "019b38ab-3ec1-7abc-a123-000000000062",
    "repairNo": null,
    "status": "PARTIAL",
    "resolvedAt": "2026-12-18T14:00:00+09:00",
    "operationStatus": "INSPECTION",
    "remainingReasons": [
      {
        "reasonType": "UNRECOVERED",
        "basisId": "001-019b38ab-3ec1-7abc-a123-000000000031",
        "assignedAt": "2026-12-18T10:00:00+09:00",
        "appliedSeq": 1
      }
    ],
    "rejectionReason": null
  }
}
```

<a id="api-bik-10" name="api-bik-10"></a>

### 2.10 API-BIK-10 정비센터 목록

- GET `/admin/bike/maintenance-centers` · F-BIK-05 정비센터 조회·등록·수정 · D-BIK-06·30
- 호출자 · 지자체 MASTER·GENERAL

사용 상태를 생략하면 중지된 센터도 포함한다. 이름순, 동률이면 센터 번호순으로 조회한다.

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
| --- | --- | --- | --- | --- | --- |
| header | Authorization | string | Y | 관리자 인증 | Bearer 방식의 유효한 일반 세션 |
| header | X-Tenant-ID | string | Y | 대상 지자체 | 001~999, 자기 지역과 일치 |
| query | useStatus | string | N | 센터 사용 상태 | ENABLED 또는 DISABLED |
| query | cursor | string | N | 다음 조회 시작점 | 첫 요청은 생략, 이후 직전 page.nextCursor |
| query | size | integer | N | 최대 응답 건수 | 1~100, 기본 20 |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
| --- | --- | --- | --- | --- |
| 200 | data | object[] | N | 소속 정비센터 |
| 200 | data[].centerId | string | N | 정비센터 번호 UUIDv7 |
| 200 | data[].tenantId | string | N | 소속 지자체 번호 |
| 200 | data[].centerName | string | N | 정비센터 이름 |
| 200 | data[].address | string | N | 소재지 주소 |
| 200 | data[].latitude | number | N | 위도, −90~90도, 소수 7자리 이내 |
| 200 | data[].longitude | number | N | 경도, −180~180도, 소수 7자리 이내 |
| 200 | data[].useStatus | string | N | ENABLED 사용, DISABLED 사용 중지 |
| 200 | data[].centerVersion | integer | N | 센터별 버전, 1부터 증가하는 정수 |
| 200 | page | object | N | 조회 범위와 다음 위치 |
| 200 | page.nextCursor | string | Y | 다음 위치, 끝이면 null |
| 200 | page.size | integer | N | 이번 요청에 적용한 상한. 기본 20, 최대 100 |

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
| --- | --- | --- | --- |
| 400 | BIK_INVALID_CURSOR | 커서 형식·지역·조건 또는 조회 범위 불일치 | F-BIK-05 A2 |
| 400 | BIK_INVALID_REQUEST | 필수값 누락, 허용하지 않은 필드·형식·범위 | F-BIK-05 입력 검증 |
| 403 | BIK_ACCESS_DENIED | 권한·소속 또는 대상 지역 불일치 | F-BIK-05 사전 조건 |

**요청 예시**

```http
GET /admin/bike/maintenance-centers?useStatus=ENABLED HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
```

**응답 예시**

```json
{
  "data": [
    {
      "centerId": "019b38ab-3ec1-7abc-a123-000000000051",
      "tenantId": "001",
      "centerName": "강변정비센터",
      "address": "가람시 강변로 12",
      "latitude": 37.53125,
      "longitude": 127.02045,
      "useStatus": "ENABLED",
      "centerVersion": 1
    }
  ],
  "page": {
    "nextCursor": null,
    "size": 20
  }
}
```

<a id="api-bik-11" name="api-bik-11"></a>

### 2.11 API-BIK-11 정비센터 등록

- POST `/admin/bike/maintenance-centers` · F-BIK-05 정비센터 조회·등록·수정 · D-BIK-06·20·30·41
- 호출자 · 지자체 MASTER·GENERAL

등록 시 센터 번호를 새로 발급하고 ENABLED, 버전 1로 저장한다. 같은 관리자·등록 키에 해당하는 센터를 최초 변경 이력에서 먼저 찾는다. 공통 멱등 키가 만료되거나 이후 센터를 수정해도 최초 내용과 같으면 원래 201 응답을 버전 1로 복원한다. 내용이 다르면 409다. 같은 명칭이어도 다른 요청 키라면 별도 센터로 등록할 수 있다.

비교할 때 지역·API와 앞뒤 공백을 제거한 이름·주소, 소수 7자리로 맞춘 위도·경도를 정해진 순서의 UTF-8 JSON 배열로 만든다. 각 좌표는 소수 7자리 문자열로 적고 음의 0은 0으로 맞춘다. SHA-256 비교값과 최초 저장 내용을 모두 대조한다. 동시에 같은 키가 오면 같은 지역의 센터·버전 1 이력·EV-BIK-02를 한 트랜잭션에서 한 번만 기록한다. 응답 유실 시 새 키를 발급하지 않는다.

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
| --- | --- | --- | --- | --- | --- |
| header | Authorization | string | Y | 관리자 인증 | Bearer 방식의 유효한 일반 세션 |
| header | X-Tenant-ID | string | Y | 대상 지자체 | 001~999, 자기 지역과 일치 |
| header | Idempotency-Key | string | Y | 관리자 웹이 발급한 요청 고유값 | UUIDv7. 같은 작업은 그대로 재사용 |
| body | centerName | string | Y | 정비센터 이름 | 빈 값·공백만 입력 금지, 내부 공백 허용 |
| body | address | string | Y | 소재지 주소 | 빈 값·공백만 입력 금지, 내부 공백 허용 |
| body | latitude | number | Y | 위도 | 위도, −90~90도, 소수 7자리 이내 |
| body | longitude | number | Y | 경도 | 경도, −180~180도, 소수 7자리 이내 |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
| --- | --- | --- | --- | --- |
| 201 | data | object | N | 요청 결과 |
| 201 | data.centerId | string | N | 정비센터 번호 UUIDv7 |
| 201 | data.tenantId | string | N | 소속 지자체 번호 |
| 201 | data.centerName | string | N | 정비센터 이름 |
| 201 | data.address | string | N | 소재지 주소 |
| 201 | data.latitude | number | N | 위도, −90~90도, 소수 7자리 이내 |
| 201 | data.longitude | number | N | 경도, −180~180도, 소수 7자리 이내 |
| 201 | data.useStatus | string | N | ENABLED 사용, DISABLED 사용 중지 |
| 201 | data.centerVersion | integer | N | 센터별 버전, 1부터 증가하는 정수 |

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
| --- | --- | --- | --- |
| 409 | BIK_KEY_CONFLICT | 같은 키에 다른 대상 또는 내용 | F-BIK-05 E1 |
| 400 | BIK_INVALID_REQUEST | 필수값 누락, 허용하지 않은 필드·형식·범위 | F-BIK-05 입력 검증 |
| 403 | BIK_ACCESS_DENIED | 권한·소속 또는 대상 지역 불일치 | F-BIK-05 E1 |

**요청 예시**

```http
POST /admin/bike/maintenance-centers HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
Idempotency-Key: 019b38ab-3ec1-7abc-a123-000000000054
Content-Type: application/json

{
  "centerName": "강변정비센터",
  "address": "가람시 강변로 12",
  "latitude": 37.53125,
  "longitude": 127.02045
}
```

**응답 예시**

```json
{
  "data": {
    "centerId": "019b38ab-3ec1-7abc-a123-000000000051",
    "tenantId": "001",
    "centerName": "강변정비센터",
    "address": "가람시 강변로 12",
    "latitude": 37.53125,
    "longitude": 127.02045,
    "useStatus": "ENABLED",
    "centerVersion": 1
  }
}
```

<a id="api-bik-12" name="api-bik-12"></a>

### 2.12 API-BIK-12 정비센터 정보·사용 상태 수정

- PATCH `/admin/bike/maintenance-centers/{centerId}` · F-BIK-05 정비센터 조회·등록·수정 · D-BIK-06·20·30
- 호출자 · 지자체 MASTER·GENERAL

경로로 센터를 고른다. 잠금 후 조회 버전을 먼저 대조한다. 버전이 다르면 최신 목록을 다시 읽고 입력값과 비교한다. 자동으로 덮어쓰지 않는다. 본문에서 다른 센터를 지정하면 요청이 충돌한 것으로 처리한다. 수정 이유와 함께 한 항목 이상 보내고 누락한 항목은 유지한다. 여러 값이 바뀌어도 버전을 한 번만 올리고 EV-BIK-02를 한 번 기록한다. 모두 같으면 현재 값을 반환하고 변경 이력·이벤트를 만들지 않는다. 무응답이면 현재 센터 정보를 먼저 확인한다.

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
| --- | --- | --- | --- | --- | --- |
| header | Authorization | string | Y | 관리자 인증 | Bearer 방식의 유효한 일반 세션 |
| header | X-Tenant-ID | string | Y | 대상 지자체 | 001~999, 자기 지역과 일치 |
| path | centerId | string | Y | 정비센터 번호 | UUIDv7 |
| body | expectedCenterVersion | integer | Y | 조회한 센터 버전 | API-BIK-10의 centerVersion, 1 이상 |
| body | centerName | string | N | 정비센터 이름 | 빈 값·공백만 입력 금지, 내부 공백 허용 |
| body | address | string | N | 소재지 주소 | 빈 값·공백만 입력 금지, 내부 공백 허용 |
| body | latitude | number | N | 위도 | 위도, −90~90도, 소수 7자리 이내 |
| body | longitude | number | N | 경도 | 경도, −180~180도, 소수 7자리 이내 |
| body | useStatus | string | N | 사용 상태 | ENABLED 또는 DISABLED |
| body | changeReason | string | Y | 수정 이유 | 빈 값·공백만 입력 금지, 내부 공백 허용 |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
| --- | --- | --- | --- | --- |
| 200 | data | object | N | 요청 결과 |
| 200 | data.centerId | string | N | 정비센터 번호 UUIDv7 |
| 200 | data.tenantId | string | N | 소속 지자체 번호 |
| 200 | data.centerName | string | N | 정비센터 이름 |
| 200 | data.address | string | N | 소재지 주소 |
| 200 | data.latitude | number | N | 위도, −90~90도, 소수 7자리 이내 |
| 200 | data.longitude | number | N | 경도, −180~180도, 소수 7자리 이내 |
| 200 | data.useStatus | string | N | ENABLED 사용, DISABLED 사용 중지 |
| 200 | data.centerVersion | integer | N | 센터별 버전, 1부터 증가하는 정수 |

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
| --- | --- | --- | --- |
| 404 | BIK_NOT_FOUND | 해당 지역에 조회 가능한 대상 없음 | F-BIK-05 E1 |
| 409 | BIK_CENTER_CONFLICT | 선택한 센터·요청 정보 충돌 또는 조회 버전 불일치 | F-BIK-05 E1 |
| 400 | BIK_INVALID_REQUEST | 필수값 누락, 허용하지 않은 필드·형식·범위 | F-BIK-05 입력 검증 |
| 403 | BIK_ACCESS_DENIED | 권한·소속 또는 대상 지역 불일치 | F-BIK-05 E1 |

**요청 예시**

```http
PATCH /admin/bike/maintenance-centers/019b38ab-3ec1-7abc-a123-000000000051 HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
Content-Type: application/json

{
  "expectedCenterVersion": 1,
  "useStatus": "DISABLED",
  "changeReason": "센터 이전 공사"
}
```

**응답 예시**

```json
{
  "data": {
    "centerId": "019b38ab-3ec1-7abc-a123-000000000051",
    "tenantId": "001",
    "centerName": "강변정비센터",
    "address": "가람시 강변로 12",
    "latitude": 37.53125,
    "longitude": 127.02045,
    "useStatus": "DISABLED",
    "centerVersion": 2
  }
}
```

<a id="api-bik-20" name="api-bik-20"></a>

### 2.13 API-BIK-20 사고 단말 단독 차단

- POST `/admin/bike/bikes/{bikeNo}/device-blocks` · F-BIK-03 자전거 단말 연결·교체 · D-BIK-11·19·39
- 호출자 · 지자체 MASTER·GENERAL

새 단말 없이 분실·탈취한 연결을 영구 차단한다. 요청에 새 단말·키·설정 결과를 넣지 않는다. 기존 권한을 확인한 다음 소속 자전거와 지정한 연결을 잠그고 API-BIK-03에 표시된 대상의 현재 상태를 확인한다. 경합 후에도 지정한 연결만 사고 대상으로 삼는다. ‘현재’에서 ‘이전’으로 바뀌었어도 같은 연결이 유효하면 이전 키 규칙으로 처리한다.

- 현재 키 사고 시 현재 키와 유효한 이전 키를 모두 검증에서 제외한다. 사고 키는 영구 차단하고 함께 제외한 이전 키는 원래 만료까지 HELD로 둔다. 이전 키만 사고 대상이면 그 키만 영구 차단한다. HELD에서도 원래 만료 전 사고를 기록할 수 있다.
- 단독 차단 기록은 지역·관리자·요청 키로 먼저 찾는다. 자전거·연결·사고 구분이 같으면 최초 응답을 복원한다. 새 키로 이미 차단한 대상을 다시 지정하거나 아직 차단되지 않았으나 만료됐다면 409다.
- 대상 지문을 영구 차단하고 유효 키가 변한 경우에만 버전을 1 올려 EV-BIK-01 전송 기록을 함께 저장한다. HELD만 영구 차단하면 유효 키 변경이 없으므로 발행하지 않는다. 차단 저장 후 최신 상세를 다시 확인한다. 200은 Rental 수신 확인을 의미하지 않는다.

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
| --- | --- | --- | --- | --- | --- |
| header | Authorization | string | Y | 관리자 인증 | Bearer 방식의 유효한 일반 세션 |
| header | X-Tenant-ID | string | Y | 대상 지자체 | 001~999, 자기 지역과 일치 |
| header | Idempotency-Key | string | Y | 관리자 웹이 발급한 요청 고유값 | UUIDv7, 재전송 시 유지 |
| path | bikeNo | string | Y | 대상 식별번호 | 소속 지자체의 발급 번호 |
| body | bindingId | string | Y | 사고 대상 연결 번호 | API-BIK-03에서 선택한 UUIDv7 |
| body | incidentKind | string | Y | 사고 구분 | LOST 분실, STOLEN 탈취 |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
| --- | --- | --- | --- | --- |
| 200 | data | object | N | 최초 차단 결과 |
| 200 | data.bindingId | string | N | 차단한 연결 번호 |
| 200 | data.incidentKind | string | N | LOST 또는 STOLEN |
| 200 | data.incidentAt | string | N | 영구 차단을 기록한 시각(KST) |

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
| --- | --- | --- | --- |
| 400 | BIK_INVALID_REQUEST | 형식 오류 또는 교체 자료 등 불필요한 필드 | F-BIK-03 입력 검증 |
| 403 | BIK_ACCESS_DENIED | 소속·권한 불일치 | F-BIK-03 사전 조건 |
| 404 | BIK_NOT_FOUND | 해당 지역에서 자전거를 찾을 수 없음 | F-BIK-03 E1 |
| 409 | BIK_BINDING_CONFLICT | 대상 불일치·만료 또는 이미 차단된 연결에 새 요청 | F-BIK-03 E1 |
| 409 | BIK_KEY_CONFLICT | 같은 요청 키에 다른 내용 | F-BIK-03 E5 |

**요청 예시**

```http
POST /admin/bike/bikes/001-000123/device-blocks HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
Idempotency-Key: 019b38ab-3ec1-7abc-a123-000000000090
Content-Type: application/json

{
  "bindingId": "019b38ab-3ec1-7abc-a123-000000000051",
  "incidentKind": "STOLEN"
}
```

**응답 예시**

```json
{
  "data": {
    "bindingId": "019b38ab-3ec1-7abc-a123-000000000051",
    "incidentKind": "STOLEN",
    "incidentAt": "2026-12-18T09:20:00+09:00"
  }
}
```

<a id="api-bik-21" name="api-bik-21"></a>

### 2.14 API-BIK-21 입고별 정비 진행 조회

- GET `/admin/bike/repair-tasks/{intakeId}` · F-BIK-04 센터 정비 완료 · D-BIK-22·33·38·40·43
- 호출자 · 지자체 MASTER·GENERAL

목록에서 사라진 작업도 같은 지역에서 조회한다. 서버는 작업과 제출을 같은 시점으로 읽는다. 현재 미확정 제출을 먼저 선택하고 없으면 접수 후 처리한 제출의 결과 확정 시각, 제출 번호 내림차순 첫 건을 쓴다. 입력 검증 거절은 제외한다. 제출 원문·제출자·정비 메모는 노출하지 않는다. 조회는 재시도 예약, 상태 변경이나 Rental 호출을 일으키지 않는다.

응답을 잃으면 현재 제출 번호와 `latestSubmissionId`를 비교한다. 이전 제출이 보이거나 다른 관리자가 작업을 이어갔다면 내 제출의 성공·실패를 추정하지 않는다. 원문을 보관하고 있으면 같은 제출 번호와 내용으로 API-BIK-09에서 본인 제출의 결과를 확인할 수 있다. 원문이 없으면 현재 작업과 최근 결과만 표시한다. 자동으로 새 번호를 만들어 보내지 않는다.

**관리자 웹의 새 제출 기준** · 새로고침해도 작업과 최근 결과로 같은 안내를 표시한다. 먼저 마감 여부를 확인하고, 제출 전에 대기 목록에서 남은 사유와 순번을 다시 읽는다.

| 작업·최근 결과 | canSubmit | requiresReview | 화면에서 할 일 |
| --- | --- | --- | --- |
| 처리 중·확인 대기·완료·증빙 마감 | false | false | 제출 버튼을 끈다. 증빙 마감 시 직전 거절 사유가 남아 있어도 재제출할 수 없다. |
| 마감 전 READY · 처음 또는 부분 해결 | true | false | 현재 사유를 확인하고 새 번호로 제출한다. |
| 마감 전 READY · NOT_IN_MAINTENANCE(E4) | true | false | 이용 상태를 확인한다. 실제 정비 중일 때만 일반 제출한다. |
| 마감 전 READY · BIKE_NOT_REGISTERED(E7) | false | true | 일반 제출을 막고 Rental 사본에 자전거가 반영됐는지 확인하도록 안내한다. |
| 마감 전 READY · RENTAL_REQUEST_ERROR(E7) | false | true | 일반 제출을 막고 운영 경보를 받은 ROOT의 오류 조치 결과를 확인하도록 안내한다. |

E7에서만 관리자가 위 조치 결과를 확인하고 ‘조치 확인 후 다시 제출’을 선택할 수 있다. 이때 웹이 `latestSubmissionId`를 `reviewedSubmissionId`로 넣고 새 `submissionId`를 만든다. 이전 거절을 자동 승인하거나 화면을 여는 것만으로 확인 처리하지 않는다. 이 값은 해당 관리자의 확인 기록이다. ROOT 승인 API나 별도 정비 권한은 없다. 저장 직전에 작업 상태와 거절 번호를 다시 검사하므로 다른 제출이 먼저 처리됐거나 마감된 경우 409를 받고 다시 조회한다.

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
| --- | --- | --- | --- | --- | --- |
| header | Authorization | string | Y | 관리자 인증 | Bearer 방식의 유효한 일반 세션 |
| header | X-Tenant-ID | string | Y | 대상 지자체 | 001~999, 자기 지역과 일치 |
| path | intakeId | string | Y | 조회할 입고 번호 | UUIDv7 |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
| --- | --- | --- | --- | --- |
| 200 | data | object | N | 현재 작업 상태와 최근 제출 결과 |
| 200 | data.intakeId | string | N | 입고 번호 |
| 200 | data.taskStatus | string | N | READY 정비 대기, PROCESSING 처리 중, VERIFYING 확인 대기, COMPLETED 정비 완료, EVIDENCE_CLOSED 증빙 마감 |
| 200 | data.canSubmit | boolean | N | 일반 제출 허용. 마감 전 READY이고 관리자 확인 대상이 아닐 때만 true |
| 200 | data.requiresReview | boolean | N | 마감 전 READY이며 가장 최근 제출이 E7로 거절된 경우만 true |
| 200 | data.latestSubmissionId | string | Y | 현재 처리 중인 제출 번호 또는 직전 확정 제출 번호. 접수 이력이 없으면 null |
| 200 | data.latestResult | string | Y | 최근 접수된 제출의 COMPLETED 완료, PARTIAL 부분 해결, REJECTED 거절. 접수 전 또는 현재 제출 미확정이면 null |
| 200 | data.latestRejectionReason | string | Y | latestResult가 REJECTED이면 API-BIK-09와 같은 거절 사유 코드. 그 외 null |
| 200 | data.resolvedAt | string | Y | 최근 제출의 결과 확정 시각(KST), latestResult가 null이면 null |
| 200 | data.evidenceClosedAt | string | Y | 증빙을 보존하고 마감한 시각(KST). 마감했으면 taskStatus는 EVIDENCE_CLOSED, 그 외 null |

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
| --- | --- | --- | --- |
| 400 | BIK_INVALID_REQUEST | 잘못된 번호 형식 | F-BIK-04 입력 검증 |
| 403 | BIK_ACCESS_DENIED | 소속·권한 불일치 | F-BIK-04 사전 조건 |
| 404 | BIK_NOT_FOUND | 해당 지역에 조회 가능한 입고 건 없음 | F-BIK-04 사전 조건 |

**요청 예시**

```http
GET /admin/bike/repair-tasks/019b38ab-3ec1-7abc-a123-000000000061 HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
```

**응답 예시**

```json
{
  "data": {
    "intakeId": "019b38ab-3ec1-7abc-a123-000000000061",
    "taskStatus": "READY",
    "canSubmit": false,
    "requiresReview": true,
    "latestSubmissionId": "019b38ab-3ec1-7abc-a123-000000000062",
    "latestResult": "REJECTED",
    "latestRejectionReason": "BIKE_NOT_REGISTERED",
    "resolvedAt": "2026-12-19T10:12:00+09:00",
    "evidenceClosedAt": null
  }
}
```

## 3. 내부 API

주소는 공통 모듈이 서비스와 대상 지자체로 구성한다. 기본 제한은 3초다. 다른 지역끼리 호출하거나 내부 요청 처리 중 다른 서비스를 다시 호출하지 않는다. 자동 재전송은 멱등 키가 있는 호출만 허용한다. 응답 유실을 실패로 확정하지 않는다. 일괄 등록·재개·재전송 직전 Tenant 확인은 [Integration](../integration/Integration_API명세서.md#33-integration이-호출하는-서비스)의 F-ITG-04·15가 독립 작업마다 한 번 맡는다. Bike는 지역과 실제 종료 차단 이력만 확인한다.

<a id="api-bik-13" name="api-bik-13"></a>

### 3.1 API-BIK-13 검증한 자전거 묶음 접수

- POST `/internal/bike/import-jobs/{jobId}/batches` · F-BIK-07 검증된 자전거 일괄 등록 · D-BIK-07·11·21·27·31
- 호출 서비스 · 같은 지역 Integration
- 무응답 · API-BIK-15로 먼저 확인한다. 접수 없음 또는 누락이 확인되고 Integration이 등록 허용을 재확인한 경우만 같은 묶음을 다시 보낸다(F-BIK-07 E4).

대여소 단계의 결과가 모두 정해진 뒤 자전거 대상이 있을 때만 호출한다. 자전거 단계의 전체 묶음을 받기 전에는 등록하지 않는다. 같은 작업에서 제출과 전체 묶음 수는 고정한다. 같은 묶음 번호면 최초 행 수와 대조값을 확인한다. `rows`의 요청 순서대로 `rowNo`, 앞뒤 공백을 뺀 `sourceKey`, `bikeType` 코드, 디코딩한 `devicePublicKey` 32바이트를 같은 형식으로 묶어 대조값을 계산한다. 입력과 행 순서가 모두 같을 때만 기존 접수로 답한다. 행 순서만 달라도 `BIK_IMPORT_CONFLICT`로 거절한다. 다른 작업에서 같은 원본 구분값을 재사용할 수 있다.

접수와 등록을 분리한다. 행별로 저장 직전에 종료 차단 이력을 읽고, 새 식별번호·공개키 연결·ACTIVE 자산·행 성공·대량 EV-BIK-01을 함께 기록한다. 성공한 행의 입력용 공개키 사본만 이때 비운다. 단말 연결과 최초 묶음 대조값은 유지하므로 이후 키가 교체돼도 최초 입력을 기준으로 재전송을 판정한다. 파일 최초 연결은 단말 번호와 관리자 번호를 비운다. 공개키 지문 중복·재사용 보류·사고 키 영구 차단은 해당 행만 실패한다(API-BIK-15). 진행 중 차단 이력을 읽지 못하면 남은 쓰기를 멈추고 복구 후 다시 확인한다. 대여소 배치와 수량 입력은 받지 않는다.

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
| --- | --- | --- | --- | --- | --- |
| header | X-Internal-Service | string | Y | 호출 서비스 | integration |
| header | X-Internal-Token | string | Y | 내부 인증 | 배포 비밀값 검증 |
| header | X-Tenant-ID | string | Y | 대상 지자체 | 001~999, 자기 지역과 일치 |
| header | X-Request-ID | string | Y | 요청 추적 번호 | 원 요청에서 유지 |
| path | jobId | string | Y | Integration 발급 작업 번호 | UUIDv7 |
| header | Idempotency-Key | string | Y | 작업·단계별 업무 키 | {jobId}:BIKE:batch:{batchNo} |
| body | stage | string | Y | 등록 단계 | BIKE 고정 |
| body | submissionId | string | Y | 원 제출 번호 | Integration UUIDv7, 작업 내 고정 |
| body | batchNo | integer | Y | 묶음 번호 | 1~batchCount |
| body | batchCount | integer | Y | 묶음 총수 | 1 이상 |
| body | rows | object[] | Y | 검증 통과한 자전거 | 1~5,000행 |
| body | rows[].rowNo | integer | Y | Integration이 매긴 자전거 CSV 원본 행 번호 | 헤더 1번·첫 데이터 2번. 따옴표 안 줄바꿈은 같은 레코드다. 작업 내 유일하며 묶음 분할·재전송 시 유지 |
| body | rows[].sourceKey | string | Y | 파일의 sourceBikeId | 앞뒤 공백 제거 후 UTF-8 1~2,048바이트, 앞자리 0 유지, 작업 내 유일 |
| body | rows[].bikeType | string | Y | 정규화된 종류 | STANDARD 또는 ELECTRIC |
| body | rows[].devicePublicKey | string | Y | 단말 공개키 | Base64 44자, 디코딩 결과 32바이트 |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
| --- | --- | --- | --- | --- |
| 202 | data | object | N | 요청 결과 |
| 202 | data.jobId | string | N | 원래 작업 번호 |
| 202 | data.stage | string | N | BIKE |
| 202 | data.batchNo | integer | N | 접수한 묶음 번호 |
| 202 | data.accepted | boolean | N | true 접수 확인. 등록 성공은 결과에서 확인 |

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
| --- | --- | --- | --- |
| 409 | BIK_IMPORT_CONFLICT | 원본 행 번호·원본 구분값 중복 또는 단계·작업 귀속·묶음 내용이 기존 기록과 충돌 | F-BIK-07 E5 |
| 409 | BIK_IMPORT_BLOCKED | 실제 종료가 확인되어 새 쓰기 차단 | F-BIK-07 E1 |
| 503 | BIK_IMPORT_UNAVAILABLE | 차단 이력 또는 접수 기록을 확인할 수 없음 | F-BIK-07 E3 |
| 400 | BIK_BATCH_TOO_LARGE | 한 묶음이 5,000행 초과 | F-BIK-07 E5 |
| 400 | BIK_INVALID_REQUEST | 필드의 널 문자(U+0000), 원본 구분값의 길이 오류, 필수값 누락, 허용하지 않은 필드·형식·범위 | F-BIK-07 입력 검증 |
| 401 | BIK_INTERNAL_AUTH_REQUIRED | 내부 인증 정보 누락·검증 실패 | 공통 규격 3장 |
| 403 | BIK_ACCESS_DENIED | 권한·소속 또는 대상 지역 불일치 | F-BIK-07 E5 |

**요청 예시**

```http
POST /internal/bike/import-jobs/019b38ab-3ec1-7abc-a123-000000000073/batches HTTP/1.1
X-Internal-Service: integration
X-Internal-Token: <internal-token>
X-Request-ID: 019b38ab-3ec1-7abc-a123-000000000113
X-Tenant-ID: 001
Idempotency-Key: 019b38ab-3ec1-7abc-a123-000000000073:BIKE:batch:1
Content-Type: application/json

{
  "submissionId": "019b38ab-3ec1-7abc-a123-000000000072",
  "stage": "BIKE",
  "batchNo": 1,
  "batchCount": 1,
  "rows": [
    {
      "sourceKey": "B01",
      "rowNo": 2,
      "bikeType": "STANDARD",
      "devicePublicKey": "11qYAYKxCrfVS/7TyWQHOg7hcvPapiMlrwIaaPcHURo="
    }
  ]
}
```

**응답 예시**

```json
{
  "data": {
    "jobId": "019b38ab-3ec1-7abc-a123-000000000073",
    "stage": "BIKE",
    "batchNo": 1,
    "accepted": true
  }
}
```

<a id="api-bik-14" name="api-bik-14"></a>

### 3.2 API-BIK-14 미등록 행 재개

- POST `/internal/bike/import-jobs/{jobId}/resumptions` · F-BIK-07 검증된 자전거 일괄 등록 · D-BIK-11·21·27
- 호출 서비스 · 같은 지역 Integration
- 무응답 · 먼저 API-BIK-15를 확인한다. 재개 접수가 확인되지 않으면 등록 허용을 다시 확인한 후 같은 순번·집합으로만 재전송한다. 종료 뒤에는 조회만 한다(F-BIK-07 E4).

Integration이 실패·거절의 원인 해소와 Tenant의 등록 허용을 확인한 뒤 기존 자료 중 미등록 행만 지정한다. Bike는 `sourceKeys`로 같은 작업에서 처음 접수한 행을 찾아 `rowNo`를 유지한다. 작업의 마지막 처리 순번보다 큰 새 순번만 실제 재개한다. 순번과 대상 집합을 함께 저장하고 해당 행은 처리 중으로 바꾼다. 성공한 행은 다시 등록하거나 번호를 바꾸지 않는다. 재개 시에도 저장 직전 공개키 지문을 검사한다. 영구 차단한 키는 재개 순번을 바꿔도 등록할 수 없다.

이미 접수한 재개 순번은 이후에 성공한 행이 있어도 최초 대상 집합부터 비교한다. 순서만 다른 같은 요청은 기존 접수를 돌려주고, 집합이 다르면 거절한다. 접수 이력 없이 더 작은 순번은 실행하지 않는다. 이때 202의 accepted는 false이고 resumeSeq는 요청 순번이다. 최신 결과는 API-BIK-15에서 읽는다(F-BIK-07 A1·A2). 새 재개 요청 전체가 거절되면 Bike는 시도를 추가하지 않고 마지막 처리 순번과 행별 결과를 유지한다. Integration은 거절된 순번을 재사용하지 않는다. API-BIK-15를 마지막 페이지까지 다시 대조하고 미등록과 원인 해소가 확인된 행만 등록 허용 시 새 순번으로 보낸다. 대상이 없으면 재개하지 않는다. 실제 운영 종료 뒤에는 결과만 조회한다(D-ITG-13).

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
| --- | --- | --- | --- | --- | --- |
| header | X-Internal-Service | string | Y | 호출 서비스 | integration |
| header | X-Internal-Token | string | Y | 내부 인증 | 배포 비밀값 검증 |
| header | X-Tenant-ID | string | Y | 대상 지자체 | 001~999, 자기 지역과 일치 |
| header | X-Request-ID | string | Y | 요청 추적 번호 | 원 요청에서 유지 |
| path | jobId | string | Y | Integration 발급 작업 번호 | UUIDv7 |
| header | Idempotency-Key | string | Y | 작업·단계별 업무 키 | {jobId}:BIKE:resume:{resumeSeq} |
| body | stage | string | Y | 등록 단계 | BIKE 고정 |
| body | resumeSeq | integer | Y | 제출에서 증가시킨 재개 순번 | 1 이상, 같은 전송은 같은 값 |
| body | sourceKeys | string[] | Y | 최초 제출에서 재개할 원본 구분값 | 최초 접수한 값 1~5,000개, 각각 UTF-8 1~2,048바이트, 중복 금지. 새 순번은 같은 작업의 실패·거절 확정분만 허용. 성공·미확정 혼입 시 요청 전체를 거절하며 어떤 행도 다시 처리하지 않음 |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
| --- | --- | --- | --- | --- |
| 202 | data | object | N | 요청 결과 |
| 202 | data.jobId | string | N | 원래 작업 번호 |
| 202 | data.stage | string | N | BIKE |
| 202 | data.resumeSeq | integer | N | 요청한 재개 순번 |
| 202 | data.accepted | boolean | N | 신규·기존 접수 true, 기록에 없는 과거 순번 false |

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
| --- | --- | --- | --- |
| 409 | BIK_IMPORT_CONFLICT | 단계·작업 귀속·묶음 내용·재개 대상이 기존 기록과 충돌 | F-BIK-07 E5 |
| 409 | BIK_IMPORT_BLOCKED | 실제 종료가 확인되어 새 쓰기 차단 | F-BIK-07 E1 |
| 503 | BIK_IMPORT_UNAVAILABLE | 차단 이력 또는 접수 기록을 확인할 수 없음 | F-BIK-07 E3 |
| 400 | BIK_BATCH_TOO_LARGE | 한 순번에 재개할 원본 구분값이 5,000개 초과 | F-BIK-07 E5 |
| 409 | BIK_RESUME_UNAVAILABLE | 작업 미접수, 묶음 누락 또는 대상이 미확정·성공·원본 외 행 | F-BIK-07 A2 |
| 400 | BIK_INVALID_REQUEST | 필드의 널 문자(U+0000), 원본 구분값의 길이 오류, 필수값 누락, 허용하지 않은 필드·형식·범위 | F-BIK-07 입력 검증 |
| 401 | BIK_INTERNAL_AUTH_REQUIRED | 내부 인증 정보 누락·검증 실패 | 공통 규격 3장 |
| 403 | BIK_ACCESS_DENIED | 권한·소속 또는 대상 지역 불일치 | F-BIK-07 E5 |

**요청 예시**

```http
POST /internal/bike/import-jobs/019b38ab-3ec1-7abc-a123-000000000073/resumptions HTTP/1.1
X-Internal-Service: integration
X-Internal-Token: <internal-token>
X-Request-ID: 019b38ab-3ec1-7abc-a123-000000000114
X-Tenant-ID: 001
Idempotency-Key: 019b38ab-3ec1-7abc-a123-000000000073:BIKE:resume:1
Content-Type: application/json

{
  "stage": "BIKE",
  "resumeSeq": 1,
  "sourceKeys": [
    "B01"
  ]
}
```

**응답 예시**

```json
{
  "data": {
    "jobId": "019b38ab-3ec1-7abc-a123-000000000073",
    "stage": "BIKE",
    "resumeSeq": 1,
    "accepted": true
  }
}
```

<a id="api-bik-15" name="api-bik-15"></a>

### 3.3 API-BIK-15 등록 작업 진행 상황과 행별 결과 조회

- GET `/internal/bike/import-jobs/{jobId}/results` · F-BIK-07 검증된 자전거 일괄 등록 · D-BIK-07·11·21·27
- 호출 서비스 · 같은 지역 Integration
- 무응답 · 상태를 미확정으로 유지하고 같은 위치에서 다시 조회한다. 종료 뒤에는 F-ITG-14의 즉시 확인과 미확정분 1시간 간격 확인만 수행한다. 원래 지역의 철거가 확인되면 호출을 끝낸다(F-BIK-07 E4).

원래 지역·자전거 단계·작업 번호로 조회한다. 재개 순번·입력 행을 받지 않는다. 접수 없음은 200이다. 상태별 요약과 행을 한 객체로 묶고 공통 page를 함께 준다. 미접수·묶음 수집 중에는 행이 없고, 처리 중에는 완료 수를 우선 제공한다. 완료·보류 또는 종료 차단 시에는 확인한 각 행의 최신 결과를 원본 행 번호순으로 준다.

전체 결과를 읽는 중 재개 순번이 바뀌면 이전 페이지를 폐기하고 첫 페이지부터 읽는다. 커서는 같은 지역·단계·작업·순번 안에서만 유효하다. 새 순번에서 이전 실패를 이번 실패로 간주하지 않는다. 성공 행의 식별번호는 유지한다.

운영 종료 뒤 [Integration F-ITG-14 중단된 등록 작업의 결과 확인](../integration/Integration_API명세서.md#33-integration이-호출하는-서비스)에서 실제 종료와 지연 요청까지 포함한 차단, 진행 중인 쓰기 0건, 해당 행의 저장 이력 부재를 모두 확인한 경우만 notRegistered를 true로 둔다. 전체 미접수 또는 일부 묶음만 접수해 실행하지 않은 경우에도 같은 근거로 단계 전체에 저장 이력이 없을 때만 stageNotRegistered를 true로 설정한다. 단순 누락·이전 실패는 근거가 되지 않는다. 차단 이력을 읽지 못하면 503이다. 차단 전에는 미커밋 쓰기의 정확한 수를 보장할 수 없어 미확인이면 null이다. 실제 종료 후 등록과 차단 처리의 잠금 순서를 확인해 남은 쓰기가 없을 때만 0을 반환한다. 차단 후에도 건수를 확인하지 못하면 503이다. 조회가 정상일 때 앞선 쓰기가 차단 이력 확인을 기다리는 행은 200의 HELD와 BIK_ROW_HELD로 표시한다. 최종 미등록은 순번이 과거이거나 없어도 유효하다. 보낸 값보다 큰 순번이나 기존 성공과의 모순은 담당자 확인 대상으로 분리한다.

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
| --- | --- | --- | --- | --- | --- |
| header | X-Internal-Service | string | Y | 호출 서비스 | integration |
| header | X-Internal-Token | string | Y | 내부 인증 | 배포 비밀값 검증 |
| header | X-Tenant-ID | string | Y | 대상 지자체 | 001~999, 자기 지역과 일치 |
| header | X-Request-ID | string | Y | 요청 추적 번호 | 원 요청에서 유지 |
| path | jobId | string | Y | Integration 발급 작업 번호 | UUIDv7 |
| query | stage | string | Y | 등록 단계 | BIKE 고정 |
| query | cursor | string | N | 다음 조회 시작점 | 첫 요청은 생략, 이후 직전 page.nextCursor |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
| --- | --- | --- | --- | --- |
| 200 | data | object | N | 요청 결과 |
| 200 | data.jobId | string | N | 조회한 작업 번호 |
| 200 | data.stage | string | N | BIKE |
| 200 | data.status | string | N | NOT_RECEIVED 미접수, RECEIVING 묶음 수집, PROCESSING 처리 중·보류, COMPLETED 처리 종료(실패 포함), BLOCKED 기접수 후 차단 |
| 200 | data.lastResumeSeq | integer | Y | 작업·단계별로 접수해 처리에 반영한 가장 큰 재개 순번. 최초 0, 미접수 null. 행별 완료 여부는 rows에서 확인 |
| 200 | data.missingBatchNos | integer[] | N | 미접수 묶음 번호 오름차순. 총수 미상·누락 없음은 빈 배열 |
| 200 | data.completedCount | integer | N | 작업 내 최신 결과가 확정된 행 수, 이전 성공 포함 |
| 200 | data.writesBlocked | boolean | N | 실제 종료로 추가 저장을 차단했는지 여부 |
| 200 | data.inFlightWrites | integer | Y | 해당 지자체 Bike의 진행 중인 자산 저장 수. 차단 전 미확인 null, 차단 후 미확인 503 |
| 200 | data.stageNotRegistered | boolean | N | 자전거 단계 전체 최종 미등록을 확인했을 때만 true |
| 200 | data.rows | object[] | N | 이번 페이지의 결과 행 |
| 200 | data.rows[].rowNo | integer | N | Integration이 최초 접수 때 보낸 원본 행 번호 |
| 200 | data.rows[].sourceKey | string | N | 최초 원본 구분값 |
| 200 | data.rows[].resumeSeq | integer | N | 해당 행의 마지막 처리 순번, 최초 0 |
| 200 | data.rows[].status | string | N | PENDING 대기, RUNNING 쓰기 중, HELD 보류, SUCCEEDED 성공, FAILED 실패, REJECTED 거절, NOT_REGISTERED 최종 미등록 |
| 200 | data.rows[].bikeNo | string | Y | 성공 시 발급된 식별번호. 내부 bikeId는 제외 |
| 200 | data.rows[].failureReason | string | Y | 실패·거절·보류·차단이면 아래 행별 코드. 그 외 null |
| 200 | data.rows[].notRegistered | boolean | N | NOT_REGISTERED와 동치. false는 등록 성공을 보장하지 않음 |
| 200 | page | object | N | 조회 범위와 다음 위치 |
| 200 | page.nextCursor | string | Y | 다음 위치, 끝이면 null |
| 200 | page.size | integer | N | 이번 요청에 적용한 상한. 5,000행 고정 |

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
| --- | --- | --- | --- |
| 400 | BIK_INVALID_CURSOR | 커서 형식·지역·조건 또는 조회 범위 불일치 | F-BIK-07 A1 |
| 409 | BIK_RESULT_CHANGED | 이어 읽는 동안 재개 순번 변경 | F-BIK-07 A1 |
| 503 | BIK_IMPORT_UNAVAILABLE | 차단 이력·접수 기록 또는 차단 확정 후 진행 중인 저장 수를 확인할 수 없음 | F-BIK-07 E3 |
| 409 | BIK_IMPORT_CONFLICT | 단계·작업 귀속·묶음 내용·재개 대상이 기존 기록과 충돌 | F-BIK-07 E5 |
| 200 | BIK_PUBLIC_KEY_CONFLICT | 행 실패. 같은 지역에서 사용 중이거나 재사용 보류 중인 공개키 | F-BIK-07 E2 |
| 200 | BIK_ROW_KEY_REVOKED | 행 실패. 분실·탈취로 영구 차단한 공개키 | F-BIK-07 E2 |
| 200 | BIK_WRITE_BLOCKED | 행 차단. 종료로 새 저장 불가 | F-BIK-07 E1 |
| 200 | BIK_ROW_HELD | 행 보류. 저장 근거 확인 중 | F-BIK-07 E3 |
| 400 | BIK_INVALID_REQUEST | 필수값 누락, 허용하지 않은 필드·형식·범위 | F-BIK-07 입력 검증 |
| 401 | BIK_INTERNAL_AUTH_REQUIRED | 내부 인증 정보 누락·검증 실패 | 공통 규격 3장 |
| 403 | BIK_ACCESS_DENIED | 권한·소속 또는 대상 지역 불일치 | F-BIK-07 E5 |

**요청 예시**

```http
GET /internal/bike/import-jobs/019b38ab-3ec1-7abc-a123-000000000073/results?stage=BIKE HTTP/1.1
X-Internal-Service: integration
X-Internal-Token: <internal-token>
X-Request-ID: 019b38ab-3ec1-7abc-a123-000000000115
X-Tenant-ID: 001
```

**응답 예시**

```json
{
  "data": {
    "jobId": "019b38ab-3ec1-7abc-a123-000000000073",
    "stage": "BIKE",
    "status": "COMPLETED",
    "lastResumeSeq": 1,
    "missingBatchNos": [],
    "completedCount": 1,
    "writesBlocked": false,
    "inFlightWrites": null,
    "stageNotRegistered": false,
    "rows": [
      {
        "rowNo": 2,
        "sourceKey": "B01",
        "resumeSeq": 1,
        "status": "SUCCEEDED",
        "bikeNo": "001-000123",
        "failureReason": null,
        "notRegistered": false
      }
    ]
  },
  "page": {
    "nextCursor": null,
    "size": 5000
  }
}
```

<a id="api-bik-16" name="api-bik-16"></a>

### 3.4 API-BIK-16 자전거 식별번호·버전 목록

- GET `/internal/bike/bikes/versions` · F-BIK-08 사본 대조용 조회 · D-BIK-25·30
- 호출 서비스 · 같은 지역 Rental·중앙 Simulator
- 무응답 · 기존 사본을 유지한다. 정기 대조는 호출 서비스 기준으로 재시도한다(F-BIK-08 E1).

대상 지역에서 마지막으로 읽은 식별번호보다 큰 번호를 오름차순으로 준다. 각 페이지는 읽는 시점 기준이다. 조회 도중 생긴 변경은 이벤트로 보완한다.

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
| --- | --- | --- | --- | --- | --- |
| header | X-Internal-Service | string | Y | 호출 서비스 | rental 또는 simulator |
| header | X-Internal-Token | string | Y | 내부 인증 | 배포 비밀값 검증 |
| header | X-Tenant-ID | string | Y | 대상 지자체 | 001~999, 한 지역만 지정 |
| header | X-Request-ID | string | Y | 요청 추적 번호 | 원 요청에서 유지 |
| query | cursor | string | N | 마지막 식별번호 | 첫 페이지 생략. 직전 page.nextCursor 사용 |
| query | size | integer | N | 조회 상한 | 1~5,000, 기본 5,000 |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
| --- | --- | --- | --- | --- |
| 200 | data | object[] | N | 식별번호별 버전 |
| 200 | data[].bikeNo | string | N | 식별번호 |
| 200 | data[].bikeVersion | integer | N | 자전거 버전, 양의 정수 |
| 200 | page | object | N | 조회 범위와 다음 위치 |
| 200 | page.nextCursor | string | Y | 다음 결과가 있으면 마지막 식별번호, 끝이면 null |
| 200 | page.size | integer | N | 적용 상한, 최대 5,000건 |

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
| --- | --- | --- | --- |
| 503 | BIK_SNAPSHOT_UNAVAILABLE | 목록·상세 원본 조회 실패 | F-BIK-08 E1 |
| 400 | BIK_INVALID_CURSOR | 커서 형식·지역·조건 또는 조회 범위 불일치 | F-BIK-08 목록 조건 |
| 400 | BIK_INVALID_REQUEST | 필수값 누락, 허용하지 않은 필드·형식·범위 | F-BIK-08 입력 검증 |
| 401 | BIK_INTERNAL_AUTH_REQUIRED | 내부 인증 정보 누락·검증 실패 | 공통 규격 3장 |
| 403 | BIK_ACCESS_DENIED | 권한·소속 또는 대상 지역 불일치 | F-BIK-08 제공 범위 |

**요청 예시**

```http
GET /internal/bike/bikes/versions?cursor=001-000122&size=1 HTTP/1.1
X-Internal-Service: rental
X-Internal-Token: <internal-token>
X-Request-ID: 019b38ab-3ec1-7abc-a123-000000000116
X-Tenant-ID: 001
```

**응답 예시**

```json
{
  "data": [
    {
      "bikeNo": "001-000123",
      "bikeVersion": 4
    }
  ],
  "page": {
    "nextCursor": "001-000123",
    "size": 1
  }
}
```

<a id="api-bik-17" name="api-bik-17"></a>

### 3.5 API-BIK-17 지정한 자전거 사본 대조

- GET `/internal/bike/bikes/snapshots` · F-BIK-08 사본 대조용 조회 · D-BIK-11·25·26·30
- 호출 서비스 · 같은 지역 Rental·중앙 Simulator
- 무응답 · 기존 사본을 유지한다. 정기 대조는 호출 서비스 기준으로 재시도한다(F-BIK-08 E1). 거절 후에는 같은 사유로 다시 거절되고 재조회 간격이 지나거나 정기 대조 때 확인한다.

EV-BIK-01과 같은 내용이다. 다른 지역과 미등록 번호는 제외한다. 조회된 자전거의 키가 없으면 해당 키는 null이다. 분실·탈취 교체 직후에는 새 키만 주고 previousPublicKey와 previousKeyExpiresAt은 모두 null이다. 상세가 없다는 이유로 사본을 생성·삭제하지 않는다. 응답을 저장하기 직전에 자전거별 버전을 다시 비교한다. 단독 차단도 유효한 키만 제공한다. 현재 키가 차단되면 세 키 관련 필드가 모두 null이고, 직전 키만 차단되면 현재 키만 남는다.

Rental은 자전거나 공개키가 없어 대여 사전 조회를 거절하거나 공개키가 없어 거치를 거절한 뒤 별도 작업에서 한 대만 조회할 수 있다. 같은 자전거는 10분에 한 번(안)으로 제한한다(D-RNT-135). 거절은 유지하고 다음 스캔부터 적용한다. 과거 대여 이관 중에도 같은 조회로 사본만 보완한다. 중앙 Simulator는 현재 키로만 가상 단말을 연결한다.

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
| --- | --- | --- | --- | --- | --- |
| header | X-Internal-Service | string | Y | 호출 서비스 | rental 또는 simulator |
| header | X-Internal-Token | string | Y | 내부 인증 | 배포 비밀값 검증 |
| header | X-Tenant-ID | string | Y | 대상 지자체 | 001~999, 한 지역만 지정 |
| header | X-Request-ID | string | Y | 요청 추적 번호 | 원 요청에서 유지 |
| query | bikeNos | string[] | Y | 식별번호 배열 | 쉼표로 연결한 식별번호 1~500건. 지역 필터 전 개수 검사 |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
| --- | --- | --- | --- | --- |
| 200 | data | object[] | N | 요청 순서대로 찾은 자전거 사본 |
| 200 | data[].bikeNo | string | N | 식별번호, 메시지 키와 같음 |
| 200 | data[].tenantId | string | N | 소속 지자체 번호, 봉투와 같음 |
| 200 | data[].bikeVersion | integer | N | 자전거별 버전. 1부터 증가하는 정수 |
| 200 | data[].operationStatus | string | N | ACTIVE, INSPECTION, DEVICE_CHECK |
| 200 | data[].currentPublicKey | string | Y | 현재 단말 공개키(Base64 44자). 최초 연결 전이나 현재 키를 단독 차단한 뒤에는 null |
| 200 | data[].previousPublicKey | string | Y | 일반 교체의 유효한 직전 공개키, 없으면 null |
| 200 | data[].previousKeyExpiresAt | string | Y | 교체 시 기록한 만료 시각. 직전 키와 함께만 값이 있음 |
| 200 | data[].reasons | object[] | N | 반영 이력이 있는 사유·근거별 최근 상태와 순번 전체. 이력 없으면 빈 배열 |
| 200 | data[].reasons[].reasonType | string | N | 1장의 사유 코드 |
| 200 | data[].reasons[].basisId | string | Y | UNRECOVERED만 1장의 근거 번호(40자 이하). 그 외 null |
| 200 | data[].reasons[].appliedSeq | integer | N | 해당 범위의 마지막 반영 순번. 양의 정수 |
| 200 | data[].reasons[].active | boolean | N | 현재 미해결이면 true. 해제·먼저 해제·순번만 반영해 미지정인 경우 false |
| 200 | page | object | N | 조회 범위와 다음 위치 |
| 200 | page.nextCursor | string | Y | 한 번에 반환하므로 항상 null |
| 200 | page.size | integer | N | 이번에 실제 반환한 건수 |

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
| --- | --- | --- | --- |
| 503 | BIK_SNAPSHOT_UNAVAILABLE | 목록·상세 원본 조회 실패 | F-BIK-08 E1 |
| 400 | BIK_TOO_MANY_BIKES | 상세 요청이 500건 초과. 전체 거절 | F-BIK-08 E3 |
| 400 | BIK_INVALID_REQUEST | 필수값 누락, 허용하지 않은 필드·형식·범위 | F-BIK-08 입력 검증 |
| 401 | BIK_INTERNAL_AUTH_REQUIRED | 내부 인증 정보 누락·검증 실패 | 공통 규격 3장 |
| 403 | BIK_ACCESS_DENIED | 권한·소속 또는 대상 지역 불일치 | F-BIK-08 제공 범위 |

**요청 예시**

```http
GET /internal/bike/bikes/snapshots?bikeNos=001-000123 HTTP/1.1
X-Internal-Service: rental
X-Internal-Token: <internal-token>
X-Request-ID: 019b38ab-3ec1-7abc-a123-000000000117
X-Tenant-ID: 001
```

**응답 예시**

```json
{
  "data": [
    {
      "bikeNo": "001-000123",
      "tenantId": "001",
      "bikeVersion": 4,
      "operationStatus": "INSPECTION",
      "currentPublicKey": "11qYAYKxCrfVS/7TyWQHOg7hcvPapiMlrwIaaPcHURo=",
      "previousPublicKey": "PUAXw+hDiVqStwqnTRt+vJyYLM8uxJaMwM1V8Sr0Zgw=",
      "previousKeyExpiresAt": "2026-12-19T14:00:00+09:00",
      "reasons": [
        {
          "reasonType": "BREAKDOWN_REPORT",
          "basisId": null,
          "appliedSeq": 3,
          "active": true
        },
        {
          "reasonType": "UNRECOVERED",
          "basisId": "001-019b38ab-3ec1-7abc-a123-000000000031",
          "appliedSeq": 2,
          "active": false
        }
      ]
    }
  ],
  "page": {
    "nextCursor": null,
    "size": 1
  }
}
```

<a id="api-bik-18" name="api-bik-18"></a>

### 3.6 API-BIK-18 정비센터 번호·버전 전체 목록

- GET `/internal/bike/maintenance-centers/versions` · F-BIK-08 사본 대조용 조회 · D-BIK-06·30
- 호출 서비스 · 같은 지역 Field Ops
- 무응답 · 기존 사본을 유지한다. 정기 대조는 호출 서비스 기준으로 재시도한다(F-BIK-08 E1).

사용 중지된 센터도 포함하여 번호순으로 한 번에 준다. 대여소 일일 대조 때 누락되거나 버전이 낮은 센터만 상세 조회한다.

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
| --- | --- | --- | --- | --- | --- |
| header | X-Internal-Service | string | Y | 호출 서비스 | field-ops |
| header | X-Internal-Token | string | Y | 내부 인증 | 배포 비밀값 검증 |
| header | X-Tenant-ID | string | Y | 대상 지자체 | 001~999, 자기 지역과 일치 |
| header | X-Request-ID | string | Y | 요청 추적 번호 | 원 요청에서 유지 |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
| --- | --- | --- | --- | --- |
| 200 | data | object[] | N | 소속 센터 전체 |
| 200 | data[].centerId | string | N | 정비센터 번호 |
| 200 | data[].centerVersion | integer | N | 센터별 버전, 양의 정수 |
| 200 | page | object | N | 조회 범위와 다음 위치 |
| 200 | page.nextCursor | string | Y | 한 번에 반환하므로 항상 null |
| 200 | page.size | integer | N | 이번에 실제 반환한 건수 |

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
| --- | --- | --- | --- |
| 503 | BIK_SNAPSHOT_UNAVAILABLE | 목록·상세 원본 조회 실패 | F-BIK-08 E1 |
| 400 | BIK_INVALID_REQUEST | 필수값 누락, 허용하지 않은 필드·형식·범위 | F-BIK-08 입력 검증 |
| 401 | BIK_INTERNAL_AUTH_REQUIRED | 내부 인증 정보 누락·검증 실패 | 공통 규격 3장 |
| 403 | BIK_ACCESS_DENIED | 권한·소속 또는 대상 지역 불일치 | F-BIK-08 제공 범위 |

**요청 예시**

```http
GET /internal/bike/maintenance-centers/versions HTTP/1.1
X-Internal-Service: field-ops
X-Internal-Token: <internal-token>
X-Request-ID: 019b38ab-3ec1-7abc-a123-000000000118
X-Tenant-ID: 001
```

**응답 예시**

```json
{
  "data": [
    {
      "centerId": "019b38ab-3ec1-7abc-a123-000000000051",
      "centerVersion": 1
    }
  ],
  "page": {
    "nextCursor": null,
    "size": 1
  }
}
```

<a id="api-bik-19" name="api-bik-19"></a>

### 3.7 API-BIK-19 지정한 정비센터 사본 대조

- GET `/internal/bike/maintenance-centers/snapshots` · F-BIK-08 사본 대조용 조회 · D-BIK-06·30
- 호출 서비스 · 같은 지역 Field Ops
- 무응답 · 기존 사본을 유지한다. 정기 대조는 호출 서비스 기준으로 재시도한다(F-BIK-08 E1).

EV-BIK-02와 같은 항목이다. 요청 지역에서 확인되는 번호만 요청 순서대로 반환한다. 센터별로 사본이 없거나 원본 버전이 클 때만 반영한다.

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
| --- | --- | --- | --- | --- | --- |
| header | X-Internal-Service | string | Y | 호출 서비스 | field-ops |
| header | X-Internal-Token | string | Y | 내부 인증 | 배포 비밀값 검증 |
| header | X-Tenant-ID | string | Y | 대상 지자체 | 001~999, 자기 지역과 일치 |
| header | X-Request-ID | string | Y | 요청 추적 번호 | 원 요청에서 유지 |
| query | centerIds | string[] | Y | 센터 번호 배열 | 같은 쿼리 이름 반복, 1개 이상, 각 UUIDv7 |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
| --- | --- | --- | --- | --- |
| 200 | data | object[] | N | 조회된 정비센터 |
| 200 | data[].centerId | string | N | 정비센터 번호 UUIDv7 |
| 200 | data[].tenantId | string | N | 소속 지자체 번호 |
| 200 | data[].centerName | string | N | 정비센터 이름 |
| 200 | data[].address | string | N | 소재지 주소 |
| 200 | data[].latitude | number | N | 위도, −90~90도, 소수 7자리 이내 |
| 200 | data[].longitude | number | N | 경도, −180~180도, 소수 7자리 이내 |
| 200 | data[].useStatus | string | N | ENABLED 사용, DISABLED 사용 중지 |
| 200 | data[].centerVersion | integer | N | 센터별 버전, 1부터 증가하는 정수 |
| 200 | page | object | N | 조회 범위와 다음 위치 |
| 200 | page.nextCursor | string | Y | 한 번에 반환하므로 항상 null |
| 200 | page.size | integer | N | 이번에 실제 반환한 건수 |

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
| --- | --- | --- | --- |
| 503 | BIK_SNAPSHOT_UNAVAILABLE | 목록·상세 원본 조회 실패 | F-BIK-08 E1 |
| 400 | BIK_INVALID_REQUEST | 필수값 누락, 허용하지 않은 필드·형식·범위 | F-BIK-08 입력 검증 |
| 401 | BIK_INTERNAL_AUTH_REQUIRED | 내부 인증 정보 누락·검증 실패 | 공통 규격 3장 |
| 403 | BIK_ACCESS_DENIED | 권한·소속 또는 대상 지역 불일치 | F-BIK-08 제공 범위 |

**요청 예시**

```http
GET /internal/bike/maintenance-centers/snapshots?centerIds=019b38ab-3ec1-7abc-a123-000000000051 HTTP/1.1
X-Internal-Service: field-ops
X-Internal-Token: <internal-token>
X-Request-ID: 019b38ab-3ec1-7abc-a123-000000000119
X-Tenant-ID: 001
```

**응답 예시**

```json
{
  "data": [
    {
      "centerId": "019b38ab-3ec1-7abc-a123-000000000051",
      "tenantId": "001",
      "centerName": "강변정비센터",
      "address": "가람시 강변로 12",
      "latitude": 37.53125,
      "longitude": 127.02045,
      "useStatus": "ENABLED",
      "centerVersion": 1
    }
  ],
  "page": {
    "nextCursor": null,
    "size": 1
  }
}
```

### 3.8 Bike가 호출하는 API

요청·응답·오류 정의는 제공자 문서가 원본이다. 내부 호출에는 `X-Internal-Service: bike`, `X-Internal-Token`, `X-Tenant-ID`(자기 지역), `X-Request-ID`를 보낸다(공통 규격 3장 3번).

| 제공자 API | 사용 목적과 쓰는 필드 | 응답이 없을 때 |
| --- | --- | --- |
| [API-TNT-29](../tenant/Tenant_API명세서.md#api-tnt-29) `GET /internal/tenant/tenants/{tenantId}/status` · 중앙 Tenant F-TNT-14 지자체 최신 상태 확인 | API-BIK-01 식별번호 발급 전 등록 허용 판정. 경로의 번호는 자기 지역이다. `data.flags.isAssetRegistrationAllowed`가 참일 때만 발급한다. 이 값은 적용 시각이 된 유효한 종료 예정까지 반영한 값이다. | 무응답과 503 `TNT_SOURCE_UNAVAILABLE`은 번호를 발급하지 않고 503 `BIK_TENANT_UNAVAILABLE`. 자동 재시도 없이 같은 키로 관리자 재요청을 받는다. 404 `TNT_TENANT_NOT_FOUND`도 등록 허용 근거로 쓰지 않는다. |
| [API-TNT-29](../tenant/Tenant_API명세서.md#api-tnt-29) `GET /internal/tenant/tenants/{tenantId}/status` · 중앙 Tenant F-TNT-14 지자체 최신 상태 확인 | F-BIK-10 지자체 상태 변경 반영의 원본 대조. `data.operationStatus`, `data.flags`, `data.appliedNo`, `data.appliedAt`, `data.latestChangeNo`, `data.reservation`(`reservationNo`·`targetStatus`·`effectiveAt`·`flags`, 없으면 null), `data.terminationType`, `data.endedAt`을 쓴다. 사본의 예약이 어떻게 끝났는지 확인할 때만 쿼리 `reservationNo`를 주고 `data.reservationResult.status`·`closedChangeNo`를 읽는다. `latestChangeNo`와 `appliedNo`를 사본과 각각 비교해 더 클 때만 반영한다. | 사본·차단 이력을 유지하고 판정이 필요한 작업만 보류한 채 원본을 다시 대조한다. 503 `TNT_SOURCE_UNAVAILABLE`도 같다. |
| [API-RNT-38](../rental/Rent_API명세서.md#api-rnt-38) `POST /internal/rental/bikes/{bikeNo}/repair-completions` · 지역 Rental F-RNT-24 현장 작업 반영(센터 정비 완료) | API-BIK-09에서 정비 완료로 미배치 전환을 요청한다. 본문은 `repairNo`(최초 정비 번호)와 `bikeVersion`(최초 자전거 버전) 둘이고 `Idempotency-Key`에도 같은 정비 번호를 넣는다. 재시도에도 두 값을 고정한다. 결과는 200의 `data.result`·`rejectCode`·`isFinal`로 받고 아래 표로 옮긴다. | VERIFYING으로 유지하고 1.2의 간격으로 같은 `repairNo`·`bikeVersion`으로 API-RNT-38을 다시 불러 실제 결과를 확인한다. `rejectCode = CONFLICT`(`isFinal = false`)도 같다. 별도 결과 조회 API는 없다. 단순 상태 조회로 성공을 판단하지 않는다. |

**API-RNT-38 응답과 API-BIK-09 결과의 대응**

Rental은 거절도 HTTP 200의 `data.result = REJECTED`와 `data.rejectCode`로 답한다. Bike는 받은 값을 아래처럼 옮겨 저장한다.

| Rental 응답 | `data.isFinal` | Bike의 처리와 API-BIK-09 값 |
| --- | --- | --- |
| `result = APPLIED` | true | 선택 순번이 일치하는 점검 사유를 풀고 `status = COMPLETED`. F-BIK-04 기본 흐름 |
| `REJECTED` · `KEY_PENDING` | false | 202 `status = PROCESSING`, `retryReason = KEY_PENDING`. EV-BIK-01을 재통지하고 같은 정비 번호로 다시 요청(F-BIK-04 E3). `data.copyBikeVersion`으로 Rental 사본의 버전을 확인 |
| `REJECTED` · `LIMIT_PENDING` | false | 202 `status = PROCESSING`, `retryReason = LIMIT_PENDING`. 같은 정비 번호로 다시 요청(F-BIK-04 E3) |
| `REJECTED` · `NOT_IN_MAINTENANCE` | true | 200 `status = REJECTED`, `rejectionReason = NOT_IN_MAINTENANCE`. 사유를 유지하고 `data.usageStatus`를 기록(F-BIK-04 E4) |
| `REJECTED` · `CONFLICT` | false | 202 `status = VERIFYING`, `retryReason = NO_REPLY`. 확정 결과가 아니므로 응답 유실과 같이 같은 정비 번호로 다시 요청(F-BIK-04 E2, D-BIK-43) |
| `REJECTED` · `BIKE_NOT_REGISTERED` | true | 200 `status = REJECTED`, `rejectionReason = BIKE_NOT_REGISTERED`. 다시 요청하지 않고 EV-COM-01 `BIK_UNKNOWN_BIKE`를 정비 번호당 한 번 요청한다. 사유를 유지하고 작업은 정비 대기로 되돌린다(F-BIK-04 E7) |
| 400 `RNT_INVALID_REQUEST`, 409 `RNT_REQUEST_CONFLICT` | — | 정비 번호와 버전을 고정해 보내므로 정상 흐름에서는 나오지 않는다. 나오면 다시 요청하지 않고 200 `status = REJECTED`, `rejectionReason = RENTAL_REQUEST_ERROR`. 전용 경보 종류는 두지 않고 EV-COM-01 `BIK_REPAIR_DELAY`를 정비 번호당 한 번 요청해 ROOT가 직접 확인한다. 작업은 정비 대기로 되돌린다(F-BIK-04 E7) |
| 무응답 | — | 202 `status = VERIFYING`, `retryReason = NO_REPLY`(F-BIK-04 E2) |

## 4. 보내는 이벤트

원본 변경과 발행할 이벤트를 한 트랜잭션에 저장한다. Kafka 전송 실패 시 저장한 같은 이벤트를 재전송한다. 공통 봉투의 `eventId`는 UUIDv7, `eventType`은 이벤트 번호, `schemaVersion`은 정수 1, `occurredAt`은 업무 발생 시각, `tenantId`는 지자체 번호, `payload`는 아래 객체다. 전송 재시도는 eventId를 유지한다. 업무상 다시 알리는 별도 발행은 새 eventId를 쓰고 업무 번호·순번·버전은 보존한다.

<a id="ev-bik-01" name="ev-bik-01"></a>

### 4.1 EV-BIK-01 자전거 자산 변경

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
| --- | --- | --- | --- | --- |
| {tenantId}.bike.asset-changed<br>{tenantId}.bike.asset-changed-bulk | bikeNo | 1 | F-BIK-01·07 등록, F-BIK-03 단말 변경·만료 정리, F-BIK-04·06 사유·상태·순번 변경 및 재통지 | 지역 Rental, 중앙 Simulator |

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
| --- | --- | --- | --- |
| bikeNo | string | Y | 식별번호, 메시지 키와 같음 |
| tenantId | string | Y | 소속 지자체 번호, 봉투와 같음 |
| bikeVersion | integer | Y | 자전거별 버전. 1부터 증가하는 정수 |
| operationStatus | string | Y | ACTIVE, INSPECTION, DEVICE_CHECK |
| currentPublicKey | string | Y (null 허용) | 현재 단말 공개키(Base64 44자). 최초 연결 전이나 현재 키를 단독 차단한 뒤에는 null |
| previousPublicKey | string | Y (null 허용) | 일반 교체의 유효한 직전 공개키, 없으면 null |
| previousKeyExpiresAt | string | Y (null 허용) | 교체 시 기록한 만료 시각. 직전 키와 함께만 값이 있음 |
| reasons | object[] | Y | 반영 이력이 있는 사유·근거별 최근 상태와 순번 전체. 이력 없으면 빈 배열 |
| reasons[].reasonType | string | Y | 1장의 사유 코드 |
| reasons[].basisId | string | Y (null 허용) | UNRECOVERED만 1장의 근거 번호(40자 이하). 그 외 null |
| reasons[].appliedSeq | integer | Y | 해당 범위의 마지막 반영 순번. 양의 정수 |
| reasons[].active | boolean | Y | 현재 미해결이면 true. 해제·먼저 해제·순번만 반영해 미지정인 경우 false |

F-BIK-07만 대량 토픽을 사용한다. 두 토픽에서 식별번호별 큰 버전만 반영한다. 버전은 신규 1부터 시작해 공개키·운영 상태·사유·반영 순번이 바뀐 한 건마다 1씩 올린다. 종류 수정에는 버전을 올리거나 이벤트를 보내지 않는다. F-BIK-04 E3의 공개키 미반영과 F-BIK-06 E7의 동일 순번 재요청은 현재 버전을 그대로 보낸다.

미회수 전환은 근거 번호별 순번을 각각 전송한다. 근거 하나의 해제가 다른 근거를 해제하지 않는다. Rental은 이미 반영한 버전이어도 해당 순번의 확인에 사용할 수 있다. 기한이 지난 직전 키는 정리 이벤트보다 먼저 제외한다. Simulator는 현재 키만 연결에 쓴다.

분실·탈취 교체의 EV-BIK-01은 새 currentPublicKey만 담고 previousPublicKey와 previousKeyExpiresAt을 모두 null로 보낸다. 지문과 중단 시각·사유는 Bike에만 남긴다. Rental은 더 큰 버전을 반영할 때 기존 두 키를 사본에서 제외하며 이미 처리한 기록은 유지한다(D-RNT-105). 단독 차단은 API-BIK-20 기준으로 유효한 키 전체를 다시 내보낸다. 현재가 없으면 currentPublicKey, previousPublicKey, previousKeyExpiresAt 모두 null이다. 이미 제외된 HELD 키의 영구 차단만으로는 보내지 않는다.

```json
{
  "eventId": "019b38ab-3ec1-7abc-a123-000000000201",
  "eventType": "EV-BIK-01",
  "schemaVersion": 1,
  "occurredAt": "2026-12-18T14:00:00+09:00",
  "tenantId": "001",
  "payload": {
    "bikeNo": "001-000123",
    "tenantId": "001",
    "bikeVersion": 4,
    "operationStatus": "INSPECTION",
    "currentPublicKey": "11qYAYKxCrfVS/7TyWQHOg7hcvPapiMlrwIaaPcHURo=",
    "previousPublicKey": "PUAXw+hDiVqStwqnTRt+vJyYLM8uxJaMwM1V8Sr0Zgw=",
    "previousKeyExpiresAt": "2026-12-19T14:00:00+09:00",
    "reasons": [
      {
        "reasonType": "BREAKDOWN_REPORT",
        "basisId": null,
        "appliedSeq": 3,
        "active": true
      },
      {
        "reasonType": "UNRECOVERED",
        "basisId": "001-019b38ab-3ec1-7abc-a123-000000000031",
        "appliedSeq": 2,
        "active": false
      }
    ]
  }
}
```

<a id="ev-bik-02" name="ev-bik-02"></a>

### 4.2 EV-BIK-02 정비센터 변경

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
| --- | --- | --- | --- | --- |
| {tenantId}.bike.maintenance-center-changed | centerId | 1 | F-BIK-05 센터 등록 또는 실제 변경 | 지역 Field Ops |

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
| --- | --- | --- | --- |
| centerId | string | Y | 정비센터 번호 UUIDv7 |
| tenantId | string | Y | 소속 지자체 번호 |
| centerName | string | Y | 정비센터 이름 |
| address | string | Y | 소재지 주소 |
| latitude | number | Y | 위도, −90~90도, 소수 7자리 이내 |
| longitude | number | Y | 경도, −180~180도, 소수 7자리 이내 |
| useStatus | string | Y | ENABLED 사용, DISABLED 사용 중지 |
| centerVersion | integer | Y | 센터별 버전, 1부터 증가하는 정수 |

센터별로 큰 버전만 반영한다. 중지 상태도 전달한다. 대여소 일일 대조에서 API-BIK-18·19로 누락을 복구한다.

```json
{
  "eventId": "019b38ab-3ec1-7abc-a123-000000000202",
  "eventType": "EV-BIK-02",
  "schemaVersion": 1,
  "occurredAt": "2026-12-18T14:00:00+09:00",
  "tenantId": "001",
  "payload": {
    "centerId": "019b38ab-3ec1-7abc-a123-000000000051",
    "tenantId": "001",
    "centerName": "강변정비센터",
    "address": "가람시 강변로 12",
    "latitude": 37.53125,
    "longitude": 127.02045,
    "useStatus": "ENABLED",
    "centerVersion": 1
  }
}
```

<a id="ev-bik-03" name="ev-bik-03"></a>

### 4.3 EV-BIK-03 고장 신고 사유 해제

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
| --- | --- | --- | --- | --- |
| {tenantId}.bike.breakdown-report-cleared | bikeNo | 1 | F-BIK-04 완료 또는 부분 해결로 고장 신고 사유를 실제 해제 | 지역 Report |

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
| --- | --- | --- | --- |
| bikeNo | string | Y | 고장 신고 사유를 해제한 식별번호 |
| submittedAt | string | Y | 관리자의 정비 결과 최초 제출 시각(KST) |

정비 번호가 없어도 보낸다. [Report F-RPT-07 회수 종결 결과 반영](../report/Report_API명세서.md#5-받는-이벤트)은 같은 자전거의 미종결 고장 신고 중 제출 시각보다 먼저 접수된 건만 종료한다. 시각이 같은 신고는 유지한다. 재전달 시에도 자전거와 제출 시각을 고정한다.

```json
{
  "eventId": "019b38ab-3ec1-7abc-a123-000000000203",
  "eventType": "EV-BIK-03",
  "schemaVersion": 1,
  "occurredAt": "2026-12-18T14:00:00+09:00",
  "tenantId": "001",
  "payload": {
    "bikeNo": "001-000123",
    "submittedAt": "2026-12-18T13:59:00+09:00"
  }
}
```

<a id="ev-com-01" name="ev-com-01"></a>

### 4.4 EV-COM-01 운영 경보 요청

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
| --- | --- | --- | --- | --- |
| {tenantId}.bike.ops-alert-requested | causeId | 1 | F-BIK-04 E2·E3·E7, F-BIK-06 E2·E4, F-BIK-09 E2 | 중앙 Notification의 ROOT 운영 채널 |

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
| --- | --- | --- | --- |
| alertType | string | Y | BIK_REPAIR_DELAY 정비 반영 지연·요청 오류, BIK_INVALID_RELEASE 잘못된 해제, BIK_UNKNOWN_BIKE 미등록 자전거, BIK_BAD_INTAKE 입고 오류 |
| target | string | Y | ROOT 고정 |
| occurredAt | string | Y | 경보 조건을 처음 충족한 시각 |
| validUntil | string | Y | Bike가 최초 경보 요청 시각에서 24시간 뒤로 고정. 이 시각부터 Notification은 발송하지 않으며 재전송으로 연장하지 않음 |
| priority | string | Y | URGENT 긴급. 공통 설계 10.3의 `URGENT`·`NORMAL`·`BULK` 중 하나 |
| causeId | string | Y | 같은 원인에 한 번만 부여한 UUIDv7 |
| businessId | string | Y | 정비 번호, 식별번호 또는 입고 번호. 입고 번호 누락 시 원본 이벤트 번호 |
| params | object | Y | 경보 문구에 필요한 값만 포함 |
| params.tenantId | string | Y | 처리 지역, 봉투와 동일 |
| params.reasonType | string | 조건부 | 잘못된 해제·미등록 자전거 요청의 사유 코드 |
| params.requestSeq | integer | 조건부 | 해당 요청의 지정 순번, 양의 정수 |

같은 지역·경보 유형에서 정비 지연은 정비 번호, 점검 오류 두 종류는 자전거 식별번호·사유·지정 순번, 입고 오류는 입고 번호(없으면 원본 이벤트 번호)로 원인을 묶는다. 정비 완료 요청을 Rental이 사본에 없는 자전거로 거절한 `BIK_UNKNOWN_BIKE`와 400·409로 거절한 `BIK_REPAIR_DELAY`는 정비 번호로 묶는다(F-BIK-04 E7). 점검 오류 두 종류에만 params.reasonType과 params.requestSeq를 함께 넣는다. 재전송해도 원인 번호와 발송 기한을 바꾸지 않는다. 400·409는 1시간을 기다리지 않고 즉시 요청한다. 같은 정비 번호로 이미 지연 경보를 요청했으면 같은 유형의 경보를 추가하지 않는다(D-BIK-43).

`URGENT`와 최초 요청 후 24시간은 Bike의 발신 기준이다. ROOT 운영 채널의 적용 여부는 부록에서 별도로 확인한다. [Notification 5.4 운영 경보 요청](../notification/Notification_API명세서.md#54-운영-경보-요청ev-com-01) 기준으로 ROOT 운영 채널에만 보낸다. 개인 명단과 개인정보를 담지 않으며 경보 발송을 기다리느라 업무 처리를 중단하지 않는다.

```json
{
  "eventId": "019b38ab-3ec1-7abc-a123-000000000204",
  "eventType": "EV-COM-01",
  "schemaVersion": 1,
  "occurredAt": "2026-12-18T14:00:00+09:00",
  "tenantId": "001",
  "payload": {
    "alertType": "BIK_REPAIR_DELAY",
    "target": "ROOT",
    "occurredAt": "2026-12-18T14:00:00+09:00",
    "validUntil": "2026-12-19T14:00:00+09:00",
    "priority": "URGENT",
    "causeId": "019b38ab-3ec1-7abc-a123-000000000208",
    "businessId": "001-000037",
    "params": {
      "tenantId": "001"
    }
  }
}
```

## 5. 받는 이벤트

컨슈머 그룹은 `bike-{tenantId}`다. 지역 001의 예는 `bike-001`이다. 공통 봉투의 eventId 중복을 먼저 걸러낸 뒤 업무별 비교 기준을 적용한다. 같은 eventId에 대한 전달 재시도와 새 이벤트로 받은 같은 지정 순번을 구별한다. 처리 실패 시 1초·5초·30초·5분 간격으로 최대 10회 재시도한 뒤 실패 토픽(DLQ)으로 보낸다. 필드 이름과 토픽은 발행자 문서 4장의 것이고 사용하는 항목만 적었다. 지역은 봉투의 `tenantId`로 확인한다.

| 이벤트·원본 링크 | 발행 서비스 | 사용하는 필드 | 중복·순서 판정 | 처리 기능·누락 복구 |
| --- | --- | --- | --- | --- |
| [EV-RNT-10 사용 제한 지정·해제 요청](../rental/Rent_API명세서.md#ev-rnt-10) · 토픽 `{tenantId}.rental.bike-restriction-requested`, 키 `bikeNo` | 지역 Rental | `bikeNo`, `reasonType`(1.1의 사유 코드와 같은 일곱 값), `action`(`SET` 지정·`CLEAR` 해제), `setSeq`, `basisId`(`UNRECOVERED`일 때만), `occurredAt`(payload의 업무 발생 시각) | 자전거·사유별로 `setSeq`를 비교하고 미회수 전환만 같은 `basisId` 안에서 비교한다. 과거 순번 무시, 같은 순번은 EV-BIK-01 재통지 | F-BIK-06 점검·단말 확인 사유 적용. 반영한 순번은 EV-BIK-01의 `reasons[].appliedSeq`로 돌려준다. 결과 미반영 시 Rental이 같은 순번으로 다시 요청한다. |
| [EV-FOP-02 정비센터 입고 완료](../field-ops/FieldOps_API명세서.md#ev-fop-02) · 토픽 `{tenantId}.field-ops.center-intake-completed`, 키 `bikeNo` | 지역 Field Ops | `tenantId`, `intakeId`, `bikeNo`, `centerId`, `completedAt` | `intakeId`당 한 작업. 같은 번호이면 나머지 네 값 대조 | F-BIK-09 정비 작업 생성. 증빙 마감 시 `intakeId`가 Field Ops의 원본 조회용 참조를 겸한다. 별도 증빙 필드는 받지 않는다(Field Ops D-FOP-20). 저장 실패 시 같은 입고 번호로 재처리한다. 정상 자전거 하차에는 작업을 만들지 않는다. 처리 중 Rental을 다시 호출하지 않는다. |
| [EV-TNT-02 지자체 상태 변경](../tenant/Tenant_API명세서.md#ev-tnt-02) · 토픽 `central.tenant.status-changed`, 키 `tenantId` | 중앙 Tenant | `tenantId`, `changeType`(`SCHEDULE`·`REPLACE`·`CANCEL`·`APPLY`), `changeNo`, `previousAppliedNo`, `appliedNo`, `operationStatus`, `flags.isAssetRegistrationAllowed`, `appliedAt`, `terminationType`, `endedAt`, `closedReservationNo`, `reservation.reservationNo`·`targetStatus`·`flags`·`effectiveAt` | 자기 지역의 예정은 더 큰 `changeNo`만, 현재 상태는 `APPLY`의 더 큰 `appliedNo`만 따로 반영한다. 다음 예정보다 늦게 온 `APPLY`도 현재 상태에는 반영한다. `appliedNo`로 종료 중복 처리를 막는다. | F-BIK-10 지자체 상태 변경 반영. 예약은 최대 한 건이고 `SCHEDULE`·`REPLACE`·`CANCEL` 모두 `reservation`으로 통째로 바꾼다(null이면 비움). `closedReservationNo`가 사본의 예약 번호와 같은지는 반영 조건이 아니며 불일치·미보유는 기록만 한다(D-BIK-42). `APPLY`에서만 현재 상태를 바꾼다. `APPLY`의 `previousAppliedNo`가 사본의 현재 적용 번호와 다르면 변경 누락으로 본다. 누락은 3.8의 API-TNT-29로 대조한다. |

## 6. 오류 코드 전체

200의 행별 코드는 `data.rows[].failureReason`에만 넣는다. HTTP 오류는 `code`·`message`·`requestId`로 답한다. 인증·라우팅 오류는 [Gateway API 명세서 2.1](../gateway/Gateway_API명세서.md#21-gateway가-직접-답하는-응답)에 따르며 Bike 코드를 붙이지 않는다. 세션 없음·만료는 401, 역할·소속 위반은 403, 지역 누락·형식 오류는 400, 미등록 지역은 404, 철거된 지역은 410이다(F-BIK-01 E2·F-BIK-02 E2). 한도가 적용되는 요청의 초과는 429다. 내부 예외 내용과 다른 지역의 데이터는 노출하지 않는다.

```json
{
  "code": "BIK_PREVIOUS_KEY_ACTIVE",
  "message": "2026-12-19T14:00:00+09:00부터 일반 교체가 가능합니다.",
  "requestId": "019b38ab-3ec1-7abc-a123-000000000081"
}
```

### 6.1 HTTP 오류와 행별 사유 코드

| 코드 | HTTP | 시민·호출자 안내 | API·예외 | 재시도 |
| --- | --- | --- | --- | --- |
| BIK_TYPE_CONFLICT | 409 | 자전거 종류가 변경되었습니다. | API-BIK-04 F-BIK-02 E1 | 상세를 다시 조회하고 확인 후 수정 |
| BIK_INVALID_BIKE_TYPE | 400 | 일반형 또는 전기형을 선택해 주세요. | API-BIK-01 F-BIK-01 E5<br>API-BIK-04 F-BIK-02 E1 | 종류 수정 |
| BIK_KEY_CONFLICT | 409 | 처음 요청한 내용과 다릅니다. | API-BIK-01 F-BIK-01 E4<br>API-BIK-07 F-BIK-03 E5<br>API-BIK-11 F-BIK-05 E1<br>API-BIK-20 F-BIK-03 E5 | 원문 확인 후 새 작업만 새 키 사용 |
| BIK_REGISTRATION_BLOCKED | 409 | 현재 자전거를 등록할 수 없습니다. | API-BIK-01 F-BIK-01 E2 | 상태 확인 후 새 요청 |
| BIK_TENANT_UNAVAILABLE | 503 | 지자체 정보를 확인할 수 없습니다. 잠시 후 다시 시도해 주세요. | API-BIK-01 F-BIK-01 E3 | 자동 재시도 없이 관리자가 같은 키·내용으로 재요청 |
| BIK_INVALID_REQUEST | 400 | {필드명} 입력을 확인해 주세요. | API-BIK-01~21 · 각 API 입력 검증 | 입력 수정 |
| BIK_ACCESS_DENIED | 403 | 해당 지역에서 이 작업을 할 수 없습니다. | API-BIK-01~21 · 각 API의 권한·소속 조건 | 권한·대상 확인 |
| BIK_INVALID_CURSOR | 400 | 첫 페이지부터 다시 조회해 주세요. | API-BIK-02 F-BIK-02 목록 조건<br>API-BIK-05 F-BIK-02 목록 조건<br>API-BIK-08 F-BIK-04 1단계<br>API-BIK-10 F-BIK-05 A2<br>API-BIK-15 F-BIK-07 A1<br>API-BIK-16 F-BIK-08 목록 조건 | 커서 생략 |
| BIK_NOT_FOUND | 404 | 대상을 찾을 수 없습니다. | API-BIK-03 F-BIK-02 E2<br>API-BIK-04 F-BIK-02 E2<br>API-BIK-06 F-BIK-02 E2<br>API-BIK-07 F-BIK-03 E1<br>API-BIK-08 F-BIK-04 사전 조건<br>API-BIK-09 F-BIK-04 사전 조건<br>API-BIK-12 F-BIK-05 E1<br>API-BIK-20 F-BIK-03 E1<br>API-BIK-21 F-BIK-04 사전 조건 | 해당 지역에서 다시 조회 |
| BIK_IMMUTABLE_FIELD | 400 | 자전거 종류만 수정할 수 있습니다. | API-BIK-04 F-BIK-02 E1 | 허용 필드만 제출 |
| BIK_BINDING_CONFLICT | 409 | 최신 단말 연결을 확인해 주세요. | API-BIK-07 F-BIK-03 E1<br>API-BIK-20 F-BIK-03 E1 | 최신 정보로 새 요청 |
| BIK_KEY_REVOKED | 409 | 사용이 중단된 공개키입니다. | API-BIK-07 F-BIK-03 E1 | 새 공개키로 새 요청 |
| BIK_SETUP_FAILED | 409 | 단말에 식별번호를 다시 설정해 주세요. | API-BIK-07 F-BIK-03 E2 | 일반 설정은 같은 키로 재시도. 분실·탈취 시 새 키로 API-BIK-20 호출 |
| BIK_PREVIOUS_KEY_ACTIVE | 409 | 이전 키 만료 시각부터 다시 교체할 수 있습니다. | API-BIK-07 F-BIK-03 E4 | 메시지에 표시한 만료 시각부터 새 키 |
| BIK_TASK_MISMATCH | 409 | 선택한 작업의 자전거와 센터를 확인해 주세요. | API-BIK-09 F-BIK-04 E1 | 작업 재확인 |
| BIK_SUBMISSION_CONFLICT | 409 | 기존 제출 내용과 작업 상태를 확인해 주세요. | API-BIK-09 F-BIK-04 E5 | API-BIK-21 재조회. E7 확인 번호 불일치도 자동 재제출 금지 |
| BIK_INVALID_SELECTION | 409 | 최신 점검 사유를 다시 선택해 주세요. | API-BIK-09 F-BIK-04 E6 | 전체 거절, 목록 재조회 후 새 제출 |
| BIK_CENTER_CONFLICT | 409 | 정비센터 정보를 다시 확인해 주세요. | API-BIK-12 F-BIK-05 E1 | 센터 목록 확인 |
| BIK_IMPORT_CONFLICT | 409 | 기존 작업과 요청이 일치하지 않습니다. | API-BIK-13 F-BIK-07 E5<br>API-BIK-14 F-BIK-07 E5<br>API-BIK-15 F-BIK-07 E5 | 원본 및 기존 결과 확인 |
| BIK_IMPORT_BLOCKED | 409 | 추가 등록이 차단됐습니다. | API-BIK-13 F-BIK-07 E1<br>API-BIK-14 F-BIK-07 E1 | 기존 작업 결과만 조회 |
| BIK_IMPORT_UNAVAILABLE | 503 | 작업 상태를 확인할 수 없습니다. | API-BIK-13 F-BIK-07 E3<br>API-BIK-14 F-BIK-07 E3<br>API-BIK-15 F-BIK-07 E3 | 복구 후 같은 작업의 결과 확인 |
| BIK_BATCH_TOO_LARGE | 400 | 한 번에 5,000행까지 접수합니다. | API-BIK-13·14 F-BIK-07 E5 | 최초 전송 전 분할. 재개는 앞 순번 대조 후 새 순번으로 분할, 접수된 집합 변경 금지 |
| BIK_INTERNAL_AUTH_REQUIRED | 401 | 내부 인증이 필요합니다. | API-BIK-13~19 · 공통 규격 3장 | 서비스 인증 확인 |
| BIK_RESUME_UNAVAILABLE | 409 | 재개할 수 있는 행인지 확인해 주세요. | API-BIK-14 F-BIK-07 A2 | 결과 전체 대조 후 원인이 해소된 미등록 행만 새 순번으로 요청 |
| BIK_RESULT_CHANGED | 409 | 작업 결과가 갱신됐습니다. | API-BIK-15 F-BIK-07 A1 | 누적 결과를 버리고 처음부터 |
| BIK_PUBLIC_KEY_CONFLICT | 200 | 해당 행의 단말 공개키가 사용 중이거나 재사용 보류 중입니다. | API-BIK-15 F-BIK-07 E2 | 충돌 해소 후 해당 행 재개 |
| BIK_ROW_KEY_REVOKED | 200 | 해당 행의 단말 공개키는 사용할 수 없습니다. | API-BIK-15 F-BIK-07 E2 | 같은 키로 재개 불가 |
| BIK_WRITE_BLOCKED | 200 | 추가 등록이 차단됐습니다. | API-BIK-15 F-BIK-07 E1 | 결과만 확인 |
| BIK_ROW_HELD | 200 | 등록 결과를 확인 중입니다. | API-BIK-15 F-BIK-07 E3 | 확인 후 재조회 |
| BIK_SNAPSHOT_UNAVAILABLE | 503 | 사본 대조 자료를 읽을 수 없습니다. | API-BIK-16 F-BIK-08 E1<br>API-BIK-17 F-BIK-08 E1<br>API-BIK-18 F-BIK-08 E1<br>API-BIK-19 F-BIK-08 E1 | 기존 사본 유지, 호출자 정책에 따라 재조회 |
| BIK_TOO_MANY_BIKES | 400 | 자전거를 500대 이하로 나눠 주세요. | API-BIK-17 F-BIK-08 E3 | 분할 조회 |

### 6.2 성공 응답·작업 결과 및 이벤트 예외

처리 상태·행별 실패 사유는 각 API의 응답 필드에서 확인한다. 내부 이벤트는 응답을 만들지 않는다.

| 코드 | HTTP | 시민·호출자 안내 | API·예외 | 재시도 |
| --- | --- | --- | --- | --- |
| 최초 확정 결과 | 201 또는 최초 거절 | 기존 번호 또는 최초 거절을 유지한다. | API-BIK-01 · F-BIK-01 E1 | 추가 등록 없음 |
| SAVED | 200 | 발행 실패 시 단말 가동을 보류한다. | API-BIK-07 · F-BIK-03 E3 | 아웃박스만 재전송 |
| VERIFYING · NO_REPLY | 202 | 응답이 없거나 Rental이 일시 충돌(CONFLICT)을 반환하면 결과 확인을 계속한다. 새 점검 사유가 생겨도 부분 해결로 끝내지 않는다. | API-BIK-09 · F-BIK-04 E2 | 같은 정비 번호의 결과부터 확인 |
| PROCESSING · KEY_PENDING / LIMIT_PENDING | 202 | 키 미반영이면 EV-BIK-01 재통지. 두 경우 모두 재요청 직전 해제 범위를 다시 검사한다. | API-BIK-09 · F-BIK-04 E3 | 다른 점검이 남으면 PARTIAL로 끝내고, 아니면 같은 번호로 재요청 |
| REJECTED · NOT_IN_MAINTENANCE | 200 | Rental에서 정비 중이 아님을 확인했다. 사유는 유지한다. | API-BIK-09 · F-BIK-04 E4 | 마감 전 작업만 새 제출 |
| REJECTED · BIKE_NOT_REGISTERED / RENTAL_REQUEST_ERROR | 200 | Rental 사본에 없는 자전거이거나 Rental이 요청을 400·409로 거절했다. 사유는 유지하고 ROOT 운영 경보를 요청한다. | API-BIK-09 · F-BIK-04 E7 | 자동 재요청 없음. 사본 반영 또는 ROOT 조치 확인 후 직전 거절 번호를 붙여 마감 전 작업만 새 제출 |
| BLOCKED | 200 | 대기 행은 중지하고 이미 시작한 쓰기는 결과를 보존한다. | API-BIK-15 · F-BIK-07 E1 | 결과만 확인 |
| FAILED · BIK_PUBLIC_KEY_CONFLICT | 200 | 단말 공개키 중복·재사용 보류로 해당 행만 실패했다. | API-BIK-15 · F-BIK-07 E2 | 충돌 해소 후 해당 행 재개 |
| FAILED · BIK_ROW_KEY_REVOKED | 200 | 분실·탈취로 영구 차단한 키가 있는 행만 실패했다. | API-BIK-15 · F-BIK-07 E2 | 같은 키로 재개 불가 |
| 응답 유실 | — | 실패로 확정하지 않는다. | API-BIK-13·14·15 · F-BIK-07 E4 | 결과 확인 후 허용된 누락분만 재전송 |
| 대상 제외 | 200 | 다른 지역 번호는 제외한다. | API-BIK-16~19 · F-BIK-08 E2 | 해당 지역 확인 |
| 대상 없음 | 200 | 없는 자전거는 제외하고 단말만 없으면 키가 null인 자전거를 반환한다. | API-BIK-17 · F-BIK-08 E4 | 임의 삭제·생성 금지 |
| LTE 해제 | — | LTE 이상만 풀고 나머지 점검 유지 | EV-RNT-10 · F-BIK-06 E1 | 추가 요청 없음 |
| 해제 판정 | — | 단말 회복 또는 정상 반납 정정의 해당 대여만 해제한다. 먼저 도착한 정정 해제도 기록하고 그 근거를 다시 지정하지 않는다. 그 외 해제는 경보 후 순번만 기록한다. 근거가 빠졌으면 그 요청 순번만 따로 보존한다. | EV-RNT-10 · F-BIK-06 E2 | 정상 정정 경보 없음 |
| 과거 고장 | — | 신고·발견 시각이 마지막 완료 작업의 입고 시각보다 이르면 순번만 갱신하고 EV-BIK-01을 보낸다. 같은 시각부터는 점검 대상이다. | EV-RNT-10 · F-BIK-06 E3 | 추가 요청 없음 |
| 미등록 자전거 | — | 운영 경보 후 처리 완료로 기록 | EV-RNT-10 · F-BIK-06 E4 | 반복 처리 없음 |
| 과거 순번 | — | 순번·사유·버전 유지, 발행 없음 | EV-RNT-10 · F-BIK-06 E5 | 무시 |
| 저장 실패 | — | 같은 사유와 근거의 순번으로 다시 비교 | EV-RNT-10 · F-BIK-06 E6 | 5장 재시도 |
| 같은 순번 | — | 변경 없이 현재 EV-BIK-01만 재발행 | EV-RNT-10 · F-BIK-06 E7 | 버전 유지 |
| 입고 중복 | — | 기존 작업을 다시 열지 않는다. | EV-FOP-02 · F-BIK-09 E1 | 무시 |
| 입고 오류 | — | 필수값 누락·미등록 자전거 또는 센터·소속 불일치·기존 입고와 충돌 시 경보 후 종료한다. | EV-FOP-02 · F-BIK-09 E2 | 기존 작업 보존 |
| 입고 저장 실패 | — | 같은 입고 번호를 유지한다. | EV-FOP-02 · F-BIK-09 E3 | 5장 재시도 |
| 대상 외 통지 | — | 타 지역·과거·중복·종료된 번호의 재활성 무시 | EV-TNT-02 · F-BIK-10 E1 | 종료 번호 재사용 금지 |
| 사본 저장 실패 | — | 저장과 최종 미등록 판단을 보류한다. | EV-TNT-02 · F-BIK-10 E2 | 같은 변경 재처리 |
| 종료 지연 확인 | — | 실제 종료 시각과 차단 시작을 구분하고 즉시 추가 등록을 차단한다. | EV-TNT-02·원본 대조 · F-BIK-10 E3 | 기존 결과 보존 |
| 변경 누락 의심 | — | 예정의 현재 적용 번호 또는 확정의 직전 적용 번호가 불일치한다. 최신 종료 확정은 즉시 차단한다. | EV-TNT-02 · F-BIK-10 E4 | 원본 대조. 교체·취소만으로는 재조회하지 않음 |
| 원본 확인 불가 | — | 필수값 누락·무응답이면 사본·차단 이력을 유지하고 해당 작업만 보류한다. | 원본 대조 · F-BIK-10 E5 | API-TNT-29로 재확인 |

## 7. 미정

| 질문 | 영향받는 API·이벤트 | 협의 대상 | 확정 시점 |
| --- | --- | --- | --- |
| API-BIK-07 성공은 단말 연결 저장을 뜻한다. 관리자는 가동을 재개하기 전에 EV-BIK-01 자전거 자산 변경 이벤트의 발행 완료를 어디에서 어떻게 확인할 것인가? | API-BIK-07, EV-BIK-01 | 운영·관리자 웹 | 미정 |
| <a id="bike-device-region"></a>[#267](https://github.com/MoDuTa/backend/issues/267) 공통 배정 원장을 어느 서비스가 맡고 누가 관리할 것인가? [기능명세서 5.2](Bike_기능명세서.md#52-미정)의 타 지역 사용 이력 대조와 [#281](https://github.com/MoDuTa/backend/issues/281)의 키 교체 시 순번 기준을 어떻게 적용할 것인가? | API-BIK-07·13·14·15·20, EV-BIK-01 | Bike·Rental·Simulator·Integration | 여러 지자체에 단말을 배정하기 전 |

**지자체 간 단말 재연결 차단 절차(안)** · 현행 응답 계약은 유지한다. 아래는 공통 배정 원장을 조회하는 안이다. 타 지역 이력이 확실하면 미배정이나 불일치보다 우선한다. API-BIK-07은 `deviceId`와 공개키 지문을 각각 확인한다. API-BIK-13·14는 최초 행의 `devicePublicKey`로 지문을 계산한다. CSV에 단말 번호가 없으므로 원장에서 지문과 실물 단말이 연결돼야 해당 단말의 이력을 알 수 있다.

| 소속 확인 결과 | API-BIK-07 직접 연결·교체 | API-BIK-13 일괄 등록·14 미등록 행 재개 |
|---|---|---|
| 공개키 또는 실물 단말의 타 지역 사용 이력 확인 | 409 최종 거절. “다른 지자체에서 사용한 단말입니다. 소속 단말을 확인해 주세요.” | 해당 행만 `REJECTED`로 확정한다. 타 지역 사용 사유를 남기고 다른 행은 계속 처리한다. |
| 미배정·번호와 지문 불일치·지문에 연결된 단말을 찾지 못함 | “단말 소속을 확인할 수 없습니다.”라고 안내한다. 최종 결과로 저장하지 않고 배정 정보 정정 후 같은 요청 키와 같은 내용으로 재판정한다. | 자산을 쓰기 전에 해당 행만 `FAILED`로 확정하고 배정 확인이 필요하다는 사유를 남긴다. |
| 원장 조회 장애 | 503 일시 오류. 복구 뒤 같은 요청 키와 같은 내용으로 재판정한다. | 자산을 쓰기 전이면 해당 행을 `FAILED`로 확정하고 조회 장애 사유를 남긴다. |
| 해당 지역 배정 확인, 타 지역 사용 이력 없음 | 기존 연결과 D-BIK-11·39를 검사한다. | 최초 등록과 재개 모두 저장 직전에 지역 내 중복과 사고 키를 다시 검사한다. |

- **결과와 재개** · API-BIK-15의 `failureReason`으로 타 지역 사용·배정 확인 필요·조회 장애를 구분한다. `FAILED`는 이번 시도의 실패가 확정됐다는 뜻이다. 종료 차단 이력 등 저장 근거가 미확정이면 기존대로 `HELD`이며 API-BIK-14에 넣지 않는다. Integration은 실패·거절된 미등록 행 중 원인이 해소된 행만 골라 Tenant의 등록 허용을 확인한 뒤 기존 작업의 새 `resumeSeq`로 보낸다. Bike는 소속을 다시 대조한다. 타 지역 사용이 확인된 키는 같은 원본으로 재개하지 않는다. 공개키를 바꾸려면 정정본으로 제출한다.
- **중복과 차단** · 이미 확정한 동일 요청은 기존 결과를 반환한다. 소속 확인을 통과하지 못하면 자전거·연결·버전을 바꾸지 않고 EV-BIK-01을 발행하지 않는다. 타 지역명이나 다른 단말 정보는 응답에 넣지 않는다. 원장 장애 중에도 API-BIK-20 사고 키 단독 차단은 진행한다.
- **추가 협의** · 자기 지역의 배정 목록만 복사하면 목록에 없는 키의 타 지역 사용 여부를 알 수 없다. 이 경우에는 미배정과 구분하지 않고 소속 미확인으로 처리하는 안이다. 원장 조회와 지역 사본 중 어떤 방식을 쓸지, 판정 유효기간, 오류·사유 코드, Integration이 원인 해소를 확인할 방법을 합의한 뒤 구현과 계약 시험을 진행한다.

## 부록. 후속 작업과 검증

- **Bike 발신 기준(파트 확정)** · EV-COM-01의 `priority`는 `URGENT`, `validUntil`은 최초 경보 요청 시각에서 24시간 뒤다. 재발행해도 기한을 연장하지 않는다. 경보 종류와 ROOT 전용 전달은 [Notification 5.4](../notification/Notification_API명세서.md#54-운영-경보-요청ev-com-01)와 일치한다.
- **Notification·운영 후속 확인** · 경보 연동 검증 전에 ROOT 운영 채널이 위 긴급도와 전달 기한을 그대로 적용하는지 확인한다. 기본 채널 장애 시 보조 채널로 전환하는 기준은 Notification의 제안(D-NTF-44)이다.
- **Rental 실측** · [Rental API-RNT-11 단말 사건 기록 수신](../rental/Rent_API명세서.md#api-rnt-11)의 F-RNT-03 자전거 반납 판정에서 약 5m에 해당하는 비콘 수신 세기와 GPS 수평 오차·대여소 기준 거리(각각 50m·100m 제안)를 실측 후 조정한다. 단말 전송 항목과 반납 계산 방식은 R-BIK-04를 따른다. Bike 서버는 이 값을 받거나 반납을 판정하지 않는다.

<a id="bik-device-contract" name="bik-device-contract"></a>

### 단말 연동 기준

**누가 어떤 값을 전달하나**

앱은 [API-SIM-13~15](../simulator/Simulator_API명세서.md#api-sim-13)를 통해 가상 단말과 통신한다. 앱이 받은 증거는 [API-RNT-04](../rental/Rent_API명세서.md#api-rnt-04)로, 단말이 직접 보내는 사건·상태 보고는 Gateway의 `/device`를 거쳐 지역 Rental로 간다. Bike에 등록하는 단말 공개키는 서명 확인용 Ed25519 키 하나다. 난수와 함께 발급하는 X25519 임시 공개키는 단말 응답으로만 전달한다. Bike는 이 임시 키를 등록하거나 EV-BIK-01로 보내지 않으며 단말 메시지와 앱의 세션 키도 저장하지 않는다.

**단말 번호와 공개키 대조 범위** · 직접 연결·교체는 단말 번호와 공개키를, 파일 최초 연결은 공개키를 해당 지역 안에서 검사한다. 사고 키는 지역 안에서 재연결할 수 없다([Bike ERD 3.3](Bike_ERD.md#33-device_binding), D-BIK-11·39). EV-BIK-01을 받는 Simulator는 현재 공개키 지문으로만 가상 단말을 연결한다(D-SIM-20). 지자체 간 중복이나 사고 이력을 대조할 공통 원본은 정해지지 않았다([7장](#7-미정)).

**서명 대상과 전달 형식** · [Rental API 1.3](../rental/Rent_API명세서.md#13-단말이-서명한-값), R-BIK-04, D-BIK-44

- 보내는 쪽은 JSON을 UTF-8 바이트로 한 번만 만든 뒤 그 바이트에 [Ed25519](https://www.rfc-editor.org/rfc/rfc8032#section-5.1)로 서명한다. `signedPayload`에는 원문 바이트, `signature`에는 64바이트 서명을 각각 [표준 Base64](https://www.rfc-editor.org/rfc/rfc4648#section-4)로 담는다. 줄바꿈 없이 필요한 패딩을 유지한다. 단말의 32바이트 공개키도 같은 Base64 형식이다. API-RNT-11·12는 이 값을 `deviceKey`(44자)로 보낸다. Rental은 단말이 보낸 값과 Bike 사본의 현재 키 또는 만료 전 이전 키가 일치하는지 확인한다.
- 앱은 두 문자열을 그대로 전달한다. 받는 쪽은 `signedPayload`를 풀어 얻은 바이트로 검증한다. JSON을 다시 만들거나 Base64의 글자에 서명하면 서로 다른 값을 검증하게 된다. `sealedRecords`는 예외로, 봉인한 암호문 바이트가 서명 대상이다. Rental이 검증하고 봉인을 풀면 `events[]`가 나온다.
- `permitToken`·`permit`은 Rental이 서명한다. 단말은 자기 지자체의 서버 서명 공개키로 검증하고, 미전송 사건은 같은 지자체의 서버 봉인 공개키로 암호화한다. `serverKeyId`는 서명 키만 가리킨다(D-BIK-23). 단말은 응답·사건·상태 보고에 직접 서명한다. 앱의 `proof`는 [세션 키로 만든 요청 증명](#bik-device-proof)이다.

| 값 | 서명에 포함되는 항목 | 구분 기준 |
| --- | --- | --- |
| 허가 토큰 `permitToken` | `formatVersion`, `purpose`, `bikeNo`, `requestId`, `issueNo`, `serverKeyId` | `RENT`는 대여, `TEMP_UNLOCK`은 임시잠금 해제, `STATUS_CHECK`는 상태 확인 |
| 단말 응답 `deviceResponse` | `purpose`, `bikeNo`, `requestId`, `issueNo`, `deviceNonce`, `ephemeralPublicKey`, `lockState`, `hasSession`, `recentEvents[]`, `bootNo`, `elapsedMs` | `deviceNonce`가 있을 때만 `ephemeralPublicKey`를 함께 서명한다. 상태 확인과 이미 해제를 실행한 요청에는 둘 다 생략한다. 이미 실행한 요청은 `recentEvents[]`에 최근 해제 기록을 담는다. 세션 종료는 `issueNo`도 생략한다. `lockState`는 `LOCKED` 또는 `OPEN`이다. |
| 허가값 `permit` | `purpose`, `bikeNo`, `rentalId`, `requestId`, `deviceNonce`, `sessionKeyEnc`, `sessionValidSeconds`, `ackSeq`, `serverKeyId` | `sessionKeyEnc`는 단말 임시 공개키로 암호화한 세션 키다. 단말은 요청 번호와 난수를 확인하고 세션 키를 복호화한다. 해제 실행과 함께 세션을 교체한다. 복호화에 실패하면 `REJECTED`로 거절하고 잠금을 열지 않으며 이전 세션과 난수, 임시 키를 유지한다(F-SIM-08 허가값으로 잠금 풀기 E7). |
| 개별 사건 `event` | `eventSeq`, `eventType`, `rentalId`, `requestId`, `bootNo`, `elapsedMs`, `content` | 사건별 원문과 서명을 보관해 다시 보낼 때도 동일한 쌍을 쓴다. |
| 미실행 증명 `notExecutedProof` | `purpose`, `bikeNo`, `requestId`, `deviceNonce`, `permitRef`, `bootNo`, `elapsedMs` | 해당 허가값의 단말 난수가 만료되어 실행하지 않았다는 증거다. 사건 순번이 없으며 `kind=NOT_EXECUTED_PROOF`로 전달한다. 연결을 증명할 수 없으면 일반 거절로만 처리한다. |
| [API-RNT-11 사건 묶음](../rental/Rent_API명세서.md#api-rnt-11) | `bikeNo`, `bootNo`, `elapsedMs`, `eventSeqs[]` | 송신 시점의 부팅 번호·경과 시간과 첨부 사건 순번 목록을 서명한다. 개별 사건의 서명도 유지한다. |
| [API-RNT-12 상태 보고](../rental/Rent_API명세서.md#api-rnt-12) | `bikeNo`, `bootNo`, `elapsedMs`, `lockState`, `hasSession`, `batteryPercent`, `gps[]`, `unlockRecords[]`, `beacon`, `otherBeacon`, `eventSeqs[]` | 보고 시점의 부팅 번호·경과 시간을 쓴다. 아래의 요청별 해제 기록, 위치와 비콘 인식 시점도 서명 범위에 포함한다. |

**단말 응답의 난수와 임시 공개키** · [API-SIM-13](../simulator/Simulator_API명세서.md#api-sim-13), Rent D-RNT-171·173

- [API-SIM-13](../simulator/Simulator_API명세서.md#api-sim-13)의 `data.deviceResponse`와 `data.sealedRecords`는 별도 필드다. 해제 실행 전·실행 후 재요청·상태 확인 모두 미전송 사건이 있을 때만 봉인한 사건 묶음을 함께 준다. 앱은 봉인된 원문과 서명을 그대로 Rental에 전달한다.
- 대여·임시잠금 해제 실행 전에는 단말이 난수를 낼 때마다 새 임시 키 쌍을 만든다. `ephemeralPublicKey`는 X25519 공개키 32바이트를 표준 Base64로 인코딩한 44자다. 같은 요청에 다시 발급하면 이전 난수와 임시 키를 버린다. 해제 실행과 재부팅 때도 임시 개인키를 지운다(D-SIM-30).
- 해제를 실행한 요청 번호로 허가 토큰이 다시 오면 이번 토큰의 `issueNo`를 쓴다. 실행 기록은 바꾸지 않고 `recentEvents[]`에 그 요청의 해제 실행과 기록된 결과를 담는다. 이미 실행한 허가값 자체의 재전송은 [API-SIM-14](../simulator/Simulator_API명세서.md#api-sim-14)에서 `REJECTED`로 거절한다.
- 응답에서 생략한 난수와 임시 공개키는 서명 대상에서도 빠진다. `recentEvents[]` 안의 해제 사건은 Rental이 확인해 단말이 원문을 지웠으면 `content.deviceNonce`를 `null`로 둔다. 그 뒤 단말이 재부팅했다면 해당 사건의 `elapsedMs`도 `null`이다(Simulator D-SIM-31).

**사건 종류와 실제 내용** · `eventType`과 `content`

| 사건 코드 | 담는 값 | 해석 |
| --- | --- | --- |
| `UNLOCK_EXEC` | `purpose`, `deviceNonce` | 허가값으로 해제를 실행했다. 열림 여부는 결과에서 확인한다. |
| `UNLOCK_RESULT` | `purpose`, `result`, `deviceNonce` | `OPEN_CONFIRMED`는 열림 확인, `SENSOR_ERROR`는 센서 오류다. 난수 만료로 실행하지 않은 경우는 미실행 증명으로 구분한다. |
| `TEMP_UNLOCK` | `result` | 세션 키로 임시잠금을 해제한 결과다. 두 결과 코드는 위와 같다. |
| `LOCK_RESULT` | `isLeverLocked`, `isSessionDiscarded`, `beacon`, `otherBeacon`, `gps[]` | 레버 값이 거짓이면 잠금 미완료다. 세션 폐기 여부와 반납 판정은 구분한다. |
| `SESSION_END` | `reason` | 앱이 세션 종료를 요청한 사건으로 `content.reason`은 `APP_REQUEST` 하나다. [세션 종료 증거](#bik-device-proof)와 구분한다. |

- **잠금 결과**에는 자기 지자체와 다른 지자체의 대표 비콘을 각각 최대 한 개(`tenantId`, `beaconId`, `rssi`)씩 담고 감지하지 못한 쪽은 `null`로 둔다. 다른 지역 비콘은 안내용이다. 정차 후 잠금 3초 뒤까지 1초마다 잰 `latitude`, `longitude`, `horizontalErrorM` 중 최근 5개까지 보내며, 하나도 없으면 빈 배열이다.
- **10분 주기 상태 보고**의 `gps[]`는 1분 간격 위치와 측정 당시 `elapsedMs`를 담는다. 비콘에는 인식 당시 `bootNo`와 `elapsedMs`를 추가하며 이동하면 이전 인식값을 지운다. `unlockRecords[]`는 각 `requestId`에 대해 `isExecuted`와 `result`(`OPEN_CONFIRMED`·`SENSOR_ERROR`·`NONE`)를 담는다. 실행 후 결과가 아직 없을 수 있다. 센서 오류나 결과 없음만으로 대여 실패를 확정하지 않는다.

**세션 키 요청과 증거 전달 · 확정** (D-BIK-45, F-SIM-09 세션 키 요청 처리, D-RNT-75)

- [API-SIM-15 세션 키 요청](../simulator/Simulator_API명세서.md#api-sim-15)에서 단말은 요청 종류·대여 번호에 연결된 증명을 확인한다. 이미 잠금이 풀렸으면 해제 동작을 반복하지 않고, 끝난 세션을 다시 종료하지 않는다. 같은 잠금 결과는 여러 번 요청해도 원문과 서명이 같다.
- 임시잠금 해제에서 단말이 세션 없음(`NO_SESSION`)으로 답하거나 앱에 키가 없을 때(`KEY_LOST`)만 [API-RNT-07](../rental/Rent_API명세서.md#api-rnt-07)에 해당 사유로 예비 해제를 요청한다(F-RNT-04 A1). 단말이 `SESSION_EXPIRED`로 답하면 해제를 중단하고 현재 대여 상태를 확인하도록 안내한다. 만료를 키 분실이나 세션 없음으로 바꿔 보내지 않는다. `LOCK_RESULT`는 해당 잠금 때 쓴 키로 마지막 잠금 증거만 읽을 수 있다. 이 키로 세션을 되살리거나 다시 열 수 없다. 잠금 결과와 임시잠금 해제 증거는 앱이 `kind=EVENT`로 전달한다.
- 단말은 종료 사건을 [API-RNT-11](../rental/Rent_API명세서.md#api-rnt-11)로 보낸다. 앱에는 서명한 종료 응답을 `evidenceKind=DEVICE_RESPONSE`로 돌려준다. 앱은 [API-RNT-04](../rental/Rent_API명세서.md#api-rnt-04)의 `evidences[].kind`에 이 값을 넣는다. 반납 확인 실패 신고 때는 Report를 거쳐 [API-RNT-29](../rental/Rent_API명세서.md#api-rnt-29)의 `sessionEndEvidence`로 같은 원문과 서명을 전달한다. Rental은 증거를 관리자 확인에만 쓰고 반납 판정·요금 계산에는 쓰지 않는다.

<a id="bik-device-proof" name="bik-device-proof"></a>

### 단말 증명 형식

**앱의 요청 증명** · [API-SIM-15 세션 키 요청](../simulator/Simulator_API명세서.md#api-sim-15), Simulator D-SIM-27

- 앱은 `requestType`, `rentalId`, `proof`를 보낸다. `rentalId`는 [API-RNT-03](../rental/Rent_API명세서.md#api-rnt-03)의 `rentRequestId`다. [API-RNT-08](../rental/Rent_API명세서.md#api-rnt-08)로 다시 허가받아도 임시잠금 해제 요청 번호로 바꾸지 않는다. 앱은 세션 키가 없는 확정 응답으로 보관 중인 키를 덮어쓰지 않는다.
- 새 요청마다 앱이 만든 난수 16바이트와 세션 키로 계산한 HMAC-SHA-256 태그 32바이트를 이어 표준 Base64로 인코딩한다(`proof` 64자). 계산 순서와 입력 바이트는 API-SIM-15를 따른다. 세션 키는 보내지 않는다. Base64 형식이 틀리거나 디코딩한 길이가 48바이트가 아니면 `400 SIM_INVALID_REQUEST`, 태그가 맞지 않으면 `REJECTED`다.
- 임시잠금 해제(`TEMP_UNLOCK`)와 세션 종료(`SESSION_END`)는 실행 전에 대여 번호·난수·요청 종류를 한 번만 기록한다. 응답을 놓친 앱은 같은 `proof`를 보낸다. 단말은 세션 상태를 확인하기 전에 실행 기록을 찾는다. 기록이 남아 있고 요청 종류와 태그가 같으면 세션 종료·만료 뒤에도 재실행 없이 최초 증거를 돌려준다. 같은 난수에 요청 종류나 태그가 다르면 `REJECTED`다.
- Simulator의 [실행 기록 보존 기간](../simulator/Simulator_ERD.md#6-보존과-삭제)은 실행 시각부터 하루(안)다. 기록 삭제 뒤에는 최초 증거 반환을 보장하지 않는다. 잠금 결과 조회(`LOCK_RESULT`)는 실행 기록을 남기지 않고 다음 잠금 전까지 반복할 수 있다.

**미실행 증명과 세션 종료** · [Rent API 1.3](../rental/Rent_API명세서.md#13-단말이-서명한-값), Rent D-RNT-165, Simulator D-SIM-28

- **미실행 증명**의 `permitRef`는 발급한 허가값의 `permit.signature`를 그대로 쓴다(Base64 88자). Rental은 `requestId`, `deviceNonce`, `permitRef`가 모두 해당 허가값과 일치할 때만 증명으로 인정한다.
- **세션 종료 응답**은 허가 토큰 없이 만든다. `purpose`는 `SESSION_END`, `requestId`는 세션을 만든 허가값의 `requestId`다. 대여 승인으로 만든 세션이면 대여 요청 번호, 임시잠금 해제 승인으로 만든 세션이면 임시잠금 해제 요청 번호를 쓴다. `issueNo`, `deviceNonce`, `ephemeralPublicKey`는 응답과 서명 대상에서 모두 뺀다. Rental은 `recentEvents[]`의 `SESSION_END` 사건에 담긴 `rentalId`로 어느 대여의 증거인지 확인한다.
