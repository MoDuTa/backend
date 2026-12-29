# 신고(report) 서비스 API 명세서

> 외부 API 12개 · 내부 API 3개 · 보내는 이벤트 4개 · 받는 이벤트 4개

- 담당 · 최규성 · 작성일 2026-12-19
- 기준 · [신고 기능명세서](./Report_기능명세서.md) 0.6·부록 B.4 / 기준 커밋 `e24e18a` / [Report ERD](./Report_ERD.md) · [SQL](./Report_ERD.sql)
- 적용 · [공통 API·DB 규격](../공통_API·DB규격.md) 1~6장과 8장, [공통 설계 문서](../공통_설계문서.md) 6~8장과 10장
- 경로 · Gateway가 외부 요청에서 `/api`를 뗀 뒤의 서비스 경로다. report는 지역 서비스라 지자체마다 따로 배포되고, 모든 요청은 `X-Tenant-ID`로 고른 한 지역의 report에만 간다
- 이 문서에서 정한 구현 기준 · 경로(부록 B.4의 경로에 공통 규격 2.1의 서비스 이름을 넣음), 필드 이름, 커서 페이지 방식, 시민 신고의 요청 고유값을 `Idempotency-Key` 헤더로 받는 것, 접수 반영 확인 중을 202로 답하는 것, rental의 명시적 거절을 관리자 결정에서 200의 `decisionStatus = REJECTED`로 답하는 것, 회수 배정 불가를 200의 `isEligible = false`로 답하는 것, 이벤트 토픽 이름과 메시지 키, 알림 요청 payload의 항목 이름과 발송 유효 시각 24시간(안), 내용 요약 100자(안). 계약에 영향이 큰 것은 7장에 적었다

[API 목록](#1-api-목록) · [외부 API](#2-외부-api) · [내부 API](#3-내부-api) · [보내는 이벤트](#4-보내는-이벤트) · [받는 이벤트](#5-받는-이벤트) · [오류 코드 전체](#6-오류-코드-전체) · [미정](#7-미정)

## 1. API 목록

| 번호 | 메서드 | 경로 | 호출자 | 기능 | 멱등 키 |
|---|---|---|---|---|---|
| API-RPT-01 | POST | `/me/report/reports` | 시민 본인 | F-RPT-01 시민 신고 등록 · 접수 | `Idempotency-Key`(요청 고유값) |
| API-RPT-02 | GET | `/me/report/reports` | 시민 본인 | F-RPT-04 내 신고 내역 · 답변 조회(목록) | 없음 |
| API-RPT-03 | GET | `/me/report/reports/{reportId}` | 시민 본인 | F-RPT-04 내 신고 내역 · 답변 조회(상세) | 없음 |
| API-RPT-04 | GET | `/admin/report/reports` | 지자체 MASTER·GENERAL | F-RPT-02 신고 목록 · 상세 조회(목록) | 없음 |
| API-RPT-05 | GET | `/admin/report/reports/{reportId}` | 지자체 MASTER·GENERAL | F-RPT-02 신고 목록 · 상세 조회(상세) | 없음 |
| API-RPT-06 | POST | `/admin/report/reports/{reportId}/decisions` | 지자체 MASTER·GENERAL | F-RPT-03 신고 확인 · 처리 결정 · 답변(처리 결정) | 신고 버전(`version`) 대조 |
| API-RPT-07 | PUT | `/admin/report/reports/{reportId}/reply` | 지자체 MASTER·GENERAL | F-RPT-03 신고 확인 · 처리 결정 · 답변(답변만 저장) | 신고 버전(`version`) 대조 |
| API-RPT-08 | GET | `/central/report/reports` | 중앙 MASTER(운영 종료 확정 뒤) | F-RPT-02 신고 목록 · 상세 조회(목록) | 없음 |
| API-RPT-09 | GET | `/central/report/reports/{reportId}` | 중앙 MASTER(운영 종료 확정 뒤) | F-RPT-02 신고 목록 · 상세 조회(상세) | 없음 |
| API-RPT-10 | POST | `/central/report/reports/{reportId}/decisions` | 중앙 MASTER(운영 종료 확정 뒤) | F-RPT-03 신고 확인 · 처리 결정 · 답변(처리 결정) | 신고 버전(`version`) 대조 |
| API-RPT-11 | PUT | `/central/report/reports/{reportId}/reply` | 중앙 MASTER(운영 종료 확정 뒤) | F-RPT-03 신고 확인 · 처리 결정 · 답변(답변만 저장) | 신고 버전(`version`) 대조 |
| API-RPT-12 | GET | `/central/report/unprocessed-summary` | 중앙 MASTER·GENERAL | F-RPT-05 지자체별 미처리 · 장기 미처리 신고 집계 조회 | 없음 |
| API-RPT-13 | GET | `/internal/report/recovery-targets` | field-ops | F-RPT-06 회수 대상 신고 상태 조회(회수 필요 목록) | 없음 |
| API-RPT-14 | GET | `/internal/report/reports/{reportId}/recovery-eligibility` | field-ops | F-RPT-06 회수 대상 신고 상태 조회(단건 검증) | 없음 |
| API-RPT-15 | GET | `/internal/report/cleanup-checks` | tenant | F-RPT-08 지자체 운영 종료 반영 및 정리 확인 조회 | 없음 |

### 1.1 HTTP 요청이 없는 처리와 스케줄

| 기능 | 시작 계기·주기 | 복수 pod에서 한 번만 되게 하는 방법 |
|---|---|---|
| F-RPT-07 회수 종결 결과 반영 | EV-FOP-02, EV-RNT-04, EV-BIK-03 수신 | `closure_event`의 유일 제약(입고 번호 / 자전거·변경 차수 / 자전거·제출 시각)에 `INSERT … ON CONFLICT DO NOTHING`. 들어간 쪽만 신고를 닫고 EV-RPT-04를 남긴다 |
| F-RPT-08 지자체 운영 종료 반영 및 정리 확인 조회(상태 반영) | EV-TNT-02 수신 | `tenant_snapshot`을 더 큰 최신 변경 번호·현재 적용 번호일 때만 갱신한다 |
| F-RPT-08 지자체 운영 종료 반영 및 정리 확인 조회(사본 대조) | 하루 한 번 Tenant F-TNT-14 지자체 최신 상태 확인([API-TNT-29](../tenant/Tenant_API명세서.md#api-tnt-29)) 호출. API-RPT-15에서 종료 미반영으로 답한 뒤 한 번 더 | ShedLock으로 한 pod만 실행. 같은 조건부 갱신이라 잠금이 풀린 뒤 두 pod가 함께 돌아도 결과가 같다. 하루 한 번 대조는 설정 `moduta.report.tenant-reconcile-cron`(기본 새벽 3시 15분(안))에 시작 |
| F-RPT-09 도난 보류 신고 재알림 | 10분마다. 접수 후 24시간을 넘긴 미종결·보류 유지 건 | `report_notice`의 PK(신고 번호, 알림 종류). 먼저 넣은 pod만 EV-RPT-03을 남긴다(D-RPT-17). 스케줄은 ShedLock으로 한 pod만 실행 |
| F-RPT-01 시민 신고 등록 · 접수 E4, F-RPT-03 신고 확인 · 처리 결정 · 답변 E3의 결과 재확인 | 같은 요청 고유값(API-RPT-01) 또는 같은 신고의 다음 결정 요청(API-RPT-06·10)이 올 때. 다시 시도가 없으면 F-RPT-09 도난 보류 신고 재알림의 10분 확인에서 저장 후 10분이 지난 `PENDING` 건을 같은 번호로 rental에 다시 보낸다(D-RPT-20). 따로 스케줄을 두지 않는다 | `intake_status = 'PENDING'`, `report_decision.status = 'PENDING'` 조건을 건 갱신이 1행일 때만 결과와 이벤트(EV-RPT-01·02·04)를 남긴다. 두 pod가 함께 불러도 rental이 같은 번호에 처음 결과를 답한다. 스케줄은 ShedLock으로 한 pod만 실행 |

### 1.2 요청과 응답의 공통 기준

- 외부 요청은 Gateway가 로그인·세션·역할과 `X-Tenant-ID`를 확인한 뒤 온다(Gateway D-GWY-11). report는 Gateway가 다시 붙인 `X-User-ID`, `X-User-Role`, `X-User-Tenant-ID`, `X-Session-Type`, `X-Request-ID`만 쓴다. 요청 예시는 클라이언트가 보내는 모양이다.
- 역할 값은 account의 역할 코드(`CITIZEN`, `TENANT_MASTER`, `TENANT_GENERAL`, `CENTRAL_MASTER`, `CENTRAL_GENERAL`)다.
- `X-Session-Type`의 값은 account의 세션 종류 코드다([API-ACC-57](../account/Account_API명세서.md#api-acc-57)의 `sessionType`). report에 오는 값은 `NORMAL`(일반)과 `PROCESSING_RESTRICTED`(처리 중 제한. 시민에게는 탈퇴 처리 중)뿐이다. `FIRST_CHANGE_RESTRICTED`(최초 변경 제한)와 `READY_CHECK_PENDING`(준비 확인 대기)은 Gateway가 먼저 막으므로 report는 확인할 수 없는 값으로 보고 거절한다.
- 처리 담당자 판정(R-RPT-01)은 `tenant_snapshot.current_status`로 한다. `ENDED`(운영 종료 적용 확정)가 아니면 `/admin/report` 경로의 소속 지자체 MASTER·GENERAL만, `ENDED`면 `/central/report` 경로의 중앙 MASTER만 조회·결정·답변을 한다. 중앙 MASTER의 조회는 그 지역의 신고 전체(종결된 신고 포함)이고, 결정과 답변 작성은 미종결(`RECEIVED`·`IN_PROGRESS`) 신고에만 한다(D-RPT-11). 예정만으로는 바꾸지 않는다. 사본 행이 아직 없으면 종료 확정 전으로 본다.
- 접수 반영 상태가 `CONFIRMED`인 신고만 관리자 목록·상세·결정·답변, 집계, 회수 대상, 잔여 수에 나온다(D-RPT-18). 그 밖의 신고 번호는 없는 것으로 답한다.
- 지자체 번호는 스키마가 정한다. 응답의 `tenantId`는 배포 지자체 번호다. 여러 지자체를 함께 보는 화면은 지자체마다 요청해 모으고, 응답하지 않는 지자체는 화면이 '불러오지 못함'으로 표시한다(D-RPT-14).
- 목록은 커서 방식이다. `size` 기본 20, 최대 50(안)이고 접수 시각 최신순, 같은 시각은 신고 번호 내림차순이다. `cursor`는 서버가 준 값을 그대로 보낸다. 마지막 페이지면 `page.nextCursor`가 null이다.
- 시각은 ISO 8601 한국 시간, 날짜는 한국 기준 `YYYY-MM-DD`다. 신고 번호와 결정 이력 번호는 UUIDv7 36자, 대여 번호는 40자, 자전거 식별번호는 `{지자체 번호}-{6자리}`다. `version`, `replySeq`는 JSON 정수다.
- 장기 미처리는 미종결(`RECEIVED`·`IN_PROGRESS`)이면서 접수 후 24시간을 넘긴 것이다. 정확히 24시간은 아니다(D-RPT-05).
- Gateway가 답하는 400(지자체 번호 누락·형식 오류), 401, 404 `GWY_TENANT_NOT_FOUND`, 410 `GWY_TENANT_REMOVED`, 429는 이 문서의 오류 표에 다시 적지 않는다(Gateway D-GWY-14).

상태·코드 값은 [Report ERD](./Report_ERD.md) 3장의 값 목록이 원본이다.

| 필드 | 값 |
|---|---|
| reportType | USAGE_RETURN 이용·반납 문제, BREAKDOWN 고장, LOSS 분실(도난 포함), INQUIRY 기타 문의 |
| subType | RETURN_ISSUE 반납 문제 발생(반납 확인 실패), UNLOCK_FAIL 잠금 해제 실패 / BRAKE 브레이크, PEDAL 페달, LOCK 잠금장치, OTHER 기타 |
| unlockTarget | RENT_REQUEST 대여 시작 때의 해제 실패, TEMP_LOCK 임시잠금 해제 실패 |
| status | RECEIVED 접수, IN_PROGRESS 처리 중, CLOSED 종료 |
| intakeStatus | PENDING 확인 중, CONFIRMED 확정, REJECTED 거절 |
| decision · finalDecision | RECOVERY_NEEDED 회수 필요, CORRECTION 이용·반납 보정 연계, SITE_CHECK 대여소 현장 확인, ANSWERED 답변 완료, NO_ISSUE 이상 없음 |
| handlingMethod | RETURN_CORRECTION 반납 보정, END_NO_CHARGE 요금 없이 종료, END_AND_INSPECT 종료 후 점검, CLOSE_ONLY 보정 없이 종료 |
| siteResult | NO_CHANGE 바꿀 것 없음, NOT_FOUND 미발견, RELOCATED 위치 정정 |
| decisionStatus | PENDING 확인 중, ACCEPTED 수락, REJECTED 거절 |
| closeReason | ADMIN 관리자 종결, UNREGISTERED_BIKE 미등록 고장 신고 마감, INTAKE_DONE 입고 완료, LONG_UNRECOVERED 장기 미회수, BREAKDOWN_CLEARED 고장 신고 사유 해제 |
| changeKind | NEW 새 답변, EDIT 수정 |

## 2. 외부 API

<a id="api-rpt-01" name="api-rpt-01"></a>

### 2.1 API-RPT-01 시민 신고 등록

- POST `/me/report/reports` · F-RPT-01 시민 신고 등록 · 접수 · D-RPT-01·07·08·09·13·15·16·18·20·22·23
- 시민 본인만 쓴다. 탈퇴 처리 중 세션(`X-Session-Type = PROCESSING_RESTRICTED`)은 `USAGE_RETURN` + `RETURN_ISSUE`만 등록할 수 있다(D-RPT-16, Gateway RT-GWY-34). `X-Session-Type`이 없거나 `NORMAL`·`PROCESSING_RESTRICTED`가 아니면 거절한다.
- 대상 지자체는 `X-Tenant-ID`다. 기타 문의는 시민이 고른 담당 지자체, 그 밖의 유형은 자전거 식별번호·대여 번호·대여 요청 번호·잠근 대여소 번호의 앞 3자리와 같아야 한다.
- `Idempotency-Key`는 시민 앱이 만든 요청 고유값이고 `(신고자, 요청 고유값)`으로 신고 하나만 남는다(`uq_report_request`). 같은 키가 다시 오면 새로 만들지 않고 기존 신고의 지금 결과를 답한다. 기존 신고가 확인 중이면 같은 신고 번호로 rental에 다시 확인한다. 같은 키가 다시 오지 않아도 F-RPT-09 도난 보류 신고 재알림의 10분 확인이 같은 신고 번호로 확인한다(D-RPT-20). 만료 기간은 없다.
- 고장은 bike를 부르지 않고 신고를 저장한 뒤 rental의 API-RNT-32(F-RNT-25 고장 신고·미발견·위치 정정 반영)를 부른다. 이용·반납 문제는 API-RNT-28(F-RNT-05 잠금 해제 실패 신고 반영) 또는 API-RNT-29(F-RNT-06 반납 확인 실패 신고 반영), 대여 번호가 있는 분실(이용 중 분실)은 API-RNT-31(F-RNT-21 대여자 도난 신고 반영)을 부른다. 기타 문의와 대여 번호 없는 분실(비이용 중 분실)은 rental을 부르지 않고 바로 확정한다. rental은 업무 거절을 200의 `result = REJECTED`와 `rejectCode`로 답하고, report가 그것을 아래 오류 코드로 바꿔 시민에게 답한다(3.4).
- 접수가 확정될 때 EV-RPT-01을 한 번 남긴다.

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Tenant-ID | string | Y | 대상 지자체 | 001~999. 대상 번호의 앞 3자리와 일치 |
| header | Idempotency-Key | string | Y | 요청 고유값 | 1~80자 |
| body | reportType | string | Y | 신고 유형 | 1.2의 값 |
| body | subType | string | 조건부 | 세부 구분 | USAGE_RETURN과 BREAKDOWN에 필수. LOSS·INQUIRY에는 보내지 않음 |
| body | unlockTarget | string | 조건부 | 잠금 해제 실패의 대상 구분 | UNLOCK_FAIL에 필수 |
| body | rentRequestId | string | 조건부 | 대여 요청 번호 | unlockTarget = RENT_REQUEST에 필수 |
| body | rentalId | string | 조건부 | 대여 번호 | RETURN_ISSUE, unlockTarget = TEMP_LOCK, 이용 중 분실에 필수 |
| body | bikeNo | string | 조건부 | 자전거 식별번호(몸체·QR) | BREAKDOWN과 대여 번호 없는 LOSS에 필수. `^[0-9]{3}-[0-9]{6}$`. 그 밖에는 보내지 않음 |
| body | content | string | 조건부 | 신고 내용 | USAGE_RETURN은 선택, 그 밖에는 필수. 5~500자(D-RPT-22) |
| body | locationLat | number | 조건부 | 신고 위치 위도 | RETURN_ISSUE에 필수, UNLOCK_FAIL은 선택. 다른 유형은 보내지 않음. -90~90 |
| body | locationLng | number | 조건부 | 신고 위치 경도 | locationLat과 함께. -180~180 |
| body | lockedStationId | string | N | 잠근 대여소 | RETURN_ISSUE에만. 앞 3자리가 `X-Tenant-ID`와 일치. 있는 대여소인지는 rental이 판정 |
| body | sessionEndEvidence | object | N | 세션 종료 증거 원문 | RETURN_ISSUE에만. 받은 그대로 rental에 전달 |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 201 · 200 · 202 | data.reportId | string | N | 신고 번호 |
| | data.tenantId | string | N | 접수한 지자체 번호 |
| | data.reportType | string | N | 신고 유형 |
| | data.subType | string | Y | 세부 구분 |
| | data.status | string | N | 신고 상태. 접수 직후는 RECEIVED |
| | data.intakeStatus | string | N | 접수 반영 상태. 201·200은 CONFIRMED, 202는 PENDING |
| | data.intakeResult | string | Y | rental이 답한 `result` 그대로. `SLOT_RELEASED` 자리 비움, `THEFT_HOLD` 도난 보류, `RECEIVED_ONLY` 신고만 접수, `ENDED` 신고 시각에 대여 종료, `CORRECTED` 도난 전환을 대여자 도난 신고로 정정, `INSPECTION_REQUESTED` 점검 지정 요청함. rental을 부르지 않은 신고는 null |
| | data.isTheftHold | boolean | N | rental이 도난 보류를 실제로 걸었는지 |
| | data.rentalId | string | Y | 연결한 대여 번호 |
| | data.rentRequestId | string | Y | 연결한 대여 요청 번호 |
| | data.bikeNo | string | Y | 대상 자전거. 고장·비이용 중 분실은 시민이 입력한 값. 대여에 연결된 신고는 rental이 API-RNT-28·29의 응답 `bikeNo`, API-RNT-31의 응답 `bike.bikeNo`로 준 값 |
| | data.receivedAt | string | N | 접수 시각. 처음 저장한 시각이며 바뀌지 않음 |

- 201은 새로 접수를 확정한 것, 200은 같은 요청 고유값으로 이미 확정된 신고를 다시 답한 것이다.
- 202는 F-RPT-01 E4의 '응답 유실'을 정상 응답으로 답하는 것이다. 신고는 저장했으나 rental의 결과를 확인하지 못했다(같은 신고 번호로 한 번 더 확인한 뒤에도 불명). 앱은 '처리 중'으로 안내하고 같은 `Idempotency-Key`로 다시 보내 결과를 확인한다. 앱이 다시 보내지 않아도 10분 확인에서 확정 또는 거절로 끝난다(D-RPT-20). 이 신고는 중복 차단에는 들어가고 관리자 목록에는 나오지 않으며, 본인 내역(API-RPT-02·03)에는 '접수 확인 중'으로 나온다. 이 뒤에 미등록 거절이 확정되면 EV-RPT-04로 알린다.
- `isRidingAtReport`(API-RPT-05·09, EV-RPT-01)는 대여 번호나 대여 요청 번호에 연결된 신고에서만 참이 될 수 있다. 고장·기타 문의·비이용 중 분실은 항상 false다(D-RPT-23).
- Rent F-RNT-05 잠금 해제 실패 신고 반영의 선택 입력인 시도한 해제 경로(`unlockPath`)는 받지 않는다(D-RPT-22).

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | RPT_INVALID_INPUT | 필수 항목 누락, 유형에 없는 항목, 형식·길이 오류 | F-RPT-01 E1 |
| 400 | RPT_TENANT_MISMATCH | 자전거 식별번호·대여 번호·대여 요청 번호·잠근 대여소 번호의 지자체가 `X-Tenant-ID`와 다름 | F-RPT-01 E1 |
| 403 | RPT_SESSION_TYPE_INVALID | `X-Session-Type` 누락 또는 `NORMAL`·`PROCESSING_RESTRICTED`가 아닌 값 | F-RPT-01 E1 |
| 403 | RPT_WITHDRAWING_NOT_ALLOWED | 탈퇴 처리 중 세션(`PROCESSING_RESTRICTED`)이 반납 확인 실패가 아닌 신고를 등록 | F-RPT-01 E1 |
| 403 | RPT_REPORTER_MISMATCH | rental이 `NOT_OWNER`(신고자가 그 대여·대여 요청의 이용자가 아님)로 거절 | F-RPT-01 E1 |
| 409 | RPT_NO_REPORTABLE_RENTAL | 이용·반납 문제와 이용 중 분실에서 rental이 `TARGET_NOT_FOUND`(없는 대여·대여 요청), `RENTAL_ENDED`(이미 종료), `REPORT_PERIOD_EXPIRED`(신고 가능 기간 경과)로 거절 | F-RPT-01 E2 |
| 409 | RPT_DUPLICATE_REPORT | 같은 시민·같은 대여 번호(대여 요청 번호)·같은 유형의 신고가 있음. 같은 자전거·같은 유형의 미종결 고장·비이용 중 분실이 있음. rental이 `result = ALREADY_PENDING`(같은 대상에 처리 전 신고가 있음)으로 답함 | F-RPT-01 E3 |
| 409 | RPT_REQUEST_KEY_CONFLICT | 같은 요청 고유값인데 저장된 신고와 유형·대상이 다름 | F-RPT-01 E1 |
| 404 | RPT_BIKE_NOT_REGISTERED | 고장 신고를 저장한 뒤 rental이 `BIKE_NOT_REGISTERED`(미등록 자전거)로 거절. 신고는 닫고 번호 재확인을 안내(화면 안내만) | F-RPT-01 E4 |

rental이 거절한 신고는 `intakeStatus = REJECTED`로 닫혀 남고, 같은 요청 고유값으로 다시 오면 같은 오류를 답한다. 시민이 내용을 고쳐 다시 신고하려면 새 요청 고유값을 쓴다.

**요청 예시**

```http
POST /me/report/reports HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
Idempotency-Key: 0193d4e7-1da0-7fa4-a501-f4c7b1632100
Content-Type: application/json

{
  "reportType": "USAGE_RETURN",
  "subType": "RETURN_ISSUE",
  "rentalId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632010",
  "content": "대여소에 잠갔는데 반납 완료가 오지 않습니다.",
  "locationLat": 37.5665,
  "locationLng": 126.978,
  "lockedStationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632020"
}
```

**응답 예시**

```json
{
  "data": {
    "reportId": "0193d4e7-1da0-7fa4-a501-f4c7b1632001",
    "tenantId": "001",
    "reportType": "USAGE_RETURN",
    "subType": "RETURN_ISSUE",
    "status": "RECEIVED",
    "intakeStatus": "CONFIRMED",
    "intakeResult": "THEFT_HOLD",
    "isTheftHold": true,
    "rentalId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632010",
    "rentRequestId": null,
    "bikeNo": "001-000123",
    "receivedAt": "2026-12-19T14:00:00+09:00"
  }
}
```

<a id="api-rpt-02" name="api-rpt-02"></a>

### 2.2 API-RPT-02 내 신고 목록

- GET `/me/report/reports` · F-RPT-04 내 신고 내역 · 답변 조회 · D-RPT-06·07·14·18
- 일반 세션의 시민 본인만 쓴다. 탈퇴 처리 중 세션은 Gateway가 막는다(Gateway R-GWY-03).
- 이 지자체에 접수된 본인 신고만 답한다. 접수 반영이 확정된 신고, 확인 중인 신고, 미등록 거절로 닫힌 고장 신고가 나온다(D-RPT-18). 그 밖의 rental 거절 건은 나오지 않는다. 내부 메모는 주지 않는다.

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Tenant-ID | string | Y | 조회할 지자체 | 001~999 |
| query | status | string | N | 신고 상태 필터 | 1.2의 값 |
| query | reportType | string | N | 신고 유형 필터 | 1.2의 값 |
| query | cursor | string | N | 다음 페이지 커서 | 서버가 준 값 |
| query | size | integer | N | 페이지 크기 | 1~50, 기본 20 |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data[].reportId | string | N | 신고 번호 |
| | data[].tenantId | string | N | 지자체 번호 |
| | data[].reportType | string | N | 신고 유형 |
| | data[].subType | string | Y | 세부 구분 |
| | data[].bikeNo | string | Y | 대상 자전거 |
| | data[].status | string | N | 신고 상태 |
| | data[].intakeStatus | string | N | 접수 반영 상태. PENDING이면 '접수 확인 중' |
| | data[].isCorrectionPending | boolean | N | 이용·반납 보정 연계의 결과를 확인하는 중인지(처리 중이고 확인 중인 보정 결정이 있음, D-RPT-21). 참이면 "이용·반납 기록 확인 및 보정 진행 중" 안내 |
| | data[].closeReason | string | Y | 종료 사유. 종료일 때만 |
| | data[].hasReply | boolean | N | 답변 여부 |
| | data[].receivedAt | string | N | 접수 시각 |
| | page.nextCursor | string | Y | 다음 커서 |
| | page.size | integer | N | 적용한 페이지 크기 |

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | RPT_INVALID_INPUT | 필터 값·커서·크기 오류 | 공통 설계 6.3 |

**요청 예시**

```http
GET /me/report/reports?status=RECEIVED&size=20 HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
```

**응답 예시**

```json
{
  "data": [
    {
      "reportId": "0193d4e7-1da0-7fa4-a501-f4c7b1632001",
      "tenantId": "001",
      "reportType": "USAGE_RETURN",
      "subType": "RETURN_ISSUE",
      "bikeNo": null,
      "status": "RECEIVED",
      "intakeStatus": "CONFIRMED",
      "isCorrectionPending": false,
      "closeReason": null,
      "hasReply": false,
      "receivedAt": "2026-12-19T14:00:00+09:00"
    }
  ],
  "page": { "nextCursor": null, "size": 20 }
}
```

<a id="api-rpt-03" name="api-rpt-03"></a>

### 2.3 API-RPT-03 내 신고 상세

- GET `/me/report/reports/{reportId}` · F-RPT-04 내 신고 내역 · 답변 조회 · D-RPT-06·14
- `X-User-ID`가 신고자와 같을 때만 답한다. 조회 범위는 API-RPT-02와 같다.

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Tenant-ID | string | Y | 조회할 지자체 | 001~999 |
| path | reportId | string | Y | 신고 번호 | UUIDv7 |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.reportId ~ data.receivedAt | | | API-RPT-02의 목록 항목 전체 |
| | data.content | string | Y | 신고 내용 |
| | data.locationLat | number | Y | 신고 위치 위도. 이용·반납 문제만 |
| | data.locationLng | number | Y | 신고 위치 경도 |
| | data.rentalId | string | Y | 대여 번호 |
| | data.publicReply | string | Y | 시민 공개 답변. 없으면 화면이 미답변 안내 문구를 보여 줌 |
| | data.repliedAt | string | Y | 답변 시각 |

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 404 | RPT_REPORT_NOT_FOUND | 없는 신고 번호이거나 다른 시민의 신고. 둘을 구분해 알리지 않음 | F-RPT-04 E1 |

**요청 예시**

```http
GET /me/report/reports/0193d4e7-1da0-7fa4-a501-f4c7b1632001 HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
```

**응답 예시**

```json
{
  "data": {
    "reportId": "0193d4e7-1da0-7fa4-a501-f4c7b1632001",
    "tenantId": "001",
    "reportType": "USAGE_RETURN",
    "subType": "RETURN_ISSUE",
    "bikeNo": null,
    "status": "CLOSED",
    "intakeStatus": "CONFIRMED",
    "isCorrectionPending": false,
    "closeReason": "ADMIN",
    "hasReply": true,
    "receivedAt": "2026-12-19T14:00:00+09:00",
    "content": "대여소에 잠갔는데 반납 완료가 오지 않습니다.",
    "locationLat": 37.5665,
    "locationLng": 126.978,
    "rentalId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632010",
    "publicReply": "반납으로 보정했습니다.",
    "repliedAt": "2026-12-19T15:10:00+09:00"
  }
}
```

<a id="api-rpt-04" name="api-rpt-04"></a>

### 2.4 API-RPT-04 관리자 신고 목록

- GET `/admin/report/reports` · F-RPT-02 신고 목록 · 상세 조회 · D-RPT-05·06·07·18
- 소속 지자체의 MASTER·GENERAL만 쓴다. `X-User-Tenant-ID`와 `X-Tenant-ID`가 배포 지자체와 같아야 한다. 운영 종료가 적용 확정된 뒤에는 거절하고 API-RPT-08을 쓴다(1.2).
- 접수 반영이 확정된 신고만 나온다.

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Tenant-ID | string | Y | 대상 지자체 | 소속 지자체와 같음 |
| query | status | string | N | 신고 상태 필터 | 1.2의 값 |
| query | reportType | string | N | 신고 유형 필터 | 1.2의 값 |
| query | receivedFrom | string | N | 조회 시작일(접수 시각 기준) | YYYY-MM-DD |
| query | receivedTo | string | N | 조회 종료일. 그날 끝까지 포함 | YYYY-MM-DD. receivedFrom보다 앞이면 거절 |
| query | bikeNo | string | N | 대상 자전거 검색 | 자전거 식별번호 형식 |
| query | isLongPending | boolean | N | 참이면 장기 미처리만 | |
| query | cursor | string | N | 다음 페이지 커서 | 서버가 준 값 |
| query | size | integer | N | 페이지 크기 | 1~50, 기본 20 |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data[].reportId | string | N | 신고 번호 |
| | data[].reportType | string | N | 신고 유형 |
| | data[].subType | string | Y | 세부 구분 |
| | data[].bikeNo | string | Y | 대상 자전거 |
| | data[].status | string | N | 신고 상태 |
| | data[].finalDecision | string | Y | 최종 처리 결정 |
| | data[].hasReply | boolean | N | 답변 여부 |
| | data[].receivedAt | string | N | 접수 시각 |
| | data[].elapsedMinutes | integer | N | 경과 시간(분). 미종결은 지금까지, 종료는 종결 시각까지. 저장하지 않고 계산 |
| | data[].isLongPending | boolean | N | 장기 미처리 여부 |
| | page.nextCursor | string | Y | 다음 커서 |
| | page.size | integer | N | 적용한 페이지 크기 |

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | RPT_INVALID_PERIOD | 조회 시작일이 종료일보다 늦음 | F-RPT-02 E2 |
| 400 | RPT_INVALID_INPUT | 필터 값·커서·크기 오류 | 공통 설계 6.3 |
| 403 | RPT_FORBIDDEN | 역할이 지자체 MASTER·GENERAL이 아니거나 소속이 다름 | F-RPT-02 기본 2단계 |
| 403 | RPT_TENANT_ENDED | 운영 종료 확정 뒤 지자체 관리자의 요청 | F-RPT-02 기본 2단계(R-RPT-01) |

**요청 예시**

```http
GET /admin/report/reports?status=RECEIVED&isLongPending=true&size=20 HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
```

**응답 예시**

```json
{
  "data": [
    {
      "reportId": "0193d4e7-1da0-7fa4-a501-f4c7b1632001",
      "reportType": "BREAKDOWN",
      "subType": "BRAKE",
      "bikeNo": "001-000123",
      "status": "RECEIVED",
      "finalDecision": null,
      "hasReply": false,
      "receivedAt": "2026-12-18T09:00:00+09:00",
      "elapsedMinutes": 1740,
      "isLongPending": true
    }
  ],
  "page": { "nextCursor": null, "size": 20 }
}
```

<a id="api-rpt-05" name="api-rpt-05"></a>

### 2.5 API-RPT-05 관리자 신고 상세

- GET `/admin/report/reports/{reportId}` · F-RPT-02 신고 목록 · 상세 조회 · D-RPT-05·06·07
- 권한은 API-RPT-04와 같다. 결정 이력, 내부 메모, 회수 종결 요약을 함께 준다. 자전거의 현재 상태는 주지 않는다. 관리자 화면이 Rent F-RNT-13 자전거 목록·상태 이력 조회로 본다. 이용·반납 문제는 Rent F-RNT-12 대여·반납 내역 조회의 대여 상세에서 마지막 잠금 판정과 적용될 종료 시각을 본다(D-RPT-12).

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Tenant-ID | string | Y | 대상 지자체 | 소속 지자체와 같음 |
| path | reportId | string | Y | 신고 번호 | UUIDv7 |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.reportId ~ data.isLongPending | | | API-RPT-04의 목록 항목 전체 |
| | data.version | integer | N | 신고 버전. API-RPT-06·07에 그대로 보냄 |
| | data.reporterId | string | N | 신고자 회원 번호 |
| | data.isRidingAtReport | boolean | N | 신고 당시 대여 진행 중 여부 |
| | data.isLossInUse | boolean | N | 이용 중 분실 여부 |
| | data.content | string | Y | 신고 내용 |
| | data.locationLat | number | Y | 신고 위치 위도 |
| | data.locationLng | number | Y | 신고 위치 경도 |
| | data.lockedStationId | string | Y | 시민이 고른 잠근 대여소 |
| | data.rentalId | string | Y | 대여 번호 |
| | data.rentRequestId | string | Y | 대여 요청 번호 |
| | data.unlockTarget | string | Y | 잠금 해제 실패의 대상 구분 |
| | data.intakeResult | string | Y | rental이 답한 접수 반영 `result`. 값은 API-RPT-01의 응답과 같음 |
| | data.isTheftHold | boolean | N | 도난 보류 여부 |
| | data.holdReleasedAt | string | Y | 보류가 끝난 시각 |
| | data.publicReply | string | Y | 시민 공개 답변 |
| | data.repliedAt | string | Y | 답변 시각 |
| | data.decisions[] | array | N | 결정 이력. 처리 시각 오름차순. 없으면 빈 배열 |
| | data.decisions[].decisionId | string | N | 결정 이력 번호 |
| | data.decisions[].decision | string | N | 처리 결정 |
| | data.decisions[].decisionStatus | string | N | 결정의 반영 상태 |
| | data.decisions[].handlingMethod | string | Y | 처리 방식 |
| | data.decisions[].returnStationId | string | Y | 반납 보정의 반납 대여소 |
| | data.decisions[].siteResult | string | Y | 현장 확인 결과 |
| | data.decisions[].siteCheckedAt | string | Y | 현장 확인 시각 |
| | data.decisions[].siteStationId | string | Y | 위치 정정에서 확인한 대여소 |
| | data.decisions[].memo | string | Y | 내부 메모 |
| | data.decisions[].actorId | string | N | 담당자 계정 번호 |
| | data.decisions[].actorRole | string | N | 담당자 역할 |
| | data.decisions[].decidedAt | string | N | 처리 시각 |
| | data.decisions[].rentalResult | string | Y | rental이 답한 `result`. 값은 API-RPT-06의 응답과 같음 |
| | data.decisions[].rejectCode | string | Y | rental이 답한 `rejectCode`. 값은 API-RPT-06의 응답과 같음 |
| | data.decisions[].resultDetail | object | Y | 처리 결과의 대여·요금 변경 내용. 거절이면 rental이 답한 현재 상태 |
| | data.closure | object | Y | 종결 결과. 종료일 때만 |
| | data.closure.closeReason | string | N | 종료 사유 |
| | data.closure.closedAt | string | N | 종결 시각 |
| | data.closure.centerId | string | Y | 입고 정비센터 번호. 입고 완료일 때만 |

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 404 | RPT_REPORT_NOT_FOUND | 없는 신고 번호이거나 접수 반영이 확정되지 않은 신고. 다른 지자체의 신고는 이 지역에 없으므로 같은 응답 | F-RPT-02 E1 |
| 403 | RPT_FORBIDDEN | 역할·소속이 맞지 않음 | F-RPT-02 E1 |
| 403 | RPT_TENANT_ENDED | 운영 종료 확정 뒤 지자체 관리자의 요청 | F-RPT-02 E1(R-RPT-01) |

**요청 예시**

```http
GET /admin/report/reports/0193d4e7-1da0-7fa4-a501-f4c7b1632001 HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
```

**응답 예시**

```json
{
  "data": {
    "reportId": "0193d4e7-1da0-7fa4-a501-f4c7b1632001",
    "reportType": "LOSS",
    "subType": null,
    "bikeNo": "001-000123",
    "status": "CLOSED",
    "finalDecision": "SITE_CHECK",
    "hasReply": false,
    "receivedAt": "2026-12-19T09:00:00+09:00",
    "elapsedMinutes": 190,
    "isLongPending": false,
    "version": 3,
    "reporterId": "0193d4e7-1da0-7fa4-a501-f4c7b1632030",
    "isRidingAtReport": false,
    "isLossInUse": false,
    "content": "대여소에 자전거가 보이지 않습니다.",
    "locationLat": null,
    "locationLng": null,
    "lockedStationId": null,
    "rentalId": null,
    "rentRequestId": null,
    "unlockTarget": null,
    "intakeResult": null,
    "isTheftHold": false,
    "holdReleasedAt": null,
    "publicReply": null,
    "repliedAt": null,
    "decisions": [
      {
        "decisionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632040",
        "decision": "SITE_CHECK",
        "decisionStatus": "ACCEPTED",
        "handlingMethod": null,
        "returnStationId": null,
        "siteResult": "NOT_FOUND",
        "siteCheckedAt": "2026-12-19T12:00:00+09:00",
        "siteStationId": null,
        "memo": "현장 확인 결과 자전거 없음",
        "actorId": "0193d4e7-1da0-7fa4-a501-f4c7b1632050",
        "actorRole": "TENANT_GENERAL",
        "decidedAt": "2026-12-19T12:10:00+09:00",
        "rentalResult": "LOST_SET",
        "rejectCode": null,
        "resultDetail": {
          "bike": {
            "bikeNo": "001-000123",
            "usageStatus": "UNRECOVERED",
            "unrecoveredReason": "LOST",
            "currentStationId": null,
            "changedAt": "2026-12-19T12:10:00+09:00"
          }
        }
      }
    ],
    "closure": {
      "closeReason": "ADMIN",
      "closedAt": "2026-12-19T12:10:00+09:00",
      "centerId": null
    }
  }
}
```

<a id="api-rpt-06" name="api-rpt-06"></a>

### 2.6 API-RPT-06 처리 결정

- POST `/admin/report/reports/{reportId}/decisions` · F-RPT-03 신고 확인 · 처리 결정 · 답변 · D-RPT-02·06·11·12·13·20·21·25
- 권한은 API-RPT-04와 같다. 신고 상태가 접수이고 `version`이 저장된 값과 같을 때만 결정을 선점한다(`uq_decision_live`). report는 자전거 상태를 미리 조회하지 않는다(D-RPT-12).
- 결정 이력 번호는 report가 발급해 rental에 멱등 키로 준다. 수락된 결정은 번복하지 않는다. 거절된 뒤 다시 결정하면 새 번호를 쓴다.
- 결정별 처리
  - `RECOVERY_NEEDED`(고장·분실): 처리 중으로 바꾸고 회수 필요 목록(API-RPT-13)에 넣는다. rental을 부르지 않는다.
  - `CORRECTION`(이용·반납 문제): rental의 API-RNT-30(F-RNT-07 신고 처리 반영)에 결정 이력 번호(멱등 키), 처리자, 처리 방식, (반납 보정이면) 반납 대여소와 입력된 현장 확인 시각을 보낸다. 처음 보낼 때와 다시 확인할 때 모두 저장한 값(현장 확인 시각은 마이크로초까지)을 그대로 보낸다(D-RPT-25). 반납 확인 실패는 `RETURN_CORRECTION`, 대여 시작 때의 해제 실패는 `END_NO_CHARGE`, 임시잠금 해제 실패는 `END_AND_INSPECT`다. 대여 시작 때의 해제 실패도 `RETURN_CORRECTION`을 받고(신고 뒤에 다시 탄 대여의 `END_NO_CHARGE`는 rental이 `RESOLUTION_NOT_ALLOWED`로 거절하므로 이것으로 다시 결정), 임시잠금 해제 실패는 `siteCheckedAt`을 넣으면 받는다. 지금 대여 중인지와 현장 확인 시각이 필요한지는 rental이 판정한다(D-RPT-25). rental에는 rental의 처리 방식 코드로 바꿔 보낸다(3.4).
  - `NO_ISSUE`: 이용·반납 문제면 API-RNT-30에 `CLOSE_ONLY`(rental의 `NO_FIX`)로 보내 도난 보류를 푼다. 그 밖의 유형은 신고만 닫는다.
  - `SITE_CHECK`(분실): `NOT_FOUND`·`RELOCATED`면 rental의 API-RNT-33(F-RNT-25 고장 신고·미발견·위치 정정 반영)에 신고 번호, 결정 이력 번호(멱등 키), 현장 확인 결과, 현장 확인 시각, (위치 정정이면) 대여소를 보낸다. `NO_CHANGE`면 결과만 기록하고 닫는다.
  - `ANSWERED`(기타 문의): 답변을 저장하고 닫는다.
- 이번 요청으로 공개 답변을 새로 쓰거나 고쳤고 결정이 수락됐을 때만 EV-RPT-02를 남긴다. 다만 결정이 `PENDING`인 동안 공개 답변 저장(API-RPT-07·11)으로 최신 답변이 이미 등록·수정되었다면, 뒤늦은 수락 반영 시 신고는 닫되 최신 공개 답변은 유지하고 추가 EV-RPT-02를 발행하지 않는다(D-RPT-26). 결정·답변과 감사 기록(담당자, 메모, 변경 전후 상태, 요청 추적 번호)은 한 트랜잭션에 저장한다.
- 같은 신고에 확인 중인 결정이 있으면 새 결정을 만들지 않고 그 결정 이력 번호로 rental에 먼저 확인한다. 확인 결과에 따라 아래 오류 중 하나로 답하고, 관리자는 상세를 다시 읽는다.

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Tenant-ID | string | Y | 대상 지자체 | 소속 지자체와 같음 |
| path | reportId | string | Y | 신고 번호 | UUIDv7 |
| body | version | integer | Y | 읽은 신고 버전 | 저장된 값과 같아야 함 |
| body | decision | string | Y | 처리 결정 | 유형별 허용 결정(R-RPT-03) |
| body | handlingMethod | string | 조건부 | 처리 방식 | CORRECTION에 필수(CLOSE_ONLY 제외). 다른 결정에는 보내지 않음 |
| body | returnStationId | string | 조건부 | 반납 대여소 | RETURN_CORRECTION에 필수 |
| body | siteResult | string | 조건부 | 현장 확인 결과 | SITE_CHECK에 필수 |
| body | siteCheckedAt | string | 조건부 | 현장 확인 시각 | NOT_FOUND·RELOCATED에 필수. RETURN_CORRECTION에는 선택이고, 임시잠금 해제 실패 신고의 RETURN_CORRECTION에는 필수(없으면 409 `RPT_DECISION_NOT_ALLOWED`, D-RPT-25). 다른 처리 방식에는 보내지 않음. 지금보다 뒤가 아님 |
| body | siteStationId | string | 조건부 | 확인한 대여소 | RELOCATED에 필수 |
| body | memo | string | N | 내부 메모 | 최대 300자(안) |
| body | publicReply | string | 조건부 | 시민 공개 답변 | ANSWERED·NO_ISSUE에 필수. 그 밖에는 선택. 1~500자(안) |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 · 202 | data.reportId | string | N | 신고 번호 |
| | data.status | string | N | 변경된 신고 상태 |
| | data.version | integer | N | 바뀐 신고 버전 |
| | data.finalDecision | string | Y | 최종 처리 결정. 수락됐을 때만 |
| | data.decisionId | string | N | 결정 이력 번호 |
| | data.decisionStatus | string | N | 200은 ACCEPTED 또는 REJECTED, 202는 PENDING |
| | data.rentalResult | string | Y | rental이 답한 `result` 그대로. API-RNT-30은 `FIXED` 보정 완료, `FIX_ACCEPTED` 정정 접수됨, `CLOSED` 보정 없이 종료. API-RNT-33은 `LOST_SET` 미회수(분실)로 바꿈, `RELOCATED` 현재 대여소를 바꿈. 거절이면 `REJECTED`. rental을 부르지 않은 결정은 null |
| | data.rejectCode | string | Y | rental이 답한 `rejectCode` 그대로. REJECTED일 때만. API-RNT-30은 `ALREADY_RESOLVED`, `RESOLUTION_NOT_ALLOWED`, `STATION_NOT_FOUND`, `RENTAL_ENDED`, `RENTAL_IN_USE`, `REQUEST_PENDING`, `REQUEST_FAILED`. API-RNT-33은 `STATE_MISMATCH`, `OTHER_TENANT`, `BIKE_NOT_REGISTERED`, `STATION_NOT_FOUND` |
| | data.resultDetail | object | Y | rental 응답의 `rental`·`fee`·`bike` 객체를 받은 그대로 담음. REJECTED면 rental이 답한 현재 상태(`rental`, `bike`) 또는 이미 받아들인 처리(`acceptedDecisionId`, `acceptedResolution`). 항목 정의는 API-RNT-30·33 |
| | data.publicReply | string | Y | 시민 공개 답변 |
| | data.repliedAt | string | Y | 답변 시각 |
| | data.decidedAt | string | N | 처리 시각 |

- 200 + `REJECTED`는 F-RPT-03 E2·E3의 명시적 거절을 정상 응답으로 답하는 것이다. rental이 대기가 아님, 현장 확인 뒤 상태·대여소 변경, 타 지역, 처리 방식 불일치, 이미 종료된 대여, 신고 뒤 다시 타고 있는 대여, 해제 대기이거나 실패한 대여 요청으로 거절하면 사유와 현재 상태를 답하고 선점을 푼다. 신고는 닫지 않는다. 함께 보낸 공개 답변은 저장하지 않는다. 다시 결정하면 새 결정 이력 번호가 발급된다.
- 202 + `PENDING`은 F-RPT-03 E3의 '답만 끊김'이다. 같은 결정 이력 번호로 한 번 더 확인한 뒤에도 결과를 모르면 선점을 유지한다. 이용·반납 보정 연계는 신고를 처리 중(보정 대기)으로 둔다. 다음 결정 요청이 오면 같은 번호로 확인부터 하고, 요청이 없어도 F-RPT-09 도난 보류 신고 재알림의 10분 확인이 같은 번호로 확인한다(D-RPT-20). 수락이 확인되면 결과를 반영해 닫고, 명시적 거절이 확인되면 선점을 풀고 처리 중(보정 대기)이던 신고를 접수(`RECEIVED`)로 되돌린다(D-RPT-21). 관리자는 상세(API-RPT-05)의 결정 이력에서 결과를 본다.
- rental이 `FIX_ACCEPTED`(정정 접수됨)를 답하면 수락된 결과이므로 `FIXED`와 같이 신고를 닫는다(`status = CLOSED`, D-RPT-21). billing 반영을 기다리지 않고 보정을 다시 요청하지 않는다.

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | RPT_INVALID_INPUT | 결정에 필요한 값 누락, 필수 답변 비움, 길이·형식 오류, 현장 확인 시각이 지금보다 뒤이거나 받지 않는 결정에 보냄 | F-RPT-03 E1 |
| 403 | RPT_FORBIDDEN | 역할·소속이 맞지 않음 | F-RPT-03 E1 |
| 403 | RPT_TENANT_ENDED | 운영 종료 확정 뒤 지자체 관리자의 요청 | F-RPT-03 E1(R-RPT-01) |
| 404 | RPT_REPORT_NOT_FOUND | 없는 신고 번호이거나 접수 반영이 확정되지 않은 신고 | F-RPT-03 E1 |
| 409 | RPT_DECISION_NOT_ALLOWED | 신고 유형에 허용되지 않는 결정이거나 처리 방식이 세부 구분과 맞지 않음(현장 확인 시각이 없는 임시잠금 해제 실패의 반납 보정 포함). 신고 상태가 접수가 아님 | F-RPT-03 E1 |
| 409 | RPT_VERSION_CONFLICT | 신고 버전이 다름(다른 관리자가 먼저 바꿈) | F-RPT-03 E1 |
| 409 | RPT_DECISION_IN_PROGRESS | 앞선 결정의 결과가 아직 확인되지 않음. 반대 결정을 막음 | F-RPT-03 E1·E3 |
| 409 | RPT_DECISION_ALREADY_ACCEPTED | 이미 수락된 결정이 있음. 덮어쓰지 않음 | F-RPT-03 E1 |

**요청 예시**

```http
POST /admin/report/reports/0193d4e7-1da0-7fa4-a501-f4c7b1632001/decisions HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
Content-Type: application/json

{
  "version": 1,
  "decision": "CORRECTION",
  "handlingMethod": "RETURN_CORRECTION",
  "returnStationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632020",
  "memo": "잠금 기록과 위치로 반납 확인",
  "publicReply": "반납으로 보정했습니다."
}
```

**응답 예시**

```json
{
  "data": {
    "reportId": "0193d4e7-1da0-7fa4-a501-f4c7b1632001",
    "status": "CLOSED",
    "version": 3,
    "finalDecision": "CORRECTION",
    "decisionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632040",
    "decisionStatus": "ACCEPTED",
    "rentalResult": "FIXED",
    "rejectCode": null,
    "resultDetail": {
      "rental": {
        "rentalId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632010",
        "status": "ENDED",
        "endReason": "ADMIN_RETURN",
        "endedAt": "2026-12-19T13:55:00+09:00",
        "returnStationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632020"
      },
      "fee": { "feeRevision": 1, "feeAmount": 1000, "correctionCause": null, "isFeeChanged": true },
      "bike": { "bikeNo": "001-000123", "usageStatus": "IDLE", "unrecoveredReason": null, "currentStationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632020" }
    },
    "publicReply": "반납으로 보정했습니다.",
    "repliedAt": "2026-12-19T15:10:00+09:00",
    "decidedAt": "2026-12-19T15:10:00+09:00"
  }
}
```

<a id="api-rpt-07" name="api-rpt-07"></a>

### 2.7 API-RPT-07 공개 답변 저장

- PUT `/admin/report/reports/{reportId}/reply` · F-RPT-03 신고 확인 · 처리 결정 · 답변 A3 · D-RPT-06·13
- 권한은 API-RPT-04와 같다. 처리 결정 없이 공개 답변만 새로 쓰거나 고친다. 신고 상태와 결정은 바꾸지 않고, 종료된 신고에도 쓸 수 있다(운영 종료 확정 뒤의 API-RPT-11은 미종결 신고만).
- 내용이 실제로 바뀌었을 때만 답변 차수를 올리고 EV-RPT-02를 남긴다. 첫 답변은 `NEW`, 그 뒤는 `EDIT`다. 같은 내용을 다시 보내면 바꾸지 않고 현재 값을 답한다.

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Tenant-ID | string | Y | 대상 지자체 | 소속 지자체와 같음 |
| path | reportId | string | Y | 신고 번호 | UUIDv7 |
| body | version | integer | Y | 읽은 신고 버전 | 저장된 값과 같아야 함 |
| body | publicReply | string | Y | 시민 공개 답변 | 1~500자(안). 공백만은 안 됨 |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.reportId | string | N | 신고 번호 |
| | data.status | string | N | 신고 상태. 바뀌지 않음 |
| | data.version | integer | N | 신고 버전 |
| | data.publicReply | string | N | 저장된 답변 |
| | data.repliedAt | string | N | 답변 시각 |
| | data.replySeq | integer | N | 답변 차수 |
| | data.changeKind | string | Y | 이번 요청으로 남긴 구분. 바뀐 것이 없으면 null |

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | RPT_INVALID_INPUT | 답변을 비움, 길이 초과 | F-RPT-03 E1 |
| 403 | RPT_FORBIDDEN | 역할·소속이 맞지 않음 | F-RPT-03 E1 |
| 403 | RPT_TENANT_ENDED | 운영 종료 확정 뒤 지자체 관리자의 요청 | F-RPT-03 E1(R-RPT-01) |
| 404 | RPT_REPORT_NOT_FOUND | 없는 신고 번호이거나 접수 반영이 확정되지 않은 신고 | F-RPT-03 E1 |
| 409 | RPT_VERSION_CONFLICT | 신고 버전이 다름 | F-RPT-03 E1 |

**요청 예시**

```http
PUT /admin/report/reports/0193d4e7-1da0-7fa4-a501-f4c7b1632001/reply HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
Content-Type: application/json

{
  "version": 3,
  "publicReply": "반납으로 보정했고 초과 요금은 정정됩니다."
}
```

**응답 예시**

```json
{
  "data": {
    "reportId": "0193d4e7-1da0-7fa4-a501-f4c7b1632001",
    "status": "CLOSED",
    "version": 4,
    "publicReply": "반납으로 보정했고 초과 요금은 정정됩니다.",
    "repliedAt": "2026-12-19T16:00:00+09:00",
    "replySeq": 2,
    "changeKind": "EDIT"
  }
}
```

<a id="api-rpt-08" name="api-rpt-08"></a>

### 2.8 API-RPT-08 종료 지자체 신고 목록

- GET `/central/report/reports` · F-RPT-02 신고 목록 · 상세 조회 · D-RPT-11, Gateway D-GWY-11
- 중앙 MASTER만 쓴다. `X-Tenant-ID`로 고른 지역의 운영 종료가 적용 확정된 뒤에만 답한다. 그 전이거나 종료 예정만 있으면 거절한다. 중앙 GENERAL은 쓸 수 없다.
- 조회 범위는 그 지역의 신고 전체다. 종결된 신고도 목록과 상세(API-RPT-09)에 나온다. 결정(API-RPT-10)과 답변(API-RPT-11)은 미종결 신고에만 한다(D-RPT-11).
- 지역이 철거되면 Gateway가 410으로 답하고 report에 오지 않는다.

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Tenant-ID | string | Y | 화면에서 고른 지자체 | 001~999. 배포 지자체와 같음 |
| query | status ~ size | | N | API-RPT-04의 쿼리와 같음 | API-RPT-04와 같음 |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data[], page | | | API-RPT-04의 응답과 같음 |

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | RPT_INVALID_PERIOD | 조회 시작일이 종료일보다 늦음 | F-RPT-02 E2 |
| 400 | RPT_INVALID_INPUT | 필터 값·커서·크기 오류 | 공통 설계 6.3 |
| 403 | RPT_FORBIDDEN | 중앙 MASTER가 아님 | F-RPT-02 기본 2단계 |
| 403 | RPT_TENANT_NOT_ENDED | 운영 종료가 적용 확정되지 않은 지자체 | F-RPT-02 기본 2단계(R-RPT-01) |

**요청 예시**

```http
GET /central/report/reports?status=IN_PROGRESS HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
```

**응답 예시**

```json
{
  "data": [
    {
      "reportId": "0193d4e7-1da0-7fa4-a501-f4c7b1632002",
      "reportType": "BREAKDOWN",
      "subType": "PEDAL",
      "bikeNo": "001-000456",
      "status": "IN_PROGRESS",
      "finalDecision": "RECOVERY_NEEDED",
      "hasReply": false,
      "receivedAt": "2026-12-10T10:00:00+09:00",
      "elapsedMinutes": 13200,
      "isLongPending": true
    }
  ],
  "page": { "nextCursor": null, "size": 20 }
}
```

<a id="api-rpt-09" name="api-rpt-09"></a>

### 2.9 API-RPT-09 종료 지자체 신고 상세

- GET `/central/report/reports/{reportId}` · F-RPT-02 신고 목록 · 상세 조회 · D-RPT-11
- 권한은 API-RPT-08과 같다.

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Tenant-ID | string | Y | 화면에서 고른 지자체 | 001~999 |
| path | reportId | string | Y | 신고 번호 | UUIDv7 |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data | | | API-RPT-05의 응답과 같음 |

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 404 | RPT_REPORT_NOT_FOUND | 없는 신고 번호이거나 접수 반영이 확정되지 않은 신고 | F-RPT-02 E1 |
| 403 | RPT_FORBIDDEN | 중앙 MASTER가 아님 | F-RPT-02 E1 |
| 403 | RPT_TENANT_NOT_ENDED | 운영 종료가 적용 확정되지 않은 지자체 | F-RPT-02 E1(R-RPT-01) |

**요청 예시**

```http
GET /central/report/reports/0193d4e7-1da0-7fa4-a501-f4c7b1632002 HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
```

**응답 예시**

```json
{
  "data": {
    "reportId": "0193d4e7-1da0-7fa4-a501-f4c7b1632002",
    "reportType": "INQUIRY",
    "subType": null,
    "bikeNo": null,
    "status": "RECEIVED",
    "finalDecision": null,
    "hasReply": false,
    "receivedAt": "2026-12-10T10:00:00+09:00",
    "elapsedMinutes": 13200,
    "isLongPending": true,
    "version": 1,
    "reporterId": "0193d4e7-1da0-7fa4-a501-f4c7b1632030",
    "isRidingAtReport": false,
    "isLossInUse": false,
    "content": "운영 종료 뒤 남은 이용권은 어떻게 되나요?",
    "locationLat": null,
    "locationLng": null,
    "lockedStationId": null,
    "rentalId": null,
    "rentRequestId": null,
    "unlockTarget": null,
    "intakeResult": null,
    "isTheftHold": false,
    "holdReleasedAt": null,
    "publicReply": null,
    "repliedAt": null,
    "decisions": [],
    "closure": null
  }
}
```

<a id="api-rpt-10" name="api-rpt-10"></a>

### 2.10 API-RPT-10 종료 지자체 처리 결정

- POST `/central/report/reports/{reportId}/decisions` · F-RPT-03 신고 확인 · 처리 결정 · 답변 · D-RPT-11, Rent D-RNT-58
- 권한은 API-RPT-08과 같다. 처리 내용, 결정별 rental 호출, 응답의 뜻은 API-RPT-06과 같다. 결정 이력의 `actorRole`은 `CENTRAL_MASTER`로 남는다.

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Tenant-ID | string | Y | 화면에서 고른 지자체 | 001~999 |
| path | reportId | string | Y | 신고 번호 | UUIDv7 |
| body | version ~ publicReply | | | API-RPT-06의 본문과 같음 | API-RPT-06과 같음 |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 · 202 | data | | | API-RPT-06의 응답과 같음. 200의 REJECTED(F-RPT-03 E2·E3)와 202의 PENDING(F-RPT-03 E3)도 같음 |

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | RPT_INVALID_INPUT | 결정에 필요한 값 누락, 필수 답변 비움, 길이·형식 오류, 현장 확인 시각이 지금보다 뒤이거나 받지 않는 결정에 보냄 | F-RPT-03 E1 |
| 403 | RPT_FORBIDDEN | 중앙 MASTER가 아님 | F-RPT-03 E1 |
| 403 | RPT_TENANT_NOT_ENDED | 운영 종료가 적용 확정되지 않은 지자체 | F-RPT-03 E1(R-RPT-01) |
| 404 | RPT_REPORT_NOT_FOUND | 없는 신고 번호이거나 접수 반영이 확정되지 않은 신고 | F-RPT-03 E1 |
| 409 | RPT_DECISION_NOT_ALLOWED | 유형에 허용되지 않는 결정이거나 처리 방식이 세부 구분과 맞지 않음(현장 확인 시각이 없는 임시잠금 해제 실패의 반납 보정 포함), 접수가 아닌 상태 | F-RPT-03 E1 |
| 409 | RPT_VERSION_CONFLICT | 신고 버전이 다름 | F-RPT-03 E1 |
| 409 | RPT_DECISION_IN_PROGRESS | 앞선 결정의 결과가 아직 확인되지 않음 | F-RPT-03 E1·E3 |
| 409 | RPT_DECISION_ALREADY_ACCEPTED | 이미 수락된 결정이 있음 | F-RPT-03 E1 |

**요청 예시**

```http
POST /central/report/reports/0193d4e7-1da0-7fa4-a501-f4c7b1632002/decisions HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
Content-Type: application/json

{
  "version": 1,
  "decision": "ANSWERED",
  "publicReply": "남은 이용권은 지자체 환불 기준에 따라 처리됩니다."
}
```

**응답 예시**

```json
{
  "data": {
    "reportId": "0193d4e7-1da0-7fa4-a501-f4c7b1632002",
    "status": "CLOSED",
    "version": 2,
    "finalDecision": "ANSWERED",
    "decisionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632041",
    "decisionStatus": "ACCEPTED",
    "rentalResult": null,
    "rejectCode": null,
    "resultDetail": null,
    "publicReply": "남은 이용권은 지자체 환불 기준에 따라 처리됩니다.",
    "repliedAt": "2026-12-19T15:10:00+09:00",
    "decidedAt": "2026-12-19T15:10:00+09:00"
  }
}
```

<a id="api-rpt-11" name="api-rpt-11"></a>

### 2.11 API-RPT-11 종료 지자체 공개 답변 저장

- PUT `/central/report/reports/{reportId}/reply` · F-RPT-03 신고 확인 · 처리 결정 · 답변 A3 · D-RPT-11
- 권한은 API-RPT-08과 같다. 처리 내용은 API-RPT-07과 같다. 다만 미종결(`RECEIVED`·`IN_PROGRESS`) 신고에만 쓴다. 종결된 신고의 답변을 쓰거나 고치는 요청은 거절한다(D-RPT-11).

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Tenant-ID | string | Y | 화면에서 고른 지자체 | 001~999 |
| path | reportId | string | Y | 신고 번호 | UUIDv7 |
| body | version, publicReply | | Y | API-RPT-07의 본문과 같음 | API-RPT-07과 같음 |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data | | | API-RPT-07의 응답과 같음 |

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | RPT_INVALID_INPUT | 답변을 비움, 길이 초과 | F-RPT-03 E1 |
| 403 | RPT_FORBIDDEN | 중앙 MASTER가 아님 | F-RPT-03 E1 |
| 403 | RPT_TENANT_NOT_ENDED | 운영 종료가 적용 확정되지 않은 지자체 | F-RPT-03 E1(R-RPT-01) |
| 404 | RPT_REPORT_NOT_FOUND | 없는 신고 번호이거나 접수 반영이 확정되지 않은 신고 | F-RPT-03 E1 |
| 409 | RPT_REPLY_NOT_ALLOWED | 종결된 신고(`CLOSED`)의 답변을 쓰거나 고치려 함 | F-RPT-03 E1(D-RPT-11) |
| 409 | RPT_VERSION_CONFLICT | 신고 버전이 다름 | F-RPT-03 E1 |

**요청 예시**

```http
PUT /central/report/reports/0193d4e7-1da0-7fa4-a501-f4c7b1632003/reply HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
Content-Type: application/json

{
  "version": 2,
  "publicReply": "회수 작업을 진행하고 있습니다. 완료되면 다시 안내하겠습니다."
}
```

**응답 예시**

```json
{
  "data": {
    "reportId": "0193d4e7-1da0-7fa4-a501-f4c7b1632003",
    "status": "IN_PROGRESS",
    "version": 3,
    "publicReply": "회수 작업을 진행하고 있습니다. 완료되면 다시 안내하겠습니다.",
    "repliedAt": "2026-12-19T16:00:00+09:00",
    "replySeq": 1,
    "changeKind": "NEW"
  }
}
```

<a id="api-rpt-12" name="api-rpt-12"></a>

### 2.12 API-RPT-12 미처리 신고 집계

- GET `/central/report/unprocessed-summary` · F-RPT-05 지자체별 미처리 · 장기 미처리 신고 집계 조회 · D-RPT-05·14·18
- 중앙 MASTER·GENERAL이 쓴다. 지자체의 운영 상태와 상관없이 답한다. 한 번에 `X-Tenant-ID`로 고른 한 지자체의 건수만 답하고, 중앙 관리자 웹이 지자체마다 요청해 표와 합계를 만든다. 응답하지 않는 지자체는 합계에서 뺀다(D-RPT-14).
- 신고자, 신고 내용, 자전거 번호는 주지 않는다. 접수 반영이 확정된 신고만 센다.
- 기능 카드에 예외 흐름이 없다. 권한 오류만 있다.

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Tenant-ID | string | Y | 집계할 지자체 | 001~999 |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.tenantId | string | N | 지자체 번호 |
| | data.receivedCount | integer | N | 접수 건수. 담당자의 결정을 기다리는 신고 |
| | data.inProgressCount | integer | N | 처리 중 건수. 회수 대기·진행과 이용·반납 보정 대기를 모두 포함 |
| | data.longPendingCount | integer | N | 장기 미처리 건수. 접수 + 처리 중 가운데 접수 후 24시간 초과 |
| | data.countedAt | string | N | 센 시각 |

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 403 | RPT_FORBIDDEN | 중앙 MASTER·GENERAL이 아님 | 공통 설계 6.3(R-RPT-01) |

**요청 예시**

```http
GET /central/report/unprocessed-summary HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
```

**응답 예시**

```json
{
  "data": {
    "tenantId": "001",
    "receivedCount": 6,
    "inProgressCount": 4,
    "longPendingCount": 3,
    "countedAt": "2026-12-19T14:00:00+09:00"
  }
}
```

## 3. 내부 API

내부 요청은 같은 지역의 서비스와 중앙 서비스만 보낸다. 모든 내부 API는 아래 헤더를 받고, `X-Tenant-ID`가 배포 지자체와 다르면 403 `RPT_REGION_MISMATCH`로 답한다. 조회만 하므로 멱등 키가 없다. report는 이 요청 안에서 다른 서비스를 부르지 않는다(공통 규격 3.2).

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Tenant-ID | string | Y | 대상 지자체 | 001~999, 배포 지자체와 같음 |
| header | X-Internal-Service | string | Y | 호출 서비스 | API마다 허용한 서비스 |
| header | X-Internal-Token | string | Y | 내부 인증 | 공통 규격 3장 |
| header | X-Request-ID | string | Y | 요청 추적 번호 | 받은 값을 로그에 남김 |

<a id="api-rpt-13" name="api-rpt-13"></a>

### 3.1 API-RPT-13 회수 필요 신고 목록

- GET `/internal/report/recovery-targets` · F-RPT-06 회수 대상 신고 상태 조회 · D-RPT-03·18
- 부르는 서비스: 같은 지역의 field-ops. 10분(안)마다 F-FOP-09의 판단에서 rental의 F-RNT-31 현장 현황 조회와 함께 부른다.
- 처리 중이면서 최종 결정이 회수 필요인 신고를 답한다. 신고만으로 현재 위치나 회수 가능 여부를 답하지 않는다. field-ops가 현장 현황과 자전거 번호로 결합하고 중복을 없앤다. 고장·분실은 위치를 받지 않으므로 신고 위치를 주지 않는다.
- 무응답일 때: field-ops는 기존 유효 계획을 유지하고 오류를 기록한 뒤 다음 주기에 다시 부른다(FieldOps F-FOP-09 E3). report는 다시 보내지 않는다.

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | 공통 내부 헤더 | | Y | 3장 머리의 표 | X-Internal-Service = field-ops |
| query | cursor | string | N | 다음 페이지 커서 | 서버가 준 값 |
| query | size | integer | N | 페이지 크기 | 1~500, 기본 500(안) |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data[].reportId | string | N | 신고 번호 |
| | data[].bikeNo | string | N | 대상 자전거 식별번호 |
| | data[].reportType | string | N | BREAKDOWN 또는 LOSS |
| | data[].subType | string | Y | 고장 세부 유형 |
| | data[].contentSummary | string | N | 신고 내용 요약. 신고 내용의 앞 100자(안) |
| | data[].receivedAt | string | N | 접수 시각 |
| | page.nextCursor | string | Y | 다음 커서. 신고 번호 오름차순 |
| | page.size | integer | N | 적용한 페이지 크기 |

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 403 | RPT_REGION_MISMATCH | 대상 지자체가 배포 지자체와 다름 | F-RPT-06 E1 |
| 400 | RPT_INVALID_INPUT | 커서·크기 오류 | 공통 설계 6.3 |

**요청 예시**

```http
GET /internal/report/recovery-targets HTTP/1.1
X-Tenant-ID: 001
X-Internal-Service: field-ops
X-Internal-Token: <internal-token>
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632200
```

**응답 예시**

```json
{
  "data": [
    {
      "reportId": "0193d4e7-1da0-7fa4-a501-f4c7b1632002",
      "bikeNo": "001-000456",
      "reportType": "BREAKDOWN",
      "subType": "PEDAL",
      "contentSummary": "페달이 헛돕니다.",
      "receivedAt": "2026-12-19T10:00:00+09:00"
    }
  ],
  "page": { "nextCursor": null, "size": 500 }
}
```

<a id="api-rpt-14" name="api-rpt-14"></a>

### 3.2 API-RPT-14 회수 배정 전 단건 검증

- GET `/internal/report/reports/{reportId}/recovery-eligibility` · F-RPT-06 회수 대상 신고 상태 조회 · D-RPT-03
- 부르는 서비스: 같은 지역의 field-ops. 관리자의 수동 배정(FieldOps F-FOP-03) 직전에 부른다.
- 신고 상태가 처리 중이고 최종 결정이 회수 필요일 때만 회수 대상이라고 답한다. 배정 불가는 오류가 아니라 200의 `isEligible = false`와 사유로 답한다(F-RPT-06 E1·E2). field-ops가 무응답과 배정 불가를 구분하게 하기 위해서다.
- 무응답일 때: field-ops는 배정을 거절하고 신고 상태 확인을 안내한다(FieldOps F-FOP-03 E2).

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | 공통 내부 헤더 | | Y | 3장 머리의 표 | X-Internal-Service = field-ops |
| path | reportId | string | Y | 신고 번호 | UUIDv7 |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.reportId | string | N | 물어본 신고 번호 |
| | data.isEligible | boolean | N | 신고가 회수 대상인지(배정 가능 여부) |
| | data.ineligibleReason | string | Y | 불가 사유. REPORT_NOT_FOUND 신고가 없거나 다른 지자체의 신고(F-RPT-06 E1), NOT_IN_PROGRESS 신고 상태가 처리 중이 아님(E2), NOT_RECOVERY_DECISION 최종 결정이 회수 필요가 아님(E2) |
| | data.bikeNo | string | Y | 대상 자전거 식별번호. 신고가 없으면 null |
| | data.contentSummary | string | Y | 신고 내용 요약. 앞 100자(안) |
| | data.status | string | Y | 신고 상태 |
| | data.finalDecision | string | Y | 최종 처리 결정 |

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 200 | — | 신고 없음·다른 지자체의 신고는 `ineligibleReason = REPORT_NOT_FOUND` | F-RPT-06 E1 |
| 200 | — | 처리 중이 아니거나 회수 필요가 아니면 `NOT_IN_PROGRESS`·`NOT_RECOVERY_DECISION` | F-RPT-06 E2 |
| 403 | RPT_REGION_MISMATCH | 대상 지자체가 배포 지자체와 다름 | F-RPT-06 E1 |

**요청 예시**

```http
GET /internal/report/reports/0193d4e7-1da0-7fa4-a501-f4c7b1632002/recovery-eligibility HTTP/1.1
X-Tenant-ID: 001
X-Internal-Service: field-ops
X-Internal-Token: <internal-token>
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632201
```

**응답 예시**

```json
{
  "data": {
    "reportId": "0193d4e7-1da0-7fa4-a501-f4c7b1632002",
    "isEligible": true,
    "ineligibleReason": null,
    "bikeNo": "001-000456",
    "contentSummary": "페달이 헛돕니다.",
    "status": "IN_PROGRESS",
    "finalDecision": "RECOVERY_NEEDED"
  }
}
```

<a id="api-rpt-15" name="api-rpt-15"></a>

### 3.3 API-RPT-15 운영 종료 정리 확인

- GET `/internal/report/cleanup-checks` · F-RPT-08 지자체 운영 종료 반영 및 정리 확인 조회 · D-RPT-09·18·24
- 부르는 서비스: tenant(Tenant F-TNT-12 정리 확인). 지자체 번호와 실제 종료 확정 번호를 보낸다.
- 운영 종료 반영 완료는 사본의 현재 상태가 운영 종료이고 반영한 현재 적용 번호가 받은 번호 이상일 때만 참이다. 종료 예정만 받았거나 최신 변경 번호만 큰 것은 거짓이다. 잔여 미종결 신고 수는 접수 반영이 확정된 접수 + 처리 중 건수이고, 접수 반영이 확인 중인 신고 수는 따로 답한다. tenant는 반영 완료가 참이고 두 수가 모두 0건일 때 정리 조건을 충족한 것으로 본다(D-RPT-24).
- 받은 번호가 반영한 번호보다 크면 거짓으로 답하고(F-RPT-08 E2), 응답과 따로 Tenant F-TNT-14 지자체 최신 상태 확인([API-TNT-29](../tenant/Tenant_API명세서.md#api-tnt-29))을 한 번 불러 사본을 맞춘다. 이 응답 안에서는 tenant를 부르지 않는다.
- 무응답일 때: tenant는 그 지자체의 정리를 보류하고 다음 날 다시 확인한다.

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | 공통 내부 헤더 | | Y | 3장 머리의 표 | X-Internal-Service = tenant |
| query | endAppliedNo | integer | Y | 실제 종료 확정 번호(운영 종료를 적용 확정한 상태 변경 번호) | 1 이상 |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.tenantId | string | N | 지자체 번호 |
| | data.appliedNo | integer | Y | report가 반영한 현재 적용 번호. 사본이 아직 없으면 null |
| | data.isEndReflected | boolean | N | 운영 종료 반영 완료 여부 |
| | data.openReportCount | integer | N | 잔여 미종결 신고 수(접수 + 처리 중) |
| | data.pendingIntakeCount | integer | N | 접수 반영이 확인 중인 신고 수 |

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 200 | — | 받은 번호가 반영한 현재 적용 번호보다 크면 `isEndReflected = false` | F-RPT-08 E2 |
| 400 | RPT_INVALID_INPUT | 실제 종료 확정 번호 누락·형식 오류 | 공통 설계 6.3 |
| 403 | RPT_REGION_MISMATCH | 대상 지자체가 배포 지자체와 다름 | 공통 규격 3.2 |

F-RPT-08 E1(이미 반영한 운영 종료 이벤트의 중복 수신)은 이벤트 처리의 예외라 5장에 있다.

**요청 예시**

```http
GET /internal/report/cleanup-checks?endAppliedNo=42 HTTP/1.1
X-Tenant-ID: 001
X-Internal-Service: tenant
X-Internal-Token: <internal-token>
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632202
```

**응답 예시**

```json
{
  "data": {
    "tenantId": "001",
    "appliedNo": 42,
    "isEndReflected": true,
    "openReportCount": 2,
    "pendingIntakeCount": 0
  }
}
```

### 3.4 호출하는 상대 API

요청·응답은 제공하는 서비스의 API 명세서가 정한다. 모든 호출은 한 단계이고 제한 시간은 3초다. `X-Tenant-ID`, `X-Internal-Service: report`, `X-Internal-Token`, `X-Request-ID`를 보내고, rental을 부를 때는 `Idempotency-Key`에 본문의 멱등 키(신고 번호 또는 결정 이력 번호)와 같은 값을 넣는다.

| 제공 서비스 | API 번호·경로 | 기능 번호와 이름 | 쓰는 목적 | 무응답 처리 |
|---|---|---|---|---|
| 지역 rental | [API-RNT-28](../rental/Rent_API명세서.md#api-rnt-28) POST `/internal/rental/user-reports/unlock-failures` | F-RNT-05 잠금 해제 실패 신고 반영 | API-RPT-01의 잠금 해제 실패. 멱등 키는 신고 번호 | 같은 신고 번호로 바로 한 번 다시 보냄. 계속 불명이면 `PENDING`으로 두고 202. 같은 요청 고유값이 다시 오거나 F-RPT-09 도난 보류 신고 재알림의 10분 확인이 돌 때 같은 신고 번호로 다시 보냄(rental이 처음 결과를 답함, D-RPT-20) |
| 지역 rental | [API-RNT-29](../rental/Rent_API명세서.md#api-rnt-29) POST `/internal/rental/user-reports/return-failures` | F-RNT-06 반납 확인 실패 신고 반영 | API-RPT-01의 반납 확인 실패. 멱등 키는 신고 번호 | 위와 같음 |
| 지역 rental | [API-RNT-31](../rental/Rent_API명세서.md#api-rnt-31) POST `/internal/rental/theft-reports` | F-RNT-21 대여자 도난 신고 반영 | API-RPT-01의 이용 중 분실. 멱등 키는 신고 번호 | 위와 같음. 재시도 때 대여가 끝났어도 비이용 중 제보로 새로 만들지 않는다 |
| 지역 rental | [API-RNT-32](../rental/Rent_API명세서.md#api-rnt-32) POST `/internal/rental/bikes/{bikeNo}/breakdown-reports` | F-RNT-25 고장 신고·미발견·위치 정정 반영(고장 신고) | API-RPT-01의 고장. 멱등 키는 신고 번호. report는 bike를 부르지 않는다 | 위와 같음 |
| 지역 rental | [API-RNT-30](../rental/Rent_API명세서.md#api-rnt-30) POST `/internal/rental/user-reports/{reportId}/resolutions` | F-RNT-07 신고 처리 반영 | API-RPT-06·10의 이용·반납 보정 연계와 이용·반납 문제의 이상 없음. 멱등 키는 결정 이력 번호 | 같은 결정 이력 번호로 바로 한 번 다시 보냄. 계속 불명이면 결정을 `PENDING`으로 두고 202, 반대 결정을 막음. 다음 결정 요청 때나 F-RPT-09 도난 보류 신고 재알림의 10분 확인 때 같은 번호로 다시 보냄(D-RPT-20) |
| 지역 rental | [API-RNT-33](../rental/Rent_API명세서.md#api-rnt-33) POST `/internal/rental/bikes/{bikeNo}/site-checks` | F-RNT-25 고장 신고·미발견·위치 정정 반영(미발견·위치 정정) | API-RPT-06·10의 현장 확인 결과 `NOT_FOUND`·`RELOCATED`. 멱등 키는 결정 이력 번호 | 위와 같음 |
| 중앙 tenant | [API-TNT-29](../tenant/Tenant_API명세서.md#api-tnt-29) GET `/internal/tenant/tenants/{tenantId}/status` | F-TNT-14 지자체 최신 상태 확인 | F-RPT-08의 하루 한 번 사본 대조, 사본이 없을 때의 첫 조회, API-RPT-15에서 종료 미반영으로 답한 뒤의 한 번. 경로의 `tenantId`는 배포 지자체 번호(`X-Tenant-ID`와 같은 값)이고 `reservationNo`는 보내지 않는다. 멱등 키 없음 | 무응답과 503 `TNT_SOURCE_UNAVAILABLE`, 403·404 모두 사본을 그대로 두고 다음 대조에서 다시 맞춘다 |

관리자 화면이 쓰는 Rent F-RNT-13 자전거 목록·상태 이력 조회와 F-RNT-12 대여·반납 내역 조회는 화면이 rental을 직접 부르는 것이라 이 표에 없다(D-RPT-12).

**tenant의 답을 받아 옮겨 저장하는 값.** API-TNT-29의 응답과 EV-TNT-02의 payload는 같은 이름을 쓴다. report는 아래 값만 `tenant_snapshot`에 옮겨 저장한다. 상태 코드(`REGISTERED`·`READY`·`ACTIVE`·`PAUSED`·`ENDED`)는 바꾸지 않는다.

| tenant의 필드 | API-TNT-29 | EV-TNT-02 | `tenant_snapshot` 컬럼 | 반영 조건 |
|---|---|---|---|---|
| `operationStatus` | data.operationStatus | payload.operationStatus | `current_status` | `appliedNo`가 사본의 `applied_no`보다 클 때만. 이벤트는 `changeType = APPLY`일 때만 |
| `appliedNo` | data.appliedNo | payload.appliedNo | `applied_no` | 위와 같음 |
| `appliedAt` | data.appliedAt | payload.appliedAt | `applied_at` | 위와 같음 |
| 최신 변경 번호 | data.latestChangeNo | payload.changeNo | `latest_change_no` | 사본보다 클 때만. 아래 예정 세 값과 함께 바꿈 |
| `reservation.reservationNo` | data.reservation | payload.reservation | `reservation_no` | `reservation`이 null이면 세 컬럼을 비움 |
| `reservation.targetStatus` | 위와 같음 | 위와 같음 | `scheduled_status` | 위와 같음 |
| `reservation.effectiveAt` | 위와 같음 | 위와 같음 | `scheduled_at` | 위와 같음 |

`flags`, `previousAppliedNo`, `closedReservationNo`, `terminationType`, `endedAt`, `cleanupCompletedAt`, `reservationResult`, `checkedAt`은 쓰지 않는다. report는 예정으로 막는 업무가 없어 `reservation.flags`도 쓰지 않는다.

**rental에 보낼 때 바꾸는 이름과 값.** report의 저장 값과 외부 API의 값(ERD 3장)은 그대로 두고, rental을 부를 때만 rental의 이름과 값으로 바꾼다.

| report의 값 | rental에 보내는 값 | API |
|---|---|---|
| `unlockTarget = RENT_REQUEST` | `targetType = RENT_REQUEST` | API-RNT-28 |
| `unlockTarget = TEMP_LOCK` | `targetType = RENTAL` | API-RNT-28 |
| `handlingMethod = RETURN_CORRECTION` | `resolution = RETURN_FIX` | API-RNT-30 |
| `handlingMethod = END_NO_CHARGE` | `resolution = NO_CHARGE_END` | API-RNT-30 |
| `handlingMethod = END_AND_INSPECT` | `resolution = END_AND_CHECK` | API-RNT-30 |
| `handlingMethod = CLOSE_ONLY` | `resolution = NO_FIX` | API-RNT-30 |
| `siteResult = NOT_FOUND` · `RELOCATED` | `siteResult` 같은 값. `NO_CHANGE`는 보내지 않음 | API-RNT-33 |
| `subType`(BRAKE · PEDAL · LOCK · OTHER) | `faultType` 같은 값 | API-RNT-32 |
| `receivedAt` | `reportedAt` | API-RNT-28·29·31·32 |
| `X-User-ID`(신고자) | `reporterId` | API-RNT-28·29·31 |
| `locationLat`, `locationLng` | `latitude`, `longitude` | API-RNT-28·29 |
| `lockedStationId`, `sessionEndEvidence`, `content` | 같은 이름. 입력된 것만 | API-RNT-28·29 |
| `actorId`(처리자) | `handlerId` | API-RNT-30 |
| `returnStationId` | 같은 이름 | API-RNT-30 |
| `siteCheckedAt`, `siteStationId` | `checkedAt`, `stationId` | API-RNT-33 |
| 반납 보정의 `siteCheckedAt` | `checkedAt`. 입력된 것만 | API-RNT-30 |

API-RNT-28의 `unlockPath`(시도한 해제 경로)는 report가 받지 않아 보내지 않는다(D-RPT-22). `content`는 report가 5~500자로 검증한 값이고 API-RNT-28·29의 한도(500자)와 같다.

**rental의 답을 받아 저장하는 값.** rental은 업무 거절도 200으로 답한다. `result`는 `intake_result` 또는 `rental_result`에, `rejectCode`는 `intake_reject_code` 또는 `reject_code`에 받은 그대로 저장한다. rental의 거절은 모두 `isFinal = true`라 확정 결과로 저장한다.

| rental의 답 | report의 처리 | 시민·관리자에게 답하는 값 |
|---|---|---|
| API-RNT-28 `SLOT_RELEASED`, `THEFT_HOLD`, `RECEIVED_ONLY` / API-RNT-29 `THEFT_HOLD`, `RECEIVED_ONLY` / API-RNT-31 `ENDED`, `CORRECTED` / API-RNT-32 `INSPECTION_REQUESTED` | 접수 반영 `CONFIRMED`. `isTheftHold`는 API-RNT-28·29의 값 그대로 | API-RPT-01의 201 |
| API-RNT-28·29 `ALREADY_PENDING` | 접수 반영 `REJECTED`(`intake_reject_code = ALREADY_PENDING`), 신고 닫음 | 409 `RPT_DUPLICATE_REPORT` |
| `REJECTED` + `NOT_OWNER` | 접수 반영 `REJECTED`, 신고 닫음 | 403 `RPT_REPORTER_MISMATCH` |
| `REJECTED` + `TARGET_NOT_FOUND`, `RENTAL_ENDED`, `REPORT_PERIOD_EXPIRED` | 접수 반영 `REJECTED`, 신고 닫음 | 409 `RPT_NO_REPORTABLE_RENTAL` |
| API-RNT-32 `REJECTED` + `BIKE_NOT_REGISTERED` | 접수 반영 `REJECTED`, 종료 사유 `UNREGISTERED_BIKE` | 404 `RPT_BIKE_NOT_REGISTERED`. 처리 중 안내(202) 뒤면 EV-RPT-04 |
| API-RNT-30 `FIXED`, `FIX_ACCEPTED`, `CLOSED` / API-RNT-33 `LOST_SET`, `RELOCATED` | 결정 `ACCEPTED`, 신고 닫음(`FIX_ACCEPTED`도 닫음, D-RPT-21). `rental`·`fee`·`bike`를 `result_detail`에 저장 | API-RPT-06·10의 200 `ACCEPTED` |
| API-RNT-30 `REJECTED` + `ALREADY_RESOLVED`, `RESOLUTION_NOT_ALLOWED`, `STATION_NOT_FOUND`, `RENTAL_ENDED`, `RENTAL_IN_USE`, `REQUEST_PENDING`, `REQUEST_FAILED` / API-RNT-33 `REJECTED` + `STATE_MISMATCH`, `OTHER_TENANT`, `BIKE_NOT_REGISTERED`, `STATION_NOT_FOUND` | 결정 `REJECTED`, 선점 해제. 처리 중(보정 대기)이던 신고는 접수로 되돌림(D-RPT-21). 현재 상태나 받아들인 처리를 `result_detail`에 저장 | API-RPT-06·10의 200 `REJECTED` |
| HTTP 400 `RNT_INVALID_REQUEST`, 403 `RNT_TENANT_MISMATCH`, 404 `RNT_REPORT_NOT_FOUND`, 409 `RNT_REQUEST_CONFLICT` | report가 미리 검증하므로 정상 흐름에서는 생기지 않는다. 생기면 그 코드를 거절 사유로 저장한 명시적 거절로 처리하고 오류를 기록한다 | 접수는 409 `RPT_NO_REPORTABLE_RENTAL`, 결정은 200 `REJECTED` |

## 4. 보내는 이벤트

봉투는 [공통 규격 4.2](../공통_API·DB규격.md)를 따른다. 토픽의 `{tenantId}`는 배포 지자체 번호다. 네 이벤트 모두 notification의 F-NTF-03 알림 저장 및 전송으로 가는 알림 요청이고, 공통 설계 10.3의 여덟 항목(알림 종류, 수신 대상, 업무 발생 시각, 발송 유효 시각, 급한 정도, 원인 번호, 문구에 필요한 값, 업무 번호)을 담는다. 관리자 역할을 계정으로 푸는 일은 notification이 한다. 업무 변경과 같은 트랜잭션에서 아웃박스에 넣고, 재전송은 처음의 `eventId`와 본문을 그대로 쓴다.

공통 payload 항목은 아래와 같다. 이름은 이미 올라온 station·integration의 알림 요청 이벤트와 맞췄다.

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| alertType | string | Y | 알림 종류 |
| priority | string | Y | 급한 정도. 네 이벤트 모두 NORMAL(보통) |
| targetTenantId | string | Y | 지자체 번호. 봉투의 tenantId와 같음 |
| targetRoles | string[] | 조건부 | 관리자에게 보낼 때의 역할. account의 역할 코드 |
| targetUserId | string | 조건부 | 시민에게 보낼 때의 회원 번호 |
| businessId | string | Y | 업무 번호. 신고 번호 |
| causeId | string | Y | 원인 번호. notification이 같은 종류·대상·원인의 중복을 막는 값 |
| occurredAt | string | Y | 업무 발생 시각 |
| validUntil | string | Y | 발송 유효 시각. 알림 요청을 기록한 시각 + 24시간(안). 이 시각부터 보내지 않음 |
| params | object | Y | 문구와 전달 수단 판단에 필요한 값 |

<a id="ev-rpt-01" name="ev-rpt-01"></a>

### 4.1 EV-RPT-01 지자체 관리자 신규 신고 알림 요청

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `{tenantId}.report.new-report-alert-requested` | reportId | 1 | F-RPT-01 시민 신고 등록 · 접수에서 접수 반영이 확정될 때 신고마다 한 번(`report_notice`의 `NEW_REPORT`) | notification |

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| alertType | string | Y | RPT_NEW_REPORT |
| targetRoles | string[] | Y | 운영 종료 확정 전: TENANT_MASTER, TENANT_GENERAL. 운영 종료 확정 뒤에 접수된 신고: CENTRAL_MASTER |
| causeId | string | Y | 신고 번호 |
| occurredAt | string | Y | 접수 시각 |
| params.reportType | string | Y | 신고 유형 |
| params.subType | string | N | 세부 구분 |
| params.isRidingAtReport | boolean | Y | 신고 당시 대여 진행 중 여부 |
| params.isLossInUse | boolean | Y | 이용 중 분실 여부 |

나머지 공통 항목은 위 표와 같다. 신고자, 신고 내용, 자전거 번호는 담지 않는다. 운영 종료 확정 뒤에 접수된 신고는 처리 담당인 중앙 MASTER에게 보낸다(R-RPT-01, Rent D-RNT-58).

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1632301",
  "eventType": "EV-RPT-01",
  "schemaVersion": 1,
  "occurredAt": "2026-12-19T14:00:00+09:00",
  "tenantId": "001",
  "payload": {
    "alertType": "RPT_NEW_REPORT",
    "priority": "NORMAL",
    "targetTenantId": "001",
    "targetRoles": ["TENANT_MASTER", "TENANT_GENERAL"],
    "businessId": "0193d4e7-1da0-7fa4-a501-f4c7b1632001",
    "causeId": "0193d4e7-1da0-7fa4-a501-f4c7b1632001",
    "occurredAt": "2026-12-19T14:00:00+09:00",
    "validUntil": "2026-12-20T14:00:00+09:00",
    "params": {
      "reportType": "USAGE_RETURN",
      "subType": "RETURN_ISSUE",
      "isRidingAtReport": true,
      "isLossInUse": false
    }
  }
}
```

<a id="ev-rpt-02" name="ev-rpt-02"></a>

### 4.2 EV-RPT-02 신고 답변 알림 요청

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `{tenantId}.report.reply-alert-requested` | reporterId(신고자 회원 번호) | 1 | F-RPT-03 신고 확인 · 처리 결정 · 답변에서 이번 요청으로 공개 답변을 새로 쓰거나 고쳤을 때(`report_reply` 한 행마다 한 번) | notification |

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| alertType | string | Y | RPT_REPLY |
| targetUserId | string | Y | 신고자 회원 번호 |
| causeId | string | Y | `{신고 번호}:{답변 차수}`. 수정마다 다른 값 |
| occurredAt | string | Y | 답변 시각 |
| params.changeKind | string | Y | NEW 새 답변, EDIT 수정 |
| params.replySeq | integer | Y | 답변 차수. 1부터 |
| params.reportType | string | Y | 신고 유형 |

답변 본문은 담지 않는다. 시민은 API-RPT-03에서 읽는다. 공개 답변이 없는 결정과 내부 메모만으로는 보내지 않는다. 같은 신고자의 새 답변과 수정이 순서대로 가도록 신고자 회원 번호를 키로 쓴다.

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1632302",
  "eventType": "EV-RPT-02",
  "schemaVersion": 1,
  "occurredAt": "2026-12-19T15:10:00+09:00",
  "tenantId": "001",
  "payload": {
    "alertType": "RPT_REPLY",
    "priority": "NORMAL",
    "targetTenantId": "001",
    "targetUserId": "0193d4e7-1da0-7fa4-a501-f4c7b1632030",
    "businessId": "0193d4e7-1da0-7fa4-a501-f4c7b1632001",
    "causeId": "0193d4e7-1da0-7fa4-a501-f4c7b1632001:1",
    "occurredAt": "2026-12-19T15:10:00+09:00",
    "validUntil": "2026-12-20T15:10:00+09:00",
    "params": {
      "changeKind": "NEW",
      "replySeq": 1,
      "reportType": "USAGE_RETURN"
    }
  }
}
```

<a id="ev-rpt-03" name="ev-rpt-03"></a>

### 4.3 EV-RPT-03 도난 보류 신고 재알림 요청

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `{tenantId}.report.theft-hold-realert-requested` | reportId | 1 | F-RPT-09 도난 보류 신고 재알림에서 접수 후 24시간을 넘긴 미종결·보류 유지 신고마다 한 번(`report_notice`의 `THEFT_HOLD_REALERT`) | notification |

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| alertType | string | Y | RPT_THEFT_HOLD_REALERT |
| targetRoles | string[] | Y | 종료 확정 전: TENANT_MASTER, TENANT_GENERAL, CENTRAL_MASTER. 종료 확정 뒤: CENTRAL_MASTER |
| causeId | string | Y | 신고 번호 |
| occurredAt | string | Y | 재알림 요청 시각 |
| params.realertScope | string | Y | 연결 대상 구분. TENANT_AND_CENTRAL은 지자체 관리자에게 신고 상세, 중앙 MASTER에게 개인정보 없는 관할 집계. CENTRAL_ONLY는 중앙 MASTER에게 남은 신고 상세 |
| params.receivedAt | string | Y | 신고 접수 시각 |

수신 범위는 요청 시점의 지자체 상태 사본으로 정하고, 그 뒤 운영 종료가 확정돼도 다시 보내지 않는다. 신고자와 신고 내용은 담지 않는다. 상세를 열 때 API-RPT-05·09가 처리 권한을 다시 확인한다.

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1632303",
  "eventType": "EV-RPT-03",
  "schemaVersion": 1,
  "occurredAt": "2026-12-20T14:10:00+09:00",
  "tenantId": "001",
  "payload": {
    "alertType": "RPT_THEFT_HOLD_REALERT",
    "priority": "NORMAL",
    "targetTenantId": "001",
    "targetRoles": ["TENANT_MASTER", "TENANT_GENERAL", "CENTRAL_MASTER"],
    "businessId": "0193d4e7-1da0-7fa4-a501-f4c7b1632001",
    "causeId": "0193d4e7-1da0-7fa4-a501-f4c7b1632001",
    "occurredAt": "2026-12-20T14:10:00+09:00",
    "validUntil": "2026-12-21T14:10:00+09:00",
    "params": {
      "realertScope": "TENANT_AND_CENTRAL",
      "receivedAt": "2026-12-19T14:00:00+09:00"
    }
  }
}
```

<a id="ev-rpt-04" name="ev-rpt-04"></a>

### 4.4 EV-RPT-04 신고 종료 안내 요청

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `{tenantId}.report.close-notice-requested` | reporterId(신고자 회원 번호) | 1 | F-RPT-07 회수 종결 결과 반영에서 신고를 닫았을 때, F-RPT-01 시민 신고 등록 · 접수 E4에서 처리 중 안내(202) 뒤 미등록 거절이 확정돼 신고를 닫았을 때. 신고마다 한 번(`report_notice`의 `CLOSE_NOTICE`) | notification |

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| alertType | string | Y | RPT_REPORT_CLOSED |
| targetUserId | string | Y | 신고자 회원 번호 |
| causeId | string | Y | 신고 번호 |
| occurredAt | string | Y | 종결 시각 |
| params.closeReason | string | Y | INTAKE_DONE 입고 완료, LONG_UNRECOVERED 장기 미회수, BREAKDOWN_CLEARED 고장 신고 사유 해제, UNREGISTERED_BIKE 미등록 거절 |
| params.channel | string | Y | 전달 수단. INBOX 알림함만(앞의 세 사유), INBOX_PUSH 알림함과 푸시(미등록 거절) |
| params.reportType | string | Y | 신고 유형 |
| params.bikeNo | string | Y | 신고한 자전거 식별번호. 번호 재확인 안내에 씀 |

관리자가 닫은 신고와 요청 안에서 바로 거절된 신고, 지자체 운영 종료에는 보내지 않는다(D-RPT-15).

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1632304",
  "eventType": "EV-RPT-04",
  "schemaVersion": 1,
  "occurredAt": "2026-12-19T13:00:00+09:00",
  "tenantId": "001",
  "payload": {
    "alertType": "RPT_REPORT_CLOSED",
    "priority": "NORMAL",
    "targetTenantId": "001",
    "targetUserId": "0193d4e7-1da0-7fa4-a501-f4c7b1632030",
    "businessId": "0193d4e7-1da0-7fa4-a501-f4c7b1632002",
    "causeId": "0193d4e7-1da0-7fa4-a501-f4c7b1632002",
    "occurredAt": "2026-12-19T13:00:00+09:00",
    "validUntil": "2026-12-20T13:00:00+09:00",
    "params": {
      "closeReason": "INTAKE_DONE",
      "channel": "INBOX",
      "reportType": "BREAKDOWN",
      "bikeNo": "001-000456"
    }
  }
}
```

## 5. 받는 이벤트

컨슈머 그룹은 `report-{지자체 번호}`(예: `report-001`)다. 중앙 이벤트는 봉투의 지자체 번호가 자기 지역인 것만 처리한다. 받은 이벤트는 `processed_event`를 쓰지 않고 업무 번호로 중복과 순서를 가린다(ERD 5장). 처리에 실패하면 공통 규격 4.3의 간격으로 다시 하고 실패 토픽으로 보낸다.

| 이벤트·원본 링크 | 발행 서비스 | 사용하는 필드 | 중복·순서 판정 | 처리 기능·누락 복구 |
|---|---|---|---|---|
| EV-FOP-02 정비센터 입고 완료 · [FieldOps API 명세서](../field-ops/FieldOps_API명세서.md) 4.2 · 토픽 `{tenantId}.field-ops.center-intake-completed`, 키 `bikeNo` | 지역 field-ops | `intakeId`, `bikeNo`, `centerId`, `completedAt` | `intakeId`(`uq_closure_intake`, FieldOps D-FOP-17). 도착 순서가 아니라 `completedAt`과 접수 시각을 비교 | F-RPT-07 회수 종결 결과 반영. `completedAt`까지 접수된 미종결 고장·분실을 닫고 신고마다 EV-RPT-04. 오프라인 입고 증빙으로 온 것도 같다. 따로 대조하지 않는다 |
| [EV-RNT-04 장기 미회수 변경](../rental/Rent_API명세서.md#ev-rnt-04) · 토픽 `{tenantId}.rental.long-unrecovered-changed`, 키 `bikeNo` | 지역 rental | `bikeNo`, `isLongUnrecovered`, `longChangeSeq`, `changedAt` | `bikeNo` + `longChangeSeq`(`pk_unrecovered_change`, `uq_closure_unrecovered`). 가장 큰 차수가 현재 표시. 뒤늦은 과거 Y는 그때의 대상만 닫고 표시를 되돌리지 않음 | F-RPT-07 회수 종결 결과 반영. `isLongUnrecovered`가 참이면 `changedAt` 전에 접수된 미종결 고장·분실을 닫고 EV-RPT-04. 거짓은 닫거나 다시 열지 않는다. 누락은 rental이 마지막 Y를 10분·1시간 뒤, 그 뒤 3일(안) 동안 하루 한 번 다시 보내는 것으로 채운다(F-RPT-07 E1) |
| [EV-BIK-03 고장 신고 사유 해제](../bike/Bike_API명세서.md#ev-bik-03) · 토픽 `{tenantId}.bike.breakdown-report-cleared`, 키 `bikeNo` | 지역 bike | `bikeNo`, `submittedAt` | 자전거 + 제출 시각(`uq_closure_cleared`). 재전달도 같은 값으로 옴 | F-RPT-07 회수 종결 결과 반영. 제출 시각보다 먼저 접수된 미종결 고장만 닫고 EV-RPT-04. 시각이 같은 신고는 둔다. 따로 대조하지 않는다 |
| [EV-TNT-02 지자체 상태 변경](../tenant/Tenant_API명세서.md#ev-tnt-02) · 토픽 `central.tenant.status-changed`, 키 `tenantId` | 중앙 tenant | `tenantId`, `changeType`(`SCHEDULE`·`REPLACE`·`CANCEL`·`APPLY`), `changeNo`, `appliedNo`, `operationStatus`, `appliedAt`, `reservation.reservationNo`, `reservation.targetStatus`, `reservation.effectiveAt`. 저장 컬럼은 3.4의 대응표 | 예정은 `changeNo`가 사본의 `latest_change_no`보다 클 때만, 현재 상태는 `changeType`이 `APPLY`이고 `appliedNo`가 사본의 `applied_no`보다 클 때만 반영. `eventId`가 달라도 같다. 이미 반영한 운영 종료가 다시 오면 바꾸지 않음(F-RPT-08 E1) | F-RPT-08 지자체 운영 종료 반영 및 정리 확인 조회. `APPLY`일 때만 현재 상태를 바꾸고, `operationStatus`가 `ENDED`인 `APPLY`면 종료 반영 완료가 된다. 이때부터 처리 담당자가 중앙 MASTER로 바뀐다. `SCHEDULE`·`REPLACE`·`CANCEL`은 `reservation`으로 예정 세 컬럼만 통째로 바꾼다(null이면 비움). 누락은 하루 한 번 [API-TNT-29](../tenant/Tenant_API명세서.md#api-tnt-29)로 `latestChangeNo`와 `appliedNo`를 비교해 채운다 |

report는 EV-ACC-04 탈퇴 확정을 받지 않는다(ERD 6장).

## 6. 오류 코드 전체

실패 응답은 공통 규격 6장의 형식이다.

```json
{
  "code": "RPT_DUPLICATE_REPORT",
  "message": "이미 접수된 신고가 있습니다.",
  "requestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632900"
}
```

| 코드 | HTTP | 시민·호출자 안내 | API·예외 | 재시도 |
|---|---|---|---|---|
| RPT_INVALID_INPUT | 400 | 입력 항목을 확인해 주세요. | API-RPT-01·06·07·10·11 E1, API-RPT-02·04·08·13·15 | 고쳐서 다시 |
| RPT_TENANT_MISMATCH | 400 | 신고 대상의 지자체가 맞지 않습니다. | API-RPT-01 F-RPT-01 E1 | 대상 지자체로 다시 |
| RPT_INVALID_PERIOD | 400 | 조회 기간을 확인해 주세요. | API-RPT-04·08 F-RPT-02 E2 | 고쳐서 다시 |
| RPT_SESSION_TYPE_INVALID | 403 | 신고할 수 없는 로그인 상태입니다. | API-RPT-01 F-RPT-01 E1 | 다시 로그인 |
| RPT_WITHDRAWING_NOT_ALLOWED | 403 | 탈퇴 처리 중에는 반납 확인 실패 신고만 할 수 있습니다. | API-RPT-01 F-RPT-01 E1 | 안 함 |
| RPT_REPORTER_MISMATCH | 403 | 본인의 대여만 신고할 수 있습니다. | API-RPT-01 F-RPT-01 E1 | 안 함 |
| RPT_FORBIDDEN | 403 | 권한이 없습니다. | API-RPT-04~12 F-RPT-02 E1, F-RPT-03 E1 | 안 함 |
| RPT_TENANT_ENDED | 403 | 운영이 종료된 지자체입니다. 남은 신고는 중앙 MASTER가 처리합니다. | API-RPT-04~07 F-RPT-02 E1, F-RPT-03 E1 | 안 함 |
| RPT_TENANT_NOT_ENDED | 403 | 운영 종료가 확정되지 않은 지자체입니다. | API-RPT-08~11 F-RPT-02 E1, F-RPT-03 E1 | 안 함 |
| RPT_REGION_MISMATCH | 403 | 대상 지자체가 이 지역이 아닙니다. | API-RPT-13·14 F-RPT-06 E1, API-RPT-15 | 대상 지역으로 다시 |
| RPT_REPORT_NOT_FOUND | 404 | 신고를 조회할 수 없습니다. | API-RPT-03 F-RPT-04 E1, API-RPT-05·09 F-RPT-02 E1, API-RPT-06·07·10·11 F-RPT-03 E1 | 번호 확인 |
| RPT_BIKE_NOT_REGISTERED | 404 | 등록되지 않은 자전거입니다. 번호를 다시 확인해 주세요. | API-RPT-01 F-RPT-01 E4 | 새 요청 고유값으로 다시 |
| RPT_NO_REPORTABLE_RENTAL | 409 | 신고할 수 있는 대여가 없습니다. | API-RPT-01 F-RPT-01 E2 | 안 함 |
| RPT_DUPLICATE_REPORT | 409 | 이미 접수된 신고가 있습니다. | API-RPT-01 F-RPT-01 E3 | 안 함. 내 신고에서 확인 |
| RPT_REQUEST_KEY_CONFLICT | 409 | 이전 요청과 내용이 다릅니다. | API-RPT-01 F-RPT-01 E1 | 새 요청 고유값으로 다시 |
| RPT_DECISION_NOT_ALLOWED | 409 | 이 신고에는 할 수 없는 결정입니다. | API-RPT-06·10 F-RPT-03 E1 | 상세를 다시 읽고 결정 |
| RPT_REPLY_NOT_ALLOWED | 409 | 종결된 신고의 답변은 고칠 수 없습니다. | API-RPT-11 F-RPT-03 E1 | 안 함 |
| RPT_VERSION_CONFLICT | 409 | 다른 담당자가 먼저 변경했습니다. | API-RPT-06·07·10·11 F-RPT-03 E1 | 상세를 다시 읽고 다시 |
| RPT_DECISION_IN_PROGRESS | 409 | 앞선 결정의 결과를 확인하고 있습니다. | API-RPT-06·10 F-RPT-03 E1·E3 | 잠시 후 다시. 같은 결정 이력 번호로 확인됨 |
| RPT_DECISION_ALREADY_ACCEPTED | 409 | 이미 처리 결정이 반영된 신고입니다. | API-RPT-06·10 F-RPT-03 E1 | 안 함. 상세에서 결과 확인 |

오류 코드가 아니라 정상 응답의 값으로 답하는 예외는 아래와 같다.

| 예외 | 응답 |
|---|---|
| F-RPT-01 E4 응답 유실 | API-RPT-01의 202, `intakeStatus = PENDING` |
| F-RPT-01 E4 처리 중 안내 뒤의 미등록 거절 | HTTP 응답 없음. EV-RPT-04(`UNREGISTERED_BIKE`, 알림함과 푸시). 같은 요청 고유값으로 다시 오면 404 `RPT_BIKE_NOT_REGISTERED` |
| F-RPT-03 E2, E3의 명시적 거절 | API-RPT-06·10의 200, `decisionStatus = REJECTED`, `rejectCode`, `resultDetail`(현재 상태) |
| F-RPT-03 E3 답만 끊김 | API-RPT-06·10의 202, `decisionStatus = PENDING` |
| F-RPT-09의 10분 확인에서 확정된 접수 반영·결정(D-RPT-20) | HTTP 응답 없음. 접수 확정은 EV-RPT-01, 처리 중 안내 뒤의 미등록 거절은 EV-RPT-04, 수락된 결정의 공개 답변은 EV-RPT-02. 결과는 API-RPT-02·03·05·09에서 본다 |
| F-RPT-06 E1·E2 | API-RPT-14의 200, `isEligible = false`, `ineligibleReason` |
| F-RPT-08 E2 | API-RPT-15의 200, `isEndReflected = false` |
| F-RPT-07 E1, F-RPT-08 E1, F-RPT-09 예외 흐름 | 이벤트·스케줄 처리의 중복이라 응답이 없다. 유일 제약으로 건너뛴다(1.1, 5장) |

## 7. 미정

| 질문 | 영향받는 API·이벤트 | 협의 대상 | 확정 시점 |
|---|---|---|---|
| 알림 요청의 발송 유효 시각 24시간(안)과 EV-RPT-03의 팝업 조건(안). 항목 이름, account 역할 코드, `alertType`, `changeKind`, `closeReason`, `channel`은 notification이 그대로 읽는다(Notification API 명세서 5.2·5.3) | EV-RPT-01~04 | 한일(notification), 기획·운영 | 발송 시험 전 |
| 회수 필요 목록의 페이지 크기 500(안)과 내용 요약 100자(안). field-ops의 현장 현황 사본 항목과 맞는지 | API-RPT-13·14 | 규성(field-ops API) | field-ops API 명세서 작성 때 |
| 대여소 밖 미회수 건의 자동 노선 포함(기능명세서 5.2). 그전에는 수동 배정만 | API-RPT-13·14 | 규성(field-ops), AI팀 | AI팀 결정 뒤 |
