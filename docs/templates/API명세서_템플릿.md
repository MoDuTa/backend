# 서비스명 API 명세서

> [공통 규격](../공통_API·DB규격.md) 1~6장과 8장을 적용합니다. 복사 후 가상 서비스 EX의 예시를 교체합니다. API마다 2.1 또는 3.1을 반복하고, 이벤트마다 4.1을 반복합니다.

- 담당 · 담당자
- 기준 · 기능명세서 상대 링크 / 커밋 해시 / ERD 링크
- 경로 · 외부 요청의 /api 접두어를 제외한 서비스 경로

## 1. API 목록

기능명세서 부록 B.4와 0.6을 대조합니다. 한 기능의 외부·내부 요청은 별도 번호를 사용합니다. 스케줄은 별도로 적습니다.

| 번호 | 메서드 | 경로 | 호출자 | 기능 | 멱등 키 |
|---|---|---|---|---|---|
| API-EX-01 | GET | /me/example/requests/{requestId} | 시민 본인 | F-EX-01 요청 조회 | 없음 |
| API-EX-02 | POST | /internal/example/requests | 호출 서비스 | F-EX-02 요청 등록 | Idempotency-Key |

## 2. 외부 API

### 2.1 API-EX-01 요청 조회

- GET `/me/example/requests/{requestId}` · F-EX-01 요청 조회 · D-EX-01
- 일반 세션의 본인만 허용합니다. 대상 지자체, 요청 한도와 중복 처리 조건은 해당할 때 명시합니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | requestId | string | Y | 요청 번호 | UUIDv7 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.status | string | N | PENDING 처리 중, DONE 완료 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 404 | EX_REQUEST_NOT_FOUND | 조회 가능한 요청 없음 | F-EX-01 E1 |

```http
GET /me/example/requests/0193d4e7-1da0-7fa4-a501-f4c7b1632001 HTTP/1.1
Authorization: Bearer <access-token>
```

```json
{"data":{"status":"DONE"}}
```

## 3. 내부 API

### 3.1 API-EX-02 요청 등록

- POST `/internal/example/requests` · F-EX-02 요청 등록 · D-EX-02
- 호출 서비스와 허용 지역을 지정합니다. 무응답이면 처리 중으로 유지하고 같은 키·내용으로 재확인합니다. 확정 결과만 재사용합니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Internal-Service | string | Y | 호출자 | 허용 서비스 |
| header | X-Internal-Token | string | Y | 내부 인증 | 공통 규격 3장 |
| header | Idempotency-Key | string | Y | 업무별 요청 키 | 호출자·API 범위 |
| body | sourceId | string | Y | 원 업무 번호 | 발급 규격 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 201 | data.requestId | string | N | 발급한 요청 번호 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 409 | EX_KEY_CONFLICT | 같은 키로 다른 내용 제출 | F-EX-02 E1 |

```http
POST /internal/example/requests HTTP/1.1
X-Internal-Service: caller
X-Internal-Token: <internal-token>
Idempotency-Key: example-01
Content-Type: application/json

{"sourceId":"0193d4e7-1da0-7fa4-a501-f4c7b1632002"}
```

```json
{"data":{"requestId":"0193d4e7-1da0-7fa4-a501-f4c7b1632001"}}
```

호출하는 상대 API는 제공자 문서의 API 번호와 링크, 사용 목적, 무응답 처리만 적습니다.

## 4. 보내는 이벤트

### 4.1 EV-EX-01 요청 등록

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| central.example.request-created | requestId | 1 | F-EX-02 등록 확정과 함께 저장 | 수신처 |

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| requestId | string | Y | 발급한 요청 번호 |

공통 봉투는 공통 규격 4.2를 따릅니다. 순서가 중요하면 버전과 비교 범위를 적습니다.

## 5. 받는 이벤트

| 이벤트·원본 링크 | 발행 서비스 | 사용하는 필드 | 중복·순서 판정 | 처리 기능·누락 복구 |
|---|---|---|---|---|
| 작성 | 작성 | 작성 | 작성 | 작성 |

## 6. 오류 코드 전체

| 코드 | HTTP | 시민·호출자 안내 | API·예외 | 재시도 |
|---|---|---|---|---|
| EX_REQUEST_NOT_FOUND | 404 | 요청을 찾을 수 없습니다. | API-EX-01 E1 | 번호 확인 |
| EX_KEY_CONFLICT | 409 | 이전 요청과 내용이 다릅니다. | API-EX-02 E1 | 기존 내용 확인 |

## 7. 미정

| 질문 | 영향받는 API·이벤트 | 협의 대상 | 확정 시점 |
|---|---|---|---|
| 작성 | 작성 | 작성 | 작성 |
