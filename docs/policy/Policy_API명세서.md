# 정책(policy) 서비스 API 명세서

> **약관·지자체 운영 정책·이용권 상품의 열람과 예약 관리, 가입 동의 기록, 운영 정책 사본 배포와 대조**
>
> 외부 API 17개 · 내부 API 5개(초안 전송 제안 포함) · 보내는 이벤트 5개 · 받는 이벤트 6개 · 오류 코드 30개

- 담당 · 한일 / 중앙 `central_policy` · 작성일 2026-12-19 · 초안
- 기준 · [Policy 기능명세서](Policy_기능명세서.md) 0.2·0.5·0.6과 기능 카드 / 커밋 `837c59e` 및 12/23 가입 동의 절차 변경(D-POL-02), 12/24 월별 운영시간·휴무(D-POL-12) / [Policy ERD](Policy_ERD.md) · [SQL](Policy_ERD.sql)
- 적용 · [공통 API·DB 규격](../공통_API·DB규격.md) 1~6장·8장, [공통 설계](../공통_설계문서.md) 6~8장·10장
- 경로 · Gateway가 외부 요청에서 `/api`를 뗀 뒤의 서비스 경로다. policy는 중앙 서비스라 Gateway가 지역을 고르지 않는다. 대상 지자체는 쿼리·경로·본문이나 관리자 소속(`X-User-Tenant-ID`)으로 정한다.
- 표기 · (안)은 기능명세서의 (안)·제안을 옮긴 값이거나 이 문서의 제안, (확인 필요)는 다른 서비스나 팀 결정에 달린 값이다. 기능명세서에 부록 B.4가 없어 0.6과 기능 카드에서 API를 도출했다.

**이 문서에서 정한 구현 기준**(기능명세서·ERD에 없어 여기서 정한 것. 계약에 영향이 큰 것은 7장에도 적었다)

| 항목 | 기준 |
|---|---|
| 경로와 필드 이름 | 경로는 공통 규격 2.1, 필드는 ERD 컬럼을 camelCase로 바꾼 이름. 정책 버전은 `versionId`(rental·billing 사본의 `policy_version`), 변경 순서는 `changeNo`·`lastChangeNo`(사본의 `change_seq`·`last_change_seq`) |
| S1 검토와 저장의 분리 | F-POL-05·07·08마다 검토 API(저장 없음, 조회 전용 POST)와 저장 API를 따로 둔다. 저장이 409로 거절되면 화면은 검토 API를 다시 불러 사유를 받는다 |
| 변경 요청의 작업 코드 | `REGISTER` 등록, `ADD` 변경 추가, `REPLACE` 교체, `CANCEL` 취소 |
| 후속 예약 확인 방식 | 검토 응답에서 `needsConfirmation = true`인 예약을 저장 요청의 `followUps`에 모두 담는다. 서버가 다시 계산한 대상과 다르면 저장하지 않는다 |
| 저장 API의 멱등 키 | `Idempotency-Key` 헤더(80자 이하). 공통 `idempotency_key` 테이블에 확정 응답만 둔다(ERD 5장) |
| F-POL-09의 중복 처리 | `Idempotency-Key`를 받지 않는다. `signupRequestId`의 유일 제약으로 막고, 같은 번호·같은 입력의 재요청에는 처음 기록을 답한다(공통 규격 3장 4번) |
| 공개 상태값 | 열람 응답의 `status`는 저장된 `recorded_status`가 아니라 시행 시각으로 계산한 값이다(R-POL-03). 코드는 ERD와 같은 `PLANNED·ACTIVE·PAST·CANCELLED` |
| 취소된 버전의 열람 | 200으로 취소 상태와 현재 버전 번호만 주고 원문은 주지 않는다(안) |
| 이벤트 토픽 | EV-POL-01과 EV-POL-03은 한 토픽(`central.policy.local-policy-changed`)에 싣고 `eventType`으로 구분한다(12/19 확정). 지자체 안에서 변경 순서대로 도착하게 하기 위해서다 |
| 변경 순서 | 지자체마다 1부터 1씩 오르고, 모든 순서가 EV-POL-01 또는 EV-POL-03 한 건에 대응한다. 교체는 종전 버전의 취소(n)와 새 버전(n + 1)에 순서를 따로 준다(12/19 확정) |
| 공지 요청의 재전송 | 전송 대기 중인 요청은 공통 발송기에 맡긴다. 그 외 미확인 요청은 같은 업무 키(예약·버전·변경 순서·작업)에 새 `eventId`로 보낸다. 받는 쪽이 이미 끝낸 요청이면 결과만 다시 회신한다 |
| 목록 페이지 | 커서 방식, `size` 기본 20·최대 100. 지자체 수만큼만 나오는 내부 대조 목록은 페이지를 두지 않는다 |

[API 목록](#1-api-목록) · [외부 API](#2-외부-api) · [내부 API](#3-내부-api) · [보내는 이벤트](#4-보내는-이벤트) · [받는 이벤트](#5-받는-이벤트) · [오류 코드 전체](#6-오류-코드-전체) · [미정](#7-미정)

## 1. API 목록

| 번호 | 메서드 | 경로 | 호출자 | 기능 | 멱등 키 |
|---|---|---|---|---|---|
| [API-POL-01](#api-pol-01) | GET | `/policy/documents` | 시민(비로그인 포함) | F-POL-01 공개 약관·지자체 정책과 변경 이력 열람 · 버전 목록 | 없음 |
| [API-POL-02](#api-pol-02) | GET | `/policy/documents/{versionId}` | 시민(비로그인 포함) | F-POL-01 공개 약관·지자체 정책과 변경 이력 열람 · 버전 원문 | 없음 |
| [API-POL-03](#api-pol-03) | GET | `/policy/pass-products` | 시민(비로그인 포함) | F-POL-02 판매 중 이용권 확인 | 없음 |
| [API-POL-04](#api-pol-04) | POST | `/policy/signup-presentations` | 가입 또는 이관 첫 로그인을 시작하는 시민(비로그인) | F-POL-04 가입 필수 동의 대상 확인 | 없음 · 부를 때마다 새 목록 |
| [API-POL-05](#api-pol-05) | GET | `/me/policy/consents` | 시민 본인 | F-POL-03 내 가입 동의 이력 조회 | 없음 |
| [API-POL-06](#api-pol-06) | GET | `/central/policy/terms-versions` | 중앙 MASTER·GENERAL | F-POL-06 관리자 약관·운영 정책 이력 조회 · 약관 목록 | 없음 |
| [API-POL-07](#api-pol-07) | GET | `/central/policy/terms-versions/{versionId}` | 중앙 MASTER·GENERAL | F-POL-06 관리자 약관·운영 정책 이력 조회 · 약관 상세 | 없음 |
| [API-POL-08](#api-pol-08) | POST | `/central/policy/terms-change-reviews` | 중앙 MASTER | F-POL-05 플랫폼 약관 등록·예약 관리 · S1 검토 | 없음 · 조회 전용 |
| [API-POL-09](#api-pol-09) | POST | `/central/policy/terms-changes` | 중앙 MASTER | F-POL-05 플랫폼 약관 등록·예약 관리 · 저장 | Idempotency-Key |
| [API-POL-10](#api-pol-10) | GET | `/admin/policy/policy-versions` | 지자체 MASTER·GENERAL | F-POL-06 관리자 약관·운영 정책 이력 조회 · 지자체 정책 목록 | 없음 |
| [API-POL-11](#api-pol-11) | GET | `/admin/policy/policy-versions/{versionId}` | 지자체 MASTER·GENERAL | F-POL-06 관리자 약관·운영 정책 이력 조회 · 지자체 정책 상세 | 없음 |
| [API-POL-12](#api-pol-12) | POST | `/admin/policy/policy-change-reviews` | 지자체 MASTER·GENERAL | F-POL-07 지자체 운영 정책 등록·예약 관리 · S1 검토 | 없음 · 조회 전용 |
| [API-POL-13](#api-pol-13) | POST | `/admin/policy/policy-changes` | 지자체 MASTER·GENERAL | F-POL-07 지자체 운영 정책 등록·예약 관리 · 저장 | Idempotency-Key |
| [API-POL-14](#api-pol-14) | POST | `/admin/policy/product-change-reviews` | 지자체 MASTER·GENERAL | F-POL-08 이용권 상품 일괄 변경 · S1 검토 | 없음 · 조회 전용 |
| [API-POL-15](#api-pol-15) | POST | `/admin/policy/product-changes` | 지자체 MASTER·GENERAL | F-POL-08 이용권 상품 일괄 변경 · 저장 | Idempotency-Key |
| [API-POL-21](#api-pol-21) | GET | `/admin/policy/imports/latest` | 지자체 MASTER·GENERAL | F-POL-17 이관 정책 비교 조회 | 없음 |
| [API-POL-22](#api-pol-22) | POST | `/admin/policy/import-confirmations` | 지자체 MASTER·GENERAL | F-POL-17 이관 정책 확정 | Idempotency-Key |
| [API-POL-16](#api-pol-16) | POST | `/internal/policy/signup-consents` | account | F-POL-09 가입 필수 동의 기록 | signupRequestId 유일 제약 |
| [API-POL-17](#api-pol-17) | GET | `/internal/policy/readiness-checks` | tenant | F-POL-10 지자체 활성화·재개 준비 확인 | 없음 |
| [API-POL-18](#api-pol-18) | GET | `/internal/policy/change-orders` | 지역 rental, billing | F-POL-14 운영 정책 사본 대조·복구 · 마지막 변경 순서 대조 | 없음 |
| [API-POL-19](#api-pol-19) | GET | `/internal/policy/tenants/{tenantId}/policy-snapshot` | 지역 rental, billing | F-POL-14 운영 정책 사본 대조·복구 · 사본 복구 | 없음 |
| [API-POL-20](#api-pol-20) | POST | `/internal/policy/imports` | 지역 integration | F-POL-18 기존 정책 초안 접수(제안) | Idempotency-Key |

### 1.1 HTTP 요청이 없는 기능

| 기능 | 시작 계기·주기 | pod 2개에서 한 번만 되게 하는 방법 | 예외 흐름 |
|---|---|---|---|
| F-POL-11 신규 지자체 기본 정책 생성 | EV-TNT-01 수신, F-POL-16 지자체 변경 반영과 정기 대조의 하루 한 번 대조에서 누락 확인 | `uq_document_version_initial`(지자체당 최초 버전 한 건). 먼저 넣은 쪽만 EV-POL-01을 아웃박스에 넣는다 | E1 기존 정책 유지, EV-POL-01 한 번. E2 종료 기록(`tenant_snapshot.ended_at`)이 있거나 종료 확인 중(`is_end_pending`)인 번호는 만들지 않음. E3 공통 재시도 뒤 일일 대조에서 다시 확인 |
| F-POL-12 미완료 가입 동의 정리 | EV-ACC-01 수신 | `consent_request`의 회원 단위 직렬화와 `status` 조건 갱신. `CLEARED`는 되돌리지 않는다(`guard_consent()`) | E1 기록이 없으면 `CLEARED` 행을 먼저 만든다. E2 전체 재처리. E3 지우지 않고 불일치만 기록 |
| F-POL-13 시행 시각 도래 버전 기록 | 스케줄 1분 | `recorded_status = 'PLANNED'` 조건 갱신. 두 번 돌아도 결과가 같다. 이벤트를 보내지 않는다 | E1 다음 주기에 다시. E2 최신 유효 일정으로 다시 계산. `is_end_pending`인 지자체의 예약은 보류 |
| F-POL-15 탈퇴 회원 이력 정리와 만료 파기 | 공통 EV-ACC-04 수신은 [전환 후 활성화](#pol-withdrawal-processing). 자동 점검은 보류 | `processed_event`와 `withdrawal_block`의 탈퇴 요청 번호·회원 대조값, 최초 확정 시각 비교. 기존 `withdrawal_cleanup`도 대조 | E1 같은 확정 유지. E2 수신 기록까지 롤백하고 재시도, 상충 시 원본 대조 |
| F-POL-16 지자체 변경 반영과 정기 대조 | EV-TNT-02·03 수신, 하루 한 번 대조(tenant의 API-TNT-30·29, `moduta.policy.tenant-reconcile-cron`, 기본 한국 시각 03시(안)), 공지 회신 확인 때 1분(안)마다 종료 예정 시각 경과·종료 대조 미완료 확인, 종료 정보 누락·모순·예정 시각 경과 뒤 확정 불명일 때 즉시 확인 | `tenant_snapshot`의 `latest_no`·`applied_no`·`info_change_no`를 각각 더 클 때만 갱신. 예약 취소는 `cancelled_at IS NULL` 조건, 끝나면 `reconciled_at` 기록 | E1 완료한 취소는 반복하지 않음. E2 기존 자료 유지, 다음 대조. E3 `is_end_pending`으로 두고 미시행 예약 처리를 보류, 자동 복구 불가면 EV-COM-01(안) |
| F-POL-05·07·08·16의 공지 완료 확인 | 1분(안)마다 DB 시각으로 `notice_dispatch.next_attempt_at`에 도달한 미확인 요청을 찾는다. 같은 업무 키로 전송 대기 중인 건은 제외한다. 다음 확인 시각은 요청할 때마다 1분(안) 뒤로 둔다 | `completed_at IS NULL` 조건으로 갱신한다. 요청은 `FOR UPDATE`, 해당 문서는 `FOR SHARE`로 잠그고 경합하면 `SKIP LOCKED`로 건너뛴다. 해당 요청의 다음 시각 갱신과 같은 업무 키의 EV-POL-04 아웃박스 저장을 한 트랜잭션에서 처리한다 | 최초 요청 뒤 5분(안) 미확인이면 EV-COM-01 한 번. 시행 시각은 바뀌지 않음 |
| EV-POL-02 운영 감사 기록의 하루 한 번 대조(제안, 부록 B.2) | 하루 1회 | `audit_receipt.confirmed_at IS NULL`인 건만 같은 `eventId`로 다시 보낸다 | 수집처 연결 방식이 정해질 때까지 제안(7장) |

### 1.2 요청과 응답의 공통 기준

- 공개 구역(`/policy/...`)은 로그인 없이 부른다. `/me`, `/admin`, `/central`은 Gateway가 요청마다 세션과 역할을 확인하고 `X-User-ID`, `X-User-Role`, `X-User-Tenant-ID`, `X-Session-ID`, `X-Request-ID`를 붙인다([Gateway API 명세서 1.1~1.2](../gateway/Gateway_API명세서.md)). 역할 코드는 `CITIZEN`, `TENANT_MASTER`, `TENANT_GENERAL`, `CENTRAL_MASTER`, `CENTRAL_GENERAL`이다. 일반 세션만 통과한다.
- 본인 자료인지, 자기 지자체 자료인지는 policy가 다시 확인한다. `/admin`의 대상 지자체는 `X-User-Tenant-ID` 하나뿐이고 본문이나 쿼리로 다른 지자체를 고를 수 없다. policy까지 온 관할 밖 요청은 거절하고 EV-POL-02에 접근 거부로 남긴다.
- 번호는 문자열이다. 버전·예약·목록·변경 번호는 policy가 발급한 소문자 UUIDv7 36자, 회원 번호와 가입 요청 번호·가입 절차 식별값은 account가 발급한 40자 이하 문자열, 지자체 번호는 `001`~`999`다. 상품 코드는 40자 이하, 상품 이름은 100자 이하다.
- 시각은 ISO 8601 한국 시간대 표기, 금액은 원 단위 JSON 정수, 변경 순서는 JSON 정수다(공통 규격 1장). 응답 표의 NULL Y는 값이 없을 때 null을 보낸다는 뜻이다.
- 모든 API에 6장의 공통 오류(400 `POL_INVALID_INPUT`, 403 `POL_FORBIDDEN`)가 더해진다. 외부 API의 401과 역할 불일치의 403은 Gateway가 답한다. 내부 API의 인증 실패는 공통 내부 인증 필터가 401로 답한다. 실패 응답은 `code`, `message`, `requestId`뿐이다(공통 규격 6장).
- 지자체 상태가 필요한 공개 조회(API-POL-01~03)는 Redis의 상태·판정값을 참고하고, 값이 없거나 모순되거나 읽지 못할 때 tenant의 F-TNT-14 지자체 최신 상태 확인([API-TNT-29](../tenant/Tenant_API명세서.md#api-tnt-29))을 한 번 부른다(R-POL-05). API-POL-01·02는 종료 대조를 마치지 않은 지자체에서 Redis가 종료를 가리키거나 종료 예정 시각이 지났거나 종료 확인이 보류된 때도 한 번 확인한다. F-POL-16 지자체 변경 반영과 정기 대조로 해당 예약을 정정한 뒤 목록과 원문을 읽는다. 원본 응답의 상태·판정값·최신 변경 번호·현재 적용 번호·적용 시각이 빠지거나 종료 상태에서 실제 종료 시각이 빠지면 503 `POL_TENANT_STATUS_UNAVAILABLE`로 답한다.
- API-POL-01·02는 `operationStatus`가 등록 대기(`REGISTERED`)·준비(`READY`)이면 지자체 정책의 버전 목록과 원문을 공개하지 않는다(404 `POL_DOCUMENT_NOT_PUBLIC`). [API-POL-03](#api-pol-03)은 `flags.isPurchaseAllowed`로 구매 가능 여부를 판단한다. 두 상태 모두 구매를 차단하고 상품 목록을 비우되, 현재 버전 번호와 환불 기준은 값이 있으면 그대로 준다.
- 내부 API(API-POL-16~20)는 policy의 기록만으로 답하고 다른 서비스를 부르지 않는다(NF-POL-04).

**상태·코드 값**

| 값 종류 | 코드 | 뜻 |
|---|---|---|
| 문서 종류 `documentType` | TERMS · LOCAL | 플랫폼 약관 · 지자체 운영 정책 |
| 버전 상태 `status` | PLANNED · ACTIVE · PAST · CANCELLED | 시행 예정 · 시행 중 · 이전 · 취소 |
| 변경 구분 `changeKind` | INITIAL · GENERAL · ADVERSE | 최초(시스템이 붙임) · 일반 변경 · 이용자에게 불리한 변경 |
| 부분환불 `refundType` | NONE · PRORATED | 사용 후 환불 안 함 · 남은 일수 비례 |
| 판매 상태 `saleStatus` | SELLING · STOPPED | 판매 중 · 판매 중지 |
| 절차 유형 `flowType` | PHONE · FIRST_LOGIN | 전화번호 가입 · 이관 첫 로그인 |
| 절차 범위 | Account의 가입 증표와 같은 `flowId`·`flowType` | 번호 인증 가입, 이관 신규 회원의 첫 로그인만 허용. 전화번호·인증 자료·원천 회원 참조 미전달 |
| 가입 동의 상태 | RECORDED · CLEARED | 기록됨 · 정리됨 |
| 원장의 작업 `changeAction` | REGISTER · RECALCULATE · REPLACE · CANCEL · TERMINATE | 등록 · 재계산 · 교체 · 철회 · 운영 종료에 따른 취소 |
| 공지 작업 `noticeAction` | PUBLISH · REPLACE · REMOVE | 게시 · 교체 · 내림 |
| 지자체 상태 `tenantStatus` | REGISTERED · READY · ACTIVE · PAUSED · ENDED | tenant 원본의 코드 그대로 |

<a id="pol-version-fields" name="pol-version-fields"></a>

### 1.3 운영 정책 버전 항목(공통)

EV-POL-01의 payload, API-POL-19의 버전, API-POL-02·11의 `rule`과 `products`가 같은 항목을 쓴다. 이름은 [Policy ERD](Policy_ERD.md) 3.3 `operating_rule`, 3.4 `pass_product`의 컬럼이다.

| 필드 | 타입 | NULL | 뜻·단위·값 범위 |
|---|---|---|---|
| chargeUnitMinutes | integer | Y | 과금 단위(분). 1 이상 |
| unitFee | integer | Y | 단위 요금(원). 0 이상 |
| graceMinutes | integer | Y | 유예시간(분). 0 이상 |
| feeCap | integer | Y | 한 대여의 초과 요금 상한(원). null이면 상한 없음, 0이면 상한 0원 |
| theftHours | integer | N | 도난 기준(시간). 1 이상, 기본 4 |
| lossHours | integer | N | 분실 기준(시간). 1~72, 기본 24 |
| refundDays | integer | Y | 미사용 환불 신청 기한(결제 성공 뒤 일수). 0 이상 |
| refundType | string | Y | 사용 후 부분환불. `NONE`, `PRORATED` |
| monthlyOperatingHours | object[] | N | 한국 시간으로 매년 반복하는 신규 대여 운영시간·휴무 전체. 월 오름차순, 0~12건. 설정하지 않은 달은 24시간 운영 |
| monthlyOperatingHours[].month | integer | N | 1~12. 한 달에 한 번만 지정 |
| monthlyOperatingHours[].isClosed | boolean | N | 한 달 전체 휴무일 때만 필수. `true`만 허용하고 두 시각은 생략 |
| monthlyOperatingHours[].startTime | string | N | 운영 구간 지정 시에만 필수. 시작 시각 포함. `HH:mm`, `00:00`~`23:59` |
| monthlyOperatingHours[].endTime | string | N | 운영 구간 지정 시에만 필수. 종료 시각 제외. `HH:mm`, `00:00`~`23:59` 또는 `24:00`. 시작과 같은 값은 허용하지 않음 |
| products | object[] | N | 그 버전의 상품 구성. 없으면 빈 배열 |
| products[].productCode | string | N | 상품 코드. 40자 이하. billing 사본의 상품 번호(`product_id`)가 이 값 |
| products[].productName | string | N | 상품 이름. 100자 이하 |
| products[].productType | string | N | 상품 종류. 대문자 업무 코드(`^[A-Z][A-Z0-9_]*$`). 값 목록은 7장 |
| products[].price | integer | N | 가격(원). 0 이상 |
| products[].rideMinutes | integer | N | 1회 이용 시간(분). 1 이상 |
| products[].validityDays | integer | N | 유효기간(일). 1 이상. 시작은 첫 유효 대여이고 billing이 판단한다(D-POL-19) |
| products[].saleStatus | string | N | `SELLING`, `STOPPED` |

- 요금 항목 세 개(`chargeUnitMinutes`, `unitFee`, `graceMinutes`)는 셋 다 있거나 셋 다 null이다(`ck_operating_rule_fee_items`). 첫 기본 정책(F-POL-11 신규 지자체 기본 정책 생성)은 셋 다 null로 간다. rental은 받은 그대로 저장한다(Rent D-RNT-141).
- 환불 기준 두 개(`refundDays`, `refundType`)는 함께 있거나 함께 null이다. 첫 기본 정책은 둘 다 null이고 상품이 없다. `SELLING` 상품은 환불 기준이 있는 버전에만 있다(`trg_selling`).
- `monthlyOperatingHours`는 지자체별 정책 버전에 속한다. 각 항목은 `{"month":1,"startTime":"07:00","endTime":"20:00"}` 또는 `{"month":12,"isClosed":true}` 두 형식만 허용한다. `isClosed`에 `false`, `null`, 문자열을 넣거나 휴무와 시각을 함께 지정할 수 없다. 빈 배열은 모든 달에 시간 제한이 없다는 뜻이다. 기존 버전과 첫 기본 정책의 기본값도 빈 배열이다.
- 휴무인 달에는 한 달 내내 새 대여를 허용하지 않는다. 한국 시간으로 월이 바뀌는 순간부터 새 달의 조건을 쓴다. 지자체 운영 상태는 바뀌지 않는다.
- 시작이 종료보다 늦으면 시작 시각 이상이거나 종료 시각 미만일 때 운영한다. 예를 들어 12월이 `22:00`~`02:00`이고 1월이 `06:00`~`22:00`이면 12월 31일 23시는 운영하고 1월 1일 01시는 운영하지 않는다. 판단 시점의 한국 시간과 그달의 설정만 쓴다.
- 공개·관리자 상세와 변경 검토·저장 결과에서는 `rule.monthlyOperatingHours`로, EV-POL-01은 `payload.monthlyOperatingHours`로, API-POL-19는 `currentVersion`과 `plannedVersions[]`의 `monthlyOperatingHours`로 보낸다. 운영시간·휴무는 진행 중인 대여와 반납, 이용권 구매에 영향을 주지 않는다. 지역 rental의 사본 반영과 실제 판정은 7장에서 협의한다.

## 2. 외부 API

<a id="api-pol-01" name="api-pol-01"></a>

### 2.1 API-POL-01 공개 문서 버전 목록

- GET `/policy/documents` · F-POL-01 공개 약관·지자체 정책과 변경 이력 열람 · D-POL-01·15
- 로그인 없이 부른다. 시행 예정 전체와 시행 중·이전 버전을 시행 시각 내림차순(같으면 변경 순서 내림차순)으로 준다. 취소된 버전은 목록에 넣지 않는다. 현재 버전은 R-POL-03으로 고른다.
- 지자체 정책이면 공개 여부를 먼저 확인한다(1.2). 등록 대기·준비 지자체는 숨긴다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| query | documentType | string | Y | 조회 대상 | `TERMS`, `LOCAL` |
| query | tenantId | string | 조건부 | 지자체 번호 | `LOCAL`이면 필수, `TERMS`면 넣지 않음 |
| query | size | integer | N | 페이지 크기 | 1~100, 기본 20 |
| query | cursor | string | N | 다음 페이지 커서 | 서버가 준 값 그대로 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data[].versionId | string | N | 버전 번호 |
| 200 | data[].documentType | string | N | `TERMS`, `LOCAL` |
| 200 | data[].tenantId | string | Y | 지자체 번호. 약관이면 null |
| 200 | data[].status | string | N | `PLANNED`, `ACTIVE`, `PAST` |
| 200 | data[].isCurrent | boolean | N | 지금 적용하는 버전인지. 목록 전체에서 한 건 이하 |
| 200 | data[].effectiveAt | string | N | 시행 시각 |
| 200 | data[].summary | string | N | 변경 요약 |
| 200 | page.nextCursor | string | Y | 마지막이면 null |
| 200 | page.size | integer | N | 적용한 크기 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 404 | POL_DOCUMENT_NOT_PUBLIC | 지자체가 등록 대기·준비이거나 없는 번호. 원문을 숨김 | F-POL-01 E1 |
| 503 | POL_TENANT_STATUS_UNAVAILABLE | 지자체 상태 확인에 필요한 값 누락·모순 또는 원본 조회 실패(1장) | F-POL-01 E2 |

```http
GET /policy/documents?documentType=LOCAL&tenantId=001&size=20 HTTP/1.1
```

```json
{
  "data": [
    {
      "versionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632012",
      "documentType": "LOCAL",
      "tenantId": "001",
      "status": "PLANNED",
      "isCurrent": false,
      "effectiveAt": "2027-01-10T00:00:00+09:00",
      "summary": "초과 요금 단위 요금 200원에서 300원으로 변경"
    },
    {
      "versionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632011",
      "documentType": "LOCAL",
      "tenantId": "001",
      "status": "ACTIVE",
      "isCurrent": true,
      "effectiveAt": "2026-12-01T00:00:00+09:00",
      "summary": "최초 운영 정책"
    }
  ],
  "page": { "nextCursor": null, "size": 20 }
}
```

<a id="api-pol-02" name="api-pol-02"></a>

### 2.2 API-POL-02 공개 문서 원문

- GET `/policy/documents/{versionId}` · F-POL-01 공개 약관·지자체 정책과 변경 이력 열람 · D-POL-01·15
- 버전을 고르지 않은 화면은 API-POL-01에서 `isCurrent = true`인 버전을 연다. 가입 제시 목록과 공지의 원문 링크도 이 경로다.
- 취소된 버전(F-POL-01 A1)은 오류가 아니라 200의 `status = CANCELLED`로 답한다. 이때 `body`, `rule`, `products`는 null이고 `currentVersionId`로 현재 버전을 안내한다(안).

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | versionId | string | Y | 버전 번호 | UUIDv7 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.versionId | string | N | 버전 번호 |
| 200 | data.documentType | string | N | `TERMS`, `LOCAL` |
| 200 | data.tenantId | string | Y | 지자체 번호. 약관이면 null |
| 200 | data.tenantName | string | Y | 지자체 이름 사본. 약관이거나 사본이 없으면 null |
| 200 | data.status | string | N | `PLANNED`, `ACTIVE`, `PAST`, `CANCELLED` |
| 200 | data.effectiveAt | string | N | 시행 시각 |
| 200 | data.summary | string | Y | 변경 요약. 취소된 버전이면 null |
| 200 | data.body | string | Y | 원문. 취소된 버전이면 null |
| 200 | data.cancelledAt | string | Y | 취소 시각. 취소된 버전에만 |
| 200 | data.currentVersionId | string | Y | 같은 대상의 현재 버전. 현재 버전이 없으면 null |
| 200 | data.rule | object | Y | [1.3](#pol-version-fields)의 요금 항목·요금 상한·도난·분실 기준·환불 기준·월별 운영시간·휴무. 약관이거나 취소된 버전이면 null |
| 200 | data.products | object[] | Y | 그 버전의 `SELLING` 상품([1.3](#pol-version-fields)). 약관이거나 취소된 버전이면 null |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 200 | — | 취소된 버전. `status = CANCELLED`와 `currentVersionId` | F-POL-01 A1 |
| 404 | POL_VERSION_NOT_FOUND | 없는 버전 | F-POL-01 기본 흐름 2 |
| 404 | POL_DOCUMENT_NOT_PUBLIC | 그 버전의 지자체가 등록 대기·준비 | F-POL-01 E1 |
| 503 | POL_TENANT_STATUS_UNAVAILABLE | 지자체 상태 확인에 필요한 값 누락·모순 또는 원본 조회 실패(1장) | F-POL-01 E2 |

```http
GET /policy/documents/0193d4e7-1da0-7fa4-a501-f4c7b1632011 HTTP/1.1
```

```json
{
  "data": {
    "versionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632011",
    "documentType": "LOCAL",
    "tenantId": "001",
    "tenantName": "서울특별시",
    "status": "ACTIVE",
    "effectiveAt": "2026-12-01T00:00:00+09:00",
    "summary": "최초 운영 정책",
    "body": "제1조(목적) ...",
    "cancelledAt": null,
    "currentVersionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632011",
    "rule": {
      "chargeUnitMinutes": 5,
      "unitFee": 200,
      "graceMinutes": 5,
      "feeCap": 30000,
      "theftHours": 4,
      "lossHours": 24,
      "monthlyOperatingHours": [{"month": 1, "startTime": "07:00", "endTime": "20:00"}],
      "refundDays": 7,
      "refundType": "NONE"
    },
    "products": [
      {
        "productCode": "PASS_1DAY",
        "productName": "1일권",
        "productType": "DAY",
        "price": 1000,
        "rideMinutes": 60,
        "validityDays": 1,
        "saleStatus": "SELLING"
      }
    ]
  }
}
```

<a id="api-pol-03" name="api-pol-03"></a>

### 2.3 API-POL-03 판매 중 이용권 목록

- GET `/policy/pass-products` · F-POL-02 판매 중 이용권 확인 · D-POL-04·08·15
- 로그인 없이 부른다. 이용권 구매 가능 판정값을 확인하고(1.2) 현재 버전의 `SELLING` 상품만 준다. 시행 예정 버전의 상품은 주지 않는다.
- 구매할 수 없는 지자체(F-POL-02 E1)와 판매 상품 없음(F-POL-02 A1)은 오류가 아니라 200의 값으로 답한다. 유효기간이 첫 유효 대여부터 시작한다는 안내는 모든 상품에 공통이라 필드로 주지 않는다.
- 등록 대기·준비 지자체의 정책 원문은 비공개지만 판매 목록은 200으로 답한다. `tenantStatus`는 각각 `REGISTERED`, `READY`이고 판매 중인 상품이 있어도 `isPurchasable=false`, `products=[]`다. 현재 정책의 `versionId`, `refundDays`, `refundType`은 그대로 준다. 첫 기본 정책만 있으면 해당 `versionId`를 주고 환불 기준 두 필드는 모두 null이다. 같은 상태와 정책이면 Redis에서 상태를 읽을 때와 tenant에 재확인할 때 응답이 같다.
- 회원별 구매 가능 여부(미납, 보유 이용권)는 billing의 [API-BIL-01](../billing/Billing_API명세서.md#api-bil-01)이 자기 사본으로 답한다. 이 API는 원본의 상품 표시용이다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| query | tenantId | string | Y | 지자체 번호 | 숫자 3자리 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.tenantId | string | N | 지자체 번호 |
| 200 | data.isPurchasable | boolean | N | 이용권 구매 가능 판정값. false면 화면이 구매 경로를 닫음 |
| 200 | data.tenantStatus | string | N | 지자체 상태. 안내 문구에 씀 |
| 200 | data.versionId | string | Y | 현재 정책 버전. 없으면 null |
| 200 | data.refundDays | integer | Y | 미사용 환불 신청 기한(일). 환불 기준이 없으면 null |
| 200 | data.refundType | string | Y | `NONE`, `PRORATED` |
| 200 | data.products | object[] | N | 판매 중 상품([1.3](#pol-version-fields)의 `products`). `isPurchasable = false`이거나 없으면 빈 배열 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 200 | — | 판매 중 상품 0개. 빈 `products` | F-POL-02 A1 |
| 200 | — | 구매 가능 판정값이 아니오. `isPurchasable = false`, 빈 `products` | F-POL-02 E1 |
| 404 | POL_TENANT_NOT_FOUND | 없는 지자체 번호 | F-POL-02 E1 |
| 503 | POL_TENANT_STATUS_UNAVAILABLE | 상태를 확인하지 못함. 구매 경로를 열지 않음 | F-POL-02 E2 |

```http
GET /policy/pass-products?tenantId=001 HTTP/1.1
```

```json
{
  "data": {
    "tenantId": "001",
    "isPurchasable": true,
    "tenantStatus": "ACTIVE",
    "versionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632011",
    "refundDays": 7,
    "refundType": "NONE",
    "products": [
      {
        "productCode": "PASS_1DAY",
        "productName": "1일권",
        "productType": "DAY",
        "price": 1000,
        "rideMinutes": 60,
        "validityDays": 1,
        "saleStatus": "SELLING"
      }
    ]
  }
}
```

<a id="api-pol-04" name="api-pol-04"></a>

### 2.4 API-POL-04 가입 제시 목록 발급

- POST `/policy/signup-presentations` · F-POL-04 가입 필수 동의 대상 확인 · D-POL-02·07·15, Gateway D-GWY-20
- 공개 경로다. 가입 화면과 이관 첫 로그인 화면이 세션 없이 부른다. policy는 절차 유형과 식별값의 형식만 확인하고, 식별값이 account의 실제 절차인지는 제출 때 API-POL-16이 같은 유형·식별값·목록 번호로 대조한다.
- tenant의 F-TNT-10 지자체 선택 목록·지도용 목록 내부 조회([API-TNT-32](../tenant/Tenant_API명세서.md#api-tnt-32))를 한 번 불러 활성 지자체 전체의 번호·이름(`tenants[].tenantId`·`tenantName`)과 전체 건수(`totalCount`)를 받는다. `totalCount`와 중복 없는 `tenantId` 수가 같아야 한다. 정상 0건이면 플랫폼 약관만 담는다(F-POL-04 A1).
- 부를 때마다 새 목록을 만든다. 유효시간은 제시 시각부터 30분이다. 같은 절차가 다시 부르면 앞 목록은 만료 시각까지 그대로 유효하다.
- Gateway RT-GWY-75가 이 POST에만 IP마다 10분 30회 한도를 적용한다. 초과하면 429 `GWY_RATE_LIMITED`와 `Retry-After`, 한도 카운터를 확인할 수 없으면 503 `GWY_LIMIT_UNAVAILABLE`을 반환한다. 두 경우 모두 policy로 전달하지 않는다. policy는 중복 집계하지 않는다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| body | flowType | string | Y | 절차 유형 | `PHONE`, `FIRST_LOGIN` |
| body | flowId | string | Y | 가입 절차 식별값(account 발급) | 40자 이하 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 201 | data.presentationId | string | N | 목록 번호 |
| 201 | data.presentedAt | string | N | 제시 시각 |
| 201 | data.expiresAt | string | N | 만료 시각. 제시 시각 + 30분 |
| 201 | data.documents | object[] | N | 플랫폼 약관 한 건과 활성 지자체마다 현재 정책 한 건 |
| 201 | data.documents[].versionId | string | N | 제시한 버전 |
| 201 | data.documents[].documentType | string | N | `TERMS`, `LOCAL` |
| 201 | data.documents[].tenantId | string | Y | 지자체 번호. 약관이면 null |
| 201 | data.documents[].tenantName | string | Y | 지자체 이름. 약관이면 null |
| 201 | data.documents[].effectiveAt | string | N | 그 버전의 시행 시각 |
| 201 | data.documents[].documentPath | string | N | 원문 링크. API-POL-02의 경로 |
| 201 | data.documents[].items | object[] | N | 선택란 |
| 201 | data.documents[].items[].itemCode | string | N | 항목 코드. 값 목록은 7장 |
| 201 | data.documents[].items[].isRequired | boolean | N | 필수 여부 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 201 | — | 활성 지자체 0건. 약관만 담은 목록 | F-POL-04 A1 |
| 503 | POL_PRESENTATION_UNAVAILABLE | tenant 무응답·불완전한 응답(건수 불일치, 번호 중복, 이름 누락), 정책 버전·문서 원본 누락, 저장 실패. 일부만 담은 목록을 주지 않음 | F-POL-04 E1 |

```http
POST /policy/signup-presentations HTTP/1.1
Content-Type: application/json

{"flowType":"PHONE","flowId":"0193d4e7-1da0-7fa4-a501-f4c7b1632040"}
```

```json
{
  "data": {
    "presentationId": "0193d4e7-1da0-7fa4-a501-f4c7b1632041",
    "presentedAt": "2026-12-19T10:00:00+09:00",
    "expiresAt": "2026-12-19T10:30:00+09:00",
    "documents": [
      {
        "versionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632001",
        "documentType": "TERMS",
        "tenantId": null,
        "tenantName": null,
        "effectiveAt": "2026-12-01T00:00:00+09:00",
        "documentPath": "/policy/documents/0193d4e7-1da0-7fa4-a501-f4c7b1632001",
        "items": [{ "itemCode": "TERMS_OF_SERVICE", "isRequired": true }]
      },
      {
        "versionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632011",
        "documentType": "LOCAL",
        "tenantId": "001",
        "tenantName": "서울특별시",
        "effectiveAt": "2026-12-01T00:00:00+09:00",
        "documentPath": "/policy/documents/0193d4e7-1da0-7fa4-a501-f4c7b1632011",
        "items": [{ "itemCode": "LOCAL_POLICY", "isRequired": true }]
      }
    ]
  }
}
```

<a id="api-pol-05" name="api-pol-05"></a>

### 2.5 API-POL-05 내 가입 동의 이력

- GET `/me/policy/consents` · F-POL-03 내 가입 동의 이력 조회 · D-POL-01·02·26
- 시민 본인(`X-User-ID`), 일반 세션. `RECORDED`인 가입 동의만 준다. 정리됨과 탈퇴 정리된 회원의 이력은 주지 않는다.
- 문서마다 가입 당시 버전과 선택을 주고, 현재·예정 버전은 [문서별 확인 상태](#pol-consent-version-check)에 따라 준다. 조회할 때 이름 사본이 같아도 지자체 번호별로 구분한다. 원문은 버전 번호로 API-POL-02를 연다.

요청 필드는 없다.

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data | object[] | N | 가입 요청별 동의. 없으면 빈 배열 |
| 200 | data[].signupRequestId | string | N | 가입 요청 번호 |
| 200 | data[].agreedAt | string | N | 동의 시각 |
| 200 | data[].documents | object[] | N | 동의한 문서 |
| 200 | data[].documents[].documentType | string | N | `TERMS`, `LOCAL` |
| 200 | data[].documents[].tenantId | string | Y | 지자체 번호. 약관이면 null |
| 200 | data[].documents[].tenantName | string | Y | 지자체 이름 사본 |
| 200 | data[].documents[].agreedVersionId | string | N | 가입 때 동의한 버전 |
| 200 | data[].documents[].items | object[] | N | 항목별 선택(`itemCode`, `isAgreed`) |
| 200 | data[].documents[].versionCheckStatus | string | N | 현재·예정 버전 확인 상태. `CHECKING`(종료 대조 중), `CONFIRMED`(확인 완료) |
| 200 | data[].documents[].currentVersionId | string | Y | 현재 버전. 확인 중이거나 현재 버전이 없으면 null |
| 200 | data[].documents[].plannedVersions | object[] | N | 유효한 시행 예정 버전 전체(`versionId`, `effectiveAt`). 확인 중이거나 예약이 없으면 빈 배열 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 503 | POL_CONSENT_HISTORY_UNAVAILABLE | 이력 자체를 읽지 못함. 이력 데이터를 반환하지 않고 동의 이력 영역만 다시 시도하도록 안내한다. | F-POL-03 E1 |

```http
GET /me/policy/consents HTTP/1.1
Authorization: Bearer <access-token>
```

```json
{
  "data": [
    {
      "signupRequestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632050",
      "agreedAt": "2026-12-19T10:05:00+09:00",
      "documents": [
        {
          "documentType": "TERMS",
          "tenantId": null,
          "tenantName": null,
          "agreedVersionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632010",
          "items": [{ "itemCode": "TERMS_OF_SERVICE", "isAgreed": true }],
          "versionCheckStatus": "CONFIRMED",
          "currentVersionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632010",
          "plannedVersions": []
        },
        {
          "documentType": "LOCAL",
          "tenantId": "001",
          "tenantName": "같은시",
          "agreedVersionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632011",
          "items": [{ "itemCode": "LOCAL_POLICY", "isAgreed": true }],
          "versionCheckStatus": "CHECKING",
          "currentVersionId": null,
          "plannedVersions": []
        },
        {
          "documentType": "LOCAL",
          "tenantId": "002",
          "tenantName": "같은시",
          "agreedVersionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632021",
          "items": [{ "itemCode": "LOCAL_POLICY", "isAgreed": true }],
          "versionCheckStatus": "CONFIRMED",
          "currentVersionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632022",
          "plannedVersions": [
            { "versionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632023", "effectiveAt": "2027-01-10T00:00:00+09:00" }
          ]
        }
      ]
    }
  ]
}
```

<a id="pol-consent-version-check" name="pol-consent-version-check"></a>

#### 종료 대조 중 문서별 버전 확인

- `CHECKING`은 종료 시각 확인을 보류했거나 실제 종료 후 예약 취소 대조가 끝나지 않은 해당 지자체 번호의 문서에만 쓴다(F-POL-03 A1). 200으로 가입 요청 번호·동의 시각과 문서별 동의 버전·항목별 선택을 그대로 준다. 해당 문서의 현재·예정 버전은 `null`과 `[]`로 가린다. 이전 조회의 버전이나 예약을 대신 보여 주지 않는다.
- `CONFIRMED`는 약관과 대조가 필요 없거나 끝난 지역 문서에 쓴다. 이때만 `null`은 현재 버전 없음, `[]`는 유효한 예약 없음으로 표시한다. 지자체 이름 사본이 같아도 번호별로 판단한다.

예를 들어 한 가입 요청에서 약관과 001·002에 모두 동의했고 001만 대조 중이면 다음과 같다. 표의 버전 번호는 줄여 썼다.

| 문서 | 동의 버전 | versionCheckStatus | currentVersionId | plannedVersions의 버전 번호 |
|---|---|---|---|---|
| 약관 | T1 | CONFIRMED | T1 | `[]` |
| 같은시(001) | A1 | CHECKING | `null` | `[]` |
| 같은시(002) | B1 | CONFIRMED | B2 | B3 |

001의 A2가 종료 전에 시행됐고 A3가 종료 이후 시행 예정이었다면, 대조 완료 후 다시 조회할 때 001은 `CONFIRMED`, A2, `[]`로 표시한다. 동의 버전 A1과 선택은 유지한다.

**종료 대조와 재조회**

- 이력 조회는 대조를 실행하지 않는다. F-POL-16 지자체 변경 반영과 정기 대조에서 공지 회신을 확인할 때 1분(안)마다 미완료 건을 다시 확인한다. 예약 취소가 일시적으로 실패했다면 다음 대조에서 복구될 수 있다. 원본에 실제 종료 시각이 빠졌다면 원본이 보완되고 예약 취소 대조가 끝나야 해당 문서가 `CONFIRMED`로 바뀐다.
- 이력 자체를 읽지 못하면 503 `POL_CONSENT_HISTORY_UNAVAILABLE`로 답한다. 정상적인 이력 0건은 200과 `data: []`로 구분한다.
- 시민앱 표시(안) · 확인 중인 문서에 ‘현재·예정 버전 확인 중’을 표시하고 ‘다시 확인’을 누르면 같은 GET으로 본인 이력을 다시 조회한다. 원문은 기존 API-POL-02의 공개 기준을 따르고, 원문 조회 실패는 해당 원문에만 재시도를 안내한다.

<a id="api-pol-06" name="api-pol-06"></a>

### 2.6 API-POL-06 관리자 약관 버전 목록

- GET `/central/policy/terms-versions` · F-POL-06 관리자 약관·운영 정책 이력 조회 · R-POL-01
- 중앙 MASTER·GENERAL. 플랫폼 약관의 예약별 이력을 시행 시각 내림차순으로 준다. 취소된 버전도 준다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| query | status | string | N | 상태 | `PLANNED`, `ACTIVE`, `PAST`, `CANCELLED`. 없으면 전체 |
| query | size | integer | N | 페이지 크기 | 1~100, 기본 20 |
| query | cursor | string | N | 다음 페이지 커서 | 서버가 준 값 그대로 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data[].versionId | string | N | 버전 번호 |
| 200 | data[].reservationId | string | Y | 예약 번호. 바로 시행한 버전은 null일 수 있음 |
| 200 | data[].status | string | N | 버전 상태 |
| 200 | data[].isCurrent | boolean | N | 지금 적용하는 버전인지 |
| 200 | data[].changeKind | string | N | 변경 구분 |
| 200 | data[].effectiveAt | string | N | 시행 시각 |
| 200 | data[].summary | string | N | 변경 요약 |
| 200 | data[].registeredBy | string | Y | 등록자 계정 번호. 시스템이 만든 버전은 null |
| 200 | data[].changeNo | integer | N | 그 버전의 마지막 변경 순서(`version_order.latest_change_no`) |
| 200 | data[].cancelledAt | string | Y | 취소 시각 |
| 200 | page.nextCursor | string | Y | 마지막이면 null |
| 200 | page.size | integer | N | 적용한 크기 |

조건에 맞는 버전이 없으면 빈 목록을 반환한다.

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | POL_INVALID_INPUT | 상태·페이지 크기·커서가 유효하지 않음 | F-POL-06 E2. 조건을 고쳐 다시 조회 |
| 403 | POL_FORBIDDEN | 중앙 약관 이력 조회 권한이 없음 | F-POL-06 E1, R-POL-01 |

```http
GET /central/policy/terms-versions?status=PLANNED HTTP/1.1
Authorization: Bearer <access-token>
```

```json
{
  "data": [
    {
      "versionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632002",
      "reservationId": "0193d4e7-1da0-7fa4-a501-f4c7b1632060",
      "status": "PLANNED",
      "isCurrent": false,
      "changeKind": "GENERAL",
      "effectiveAt": "2027-01-10T00:00:00+09:00",
      "summary": "고객센터 운영 시간 조항 정리",
      "registeredBy": "0193d4e7-1da0-7fa4-a501-f4c7b1632090",
      "changeNo": 2,
      "cancelledAt": null
    }
  ],
  "page": { "nextCursor": null, "size": 20 }
}
```

<a id="api-pol-07" name="api-pol-07"></a>

### 2.7 API-POL-07 관리자 약관 버전 상세

- GET `/central/policy/terms-versions/{versionId}` · F-POL-06 관리자 약관·운영 정책 이력 조회 · R-POL-01
- 중앙 MASTER·GENERAL. `lastChangeNo`는 변경 요청(API-POL-08·09)의 `baseChangeNo`에 그대로 넣는다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | versionId | string | Y | 버전 번호 | UUIDv7 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.versionId | string | N | 버전 번호 |
| 200 | data.reservationId | string | Y | 예약 번호 |
| 200 | data.status | string | N | 버전 상태 |
| 200 | data.isCurrent | boolean | N | 지금 적용하는 버전인지 |
| 200 | data.changeKind | string | N | 변경 구분 |
| 200 | data.effectiveAt | string | N | 시행 시각 |
| 200 | data.body | string | N | 원문 |
| 200 | data.summary | string | N | 변경 요약 |
| 200 | data.registeredBy | string | Y | 등록자 계정 번호 |
| 200 | data.changeNo | integer | N | 그 버전의 마지막 변경 순서 |
| 200 | data.previousVersionId | string | Y | 교체·재계산 전 버전 |
| 200 | data.cancelledAt | string | Y | 취소 시각 |
| 200 | data.cancelReason | string | Y | 취소 근거(철회·교체) |
| 200 | data.lastChangeNo | integer | N | 플랫폼 약관 대상의 마지막 변경 순서 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 404 | POL_VERSION_NOT_FOUND | 없는 버전이거나 약관이 아닌 버전. 화면은 목록을 다시 조회. 약관이 아닌 버전이면 EV-POL-02에 접근 거부로 남김 | F-POL-06 E1 |

```http
GET /central/policy/terms-versions/0193d4e7-1da0-7fa4-a501-f4c7b1632002 HTTP/1.1
Authorization: Bearer <access-token>
```

```json
{
  "data": {
    "versionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632002",
    "reservationId": "0193d4e7-1da0-7fa4-a501-f4c7b1632060",
    "status": "PLANNED",
    "isCurrent": false,
    "changeKind": "GENERAL",
    "effectiveAt": "2027-01-10T00:00:00+09:00",
    "body": "제1조(목적) ...",
    "summary": "고객센터 운영 시간 조항 정리",
    "registeredBy": "0193d4e7-1da0-7fa4-a501-f4c7b1632090",
    "changeNo": 2,
    "previousVersionId": null,
    "cancelledAt": null,
    "cancelReason": null,
    "lastChangeNo": 2
  }
}
```

<a id="pol-change-common" name="pol-change-common"></a>

### 2.8 변경 요청의 공통 형식(S1 · API-POL-08·09·12~15)

S1 예약 변경 검토와 일괄 저장 준비를 검토 API와 저장 API 두 번으로 나눈다. 두 API의 요청 본문은 같다.

플랫폼 약관(API-POL-08·09)과 지자체 운영 정책(API-POL-12·13)의 검토·저장은 같은 최소 고지 기간 설정을 사용한다. 일반 변경은 `moduta.policy.notice.general-days`, 불리한 변경은 `moduta.policy.notice.adverse-days`를 적용한다. 기본값은 각각 7일(안), 30일(안)이다.

1. 화면이 변경안을 검토 API에 보낸다. 서버는 저장하지 않고 영향받는 예약, 재공지 대상, 충돌 사유를 답한다(S1 1~4단계).
2. 관리자가 `needsConfirmation = true`인 예약을 확인·수정해 `followUps`에 담고 다시 검토하거나 저장 API를 부른다.
3. 저장 API는 같은 검토를 다시 하고, 기준이 그대로이고 충돌이 없을 때만 직접 변경한 예약과 영향받은 예약을 한 트랜잭션으로 저장한다(S1 5단계). 부분 저장은 없다. 저장한 뒤에만 EV-POL-01·03·04와 EV-POL-02를 아웃박스에 넣는다.

지자체 변경(API-POL-12~15)은 검토 요청과 저장 요청마다 tenant의 F-TNT-14 지자체 최신 상태 확인([API-TNT-29](../tenant/Tenant_API명세서.md#api-tnt-29))을 한 번 부른다. `operationStatus`가 `READY`·`ACTIVE`·`PAUSED`이고 `flags.isPolicySaveAllowed`가 true일 때만 저장할 수 있다. 저장 요청의 응답으로 저장 가능 여부와 즉시 시행 여부를 정한다(R-POL-05). [API-TNT-29의 판정값](../tenant/Tenant_API명세서.md#obj-flags)에서 종료 예정 시각이 지나 `isAssetRegistrationAllowed`만 false가 되어도 현재 상태의 정책 저장 가능 여부는 바뀌지 않는다.

**공통 요청 필드**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | Idempotency-Key | string | 저장 API만 Y | 요청 고유값 | 80자 이하. 같은 계정·같은 키·같은 본문이면 처음 확정 응답, 본문이 다르면 409 `POL_KEY_CONFLICT` |
| body | action | string | Y | 작업 | `REGISTER`, `ADD`, `REPLACE`, `CANCEL` |
| body | baseVersionId | string | 조건부 | 관리자가 확인한 현재 버전(기준 버전) | 등록 이력이 없는 첫 약관만 null |
| body | baseChangeNo | integer | 조건부 | 관리자가 확인한 대상의 마지막 변경 순서 | 상세 조회의 `lastChangeNo`. 첫 약관만 null |
| body | targetReservationId | string | 조건부 | 대상 예약 | `ADD`, `REPLACE`, `CANCEL`에 필수 |
| body | effectiveAt | string | 조건부 | 시행 시각 | 예약하는 변경에 필수. 바로 시행과 `CANCEL`에는 넣지 않음. 위 최소 고지 기간 이후, 등록 뒤 90일 이내 |
| body | changeKind | string | 조건부 | 변경 구분 | `GENERAL`, `ADVERSE`. 예약하는 변경에 필수 |
| body | body | string | 조건부 | 원문 | `CANCEL` 외 필수 |
| body | summary | string | 조건부 | 변경 요약 | `CANCEL` 외 필수 |
| body | followUps | object[] | N | 영향받는 뒤 예약의 확인 결과 | 검토 응답에서 `needsConfirmation = true`인 예약 전부 |
| body | followUps[].reservationId | string | Y | 예약 번호 | 같은 대상의 유효한 예약 |
| body | followUps[].body | string | 조건부 | 검토한 원문 | 약관은 필수(중앙 MASTER가 뒤 원문을 직접 검토). 지자체 정책은 원문을 고칠 때만 |
| body | followUps[].summary | string | N | 고친 변경 요약 | 없으면 기존 요약 유지 |
| body | followUps[].changeKind | string | N | 다시 고른 변경 구분 | 재공지 대상일 때 |
| body | followUps[].effectiveAt | string | N | 조정한 시행 시각 | 재공지 대상의 고지 기간을 다시 맞출 때 |

- `ADD`는 대상 예약의 기존 변경을 유지하고 제출한 변경을 더한다. `REPLACE`는 대상 예약의 내용과 시각을 제출한 것으로 바꾼다(일부 항목만 철회할 때도 이것). `CANCEL`은 예약을 취소한다. 남은 변경이 없는 `REPLACE`는 서버가 취소로 처리한다.
- 같은 대상·같은 시각에 유효한 예약이 이미 있으면 `REGISTER`를 받지 않는다. 그 예약에 `ADD`로 보낸다(R-POL-04).
- 플랫폼 약관(API-POL-08·09)의 `ADD`는 대상 예약의 원문 전체를 공백과 줄바꿈까지 그대로 두고 그 뒤에 새 내용을 덧붙인 전체 원문을 `body`로 보낸다. 새 내용이 없거나 공백뿐인 경우, 조정한 일정에서 시행 직전의 원문으로 되돌아가는 경우도 허용하지 않는다. 기존 문구를 고치거나 중간에 삽입하거나 일부를 철회할 때는 `REPLACE`, 예약 전체를 취소할 때는 `CANCEL`을 쓴다(D-POL-24).

**공통 응답 필드**(검토 200, 저장 200)

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.documentType | string | N | `TERMS`, `LOCAL` |
| 200 | data.tenantId | string | Y | 지자체 번호. 약관이면 null |
| 200 | data.isImmediate | boolean | N | 직접 변경을 바로 시행했는지(검토에서는 바로 시행할 것인지) |
| 200 | data.lastChangeNo | integer | N | 저장 뒤 대상의 마지막 변경 순서. 검토에서는 지금 값 |
| 200 | data.isSavable | boolean | 검토만 N | 이대로 저장할 수 있는지. 저장 응답에는 없음 |
| 200 | data.conflicts | object[] | 검토만 N | 저장할 수 없는 사유. 없으면 빈 배열. 저장 응답에는 없음 |
| 200 | data.conflicts[].conflictType | string | N | 아래 표 |
| 200 | data.conflicts[].reservationId | string | Y | 관련 예약 |
| 200 | data.results | object[] | N | 직접 변경한 예약과 영향받은 예약. 시행 시각 오름차순 |
| 200 | data.results[].reservationId | string | Y | 예약 번호. 예약 없이 바로 시행한 버전은 null |
| 200 | data.results[].versionId | string | Y | 저장한 버전. 검토에서는 아직 없어 null일 수 있음 |
| 200 | data.results[].previousVersionId | string | Y | 교체·재계산 전 버전 |
| 200 | data.results[].outcome | string | N | `REGISTERED` 새로 등록, `REPLACED` 새 버전으로 교체, `RECALCULATED` 이어받은 값만 다시 계산, `CANCELLED` 취소, `KEPT` 그대로 |
| 200 | data.results[].status | string | N | 저장 뒤 버전 상태 |
| 200 | data.results[].effectiveAt | string | N | 시행 시각 |
| 200 | data.results[].changeKind | string | N | 변경 구분 |
| 200 | data.results[].changeNo | integer | Y | 이 예약에 준 변경 순서. `KEPT`와 검토에서는 null |
| 200 | data.results[].noticeAction | string | Y | 요청하는 공지 작업. `PUBLISH`, `REPLACE`, `REMOVE`. 공지가 그대로면 null |
| 200 | data.results[].isRenotice | boolean | N | 실질 변경으로 고지 기간을 다시 계산한 재공지 대상인지 |
| 200 | data.results[].minEffectiveAt | string | Y | 재공지 대상이 지켜야 하는 가장 이른 시행 시각 |
| 200 | data.results[].needsConfirmation | boolean | N | 관리자가 확인해 `followUps`에 담아야 하는지 |
| 200 | data.results[].changedItems | string[] | N | 직전 구성과 달라지는 항목. `BODY`, `FARE`, `FEE_CAP`, `THEFT_HOURS`, `LOSS_HOURS`, `REFUND`, `MONTHLY_OPERATING_HOURS`, `PRODUCTS` |
| 200 | data.results[].body · summary | string | 지자체 정책만 N | API-POL-12·13에서 재계산한 조건과 대조할 정책 원문과 요약 |
| 200 | data.results[].directChangeFields | string[] | 지자체 정책만 N | API-POL-12·13에서 직접 바꾼 개별 수치·환불 항목. [2.13](#api-pol-12) 참조 |
| 200 | data.results[].rule | object | Y | 그 시점의 운영 조건([1.3](#pol-version-fields)). 약관이면 null |
| 200 | data.results[].products | object[] | Y | 그 시점의 상품 구성([1.3](#pol-version-fields)). 약관이면 null |

**검토의 충돌 사유와 저장의 오류 코드**

검토 API는 아래 충돌을 200의 `conflicts`로 답하고, 저장 API는 같은 사유를 오류 코드로 답한다. 저장이 거절되면 기존 일정·공지·상품은 그대로다.

| conflictType | 저장 API의 응답 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| (HTTP 오류) | 409 `POL_BASE_CHANGED` | 기준 버전이나 변경 순서가 최신이 아님. 다른 관리자가 먼저 바꿨거나 검토 중 예약이 시행됨. 검토 API도 409로 답함 | S1 E1 |
| RESERVATION_INVALID | 409 `POL_RESERVATION_INVALID` | 대상 예약이 없거나 이미 시행·취소됨 | S1 E2 |
| NOTICE_PERIOD_SHORT · EFFECTIVE_AT_OUT_OF_RANGE · SAME_TIME_DUPLICATE | 409 `POL_SCHEDULE_INVALID` | 고지 기간 부족, 예약 가능 시각 밖, 같은 시각의 유효 예약 중복, 바로 시행 대상에 시행 시각을 넣었거나 예약 대상에 시행 시각이 없음 | S1 E2 |
| FOLLOW_UP_UNCONFIRMED | 409 `POL_REVIEW_INCOMPLETE` | `needsConfirmation` 예약이 `followUps`에 없거나 서버가 다시 계산한 대상과 다름(후속 원문 미확인, S1 검토 미완료) | S1 E2 |
| FEE_OUT_OF_RANGE | 409 `POL_FEE_OUT_OF_RANGE` | 도난 전환 시각까지 가능한 최대 초과 요금이 저장 범위를 초과함 | F-POL-07 E3 · S1 E2 |
| RULE_MISMATCH | 409 `POL_RULE_MISMATCH` | 제출한 조건이 직전 구성에 직접 변경을 덮어쓴 결과와 다름 | S1 E2 |
| REFUND_RULE_MISSING | 409 `POL_REFUND_RULE_REQUIRED` | 판매 상품이 있는데 환불 기준이 없음 | S1 E2 |
| PRODUCT_CODE_DUPLICATE · PRODUCT_COUNT_OUT_OF_RANGE · PRODUCT_CHANGE_CONFLICT | 409 `POL_PRODUCT_CONFLICT` | 상품 코드 중복, 활성 지자체의 판매 상품 수가 현재나 어느 예약 시점에 1~20개를 벗어남, 판매 중지할 상품의 가격 변경 예약 등 | S1 E2 |
| (HTTP 오류) | 409 `POL_TENANT_NOT_SAVABLE` | 지자체가 등록 대기·운영 종료라 정책 저장 가능이 아니오 | S1 E3 |
| (HTTP 오류) | 503 `POL_TENANT_STATUS_UNAVAILABLE` | tenant 무응답, 판정값 누락, 상태와 판정값 불일치 | S1 E3 |

<a id="api-pol-08" name="api-pol-08"></a>

### 2.9 API-POL-08 약관 변경 검토

- POST `/central/policy/terms-change-reviews` · F-POL-05 플랫폼 약관 등록·예약 관리(2단계 S1) · D-POL-05·17·24
- 중앙 MASTER만. 저장하지 않는다. tenant를 부르지 않는다. 요청과 응답은 [2.8](#pol-change-common)의 공통 형식이다.
- 약관은 자동으로 다시 계산하지 않는다. 대상 예약보다 뒤에 시행할 예약은 모두 `needsConfirmation = true`로 답하고, 중앙 MASTER가 원문을 하나씩 검토해 `followUps[].body`에 담는다(F-POL-05 A1).

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 200 | — | 일정·원문 충돌은 `conflicts`와 `isSavable = false` | F-POL-05 E1 · S1 E2 |
| 400 | POL_INVALID_INPUT | `ADD` 원문이 [2.8](#pol-change-common)의 플랫폼 약관 추가 조건을 충족하지 않음 | F-POL-05 E2 |
| 409 | POL_BASE_CHANGED | 기준 버전·변경 순서가 최신이 아님 | F-POL-05 E1 · S1 E1 |

```http
POST /central/policy/terms-change-reviews HTTP/1.1
Authorization: Bearer <access-token>
Content-Type: application/json

{
  "action": "REGISTER",
  "baseVersionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632001",
  "baseChangeNo": 1,
  "effectiveAt": "2027-01-10T00:00:00+09:00",
  "changeKind": "GENERAL",
  "body": "제1조(목적) ...",
  "summary": "고객센터 운영 시간 조항 정리",
  "followUps": []
}
```

```json
{
  "data": {
    "documentType": "TERMS",
    "tenantId": null,
    "isImmediate": false,
    "lastChangeNo": 1,
    "isSavable": true,
    "conflicts": [],
    "results": [
      {
        "reservationId": null,
        "versionId": null,
        "previousVersionId": null,
        "outcome": "REGISTERED",
        "status": "PLANNED",
        "effectiveAt": "2027-01-10T00:00:00+09:00",
        "changeKind": "GENERAL",
        "changeNo": null,
        "noticeAction": "PUBLISH",
        "isRenotice": false,
        "minEffectiveAt": null,
        "needsConfirmation": false,
        "changedItems": ["BODY"],
        "rule": null,
        "products": null
      }
    ]
  }
}
```

<a id="api-pol-09" name="api-pol-09"></a>

### 2.10 API-POL-09 약관 변경 저장

- POST `/central/policy/terms-changes` · F-POL-05 플랫폼 약관 등록·예약 관리(3단계) · D-POL-01·05·14·17·24
- 중앙 MASTER만. [2.8](#pol-change-common)의 공통 형식과 `Idempotency-Key`. 검토한 변경을 한 번에 저장하고 감사 기록(EV-POL-02)과 필요한 공지 요청(EV-POL-04)을 보낸다. 약관은 EV-POL-01·03으로 배포하지 않는다.
- 등록 이력이 없는 첫 약관(F-POL-05 A2)은 `action = REGISTER`, `baseVersionId`·`baseChangeNo`·`effectiveAt`·`changeKind` 없이 보낸다. 서버가 `changeKind = INITIAL`로 바로 시행하고 감사 기록만 남긴다(공지 요청 없음).

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | POL_INVALID_INPUT | `ADD` 원문이 [2.8](#pol-change-common)의 플랫폼 약관 추가 조건을 충족하지 않음 | F-POL-05 E2 |
| 409 | POL_BASE_CHANGED | 기준 버전·변경 순서가 최신이 아님. 첫 약관 요청인데 등록 이력이 있음 | F-POL-05 E1 · S1 E1 |
| 409 | POL_RESERVATION_INVALID | 대상 예약이 없거나 이미 시행·취소됨 | F-POL-05 E1 |
| 409 | POL_SCHEDULE_INVALID | 고지 기간·예약 가능 시각 위반, 같은 시각 중복 | F-POL-05 E1 |
| 409 | POL_REVIEW_INCOMPLETE | 후속 원문 미확인 | F-POL-05 E1 |
| 409 | POL_KEY_CONFLICT | 같은 키에 다른 본문 | F-POL-05 기본 흐름 3 |

```http
POST /central/policy/terms-changes HTTP/1.1
Authorization: Bearer <access-token>
Idempotency-Key: 0193d4e7-1da0-7fa4-a501-f4c7b1632070
Content-Type: application/json

{
  "action": "REGISTER",
  "baseVersionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632001",
  "baseChangeNo": 1,
  "effectiveAt": "2027-01-10T00:00:00+09:00",
  "changeKind": "GENERAL",
  "body": "제1조(목적) ...",
  "summary": "고객센터 운영 시간 조항 정리",
  "followUps": []
}
```

```json
{
  "data": {
    "documentType": "TERMS",
    "tenantId": null,
    "isImmediate": false,
    "lastChangeNo": 2,
    "results": [
      {
        "reservationId": "0193d4e7-1da0-7fa4-a501-f4c7b1632060",
        "versionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632002",
        "previousVersionId": null,
        "outcome": "REGISTERED",
        "status": "PLANNED",
        "effectiveAt": "2027-01-10T00:00:00+09:00",
        "changeKind": "GENERAL",
        "changeNo": 2,
        "noticeAction": "PUBLISH",
        "isRenotice": false,
        "minEffectiveAt": null,
        "needsConfirmation": false,
        "changedItems": ["BODY"],
        "rule": null,
        "products": null
      }
    ]
  }
}
```

<a id="api-pol-10" name="api-pol-10"></a>

### 2.11 API-POL-10 관리자 지자체 정책 버전 목록

- GET `/admin/policy/policy-versions` · F-POL-06 관리자 약관·운영 정책 이력 조회 · R-POL-01
- 지자체 MASTER·GENERAL. 자기 지자체(`X-User-Tenant-ID`)의 운영 정책만 준다. 요청과 응답은 API-POL-06과 같고 응답 줄마다 `tenantId`가 더해진다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| query | status | string | N | 상태 | `PLANNED`, `ACTIVE`, `PAST`, `CANCELLED`. 없으면 전체 |
| query | size | integer | N | 페이지 크기 | 1~100, 기본 20 |
| query | cursor | string | N | 다음 페이지 커서 | 서버가 준 값 그대로 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data[].versionId | string | N | 버전 번호 |
| 200 | data[].tenantId | string | N | 지자체 번호 |
| 200 | data[].reservationId | string | Y | 예약 번호 |
| 200 | data[].status | string | N | 버전 상태 |
| 200 | data[].isCurrent | boolean | N | 지금 적용하는 버전인지 |
| 200 | data[].changeKind | string | N | 변경 구분 |
| 200 | data[].effectiveAt | string | N | 시행 시각 |
| 200 | data[].summary | string | N | 변경 요약 |
| 200 | data[].registeredBy | string | Y | 등록자 계정 번호. 기본 정책은 null |
| 200 | data[].changeNo | integer | N | 그 버전의 마지막 변경 순서 |
| 200 | data[].cancelledAt | string | Y | 취소 시각 |
| 200 | page.nextCursor | string | Y | 마지막이면 null |
| 200 | page.size | integer | N | 적용한 크기 |

조건에 맞는 버전이 없으면 빈 목록을 반환한다.

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | POL_INVALID_INPUT | 상태·페이지 크기·커서가 유효하지 않음 | F-POL-06 E2. 조건을 고쳐 다시 조회 |
| 403 | POL_FORBIDDEN | 소속 지자체의 정책 조회 범위를 벗어남 | F-POL-06 E1, R-POL-01 |

```http
GET /admin/policy/policy-versions?size=20 HTTP/1.1
Authorization: Bearer <access-token>
```

```json
{
  "data": [
    {
      "versionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632011",
      "tenantId": "001",
      "reservationId": null,
      "status": "ACTIVE",
      "isCurrent": true,
      "changeKind": "INITIAL",
      "effectiveAt": "2026-12-01T00:00:00+09:00",
      "summary": "최초 운영 정책",
      "registeredBy": null,
      "changeNo": 1,
      "cancelledAt": null
    }
  ],
  "page": { "nextCursor": null, "size": 20 }
}
```

<a id="api-pol-11" name="api-pol-11"></a>

### 2.12 API-POL-11 관리자 지자체 정책 버전 상세

- GET `/admin/policy/policy-versions/{versionId}` · F-POL-06 관리자 약관·운영 정책 이력 조회 · R-POL-01
- 지자체 MASTER·GENERAL. 그 버전의 요금 항목, 요금 상한, 도난·분실 기준, 환불 기준, 월별 운영시간·휴무와 판매 중·판매 중지 상품 구성을 함께 준다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | versionId | string | Y | 버전 번호 | UUIDv7 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.versionId | string | N | 버전 번호 |
| 200 | data.tenantId | string | N | 지자체 번호 |
| 200 | data.reservationId | string | Y | 예약 번호 |
| 200 | data.status | string | N | 버전 상태 |
| 200 | data.isCurrent | boolean | N | 지금 적용하는 버전인지 |
| 200 | data.changeKind | string | N | 변경 구분 |
| 200 | data.effectiveAt | string | N | 시행 시각 |
| 200 | data.body | string | N | 원문 |
| 200 | data.summary | string | N | 변경 요약 |
| 200 | data.registeredBy | string | Y | 등록자 계정 번호 |
| 200 | data.changeNo | integer | N | 그 버전의 마지막 변경 순서 |
| 200 | data.previousVersionId | string | Y | 교체·재계산 전 버전 |
| 200 | data.cancelledAt | string | Y | 취소 시각 |
| 200 | data.cancelReason | string | Y | 취소 근거(철회·교체·운영 종료) |
| 200 | data.directChangeItems | string[] | N | 이 예약에서 직접 바꾼 항목. `FARE`, `FEE_CAP`, `THEFT_HOURS`, `LOSS_HOURS`, `REFUND`, `MONTHLY_OPERATING_HOURS`, `PRODUCTS`. 없으면 빈 배열 |
| 200 | data.directChangeFields | string[] | N | 직접 바꾼 개별 수치·환불 항목. 과거 기록에 없으면 빈 배열 |
| 200 | data.directChangeMonths | integer[] | N | 이 예약에서 운영시간·휴무를 직접 바꾼 달. 설정을 해제한 달도 포함한다. 없으면 빈 배열 |
| 200 | data.rule | object | N | 운영 조건([1.3](#pol-version-fields)) |
| 200 | data.products | object[] | N | 상품 구성 전체. `STOPPED` 포함 |
| 200 | data.lastChangeNo | integer | N | 그 지자체 대상의 마지막 변경 순서 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 404 | POL_VERSION_NOT_FOUND | 없는 버전이거나 다른 지자체의 버전 또는 플랫폼 약관. 다른 지자체의 버전과 플랫폼 약관은 EV-POL-02에 접근 거부로 남김 | F-POL-06 E1 |

```http
GET /admin/policy/policy-versions/0193d4e7-1da0-7fa4-a501-f4c7b1632011 HTTP/1.1
Authorization: Bearer <access-token>
```

```json
{
  "data": {
    "versionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632011",
    "tenantId": "001",
    "reservationId": null,
    "status": "ACTIVE",
    "isCurrent": true,
    "changeKind": "GENERAL",
    "effectiveAt": "2026-12-01T00:00:00+09:00",
    "body": "제1조(목적) ...",
    "summary": "요금 항목과 환불 기준, 1월 운영시간 등록",
    "registeredBy": "0193d4e7-1da0-7fa4-a501-f4c7b1632091",
    "changeNo": 2,
    "previousVersionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632010",
    "cancelledAt": null,
    "cancelReason": null,
    "directChangeItems": ["FARE", "REFUND", "MONTHLY_OPERATING_HOURS"],
    "directChangeFields": ["chargeUnitMinutes", "unitFee", "graceMinutes", "refundDays", "refundType"],
    "directChangeMonths": [1],
    "rule": {
      "chargeUnitMinutes": 5,
      "unitFee": 200,
      "graceMinutes": 5,
      "feeCap": null,
      "theftHours": 4,
      "lossHours": 24,
      "monthlyOperatingHours": [{"month": 1, "startTime": "07:00", "endTime": "20:00"}],
      "refundDays": 7,
      "refundType": "NONE"
    },
    "products": [],
    "lastChangeNo": 2
  }
}
```

<a id="api-pol-12" name="api-pol-12"></a>

### 2.13 API-POL-12 지자체 운영 정책 변경 검토

- POST `/admin/policy/policy-change-reviews` · F-POL-07 지자체 운영 정책 등록·예약 관리(2단계 S1) · D-POL-05·06·12·17
- 지자체 MASTER·GENERAL, 자기 지자체만. 저장하지 않는다. [2.8](#pol-change-common)의 공통 형식에 아래 필드가 더해진다.
- 서버는 직전 구성에 각 예약이 직접 지정한 값만 덮어써 뒤 예약을 시행 순서대로 다시 계산한다. 앞 예약을 취소해도 취소한 값이 뒤 예약에 되살아나지 않는다. 같은 시각의 상품 변경(F-POL-08 이용권 상품 일괄 변경으로 넣은 것)은 같은 예약에 함께 남는다.
- 서버가 `directChangeItems`와 직전 조건을 대조해 `directChangeFields`를 계산한다. `FARE`는 `chargeUnitMinutes`·`unitFee`·`graceMinutes`, `REFUND`는 `refundDays`·`refundType` 중 실제 바꾼 값만 고정한다. `feeCap`·`theftHours`·`lossHours`는 각각 지정한 항목을 기록한다. 예를 들어 뒤 예약이 유예시간만 바꾸면 앞의 요금 인상을 취소해도 기존 단위 요금이 유지된다.
- 후속 예약에서 이어받은 조건만 달라져도 `needsConfirmation`이 true다. 관리자는 검토 결과의 원문·요약을 대조한다. 그대로 쓰면 `followUps`에 예약 번호만 보내고 기존 공지를 유지한다. 문구를 고치면 같은 요청에서 원문·요약을 제출하고 새 버전으로 교체·재공지한다. 이때 고지 기간을 다시 확인한다. 시행 시각 조정은 조정 전 일정에서도 영향을 받는 예약에 한한다. `ADD`는 앞 예약과 값이 같아져도 대상 예약의 기존 직접 지정을 유지한다.
- 직접 변경하거나 재계산한 버전은 도난 전환까지의 초과 시간(`theftHours × 60`분)이 유예시간 이하면 0원이다. 넘으면 전체 초과 시간을 과금 단위로 나눠 올림한 뒤 단위 요금을 곱하고 상한이 있으면 적용한다. 결과가 2,147,483,647원을 넘으면 검토 단계부터 충돌로 표시한다.
- `MONTHLY_OPERATING_HOURS`를 직접 변경하면 `directChangeMonths`에 지정한 달만 바꾼다. 이 중 `rule.monthlyOperatingHours`에서 `isClosed`가 `true`인 달은 휴무로 지정하고, 배열에서 뺀 달은 24시간 운영으로 되돌린다. 나머지 달은 직전 구성에서 이어받는다. 요청에 적은 변경 후 전체 시간표가 재계산한 결과와 다르면 검토는 `RULE_MISMATCH`, 저장은 `POL_RULE_MISMATCH`로 답한다.
- 운영시간·휴무를 바꾸지 않는 기존 요청은 `rule.monthlyOperatingHours`를 생략할 수 있다. 이때는 기존 시간표를 유지한다. 교체 요청에서 요금 등 다른 항목을 모두 철회해도 대상 예약의 운영시간·휴무 직접 변경 월과 해제 내역을 유지한다. 기존 예약과 변경 내용, 원문, 요약, 시행 시각이 모두 같으면 `KEPT`로 답하며 다시 공지하지 않는다. 예를 들어 1월의 설정을 해제하고 7월의 설정을 유지하려면 `directChangeMonths`에 `[1]`을 넣고, 전체 시간표에는 7월 등 남길 설정을 모두 넣는다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| body | directChangeItems | string[] | 조건부 | 이번에 직접 바꾸는 항목 | `CANCEL` 외 필수. `FARE`, `FEE_CAP`, `THEFT_HOURS`, `LOSS_HOURS`, `REFUND`, `MONTHLY_OPERATING_HOURS` |
| body | directChangeMonths | integer[] | 조건부 | 운영시간·휴무를 직접 바꿀 달 | `MONTHLY_OPERATING_HOURS`를 직접 바꿀 때만 필수. 1~12의 정수를 중복 없이 한 개 이상 지정 |
| body | rule | object | 조건부 | 시행 시점의 운영 조건 전체 | `CANCEL` 외 필수. [1.3](#pol-version-fields)의 요금 항목~월별 운영시간·휴무 |
| body | rule.chargeUnitMinutes · unitFee · graceMinutes | integer | Y | 요금 항목 | 셋 다 필수(관리자 등록에서는 비울 수 없음) |
| body | rule.feeCap | integer | N | 요금 상한 | null이면 상한 없음 |
| body | rule.theftHours | integer | Y | 도난 기준 | 1 이상 |
| body | rule.lossHours | integer | Y | 분실 기준 | 1~72 |
| body | rule.refundDays · refundType | integer · string | 조건부 | 환불 기준 | 그 시점에 판매 상품이 있으면 필수 |
| body | rule.monthlyOperatingHours | object[] | 조건부 | 변경 후 전체 시간표 | `MONTHLY_OPERATING_HOURS`를 직접 바꾸면 필수. [1.3](#pol-version-fields)의 형식을 따른다. `null`은 허용하지 않는다 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 200 | — | 일정·조건 충돌은 `conflicts`와 `isSavable = false` | F-POL-07 E3 · S1 E2 |
| 200 | — | 최신 상태가 준비면 `isImmediate = true`(바로 시행 예정) | F-POL-07 A1 |
| 400 | POL_INVALID_INPUT | 분실 기준이 1~72시간 밖, 요금 항목 일부만 있음, 운영시간 변경에 필요한 배열 누락, 잘못된 월·시각·휴무 값이나 중복 월, 휴무와 시각의 동시 지정 | F-POL-07 E3 |
| 409 | POL_BASE_CHANGED | 기준 버전·변경 순서가 최신이 아님 | F-POL-07 E3 · S1 E1 |
| 409 | POL_TENANT_NOT_SAVABLE | 등록 대기·운영 종료 | F-POL-07 E1 · S1 E3 |
| 503 | POL_TENANT_STATUS_UNAVAILABLE | tenant 무응답·판정값 누락·모순 | F-POL-07 E2 · S1 E3 |

```http
POST /admin/policy/policy-change-reviews HTTP/1.1
Authorization: Bearer <access-token>
Content-Type: application/json

{
  "action": "REGISTER",
  "baseVersionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632011",
  "baseChangeNo": 2,
  "effectiveAt": "2027-01-20T00:00:00+09:00",
  "changeKind": "ADVERSE",
  "body": "7월은 06시부터 23시까지 운영하고 12월에는 신규 대여를 쉽니다. 초과 요금은 5분당 300원입니다.",
  "summary": "초과 요금 단위 요금 200원에서 300원으로 변경, 7월 운영시간 설정, 12월 휴무",
  "directChangeItems": ["FARE", "MONTHLY_OPERATING_HOURS"],
  "directChangeMonths": [7, 12],
  "rule": {
    "chargeUnitMinutes": 5,
    "unitFee": 300,
    "graceMinutes": 5,
    "feeCap": null,
    "theftHours": 4,
    "lossHours": 24,
    "monthlyOperatingHours": [
      {"month": 1, "startTime": "07:00", "endTime": "20:00"},
      {"month": 7, "startTime": "06:00", "endTime": "23:00"},
      {"month": 12, "isClosed": true}
    ],
    "refundDays": 7,
    "refundType": "NONE"
  },
  "followUps": []
}
```

```json
{
  "data": {
    "documentType": "LOCAL",
    "tenantId": "001",
    "isImmediate": false,
    "lastChangeNo": 2,
    "isSavable": true,
    "conflicts": [],
    "results": [
      {
        "reservationId": null,
        "versionId": null,
        "previousVersionId": null,
        "outcome": "REGISTERED",
        "status": "PLANNED",
        "effectiveAt": "2027-01-20T00:00:00+09:00",
        "changeKind": "ADVERSE",
        "changeNo": null,
        "noticeAction": "PUBLISH",
        "isRenotice": false,
        "minEffectiveAt": null,
        "needsConfirmation": false,
        "changedItems": ["BODY", "FARE", "MONTHLY_OPERATING_HOURS"],
        "body": "7월은 06시부터 23시까지 운영하고 12월에는 신규 대여를 쉽니다. 초과 요금은 5분당 300원입니다.",
        "summary": "초과 요금 단위 요금 200원에서 300원으로 변경, 7월 운영시간 설정, 12월 휴무",
        "directChangeFields": ["unitFee"],
        "rule": {
          "chargeUnitMinutes": 5,
          "unitFee": 300,
          "graceMinutes": 5,
          "feeCap": null,
          "theftHours": 4,
          "lossHours": 24,
          "monthlyOperatingHours": [
            {"month": 1, "startTime": "07:00", "endTime": "20:00"},
            {"month": 7, "startTime": "06:00", "endTime": "23:00"},
            {"month": 12, "isClosed": true}
          ],
          "refundDays": 7,
          "refundType": "NONE"
        },
        "products": []
      }
    ]
  }
}
```

<a id="api-pol-13" name="api-pol-13"></a>

### 2.14 API-POL-13 지자체 운영 정책 변경 저장

- POST `/admin/policy/policy-changes` · F-POL-07 지자체 운영 정책 등록·예약 관리(3~4단계) · D-POL-05·06·08·11·12·14·15·17
- 지자체 MASTER·GENERAL, 자기 지자체만. 요청은 API-POL-12와 같고 `Idempotency-Key`가 더해진다. 응답은 [2.8](#pol-change-common)의 공통 형식이다.
- 저장 직전에 tenant의 F-TNT-14 지자체 최신 상태 확인(API-TNT-29)을 한 번 부른다. 준비·활성·운영 중지이고 정책 저장 가능(`flags.isPolicySaveAllowed`)이 예일 때만 저장한다. 최신 상태가 준비면 바로 시행하고(F-POL-07 A1), 검토 뒤 준비에서 활성으로 바뀌었으면 바로 시행하지 않으므로 시행 시각이 없는 요청은 `POL_SCHEDULE_INVALID`다.
- 저장한 트랜잭션에서 새 버전과 재계산한 버전마다 EV-POL-01, 취소·교체한 버전마다 EV-POL-03, 공지가 달라지는 예약마다 EV-POL-04, 관리자 변경마다 EV-POL-02를 아웃박스에 넣는다. 바로 시행 자체로는 공지를 요청하지 않는다.

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | POL_INVALID_INPUT | 분실 기준이 1~72시간 밖, 요금 항목 일부만 있음, 운영시간 변경에 필요한 배열 누락, 잘못된 월·시각·휴무 값이나 중복 월, 휴무와 시각의 동시 지정 | F-POL-07 E3 |
| 409 | POL_TENANT_NOT_SAVABLE | 등록 대기·운영 종료. 거절 | F-POL-07 E1 |
| 503 | POL_TENANT_STATUS_UNAVAILABLE | tenant 무응답·판정값 누락·상태와 판정값 불일치. 저장하지 않고 잠시 후 다시 | F-POL-07 E2 |
| 409 | POL_BASE_CHANGED | 기준이 바뀜(저장 전 선행 변경 포함) | F-POL-07 E3 · S1 E1 |
| 409 | POL_RESERVATION_INVALID | 대상 예약이 없거나 이미 시행·취소됨 | F-POL-07 E3 |
| 409 | POL_SCHEDULE_INVALID | 예약 충돌, 고지 기간 부족, 예약 가능 시각 밖 | F-POL-07 E3 |
| 409 | POL_REFUND_RULE_REQUIRED | 판매 상품이 있는데 환불 기준이 없음 | F-POL-07 E3 |
| 409 | POL_PRODUCT_CONFLICT | 활성 지자체의 판매 상품 수가 1~20개를 벗어나거나 같은 예약의 상품 변경이 충돌함 | F-POL-07 S1 E2 |
| 409 | POL_FEE_OUT_OF_RANGE | 도난 전환까지의 최대 초과 요금이 저장 범위를 초과함 | F-POL-07 E3 |
| 409 | POL_RULE_MISMATCH | 제출한 조건이 재계산 결과와 다름 | F-POL-07 E3 |
| 409 | POL_REVIEW_INCOMPLETE | S1 검토 미완료(`followUps` 누락·불일치) | F-POL-07 E3 |
| 409 | POL_KEY_CONFLICT | 같은 키에 다른 본문 | F-POL-07 기본 흐름 3 |

```http
POST /admin/policy/policy-changes HTTP/1.1
Authorization: Bearer <access-token>
Idempotency-Key: 0193d4e7-1da0-7fa4-a501-f4c7b1632071
Content-Type: application/json

{
  "action": "CANCEL",
  "baseVersionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632011",
  "baseChangeNo": 3,
  "targetReservationId": "0193d4e7-1da0-7fa4-a501-f4c7b1632061",
  "followUps": []
}
```

```json
{
  "data": {
    "documentType": "LOCAL",
    "tenantId": "001",
    "isImmediate": false,
    "lastChangeNo": 4,
    "results": [
      {
        "reservationId": "0193d4e7-1da0-7fa4-a501-f4c7b1632061",
        "versionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632012",
        "previousVersionId": null,
        "outcome": "CANCELLED",
        "status": "CANCELLED",
        "effectiveAt": "2027-01-20T00:00:00+09:00",
        "changeKind": "ADVERSE",
        "changeNo": 4,
        "noticeAction": "REMOVE",
        "isRenotice": false,
        "minEffectiveAt": null,
        "needsConfirmation": false,
        "changedItems": [],
        "body": "7월은 06시부터 23시까지 운영하고 12월에는 신규 대여를 쉽니다. 초과 요금은 5분당 300원입니다.",
        "summary": "초과 요금 단위 요금 200원에서 300원으로 변경, 7월 운영시간 설정, 12월 휴무",
        "directChangeFields": ["unitFee"],
        "rule": {
          "chargeUnitMinutes": 5,
          "unitFee": 300,
          "graceMinutes": 5,
          "feeCap": null,
          "theftHours": 4,
          "lossHours": 24,
          "monthlyOperatingHours": [
            {"month": 1, "startTime": "07:00", "endTime": "20:00"},
            {"month": 7, "startTime": "06:00", "endTime": "23:00"},
            {"month": 12, "isClosed": true}
          ],
          "refundDays": 7,
          "refundType": "NONE"
        },
        "products": []
      }
    ]
  }
}
```

<a id="api-pol-14" name="api-pol-14"></a>

### 2.15 API-POL-14 이용권 상품 변경 검토

- POST `/admin/policy/product-change-reviews` · F-POL-08 이용권 상품 일괄 변경(2단계 S1) · D-POL-04·08·17·19
- 지자체 MASTER·GENERAL, 자기 지자체만. 저장하지 않는다. [2.8](#pol-change-common)의 공통 형식에서 `body`, `summary`는 예약하는 변경에만 필수이고, 아래 필드가 더해진다.
- 바로 시행할지 예약할지는 서버가 R-POL-04로 정해 `isImmediate`로 답한다. 준비 상태이거나, 기존 예약을 바꾸지 않고 상품 추가·판매 중지만 하면 바로 시행한다. 준비 외 상태에서 판매 중 상품의 가격·조건을 바꾸면 제출한 전체 구성을 예약 대상으로 본다(F-POL-08 A1).
- 현재 API-POL-14·15는 준비 외 상태에서 판매 재개만 요청해도 예약으로 처리한다. 활성 지자체에서는 즉시 시행할 때도 변경 전·직후와 이후 각 예약의 판매 수를 검사한다. 변경 전부터 1~20개를 벗어나면 `PRODUCT_COUNT_OUT_OF_RANGE`로 저장할 수 없다. [판매 재개와 판매 수 복구 기준은 협의 중이다](Policy_기능명세서.md#pol-open).
- 바로 시행할 때 원문과 요약을 생략하면 현재 값을 유지한다. 상품 구성에 변경이 없는 `REGISTER`는 `PRODUCT_CHANGE_CONFLICT`로 거절한다. 예약할 때는 시행 직전 구성과 비교해 각 상품에서 직접 바꾼 필드만 기록한다. 앞 예약이 바뀌어도 뒤 예약에서 직접 정한 값은 유지한다.
- 같은 시각의 정책 변경을 유지하면서 상품 변경만 철회하려면 `REPLACE`로 시행 직전의 상품 구성을 보낸다. 남은 변경이 없으면 예약을 취소한다. `CANCEL`은 정책 변경까지 포함한 예약 전체를 취소한다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| body | products | object[] | 조건부 | 변경 뒤의 상품 구성 전체 | `CANCEL` 외 필수. [1.3](#pol-version-fields)의 `products`. 기존 상품 코드를 빼면 `PRODUCT_CHANGE_CONFLICT`(상품은 지우지 않고 `STOPPED`로 둔다) |
| body | products[].productCode | string | Y | 상품 코드 | 40자 이하. 구성 안에서 중복 불가 |
| body | products[].productName | string | Y | 상품 이름 | 100자 이하 |
| body | products[].productType | string | Y | 상품 종류 | 대문자 업무 코드 |
| body | products[].price | integer | Y | 가격(원) | 0 이상 |
| body | products[].rideMinutes | integer | Y | 1회 이용 시간(분) | 1 이상 |
| body | products[].validityDays | integer | Y | 유효기간(일) | 1 이상. 시작 기준은 바꿀 수 없음 |
| body | products[].saleStatus | string | Y | 판매 상태 | `SELLING`, `STOPPED` |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 200 | — | 상품·시각 충돌은 `conflicts`와 `isSavable = false` | F-POL-08 E1 · S1 E2 |
| 200 | — | 환불 기준이 없는 버전에 판매 상품을 두려 하면 `REFUND_RULE_MISSING` | F-POL-08 E2 |
| 200 | — | 예약 대상이면 `isImmediate = false` | F-POL-08 A1 |
| 409 | POL_BASE_CHANGED | 기준 버전·변경 순서가 최신이 아님 | F-POL-08 E1 · S1 E1 |
| 409 | POL_TENANT_NOT_SAVABLE | 등록 대기·운영 종료 | F-POL-08 E3 · S1 E3 |
| 503 | POL_TENANT_STATUS_UNAVAILABLE | tenant 무응답·판정값 누락·모순 | F-POL-08 E3 · S1 E3 |

```http
POST /admin/policy/product-change-reviews HTTP/1.1
Authorization: Bearer <access-token>
Content-Type: application/json

{
  "action": "REGISTER",
  "baseVersionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632011",
  "baseChangeNo": 2,
  "products": [
    {
      "productCode": "PASS_1DAY",
      "productName": "1일권",
      "productType": "DAY",
      "price": 1000,
      "rideMinutes": 60,
      "validityDays": 1,
      "saleStatus": "SELLING"
    }
  ],
  "followUps": []
}
```

```json
{
  "data": {
    "documentType": "LOCAL",
    "tenantId": "001",
    "isImmediate": true,
    "lastChangeNo": 2,
    "isSavable": true,
    "conflicts": [],
    "results": [
      {
        "reservationId": null,
        "versionId": null,
        "previousVersionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632011",
        "outcome": "REGISTERED",
        "status": "ACTIVE",
        "effectiveAt": "2026-12-19T11:00:00+09:00",
        "changeKind": "GENERAL",
        "changeNo": null,
        "noticeAction": null,
        "isRenotice": false,
        "minEffectiveAt": null,
        "needsConfirmation": false,
        "changedItems": ["PRODUCTS"],
        "rule": {
          "chargeUnitMinutes": 5,
          "unitFee": 200,
          "graceMinutes": 5,
          "feeCap": null,
          "theftHours": 4,
          "lossHours": 24,
          "monthlyOperatingHours": [{"month": 1, "startTime": "07:00", "endTime": "20:00"}],
          "refundDays": 7,
          "refundType": "NONE"
        },
        "products": [
          {
            "productCode": "PASS_1DAY",
            "productName": "1일권",
            "productType": "DAY",
            "price": 1000,
            "rideMinutes": 60,
            "validityDays": 1,
            "saleStatus": "SELLING"
          }
        ]
      }
    ]
  }
}
```

<a id="api-pol-15" name="api-pol-15"></a>

### 2.16 API-POL-15 이용권 상품 변경 저장

- POST `/admin/policy/product-changes` · F-POL-08 이용권 상품 일괄 변경(3~4단계) · D-POL-04·05·08·11·14·15·17
- 지자체 MASTER·GENERAL, 자기 지자체만. 요청은 API-POL-14와 같고 `Idempotency-Key`가 더해진다. 응답은 [2.8](#pol-change-common)의 공통 형식이다.
- 판매 수와 판매 재개는 [API-POL-14](#api-pol-14)와 같은 기준으로 다시 검사한다. 판매 수 위반이면 `POL_PRODUCT_CONFLICT`로 전체를 거절하고 기존 버전·예약과 공지를 유지한다.
- 저장 직전에 tenant의 F-TNT-14 지자체 최신 상태 확인(API-TNT-29)을 한 번 부른다. 바로 시행이면 같은 시점의 정책 조건을 유지한 새 버전을 시행 중으로 저장하고, 이후 모든 예약에도 상품 변경을 반영해 함께 저장한다. 바뀐 버전마다 EV-POL-01을 변경 순서대로 보낸다. 취소·교체는 EV-POL-03, 공지 변경은 EV-POL-04, 감사 기록은 EV-POL-02다.

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 409 | POL_BASE_CHANGED | 기준이 바뀜(저장 전 선행 변경 포함) | F-POL-08 E1 · S1 E1 |
| 409 | POL_PRODUCT_CONFLICT | 상품 코드 중복, 판매 상품 수 위반, 판매 중지할 상품의 가격 변경 예약 등 충돌 미해결. 전체 거절 | F-POL-08 E1 |
| 409 | POL_SCHEDULE_INVALID | 시행 시각 위반, 같은 시각 중복 | F-POL-08 E1 |
| 409 | POL_RESERVATION_INVALID | 대상 예약이 없거나 이미 시행·취소됨 | F-POL-08 E1 |
| 409 | POL_REVIEW_INCOMPLETE | S1 검토 미완료 | F-POL-08 E1 |
| 409 | POL_REFUND_RULE_REQUIRED | 판매할 상품의 환불 기준이 없음. 판매를 시작하지 않음. API-POL-13으로 먼저 정함 | F-POL-08 E2 |
| 409 | POL_TENANT_NOT_SAVABLE | 정책 저장 불가. 거절 | F-POL-08 E3 |
| 503 | POL_TENANT_STATUS_UNAVAILABLE | tenant 무응답·판정값 누락·상태와 판정값 불일치. 저장하지 않고 다시 요청 | F-POL-08 E3 |
| 409 | POL_KEY_CONFLICT | 같은 키에 다른 본문 | F-POL-08 기본 흐름 3 |

```http
POST /admin/policy/product-changes HTTP/1.1
Authorization: Bearer <access-token>
Idempotency-Key: 0193d4e7-1da0-7fa4-a501-f4c7b1632072
Content-Type: application/json

{
  "action": "REGISTER",
  "baseVersionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632011",
  "baseChangeNo": 2,
  "products": [
    {
      "productCode": "PASS_1DAY",
      "productName": "1일권",
      "productType": "DAY",
      "price": 1000,
      "rideMinutes": 60,
      "validityDays": 1,
      "saleStatus": "SELLING"
    }
  ],
  "followUps": []
}
```

```json
{
  "data": {
    "documentType": "LOCAL",
    "tenantId": "001",
    "isImmediate": true,
    "lastChangeNo": 3,
    "results": [
      {
        "reservationId": null,
        "versionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632013",
        "previousVersionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632011",
        "outcome": "REGISTERED",
        "status": "ACTIVE",
        "effectiveAt": "2026-12-19T11:00:00+09:00",
        "changeKind": "GENERAL",
        "changeNo": 3,
        "noticeAction": null,
        "isRenotice": false,
        "minEffectiveAt": null,
        "needsConfirmation": false,
        "changedItems": ["PRODUCTS"],
        "rule": {
          "chargeUnitMinutes": 5,
          "unitFee": 200,
          "graceMinutes": 5,
          "feeCap": null,
          "theftHours": 4,
          "lossHours": 24,
          "monthlyOperatingHours": [{"month": 1, "startTime": "07:00", "endTime": "20:00"}],
          "refundDays": 7,
          "refundType": "NONE"
        },
        "products": [
          {
            "productCode": "PASS_1DAY",
            "productName": "1일권",
            "productType": "DAY",
            "price": 1000,
            "rideMinutes": 60,
            "validityDays": 1,
            "saleStatus": "SELLING"
          }
        ]
      }
    ]
  }
}
```

<a id="api-pol-21" name="api-pol-21"></a>

### 2.17 API-POL-21 이관 정책 비교 조회

- GET `/admin/policy/imports/latest` · F-POL-17 · R-POL-07, D-POL-22·23
- 관할 지자체 MASTER·GENERAL이 준비 상태 사본에서만 최신 원본과 현재 시행 중인 버전을 비교한다. 초안 조회로 시행·공지·사본 배포가 발생하지 않는다. 편집 중 변경은 화면에만 둔다.
- 기관별 시간표 후보는 [API-POL-20](#api-pol-20)의 `sources[].rule.monthlyOperatingHours`를 그대로 보여 준다. 후보가 없으면 `issues`의 사유와 함께 미제공 또는 변환 불가로 표시한다. 이때 현재 정책의 시간표나 빈 배열로 채우지 않는다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-ID | string | Y | 담당자 계정 번호 | 공통 규격 2·3장 |
| header | X-User-Role | string | Y | TENANT_MASTER 또는 TENANT_GENERAL | 공통 규격 2·3장 |
| header | X-User-Tenant-ID | string | Y | 소속 지자체 | 공통 규격 2·3장 |
| header | X-Session-ID | string | Y | 일반 세션 | 공통 규격 2·3장 |
| header | X-Request-ID | string | Y | 추적 번호 UUIDv7 | 공통 규격 2·3장 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.sourceRevision | integer | N | 최신 원본 차수 |
| 200 | data.importStatus | string | N | PENDING 검토 대기 또는 CONFIRMED 확정 |
| 200 | data.sources[] | array | N | API-POL-20의 기관별 자료 |
| 200 | data.baseVersionId | string | N | 현재 시행 버전 |
| 200 | data.baseChangeNo | integer | N | 지자체 최신 정책 변경 순서 |
| 200 | data.current | object | N | 현재 body, rule, products(1.3). `rule.monthlyOperatingHours`는 현재 적용 중인 전체 시간표 |
| 200 | data.reviewKeys[] | array | N | 필수 REFUND·THEFT·LOSS 및 sources[].issues의 고유 키 |
| 200 | data.confirmedVersionId | string | Y | 해당 차수를 확정한 시행 버전. 미확정은 null |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 403 | POL_FORBIDDEN | 관할 밖 접근 | F-POL-17 E1 |
| 404 | POL_IMPORT_NOT_FOUND | 초안·기본 정책 미수신 또는 준비 단계가 아님 | F-POL-17 E1 |

```http
GET /admin/policy/imports/latest HTTP/1.1
X-User-ID: mgr1
X-User-Role: TENANT_MASTER
X-User-Tenant-ID: 001
X-Session-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1631000
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1631021
```

```json
{
  "data": {
    "sourceRevision": 3,
    "baseVersionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632013",
    "baseChangeNo": 1,
    "importStatus": "PENDING",
    "sources": [
      {
        "legacyOrgId": "ORG1",
        "sourceSystemId": "SYS1",
        "sourceRef": "REF1",
        "referenceText": "기본 60분, 12월 신규 대여 휴무",
        "rule": {
          "chargeUnitMinutes": 10,
          "unitFee": 200,
          "graceMinutes": 5,
          "feeCap": null,
          "theftHours": 4,
          "lossHours": 24,
          "monthlyOperatingHours": [{"month": 12, "isClosed": true}],
          "refundDays": 7,
          "refundType": "PRORATED"
        },
        "products": [
          {
            "productCode": "DAY",
            "productName": "일일권",
            "productType": "DAY",
            "price": 1000,
            "rideMinutes": 60,
            "validityDays": 1,
            "saleStatus": "SELLING"
          }
        ],
        "issues": []
      }
    ],
    "current": {
      "body": "기본 정책",
      "rule": {
        "chargeUnitMinutes": null,
        "unitFee": null,
        "graceMinutes": null,
        "feeCap": null,
        "theftHours": 4,
        "lossHours": 24,
        "monthlyOperatingHours": [],
        "refundDays": null,
        "refundType": null
      },
      "products": []
    },
    "reviewKeys": [
      "REFUND",
      "THEFT",
      "LOSS"
    ],
    "confirmedVersionId": null
  }
}
```

<a id="api-pol-22" name="api-pol-22"></a>

### 2.18 API-POL-22 이관 정책 확정

- POST `/admin/policy/import-confirmations` · F-POL-17 · R-POL-07, D-POL-22·23
- 관할 지자체 MASTER·GENERAL이 최종 원문과 운영 조건을 대조하고 전체 구성을 제출한다. 확인 항목은 서버가 다시 계산한 필수 확인 키 집합과 정확히 일치해야 한다. 기존 상품 코드는 모두 유지하며 판매를 중지할 때는 기존 가격 그대로 STOPPED를 명시한다. 도난 전환까지 가능한 최대 초과 요금이 저장 범위를 벗어나거나 상품 구성이 잘못되면 409 `POL_IMPORT_INCOMPLETE`로 거절한다.
- 저장 직전 API-TNT-29를 한 번 직접 호출한다. READY, flags.isPolicySaveAllowed=true, appliedNo=readyAppliedNo를 모두 확인한다. 변경 작업은 REGISTER로 한 건 기록한다. 같은 키·내용 재시도는 최초 확정 결과만 반환한다. 예약과 후속 공지는 생성하지 않는다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-ID | string | Y | 담당자 계정 번호 | 공통 규격 2·3장 |
| header | X-User-Role | string | Y | TENANT_MASTER 또는 TENANT_GENERAL | 공통 규격 2·3장 |
| header | X-User-Tenant-ID | string | Y | 소속 지자체 | 공통 규격 2·3장 |
| header | X-Session-ID | string | Y | 일반 세션 | 공통 규격 2·3장 |
| header | X-Request-ID | string | Y | 추적 번호 UUIDv7 | 공통 규격 2·3장 |
| header | Idempotency-Key | string | Y | 80자 이하. 같은 입력 재시도 시 유지 | 공통 규격 2·3장 |
| body | sourceRevision | integer | Y | 확정할 원본 차수 | 최신 미확정 차수 |
| body | baseVersionId | string | Y | 비교 기준 버전 | 현재 버전과 일치 |
| body | baseChangeNo | integer | Y | 비교 기준 변경 순서 | 최신 순서와 일치 |
| body | body | string | Y | 최종 운영 정책 원문 | 공백 불가 |
| body | summary | string | Y | 변경 요약 | 공백 불가 |
| body | rule | object | Y | 최종 운영 조건 | 1.3 운영 조건 전체. 과금 단위·단위 요금·유예시간과 환불 기준, 월별 운영시간·휴무 필수 |
| body | rule.monthlyOperatingHours | object[] | Y | 확정할 전체 시간표 | [1.3](#pol-version-fields) 형식. 기관 자료가 없어도 반드시 제출한다. 연중 24시간 운영을 확정하면 `[]`을 명시한다 |
| body | products[] | array | Y | 최종 상품 구성 | 1.3 전체 구성. 코드 중복 금지, SELLING 1~20개 |
| body | reviews[] | array | Y | 확인 근거 | key, action(CONFIRM·ADJUST·EXCLUDE), reason(근거). 키별 1개. 세 필수 기준은 CONFIRM·ADJUST, 시간표 누락·충돌 등을 담은 issues는 ADJUST·EXCLUDE만 허용 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.sourceRevision | integer | N | 확정한 원본 차수 |
| 200 | data.versionId | string | N | 새 정책 버전 |
| 200 | data.changeNo | integer | N | 정책 변경 순서 |
| 200 | data.effectiveAt | string | N | 즉시 시행 시각 ISO 8601 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 403 | POL_FORBIDDEN | 관할 불일치 | F-POL-17 E1 |
| 404 | POL_IMPORT_NOT_FOUND | 초안 없음 | F-POL-17 E1 |
| 409 | POL_IMPORT_INCOMPLETE | 미해결 항목, 시간표 누락·형식 오류, 상품·환불·요금 오류 | F-POL-17 E2 |
| 409 | POL_IMPORT_CONFLICT | 원본 차수 오류·이미 확정 | F-POL-17 E3 |
| 409 | POL_BASE_CHANGED | 기준 버전·변경 순서 불일치 | F-POL-17 E3 |
| 409 | POL_KEY_CONFLICT | 같은 키에 다른 내용 | F-POL-17 E3 |
| 409 | POL_TENANT_NOT_SAVABLE | 준비·적용 번호·저장 허용 요건 미충족 | F-POL-17 E4 |
| 503 | POL_TENANT_STATUS_UNAVAILABLE | 지자체 확인 불가 | F-POL-17 E4 |

```http
POST /admin/policy/import-confirmations HTTP/1.1
X-User-ID: mgr1
X-User-Role: TENANT_MASTER
X-User-Tenant-ID: 001
X-Session-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1631000
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1631022
Idempotency-Key: 0193d4e7-1da0-7fa4-a501-f4c7b1631122
Content-Type: application/json

{
  "sourceRevision": 3,
  "baseVersionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632013",
  "baseChangeNo": 1,
  "body": "1회 60분, 유예시간 5분 후 10분당 200원. 12월은 신규 대여 휴무입니다.",
  "summary": "이전 서비스 정책 검토 후 적용",
  "rule": {
    "chargeUnitMinutes": 10,
    "unitFee": 200,
    "graceMinutes": 5,
    "feeCap": null,
    "theftHours": 4,
    "lossHours": 24,
    "monthlyOperatingHours": [{"month": 12, "isClosed": true}],
    "refundDays": 7,
    "refundType": "PRORATED"
  },
  "products": [
    {
      "productCode": "DAY",
      "productName": "일일권",
      "productType": "DAY",
      "price": 1000,
      "rideMinutes": 60,
      "validityDays": 1,
      "saleStatus": "SELLING"
    }
  ],
  "reviews": [
    {
      "key": "REFUND",
      "action": "CONFIRM",
      "reason": "환불 일수·비례 기준 확인"
    },
    {
      "key": "THEFT",
      "action": "CONFIRM",
      "reason": "도난 기준 확인"
    },
    {
      "key": "LOSS",
      "action": "CONFIRM",
      "reason": "분실 기준 확인"
    }
  ]
}
```

```json
{
  "data": {
    "sourceRevision": 3,
    "versionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632014",
    "changeNo": 2,
    "effectiveAt": "2027-01-10T10:00:00+09:00"
  }
}
```

## 3. 내부 API

내부 API는 Gateway를 거치지 않는다. 부르는 서비스는 `X-Internal-Service`(서비스 이름만)와 `X-Internal-Token`을 넣는다. 지역 rental·integration은 `X-Tenant-ID`에 자기 지자체 번호를 함께 넣고, policy는 대상 지자체가 이 값과 다르면 거절한다(공통 규격 3장 3번). 다섯 API 모두 policy의 기록만으로 답하고 다른 서비스를 부르지 않는다.

<a id="api-pol-16" name="api-pol-16"></a>

### 3.1 API-POL-16 가입 필수 동의 기록

- POST `/internal/policy/signup-consents` · F-POL-09 가입 필수 동의 기록 · D-POL-02·07
- 부르는 서비스: account(일반 가입, F-ACC-30 이관 회원 첫 로그인, F-ACC-24의 미확정 결과 재확인). 최초 제출과 재확인이 같은 API다.
- `Idempotency-Key`를 받지 않는다. `signupRequestId`가 유일하다(`pk_consent_request`). 탈퇴 회원의 재확인과 새 신청은 모두 409 `POL_MEMBER_WITHDRAWN`으로 거절한다. 미완료 가입 정리는 해당 신청만 409 `POL_CONSENT_CLEARED`로 거절한다. 두 경우를 제외하고 이미 기록한 같은 요청·같은 입력이면 목록이 만료됐어도 처음 기록을 200으로 답한다. 거절은 저장하지 않고, 다시 오면 그때 상태로 다시 판정한다.
- 저장한 목록(`presentation`, `presentation_item`)과만 대조한다. tenant를 다시 부르지 않는다. 화면을 연 뒤 새로 활성화된 지자체는 이 요청의 검증 대상이 아니다.
- 무응답: account는 3초 안에 결과를 받지 못하면 승인·거절을 추정하지 않고 가입 처리 중으로 둔 채 같은 본문으로 다시 부른다(F-POL-09 E2).

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Internal-Service | string | Y | 호출자 | `account` |
| header | X-Internal-Token | string | Y | 내부 인증 | 공통 규격 3장 |
| body | flowType | string | Y | 절차 유형 | `PHONE`, `FIRST_LOGIN` |
| body | flowId | string | Y | 가입 절차 식별값 | 목록을 받을 때의 값 |
| body | presentationId | string | Y | 목록 번호 | API-POL-04가 준 값 |
| body | signupRequestId | string | Y | 가입 요청 번호 | account 발급, 40자 이하 |
| body | accountId | string | Y | 회원 번호 | account 발급, 40자 이하 |
| body | choices | object[] | Y | 제시된 문서 항목별 선택 | 목록의 모든 항목을 한 번씩 |
| body | choices[].versionId | string | Y | 문서 버전 | 목록의 버전 |
| body | choices[].itemCode | string | Y | 항목 코드 | 목록의 항목 |
| body | choices[].isAgreed | boolean | Y | 선택 | 필수 항목은 true |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.signupRequestId | string | N | 가입 요청 번호 |
| 200 | data.accountId | string | N | 회원 번호 |
| 200 | data.status | string | N | `RECORDED` |
| 200 | data.agreedAt | string | N | 기록 시각. 재요청에도 처음 값 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 409 | POL_CONSENT_CLEARED | 그 가입 요청이 이미 정리됨(EV-ACC-01이 먼저 온 경우 포함) | F-POL-09 흐름 1 · F-POL-12 흐름 3·E1 |
| 409 | POL_MEMBER_WITHDRAWN | 탈퇴 차단이 반영된 회원. 기본 형식 검증 뒤 선택 중복 등 목록 대조보다 먼저 확인 | F-POL-09 흐름 1 · F-POL-15 흐름 1 |
| 409 | POL_CONSENT_INPUT_CONFLICT | 이미 기록한 요청인데 입력이 다름. 기존 기록은 그대로 | F-POL-09 흐름 1 |
| 409 | POL_PRESENTATION_EXPIRED | 기록이 없는 요청의 목록이 만료 시각에 도달 | F-POL-09 E1 |
| 409 | POL_PRESENTATION_MISMATCH | 목록이 없거나 절차 유형·식별값 불일치, 문서 누락·추가, 버전 불일치 | F-POL-09 E1 |
| 409 | POL_REQUIRED_NOT_AGREED | 필수 항목 미동의 | F-POL-09 E1 |
| 503 | POL_CONSENT_UNCONFIRMED | 원본 확인 실패. 결과를 정하지 못함. account는 같은 본문으로 다시 확인 | F-POL-09 E2 |

`POL_PRESENTATION_EXPIRED`, `POL_PRESENTATION_MISMATCH`, `POL_REQUIRED_NOT_AGREED`는 그 신청의 최종 거절이다. account는 EV-ACC-01로 정리를 요청하고, 일반 가입은 새 가입 증표와 새 목록으로, 이관 첫 로그인은 회원 번호를 유지하고 새 목록과 새 가입 요청 번호로 다시 제출한다.

```http
POST /internal/policy/signup-consents HTTP/1.1
X-Internal-Service: account
X-Internal-Token: <internal-token>
Content-Type: application/json

{
  "flowType": "PHONE",
  "flowId": "0193d4e7-1da0-7fa4-a501-f4c7b1632040",
  "presentationId": "0193d4e7-1da0-7fa4-a501-f4c7b1632041",
  "signupRequestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632050",
  "accountId": "0193d4e7-1da0-7fa4-a501-f4c7b1632051",
  "choices": [
    { "versionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632001", "itemCode": "TERMS_OF_SERVICE", "isAgreed": true },
    { "versionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632011", "itemCode": "LOCAL_POLICY", "isAgreed": true }
  ]
}
```

```json
{
  "data": {
    "signupRequestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632050",
    "accountId": "0193d4e7-1da0-7fa4-a501-f4c7b1632051",
    "status": "RECORDED",
    "agreedAt": "2026-12-19T10:05:00+09:00"
  }
}
```

<a id="api-pol-17" name="api-pol-17"></a>

### 3.2 API-POL-17 활성화·재개 준비 확인

- GET `/internal/policy/readiness-checks` · F-POL-10 지자체 활성화·재개 준비 확인 · R-POL-03·05
- 부르는 서비스: tenant(F-TNT-03·04·09의 활성화·재개 점검). 같은 시점에 읽은 현재 정책 유무와 현재 판매 중 상품 수와 최신 이관 차수·확정 근거를 준다. 시행 예정 버전의 상품은 세지 않는다.
- 운영 정책은 시행 중인 버전이 있어야 한다. 기존 서비스 전환 지역의 첫 활성화는 최신 차수의 `CONFIRMED`와 확정 버전도 필요하다. 이후 일반 변경으로 현재 버전이 달라질 수 있다. 상품은 현재 판매 중 1~20개로 별도 판정한다. 실제 미충족은 200, 확인 불가는 E1이다. 재개·전환 대상 없음은 초안 상태를 사용하지 않는다.
- 무응답: tenant는 5초 안에 답이 없으면 그 항목을 확인 불가로 보고 점검을 통과시키지 않는다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Internal-Service | string | Y | 호출자 | `tenant` |
| header | X-Internal-Token | string | Y | 내부 인증 | 공통 규격 3장 |
| query | tenantId | string | Y | 지자체 번호 | 숫자 3자리 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.tenantId | string | N | 지자체 번호 |
| 200 | data.hasCurrentPolicy | boolean | N | 시행 중인 운영 정책이 있는지 |
| 200 | data.currentVersionId | string | Y | 현재 정책 버전. 없으면 null |
| 200 | data.sellingProductCount | integer | N | 현재 버전의 판매 중 상품 수. 정책이 없으면 0 |
| 200 | data.importStatus | string | N | MISSING 미수신, PENDING 최신 검토 대기, CONFIRMED 최신 확정. 과거 차수로 대체 금지 |
| 200 | data.sourceRevision | integer | Y | 지자체별 최신 원본 차수. MISSING만 null |
| 200 | data.confirmedVersionId | string | Y | 최신 차수 확정으로 생성한 정책 버전. CONFIRMED일 때만 필수 |
| 200 | data.checkedAt | string | N | 읽은 시각 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 200 | — | 정책 없음, 상품 0개 또는 21개 이상. 실제 값을 답함(tenant가 미충족으로 봄) | F-POL-10 E1 |
| 404 | POL_TENANT_NOT_FOUND | policy가 모르는 지자체 번호. tenant는 확인 불가로 봄 | F-POL-10 E1 |
| 503 | POL_SNAPSHOT_UNAVAILABLE | 현재 정책·판매 상품 수·최신 이관 근거 조회 실패. 일부만 답하지 않음 | F-POL-10 E1 |
| 무응답 | — | 5초 초과. 확인 불가 | F-POL-10 E1 |

```http
GET /internal/policy/readiness-checks?tenantId=001 HTTP/1.1
X-Internal-Service: tenant
X-Internal-Token: <internal-token>
```

```json
{
  "data": {
    "tenantId": "001",
    "hasCurrentPolicy": true,
    "currentVersionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632013",
    "sellingProductCount": 1,
    "importStatus": "PENDING",
    "sourceRevision": 3,
    "confirmedVersionId": null,
    "checkedAt": "2026-12-19T11:30:00+09:00"
  }
}
```

<a id="api-pol-18" name="api-pol-18"></a>

### 3.3 API-POL-18 마지막 변경 순서 대조

- GET `/internal/policy/change-orders` · F-POL-14 운영 정책 사본 대조·복구(변경 순서 대조) · D-POL-16, Rent D-RNT-116, Billing D-BIL-26
- 부르는 서비스: 지역 rental(F-RNT-26 사본 갱신·대조, 1시간마다(안)), billing(F-BIL-14 이용권 상품 사본 갱신, 하루 1회).
- 지역 rental은 `X-Tenant-ID`와 같은 `tenantId`를 넣어 관할 한 곳만 받는다. billing은 `tenantId` 없이 정책 이력이 있는 모든 지자체를 받는다. 페이지는 없다.
- 취소와 재계산도 순서를 올린다. 호출자는 사본의 `last_change_seq`와 달라 뒤처진 지자체만 API-POL-19로 복구한다.
- 무응답: 호출자는 기존 사본을 두고 다시 시도한다(rental은 다음 주기, billing은 1시간(안) 뒤).

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Internal-Service | string | Y | 호출자 | `rental`, `billing` |
| header | X-Internal-Token | string | Y | 내부 인증 | 공통 규격 3장 |
| header | X-Tenant-ID | string | 조건부 | 부르는 지역 | 지역 rental이면 필수 |
| query | tenantId | string | 조건부 | 지자체 번호 | 지역 rental이면 필수이고 `X-Tenant-ID`와 같아야 함. billing은 넣지 않음 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data | object[] | N | 지자체별 한 줄. rental에는 한 줄 |
| 200 | data[].tenantId | string | N | 지자체 번호 |
| 200 | data[].lastChangeNo | integer | N | 그 지자체의 마지막 변경 순서(`policy_change.change_no`의 최댓값) |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 403 | POL_TENANT_MISMATCH | `tenantId`가 `X-Tenant-ID`와 다르거나 지역 호출자가 `tenantId` 없이 부름 | F-POL-14 제공 범위 |
| 404 | POL_TENANT_NOT_FOUND | 지정한 지자체에 정책 이력이 없음 | F-POL-14 E1 |
| 503 | POL_SNAPSHOT_UNAVAILABLE | 원본 확인 실패. 일부만 답하지 않음 | F-POL-14 E1 |

```http
GET /internal/policy/change-orders?tenantId=001 HTTP/1.1
X-Internal-Service: rental
X-Internal-Token: <internal-token>
X-Tenant-ID: 001
```

```json
{
  "data": [
    { "tenantId": "001", "lastChangeNo": 3 }
  ]
}
```

<a id="api-pol-19" name="api-pol-19"></a>

### 3.4 API-POL-19 운영 정책 사본 복구

- GET `/internal/policy/tenants/{tenantId}/policy-snapshot` · F-POL-14 운영 정책 사본 대조·복구(사본 복구) · D-POL-10·16, Rent D-RNT-106·135, Billing D-BIL-26
- 부르는 서비스: 지역 rental, billing. 쓰는 때는 세 가지다. ① API-POL-18에서 뒤처진 것을 알았을 때 ② 이벤트의 변경 순서가 건너뛰었거나 사본에 현재 버전이 없을 때 ③ 지역 rental이 현재 버전 누락으로 사전 조회를 거절한 직후(F-RNT-01 E1, 응답과 따로 그 지자체 한 건만. 같은 지자체는 rental이 10분에 1회(안)로 제한).
- 같은 시점에 읽은 마지막 변경 순서, 현재 버전, 유효한 시행 예정 버전 전체를 준다. 이전 버전과 취소된 버전은 주지 않는다. 버전마다 rental용 항목(요금 항목·요금 상한·도난·분실 기준·월별 운영시간·휴무)과 billing용 항목(환불 기준·상품 구성)을 모두 담고 호출자가 필요한 것만 쓴다.
- 호출자는 온전한 응답을 받았을 때만 그 지자체의 현재·예정 사본을 함께 바꾸고, 응답에 없는 예약만 지운다. `plannedVersions`가 빈 배열이면 남은 예약이 없는 것이다. 그사이 사본에 `lastChangeNo`보다 큰 순서를 반영했으면 이 응답을 버린다(F-POL-14 E2).
- 무응답: 기존 사본을 보존하고 다시 확인한다. 현재 버전이 여전히 없으면 rental은 대여를 허용하지 않고 billing은 그 지자체의 구매를 받지 않는다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Internal-Service | string | Y | 호출자 | `rental`, `billing` |
| header | X-Internal-Token | string | Y | 내부 인증 | 공통 규격 3장 |
| header | X-Tenant-ID | string | 조건부 | 부르는 지역 | 지역 rental이면 필수이고 경로의 `tenantId`와 같아야 함 |
| path | tenantId | string | Y | 지자체 번호 | 숫자 3자리 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.tenantId | string | N | 지자체 번호 |
| 200 | data.lastChangeNo | integer | N | 읽은 시점의 마지막 변경 순서. 호출자의 `last_change_seq`가 됨 |
| 200 | data.readAt | string | N | 읽은 시각 |
| 200 | data.currentVersion | object | Y | 현재 버전. 없으면 null |
| 200 | data.plannedVersions | object[] | N | 유효한 시행 예정 버전. 시행 시각 오름차순. 없으면 빈 배열 |
| 200 | (버전).versionId | string | N | 정책 버전. 사본의 `policy_version` |
| 200 | (버전).changeNo | integer | N | 그 버전의 마지막 변경 순서. 사본의 `change_seq` |
| 200 | (버전).effectiveAt | string | N | 시행 시각 |
| 200 | (버전).chargeUnitMinutes ~ products | — | — | [1.3](#pol-version-fields)의 항목 전부 |

`(버전)`은 `data.currentVersion`과 `data.plannedVersions[]`에 같은 모양으로 들어간다.

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 200 | — | 현재 버전이 없으면 `currentVersion = null` | F-POL-14 E1 |
| 403 | POL_TENANT_MISMATCH | 경로의 지자체가 `X-Tenant-ID`와 다름 | F-POL-14 제공 범위 |
| 404 | POL_TENANT_NOT_FOUND | 정책 이력이 없는 지자체 | F-POL-14 E1 |
| 503 | POL_SNAPSHOT_UNAVAILABLE | 원본 확인 실패 또는 종료 확정 후 실제 종료 시각 확인·예약 정정 미완료. 부분 응답을 주지 않음. 호출자는 기존 사본 보존 | F-POL-14 E1 |
| 200 | — | 대조 중 더 최신 이벤트를 반영한 호출자는 `lastChangeNo` 비교로 이 응답을 버림 | F-POL-14 E2 |

```http
GET /internal/policy/tenants/001/policy-snapshot HTTP/1.1
X-Internal-Service: rental
X-Internal-Token: <internal-token>
X-Tenant-ID: 001
```

```json
{
  "data": {
    "tenantId": "001",
    "lastChangeNo": 3,
    "readAt": "2026-12-19T11:40:00+09:00",
    "currentVersion": {
      "versionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632013",
      "changeNo": 3,
      "effectiveAt": "2026-12-19T11:00:00+09:00",
      "chargeUnitMinutes": 5,
      "unitFee": 200,
      "graceMinutes": 5,
      "feeCap": null,
      "theftHours": 4,
      "lossHours": 24,
      "monthlyOperatingHours": [{"month": 1, "startTime": "07:00", "endTime": "20:00"}, {"month": 12, "isClosed": true}],
      "refundDays": 7,
      "refundType": "NONE",
      "products": [
        {
          "productCode": "PASS_1DAY",
          "productName": "1일권",
          "productType": "DAY",
          "price": 1000,
          "rideMinutes": 60,
          "validityDays": 1,
          "saleStatus": "SELLING"
        }
      ]
    },
    "plannedVersions": []
  }
}
```

<a id="api-pol-20" name="api-pol-20"></a>

### 3.5 API-POL-20 기존 정책 초안 접수(연동 제안)

- POST `/internal/policy/imports` · F-POL-18 · R-POL-07, D-POL-22·23·25
- 지역 integration이 준비 단계에서 지자체 전체 최신본을 보낸다. 전송 전 지역에서 별도로 API-TNT-29의 READY와 적용 번호를 확인하는 안이다. policy는 자체 사본만 대조하며 내부 호출을 이어 가지 않는다. 실제 확정은 API-POL-22에서 다시 검증한다.
- 동일 지역·차수와 정규화한 내용이 같으면 최초 접수 결과를 반환한다. 각 기관·시스템의 상품 후보는 `productCode`로 정렬해 비교하므로 배열 순서만 바뀌어도 같은 내용이다. 같은 차수에 다른 내용은 거절한다. 정정은 더 큰 차수와 새 키로 전량 전송한다. 3초 무응답은 같은 키·본문으로 재확인한다. 일시 보류는 확정 응답으로 고정하지 않는다.
- 지역 토큰이 X-Tenant-ID와 맞지 않으면 공통 내부 인증에서 401로 거절한다. 인증된 지역과 본문의 지자체가 다르면 403으로 거절한다.
- 정정본에는 직전 최신 차수의 기관·시스템 조합을 모두 포함한다. 자료를 받지 못한 기관도 근거와 확인 사항을 보낸다. 최초 대상 기관 명단은 policy에 없어 첫 전송의 명단 대조는 7장에서 협의한다.
- 기관·시스템별로 한 행을 보낸다. 미지원·기관 간 충돌·누락은 모두 issues에 모은다. 기관별 고유 조합과 항목 키를 기준으로 정렬한 뒤 동일 내용을 대조한다. issueKey에 REFUND·THEFT·LOSS를 사용할 수 없다. 원문·구조화 값은 개인정보를 제거한 허용 항목만 받는다. 원문은 참고 전용이다. 원문 미제공은 null, 판매 상품 없음은 빈 배열이다. 기관 자체가 빠진 부분 전송은 허용하지 않는다. 개인정보·결제 내역·동의 기록을 보내지 않는다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Internal-Service | string | Y | integration | 공통 규격 2·3장 |
| header | X-Internal-Token | string | Y | 내부 인증 | 공통 규격 2·3장 |
| header | X-Tenant-ID | string | Y | 원래 지자체와 호출 지역 일치 | 공통 규격 2·3장 |
| header | X-Request-ID | string | Y | 추적 번호 UUIDv7 | 공통 규격 2·3장 |
| header | Idempotency-Key | string | Y | 80자 이하. 같은 입력 재시도 시 유지 | 공통 규격 2·3장 |
| body | tenantId | string | Y | 대상 지역 | 헤더와 같은 001~999 |
| body | readyAppliedNo | integer | Y | 준비 적용 번호 | 1~9007199254740991 |
| body | sourceRevision | integer | Y | 지역 내 전체 원본 차수 | 1~9007199254740991. 기관별 번호와 별개 |
| body | sources[] | array | Y | 전체 대상 기관의 자료 | 1건 이상. 기관·시스템 조합 중복 금지 |
| body | sources[].legacyOrgId | string | Y | 기존 기관 | 1~40자 |
| body | sources[].sourceSystemId | string | Y | 원천 시스템 | 1~40자 |
| body | sources[].sourceRef | string | Y | 원본 또는 미제공 근거 번호 | 1~40자 |
| body | sources[].referenceText | string 또는 null | Y | 참고용 운영 원문 | 없으면 null |
| body | sources[].rule | object | Y | 운영 조건 후보 | 1.3의 요금·환불·도난·분실·월별 운영시간·휴무 필드. 변환 불가 항목은 생략하고 사유 필수 |
| body | sources[].rule.monthlyOperatingHours | object[] | 조건부 | 기관별 시간표 후보 | 연간 운영 조건을 모두 확인하고 [1.3](#pol-version-fields)으로 변환할 수 있으면 필수. 연중 24시간 운영이 확인되면 `[]`을 보낸다. 미제공·일부 누락·변환 불가이면 필드를 생략하고 `sources[].issues`에 사유를 남긴다 |
| body | sources[].products[] | array | Y | 상품 후보 | 1.3 상품 필드. 같은 기관·시스템의 배열 안에서 `productCode`는 상품 내용과 `issues` 유무에 관계없이 중복 금지. 미지원은 issues에 기록 |
| body | sources[].issues[] | array | Y | 항목별 확인 사항 | issueKey(지역 내 해당 차수 고유 문자열), reason(누락·충돌·미지원 사유). 없으면 빈 배열 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.sourceRevision | integer | N | 접수한 차수 |
| 200 | data.importStatus | string | N | 최초 접수 결과 PENDING. 현재 검토 상태는 API-POL-21에서 확인 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | POL_INVALID_INPUT | 기관 중복·누락, 같은 기관·시스템 안의 상품 코드 중복, 확인 사유 없는 기관 간 운영 조건·동일 코드 상품 충돌, 시간표 형식 오류, 시간표와 누락 사유 모두 미제공 또는 비허용 자료 | F-POL-18 E1 |
| 401 | POL_INTERNAL_AUTH_REQUIRED | 내부 인증 누락·실패 | F-POL-18 E1 |
| 403 | POL_FORBIDDEN | 지역 integration 외의 인증된 호출자 | F-POL-18 E1 |
| 403 | POL_TENANT_MISMATCH | 인증된 지역과 본문 지자체 불일치 | F-POL-18 E1 |
| 409 | POL_IMPORT_CONFLICT | 차수 역행·내용 충돌 | F-POL-18 E2 |
| 409 | POL_KEY_CONFLICT | 같은 키의 다른 본문 | F-POL-18 E2 |
| 409 | POL_TENANT_NOT_SAVABLE | 실제 종료 또는 준비 적용 번호 불일치 | F-POL-18 E3 |
| 503 | POL_TENANT_STATUS_UNAVAILABLE | 상태 사본 미확인 | F-POL-18 E3 |

```http
POST /internal/policy/imports HTTP/1.1
X-Internal-Service: integration
X-Internal-Token: <token>
X-Tenant-ID: 001
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1631020
Idempotency-Key: 0193d4e7-1da0-7fa4-a501-f4c7b1631120
Content-Type: application/json

{
  "tenantId": "001",
  "readyAppliedNo": 2,
  "sourceRevision": 3,
  "sources": [
    {
      "legacyOrgId": "ORG1",
      "sourceSystemId": "SYS1",
      "sourceRef": "REF1",
      "referenceText": "기본 60분, 12월 신규 대여 휴무",
      "rule": {
        "chargeUnitMinutes": 10,
        "unitFee": 200,
        "graceMinutes": 5,
        "feeCap": null,
        "theftHours": 4,
        "lossHours": 24,
        "monthlyOperatingHours": [{"month": 12, "isClosed": true}],
        "refundDays": 7,
        "refundType": "PRORATED"
      },
      "products": [
        {
          "productCode": "DAY",
          "productName": "일일권",
          "productType": "DAY",
          "price": 1000,
          "rideMinutes": 60,
          "validityDays": 1,
          "saleStatus": "SELLING"
        }
      ],
      "issues": []
    }
  ]
}
```

```json
{
  "data": {
    "sourceRevision": 3,
    "importStatus": "PENDING"
  }
}
```

### 3.6 호출하는 상대 API

요청·응답은 제공 서비스의 문서가 정의한다. 헤더는 `X-Internal-Service: policy`, `X-Internal-Token`, `X-Request-ID`이고 `X-Tenant-ID`는 보내지 않는다(중앙 호출자). 세 API 모두 조회라 멱등 키가 없다. tenant의 상태 코드(`REGISTERED·READY·ACTIVE·PAUSED·ENDED`)는 그대로 판정에 쓰고 저장하지 않는다(`tenant_snapshot`에는 번호·이름·종료 관련 정보와 준비 단계 이관 허용 여부를 둔다).

| 제공 서비스 | 기능 번호와 이름 | 상대 문서 링크 | 쓰는 목적 | 무응답 처리 |
|---|---|---|---|---|
| tenant | F-TNT-14 지자체 최신 상태 확인 | [API-TNT-29](../tenant/Tenant_API명세서.md#api-tnt-29) `GET /internal/tenant/tenants/{tenantId}/status` | API-POL-01~03에서 Redis 값이 없거나 모순·장애일 때 한 번 확인(F-POL-01·02). API-POL-01·02의 종료 누락 확인은 1장의 기준을 따름. `operationStatus`로 공개 여부를, `flags.isPurchaseAllowed`로 `isPurchasable`을 정함. `reservationNo` 조회 인자는 쓰지 않음. 404 `TNT_TENANT_NOT_FOUND`는 API-POL-01·02에서 `POL_DOCUMENT_NOT_PUBLIC`, API-POL-03에서 `POL_TENANT_NOT_FOUND` | 무응답·503 `TNT_SOURCE_UNAVAILABLE`·403이면 503 `POL_TENANT_STATUS_UNAVAILABLE`. 공개·구매 여부를 단정하지 않음 |
| tenant | F-TNT-14 지자체 최신 상태 확인 | 위와 같음 | API-POL-12~15에서 요청마다 한 번(F-POL-07·08). `operationStatus`가 `READY`·`ACTIVE`·`PAUSED`이고 `flags.isPolicySaveAllowed`가 true면 저장 가능, `READY`면 바로 시행. `REGISTERED`·`ENDED`이거나 404 `TNT_TENANT_NOT_FOUND`면 409 `POL_TENANT_NOT_SAVABLE`. 상태와 `flags`가 어긋나면 확인 불가로 봄 | 무응답·503 `TNT_SOURCE_UNAVAILABLE`·403이면 저장하지 않고 503 `POL_TENANT_STATUS_UNAVAILABLE`. 기존 구성 유지 |
| tenant | F-TNT-14 지자체 최신 상태 확인 | [API-TNT-29](../tenant/Tenant_API명세서.md#api-tnt-29) | API-POL-22에서만 확정 직전 한 번. `READY`, `flags.isPolicySaveAllowed=true`, `appliedNo`가 초안의 준비 적용 번호와 일치해야 함 | 무응답·모순은 503, 저장 금지는 409. 신규 시행과 배포 없음 |
| tenant | F-TNT-10 지자체 선택 목록·지도용 목록 · policy용 활성 전체 조회(tenant D-TNT-50(안)) | [API-TNT-32](../tenant/Tenant_API명세서.md#api-tnt-32) `GET /internal/tenant/selectable-tenants` | API-POL-04에서 활성 지자체 전체를 한 번에(F-POL-04). `totalCount`, `tenants[].tenantId`·`tenantName`. `totalCount`가 중복 없는 `tenantId` 수나 `tenants`의 건수와 다르면 완전한 목록으로 보지 않음. 0건은 정상(약관만 제시) | 무응답·503 `TNT_SOURCE_UNAVAILABLE`·403·건수 불일치면 목록을 발급하지 않고 503 `POL_PRESENTATION_UNAVAILABLE` |
| tenant | F-TNT-15 지자체 기본 정보 목록 조회 | [API-TNT-30](../tenant/Tenant_API명세서.md#api-tnt-30) `GET /internal/tenant/tenants` | F-POL-16 지자체 변경 반영과 정기 대조의 하루 한 번 이름 대조. 조회 인자 없이 전체를 받음. `tenants[].tenantName`을 `infoChangeNo`가 `tenant_snapshot.info_change_no`보다 클 때만 반영하고, 사본이 없는 번호는 채움. 검증한 목록의 첫 정책 누락 후보는 같은 회차의 API-TNT-29 응답으로만 복구 | `totalCount` 불일치·번호 중복·필수 정보 오류·무응답·503이면 목록 전체의 이름 반영과 첫 정책 복구를 보류. 목록에서 빠진 기존 번호도 종료 대조는 계속함 |
| tenant | F-TNT-14 지자체 최신 상태 확인 | [API-TNT-29](../tenant/Tenant_API명세서.md#api-tnt-29) | F-POL-16에서 첫 정책 누락 후보와 종료 미확인 번호의 하루 한 번 대조, 종료 정보 누락·모순 때 즉시 확인. `latestChangeNo`와 `appliedNo`를 사본과 각각 비교해 더 클 때만 반영. `operationStatus`, `appliedAt`, `endedAt`, `reservation`(`reservationNo`·`targetStatus`·`effectiveAt`)을 씀. `operationStatus = ENDED`인데 `endedAt`이 null이면 모순으로 봄. `reservationNo` 조회 인자는 쓰지 않음 | 무응답·503이면 기존 자료 유지. 종료 시각을 수신 시각으로 대신하지 않음. 그 번호의 미시행 예약 처리를 보류 |

## 4. 보내는 이벤트

[공통 규격 4.2~4.3](../공통_API·DB규격.md)을 따른다. 업무 저장과 같은 트랜잭션에서 아웃박스에 넣는다. 컨슈머 그룹은 `policy-central`이다.

| 번호 | 이름 | 토픽 | 메시지 키 | 받는 서비스 |
|---|---|---|---|---|
| [EV-POL-01](#ev-pol-01) | 지자체 운영 정책 버전 전달 | `central.policy.local-policy-changed` | tenantId | 지역 rental, billing |
| [EV-POL-02](#ev-pol-02) | 운영 감사 기록 | `central.policy.audit-recorded` | actorId | 인프라 통합 수집처 |
| [EV-POL-03](#ev-pol-03) | 지자체 정책 예약 취소 | `central.policy.local-policy-changed` | tenantId | 지역 rental, billing |
| [EV-POL-04](#ev-pol-04) | 공지 요청 | `central.policy.notice-requested` | 약관은 `TERMS`, 지자체 정책은 tenantId | notification |
| [EV-COM-01](#ev-com-01) | 운영 경보 요청 | `central.policy.ops-alert-requested` | causeId | notification(ROOT 운영 채널) |

**변경 순서 규칙(EV-POL-01·03 공통)**

- `changeNo`는 지자체마다 1부터 1씩 오른다(`uq_policy_change_sequence`). 등록, 재계산, 교체, 철회, 운영 종료에 따른 취소가 모두 순서를 올리고, 모든 순서가 EV-POL-01 또는 EV-POL-03 한 건에 대응한다. 한 번의 저장이 여러 버전을 바꾸면 버전마다 순서를 따로 주고 시행 시각 오름차순으로 넣는다.
- 지역 정책 교체는 같은 예약 번호를 유지한다. 한 트랜잭션에서 종전 버전 CANCEL(n)과 새 버전 REPLACE(n+1)을 각각 원장에 넣고 같은 지자체 키로 발행을 예약한다. EV-POL-04는 두 건을 복제하지 않고 새 버전의 REPLACE 작업 하나로 보낸다.
- 교체는 종전 버전의 EV-POL-03(순서 n)과 새 버전의 EV-POL-01(순서 n + 1)을 같은 트랜잭션에서 이 순서로 넣는다(12/19 확정). 두 이벤트를 한 토픽·한 메시지 키로 보내므로 지자체 안에서는 순서대로 도착한다.
- 받는 쪽은 지자체별 마지막 반영 순서보다 큰 것만 반영한다. 순서가 건너뛰면 API-POL-19로 그 지자체를 통째로 맞춘다. policy는 지난 이벤트를 다시 보내지 않는다(F-POL-13 시행 시각 도래 버전 기록 흐름 3).
- 지역 rental은 봉투의 `tenantId`가 자기 지자체인 것만 처리한다.

<a id="ev-pol-01" name="ev-pol-01"></a>

### 4.1 EV-POL-01 지자체 운영 정책 버전 전달

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `central.policy.local-policy-changed` | tenantId | 1 | F-POL-07 지자체 운영 정책 등록·예약 관리와 F-POL-08 이용권 상품 일괄 변경의 등록·변경·즉시 시행과 후속 예약 재계산, F-POL-11 신규 지자체 기본 정책 생성, F-POL-17 이관 확정(초안 접수 제외). 예약한 때 시행 시각과 함께 미리 보낸다 | 지역 rental(F-RNT-26 사본 갱신·대조), billing(F-BIL-14 이용권 상품 사본 갱신) |

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| tenantId | string | Y | 지자체 번호. 봉투의 `tenantId`와 같음 |
| changeNo | integer | Y | 이 전달의 변경 순서. 1 이상 |
| changeAction | string | Y | `REGISTER` 새 버전, `RECALCULATE` 같은 버전의 이어받은 값 재계산, `REPLACE` 교체로 생긴 새 버전 |
| versionId | string | Y | 정책 버전. 40자 이하. 사본의 `policy_version` |
| previousVersionId | string | N | 교체·재계산 전 버전. 없으면 null |
| reservationId | string | N | 예약 번호. 바로 시행한 버전은 null일 수 있음 |
| effectiveAt | string | Y | 시행 시각. 바로 시행이면 저장 시각 |
| chargeUnitMinutes ~ products | — | — | [1.3](#pol-version-fields)의 항목 전부. 그 버전의 조건 전체를 담는다(바뀐 항목만 담지 않음) |

- 같은 `versionId`가 더 큰 `changeNo`로 다시 오면(`RECALCULATE`) 받는 쪽은 그 버전의 행을 받은 값으로 바꾼다. billing은 해당 지자체·버전의 상품 목록 전체를 `products`로 교체한다. 빈 배열이면 그 버전의 상품을 모두 비운다.
- 요금 항목 세 개와 환불 기준 두 개는 [1.3](#pol-version-fields)의 규칙대로 함께 null일 수 있다. 첫 기본 정책은 `changeNo = 1`, 요금 항목·환불 기준 null, `monthlyOperatingHours`와 `products` 모두 빈 배열이다.
- 앞 예약을 취소하면 그 예약에서 추가해 뒤 예약이 이어받기만 한 상품은 재계산한 목록에서 빠진다. 기존 상품의 판매를 중지하면 해당 코드를 목록에 남기고 `saleStatus = STOPPED`로 보낸다. billing은 `SELLING`인 상품만 판매 중으로 저장한다.

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1632101",
  "eventType": "EV-POL-01",
  "schemaVersion": 1,
  "occurredAt": "2026-12-19T11:00:00+09:00",
  "tenantId": "001",
  "payload": {
    "tenantId": "001",
    "changeNo": 3,
    "changeAction": "REGISTER",
    "versionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632013",
    "previousVersionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632011",
    "reservationId": null,
    "effectiveAt": "2026-12-19T11:00:00+09:00",
    "chargeUnitMinutes": 5,
    "unitFee": 200,
    "graceMinutes": 5,
    "feeCap": null,
    "theftHours": 4,
    "lossHours": 24,
    "monthlyOperatingHours": [{"month": 1, "startTime": "07:00", "endTime": "20:00"}, {"month": 12, "isClosed": true}],
    "refundDays": 7,
    "refundType": "NONE",
    "products": [
      {
        "productCode": "PASS_1DAY",
        "productName": "1일권",
        "productType": "DAY",
        "price": 1000,
        "rideMinutes": 60,
        "validityDays": 1,
        "saleStatus": "SELLING"
      }
    ]
  }
}
```

<a id="ev-pol-02" name="ev-pol-02"></a>

### 4.2 EV-POL-02 운영 감사 기록

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `central.policy.audit-recorded` | actorId | 1 | F-POL-05 플랫폼 약관 등록·예약 관리, F-POL-07 지자체 운영 정책 등록·예약 관리, F-POL-08 이용권 상품 일괄 변경, F-POL-17 이관 확정의 관리자 변경(원장 한 줄마다 한 건). F-POL-05~08·17에서 policy까지 온 권한 밖 접근 거부 | 인프라 통합 수집처(수신 서비스 없음) |

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| auditType | string | Y | `CHANGE` 관리자 변경, `ACCESS_DENIED` 접근 거부 |
| actorId | string | Y | 관리자 계정 번호. 전화번호·성명은 담지 않는다(NF-POL-05) |
| actorRole | string | Y | 역할 코드 |
| actorTenantId | string | N | 관리자의 소속 지자체. 중앙 관리자면 null |
| apiId | string | Y | 요청한 API 번호(`API-POL-13`) |
| requestId | string | Y | `X-Request-ID`. 한 요청의 여러 건을 묶음 |
| documentType | string | Y | `TERMS`, `LOCAL` |
| tenantId | string | N | 대상 지자체. 약관이면 null |
| changeId | string | N | 원장의 변경 번호. 접근 거부면 null |
| changeAction | string | N | 원장의 작업. 접근 거부면 null |
| changeNo | integer | N | 변경 순서. 접근 거부면 null |
| versionId | string | N | 대상 버전. 접근 거부에서 대상을 알 수 없으면 null |
| reservationId | string | N | 대상 예약 |
| deniedReason | string | N | 접근 거부 사유. `OUT_OF_SCOPE` 관할 밖, `ROLE_NOT_ALLOWED` 역할 밖 |

보관 책임과 연결 방식, 하루 한 번 대조는 인프라팀과 협의 중이다(7장). 재전송은 처음의 `eventId`와 본문을 그대로 쓴다.

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1632102",
  "eventType": "EV-POL-02",
  "schemaVersion": 1,
  "occurredAt": "2026-12-19T11:00:00+09:00",
  "tenantId": "001",
  "payload": {
    "auditType": "CHANGE",
    "actorId": "0193d4e7-1da0-7fa4-a501-f4c7b1632091",
    "actorRole": "TENANT_MASTER",
    "actorTenantId": "001",
    "apiId": "API-POL-15",
    "requestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632103",
    "documentType": "LOCAL",
    "tenantId": "001",
    "changeId": "0193d4e7-1da0-7fa4-a501-f4c7b1632104",
    "changeAction": "REGISTER",
    "changeNo": 3,
    "versionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632013",
    "reservationId": null,
    "deniedReason": null
  }
}
```

<a id="ev-pol-03" name="ev-pol-03"></a>

### 4.3 EV-POL-03 지자체 정책 예약 취소

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `central.policy.local-policy-changed` | tenantId | 1 | F-POL-07 지자체 운영 정책 등록·예약 관리와 F-POL-08 이용권 상품 일괄 변경의 취소·교체, F-POL-16 지자체 변경 반영과 정기 대조의 운영 종료(취소한 예약마다 한 건) | 지역 rental(F-RNT-26 사본 갱신·대조), billing(F-BIL-14 이용권 상품 사본 갱신) |

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| tenantId | string | Y | 지자체 번호 |
| changeNo | integer | Y | 이 취소의 변경 순서. 그 버전을 전달한 EV-POL-01의 순서보다 큼 |
| changeAction | string | Y | `CANCEL` 관리자 철회, `REPLACE` 교체로 물러남, `TERMINATE` 운영 종료 |
| versionId | string | Y | 취소한 정책 버전. 받는 쪽은 이 버전만 사본에서 뺀다 |
| reservationId | string | N | 취소한 예약 번호 |
| effectiveAt | string | Y | 취소한 버전의 시행 시각 |
| cancelledAt | string | Y | 취소 시각 |
| replacedByVersionId | string | N | 교체면 뒤이어 EV-POL-01로 가는 새 버전. 아니면 null |
| endedAt | string | N | `TERMINATE`일 때 지자체의 실제 운영 종료 시각 |

- 받는 쪽은 취소보다 늦게 도착한 그 버전의 EV-POL-01을 순서가 작아 버린다(Billing F-BIL-14 2단계).
- `TERMINATE`는 시행 시각이 실제 종료 시각과 같거나 늦은 예약에 보낸다. 종료 통지가 늦어 받는 쪽에서 이미 시행 시각이 지난 버전도 포함된다. 이때의 사본 정정은 7장에 남겼다.
- 플랫폼 약관과 다른 지자체의 예약에는 보내지 않는다.

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1632105",
  "eventType": "EV-POL-03",
  "schemaVersion": 1,
  "occurredAt": "2026-12-20T09:00:00+09:00",
  "tenantId": "001",
  "payload": {
    "tenantId": "001",
    "changeNo": 5,
    "changeAction": "CANCEL",
    "versionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632012",
    "reservationId": "0193d4e7-1da0-7fa4-a501-f4c7b1632061",
    "effectiveAt": "2027-01-20T00:00:00+09:00",
    "cancelledAt": "2026-12-20T09:00:00+09:00",
    "replacedByVersionId": null,
    "endedAt": null
  }
}
```

<a id="ev-pol-04" name="ev-pol-04"></a>

### 4.4 EV-POL-04 공지 요청

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `central.policy.notice-requested` | 약관은 고정값 `TERMS`, 지자체 정책은 tenantId | 1 | F-POL-05 플랫폼 약관 등록·예약 관리, F-POL-07 지자체 운영 정책 등록·예약 관리, F-POL-08 이용권 상품 일괄 변경의 예약 등록·재공지·취소, F-POL-16 지자체 변경 반영과 정기 대조의 운영 종료. 바로 시행에는 보내지 않는다 | notification(F-NTF-06 약관·정책 변경 공지 자동 게시·내림) |

공통 설계 10.3의 알림 요청이 아니라 게시판 공지의 게시·교체·내림 요청이다. 개인 알림·푸시를 만들지 않는다(R-POL-02). 업무 키는 예약 번호 + 버전 + 변경 순서 + 작업이고(`uq_notice_dispatch_notice`), notification의 `policy_receipt`와 같은 구성이다.

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| documentType | string | Y | `TERMS`, `LOCAL` |
| tenantId | string | N | 지자체 번호. 약관이면 null |
| tenantName | string | N | 지자체 이름 사본. 공지 제목에 씀. 약관이거나 사본이 없으면 null |
| reservationId | string | Y | 대상 예약 번호. 교체해도 같은 예약이면 번호를 유지한다 |
| versionId | string | Y | 게시하거나 내릴 대상 버전 |
| changeNo | integer | Y | 변경 순서. notification은 예약마다 더 큰 순서만 처리한다 |
| noticeAction | string | Y | `PUBLISH` 게시, `REPLACE` 이전 글을 내리고 새 글 게시, `REMOVE` 내림 |
| previousVersionId | string | N | `REPLACE`일 때 이전 글의 버전. 기록용이고 notification은 예약 번호와 변경 순서로 내릴 글을 정한다(Notification D-NTF-52) |
| effectiveAt | string | N | 시행 시각. `PUBLISH`·`REPLACE`에 필수 |
| changeKind | string | N | `GENERAL`, `ADVERSE`. `PUBLISH`·`REPLACE`에 필수 |
| summary | string | N | 변경 요약. `PUBLISH`·`REPLACE`에 필수 |
| documentRef | string | N | 원문 참조. API-POL-02의 경로. `PUBLISH`·`REPLACE`에 필수 |
| removeReason | string | N | `REMOVE`의 사유. `CANCELLED` 예약 취소, `TENANT_ENDED` 운영 종료 |

- 다른 예약의 새 공지가 먼저 도착해도 처리하지 않은 이전 예약의 내림을 놓치지 않도록 예약 번호마다 순서를 본다(부록 B.2).
- 공지 완료 확인: notification이 작업을 마치면 [EV-NTF-01](../notification/Notification_API명세서.md#ev-ntf-01) 정책 공지 처리 회신으로 처리 결과를 회신한다(5장). 회신은 이 이벤트의 `reservationId`·`versionId`·`changeNo`·`noticeAction`을 그대로 돌려준다. 회신이 없으면 같은 업무 키로 새 `eventId`를 써서 다시 보낸다. 같은 업무 키의 EV-POL-04가 아웃박스에서 `PENDING`이면 새 요청을 넣지 않고 다음 회차에 다시 확인한다. `occurredAt`은 최초 요청 시각을 유지하고, 공지 내용은 요청한 버전에서 읽는다. 지자체 이름은 전송 시점의 이름 사본을 쓴다. 시행 시각은 회신과 무관하다(D-POL-05).
- `documentRef`는 API-POL-02의 원문 경로다. notification은 `tenantName`(지역만), `summary`, `changeKind`로 문안을 만들고, 완료된 요청이 다시 오면 게시 상태를 바꾸지 않고 최초 결과와 처리 시각을 다시 보낸다.

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1632106",
  "eventType": "EV-POL-04",
  "schemaVersion": 1,
  "occurredAt": "2026-12-19T12:00:00+09:00",
  "tenantId": "001",
  "payload": {
    "documentType": "LOCAL",
    "tenantId": "001",
    "tenantName": "서울특별시",
    "reservationId": "0193d4e7-1da0-7fa4-a501-f4c7b1632061",
    "versionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632012",
    "changeNo": 4,
    "noticeAction": "PUBLISH",
    "previousVersionId": null,
    "effectiveAt": "2027-01-20T00:00:00+09:00",
    "changeKind": "ADVERSE",
    "summary": "초과 요금 단위 요금 200원에서 300원으로 변경",
    "documentRef": "/policy/documents/0193d4e7-1da0-7fa4-a501-f4c7b1632012",
    "removeReason": null
  }
}
```

<a id="ev-com-01" name="ev-com-01"></a>

### 4.5 EV-COM-01 운영 경보 요청

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `central.policy.ops-alert-requested` | causeId | 1 | 아래 종류 표. 원인마다 한 번(발행 기준은 제안) | notification(ROOT 운영 채널) |

payload의 항목 이름은 billing·rental의 EV-COM-01과 같게 썼다.

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| alertType | string | Y | 경보 종류. 아래 표 |
| target | string | Y | `ROOT` 고정 |
| occurredAt | string | Y | 업무 발생 시각 |
| validUntil | string | Y | 최초 요청 시각 + 24시간(안) |
| priority | string | Y | `URGENT` |
| causeId | string | Y | 원인 번호 |
| businessId | string | Y | 업무 번호(대상 번호) |
| params | object | Y | 문구에 필요한 값. `tenantId`, `reservationId`, `changeNo` 등 |

| alertType | 발행 시점·기능 | causeId |
|---|---|---|
| POL_NOTICE_UNCONFIRMED | F-POL-05·07·08·16의 공지 요청이 최초 요청 뒤 5분(안) 동안 회신 없음 | 그 공지 요청의 변경 번호(`change_id`) |
| POL_TERMINATION_STALLED | F-POL-16 지자체 변경 반영과 정기 대조 E3. 종료 처리가 최초 실패 뒤 5분(안) 동안 끝나지 않음 | `termination:{지자체 번호}:{현재 적용 번호}` |
| POL_RECOVERY_IMPOSSIBLE | F-POL-16 E3. 자동 복구가 안 된다고 확정한 즉시(종료 시각을 원본에서도 확인할 수 없음 등) | `recovery:{지자체 번호}:{현재 적용 번호}` |

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1632107",
  "eventType": "EV-COM-01",
  "schemaVersion": 1,
  "occurredAt": "2026-12-19T12:05:00+09:00",
  "tenantId": "001",
  "payload": {
    "alertType": "POL_NOTICE_UNCONFIRMED",
    "target": "ROOT",
    "occurredAt": "2026-12-19T12:00:00+09:00",
    "validUntil": "2026-12-20T12:00:00+09:00",
    "priority": "URGENT",
    "causeId": "0193d4e7-1da0-7fa4-a501-f4c7b1632108",
    "businessId": "0193d4e7-1da0-7fa4-a501-f4c7b1632061",
    "params": { "tenantId": "001", "reservationId": "0193d4e7-1da0-7fa4-a501-f4c7b1632061", "changeNo": 4 }
  }
}
```

## 5. 받는 이벤트

payload는 보내는 서비스의 문서가 정의한다. 토픽과 필드 이름은 상대 API 명세서 4장의 것이다. 이벤트는 토픽으로 가린다(account 예시의 봉투 `eventType`은 번호가 아니라 이벤트 이름이다). 컨슈머 그룹은 `policy-central`이다. 같은 `eventId`는 `processed_event`로 버리고, 다른 봉투로 다시 온 건은 아래 업무 키와 번호로 가린다.

| 이벤트·원본 링크 | 발행 서비스 · 토픽 | 사용하는 필드 | 중복·순서 판정 | 처리 기능·누락 복구 |
|---|---|---|---|---|
| [EV-TNT-01](../tenant/Tenant_API명세서.md#ev-tnt-01) 지자체 생성 | tenant · `central.tenant.created` | `tenantId`, `tenantName`, `infoChangeNo`, `operationStatus`, `flags`, `appliedNo`, `latestChangeNo`, `appliedAt` | 지자체당 최초 버전 한 건(`uq_document_version_initial`). 종료·종료 확인 보류 시 생성 금지. 등록보다 최신 상태 변경을 받았으면 실제 준비 적용이 확인된 경우만 생성. `tenant_snapshot`은 번호가 더 클 때만 갱신 | F-POL-11 신규 지자체 기본 정책 생성. 누락은 F-POL-16의 하루 한 번 대조에서 정책 이력이 없는 등록 대기·준비 번호만 복구 |
| [EV-TNT-02](../tenant/Tenant_API명세서.md#ev-tnt-02) 지자체 상태 변경 | tenant · `central.tenant.status-changed` | `tenantId`, `changeType`(`SCHEDULE`·`REPLACE`·`CANCEL`·`APPLY`), `changeNo`, `appliedNo`, `operationStatus`, `appliedAt`, `endedAt`, `reservation.reservationNo`·`targetStatus`·`effectiveAt`, `closedReservationNo` | `changeNo`는 `tenant_snapshot.latest_no`와, `appliedNo`는 `applied_no`와 각각 비교해 더 클 때만 갱신. 더 큰 예약 번호만으로 빠진 `APPLY`를 건너뛰지 않음 | F-POL-16 지자체 변경 반영과 정기 대조. `APPLY`가 아니면 예정만 갱신. `operationStatus = ENDED`인 `APPLY`면 시행 시각이 `endedAt`과 같거나 늦은 예약을 취소하고 EV-POL-03·04. 누락은 하루 한 번 API-TNT-29 대조, 이상 시 즉시 확인 |
| [EV-TNT-03](../tenant/Tenant_API명세서.md#ev-tnt-03) 지자체 이름 등 기본 정보 변경 | tenant · `central.tenant.info-changed` | `tenantId`, `tenantName`, `infoChangeNo` | `tenant_snapshot.info_change_no`보다 클 때만. 정정 표시 필드 없이 정보 변경 번호만 비교 | F-POL-16 흐름 2 이름 사본 갱신. 누락은 하루 한 번 API-TNT-30 대조 |
| [EV-ACC-01](../account/Account_API명세서.md#ev-acc-01) 가입 동의 정리 요청 | account · `central.account.signup-consent-cleanup-requested` | `userId`(API-POL-16의 `accountId`와 같은 값. `consent_request.account_id`와 대조), `signupRequestId`. `flowType`·`reason`은 기록에만 남김 | `consent_request`의 가입 요청 번호 + 회원 번호. 이미 `CLEARED`면 그대로 | F-POL-12 미완료 가입 동의 정리. 탈퇴 차단 뒤에는 원본과 표식을 바꾸지 않음. 그 밖에 기록보다 먼저 오면 `CLEARED`를 먼저 남김. 회원이 다르면 지우지 않고 불일치 기록. 누락 복구는 공통 재시도와 DLQ 재처리 |
| [EV-ACC-04](../account/Account_API명세서.md#ev-acc-04) 탈퇴 확정 | account · `central.account.withdrawal-confirmed`(공통 토픽만. 지역 토픽은 읽지 않음) | `userId`(policy의 `accountId`), `withdrawalRequestId`, `confirmedAt` | `withdrawalRequestId`(`pk_withdrawal_block`), 회원 대조값(`uq_withdrawal_block_member`)과 최초 확정 시각. 새 이벤트 번호로 다시 와도 같은 확정은 한 번 | F-POL-15 탈퇴 회원 이력 정리와 만료 파기. 일반 조회에서 제외하고 원본을 보존한다. 반영 뒤 API-POL-16은 `POL_MEMBER_WITHDRAWN`. 누락 복구는 공통 재시도와 DLQ 재처리 |
| [EV-NTF-01](../notification/Notification_API명세서.md#ev-ntf-01) 정책 공지 처리 회신 | notification · `central.notification.policy-notice-processed` | `reservationId`, `versionId`, `changeNo`, `noticeAction`(EV-POL-04에 보낸 값 그대로), `result`(`DONE`·`IGNORED`), `processedAt` | `notice_dispatch`의 예약 + 버전 + 변경 순서 + 작업. `completed_at`이 비어 있을 때만 `processedAt`을 기록. `DONE`·`IGNORED` 모두 그 요청을 닫음 | F-POL-05·07·08·16의 공지 완료 확인. 회신이 없고 같은 업무 키로 전송 대기 중인 EV-POL-04가 없으면 다시 보냄. 5분(안) 미확인이면 EV-COM-01. `tenantId`·`noticeId`는 쓰지 않음 |

## 6. 오류 코드 전체

| 코드 | HTTP | 시민·호출자 안내 | API·예외 | 재시도 |
|---|---|---|---|---|
| POL_INVALID_INPUT | 400 | 입력값을 확인해 주세요. | 전체. API-POL-08·09 F-POL-05 E2, API-POL-06·10 F-POL-06 E2, API-POL-20 F-POL-18 E1, API-POL-12·13 F-POL-07 E3(분실 기준 범위, 월별 운영시간·휴무 입력 오류) | 고쳐서 다시 |
| POL_INTERNAL_AUTH_REQUIRED | 401 | 내부 인증이 필요합니다. | 내부 API 공통 인증 실패. API-POL-20 F-POL-18 E1 | 인증 확인 뒤 |
| POL_FORBIDDEN | 403 | 권한이 없습니다. | API-POL-05~15·20~22. F-POL-06·17·18 E1, R-POL-01, 관리자 접근 거부는 EV-POL-02 | 안 됨 |
| POL_TENANT_MISMATCH | 403 | 대상 지자체가 호출 지역과 다릅니다. | API-POL-18·19 F-POL-14 제공 범위, API-POL-20 F-POL-18 E1 | 안 됨 |
| POL_IMPORT_NOT_FOUND | 404 | 검토할 이관 자료가 없습니다. | API-POL-21·22 F-POL-17 E1 | 수신 확인 뒤 |
| POL_IMPORT_CONFLICT | 409 | 최신 원본 차수와 확정 여부를 확인해 주세요. | API-POL-20 F-POL-18 E2, API-POL-22 F-POL-17 E3 | 최신본 조회 |
| POL_IMPORT_INCOMPLETE | 409 | 확인이 필요한 정책 항목이 남았습니다. | API-POL-22 F-POL-17 E2 | 보완 뒤 |
| POL_DOCUMENT_NOT_PUBLIC | 404 | 공개된 문서가 아닙니다. | API-POL-01·02 F-POL-01 E1 | 공개된 지자체로 |
| POL_VERSION_NOT_FOUND | 404 | 버전을 찾을 수 없습니다. | API-POL-02 F-POL-01 기본 흐름 2, API-POL-07·11 F-POL-06 E1 | 목록 다시 조회 |
| POL_TENANT_NOT_FOUND | 404 | 지자체를 찾을 수 없습니다. | API-POL-03 F-POL-02 E1, API-POL-17 F-POL-10 E1, API-POL-18·19 F-POL-14 E1 | 번호 확인 |
| POL_BASE_CHANGED | 409 | 다른 변경이 먼저 반영됐습니다. 최신 일정으로 다시 검토해 주세요. | API-POL-08·09 F-POL-05 E1, API-POL-12·13 F-POL-07 E3, API-POL-14·15 F-POL-08 E1 · S1 E1, API-POL-22 F-POL-17 E3 | 다시 조회 뒤 검토 |
| POL_RESERVATION_INVALID | 409 | 대상 예약이 이미 시행됐거나 취소됐습니다. | API-POL-09 F-POL-05 E1, API-POL-13 F-POL-07 E3, API-POL-15 F-POL-08 E1 · S1 E2 | 다시 조회 |
| POL_SCHEDULE_INVALID | 409 | 시행 시각을 확인해 주세요. | API-POL-09 F-POL-05 E1, API-POL-13 F-POL-07 E3, API-POL-15 F-POL-08 E1 · S1 E2 | 시각 조정 |
| POL_REVIEW_INCOMPLETE | 409 | 영향받는 예약의 검토가 끝나지 않았습니다. | API-POL-09 F-POL-05 E1, API-POL-13 F-POL-07 E3, API-POL-15 F-POL-08 E1 · S1 E2 | 검토 뒤 다시 |
| POL_FEE_OUT_OF_RANGE | 409 | 최대 초과 요금이 저장 범위를 초과합니다. | API-POL-13 F-POL-07 E3 · S1 E2 | 요금·상한 조정 |
| POL_RULE_MISMATCH | 409 | 제출한 조건이 계산 결과와 다릅니다. | API-POL-13 F-POL-07 E3 · S1 E2 | 검토 뒤 다시 |
| POL_REFUND_RULE_REQUIRED | 409 | 환불 기준을 먼저 정해 주세요. | API-POL-13 F-POL-07 E3, API-POL-15 F-POL-08 E2 | 환불 기준 등록 뒤 |
| POL_PRODUCT_CONFLICT | 409 | 상품 구성을 확인해 주세요. | API-POL-13 F-POL-07 S1 E2, API-POL-15 F-POL-08 E1 | 구성 수정 |
| POL_TENANT_NOT_SAVABLE | 409 | 지금 상태의 지자체에는 저장할 수 없습니다. | API-POL-12·13 F-POL-07 E1, API-POL-14·15 F-POL-08 E3 · S1 E3, API-POL-20 F-POL-18 E3, API-POL-22 F-POL-17 E4 | 상태 확인 뒤 |
| POL_KEY_CONFLICT | 409 | 이전 요청과 내용이 다릅니다. | API-POL-09·13·15, API-POL-20 F-POL-18 E2, API-POL-22 F-POL-17 E3 | 새 키로 |
| POL_CONSENT_CLEARED | 409 | 정리된 가입 요청입니다. | API-POL-16 F-POL-09 흐름 1, F-POL-12 흐름 3·E1 | 안 됨 |
| POL_MEMBER_WITHDRAWN | 409 | 탈퇴한 회원입니다. | API-POL-16 F-POL-09 흐름 1, F-POL-15 흐름 1 | 안 됨 |
| POL_CONSENT_INPUT_CONFLICT | 409 | 처음 제출한 내용과 다릅니다. | API-POL-16 F-POL-09 흐름 1 | 처음 입력으로 |
| POL_PRESENTATION_EXPIRED | 409 | 동의 목록이 만료됐습니다. | API-POL-16 F-POL-09 E1 | 새 목록·새 요청 |
| POL_PRESENTATION_MISMATCH | 409 | 동의 목록과 제출 내용이 맞지 않습니다. | API-POL-16 F-POL-09 E1 | 새 목록·새 요청 |
| POL_REQUIRED_NOT_AGREED | 409 | 필수 항목에 동의해야 합니다. | API-POL-16 F-POL-09 E1 | 새 목록·새 요청 |
| POL_TENANT_STATUS_UNAVAILABLE | 503 | 지자체 상태를 확인하지 못했습니다. 잠시 후 다시 시도해 주세요. | API-POL-01·02 F-POL-01 E2, API-POL-03 F-POL-02 E2, API-POL-12·13 F-POL-07 E2, API-POL-14·15 F-POL-08 E3 · S1 E3, API-POL-20 F-POL-18 E3, API-POL-22 F-POL-17 E4 | 잠시 후 |
| POL_PRESENTATION_UNAVAILABLE | 503 | 동의 목록을 만들지 못했습니다. 다시 조회해 주세요. | API-POL-04 F-POL-04 E1 | 잠시 후 |
| POL_CONSENT_HISTORY_UNAVAILABLE | 503 | 동의 이력을 불러오지 못했습니다. | API-POL-05 F-POL-03 E1 | 잠시 후 |
| POL_CONSENT_UNCONFIRMED | 503 | 동의 기록 결과를 확인하지 못했습니다. | API-POL-16 F-POL-09 E2 | 같은 본문으로 |
| POL_SNAPSHOT_UNAVAILABLE | 503 | 정책 원본을 확인하지 못했습니다. | API-POL-17 F-POL-10 E1, API-POL-18·19 F-POL-14 E1 | 준비 확인은 재조회, 사본은 기존 값 유지 뒤 다시 |

**오류 코드가 아닌 값으로 답하는 예외**

| 예외 흐름 | 답하는 방식 |
|---|---|
| F-POL-01 A1 취소된 버전 | API-POL-02의 200, `status = CANCELLED`와 `currentVersionId` |
| F-POL-02 A1 판매 상품 없음, E1 구매 불가 | API-POL-03의 200, 빈 `products`와 `isPurchasable` |
| F-POL-04 A1 활성 지자체 없음 | API-POL-04의 201, 약관만 담은 목록 |
| F-POL-05 A1·A2, F-POL-07 A1·A2, F-POL-08 A1 | 변경 요청의 `action`과 응답의 `isImmediate`, `results[].outcome` |
| S1 E2(검토 단계) | 검토 API의 200, `conflicts`와 `isSavable = false` |
| F-POL-10 E1의 미충족 | API-POL-17의 200, 실제 값 |
| F-POL-14 E2 | API-POL-19의 `lastChangeNo`를 호출자가 사본과 비교해 버림 |
| F-POL-11 E1~E3, F-POL-12 E1~E3, F-POL-13 E1·E2, F-POL-15 E1·E2, F-POL-16 E1~E3 | HTTP 요청이 없는 기능(1.1). 재처리, 보류, EV-COM-01 |

## 7. 미정
이 절의 외부 협의 항목은 제안이다. 이미 확정한 경로·이벤트 번호와 내부 처리 기준은 유지하고, 상대 서비스의 변경이나 운영 승인이 필요한 범위만 협의한다.


| 질문 | 영향받는 API·이벤트 | 협의 대상 | 확정 시점 |
|---|---|---|---|
| [확인 필요] [문서별 버전 확인 상태](#pol-consent-version-check)에 따라 확인 중과 버전 없음을 구분하는 표시 문구와 재조회 방법 | API-POL-05 | 시민앱 | 화면 연동 때 |
| [제안] 준비 단계 자동 수집, 최초 전체 기관 명단 대조 책임, 참고 원문의 개인정보 제거 책임과 허용 범위, 기관별 출처·단위 변환·전체 차수와 정정 전달 보장, 월별 운영시간·휴무 후보와 누락·충돌 항목별 사유를 확인 키에 연결하는 방법, 미지원 항목 및 비교 화면 | API-POL-20·21·22, API-POL-17 | integration·웹·공통 설계 담당 | 전환 시험 전 |
| 시행 직전 취소 누락의 재확인 절차(기능명세서 5.2). `TERMINATE`인 EV-POL-03을 시행 여부와 무관하게 빼는 것은 rental·billing 모두 확정 | EV-POL-03, API-POL-19 | rental·billing, 공통 설계 9·10장 | 사본 대조 확정 때 |
| 월별 운영시간·휴무 사본을 사전 조회와 첫 승인 때 각각 확인하도록 D-RNT-90 적용 범위 협의 | EV-POL-01, API-POL-19 | 지역 rental | 신규 대여 연동 전 |
| 지역 rental의 정기 대조 1시간(안)과 거절 직후 복구의 같은 지자체 10분 1회(안) | API-POL-18·19 | rental(D-RNT-116·135) | 부하 측정 뒤 |
| EV-COM-01의 경보 종류 코드, 5분 기준(안), `validUntil` 24시간(안), 인프라 경보와의 중복 방지 | EV-COM-01 | 한일(notification), 인프라팀 | 한일 님 확인 때 |
| EV-POL-02의 수집처 형식과 연결 방식, 보관 책임, 하루 한 번 대조. 접근 거부도 이벤트 번호로 대조한다(D-POL-21) | EV-POL-02 | 인프라팀, 한일(policy ERD) | 인프라 협의 뒤 |
| [제안] policy가 버전별 동의 항목(`itemCode`)과 표시 문구를 제공한다. 상품 종류(`productType`) 목록은 billing과 맞춘다 | API-POL-04·05·16, 1.3 | 한일, 앱·웹, billing | 화면 연동 전 |
| 최소 고지 기간(일반 7일(안), 불리한 변경 30일(안)). 약관과 지자체 운영 정책에 공통 설정을 적용한다([2.8](#pol-change-common)) | API-POL-08·09·12~15 | 운영 담당 | 정책 입력 전 |
| S1을 검토 API와 저장 API로 나눈 것, `followUps`로 후속 예약을 확인하는 방식, 취소된 버전의 원문을 공개 열람에서 주지 않는 것 | API-POL-02·08·09·12~15 | 한일, 웹·앱 | 화면 연동 전 |
| [탈퇴 증빙 보존 기준과 만료 점검](Policy_기능명세서.md#pol-withdrawal-review), [통지 지연·경합 처리](#pol-withdrawal-processing)(확인 필요) | F-POL-15 탈퇴 회원 이력 정리와 만료 파기, EV-ACC-04·01, API-POL-05·16 | 개인정보·운영 담당, account | 운영 전 |

<a id="pol-withdrawal-processing" name="pol-withdrawal-processing"></a>
### F-POL-15 탈퇴 회원 이력 정리와 만료 파기 적용 범위와 미정 사항

공통 [EV-ACC-04 탈퇴 확정](../account/Account_API명세서.md#ev-acc-04)을 받으면 [회원 차단 표식](Policy_ERD.md#316-withdrawal_block)과 처리 이력을 한 트랜잭션에서 기록한다. 반영 전에는 기존 동의가 조회되고 재확인에 `RECORDED`가 나올 수 있다. 커밋 뒤에는 API-POL-05에서 제외하고 API-POL-16의 새 신청과 재확인을 모두 거절한다.

기존 `withdrawal_cleanup`의 삽입 트리거는 신청과 선택을 삭제한다. 차단 처리에서는 이 테이블을 읽기만 한다. `withdrawal_block`에는 회원 번호 원문·동의 내용·보존 기한을 넣지 않는다.

**수신 전환과 되돌리기**

1. 새 스키마를 먼저 적용한다. EV-ACC-04 수신은 `moduta.policy.withdrawal.enabled=false`가 기본이다. 다른 리스너의 시작 설정은 바꾸지 않는다. 전환 전에 account와 대조할 최초 시점과 파티션별 소비 위치를 확인한다. 미수신 탈퇴 건을 배제할 수 없는 동안에는 API-POL-05·16의 해당 요청을 차단한다. 대상을 구분할 수 없으면 두 경로를 닫고, 원본 삭제 위험이 있는 EV-ACC-01은 account와 발행·처리 보류를 조율한다.
2. 수신을 끈 채로 모든 Policy 인스턴스를 교체한다. 조회·기록·재확인과 가입 정리가 모두 `withdrawal_block`을 확인하고 이전 판으로 가는 요청과 처리 중인 작업이 없음을 확인한다. 그 뒤 `moduta.policy.withdrawal.enabled=true`를 명시해 다시 배포한다. 전체 수신 설정 `spring.kafka.listener.auto-startup=false`이면 켜지지 않는다.
3. `policy-central`은 저장된 위치부터 이어 받는다. 첫 구독 등 유효한 위치가 없으면 `earliest`로 **남아 있는** 이벤트부터 읽는다. [공통 규격](../공통_API·DB규격.md) 4.3의 토픽 보관 기간은 10일이다. 이미 만료됐거나 발행되지 않은 건은 복구되지 않는다. 보관 기한 전에 지연량과 재시도·실패 토픽을 확인하고, 비활성 기간을 포함해 account 최초 확정 원본과 차단·정리 기록을 대조한다. 누락은 account에 같은 내용과 새 이벤트 번호로 재전송을 요청한다([#633](https://github.com/MoDuTa/backend/issues/633) 자동 재전송은 미정). 누락·상충이 해소된 범위부터 요청과 보류한 처리를 재개한다.
4. 되돌릴 때에는 수신을 먼저 끄고 처리 중인 작업이 끝난 뒤에도 두 표식을 모두 읽는 판을 유지한다. 수신 중단은 기존 차단을 해제하지 않는다. 새 표식을 모르는 판으로 되돌려야 하면 교체 전에 API-POL-05·16을 닫고 해당 판의 가입 정리 처리를 막는다. 표식과 소비 위치는 유지하고 호환 판 복구와 2~3단계 확인 전에는 열지 않는다.

| 상황 | 현재 처리와 확인할 내용 |
|---|---|
| 미수신·지연(확인 필요) | 공통 재시도와 실패 토픽 재처리를 사용한다. 발행 누락·장기 지연 대조와 재전송 간격, 차단 공백의 허용 범위는 account와 맞춘다. |
| 중복·충돌 | 같은 이벤트 번호는 공통 중복 제거를 거친다. 새 번호는 탈퇴 요청 번호·회원 대조값·최초 확정 시각이 모두 같아야 같은 확정이다. 일부 키가 겹치고 나머지가 다르면 수신 기록까지 되돌린다. 재시도 후에도 실패하면 실패 토픽에서 해당 이벤트를 찾아 account 담당자와 최초 확정 원본을 대조하고 일치하는 통지만 재처리한다. |
| 동의 기록과 경합 | 회원 잠금 뒤 탈퇴 요청 잠금을 잡는다. 기록이 먼저 커밋되면 그 신청을 보존한 채 숨긴다. 차단이 먼저 커밋되면 대기하던 기록·재확인을 거절한다. |
| 늦은 EV-ACC-01과 재가입 | 차단 회원의 기존 신청·선택을 지우거나 신청 정리 표식을 만들지 않는다. 새 회원 번호의 기록과 공개 원문에는 영향이 없다. |
| 만료와 재처리(확인 필요) | 하루 1회는 제안이다. 기존 `SEPARATED` 중 `expires_at <= 기준 시각`인 처리 건수만 조회한다. 재조회해도 상태·시각·건수를 갱신하지 않는다. 증빙별 만료일이 다를 때의 처리 단위와 실제 파기·완료 기록은 별도 협의한다. |
