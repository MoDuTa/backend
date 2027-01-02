# 알림(notification) API 명세서

> [공통 규격](../공통_API·DB규격.md) 1~6장과 8장을 적용한다. notification은 다른 서비스가 부르는 내부 API가 없고, 업무 서비스의 알림 요청을 이벤트로 받는다. 그래서 이 문서의 무게는 5장(받는 이벤트)에 있다. 5장은 다른 17개 API 명세서의 4장에서 notification이 수신 서비스인 이벤트를 스크립트로 모두 뽑아 만들었다.
>
> 외부 API 14개 · 내부 API 0개 · 보내는 이벤트 2개(중요 공지 대상 묶음 회신은 제안) · 받는 이벤트 20종(알림 요청 14종, 운영 경보 요청 1종·발행 서비스 11곳, 계정·정책·공지 대상 5종) · 오류 코드 11개

- 담당 · 한일
- 작성일 · 2026-12-19
- 기준 · [Notification 기능명세서](Notification_기능명세서.md) / 커밋 `837c59e` 및 12/23 시민 계정 보안 알림 변경(D-NTF-51) / [Notification ERD](Notification_ERD.md) · [SQL](Notification_ERD.sql)
- 경로 · 외부 요청의 `/api` 접두어를 뗀 경로다. 중앙 서비스라 `X-Tenant-ID`로 지역을 고르지 않는다.
- 표기 · "(안)"은 기능명세서의 (안)·(제안)을 옮긴 값이거나 이 문서의 제안값, "(확인 필요)"는 다른 서비스나 팀 결정에 달린 값이다.

**이 문서에서 정한 구현 기준**(기능명세서·ERD에 없어 여기서 정한 것. 계약에 영향이 큰 것은 7장에도 적었다)

| 항목 | 기준 |
|---|---|
| 외부 경로 | `/me/notification/...`의 앱 설정·기기 등록은 [RT-GWY-80](../gateway/Gateway_API명세서.md#rt-gwy-80), 관리자 웹 설정·접속·팝업은 [RT-GWY-86](../gateway/Gateway_API명세서.md#rt-gwy-86), 개인 알림함은 [RT-GWY-87](../gateway/Gateway_API명세서.md#rt-gwy-87), 공지 열람은 [RT-GWY-88](../gateway/Gateway_API명세서.md#rt-gwy-88)을 거친다. 공지 게시·삭제는 중앙 MASTER만 `/central/notification/notices`([RT-GWY-81](../gateway/Gateway_API명세서.md#rt-gwy-81)) |
| 앱·웹 구분 | 경로가 아니라 `X-User-Role`로 가른다. 앱 설정·기기 등록은 `CITIZEN`·`DRIVER`, 웹 팝업 설정·웹 접속은 관리자 역할과 `BILLING_OPERATOR`만 쓴다 |
| 기기 변경 순서 | 앱은 계정이 바뀌어도 같은 설치 기기의 두 PUT에 하나의 `revision`을 사용한다. 서버는 마지막 등록·해제 순서와 수신 설정의 변경 순서 중 가장 큰 값보다 큰 요청만 반영한다. 다른 계정의 선택·권한·등록 정보는 보여 주지 않는다 |
| F-NTF-01 알림 수신 설정의 예외 | E1~E4는 HTTP 오류가 아니라 정상 응답의 `isRegistered`·`unregisteredReason`·`isApplied`로 답한다. 종료가 확인된 세션이나 탈퇴가 확정된 계정의 PUT은 409로 거절한다 |
| 개별 열기 | `POST .../reads`. 읽음 기록의 PK(알림 번호, 계정)로 중복을 막으므로 `Idempotency-Key`를 받지 않고, 다시 열면 처음 읽은 시각을 그대로 답한다 |
| 연결 화면 | 알림에 화면 경로를 담지 않는다. 발신 서비스(`sourceService`), 알림 종류(`kind`), 업무 번호(`businessId`), 지자체 번호를 주고 앱·웹이 화면을 고른다 |
| 웹 팝업 전달 | Gateway RT-GWY-86을 통해 웹이 접속을 등록하고(API-NTF-09) 짧은 주기로 팝업을 받아 간다(API-NTF-10, 5초 주기·30초 무응답이면 접속 종료, 안). Gateway의 응답 대기 한도는 10초다 |
| 공지 열람 범위 | 대상 역할과 지역을 모두 지정하지 않은 전체 공지는 로그인한 모든 역할이 본다. account 운영 담당자는 전체 공지만 본다(D-NTF-54). 나머지 역할은 2.11의 열람 범위안을 따른다 |
| 공지 게시의 멱등 키 | `Idempotency-Key` 헤더. 공지 번호는 서버가 발급한다 |
| 발신 서비스 코드 | 토픽의 서비스 이름을 대문자로 바꾸고 `-`를 `_`로 바꾼 값(`RENTAL`, `FIELD_OPS`). `send_request.source_service`에 쓴다 |
| 알림 종류 코드 | 발행자의 `alertType`을 그대로 `send_request.kind`에 쓴다. notification이 따로 코드를 만들지 않는다 |
| 받는 필드 이름의 차이 | 발행자마다 다른 대상 표현(`targetUserId`, `targetRoles`, `assigneeId`, `target`)은 5.1·5.2의 대응표로 읽는다 |
| 보내는 이벤트 번호 | EV-NTF-01 정책 공지 처리 회신, EV-NTF-02 중요 공지 대상 요청(12/19 번호 확정, 기능명세서 0.6). EV-NTF-01의 네 키는 EV-POL-04와 같은 이름(`reservationId`, `versionId`, `changeNo`, `noticeAction`)으로 보낸다 |
| 전달 생략·실패 사유 코드 | `delivery_attempt.reason`의 값(5.6, 안). 바깥 계약이 아니라 기록용이다 |

[API 목록](#1-api-목록) · [외부 API](#2-외부-api) · [내부 API](#3-내부-api) · [보내는 이벤트](#4-보내는-이벤트) · [받는 이벤트](#5-받는-이벤트) · [오류 코드 전체](#6-오류-코드-전체) · [미정](#7-미정)

## 1. API 목록

기능명세서 부록 B.4(세 줄)와 0.6을 대조했다. B.4의 "수신 설정 조회·변경, 기기 등록 갱신"은 API-NTF-01~05, "알림 목록·안 읽은 건수 조회, 개별 열기·읽음 처리"는 API-NTF-06~08, "공지 게시, 게시 목록·본문 조회, 공지 삭제"는 API-NTF-11~14다. API-NTF-09·10은 B.4가 "API·상세 설계에서 정한다"고 남긴 관리자 웹의 실시간 전달 방식이다.

| 번호 | 메서드 | 경로 | 호출자 | 기능 | 멱등 키 |
|---|---|---|---|---|---|
| [API-NTF-01](#api-ntf-01) | GET | `/me/notification/app-preference` | 시민·배송기사 본인(앱) | F-NTF-01 알림 수신 설정 · 앱 수신 선택과 등록 상태 조회 | 없음 |
| [API-NTF-02](#api-ntf-02) | PUT | `/me/notification/app-preference` | 시민·배송기사 본인(앱) | F-NTF-01 알림 수신 설정 · 앱 수신 선택 저장 | 없음(`revision` 비교) |
| [API-NTF-03](#api-ntf-03) | PUT | `/me/notification/push-registration` | 시민·배송기사 본인(앱) | F-NTF-01 알림 수신 설정 · 기기 등록·갱신 | 없음(`revision` 비교) |
| [API-NTF-04](#api-ntf-04) | GET | `/me/notification/web-preference` | 관리자·청구 운영 담당자 본인(웹) | F-NTF-01 알림 수신 설정 · 웹 팝업 설정 조회 | 없음 |
| [API-NTF-05](#api-ntf-05) | PUT | `/me/notification/web-preference` | 관리자·청구 운영 담당자 본인(웹) | F-NTF-01 알림 수신 설정 · 웹 팝업 설정 변경 | 없음(전체 교체) |
| [API-NTF-06](#api-ntf-06) | GET | `/me/notification/notifications` | 시민·배송기사·관리자·청구 운영 담당자 | F-NTF-02 내 알림 확인 · 알림 목록 | 없음 |
| [API-NTF-07](#api-ntf-07) | GET | `/me/notification/notifications/unread-count` | 시민·배송기사·관리자·청구 운영 담당자 | F-NTF-02 내 알림 확인 · 안 읽은 건수 | 없음 |
| [API-NTF-08](#api-ntf-08) | POST | `/me/notification/notifications/{notificationId}/reads` | 시민·배송기사·관리자·청구 운영 담당자 | F-NTF-02 내 알림 확인 · 개별 열기·읽음 처리 | 없음(알림 번호 + 계정) |
| [API-NTF-09](#api-ntf-09) | POST | `/me/notification/web-connections` | 관리자·청구 운영 담당자 본인(웹) | F-NTF-03 알림 저장 및 전송 · 웹 접속 등록(팝업 조건) | 없음 |
| [API-NTF-10](#api-ntf-10) | GET | `/me/notification/web-connections/{connectionId}/popups` | 관리자·청구 운영 담당자 본인(웹) | F-NTF-03 알림 저장 및 전송 · 웹 팝업 받기 | 없음 |
| [API-NTF-11](#api-ntf-11) | GET | `/me/notification/notices` | 로그인한 모든 역할 | F-NTF-05 공지 게시·열람·삭제 · 게시 목록 | 없음 |
| [API-NTF-12](#api-ntf-12) | GET | `/me/notification/notices/{noticeId}` | 로그인한 모든 역할 | F-NTF-05 공지 게시·열람·삭제 · 본문 | 없음 |
| [API-NTF-13](#api-ntf-13) | POST | `/central/notification/notices` | 중앙 MASTER | F-NTF-05 공지 게시·열람·삭제 · 게시 | Idempotency-Key |
| [API-NTF-14](#api-ntf-14) | DELETE | `/central/notification/notices/{noticeId}` | 중앙 MASTER | F-NTF-05 공지 게시·열람·삭제 · 삭제 | 없음(게시 상태 조건) |

- 14개 모두 일반 세션만 받는다(R-NTF-01). 최초 변경 제한, 준비 확인 대기, 처리 중 제한 세션은 Gateway가 막는다([Gateway API 명세서](../gateway/Gateway_API명세서.md) 1.6, NF-NTF-18). 로그인하지 않은 요청과 끝난 세션도 Gateway가 401로 막는다.
- notification은 Gateway가 붙인 `X-User-ID`, `X-User-Role`, `X-User-Tenant-ID`, `X-Session-ID`, `X-Session-Absolute-Expires-At`, `X-Account-Status-Version`만 믿는다(Gateway API 명세서 1.2). 청구 운영 담당자의 알림함·팝업도 `/me/notification`을 쓰고, Gateway가 RT-GWY-86·87에서 `BILLING_OPERATOR`의 요청에 계정 상태 버전을 붙인다. 일반 세션과 API별 허용 역할은 Gateway가 확인한다. notification은 본인 자료인지, 해당 자료가 역할·지자체 범위에 드는지 확인한다(공통 규격 2.2, Gateway D-GWY-26).
- 역할 코드는 account의 `CITIZEN`, `DRIVER`, `TENANT_MASTER`, `TENANT_GENERAL`, `CENTRAL_MASTER`, `CENTRAL_GENERAL`, `BILLING_OPERATOR`, `ROOT`, `ACCOUNT_OPERATOR`다. ROOT는 개인 알림함과 팝업이 없어 API-NTF-01~10을 쓰지 못하고(403) 공지 열람(API-NTF-11·12)만 쓴다. account 운영 담당자(`ACCOUNT_OPERATOR`)는 API-NTF-11·12에서 전체 공지만 본다(D-NTF-54).
- 청구 운영 담당자(`BILLING_OPERATOR`)의 웹 설정·접속·팝업 및 알림함 요청에는 Gateway가 `X-Account-Status-Version`을 붙이고 값이 없으면 Gateway가 먼저 거절한다(RT-GWY-86·87). notification은 API-NTF-04~10에서 이 값이 없으면 403 `NTF_ACCOUNT_STATUS_VERSION_REQUIRED`로 답한다(기능명세서 0.6 "누락 시 관련 요청을 거절").

### 1.1 HTTP 요청이 없는 기능

| 기능 | 시작 | 주기 | 복수 pod에서 한 번만 되게 하는 방법 |
|---|---|---|---|
| F-NTF-03 알림 저장 및 전송 · 저장 | 5.3·5.4의 이벤트 수신, F-NTF-05 공지 게시·열람·삭제 P1 | 없음(이벤트) | 컨슈머 그룹 `notification-central`. `processed_event`와 `send_request`의 유일 색인 네 개(`uq_send_request_app`·`role`·`operator`·`ops`), `uq_inbox_item_once` |
| F-NTF-03 알림 저장 및 전송 · 전달과 재시도 | `delivery`의 `PENDING`·`TEMP_FAILED` 중 `next_attempt_at`이 도래한 줄 | 푸시는 1초 간격(안), 잠금 F-NTF-03:push 최대 0.9초·최소 0.5초(안). 재시도는 7장 | 중요 공지는 공지부터 잠근 뒤 전달을 `FOR UPDATE SKIP LOCKED`로 집고, `uq_delivery_channel`(요청·수단·수신지)로 같은 전달을 한 줄로 둠 |
| F-NTF-03 알림 저장 및 전송 · 청구 담당자 상태·배정 반영 | EV-ACC-08 청구 운영 담당자 계정 상태 변경, EV-BIL-03의 배정·재배정·해제 | 없음(이벤트) | `billing_operator.state_version`과 `billing_assignment.assignment_no`를 더 큰 값으로만 바꾸는 조건부 갱신 |
| F-NTF-03 시민 보안 변경 | EV-ACC-11 시민 계정 보안 변경 | 없음(이벤트) | 원인 번호·본인·종류·발행자로 중복 제거 |
| F-NTF-04 계정 이벤트에 따른 푸시 등록 정리 | EV-ACC-02, EV-ACC-04 | 없음(이벤트) | `session_block`·`account_block`을 먼저 저장해 커밋하고(PK), 등록 삭제는 다음 트랜잭션에서 함. `processed_event`는 표식이 아니라 등록 삭제와 같은 트랜잭션에 기록함. 삭제가 실패하면 이벤트를 다시 처리하며 표식은 그대로 둠. 두 번 받아도 결과가 같음 |
| F-NTF-05 공지 게시·열람·삭제 · P1 중요 공지 알림 | API-NTF-13의 중요 공지 게시, 대상 묶음 수신(안) | 없음(이벤트) | `audience_batch`의 PK(공지·제공 서비스·범위·묶음 번호), `audience_member`의 PK(공지·계정), `uq_send_request_notice` |
| F-NTF-05 공지 게시·열람·삭제 · P1-3 대상 복구 점검(안) | 중요 공지 게시·새 묶음(전체 2개 이상) 커밋 후, 재기동 시 미완료 공지 조회 후. `local` 또는 `test` 프로필에서 `moduta.notification.audience.synthetic-enabled=true`일 때만(5.5) | 주기 없음. 공지별로 1분과 발송 기한까지 남은 시간의 절반 중 짧은 시간 뒤 한 번 점검 | 공지를 먼저 잠그고 게시 상태·기한을 다시 확인. 같은 공지·제공처·범위·요청 종류·누락 번호 목록이 아웃박스에 있으면 중복 요청하지 않음 |
| F-NTF-06 약관·정책 변경 공지 자동 게시·내림 | EV-POL-04 | 없음(이벤트) | `policy_receipt`의 PK와 `uq_policy_receipt_step`으로 `PENDING` 줄을 먼저 잡고 게시·내림 뒤 `DONE`. `uq_notice_active`로 예약마다 게시 중인 글 하나 |
| 만료 정리(ERD 6장) | 절대 만료가 지난 기기 등록, 14일이 지난 알림의 물리 파기 등 | 미정(확인 필요). 조회와 발송 판정은 정리 여부와 무관하게 시각으로 함 | 조건을 건 삭제. 두 번 돌아도 결과가 같음 |

- 새 주기 스케줄은 만들지 않았다. 유효 시각·절대 만료·14일 조회 기간은 모두 읽거나 보낼 때의 시각 비교로 판정한다.
- 발송을 위해 account, Gateway, Redis, 업무 서비스를 부르지 않는다(D-NTF-35·42, D-GWY-17).

## 2. 외부 API

공통 헤더는 Gateway가 붙인다. 아래 요청 표에는 notification이 값을 읽는 헤더만 적는다. 응답 형식과 HTTP 상태는 공통 규격 6장을 따른다.

<a id="api-ntf-01" name="api-ntf-01"></a>

### 2.1 API-NTF-01 앱 수신 선택과 등록 상태 조회

- GET `/me/notification/app-preference` · F-NTF-01 알림 수신 설정(기본 흐름 1·4, A5) · D-NTF-03
- 시민·배송기사의 일반 세션만 허용한다. 현재 계정과 기기의 수신 선택과 기기 등록 상태를 답한다. 토큰 조회나 등록·갱신은 하지 않는다. 저장된 선택이 없으면 `UNSET`으로 답하고, 앱은 최초 동의를 묻는다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-ID | string | Y | 계정 번호 | Gateway가 붙인 값 |
| header | X-User-Role | string | Y | 역할 | `CITIZEN`, `DRIVER` |
| query | deviceId | string | Y | 앱 설치 식별값(`app_preference.device_id`) | 1~200자 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.deviceId | string | N | 요청한 기기 |
| 200 | data.choice | string | N | 수신 선택. `UNSET` 미선택, `ON` 켜짐, `OFF` 꺼짐 |
| 200 | data.osPermission | string | N | 앱이 마지막으로 알린 OS 알림 권한. `UNKNOWN`, `GRANTED`, `DENIED` |
| 200 | data.isRegistered | boolean | N | 현재 계정·세션의 유효한 기기 등록이 있는지 |
| 200 | data.unregisteredReason | string | Y | 등록이 없는 이유. `CHOICE_UNSET`, `CHOICE_OFF`, `OS_PERMISSION_DENIED`, `TOKEN_UNAVAILABLE`, `SESSION_INFO_MISSING`, `NOT_REGISTERED`. 등록돼 있으면 null |
| 200 | data.revision | integer | N | 서버가 마지막으로 반영한 기기 변경 순서. 없으면 0 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | NTF_INVALID_REQUEST | `deviceId`가 없거나 형식이 틀림 | — |
| 403 | GWY_FORBIDDEN | 시민·배송기사가 아닌 역할은 Gateway가 거절 | R-NTF-01, RT-GWY-80 |

```http
GET /me/notification/app-preference?deviceId=a1b2c3d4-device HTTP/1.1
Authorization: Bearer <access-token>
```

```json
{
  "data": {
    "deviceId": "a1b2c3d4-device",
    "choice": "ON",
    "osPermission": "GRANTED",
    "isRegistered": true,
    "unregisteredReason": null,
    "revision": 4
  }
}
```

<a id="api-ntf-02" name="api-ntf-02"></a>

### 2.2 API-NTF-02 앱 수신 선택 저장

- PUT `/me/notification/app-preference` · F-NTF-01 알림 수신 설정(기본 흐름 2, A1, A4) · D-NTF-03
- 최초 동의·거절, 수신 끄기, 다시 켜기에 쓴다. `OFF`를 저장하면 그 기기의 등록을 함께 해제한다(A1). `ON`을 저장해도 등록은 하지 않는다. 앱이 이어서 API-NTF-03을 부른다. 최초 응답을 받기 전에는 부르지 않는다(선택 저장 0회, NF-NTF-10).
- 같은 기기에서 `revision`이 서버 값보다 크지 않으면 반영하지 않고 현재 상태를 답한다(`isApplied` false). 헤더로 받는 멱등 키는 없다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-ID | string | Y | 계정 번호 | Gateway가 붙인 값 |
| header | X-User-Role | string | Y | 역할 | `CITIZEN`, `DRIVER` |
| header | X-Session-ID | string | Y | 세션 번호 | 종료가 확인된 세션이면 거절 |
| body | deviceId | string | Y | 앱 설치 식별값 | 1~200자 |
| body | choice | string | Y | 저장할 수신 선택 | `ON`, `OFF` |
| body | osPermission | string | Y | 앱이 확인한 OS 알림 권한 | `GRANTED`, `DENIED`, `UNKNOWN` |
| body | revision | integer | Y | 기기 변경 순서 | 1 이상, 2^53 미만 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.deviceId | string | N | 기기 |
| 200 | data.choice | string | N | 저장된 수신 선택 |
| 200 | data.osPermission | string | N | 저장된 OS 알림 권한 |
| 200 | data.isRegistered | boolean | N | 기기 등록 여부. `OFF`를 저장했으면 false |
| 200 | data.unregisteredReason | string | Y | API-NTF-01과 같은 값 |
| 200 | data.revision | integer | N | 서버가 반영한 기기 변경 순서 |
| 200 | data.isApplied | boolean | N | 이번 요청을 반영했는지. 늦게 온 요청이면 false이고 나머지 값은 최신 상태(F-NTF-01 E2) |

- `choice`가 `ON`인데 `osPermission`이 `DENIED`이면 요청을 반영하되 선택은 `OFF`로 저장하고 `unregisteredReason`을 `OS_PERMISSION_DENIED`로 답한다(최초 설정 전에 이미 차단된 경우, A1). 이미 `ON`이 저장된 뒤의 차단은 API-NTF-03이 받는다(E1).

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | NTF_INVALID_REQUEST | 필수 값 누락, 값 범위 밖 | — |
| 403 | GWY_FORBIDDEN | 시민·배송기사가 아닌 역할은 Gateway가 거절 | R-NTF-01, RT-GWY-80 |
| 409 | NTF_SESSION_ENDED | EV-ACC-02로 종료가 확인된 세션이거나 EV-ACC-04로 탈퇴가 확정된 계정의 요청 | F-NTF-01 E2, R-NTF-04 |

```http
PUT /me/notification/app-preference HTTP/1.1
Authorization: Bearer <access-token>
Content-Type: application/json

{"deviceId":"a1b2c3d4-device","choice":"ON","osPermission":"GRANTED","revision":5}
```

```json
{
  "data": {
    "deviceId": "a1b2c3d4-device",
    "choice": "ON",
    "osPermission": "GRANTED",
    "isRegistered": false,
    "unregisteredReason": "NOT_REGISTERED",
    "revision": 5,
    "isApplied": true
  }
}
```

<a id="api-ntf-03" name="api-ntf-03"></a>

### 2.3 API-NTF-03 기기 등록·갱신

- PUT `/me/notification/push-registration` · F-NTF-01 알림 수신 설정(기본 흐름 3, A3) · D-NTF-03·08·35, D-GWY-12
- 수신 선택이 `ON`인 계정·기기에서 앱 실행·복귀, 토큰 변경, 다시 켜기 뒤에 부른다. 세션 번호와 절대 만료 시각은 본문이 아니라 Gateway가 붙인 두 헤더에서만 읽어 등록에 함께 저장한다. 앱이 보낸 같은 이름의 값은 Gateway가 지운다.
- 한 토큰은 한 계정의 등록에만 연결한다(R-NTF-04, `uq_push_registration_token`). 같은 기기에서 계정이 바뀌면 이전 계정의 등록을 해제한다. 다른 기기에 같은 토큰이 있으면 기존 연결을 해제하고 새 등록으로 바꾼다.
- 종료·탈퇴가 확인된 경우를 제외한 F-NTF-01의 예외는 200 응답의 값으로 답한다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-ID | string | Y | 계정 번호 | Gateway가 붙인 값 |
| header | X-User-Role | string | Y | 역할 | `CITIZEN`, `DRIVER` |
| header | X-Session-ID | string | 조건부 | 세션 번호. 등록에 저장 | 없으면 등록하지 않음(E4) |
| header | X-Session-Absolute-Expires-At | string | 조건부 | 세션의 절대 만료 시각(시간대 포함). 등록에 저장 | 없거나 이미 지났으면 등록하지 않음(E4) |
| body | deviceId | string | Y | 앱 설치 식별값 | 1~200자 |
| body | osPermission | string | Y | 앱이 지금 확인한 OS 알림 권한 | `GRANTED`, `DENIED` |
| body | pushToken | string | N | 기기 푸시 토큰. 일시적으로 가져오지 못했으면 null(E3) | 4,096자 이하. 암호화해 저장하고 응답과 기록에 남기지 않음 |
| body | revision | integer | Y | 기기 변경 순서 | 1 이상, 2^53 미만 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.deviceId | string | N | 기기 |
| 200 | data.choice | string | N | 수신 선택. 이 API는 바꾸지 않음 |
| 200 | data.osPermission | string | N | 저장된 OS 알림 권한 |
| 200 | data.isRegistered | boolean | N | 처리 뒤의 기기 등록 여부 |
| 200 | data.unregisteredReason | string | Y | 등록이 없는 이유. 아래 표 |
| 200 | data.absoluteExpiresAt | string | Y | 등록에 저장한 절대 만료 시각. 등록이 없으면 null |
| 200 | data.revision | integer | N | 서버가 반영한 기기 변경 순서 |
| 200 | data.isApplied | boolean | N | 이번 요청을 반영했는지 |

| 경우 | 응답 값 | 예외 흐름 |
|---|---|---|
| 권한 허용, 토큰 있음, 두 헤더 있음, 수신 선택 `ON` | `isRegistered` true | 기본 흐름 3 |
| `osPermission`이 `DENIED` | 그 기기의 등록을 해제. `choice`는 그대로, `isRegistered` false, `unregisteredReason` `OS_PERMISSION_DENIED` | F-NTF-01 E1 |
| `revision`이 서버 값보다 크지 않음(세션·수신 선택·권한·토큰이 바뀐 뒤 늦게 온 요청) | 반영하지 않음. `isApplied` false, 나머지는 최신 상태. 수신을 끈 뒤면 `CHOICE_OFF` | F-NTF-01 E2 |
| `pushToken`이 null | 이번 등록·갱신을 건너뜀. 같은 계정·세션·기기의 등록이 있으면 유지(`isRegistered` true), 없으면 `TOKEN_UNAVAILABLE` | F-NTF-01 E3 |
| `X-Session-ID` 또는 `X-Session-Absolute-Expires-At`가 없거나 만료됨 | 등록하지 않음. `choice`는 그대로, `SESSION_INFO_MISSING`. 푸시 대상에서 빠짐 | F-NTF-01 E4 |
| 수신 선택이 `OFF` 또는 `UNSET` | 등록하지 않음. `CHOICE_OFF` 또는 `CHOICE_UNSET` | A3-1 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | NTF_INVALID_REQUEST | 필수 값 누락, 값 범위 밖 | — |
| 403 | GWY_FORBIDDEN | 시민·배송기사가 아닌 역할은 Gateway가 거절 | R-NTF-01, RT-GWY-80 |
| 409 | NTF_SESSION_ENDED | 종료가 확인된 세션(`session_block`)이거나 탈퇴가 확정된 계정(`account_block`)의 늦은 등록 | F-NTF-01 E2, F-NTF-04 3단계, R-NTF-04 |

```http
PUT /me/notification/push-registration HTTP/1.1
Authorization: Bearer <access-token>
Content-Type: application/json

{"deviceId":"a1b2c3d4-device","osPermission":"GRANTED","pushToken":"fcm-token-example","revision":6}
```

```json
{
  "data": {
    "deviceId": "a1b2c3d4-device",
    "choice": "ON",
    "osPermission": "GRANTED",
    "isRegistered": true,
    "unregisteredReason": null,
    "absoluteExpiresAt": "2027-01-18T09:00:00+09:00",
    "revision": 6,
    "isApplied": true
  }
}
```

<a id="api-ntf-04" name="api-ntf-04"></a>

### 2.4 API-NTF-04 웹 팝업 설정 조회

- GET `/me/notification/web-preference` · F-NTF-01 알림 수신 설정(A2) · D-NTF-06
- 관리자와 청구 운영 담당자 본인 계정의 팝업 설정을 답한다. 저장된 값이 없으면 기본값 켜짐이다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-ID | string | Y | 계정 번호 | Gateway가 붙인 값 |
| header | X-User-Role | string | Y | 역할 | `TENANT_MASTER`, `TENANT_GENERAL`, `CENTRAL_MASTER`, `CENTRAL_GENERAL`, `BILLING_OPERATOR` |
| header | X-Account-Status-Version | integer | 조건부 | 로그인 당시 계정 상태 버전 | `BILLING_OPERATOR`면 필수 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.isPopupEnabled | boolean | N | 팝업 켜짐 여부 |
| 200 | data.isDefault | boolean | N | 저장된 값이 없어 기본값으로 답했는지 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 403 | GWY_FORBIDDEN | RT-GWY-86에서 허용하지 않은 역할이면 Gateway가 거절 | R-NTF-01 |
| 403 | NTF_ACCOUNT_STATUS_VERSION_REQUIRED | 청구 운영 담당자 요청에 `X-Account-Status-Version`이 없음 | 0.6 계정·Gateway → 청구 담당자 웹 |

```http
GET /me/notification/web-preference HTTP/1.1
Authorization: Bearer <access-token>
```

```json
{"data":{"isPopupEnabled":true,"isDefault":true}}
```

<a id="api-ntf-05" name="api-ntf-05"></a>

### 2.5 API-NTF-05 웹 팝업 설정 변경

- PUT `/me/notification/web-preference` · F-NTF-01 알림 수신 설정(A2) · D-NTF-06
- 본인 계정의 팝업 설정을 저장한다. 끄면 그 계정의 대기 중인 팝업 전달을 모두 끝낸다(F-NTF-03 E3, ERD `cancel_popups`). 다시 켜도 이전 알림의 팝업은 보내지 않는다. 같은 값을 다시 보내도 결과가 같다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-ID | string | Y | 계정 번호 | Gateway가 붙인 값 |
| header | X-User-Role | string | Y | 역할 | API-NTF-04와 같음 |
| header | X-Account-Status-Version | integer | 조건부 | 로그인 당시 계정 상태 버전 | `BILLING_OPERATOR`면 필수 |
| body | isPopupEnabled | boolean | Y | 팝업 켜짐 여부 | true, false |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.isPopupEnabled | boolean | N | 저장된 값 |
| 200 | data.isDefault | boolean | N | 항상 false |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | NTF_INVALID_REQUEST | `isPopupEnabled` 누락 또는 형식 오류 | — |
| 403 | GWY_FORBIDDEN | RT-GWY-86에서 허용하지 않은 역할이면 Gateway가 거절 | R-NTF-01 |
| 403 | NTF_ACCOUNT_STATUS_VERSION_REQUIRED | 청구 운영 담당자 요청에 `X-Account-Status-Version`이 없음 | 0.6 계정·Gateway → 청구 담당자 웹 |

```http
PUT /me/notification/web-preference HTTP/1.1
Authorization: Bearer <access-token>
Content-Type: application/json

{"isPopupEnabled":false}
```

```json
{"data":{"isPopupEnabled":false,"isDefault":false}}
```

<a id="api-ntf-06" name="api-ntf-06"></a>

### 2.6 API-NTF-06 알림 목록

- GET `/me/notification/notifications` · F-NTF-02 내 알림 확인(기본 흐름 1·2, A2) · D-NTF-02·07·37
- 자체 기록만으로 답한다. 업무 서비스를 부르지 않는다(NF-NTF-33). 처음 저장한 시각부터 14일 미만인 알림을 수신 시각 내림차순, 같은 시각이면 알림 번호 오름차순으로 준다. 목록 조회로 읽음 상태는 바뀌지 않는다(R-NTF-05).
- API-NTF-06~08의 일반 세션과 허용 역할은 Gateway가 확인한다(RT-GWY-87, D-GWY-26). notification은 Gateway가 보낸 계정·역할·소속으로 수신 범위를 정한다. 청구 담당자의 로그인 당시 계정 상태 버전은 필수다. 최신 배정과 세 버전의 일치는 팝업 전달과 청구 업무 접근 때 확인하므로 이전 배정 이력도 알림함에 남는다.
- 보이는 범위(R-NTF-01·03)

| 역할 | 보이는 알림 |
|---|---|
| `CITIZEN`, `DRIVER` | 대상 계정이 본인인 것(`target_type` `APP`) |
| `TENANT_MASTER`, `TENANT_GENERAL` | 대상 역할이 본인 역할이고 지자체가 `X-User-Tenant-ID`인 것(`WEB_ROLE`) |
| `CENTRAL_MASTER`, `CENTRAL_GENERAL` | 대상 역할이 본인 역할인 것(`WEB_ROLE`). 지자체로 좁히려면 `tenantId`를 줌 |
| `BILLING_OPERATOR` | 담당 계정이 본인인 청구 수동 확인(`WEB_OPERATOR`)만. 해제·재배정된 이전 알림은 표시만 붙여 보임 |

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-ID | string | Y | 계정 번호 | Gateway가 붙인 값 |
| header | X-User-Role | string | Y | 역할 | ROOT 제외 |
| header | X-User-Tenant-ID | string | 조건부 | 소속 지자체 번호 | 지자체 관리자면 필수 |
| header | X-Account-Status-Version | integer | 조건부 | 로그인 당시 계정 상태 버전 | `BILLING_OPERATOR`면 필수 |
| query | cursor | string | N | 다음 쪽 커서 | 이전 응답의 `nextCursor` |
| query | size | integer | N | 한 쪽 크기 | 1~50, 기본 20 |
| query | tenantId | string | N | 지자체로 좁힘. 중앙 관리자만 | 숫자 세 자리(001~999) |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data[].notificationId | string | N | 알림 번호. 목록·푸시·팝업에서 같은 값 |
| 200 | data[].sourceService | string | N | 발신 서비스 코드(`RENTAL`, `BILLING`, …, 공지 알림은 `NOTIFICATION`) |
| 200 | data[].kind | string | N | 알림 종류. 발행자의 `alertType`(5.3), 중요 운영 공지는 `NTF_IMPORTANT_NOTICE` |
| 200 | data[].title | string | N | 제목 |
| 200 | data[].body | string | N | 내용 |
| 200 | data[].occurredAt | string | N | 업무 발생 시각 |
| 200 | data[].receivedAt | string | N | 수신 시각(알림함에 처음 저장한 시각). 정렬 기준 |
| 200 | data[].isRead | boolean | N | 요청한 계정이 읽었는지. 공유 알림도 계정마다 따로 |
| 200 | data[].readAt | string | Y | 요청한 계정이 처음 읽은 시각 |
| 200 | data[].tenantId | string | Y | 원인 지자체 번호. 전국·중앙 알림은 null |
| 200 | data[].businessId | string | Y | 관련 업무의 번호. 없으면 null |
| 200 | data[].noticeId | string | Y | 중요 운영 공지의 공지 번호 |
| 200 | data[].markReason | string | Y | 이력 표시. `REASSIGNED` 재배정됨, `RELEASED` 배정 해제됨, `CORRECTED` 정정됨. 없으면 null |
| 200 | data[].markedAt | string | Y | 표시한 시각 |
| 200 | page.nextCursor | string | Y | 다음 쪽 커서. 끝이면 null |
| 200 | page.size | integer | N | 한 쪽 크기 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | NTF_INVALID_REQUEST | 커서·크기·지자체 번호 형식 오류 | — |
| 403 | GWY_FORBIDDEN | ROOT 등 허용하지 않은 역할은 Gateway가 거절 | R-NTF-01, RT-GWY-87 |
| 403 | NTF_ROLE_NOT_ALLOWED | 지자체 관리자(`TENANT_MASTER`·`TENANT_GENERAL`)의 소속 지자체 번호(`X-User-Tenant-ID`)가 없어 notification이 수신 범위를 정할 수 없음 | R-NTF-01 |
| 403 | NTF_ROLE_NOT_ALLOWED | 중앙 관리자가 아닌데 `tenantId`를 줌 | R-NTF-01 |
| 403 | NTF_ACCOUNT_STATUS_VERSION_REQUIRED | 청구 운영 담당자 요청에 `X-Account-Status-Version`이 없음 | 0.6 계정·Gateway → 청구 담당자 웹 |

- 알림이 없으면 빈 배열이다(A2). 오류가 아니다.

```http
GET /me/notification/notifications?size=20 HTTP/1.1
Authorization: Bearer <access-token>
```

```json
{
  "data": [
    {
      "notificationId": "0193d4e7-1da0-7fa4-a501-f4c7b1637001",
      "sourceService": "RENTAL",
      "kind": "RETURN_DONE",
      "title": "반납 완료",
      "body": "12월 19일 15:20에 반납했습니다. 요금은 1000원입니다. 미납 요금은 앱에서 결제해 주세요.",
      "occurredAt": "2026-12-19T15:20:45+09:00",
      "receivedAt": "2026-12-19T15:20:46+09:00",
      "isRead": false,
      "readAt": null,
      "tenantId": "001",
      "businessId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
      "noticeId": null,
      "markReason": null,
      "markedAt": null
    }
  ],
  "page": { "nextCursor": null, "size": 20 }
}
```

<a id="api-ntf-07" name="api-ntf-07"></a>

### 2.7 API-NTF-07 안 읽은 건수

- GET `/me/notification/notifications/unread-count` · F-NTF-02 내 알림 확인(기본 흐름 2, A3) · D-NTF-07
- 앱 진입·복귀 때 아이콘 표시를 갱신하는 데 쓴다. API-NTF-06과 같은 범위에서 14일 미만이고 요청한 계정이 읽지 않은 건수를 센다. 읽음 상태를 바꾸지 않는다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-ID | string | Y | 계정 번호 | Gateway가 붙인 값 |
| header | X-User-Role | string | Y | 역할 | ROOT 제외 |
| header | X-User-Tenant-ID | string | 조건부 | 소속 지자체 번호 | 지자체 관리자면 필수 |
| header | X-Account-Status-Version | integer | 조건부 | 로그인 당시 계정 상태 버전 | `BILLING_OPERATOR`면 필수 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.unreadCount | integer | N | 안 읽은 건수. 없으면 0 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 403 | GWY_FORBIDDEN | ROOT 등 허용하지 않은 역할은 Gateway가 거절 | R-NTF-01, RT-GWY-87 |
| 403 | NTF_ROLE_NOT_ALLOWED | 지자체 관리자(`TENANT_MASTER`·`TENANT_GENERAL`)의 소속 지자체 번호(`X-User-Tenant-ID`)가 없어 notification이 수신 범위를 정할 수 없음 | R-NTF-01 |
| 403 | NTF_ACCOUNT_STATUS_VERSION_REQUIRED | 청구 운영 담당자 요청에 `X-Account-Status-Version`이 없음 | 0.6 계정·Gateway → 청구 담당자 웹 |

```http
GET /me/notification/notifications/unread-count HTTP/1.1
Authorization: Bearer <access-token>
```

```json
{"data":{"unreadCount":3}}
```

<a id="api-ntf-08" name="api-ntf-08"></a>

### 2.8 API-NTF-08 개별 열기·읽음 처리

- POST `/me/notification/notifications/{notificationId}/reads` · F-NTF-02 내 알림 확인(기본 흐름 3·4, A1) · D-NTF-05·30
- 알림함, 앱 푸시, 웹 팝업 어디에서 열어도 이 API를 부른다. 권한과 조회 기간을 확인한 뒤, 요청한 계정이 처음 여는 것이면 읽은 시각을 기록한다. 동시에 여러 번 와도 `read_receipt`의 PK로 한 번만 기록하고, 다시 열면 처음 시각을 그대로 답한다.
- 응답에 알림 본문과 연결에 필요한 값, 지금의 안 읽은 건수를 함께 준다. 연결 화면의 최신 상태와 권한은 앱·웹이 Gateway를 거쳐 해당 서비스에 따로 묻고, notification은 그 결과를 기다리지 않는다(기본 흐름 5). 그 조회가 실패해도 읽음은 그대로다(F-NTF-02 E2).

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-ID | string | Y | 계정 번호 | Gateway가 붙인 값 |
| header | X-User-Role | string | Y | 역할 | ROOT 제외 |
| header | X-User-Tenant-ID | string | 조건부 | 소속 지자체 번호 | 지자체 관리자면 필수 |
| header | X-Account-Status-Version | integer | 조건부 | 로그인 당시 계정 상태 버전 | `BILLING_OPERATOR`면 필수 |
| path | notificationId | string | Y | 알림 번호 | UUIDv7 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.notificationId | string | N | 알림 번호 |
| 200 | data.sourceService | string | N | 발신 서비스 코드 |
| 200 | data.kind | string | N | 알림 종류 |
| 200 | data.title | string | N | 제목 |
| 200 | data.body | string | N | 내용 |
| 200 | data.occurredAt | string | N | 업무 발생 시각 |
| 200 | data.receivedAt | string | N | 수신 시각 |
| 200 | data.readAt | string | N | 요청한 계정이 처음 읽은 시각 |
| 200 | data.isFirstRead | boolean | N | 이번 요청으로 처음 읽음이 됐는지 |
| 200 | data.unreadCount | integer | N | 처리 뒤 요청한 계정의 안 읽은 건수 |
| 200 | data.tenantId | string | Y | 원인 지자체 번호 |
| 200 | data.businessId | string | Y | 관련 업무의 번호. 없으면 본문만 보여 줌 |
| 200 | data.noticeId | string | Y | 중요 운영 공지의 공지 번호. 있으면 API-NTF-12로 연결 |
| 200 | data.params | object | N | `send_request.payload` 중 종류별 문구용 값만 반환. 측정·전달·순서 판정 값(`lockReceivedAt`, `channel`, `assignSeq` 등)은 제외. 아래 대여 알림의 문구용 값은 null도 그대로 반환. 문구용 값이 없으면 빈 객체 |
| 200 | data.linkStatus | string | N | `ACTIVE` 연결 가능, `RELEASED` 청구 배정이 해제됨, `REASSIGNED` 청구 배정이 다른 담당자로 바뀜, `NONE` 연결 업무 없음. `RELEASED`·`REASSIGNED`이면 변경 표시만 보여 주고 업무로 연결하지 않음 |
| 200 | data.markReason | string | Y | 이력 표시(API-NTF-06과 같음) |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | NTF_INVALID_REQUEST | 알림 번호가 UUIDv7 형식이 아님 | — |
| 403 | GWY_FORBIDDEN | ROOT 등 허용하지 않은 역할은 Gateway가 거절 | R-NTF-01, RT-GWY-87 |
| 403 | NTF_ROLE_NOT_ALLOWED | 지자체 관리자(`TENANT_MASTER`·`TENANT_GENERAL`)의 소속 지자체 번호(`X-User-Tenant-ID`)가 없어 notification이 수신 범위를 정할 수 없음 | R-NTF-01 |
| 403 | NTF_ACCOUNT_STATUS_VERSION_REQUIRED | 청구 운영 담당자 요청에 `X-Account-Status-Version`이 없음 | 0.6 계정·Gateway → 청구 담당자 웹 |
| 404 | NTF_NOTIFICATION_NOT_FOUND | 요청한 계정이 볼 수 있는 범위에 그 알림이 없음(없는 번호, 다른 계정·관할·역할의 알림). 본문을 주지 않고 읽음과 건수를 바꾸지 않음 | F-NTF-02 E1 |
| 404 | NTF_NOTIFICATION_EXPIRED | 볼 수 있는 알림이지만 처음 저장한 뒤 14일이 됨. 본문을 주지 않고 읽음과 건수를 바꾸지 않음. 미처리 업무는 해당 서비스의 업무 목록에서 확인 | F-NTF-02 E1 |

- `RETURN_DONE`과 `THEFT_CONVERTED`는 `data.params.feeAmount`가 null이면 요금 미확정이다. `data.body`에는 금액 대신 ‘요금 확인 중’으로 안내한다(안). 확정된 0은 숫자 0으로 반환하고 0원으로 표시한다.
- `OVERDUE_STARTED`는 도난 보류 중에도 `data.params.dueAt`을 반환한다. `data.params.theftConvertAt`은 null로 유지하고 `data.body`에는 예정 시각 대신 보류 사실을 알린다.
- 반납 완료는 `params.returnStationId`, 기사 목적지 변경·긴급 회수는 발행자가 제공한 `params.newStationId`로 앱에서 대여소 이름을 표시할 수 있다. 알림 본문은 대여소 내부 번호를 넣지 않는다. notification은 이름을 얻으려고 다른 서비스를 호출하지 않는다.
- F-NTF-02 E2(업무 화면을 열 수 없음, 업무 서비스 무응답, 공지 게시 종료)는 이 API의 오류가 아니다. 앱·웹이 연결 대상 서비스의 응답으로 안내한다. 공지는 API-NTF-12의 오류(F-NTF-05 E1·E3)로 안내한다.

```http
POST /me/notification/notifications/0193d4e7-1da0-7fa4-a501-f4c7b1637001/reads HTTP/1.1
Authorization: Bearer <access-token>
```

```json
{
  "data": {
    "notificationId": "0193d4e7-1da0-7fa4-a501-f4c7b1637001",
    "sourceService": "RENTAL",
    "kind": "RETURN_DONE",
    "title": "반납 완료",
    "body": "12월 19일 15:20에 반납했습니다. 요금은 1000원입니다. 미납 요금은 앱에서 결제해 주세요.",
    "occurredAt": "2026-12-19T15:20:45+09:00",
    "receivedAt": "2026-12-19T15:20:46+09:00",
    "readAt": "2026-12-19T15:25:10+09:00",
    "isFirstRead": true,
    "unreadCount": 2,
    "tenantId": "001",
    "businessId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
    "noticeId": null,
    "params": {
      "returnStationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632102",
      "endedAt": "2026-12-19T15:20:40+09:00",
      "feeAmount": 1000
    },
    "linkStatus": "ACTIVE",
    "markReason": null
  }
}
```

<a id="api-ntf-09" name="api-ntf-09"></a>

### 2.9 API-NTF-09 웹 접속 등록

- POST `/me/notification/web-connections` · F-NTF-03 알림 저장 및 전송(3단계의 관리자 팝업 조건) · D-NTF-06·37
- 관리자 웹이 화면을 열 때 한 번 부른다. notification은 이 접속 번호로 "최초 저장 때 접속 중이었는지"와 "같은 접속이 유지되는지"를 판정한다(0.5 웹 팝업 가능 조건). 새로 고침이나 재접속은 새 접속이고, 이전 접속의 대기 팝업은 새 접속으로 넘기지 않는다(NF-NTF-07).
- 등록 또는 마지막 유효 조회부터 무응답 종료 시간 이상 지나면 끝난 접속이다. 끝내는 API는 따로 두지 않는다. 서버는 `moduta.notification.web.poll-interval-seconds`와 `moduta.notification.web.idle-timeout-seconds`로 조회 간격과 무응답 종료 시간을 정한다(기본 5초·30초, 안). 웹은 등록 응답 값을 사용한다.
- 등록·조회 때 같은 계정과 소속에서 이미 끝난 접속의 대기·재시도 건은 생략으로 정리한다. 다른 화면에서 유지 중인 접속에는 영향을 주지 않는다.
- `web_connection`에 최초 계정·역할·소속·세션·로그인 버전과 등록 시각을 기록한다. 서버는 마지막 유효 접속 시각에 협의된 무응답 시간을 더해 `expires_at`을 정한다. 접속을 다시 등록하면 새 번호를 발급한다.
- 청구 운영 담당자의 접속에는 `X-Account-Status-Version`(로그인 당시 버전)과 `X-Session-ID`를 함께 기록한다(`web_connection.login_state_version`, `session_id`). 팝업 전달 건에도 같은 값을 사용한다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-ID | string | Y | 계정 번호 | Gateway가 붙인 값 |
| header | X-User-Role | string | Y | 역할 | 관리자 네 역할, `BILLING_OPERATOR` |
| header | X-User-Tenant-ID | string | 조건부 | 소속 지자체 번호 | 지자체 관리자면 필수 |
| header | X-Session-ID | string | Y | 세션 번호 | Gateway가 붙인 값 |
| header | X-Account-Status-Version | integer | 조건부 | 로그인 당시 계정 상태 버전 | `BILLING_OPERATOR`면 필수 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 201 | data.connectionId | string | N | 접속 번호(UUIDv7) |
| 201 | data.isPopupEnabled | boolean | N | 지금의 팝업 설정 |
| 201 | data.pollIntervalSeconds | integer | N | API-NTF-10을 부를 간격. 5(안) |
| 201 | data.idleTimeoutSeconds | integer | N | 이 시간 동안 받아 가지 않으면 접속 종료. 30(안) |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | NTF_INVALID_REQUEST | 지자체 관리자(`TENANT_MASTER`·`TENANT_GENERAL`)의 소속 지자체 번호(`X-User-Tenant-ID`)가 없어 접속을 등록하지 못함. 같은 누락으로 알림함(API-NTF-06~08)의 수신 범위를 정할 수 없을 때는 403 `NTF_ROLE_NOT_ALLOWED` | — |
| 403 | GWY_FORBIDDEN | RT-GWY-86의 허용 역할 밖이면 Gateway에서 거절 | D-GWY-26 |
| 403 | GWY_ACCOUNT_STATUS_VERSION_MISSING | 청구 운영 담당자의 로그인 당시 계정 상태 버전이 없으면 Gateway에서 거절 | RT-GWY-86 |
| 403 | NTF_ACCOUNT_STATUS_VERSION_REQUIRED | 청구 운영 담당자 요청에 `X-Account-Status-Version`이 없음 | 0.6 계정·Gateway → 청구 담당자 웹 |

```http
POST /me/notification/web-connections HTTP/1.1
Authorization: Bearer <access-token>
```

```json
{
  "data": {
    "connectionId": "0193d4e7-1da0-7fa4-a501-f4c7b1637101",
    "isPopupEnabled": true,
    "pollIntervalSeconds": 5,
    "idleTimeoutSeconds": 30
  }
}
```

<a id="api-ntf-10" name="api-ntf-10"></a>

### 2.10 API-NTF-10 웹 팝업 받기

- GET `/me/notification/web-connections/{connectionId}/popups` · F-NTF-03 알림 저장 및 전송(3·4단계, E3·E5) · D-NTF-06·09·46
- 이 접속에 대기 중인 팝업을 받아 간다. 답으로 내보낸 팝업은 '전달 수단에서 접수'(`delivery.status` `ACCEPTED`)로 기록하고 다시 주지 않는다. 응답이 웹에 닿았는지 모르는 경우는 결과 불명으로 두고 다시 보내지 않는다(D-NTF-09). 팝업을 표시하거나 닫아도 읽음이 되지 않는다(R-NTF-05). 읽음은 API-NTF-08로만 된다.
- 내보내기 직전에 다시 확인하는 것: 유효 시각(`delivery.expires_at`) 전인지, 팝업 설정이 켜져 있는지, 역할·지자체 범위가 그대로인지, 중요 공지가 아닌지(팝업 대상 아님). 청구 수동 확인은 최신 배정의 담당자가 본인이고 사용 상태이며 **로그인 당시 버전(`X-Account-Status-Version`), account 상태 사본 버전, 배정 당시 버전**이 모두 같은지도 확인한다(0.6, ERD `operator_popup_allowed`). 하나라도 어긋나면 그 팝업은 생략으로 끝낸다.
- 만료 전에 기존 접속과 검증된 계정·역할·소속·세션·로그인 버전이 일치할 때만 `last_seen_at`과 `expires_at`을 갱신한다. 만료와 종료를 먼저 검사한다. 접속 변경으로 기존 팝업을 복원하지 않는다.
- 같은 접속의 동시 조회가 한 건을 두 번 가져가지 않도록 응답 전에 전달과 시도 결과를 `UNKNOWN`으로 기록한다. 직렬화한 JSON의 바이트 수를 `Content-Length`에 넣어 웹이 접수 기록을 기다리지 않고 응답 전체를 읽을 수 있게 한다. 응답 쓰기와 flush가 성공한 뒤 접수 기록까지 마친 건만 `ACCEPTED`로 바꾼다. 결과를 확정하지 못하면 `UNKNOWN`을 유지한다. 두 경우 모두 다시 보내지 않는다. 브라우저 표시 여부는 확인하지 않는다.
- 숨긴 탭으로 돌아오면 즉시 조회한다(프론트 제안). 만료 전이면 같은 접속을 갱신한다. 404 `NTF_CONNECTION_NOT_FOUND`이면 API-NTF-09로 다시 등록하고 새 응답의 조회 간격을 쓴다. 이전 접속의 팝업은 넘기지 않으므로 놓친 지자체 통신 장애 등은 알림함(API-NTF-06 알림 목록)에서 확인하도록 안내한다.
- 예를 들어 무응답 종료가 30초(안)이고 마지막 유효 조회가 10시 정각이면 10시 00분 30초부터 만료다. 그 뒤 처음 저장한 통신 장애 알림은 해당 접속에 팝업을 만들지 않는다. 10시 05분에 복귀해 재등록한 관리자는 알림 목록에서 해당 건을 확인할 수 있다. 목록과 안 읽은 건수(API-NTF-07)를 조회해도 읽음으로 바뀌지 않으며 개별 알림을 열 때(API-NTF-08) 읽음이 된다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-ID | string | Y | 계정 번호 | 접속을 등록한 계정과 같아야 함 |
| header | X-User-Role | string | Y | 역할 | 관리자 네 역할, `BILLING_OPERATOR` |
| header | X-User-Tenant-ID | string | 조건부 | 소속 지자체 번호 | 지자체 관리자면 필수 |
| header | X-Session-ID | string | Y | 세션 번호 | 접속을 등록한 세션과 같아야 함 |
| header | X-Account-Status-Version | integer | 조건부 | 로그인 당시 계정 상태 버전 | `BILLING_OPERATOR`면 필수 |
| path | connectionId | string | Y | 접속 번호 | API-NTF-09의 값 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.isPopupEnabled | boolean | N | 지금의 팝업 설정. false면 `popups`는 빈 배열 |
| 200 | data.popups[].notificationId | string | N | 알림 번호. 누르면 API-NTF-08 |
| 200 | data.popups[].sourceService | string | N | 발신 서비스 코드 |
| 200 | data.popups[].kind | string | N | 알림 종류 |
| 200 | data.popups[].title | string | N | 제목 |
| 200 | data.popups[].body | string | N | 내용 |
| 200 | data.popups[].priority | string | N | 급한 정도. `URGENT`, `NORMAL`, `BULK` |
| 200 | data.popups[].receivedAt | string | N | 수신 시각 |
| 200 | data.popups[].tenantId | string | Y | 원인 지자체 번호 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 403 | GWY_FORBIDDEN | RT-GWY-86의 허용 역할 밖이면 Gateway에서 거절 | D-GWY-26 |
| 403 | GWY_ACCOUNT_STATUS_VERSION_MISSING | 청구 운영 담당자의 로그인 당시 계정 상태 버전이 없으면 Gateway에서 거절 | RT-GWY-86 |
| 403 | NTF_ACCOUNT_STATUS_VERSION_REQUIRED | 청구 운영 담당자 요청에 `X-Account-Status-Version`이 없음 | 0.6 계정·Gateway → 청구 담당자 웹 |
| 404 | NTF_CONNECTION_NOT_FOUND | 없는 접속, 등록한 계정·역할·소속·세션·로그인 버전이 다른 접속, 만료되거나 종료된 접속. 웹은 API-NTF-09로 새 접속을 등록하고, 끝난 접속의 대기 팝업은 받지 못함 | F-NTF-03 E3 |

```http
GET /me/notification/web-connections/0193d4e7-1da0-7fa4-a501-f4c7b1637101/popups HTTP/1.1
Authorization: Bearer <access-token>
```

```json
{
  "data": {
    "isPopupEnabled": true,
    "popups": [
      {
        "notificationId": "0193d4e7-1da0-7fa4-a501-f4c7b1637002",
        "sourceService": "RENTAL",
        "kind": "COMM_OUTAGE",
        "title": "지자체 통신 장애가 시작되었습니다",
        "body": "통신이 끊긴 자전거 42대",
        "priority": "NORMAL",
        "receivedAt": "2026-12-19T15:31:02+09:00",
        "tenantId": "001"
      }
    ]
  }
}
```

<a id="api-ntf-11" name="api-ntf-11"></a>

### 2.11 API-NTF-11 공지 목록

- GET `/me/notification/notices` · F-NTF-05 공지 게시·열람·삭제(A1-1) · D-NTF-19, R-NTF-07
- 로그인한 사람에게 게시 중인 공지 가운데 볼 수 있는 것만 게시 시각의 최신순으로 준다. 운영 공지와 약관·정책 변경 공지가 같은 목록에 있다. 14일 제한이 없다. 공지 열람은 개인 알림의 읽음과 별개다.
- `ACCOUNT_OPERATOR`는 대상 역할과 지역이 모두 비어 있는 전체 공지만 열람한다(D-NTF-54). `audience.roles`에 본인이 포함돼도 역할을 지정한 공지는 볼 수 없다. 역할이나 지역 중 하나라도 지정된 공지는 목록에서 제외하고 본문은 게시 종료 여부와 관계없이 404 `NTF_NOTICE_NOT_FOUND`로 답한다.
- 나머지 여덟 역할의 열람 범위(안, 기획·운영 협의 전)는 다음과 같다. `audience.roles`가 비어 있거나 본인 역할을 포함해야 한다. 지자체 관리자·배송기사는 전국 공지와 소속 지역이 대상인 공지만 본다. 시민·중앙 관리자·ROOT·청구 운영 담당자는 소속으로 거르지 않는다. 중요 공지의 개인 발송 대상 여부는 열람 조건이 아니다.
- 운영 공지는 `audience.tenantIds` 전체, 지자체 정책은 저장한 지자체 번호로 지역을 확인한다. 지역 필터를 주면 해당 지역을 명시한 공지만 남기고 전국·플랫폼 약관은 제외한다. 여러 지역에 걸친 공지도 한 번만 주고, 중복된 지역 번호를 제외한 뒤 단일·복수 지역을 구분한다(안).
- 게시 시각 내림차순, 같은 시각은 공지 번호 오름차순이다. 다음 쪽에서도 종류·지역 필터와 요청자의 역할·소속이 같아야 한다.
- 커서의 게시 시각은 UTC 기준 `-4713-11-24T00:00:00Z`부터 `+294276-12-31T23:59:59.999999Z`까지 양 끝을 포함한다. PostgreSQL `timestamptz` 범위를 벗어나면 조회 전에 거절한다.
- 알림 목록(API-NTF-06)처럼 정의하지 않은 쿼리(예: `?_=1`)는 무시하고 커서 조건에도 넣지 않는다(안). 아래 네 쿼리는 각각 한 번만 보낼 수 있고 빈 값과 공백만 있는 값은 거절한다.
- 목록과 본문 모두 기존 `tenantId`를 유지하고 `tenantIds`를 항상 포함한다(안). 앱·웹은 배열이 비어 있을 때만 전국으로 표시한다. `tenantId`만으로는 전국과 복수 지역을 구분할 수 없다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-ID | string | Y | 계정 번호 | Gateway가 붙인 값 |
| header | X-User-Role | string | Y | 역할 | 모든 역할 |
| header | X-User-Tenant-ID | string | 조건부 | 소속 지자체 번호 | 지자체 관리자·배송기사 |
| query | cursor | string | N | 다음 쪽 커서 | 이전 응답의 `nextCursor` |
| query | size | integer | N | 한 쪽 크기 | 1~50, 기본 20 |
| query | noticeType | string | N | 종류로 좁힘 | `GENERAL`, `IMPORTANT`, `TERMS`, `POLICY` |
| query | tenantId | string | N | 지자체로 좁힘. 시민·중앙 관리자·ROOT·청구 운영 담당자만 사용(안) | `001`~`999` |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data[].noticeId | string | N | 공지 번호 |
| 200 | data[].noticeType | string | N | `GENERAL` 일반 운영, `IMPORTANT` 중요 운영, `TERMS` 플랫폼 약관, `POLICY` 지자체 운영 정책 |
| 200 | data[].title | string | N | 제목 |
| 200 | data[].tenantId | string | Y | 단일 지역 번호. 전국·플랫폼 약관·복수 지역은 null(안) |
| 200 | data[].tenantIds | string[] | N | 전국·플랫폼 약관은 `[]`, 단일 지역은 한 개, 복수 지역은 중복 없는 대상 지자체 번호 전체(안) |
| 200 | data[].postedAt | string | N | 게시 시각 |
| 200 | data[].effectiveAt | string | Y | 약관·정책의 시행 시각. 운영 공지는 null |
| 200 | page.nextCursor | string | Y | 다음 쪽 커서 |
| 200 | page.size | integer | N | 한 쪽 크기 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | NTF_INVALID_REQUEST | 정의된 쿼리의 중복·빈 값·형식 오류, 커서의 게시 시각 범위 초과 또는 조회 조건 불일치, 크기·종류·지자체 번호 오류, account 운영 담당자의 지역 필터 지정(D-NTF-54), 지자체 관리자·배송기사의 지역 필터 지정(안) | — |

- 로그인 전과 세션 만료 뒤에는 Gateway가 401로 막아 목록·제목·본문이 나가지 않는다(F-NTF-05 E3, NF-NTF-40). 권한이 없는 공지는 오류 없이 목록에서 빠진다(F-NTF-05 E3).

```http
GET /me/notification/notices?size=20 HTTP/1.1
Authorization: Bearer <access-token>
```

```json
{
  "data": [
    {
      "noticeId": "0193d4e7-1da0-7fa4-a501-f4c7b1637201",
      "noticeType": "IMPORTANT",
      "title": "12월 20일 02시~04시 대여·반납 중단 안내",
      "tenantId": "001",
      "tenantIds": ["001"],
      "postedAt": "2026-12-19T10:00:00+09:00",
      "effectiveAt": null
    },
    {
      "noticeId": "0193d4e7-1da0-7fa4-a501-f4c7b1637202",
      "noticeType": "GENERAL",
      "title": "두 지역의 대여소 정비 안내",
      "tenantId": null,
      "tenantIds": ["001", "002"],
      "postedAt": "2026-12-19T09:00:00+09:00",
      "effectiveAt": null
    },
    {
      "noticeId": "0193d4e7-1da0-7fa4-a501-f4c7b1637203",
      "noticeType": "GENERAL",
      "title": "전국 고객센터 운영 시간 안내",
      "tenantId": null,
      "tenantIds": [],
      "postedAt": "2026-12-19T08:00:00+09:00",
      "effectiveAt": null
    }
  ],
  "page": { "nextCursor": null, "size": 20 }
}
```

<a id="api-ntf-12" name="api-ntf-12"></a>

### 2.12 API-NTF-12 공지 본문

- GET `/me/notification/notices/{noticeId}` · F-NTF-05 공지 게시·열람·삭제(A1-2) · D-NTF-19
- 목록에서 고르거나 개인 알림·링크에서 바로 올 때 쓴다. 2.11과 같은 열람 범위를 다시 확인한 뒤 범위 안에서만 게시 종료를 구분한다. 게시 중일 때만 본문을 준다. 이 조회로 개인 알림의 읽음은 바뀌지 않는다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-ID | string | Y | 계정 번호 | Gateway가 붙인 값 |
| header | X-User-Role | string | Y | 역할 | 모든 역할 |
| header | X-User-Tenant-ID | string | 조건부 | 소속 지자체 번호 | 지자체 관리자·배송기사 |
| path | noticeId | string | Y | 공지 번호 | UUIDv7 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.noticeId | string | N | 공지 번호 |
| 200 | data.noticeType | string | N | 종류 |
| 200 | data.title | string | N | 제목 |
| 200 | data.body | string | N | 본문. 약관·정책 공지는 변경 요약 |
| 200 | data.tenantId | string | Y | 단일 지역 번호. 전국·플랫폼 약관·복수 지역은 null(안) |
| 200 | data.tenantIds | string[] | N | 목록과 같은 배열을 항상 포함(안) |
| 200 | data.postedAt | string | N | 게시 시각 |
| 200 | data.effectiveAt | string | Y | 약관·정책의 시행 시각 |
| 200 | data.documentRef | string | Y | 약관·정책 원문 참조. policy의 공개 열람에서 그 버전을 찾는 값 |
| 200 | data.versionId | string | Y | 약관·정책 원문 버전 번호 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | NTF_INVALID_REQUEST | 공지 번호가 UUIDv7 형식이 아님 | — |
| 404 | NTF_NOTICE_REMOVED | 게시가 종료된 공지(운영자 삭제, 정책 예약 교체·취소). 본문을 주지 않음 | F-NTF-05 E1 |
| 404 | NTF_NOTICE_NOT_FOUND | 없는 공지이거나 요청자의 열람 범위 밖 | F-NTF-05 E3 |

```http
GET /me/notification/notices/0193d4e7-1da0-7fa4-a501-f4c7b1637201 HTTP/1.1
Authorization: Bearer <access-token>
```

```json
{
  "data": {
    "noticeId": "0193d4e7-1da0-7fa4-a501-f4c7b1637201",
    "noticeType": "IMPORTANT",
    "title": "12월 20일 02시~04시 대여·반납 중단 안내",
    "body": "시스템 점검으로 해당 시간에 대여와 반납이 중단됩니다.",
    "tenantId": "001",
    "tenantIds": ["001"],
    "postedAt": "2026-12-19T10:00:00+09:00",
    "effectiveAt": null,
    "documentRef": null,
    "versionId": null
  }
}
```

위 목록에서 각 공지를 열었을 때 본문 `data`의 지역 필드 예시(안)

| 공지 | `tenantId` | `tenantIds` |
|---|---|---|
| 대여·반납 중단(단일) | `"001"` | `["001"]` |
| 대여소 정비(복수) | `null` | `["001", "002"]` |
| 고객센터 운영 시간(전국) | `null` | `[]` |

<a id="api-ntf-13" name="api-ntf-13"></a>

### 2.13 API-NTF-13 공지 게시

- POST `/central/notification/notices` · F-NTF-05 공지 게시·열람·삭제(기본 흐름 1·2, P1) · D-NTF-18, R-NTF-06·08
- 운영자가 일반·중요 운영 공지를 게시한다. Gateway와 notification 모두 일반 세션의 중앙 MASTER만 허용한다(D-NTF-50). 약관·정책 공지는 이 API로 만들지 않는다(F-NTF-06 약관·정책 변경 공지 자동 게시·내림).
- 게시 결과만 동기로 답한다. 중요 공지는 지정한 범위를 저장하고 개인 알림 대상 수집(P1)을 시작한다. 요청 가능한 범위에 EV-NTF-02를 보내며 회신이나 개인 발송 결과를 기다리지 않는다. 묶음 회신은 미정이다(7장).
- 예를 들어 `IMPORTANT`에 `tenantIds=[]`, `roles=["CITIZEN"]`, `sources=["RENTAL"]`만 지정하면 201과 `isPersonalSendStarted=true`를 답한다. 전국 Rental은 지역 목록의 출처를 합의할 때까지 범위만 저장하므로 최초·복구 요청은 모두 0건이다(4.2, #796).
- 같은 게시 계정이 멱등 키 보관 기간 안에 같은 `Idempotency-Key`와 내용으로 재시도하면 삭제 후에도 최초 게시 결과를 그대로 답한다.
- RT-GWY-81에서 일반 세션을 확인한다. 게시·삭제 모두 Gateway가 보낸 세션 번호와 중앙 MASTER 역할을 확인한다. `X-Session-Type`은 신고 전용이라 없어도 되며, 전달되면 `NORMAL`만 허용한다.
- (안) `ACCOUNT_OPERATOR`는 전체 공지만 볼 수 있어(D-NTF-54) 다른 역할과 함께라도 명시하면 400 `NTF_INVALID_REQUEST`로 거절한다. 지역·역할을 모두 비운 일반 공지는 그대로 열람할 수 있다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-ID | string | Y | 게시한 운영자(`notice.posted_by`) | Gateway가 붙인 값 |
| header | X-User-Role | string | Y | 역할 | `CENTRAL_MASTER`(안) |
| header | Idempotency-Key | string | Y | 게시 요청 키 | 80자 이하 |
| body | noticeType | string | Y | 중요도 | `GENERAL`, `IMPORTANT` |
| body | title | string | Y | 제목 | 1~200자(안) |
| body | body | string | Y | 본문 | 1~20,000자(안) |
| body | audience | object | 조건부 | 발송·열람 범위. `IMPORTANT`면 필수, `GENERAL`이면 선택(없으면 로그인한 모든 역할이 열람) | 아래 세 값 |
| body | audience.tenantIds | string[] | 조건부 | 영향받는 지역. 빈 배열이면 전국 | 숫자 세 자리. `IMPORTANT`면 필수 |
| body | audience.roles | string[] | 조건부 | 영향받는 역할 | `CITIZEN`, `DRIVER`. `IMPORTANT`면 하나 이상. `GENERAL`은 관리자 역할도 가능 |
| body | audience.sources | string[] | 조건부 | 시민 대상을 고를 서비스(안). `RENTAL` 그 지역에서 대여 중인 시민, `BILLING` 그 지역 이용권 보유자 | `IMPORTANT`이고 `roles`에 `CITIZEN`이 있으면 하나 이상 |
| body | sendValidUntil | string | N | 개인 발송의 유효 시각 | 게시 시각보다 뒤. 없으면 게시 뒤 24시간(안) |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 201 | data.noticeId | string | N | 게시한 공지 번호 |
| 201 | data.noticeType | string | N | 종류 |
| 201 | data.status | string | N | `POSTED` 게시 중 |
| 201 | data.postedAt | string | N | 게시 시각 |
| 201 | data.isPersonalSendStarted | boolean | N | 개인 알림 대상 수집 절차를 시작했는지. `IMPORTANT`면 true, `GENERAL`이면 false. 제공처별 요청 발행이나 개인 발송 여부를 나타내지 않음 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | NTF_INVALID_REQUEST | 제목·본문 누락, 값 범위 밖, 약관·정책 종류를 지정 | — |
| 400 | NTF_NOTICE_SCOPE_REQUIRED | 중요 공지인데 지역·역할·대상 서비스 가운데 빠진 것이 있음. 게시와 개인 발송을 시작하지 않음. `message`에 빠진 범위를 적음 | F-NTF-05 E2 |
| 403 | NTF_ROLE_NOT_ALLOWED | 게시 권한이 없는 역할 | F-NTF-05 사전 조건 |
| 409 | NTF_IDEMPOTENCY_KEY_CONFLICT | 같은 키로 다른 내용을 제출 | — |

```http
POST /central/notification/notices HTTP/1.1
Authorization: Bearer <access-token>
Idempotency-Key: notice-20261219-01
Content-Type: application/json

{"noticeType":"IMPORTANT","title":"12월 20일 02시~04시 대여·반납 중단 안내","body":"시스템 점검으로 해당 시간에 대여와 반납이 중단됩니다.","audience":{"tenantIds":["001"],"roles":["CITIZEN","DRIVER"],"sources":["RENTAL"]},"sendValidUntil":"2026-12-20T04:00:00+09:00"}
```

```json
{
  "data": {
    "noticeId": "0193d4e7-1da0-7fa4-a501-f4c7b1637201",
    "noticeType": "IMPORTANT",
    "status": "POSTED",
    "postedAt": "2026-12-19T10:00:00+09:00",
    "isPersonalSendStarted": true
  }
}
```

<a id="api-ntf-14" name="api-ntf-14"></a>

### 2.14 API-NTF-14 공지 삭제

- DELETE `/central/notification/notices/{noticeId}` · F-NTF-05 공지 게시·열람·삭제(A2) · R-NTF-06
- 게시 중인 공지의 게시를 끝낸다. 행은 지우지 않고 `REMOVED`로 바꾼다. 중요 운영 공지면 남은 개인 알림의 저장·전송·재시도를 멈추고 이미 저장한 알림은 둔다(F-NTF-03 E5). 삭제할 수 있는 것은 일반·중요 운영 공지뿐이다. 약관·정책 공지는 policy의 EV-POL-04로만 내리고(F-NTF-06), 이 API로 요청하면 거절한다(D-NTF-50).
- 이미 게시가 끝난 공지에 다시 오면 처음 종료한 시각을 그대로 답한다.
- (안) 운영 화면은 게시 성공 시 받은 공지 번호·게시 시각을 삭제 선택에 쓴다. 게시 응답을 놓쳤을 때만 같은 계정이 키 보관 기간 안에 같은 키와 내용으로 재시도한다. 다른 계정이거나 기간이 지나면 새 글이 생길 수 있어 조회 목적으로 게시를 호출하지 않는다. 삭제를 위해 별도 목록이나 대상 계정을 제공하거나 API-NTF-11·12의 열람 권한을 넓히지 않는다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-ID | string | Y | 삭제한 운영자(`notice.removed_by`) | Gateway가 붙인 값 |
| header | X-User-Role | string | Y | 역할 | `CENTRAL_MASTER`(안) |
| path | noticeId | string | Y | 공지 번호 | UUIDv7 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.noticeId | string | N | 공지 번호 |
| 200 | data.status | string | N | `REMOVED` 게시 종료 |
| 200 | data.removedAt | string | N | 게시 종료 시각 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | NTF_INVALID_REQUEST | 공지 번호가 UUIDv7 형식이 아님 | — |
| 403 | NTF_ROLE_NOT_ALLOWED | 삭제 권한이 없는 역할 | F-NTF-05 사전 조건 |
| 409 | NTF_NOTICE_NOT_DELETABLE | 약관·정책 공지(`TERMS`·`POLICY`) | F-NTF-05 사전 조건, D-NTF-50 |
| 404 | NTF_NOTICE_NOT_FOUND | 없는 공지 | — |

```http
DELETE /central/notification/notices/0193d4e7-1da0-7fa4-a501-f4c7b1637201 HTTP/1.1
Authorization: Bearer <access-token>
```

```json
{
  "data": {
    "noticeId": "0193d4e7-1da0-7fa4-a501-f4c7b1637201",
    "status": "REMOVED",
    "removedAt": "2026-12-19T18:00:00+09:00"
  }
}
```

## 3. 내부 API

notification은 `/internal` API를 제공하지 않는다. 알림 요청은 모두 이벤트로 받는다(공통 설계 10.3, D-NTF-01). notification이 멈춰도 요청한 업무는 계속되고, 복구한 뒤 밀린 이벤트를 유효 시각과 중복 기준으로 다시 거른다.

**호출하는 상대 API**

| 제공 서비스 | 기능 번호와 이름 | 상대 문서 링크 | 쓰는 목적 | 무응답 처리 |
|---|---|---|---|---|
| 없음 | — | — | 발송·저장·조회 어디에서도 다른 서비스를 동기로 부르지 않는다(0.6 발송 시 업무 조회, D-NTF-35·42, D-GWY-17) | — |

앱·웹이 알림을 연 뒤 연결 화면에서 부르는 API는 notification의 호출이 아니다. 참고로 적는다.

| 알림 | 앱·웹이 여는 상대 API |
|---|---|
| 청구 수동 확인(BIL_MANUAL_CHECK, BIL_DIFF_REFUND_UNCONFIRMED) | [API-BIL-17](../billing/Billing_API명세서.md#api-bil-17) 본인 배정 건 상세. billing이 현재 배정과 세 버전을 다시 확인 |
| 신고 답변·종료(RPT_REPLY, RPT_REPORT_CLOSED) | [API-RPT-03](../report/Report_API명세서.md#api-rpt-03) |
| 신규 신고·도난 보류 재알림(RPT_NEW_REPORT, RPT_THEFT_HOLD_REALERT) | 지자체 관리자는 [API-RPT-05](../report/Report_API명세서.md#api-rpt-05), 중앙 MASTER는 [API-RPT-09](../report/Report_API명세서.md#api-rpt-09) |
| 비콘 점검 접수(STN_BEACON_INSPECTION_RECEIVED) | [API-STN-09](../station/Station_API명세서.md#api-stn-09) |
| 원본 정정(ITG_SOURCE_CORRECTION) | [API-ITG-04](../integration/Integration_API명세서.md#api-itg-04) |

## 4. 보내는 이벤트

공통 봉투는 공통 규격 4.2를 따른다. 두 이벤트 모두 기능명세서에서 '제안'이고 번호가 없던 것이다. 받는 서비스의 확인 전까지 (안)이다. 업무 변경과 같은 트랜잭션에서 아웃박스에 넣는다.

<a id="ev-ntf-01" name="ev-ntf-01"></a>

### 4.1 EV-NTF-01 정책 공지 처리 회신

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `central.notification.policy-notice-processed` | reservationId | 1 | F-NTF-06 약관·정책 변경 공지 자동 게시·내림 4단계. `policy_receipt`가 `DONE` 또는 `IGNORED`가 될 때, 그리고 이미 끝낸 요청을 다시 받았을 때(E2) | policy(공지 처리 확인, `notice_dispatch`) |

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| reservationId | string | Y | [EV-POL-04](../policy/Policy_API명세서.md#ev-pol-04)의 `reservationId` |
| versionId | string | Y | 요청의 `versionId`(게시하거나 내린 대상 버전) |
| changeNo | integer | Y | 요청의 `changeNo` |
| noticeAction | string | Y | 요청받은 작업. EV-POL-04의 `noticeAction` 그대로. `PUBLISH` 게시, `REPLACE` 교체, `REMOVE` 내림 |
| result | string | Y | `DONE` 그 작업을 끝냄, `IGNORED` 같은 예약의 더 새 변경을 이미 처리해 반영하지 않음 |
| tenantId | string | N | 지자체 운영 정책이면 지자체 번호, 플랫폼 약관이면 null |
| noticeId | string | N | 게시한 공지 번호. 내림만 했거나 반영하지 않았으면 null |
| processedAt | string | Y | 처음 처리를 끝낸 시각. 다시 회신해도 같은 값 |

- 네 값(`reservationId`·`versionId`·`changeNo`·`noticeAction`)은 받은 EV-POL-04의 값을 그대로 돌려준다. policy `notice_dispatch`의 유일 제약(`uq_notice_dispatch_notice`)과 같은 단위이고, policy는 이 네 값으로 미확인 요청을 닫는다(Policy API 명세서 5장).
- 완료된 요청을 다시 받으면 글을 바꾸지 않고 `policy_receipt`의 최초 결과·`processed_at`·공지 번호를 새 봉투로 회신한다. 새 변경에 밀린 미처리 건은 IGNORED로 끝내고 같은 결과만 재회신한다.
- `tenantId`도 요청의 값 그대로다. `documentType`은 돌려주지 않는다(네 값으로 요청이 정해짐).
- 교체가 일부만 끝났으면(이전 글만 내림) 회신하지 않고 남은 작업을 마친 뒤 한 번 보낸다. 대상이나 순서를 알 수 없어 보류한 요청(F-NTF-06 E1)도 회신하지 않는다. policy는 회신이 없는 요청을 같은 업무 키에 새 `eventId`로 다시 보내고, 최초 요청 뒤 5분(안) 동안 회신이 없으면 EV-COM-01 `POL_NOTICE_UNCONFIRMED`를 낸다.
- policy는 회신을 기다리지 않고 시행한다. 회신이 늦거나 빠져도 시행에 영향이 없다.

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1637301",
  "eventType": "EV-NTF-01",
  "schemaVersion": 1,
  "occurredAt": "2026-12-19T11:00:03+09:00",
  "tenantId": "001",
  "payload": {
    "reservationId": "0193d4e7-1da0-7fa4-a501-f4c7b1635001",
    "versionId": "0193d4e7-1da0-7fa4-a501-f4c7b1635002",
    "changeNo": 12,
    "noticeAction": "PUBLISH",
    "result": "DONE",
    "tenantId": "001",
    "noticeId": "0193d4e7-1da0-7fa4-a501-f4c7b1637202",
    "processedAt": "2026-12-19T11:00:03+09:00"
  }
}
```

<a id="ev-ntf-02" name="ev-ntf-02"></a>

### 4.2 EV-NTF-02 중요 공지 대상 요청

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `central.notification.notice-audience-requested` | noticeId | 1 | F-NTF-05 공지 게시·열람·삭제 P1. 중요 공지를 게시했을 때 제공 서비스·범위(`audience_source`)마다 한 번, 빠진 묶음을 다시 요청할 때(P1-3) | 대상을 가진 서비스(지역 rental, billing 등. 확인 필요) |

**대상 제공 협의안** · 게시 시각 기준으로 지역 Rental이 대여 중 시민, Billing이 해당 이용권 보유자, Account가 소속 기사, FieldOps가 지정 작업 배정 기사를 회신한다. 대상이 없으면 빈 묶음을 명시하고 같은 계정은 한 번만 저장한다. 발행 서비스별 회신 번호와 범위를 협의한다.

- (안) 첫 요청은 중복 지역·역할·서비스를 한 번만 센다. 시민은 지정한 서비스별로 `RENTAL`의 `RIDING`과 `BILLING`의 `PASS_HOLDER`, 기사는 `ACCOUNT`의 `AFFILIATED`로 요청한다. 지정 작업 번호가 없는 API-NTF-13에서 FieldOps에 전체 작업을 요청하지 않는다.
- (안) 지역 배열을 생략하면 중요 공지를 거절하고, 빈 배열은 전국으로 보아 `scopeKey`의 지역 부분을 `ALL`로 둔다. 전국 Rental은 지역마다 0명과 누락을 확인하도록 notification이 나누는 안이다(#796). 게시 당시 지역 목록의 출처를 합의하기 전에는 이 범위만 저장하고 최초·복구 요청과 회신 처리를 보류한다. `isPersonalSendStarted`는 대상 수집 절차를 시작했다는 뜻이며 모든 제공처에 요청을 보냈다는 뜻은 아니다. 중앙 Billing·Account의 전국 범위는 유지한다.

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| noticeId | string | Y | 공지 번호 |
| postedAt | string | Y | 게시 시각. 대상은 이 시각 기준으로 고름 |
| sourceService | string | Y | 대상을 줄 서비스 코드. `RENTAL`, `BILLING` 등 |
| scopeKey | string | Y | 요청한 제공 범위 키. `{지자체 번호}:{역할}:{대상 조건}`(안) |
| tenantId | string | N | 영향받는 지자체. 전국이면 null |
| role | string | Y | 대상 역할. `CITIZEN`, `DRIVER` |
| requestType | string | Y | `FIRST` 처음 요청, `RECOVERY` 빠진 묶음 다시 요청, `CHECK` 첫 회신도 없어 대상 유무부터 확인 |
| missingBatchNos | integer[] | 조건부 | `RECOVERY`일 때 다시 받을 묶음 번호 |
| validUntil | string | Y | 개인 발송의 유효 시각. 이 뒤에 온 묶음은 저장하지 않음 |

- 봉투의 `tenantId`는 `payload.tenantId`와 같다. 지역 서비스는 자기 지자체의 요청만 처리한다(공통 규격 4.3의 4번).
- 받은 서비스는 게시 시각 기준의 대상 계정을 묶음으로 답한다(5.5 중요 공지 대상 묶음). 과거 이용 이력만으로 넣지 않는다(R-NTF-08). 대상이 없으면 0명으로 답한다.
- 공지가 게시 종료되거나 `validUntil`이 되면 다시 요청하지 않는다.

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1637302",
  "eventType": "EV-NTF-02",
  "schemaVersion": 1,
  "occurredAt": "2026-12-19T10:00:01+09:00",
  "tenantId": "001",
  "payload": {
    "noticeId": "0193d4e7-1da0-7fa4-a501-f4c7b1637201",
    "postedAt": "2026-12-19T10:00:00+09:00",
    "sourceService": "RENTAL",
    "scopeKey": "001:CITIZEN:RIDING",
    "tenantId": "001",
    "role": "CITIZEN",
    "requestType": "FIRST",
    "missingBatchNos": [],
    "validUntil": "2026-12-20T04:00:00+09:00"
  }
}
```

## 5. 받는 이벤트

payload는 보내는 서비스의 명세서가 원본이다. 여기에는 notification이 쓰는 필드와 중복·순서 판정, 처리 기능만 적는다. 5.3~5.5는 다른 17개 API 명세서의 4장에서 notification이 수신 서비스인 절을 대조한 결과다. 필드 이름은 모두 발행자 문서의 것이다.

- 컨슈머 그룹은 `notification-central` 하나다. 지역 토픽은 배포 목록(`moduta.tenants`)과 `regionTopics`로 구성한다(디렉터리 설계 4.12). 재시도도 원래 토픽의 지역과 봉투가 같아야 한다.
- 어느 이벤트인지와 발신 서비스는 토픽으로 가른다. 봉투의 `eventType`으로 발신자를 추정하지 않는다. 토픽에 맞는 이벤트 번호와 판만 받는다. 같은 `eventId`는 `processed_event`로 한 번만 처리하고, 다른 `eventId`로 다시 온 같은 요청은 아래 업무 키로 거른다.
- 알림 요청과 운영 경보 요청은 유효 시각(`validUntil`)이 된 뒤에 처음 처리하면 저장도 전달도 하지 않는다. 다시 받아도 처음의 수신 시각, 유효 시각, 원인 번호를 바꾸지 않는다(R-NTF-02·03, D-NTF-36).

### 5.1 알림 요청의 공통 항목 대응

공통 설계 10.3의 여덟 항목을 발행자가 어떤 필드로 보내고 notification이 어디에 두는지다.

| 10.3의 항목 | 발행자 필드(다수가 쓰는 이름) | `send_request` 컬럼 | notification의 처리 |
|---|---|---|---|
| 알림 종류 | `alertType` | `kind` | 그대로 저장. 전달 수준은 5.3의 표로 정함 |
| 수신 대상 | `targetUserId` / `targetRoles` + `targetTenantId` / `assigneeId` / `target` | `target_type`, `target_id`, `tenant_id` | 5.2의 대응표. 대상이 여럿이면(역할 둘) 대상마다 한 줄 |
| 업무 발생 시각 | `occurredAt`(payload) | `occurred_at` | 봉투가 아니라 payload의 값을 씀. 봉투의 `occurredAt`은 최초 요청 시각(`requested_at`)으로 씀 |
| 발송 유효 시각 | `validUntil` | `expires_at` | 저장 직전과 매 전송 직전에 비교. 이 시각과 같거나 지나면 중단 |
| 급한 정도 | `priority` | `priority` | `URGENT`, `NORMAL`, `BULK`. 처리 우선순위에만 쓰고 푸시·팝업 여부와는 무관 |
| 원인 번호 | `causeId` | `cause_id` | 발신 서비스·종류·대상과 함께 중복 기준(R-NTF-03). 청구 담당자 알림은 5.3의 업무 번호·배정 변경 순서 사용 |
| 문구에 필요한 값 | `params` | `payload` | 문구용 값만 제목·내용과 API-NTF-08의 `params`에 사용. `RETURN_DONE`의 `lockReceivedAt`은 지연 측정에만 사용(5.2) |
| 업무 번호 | `businessId` | `business_ref` | API-NTF-06·08의 `businessId`. 청구 수동 확인은 업무별 배정 순서의 기준 |
| (봉투) 발신 서비스 | 토픽의 서비스 이름 | `source_service` | `rental` → `RENTAL`, `field-ops` → `FIELD_OPS` |
| (청구) 배정 변경 순서 | `assignSeq` | `assignment_no` | `billing_assignment.assignment_no`와 비교 |

### 5.2 발행자마다 다른 필드와 값의 대응

발행자 문서를 고치기 전까지 notification은 아래처럼 읽는다. 오른쪽 열의 '맞출 곳'은 7장과 같다.

**수신 대상**

| 발행자의 표현 | 쓰는 이벤트 | notification이 읽는 값 | 맞출 곳 |
|---|---|---|---|
| `targetUserId` | EV-ACC-11, EV-RNT-07, EV-BIL-03(시민), EV-MIL-02(적립), EV-RPT-02·04, EV-FOP-03(기사) | `target_type` `APP`, `target_id` = 계정 번호 | 없음 |
| `targetRoles`(account 역할 코드) + `targetTenantId` | EV-STN-02, EV-ITG-01, EV-RPT-01·03, EV-FOP-03(미발견), EV-MIL-02(예산, `["CENTRAL_MASTER"]`), EV-TNT-04·05, EV-ACC-09 | 역할마다 `WEB_ROLE` 한 줄. `target_id` = 역할 코드 | 없음(이 표현이 기준) |
| `target` `USER` / `BILLING_OPERATOR`, `targetRoles: ["BILLING_OPERATOR"]`, `assigneeId` | EV-BIL-03 | `USER`면 `targetUserId`로 `APP`. `BILLING_OPERATOR`면 `assigneeId`로 `WEB_OPERATOR`(그 계정에만) | 없음 |
| `target` `ROOT` | EV-COM-01(11개 문서 모두) | `target_type` `OPS`, `target_id` = 기본 운영 채널 | 없음 |
| `targetPermission` `F-STN-04` | EV-STN-02 | 쓰지 않음. 역할로만 저장하고, 열 때 station이 권한을 다시 확인 | 없음(참고 값) |
| `requesterId`(요청한 지자체 MASTER의 계정 번호) | EV-ACC-09 | 쓰지 않음. `targetRoles` + `targetTenantId`로 `WEB_ROLE` 한 줄. 지자체 MASTER는 지자체마다 한 계정이라 같은 계정에 감. EV-BIL-03의 `assigneeId`(`WEB_OPERATOR`)와 뜻이 달라 이름을 나눔 | 없음(참고 값) |

- 지자체 역할(`TENANT_MASTER`, `TENANT_GENERAL`)인데 `targetTenantId`가 없으면 대상을 정할 수 없어 보류한다(F-NTF-03 E1). 중앙 역할은 `targetTenantId`가 없어도 된다.
- `send_request.tenant_id`에는 봉투의 `tenantId`(원인 지자체)를 둔다. 중앙 역할이 받는 지역 알림(운영 종료 뒤의 신고, 예산 소진)도 지자체로 좁혀 볼 수 있다.

**급한 정도**

| 발행자의 값 | 쓰는 이벤트 | notification이 읽는 값 | 맞출 곳 |
|---|---|---|---|
| `URGENT`, `NORMAL`, `BULK` | 모든 발행자 | 그대로 | 없음 |

**배정 변경 순서와 배정 구분**

| 발행자의 필드 | 쓰는 이벤트 | notification의 컬럼 | 값 대응 |
|---|---|---|---|
| `assignSeq`(payload 최상위) | EV-BIL-03 | `billing_assignment.assignment_no`, `send_request.assignment_no` | 업무 번호(`businessId` = `task_id`)마다 더 큰 값만 배정 변경에 반영. 차액 환불 미확정 안내는 현재 배정 순서로 대조하며 배정을 바꾸지 않음 |
| `assigneeId`, `assigneeVersion` | EV-BIL-03 | `billing_assignment.operator_id`, `assigned_state_version` | 해제면 둘 다 null로 저장 |
| `assignAction` `ASSIGNED`·`REASSIGNED`·`RELEASED` | EV-BIL-03의 `BIL_MANUAL_CHECK` | 컬럼 없음. `operator_id`가 비면 해제 | `REASSIGNED`·`RELEASED`면 이전 담당자(`previousAssigneeId`)의 기존 알림에 `markReason`을 달고 남은 팝업을 끝냄 |
| `params.assignSeq` | EV-FOP-03 | `field_assignment.assignment_no` | 지자체·작업(`params.taskId`)·기사(`targetUserId`)마다 더 큰 값만 반영하고 같은 대상의 이전 순서 대기·재시도 푸시를 `ASSIGNMENT_CHANGED`로 종료 |
| `params.changeType` `ASSIGN`·`RELEASE`·`QUANTITY`·`DESTINATION` | EV-FOP-03 | `field_assignment.action`에 그대로 저장 | `DESTINATION`은 같은 기사의 목적지 변경이다. 업무·기사별 변경 순서를 유지하고 배정을 새로 만들지 않는다 |

**그 밖의 차이**

| 차이 | 어디 | notification의 처리 | 맞출 곳 |
|---|---|---|---|
| 지자체와 무관한 이벤트의 봉투 `tenantId`가 `null` | account EV-ACC-02(시민)·04·08 | `send_request.tenant_id`를 비움 | 없음 |
| EV-COM-01 운영 경보의 봉투 `tenantId`가 `null` | [Account 4.10](../account/Account_API명세서.md#ev-com-01)에서 보내는 경보 중에는 `ACC_WITHDRAWAL_UNRESOLVED`만 해당(`params.tenantId` 필드 없음)<br>[Billing 4장](../billing/Billing_API명세서.md#4-보내는-이벤트)·[4.3](../billing/Billing_API명세서.md#ev-com-01)의 `BIL_USAGE_MARK_STALE`·`BIL_WITHDRAWAL_CONFLICT`<br>[Mileage 4.2](../mileage/Mileage_API명세서.md#ev-com-01)의 `MIL_NO_ANNUAL_BUDGET` | `send_request.tenant_id`를 비움. 운영 경보의 중복 색인은 `coalesce(tenant_id, '000')`로 봄 | 없음 |
| 봉투 `tenantId`와 `params.tenantId`가 같음 | account EV-COM-01 중 `ACC_DRIVER_STOP_UNRESOLVED`·`ACC_TENANT_FOLLOWUP_FAILED` | 봉투의 지자체 번호를 `send_request.tenant_id`에 저장 | 없음 |
| `alertType`에 서비스 접두어가 없음(`RETURN_DONE` 등 11개) | rental EV-RNT-07 | 발신 서비스와 함께 보므로 그대로 받음 | 없음(이름만 다름) |
| 원인 번호가 UUIDv7이 아니라 업무값을 이은 문자열 | rental, billing, mileage, payment, field-ops, report(EV-RPT-02) | `cause_id`가 `text`라 그대로 받음. 길이는 200자 이하로 받음(안) | 없음 |
| 전달 수단을 발행자가 지정(`params.channel` `INBOX`·`INBOX_PUSH`) | EV-RPT-04 | 그 값대로 전달(D-RPT-15) | 없음 |
| 반납 완료 안내 지연(NF-NTF-05)의 시작 시각 | rental EV-RNT-07 `RETURN_DONE`의 `params.lockReceivedAt` | `send_request.payload`의 최상위 키 `lockReceivedAt`에 시간대가 포함된 ISO 8601 문자열을 그대로 저장. 재전송·복구 때도 최초 값을 유지. 같은 `request_id`의 `inbox_item.received_at`까지 측정(D-NTF-39). 반납 확정 시각(`occurredAt`)으로 대체하지 않음. 중앙에 자리 다시 잡기를 요청한 대여는 발행값이 null. 다른 발송 요건을 충족하고 이 시각만 없으면 F-NTF-03 E1을 적용하지 않고 알림은 그대로 보내되 지연 측정에서만 제외(안). 시작 시각이 없는 건과 알림함에 저장되지 않은 건은 따로 세고 0초로 계산하지 않음 | 대여와 누락 처리안 확인 |
| 운영 경보의 메시지 키가 `paymentId` | payment EV-COM-01 | 키는 쓰지 않음. 중복은 원인 번호로 | 없음 |

### 5.3 알림 요청 이벤트

발행자가 `params`에 문구용 필드를 추가하면 notification의 `InboxMessageFields`에서 해당 알림 종류의 필드 목록도 함께 갱신한다. 목록에 없는 값은 [API-NTF-08 개별 열기·읽음 처리](#api-ntf-08)의 `data.params`에 나오지 않는다. 측정·전달·순서 판정에만 쓰는 필드는 목록에 넣지 않는다.

모두 F-NTF-03 알림 저장 및 전송이 처리한다. 발신 서비스·알림 종류·원인 번호·대상으로 중복을 거르고 지역 발신 APP은 관할도 포함한다(`uq_send_request_app`·`uq_send_request_role`). 청구 담당자 알림은 아래 EV-BIL-03의 업무 번호와 배정 변경 순서를 쓴다. 누락은 notification이 찾지 않는다. 발행자가 아웃박스로 같은 원인 번호를 다시 보내고, 유효 시각이 지나면 버린다.

| 이벤트·원본 링크 | 발행 서비스 | 토픽 | 사용하는 필드 | 중복·순서 판정 | 처리 기능·누락 복구 |
|---|---|---|---|---|---|
| [EV-RNT-07 알림 요청](../rental/Rent_API명세서.md#ev-rnt-07) | 지역 rental | `{tenantId}.rental.notification-requested` | 공통 항목, `targetUserId` 또는 `targetRoles`+`targetTenantId`, `params`(종류별. `RETURN_DONE`은 `params.lockReceivedAt`) | `causeId`(`{대여 번호}:{알림 종류}:{차수}`, 통신 장애는 `{지자체 번호}:{장애 시작 시각}`)와 대상. 순서 없음 | 시민 9종과 관리자 1종, 뒤늦은 대여 확정. `LATE_CONFIRMED`는 `validUntil`(반납 예정 시각)로만 끊고 rental에 다시 묻지 않음(D-RNT-150) |
| [EV-BIL-03 알림 요청](../billing/Billing_API명세서.md#ev-bil-03) | billing | `central.billing.alert-requested` | 공통 항목, `target`, `targetUserId`, `assigneeId`, `assigneeVersion`, `assignSeq`, `assignAction`, `previousAssigneeId`, `params` | 시민은 `alertType`·`causeId`·대상별 한 번. 청구 담당자는 `alertType`·`businessId`·`assignSeq`·`assigneeId`별 한 번(`uq_send_request_operator`). 배정 순서가 같아도 배정 알림과 미확정 안내를 구분 | 시민 9종(결제·일반 환불 결과 4종 포함)과 청구 업무 배정·재배정·해제, 차액 환불 미확정 안내. 해제는 새 알림 없이 기존 알림 표시와 팝업 중단만. 담당 계정이나 배정 당시 버전이 빠진 배정은 보류(`billing_assignment.is_pending`) |
| [EV-MIL-02 마일리지 적립·예산 알림 요청](../mileage/Mileage_API명세서.md#ev-mil-02) | mileage | `central.mileage.alert-requested` | 공통 항목, `targetUserId` 또는 `targetRoles`, `params.rentPaid`·`returnPaid`·`totalPaid`, `params.targetMonth`·`tenantId`·`exhaustSeq` | `causeId`(적립은 대여 번호, 배정 실패는 `ALLOCATION_FAILED:{연월}`, 소진은 `{연월}:{지자체 번호}:{소진 횟수}`)와 대상 | 시민 적립 1종(알림함만), 중앙 MASTER 예산 2종(웹 알림함만). 0P는 오지 않음 |
| [EV-RPT-01 지자체 관리자 신규 신고 알림 요청](../report/Report_API명세서.md#ev-rpt-01) | 지역 report | `{tenantId}.report.new-report-alert-requested` | 공통 항목, `targetRoles`, `params.reportType`·`subType`·`isRidingAtReport`·`isLossInUse` | `causeId`(신고 번호)와 역할·지자체 | 관리자 2종. 팝업 여부는 `params`로 판정(아래 표). 대여 상태를 다시 묻지 않음 |
| [EV-RPT-02 신고 답변 알림 요청](../report/Report_API명세서.md#ev-rpt-02) | 지역 report | `{tenantId}.report.reply-alert-requested` | 공통 항목, `targetUserId`, `params.changeKind`·`replySeq` | `causeId`(`{신고 번호}:{답변 차수}`)와 대상 | 시민 2종. `NEW`는 알림함과 푸시, `EDIT`는 알림함만 |
| [EV-RPT-03 도난 보류 신고 재알림 요청](../report/Report_API명세서.md#ev-rpt-03) | 지역 report | `{tenantId}.report.theft-hold-realert-requested` | 공통 항목, `targetRoles`, `params.realertScope`·`receivedAt` | `causeId`(신고 번호)와 역할·지자체. 신고당 한 번 | `TENANT_AND_CENTRAL`이면 지자체 관리자에게 상세와 조건부 팝업(안), 중앙 MASTER에게 집계를 알림함만. `CENTRAL_ONLY`면 중앙 MASTER에게 상세와 조건부 팝업(안). 29종 집계 밖 |
| [EV-RPT-04 신고 종료 안내 요청](../report/Report_API명세서.md#ev-rpt-04) | 지역 report | `{tenantId}.report.close-notice-requested` | 공통 항목, `targetUserId`, `params.closeReason`·`channel`·`bikeNo` | `causeId`(신고 번호)와 대상. 신고당 한 번 | `channel`이 `INBOX`면 알림함만, `INBOX_PUSH`면 알림함과 푸시(D-RPT-15) |
| [EV-FOP-03 현장 작업 알림 요청](../field-ops/FieldOps_API명세서.md#ev-fop-03) | 지역 field-ops | `{tenantId}.field-ops.work-alert-requested` | 공통 항목, `targetUserId` 또는 `targetRoles`, `params.taskId`·`assignSeq`·`changeType`·`oldQty`·`newQty`·`oldStationId`·`newStationId`·`bikeNo`·`notFoundId` | `causeId`(`{작업 번호}:{배정 변경 순서}`, 미발견은 미발견 번호)와 대상. 지자체·작업·기사마다 더 큰 `assignSeq`만 반영하고, 한 기사의 변경이 다른 기사의 해제를 지우지 않음(D-FOP-18) | 기사 3종, 수량 변경, 관리자 1종. 늦게 온 옛 배정은 저장·푸시하지 않고 유효한 해제만 한 번 처리 |
| [EV-ITG-01 원본 정정](../integration/Integration_API명세서.md#ev-itg-01) | 지역 integration | `{tenantId}.integration.source-correction-requested` | 공통 항목, `targetRoles`, `targetTenantId`, `params.errorClass` | `causeId`와 역할·지자체. 예외마다 한 번. `CHECK_MISMATCH`는 integration이 원본 정정 필요 확인 전까지 발행에서 제외. 회원 이관의 전화번호 오류·번호 중복·이름 불일치 보류(integration 6장의 오류 분류 `ITG_PHONE_INVALID`·`ITG_MEMBER_CONFLICT`·`ITG_NAME_MISMATCH`)도 같은 형식으로 받고 이름·전화번호는 받지 않음 | 해당 지자체 MASTER의 웹 알림함만. 팝업·푸시 없음(D-ITG-40) |
| [EV-STN-02 비콘 점검 접수](../station/Station_API명세서.md#ev-stn-02) | 지역 station | `{tenantId}.station.beacon-inspection-received` | 공통 항목, `targetRoles`, `targetTenantId`, `params.stationId`·`hadOpenInspection` | `causeId`(점검 건 번호)와 역할·지자체 | 관할 MASTER·GENERAL 웹 알림함. `hadOpenInspection`이 false이고 `occurredAt`에서 10분 미만일 때만 조건부 팝업(`delivery.expires_at` = `occurredAt` + 10분). station에 묻지 않음(D-STN-29) |
| [EV-TNT-04 관리자 알림 요청](../tenant/Tenant_API명세서.md#ev-tnt-04) | tenant | `central.tenant.alert-requested` | 공통 항목, `targetRoles`, `targetTenantId`, `params.tenantId`·`tenantName`·`requestType`·`rejectReason` | `causeId`(`{requestId}:{알림 종류}`)와 역할·지자체 | 관리자 2종(제출은 중앙 MASTER, 수락·반려는 해당 지자체 MASTER). 웹 알림함만(D-NTF-12) |
| [EV-TNT-05 지자체 MASTER 발급 가능(공통 설계 표기 제안)](../tenant/Tenant_API명세서.md#ev-tnt-05) | tenant | `central.tenant.master-issuable` | 공통 항목, `targetRoles`(`["CENTRAL_MASTER"]`), `params.tenantId`·`tenantName`·`jobId` | `causeId`(`{tenantId}:{jobId}`)와 역할. 지자체·배포 작업마다 한 번 | 중앙 MASTER 웹 알림함만. `validUntil`은 최초 요청 뒤 24시간이고 다시 받아도 늘리지 않음. 29종 집계 밖 |
| [EV-ACC-09 기사 계정 중지의 뒤늦은 거절](../account/Account_API명세서.md#ev-acc-09) | account | `central.account.alert-requested` | 공통 항목, `targetRoles`(`["TENANT_MASTER"]`), `targetTenantId`, `params.driverId`·`rejectReason`(`ON_DUTY`·`LOADED`·`OTHER_LOCK`)·`loadCount`. `requesterId`는 쓰지 않음(5.2) | `causeId`(중지 요청 번호)와 역할·지자체. 중지 요청마다 한 번 | 그 지자체 MASTER의 웹 알림함과 조건부 팝업(안). `WEB_ROLE`로 저장하므로 ERD를 바꾸지 않음 |
| [EV-ACC-11 시민 계정 보안 변경](../account/Account_API명세서.md#ev-acc-11) | account | `central.account.account-security-changed` | 공통 항목, alertType=ACCOUNT_SECURITY, targetUserId, priority=NORMAL, params.action만 허용(SOCIAL_LINKED, SOCIAL_UNLINKED, PHONE_CHANGED, PASSWORD_RESET, ACCOUNT_RECOVERED, RECOVERY_CODE_REISSUED, PHONE_DETACHED, MIGRATION_LINKED) | 원인 번호·본인·종류·발신 서비스 | 소셜 연결·해제·전화번호 변경·비밀번호 재설정·계정 복구·복구 코드 재발급 확정 때 본인 앱 알림함과 유효 기기에 푸시. `PHONE_DETACHED`(과거 통지 재처리만 허용)와 `MIGRATION_LINKED`(이관 회원의 기존 계정 연결)는 알림함만(안, D-NTF-51). 이름·전화번호·아이디 원문은 받지 않음. 최초 요청부터 24시간 미만, 같은 원인 한 번 |

**alertType별 대상과 전달 수준**(기능명세서 0.6 발송 기준의 번호와 맞춘 것. 푸시·팝업은 알림함 저장 뒤 0.5의 조건을 채울 때만 더함)

| 발행자 | `alertType` | 기능명세서의 유형 | 대상(`target_type`) | 전달 수준 | 발행자의 `priority` · `validUntil` |
|---|---|---|---|---|---|
| rental | RETURN_DONE | 시민 01 반납 완료. `params.lockReceivedAt`은 NF-NTF-05의 시작 시각(5.2). `params.feeAmount`가 null이면 요금 미확정(API-NTF-08) | `APP` | 알림함 + 푸시 | URGENT · 보낸 뒤 1시간 |
| rental | RETURN_DENIED | 시민 02 반납 불가. `params.denyReason`에 따라 반납 방법을 안내하고 `params.isSessionDiscarded`가 참이면 예비 경로 해제도 안내한다. 초과 요금 계산 기한은 [시민 02의 공통 문구](Notification_기능명세서.md#ntf-catalog)를 쓴다. | `APP` | 알림함 + 푸시 | URGENT · 보낸 뒤 5분 |
| rental | LOCK_INCOMPLETE | 시민 03 잠금 미완료 | `APP` | 알림함 + 푸시 | URGENT · 보낸 뒤 5분 |
| rental | DUE_SOON | 시민 04 반납 예정 15분 전 | `APP` | 알림함 + 푸시 | NORMAL · 반납 예정 시각 |
| rental | OVERDUE_STARTED | 시민 05 연체 시작. `params.theftConvertAt`이 null이면 예정 시각을 표시하지 않음. `validUntil`은 그대로 적용 | `APP` | 알림함 + 푸시 | NORMAL · 도난 전환 예정 시각 |
| rental | THEFT_SOON | 시민 06 도난 전환 30분 전 | `APP` | 알림함 + 푸시 | NORMAL · 도난 전환 시각 |
| rental | THEFT_CONVERTED | 시민 07 도난 전환. `params.feeAmount`가 null이면 요금 미확정(API-NTF-08) | `APP` | 알림함 + 푸시 | NORMAL · `params.reportableUntil`과 같은 시각(실제 도난 전환 시각부터 7일, D-RNT-252) |
| rental | ADMIN_CHECKING | 시민 08 관리자 확인 중 | `APP` | 알림함만 | NORMAL · 보낸 뒤 24시간 |
| rental | TENANT_STOPPED | 시민 09 운영 중지·종료 시 반납 안내 | `APP` | 알림함 + 푸시 | BULK · 72시간(안) |
| rental | LATE_CONFIRMED | 뒤늦은 대여 확정. 자전거 번호와 대여 시작·반납 예정 시각(한국 시간)을 표시(D-NTF-55) | `APP` | 알림함 + 조건부 푸시 | URGENT · 반납 예정 시각 |
| rental | COMM_OUTAGE | 관리자 05 지자체 통신 장애 | `WEB_ROLE` | 알림함 + 팝업 | NORMAL · 보낸 뒤 24시간 |
| billing | BIL_CHARGE_CORRECTED | 시민 10 요금 정정. `causeId`는 `{rentalId}:{revision}`. 청구가 취소·감액을 반영하면 `params.beforeAmount`와 `params.afterAmount`를 안내한다. | `APP` | 알림함 + 푸시 | NORMAL · 24시간(안) |
| billing | BIL_DIFF_REFUND_COMPLETED | 시민 11 차액 환불 완료. `causeId`는 환불 사유 번호. 청구가 환불 완료를 확인해 보낸 `params.refundAmount`를 안내한다. | `APP` | 알림함만 | NORMAL · 24시간(안) |
| billing | BIL_TENANT_PAUSED | 시민 12 운영 중지 시 이용권 안내 | `APP` | 알림함 + 푸시 | BULK · 72시간(안) |
| billing | BIL_TENANT_ENDED | 시민 13 운영 종료 시 이용권 안내 | `APP` | 알림함 + 푸시 | BULK · 72시간(안) |
| billing | BIL_SUCCESSION_PASS_ISSUED | 시민 18 승계 대기 이용권 발급 | `APP` | 알림함. `params.isPeriodRunning`이 true면 푸시도 | NORMAL · 24시간(안) |
| account | ACCOUNT_SECURITY | 시민 19 계정 보안 변경 | `APP` | 알림함 + 유효 기기 푸시. `params.action`이 `PHONE_DETACHED`·`MIGRATION_LINKED`면 알림함만(안) | NORMAL · 최초 요청 후 24시간 미만 |
| billing | BIL_PAYMENT_SUCCEEDED | 확인 중이던 결제 성공(D-NTF-55) | `APP` | 알림함 + 조건부 푸시 | NORMAL · 24시간(안) |
| billing | BIL_PAYMENT_FAILED | 확인 중으로 안내한 뒤의 결제 실패·만료·생성 거절(D-NTF-55). `params.sourceType`은 결제 용도만 나타내므로 결제가 완료되지 않았다고 공통으로 안내한다. | `APP` | 알림함 + 조건부 푸시 | NORMAL · 24시간(안) |
| billing | BIL_PASS_REFUND_COMPLETED | 일반 이용권 환불 완료(D-NTF-55) | `APP` | 알림함만 | NORMAL · 24시간(안) |
| billing | BIL_PASS_REFUND_FAILED | 일반 이용권 환불 최종 거절·실패(D-NTF-55) | `APP` | 알림함 + 조건부 푸시 | NORMAL · 24시간(안) |
| billing | BIL_MANUAL_CHECK | 청구 수동 확인(배정·재배정·해제) | `WEB_OPERATOR` | 지정 계정의 알림함 + 조건부 팝업. 해제는 새 알림 없음 | NORMAL · 24시간(안) |
| billing | BIL_DIFF_REFUND_UNCONFIRMED | 차액 환불 미확정(확인 10회 초과 또는 20분 경과). 청구가 환불 시도별로 한 번 요청한다. 현재 배정된 활성 담당 계정의 배정 순서(`assignSeq`)를 쓰며 `assignAction`은 null. 해제·재배정된 이전 순서의 안내는 제외 | `WEB_OPERATOR` | 지정 계정의 알림함 + 조건부 팝업 | NORMAL · 24시간(안) |
| mileage | MIL_EARNED | 시민 16 마일리지 적립 | `APP` | 알림함만 | NORMAL · 24시간(안) |
| mileage | MIL_ALLOCATION_FAILED | 월 배정 실패(D-NTF-45) | `WEB_ROLE`(중앙 MASTER) | 알림함만 | NORMAL · 다음 달 1일 0시(안) |
| mileage | MIL_BUDGET_EXHAUSTED | 월 예산 소진(D-NTF-45) | `WEB_ROLE`(중앙 MASTER) | 알림함만 | NORMAL · 다음 달 1일 0시(안) |
| report | RPT_NEW_REPORT | 관리자 01·02 신규 신고 | `WEB_ROLE` | 알림함. 아래 팝업 조건이면 팝업도 | NORMAL · 24시간(안) |
| report | RPT_REPLY | 시민 14 새 공개 답변 / 15 공개 답변 수정 | `APP` | `NEW`는 알림함 + 푸시, `EDIT`는 알림함만 | NORMAL · 24시간(안) |
| report | RPT_THEFT_HOLD_REALERT | 도난 보류 신고 재알림(5.2 협의) | `WEB_ROLE` | 알림함 + 조건부 팝업(안). 중앙 MASTER의 집계는 알림함만 | NORMAL · 24시간(안) |
| report | RPT_REPORT_CLOSED | 신고 종료 안내(D-RPT-15) | `APP` | `params.channel`대로 | NORMAL · 24시간(안) |
| field-ops | FOP_MANUAL_REASSIGNED | 기사 01 수동 재배정(배정·해제를 각 기사에게) | `APP` | 알림함 + 푸시 | NORMAL · 30분(안) |
| field-ops | FOP_DESTINATION_CHANGED | 기사 02 이동 중 목적지 변경 | `APP` | 알림함 + 푸시 | NORMAL · 30분(안) |
| field-ops | FOP_URGENT_RECOVERY_ASSIGNED | 기사 03 긴급 회수 배정 | `APP` | 알림함 + 푸시 | URGENT · 배정 저장 + 10분 |
| field-ops | FOP_QUANTITY_CHANGED | 권장 수량 변경(D-NTF-38) | `APP` | 알림함만 | NORMAL · 30분(안) |
| field-ops | FOP_BIKE_NOT_FOUND | 관리자 06 회수 대상 자전거 미발견 | `WEB_ROLE` | 알림함만 | NORMAL · 24시간(안) |
| integration | ITG_SOURCE_CORRECTION | 원본 정정(D-NTF-47). 원인·예외 번호의 UUIDv7 형식과 `ITG_` 오류 코드 형식을 확인 | `WEB_ROLE`(지자체 MASTER) | 알림함만 | NORMAL · 24시간 |
| station | STN_BEACON_INSPECTION_RECEIVED | 비콘 점검 접수(D-NTF-47) | `WEB_ROLE` | 알림함 + 조건부 팝업 | NORMAL · 24시간 |
| tenant | TNT_ACTIVATION_SUBMITTED | 관리자 03 활성화·재개 요청 제출 | `WEB_ROLE`(중앙 MASTER) | 알림함만 | NORMAL · 24시간 미만 |
| tenant | TNT_ACTIVATION_ACCEPTED | 관리자 04 활성화·재개 요청 결과(수락) | `WEB_ROLE`(지자체 MASTER) | 알림함만 | NORMAL · 24시간 미만 |
| tenant | TNT_ACTIVATION_REJECTED | 관리자 04 활성화·재개 요청 결과(반려) | `WEB_ROLE`(지자체 MASTER) | 알림함만 | NORMAL · 24시간 미만 |
| tenant | TNT_MASTER_ISSUABLE | 지자체 MASTER 발급 가능(안) | `WEB_ROLE`(중앙 MASTER) | 알림함만 | NORMAL · 최초 요청 뒤 24시간 미만 |
| account | ACC_DRIVER_STOP_REJECTED_LATE | 기사 계정 중지의 뒤늦은 거절(안) | `WEB_ROLE`(지자체 MASTER) | 알림함 + 조건부 팝업(안) | NORMAL · 거절 확정 뒤 24시간(안) |

- 기본 29종 가운데 발행자가 있는 27종이 모두 위 표에 있다(시민 18종: account 1, rental 9, billing 5, report 2, mileage 1 / 기사 3종 / 관리자 6종: report 2, tenant 2, rental 1, field-ops 1). 나머지 2종(시민 17·기사 04 중요 운영 공지)은 notification이 스스로 만든다(`sourceService` `NOTIFICATION`, `kind` `NTF_IMPORTANT_NOTICE`, 원인은 공지 번호, `uq_send_request_notice`).
- 긴급 회수 배정의 10분은 발행자가 `validUntil`로 준 값을 쓴다. notification이 따로 계산하지 않고, 다시 받아도 늘리지 않는다.

**RPT_NEW_REPORT의 팝업 조건**(기능명세서 0.6 "관리자 01의 팝업 조건"을 payload 값으로 옮긴 것)

| `params.reportType` | `params.subType` | 팝업 대상 | 알림함만 |
|---|---|---|---|
| `USAGE_RETURN` | `UNLOCK_FAIL` | `isRidingAtReport` true | false(대여가 성립하지 않음) |
| `USAGE_RETURN` | `RETURN_ISSUE` | `isRidingAtReport` true | false(도난 전환으로 이미 끝난 대여) |
| `LOSS` | — | `isLossInUse` true | false(일반 제보) |
| `BREAKDOWN`, `INQUIRY` | — | 없음 | 항상(관리자 02) |

**F-NTF-03 알림 저장 및 전송의 최초 전달 근거**

- (연동안) PUSH는 최초 등록의 계정·세션·등록 순서·토큰 대조값과 기기 ID(UTF-8)의 SHA-256 소문자 16진수(`destination_key`)를 남긴다. POPUP은 접속 번호와 최초 세션·계정·로그인 버전을 남긴다. 최초 전달이 가능할 때만 `PENDING`과 최초 처리 가능 시각(`next_attempt_at`)을 넣는다. 재수신으로 대상을 늘리지 않는다.
- 뒤늦은 대여 확정, 확인 중으로 안내한 결제의 성공·실패·만료·생성 거절, 일반 이용권 환불 최종 거절·실패는 별도 설정 없이 최초 저장 때 동의·등록·세션·기한을 확인해 푸시 대상을 정한다. 일반 이용권 환불 완료는 알림함에만 저장한다(D-NTF-55).
- `moduta.notification.intake.enable-proposed-delivery`는 기사 중지의 뒤늦은 거절과 도난 보류 재알림의 팝업에만 적용한다. 기본값은 꺼짐이며 합의 후 켜더라도 도난 보류 중앙 집계에는 팝업을 보내지 않는다.
- ROOT는 기본 채널의 논리 키 `ROOT`로 OPS 전달만 저장한다(안). 실제 매체·수신처와 장애 전환은 7장 협의 전까지 연결하지 않는다.

### 5.4 운영 경보 요청(EV-COM-01)

F-NTF-03 알림 저장 및 전송이 ROOT 운영 채널로만 보낸다. 개인 알림함, 안 읽은 건수, 팝업, 처리 권한을 만들지 않는다. 쓰는 필드는 모두 같다: `alertType`, `target`(`ROOT`), `occurredAt`, `validUntil`, `priority`, `causeId`, `businessId`, `params`. 중복 기준은 발신 서비스·경보 종류·원인 번호·운영 채널·지자체다(`uq_send_request_ops`, D-NTF-31). 같은 원인을 묶는 일은 발행자가 한다.

| 원본 링크 | 발행 서비스 | 토픽 | `alertType` | `causeId`의 형식 | 발행자의 `priority` · `validUntil` |
|---|---|---|---|---|---|
| [Rent 4.13](../rental/Rent_API명세서.md#ev-com-01) | 지역 rental | `{tenantId}.rental.ops-alert-requested` | RNT_COMM_OUTAGE, RNT_BIKE_APPLY_DELAY, RNT_COPY_SYNC_FAILED, RNT_COPY_DIFF_LARGE, RNT_FEE_APPLY_DELAY | `{경보 종류}:{지자체 번호 또는 자전거 식별번호}:{시작 시각}` | URGENT · 24시간(안) |
| [Billing 4.3](../billing/Billing_API명세서.md#ev-com-01) | billing | `central.billing.ops-alert-requested` | BIL_CORRECTION_REJECTED, BIL_CHARGE_CONFLICT, BIL_PAYMENT_RESULT_MISMATCH, BIL_REFUND_RESULT_MISMATCH, BIL_WITHDRAWAL_CONFLICT, BIL_CHECK_OVERDUE, BIL_USAGE_MARK_STALE | 확인 건의 원인 번호, 대상 번호, `usage-stale:{기준일}`. `BIL_WITHDRAWAL_CONFLICT`는 최초 경보에 확인 건의 원인 번호, 재경보에 `{확인 건의 원인 번호}:{다시 온 EV-ACC-04의 occurredAt}` | URGENT · 24시간(안) |
| [Payment 4.4](../payment/Payment_API명세서.md#ev-com-01) | payment | `central.payment.ops-alert-requested` | PAY_PAYMENT_UNRESOLVED, PAY_REFUND_UNRESOLVED, PAY_ABNORMAL_CANCEL_UNRESOLVED, PAY_ABNORMAL_CANCELED, PAY_ABNORMAL_CANCEL_REJECTED | `{alertType}:{businessId}` | URGENT · 24시간(안) |
| [Settlement 4.1](../settlement/Settlement_API명세서.md#ev-com-01) | settlement | `central.settlement.ops-alert-requested` | SET_UNCLOSED_OVERDUE, SET_ANOMALY_ISOLATED | UUIDv7 | `SET_UNCLOSED_OVERDUE`(7일 지난 보류)는 NORMAL, `SET_ANOMALY_ISOLATED`는 URGENT · 24시간(안) |
| [Mileage 4.2](../mileage/Mileage_API명세서.md#ev-com-01) | mileage | `central.mileage.ops-alert-requested` | MIL_NO_ANNUAL_BUDGET, MIL_REFUND_RECONCILE_DELAYED, MIL_REFUND_MISMATCH, MIL_EARN_RECONCILE_EXCLUDED | `NO_ANNUAL_BUDGET:{연월}` 등 업무값 문자열 | URGENT · 24시간(안) |
| [Prediction 4.4](../prediction/Prediction_API명세서.md#ev-com-01) | 지역 prediction | `{tenantId}.prediction.ops-alert-requested` | PRD_REFRESH_STOPPED, PRD_REFRESH_RECOVERED, PRD_FIRST_REFRESH_FAILED, PRD_EXPORT_FAILED | 발행자 원인 번호 | 중단·첫 예측 실패는 URGENT, 복구·내보내기 실패는 NORMAL · 24시간(안) |
| [Bike 4.4](../bike/Bike_API명세서.md#ev-com-01) | 지역 bike | `{tenantId}.bike.ops-alert-requested` | BIK_REPAIR_DELAY, BIK_INVALID_RELEASE, BIK_UNKNOWN_BIKE, BIK_BAD_INTAKE | UUIDv7 | URGENT · 최초 요청 후 24시간 미만(확정) |
| [Integration 4.2](../integration/Integration_API명세서.md#ev-com-01) | 지역 integration | `{tenantId}.integration.ops-alert-requested` | ITG_ASSET_STALLED, ITG_RETRY_EXHAUSTED, ITG_ASSET_UNRESOLVED | UUIDv7 | URGENT · 24시간 |
| [Account 4.10](../account/Account_API명세서.md#ev-com-01) | account | `central.account.ops-alert-requested` | ACC_DRIVER_STOP_UNRESOLVED, ACC_WITHDRAWAL_UNRESOLVED, ACC_TENANT_FOLLOWUP_FAILED | 중지 요청 번호, 탈퇴 요청 번호, `{지자체 번호}:{상태 변경 번호}` | URGENT · 24시간(안) |
| [Tenant 4.6](../tenant/Tenant_API명세서.md#ev-com-01) | tenant | `central.tenant.ops-alert-requested` | TNT_UNKNOWN_TENANT_EVENT, TNT_NUMBER_SHORTAGE, TNT_COPY_ACK_MISSING, TNT_NAME_CONFLICT_REPEATED | 받은 이벤트의 `eventId`, `number-shortage`, `{tenantId}:{changeNo}`, `{tenantId}:{정정 infoChangeNo}` | URGENT · 24시간(안) |
| [Policy 4.5](../policy/Policy_API명세서.md#ev-com-01) | policy | `central.policy.ops-alert-requested` | POL_NOTICE_UNCONFIRMED, POL_TERMINATION_STALLED, POL_RECOVERY_IMPOSSIBLE | 공지 요청의 변경 번호(`change_id`), `termination:{지자체 번호}:{현재 적용 번호}`, `recovery:{지자체 번호}:{현재 적용 번호}` | URGENT · 24시간(안) |

- 경보 종류는 11개 문서에 총 44종이다. notification은 발행자별 종류와 필수값을 확인하고 `alertType`, `businessId`, 허용된 `params` 항목만 운영 경보에 남긴다. 개인정보는 발행자가 넣지 않는다.
- `BIL_CHECK_OVERDUE`는 미결 결제·환불 확인 10회 초과 또는 20분 경과 시 청구가 담당자 배정과 관계없이 대상 번호별로 한 번 요청한다. 20분이 지나면 `params.checkCount`가 10 이하일 수도 있다. notification은 횟수로 경보를 거르지 않으며, 담당자 안내는 별도의 [EV-BIL-03](../billing/Billing_API명세서.md#ev-bil-03)으로만 처리한다.
- `BIL_WITHDRAWAL_CONFLICT` 재경보의 `causeId`에 붙는 시각은 담당자가 다시 보낸 [EV-ACC-04 탈퇴 확정](../account/Account_API명세서.md#ev-acc-04) 봉투의 `occurredAt`이다. notification은 billing이 보낸 `causeId` 전체로 중복을 판단한다. 같은 탈퇴 요청이라도 최초 경보와 재경보는 따로 저장하고, 같은 재경보를 다시 받으면 한 번만 저장한다.
- account의 경보 종류별 지자체 번호는 [Account 4.10](../account/Account_API명세서.md#ev-com-01)을 따른다. [5.2의 대응 표](#52-발행자마다-다른-필드와-값의-대응)에 따라 기사 중지 미확정과 지자체 후속 처리 실패 경보는 지자체별로, 시민 탈퇴 미확정 경보는 지자체 구분 없이 중복을 판단한다.
- Bike 4종은 `validUntil`을 `expires_at`에 그대로 기록한다. 최초 요청 시각은 `validUntil`에서 24시간을 뺀 값이다. 경보 조건 발생 시각인 `occurredAt`과 수신 시각을 기산점으로 쓰지 않는다. 모든 채널에서 발송 직전 `현재 시각 < validUntil`을 확인하며 재전송은 기한을 연장하지 않는다.
- `TNT_NAME_CONFLICT_REPEATED`는 tenant가 정정본 반영 뒤 재발한 경우에만 요청한다. 이전 번호의 지연·중복은 발행 대상에서 제외하고 같은 지자체·정정 번호 경보는 한 번만 처리한다.
- 기본 운영 채널 장애로 전달되지 않은 것이 확인되면 `priority`가 `URGENT`인 것만 보조 채널로 보낸다(안, D-NTF-44). prediction의 복구·자료 내보내기 실패 경보와 settlement의 7일 지난 보류 경보(`SET_UNCLOSED_OVERDUE`)만 `NORMAL`로 오고 나머지는 `URGENT`라서 그 셋을 뺀 경보가 보조 채널 대상이다(7장).
- field-ops, report, station, simulator, statistics, gateway는 EV-COM-01을 보내지 않는다(추출 결과).
- `POL_NOTICE_UNCONFIRMED`는 notification의 EV-NTF-01 회신이 5분(안) 동안 없을 때 policy가 낸다. notification이 보류 중인 요청(F-NTF-06 E1)이 이 경보로 드러난다.

### 5.5 계정·정책·공지 대상 이벤트

| 이벤트·원본 링크 | 발행 서비스 | 토픽 | 사용하는 필드 | 중복·순서 판정 | 처리 기능·누락 복구 |
|---|---|---|---|---|---|
| [EV-ACC-02 세션 종료](../account/Account_API명세서.md#ev-acc-02) | account | `central.account.session-ended` | `accountId`, `sessionId`, `endedAt`. `roleCode`는 시민·기사 범위 확인에만 사용. 기사의 봉투에는 소속 번호가 올 수 있음 | `session_block`의 PK(계정·세션). 순서 없음 | F-NTF-04 계정 이벤트에 따른 푸시 등록 정리. 그 계정·세션의 등록만 해제하고 `session_block`에 남겨 늦은 등록을 막음. 통지가 늦으면 그 사이 푸시가 한 번 갈 수 있음(D-NTF-35). 자연 만료에는 오지 않으므로 절대 만료 시각으로 판단 |
| [EV-ACC-04 탈퇴 확정](../account/Account_API명세서.md#ev-acc-04) | account | `central.account.withdrawal-confirmed`(지역용 `...-region` 토픽은 받지 않음) | `userId`, `withdrawalRequestId`, `confirmedAt` | `account_block`의 PK(계정 = `userId`). 같은 값의 재전송은 같은 결과 | F-NTF-04 계정 이벤트에 따른 푸시 등록 정리. 그 계정의 모든 등록을 삭제하고 이후 발송에서 뺌. 세션 정보가 없어도 처리 |
| [EV-ACC-08 청구 운영 담당자 계정 상태 변경](../account/Account_API명세서.md#ev-acc-08) | account | `central.account.billing-operator-status-changed` | `accountId`, `status`(`ACTIVE`·`STOPPED`), `stateVersion`. `changedAt`은 기록에만 | `billing_operator.state_version`. 계정마다 더 큰 `stateVersion`만 반영. 같은 버전에 다른 `status`가 오면 `is_conflicted`로 두고 팝업을 막음 | F-NTF-03 알림 저장 및 전송 1단계. 개인 알림을 만들지 않음. `STOPPED`이거나 더 큰 버전이면 이전 버전의 남은 팝업을 끝냄. 재개가 먼저 와도 이전 배정을 되살리지 않음. billing이 하루 한 번 대조해 해제한 배정은 EV-BIL-03으로 받는다. 해제로 계정 상태를 추정하지 않는다. notification은 API-ACC-64를 부르지 않음 |
| [EV-POL-04 공지 요청](../policy/Policy_API명세서.md#ev-pol-04) | policy | `central.policy.notice-requested` | `reservationId`, `versionId`, `changeNo`, `noticeAction`, `documentType`, `tenantId`, `tenantName`, `previousVersionId`, `effectiveAt`, `changeKind`, `summary`, `documentRef`, `removeReason` | `policy_receipt`의 PK(`reservationId`·`versionId`·`changeNo`·`noticeAction`)와 `uq_policy_receipt_step`. 예약마다 더 큰 `changeNo`만 반영. 과거 요청은 `IGNORED` | F-NTF-06 약관·정책 변경 공지 자동 게시·내림. 끝나면 EV-NTF-01로 회신. 회신이 없으면 policy가 같은 업무 키에 새 `eventId`로 다시 보냄 |
| 중요 공지 대상 묶음(EV-NTF-02의 회신. 번호 미정, 안) | 대상을 가진 서비스(rental, billing 등) | (미정) | 공지 번호, 제공 범위 키, 묶음 번호, 전체 묶음 수, 대상 계정 번호 목록, 0명 회신 여부 | `audience_batch`의 PK(공지·제공 서비스·범위·묶음 번호)와 `payload_hash`. 계정은 `audience_member`의 PK(공지·계정)로 한 번만 | F-NTF-05 공지 게시·열람·삭제 P1. 확인한 묶음부터 F-NTF-03으로 보냄. 빠진 묶음은 EV-NTF-02 `RECOVERY`로 다시 요청 |

**중요 공지 대상 묶음 수신 시험안** · F-NTF-05 공지 게시·열람·삭제 P1, F-NTF-03 알림 저장 및 전송. 제공자 계약과 운영 구독은 미정이다. 아래 번호는 합성 시험용 제안이며 [Rental 7장](../rental/Rent_API명세서.md)·[Billing 7장](../billing/Billing_API명세서.md)과 Account에서 각각 확정해야 한다. 작업을 지정할 수 없는 게시 요청에는 FieldOps를 포함하지 않는다.

- `local` 또는 `test` 프로필과 `moduta.notification.audience.synthetic-enabled=true`를 함께 쓰는 격리 환경에서만 회신 구독과 복구를 켠다. Rental은 `moduta.tenants`로 지역 토픽을 지정한다. 실제 연동 전에는 제공자별 발행 권한과 대상 보관·재현 기간도 맞춘다. 이때 일회성 복구 점검의 설정은 `config`에 두고, 예약 시각 결정과 호출은 `infra/scheduler`로, 대상 판정과 저장은 `application`으로 나누는 안을 검토한다([디렉터리 설계 4.5](../백엔드_디렉터리_설계.md#45-주기-작업)).
- 제안 번호와 토픽은 `EV-RNT-14` / `{지자체 번호}.rental.notice-audience-replied`, `EV-BIL-04` / `central.billing.notice-audience-replied`, `EV-ACC-15` / `central.account.notice-audience-replied`다. 키는 `noticeId`, 판은 1이다. 봉투와 본문의 `tenantId`(전국은 명시적 null), `sourceService`, `noticeId`, `postedAt`, `scopeKey`, `role`을 4.2의 요청과 대조한다. 지역 토픽의 번호도 같아야 한다.
- 게시 당시 대상은 제공자가 판정한다. 과거 이용자·게시 후 가입자를 제외하고 시작 전 이용권 포함 여부는 #796에서 정한다. `accountIds`는 계정 UUIDv7 배열이다. 한 트랜잭션의 처리량과 복구 요청 크기를 제한하려고 묶음당 1~500명, 전체 `batchTotal`은 1~10,000, `batchNo`는 1부터 전체 수까지로 제안한다. `empty`는 필수다. 일반 묶음은 `empty=false`, 0명만 `empty=true`, 두 수 모두 0, 빈 배열로 답한다.
- 계정 목록은 순서와 중복을 빼고 비교한다. 같은 번호의 대상 또는 전체 수가 달라지면 최초 기록을 유지하고 충돌 회신을 실패 처리한다. 확인한 계정부터 공지별로 한 번만 저장한다. 같은 계정이 여러 지역에 속하면 첫 회신의 지역을 남긴다.
- 순서가 뒤바뀐 정상 회신을 기다리기 위해 중요 공지 게시 또는 새 묶음(전체 묶음 수가 2 이상) 저장을 커밋하면 점검을 예약한다(안). 재기동 때도 아래 후보에 같은 대기를 적용한다. 1분과 발송 기한까지 남은 시간의 절반 중 짧은 시간 뒤 한 번 점검하며, 같은 pod에서 이미 대기 중인 공지는 추가로 예약하지 않는다.
- 재기동 때는 게시 중이고 발송 기한이 남은 중요 공지 중 한 범위라도 무응답(`batch_total`이 NULL)이거나 받은 묶음 수가 전체보다 적은 공지를 찾는다. 모든 범위가 수신 완료 또는 0명 회신이면 제외한다. 전국 Rental만 미완료여도 조회 후보에 들지만 이 범위는 4.2에 따라 요청을 보류한다.
- 점검할 때는 공지를 먼저 잠그고 게시 상태와 발송 기한을 다시 확인한다. 요청 가능한 범위별로 무응답이면 `CHECK`, 일부 수신이면 빠진 번호만 `RECOVERY`로 요청한다. 완료한 제공처에는 다시 요청하지 않는다. 같은 공지·제공처·범위·요청 종류·누락 번호 목록이 아웃박스에 있으면 다시 넣지 않는다.
- DB 오류로 복구 요청을 저장하지 못하면 1초·5초·30초 뒤 차례로 다시 점검한다. 제공자는 게시 당시 명단으로 답한다. 제공자 응답 지연과 재요청 횟수는 협의가 필요하다.

**EV-POL-04의 필드를 두는 곳**

| EV-POL-04의 필드 | notification의 컬럼 | 처리 |
|---|---|---|
| `reservationId`, `versionId`, `changeNo` | `policy_receipt`의 PK, `notice.reservation_id`·`version_id`·`change_no` | 그대로 |
| `noticeAction` | `policy_receipt.action` | 값이 같음(`PUBLISH`·`REPLACE`·`REMOVE`) |
| `documentType` | `notice.notice_type` | `TERMS` → `TERMS`, `LOCAL` → `POLICY` |
| `tenantId` | `policy_receipt.tenant_id`, `notice.tenant_id` | 약관이면 null |
| `tenantName`, `summary`, `changeKind` | `notice.title`, `notice.body` | 제목과 본문은 notification이 이 값으로 만듦. `tenantName`이 null이면 이름 없이 만듦. `changeKind` `ADVERSE`는 본문에 불리한 변경임을 적음(안) |
| `effectiveAt`, `documentRef` | `notice.effective_at`, `notice.document_ref` | 그대로. `documentRef`는 API-POL-02의 경로이고 API-NTF-12가 그대로 돌려줌 |
| `previousVersionId` | 컬럼 없음 | 기록용으로만 씀. `REPLACE`는 이 값과 관계없이 같은 `reservationId`에서 더 작은 `changeNo`로 게시 중인 글(`uq_notice_active`)을 내리고 새 글을 게시함. 교체가 두 번 이어질 때 뒤의 요청이 먼저 오면 게시 중인 글은 이 값보다 앞선 버전이고, 늦게 온 앞의 요청은 `IGNORED`로 끝나므로 값이 다르다고 보류하면 새 글이 올라가지 않음(D-NTF-52) |
| `removeReason` | 컬럼 없음 | `REMOVE`에서만 확인하고 저장하지 않음. 생략·null·`CANCELLED`는 약관과 지역 정책 모두 허용하고 `TENANT_ENDED`는 지역 정책만 허용함 |

**EV-POL-04 수신과 재요청** ([Policy API 4.4 공지 요청](../policy/Policy_API명세서.md#ev-pol-04))

- 원본과 notification의 재시도 토픽만 받는다. 메시지 키는 약관이면 `TERMS`, 지역 정책이면 봉투·본문과 같은 지자체 번호다. 업무 키나 관할을 식별할 수 없거나 `REMOVE`에 미정의 사유 또는 약관의 `TENANT_ENDED`가 오면 형식 오류다. 기존 글과 처리 기록을 유지하고 회신 없이 바로 실패 토픽(`central.policy.notice-requested.notification-central.dlt`)으로 보낸다(공통 규격 4.3). 새 내림 사유는 policy와 의미를 확인하고 notification이 지원한 뒤 발행한다.
- 같은 예약의 관할이 바뀌거나 같은 변경 순서에 버전·작업이 다르면 기존 글과 기록을 덮지 않고 회신을 보류한다. 예약별로 보류 중인 변경까지 포함해 순서를 비교한다. 이미 완료한 요청은 최초 결과를 다시 회신하고 처음 보는 과거 요청은 `IGNORED`로 회신한다(4.1).
- 최신 `PUBLISH`·`REPLACE`에는 읽을 수 있는 시행 시각(`effectiveAt`), `GENERAL` 또는 `ADVERSE`인 `changeKind`, 공백이 아닌 `summary`와 해당 버전의 `documentRef`가 필요하다. 원문 경로는 요청의 `versionId`를 넣은 `/policy/documents/{versionId}`와 정확히 일치해야 한다. 경로가 다르거나 필수 정보가 부족하면 기존 글을 유지하고 `policy_receipt`에 `PENDING`으로 남긴다. 회신과 실패 토픽 전송은 하지 않는다(F-NTF-06 E1).
- 보류할 때는 예약 번호·변경 순서·사유만 경고에 남긴다. 보류된 요청은 Kafka에서 재시도하지 않는다. policy가 게시 정보를 보완해 같은 업무 키(`reservationId`·`versionId`·`changeNo`·`noticeAction`)와 새 `eventId`로 다시 보내면 순서를 재확인한다. 여전히 최신이면 한 번만 반영하고 더 큰 순서가 있으면 `IGNORED`로 마쳐 EV-NTF-01로 회신한다. 같은 `eventId`는 중복 처리하지 않는다.
- 교체 중 게시에 실패하면 이전 글 내림도 되돌린다. 완료 결과와 회신 아웃박스는 함께 저장하고, 회신 저장에 실패하면 거래 전체를 되돌린다.
- tenant의 EV-TNT-01·02·03은 수신 서비스에 notification이 없어 받지 않는다. 공지 제목의 지자체 이름은 EV-POL-04의 `tenantName`으로 받는다.
- 운영 중지·종료는 실제 적용 후 EV-RNT-07·EV-BIL-03으로 안내한다. 지역 APP(RENTAL·REPORT·FIELD_OPS)은 관할이 필수이며 중복 키에 포함한다. 중앙 APP은 지자체 표기와 무관하게 전역에서 대조한다. causeId는 원문 그대로 저장한다.

### 5.6 이벤트 처리의 예외

HTTP 응답이 없는 기능의 예외는 오류 코드가 아니라 저장 상태와 전달 기록으로 남는다. `reason`은 `delivery_attempt.reason`에 남기는 값이다(안).

| 예외 흐름 | 결과 |
|---|---|
| F-NTF-03 알림 저장 및 전송 E1(필요한 정보 없음) | 수신자를 추정하지 않음. 해석할 수 없는 요청은 공통 규격 4.3에 따라 바로 실패 토픽으로 보냄. 청구 배정 정보의 일부 누락은 5.3대로 보류하고 배정·상태보다 앞서 도착한 차액 환불 안내는 재시도함. 청구 상태 변경과 해제에는 수신자·기한을 요구하지 않음 |
| F-NTF-03 알림 저장 및 전송 E2(알림함 저장 실패) | 그 대상의 `delivery`를 만들지 않음. 이벤트를 다시 처리할 때 중복과 기한을 다시 확인 |
| F-NTF-03 알림 저장 및 전송 E3(일시 실패·결과 불명) | 미전달이 확인된 것만 `TEMP_FAILED`와 `next_attempt_at`. 결과 불명은 `UNKNOWN`으로 끝내고 다시 보내지 않음. 웹 접속이 끊기거나 팝업을 끄면 `SKIPPED`(`CONNECTION_CLOSED`, `POPUP_OFF`) |
| F-NTF-03 알림 저장 및 전송(푸시 제공사 거부) | `PERM_FAILED`로 끝내고 등록은 유지함. 공통 인증 실패는 `PROVIDER_AUTH_FAILED`, 플랫폼 인증 실패는 `THIRD_PARTY_AUTH_ERROR`, 그 밖의 일반 거부는 `PROVIDER_REJECTED`. 기기 토큰 영구 무효는 E4로 처리 |
| F-NTF-03 알림 저장 및 전송 E4(토큰 영구 무효) | `PERM_FAILED`(`TOKEN_INVALID`). 발송 때의 계정·세션·기기·토큰과 같은 현재 등록만 해제(`delivery.token_key`, `registration_revision` 비교) |
| F-NTF-03 알림 저장 및 전송 E5(유효 시각 도달·공지 게시 종료) | 저장 전이면 저장하지 않음. 저장 뒤면 남은 전달을 `SKIPPED`(`EXPIRED`, `NOTICE_REMOVED`). 저장한 알림은 14일까지 둠 |
| F-NTF-03 알림 저장 및 전송 E6(등록 정보 누락·만료·종료·교체) | 알림함은 두고 그 기기의 푸시만 `SKIPPED`(`SESSION_INFO_MISSING`, `SESSION_EXPIRED`, `SESSION_ENDED`, `REGISTRATION_REPLACED`, `WITHDRAWN`). 나중에 등록을 고쳐도 이전 푸시를 보내지 않음 |
| 그 밖의 생략 | 수신 선택 꺼짐 `CHOICE_OFF`, OS 권한 차단 `OS_PERMISSION_DENIED`, 등록 없음 `NOT_REGISTERED`, 웹 미접속 `NOT_CONNECTED`, 청구 버전 불일치 `VERSION_MISMATCH`, 배정 변경 `ASSIGNMENT_CHANGED`, 팝업 수신 범위 불일치 `SCOPE_MISMATCH`, 중요 공지 팝업 제외 `IMPORTANT_NOTICE` |
| F-NTF-04 계정 이벤트에 따른 푸시 등록 정리 E1(계정 또는 종료된 세션을 알 수 없음) | 해제하지 않고 해석할 수 없는 요청은 바로 실패 토픽으로 보냄. 탈퇴 확정은 세션 정보 없이 처리 |
| F-NTF-04 계정 이벤트에 따른 푸시 등록 정리 E2(해제 일시 실패) | 차단 표식(`session_block`·`account_block`)은 이미 커밋돼 있어 그 세션·계정의 새 발송과 재시도를 시작하지 않음. 등록 삭제만 이벤트를 다시 처리해 같은 범위에 다시 함(D-NTF-53) |
| F-NTF-06 약관·정책 변경 공지 자동 게시·내림 E1(정보 부족·순서 불명·게시 실패) | 기존 글을 유지하고 회신하지 않음. 형식 오류는 바로 실패 토픽으로 보내고, 관할이나 같은 순서의 버전·작업이 충돌하면 기존 처리 기록을 유지함. 최신 게시 정보 부족이나 게시·내림 실패는 `policy_receipt`에 `PENDING`으로 남기고 policy의 재요청 때 남은 작업만 함(5.5) |
| F-NTF-06 약관·정책 변경 공지 자동 게시·내림 E2(처리 완료·과거 요청) | 기존 결과를 두고 EV-NTF-01만 다시 보냄. 취소됐거나 운영자가 삭제한 글은 다시 올리지 않음 |

## 6. 오류 코드 전체

| 코드 | HTTP | 시민·호출자 안내 | API·예외 | 재시도 |
|---|---|---|---|---|
| NTF_INVALID_REQUEST | 400 | 요청 값을 확인해 주세요. | API-NTF-01·02·03·05·06·08·11·12·13·14, API-NTF-09(지자체 관리자 소속 누락) | 값 수정 뒤 |
| NTF_NOTICE_SCOPE_REQUIRED | 400 | 중요 공지는 영향받는 지역·역할·대상을 지정해야 합니다. | API-NTF-13 · F-NTF-05 E2 | 범위 지정 뒤 |
| NTF_ROLE_NOT_ALLOWED | 403 | 이 기능을 쓸 수 없는 계정입니다. | API-NTF-06(지자체 필터), API-NTF-06~08(지자체 관리자 소속 누락), API-NTF-13·14 · R-NTF-01 | 안 함 |
| NTF_ACCOUNT_STATUS_VERSION_REQUIRED | 403 | 다시 로그인해 주세요. | API-NTF-04~10 · 0.6 청구 담당자 웹 | 다시 로그인 뒤 |
| NTF_NOTIFICATION_NOT_FOUND | 404 | 확인할 수 없는 알림입니다. | API-NTF-08 · F-NTF-02 E1 | 안 함 |
| NTF_NOTIFICATION_EXPIRED | 404 | 조회 기간이 지난 알림입니다. 처리할 업무는 해당 메뉴에서 확인해 주세요. | API-NTF-08 · F-NTF-02 E1 | 안 함 |
| NTF_CONNECTION_NOT_FOUND | 404 | (오류는 표시하지 않고 웹이 새 접속을 등록. 숨긴 탭 복귀 시 알림함 확인 안내는 2.10의 제안) | API-NTF-10 · F-NTF-03 E3 | API-NTF-09 뒤 |
| NTF_NOTICE_NOT_FOUND | 404 | 볼 수 없는 공지입니다. | API-NTF-12·14 · F-NTF-05 E3 | 안 함 |
| NTF_NOTICE_REMOVED | 404 | 게시가 종료된 공지입니다. | API-NTF-12 · F-NTF-05 E1 | 안 함 |
| NTF_NOTICE_NOT_DELETABLE | 409 | 약관·정책 공지는 여기서 내릴 수 없습니다. | API-NTF-14 · F-NTF-05 | 안 함 |
| NTF_SESSION_ENDED | 409 | 다시 로그인해 주세요. | API-NTF-02·03 · F-NTF-01 E2 | 다시 로그인 뒤 |
| NTF_IDEMPOTENCY_KEY_CONFLICT | 409 | 이전 요청과 내용이 다릅니다. | API-NTF-13 | 기존 내용 확인 |

- 로그인 필요·세션 만료(401), 제한 세션·API-NTF-01~10의 허용 역할 위반(403), 경로에 없는 요청, 본문 크기 초과는 Gateway가 `GWY_...` 코드로 답한다(Gateway API 명세서 6장). F-NTF-05 E3의 "로그인 전·세션 만료 뒤"와 F-NTF-02 A1·A3의 "일반 세션이 아님"이 여기에 해당한다.
- 예외 흐름 19개의 대응: F-NTF-01 E1~E4는 API-NTF-03의 응답 값(E2는 `NTF_SESSION_ENDED`도), F-NTF-02 E1은 오류 코드 둘, E2는 `linkStatus`와 상대 서비스의 응답, F-NTF-05 E1~E3은 오류 코드 셋과 Gateway의 401, F-NTF-03 E1~E6·F-NTF-04 E1~E2·F-NTF-06 E1~E2는 5.6이다.

## 7. 미정
이 절의 외부 협의 항목은 제안이다. 이미 확정한 경로·이벤트 번호와 내부 처리 기준은 유지하고, 상대 서비스의 변경이나 운영 승인이 필요한 범위만 협의한다.

**F-NTF-03 알림 저장 및 전송 · 앱 푸시 연동(안)**

- 최초 수신 가능 기기마다 PUSH 한 건을 PENDING으로 두고 최초 처리 가능 시각을 지정한다. 기기 ID(UTF-8)의 SHA-256 소문자 64자리와 당시 계정·세션·등록 버전·토큰 대조값, 업무 기한을 사용한다. 재처리 때 대상을 다시 만들지 않는다.
- 선점할 때 전달과 시도에 UNKNOWN을 먼저 커밋한다. FCM HTTP v1 호출 직전에도 게시 상태와 기한, 차단 표식과 등록을 다시 확인한다. 호출 뒤 결과 저장에 실패하면 같은 시도의 결과 저장만 한 번 더 한다. 복구하지 못하면 UNKNOWN으로 남겨 중복 발송을 막는다.
- 제공사 보관 기한(안, 앱·인프라와 확인)은 발송 요청과 개별 전달의 `expires_at`, 중요 공지의 `sendValidUntil`, 세션의 `absolute_expires_at` 중 가장 이른 시각이다. 최초 전송과 재시도 모두 같은 기한을 쓰며, 호출 직전 DB 시각이 기한에 닿으면 요청하지 않는다(D-NTF-36).
  - [Android](https://firebase.google.com/docs/cloud-messaging/customize-messages/setting-message-lifespan)의 `message.android.ttl`은 남은 시간을 초 단위로 내림한 문자열(예: `"299s"`, 최대 `"2419200s"`)이다. [APNs](https://developer.apple.com/documentation/usernotifications/sending-notification-requests-to-apns)의 `message.apns.headers.apns-expiration`은 종료 시각을 UTC 기준 Unix 초로 내림한 문자열이다. 남은 시간이 0초 초과 1초 미만이면 각각 `"0s"`와 `"0"`으로 즉시 전달만 요청한다.
  - 오프라인 기기에 보낼 푸시의 보관 시간을 줄여도 제공사 접수까지의 지연이나 단말 처리로 기한 뒤에 표시될 수 있다. 푸시 만료와 관계없이 기존 알림은 최초 저장부터 14일 미만 동안 조회할 수 있고 읽음 상태도 유지한다.
- 신규와 재시도 모두 시각이 도래한 전달을 긴급(URGENT)·보통(NORMAL)·대량(BULK) 순으로 고른다. 같은 우선순위에서는 다음 시도 시각, 전달 번호 오름차순으로 한 회차에 최대 32건을 고른다.
- 요청 전 연결 수립 실패(`ConnectException`·`HttpConnectTimeoutException`)와 [FCM이 명시적으로 거부한 할당량 초과(429)·서비스 불가(503)](https://firebase.google.com/docs/cloud-messaging/error-codes)만 최초 포함 최대 3회, 1분·2분 이상 간격으로 시도한다. 동시 재요청을 줄이기 위해 0~10초를 분산해 더하고 Retry-After가 더 길면 따른다. 다음 시각이 업무·공지·세션 기한에 닿거나 횟수를 소진하면 예약하지 않는다. 접수 여부가 모호한 500·응답 시간 초과·응답 파손은 UNKNOWN이다. 404 중 FCM의 UNREGISTERED만 등록을 해제한다.
- [401로 거부된 전달](https://firebase.google.com/docs/cloud-messaging/scale-fcm#handling_retries)은 `PERM_FAILED`로 끝낸다. 자동 재전송하거나 등록을 해제하지 않는다. 시도 사유에는 고정 코드만 쓰고 인증 값과 응답 원문은 로그에도 남기지 않는다.
  - 공통 인증 실패(`PROVIDER_AUTH_FAILED`)면 해당 실행에서 다음 기기를 선점하지 않는다. Pod마다 첫 공통 인증 실패 때 이 코드만 경고로 남기고, 제공사 접수(`ACCEPTED`)를 확인할 때까지 같은 경고를 반복하지 않는다. 401 본문이 깨졌거나 HTTP 상태와 맞지 않으면 해당 건은 `UNKNOWN`으로 남기고 같은 회차를 멈춘다.
  - FCM 오류 상세(`google.firebase.fcm.v1.FcmError`)에 [`THIRD_PARTY_AUTH_ERROR`](https://firebase.google.com/docs/cloud-messaging/error-codes)가 명시되면 같은 코드를 남기고 다음 기기를 처리한다. APNs·웹 푸시 인증 오류로 공통 인증 실패를 판정하지 않는다.
  - 미선점 건은 시도 순번과 다음 시각을 유지한다. 다음 실행은 선점 전에 인증 파일을 다시 읽고 원래 기한과 현재 차단·등록 상태를 다시 검사한다.
  - 인증 값이 그대로이고 발송할 건이 계속 있으면 매 회차 한 건씩 영구 실패할 수 있다. 응답과 처리가 빠르고 매번 잠금을 얻으면 실행 종료 후 1초 간격이므로 Pod 하나에서 최대 초당 약 1건, 교체가 10분 늦으면 수백 건이다. 긴급 건부터 고르므로 반납 완료·반납 불가 안내가 먼저 영향을 받는다. 잠금이 풀려 두 Pod의 실행이 겹치면 서로 다른 건을 한 건씩 거부받을 수 있다. 한 Pod가 멈춰도 다른 Pod의 선점은 막지 못한다.
- 잠금 화면 노출을 줄이기 위해 공통 안내와 알림함의 `notificationId`만 보낸다. 본문은 앱에서 본인 권한으로 연다. 운영 전 앱과 문구·이동 방식을, 인프라와 프로젝트·자격 증명 교체·발송량·재시도 기준을 확인한다. `moduta.notification.push.enabled` 기본값은 false다. 켜려면 같은 접두사의 `project-id`, `access-token-file`(외부에서 갱신하는 단기 OAuth 2.0 토큰 파일 경로), 기존 등록용 암호화·검색 키가 필요하다. 파일은 매 발송 준비 때 다시 읽는다.


| 질문 | 영향받는 API·이벤트 | 협의 대상 | 확정 시점 |
|---|---|---|---|
| [제안] 공통 인증 실패 시 각 Pod가 같은 자격으로 새로 선점하지 않도록 하고 두 Pod가 프로젝트별 실패 버전을 공유할지 정한다. 교체 확인, 같은 값으로 복구된 경우와 Pod 재시작 때의 재개 기준을 함께 정한다. 이미 시작한 전송은 결과만 기록한다 | F-NTF-03 알림 저장 및 전송 · 앱 푸시 | 인프라 | 운영 발송 전 |
| [협의 제안] 첫 로그인 전 계정 파기 등으로 개인 안내를 볼 수 없을 때 기존 기관 공고를 기본으로 하고 로그인 뒤 일반 공지로 기관명·종료 안내·문의처만 보완할지. 익명 열람은 제공하지 않는다 | API-NTF-11·12 | 기존 기관·account·integration | 종료 안내 전 |
| 지자체 MASTER나 ROOT까지 일반·중요 공지 작성 권한을 확대할지 검토한다. 현재 RT-GWY-81은 중앙 MASTER만 허용 | API-NTF-13·14 | 기획·운영 | 권한 확대 검토 시 |
| [제안] 5초 조회·30초 무응답 종료를 부하 시험으로 검토한다. 실제 브라우저에서 탭을 5분 이상 숨기고 통신 장애 알림을 발생시켜 마지막 유효 조회 시각, 복귀 시 갱신 또는 404 후 재등록, 알림함 안내를 확인한 뒤 정한다 | API-NTF-09·10 | 프론트 | 웹 구현 전 |
| 앱에서 계정 전환 시에도 `revision`을 유지하는 방법과 `deviceId`의 형식 | API-NTF-01~03 | 한일, 앱 | 앱 구현 전 |
| account 운영 담당자를 제외한 여덟 역할의 열람 범위와 지역 필터, 발송 범위의 '영향받는 서비스'를 `sources`로 받는 형식 | API-NTF-11~13 | 한일, 기획·운영 | 공지 화면 설계 전 |
| 미정의 쿼리를 무시할지, `tenantId`를 유지하면서 `tenantIds`를 항상 주고 앱·웹의 지역 표시를 배열 기준으로 전환할지(2.11·2.12 안) | API-NTF-11·12 | 한일, 앱·웹, 기획·운영 | 공지 화면 설계 전 |
| 알림을 열 때의 연결 화면. 화면 경로를 주지 않고 발신 서비스·종류·업무 번호만 줌. 종류별 화면은 앱·웹이 정함(기능명세서 5.2 업무별 연결 화면) | API-NTF-06·08 | 앱·웹, 각 업무 담당 | 화면 설계 때 |
| [제안] 4.2의 제공 서비스별 대상 범위와 5.5의 묶음 회신 번호·항목·누락 복구를 정한다 | EV-NTF-02 | Rental·Billing·FieldOps·Account | 중요 공지 구현 전 |
| [제안] 불리한 변경은 요약 앞에 표시해 구별한다. 장기 미회신 적체를 줄이기 위해 수신·회신 경로를 먼저 확인한 뒤 재요청을 가동한다. 경보 기준(#237)과 재요청 간격·배포 순서(#256)는 별도 협의한다 | EV-POL-04·EV-NTF-01 | Policy·기획·운영·인프라 | 운영 적용 전 |
| 발송 유효 시각의 값. 운영 중지·종료 안내는 rental·billing 모두 72시간(안), 그 밖의 24시간(안)에서 도난 전환(`THEFT_CONVERTED`)은 제외, field-ops 30분(안), mileage 예산 알림의 다음 달 1일(안) | EV-RNT-07, EV-BIL-03, EV-MIL-02, EV-RPT-01~04, EV-FOP-03 | 기획·운영, 각 발행 담당 | 발송 시험 전 |
| 팝업 전달 협의 대상인 도난 보류 재알림과 EV-ACC-09 기사 계정 중지의 뒤늦은 거절 | 5.3 | 한일, 각 발행 담당 | 기능명세서 5.2 확정 때 |
| [제안] Bike 포함 긴급 운영 경보의 보조 채널 전환(D-NTF-44). prediction 복구·자료 내보내기 실패와 settlement의 7일 지난 보류만 `NORMAL`이고 나머지는 `URGENT`라 대부분의 경보에 걸림. ROOT 기본·보조 채널의 매체와 수신처 | EV-COM-01 | 한일, 운영·인프라, 각 발행 담당 | 장애 시험 전 |
| 만료 정리의 주기와 보존 기간(ERD 6장) | 1.1 | 한일, 개인정보 검토 | 운영 전 |
