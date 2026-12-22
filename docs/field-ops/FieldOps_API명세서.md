# 현장 작업(field-ops) 서비스 API 명세서

> [공통 규격](../공통_API·DB규격.md) 1~6장과 8장을 적용한다. 외부 API 34개 · 내부 API 6개 · 보내는 이벤트 4개 · 받는 이벤트 6개

- 담당 · 최규성 · 작성일 2026-12-19
- 기준 · [현장 작업 기능명세서](./FieldOps_기능명세서.md) 0.6 / 기준 커밋 `e24e18a` / [FieldOps ERD](./FieldOps_ERD.md) · [SQL](./FieldOps_ERD.sql)
- 경로 · Gateway가 외부 요청에서 `/api`를 뗀 뒤의 서비스 경로다. 지역 서비스라 지자체마다 따로 배포하고, 내부 호출은 그 지역의 field-ops로 직접 온다(`http://field-ops.region-001`).
- 이 문서에서 정한 구현 기준 · 경로(구역 뒤에 서비스 이름 `field-ops`를 두고, 방문은 ERD의 방문 번호 `visitId`로 가리킴), 필드 이름, 커서 페이지 방식, 스캔·입고·미발견·인계의 결과를 200 응답의 `status`로 답하는 방식, 멱등 키 구성(스캔 고유값, 업무 테이블에 저장하는 `Idempotency-Key`, 읽은 배정 변경 순서), 토픽 이름과 메시지 키, EV-FOP-03의 알림 종류 코드(안), 기능명세서의 옛 경로 표에 없던 조회 API 6개(API-FOP-03·09·10·18·23·33)와 A3 수동 배정(API-FOP-12). 경로는 이 문서가 원본이고 기능명세서 부록 B.4는 기능과 API 번호의 대응만 둔다(12/19). 다른 서비스에 영향이 있는 것은 7장에 적었다.
- 표기 · "(안)"은 기능명세서와 ERD의 제안값을 그대로 옮긴 것이다. 기능의 업무 규칙은 기능명세서의 번호로 가리키고 여기에 다시 쓰지 않는다.

## 1. API 목록

기능명세서의 기능 카드와 0.6을 대조했다. 한 기능의 요청이 여러 개면 번호를 각각 줬다.

| 번호 | 메서드 | 경로 | 호출자 | 기능 | 멱등 키 |
|---|---|---|---|---|---|
| API-FOP-01 | GET | /admin/field-ops/centers | 지자체 MASTER·GENERAL | F-FOP-01 센터 담당 권역 및 운영 요약 관리 · 센터 목록과 운영 요약 | 없음 |
| API-FOP-02 | GET | /admin/field-ops/centers/{centerId} | 지자체 MASTER·GENERAL | F-FOP-01 센터 담당 권역 및 운영 요약 관리 · 센터 상세 | 없음 |
| API-FOP-03 | GET | /admin/field-ops/admin-areas | 지자체 MASTER·GENERAL | F-FOP-01 센터 담당 권역 및 운영 요약 관리 · 행정구역 목록과 배정 현황 | 없음 |
| API-FOP-04 | PUT | /admin/field-ops/centers/{centerId}/regions | 지자체 MASTER·GENERAL | F-FOP-01 센터 담당 권역 및 운영 요약 관리 · 담당 권역 저장 | 없음(같은 값을 다시 저장해도 결과가 같음) |
| API-FOP-05 | GET | /admin/field-ops/drivers | 지자체 MASTER·GENERAL | F-FOP-02 배송기사 소속 센터 · 현황 관리 · 기사 목록 | 없음 |
| API-FOP-06 | PATCH | /admin/field-ops/drivers/{driverId}/center | 지자체 MASTER·GENERAL | F-FOP-02 배송기사 소속 센터 · 현황 관리 · 소속 센터 배정·변경 | 없음(같은 값을 다시 저장해도 결과가 같음) |
| API-FOP-07 | GET | /admin/field-ops/dashboard | 지자체 MASTER·GENERAL | F-FOP-03 재배치 · 고장 회수 · 미발견 이력 조회 및 수동 재배정 · 오프라인 입고 기록 · 대시보드 | 없음 |
| API-FOP-08 | GET | /admin/field-ops/routes | 지자체 MASTER·GENERAL | F-FOP-03 (같은 기능) · 기사별 추천 경로와 미배정 업무 | 없음 |
| API-FOP-09 | GET | /admin/field-ops/recovery-targets | 지자체 MASTER·GENERAL | F-FOP-03 (같은 기능) · 고장·신고 회수 현황과 대여소 밖 목록 | 없음 |
| API-FOP-10 | GET | /admin/field-ops/not-found-reports | 지자체 MASTER·GENERAL | F-FOP-03 (같은 기능) · 미발견 보고 이력 | 없음 |
| API-FOP-11 | POST | /admin/field-ops/reassignments | 지자체 MASTER·GENERAL | F-FOP-03 (같은 기능) · 수동 재배정 | 작업 번호와 읽은 배정 변경 순서 |
| API-FOP-12 | POST | /admin/field-ops/outside-recoveries | 지자체 MASTER·GENERAL | F-FOP-03 (같은 기능) · 대여소 밖 미회수 수동 배정(A3) | 자전거 식별번호(진행 중 회수 작업 하나) |
| API-FOP-13 | POST | /admin/field-ops/offline-intakes | 지자체 MASTER·GENERAL | F-FOP-03 (같은 기능) · 오프라인 입고 완료 기록(A2) | Idempotency-Key |
| API-FOP-14 | GET | /admin/field-ops/relocation-baselines | 지자체 MASTER·GENERAL | F-FOP-04 재배치 운영 기준 관리 · 절감 효과 · 업무 통계 조회 · 운영 기준 이력 | 없음 |
| API-FOP-15 | POST | /admin/field-ops/relocation-baselines | 지자체 MASTER·GENERAL | F-FOP-04 (같은 기능) · 운영 기준 등록·수정(A1) | Idempotency-Key |
| API-FOP-16 | GET | /admin/field-ops/relocation-impact | 지자체 MASTER·GENERAL | F-FOP-04 (같은 기능) · 절감 효과 | 없음 |
| API-FOP-17 | GET | /admin/field-ops/work-stats | 지자체 MASTER·GENERAL | F-FOP-04 (같은 기능) · 센터·기사별 업무 통계 | 없음 |
| API-FOP-18 | GET | /admin/field-ops/work-records | 지자체 MASTER·GENERAL | F-FOP-04 (같은 기능) · 상세 작업 기록 | 없음 |
| API-FOP-19 | GET | /driver/field-ops/home | 배송기사 본인 | F-FOP-05 배송기사 업무 세션 시작 · 종료 및 홈 조회 · 홈 조회와 세션 복원 | 없음 |
| API-FOP-20 | POST | /driver/field-ops/sessions/start | 배송기사 본인 | F-FOP-05 (같은 기능) · 업무 시작 | 기사당 활성 세션 하나 |
| API-FOP-21 | POST | /driver/field-ops/sessions/end | 배송기사 본인 | F-FOP-05 (같은 기능) · 업무 종료(A1) | 세션 상태 |
| API-FOP-22 | GET | /driver/field-ops/route | 배송기사 본인 | F-FOP-06 추천 동선 · 지도 조회 · 방문지 건너뛰기 · 이력 조회 · 추천 동선과 지도 | 없음 |
| API-FOP-23 | PUT | /driver/field-ops/location | 배송기사 본인 | F-FOP-06 (같은 기능) · 위치 갱신 | 없음(마지막 값만 남음) |
| API-FOP-24 | POST | /driver/field-ops/visits/{visitId}/skip | 배송기사 본인 | F-FOP-06 (같은 기능) · 방문지 건너뛰기 | 방문 번호와 방문 상태 |
| API-FOP-25 | GET | /driver/field-ops/history | 배송기사 본인 | F-FOP-06 (같은 기능) · 기간별 업무 이력(A1) | 없음 |
| API-FOP-26 | POST | /driver/field-ops/scans/pickup | 배송기사 본인 | F-FOP-07 재배치 QR 스캔 (정상 회수 · 배치 · 미배치 거치 · 고장 발견) · 정상 회수와 센터 정상 상차 | 스캔 고유값(scanId) |
| API-FOP-27 | POST | /driver/field-ops/scans/dock | 배송기사 본인 | F-FOP-07 (같은 기능) · 정상 배치, 미배치 최초 거치, 센터 정상 하차 | 스캔 고유값(scanId) |
| API-FOP-28 | POST | /driver/field-ops/scans/fault-found | 배송기사 본인 | F-FOP-07 (같은 기능) · 작업 중 고장 발견(A2) | 스캔 고유값(scanId) |
| API-FOP-29 | POST | /driver/field-ops/visits/{visitId}/complete | 배송기사 본인 | F-FOP-07 (같은 기능), F-FOP-08 고장 · 신고 회수 QR 스캔 · 소속 센터 하차 · 자전거별 미발견 보고 · 대여소 작업 완료와 센터 하차 완료 | 방문 번호와 방문 상태 |
| API-FOP-30 | POST | /driver/field-ops/scans/recover | 배송기사 본인 | F-FOP-08 고장 · 신고 회수 QR 스캔 · 소속 센터 하차 · 자전거별 미발견 보고 · 고장·신고 회수 스캔(대여소 밖 수동 회수 포함) | 스캔 고유값(scanId) |
| API-FOP-31 | POST | /driver/field-ops/scans/center-intake | 배송기사 본인 | F-FOP-08 (같은 기능) · 소속 센터 하차(고장 입고)와 센터 직접 입고(A3) | 스캔 고유값(scanId) |
| API-FOP-32 | POST | /driver/field-ops/visits/{visitId}/bikes/{bikeNo}/not-found | 배송기사 본인 | F-FOP-08 (같은 기능) · 자전거별 미발견 보고(A1) | Idempotency-Key |
| API-FOP-33 | GET | /central/field-ops/handovers | 중앙 MASTER | F-FOP-10 배송기사 중지 잠금 및 지자체 운영 종료 정리 · 종료 후 잔여 자전거 목록 | 없음 |
| API-FOP-34 | POST | /central/field-ops/handovers | 중앙 MASTER | F-FOP-10 (같은 기능) · 종료 후 인계 확인 | 종료 확정 번호와 자전거 식별번호 |
| API-FOP-35 | POST | /internal/field-ops/drivers/{driverId}/stop-locks | account | F-FOP-10 (같은 기능) · 배송기사 중지 전 잠금 확인 | 중지 요청 번호(stopRequestId) |
| API-FOP-36 | GET | /internal/field-ops/closure-status | tenant | F-FOP-10 (같은 기능) · 종료 반영 여부와 잔여 현장 작업 수 | 없음 |
| API-FOP-37 | GET | /internal/field-ops/daily-relocation-summary | statistics | F-FOP-12 통계 일 1회 실제 재배치 기록 · 운영 기준 이력 대조용 조회 · 일자별 실적 | 없음 |
| API-FOP-38 | GET | /internal/field-ops/completed-visits | statistics | F-FOP-12 (같은 기능) · 완료 방문 목록 | 없음 |
| API-FOP-39 | GET | /internal/field-ops/relocation-baselines | statistics | F-FOP-12 (같은 기능) · 운영 기준 이력 | 없음 |
| API-FOP-40 | GET | /internal/field-ops/operation-status | prediction | F-FOP-13 운행 현황 제공 | 없음 |

### 1.1 HTTP 요청이 없는 처리

스케줄은 ShedLock으로 한 pod만 실행한다([공통 규격 10장](../공통_API·DB규격.md#10-공통-테이블) `shedlock`). 잠금이 풀린 뒤 다시 돌아도 한 번만 되게 하는 장치는 ERD 3장의 유일 제약, 조건을 건 갱신, 기준 행이다.

| 기능 | 시작 계기·주기 | 복수 pod에서 한 번만 되게 하는 방법 | 예외 흐름과 복구 |
|---|---|---|---|
| F-FOP-09 2시간 정기 작업 업데이트 · 10분 실시간 재고·점검 자전거·신고 비교 · OR-Tools 최적화 | EV-PRD-02 수신(2시간 경계(안)), EV-PRD-03 수신(10분(안)) | `center_state.last_policy_seq`가 받은 정책 순번보다 작을 때만 반영. 판단은 `judgment_round`의 (센터 번호, 회차)를 먼저 넣은 쪽만 진행(D-FOP-13) | E1 같거나 오래된 순번·다른 계획의 목표·끝난 유효 구간은 버림. E6 다른 pod가 잡은 회차는 끝냄. E7 `정책 미적용` 대여소는 재고 기준만 저장 |
| F-FOP-09 (같은 기능) · 수신 마감 | 스케줄. 10분 경계 + 2분(안). prediction이 경계 시각에 입력을 모아 AI를 부르므로 목표는 경계 뒤 수십 초~1분 남짓에 온다(Prediction D-PRD-19) | 같은 `judgment_round` 유일 제약. 이번 회차의 이벤트가 온 센터와 모두 `정책 미적용`인 센터는 건너뜀 | E4 기존 규칙으로 판단하고 `LEGACY_RULE`·`TARGET_LATE`로 기록. E5 재고 기준이 없으면 Prediction F-PRD-06 계획 최신 상태 제공을 한 번 묻고, 없으면 `HOLD`·`BASIS_MISSING` |
| F-FOP-09 (같은 기능) · 계기별 재계산 | API-FOP-20·21·24·29의 성공, 스캔의 거치 거절 취소(API-FOP-27) | `center_state.recalc_requested_seq`만 올리고, 편성 저장은 `plan_version` 조건을 건 갱신이 1행일 때만 | E2 업무 중 기사가 없으면 미배정(`NO_DRIVER`). E3 조회·계산 실패나 계획 버전 충돌이면 기존 계획 유지. 놓친 요청은 다음 10분 판단이 반영 |
| F-FOP-10 배송기사 중지 잠금 및 지자체 운영 종료 정리 · 운영 종료 반영 | EV-TNT-02 수신(`changeType`이 `APPLY`이고 `operationStatus`가 `ENDED`) | `tenant_snapshot.applied_no`가 받은 현재 적용 번호보다 작을 때만 세션 종료·`예정 작업` 방문 취소·`closure_handover` 생성. `처리 중` 스캔이 있는 `예정 작업` 방문은 그 스캔을 정리할 때 닫음(D-FOP-35). 종료 반영 뒤 확정된 수거도 `closure_handover`에 넣음. `작업 중` 방문은 취소하지 않고, 미확정 스캔이 없으면 같은 트랜잭션에서, 있으면 마지막 스캔이 정리될 때(즉시 응답, 재확인, 30초 자동 확인 모두) `status = 'WORKING'` 조건을 건 갱신으로 완료로 닫고 EV-FOP-01을 넣음(D-FOP-29) | E2 이미 처리한 이벤트는 0행. E3 예정 등록·교체·취소는 사본의 예정과 하차 안내만 바꿈. E4 정리 확인에서 놓친 것을 알면 Tenant F-TNT-14 지자체 최신 상태 확인([API-TNT-29](../tenant/Tenant_API명세서.md#api-tnt-29))으로 채움 |
| F-FOP-10 (같은 기능) · 기사 재개 반영 | EV-ACC-05 수신 | `driver.account_version`이 받은 버전보다 작고, 받은 `lastResumedStopRequestId`(마지막으로 재개한 중지 요청 번호)가 `stop_request_id`와 같을 때만 잠금 해제 | E2 버전이 오래됐거나 번호가 다르면 잠금을 그대로 둠 |
| F-FOP-11 미확정 QR 스캔 자동 확인 및 기준 사본 동기화 · 30초 자동 확인 | 스케줄. 30초 주기, 생성 뒤 15초(안)가 지난 `처리 중` 스캔 최대 100건(안) | `scan.status = 'PROCESSING'` 조건을 건 갱신이 1행인 pod만 적재량·방문·이벤트를 반영(D-FOP-14). rental은 같은 스캔 고유값에 처음 결과를 답함 | E1 rental 장애면 그 건만 `처리 중`으로 두고 다음 주기에 다시 |
| F-FOP-11 (같은 기능) · 사본 반영 | EV-STN-01, EV-BIK-02, EV-ACC-05, EV-TNT-02 수신 | 사본마다 버전이 더 큰 것만 반영(5장) | E2 같거나 오래된 버전은 덮어쓰지 않음 |
| F-FOP-11 (같은 기능) · 하루 한 번 사본 대조 | 스케줄. 하루 1회. 대여소·정비센터·배송기사·지자체를 같은 실행에서 대조(D-FOP-17) | `copy_sync.last_run_on`을 오늘로 바꾸는 갱신이 1행인 pod만 대조. 두 번 돌아도 버전 비교로 결과가 같음 | E3 응답이 없으면 기존 사본을 두고 `resume_cursor`의 구간부터 다시 |
| EV-FOP-01~04 발행 | 업무 변경과 같은 트랜잭션의 `outbox_event` | `FOR UPDATE SKIP LOCKED`(공통 규격 10장) | 공통 규격 4.3의 재시도와 실패 토픽 |
| F-FOP-10 (같은 기능) · 철거 전 증빙 내보내기(D-FOP-23) | HTTP API가 아닌 정리 절차. 정리 조건 충족(API-FOP-36의 잔여 0건) 뒤 철거 전에 운영 담당이 실행 | 입고 번호가 키라 다시 내보내도 한 건 | 대상은 `intake`, `closure_handover`, 관련 `scan`. 보관처 연결 방식과 보존 연수는 인프라팀과 맞춤(7장) |

### 1.2 요청과 응답의 공통 기준

- 외부 요청은 Bearer 토큰과 대상 지자체 `X-Tenant-ID`를 보낸다. [Gateway](../gateway/Gateway_기능명세서.md)가 세션과 역할을 매번 확인하고 검증한 `X-Tenant-ID`, `X-User-ID`, `X-User-Role`, `X-User-Tenant-ID`, `X-Session-ID`, `X-Session-Version`, `X-Request-ID`를 붙인다(공통 규격 2.2). field-ops는 `X-Tenant-ID`가 자기 배포 지역인지, /admin과 /driver는 `X-User-Tenant-ID`가 같은지, /driver는 `X-User-ID`가 사본에 있는 기사 본인인지를 다시 확인한다(NF-FOP-01). 어긋나면 `FOP_ACCESS_DENIED`다. 아래 요청 표에는 이 공통 헤더를 다시 적지 않는다.
- 역할 값은 account의 코드다. /admin은 `TENANT_MASTER`·`TENANT_GENERAL`, /driver는 `DRIVER`, /central은 `CENTRAL_MASTER`만 받는다(R-FOP-01). 중앙 MASTER는 운영 종료가 확정된 지자체의 인계 확인(API-FOP-33·34)만 한다.
- 배송기사가 account에서 중지 처리 중이면 Gateway가 조회와 맡은 작업을 마무리하는 요청만 통과시킨다(Gateway D-GWY-10). 통과하는 것은 API-FOP-21·22·27·29·31([RT-GWY-44](../gateway/Gateway_API명세서.md#rt-gwy-44))과 API-FOP-19·23·25·28·32([RT-GWY-46](../gateway/Gateway_API명세서.md#rt-gwy-46))이고, 막는 것은 API-FOP-20·24·26·30([RT-GWY-45](../gateway/Gateway_API명세서.md#rt-gwy-45))이다. 거치·하차 스캔의 단말 증거 제출(Rent API-RNT-04, RT-GWY-03)도 통과한다.
- 번호는 문자열이다. field-ops가 발급하는 세션·방문·작업·입고·미발견·기준 번호는 소문자 UUIDv7 36자, 스캔 고유값은 기사 앱이 만든 UUID다. 자전거는 자전거 식별번호 `bikeNo`(`001-000123`), 대여소 번호는 station이 발급한 40자, 센터 번호는 bike가 발급한 UUIDv7, 배송기사 번호는 account의 계정 번호다.
- 시각은 ISO 8601 한국 시간, 날짜는 한국 기준 `YYYY-MM-DD`다. 대수·건수는 JSON 정수다. 버전·순서(`planVersion`, `assignSeq`, `baselineVersion`, 적용 번호)는 JSON 정수다. 월 인건비 총액과 절감 가능 인건비는 합계라 10진 문자열이다(공통 규격 1장). 도입 전 월평균 건수와 계약 인력(FTE)은 소수 둘째 자리까지의 JSON 수다.
- 목록은 `{ "data": [], "page": { "nextCursor": null, "size": 20 } }` 형식이다. `size`는 기본 20, 최대 50이다. 커서는 서버가 준 문자열을 그대로 다시 보낸다. 조건을 바꾸면 첫 페이지부터 조회한다.
- 대여소 이름과 행정구역 이름은 사본에 없다. 관리자 화면은 station의 관리 대여소 목록으로, 기사 앱은 지도의 대여소 정보로 이름을 표시한다.
- 재고와 회수 대상은 직전 10분 판단이 저장한 현장 현황 사본의 값이고 기준 시각을 함께 준다. 조회 API는 rental과 report를 부르지 않는다(D-FOP-22).
- 스캔, 오프라인 입고, 미발견 보고, 종료 인계는 rental을 한 단계 부른다. 선저장한 뒤의 결과는 HTTP 오류가 아니라 200 응답의 `status`로 답한다. `PROCESSING`은 rental의 응답이 없어 결과를 모르는 상태다. 앱은 성공으로 표시하지 않고 같은 키로 다시 요청한다. 같은 키의 재요청은 저장된 결과를 답하고, `PROCESSING`이면 rental에 한 번 다시 확인한다(R-FOP-05).
- 모든 API에 공통 설계 6.3의 공통 예외가 적용된다. 입력 형식 오류는 `FOP_INVALID_INPUT`(400)이고 오류 표에 따로 적지 않는다.

## 2. 외부 API

<a id="api-fop-01" name="api-fop-01"></a>

### 2.1 API-FOP-01 센터 목록과 운영 요약

- GET `/admin/field-ops/centers` · F-FOP-01 센터 담당 권역 및 운영 요약 관리(기본 흐름 1, A1) · D-FOP-01
- bike 사본(EV-BIK-02) 기준의 센터 전체를 센터 번호순으로 한 번에 준다. 사용 중지 센터도 포함한다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| query | useStatus | string | N | 사용 여부로 거름 | ENABLED, DISABLED |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data[].centerId | string | N | 센터 번호 |
| 200 | data[].centerName | string | N | 센터 이름 |
| 200 | data[].address | string | N | 소재지 주소 |
| 200 | data[].latitude, data[].longitude | number | N | 센터 좌표. 노선의 출발·종료 기준 |
| 200 | data[].useStatus | string | N | ENABLED 사용, DISABLED 사용 중지 |
| 200 | data[].regionCount | integer | N | 담당 행정구역 수 |
| 200 | data[].stationCount | integer | N | 담당 대여소 수 |
| 200 | data[].driverCount | integer | N | 등록 기사 수(트럭 수) |
| 200 | data[].workingDriverCount | integer | N | 업무 중 기사 수 |
| 200 | data[].loadCapacity | integer | N | 적재 한도. 등록 기사 수 × 15 |
| 200 | data[].normalLoad, data[].brokenLoad | integer | N | 소속 기사의 현재 정상·고장 적재량 합계 |
| 200 | page.nextCursor | string | Y | 한 번에 주므로 항상 null |
| 200 | page.size | integer | N | 이번에 준 건수 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 403 | FOP_ACCESS_DENIED | 소속 지자체가 아님 | R-FOP-01, NF-FOP-01 |

```http
GET /admin/field-ops/centers HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
```

```json
{
  "data": [
    {
      "centerId": "0193d4e7-1da0-7fa4-a501-f4c7b1632051",
      "centerName": "강변정비센터",
      "address": "가람시 강변로 12",
      "latitude": 37.53125,
      "longitude": 127.02045,
      "useStatus": "ENABLED",
      "regionCount": 2,
      "stationCount": 48,
      "driverCount": 6,
      "workingDriverCount": 3,
      "loadCapacity": 90,
      "normalLoad": 11,
      "brokenLoad": 4
    }
  ],
  "page": { "nextCursor": null, "size": 1 }
}
```

<a id="api-fop-02" name="api-fop-02"></a>

### 2.2 API-FOP-02 센터 상세

- GET `/admin/field-ops/centers/{centerId}` · F-FOP-01 센터 담당 권역 및 운영 요약 관리(A1) · D-FOP-01·16
- 센터 기본 정보, 담당 권역, 자동 편입 대여소, 소속 기사를 준다. `이관 대기` 대여소는 `isTransferPending`으로 표시한다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | centerId | string | Y | 센터 번호 | UUIDv7 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.centerId, data.centerName, data.address, data.latitude, data.longitude, data.useStatus | — | N | API-FOP-01과 같음 |
| 200 | data.regions[].regionLevel | string | N | DISTRICT 자치구, DONG 행정동 |
| 200 | data.regions[].regionCode | string | N | 자치구 5자리 또는 행정동 10자리 |
| 200 | data.regions[].districtCode | string | N | 속한 자치구 코드 |
| 200 | data.stations[].stationId | string | N | 자동 편입된 대여소 번호 |
| 200 | data.stations[].status | string | N | WAIT_INSTALL, OPERATING, PAUSED, CLOSED |
| 200 | data.stations[].isTransferPending | boolean | N | 권역이 바뀌었지만 `작업 중` 방문이 끝나지 않아 이 센터에 남아 있으면 true |
| 200 | data.drivers[].driverId, data.drivers[].driverName | string | N | 소속 기사 |
| 200 | data.drivers[].isWorking | boolean | N | 업무 중이면 true |
| 200 | data.drivers[].normalLoad, data.drivers[].brokenLoad | integer | N | 기사별 적재량 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 404 | FOP_CENTER_NOT_FOUND | 사본에 없는 센터 | F-FOP-01 E1 |

```http
GET /admin/field-ops/centers/0193d4e7-1da0-7fa4-a501-f4c7b1632051 HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
```

```json
{
  "data": {
    "centerId": "0193d4e7-1da0-7fa4-a501-f4c7b1632051",
    "centerName": "강변정비센터",
    "address": "가람시 강변로 12",
    "latitude": 37.53125,
    "longitude": 127.02045,
    "useStatus": "ENABLED",
    "regions": [
      { "regionLevel": "DISTRICT", "regionCode": "11110", "districtCode": "11110" }
    ],
    "stations": [
      { "stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001", "status": "OPERATING", "isTransferPending": false }
    ],
    "drivers": [
      { "driverId": "0193d4e7-1da0-7fa4-a501-f4c7b1632061", "driverName": "김기사", "isWorking": true, "normalLoad": 4, "brokenLoad": 1 }
    ]
  }
}
```

<a id="api-fop-03" name="api-fop-03"></a>

### 2.3 API-FOP-03 행정구역 목록과 배정 현황

- GET `/admin/field-ops/admin-areas` · F-FOP-01 센터 담당 권역 및 운영 요약 관리(기본 흐름 1·2) · D-FOP-21
- 권역 설정 화면이 쓴다. field-ops가 station의 관할 기준표(API-STN-18)를 끝까지 읽어 자기 권역 배정과 맞대어 준다. 배정된 센터가 없는 줄이 미배정 행정구역이다. field-ops는 기준표를 저장하지 않는다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| query | isActive | boolean | N | 신규 편입에 쓸 수 있는 조합만 | 기본은 전체 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data[].districtCode | string | N | 자치구 코드. 숫자 5자리 |
| 200 | data[].districtName | string | N | 자치구 한글 명칭 |
| 200 | data[].adminDongCode | string | N | 행정동 코드. 숫자 10자리 |
| 200 | data[].adminDongName | string | N | 행정동 한글 명칭 |
| 200 | data[].isActive | boolean | N | 기준표의 활성 조합이면 true |
| 200 | data[].assignedCenterId | string | Y | 이 행정동을 맡은 센터. 없으면 null(미배정) |
| 200 | data[].assignedLevel | string | Y | 배정 단위. DISTRICT(자치구 통째), DONG(행정동). 미배정이면 null |
| 200 | page.nextCursor | string | Y | 한 번에 주므로 항상 null |
| 200 | page.size | integer | N | 이번에 준 건수 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 503 | FOP_AREA_UNAVAILABLE | station의 관할 기준표를 끝까지 받지 못함 | 0.6 station 무응답(F-FOP-01) |

```http
GET /admin/field-ops/admin-areas HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
```

```json
{
  "data": [
    {
      "districtCode": "11110",
      "districtName": "종로구",
      "adminDongCode": "1111051500",
      "adminDongName": "청운효자동",
      "isActive": true,
      "assignedCenterId": "0193d4e7-1da0-7fa4-a501-f4c7b1632051",
      "assignedLevel": "DISTRICT"
    }
  ],
  "page": { "nextCursor": null, "size": 1 }
}
```

<a id="api-fop-04" name="api-fop-04"></a>

### 2.4 API-FOP-04 담당 권역 저장

- PUT `/admin/field-ops/centers/{centerId}/regions` · F-FOP-01 센터 담당 권역 및 운영 요약 관리(기본 흐름 2~4) · D-FOP-01·16·21
- 그 센터의 담당 권역을 보낸 목록으로 통째로 바꾼다. 저장 전에 station의 관할 기준표(API-STN-18)로 코드와 자치구·행정동 쌍을 확인한다. 진행 중 방문이 있어도 저장하고(E2), 그 대여소만 `이관 대기`로 둔다. 감사 기록을 남긴다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | centerId | string | Y | 대상 센터 번호 | 사본의 사용 중 센터 |
| body | regions | object[] | Y | 담당 행정구역 전체. 빈 배열이면 권역을 비움 | 목록 안 중복 불가 |
| body | regions[].regionLevel | string | Y | 단위 | DISTRICT, DONG |
| body | regions[].regionCode | string | Y | 행정구역 코드 | 자치구 숫자 5자리, 행정동 숫자 10자리. 기준표의 활성 조합 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.centerId | string | N | 센터 번호 |
| 200 | data.regions[] | object[] | N | 저장한 권역. API-FOP-02의 `regions`와 같음 |
| 200 | data.stationCount | integer | N | 저장 뒤 담당 대여소 수 |
| 200 | data.transferPendingStationIds | string[] | N | `이관 대기`로 둔 대여소. E2는 오류가 아니라 이 값으로 답함. 없으면 빈 배열 |
| 200 | data.releasedVisitCount | integer | N | 옮겨지는 대여소에서 해제한 미착수 `예정 작업` 방문 수 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 404 | FOP_CENTER_NOT_FOUND | 소속 지자체의 센터가 아님 | F-FOP-01 E1 |
| 409 | FOP_CENTER_NOT_AVAILABLE | 사용 중지 센터 | F-FOP-01 E1 |
| 409 | FOP_REGION_DUPLICATED | 다른 센터에 배정된 행정구역, 또는 자치구와 그 하위 행정동을 함께 고름 | F-FOP-01 E1 |
| 400 | FOP_REGION_CODE_INVALID | 기준표에 없거나 비활성인 코드, 단위와 자릿수가 맞지 않음 | F-FOP-01 입력, D-FOP-21 |
| 503 | FOP_AREA_UNAVAILABLE | 기준표 조회 실패. 저장하지 않음 | 0.6 station 무응답(F-FOP-01) |

```http
PUT /admin/field-ops/centers/0193d4e7-1da0-7fa4-a501-f4c7b1632051/regions HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
Content-Type: application/json

{"regions":[{"regionLevel":"DISTRICT","regionCode":"11110"},{"regionLevel":"DONG","regionCode":"1114055000"}]}
```

```json
{
  "data": {
    "centerId": "0193d4e7-1da0-7fa4-a501-f4c7b1632051",
    "regions": [
      { "regionLevel": "DISTRICT", "regionCode": "11110", "districtCode": "11110" },
      { "regionLevel": "DONG", "regionCode": "1114055000", "districtCode": "11140" }
    ],
    "stationCount": 52,
    "transferPendingStationIds": ["001-0193d4e7-1da0-7fa4-a501-f4c7b1632002"],
    "releasedVisitCount": 1
  }
}
```

<a id="api-fop-05" name="api-fop-05"></a>

### 2.5 API-FOP-05 기사 목록

- GET `/admin/field-ops/drivers` · F-FOP-02 배송기사 소속 센터 · 현황 관리(기본 흐름 1, A1) · D-FOP-02
- account 사본 기준의 소속 지자체 배송기사를 준다. 연락처는 저장하지 않으므로 주지 않는다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| query | centerId | string | N | 소속 센터로 거름 | UUIDv7 |
| query | isWorking | boolean | N | 업무 중인 기사만 | |
| query | cursor | string | N | 다음 위치 | 직전 `page.nextCursor` |
| query | size | integer | N | 페이지 크기 | 1~50, 기본 20 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data[].driverId | string | N | 배송기사 번호 |
| 200 | data[].driverName | string | N | 이름 |
| 200 | data[].accountStatus | string | N | ACTIVE 사용, STOPPING 중지 처리 중, STOPPED 사용 중지 |
| 200 | data[].centerId | string | Y | 소속 센터. 배정 전이면 null |
| 200 | data[].lockStatus | string | N | NORMAL 정상, STOP_PENDING 중지 처리 중 |
| 200 | data[].isWorking | boolean | N | 업무 세션 상태. true 업무 중, false 비활성 |
| 200 | data[].normalLoad, data[].brokenLoad | integer | N | 정상·고장 적재량 |
| 200 | data[].extraCapacity | integer | N | 추가 회수 가능량. 15 − 정상 − 고장 |
| 200 | page | object | N | 목록 조회 정보 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 403 | FOP_ACCESS_DENIED | 소속 지자체가 아님 | R-FOP-01, NF-FOP-01 |

```http
GET /admin/field-ops/drivers?centerId=0193d4e7-1da0-7fa4-a501-f4c7b1632051 HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
```

```json
{
  "data": [
    {
      "driverId": "0193d4e7-1da0-7fa4-a501-f4c7b1632061",
      "driverName": "김기사",
      "accountStatus": "ACTIVE",
      "centerId": "0193d4e7-1da0-7fa4-a501-f4c7b1632051",
      "lockStatus": "NORMAL",
      "isWorking": true,
      "normalLoad": 4,
      "brokenLoad": 1,
      "extraCapacity": 10
    }
  ],
  "page": { "nextCursor": null, "size": 20 }
}
```

<a id="api-fop-06" name="api-fop-06"></a>

### 2.6 API-FOP-06 소속 센터 배정·변경

- PATCH `/admin/field-ops/drivers/{driverId}/center` · F-FOP-02 배송기사 소속 센터 · 현황 관리(기본 흐름 2~4) · D-FOP-02
- `driver` 행의 조건을 건 갱신 한 번으로 바꾼다. 감사 기록을 남긴다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | driverId | string | Y | 배송기사 번호 | 사본의 기사 |
| body | centerId | string | Y | 소속 센터 번호 | 사본의 사용 중 센터 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.driverId | string | N | 배송기사 번호 |
| 200 | data.centerId | string | N | 저장한 소속 센터 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 404 | FOP_DRIVER_NOT_FOUND | 소속 지자체의 기사가 아님 | F-FOP-02 E1 |
| 409 | FOP_DRIVER_NOT_ASSIGNABLE | 사용 중지된 기사 | F-FOP-02 E1 |
| 404 | FOP_CENTER_NOT_FOUND | 소속 지자체의 센터가 아님 | F-FOP-02 E1 |
| 409 | FOP_CENTER_NOT_AVAILABLE | 사용 중지 센터 | F-FOP-02 E1 |
| 409 | FOP_DRIVER_BUSY | 기사가 업무 중이거나 실린 자전거(처리 중 스캔 포함)가 1대 이상 | F-FOP-02 E2 |

```http
PATCH /admin/field-ops/drivers/0193d4e7-1da0-7fa4-a501-f4c7b1632061/center HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
Content-Type: application/json

{"centerId":"0193d4e7-1da0-7fa4-a501-f4c7b1632051"}
```

```json
{"data":{"driverId":"0193d4e7-1da0-7fa4-a501-f4c7b1632061","centerId":"0193d4e7-1da0-7fa4-a501-f4c7b1632051"}}
```

<a id="api-fop-07" name="api-fop-07"></a>

### 2.7 API-FOP-07 대시보드

- GET `/admin/field-ops/dashboard` · F-FOP-03 재배치 · 고장 회수 · 미발견 이력 조회 및 수동 재배정 · 오프라인 입고 기록(기본 흐름 1, A1) · D-FOP-12·22
- 센터별 요약과 대여소별 재고·재고 기준·트럭 목표·적용 규칙을 준다. 대여소 목록에만 페이지를 적용한다. 재고는 현장 현황 사본의 값이다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| query | centerId | string | N | 센터로 거름 | UUIDv7 |
| query | cursor | string | N | 대여소 목록의 다음 위치 | 직전 `page.nextCursor` |
| query | size | integer | N | 대여소 목록의 페이지 크기 | 1~50, 기본 20 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.centers[].centerId | string | N | 센터 번호 |
| 200 | data.centers[].planVersion | integer | N | 계획 버전 |
| 200 | data.centers[].planConfirmedAt | string | Y | 마지막으로 편성을 확정한 시각 |
| 200 | data.centers[].windowStart, data.centers[].windowEnd | string | Y | 지금 계획의 적용 시간대. 받은 계획이 없으면 null |
| 200 | data.centers[].isForecastMissing | boolean | N | 예측 미수신(재고 기준이 없거나 끝남)이면 true |
| 200 | data.centers[].lastRound.roundAt | string | Y | 마지막 판단 회차 |
| 200 | data.centers[].lastRound.result | string | Y | AI_TARGET AI 목표 적용, LEGACY_RULE 기존 규칙, HOLD 보류, FAILED 실패. 진행 중이면 null |
| 200 | data.centers[].lastRound.reason | string | Y | 기존 규칙·보류·실패의 사유 코드(ERD 3.13) |
| 200 | data.centers[].lastRound.unassignedQty | integer | Y | 미배정된 수량 |
| 200 | data.centers[].workingDriverCount | integer | N | 업무 중 기사 수 |
| 200 | data.centers[].unassignedTaskCount | integer | N | 미배정 업무 수 |
| 200 | data.stations[].stationId | string | N | 대여소 번호 |
| 200 | data.stations[].centerId | string | Y | 담당 센터. 미배정 지역이면 null |
| 200 | data.stations[].status | string | N | 대여소 운영 상태 |
| 200 | data.stations[].rackCount | integer | N | 거치대 수(수용량) |
| 200 | data.stations[].availableCount | integer | Y | 정상 재고. 현황을 받은 적이 없으면 null |
| 200 | data.stations[].brokenCount | integer | N | 고장 재고. 이 대여소에 거치된 회수 대상 수 |
| 200 | data.stations[].stockAsOf | string | Y | 재고의 기준 시각 |
| 200 | data.stations[].minQty, data.stations[].targetQty, data.stations[].maxQty | integer | Y | 재고 기준 최소·적정·최대. 유효한 기준이 없으면 null |
| 200 | data.stations[].direction | string | Y | 유효한 트럭 목표의 방향. DEPLOY 배치, COLLECT 수거, NONE 없음. 유효한 목표가 없으면 null |
| 200 | data.stations[].targetStock | integer | Y | 트럭 목표 재고 |
| 200 | data.stations[].appliedRule | string | Y | 마지막 판단에 쓴 규칙. AI_TARGET AI 목표, LEGACY_RULE 기존 규칙, HOLD 보류 |
| 200 | data.stations[].ruleReason | string | Y | 기존 규칙·보류의 사유 코드(ERD 3.14) |
| 200 | page | object | N | 대여소 목록의 조회 정보 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 404 | FOP_CENTER_NOT_FOUND | 소속 지자체의 센터가 아님 | F-FOP-03 입력 |

```http
GET /admin/field-ops/dashboard?centerId=0193d4e7-1da0-7fa4-a501-f4c7b1632051 HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
```

```json
{
  "data": {
    "centers": [
      {
        "centerId": "0193d4e7-1da0-7fa4-a501-f4c7b1632051",
        "planVersion": 318,
        "planConfirmedAt": "2026-12-19T14:10:20+09:00",
        "windowStart": "2026-12-19T14:00:00+09:00",
        "windowEnd": "2026-12-19T16:00:00+09:00",
        "isForecastMissing": false,
        "lastRound": { "roundAt": "2026-12-19T14:10:00+09:00", "result": "AI_TARGET", "reason": null, "unassignedQty": 0 },
        "workingDriverCount": 3,
        "unassignedTaskCount": 0
      }
    ],
    "stations": [
      {
        "stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
        "centerId": "0193d4e7-1da0-7fa4-a501-f4c7b1632051",
        "status": "OPERATING",
        "rackCount": 20,
        "availableCount": 3,
        "brokenCount": 1,
        "stockAsOf": "2026-12-19T14:10:05+09:00",
        "minQty": 5,
        "targetQty": 9,
        "maxQty": 15,
        "direction": "DEPLOY",
        "targetStock": 8,
        "appliedRule": "AI_TARGET",
        "ruleReason": null
      }
    ]
  },
  "page": { "nextCursor": null, "size": 20 }
}
```

<a id="api-fop-08" name="api-fop-08"></a>

### 2.8 API-FOP-08 기사별 추천 경로와 미배정 업무

- GET `/admin/field-ops/routes` · F-FOP-03 (같은 기능, 기본 흐름 1, A1) · D-FOP-04·08
- 업무 중 기사의 미완료 방문과 세부 작업, 아직 기사에게 배정하지 못한 업무와 사유를 준다. 수동 재배정(API-FOP-11)에 쓸 `assignSeq`를 함께 준다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| query | centerId | string | N | 센터로 거름 | UUIDv7 |
| query | driverId | string | N | 기사 한 명만 | 사본의 기사 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.routes[].driverId, data.routes[].driverName | string | N | 기사 |
| 200 | data.routes[].centerId | string | N | 소속 센터 |
| 200 | data.routes[].planVersion | integer | N | 계획 버전 |
| 200 | data.routes[].normalLoad, data.routes[].brokenLoad | integer | N | 현재 적재량 |
| 200 | data.routes[].visits[].visitId | string | N | 방문 번호 |
| 200 | data.routes[].visits[].visitSeq | integer | N | 방문 순서 |
| 200 | data.routes[].visits[].placeType | string | N | STATION 대여소, CENTER 소속 센터, OUTSIDE 대여소 밖 수동 회수 위치 |
| 200 | data.routes[].visits[].stationId | string | Y | 방문할 대여소 |
| 200 | data.routes[].visits[].status | string | N | PLANNED 예정 작업, WORKING 작업 중 |
| 200 | data.routes[].visits[].origin | string | N | AUTO 자동 편성, MANUAL 관리자 수동 배정 |
| 200 | data.routes[].visits[].isArrivalProtected | boolean | N | 도착 임박 보호 중이면 true |
| 200 | data.routes[].visits[].etaAt | string | Y | 도착 예정 시각 |
| 200 | data.routes[].visits[].tasks[].taskId | string | N | 작업 번호 |
| 200 | data.routes[].visits[].tasks[].workType | string | N | NORMAL_COLLECT 정상 회수, NORMAL_DEPLOY 정상 배치, BROKEN_RECOVER 고장·신고 회수, CENTER_UNLOAD 소속 센터 하차 |
| 200 | data.routes[].visits[].tasks[].assignedQty | integer | N | 권장 수량(배정 예정 수량) |
| 200 | data.routes[].visits[].tasks[].doneQty | integer | N | 확정한 수량 |
| 200 | data.routes[].visits[].tasks[].priority | integer | N | 1 완전 고갈·포화, 2 고장·신고 회수, 3 일반 재배치 |
| 200 | data.routes[].visits[].tasks[].appliedRule | string | Y | AI_TARGET, LEGACY_RULE. 정상 작업에만 |
| 200 | data.routes[].visits[].tasks[].assignSeq | integer | N | 배정 변경 순서 |
| 200 | data.routes[].visits[].tasks[].bikes[].bikeNo | string | N | 회수 대상 자전거 식별번호 |
| 200 | data.routes[].visits[].tasks[].bikes[].reportId | string | Y | 연결 신고 번호 |
| 200 | data.routes[].visits[].tasks[].bikes[].status | string | N | PENDING 회수 전, RECOVERED 회수, NOT_FOUND 미발견, RELEASED 해제 |
| 200 | data.unassignedTasks[].taskId | string | N | 작업 번호 |
| 200 | data.unassignedTasks[].centerId | string | N | 센터 번호 |
| 200 | data.unassignedTasks[].stationId | string | Y | 대여소 번호 |
| 200 | data.unassignedTasks[].workType | string | N | 작업 유형 |
| 200 | data.unassignedTasks[].assignedQty | integer | N | 권장 수량 |
| 200 | data.unassignedTasks[].unassignedReason | string | Y | NO_DRIVER 업무 중 기사 없음, CAPACITY 적재 제약, TIME_LIMIT 탐색 시간 초과, COOLDOWN 건너뛰기 재할당 제외 |
| 200 | data.unassignedTasks[].assignSeq | integer | N | 배정 변경 순서 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 404 | FOP_CENTER_NOT_FOUND | 소속 지자체의 센터가 아님 | F-FOP-03 입력 |
| 404 | FOP_DRIVER_NOT_FOUND | 소속 지자체의 기사가 아님 | F-FOP-03 입력 |

```http
GET /admin/field-ops/routes?centerId=0193d4e7-1da0-7fa4-a501-f4c7b1632051 HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
```

```json
{
  "data": {
    "routes": [
      {
        "driverId": "0193d4e7-1da0-7fa4-a501-f4c7b1632061",
        "driverName": "김기사",
        "centerId": "0193d4e7-1da0-7fa4-a501-f4c7b1632051",
        "planVersion": 318,
        "normalLoad": 4,
        "brokenLoad": 1,
        "visits": [
          {
            "visitId": "0193d4e7-1da0-7fa4-a501-f4c7b1632071",
            "visitSeq": 1,
            "placeType": "STATION",
            "stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
            "status": "PLANNED",
            "origin": "AUTO",
            "isArrivalProtected": false,
            "etaAt": "2026-12-19T14:25:00+09:00",
            "tasks": [
              {
                "taskId": "0193d4e7-1da0-7fa4-a501-f4c7b1632081",
                "workType": "NORMAL_DEPLOY",
                "assignedQty": 4,
                "doneQty": 0,
                "priority": 3,
                "appliedRule": "AI_TARGET",
                "assignSeq": 0,
                "bikes": []
              }
            ]
          }
        ]
      }
    ],
    "unassignedTasks": []
  }
}
```

<a id="api-fop-09" name="api-fop-09"></a>

### 2.9 API-FOP-09 고장·신고 회수 현황과 대여소 밖 목록

- GET `/admin/field-ops/recovery-targets` · F-FOP-03 (같은 기능, 기본 흐름 1, A1, A3) · D-FOP-06·08·22
- 현장 현황 사본의 회수 대상이다. rental이 신호 끊김·장기 미회수 Y를 빼고 준 목록이라 여기에 없는 자전거는 배정할 수 없다. `OUTSIDE`가 대여소 밖 수동 배정(API-FOP-12)의 대상이다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| query | locationType | string | N | 위치 구분 | STATION, OUTSIDE |
| query | centerId | string | N | 담당 센터로 거름(대여소 대상만) | UUIDv7 |
| query | cursor, size | — | N | 페이지 | 1.2 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data[].bikeNo | string | N | 자전거 식별번호 |
| 200 | data[].locationType | string | N | STATION 대여소에 거치됨, OUTSIDE 대여소 밖 |
| 200 | data[].stationId | string | Y | 거치된 대여소(자동 분실이면 분실 전 대여소) |
| 200 | data[].reason | string | N | rental이 준 회수 사유(API-RNT-39). 대여소 대상은 INSPECTION 점검, AUTO_LOST 자동 분실. 대여소 밖 대상은 THEFT 도난, LOST 분실, UNLOCK_FAIL 잠금 해제 실패 |
| 200 | data[].lastLatitude, data[].lastLongitude | number | Y | 대여소 밖 대상의 마지막 위치 |
| 200 | data[].locationCheckedAt | string | Y | 마지막 위치를 확인한 시각 |
| 200 | data[].reportId | string | Y | 연결 신고 번호 |
| 200 | data[].reportSummary | string | Y | 신고 내용 요약 |
| 200 | data[].snapshotAt | string | N | 이 값을 받은 현장 현황의 기준 시각(rental의 `baseAt`) |
| 200 | data[].assignedTaskId | string | Y | 진행 중인 회수 작업 번호. 없으면 null |
| 200 | data[].assignedDriverId | string | Y | 그 작업이 배정된 기사 |
| 200 | page | object | N | 목록 조회 정보 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 403 | FOP_ACCESS_DENIED | 소속 지자체가 아님 | R-FOP-01, NF-FOP-01 |

```http
GET /admin/field-ops/recovery-targets?locationType=OUTSIDE HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
```

```json
{
  "data": [
    {
      "bikeNo": "001-000123",
      "locationType": "OUTSIDE",
      "stationId": null,
      "reason": "LOST",
      "lastLatitude": 37.5701,
      "lastLongitude": 126.9822,
      "locationCheckedAt": "2026-12-19T13:58:00+09:00",
      "reportId": null,
      "reportSummary": null,
      "snapshotAt": "2026-12-19T14:10:05+09:00",
      "assignedTaskId": null,
      "assignedDriverId": null
    }
  ],
  "page": { "nextCursor": null, "size": 20 }
}
```

<a id="api-fop-10" name="api-fop-10"></a>

### 2.10 API-FOP-10 미발견 보고 이력

- GET `/admin/field-ops/not-found-reports` · F-FOP-03 (같은 기능, 기본 흐름 1, A1) · D-FOP-06
- 배송기사의 자전거별 미발견 보고와 rental 장기 미회수 반영 상태를 보고 시각 최신순으로 준다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| query | from, to | string | N | 보고 날짜 범위 | YYYY-MM-DD, from ≤ to |
| query | status | string | N | 반영 상태로 거름 | PROCESSING, REFLECTED, FAILED |
| query | cursor, size | — | N | 페이지 | 1.2 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data[].notFoundId | string | N | 미발견 번호 |
| 200 | data[].bikeNo | string | N | 대상 자전거 식별번호 |
| 200 | data[].visitId | string | N | 방문 번호 |
| 200 | data[].driverId | string | N | 보고한 기사 |
| 200 | data[].reportId | string | Y | 연결 신고 번호 |
| 200 | data[].memo | string | N | 미발견 메모 |
| 200 | data[].reportedAt | string | N | 보고 시각 |
| 200 | data[].status | string | N | PROCESSING 처리 중, REFLECTED 장기 미회수 반영 완료, FAILED 실패 |
| 200 | data[].failCode | string | Y | rental이 준 거절 사유 코드 |
| 200 | page | object | N | 목록 조회 정보 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | FOP_PERIOD_INVALID | 시작일이 종료일보다 늦음 | F-FOP-03 입력 |

```http
GET /admin/field-ops/not-found-reports?from=2026-12-18&to=2026-12-19 HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
```

```json
{
  "data": [
    {
      "notFoundId": "0193d4e7-1da0-7fa4-a501-f4c7b1632091",
      "bikeNo": "001-000124",
      "visitId": "0193d4e7-1da0-7fa4-a501-f4c7b1632072",
      "driverId": "0193d4e7-1da0-7fa4-a501-f4c7b1632061",
      "reportId": "0193d4e7-1da0-7fa4-a501-f4c7b1632101",
      "memo": "거치대와 주변을 확인했으나 없음",
      "reportedAt": "2026-12-19T11:20:00+09:00",
      "status": "REFLECTED",
      "failCode": null
    }
  ],
  "page": { "nextCursor": null, "size": 20 }
}
```

<a id="api-fop-11" name="api-fop-11"></a>

### 2.11 API-FOP-11 수동 재배정

- POST `/admin/field-ops/reassignments` · F-FOP-03 (같은 기능, 기본 흐름 2~4) · D-FOP-04·10·18
- 미배정이거나 `예정 작업`인 작업 하나를 지정한 업무 중 기사의 노선으로 옮긴다. 회수 대상에 연결 신고가 있으면 Report F-RPT-06 회수 대상 신고 상태 조회(API-RPT-14)로 단건 검증한다. report는 배정 불가를 200의 `isEligible` false로 답하고, field-ops는 그것을 `FOP_REPORT_NOT_ASSIGNABLE`로, 무응답과 report의 오류 응답을 `FOP_REPORT_UNAVAILABLE`로 답한다. 저장과 같은 트랜잭션에서 배정 변경 순서를 1 올리고 새 기사와 빠진 기사에게 EV-FOP-03을 기록한다.
- 멱등 키 헤더를 쓰지 않는다. 화면이 읽은 `assignSeq`를 함께 보내고, 순서가 이미 올라가 있으면 현재 배정이 요청과 같을 때는 현재 배정을 200으로 답하고(`isApplied` false) 다르면 `FOP_TASK_CHANGED`다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| body | taskId | string | Y | 옮길 작업 번호 | 상태가 OPEN |
| body | expectedAssignSeq | integer | Y | 화면이 읽은 배정 변경 순서 | 0 이상 |
| body | driverId | string | Y | 새로 맡을 기사 | 같은 센터의 업무 중 기사 |
| body | assignedQty | integer | N | 바꿀 권장 수량. 정상 작업에만 | 1 이상 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.taskId | string | N | 작업 번호 |
| 200 | data.visitId | string | N | 새로 배정된 방문 번호 |
| 200 | data.driverId | string | N | 맡은 기사 |
| 200 | data.assignedQty | integer | N | 권장 수량 |
| 200 | data.assignSeq | integer | N | 지금의 배정 변경 순서 |
| 200 | data.planVersion | integer | N | 지금의 계획 버전 |
| 200 | data.isApplied | boolean | N | 이번 요청으로 바꿨으면 true, 이미 같은 배정이면 false |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 404 | FOP_TASK_NOT_FOUND | 없는 작업이거나 이미 완료·취소됨 | F-FOP-03 입력 |
| 409 | FOP_DRIVER_NOT_WORKING | 대상 기사가 다른 센터이거나 `비활성` | F-FOP-03 E1 |
| 409 | FOP_LOAD_LIMIT_EXCEEDED | 대상 기사의 적재 한도(15대)를 넘음 | F-FOP-03 E1 |
| 409 | FOP_VISIT_WORKING_PROTECTED | 이미 `작업 중`인 방문의 작업을 바꾸려 함 | F-FOP-03 E1 |
| 409 | FOP_SCAN_PENDING | 그 방문에 `처리 중` 스캔이 남음 | F-FOP-03 E1, D-FOP-35 |
| 409 | FOP_REPORT_NOT_ASSIGNABLE | report가 `isEligible` false로 답함(신고 없음, 처리 중 아님, 회수 필요 결정 아님) 또는 신고의 자전거가 요청과 다름 | F-FOP-03 E2 |
| 503 | FOP_REPORT_UNAVAILABLE | report 응답 없음. 배정하지 않음 | F-FOP-03 E2 |
| 409 | FOP_TASK_CHANGED | 읽은 순서 뒤에 배정이 바뀌었거나 계획 버전이 겹침. 다시 조회 후 시도 | F-FOP-09 E3, NF-FOP-06 |

```http
POST /admin/field-ops/reassignments HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
Content-Type: application/json

{"taskId":"0193d4e7-1da0-7fa4-a501-f4c7b1632081","expectedAssignSeq":0,"driverId":"0193d4e7-1da0-7fa4-a501-f4c7b1632062"}
```

```json
{
  "data": {
    "taskId": "0193d4e7-1da0-7fa4-a501-f4c7b1632081",
    "visitId": "0193d4e7-1da0-7fa4-a501-f4c7b1632073",
    "driverId": "0193d4e7-1da0-7fa4-a501-f4c7b1632062",
    "assignedQty": 4,
    "assignSeq": 1,
    "planVersion": 319,
    "isApplied": true
  }
}
```

<a id="api-fop-12" name="api-fop-12"></a>

### 2.12 API-FOP-12 대여소 밖 미회수 수동 배정

- POST `/admin/field-ops/outside-recoveries` · F-FOP-03 (같은 기능, A3) · D-FOP-08·10·18
- 현장 현황 사본의 대여소 밖 목록에 있는 자전거를 기존 배송기사에게 배정한다. 위치와 확인 시각은 사본의 값을 쓴다. 별도 회수 방문(`OUTSIDE`, `MANUAL`)을 만들고 그 기사에게 EV-FOP-03 긴급 회수 배정을 기록한다(배정 저장부터 10분 유효). 자동 최적화는 이 방문을 만들거나 덮어쓰지 않는다.
- 같은 자전거의 진행 중 회수 작업은 하나다. 같은 기사로 다시 오면 기존 배정을 200으로 답한다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| body | bikeNo | string | Y | 자전거 식별번호 | 소속 지자체, 사본의 OUTSIDE 대상 |
| body | driverId | string | Y | 담당 기사 | 업무 중 기사 |
| body | reportId | string | N | 연결된 시민 신고 번호 | 있으면 API-RPT-14로 단건 검증. 응답의 `bikeNo`가 요청과 같아야 함 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 201 | data.visitId | string | N | 만든 회수 방문 번호 |
| 201 | data.taskId | string | N | 작업 번호 |
| 201 | data.bikeNo | string | N | 자전거 식별번호 |
| 201 | data.driverId | string | N | 맡은 기사 |
| 201 | data.targetLatitude, data.targetLongitude | number | N | 배정할 때의 마지막 위치 |
| 201 | data.locationCheckedAt | string | N | 그 위치를 확인한 시각 |
| 201 | data.assignSeq | integer | N | 배정 변경 순서(1) |
| 201 | data.notifyValidUntil | string | N | 긴급 회수 알림의 발송 유효 시각 |

기존 배정을 답할 때는 같은 본문을 200으로 준다.

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 403 | FOP_BIKE_OTHER_TENANT | 다른 지자체의 자전거 | F-FOP-03 입력 |
| 409 | FOP_BIKE_NOT_RECOVERABLE | 대여소 밖 목록에 없음(신호 끊김, 장기 미회수 Y, 위치 미확인) | F-FOP-03 A3 |
| 409 | FOP_BIKE_ALREADY_ASSIGNED | 이미 다른 기사의 회수 작업에 들어 있음 | F-FOP-03 A3 중복 배정 확인 |
| 409 | FOP_DRIVER_NOT_WORKING | 대상 기사가 `비활성` | F-FOP-03 E1 |
| 409 | FOP_LOAD_LIMIT_EXCEEDED | 대상 기사의 적재 한도(15대)를 넘음 | F-FOP-03 E1 |
| 409 | FOP_REPORT_NOT_ASSIGNABLE | report가 `isEligible` false로 답함(신고 없음, 처리 중 아님, 회수 필요 결정 아님) 또는 신고의 자전거가 요청과 다름 | F-FOP-03 E2 |
| 503 | FOP_REPORT_UNAVAILABLE | report 응답 없음 | F-FOP-03 E2 |

```http
POST /admin/field-ops/outside-recoveries HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
Content-Type: application/json

{"bikeNo":"001-000123","driverId":"0193d4e7-1da0-7fa4-a501-f4c7b1632061"}
```

```json
{
  "data": {
    "visitId": "0193d4e7-1da0-7fa4-a501-f4c7b1632074",
    "taskId": "0193d4e7-1da0-7fa4-a501-f4c7b1632082",
    "bikeNo": "001-000123",
    "driverId": "0193d4e7-1da0-7fa4-a501-f4c7b1632061",
    "targetLatitude": 37.5701,
    "targetLongitude": 126.9822,
    "locationCheckedAt": "2026-12-19T13:58:00+09:00",
    "assignSeq": 1,
    "notifyValidUntil": "2026-12-19T14:22:10+09:00"
  }
}
```

<a id="api-fop-13" name="api-fop-13"></a>

### 2.13 API-FOP-13 오프라인 입고 완료 기록

- POST `/admin/field-ops/offline-intakes` · F-FOP-03 (같은 기능, A2) · D-FOP-06·17·20
- 대여소 밖 미회수 자전거의 오프라인 회수·입고 증빙을 확인한 관리자가 기록한다. 입고 번호를 먼저 발급·저장한 뒤 Rent F-RNT-24 현장 작업 반영을 `미회수 → 운송 중`(앞 단계), `운송 중 → 정비 중`(입고) 순서로 부른다. 이미 `운송 중`이면 앞 단계가 없다. 입고가 확정되면 같은 입고 번호로 EV-FOP-02를 한 번 기록한다.
- `Idempotency-Key`를 입고 기록에 저장한다. 같은 관리자의 같은 키는 입고 번호를 새로 만들지 않고, 끝나지 않은 단계만 같은 단계별 요청 키와 입고 번호로 다시 확인한다. 확정된 앞 단계는 입고가 실패해도 되돌리지 않는다(E3).

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | Idempotency-Key | string | Y | 요청 고유값 | 80자 이하. 같은 키에 다른 본문이면 거절 |
| body | bikeNo | string | Y | 대상 자전거 식별번호 | 소속 지자체 |
| body | centerId | string | Y | 입고 센터 | 소속 지자체의 센터 |
| body | evidenceMemo | string | Y | 증빙 메모 | 1~300자 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.intakeId | string | N | 입고 번호 |
| 200 | data.bikeNo | string | N | 자전거 식별번호 |
| 200 | data.centerId | string | N | 입고 센터 |
| 200 | data.status | string | N | CONFIRMED 입고 확정, PROCESSING 결과 미확정(같은 키로 다시 요청), FAILED rental이 미반영 실패로 답함. E3는 이 값으로 답함 |
| 200 | data.pickupStep | string | N | 앞 단계. NONE 없음, PENDING 회수 요청 중, CONFIRMED 회수 확정 |
| 200 | data.completedAt | string | Y | 입고 시각. 확정일 때만 |
| 200 | data.failCode | string | Y | rental의 `rejectCode`. 실패일 때만 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 403 | FOP_BIKE_OTHER_TENANT | 다른 지자체의 자전거 | F-FOP-03 E3 |
| 404 | FOP_CENTER_NOT_FOUND | 소속 지자체의 센터가 아님 | F-FOP-03 E3 |
| 409 | FOP_INTAKE_IN_PROGRESS | 같은 자전거의 다른 입고가 처리 중 | NF-FOP-05 |
| 409 | FOP_IDEMPOTENCY_CONFLICT | 같은 키로 다른 내용을 보냄 | 공통 규격 3장 |

```http
POST /admin/field-ops/offline-intakes HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
Idempotency-Key: offline-intake-20261219-001
Content-Type: application/json

{"bikeNo":"001-000123","centerId":"0193d4e7-1da0-7fa4-a501-f4c7b1632051","evidenceMemo":"12/19 민원인 인계, 센터 입고 사진 확인"}
```

```json
{
  "data": {
    "intakeId": "0193d4e7-1da0-7fa4-a501-f4c7b1632111",
    "bikeNo": "001-000123",
    "centerId": "0193d4e7-1da0-7fa4-a501-f4c7b1632051",
    "status": "CONFIRMED",
    "pickupStep": "CONFIRMED",
    "completedAt": "2026-12-19T14:30:02+09:00",
    "failCode": null
  }
}
```

<a id="api-fop-14" name="api-fop-14"></a>

### 2.14 API-FOP-14 운영 기준 이력

- GET `/admin/field-ops/relocation-baselines` · F-FOP-04 재배치 운영 기준 관리 · 절감 효과 · 업무 통계 조회(보여 주는 것: 운영 기준 · 이력) · D-FOP-05
- 도입 전 재배치 운영 기준의 모든 버전을 최신순으로 준다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| query | cursor, size | — | N | 페이지 | 1.2 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data[].baselineId | string | N | 기준 번호 |
| 200 | data[].baselineVersion | integer | N | 기준 버전 |
| 200 | data[].periodStart, data[].periodEnd | string | N | 기준 기간 |
| 200 | data[].stationScope | string | N | 대상 대여소 범위 |
| 200 | data[].workUnit | string | N | 작업 단위. STATION_VISIT(대여소 방문 완료 단위) |
| 200 | data[].monthlyAvgCount | number | N | 도입 전 월평균 재배치 건수 |
| 200 | data[].contractFte | number | N | 재배치 계약 인력(FTE) |
| 200 | data[].monthlyLaborCost | string | N | 지자체 전체 월 인건비 총액(원) |
| 200 | data[].evidence | string | N | 증빙 정보 |
| 200 | data[].effectiveDate | string | N | 적용 시작일 |
| 200 | data[].isCurrent | boolean | N | 오늘 유효한 기준(적용 시작일이 오늘 이하인 것 중 최신 버전)이면 true |
| 200 | data[].createdAt | string | N | 등록 시각 |
| 200 | page | object | N | 목록 조회 정보 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 403 | FOP_ACCESS_DENIED | 소속 지자체가 아님 | R-FOP-01, NF-FOP-01 |

```http
GET /admin/field-ops/relocation-baselines HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
```

```json
{
  "data": [
    {
      "baselineId": "0193d4e7-1da0-7fa4-a501-f4c7b1632121",
      "baselineVersion": 2,
      "periodStart": "2026-01-01",
      "periodEnd": "2026-06-30",
      "stationScope": "관내 전체 대여소",
      "workUnit": "STATION_VISIT",
      "monthlyAvgCount": 1250.5,
      "contractFte": 12.5,
      "monthlyLaborCost": "45000000",
      "evidence": "2026년 상반기 위탁 운영 보고서",
      "effectiveDate": "2026-12-01",
      "isCurrent": true,
      "createdAt": "2026-11-28T10:00:00+09:00"
    }
  ],
  "page": { "nextCursor": null, "size": 20 }
}
```

<a id="api-fop-15" name="api-fop-15"></a>

### 2.15 API-FOP-15 운영 기준 등록·수정

- POST `/admin/field-ops/relocation-baselines` · F-FOP-04 (같은 기능, A1) · D-FOP-05
- 기존 기준을 덮어쓰지 않고 새 버전으로 저장한다. 수정도 이 요청이다. 저장과 같은 트랜잭션에서 감사 기록과 EV-FOP-04를 남긴다. `Idempotency-Key`를 기준 행에 저장해 같은 요청이 다시 와도 버전과 이벤트가 한 번만 생긴다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | Idempotency-Key | string | Y | 요청 고유값 | 80자 이하 |
| body | periodStart, periodEnd | string | Y | 기준 기간 | YYYY-MM-DD, 시작 ≤ 끝 |
| body | stationScope | string | Y | 대상 대여소 범위 | 1~200자 |
| body | monthlyAvgCount | number | Y | 도입 전 월평균 재배치 건수. 대여소 방문 완료 단위 | 0보다 크고 9,999,999.99 이하, 소수 둘째 자리까지(D-FOP-34) |
| body | contractFte | number | Y | 재배치 계약 인력(FTE) | 0보다 크고 99,999.99 이하, 소수 둘째 자리까지(D-FOP-34) |
| body | monthlyLaborCost | string | Y | 지자체 전체 월 인건비 총액(원) | 0보다 큰 정수의 10진 문자열 |
| body | evidence | string | Y | 증빙 정보 | 1~300자 |
| body | effectiveDate | string | Y | 적용 시작일 | YYYY-MM-DD |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 201 | data.baselineId | string | N | 발급한 기준 번호 |
| 201 | data.baselineVersion | integer | N | 새 기준 버전 |
| 201 | data.effectiveDate | string | N | 적용 시작일 |

같은 키의 재요청은 처음 결과를 200으로 준다.

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | FOP_BASELINE_VALUE_INVALID | 월평균 건수, 계약 인력(FTE), 월 인건비 중 하나가 0 이하이거나 저장 범위를 넘음 | F-FOP-04 E1, D-FOP-34 |
| 409 | FOP_IDEMPOTENCY_CONFLICT | 같은 키로 다른 내용을 보냄 | 공통 규격 3장 |

```http
POST /admin/field-ops/relocation-baselines HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
Idempotency-Key: baseline-20261219-001
Content-Type: application/json

{"periodStart":"2026-01-01","periodEnd":"2026-06-30","stationScope":"관내 전체 대여소","monthlyAvgCount":1250.5,"contractFte":12.5,"monthlyLaborCost":"45000000","evidence":"2026년 상반기 위탁 운영 보고서","effectiveDate":"2027-01-01"}
```

```json
{"data":{"baselineId":"0193d4e7-1da0-7fa4-a501-f4c7b1632122","baselineVersion":3,"effectiveDate":"2027-01-01"}}
```

<a id="api-fop-16" name="api-fop-16"></a>

### 2.16 API-FOP-16 절감 효과

- GET `/admin/field-ops/relocation-impact` · F-FOP-04 (같은 기능, 기본 흐름 1~4) · D-FOP-05, R-FOP-06
- 조회 기간과 겹치는 실제 활성 운영일의 완료 재배치를, 각 날짜에 유효했던 운영 기준의 일할 합산과 비교한다. Statistics F-STT-02와 같은 기준이다. 화면은 1개월·3개월·6개월·1년을 날짜로 바꿔 보낸다. 화면에 "시뮬레이션 데이터로 계산한 결과"와 "절감 가능 인건비 추정치" 안내를 함께 표시한다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| query | from | string | Y | 조회 시작일 | YYYY-MM-DD |
| query | to | string | Y | 조회 종료일 | from ≤ to, 최대 1년, 오늘(KST) 이하 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.from, data.to | string | N | 조회 기간 |
| 200 | data.activeDays | integer | N | 실제 활성 비교 일수. 0이면 화면이 활성일 없음을 안내 |
| 200 | data.expectedCount | number | Y | 도입 전 기대 건수(일할 합산). 유효한 기준이 없으면 null |
| 200 | data.actualCount | integer | N | 도입 후 완료 재배치 건수 |
| 200 | data.diffCount | number | Y | 증감 건수. 실제 − 기대 |
| 200 | data.changeRate | number | Y | 증감률(%). (실제 − 기준) ÷ 기준 × 100. 증가는 양수, 감소는 음수. 기대 건수가 없거나 0이면 null |
| 200 | data.savableFte | number | Y | 절감 가능 인력(FTE). 증가면 0 |
| 200 | data.savableLaborCost | string | Y | 절감 가능 인건비(원, 추정). 증가면 "0" |
| 200 | data.movedBikeCount | integer | N | 실제 이동 대수 참고치. 대여소 정상 배치 확정 대수 |
| 200 | data.brokenRecoveredCount | integer | N | 고장·신고 회수 대수 |
| 200 | data.isTodayIncluded | boolean | N | 오늘이 들어 있어 진행 중 데이터가 포함되면 true |
| 200 | data.isSimulated | boolean | N | 시뮬레이션 데이터로 계산한 결과면 true |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | FOP_PERIOD_INVALID | 시작일이 종료일보다 늦음, 1년 초과, 종료일이 오늘(KST)보다 미래 | F-FOP-04 E2 |

```http
GET /admin/field-ops/relocation-impact?from=2026-12-01&to=2026-12-19 HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
```

```json
{
  "data": {
    "from": "2026-12-01",
    "to": "2026-12-19",
    "activeDays": 19,
    "expectedCount": 766.44,
    "actualCount": 512,
    "diffCount": -254.44,
    "changeRate": -33.2,
    "savableFte": 4.15,
    "savableLaborCost": "9157000",
    "movedBikeCount": 2210,
    "brokenRecoveredCount": 61,
    "isTodayIncluded": true,
    "isSimulated": true
  }
}
```

<a id="api-fop-17" name="api-fop-17"></a>

### 2.17 API-FOP-17 센터·기사별 업무 통계

- GET `/admin/field-ops/work-stats` · F-FOP-04 (같은 기능, 기본 흐름 3·4) · D-FOP-05
- 조회 기간의 활성 운영일에 확정된 실적을 기사별로 준다. 센터별 값은 화면이 `centerId`로 묶는다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| query | from, to | string | Y | 조회 기간 | API-FOP-16과 같음 |
| query | centerId | string | N | 센터 필터 | UUIDv7 |
| query | driverId | string | N | 기사 필터 | 사본의 기사 |
| query | cursor, size | — | N | 페이지 | 1.2 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data[].centerId | string | Y | 기사의 지금 소속 센터 |
| 200 | data[].driverId, data[].driverName | string | N | 기사 |
| 200 | data[].collectedQty | integer | N | 정상 회수 대수 |
| 200 | data[].deployedQty | integer | N | 정상 배치 대수 |
| 200 | data[].recoveredCount | integer | N | 고장·신고 회수 건수 |
| 200 | data[].centerIntakeCount | integer | N | 센터 하차(입고) 건수 |
| 200 | data[].relocationVisitCount | integer | N | 완료 재배치 건수(EV-FOP-01과 같은 기준) |
| 200 | page | object | N | 목록 조회 정보 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | FOP_PERIOD_INVALID | 시작일이 종료일보다 늦음, 1년 초과, 종료일이 미래 | F-FOP-04 E2 |

```http
GET /admin/field-ops/work-stats?from=2026-12-01&to=2026-12-19 HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
```

```json
{
  "data": [
    {
      "centerId": "0193d4e7-1da0-7fa4-a501-f4c7b1632051",
      "driverId": "0193d4e7-1da0-7fa4-a501-f4c7b1632061",
      "driverName": "김기사",
      "collectedQty": 410,
      "deployedQty": 398,
      "recoveredCount": 22,
      "centerIntakeCount": 22,
      "relocationVisitCount": 96
    }
  ],
  "page": { "nextCursor": null, "size": 20 }
}
```

<a id="api-fop-18" name="api-fop-18"></a>

### 2.18 API-FOP-18 상세 작업 기록

- GET `/admin/field-ops/work-records` · F-FOP-04 (같은 기능, 보여 주는 것: 상세 작업 기록) · D-FOP-05
- 확정된 QR 스캔을 스캔 시각 최신순으로 준다. 단말 GPS는 주지 않는다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| query | from, to | string | Y | 조회 기간 | API-FOP-16과 같음 |
| query | centerId, driverId | string | N | 센터·기사 필터 | |
| query | cursor, size | — | N | 페이지 | 1.2 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data[].scanId | string | N | 스캔 고유값 |
| 200 | data[].driverId | string | N | 기사 |
| 200 | data[].scanType | string | N | 스캔 구분(2.26의 값 목록) |
| 200 | data[].bikeNo | string | N | 자전거 식별번호 |
| 200 | data[].visitId | string | Y | 방문 번호 |
| 200 | data[].stationId | string | Y | 스캔한 대여소 |
| 200 | data[].centerId | string | Y | 스캔한 센터 |
| 200 | data[].loadType | string | Y | 확정 뒤 적재 구분. NORMAL, BROKEN |
| 200 | data[].scannedAt | string | N | 스캔 시각 |
| 200 | page | object | N | 목록 조회 정보 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | FOP_PERIOD_INVALID | 시작일이 종료일보다 늦음, 1년 초과, 종료일이 미래 | F-FOP-04 E2 |

```http
GET /admin/field-ops/work-records?from=2026-12-19&to=2026-12-19&driverId=0193d4e7-1da0-7fa4-a501-f4c7b1632061 HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
```

```json
{
  "data": [
    {
      "scanId": "0193d4e7-1da0-7fa4-a501-f4c7b1632131",
      "driverId": "0193d4e7-1da0-7fa4-a501-f4c7b1632061",
      "scanType": "NORMAL_DEPLOY",
      "bikeNo": "001-000125",
      "visitId": "0193d4e7-1da0-7fa4-a501-f4c7b1632071",
      "stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
      "centerId": null,
      "loadType": null,
      "scannedAt": "2026-12-19T14:26:10+09:00"
    }
  ],
  "page": { "nextCursor": null, "size": 20 }
}
```

<a id="api-fop-19" name="api-fop-19"></a>

### 2.19 API-FOP-19 홈 조회와 세션 복원

- GET `/driver/field-ops/home` · F-FOP-05 배송기사 업무 세션 시작 · 종료 및 홈 조회(기본 흐름 1) · D-FOP-02·03
- 앱을 다시 열었을 때 기존 `업무 중` 세션을 그대로 돌려준다. 적재량은 세션이 끝나도 유지한 값이다. 종료 예정이 있으면 적용 시각을 함께 준다.

요청 항목은 없다.

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.driverId | string | N | 배송기사 번호 |
| 200 | data.lockStatus | string | N | NORMAL 정상, STOP_PENDING 중지 처리 중 |
| 200 | data.session.sessionId | string | Y | 활성 업무 세션 번호. 업무 중이 아니면 `session`이 null |
| 200 | data.session.status | string | Y | ACTIVE 업무 중 |
| 200 | data.session.startedAt | string | Y | 업무 시작 시각 |
| 200 | data.center.centerId | string | Y | 소속 센터. 배정 전이면 `center`가 null |
| 200 | data.center.centerName | string | Y | 센터 이름 |
| 200 | data.center.latitude, data.center.longitude | number | Y | 센터 좌표 |
| 200 | data.normalLoad, data.brokenLoad | integer | N | 정상·고장 적재량 |
| 200 | data.extraCapacity | integer | N | 추가 회수 가능량 |
| 200 | data.pendingScanCount | integer | N | 결과를 확인 중인 `처리 중` 스캔 수 |
| 200 | data.today.collectedQty, data.today.deployedQty | integer | N | 당일 정상 회수·배치 대수 |
| 200 | data.today.recoveredCount, data.today.centerIntakeCount | integer | N | 당일 고장·신고 회수, 센터 하차(입고) 건수 |
| 200 | data.nextVisit.visitId | string | Y | 다음 추천 업무의 방문 번호. 없으면 `nextVisit`이 null |
| 200 | data.nextVisit.placeType | string | Y | STATION, CENTER, OUTSIDE |
| 200 | data.nextVisit.stationId | string | Y | 방문할 대여소 |
| 200 | data.nextVisit.etaAt | string | Y | 도착 예정 시각 |
| 200 | data.closureScheduledAt | string | Y | 운영 종료 예정의 적용 시각. 예정이 없으면 null. 적재 중이면 앱이 이 시각 전 정상 자전거 하차·고장 자전거 입고를 안내 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 404 | FOP_DRIVER_NOT_FOUND | 사본에 없는 기사(계정 등록 이벤트를 아직 받지 못함) | F-FOP-11 2단계 |

```http
GET /driver/field-ops/home HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
```

```json
{
  "data": {
    "driverId": "0193d4e7-1da0-7fa4-a501-f4c7b1632061",
    "lockStatus": "NORMAL",
    "session": { "sessionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632141", "status": "ACTIVE", "startedAt": "2026-12-19T09:00:00+09:00" },
    "center": { "centerId": "0193d4e7-1da0-7fa4-a501-f4c7b1632051", "centerName": "강변정비센터", "latitude": 37.53125, "longitude": 127.02045 },
    "normalLoad": 4,
    "brokenLoad": 1,
    "extraCapacity": 10,
    "pendingScanCount": 0,
    "today": { "collectedQty": 18, "deployedQty": 14, "recoveredCount": 2, "centerIntakeCount": 1 },
    "nextVisit": { "visitId": "0193d4e7-1da0-7fa4-a501-f4c7b1632071", "placeType": "STATION", "stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001", "etaAt": "2026-12-19T14:25:00+09:00" },
    "closureScheduledAt": null
  }
}
```

<a id="api-fop-20" name="api-fop-20"></a>

### 2.20 API-FOP-20 업무 시작

- POST `/driver/field-ops/sessions/start` · F-FOP-05 (같은 기능, 기본 흐름 2·3) · D-FOP-02·03·28
- 지자체 사본(`tenant_snapshot`)의 현재 상태가 `ACTIVE`일 때만 받는다. 판정 중에 tenant를 부르지 않는다. 이 조건은 업무 시작에만 걸고, 이미 시작한 세션의 스캔·방문 완료·업무 종료(API-FOP-21·26~32)는 막지 않는다.
- `driver` 행의 조건을 건 갱신 한 번으로 소속 센터 배정, 잠금 `정상`, 활성 세션 없음, 계정 사용을 함께 확인한다. 성공하면 그 센터의 재최적화를 요청한다. 이미 활성 세션이 있으면 새로 만들지 않고 그 세션을 200으로 돌려준다(E1의 세션 복원).

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| body | latitude, longitude | number | N | 현재 앱 GPS 좌표. 없으면 소속 센터 좌표(또는 마지막 QR 확인 위치)를 임시로 씀 | 위도 −90~90, 경도 −180~180. 둘 다 있거나 둘 다 없어야 함 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 201 | data.sessionId | string | N | 업무 세션 번호 |
| 201 | data.status | string | N | ACTIVE 업무 중 |
| 201 | data.centerId | string | N | 출발·종료 기준 센터 |
| 201 | data.startedAt | string | N | 업무 시작 시각 |
| 201 | data.normalLoad, data.brokenLoad | integer | N | 이어받은 적재량 |
| 201 | data.isRestored | boolean | N | 기존 활성 세션을 돌려줬으면 true(이때 HTTP는 200) |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 409 | FOP_CENTER_NOT_ASSIGNED | 소속 센터 미배정 | F-FOP-05 E1 |
| 409 | FOP_DRIVER_LOCKED | 잠금 상태가 `중지 처리 중`이거나 계정이 사용 중이 아님 | F-FOP-05 E1 |
| 409 | FOP_TENANT_NOT_OPERATING | 지자체 사본의 현재 상태(적용 확정 기준)가 `활성`(ACTIVE)이 아님. 예정만 있으면 막지 않음 | F-FOP-05 E3 |

```http
POST /driver/field-ops/sessions/start HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
Content-Type: application/json

{"latitude":37.5312,"longitude":127.0204}
```

```json
{
  "data": {
    "sessionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632141",
    "status": "ACTIVE",
    "centerId": "0193d4e7-1da0-7fa4-a501-f4c7b1632051",
    "startedAt": "2026-12-19T09:00:00+09:00",
    "normalLoad": 0,
    "brokenLoad": 0,
    "isRestored": false
  }
}
```

<a id="api-fop-21" name="api-fop-21"></a>

### 2.21 API-FOP-21 업무 종료

- POST `/driver/field-ops/sessions/end` · F-FOP-05 (같은 기능, A1) · D-FOP-03
- `작업 중` 방문과 `처리 중` 스캔이 없을 때만 세션을 닫고 남은 `예정 작업`을 해제한 뒤 재최적화를 요청한다. 적재량과 QR 이력은 그대로 둔다. 이미 끝난 세션 번호로 다시 오면 같은 결과를 200으로 답한다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| body | sessionId | string | Y | 끝낼 업무 세션 번호 | 본인의 세션 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.sessionId | string | N | 업무 세션 번호 |
| 200 | data.status | string | N | ENDED 비활성 |
| 200 | data.endedAt | string | N | 종료 시각 |
| 200 | data.endReason | string | N | DRIVER 기사가 종료, TENANT_ENDED 지자체 운영 종료로 시스템이 종료 |
| 200 | data.releasedVisitCount | integer | N | 해제한 `예정 작업` 방문 수 |
| 200 | data.normalLoad, data.brokenLoad | integer | N | 유지되는 적재량 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 404 | FOP_SESSION_NOT_FOUND | 본인의 세션이 아님 | F-FOP-05 입력 |
| 409 | FOP_VISIT_NOT_COMPLETED | `대여소 작업 완료`를 누르지 않은 `작업 중` 방문이 남음 | F-FOP-05 E2 |
| 409 | FOP_SCAN_PENDING | 응답 확인 중인 `처리 중` 스캔이 남음 | F-FOP-05 E2 |

```http
POST /driver/field-ops/sessions/end HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
Content-Type: application/json

{"sessionId":"0193d4e7-1da0-7fa4-a501-f4c7b1632141"}
```

```json
{
  "data": {
    "sessionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632141",
    "status": "ENDED",
    "endedAt": "2026-12-19T18:02:00+09:00",
    "endReason": "DRIVER",
    "releasedVisitCount": 2,
    "normalLoad": 0,
    "brokenLoad": 0
  }
}
```

<a id="api-fop-22" name="api-fop-22"></a>

### 2.22 API-FOP-22 추천 동선과 지도

- GET `/driver/field-ops/route` · F-FOP-06 추천 동선 · 지도 조회 · 방문지 건너뛰기 · 이력 조회(기본 흐름 1) · D-FOP-04·08·12·22
- 최신 계획 버전의 미완료 방문을 순서대로 한 번에 준다. 같은 대여소의 정상 회수·배치와 고장·신고 회수는 한 방문 아래 작업으로 묶인다. 대여소 밖 수동 회수 방문은 `placeType`이 OUTSIDE이고 대상 자전거와 마지막 위치·확인 시각이 붙는다. 길 안내는 주지 않는다. 위치 갱신은 API-FOP-23이 받는다.

요청 항목은 없다.

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.planVersion | integer | N | 계획 버전 |
| 200 | data.planConfirmedAt | string | Y | 편성을 확정한 시각 |
| 200 | data.isForecastMissing | boolean | N | 예측 미수신이면 true |
| 200 | data.normalLoad, data.brokenLoad | integer | N | 현재 적재량 |
| 200 | data.visits[].visitId | string | N | 방문 번호 |
| 200 | data.visits[].visitSeq | integer | N | 방문 순서 |
| 200 | data.visits[].placeType | string | N | STATION 대여소, CENTER 소속 센터 하차, OUTSIDE 대여소 밖 수동 회수 |
| 200 | data.visits[].stationId | string | Y | 방문할 대여소 |
| 200 | data.visits[].centerId | string | Y | 센터 방문이면 소속 센터 |
| 200 | data.visits[].targetLatitude, data.visits[].targetLongitude | number | Y | 대여소 밖 방문의 마지막 위치 |
| 200 | data.visits[].locationCheckedAt | string | Y | 그 위치를 확인한 시각 |
| 200 | data.visits[].status | string | N | PLANNED 예정 작업, WORKING 작업 중 |
| 200 | data.visits[].origin | string | N | AUTO 자동 추천, MANUAL 관리자 수동 배정 |
| 200 | data.visits[].etaAt | string | Y | 도착 예정 시각 |
| 200 | data.visits[].stock.availableCount | integer | Y | 대여소 정상 재고. 대여소 방문이 아니면 `stock`이 null |
| 200 | data.visits[].stock.brokenCount | integer | Y | 대여소 고장 재고 |
| 200 | data.visits[].stock.stockAsOf | string | Y | 재고 기준 시각 |
| 200 | data.visits[].stock.minQty, data.visits[].stock.targetQty, data.visits[].stock.maxQty | integer | Y | 재고 기준 최소·적정·최대 |
| 200 | data.visits[].stock.targetStock | integer | Y | 트럭 목표 재고. 기존 규칙이면 null |
| 200 | data.visits[].tasks[].taskId | string | N | 작업 번호 |
| 200 | data.visits[].tasks[].workType | string | N | NORMAL_COLLECT, NORMAL_DEPLOY, BROKEN_RECOVER, CENTER_UNLOAD |
| 200 | data.visits[].tasks[].assignedQty | integer | N | 권장 수량 |
| 200 | data.visits[].tasks[].doneQty | integer | N | 확정한 수량 |
| 200 | data.visits[].tasks[].appliedRule | string | Y | AI_TARGET AI 트럭 목표 기준, LEGACY_RULE `적정` 기준 |
| 200 | data.visits[].tasks[].bikes[].bikeNo | string | N | 회수 대상 자전거 식별번호 |
| 200 | data.visits[].tasks[].bikes[].reportSummary | string | Y | 신고 내용 요약 |
| 200 | data.visits[].tasks[].bikes[].status | string | N | PENDING, RECOVERED, NOT_FOUND, RELEASED |

활성 세션이 없으면 `visits`가 빈 배열이다.

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 404 | FOP_DRIVER_NOT_FOUND | 사본에 없는 기사 | F-FOP-11 2단계 |

```http
GET /driver/field-ops/route HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
```

```json
{
  "data": {
    "planVersion": 318,
    "planConfirmedAt": "2026-12-19T14:10:20+09:00",
    "isForecastMissing": false,
    "normalLoad": 4,
    "brokenLoad": 1,
    "visits": [
      {
        "visitId": "0193d4e7-1da0-7fa4-a501-f4c7b1632071",
        "visitSeq": 1,
        "placeType": "STATION",
        "stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
        "centerId": null,
        "targetLatitude": null,
        "targetLongitude": null,
        "locationCheckedAt": null,
        "status": "PLANNED",
        "origin": "AUTO",
        "etaAt": "2026-12-19T14:25:00+09:00",
        "stock": { "availableCount": 3, "brokenCount": 1, "stockAsOf": "2026-12-19T14:10:05+09:00", "minQty": 5, "targetQty": 9, "maxQty": 15, "targetStock": 8 },
        "tasks": [
          { "taskId": "0193d4e7-1da0-7fa4-a501-f4c7b1632081", "workType": "NORMAL_DEPLOY", "assignedQty": 4, "doneQty": 0, "appliedRule": "AI_TARGET", "bikes": [] },
          {
            "taskId": "0193d4e7-1da0-7fa4-a501-f4c7b1632083",
            "workType": "BROKEN_RECOVER",
            "assignedQty": 1,
            "doneQty": 0,
            "appliedRule": null,
            "bikes": [ { "bikeNo": "001-000124", "reportSummary": "뒷바퀴 펑크", "status": "PENDING" } ]
          }
        ]
      }
    ]
  }
}
```

<a id="api-fop-23" name="api-fop-23"></a>

### 2.23 API-FOP-23 위치 갱신

- PUT `/driver/field-ops/location` · F-FOP-06 (같은 기능, 기본 흐름 1의 위치 갱신) · D-FOP-04
- 기사의 마지막 위치만 덮어쓴다. 재계산의 출발 위치와 도착 임박 보호(반경 500m(안)) 판정에 쓴다. 이력은 남기지 않는다. 저장된 값보다 오래된 측정 시각은 버린다.
- 앱은 `업무 중` 세션 동안만 30초(안)마다 보낸다. 위치 값은 따로 암호화하지 않고 전송 구간 암호화(TLS)와 DB 접근 제한으로 보호하며, 세션이 끝나면 저장된 값을 비운다(D-FOP-32, NF-FOP-02).

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| body | latitude | number | Y | 위도 | −90~90 |
| body | longitude | number | Y | 경도 | −180~180 |
| body | measuredAt | string | Y | 단말이 측정한 시각 | ISO 8601 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.gpsUpdatedAt | string | N | 저장된 마지막 위치의 시각 |
| 200 | data.planVersion | integer | Y | 지금의 계획 버전. 앱이 가진 값과 다르면 API-FOP-22를 다시 조회. 소속 센터가 없으면 null |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 404 | FOP_DRIVER_NOT_FOUND | 사본에 없는 기사 | F-FOP-11 2단계 |

```http
PUT /driver/field-ops/location HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
Content-Type: application/json

{"latitude":37.5665,"longitude":126.9780,"measuredAt":"2026-12-19T14:20:00+09:00"}
```

```json
{"data":{"gpsUpdatedAt":"2026-12-19T14:20:00+09:00","planVersion":318}}
```

<a id="api-fop-24" name="api-fop-24"></a>

### 2.24 API-FOP-24 방문지 건너뛰기

- POST `/driver/field-ops/visits/{visitId}/skip` · F-FOP-06 (같은 기능, 기본 흐름 2·3) · D-FOP-03·04
- 본인의 `예정 작업` 방문을 `건너뜀`으로 바꾸고 30분(안) 재할당 제외를 기록한 뒤 재최적화를 요청한다. 갱신된 순서는 API-FOP-22로 다시 받는다. 이미 본인이 건너뛴 방문이면 같은 결과를 200으로 답한다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | visitId | string | Y | 건너뛸 방문 번호 | 본인 배정 |
| body | reason | string | Y | 건너뛰기 사유 | 1~200자 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.visitId | string | N | 방문 번호 |
| 200 | data.status | string | N | SKIPPED 건너뜀 |
| 200 | data.cooldownExpiresAt | string | N | 이 기사에게 그 대여소를 다시 주지 않는 기한 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 409 | FOP_SESSION_NOT_ACTIVE | `업무 중` 세션이 없음 | F-FOP-06 사전 조건 |
| 404 | FOP_VISIT_NOT_FOUND | 없거나 본인 배정이 아닌 방문 | F-FOP-06 E1 |
| 409 | FOP_VISIT_NOT_PLANNED | 이미 `작업 중`·`완료`·`취소`된 방문. 방문 순서를 새로 고침 | F-FOP-06 E1 |
| 409 | FOP_SCAN_PENDING | 이 방문에 `처리 중` 스캔이 남음 | F-FOP-06 E1, D-FOP-35 |

```http
POST /driver/field-ops/visits/0193d4e7-1da0-7fa4-a501-f4c7b1632071/skip HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
Content-Type: application/json

{"reason":"도로 공사로 진입 불가"}
```

```json
{"data":{"visitId":"0193d4e7-1da0-7fa4-a501-f4c7b1632071","status":"SKIPPED","cooldownExpiresAt":"2026-12-19T14:52:00+09:00"}}
```

<a id="api-fop-25" name="api-fop-25"></a>

### 2.25 API-FOP-25 기간별 업무 이력

- GET `/driver/field-ops/history` · F-FOP-06 (같은 기능, A1) · D-FOP-03
- 본인의 기간별 실적 합계와 끝난 방문을 최신순으로 준다. 방문마다 확정된 QR 기록을 함께 준다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| query | from, to | string | N | 조회 기간. 없으면 오늘 | YYYY-MM-DD, from ≤ to |
| query | cursor, size | — | N | 방문 목록의 페이지 | 1.2 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.summary.collectedQty, data.summary.deployedQty | integer | N | 기간의 정상 회수·배치 대수 |
| 200 | data.summary.recoveredCount, data.summary.centerIntakeCount | integer | N | 기간의 고장·신고 회수, 센터 하차(입고) 건수 |
| 200 | data.visits[].visitId | string | N | 방문 번호 |
| 200 | data.visits[].placeType | string | N | STATION, CENTER, OUTSIDE |
| 200 | data.visits[].stationId | string | Y | 방문한 대여소 |
| 200 | data.visits[].status | string | N | DONE 완료, SKIPPED 건너뜀, CANCELED 취소 |
| 200 | data.visits[].closedAt | string | N | 끝난 시각 |
| 200 | data.visits[].collectedQty, data.visits[].deployedQty | integer | N | 그 방문의 정상 회수·배치 확정 대수 |
| 200 | data.visits[].scans[].scanId | string | N | 스캔 고유값 |
| 200 | data.visits[].scans[].scanType | string | N | 스캔 구분 |
| 200 | data.visits[].scans[].bikeNo | string | N | 자전거 식별번호 |
| 200 | data.visits[].scans[].scannedAt | string | N | 스캔 시각 |
| 200 | page | object | N | 방문 목록의 조회 정보 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | FOP_PERIOD_INVALID | 시작일이 종료일보다 늦음 | F-FOP-06 E2 |

```http
GET /driver/field-ops/history?from=2026-12-19&to=2026-12-19 HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
```

```json
{
  "data": {
    "summary": { "collectedQty": 18, "deployedQty": 14, "recoveredCount": 2, "centerIntakeCount": 1 },
    "visits": [
      {
        "visitId": "0193d4e7-1da0-7fa4-a501-f4c7b1632075",
        "placeType": "STATION",
        "stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632003",
        "status": "DONE",
        "closedAt": "2026-12-19T11:42:00+09:00",
        "collectedQty": 0,
        "deployedQty": 1,
        "scans": [
          { "scanId": "0193d4e7-1da0-7fa4-a501-f4c7b1632132", "scanType": "NORMAL_DEPLOY", "bikeNo": "001-000126", "scannedAt": "2026-12-19T11:40:10+09:00" }
        ]
      }
    ]
  },
  "page": { "nextCursor": null, "size": 20 }
}
```

<a id="api-fop-26" name="api-fop-26"></a>

### 2.26 API-FOP-26 정상 회수와 센터 정상 상차 스캔

- POST `/driver/field-ops/scans/pickup` · F-FOP-07 재배치 QR 스캔 (정상 회수 · 배치 · 미배치 거치 · 고장 발견)(기본 흐름 1~3, A1-2) · S1 QR 현장 스캔 공통 검증 및 멱등 확정 · D-FOP-02·03·19
- 싣는 스캔이다. 대여소의 정상 회수(`대기 → 운송 중`)와 소속 센터의 정상 상차(`미배치 → 운송 중`)를 받는다. 중지 처리 중인 기사는 Gateway가 막는다.

**스캔 공통 규칙(API-FOP-26·27·28·30·31)**

- 앱은 온라인일 때만 보낸다(S1 E1). 오프라인이면 앱이 스캔을 막으므로 이 예외에는 오류 코드가 없다.
- `scanId`는 앱이 스캔마다 만든 UUID이고 멱등 키다. 별도 `Idempotency-Key` 헤더를 쓰지 않는다. 같은 `scanId`가 다시 오면 저장된 결과를 답하고, `PROCESSING`이면 rental에 같은 값으로 한 번 다시 확인한다. 같은 `scanId`에 다른 자전거나 다른 스캔 구분이면 `FOP_SCAN_KEY_CONFLICT`다.
- 선저장 전 검증(S1 2단계)에서 걸리면 HTTP 오류로 답하고 스캔 기록을 남기지 않는다. 자전거의 이용 상태(대여 중·임시잠금·정비 중), 이 대여소의 자전거인지, 점검, 대여소 운영 상태, 단말 연결은 rental이 판정한다. field-ops는 선저장 뒤 Rent F-RNT-24 현장 작업 반영을 부르고 그 결과를 200의 `status`와 `failCode`로 답한다.
- `status`가 FAILED면 적재량을 바꾸지 않는다. 예외는 점검 거절(`INSPECTION`)로, 거치·센터 하차에서 트럭에 실린 정상 적재를 고장으로 한 번만 바꾼다(`isReclassified`).
- 스캔 구분 `scanType`의 값은 NORMAL_COLLECT 정상 회수, NORMAL_DEPLOY 정상 배치, FIRST_DOCK 미배치 최초 거치, RECOVER 고장·신고 회수, CENTER_LOAD 센터 정상 상차, CENTER_UNLOAD 센터 정상 하차, CENTER_INTAKE 소속 센터 하차(고장 입고), DIRECT_INTAKE 센터 직접 입고, FAULT_FOUND 작업 중 고장 발견이다.
- rental의 응답은 200의 `result`다(3.7). `APPLIED`(고장 발견은 `INSPECTION_REQUESTED`)면 `status`를 CONFIRMED로, `REJECTED`면 FAILED로 정리하고 rental의 `rejectCode`를 그대로 `failCode`에 담는다. rental의 거절은 모두 최종(`isFinal` 참)이라 같은 `scanId`로 다시 보내지 않는다. 기사가 다시 스캔하면 새 `scanId`다.
- `failCode`의 값은 INSPECTION 점검 자전거(rental E8), STATION_NOT_OPERATING 운영하지 않는 대여소(rental E3), STATION_OTHER_TENANT 다른 지자체의 대여소(rental E3), DEVICE_UNLINKED 단말 미연결(rental E9), NOT_TASK_BIKE 이 작업의 자전거가 아님(rental E1), STATE_MISMATCH 이용 상태 불일치(rental E2), CONFLICT 동시 요청(rental E7), BIKE_NOT_REGISTERED rental 사본에 없는 자전거다. 원본은 Rent API-RNT-34~37의 `rejectCode`다.

**스캔 공통 요청 항목**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| body | scanId | string | Y | 스캔 고유값 | UUID 36자 |
| body | scanType | string | Y | 스캔 구분 | API마다 받는 값이 다름 |
| body | bikeNo | string | Y | 자전거 QR에서 읽은 자전거 식별번호 | `{지자체 번호}-{6자리}`. 앞 3자리가 `X-Tenant-ID`와 같아야 함 |
| body | visitId | string | 조건부 | 작업하는 방문 번호 | 대여소·센터·수동 회수 방문의 스캔에 필수. FIRST_DOCK, DIRECT_INTAKE, 방문 없는 FAULT_FOUND는 생략 |
| body | stationId | string | 조건부 | 스캔한 대여소 | 대여소 스캔에 필수 |
| body | centerId | string | 조건부 | 스캔한 센터 | 센터 스캔에 필수 |
| body | deviceLatitude, deviceLongitude | number | N | 단말 GPS | 없으면 마지막 QR 위치나 수동 선택 대여소를 씀 |
| body | isManualPlace | boolean | N | 대여소를 수동으로 골랐으면 true | 기본 false |
| body | scannedAt | string | Y | 스캔 시각 | ISO 8601 |

**스캔 공통 응답 항목**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.scanId | string | N | 스캔 고유값 |
| 200 | data.scanType | string | N | 스캔 구분 |
| 200 | data.bikeNo | string | N | 자전거 식별번호 |
| 200 | data.status | string | N | CONFIRMED 확정, PROCESSING 처리 중(결과 미확정. 성공으로 표시하지 않음), FAILED 실패 |
| 200 | data.failCode | string | Y | 실패 사유. 실패일 때만 |
| 200 | data.rentalStationStatus | string | Y | `STATION_NOT_OPERATING`일 때 rental이 `stationStatus`로 답한 대여소 운영 상태(WAIT_INSTALL, PAUSED, CLOSED). rental 사본에 없는 대여소는 WAIT_INSTALL |
| 200 | data.loadType | string | Y | 확정 뒤 이 자전거의 적재 구분. NORMAL, BROKEN. 적재와 무관하면 null |
| 200 | data.isInspection | boolean | N | 수거 응답이 점검이어서 고장 적재로 실었으면 true. 정상 재배치 실적에서 뺌 |
| 200 | data.isReclassified | boolean | N | 점검 거절로 정상 적재를 고장으로 바꿨으면 true |
| 200 | data.visitId | string | Y | 방문 번호 |
| 200 | data.visitStatus | string | Y | 스캔 뒤 방문 상태. 첫 QR이 확정되면 WORKING, 거치 거절로 취소했으면 CANCELED |
| 200 | data.intakeId | string | Y | 입고 번호. CENTER_INTAKE, DIRECT_INTAKE에만 |
| 200 | data.normalLoad, data.brokenLoad | integer | N | 갱신된 정상·고장 적재량 |
| 200 | data.extraCapacity | integer | N | 추가 회수 가능량 |
| 200 | data.settledAt | string | Y | 확정·실패로 정리한 시각. 처리 중이면 null |

**이 API의 요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| body | scanType | string | Y | 스캔 구분 | NORMAL_COLLECT(대여소), CENTER_LOAD(소속 센터) |

나머지는 스캔 공통 요청 항목과 같다. 응답은 스캔 공통 응답 항목이다. 수거 응답이 점검이면 `status`는 CONFIRMED, `loadType`은 BROKEN, `isInspection`은 true다. CENTER_LOAD의 점검 거절은 FAILED·`INSPECTION`이고 정비센터 입고를 안내한다(E4).

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 409 | FOP_SESSION_NOT_ACTIVE | `업무 중` 세션이 없음 | S1 E2 |
| 403 | FOP_BIKE_OTHER_TENANT | 다른 지자체의 자전거 | F-FOP-07 E1 |
| 404 | FOP_VISIT_NOT_FOUND | 본인의 방문이 아니거나 대여소·센터가 방문과 다름 | F-FOP-07 E1 |
| 409 | FOP_VISIT_CANCELED | 첫 QR 전에 10분 재계산으로 취소된 방문. 다음 목적지로 이동 | S1 E2, F-FOP-07 E1 |
| 409 | FOP_OTHER_VISIT_WORKING | 다른 대여소의 `작업 중` 방문이 완료되지 않음. 그 방문을 완료한 뒤 스캔 | S1 E2, F-FOP-07 E2 |
| 409 | FOP_LOAD_LIMIT_EXCEEDED | 정상 + 고장 + 처리 중이 15대를 넘음 | S1 E2, F-FOP-07 E2 |
| 409 | FOP_BIKE_SCAN_PENDING | 같은 자전거의 다른 스캔이 `처리 중` | S1 E2(중복 위험) |
| 409 | FOP_SCAN_KEY_CONFLICT | 같은 `scanId`로 다른 내용을 보냄 | S1 E2(중복 위험) |
| 200 | (응답 값) status=FAILED | rental이 미반영 실패로 답함. `failCode`로 구분 | S1 E3, F-FOP-07 E1·E4 |
| 200 | (응답 값) status=PROCESSING | rental 응답 없음. 같은 `scanId`로 다시 요청하거나 30초 자동 확인(F-FOP-11)을 기다림 | S1 E3 |

```http
POST /driver/field-ops/scans/pickup HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
Content-Type: application/json

{"scanId":"0193d4e7-1da0-7fa4-a501-f4c7b1632133","scanType":"NORMAL_COLLECT","bikeNo":"001-000127","visitId":"0193d4e7-1da0-7fa4-a501-f4c7b1632071","stationId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001","deviceLatitude":37.5665,"deviceLongitude":126.978,"scannedAt":"2026-12-19T14:26:00+09:00"}
```

```json
{
  "data": {
    "scanId": "0193d4e7-1da0-7fa4-a501-f4c7b1632133",
    "scanType": "NORMAL_COLLECT",
    "bikeNo": "001-000127",
    "status": "CONFIRMED",
    "failCode": null,
    "rentalStationStatus": null,
    "loadType": "NORMAL",
    "isInspection": false,
    "isReclassified": false,
    "visitId": "0193d4e7-1da0-7fa4-a501-f4c7b1632071",
    "visitStatus": "WORKING",
    "intakeId": null,
    "normalLoad": 5,
    "brokenLoad": 1,
    "extraCapacity": 9,
    "settledAt": "2026-12-19T14:26:01+09:00"
  }
}
```

<a id="api-fop-27" name="api-fop-27"></a>

### 2.27 API-FOP-27 정상 배치, 미배치 최초 거치, 센터 정상 하차 스캔

- POST `/driver/field-ops/scans/dock` · F-FOP-07 (같은 기능, 기본 흐름 1~3, A1) · S1 · D-FOP-03·19
- 내리는 스캔이다. 정상 배치(`운송 중 → 대기`), 센터 상차 없는 미배치 최초 거치(`미배치 → 대기`, 적재량 변동 없음), 소속 센터 정상 하차(`운송 중 → 미배치`)를 받는다. 중지 처리 중인 기사도 쓸 수 있다.
- rental이 운영하지 않는 대여소로 거절하면(E5) 앱 표시보다 rental 응답을 우선한다. 스캔을 실패로 정리하고 그 `예정 작업` 방문을 취소한 뒤 재최적화를 요청한다. 점검 거절(E4)은 다른 거치 거절보다 우선한다. 단말 미연결(E6)이면 연결을 확인하고 다시 스캔하게 안내하고, 최초 거치는 `미배치`로 남는다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| body | scanType | string | Y | 스캔 구분 | NORMAL_DEPLOY(대여소), FIRST_DOCK(대여소), CENTER_UNLOAD(소속 센터) |

나머지는 스캔 공통 요청 항목과 같다. 응답은 스캔 공통 응답 항목이다.

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 409 | FOP_SESSION_NOT_ACTIVE | `업무 중` 세션이 없음 | S1 E2 |
| 403 | FOP_BIKE_OTHER_TENANT | 다른 지자체의 자전거 | F-FOP-07 E1 |
| 404 | FOP_VISIT_NOT_FOUND | 본인의 방문이 아니거나 대여소·센터가 방문과 다름 | F-FOP-07 E1 |
| 409 | FOP_VISIT_CANCELED | 첫 QR 전에 취소된 방문 | S1 E2, F-FOP-07 E1 |
| 409 | FOP_OTHER_VISIT_WORKING | 다른 대여소의 `작업 중` 방문이 완료되지 않음 | S1 E2, F-FOP-07 E2 |
| 409 | FOP_BROKEN_BIKE_NOT_DEPLOYABLE | 고장으로 실린 자전거를 일반 대여소에 배치하려 함. 센터 하차를 안내 | F-FOP-07 E2 |
| 409 | FOP_BIKE_NOT_CARRIED | NORMAL_DEPLOY·CENTER_UNLOAD인데 본인이 실은 정상 자전거가 아님 | F-FOP-07 기본 흐름 2, R-FOP-03 |
| 409 | FOP_CENTER_MISMATCH | 소속 센터가 아닌 곳에서 CENTER_UNLOAD | F-FOP-07 A1 |
| 409 | FOP_BIKE_SCAN_PENDING | 같은 자전거의 다른 스캔이 `처리 중` | S1 E2(중복 위험) |
| 409 | FOP_SCAN_KEY_CONFLICT | 같은 `scanId`로 다른 내용을 보냄 | S1 E2(중복 위험) |
| 200 | (응답 값) status=FAILED, failCode=INSPECTION | 점검 자전거. 트럭에 실려 있으면 `isReclassified` true | F-FOP-07 E4 |
| 200 | (응답 값) status=FAILED, failCode=STATION_NOT_OPERATING | 설치 대기·일시 중지·폐쇄. `rentalStationStatus`와 `visitStatus`=CANCELED | F-FOP-07 E5, S1 E3 |
| 200 | (응답 값) status=FAILED, failCode=DEVICE_UNLINKED | 단말 미연결 | F-FOP-07 E6 |
| 200 | (응답 값) status=FAILED, 그 밖의 failCode | 이용 상태나 대여소 불일치 | F-FOP-07 E1, S1 E3 |
| 200 | (응답 값) status=PROCESSING | rental 응답 없음 | S1 E3 |

```http
POST /driver/field-ops/scans/dock HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
Content-Type: application/json

{"scanId":"0193d4e7-1da0-7fa4-a501-f4c7b1632134","scanType":"NORMAL_DEPLOY","bikeNo":"001-000125","visitId":"0193d4e7-1da0-7fa4-a501-f4c7b1632071","stationId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001","scannedAt":"2026-12-19T14:27:00+09:00"}
```

```json
{
  "data": {
    "scanId": "0193d4e7-1da0-7fa4-a501-f4c7b1632134",
    "scanType": "NORMAL_DEPLOY",
    "bikeNo": "001-000125",
    "status": "FAILED",
    "failCode": "STATION_NOT_OPERATING",
    "rentalStationStatus": "PAUSED",
    "loadType": "NORMAL",
    "isInspection": false,
    "isReclassified": false,
    "visitId": "0193d4e7-1da0-7fa4-a501-f4c7b1632071",
    "visitStatus": "CANCELED",
    "intakeId": null,
    "normalLoad": 5,
    "brokenLoad": 1,
    "extraCapacity": 9,
    "settledAt": "2026-12-19T14:27:01+09:00"
  }
}
```

<a id="api-fop-28" name="api-fop-28"></a>

### 2.28 API-FOP-28 작업 중 고장 발견

- POST `/driver/field-ops/scans/fault-found` · F-FOP-07 (같은 기능, A2) · S1 · D-FOP-19
- 트럭에 실려 있거나 대여소에 거치된 자전거의 고장을 Rent F-RNT-24 현장 작업 반영에 알린다. bike를 직접 부르지 않는다. 확정되면 트럭에 실린 자전거는 적재 구분이 정상에서 고장으로 바뀐다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| body | scanType | string | Y | 스캔 구분 | FAULT_FOUND |
| body | faultNote | string | Y | 고장 내용 | 1~200자(D-FOP-30). rental의 `faultContent`는 더 길게 받으므로 그대로 전달 |

나머지는 스캔 공통 요청 항목과 같다. 응답은 스캔 공통 응답 항목이다. 트럭에 실린 자전거였으면 `loadType`이 BROKEN이다.

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 409 | FOP_SESSION_NOT_ACTIVE | `업무 중` 세션이 없음 | S1 E2 |
| 403 | FOP_BIKE_OTHER_TENANT | 다른 지자체의 자전거 | F-FOP-07 E1 |
| 409 | FOP_BIKE_SCAN_PENDING | 같은 자전거의 다른 스캔이 `처리 중` | S1 E2(중복 위험) |
| 409 | FOP_SCAN_KEY_CONFLICT | 같은 `scanId`로 다른 내용을 보냄 | S1 E2(중복 위험) |
| 200 | (응답 값) status=FAILED | rental이 미반영 실패로 답함. 기록을 취소 | F-FOP-07 A2-1, S1 E3 |
| 200 | (응답 값) status=PROCESSING | rental 응답 없음. 같은 `scanId`로 다시 확인 | F-FOP-07 A2-1, S1 E3 |

```http
POST /driver/field-ops/scans/fault-found HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
Content-Type: application/json

{"scanId":"0193d4e7-1da0-7fa4-a501-f4c7b1632135","scanType":"FAULT_FOUND","bikeNo":"001-000127","faultNote":"체인 이탈","scannedAt":"2026-12-19T14:28:00+09:00"}
```

```json
{
  "data": {
    "scanId": "0193d4e7-1da0-7fa4-a501-f4c7b1632135",
    "scanType": "FAULT_FOUND",
    "bikeNo": "001-000127",
    "status": "CONFIRMED",
    "failCode": null,
    "rentalStationStatus": null,
    "loadType": "BROKEN",
    "isInspection": false,
    "isReclassified": false,
    "visitId": null,
    "visitStatus": null,
    "intakeId": null,
    "normalLoad": 4,
    "brokenLoad": 2,
    "extraCapacity": 9,
    "settledAt": "2026-12-19T14:28:01+09:00"
  }
}
```

<a id="api-fop-29" name="api-fop-29"></a>

### 2.29 API-FOP-29 대여소 작업 완료와 센터 방문 완료

- POST `/driver/field-ops/visits/{visitId}/complete` · F-FOP-07 (같은 기능, 기본 흐름 4), F-FOP-08 고장 · 신고 회수 QR 스캔 · 소속 센터 하차 · 자전거별 미발견 보고(기본 흐름 2) · D-FOP-03·05
- `작업 중` 방문을 `완료`로 바꾼다. 대여소 방문이고 확정된 정상 회수·정상 배치 스캔이 1건 이상일 때만 같은 트랜잭션에서 EV-FOP-01을 한 번 기록한다. 고장·신고 회수만 한 방문, 미배치 최초 거치, 센터 정상 상·하차는 세지 않는다. 완료 뒤 재최적화를 요청한다.
- 대여소 밖 수동 회수 방문은 회수 스캔이 확정되면 스스로 완료되므로 이 요청을 쓰지 않는다. 이미 완료한 방문이면 같은 결과를 200으로 답하고 이벤트를 다시 만들지 않는다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | visitId | string | Y | 완료할 방문 번호 | 본인의 대여소·센터 방문 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.visitId | string | N | 방문 번호 |
| 200 | data.status | string | N | DONE 완료 |
| 200 | data.closedAt | string | N | 대여소 작업 완료 시각 |
| 200 | data.collectedQty, data.deployedQty | integer | N | 이 방문의 정상 회수·배치 확정 대수 |
| 200 | data.isRelocationCounted | boolean | N | 재배치 실적(EV-FOP-01)에 들어가면 true |
| 200 | data.normalLoad, data.brokenLoad | integer | N | 현재 적재량 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 404 | FOP_VISIT_NOT_FOUND | 없거나 본인 배정이 아닌 방문 | F-FOP-07 입력 |
| 409 | FOP_VISIT_NOT_WORKING | `작업 중`이 아닌 방문(첫 QR 전이거나 취소·건너뜀) | F-FOP-07 기본 흐름 4 |
| 409 | FOP_SCAN_PENDING | 이 방문에 `처리 중` 스캔이 남음. 스캔 확정 뒤 다시 | F-FOP-07 E3 |

```http
POST /driver/field-ops/visits/0193d4e7-1da0-7fa4-a501-f4c7b1632071/complete HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
```

```json
{
  "data": {
    "visitId": "0193d4e7-1da0-7fa4-a501-f4c7b1632071",
    "status": "DONE",
    "closedAt": "2026-12-19T14:35:00+09:00",
    "collectedQty": 1,
    "deployedQty": 4,
    "isRelocationCounted": true,
    "normalLoad": 1,
    "brokenLoad": 2
  }
}
```

<a id="api-fop-30" name="api-fop-30"></a>

### 2.30 API-FOP-30 고장·신고 회수 스캔

- POST `/driver/field-ops/scans/recover` · F-FOP-08 (같은 기능, 기본 흐름 1·2, A2) · S1 · D-FOP-06·08·19
- 싣는 스캔이다. 대여소에 거치된 회수 대상과 관리자가 수동 배정한 대여소 밖 자전거를 회수한다(`대기·미회수 → 운송 중`). 확정되면 고장 적재량이 1 늘고, 대여소 밖 수동 회수 방문은 그 자리에서 완료된다. 정상 재배치 실적에는 넣지 않는다. 중지 처리 중인 기사는 Gateway가 막는다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| body | scanType | string | Y | 스캔 구분 | RECOVER |
| body | visitId | string | Y | 회수 방문 번호 | 본인의 대여소 방문 또는 수동 회수 방문 |

나머지는 스캔 공통 요청 항목과 같다. 대여소 밖 수동 회수는 `stationId` 없이 보낸다. 응답은 스캔 공통 응답 항목이다.

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 409 | FOP_SESSION_NOT_ACTIVE | `업무 중` 세션이 없음 | S1 E2 |
| 403 | FOP_BIKE_OTHER_TENANT | 다른 지자체의 자전거 | F-FOP-08 E1 |
| 404 | FOP_VISIT_NOT_FOUND | 본인의 방문이 아니거나 대여소가 방문과 다름 | F-FOP-08 E1 |
| 404 | FOP_TASK_BIKE_NOT_FOUND | 이 방문의 회수 대상 자전거가 아님 | F-FOP-08 E1, A2 |
| 409 | FOP_VISIT_CANCELED | 첫 QR 전에 취소된 방문 | S1 E2, F-FOP-08 E1 |
| 409 | FOP_OTHER_VISIT_WORKING | 다른 대여소의 `작업 중` 방문이 완료되지 않음 | S1 E2, F-FOP-08 E1 |
| 409 | FOP_LOAD_LIMIT_EXCEEDED | 정상 + 고장 + 처리 중이 15대를 넘음 | S1 E2, F-FOP-08 E1 |
| 409 | FOP_BIKE_SCAN_PENDING | 같은 자전거의 다른 스캔이 `처리 중` | S1 E2(중복 위험) |
| 409 | FOP_SCAN_KEY_CONFLICT | 같은 `scanId`로 다른 내용을 보냄 | S1 E2(중복 위험) |
| 200 | (응답 값) status=FAILED | 회수할 수 없는 이용 상태(대여 중·임시잠금·정비 중) 등 rental의 미반영 실패 | F-FOP-08 E1, S1 E3 |
| 200 | (응답 값) status=PROCESSING | rental 응답 없음 | S1 E3 |

```http
POST /driver/field-ops/scans/recover HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
Content-Type: application/json

{"scanId":"0193d4e7-1da0-7fa4-a501-f4c7b1632136","scanType":"RECOVER","bikeNo":"001-000124","visitId":"0193d4e7-1da0-7fa4-a501-f4c7b1632071","stationId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001","scannedAt":"2026-12-19T14:29:00+09:00"}
```

```json
{
  "data": {
    "scanId": "0193d4e7-1da0-7fa4-a501-f4c7b1632136",
    "scanType": "RECOVER",
    "bikeNo": "001-000124",
    "status": "CONFIRMED",
    "failCode": null,
    "rentalStationStatus": null,
    "loadType": "BROKEN",
    "isInspection": false,
    "isReclassified": false,
    "visitId": "0193d4e7-1da0-7fa4-a501-f4c7b1632071",
    "visitStatus": "WORKING",
    "intakeId": null,
    "normalLoad": 4,
    "brokenLoad": 3,
    "extraCapacity": 8,
    "settledAt": "2026-12-19T14:29:01+09:00"
  }
}
```

<a id="api-fop-31" name="api-fop-31"></a>

### 2.31 API-FOP-31 소속 센터 하차(고장 입고)와 센터 직접 입고 스캔

- POST `/driver/field-ops/scans/center-intake` · F-FOP-08 (같은 기능, 기본 흐름 3~5, A3) · S1 · D-FOP-06·17·19·20
- CENTER_INTAKE는 본인 트럭의 고장 자전거를 소속 센터에 내린다(`운송 중 → 정비 중`, 고장 적재량 −1). DIRECT_INTAKE는 소속 센터의 미배치 점검 자전거를 바로 입고한다(`미배치 → 정비 중`, 적재량 변동 없음, 본인 적재 조건 없음).
- 스캔 기록과 함께 입고 번호를 먼저 발급·저장하고, rental에 스캔 고유값과 그 입고 번호를 보낸다. 다시 시도할 때도 같은 입고 번호를 쓴다. 확정되면 같은 트랜잭션에서 같은 입고 번호로 EV-FOP-02를 한 번 기록한다. 고장 적재가 0이 되면 센터 하차 방문을 완료로 바꾼다.
- 경로 이름은 `center-intake`다. 정상 자전거의 센터 하차(API-FOP-27의 CENTER_UNLOAD)와 구분하기 위해서다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| body | scanType | string | Y | 스캔 구분 | CENTER_INTAKE, DIRECT_INTAKE |
| body | centerId | string | Y | 소속 센터 번호 | 소속 지자체의 센터이고 기사의 소속 센터 |

나머지는 스캔 공통 요청 항목과 같다. 응답은 스캔 공통 응답 항목이고 `intakeId`가 채워진다.

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 409 | FOP_SESSION_NOT_ACTIVE | `업무 중` 세션이 없음 | S1 E2 |
| 403 | FOP_BIKE_OTHER_TENANT | 다른 지자체의 자전거 | F-FOP-08 E1 |
| 409 | FOP_CENTER_MISMATCH | 소속 지자체의 센터가 아니거나 기사의 소속 센터가 아님 | F-FOP-08 E2 |
| 409 | FOP_BIKE_NOT_CARRIED | CENTER_INTAKE인데 본인 트럭에 실린 고장 자전거가 아님 | F-FOP-08 E2 |
| 409 | FOP_OTHER_VISIT_WORKING | 대여소의 `작업 중` 방문이 완료되지 않음 | S1 E2, F-FOP-08 E1 |
| 409 | FOP_BIKE_SCAN_PENDING | 같은 자전거의 다른 스캔이나 입고가 `처리 중` | S1 E2(중복 위험) |
| 409 | FOP_SCAN_KEY_CONFLICT | 같은 `scanId`로 다른 내용을 보냄 | S1 E2(중복 위험) |
| 200 | (응답 값) status=FAILED | rental이 미반영 실패로 답함. 적재량 유지 | S1 E3 |
| 200 | (응답 값) status=PROCESSING | rental 응답 없음. 같은 `scanId`와 입고 번호로 다시 확인 | S1 E3, F-FOP-08 A3 |

```http
POST /driver/field-ops/scans/center-intake HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
Content-Type: application/json

{"scanId":"0193d4e7-1da0-7fa4-a501-f4c7b1632137","scanType":"CENTER_INTAKE","bikeNo":"001-000124","visitId":"0193d4e7-1da0-7fa4-a501-f4c7b1632076","centerId":"0193d4e7-1da0-7fa4-a501-f4c7b1632051","scannedAt":"2026-12-19T15:10:00+09:00"}
```

```json
{
  "data": {
    "scanId": "0193d4e7-1da0-7fa4-a501-f4c7b1632137",
    "scanType": "CENTER_INTAKE",
    "bikeNo": "001-000124",
    "status": "CONFIRMED",
    "failCode": null,
    "rentalStationStatus": null,
    "loadType": null,
    "isInspection": false,
    "isReclassified": false,
    "visitId": "0193d4e7-1da0-7fa4-a501-f4c7b1632076",
    "visitStatus": "WORKING",
    "intakeId": "0193d4e7-1da0-7fa4-a501-f4c7b1632112",
    "normalLoad": 4,
    "brokenLoad": 2,
    "extraCapacity": 9,
    "settledAt": "2026-12-19T15:10:01+09:00"
  }
}
```

<a id="api-fop-32" name="api-fop-32"></a>

### 2.32 API-FOP-32 자전거별 미발견 보고

- POST `/driver/field-ops/visits/{visitId}/bikes/{bikeNo}/not-found` · F-FOP-08 (같은 기능, A1) · D-FOP-06·18
- 배정된 대여소나 대여소 밖 현장에서 회수 대상 자전거를 찾지 못했을 때 자전거마다 보낸다. 미발견 기록을 `처리 중`으로 먼저 저장하고 Rent F-RNT-24 현장 작업 반영(회수 실패 신고, API-RNT-36)에 미발견 번호를 보고 번호 `failureReportId`로 보낸다. rental이 장기 미회수 표시 Y를 반영하면 `장기 미회수 반영 완료`로 바꾸고 같은 트랜잭션에서 관리자 참고 알림(EV-FOP-03)을 기록한다. 그 자전거를 방문의 회수 목록에서 빼고, 남은 작업이 없으면 방문을 닫은 뒤 재최적화를 요청한다.
- `Idempotency-Key`를 미발견 기록에 저장한다. 같은 기사의 같은 키는 미발견 번호를 새로 만들지 않고 저장된 결과를 답하며, `PROCESSING`이면 rental에 같은 번호로 한 번 다시 확인한다. 30초 자동 확인의 대상이 아니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | Idempotency-Key | string | Y | 요청 고유값 | 80자 이하 |
| path | visitId | string | Y | 방문 번호 | 본인의 방문 |
| path | bikeNo | string | Y | 대상 자전거 식별번호 | 그 방문의 회수 대상 |
| body | memo | string | Y | 미발견 메모 | 5~300자 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.notFoundId | string | N | 미발견 번호 |
| 200 | data.bikeNo | string | N | 자전거 식별번호 |
| 200 | data.status | string | N | REFLECTED 장기 미회수 반영 완료, PROCESSING 처리 중(같은 키로 다시 요청), FAILED rental이 미반영 실패로 답함 |
| 200 | data.failCode | string | Y | rental의 `rejectCode`(NOT_TASK_BIKE, STATE_MISMATCH, CONFLICT, BIKE_NOT_REGISTERED). 실패일 때만 |
| 200 | data.reportedAt | string | N | 보고 시각 |
| 200 | data.isVisitClosed | boolean | N | 남은 작업이 없어 방문을 닫았으면 true |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 409 | FOP_SESSION_NOT_ACTIVE | `업무 중` 세션이 없음 | F-FOP-08 사전 조건 |
| 404 | FOP_VISIT_NOT_FOUND | 없거나 본인 배정이 아닌 방문 | F-FOP-08 입력 |
| 404 | FOP_TASK_BIKE_NOT_FOUND | 그 방문의 회수 대상 자전거가 아님 | F-FOP-08 입력 |
| 409 | FOP_BIKE_ALREADY_RECOVERED | 이미 회수 스캔을 마친 자전거 | F-FOP-08 E3 |
| 409 | FOP_BIKE_SCAN_PENDING | 그 자전거의 `처리 중` 스캔이 남음 | F-FOP-08 E3 |
| 409 | FOP_IDEMPOTENCY_CONFLICT | 같은 키로 다른 내용을 보냄 | 공통 규격 3장 |
| 200 | (응답 값) status=FAILED | rental이 미반영 실패로 답함. 다시 시도 안내 | F-FOP-08 E4 |
| 200 | (응답 값) status=PROCESSING | rental 응답 없음. 한 번 다시 확인한 뒤에도 모르면 미확정으로 둠 | F-FOP-08 E4 |

```http
POST /driver/field-ops/visits/0193d4e7-1da0-7fa4-a501-f4c7b1632072/bikes/001-000124/not-found HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
Idempotency-Key: nf-0193d4e7-1da0-7fa4-a501-f4c7b1632099
Content-Type: application/json

{"memo":"거치대와 주변을 확인했으나 없음"}
```

```json
{
  "data": {
    "notFoundId": "0193d4e7-1da0-7fa4-a501-f4c7b1632091",
    "bikeNo": "001-000124",
    "status": "REFLECTED",
    "failCode": null,
    "reportedAt": "2026-12-19T11:20:00+09:00",
    "isVisitClosed": true
  }
}
```

<a id="api-fop-33" name="api-fop-33"></a>

### 2.33 API-FOP-33 종료 후 잔여 자전거 목록

- GET `/central/field-ops/handovers` · F-FOP-10 배송기사 중지 잠금 및 지자체 운영 종료 정리(흐름 2·4) · D-FOP-09
- 운영 종료 적용 확정 때 기사 트럭에 남아 있던 자전거다. 대상 지자체는 `X-Tenant-ID`다. 중앙 MASTER만 조회한다. 중앙 MASTER의 요청을 이 지역 field-ops로 보내는 Gateway 경로는 [RT-GWY-47](../gateway/Gateway_API명세서.md#rt-gwy-47)이다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| query | status | string | N | 인계 상태로 거름 | WAITING, PROCESSING, DONE |
| query | cursor, size | — | N | 페이지 | 1.2 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data[].closureAppliedNo | integer | N | 실제 종료 확정 번호 |
| 200 | data[].bikeNo | string | N | 자전거 식별번호 |
| 200 | data[].driverId, data[].driverName | string | N | 싣고 있던 기사 |
| 200 | data[].loadType | string | N | NORMAL 정상, BROKEN 고장 |
| 200 | data[].status | string | N | WAITING 인계 확인 전, PROCESSING 확인했고 rental 반영 중, DONE 반영 완료 |
| 200 | data[].action | string | Y | UNLOAD 센터 하차(미배치), INTAKE 정비센터 입고(정비 중) |
| 200 | data[].centerId | string | Y | 인계받은 센터 |
| 200 | data[].evidenceMemo | string | Y | 인계 증빙 |
| 200 | data[].confirmedBy | string | Y | 확인한 중앙 MASTER |
| 200 | data[].confirmedAt | string | Y | 확인 시각 |
| 200 | data[].intakeId | string | Y | 고장 입고일 때의 입고 번호 |
| 200 | data[].lastRejectCode | string | Y | rental이 마지막으로 답한 거절 사유 |
| 200 | data[].doneAt | string | Y | 반영 완료 시각 |
| 200 | page | object | N | 목록 조회 정보 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 403 | FOP_ACCESS_DENIED | 중앙 MASTER가 아님 | R-FOP-01 |
| 409 | FOP_CLOSURE_NOT_APPLIED | 이 지자체의 운영 종료가 적용 확정되지 않음(예정만 있는 경우 포함) | F-FOP-10 E3 |

```http
GET /central/field-ops/handovers?status=WAITING HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
```

```json
{
  "data": [
    {
      "closureAppliedNo": 42,
      "bikeNo": "001-000128",
      "driverId": "0193d4e7-1da0-7fa4-a501-f4c7b1632061",
      "driverName": "김기사",
      "loadType": "NORMAL",
      "status": "WAITING",
      "action": null,
      "centerId": null,
      "evidenceMemo": null,
      "confirmedBy": null,
      "confirmedAt": null,
      "intakeId": null,
      "lastRejectCode": null,
      "doneAt": null
    }
  ],
  "page": { "nextCursor": null, "size": 20 }
}
```

<a id="api-fop-34" name="api-fop-34"></a>

### 2.34 API-FOP-34 종료 후 인계 확인

- POST `/central/field-ops/handovers` · F-FOP-10 (같은 기능, 제공 범위 '종료 후 인계 확인', 흐름 2~4) · D-FOP-09·17·20
- 중앙 MASTER가 남은 자전거 한 대의 센터 인계 증빙을 확인한다. field-ops는 확인자와 시각을 기록한 뒤 Rent F-RNT-24 현장 작업 반영으로 정상 자전거는 센터 하차, 고장 자전거는 먼저 발급한 입고 번호로 정비센터 입고를 요청한다. 정상 자전거의 하차가 점검으로 거절되면 고장 입고로 바꾼다. 입고가 확정되면 같은 입고 번호로 EV-FOP-02를 한 번 기록한다. 증빙과 rental 반영이 모두 확인된 자전거만 적재 목록에서 뺀다.
- 멱등 기준은 종료 확정 번호와 자전거 식별번호다. `DONE`인 건은 저장된 결과를 답한다. `PROCESSING`(응답 유실)인 건은 같은 작업 번호·입고 번호로 다시 확인한다. `WAITING`이고 rental이 최종 거절한 건은 원인을 바로잡은 뒤 다시 보내면 새 작업 번호·입고 번호로 요청한다(E5, D-FOP-36).

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| body | closureAppliedNo | integer | Y | 실제 종료 확정 번호 | 사본의 종료 확정 번호와 같아야 함 |
| body | bikeNo | string | Y | 자전거 식별번호 | 잔여 목록에 있는 자전거 |
| body | centerId | string | Y | 인계받은 센터 | 이 지자체의 센터(사용 중지 센터도 받음) |
| body | evidenceMemo | string | Y | 인계 증빙 | 1~300자 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.closureAppliedNo | integer | N | 실제 종료 확정 번호 |
| 200 | data.bikeNo | string | N | 자전거 식별번호 |
| 200 | data.status | string | N | DONE 반영 완료, PROCESSING rental 결과 미확정(잔여로 유지), WAITING rental이 거절해 다시 확인해야 함 |
| 200 | data.action | string | Y | UNLOAD, INTAKE |
| 200 | data.intakeId | string | Y | 고장 입고일 때의 입고 번호 |
| 200 | data.lastRejectCode | string | Y | rental이 답한 거절 사유 |
| 200 | data.confirmedAt | string | N | 확인 시각 |
| 200 | data.doneAt | string | Y | 반영 완료 시각 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 403 | FOP_ACCESS_DENIED | 중앙 MASTER가 아님 | R-FOP-01 |
| 409 | FOP_CLOSURE_NOT_APPLIED | 운영 종료가 적용 확정되지 않았거나 종료 확정 번호가 사본과 다름 | F-FOP-10 E3, 제공 범위 기준 |
| 404 | FOP_HANDOVER_NOT_FOUND | 그 종료 확정 번호의 잔여 목록에 없는 자전거 | F-FOP-10 제공 범위 기준 |
| 404 | FOP_CENTER_NOT_FOUND | 이 지자체의 센터가 아님 | F-FOP-10 제공 범위 기준 |
| 400 | FOP_EVIDENCE_REQUIRED | 인계 증빙이 비어 있음 | F-FOP-10 E5 |
| 200 | (응답 값) status=PROCESSING·WAITING | 상태 불일치나 응답 유실. 잔여로 유지 | F-FOP-10 E5 |

```http
POST /central/field-ops/handovers HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
Content-Type: application/json

{"closureAppliedNo":42,"bikeNo":"001-000128","centerId":"0193d4e7-1da0-7fa4-a501-f4c7b1632051","evidenceMemo":"12/20 센터 인수 확인서와 사진"}
```

```json
{
  "data": {
    "closureAppliedNo": 42,
    "bikeNo": "001-000128",
    "status": "DONE",
    "action": "UNLOAD",
    "intakeId": null,
    "lastRejectCode": null,
    "confirmedAt": "2026-12-20T10:00:00+09:00",
    "doneAt": "2026-12-20T10:00:02+09:00"
  }
}
```

## 3. 내부 API

- 부르는 서비스는 `X-Internal-Service`, `X-Internal-Token`, `X-Request-ID`, 대상 지자체 `X-Tenant-ID`를 넣는다(공통 규격 2.2). 아래 요청 표에는 다시 적지 않는다. 인증에 실패하면 401 `FOP_INTERNAL_AUTH_REQUIRED`, `X-Tenant-ID`가 이 배포의 지자체가 아니면 403 `FOP_TENANT_MISMATCH`다.
- 지자체 번호는 경로에 두지 않는다. 지역 서비스라 받는 쪽이 이미 한 지자체이므로 다른 지역 서비스의 내부 API처럼 `X-Tenant-ID`로 받는다.
- 제한 시간은 3초다. field-ops는 이 요청을 처리하면서 다른 서비스를 부르지 않는다(한 단계).

<a id="api-fop-35" name="api-fop-35"></a>

### 3.1 API-FOP-35 배송기사 중지 전 잠금 확인

- POST `/internal/field-ops/drivers/{driverId}/stop-locks` · F-FOP-10 배송기사 중지 잠금 및 지자체 운영 종료 정리(제공 범위 '배송기사 중지 전 잠금 확인') · D-FOP-07
- 호출 서비스 · account(F-ACC-17 배송기사 계정 사용 중지, F-ACC-25의 재확인)
- 활성 업무 세션이 없고 정상 + 고장 + 처리 중 적재가 0대일 때만 `driver` 행의 조건을 건 갱신으로 잠금을 `중지 처리 중`으로 바꾸고 중지 요청 번호를 저장한다. 요청을 처리하는 동안 account를 다시 부르지 않는다.
- 멱등 키는 중지 요청 번호다. `Idempotency-Key` 헤더에도 같은 값을 넣는다. 같은 번호가 다시 오면 저장된 결과(허용, 최종 거절, 재개로 풀림)만 답하고 재개한 잠금을 다시 만들지 않는다. 거절은 새 잠금을 남기지 않는다. 잠금 해제 API는 없다. 재개는 EV-ACC-05로만 반영한다.
- 무응답 처리 · account가 같은 중지 요청 번호로 다시 확인한다(Account F-ACC-25, 5초 → 1분 → 5분 → 15분 간격으로 요청당 10회). 결과를 모르는 동안 account는 중지를 확정하지 않는다.
- account가 읽는 방법([Account API 명세서 3.11](../account/Account_API명세서.md)) · `LOCKED`면 중지를 확정하고, `REJECTED`면 계정을 사용으로 되돌리고 `rejectCode`로 사유를 안내한다. `RELEASED`는 이미 재개로 풀린 요청이라 결과를 바꾸지 않는다. 404 `FOP_DRIVER_NOT_FOUND`와 409 `FOP_STOP_REQUEST_CONFLICT`는 미확정으로 두고 account가 수동 확인 대상으로 남긴다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | Idempotency-Key | string | Y | 중지 요청 번호와 같은 값 | 본문의 `stopRequestId`와 같아야 함 |
| path | driverId | string | Y | 배송기사 번호 | 사본의 기사 |
| body | stopRequestId | string | Y | 중지 요청 번호 | account가 발급. 36자 |
| body | requestType | string | Y | 요청 구분 | LOCK_CHECK(잠금 확인) |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.stopRequestId | string | N | 중지 요청 번호 |
| 200 | data.driverId | string | N | 배송기사 번호 |
| 200 | data.result | string | N | LOCKED 잠금 허용, REJECTED 잠금 거절(E1), RELEASED 허용했다가 재개로 풀림 |
| 200 | data.rejectCode | string | Y | 거절 사유. `ON_DUTY` 업무 중 세션 있음, `LOADED` 실린 자전거 있음, `OTHER_LOCK` 다른 중지 요청 번호로 잠금 중. `result`가 REJECTED일 때만 값이 있다. 여러 조건에 걸리면 `ON_DUTY`, `LOADED`, `OTHER_LOCK` 순서로 앞의 하나만 답한다. 저장한 세션·적재 대수로 정하므로 같은 번호의 재요청에도 같은 값이다 |
| 200 | data.activeSessionCount | integer | N | 판정할 때의 활성 세션 수(0 또는 1) |
| 200 | data.loadCount | integer | N | 판정할 때의 적재 대수(정상 + 고장 + 처리 중) |
| 200 | data.decidedAt | string | N | 판정 시각 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 404 | FOP_DRIVER_NOT_FOUND | 사본에 없는 기사 | F-FOP-10 제공 범위 기준 |
| 409 | FOP_STOP_REQUEST_CONFLICT | 같은 중지 요청 번호가 다른 기사로 저장돼 있음 | F-FOP-10 제공 범위 기준(동일 번호·내용) |
| 200 | (응답 값) result=REJECTED | 활성 세션이나 적재 자전거가 있거나 다른 번호로 잠금 중. `rejectCode`와 세션·적재 대수를 함께 답함 | F-FOP-10 E1 |

```http
POST /internal/field-ops/drivers/0193d4e7-1da0-7fa4-a501-f4c7b1632061/stop-locks HTTP/1.1
X-Internal-Service: account
X-Internal-Token: <internal-token>
X-Tenant-ID: 001
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632901
Idempotency-Key: 0193d4e7-1da0-7fa4-a501-f4c7b1632151
Content-Type: application/json

{"stopRequestId":"0193d4e7-1da0-7fa4-a501-f4c7b1632151","requestType":"LOCK_CHECK"}
```

```json
{
  "data": {
    "stopRequestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632151",
    "driverId": "0193d4e7-1da0-7fa4-a501-f4c7b1632061",
    "result": "REJECTED",
    "rejectCode": "ON_DUTY",
    "activeSessionCount": 1,
    "loadCount": 5,
    "decidedAt": "2026-12-19T15:00:00+09:00"
  }
}
```

<a id="api-fop-36" name="api-fop-36"></a>

### 3.2 API-FOP-36 종료 반영 여부와 잔여 현장 작업 수

- GET `/internal/field-ops/closure-status` · F-FOP-10 (같은 기능, 제공 범위 '지자체 정리 확인용 종료 반영 여부 · 잔여 현장 작업 수 조회') · D-FOP-09
- 호출 서비스 · tenant(F-TNT-12 정리 확인)
- 사본의 현재 적용 번호가 받은 번호 이상이고 현재 상태가 운영 종료일 때만 `isEndReflected`가 true다. 종료 예정만 받았거나 최신 변경 번호만 큰 것으로는 false다. 정리 조건은 반영 완료이고 잔여 합계가 0건일 때만 충족한다.
- 받은 번호가 사본의 현재 적용 번호보다 크면(E4) false로 답하고, 응답과 따로 Tenant F-TNT-14 지자체 최신 상태 확인([API-TNT-29](../tenant/Tenant_API명세서.md#api-tnt-29))을 한 번 불러 사본을 채운 뒤 운영 종료 반영(1.1)을 실행한다.
- 무응답 처리 · tenant는 정리 조건이 충족되지 않은 것으로 보고 다음 날 다시 확인한다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| query | endAppliedNo | integer | Y | 실제 종료 확정 번호(운영 종료를 적용 확정한 상태 변경 번호). 지역 rental의 API-RNT-43, report의 API-RPT-15와 같은 이름. API-FOP-33·34의 `closureAppliedNo`와 같은 값 | 1 이상 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.tenantId | string | N | 지자체 번호 |
| 200 | data.appliedNo | integer | N | 사본의 현재 적용 번호 |
| 200 | data.isEndReflected | boolean | N | 운영 종료 반영 완료 여부 |
| 200 | data.remainingTotal | integer | N | 잔여 현장 작업 수 합계. 아래 네 값의 합 |
| 200 | data.activeSessionCount | integer | N | `업무 중` 세션 수 |
| 200 | data.openVisitCount | integer | N | `작업 중`·`예정 작업` 방문 수. 종료를 반영하면 `예정 작업`은 취소되고, 미확정 스캔이 남아 아직 닫지 못한 방문만 센다(D-FOP-29·35) |
| 200 | data.pendingScanCount | integer | N | `처리 중` 스캔 수 |
| 200 | data.pendingHandoverBikeCount | integer | N | 인계 미확인 또는 하차·입고 미반영 자전거 대수(자전거별 한 번) |
| 200 | data.isCleanupReady | boolean | N | 반영 완료이고 잔여 합계가 0이면 true |
| 200 | data.cleanupDoneAt | string | Y | 정리 조건을 처음 충족한 시각. 대조 마감(API-FOP-37)의 기준 |
| 200 | data.checkedAt | string | N | 센 시각 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 403 | FOP_TENANT_MISMATCH | 이 배포의 지자체가 아님 | F-FOP-10 제공 범위 기준 |
| 200 | (응답 값) isEndReflected=false | 종료 적용 확정 이벤트를 놓침 | F-FOP-10 E4 |

```http
GET /internal/field-ops/closure-status?endAppliedNo=42 HTTP/1.1
X-Internal-Service: tenant
X-Internal-Token: <internal-token>
X-Tenant-ID: 001
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632902
```

```json
{
  "data": {
    "tenantId": "001",
    "appliedNo": 42,
    "isEndReflected": true,
    "remainingTotal": 1,
    "activeSessionCount": 0,
    "openVisitCount": 0,
    "pendingScanCount": 0,
    "pendingHandoverBikeCount": 1,
    "isCleanupReady": false,
    "cleanupDoneAt": null,
    "checkedAt": "2026-12-20T09:00:00+09:00"
  }
}
```

<a id="api-fop-37" name="api-fop-37"></a>

### 3.3 API-FOP-37 일자별 재배치 실적

- GET `/internal/field-ops/daily-relocation-summary` · F-FOP-12 통계 일 1회 실제 재배치 기록 · 운영 기준 이력 대조용 조회 · D-FOP-05·15
- 호출 서비스 · statistics(F-STT-04 일 1회 실제 기록 대조 · 보정)
- 기준은 EV-FOP-01과 같다. 확정된 정상 회수·배치 스캔이 있는 대여소 방문 완료만 센다. 고장·신고 회수, 센터 상차 없는 미배치 최초 거치, 센터 상·하차, 취소·건너뜀·확정 스캔 0건 방문은 뺀다. 날짜는 완료 시각의 KST 날짜다. 실적이 없는 날짜도 0으로 준다.
- 운영 종료한 지자체의 정리 조건이 충족되면 그 시각이 든 날짜부터 `isReconcileClosed`가 true이고 `reconcileClosedOn`에 마감 날짜를 담는다(D-FOP-15).
- 무응답 처리 · statistics가 그 지자체·일자만 건너뛰고 다음 날 다시 대조한다. 무응답으로 뺀 것은 대조 완료가 아니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| query | from | string | Y | 조회 시작일(KST) | YYYY-MM-DD |
| query | to | string | Y | 조회 종료일(KST) | from ≤ to |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.tenantId | string | N | 지자체 번호 |
| 200 | data.days[].date | string | N | 날짜 |
| 200 | data.days[].relocationCount | integer | N | 완료 재배치 건수 |
| 200 | data.days[].movedBikeCount | integer | N | 실제 이동 대수. 대여소 정상 배치 확정 대수 |
| 200 | data.isReconcileClosed | boolean | N | `대조 마감` 표시 |
| 200 | data.reconcileClosedOn | string | Y | 마감 날짜. 마감 전이면 null |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | FOP_PERIOD_INVALID | 시작일이 종료일보다 늦음 | F-FOP-12 E1 |
| 403 | FOP_TENANT_MISMATCH | 이 배포의 지자체가 아님 | F-FOP-12 E1 |

```http
GET /internal/field-ops/daily-relocation-summary?from=2026-12-18&to=2026-12-18 HTTP/1.1
X-Internal-Service: statistics
X-Internal-Token: <internal-token>
X-Tenant-ID: 001
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632903
```

```json
{
  "data": {
    "tenantId": "001",
    "days": [
      { "date": "2026-12-18", "relocationCount": 27, "movedBikeCount": 118 }
    ],
    "isReconcileClosed": false,
    "reconcileClosedOn": null
  }
}
```

<a id="api-fop-38" name="api-fop-38"></a>

### 3.4 API-FOP-38 완료 방문 목록

- GET `/internal/field-ops/completed-visits` · F-FOP-12 (같은 기능, 차이 시 완료 방문 목록) · D-FOP-05
- 호출 서비스 · statistics(F-STT-04 일 1회 실제 기록 대조 · 보정). 일자별 실적이 자기 집계와 다른 날짜만 끝까지 읽어 다시 구성한다.
- API-FOP-37과 같은 기준의 방문을 완료 시각순으로 준다.
- 무응답 처리 · 그 날짜의 보정을 하지 않고 다음 날 처음부터 다시 읽는다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| query | date | string | Y | 대상 날짜(KST) | YYYY-MM-DD |
| query | cursor | string | N | 다음 위치 | 직전 `page.nextCursor` |
| query | size | integer | N | 페이지 크기 | 1~500, 기본 500(안) |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data[].visitId | string | N | 방문 번호 |
| 200 | data[].completedAt | string | N | 완료 시각 |
| 200 | data[].deployedQty | integer | N | 정상 배치 확정 대수 |
| 200 | page.nextCursor | string | Y | 다음 위치. 끝이면 null |
| 200 | page.size | integer | N | 페이지 크기 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 403 | FOP_TENANT_MISMATCH | 이 배포의 지자체가 아님 | F-FOP-12 E1 |

```http
GET /internal/field-ops/completed-visits?date=2026-12-18 HTTP/1.1
X-Internal-Service: statistics
X-Internal-Token: <internal-token>
X-Tenant-ID: 001
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632904
```

```json
{
  "data": [
    { "visitId": "0193d4e7-1da0-7fa4-a501-f4c7b1632075", "completedAt": "2026-12-18T11:42:00+09:00", "deployedQty": 4 }
  ],
  "page": { "nextCursor": null, "size": 500 }
}
```

<a id="api-fop-39" name="api-fop-39"></a>

### 3.5 API-FOP-39 운영 기준 이력

- GET `/internal/field-ops/relocation-baselines` · F-FOP-12 (같은 기능, 제공 범위 '일 1회 재배치 운영 기준 이력 대조') · D-FOP-05
- 호출 서비스 · statistics(F-STT-04 일 1회 실제 기록 대조 · 보정). 놓친 EV-FOP-04를 채운다.
- 모든 기준 버전을 버전순으로 한 번에 준다. 항목과 타입은 EV-FOP-04의 payload와 같다.
- 무응답 처리 · statistics가 기존 기준 이력을 두고 다음 날 다시 대조한다.

요청 항목은 없다.

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data[].baselineVersion | integer | N | 기준 버전 |
| 200 | data[].effectiveDate | string | N | 적용 시작일 |
| 200 | data[].monthlyAvgCount | number | N | 도입 전 월평균 재배치 건수 |
| 200 | data[].contractFte | number | N | 재배치 계약 인력(FTE) |
| 200 | data[].monthlyLaborCost | string | N | 지자체 전체 월 인건비 총액(원) |
| 200 | page.nextCursor | string | Y | 한 번에 주므로 항상 null |
| 200 | page.size | integer | N | 이번에 준 건수 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 403 | FOP_TENANT_MISMATCH | 이 배포의 지자체가 아님 | F-FOP-12 E1 |

```http
GET /internal/field-ops/relocation-baselines HTTP/1.1
X-Internal-Service: statistics
X-Internal-Token: <internal-token>
X-Tenant-ID: 001
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632905
```

```json
{
  "data": [
    { "baselineVersion": 2, "effectiveDate": "2026-12-01", "monthlyAvgCount": 1250.5, "contractFte": 12.5, "monthlyLaborCost": "45000000" }
  ],
  "page": { "nextCursor": null, "size": 1 }
}
```

<a id="api-fop-40" name="api-fop-40"></a>

### 3.6 API-FOP-40 운행 현황

- GET `/internal/field-ops/operation-status` · F-FOP-13 운행 현황 제공 · D-FOP-13, D-FOP-26, D-FOP-27
- 호출 서비스 · prediction(F-PRD-05 예측 갱신 2단계, 10분(안)마다 한 번)
- 저장해 둔 직전 확정 계획의 상태만 답한다. 이 조회로 배차나 재계산을 일으키지 않는다. 개별 작업 번호, 완료·취소 이력, 기사 GPS 원본, 점검·신고 회수 목록은 주지 않는다. 운영 중인 담당 대여소는 작업이 없어도 잔량 0으로 모두 넣는다. 업무를 종료한 차량은 뺀다.
- 그 센터에 확정된 계획이 없으면(E2) 대여소별 잔량은 0, `nextEtaAt`은 null로 답한다. 오류가 아니다. 차량 수, 적재량, 남은 적재 공간은 계획과 관계없이 `업무 중` 세션과 적재량의 실제 값이다. 업무 중 기사가 0명이면 이 값도 0이고, prediction은 `workingTruckCount`가 0인 것을 '운행 중인 차량 0대'로 AI에 보낸다.
- 대여소 밖 미회수 수동 배정(API-FOP-12)으로 바뀐 트럭은 `manualRecoveryTruckCount`와 `freeCapacity`에 반영한다. 수동 회수 방문의 위치와 자전거 목록은 주지 않는다(D-FOP-26).
- 무응답 처리 · prediction이 그 회차의 운행 현황을 '현황 없음'으로 두고 AI 요청을 진행한다. AI는 그 센터의 마일리지 정책과 트럭 정책을 보류하고, field-ops는 EV-PRD-03이 오지 않아 수신 마감에서 기존 규칙으로 판단한다(F-FOP-09 E4, Prediction D-PRD-21).

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| query | centerId | string | N | 센터 번호. 비우면 이 지자체의 모든 센터 | UUIDv7 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.tenantId | string | N | 지자체 번호 |
| 200 | data.centers[].centerId | string | N | 센터 번호 |
| 200 | data.centers[].statusAt | string | N | 현황 시각 |
| 200 | data.centers[].planVersion | integer | N | 계획 버전 |
| 200 | data.centers[].workingTruckCount | integer | N | 업무 중 차량 수 |
| 200 | data.centers[].manualRecoveryTruckCount | integer | N | 업무 중 차량 가운데 대여소 밖 수동 회수 방문이 끝나지 않은 차량 수. 0 이상 `workingTruckCount` 이하. 항목 이름은 (안) |
| 200 | data.centers[].normalLoad | integer | N | 정상 적재량 합계 |
| 200 | data.centers[].brokenLoad | integer | N | 고장 적재량 합계 |
| 200 | data.centers[].freeCapacity | integer | N | 남은 적재 공간 합계. 업무 중 차량 수 × 15 − 정상 − 고장 − 수동 회수로 실을 예정인 대수 |
| 200 | data.centers[].stations[].stationId | string | N | 담당 대여소 번호 |
| 200 | data.centers[].stations[].remainingDeployQty | integer | N | 미완료 배치 잔량. 기사에게 배정됐고 아직 내리지 않은 정상 자전거 수 |
| 200 | data.centers[].stations[].remainingCollectQty | integer | N | 미완료 수거 잔량. 기사에게 배정됐고 아직 싣지 않은 정상 자전거 수 |
| 200 | data.centers[].stations[].isWorking | boolean | N | 작업 중 여부 |
| 200 | data.centers[].stations[].isArrivalProtected | boolean | N | 도착 임박 보호 여부 |
| 200 | data.centers[].stations[].nextEtaAt | string | Y | 다음 도착 예정 시각. 노선 순서대로 직선 거리 × 1.3 ÷ 트럭 이동 속도에 진행 중인 작업의 잔여 시간과 앞 방문지의 상하차 시간을 더한 값(D-FOP-27). 예정이 없거나 계산할 수 없으면 null |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 404 | FOP_CENTER_NOT_FOUND | 이 지자체의 센터가 아님 | F-FOP-13 E1 |
| 403 | FOP_TENANT_MISMATCH | 이 배포의 지자체가 아님 | F-FOP-13 E1 |
| 200 | (응답 값) 잔량 0, `nextEtaAt` null | 확정된 계획이 없음. 차량 수·적재량은 실제 값 | F-FOP-13 E2 |

```http
GET /internal/field-ops/operation-status HTTP/1.1
X-Internal-Service: prediction
X-Internal-Token: <internal-token>
X-Tenant-ID: 001
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632906
```

```json
{
  "data": {
    "tenantId": "001",
    "centers": [
      {
        "centerId": "0193d4e7-1da0-7fa4-a501-f4c7b1632051",
        "statusAt": "2026-12-19T14:18:00+09:00",
        "planVersion": 318,
        "workingTruckCount": 3,
        "manualRecoveryTruckCount": 1,
        "normalLoad": 11,
        "brokenLoad": 4,
        "freeCapacity": 29,
        "stations": [
          {
            "stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
            "remainingDeployQty": 4,
            "remainingCollectQty": 0,
            "isWorking": false,
            "isArrivalProtected": false,
            "nextEtaAt": "2026-12-19T14:25:00+09:00"
          }
        ]
      }
    ]
  }
}
```

### 3.7 호출하는 상대 API

요청·응답 항목은 상대 문서가 정한다. field-ops가 부르는 곳은 같은 지역의 서비스와 중앙뿐이다. 판정 중에 새로 부르는 동기 호출은 없고, 모두 기능명세서 0.6에 있는 호출이다.

| 제공 서비스 | 기능 번호와 이름 | 상대 문서 링크 | 쓰는 목적 | 무응답 처리 |
|---|---|---|---|---|
| 지역 rental | [API-RNT-39](../rental/Rent_API명세서.md#api-rnt-39) F-RNT-31 현장 현황 조회 | [Rent API 명세서](../rental/Rent_API명세서.md) | F-FOP-09의 10분 판단에서 대여소별 대여 가능 자전거 수(`stations`), 대여소 회수 대상(`stationTargets`), 대여소 밖 회수 대상(`outsideTargets`)을 한 번에 받아 현장 현황 사본에 저장한다 | 503과 무응답 모두 이번 회차를 건너뛰고 기존 유효 계획을 유지한다(F-FOP-09 E3) |
| 지역 rental | [API-RNT-34](../rental/Rent_API명세서.md#api-rnt-34) F-RNT-24 현장 작업 반영(수거·회수·거치·센터 상차·센터 하차) | 같음 | API-FOP-26·27·30의 스캔 확정, API-FOP-13의 앞 단계 회수, API-FOP-34의 정상 하차. 멱등 키는 `scanId` | `처리 중`으로 두고 같은 `scanId`로 바로 한 번 다시 보낸다. 계속 모르면 F-FOP-11의 30초 자동 확인. rental은 같은 스캔에 처음 결과를 답한다 |
| 지역 rental | [API-RNT-35](../rental/Rent_API명세서.md#api-rnt-35) F-RNT-24 현장 작업 반영(정비센터 입고) | 같음 | API-FOP-31·13·34의 입고. 먼저 발급한 입고 번호가 멱등 키 | 같은 `intakeId`로 다시 보낸다. `APPLIED`를 받기 전에는 EV-FOP-02를 기록하지 않는다 |
| 지역 rental | [API-RNT-36](../rental/Rent_API명세서.md#api-rnt-36) F-RNT-24 현장 작업 반영(회수 실패 신고) | 같음 | API-FOP-32의 미발견 보고. 미발견 번호가 멱등 키(Rent D-RNT-154) | 같은 `failureReportId`로 바로 한 번 다시 보낸다. 계속 모르면 `PROCESSING`으로 답한다 |
| 지역 rental | [API-RNT-37](../rental/Rent_API명세서.md#api-rnt-37) F-RNT-24 현장 작업 반영(작업 중 고장 발견) | 같음 | API-FOP-28. 멱등 키는 `scanId` | 같은 `scanId`로 한 번 다시 보내고 30초 자동 확인으로 넘긴다 |
| 지역 report | [API-RPT-13](../report/Report_API명세서.md) F-RPT-06 회수 대상 신고 상태 조회(회수 필요 신고 목록) | [Report API 명세서](../report/Report_API명세서.md) | F-FOP-09의 10분 판단에서 `reportId`, `bikeNo`, `contentSummary`를 500건씩 끝까지 읽어 현장 현황과 자전거 식별번호로 결합한다. `contentSummary`를 신고 내용 요약으로 저장한다 | 기존 유효 계획을 유지하고 다음 10분 판단에서 다시. 일부만 받았으면 쓰지 않는다 |
| 지역 report | [API-RPT-14](../report/Report_API명세서.md) F-RPT-06 회수 대상 신고 상태 조회(회수 배정 전 단건 검증) | 같음 | API-FOP-11·12에서 연결 신고가 회수 배정 대상인지 확인한다. 200의 `isEligible`과 `bikeNo`를 본다 | 배정을 거절한다(`FOP_REPORT_UNAVAILABLE`) |
| 지역 prediction | [API-PRD-07](../prediction/Prediction_API명세서.md#api-prd-07) F-PRD-06 계획 최신 상태 제공 | [Prediction API 명세서](../prediction/Prediction_API명세서.md) | F-FOP-09의 10분 판단에서 재고 기준이 없거나 끝났을 때만 그 센터를 한 번 묻는다. `planStatus`가 VALID이고 `lastPolicySeq`가 저장한 순번보다 클 때만 재고 기준과 목표를 반영한다. 응답에 `recommendedQty`와 `initialTargetUntil`이 없으므로 권장 수량 없이 저장하고(`recommended_qty`·`initial_target_until` NULL) 수량은 판단표로 정한다. 목표의 유효 구간은 `targetValidUntil`을 쓴다(D-FOP-31). NO_PLAN이면 보류한다 | 다시 시도하지 않고 예측 미수신으로 표시해 새 일반 작업 계산을 보류한다(F-FOP-09 E5) |
| 지역 station | [API-STN-15 대여소 번호·버전 목록](../station/Station_API명세서.md#api-stn-15) | [Station API 명세서](../station/Station_API명세서.md) | F-FOP-11의 하루 한 번 대조. 폐쇄 지점까지 5,000건씩 읽는다 | 기존 사본을 두고 실패한 구간부터 다시(F-FOP-11 E3) |
| 지역 station | [API-STN-16 대여소 사본 상세 일괄 조회](../station/Station_API명세서.md#api-stn-16) | 같음 | 없거나 원본 버전이 더 큰 대여소만 최대 500건씩 받는다 | 같음 |
| 지역 station | [API-STN-18 관할 행정구역 기준표 조회](../station/Station_API명세서.md#api-stn-18) | 같음 | API-FOP-03·04의 행정구역 목록과 코드 검증(D-FOP-21) | 권역을 저장하지 않고 다시 시도하게 안내한다(`FOP_AREA_UNAVAILABLE`) |
| 지역 bike | [API-BIK-18 정비센터 번호·버전 전체 목록](../bike/Bike_API명세서.md#api-bik-18) | [Bike API 명세서](../bike/Bike_API명세서.md) | F-FOP-11의 하루 한 번 대조(D-FOP-17) | 기존 사본을 두고 다음 대조에서 다시 |
| 지역 bike | [API-BIK-19 지정한 정비센터 사본 대조](../bike/Bike_API명세서.md#api-bik-19) | 같음 | 없거나 원본 버전이 더 큰 센터의 상세 | 같음 |
| 중앙 account | [API-ACC-59](../account/Account_API명세서.md#api-acc-59) F-ACC-28 배송기사 사본 대조용 조회(번호·버전 목록) GET `/internal/account/driver-versions` | [Account API 명세서](../account/Account_API명세서.md) | F-FOP-11의 하루 한 번 대조. `X-Tenant-ID`의 지자체에 속한 기사의 `driverId`·`accountVersion`을 `size` 1,000(안)씩 `page.nextCursor`가 null일 때까지 읽어 사본과 비교한다. 사용 중지된 기사도 온다. 멱등 키 없음 | 사본을 두고 다음 대조에서 다시(F-ACC-28 E3). 403 `ACC_CALLER_NOT_ALLOWED`도 같다 |
| 중앙 account | [API-ACC-60](../account/Account_API명세서.md#api-acc-60) F-ACC-28 배송기사 사본 대조용 조회(단건) GET `/internal/account/drivers/{driverId}` | 같음 | 사본에 없거나 목록의 `accountVersion`이 사본보다 큰 기사만 한 명씩 받아 EV-ACC-05와 같게 반영한다(아래 표). 중지 요청을 처리하는 동안(API-FOP-35)에는 부르지 않는다 | 같음. 404 `ACC_DRIVER_NOT_FOUND`는 그 기사만 건너뛰고 사본을 바꾸지 않는다 |
| 중앙 tenant | [API-TNT-29](../tenant/Tenant_API명세서.md#api-tnt-29) F-TNT-14 지자체 최신 상태 확인 GET `/internal/tenant/tenants/{tenantId}/status` | [Tenant API 명세서](../tenant/Tenant_API명세서.md) | F-FOP-11의 하루 한 번 대조, API-FOP-36에서 종료 미반영으로 답한 뒤의 한 번(F-FOP-10 E4). 경로의 `tenantId`는 배포 지자체 번호(`X-Tenant-ID`와 같은 값)이고 `reservationNo`는 보내지 않는다. `latestChangeNo`와 `appliedNo`를 사본과 각각 비교해 더 클 때만 반영한다(아래 표) | 무응답과 503 `TNT_SOURCE_UNAVAILABLE`, 403·404 모두 사본을 두고 다음 날 다시 |
| 중앙 tenant | [API-TNT-31](../tenant/Tenant_API명세서.md#api-tnt-31) F-TNT-18 실제 상태 변경 이력 제공 GET `/internal/tenant/tenants/{tenantId}/status-histories` | 같음 | EV-TNT-02 `APPLY`의 `previousAppliedNo`나 API-TNT-29의 `appliedNo`가 이력 확인 번호(`tenant_snapshot.history_checked_no`)와 이어지지 않을 때 `afterAppliedNo`에 이력 확인 번호를 넣어 빠진 이력을 받는다. `histories[]`를 `previousAppliedNo`의 이어짐대로 `tenant_active_period`에 반영하고 이력 확인 번호를 올린다. `isComplete`가 false면 `incompleteAfterAppliedNo`까지만 반영하고 그 뒤는 다음 대조에서 다시 묻는다. 현재 상태는 이 응답으로 되돌리지 않는다 | 같음. 사본의 현재 상태만 최신으로 두고 이력 확인 번호를 올리지 않는다 |

**rental을 부를 때의 대응.** field-ops ERD의 값은 그대로 두고 부를 때 바꿔 보낸다. 모든 요청의 `taskTenantId`는 `X-Tenant-ID`와 같은 값이다.

| field-ops의 처리 | rental API | 보내는 값 |
|---|---|---|
| 스캔 `NORMAL_COLLECT` | API-RNT-34 | `scanType` COLLECT, `scanId`, `taskId`, `stationId`, `scannedAt` |
| 스캔 `RECOVER` | API-RNT-34 | `scanType` RECOVER, `scanId`, `taskId`, `scannedAt` |
| 스캔 `NORMAL_DEPLOY`, `FIRST_DOCK` | API-RNT-34 | `scanType` DOCK, `scanId`, `taskId`(작업 없는 미배치 최초 거치는 생략), `stationId`. 미배치 최초 거치였는지는 rental이 `isFirstDock`으로 답한다 |
| 스캔 `CENTER_LOAD`, `CENTER_UNLOAD` | API-RNT-34 | `scanType` 그대로, `scanId`, `taskId`, `centerId` |
| 스캔 `CENTER_INTAKE`, `DIRECT_INTAKE` | API-RNT-35 | `intakeId`(입고 번호), `centerId`, `intakeAt`(스캔 시각) |
| 스캔 `FAULT_FOUND` | API-RNT-37 | `scanId`, `taskId`(방문 밖 발견은 생략), `faultContent`(`faultNote`), `foundAt`(스캔 시각) |
| 미발견 보고(API-FOP-32) | API-RNT-36 | `failureReportId`(미발견 번호), `taskId`, `reportedAt` |
| 오프라인 입고의 앞 단계(API-FOP-13) | API-RNT-34 | `scanType` RECOVER, `scanId` 자리에 `intake.pickup_request_id`. 이어서 API-RNT-35에 `intakeId` |
| 종료 인계의 정상 하차(API-FOP-34) | API-RNT-34 | `scanType` CENTER_UNLOAD, `scanId` 자리에 `closure_handover.unload_request_id`, `centerId` |
| 종료 인계의 고장 입고(API-FOP-34) | API-RNT-35 | `intakeId`, `centerId`, `intakeAt`(확인 시각) |

| rental의 응답 | field-ops의 저장·응답 |
|---|---|
| `result` APPLIED, INSPECTION_REQUESTED | 스캔·입고 `CONFIRMED`, 미발견 `REFLECTED`, 종료 인계 `DONE` |
| `result` REJECTED와 `rejectCode` | 스캔·입고·미발견 `FAILED`와 같은 값의 `failCode`. 종료 인계는 `WAITING`과 `lastRejectCode`(입고였으면 그 `intake`는 `FAILED`). `isFinal`이 참이라 같은 키로 다시 보내지 않는다. 종료 인계를 다시 확인하면 새 번호로 보낸다(D-FOP-36) |
| `isInspection` 참(수거·회수) | 고장 적재로 싣고 `isInspection` 참 |
| `rejectCode` INSPECTION(거치·센터 하차) | 트럭에 실려 있으면 정상 적재를 고장으로 한 번 바꿈(`isReclassified`). 종료 인계의 정상 하차면 고장 입고로 바꿔 API-RNT-35를 부름 |
| `rejectCode` STATION_NOT_OPERATING과 `stationStatus` | `rentalStationStatus`에 담고 그 방문을 취소 |
| 400 `RNT_INVALID_REQUEST`, 409 `RNT_REQUEST_CONFLICT` | 결과를 바꾸지 않고 `처리 중`으로 둔 채 오류를 기록한다. 같은 키에 다른 내용을 보낸 구현 오류다 |
| 무응답 | `처리 중`. 위 표의 무응답 처리 |

**account·tenant의 답과 이벤트를 받아 옮겨 저장하는 값.** 이름과 코드는 두 문서의 것을 그대로 받고 field-ops ERD의 컬럼에 옮긴다. 계정 상태(`ACTIVE`·`STOPPING`·`STOPPED`)와 지자체 상태(`REGISTERED`·`READY`·`ACTIVE`·`PAUSED`·`ENDED`) 코드는 바꾸지 않는다.

| 원본 필드(EV-ACC-05 payload, API-ACC-60 data) | field-ops 저장 컬럼 | 처리 |
|---|---|---|
| `driverId` | `driver.driver_id` | 없으면 새 행 |
| `tenantId` | 저장하지 않음 | 배포 지자체 번호와 다르면 버린다 |
| `name` | `driver.driver_name` | |
| `phone` | 저장하지 않음 | field-ops는 연락처를 두지 않는다 |
| `accountStatus` | `driver.account_status` | |
| `accountVersion` | `driver.account_version` | 사본보다 클 때만 위 값을 함께 바꾼다 |
| `lastResumedStopRequestId` | `driver_stop_lock.status = RELEASED`, `released_version` | `driver.stop_request_id`와 같을 때만 같은 문장에서 잠금을 푼다(`lock_status = NORMAL`). `accountStatus`가 `ACTIVE`라는 것만으로는 풀지 않는다 |
| `stopRequestId` | 쓰지 않음 | 잠금 번호(`driver.stop_request_id`)는 API-FOP-35로만 저장한다 |

| tenant의 필드 | API-TNT-29 | EV-TNT-02 | `tenant_snapshot` 컬럼 | 반영 조건 |
|---|---|---|---|---|
| `operationStatus` | data.operationStatus | payload.operationStatus | `current_status` | `appliedNo`가 사본의 `applied_no`보다 클 때만. 이벤트는 `changeType = APPLY`일 때만 |
| `appliedNo` | data.appliedNo | payload.appliedNo | `applied_no`. 상태가 `ENDED`면 `closure_applied_no`에도 | 위와 같음 |
| `appliedAt` | data.appliedAt | payload.appliedAt | `applied_at` | 위와 같음 |
| `previousAppliedNo` | 없음 | payload.previousAppliedNo | 저장하지 않음 | `history_checked_no`와 같으면 이 이벤트로 활성 기간 이력을 잇고, 다르면 API-TNT-31을 부른다 |
| 최신 변경 번호 | data.latestChangeNo | payload.changeNo | `latest_change_no` | 사본보다 클 때만. 줄이지 않는다. 아래 예정 세 값과 함께 바꾼다 |
| `reservation.reservationNo` | data.reservation | payload.reservation | `reservation_no` | `reservation`이 null이면 세 컬럼을 비운다 |
| `reservation.targetStatus` | 위와 같음 | 위와 같음 | `scheduled_status` | 위와 같음 |
| `reservation.effectiveAt` | 위와 같음 | 위와 같음 | `scheduled_at` | 위와 같음. `targetStatus`가 `ENDED`면 API-FOP-19의 `closureScheduledAt` |
| `histories[].appliedNo`·`operationStatus`·`appliedAt` | 없음(API-TNT-31) | 없음 | `tenant_active_period`의 `start_applied_no`·`start_date` 또는 `end_applied_no`·`end_date` | `ACTIVE`로 바뀌면 기간을 열고, `ACTIVE`에서 벗어나면 닫는다 |

`flags`, `reservation.flags`, `closedReservationNo`, `terminationType`, `endedAt`, `cleanupCompletedAt`, `reservationResult`, `checkedAt`은 쓰지 않는다.

## 4. 보내는 이벤트

봉투는 공통 규격 4.2를 따른다. 토픽의 `{tenantId}`는 배포 지자체 번호다. 업무 변경과 같은 트랜잭션에서 `outbox_event`에 기록해 보낸다. 받는 쪽이 중복을 가르는 값을 이벤트마다 적었다.

<a id="ev-fop-01" name="ev-fop-01"></a>

### 4.1 EV-FOP-01 재배치 작업 완료

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `{tenantId}.field-ops.relocation-completed` | visitId | 1 | F-FOP-07 재배치 QR 스캔 (정상 회수 · 배치 · 미배치 거치 · 고장 발견)의 `대여소 작업 완료`(API-FOP-29). 확정된 정상 회수·배치 스캔이 있는 대여소 방문마다 한 번. F-FOP-11이 뒤늦게 확정한 스캔은 방문이 완료될 때 함께 센다 | statistics(F-STT-03 통계 사전 집계 반영), prediction(F-PRD-03 재고·이용 기록 남기기) |

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| tenantId | string | Y | 지자체 번호. 봉투와 같음 |
| visitId | string | Y | 방문 번호. 받는 쪽의 중복 기준 |
| stationId | string | Y | 대여소 번호(D-FOP-25) |
| completedAt | string | Y | 완료 시각(KST). 집계 날짜의 기준 |
| deployedQty | integer | Y | 정상 배치 확정 대수. 0 이상 |
| collectedQty | integer | Y | 정상 수거 확정 대수. 0 이상. `deployedQty + collectedQty`는 1 이상(D-FOP-25) |

고장·신고 회수, 센터 상차 없는 미배치 최초 거치, 센터 상·하차, 취소·건너뜀·확정 스캔 0건 방문은 보내지 않는다. 놓친 것은 statistics가 API-FOP-37·38로 하루 한 번 채운다. `stationId`와 `collectedQty`는 prediction이 예측 오차 자료의 트럭 재배치 순재고 변화량(배치 − 수거)에 쓰고 statistics는 쓰지 않는다. prediction은 놓친 것을 따로 채우지 않는다(Prediction D-PRD-24).

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1632401",
  "eventType": "EV-FOP-01",
  "schemaVersion": 1,
  "occurredAt": "2026-12-19T14:35:00+09:00",
  "tenantId": "001",
  "payload": {
    "tenantId": "001",
    "visitId": "0193d4e7-1da0-7fa4-a501-f4c7b1632071",
    "stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
    "completedAt": "2026-12-19T14:35:00+09:00",
    "deployedQty": 4,
    "collectedQty": 0
  }
}
```

<a id="ev-fop-02" name="ev-fop-02"></a>

### 4.2 EV-FOP-02 정비센터 입고 완료

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `{tenantId}.field-ops.center-intake-completed` | bikeNo | 1 | rental의 `정비 중` 전환을 확인한 뒤 먼저 발급한 입고 번호로 한 번. F-FOP-08의 소속 센터 하차와 센터 직접 입고(API-FOP-31), F-FOP-03의 오프라인 입고(API-FOP-13), F-FOP-10의 종료 인계 중 고장 입고(API-FOP-34), F-FOP-11이 뒤늦게 확정한 입고 스캔 | bike(F-BIK-09 정비 작업 생성), report(F-RPT-07 회수 종결 결과 반영) |

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| tenantId | string | Y | 지자체 번호. 봉투와 같음 |
| intakeId | string | Y | 입고 번호. 받는 쪽의 중복 기준(D-FOP-17). 증빙 참조를 겸함(D-FOP-20) |
| bikeNo | string | Y | 자전거 식별번호 |
| centerId | string | Y | 정비센터 번호 |
| completedAt | string | Y | 실제 입고 시각. report는 이 시각까지 접수된 미종결 고장·분실 신고를 닫음 |

증빙 항목은 담지 않는다. 기사 미발견으로 인한 장기 미회수는 rental의 EV-RNT-04로만 나간다. 메시지 키는 부록 B.2의 지자체 번호(안)가 아니라 자전거 식별번호로 정했다. 같은 자전거의 입고를 한 파티션에 모으려는 것이다. 입고는 건마다 따로 저장하므로 도착 순서는 보장하지 않는다(공통 API·DB 규격 4.3의 7번). 받는 쪽은 입고 번호로 중복을 거르고(D-FOP-17), 같은 자전거는 정비를 마치고 다시 나가야 다음 입고가 생기므로 두 입고가 바뀌어 도착할 일은 사실상 없다.

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1632402",
  "eventType": "EV-FOP-02",
  "schemaVersion": 1,
  "occurredAt": "2026-12-19T15:10:01+09:00",
  "tenantId": "001",
  "payload": {
    "tenantId": "001",
    "intakeId": "0193d4e7-1da0-7fa4-a501-f4c7b1632112",
    "bikeNo": "001-000124",
    "centerId": "0193d4e7-1da0-7fa4-a501-f4c7b1632051",
    "completedAt": "2026-12-19T15:10:01+09:00"
  }
}
```

<a id="ev-fop-03" name="ev-fop-03"></a>

### 4.3 EV-FOP-03 현장 작업 알림 요청

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `{tenantId}.field-ops.work-alert-requested` | 배정 변경은 taskId, 미발견은 notFoundId | 1 | 배정 변경 이력(`task_assignment_change`) 한 줄마다 한 번: F-FOP-03의 수동 재배정(새 기사·빠진 기사, API-FOP-11)과 긴급 회수 수동 배정(API-FOP-12), F-FOP-09의 이동 중 목적지 변경·권장 수량 변경. F-FOP-08의 미발견 보고가 반영 완료될 때 한 번(API-FOP-32) | notification(F-NTF-03 알림 저장 및 전송) |

공통 설계 10.3의 여덟 항목을 담는다. 항목 이름은 이미 올라온 station·integration과 report의 알림 요청 이벤트에 맞췄다. 첫 배정(배정 변경 순서 0)과 계획 버전만 바뀐 것은 알리지 않는다.

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| alertType | string | Y | 알림 종류(안). FOP_MANUAL_REASSIGNED 수동 재배정, FOP_DESTINATION_CHANGED 이동 중 목적지 변경, FOP_URGENT_RECOVERY_ASSIGNED 긴급 회수 배정, FOP_QUANTITY_CHANGED 권장 수량 변경, FOP_BIKE_NOT_FOUND 회수 대상 자전거 미발견 |
| priority | string | Y | 급한 정도. 긴급 회수 배정은 URGENT, 나머지는 NORMAL |
| targetTenantId | string | Y | 지자체 번호. 봉투와 같음 |
| targetUserId | string | 조건부 | 배송기사에게 보낼 때의 배송기사 번호(account의 계정 번호). 배정 변경 네 종류에 필수 |
| targetRoles | string[] | 조건부 | 관리자에게 보낼 때의 역할. 미발견에 필수. TENANT_MASTER, TENANT_GENERAL |
| businessId | string | Y | 업무 번호. 배정 변경은 작업 번호, 미발견은 미발견 번호 |
| causeId | string | Y | 원인 번호. 배정 변경은 `{작업 번호}:{배정 변경 순서}`, 미발견은 미발견 번호 |
| occurredAt | string | Y | 업무 발생 시각. 배정 변경을 저장한 시각 또는 미발견을 반영한 시각 |
| validUntil | string | Y | 발송 유효 시각. 긴급 회수 배정은 배정 저장 + 10분. 그 밖의 배정 변경은 + 30분(안), 미발견은 + 24시간(안) |
| params.taskId | string | 조건부 | 작업 번호. 배정 변경에 필수(D-FOP-18) |
| params.assignSeq | integer | 조건부 | 배정 변경 순서. 작업마다 1씩 오름. notification이 같은 작업·기사의 더 오래된 순서를 버리는 기준(D-FOP-18) |
| params.changeType | string | 조건부 | ASSIGN 배정, RELEASE 해제, DESTINATION 목적지 변경, QUANTITY 권장 수량 변경 |
| params.cause | string | 조건부 | AUTO 자동 재계산, ADMIN 관리자 수동 재배정, ADMIN_URGENT 관리자 긴급 회수 배정, SKIP 건너뛰기 뒤 재배정 |
| params.planVersion | integer | 조건부 | 변경이 생긴 계획 버전 |
| params.oldQty, params.newQty | integer | N | 권장 수량의 이전 값과 새 값. 수량 변경에만 |
| params.oldStationId, params.newStationId | string | N | 목적지의 이전 값과 새 값. 대여소 밖이면 null |
| params.bikeNo | string | N | 대상 자전거 식별번호. 긴급 회수 배정과 미발견에 |
| params.notFoundId | string | 조건부 | 미발견 번호. 미발견에 필수 |
| params.visitId | string | 조건부 | 방문 번호. 미발견에 필수 |
| params.driverId | string | 조건부 | 보고한 기사. 미발견에 필수 |
| params.reportId | string | N | 연결 신고 번호. 미발견에 |

수동 재배정은 새 기사에게 `changeType` ASSIGN, 빠진 기사에게 RELEASE를 같은 `assignSeq`로 따로 보낸다. 미발견은 관리자 참고 알림이라 알림함에만 남는다(notification 기준).

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1632403",
  "eventType": "EV-FOP-03",
  "schemaVersion": 1,
  "occurredAt": "2026-12-19T14:12:10+09:00",
  "tenantId": "001",
  "payload": {
    "alertType": "FOP_URGENT_RECOVERY_ASSIGNED",
    "priority": "URGENT",
    "targetTenantId": "001",
    "targetUserId": "0193d4e7-1da0-7fa4-a501-f4c7b1632061",
    "businessId": "0193d4e7-1da0-7fa4-a501-f4c7b1632082",
    "causeId": "0193d4e7-1da0-7fa4-a501-f4c7b1632082:1",
    "occurredAt": "2026-12-19T14:12:10+09:00",
    "validUntil": "2026-12-19T14:22:10+09:00",
    "params": {
      "taskId": "0193d4e7-1da0-7fa4-a501-f4c7b1632082",
      "assignSeq": 1,
      "changeType": "ASSIGN",
      "cause": "ADMIN_URGENT",
      "planVersion": 319,
      "oldStationId": null,
      "newStationId": null,
      "bikeNo": "001-000123"
    }
  }
}
```

<a id="ev-fop-04" name="ev-fop-04"></a>

### 4.4 EV-FOP-04 재배치 운영 기준 변경

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `{tenantId}.field-ops.relocation-baseline-changed` | tenantId | 1 | F-FOP-04 재배치 운영 기준 관리 · 절감 효과 · 업무 통계 조회의 운영 기준 등록·수정(API-FOP-15). 새 기준 버전마다 한 번 | statistics(F-STT-03 통계 사전 집계 반영) |

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| tenantId | string | Y | 지자체 번호. 봉투와 같음 |
| baselineVersion | integer | Y | 기준 버전. 1부터 1씩 오름. 받는 쪽의 중복 기준 |
| effectiveDate | string | Y | 적용 시작일. YYYY-MM-DD |
| monthlyAvgCount | number | Y | 도입 전 월평균 재배치 건수. JSON 수. 0보다 크고 9,999,999.99 이하, 소수 둘째 자리까지(D-FOP-34) |
| contractFte | number | Y | 재배치 계약 인력(FTE). JSON 수. 0보다 크고 99,999.99 이하, 소수 둘째 자리까지(D-FOP-34) |
| monthlyLaborCost | string | Y | 지자체 전체 월 인건비 총액(원). 10진 문자열 |

기준 기간, 대상 대여소 범위, 증빙, 등록자는 담지 않는다. 놓친 것은 statistics가 API-FOP-39로 하루 한 번 채운다.

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1632404",
  "eventType": "EV-FOP-04",
  "schemaVersion": 1,
  "occurredAt": "2026-12-19T10:00:00+09:00",
  "tenantId": "001",
  "payload": {
    "tenantId": "001",
    "baselineVersion": 3,
    "effectiveDate": "2027-01-01",
    "monthlyAvgCount": 1250.5,
    "contractFte": 12.5,
    "monthlyLaborCost": "45000000"
  }
}
```

## 5. 받는 이벤트

컨슈머 그룹은 `field-ops-{지자체 번호}`다. 공통 `processed_event`를 쓰지 않고 업무 버전으로 중복과 순서를 가른다(ERD 5장). payload는 발행 서비스 문서가 정한다.

| 이벤트·원본 링크 | 발행 서비스 | 사용하는 필드 | 중복·순서 판정 | 처리 기능·누락 복구 |
|---|---|---|---|---|
| [EV-PRD-02 재배치 전체 계획](../prediction/Prediction_API명세서.md) · `{tenantId}.prediction.relocation-plan` | 지역 prediction | `centerId`, `planId`, `policySeq`, `policyId`, `policyModelVersion`, `validFrom`, `validUntil`, `initialTargetUntil`, `stations[].stationId`, `stations[].applyType`, `stations[].minStock`, `stations[].optimalStock`, `stations[].maxStock`, `stations[].direction`, `stations[].truckTargetStock`, `stations[].recommendedQty` | 센터마다 저장한 `policySeq`보다 큰 것만 반영. 같거나 작으면 버림(F-FOP-09 E1). 계획과 목표는 토픽이 달라 도착 순서를 믿지 않고 `policySeq`와 `planId`로 판정 | F-FOP-09 2시간 정기 작업 업데이트 · 10분 실시간 재고·점검 자전거·신고 비교 · OR-Tools 최적화. `applyType`이 FORECAST_ONLY면 `정책 미적용`으로 재고 기준만 저장한다(E7). `direction`이 null이면 그 대여소의 초기 목표가 없는 것으로 보고 NONE으로 바꾸지 않는다. `minStock`·`optimalStock`·`maxStock`·`truckTargetStock`은 ERD의 `min_qty`·`target_qty`·`max_qty`·`target_stock`에 저장한다. 놓친 계획은 다시 받지 않고, 10분 판단에서 재고 기준이 없을 때 API-PRD-07을 한 번 묻는다 |
| [EV-PRD-03 재배치 전체 목표](../prediction/Prediction_API명세서.md) · `{tenantId}.prediction.truck-targets` | 지역 prediction | `centerId`, `planId`, `policySeq`, `policyId`, `validFrom`, `validUntil`, `stations[].stationId`, `stations[].direction`, `stations[].truckTargetStock` | `policySeq`가 더 큰 것만. `planId`가 지금 계획과 다르거나 `validUntil`이 지났으면 버림(F-FOP-09 E1) | F-FOP-09 (같은 기능). `validFrom`은 prediction이 결과를 저장한 시각, `validUntil`은 다음 10분 경계다. 수신 마감(10분 경계 + 2분(안))까지 오지 않으면 그 회차는 기존 규칙으로 판단한다(E4). 운행 현황이 없어 AI가 트럭 정책을 보류한 센터도 오지 않는다. 새 주기 스케줄을 두지 않는다 |
| [EV-STN-01 대여소 변경](../station/Station_API명세서.md) · `{tenantId}.station.station-changed`, `{tenantId}.station.station-changed-bulk` | 지역 station | `stationId`, `stationVersion`, `districtCode`, `adminDongCode`, `latitude`, `longitude`, `rackCount`, `status` | `stationVersion`이 사본보다 큰 것만. 일반·대량 모두 같은 기준(F-FOP-11 E2) | F-FOP-11 미확정 QR 스캔 자동 확인 및 기준 사본 동기화. 운영 대여소만 station이 준 자치구·행정동 코드로 담당 센터에 편입한다. 누락은 하루 한 번 API-STN-15·16으로 대조 |
| [EV-BIK-02 정비센터 변경](../bike/Bike_API명세서.md) · `{tenantId}.bike.maintenance-center-changed` | 지역 bike | `centerId`, `centerName`, `address`, `latitude`, `longitude`, `useStatus`, `centerVersion` | `centerVersion`이 사본보다 큰 것만(F-FOP-11 E2) | F-FOP-11 (같은 기능). 사용 중지 센터는 새 권역·기사 배정에서 뺀다. 누락은 같은 하루 한 번 대조에서 API-BIK-18·19로 채운다(D-FOP-17) |
| [EV-ACC-05 배송기사 계정 상태 변경](../account/Account_API명세서.md#ev-acc-05) · `central.account.driver-status-changed`, 키 `driverId` | 중앙 account | `driverId`, `tenantId`, `name`, `accountStatus`, `accountVersion`, `lastResumedStopRequestId`. `phone`과 `stopRequestId`는 쓰지 않음(3.7의 대응표) | 봉투와 payload의 `tenantId`가 배포 지자체일 때만 처리. `accountVersion`이 사본보다 큰 것만. 잠금 해제는 `lastResumedStopRequestId`가 저장한 잠금 번호(`driver.stop_request_id`)와 같을 때만(F-FOP-10 E2) | F-FOP-11 (같은 기능), F-FOP-10 배송기사 중지 잠금 및 지자체 운영 종료 정리(기사 재개 반영). 누락은 하루 한 번 [API-ACC-59](../account/Account_API명세서.md#api-acc-59)·[60](../account/Account_API명세서.md#api-acc-60)(Account F-ACC-28 배송기사 사본 대조용 조회)으로 채운다 |
| [EV-TNT-02 지자체 상태 변경](../tenant/Tenant_API명세서.md#ev-tnt-02) · `central.tenant.status-changed`, 키 `tenantId` | 중앙 tenant | `tenantId`, `changeType`(`SCHEDULE`·`REPLACE`·`CANCEL`·`APPLY`), `changeNo`, `appliedNo`, `previousAppliedNo`, `operationStatus`, `appliedAt`, `reservation.reservationNo`, `reservation.targetStatus`, `reservation.effectiveAt`(3.7의 대응표) | 예정은 `changeNo`가 사본의 `latest_change_no`보다 클 때만, 현재 상태는 `changeType`이 `APPLY`이고 `appliedNo`가 사본의 `applied_no`보다 클 때만 따로 반영. `eventId`가 달라도 같다. `latest_change_no`는 줄이지 않음 | F-FOP-11 (같은 기능)의 활성 기간 이력, F-FOP-10 (같은 기능)의 운영 종료 반영과 하차 안내. 현재 상태와 후속 처리는 `APPLY`에서만 바꾼다(공통 설계 8장). `SCHEDULE`·`REPLACE`·`CANCEL`은 `reservation`으로 예정만 통째로 바꾼다(null이면 비움). `previousAppliedNo`가 이력 확인 번호와 다르면 빠진 이력을 [API-TNT-31](../tenant/Tenant_API명세서.md#api-tnt-31)(Tenant F-TNT-18 실제 상태 변경 이력 제공)로, 마지막 이벤트 누락은 하루 한 번 [API-TNT-29](../tenant/Tenant_API명세서.md#api-tnt-29)(Tenant F-TNT-14 지자체 최신 상태 확인)로 채운다 |

## 6. 오류 코드 전체

오류 응답은 공통 형식(`code`, `message`, `requestId`)이다. 추가 항목을 두지 않는다. 화면은 필요한 현재 값을 조회 API로 다시 읽는다.

| 코드 | HTTP | 시민·호출자 안내 | API·예외 | 재시도 |
|---|---|---|---|---|
| FOP_INVALID_INPUT | 400 | 입력값을 확인해 주세요. | 전체 API의 형식 검증(공통 설계 6.3) | 고친 뒤 다시 |
| FOP_REGION_CODE_INVALID | 400 | 선택할 수 없는 행정구역입니다. | API-FOP-04 F-FOP-01 입력·D-FOP-21 | 목록을 다시 불러온 뒤 |
| FOP_BASELINE_VALUE_INVALID | 400 | 건수, 인력, 인건비는 0보다 크고 입력 범위 안이어야 합니다. | API-FOP-15 F-FOP-04 E1 | 고친 뒤 다시 |
| FOP_PERIOD_INVALID | 400 | 조회 기간을 확인해 주세요. | API-FOP-10 · API-FOP-16·17·18 F-FOP-04 E2 · API-FOP-25 F-FOP-06 E2 · API-FOP-37 F-FOP-12 E1 | 고친 뒤 다시 |
| FOP_EVIDENCE_REQUIRED | 400 | 인계 증빙을 입력해 주세요. | API-FOP-34 F-FOP-10 E5 | 증빙을 보완해 다시 |
| FOP_INTERNAL_AUTH_REQUIRED | 401 | 내부 호출 인증이 필요합니다. | API-FOP-35~40 | 설정 확인 |
| FOP_ACCESS_DENIED | 403 | 이 작업을 할 권한이 없습니다. | 외부 API 전체 R-FOP-01·NF-FOP-01 | 안 함 |
| FOP_TENANT_MISMATCH | 403 | 이 지자체를 처리할 수 없습니다. | API-FOP-35~40 · F-FOP-12 E1 · F-FOP-13 E1 | 대상 지자체 확인 |
| FOP_BIKE_OTHER_TENANT | 403 | 다른 지자체의 자전거입니다. | API-FOP-12·13 · API-FOP-26·27·28 F-FOP-07 E1 · API-FOP-30·31 F-FOP-08 E1 | 안 함 |
| FOP_CENTER_NOT_FOUND | 404 | 센터를 찾을 수 없습니다. | API-FOP-02·04 F-FOP-01 E1 · API-FOP-06 F-FOP-02 E1 · API-FOP-07·08 · API-FOP-13 F-FOP-03 E3 · API-FOP-34 · API-FOP-40 F-FOP-13 E1 | 안 함 |
| FOP_DRIVER_NOT_FOUND | 404 | 배송기사를 찾을 수 없습니다. | API-FOP-06 F-FOP-02 E1 · API-FOP-08 · API-FOP-19·22·23 · API-FOP-35 | 사본 반영 뒤 다시 |
| FOP_TASK_NOT_FOUND | 404 | 작업을 찾을 수 없습니다. | API-FOP-11 | 목록을 새로 고침 |
| FOP_VISIT_NOT_FOUND | 404 | 방문을 찾을 수 없습니다. | API-FOP-24 F-FOP-06 E1 · API-FOP-26·27 F-FOP-07 E1 · API-FOP-29 · API-FOP-30 F-FOP-08 E1 · API-FOP-32 | 동선을 새로 고침 |
| FOP_TASK_BIKE_NOT_FOUND | 404 | 이 방문의 회수 대상 자전거가 아닙니다. | API-FOP-30 F-FOP-08 E1·A2 · API-FOP-32 | 안 함 |
| FOP_SESSION_NOT_FOUND | 404 | 업무 세션을 찾을 수 없습니다. | API-FOP-21 | 홈을 새로 고침 |
| FOP_HANDOVER_NOT_FOUND | 404 | 인계 대상 자전거가 아닙니다. | API-FOP-34 | 목록을 새로 고침 |
| FOP_CENTER_NOT_AVAILABLE | 409 | 사용 중지된 센터입니다. | API-FOP-04 F-FOP-01 E1 · API-FOP-06 F-FOP-02 E1 | 안 함 |
| FOP_REGION_DUPLICATED | 409 | 이미 다른 센터가 맡은 행정구역이 있습니다. | API-FOP-04 F-FOP-01 E1 | 권역을 고친 뒤 |
| FOP_DRIVER_NOT_ASSIGNABLE | 409 | 사용 중지된 기사입니다. | API-FOP-06 F-FOP-02 E1 | 안 함 |
| FOP_DRIVER_BUSY | 409 | 업무 중이거나 자전거를 싣고 있는 기사입니다. 업무 종료와 하차 뒤에 바꿔 주세요. | API-FOP-06 F-FOP-02 E2 | 업무 종료·하차 뒤 |
| FOP_DRIVER_NOT_WORKING | 409 | 같은 센터의 업무 중인 기사만 배정할 수 있습니다. | API-FOP-11·12 F-FOP-03 E1 | 다른 기사로 |
| FOP_LOAD_LIMIT_EXCEEDED | 409 | 적재 한도(15대)를 넘습니다. | API-FOP-11·12 F-FOP-03 E1 · API-FOP-26 S1 E2·F-FOP-07 E2 · API-FOP-30 F-FOP-08 E1 | 하차 뒤 |
| FOP_VISIT_WORKING_PROTECTED | 409 | 이미 작업 중인 방문은 바꿀 수 없습니다. | API-FOP-11 F-FOP-03 E1 | 안 함 |
| FOP_REPORT_NOT_ASSIGNABLE | 409 | 회수 배정을 할 수 없는 신고입니다. | API-FOP-11·12 F-FOP-03 E2 | 안 함 |
| FOP_TASK_CHANGED | 409 | 그사이 배정이 바뀌었습니다. 다시 조회해 주세요. | API-FOP-11 F-FOP-09 E3·NF-FOP-06 | 다시 조회 뒤 |
| FOP_BIKE_NOT_RECOVERABLE | 409 | 지금 수동 배정할 수 없는 자전거입니다. | API-FOP-12 F-FOP-03 A3 | 다음 현장 현황 뒤 |
| FOP_BIKE_ALREADY_ASSIGNED | 409 | 이미 다른 기사에게 배정된 자전거입니다. | API-FOP-12 F-FOP-03 A3 | 안 함 |
| FOP_INTAKE_IN_PROGRESS | 409 | 이 자전거의 입고가 처리 중입니다. | API-FOP-13 NF-FOP-05 | 처리 뒤 |
| FOP_IDEMPOTENCY_CONFLICT | 409 | 같은 요청 번호로 다른 내용을 보냈습니다. | API-FOP-13·15·32 공통 규격 3장 | 새 키로 |
| FOP_CENTER_NOT_ASSIGNED | 409 | 소속 센터가 배정되지 않았습니다. 관리자에게 문의해 주세요. | API-FOP-20 F-FOP-05 E1 | 배정 뒤 |
| FOP_DRIVER_LOCKED | 409 | 계정 중지 처리 중이라 업무를 시작할 수 없습니다. | API-FOP-20 F-FOP-05 E1 | 재개 뒤 |
| FOP_TENANT_NOT_OPERATING | 409 | 운영 중인 지자체가 아닙니다. | API-FOP-20 F-FOP-05 E3 | 안 함 |
| FOP_VISIT_NOT_COMPLETED | 409 | 작업 중인 대여소가 있습니다. 대여소 작업 완료를 먼저 눌러 주세요. | API-FOP-21 F-FOP-05 E2 | 완료 뒤 |
| FOP_SCAN_PENDING | 409 | 확인 중인 스캔이 있습니다. 잠시 뒤 다시 시도해 주세요. | API-FOP-11 F-FOP-03 E1 · API-FOP-21 F-FOP-05 E2 · API-FOP-24 F-FOP-06 E1 · API-FOP-29 F-FOP-07 E3 | 스캔 확정 뒤 |
| FOP_SESSION_NOT_ACTIVE | 409 | 업무 시작 뒤에 할 수 있습니다. | API-FOP-24 · API-FOP-26·27·28·30·31 S1 E2 · API-FOP-32 | 업무 시작 뒤 |
| FOP_VISIT_NOT_PLANNED | 409 | 건너뛸 수 없는 방문입니다. 방문 순서를 새로 고쳐 주세요. | API-FOP-24 F-FOP-06 E1 | 새로 고침 뒤 |
| FOP_VISIT_CANCELED | 409 | 취소된 대여소입니다. 다음 목적지로 이동해 주세요. | API-FOP-26·27 S1 E2·F-FOP-07 E1 · API-FOP-30 F-FOP-08 E1 | 안 함 |
| FOP_OTHER_VISIT_WORKING | 409 | 이전 대여소 작업이 완료되었나요? 완료한 뒤 스캔해 주세요. | API-FOP-26·27 S1 E2·F-FOP-07 E2 · API-FOP-30·31 F-FOP-08 E1 | 이전 방문 완료 뒤 |
| FOP_BIKE_SCAN_PENDING | 409 | 이 자전거의 스캔을 확인하고 있습니다. | API-FOP-26·27·28·30·31 S1 E2 · API-FOP-32 F-FOP-08 E3 | 확정 뒤 |
| FOP_SCAN_KEY_CONFLICT | 409 | 스캔 정보가 맞지 않습니다. 다시 스캔해 주세요. | API-FOP-26·27·28·30·31 S1 E2 | 새 스캔으로 |
| FOP_BROKEN_BIKE_NOT_DEPLOYABLE | 409 | 고장 자전거는 대여소에 배치할 수 없습니다. 센터에 하차해 주세요. | API-FOP-27 F-FOP-07 E2 | 안 함 |
| FOP_BIKE_NOT_CARRIED | 409 | 싣고 있는 자전거가 아닙니다. | API-FOP-27 F-FOP-07 기본 흐름 2 · API-FOP-31 F-FOP-08 E2 | 안 함 |
| FOP_CENTER_MISMATCH | 409 | 소속 센터에서만 할 수 있습니다. | API-FOP-27 F-FOP-07 A1 · API-FOP-31 F-FOP-08 E2 | 안 함 |
| FOP_VISIT_NOT_WORKING | 409 | 작업 중인 방문이 아닙니다. | API-FOP-29 | 새로 고침 뒤 |
| FOP_BIKE_ALREADY_RECOVERED | 409 | 이미 회수한 자전거입니다. | API-FOP-32 F-FOP-08 E3 | 안 함 |
| FOP_CLOSURE_NOT_APPLIED | 409 | 운영 종료가 확정된 지자체만 처리할 수 있습니다. | API-FOP-33·34 F-FOP-10 E3 | 적용 확정 뒤 |
| FOP_STOP_REQUEST_CONFLICT | 409 | 같은 중지 요청 번호가 다른 내용으로 저장돼 있습니다. | API-FOP-35 | 안 함 |
| FOP_AREA_UNAVAILABLE | 503 | 행정구역 목록을 불러오지 못했습니다. 잠시 뒤 다시 시도해 주세요. | API-FOP-03·04 0.6 station 무응답 | 잠시 뒤 |
| FOP_REPORT_UNAVAILABLE | 503 | 신고 상태를 확인하지 못했습니다. 잠시 뒤 다시 시도해 주세요. | API-FOP-11·12 F-FOP-03 E2 | 잠시 뒤 |

### 6.1 오류 코드가 아니라 응답 값이나 처리 규칙으로 답하는 예외

| 예외 흐름 | 답하는 방법 |
|---|---|
| S1 E1 단말 오프라인 | 앱이 스캔 전송을 막는다. 서버 요청이 없다 |
| S1 E3 rental 미반영 실패·응답 없음 | 200. 스캔 응답의 `status` FAILED·PROCESSING과 `failCode`(API-FOP-26·27·28·30·31) |
| F-FOP-01 E2 진행 중 방문이 있는 권역 변경 | 200. `transferPendingStationIds`(API-FOP-04) |
| F-FOP-03 E3 오프라인 입고의 rental 실패·무응답 | 200. `status`와 `pickupStep`(API-FOP-13) |
| F-FOP-05 E1 이미 활성 세션 있음 | 200. 기존 세션과 `isRestored` true(API-FOP-20) |
| F-FOP-07 E4 점검, E5 운영하지 않는 대여소, E6 단말 미연결 | 200. `failCode` INSPECTION·STATION_NOT_OPERATING·DEVICE_UNLINKED와 `isReclassified`, `rentalStationStatus`, `visitStatus`(API-FOP-26·27) |
| F-FOP-07 E1·F-FOP-08 E1의 자전거 이용 상태·대여소 불일치 | 200. rental이 판정하므로 `failCode` STATE_MISMATCH·NOT_TASK_BIKE·STATION_OTHER_TENANT·BIKE_NOT_REGISTERED(API-FOP-26·27·30) |
| F-FOP-08 E4 미발견 보고의 rental 실패·무응답 | 200. `status` FAILED·PROCESSING(API-FOP-32) |
| F-FOP-09 E1~E7 | HTTP 요청이 없다. 1.1의 판단 결과(`judgment_round`)로 남고 API-FOP-07·08이 보여 준다 |
| F-FOP-10 E1 잠금 거절 | 200. `result` REJECTED와 `rejectCode`, 세션·적재 대수(API-FOP-35) |
| F-FOP-10 E2 오래된 재개·중복 종료 이벤트 | 이벤트를 버린다(5장) |
| F-FOP-10 E3 종료 예정 | 이벤트는 사본의 예정만 바꾼다(5장). 앱에는 `closureScheduledAt`(API-FOP-19). 인계 API를 부르면 `FOP_CLOSURE_NOT_APPLIED` |
| F-FOP-10 E4 종료 적용 확정 누락 | 200. `isEndReflected` false(API-FOP-36) |
| F-FOP-10 E5 상태 불일치·응답 유실 | 200. `status` WAITING·PROCESSING과 `lastRejectCode`(API-FOP-34). 증빙 누락은 `FOP_EVIDENCE_REQUIRED` |
| F-FOP-11 E1~E3 | HTTP 요청이 없다(1.1, 5장) |
| F-FOP-13 E2 확정된 계획 없음 | 200. 잔량 0, 다음 도착 예정 시각 null. 차량 수·적재량·남은 공간은 실제 값(API-FOP-40) |

## 7. 미정

| 질문 | 영향받는 API·이벤트 | 협의 대상 | 확정 시점 |
|---|---|---|---|
| EV-FOP-02의 메시지 키를 부록 B.2의 지자체 번호(안)에서 자전거 식별번호로 바꿨다. EV-FOP-03은 작업 번호 또는 미발견 번호다. 받는 쪽의 중복 기준(입고 번호, 작업·기사별 배정 변경 순서)은 그대로 | EV-FOP-02·03 | 환우(bike), 규성(report), 한일(notification) | 수신 구현 전 |
| EV-FOP-03의 긴급 회수가 아닌 알림의 발송 유효 시간(30분·24시간, 안). 알림 종류 코드 다섯 개와 항목 이름, account 역할 코드는 notification이 그대로 읽는다(Notification API 명세서 5.2·5.3). `params.changeType`의 `DESTINATION`은 notification ERD의 `field_assignment.action`에 없어 notification이 `ASSIGN`으로 저장한다(안, Notification API 명세서 7장) | EV-FOP-03 | 한일(notification), 기획·운영 | 발송 시험 전 |
| station의 관할 기준표(API-STN-18)를 권역 화면이 열릴 때마다 끝까지 읽는다. station 문서는 이 호출을 연동 제안으로 적었다. 호출 빈도와 페이지 수 | API-FOP-03·04 | 환우(station) | station 확정 때 |
| 운행 현황의 `manualRecoveryTruckCount` 항목 이름(안)과, 다음 도착 예정 시각 계산에 쓰는 트럭 이동 속도 20km/h(안)·대당 상하차 시간 1분(안). 값은 OR-Tools 설정 초안(기능명세서 0.5, D-FOP-33)과 같고 AI팀과 공통 시험 사례로 맞춘 뒤 확정한다 | API-FOP-40 | AI팀, 규성 | 설계서 v2.4 대조와 공통 시험 뒤 |
| 수신 마감 2분(안). AI팀이 전체 대여소 추론 시간을 재면 다시 맞춘다 | 1.1, 5장 EV-PRD-03 | AI팀, 규성 | AI팀 측정 뒤 |
| 완료 방문 목록의 페이지 크기 500(안)과 기간 조회의 최대 일수 | API-FOP-37·38 | 규성(statistics) | 측정 뒤 |
| 철거 전 증빙 내보내기(D-FOP-23)의 보관처 연결 방식과 보존 연수 | 1.1 | 인프라팀, 환우(bike) | 철거 절차 확정 전 |
| 기사 앱이 대여소 이름·위치를 받는 곳. 이 문서의 응답에는 대여소 번호만 있다 | API-FOP-07~09·22·25 | 앱, 환우(station) | 앱 화면 설계 때 |
| 기사 위치 갱신의 전송 간격 30초(안) | API-FOP-23 | 앱, 규성 | 앱 시험 뒤 |
