# 지자체(tenant) API 명세서

> [공통 규격](../공통_API·DB규격.md) 1~6장과 8장을 적용한다. 지자체 상태를 주고받는 기준은 [공통 설계](../공통_설계문서.md) 8장과 10장이다.
>
> 외부 API 28개 · 내부 API 7개 · 보내는 이벤트 9개(공통 경보 포함) · 받는 이벤트 8개 · 오류 코드 23개
>
> API-TNT-33~35와 중단·경로 검증·철거 결과 재요청의 계약을 설명한다. Tenant는 배포 유효성 확인, 철거 승인 확인, Gateway 검증 상태 조회를 모두 구현했다. 인프라 실연동 시험과 두 Pod의 실제 경로 검증은 남아 있다.

- 담당 · 한일
- 작성일 · 2026-12-19
- 기준 · [Tenant 기능명세서](Tenant_기능명세서.md) / 커밋 `832abea` 및 이번 연동 합의 / [Tenant ERD](Tenant_ERD.md) · [SQL](Tenant_ERD.sql)
- 경로 · 외부 요청의 `/api` 접두어를 뗀 경로다. tenant는 중앙 서비스라 지역 선택이 없다. 내부 주소는 `http://tenant.central`이다(공통 규격 3.1).
- 표기 · "(안)"은 기능명세서의 (안)·(제안)을 그대로 옮긴 값이거나 이 문서의 제안값, "(확인 필요)"는 다른 서비스나 팀 결정에 달린 값이다.

**이 문서에서 정한 구현 기준**(기능명세서·ERD에 없어 여기서 정한 것. 계약에 영향이 큰 것은 [7장](#7-미정)에도 적었다)

| 항목 | 기준 |
|---|---|
| 경로 | 공개는 `/tenant`, 지자체 관리자는 `/admin/tenant`, 중앙 관리자는 `/central/tenant`, 내부는 `/internal/tenant`. 지자체 관리자 경로의 `{tenantId}`는 소속 지자체와 같아야 한다 |
| 상태·번호의 필드 이름 | ERD 컬럼을 camelCase로 쓴다. 두 번호만 줄였다: `applied_status_change_no` → `appliedNo`, `latest_status_change_no` → `latestChangeNo`(받는 서비스 12개의 사본 컬럼 `applied_no`, `latest_change_no`와 같게) |
| 현재 상태와 예정의 이름 | 현재 상태 `operationStatus`, 예정은 `reservation.targetStatus`·`reservation.effectiveAt`·`reservation.reservationNo`(ERD `tenant`, `status_reservation`). 받는 서비스의 사본 컬럼 `current_status`·`scheduled_status`·`scheduled_at`에 대응한다 |
| 판정값 7개 | `flags` 객체의 `isSelectable`, `isMapVisible`, `isPurchaseAllowed`, `isRentalAllowed`, `isPolicySaveAllowed`, `isAccountManageAllowed`, `isAssetRegistrationAllowed`(R-TNT-01의 표 순서). ERD에 컬럼이 없고 원본에서 계산한다 |
| EV-TNT-02의 변경 종류 | `SCHEDULE` 예정 등록, `REPLACE` 예정 교체, `CANCEL` 예정 취소, `APPLY` 적용 확정(ERD `operation_history.operation_type`의 값). 수락(F-TNT-04)과 준비 전환(F-TNT-11)의 적용 확정도 이벤트에서는 `APPLY`다 |
| 닫힌 예약 번호 | 교체로 대체한 예약, 취소한 예약, 적용한 예약의 번호를 `closedReservationNo` 하나로 보낸다 |
| 점검 결과 | 항목 코드 `OPERATION_POLICY`·`PASS_PRODUCT`·`STATION`·`BIKE`·`DRIVER`·`MIGRATION_READY`, 결과 `MET` 충족·`NOT_MET` 미충족·`UNKNOWN` 확인 불가·`NOT_APPLICABLE` 적용 제외 |
| 점검 미통과의 응답 | F-TNT-03 활성화·재개 요청 E3, F-TNT-04 활성화·재개 요청 처리 E2는 HTTP 오류가 아니라 200의 `result = NOT_PASSED`와 항목별 결과로 답한다 |
| 발급 결과 불명의 응답 | F-TNT-16 지자체 MASTER 계정 발급 E3은 200의 `result = UNKNOWN`으로 답한다 |
| 과거 기록 대조 | 정리 완료 기록만 겹치면 409 `TNT_PAST_RECORD_CONFIRM_REQUIRED`로 답하고, 화면이 API-TNT-12로 비교표를 받아 확인한 번호를 `confirmedPastTenantIds`에 담아 다시 보낸다 |
| 멱등 | 지자체 등록과 요청 제출만 `Idempotency-Key`. 예정·정보 수정·발급은 기준 버전(`expectedVersion`) 대조, 수락·반려·취소는 요청 상태 조건으로 중복을 막는다 |
| 실패 응답의 `details` | `TNT_EFFECTIVE_AT_TOO_EARLY`만 [가능한 첫 시각](#tnt-earliest-effective-at)을 `details.earliestEffectiveAt`으로 안내한다(API-TNT-09·10·23·24·26·27). 나머지는 공통 규격 6장 그대로 |
| 목록 | 관리자 목록은 커서 방식(`cursor`, `size` 기본 20·최대 100). 공개 목록과 내부 목록은 나누지 않고 전체를 한 번에 준다(지자체는 최대 999건) |
| 작업 이력 | 상세 응답에 넣지 않고 따로 조회한다(API-TNT-03·16) |
| 이벤트 토픽 | `central.tenant.created`, `central.tenant.status-changed`, `central.tenant.info-changed`, `central.tenant.alert-requested`, `central.tenant.master-issuable`, `central.tenant.ops-alert-requested` |
| EV-TNT-02의 다시 보내기 | 같은 `eventId`와 같은 payload로 다시 발행한다. F-TNT-20 지역 대여 사본 저장 확인은 최초 전송 성공 시 `status_delivery_ack.first_sent_at`을 기록하고 회신까지 원본을 보존한다. 운영 재전송으로 경보 기한을 늦추지 않는다. 연동 시험에서는 1분 간격으로 회신이 올 때까지 경보 뒤에도 재전송한다. 받는 쪽은 `changeNo`로 중복을 가린다 |
| 알림 요청의 필드 이름 | notification 문서 5.2가 기준으로 삼은 표현(`alertType`, `targetRoles` + `targetTenantId`, `occurredAt`, `validUntil`, `priority`, `causeId`, `businessId`, `params`). EV-COM-01만 `target = ROOT` |

[API 목록](#1-api-목록) · [외부 API](#2-외부-api) · [내부 API](#3-내부-api) · [보내는 이벤트](#4-보내는-이벤트) · [받는 이벤트](#5-받는-이벤트) · [오류 코드 전체](#6-오류-코드-전체) · [미정](#7-미정)

## 1. API 목록

기능명세서 부록 B.4와 0.6을 대조했다. 한 기능의 외부·내부 요청은 번호를 따로 준다. HTTP 요청이 없는 기능은 1.1에 적었다.

| 번호 | 메서드 | 경로 | 호출자 | 기능 | 멱등 키 |
|---|---|---|---|---|---|
| [API-TNT-01](#api-tnt-01) | GET | `/tenant/tenants` | 시민(비로그인 포함) | F-TNT-10 지자체 선택 목록·지도용 목록 · 선택용·지도용 목록 | 없음 |
| [API-TNT-02](#api-tnt-02) | GET | `/admin/tenant/tenants/{tenantId}` | 지자체 MASTER·GENERAL | F-TNT-08 지자체 목록·상세(관리자) · 소속 지자체 상세 | 없음 |
| [API-TNT-03](#api-tnt-03) | GET | `/admin/tenant/tenants/{tenantId}/operation-histories` | 지자체 MASTER·GENERAL | F-TNT-08 지자체 목록·상세(관리자) · 소속 지자체 작업 이력 | 없음 |
| [API-TNT-04](#api-tnt-04) | POST | `/admin/tenant/tenants/{tenantId}/readiness-checks` | 지자체 MASTER | F-TNT-03 활성화·재개 요청 · 미리 점검(A1) | 없음 · 조회 전용 |
| [API-TNT-05](#api-tnt-05) | POST | `/admin/tenant/tenants/{tenantId}/activation-requests` | 지자체 MASTER | F-TNT-03 활성화·재개 요청 · 요청 제출 | Idempotency-Key |
| [API-TNT-06](#api-tnt-06) | POST | `/admin/tenant/activation-requests/{requestId}/cancellations` | 지자체 MASTER | F-TNT-03 활성화·재개 요청 · 요청 취소(A2) | 요청 번호·대기 상태 |
| [API-TNT-07](#api-tnt-07) | GET | `/admin/tenant/activation-requests` | 지자체 MASTER·GENERAL | F-TNT-09 활성화·재개 요청 목록·상세 · 소속 지자체 요청 목록 | 없음 |
| [API-TNT-08](#api-tnt-08) | GET | `/admin/tenant/activation-requests/{requestId}` | 지자체 MASTER·GENERAL | F-TNT-09 활성화·재개 요청 목록·상세 · 소속 지자체 요청 상세 | 없음 |
| [API-TNT-09](#api-tnt-09) | POST | `/admin/tenant/tenants/{tenantId}/pause-reservations` | 지자체 MASTER | F-TNT-05 운영 중지 예정 관리 · 예정 등록 | expectedVersion 대조 |
| [API-TNT-10](#api-tnt-10) | POST | `/admin/tenant/tenants/{tenantId}/pause-reservations/{reservationNo}/replacements` | 지자체 MASTER | F-TNT-05 운영 중지 예정 관리 · 예정 교체(A1) | expectedVersion 대조 |
| [API-TNT-11](#api-tnt-11) | POST | `/admin/tenant/tenants/{tenantId}/pause-reservations/{reservationNo}/cancellations` | 지자체 MASTER | F-TNT-05 운영 중지 예정 관리 · 예정 취소(A2) | expectedVersion 대조 |
| [API-TNT-12](#api-tnt-12) | POST | `/central/tenant/duplicate-checks` | 중앙 MASTER | F-TNT-01 지자체 등록 · 중복 기록 대조(A1), F-TNT-07 지자체 정보 수정 · 과거 기록 대조(A2) | 없음 · 조회 전용 |
| [API-TNT-13](#api-tnt-13) | POST | `/central/tenant/tenants` | 중앙 MASTER | F-TNT-01 지자체 등록 · 등록 | Idempotency-Key |
| [API-TNT-14](#api-tnt-14) | GET | `/central/tenant/tenants` | 중앙 MASTER·GENERAL | F-TNT-08 지자체 목록·상세(관리자) · 목록 | 없음 |
| [API-TNT-15](#api-tnt-15) | GET | `/central/tenant/tenants/{tenantId}` | 중앙 MASTER·GENERAL | F-TNT-08 지자체 목록·상세(관리자) · 상세 | 없음 |
| [API-TNT-16](#api-tnt-16) | GET | `/central/tenant/tenants/{tenantId}/operation-histories` | 중앙 MASTER·GENERAL | F-TNT-08 지자체 목록·상세(관리자) · 작업 이력 | 없음 |
| [API-TNT-17](#api-tnt-17) | PATCH | `/central/tenant/tenants/{tenantId}` | 중앙 MASTER | F-TNT-07 지자체 정보 수정 | expectedVersion 대조 |
| [API-TNT-18](#api-tnt-18) | POST | `/central/tenant/tenants/{tenantId}/master-issuances` | 중앙 MASTER | F-TNT-16 지자체 MASTER 계정 발급 · 발급·재요청 | expectedVersion 대조 |
| [API-TNT-19](#api-tnt-19) | GET | `/central/tenant/activation-requests` | 중앙 MASTER·GENERAL | F-TNT-09 활성화·재개 요청 목록·상세 · 요청 목록 | 없음 |
| [API-TNT-20](#api-tnt-20) | GET | `/central/tenant/activation-requests/{requestId}` | 중앙 MASTER·GENERAL | F-TNT-09 활성화·재개 요청 목록·상세 · 요청 상세 | 없음 |
| [API-TNT-21](#api-tnt-21) | POST | `/central/tenant/activation-requests/{requestId}/acceptances` | 중앙 MASTER | F-TNT-04 활성화·재개 요청 처리 · 수락 | 요청 번호·대기 상태 |
| [API-TNT-22](#api-tnt-22) | POST | `/central/tenant/activation-requests/{requestId}/rejections` | 중앙 MASTER | F-TNT-04 활성화·재개 요청 처리 · 반려(A1) | 요청 번호·대기 상태 |
| [API-TNT-23](#api-tnt-23) | POST | `/central/tenant/tenants/{tenantId}/pause-reservations` | 중앙 MASTER | F-TNT-05 운영 중지 예정 관리 · 예정 등록 | expectedVersion 대조 |
| [API-TNT-24](#api-tnt-24) | POST | `/central/tenant/tenants/{tenantId}/pause-reservations/{reservationNo}/replacements` | 중앙 MASTER | F-TNT-05 운영 중지 예정 관리 · 예정 교체(A1) | expectedVersion 대조 |
| [API-TNT-25](#api-tnt-25) | POST | `/central/tenant/tenants/{tenantId}/pause-reservations/{reservationNo}/cancellations` | 중앙 MASTER | F-TNT-05 운영 중지 예정 관리 · 예정 취소(A2) | expectedVersion 대조 |
| [API-TNT-26](#api-tnt-26) | POST | `/central/tenant/tenants/{tenantId}/end-reservations` | 중앙 MASTER | F-TNT-06 운영 종료 예정 관리 · 예정 등록 | expectedVersion 대조 |
| [API-TNT-27](#api-tnt-27) | POST | `/central/tenant/tenants/{tenantId}/end-reservations/{reservationNo}/replacements` | 중앙 MASTER | F-TNT-06 운영 종료 예정 관리 · 예정 교체(A1) | expectedVersion 대조 |
| [API-TNT-28](#api-tnt-28) | POST | `/central/tenant/tenants/{tenantId}/end-reservations/{reservationNo}/cancellations` | 중앙 MASTER | F-TNT-06 운영 종료 예정 관리 · 예정 취소(A2) | expectedVersion 대조 |
| [API-TNT-29](#api-tnt-29) | GET | `/internal/tenant/tenants/{tenantId}/status` | 지역 rental·field-ops·report·prediction·bike·station·integration, billing, mileage, statistics, policy, account | F-TNT-14 지자체 최신 상태 확인 | 없음 |
| [API-TNT-30](#api-tnt-30) | GET | `/internal/tenant/tenants` | policy, statistics, billing, 지역 station | F-TNT-15 지자체 기본 정보 목록 조회 | 없음 |
| [API-TNT-31](#api-tnt-31) | GET | `/internal/tenant/tenants/{tenantId}/status-histories` | statistics, mileage, 지역 field-ops | F-TNT-18 실제 상태 변경 이력 제공 | 없음 |
| [API-TNT-32](#api-tnt-32) | GET | `/internal/tenant/selectable-tenants` | policy | F-TNT-10 지자체 선택 목록·지도용 목록 · policy용 활성 전체 조회 | 없음 |
| [API-TNT-33](#api-tnt-33) | GET | `/internal/tenant/tenants/{tenantId}/deployment-jobs/{jobId}/eligibility` | infra | F-TNT-17 지역 서비스 배포 결과 반영 · 실행 직전 확인 | 없음 |
| [API-TNT-34](#api-tnt-34) | GET | `/internal/tenant/tenants/{tenantId}/teardown-jobs/{jobId}/approval` | infra | F-TNT-12 정리 확인 · 철거 직전 확인 | 없음 |
| [API-TNT-35](#api-tnt-35) | GET | `/internal/tenant/tenants/{tenantId}/gateway-verification` | infra | F-TNT-12 정리 확인 · Gateway 검증 상태 조회 | 없음 |

### 1.1 HTTP 요청이 없는 기능

서비스 pod는 2개다. 주기 작업은 ShedLock으로 중복 실행을 줄이고, 같은 처리가 두 번 돌아도 결과가 같게 한다. 주기 가운데 기능명세서에 없는 값은 "(안)"이다.

| 기능 | 시작 계기·주기 | 복수 pod에서 한 번만 되게 하는 방법 | 예외 흐름의 처리 |
|---|---|---|---|
| F-TNT-11 준비 전환 | EV-ACC-07 수신 | `processed_event`와 지자체 행의 조건부 갱신(`operation_status = 'REGISTERED'`이고 배포 완료일 때만). 보류는 `pk_pending_preparation`, `uq_pending_preparation_event` | E1 배포 완료를 확인할 수 없으면 `pending_preparation`에 두고 F-TNT-17 지역 서비스 배포 결과 반영에서 다시 검사(안). E2 등록 대기가 아니면 반영하지 않음. E3 없는 번호는 반영하지 않고 EV-COM-01 `TNT_UNKNOWN_TENANT_EVENT` |
| F-TNT-12 정리 확인 | F-TNT-19 운영 중지·종료 예정 적용의 등록 취소 확정 때 즉시, 그 밖은 기본 매일 02:00(KST). 마감 증빙은 완료된 건을 별도 시각에 재조회 | `operation_status = 'ENDED'`이고 `cleanup_completed_at IS NULL`인 행만 조건부 갱신. 두 pod가 함께 물어도 세 서비스의 조회는 읽기 전용이고 완료 기록은 한 번만 됨 | E1 남은 업무가 있으면 보류하고 다음 날 다시. E2 종료 미반영(0건 포함)이면 보류. 해당 서비스가 API-TNT-29로 사본을 맞춤. E3 무응답·오류·필수 값 누락이면 그 번호만 보류 |
| F-TNT-12 철거 검증 | 정리 완료 뒤 경로 전환 전, 증빙 변경·실패 복구 시 재검증 | 3.5에서 계정 인수·안내 명단을 각각 대조하고 이용권·마일리지·과거 대여·기존 서비스 결제의 미확정 이관 결과를 직접 조회해 증빙 저장. 기존 정리 완료 시각 유지 | 검증이 하나라도 불완전하면 해당 지역 경로 전환·철거 보류 |
| F-TNT-13 Redis 지자체 상태 갱신·복구 | 등록·상태 변경·지도 노출 변경 직후 그 지자체, 주기적으로 전체(`moduta.tenant.status-refresh-interval`, 기본 1분, 안) | Redis 값에 `latestChangeNo`와 `appliedNo`를 함께 쓰고 더 큰 번호일 때만 덮음. 전체 갱신은 일괄 삭제 없이 누락·불일치를 복구. 원본과 같은 값은 만료 시간만 갱신(7장 제안) | E1 실패하면 제한된 횟수만 다시 하고 다음 전체 갱신에서 복구. E2 일부 지역만 실패하면 나머지는 계속. E3 오래된 변경의 재시도는 적용하지 않음. 이벤트와 알림을 다시 내지 않음 |
| F-TNT-17 지역 서비스 배포 결과 반영 | [EV-INF-01](#ev-inf-01)의 배포 결과(`DEPLOY`) 수신. 철거 결과(`TEARDOWN`)는 F-TNT-12 정리 확인의 철거 기록에 [EV-INF-01](#ev-inf-01)의 대조 기준으로 반영. [장애 해소 통지](#deployment-recovered)도 같은 작업에 따로 기록. 실제 재배포는 Tenant가 새 `jobId`로 [EV-TNT-06](#ev-tnt-06)을 요청 | `infrastructure_job`의 `status = 'WAITING'` 조건부 갱신과 `tenant.current_deployment_job_id` 대조. 발급 가능 알림은 원인 번호 `{tenantId}:{jobId}`로 한 번 | E1 없는 번호·다른 번호·과거 작업은 반영하지 않음. E2 운영 종료 뒤의 성공 통지는 발급과 알림을 막음. E3 하나라도 실패하면 실패 사유를 남기고 발급 보류. E4 알림만 실패하면 완료 기록 유지 |
| F-TNT-19 운영 중지·종료 예정 적용 | 적용 시각 도래, 재시작 뒤 기한이 지난 미처리 예약 발견. 도래한 예약 확인 간격은 `moduta.tenant.reservation-poll-interval`(구현·시험 기본값 `1s`). 기술상 설정 범위는 `2ms`~`1h`이며 운영 간격은 아래 NF-TNT-09 목표(안)를 고려해 정한다 | `ix_status_reservation_due`에서 집은 뒤 지자체 행을 잠그고 `status = 'RESERVED'` 조건부 갱신. `uq_operation_history_once_apply`가 예약 한 건의 두 번 적용을 막음 | E1 교체·취소·이미 적용된 예약은 0행이라 통지를 반복하지 않음. E2 동시 변경이면 다시 읽고 유효한 것만. E3 발행 실패는 아웃박스가 같은 번호로 다시 발행. E4 등록 취소의 배포 중단 실패는 종료·정리 완료를 유지 |
| F-TNT-20 지역 대여 사본 저장 확인 | EV-TNT-02 발행 때 추적 행 생성, EV-RNT-13 수신, 미확인 건의 재전송 시각과 경보 기한 점검(`moduta.tenant.delivery-poll-interval`, 기본 5초). 늦은 회신을 받을 때도 기한 확인 | `pk_status_delivery_ack`. 회신은 `ack_at IS NULL` 조건부 갱신. 미확인 건은 `FOR UPDATE SKIP LOCKED`로 집어 `attempt_count`를 올리고 다시 발행 | E1 다른 번호·과거 회신은 그 번호 밖의 확인 상태를 바꾸지 않음. E2 기한까지 회신이 없으면 `alerted_at IS NULL` 조건으로 EV-COM-01 `TNT_COPY_ACK_MISSING` 한 번(안) |
| F-TNT-15 지자체 기본 정보 목록 조회 E3 이름 충돌 정정 | EV-STN-03 수신 | `info_change_no = 충돌 당시 번호` 조건부 갱신으로 한 번만 올림. 작업 이력 `CORRECT` | 다른 지역·철거한 번호·현재 번호와 다른 통지·이미 처리한 통지는 정정본을 내지 않음. 정정 뒤 재발하면 EV-COM-01 `TNT_NAME_CONFLICT_REPEATED` 한 번 |
| 아웃박스 발행 | 상시 | `FOR UPDATE SKIP LOCKED`(공통 규격 10장) | 실패하면 공통 규격 4.3의 간격으로 다시 |

- F-TNT-19 운영 중지·종료 예정 적용의 발행 목표는 정상 환경에서 유효한 예정 시각부터 EV-TNT-02의 Kafka 최초 발행 성공 확인까지 p99 5초 이내다(NF-TNT-09, 안). 예약 확인 대기와 적용 처리, 발행 시간이 모두 포함된다. 확인 간격만 5초 이상이면 처리·발행 시간을 확보하기 어렵다.
- F-TNT-13·19·20은 `2ms`~`1h`에서 공통 규격 10장에 따라 최소 잠금 시간은 주기의 절반과 1분 중 짧은 값으로, 최대 잠금 시간은 주기의 90%로 둔다.

**F-TNT-13 Redis 지자체 상태 갱신·복구와 F-TNT-20 지역 대여 사본 저장 확인의 현행 설정**

두 작업은 각각 아래 값을 설정해도 기동한다. 주기는 해당 pod에서 한 회차가 끝난 뒤 다음 시도까지 기다리는 시간이다. 표는 ShedLock에 요청하는 최소·최대 시간이며 실제 실행 간격은 처리 시간과 잠금 획득 여부에 따라 달라진다. `2ms` 미만이나 `1h` 초과에서는 설정한 주기와 각 작업의 기존 잠금 시간을 유지한다. F-TNT-20의 점검 주기와 재전송 간격은 별개다.

| 설정한 주기 | F-TNT-13 최소 / 최대 | F-TNT-20 최소 / 최대 | 계산 기준 |
|---|---|---|---|
| `1ms` | 30초 / 54초 | 2.5초 / 4.5초 | 기존 잠금 유지. 주기의 절반인 0.5ms는 PostgreSQL 잠금 제공자에 밀리초 단위로 전달하면 0이 됨 |
| `2ms` | 1ms / 1.8ms | 1ms / 1.8ms | 자동 계산 하한. 밀리초 단위로는 둘 다 1ms |
| `1h` | 1분 / 54분 | 1분 / 54분 | 자동 계산 상한 |
| `61m` | 30초 / 54초 | 2.5초 / 4.5초 | 기존 잠금 유지. 90% 규칙의 범위를 벗어나며 기존 최대가 공통 최소 기준 1분보다 짧음 |

**F-TNT-13 Redis 지자체 상태 갱신·복구**

- `tenant:status:{지자체 번호}`에 현재 `tenantId`, `operationStatus`, [판정값](#obj-flags) 7개를 담은 `flags`, `appliedNo`, `latestChangeNo`, `firstActivatedAt`, `endedAt`, `cleanupCompletedAt`을 JSON으로 쓴다. 시각이 없으면 키를 유지하고 null을 넣는다. 종료 예정 시각에 따른 자산 등록 제한은 API-TNT-29에서만 적용한다.
- 커밋 후 해당 번호를 다시 읽는다. 첫 시도부터 최대 3회까지 처리하며 재시도 간격은 250ms, 500ms다. 전체 대조에서 번호 목록을 읽지 못하면 목록을 다시 조회하고, 목록을 받은 뒤에는 실패한 지역만 원본에서 다시 읽는다. 계속 실패하면 기록한 뒤 다음 전체 대조로 넘긴다. 두 번호 중 하나라도 기존 값보다 작으면 쓰거나 만료를 연장하지 않는다. 전체 대조는 같은 번호의 잘못된 값도 원본으로 복구한다.
- 키가 없거나 손상돼 두 번호를 비교할 수 없으면 처음 읽은 값을 버리고 원본을 다시 읽는다. 재조회 중 다른 pod가 값을 채웠으면 두 번호를 비교한다. 계속 비교할 수 없으면 재조회 직전에 남긴 일회성 번호가 일치할 때만 번호를 지우고 초기화한다. 번호가 없거나 달라졌으면 해당 지역만 재시도한다. 일회성 번호는 지자체별 임시 키에 상태와 같은 만료 시간을 두고 저장한다. `001`의 임시 키는 `tenant:status:refresh:{tenant:status:001}`이다.
- 전체 대조 1분과 만료 180초(`moduta.tenant.status-ttl`)는 시험 기본값(안)이다. 두 번호와 나머지 값이 원본과 모두 일치하면 만료만 갱신한다. 값 비교와 쓰기 또는 만료 갱신을 한 번에 처리한다.
- 현재 전체 갱신 주기와 만료 시간을 비교해 기동을 막지 않는다. 변경이 없는 지자체를 12:00에 갱신하고 다른 쓰기가 없으면 12:03에 키가 만료된다. 다음 갱신이 1ms 전이면 만료를 연장할 수 있고, 만료 시각과 같으면 여유가 없으며 1ms 뒤면 그만큼 키가 비게 된다. 10분 뒤인 12:10에 복구하면 공백은 7분이다. 이때는 [API-TNT-29 지자체 최신 상태 확인](#api-tnt-29)으로 원본을 조회한다. 주기가 만료 시간보다 짧아도 처리·재시도나 회차 건너뛰기로 실제 갱신이 늦어질 수 있다.

### 1.2 헤더와 권한

**외부 API** · Gateway가 붙인 헤더만 믿는다(공통 규격 2.2, [Gateway API 명세서](../gateway/Gateway_API명세서.md) 1.2). 각 API의 요청 표에는 이 헤더를 다시 적지 않는다.

| 헤더 | 쓰는 곳 |
|---|---|
| `X-User-ID`, `X-User-Role` | 처리 주체와 역할. 역할 코드는 account의 `CENTRAL_MASTER`, `CENTRAL_GENERAL`, `TENANT_MASTER`, `TENANT_GENERAL` |
| `X-User-Tenant-ID` | 지자체 관리자의 소속 지자체. `/admin/tenant` 경로의 `{tenantId}`, 요청의 지자체와 다르면 403 `TNT_TENANT_SCOPE_DENIED` |
| `X-Request-ID` | 추적 번호. 다른 서비스를 부를 때 그대로 넘김 |
| `X-Tenant-ID` | 쓰지 않는다. tenant는 중앙 서비스이고 대상 지자체는 경로와 쿼리로 받는다 |

- Gateway는 역할과 경로만 본다. MASTER만 하는 작업(R-TNT-03)과 소속 지자체 여부는 tenant가 다시 확인한다.
- 공개 API(API-TNT-01)는 사용자 헤더 없이 온다.

**내부 API** · 공통 규격 3장을 따른다. 3장의 요청 표에는 아래 헤더를 다시 적지 않는다.

| 헤더 | 필수 | 내용 |
|---|---|---|
| `X-Internal-Service` | Y | 호출 서비스 이름(`rental`, `billing`처럼 이름만) |
| `X-Internal-Token` | Y | 내부 인증 |
| `X-Tenant-ID` | 지역 서비스만 Y | 호출한 지역의 지자체 번호. 경로·쿼리의 지자체와 다르면 403 `TNT_TENANT_SCOPE_DENIED` |
| `X-Request-ID` | Y | 추적 번호 |

- `infra`는 [API-TNT-33~35](#api-tnt-33)만 호출할 수 있고, 지자체 헤더를 보내면 거절한다.
- 허용하지 않은 서비스이거나 내부 인증에 실패하면 403 `TNT_CALLER_DENIED`다.
- tenant는 내부 API 안에서 다른 서비스를 부르지 않고 원본 DB만 읽는다. Redis도 읽지 않는다.

### 1.3 함께 쓰는 객체

여러 API가 같은 모양으로 돌려주는 값이다. 각 API의 응답 표는 이 절을 가리킨다.

<a id="obj-flags" name="obj-flags"></a>

**판정값 객체 `flags`**(R-TNT-01)

| 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|
| isSelectable | boolean | N | 선택 목록 노출 |
| isMapVisible | boolean | N | 지도 노출. 운영 종료는 활성화 이력이 있고 정리 완료 전일 때만 참 |
| isPurchaseAllowed | boolean | N | 이용권 구매 가능 |
| isRentalAllowed | boolean | N | 대여 시작 가능 |
| isPolicySaveAllowed | boolean | N | 정책 저장 가능 |
| isAccountManageAllowed | boolean | N | 계정 관리 가능 |
| isAssetRegistrationAllowed | boolean | N | 자산 등록 가능. API-TNT-29에서만 적용 시각이 지난 유효한 종료 예정을 반영한다 |

<a id="obj-reservation" name="obj-reservation"></a>

**예정 객체 `reservation`**(ERD `status_reservation`)

| 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|
| reservationNo | integer | N | 예약 번호. 그 예약을 등록하거나 교체한 상태 변경 번호 |
| targetStatus | string | N | 예정 상태. `PAUSED` 운영 중지, `ENDED` 운영 종료 |
| effectiveAt | string | N | 적용 시각 |
| flags | object | N | 예정 상태의 [판정값](#obj-flags) |

관리자 API에서는 아래 항목을 더한다.

| 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|
| status | string | N | `RESERVED` 예약 중, `REPLACED` 교체됨, `CANCELLED` 취소, `APPLIED` 적용 확정 |
| previousReservationNo | integer | Y | 교체 전 예약 번호 |
| reason | string | N | 예약 사유 |
| requestedBy | string | N | 요청한 계정 번호 |
| closedChangeNo | integer | Y | 취소·교체·적용한 상태 변경 번호. 예약 중이면 null |

<a id="obj-tenant" name="obj-tenant"></a>

**지자체 상세 객체**(F-TNT-08 지자체 목록·상세(관리자)의 상세)

| 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|
| tenantId | string | N | 지자체 번호 |
| tenantName | string | N | 지자체 이름 |
| officialCode | string | N | 공식 지자체 코드 |
| mapBounds | object | N | 지도 영역. `southLatitude`, `westLongitude`, `northLatitude`, `eastLongitude`(number) |
| registeredAt | string | N | 등록 시각 |
| registrationDocument | object | N | 등록 공문. `documentNo`, `receivedOn`(날짜) |
| version | integer | N | 기준 버전. 변경 요청의 `expectedVersion`으로 다시 보냄(R-TNT-06) |
| infoChangeNo | integer | N | 정보 변경 번호 |
| operationStatus | string | N | `REGISTERED` 등록 대기, `READY` 준비, `ACTIVE` 활성, `PAUSED` 운영 중지, `ENDED` 운영 종료 |
| statusReason | string | Y | 상태 사유. 운영 중지·종료일 때만 |
| statusActorRole | string | Y | 중지·종료를 요청한 역할. `CENTRAL_MASTER`, `TENANT_MASTER` |
| terminationType | string | Y | 종료 유형. `CANCEL_REGISTRATION` 등록 취소, `NORMAL` 일반 종료 |
| endedAt | string | Y | 실제 종료 시각 |
| cleanupCompletedAt | string | Y | 정리 완료 시각 |
| flags | object | N | 현재 상태의 [판정값](#obj-flags) |
| appliedNo | integer | N | 현재 적용 번호 |
| latestChangeNo | integer | N | 최신 변경 번호 |
| reservation | object | Y | 유효한 [예정](#obj-reservation)(관리자 항목 포함). 없으면 null |
| deploymentStatus | string | N | `WAITING` 결과 대기, `FAILED` 실패, `COMPLETED` 완료(안) |
| deploymentJobId | string | Y | 현재 배포 작업 번호 |
| deploymentCheckedAt | string | Y | 배포 결과 확인 시각 |
| deploymentFailureReason | string | Y | 배포 실패 사유 |
| masterIssuanceStatus | string | N | `NOT_ISSUED` 미발급, `UNKNOWN` 발급 결과 미확인, `ISSUED` 발급됨 |
| pendingRequest | object | Y | 대기 요청. `requestId`, `requestType`, `submittedAt`. 없으면 null |
| availableActions | string[] | N | 요청한 역할이 지금 할 수 있는 작업. `EDIT_INFO`, `ISSUE_MASTER`, `RECHECK_MASTER_ISSUANCE`, `PRECHECK`, `SUBMIT_REQUEST`, `CANCEL_REQUEST`, `ACCEPT_REQUEST`, `REJECT_REQUEST`, `SCHEDULE_PAUSE`, `REPLACE_PAUSE`, `CANCEL_PAUSE`, `SCHEDULE_END`, `REPLACE_END`, `CANCEL_END` |

지자체 MASTER의 고정 로그인 ID와 담당자 이름은 넣지 않는다. 관리자 웹이 지자체 번호로 Account F-ACC-12 관리자 계정 조회를 따로 부른다(F-TNT-08 기본 흐름 3).

<a id="obj-check" name="obj-check"></a>

**점검 결과 객체**(S1 점검의 출력)

| 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|
| isPassed | boolean | N | 적용 항목이 모두 `MET`이면 참 |
| requestType | string | N | `ACTIVATE` 최초 활성화, `RESUME` 재개 |
| checkedAt | string | N | 점검 시각 |
| isMigrationTarget | boolean | Y | 전환 대상 여부. 최초 활성화에서 integration이 답했을 때만. 재개와 확인 불가는 null |
| items | object[] | N | 항목별 결과. 재개는 5건, 최초 활성화는 6건 |
| items[].itemCode | string | N | `OPERATION_POLICY` 운영 정책, `PASS_PRODUCT` 이용권 상품, `STATION` 대여소, `BIKE` 자전거, `DRIVER` 배송기사, `MIGRATION_READY` 이관 준비 완료(12/21 `FINAL_SNAPSHOT`에서 바꿈) |
| items[].result | string | N | `MET` 충족, `NOT_MET` 미충족, `UNKNOWN` 확인 불가, `NOT_APPLICABLE` 적용 제외(이관 준비 완료 항목의 '대상 없음'만) |
| items[].measuredCount | integer | Y | 센 값. 상품 수, 비콘이 설치된 운영 대여소 수, 그중 대여 가능 대여소 수, 사용 중인 배송기사 수. 운영 정책은 있으면 1, 없으면 0. 이관 준비 완료 항목과 확인 불가는 null |
| items[].reasonCode | string | Y | 사유. `NO_ACTIVE_POLICY`, `IMPORT_MISSING`, `IMPORT_PENDING`, `IMPORT_UNKNOWN`, `PASS_COUNT_OUT_OF_RANGE`, `NO_BEACON_STATION`, `NO_RENTABLE_STATION`, `NO_ACTIVE_DRIVER`, `NO_RESPONSE`, `TARGET_UNKNOWN`. 이관 준비 완료 항목은 [API-ITG-08](../integration/Integration_API명세서.md#api-itg-08)의 `reason` 값 그대로(`ROSTER_ONLY`·`REGISTERING`(안) 포함). 충족이면 null. 다만 제출 수준만 충족한 경우에는 `MET`과 함께 `ROSTER_ONLY`를 담아 개시까지 남은 단계를 보여 준다(안) |
| items[].source | string | N | 묻는 곳. `policy`, `station`, `account`, `integration` |
| items[].nextAction | string | N | 다음 행동. `NONE`, `PREPARE_AND_RECHECK` 준비한 뒤 다시 점검, `CHECK_LINK_AND_RECHECK` 대상 번호와 연동 상태를 확인한 뒤 다시 점검 |

- 전환 지역 최초 활성화에서 `OPERATION_POLICY`는 현재 정책과 최신 이관 확정을 함께 본다. 시행 정책이 있어도 미수신·미확정은 `NOT_MET`과 `IMPORT_MISSING`·`IMPORT_PENDING`, `PREPARE_AND_RECHECK`로 안내한다. 이때 measuredCount는 정책 존재 수 1이다. 대상 불명이나 최신 근거 누락·모순은 `UNKNOWN`, `IMPORT_UNKNOWN`, `CHECK_LINK_AND_RECHECK`로 처리하며 무응답은 기존 `NO_RESPONSE`를 사용한다.
- `MIGRATION_READY`는 API-ITG-08 결과·사유만 쓴다. 이관 상태를 별도 항목으로 추가하지 않는다. 재개와 전환 대상 없음은 이관 상태를 사용하지 않는다.
- `MIGRATION_READY`의 요구 수준은 시점마다 다르다(F-TNT-03·04, D-TNT-54). 미리 점검(API-TNT-04)과 제출(API-TNT-05)은 제출 수준으로 `READY`, 또는 `CHECKING`이면서 `reason = ROSTER_ONLY`(계정 사전 등록을 마치고 종료 확정본을 기다림)이면 `MET`이다. 대기 요청 상세의 `currentCheck`(API-TNT-08·20)와 수락(API-TNT-21)은 개시 수준으로 `READY`만 `MET`이다. 그 밖의 `CHECKING`과 `HELD`는 `NOT_MET`·`PREPARE_AND_RECHECK`, `UNKNOWN`과 무응답은 `UNKNOWN`·`CHECK_LINK_AND_RECHECK`이다. 화면은 `reasonCode`로 integration이 준 남은 단계를 보여 준다.

<a id="obj-request" name="obj-request"></a>

**요청 객체**(F-TNT-09 활성화·재개 요청 목록·상세)

| 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|
| requestId | string | N | 요청 번호 |
| tenantId | string | N | 지자체 번호 |
| tenantName | string | N | 지자체 이름 |
| requestType | string | N | `ACTIVATE` 활성화, `RESUME` 재개 |
| status | string | N | `PENDING` 대기, `ACCEPTED` 수락, `REJECTED` 반려, `CANCELLED` 취소, `INVALID` 무효 |
| reason | string | N | 요청 사유 |
| submittedAt | string | N | 제출 시각 |
| handledAt | string | Y | 처리 시각 |

상세에서는 아래 항목을 더한다.

| 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|
| submittedBy | string | N | 요청자 계정 번호 |
| handledBy | string | Y | 처리자 계정 번호. 무효는 null |
| rejectReason | string | Y | 반려 사유 |
| acceptanceDocument | object | Y | 수락 공문. `documentNo`, `receivedOn` |
| submittedCheck | object | N | 제출 때 점검 결과. `isPolicyReady`(boolean), `passCount`, `returnStationCount`, `rentableStationCount`, `driverCount`(integer), `migrationCheck`(`PASS` 충족, `NOT_TARGET` 전환 대상 없음, `SKIPPED` 재개라 생략), `migrationReason`(string, null 가능) |
| submittedCheck.policySourceRevision | integer | Y | 제출 당시 원본 차수. migrationCheck=PASS일 때만 필수 |
| submittedCheck.importVersionId | string | Y | 제출 당시 정책 이관 확정 버전. PASS일 때만 필수 |
| acceptedCheck | object | Y | 수락 때만 저장한 재점검 근거. migrationCheck와 policySourceRevision, importVersionId는 제출과 같은 조건이며 제출 결과와 독립 |
| currentCheck | object | Y | 지금 기준 [점검 결과](#obj-check). 대기 요청일 때만. 요청 상태를 바꾸지 않는다 |

<a id="obj-reservation-result" name="obj-reservation-result"></a>

**예정 처리 응답**(API-TNT-09~11, 23~28)

| 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|
| tenantId | string | N | 지자체 번호 |
| operationStatus | string | N | 현재 상태. 예정 등록·교체·취소로 바뀌지 않는다 |
| version | integer | N | 새 기준 버전 |
| appliedNo | integer | N | 현재 적용 번호. 바뀌지 않는다 |
| latestChangeNo | integer | N | 최신 변경 번호. 이번 작업의 번호 |
| reservation | object | N | 이번 작업의 [예정](#obj-reservation)(관리자 항목 포함). 등록·교체는 새 예약(`RESERVED`), 취소는 취소한 예약(`CANCELLED`) |
| closedReservationNo | integer | Y | 교체로 대체했거나 취소한 예약 번호. 등록은 null |

**예정 처리에 함께 쓰는 오류**(F-TNT-05 운영 중지 예정 관리, F-TNT-06 운영 종료 예정 관리. 각 API의 오류 표에서 예외 번호를 다시 적는다)

| HTTP | 오류 코드 | 발생 조건 |
|---|---|---|
| 400 | TNT_INVALID_INPUT | 사유 누락, 시각 형식 오류, 예약 번호 형식 오류 |
| 400 | TNT_DOCUMENT_REQUIRED | 중앙 MASTER의 요청에 공문 문서번호·접수일이 없음 |
| 400 | TNT_CONFIRM_TEXT_MISMATCH | 확인 문구가 대상 지자체 번호와 다름(운영 종료만) |
| 403 | TNT_FORBIDDEN | 그 작업을 할 수 없는 역할 |
| 403 | TNT_TENANT_SCOPE_DENIED | 소속 지자체가 아님 |
| 404 | TNT_TENANT_NOT_FOUND | 대상 지자체가 없음(R-TNT-06) |
| 409 | TNT_STATUS_NOT_ALLOWED | 운영 중지는 활성이 아님, 운영 종료는 이미 운영 종료 |
| 409 | TNT_EFFECTIVE_AT_TOO_EARLY | 적용 시각이 접수 시각 + 최소 대기 시간보다 이른 경우. [가능한 첫 시각과 재요청 방법](#tnt-earliest-effective-at) |
| 409 | TNT_VERSION_CONFLICT | 기준 버전이 지금 버전과 다름 |
| 409 | TNT_RESERVATION_CONFLICT | 등록인데 유효한 예정이 이미 있음. 교체·취소인데 대상 예약 번호가 유효한 예정과 다르거나 종류가 다름 |
| 409 | TNT_RESERVATION_ALREADY_DUE | 대상 예정의 적용 시각이 이미 됨 |

## 2. 외부 API

응답 형식과 HTTP 상태는 공통 규격 6장을 따른다. 로그인하지 않았거나(401) 구역의 역할이 맞지 않는 요청(403)은 Gateway가 먼저 거절한다([Gateway API 명세서](../gateway/Gateway_API명세서.md) 1.1). 아래 오류 표는 tenant가 답하는 것만 적는다. 모든 변경은 같은 트랜잭션에서 작업 이력을 남긴다(R-TNT-05).

### 2.A 공개

<a id="api-tnt-01" name="api-tnt-01"></a>

### 2.1 API-TNT-01 선택용·지도용 목록

- GET `/tenant/tenants` · F-TNT-10 지자체 선택 목록·지도용 목록 · D-TNT-11·28·29·43·50(안)
- 로그인 없이 부른다. tenant가 원본 DB로 R-TNT-01을 적용해 이름순으로 준다. Redis를 읽지 않는다. 나누지 않고 전체를 준다.
- 선택용은 활성만, 지도용은 활성·운영 중지와 활성화 이력이 있고 정리 완료 전인 운영 종료를 담는다. 조건에 맞는 지자체가 없으면 빈 목록으로 성공한다.
- 철거한 지역의 표시 제거와 목록 다시 받기(E3, 제안)는 앱의 처리다. Gateway의 410 `GWY_TENANT_REMOVED`만 철거로 본다(D-GWY-14).

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| query | purpose | string | Y | 목록 용도 | `SELECT` 선택용, `MAP` 지도용 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data[].tenantId | string | N | 지자체 번호 |
| 200 | data[].tenantName | string | N | 지자체 이름 |
| 200 | data[].mapBounds | object | N | 지도 영역. `southLatitude`, `westLongitude`, `northLatitude`, `eastLongitude` |
| 200 | data[].isReturnOnly | boolean | N | 반납만 가능한 지역인지. 운영 중지와 운영 종료(정리 전)는 참. 선택용은 항상 거짓 |
| 200 | page.nextCursor | string | Y | 항상 null |
| 200 | page.size | integer | N | 돌려준 건수 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | TNT_INVALID_INPUT | `purpose` 누락 또는 허용하지 않은 값 | 공통 설계 6.3 |
| 503 | TNT_SOURCE_UNAVAILABLE | 원본 조회 실패. 일부 목록이나 빈 목록으로 대신하지 않음 | F-TNT-10 E1 |
| (앱 처리) | — | 철거 확인 뒤 목록 갱신 실패나 이전 응답의 지연 도착. 앱이 철거 번호를 계속 숨김 | F-TNT-10 E3(제안) |

```http
GET /tenant/tenants?purpose=MAP HTTP/1.1
```

```json
{
  "data": [
    {
      "tenantId": "001",
      "tenantName": "가람시",
      "mapBounds": {
        "southLatitude": 37.4133,
        "westLongitude": 126.7341,
        "northLatitude": 37.7151,
        "eastLongitude": 127.2693
      },
      "isReturnOnly": false
    }
  ],
  "page": { "nextCursor": null, "size": 1 }
}
```

### 2.B 지자체 관리자(`/admin/tenant`)

경로와 쿼리의 지자체는 `X-User-Tenant-ID`와 같아야 한다. 다르면 403 `TNT_TENANT_SCOPE_DENIED`다(NF-TNT-05).

<a id="api-tnt-02" name="api-tnt-02"></a>

### 2.2 API-TNT-02 소속 지자체 상세

- GET `/admin/tenant/tenants/{tenantId}` · F-TNT-08 지자체 목록·상세(관리자)
- 지자체 MASTER·GENERAL. 이 조회는 account를 부르지 않고 발급 상태를 바꾸지 않는다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | tenantId | string | Y | 지자체 번호 | 숫자 3자리, 소속 지자체 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data | object | N | [지자체 상세 객체](#obj-tenant) |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | TNT_INVALID_INPUT | 번호 형식 오류 | 공통 설계 6.3 |
| 403 | TNT_TENANT_SCOPE_DENIED | 다른 지자체의 상세를 보려 함 | F-TNT-08 E1 |
| 404 | TNT_TENANT_NOT_FOUND | 대상 지자체가 없음 | R-TNT-06 |

```http
GET /admin/tenant/tenants/001 HTTP/1.1
Authorization: Bearer <access-token>
```

```json
{
  "data": {
    "tenantId": "001",
    "tenantName": "가람시",
    "officialCode": "4100000000",
    "mapBounds": {
      "southLatitude": 37.4133,
      "westLongitude": 126.7341,
      "northLatitude": 37.7151,
      "eastLongitude": 127.2693
    },
    "registeredAt": "2026-12-01T10:00:00+09:00",
    "registrationDocument": { "documentNo": "행안부-2026-1201", "receivedOn": "2026-11-28" },
    "version": 7,
    "infoChangeNo": 1,
    "operationStatus": "ACTIVE",
    "statusReason": null,
    "statusActorRole": null,
    "terminationType": null,
    "endedAt": null,
    "cleanupCompletedAt": null,
    "flags": {
      "isSelectable": true,
      "isMapVisible": true,
      "isPurchaseAllowed": true,
      "isRentalAllowed": true,
      "isPolicySaveAllowed": true,
      "isAccountManageAllowed": true,
      "isAssetRegistrationAllowed": true
    },
    "appliedNo": 3,
    "latestChangeNo": 4,
    "reservation": {
      "reservationNo": 4,
      "targetStatus": "PAUSED",
      "effectiveAt": "2026-12-20T14:00:00+09:00",
      "flags": {
        "isSelectable": false,
        "isMapVisible": true,
        "isPurchaseAllowed": false,
        "isRentalAllowed": false,
        "isPolicySaveAllowed": true,
        "isAccountManageAllowed": true,
        "isAssetRegistrationAllowed": true
      },
      "status": "RESERVED",
      "previousReservationNo": null,
      "reason": "시설 점검",
      "requestedBy": "0193d4e7-1da0-7fa4-a501-f4c7b1632101",
      "closedChangeNo": null
    },
    "deploymentStatus": "COMPLETED",
    "deploymentJobId": "0193d4e7-1da0-7fa4-a501-f4c7b1632301",
    "deploymentCheckedAt": "2026-12-01T10:20:00+09:00",
    "deploymentFailureReason": null,
    "masterIssuanceStatus": "ISSUED",
    "pendingRequest": null,
    "availableActions": ["REPLACE_PAUSE", "CANCEL_PAUSE"]
  }
}
```

<a id="api-tnt-03" name="api-tnt-03"></a>

### 2.3 API-TNT-03 소속 지자체 작업 이력

- GET `/admin/tenant/tenants/{tenantId}/operation-histories` · F-TNT-08 지자체 목록·상세(관리자) · R-TNT-05
- 지자체 MASTER·GENERAL. 최신순이다. 임시 비밀번호 같은 자격 정보는 이력에 없다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | tenantId | string | Y | 지자체 번호 | 숫자 3자리, 소속 지자체 |
| query | cursor | string | N | 다음 쪽 커서 | 앞 응답의 `nextCursor` |
| query | size | integer | N | 쪽 크기 | 1~100, 기본 20 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data[].historyId | integer | N | 이력 순번 |
| 200 | data[].operationType | string | N | `REGISTER` 등록, `SUBMIT` 제출, `ACCEPT` 수락, `REJECT` 반려, `WITHDRAW` 취소, `INVALIDATE` 무효, `SCHEDULE` 예정, `REPLACE` 교체, `CANCEL` 예정 취소, `APPLY` 예정 확정, `EDIT` 수정, `CORRECT` 정정, `ISSUE` 발급 확인, `PREPARE` 준비, `CLEANUP` 정리, `JOB_REQUEST` 인프라 요청, `JOB_RESULT` 인프라 결과, `ACK` 사본 확인 |
| 200 | data[].actorRole | string | N | `CENTRAL_MASTER`, `TENANT_MASTER`, `SYSTEM`, `ROOT` |
| 200 | data[].actorId | string | Y | 처리한 계정 번호. 시스템은 null |
| 200 | data[].requestId | string | Y | 관련 요청 번호 |
| 200 | data[].reservationNo | integer | Y | 관련 예약 번호 |
| 200 | data[].jobId | string | Y | 관련 인프라 작업 번호 |
| 200 | data[].changeNo | integer | Y | 상태 변경 번호 |
| 200 | data[].infoChangeNo | integer | Y | 정보 변경 번호 |
| 200 | data[].reason | string | Y | 사유 |
| 200 | data[].documentNo | string | Y | 공문 문서번호 |
| 200 | data[].receivedOn | string | Y | 공문 접수일 |
| 200 | data[].beforeValue | object | Y | 작업 직전 상태 요약 |
| 200 | data[].afterValue | object | Y | 작업 결과 요약 |
| 200 | data[].changes | object[] | N | 기본 정보 변경 항목. `fieldCode`(`NAME`, `OFFICIAL_CODE`, `MAP_BOUNDS`), `oldValue`, `newValue`. 없으면 빈 배열 |
| 200 | data[].createdAt | string | N | 작업 시각 |
| 200 | page.nextCursor | string | Y | 다음 쪽이 없으면 null |
| 200 | page.size | integer | N | 돌려준 건수 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | TNT_INVALID_INPUT | 번호·커서·크기 형식 오류 | 공통 설계 6.3 |
| 403 | TNT_TENANT_SCOPE_DENIED | 다른 지자체의 이력을 보려 함 | F-TNT-08 E1 |
| 404 | TNT_TENANT_NOT_FOUND | 대상 지자체가 없음 | R-TNT-06 |

```http
GET /admin/tenant/tenants/001/operation-histories?size=20 HTTP/1.1
Authorization: Bearer <access-token>
```

```json
{
  "data": [
    {
      "historyId": 31,
      "operationType": "SCHEDULE",
      "actorRole": "TENANT_MASTER",
      "actorId": "0193d4e7-1da0-7fa4-a501-f4c7b1632101",
      "requestId": null,
      "reservationNo": 4,
      "jobId": null,
      "changeNo": 4,
      "infoChangeNo": null,
      "reason": "시설 점검",
      "documentNo": null,
      "receivedOn": null,
      "beforeValue": null,
      "afterValue": { "targetStatus": "PAUSED", "effectiveAt": "2026-12-20T14:00:00+09:00" },
      "changes": [],
      "createdAt": "2026-12-19T09:00:00+09:00"
    }
  ],
  "page": { "nextCursor": null, "size": 1 }
}
```

<a id="api-tnt-04" name="api-tnt-04"></a>

### 2.4 API-TNT-04 미리 점검

- POST `/admin/tenant/tenants/{tenantId}/readiness-checks` · F-TNT-03 활성화·재개 요청 A1 · S1 점검 · D-TNT-08·42
- 지자체 MASTER만. 준비 또는 운영 중지이고 대기 요청이 없을 때만 실행한다. 요청을 만들지 않고 지자체와 요청 상태를 바꾸지 않는다. 제출할 때는 S1을 다시 실행한다.
- 상대 서비스를 부르는 조회라 POST로 받는다. 항목마다 5초, 전체 6초 안에 답한다(NF-TNT-08). 최초 활성화의 이관 준비 결과는 참고용이고 제출 수준(계정 사전 등록 완료, D-TNT-54)으로 판정한다.
- 미통과는 오류가 아니다. 200의 `isPassed = false`와 항목별 결과로 답한다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | tenantId | string | Y | 지자체 번호 | 숫자 3자리, 소속 지자체 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data | object | N | [점검 결과 객체](#obj-check) |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 403 | TNT_FORBIDDEN | 지자체 MASTER가 아님 | R-TNT-03 |
| 403 | TNT_TENANT_SCOPE_DENIED | 소속 지자체가 아님 | R-TNT-03 |
| 404 | TNT_TENANT_NOT_FOUND | 대상 지자체가 없음 | R-TNT-06 |
| 409 | TNT_STATUS_NOT_ALLOWED | 준비·운영 중지가 아님 | F-TNT-03 E1, S1 E1 |
| 409 | TNT_PENDING_REQUEST_EXISTS | 대기 요청이 이미 있음 | F-TNT-03 E2 |

```http
POST /admin/tenant/tenants/001/readiness-checks HTTP/1.1
Authorization: Bearer <access-token>
```

```json
{
  "data": {
    "isPassed": false,
    "requestType": "ACTIVATE",
    "checkedAt": "2026-12-19T09:30:02+09:00",
    "isMigrationTarget": true,
    "items": [
      { "itemCode": "OPERATION_POLICY", "result": "NOT_MET", "measuredCount": 1, "reasonCode": "IMPORT_PENDING", "source": "policy", "nextAction": "PREPARE_AND_RECHECK" },
      { "itemCode": "PASS_PRODUCT", "result": "MET", "measuredCount": 3, "reasonCode": null, "source": "policy", "nextAction": "NONE" },
      { "itemCode": "STATION", "result": "MET", "measuredCount": 12, "reasonCode": null, "source": "station", "nextAction": "NONE" },
      { "itemCode": "BIKE", "result": "NOT_MET", "measuredCount": 0, "reasonCode": "NO_RENTABLE_STATION", "source": "station", "nextAction": "PREPARE_AND_RECHECK" },
      { "itemCode": "DRIVER", "result": "MET", "measuredCount": 2, "reasonCode": null, "source": "account", "nextAction": "NONE" },
      { "itemCode": "MIGRATION_READY", "result": "NOT_MET", "measuredCount": null, "reasonCode": "TOTAL_MISMATCH", "source": "integration", "nextAction": "PREPARE_AND_RECHECK" }
    ]
  }
}
```

<a id="api-tnt-05" name="api-tnt-05"></a>

### 2.5 API-TNT-05 요청 제출

- POST `/admin/tenant/tenants/{tenantId}/activation-requests` · F-TNT-03 활성화·재개 요청 · D-TNT-08·09·16·19·22·26·42
- 지자체 MASTER만. 종류는 지자체 상태로 정해진다(준비 → `ACTIVATE`, 운영 중지 → `RESUME`). 제출 직전에 S1을 새로 실행하고 미리 점검한 결과로 대신하지 않는다. 최초 활성화는 [API-ITG-08](../integration/Integration_API명세서.md#api-itg-08)을 직접 한 번 부르고, 전환 지역은 계정 사전 등록 완료(`READY`, 또는 `CHECKING`·`ROSTER_ONLY`)까지 요구한다(D-TNT-54). 종료 확정본이 아직 없어도 제출할 수 있다.
- 전환 지역은 API-POL-17의 최신 확정 근거가 없으면 제출할 수 없다. 통과 시 원본 차수와 확정 버전을 제출 점검에 함께 기록한다(D-TNT-53).
- 통과하면 대기 요청과 제출 때 점검 결과를 함께 저장하고 EV-TNT-04 `TNT_ACTIVATION_SUBMITTED`를 남긴다(201). 미통과면 요청을 만들지 않고 200의 `result = NOT_PASSED`로 답한다(E3. 반려와 다르다).
- `Idempotency-Key`가 같으면 처음 확정 결과(201)를 돌려준다. 미통과(200)는 확정 결과로 저장하지 않으므로 같은 키로 다시 보내면 다시 점검한다(공통 규격 3장 4번). 지자체마다 대기 요청은 한 건이다(`uq_activation_request_open`).

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | Idempotency-Key | string | Y | 요청 고유값 | 80자 이하 |
| path | tenantId | string | Y | 지자체 번호 | 숫자 3자리, 소속 지자체 |
| body | reason | string | Y | 요청 사유 | 공백만 입력 금지 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 201 · 200 | data.result | string | N | `SUBMITTED` 접수(201), `NOT_PASSED` 점검 미통과로 요청을 만들지 않음(200) |
| 201 · 200 | data.requestId | string | Y | 요청 번호. 미통과면 null |
| 201 · 200 | data.requestStatus | string | Y | `PENDING`. 미통과면 null |
| 201 · 200 | data.check | object | N | 제출 때 [점검 결과](#obj-check) |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 200 | (응답 값) `result = NOT_PASSED` | S1 미통과. 항목별 사유와 다음 행동을 `check.items`로 안내 | F-TNT-03 E3 |
| 400 | TNT_INVALID_INPUT | 사유 누락 | 공통 설계 6.3 |
| 403 | TNT_FORBIDDEN | 지자체 MASTER가 아님 | R-TNT-03 |
| 403 | TNT_TENANT_SCOPE_DENIED | 소속 지자체가 아님 | R-TNT-03 |
| 404 | TNT_TENANT_NOT_FOUND | 대상 지자체가 없음 | R-TNT-06 |
| 409 | TNT_STATUS_NOT_ALLOWED | 준비·운영 중지가 아님 | F-TNT-03 E1, S1 E1 |
| 409 | TNT_PENDING_REQUEST_EXISTS | 대기 요청이 이미 있음 | F-TNT-03 E2 |
| 409 | TNT_STATUS_CHANGED | 점검 뒤 접수할 때 지자체 상태가 바뀐 것을 확인함 | F-TNT-03 E5 |
| 409 | TNT_IDEMPOTENCY_KEY_CONFLICT | 같은 키로 다른 내용을 보냄 | 공통 규격 3장 |

```http
POST /admin/tenant/tenants/001/activation-requests HTTP/1.1
Authorization: Bearer <access-token>
Idempotency-Key: 0193d4e7-1da0-7fa4-a501-f4c7b1632401
Content-Type: application/json

{"reason":"대여소 12곳과 자전거 거치를 마쳐 운영을 시작합니다."}
```

```json
{
  "data": {
    "result": "SUBMITTED",
    "requestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632402",
    "requestStatus": "PENDING",
    "check": {
      "isPassed": true,
      "requestType": "ACTIVATE",
      "checkedAt": "2026-12-19T10:00:03+09:00",
      "isMigrationTarget": false,
      "items": [
        { "itemCode": "OPERATION_POLICY", "result": "MET", "measuredCount": 1, "reasonCode": null, "source": "policy", "nextAction": "NONE" },
        { "itemCode": "PASS_PRODUCT", "result": "MET", "measuredCount": 3, "reasonCode": null, "source": "policy", "nextAction": "NONE" },
        { "itemCode": "STATION", "result": "MET", "measuredCount": 12, "reasonCode": null, "source": "station", "nextAction": "NONE" },
        { "itemCode": "BIKE", "result": "MET", "measuredCount": 9, "reasonCode": null, "source": "station", "nextAction": "NONE" },
        { "itemCode": "DRIVER", "result": "MET", "measuredCount": 2, "reasonCode": null, "source": "account", "nextAction": "NONE" },
        { "itemCode": "MIGRATION_READY", "result": "NOT_APPLICABLE", "measuredCount": null, "reasonCode": "NO_LEGACY_SERVICE", "source": "integration", "nextAction": "NONE" }
      ]
    }
  }
}
```

<a id="api-tnt-06" name="api-tnt-06"></a>

### 2.6 API-TNT-06 요청 취소

- POST `/admin/tenant/activation-requests/{requestId}/cancellations` · F-TNT-03 활성화·재개 요청 A2
- 지자체 MASTER만. 대기 요청만 `CANCELLED`로 바꾼다(`status = 'PENDING'` 조건부 갱신). 지자체 상태는 그대로다. 알림을 요청하지 않는다.
- 응답을 받지 못해 다시 보내면 이미 취소된 요청이라 409가 온다. 화면은 API-TNT-08로 지금 상태를 확인한다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | requestId | string | Y | 요청 번호 | UUIDv7. 소속 지자체의 요청 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.requestId | string | N | 요청 번호 |
| 200 | data.requestStatus | string | N | `CANCELLED` |
| 200 | data.handledAt | string | N | 취소 시각 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 403 | TNT_FORBIDDEN | 지자체 MASTER가 아님 | R-TNT-03 |
| 403 | TNT_TENANT_SCOPE_DENIED | 다른 지자체의 요청 | F-TNT-09 E1 |
| 404 | TNT_REQUEST_NOT_FOUND | 대상 요청이 없음 | R-TNT-06 |
| 409 | TNT_REQUEST_ALREADY_HANDLED | 요청이 이미 처리됨(수락·반려·취소·무효) | F-TNT-03 E4 |

```http
POST /admin/tenant/activation-requests/0193d4e7-1da0-7fa4-a501-f4c7b1632402/cancellations HTTP/1.1
Authorization: Bearer <access-token>
```

```json
{
  "data": {
    "requestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632402",
    "requestStatus": "CANCELLED",
    "handledAt": "2026-12-19T10:30:00+09:00"
  }
}
```

<a id="api-tnt-07" name="api-tnt-07"></a>

### 2.7 API-TNT-07 소속 지자체 요청 목록

- GET `/admin/tenant/activation-requests` · F-TNT-09 활성화·재개 요청 목록·상세
- 지자체 MASTER·GENERAL. 소속 지자체의 요청만 준다. 대기 요청이 먼저, 그다음 제출 시각이 오래된 순이다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| query | status | string | N | 요청 상태 | `PENDING`, `ACCEPTED`, `REJECTED`, `CANCELLED`, `INVALID` |
| query | requestType | string | N | 종류 | `ACTIVATE`, `RESUME` |
| query | cursor | string | N | 다음 쪽 커서 | 앞 응답의 `nextCursor` |
| query | size | integer | N | 쪽 크기 | 1~100, 기본 20 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data[] | object[] | N | [요청 객체](#obj-request)의 목록 항목 |
| 200 | page.nextCursor | string | Y | 다음 쪽이 없으면 null |
| 200 | page.size | integer | N | 돌려준 건수 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | TNT_INVALID_INPUT | 조건·커서·크기 형식 오류 | 공통 설계 6.3 |

```http
GET /admin/tenant/activation-requests?status=PENDING HTTP/1.1
Authorization: Bearer <access-token>
```

```json
{
  "data": [
    {
      "requestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632402",
      "tenantId": "001",
      "tenantName": "가람시",
      "requestType": "ACTIVATE",
      "status": "PENDING",
      "reason": "대여소 12곳과 자전거 거치를 마쳐 운영을 시작합니다.",
      "submittedAt": "2026-12-19T10:00:03+09:00",
      "handledAt": null
    }
  ],
  "page": { "nextCursor": null, "size": 1 }
}
```

<a id="api-tnt-08" name="api-tnt-08"></a>

### 2.8 API-TNT-08 소속 지자체 요청 상세

- GET `/admin/tenant/activation-requests/{requestId}` · F-TNT-09 활성화·재개 요청 목록·상세 · S1 점검 · D-TNT-08·09·42
- 지자체 MASTER·GENERAL. 대기 요청이면 지금 S1을 실행한 결과(`currentCheck`)를 제출 때 결과와 함께 준다. 최초 활성화의 이관 준비 결과는 참고용으로 조회하고 개시 수준(이관 준비 완료)으로 보여 준다. 지금 결과는 요청 상태를 바꾸지 않는다.
- 지금 기준 점검에서 지자체가 준비·운영 중지가 아니면(S1 E1) `currentCheck`를 null로 둔다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | requestId | string | Y | 요청 번호 | UUIDv7 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data | object | N | [요청 객체](#obj-request)(상세 항목 포함) |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 403 | TNT_TENANT_SCOPE_DENIED | 다른 지자체의 요청을 보려 함 | F-TNT-09 E1 |
| 404 | TNT_REQUEST_NOT_FOUND | 대상 요청이 없음 | R-TNT-06 |

```http
GET /admin/tenant/activation-requests/0193d4e7-1da0-7fa4-a501-f4c7b1632402 HTTP/1.1
Authorization: Bearer <access-token>
```

```json
{
  "data": {
    "requestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632402",
    "tenantId": "001",
    "tenantName": "가람시",
    "requestType": "RESUME",
    "status": "REJECTED",
    "reason": "시설 점검을 마쳤습니다.",
    "submittedAt": "2026-12-19T10:00:03+09:00",
    "handledAt": "2026-12-19T11:00:00+09:00",
    "submittedBy": "0193d4e7-1da0-7fa4-a501-f4c7b1632101",
    "handledBy": "0193d4e7-1da0-7fa4-a501-f4c7b1632102",
    "rejectReason": "점검 결과 보고서 접수 뒤 다시 요청 바랍니다.",
    "acceptanceDocument": null,
    "submittedCheck": {
      "isPolicyReady": true,
      "passCount": 3,
      "returnStationCount": 12,
      "rentableStationCount": 9,
      "driverCount": 2,
      "migrationCheck": "SKIPPED",
      "policySourceRevision": null,
      "importVersionId": null,
      "migrationReason": null
    },
    "acceptedCheck": null,
    "currentCheck": null
  }
}
```

<a id="api-tnt-09" name="api-tnt-09"></a>

### 2.9 API-TNT-09 운영 중지 예정 등록(지자체 MASTER)

- POST `/admin/tenant/tenants/{tenantId}/pause-reservations` · F-TNT-05 운영 중지 예정 관리 · R-TNT-08 · D-TNT-11·16·20·31·45·46
- 소속 지자체 MASTER만. 활성 지자체에만 등록한다. 지자체 MASTER는 사유만 넣고 공문은 넣지 않는다(D-TNT-31).
- `effectiveAt`을 생략하거나 null로 보내면 '즉시'이고 서버 접수 시각 + 30초(안)가 적용 시각이다. 시각을 지정해도 접수부터 최소 30초(안)를 둔다.
- 새 예약과 작업 이력을 저장하고 EV-TNT-02 `SCHEDULE`을 남긴다. 현재 상태와 현재 적용 번호는 바꾸지 않는다. 적용은 F-TNT-19 운영 중지·종료 예정 적용이 한다(P1).
- 같은 요청을 다시 보내면 기준 버전이 이미 올라 409 `TNT_VERSION_CONFLICT`다. 화면은 API-TNT-02로 최신 결과를 확인한다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | tenantId | string | Y | 지자체 번호 | 숫자 3자리, 소속 지자체 |
| body | expectedVersion | integer | Y | 기준 버전 | API-TNT-02의 `version` |
| body | reason | string | Y | 사유 | 공백만 입력 금지 |
| body | effectiveAt | string | N | 적용 시각. [즉시는 생략 또는 null](#tnt-earliest-effective-at) | 접수 시각 + 30초(안) 이상 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 201 | data | object | N | [예정 처리 응답](#obj-reservation-result). `reservation.status = RESERVED` |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | TNT_INVALID_INPUT | 사유 누락, 시각 형식 오류 | 공통 설계 6.3 |
| 403 | TNT_FORBIDDEN | 지자체 MASTER가 아님 | R-TNT-03 |
| 403 | TNT_TENANT_SCOPE_DENIED | 소속 지자체가 아님 | R-TNT-03 |
| 404 | TNT_TENANT_NOT_FOUND | 대상 지자체가 없음 | R-TNT-06 |
| 409 | TNT_STATUS_NOT_ALLOWED | 활성이 아님 | F-TNT-05 E1 |
| 409 | TNT_EFFECTIVE_AT_TOO_EARLY | 최소 대기 미달. 가능한 첫 시각 안내 | F-TNT-05 E2 |
| 409 | TNT_VERSION_CONFLICT | 기준 버전 충돌 | F-TNT-05 E3 |
| 409 | TNT_RESERVATION_CONFLICT | 유효한 예정이 이미 있음(중지·종료 모두) | F-TNT-05 E3 |

```http
POST /admin/tenant/tenants/001/pause-reservations HTTP/1.1
Authorization: Bearer <access-token>
Content-Type: application/json

{"expectedVersion":6,"reason":"시설 점검","effectiveAt":"2026-12-20T14:00:00+09:00"}
```

```json
{
  "data": {
    "tenantId": "001",
    "operationStatus": "ACTIVE",
    "version": 7,
    "appliedNo": 3,
    "latestChangeNo": 4,
    "reservation": {
      "reservationNo": 4,
      "targetStatus": "PAUSED",
      "effectiveAt": "2026-12-20T14:00:00+09:00",
      "flags": {
        "isSelectable": false,
        "isMapVisible": true,
        "isPurchaseAllowed": false,
        "isRentalAllowed": false,
        "isPolicySaveAllowed": true,
        "isAccountManageAllowed": true,
        "isAssetRegistrationAllowed": true
      },
      "status": "RESERVED",
      "previousReservationNo": null,
      "reason": "시설 점검",
      "requestedBy": "0193d4e7-1da0-7fa4-a501-f4c7b1632101",
      "closedChangeNo": null
    },
    "closedReservationNo": null
  }
}
```

<a id="api-tnt-10" name="api-tnt-10"></a>

### 2.10 API-TNT-10 운영 중지 예정 교체(지자체 MASTER)

- POST `/admin/tenant/tenants/{tenantId}/pause-reservations/{reservationNo}/replacements` · F-TNT-05 운영 중지 예정 관리 A1 · R-TNT-08
- 소속 지자체 MASTER만. 유효한 중지 예정의 시각을 바꾼다. 기존 적용 시각 전에 저장을 마친 교체만 인정한다. 기존 예약을 `REPLACED`로 닫고 새 예약을 만들어 EV-TNT-02 `REPLACE` 한 건을 남긴다. 기존 시각에는 실행하지 않는다.
- [운영 협의안] 지자체 MASTER는 소속 지역의 지자체 MASTER가 등록한 예정만 처리한다. 중앙이 등록한 중지 예정은 중앙에서만 변경한다(R-TNT-08).

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | tenantId | string | Y | 지자체 번호 | 숫자 3자리, 소속 지자체 |
| path | reservationNo | integer | Y | 대체할 예약 번호 | 유효한 중지 예정의 번호 |
| body | expectedVersion | integer | Y | 기준 버전 | API-TNT-02의 `version` |
| body | reason | string | Y | 사유 | 공백만 입력 금지 |
| body | effectiveAt | string | N | 새 적용 시각. [즉시는 생략 또는 null](#tnt-earliest-effective-at) | 접수 시각 + 30초(안) 이상 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 201 | data | object | N | [예정 처리 응답](#obj-reservation-result). `reservation`은 새 예약, `closedReservationNo`는 대체한 번호 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | TNT_INVALID_INPUT | 사유 누락, 시각·번호 형식 오류 | 공통 설계 6.3 |
| 403 | TNT_FORBIDDEN | 지자체 MASTER가 아니거나 중앙이 등록한 예정(운영 협의안) | R-TNT-03 |
| 403 | TNT_TENANT_SCOPE_DENIED | 소속 지자체가 아님 | R-TNT-03 |
| 404 | TNT_TENANT_NOT_FOUND | 대상 지자체가 없음 | R-TNT-06 |
| 409 | TNT_STATUS_NOT_ALLOWED | 활성이 아님 | F-TNT-05 E1 |
| 409 | TNT_EFFECTIVE_AT_TOO_EARLY | 최소 대기 미달. 기존 예약은 유지 | F-TNT-05 E2 |
| 409 | TNT_VERSION_CONFLICT | 기준 버전 충돌 | F-TNT-05 E3 |
| 409 | TNT_RESERVATION_CONFLICT | 대상 예약 번호가 유효한 중지 예정이 아님 | F-TNT-05 E3 |
| 409 | TNT_RESERVATION_ALREADY_DUE | 기존 적용 시각이 이미 됨 | F-TNT-05 E3 |

```http
POST /admin/tenant/tenants/001/pause-reservations/4/replacements HTTP/1.1
Authorization: Bearer <access-token>
Content-Type: application/json

{"expectedVersion":7,"reason":"점검 일정 변경","effectiveAt":"2026-12-20T15:00:00+09:00"}
```

```json
{
  "data": {
    "tenantId": "001",
    "operationStatus": "ACTIVE",
    "version": 8,
    "appliedNo": 3,
    "latestChangeNo": 5,
    "reservation": {
      "reservationNo": 5,
      "targetStatus": "PAUSED",
      "effectiveAt": "2026-12-20T15:00:00+09:00",
      "flags": {
        "isSelectable": false,
        "isMapVisible": true,
        "isPurchaseAllowed": false,
        "isRentalAllowed": false,
        "isPolicySaveAllowed": true,
        "isAccountManageAllowed": true,
        "isAssetRegistrationAllowed": true
      },
      "status": "RESERVED",
      "previousReservationNo": 4,
      "reason": "점검 일정 변경",
      "requestedBy": "0193d4e7-1da0-7fa4-a501-f4c7b1632101",
      "closedChangeNo": null
    },
    "closedReservationNo": 4
  }
}
```

<a id="api-tnt-11" name="api-tnt-11"></a>

### 2.11 API-TNT-11 운영 중지 예정 취소(지자체 MASTER)

- POST `/admin/tenant/tenants/{tenantId}/pause-reservations/{reservationNo}/cancellations` · F-TNT-05 운영 중지 예정 관리 A2 · R-TNT-08
- 소속 지자체 MASTER만. 그 예약만 `CANCELLED`로 닫고 더 큰 상태 변경 번호로 EV-TNT-02 `CANCEL`을 남긴다. 현재 상태는 그대로다. 기존 적용 시각 전에 저장을 마친 취소만 인정한다.
- [운영 협의안] 중앙 MASTER가 등록한 중지 예정은 소속 지자체에서도 취소하지 못한다(R-TNT-08).

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | tenantId | string | Y | 지자체 번호 | 숫자 3자리, 소속 지자체 |
| path | reservationNo | integer | Y | 취소할 예약 번호 | 유효한 중지 예정의 번호 |
| body | expectedVersion | integer | Y | 기준 버전 | API-TNT-02의 `version` |
| body | reason | string | Y | 사유 | 공백만 입력 금지 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data | object | N | [예정 처리 응답](#obj-reservation-result). `reservation.status = CANCELLED`, `closedReservationNo`는 취소한 번호 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | TNT_INVALID_INPUT | 사유 누락, 번호 형식 오류 | 공통 설계 6.3 |
| 403 | TNT_FORBIDDEN | 지자체 MASTER가 아니거나 중앙이 등록한 예정(운영 협의안) | R-TNT-03 |
| 403 | TNT_TENANT_SCOPE_DENIED | 소속 지자체가 아님 | R-TNT-03 |
| 404 | TNT_TENANT_NOT_FOUND | 대상 지자체가 없음 | R-TNT-06 |
| 409 | TNT_STATUS_NOT_ALLOWED | 활성이 아님 | F-TNT-05 E1 |
| 409 | TNT_VERSION_CONFLICT | 기준 버전 충돌 | F-TNT-05 E3 |
| 409 | TNT_RESERVATION_CONFLICT | 대상 예약 번호가 유효한 중지 예정이 아님 | F-TNT-05 E3 |
| 409 | TNT_RESERVATION_ALREADY_DUE | 적용 시각이 이미 됨 | F-TNT-05 E3 |

```http
POST /admin/tenant/tenants/001/pause-reservations/5/cancellations HTTP/1.1
Authorization: Bearer <access-token>
Content-Type: application/json

{"expectedVersion":8,"reason":"점검 취소"}
```

```json
{
  "data": {
    "tenantId": "001",
    "operationStatus": "ACTIVE",
    "version": 9,
    "appliedNo": 3,
    "latestChangeNo": 6,
    "reservation": {
      "reservationNo": 5,
      "targetStatus": "PAUSED",
      "effectiveAt": "2026-12-20T15:00:00+09:00",
      "flags": {
        "isSelectable": false,
        "isMapVisible": true,
        "isPurchaseAllowed": false,
        "isRentalAllowed": false,
        "isPolicySaveAllowed": true,
        "isAccountManageAllowed": true,
        "isAssetRegistrationAllowed": true
      },
      "status": "CANCELLED",
      "previousReservationNo": 4,
      "reason": "점검 일정 변경",
      "requestedBy": "0193d4e7-1da0-7fa4-a501-f4c7b1632101",
      "closedChangeNo": 6
    },
    "closedReservationNo": 5
  }
}
```

### 2.C 중앙 관리자(`/central/tenant`)

조회는 중앙 MASTER·GENERAL, 변경은 중앙 MASTER만 한다(R-TNT-03). 대상 지자체는 경로와 쿼리로 받는다.

<a id="api-tnt-12" name="api-tnt-12"></a>

### 2.12 API-TNT-12 중복 기록 대조

- POST `/central/tenant/duplicate-checks` · F-TNT-01 지자체 등록 2단계·A1, F-TNT-07 지자체 정보 수정 A2 · R-TNT-07 · D-TNT-18
- 중앙 MASTER만. 입력한 이름과 공식 지자체 코드를 다른 기록과 대조해 겹치는 기록을 모두 돌려준다. 저장하지 않는다. 조건이 본문에 있는 조회라 POST로 받는다.
- 정리 완료 전인 기록과 하나라도 같으면 `BLOCKED`(등록·수정 불가), 정리 완료 기록에만 같으면 `PAST_RECORD_ONLY`(공문과 대조한 뒤 저장 가능), 없으면 `NONE`이다. 정리 완료 기록과도 겹칠 때는 `BLOCKED`가 먼저다.
- 등록(API-TNT-13)과 수정(API-TNT-17)은 저장 직전에 같은 검사를 다시 한다. 이 응답이 저장을 보장하지 않는다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| body | tenantName | string | 조건부 | 대조할 이름 | 이름과 코드 중 하나 이상 |
| body | officialCode | string | 조건부 | 대조할 공식 지자체 코드 | 숫자 10자리(원천 코드표 확인 전 제안) |
| body | excludeTenantId | string | N | 대조에서 뺄 지자체 번호. 정보 수정일 때 자기 번호 | 숫자 3자리 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.result | string | N | `NONE` 일치 없음, `BLOCKED` 정리 완료 전 기록과 겹침, `PAST_RECORD_ONLY` 정리 완료 기록만 겹침 |
| 200 | data.matches[].tenantId | string | N | 겹친 기록의 지자체 번호 |
| 200 | data.matches[].tenantName | string | N | 그 기록의 이름 |
| 200 | data.matches[].officialCode | string | N | 그 기록의 공식 지자체 코드 |
| 200 | data.matches[].operationStatus | string | N | 그 기록의 지자체 상태 |
| 200 | data.matches[].isNameMatched | boolean | N | 이름이 같은지 |
| 200 | data.matches[].isCodeMatched | boolean | N | 공식 지자체 코드가 같은지 |
| 200 | data.matches[].cleanupCompletedAt | string | Y | 정리 완료 시각. null이면 정리 완료 전(종료 뒤 정리 중 포함) |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 200 | (응답 값) `result = BLOCKED` | 정리 완료 전인 다른 지자체와 하나라도 일치 | F-TNT-01 E1, F-TNT-07 E2 |
| 400 | TNT_INVALID_INPUT | 이름과 코드가 모두 없음, 형식 오류 | 공통 설계 6.3 |
| 403 | TNT_FORBIDDEN | 중앙 MASTER가 아님 | R-TNT-03 |

```http
POST /central/tenant/duplicate-checks HTTP/1.1
Authorization: Bearer <access-token>
Content-Type: application/json

{"tenantName":"가람시","officialCode":"4100000000"}
```

```json
{
  "data": {
    "result": "PAST_RECORD_ONLY",
    "matches": [
      {
        "tenantId": "001",
        "tenantName": "가람시",
        "officialCode": "4100000000",
        "operationStatus": "ENDED",
        "isNameMatched": true,
        "isCodeMatched": true,
        "cleanupCompletedAt": "2026-12-10T02:00:11+09:00"
      }
    ]
  }
}
```

<a id="api-tnt-13" name="api-tnt-13"></a>

### 2.13 API-TNT-13 지자체 등록

- POST `/central/tenant/tenants` · F-TNT-01 지자체 등록 · R-TNT-04·07 · D-TNT-02·03·18·33·34
- 중앙 MASTER만. 저장 직전에 중복을 다시 검사하고 다음 번호를 부여한다(`tenant_counter` 행 잠금). 지자체, 등록 공문, 작업 이력, 적용 이력(등록, 적용 번호 1), 배포 작업, EV-TNT-01을 한 트랜잭션에 저장한다. 그 뒤 Redis에 초기 상태를 반영하고(F-TNT-13 Redis 지자체 상태 갱신·복구) [EV-TNT-06](#ev-tnt-06)으로 인프라에 배포를 요청한다. 요청은 배포 작업과 같은 트랜잭션에서 아웃박스에 넣는다.
- 정리 완료 기록만 겹치면 화면이 API-TNT-12의 비교표를 공문과 대조한 뒤 겹친 번호를 `confirmedPastTenantIds`에 모두 담아 보낸다(A1). 담지 않았거나 저장 직전에 비교 대상이 달라졌으면 409 `TNT_PAST_RECORD_CONFIRM_REQUIRED`다.
- 배포 요청이 실패했거나 전달 여부를 모르면(E2) 등록은 유지하고 201의 `isDeploymentRequested = false`로 답한다. 발급은 보류된다.
- 899번을 발급해 남은 번호가 100개가 되면 EV-COM-01 `TNT_NUMBER_SHORTAGE`를 한 번 남기고 등록은 계속한다(P2, 안).
- `Idempotency-Key`가 같으면 처음 결과를 돌려주고 번호를 다시 부여하지 않는다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | Idempotency-Key | string | Y | 요청 고유값 | 80자 이하 |
| body | tenantName | string | Y | 지자체 이름 | 공백만 입력 금지 |
| body | officialCode | string | Y | 공식 지자체 코드 | 숫자 10자리(원천 코드표 확인 전 제안). 앞자리 0 유지 |
| body | mapBounds | object | Y | 지도 영역 | `southLatitude` < `northLatitude`, `westLongitude` < `eastLongitude`. 위도 −90~90, 경도 −180~180 |
| body | documentNo | string | Y | 참여 공문 문서번호 | 공백만 입력 금지 |
| body | receivedOn | string | Y | 공문 접수일 | 날짜(`2026-11-28`) |
| body | confirmedPastTenantIds | string[] | N | 공문과 대조해 확인한 정리 완료 기록의 번호 | 저장 직전 검사에서 겹친 정리 완료 기록과 같아야 함 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 201 | data.tenantId | string | N | 새 지자체 번호 |
| 201 | data.operationStatus | string | N | `REGISTERED` |
| 201 | data.deploymentStatus | string | N | `WAITING` |
| 201 | data.deploymentJobId | string | N | 배포 작업 번호 |
| 201 | data.isDeploymentRequested | boolean | N | 인프라에 배포 요청을 전달했는지. 거짓이면 전달 실패 또는 불명(안) |
| 201 | data.masterIssuanceStatus | string | N | `NOT_ISSUED` |
| 201 | data.version | integer | N | 기준 버전 |
| 201 | data.appliedNo | integer | N | 1 |
| 201 | data.latestChangeNo | integer | N | 1 |
| 201 | data.infoChangeNo | integer | N | 1 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 201 | (응답 값) `isDeploymentRequested = false` | 배포 요청 실패 또는 전달 여부 불명. 등록 유지, 발급 보류 | F-TNT-01 E2 |
| 400 | TNT_INVALID_INPUT | 필수 항목 누락, 좌표·날짜 형식 오류 | 공통 설계 6.3 |
| 403 | TNT_FORBIDDEN | 중앙 MASTER가 아님 | R-TNT-03 |
| 409 | TNT_DUPLICATE_TENANT | 정리 완료 전인 다른 지자체와 이름 또는 공식 지자체 코드가 같음. 종료 뒤 정리 중이면 정리 완료가 필요 | F-TNT-01 E1 |
| 409 | TNT_PAST_RECORD_CONFIRM_REQUIRED | 정리 완료 기록만 겹치는데 확인한 번호가 없거나 저장 직전의 비교 대상과 다름 | F-TNT-01 A1 |
| 409 | TNT_NUMBER_EXHAUSTED | 999번까지 발급함 | F-TNT-01 E3 |
| 409 | TNT_IDEMPOTENCY_KEY_CONFLICT | 같은 키로 다른 내용을 보냄 | 공통 규격 3장 |

```http
POST /central/tenant/tenants HTTP/1.1
Authorization: Bearer <access-token>
Idempotency-Key: 0193d4e7-1da0-7fa4-a501-f4c7b1632501
Content-Type: application/json

{"tenantName":"가람시","officialCode":"4100000000","mapBounds":{"southLatitude":37.4133,"westLongitude":126.7341,"northLatitude":37.7151,"eastLongitude":127.2693},"documentNo":"행안부-2026-1201","receivedOn":"2026-11-28","confirmedPastTenantIds":["001"]}
```

```json
{
  "data": {
    "tenantId": "015",
    "operationStatus": "REGISTERED",
    "deploymentStatus": "WAITING",
    "deploymentJobId": "0193d4e7-1da0-7fa4-a501-f4c7b1632502",
    "isDeploymentRequested": true,
    "masterIssuanceStatus": "NOT_ISSUED",
    "version": 1,
    "appliedNo": 1,
    "latestChangeNo": 1,
    "infoChangeNo": 1
  }
}
```

<a id="api-tnt-14" name="api-tnt-14"></a>

### 2.14 API-TNT-14 지자체 목록

- GET `/central/tenant/tenants` · F-TNT-08 지자체 목록·상세(관리자)
- 중앙 MASTER·GENERAL. 지자체 번호순이다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| query | operationStatus | string | N | 지자체 상태 | `REGISTERED`, `READY`, `ACTIVE`, `PAUSED`, `ENDED` |
| query | hasPendingRequest | boolean | N | 대기 요청이 있는 것만(참) 또는 없는 것만(거짓) | |
| query | keyword | string | N | 이름·지자체 번호·공식 지자체 코드 검색 | 1~50자 |
| query | cursor | string | N | 다음 쪽 커서 | 앞 응답의 `nextCursor` |
| query | size | integer | N | 쪽 크기 | 1~100, 기본 20 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data[].tenantId | string | N | 지자체 번호 |
| 200 | data[].officialCode | string | N | 공식 지자체 코드 |
| 200 | data[].tenantName | string | N | 이름 |
| 200 | data[].registeredAt | string | N | 등록 시각 |
| 200 | data[].operationStatus | string | N | 지자체 상태 |
| 200 | data[].deploymentStatus | string | N | 배포 상태 |
| 200 | data[].masterIssuanceStatus | string | N | 발급 상태 |
| 200 | data[].hasPendingRequest | boolean | N | 대기 요청이 있는지 |
| 200 | data[].isCleanupCompleted | boolean | N | 정리 완료 여부 |
| 200 | page.nextCursor | string | Y | 다음 쪽이 없으면 null |
| 200 | page.size | integer | N | 돌려준 건수 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | TNT_INVALID_INPUT | 조건·커서·크기 형식 오류 | 공통 설계 6.3 |

```http
GET /central/tenant/tenants?operationStatus=REGISTERED&size=20 HTTP/1.1
Authorization: Bearer <access-token>
```

```json
{
  "data": [
    {
      "tenantId": "015",
      "officialCode": "4100000000",
      "tenantName": "가람시",
      "registeredAt": "2026-12-19T09:00:00+09:00",
      "operationStatus": "REGISTERED",
      "deploymentStatus": "COMPLETED",
      "masterIssuanceStatus": "NOT_ISSUED",
      "hasPendingRequest": false,
      "isCleanupCompleted": false
    }
  ],
  "page": { "nextCursor": null, "size": 1 }
}
```

<a id="api-tnt-15" name="api-tnt-15"></a>

### 2.15 API-TNT-15 지자체 상세

- GET `/central/tenant/tenants/{tenantId}` · F-TNT-08 지자체 목록·상세(관리자)
- 중앙 MASTER·GENERAL. 응답은 API-TNT-02와 같은 [지자체 상세 객체](#obj-tenant)다. `availableActions`만 요청한 역할에 맞게 달라진다. 중앙 GENERAL에게는 빈 배열이다.
- account를 부르지 않고 발급 상태를 바꾸지 않는다. 발급 결과 미확인의 복구는 API-TNT-18이나 F-TNT-11 준비 전환이 한다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | tenantId | string | Y | 지자체 번호 | 숫자 3자리 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data | object | N | [지자체 상세 객체](#obj-tenant) |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | TNT_INVALID_INPUT | 번호 형식 오류 | 공통 설계 6.3 |
| 404 | TNT_TENANT_NOT_FOUND | 대상 지자체가 없음 | R-TNT-06 |

```http
GET /central/tenant/tenants/015 HTTP/1.1
Authorization: Bearer <access-token>
```

```json
{
  "data": {
    "tenantId": "015",
    "tenantName": "가람시",
    "officialCode": "4100000000",
    "mapBounds": {
      "southLatitude": 37.4133,
      "westLongitude": 126.7341,
      "northLatitude": 37.7151,
      "eastLongitude": 127.2693
    },
    "registeredAt": "2026-12-19T09:00:00+09:00",
    "registrationDocument": { "documentNo": "행안부-2026-1201", "receivedOn": "2026-11-28" },
    "version": 2,
    "infoChangeNo": 1,
    "operationStatus": "REGISTERED",
    "statusReason": null,
    "statusActorRole": null,
    "terminationType": null,
    "endedAt": null,
    "cleanupCompletedAt": null,
    "flags": {
      "isSelectable": false,
      "isMapVisible": false,
      "isPurchaseAllowed": false,
      "isRentalAllowed": false,
      "isPolicySaveAllowed": false,
      "isAccountManageAllowed": false,
      "isAssetRegistrationAllowed": false
    },
    "appliedNo": 1,
    "latestChangeNo": 1,
    "reservation": null,
    "deploymentStatus": "COMPLETED",
    "deploymentJobId": "0193d4e7-1da0-7fa4-a501-f4c7b1632502",
    "deploymentCheckedAt": "2026-12-19T09:20:00+09:00",
    "deploymentFailureReason": null,
    "masterIssuanceStatus": "NOT_ISSUED",
    "pendingRequest": null,
    "availableActions": ["EDIT_INFO", "ISSUE_MASTER", "SCHEDULE_END"]
  }
}
```

<a id="api-tnt-16" name="api-tnt-16"></a>

### 2.16 API-TNT-16 지자체 작업 이력

- GET `/central/tenant/tenants/{tenantId}/operation-histories` · F-TNT-08 지자체 목록·상세(관리자) · R-TNT-05
- 중앙 MASTER·GENERAL. 요청과 응답은 API-TNT-03과 같고 대상 지자체에 제한이 없다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | tenantId | string | Y | 지자체 번호 | 숫자 3자리 |
| query | cursor | string | N | 다음 쪽 커서 | 앞 응답의 `nextCursor` |
| query | size | integer | N | 쪽 크기 | 1~100, 기본 20 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data[] | object[] | N | [API-TNT-03](#api-tnt-03)의 `data[]`와 같은 항목 |
| 200 | page.nextCursor | string | Y | 다음 쪽이 없으면 null |
| 200 | page.size | integer | N | 돌려준 건수 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | TNT_INVALID_INPUT | 번호·커서·크기 형식 오류 | 공통 설계 6.3 |
| 404 | TNT_TENANT_NOT_FOUND | 대상 지자체가 없음 | R-TNT-06 |

```http
GET /central/tenant/tenants/015/operation-histories HTTP/1.1
Authorization: Bearer <access-token>
```

```json
{
  "data": [
    {
      "historyId": 40,
      "operationType": "REGISTER",
      "actorRole": "CENTRAL_MASTER",
      "actorId": "0193d4e7-1da0-7fa4-a501-f4c7b1632102",
      "requestId": null,
      "reservationNo": null,
      "jobId": null,
      "changeNo": 1,
      "infoChangeNo": 1,
      "reason": null,
      "documentNo": "행안부-2026-1201",
      "receivedOn": "2026-11-28",
      "beforeValue": null,
      "afterValue": null,
      "changes": [],
      "createdAt": "2026-12-19T09:00:00+09:00"
    }
  ],
  "page": { "nextCursor": null, "size": 1 }
}
```

<a id="api-tnt-17" name="api-tnt-17"></a>

### 2.17 API-TNT-17 지자체 정보 수정

- PATCH `/central/tenant/tenants/{tenantId}` · F-TNT-07 지자체 정보 수정 · R-TNT-06·07 · D-TNT-02·18·48(안)
- 중앙 MASTER만. 이름, 공식 지자체 코드, 지도 영역 가운데 보낸 항목만 고친다. 지자체 번호는 바꾸지 않는다. 운영 종료 지자체는 고치지 못한다.
- 실제로 달라진 항목이 있으면 변경 내용과 작업 이력(`EDIT`)을 저장하고 기준 버전과 정보 변경 번호를 1씩 올려 EV-TNT-03을 남긴다. 지도 영역은 다음 API-TNT-01 조회부터 반영된다.
- 보낸 값이 지금 값과 모두 같으면 아무것도 바꾸지 않고 200의 `isChanged = false`로 답한다(A1). 이벤트를 내지 않는다.
- 새 이름이나 코드가 정리 완료 기록에만 겹치면 API-TNT-13과 같은 방식으로 `confirmedPastTenantIds`를 받는다(A2).

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | tenantId | string | Y | 지자체 번호 | 숫자 3자리 |
| body | expectedVersion | integer | Y | 기준 버전 | API-TNT-15의 `version` |
| body | tenantName | string | N | 새 이름 | 공백만 입력 금지 |
| body | officialCode | string | N | 새 공식 지자체 코드 | 숫자 10자리(원천 코드표 확인 전 제안) |
| body | mapBounds | object | N | 새 지도 영역 | API-TNT-13과 같음 |
| body | reason | string | N | 사유 | |
| body | documentNo | string | N | 공문 문서번호 | 접수일과 함께 |
| body | receivedOn | string | N | 공문 접수일 | 문서번호와 함께 |
| body | confirmedPastTenantIds | string[] | N | 공문과 대조해 확인한 정리 완료 기록의 번호 | 저장 직전 검사에서 겹친 정리 완료 기록과 같아야 함 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.isChanged | boolean | N | 달라진 항목이 있어 저장했는지 |
| 200 | data.tenantId | string | N | 지자체 번호 |
| 200 | data.tenantName | string | N | 저장된 이름 |
| 200 | data.officialCode | string | N | 저장된 공식 지자체 코드 |
| 200 | data.mapBounds | object | N | 저장된 지도 영역 |
| 200 | data.version | integer | N | 기준 버전. 바꾸지 않았으면 그대로 |
| 200 | data.infoChangeNo | integer | N | 정보 변경 번호. 바꾸지 않았으면 그대로 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 200 | (응답 값) `isChanged = false` | 새 값이 지금 값과 같음 | F-TNT-07 A1 |
| 400 | TNT_INVALID_INPUT | 바꿀 항목이 하나도 없음, 형식 오류, 공문 두 값 중 하나만 있음 | 공통 설계 6.3 |
| 403 | TNT_FORBIDDEN | 중앙 MASTER가 아님 | R-TNT-03 |
| 404 | TNT_TENANT_NOT_FOUND | 대상 지자체가 없음 | R-TNT-06 |
| 409 | TNT_STATUS_NOT_ALLOWED | 지자체가 운영 종료 | F-TNT-07 E1 |
| 409 | TNT_DUPLICATE_TENANT | 정리 완료 전인 다른 지자체와 새 이름 또는 공식 지자체 코드가 같음 | F-TNT-07 E2 |
| 409 | TNT_PAST_RECORD_CONFIRM_REQUIRED | 정리 완료 기록만 겹치는데 확인한 번호가 없거나 비교 대상과 다름 | F-TNT-07 A2 |
| 409 | TNT_VERSION_CONFLICT | 기준 버전이 지금 버전과 다름. 저장하지 않음 | F-TNT-07 E3 |

```http
PATCH /central/tenant/tenants/015 HTTP/1.1
Authorization: Bearer <access-token>
Content-Type: application/json

{"expectedVersion":2,"tenantName":"가람특례시","reason":"행정구역 명칭 변경","documentNo":"행안부-2026-1215","receivedOn":"2026-12-15"}
```

```json
{
  "data": {
    "isChanged": true,
    "tenantId": "015",
    "tenantName": "가람특례시",
    "officialCode": "4100000000",
    "mapBounds": {
      "southLatitude": 37.4133,
      "westLongitude": 126.7341,
      "northLatitude": 37.7151,
      "eastLongitude": 127.2693
    },
    "version": 3,
    "infoChangeNo": 2
  }
}
```

<a id="api-tnt-18" name="api-tnt-18"></a>

### 2.18 API-TNT-18 지자체 MASTER 발급·재요청

- POST `/central/tenant/tenants/{tenantId}/master-issuances` · F-TNT-16 지자체 MASTER 계정 발급 · D-TNT-05·06·36
- 중앙 MASTER만. 등록 대기이고 배포 완료일 때만 한다. 미발급이면 최초 발급, 발급 결과 미확인이면 결과 확인 및 재요청(A1)이다. 같은 경로와 본문을 쓴다.
- 기준 버전과 발급 조건을 다시 확인한 뒤 Account F-ACC-18 지자체 MASTER 발급([API-ACC-55](../account/Account_API명세서.md#api-acc-55))에 지자체 번호, 담당자 이름, 요청자를 보낸다. account는 지자체 번호마다 한 계정만 만들고, 이미 있으면 이름을 바꾸지 않고 고정 로그인 ID만 돌려준다.
- 결과를 반영하기 전에 지자체가 계속 등록 대기인지 다시 확인한다. 그사이 운영 종료가 확인되면 ID와 비밀번호를 돌려주지 않고 409로 답한다.
- 임시 비밀번호는 신규 생성일 때 이 응답에 한 번만 담는다. tenant는 저장하지 않고 멱등 기록과 작업 이력에도 남기지 않는다. 그래서 `Idempotency-Key`를 받지 않는다. 응답을 받지 못했으면 발급 상태를 확인하고, 임시 비밀번호가 필요하면 account에서 재발급한다.
- account의 응답이 없거나 생성 여부를 알 수 없으면(E3) 발급 결과 미확인으로 기록하고 200의 `result = UNKNOWN`으로 답한다. 이미 확인한 발급됨을 늦은 실패로 되돌리지 않는다.
- 발급돼도 지자체 상태는 등록 대기다. 준비 전환은 EV-ACC-07을 받은 F-TNT-11 준비 전환이 한다(P1).

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | tenantId | string | Y | 지자체 번호 | 숫자 3자리 |
| body | expectedVersion | integer | Y | 기준 버전 | API-TNT-15의 `version` |
| body | managerName | string | Y | 담당자 이름 | 공백만 입력 금지. 형식 검증은 account |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.result | string | N | `CREATED` 신규 생성, `EXISTING` 기존 계정 확인(A2), `UNKNOWN` 생성 여부 불명 |
| 200 | data.masterIssuanceStatus | string | N | `ISSUED`(신규·기존), `UNKNOWN`(불명) |
| 200 | data.loginId | string | Y | 확인된 고정 로그인 ID. 불명이면 null |
| 200 | data.temporaryPassword | string | Y | 임시 비밀번호. `CREATED`일 때만 한 번 |
| 200 | data.temporaryExpiresAt | string | Y | 임시 비밀번호 만료 시각. `CREATED`일 때만(account가 준 값) |
| 200 | data.version | integer | N | 새 기준 버전 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 200 | (응답 값) `result = UNKNOWN` | account 응답 유실·서버 오류로 생성 여부 불명. 발급 결과 미확인으로 두고 상세에서 재요청 | F-TNT-16 E3 |
| 400 | TNT_INVALID_INPUT | 이름 누락, 버전 형식 오류 | 공통 설계 6.3 |
| 400 | TNT_MANAGER_NAME_REJECTED | account가 담당자 이름을 거절함. 앞선 요청의 결과가 불명이면 발급 결과 미확인을 유지 | F-TNT-16 E2 |
| 403 | TNT_FORBIDDEN | 중앙 MASTER가 아님 | R-TNT-03 |
| 404 | TNT_TENANT_NOT_FOUND | 대상 지자체가 없음 | R-TNT-06 |
| 409 | TNT_ISSUANCE_NOT_ALLOWED | 배포 미완료, 등록 대기가 아님(운영 종료 포함), 이미 발급됨. 발급 도중 운영 종료를 확인했거나 account가 409 `ACC_TENANT_ENDED`로 답한 경우도 같음 | F-TNT-16 E1 |
| 409 | TNT_VERSION_CONFLICT | 기준 버전 충돌 | F-TNT-16 E1 |

```http
POST /central/tenant/tenants/015/master-issuances HTTP/1.1
Authorization: Bearer <access-token>
Content-Type: application/json

{"expectedVersion":2,"managerName":"김가람"}
```

```json
{
  "data": {
    "result": "CREATED",
    "masterIssuanceStatus": "ISSUED",
    "loginId": "tnt_015_master",
    "temporaryPassword": "<한 번만 표시>",
    "temporaryExpiresAt": "2026-12-26T09:30:00+09:00",
    "version": 3
  }
}
```

<a id="api-tnt-19" name="api-tnt-19"></a>

### 2.19 API-TNT-19 요청 목록

- GET `/central/tenant/activation-requests` · F-TNT-09 활성화·재개 요청 목록·상세
- 중앙 MASTER·GENERAL. 모든 지자체의 요청을 준다. 대기 요청이 먼저, 그다음 제출 시각이 오래된 순이다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| query | status | string | N | 요청 상태 | `PENDING`, `ACCEPTED`, `REJECTED`, `CANCELLED`, `INVALID` |
| query | requestType | string | N | 종류 | `ACTIVATE`, `RESUME` |
| query | tenantId | string | N | 지자체 번호 | 숫자 3자리 |
| query | cursor | string | N | 다음 쪽 커서 | 앞 응답의 `nextCursor` |
| query | size | integer | N | 쪽 크기 | 1~100, 기본 20 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data[] | object[] | N | [요청 객체](#obj-request)의 목록 항목 |
| 200 | page.nextCursor | string | Y | 다음 쪽이 없으면 null |
| 200 | page.size | integer | N | 돌려준 건수 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | TNT_INVALID_INPUT | 조건·커서·크기 형식 오류 | 공통 설계 6.3 |

```http
GET /central/tenant/activation-requests?status=PENDING HTTP/1.1
Authorization: Bearer <access-token>
```

```json
{
  "data": [
    {
      "requestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632402",
      "tenantId": "001",
      "tenantName": "가람시",
      "requestType": "ACTIVATE",
      "status": "PENDING",
      "reason": "대여소 12곳과 자전거 거치를 마쳐 운영을 시작합니다.",
      "submittedAt": "2026-12-19T10:00:03+09:00",
      "handledAt": null
    }
  ],
  "page": { "nextCursor": null, "size": 1 }
}
```

<a id="api-tnt-20" name="api-tnt-20"></a>

### 2.20 API-TNT-20 요청 상세

- GET `/central/tenant/activation-requests/{requestId}` · F-TNT-09 활성화·재개 요청 목록·상세 · S1 점검 · D-TNT-08·09·42
- 중앙 MASTER·GENERAL. 요청과 응답은 API-TNT-08과 같고 대상 지자체에 제한이 없다. 대기 요청이면 지금 기준 점검 결과를 함께 준다. 여기서 통과했어도 수락할 때 다시 점검한다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | requestId | string | Y | 요청 번호 | UUIDv7 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data | object | N | [요청 객체](#obj-request)(상세 항목 포함) |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | TNT_INVALID_INPUT | 번호 형식 오류 | 공통 설계 6.3 |
| 404 | TNT_REQUEST_NOT_FOUND | 대상 요청이 없음 | R-TNT-06 |

```http
GET /central/tenant/activation-requests/0193d4e7-1da0-7fa4-a501-f4c7b1632402 HTTP/1.1
Authorization: Bearer <access-token>
```

```json
{
  "data": {
    "requestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632402",
    "tenantId": "001",
    "tenantName": "가람시",
    "requestType": "ACTIVATE",
    "status": "PENDING",
    "reason": "대여소 12곳과 자전거 거치를 마쳐 운영을 시작합니다.",
    "submittedAt": "2026-12-19T10:00:03+09:00",
    "handledAt": null,
    "submittedBy": "0193d4e7-1da0-7fa4-a501-f4c7b1632101",
    "handledBy": null,
    "rejectReason": null,
    "acceptanceDocument": null,
    "submittedCheck": {
      "isPolicyReady": true,
      "passCount": 3,
      "returnStationCount": 12,
      "rentableStationCount": 9,
      "driverCount": 2,
      "migrationCheck": "NOT_TARGET",
      "policySourceRevision": null,
      "importVersionId": null,
      "migrationReason": "NO_LEGACY_SERVICE"
    },
    "acceptedCheck": null,
    "currentCheck": {
      "isPassed": true,
      "requestType": "ACTIVATE",
      "checkedAt": "2026-12-19T10:40:02+09:00",
      "isMigrationTarget": false,
      "items": [
        { "itemCode": "OPERATION_POLICY", "result": "MET", "measuredCount": 1, "reasonCode": null, "source": "policy", "nextAction": "NONE" },
        { "itemCode": "PASS_PRODUCT", "result": "MET", "measuredCount": 3, "reasonCode": null, "source": "policy", "nextAction": "NONE" },
        { "itemCode": "STATION", "result": "MET", "measuredCount": 12, "reasonCode": null, "source": "station", "nextAction": "NONE" },
        { "itemCode": "BIKE", "result": "MET", "measuredCount": 9, "reasonCode": null, "source": "station", "nextAction": "NONE" },
        { "itemCode": "DRIVER", "result": "MET", "measuredCount": 2, "reasonCode": null, "source": "account", "nextAction": "NONE" },
        { "itemCode": "MIGRATION_READY", "result": "NOT_APPLICABLE", "measuredCount": null, "reasonCode": "NO_LEGACY_SERVICE", "source": "integration", "nextAction": "NONE" }
      ]
    }
  }
}
```

<a id="api-tnt-21" name="api-tnt-21"></a>

### 2.21 API-TNT-21 요청 수락

- POST `/central/tenant/activation-requests/{requestId}/acceptances` · F-TNT-04 활성화·재개 요청 처리 · D-TNT-08·09·10·19·22·26·42·45
- 중앙 MASTER만. 수락을 받으면 S1을 다시 실행한다. 최초 활성화는 [API-ITG-08](../integration/Integration_API명세서.md#api-itg-08)을 다시 직접 부르고 제출·상세 때의 결과로 대신하지 않는다. 전환 지역은 이관 준비 완료(`READY`)일 때만 통과한다(D-TNT-42·54). 계정 등록·종료 요청 결과 수신과 권리 자료의 검증·보관이 끝나지 않았으면 E2로 대기를 유지하고 `reasonCode`에 남은 단계를 담는다.
- 전환 지역의 서비스 개시 시각은 이 수락이 적용된 시각이다. 활성화 예정은 없으므로 중앙 MASTER가 거래 마감 다음 날 04:00(안)에 수락하고, 준비 완료가 아니면 같은 요청에서 나중에 다시 수락해 개시를 미룬다(D-TNT-54). 자동 개시는 없고, 개시를 미뤄도 알림 요청이나 이벤트를 만들지 않는다. 시민과 기존 기관 안내는 기존 기관의 공고에 맡긴다(D-TNT-57). 이 적용의 `appliedAt`이 API-TNT-29의 `firstActivatedAt`이 된다.
- 수락 시점의 전환 여부와 API-POL-17 결과를 새로 확인한다. 새 차수가 미확정이거나 제출보다 낮은 차수·같은 차수의 다른 확정 버전(IMPORT_UNKNOWN)이면 요청은 대기로 유지하고, 통과한 경우에만 해당 시점의 결과를 별도로 저장한다. 제출 기록은 변경하지 않는다.
- 통과하고 그사이 지자체와 요청이 바뀌지 않았을 때만 지자체 활성, 요청 수락, 상태 사유 비움, 적용 이력, 작업 이력을 30초 대기 없이 한 트랜잭션에 저장한다. 그 뒤 Redis를 갱신하고 EV-TNT-02 `APPLY`와 EV-TNT-04 `TNT_ACTIVATION_ACCEPTED`를 남긴다.
- 수락 때 점검이 미통과면(E2) 수락하지 않고 요청은 대기로 둔다. 반려가 아니다. 200의 `result = NOT_PASSED`와 항목별 결과로 답하고, 원인을 해결한 뒤 같은 요청에서 다시 수락할 수 있다.
- 수락은 `status = 'PENDING'` 조건부 갱신이라 두 번 처리되지 않는다. 응답을 받지 못해 다시 보내면 409 `TNT_REQUEST_ALREADY_HANDLED`가 오고 화면은 API-TNT-20으로 실제 결과를 확인한다.
- 유효한 종료 예정이 있어도 수락할 수 있다. 그 예정은 그대로 남고 EV-TNT-02 `APPLY`의 `reservation`에 담긴다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | requestId | string | Y | 요청 번호 | UUIDv7 |
| body | documentNo | string | N | 수락 공문 문서번호 | 접수일과 함께 |
| body | receivedOn | string | N | 수락 공문 접수일 | 문서번호와 함께 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.result | string | N | `ACCEPTED` 수락, `NOT_PASSED` 수락 때 점검 미통과 |
| 200 | data.requestId | string | N | 요청 번호 |
| 200 | data.requestStatus | string | N | `ACCEPTED` 또는 `PENDING` |
| 200 | data.tenantId | string | N | 지자체 번호 |
| 200 | data.operationStatus | string | N | 수락이면 `ACTIVE`, 미통과면 그대로 |
| 200 | data.appliedNo | integer | N | 현재 적용 번호 |
| 200 | data.appliedAt | string | Y | 실제 적용 시각. 미통과면 null |
| 200 | data.check | object | N | 수락 때 [점검 결과](#obj-check) |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 200 | (응답 값) `result = NOT_PASSED` | 수락 때 점검 미통과. 요청은 대기 그대로 | F-TNT-04 E2 |
| 400 | TNT_INVALID_INPUT | 공문 두 값 중 하나만 있음, 형식 오류 | 공통 설계 6.3 |
| 403 | TNT_FORBIDDEN | 중앙 MASTER가 아님 | R-TNT-03 |
| 404 | TNT_REQUEST_NOT_FOUND | 대상 요청이 없음 | R-TNT-06 |
| 409 | TNT_REQUEST_ALREADY_HANDLED | 요청이 이미 처리됨(수락·반려·취소·무효) | F-TNT-04 E1 |
| 409 | TNT_STATUS_CHANGED | 점검하는 사이 지자체나 요청이 바뀜. 새로 고쳐 실제 결과 확인 | F-TNT-04 E3, S1 E1 |

```http
POST /central/tenant/activation-requests/0193d4e7-1da0-7fa4-a501-f4c7b1632402/acceptances HTTP/1.1
Authorization: Bearer <access-token>
Content-Type: application/json

{"documentNo":"행안부-2026-1219","receivedOn":"2026-12-19"}
```

```json
{
  "data": {
    "result": "ACCEPTED",
    "requestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632402",
    "requestStatus": "ACCEPTED",
    "tenantId": "001",
    "operationStatus": "ACTIVE",
    "appliedNo": 3,
    "appliedAt": "2026-12-19T11:00:04+09:00",
    "check": {
      "isPassed": true,
      "requestType": "ACTIVATE",
      "checkedAt": "2026-12-19T11:00:03+09:00",
      "isMigrationTarget": false,
      "items": [
        { "itemCode": "OPERATION_POLICY", "result": "MET", "measuredCount": 1, "reasonCode": null, "source": "policy", "nextAction": "NONE" },
        { "itemCode": "PASS_PRODUCT", "result": "MET", "measuredCount": 3, "reasonCode": null, "source": "policy", "nextAction": "NONE" },
        { "itemCode": "STATION", "result": "MET", "measuredCount": 12, "reasonCode": null, "source": "station", "nextAction": "NONE" },
        { "itemCode": "BIKE", "result": "MET", "measuredCount": 9, "reasonCode": null, "source": "station", "nextAction": "NONE" },
        { "itemCode": "DRIVER", "result": "MET", "measuredCount": 2, "reasonCode": null, "source": "account", "nextAction": "NONE" },
        { "itemCode": "MIGRATION_READY", "result": "NOT_APPLICABLE", "measuredCount": null, "reasonCode": "NO_LEGACY_SERVICE", "source": "integration", "nextAction": "NONE" }
      ]
    }
  }
}
```

<a id="api-tnt-22" name="api-tnt-22"></a>

### 2.22 API-TNT-22 요청 반려

- POST `/central/tenant/activation-requests/{requestId}/rejections` · F-TNT-04 활성화·재개 요청 처리 A1 · D-TNT-10·22
- 중앙 MASTER만. 대기 상태를 다시 확인해 `REJECTED`로 바꾸고 EV-TNT-04 `TNT_ACTIVATION_REJECTED`를 남긴다. 지자체 상태는 그대로다. 점검하지 않는다.
- 반려 사유는 넣지 않아도 된다(D-TNT-10). 넣었을 때만 지자체 MASTER 알림에 담는다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | requestId | string | Y | 요청 번호 | UUIDv7 |
| body | rejectReason | string | N | 반려 사유 | 넣으면 공백만 입력 금지 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.requestId | string | N | 요청 번호 |
| 200 | data.requestStatus | string | N | `REJECTED` |
| 200 | data.tenantId | string | N | 지자체 번호 |
| 200 | data.operationStatus | string | N | 지자체 상태. 바뀌지 않는다 |
| 200 | data.handledAt | string | N | 처리 시각 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 403 | TNT_FORBIDDEN | 중앙 MASTER가 아님 | R-TNT-03 |
| 404 | TNT_REQUEST_NOT_FOUND | 대상 요청이 없음 | R-TNT-06 |
| 409 | TNT_REQUEST_ALREADY_HANDLED | 요청이 이미 처리됨(수락·반려·취소·무효) | F-TNT-04 E1 |

```http
POST /central/tenant/activation-requests/0193d4e7-1da0-7fa4-a501-f4c7b1632402/rejections HTTP/1.1
Authorization: Bearer <access-token>
Content-Type: application/json

{"rejectReason":"점검 결과 보고서 접수 뒤 다시 요청 바랍니다."}
```

```json
{
  "data": {
    "requestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632402",
    "requestStatus": "REJECTED",
    "tenantId": "001",
    "operationStatus": "PAUSED",
    "handledAt": "2026-12-19T11:00:00+09:00"
  }
}
```

<a id="api-tnt-23" name="api-tnt-23"></a>

### 2.23 API-TNT-23 운영 중지 예정 등록(중앙 MASTER)

- POST `/central/tenant/tenants/{tenantId}/pause-reservations` · F-TNT-05 운영 중지 예정 관리 · R-TNT-08 · D-TNT-11·20·31·45·46
- 중앙 MASTER만. 모든 지자체에 할 수 있다. 처리는 API-TNT-09와 같고, 공문 문서번호와 접수일이 필수다(D-TNT-31).

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | tenantId | string | Y | 지자체 번호 | 숫자 3자리 |
| body | expectedVersion | integer | Y | 기준 버전 | API-TNT-15의 `version` |
| body | reason | string | Y | 사유 | 공백만 입력 금지 |
| body | effectiveAt | string | N | 적용 시각. [즉시는 생략 또는 null](#tnt-earliest-effective-at) | 접수 시각 + 30초(안) 이상 |
| body | documentNo | string | Y | 공문 문서번호 | 공백만 입력 금지 |
| body | receivedOn | string | Y | 공문 접수일 | 날짜 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 201 | data | object | N | [예정 처리 응답](#obj-reservation-result). `reservation.status = RESERVED` |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | TNT_INVALID_INPUT | 사유 누락, 시각 형식 오류 | 공통 설계 6.3 |
| 400 | TNT_DOCUMENT_REQUIRED | 공문 문서번호·접수일 누락 | F-TNT-05 E1 |
| 403 | TNT_FORBIDDEN | 중앙 MASTER가 아님 | R-TNT-03 |
| 404 | TNT_TENANT_NOT_FOUND | 대상 지자체가 없음 | R-TNT-06 |
| 409 | TNT_STATUS_NOT_ALLOWED | 활성이 아님 | F-TNT-05 E1 |
| 409 | TNT_EFFECTIVE_AT_TOO_EARLY | 최소 대기 미달. 가능한 첫 시각 안내 | F-TNT-05 E2 |
| 409 | TNT_VERSION_CONFLICT | 기준 버전 충돌 | F-TNT-05 E3 |
| 409 | TNT_RESERVATION_CONFLICT | 유효한 예정이 이미 있음(중지·종료 모두) | F-TNT-05 E3 |

```http
POST /central/tenant/tenants/001/pause-reservations HTTP/1.1
Authorization: Bearer <access-token>
Content-Type: application/json

{"expectedVersion":9,"reason":"안전 점검 명령","documentNo":"행안부-2026-1220","receivedOn":"2026-12-19"}
```

```json
{
  "data": {
    "tenantId": "001",
    "operationStatus": "ACTIVE",
    "version": 10,
    "appliedNo": 3,
    "latestChangeNo": 7,
    "reservation": {
      "reservationNo": 7,
      "targetStatus": "PAUSED",
      "effectiveAt": "2026-12-19T13:00:30+09:00",
      "flags": {
        "isSelectable": false,
        "isMapVisible": true,
        "isPurchaseAllowed": false,
        "isRentalAllowed": false,
        "isPolicySaveAllowed": true,
        "isAccountManageAllowed": true,
        "isAssetRegistrationAllowed": true
      },
      "status": "RESERVED",
      "previousReservationNo": null,
      "reason": "안전 점검 명령",
      "requestedBy": "0193d4e7-1da0-7fa4-a501-f4c7b1632102",
      "closedChangeNo": null
    },
    "closedReservationNo": null
  }
}
```

<a id="api-tnt-24" name="api-tnt-24"></a>

### 2.24 API-TNT-24 운영 중지 예정 교체(중앙 MASTER)

- POST `/central/tenant/tenants/{tenantId}/pause-reservations/{reservationNo}/replacements` · F-TNT-05 운영 중지 예정 관리 A1 · R-TNT-08
- 중앙 MASTER만. 처리는 API-TNT-10과 같고 공문이 필수다. 지자체 MASTER가 등록한 중지 예정도 교체할 수 있다(R-TNT-08, 제안).

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | tenantId | string | Y | 지자체 번호 | 숫자 3자리 |
| path | reservationNo | integer | Y | 대체할 예약 번호 | 유효한 중지 예정의 번호 |
| body | expectedVersion | integer | Y | 기준 버전 | API-TNT-15의 `version` |
| body | reason | string | Y | 사유 | 공백만 입력 금지 |
| body | effectiveAt | string | N | 새 적용 시각. [즉시는 생략 또는 null](#tnt-earliest-effective-at) | 접수 시각 + 30초(안) 이상 |
| body | documentNo | string | Y | 공문 문서번호 | 공백만 입력 금지 |
| body | receivedOn | string | Y | 공문 접수일 | 날짜 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 201 | data | object | N | [예정 처리 응답](#obj-reservation-result). `reservation`은 새 예약, `closedReservationNo`는 대체한 번호 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | TNT_INVALID_INPUT | 사유 누락, 시각·번호 형식 오류 | 공통 설계 6.3 |
| 400 | TNT_DOCUMENT_REQUIRED | 공문 문서번호·접수일 누락 | F-TNT-05 E1 |
| 403 | TNT_FORBIDDEN | 중앙 MASTER가 아님 | R-TNT-03 |
| 404 | TNT_TENANT_NOT_FOUND | 대상 지자체가 없음 | R-TNT-06 |
| 409 | TNT_STATUS_NOT_ALLOWED | 활성이 아님 | F-TNT-05 E1 |
| 409 | TNT_EFFECTIVE_AT_TOO_EARLY | 최소 대기 미달. 기존 예약은 유지 | F-TNT-05 E2 |
| 409 | TNT_VERSION_CONFLICT | 기준 버전 충돌 | F-TNT-05 E3 |
| 409 | TNT_RESERVATION_CONFLICT | 대상 예약 번호가 유효한 중지 예정이 아님 | F-TNT-05 E3 |
| 409 | TNT_RESERVATION_ALREADY_DUE | 기존 적용 시각이 이미 됨 | F-TNT-05 E3 |

```http
POST /central/tenant/tenants/001/pause-reservations/7/replacements HTTP/1.1
Authorization: Bearer <access-token>
Content-Type: application/json

{"expectedVersion":10,"reason":"점검 시각 조정","effectiveAt":"2026-12-19T18:00:00+09:00","documentNo":"행안부-2026-1221","receivedOn":"2026-12-19"}
```

```json
{
  "data": {
    "tenantId": "001",
    "operationStatus": "ACTIVE",
    "version": 11,
    "appliedNo": 3,
    "latestChangeNo": 8,
    "reservation": {
      "reservationNo": 8,
      "targetStatus": "PAUSED",
      "effectiveAt": "2026-12-19T18:00:00+09:00",
      "flags": {
        "isSelectable": false,
        "isMapVisible": true,
        "isPurchaseAllowed": false,
        "isRentalAllowed": false,
        "isPolicySaveAllowed": true,
        "isAccountManageAllowed": true,
        "isAssetRegistrationAllowed": true
      },
      "status": "RESERVED",
      "previousReservationNo": 7,
      "reason": "점검 시각 조정",
      "requestedBy": "0193d4e7-1da0-7fa4-a501-f4c7b1632102",
      "closedChangeNo": null
    },
    "closedReservationNo": 7
  }
}
```

<a id="api-tnt-25" name="api-tnt-25"></a>

### 2.25 API-TNT-25 운영 중지 예정 취소(중앙 MASTER)

- POST `/central/tenant/tenants/{tenantId}/pause-reservations/{reservationNo}/cancellations` · F-TNT-05 운영 중지 예정 관리 A2 · R-TNT-08
- 중앙 MASTER만. 처리는 API-TNT-11과 같고 공문이 필수다. 지자체가 등록한 중지 예정도 취소할 수 있다(R-TNT-08, 운영 협의안).

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | tenantId | string | Y | 지자체 번호 | 숫자 3자리 |
| path | reservationNo | integer | Y | 취소할 예약 번호 | 유효한 중지 예정의 번호 |
| body | expectedVersion | integer | Y | 기준 버전 | API-TNT-15의 `version` |
| body | reason | string | Y | 사유 | 공백만 입력 금지 |
| body | documentNo | string | Y | 공문 문서번호 | 공백만 입력 금지 |
| body | receivedOn | string | Y | 공문 접수일 | 날짜 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data | object | N | [예정 처리 응답](#obj-reservation-result). `reservation.status = CANCELLED`, `closedReservationNo`는 취소한 번호 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | TNT_INVALID_INPUT | 사유 누락, 번호 형식 오류 | 공통 설계 6.3 |
| 400 | TNT_DOCUMENT_REQUIRED | 공문 문서번호·접수일 누락 | F-TNT-05 E1 |
| 403 | TNT_FORBIDDEN | 중앙 MASTER가 아님 | R-TNT-03 |
| 404 | TNT_TENANT_NOT_FOUND | 대상 지자체가 없음 | R-TNT-06 |
| 409 | TNT_STATUS_NOT_ALLOWED | 활성이 아님 | F-TNT-05 E1 |
| 409 | TNT_VERSION_CONFLICT | 기준 버전 충돌 | F-TNT-05 E3 |
| 409 | TNT_RESERVATION_CONFLICT | 대상 예약 번호가 유효한 중지 예정이 아님 | F-TNT-05 E3 |
| 409 | TNT_RESERVATION_ALREADY_DUE | 적용 시각이 이미 됨 | F-TNT-05 E3 |

```http
POST /central/tenant/tenants/001/pause-reservations/8/cancellations HTTP/1.1
Authorization: Bearer <access-token>
Content-Type: application/json

{"expectedVersion":11,"reason":"점검 명령 철회","documentNo":"행안부-2026-1222","receivedOn":"2026-12-19"}
```

```json
{
  "data": {
    "tenantId": "001",
    "operationStatus": "ACTIVE",
    "version": 12,
    "appliedNo": 3,
    "latestChangeNo": 9,
    "reservation": {
      "reservationNo": 8,
      "targetStatus": "PAUSED",
      "effectiveAt": "2026-12-19T18:00:00+09:00",
      "flags": {
        "isSelectable": false,
        "isMapVisible": true,
        "isPurchaseAllowed": false,
        "isRentalAllowed": false,
        "isPolicySaveAllowed": true,
        "isAccountManageAllowed": true,
        "isAssetRegistrationAllowed": true
      },
      "status": "CANCELLED",
      "previousReservationNo": 7,
      "reason": "점검 시각 조정",
      "requestedBy": "0193d4e7-1da0-7fa4-a501-f4c7b1632102",
      "closedChangeNo": 9
    },
    "closedReservationNo": 8
  }
}
```

<a id="api-tnt-26" name="api-tnt-26"></a>

### 2.26 API-TNT-26 운영 종료 예정 등록

- POST `/central/tenant/tenants/{tenantId}/end-reservations` · F-TNT-06 운영 종료 예정 관리 · R-TNT-08 · D-TNT-03·12·17·25·28·35·44·45·46
- 중앙 MASTER만. 등록 대기·준비·활성·운영 중지 지자체에 등록한다. 사유, 공문 문서번호·접수일, 확인 문구(대상 지자체 번호)가 모두 필수다.
- 새 예약과 작업 이력을 저장하고 EV-TNT-02 `SCHEDULE`을 남긴다. 대기 요청과 기존 계정은 그대로 둔다. 등록 취소인지 일반 종료인지는 실제 적용 때 준비 이력으로 정한다(F-TNT-19 운영 중지·종료 예정 적용).
- 유효한 종료 예정의 적용 시각부터 API-TNT-29의 자산 등록 가능이 거짓이 된다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | tenantId | string | Y | 지자체 번호 | 숫자 3자리 |
| body | expectedVersion | integer | Y | 기준 버전 | API-TNT-15의 `version` |
| body | reason | string | Y | 사유 | 공백만 입력 금지 |
| body | effectiveAt | string | N | 적용 시각. [즉시는 생략 또는 null](#tnt-earliest-effective-at) | 접수 시각 + 30초(안) 이상 |
| body | documentNo | string | Y | 공문 문서번호 | 공백만 입력 금지 |
| body | receivedOn | string | Y | 공문 접수일 | 날짜 |
| body | confirmText | string | Y | 확인 문구 | 경로의 지자체 번호와 같아야 함 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 201 | data | object | N | [예정 처리 응답](#obj-reservation-result). `reservation.targetStatus = ENDED`, `reservation.status = RESERVED` |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | TNT_INVALID_INPUT | 사유 누락, 시각 형식 오류 | 공통 설계 6.3 |
| 400 | TNT_DOCUMENT_REQUIRED | 공문 문서번호·접수일 누락 | F-TNT-06 E1 |
| 400 | TNT_CONFIRM_TEXT_MISMATCH | 확인 문구가 지자체 번호와 다름 | F-TNT-06 E1 |
| 403 | TNT_FORBIDDEN | 중앙 MASTER가 아님 | R-TNT-03 |
| 404 | TNT_TENANT_NOT_FOUND | 대상 지자체가 없음 | R-TNT-06 |
| 409 | TNT_STATUS_NOT_ALLOWED | 이미 운영 종료 | F-TNT-06 E1 |
| 409 | TNT_EFFECTIVE_AT_TOO_EARLY | 최소 대기 미달. 가능한 첫 시각 안내 | F-TNT-06 E2 |
| 409 | TNT_VERSION_CONFLICT | 기준 버전 충돌 | F-TNT-06 E3 |
| 409 | TNT_RESERVATION_CONFLICT | 유효한 예정이 이미 있음(중지·종료 모두). 다른 종류로 바꾸려면 먼저 취소 | F-TNT-06 E3 |

```http
POST /central/tenant/tenants/001/end-reservations HTTP/1.1
Authorization: Bearer <access-token>
Content-Type: application/json

{"expectedVersion":12,"reason":"사업 종료","effectiveAt":"2026-12-31T23:59:00+09:00","documentNo":"행안부-2026-1230","receivedOn":"2026-12-19","confirmText":"001"}
```

```json
{
  "data": {
    "tenantId": "001",
    "operationStatus": "ACTIVE",
    "version": 13,
    "appliedNo": 3,
    "latestChangeNo": 10,
    "reservation": {
      "reservationNo": 10,
      "targetStatus": "ENDED",
      "effectiveAt": "2026-12-31T23:59:00+09:00",
      "flags": {
        "isSelectable": false,
        "isMapVisible": true,
        "isPurchaseAllowed": false,
        "isRentalAllowed": false,
        "isPolicySaveAllowed": false,
        "isAccountManageAllowed": false,
        "isAssetRegistrationAllowed": false
      },
      "status": "RESERVED",
      "previousReservationNo": null,
      "reason": "사업 종료",
      "requestedBy": "0193d4e7-1da0-7fa4-a501-f4c7b1632102",
      "closedChangeNo": null
    },
    "closedReservationNo": null
  }
}
```

<a id="api-tnt-27" name="api-tnt-27"></a>

### 2.27 API-TNT-27 운영 종료 예정 교체

- POST `/central/tenant/tenants/{tenantId}/end-reservations/{reservationNo}/replacements` · F-TNT-06 운영 종료 예정 관리 A1 · R-TNT-08
- 중앙 MASTER만. 유효한 종료 예정의 시각을 바꾼다. 기존 예약을 `REPLACED`로 닫고 새 예약을 만들어 EV-TNT-02 `REPLACE` 한 건을 남긴다. 기존 적용 시각 전에 저장을 마친 교체만 인정한다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | tenantId | string | Y | 지자체 번호 | 숫자 3자리 |
| path | reservationNo | integer | Y | 대체할 예약 번호 | 유효한 종료 예정의 번호 |
| body | expectedVersion | integer | Y | 기준 버전 | API-TNT-15의 `version` |
| body | reason | string | Y | 사유 | 공백만 입력 금지 |
| body | effectiveAt | string | N | 새 적용 시각. [즉시는 생략 또는 null](#tnt-earliest-effective-at) | 접수 시각 + 30초(안) 이상 |
| body | documentNo | string | Y | 공문 문서번호 | 공백만 입력 금지 |
| body | receivedOn | string | Y | 공문 접수일 | 날짜 |
| body | confirmText | string | Y | 확인 문구 | 경로의 지자체 번호와 같아야 함 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 201 | data | object | N | [예정 처리 응답](#obj-reservation-result). `reservation`은 새 예약, `closedReservationNo`는 대체한 번호 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | TNT_INVALID_INPUT | 사유 누락, 시각·번호 형식 오류 | 공통 설계 6.3 |
| 400 | TNT_DOCUMENT_REQUIRED | 공문 문서번호·접수일 누락 | F-TNT-06 E1 |
| 400 | TNT_CONFIRM_TEXT_MISMATCH | 확인 문구가 지자체 번호와 다름 | F-TNT-06 E1 |
| 403 | TNT_FORBIDDEN | 중앙 MASTER가 아님 | R-TNT-03 |
| 404 | TNT_TENANT_NOT_FOUND | 대상 지자체가 없음 | R-TNT-06 |
| 409 | TNT_STATUS_NOT_ALLOWED | 이미 운영 종료 | F-TNT-06 E1 |
| 409 | TNT_EFFECTIVE_AT_TOO_EARLY | 최소 대기 미달. 기존 예약은 유지 | F-TNT-06 E2 |
| 409 | TNT_VERSION_CONFLICT | 기준 버전 충돌 | F-TNT-06 E3 |
| 409 | TNT_RESERVATION_CONFLICT | 대상 예약 번호가 유효한 종료 예정이 아님 | F-TNT-06 E3 |
| 409 | TNT_RESERVATION_ALREADY_DUE | 기존 적용 시각이 이미 됨 | F-TNT-06 E3 |

```http
POST /central/tenant/tenants/001/end-reservations/10/replacements HTTP/1.1
Authorization: Bearer <access-token>
Content-Type: application/json

{"expectedVersion":13,"reason":"종료일 연기","effectiveAt":"2027-01-31T23:59:00+09:00","documentNo":"행안부-2026-1231","receivedOn":"2026-12-19","confirmText":"001"}
```

```json
{
  "data": {
    "tenantId": "001",
    "operationStatus": "ACTIVE",
    "version": 14,
    "appliedNo": 3,
    "latestChangeNo": 11,
    "reservation": {
      "reservationNo": 11,
      "targetStatus": "ENDED",
      "effectiveAt": "2027-01-31T23:59:00+09:00",
      "flags": {
        "isSelectable": false,
        "isMapVisible": true,
        "isPurchaseAllowed": false,
        "isRentalAllowed": false,
        "isPolicySaveAllowed": false,
        "isAccountManageAllowed": false,
        "isAssetRegistrationAllowed": false
      },
      "status": "RESERVED",
      "previousReservationNo": 10,
      "reason": "종료일 연기",
      "requestedBy": "0193d4e7-1da0-7fa4-a501-f4c7b1632102",
      "closedChangeNo": null
    },
    "closedReservationNo": 10
  }
}
```

<a id="api-tnt-28" name="api-tnt-28"></a>

### 2.28 API-TNT-28 운영 종료 예정 취소

- POST `/central/tenant/tenants/{tenantId}/end-reservations/{reservationNo}/cancellations` · F-TNT-06 운영 종료 예정 관리 A2 · R-TNT-08
- 중앙 MASTER만. 그 예약만 `CANCELLED`로 닫고 더 큰 상태 변경 번호로 EV-TNT-02 `CANCEL`을 남긴다. 현재 상태는 그대로다. 종료 예정 때문에 걸렸던 자산 등록 제한은 이 예약의 것만 풀린다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | tenantId | string | Y | 지자체 번호 | 숫자 3자리 |
| path | reservationNo | integer | Y | 취소할 예약 번호 | 유효한 종료 예정의 번호 |
| body | expectedVersion | integer | Y | 기준 버전 | API-TNT-15의 `version` |
| body | reason | string | Y | 사유 | 공백만 입력 금지 |
| body | documentNo | string | Y | 공문 문서번호 | 공백만 입력 금지 |
| body | receivedOn | string | Y | 공문 접수일 | 날짜 |
| body | confirmText | string | Y | 확인 문구 | 경로의 지자체 번호와 같아야 함 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data | object | N | [예정 처리 응답](#obj-reservation-result). `reservation.status = CANCELLED`, `closedReservationNo`는 취소한 번호 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | TNT_INVALID_INPUT | 사유 누락, 번호 형식 오류 | 공통 설계 6.3 |
| 400 | TNT_DOCUMENT_REQUIRED | 공문 문서번호·접수일 누락 | F-TNT-06 E1 |
| 400 | TNT_CONFIRM_TEXT_MISMATCH | 확인 문구가 지자체 번호와 다름 | F-TNT-06 E1 |
| 403 | TNT_FORBIDDEN | 중앙 MASTER가 아님 | R-TNT-03 |
| 404 | TNT_TENANT_NOT_FOUND | 대상 지자체가 없음 | R-TNT-06 |
| 409 | TNT_STATUS_NOT_ALLOWED | 이미 운영 종료 | F-TNT-06 E1 |
| 409 | TNT_VERSION_CONFLICT | 기준 버전 충돌 | F-TNT-06 E3 |
| 409 | TNT_RESERVATION_CONFLICT | 대상 예약 번호가 유효한 종료 예정이 아님 | F-TNT-06 E3 |
| 409 | TNT_RESERVATION_ALREADY_DUE | 적용 시각이 이미 됨 | F-TNT-06 E3 |

```http
POST /central/tenant/tenants/001/end-reservations/11/cancellations HTTP/1.1
Authorization: Bearer <access-token>
Content-Type: application/json

{"expectedVersion":14,"reason":"사업 연장","documentNo":"행안부-2027-0105","receivedOn":"2027-01-05","confirmText":"001"}
```

```json
{
  "data": {
    "tenantId": "001",
    "operationStatus": "ACTIVE",
    "version": 15,
    "appliedNo": 3,
    "latestChangeNo": 12,
    "reservation": {
      "reservationNo": 11,
      "targetStatus": "ENDED",
      "effectiveAt": "2027-01-31T23:59:00+09:00",
      "flags": {
        "isSelectable": false,
        "isMapVisible": true,
        "isPurchaseAllowed": false,
        "isRentalAllowed": false,
        "isPolicySaveAllowed": false,
        "isAccountManageAllowed": false,
        "isAssetRegistrationAllowed": false
      },
      "status": "CANCELLED",
      "previousReservationNo": 10,
      "reason": "종료일 연기",
      "requestedBy": "0193d4e7-1da0-7fa4-a501-f4c7b1632102",
      "closedChangeNo": 12
    },
    "closedReservationNo": 11
  }
}
```

## 3. 내부 API

Gateway에 열지 않는다. 헤더와 권한은 [1.2](#12-헤더와-권한)를 따른다. API-TNT-29~35는 원본 DB만 읽고 다른 서비스와 Redis를 부르지 않는다. 호출자의 기본 제한 시간은 3초다(공통 규격 3장).

<a id="api-tnt-29" name="api-tnt-29"></a>

### 3.1 API-TNT-29 지자체 최신 상태 확인

- GET `/internal/tenant/tenants/{tenantId}/status` · F-TNT-14 지자체 최신 상태 확인 · R-TNT-01·08 · D-TNT-14·24·38·41·44·45·46·47
- 부르는 서비스: 지역 rental, 지역 field-ops, 지역 report, 지역 prediction, 지역 bike, 지역 station, 지역 integration, billing, mileage, statistics, policy, account. 쓰임은 기능명세서 F-TNT-14의 제공 범위 표를 따른다(하루 한 번 사본 대조, 사본이 없을 때의 복구, 관리자 저장·등록 직전 확인, 종료 미반영 복구, 확정 지연 확인).
- 이관 정책 확정은 policy가 저장 직전에 직접 조회해 `operationStatus=READY`, `flags.isPolicySaveAllowed=true`, 초안의 준비 적용 번호와 `appliedNo` 일치를 확인한다. 지역 integration의 수집 전 확인은 별도 호출 제안이다.
- 지역 서비스는 `X-Tenant-ID`가 경로의 번호와 같아야 한다. 중앙 서비스는 모든 번호를 물을 수 있고, 운영 종료·정리 완료·철거 뒤의 번호도 답한다.
- station·policy·integration은 Redis의 지자체 상태가 만료되면 이 API로 원본을 확인한다. 원본 조회까지 실패하면 만료된 상태를 쓰지 않고 각 서비스의 조회 실패 기준을 따른다.
  - [지도·검색·대여소 상세](../station/Station_API명세서.md#api-stn-01)는 503 `STN_MAP_UNAVAILABLE`을 반환한다.
  - [지자체 정책](../policy/Policy_API명세서.md#api-pol-01)과 [판매 중 이용권](../policy/Policy_API명세서.md#api-pol-03) 조회는 503 `POL_TENANT_STATUS_UNAVAILABLE`을 반환한다. 지자체를 지정하지 않는 공통 약관 조회에는 영향이 없다.
  - [자산 결과 조회](../integration/Integration_API명세서.md#api-itg-01)는 자기 지역의 저장 결과와 ‘지자체 상태 확인 불가’만 표시하고 등록·정정을 허용하지 않는다.
- `flags.isAssetRegistrationAllowed`는 이 응답에서만 '적용 시각이 된 유효한 종료 예정'을 반영한다. 현재 상태가 준비·활성·운영 중지이고 그런 예정이 없을 때만 참이다. 현재 상태와 현재 적용 번호는 바꾸지 않는다. 종료 예정 때문에 거짓인 것은 정상 응답이다.
- 예정이 없으면 `reservation`은 null이다. 예정 상태와 시각을 임의로 채우지 않는다.
- `reservationNo`를 주면 그 예약의 처리 결과를 `reservationResult`에 담는다(복구용). 그 번호의 예약이 없으면 null이다. 응답에 없는 번호를 만들지 않는다.
- 받는 쪽은 `latestChangeNo`와 `appliedNo`를 사본과 각각 비교해 더 클 때만 반영한다. 늦게 도착한 응답으로 더 최신인 사본을 덮지 않는다.
- `firstActivatedAt`은 `status_history`에서 `ACTIVE`가 된 가장 작은 적용 번호의 `applied_at`이다. EV-TNT-02 활성 `APPLY`를 놓친 account(F-ACC-23)와 지역 integration(F-ITG-15)이 하루 한 번 대조에서 서비스 개시 시각이 빈 지자체만 이 값으로 채운다. 이관 회원 첫 로그인 허용과 3년 보관 기한의 기준이다(Account D-ACC-67, Integration D-ITG-51). 운영 종료·정리 완료 뒤에도 같은 값을 답한다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | tenantId | string | Y | 지자체 번호 | 숫자 3자리. 지역 호출자는 자기 번호 |
| query | reservationNo | integer | N | 처리 결과를 확인할 예약 번호 | 1 이상 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.tenantId | string | N | 지자체 번호 |
| 200 | data.operationStatus | string | N | 현재 상태. `REGISTERED`, `READY`, `ACTIVE`, `PAUSED`, `ENDED` |
| 200 | data.flags | object | N | 현재 [판정값](#obj-flags) 7개 |
| 200 | data.appliedNo | integer | N | 현재 적용 번호 |
| 200 | data.appliedAt | string | N | 현재 적용 번호의 실제 적용 시각 |
| 200 | data.firstActivatedAt | string | Y | 서비스 개시 시각. 처음으로 활성이 된 적용의 실제 적용 시각이고 재개로 바뀌지 않는다. 활성이 된 적이 없으면 null(D-TNT-55) |
| 200 | data.latestChangeNo | integer | N | 최신 변경 번호 |
| 200 | data.reservation | object | Y | 유효한 [예정](#obj-reservation)(`reservationNo`, `targetStatus`, `effectiveAt`, `flags`). 없으면 null |
| 200 | data.terminationType | string | Y | 종료 유형. `CANCEL_REGISTRATION`, `NORMAL`. 운영 종료일 때만 |
| 200 | data.endedAt | string | Y | 실제 종료 시각. 운영 종료일 때만 |
| 200 | data.cleanupCompletedAt | string | Y | 정리 완료 시각. 정리 완료 뒤에만(지역 rental의 대조 마감, Rent D-RNT-144) |
| 200 | data.reservationResult | object | Y | `reservationNo`를 줬고 그 예약이 있을 때만 |
| 200 | data.reservationResult.reservationNo | integer | N | 물은 예약 번호 |
| 200 | data.reservationResult.status | string | N | `RESERVED` 유효, `REPLACED` 교체됨, `CANCELLED` 취소, `APPLIED` 적용 확정 |
| 200 | data.reservationResult.closedChangeNo | integer | Y | 교체·취소·적용한 상태 변경 번호 |
| 200 | data.checkedAt | string | N | 원본을 읽은 시각 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | TNT_INVALID_INPUT | 번호 형식 오류 | 공통 설계 6.3 |
| 403 | TNT_CALLER_DENIED | 허용하지 않은 서비스, 내부 인증 실패 | F-TNT-14 E1 |
| 403 | TNT_TENANT_SCOPE_DENIED | 지역 호출자가 다른 지역의 번호를 물음 | F-TNT-14 E1 |
| 404 | TNT_TENANT_NOT_FOUND | 번호가 없음. 호출자는 이 응답으로 업무를 허용하지 않음 | F-TNT-14 E1 |
| 503 | TNT_SOURCE_UNAVAILABLE | 원본 확인 실패, 판정값을 계산할 수 없음(누락·모순) | F-TNT-14 E2 |
| (호출자 처리) | — | 무응답·503이면 필수 확인 요청은 거절하고 재시도 안내, 이미 접수한 자동 작업은 보류. 복구가 안 되면 기존 사본과 제한을 유지 | F-TNT-14 E2·E3 |

- 무응답 처리: 관리자 저장·등록 직전 확인은 거절하고 재시도를 안내한다. 하루 한 번 대조는 기존 사본을 두고 다음 대조에서 다시 한다. 지역 rental의 확정 지연 확인은 새 대여 막기를 유지하고 다음 점검에 다시 묻는다. 사본이 없는 첫 복구가 실패하면 대여를 거절한다.

```http
GET /internal/tenant/tenants/001/status?reservationNo=4 HTTP/1.1
X-Internal-Service: bike
X-Internal-Token: <internal-token>
X-Tenant-ID: 001
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632601
```

```json
{
  "data": {
    "tenantId": "001",
    "operationStatus": "ACTIVE",
    "flags": {
      "isSelectable": true,
      "isMapVisible": true,
      "isPurchaseAllowed": true,
      "isRentalAllowed": true,
      "isPolicySaveAllowed": true,
      "isAccountManageAllowed": true,
      "isAssetRegistrationAllowed": true
    },
    "appliedNo": 3,
    "appliedAt": "2026-12-19T11:00:04+09:00",
    "firstActivatedAt": "2026-12-19T11:00:04+09:00",
    "latestChangeNo": 5,
    "reservation": {
      "reservationNo": 5,
      "targetStatus": "PAUSED",
      "effectiveAt": "2026-12-20T15:00:00+09:00",
      "flags": {
        "isSelectable": false,
        "isMapVisible": true,
        "isPurchaseAllowed": false,
        "isRentalAllowed": false,
        "isPolicySaveAllowed": true,
        "isAccountManageAllowed": true,
        "isAssetRegistrationAllowed": true
      }
    },
    "terminationType": null,
    "endedAt": null,
    "cleanupCompletedAt": null,
    "reservationResult": { "reservationNo": 4, "status": "REPLACED", "closedChangeNo": 5 },
    "checkedAt": "2026-12-19T12:00:00+09:00"
  }
}
```

<a id="api-tnt-30" name="api-tnt-30"></a>

### 3.2 API-TNT-30 지자체 기본 정보 목록 조회

- GET `/internal/tenant/tenants` · F-TNT-15 지자체 기본 정보 목록 조회 · D-TNT-30·39·48
- 부르는 서비스: policy, statistics, billing(전체), 지역 station(자기 번호만). 하루 한 번 이름 사본을 대조한다. billing·statistics는 이 목록으로 API-TNT-29에서 대조할 지자체를 찾는다.
- 중앙 호출자에게는 허용 범위 전체를 나누지 않고 한 번에 준다. 과거 내역에 필요한 종료 지역도 담는다(안). `totalCount`가 `tenants`의 건수와 다르면 호출자는 전체로 보지 않는다.
- 지역 station에게는 `X-Tenant-ID`의 번호 한 건만 준다. 운영 종료·정리 완료 뒤에도 철거 전까지 답한다. 같은 이름으로 다시 등록한 새 번호는 담지 않는다.
- 공식 지자체 코드, 지도 영역, 지자체 상태, 판정값, 운영 종료 시각은 담지 않는다. 호출자는 빠진 사본을 채우고 더 큰 정보 변경 번호만 반영한다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| query | tenantId | string | N | 지역 호출자가 자기 번호를 밝힐 때 | 주면 `X-Tenant-ID`와 같아야 함. 중앙 호출자는 쓰지 않음 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.totalCount | integer | N | 전체 건수 |
| 200 | data.tenants[].tenantId | string | N | 지자체 번호 |
| 200 | data.tenants[].tenantName | string | N | 이름 |
| 200 | data.tenants[].infoChangeNo | integer | N | 정보 변경 번호 |
| 200 | data.checkedAt | string | N | 원본을 읽은 시각 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | TNT_INVALID_INPUT | 번호 형식 오류 | 공통 설계 6.3 |
| 403 | TNT_CALLER_DENIED | 허용하지 않은 서비스, 내부 인증 실패 | F-TNT-15 E1 |
| 403 | TNT_TENANT_SCOPE_DENIED | station이 다른 지역의 번호나 철거한 번호를 요청. 철거 여부는 인프라의 완료 회신으로 본다(안) | F-TNT-15 E1 |
| 503 | TNT_SOURCE_UNAVAILABLE | 전체 조회 실패. 일부만 주지 않음 | F-TNT-15 E2 |
| (이벤트 처리) | — | 이름 충돌은 이 조회가 아니라 EV-STN-03 수신으로 처리([1.1](#11-http-요청이-없는-기능)) | F-TNT-15 E3 |

- 무응답 처리: 호출자는 기존 사본을 두고 다음 대조에서 다시 확인한다.

```http
GET /internal/tenant/tenants HTTP/1.1
X-Internal-Service: billing
X-Internal-Token: <internal-token>
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632602
```

```json
{
  "data": {
    "totalCount": 2,
    "tenants": [
      { "tenantId": "001", "tenantName": "가람시", "infoChangeNo": 1 },
      { "tenantId": "015", "tenantName": "가람특례시", "infoChangeNo": 2 }
    ],
    "checkedAt": "2026-12-19T03:00:00+09:00"
  }
}
```

<a id="api-tnt-31" name="api-tnt-31"></a>

### 3.3 API-TNT-31 실제 상태 변경 이력 제공

- GET `/internal/tenant/tenants/{tenantId}/status-histories` · F-TNT-18 실제 상태 변경 이력 제공 · D-TNT-47
- 부르는 서비스: statistics, mileage, 지역 field-ops. 적용 확정의 직전 적용 번호가 사본의 현재 적용 번호와 다르거나 하루 한 번 대조에서 빠진 이력을 찾았을 때 부른다.
- 실제 전이만 적용 번호순으로 준다. 예정 등록·교체·취소와 지도 노출만 바뀐 기록은 없다. `afterAppliedNo`를 주면 그보다 큰 적용 번호만, 기간을 주면 그 기간에 적용된 것만 준다. 둘 다 없으면 등록부터 준다(첫 사본).
- 적용 번호는 지자체의 상태 변경 번호 가운데 실제 전이의 번호라 이어지지 않는다. 호출자는 번호 간격이 아니라 `previousAppliedNo`의 이어짐으로 빠진 구간을 가린다.
- 이력이 빠졌거나 이어짐을 확인할 수 없으면(E2) 200의 `isComplete = false`와 `incompleteAfterAppliedNo`로 알린다. 호출자는 영향받은 집계·적립을 확정하지 않고 다시 확인한다. 과거 응답으로 현재 상태를 되돌리지 않는다.
- 운영 종료와 지역 철거 뒤에도 이전 번호로 답한다. 지역 field-ops는 자기 번호만 묻는다.
- 판정값(`flags`)은 담지 않는다. 받는 쪽이 `operationStatus`로 유도한다(mileage는 `ACTIVE`면 적립 가능).

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | tenantId | string | Y | 지자체 번호 | 숫자 3자리. 지역 호출자는 자기 번호 |
| query | afterAppliedNo | integer | N | 마지막으로 이어짐을 확인한 적용 번호 | 0 이상. 기간과 함께 쓰지 않음 |
| query | from | string | N | 기간 시작(포함) | `to`와 함께. `from` < `to` |
| query | to | string | N | 기간 끝(제외) | `from`과 함께 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.tenantId | string | N | 지자체 번호 |
| 200 | data.appliedNo | integer | N | 지금의 현재 적용 번호 |
| 200 | data.isComplete | boolean | N | 요청 구간의 이력이 빠짐없이 이어지는지 |
| 200 | data.incompleteAfterAppliedNo | integer | Y | 이 번호 뒤로 이어짐을 확인하지 못함. 완전하면 null |
| 200 | data.histories[].previousAppliedNo | integer | Y | 직전 적용 번호. 등록은 null |
| 200 | data.histories[].appliedNo | integer | N | 적용 번호 |
| 200 | data.histories[].operationStatus | string | N | 그때 적용한 상태 |
| 200 | data.histories[].appliedAt | string | N | 실제 적용 시각 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 200 | (응답 값) `isComplete = false` | 이력 누락·확인 불가. 불완전한 구간을 알림 | F-TNT-18 E2 |
| 400 | TNT_INVALID_INPUT | 번호·시각 형식 오류, 번호와 기간을 함께 줌, 기간의 한쪽만 줌 | 공통 설계 6.3 |
| 403 | TNT_CALLER_DENIED | 허용하지 않은 서비스, 내부 인증 실패 | F-TNT-18 E1 |
| 403 | TNT_TENANT_SCOPE_DENIED | 지역 호출자가 다른 지역을 물음 | F-TNT-18 E1 |
| 404 | TNT_TENANT_NOT_FOUND | 번호가 없음 | F-TNT-18 E1 |
| 503 | TNT_SOURCE_UNAVAILABLE | 원본 조회 실패 | F-TNT-18 E2 |

- 무응답 처리: 호출자는 사본의 현재 상태만 최신으로 두고 빠진 구간의 집계·적립을 확정하지 않은 채 다음 대조에서 다시 묻는다.

```http
GET /internal/tenant/tenants/001/status-histories?afterAppliedNo=3 HTTP/1.1
X-Internal-Service: statistics
X-Internal-Token: <internal-token>
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632603
```

```json
{
  "data": {
    "tenantId": "001",
    "appliedNo": 13,
    "isComplete": true,
    "incompleteAfterAppliedNo": null,
    "histories": [
      { "previousAppliedNo": 3, "appliedNo": 12, "operationStatus": "PAUSED", "appliedAt": "2026-12-20T15:00:00+09:00" },
      { "previousAppliedNo": 12, "appliedNo": 13, "operationStatus": "ACTIVE", "appliedAt": "2026-12-21T09:00:05+09:00" }
    ]
  }
}
```

<a id="api-tnt-32" name="api-tnt-32"></a>

### 3.4 API-TNT-32 policy용 활성 전체 조회

- GET `/internal/tenant/selectable-tenants` · F-TNT-10 지자체 선택 목록·지도용 목록 · D-TNT-50(안)
- 부르는 서비스: policy(Policy F-POL-04 가입 필수 동의 대상 확인, 공통 설계 10.1). 활성 지자체 전체의 번호·이름과 전체 건수를 한 번에 준다. 나누지 않는다.
- policy는 전체 건수와 중복 없는 번호 수가 같을 때만 완전한 목록으로 본다(E2는 policy의 처리). 활성 지자체가 없으면 0건으로 성공한다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| — | — | — | — | 요청 값 없음 | |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.totalCount | integer | N | 활성 지자체 전체 건수 |
| 200 | data.tenants[].tenantId | string | N | 지자체 번호 |
| 200 | data.tenants[].tenantName | string | N | 이름 |
| 200 | data.checkedAt | string | N | 원본을 읽은 시각 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 403 | TNT_CALLER_DENIED | policy가 아닌 서비스, 내부 인증 실패 | 공통 규격 3장 |
| 503 | TNT_SOURCE_UNAVAILABLE | 원본 조회 실패. 일부 목록이나 빈 목록으로 대신하지 않음 | F-TNT-10 E1 |
| (호출자 처리) | — | 중복·누락·건수 불일치·무응답이면 policy가 가입 문서 목록을 발급하지 않고 다시 시도하게 함 | F-TNT-10 E2 |

- 무응답 처리: policy가 목록을 발급하지 않는다(Policy API 명세서의 API-POL-04).

```http
GET /internal/tenant/selectable-tenants HTTP/1.1
X-Internal-Service: policy
X-Internal-Token: <internal-token>
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632604
```

```json
{
  "data": {
    "totalCount": 1,
    "tenants": [
      { "tenantId": "001", "tenantName": "가람시" }
    ],
    "checkedAt": "2026-12-19T12:00:00+09:00"
  }
}
```

### 3.5 호출하는 상대 API

계약의 원본은 상대 문서다. 여기서는 쓰는 목적과 무응답 처리만 적는다. 상대의 값이 tenant의 값과 다른 곳은 표 아래의 대응표로 바꿔 쓴다.

| 제공 서비스 | 기능 번호와 이름 | 상대 문서 | 쓰는 목적 | 무응답 처리 |
|---|---|---|---|---|
| policy | F-POL-10 지자체 활성화·재개 준비 확인 | [API-POL-17](../policy/Policy_API명세서.md#api-pol-17) | S1 점검의 운영 정책·이용권 상품(API-TNT-04·05·08·20·21). `hasCurrentPolicy`, `currentVersionId`, `sellingProductCount`(1~20). 전환 지역은 `importStatus=CONFIRMED`, 양수 `sourceRevision`, 유효한 `confirmedVersionId`가 모두 필요하다. 이후 일반 변경으로 현재 버전과 확정 버전이 다를 수 있다 | 5초 안에 답이 없거나 404·503을 받으면 운영 정책과 이용권 상품 모두 `UNKNOWN`(확인 불가). 200 응답에서 시행 중인 정책이 없으면 운영 정책은 `NOT_MET`(미충족). 단, 최초 활성화 때 전환 대상 여부가 불명이면 운영 정책은 `UNKNOWN`. 판매 중인 상품이 0개 또는 21개 이상이면 이용권 상품은 `NOT_MET`. 어느 경우든 점검 미통과(S1 3~4단계) |
| 지역 station | F-STN-07 Tenant 활성화·재개 점검 응답 | [API-STN-14](../station/Station_API명세서.md#api-stn-14) | S1 점검의 대여소·자전거. `operatingStationCount`, `availableStationCount`가 각각 1 이상이면 충족. `X-Tenant-ID`에 대상 번호 | 5초 안에 답이 없거나 값이 null이면 그 항목을 `UNKNOWN`으로 |
| account | F-ACC-22 사용 중인 배송기사 수 제공 | [API-ACC-58](../account/Account_API명세서.md#api-acc-58) | S1 점검의 배송기사. `GET /internal/account/tenants/{tenantId}/active-driver-count`의 `activeDriverCount`가 1 이상이면 충족 | 5초 안에 답이 없거나 404 `ACC_TENANT_NOT_FOUND`(계정 발급 이력이 없는 번호)면 `UNKNOWN`으로. 0명으로 보지 않음 |
| 지역 integration | F-ITG-08 기관별 자료 표준화와 임시 보관(최신 검증 결과 조회) | [API-ITG-08](../integration/Integration_API명세서.md#api-itg-08) | 최초 활성화의 S1 점검. 제출 직전(API-TNT-05)과 수락 직전(API-TNT-21)에 한 번씩 직접 묻고, 미리 점검·상세에서는 참고용. `READY`는 충족, `NOT_APPLICABLE`은 대상 없음(통과), `CHECKING`·`HELD`는 미충족, `UNKNOWN`은 확인 불가. 다만 제출 직전과 미리 점검에서는 `CHECKING`·`ROSTER_ONLY`(계정 사전 등록 완료)도 충족으로 본다(D-TNT-54). 수락은 `READY`만 | 5초 안에 답이 없으면 `UNKNOWN`으로. 저장해 둔 결과로 대신하지 않음 |
| account | F-ACC-18 지자체 MASTER 발급 | [API-ACC-55](../account/Account_API명세서.md#api-acc-55) | API-TNT-18. `POST /internal/account/tenant-masters`에 `tenantId`, `managerName`, `requesterId`(`X-User-ID`)를 보냄. `Idempotency-Key` 없음. 지자체 번호마다 한 계정 | 생성 여부를 모르면 발급 결과 미확인(`UNKNOWN`)으로 두고 중앙 MASTER가 같은 API로 다시 요청(F-TNT-16 E3). 자동으로 다시 부르지 않음 |
| 지역 rental | F-RNT-29 정리 전 남은 대여 수 조회 | [API-RNT-43](../rental/Rent_API명세서.md#api-rnt-43) | F-TNT-12 정리 확인. `endAppliedNo`에 종료 적용 번호. `isEndReflected`가 참이고 `remainingCount`가 0이어야 통과 | 3초 안에 답이 없거나 값이 빠지면 그 번호만 보류(E3). 다음 날 다시 |
| 지역 field-ops | F-FOP-10 배송기사 중지 잠금 및 지자체 운영 종료 정리 | [API-FOP-36](../field-ops/FieldOps_API명세서.md#api-fop-36) | F-TNT-12 정리 확인. `endAppliedNo`에 종료 적용 번호. `isEndReflected`가 참이고 `remainingTotal`이 0이어야 통과 | 위와 같음 |
| 지역 report | F-RPT-08 지자체 운영 종료 반영 및 정리 확인 조회 | [API-RPT-15](../report/Report_API명세서.md#api-rpt-15) | F-TNT-12 정리 확인. `endAppliedNo`에 종료 적용 번호. `isEndReflected`가 참이고 `openReportCount`와 `pendingIntakeCount`가 모두 0이어야 통과(Report D-RPT-24) | 위와 같음 |
| statistics | F-STT-04 일 1회 실제 기록 대조 · 보정 | [API-STT-03](../statistics/Statistics_API명세서.md#api-stt-03) | F-TNT-12 정리 확인의 철거 전 마감 대조 증빙(D-TNT-51). `GET /internal/statistics/recon-scopes/{tenantId}`에 이전 지자체 번호. `sources`의 `RENTAL`이 `scopeStatus=COMPLETED`이고 `isAllCompleted=true`일 때만 `decommission_check_history`의 `STATISTICS / RENTAL`에 `PASS` 기록. `FIELD_OPS` 증빙은 요구하거나 대신 만들지 않음 | `RENTAL` 누락, `ACTIVE`(마감 표시만 받은 경우 포함), `NO_RESPONSE`, 조회 실패 시 철거 보류. 다음 날 재확인. 정리 완료와 신규 등록은 기다리지 않음 |
| mileage | F-MIL-12 적립 대조 | [API-MIL-15](../mileage/Mileage_API명세서.md#api-mil-15) | F-TNT-12 정리 확인의 철거 전 마감 대조 증빙(D-TNT-51). `GET /internal/mileage/recon-scopes/{tenantId}`에 이전 지자체 번호. 마일리지 적립의 '마감 날짜까지 대조 완료'. `isCompleted`가 참일 때만 `MILEAGE / MILEAGE`에 `PASS`. `scopeStatus`가 `NO_RESPONSE`면 완료가 아님(API-STT-03과 같은 값) | 미완료·조회 실패 시 철거 보류. 다음 날 재확인. 정리 완료와 신규 등록은 기다리지 않음 |
| integration | F-ITG-11 철거 전 결과 확인 | [지역 인수 증빙 조회 제안](../integration/Integration_API명세서.md#itg-proof-api) | 원래 지자체·실제 종료 적용 번호로 미인수·검증 대기까지 포함한 계정 대상 전체와 최신 명단 검증 결과 조회. 번호·경로는 제공자와 협의 | 불완전하면 경로 전환·철거 보류 |
| account | F-ACC-29 P3 | [API-ACC-77](../account/Account_API명세서.md#api-acc-77) | GET `/internal/account/migrations/handover-proofs`로 같은 종료 건의 인수 기록과 명단 검증 결과 조회(연동 제안) | 위와 같음 |
| integration | F-ITG-11 미확정 목록 | [API-ITG-10](../integration/Integration_API명세서.md#api-itg-10) | 계정 인수와 분리해 기존 서비스 결제를 포함한 [업무별 요청 번호와 건수](#tnt-migration-readback) 확인. 전달 규격은 제안 | 누락 시 전환·철거 보류 |
| billing | F-BIL-23 이용권 승계 | [API-BIL-25](../billing/Billing_API명세서.md#api-bil-25) | POST `/internal/billing/succession-result-queries` · 저장 결과만 조회 | 철거 뒤에도 조회 가능 · 철거 전 검증 실패 시 보류 |
| mileage | F-MIL-13 마일리지 최초 이관·정정 | [API-MIL-14](../mileage/Mileage_API명세서.md#api-mil-14) | POST `/internal/mileage/migration-result-queries` · 저장 결과만 조회 | 철거 뒤에도 조회 가능 · 철거 전 검증 실패 시 보류 |
| 중앙 rental | F-RNT-34 중앙 이용 내역 반영 | [API-RNT-55 인수 검증 결과 조회](../rental/Rent_API명세서.md#api-rnt-55) | GET `/internal/rental-history/handovers/{prevTenantId}` | [중앙 인수 검증 확인](#tnt-rental-check) 실패 시 철거 보류 |
| 지역 rental | F-RNT-35 과거 대여 | [API-RNT-45](../rental/Rent_API명세서.md#api-rnt-45) | POST `/internal/rental/migrated-rentals/result-queries` · 저장 결과만 조회 | 철거 전에만 조회 가능 · 철거 전 검증 실패 시 보류 |
| payment | F-PAY-10 기존 서비스 결제 저장 | [API-PAY-16](../payment/Payment_API명세서.md#api-pay-16) | POST `/internal/payment/migrated-payments/result-queries` · 반영 요청 번호로 저장 결과만 조회 | 철거 전 응답 불완전 시 전환·철거 보류 · 철거 뒤 추가 조회는 협의 중 |

<a id="tnt-rental-check"></a>

**F-TNT-12 정리 확인 · 중앙 인수 검증 확인**

- 중앙 호출로 이전 지자체 번호는 경로에만 넣는다. 제한 시간 3초, 요청 내 자동 재시도 0회다. 검증 준비와 승인·재승인 직전에 각각 확인한다. 인프라의 검증 상태·승인 GET에서는 Tenant DB만 읽고, 필요한 기록이 없거나 만료됐거나 최근 Rental 확인에 실패했으면 보류 응답을 마친 뒤 별도로 갱신한다. 같은 종료 건의 중복 요청은 합친다. 주기 작업을 추가하지 않는다(공통 규격 3.2).
- [API-RNT-55](../rental/Rent_API명세서.md#api-rnt-55)의 전환 차수 우선 규칙을 따른다. 검증 시각과 Tenant의 마지막 정상 확인 시각(`rentalCheckedAt`), 인프라 요청 판정 시각(`checkedAt`)은 구분한다. 미통과·미전환·무효화도 정상 확인한 상태로 남기되 철거를 보류한다. 현재 종료 건의 유효한 전환 차수이고 마지막 정상 확인이 한국 날짜로 당일이며 0~10분 전일 때만 대조에 쓴다.
- 200 기록 없음은 0건·전원 탈퇴·미배포로 보지 않는다. 기록 없음, 대상 불일치, 누락·모순, 조회 실패는 구분하고 정상 확인 시각을 갱신하지 않는다. 다음 요청에서 다시 확인할 수 있다. 회원·대여 번호, 인증정보와 응답 원문은 저장하거나 로그에 남기지 않는다.

**API-ACC-55의 결과를 API-TNT-18로 옮기는 대응**

| API-ACC-55 | API-TNT-18 | 발급 상태 |
|---|---|---|
| 200 `result = ISSUED` | 200 `result = CREATED`. `loginId`, `temporaryPassword`, `temporaryExpiresAt`을 그대로 전달 | `ISSUED` |
| 200 `result = ALREADY_EXISTS` | 200 `result = EXISTING`. `loginId`만 전달 | `ISSUED` |
| 400 `ACC_MANAGER_NAME_INVALID` | 400 `TNT_MANAGER_NAME_REJECTED` | 그대로(앞선 불명은 `UNKNOWN` 유지) |
| 403 `ACC_REQUESTER_INVALID` | 403 `TNT_FORBIDDEN` | 그대로 |
| 409 `ACC_TENANT_ENDED` | 409 `TNT_ISSUANCE_NOT_ALLOWED` | 그대로 |
| 400 `ACC_INVALID_REQUEST`, 무응답, 5xx | 200 `result = UNKNOWN` | `UNKNOWN` |

account의 `accountId`는 응답에 싣지 않고 작업 이력의 결과 요약에만 남긴다.

**F-TNT-12 정리 확인과 계정 증빙 대조**

- 정리 확인의 세 조회는 종료 적용 번호를 함께 보내 '종료 반영'을 확인한다. 미반영이면 0건이어도 통과로 보지 않는다(F-TNT-12 E2).
- 등록 취소(준비 이력 없는 종료)는 세 조회를 하지 않는다(F-TNT-12).
- API-STT-03·API-MIL-15는 정리 완료 뒤 조회한다(D-TNT-51). 각 대상의 조회를 시작할 때 시도 번호(`check_id`)를 발급한다. 두 API 모두 응답의 `closingDate`가 실제 정리 완료일(KST)과 일치하고 대조가 완료돼야 해당 시도에 `PASS`를 기록한다. 어느 한쪽이라도 최신 시도(대상별 최대 `check_id`)에서 완료를 확인하지 못하면 이전 `PASS`를 쓰지 않고 철거를 보류한 뒤 다음 날 다시 확인한다. 정리 확인(`moduta.tenant.cleanup-check-cron`)과 증빙 재조회(`moduta.tenant.cutoff-verification-cron`)를 분리한다. 후자는 정리 완료 시각을 갱신하지 않는다. 미배포를 입증한 경우를 제외하고 중앙 상세 인수와 전환은 지역 rental 운영 작업이 [API-RNT-53](../rental/Rent_API명세서.md#api-rnt-53)·[54](../rental/Rent_API명세서.md#api-rnt-54)로 기록한다. [API-TNT-35](#api-tnt-35)의 판정 근거와 [EV-INF-04](#gateway-evidence)의 실제 조회 결과를 대조한다.
- F-TNT-12에서 tenant가 계정 증빙 제공자 integration과 account를 각각 직접 조회한다. 공통 내부 인증과 추적 번호, `X-Internal-Service: tenant`, 원래 `X-Tenant-ID`와 `endAppliedNo`(실제 종료 적용 번호)를 사용한다. 3초 무응답·부분 응답·종료 번호 불일치는 보류한다. 제공자는 자체 기록만 읽는다. [API-ACC-63](../account/Account_API명세서.md#api-acc-63) 인수와 [API-ACC-78](../account/Account_API명세서.md#api-acc-78) 명단 전송은 integration이 수행한다.
- 양쪽의 지역·종료 번호·기관과 이관 범위(`legacyOrgId`, `migrationRef`) 집합을 확인한다. 각 범위에서 `totalCount`(10진 문자열), 배열 길이와 중복 없는 `accountRequestId` 집합이 같아야 한다. 인수 0건도 양쪽 모두 명시한 `"0"`과 빈 배열이 필요하다. 이관 자체가 없는 경우는 두 곳 모두 범위 없음이 확인되어야 한다.
- 각 번호의 `handoverRef`와 `receivedAt`이 일치하고 지역 `lookupVerifiedAt`이 인수 시각 이상이어야 한다. account에서만 `isTakenOver=true`와 [API-ACC-77](../account/Account_API명세서.md#api-acc-77)이 반환한 최초 인수 당시의 `storedResult`(WAITING·CREATED·LINKED·HELD·REJECTED·CLOSED·NONE)를 확인한다. `WAITING`과 `NONE`도 증빙이 맞으면 인수 건수에 포함하되 계정 등록·회원 이관 성공에서 제외한다.
- 인수 건수와 별도로 각 범위의 최신 `guidance.listVersion`과 `guidance.totalCount`가 일치하고 양쪽 `guidance.isVerified`가 모두 true여야 한다. 미수신은 0건이 아니다. 누락·중복·상충·변경 시 경로 전환과 철거를 멈추고 재검증한다. 계정 요청 번호 목록을 tenant에 보존하지 않는다. 마감 대조·보존·중앙 조회와 두 Gateway 검증 후 인프라 담당자가 최종 확인한다.

<a id="tnt-migration-readback"></a>

**F-TNT-12 미확정 이관 결과 직접 조회**(D-TNT-49, 공통 설계 10.1·10.4)

- 정리 완료와 F-ITG-11 대조가 끝나면 Gateway 전환 전에 실행한다. 지역 integration은 운영 종료 전에 전송한 건 중 저장 결과가 미확정인 건의 요청 번호를 tenant에 넘긴다. 원 지자체·실제 종료 적용 번호별로 기관·이관·업무·목록 버전·전체 건수와 요청 번호 목록을 받는 방식은 제안이다. 명시적 0건은 빈 목록과 함께 증빙을 남긴다. 미수신은 전환 보류다.
- 운영 종료 적용 확정 때 integration이 ‘미전송 종료’로 닫고 파기한 첫 로그인 대기 회원의 보관 자료는 보낸 요청이 없어 미확정 목록과 저장 결과 조회의 대상이 아니다(D-TNT-56). 전환과 철거를 막지 않으며, tenant는 integration이 준 기관·이관별 건수만 READBACK 증빙에 적는다. 건수는 [API-ITG-10](../integration/Integration_API명세서.md#api-itg-10)의 `scopes[].tenantEndedUnsentCount`(안)로 받는다. 이름은 integration과 맞춘다([7장](#7-미정)).
- 네 API 모두 읽기 전용 POST다. 공통 내부 인증과 추적 번호, `X-Internal-Service: tenant`, 원 지자체 3자리 `X-Tenant-ID`와 같은 본문 `tenantId`를 쓴다. 종료 번호와 목록 버전은 대조에만 사용한다. 업무별로 중복 없이 1~100건씩 나눈다(상한 제안). integration과 같은 응답을 받는다.

| 대상 | 요청 배열 | 응답 번호 | 결과 필드 | 허용 코드 |
|---|---|---|---|---|
| [API-BIL-25](../billing/Billing_API명세서.md#api-bil-25) 이용권 승계 | `successionRequestIds` | `data[].successionRequestId` | `outcome` | STORED · WITHDRAWING · REJECTED · HELD · NOT_FOUND |
| [API-MIL-14](../mileage/Mileage_API명세서.md#api-mil-14) 마일리지 최초 이관·정정 | `requestIds` | `data.results[].requestId` | `result` | STORED · APPLIED · REJECTED · HELD · PROCESSING · NOT_FOUND |
| [API-RNT-45](../rental/Rent_API명세서.md#api-rnt-45) 과거 대여 | `reflectRequestIds` | `data.items[].reflectRequestId` | `outcome` | SAVED · LINKED · REJECTED · NONE |
| [API-PAY-16](../payment/Payment_API명세서.md#api-pay-16) 기존 서비스 결제 | `reflectRequestIds` | `data.items[].reflectRequestId` | `outcome` | SAVED · NONE |

- mileage는 `requestType`을 MIGRATION(반영 요청 번호)과 ADJUSTMENT(정정 요청 번호)로 나눠 보내고 `data.requestType`을 확인한다. 최초 이관 성공은 STORED, 정정 성공은 APPLIED다. billing의 STORED는 최초 저장을 뜻한다. rental의 SAVED와 LINKED는 저장과 기존 이력 연결을 구분한다.
- 기존 서비스 결제는 tenant가 integration에서 받은 반영 요청 번호로 API-PAY-16만 호출한다. 운영 종료 뒤에는 integration도 API-PAY-15로 새로 보내거나 다시 보내지 않는다. `SAVED`는 저장 확인, `NONE`은 조회 시점에 해당 지자체·번호로 저장된 기록이 없다는 뜻이다.
- 제공자 규격상 유효한 REJECTED는 거절로 남긴다. HELD·WITHDRAWING·PROCESSING·NOT_FOUND·NONE은 조회 시점의 결과로만 남기고 이관 완료나 최종 미등록으로 집계하지 않는다. 번호마다 유효한 결과를 확보하면 증빙 검증은 통과할 수 있다. 무응답을 NONE이나 NOT_FOUND로 바꾸지 않는다.
- 전체 건수와 요청·응답 번호 집합을 대조한다. 중복·누락·추가 번호, 요청 종류 불일치, 알 수 없는 코드, 3초 무응답은 전환·철거를 보류한다. 실패 범위만 다시 조회한다. 최종 확인 전에 대상이나 근거가 바뀌면 해당 범위의 최신 목록으로 재검증한다. 원 등록·승계·정정을 재실행하지 않는다.
- `decommission_check_history`에 READBACK 시도별로 증빙 참조를 남긴다. 증빙의 공통 항목은 원 지자체·실제 종료 적용 번호·기관·이관·서비스·업무·목록 버전·건수, 각 행은 요청 번호·원래 결과 코드·조회 시각이다. 회원 원문, 대여 상세, 결제 상세(`saved`)와 응답 전문은 제외한다. 인프라 최종 확인 전에 증빙을 다시 읽을 수 있어야 한다. 보존 기한과 접근 권한은 협의한다.
- 철거 뒤 API-RNT-45 호출은 금지한다. 마지막 증빙과 보존된 중앙 대여 상세를 이용한다. API-BIL-25·API-MIL-14는 기존 지역 번호로 추가 조회할 수 있으며 철거 당시 증빙을 덮어쓰지 않는다.
- 철거 뒤 API-PAY-16 추가 조회는 payment와 협의 중이다. 합의 전에는 철거 뒤에 호출하지 않는다. 허용되면 tenant가 원래 지자체 번호와 철거 때 확인한 반영 요청 번호로만 조회한다. `NONE`이 `SAVED`로 바뀌어도 철거 당시 `READBACK` 증빙을 덮어쓰지 않는다.

**인프라 연동**

- 배포·철거 요청은 [EV-TNT-06](#ev-tnt-06), 결과는 [EV-INF-01](#ev-inf-01)로 주고받는다. [장애 해소](#deployment-recovered)와 [배포 중단](#deployment-cancellation)은 각각 별도 이벤트다. 실행 전에는 [배포 유효성](#deployment-eligibility)을 확인한다.

<a id="deployment-eligibility" name="deployment-eligibility"></a>
<a id="api-tnt-33"></a>

### 3.6 API-TNT-33 배포 유효성 확인 (F-TNT-17 지역 서비스 배포 결과 반영)

- GET `/internal/tenant/tenants/{tenantId}/deployment-jobs/{jobId}/eligibility` · 인프라 전용. 배포 실행과 재시도 직전에 매번 조회한다.
- **API-TNT-33~35 공통** · [공통 API·DB 규격 3.2](../공통_API·DB규격.md#32-규칙)에 따라 `infra-ops`의 `infra-deployer`만 `tenant.central:8080`으로 호출한다. 세 GET에만 `@AllowedCallers(INFRA)`를 적용한다. 인증 단위는 `infra.central`이다. `X-Internal-Service: infra`, `X-Internal-Token`, `X-Request-ID`(영숫자·점·밑줄·콜론·하이픈 1~80자)가 필수다. `X-Tenant-ID`는 보내지 않는다.
- 요청 본문·쿼리는 없다. 경로의 `tenantId`는 세 자리 문자열(001~999), API-TNT-33·34의 `jobId`는 EV-TNT-06의 해당 작업 번호다. HTTP 200은 최상위 `data`만 담고 아래 예시의 **키를 모두 유지**한다. 경로에 있는 번호는 요청값이고 `checkedAt`은 이번 판정 시각(ISO 8601, `+09:00`)이다. API-TNT-33·34의 업무상 거절도 200이며 판정은 JSON 불리언, 허용 시 `reasonCode`는 null이다.

| 세 GET의 오류·예외 | 인프라 처리 |
|---|---|
| 403 `TNT_CALLER_DENIED` 인증 실패·권한 위반, 요청 번호 누락·오류 또는 지자체 헤더 동봉 | 보류하고 인증·호출 설정 복구 후 새로 확인 |
| 404 `TNT_TENANT_NOT_FOUND` 미등록 지자체 | 보류하고 지자체와 작업 정보 확인 |
| DB 조회 장애 등 5xx, 통신 오류, 시간 초과 | 작업 없음으로 간주하지 않고 보류. 3초를 넘긴 성공도 폐기 |
| 필드 누락·추가, 잘못된 타입·식별자·시각, 미등록 사유 | 실행하지 않고 원인 확인 |

응답 제한은 3초이며 한 요청 안의 자동 재시도는 0회다. 조건 해소 후 별도 요청으로 현재 상태를 다시 조회한다. 이전 성공 응답을 재사용하지 않는다. Kafka 재시도와 EV-TNT-08은 별도 절차다.

**API-TNT-33 입력과 조회 오류** · 작업 번호는 [인프라 검증 기준](https://github.com/MoDuTa/infra/blob/develop/scripts/gitops/tenant_events.py)에 맞춰 영문 대소문자·숫자·밑줄·하이픈 1~40자를 받는다. 지자체 번호나 작업 번호 형식 오류는 400 `TNT_INVALID_INPUT`, DB 조회 실패는 503 `TNT_SOURCE_UNAVAILABLE`로 답한다.

**배포 판정** · 지자체와 현재 작업을 같은 시점에 읽는다. 현재 `DEPLOY`·`WAITING`이고 중단·등록 취소·운영 종료·철거 대상이 아닐 때만 허용한다. `jobStatus`는 보내지 않는다. 아래 순서에서 처음 해당하는 사유 하나를 반환한다.

| 순위 | `isExecutable=false`의 사유 | 조건 |
|---|---|---|
| 1 | `JOB_MISMATCH` | 등록된 지자체에 현재 배포 작업이 없거나 요청과 다름. 없으면 `currentJobId=null`, 있으면 해당 지자체의 현재 작업 번호만 표시 |
| 2 | `JOB_NOT_WAITING` | 현재 배포 작업이 결과 대기 상태가 아님 |
| 3 | `TENANT_ENDED` | 등록 취소·운영 종료 또는 철거 대상. 유효한 종료 예정 시각이 지났으면 적용 처리 전에도 차단 |
| 4 | `DEPLOYMENT_CANCELLED` | 해당 배포 중단 요청 또는 중단 기록 |

```json
{
  "data": {
    "tenantId": "001",
    "jobId": "0193d4e7-1da0-7fa4-a501-f4c7b1632502",
    "currentJobId": "0193d4e7-1da0-7fa4-a501-f4c7b1632502",
    "isExecutable": true,
    "reasonCode": null,
    "checkedAt": "2027-01-06T10:00:00+09:00"
  }
}
```

등록된 지자체에 현재 배포 작업이 없는 예시다.

```json
{"data":{"tenantId":"001","jobId":"0193d4e7-1da0-7fa4-a501-f4c7b1632502","currentJobId":null,"isExecutable":false,"reasonCode":"JOB_MISMATCH","checkedAt":"2027-01-06T10:01:00+09:00"}}
```

인프라는 요청 대상과 두 작업 번호가 일치하고 `isExecutable=true`, 사유 null이며 자체 차단 기록이 없을 때만 실행한다. API-TNT-33·34에서 `JOB_MISMATCH`이면 이전 작업을 중단하고 다른 작업으로 바꿔 실행하지 않는다. 나머지 거절은 보류한다. 배포 중단은 해당 작업, 철거 요청은 해당 지자체 전체의 배포를 차단한다. 철거 실패·완료 후에도 차단을 유지하며 조회 뒤 중단도 반영하도록 GitOps 변경까지 같은 지자체의 작업 순서를 제어한다.

<a id="api-tnt-34"></a>

### 3.7 API-TNT-34 철거 승인 확인 (F-TNT-12 정리 확인)

GET `/internal/tenant/tenants/{tenantId}/teardown-jobs/{jobId}/approval` · 삭제 직전마다 [공통 호출·오류 기준](#api-tnt-33)을 적용한다. 조회 자체는 승인하거나 새 작업을 만들지 않는다. 이전 응답을 재사용하지 않도록 `Cache-Control: no-store`를 보낸다.

**Tenant 승인 작업(안)** · 별도 실행하는 `TeardownApplication`에서 인프라 최종 확인 뒤 독립 관측 자료를 대조한다. `OBSERVE`는 새 작업만 승인하고 기존 작업에는 대조 결과만 남긴다. `REAPPROVE`는 기존 작업 번호와 새 증빙 번호를 명시하고 같은 종료 건·차수의 관측 대조가 통과한 경우에만 승인 이력을 추가한다. 두 경우 모두 승인 직전에 API-RNT-55를 새로 확인하고 [선행 증빙](Tenant_ERD.md#314-teardown_approval)을 다시 읽는다. 외부 API를 추가하지 않는다. 독립 자료의 전달·실행 권한 합의 전에는 운영 작업을 활성화하지 않는다.

- 작업 인자는 순서대로 `OBSERVE 지자체번호 증빙번호` 또는 `REAPPROVE 지자체번호 증빙번호 기존작업번호`다. 일반 서비스에는 실행기를 등록하지 않는다. 별도 작업은 HTTP 서버·주기 작업·Kafka 송수신을 끄고 아웃박스까지만 기록한다.
- `OBSERVE`가 정상 종료되면 결과 코드 한 건을 기록한다. `APPROVED`는 최초 승인, `EXISTING_JOB`은 기존 작업에 대한 관측 대조만 완료, `MISMATCH`는 관측 불일치로 해당 증빙 재사용 금지, `HELD`는 완료 증빙 미도착·Rental 무응답 등 그 밖의 보류다. 관측 자료·증빙 번호·응답·예외 원문은 결과 로그에 넣지 않는다. 종료 코드로 승인을 판단하지 않는다.
- `moduta.tenant.teardown-observation`(기본 미설정)은 별도로 수집한 읽기 전용 JSON 파일 위치다. `key`(tenantId·endAppliedNo·evidenceId·verifyRound), `observationId`, `approvedVersion`, `results`(두 Pod 관측), `verifiedAt`을 받는다. EV-INF-04를 복사한 자료나 인증정보를 받지 않는다. EV-INF-04 미도착 시 저장된 완료가 생긴 뒤 다시 대조한다. 관측 불일치가 기록되면 같은 증빙으로 재시도하지 않는다. 실환경의 수집·접근 통제는 인프라와 합의할 항목이다.

```json
{
  "data": {
    "tenantId": "001",
    "jobId": "0193d4e7-1da0-7fa4-a501-f4c7b1632503",
    "isApproved": true,
    "evidenceId": "evidence-example-001",
    "endAppliedNo": 5,
    "verifyRound": 2,
    "reasonCode": null,
    "checkedAt": "2027-01-15T15:00:00+09:00"
  }
}
```

`endAppliedNo`와 `verifyRound`는 실제 종료 적용 번호와 검증 차수(정수), `evidenceId`는 승인한 증빙 번호(문자열)다. 승인 시 [미배포](#api-tnt-35)만 `verifyRound`를 명시적 null로 둔다. 유형·미배포 증빙 번호는 검증 상태 조회와 보유 증빙으로 대조하며 이 응답은 8개 키를 유지한다. **모든 미승인 응답에서 세 키의 값은 명시적 null**이다. 아래 순서에서 처음 해당하는 사유 하나를 반환한다.

| 순위 | `isApproved=false`의 사유 | 조건 |
|---|---|---|
| 1 | `JOB_MISMATCH` | 해당 지자체의 현재 철거 작업과 불일치 |
| 2 | `JOB_NOT_WAITING` | 현재 작업이 완료·실패 등 결과 대기가 아닌 상태 |
| 3 | `REAPPROVAL_REQUIRED` | 새 유효 증빙이 있으나 이 작업에 명시적으로 재승인하지 않음 |
| 4 | `EVIDENCE_INVALIDATED` | 승인 근거가 무효화됐고 대체 증빙이 없음 |
| 5 | `EVIDENCE_MISSING` | 철거 건의 검증 증빙 자체가 없음 |
| 6 | `TEARDOWN_CONDITIONS_NOT_MET` | 정리·마감 대조·인계·보존·유형별 근거 등 미충족. 필요한 Rental 기록 없음·조회 실패·시각 모순·상태 불명 포함 |
| 7 | `RENTAL_CHECK_STALE` | 1~6에 해당하지 않고 필요한 Rental 확인 기록의 유효기간만 지남. 증빙·차수는 유지 |

**재승인 대기 중의 현행 동작** · 승인한 A가 무효화되고 같은 차수의 B를 대조한 경우, Rental 확인이 한국 날짜 기준 같은 날 10분 이내이면 `REAPPROVAL_REQUIRED`다. 10분을 넘기거나 한국 자정을 지나면 B가 남아 있어도 현재 구현은 `EVIDENCE_INVALIDATED`를 반환한다. 갱신에 실패해도 같은 사유를 유지한다. 갱신에 성공해 B가 다시 유효하면 명시적 재승인 전까지 `REAPPROVAL_REQUIRED`로 돌아간다. 단순 만료 때도 재승인 필요를 우선할지는 [#835](https://github.com/MoDuTa/backend/issues/835)에서 인프라와 협의한다.

```json
{"data":{"tenantId":"001","jobId":"0193d4e7-1da0-7fa4-a501-f4c7b1632503","isApproved":false,"evidenceId":null,"endAppliedNo":null,"verifyRound":null,"reasonCode":"EVIDENCE_INVALIDATED","checkedAt":"2027-01-15T15:01:00+09:00"}}
```

삭제 직전 인프라는 작업과 유효 증빙 번호를 고정하고 [API-TNT-35](#api-tnt-35) → API-TNT-34 → 최신 증빙·실제 두 Pod 순으로 대조한다. 지자체·종료 적용 번호·유형·차수·미배포 참조·작업 번호를 각 응답과 보유 자료에서 맞춘다. 명시적 승인과 사유 null, 최초·승인·최종 증빙 번호 일치, 실제 UID·승인 설정 일치가 모두 필요하다. 같은 차수라도 증빙이 교체되면 이전 승인을 폐기한다. 무효화 통지 실패·실제 상태 불명 시 보류한다. 삭제 전 무효화된 작업은 기존 `jobId`와 `WAITING`을 유지하고 새 증빙으로 명시적 재승인을 받는다. 조건을 회복하면 첫 GET부터 다시 확인한다.

초기 연동에서는 API-TNT-34의 `checkedAt`부터 30초 이내에 삭제를 시작한다. 그 전에 한국 날짜가 바뀌거나 필요한 Rental 확인 기록이 만료되거나 작업·증빙·Pod·설정이 바뀌어도 승인을 폐기한다.

**철거 실패 확정** · 현재 철거 작업에 [EV-INF-01](#ev-inf-01)의 `FAILED`를 반영한 뒤에는 새 증빙이 있어도 `JOB_NOT_WAITING`으로 거절한다. 최초 결과를 유지하고 추가 삭제를 보류한다. 인프라 담당자가 실제 자원과 작업 이력을 대조한다. [EV-TNT-08](#ev-tnt-08)은 결과만 재요청하므로 실패 복구에 쓰지 않는다.

<a id="api-tnt-35"></a>

### 3.8 API-TNT-35 Gateway 검증 상태 조회 (F-TNT-12 정리 확인)

GET `/internal/tenant/tenants/{tenantId}/gateway-verification` · 인프라가 Gateway 검증·재검증 전과 실제 삭제 직전에 호출한다. [공통 호출·오류 기준](#api-tnt-33)을 적용한다. 지자체 번호 형식 오류는 400 `TNT_INVALID_INPUT`, 미등록은 404 `TNT_TENANT_NOT_FOUND`, DB 조회 장애는 503 `TNT_SOURCE_UNAVAILABLE`이다.

HTTP 200의 `data`에는 다음 11개 키를 모두 넣는다. 최초 확인 전에도 요청한 지자체 번호(`tenantId`)와 판정 시각, 이미 확정된 값은 유지한다. 나머지는 명시적 null이다. 키 누락이나 null을 false로 해석하지 않는다.

| 키 | 형식과 의미 |
|---|---|
| `tenantId`, `endAppliedNo` | 세 자리 지자체 번호, 현재 실제 종료 적용 번호(정수, 미확정 시 null) |
| `verifyRound`, `verificationType` | 실제 검증 차수(정수), 아래 유형(문자열). 미판정 값은 null, 미배포는 차수 null |
| `hasLinkedRides`, `hasViewableRides` | 마지막 정상 확인 당시 회원 연결·시민 상세 조회 가능 여부(불리언). 미확인·미배포는 null |
| `historyAccessChanged`, `affectedEvidenceId` | 기존 증빙 대비 조회 가능 상태 변경 여부(불리언, 미판정 시 null), 무효화 대상 증빙 번호(문자열, 대상 없으면 null). 현재 승인 번호는 API-TNT-34로 확인 |
| `deploymentEvidenceId` | 미배포 증빙 번호(문자열). 미배포를 확인한 경우에만 필수, 그 외 null |
| `rentalCheckedAt`, `checkedAt` | Tenant가 Rental을 마지막으로 정상 확인한 시각(미확인·미배포는 null), 이번 판정 시각. 모두 ISO 8601 한국 시간대(`+09:00`) |

**최초 Rental 확인 전** · 유형과 조회 가능 상태 변경 여부가 미판정이므로 명시적 null로 답한다.

```json
{"data":{"tenantId":"001","endAppliedNo":7,"verifyRound":null,"verificationType":null,"hasLinkedRides":null,"hasViewableRides":null,"historyAccessChanged":null,"affectedEvidenceId":null,"deploymentEvidenceId":null,"rentalCheckedAt":null,"checkedAt":"2027-01-15T14:00:00+09:00"}}
```

**첫 Gateway 검증 전 응답 예시(안)** · Rental 정상 확인과 유형 판정을 마쳤고 비교할 기존 증빙만 없는 경우다. 이때 변경 여부는 false, 무효화 대상은 null로 두는 안이며 [인프라 합의 전까지 미정](#7-미정)이다.

```json
{"data":{"tenantId":"001","endAppliedNo":7,"verifyRound":2,"verificationType":"WITH_HISTORY","hasLinkedRides":true,"hasViewableRides":true,"historyAccessChanged":false,"affectedEvidenceId":null,"deploymentEvidenceId":null,"rentalCheckedAt":"2027-01-15T14:01:00+09:00","checkedAt":"2027-01-15T14:02:00+09:00"}}
```

**유형 판정과 중앙 상세 기대값** · 미배포 외에는 [API-RNT-55 인수 검증 결과 조회](../rental/Rent_API명세서.md#api-rnt-55)로 이전 지자체·현재 종료 건·실제 차수, 검증 통과·무효화 없음·전환 완료를 대조한다. 원본과 인수 건수 일치, 누락·불일치 0건, [권한별 검증](../rental/Rent_API명세서.md#api-rnt-53) 성공이 필요하다. 검증 당시 조회 결과와 요청 시점의 두 상태값을 구분한다. 두 Pod에서 각각 중앙 rental이 실제로 처리한 상태와 업무 코드를 확인한다.

| 유형 | 회원 연결 / 시민 상세 | 추가 근거 | HTTP / 업무 코드 |
|---|---|---|---|
| `WITH_HISTORY` | true / true | 같은 시민의 동일한 본인 이력. 최종 승인 전 [동일 건 재조회](../gateway/Gateway_API명세서.md#gateway-checks) | 200 / null |
| `ZERO_HISTORY` | false / false | 원본·인수 모두 0건. 두 관리자 빈 목록과 세 권한의 미존재 상세 확인 | 404 / `RNT_RIDE_NOT_FOUND` |
| `WITHDRAWN_ONLY` | false / false | 원본 1건 이상, 전원 탈퇴 검증 당시 시민 조회 성공·0건과 두 관리자 실조회 성공. 마지막 연결이 나중에 끊기면 원복 후 새 차수 검증·전환 필수 | 404 / `RNT_RIDE_NOT_FOUND` |
| `EXPIRED_ONLY` | true / false | 원본 1건 이상, 연결된 건이 모두 1년 경과, 두 관리자 실조회 성공. 내부 시민 조회에는 1년 제한이 없어 0건을 요구하지 않음 | 404 / `RNT_RIDE_NOT_FOUND` |
| `NEVER_DEPLOYED` | null / null | [등록 취소·미배포 증빙](Tenant_기능명세서.md#tnt-gateway-proof) 필수. 인수·전환·Rental 확인 기록을 만들지 않음 | 409 / `RNT_DETAIL_NOT_SWITCHED` |

404·409는 경로 전달만 입증한다. 기록 없음·필드 누락·모순·조회 장애·독립 근거 불명은 보류한다. 조회 가능 상태가 바뀌면 해당 증빙을 승인에서 제외한다. 이 GET은 승인하거나 증빙을 무효화하지 않는다.

**비교할 증빙(안)** · 같은 지자체·종료 적용 번호·실제 차수에서 무효화되지 않은 완료 증빙 중 최종 확인 시각이 가장 늦은 건을 비교한다. 최신 시각의 증빙이 여럿이거나 시각이 미래이면 보류한다. 증빙과 판정 유형이 다른데 증빙이 Rental 확인보다 늦어도 변경을 단정하지 않는다. 조회 가능 상태가 달라졌을 때만 해당 번호를 `affectedEvidenceId`로 답한다. 증빙 저장소 조회 실패는 비교 대상이 없는 경우와 구분해 503으로 답한다. 별도 미배포 증빙을 확인할 수 없으면 등록 취소나 EV-INF-04의 참조 번호만으로 `NEVER_DEPLOYED`를 반환하지 않는다.

**두 철거 GET의 시각과 갱신** · 검증 준비 및 최초 승인·재승인 직전의 새 API-RNT-55 조회는 별도 작업이다. API-TNT-34·35는 요청 중 Tenant DB만 읽는다. 미배포 외에는 같은 한국 날짜이고 정상 확인 후 0~10분 이내여야 한다. 필요한 기록이 없거나 만료됐거나 최근 Rental 확인에 실패했으면 보류 응답을 마친 뒤 별도 작업으로 갱신한다. 최근 확인 실패 시 이전 기록이 10분 이내여도 보류한다. API-TNT-35는 마지막 정상 확인 시각과 당시 두 상태값을 유지하되 현재 유형은 미판정(`verificationType=null`)으로 돌려준다. 단순 만료·장애로 증빙이나 차수를 무효화하지 않는다.

인프라가 이 갱신을 기다릴 때만 최초 호출을 제외하고 5초 간격 최대 3회 새로 조회한다(안). 이후에도 갱신되지 않으면 담당자 확인까지 보류한다. 배포 유효성·일반 통신 장애·시민 상세 재조회에는 적용하지 않는다.

## 4. 보내는 이벤트

봉투는 공통 규격 4.2를 따른다. 봉투의 `eventType`은 이벤트 번호(`EV-TNT-02`)이고 `tenantId`는 대상 지자체 번호다. 업무 변경과 같은 트랜잭션에서 `outbox_event`에 쌓아 보낸다. 컨슈머 그룹은 받는 서비스의 것이다.

| 번호 | 이름 | 토픽 | 메시지 키 | 받는 서비스 |
|---|---|---|---|---|
| [EV-TNT-01](#ev-tnt-01) | 지자체 생성 | `central.tenant.created` | tenantId | policy, statistics |
| [EV-TNT-02](#ev-tnt-02) | 지자체 상태 변경 | `central.tenant.status-changed` | tenantId | 지역 rental, billing, account, policy, 지역 field-ops, 지역 report, 지역 bike, 지역 station, 지역 integration, mileage, statistics, 지역 prediction |
| [EV-TNT-03](#ev-tnt-03) | 지자체 이름 등 기본 정보 변경 | `central.tenant.info-changed` | tenantId | policy, 지역 station, statistics, billing |
| [EV-TNT-04](#ev-tnt-04) | 관리자 알림 요청 | `central.tenant.alert-requested` | causeId | notification |
| [EV-TNT-05](#ev-tnt-05) | 지자체 MASTER 발급 가능(내부 채택 · 공통 설계 제안) | `central.tenant.master-issuable` | causeId | notification |
| [EV-TNT-06](#ev-tnt-06) | 지역 서비스 배포·철거 요청 | `central.tenant.deployment-requested` | tenantId | 인프라 |
| [EV-TNT-07](#deployment-cancellation) | 배포 중단 요청 | `central.tenant.deployment-cancel-requested` | tenantId | 인프라 |
| [EV-TNT-08](#ev-tnt-08) | 철거 결과 재전송 요청 | `central.tenant.deployment-result-resend-requested` | tenantId | 인프라 |
| [EV-COM-01](#ev-com-01) | 운영 경보 요청 | `central.tenant.ops-alert-requested` | causeId | notification(ROOT 운영 채널) |

<a id="ev-tnt-01" name="ev-tnt-01"></a>

### 4.1 EV-TNT-01 지자체 생성

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `central.tenant.created` | tenantId | 1 | F-TNT-01 지자체 등록의 저장과 같은 트랜잭션(API-TNT-13). 지자체마다 한 번 | policy(F-POL-11 신규 지자체 기본 정책 생성), statistics(지자체 추가) |

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| tenantId | string | Y | 지자체 번호 |
| tenantName | string | Y | 이름 |
| infoChangeNo | integer | Y | 정보 변경 번호. 1 |
| operationStatus | string | Y | `REGISTERED` |
| flags | object | Y | 등록 대기의 [판정값](#obj-flags). 모두 거짓 |
| appliedNo | integer | Y | 현재 적용 번호. 1(등록) |
| latestChangeNo | integer | Y | 최신 변경 번호. 1 |
| appliedAt | string | Y | 등록의 실제 적용 시각(등록 시각) |

- 공식 지자체 코드와 지도 영역은 담지 않는다. 받는 서비스가 쓰지 않는다.
- 등록의 적용 이력(적용 번호 1)이 담기므로 statistics는 이 이벤트로 첫 적용 이력을 만든다. 놓치면 API-TNT-30과 API-TNT-31로 채운다.

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1632701",
  "eventType": "EV-TNT-01",
  "schemaVersion": 1,
  "occurredAt": "2026-12-19T09:00:00+09:00",
  "tenantId": "015",
  "payload": {
    "tenantId": "015",
    "tenantName": "가람시",
    "infoChangeNo": 1,
    "operationStatus": "REGISTERED",
    "flags": {
      "isSelectable": false,
      "isMapVisible": false,
      "isPurchaseAllowed": false,
      "isRentalAllowed": false,
      "isPolicySaveAllowed": false,
      "isAccountManageAllowed": false,
      "isAssetRegistrationAllowed": false
    },
    "appliedNo": 1,
    "latestChangeNo": 1,
    "appliedAt": "2026-12-19T09:00:00+09:00"
  }
}
```

<a id="ev-tnt-02" name="ev-tnt-02"></a>

### 4.2 EV-TNT-02 지자체 상태 변경

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `central.tenant.status-changed` | tenantId | 1 | 아래 변경 종류 표. 상태 변경 번호마다 한 건 | 지역 rental, billing, account, policy, 지역 field-ops, 지역 report, 지역 bike, 지역 station, 지역 integration, mileage, statistics, 지역 prediction |

| changeType | 뜻 | 발행 시점·기능 | 현재 상태·현재 적용 번호 |
|---|---|---|---|
| `SCHEDULE` | 예정 등록 | F-TNT-05 운영 중지 예정 관리, F-TNT-06 운영 종료 예정 관리의 등록(API-TNT-09·23·26) | 그대로 |
| `REPLACE` | 예정 교체 | 같은 기능의 교체(API-TNT-10·24·27). 기존 예약 닫기와 새 예약을 한 건으로 | 그대로 |
| `CANCEL` | 예정 취소 | 같은 기능의 취소(API-TNT-11·25·28) | 그대로 |
| `APPLY` | 적용 확정 | F-TNT-19 운영 중지·종료 예정 적용(예약 적용), F-TNT-04 활성화·재개 요청 처리의 수락(API-TNT-21), F-TNT-11 준비 전환 | 바뀜. `appliedNo` = `changeNo` |

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| tenantId | string | Y | 지자체 번호 |
| changeType | string | Y | `SCHEDULE`, `REPLACE`, `CANCEL`, `APPLY` |
| changeNo | integer | Y | 이 변경의 상태 변경 번호. 지자체마다 1부터 커진다. 발행 시점의 최신 변경 번호 |
| appliedNo | integer | Y | 현재 적용 번호. `APPLY`면 `changeNo`와 같고, 나머지는 바뀌지 않은 값 |
| previousAppliedNo | integer | N | 직전 적용 번호. `APPLY`일 때만 값이 있고 나머지는 null |
| operationStatus | string | Y | 현재 상태. `APPLY`가 아니면 바뀌지 않은 값 |
| flags | object | Y | 현재 상태의 [판정값](#obj-flags) 7개. 상태표의 값이다 |
| appliedAt | string | Y | 현재 적용 번호의 실제 적용 시각. `APPLY`면 이번에 적용한 시각 |
| terminationType | string | N | 종료 유형. 운영 종료의 `APPLY`에서 `CANCEL_REGISTRATION` 또는 `NORMAL`. 그 밖은 null |
| endedAt | string | N | 실제 종료 시각. 현재 상태가 운영 종료일 때만 |
| reservation | object | N | 이 변경 뒤에 남은 유효한 예정. 없으면 null |
| reservation.reservationNo | integer | Y | 예약 번호. `SCHEDULE`·`REPLACE`면 `changeNo`와 같음 |
| reservation.targetStatus | string | Y | 예정 상태. `PAUSED`, `ENDED` |
| reservation.effectiveAt | string | Y | 예정 적용 시각 |
| reservation.flags | object | Y | 예정 상태의 [판정값](#obj-flags) 7개 |
| closedReservationNo | integer | N | 이 변경으로 닫힌 예약 번호. `REPLACE`는 대체한 예약, `CANCEL`은 취소한 예약, 예약을 적용한 `APPLY`는 그 예약. 그 밖은 null |

변경 종류마다 담기는 값은 다음과 같다.

| changeType | reservation | closedReservationNo | previousAppliedNo |
|---|---|---|---|
| `SCHEDULE` | 새 예약 | null | null |
| `REPLACE` | 새 예약 | 대체한 예약 번호 | null |
| `CANCEL` | null | 취소한 예약 번호 | null |
| `APPLY`(예약 적용) | null | 적용한 예약 번호 | 직전 적용 번호 |
| `APPLY`(수락·준비 전환) | 남아 있는 종료 예정 또는 null | null | 직전 적용 번호 |

**받는 쪽의 기준**(공통 설계 8장, R-TNT-08)

- 예정과 현재 상태를 따로 비교한다. 예정은 `changeNo`가 사본의 최신 변경 번호보다 클 때만, 현재 상태는 `APPLY`의 `appliedNo`가 사본의 현재 적용 번호보다 클 때만 바꾼다. 둘 다 아니면 버린다. `eventId`가 달라도 같다. 재시도로 `APPLY`가 다음 예정보다 늦게 와도 현재 상태와 후속 처리는 반영하고, 더 최신인 예정과 최신 변경 번호는 그대로 둔다.
- 현재 상태, 판정값, 후속 처리(알림, 적립 제외, 세션 종료, 종료 반영, 활성 기간)는 `APPLY`일 때만 바꾼다. 나머지는 예정만 고친다.
- 예정은 `reservation`으로 통째로 바꾼다. null이면 예정을 지운다. `closedReservationNo`는 반영 조건이 아니다. 자기가 가진 예정과 같은 번호인지 확인해 기록하는 데만 쓰고, 달라도 `reservation`대로 바꾼다. 이벤트마다 남은 예정 전체가 담겨 중간 이벤트를 놓쳐도 결과가 같다.
- `APPLY`의 `previousAppliedNo`가 사본의 현재 적용 번호와 다르면 실제 전이를 놓친 것이다. 현재 상태는 이 이벤트로 맞추고, 적용 이력이 필요한 서비스(statistics, mileage, field-ops)는 API-TNT-31로 빠진 구간을 채운다.
- 대여(지역 rental)와 이용권 구매(billing)는 `reservation.effectiveAt`이 지난 예정으로도 막는다. 판정은 `reservation.flags.isRentalAllowed`, `reservation.flags.isPurchaseAllowed`로 한다.
- `flags.isAssetRegistrationAllowed`는 상태표의 값이다. '적용 시각이 된 유효한 종료 예정'에 따른 등록 제한은 받는 쪽이 `reservation`(`targetStatus = ENDED`, `effectiveAt` 경과)으로 판정하거나 API-TNT-29로 확인한다.
- 놓친 이벤트는 하루 한 번 API-TNT-29로 번호를 대조해 채운다. tenant는 지역 rental의 저장 회신이 없는 변경만 F-TNT-20 지역 대여 사본 저장 확인에 따라 같은 `eventId`와 내용으로 다시 보낸다.

**발행 기준**

- 예정 등록·교체·취소·적용의 저장과 같은 트랜잭션에서 쌓는다. 중지·종료 적용 확정은 유효한 예정 시각부터 Kafka 최초 발행 성공까지 p99 5초 이내가 목표다(NF-TNT-09, 안).
- F-TNT-12 정리 확인으로 지도 노출만 바뀌면 최신 변경 번호만 올리고 현재 적용 번호는 유지한다. F-TNT-07 지자체 정보 수정은 정보 변경 번호만 올린다. 두 경우 모두 EV-TNT-02를 내지 않는다.
- 지역 rental의 저장 회신(EV-RNT-13)이 없어 다시 보낼 때는 같은 `eventId`와 같은 payload로 낸다(F-TNT-20 지역 대여 사본 저장 확인). 다른 서비스는 `changeNo`로 중복을 버린다.
- 운영 중지·종료 안내는 받는 서비스가 `APPLY`를 받은 뒤에만 요청한다. tenant는 시민 알림을 요청하지 않는다.

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1632702",
  "eventType": "EV-TNT-02",
  "schemaVersion": 1,
  "occurredAt": "2026-12-19T09:00:00+09:00",
  "tenantId": "001",
  "payload": {
    "tenantId": "001",
    "changeType": "REPLACE",
    "changeNo": 5,
    "appliedNo": 3,
    "previousAppliedNo": null,
    "operationStatus": "ACTIVE",
    "flags": {
      "isSelectable": true,
      "isMapVisible": true,
      "isPurchaseAllowed": true,
      "isRentalAllowed": true,
      "isPolicySaveAllowed": true,
      "isAccountManageAllowed": true,
      "isAssetRegistrationAllowed": true
    },
    "appliedAt": "2026-12-19T11:00:04+09:00",
    "terminationType": null,
    "endedAt": null,
    "reservation": {
      "reservationNo": 5,
      "targetStatus": "PAUSED",
      "effectiveAt": "2026-12-20T15:00:00+09:00",
      "flags": {
        "isSelectable": false,
        "isMapVisible": true,
        "isPurchaseAllowed": false,
        "isRentalAllowed": false,
        "isPolicySaveAllowed": true,
        "isAccountManageAllowed": true,
        "isAssetRegistrationAllowed": true
      }
    },
    "closedReservationNo": 4
  }
}
```

예약을 적용한 적용 확정의 예시다.

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1632703",
  "eventType": "EV-TNT-02",
  "schemaVersion": 1,
  "occurredAt": "2026-12-20T15:00:01+09:00",
  "tenantId": "001",
  "payload": {
    "tenantId": "001",
    "changeType": "APPLY",
    "changeNo": 12,
    "appliedNo": 12,
    "previousAppliedNo": 3,
    "operationStatus": "PAUSED",
    "flags": {
      "isSelectable": false,
      "isMapVisible": true,
      "isPurchaseAllowed": false,
      "isRentalAllowed": false,
      "isPolicySaveAllowed": true,
      "isAccountManageAllowed": true,
      "isAssetRegistrationAllowed": true
    },
    "appliedAt": "2026-12-20T15:00:00+09:00",
    "terminationType": null,
    "endedAt": null,
    "reservation": null,
    "closedReservationNo": 5
  }
}
```

<a id="ev-tnt-03" name="ev-tnt-03"></a>

### 4.3 EV-TNT-03 지자체 이름 등 기본 정보 변경

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `central.tenant.info-changed` | tenantId | 1 | F-TNT-07 지자체 정보 수정에서 달라진 항목을 저장했을 때(API-TNT-17), F-TNT-15 지자체 기본 정보 목록 조회 E3의 이름 충돌 정정 | policy, 지역 station, statistics, billing |

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| tenantId | string | Y | 지자체 번호 |
| tenantName | string | Y | 지금 이름. 이름이 바뀌지 않은 변경에도 담는다 |
| infoChangeNo | integer | Y | 정보 변경 번호. 받는 쪽은 사본보다 클 때만 반영 |
| changedFields | string[] | Y | 바뀐 항목. `NAME`, `OFFICIAL_CODE`, `MAP_BOUNDS`. 정정본은 빈 배열 |

- 공식 지자체 코드와 지도 영역의 값은 담지 않는다. 지도 영역은 API-TNT-01로 받는다.
- 놓친 이벤트는 하루 한 번 API-TNT-30으로 대조해 채운다.
- 운영 종료·정리 완료 후에도 실제 철거 전까지 자기 지역 station의 EV-STN-03을 처리한다. 최초 충돌은 원본을 유지하고 `infoChangeNo`만 1 올린다. `changedFields`는 빈 배열이며 정정 표시 필드는 없다. 수신자는 더 큰 번호로만 교체한다. 정정본 반영 뒤 그 번호에서 다시 충돌하면 추가 정정 없이 지자체·정정 번호별 한 번만 EV-COM-01을 요청한다. 이전 번호의 지연·중복 통지는 무시한다.

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1632704",
  "eventType": "EV-TNT-03",
  "schemaVersion": 1,
  "occurredAt": "2026-12-19T13:00:00+09:00",
  "tenantId": "015",
  "payload": {
    "tenantId": "015",
    "tenantName": "가람특례시",
    "infoChangeNo": 2,
    "changedFields": ["NAME"]
  }
}
```

<a id="ev-tnt-04" name="ev-tnt-04"></a>

### 4.4 EV-TNT-04 관리자 알림 요청

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `central.tenant.alert-requested` | causeId | 1 | 아래 종류 표. 공통 설계 10.3의 여덟 항목 | notification(F-NTF-03 알림 저장 및 전송, 웹 알림함) |

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| alertType | string | Y | 알림 종류. 아래 표 |
| targetRoles | string[] | Y | 수신 대상 역할(account 역할 코드). 계정으로 푸는 일은 notification이 한다 |
| targetTenantId | string | N | 수신 대상의 소속 지자체. 중앙 MASTER에게 보내면 null |
| occurredAt | string | Y | 업무 발생 시각 |
| validUntil | string | Y | 발송 유효 시각. 최초 발생 시각 + 24시간. 재전송 시 유지 |
| priority | string | Y | `NORMAL` |
| causeId | string | Y | 원인 번호. `{requestId}:{알림 종류}` |
| businessId | string | Y | 업무 번호. 요청 번호(`requestId`) |
| params | object | Y | 문구에 필요한 값. `tenantId`, `tenantName`, `requestType`, 반려면 `rejectReason`(넣었을 때만) |

| alertType | 발행 시점·기능 | 수신 대상 |
|---|---|---|
| TNT_ACTIVATION_SUBMITTED | F-TNT-03 활성화·재개 요청의 제출 저장(API-TNT-05) | `CENTRAL_MASTER` |
| TNT_ACTIVATION_ACCEPTED | F-TNT-04 활성화·재개 요청 처리의 수락(API-TNT-21) | `TENANT_MASTER` + 해당 지자체 |
| TNT_ACTIVATION_REJECTED | F-TNT-04 활성화·재개 요청 처리의 반려(API-TNT-22) | `TENANT_MASTER` + 해당 지자체 |

- 요청 취소(API-TNT-06), 무효, 수락 때 점검 미통과는 알리지 않는다.
- 알림이 늦거나 실패해도 요청과 지자체 상태는 그대로다.

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1632705",
  "eventType": "EV-TNT-04",
  "schemaVersion": 1,
  "occurredAt": "2026-12-19T11:00:04+09:00",
  "tenantId": "001",
  "payload": {
    "alertType": "TNT_ACTIVATION_ACCEPTED",
    "targetRoles": ["TENANT_MASTER"],
    "targetTenantId": "001",
    "occurredAt": "2026-12-19T11:00:04+09:00",
    "validUntil": "2026-12-20T11:00:04+09:00",
    "priority": "NORMAL",
    "causeId": "0193d4e7-1da0-7fa4-a501-f4c7b1632402:TNT_ACTIVATION_ACCEPTED",
    "businessId": "0193d4e7-1da0-7fa4-a501-f4c7b1632402",
    "params": { "tenantId": "001", "tenantName": "가람시", "requestType": "ACTIVATE" }
  }
}
```

<a id="ev-tnt-05" name="ev-tnt-05"></a>

### 4.5 EV-TNT-05 지자체 MASTER 발급 가능(내부 채택 · 공통 설계 제안)

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `central.tenant.master-issuable` | causeId | 1 | F-TNT-17 지역 서비스 배포 결과 반영에서 배포 완료를 기록했고 지자체가 등록 대기·미발급일 때. 보류 건 재검사 뒤 현재 배포 작업마다 한 번(D-TNT-52) | notification(중앙 MASTER의 웹 알림함만) |

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| alertType | string | Y | `TNT_MASTER_ISSUABLE` |
| targetRoles | string[] | Y | `["CENTRAL_MASTER"]` |
| targetTenantId | string | N | null |
| occurredAt | string | Y | 배포 완료를 기록한 시각(최초 요청 시각) |
| validUntil | string | Y | 최초 요청 시각 + 24시간. 다시 발행해도 늘리지 않음 |
| priority | string | Y | `NORMAL` |
| causeId | string | Y | `{tenantId}:{jobId}` |
| businessId | string | Y | 지자체 번호 |
| params | object | Y | `tenantId`, `tenantName`, `jobId` |

- 알림이 늦거나 실패하거나 기한이 지나도 배포 완료와 직접 발급(API-TNT-18)에는 영향이 없다(F-TNT-17 E4).

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1632706",
  "eventType": "EV-TNT-05",
  "schemaVersion": 1,
  "occurredAt": "2026-12-19T09:20:00+09:00",
  "tenantId": "015",
  "payload": {
    "alertType": "TNT_MASTER_ISSUABLE",
    "targetRoles": ["CENTRAL_MASTER"],
    "targetTenantId": null,
    "occurredAt": "2026-12-19T09:20:00+09:00",
    "validUntil": "2026-12-20T09:20:00+09:00",
    "priority": "NORMAL",
    "causeId": "015:0193d4e7-1da0-7fa4-a501-f4c7b1632502",
    "businessId": "015",
    "params": { "tenantId": "015", "tenantName": "가람시", "jobId": "0193d4e7-1da0-7fa4-a501-f4c7b1632502" }
  }
}
```

<a id="ev-com-01" name="ev-com-01"></a>

### 4.6 EV-COM-01 운영 경보 요청

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `central.tenant.ops-alert-requested` | causeId | 1 | 아래 종류 표. 원인마다 한 번 | notification(ROOT 운영 채널) |

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| alertType | string | Y | 경보 종류. 아래 표 |
| target | string | Y | `ROOT` 고정 |
| occurredAt | string | Y | 업무 발생 시각 |
| validUntil | string | Y | 최초 요청 시각 + 24시간(안). 다시 발행해도 늘리지 않음 |
| priority | string | Y | `URGENT` |
| causeId | string | Y | 원인 번호 |
| businessId | string | Y | 업무 번호(지자체 번호) |
| params | object | Y | 문구에 필요한 값 |

| alertType | 발행 시점·기능 | causeId | params |
|---|---|---|---|
| TNT_UNKNOWN_TENANT_EVENT | F-TNT-11 준비 전환 E3(없는 지자체 번호의 EV-ACC-07) | 받은 이벤트의 `eventId` | `tenantId`, `sourceEvent` |
| TNT_NUMBER_SHORTAGE | F-TNT-01 지자체 등록 P2(899번 발급, 남은 번호 100개. 안) | `number-shortage` | `issuedTenantId`, `remainingCount` |
| TNT_COPY_ACK_MISSING | F-TNT-20 지역 대여 사본 저장 확인 E2. 예정은 적용 시각까지, 그 밖은 발행 뒤 5분까지 회신이 없거나 자동 복구할 수 없을 때(안) | `{tenantId}:{changeNo}` | `tenantId`, `changeNo`, `changeType`, `effectiveAt`, `attemptCount` |
| TNT_NAME_CONFLICT_REPEATED | F-TNT-15 지자체 기본 정보 목록 조회 E3의 3단계(정정 반영 뒤 재발) | `{tenantId}:{정정 infoChangeNo}` | `tenantId`, `infoChangeNo` |

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1632707",
  "eventType": "EV-COM-01",
  "schemaVersion": 1,
  "occurredAt": "2026-12-20T15:00:00+09:00",
  "tenantId": "001",
  "payload": {
    "alertType": "TNT_COPY_ACK_MISSING",
    "target": "ROOT",
    "occurredAt": "2026-12-20T15:00:00+09:00",
    "validUntil": "2026-12-21T15:00:00+09:00",
    "priority": "URGENT",
    "causeId": "001:5",
    "businessId": "001",
    "params": { "tenantId": "001", "changeNo": 5, "changeType": "REPLACE", "effectiveAt": "2026-12-20T15:00:00+09:00", "attemptCount": 4 }
  }
}
```

<a id="ev-tnt-06" name="ev-tnt-06"></a>

### 4.7 EV-TNT-06 지역 서비스 배포·철거 요청

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `central.tenant.deployment-requested` | tenantId | 1 | F-TNT-01 지자체 등록 또는 F-TNT-17 지역 서비스 배포 결과 반영 E3에서 새 배포 작업을 저장할 때(`DEPLOY`). F-TNT-12 정리 확인의 최초 철거 승인 시 작업과 함께 저장(`TEARDOWN`) | 인프라 |

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| tenantId | string | Y | 대상 지자체 번호 3자리 |
| jobId | string | Y | 작업 번호. `infrastructure_job.job_id`. 인프라는 같은 번호를 한 번만 처리 |
| jobType | string | Y | `DEPLOY` 배포, `TEARDOWN` 철거 |

작업 생성(`infrastructure_job`), 작업 번호 연결(`DEPLOY`는 `tenant.current_deployment_job_id`, `TEARDOWN`은 `decommission_check_history.job_id`), 아웃박스 저장은 한 트랜잭션에서 한다. 결과(EV-INF-01)가 작업 번호 연결보다 먼저 도착해 버려지는 일을 막는다.

실제 재배포는 실패한 작업의 장애 원인 해소를 별도로 확인한 뒤 Tenant가 요청한다. EV-INF-01은 작업 결과만 전달한다. 실패 결과의 중복 수신이나 결과 미도착으로 재배포를 시작하지 않는다.

**장애 해소 확인** · [인프라 통지](#deployment-recovered)와 실패 결과는 순서와 무관하게 같은 작업에 기록한다(D-TNT-58).

Tenant는 재배포 직전에 지자체 행을 잠그고 등록 대기이며 중단 요청·등록 취소·운영 종료·철거 대상이 아니고 `current_deployment_job_id`가 여전히 해당 지자체의 실패한 배포 작업(`DEPLOY`, `FAILED`)인지 다시 확인한다. 조건이 맞을 때만 새 `jobId`를 발급하고 현재 작업을 교체해 배포 상태를 `WAITING`으로 바꾼다. 종료 예정의 적용 시각이 이미 지났거나 철거 검증·철거 작업이 기록된 경우도 차단한다. 이 확인부터 아웃박스 저장까지 한 트랜잭션으로 처리한다. 등록 취소나 다른 요청의 작업 교체가 먼저 반영됐다면 새 작업과 발행 기록을 만들지 않는다.

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1632601",
  "eventType": "EV-TNT-06",
  "schemaVersion": 1,
  "occurredAt": "2026-12-22T14:00:00+09:00",
  "tenantId": "003",
  "payload": {
    "tenantId": "003",
    "jobId": "0193d4e7-1da0-7fa4-a501-f4c7b1632502",
    "jobType": "DEPLOY"
  }
}
```

<a id="deployment-cancellation" name="deployment-cancellation"></a>
### 4.8 EV-TNT-07 배포 중단 요청 (F-TNT-19 운영 중지·종료 예정 적용)

`central.tenant.deployment-cancel-requested` · 버전 1 · 키 `tenantId` · 필수 payload는 `tenantId`, `jobId`, `requestedAt`(요청 시각)이다.

등록 취소 확정 시 해당 지자체 행을 잠그고 현재 작업이 같은 지자체의 `DEPLOY`·`WAITING`인지 확인한다. 해당할 때만 원래 `tenantId`와 배포 `jobId`를 지정한다. 중단 요청·결과와 장애 해소 통지는 공통 Kafka 봉투와 `tenantId` 키를 사용한다. 중단 요청의 `eventId`는 같은 요청을 재전송할 때 유지하고 중단 실패 후 별도 요청을 만들 때 새로 발급한다. 첫 요청 시각은 해당 작업의 `cancel_requested_at`에 기록한다. 중단 결과가 불명확해도 재배포를 막는다.

요청별 이력과 발행 기록을 함께 저장한다. EV-INF-03(버전 1)은 메시지 키와 봉투·본문의 지자체가 같고 작업·요청 번호가 일치하는 미회신 건만 갱신한다. `requestEventId`는 원래 요청의 소문자 UUIDv7이고 `requestedAt`과 `checkedAt`은 [인프라 연동 기준](https://github.com/MoDuTa/infra/blob/develop/docs/tenant-topics.md)에 맞춰 ISO 8601(`+09:00`, 초 단위 또는 소수점 이하 1~6자리)로 주고받는다. 회신 시각은 봉투 시각으로 대체하지 않는다. `failureReason` 키는 필수다. 7장의 인프라 모의 기준을 적용해 중단 확인·이미 완료는 null, 중단 실패는 비어 있지 않은 문자열, 이미 실패는 이전 실패 사유 또는 null만 허용한다. 형식 오류는 최초 결과로 기록하지 않고 실패 토픽으로 보낸다.

| `result` | 처리 |
|---|---|
| `CANCELLED` | 실행 전 차단 또는 실제 중단 확인을 기록한다. 자원 부재를 추정하지 않는다. |
| `ALREADY_COMPLETED` | 이미 완료된 작업으로 회신을 보존한다. 배포 완료는 EV-INF-01에서만 반영한다. |
| `ALREADY_FAILED` | 기존 실패 회신을 보존한다. 남은 자원 여부는 별도로 확인한다. |
| `CANCEL_FAILED` | 중단 실패 사유와 확인 시각을 유지한다. 같은 요청의 재처리는 새 시도가 아니다. |

실행 전 차단 또는 실제 중단을 확인한 뒤에만 `CANCELLED`로 회신한다. 인프라는 배포 요청보다 먼저 온 중단도 유지한다. 같은 요청에는 최초 결과·사유·확인 시각을 그대로 회신한다. 배포 결과가 확정됐다면 EV-INF-01도 별도 재전송한다. 중단만으로 기존 자원을 삭제하지 않는다.

<a id="ev-tnt-08"></a>

### 4.9 EV-TNT-08 철거 결과 재전송 요청 (F-TNT-12 정리 확인)

Tenant는 기존 회신 점검 때 철거 요청 시각부터 `moduta.tenant.teardown-result-wait`(연동 시험용 30분 안)이 지난 대기 작업을 확인한다. 첫 재요청을 아웃박스에 저장하고 미회신 동안 원본을 보존한다. 발송 성공 후 같은 시간이 더 지나도 회신이 없으면 같은 원본을 다시 보낸다. 발송 대기·실패 건은 발송기와 운영 재처리 절차에 맡긴다. 운영 대기 시간은 첫 실측 후 정한다.

`central.tenant.deployment-result-resend-requested` · 버전 1 · 키 `tenantId` · 필수 payload는 `tenantId`, 기존 대기 작업의 `jobId`, `jobType=TEARDOWN`, `requestedAt`이다. 동일 요청은 봉투의 `eventId`로 구별한다. 인프라는 진행 중이면 완료 후 회신하고, 결과가 있으면 최초 결과·사유·확인 시각으로 EV-INF-01만 재전송한다. 이력 없음·불명확은 담당자가 실자원과 대조한다. 철거를 반복하거나 결과를 추정하지 않는다.

## 5. 받는 이벤트

payload의 원본은 발행 서비스의 문서다. 여기서는 쓰는 필드와 처리만 적는다. EV-INF-01~05는 [인프라 토픽 목록](https://github.com/MoDuTa/infra/blob/develop/docs/tenant-topics.md)의 버전 1이다. 키·봉투·payload의 지자체 번호가 같아야 한다. 컨슈머 그룹은 `tenant-central`이다. 처리와 `processed_event` 기록을 한 트랜잭션에 한다.

| 이벤트·원본 링크 | 발행 서비스 | 사용하는 필드 | 중복·순서 판정 | 처리 기능·누락 복구 |
|---|---|---|---|---|
| [EV-ACC-07 지자체 MASTER 최초 비밀번호 변경](../account/Account_API명세서.md#ev-acc-07) · `central.account.tenant-master-password-changed` | account | `tenantId`, `changedAt`(`accountId`는 쓰지 않음) | account는 같은 `eventId`와 payload로 다시 보낸다. `processed_event`에는 전환을 마쳤거나 보류로 저장한 때만 남기므로 실패한 수신은 다시 처리된다. 지자체가 등록 대기일 때만 전환하므로 다시 받아도 한 번. 배포 미확인이면 `pending_preparation`에 지자체마다 한 건(`changed_at` = `changedAt`) | F-TNT-11 준비 전환. 준비로 바꾸고 EV-TNT-02 `APPLY`를 낸다. 놓치면 account가 F-ACC-23에서 API-TNT-29로 등록 대기를 확인하고 다시 보낸다 |
| <a id="ev-inf-01" name="ev-inf-01"></a>EV-INF-01 배포·철거 결과. 토픽 `central.infra.deployment-result`, 메시지 키 `tenantId`(12/22 인프라팀과 정함) | 인프라 | `tenantId`, `jobId`, `jobType`(`DEPLOY` 배포, `TEARDOWN` 철거), `result`(`COMPLETED` 완료, `FAILED` 실패), `failureReason`(완료면 null, 실패면 비어 있지 않은 사유), `checkedAt`(확인 시각) | `infrastructure_job`에서 `tenantId`·`jobId`·`jobType`이 모두 맞는 작업을 찾고 `WAITING`일 때만 결과 반영. `DEPLOY`는 `tenant.current_deployment_job_id`, `TEARDOWN`은 `decommission_check_history.job_id`와도 대조하고, 다르면 반영하지 않음. 새 이벤트 번호로 다시 와도 `jobId`로 한 번만 반영 | F-TNT-17 지역 서비스 배포 결과 반영, F-TNT-12 정리 확인의 철거 기록. 배포 결과 전달만 실패하면 인프라가 기존 `jobId`와 저장한 결과로 EV-INF-01만 재전송. 배포를 반복하거나 새 작업을 만들지 않음 |
| <a id="deployment-recovered" name="deployment-recovered"></a>EV-INF-02 배포 장애 해소 · `central.infra.deployment-recovered` | 인프라 | 메시지 키·봉투와 같은 `tenantId`, 대상 배포의 `jobId`, `recoveredAt`(필수, 장애 해소 시각, ISO 8601 `+09:00`) | 지자체 행을 잠그고 현재 `DEPLOY`의 `WAITING`·`FAILED`에서만 첫 통지의 `payload.recoveredAt`을 `recovery_notified_at`에 기록한다. 해소 시각 누락·형식 오류는 거절하며 봉투의 `occurredAt`으로 대체하지 않는다. 다른 작업·관할·완료 건은 무시한다 | F-TNT-17 지역 서비스 배포 결과 반영 E3. 먼저 오면 그대로 대기하고 실패 결과 도착 시 재검사한다. 실패가 먼저면 해소 통지 시 재검사한다. 두 경우 모두 [EV-TNT-06](#ev-tnt-06)의 조건을 적용한다 |
| EV-INF-03 배포 중단 결과 · `central.infra.deployment-cancel-result` | 인프라 | `tenantId`, `jobId`, `requestEventId`(EV-TNT-07의 eventId), `result`, `failureReason`, `checkedAt` | 세 번호별 최초 결과만 기록. `CANCELLED`, `ALREADY_COMPLETED`, `ALREADY_FAILED`, `CANCEL_FAILED` | F-TNT-19 E4. 늦은 회신은 다른 시도나 배포 결과를 바꾸지 않음 |
| EV-INF-04 Gateway 경로 검증 완료 · `central.infra.gateway-routes-verified` | infra-deployer | `tenantId`, `endAppliedNo`, `verifyRound`, `verificationType`, `observationId`, `deploymentEvidenceId`, `gatewayResults`, `evidenceId`, `verifiedAt` | 수신 시 현재 종료 건인지 대조하고 [두 Pod 결과](#gateway-evidence)를 포함한 메시지 형식을 확인한다. 같은 종료 건의 증빙 번호별로 한 번만 저장한다. 무효화가 먼저 오면 뒤늦은 완료는 무시한다 | F-TNT-12 정리 확인. 배포 지역은 철거 승인 시 중앙 rental의 인수 검증 차수와 `verifyRound`를 대조한다. 차수가 다르면 증빙은 유지하고 승인을 보류한다 |
| EV-INF-05 Gateway 경로 검증 무효화 · `central.infra.gateway-routes-invalidated` | infra-deployer | `tenantId`, `endAppliedNo`, `verifyRound`, `evidenceId`, `reason`, `invalidatedAt` | `CONFIG_CHANGED`·`ROLLBACK`·`POD_REPLACED`·`HISTORY_ACCESS_CHANGED` | F-TNT-12 정리 확인. 해당 증빙만 무효화 |
| [EV-RNT-13 지자체 상태 저장 회신](../rental/Rent_API명세서.md#ev-rnt-13) | 지역 rental | 봉투 `tenantId`, `savedChangeNo`, `savedAt` | `status_delivery_ack`(지자체, 상태 변경 번호). `ack_at IS NULL`일 때만 기록. 추적하지 않는 번호와 과거 회신은 그 번호 밖을 바꾸지 않음 | F-TNT-20 지역 대여 사본 저장 확인. 회신이 없으면 같은 EV-TNT-02를 다시 보내고 기한이 지나면 EV-COM-01 |
| [EV-STN-03 지자체 이름 사본 충돌 통지](../station/Station_API명세서.md#ev-stn-03) | 지역 station | 봉투 `eventId`·`tenantId`, payload `tenantId`, `infoChangeNo`(충돌 당시 번호) | `processed_event`와 `info_change_no = 충돌 당시 번호` 조건부 갱신. 봉투와 payload의 지자체가 다르거나 철거한 번호면 버림 | F-TNT-15 지자체 기본 정보 목록 조회 E3. 최초 충돌에만 정보 변경 번호를 1 올려 EV-TNT-03 정정본을 한 번 낸다. 재발하면 EV-COM-01 |

<a id="gateway-evidence"></a>

**Gateway 증빙 대조** · 시각은 모두 ISO 8601 한국 시간대(`+09:00`)다. `verifiedAt`은 인프라 담당자의 최종 확인 시각이다. `gatewayResults`는 [개별 검증](../gateway/Gateway_API명세서.md#gateway-checks)을 마친 두 항목이다. 메시지 키·봉투·본문의 지자체 번호와 실제 종료 적용 번호를 대조한다. 완료는 [유형별 기준](#api-tnt-35)에 따라 `verificationType`, 독립 관측 참조 `observationId`(비어 있지 않은 문자열), `deploymentEvidenceId`(미배포만 필수, 나머지 명시적 null)를 포함한다. 두 이벤트 모두 `verifyRound` 키가 필수이며 미배포만 명시적 null이다. 아래 9개 필드를 Pod별로 대조한다.

| 필수 필드 | 형식과 통과 조건 |
|---|---|
| `podUid`, `configVersion` | 서로 다른 두 UID와 양쪽에 동일하게 적용된 승인 설정 버전(모두 공백 없는 문자열). 현재 대상·설정을 독립적으로 대조할 수 없으면 보류 |
| `regionalDetailStatus`, `regionalForwardCount` | 정수 410, 0. 지역에 전달하지 않음 |
| `centralRouteVerified`, `centralDetailStatus`, `centralResponseCode` | true, [유형별 실제 상태](#api-tnt-35)(정수), 업무 코드(문자열, 200이면 명시적 null). 중앙 처리 기록 필수 |
| `otherTenantsPassed`, `checkedAt` | 다른 지자체 실제 처리와 혼입 없음 확인 후 true, 개별 확인 시각은 최종 확인 시각 이하 |

담당자·승인 시각·설정·요청별 응답과 전달 기록은 인프라가 증빙 번호별로 관리한다. Tenant는 Kubernetes API나 원본 S3를 직접 읽지 않는다. 현재 종료 적용 번호는 tenant의 실제 종료 이력과 대조한다. 배포한 지역은 [API-RNT-55로 확인한 중앙 rental 기록](#tnt-rental-check)에서 인수 검증 차수와 전환 여부를 확인하고 미배포 지역은 별도 증빙을 확인한다. EV-INF-04와 별도로 확보한 자료에서 `observationId`로 같은 검증의 대상 UID·승인 버전·각 적용 버전과 처리 기록을 대조한다. 자기 보고나 참조 번호만으로 승인하지 않는다. 독립 자료 누락·불일치·구형 완료 기록은 보류한다.

EV-INF-05에는 유형·관측·미배포 참조가 없다. 완료나 독립 관측을 기다리지 않고 해당 종료 건·증빙 번호의 무효화를 보존한다. `HISTORY_ACCESS_CHANGED`는 회원 탈퇴·1년 경과에 따른 조회 가능 상태 변경이며 인프라가 구체적 원인을 따로 남긴다. 동일 `eventId` 재처리와 다른 이벤트 번호의 중복·지연 완료로 복원하지 않는다. 같은 차수의 다른 증빙에는 적용하지 않는다.

**인프라 연동 검증 사례**

| 입력 순서 | 기대 결과 |
|---|---|
| 배포 A의 중단 요청 X 실패 → A 완료 → X 재수신 | 최초 `CANCEL_FAILED`와 사유·시각 유지. 완료는 EV-INF-01로 별도 전달 |
| 중단 또는 철거 후 과거 배포 도착 | 차단 상태 유지. 자원 생성 0건 |
| 한 Pod의 지역 전달 1건 또는 타 지역 검증 실패 | 철거 요청 보류 |
| 증빙 P 무효화 → P 완료 → 새 증빙 Q 확인 | P는 무효. Q에는 P의 무효화를 적용하지 않음 |
| 최초 승인 뒤 P 무효화 → Q 확인 → 동일 작업 재승인 | `EVIDENCE_INVALIDATED` → `REAPPROVAL_REQUIRED` → 전체 조건 충족 시 새 조회로 승인 |
| 배포 재시도 직전 중단·철거 접수 또는 종료 예정 시각 경과 후 지연된 배포 | 기존 허용 폐기. 신청 시각이 아닌 실행 시점에 대조해 차단 |
| 등록 지역의 작업 없음 / 미등록 / DB 조회 실패 | 각각 200·JOB_MISMATCH와 현재 작업 null / 404 / 5xx. 타 지자체의 작업 번호는 미노출 |
| 세 GET에서 403·5xx·통신 실패 또는 3초가 지나 성공 | 자동 재시도 0회. 원인 해소 뒤 새 GET 전까지 실행 보류 |
| 응답 키 누락·추가, 문자열 형태의 불리언, 번호 불일치, 미정의 사유 | 이전 성공과 관계없이 실행 보류 |
| 배포 작업 불일치와 중단 동시 발생 / 철거 작업 완료와 무효화 동시 발생 | 각각 JOB_MISMATCH / JOB_NOT_WAITING. 두 표의 우선순위대로 판정하고 철거 사유 7종 모두 증빙 세 키를 null로 유지 |
| 중단 재시도 Y 이후 X의 지연 회신 | X의 최초 결과를 유지하고 Y의 결과에 영향 없음 |
| 두 항목의 UID 중복·설정 버전 불일치·과거 차수·무효화 통지 실패 | 증빙을 승인 근거로 사용하지 않고 철거 보류 |
| 0건·전원 탈퇴·기간 경과 / 미배포 | 유형별 독립 근거와 두 Pod의 실제 404 / 409 대조. Gateway 자체 404·미수행은 보류 |
| 한국 시각 14:00 확인 후 14:10 / 14:10:01 / 23:59 확인 후 다음 날 00:01 | 다른 조건 충족 시 첫 경우만 유효. 뒤 두 경우는 `RENTAL_CHECK_STALE` |
| 차수 2의 A 무효화 선도착 → A 완료 → 같은 차수 B 완료 → A 무효화 재전송 | A는 계속 무효, B는 별도 대조. 기존 작업은 명시적 재승인 전까지 보류 |
| 관측 번호만 있고 독립 자료 없음 / 미배포 차수 키 누락 | 둘 다 보류. 미배포 차수는 명시적 null만 허용 |
| 등록 취소와 미배포 확인 후 지역 integration 무응답·지역 rental 마감 표시 미수신 | 업무별 대상 부재를 입증한 것으로 보지 않는다. 대체 증빙 합의 전에는 철거를 보류한다. |
| 14:00 정상 확인 → 14:03 승인 전 Rental 조회 실패 → 14:04 API-TNT-35 조회 | `rentalCheckedAt`은 14:00 유지, 유형 미판정·승인 보류. 응답 완료 후 별도 갱신하고 다음 GET에서 다시 판정. 갱신 대기 새 요청 3회(안) 후에도 미갱신이면 담당자 확인 |
| 승인 후 30초 초과 / 두 조회 사이 같은 차수의 증빙 교체 | 이전 승인 폐기. 증빙 교체 시 명시적 재승인 후 첫 조회부터 재개 |
| EV-TNT-08 수신 시 철거 진행 중 / 이력 불명 | 완료 후 최초 결과 회신 / 담당자 실자원 대조. 재실행 금지 |
| 철거 실패 확정 → 새 증빙 도착 → 같은 작업 승인 조회 | `FAILED` 유지. `isApproved=false`, `JOB_NOT_WAITING`, 증빙 세 필드 null. 재승인·재실행 없음 |
| 철거 결과 유실 → EV-TNT-08 → 같은 결과 두 번 | 삭제 재실행 0회, 현재 대기 작업에 한 번 반영 |

**F-TNT-17 지역 서비스 배포 결과 반영 검증 기준**

| 상황 | 기대 결과 |
|---|---|
| `001`의 작업 A가 실패한 뒤 장애 해소 확인 전에 같은 실패 결과를 다시 받거나 다른 지자체·작업의 해소 정보만 도착함(E1·E3) | A의 실패 상태와 발급 보류를 유지한다. 새 작업과 EV-TNT-06은 각각 0건이다. |
| `001`의 실패 작업 A에 대한 장애 해소 확인 후 두 Pod가 동시에 재배포를 요청함(E3) | 실패 사유를 유지하고 새 작업 B와 EV-TNT-06을 각각 한 건만 남긴다. 등록 취소가 먼저 반영됐다면 둘 다 0건이다. |
| A의 해소 통지가 실패보다 먼저 도착하거나 두 통지가 동시에 도착함(E3) | 대기 중에는 해소 통지만 기록한다. 실패와 해소를 모두 확인하면 새 작업과 EV-TNT-06은 각 한 건이다. 성공 결과이면 재배포하지 않는다. |
| 해소 통지 뒤 중단 요청·등록 취소·종료·철거가 먼저 기록됨(E3) | 실패를 확인해도 새 작업과 발행은 0건이다. |
| B가 대기 중일 때 A의 늦은 성공이나 지자체·작업 종류가 다른 결과가 도착함(E1) | B는 대기를 유지하고 발급 안내를 보내지 않는다. |
| B의 성공 결과만 유실돼 인프라가 같은 결과를 두 번 보냄(E1·E3) | 재배포 없이 B를 한 번만 완료한다. 등록 대기·미발급 상태가 유지되면 EV-TNT-05도 한 건만 남긴다. |
| 운영 종료 뒤 성공 결과가 도착함(E2) | 발급과 알림을 차단하고 남은 자원 확인에만 쓴다. |
| 배포 완료 뒤 발급 안내만 실패함(E4) | 배포 완료를 유지하고 중앙 MASTER가 상세에서 직접 발급할 수 있다. |

## 6. 오류 코드 전체

실패 응답은 공통 규격 6장의 `code`, `message`, `requestId`다.

<a id="tnt-earliest-effective-at"></a>

**최소 대기 미달과 관리자 웹 재요청 안내**

- 중지·종료 예정 등록·교체(API-TNT-09·10·23·24·26·27)의 409 `TNT_EFFECTIVE_AT_TOO_EARLY`에만 `details.earliestEffectiveAt`을 더한다([합의](https://github.com/MoDuTa/backend/pull/361#pullrequestreview-6538688065)). 취소와 다른 오류에는 `details`를 주지 않는다.
- 이 값은 해당 요청의 서버 접수 시각에 최소 대기 시간을 더한 시각(시차를 포함한 문자열)이다. 관리자 웹은 안내용으로만 표시한다. 재요청하면 새 접수 시각부터 다시 계산하므로 이전 값을 `effectiveAt`에 그대로 보내면 다시 거절된다.
- ‘즉시’는 `effectiveAt`을 생략하거나 JSON `null`로 보낸다. 서버가 새 요청에서 가능한 첫 시각을 정한다. 빈 문자열은 입력 오류다. 직접 지정할 때는 전송 시간을 감안해 최소 대기를 충족하는 새 시각을 선택한다.

| 코드 | HTTP | 시민·호출자 안내 | API·예외 | 재시도 |
|---|---|---|---|---|
| TNT_INVALID_INPUT | 400 | 입력값을 확인해 주세요. | 전체 | 값을 고쳐 다시 |
| TNT_DOCUMENT_REQUIRED | 400 | 공문 문서번호와 접수일을 입력해 주세요. | API-TNT-23~28 · F-TNT-05 E1, F-TNT-06 E1 | 값을 넣어 다시 |
| TNT_CONFIRM_TEXT_MISMATCH | 400 | 확인 문구가 지자체 번호와 다릅니다. | API-TNT-26~28 · F-TNT-06 E1 | 값을 고쳐 다시 |
| TNT_MANAGER_NAME_REJECTED | 400 | 담당자 이름을 확인해 주세요. | API-TNT-18 · F-TNT-16 E2 | 이름을 고쳐 다시 |
| TNT_FORBIDDEN | 403 | 이 작업을 할 권한이 없습니다. | API-TNT-04~06·09~13·17·18·21~28 · R-TNT-03 | 불가 |
| TNT_TENANT_SCOPE_DENIED | 403 | 소속 지자체의 정보만 볼 수 있습니다. | API-TNT-02~06·08~11 · F-TNT-08 E1, F-TNT-09 E1 / API-TNT-29~31 · F-TNT-14 E1, F-TNT-15 E1, F-TNT-18 E1 | 불가 |
| TNT_CALLER_DENIED | 403 | (내부) 허용하지 않은 호출입니다. | API-TNT-29~35 | 불가 |
| TNT_TENANT_NOT_FOUND | 404 | 지자체를 찾을 수 없습니다. | API-TNT-02~05·09~11·15~18·23~29·31·33~35 · R-TNT-06 | 번호 확인 |
| TNT_REQUEST_NOT_FOUND | 404 | 요청을 찾을 수 없습니다. | API-TNT-06·08·20~22 · R-TNT-06 | 번호 확인 |
| TNT_STATUS_NOT_ALLOWED | 409 | 지금 상태에서는 할 수 없는 작업입니다. | API-TNT-04·05 · F-TNT-03 E1 / API-TNT-09~11·23~25 · F-TNT-05 E1 / API-TNT-26~28 · F-TNT-06 E1 / API-TNT-17 · F-TNT-07 E1 | 상태를 확인한 뒤 |
| TNT_PENDING_REQUEST_EXISTS | 409 | 처리를 기다리는 요청이 이미 있습니다. | API-TNT-04·05 · F-TNT-03 E2 | 기존 요청 처리 뒤 |
| TNT_STATUS_CHANGED | 409 | 처리하는 사이 상태가 바뀌었습니다. 새로 고쳐 확인해 주세요. | API-TNT-05 · F-TNT-03 E5 / API-TNT-21 · F-TNT-04 E3 | 새로 고친 뒤 |
| TNT_REQUEST_ALREADY_HANDLED | 409 | 이미 처리된 요청입니다. | API-TNT-06 · F-TNT-03 E4 / API-TNT-21·22 · F-TNT-04 E1 | 불가. 상세에서 결과 확인 |
| TNT_EFFECTIVE_AT_TOO_EARLY | 409 | 적용 시각이 너무 이릅니다. 가능한 첫 시각 이후로 지정해 주세요. | API-TNT-09·10·23·24 · F-TNT-05 E2 / API-TNT-26·27 · F-TNT-06 E2 | [새 시각 지정 또는 즉시](#tnt-earliest-effective-at) |
| TNT_VERSION_CONFLICT | 409 | 다른 사람이 먼저 바꿨습니다. 새로 고쳐 확인해 주세요. | API-TNT-09~11·23~25 · F-TNT-05 E3 / API-TNT-26~28 · F-TNT-06 E3 / API-TNT-17 · F-TNT-07 E3 / API-TNT-18 · F-TNT-16 E1 | 새로 고친 뒤 |
| TNT_RESERVATION_CONFLICT | 409 | 예정이 이미 있거나 대상 예정이 바뀌었습니다. | API-TNT-09~11·23~25 · F-TNT-05 E3 / API-TNT-26~28 · F-TNT-06 E3 | 새로 고친 뒤 |
| TNT_RESERVATION_ALREADY_DUE | 409 | 적용 시각이 이미 되어 바꿀 수 없습니다. | API-TNT-10·11·24·25 · F-TNT-05 E3 / API-TNT-27·28 · F-TNT-06 E3 | 불가 |
| TNT_DUPLICATE_TENANT | 409 | 같은 이름이나 공식 코드의 지자체가 있습니다. | API-TNT-13 · F-TNT-01 E1 / API-TNT-17 · F-TNT-07 E2 | 값을 고치거나 정리 완료 뒤 |
| TNT_PAST_RECORD_CONFIRM_REQUIRED | 409 | 정리 완료된 과거 기록과 겹칩니다. 공문과 대조해 확인해 주세요. | API-TNT-13 · F-TNT-01 A1 / API-TNT-17 · F-TNT-07 A2 | 확인한 번호를 담아 다시 |
| TNT_NUMBER_EXHAUSTED | 409 | 지자체 번호를 모두 썼습니다. | API-TNT-13 · F-TNT-01 E3 | 불가 |
| TNT_ISSUANCE_NOT_ALLOWED | 409 | 지금은 지자체 MASTER를 발급할 수 없습니다. | API-TNT-18 · F-TNT-16 E1 | 상태를 확인한 뒤 |
| TNT_IDEMPOTENCY_KEY_CONFLICT | 409 | 같은 요청 값으로 다른 내용을 보냈습니다. | API-TNT-05·13 · 공통 규격 3장 | 새 키로 |
| TNT_SOURCE_UNAVAILABLE | 503 | 잠시 뒤 다시 시도해 주세요. | API-TNT-01·32 · F-TNT-10 E1 / API-TNT-29 · F-TNT-14 E2 / API-TNT-30 · F-TNT-15 E2 / API-TNT-31 · F-TNT-18 E2 / API-TNT-33 · F-TNT-17 지역 서비스 배포 결과 반영 / API-TNT-35 · F-TNT-12 정리 확인 | 가능 |

**정상 응답으로 답하는 예외**

| 예외 | 응답 |
|---|---|
| F-TNT-03 활성화·재개 요청 E3(점검 미통과) | API-TNT-05의 200 `result = NOT_PASSED` |
| F-TNT-04 활성화·재개 요청 처리 E2(수락 때 미통과) | API-TNT-21의 200 `result = NOT_PASSED` |
| F-TNT-01 지자체 등록 E2(배포 요청 실패) | API-TNT-13의 201 `isDeploymentRequested = false` |
| F-TNT-01 지자체 등록 E1·F-TNT-07 지자체 정보 수정 E2의 사전 확인 | API-TNT-12의 200 `result = BLOCKED` |
| F-TNT-07 지자체 정보 수정 A1(바꿀 값 없음) | API-TNT-17의 200 `isChanged = false` |
| F-TNT-16 지자체 MASTER 계정 발급 E3(생성 여부 불명) | API-TNT-18의 200 `result = UNKNOWN` |
| F-TNT-18 실제 상태 변경 이력 제공 E2(불완전한 구간) | API-TNT-31의 200 `isComplete = false` |
| S1 점검의 확인 불가 | 점검 결과의 `items[].result = UNKNOWN`(통과 아님) |

**HTTP 응답이 없는 예외**(1.1의 표)

F-TNT-10 E2(policy의 처리)·E3(앱의 처리), F-TNT-11 E1~E3, F-TNT-12 E1~E3, F-TNT-13 E1~E3, F-TNT-14 E3(호출자의 처리), F-TNT-15 E3, F-TNT-17 E1~E4, F-TNT-19 E1~E4, F-TNT-20 E1·E2.

## 7. 미정
F-TNT-12 정리 확인은 격리 시험에서만 모의 제공자(`CleanupPort`)로 3.5의 조회를 실행한다. 실제 제공자는 연결하지 않았으며 제공자가 없으면 두 작업 모두 자료를 바꾸지 않는다. 정리 확인은 기본 매일 02:00(KST), 마감 증빙 재조회는 별도 설정으로 매일 05:00(KST, 시험용 제안)이다. 운영 시각은 두 업무의 실제 대조 종료 시각을 확인한 뒤 정한다.

합성 자료에는 [ERD 3.14](Tenant_ERD.md)의 `ALL`·`SCOPES`·`READBACK` 저장안을 적용한다. 정리 완료 뒤 조회 전환을 확인하기 전까지 인계·보존·계정·이관을 대조한다. 지자체를 지정하면 전량 재검증한다. 수동 근거의 발급·조회 권한과 전달 방법은 인프라팀과 협의한다. 증빙 수집만으로 전환·승인·철거를 실행하지 않는다.

- 정기 실행에서는 양쪽 제공자의 전체 범위와 최신 명단을 다시 읽는다. 인계 참조·전체 범위·계정 증빙·업무별 이관 목록이 모두 같고 대상별 최신 시도가 통과한 경우에만 기존 인계·계정 검증 시각을 유지한다. 격리 시험에서만 지자체·실제 종료 건·기관·이관별로 양쪽 계정 증빙을 요청 번호순으로 정렬하고 명단 요약을 포함한 SHA-256 비교값을 `ACCOUNT_PROOF`의 `evidence_ref`에 남긴다. 계정 요청 번호 원문은 저장하지 않는다. 비교값이 없는 기록은 동일하다고 보지 않는다. 변경·실패·누락은 새 시도로 남기며 이관 결과는 실패하거나 변경된 업무만 다시 조회한다.
- 조회 전환을 확인한 뒤에도 철거 작업이 없고 두 마감 중 하나라도 최신 확인이 미완료이면 다음 날 기존 정기 회차 또는 지자체 지정 실행에서 API-MIL-15와 API-STT-03의 대여 원천만 다시 조회한다. 실제 정리 완료 시각은 유지한다. 두 마감이 모두 통과하면 재조회를 멈춘다. 한쪽이라도 확인하지 못하면 철거를 보류한다.
- 전환 확인 전 시작한 수집에서는 보존 응답을 받아도 두 번째 전량 조회와 대조가 끝날 때까지 `PRESERVE / ALL`을 `PENDING`으로 둔다. 독립 관측이 일치해도 이때는 최초 승인을 보류한다. 전환 확인 뒤에는 정기·지정 실행 모두 보존을 재조회하지 않는다. 최신 보존 확인만 실패한 경우에도 이전 통과로 대체하지 않는다. 보존 재확인 허용 여부는 [#835](https://github.com/MoDuTa/backend/issues/835)에서 협의한다. 삭제 전에 증빙이 무효화된 결과 대기 작업은 [3.7](#api-tnt-34)에 따라 기존 작업 번호와 `WAITING`을 유지하고 새 유효 증빙으로 명시적 재승인을 받는다.

격리 시험에서 수집 중 전환을 확인하면 미완료 시도를 실패로 닫고 이전 성공을 재사용하지 않는다. 응답 전에 전환과 원복이 모두 끝난 경우에도 수집 시작 때와 중앙 인수 검증 차수·무효화 여부가 달라졌으면 늦은 응답을 버린다. 같은 지자체의 새 수집이 먼저 시작됐으면 이전 실행은 자기 미완료 시도만 실패로 닫는다. 전환 원복과 무효화를 확인한 뒤 새 회차에서 재수집한다. 전환 뒤 재대조의 승인 기준은 [#835](https://github.com/MoDuTa/backend/issues/835)에서 협의한다.

중지·종료 예정의 구현·시험에는 R-TNT-08의 등록 주체별 권한과 최소 대기 30초(`moduta.tenant.reservation-minimum-delay`)를 적용한다. [최소 대기 미달 응답](#tnt-earliest-effective-at)은 합의했으며 운영 대기 시간과 변경 권한은 별도 협의한다. 이 절의 외부 협의 항목은 제안이다. 이미 확정한 경로·이벤트 번호와 내부 처리 기준은 유지하고, 상대 서비스의 변경이나 운영 승인이 필요한 범위만 협의한다.


| 질문 | 영향받는 API·이벤트 | 협의 대상 | 확정 시점 |
|---|---|---|---|
| [제안] 지역 증빙 조회 번호·경로, API-ACC-77과 공통 응답 형식·대량 분할, 운영 주체 간 인수 자료 전달 세부 절차 | 3.5, `decommission_check_history` | integration·account·인프라팀·중앙 rental | 철거 절차 확정 때 |
| [제안] API-ITG-10의 결제 업무 구분값과 업무별 미확정 목록 전달 경로·버전·건수, ‘미전송 종료’ 건수를 받는 항목(D-TNT-56), 조회당 최대 100건, 증빙 보존 기한과 접근 권한 | [3.5 직접 조회](#tnt-migration-readback), API-BIL-25·MIL-14·RNT-45·PAY-16 | integration·billing·mileage·지역 rental·payment·인프라팀 | 철거 시험 전 |
| [payment·integration과 맞출 것] API-PAY-16에만 `tenant` 호출을 허용하고 API-ITG-10에 결제 이관 미확정 목록을 추가하는 변경의 반영 시점. API-PAY-15는 `integration`만 호출한다 | F-TNT-12 정리 확인, [3.5 직접 조회](#tnt-migration-readback) | payment·integration | 철거 시험 전 |
| [payment와 맞출 것] 철거 뒤에도 기존 지자체 번호로 API-PAY-16 추가 조회를 허용할지. 허용 시 철거 당시 `READBACK` 증빙은 유지한다 | F-TNT-12 정리 확인, [3.5 직접 조회](#tnt-migration-readback) | payment | 철거 시험 전 |
| [integration과 맞출 것] 계정 사전 등록 결과를 모두 받기 전에는 `ROSTER_ONLY`가 아니라 `REGISTERING`을 답하는지와 두 사유 값 이름(안)의 확정. 요구 수준(제출 직전 `READY` 또는 `CHECKING`·`ROSTER_ONLY`, 수락 직전 `READY`), 중앙 MASTER의 수락으로만 개시하고 자동 개시를 두지 않는 것은 확정이다(D-TNT-54). 22:00·04:00 수치는 안 | API-TNT-04·05·08·20·21, API-ITG-08 | integration | 전환 연동 시험 전 |
| [연동 시험] 하루 한 번 `firstActivatedAt`으로 빈 개시 시각만 복구하고 재개 시각으로 대체하지 않는지 검증(제공·복구 기준은 D-TNT-55 확정) | API-TNT-29, EV-TNT-02 | account, integration | 두 서비스의 사본 반영 때 |
| [제안] 정책 정정본이 policy에 도달하기 전 준비 완료 보류, 동시 변경 시 원본 차수 대조 필요 여부. API-ITG-08의 기존 응답은 유지 | API-TNT-04·05·08·20·21, API-POL-17 | integration·공통 설계 | 전환 연동 시험 전 |
| [인프라팀 협의 제안] ROOT 긴급 경보의 기본 채널 장애 판정·보조 채널 전환·중복 방지 | EV-COM-01 | notification·인프라팀 | 운영 전 |
| API-TNT-13의 `isDeploymentRequested`와 F-TNT-01 E2 유지 여부 | API-TNT-13 | 한일, 인프라팀 | 실연동 전 |
| [PR #300](https://github.com/MoDuTa/backend/pull/300)에서 호출자 등록과 공통 이벤트 목록을 반영했다. Tenant가 구현한 세 GET의 인프라 실연동 시험은 API-TNT-33 [#245](https://github.com/MoDuTa/backend/issues/245), API-TNT-34 [#262](https://github.com/MoDuTa/backend/issues/262), API-TNT-35 [#474](https://github.com/MoDuTa/backend/issues/474)에서 각각 추적한다. 전용 토큰·검증 해시 배포와 Kafka 권한 적용, 실제 재시도 그룹 이름은 별도다. | 3.6~3.8, 공통 설계 10장 | 한일, 규성, 인프라팀 | 배포 작업 활성화 전 |
| 철거 실패 확정 후 실제 삭제 범위에 따른 복구 절차와 지연된 최초 결과의 구분 방법 | 3.7·5장 | 한일, 인프라팀 | 복구 절차 적용 전 |
| [F-TNT-12 정리 확인](Tenant_기능명세서.md#tnt-open)에서 미배포와 각 업무의 대상 부재를 모두 입증한 경우에만 계정 인수·안내 명단, 미확정 이관 결과, 마감 대조에 대체 증빙을 허용한다(안). 합의 전에는 철거를 보류한다. | 3.5·3.7·3.8 | 한일, 관련 업무 담당자, 인프라팀 | 철거 시험 전 |
| 첫 Gateway 검증 전 Rental 정상 확인과 유형 판정을 마치고 비교할 기존 증빙만 없으면 `historyAccessChanged=false`, `affectedEvidenceId=null`로 응답한다(안). 인프라와 응답, 비교할 증빙의 선택 순서 및 검증 시작 조건을 합의하기 전까지 미정이다. 미판정 시 변경 여부는 null을 유지한다. | 3.8 | 한일, 인프라팀 | 실연동 전 |
| 독립 관측·미배포 증빙의 전달 경로와 권한, 부분 배포의 철거 근거, EV-INF-04·05 실제 필드 배치·null·버전 호환성 대조. [인프라 모의 기준](https://github.com/MoDuTa/infra/blob/develop/docs/tenant-topics.md)과 실연동을 구분한다. | 3.7·3.8·5장 | 한일, 인프라팀 | 철거 시험 전 |
| EV-INF-03의 `failureReason` 키는 유지한다. 인프라 모의 기준은 CANCELLED·ALREADY_COMPLETED면 null, CANCEL_FAILED면 사유 필수, ALREADY_FAILED면 이전 사유 또는 null이다. 운영 전 대조한다. | 4.8·5장 | 한일, 인프라팀 | #246 |
| 갱신 대기 등 별도 재조회 간격·횟수, 서버 시계 오차와 철거 결과 재요청 대기 시간. 증빙 원본의 전용 비공개 S3는 제안이며 저장 주체·접근 권한·보존 기간 및 통신 범위 협의가 남았다. | 3.6~3.8·4.9·5장 | 한일, 인프라팀 | 실연동 및 철거 시간 측정 후 |
| [제안] 두 작업은 주기가 `2ms` 미만 또는 `1h` 초과이면 기동 때 오류를 알리고, 전체 갱신만 `status-refresh-interval < status-ttl`도 검사한다. 적용 전 기존 설정과 처리 지연 여유를 확인하고 범위 밖 값은 먼저 조정한다. 호환을 유지할 경우 밀리초 정밀도와 1시간 초과 시 최대 잠금 기준을 협의한다. | [#927](https://github.com/MoDuTa/backend/issues/927) F-TNT-13 Redis 지자체 상태 갱신·복구, F-TNT-20 지역 대여 사본 저장 확인 | 한일, 공통 규격 담당자, 인프라팀 | 기동 제한 도입 전 |
| [제안] `tenant:status:{지자체 번호}`는 마지막 저장 또는 만료 시간 갱신부터 180초 후 만료한다. 쓰기는 tenant만 한다. 새 값을 쓸 때 만료 시간도 함께 설정한다. 정기 대조 때는 두 번호와 값이 원본과 여전히 일치하는지 확인하고 만료 시간만 갱신하는 과정을 한 번에 처리한다. 누락 시 이전 재시도 값으로 채우지 않고 원본의 최신 상태를 읽어 복구한다. | F-TNT-13 Redis 지자체 상태 갱신·복구, [API-TNT-29 지자체 최신 상태 확인](#api-tnt-29) | 환우 님(station·integration), 한일 님(tenant·policy), 인프라팀 | Redis 연동 시험 전 |
| [제안] 중앙 MASTER는 공문 근거를 남겨 양쪽 중지 예정을 교체·취소하고 지자체 MASTER는 소속 지역의 지자체 등록 건에 한정한다. 예약 번호와 기준 버전을 대조한다 | API-TNT-10·11·24·25 | 기획·운영 | 권한 확정 전 |
| API-TNT-30이 중앙 호출자에게 종료 지역을 어디까지 담는지(안), station의 철거 번호를 가리는 기준(인프라 철거 완료 회신, 안) | API-TNT-30 | 한일, 인프라팀 | 기능명세서 5.2 확정 때 |
| EV-TNT-05는 내부에서 유지한다. 공통 설계 10장의 제안 표시 해제를 협의한다 | EV-TNT-05 | 공통 설계 | 계약 확정 전 |
| 지역 rental 저장 회신의 운영 재전송 간격·횟수(시험 기본값 1분, 회신까지 계속)와 ROOT 경보 기한(예정은 적용 시각, 그 외 5분. 안), 확정 지연 확인 시간 5분(안) | EV-TNT-02, EV-RNT-13 수신, EV-COM-01 | 규성(rental), 한일 | 통합 시험 때 |
| 공식 지자체 코드의 자릿수(10자리, 확인 필요)와 원천 | API-TNT-12·13·17 | 한일, 기획 운영 | 기능명세서 5.2 확정 때 |
| 적용 이력과 `decommission_check_history`의 보존 기간(부록 B.3) | API-TNT-31 | 한일, 규성 | 상세 설계 때 |
| 요구사항 ID(기능 카드의 '확인 필요') | 전체 | 규성 | 요구사항명세서 갱신 때 |
