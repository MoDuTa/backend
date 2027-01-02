# 청구(billing) 서비스 API 명세서

> [공통 규격](../공통_API·DB규격.md) 1~6장과 8장을 적용합니다.
>
> 외부 API 19개 · 내부 API 6개 · 보내는 이벤트 3개 · 받는 이벤트 13개

- 담당 · 최규성 · 작성일 2026-12-19
- 기준 · [Billing 기능명세서](Billing_기능명세서.md) 0.6·부록 B.4 / 기준 커밋 `e24e18a` / [Billing ERD](Billing_ERD.md) · [SQL](Billing_ERD.sql)
- 경로 · Gateway가 외부 요청에서 `/api`를 뗀 뒤의 서비스 경로입니다. billing은 중앙 서비스 하나(`http://billing.central`)이고 지역 서비스는 이 주소로 직접 부릅니다.
- 이 문서에서 정한 구현 기준 · 경로와 필드 이름, 화면 상태·불가 사유·알림 종류 코드, 목록의 커서 방식, 시민 요청 고유값을 `Idempotency-Key` 헤더로 받는 것, 내부 호출의 멱등 키 구성, 자격·잠금·승계 결과를 200 응답의 상태값으로 답하는 것, ERD의 `arrears_payment.request_id`를 `arrearsPaymentId`로, `succession_request.request_id`를 `successionRequestId`로 내보내는 것(실패 응답의 추적 번호 `requestId`와 겹치지 않게 함), 알림 요청의 발송 유효 시각(안), 수동 확인 건의 대조 결과 기록·종료 API입니다. 계약에 영향이 큰 것은 7장에 적었습니다.

[API 목록](#1-api-목록) · [외부 API](#2-외부-api) · [내부 API](#3-내부-api) · [보내는 이벤트](#4-보내는-이벤트) · [받는 이벤트](#5-받는-이벤트) · [오류 코드 전체](#6-오류-코드-전체) · [미정](#7-미정)

## 1. API 목록

기능명세서 부록 B.4와 0.6(다른 서비스에서 묻는 것)을 대조했습니다. 한 기능의 외부·내부 요청은 별도 번호를 씁니다. HTTP 요청이 없는 기능은 1.1에 적습니다.

| 번호 | 메서드 | 경로 | 호출자 | 기능 | 멱등 키 |
|---|---|---|---|---|---|
| API-BIL-01 | GET | /me/billing/purchase-eligibility | 시민 본인 | F-BIL-01 이용권 구매 가능 여부 확인 | 없음 |
| API-BIL-02 | POST | /me/billing/orders | 시민 본인 | F-BIL-02 이용권 구매 및 발급 | Idempotency-Key(요청 고유값) |
| API-BIL-03 | GET | /me/billing/passes | 시민 본인 | F-BIL-03 내 이용권 목록 및 선택 지자체 상태 조회 · 내 이용권 목록 | 없음 |
| API-BIL-04 | GET | /me/billing/pass-guide | 시민 본인 | F-BIL-03 내 이용권 목록 및 선택 지자체 상태 조회 · 선택 지자체의 구매·대여 안내(A1) | 없음 |
| API-BIL-05 | POST | /me/billing/passes/{passId}/refunds | 시민 본인 | F-BIL-04 이용권 환불 | Idempotency-Key(요청 고유값) |
| API-BIL-06 | GET | /me/billing/arrears | 시민 본인 | F-BIL-05 내 미납 내역 조회 | 없음 |
| API-BIL-07 | POST | /me/billing/arrears-payments | 시민 본인 | F-BIL-06 미납 요금 납부 | Idempotency-Key(요청 고유값) |
| API-BIL-08 | POST | /me/billing/rental-charge-queries | 시민 본인 | F-BIL-07 대여별 청구 상태 조회 · 본인 대여 | 없음(조회 전용) |
| API-BIL-09 | POST | /admin/billing/rental-charge-queries | 지자체 MASTER·GENERAL | F-BIL-07 대여별 청구 상태 조회 · 소속 지자체 대여 | 없음(조회 전용) |
| API-BIL-10 | GET | /me/billing/payment-results | 시민 본인 | F-BIL-08 결제별 청구 반영 결과 조회 | 없음 |
| API-BIL-11 | GET | /admin/billing/arrears-users | 지자체 MASTER·GENERAL | F-BIL-09 지자체 이용자 미납 현황과 미수금 조회 · 이용자별 미납 | 없음 |
| API-BIL-12 | GET | /admin/billing/arrears-users/{userId} | 지자체 MASTER·GENERAL | F-BIL-09 지자체 이용자 미납 현황과 미수금 조회 · 회원의 건별 상세 | 없음 |
| API-BIL-13 | GET | /admin/billing/receivables | 지자체 MASTER·GENERAL | F-BIL-09 지자체 이용자 미납 현황과 미수금 조회 · 정산 화면의 현재 미수금 | 없음 |
| API-BIL-14 | GET | /ops/billing/cases | 중앙 MASTER | F-BIL-21 미결 결제·환불 상태 확인 · 수동 확인 건의 배정 목록 | 없음 |
| API-BIL-15 | POST | /ops/billing/cases/{caseId}/assignments | 중앙 MASTER | F-BIL-21 미결 결제·환불 상태 확인 · 배정·재배정 | expectedAssignSeq 대조 |
| API-BIL-16 | GET | /ops/billing/my-cases | 청구 운영 담당자 | F-BIL-21 미결 결제·환불 상태 확인 · 본인 배정 건 목록 | 없음 |
| API-BIL-17 | GET | /ops/billing/my-cases/{caseId} | 청구 운영 담당자 | F-BIL-21 미결 결제·환불 상태 확인 · 본인 배정 건 상세 | 없음 |
| API-BIL-18 | POST | /ops/billing/my-cases/{caseId}/closures | 청구 운영 담당자 | F-BIL-21 미결 결제·환불 상태 확인 · 원거래 대조 결과 기록과 종료 | 건의 열림 상태 |
| API-BIL-19 | POST | /ops/billing/my-cases/{caseId}/diff-refund-restarts | 청구 운영 담당자 | F-BIL-21 미결 결제·환불 상태 확인 · 실패 확정 뒤 차액 환불 재시작 | expectedAttemptSeq 대조 |
| API-BIL-26 | GET | /ops/billing/operators | 중앙 MASTER | F-BIL-21 미결 결제·환불 상태 확인 · 배정할 수 있는 담당 계정 목록 | 없음 |
| API-BIL-20 | GET | /internal/billing/rental-eligibility | 지역 rental | F-BIL-10 대여 자격 사전 확인 | 없음 |
| API-BIL-21 | POST | /internal/billing/pass-usages | 지역 rental | F-BIL-11 대여 직전 자격 확인과 이용권 사용 표시 · 사용 표시 | Idempotency-Key(대여 요청 번호) |
| API-BIL-22 | GET | /internal/billing/pass-usages/{rentRequestId} | 지역 rental | F-BIL-11 대여 직전 자격 확인과 이용권 사용 표시 · 같은 요청의 진행 결과 확인 | 없음 |
| API-BIL-23 | POST | /internal/billing/withdrawal-locks | account | F-BIL-13 회원 탈퇴 전 청구 확인 | Idempotency-Key(회원 번호 + 탈퇴 요청 번호) |
| API-BIL-24 | POST | /internal/billing/successions | 지역 integration | F-BIL-23 이용권 승계 · 승계 요청 | Idempotency-Key(반영 요청 번호) |
| API-BIL-25 | POST | /internal/billing/succession-result-queries | 지역 integration, tenant | F-BIL-23 이용권 승계 · 저장 결과 조회 | 없음(조회 전용) |

### 1.1 HTTP 요청이 없는 기능

스케줄은 ShedLock으로 한 pod만 실행합니다([공통 규격 10장](../공통_API·DB규격.md#10-공통-테이블) `shedlock`). 잠금이 풀린 뒤 pod 2개가 같은 건을 집어도 유일 제약과 조건을 건 갱신으로 한쪽만 반영합니다(ERD 3장).

| 기능 | 시작 조건·주기 | 복수 pod에서 한 번만 되게 하는 방법 | 예외 흐름과 결과 |
|---|---|---|---|
| S1 원 결제 시도 확인(공통 흐름) | F-BIL-21 미결 결제·환불 상태 확인의 1분 주기 안에서 실행 | 주문·미납 결제 요청의 `status` 조건 갱신 | S1 E1 결과 확인 불가는 확인 중 유지. S1 E2 종료된 시도의 성공은 반영하지 않고 `LATE_SUCCESS` 확인 건을 엶 |
| F-BIL-02 이용권 구매 및 발급 · F-BIL-06 미납 요금 납부의 결제 생성 다시 부르기 | 결제 생성 응답이 없을 때 1초 → 2초 → 4초(안) 간격으로 같은 번호로 | payment가 같은 원 업무 번호에 같은 결제를 답함. billing은 `payment_id`가 빈 행에만 저장 | F-BIL-02 E3, F-BIL-06 E4. 그래도 받지 못하면 F-BIL-21로 이어짐 |
| F-BIL-12 도난 요금 정정과 차액 환불 요청 | EV-RNT-02의 다음 확정 차수 수신, 보관한 정정이 있는 미납 결제의 종료 | `pk_charge_revision`, `rental_charge.applied_revision` 조건 갱신 | F-BIL-12 E1 보관(EV-BIL-01 미발행). F-BIL-12 E2·E3 최종 거절을 EV-BIL-01 `REJECTED`로 발행하고 `CORRECTION_REJECTED` 확인 건(여는 때 닫음)과 EV-COM-01 한 번 |
| F-BIL-14 이용권 상품 사본 갱신 | EV-POL-01·03 수신, 하루 한 번 대조, policy 무응답이면 1시간(안) 뒤 재시도. 10분(안)마다 `policy_sync`를 보고 행이 없거나, `retry_at`이 됐거나, `retry_at` 없이 `synced_at`(마지막 전체 대조)에서 하루가 지난 지자체가 있으면 전체를 대조. `retry_at`이 아직 되지 않은 지자체는 이때도, 이벤트를 받아도 복구하지 않음. 행이 하나도 없을 때 API-POL-18이 답하지 않으면 다음 10분(안)에 다시 | 지자체의 `policy_sync` 행 잠금과 `last_change_seq` 비교 | F-BIL-14 E1 미반영 상품은 API-BIL-01·02에서 `PRODUCT_NOT_SYNCED`. F-BIL-14 E2 기존 사본 유지 |
| F-BIL-15 이용권 사용 표시 해제 | EV-RNT-08 수신, 하루 한 번 오래 남은 사용 표시 확인 | `pk_pass_usage`와 이전 상태 조건. 하루 한 번 경보는 설정 `moduta.billing.stale-usage-cron`의 시각(기본 오전 9시(안))에 보내고, 기준일을 원인 번호로 써서 notification이 한 건으로 봄 | F-BIL-15 E1 확정 뒤에 온 해제는 무시 |
| F-BIL-16 대여 확정과 이용권 유효기간 시작 | EV-RNT-01 수신 | `pk_pass_usage`, `uq_usage_rental`, 이전 상태 조건 | F-BIL-16 E1 해제된 요청도 유효 사용으로 기록. F-BIL-16 E2 환불 중이면 확정 보관, 환불됨이면 `REFUNDED_PASS_RIDE` 기록(여는 때 닫음) |
| F-BIL-17 대여 요금 확정과 미납 등록 | EV-RNT-02 수신 | `pk_charge_revision`, `uq_arrears_rental`, `applied_revision` 조건 갱신 | F-BIL-17 E1 저장한 결과의 EV-BIL-01만 다시 발행(보관 중이면 미발행), 같은 차수의 내용 불일치는 `CHARGE_CONFLICT` 확인 건(여는 때 닫음)과 EV-COM-01. F-BIL-17 E2 EV-BIL-01 지연 중에는 rental의 반영 대기 유지 |
| F-BIL-18 결제 종료와 청구 반영 | EV-PAY-01 수신 또는 F-BIL-21의 최종 응답 확인 | 주문·미납 결제 요청의 `status` 조건 갱신, `uq_pass_order` | F-BIL-18 E1 종료된 시도의 성공·대상 금액 불일치는 `LATE_SUCCESS`·`RESULT_MISMATCH` 확인 건(배정 대상)과 EV-COM-01 한 번 |
| F-BIL-19 환불 결과 반영 | EV-PAY-02·03 수신, API-BIL-05의 즉시 완료 응답, F-BIL-21의 최종 결과 확인 | 환불 시도의 `status` 조건 갱신(D-BIL-45) | F-BIL-19 E1 다른 시도·금액 불일치는 상태 유지, `RESULT_MISMATCH` 확인 건(배정 대상)과 EV-COM-01 한 번 |
| F-BIL-20 회원 탈퇴 취소와 확정 | EV-ACC-03·04 수신 | `pk_withdrawal_lock`과 `status = 'PROCESSING'` 조건 갱신 | F-BIL-20 E1 이용권을 소멸시키지 않고 `WITHDRAWAL_CONFLICT` 확인 건과 EV-COM-01 한 번. 맞는 확정을 반영할 때 닫음. 담당자가 다시 보낸 확정도 충돌이면 EV-COM-01을 다시 보냄. 이미 탈퇴가 확정된 회원이면 닫힌 확인 건만 남김 |
| F-BIL-21 미결 결제·환불 상태 확인 | 1분 주기. 확인 간격은 기능명세서 0.5. 청구 담당 계정 상태 통지 수신, 하루 한 번 account 대조 | `next_check_at`이 된 행을 지자체별로 나눠 집고 `status` 조건 갱신. 배정 해제는 담당 계정 사본을 바꾼 트랜잭션에서 그 계정의 열린 건만 배정 당시 버전 조건으로 갱신. 하루 한 번 account 대조는 설정 `moduta.billing.operator-copy-cron`(기본 새벽 4시(안))에 시작 | F-BIL-21 E1 상태 유지. F-BIL-21 E2 확인 10회나 20분을 넘으면 EV-COM-01 한 번(`ops_alerted_at`), 차액 환불은 배정된 활성 계정에 EV-BIL-03 한 번(`operator_alerted_at`). 활성 계정이 없으면 다음 확인 때 다시 봄. F-BIL-21 E3은 API-BIL-17~19의 403 |
| F-BIL-22 지자체 상태 사본 갱신과 운영 중지·종료 시 이용권 보유자 알림 | EV-TNT-02·03 수신, 1분(안)마다 남은 알림 작업의 묶음 처리(회원 1,000명(안)씩), 하루 한 번 사본 대조, 사본에 없는 지자체의 API-BIL-01·02·04 요청 뒤 한 번(같은 지자체는 1분(안)에 한 번) | 지자체의 `tenant_snapshot` 행 잠금과 번호 비교, `pk_closure_notice_job`, `last_user_id` 조건 갱신, `pk_closure_notice_sent`. 하루 한 번 대조는 설정 `moduta.billing.tenant-copy-cron`(기본 새벽 3시 30분(안))에 시작 | F-BIL-22 E1 사본·알림 변화 없음. F-BIL-22 E2 더 큰 적용 번호가 반영됐거나 작업을 저장한 때부터 72시간(안)이 지나면 작업을 `STOPPED`로 끝냄. 실패한 작업은 다음 1분(안)에 `last_user_id` 다음부터 이어서 함 |
| F-BIL-23 이용권 승계 · 승계 대기 발급(P1) | 1분(안) 주기. 탈퇴 처리 중이 아니고, 막는 이용권·주문이 없거나 원래 만료 시각이 지난 승계 대기가 있는 회원·지자체마다 따로 처리해, 한 건이 실패해도 나머지를 계속함 | 회원 행 잠금 뒤 이용권·주문·탈퇴 잠금을 다시 읽고 `current_state = 'WAITING'` 조건 갱신, `uq_pass_succession` | F-BIL-23 E4와 탈퇴 처리 중은 대기 유지. 원래 만료 시각이 지났으면 막는 이용권·주문이 있어도 `LAPSED`로 끝내고 알림 없음. F-BIL-23 E5는 탈퇴 확정(F-BIL-20)이 `VOID`로 끝냄 |
| 아웃박스 발행 | EV-BIL-01과 EV-BIL-03·EV-COM-01을 나눠 발행(D-BIL-27) | `FOR UPDATE SKIP LOCKED`(공통 규격 10장) | 실패하면 공통 규격 4.3의 간격으로 재시도 |

### 1.2 요청과 응답의 공통 기준

- `/me`, `/admin`, `/ops` 요청은 `Authorization: Bearer <access-token>`을 보냅니다. Gateway가 세션과 역할을 요청마다 확인하고 `X-User-ID`, `X-User-Role`, `X-User-Tenant-ID`, `X-Session-ID`, `X-Session-Version`, `X-Request-ID`를 붙입니다. billing은 이 값만 믿습니다.
- billing은 중앙 서비스라 Gateway의 지역 선택(`X-Tenant-ID`)을 쓰지 않습니다. 시민 요청의 대상 지자체는 쿼리나 본문의 `tenantId`로 받습니다. 지자체 관리자는 `X-User-Tenant-ID`의 소속 지자체만 조회하고 요청에 다른 지자체를 넣어도 쓰지 않습니다.
- `/me`는 일반 세션에서 씁니다. 처리 중 제한 세션(탈퇴 처리 중)은 API-BIL-06·07·10만 통과합니다(Gateway R-GWY-03).
- `/ops/billing`은 허용 IP로 막지 않고 로그인한 역할별로만 열립니다(Gateway D-GWY-07, 12/19 변경). 중앙 MASTER는 API-BIL-14·15·26, 청구 운영 담당자는 API-BIL-16~19만 씁니다. 청구 운영 담당자의 요청에는 Gateway가 검증한 `X-Account-Status-Version`이 있어야 합니다. ROOT와 account 운영 담당자 역할만으로는 쓸 수 없습니다(Gateway D-GWY-07).
- 내부 API는 `X-Internal-Service`, `X-Internal-Token`으로 호출 서비스를 확인합니다. 호출자 값은 서비스 이름(`rental`, `integration`, `account`)이고 지역 서비스는 `X-Tenant-ID`에 자기 지자체 번호를 넣습니다(공통 규격 3장 3번). 본문의 `tenantId`가 `X-Tenant-ID`와 다르면 거절합니다.
- DB의 행 수준 보안(RLS)은 쓰지 않습니다. 지자체 관리자 조회는 billing이 `X-User-Tenant-ID`를 `tenant_id` 조건에 넣어 거릅니다(D-BIL-55).
- 번호는 문자열입니다. billing이 발급하는 번호는 소문자 UUIDv7 36자, 대여 번호는 `{지자체 번호}-{UUIDv7}` 40자, 차액 환불의 환불 사유 번호는 `{대여 번호}:{확정 차수}:{시도 순번}` 80자 이하입니다(D-BIL-49). 상품 번호는 policy의 상품 코드입니다.
- 단건 금액은 JSON 정수(원), 여러 건을 더한 합계는 10진 문자열입니다. 차수·순번·버전은 JSON 정수, 시각은 한국 시간대 ISO 8601입니다.
- 목록은 `size` 기본 20, 최대 100이고 `cursor`는 서버가 준 값을 그대로 다시 보냅니다. 마지막이면 `page.nextCursor`가 null입니다. 조건을 바꾸면 첫 쪽부터 조회합니다.
- 시민의 변경 요청(API-BIL-02·05·07)은 `Idempotency-Key`를 요청 고유값으로 저장합니다(80자 이하, 앱이 UUIDv7로 발급). 회원 안에서 같은 키와 같은 입력이면 처음 시도의 지금 상태를 답하고, 같은 키에 다른 입력이면 409 `BIL_KEY_CONFLICT`입니다. 공통 멱등 키 테이블을 쓰지 않고 업무 테이블에 두므로 24시간 뒤에도 같은 키가 새 거래를 만들지 않습니다(ERD 5장).
- 모든 API에 6장의 공통 오류 400 `BIL_INVALID_INPUT`이, 내부 API에는 403 `BIL_FORBIDDEN`도 더해집니다. 401과 역할 불일치의 403은 Gateway가 답합니다. 실패 응답은 `code`, `message`, `requestId`뿐입니다.
- 응답 표의 NULL Y는 값이 없을 때 null을 보낸다는 뜻입니다.

**상태·코드 값**

| 값 종류 | 코드 | 뜻 |
|---|---|---|
| 이용권 화면 상태 `displayStatus`(R-BIL-03, 조회할 때 계산) | UNUSED | 사용 전 |
| | VALID | 유효 |
| | UNAVAILABLE | 사용 불가(대여 제한 또는 지자체 운영 제한) |
| | EXPIRED | 만료 |
| | REFUNDING · REFUNDED · VOID | 환불 중 · 환불 · 소멸(저장 상태와 같음) |
| | SUCCESSION_WAITING | 승계 대기(발급 전) |
| 구매·대여 불가 사유 `blockReasons[]` | WITHDRAWAL_IN_PROGRESS | 탈퇴 처리 중이거나 탈퇴가 확정됨 |
| | ARREARS | 전국 미납으로 대여 제한 중 |
| | TENANT_RESTRICTED | 지자체 상태 사본의 판정값으로 제한(적용 시각이 지난 예정 포함) |
| | PASS_OWNED | 만료 전 발급 이용권 보유 |
| | PASS_REFUNDING | 환불 중 이용권 있음 |
| | ORDER_PENDING | 결제 대기 구매 주문 있음 |
| | PRODUCT_NOT_ON_SALE | 판매 중지 상품 |
| | PRODUCT_NOT_SYNCED | 상품 사본에 없거나 시행 전인 상품, 현재 정책 버전 없음 |
| | PASS_NOT_FOUND · PASS_EXPIRED | 쓸 수 있는 이용권 없음 · 이용권 만료(대여 안내와 내부 자격 확인) |
| 저장 상태 | ERD의 CHECK 값 그대로 | `purchase_order.status`, `pass.status`, `pass_usage.status`, `pass_refund.status`, `arrears.status`, `arrears_payment.status`, `charge_correction.status`, `succession_request.outcome` 등 |

## 2. 외부 API

<a id="api-bil-01"></a>

### 2.1 API-BIL-01 이용권 구매 가능 여부 확인

- GET `/me/billing/purchase-eligibility` · F-BIL-01 이용권 구매 가능 여부 확인 · D-BIL-01·02·19·22·61
- 시민 본인, 일반 세션. 구매를 예약하지 않습니다. 지자체 상태는 자기 사본으로만 보고 tenant에 묻지 않습니다. 불가 사유(F-BIL-01 E1)는 오류가 아니라 200 응답의 `isPurchasable = false`와 `blockReasons`로 답합니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| query | tenantId | string | Y | 지자체 번호 | 숫자 3자리 |
| query | productId | string | Y | 상품 번호(policy의 상품 코드) | 40자 이하 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.tenantId | string | N | 지자체 번호 |
| 200 | data.productId | string | N | 상품 번호 |
| 200 | data.isPurchasable | boolean | N | 지금 구매할 수 있는지 |
| 200 | data.blockReasons | string[] | N | 불가 사유 코드(1.2). 구매 가능이면 빈 배열 |
| 200 | data.changeSeq | integer | Y | 그 지자체에서 지금 시행 중인 정책 버전의 변경 순서(`policy_copy.change_seq`). API-BIL-02의 `confirmedChangeSeq`에 그대로 넣음. 시행 중인 버전이 없으면 null |
| 200 | data.productName | string | Y | 상품 이름. 사본에 없는 상품이면 null |
| 200 | data.price | integer | Y | 현재 가격(원). 0이면 무료 이용권 |
| 200 | data.rideMinutes | integer | Y | 1회 이용 시간(분) |
| 200 | data.validDays | integer | Y | 유효기간(일) |
| 200 | data.refundWindowDays | integer | Y | 미사용 환불 신청 기한(일) |
| 200 | data.partialRefund | string | Y | 사용 후 부분환불. `NONE` 안 함, `PRORATED` 남은 일수 비례 |
| 200 | data.unpaidTotal | string | Y | 전국 미납 총액(원). `ARREARS`일 때만 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 200 | — | 탈퇴 처리 중, 전국 미납, 구매가 제한된 지자체, 보유 이용권(환불 중 포함), 결제 대기 구매 주문, 판매 중지·미반영 상품. `blockReasons`로 답함 | F-BIL-01 E1 · F-BIL-14 E1 |
| 503 | BIL_TENANT_COPY_MISSING | 지자체 상태 사본에 그 지자체가 없음. 응답과 따로 tenant에 한 번 물어 사본을 채움 | F-BIL-01 E2 |

```http
GET /me/billing/purchase-eligibility?tenantId=001&productId=PASS_30D HTTP/1.1
Authorization: Bearer <access-token>
```

```json
{
  "data": {
    "tenantId": "001",
    "productId": "PASS_30D",
    "isPurchasable": true,
    "blockReasons": [],
    "changeSeq": 12,
    "productName": "30일권",
    "price": 30000,
    "rideMinutes": 60,
    "validDays": 30,
    "refundWindowDays": 7,
    "partialRefund": "NONE",
    "unpaidTotal": null
  }
}
```

<a id="api-bil-02"></a>

### 2.2 API-BIL-02 이용권 구매 요청

- POST `/me/billing/orders` · F-BIL-02 이용권 구매 및 발급 · D-BIL-01·03·04·19·22·24·38·47·57·61·71
- 시민 본인, 일반 세션. 회원 행을 잡고 자격을 다시 확인한 뒤 구매 주문을 결제 대기로 먼저 저장하고, 구매 주문 번호로 payment에 결제 생성([API-PAY-07](../payment/Payment_API명세서.md#api-pay-07))을 요청합니다. 앱은 받은 `paymentId`로 payment에 승인을 요청합니다. 최종 결과는 EV-PAY-01로 반영되고 API-BIL-10에서 확인합니다.
- 같은 `Idempotency-Key`와 같은 입력이면 원 주문의 지금 상태를 200으로 답합니다(F-BIL-02 A1). 결제 번호를 아직 받지 못한 주문이면 같은 주문 번호로 결제 생성을 다시 부릅니다. 취소된 주문 뒤에 다시 사려면 새 키를 씁니다.
- 조건 변경(F-BIL-02 E1의 뒷부분)은 새 조건을 돌려줘야 하므로 오류가 아니라 200 응답의 `result = TERMS_CHANGED`로 답합니다. `confirmedChangeSeq`가 지금 시행 중인 정책 버전의 `changeSeq`와 다르면 그 상품의 조건이 그대로여도 이렇게 답합니다. 앱은 `currentTerms`를 보여 주고 확인받은 뒤 새 `changeSeq`로 다시 요청합니다(D-BIL-19). 주문이 남지 않으므로 같은 `Idempotency-Key`를 써도 됩니다.
- 상품 확인 순서: 시행 중인 버전이 없거나 그 버전에 상품이 없으면 409 `BIL_PRODUCT_NOT_AVAILABLE` → 변경 순서가 다르면 `TERMS_CHANGED`(판매 중지된 상품이면 `currentTerms.isOnSale = false`) → 변경 순서가 같고 판매 중지면 409 `BIL_PRODUCT_NOT_AVAILABLE`. 결제 생성 거절(E2)과 응답 미확인(E3)도 주문이 남으므로 응답의 상태값으로 답합니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | Idempotency-Key | string | Y | 요청 고유값 | 80자 이하. 회원 안에서 유일 |
| body | tenantId | string | Y | 지자체 번호 | 숫자 3자리 |
| body | productId | string | Y | 상품 번호 | 그 지자체의 현재 정책 버전에 있는 상품 |
| body | confirmedChangeSeq | integer | Y | API-BIL-01이 돌려준 변경 순서 | 0 이상 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 201·200 | data.result | string | N | `ORDERED` 주문을 만들었거나 원 주문을 답함, `TERMS_CHANGED` 조건이 바뀌어 주문을 만들지 않음 |
| 201·200 | data.orderId | string | Y | 구매 주문 번호. `TERMS_CHANGED`면 null |
| 201·200 | data.status | string | Y | `PENDING` 결제 대기, `COMPLETED` 완료, `CANCELED` 취소 |
| 201·200 | data.price | integer | Y | 주문 금액(원) |
| 201·200 | data.paymentId | string | Y | 결제 번호. 무료 이용권과 결제 생성 응답을 받지 못한 주문은 null |
| 201·200 | data.isDelayGuided | boolean | Y | 결제 생성 응답을 확인하지 못해 확인 중으로 안내하는지. true면 앱은 API-BIL-10으로 결제 번호를 다시 확인 |
| 201·200 | data.passId | string | Y | 발급된 이용권 번호. 완료된 주문만 |
| 201·200 | data.cancelReason | string | Y | 취소 사유. `PAYMENT_CREATE_REJECTED` 결제 생성 거절, `PAYMENT_NOT_COMPLETED` 결제 실패·취소·만료. 취소된 주문만(`purchase_order.cancel_reason`, D-BIL-57) |
| 200 | data.changeSeq | integer | Y | `TERMS_CHANGED`일 때 지금 시행 중인 정책 버전의 변경 순서 |
| 200 | data.currentTerms | object | Y | `TERMS_CHANGED`일 때 지금 조건. `price`, `rideMinutes`, `validDays`, `refundWindowDays`, `partialRefund`, `isOnSale` |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 200 | — | 시민이 확인한 뒤 시행 중인 정책 버전의 변경 순서가 달라짐. `result = TERMS_CHANGED` | F-BIL-02 E1 |
| 409 | BIL_WITHDRAWAL_IN_PROGRESS | 탈퇴 처리 중이거나 탈퇴가 확정됨 | F-BIL-02 E1 |
| 409 | BIL_ARREARS_RESTRICTED | 전국 미납으로 제한 중 | F-BIL-02 E1 |
| 409 | BIL_PASS_ALREADY_OWNED | 같은 지자체에 만료 전 발급 이용권이나 환불 중 이용권이 있음 | F-BIL-02 E1 |
| 409 | BIL_ORDER_PENDING | 같은 지자체에 다른 요청의 결제 대기 주문이 있음 | F-BIL-02 E1 |
| 409 | BIL_PRODUCT_NOT_AVAILABLE | 판매 중지이거나 사본에 없는 상품, 현재 정책 버전 없음 | F-BIL-02 E1 · F-BIL-14 E1 |
| 201 | — | 결제 생성이 명시적으로 거절됨(payment의 409 `PAY_SOURCE_CONFLICT`, 400). 주문을 `CANCELED`, `cancelReason = PAYMENT_CREATE_REJECTED`로 답함 | F-BIL-02 E2 |
| 201 | — | 결제 생성 응답을 확인할 수 없음. `status = PENDING`, `paymentId = null`, `isDelayGuided = true` | F-BIL-02 E3 |
| 409 | BIL_TENANT_NOT_PURCHASABLE | 지자체 상태 사본의 구매 판정값이 불가(적용 시각이 지난 예정 포함) | F-BIL-02 E4 |
| 503 | BIL_TENANT_COPY_MISSING | 지자체 상태 사본에 그 지자체가 없음. 응답과 따로 tenant에 한 번 물어 사본을 채움 | F-BIL-02 E4 |
| 409 | BIL_KEY_CONFLICT | 같은 요청 고유값에 다른 입력 | 부록 B.1 |

```http
POST /me/billing/orders HTTP/1.1
Authorization: Bearer <access-token>
Idempotency-Key: 0193d4e7-1da0-7fa4-a501-f4c7b1632101
Content-Type: application/json

{"tenantId":"001","productId":"PASS_30D","confirmedChangeSeq":12}
```

```json
{
  "data": {
    "result": "ORDERED",
    "orderId": "0193d4e7-1da0-7fa4-a501-f4c7b1632001",
    "status": "PENDING",
    "price": 30000,
    "paymentId": "0193d4e7-1da0-7fa4-a501-f4c7b1632002",
    "isDelayGuided": false,
    "passId": null,
    "cancelReason": null,
    "changeSeq": null,
    "currentTerms": null
  }
}
```

<a id="api-bil-03"></a>

### 2.3 API-BIL-03 내 이용권 목록

- GET `/me/billing/passes` · F-BIL-03 내 이용권 목록 및 선택 지자체 상태 조회 · D-BIL-02·11
- 시민 본인, 일반 세션. 보유 중(유효·사용 전·사용 불가·환불 중)을 먼저, 각 상태 안에서 최근 발급순으로 줍니다. 승계 대기는 보유 중 아래에 `entryType = SUCCESSION_WAITING`으로 함께 줍니다. 화면 상태와 환불 가능 여부·예상액은 조회 시각으로 계산합니다. 다만 커서로 이어 받는 쪽의 화면 상태는 첫 쪽을 조회한 시각으로 계산합니다. 쪽을 넘기는 사이 만료된 이용권이 보유 중과 지난 이용권에 두 번 나오지 않게 하기 위해서입니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| query | tenantId | string | N | 지자체 번호. 생략하면 전국 | 숫자 3자리 |
| query | scope | string | N | `ALL` 전체(기본), `HOLDING` 보유 중, `PAST` 지난 이용권 | 세 값 |
| query | cursor | string | N | 다음 쪽 커서 | 서버가 준 값 |
| query | size | integer | N | 쪽 크기 | 1~100, 기본 20 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data[].entryType | string | N | `PASS` 발급된 이용권, `SUCCESSION_WAITING` 승계 대기 |
| 200 | data[].passId | string | Y | 이용권 번호. 승계 대기면 null |
| 200 | data[].successionId | string | Y | 승계 저장 번호. 승계 이용권과 승계 대기만 |
| 200 | data[].tenantId | string | N | 지자체 번호 |
| 200 | data[].tenantName | string | Y | 지자체 이름(사본) |
| 200 | data[].issueType | string | N | `PURCHASE` 구매(무료 포함), `SUCCESSION` 승계 |
| 200 | data[].productName | string | N | 상품 이름 |
| 200 | data[].price | integer | N | 가격(원). 승계 이용권은 0 |
| 200 | data[].rideMinutes | integer | N | 1회 이용 시간(분) |
| 200 | data[].validDays | integer | N | 유효기간(일) |
| 200 | data[].status | string | Y | 저장 상태 `ISSUED`·`REFUNDING`·`REFUNDED`·`VOID`. 승계 대기면 null |
| 200 | data[].displayStatus | string | N | 화면 상태(1.2) |
| 200 | data[].displayReasons | string[] | N | 사용 불가 사유 코드(`ARREARS`, `TENANT_RESTRICTED`). 없으면 빈 배열 |
| 200 | data[].issuedAt | string | Y | 발급 시각. 승계 대기면 null |
| 200 | data[].startedAt | string | Y | 유효기간 시작 시각. 사용 전이면 null(첫 대여 때 시작) |
| 200 | data[].expiresAt | string | Y | 만료 시각. 사용 전이면 null. 승계 대기는 원래 만료 시각 |
| 200 | data[].isRefundable | boolean | N | 지금 환불을 신청할 수 있는지 |
| 200 | data[].expectedRefundAmount | integer | Y | 예상 환불액(원). 환불 불가면 null |
| 200 | data[].refundRule | string | Y | 적용될 환불 기준. `FULL` 전액, `PRORATED` 남은 일수 비례 |
| 200 | data[].refundBlockReason | string | Y | 환불 불가 사유. `SUCCESSION_PASS`(기존 운영기관 문의), `EXPIRED`, `WINDOW_PASSED`, `NO_PARTIAL_REFUND`, `FREE_PASS`, `IN_USE`(사용 표시가 남아 있거나 사용이 확정된 대여의 요금 확정을 아직 받지 못함), `NOT_ISSUED`, `WITHDRAWAL_IN_PROGRESS`, `ZERO_AMOUNT` |
| 200 | data[].lastRefund | object | Y | 가장 최근 환불 시도. `refundAttemptId`, `status`, `amount`, `refundRule`, `cardCancelAmount`, `mileageRestoreAmount`(API-BIL-05 응답과 같은 뜻) |
| 200 | page.nextCursor | string | Y | 다음 쪽 커서 |
| 200 | page.size | integer | N | 적용한 쪽 크기 |

이 API에는 고유 오류가 없습니다. 본인 범위만 조회하므로 다른 회원의 이용권은 결과에 들지 않습니다.

```http
GET /me/billing/passes?scope=HOLDING&size=20 HTTP/1.1
Authorization: Bearer <access-token>
```

```json
{
  "data": [
    {
      "entryType": "PASS",
      "passId": "0193d4e7-1da0-7fa4-a501-f4c7b1632003",
      "successionId": null,
      "tenantId": "001",
      "tenantName": "서울",
      "issueType": "PURCHASE",
      "productName": "30일권",
      "price": 30000,
      "rideMinutes": 60,
      "validDays": 30,
      "status": "ISSUED",
      "displayStatus": "UNUSED",
      "displayReasons": [],
      "issuedAt": "2026-12-19T10:00:05+09:00",
      "startedAt": null,
      "expiresAt": null,
      "isRefundable": true,
      "expectedRefundAmount": 30000,
      "refundRule": "FULL",
      "refundBlockReason": null,
      "lastRefund": null
    }
  ],
  "page": { "nextCursor": null, "size": 20 }
}
```

<a id="api-bil-04"></a>

### 2.4 API-BIL-04 선택 지자체의 구매·대여 안내

- GET `/me/billing/pass-guide` · F-BIL-03 내 이용권 목록 및 선택 지자체 상태 조회(A1) · D-BIL-10·11·22·61
- 시민 본인, 일반 세션. 로그인 직후, 새로고침, 지자체 변경 때 앱이 부릅니다. 실제 구매는 API-BIL-02, 실제 대여는 rental의 지자체 확인과 API-BIL-21에서 다시 확인합니다. 앱은 선택이 바뀌면 이전 지자체의 늦은 응답을 버립니다(응답의 `tenantId`로 구분).

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| query | tenantId | string | Y | 선택한 지자체 번호 | 숫자 3자리 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.tenantId | string | N | 선택 지자체 번호 |
| 200 | data.canPurchase | boolean | N | 이용권 구매 진입 가능 여부 |
| 200 | data.canRide | boolean | N | 이용권 사용(대여 진입) 가능 여부 |
| 200 | data.blockReasons | string[] | N | 제한 사유 코드(1.2). 없으면 빈 배열 |
| 200 | data.passId | string | Y | 그 지자체의 지금 이용권 번호. 유효한 이용권이 여러 장이면 대여에 먼저 쓸 것(D-BIL-59) |
| 200 | data.displayStatus | string | Y | 그 이용권의 화면 상태. 이용권이 없으면 null |
| 200 | data.expiresAt | string | Y | 만료 시각 |
| 200 | data.pendingOrderId | string | Y | 결제 대기 구매 주문 번호 |
| 200 | data.unpaidTotal | string | Y | 전국 미납 총액(원). `ARREARS`일 때만 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | BIL_TENANT_REQUIRED | 지자체를 고르지 않음 | F-BIL-03 E1 |
| 503 | BIL_TENANT_COPY_MISSING | 지자체 상태 사본에 그 지자체가 없어 가능 여부를 확정할 수 없음. 응답과 따로 tenant에 한 번 물어 사본을 채움 | F-BIL-03 E1 |

```http
GET /me/billing/pass-guide?tenantId=001 HTTP/1.1
Authorization: Bearer <access-token>
```

```json
{
  "data": {
    "tenantId": "001",
    "canPurchase": false,
    "canRide": true,
    "blockReasons": ["PASS_OWNED"],
    "passId": "0193d4e7-1da0-7fa4-a501-f4c7b1632003",
    "displayStatus": "VALID",
    "expiresAt": "2027-01-18T10:20:00+09:00",
    "pendingOrderId": null,
    "unpaidTotal": null
  }
}
```

<a id="api-bil-05"></a>

### 2.5 API-BIL-05 이용권 환불 요청

- POST `/me/billing/passes/{passId}/refunds` · F-BIL-04 이용권 환불 · D-BIL-02·03·05·09·25·39·45·67
- 시민 본인, 일반 세션. 신청을 받은 시각으로 기한과 금액을 정해 환불 시도를 먼저 저장하고 이용권을 환불 중으로 바꾼 뒤, 환불 시도 번호를 환불 사유 번호로 payment에 환불([API-PAY-08](../payment/Payment_API명세서.md#api-pay-08))을 요청합니다. payment가 카드 취소액 0원으로 바로 완료를 답하면 그 응답으로 `COMPLETED`를 반영하고, 그 밖의 최종 결과는 EV-PAY-02·03으로 반영됩니다. 지자체 상태는 보지 않습니다.
- 같은 `Idempotency-Key`와 같은 입력이면 기존 시도의 지금 상태를 200으로 답하고 payment를 다시 부르지 않습니다(F-BIL-04 A1). 거절이 확정된 뒤 다시 신청하려면 새 키를 씁니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | Idempotency-Key | string | Y | 요청 고유값 | 80자 이하. 회원 안에서 유일 |
| path | passId | string | Y | 이용권 번호 | 본인 이용권 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 201·200 | data.refundAttemptId | string | N | 환불 시도 번호 |
| 201·200 | data.passId | string | N | 이용권 번호 |
| 201·200 | data.status | string | N | `CHECKING` 환불 확인 중, `COMPLETED` 환불 완료, `REJECTED` 환불 거절 |
| 201·200 | data.amount | integer | N | 확정 요청액(원) |
| 201·200 | data.refundRule | string | N | 적용한 환불 기준. `FULL` 전액, `PRORATED` 남은 일수 비례 |
| 201·200 | data.cardCancelAmount | integer | Y | 카드 취소액(원). 환불 완료 뒤에만 |
| 201·200 | data.mileageRestoreAmount | integer | Y | 마일리지 복구액(P). 환불 완료 뒤에만 |
| 201·200 | data.failReason | string | Y | 거절·실패 사유. payment가 접수를 거절했으면 그 오류 코드(`PAY_REFUND_EXCEEDS_BALANCE` 등), 카드 취소가 거절됐으면 `CANCEL_DECLINED` |
| 201·200 | data.requestedAt | string | N | 신청을 받은 시각 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 404 | BIL_PASS_NOT_FOUND | 본인 이용권이 아니거나 없음 | F-BIL-04 E1 |
| 409 | BIL_PASS_NOT_REFUNDABLE | 발급 상태가 아님, 만료, 신청 기한 경과, 부분환불 안 함, 0원 이용권, 산정액 0원. 사유는 API-BIL-03의 `refundBlockReason` | F-BIL-04 E1 |
| 409 | BIL_SUCCESSION_PASS_NOT_REFUNDABLE | 승계 이용권. 기존 운영기관 문의 안내 | F-BIL-04 E1 |
| 409 | BIL_PASS_IN_USE | 해제 대기 중인 사용 표시가 남아 있거나, 사용이 확정된 대여의 요금 확정을 아직 받지 못함(진행 중 대여) | F-BIL-04 E1 |
| 409 | BIL_WITHDRAWAL_IN_PROGRESS | 탈퇴 처리 중이거나 탈퇴가 확정됨 | F-BIL-04 E1 |
| 201 | — | payment가 환불 요청을 받지 않음(API-PAY-08의 404·409·400). `status = REJECTED`로 답하고 이용권은 발급 상태로 돌림 | F-BIL-04 E2 |
| 201 | — | 환불 요청 응답을 확인할 수 없음. `status = CHECKING`으로 답하고 F-BIL-21이 확인 | F-BIL-04 E3 |
| 409 | BIL_KEY_CONFLICT | 같은 요청 고유값에 다른 이용권 | 부록 B.1 |

```http
POST /me/billing/passes/0193d4e7-1da0-7fa4-a501-f4c7b1632003/refunds HTTP/1.1
Authorization: Bearer <access-token>
Idempotency-Key: 0193d4e7-1da0-7fa4-a501-f4c7b1632102
```

```json
{
  "data": {
    "refundAttemptId": "0193d4e7-1da0-7fa4-a501-f4c7b1632004",
    "passId": "0193d4e7-1da0-7fa4-a501-f4c7b1632003",
    "status": "CHECKING",
    "amount": 30000,
    "refundRule": "FULL",
    "cardCancelAmount": null,
    "mileageRestoreAmount": null,
    "failReason": null,
    "requestedAt": "2026-12-19T11:00:00+09:00"
  }
}
```

<a id="api-bil-06"></a>

### 2.6 API-BIL-06 내 미납 내역 조회

- GET `/me/billing/arrears` · F-BIL-05 내 미납 내역 조회 · D-BIL-21
- 시민 본인. 일반 세션과 처리 중 제한 세션에서 씁니다. 합계는 필터와 관계없이 미납 상태인 건으로 계산합니다. 목록은 지자체별로 발생 시각이 오래된 순서입니다. F-BIL-05에는 예외 흐름이 없습니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| query | tenantId | string | N | 지자체 번호. 생략하면 전국 | 숫자 3자리 |
| query | status | string | N | `UNPAID` 미납(기본), `ALL` 납부 완료·취소 포함 | 두 값 |
| query | cursor | string | N | 다음 쪽 커서 | 서버가 준 값 |
| query | size | integer | N | 쪽 크기 | 1~100, 기본 20 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.summary.unpaidTotal | string | N | 전국 미납 총액(원) |
| 200 | data.summary.unpaidCount | integer | N | 전국 미납 건수 |
| 200 | data.summary.isRentalRestricted | boolean | N | 대여 제한 중인지 |
| 200 | data.summary.byTenant[].tenantId | string | N | 지자체 번호 |
| 200 | data.summary.byTenant[].tenantName | string | Y | 지자체 이름(사본) |
| 200 | data.summary.byTenant[].unpaidTotal | string | N | 그 지자체의 미납 합계(원) |
| 200 | data.summary.byTenant[].unpaidCount | integer | N | 그 지자체의 미납 건수 |
| 200 | data.items[].arrearsId | string | N | 미납 번호 |
| 200 | data.items[].rentalId | string | N | 대여 번호 |
| 200 | data.items[].tenantId | string | N | 지자체 번호 |
| 200 | data.items[].reason | string | N | 발생 사유. rental의 종료 사유 코드(`RETURNED`, `ADMIN_RETURN`, `THEFT_CONVERTED`, `THEFT_REPORTED`, `ADMIN_CLOSED`) |
| 200 | data.items[].occurredAt | string | N | 발생 시각 |
| 200 | data.items[].amount | integer | N | 현재 확정액(원) |
| 200 | data.items[].status | string | N | `UNPAID` 미납, `PAID` 납부 완료, `CANCELED` 취소 |
| 200 | data.items[].activeArrearsPaymentId | string | Y | 이 미납을 담고 결제 확인 중인 미납 결제 요청 번호. 없으면 null |
| 200 | data.items[].paidAmount | integer | Y | 최초 납부액(원). 납부 완료만 |
| 200 | data.items[].refundRequestedTotal | integer | N | 환불 예정 총액(원) |
| 200 | data.items[].refundedTotal | integer | N | 환불 완료액(원) |
| 200 | page.nextCursor | string | Y | 다음 쪽 커서 |
| 200 | page.size | integer | N | 적용한 쪽 크기 |

이 API에는 고유 오류가 없습니다.

```http
GET /me/billing/arrears?status=UNPAID HTTP/1.1
Authorization: Bearer <access-token>
```

```json
{
  "data": {
    "summary": {
      "unpaidTotal": "3000",
      "unpaidCount": 1,
      "isRentalRestricted": true,
      "byTenant": [
        { "tenantId": "001", "tenantName": "서울", "unpaidTotal": "3000", "unpaidCount": 1 }
      ]
    },
    "items": [
      {
        "arrearsId": "0193d4e7-1da0-7fa4-a501-f4c7b1632005",
        "rentalId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632010",
        "tenantId": "001",
        "reason": "RETURNED",
        "occurredAt": "2026-12-18T19:30:00+09:00",
        "amount": 3000,
        "status": "UNPAID",
        "activeArrearsPaymentId": null,
        "paidAmount": null,
        "refundRequestedTotal": 0,
        "refundedTotal": 0
      }
    ]
  },
  "page": { "nextCursor": null, "size": 20 }
}
```

<a id="api-bil-07"></a>

### 2.7 API-BIL-07 미납 요금 납부 요청

- POST `/me/billing/arrears-payments` · F-BIL-06 미납 요금 납부 · D-BIL-03·04·24·47·57
- 시민 본인. 일반 세션과 처리 중 제한 세션에서 씁니다. 지자체 상태를 보지 않으므로 운영 중지·종료·정리 완료 뒤에도 받습니다. 대상과 건별 금액을 확정해 미납 결제 요청을 먼저 저장하고, 그 번호를 원 업무 번호로, 미납 번호를 원 업무 항목 번호로 payment에 결제 생성([API-PAY-07](../payment/Payment_API명세서.md#api-pay-07))을 요청합니다.
- 같은 `Idempotency-Key`와 같은 입력이거나, 진행 중 시도의 전체 대상과 일치하면 기존 시도를 200으로 답합니다(F-BIL-06 A1). 결제 번호를 아직 받지 못한 시도면 같은 번호로 결제 생성을 다시 부릅니다.
- 같은 고유값으로 `arrearsIds`를 생략하면 지자체만 같아도 같은 입력으로 봅니다. 그사이 미납이 달라져도 처음 시도를 답하기 위해서입니다.
- 다른 고유값으로 진행 중 시도를 안내받은 요청은 그 고유값도 그 시도에 연결해 둡니다(`arrears_payment_key`). 그 시도가 끝난 뒤 같은 고유값과 같은 입력으로 다시 오면 그 시도의 지금 상태를 200으로 답하고, 다른 입력이면 409 `BIL_KEY_CONFLICT`입니다. 결제가 끝나 다시 내려면 앱이 새 고유값을 보냅니다.
- 오류로 거절한 요청의 고유값은 저장하지 않습니다. 같은 고유값으로 다시 오면 그때의 상태로 다시 확인합니다.
- 겹친 항목(F-BIL-06 E2)은 오류 응답에 담지 않습니다. 앱이 API-BIL-06을 다시 조회해 `activeArrearsPaymentId`가 있는 건으로 보여 줍니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | Idempotency-Key | string | Y | 요청 고유값 | 80자 이하. 회원 안에서 유일 |
| body | tenantId | string | Y | 지자체 번호. 한 요청에 한 지자체 | 숫자 3자리 |
| body | arrearsIds | string[] | N | 납부할 미납 번호. 생략하면 그 지자체의 본인 미납 전체 | 지정하면 1~100건, 중복 없음 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 201·200 | data.arrearsPaymentId | string | N | 미납 결제 요청 번호 |
| 201·200 | data.tenantId | string | N | 지자체 번호 |
| 201·200 | data.status | string | N | `CHECKING` 결제 확인 중, `APPLIED` 반영 완료, `ENDED` 결제 종료 |
| 201·200 | data.totalAmount | integer | N | 전체 결제액(원) |
| 201·200 | data.items[].arrearsId | string | N | 미납 번호 |
| 201·200 | data.items[].amount | integer | N | 건별 결제 금액(원) |
| 201·200 | data.paymentId | string | Y | 결제 번호. 결제 생성 응답을 받지 못했으면 null |
| 201·200 | data.isDelayGuided | boolean | N | 확인 중으로 안내하는지. true면 앱은 API-BIL-10으로 결제 번호를 다시 확인 |
| 201·200 | data.endReason | string | Y | 결제 종료 사유. `PAYMENT_CREATE_REJECTED` 결제 생성 거절, `PAYMENT_NOT_COMPLETED` 결제 실패·취소·만료. `ENDED`만(`arrears_payment.end_reason`, D-BIL-57) |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 409 | BIL_ARREARS_INVALID_TARGET | 다른 회원·지자체의 미납이 섞였거나 납부·취소된 건을 고름, 납부할 미납이 없음. 목록 새로고침 안내 | F-BIL-06 E1 |
| 409 | BIL_ARREARS_PAYMENT_IN_PROGRESS | 진행 중 시도와 일부 대상이 겹침 | F-BIL-06 E2 |
| 201 | — | 결제 생성이 명시적으로 거절됨(payment의 409 `PAY_SOURCE_CONFLICT`, 400). `status = ENDED`, `endReason = PAYMENT_CREATE_REJECTED`. 새 키로 다시 결제할 수 있음 | F-BIL-06 E3 |
| 201 | — | 결제 생성 응답을 확인할 수 없음. `status = CHECKING`, `paymentId = null`, `isDelayGuided = true` | F-BIL-06 E4 |
| 409 | BIL_KEY_CONFLICT | 같은 요청 고유값에 다른 입력 | 부록 B.1 |

```http
POST /me/billing/arrears-payments HTTP/1.1
Authorization: Bearer <access-token>
Idempotency-Key: 0193d4e7-1da0-7fa4-a501-f4c7b1632103
Content-Type: application/json

{"tenantId":"001","arrearsIds":["0193d4e7-1da0-7fa4-a501-f4c7b1632005"]}
```

```json
{
  "data": {
    "arrearsPaymentId": "0193d4e7-1da0-7fa4-a501-f4c7b1632006",
    "tenantId": "001",
    "status": "CHECKING",
    "totalAmount": 3000,
    "items": [
      { "arrearsId": "0193d4e7-1da0-7fa4-a501-f4c7b1632005", "amount": 3000 }
    ],
    "paymentId": "0193d4e7-1da0-7fa4-a501-f4c7b1632007",
    "isDelayGuided": false,
    "endReason": null
  }
}
```

<a id="api-bil-08"></a>

### 2.8 API-BIL-08 대여별 청구 상태 조회(본인)

- POST `/me/billing/rental-charge-queries` · F-BIL-07 대여별 청구 상태 조회 · D-BIL-06·21
- 시민 본인, 일반 세션. 조회 전용이고 대여 번호 목록이 길어 POST로 받습니다. billing에 저장된 요금 확정 기록의 회원이 `X-User-ID`와 같은 대여만 답합니다. 범위 밖이거나 요금 확정이 아직 없는 대여는 결과에서 빠지고(F-BIL-07 E1), 화면은 rental이 준 대여 목록에 있는데 결과에 없는 대여를 미확정으로 표시합니다. rental을 부르지 않습니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| body | rentalIds | string[] | Y | 대여 번호 목록 | 1~100건, 각 40자 이하 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data[].rentalId | string | N | 대여 번호 |
| 200 | data[].chargeStatus | string | N | `NO_CHARGE` 0원 확정(추가 요금 없음), `UNPAID` 미납, `PAID` 납부 완료, `CANCELED` 취소 |
| 200 | data[].amount | integer | N | 확정 요금(원). 미납이 있으면 현재 확정액 |
| 200 | data[].arrearsId | string | Y | 관련 미납 번호. 0원 확정이면 null |
| 200 | data[].refundRequestedTotal | integer | N | 환불 예정 총액(원) |
| 200 | data[].refundedTotal | integer | N | 환불 완료액(원) |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 200 | — | 접근 범위가 확인되지 않은 대여는 결과에서 뺌. 있는지 없는지도 드러내지 않음 | F-BIL-07 E1 |

```http
POST /me/billing/rental-charge-queries HTTP/1.1
Authorization: Bearer <access-token>
Content-Type: application/json

{"rentalIds":["001-0193d4e7-1da0-7fa4-a501-f4c7b1632010","001-0193d4e7-1da0-7fa4-a501-f4c7b1632011"]}
```

```json
{
  "data": [
    {
      "rentalId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632010",
      "chargeStatus": "UNPAID",
      "amount": 3000,
      "arrearsId": "0193d4e7-1da0-7fa4-a501-f4c7b1632005",
      "refundRequestedTotal": 0,
      "refundedTotal": 0
    }
  ]
}
```

<a id="api-bil-09"></a>

### 2.9 API-BIL-09 대여별 청구 상태 조회(지자체 관리자)

- POST `/admin/billing/rental-charge-queries` · F-BIL-07 대여별 청구 상태 조회 · D-BIL-06·21
- 지자체 MASTER·GENERAL. 요금 확정 기록의 지자체가 `X-User-Tenant-ID`와 같은 대여만 답합니다. 요청에 다른 지자체의 대여 번호를 넣어도 결과에서 빠집니다. 요청·응답 필드는 API-BIL-08과 같고, 응답에 `data[].userId`(회원 번호)가 더해집니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| body | rentalIds | string[] | Y | 대여 번호 목록 | 1~100건, 각 40자 이하 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data[].rentalId | string | N | 대여 번호 |
| 200 | data[].userId | string | N | 회원 번호 |
| 200 | data[].chargeStatus | string | N | API-BIL-08과 같음 |
| 200 | data[].amount | integer | N | 확정 요금(원) |
| 200 | data[].arrearsId | string | Y | 관련 미납 번호 |
| 200 | data[].refundRequestedTotal | integer | N | 환불 예정 총액(원) |
| 200 | data[].refundedTotal | integer | N | 환불 완료액(원) |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 200 | — | 소속 지자체가 아닌 대여는 결과에서 뺌 | F-BIL-07 E1 |

```http
POST /admin/billing/rental-charge-queries HTTP/1.1
Authorization: Bearer <access-token>
Content-Type: application/json

{"rentalIds":["001-0193d4e7-1da0-7fa4-a501-f4c7b1632010","002-0193d4e7-1da0-7fa4-a501-f4c7b1632012"]}
```

```json
{
  "data": [
    {
      "rentalId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632010",
      "userId": "0193d4e7-1da0-7fa4-a501-f4c7b1632900",
      "chargeStatus": "UNPAID",
      "amount": 3000,
      "arrearsId": "0193d4e7-1da0-7fa4-a501-f4c7b1632005",
      "refundRequestedTotal": 0,
      "refundedTotal": 0
    }
  ]
}
```

<a id="api-bil-10"></a>

### 2.10 API-BIL-10 결제별 청구 반영 결과 조회

- GET `/me/billing/payment-results` · F-BIL-08 결제별 청구 반영 결과 조회 · D-BIL-04
- 시민 본인. 일반 세션과 처리 중 제한 세션에서 씁니다. 그 시도에 저장된 결과만 답하고 payment를 부르지 않습니다. 원 결제 상태와 결제 화면의 유효 시각은 billing이 저장하지 않으므로 이 응답에 없고, 앱이 받은 `paymentId`로 payment([API-PAY-06](../payment/Payment_API명세서.md#api-pay-06) 내 결제 상태 조회의 `expiresAt`)에서 봅니다(D-BIL-53). F-BIL-08에는 예외 흐름이 없습니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| query | paymentId | string | 조건부 | 결제 번호 | 세 값 가운데 하나만 |
| query | orderId | string | 조건부 | 구매 주문 번호 | 세 값 가운데 하나만 |
| query | arrearsPaymentId | string | 조건부 | 미납 결제 요청 번호 | 세 값 가운데 하나만 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.sourceType | string | N | `PASS_PURCHASE` 구매 주문, `ARREARS_PAYMENT` 미납 결제 요청. payment의 `sourceType`과 같은 값 |
| 200 | data.sourceId | string | N | 구매 주문 번호 또는 미납 결제 요청 번호 |
| 200 | data.applyStatus | string | N | `CHECKING` 확인 중, `APPLIED` 반영 완료, `ENDED` 종료. 구매 주문은 `PENDING`·`COMPLETED`·`CANCELED`를 이 순서로 대응 |
| 200 | data.paymentId | string | Y | 결제 번호. 아직 받지 못했으면 null |
| 200 | data.productName | string | Y | 주문 때 저장한 상품 이름. 구매 주문이면 발급 전이거나 취소됐어도 답함(D-BIL-58). 미납 결제 요청이면 null |
| 200 | data.passId | string | Y | 발급된 이용권 번호. 구매 주문의 반영 완료만 |
| 200 | data.paidArrearsCount | integer | Y | 그 시도에서 납부 반영된 건수. 반영 전이거나 종료했으면 0. 구매 주문이면 null |
| 200 | data.isRentalRestricted | boolean | N | 지금 대여 제한 중인지 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 404 | BIL_ATTEMPT_NOT_FOUND | 본인의 구매 주문이나 미납 결제 요청이 아님 | 6.2 공통(본인 범위) |

```http
GET /me/billing/payment-results?orderId=0193d4e7-1da0-7fa4-a501-f4c7b1632001 HTTP/1.1
Authorization: Bearer <access-token>
```

```json
{
  "data": {
    "sourceType": "PASS_PURCHASE",
    "sourceId": "0193d4e7-1da0-7fa4-a501-f4c7b1632001",
    "applyStatus": "APPLIED",
    "paymentId": "0193d4e7-1da0-7fa4-a501-f4c7b1632002",
    "productName": "30일권",
    "passId": "0193d4e7-1da0-7fa4-a501-f4c7b1632003",
    "paidArrearsCount": null,
    "isRentalRestricted": false
  }
}
```

<a id="api-bil-11"></a>

### 2.11 API-BIL-11 지자체 이용자별 미납 조회

- GET `/admin/billing/arrears-users` · F-BIL-09 지자체 이용자 미납 현황과 미수금 조회 · D-BIL-08
- 지자체 MASTER·GENERAL. `X-User-Tenant-ID`의 소속 지자체만 집계합니다. 응답에 이용자 확인값을 붙이고, 화면은 이용자 표시 정보를 받을 때 이 값을 account(Account F-ACC-21 지자체 이용자 최소 정보 제공)에 그대로 넘깁니다. 확인값은 지자체 번호, 응답한 회원 번호 목록, 만료 시각을 billing이 서명한 값이고 요청한 관리자 계정은 담지 않습니다(D-BIL-62). F-BIL-09에는 예외 흐름이 없습니다.
- 확인값의 형식은 [API-ACC-42](../account/Account_API명세서.md#api-acc-42)를 따릅니다. billing은 발급 시각에 5분을 더해 만료 시각을 정하고 여유를 더하지 않습니다. account는 두 서비스의 시계 차이를 고려해 만료까지 330초(5분 + 여유 30초) 남은 값까지 받습니다. 서명 키는 `moduta.billing.user-verify-key`로 받고, 값이 없으면 API-BIL-11·12만 500으로 실패합니다. 확인할 수 없는 값을 답하지 않기 위해서입니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| query | status | string | N | `UNPAID` 미납이 있는 이용자(기본), `ALL` 납부 완료·취소 이력 포함 | 두 값 |
| query | userId | string | N | 특정 회원 번호. 미납이 없어도 그 지자체에서 이용권을 샀거나 미납이 있었던 회원이면 답함 | 40자 이하 |
| query | cursor | string | N | 다음 쪽 커서 | 서버가 준 값 |
| query | size | integer | N | 쪽 크기 | 1~100, 기본 20 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.receivable.totalAmount | string | N | 소속 지자체의 현재 미수금 총액(원) |
| 200 | data.receivable.count | integer | N | 현재 미수금 건수 |
| 200 | data.users[].userId | string | N | 회원 번호 |
| 200 | data.users[].unpaidAmount | string | N | 그 회원의 미납 금액 합계(원) |
| 200 | data.users[].unpaidCount | integer | N | 미납 건수 |
| 200 | data.users[].lastOccurredAt | string | Y | 최근 미납 발생 시각. 미납 이력이 없으면 null |
| 200 | data.userVerifyToken | string | N | 이용자 확인값 |
| 200 | data.userVerifyExpiresAt | string | N | 확인값 만료 시각(발급 뒤 5분) |
| 200 | page.nextCursor | string | Y | 다음 쪽 커서 |
| 200 | page.size | integer | N | 적용한 쪽 크기 |

이용자는 회원 번호 순서로 줍니다. 쪽을 넘기는 동안 미납이 바뀌어도 순서가 그대로라 빠지는 이용자가 없습니다. 이 API에는 고유 오류가 없습니다. `userId`로 찾은 회원이 그 지자체 이용 이력이 없으면 `data.users`가 빈 배열입니다.

```http
GET /admin/billing/arrears-users?status=UNPAID&size=20 HTTP/1.1
Authorization: Bearer <access-token>
```

```json
{
  "data": {
    "receivable": { "totalAmount": "3000", "count": 1 },
    "users": [
      {
        "userId": "0193d4e7-1da0-7fa4-a501-f4c7b1632900",
        "unpaidAmount": "3000",
        "unpaidCount": 1,
        "lastOccurredAt": "2026-12-18T19:30:00+09:00"
      }
    ],
    "userVerifyToken": "<signed-token>",
    "userVerifyExpiresAt": "2026-12-19T11:05:00+09:00"
  },
  "page": { "nextCursor": null, "size": 20 }
}
```

<a id="api-bil-12"></a>

### 2.12 API-BIL-12 회원의 미납 건별 상세(지자체 관리자)

- GET `/admin/billing/arrears-users/{userId}` · F-BIL-09 지자체 이용자 미납 현황과 미수금 조회 · D-BIL-08
- 지자체 MASTER·GENERAL. 선택한 회원의 소속 지자체 미납만 건별로 줍니다. 다른 지자체의 미납과 전국 합계는 주지 않습니다. 이 응답에도 그 회원 한 명의 이용자 확인값을 붙입니다. 형식과 만료 시각은 API-BIL-11과 같습니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | userId | string | Y | 회원 번호 | 40자 이하 |
| query | status | string | N | `UNPAID`(기본), `ALL` | 두 값 |
| query | cursor | string | N | 다음 쪽 커서 | 서버가 준 값 |
| query | size | integer | N | 쪽 크기 | 1~100, 기본 20 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.userId | string | N | 회원 번호 |
| 200 | data.items[].arrearsId | string | N | 미납 번호 |
| 200 | data.items[].rentalId | string | N | 대여 번호 |
| 200 | data.items[].reason | string | N | 발생 사유(rental의 종료 사유 코드) |
| 200 | data.items[].occurredAt | string | N | 발생 시각 |
| 200 | data.items[].amount | integer | N | 현재 확정액(원) |
| 200 | data.items[].status | string | N | `UNPAID`, `PAID`, `CANCELED` |
| 200 | data.userVerifyToken | string | N | 이용자 확인값 |
| 200 | data.userVerifyExpiresAt | string | N | 확인값 만료 시각(발급 뒤 5분) |
| 200 | page.nextCursor | string | Y | 다음 쪽 커서 |
| 200 | page.size | integer | N | 적용한 쪽 크기 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 404 | BIL_USER_NOT_FOUND | 그 지자체에서 이용권을 샀거나 미납이 있었던 회원이 아님 | 6.2 공통(소속 범위) |

```http
GET /admin/billing/arrears-users/0193d4e7-1da0-7fa4-a501-f4c7b1632900 HTTP/1.1
Authorization: Bearer <access-token>
```

```json
{
  "data": {
    "userId": "0193d4e7-1da0-7fa4-a501-f4c7b1632900",
    "items": [
      {
        "arrearsId": "0193d4e7-1da0-7fa4-a501-f4c7b1632005",
        "rentalId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632010",
        "reason": "RETURNED",
        "occurredAt": "2026-12-18T19:30:00+09:00",
        "amount": 3000,
        "status": "UNPAID"
      }
    ],
    "userVerifyToken": "<signed-token>",
    "userVerifyExpiresAt": "2026-12-19T11:05:00+09:00"
  },
  "page": { "nextCursor": null, "size": 20 }
}
```

<a id="api-bil-13"></a>

### 2.13 API-BIL-13 지자체 현재 미수금 조회

- GET `/admin/billing/receivables` · F-BIL-09 지자체 이용자 미납 현황과 미수금 조회 · D-BIL-08
- 지자체 MASTER·GENERAL. 지자체 정산 화면이 settlement(Settlement F-SET-01)의 월 정산 값과 함께 보여 주는 현재 미수금입니다. 기간 말 미수금은 주지 않습니다. 요청 값이 없습니다.

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.tenantId | string | N | 소속 지자체 번호 |
| 200 | data.totalAmount | string | N | 현재 미수금 총액(원) |
| 200 | data.count | integer | N | 현재 미수금 건수 |
| 200 | data.asOf | string | N | 조회 기준 시각 |

이 API에는 고유 오류가 없습니다.

```http
GET /admin/billing/receivables HTTP/1.1
Authorization: Bearer <access-token>
```

```json
{"data":{"tenantId":"001","totalAmount":"3000","count":1,"asOf":"2026-12-19T11:00:00+09:00"}}
```

<a id="api-bil-14"></a>

### 2.14 API-BIL-14 수동 확인 건의 배정 목록

- GET `/ops/billing/cases` · F-BIL-21 미결 결제·환불 상태 확인 · D-BIL-36·42·46
- 중앙 MASTER. 배정 대상(`handling = ASSIGN`)인 열린 건을 연 시각 순서로 줍니다. 배정 전인 건과 담당 계정이 중지돼 해제된 건이 배정 대기입니다. 원거래 내용과 금액은 주지 않습니다(Gateway F-GWY-01 5단계).

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| query | assignState | string | N | `WAITING` 배정 대기(기본), `ASSIGNED` 배정됨, `ALL` | 세 값 |
| query | cursor | string | N | 다음 쪽 커서 | 서버가 준 값 |
| query | size | integer | N | 쪽 크기 | 1~100, 기본 20 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data[].caseId | string | N | 원인 번호 |
| 200 | data[].caseType | string | N | `LATE_SUCCESS` 종료된 결제 시도의 성공, `RESULT_MISMATCH` 결제·환불 결과 불일치, `DIFF_REFUND_FAILED` 차액 환불 실패 확정 |
| 200 | data[].tenantId | string | Y | 지자체 번호 |
| 200 | data[].assigneeId | string | Y | 현재 담당 계정 번호. 배정 대기면 null |
| 200 | data[].assignSeq | integer | N | 배정 변경 순서. API-BIL-15의 `expectedAssignSeq`에 넣음 |
| 200 | data[].assignedAt | string | Y | 배정한 시각 |
| 200 | data[].openedAt | string | N | 연 시각 |
| 200 | page.nextCursor | string | Y | 다음 쪽 커서 |
| 200 | page.size | integer | N | 적용한 쪽 크기 |

이 API에는 고유 오류가 없습니다.

```http
GET /ops/billing/cases?assignState=WAITING HTTP/1.1
Authorization: Bearer <access-token>
```

```json
{
  "data": [
    {
      "caseId": "0193d4e7-1da0-7fa4-a501-f4c7b1632020",
      "caseType": "DIFF_REFUND_FAILED",
      "tenantId": "001",
      "assigneeId": null,
      "assignSeq": 0,
      "assignedAt": null,
      "openedAt": "2026-12-19T09:00:00+09:00"
    }
  ],
  "page": { "nextCursor": null, "size": 20 }
}
```

<a id="api-bil-15"></a>

### 2.15 API-BIL-15 수동 확인 건 배정·재배정

- POST `/ops/billing/cases/{caseId}/assignments` · F-BIL-21 미결 결제·환불 상태 확인 · D-BIL-36·42·46
- 중앙 MASTER. 활성(`ACTIVE`)이고 차단되지 않은 담당 계정 하나를 지정합니다. `assign_seq`가 읽은 값과 같을 때만 순서를 1 올려 배정하고, 같은 트랜잭션에서 이력과 EV-BIL-03(새 담당 계정에만, 재배정이면 이전 담당자 표시)을 기록합니다. 배정 당시의 계정 상태 버전은 billing의 담당 계정 사본에서 읽어 저장합니다. 사본 행을 잡고 확인하므로 계정 중지와 겹쳐도 중지된 계정에 배정이 남지 않습니다(ERD 3.16). account를 부르지 않습니다. 배정할 계정은 [API-BIL-26](#api-bil-26)의 목록에서 고릅니다(D-BIL-52).
- 같은 `expectedAssignSeq`와 같은 `assigneeId`로 다시 오면 이미 반영된 배정을 200으로 답합니다. 그 뒤 배정 변경 순서가 더 올랐으면 `BIL_ASSIGN_SEQ_CONFLICT`입니다.
- 다시 시작한 차액 환불이 또 실패하면 담당자가 그대로여도 `assign_seq`가 오릅니다(D-BIL-68). 목록을 읽은 뒤 이런 일이 있었으면 다른 담당자로 바꾸는 요청은 `BIL_ASSIGN_SEQ_CONFLICT`를 받고 다시 읽습니다.
- 지금 담당자를 다시 지정할 수도 있습니다. 순서가 1 오르고 같은 담당자에게 `ASSIGNED`로 다시 알립니다. 목록을 읽은 뒤 차액 환불이 또 실패해 시스템이 이미 순서를 1 올리고 그 담당자에게 알렸으면, 그 재알림으로 갈음합니다. 지금 배정을 200으로 답하고 순서, 이력, 알림을 더하지 않습니다. `assignedAt`은 중앙 MASTER가 앞서 배정한 시각입니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | caseId | string | Y | 원인 번호 | UUIDv7 |
| body | assigneeId | string | Y | 배정할 담당 계정 번호 | 담당 계정 사본에 있는 계정. API-BIL-26이 준 값 |
| body | expectedAssignSeq | integer | Y | 목록에서 읽은 배정 변경 순서 | 0 이상 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.caseId | string | N | 원인 번호 |
| 200 | data.assigneeId | string | N | 새 담당 계정 번호 |
| 200 | data.assigneeVersion | integer | N | 배정 당시의 계정 상태 버전 |
| 200 | data.assignSeq | integer | N | 올린 뒤의 배정 변경 순서 |
| 200 | data.assignedAt | string | N | 배정한 시각 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 404 | BIL_CASE_NOT_FOUND | 없는 건이거나 배정 대상이 아닌 건(`handling`이 `ASSIGN`이 아님) | F-BIL-21 수동 확인 배정 |
| 409 | BIL_CASE_CLOSED | 이미 닫힌 건 | F-BIL-21 수동 확인 배정 |
| 409 | BIL_ASSIGN_SEQ_CONFLICT | 그사이 배정이 바뀌어 `expectedAssignSeq`가 맞지 않음. 목록을 다시 읽음 | F-BIL-21 수동 확인 배정 |
| 409 | BIL_OPERATOR_NOT_ACTIVE | 담당 계정이 중지됐거나, 사본에 없거나, 같은 버전의 상태 충돌로 차단 중 | F-BIL-21 E3 |

```http
POST /ops/billing/cases/0193d4e7-1da0-7fa4-a501-f4c7b1632020/assignments HTTP/1.1
Authorization: Bearer <access-token>
Content-Type: application/json

{"assigneeId":"0193d4e7-1da0-7fa4-a501-f4c7b1632901","expectedAssignSeq":0}
```

```json
{
  "data": {
    "caseId": "0193d4e7-1da0-7fa4-a501-f4c7b1632020",
    "assigneeId": "0193d4e7-1da0-7fa4-a501-f4c7b1632901",
    "assigneeVersion": 3,
    "assignSeq": 1,
    "assignedAt": "2026-12-19T09:10:00+09:00"
  }
}
```

<a id="api-bil-16"></a>

### 2.16 API-BIL-16 본인 배정 건 목록

- GET `/ops/billing/my-cases` · F-BIL-21 미결 결제·환불 상태 확인 · D-BIL-36·46
- 청구 운영 담당자. `assignee_id`가 `X-User-ID`이고 배정 당시의 계정 상태 버전이 `X-Account-Status-Version`과 같은 열린 건만 연 시각 순서로 줍니다. 요청마다 담당 계정이 사용 중인지와 `X-Account-Status-Version`이 담당 계정 사본의 버전과 같은지 확인합니다. 확인한 직후 계정이 재개되고 새로 배정돼도 이전 로그인의 목록에는 그 건이 나오지 않습니다. 다른 회원의 청구를 찾아보는 기능은 없습니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Account-Status-Version | integer | Y | Gateway가 검증한 로그인 당시 계정 상태 버전 | Gateway가 붙임. 바깥 값은 지워짐 |
| query | cursor | string | N | 다음 쪽 커서 | 서버가 준 값 |
| query | size | integer | N | 쪽 크기 | 1~100, 기본 20 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data[].caseId | string | N | 원인 번호 |
| 200 | data[].caseType | string | N | `LATE_SUCCESS`, `RESULT_MISMATCH`, `DIFF_REFUND_FAILED` |
| 200 | data[].tenantId | string | Y | 지자체 번호 |
| 200 | data[].assignSeq | integer | N | 배정 변경 순서 |
| 200 | data[].assignedAt | string | N | 배정받은 시각 |
| 200 | data[].openedAt | string | N | 연 시각 |
| 200 | page.nextCursor | string | Y | 다음 쪽 커서 |
| 200 | page.size | integer | N | 적용한 쪽 크기 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 403 | BIL_OPERATOR_NOT_ALLOWED | 담당 계정이 중지·차단됐거나 사본에 없음, 로그인 당시 버전이 없거나 사본의 버전과 다름 | F-BIL-21 E3 |

```http
GET /ops/billing/my-cases HTTP/1.1
Authorization: Bearer <access-token>
```

```json
{
  "data": [
    {
      "caseId": "0193d4e7-1da0-7fa4-a501-f4c7b1632020",
      "caseType": "DIFF_REFUND_FAILED",
      "tenantId": "001",
      "assignSeq": 1,
      "assignedAt": "2026-12-19T09:10:00+09:00",
      "openedAt": "2026-12-19T09:00:00+09:00"
    }
  ],
  "page": { "nextCursor": null, "size": 20 }
}
```

<a id="api-bil-17"></a>

### 2.17 API-BIL-17 본인 배정 건 상세

- GET `/ops/billing/my-cases/{caseId}` · F-BIL-21 미결 결제·환불 상태 확인 · D-BIL-36·46
- 청구 운영 담당자. 알림 상세에서 업무를 열 때도 이 API를 부릅니다. 본인 배정인지, 담당 계정이 사용 중인지, `X-Account-Status-Version`·담당 계정 사본의 버전·배정 당시 버전 세 값이 같은지 확인합니다. billing이 저장한 값만 주고, 원거래는 화면이 받은 결제 번호·환불 사유 번호로 payment에서 따로 조회합니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Account-Status-Version | integer | Y | Gateway가 검증한 로그인 당시 계정 상태 버전 | Gateway가 붙임 |
| path | caseId | string | Y | 원인 번호 | UUIDv7 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.caseId | string | N | 원인 번호 |
| 200 | data.caseType | string | N | 확인할 일의 종류 |
| 200 | data.targetType | string | N | 대상 종류. `ORDER`, `ARREARS_PAYMENT`, `PASS_REFUND`, `DIFF_REFUND` |
| 200 | data.targetId | string | N | 대상 번호(구매 주문 번호, 미납 결제 요청 번호, 환불 시도 번호, 환불 사유 번호). 차액 환불 실패 건은 처음 실패한 시도의 환불 사유 번호이고 재시작해도 바뀌지 않음(D-BIL-68) |
| 200 | data.tenantId | string | Y | 지자체 번호 |
| 200 | data.userId | string | Y | 관련 회원 번호 |
| 200 | data.status | string | N | `OPEN` 열림, `CLOSED` 닫힘 |
| 200 | data.assignSeq | integer | N | 배정 변경 순서 |
| 200 | data.detail | object | Y | 받은 값과 저장한 값의 차이 등 확인에 필요한 내용 |
| 200 | data.paymentId | string | Y | 원 결제 번호. 저장한 업무를 찾지 못했거나 결제 번호를 받지 못했으면 null |
| 200 | data.paymentItemId | string | Y | 원 결제 항목 번호. 환불 건(`PASS_REFUND`, `DIFF_REFUND`)에만 있음. 결제 건은 결제 하나에 항목이 여럿일 수 있어 null |
| 200 | data.diffRefund | object | Y | 차액 환불 건일 때. 차액 환불 실패 건은 그 정정의 지금 시도이고 `attemptSeq`를 API-BIL-19의 `expectedAttemptSeq`에 넣음. 결과 불일치 건은 대상 시도이고, 저장한 시도를 찾지 못했으면 null. `rentalId`, `revision`, `attemptSeq`, `refundReasonId`, `amount`, `status`(`WAITING`·`REQUESTED`·`COMPLETED`·`FAILED`), `failReason`, `declineReason`(취소 거절 사유 `NOT_APPROVED`·`OVER_AMOUNT`·`ANOMALY`. payment가 주지 않았으면 null, D-BIL-54) |
| 200 | data.history[].action | string | N | `OPENED`, `ASSIGNED`, `RELEASED`, `CHECKED`, `RESTARTED`, `CLOSED` |
| 200 | data.history[].actorType | string | N | `SYSTEM`, `MASTER`, `OPERATOR` |
| 200 | data.history[].actorId | string | Y | 처리한 계정 번호. 시스템이면 null |
| 200 | data.history[].reason | string | Y | 조치 사유 |
| 200 | data.history[].checkResult | string | Y | 원거래 대조 결과 |
| 200 | data.history[].occurredAt | string | N | 일어난 시각 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 403 | BIL_OPERATOR_NOT_ALLOWED | 본인 배정이 아님(해제·재배정 포함), 담당 계정 중지·차단, 세 버전이 다름 | F-BIL-21 E3 |
| 404 | BIL_CASE_NOT_FOUND | 없는 건이거나 배정 대상이 아닌 건 | F-BIL-21 E3 |

```http
GET /ops/billing/my-cases/0193d4e7-1da0-7fa4-a501-f4c7b1632020 HTTP/1.1
Authorization: Bearer <access-token>
```

```json
{
  "data": {
    "caseId": "0193d4e7-1da0-7fa4-a501-f4c7b1632020",
    "caseType": "DIFF_REFUND_FAILED",
    "targetType": "DIFF_REFUND",
    "targetId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632010:2:1",
    "tenantId": "001",
    "userId": "0193d4e7-1da0-7fa4-a501-f4c7b1632900",
    "status": "OPEN",
    "assignSeq": 1,
    "detail": null,
    "paymentId": "0193d4e7-1da0-7fa4-a501-f4c7b1632007",
    "paymentItemId": "0193d4e7-1da0-7fa4-a501-f4c7b1632008",
    "diffRefund": {
      "rentalId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632010",
      "revision": 2,
      "attemptSeq": 1,
      "refundReasonId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632010:2:1",
      "amount": 1000,
      "status": "FAILED",
      "failReason": "CANCEL_DECLINED",
      "declineReason": "ANOMALY"
    },
    "history": [
      {
        "action": "OPENED",
        "actorType": "SYSTEM",
        "actorId": null,
        "reason": null,
        "checkResult": null,
        "occurredAt": "2026-12-19T09:00:00+09:00"
      }
    ]
  }
}
```

<a id="api-bil-18"></a>

### 2.18 API-BIL-18 원거래 대조 결과 기록과 종료

- POST `/ops/billing/my-cases/{caseId}/closures` · F-BIL-21 미결 결제·환불 상태 확인(수동 확인 종료) · D-BIL-36·51
- 청구 운영 담당자. `LATE_SUCCESS`와 `RESULT_MISMATCH` 건에만 씁니다. 담당자가 원거래를 대조한 결과와 조치 사유를 이력에 남기고 건을 닫습니다. 청구 금액과 상태는 바꾸지 않습니다(R-BIL-07). 차액 환불 실패 건은 환불이 확정될 때 billing이 닫으므로 이 API로 닫지 않고 API-BIL-19에 대조 결과를 함께 담습니다.
- 건이 열려 있을 때만 닫습니다(`UPDATE … WHERE case_id = ? AND status = 'OPEN' AND assignee_id = :본인`). 바뀐 행이 1일 때만 같은 트랜잭션에서 이력에 `CHECKED`(대조 결과)와 `CLOSED`(조치 사유)를 남깁니다. 같은 담당자가 다시 보내면 이미 닫힌 결과를 200으로 답합니다. 중앙 MASTER는 이 경로를 쓸 수 없습니다(D-BIL-51).

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Account-Status-Version | integer | Y | Gateway가 검증한 로그인 당시 계정 상태 버전 | Gateway가 붙임 |
| path | caseId | string | Y | 원인 번호 | UUIDv7 |
| body | checkResult | string | Y | 원거래 대조 결과 | 공백만은 안 됨, 2,000자 이하 |
| body | reason | string | Y | 조치 사유 | 공백만은 안 됨, 2,000자 이하 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.caseId | string | N | 원인 번호 |
| 200 | data.status | string | N | `CLOSED` |
| 200 | data.closedAt | string | N | 닫은 시각 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 403 | BIL_OPERATOR_NOT_ALLOWED | 본인 배정이 아님, 담당 계정 중지·차단, 세 버전이 다름 | F-BIL-21 E3 |
| 404 | BIL_CASE_NOT_FOUND | 없는 건이거나 배정 대상이 아닌 건 | F-BIL-21 E3 |
| 409 | BIL_CASE_TYPE_MISMATCH | 차액 환불 실패 건처럼 이 API로 닫을 수 없는 종류 | F-BIL-21 수동 확인 종료 |

```http
POST /ops/billing/my-cases/0193d4e7-1da0-7fa4-a501-f4c7b1632021/closures HTTP/1.1
Authorization: Bearer <access-token>
Content-Type: application/json

{"checkResult":"payment 거래 조회에서 늦은 승인이 취소된 것을 확인","reason":"추가 조치 없음"}
```

```json
{"data":{"caseId":"0193d4e7-1da0-7fa4-a501-f4c7b1632021","status":"CLOSED","closedAt":"2026-12-19T09:40:00+09:00"}}
```

<a id="api-bil-19"></a>

### 2.19 API-BIL-19 실패 확정 뒤 차액 환불 재시작

- POST `/ops/billing/my-cases/{caseId}/diff-refund-restarts` · F-BIL-21 미결 결제·환불 상태 확인(3단계) · D-BIL-05·21·36·49
- 청구 운영 담당자. 실패가 확정된(`FAILED`) 차액 환불만 다시 시작합니다. 시도 순번을 1 올린 새 환불 사유 번호로 시도 한 건을 `WAITING`으로 저장하고 정정을 환불 대기로 되돌립니다. payment 호출은 다음 1분 주기 확인이 합니다. 금액과 원 결제 항목은 바꾸지 않습니다.
- `expectedAttemptSeq`가 현재 시도 순번과 같고 그 시도가 실패 확정일 때만 엽니다. 이미 같은 순번에서 다음 시도가 열려 있으면 그 시도를 200으로 답합니다(`uq_drefund_open`). 그 다음 시도까지 실패로 확정됐으면 `BIL_ATTEMPT_SEQ_CONFLICT`이고, 상세를 다시 읽은 뒤 새 순번으로 시작합니다.
- 새 시도를 연 트랜잭션에서만 이력에 `CHECKED`(원거래 대조 결과)와 `RESTARTED`(조치 사유)를 남깁니다. 건은 열린 채로 두고 담당자도 바꾸지 않습니다. 새 시도가 완료되면 billing이 건을 닫고, 또 실패하면 같은 담당자에게 다시 알립니다(D-BIL-68).

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Account-Status-Version | integer | Y | Gateway가 검증한 로그인 당시 계정 상태 버전 | Gateway가 붙임 |
| path | caseId | string | Y | 원인 번호 | UUIDv7 |
| body | expectedAttemptSeq | integer | Y | 상세에서 읽은, 실패가 확정된 시도 순번 | 1 이상 |
| body | reason | string | Y | 조치 사유 | 공백만은 안 됨, 2,000자 이하 |
| body | checkResult | string | Y | 원거래 대조 결과 | 공백만은 안 됨, 2,000자 이하 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 201·200 | data.caseId | string | N | 원인 번호 |
| 201·200 | data.refundReasonId | string | N | 새 환불 사유 번호 |
| 201·200 | data.attemptSeq | integer | N | 새 시도 순번 |
| 201·200 | data.amount | integer | N | 환불할 차액(원) |
| 201·200 | data.status | string | N | `WAITING` 저장만 함, `REQUESTED` payment에 요청함 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 403 | BIL_OPERATOR_NOT_ALLOWED | 본인 배정이 아님, 담당 계정 중지·차단, 세 버전이 다름 | F-BIL-21 E3 |
| 404 | BIL_CASE_NOT_FOUND | 없는 건이거나 배정 대상이 아닌 건 | F-BIL-21 E3 |
| 409 | BIL_CASE_TYPE_MISMATCH | 차액 환불 실패 건이 아님 | F-BIL-21 3단계 |
| 409 | BIL_DIFF_REFUND_NOT_FAILED | 앞 시도가 아직 미확정이거나 이미 완료됨. 미확정 중에는 새 시도 번호를 만들지 않음 | F-BIL-21 E2 |
| 409 | BIL_ATTEMPT_SEQ_CONFLICT | `expectedAttemptSeq`가 현재 시도 순번과 다름 | F-BIL-21 3단계 |
| 409 | BIL_CASE_CLOSED | 이미 닫힌 건(지연된 완료가 먼저 확인됨) | F-BIL-21 3단계 |

```http
POST /ops/billing/my-cases/0193d4e7-1da0-7fa4-a501-f4c7b1632020/diff-refund-restarts HTTP/1.1
Authorization: Bearer <access-token>
Content-Type: application/json

{"expectedAttemptSeq":1,"reason":"카드사 취소 한도 복구 확인","checkResult":"원 결제 항목의 환불 가능 잔액 1,000원 확인"}
```

```json
{
  "data": {
    "caseId": "0193d4e7-1da0-7fa4-a501-f4c7b1632020",
    "refundReasonId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632010:2:2",
    "attemptSeq": 2,
    "amount": 1000,
    "status": "WAITING"
  }
}
```

<a id="api-bil-26"></a>

### 2.20 API-BIL-26 배정할 수 있는 담당 계정 목록

- GET `/ops/billing/operators` · F-BIL-21 미결 결제·환불 상태 확인(수동 확인 배정) · D-BIL-42·46·52
- 중앙 MASTER. billing의 담당 계정 사본(`billing_operator`)에서 사용 중(`ACTIVE`)이고 차단되지 않은 계정을 계정 번호 순서로 줍니다. account를 부르지 않습니다. 사본은 EV-ACC-08과 하루 한 번 대조로 맞춘 값이라, 목록을 읽은 뒤 계정이 중지되면 API-BIL-15가 `BIL_OPERATOR_NOT_ACTIVE`로 거절합니다.
- 사본에 이름이 없어 계정 번호만 줍니다(7장). 다른 회원의 청구나 원거래 내용은 주지 않습니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| query | cursor | string | N | 다음 쪽 커서 | 서버가 준 값 |
| query | size | integer | N | 쪽 크기 | 1~100, 기본 20 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data[].accountId | string | N | 담당 계정 번호. API-BIL-15의 `assigneeId`에 넣음 |
| 200 | data[].stateVersion | integer | N | 사본의 계정 상태 버전 |
| 200 | data[].openCaseCount | integer | N | 그 계정에 배정된 열린 건 수 |
| 200 | data[].syncedAt | string | N | 통지나 대조로 사본을 마지막에 맞춘 시각 |
| 200 | page.nextCursor | string | Y | 다음 쪽 커서 |
| 200 | page.size | integer | N | 적용한 쪽 크기 |

이 API에는 고유 오류가 없습니다.

```http
GET /ops/billing/operators HTTP/1.1
Authorization: Bearer <access-token>
```

```json
{
  "data": [
    {
      "accountId": "0193d4e7-1da0-7fa4-a501-f4c7b1632901",
      "stateVersion": 3,
      "openCaseCount": 2,
      "syncedAt": "2026-12-19T04:00:00+09:00"
    }
  ],
  "page": { "nextCursor": null, "size": 20 }
}
```

## 3. 내부 API

내부 API는 그 요청 안에서 다른 서비스를 부르지 않습니다(공통 규격 3.2). 모든 요청에 `X-Internal-Service`, `X-Internal-Token`이 필요하고, 허용하지 않은 서비스나 지역이 맞지 않는 호출은 403 `BIL_INTERNAL_FORBIDDEN`입니다.

<a id="api-bil-20"></a>

### 3.1 API-BIL-20 대여 자격 사전 확인

- GET `/internal/billing/rental-eligibility` · F-BIL-10 대여 자격 사전 확인 · D-BIL-06·16
- 부르는 서비스: 지역 rental(QR 스캔 뒤 잠금 해제 전). 전국 미납, 탈퇴 잠금, 그 지자체의 이용권 자격만 봅니다. 지자체 운영 조건과 반영 대기 요금은 rental이 자기 사본과 중앙 rental로 확인합니다. 이용 불가(F-BIL-10 E1)는 오류가 아니라 200 응답의 `isEligible = false`와 사유로 답합니다. 사유는 미납, 탈퇴 처리 중, 이용권 순서로 처음 걸린 하나입니다(D-BIL-59).
- 무응답: rental은 1초(안)까지 기다리고, 응답이 없으면 사전 조회를 거절하고 잠시 후 다시 하도록 안내합니다(F-BIL-10 E2). 조회라 billing에 남는 것이 없습니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Internal-Service | string | Y | 호출자 | `rental`. 지역은 `X-Tenant-ID` |
| header | X-Internal-Token | string | Y | 내부 인증 | 공통 규격 3장 |
| query | userId | string | Y | 회원 번호 | 40자 이하 |
| query | tenantId | string | Y | 자전거의 지자체 번호 | 호출한 지역과 같음 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.isEligible | boolean | N | 대여 자격이 있는지 |
| 200 | data.rejectReason | string | Y | 불가 사유. `ARREARS` 전국 미납, `WITHDRAWAL_IN_PROGRESS` 탈퇴 처리 중이거나 탈퇴가 확정됨, `PASS_NOT_FOUND` 이용권 없음, `PASS_EXPIRED` 이용권 만료, `PASS_REFUNDING` 환불 중 |
| 200 | data.unpaidTotal | string | Y | 전국 미납 합계(원). `ARREARS`일 때만 |
| 200 | data.passId | string | Y | 쓸 이용권 번호. 자격이 있을 때만. 유효한 이용권이 여러 장이면 먼저 쓸 것 하나(D-BIL-59). rental은 이 값을 API-BIL-21과 EV-RNT-01·02·08의 `passId`에 그대로 씀 |
| 200 | data.rideMinutes | integer | Y | 1회 이용 시간(분) |
| 200 | data.displayStatus | string | Y | `UNUSED` 사용 전, `VALID` 유효 |
| 200 | data.expiresAt | string | Y | 만료 시각. 사용 전이면 null |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 200 | — | 이용 불가. `rejectReason`과 `unpaidTotal`로 답함 | F-BIL-10 E1 |
| (무응답) | — | billing이 1초(안) 안에 답하지 않음. rental이 사전 조회를 거절 | F-BIL-10 E2 |

```http
GET /internal/billing/rental-eligibility?userId=0193d4e7-1da0-7fa4-a501-f4c7b1632900&tenantId=001 HTTP/1.1
X-Internal-Service: rental
X-Tenant-ID: 001
X-Internal-Token: <internal-token>
```

```json
{
  "data": {
    "isEligible": true,
    "rejectReason": null,
    "unpaidTotal": null,
    "passId": "0193d4e7-1da0-7fa4-a501-f4c7b1632003",
    "rideMinutes": 60,
    "displayStatus": "UNUSED",
    "expiresAt": null
  }
}
```

<a id="api-bil-21"></a>

### 3.2 API-BIL-21 이용권 사용 표시

- POST `/internal/billing/pass-usages` · F-BIL-11 대여 직전 자격 확인과 이용권 사용 표시 · D-BIL-06·29
- 부르는 서비스: 지역 rental. 자전거를 선점하고 자기 지자체 상태 사본과 중앙 rental의 이용자 선점 자리를 확인한 뒤에 부릅니다(Rent F-RNT-01 자전거 대여 6단계). billing은 회원 행을 잡고 전국 미납, 탈퇴 잠금, 이용권 자격을 다시 확인한 뒤 대여 요청 번호로 사용 표시를 기록합니다.
- 대여 요청 번호는 모든 지자체가 함께 쓰는 멱등 키이므로 호출한 지역이 발급한 번호만 받습니다. 형식이 다르면 400 `BIL_INVALID_INPUT`, 앞 3자리나 `tenantId`가 호출한 지역과 다르면 403 `BIL_FORBIDDEN`이고 아무것도 기록하지 않습니다.
- 멱등 키는 대여 요청 번호입니다(`pk_pass_usage`). 같은 번호와 같은 내용으로 다시 오면 사용 표시가 남아 있을 때 처음 승인 결과를, 확정·무효로 끝난 요청이면 그 상태를 200으로 답합니다. 이미 해제된 요청은 거절합니다. 자격 불충족 거절은 기록하지 않으므로 같은 번호로 다시 오면 그때의 상태로 다시 판정합니다. 거절 순서는 API-BIL-20의 사유와 같습니다(D-BIL-59).
- 무응답: rental은 1초(안)까지 기다리고, 응답이 없거나 실패면 실패를 확정해 선점을 풀고 EV-RNT-08을 보냅니다. billing은 사용 표시가 없어도 EV-RNT-08로 그 요청을 해제됨으로 기록하므로, 늦게 도착한 사용 표시는 거절됩니다(F-BIL-11 E2, F-BIL-15).

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Internal-Service | string | Y | 호출자 | `rental`. 지역은 `X-Tenant-ID` |
| header | X-Internal-Token | string | Y | 내부 인증 | 공통 규격 3장 |
| header | Idempotency-Key | string | Y | 대여 요청 번호 | 본문의 `rentRequestId`와 같음 |
| body | rentRequestId | string | Y | 대여 요청 번호 | rental이 발급한 `지자체 번호-UUIDv7` 40자(Rent D-RNT-68). 앞 3자리가 호출한 지역과 같음 |
| body | userId | string | Y | 회원 번호 | 40자 이하 |
| body | tenantId | string | Y | 지자체 번호 | 호출한 지역과 같음 |
| body | passId | string | Y | 이용권 번호(API-BIL-20이 준 값) | 그 회원·지자체의 이용권 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.rentRequestId | string | N | 대여 요청 번호 |
| 200 | data.status | string | N | `MARKED` 사용 표시, `USED` 사용 확정, `INVALID` 무효 |
| 200 | data.passId | string | N | 이용권 번호 |
| 200 | data.rideMinutes | integer | N | 1회 이용 시간(분) |
| 200 | data.expiresAt | string | Y | 만료 시각. 사용 전이면 null |
| 200 | data.markedAt | string | Y | 사용 표시 시각 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 409 | BIL_USAGE_RELEASED | 이미 해제된 요청(해제가 먼저 온 경우 포함) | F-BIL-11 E1 · F-BIL-11 E2 |
| 409 | BIL_ARREARS_RESTRICTED | 전국 미납으로 제한 중 | F-BIL-11 E1 |
| 409 | BIL_WITHDRAWAL_IN_PROGRESS | 탈퇴 처리 중이거나 탈퇴가 확정됨 | F-BIL-11 E1 |
| 409 | BIL_PASS_NOT_USABLE | 그 회원·지자체의 이용권이 아니거나 없음, 환불·소멸됨 | F-BIL-11 E1 |
| 409 | BIL_PASS_EXPIRED | 이용권 만료 | F-BIL-11 E1 |
| 409 | BIL_PASS_REFUNDING | 이용권이 환불 중 | F-BIL-11 E1 |
| 409 | BIL_KEY_CONFLICT | 같은 대여 요청 번호에 다른 회원·지자체·이용권 | F-BIL-11 2번 쓰임 |

```http
POST /internal/billing/pass-usages HTTP/1.1
X-Internal-Service: rental
X-Tenant-ID: 001
X-Internal-Token: <internal-token>
Idempotency-Key: 001-0193d4e7-1da0-7fa4-a501-f4c7b1632030
Content-Type: application/json

{"rentRequestId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632030","userId":"0193d4e7-1da0-7fa4-a501-f4c7b1632900","tenantId":"001","passId":"0193d4e7-1da0-7fa4-a501-f4c7b1632003"}
```

```json
{
  "data": {
    "rentRequestId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632030",
    "status": "MARKED",
    "passId": "0193d4e7-1da0-7fa4-a501-f4c7b1632003",
    "rideMinutes": 60,
    "expiresAt": null,
    "markedAt": "2026-12-19T10:20:00+09:00"
  }
}
```

<a id="api-bil-22"></a>

### 3.3 API-BIL-22 사용 표시 진행 결과 확인

- GET `/internal/billing/pass-usages/{rentRequestId}` · F-BIL-11 대여 직전 자격 확인과 이용권 사용 표시(같은 요청의 진행 결과 확인) · D-BIL-06
- 부르는 서비스: 지역 rental. 원 대여 요청 번호로 사용 기록의 지금 상태를 답합니다. 아무것도 바꾸지 않습니다.
- 무응답: rental은 결과를 모르는 요청을 실패로 확정하고 EV-RNT-08을 보냅니다. billing에 따로 남는 것이 없습니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Internal-Service | string | Y | 호출자 | `rental`. 지역은 `X-Tenant-ID` |
| header | X-Internal-Token | string | Y | 내부 인증 | 공통 규격 3장 |
| path | rentRequestId | string | Y | 대여 요청 번호 | 40자 이하 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.rentRequestId | string | N | 대여 요청 번호 |
| 200 | data.status | string | N | `MARKED` 사용 표시, `USED` 사용 확정, `RELEASED` 해제됨, `INVALID` 무효 |
| 200 | data.passId | string | N | 이용권 번호 |
| 200 | data.rentalId | string | Y | 대여 번호. 대여 확정이나 요금 확정을 받은 뒤에만 |
| 200 | data.rideMinutes | integer | N | 1회 이용 시간(분) |
| 200 | data.expiresAt | string | Y | 만료 시각 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 404 | BIL_USAGE_NOT_FOUND | 그 대여 요청 번호의 기록이 없거나 호출한 지역의 요청이 아님 | F-BIL-11 2번 쓰임 |

```http
GET /internal/billing/pass-usages/001-0193d4e7-1da0-7fa4-a501-f4c7b1632030 HTTP/1.1
X-Internal-Service: rental
X-Tenant-ID: 001
X-Internal-Token: <internal-token>
```

```json
{
  "data": {
    "rentRequestId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632030",
    "status": "MARKED",
    "passId": "0193d4e7-1da0-7fa4-a501-f4c7b1632003",
    "rentalId": null,
    "rideMinutes": 60,
    "expiresAt": null
  }
}
```

<a id="api-bil-23"></a>

### 3.4 API-BIL-23 탈퇴 잠금

- POST `/internal/billing/withdrawal-locks` · F-BIL-13 회원 탈퇴 전 청구 확인 · D-BIL-07·14·63
- 부르는 서비스: account. 원 탈퇴 시도를 먼저 기록한 뒤 부릅니다([API-ACC-26](../account/Account_API명세서.md#api-acc-26), Account F-ACC-09 시민 회원 탈퇴). 중앙 rental의 잠금(API-RNT-51) 다음에 부릅니다. billing은 회원 행을 잡고 전국 미납, 결제 대기 구매 주문, 진행 중인 미납 결제·이용권 환불·차액 환불(수동 확인 필요 포함)을 확인합니다. 없으면 탈퇴 처리 중으로 잠그고 남은 이용권 수만 돌려줍니다. 남은 이용권이 있어도 거절하지 않습니다.
- 멱등 키는 회원 번호 + 탈퇴 요청 번호입니다(`pk_withdrawal_lock`). 같은 요청이 다시 오면 다시 판정하지 않고 그 요청의 지금 상태를 답합니다. 이때 `remainingPassCount`는 잠글 때 답한 값입니다. 잠금 거절(`BLOCKED`)은 기록하지 않으므로 다시 오면 그때의 상태로 다시 판정합니다.
- 탈퇴 불가(F-BIL-13 E1)와 기존 잠금 유지(E2)는 사유와 건수를 돌려줘야 하므로 오류가 아니라 200 응답의 `result`로 답합니다. account는 `result = LOCKED`일 때만 탈퇴를 진행합니다.
- `BLOCKED`면 account가 `blocks[].reason`을 탈퇴 거절 사유 범주로 옮겨 탈퇴를 원복합니다. `NOT_LOCKED`는 account가 자기 원본과 다르면 미확정·수동 확인으로 둡니다(Account API 명세서 3.16, 안). billing은 `NOT_LOCKED`로 기존 잠금과 기록을 바꾸지 않습니다.
- 접수 시각이 앞 잠금보다 늦은 새 요청이면 `LOCKED`든 `BLOCKED`든 앞 잠금을 `REPLACED`로 끝냅니다. 앞 요청은 account에서 이미 끝났으므로, 남겨 두면 새 요청이 거절된 뒤에도 구매와 대여가 막힙니다(D-BIL-63).
- 무응답: billing은 잠갔을 수 있습니다. account는 같은 회원 번호·탈퇴 요청 번호로 다시 요청해 결과를 확인하고, 탈퇴를 원복하면 EV-ACC-03으로 해제를 알립니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Internal-Service | string | Y | 호출자 | `account` |
| header | X-Internal-Token | string | Y | 내부 인증 | 공통 규격 3장 |
| header | Idempotency-Key | string | Y | `{회원 번호}:{탈퇴 요청 번호}` | 80자 이하. 본문과 같음 |
| body | userId | string | Y | 회원 번호 | 40자 이하 |
| body | withdrawalRequestId | string | Y | 탈퇴 요청 번호 | account가 발급, 40자 이하 |
| body | acceptedAt | string | Y | account가 탈퇴를 접수한 시각 | ISO 8601 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.result | string | N | `LOCKED` 탈퇴 처리 중으로 잠금(같은 요청의 재확인 포함), `BLOCKED` 청구 거래가 남아 시작하지 않음, `NOT_LOCKED` 이미 끝난(취소·확정·교체) 요청이거나, 접수 시각이 같거나 더 늦은 다른 요청이 기록돼 있거나, 이미 탈퇴가 확정된 회원이라 기존 상태 유지 |
| 200 | data.lockStatus | string | Y | 이 탈퇴 요청의 기록 상태. `PROCESSING` 탈퇴 처리 중, `CANCELED` 탈퇴 취소, `CONFIRMED` 탈퇴 확정, `REPLACED` 더 늦은 요청이 와서 끝남. 기록이 없으면 null |
| 200 | data.remainingPassCount | integer | Y | 남은 이용권 수(만료 전 발급 이용권). `LOCKED`일 때만 |
| 200 | data.blocks[].reason | string | N | `ARREARS` 미납, `ORDER_PENDING` 결제 대기 구매 주문, `ARREARS_PAYMENT_CHECKING` 진행 중 미납 결제, `PASS_REFUND_CHECKING` 진행 중 이용권 환불, `DIFF_REFUND_OPEN` 진행 중 차액 환불(수동 확인 필요 포함) |
| 200 | data.blocks[].count | integer | N | 그 사유의 건수 |
| 200 | data.unpaidTotal | string | Y | 전국 미납 합계(원). `ARREARS`가 있을 때만 |
| 200 | data.activeWithdrawalRequestId | string | Y | 지금 잠금을 가진 다른 탈퇴 요청 번호. `NOT_LOCKED`이고 다른 요청이 진행 중일 때만 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 200 | — | 미납·결제·환불이 남음. `result = BLOCKED`, `blocks`, `unpaidTotal`. 접수 시각이 더 이른 앞 잠금이 있으면 `REPLACED`로 끝냄 | F-BIL-13 E1 · E2 |
| 200 | — | 이미 끝난 요청이거나, 접수 시각이 같거나 더 늦은 다른 요청이 기록돼 있거나, 이미 탈퇴가 확정된 회원. `result = NOT_LOCKED`. 접수 시각이 앞 잠금보다 늦은 새 요청이고 남은 거래가 없으면 앞 잠금을 `REPLACED`로 바꾸고 `LOCKED` | F-BIL-13 E2 |
| 409 | BIL_KEY_CONFLICT | 같은 회원 번호·탈퇴 요청 번호에 다른 접수 시각 | D-BIL-07 |

```http
POST /internal/billing/withdrawal-locks HTTP/1.1
X-Internal-Service: account
X-Internal-Token: <internal-token>
Idempotency-Key: 0193d4e7-1da0-7fa4-a501-f4c7b1632900:0193d4e7-1da0-7fa4-a501-f4c7b1632040
Content-Type: application/json

{"userId":"0193d4e7-1da0-7fa4-a501-f4c7b1632900","withdrawalRequestId":"0193d4e7-1da0-7fa4-a501-f4c7b1632040","acceptedAt":"2026-12-19T12:00:00+09:00"}
```

```json
{
  "data": {
    "result": "LOCKED",
    "lockStatus": "PROCESSING",
    "remainingPassCount": 1,
    "blocks": [],
    "unpaidTotal": null,
    "activeWithdrawalRequestId": null
  }
}
```

<a id="api-bil-24"></a>

### 3.5 API-BIL-24 이용권 승계 요청

- POST `/internal/billing/successions` · F-BIL-23 이용권 승계 · D-BIL-31~35·41·48·50·65·66
- 부르는 서비스: 지역 integration. 지자체 서비스 개시 뒤에 회원 단위로 기존 이용권을 한 장씩 보냅니다. 기존 모두타 계정에 연결된 회원 것은 개시 뒤 바로, 새 계정의 회원 것은 첫 로그인을 마친 뒤라서 호출은 개시 뒤 3년(보관 기한)에 걸쳐 흩어져 옵니다. 보관 기한 전에 첫 로그인을 마친 회원과 처음부터 정상 계정에 연결된 회원 것은 기한 뒤 30일(안) 안에도 올 수 있습니다(Integration D-ITG-50·51·58). EV-ACC-03을 받은 뒤 '탈퇴 처리 중'으로 거절됐던 미저장 건을 같은 번호·같은 내용으로 다시 보낼 때도 이 API를 씁니다. billing은 구매 주문과 결제 없이 처리하고 payment·settlement에 알리지 않습니다.
- 멱등 키는 반영 요청 번호입니다(`pk_succession_request`). 원본(지자체·`sourceSystemId`·원 이용권 번호)으로도 중복을 막습니다(`uq_succ_origin`). 반영 요청 번호가 달라도 같은 회원의 같은 원본이고 내용이 같으면 새 번호를 처음 건에 연결해 남기고 처음 건의 결과를 답합니다.
- 결과는 200 응답의 `outcome`으로 답합니다. 정상 저장 응답은 `STORED`뿐이고 저장 번호와 최초 발급 상태만 담습니다. 승계 대기에서 나중에 발급되거나 소멸해도 `initialState`는 바뀌지 않습니다. `REJECTED`(최종 거절)와 `HELD`(조건 오류 보류)도 같은 번호·내용이면 같은 값을 답합니다. `WITHDRAWING`(탈퇴 처리 중 미저장)만 다시 올 때마다 다시 판정합니다(공통 규격 3.2의 4번). 첫 로그인이 늦어 `initialState = EXPIRED`(만료 미발급)로 저장해도 billing은 알림(EV-BIL-03)을 요청하지 않습니다. 시민은 integration의 본인 이관 진행 조회([API-ITG-07](../integration/Integration_API명세서.md#api-itg-07))에서 결과와 원래 만료일을 봅니다(D-BIL-32).
- 지자체 상태 사본에서 그 지자체의 현재 상태가 운영 종료(`ENDED`)면 새로 판정하지 않고 409 `BIL_SUCCESSION_CLOSED`로 답하며 API-BIL-25의 조회만 허용합니다. `WITHDRAWING`이던 건의 재요청도 새로 판정하는 것이라 같습니다. 이미 `STORED`·`REJECTED`·`HELD`로 끝낸 건과 원본이 같은 저장 건은 종료 뒤에 다시 와도 처음 결과를 답합니다. 사본이 아직 없는 지자체는 운영 종료로 보지 않고 받습니다. 승계는 개시된 지자체에서만 오고, 받지 않으면 회원이 이용권을 받지 못하기 때문입니다.
- 무응답: integration은 같은 번호와 같은 내용으로 다시 요청합니다. 운영 종료 뒤에는 다시 보내지 않고 API-BIL-25로만 대조합니다(D-BIL-43).

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Internal-Service | string | Y | 호출자 | `integration`. 지역은 `X-Tenant-ID` |
| header | X-Internal-Token | string | Y | 내부 인증 | 공통 규격 3장 |
| header | Idempotency-Key | string | Y | 반영 요청 번호 | 본문의 `successionRequestId`와 같음 |
| body | successionRequestId | string | Y | 반영 요청 번호 | integration이 발급, UUIDv7 |
| body | userId | string | Y | 모두타 회원 번호 | 40자 이하 |
| body | tenantId | string | Y | 지자체 번호 | 호출한 지역과 같음 |
| body | sourceSystemId | string | Y | 원천 시스템 식별값 | 영문 대문자·숫자·밑줄 1~40자 |
| body | sourcePassId | string | Y | 원 이용권 번호 | 80자 이하 |
| body | productName | string | Y | 상품 이름 | 100자 이하 |
| body | isUsed | boolean | Y | 기존 서비스에서 이미 쓰기 시작했는지 | — |
| body | rideMinutes | integer | N | 1회 이용 시간(분) | 없거나 0 이하면 보류(`INVALID_TERMS`) |
| body | validDays | integer | N | 유효기간(일) | 없거나 0 이하이거나 36,500을 넘으면 보류(`INVALID_TERMS`) |
| body | sourceStartedAt | string | 조건부 | 원래 시작 시각 | `isUsed`가 true면 필수, false면 보내지 않음 |
| body | sourceExpiresAt | string | 조건부 | 원래 만료 시각 | `isUsed`가 true면 필수, false면 보내지 않음. 요청을 받은 때 이미 지났으면 `sourceStatus`가 `ACTIVE`여도 `initialState = EXPIRED` |
| body | sourceStatus | string | Y | 기존 이용권의 상태. `ACTIVE` 사용 가능, `EXPIRED` 만료, `CANCELED` 취소, `REFUNDED` 환불 | 네 값. 취소·환불 여부는 이 값으로 받음 |
| body | unsupportedConditions | string[] | N | 횟수 제한·시간대 제한처럼 billing에 없는 조건의 이름 | 한 건이라도 있으면 보류(`UNSUPPORTED_CONDITION`). 이미 만료·취소·환불된 이용권이면 보류하지 않고 `initialState = EXPIRED`(R-BIL-08). 순서는 비교하지 않음 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.successionRequestId | string | N | 요청한 반영 요청 번호 |
| 200 | data.outcome | string | N | `STORED` 저장함, `WITHDRAWING` 탈퇴 처리 중이라 저장하지 않음, `REJECTED` 최종 거절, `HELD` 조건 오류로 보류 |
| 200 | data.successionId | string | Y | 저장 번호. `STORED`만. 이용권 번호와 다름 |
| 200 | data.initialState | string | Y | 최초 발급 상태. `ISSUED` 발급, `WAITING` 승계 대기, `EXPIRED` 만료 미발급. `STORED`만 |
| 200 | data.firstSuccessionRequestId | string | Y | 원본이 같아 처음 건으로 본 경우 처음 건의 반영 요청 번호. 아니면 null |
| 200 | data.withdrawalRequestId | string | Y | 지금 접수돼 있는 탈퇴 요청 번호. `WITHDRAWING`만 |
| 200 | data.rejectReason | string | Y | 최종 거절 사유. `WITHDRAWAL_CONFIRMED` 탈퇴 확정. `REJECTED`만 |
| 200 | data.holdReason | string | Y | 보류 사유. `INVALID_TERMS` 조건 값 오류, `OWNED_BY_OTHER` 다른 회원에게 이미 승계됨, `UNSUPPORTED_CONDITION` 지원하지 않는 조건. `HELD`만 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 409 | BIL_SUCCESSION_CONTENT_MISMATCH | 같은 반영 요청 번호이거나 같은 원본인데 내용이 다름. 기록을 바꾸지 않음 | F-BIL-23 E1 |
| 200 | — | 탈퇴 접수 중. `outcome = WITHDRAWING`과 탈퇴 요청 번호. 탈퇴 확정 뒤에는 `outcome = REJECTED`, `rejectReason = WITHDRAWAL_CONFIRMED` | F-BIL-23 E2 |
| 200 | — | 1회 이용 시간·유효기간 오류, 다른 회원에게 이미 승계됨, 지원하지 않는 조건. `outcome = HELD`와 보류 사유. 저장 번호와 발급 상태를 만들지 않음 | F-BIL-23 E3 |
| 409 | BIL_SUCCESSION_CLOSED | 그 지자체가 운영 종료됐는데 새로 판정해야 하는 건. 기록을 바꾸지 않음. 저장 결과 조회만 허용 | F-BIL-23 제공 범위(운영 종료 후) |

F-BIL-23 E4(발급하려는 순간 새 구매 주문이 먼저 생김)와 E5(탈퇴 확정으로 승계 대기 소멸)는 승계 대기 발급 스케줄의 예외라 이 API의 응답에 나타나지 않습니다(1.1).

```http
POST /internal/billing/successions HTTP/1.1
X-Internal-Service: integration
X-Tenant-ID: 001
X-Internal-Token: <internal-token>
Idempotency-Key: 0193d4e7-1da0-7fa4-a501-f4c7b1632050
Content-Type: application/json

{
  "successionRequestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632050",
  "userId": "0193d4e7-1da0-7fa4-a501-f4c7b1632900",
  "tenantId": "001",
  "sourceSystemId": "SYS_0001",
  "sourcePassId": "P-2026-000123",
  "productName": "30일권",
  "isUsed": true,
  "rideMinutes": 60,
  "validDays": 30,
  "sourceStartedAt": "2026-12-01T09:00:00+09:00",
  "sourceExpiresAt": "2026-12-31T09:00:00+09:00",
  "sourceStatus": "ACTIVE",
  "unsupportedConditions": []
}
```

```json
{
  "data": {
    "successionRequestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632050",
    "outcome": "STORED",
    "successionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632051",
    "initialState": "ISSUED",
    "firstSuccessionRequestId": null,
    "withdrawalRequestId": null,
    "rejectReason": null,
    "holdReason": null
  }
}
```

<a id="api-bil-25"></a>

### 3.6 API-BIL-25 승계 저장 결과 조회

- POST `/internal/billing/succession-result-queries` · F-BIL-23 이용권 승계(저장 결과 조회) · D-BIL-43·48·50·56
- 부르는 서비스: 지역 integration, 중앙 tenant. integration은 운영 종료 뒤 결과를 확인하지 못한 건을 다시 보내지 않고 대조하는 데 씁니다. tenant는 철거 전 확인(Tenant F-TNT-12 정리 확인)에서 integration이 미확정으로 넘긴 반영 요청 번호를 직접 다시 물어 마지막 결과를 증빙으로 남깁니다. 응답은 두 호출자에게 같고, 미확정 건을 넘겨받는 인수 API는 따로 없습니다(D-BIL-56). billing은 중앙 서비스라 지역이 철거된 뒤에도 같은 답을 줍니다. 반영 요청 번호만 받고 회원 자료는 받지 않습니다. 아무것도 저장하거나 발급하지 않습니다. 번호 목록이 길어 POST로 받습니다.
- 번호마다 API-BIL-24와 같은 `outcome`을 답합니다. F-BIL-23이 남긴 기록이 하나도 없을 때만 `NOT_FOUND`입니다. 원본이 같아 처음 건에 연결된 다른 반영 요청 번호로 물어도 처음 건의 결과를 답합니다. `NOT_FOUND`는 조회한 때에 저장된 것이 없다는 뜻이고, integration은 그 건을 미확정으로 인계합니다. 첫 로그인 대기로 integration이 아직 보내지 않은 건도 billing에는 기록이 없어 `NOT_FOUND`입니다. 보낸 건과 보내지 않은 건의 구분은 integration이 자기 기록으로 합니다(Integration D-ITG-50). 지자체 운영 종료로 integration이 ‘미전송 종료’로 닫고 파기한 건은 승계 요청 자체가 오지 않으며, 미확정 인계와 tenant의 철거 전 재조회 대상이 아니라 이 API로 묻지 않습니다(D-BIL-43·56).
- 무응답: integration은 같은 조회를 다시 합니다. 조회라 billing에 남는 것이 없습니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Internal-Service | string | Y | 호출자 | `integration` 또는 `tenant`. 지자체는 `X-Tenant-ID`(integration은 자기 지역, tenant는 확인 대상 지자체) |
| header | X-Internal-Token | string | Y | 내부 인증 | 공통 규격 3장 |
| body | tenantId | string | Y | 지자체 번호 | `X-Tenant-ID`와 같음 |
| body | successionRequestIds | string[] | Y | 반영 요청 번호 목록 | 번호마다 UUIDv7. 1~100개(안), 중복 없음 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data[].successionRequestId | string | N | 물어본 반영 요청 번호. 요청한 번호마다 한 줄 |
| 200 | data[].outcome | string | N | `STORED`, `WITHDRAWING`, `REJECTED`, `HELD`, `NOT_FOUND` 기록 없음 |
| 200 | data[].successionId | string | Y | 저장 번호. `STORED`만 |
| 200 | data[].initialState | string | Y | 최초 발급 상태. `ISSUED`, `WAITING`, `EXPIRED`. `STORED`만 |
| 200 | data[].firstSuccessionRequestId | string | Y | 처음 건에 연결된 번호로 물었을 때 처음 건의 반영 요청 번호 |
| 200 | data[].withdrawalRequestId | string | Y | 탈퇴 요청 번호. `WITHDRAWING`만 |
| 200 | data[].rejectReason | string | Y | 최종 거절 사유. `REJECTED`만 |
| 200 | data[].holdReason | string | Y | 보류 사유. `HELD`만 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | BIL_TOO_MANY_IDS | 번호가 100개(안)를 넘음. 호출자가 나눠 요청 | F-BIL-23 저장 결과 조회 |
| 200 | — | 기록이 없는 번호, 다른 지자체의 번호. `outcome = NOT_FOUND` | D-BIL-43 |

```http
POST /internal/billing/succession-result-queries HTTP/1.1
X-Internal-Service: integration
X-Tenant-ID: 001
X-Internal-Token: <internal-token>
Content-Type: application/json

{"tenantId":"001","successionRequestIds":["0193d4e7-1da0-7fa4-a501-f4c7b1632050","0193d4e7-1da0-7fa4-a501-f4c7b1632052"]}
```

```json
{
  "data": [
    {
      "successionRequestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632050",
      "outcome": "STORED",
      "successionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632051",
      "initialState": "ISSUED",
      "firstSuccessionRequestId": null,
      "withdrawalRequestId": null,
      "rejectReason": null,
      "holdReason": null
    },
    {
      "successionRequestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632052",
      "outcome": "NOT_FOUND",
      "successionId": null,
      "initialState": null,
      "firstSuccessionRequestId": null,
      "withdrawalRequestId": null,
      "rejectReason": null,
      "holdReason": null
    }
  ]
}
```

### 3.7 호출하는 상대 API

요청·응답은 제공 서비스의 문서가 정의합니다. 원본의 필드 이름이 billing 사본의 컬럼과 다른 것은 받아서 옮겨 저장하고, 대응은 이 절의 끝에 둡니다.

| 제공 서비스 | 기능 번호와 이름 | 상대 문서 | 쓰는 목적 | 무응답 처리 |
|---|---|---|---|---|
| payment | [API-PAY-07](../payment/Payment_API명세서.md#api-pay-07) `POST /internal/payment/payments` · F-PAY-05 결제 생성 | [Payment API 명세서](../payment/Payment_API명세서.md) | API-BIL-02·07과 F-BIL-21 미결 결제·환불 상태 확인(S1)에서 결제 생성·같은 요청 재호출. `sourceType`은 `PASS_PURCHASE`(구매 주문) 또는 `ARREARS_PAYMENT`(미납 결제 요청), `sourceId`는 구매 주문 번호 또는 미납 결제 요청 번호, `items[].itemType`은 `PASS` 또는 `ARREARS`, `items[].sourceItemId`는 구매 주문 번호 또는 미납 번호(D-BIL-49). `Idempotency-Key` 헤더 없이 `sourceType` + `sourceId`가 멱등 키. 201은 새 결제, 200은 기존 결제의 현재 상태 | 제한 시간 3초. 확인 중으로 답하고 1초 → 2초 → 4초(안) 간격으로 같은 번호·같은 입력으로 다시 부름. 그래도 없으면 1분 주기 확인에서 이어서 부름. 결과가 확정될 때까지 원 시도를 유지 |
| payment | [API-PAY-08](../payment/Payment_API명세서.md#api-pay-08) `POST /internal/payment/refunds` · F-PAY-06 결제 환불 | [Payment API 명세서](../payment/Payment_API명세서.md) | API-BIL-05와 F-BIL-21에서 원 결제 항목 환불 접수·같은 요청 재호출. `refundReasonId`는 환불 시도 번호 또는 `{대여 번호}:{확정 차수}:{시도 순번}`, `paymentId`·`paymentItemId`는 결제 종료 때 저장한 값, `amount`는 환불 금액. `Idempotency-Key` 헤더 없이 `refundReasonId`가 멱등 키. 201은 새 환불, 200은 기존 환불의 현재 상태 | 제한 시간 3초. 환불 확인 중으로 두고 같은 사유 번호와 입력으로 1분 주기 확인에서 다시 요청. 완료나 최종 거절을 확인할 때 반영 |
| tenant | [API-TNT-29](../tenant/Tenant_API명세서.md#api-tnt-29) `GET /internal/tenant/tenants/{tenantId}/status` · F-TNT-14 지자체 최신 상태 확인 | [Tenant API 명세서](../tenant/Tenant_API명세서.md) | F-BIL-22 지자체 상태 사본 갱신과 운영 중지·종료 시 이용권 보유자 알림의 하루 한 번 대조(API-TNT-30의 목록에 있는 지자체마다), 사본에 없는 지자체의 API-BIL-01·02·04 요청을 받았을 때 응답과 따로 한 번(같은 지자체는 1분(안)에 한 번). `latestChangeNo`와 `appliedNo`를 사본과 각각 비교해 더 클 때만 반영 | 지금 사본을 그대로 쓰고 다음 대조에서 다시. 503 `TNT_SOURCE_UNAVAILABLE`도 같음. 구매 판정에는 영향 없음. 404 `TNT_TENANT_NOT_FOUND`면 사본을 만들지 않고 구매를 받지 않음 |
| tenant | [API-TNT-30](../tenant/Tenant_API명세서.md#api-tnt-30) `GET /internal/tenant/tenants` · F-TNT-15 지자체 기본 정보 목록 조회 | [Tenant API 명세서](../tenant/Tenant_API명세서.md) | F-BIL-22의 하루 한 번 대조에서 `tenants[].tenantId`·`tenantName`·`infoChangeNo` 전체. `tenantId` 없이 부름. `totalCount`가 받은 건수와 다르면 전체로 보지 않고 버림. 한 지자체의 이름이 계약과 다르면 이름은 지금 사본을 두고 상태는 대조 | 위와 같음 |
| policy | [API-POL-18](../policy/Policy_API명세서.md#api-pol-18) `GET /internal/policy/change-orders` · F-POL-14 운영 정책 사본 대조·복구(변경 순서 대조) | [Policy API 명세서](../policy/Policy_API명세서.md) | F-BIL-14 이용권 상품 사본 갱신의 하루 한 번 대조. `tenantId` 없이 불러 모든 지자체의 `data[].lastChangeNo`를 받고, `policy_sync.last_change_seq`와 다른 지자체만 API-POL-19로 복구 | 기존 사본을 두고 1시간(안) 뒤 다시 시도. 503 `POL_SNAPSHOT_UNAVAILABLE`도 같음 |
| policy | [API-POL-19](../policy/Policy_API명세서.md#api-pol-19) `GET /internal/policy/tenants/{tenantId}/policy-snapshot` · F-POL-14 운영 정책 사본 대조·복구(사본 복구) | [Policy API 명세서](../policy/Policy_API명세서.md) | 대조에서 뒤처진 지자체, 이벤트의 변경 순서가 건너뛴 지자체, 사본에 현재 버전이 없는 지자체의 사본 복구. `lastChangeNo`, `currentVersion`, `plannedVersions[]`를 받아 그 지자체의 현재·예정 사본을 함께 바꾸고 응답에 없는 버전을 모두 지움. 그사이 `lastChangeNo`보다 큰 순서를 반영했으면 응답을 버림 | 기존 사본을 두고 1시간(안) 뒤 다시 시도(`policy_sync.retry_at`). 그 전에는 이벤트를 받아도 부르지 않음. 채워질 때까지 미반영 상품은 구매 불가. 404 `POL_TENANT_NOT_FOUND`면 사본을 바꾸지 않음 |
| account | [API-ACC-64](../account/Account_API명세서.md#api-acc-64) `GET /internal/account/billing-operators` · 청구 담당자 상태 목록 제공 | [Account API 명세서](../account/Account_API명세서.md) | F-BIL-21의 하루 한 번 대조에서 모든 청구 담당 계정의 `accountId`·`status`(`ACTIVE`·`STOPPED`)·`stateVersion`. 첫 쪽은 `cursor` 없이 부르고 `page.nextCursor`가 null일 때까지 이어 받음(`size` 기본 100). 계정마다 더 큰 버전만 `billing_operator`에 반영하고, 같은 버전이면 사본의 상태가 첫 쪽을 부르기 전과 같을 때만 받은 상태로 맞춰 차단을 풂. 마지막 쪽까지 받았을 때만 목록에 없는 계정을 중지로 바꿈. 첫 쪽을 부르기 전에 사본에 있었고 그사이 버전이 바뀌지 않은 계정만 해당(D-BIL-46) | 받은 계정까지만 반영하고, 목록에 없는 계정을 지우거나 중지로 바꾸지 않음. 이미 차단된 계정의 수동 처리는 계속 막고 다음 대조에서 다시 확인 |

tenant·policy·account를 부를 때 `X-Internal-Service`는 `billing`이고 `X-Tenant-ID`는 넣지 않습니다. 세 서비스의 응답과 이벤트(EV-TNT-02·03, EV-POL-01·03, EV-ACC-08)는 아래처럼 사본으로 옮겨 저장합니다.

| 원본의 필드 | billing 사본의 컬럼 |
|---|---|
| tenant `operationStatus`, `flags.isPurchaseAllowed` | `tenant_snapshot.current_status`, `is_purchase_allowed`. 나머지 판정값 여섯 개는 쓰지 않음 |
| tenant `appliedNo`, `appliedAt`, `latestChangeNo`(이벤트는 `changeNo`) | `tenant_snapshot.applied_no`, `applied_at`, `latest_change_no` |
| tenant `reservation.reservationNo`, `targetStatus`, `flags.isPurchaseAllowed`, `effectiveAt` | `tenant_snapshot.reservation_no`, `scheduled_status`, `is_scheduled_purchase_allowed`, `scheduled_at`. `reservation`이 null이면 네 컬럼을 비움 |
| tenant `tenantName`, `infoChangeNo`(API-TNT-30, EV-TNT-03) | `tenant_snapshot.tenant_name`, `info_change_no` |
| policy `lastChangeNo`(API-POL-18·19), 이벤트의 `changeNo` | `policy_sync.last_change_seq` |
| policy (버전).`versionId`, `changeNo`, `effectiveAt` | `policy_copy.policy_version`, `change_seq`, `effective_at` |
| policy (버전).`refundDays`, `refundType`(`NONE`·`PRORATED`) | `policy_copy.refund_window_days`, `partial_refund`. 둘이 함께 null일 수 있음. 요금 항목·요금 상한·도난·분실 기준은 쓰지 않음 |
| policy `products[].productCode`, `productName`, `price`, `rideMinutes`, `validityDays` | `pass_product.product_id`, `product_name`, `price`, `ride_minutes`, `valid_days`. `productType`은 저장하지 않음 |
| policy `products[].saleStatus`(`SELLING`·`STOPPED`) | `pass_product.is_on_sale`. `SELLING`이면 참, `STOPPED`이면 거짓 |
| account `accountId`, `status`, `stateVersion`(API-ACC-64, EV-ACC-08) | `billing_operator.account_id`, `status`, `state_version` |

payment를 부를 때 `X-Internal-Service`는 `billing`입니다. payment의 응답과 billing 저장 값은 아래처럼 대응합니다.

| payment가 답하는 값 | billing이 저장·응답하는 값 |
|---|---|
| API-PAY-07 `status = PENDING`·`APPROVING` | 구매 주문 `PENDING`, 미납 결제 요청 `CHECKING`. `paymentId`만 저장. `items[].paymentItemId`는 결제가 성공해 이용권을 발급하거나 미납을 납부 완료로 바꿀 때 이용권과 미납에 저장 |
| API-PAY-07 `status = SUCCEEDED`(재호출 응답) | EV-PAY-01의 성공과 같게 F-BIL-18 결제 종료와 청구 반영으로 처리. 구매 주문 `COMPLETED`, 미납 결제 요청 `APPLIED` |
| API-PAY-07 `status = FAILED`·`CANCELED`·`EXPIRED`(재호출 응답) | 구매 주문 `CANCELED`(`cancelReason = PAYMENT_NOT_COMPLETED`), 미납 결제 요청 `ENDED`(`endReason = PAYMENT_NOT_COMPLETED`) |
| API-PAY-07 409 `PAY_SOURCE_CONFLICT`, 400 `PAY_AMOUNT_NOT_POSITIVE`·`PAY_INVALID_INPUT` | 결제 생성의 명시적 거절(F-BIL-02 E2, F-BIL-06 E3). 구매 주문 `CANCELED`, 미납 결제 요청 `ENDED`, 사유 `PAYMENT_CREATE_REJECTED` |
| API-PAY-08 `status = PROCESSING` | 이용권 환불 `CHECKING`, 차액 환불 `REQUESTED` |
| API-PAY-08 `status = COMPLETED`(카드 취소액 0원의 즉시 완료, 재호출 응답) | EV-PAY-02와 같은 환불 사유 번호로 한 번만 반영(D-BIL-25·45). 이용권 환불 `COMPLETED`, 차액 환불 `COMPLETED` |
| API-PAY-08 `status = FAILED`, `failReason = CANCEL_DECLINED`(재호출 응답) | EV-PAY-03과 같게 처리. 이용권 환불 `REJECTED`, 차액 환불 `FAILED`. `failReason`을 그대로 저장하고 차액 환불은 `declineReason`도 저장(D-BIL-54). `amount`가 요청한 금액과 다르면 상태를 두고 확인을 요청(F-BIL-19 E1). EV-PAY-03에는 금액이 없어 이 응답에서만 대조 |
| API-PAY-08 404 `PAY_PAYMENT_NOT_FOUND`·`PAY_PAYMENT_ITEM_NOT_FOUND`, 409 `PAY_PAYMENT_NOT_SUCCEEDED`·`PAY_REFUND_EXCEEDS_BALANCE`·`PAY_REFUND_REASON_CONFLICT`, 400 `PAY_INVALID_INPUT` | 환불을 만들지 않은 최종 거절(F-BIL-04 E2). 이벤트가 오지 않으므로 이 응답으로 이용권 환불 `REJECTED`, 차액 환불 `FAILED`로 확정하고 `failReason`에 payment의 오류 코드를 저장 |
| 401·403·5xx, 응답 없음 | 결과 미확인. 확인 중으로 두고 같은 번호로 다시 부름(F-BIL-02 E3, F-BIL-04 E3, F-BIL-06 E4) |

## 4. 보내는 이벤트

봉투는 공통 규격 4.2를 따릅니다. 업무 기록과 같은 트랜잭션에서 아웃박스에 남기고, EV-BIL-01과 알림(EV-BIL-03·EV-COM-01)은 발행을 나눠 돌립니다(D-BIL-27). 봉투의 `eventType`은 이벤트 번호(`EV-BIL-01`, `EV-BIL-03`, `EV-COM-01`)이고 `tenantId`는 업무 자원이 속한 지자체 번호입니다. 운영 경보 가운데 여러 지자체의 건을 하나로 묶은 것(`BIL_USAGE_MARK_STALE`)과 지자체에 속하지 않는 회원 단위 건은 null입니다.

<a id="ev-bil-01"></a>

### 4.1 EV-BIL-01 요금 처리 결과

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `central.billing.charge-processed` | rentalId | 1 | F-BIL-17 대여 요금 확정과 미납 등록에서 차수 1(0원 확정 포함)을 저장했을 때, F-BIL-12 도난 요금 정정과 차액 환불 요청에서 정정을 반영했거나 최종 거절했을 때. 같은 차수가 다시 오면 저장한 결과를 다시 발행. 보관 중인 정정은 발행하지 않음 | 지역 rental(Rent F-RNT-22 요금 처리 결과 반영), 중앙 rental(반영 완료일 때만 반영 대기 해제) |

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| rentalId | string | Y | 대여 번호 |
| revision | integer | Y | 확정 차수. 1부터 |
| userId | string | Y | 회원 번호. EV-RNT-02의 `userId`가 null이었어도 billing이 찾은 회원 번호를 담음(D-BIL-60) |
| result | string | Y | `APPLIED` 반영 완료, `REJECTED` 최종 거절. 받는 쪽은 둘 다 그 차수의 재전송을 멈추고, `REJECTED`는 이상 건으로 남김. 새 대여 막기는 `APPLIED`만 풂 |
| rejectReason | string | N | `REJECTED`일 때만. `TENANT_MISMATCH` 지자체 불일치, `NOT_THEFT_CHARGE` 정정할 수 있는 요금이 아님(앞 차수의 종료 사유가 `THEFT_CONVERTED`, `THEFT_REPORTED`, `ADMIN_RETURN`이 아님), `AMOUNT_INCREASED` 증액 정정(보관한 정정이 있으면 그 금액과 비교. F-BIL-12 1단계), `REFUND_OVER_PAID` 환불 예정 총액이 납부액을 넘음 |
| amount | integer | Y | 그 차수로 billing이 받은 확정 요금(원) |
| processedAt | string | Y | 처리 시각 |

중복 판정은 `rentalId` + `revision`입니다. 같은 차수의 결과는 바뀌지 않습니다.

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1632201",
  "eventType": "EV-BIL-01",
  "schemaVersion": 1,
  "occurredAt": "2026-12-18T19:30:02+09:00",
  "tenantId": "001",
  "payload": {
    "rentalId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632010",
    "revision": 1,
    "userId": "0193d4e7-1da0-7fa4-a501-f4c7b1632900",
    "result": "APPLIED",
    "amount": 3000,
    "processedAt": "2026-12-18T19:30:02+09:00"
  }
}
```

<a id="ev-bil-03"></a>

### 4.2 EV-BIL-03 알림 요청

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `central.billing.alert-requested` | 시민 알림은 targetUserId, 청구 운영 담당자 알림은 causeId | 1 | 아래 종류 표 | notification(Notification F-NTF-03 알림 저장 및 전송, [Notification API 명세서 5.3](../notification/Notification_API명세서.md)) |

공통 설계 10.3의 여덟 항목을 담습니다. 필드 이름은 bike·integration·mileage 문서의 알림 요청과 맞췄습니다. notification은 시민 알림을 발신 서비스·종류·대상·원인 번호로, 청구 운영 담당자 알림을 종류·업무 번호(`businessId`)·`assignSeq`·담당 계정으로 한 번만 처리하고 `validUntil`부터 발송하지 않습니다. 다시 발행해도 `causeId`, `occurredAt`, `validUntil`을 그대로 둡니다.

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| alertType | string | Y | 알림 종류. 아래 표 |
| target | string | Y | `USER` 시민, `BILLING_OPERATOR` 청구 운영 담당자 |
| targetUserId | string | 조건 | 시민 알림(`target = USER`)이면 필수. 회원 번호 |
| targetRoles | string[] | 조건 | 청구 운영 담당자 알림(`target = BILLING_OPERATOR`)이면 `["BILLING_OPERATOR"]`(account 역할 코드). 참고 값이고 notification은 `assigneeId`의 계정에만 전달 |
| targetTenantId | string | N | 청구 운영 담당자 알림에서 업무 자원의 지자체 번호(봉투의 `tenantId`와 같음). 참고 값 |
| assigneeId | string | 조건 | 배정된 담당 계정 번호. 이 계정에만 전달. `BIL_MANUAL_CHECK`의 `ASSIGNED`·`REASSIGNED`와 `BIL_DIFF_REFUND_UNCONFIRMED`는 필수. `RELEASED`는 null |
| assigneeVersion | integer | 조건 | 배정 당시의 계정 상태 버전. `assigneeId`가 있으면 필수, `RELEASED`는 null |
| assignSeq | integer | 조건 | 업무별 배정 변경 순서. 청구 운영 담당자 알림이면 항상 필수(`RELEASED` 포함). notification은 업무 번호별로 가장 큰 순서만 적용. `BIL_DIFF_REFUND_UNCONFIRMED`는 지금 배정의 순서 |
| assignAction | string | 조건 | `BIL_MANUAL_CHECK`이면 필수. `ASSIGNED` 배정, `REASSIGNED` 재배정, `RELEASED` 해제(남은 팝업 취소만, 새 알림 없음). `BIL_DIFF_REFUND_UNCONFIRMED`는 null |
| previousAssigneeId | string | 조건 | `REASSIGNED`·`RELEASED`이면 필수. 이전 담당 계정 번호 |
| occurredAt | string | Y | 업무 발생 시각 |
| validUntil | string | Y | 발송 유효 시각. 업무 발생 시각 + 24시간(안), 운영 중지·종료 안내는 + 72시간(안). 운영 중지·종료 안내의 업무 발생 시각은 F-BIL-22이면 알림 작업을 저장한 때, F-BIL-18이면 이용권을 발급한 때(D-BIL-69) |
| priority | string | Y | `NORMAL` 보통, `BULK` 대량(운영 중지·종료 안내) |
| causeId | string | Y | 원인 번호. 종류 표의 값 |
| businessId | string | Y | 업무 번호. 운영 알림은 원인 번호(`case_id`)와 같은 값 |
| params | object | Y | 문구에 필요한 값. 종류 표의 값 |

| alertType | 발행 시점·기능 | causeId | 전달 | params |
|---|---|---|---|---|
| BIL_CHARGE_CORRECTED | F-BIL-12 도난 요금 정정과 차액 환불 요청에서 정정 취소·감액을 반영했을 때. 금액이 그대로인 정정과 탈퇴가 확정된 회원의 정정(`rental_charge.is_user_withdrawn`이 참이거나 탈퇴 요청이 `CONFIRMED`)은 보내지 않음(D-BIL-60) | `{rentalId}:{revision}` | 알림함과 푸시 | rentalId, beforeAmount, afterAmount, refundAmount |
| BIL_DIFF_REFUND_COMPLETED | F-BIL-19 환불 결과 반영에서 차액 환불 완료. 탈퇴가 확정된 회원에게는 보내지 않음(판단은 위와 같음, D-BIL-60) | 환불 사유 번호 | 알림함만 | rentalId, refundAmount, cardCancelAmount, mileageRestoreAmount |
| BIL_PAYMENT_SUCCEEDED | F-BIL-18 결제 종료와 청구 반영에서 확인 중으로 안내했던 결제의 최종 성공. 결제 번호당 한 번 | 결제 번호 | 알림함과 푸시 | sourceType, passId 또는 paidArrearsCount |
| BIL_PAYMENT_FAILED | F-BIL-18에서 확인 중으로 안내했던 결제의 최종 실패나 만료, F-BIL-02 E2·F-BIL-06 E3에서 확인 중으로 안내한 뒤 결제 생성이 거절됨. 시도마다 한 번 | 결제 번호. 결제 생성이 거절됐으면 구매 주문 번호 또는 미납 결제 요청 번호 | 알림함과 푸시 | sourceType |
| BIL_PASS_REFUND_COMPLETED | F-BIL-19에서 일반 이용권 환불 완료. 환불 시도 번호당 한 번 | 환불 시도 번호 | 알림함만 | passId, amount, cardCancelAmount, mileageRestoreAmount |
| BIL_PASS_REFUND_FAILED | F-BIL-19에서 처리 중으로 안내한 뒤의 최종 거절·실패. 1분 주기 확인까지 넘어갔거나 결과가 EV-PAY-03으로 온 환불도 안내한 것으로 봄(D-BIL-67). 환불 시도 번호당 한 번 | 환불 시도 번호 | 알림함과 푸시 | passId, failReason |
| BIL_TENANT_PAUSED | F-BIL-22 지자체 상태 사본 갱신과 운영 중지·종료 시 이용권 보유자 알림에서 운영 중지 적용 확정, F-BIL-18에서 운영 중지 뒤 발급 | `{tenantId}:{appliedNo}:{userId}` | 대량 | tenantName(이름을 아직 받지 못했으면 null), passId(F-BIL-22는 여러 장이면 D-BIL-59의 순서로 고른 한 장, F-BIL-18은 새로 발급한 이용권) |
| BIL_TENANT_ENDED | F-BIL-22에서 운영 종료 적용 확정, F-BIL-18에서 운영 종료 뒤 발급 | `{tenantId}:{appliedNo}:{userId}` | 대량 | tenantName(이름을 아직 받지 못했으면 null), passId(F-BIL-22는 여러 장이면 D-BIL-59의 순서로 고른 한 장, F-BIL-18은 새로 발급한 이용권) |
| BIL_SUCCESSION_PASS_ISSUED | F-BIL-23 이용권 승계의 승계 대기 발급(P1). 운영 종료된 지자체의 이용권은 보내지 않음(D-BIL-65) | 승계 저장 번호 | 유효기간 진행 중이면 알림함과 푸시, 아니면 알림함만 | passId, isPeriodRunning, expiresAt |
| BIL_MANUAL_CHECK | F-BIL-21 미결 결제·환불 상태 확인에서 배정·재배정·해제(API-BIL-15, 담당 계정 중지에 따른 해제). F-BIL-19에서 다시 시작한 차액 환불이 또 실패하면 같은 담당 계정에 `ASSIGNED`로 순서를 올려 다시 보냄(D-BIL-68) | 원인 번호 | 배정 계정의 웹 알림함과 팝업 | caseType |
| BIL_DIFF_REFUND_UNCONFIRMED | F-BIL-21 E2에서 차액 환불의 결과를 모른 채 확인 10회나 20분을 넘었을 때 활성 배정 계정에 환불 시도마다 한 번 | 원인 번호 | 배정 계정의 웹 알림함과 팝업 | caseType, refundReasonId |

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1632202",
  "eventType": "EV-BIL-03",
  "schemaVersion": 1,
  "occurredAt": "2026-12-19T09:10:00+09:00",
  "tenantId": "001",
  "payload": {
    "alertType": "BIL_MANUAL_CHECK",
    "target": "BILLING_OPERATOR",
    "targetRoles": ["BILLING_OPERATOR"],
    "targetTenantId": "001",
    "assigneeId": "0193d4e7-1da0-7fa4-a501-f4c7b1632901",
    "assigneeVersion": 3,
    "assignSeq": 1,
    "assignAction": "ASSIGNED",
    "previousAssigneeId": null,
    "occurredAt": "2026-12-19T09:10:00+09:00",
    "validUntil": "2026-12-20T09:10:00+09:00",
    "priority": "NORMAL",
    "causeId": "0193d4e7-1da0-7fa4-a501-f4c7b1632020",
    "businessId": "0193d4e7-1da0-7fa4-a501-f4c7b1632020",
    "params": { "caseType": "DIFF_REFUND_FAILED" }
  }
}
```

<a id="ev-com-01"></a>

### 4.3 EV-COM-01 운영 경보 요청

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `central.billing.ops-alert-requested` | causeId | 1 | 아래 종류 표. 원인 번호마다 한 번 | notification(ROOT 운영 채널) |

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| alertType | string | Y | 경보 종류. 아래 표 |
| target | string | Y | `ROOT` 고정 |
| occurredAt | string | Y | 업무 발생 시각 |
| validUntil | string | Y | 최초 요청 시각 + 24시간(안). 다시 발행해도 늘리지 않음 |
| priority | string | Y | `URGENT` 즉시 |
| causeId | string | Y | 원인 번호 |
| businessId | string | Y | 업무 번호(대상 번호) |
| params | object | Y | 문구에 필요한 값. 회원 번호와 금액은 넣지 않음 |

| alertType | 발행 시점·기능 | causeId |
|---|---|---|
| BIL_CORRECTION_REJECTED | F-BIL-12 도난 요금 정정과 차액 환불 요청 E2·E3 | 확인 건의 원인 번호 |
| BIL_CHARGE_CONFLICT | F-BIL-17 대여 요금 확정과 미납 등록 E1(같은 차수의 내용 불일치) | 확인 건의 원인 번호 |
| BIL_PAYMENT_RESULT_MISMATCH | F-BIL-18 결제 종료와 청구 반영 E1, S1 E2 | 확인 건의 원인 번호 |
| BIL_REFUND_RESULT_MISMATCH | F-BIL-19 환불 결과 반영 E1 | 확인 건의 원인 번호 |
| BIL_WITHDRAWAL_CONFLICT | F-BIL-20 회원 탈퇴 취소와 확정 E1 | 확인 건의 원인 번호. 담당자가 다시 보낸 확정도 충돌이라 다시 알릴 때는 `{확인 건의 원인 번호}:{다시 온 EV-ACC-04의 occurredAt}` |
| BIL_CHECK_OVERDUE | F-BIL-21 미결 결제·환불 상태 확인 E2(확인 10회를 넘거나 결과를 모른 채 20분이 지남, D-BIL-25) | 대상 번호(구매 주문 번호, 미납 결제 요청 번호, 환불 시도 번호, 환불 사유 번호) |
| BIL_USAGE_MARK_STALE | F-BIL-15 이용권 사용 표시 해제의 하루 한 번 확인에서 24시간(안) 넘게 남은 사용 표시가 있을 때 | `usage-stale:{기준일}` |

`BIL_PAYMENT_RESULT_MISMATCH`의 `params`는 `caseType`(확인 건의 종류)과 `targetType`(확인 건의 대상 종류. 구매 주문이면 `ORDER`, 미납 결제 요청이면 `ARREARS_PAYMENT`)입니다. `BIL_CHARGE_CONFLICT`의 `businessId`는 대여 번호이고 `params`는 `rentalId`와 `revision`입니다. `BIL_CORRECTION_REJECTED`의 `businessId`는 대여 번호이고 `params`는 `rentalId`, `revision`, `rejectReason`(4.1의 거절 사유)입니다. `BIL_REFUND_RESULT_MISMATCH`의 `businessId`는 환불 사유 번호이고 `params`는 `BIL_PAYMENT_RESULT_MISMATCH`와 같습니다(차액 환불이면 `targetType`이 `DIFF_REFUND`). `BIL_CHECK_OVERDUE`의 `businessId`는 `causeId`와 같고 `params`는 `targetType`과 `checkCount`(확인 횟수)입니다. `BIL_WITHDRAWAL_CONFLICT`의 `businessId`는 확정으로 온 EV-ACC-04의 `withdrawalRequestId`입니다. `params`는 `lockedWithdrawalRequestId`이고, 그 회원의 진행 중(`PROCESSING`) 잠금의 탈퇴 요청 번호입니다. 진행 중인 잠금이 없으면 null입니다. ROOT는 두 번호 가운데 account에서 탈퇴가 확정된 번호로 [API-ACC-73](../account/Account_API명세서.md#api-acc-73)에 충돌 건을 등록합니다. 보통은 `businessId`이고, 통지의 번호만 틀렸으면 `lockedWithdrawalRequestId`입니다. 다시 알릴 때의 `lockedWithdrawalRequestId`는 다시 온 확정을 처리한 때의 값입니다. account의 앞 충돌 건은 재전송하면서 닫혔으므로 ROOT가 새 건으로 등록합니다. `BIL_USAGE_MARK_STALE`의 `businessId`는 `causeId`와 같고 `params`는 `usageCount`(남은 사용 표시 수)와 `tenantIds`(그 사용 표시가 있는 지자체 번호)입니다.

ROOT 경보로 청구 처리 권한이 생기지 않습니다. 배정 대상 건은 EV-BIL-03으로 따로 알립니다.

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1632203",
  "eventType": "EV-COM-01",
  "schemaVersion": 1,
  "occurredAt": "2026-12-19T09:00:00+09:00",
  "tenantId": "001",
  "payload": {
    "alertType": "BIL_CHECK_OVERDUE",
    "target": "ROOT",
    "occurredAt": "2026-12-19T09:00:00+09:00",
    "validUntil": "2026-12-20T09:00:00+09:00",
    "priority": "URGENT",
    "causeId": "0193d4e7-1da0-7fa4-a501-f4c7b1632004",
    "businessId": "0193d4e7-1da0-7fa4-a501-f4c7b1632004",
    "params": { "targetType": "PASS_REFUND", "checkCount": 11 }
  }
}
```

## 5. 받는 이벤트

payload는 보내는 서비스의 문서가 정의합니다. 토픽과 필드 이름은 보내는 서비스 API 명세서 4장의 것이고, 사본 컬럼과의 대응은 3.7에 있습니다. EV-POL-01과 EV-POL-03은 한 토픽으로 오므로 봉투의 `eventType`으로 가립니다. 지역 rental의 토픽은 지자체마다 따로 있어 `{tenantId}.rental.*` 전체를 받습니다. 컨슈머 그룹은 `billing-central`입니다. 공통 `processed_event`를 쓰지 않고 업무 번호·차수·버전으로 중복을 버립니다(부록 B.1). 서로 다른 이벤트의 도착 순서를 가정하지 않습니다.

| 이벤트·원본 링크 | 발행 서비스 | 사용하는 필드 | 중복·순서 판정 | 처리 기능·누락 복구 |
|---|---|---|---|---|
| [EV-POL-01 지자체 운영 정책 버전 전달](../policy/Policy_API명세서.md#ev-pol-01) · `central.policy.local-policy-changed` | policy | `tenantId`, `changeNo`, `changeAction`(`REGISTER`·`RECALCULATE`·`REPLACE`), `versionId`, `effectiveAt`, `refundDays`, `refundType`(`NONE`·`PRORATED`. `refundDays`와 함께 null일 수 있음), `products[].productCode`·`productName`·`price`·`rideMinutes`·`validityDays`·`saleStatus`(`SELLING`·`STOPPED`) | 지자체별 `changeNo`. `policy_sync.last_change_seq`보다 크지 않으면 버림. 건너뛰었으면 API-POL-19로 그 지자체를 통째로 맞춤. `retry_at`이 아직 되지 않았으면 부르지 않고 그 시각의 대조로 맞춤. 같은 `versionId`가 더 큰 `changeNo`로 다시 오면(`RECALCULATE`) 그 버전의 행과 상품을 받은 값으로 바꿈 | F-BIL-14 이용권 상품 사본 갱신. 누락은 하루 한 번 [API-POL-18](../policy/Policy_API명세서.md#api-pol-18)로 대조하고 [API-POL-19](../policy/Policy_API명세서.md#api-pol-19)로 채움 |
| [EV-POL-03 지자체 정책 예약 취소](../policy/Policy_API명세서.md#ev-pol-03) · `central.policy.local-policy-changed` | policy | `tenantId`, `changeNo`, `changeAction`(`CANCEL`·`REPLACE`·`TERMINATE`), `versionId` | 위와 같은 변경 순서 | F-BIL-14. `versionId`의 버전과 그 상품만 사본에서 뺌. `CANCEL`·`REPLACE`는 시행 전 버전에 옴. `TERMINATE`(운영 종료)는 시행 시각이 이미 지난 버전이어도 시행 여부와 무관하게 뺌. 이미 발급한 이용권과 저장한 환불 기준은 바꾸지 않음. 누락 복구는 위와 같음 |
| [EV-RNT-08 이용권 사용 표시 해제](../rental/Rent_API명세서.md#ev-rnt-08) · `{tenantId}.rental.pass-mark-released` | 지역 rental | `rentRequestId`, `passId`, `userId`(탈퇴 확정으로 회원 번호를 지운 대여 요청은 null. billing이 `passId`로 찾은 이용권의 회원 번호를 씀). 지자체는 봉투의 `tenantId` | `rentRequestId`. 이미 해제·확정된 요청이면 버림. 사용 표시보다 먼저 와도 해제로 기록 | F-BIL-15 이용권 사용 표시 해제. 누락은 하루 한 번 오래 남은 사용 표시 확인에서 EV-COM-01로 알림(자동 해제하지 않음) |
| [EV-RNT-01 대여 확정](../rental/Rent_API명세서.md#ev-rnt-01) · `{tenantId}.rental.rent-confirmed` | 지역 rental | `rentalId`, `rentRequestId`, `userId`, `passId`, `startedAt` | `rentRequestId`와 `rentalId`. 이미 확정된 요청이면 버림 | F-BIL-16 대여 확정과 이용권 유효기간 시작. 누락되면 EV-RNT-02의 `rentRequestId`·`passId`·`startedAt`으로 같은 처리를 함 |
| [EV-RNT-02 요금 확정·정정](../rental/Rent_API명세서.md#ev-rnt-02) · `{tenantId}.rental.fee-confirmed` | 지역 rental | `rentalId`, `rentRequestId`, `userId`(탈퇴가 확정된 회원의 대여면 null), `passId`, `feeRevision`(billing의 `revision`), `amount`, `endReason`, `startedAt`, `endedAt`, `isNoCharge`, `correctionCause`. 지자체는 봉투의 `tenantId` | `rentalId` + `feeRevision`. 반영한 차수보다 큰 값만 처리하고 빠진 앞 차수는 기다리지 않음(금액이 그 차수의 전체 확정액. F-BIL-17 1단계). 그 미납의 결제가 진행 중일 때만 끝날 때까지 보관(금액이 같은 정정 포함, F-BIL-12 E1). 같거나 낮은 차수는 저장한 결과만 다시 발행 | 그 대여에서 처음 받은 확정은 차수와 관계없이 F-BIL-17 대여 요금 확정과 미납 등록, 이미 반영한 대여의 더 큰 차수는 F-BIL-12 도난 요금 정정과 차액 환불 요청. `userId`가 null이면 이미 받은 대여는 `rental_charge.user_id`를, 처음 받은 확정은 `passId`로 찾은 `pass.user_id`를 쓰고, `rental_charge.is_user_withdrawn`을 참으로 저장함(D-BIL-60). 누락은 rental이 EV-BIL-01을 받을 때까지 다시 보냄(Rent D-RNT-134) |
| [EV-PAY-01 결제 종료](../payment/Payment_API명세서.md#ev-pay-01) · `central.payment.payment-closed` | payment | `paymentId`, `sourceType`(`PASS_PURCHASE`·`ARREARS_PAYMENT`), `sourceId`, `userId`, `tenantId`, `status`(`SUCCEEDED`·`FAILED`·`CANCELED`·`EXPIRED`), `closedAt`, `items[].paymentItemId`·`sourceItemId`·`amount` | `paymentId`와 원 시도의 `status` 조건. 이미 반영·종료한 시도면 버림 | F-BIL-18 결제 종료와 청구 반영. `SUCCEEDED`만 성공으로 반영하고 나머지는 불성립. 누락은 F-BIL-21 미결 결제·환불 상태 확인이 같은 번호로 API-PAY-07을 다시 불러 그 응답으로 반영 |
| [EV-PAY-02 환불 완료](../payment/Payment_API명세서.md#ev-pay-02) · `central.payment.refund-completed` | payment | `refundId`, `refundReasonId`, `paymentId`, `paymentItemId`, `userId`, `tenantId`, `itemType`, `amount`, `cardCancelAmount`, `mileageRestoreAmount`, `completedAt` | `refundReasonId`와 시도의 `status` 조건(D-BIL-45). API-PAY-08의 즉시 완료 응답과 겹쳐도 한 번만 반영 | F-BIL-19 환불 결과 반영. 누락은 F-BIL-21이 같은 사유 번호로 API-PAY-08을 다시 불러 확인 |
| [EV-PAY-03 환불 실패](../payment/Payment_API명세서.md#ev-pay-03) · `central.payment.refund-failed` | payment | `refundId`, `refundReasonId`, `paymentId`, `paymentItemId`, `failReason`(`CANCEL_DECLINED`), `declineReason`(`NOT_APPROVED`·`OVER_AMOUNT`·`ANOMALY`. 없을 수 있음) | 위와 같음 | F-BIL-19. 차액 환불이면 `declineReason`을 시도에 저장해 수동 확인 상세(API-BIL-17)에 보여 줌(D-BIL-54). 누락 복구는 위와 같음 |
| [EV-ACC-03 탈퇴 취소](../account/Account_API명세서.md#ev-acc-03) · `central.account.withdrawal-canceled` | account | `userId`, `withdrawalRequestId` | 회원 번호 + 탈퇴 요청 번호. `PROCESSING`일 때만 `CANCELED`로. 기록이 없으면 `CANCELED`로 넣어 늦게 온 잠금을 막고, 이미 끝난 요청이면 버림 | F-BIL-20 회원 탈퇴 취소와 확정. 누락은 account가 재발행(Account F-ACC-26 시민 탈퇴 결과 재확인) |
| [EV-ACC-04 탈퇴 확정](../account/Account_API명세서.md#ev-acc-04) · `central.account.withdrawal-confirmed` | account | `userId`, `withdrawalRequestId`, `confirmedAt`(만료 전 이용권을 가르는 기준이고 소멸 시각. D-BIL-64) | 회원 번호 + 탈퇴 요청 번호. `PROCESSING`일 때만 `CONFIRMED`로. 이미 `CONFIRMED`면 버림. 기록이 없거나 `CANCELED`·`REPLACED`면 충돌로 기록(F-BIL-20 E1). 충돌 건이 열린 채 다시 오면 봉투의 `occurredAt`이 건을 연 시각과 마지막으로 다시 알린 확정의 `occurredAt`보다 늦을 때만 EV-COM-01을 다시 보냄 | F-BIL-20. 누락 복구는 위와 같음 |
| [EV-ACC-08 청구 운영 담당자 계정 상태 변경](../account/Account_API명세서.md#ev-acc-08) · `central.account.billing-operator-status-changed` | account | `accountId`, `status`(`ACTIVE`·`STOPPED`), `stateVersion`, `changedAt` | 계정별 버전. 낮은 버전은 버리고, 같은 버전에 상태가 다르면 확인 전까지 차단. 더 큰 버전을 받거나 하루 한 번 대조에서 원본 상태로 맞추면 풂 | F-BIL-21 미결 결제·환불 상태 확인의 담당자 상태 확인. 누락은 하루 한 번 [API-ACC-64](../account/Account_API명세서.md#api-acc-64)로 채움 |
| [EV-TNT-02 지자체 상태 변경](../tenant/Tenant_API명세서.md#ev-tnt-02) · `central.tenant.status-changed` | tenant | `tenantId`, `changeType`(`SCHEDULE`·`REPLACE`·`CANCEL`·`APPLY`), `changeNo`, `appliedNo`, `appliedAt`, `operationStatus`(`REGISTERED`·`READY`·`ACTIVE`·`PAUSED`·`ENDED`), `flags.isPurchaseAllowed`, `reservation`(`reservationNo`, `targetStatus`, `effectiveAt`, `flags.isPurchaseAllowed`. 없으면 null), `closedReservationNo`(확인·기록용. 반영 조건이 아님) | 지자체별로 예정은 `changeNo`가 `latest_change_no`보다 클 때만, 현재 상태는 `APPLY`의 `appliedNo`가 `applied_no`보다 클 때만 따로 반영. 둘 다 아니면 버림 | F-BIL-22 지자체 상태 사본 갱신과 운영 중지·종료 시 이용권 보유자 알림. 현재 상태·판정값·보유자 알림은 `APPLY`일 때만 바꾸고 나머지는 예정만 `reservation`으로 통째로 바꿈(null이면 지움). 누락은 하루 한 번 [API-TNT-29](../tenant/Tenant_API명세서.md#api-tnt-29)로 채움 |
| [EV-TNT-03 지자체 이름 등 기본 정보 변경](../tenant/Tenant_API명세서.md#ev-tnt-03) · `central.tenant.info-changed` | tenant | `tenantId`, `tenantName`, `infoChangeNo` | 지자체별 `infoChangeNo`. `info_change_no`보다 크지 않으면 버림 | F-BIL-22. 누락은 하루 한 번 [API-TNT-30](../tenant/Tenant_API명세서.md#api-tnt-30)으로 채움 |

## 6. 오류 코드 전체

### 6.1 코드 목록

| 코드 | HTTP | 시민·호출자 안내 | API·예외 | 재시도 |
|---|---|---|---|---|
| BIL_INVALID_INPUT | 400 | 요청 값을 확인해 주세요 | 전체(필수 값 누락, 형식·범위 오류) | 고친 뒤 |
| BIL_TENANT_REQUIRED | 400 | 지자체를 선택해 주세요 | API-BIL-04 · F-BIL-03 E1 | 고친 뒤 |
| BIL_TOO_MANY_IDS | 400 | 한 번에 물을 수 있는 수를 넘음 | API-BIL-25 | 나눠서 |
| BIL_FORBIDDEN | 403 | 권한이 없습니다 | 내부 API 전체(다른 지역의 지자체나 번호를 보냄). 역할·세션 종류가 맞지 않으면 Gateway가 거절 | 안 함 |
| BIL_INTERNAL_FORBIDDEN | 403 | 허용하지 않은 내부 호출 | API-BIL-20~25 | 안 함 |
| BIL_OPERATOR_NOT_ALLOWED | 403 | 이 업무를 처리할 수 없습니다. 배정을 확인해 주세요 | API-BIL-16~19 · F-BIL-21 E3 | 안 함 |
| BIL_PASS_NOT_FOUND | 404 | 이용권을 찾을 수 없습니다 | API-BIL-05 · F-BIL-04 E1 | 안 함 |
| BIL_ATTEMPT_NOT_FOUND | 404 | 결제 요청을 찾을 수 없습니다 | API-BIL-10 | 안 함 |
| BIL_USER_NOT_FOUND | 404 | 이용자를 찾을 수 없습니다 | API-BIL-12 | 안 함 |
| BIL_CASE_NOT_FOUND | 404 | 확인 업무를 찾을 수 없습니다 | API-BIL-15·17·18·19 | 안 함 |
| BIL_USAGE_NOT_FOUND | 404 | 사용 기록 없음 | API-BIL-22 | 안 함 |
| BIL_KEY_CONFLICT | 409 | 같은 요청 번호에 다른 내용 | API-BIL-02·05·07·21·23 | 안 함(새 키) |
| BIL_WITHDRAWAL_IN_PROGRESS | 409 | 탈퇴 처리 중에는 이용할 수 없습니다 | API-BIL-02·05·21 · F-BIL-02 E1, F-BIL-04 E1, F-BIL-11 E1 | 탈퇴 취소 뒤. 탈퇴가 확정됐으면 다시 하지 않음 |
| BIL_ARREARS_RESTRICTED | 409 | 미납 요금을 납부한 뒤 이용할 수 있습니다 | API-BIL-02·21 · F-BIL-02 E1, F-BIL-11 E1 | 납부 뒤 |
| BIL_PASS_ALREADY_OWNED | 409 | 이미 이용권이 있습니다 | API-BIL-02 · F-BIL-02 E1 | 만료·환불 뒤 |
| BIL_ORDER_PENDING | 409 | 진행 중인 구매가 있습니다 | API-BIL-02 · F-BIL-02 E1 | 앞 주문이 끝난 뒤 |
| BIL_PRODUCT_NOT_AVAILABLE | 409 | 지금 살 수 없는 상품입니다 | API-BIL-02 · F-BIL-02 E1, F-BIL-14 E1 | 상품 목록을 다시 본 뒤 |
| BIL_TENANT_NOT_PURCHASABLE | 409 | 이 지자체에서는 지금 이용권을 살 수 없습니다 | API-BIL-02 · F-BIL-02 E4 | 운영 재개 뒤 |
| BIL_PASS_NOT_REFUNDABLE | 409 | 환불할 수 없는 이용권입니다 | API-BIL-05 · F-BIL-04 E1 | 안 함 |
| BIL_SUCCESSION_PASS_NOT_REFUNDABLE | 409 | 승계 이용권은 기존 운영기관에 문의해 주세요 | API-BIL-05 · F-BIL-04 E1 | 안 함 |
| BIL_PASS_IN_USE | 409 | 대여가 끝난 뒤 환불할 수 있습니다 | API-BIL-05 · F-BIL-04 E1 | 대여 종료 뒤 |
| BIL_ARREARS_INVALID_TARGET | 409 | 미납 목록이 바뀌었습니다. 새로고침해 주세요 | API-BIL-07 · F-BIL-06 E1 | 목록을 다시 본 뒤 |
| BIL_ARREARS_PAYMENT_IN_PROGRESS | 409 | 결제 확인 중인 미납이 포함돼 있습니다 | API-BIL-07 · F-BIL-06 E2 | 앞 결제가 끝난 뒤 |
| BIL_CASE_CLOSED | 409 | 이미 끝난 업무입니다 | API-BIL-15·19 | 안 함 |
| BIL_ASSIGN_SEQ_CONFLICT | 409 | 배정이 바뀌었습니다. 다시 조회해 주세요 | API-BIL-15 | 다시 읽은 뒤 |
| BIL_OPERATOR_NOT_ACTIVE | 409 | 배정할 수 없는 담당 계정입니다 | API-BIL-15 · F-BIL-21 E3 | API-BIL-26을 다시 읽어 다른 계정으로 |
| BIL_CASE_TYPE_MISMATCH | 409 | 이 업무에는 쓸 수 없는 처리입니다 | API-BIL-18·19 | 안 함 |
| BIL_DIFF_REFUND_NOT_FAILED | 409 | 앞 환불 결과가 확정되지 않았습니다 | API-BIL-19 · F-BIL-21 E2 | 실패 확정 뒤 |
| BIL_ATTEMPT_SEQ_CONFLICT | 409 | 환불 시도가 바뀌었습니다. 다시 조회해 주세요 | API-BIL-19 | 다시 읽은 뒤 |
| BIL_USAGE_RELEASED | 409 | 이미 해제된 대여 요청 | API-BIL-21 · F-BIL-11 E1·E2 | 안 함(새 대여 요청) |
| BIL_PASS_NOT_USABLE | 409 | 쓸 수 있는 이용권이 없습니다 | API-BIL-21 · F-BIL-11 E1 | 구매 뒤 |
| BIL_PASS_EXPIRED | 409 | 이용권이 만료됐습니다 | API-BIL-21 · F-BIL-11 E1 | 구매 뒤 |
| BIL_PASS_REFUNDING | 409 | 환불 중인 이용권입니다 | API-BIL-21 · F-BIL-11 E1 | 환불 결과 뒤 |
| BIL_SUCCESSION_CONTENT_MISMATCH | 409 | 같은 번호·원본에 다른 내용 | API-BIL-24 · F-BIL-23 E1 | 안 함 |
| BIL_SUCCESSION_CLOSED | 409 | 운영 종료 뒤에는 저장 결과 조회만 | API-BIL-24 | 안 함(API-BIL-25로 대조) |
| BIL_TENANT_COPY_MISSING | 503 | 잠시 후 다시 시도해 주세요 | API-BIL-01·02·04 · F-BIL-01 E2, F-BIL-02 E4, F-BIL-03 E1 | 잠시 뒤 |

### 6.2 예외 흐름 번호가 없는 오류

기능명세서의 기능 카드에 예외 흐름 번호가 없어 이 문서가 구현 기준으로 둔 오류입니다.

- 본인·소속 범위: `BIL_ATTEMPT_NOT_FOUND`, `BIL_USER_NOT_FOUND`, `BIL_USAGE_NOT_FOUND`. 범위 밖 자원은 있는지 없는지 드러내지 않고 404로 답합니다(R-BIL-01).
- 수동 확인 배정과 처리: `BIL_CASE_NOT_FOUND`, `BIL_CASE_CLOSED`, `BIL_ASSIGN_SEQ_CONFLICT`, `BIL_CASE_TYPE_MISMATCH`, `BIL_ATTEMPT_SEQ_CONFLICT`. F-BIL-21 미결 결제·환불 상태 확인의 배정·종료·재시작 조건을 조건부 갱신으로 지킬 때 나옵니다.
- 같은 키에 다른 입력: `BIL_KEY_CONFLICT`(부록 B.1).
- 승계: `BIL_SUCCESSION_CLOSED`(F-BIL-23 제공 범위의 '운영 종료 후에는 저장 결과 조회만'), `BIL_TOO_MANY_IDS`(한 번에 100개(안)).
- 공통: `BIL_INVALID_INPUT`, `BIL_FORBIDDEN`, `BIL_INTERNAL_FORBIDDEN`.

### 6.3 정상 응답의 상태값으로 답하는 예외

실패 응답은 `code`, `message`, `requestId`만 담으므로, 사유·건수·새 조건을 돌려줘야 하거나 업무 기록이 남는 예외는 정상 응답의 상태값으로 답합니다.

| 예외 흐름 | API | 응답 값 |
|---|---|---|
| F-BIL-01 E1 | API-BIL-01 | `isPurchasable = false`, `blockReasons` |
| F-BIL-02 E1(조건 변경) | API-BIL-02 | `result = TERMS_CHANGED`, `currentTerms`, `changeSeq` |
| F-BIL-02 E2 · E3 | API-BIL-02 | `status = CANCELED` + `cancelReason` · `status = PENDING` + `isDelayGuided = true` |
| F-BIL-04 E2 · E3 | API-BIL-05 | `status = REJECTED` · `status = CHECKING` |
| F-BIL-06 E3 · E4 | API-BIL-07 | `status = ENDED` + `endReason` · `status = CHECKING` + `isDelayGuided = true` |
| F-BIL-07 E1 | API-BIL-08·09 | 범위 밖 대여를 결과에서 뺌 |
| F-BIL-10 E1 | API-BIL-20 | `isEligible = false`, `rejectReason`, `unpaidTotal` |
| F-BIL-13 E1 · E2 | API-BIL-23 | `result = BLOCKED` + `blocks` · `result = NOT_LOCKED` |
| F-BIL-23 E2 · E3 | API-BIL-24·25 | `outcome = WITHDRAWING`·`REJECTED` · `outcome = HELD` + `holdReason` |

## 7. 미정

| 질문 | 영향받는 API·이벤트 | 협의 대상 | 확정 시점 |
|---|---|---|---|
| 전달 수준이 (안)인 알림 네 가지(`BIL_PAYMENT_SUCCEEDED`·`BIL_PAYMENT_FAILED`·`BIL_PASS_REFUND_COMPLETED`·`BIL_PASS_REFUND_FAILED`). 알림함·푸시 구분은 notification이 `alertType`으로 정하고 이 문서의 '전달' 열은 요청하는 수준 | EV-BIL-03 | 한일 님(notification) | 수신 구현 전 |
| 알림 발송 유효 시각. 보통 24시간(안), 운영 중지·종료 안내 72시간(안), 운영 경보 24시간(안) | EV-BIL-03, EV-COM-01 | 한일 님(notification), 기획·운영 | 발송 시험 전 |
| 승계 요청의 필드 이름과 `sourceStatus` 네 값. 기능명세서는 '상태, 취소·환불 여부'를 따로 적고 ERD는 `source_status` 하나로 받음. 지원하지 않는 조건을 받는 `unsupportedConditions`는 ERD에 저장 컬럼이 없음 | API-BIL-24 | 환우 님(integration) | Integration API 명세서 다음 개정 |
| 승계 응답의 `HELD`(보류)와 `firstSuccessionRequestId`를 integration `closure_review`가 그대로 받는지(기능명세서 5.2) | API-BIL-24·25 | 환우 님(integration) | Integration API 명세서 다음 개정 |
| 배정할 담당 계정 목록(API-BIL-26)에 표시할 이름. billing의 담당 계정 사본에는 계정 번호·상태·버전만 있어 계정 번호만 답함. 이름을 보이려면 EV-ACC-08과 API-ACC-64에 표시 이름을 더해야 함 | API-BIL-26 | 한일 님(account) | 운영 도구 화면 설계 때 |
| 중요 공지 대상 요청(Notification EV-NTF-02)에 이용권 보유자 묶음을 답하는 이벤트. 번호와 payload가 없어 이 문서에 넣지 않았음 | 4장, 5장 | 한일 님(notification), 규성 | 중요 공지 구현 전 |
