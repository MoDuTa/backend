# 대여(rental) 서비스 API 명세서

> [공통 규격](../공통_API·DB규격.md) 1~6장과 8장을 적용합니다. 지역 rental과 중앙 rental을 한 문서에 적고, 1장 목록의 '배포' 열과 2·3장의 소절로 나눕니다.

- 담당 · 최규성
- 작성일 · 2026-12-19
- 기준 · [Rent 기능명세서](Rent_기능명세서.md) / 커밋 `e24e18a` / [Rent ERD](Rent_ERD.md)(SQL은 지역 `Rent_ERD.sql`, 중앙 `Rent_Central_ERD.sql`)
- 경로 · 외부 요청의 `/api` 접두어를 뗀 경로입니다. 지역 rental은 `rental`, 중앙 rental은 `rental-history`를 씁니다(공통 규격 2.1).
- 표기 · "(안)"은 기능명세서의 (안)을 그대로 옮긴 값이거나 이 문서의 제안값입니다.

**이 문서에서 정한 구현 기준**(기능명세서·ERD에 없어 여기서 정한 것. 계약에 영향이 큰 것은 7장에도 적었습니다)

| 항목 | 기준 |
|---|---|
| 경로 | 1장 목록의 경로 전부. 지자체 관리자와 중앙 관리자가 같은 조회를 쓰는 API는 번호 하나에 `/admin/rental/...`과 `/central/rental/...` 두 경로를 둠 |
| 단말 경로 | `/device/rental/bikes/{bikeNo}/...`. Gateway가 본문을 보지 않고 지역을 고르므로 자전거 식별번호를 경로에 둠(Gateway D-GWY-15) |
| 단말이 서명한 값 | 서명 대상 바이트(`signedPayload`)와 서명(`signature`)을 Base64로 싣고, 서명 대상은 UTF-8 JSON(봉인된 사건 기록만 암호문). 푼 뒤의 항목은 1.3에 정의 |
| 사건 종류·잠금 상태·해제 결과 코드 | [Simulator ERD](../simulator/Simulator_ERD.md)의 값(`UNLOCK_EXEC, UNLOCK_RESULT, TEMP_UNLOCK, LOCK_RESULT, SESSION_END` 등)을 그대로 씀. 미실행 증명은 사건이 아니라 따로 서명된 값으로 받음([Simulator API-SIM-14](../simulator/Simulator_API명세서.md)의 `notExecutedProof`) |
| 내부 변경 API의 멱등 키 | 업무 번호(신고 번호, 결정 이력 번호, 스캔 고유값 등)로 중복을 막음(Rent ERD 5장). `Idempotency-Key` 헤더에는 같은 업무 번호를 넣음 |
| 페이지 | 커서 방식. 외부 목록은 기본 20건(안)·최대 100건, 날짜별 대여 집계는 1,000건(안) |
| 사전 조회·승인의 정상 응답 | 흐름이 갈리는 정상 경로(A2 이미 열림, A5 상태 확인)는 200의 `result` 값으로 답함 |
| 신고·현장 작업 반영의 결과 코드 | `result` 값 목록(30자 이하). report·field-ops·bike가 받은 값을 그대로 저장 |
| `cause_type`(이용 상태 변경 계기) 코드 | API-RNT-16의 값 목록(Rent ERD 3.13이 이 문서에 맡김) |
| 판정 근거·실패 사유·정정 원인·알림 종류 코드 | Rent ERD의 제안값을 그대로 확정해 씀(ERD 7장 미정 1번) |
| 이벤트 토픽 이름 | 4장의 토픽 이름. 대여 종료는 공통 규격 4.1의 예(`{지자체 번호}.rental.ride-ended`)를 따름 |
| 철거 전 상세 보존 | 지역 rental의 운영 작업이 중앙 rental의 내부 API(API-RNT-52~54)를 부르는 방식(D-RNT-162) |

## 1. API 목록

기능명세서 부록 B.4와 0.6(다른 서비스에 묻는 것·답하는 것)을 대조했습니다. 외부 API를 먼저, 내부 API를 다음에 적습니다. 번호는 지역과 중앙을 한 계열로 줍니다.

### 외부 API

| 번호 | 배포 | 메서드 | 경로 | 호출자 | 기능 | 멱등 키 |
|---|---|---|---|---|---|---|
| [API-RNT-01](#api-rnt-01) | 지역 | POST | `/me/rental/rent-tickets` | 시민 본인 | F-RNT-01 자전거 대여(사전 조회) | 없음(새 사전 조회가 앞의 것을 대체) |
| [API-RNT-02](#api-rnt-02) | 지역 | POST | `/me/rental/rent-requests/{rentRequestId}/permit-tokens` | 시민 본인 | F-RNT-01 자전거 대여(허가 토큰 다시 받기) | 없음(발급 번호를 올림) |
| [API-RNT-03](#api-rnt-03) | 지역 | POST | `/me/rental/rent-requests/{rentRequestId}/approvals` | 시민 본인 | F-RNT-01 자전거 대여(대여 승인) | 대여 요청 번호 + 단말 난수 |
| [API-RNT-04](#api-rnt-04) | 지역 | POST | `/me/rental/bikes/{bikeNo}/device-evidences` | 로그인한 시민·배송기사 | S2 단말 증거 전달(F-RNT-01·03·04·06) | 단말 공개키 + 사건 순번 |
| [API-RNT-05](#api-rnt-05) | 지역 | POST | `/me/rental/bikes/{bikeNo}/signature-mismatch-reports` | 시민 본인(시민 앱) | F-RNT-17 서명 불일치 보고 집계 | 대여 요청 번호나 임시잠금 해제 요청 번호(같은 번호의 보고는 한 번) |
| [API-RNT-06](#api-rnt-06) | 지역 | GET | `/me/rental/rent-requests/{rentRequestId}` | 시민 본인 | F-RNT-02 대여 결과 확인 | 없음 |
| [API-RNT-07](#api-rnt-07) | 지역 | POST | `/me/rental/rentals/{rentalId}/temp-unlock-tickets` | 시민 본인 | F-RNT-04 임시잠금 해제(예비 경로 시도권 발급) | 없음(새 발급이 앞의 것을 대체) |
| [API-RNT-08](#api-rnt-08) | 지역 | POST | `/me/rental/temp-unlock-requests/{unlockRequestId}/approvals` | 시민 본인 | F-RNT-04 임시잠금 해제(예비 경로 승인) | 임시잠금 해제 요청 번호 + 단말 난수 |
| [API-RNT-09](#api-rnt-09) | 지역 | GET | `/me/rental/rentals/{rentalId}` | 시민 본인 | F-RNT-10 진행 중 대여 조회 | 없음 |
| [API-RNT-10](#api-rnt-10) | 지역 | GET | `/me/rental/rides/{rideId}` | 시민 본인 | F-RNT-11 이용 내역 조회(상세, 조회 전환 전) | 없음 |
| [API-RNT-11](#api-rnt-11) | 지역 | POST | `/device/rental/bikes/{bikeNo}/events` | 자전거 단말(가상 단말 포함) | F-RNT-16 단말 메시지 수신(사건 기록) | 단말 공개키 + 사건 순번 |
| [API-RNT-12](#api-rnt-12) | 지역 | POST | `/device/rental/bikes/{bikeNo}/status-reports` | 자전거 단말(가상 단말 포함) | F-RNT-16 단말 메시지 수신(상태 보고) | 없음(마지막 값만 남김). 실린 사건은 단말 공개키 + 사건 순번 |
| [API-RNT-13](#api-rnt-13) | 지역 | GET | `/admin/rental/rentals` · `/central/rental/rentals` | 지자체 MASTER·GENERAL, 중앙 MASTER·GENERAL | F-RNT-12 대여·반납 내역 조회(목록) | 없음 |
| [API-RNT-14](#api-rnt-14) | 지역 | GET | `/admin/rental/rentals/{rentalId}` · `/central/rental/rentals/{rentalId}` | 같음 | F-RNT-12 대여·반납 내역 조회(상세) | 없음 |
| [API-RNT-15](#api-rnt-15) | 지역 | GET | `/admin/rental/bikes` · `/central/rental/bikes` | 같음 | F-RNT-13 자전거 목록·상태 이력 조회(목록) | 없음 |
| [API-RNT-16](#api-rnt-16) | 지역 | GET | `/admin/rental/bikes/{bikeNo}/usage-histories` · `/central/rental/bikes/{bikeNo}/usage-histories` | 같음 | F-RNT-13 자전거 목록·상태 이력 조회(이력) | 없음 |
| [API-RNT-17](#api-rnt-17) | 지역 | GET | `/admin/rental/unrecovered-bikes` · `/central/rental/unrecovered-bikes` | 같음 | F-RNT-14 도난·분실 목록 조회 | 없음 |
| [API-RNT-18](#api-rnt-18) | 지역 | GET | `/admin/rental/exceptions` · `/central/rental/exceptions` | 지자체 MASTER·GENERAL. 운영 종료 지자체는 중앙 MASTER | F-RNT-15 관리자 예외 목록 | 없음 |
| [API-RNT-19](#api-rnt-19) | 지역 | POST | `/admin/rental/anomalies/{anomalyId}/closures` · `/central/rental/anomalies/{anomalyId}/closures` | 같음 | F-RNT-15 관리자 예외 목록(이상 건 확인 후 닫기) | 이상 건 번호(처리 상태 조건부 갱신) |
| [API-RNT-20](#api-rnt-20) | 지역 | POST | `/admin/rental/anomalies/{anomalyId}/fee-confirmations` · `/central/rental/anomalies/{anomalyId}/fee-confirmations` | 지자체 MASTER. 운영 종료 지자체는 중앙 MASTER | F-RNT-15 관리자 예외 목록(요금 항목 없음 처리) | 이상 건 번호(미확정일 때만 확정) |
| [API-RNT-21](#api-rnt-21) | 지역 | POST | `/admin/rental/rent-requests/{rentRequestId}/decisions` · `/central/rental/rent-requests/{rentRequestId}/decisions` | 지자체 MASTER·GENERAL. 운영 종료 지자체는 중앙 MASTER | F-RNT-08 결과 확인 중 대여 요청 처리 | 대여 요청 번호(해제 대기일 때만 처리) |
| [API-RNT-22](#api-rnt-22) | 지역 | POST | `/admin/rental/bikes/{bikeNo}/findings` | 지자체 MASTER·GENERAL | F-RNT-09 발견 처리 | 자전거 식별번호(미회수일 때만 처리) |
| [API-RNT-23](#api-rnt-23) | 중앙 | GET | `/me/rental-history/current-slot` | 시민 본인(시민 앱) | F-RNT-33 이용자 선점 자리와 반영 대기 요금 제공(중앙)(진행 중 대여 위치) | 없음 |
| [API-RNT-24](#api-rnt-24) | 중앙 | GET | `/me/rental-history/rides` | 시민 본인 | F-RNT-11 이용 내역 조회(목록) | 없음 |
| [API-RNT-25](#api-rnt-25) | 중앙 | GET | `/me/rental-history/rides/{rideId}` | 시민 본인 | F-RNT-11 이용 내역 조회(상세, 조회 전환 후) | 없음 |
| [API-RNT-26](#api-rnt-26) | 중앙 | GET | `/admin/rental-history/rentals` · `/central/rental-history/rentals` | 지자체 MASTER·GENERAL, 중앙 MASTER·GENERAL | F-RNT-12 대여·반납 내역 조회(목록, 조회 전환 후) | 없음 |
| [API-RNT-27](#api-rnt-27) | 중앙 | GET | `/admin/rental-history/rentals/{rideId}` · `/central/rental-history/rentals/{rideId}` | 같음 | F-RNT-12 대여·반납 내역 조회(상세, 조회 전환 후) | 없음 |

### 내부 API

| 번호 | 배포 | 메서드 | 경로 | 호출자 | 기능 | 멱등 키 |
|---|---|---|---|---|---|---|
| [API-RNT-28](#api-rnt-28) | 지역 | POST | `/internal/rental/user-reports/unlock-failures` | 같은 지역 report | F-RNT-05 잠금 해제 실패 신고 반영 | 신고 번호 |
| [API-RNT-29](#api-rnt-29) | 지역 | POST | `/internal/rental/user-reports/return-failures` | 같은 지역 report | F-RNT-06 반납 확인 실패 신고 반영 | 신고 번호 |
| [API-RNT-30](#api-rnt-30) | 지역 | POST | `/internal/rental/user-reports/{reportId}/resolutions` | 같은 지역 report | F-RNT-07 신고 처리 반영 | 결정 이력 번호 |
| [API-RNT-31](#api-rnt-31) | 지역 | POST | `/internal/rental/theft-reports` | 같은 지역 report | F-RNT-21 대여자 도난 신고 반영 | 신고 번호 |
| [API-RNT-32](#api-rnt-32) | 지역 | POST | `/internal/rental/bikes/{bikeNo}/breakdown-reports` | 같은 지역 report | F-RNT-25 고장 신고·미발견·위치 정정 반영(고장 신고) | 신고 번호 |
| [API-RNT-33](#api-rnt-33) | 지역 | POST | `/internal/rental/bikes/{bikeNo}/site-checks` | 같은 지역 report | F-RNT-25 고장 신고·미발견·위치 정정 반영(미발견·위치 정정) | 결정 이력 번호 |
| [API-RNT-34](#api-rnt-34) | 지역 | POST | `/internal/rental/bikes/{bikeNo}/scans` | 같은 지역 field-ops | F-RNT-24 현장 작업 반영(수거·회수·거치·센터 상차·센터 하차) | 스캔 고유값 |
| [API-RNT-35](#api-rnt-35) | 지역 | POST | `/internal/rental/bikes/{bikeNo}/center-intakes` | 같은 지역 field-ops | F-RNT-24 현장 작업 반영(정비센터 입고) | 입고 번호 |
| [API-RNT-36](#api-rnt-36) | 지역 | POST | `/internal/rental/bikes/{bikeNo}/recovery-failures` | 같은 지역 field-ops | F-RNT-24 현장 작업 반영(회수 실패 신고) | 보고 번호 |
| [API-RNT-37](#api-rnt-37) | 지역 | POST | `/internal/rental/bikes/{bikeNo}/field-faults` | 같은 지역 field-ops | F-RNT-24 현장 작업 반영(작업 중 고장 발견) | 스캔 고유값 |
| [API-RNT-38](#api-rnt-38) | 지역 | POST | `/internal/rental/bikes/{bikeNo}/repair-completions` | 같은 지역 bike | F-RNT-24 현장 작업 반영(센터 정비 완료) | 정비 번호 |
| [API-RNT-39](#api-rnt-39) | 지역 | GET | `/internal/rental/field-status` | 같은 지역 field-ops | F-RNT-31 현장 현황 조회 | 없음 |
| [API-RNT-40](#api-rnt-40) | 지역 | GET | `/internal/rental/daily-rentals/counts` | statistics | F-RNT-32 날짜별 대여 집계 조회(건수 대조) | 없음 |
| [API-RNT-41](#api-rnt-41) | 지역 | GET | `/internal/rental/daily-rentals` | statistics, mileage | F-RNT-32 날짜별 대여 집계 조회(다시 집계·적립 대조·정정 재전송 대조) | 없음 |
| [API-RNT-42](#api-rnt-42) | 지역 | GET | `/internal/rental/daily-rentals/unused-fixes` | statistics | F-RNT-32 날짜별 대여 집계 조회(미이용 정정 대조) | 없음 |
| [API-RNT-43](#api-rnt-43) | 지역 | GET | `/internal/rental/remaining-rentals` | tenant | F-RNT-29 정리 전 남은 대여 수 조회 | 없음 |
| [API-RNT-44](#api-rnt-44) | 지역 | POST | `/internal/rental/migrated-rentals` | 같은 지역 integration | F-RNT-35 이관된 과거 대여 저장(저장) | 반영 요청 번호, 원본(기존 기관 식별값 + 기존 대여 번호) |
| [API-RNT-45](#api-rnt-45) | 지역 | POST | `/internal/rental/migrated-rentals/result-queries` | 같은 지역 integration, 중앙 tenant | F-RNT-35 이관된 과거 대여 저장(저장 결과 조회) | 없음 · 조회 전용 |
| [API-RNT-46](#api-rnt-46) | 지역 | POST | `/internal/rental/recovery-resends` | 중앙 rental | F-RNT-33 이용자 선점 자리와 반영 대기 요금 제공(중앙)(다른 지역 건 복구의 재전송 요청) | 없음(한 대여에 1분에 한 번(안)) |
| [API-RNT-47](#api-rnt-47) | 중앙 | GET | `/internal/rental-history/slots/{userId}` | 지역 rental | F-RNT-33 이용자 선점 자리와 반영 대기 요금 제공(중앙)(대여 가능 조회) | 없음 |
| [API-RNT-48](#api-rnt-48) | 중앙 | POST | `/internal/rental-history/slots/{userId}/occupations` | 지역 rental | F-RNT-33 이용자 선점 자리와 반영 대기 요금 제공(중앙)(자리 잡기) | 대여 요청 번호 |
| [API-RNT-49](#api-rnt-49) | 중앙 | POST | `/internal/rental-history/slots/{userId}/reoccupations` | 지역 rental | F-RNT-33 이용자 선점 자리와 반영 대기 요금 제공(중앙)(자리 다시 잡기) | 대여 요청 번호 + 자리 차수 |
| [API-RNT-50](#api-rnt-50) | 중앙 | POST | `/internal/rental-history/recovery-requests` | 지역 rental | F-RNT-33 이용자 선점 자리와 반영 대기 요금 제공(중앙)(다른 지역 건 복구) | 없음(접수만 함) |
| [API-RNT-51](#api-rnt-51) | 중앙 | POST | `/internal/rental-history/withdrawal-locks` | account | F-RNT-27 탈퇴 잠금 | 회원 번호 + 탈퇴 요청 번호 |
| [API-RNT-52](#api-rnt-52) | 중앙 | POST | `/internal/rental-history/handovers/{prevTenantId}/rides` | 지역 rental(운영 작업) | F-RNT-34 중앙 이용 내역 반영(중앙)(철거 전 상세 보존) | 대여 번호 또는 이력 번호(같은 번호는 합침. 1.2의 예외) |
| [API-RNT-53](#api-rnt-53) | 중앙 | POST | `/internal/rental-history/handovers/{prevTenantId}/verifications` | 지역 rental(운영 작업) | F-RNT-34 중앙 이용 내역 반영(중앙)(인수 검증 기록) | 이전 지자체 번호 + 종료 적용 번호 + 검증 차수(확정하기 전의 묶음은 이어 붙임. 1.2의 예외) |
| [API-RNT-54](#api-rnt-54) | 중앙 | POST | `/internal/rental-history/handovers/{prevTenantId}/switches` | 지역 rental(운영 작업) | F-RNT-34 중앙 이용 내역 반영(중앙)(조회 전환 기록) | 이전 지자체 번호 + 종료 적용 번호 + 검증 차수 + `action`(1.2의 예외) |
| [API-RNT-55](#api-rnt-55) | 중앙 | GET | `/internal/rental-history/handovers/{prevTenantId}` | tenant | F-RNT-34 중앙 이용 내역 반영(중앙)(인수 검증 결과 조회) | 없음 |

### 1.1 HTTP 요청이 없는 기능

스케줄은 ShedLock으로 한 pod만 실행합니다([공통 규격 10장](../공통_API·DB규격.md#10-공통-테이블) `shedlock`). 잠금이 풀린 뒤 다시 돌아도 조건부 갱신이 1건 성공한 pod만 같은 트랜잭션에서 상태 변경과 이벤트·알림 기록을 확정합니다(D-RNT-140).

| 기능 | 배포 | 시작 계기·주기 | 복수 pod에서 한 번만 되게 하는 방법 |
|---|---|---|---|
| F-RNT-18 연체·도난 전환 | 지역 | 스케줄 1분 | `rental.status` 조건부 갱신, 알림은 `notice_sent`의 원인 번호 유일 제약 |
| F-RNT-19 결과 확인 중 관리자 이관 | 지역 | 스케줄 1분 | `rent_request`의 이관 시각이 비어 있을 때만 갱신, 마감 실패는 `status = 'PENDING_UNLOCK'` 조건부 갱신 |
| F-RNT-20 단말 상태 감시 | 지역 | 스케줄(신호 끊김 1분, 지자체 통신 장애·LTE 이상 5분, 반영되지 않은 요청 1분, 비콘 이상 의심 10분, 단말 비콘 인식 이상 하루 1회 03:00(안, 설정 키 `moduta.rental.beacon-scan-fault-cron`)) | 이용 상태 조건부 갱신, 활성 지정 유일 제약(`uq_restr_active`), 진행 중 장애 한 건(`uq_outage_open`), LTE 음영 의심은 `dedupe_key`(대여소 + 날짜), 다시 보내기와 운영 경보는 `next_send_at`을 조건에 넣은 갱신, 비콘 점검은 대여소 + 기준일(`pk_beacon_check_notice`), 비콘 이상 의심은 `dedupe_key`(대여소 + 이상 종류 + 기준일), 단말 비콘 인식 이상은 `dedupe_key`(자전거 + 날짜) |
| F-RNT-22 요금 처리 결과 반영 | 지역 | EV-BIL-01 수신. E3은 스케줄 1분 두 개(다시 보내기, 반영 지연 확인) | `rental_fee`의 처리 결과 조건부 갱신, 다시 보내기는 `next_send_at`을 조건에 넣은 갱신, 이상 건은 `dedupe_key`, ROOT 운영 알림은 확인을 한 번에 하나씩 하게 하는 잠금과 `delay_alerted_at`(D-RNT-231) |
| F-RNT-26 사본 갱신·대조 | 지역 | EV-BIK-01·EV-STN-01·EV-POL-01·EV-POL-03 수신. 대조는 하루 1회(운영 정책은 1시간마다(안)) | 버전·변경 순서가 클 때만 반영, 대조 실행은 `uq_recon_slot`(대상 + 기준일 + 회차) |
| F-RNT-27 탈퇴 잠금(해제·확정) | 중앙·지역 | EV-ACC-03·EV-ACC-04 수신 | 중앙은 `withdrawal_lock` 상태 조건, 지역은 `pk_withdrawal_done` |
| F-RNT-28 지자체 상태 변경 반영 | 지역 | EV-TNT-02 수신. 적용 확정 지연 확인은 스케줄 1분(안) | 예정은 최신 변경 번호, 현재 상태는 현재 적용 번호가 클 때만 각각 반영, 지연 확인은 `schedule_asked_at`이 비어 있을 때만 갱신, 알림은 `notified_applied_no` |
| F-RNT-30 대여소별 재고 다시 보내기 | 지역 | 스케줄 1시간마다(안) | `station_stock` 행 잠금, `recounted_at`을 조건에 넣은 갱신. 두 번 보내져도 받는 쪽 결과가 같음(D-RNT-155) |
| F-RNT-33 이용자 선점 자리와 반영 대기 요금 제공(중앙)(자리 해제·요금 정정·요금 처리 결과) | 중앙 | EV-RNT-11·EV-RNT-02·EV-BIL-01 수신. 다른 지역 건 복구의 재전송 요청은 접수 응답 뒤 별도 실행 | `pk_slot_release`, `user_slot` 조건부 갱신, 반영 차수 비교 |
| F-RNT-34 중앙 이용 내역 반영(중앙) | 중앙 | EV-RNT-03·EV-RNT-02·EV-RNT-12·EV-ACC-04 수신 | `pk_ride_history`, 차수가 클 때만 갱신 |
| EV-RNT-04 장기 미회수 변경 다시 보내기 | 지역 | 스케줄 1분. 회수 실패 신고를 반영한 시각에서 10분, 1시간, 1일, 2일, 3일(안) 뒤(0.6). 지난 회차는 건너뜀 | `bike_usage.long_resend_at`을 조건에 넣은 갱신. 같은 변경 차수라 받는 쪽이 한 번만 반영 |
| 정리 배치 | 지역·중앙 | 하루 1회 | 지난 시각과 대여·신고의 지금 상태만 보고 지우므로 두 번 돌아도 결과가 같음(Rent ERD 6장) |
| 인수 검증에서 남은 묶음 삭제 | 중앙 | 스케줄 하루 1회 04:40(안)(F-RNT-34) | 받은 지 1일(안)이 지난 행만 지우므로 두 번 돌아도 결과가 같음(Rent ERD 6장) |
| 철거 전 상세 보존 | 지역 | 정리 완료 뒤 담당자가 운영 작업으로 한 번씩 실행(F-RNT-34) | 중앙이 같은 번호의 재전송을 합침(API-RNT-52) |

**철거 전 운영 작업(D-RNT-229).** 지역 rental과 같은 이미지에서 아래처럼 한 번 돌리는 Job입니다. 업무용 서비스 계정, Secret, 환경 변수를 지역 rental과 똑같이 넣습니다. 이벤트 수신, 아웃박스 발송, 주기 작업은 켜지 않습니다. 끝까지 하지 못했거나 인자가 틀리면 0이 아닌 종료 코드로 끝납니다. 자동으로 다시 시작하지 않게 둡니다.

```bash
java -cp "BOOT-INF/classes:BOOT-INF/lib/*" com.moduta.rental.regional.RideHandoverApplication --action=PRESERVE --operator-id={담당자 계정 번호}
```

| `--action` | 하는 일 | 함께 넣는 값 |
|---|---|---|
| `PRESERVE` | 상세를 모두 넘기고(API-RNT-52) 검증함(API-RNT-53). 확정한 차수와 통과 여부를 보여 줌 | `--operator-id` |
| `SWITCH` | 그 차수로 조회 전환을 기록함(API-RNT-54) | `--operator-id`, `--verify-round` |
| `INVALIDATE` | 그 차수의 검증을 무효로 하고 전환을 되돌림(API-RNT-54) | `--operator-id`, `--verify-round` |

검증한 뒤 전환하기 전에 늦은 잠금 기록으로 원본이 정정될 수 있습니다. 중앙 rental은 원본이 바뀐 것을 알지 못하므로, 담당자는 `SWITCH`를 실행하기 직전에 `PRESERVE`를 한 번 더 실행하고 그때 보여 준 차수로 전환합니다. 다시 실행하면 정정된 상세도 모두 다시 반영합니다.

### 1.2 요청과 응답의 공통 기준

- 응답 형식과 HTTP 상태는 공통 규격 6장을 따릅니다. 단건은 `data`, 목록은 `data` 배열과 `page`(`nextCursor`, `size`)입니다. 결과가 없어도 200과 빈 배열을 줍니다.
- 외부 API는 Gateway가 붙인 신뢰 헤더(`X-Tenant-ID`, `X-User-ID`, `X-User-Role`, `X-User-Tenant-ID`, `X-Session-ID`, `X-Request-ID`)를 씁니다. 아래 요청 표에는 적지 않습니다. 로그인과 역할은 Gateway가, 본인 데이터인지와 자원의 소속 지자체는 rental이 확인합니다. 세션 없음·만료 401, 역할 위반 403, 없는 지자체 404(`GWY_TENANT_NOT_FOUND`), 철거된 지자체 410(`GWY_TENANT_REMOVED`), 사전 조회 한도 초과 429는 Gateway가 답합니다(Gateway D-GWY-14, NF-RNT-06).
- 지역 rental의 시민 요청은 자전거 식별번호·대여 요청 번호·대여 번호의 앞 3자리로 대상 지자체가 정해집니다(D-RNT-68). 경로의 번호 앞자리가 `X-Tenant-ID`와 다르면 `RNT_TENANT_MISMATCH`로 거절합니다. API-RNT-05·07·08·09는 앞자리를 따로 보지 않고 이 지역에 없는 번호로 보아, 본인 것이 아닐 때와 같이 답합니다(API-RNT-05는 403 `RNT_NOT_OWNER`, API-RNT-07·08은 404, API-RNT-09는 `data: null`). 이 API들의 경로 번호는 Gateway가 먼저 대조합니다([RT-GWY-04·05](../gateway/Gateway_API명세서.md#rt-gwy-04)).
- `/central/rental/...`은 중앙 관리자가 고른 지자체의 지역 rental로 갑니다. 여러 지자체를 함께 보려면 화면이 지자체마다 요청해 모읍니다. 조합 API를 두지 않습니다(D-RNT-145).
- 내부 API는 `X-Internal-Service`, `X-Internal-Token`, `X-Request-ID`가 필수이고, 지역 rental을 부를 때는 `X-Tenant-ID`도 필수입니다. 아래 요청 표에는 적지 않습니다. 인증 실패는 401 `RNT_INTERNAL_AUTH_REQUIRED`, 허용하지 않은 호출 서비스는 403 `RNT_ACCESS_DENIED`, 다른 지자체는 403 `RNT_TENANT_MISMATCH`입니다. 부르는 쪽의 처리가 달라 둘을 나눕니다. report는 두 403 가운데 `RNT_TENANT_MISMATCH`만 확정 거절로 저장하고(Report API 명세서 3.4), `RNT_ACCESS_DENIED`는 결과를 모르는 것으로 보아 같은 번호로 다시 보냅니다.
- 데이터를 바꾸는 내부 API는 `Idempotency-Key` 헤더에 1장 목록의 업무 번호와 같은 값을 넣습니다. rental은 본문의 업무 번호로 중복을 판정하고, 같은 번호가 같은 내용으로 다시 오면 처음 결과를 돌려줍니다. 같은 번호인데 내용이 다르면 409 `RNT_REQUEST_CONFLICT`입니다. 부르는 쪽이 저장했다가 다시 보내도 같은 내용으로 보도록, 시각은 마이크로초로, 신고 위치는 소수점 7자리로 반올림해 비교하고, 세션 종료 증거는 JSON의 키 순서와 상관없이 `signedPayload`와 `signature`의 값을 비교합니다(D-RNT-195·234, 종류마다 비교하는 값은 Rent ERD 3.21). 고정하는 것은 확정된 결과(성공, 최종 거절)뿐이고, '나중에 다시'에 해당하는 응답(503, 이 문서에서 '다시 판정'이라고 적은 것)은 같은 번호로 다시 오면 그때 상태로 다시 판정합니다(공통 규격 3장). 예외는 세 개입니다. API-RNT-52는 다시 온 건을 거절하지 않고 합칩니다. API-RNT-53은 확정하기 전에 같은 번호로 온 묶음을 이어 붙이고, 확정한 뒤에는 `baseAt`과 `sourceCount`만 비교합니다. API-RNT-54는 처음 결과가 아니라 그 차수의 지금 상태로 답합니다. 이 세 API는 `Idempotency-Key` 헤더를 받지 않습니다. 대여 번호와, 이전 지자체 번호·종료 적용 번호·검증 차수의 유일 제약으로 중복을 막기 때문입니다(공통 규격 3장).
- 제한 시간은 3초입니다. 지역 rental이 첫 승인에서 중앙 rental을 부르는 API-RNT-48은 1초(안)입니다(0.5). 운영 작업이 부르는 API-RNT-53은 30초(안)입니다(D-RNT-209).
- 운영 작업이 부르는 API-RNT-52~54는 응답이 없거나 5xx면 운영 작업이 30초(안) 간격으로 2번(안)까지 다시 보냅니다. 공통 client의 자동 재시도는 간격 없이 바로 다시 부르므로 쓰지 않습니다(0회). 그래도 실패하면 작업을 실패로 끝내 담당자에게 보이고, 담당자가 다시 실행합니다(D-RNT-209).
- ID는 문자열, 금액은 정수(원), 차수·순번·버전은 JSON 정수, 시각은 ISO 8601 한국 시간대입니다. 대여 요청 번호(= 대여 번호), 임시잠금 해제 요청 번호, 이관 대여의 이력 번호는 `{지자체 번호}-{UUIDv7}` 40자입니다.
- 상태와 코드 값은 Rent ERD의 값입니다. 자주 쓰는 값은 아래와 같습니다.

| 값 | 코드 |
|---|---|
| 자전거 이용 상태 `usageStatus` | `UNPLACED` 미배치, `IDLE` 대기, `RENT_PENDING` 대여 처리 중, `RIDING` 대여 중, `TEMP_LOCKED` 임시잠금, `IN_TRANSIT` 운송 중, `IN_REPAIR` 정비 중, `UNRECOVERED` 미회수 |
| 회수 사유 `unrecoveredReason` | `THEFT` 도난, `LOST` 분실, `UNLOCK_FAIL` 해제 실패 |
| 분실 원인 `lostCause` | `AUTO` 자동 분실, `NOT_FOUND` 미발견, `RECOVERY_FAIL` 회수 실패 |
| 대여 요청 상태 `status` | `PENDING_UNLOCK` 해제 대기, `CONFIRMED` 대여 확정, `FAILED` 실패 |
| 대여 상태 `status` | `RIDING` 이용 중, `OVERDUE` 연체, `ENDED` 종료 |
| 종료 사유 `endReason` | `RETURNED` 반납, `ADMIN_RETURN` 관리자 반납 보정, `THEFT_CONVERTED` 도난 전환, `THEFT_REPORTED` 대여자 도난 신고, `ADMIN_CLOSED` 관리자 종료 보정 |
| 정정 원인 `correctionCause` | `EVIDENCE_RETURN` 늦게 온 단말 잠금 기록(종료 사유가 `RETURNED`면 도난 전환 뒤 반납 증거, `ADMIN_RETURN`이면 관리자 반납 보정 뒤 잠금 기록), `REPORT_RETURN` 관리자 반납 보정, `REPORT_NO_CHARGE` 요금 없이 종료, `REPORT_END` 종료 후 점검(종료 시각은 S3의 관리자 보정의 종료 시각), 늦게 도착한 도난 신고(신고 시각 종료) |
| 사용 제한 사유 `reasonType` | `BREAKDOWN_REPORT` 고장 신고, `FIELD_FAULT` 현장 고장, `BAD_SIGNATURE` 서명 불일치, `COMM_FAULT` 통신 이상, `POST_RIDE_CHECK` 종료 후 점검, `UNRECOVERED` 미회수 전환, `LTE_FAULT` LTE 이상(이것만 단말 확인 필요) |
| 대여소 운영 상태 | `WAIT_INSTALL` 설치 대기, `OPERATING` 운영, `PAUSED` 일시 중지, `CLOSED` 폐쇄([Station API 명세서](../station/Station_API명세서.md)의 값) |
| 이용자 신고 | 종류 `UNLOCK_FAIL`, `RETURN_FAIL` / 상태 `RECEIVED` 접수, `FIXED` 보정 완료, `CLOSED` 종료 / 처리 방식 `RETURN_FIX` 반납 보정, `NO_CHARGE_END` 요금 없이 종료, `END_AND_CHECK` 종료 후 점검, `NO_FIX` 보정 없이 종료 |

### 1.3 단말이 서명한 값

단말과 주고받는 값(기능명세서 부록 B.1)은 서명 대상 바이트를 그대로 옮겨야 서명을 확인할 수 있습니다. simulator의 가상 단말 API도 같은 한 쌍을 주며, 앱은 두 문자열을 바꾸지 않고 그대로 보냅니다. API에서는 서명 대상(`signedPayload`)과 서명(`signature`, Ed25519 64바이트)을 각각 Base64 문자열로 싣습니다. 서명 대상은 UTF-8 JSON이고(봉인된 사건 기록만 암호문), 푼 뒤의 항목은 아래와 같습니다. 받는 쪽은 JSON을 다시 만들지 않고 `signedPayload`를 푼 바이트로 서명을 확인합니다. 서버가 서명하는 허가 토큰과 허가값도 같은 방식으로 내려 줍니다. 모든 Base64는 줄바꿈 없는 표준 Base64이고 패딩을 둡니다. 값이 없는 항목은 표에 '없음'이라고 적은 것만 빼고 나머지는 null로 둡니다.

| 값 | 푼 뒤의 항목 |
|---|---|
| 허가 토큰 `permitToken` | `formatVersion`, `purpose`(`RENT` 대여 요청, `TEMP_UNLOCK` 임시잠금 해제, `STATUS_CHECK` 상태 확인), `bikeNo`, `requestId`, `issueNo`(발급 번호, JSON 정수), `serverKeyId`(그 지자체의 서버 서명 키 ID. `rnt-{지자체 번호}-sign-{yyyymm}-v{n}`, D-RNT-174). 시각과 이용자는 담지 않음 |
| 단말 응답 `deviceResponse` | `purpose`, `bikeNo`, `requestId`, `issueNo`, `deviceNonce`(단말 난수. 16~64바이트의 Base64. 상태 확인이거나 이미 해제를 실행한 요청이면 없음, D-RNT-173), `ephemeralPublicKey`(단말 임시 공개키. X25519 32바이트의 Base64 44자. `deviceNonce`가 있을 때만, D-RNT-171), `lockState`(`LOCKED`, `OPEN`), `hasSession`, `recentEvents[]`(지금 답하는 요청의 최근 해제·잠금 기록, 아래 사건과 같은 항목. 다른 요청이나 이전 대여의 사건은 담지 않고 봉인된 사건 기록으로만 전달함(Simulator D-SIM-39). rental이 이미 확인해 단말이 원문을 지운 해제 사건은 `content.deviceNonce`가 null이고, 그 뒤 재부팅했으면 `elapsedMs`도 null), `bootNo`, `elapsedMs`. 세션 종료 증거(세션 키 요청에 답한 단말 응답, [Simulator API-SIM-15](../simulator/Simulator_API명세서.md#api-sim-15))는 허가 토큰 없이 만든 응답이라 `issueNo`, `deviceNonce`, `ephemeralPublicKey`를 생략하고 서명 대상에도 넣지 않음. 이때 `purpose`는 `SESSION_END`, `requestId`는 그 세션을 만든 허가값의 `requestId`(대여로 만든 세션이면 대여 요청 번호, 임시잠금 해제 승인으로 만든 세션이면 임시잠금 해제 요청 번호). rental은 `recentEvents[]`의 `SESSION_END` 사건에 담긴 `rentalId`로 소속을 확인함(D-RNT-165) |
| 허가값 `permit` | `purpose`, `bikeNo`, `rentalId`, `requestId`, `deviceNonce`, `sessionKeyEnc`(단말 임시 공개키로 암호화한 세션 키. Base64 108자, 아래 암호화 규칙), `sessionValidSeconds`(세션 유효 시간), `ackSeq`(확인 순번), `serverKeyId` |
| 사건 `event` | `eventSeq`, `eventType`, `rentalId`, `requestId`, `bootNo`, `elapsedMs`, `content` |
| 미실행 증명 `notExecutedProof` | 단말이 한 허가값을 만료로 실행하지 않았다고 서명한 거절(R-RNT-05 1번). `purpose`, `bikeNo`, `requestId`, `deviceNonce`(그 허가값의 단말 난수), `permitRef`(발급했던 그 허가값의 `permit.signature` Base64 문자열 그대로, 88자), `bootNo`, `elapsedMs`. rental은 요청 번호·단말 난수·`permitRef`가 발급한 허가값과 모두 같을 때만 증명으로 받음(D-RNT-165) |
| 봉인된 사건 기록 `sealedRecords` | 그 지자체의 서버 봉인 공개키로 암호화한 미전송 사건 묶음(아래 암호화 규칙). `signedPayload`를 푼 바이트가 암호문이고 단말은 이 암호문에 서명함. 열면 `{"events":[…]}`이고 각 사건은 API-RNT-11의 `events[]`와 같은 `signedPayload`·`signature` 한 쌍 |

| 사건 종류 `eventType` | `content` |
|---|---|
| `UNLOCK_EXEC` 해제 실행 | `purpose`, `deviceNonce` |
| `UNLOCK_RESULT` 해제 결과 | `purpose`, `result`(`OPEN_CONFIRMED` 열림 확인, `SENSOR_ERROR` 센서 오류), `deviceNonce` |
| `TEMP_UNLOCK` 임시잠금 해제(세션 키) | `result`(`OPEN_CONFIRMED`, `SENSOR_ERROR`) |
| `LOCK_RESULT` 잠금 결과 | `isLeverLocked`(거짓이면 잠금 미완료), `isSessionDiscarded`, `beacon`(자기 지자체 대표 비콘의 `tenantId`, `beaconId`, `rssi`(−127~20)), `otherBeacon`(다른 지자체 안내용 한 쌍, 없으면 null), `gps[]`(최근 5개까지의 `latitude`, `longitude`, `horizontalErrorM`) |
| `SESSION_END` 세션 종료 | `reason`(`APP_REQUEST` 앱이 세션 종료를 요청함. 값은 이 하나, D-RNT-165) |

`beaconId`는 Station이 정한 고정 비콘 번호입니다([Station API 명세서](../station/Station_API명세서.md) 1장). 장치 번호에는 한글도 올 수 있습니다.

`requestId`는 해제 실행과 해제 결과에만 있고 다른 사건은 null입니다. `rentalId`는 대여 없이 잠근 잠금 결과에서만 null입니다.

**암호화 규칙(D-RNT-170).** `sessionKeyEnc`와 `sealedRecords`는 [HPKE(RFC 9180)](https://www.rfc-editor.org/rfc/rfc9180) 기본 방식(mode_base)으로 한 번만 암호화합니다. 조합은 DHKEM(X25519, HKDF-SHA256) `0x0020`, HKDF-SHA256 `0x0001`, AES-256-GCM `0x0002`입니다.

| 항목 | `sessionKeyEnc` | `sealedRecords` |
|---|---|---|
| 암호화하는 쪽 → 여는 쪽 | rental → 단말 | 단말 → rental |
| 받는 공개키 | 단말 응답의 `ephemeralPublicKey` | 그 지자체의 서버 봉인 공개키([API-SIM-02](../simulator/Simulator_API명세서.md#api-sim-02)) |
| 평문 | 세션 키 32바이트 | `{"events":[…]}`의 UTF-8 JSON |
| `info` | UTF-8 `MODUTA-SESSION-KEY-V1` | UTF-8 `MODUTA-SEALED-RECORDS-V1` |
| `aad` | UTF-8 `{bikeNo}` + LF + `{requestId}` + LF + `{deviceNonce}` | UTF-8 `{bikeNo}` |
| 결과 바이트 | 송신 임시 공개키 32바이트 + 암호문 48바이트(인증 태그 16바이트 포함) | 송신 임시 공개키 32바이트 + 암호문(평문 길이 + 16바이트) |
| 싣는 곳 | Base64 108자 문자열 | Base64로 `signedPayload`에 |

- `aad`에는 서명 대상에 적힌 문자열을 그대로 씁니다. `deviceNonce`도 Base64 문자열 그대로입니다. LF는 `0x0A` 한 바이트입니다.
- 받는 쪽은 서명을 먼저 확인하고 엽니다. `sealedRecords`에는 키 ID가 없으므로 봉인 키 교체 중에는 rental이 새 개인키, 옛 개인키 순서로 엽니다(D-RNT-172). 모두 열리지 않으면 그 묶음을 버리고 이상 건을 남깁니다(S2 E2).
- rental은 승인을 받으면 자전거를 선점하기 전에 `ephemeralPublicKey`로 암호화할 수 있는지 먼저 확인합니다. 길이가 맞아도 키 교환 결과가 모두 0이 되는 값(예: 32바이트가 모두 0)은 쓸 수 없습니다(RFC 9180 7.1.4). 쓸 수 없으면 400 `RNT_DEVICE_RESPONSE_INVALID`입니다(F-RNT-01 E9, F-RNT-04 E6). 이미 해제를 실행한 요청의 응답에는 이 확인을 하지 않습니다(D-RNT-173).
- 같은 대여 요청이나 임시잠금 해제 요청으로 다시 승인하면 세션 키는 처음 것을 쓰고 `sessionKeyEnc`만 새 임시 공개키로 다시 만듭니다(D-RNT-171).

**샘플.** 위 값과 API-RNT-11·12의 요청·오류 응답은 [Rent_단말메시지_샘플.json](Rent_단말메시지_샘플.json)에 있습니다. 서명은 실제로 검증되고 암호문은 실제로 열립니다. rental과 simulator의 시험은 이 파일을 함께 씁니다. 키는 RFC 8032와 RFC 7748에 공개된 시험용 값이므로 배포에 쓰지 않습니다. 이 문서의 요청·응답 예시도 같은 값입니다.

<a id="api-rnt-01" name="api-rnt-01"></a>

## 2. 외부 API

### 지역 rental · 시민 앱

### 2.1 API-RNT-01 대여 사전 조회

- POST `/me/rental/rent-tickets` · F-RNT-01 자전거 대여(1~3단계, A5) · R-RNT-01, D-RNT-55·77·81·131·132·134·135
- 일반 세션의 시민 본인만 허용합니다. 이용자당 분당 10회 한도는 Gateway가 셉니다(D-RNT-77). 대여 자격 1~7번을 위에서부터 확인해 처음 걸린 사유 하나만 오류로 돌려줍니다. 중앙 rental(API-RNT-47)과 billing(API-BIL-20, 1초(안))에 묻고, 지자체는 지자체 상태 사본으로 봅니다. billing의 `rejectReason`을 오류 코드로 옮기는 대응은 3.29에 있습니다.
- 통과하면 대여 시도권(60초)을 저장하고 허가 토큰과 단말 공개키를 돌려줍니다. 같은 이용자의 앞 대여 시도권은 무효가 됩니다.
- 자전거가 대여 중·임시잠금이라서만 걸리면(A5) 오류가 아니라 200의 `result = STATUS_CHECK`로 답하고 상태 확인용 허가 토큰을 줍니다. 대여 시도권은 만들지 않습니다.
- 자리 해제·요금 확정의 유실 복구(E1), 거절한 사본 한 건 맞추기(E1·E2)는 응답과 따로 실행하고 이번 응답을 바꾸지 않습니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| body | bikeNo | string | Y | 자전거 식별번호(QR 또는 직접 입력) | `{지자체 번호}-{6자리}`. 앞 3자리가 `X-Tenant-ID`와 같아야 함 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.result | string | N | `ISSUED` 대여 시도권 발급, `STATUS_CHECK` 이전 대여가 끝나지 않은 자전거(A5. 정상 응답의 상태값으로 답하는 거절) |
| 200 | data.rentRequestId | string | Y | 대여 요청 번호. `STATUS_CHECK`면 null |
| 200 | data.attemptDeadlineAt | string | Y | 시도 마감(발급 + 60초). `STATUS_CHECK`면 토큰 만료 시각 |
| 200 | data.permitToken | object | N | 허가 토큰. `signedPayload`, `signature`(1.3). `STATUS_CHECK`면 용도가 상태 확인 |
| 200 | data.devicePublicKeys | string[] | N | 단말 공개키(Base64). 단말 교체 중이면 2개 |
| 200 | data.passId | string | Y | 이용권 번호(안내용) |
| 200 | data.rideMinutes | integer | Y | 1회 이용 시간(분, 안내용) |
| 200 | data.returnableTenantId | string | N | 반납할 수 있는 지자체 번호(자전거 소속 지자체) |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | RNT_INVALID_REQUEST | 식별번호 형식 오류 | 입력 검증 |
| 403 | RNT_TENANT_MISMATCH | 식별번호 앞자리가 대상 지자체와 다름 | 1.2 |
| 409 | RNT_SLOT_REQUEST_IN_PROGRESS | 자리에 이 지자체의 진행 중 대여 요청이 있음 | F-RNT-01 E1(자격 1번) |
| 409 | RNT_SLOT_RENTAL_IN_PROGRESS | 자리에 이 지자체의 진행 중 대여가 있음 | F-RNT-01 E1(자격 1번) |
| 409 | RNT_RETURN_PROCESSING | 자리를 차지한 것이 이 지자체에서 이미 끝난 대여 요청·대여이거나 신고로 자리를 비운 해제 대기 대여 요청(D-RNT-131) | F-RNT-01 E1(자격 1번) |
| 409 | RNT_SLOT_OCCUPIED_OTHER_TENANT | 자리를 다른 지자체의 대여 요청·대여가 차지함. 대여 요청인지 대여인지는 그 지역만 알므로 이 코드 하나로 답하고, 앱이 API-RNT-23으로 위치를 받아 그 지역의 화면을 보여 줌(D-RNT-161). 응답과 따로 복구를 요청함(API-RNT-50) | F-RNT-01 E1(자격 1번) |
| 409 | RNT_WITHDRAWAL_IN_PROGRESS | 탈퇴 처리 중(중앙 rental의 탈퇴 잠금, 또는 billing의 `WITHDRAWAL_IN_PROGRESS`) | F-RNT-01 E1(자격 1번) |
| 409 | RNT_FEE_PENDING | 반영 대기 요금이 있음 | F-RNT-01 E1(자격 2번) |
| 409 | RNT_BIKE_NOT_AVAILABLE | 이용 상태가 대기가 아니거나 운영 상태가 점검이거나 점검을 거는 요청한 사용 제한이 있음(대여 중·임시잠금만 걸린 경우는 200 `STATUS_CHECK`) | F-RNT-01 E1(자격 3번) |
| 409 | RNT_BIKE_DEVICE_CHECK | 단말 확인 필요(LTE 이상) | F-RNT-01 E1(자격 3번) |
| 409 | RNT_TENANT_NOT_RENTABLE | 지자체 상태 사본의 '대여 시작 가능'이 아니오(적용 시각이 지난 예정 포함) | F-RNT-01 E1(자격 4번) |
| 409 | RNT_POLICY_NOT_READY | 운영 정책 사본에 현재 버전이 없거나 그 버전에 도난 기준이 없음 | F-RNT-01 E1(자격 5번) |
| 409 | RNT_UNPAID_EXISTS | billing이 전국 미납으로 대여 제한 중(`ARREARS`)이라고 답함. 미납과 대여 제한은 사유 하나임(D-RNT-160) | F-RNT-01 E1(자격 6번) |
| 409 | RNT_PASS_REQUIRED | 이용권 없음·만료(`PASS_NOT_FOUND`, `PASS_EXPIRED`) | F-RNT-01 E1(자격 7번) |
| 409 | RNT_PASS_REFUNDING | 이용권 환불 중 | F-RNT-01 E1(자격 7번) |
| 404 | RNT_BIKE_NOT_FOUND | 자전거 사본에 없는 번호 | F-RNT-01 E2 |
| 409 | RNT_BIKE_DEVICE_NOT_LINKED | 단말 공개키 사본이 없음 | F-RNT-01 E2 |
| 503 | RNT_DEPENDENCY_UNAVAILABLE | 중앙 rental이나 billing이 응답하지 않음. 지자체 상태 사본이 없는데 tenant도 응답하지 않음 | F-RNT-01 E3 |

```http
POST /me/rental/rent-tickets HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
Content-Type: application/json

{"bikeNo":"001-000123"}
```

```json
{
  "data": {
    "result": "ISSUED",
    "rentRequestId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
    "attemptDeadlineAt": "2026-12-19T14:01:00+09:00",
    "permitToken": {
      "signedPayload": "eyJmb3JtYXRWZXJzaW9uIjoxLCJwdXJwb3NlIjoiUkVOVCIsImJpa2VObyI6IjAwMS0wMDAxMjMiLCJyZXF1ZXN0SWQiOiIwMDEtMDE5M2Q0ZTctMWRhMC03ZmE0LWE1MDEtZjRjN2IxNjMyMDAxIiwiaXNzdWVObyI6MSwic2VydmVyS2V5SWQiOiJybnQtMDAxLXNpZ24tMjAyNjEyLXYxIn0=",
      "signature": "KKdst06jkbWLhgrts0gPSJ8DNP2Nv/0aE+lYq2mr7AS2CRYIGP6UvHA9M+RwE1+eouBT8WIUgNZEe0VshBt9Aw=="
    },
    "devicePublicKeys": ["11qYAYKxCrfVS/7TyWQHOg7hcvPapiMlrwIaaPcHURo="],
    "passId": "0193d4e7-1da0-7fa4-a501-f4c7b1632010",
    "rideMinutes": 60,
    "returnableTenantId": "001"
  }
}
```

<a id="api-rnt-02" name="api-rnt-02"></a>

### 2.2 API-RNT-02 허가 토큰 다시 받기

- POST `/me/rental/rent-requests/{rentRequestId}/permit-tokens` · F-RNT-01 자전거 대여(A1-1) · R-RNT-03, D-RNT-03
- 시민 본인의 대여 요청이 해제 대기이고 이용자 선점 자리에 그 요청이 있으며 시도 마감 전일 때만 발급 번호를 올려 새 허가 토큰을 줍니다. 대여 자격과 billing은 다시 보지 않습니다. 다시 받은 토큰은 시도 마감까지 유효하고, 다시 받아도 시도 마감은 늘지 않습니다. 시도 마감까지 최대 3회이고, 그 뒤에는 시도 마감 전이어도 409 `RNT_ATTEMPT_CLOSED`입니다.
- 이용자 선점 자리에 있는지는 대여 요청에 기록한 중앙 rental의 자리 잡기 결과로 봅니다. 결과를 기록하기 전이면(첫 승인이 진행 중이거나 중간에 멈춤) 새 허가 토큰을 주지 않고 503 `RNT_TEMPORARILY_UNAVAILABLE`로 답합니다. 앱은 이미 받은 허가 토큰으로 승인(API-RNT-03)을 다시 요청합니다. 승인이 자리 잡기부터 이어 가므로 QR부터 다시 하지 않아도 됩니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | rentRequestId | string | Y | 대여 요청 번호 | 40자. 본인 것 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.rentRequestId | string | N | 대여 요청 번호 |
| 200 | data.issueNo | integer | N | 발급 번호 |
| 200 | data.permitToken | object | N | 허가 토큰(1.3) |
| 200 | data.attemptDeadlineAt | string | N | 시도 마감 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 403 | RNT_TENANT_MISMATCH | 대여 요청 번호 앞 3자리가 `X-Tenant-ID`와 다름 | 1.2 |
| 404 | RNT_RENT_REQUEST_NOT_FOUND | 본인의 대여 요청이 없음 | 입력 검증(본인 확인) |
| 409 | RNT_ATTEMPT_CLOSED | 시도 마감이 지났거나, 해제 대기가 아니거나, 신고로 자리를 비운 대여 요청. 이미 3회 다시 받음 | F-RNT-01 E5, P1 |
| 503 | RNT_TEMPORARILY_UNAVAILABLE | 해제 대기이고 시도 마감 전이지만 중앙 rental의 자리 잡기 결과를 아직 기록하지 못함 | R-RNT-03 |

```http
POST /me/rental/rent-requests/001-0193d4e7-1da0-7fa4-a501-f4c7b1632001/permit-tokens HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
```

```json
{
  "data": {
    "rentRequestId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
    "issueNo": 2,
    "permitToken": {
      "signedPayload": "eyJmb3JtYXRWZXJzaW9uIjoxLCJwdXJwb3NlIjoiUkVOVCIsImJpa2VObyI6IjAwMS0wMDAxMjMiLCJyZXF1ZXN0SWQiOiIwMDEtMDE5M2Q0ZTctMWRhMC03ZmE0LWE1MDEtZjRjN2IxNjMyMDAxIiwiaXNzdWVObyI6Miwic2VydmVyS2V5SWQiOiJybnQtMDAxLXNpZ24tMjAyNjEyLXYxIn0=",
      "signature": "BZ+goohB4rNIU6qygI47k27SCN/noVbKuPTa4sLvzo0fs5pFduFMXqCDSbi0TyEuvKtcJ+jaJQOjzOXHyeFZDg=="
    },
    "attemptDeadlineAt": "2026-12-19T14:01:00+09:00"
  }
}
```

<a id="api-rnt-03" name="api-rnt-03"></a>

### 2.3 API-RNT-03 대여 승인

- POST `/me/rental/rent-requests/{rentRequestId}/approvals` · F-RNT-01 자전거 대여(5~7단계, A1-3, A2) · R-RNT-02·03·04·08, D-RNT-03·111·124·173·194
- 판정 순서는 이렇습니다(D-RNT-173). 본인 요청이 없으면 404, 단말 응답의 서명이 맞으면 응답에 실린 증거를 먼저 반영, 이 대여 요청이 열림으로 확정되면(이미 확정돼 있어도) 200 `CONFIRMED`, 시도 마감이 지났거나 더 시도할 수 없으면 409, 쓸 수 없는 단말 응답이면 400입니다. 시도 마감이 지났고 응답도 쓸 수 없으면 409입니다. 409나 400으로 답해도 반영한 증거는 되돌리지 않습니다. 시도 마감은 승인 요청을 받은 시각으로 봅니다.
- 첫 승인은 위 순서를 통과하고(단말 임시 공개키를 쓸 수 있는지까지, 1.3) 시각 기준점을 남긴 뒤, 대여 자격 3·4·5번을 다시 본 다음 자전거를 선점해 대여 요청을 저장합니다. 서명을 확인한 단말 공개키도 대여 요청에 저장합니다(D-RNT-189). 이어서 중앙 rental 자리 잡기(API-RNT-48), billing 이용권 사용 표시(API-BIL-21, 멱등 키 = 대여 요청 번호) 순서로 부르고(호출마다 1초(안)), 둘 다 기록된 뒤에만 허가값을 발급합니다. 허가값은 대여 요청이 해제 대기일 때만 저장합니다. 그사이 실패로 확정됐으면 허가값을 주지 않고 409 `RNT_ATTEMPT_CLOSED`로, 대여 확정됐으면 허가값 없이 200 `CONFIRMED`로 답합니다(D-RNT-111·173).
- 같은 대여 요청으로 다시 승인하면(자동 재확인) 자격 확인과 billing 호출 없이 새 단말 난수의 허가값을 줍니다. 세션 키는 처음 것과 같습니다(D-RNT-171). 첫 승인의 이용권 사용 표시 결과가 남지 않았으면 그것부터 billing(API-BIL-22)에서 다시 받습니다. billing에 기록이 없으면(404 `BIL_USAGE_NOT_FOUND`) API-BIL-21로 다시 요청하고, 자리 잡기 결과도 남지 않았으면 API-RNT-48부터 같은 번호로 다시 부릅니다. 둘 다 같은 번호면 처음 결과를 돌려줍니다. 응답에 해제 실행 기록이 없다는 것은 이때 실패의 근거로 쓰지 않습니다(D-RNT-217).
- 같은 단말 난수로 다시 오면 저장한 허가값을 그대로 돌려줍니다. 이미 허가값을 발급한 발급 번호의 토큰에 다른 단말 난수가 오거나, 뒤 발급 번호로 허가값을 발급한 다음 앞 발급 번호의 토큰에 답한 응답이 늦게 오면 쓸 수 없는 단말 응답(400)입니다. 허가값을 발급 번호 순서로만 발급해야 마지막 허가값의 거절로 앞의 것까지 증명할 수 있기 때문입니다(R-RNT-05, D-RNT-217). 앱은 허가 토큰을 다시 받아(API-RNT-02) 진행합니다.
- 단말 응답에 이 대여 요청의 열림 기록이 있으면(A2) 허가값 없이 대여를 확정하고 `result = CONFIRMED`로 답합니다. 정상 응답입니다. 이 응답에는 단말 난수와 단말 임시 공개키가 없고, 시도 마감이 지났어도 확정합니다. 실패로 끝났거나 신고로 자리를 비운 대여 요청이면 R-RNT-04의 조건을 채울 때만 확정합니다.
- LTE 등으로 이미 대여 확정된 요청이면 쓸 수 있는 단말 응답인지와 시도 마감에 관계없이 200 `CONFIRMED`로 답합니다(A2). 확정 뒤 대여가 끝났어도 같습니다. 대여가 아직 진행 중인지는 API-RNT-09로 확인합니다.
- 대여 확정 전인 요청에 해제 실행 기록이 있지만 열림이 아니면(센서 오류, 또는 실행만 있고 잠김) 단말이 이 요청으로 다시 열지 않으므로 409 `RNT_ATTEMPT_CLOSED`입니다(E10). 대여 요청은 반영한 증거로 판정합니다(R-RNT-04, R-RNT-05).
- 실패로 끝났거나 신고로 자리를 비운 대여 요청의 열림 증거인데 중앙 rental이 응답하지 않거나, `ALREADY_RELEASED`로 답했는데 대여 요청은 그대로이거나(API-RNT-49), 답을 기다리는 사이 대여 요청이 두 번 바뀌었으면 확정하지 않고 409 `RNT_ATTEMPT_CLOSED`로 답합니다(E11). 자리 해제는 API-RNT-04의 `DEFERRED`와 같습니다. 이 응답은 증거를 미뤘는지 알려 주지 않습니다. 앱은 409를 받았을 때 보낸 단말 응답에 이 대여 요청의 열림 증거(열림 확인, 또는 해제 실행만 있고 잠금 상태가 열림)가 있으면 그 응답을 API-RNT-04에 `kind = DEVICE_RESPONSE`로 전달합니다. 그 뒤에는 API-RNT-04의 접수 결과를 따릅니다(D-RNT-194).
- 이 API의 답은 함께 보낸 `sealedRecords`의 접수 결과를 알려 주지 않습니다. 담긴 증거의 확정을 미뤄도(E12) 이 대여 요청의 판정은 위 순서대로 이어 갑니다. 앱은 `sealedRecords`를 함께 보냈으면 승인의 결과와 관계없이(200, 4xx, 5xx, 응답 없음) 그 객체를 API-RNT-04에 `kind = SEALED_RECORDS`로도 전달하고, 그 접수 결과에 따라 지우거나 다시 보냅니다. 200 `PERMIT_ISSUED`면 허가값을 단말에 먼저 전달합니다. 이미 처리한 사건은 `ACCEPTED`이므로 두 번 보내도 결과가 같습니다(D-RNT-194).
- E8로 실패 확정하면 자리 해제(EV-RNT-11)와 이용권 사용 표시 해제(EV-RNT-08)를 모두 보내고 자전거를 대기로 되돌립니다. 시민은 QR부터 다시 합니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | rentRequestId | string | Y | 대여 요청 번호 | 본인의 대여 시도권이나 대여 요청. 상태는 위 판정 순서로 봄 |
| body | deviceResponse | object | Y | 서명이 확인된 단말 응답. `signedPayload`, `signature`(1.3) | 단말 공개키로 서명 확인. 요청 번호와 자전거가 일치 |
| body | sealedRecords | object | N | 봉인된 사건 기록. `signedPayload`(암호문), `signature`(1.3) | 서명을 확인하고 열어 S2와 같이 처리. 접수 결과는 답하지 않음(E12). 크기를 따로 제한하지 않음. 쌓인 기록이 많다고 승인이 막히면 안 되므로 Gateway의 본문 한도(1MB)만 적용 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.result | string | N | `PERMIT_ISSUED` 허가값 발급, `CONFIRMED` 이미 열림으로 대여 확정(A2) |
| 200 | data.rentRequestId | string | N | 대여 요청 번호(= 대여 번호) |
| 200 | data.permit | object | Y | 허가값. `signedPayload`, `signature`(1.3). `CONFIRMED`면 null |
| 200 | data.sessionKey | string | Y | 앱이 보관할 세션 키(32바이트, Base64 44자). 같은 대여 요청이면 다시 승인해도 같음. `CONFIRMED`면 null |
| 200 | data.permitIssuedAt | string | Y | 허가값 발급 시각. 대여가 확정되면 시작 시각 |
| 200 | data.deliverBy | string | Y | 허가값 전달 기한(단말 난수를 받은 뒤 8초. 서버는 승인 수신 시각 + 8초로 안내) |
| 200 | data.attemptDeadlineAt | string | N | 시도 마감 |
| 200 | data.passId | string | N | 이용권 번호 |
| 200 | data.rideMinutes | integer | N | 1회 이용 시간(분) |
| 200 | data.rental | object | Y | `CONFIRMED`일 때 대여 정보(`rentalId`, `startedAt`, `dueAt`) |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | RNT_DEVICE_RESPONSE_INVALID | 대여 확정 전이고 시도 마감 전인데 단말 응답의 서명이 틀리거나 요청 번호·자전거·발급 번호가 맞지 않음. 해제 실행 기록이 없는데 단말 난수나 단말 임시 공개키가 없거나, 임시 공개키가 32바이트가 아니거나 암호화에 쓸 수 없는 값임(D-RNT-171). 이 발급 번호로 다른 단말 난수의 허가값을 이미 발급했거나, 뒤 발급 번호로 허가값을 이미 발급함. 첫 승인이면 선점 전이라 되돌릴 것이 없고, 다시 승인한 것이면 대여 요청은 해제 대기 그대로임 | F-RNT-01 E9 |
| 403 | RNT_TENANT_MISMATCH | 대여 요청 번호 앞 3자리가 `X-Tenant-ID`와 다름 | 1.2 |
| 404 | RNT_RENT_REQUEST_NOT_FOUND | 본인의 대여 시도권·대여 요청이 없음 | 입력 검증(본인 확인) |
| 409 | RNT_TICKET_EXPIRED | 첫 승인(대여 요청이 아직 없음)에서 대여 시도권 만료(시도 마감 지남)·무효, 지자체 운영 정책 버전이 바뀜 | F-RNT-01 E5 |
| 409 | RNT_ATTEMPT_CLOSED | 대여 요청이 있고 대여 확정이 아닌 경우(대여 확정이면 200 `CONFIRMED`). 시도 마감이 지났거나, 실패로 끝났거나(늦게 온 열림 증거로도 확정되지 않은 것 포함), 신고로 자리를 비운 대여 요청. 해제 실행 기록이 있지만 열림이 아님. 열림 증거가 있지만 중앙 rental이 응답하지 않거나, `ALREADY_RELEASED`로 답했는데 대여 요청은 그대로이거나, 답을 기다리는 사이 대여 요청이 두 번 바뀌어 확정을 미룸 | F-RNT-01 E5·E10·E11, P1 |
| 409 | RNT_TENANT_NOT_RENTABLE | 사전 조회 뒤 지자체가 운영 중지·종료로 바뀜. 선점 전이라 되돌릴 것이 없음 | F-RNT-01 E5 |
| 409 | RNT_BIKE_NOT_AVAILABLE | 사전 조회 뒤 자전거에 점검이나 사용 제한이 걸림(자격 3번 재확인). LTE 이상만 걸린 자전거도 승인에서는 이 코드 | F-RNT-01 E5 |
| 409 | RNT_POLICY_NOT_READY | 운영 정책 현재 버전이 없어졌거나 그 버전에 도난 기준이 없음(자격 5번 재확인) | F-RNT-01 E5 |
| 409 | RNT_BIKE_TAKEN | 다른 이용자가 먼저 그 자전거를 선점 | F-RNT-01 E6 |
| 409 | RNT_UNAUTHORIZED_OPEN | 잠금 상태가 열림인데 그 자전거의 대여가 없음. 이상 건을 남김 | F-RNT-01 E7 |
| 409 | RNT_SLOT_REQUEST_IN_PROGRESS · RNT_SLOT_RENTAL_IN_PROGRESS · RNT_SLOT_OCCUPIED_OTHER_TENANT · RNT_WITHDRAWAL_IN_PROGRESS · RNT_FEE_PENDING | 중앙 rental이 자리 없음으로 답함. 실패 확정. 중앙이 `ALREADY_RELEASED`로 답하면 `RNT_ATTEMPT_CLOSED` | F-RNT-01 E8 |
| 409 | RNT_RETURN_PROCESSING | 중앙 rental이 자리 없음으로 답했는데, 자리에 있는 것이 이 지자체에서 이미 끝난 대여 요청·대여이거나 신고로 자리를 비운 해제 대기 대여 요청(D-RNT-219). 실패 확정 | F-RNT-01 E8 |
| 409 | RNT_UNPAID_EXISTS · RNT_WITHDRAWAL_IN_PROGRESS · RNT_PASS_REQUIRED · RNT_PASS_REFUNDING | billing(API-BIL-21)이 409로 자격 없음을 답함(대응은 3.29). 실패 확정 | F-RNT-01 E8 |
| 503 | RNT_DEPENDENCY_UNAVAILABLE | 중앙 rental이나 billing이 1초(안) 안에 응답하지 않음. 실패 확정하고 두 해제를 보냄 | F-RNT-01 E8 |

```http
POST /me/rental/rent-requests/001-0193d4e7-1da0-7fa4-a501-f4c7b1632001/approvals HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
Content-Type: application/json

{"deviceResponse":{"signedPayload":"eyJwdXJwb3NlIjoiUkVOVCIsImJpa2VObyI6IjAwMS0wMDAxMjMiLCJyZXF1ZXN0SWQiOiIwMDEtMDE5M2Q0ZTctMWRhMC03ZmE0LWE1MDEtZjRjN2IxNjMyMDAxIiwiaXNzdWVObyI6MSwiZGV2aWNlTm9uY2UiOiJvS0dpbzZTbHBxZW9xYXFycksydXJ3PT0iLCJlcGhlbWVyYWxQdWJsaWNLZXkiOiIzcDdiZlh0OXdiVFRXMkhDN09RMU56K0RROGhiZUdkTnJmeCtGRytJSzA4PSIsImxvY2tTdGF0ZSI6IkxPQ0tFRCIsImhhc1Nlc3Npb24iOmZhbHNlLCJyZWNlbnRFdmVudHMiOltdLCJib290Tm8iOjMsImVsYXBzZWRNcyI6NzIwMDAwMH0=","signature":"VYMfUZFczK8LWrqty/cyPRcrwluley30WqaepngkHElxLB7S/yeyn1CnOnasQE+He6pqjNJSGfU7D0A6hhXBDQ=="},"sealedRecords":{"signedPayload":"etKh9nvUbMQdL0+ikB1oLugFgAFKRGyauneJ3iI/ijlST+mDHJYBmvE/9B/SP1iU9oEFwhHckCzyhad4C2FlcVIfotJ18/6by3x5SxkXKnFHk1Wzgv+BQj4nSh8D+E4KLJ8FsRDsqDw4ZwxG9Hcvm2wTmlBXnkjSrpmwbc7NnD4wOsqF89rmRlwGUVpXSbGXC9ttBnBFQhhQnHrWHMEgkDJyuNf9CkcrFJCfVBVV7NOWwONbniJfCBEbxMbuU6FptXknwHKAVYrMl9yA1rU0Iy3lxBHoL1pwT2qTQPCUfBPuMSYGzBIISLL2HImKhcqHfirjlQBNFrcdahSt4coY1KU+Y7OnArcAT/p24wG6lWb9J1qwkT6vrAllVlLA9iNcp4TADhQg0uTJGt50PwYhQDa5r1dS2RYWgaNgMDj3j0DSRRiUCRxxSubCkvvWFPEjECwFgpdYM05hiwaa7H7YfOu1pm1lefy5Vgy79C65h0Wmul5Cejcn/luXpoxVxBlWVH+yFhKE19E4u01V4cRmKTeDO0oJk2hsbqVQhJDpAVDJF6zX21h77geYDl9lmmLvSgMFEVE3m560Y/TXfpKWH2Dg7AXELhgtT/pVKdBgHQG18tWigouHliw0kAfJkeETNRFp/krbrvYBJHpmD8F5fQ2yqAT0fSBoKld4PrJIhGb5X2CdiXxEKT1XxY+6xG6UZD727M0RPu+INZftD7f2y1QvqzkC/Ub8tZVM/W5BALTk6JZbfVWaDDaHGM7naLGmaGmWopCu2jHNND5UpfLQS/1Yfh7NkYzGrCCBOXRATmbru/obxmF8t4IegYrED1dh9LGYeq37v+gxDRypu+QFsBV6znTUZ6ku5QHeLX7Kk98=","signature":"TDwX6J5lqLwwTAWIs+pa4ca9N7UTrPDDAv8/CerUHGBJxNkUQOroqjzSptKu+2BNk/5Ds3EdhS7YoIZ3Q6JQBg=="}}
```

```json
{
  "data": {
    "result": "PERMIT_ISSUED",
    "rentRequestId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
    "permit": {
      "signedPayload": "eyJwdXJwb3NlIjoiUkVOVCIsImJpa2VObyI6IjAwMS0wMDAxMjMiLCJyZW50YWxJZCI6IjAwMS0wMTkzZDRlNy0xZGEwLTdmYTQtYTUwMS1mNGM3YjE2MzIwMDEiLCJyZXF1ZXN0SWQiOiIwMDEtMDE5M2Q0ZTctMWRhMC03ZmE0LWE1MDEtZjRjN2IxNjMyMDAxIiwiZGV2aWNlTm9uY2UiOiJvS0dpbzZTbHBxZW9xYXFycksydXJ3PT0iLCJzZXNzaW9uS2V5RW5jIjoiRi9IbDJ4bmVVbU43VGZPTHRORjZVMVA1c25EcS9ORC96T1MwV3pHSVBCYXhYV1BBWlFlOTJVSTBiU2JMRC9yd0RNTldvK1NVRnliWlNZZjU1K2c5ZnNZTFU2WFVtZDh4Sm9ZVk1yR3A1ajQ9Iiwic2Vzc2lvblZhbGlkU2Vjb25kcyI6MTgwMDAsImFja1NlcSI6NDEsInNlcnZlcktleUlkIjoicm50LTAwMS1zaWduLTIwMjYxMi12MSJ9",
      "signature": "1Ii3Q3Afw0cBtOyf2mXPANPB0BERpT/3sc0kC026yTmhCGo+VhHVfyffWAvpWImQF19Q0h/a5bzAOH5BacJNBQ=="
    },
    "sessionKey": "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=",
    "permitIssuedAt": "2026-12-19T14:00:12+09:00",
    "deliverBy": "2026-12-19T14:00:20+09:00",
    "attemptDeadlineAt": "2026-12-19T14:01:00+09:00",
    "passId": "0193d4e7-1da0-7fa4-a501-f4c7b1632010",
    "rideMinutes": 60,
    "rental": null
  }
}
```

<a id="api-rnt-04" name="api-rnt-04"></a>

### 2.4 API-RNT-04 단말 증거 전달

- POST `/me/rental/bikes/{bikeNo}/device-evidences` · S2 단말 증거 전달(F-RNT-01 9단계·A5-3·E11·E12, F-RNT-03 A2 보조 반납 확인, F-RNT-04 4단계·A1-3·A1-5, F-RNT-06 5단계) · R-RNT-04·05·06·07·09, D-RNT-75·192·193·194·199
- 로그인한 사람이면 누구든 전달할 수 있습니다(대여한 본인, 다음 이용자, 배송기사). 단말 서명으로 믿습니다(R-RNT-07). 탈퇴 처리 중 세션도 반납에 필요하므로 허용합니다(Gateway R-GWY-03).
- 증거마다 서명과 소속(그 자전거의 대여 요청·대여이거나 그 단말이 승인한 것인지, D-RNT-189)을 확인하고, 아직 처리하지 않은 사건만 사건 종류에 따라 판정합니다. 해제 결과·열림 기록·미실행 증명은 대여 요청 판정(발급한 허가값이 모두 미실행으로 증명되면 실패 확정, F-RNT-01 P2), 잠금 결과는 반납 판정, 임시잠금 해제는 이용 상태 변경, 세션 종료는 기록만 합니다. 관리자 반납 보정으로 끝난 대여의 잠금 결과면 한 요청에 담긴 사건을 단말이 달라도 모두 기록한 뒤 종료 시각을 앞당길지 봅니다(F-RNT-03 A4, D-RNT-181).
- 미실행 증명은 `requestId`, `deviceNonce`, `permitRef`가 발급해 둔 허가값의 요청 번호, 단말 난수, 서명(Base64 문자열)과 모두 같을 때만 받아들입니다. 하나라도 다르면 소속 오류(E2)로 버립니다. 단말 응답은 그 대여 요청을 승인한 단말이 서명한 것만 미실행 증명으로 씁니다(R-RNT-05 2번, D-RNT-190). 다른 단말의 응답이면 접수하되 실패를 확정하지 않습니다(S2 E5). 센서 오류나 열림 증거를 이미 받은 대여 요청이면 단말 응답에 해제 실행 기록이 없거나 실행만 있고 잠겨 있어도 미실행 증명으로 쓰지 않고, 접수하되 해제 대기로 둡니다(S2 E6, D-RNT-192). 세션 종료 증거인 단말 응답에는 `issueNo`, `deviceNonce`, `ephemeralPublicKey`가 없습니다(1.3, D-RNT-165).
- 실패로 끝난 대여 요청의 열림 증거면 실패 확정 뒤 자전거의 이용 상태와 현재 대여소가 바뀌지 않았을 때만 자리를 다시 잡아(API-RNT-49) 대여를 확정합니다. 바뀌었거나 자리가 찼으면 이상 건(`OPEN_AFTER_FAIL`)과 자리 해제(EV-RNT-11)만 남기고 `ACCEPTED`로 답합니다. 그 뒤 같은 열림 기록이 다시 와도 확정하지 않습니다. `rentRequest`는 실패 그대로입니다(R-RNT-04, D-RNT-152).
- 신고로 자리를 비운 해제 대기 대여 요청의 열림 증거인데 자리가 찼으면(다른 대여 요청·대여, 탈퇴) 이상 건(`OPEN_AFTER_FAIL`)과 자리 해제(EV-RNT-11)만 남기고 `ACCEPTED`로 답합니다. 그 뒤 자리가 비어도 확정하지 않습니다. 그 번호의 잠금 결과는 함께 왔든 나중에 처음 왔든 기록만 하고 `ACCEPTED`로 답합니다. `rentRequest`는 해제 대기 그대로이고 `returnDenyReason`은 null입니다(S2 E8, D-RNT-199).
- 자리를 다시 잡아야 하는 열림 증거(실패로 끝났거나 신고로 자리를 비운 대여 요청)인데 중앙 rental이 응답하지 않거나 `ALREADY_RELEASED`로 답했는데 대여 요청은 그대로이면(API-RNT-49) 확정을 미루고 자리 해제(EV-RNT-11)를 바로 보낸 뒤 `DEFERRED`로 답합니다(S2 E7, D-RNT-191·194). 중앙의 답을 기다리는 사이 대여 요청의 상태나 자리 차수가 바뀌었으면 처음부터 한 번 다시 판정하고, 또 바뀌었으면 자리 해제 없이 `DEFERRED`로 답합니다(S2 E9, D-RNT-211). 증거는 저장하지 않고 확인 순번도 올리지 않습니다. 같은 대여의 뒤 사건도 `DEFERRED`입니다. 단말 응답과 봉인된 사건 기록은 담긴 사건 가운데 하나라도 미루면 전체가 `DEFERRED`이고, 버린 사건이 함께 있어도 같습니다. 묶음 안의 다른 대여의 사건은 그대로 처리하므로 다시 보내면 이미 처리한 사건(E3)이 됩니다. `rentRequest`는 지금 상태 그대로입니다. HTTP 상태는 200입니다.
- 증거별 접수 결과를 돌려줍니다. 서명·소속 오류(E2), 이미 처리한 사건(E3), 늦게 온 앞 사건(E4)은 HTTP 오류가 아니라 증거별 `result` 값입니다. 앱은 `ACCEPTED`나 `DISCARDED`를 받은 증거를 지웁니다. `DEFERRED`를 받은 증거는 지우지 않고 1분(안) 뒤 그 증거만 다시 보냅니다.
- 서명은 맞지만 푼 내용이 1.3의 항목과 다른 증거도 400으로 답하지 않고 그 증거만 `DISCARDED`로 답하며 이상 건(`BAD_SIGNATURE`)을 남깁니다(E2). 다시 보내도 결과가 같아, 요청 전체를 거절하면 함께 보낸 다른 증거까지 계속 막히기 때문입니다. `signedPayload`나 `signature`가 Base64가 아니면 400입니다.
- 전달자가 그 대여 요청·대여의 이용자일 때만 `rentRequest`·`rental`을 채웁니다. 다른 사람의 대여 정보는 주지 않습니다. `rental`은 보낸 증거에 대여로 확정된 번호의 잠금 결과나 임시잠금 해제(예비 경로의 단말 응답·미실행 증명 포함)가 있을 때만 채우고, 여러 대여면 번호가 가장 뒤인 것입니다. 열림 증거로 대여만 확정했으면 null입니다. 시작 시각과 반납 예정 시각은 `rentRequest.rental`에 있습니다.
- `returnDenyReason`과 `isLockIncomplete`는 보낸 증거에 담긴 전달자 본인 대여의 마지막 잠금 결과의 값입니다. 단말이 바뀌었으면 새 단말의 잠금을 뒤로 봅니다(기능명세서 부록 B.1). 이미 처리한 잠금이면 처음 판정한 값을 줍니다. 알림을 받지 못해 반납 확인을 누른 시민(F-RNT-03 A2)도 사유를 알 수 있게 하기 위해서입니다. 다른 사람의 대여이거나 미룬 증거면 null과 `false`입니다.
- 서버에 연결되지 않으면(E1) 앱이 보관했다가 연결되면 다시 보냅니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | bikeNo | string | Y | 증거를 준 단말의 자전거 식별번호 | 사본에 있는 자전거 |
| body | evidences | object[] | Y | 증거 목록 | 1~50건(안) |
| body | evidences[].clientRef | string | Y | 앱이 붙인 증거 구분값. 응답과 짝짓는 데만 씀 | 요청 안에서 유일, 40자 이하 |
| body | evidences[].kind | string | Y | `EVENT` 서명된 사건(해제 결과, 임시잠금 해제, 잠금 결과), `DEVICE_RESPONSE` 단말 응답(세션 종료 증거 포함. 세션 종료 사건 자체는 단말이 API-RNT-11로 보냄), `NOT_EXECUTED_PROOF` 미실행 증명(R-RNT-05 1번), `SEALED_RECORDS` 봉인된 사건 기록 | 값 목록 |
| body | evidences[].signedPayload | string | Y | 서명 대상(Base64). 봉인된 사건 기록은 암호문 | 1.3 |
| body | evidences[].signature | string | Y | 단말 서명(Base64) | Ed25519 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.results | object[] | N | 증거별 접수 결과(봉인된 사건 기록은 묶음 단위) |
| 200 | data.results[].clientRef | string | N | 요청의 증거 구분값 |
| 200 | data.results[].result | string | N | `ACCEPTED` 접수(이미 처리한 사건 E3, 기록만 한 늦은 앞 사건 E4 포함), `DISCARDED` 버림(서명·소속 오류 E2. 이상 건을 남김), `DEFERRED` 미룸(중앙 rental이 응답하지 않거나 `ALREADY_RELEASED`로 답했는데 대여 요청은 그대로여서 대여 확정을 미룸 E7. 저장하지 않았으므로 앱이 지우지 않고 다시 보냄) |
| 200 | data.rentRequest | object | Y | 전달자가 이용자인 대여 요청의 결과. API-RNT-06의 `data`와 같음 |
| 200 | data.rental | object | Y | 전달자가 이용자인 대여의 지금 상태(`rentalId`, `status`, `usageStatus`, `endedAt`, `returnStationId`, `feeAmount`) |
| 200 | data.returnDenyReason | string | Y | 잠금 결과가 반납 불가로 판정됐을 때의 사유. `NO_BEACON` 대여소 아님, `BEACON_UNKNOWN` 비콘 확인 불가, `STATION_CLOSED` 운영하지 않는 대여소, `GPS_TOO_FAR` 대여소와 떨어진 위치, `OTHER_TENANT` 다른 지자체 대여소 |
| 200 | data.isLockIncomplete | boolean | N | 잠금 결과가 잠금 미완료였는지(F-RNT-03 E1·E5) |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | RNT_INVALID_REQUEST | 형식 오류, 증거 수 초과 | 입력 검증 |
| 403 | RNT_TENANT_MISMATCH | 자전거 식별번호 앞 3자리가 `X-Tenant-ID`와 다름 | 1.2 |
| 404 | RNT_BIKE_NOT_FOUND | 사본에 없는 자전거 | F-RNT-16 E2 |

```http
POST /me/rental/bikes/001-000123/device-evidences HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
Content-Type: application/json

{"evidences":[{"clientRef":"ev-1","kind":"EVENT","signedPayload":"eyJldmVudFNlcSI6NDMsImV2ZW50VHlwZSI6IlVOTE9DS19SRVNVTFQiLCJyZW50YWxJZCI6IjAwMS0wMTkzZDRlNy0xZGEwLTdmYTQtYTUwMS1mNGM3YjE2MzIwMDEiLCJyZXF1ZXN0SWQiOiIwMDEtMDE5M2Q0ZTctMWRhMC03ZmE0LWE1MDEtZjRjN2IxNjMyMDAxIiwiYm9vdE5vIjozLCJlbGFwc2VkTXMiOjcyMDM0MDAsImNvbnRlbnQiOnsicHVycG9zZSI6IlJFTlQiLCJyZXN1bHQiOiJPUEVOX0NPTkZJUk1FRCIsImRldmljZU5vbmNlIjoib0tHaW82U2xwcWVvcWFxcnJLMnVydz09In19","signature":"9ELOxjQro6rxegs2lb1ZSGV0kZ7OhiPnt6Wo6oDD8YhMJ8FKNGVJ8uCk5fdO7qGqdgyGU0gJda+aB3smzbUwCw=="}]}
```

```json
{
  "data": {
    "results": [
      {"clientRef": "ev-1", "result": "ACCEPTED"}
    ],
    "rentRequest": {
      "rentRequestId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
      "status": "CONFIRMED",
      "badge": null,
      "rental": {
        "rentalId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
        "startedAt": "2026-12-19T14:00:12+09:00",
        "dueAt": "2026-12-19T15:00:12+09:00"
      },
      "failReason": null,
      "canReportUnlockFailure": true
    },
    "rental": null,
    "returnDenyReason": null,
    "isLockIncomplete": false
  }
}
```

<a id="api-rnt-05" name="api-rnt-05"></a>

### 2.5 API-RNT-05 서명 불일치 보고

- POST `/me/rental/bikes/{bikeNo}/signature-mismatch-reports` · F-RNT-17 서명 불일치 보고 집계 · S1 E2, D-RNT-05·86·140·248·253
- 시민 앱이 같은 식별번호를 광고하는 후보 모두가 각각 2번 틀렸을 때만 보냅니다. 시도 마감 전에 모든 후보를 시도하지 못했으면 보내지 않습니다. 상태 확인 용도(F-RNT-01 A5)에서는 보내지 않습니다. 임시잠금 해제 중이면(F-RNT-04 E2) `rentRequestId`에 임시잠금 해제 요청 번호를 담습니다(D-RNT-253).
- 보고된 응답을 지금 쓸 수 있는 단말 공개키(현재 키와 만료 전 이전 키, D-RNT-146)로 다시 확인합니다. 하나라도 맞으면 맞은 것으로 봅니다. 다시 확인해도 틀린 보고가 24시간 안에 서로 다른 이용자 2명이 되면 점검 지정(사유 `BAD_SIGNATURE`)을 요청합니다(EV-RNT-10).
- 다시 확인하니 서명이 맞으면(E1) 세지 않고 `recheckResult = MATCH`로 답합니다. 앱은 'QR부터 다시'를 안내합니다. 반복 보고(E4)는 접수하되 세지 않고 이상 건을 남깁니다. 앞서 보고한 자전거를 셀 때 `MATCH`인 보고는 뺍니다. 응답이 없던 후보가 섞여 확인할 수 없는 보고(E5)와 늦게 도착한 보고(E6)도 접수만 하고 세지 않으며, `recheckResult`는 `MISMATCH`입니다. 모두 정상 응답의 값입니다.
- 같은 요청 번호의 보고가 다시 오면 내용을 비교하지 않고 처음 결과를 그대로 답합니다(E7). 시도권이 지워진 뒤에도 같습니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | bikeNo | string | Y | 자전거 식별번호 | 그 요청의 자전거와 같아야 함 |
| body | rentRequestId | string | Y | 대여 요청 번호(대여 시도권 포함). 임시잠금 해제 중이면 임시잠금 해제 요청 번호 | 보고한 이용자 것 |
| body | candidateCount | integer | Y | 본 후보 수 | 1~20 |
| body | candidates | object[] | Y | 후보별 결과 | 후보 수와 같음 |
| body | candidates[].rssi | integer | Y | 신호 세기(dBm). 가상 단말은 모의 값 | −127~20 |
| body | candidates[].lastResponse | object | N | 마지막 실패 응답. `signedPayload`, `signature` | 응답이 없었으면 생략. 둘 다 Base64이고, 서명은 푼 값이 64바이트(1.3). 하나라도 다르면 보고 전체를 거절 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.reportId | string | N | 보고 번호. 숫자를 문자열로 적음 |
| 200 | data.recheckResult | string | N | `MISMATCH` 다시 확인해도 틀림, `MATCH` 서명이 맞음(E1. QR부터 다시) |
| 200 | data.isCounted | boolean | N | 집계에 셌는지. `MATCH`, 반복 보고(E4), 확인할 수 없는 보고(E5), 늦게 도착한 보고(E6)는 거짓 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | RNT_INVALID_REQUEST | 형식 오류 | 입력 검증 |
| 403 | RNT_NOT_OWNER | 대여 요청 번호나 임시잠금 해제 요청 번호가 보고한 이용자 것이 아니거나 자전거가 다름 | F-RNT-17 E2 |

```http
POST /me/rental/bikes/001-000123/signature-mismatch-reports HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
Content-Type: application/json

{"rentRequestId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001","candidateCount":1,"candidates":[{"rssi":-58,"lastResponse":{"signedPayload":"eyJwdXJwb3NlIjoiUkVOVCIsImJpa2VObyI6IjAwMS0wMDAxMjMiLCJyZXF1ZXN0SWQiOiIwMDEtMDE5M2Q0ZTctMWRhMC03ZmE0LWE1MDEtZjRjN2IxNjMyMDAxIiwiaXNzdWVObyI6MSwiZGV2aWNlTm9uY2UiOiJvS0dpbzZTbHBxZW9xYXFycksydXJ3PT0iLCJlcGhlbWVyYWxQdWJsaWNLZXkiOiIzcDdiZlh0OXdiVFRXMkhDN09RMU56K0RROGhiZUdkTnJmeCtGRytJSzA4PSIsImxvY2tTdGF0ZSI6IkxPQ0tFRCIsImhhc1Nlc3Npb24iOmZhbHNlLCJyZWNlbnRFdmVudHMiOltdLCJib290Tm8iOjMsImVsYXBzZWRNcyI6NzIwMDAwMH0=","signature":"iMH3jOxTzFCsCwh2Ts5DDNjnPorjszIoOzzkArdan3EXAN0jHYGkc7e8hRhWk46Z3AgRcxZRhP+MR1iP2SNJAw=="}}]}
```

```json
{"data":{"reportId":"1024","recheckResult":"MISMATCH","isCounted":true}}
```

<a id="api-rnt-06" name="api-rnt-06"></a>

### 2.6 API-RNT-06 대여 결과 확인

- GET `/me/rental/rent-requests/{rentRequestId}` · F-RNT-02 대여 결과 확인 · R-RNT-04
- 대여 요청 번호가 없으면 시민 앱이 먼저 중앙 rental(API-RNT-23)에서 지자체와 번호를 받습니다. 중앙 rental이 응답하지 않으면(E2) 앱에 남은 지자체와 번호로 이 API를 부릅니다.
- 해제 대기이고 마지막 허가값 발급 뒤 15초가 지났으면 `badge = CHECKING`, 10분이 지나 관리자에게 이관됐으면 `ADMIN_CHECKING`입니다.
- 본인의 대여 요청이 없으면(E1. 지정한 번호가 본인 것이 아닌 경우 포함) 200과 `data: null`로 답합니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | rentRequestId | string | Y | 대여 요청 번호 | 40자 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data | object | Y | 본인의 대여 요청이 없으면 null(E1) |
| 200 | data.rentRequestId | string | N | 대여 요청 번호 |
| 200 | data.status | string | N | `PENDING_UNLOCK`, `CONFIRMED`, `FAILED` |
| 200 | data.badge | string | Y | 해제 대기의 표시. `CHECKING` 결과 확인 중, `ADMIN_CHECKING` 관리자 확인 중 |
| 200 | data.rental | object | Y | 대여 확정일 때 `rentalId`, `startedAt`, `dueAt` |
| 200 | data.failReason | string | Y | 실패일 때 `SLOT_REJECTED`, `PASS_REJECTED`, `CALL_TIMEOUT`, `NOT_EXECUTED`, `NO_PERMIT`, `ADMIN_FAILED`. 실패는 요금이 없음 |
| 200 | data.canReportUnlockFailure | boolean | N | 잠금 해제 실패 신고를 할 수 있는지(신고 기간 안이고 처리 전 신고가 없음) |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | RNT_INVALID_REQUEST | 번호 형식 오류 | 입력 검증 |
| 403 | RNT_TENANT_MISMATCH | 대여 요청 번호 앞 3자리가 `X-Tenant-ID`와 다름 | 1.2 |

```http
GET /me/rental/rent-requests/001-0193d4e7-1da0-7fa4-a501-f4c7b1632001 HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
```

```json
{
  "data": {
    "rentRequestId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
    "status": "PENDING_UNLOCK",
    "badge": "CHECKING",
    "rental": null,
    "failReason": null,
    "canReportUnlockFailure": true
  }
}
```

<a id="api-rnt-07" name="api-rnt-07"></a>

### 2.7 API-RNT-07 임시잠금 해제 시도권 발급

- POST `/me/rental/rentals/{rentalId}/temp-unlock-tickets` · F-RNT-04 임시잠금 해제(A1-1) · D-RNT-25·89
- 예비 경로(단말이 '세션 없음'으로 답하거나 앱에 세션 키가 없음)에서만 씁니다. 서버 기준 임시잠금인지 확인하고 임시잠금 해제 시도권(60초)과 허가 토큰을 줍니다. 도난 보류 중이 아닌데 도난 전환 예정 시각이 됐으면 주지 않습니다(D-RNT-225). 같은 대여의 앞 시도권은 무효가 됩니다. 탈퇴 처리 중 세션도 허용합니다.
- 세션 키 경로의 해제(기본 흐름)는 앱이 단말을 직접 풀고 해제 사건을 API-RNT-04로 전달합니다. 별도 API가 없습니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | rentalId | string | Y | 대여 번호 | 본인의 이용 중·연체 대여 |
| body | reason | string | Y | 예비 경로 사유. `NO_SESSION` 단말이 세션 없음으로 답함, `KEY_LOST` 앱에 세션 키가 없음 | 값 목록 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.unlockRequestId | string | N | 임시잠금 해제 요청 번호 |
| 200 | data.permitToken | object | N | 허가 토큰(용도 임시잠금 해제, 1.3) |
| 200 | data.devicePublicKeys | string[] | N | 단말 공개키(Base64) |
| 200 | data.attemptDeadlineAt | string | N | 시도 마감 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 404 | RNT_RENTAL_NOT_FOUND | 본인의 대여가 없음 | 입력 검증(본인 확인) |
| 409 | RNT_NOT_TEMP_LOCKED | 서버 기준 임시잠금이 아님. `reason`이 `NO_SESSION`이면 앱이 '잠근 것이 아직 확인되지 않음, 반납 확인 누르기'를, 아니면 세션 키로 해제를 안내 | F-RNT-04 E1 |
| 409 | RNT_RENTAL_ENDED | 이미 종료된 대여. 도난 보류 중이 아닌데 도난 전환 예정 시각이 됨(전환 작업이 돌기 전이어도 같음) | F-RNT-04 E1·E8 |

```http
POST /me/rental/rentals/001-0193d4e7-1da0-7fa4-a501-f4c7b1632001/temp-unlock-tickets HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
Content-Type: application/json

{"reason":"NO_SESSION"}
```

```json
{
  "data": {
    "unlockRequestId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632030",
    "permitToken": {
      "signedPayload": "eyJmb3JtYXRWZXJzaW9uIjoxLCJwdXJwb3NlIjoiVEVNUF9VTkxPQ0siLCJiaWtlTm8iOiIwMDEtMDAwMTIzIiwicmVxdWVzdElkIjoiMDAxLTAxOTNkNGU3LTFkYTAtN2ZhNC1hNTAxLWY0YzdiMTYzMjAzMCIsImlzc3VlTm8iOjEsInNlcnZlcktleUlkIjoicm50LTAwMS1zaWduLTIwMjYxMi12MSJ9",
      "signature": "uExFTnaSY0deoT9fn7LRCcbQU+tYdVH8i4qC87T0zb7x8gftKb6i9/pWhLV94yTBv+u7Xq8E1l0NMkdZXFeHAQ=="
    },
    "devicePublicKeys": ["11qYAYKxCrfVS/7TyWQHOg7hcvPapiMlrwIaaPcHURo="],
    "attemptDeadlineAt": "2026-12-19T14:41:00+09:00"
  }
}
```

<a id="api-rnt-08" name="api-rnt-08"></a>

### 2.8 API-RNT-08 임시잠금 해제 승인

- POST `/me/rental/temp-unlock-requests/{unlockRequestId}/approvals` · F-RNT-04 임시잠금 해제(A1-3) · R-RNT-03·04·05, D-RNT-83·173·194
- 판정 순서와 시도 마감을 보는 기준 시각은 API-RNT-03과 같습니다. 단말 응답에 이 해제 요청의 해제 실행 기록이 있으면 증거를 먼저 반영하고 허가값 없이 409 `RNT_ATTEMPT_CLOSED`로 답합니다(E7). LTE로 먼저 해제된 요청이면 단말 응답에 그 기록이 없어도 같습니다. 앱은 진행 중 대여 조회(API-RNT-09)의 `usageStatus`로 열렸는지 확인합니다.
- 단말 응답을 확인하고 허가값과 새 세션 키를 줍니다. 허가값의 세션 유효 시간은 도난 전환 예정 시각(반납 예정 시각 + 지자체 도난 기준)까지 남은 시간입니다. 도난 보류 중인데 1시간(안)보다 짧거나 이미 지났으면 1시간(안)입니다. 보류 중이 아닌데 예정 시각이 됐으면 허가값 없이 409 `RNT_RENTAL_ENDED`로 답합니다(E8, D-RNT-225). 같은 단말 난수로 다시 오면 저장한 허가값을 돌려줍니다. 이미 허가값을 준 요청에 다른 단말 난수로 다시 오면 400 `RNT_DEVICE_RESPONSE_INVALID`입니다. 허가 토큰 하나로 허가값을 하나만 주기 때문입니다. 앱은 시도권(API-RNT-07)부터 다시 받습니다.
- `sealedRecords`를 함께 보냈으면 앱이 API-RNT-03과 같이 승인의 결과와 관계없이 API-RNT-04로도 전달합니다(D-RNT-194).
- 결과는 대여와 같이 증거로 판정합니다(API-RNT-04). 풀리지 않으면(E5) 앱이 잠금 해제 실패 신고(대상: 임시잠금)를 안내합니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | unlockRequestId | string | Y | 임시잠금 해제 요청 번호 | 본인 대여의 요청 |
| body | deviceResponse | object | Y | 단말 응답. `signedPayload`, `signature` | 서명, 요청 번호, 자전거 확인 |
| body | sealedRecords | object | N | 봉인된 사건 기록. `signedPayload`(암호문), `signature`(1.3) | 서명을 확인하고 S2와 같이 처리. 접수 결과는 답하지 않음 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.unlockRequestId | string | N | 임시잠금 해제 요청 번호 |
| 200 | data.permit | object | N | 허가값(1.3) |
| 200 | data.sessionKey | string | N | 새 세션 키(32바이트, Base64 44자). 앱이 보관. 같은 해제 요청이면 다시 승인해도 같음 |
| 200 | data.deliverBy | string | N | 허가값 전달 기한 |
| 200 | data.attemptDeadlineAt | string | N | 시도 마감 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | RNT_DEVICE_RESPONSE_INVALID | 시도 마감 전인데 서명 불일치, 요청 번호·자전거 불일치, 또는 해제 실행 기록이 없는데 단말 난수나 쓸 수 있는 단말 임시 공개키가 없음(D-RNT-171). 이 요청으로 다른 단말 난수의 허가값을 이미 줌 | F-RNT-04 E6 |
| 404 | RNT_UNLOCK_REQUEST_NOT_FOUND | 본인의 요청이 없음 | 입력 검증 |
| 409 | RNT_ATTEMPT_CLOSED | 시도 마감이 지났거나 요청이 무효·해제됨·실패. 이 요청의 해제 실행 기록이 이미 있음(열림으로 반영됐어도 이 코드) | F-RNT-04 E2·E7 |
| 409 | RNT_NOT_TEMP_LOCKED | 이 요청은 아직 끝나지 않았는데 그 사이 임시잠금이 아니게 됨(반납 확정 등) | F-RNT-04 E1 |
| 409 | RNT_RENTAL_ENDED | 도난 보류 중이 아닌데 도난 전환 예정 시각이 됨(전환 작업이 돌기 전이어도 같음) | F-RNT-04 E8 |

```http
POST /me/rental/temp-unlock-requests/001-0193d4e7-1da0-7fa4-a501-f4c7b1632030/approvals HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
Content-Type: application/json

{"deviceResponse":{"signedPayload":"eyJwdXJwb3NlIjoiVEVNUF9VTkxPQ0siLCJiaWtlTm8iOiIwMDEtMDAwMTIzIiwicmVxdWVzdElkIjoiMDAxLTAxOTNkNGU3LTFkYTAtN2ZhNC1hNTAxLWY0YzdiMTYzMjAzMCIsImlzc3VlTm8iOjEsImRldmljZU5vbmNlIjoic0xHeXM3UzF0cmU0dWJxN3ZMMit2dz09IiwiZXBoZW1lcmFsUHVibGljS2V5IjoiM3A3YmZYdDl3YlRUVzJIQzdPUTFOeitEUThoYmVHZE5yZngrRkcrSUswOD0iLCJsb2NrU3RhdGUiOiJMT0NLRUQiLCJoYXNTZXNzaW9uIjpmYWxzZSwicmVjZW50RXZlbnRzIjpbXSwiYm9vdE5vIjo0LCJlbGFwc2VkTXMiOjYwMDAwfQ==","signature":"NbI86ItRtfBCOokvD1x2DelBXdz2RsbbGa0nagPk8WZPHkS8MkTOt5zfeCmfZFoyxr+MXRg8/hvlziVhZj79AQ=="}}
```

```json
{
  "data": {
    "unlockRequestId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632030",
    "permit": {
      "signedPayload": "eyJwdXJwb3NlIjoiVEVNUF9VTkxPQ0siLCJiaWtlTm8iOiIwMDEtMDAwMTIzIiwicmVudGFsSWQiOiIwMDEtMDE5M2Q0ZTctMWRhMC03ZmE0LWE1MDEtZjRjN2IxNjMyMDAxIiwicmVxdWVzdElkIjoiMDAxLTAxOTNkNGU3LTFkYTAtN2ZhNC1hNTAxLWY0YzdiMTYzMjAzMCIsImRldmljZU5vbmNlIjoic0xHeXM3UzF0cmU0dWJxN3ZMMit2dz09Iiwic2Vzc2lvbktleUVuYyI6Ikl6Q01wQ3k5N2NJdEgxZjVXNC9hZmNWN0plQ2d4NHZUSTY0RWJOemdzaWRnamdUVGNSSjN4Yy9QcU5lM3dHdENKcHJ3NUZ2aGlmUkExd2paVDBaTnJRdTl4S3JaUEZHc1I4b3dWdDhMRkRJPSIsInNlc3Npb25WYWxpZFNlY29uZHMiOjE1NjAwLCJhY2tTZXEiOjQ0LCJzZXJ2ZXJLZXlJZCI6InJudC0wMDEtc2lnbi0yMDI2MTItdjEifQ==",
      "signature": "atRXuuC0GIXbAfYR2SJQ/CIOpwISZyp7MFmhitiXBEeH4Tntn0iqORG6q+bQgIAyRoZRnja3XwrZAhlKBPQCAQ=="
    },
    "sessionKey": "ICEiIyQlJicoKSorLC0uLzAxMjM0NTY3ODk6Ozw9Pj8=",
    "deliverBy": "2026-12-19T14:40:20+09:00",
    "attemptDeadlineAt": "2026-12-19T14:41:00+09:00"
  }
}
```

<a id="api-rnt-09" name="api-rnt-09"></a>

### 2.9 API-RNT-09 진행 중 대여 조회

- GET `/me/rental/rentals/{rentalId}` · F-RNT-10 진행 중 대여 조회(2단계) · R-RNT-10·11, D-RNT-12·128
- 시민 앱이 먼저 중앙 rental(API-RNT-23)에서 지자체와 대여 번호를 받고 이 API를 부릅니다. 중앙 rental이 응답하지 않으면(E2) 앱에 남은 지자체와 대여 번호로 부릅니다. 탈퇴 처리 중 세션도 허용합니다.
- 대여 번호가 본인 것이 아니거나(E3) 진행 중이 아니면 200과 `data: null`로 답합니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | rentalId | string | Y | 대여 번호 | 40자 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data | object | Y | 본인의 진행 중 대여가 아니면 null(E1·E3) |
| 200 | data.rentalId | string | N | 대여 번호 |
| 200 | data.tenantId | string | N | 지자체 번호 |
| 200 | data.bikeNo | string | N | 자전거 식별번호 |
| 200 | data.status | string | N | `RIDING` 이용 중, `OVERDUE` 연체 |
| 200 | data.usageStatus | string | N | `RIDING` 대여 중, `TEMP_LOCKED` 임시잠금 |
| 200 | data.startedAt | string | N | 시작 시각 |
| 200 | data.dueAt | string | N | 반납 예정 시각 |
| 200 | data.remainingSeconds | integer | N | 남은 시간(초). 연체면 0 |
| 200 | data.estimatedOverFee | integer | Y | 지금까지 초과 요금(원, 예상). 연체일 때만. 도난 전환 예정 시각이 지나면 더 늘지 않음(R-RNT-10). 도난 보류 중에도 같음. 대여에 고정한 요금 항목이 없으면 null |
| 200 | data.theftConvertAt | string | Y | 도난 전환 예정 시각. 대여에 고정한 요금 항목이 없으면 지금 시행 중인 정책의 도난 기준으로 계산함(D-RNT-237). 도난 보류 중이거나 그 기준도 없으면 null |
| 200 | data.isTheftHold | boolean | N | 도난 보류 여부. 참이면 화면에 '보류' |
| 200 | data.canConfirmReturn | boolean | N | 반납 확인 버튼. 이용 중·연체면 항상 참(D-RNT-12) |
| 200 | data.canReportReturnFailure | boolean | N | 반납 확인 실패 신고 가능 여부(처리 전 신고가 없음) |
| 200 | data.canReportUnlockFailure | boolean | N | 잠금 해제 실패 신고 가능 여부(처리 전 신고가 없음) |

임시잠금 해제 방법(세션 키 / 예비 경로)은 앱이 세션 키 보유 여부로 정합니다.

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | RNT_INVALID_REQUEST | 번호 형식 오류 | 입력 검증 |

```http
GET /me/rental/rentals/001-0193d4e7-1da0-7fa4-a501-f4c7b1632001 HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
```

```json
{
  "data": {
    "rentalId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
    "tenantId": "001",
    "bikeNo": "001-000123",
    "status": "OVERDUE",
    "usageStatus": "RIDING",
    "startedAt": "2026-12-19T14:00:12+09:00",
    "dueAt": "2026-12-19T15:00:12+09:00",
    "remainingSeconds": 0,
    "estimatedOverFee": 1000,
    "theftConvertAt": "2026-12-19T19:00:12+09:00",
    "isTheftHold": false,
    "canConfirmReturn": true,
    "canReportReturnFailure": true,
    "canReportUnlockFailure": true
  }
}
```

<a id="api-rnt-10" name="api-rnt-10"></a>

### 2.10 API-RNT-10 이용 내역 상세(조회 전환 전)

- GET `/me/rental/rides/{rideId}` · F-RNT-11 이용 내역 조회(3단계) · D-RNT-128·129·197
- 목록(API-RNT-24)의 `detailSource`가 `REGION`인 건의 상세입니다. 조회 전환 뒤에는 Gateway가 지역으로 보내지 않고 API-RNT-25가 답합니다. 응답 필드는 API-RNT-25와 같습니다.
- Gateway는 `X-Tenant-ID`만 확인해 지역을 고르고 `rideId`의 앞자리를 대조하지 않습니다. `rideId` 앞 3자리가 `X-Tenant-ID`와 같은지와 로그인한 본인의 건인지는 rental이 확인합니다(D-RNT-164).
- 이관 대여는 이력 번호로 조회하고 다른 대여와 구분하는 표시를 주지 않습니다. 신고와 처리 결과는 없습니다. 결제 상태는 billing, 적립 마일리지는 mileage에서 앱이 따로 가져옵니다.
- 상세 조회처가 응답하지 않으면(E2) 앱은 목록만 보여 줍니다.
- 1년이 지난 대여(API-RNT-24와 같은 기준)의 상세는 요금이 있어도 열지 않고 404 `RNT_RIDE_NOT_FOUND`로 답합니다(E3, D-RNT-197).

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | rideId | string | Y | 대여 번호 또는 이관 대여의 이력 번호 | 40자. 앞 3자리가 `X-Tenant-ID`와 같음 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.rideId | string | N | 대여 번호 또는 이력 번호 |
| 200 | data.tenantId | string | N | 지자체 번호 |
| 200 | data.bikeNo | string | N | 자전거 식별번호 |
| 200 | data.startedAt | string | N | 시작 시각 |
| 200 | data.endedAt | string | N | 종료 시각 |
| 200 | data.rentStationId | string | N | 대여 대여소 |
| 200 | data.returnStationId | string | Y | 반납 대여소. 반납이 아니면 null |
| 200 | data.endReason | string | N | 종료 사유(1.2) |
| 200 | data.feeAmount | integer | Y | 가장 최근 확정 요금(원). 미확정(S3 E1)이면 null. 이관 대여는 기존 서비스의 요금 |
| 200 | data.legacyFeeUnit | string | Y | 이관 대여의 기존 요금 단위. 그 밖에는 null |
| 200 | data.reports | object[] | N | 신고와 처리 결과. 이관 대여는 빈 배열. 내부 메모는 주지 않음 |
| 200 | data.reports[].reportId | string | N | 신고 번호 |
| 200 | data.reports[].reportType | string | N | `UNLOCK_FAIL`, `RETURN_FAIL` |
| 200 | data.reports[].reportedAt | string | N | 신고 시각 |
| 200 | data.reports[].status | string | N | `RECEIVED`, `FIXED`, `CLOSED` |
| 200 | data.reports[].resolution | string | Y | 처리 방식(1.2) |
| 200 | data.reports[].resolvedAt | string | Y | 처리 시각 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 403 | RNT_TENANT_MISMATCH | `rideId` 앞 3자리가 `X-Tenant-ID`와 다름 | 1.2, D-RNT-164 |
| 404 | RNT_RIDE_NOT_FOUND | 본인의 종료된 대여·이관 대여가 아니거나, 1년이 지난 대여임 | F-RNT-11 3단계(본인 확인), E3 |

```http
GET /me/rental/rides/001-0193d4e7-1da0-7fa4-a501-f4c7b1632001 HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
```

```json
{
  "data": {
    "rideId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
    "tenantId": "001",
    "bikeNo": "001-000123",
    "startedAt": "2026-12-19T14:00:12+09:00",
    "endedAt": "2026-12-19T15:20:40+09:00",
    "rentStationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632101",
    "returnStationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632102",
    "endReason": "RETURNED",
    "feeAmount": 1000,
    "legacyFeeUnit": null,
    "reports": []
  }
}
```

<a id="api-rnt-11" name="api-rnt-11"></a>

### 지역 rental · 자전거 단말

단말 메시지는 Gateway의 `/device`를 거쳐 옵니다. Gateway는 본문을 바꾸지 않고 경로의 자전거 식별번호 앞자리로 지역을 고르며 사용자 헤더를 붙이지 않습니다. 서명은 지역 rental이 확인합니다(Gateway D-GWY-15, F-GWY-03 단말 메시지 보내기). simulator의 가상 단말은 클러스터 안에서 Gateway의 내부 주소로 같은 경로를 부릅니다(Simulator D-SIM-16). 운영 종료 확정만으로 수신을 멈추지 않고, 지역을 철거한 뒤 이전 지자체 번호로 온 메시지는 Gateway가 410으로 답해 받지 않습니다(D-RNT-138).

### 2.11 API-RNT-11 단말 사건 기록 수신

- POST `/device/rental/bikes/{bikeNo}/events` · F-RNT-16 단말 메시지 수신(1·2·7단계) · R-RNT-04·05·06·09, D-RNT-105·146·199
- 사건(해제 실행·해제 결과·임시잠금 해제·잠금 결과·세션 종료)이 생기면 단말이 바로 보냅니다. 단말은 확인 순번을 받을 때까지 1분마다 다시 보냅니다.
- 메시지 서명을 확인합니다. 이전 공개키는 bike가 준 만료 시각 전까지만 받고, 분실·탈취로 뺀 키는 거절합니다. 사건마다 서명과 소속을 확인하고, 아직 처리하지 않은 사건만 API-RNT-04와 같이 판정합니다. 사건 하나의 서명·소속이 틀리면 그 사건만 버리고 이상 건을 남깁니다(`discardedSeqs`). 다시 받아도 결과가 같으므로 확인 순번은 버린 사건을 넘어갑니다. 사건의 대여가 경로의 자전거 것이 아니어도 그 단말이 승인한 대여면 소속이 맞는 것으로 보고, 그 대여의 자전거로 저장하고 판정합니다. 단말을 다른 자전거로 옮긴 뒤 앞 자전거의 사건이 온 것입니다(D-RNT-189). 몇 시간 뒤 늦게 도착해도(E3) 정상 처리합니다. 실패로 끝난 대여 요청의 열림 기록이면 API-RNT-04와 같이 실패 뒤 자전거의 상태와 대여소가 그대로일 때만 대여를 확정합니다(E5). 신고로 자리를 비운 해제 대기 대여 요청인데 자리가 찼으면 확정하지 않고, 그 번호의 잠금 결과는 기록만 합니다(E9). 확정하지 않고 이상 건만 남길 때는 자리 해제(EV-RNT-11)를 함께 보냅니다(E5·E9). 이상 건만 남긴 사건과 기록만 한 사건은 확인 순번에 넣습니다. 중앙 rental이 응답하지 않거나 `ALREADY_RELEASED`로 답했는데 대여 요청은 그대로이면(API-RNT-49) 자리 해제(EV-RNT-11)를 보내고 확정을 미룹니다(E6). 답을 기다리는 사이 대여 요청이 바뀌었으면 한 번 다시 판정하고, 또 바뀌었으면 자리 해제 없이 미룹니다(E10). 미룬 사건과 그 대여의 뒤 사건은 저장하지 않고 확인 순번을 그 앞에서 멈춥니다. 단말이 1분 뒤 다시 보내면 그때 판정합니다. 다른 대여의 사건은 그대로 처리합니다. 사건 시각은 단말의 부팅 번호와 경과 시간으로 계산하므로 도착 시각과 무관합니다.
- 메시지의 송신 시점(부팅 번호, 경과 시간)과 수신 시각으로 시각 기준점을 남깁니다(R-RNT-06, D-RNT-185). 기준점이 바뀌면 판정에 쓰지 않은 사건의 시각을 다시 계산합니다. 처음 받은 시각과 원문은 그대로 둡니다. 재부팅 전에 보낸 메시지가 재부팅 뒤의 메시지보다 늦게 왔고 그 부팅의 기준점이 없으면 기준점을 만들지 않고 사건 시각을 비워 둡니다.
- 현재 공개키로 온 메시지면 마지막 위치 확인 시각과 마지막 LTE 수신 시각을 갱신하고, LTE 이상으로 지정했던 자전거면 해제를 요청합니다(EV-RNT-10). 보낸 지 25분이 지나 도착한 메시지로는 해제하지 않습니다. 25분은 기준점으로 계산한 보낸 시각부터 셉니다. 기준점이 없는 부팅의 첫 메시지는 얼마나 늦었는지 알 수 없어 늦게 와도 해제합니다(D-RNT-188). 이전 공개키로 온 메시지는 사건만 처리합니다(D-RNT-186). 재부팅 전에 보낸 메시지가 재부팅 뒤의 메시지보다 늦게 와도 사건만 처리합니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | bikeNo | string | Y | 자전거 식별번호 | 자전거 사본에 있음 |
| body | deviceKey | string | Y | 서명한 단말 공개키(Base64 44자) | 사본의 현재 키 또는 만료 전 이전 키 |
| body | signedPayload | string | Y | 메시지 서명 대상(Base64). 푼 항목: `bikeNo`, `bootNo`, `elapsedMs`(송신 시점), `eventSeqs[]` | `bikeNo`가 경로와 같음 |
| body | signature | string | Y | 메시지 서명(Base64) | Ed25519 |
| body | events | object[] | Y | 사건 목록. 각 사건은 `signedPayload`, `signature`(1.3의 사건) | 1~100건(안). `eventSeqs`와 개수와 순서가 같고, 순번은 겹치지 않음 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.ackSeq | integer | N | 확인 순번. 빈 곳 없이 처리하거나 버린 마지막 사건 순번. 단말은 이 순번까지 기록을 지움 |
| 200 | data.discardedSeqs | integer[] | N | 서명·소속 오류로 버린 사건 순번(E1). 없으면 빈 배열 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | RNT_INVALID_REQUEST | 형식 오류, 사건 수 초과. 서명은 맞지만 푼 항목이 1.3과 다른 경우도 같음(사건 종류별 `content`의 항목이 빠진 경우, `content`에 DB가 담지 못하는 NUL이나 짝이 없는 서로게이트가 있는 경우 포함). 메시지 전체를 저장하지 않고 확인 순번도 그대로 둠 | 입력 검증 |
| 401 | RNT_DEVICE_SIGNATURE_INVALID | 메시지 서명이 맞지 않음(만료된 이전 키, 뺀 키 포함). 메시지를 버리고 이상 건을 남김 | F-RNT-16 E1 |
| 404 | RNT_BIKE_NOT_FOUND | 등록되지 않은 자전거. 버리고 이상 건을 남김 | F-RNT-16 E2 |

```http
POST /device/rental/bikes/001-000123/events HTTP/1.1
Content-Type: application/json

{"deviceKey":"11qYAYKxCrfVS/7TyWQHOg7hcvPapiMlrwIaaPcHURo=","signedPayload":"eyJiaWtlTm8iOiIwMDEtMDAwMTIzIiwiYm9vdE5vIjozLCJlbGFwc2VkTXMiOjcyMDM2MDAsImV2ZW50U2VxcyI6WzQyLDQzXX0=","signature":"icH3jOxTzFCsCwh2Ts5DDNjnPorjszIoOzzkArdan3EXAN0jHYGkc7e8hRhWk46Z3AgRcxZRhP+MR1iP2SNJAw==","events":[{"signedPayload":"eyJldmVudFNlcSI6NDIsImV2ZW50VHlwZSI6IlVOTE9DS19FWEVDIiwicmVudGFsSWQiOiIwMDEtMDE5M2Q0ZTctMWRhMC03ZmE0LWE1MDEtZjRjN2IxNjMyMDAxIiwicmVxdWVzdElkIjoiMDAxLTAxOTNkNGU3LTFkYTAtN2ZhNC1hNTAxLWY0YzdiMTYzMjAwMSIsImJvb3RObyI6MywiZWxhcHNlZE1zIjo3MjAzMDAwLCJjb250ZW50Ijp7InB1cnBvc2UiOiJSRU5UIiwiZGV2aWNlTm9uY2UiOiJvS0dpbzZTbHBxZW9xYXFycksydXJ3PT0ifX0=","signature":"Yxknl0JKbYwyRdpII0yrOqFT8pzd1v+FrRo1rtUmepp4hiymKogdNrJWTdsc3EmXrvjHqijAJbD7Rfky78lqAw=="},{"signedPayload":"eyJldmVudFNlcSI6NDMsImV2ZW50VHlwZSI6IlVOTE9DS19SRVNVTFQiLCJyZW50YWxJZCI6IjAwMS0wMTkzZDRlNy0xZGEwLTdmYTQtYTUwMS1mNGM3YjE2MzIwMDEiLCJyZXF1ZXN0SWQiOiIwMDEtMDE5M2Q0ZTctMWRhMC03ZmE0LWE1MDEtZjRjN2IxNjMyMDAxIiwiYm9vdE5vIjozLCJlbGFwc2VkTXMiOjcyMDM0MDAsImNvbnRlbnQiOnsicHVycG9zZSI6IlJFTlQiLCJyZXN1bHQiOiJPUEVOX0NPTkZJUk1FRCIsImRldmljZU5vbmNlIjoib0tHaW82U2xwcWVvcWFxcnJLMnVydz09In19","signature":"9ELOxjQro6rxegs2lb1ZSGV0kZ7OhiPnt6Wo6oDD8YhMJ8FKNGVJ8uCk5fdO7qGqdgyGU0gJda+aB3smzbUwCw=="}]}
```

```json
{"data":{"ackSeq":43,"discardedSeqs":[]}}
```

<a id="api-rnt-12" name="api-rnt-12"></a>

### 2.12 API-RNT-12 단말 상태 보고 수신

- POST `/device/rental/bikes/{bikeNo}/status-reports` · F-RNT-16 단말 메시지 수신(1·3~7단계) · R-RNT-04·05, D-RNT-29·82·104·110·151·152·190·192·193·199
- 10분마다 옵니다. 원문은 저장하지 않고 마지막 위치 확인 시각, 마지막 LTE 수신 시각, 마지막 위치(GPS나 대여소 비콘이 있을 때만), 잠금 상태, 배터리, 인식한 비콘을 갱신합니다. 이미 반영한 상태 보고보다 앞서 보낸 보고(`bootNo`, `elapsedMs`로 비교)가 늦게 오면 위치, 잠금 상태, 배터리, 비콘을 갱신하지 않습니다. 재부팅 전에 보낸 보고가 재부팅 뒤의 메시지보다 늦게 오면 두 시각을 갱신하지 않고 LTE 이상도 해제하지 않습니다. 비콘을 인식한 부팅의 시각 기준점이 없으면 인식 시각을 알 수 없으므로 비콘을 비웁니다. 기준점은 API-RNT-11과 같이 남깁니다. 이전 공개키로 온 보고는 사건만 처리합니다(D-RNT-186). 반납 판정에는 쓰지 않습니다.
- 보고에 실린 요청별 해제 실행 기록으로 해제 대기 대여 요청을 판정합니다. 열림 확인이면 R-RNT-04의 자리·상태 조건을 확인해 대여를 확정하고, 미실행이 증명되면(R-RNT-05 3번) 실패를 확정하고, 센서 오류면 이상 건을 남기고 해제 대기를 유지합니다. 미실행은 `deviceKey`가 그 대여 요청을 승인한 단말의 공개키와 같고 경로의 `bikeNo`가 그 대여 요청의 자전거일 때만 봅니다. 교체한 새 단말이나 다른 자전거로 옮긴 앞 단말의 보고에 기록이 없어도 해제 대기로 둡니다(E4, D-RNT-190). 센서 오류나 열림 증거를 이미 받은 대여 요청도 기록이 없는 보고로는 실패를 확정하지 않습니다. 단말이 확인받은 기록을 하루(안) 뒤에 지우기 때문입니다(E7, D-RNT-192). 열림 확인인 요청이 이미 실패로 끝났으면 API-RNT-04와 같이 실패 뒤 자전거의 상태와 대여소가 그대로일 때만 확정합니다(E5). 보고는 같은 기록을 10분마다 다시 싣습니다. 이미 이상 건(`OPEN_AFTER_FAIL`)만 남긴 대여 요청은 해제 대기든 실패든 확정하지 않고 이상 건도 더 남기지 않습니다(E5·E9). 센서 오류 이상 건(`SENSOR_ERROR`)도 요청 번호마다 한 건이라 더 남기지 않습니다(E8, D-RNT-193). 중앙 rental이 응답하지 않거나 `ALREADY_RELEASED`로 답했는데 대여 요청은 그대로이면 자리 해제(EV-RNT-11)를 보내고 다음 보고 때 다시 판정합니다(E6). 답을 기다리는 사이 대여 요청이 바뀌었으면 E10을 따릅니다.
- 잠금 상태가 열림인데 그 자전거의 대여 요청도 대여도 없으면 이상 건(무단 열림)을 남깁니다. 이용 상태가 바뀐 뒤에 보낸 보고일 때만 봅니다. 재부팅 전에 보낸 보고가 재부팅 뒤의 메시지보다 늦게 오면 보지 않습니다. 대여 없는 미회수 자전거의 비콘 인식은 자동 발견·신호 복구(F-RNT-09 A1·A2)로 이어지고, 둘 다 해당하면 신호 복구로 처리합니다(D-RNT-238). 재부팅 전에 보낸 보고가 재부팅 뒤의 메시지보다 늦게 오면 이것도 하지 않습니다. LTE 이상으로 지정했던 자전거면 API-RNT-11과 같이 해제를 요청합니다(EV-RNT-10, D-RNT-188).
- 아직 보내지 못한 사건이 실려 있으면 API-RNT-11과 같이 처리합니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | bikeNo | string | Y | 자전거 식별번호 | 자전거 사본에 있음 |
| body | deviceKey | string | Y | 서명한 단말 공개키(Base64) | API-RNT-11과 같음 |
| body | signedPayload | string | Y | 상태 보고 서명 대상(Base64). 푼 항목은 아래 표 | `bikeNo`가 경로와 같음 |
| body | signature | string | Y | 단말 서명(Base64) | Ed25519 |
| body | events | object[] | N | 아직 보내지 못한 사건. API-RNT-11의 `events`와 같음 | 0~100건(안) |

| 상태 보고를 푼 항목 | 타입 | 뜻 |
|---|---|---|
| bikeNo | string | 자전거 식별번호 |
| bootNo, elapsedMs | integer | 보고 시점의 부팅 번호와 부팅 후 경과 시간 |
| lockState | string | `LOCKED`, `OPEN` |
| hasSession | boolean | 세션 보유 여부 |
| batteryPercent | integer | 배터리 잔량(0~100) |
| gps[] | object[] | 1분 간격 GPS 측정(`latitude`, `longitude`, `horizontalErrorM`, `elapsedMs`). 없으면 빈 배열(GPS 미확인) |
| unlockRecords[] | object[] | 요청별 최근 해제 실행 기록. `requestId`, `isExecuted`, `result`(`OPEN_CONFIRMED` 열림 확인, `SENSOR_ERROR` 센서 오류, `NONE` 결과 없음) |
| beacon | object | 최근 인식한 자기 지자체 대표 비콘 한 쌍(`tenantId`, `beaconId`, `rssi`(−127~20), 인식 당시 `bootNo`·`elapsedMs`). 움직임을 감지하면 단말이 지워 null |
| otherBeacon | object | 다른 지자체 안내용 비콘 한 쌍. 항목은 `beacon`과 같고, 인식 당시 `bootNo`·`elapsedMs`로 미회수가 된 뒤에 인식했는지 봄(F-RNT-09 E2). 움직임을 감지하면 단말이 지움. 없으면 null |
| eventSeqs[] | integer[] | 함께 실은 사건 순번 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.ackSeq | integer | N | 확인 순번 |
| 200 | data.discardedSeqs | integer[] | N | 버린 사건 순번. 없으면 빈 배열 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | RNT_INVALID_REQUEST | 형식 오류. API-RNT-11과 같음 | 입력 검증 |
| 401 | RNT_DEVICE_SIGNATURE_INVALID | 서명이 맞지 않음. 버리고 이상 건을 남김 | F-RNT-16 E1 |
| 404 | RNT_BIKE_NOT_FOUND | 등록되지 않은 자전거. 버리고 이상 건을 남김 | F-RNT-16 E2 |

```http
POST /device/rental/bikes/001-000123/status-reports HTTP/1.1
Content-Type: application/json

{"deviceKey":"11qYAYKxCrfVS/7TyWQHOg7hcvPapiMlrwIaaPcHURo=","signedPayload":"eyJiaWtlTm8iOiIwMDEtMDAwMTIzIiwiYm9vdE5vIjozLCJlbGFwc2VkTXMiOjc4MDAwMDAsImxvY2tTdGF0ZSI6Ik9QRU4iLCJoYXNTZXNzaW9uIjp0cnVlLCJiYXR0ZXJ5UGVyY2VudCI6MTAwLCJncHMiOlt7ImxhdGl0dWRlIjozNy41NjY1LCJsb25naXR1ZGUiOjEyNi45NzgsImhvcml6b250YWxFcnJvck0iOjguNSwiZWxhcHNlZE1zIjo3NzQwMDAwfSx7ImxhdGl0dWRlIjozNy41NjY4LCJsb25naXR1ZGUiOjEyNi45Nzg1LCJob3Jpem9udGFsRXJyb3JNIjo3LjksImVsYXBzZWRNcyI6NzgwMDAwMH1dLCJ1bmxvY2tSZWNvcmRzIjpbeyJyZXF1ZXN0SWQiOiIwMDEtMDE5M2Q0ZTctMWRhMC03ZmE0LWE1MDEtZjRjN2IxNjMyMDAxIiwiaXNFeGVjdXRlZCI6dHJ1ZSwicmVzdWx0IjoiT1BFTl9DT05GSVJNRUQifV0sImJlYWNvbiI6bnVsbCwib3RoZXJCZWFjb24iOm51bGwsImV2ZW50U2VxcyI6W119","signature":"FlBEkFvVAsniDqWyXoq1dsJq0TRAQhVGVJk5bEQ3IbO5+IQ7WrEx0242Q9kJk0r/BtSeciQjDyq1pYzJeBruAQ==","events":[]}
```

```json
{"data":{"ackSeq":43,"discardedSeqs":[]}}
```

<a id="api-rnt-13" name="api-rnt-13"></a>

### 지역 rental · 관리자

지자체 관리자는 `/admin/rental/...`로 자기 지자체만, 중앙 관리자는 `/central/rental/...`에 `X-Tenant-ID`로 고른 한 지자체만 조회합니다(R-RNT-13, D-RNT-145). 중앙 관리자는 읽기만 합니다. 운영 종료한 지자체는 정리 완료 전까지 중앙 MASTER가 API-RNT-18~21을 씁니다(D-RNT-58). 이용자는 가린 값으로 줍니다.

### 2.13 API-RNT-13 대여·반납 내역 목록

- GET `/admin/rental/rentals` · `/central/rental/rentals` · F-RNT-12 대여·반납 내역 조회 · R-RNT-13, D-RNT-145
- 조회 전환 뒤의 이전 지자체 번호는 API-RNT-26이 답합니다.
- 이관 대여도 `status`가 `ENDED`인 대여로 함께 줍니다. 구분하는 표시는 없습니다(D-RNT-215).

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| query | from | string | N | 기간 시작(대여 시작 날짜, KST) | `YYYY-MM-DD`. 없으면 `to`까지 7일(안). `to`가 2026-12-29면 2026-12-23부터. 진행 중인 대여만 거를 때(`status`가 `RIDING`·`OVERDUE`이거나 `usageStatus`를 보냄)는 7일을 적용하지 않고 시작 날짜와 관계없이 모두 찾음 |
| query | to | string | N | 기간 끝 | `YYYY-MM-DD`. 없으면 오늘. `from` 이상 |
| query | stationId | string | N | 대여 또는 반납 대여소 | 그 지자체의 대여소 |
| query | endReason | string | N | 종료 사유 | 1.2의 값 |
| query | status | string | N | 대여 상태 | `RIDING`, `OVERDUE`, `ENDED` |
| query | usageStatus | string | N | 진행 중 대여의 자전거 이용 상태 | `RIDING`, `TEMP_LOCKED` |
| query | cursor | string | N | 다음 위치 | 직전 `page.nextCursor` |
| query | size | integer | N | 페이지 크기 | 1~100, 기본 20(안) |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data[].rentalId | string | N | 대여 번호. 이관 대여는 이력 번호 |
| 200 | data[].bikeNo | string | N | 자전거 식별번호 |
| 200 | data[].userMasked | string | Y | 이용자(가린 값). 탈퇴 확정으로 연결을 끊었으면 null |
| 200 | data[].status | string | N | 대여 상태 |
| 200 | data[].usageStatus | string | Y | 진행 중일 때 자전거 이용 상태 |
| 200 | data[].startedAt | string | N | 시작 시각 |
| 200 | data[].dueAt | string | Y | 반납 예정 시각. 이관 대여는 원본에 없어 null |
| 200 | data[].endedAt | string | Y | 종료 시각 |
| 200 | data[].rentStationId | string | N | 대여 대여소 |
| 200 | data[].returnStationId | string | Y | 반납 대여소 |
| 200 | data[].endReason | string | Y | 종료 사유 |
| 200 | data[].feeRevision | integer | N | 마지막 확정 차수. 0이면 미확정. 이관 대여는 확정 차수가 없어 0 |
| 200 | data[].feeAmount | integer | Y | 가장 최근 확정 요금(원). 이관 대여는 기존 서비스의 요금 |
| 200 | page | object | N | `nextCursor`, `size` |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | RNT_INVALID_REQUEST | 조건 형식 오류 | 입력 검증 |
| 403 | RNT_ACCESS_DENIED | 범위 밖 지자체(소속이 다른 지자체 관리자, 다른 지자체의 대여소 조건) | F-RNT-12 E1 |

```http
GET /admin/rental/rentals?from=2026-12-19&to=2026-12-19&endReason=RETURNED&size=1 HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
```

```json
{
  "data": [
    {
      "rentalId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
      "bikeNo": "001-000123",
      "userMasked": "0193****2040",
      "status": "ENDED",
      "usageStatus": null,
      "startedAt": "2026-12-19T14:00:12+09:00",
      "dueAt": "2026-12-19T15:00:12+09:00",
      "endedAt": "2026-12-19T15:20:40+09:00",
      "rentStationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632101",
      "returnStationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632102",
      "endReason": "RETURNED",
      "feeRevision": 1,
      "feeAmount": 1000
    }
  ],
  "page": {"nextCursor": null, "size": 1}
}
```

<a id="api-rnt-14" name="api-rnt-14"></a>

### 2.14 API-RNT-14 대여·반납 내역 상세

- GET `/admin/rental/rentals/{rentalId}` · `/central/rental/rentals/{rentalId}` · F-RNT-12 대여·반납 내역 조회 · R-RNT-13, D-RNT-179
- API-RNT-13의 항목에 요금 정정 이력과 신고·처리 결과, 신고를 처리할 때 볼 자료(`lastLock`, `hasSessionEndEvidence`, `correctionEnd`)를 붙입니다. 자료가 없어도 신고 처리는 제출할 수 있습니다. 최종 판정은 제출한 순간 API-RNT-30이 합니다.
- 이관 대여는 `fees`와 `reports`가 빈 배열이고 `isTheftHold`와 `isFeePending`은 거짓입니다. `dueAt`, `isLateReturn`, `lastLock`, `hasSessionEndEvidence`, `correctionEnd`는 null입니다(D-RNT-215).

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | rentalId | string | Y | 대여 번호 또는 이력 번호 | 그 지자체의 대여 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.(API-RNT-13의 항목) | — | — | 목록과 같은 필드 |
| 200 | data.isTheftHold | boolean | N | 도난 보류 여부 |
| 200 | data.isLateReturn | boolean | Y | 늦은 반납 표시. 종료 전과 이관 대여는 null |
| 200 | data.isFeePending | boolean | N | 요금 항목이 없어 첫 확정을 미룬 대여(S3 E1) |
| 200 | data.lastLock | object | Y | 이 대여의 마지막 잠금 판정. 잠금 판정이 없으면 null |
| 200 | data.lastLock.lockedAt | string | N | 잠근 시각 |
| 200 | data.lastLock.result | string | N | 판정 결과. `RETURNED` 반납, `TEMP_LOCKED` 반납 불가(임시잠금), `FOUND` 자동 발견·신호 복구, `RECORDED` 기록만 함 |
| 200 | data.lastLock.denyReason | string | Y | 반납 불가 사유. `TEMP_LOCKED`일 때만. `NO_BEACON` 비콘을 인식하지 못함, `BEACON_UNKNOWN` 비콘 확인 불가, `STATION_CLOSED` 운영하지 않는 대여소, `GPS_TOO_FAR` GPS 거리 초과, `OTHER_TENANT` 다른 지자체 대여소 |
| 200 | data.lastLock.stationId | string | Y | 판정에 쓴 비콘이 설치된 대여소. 비콘을 고르지 못했으면 null |
| 200 | data.lastLock.distanceM | integer | Y | 대여소와의 거리(m). 쓸 수 있는 GPS가 모자라거나 대여소가 없으면 null |
| 200 | data.hasSessionEndEvidence | boolean | Y | 그 대여 번호의 `SESSION_END` 사건(단말이 LTE로 보낸 것이나 세션 종료 증거의 `recentEvents[]`에 담긴 것)이 있으면 참, 없으면 거짓. 기록이 보존 기간이 지나 지워졌을 수 있으면 null(알 수 없음). 대여를 시작한 지 90일이 지났고 Rent ERD 6장의 남기는 조건에 들지 않는 대여가 해당 |
| 200 | data.correctionEnd | object | Y | 처리 전 신고를 지금 보정하면 적용될 종료 시각(S3의 관리자 보정의 종료 시각). 반납 확인 실패와 대여 요청 대상 잠금 해제 실패는 반납 보정, 임시잠금 대상 잠금 해제 실패는 종료 후 점검(F-RNT-07 E5로 거절될 대여면 반납 보정)으로 계산함. 요금 없이 종료를 고르면 이 값과 상관없이 신고 시각임. 처리 전 신고가 없거나, 보정할 수 없는 대여(F-RNT-07 E4)면 null |
| 200 | data.correctionEnd.basis | string | N | 근거. `LAST_LOCK` 마지막 잠금 시각, `REPORTED_AT` 신고 시각, `SITE_CHECK` 지금 대여 중이라 반납 보정에 현장 확인 시각이 필요함(F-RNT-07 E5), `THEFT_CONVERTED_AT` 도난 전환된 대여인데 계산한 시각이 전환 시각보다 앞이 아니어서 종료 시각과 요금이 바뀌지 않음 |
| 200 | data.correctionEnd.endedAt | string | Y | 적용될 종료 시각. `basis`가 `SITE_CHECK`면 null, `THEFT_CONVERTED_AT`이면 전환 시각 |
| 200 | data.correctionEnd.lastUnlockedAt | string | Y | `basis`가 `SITE_CHECK`일 때 마지막으로 풀린 시각(시각 범위의 늦은 쪽. 계산할 수 없으면 R-RNT-06에 따라 앞선 사건의 늦은 쪽). 현장 확인 시각은 이 시각과 신고 시각보다 모두 뒤여야 함. 풀린 기록이 없거나, 앞선 사건의 시각도 알 수 없거나, `basis`가 다른 값이면 null |
| 200 | data.fees | object[] | N | 차수별 요금 정정 이력. 미확정이면 빈 배열 |
| 200 | data.fees[].revision | integer | N | 확정 차수 |
| 200 | data.fees[].amount | integer | N | 그 차수의 확정 요금(원) |
| 200 | data.fees[].endReason | string | N | 그 차수의 종료 사유 |
| 200 | data.fees[].endedAt | string | N | 그 차수의 종료 시각 |
| 200 | data.fees[].correctionCause | string | Y | 정정 원인. 차수 2 이상에만 |
| 200 | data.fees[].confirmedAt | string | N | 확정한 시각 |
| 200 | data.fees[].billingResult | string | Y | billing 처리 결과. `APPLIED` 반영 완료, `REJECTED` 최종 거절, `SUPERSEDED` 더 큰 차수의 반영 완료로 멈춤. 받기 전에는 null |
| 200 | data.reports | object[] | N | 신고와 처리 결과. API-RNT-10의 `reports`와 같음 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 403 | RNT_ACCESS_DENIED | 범위 밖 지자체 | F-RNT-12 E1 |
| 404 | RNT_RENTAL_NOT_FOUND | 그 지자체에 없는 번호 | 입력 검증 |

```http
GET /central/rental/rentals/001-0193d4e7-1da0-7fa4-a501-f4c7b1632001 HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
```

```json
{
  "data": {
    "rentalId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
    "bikeNo": "001-000123",
    "userMasked": "0193****2040",
    "status": "ENDED",
    "usageStatus": null,
    "startedAt": "2026-12-19T14:00:12+09:00",
    "dueAt": "2026-12-19T15:00:12+09:00",
    "endedAt": "2026-12-19T15:20:40+09:00",
    "rentStationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632101",
    "returnStationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632102",
    "endReason": "RETURNED",
    "feeRevision": 1,
    "feeAmount": 1000,
    "isTheftHold": false,
    "isLateReturn": true,
    "isFeePending": false,
    "lastLock": {
      "lockedAt": "2026-12-19T15:20:40+09:00",
      "result": "RETURNED",
      "denyReason": null,
      "stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632102",
      "distanceM": 12
    },
    "hasSessionEndEvidence": false,
    "correctionEnd": null,
    "fees": [
      {
        "revision": 1,
        "amount": 1000,
        "endReason": "RETURNED",
        "endedAt": "2026-12-19T15:20:40+09:00",
        "correctionCause": null,
        "confirmedAt": "2026-12-19T15:20:45+09:00",
        "billingResult": "APPLIED"
      }
    ],
    "reports": []
  }
}
```

<a id="api-rnt-15" name="api-rnt-15"></a>

### 2.15 API-RNT-15 자전거 목록

- GET `/admin/rental/bikes` · `/central/rental/bikes` · F-RNT-13 자전거 목록·상태 이력 조회 · R-RNT-13, D-RNT-145
- 운영 상태와 지정 사유는 관리자 웹이 bike에서 따로 가져옵니다([Bike API-BIK-02·05](../bike/Bike_API명세서.md)). report의 관리자 화면도 이 목록으로 자전거를 확인합니다(조회 기능을 따로 두지 않음).
- 범위 밖 자전거(E1)는 결과에 없습니다. 자전거 식별번호 순으로 줍니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| query | bikeNo | string | N | 자전거 식별번호(한 대 조회) | 형식 |
| query | stationId | string | N | 현재 대여소 | 그 지자체의 대여소 |
| query | usageStatus | string | N | 이용 상태(미배치 포함) | 1.2의 값 |
| query | isSignalLost | boolean | N | 신호 끊김 여부 | |
| query | cursor | string | N | 다음 위치 | |
| query | size | integer | N | 페이지 크기 | 1~100, 기본 20(안) |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data[].bikeNo | string | N | 자전거 식별번호 |
| 200 | data[].usageStatus | string | N | 이용 상태 |
| 200 | data[].unrecoveredReason | string | Y | 미회수일 때 회수 사유 |
| 200 | data[].currentStationId | string | Y | 현재 대여소 |
| 200 | data[].lastLatitude | number | Y | 마지막 위치(위도). GPS 미확인이면 null |
| 200 | data[].lastLongitude | number | Y | 마지막 위치(경도) |
| 200 | data[].locatedAt | string | Y | 마지막 위치 확인 시각 |
| 200 | data[].isSignalLost | boolean | N | 신호 끊김 |
| 200 | data[].lteReceivedAt | string | Y | 마지막 LTE 수신 시각 |
| 200 | data[].isLongUnrecovered | boolean | N | 장기 미회수 여부 |
| 200 | data[].hasPendingRestriction | boolean | N | bike가 아직 반영하지 않은 사용 제한 지정이 있는지 |
| 200 | page | object | N | `nextCursor`, `size` |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | RNT_INVALID_REQUEST | 조건 형식 오류 | 입력 검증 |
| 403 | RNT_ACCESS_DENIED | 범위 밖 지자체 | R-RNT-13 |

```http
GET /admin/rental/bikes?usageStatus=IDLE&size=1 HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
```

```json
{
  "data": [
    {
      "bikeNo": "001-000123",
      "usageStatus": "IDLE",
      "unrecoveredReason": null,
      "currentStationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632102",
      "lastLatitude": 37.5665,
      "lastLongitude": 126.978,
      "locatedAt": "2026-12-19T15:30:00+09:00",
      "isSignalLost": false,
      "lteReceivedAt": "2026-12-19T15:30:00+09:00",
      "isLongUnrecovered": false,
      "hasPendingRestriction": false
    }
  ],
  "page": {"nextCursor": "001-000123", "size": 1}
}
```

<a id="api-rnt-16" name="api-rnt-16"></a>

### 2.16 API-RNT-16 자전거 이용 상태 변경 이력

- GET `/admin/rental/bikes/{bikeNo}/usage-histories` · `/central/rental/bikes/{bikeNo}/usage-histories` · F-RNT-13 자전거 목록·상태 이력 조회 · NF-RNT-15
- 최근 변경부터 줍니다. 이력은 1년 보존합니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | bikeNo | string | Y | 자전거 식별번호 | 그 지자체의 자전거 |
| query | cursor | string | N | 다음 위치 | |
| query | size | integer | N | 페이지 크기 | 1~100, 기본 20(안) |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data[].historyId | string | N | 이력 번호 |
| 200 | data[].changedAt | string | N | 바뀐 시각 |
| 200 | data[].fromStatus | string | Y | 바뀌기 전 이용 상태. 처음 만든 행은 null |
| 200 | data[].toStatus | string | N | 바뀐 뒤 이용 상태 |
| 200 | data[].toReason | string | Y | 미회수가 됐을 때의 회수 사유 |
| 200 | data[].fromStationId | string | Y | 바뀌기 전 대여소 |
| 200 | data[].toStationId | string | Y | 바뀐 뒤 대여소 |
| 200 | data[].causeType | string | N | 바뀐 계기(아래 값) |
| 200 | data[].causeId | string | Y | 계기의 번호(대여 번호, 스캔 고유값, 신고 번호, 결정 이력 번호 등) |
| 200 | data[].actorId | string | Y | 사람이 한 처리면 그 계정 번호 |
| 200 | page | object | N | `nextCursor`, `size` |

`causeType` 값: `REGISTERED` 자전거 등록, `RENT_APPROVED` 승인(선점), `RENT_CONFIRMED` 대여 확정, `RENT_FAILED` 실패 확정, `LATE_OPEN` 실패 뒤 늦은 열림, `TEMP_LOCKED` 반납 불가, `TEMP_UNLOCKED` 임시잠금 해제, `RETURNED` 반납, `ADMIN_FIX` 관리자 보정, `THEFT_CONVERTED` 도난 전환, `THEFT_REPORTED` 대여자 도난 신고, `FOUND` 발견 처리, `AUTO_FOUND` 자동 발견, `SIGNAL_RESTORED` 신호 복구, `AUTO_LOST` 자동 분실, `NOT_FOUND` 미발견, `LOCATION_FIX` 위치 정정, `COLLECT` 수거, `RECOVER` 회수, `DOCK` 거치, `CENTER_LOAD` 센터 상차, `CENTER_UNLOAD` 센터 하차, `CENTER_INTAKE` 정비센터 입고, `RECOVERY_FAIL` 회수 실패 신고, `REPAIR_DONE` 센터 정비 완료.

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | RNT_INVALID_REQUEST | 페이지 크기·`cursor` 오류 | 입력 검증 |
| 403 | RNT_ACCESS_DENIED | 범위 밖 지자체 | R-RNT-13 |
| 404 | RNT_BIKE_NOT_FOUND | 범위 밖이거나 없는 자전거 | F-RNT-13 E1 |

```http
GET /admin/rental/bikes/001-000123/usage-histories?size=1 HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
```

```json
{
  "data": [
    {
      "historyId": "8841",
      "changedAt": "2026-12-19T15:20:45+09:00",
      "fromStatus": "RIDING",
      "toStatus": "IDLE",
      "toReason": null,
      "fromStationId": null,
      "toStationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632102",
      "causeType": "RETURNED",
      "causeId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
      "actorId": null
    }
  ],
  "page": {"nextCursor": "8841", "size": 1}
}
```

<a id="api-rnt-17" name="api-rnt-17"></a>

### 2.17 API-RNT-17 도난·분실 목록

- GET `/admin/rental/unrecovered-bikes` · `/central/rental/unrecovered-bikes` · F-RNT-14 도난·분실 목록 조회 · R-RNT-13, D-RNT-99
- 최근에 미회수가 된 자전거부터 줍니다. 미회수가 된 시각과 원인은 그 자전거의 가장 최근 미회수 이력에서 읽습니다(D-RNT-223).

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| query | unrecoveredReason | string | N | 회수 사유 | `THEFT`, `LOST`, `UNLOCK_FAIL` |
| query | isLongUnrecovered | boolean | N | 장기 미회수 여부 | |
| query | from | string | N | 미회수가 된 날짜 시작(KST) | `YYYY-MM-DD` |
| query | to | string | N | 미회수가 된 날짜 끝 | `from` 이상 |
| query | cursor | string | N | 다음 위치 | |
| query | size | integer | N | 페이지 크기 | 1~100, 기본 20(안) |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data[].bikeNo | string | N | 자전거 식별번호 |
| 200 | data[].unrecoveredReason | string | N | 회수 사유 |
| 200 | data[].unrecoveredAt | string | N | 미회수가 된 시각 |
| 200 | data[].causeType | string | N | 원인(API-RNT-16의 `causeType`) |
| 200 | data[].causeId | string | Y | 원인 번호(대여 번호, 신고 번호 등). 자동 분실은 null |
| 200 | data[].lostCause | string | Y | 분실 원인 |
| 200 | data[].preLostStationId | string | Y | 분실 전 대여소 |
| 200 | data[].lastLatitude | number | Y | 마지막 위치(위도) |
| 200 | data[].lastLongitude | number | Y | 마지막 위치(경도) |
| 200 | data[].locatedAt | string | Y | 마지막 위치 확인 시각 |
| 200 | data[].isSignalLost | boolean | N | 신호 끊김 |
| 200 | data[].isLongUnrecovered | boolean | N | 장기 미회수 여부 |
| 200 | data[].recoveryFailedAt | string | Y | 회수 실패 신고 시각 |
| 200 | page | object | N | `nextCursor`, `size` |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | RNT_INVALID_REQUEST | 조건 형식 오류 | 입력 검증 |
| 403 | RNT_ACCESS_DENIED | 범위 밖 지자체 | F-RNT-14 E1 |

```http
GET /admin/rental/unrecovered-bikes?unrecoveredReason=LOST&size=1 HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
```

```json
{
  "data": [
    {
      "bikeNo": "001-000124",
      "unrecoveredReason": "LOST",
      "unrecoveredAt": "2026-12-18T09:10:00+09:00",
      "causeType": "AUTO_LOST",
      "causeId": null,
      "lostCause": "AUTO",
      "preLostStationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632101",
      "lastLatitude": 37.5651,
      "lastLongitude": 126.9895,
      "locatedAt": "2026-12-17T09:00:00+09:00",
      "isSignalLost": true,
      "isLongUnrecovered": false,
      "recoveryFailedAt": null
    }
  ],
  "page": {"nextCursor": null, "size": 1}
}
```

<a id="api-rnt-18" name="api-rnt-18"></a>

### 2.18 API-RNT-18 관리자 예외 목록

- GET `/admin/rental/exceptions` · `/central/rental/exceptions` · F-RNT-15 관리자 예외 목록 · R-RNT-13, D-RNT-58
- 관리자 이관된 대여 요청과 이상 건을 생긴 순서로 줍니다. 시민 신고는 report의 신고 목록에서 봅니다. `/central` 경로는 중앙 MASTER가 운영 종료한 지자체를 골랐을 때만 허용합니다.
- 이관된 대여 요청은 해제 대기면 `OPEN`, 결과가 정해졌으면 `CLOSED`입니다. `closedAt`은 결과가 정해진 시각이고, 관리자가 정하지 않았으면 `closedBy`는 `SYSTEM`입니다. `anomalyType`, `relatedId`, `evidence`는 null입니다. `anomalyType`으로 거르면 이관된 대여 요청은 나오지 않습니다(D-RNT-224).
- `nextAction`은 종류로 정하며 닫힌 건에도 같은 값을 줍니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| query | kind | string | N | `ESCALATED_REQUEST` 관리자 이관된 대여 요청, `ANOMALY` 이상 건 | 값 목록 |
| query | anomalyType | string | N | 이상 건 종류 | 아래 값 |
| query | status | string | N | 처리 상태 | `OPEN`(기본), `CLOSED` |
| query | from | string | N | 생긴 날짜 시작(KST) | `YYYY-MM-DD` |
| query | to | string | N | 생긴 날짜 끝 | `from` 이상 |
| query | cursor | string | N | 다음 위치 | |
| query | size | integer | N | 페이지 크기 | 1~100, 기본 20(안) |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data[].kind | string | N | `ESCALATED_REQUEST`, `ANOMALY` |
| 200 | data[].exceptionId | string | N | 대여 요청 번호 또는 이상 건 번호 |
| 200 | data[].anomalyType | string | Y | 이상 건 종류 |
| 200 | data[].bikeNo | string | Y | 자전거 식별번호 |
| 200 | data[].stationId | string | Y | 대여소 |
| 200 | data[].relatedId | string | Y | 관련 번호(대여 번호, 대여 요청 번호, 신고 번호 등) |
| 200 | data[].evidence | object | Y | 근거. 종류마다 항목이 다름 |
| 200 | data[].status | string | N | `OPEN`, `CLOSED` |
| 200 | data[].occurredAt | string | N | 생긴 시각(이관된 대여 요청은 이관 시각) |
| 200 | data[].closedBy | string | Y | 닫은 관리자 계정 번호. 시스템이 닫았으면 `SYSTEM` |
| 200 | data[].closedAt | string | Y | 닫은 시각 |
| 200 | data[].nextAction | string | N | `DECIDE_REQUEST` API-RNT-21, `CONFIRM_FEE` API-RNT-20, `CLOSE` 확인 후 API-RNT-19, `STATION_INSPECTION` station 점검 건에서 처리, `MANUAL_RECOVERY` field-ops에서 기존 배송기사에게 수동 배정(Field-ops D-FOP-08) |
| 200 | page | object | N | `nextCursor`, `size` |

`anomalyType` 값(23가지): `UNAUTHORIZED_OPEN` 무단 열림, `BAD_SIGNATURE` 서명 불일치, `NOT_OWNED` 소속 오류, `OPEN_AFTER_FAIL` 실패 후 열림 증거, `SENSOR_ERROR` 센서 오류, `GPS_TOO_FAR` GPS 거리 초과, `GPS_SHORT` GPS 부족, `BEACON_NOT_INSTALLED` 설치되지 않은 비콘, `BEACON_SCAN_FAULT` 단말 비콘 인식 이상, `UNLOCK_AFTER_END` 종료된 대여의 임시잠금 해제, `LOCK_AFTER_END` 종료된 대여의 잠금, `AUTO_FOUND` 자동 발견, `TIME_GAP` 시각 추정 차이, `FEE_DELAY` 요금 반영 지연, `FEE_REJECTED` 요금 정정 최종 거절, `STOCK_MISMATCH` 재고 수량 어긋남, `SIGNATURE_REPEAT` 서명 불일치 반복 보고, `LTE_SHADOW` LTE 음영 의심, `BEACON_SUSPECT` 비콘 이상 의심, `FOUND_OTHER_TENANT` 다른 지자체 대여소에서 발견, `NO_FEE_ITEMS` 요금 항목 없음, `UNKNOWN_RENTAL` 모르는 대여 번호, `RECOVERY_FAIL` 회수 실패.

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | RNT_INVALID_REQUEST | 조건 형식 오류 | 입력 검증 |
| 403 | RNT_ACCESS_DENIED | 범위 밖 지자체. 중앙 MASTER가 운영 종료하지 않은 지자체를 고름. 중앙 GENERAL | R-RNT-13 |

```http
GET /admin/rental/exceptions?kind=ANOMALY&status=OPEN&size=1 HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
```

```json
{
  "data": [
    {
      "kind": "ANOMALY",
      "exceptionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632050",
      "anomalyType": "NO_FEE_ITEMS",
      "bikeNo": "001-000123",
      "stationId": null,
      "relatedId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
      "evidence": {"startedAt": "2026-12-19T14:00:12+09:00", "endedAt": "2026-12-19T15:20:40+09:00"},
      "status": "OPEN",
      "occurredAt": "2026-12-19T15:20:45+09:00",
      "closedBy": null,
      "closedAt": null,
      "nextAction": "CONFIRM_FEE"
    }
  ],
  "page": {"nextCursor": null, "size": 1}
}
```

<a id="api-rnt-19" name="api-rnt-19"></a>

### 2.19 API-RNT-19 이상 건 확인 후 닫기

- POST `/admin/rental/anomalies/{anomalyId}/closures` · `/central/rental/anomalies/{anomalyId}/closures` · F-RNT-15 관리자 예외 목록(이상 건 처리) · R-RNT-13
- 처리 상태가 `OPEN`일 때만 닫고 처리자와 시각을 남깁니다. 요금 항목 없음(`NO_FEE_ITEMS`)은 API-RNT-20으로만 닫습니다. 요금 반영 지연은 반영이 끝나면 시스템도 닫습니다(F-RNT-22).

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | anomalyId | string | Y | 이상 건 번호 | UUIDv7 |
| body | memo | string | N | 확인 메모 | 500자 이하(안) |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.anomalyId | string | N | 이상 건 번호 |
| 200 | data.status | string | N | `CLOSED` |
| 200 | data.closedBy | string | N | 처리한 관리자 계정 번호 |
| 200 | data.closedAt | string | N | 닫은 시각 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | RNT_INVALID_REQUEST | 메모가 500자를 넘음 | 입력 검증 |
| 403 | RNT_ACCESS_DENIED | 범위 밖 지자체, 권한 없음. 운영 종료 지자체인데 중앙 MASTER가 아님 | R-RNT-13 |
| 404 | RNT_ANOMALY_NOT_FOUND | 그 지자체에 없는 이상 건 | 입력 검증 |
| 409 | RNT_ANOMALY_ALREADY_CLOSED | 이미 닫힘(시스템이 닫은 경우 포함) | F-RNT-15 처리 표 |
| 409 | RNT_ANOMALY_NOT_CLOSABLE | 요금 항목 없음처럼 정해진 절차로만 닫는 종류 | F-RNT-15 요금 항목 없음 처리 |

```http
POST /admin/rental/anomalies/0193d4e7-1da0-7fa4-a501-f4c7b1632051/closures HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
Content-Type: application/json

{"memo":"현장 확인함"}
```

```json
{"data":{"anomalyId":"0193d4e7-1da0-7fa4-a501-f4c7b1632051","status":"CLOSED","closedBy":"0193d4e7-1da0-7fa4-a501-f4c7b1632060","closedAt":"2026-12-19T16:00:00+09:00"}}
```

<a id="api-rnt-20" name="api-rnt-20"></a>

### 2.20 API-RNT-20 요금 항목 없음 건의 정책 버전 지정·확정

- POST `/admin/rental/anomalies/{anomalyId}/fee-confirmations` · `/central/rental/anomalies/{anomalyId}/fee-confirmations` · F-RNT-15 관리자 예외 목록(요금 항목 없음 처리) · S3 E1, R-RNT-10, D-RNT-141
- 해당 지자체 MASTER만, 운영 종료 뒤에는 중앙 MASTER만 처리합니다. 금액을 직접 입력하지 않고 정책 버전을 지정하면 rental이 그 버전의 요금 항목으로 계산합니다.
- 아직 미확정인 건만 처리자·버전·확정 시각과 계산 결과를 저장하고 이상 건을 닫습니다. 같은 트랜잭션에서 0원도 첫 확정(차수 1)으로 EV-RNT-02를 남깁니다. 자리 해제와 대여 종료는 다시 보내지 않습니다. 이미 처리한 건에 다시 오면 다른 버전을 지정했어도 처음 결과를 돌려주고 다시 발행하지 않습니다.
- 확정할 때 이미 시행된 버전만 받습니다. 대여가 끝난 뒤에 시행된 버전도 됩니다. 요금 없이 종료로 표시된 대여는 어느 버전을 지정해도 0원입니다(D-RNT-221).

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | anomalyId | string | Y | 이상 건 번호 | 종류가 `NO_FEE_ITEMS` |
| body | policyVersion | string | Y | 적용할 지자체 운영 정책 버전 | 운영 정책 사본에 있고, 이미 시행됐고, 요금 항목과 도난 기준이 있는 버전 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.rentalId | string | N | 대여 번호 |
| 200 | data.policyVersion | string | N | 지정한 정책 버전 |
| 200 | data.feeRevision | integer | N | 확정 차수(1) |
| 200 | data.feeAmount | integer | N | 계산한 확정 요금(원). 0원 포함 |
| 200 | data.confirmedAt | string | N | 확정 시각 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | RNT_INVALID_REQUEST | 정책 버전 없음 | 입력 검증 |
| 403 | RNT_ACCESS_DENIED | MASTER가 아님. 운영 종료 지자체인데 중앙 MASTER가 아님 | F-RNT-15 요금 항목 없음 처리 2단계 |
| 404 | RNT_ANOMALY_NOT_FOUND | 없는 이상 건이거나 종류가 요금 항목 없음이 아님 | 입력 검증 |
| 409 | RNT_POLICY_VERSION_INVALID | 그 지자체의 버전이 아니거나, 아직 시행 전이거나, 요금 항목이나 도난 기준이 없음. 미확정 상태를 유지 | F-RNT-15 요금 항목 없음 처리 2단계 |

```http
POST /admin/rental/anomalies/0193d4e7-1da0-7fa4-a501-f4c7b1632050/fee-confirmations HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
Content-Type: application/json

{"policyVersion":"0193d4e7-1da0-7fa4-a501-f4c7b1632070"}
```

```json
{"data":{"rentalId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001","policyVersion":"0193d4e7-1da0-7fa4-a501-f4c7b1632070","feeRevision":1,"feeAmount":1000,"confirmedAt":"2026-12-19T16:05:00+09:00"}}
```

<a id="api-rnt-21" name="api-rnt-21"></a>

### 2.21 API-RNT-21 결과 확인 중 대여 요청 처리

- POST `/admin/rental/rent-requests/{rentRequestId}/decisions` · `/central/rental/rent-requests/{rentRequestId}/decisions` · F-RNT-08 결과 확인 중 대여 요청 처리 · R-RNT-04·08, D-RNT-32·58·62·139·150·152·191·199·211
- 관리자 이관된 해제 대기 대여 요청을 현장 확인 결과에 따라 대여 확정 또는 실패로 처리합니다. 대여 확정의 시작 시각은 마지막 허가값 발급 시각입니다. 확정 뒤 아직 이용 중일 때만 '뒤늦은 대여 확정' 알림을 요청합니다.
- 실패 확정이면 자리 해제(EV-RNT-11), 이용권 사용 표시 해제(EV-RNT-08), 대여소별 재고 변경(EV-RNT-05)을 보냅니다. 탈퇴 확정으로 회원 번호를 지운 대여 요청이면 자리 해제는 보내지 않고 이용권 사용 표시 해제의 `userId`는 null입니다(D-RNT-199).
- 신고로 자리를 비운 대여 요청을 확정할 때는 중앙 rental에 자리를 다시 잡은 뒤 확정합니다(API-RNT-49). 중앙 rental이 응답하지 않거나 `ALREADY_RELEASED`로 답했는데 대여 요청은 그대로이면 확정하지 않고 자리 해제(EV-RNT-11)를 보낸 뒤 503 `RNT_DEPENDENCY_UNAVAILABLE`로 답합니다(E4).
- 중앙 rental의 답을 기다리는 사이 대여 요청이 바뀌었으면 그 답으로 확정하지 않습니다. 확정이나 실패로 정해졌으면 E1, 이상 건이 생겼으면 E3으로 답합니다. 자리 차수만 바뀌었으면 처음부터 한 번 다시 처리하고, 또 바뀌었으면 자리 해제 없이 503으로 답합니다(E5, D-RNT-211).
- `CONFIRM`은 이상 건(`OPEN_AFTER_FAIL`)만 남긴 대여 요청이면 중앙 rental을 부르지 않고 409 `RNT_REQUEST_NOT_CONFIRMABLE`로 답합니다(E3). 이상 건이 닫혔어도 같습니다. 자리를 다시 잡은 뒤에도 한 번 더 확인해, 그사이 이상 건이 생겼으면 확정하지 않습니다(E5). 이때 다시 잡은 자리는 이상 건을 남긴 쪽이 보낸 자리 해제(EV-RNT-11)로 풀립니다(D-RNT-199). 거절 사유가 겹치면 E1, E3, E2 순으로 먼저 맞는 것으로 답합니다.
- 중앙 rental이 `SLOT_OCCUPIED`나 `WITHDRAW_LOCKED`로 거절하거나 탈퇴 확정으로 회원 번호를 지운 대여 요청이면(중앙 rental을 부르지 않음) 409 `RNT_SLOT_OCCUPIED_BY_OTHER`입니다(E2). 이상 건을 남기지 않으므로 자리가 빈 뒤에는 확정할 수 있습니다. 중앙 rental을 불렀으면 자리 해제(EV-RNT-11)는 보냅니다. 앞서 응답이 없던 호출이 늦게 처리돼 자리를 채우지 않게 하기 위해서입니다. `ALREADY_RELEASED`면 대여 요청을 다시 읽어, 그사이 바뀌었으면 E5, 그대로면 E4를 따릅니다.
- `FAIL`은 E2와 E3에 걸리지 않습니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | rentRequestId | string | Y | 대여 요청 번호 | 그 지자체의 관리자 이관된 해제 대기 요청 |
| body | decision | string | Y | `CONFIRM` 대여 확정, `FAIL` 실패 확정(A1) | 값 목록 |
| body | memo | string | Y | 현장 확인 메모 | 1~500자(안) |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.rentRequestId | string | N | 대여 요청 번호 |
| 200 | data.status | string | N | `CONFIRMED`, `FAILED` |
| 200 | data.rental | object | Y | 대여 확정이면 `rentalId`, `startedAt`, `dueAt` |
| 200 | data.decidedBy | string | N | 처리자 계정 번호 |
| 200 | data.decidedAt | string | N | 처리 시각 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | RNT_INVALID_REQUEST | 메모 없음, 값 오류 | 입력 검증 |
| 403 | RNT_ACCESS_DENIED | 범위 밖 지자체. 운영 종료 지자체인데 중앙 MASTER가 아님 | R-RNT-13 |
| 404 | RNT_RENT_REQUEST_NOT_FOUND | 그 지자체에 없는 대여 요청 | 입력 검증 |
| 409 | RNT_REQUEST_ALREADY_DECIDED | 그 사이 증거로 대여 확정·실패가 이미 정해짐. 화면은 API-RNT-18로 현재 상태를 다시 읽음 | F-RNT-08 E1 |
| 409 | RNT_SLOT_OCCUPIED_BY_OTHER | `CONFIRM`인데 이용자가 신고로 자리를 비운 뒤 다른 대여 요청·대여를 가졌거나, 탈퇴 처리 중이거나 탈퇴함. 자리가 빌 때까지 실패 확정만 할 수 있음 | F-RNT-08 E2 |
| 409 | RNT_REQUEST_NOT_CONFIRMABLE | `CONFIRM`인데 먼저 온 열림 증거로 확정하지 않고 이상 건만 남긴 대여 요청. 자리가 비어도 실패 확정만 할 수 있음. E2에도 해당하면 이 코드로 답함 | F-RNT-08 E3 |
| 503 | RNT_DEPENDENCY_UNAVAILABLE | 자리 다시 잡기에 중앙 rental이 응답하지 않거나, `ALREADY_RELEASED`로 답했는데 대여 요청은 그대로이거나, 답을 기다리는 사이 대여 요청이 두 번 바뀜. 확정하지 않으니 다시 시도 | F-RNT-08 E4·E5 |

```http
POST /admin/rental/rent-requests/001-0193d4e7-1da0-7fa4-a501-f4c7b1632001/decisions HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
Content-Type: application/json

{"decision":"FAIL","memo":"현장에서 잠금이 풀리지 않은 것을 확인"}
```

```json
{"data":{"rentRequestId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001","status":"FAILED","rental":null,"decidedBy":"0193d4e7-1da0-7fa4-a501-f4c7b1632060","decidedAt":"2026-12-19T14:30:00+09:00"}}
```

<a id="api-rnt-22" name="api-rnt-22"></a>

### 2.22 API-RNT-22 발견 처리

- POST `/admin/rental/bikes/{bikeNo}/findings` · F-RNT-09 발견 처리(기본 흐름) · R-RNT-14, D-RNT-45·73·99
- 지자체 관리자만 씁니다. 미회수 자전거를 대기로 되돌리고 현재 대여소를 정합니다. 미회수가 될 때 걸린 점검 사유는 그대로라 대여소별 재고는 바뀌지 않습니다. 장기 미회수 표시가 Y였으면 N으로 바꾸고 EV-RNT-04를 보냅니다.
- 자동 발견(A1)·신호 복구(A2)와 그 예외(E2 다른 지자체 비콘만 있음, E3 미배치 자전거, E4 미회수 전 인식)는 단말 상태 보고(API-RNT-12)로 시스템이 처리하며 HTTP 응답이 없습니다. E2는 이상 건(`FOUND_OTHER_TENANT`)으로 API-RNT-18에 보이며, 미회수가 된 한 번에 발견된 지자체마다 한 건입니다(D-RNT-239).
- 처리한 관리자와 메모는 이용 상태 변경 이력(`bike_usage_history`)에 남깁니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | bikeNo | string | Y | 자전거 식별번호 | 그 지자체의 자전거 |
| body | stationId | string | Y | 발견 대여소 | 대여소 사본에 있는 그 지자체의 대여소 |
| body | memo | string | N | 메모 | 500자 이하(안) |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.bikeNo | string | N | 자전거 식별번호 |
| 200 | data.usageStatus | string | N | `IDLE` |
| 200 | data.currentStationId | string | N | 발견 대여소 |
| 200 | data.isLongUnrecovered | boolean | N | 거짓 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | RNT_INVALID_REQUEST | 형식 오류, 발견 대여소 없음 | 입력 검증 |
| 403 | RNT_ACCESS_DENIED | 범위 밖 지자체, 중앙 관리자 | R-RNT-13 |
| 404 | RNT_BIKE_NOT_FOUND | 그 지자체에 없는 자전거 | 입력 검증 |
| 404 | RNT_STATION_NOT_FOUND | 대여소 사본에 없는 대여소 | 입력 검증 |
| 409 | RNT_BIKE_NOT_UNRECOVERED | 미회수가 아님(그 사이 회수 스캔 등). 화면은 API-RNT-15로 현재 상태를 다시 읽음 | F-RNT-09 E1 |
| 409 | RNT_TENANT_ENDED | 운영 종료한 지자체. 관리자의 발견 처리를 하지 않음 | F-RNT-09 사전 조건(D-RNT-73) |

```http
POST /admin/rental/bikes/001-000124/findings HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
Content-Type: application/json

{"stationId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632101","memo":"대여소 뒤편에서 발견"}
```

```json
{"data":{"bikeNo":"001-000124","usageStatus":"IDLE","currentStationId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632101","isLongUnrecovered":false}}
```

<a id="api-rnt-23" name="api-rnt-23"></a>

### 중앙 rental · 시민 앱과 관리자

### 2.23 API-RNT-23 진행 중 대여 위치

- GET `/me/rental-history/current-slot` · F-RNT-33 이용자 선점 자리와 반영 대기 요금 제공(중앙)(쓰임 7) · F-RNT-10 1단계, F-RNT-02(대여 요청 번호 없을 때), D-RNT-68·128
- 로그인한 본인의 이용자 선점 자리에 있는 대여 요청·대여의 지자체와 번호를 줍니다. 앱은 이 값으로 지역 rental(API-RNT-06·09)을 부릅니다. 자리가 비어 있거나 탈퇴 잠금이면 200과 `data: null`입니다(F-RNT-10 E1). 탈퇴 처리 중 세션도 허용합니다.
- 중앙 rental이 응답하지 않으면 앱은 앱에 남은 지자체와 번호를 쓰고, 없으면 '잠시 후 다시'를 안내합니다(F-RNT-10 E2, F-RNT-02 E2).

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| — | — | — | — | 입력 없음. 회원 번호는 `X-User-ID` | — |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data | object | Y | 자리에 대여 요청·대여가 없으면 null |
| 200 | data.tenantId | string | N | 자리를 차지한 지자체 번호 |
| 200 | data.rentRequestId | string | N | 대여 요청 번호(= 대여 번호) |
| 200 | data.occupiedAt | string | N | 자리에 들어온 시각 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 503 | RNT_TEMPORARILY_UNAVAILABLE | 중앙 rental이 조회하지 못함 | F-RNT-10 E2, F-RNT-02 E2 |

```http
GET /me/rental-history/current-slot HTTP/1.1
Authorization: Bearer <access-token>
```

```json
{"data":{"tenantId":"001","rentRequestId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001","occupiedAt":"2026-12-19T14:00:10+09:00"}}
```

<a id="api-rnt-24" name="api-rnt-24"></a>

### 2.24 API-RNT-24 이용 내역 목록

- GET `/me/rental-history/rides` · F-RNT-11 이용 내역 조회(1~2단계) · D-RNT-38·59·128·129·197
- 중앙 이용 내역에서 본인의 종료된 대여와 이관 대여를 종료 시각 역순으로 줍니다. 이관 대여를 구분하는 표시는 없습니다. 첫 로그인이 늦어 늦게 저장된 이관 대여도 같은 조회 기간과 표시 기준을 따르고 예외를 두지 않습니다(D-RNT-129). 운영 종료·철거 뒤에도 이 목록은 그대로 보입니다.
- 최대 1년은 한 번에 조회하는 길이입니다. `from`과 `to`를 함께 앞으로 옮기면 1년보다 오래된 대여도 조회할 수 있습니다(D-RNT-38). `to`만 보내면 `to`의 3개월 전부터 조회합니다. 1년은 `to`에서 거꾸로 세고, 1년 전에 같은 날짜가 없으면 그달 말일로 봅니다(D-RNT-213).
- 1년이 지난 대여는 가장 최근 확정 요금(이관 대여는 기존 서비스의 요금)이 1원 이상인 것만 종료 시각부터 5년까지 줍니다. 종료 날짜(KST)가 오늘의 1년 전보다 앞이면 1년이 지난 대여입니다. 1년은 조회 기간과 같은 방법으로 셉니다(D-RNT-213). `bikeNo`, `rentStationId`, `returnStationId`, `endReason`, `detailSource`는 null입니다. 조회 조건에서 거르므로 빠지는 건은 페이지 크기에 들지 않습니다(D-RNT-197).
- `detailSource`가 `REGION`이면 상세를 지역 rental(API-RNT-10), `CENTRAL`이면 중앙 rental(API-RNT-25)에 `X-Tenant-ID`로 그 건의 지자체 번호를 넣어 요청합니다. Gateway도 같은 기준(배포 설정의 조회 전환 여부)으로 보냅니다(Gateway D-GWY-16·19). null이면 상세가 없는 건이므로 앱은 상세 버튼을 숨깁니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| query | from | string | N | 기간 시작(종료 날짜, KST) | `YYYY-MM-DD`. 없으면 `to`의 3개월 전. `to`의 1년 전 날짜 이후(`to`가 2026-12-29면 2025-12-29부터, 2028-02-29면 2027-02-28부터) |
| query | to | string | N | 기간 끝(종료 날짜, KST) | `YYYY-MM-DD`. 없으면 오늘. `from` 이상 |
| query | cursor | string | N | 다음 위치 | |
| query | size | integer | N | 페이지 크기 | 1~100, 기본 20(안) |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data[].rideId | string | N | 대여 번호 또는 이력 번호 |
| 200 | data[].tenantId | string | N | 지자체 번호. 철거 뒤에는 이전 지자체 번호 |
| 200 | data[].bikeNo | string | Y | 자전거 식별번호. 1년이 지난 대여는 null |
| 200 | data[].startedAt | string | N | 시작 시각 |
| 200 | data[].endedAt | string | N | 종료 시각 |
| 200 | data[].rentStationId | string | Y | 대여 대여소. 1년이 지난 대여는 null |
| 200 | data[].returnStationId | string | Y | 반납 대여소. 반납이 아니거나 1년이 지난 대여는 null |
| 200 | data[].endReason | string | Y | 종료 사유. 1년이 지난 대여는 null |
| 200 | data[].feeAmount | integer | Y | 가장 최근 확정 요금(원). 미확정이면 null. 1년이 지난 대여는 항상 1 이상 |
| 200 | data[].legacyFeeUnit | string | Y | 이관 대여의 기존 요금 단위 |
| 200 | data[].detailSource | string | Y | 상세 조회처. `REGION` 지역 rental, `CENTRAL` 중앙 rental(조회 전환 뒤). 1년이 지난 대여는 상세가 없어 null |
| 200 | page | object | N | `nextCursor`, `size` |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | RNT_PERIOD_TOO_LONG | `from`이 `to`의 1년 전 날짜보다 앞 | F-RNT-11 E1 |
| 400 | RNT_INVALID_REQUEST | 날짜 형식 오류, `to`가 `from`보다 앞, 다른 조건에서 받은 `cursor` | 입력 검증 |

```http
GET /me/rental-history/rides?from=2026-10-01&to=2026-12-19&size=1 HTTP/1.1
Authorization: Bearer <access-token>
```

```json
{
  "data": [
    {
      "rideId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
      "tenantId": "001",
      "bikeNo": "001-000123",
      "startedAt": "2026-12-19T14:00:12+09:00",
      "endedAt": "2026-12-19T15:20:40+09:00",
      "rentStationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632101",
      "returnStationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632102",
      "endReason": "RETURNED",
      "feeAmount": 1000,
      "legacyFeeUnit": null,
      "detailSource": "REGION"
    }
  ],
  "page": {"nextCursor": null, "size": 1}
}
```

1년이 지난 대여는 같은 형식에서 아래처럼 옵니다. 2026-12-19에 `from=2025-01-01&to=2025-12-01`로 조회한 예입니다.

```json
{
  "data": [
    {
      "rideId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632610",
      "tenantId": "001",
      "bikeNo": null,
      "startedAt": "2025-11-02T09:00:00+09:00",
      "endedAt": "2025-11-02T09:40:00+09:00",
      "rentStationId": null,
      "returnStationId": null,
      "endReason": null,
      "feeAmount": 1000,
      "legacyFeeUnit": "KRW",
      "detailSource": null
    }
  ],
  "page": {"nextCursor": null, "size": 20}
}
```

<a id="api-rnt-25" name="api-rnt-25"></a>

### 2.25 API-RNT-25 이용 내역 상세(조회 전환 후)

- GET `/me/rental-history/rides/{rideId}` · F-RNT-11 이용 내역 조회(3단계) · F-RNT-34 철거 전 상세 보존과 조회 전환, D-RNT-59·128·138·153·197
- 조회를 전환한 이전 지자체 번호의 건을 보존본으로 답합니다. `X-Tenant-ID`에는 이전 지자체 번호가 옵니다. 재등록된 같은 번호의 지자체와 합치지 않습니다.
- 응답은 API-RNT-10과 같고, 철거 뒤 station에 물을 수 없어 대여소 이름 두 항목을 더합니다(D-RNT-162). 보존용 정정 이력과 구분해 가장 최근 확정 요금만 줍니다.
- 전환 여부(409)를 대여 번호(404)보다 먼저 확인합니다. 전환 전에는 없는 번호, 다른 회원의 번호, 1년이 지난 대여에도 409로 답합니다(D-RNT-163).
- 1년이 지난 대여는 API-RNT-10과 같이 404로 답합니다. 보존본은 그대로 두고 관리자 조회(API-RNT-26·27)도 바뀌지 않습니다(D-RNT-197).

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | rideId | string | Y | 대여 번호 또는 이력 번호 | 앞 3자리가 `X-Tenant-ID`와 같음 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.(API-RNT-10의 항목) | — | — | 같은 필드 |
| 200 | data.rentStationName | string | Y | 보존 때 받은 대여 대여소 이름 |
| 200 | data.returnStationName | string | Y | 보존 때 받은 반납 대여소 이름 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 404 | RNT_RIDE_NOT_FOUND | 본인의 건이 아니거나 없음. 탈퇴 확정으로 연결을 끊은 건과 1년이 지난 대여 포함 | F-RNT-11 3단계(본인 확인), E3 |
| 409 | RNT_DETAIL_NOT_SWITCHED | 그 지자체는 아직 조회를 전환하지 않음. Gateway 설정과 중앙의 전환 기록이 어긋난 동안에 생기는 일시 오류로, 앱은 '잠시 후 다시'로 안내하고 목록(API-RNT-24)을 다시 읽어 `detailSource`대로 요청함. 지역 rental을 배포한 적이 없는 지자체는 전환하지 않으므로 계속 이 코드로 답함. 전환을 빠뜨린 지자체도 같으므로 이 코드만으로 배포한 적이 없다고 판단하지 않음(D-RNT-163) | F-RNT-11 E2 |

```http
GET /me/rental-history/rides/001-0193d4e7-1da0-7fa4-a501-f4c7b1632001 HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
```

```json
{
  "data": {
    "rideId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
    "tenantId": "001",
    "bikeNo": "001-000123",
    "startedAt": "2026-12-19T14:00:12+09:00",
    "endedAt": "2026-12-19T15:20:40+09:00",
    "rentStationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632101",
    "returnStationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632102",
    "endReason": "RETURNED",
    "feeAmount": 1000,
    "legacyFeeUnit": null,
    "reports": [],
    "rentStationName": "시청역 1번 출구",
    "returnStationName": "광화문 광장"
  }
}
```

<a id="api-rnt-26" name="api-rnt-26"></a>

### 2.26 API-RNT-26 대여·반납 내역 목록(조회 전환 후)

- GET `/admin/rental-history/rentals` · `/central/rental-history/rentals` · F-RNT-12 대여·반납 내역 조회 · F-RNT-34, D-RNT-59·153
- 조회를 전환한 이전 지자체 번호의 대여를 보존본으로 답합니다. 지역 rental과 같은 권한(R-RNT-13)과 가림 기준을 적용합니다. 운영 종료한 지자체의 관리자는 로그인할 수 없으므로 실제로는 중앙 관리자가 씁니다.
- 요청과 응답은 API-RNT-13과 같습니다. 보존본은 모두 종료된 대여라 `status`는 `ENDED`, `usageStatus`는 null이고 `status`와 `usageStatus` 조건은 받지 않습니다. 보내면 400으로 답합니다. 이관 대여는 반납 예정 시각이 없어 `dueAt`이 null입니다(D-RNT-169).

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| query | (API-RNT-13의 조건) | — | — | `from`, `to`, `stationId`, `endReason`, `cursor`, `size` | 같음 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data[].(API-RNT-13의 항목) | — | — | `rentalId`에는 대여 번호 또는 이력 번호 |
| 200 | page | object | N | `nextCursor`, `size` |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | RNT_INVALID_REQUEST | 조건 형식 오류 | 입력 검증 |
| 403 | RNT_ACCESS_DENIED | 범위 밖 지자체 | F-RNT-12 E1 |
| 409 | RNT_DETAIL_NOT_SWITCHED | 아직 조회를 전환하지 않은 지자체. 지역 rental을 배포한 적이 없는 지자체는 계속 이 코드로 답함(D-RNT-163) | F-RNT-34 철거 전 5단계 |

```http
GET /central/rental-history/rentals?from=2026-12-01&to=2026-12-19&size=1 HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
```

```json
{
  "data": [
    {
      "rentalId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
      "bikeNo": "001-000123",
      "userMasked": "0193****2040",
      "status": "ENDED",
      "usageStatus": null,
      "startedAt": "2026-12-19T14:00:12+09:00",
      "dueAt": "2026-12-19T15:00:12+09:00",
      "endedAt": "2026-12-19T15:20:40+09:00",
      "rentStationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632101",
      "returnStationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632102",
      "endReason": "RETURNED",
      "feeRevision": 1,
      "feeAmount": 1000
    }
  ],
  "page": {"nextCursor": null, "size": 1}
}
```

<a id="api-rnt-27" name="api-rnt-27"></a>

### 2.27 API-RNT-27 대여·반납 내역 상세(조회 전환 후)

- GET `/admin/rental-history/rentals/{rideId}` · `/central/rental-history/rentals/{rideId}` · F-RNT-12 대여·반납 내역 조회 · F-RNT-34, D-RNT-153
- 보존한 차수별 요금 정정 이력과 신고·처리 결과를 붙입니다. 응답의 필드는 API-RNT-14와 같고 대여소 이름 두 항목(API-RNT-25)을 더합니다. 이관 대여는 `fees`와 `reports`가 빈 배열이고 `dueAt`과 `isLateReturn`이 null입니다(D-RNT-169·214).
- 전환 여부(409)를 대여 번호(404)보다 먼저 확인합니다. 전환 전에는 없는 번호에도 409로 답합니다(D-RNT-163).

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | rideId | string | Y | 대여 번호 또는 이력 번호 | 앞 3자리가 `X-Tenant-ID`와 같음 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.(API-RNT-14의 항목) | — | — | 같은 필드. `isTheftHold`는 거짓, `isFeePending`은 거짓. `lastLock`, `hasSessionEndEvidence`, `correctionEnd`는 항상 null. 기록이 없다는 뜻이 아니라 중앙에 보존하지 않았다는 뜻(D-RNT-59) |
| 200 | data.rentStationName | string | Y | 보존 때 받은 대여 대여소 이름 |
| 200 | data.returnStationName | string | Y | 보존 때 받은 반납 대여소 이름 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 403 | RNT_ACCESS_DENIED | 범위 밖 지자체 | F-RNT-12 E1 |
| 404 | RNT_RIDE_NOT_FOUND | 보존본에 없는 번호 | 입력 검증 |
| 409 | RNT_DETAIL_NOT_SWITCHED | 아직 조회를 전환하지 않은 지자체. 지역 rental을 배포한 적이 없는 지자체는 계속 이 코드로 답함(D-RNT-163) | F-RNT-34 철거 전 5단계 |

```http
GET /central/rental-history/rentals/001-0193d4e7-1da0-7fa4-a501-f4c7b1632001 HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
```

```json
{
  "data": {
    "rentalId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
    "bikeNo": "001-000123",
    "userMasked": "0193****2040",
    "status": "ENDED",
    "usageStatus": null,
    "startedAt": "2026-12-19T14:00:12+09:00",
    "dueAt": "2026-12-19T15:00:12+09:00",
    "endedAt": "2026-12-19T15:20:40+09:00",
    "rentStationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632101",
    "returnStationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632102",
    "endReason": "RETURNED",
    "feeRevision": 1,
    "feeAmount": 1000,
    "isTheftHold": false,
    "isLateReturn": true,
    "isFeePending": false,
    "lastLock": null,
    "hasSessionEndEvidence": null,
    "correctionEnd": null,
    "fees": [
      {
        "revision": 1,
        "amount": 1000,
        "endReason": "RETURNED",
        "endedAt": "2026-12-19T15:20:40+09:00",
        "correctionCause": null,
        "confirmedAt": "2026-12-19T15:20:45+09:00",
        "billingResult": "APPLIED"
      }
    ],
    "reports": [],
    "rentStationName": "시청역 1번 출구",
    "returnStationName": "광화문 광장"
  }
}
```

<a id="api-rnt-28" name="api-rnt-28"></a>

## 3. 내부 API

- 공통 헤더와 멱등 기준은 1.2를 따릅니다. 지역 rental의 내부 API는 같은 지역의 서비스와 중앙 서비스만 부릅니다.
- 다른 서비스의 요청을 반영하는 API(API-RNT-28~38)는 업무상 거절도 200으로 답하고 `result = REJECTED`와 `rejectCode`, 필요하면 현재 상태를 함께 줍니다. 호출한 서비스가 거절 사유와 현재 상태를 그대로 저장해 화면에 보여 주기 때문입니다(Report ERD `intake_result`·`rental_result`·`reject_code`·`result_detail`, FieldOps ERD `fail_code`·`rental_station_status`). `result`와 `rejectCode`는 30자 이하입니다. HTTP 오류는 형식 오류, 인증·권한, 없는 자원, 번호 충돌, 일시 장애에만 씁니다.
- `isFinal`이 참인 거절은 그 업무 번호의 확정 결과로 저장해, 같은 번호로 다시 오면 같은 거절을 돌려줍니다. 거짓이면 저장하지 않고 같은 번호로 다시 오면 그때 상태로 다시 판정합니다(공통 규격 3장).
- API-RNT-34~38은 자전거의 행을 잠그고 차례로 판정합니다. 동시에 온 요청 가운데 나중 것은 바뀐 상태로 판정해, `CONFLICT` 대신 `STATE_MISMATCH`나 `NOT_IN_MAINTENANCE`로 답합니다. `CONFLICT`는 이 순서를 지키지 못한 때를 위해 값 목록에 남겨 둡니다.
- 응답하지 않으면 호출한 서비스가 같은 업무 번호로 다시 보냅니다. rental은 처음 결과를 돌려줍니다.

### 지역 rental · report가 부르는 API

### 3.1 API-RNT-28 잠금 해제 실패 신고 반영

- POST `/internal/rental/user-reports/unlock-failures` · F-RNT-05 잠금 해제 실패 신고 반영 · R-RNT-02·04·11, D-RNT-22·78·101·114·247
- 호출: 같은 지역 report(Report F-RPT-01 시민 신고 등록 · 접수). 무응답: report가 같은 신고 번호로 다시 보냄.
- 해제 대기 대여 요청이면 이용자 선점 자리 해제(EV-RNT-11)를 보내고, 대여 확정된 대여 요청이나 임시잠금이면 도난 보류를 겁니다. 해제 대기이거나 실패한 대여 요청의 신고가 처리되기 전에 대여가 확정되면 그때 도난 보류를 겁니다(D-RNT-247). 이미 돌려준 답은 바꾸지 않습니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| body | reportId | string | Y | 신고 번호(report 발급) | 40자 이하. 멱등 키 |
| body | reporterId | string | Y | 신고자 회원 번호 | 대상의 이용자와 같아야 함 |
| body | reportedAt | string | Y | report가 신고를 저장한 시각 | ISO 8601 |
| body | targetType | string | Y | `RENT_REQUEST` 대여 요청, `RENTAL` 임시잠금(report의 `TEMP_LOCK`) | 값 목록 |
| body | rentRequestId | string | 조건 | 대여 요청 번호 | `RENT_REQUEST`일 때 필수 |
| body | rentalId | string | 조건 | 대여 번호 | `RENTAL`일 때 필수 |
| body | unlockPath | string | N | 시도한 해제 경로. `SESSION_KEY`, `BACKUP`. report는 시민 신고에서 받지 않아 보내지 않음(Report D-RPT-22) | 값 목록 |
| body | content | string | N | 신고 내용 | 500자 이하(Report D-RPT-22) |
| body | latitude | number | N | 신고 위치(위도) | −90~90 |
| body | longitude | number | N | 신고 위치(경도) | −180~180 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.reportId | string | N | 신고 번호 |
| 200 | data.result | string | N | `SLOT_RELEASED` 자리 비움(기본 흐름), `THEFT_HOLD` 도난 보류(A1), `RECEIVED_ONLY` 신고만 접수(A2 실패로 끝난 대여 요청, A3 자리 비우기 한도, E3의 늦게 도착한 신고), `ALREADY_PENDING` 같은 대상에 처리 전 신고가 있어 반영하지 않음(E1), `REJECTED` 거절 |
| 200 | data.rejectCode | string | Y | 거절 사유(아래) |
| 200 | data.isFinal | boolean | N | 거절이 확정 결과인지. 이 API의 거절은 모두 참 |
| 200 | data.existingReportId | string | Y | `ALREADY_PENDING`일 때 기존 신고 번호 |
| 200 | data.bikeNo | string | Y | 그 대여 요청·대여의 자전거 식별번호. 거절이어도 대상을 찾았으면 담음. report가 신고에 남김 |
| 200 | data.canRentOther | boolean | N | 다른 자전거 대여 가능 여부(자리를 비웠으면 참) |
| 200 | data.isTheftHold | boolean | N | 도난 보류 여부 |
| 200 | data.isReleaseLimited | boolean | N | 자리 비우기 한도(24시간 3회)에 걸려 비우지 않았는지(A3) |
| 200 | data.isRidingAtReport | boolean | N | 신고 당시 대여 중이었는지. 대상의 대여가 있고, 끝나지 않았거나 종료 시각이 `reportedAt`보다 뒤면 참. 도난 전환 전에 한 신고가 늦게 도착한 `RECEIVED_ONLY`(E3)는 `isTheftHold`가 거짓이어도 참. 신고가 늦게 도착해 그사이 대여가 확정됐어도 참(D-RNT-235) |

| `rejectCode` | 발생 조건 | 예외 흐름 |
|---|---|---|
| REPORT_PERIOD_EXPIRED | 대여 요청이 대상인데 신고 시각이 마지막 허가값 발급 뒤 24시간을 넘겼거나, 허가값을 받은 적이 없음(D-RNT-78) | F-RNT-05 E2 |
| RENTAL_ENDED | 대여가 이미 종료됨. 신고 시각이 도난 전환 시각보다 앞이면 거절하지 않고 `RECEIVED_ONLY` | F-RNT-05 E3 |
| NOT_OWNER | 신고자가 그 대여 요청·대여의 이용자가 아님 | F-RNT-05 E4 |
| TARGET_NOT_FOUND | 그 지자체에 없는 대여 요청·대여 번호 | 입력 검증 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | RNT_INVALID_REQUEST | 형식 오류, 대상 종류와 번호가 맞지 않음 | 입력 검증 |
| 409 | RNT_REQUEST_CONFLICT | 같은 신고 번호인데 내용이 다름. `reporterId`는 대조하지 않음(D-RNT-234) | 1.2 |

```http
POST /internal/rental/user-reports/unlock-failures HTTP/1.1
X-Internal-Service: report
X-Internal-Token: <token>
X-Tenant-ID: 001
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632900
Idempotency-Key: 0193d4e7-1da0-7fa4-a501-f4c7b1632201
Content-Type: application/json

{"reportId":"0193d4e7-1da0-7fa4-a501-f4c7b1632201","reporterId":"0193d4e7-1da0-7fa4-a501-f4c7b1632040","reportedAt":"2026-12-19T14:02:00+09:00","targetType":"RENT_REQUEST","rentRequestId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001","unlockPath":"BACKUP"}
```

```json
{"data":{"reportId":"0193d4e7-1da0-7fa4-a501-f4c7b1632201","result":"SLOT_RELEASED","rejectCode":null,"bikeNo":"001-000123","isFinal":true,"existingReportId":null,"canRentOther":true,"isTheftHold":false,"isReleaseLimited":false,"isRidingAtReport":false}}
```

<a id="api-rnt-29" name="api-rnt-29"></a>

### 3.2 API-RNT-29 반납 확인 실패 신고 반영

- POST `/internal/rental/user-reports/return-failures` · F-RNT-06 반납 확인 실패 신고 반영 · R-RNT-11, D-RNT-11·12·22·106·114
- 호출: 같은 지역 report(Report F-RPT-01 시민 신고 등록 · 접수). 무응답: report가 같은 신고 번호로 다시 보냄.
- 이용 중·연체 대여면 도난 보류를 겁니다. 세션 종료 증거가 있으면 S2(API-RNT-04)와 같이 남깁니다. 저장하는 순서는 ERD 3.21에 있습니다.
- `lockedStationId`가 대여소 사본에 없어도 거절하지 않습니다. 받은 번호를 그대로 저장하고 `result`, `isTheftHold`, `isRidingAtReport`도 사본에 있을 때와 같습니다. 접수했으면(`THEFT_HOLD`, `RECEIVED_ONLY`) 응답과 따로 그 대여소 하나를 station(API-STN-16)에 물어 사본을 맞춥니다(F-RNT-06 6단계).

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| body | reportId | string | Y | 신고 번호 | 멱등 키 |
| body | reporterId | string | Y | 신고자 회원 번호 | 대여의 이용자 |
| body | reportedAt | string | Y | report가 신고를 저장한 시각. 늦게 도착해도 이 시각을 씀 | ISO 8601 |
| body | rentalId | string | Y | 대여 번호 | 그 지자체의 대여 |
| body | lockedStationId | string | N | 잠근 대여소 | 번호의 앞 3자리가 그 지자체. 대여소 사본에 있는지는 보지 않음(D-RNT-106) |
| body | latitude | number | Y | 신고 위치(위도) | −90~90 |
| body | longitude | number | Y | 신고 위치(경도) | −180~180 |
| body | sessionEndEvidence | object | N | 세션 종료 증거. `signedPayload`, `signature`(1.3). 푼 항목에 `issueNo`, `deviceNonce`, `ephemeralPublicKey`가 없음(D-RNT-165) | 형식(Base64, 푼 항목)이나 서명이 틀렸거나 이 대여의 세션 종료 증거가 아니면 증거만 버리고 신고는 접수 |
| body | content | string | N | 신고 내용 | 500자 이하(Report D-RPT-22) |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.reportId | string | N | 신고 번호 |
| 200 | data.result | string | N | `THEFT_HOLD` 도난 보류(기본 흐름), `RECEIVED_ONLY` 신고만 접수(A1 도난 전환 뒤 신고), `ALREADY_PENDING` 처리 전 신고가 있음(E1), `REJECTED` |
| 200 | data.rejectCode | string | Y | 거절 사유(아래) |
| 200 | data.isFinal | boolean | N | 모두 참 |
| 200 | data.existingReportId | string | Y | `ALREADY_PENDING`일 때 기존 신고 번호 |
| 200 | data.bikeNo | string | Y | 그 대여 요청·대여의 자전거 식별번호. 거절이어도 대상을 찾았으면 담음. report가 신고에 남김 |
| 200 | data.isTheftHold | boolean | N | 도난 보류 여부 |
| 200 | data.isRidingAtReport | boolean | N | 신고 당시 대여 중이었는지. 기준은 API-RNT-28과 같음. 도난 전환된 대여의 `RECEIVED_ONLY`(A1)는 신고 시각이 전환 시각보다 앞이면 참, 아니면 거짓(D-RNT-235) |

| `rejectCode` | 발생 조건 | 예외 흐름 |
|---|---|---|
| REPORT_PERIOD_EXPIRED | 신고 시각이 도난 전환 뒤 7일을 넘김 | F-RNT-06 E2 |
| RENTAL_ENDED | 도난 전환 외 사유로 이미 종료된 대여 | F-RNT-06 E3 |
| NOT_OWNER | 신고자가 그 대여의 이용자가 아님 | F-RNT-06 E4 |
| TARGET_NOT_FOUND | 그 지자체에 없는 대여 번호 | 입력 검증 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | RNT_INVALID_REQUEST | 형식 오류, 신고 위치 없음, `lockedStationId`의 앞 3자리가 다른 지자체 | 입력 검증 |
| 409 | RNT_REQUEST_CONFLICT | 같은 신고 번호인데 내용이 다름. `reporterId`는 대조하지 않음(D-RNT-234) | 1.2 |

```http
POST /internal/rental/user-reports/return-failures HTTP/1.1
X-Internal-Service: report
X-Internal-Token: <token>
X-Tenant-ID: 001
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632901
Idempotency-Key: 0193d4e7-1da0-7fa4-a501-f4c7b1632202
Content-Type: application/json

{"reportId":"0193d4e7-1da0-7fa4-a501-f4c7b1632202","reporterId":"0193d4e7-1da0-7fa4-a501-f4c7b1632040","reportedAt":"2026-12-19T15:25:00+09:00","rentalId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001","lockedStationId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632102","latitude":37.5665,"longitude":126.978}
```

```json
{"data":{"reportId":"0193d4e7-1da0-7fa4-a501-f4c7b1632202","result":"THEFT_HOLD","rejectCode":null,"bikeNo":"001-000123","isFinal":true,"existingReportId":null,"isTheftHold":true,"isRidingAtReport":true}}
```

<a id="api-rnt-30" name="api-rnt-30"></a>

### 3.3 API-RNT-30 신고 처리 반영

- POST `/internal/rental/user-reports/{reportId}/resolutions` · F-RNT-07 신고 처리 반영 · R-RNT-11·13, D-RNT-31·58·84·91·101·106·119·175~178
- 호출: 같은 지역 report(Report F-RPT-03 신고 확인 · 처리 결정 · 답변). 관리자 권한(지자체 관리자, 운영 종료 지자체는 중앙 MASTER)은 report가 확인하고 처리자를 넘깁니다. 무응답: report가 같은 결정 이력 번호로 다시 보냄.
- 제출된 순간의 대여·자전거 상태를 rental의 DB로 확인해 거절할지 정합니다(F-RNT-07 E2, E4~E7). 수락과 거절의 처음 응답은 `external_request`에 저장해 같은 결정 이력 번호에는 그대로 돌려줍니다(D-RNT-178, Rent ERD 3.21). 저장한 응답은 대상 신고가 남아 있는 동안 지우지 않으므로 결정 이력 번호에 따로 만료가 없습니다. 신고가 보존 기간이 지나 지워진 뒤에는 다시 판정하지 않고 404 `RNT_REPORT_NOT_FOUND`로 답합니다.
- 처리 방식에 따라 대여 종료(S3)나 요금 정정(S4)을 실행하고 EV-RNT-02·03·10을 보냅니다. 시민 알림은 report가 보냅니다.
- 요금 정정이 billing에 아직 반영되지 않았어도(E3) 기다리지 않고 `result = FIX_ACCEPTED`(정정 접수됨)와 정정한 요금을 돌려줍니다. 반영 완료는 따로 알리지 않습니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | reportId | string | Y | 신고 번호 | 접수 상태의 이용자 신고 |
| body | decisionId | string | Y | 결정 이력 번호(report 발급) | 40자 이하. 멱등 키 |
| body | resolution | string | Y | 처리 방식. report가 자기 코드(`RETURN_CORRECTION`, `END_NO_CHARGE`, `END_AND_INSPECT`, `CLOSE_ONLY`)를 아래 값으로 바꿔 보냄. `RETURN_FIX` 반납 보정(A1), `NO_CHARGE_END` 요금 없이 종료(A2), `END_AND_CHECK` 종료 후 점검(A3), `NO_FIX` 보정 없이 종료(A4) | 신고 종류와 맞아야 함(F-RNT-07의 처리 방식 표). 임시잠금 대상 `UNLOCK_FAIL`의 `RETURN_FIX`는 지금 대여 중일 때만(F-RNT-07 A1). `NO_CHARGE_END`는 신고 뒤에 임시잠금이 풀린 기록이 없을 때만(F-RNT-07 E2) |
| body | returnStationId | string | 조건 | 반납 대여소 | `RETURN_FIX`일 때 필수 |
| body | checkedAt | string | N | 관리자의 현장 확인 시각. 지금 대여 중이라 현장 확인 시각이 필요한 대여(F-RNT-07 E5)를 보정할 때만 종료 시각으로 씀(D-RNT-177). 요금은 도난 전환 예정 시각까지만 계산함(D-RNT-182). 반납 보정의 다른 경우에는 받아도 쓰지 않음 | `RETURN_FIX`일 때만. 필요한 대여인데 없으면 `RENTAL_IN_USE`. 지금보다 뒤가 아님 |
| body | handlerId | string | Y | 처리자 계정 번호 | |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.reportId | string | N | 신고 번호 |
| 200 | data.decisionId | string | N | 결정 이력 번호 |
| 200 | data.result | string | N | `FIXED` 보정 완료, `FIX_ACCEPTED` 정정 접수됨(E3. 요금 정정을 보냈고 billing 반영 전), `CLOSED` 보정 없이 종료, `REJECTED` |
| 200 | data.rejectCode | string | Y | 거절 사유(아래) |
| 200 | data.isFinal | boolean | N | 모두 참. 다시 결정하면 새 결정 이력 번호로 옴 |
| 200 | data.reportStatus | string | N | 신고 상태. `RECEIVED`, `FIXED`, `CLOSED` |
| 200 | data.acceptedDecisionId | string | Y | `ALREADY_RESOLVED` 거절일 때 받아들인 결정 이력 번호 |
| 200 | data.acceptedResolution | string | Y | `ALREADY_RESOLVED` 거절일 때 받아들인 처리 방식 |
| 200 | data.rental | object | Y | 대여 변경 내용. `rentalId`, `status`, `endReason`, `endedAt`, `returnStationId`. `RESOLUTION_NOT_ALLOWED`·`RENTAL_ENDED`·`RENTAL_IN_USE` 거절이면 지금의 대여 상태. 대여가 만들어지지 않은 대여 요청이면 null |
| 200 | data.fee | object | Y | 요금 변경 내용. `feeRevision`, `feeAmount`, `correctionCause`, `isFeeChanged`(전환 뒤 잠금이라 요금을 그대로 둔 경우 거짓, D-RNT-84) |
| 200 | data.bike | object | Y | 자전거 변경 내용. `bikeNo`, `usageStatus`, `unrecoveredReason`, `currentStationId`. `RESOLUTION_NOT_ALLOWED`·`RENTAL_ENDED`·`RENTAL_IN_USE`·`REQUEST_PENDING`·`REQUEST_FAILED` 거절이면 지금의 자전거 상태 |
| 200 | data.resolvedAt | string | Y | 처리 시각 |

| `rejectCode` | 발생 조건 | 예외 흐름 |
|---|---|---|
| ALREADY_RESOLVED | 다른 결정 이력 번호로 이미 처리된 신고. 받아들인 처리 결과를 함께 줌 | F-RNT-07 E1 |
| RESOLUTION_NOT_ALLOWED | 처리 방식이 신고 종류와 맞지 않음. 임시잠금 대상 `UNLOCK_FAIL`의 `RETURN_FIX`인데 지금 대여 중이 아니거나 도난 전환된 대여인 경우도 같음(`END_AND_CHECK`로 다시 결정). `NO_CHARGE_END`인데 신고 뒤에 임시잠금이 풀린 기록이 있는 경우도 같음. 지금 대여 중인지, 다시 잠갔는지, 도난 전환됐는지와 상관없음(`RETURN_FIX`로 다시 결정) | F-RNT-07 E2 |
| RENTAL_ENDED | 반납, 대여자 도난 신고, 관리자 보정으로 이미 종료된 대여의 보정. `NO_FIX`는 받음. 도난 전환으로 종료된 대여는 거절하지 않음 | F-RNT-07 E4 |
| RENTAL_IN_USE | 지금 대여 중인 대여의 보정 가운데 F-RNT-07 E5에 드는 것. `RETURN_FIX`는 필요한 `checkedAt`이 없거나, 마지막으로 풀린 시각이나 신고 시각보다 뒤가 아닐 때. `NO_FIX`는 받음 | F-RNT-07 E5 |
| REQUEST_PENDING | 대여 요청이 아직 해제 대기. `NO_FIX`도 거절 | F-RNT-07 E6 |
| REQUEST_FAILED | 실패로 끝난 대여 요청의 보정. `NO_FIX`는 받음 | F-RNT-07 E7 |
| STATION_NOT_FOUND | 반납 대여소가 대여소 사본에 없거나 다른 지자체 | F-RNT-07 E8 |

사유가 겹치면 F-RNT-07 예외 흐름의 순서로 하나만 답하고, `STATION_NOT_FOUND`는 마지막에 봅니다. `STATION_NOT_FOUND`로 거절했고 번호의 앞 3자리가 자기 지자체면, 응답과 따로 그 대여소 하나를 station(API-STN-16)에 물어 사본을 맞춥니다. 이번 거절은 바꾸지 않습니다. 새 결정 이력 번호로 다시 결정하면 그때의 사본으로 판정하므로, station에도 없거나 station이 응답하지 않았으면 다시 `STATION_NOT_FOUND`입니다(D-RNT-106). report는 관리자에게 대여소 정보를 확인하는 중일 수 있으니 잠시 뒤 다시 시도하고, 그래도 거절되면 10분(안) 뒤 다시 시도하라고 안내합니다.

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | RNT_INVALID_REQUEST | 형식 오류, 반납 보정인데 반납 대여소 없음, 반납 보정이 아닌데 `checkedAt`이 있음, `checkedAt`이 지금보다 뒤 | 입력 검증 |
| 404 | RNT_REPORT_NOT_FOUND | 그 지자체에 없는 신고 번호 | 입력 검증 |
| 409 | RNT_REQUEST_CONFLICT | 같은 결정 이력 번호인데 신고 번호, `resolution`, `returnStationId`, `checkedAt` 중 하나라도 다름. `handlerId`는 대조하지 않음(D-RNT-178) | 1.2 |

```http
POST /internal/rental/user-reports/0193d4e7-1da0-7fa4-a501-f4c7b1632202/resolutions HTTP/1.1
X-Internal-Service: report
X-Internal-Token: <token>
X-Tenant-ID: 001
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632902
Idempotency-Key: 0193d4e7-1da0-7fa4-a501-f4c7b1632301
Content-Type: application/json

{"decisionId":"0193d4e7-1da0-7fa4-a501-f4c7b1632301","resolution":"RETURN_FIX","returnStationId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632102","handlerId":"0193d4e7-1da0-7fa4-a501-f4c7b1632060"}
```

```json
{
  "data": {
    "reportId": "0193d4e7-1da0-7fa4-a501-f4c7b1632202",
    "decisionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632301",
    "result": "FIXED",
    "rejectCode": null,
    "isFinal": true,
    "reportStatus": "FIXED",
    "acceptedDecisionId": null,
    "acceptedResolution": null,
    "rental": {
      "rentalId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
      "status": "ENDED",
      "endReason": "ADMIN_RETURN",
      "endedAt": "2026-12-19T15:20:40+09:00",
      "returnStationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632102"
    },
    "fee": {"feeRevision": 1, "feeAmount": 1000, "correctionCause": null, "isFeeChanged": true},
    "bike": {"bikeNo": "001-000123", "usageStatus": "IDLE", "unrecoveredReason": null, "currentStationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632102"},
    "resolvedAt": "2026-12-19T16:10:00+09:00"
  }
}
```

신고한 뒤 다시 타고 있어 거절한 응답(F-RNT-07 E5)입니다. 같은 결정 이력 번호로 다시 오면 상태가 바뀐 뒤에도 이 응답을 그대로 돌려줍니다.

```json
{
  "data": {
    "reportId": "0193d4e7-1da0-7fa4-a501-f4c7b1632202",
    "decisionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632302",
    "result": "REJECTED",
    "rejectCode": "RENTAL_IN_USE",
    "isFinal": true,
    "reportStatus": "RECEIVED",
    "acceptedDecisionId": null,
    "acceptedResolution": null,
    "rental": {
      "rentalId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
      "status": "OVERDUE",
      "endReason": null,
      "endedAt": null,
      "returnStationId": null
    },
    "fee": null,
    "bike": {"bikeNo": "001-000123", "usageStatus": "RIDING", "unrecoveredReason": null, "currentStationId": null},
    "resolvedAt": null
  }
}
```

<a id="api-rnt-31" name="api-rnt-31"></a>

### 3.4 API-RNT-31 대여자 도난 신고 반영

- POST `/internal/rental/theft-reports` · F-RNT-21 대여자 도난 신고 반영 · R-RNT-14, D-RNT-24·94·108·114·154
- 호출: 같은 지역 report(Report F-RPT-01 시민 신고 등록 · 접수). 무응답: report가 같은 신고 번호로 다시 보냄.
- 대여가 이용 중·연체이고 신고자가 대여자면 신고 시각에 대여를 끝내고(S3, 종료 사유 `THEFT_REPORTED`) 자전거를 미회수(도난)로 둡니다. 점검 지정(사유 `UNRECOVERED`, 근거 번호 = 대여 번호)을 요청합니다(EV-RNT-10).
- 신고 시각 뒤에 이미 도난 전환됐으면(E4) 종료 사유와 종료 시각을 바꾸고 S4로 요금을 정정합니다. `result = CORRECTED`입니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| body | reportId | string | Y | 신고 번호 | 멱등 키 |
| body | rentalId | string | Y | 대여 번호 | 그 지자체의 대여 |
| body | reporterId | string | Y | 신고자 회원 번호 | 대여자 |
| body | reportedAt | string | Y | 신고 시각 | ISO 8601 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.reportId | string | N | 신고 번호 |
| 200 | data.result | string | N | `ENDED` 신고 시각에 종료, `CORRECTED` 도난 전환을 대여자 도난 신고로 정정(E4), `REJECTED` |
| 200 | data.rejectCode | string | Y | 거절 사유(아래) |
| 200 | data.isFinal | boolean | N | 모두 참 |
| 200 | data.rental | object | Y | 지금 대여 상태. `rentalId`, `status`, `endReason`, `endedAt`. 거절이면 현재 상태 |
| 200 | data.fee | object | Y | `feeRevision`, `feeAmount`. 요금 항목이 없어 미확정이면 null |
| 200 | data.bike | object | Y | 그 대여의 자전거. `bikeNo`, `usageStatus`, `unrecoveredReason` |

| `rejectCode` | 발생 조건 | 예외 흐름 |
|---|---|---|
| RENTAL_ENDED | 대여가 이미 종료됨(E4 제외). 현재 상태를 함께 줌 | F-RNT-21 E1 |
| NOT_OWNER | 신고자가 대여자가 아님. 반영하지 않음 | F-RNT-21 E3 |
| TARGET_NOT_FOUND | 그 지자체에 없는 대여 번호 | 입력 검증 |

같은 신고가 다시 오면(E2) 처음 결과를 돌려줍니다.

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | RNT_INVALID_REQUEST | 형식 오류 | 입력 검증 |
| 409 | RNT_REQUEST_CONFLICT | 같은 신고 번호인데 내용이 다름. `reporterId`는 대조하지 않음(D-RNT-234) | 1.2 |

```http
POST /internal/rental/theft-reports HTTP/1.1
X-Internal-Service: report
X-Internal-Token: <token>
X-Tenant-ID: 001
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632903
Idempotency-Key: 0193d4e7-1da0-7fa4-a501-f4c7b1632203
Content-Type: application/json

{"reportId":"0193d4e7-1da0-7fa4-a501-f4c7b1632203","rentalId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001","reporterId":"0193d4e7-1da0-7fa4-a501-f4c7b1632040","reportedAt":"2026-12-19T14:50:00+09:00"}
```

```json
{
  "data": {
    "reportId": "0193d4e7-1da0-7fa4-a501-f4c7b1632203",
    "result": "ENDED",
    "rejectCode": null,
    "isFinal": true,
    "rental": {
      "rentalId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
      "status": "ENDED",
      "endReason": "THEFT_REPORTED",
      "endedAt": "2026-12-19T14:50:00+09:00"
    },
    "fee": {"feeRevision": 1, "feeAmount": 0},
    "bike": {"bikeNo": "001-000123", "usageStatus": "UNRECOVERED", "unrecoveredReason": "THEFT"}
  }
}
```

<a id="api-rnt-32" name="api-rnt-32"></a>

### 3.5 API-RNT-32 고장 신고 반영

- POST `/internal/rental/bikes/{bikeNo}/breakdown-reports` · F-RNT-25 고장 신고·미발견·위치 정정 반영(고장 신고) · R-RNT-14, D-RNT-108·120
- 호출: 같은 지역 report(Report F-RPT-01 시민 신고 등록 · 접수). report는 bike를 직접 부르지 않습니다. 무응답: report가 같은 신고 번호로 다시 보냄.
- 사본에 있는 자전거면 이용 상태와 상관없이 점검 지정(사유 `BREAKDOWN_REPORT`)을 요청합니다(EV-RNT-10). 이용 상태와 진행 중인 대여는 바꾸지 않습니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | bikeNo | string | Y | 자전거 식별번호 | 형식 |
| body | reportId | string | Y | 신고 번호 | 멱등 키 |
| body | faultType | string | Y | 고장 세부 유형(report의 값 그대로) | 30자 이하 |
| body | reportedAt | string | Y | 신고 시각 | ISO 8601 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.reportId | string | N | 신고 번호 |
| 200 | data.result | string | N | `INSPECTION_REQUESTED` 점검 지정 요청함, `REJECTED` |
| 200 | data.rejectCode | string | Y | `BIKE_NOT_REGISTERED` |
| 200 | data.isFinal | boolean | N | 참 |
| 200 | data.setSeq | integer | Y | 지정 순번(EV-RNT-10의 값) |

| `rejectCode` | 발생 조건 | 예외 흐름 |
|---|---|---|
| BIKE_NOT_REGISTERED | 등록되지 않은 자전거(사본에 없음). report가 신고를 닫고 시민에게 번호 확인을 알림 | F-RNT-25 E3 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | RNT_INVALID_REQUEST | 형식 오류 | 입력 검증 |
| 403 | RNT_TENANT_MISMATCH | 자전거 식별번호 앞자리가 이 지역이 아님 | F-RNT-25 E5 |
| 409 | RNT_REQUEST_CONFLICT | 같은 신고 번호인데 내용이 다름 | 1.2 |

```http
POST /internal/rental/bikes/001-000123/breakdown-reports HTTP/1.1
X-Internal-Service: report
X-Internal-Token: <token>
X-Tenant-ID: 001
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632904
Idempotency-Key: 0193d4e7-1da0-7fa4-a501-f4c7b1632204
Content-Type: application/json

{"reportId":"0193d4e7-1da0-7fa4-a501-f4c7b1632204","faultType":"BRAKE","reportedAt":"2026-12-19T13:00:00+09:00"}
```

```json
{"data":{"reportId":"0193d4e7-1da0-7fa4-a501-f4c7b1632204","result":"INSPECTION_REQUESTED","rejectCode":null,"isFinal":true,"setSeq":3}}
```

<a id="api-rnt-33" name="api-rnt-33"></a>

### 3.6 API-RNT-33 미발견·위치 정정 반영

- POST `/internal/rental/bikes/{bikeNo}/site-checks` · F-RNT-25 고장 신고·미발견·위치 정정 반영(미발견, 위치 정정) · R-RNT-14, D-RNT-36·94·106·119·122·154
- 호출: 같은 지역 report(Report F-RPT-03 신고 확인 · 처리 결정 · 답변). 무응답: report가 같은 결정 이력 번호로 다시 보냄.
- 미발견: 대기 → 미회수(분실, 분실 원인 `NOT_FOUND`), 현재 대여소 비움. 점검 지정(사유 `UNRECOVERED`, 근거 번호 = 결정 이력 번호)을 요청합니다(EV-RNT-10). 위치 정정: 대기일 때만 현재 대여소를 바꿉니다. 이미 그 대여소에 있으면 아무것도 바꾸지 않고 `RELOCATED`로 답합니다(D-RNT-240). 대기 자전거 수가 바뀌면 EV-RNT-05를 보냅니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | bikeNo | string | Y | 자전거 식별번호 | 그 지자체의 자전거 |
| body | reportId | string | Y | 신고 번호 | |
| body | decisionId | string | Y | 결정 이력 번호 | 멱등 키 |
| body | siteResult | string | Y | `NOT_FOUND` 미발견, `RELOCATED` 위치 정정(Report ERD `site_result`의 값) | 값 목록 |
| body | stationId | string | 조건 | 정정할 대여소 | `RELOCATED`일 때 필수 |
| body | checkedAt | string | Y | 관리자가 현장을 확인한 시각 | ISO 8601 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.decisionId | string | N | 결정 이력 번호 |
| 200 | data.result | string | N | `LOST_SET` 미회수(분실)로 바꿈, `RELOCATED` 현재 대여소를 바꿈, `REJECTED` |
| 200 | data.rejectCode | string | Y | 거절 사유(아래) |
| 200 | data.isFinal | boolean | N | 참. 다시 결정하면 새 번호로 옴 |
| 200 | data.bike | object | Y | 지금 상태. `bikeNo`, `usageStatus`, `unrecoveredReason`, `currentStationId`, `changedAt`(rental이 바꿔 저장한 시각). 거절이면 현재 상태. 다른 지자체 자전거나 사본에 없는 자전거면 null |

| `rejectCode` | 발생 조건 | 예외 흐름 |
|---|---|---|
| STATE_MISMATCH | 대기가 아니거나, 현장 확인 시각 뒤에 이용 상태나 현재 대여소가 바뀜(바뀐 시각은 rental이 저장한 시각) | F-RNT-25 E1 |
| OTHER_TENANT | 다른 지자체의 자전거·대여소 | F-RNT-25 E2 |
| BIKE_NOT_REGISTERED | 이 지자체 번호인데 사본에 없는 자전거 | F-RNT-25 E2 |
| STATION_NOT_FOUND | 대여소 사본에 없는 대여소 | F-RNT-25 E4 |

`STATION_NOT_FOUND`로 거절했으면 응답과 따로 그 대여소 하나를 station(API-STN-16)에 물어 사본을 맞춥니다. 이번 거절은 바꾸지 않고, 새 결정 이력 번호로 다시 결정하면 그때의 사본으로 판정합니다(D-RNT-106). 관리자에게 하는 안내는 API-RNT-30과 같습니다.

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | RNT_INVALID_REQUEST | 형식 오류, 위치 정정인데 대여소 없음 | 입력 검증 |
| 409 | RNT_REQUEST_CONFLICT | 같은 결정 이력 번호인데 내용이 다름. 미발견으로 온 번호가 위치 정정으로 다시 와도 같음(D-RNT-234) | 1.2 |

```http
POST /internal/rental/bikes/001-000124/site-checks HTTP/1.1
X-Internal-Service: report
X-Internal-Token: <token>
X-Tenant-ID: 001
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632905
Idempotency-Key: 0193d4e7-1da0-7fa4-a501-f4c7b1632302
Content-Type: application/json

{"reportId":"0193d4e7-1da0-7fa4-a501-f4c7b1632205","decisionId":"0193d4e7-1da0-7fa4-a501-f4c7b1632302","siteResult":"NOT_FOUND","checkedAt":"2026-12-19T11:00:00+09:00"}
```

```json
{"data":{"decisionId":"0193d4e7-1da0-7fa4-a501-f4c7b1632302","result":"LOST_SET","rejectCode":null,"isFinal":true,"bike":{"bikeNo":"001-000124","usageStatus":"UNRECOVERED","unrecoveredReason":"LOST","currentStationId":null,"changedAt":"2026-12-19T11:05:00+09:00"}}}
```

<a id="api-rnt-34" name="api-rnt-34"></a>

### 지역 rental · field-ops와 bike가 부르는 API

### 3.7 API-RNT-34 스캔 반영

- POST `/internal/rental/bikes/{bikeNo}/scans` · F-RNT-24 현장 작업 반영(수거, 회수, 거치, 센터 상차, 센터 하차) · R-RNT-14, D-RNT-33·37·41·42·69·103·106·115·135·136
- 호출: 같은 지역 field-ops(FieldOps F-FOP-07 재배치 QR 스캔 (정상 회수 · 배치 · 미배치 거치 · 고장 발견), F-FOP-08 고장 · 신고 회수 QR 스캔 · 소속 센터 하차 · 자전거별 미발견 보고, F-FOP-03 재배치 · 고장 회수 · 미발견 이력 조회 및 수동 재배정 · 오프라인 입고 기록, F-FOP-10 배송기사 중지 잠금 및 지자체 운영 종료 정리). 무응답: field-ops가 같은 스캔 고유값으로 다시 보냄. 같은 스캔이 다시 오면 처음 결과를 돌려줍니다(E5).
- field-ops의 스캔 종류는 `NORMAL_COLLECT` → `COLLECT`, `RECOVER` → `RECOVER`, `NORMAL_DEPLOY`·`FIRST_DOCK` → `DOCK`, `CENTER_LOAD`·`CENTER_UNLOAD`는 그대로 보냅니다. `CENTER_INTAKE`·`DIRECT_INTAKE`는 API-RNT-35, `FAULT_FOUND`는 API-RNT-37입니다.
- 운영 상태(점검 등)로는 거치·센터 상차·센터 하차만 거절합니다. 수거는 점검 여부를 응답에만 담습니다. 대기 자전거 수가 바뀌면 EV-RNT-05를, 회수로 장기 미회수 표시가 N이 되면 EV-RNT-04를 보냅니다.
- 운영하지 않는 대여소·사본에 없는 대여소(E3)나 단말 미연결(E9)로 거절했으면 응답과 따로 그 한 건을 station(API-STN-16)·bike(API-BIK-17)에 물어 사본을 맞춥니다. 이번 거절은 바꾸지 않습니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | bikeNo | string | Y | 자전거 식별번호 | 형식 |
| body | scanId | string | Y | 스캔 고유값(field-ops 발급) | 40자 이하. 멱등 키 |
| body | scanType | string | Y | `COLLECT` 수거, `RECOVER` 회수, `DOCK` 거치, `CENTER_LOAD` 센터 상차, `CENTER_UNLOAD` 센터 하차 | 값 목록 |
| body | taskId | string | N | 작업 번호 | 40자 이하. 작업 없이 하는 호출(미배치 최초 거치, 오프라인 입고의 앞 단계, 종료 인계의 정상 하차)은 보내지 않음 |
| body | taskTenantId | string | Y | 작업 지자체 | `X-Tenant-ID`와 같음. 다르면 403 `RNT_TENANT_MISMATCH`(1.2) |
| body | stationId | string | 조건 | 수거 대여소 또는 거치 대여소 | `COLLECT`·`DOCK`일 때 필수. 보내면 공백만으로는 안 됨 |
| body | centerId | string | 조건 | 정비센터 번호 | `CENTER_LOAD`·`CENTER_UNLOAD`일 때 필수. 보내면 공백만으로는 안 됨 |
| body | scannedAt | string | Y | 스캔 시각 | ISO 8601 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.scanId | string | N | 스캔 고유값 |
| 200 | data.result | string | N | `APPLIED` 반영, `REJECTED` |
| 200 | data.rejectCode | string | Y | 거절 사유(아래) |
| 200 | data.isFinal | boolean | N | 참. 배송기사가 다시 스캔하면 새 스캔 고유값으로 옴 |
| 200 | data.usageStatus | string | Y | 지금 이용 상태. 거절이면 현재 상태 |
| 200 | data.currentStationId | string | Y | 지금 현재 대여소 |
| 200 | data.isInspection | boolean | Y | 점검이 걸렸는지(점검 사유나 점검을 거는 요청한 사용 제한. LTE 이상 제외). 수거·회수 응답에 담음 |
| 200 | data.isFirstDock | boolean | Y | 미배치 → 대기인 첫 거치였는지 |
| 200 | data.stationStatus | string | Y | `STATION_NOT_OPERATING` 거절일 때 그 대여소의 운영 상태. 사본에 없는 대여소는 `WAIT_INSTALL` |

| `rejectCode` | 발생 조건 | 예외 흐름 |
|---|---|---|
| NOT_TASK_BIKE | 자전거가 작업 지자체 소속이 아니거나, 수거 때 현재 대여소가 수거 대여소와 다름 | F-RNT-24 E1 |
| STATE_MISMATCH | 이용 상태가 조건에 맞지 않음. 현재 상태를 함께 줌. 수거 대여소 불일치와 겹치면 이 값으로 답함(D-RNT-254) | F-RNT-24 E2 |
| STATION_OTHER_TENANT | 거치 대여소가 다른 지자체 | F-RNT-24 E3 |
| STATION_NOT_OPERATING | 거치 대여소가 운영이 아님(설치 대기·일시 중지·폐쇄, 사본에 없음). 점검에도 해당하면 `INSPECTION`으로 답함 | F-RNT-24 E3 |
| CONFLICT | 요청을 차례로 판정하지 못한 때를 위해 남겨 둔 값(3장 머리말). 현재 상태를 함께 줌 | 3장 머리말 |
| INSPECTION | 점검이 걸린 자전거의 거치·센터 상차·센터 하차. 정비센터 입고를 안내 | F-RNT-24 E8 |
| DEVICE_UNLINKED | 거치하려는 자전거의 단말 공개키 사본이 없음. E3·E8에도 해당하면 그쪽으로 답함 | F-RNT-24 E9 |
| BIKE_NOT_REGISTERED | 이 지자체 번호인데 사본에 없는 자전거 | F-RNT-24 E10 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | RNT_INVALID_REQUEST | 형식 오류, 스캔 종류에 필요한 값 없음 | 입력 검증 |
| 409 | RNT_REQUEST_CONFLICT | 같은 스캔 고유값인데 내용이 다름 | 1.2 |

```http
POST /internal/rental/bikes/001-000123/scans HTTP/1.1
X-Internal-Service: field-ops
X-Internal-Token: <token>
X-Tenant-ID: 001
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632906
Idempotency-Key: 0193d4e7-1da0-7fa4-a501-f4c7b1632401
Content-Type: application/json

{"scanId":"0193d4e7-1da0-7fa4-a501-f4c7b1632401","scanType":"DOCK","taskId":"0193d4e7-1da0-7fa4-a501-f4c7b1632410","taskTenantId":"001","stationId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632103","scannedAt":"2026-12-19T10:00:00+09:00"}
```

```json
{"data":{"scanId":"0193d4e7-1da0-7fa4-a501-f4c7b1632401","result":"REJECTED","rejectCode":"STATION_NOT_OPERATING","isFinal":true,"usageStatus":"IN_TRANSIT","currentStationId":null,"isInspection":false,"isFirstDock":null,"stationStatus":"PAUSED"}}
```

<a id="api-rnt-35" name="api-rnt-35"></a>

### 3.8 API-RNT-35 정비센터 입고 반영

- POST `/internal/rental/bikes/{bikeNo}/center-intakes` · F-RNT-24 현장 작업 반영(정비센터 입고) · D-RNT-43·44·121
- 호출: 같은 지역 field-ops(FieldOps F-FOP-08 고장 · 신고 회수 QR 스캔 · 소속 센터 하차 · 자전거별 미발견 보고, F-FOP-03 재배치 · 고장 회수 · 미발견 이력 조회 및 수동 재배정 · 오프라인 입고 기록, F-FOP-10 배송기사 중지 잠금 및 지자체 운영 종료 정리). 무응답: field-ops가 같은 입고 번호로 다시 보냄.
- 운송 중 → 정비 중. 센터에 있는 미배치 자전거는 점검이 걸려 있을 때만 정비 중으로 바꿉니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | bikeNo | string | Y | 자전거 식별번호 | 형식 |
| body | intakeId | string | Y | 입고 번호(field-ops 발급) | 40자 이하. 멱등 키 |
| body | taskTenantId | string | Y | 작업 지자체 | `X-Tenant-ID`와 같음. 다르면 403 `RNT_TENANT_MISMATCH`(1.2) |
| body | centerId | string | Y | 정비센터 번호 | 40자 이하 |
| body | intakeAt | string | Y | 입고 시각 | ISO 8601 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.intakeId | string | N | 입고 번호 |
| 200 | data.result | string | N | `APPLIED`, `REJECTED` |
| 200 | data.rejectCode | string | Y | 거절 사유(아래) |
| 200 | data.isFinal | boolean | N | 참 |
| 200 | data.usageStatus | string | Y | 지금 이용 상태 |

| `rejectCode` | 발생 조건 | 예외 흐름 |
|---|---|---|
| NOT_TASK_BIKE | 자전거가 작업 지자체 소속이 아님 | F-RNT-24 E1 |
| STATE_MISMATCH | 운송 중이 아님. 미배치인데 점검이 걸려 있지 않음 | F-RNT-24 E2 |
| CONFLICT | 요청을 차례로 판정하지 못한 때를 위해 남겨 둔 값(3장 머리말) | 3장 머리말 |
| BIKE_NOT_REGISTERED | 이 지자체 번호인데 사본에 없는 자전거 | F-RNT-24 E10 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | RNT_INVALID_REQUEST | 형식 오류 | 입력 검증 |
| 409 | RNT_REQUEST_CONFLICT | 같은 입고 번호인데 내용이 다름 | 1.2 |

```http
POST /internal/rental/bikes/001-000123/center-intakes HTTP/1.1
X-Internal-Service: field-ops
X-Internal-Token: <token>
X-Tenant-ID: 001
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632907
Idempotency-Key: 0193d4e7-1da0-7fa4-a501-f4c7b1632402
Content-Type: application/json

{"intakeId":"0193d4e7-1da0-7fa4-a501-f4c7b1632402","taskTenantId":"001","centerId":"0193d4e7-1da0-7fa4-a501-f4c7b1632420","intakeAt":"2026-12-19T11:30:00+09:00"}
```

```json
{"data":{"intakeId":"0193d4e7-1da0-7fa4-a501-f4c7b1632402","result":"APPLIED","rejectCode":null,"isFinal":true,"usageStatus":"IN_REPAIR"}}
```

<a id="api-rnt-36" name="api-rnt-36"></a>

### 3.9 API-RNT-36 회수 실패 신고 반영

- POST `/internal/rental/bikes/{bikeNo}/recovery-failures` · F-RNT-24 현장 작업 반영(회수 실패 신고) · R-RNT-14, D-RNT-99·154
- 호출: 같은 지역 field-ops(FieldOps F-FOP-08 고장 · 신고 회수 QR 스캔 · 소속 센터 하차 · 자전거별 미발견 보고의 미발견 보고). 무응답: field-ops가 같은 보고 번호로 다시 보냄.
- 이미 장기 미회수인 자전거의 신고도 반영하고 변경 차수를 올려 보냅니다. 그사이 접수된 신고까지 닫기 위해서입니다. 바뀐 시각은 받은 신고 시각 가운데 가장 늦은 것입니다.
- 미회수면 이용 상태를 그대로 두고, 대기면 미회수(분실, 분실 원인 `RECOVERY_FAIL`)로 바꾸고 점검 지정(사유 `UNRECOVERED`, 근거 번호 = 보고 번호)을 요청합니다. 두 경우 모두 장기 미회수를 바로 Y로 하고 EV-RNT-04를 보내며 이상 건(`RECOVERY_FAIL`)을 남깁니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | bikeNo | string | Y | 자전거 식별번호 | 형식 |
| body | failureReportId | string | Y | 보고 번호(field-ops 발급) | 40자 이하. 멱등 키 |
| body | taskId | string | Y | 작업 번호 | |
| body | taskTenantId | string | Y | 작업 지자체 | `X-Tenant-ID`와 같음. 다르면 403 `RNT_TENANT_MISMATCH`(1.2) |
| body | reportedAt | string | Y | 신고 시각 | ISO 8601 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.failureReportId | string | N | 보고 번호 |
| 200 | data.result | string | N | `APPLIED`, `REJECTED` |
| 200 | data.rejectCode | string | Y | 거절 사유(아래) |
| 200 | data.isFinal | boolean | N | 참 |
| 200 | data.usageStatus | string | Y | 지금 이용 상태 |
| 200 | data.unrecoveredReason | string | Y | 회수 사유 |
| 200 | data.currentStationId | string | Y | 지금 현재 대여소 |
| 200 | data.isLongUnrecovered | boolean | Y | 장기 미회수 여부 |

| `rejectCode` | 발생 조건 | 예외 흐름 |
|---|---|---|
| NOT_TASK_BIKE | 자전거가 작업 지자체 소속이 아님 | F-RNT-24 E1 |
| STATE_MISMATCH | 미회수도 대기도 아니거나, 신고 시각 뒤에 이용 상태나 현재 대여소가 바뀜. 현재 상태를 함께 줌 | F-RNT-24 E6 |
| CONFLICT | 요청을 차례로 판정하지 못한 때를 위해 남겨 둔 값(3장 머리말) | 3장 머리말 |
| BIKE_NOT_REGISTERED | 이 지자체 번호인데 사본에 없는 자전거 | F-RNT-24 E10 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | RNT_INVALID_REQUEST | 형식 오류 | 입력 검증 |
| 409 | RNT_REQUEST_CONFLICT | 같은 보고 번호인데 내용이 다름 | 1.2 |

```http
POST /internal/rental/bikes/001-000124/recovery-failures HTTP/1.1
X-Internal-Service: field-ops
X-Internal-Token: <token>
X-Tenant-ID: 001
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632908
Idempotency-Key: 0193d4e7-1da0-7fa4-a501-f4c7b1632403
Content-Type: application/json

{"failureReportId":"0193d4e7-1da0-7fa4-a501-f4c7b1632403","taskId":"0193d4e7-1da0-7fa4-a501-f4c7b1632411","taskTenantId":"001","reportedAt":"2026-12-19T12:00:00+09:00"}
```

```json
{"data":{"failureReportId":"0193d4e7-1da0-7fa4-a501-f4c7b1632403","result":"APPLIED","rejectCode":null,"isFinal":true,"usageStatus":"UNRECOVERED","unrecoveredReason":"LOST","currentStationId":null,"isLongUnrecovered":true}}
```

<a id="api-rnt-37" name="api-rnt-37"></a>

### 3.10 API-RNT-37 작업 중 고장 발견 반영

- POST `/internal/rental/bikes/{bikeNo}/field-faults` · F-RNT-24 현장 작업 반영(작업 중 고장 발견) · R-RNT-14, D-RNT-120
- 호출: 같은 지역 field-ops(FieldOps F-FOP-07 재배치 QR 스캔 (정상 회수 · 배치 · 미배치 거치 · 고장 발견)). 무응답: field-ops가 같은 스캔 고유값으로 다시 보냄.
- 이용 상태는 바꾸지 않고 점검 지정(사유 `FIELD_FAULT`)을 요청합니다(EV-RNT-10).
- 이미 현장 고장으로 지정된 자전거면 새 지정 순번으로 다시 요청합니다. 앞의 지정이 반영 전이면 두 발견 시각 중 늦은 것을 담습니다(R-RNT-14). 고장 내용은 같은 번호를 대조하는 데만 쓰고 저장하지 않습니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | bikeNo | string | Y | 자전거 식별번호 | 형식 |
| body | scanId | string | Y | 스캔 고유값 | 멱등 키 |
| body | taskId | string | N | 작업 번호 | 방문 밖에서 발견한 고장은 보내지 않음 |
| body | taskTenantId | string | Y | 작업 지자체 | `X-Tenant-ID`와 같음. 다르면 403 `RNT_TENANT_MISMATCH`(1.2) |
| body | faultContent | string | Y | 고장 내용 | 500자 이하(안) |
| body | foundAt | string | Y | 발견 시각 | ISO 8601 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.scanId | string | N | 스캔 고유값 |
| 200 | data.result | string | N | `INSPECTION_REQUESTED`, `REJECTED` |
| 200 | data.rejectCode | string | Y | 거절 사유(아래) |
| 200 | data.isFinal | boolean | N | 참 |
| 200 | data.setSeq | integer | Y | 지정 순번 |

| `rejectCode` | 발생 조건 | 예외 흐름 |
|---|---|---|
| NOT_TASK_BIKE | 자전거가 작업 지자체 소속이 아님 | F-RNT-24 E1 |
| BIKE_NOT_REGISTERED | 이 지자체 번호인데 사본에 없는 자전거 | F-RNT-24 E10 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | RNT_INVALID_REQUEST | 형식 오류 | 입력 검증 |
| 409 | RNT_REQUEST_CONFLICT | 같은 스캔 고유값인데 내용이 다름 | 1.2 |

```http
POST /internal/rental/bikes/001-000123/field-faults HTTP/1.1
X-Internal-Service: field-ops
X-Internal-Token: <token>
X-Tenant-ID: 001
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632909
Idempotency-Key: 0193d4e7-1da0-7fa4-a501-f4c7b1632404
Content-Type: application/json

{"scanId":"0193d4e7-1da0-7fa4-a501-f4c7b1632404","taskId":"0193d4e7-1da0-7fa4-a501-f4c7b1632410","taskTenantId":"001","faultContent":"뒷바퀴 펑크","foundAt":"2026-12-19T10:05:00+09:00"}
```

```json
{"data":{"scanId":"0193d4e7-1da0-7fa4-a501-f4c7b1632404","result":"INSPECTION_REQUESTED","rejectCode":null,"isFinal":true,"setSeq":4}}
```

<a id="api-rnt-38" name="api-rnt-38"></a>

### 3.11 API-RNT-38 센터 정비 완료 반영

- POST `/internal/rental/bikes/{bikeNo}/repair-completions` · F-RNT-24 현장 작업 반영(센터 정비 완료) · D-RNT-44·108
- 호출: 같은 지역 bike([Bike API-BIK-09](../bike/Bike_API명세서.md#api-bik-09)의 정비 완료 처리, Bike F-BIK-04 센터 정비 완료). 무응답: bike가 같은 정비 번호로 다시 부름.
- 사본의 자전거 버전이 받은 버전 이상이고 요청한 사용 제한이 없고 정비 중이면 미배치로 바꿉니다. 대여소 지정은 거치 스캔으로 합니다. LTE 이상을 뺀 사용 제한을 닫습니다(D-RNT-196).
- 정비 중인지, 사본의 버전, 요청한 사용 제한 순서로 봅니다. 정비 중이 아니면 다시 불러도 결과가 같기 때문입니다.
- `KEY_PENDING`·`LIMIT_PENDING`·`CONFLICT`는 확정 결과가 아니라 저장하지 않습니다(`isFinal = false`). bike가 같은 정비 번호로 다시 부르면 그때 상태로 다시 판정합니다.
- `BIKE_NOT_REGISTERED`와 `NOT_IN_MAINTENANCE`는 확정 결과입니다(`isFinal = true`). `BIKE_NOT_REGISTERED`를 받은 bike는 다시 부르지 않고 운영 경보(EV-COM-01 `BIK_UNKNOWN_BIKE`)를 요청한 뒤 정비 작업을 정비 대기로 돌립니다. 400·409도 bike가 다시 부르지 않고 운영 경보로 넘겨 사람이 확인합니다(D-RNT-159, Bike D-BIK-43).

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | bikeNo | string | Y | 자전거 식별번호 | 형식 |
| body | repairNo | string | Y | 정비 번호(bike 발급) | 40자 이하. 멱등 키 |
| body | bikeVersion | integer | Y | 정비 완료 시점의 자전거 버전 | 1 이상 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.repairNo | string | N | 정비 번호 |
| 200 | data.result | string | N | `APPLIED` 미배치로 바꿈, `REJECTED` |
| 200 | data.rejectCode | string | Y | 거절 사유(아래) |
| 200 | data.isFinal | boolean | N | 확정 결과인지. `KEY_PENDING`·`LIMIT_PENDING`·`CONFLICT`이면 거짓(같은 정비 번호로 다시 부름), 그 밖은 참 |
| 200 | data.usageStatus | string | Y | 지금 이용 상태 |
| 200 | data.copyBikeVersion | integer | Y | 사본의 자전거 버전 |

| `rejectCode` | 발생 조건 | 예외 흐름 |
|---|---|---|
| KEY_PENDING | 사본의 자전거 버전이 받은 버전보다 낮음(공개키 미반영). 다시 시도할 수 있음 | F-RNT-24 E4 |
| LIMIT_PENDING | 요청한 사용 제한을 bike가 아직 반영하지 않음. 다시 시도할 수 있음 | F-RNT-24 E4 |
| NOT_IN_MAINTENANCE | 정비 중이 아님. 동시 요청에서 진 것도 같음. 현재 상태를 함께 줌 | F-RNT-24 E2·E7 |
| CONFLICT | 요청을 차례로 판정하지 못한 때를 위해 남겨 둔 값(3장 머리말). 확정 결과가 아니며 다시 시도할 수 있음 | 3장 머리말 |
| BIKE_NOT_REGISTERED | 사본에 없는 자전거. 확정 결과이며 bike는 다시 부르지 않고 운영 경보를 요청함 | F-RNT-24 E10 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | RNT_INVALID_REQUEST | 형식 오류. bike는 다시 부르지 않고 운영 경보로 넘김 | 입력 검증 |
| 409 | RNT_REQUEST_CONFLICT | 같은 정비 번호인데 내용이 다름. bike는 다시 부르지 않고 운영 경보로 넘김 | 1.2 |

```http
POST /internal/rental/bikes/001-000123/repair-completions HTTP/1.1
X-Internal-Service: bike
X-Internal-Token: <token>
X-Tenant-ID: 001
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632910
Idempotency-Key: 0193d4e7-1da0-7fa4-a501-f4c7b1632501
Content-Type: application/json

{"repairNo":"0193d4e7-1da0-7fa4-a501-f4c7b1632501","bikeVersion":7}
```

```json
{"data":{"repairNo":"0193d4e7-1da0-7fa4-a501-f4c7b1632501","result":"REJECTED","rejectCode":"KEY_PENDING","isFinal":false,"usageStatus":"IN_REPAIR","copyBikeVersion":6}}
```

<a id="api-rnt-39" name="api-rnt-39"></a>

### 3.12 API-RNT-39 현장 현황 조회

- GET `/internal/rental/field-status` · F-RNT-31 현장 현황 조회 · D-RNT-36·87·99·115, NF(p99 3초)
- 호출: 같은 지역 field-ops(FieldOps F-FOP-09 2시간 정기 작업 업데이트 · 10분 실시간 재고·점검 자전거·신고 비교 · OR-Tools 최적화, 지자체마다 10분(안)에 한 번). 무응답(E1): field-ops가 이번 회차를 건너뛰고 기존 계획을 유지합니다.
- 세 목록을 같은 시점의 값으로 한 번에 줍니다. 페이지로 나누지 않습니다. 개인정보는 담지 않습니다. 원본 DB에서 읽습니다. 한 자전거는 `stationTargets`와 `outsideTargets` 가운데 하나에만 있습니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Tenant-ID | string | Y | 지자체 번호 | 이 지역 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.baseAt | string | N | 기준 시각 |
| 200 | data.stations[] | object[] | N | 대여소별 대여 가능 자전거 수. 사본에 있는 모든 대여소를 담고 한 대도 없으면 0. 일시 중지·폐쇄 대여소에 남은 자전거도 같은 기준으로 셈 |
| 200 | data.stations[].stationId | string | N | 대여소 번호 |
| 200 | data.stations[].availableCount | integer | N | 대여 가능 자전거 수(대기 + 운영 + 요청한 사용 제한 없음 + 단말 공개키 있음) |
| 200 | data.stationTargets[] | object[] | N | 대여소에 있는 회수 대상 |
| 200 | data.stationTargets[].bikeNo | string | N | 자전거 식별번호 |
| 200 | data.stationTargets[].stationId | string | N | 대여소. 자동 분실이면 분실 전 대여소 |
| 200 | data.stationTargets[].reason | string | N | 회수 사유. `INSPECTION` 대기이면서 점검 사유가 있거나 점검을 요청함, `AUTO_LOST` 자동 분실(장기 미회수 Y와 `outsideTargets`에 담은 자전거는 뺌) |
| 200 | data.outsideTargets[] | object[] | N | 대여소 밖 회수 대상. 신호 끊김이거나 장기 미회수 Y면 뺌 |
| 200 | data.outsideTargets[].bikeNo | string | N | 자전거 식별번호 |
| 200 | data.outsideTargets[].reason | string | N | 회수 사유. `THEFT`, `LOST`, `UNLOCK_FAIL` |
| 200 | data.outsideTargets[].latitude | number | N | 마지막 위치(위도) |
| 200 | data.outsideTargets[].longitude | number | N | 마지막 위치(경도) |
| 200 | data.outsideTargets[].locatedAt | string | N | 마지막 위치 확인 시각 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 503 | RNT_TEMPORARILY_UNAVAILABLE | 응답 시간 안에 돌려주지 못함 | F-RNT-31 E1 |

```http
GET /internal/rental/field-status HTTP/1.1
X-Internal-Service: field-ops
X-Internal-Token: <token>
X-Tenant-ID: 001
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632911
```

```json
{
  "data": {
    "baseAt": "2026-12-19T10:00:00+09:00",
    "stations": [
      {"stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632101", "availableCount": 7}
    ],
    "stationTargets": [
      {"bikeNo": "001-000125", "stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632101", "reason": "INSPECTION"}
    ],
    "outsideTargets": [
      {"bikeNo": "001-000126", "reason": "THEFT", "latitude": 37.5651, "longitude": 126.9895, "locatedAt": "2026-12-19T09:50:00+09:00"}
    ]
  }
}
```

<a id="api-rnt-40" name="api-rnt-40"></a>

### 지역 rental · statistics, mileage, tenant, integration, 중앙 rental이 부르는 API

API-RNT-40~42는 모든 응답에 대조 마감 표시(`isReconClosed`)와 마감 날짜(`reconClosedDate`)를 담습니다. 운영 종료한 지자체가 정리 완료되면 지역 rental이 하루 한 번 지자체 상태 대조에서 받은 정리 완료 시각이 든 날짜부터 참으로 줍니다(D-RNT-144). 원본 DB에서 읽습니다. 응답하지 않으면(F-RNT-32 E1) statistics와 mileage가 다음 날 다시 묻습니다.

### 3.13 API-RNT-40 날짜별 종료 대여 건수

- GET `/internal/rental/daily-rentals/counts` · F-RNT-32 날짜별 대여 집계 조회(건수 대조) · D-RNT-117·144
- 호출: statistics(Statistics F-STT-04 일 1회 실제 기록 대조 · 보정, 하루 1회). 무응답: 다음 날 다시 물음.
- 대여 시작 날짜(KST)별로 끝난 대여 수를 줍니다. 끝난 대여가 없는 날짜도 0으로 줍니다. 요금 없이 종료(F-RNT-07 A2)는 뺍니다. 이관 대여는 세지 않습니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| query | from | string | Y | 대여 시작 날짜 시작(KST) | `YYYY-MM-DD` |
| query | to | string | Y | 대여 시작 날짜 끝 | `from` 이상. 최대 31일(안) |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.tenantId | string | N | 지자체 번호 |
| 200 | data.baseAt | string | N | 센 시각 |
| 200 | data.items[].date | string | N | 대여 시작 날짜(KST) |
| 200 | data.items[].endedCount | integer | N | 그 날 시작해 끝난 유효 대여 수 |
| 200 | data.isReconClosed | boolean | N | 대조 마감 표시 |
| 200 | data.reconClosedDate | string | Y | 마감 날짜(KST). 마감 전이면 null |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | RNT_INVALID_REQUEST | 날짜 형식 오류, 범위 초과 | 입력 검증 |
| 503 | RNT_TEMPORARILY_UNAVAILABLE | 응답하지 못함 | F-RNT-32 E1 |

```http
GET /internal/rental/daily-rentals/counts?from=2026-12-18&to=2026-12-18 HTTP/1.1
X-Internal-Service: statistics
X-Internal-Token: <token>
X-Tenant-ID: 001
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632912
```

```json
{"data":{"tenantId":"001","baseAt":"2026-12-19T03:00:00+09:00","items":[{"date":"2026-12-18","endedCount":1240}],"isReconClosed":false,"reconClosedDate":null}}
```

<a id="api-rnt-41" name="api-rnt-41"></a>

### 3.14 API-RNT-41 날짜별 대여 목록

- GET `/internal/rental/daily-rentals` · F-RNT-32 날짜별 대여 집계 조회(다시 집계, 적립 대조, 정정 재전송 대조) · D-RNT-102·117·144
- 호출: statistics(Statistics F-STT-04 일 1회 실제 기록 대조 · 보정), mileage(Mileage F-MIL-12 적립 대조). 하루 1회. 무응답: 다음 날 다시 물음.
- `usage`에 따라 날짜의 뜻과 돌려주는 값이 다릅니다. 항목은 EV-RNT-03의 payload(4.3)와 같은 이름입니다.

| `usage` | 호출자 | `date`의 뜻 | 돌려주는 값 |
|---|---|---|---|
| `RECOUNT` 다시 집계 | statistics | 대여 시작 날짜 | 그 날 시작한 대여 중 조회 시점까지 끝난 대여. 요금 없이 종료한 대여도 `isNoCharge`를 참으로 해 넣음(Statistics D-STT-22) |
| `FIRST_END` 적립 대조 | mileage | 종료를 기록한 날짜 | 그 날 종료가 기록된 대여. 나중에 정정됐어도 처음 종료 때의 값(D-RNT-102) |
| `CORRECTED` 정정 재전송 대조 | mileage, statistics | 정정 재전송을 기록한 날짜 | 그 날 정정해 다시 보낸 대여. 대여 번호별 지금 값(원래 대여 시작 시각, 늦은 반납 포함)과 정정 표시. 같은 건의 전송 재시도는 한 번만 셈 |

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| query | usage | string | Y | 쓰임 | 위 표의 값 |
| query | date | string | Y | 날짜(KST) | `YYYY-MM-DD` |
| query | cursor | string | N | 이어 받을 위치 | 직전 `page.nextCursor` |
| query | size | integer | N | 페이지 크기 | 1~1,000, 기본 1,000(안) |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.tenantId | string | N | 지자체 번호 |
| 200 | data.totalCount | integer | N | 그 날의 전체 건수. 없으면 0 |
| 200 | data.isReconClosed | boolean | N | 대조 마감 표시 |
| 200 | data.reconClosedDate | string | Y | 마감 날짜 |
| 200 | data.items[] | object[] | N | 대여 목록. 없으면 빈 배열 |
| 200 | data.items[].rentalId | string | N | 대여 번호 |
| 200 | data.items[].userId | string | Y | 이용자. 탈퇴 확정으로 회원 번호를 지운 대여면 null이고, 목록과 `totalCount`에서 빼지 않음(D-RNT-222) |
| 200 | data.items[].startedAt | string | N | 대여 시작 시각(정정이어도 원래 시작 시각) |
| 200 | data.items[].rentStationId | string | N | 대여를 시작한 대여소 |
| 200 | data.items[].dueAt | string | N | 반납 예정 시각 |
| 200 | data.items[].endedAt | string | N | 종료 시각(S3). 반납이면 잠근 시각 |
| 200 | data.items[].returnStationId | string | Y | 반납 대여소 |
| 200 | data.items[].endReason | string | N | 종료 사유(1.2) |
| 200 | data.items[].isLateReturn | boolean | N | 늦은 반납 표시 |
| 200 | data.items[].isNoCharge | boolean | N | 요금 없이 종료 표시 |
| 200 | data.items[].isCorrection | boolean | N | 정정 표시. `CORRECTED`에서만 참 |
| 200 | page | object | N | `nextCursor`, `size` |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | RNT_INVALID_REQUEST | 쓰임 값·날짜 형식 오류 | 입력 검증 |
| 503 | RNT_TEMPORARILY_UNAVAILABLE | 응답하지 못함 | F-RNT-32 E1 |

```http
GET /internal/rental/daily-rentals?usage=FIRST_END&date=2026-12-18&size=1 HTTP/1.1
X-Internal-Service: mileage
X-Internal-Token: <token>
X-Tenant-ID: 001
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632913
```

```json
{
  "data": {
    "tenantId": "001",
    "totalCount": 1238,
    "isReconClosed": false,
    "reconClosedDate": null,
    "items": [
      {
        "rentalId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
        "userId": "0193d4e7-1da0-7fa4-a501-f4c7b1632040",
        "startedAt": "2026-12-18T14:00:12+09:00",
        "rentStationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632101",
        "dueAt": "2026-12-18T15:00:12+09:00",
        "endedAt": "2026-12-18T14:40:00+09:00",
        "returnStationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632102",
        "endReason": "RETURNED",
        "isLateReturn": false,
        "isNoCharge": false,
        "isCorrection": false
      }
    ]
  },
  "page": {"nextCursor": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001", "size": 1}
}
```

<a id="api-rnt-42" name="api-rnt-42"></a>

### 3.15 API-RNT-42 미이용 정정 목록

- GET `/internal/rental/daily-rentals/unused-fixes` · F-RNT-32 날짜별 대여 집계 조회(미이용 정정 대조) · D-RNT-117·144
- 호출: statistics(Statistics F-STT-04 일 1회 실제 기록 대조 · 보정). 무응답: 다음 날 다시 물음.
- 그 날 이미 종료한 대여를 요금 없이 종료로 정정한 건(F-RNT-07 A2-2)을 대여 번호별 한 번만 줍니다. 처음부터 요금 없이 종료한 건은 넣지 않습니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| query | date | string | Y | 정정일(KST) | `YYYY-MM-DD` |
| query | cursor | string | N | 이어 받을 위치 | |
| query | size | integer | N | 페이지 크기 | 1~1,000, 기본 1,000(안) |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.tenantId | string | N | 지자체 번호 |
| 200 | data.totalCount | integer | N | 그 날의 건수. 없으면 0 |
| 200 | data.isReconClosed | boolean | N | 대조 마감 표시 |
| 200 | data.reconClosedDate | string | Y | 마감 날짜 |
| 200 | data.items[].rentalId | string | N | 대여 번호 |
| 200 | data.items[].originalStartDate | string | N | 원래 대여 시작일(KST) |
| 200 | page | object | N | `nextCursor`, `size` |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | RNT_INVALID_REQUEST | 날짜 형식 오류 | 입력 검증 |
| 503 | RNT_TEMPORARILY_UNAVAILABLE | 응답하지 못함 | F-RNT-32 E1 |

```http
GET /internal/rental/daily-rentals/unused-fixes?date=2026-12-18 HTTP/1.1
X-Internal-Service: statistics
X-Internal-Token: <token>
X-Tenant-ID: 001
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632914
```

```json
{"data":{"tenantId":"001","totalCount":1,"isReconClosed":false,"reconClosedDate":null,"items":[{"rentalId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001","originalStartDate":"2026-12-16"}]},"page":{"nextCursor":null,"size":1000}}
```

<a id="api-rnt-43" name="api-rnt-43"></a>

### 3.16 API-RNT-43 정리 전 남은 대여 수 조회

- GET `/internal/rental/remaining-rentals` · F-RNT-29 정리 전 남은 대여 수 조회 · D-RNT-57
- 호출: tenant(Tenant F-TNT-12 정리 확인, 하루 1회). 무응답: tenant가 정리 완료로 넘기지 않고 다음 확인 때 다시 물음.
- 사본의 현재 적용 번호가 받은 번호보다 작으면 반영 여부를 거짓으로 하고 수를 세지 않습니다. 답한 뒤 따로 지자체 상태 대조(F-RNT-26 4단계)를 돌립니다. 이 호출 안에서 tenant를 다시 부르지 않습니다.
- 남은 대여: 해제 대기 대여 요청, 이용 중·연체 대여, 처리 전 이용자 신고가 있는 대여 요청·대여, 요금이 미확정이거나 다시 보낼 차수가 남은 대여(0원 포함, 대여별 한 번), 도난 전환 뒤 반납 확인 실패 신고 기간(7일)이 남은 대여.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| query | endAppliedNo | integer | Y | 실제 종료 확정 번호(운영 종료를 적용 확정한 상태 변경 번호) | 1 이상 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.tenantId | string | N | 지자체 번호 |
| 200 | data.appliedNo | integer | Y | 사본의 현재 적용 번호. 사본이 없으면 null |
| 200 | data.isEndReflected | boolean | N | 받은 번호의 종료 적용 확정을 반영했는지. 예정만 저장한 것은 거짓 |
| 200 | data.remainingCount | integer | Y | 정리 전 남은 대여 수. 반영 전이면 null |
| 200 | data.countedAt | string | N | 센 시각 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | RNT_INVALID_REQUEST | 번호 형식 오류 | 입력 검증 |

```http
GET /internal/rental/remaining-rentals?endAppliedNo=42 HTTP/1.1
X-Internal-Service: tenant
X-Internal-Token: <token>
X-Tenant-ID: 001
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632915
```

```json
{"data":{"tenantId":"001","appliedNo":42,"isEndReflected":true,"remainingCount":3,"countedAt":"2026-12-19T04:00:00+09:00"}}
```

<a id="api-rnt-44" name="api-rnt-44"></a>

### 3.17 API-RNT-44 이관 대여 저장

- POST `/internal/rental/migrated-rentals` · F-RNT-35 이관된 과거 대여 저장(과거 대여 저장) · D-RNT-129·130·147·157·158·166·198
- 호출: 같은 지역 integration(Integration F-ITG-10 이용권·마일리지 승계와 대여 이력 저장, F-ITG-15 미처리 작업 점검과 자동 복구). 지자체 서비스 개시 뒤 회원 단위로 옵니다. 기존 모두타 계정에 연결된 회원 것은 개시 뒤 바로, 새 계정의 회원 것은 첫 로그인을 마친 뒤라서 개시 뒤 3년(보관 기한)에 걸쳐 흩어져 옵니다. 보관 기한 전에 첫 로그인을 마친 회원과 처음부터 정상 계정에 연결된 회원 것은 기한 뒤 30일(안) 안에도 올 수 있습니다(Integration D-ITG-50·51·58). 무응답: integration이 같은 반영 요청 번호로 다시 보냄. 철거 전까지 결과를 확인하지 못한 건은 다시 보내지 않고 API-RNT-45로만 대조합니다(D-RNT-149).
- 판정 순서: ① 호출 권한·지자체·필수값 ② 반영 요청 번호와 원본(지자체 + 기존 기관 식별값 + 기존 대여 번호) 대조. 내용 충돌은 E1 ③ 같은 내용으로 이미 확정된 건은 탈퇴 뒤에도 처음 결과를 돌려주고 EV-RNT-12를 다시 보내지 않음 ④ 확정 결과가 없는 건만 탈퇴 확정 여부를 봄. 탈퇴가 확정됐으면 저장하지 않고 반영 요청 번호와 거절 사유만 남김 ⑤ 자전거와 대여소가 사본에 없으면 보류로 답함(E3) ⑥ 이력 번호를 발급해 저장하고 EV-RNT-12를 보냄.
- 자전거 이용 상태, 이용자 선점 자리, 대여소별 재고를 바꾸지 않고 EV-RNT-01·02·03을 보내지 않습니다.
- 어떤 대여를 옮기는지는 F-RNT-35의 이전 범위를 따릅니다. 거르는 일은 이전 단계에서 하고, 이 API는 `endedAt`과 `legacyFee`로 범위를 확인하지 않습니다(D-RNT-198).

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| body | reflectRequestId | string | Y | 반영 요청 번호(integration 발급) | 40자 이하. 멱등 키 |
| body | userId | string | Y | 회원 번호 | UUIDv7 |
| body | tenantId | string | Y | 지자체 번호 | 이 지역 rental의 지자체 |
| body | legacyOrgId | string | Y | 기존 기관 식별값 | `^[A-Z0-9_]{1,40}$` |
| body | legacyRentalId | string | Y | 기존 대여 번호 | 80자 이하(D-RNT-166) |
| body | bikeNo | string | Y | 자전거 식별번호(모두타 번호) | 자전거 사본에 있음 |
| body | rentStationId | string | Y | 출발 대여소(모두타 번호) | 대여소 사본에 있음 |
| body | returnStationId | string | Y | 반납 대여소 | 대여소 사본에 있음 |
| body | startedAt | string | Y | 대여 시각 | ISO 8601 |
| body | endedAt | string | Y | 반납 시각 | `startedAt` 이상 |
| body | endReason | string | Y | 종료 사유. integration이 기존 서비스의 값을 모두타 코드로 바꿔 보냄 | 1.2의 다섯 값 |
| body | legacyFee | integer | N | 기존 서비스의 요금. 보여 주기만 함 | 0 이상 |
| body | legacyFeeUnit | string | N | 기존 요금 단위 | `KRW`만 받음(D-RNT-166). `legacyFee`와 함께 있거나 함께 없음 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.reflectRequestId | string | N | 반영 요청 번호 |
| 200 | data.outcome | string | N | `SAVED` 저장함, `LINKED` 원본이 같아 처음 건에 연결하고 처음 결과를 돌려줌(D-RNT-157), `REJECTED` 최종 거절, `HELD` 보류(E3. 결과를 저장하지 않음) |
| 200 | data.rejectReason | string | Y | `REJECTED`일 때 `WITHDRAWN` 탈퇴 확정(D-RNT-158) |
| 200 | data.heldFields | string[] | Y | `HELD`일 때 사본에 없는 항목. `BIKE`, `RENT_STATION`, `RETURN_STATION` |
| 200 | data.historyId | string | Y | 이력 번호(`{지자체 번호}-{UUIDv7}`). `SAVED`·`LINKED`일 때 |
| 200 | data.saved | object | Y | 저장한 값. 요청의 `userId`부터 `legacyFeeUnit`까지와 `savedAt`(처음 저장한 시각). `SAVED`·`LINKED`일 때. 탈퇴 확정으로 저장된 회원 번호를 지운 뒤에 같은 요청이 다시 와도 `userId`는 요청의 값으로 돌려줌 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | RNT_INVALID_REQUEST | 필수값 없음, 형식 오류, 기존 대여 번호 80자 초과, 요금 단위가 `KRW`가 아님 | F-RNT-35 1단계 |
| 403 | RNT_TENANT_MISMATCH | 지자체가 이 지역 rental의 지자체가 아님 | F-RNT-35 E2 |
| 409 | RNT_REQUEST_CONFLICT | 같은 반영 요청 번호이거나 같은 원본인데 내용이 다름 | F-RNT-35 E1 |

사본에 없는 자전거·대여소(E3)는 오류가 아니라 200의 `outcome = HELD`입니다. integration이 번호 대응을 확인한 뒤 같은 반영 요청 번호로 다시 보내면 그때 다시 판정합니다.

```http
POST /internal/rental/migrated-rentals HTTP/1.1
X-Internal-Service: integration
X-Internal-Token: <token>
X-Tenant-ID: 001
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632916
Idempotency-Key: 0193d4e7-1da0-7fa4-a501-f4c7b1632601
Content-Type: application/json

{"reflectRequestId":"0193d4e7-1da0-7fa4-a501-f4c7b1632601","userId":"0193d4e7-1da0-7fa4-a501-f4c7b1632040","tenantId":"001","legacyOrgId":"SEOUL_BIKE","legacyRentalId":"R-2025-000871","bikeNo":"001-000123","rentStationId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632101","returnStationId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632102","startedAt":"2025-11-02T09:00:00+09:00","endedAt":"2025-11-02T09:40:00+09:00","endReason":"RETURNED","legacyFee":1000,"legacyFeeUnit":"KRW"}
```

```json
{
  "data": {
    "reflectRequestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632601",
    "outcome": "SAVED",
    "rejectReason": null,
    "heldFields": null,
    "historyId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632610",
    "saved": {
      "userId": "0193d4e7-1da0-7fa4-a501-f4c7b1632040",
      "tenantId": "001",
      "legacyOrgId": "SEOUL_BIKE",
      "legacyRentalId": "R-2025-000871",
      "bikeNo": "001-000123",
      "rentStationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632101",
      "returnStationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632102",
      "startedAt": "2025-11-02T09:00:00+09:00",
      "endedAt": "2025-11-02T09:40:00+09:00",
      "endReason": "RETURNED",
      "legacyFee": 1000,
      "legacyFeeUnit": "KRW",
      "savedAt": "2026-12-19T02:00:00+09:00"
    }
  }
}
```

<a id="api-rnt-45" name="api-rnt-45"></a>

### 3.18 API-RNT-45 이관 대여 저장 결과 조회

- POST `/internal/rental/migrated-rentals/result-queries` · F-RNT-35 이관된 과거 대여 저장(저장 결과 조회) · D-RNT-149·157·158·168
- 호출: 같은 지역 integration(Integration F-ITG-11 종료 확정본과 회원별 승계 결과 대조, F-ITG-15 미처리 작업 점검과 자동 복구). 무응답: integration이 다시 물음. 철거 전에 확인하지 못한 건은 integration이 미확정으로 인계합니다.
- 호출: 중앙 tenant(Tenant F-TNT-12 정리 확인). 철거 전 확인에서 integration이 미확정으로 넘긴 반영 요청 번호를 직접 다시 물어 마지막 결과를 증빙으로 남깁니다(`X-Internal-Service: tenant`, `X-Tenant-ID`는 이 지역의 지자체 번호). 응답은 integration에 주는 것과 같고, 미확정 건을 넘겨받는 인수 API는 따로 없습니다(D-RNT-168). 지역 rental은 철거 전에만 답하므로 tenant는 철거 전에 부릅니다. 저장된 이관 대여는 [EV-RNT-12](#ev-rnt-12)와 철거 전 상세 보존(F-RNT-34 중앙 이용 내역 반영(중앙))으로 중앙 rental에 남습니다.
- 조회 전용이라 아무것도 저장하지 않습니다. 번호 목록을 본문으로 받으려고 POST를 씁니다. 회원 자료는 받지 않습니다.
- 원본이 같아 처음 건에 연결한 다른 반영 요청 번호로 물어도 같은 이력 번호와 값을 줍니다. 탈퇴 확정으로 거절한 건은 `NONE`이 아니라 `REJECTED`로 답합니다. 기록이 하나도 없을 때만 `NONE`입니다. 보류(E3)로 답했던 건은 결과를 저장하지 않았으므로 `NONE`입니다. 첫 로그인 대기로 integration이 아직 보내지 않은 건도 기록이 없어 `NONE`이고, 보낸 건과 보내지 않은 건의 구분은 integration이 자기 기록으로 합니다(Integration D-ITG-50). 지자체 운영 종료로 integration이 ‘미전송 종료’로 닫고 파기한 건은 저장 요청 자체가 오지 않으며, 미확정 인계와 tenant의 철거 전 재조회 대상이 아니라 이 API로 묻지 않습니다(D-RNT-149·168).

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| body | tenantId | string | Y | 지자체 번호 | 이 지역 rental의 지자체 |
| body | reflectRequestIds | string[] | Y | 반영 요청 번호 목록 | 1~100개(안). 넘으면 호출자가 나눠 요청 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.items[].reflectRequestId | string | N | 반영 요청 번호 |
| 200 | data.items[].outcome | string | N | `SAVED`, `LINKED`, `REJECTED`, `NONE` 없음 |
| 200 | data.items[].rejectReason | string | Y | `WITHDRAWN` |
| 200 | data.items[].historyId | string | Y | 이력 번호 |
| 200 | data.items[].firstReflectRequestId | string | Y | `LINKED`일 때 처음 저장한 건의 반영 요청 번호 |
| 200 | data.items[].saved | object | Y | 저장한 값(API-RNT-44의 `saved`). 탈퇴 확정으로 연결을 끊은 뒤에는 `userId`가 null |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | RNT_INVALID_REQUEST | 형식 오류 | 입력 검증 |
| 400 | RNT_TOO_MANY_ITEMS | 번호가 100개(안)를 넘음 | F-RNT-35 저장 결과 조회 |
| 403 | RNT_TENANT_MISMATCH | 지자체가 이 지역 rental의 지자체가 아님 | F-RNT-35 E2 |

```http
POST /internal/rental/migrated-rentals/result-queries HTTP/1.1
X-Internal-Service: integration
X-Internal-Token: <token>
X-Tenant-ID: 001
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632917
Content-Type: application/json

{"tenantId":"001","reflectRequestIds":["0193d4e7-1da0-7fa4-a501-f4c7b1632601","0193d4e7-1da0-7fa4-a501-f4c7b1632602"]}
```

```json
{
  "data": {
    "items": [
      {
        "reflectRequestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632601",
        "outcome": "SAVED",
        "rejectReason": null,
        "historyId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632610",
        "firstReflectRequestId": null,
        "saved": {
          "userId": "0193d4e7-1da0-7fa4-a501-f4c7b1632040",
          "tenantId": "001",
          "legacyOrgId": "SEOUL_BIKE",
          "legacyRentalId": "R-2025-000871",
          "bikeNo": "001-000123",
          "rentStationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632101",
          "returnStationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632102",
          "startedAt": "2025-11-02T09:00:00+09:00",
          "endedAt": "2025-11-02T09:40:00+09:00",
          "endReason": "RETURNED",
          "legacyFee": 1000,
          "legacyFeeUnit": "KRW",
          "savedAt": "2026-12-19T02:00:00+09:00"
        }
      },
      {
        "reflectRequestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632602",
        "outcome": "NONE",
        "rejectReason": null,
        "historyId": null,
        "firstReflectRequestId": null,
        "saved": null
      }
    ]
  }
}
```

<a id="api-rnt-46" name="api-rnt-46"></a>

### 3.19 API-RNT-46 복구용 이벤트 재전송 요청

- POST `/internal/rental/recovery-resends` · F-RNT-33 이용자 선점 자리와 반영 대기 요금 제공(중앙)(쓰임 8의 원래 지역 쪽) · F-RNT-01 E1, D-RNT-132·134·152·211
- 호출: 중앙 rental(API-RNT-50의 접수 응답 뒤 별도 작업). 무응답(F-RNT-33 E7): 중앙이 막기를 그대로 두고, 막힌 이용자가 다음에 시도할 때 다시 확인합니다. 별도 주기 작업은 없습니다.
- 원래 지역 rental이 F-RNT-01 E1과 같은 조건으로 다시 확인합니다. 종료·실패가 확정됐거나 신고로 비운 해제 대기 대여 요청의 자리만 EV-RNT-11을, 요금 반영 대기에는 최종 거절을 제외한 가장 큰 확정 차수로 EV-RNT-02를 다시 보냅니다. 종료된 대여면 최초 해제에 담았던 요금, 확정 차수, `slotSeq` 그대로 보내고, 실패했거나 신고로 비운 대여 요청이면 자리 차수를 1 올려 보냅니다(D-RNT-211). 미확정 요금은 보내지 않습니다. 직접 시도와 중앙 경유를 합쳐 같은 대여에 1분에 한 번(안)만 보냅니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| body | userId | string | Y | 회원 번호 | 그 대여 요청·대여의 이용자 |
| body | blockReason | string | Y | 막힌 사유. `SLOT` 자리, `FEE_PENDING` 반영 대기 요금 | 값 목록 |
| body | rentRequestId | string | Y | 대여 요청 번호(= 대여 번호) | 앞 3자리가 이 지역 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.result | string | N | `RESENT` 다시 보냄, `NOT_ELIGIBLE` 조건에 맞지 않아 보내지 않음(아직 진행 중, 미확정 요금, 끝난 지 1분(안) 이내(신고로 비운 해제 대기 대여 요청에는 적용하지 않음), 후보 차수 없음), `THROTTLED` 1분(안) 안에 이미 보냄 |
| 200 | data.resentEvent | string | Y | 다시 보낸 이벤트. `EV-RNT-11`, `EV-RNT-02`. 보내지 않았으면 null |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | RNT_INVALID_REQUEST | 형식 오류 | 입력 검증 |
| 404 | RNT_RENT_REQUEST_NOT_FOUND | 이 지역에 없는 번호이거나 이용자가 다름(탈퇴 확정으로 회원 번호를 지운 것 포함) | F-RNT-33 E7(일치하지 않음) |

```http
POST /internal/rental/recovery-resends HTTP/1.1
X-Internal-Service: rental
X-Internal-Token: <token>
X-Tenant-ID: 001
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632918
Content-Type: application/json

{"userId":"0193d4e7-1da0-7fa4-a501-f4c7b1632040","blockReason":"SLOT","rentRequestId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001"}
```

```json
{"data":{"result":"RESENT","resentEvent":"EV-RNT-11"}}
```

<a id="api-rnt-47" name="api-rnt-47"></a>

### 중앙 rental · 지역 rental, account, tenant가 부르는 API

### 3.20 API-RNT-47 대여 가능 조회

- GET `/internal/rental-history/slots/{userId}` · F-RNT-33 이용자 선점 자리와 반영 대기 요금 제공(중앙)(쓰임 1) · R-RNT-01 1·2번, D-RNT-131·134
- 호출: 지역 rental(F-RNT-01 자전거 대여 2단계). 무응답: 지역 rental이 사전 조회를 거절합니다(`RNT_DEPENDENCY_UNAVAILABLE`, '잠시 후 다시').
- 아무것도 바꾸지 않습니다. 자리가 없는 회원은 비어 있음으로 답합니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | userId | string | Y | 회원 번호 | UUIDv7 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.userId | string | N | 회원 번호 |
| 200 | data.slotStatus | string | N | `EMPTY` 비어 있음, `OCCUPIED` 대여 요청·대여, `WITHDRAW_LOCKED` 탈퇴 잠금 |
| 200 | data.occupant | object | Y | `OCCUPIED`일 때 자리를 차지한 `tenantId`, `rentRequestId` |
| 200 | data.pendingFee | object | Y | 반영 대기 요금이 있으면 그 `tenantId`, `rentalId`. 여러 건이면 막기를 가장 먼저 건 것(D-RNT-220). 없으면 null |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | RNT_INVALID_REQUEST | 회원 번호 형식 오류 | 입력 검증 |

```http
GET /internal/rental-history/slots/0193d4e7-1da0-7fa4-a501-f4c7b1632040 HTTP/1.1
X-Internal-Service: rental
X-Internal-Token: <token>
X-Tenant-ID: 001
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632919
```

```json
{"data":{"userId":"0193d4e7-1da0-7fa4-a501-f4c7b1632040","slotStatus":"EMPTY","occupant":null,"pendingFee":null}}
```

<a id="api-rnt-48" name="api-rnt-48"></a>

### 3.21 API-RNT-48 자리 잡기

- POST `/internal/rental-history/slots/{userId}/occupations` · F-RNT-33 이용자 선점 자리와 반영 대기 요금 제공(중앙)(쓰임 2) · R-RNT-02, D-RNT-124
- 호출: 지역 rental(F-RNT-01 자전거 대여 6단계, 첫 승인). 제한 시간 1초(안). 무응답: 지역 rental이 실패를 확정하고 두 해제(EV-RNT-11, EV-RNT-08)를 보냅니다. 그 뒤 늦게 처리돼 자리가 잡혔어도 EV-RNT-11이 비웁니다.
- 자리가 비어 있고 반영 대기 요금이 없으면 그 대여 요청으로 채웁니다. 같은 번호로 다시 오면 처음 결과를 돌려줍니다.
- 거절 사유가 겹치면 `ALREADY_RELEASED`, `SLOT_OCCUPIED`나 `WITHDRAW_LOCKED`, `FEE_PENDING` 순으로 하나만 답합니다(D-RNT-220).

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | userId | string | Y | 회원 번호 | UUIDv7 |
| body | tenantId | string | Y | 지자체 번호 | `X-Tenant-ID`와 같음. 다르면 403 `RNT_TENANT_MISMATCH`(1.2) |
| body | rentRequestId | string | Y | 대여 요청 번호 | 앞 3자리가 `tenantId`. 멱등 키 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.result | string | N | `TAKEN` 자리를 잡음, `REJECTED` 거절(지역 rental이 `slot_result`에 그대로 기록) |
| 200 | data.rejectCode | string | Y | 거절 사유(아래) |
| 200 | data.occupant | object | Y | 다른 대여 요청·대여가 차지했으면 그 `tenantId`, `rentRequestId` |
| 200 | data.pendingFee | object | Y | 반영 대기 요금에 걸렸으면 그 `tenantId`, `rentalId`. 여러 건이면 막기를 가장 먼저 건 것(D-RNT-220) |
| 200 | data.occupiedAt | string | Y | 자리에 들어온 시각. 거절이면 null |

| `rejectCode` | 발생 조건 | 예외 흐름 |
|---|---|---|
| SLOT_OCCUPIED | 자리에 다른 대여 요청·대여가 있음 | F-RNT-33 E1 |
| WITHDRAW_LOCKED | 탈퇴 잠금 | F-RNT-33 E1 |
| FEE_PENDING | 반영 대기 요금이 있음 | F-RNT-33 E1 |
| ALREADY_RELEASED | 이미 해제한 대여 요청 번호(자리 해제가 먼저 도착) | F-RNT-33 E2 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | RNT_INVALID_REQUEST | 형식 오류, 번호 앞자리와 지자체가 다름 | 입력 검증 |

```http
POST /internal/rental-history/slots/0193d4e7-1da0-7fa4-a501-f4c7b1632040/occupations HTTP/1.1
X-Internal-Service: rental
X-Internal-Token: <token>
X-Tenant-ID: 001
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632920
Idempotency-Key: 001-0193d4e7-1da0-7fa4-a501-f4c7b1632001
Content-Type: application/json

{"tenantId":"001","rentRequestId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001"}
```

```json
{"data":{"result":"TAKEN","rejectCode":null,"occupant":null,"pendingFee":null,"occupiedAt":"2026-12-19T14:00:10+09:00"}}
```

<a id="api-rnt-49" name="api-rnt-49"></a>

### 3.22 API-RNT-49 자리 다시 잡기

- POST `/internal/rental-history/slots/{userId}/reoccupations` · F-RNT-33 이용자 선점 자리와 반영 대기 요금 제공(중앙)(쓰임 3) · R-RNT-04, D-RNT-126·152·191·199·211
- 호출: 지역 rental(F-RNT-05 3단계의 신고 뒤 늦은 열림 증거, 실패 뒤 늦은 열림 증거(실패 뒤 자전거의 상태와 대여소가 그대로일 때만), F-RNT-08의 대여 확정). 부르기 전에 대여 요청의 자리 차수를 1 올려 저장하고 그 값을 `slotSeq`로 보냅니다. 무응답: 지역 rental이 대여 확정을 미루고, 자리 차수를 다시 1 올린 EV-RNT-11로 자리를 바로 비웁니다. 중앙이 자리를 잡고 응답만 유실될 수 있기 때문입니다. 증거가 다시 오면 새 자리 차수로 다시 부릅니다. 앱이 전달한 증거면 API-RNT-04가 `DEFERRED`로 답하고(D-RNT-194), 관리자의 대여 확정이면 API-RNT-21이 503으로 답합니다. 같은 `slotSeq`로는 다시 부르지 않습니다(D-RNT-191·211).
- 신고나 실패로 비운 번호여도 자리가 비어 있으면 채웁니다. 반영 대기 요금은 보지 않습니다. 자리에 `slotSeq`를 기록해, 그보다 앞 차수의 해제(늦게 도착한 EV-RNT-11)가 자리를 비우지 않게 합니다. 그 번호가 이미 자리에 있으면 더 큰 차수로 바꿉니다. 그 차수나 뒤 차수의 해제를 이미 받은 번호면 자리가 비어 있어도 거절합니다. 같은 이용자의 자리 잡기, 다시 잡기, 해제는 차례로 처리합니다(F-RNT-33 E10).
- 거절 사유가 겹치면 `ALREADY_RELEASED`를 먼저 답합니다(D-RNT-220).

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | userId | string | Y | 회원 번호 | UUIDv7 |
| body | tenantId | string | Y | 지자체 번호 | `X-Tenant-ID`와 같음. 다르면 403 `RNT_TENANT_MISMATCH`(1.2) |
| body | rentRequestId | string | Y | 대여 요청 번호 | 앞 3자리가 `tenantId`. `slotSeq`와 함께 멱등 키 |
| body | slotSeq | integer | Y | 자리 차수. 한 대여 요청이 자리를 다시 잡거나 해제한 순서 | 1 이상 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.result | string | N | `TAKEN` 다시 잡음(이미 그 번호가 자리에 있어도 같음), `REJECTED` |
| 200 | data.rejectCode | string | Y | `SLOT_OCCUPIED`, `WITHDRAW_LOCKED`, `ALREADY_RELEASED` |
| 200 | data.occupant | object | Y | 자리를 차지한 다른 `tenantId`, `rentRequestId` |

| `rejectCode` | 발생 조건 | 예외 흐름 |
|---|---|---|
| SLOT_OCCUPIED | 자리에 다른 대여 요청·대여가 있음. 지역 rental은 대여를 확정하지 않고 이상 건으로만 남김. 관리자의 대여 확정이면 이상 건 없이 거절함(F-RNT-08 E2). 어느 쪽이든 EV-RNT-11을 보냄 | F-RNT-33 E3 |
| WITHDRAW_LOCKED | 탈퇴 잠금 중. 지역 rental은 `SLOT_OCCUPIED`와 같이 처리 | F-RNT-33 E3 |
| ALREADY_RELEASED | 그 `slotSeq`나 뒤 차수의 해제를 이미 받은 번호. 지역 rental은 대여 요청을 다시 읽어 확정됐으면 그 결과를 쓰고, 그사이 바뀌었으면 F-RNT-16 E10(관리자의 대여 확정이면 F-RNT-08 E5)을 따름. 그대로면 무응답과 같이 EV-RNT-11을 보내고 확정을 미룸(F-RNT-16 E6, 관리자의 대여 확정이면 F-RNT-08 E4) | F-RNT-33 E8 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | RNT_INVALID_REQUEST | 형식 오류, 번호 앞자리와 지자체가 다름 | 입력 검증 |

```http
POST /internal/rental-history/slots/0193d4e7-1da0-7fa4-a501-f4c7b1632040/reoccupations HTTP/1.1
X-Internal-Service: rental
X-Internal-Token: <token>
X-Tenant-ID: 001
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632921
Idempotency-Key: 001-0193d4e7-1da0-7fa4-a501-f4c7b1632001:2
Content-Type: application/json

{"tenantId":"001","rentRequestId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001","slotSeq":2}
```

```json
{"data":{"result":"TAKEN","rejectCode":null,"occupant":null}}
```

<a id="api-rnt-50" name="api-rnt-50"></a>

### 3.23 API-RNT-50 다른 지역 건 복구 요청

- POST `/internal/rental-history/recovery-requests` · F-RNT-33 이용자 선점 자리와 반영 대기 요금 제공(중앙)(쓰임 8) · F-RNT-01 E1, D-RNT-132·134·152
- 호출: 지역 rental(사전 조회가 다른 지자체의 자리나 반영 대기 요금에 막혔을 때). 무응답: 기존 거절을 유지합니다.
- 접수만 하고 바로 답합니다. 응답을 마친 뒤 별도 작업에서, 요청이 지금 막고 있는 건과 일치할 때만 원래 지역 rental에 재전송을 요청합니다(API-RNT-46). 일치하지 않으면 요청하지 않습니다(E7). 이 요청만으로 자리나 요금 막기를 풀지 않습니다. 지역 rental은 한 호출 안에서 다른 지역을 직접 부르지 않습니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| body | userId | string | Y | 회원 번호 | UUIDv7 |
| body | blockReason | string | Y | 막힌 사유. `SLOT`, `FEE_PENDING` | 값 목록 |
| body | originTenantId | string | Y | 원래 지자체 | 3자리 |
| body | rentRequestId | string | Y | 대여 요청 번호 또는 대여 번호 | 앞 3자리가 `originTenantId` |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 202 | data.accepted | boolean | N | 접수 여부. 항상 참 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | RNT_INVALID_REQUEST | 형식 오류, 번호 앞자리와 원래 지자체가 다름 | 입력 검증 |

```http
POST /internal/rental-history/recovery-requests HTTP/1.1
X-Internal-Service: rental
X-Internal-Token: <token>
X-Tenant-ID: 002
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632922
Content-Type: application/json

{"userId":"0193d4e7-1da0-7fa4-a501-f4c7b1632040","blockReason":"SLOT","originTenantId":"001","rentRequestId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001"}
```

```json
{"data":{"accepted":true}}
```

<a id="api-rnt-51" name="api-rnt-51"></a>

### 3.24 API-RNT-51 탈퇴 잠금

- POST `/internal/rental-history/withdrawal-locks` · F-RNT-27 탈퇴 잠금(잠금) · D-RNT-35·72·204·205
- 호출: account([API-ACC-26](../account/Account_API명세서.md#api-acc-26), Account F-ACC-09 시민 회원 탈퇴). 무응답: account가 탈퇴 처리를 미루고 같은 탈퇴 요청 번호로 다시 요청합니다.
- 이용자 선점 자리가 비어 있고 반영 대기 요금이 없으면 탈퇴 잠금을 걸고 탈퇴 요청 번호와 접수 시각을 기록합니다. 나중에 접수한 새 탈퇴 요청이 오면 앞 잠금을 해제로 닫고 새 요청의 잠금으로 바꿉니다(D-RNT-205). 같은 요청 번호로 다시 오면 기존 결과를 돌려줍니다. 이때 `lockedAt`은 처음 잠근 시각입니다.
- 해제(EV-ACC-03)와 탈퇴 완료(EV-ACC-04)는 이벤트로 받습니다(5장).
- account는 `REJECTED`를 `isFinal` 값과 관계없이 그 탈퇴 요청의 최종 거절로 처리합니다. `rejectCode`를 탈퇴 거절 사유 범주로 옮기고 탈퇴를 원복합니다(Account API 명세서 3.16).

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| body | userId | string | Y | 회원 번호 | UUIDv7 |
| body | withdrawalRequestId | string | Y | 탈퇴 요청 번호 | 40자 이하. 멱등 키 |
| body | requestedAt | string | Y | 접수 시각 | ISO 8601 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.result | string | N | `LOCKED` 잠금, `REJECTED` 거절 |
| 200 | data.rejectCode | string | Y | 거절 사유(아래) |
| 200 | data.isFinal | boolean | N | `ALREADY_RELEASED`만 참. 나머지는 같은 번호로 다시 오면 다시 판정하지만, account는 어느 값이든 그 탈퇴 요청을 거절로 끝냄 |
| 200 | data.lockedAt | string | Y | 잠근 시각 |

| `rejectCode` | 발생 조건 | 예외 흐름 |
|---|---|---|
| RENTAL_IN_PROGRESS | 진행 중 대여 요청이나 대여가 있음. 중앙 rental은 둘을 구분하지 못하므로 하나로 답함(D-RNT-204) | F-RNT-27 E1 |
| FEE_PENDING | 반영 대기 요금이 있음 | F-RNT-27 E1 |
| ALREADY_RELEASED | 이미 끝난 탈퇴 요청의 늦은 잠금. 해제된 요청 번호이거나, 나중에 접수한 다른 탈퇴 요청이 이미 기록된 요청(D-RNT-205). 다른 탈퇴 요청의 잠금에는 영향 없음 | F-RNT-27 E2 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | RNT_INVALID_REQUEST | 형식 오류 | 입력 검증 |

```http
POST /internal/rental-history/withdrawal-locks HTTP/1.1
X-Internal-Service: account
X-Internal-Token: <token>
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632923
Idempotency-Key: 0193d4e7-1da0-7fa4-a501-f4c7b1632040:0193d4e7-1da0-7fa4-a501-f4c7b1632701
Content-Type: application/json

{"userId":"0193d4e7-1da0-7fa4-a501-f4c7b1632040","withdrawalRequestId":"0193d4e7-1da0-7fa4-a501-f4c7b1632701","requestedAt":"2026-12-19T18:00:00+09:00"}
```

```json
{"data":{"result":"REJECTED","rejectCode":"RENTAL_IN_PROGRESS","isFinal":false,"lockedAt":null}}
```

<a id="api-rnt-52" name="api-rnt-52"></a>

### 3.25 API-RNT-52 철거 전 상세 보존

- POST `/internal/rental-history/handovers/{prevTenantId}/rides` · F-RNT-34 중앙 이용 내역 반영(중앙)(철거 전 상세 보존 1~4단계) · D-RNT-59·138·153·200·202
- 호출: 지역 rental의 운영 작업(정리 완료 뒤 담당자가 실행. 스케줄이 아님). 무응답: 같은 묶음을 다시 보냅니다(횟수와 간격은 1.2). 중앙은 같은 번호의 재전송을 합치고 최신 차수를 유지합니다. 1.2의 '처음 결과를 돌려줌'과 409 `RNT_REQUEST_CONFLICT`는 적용하지 않습니다. 다시 온 건도 그때의 탈퇴 상태로 회원 연결을 다시 판정하고, `userId`가 빠지는 등 내용이 달라져도 거절하지 않습니다.
- 기존 지자체 번호와 대여 번호 또는 이력 번호를 기준으로 중앙에 빠진 목록과 상세를 받습니다. 보존으로 대여 종료·청구·적립 이벤트를 다시 보내지 않습니다. 원본의 보존 만료 시각을 그대로 받아 기한을 늘리지 않습니다.
- 운영 종료와 정리 완료는 지역 rental이 부르기 전에 자기 지자체 상태 사본으로 확인합니다. 중앙은 지자체 상태를 갖고 있지 않아 확인하지 않습니다(D-RNT-200).
- `userId`가 있으면 중앙의 빈 회원 번호를 채웁니다. `userId`가 없거나 중앙에서 탈퇴가 확정된 회원이면 회원 연결 없이 저장하고 `unlinked_at`을 채웁니다. 중앙에 회원 번호가 남아 있어도 비웁니다. 이미 `unlinked_at`이 있는 건은 `userId`가 와도 다시 연결하지 않습니다. 탈퇴 확정(EV-ACC-04)과 겹쳐도 같도록 회원마다 차례로 처리합니다([Rent ERD](Rent_ERD.md) 3.40). 그래서 탈퇴가 확정된 회원의 개인 내역을 다시 만들지 않습니다(F-RNT-27 탈퇴 확정 반영 3단계, D-RNT-202).
- 이용 내역이 0건이면 부르지 않고 바로 API-RNT-53을 부릅니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | prevTenantId | string | Y | 이전 지자체 번호 | `X-Tenant-ID`와 같음. 다르면 403 `RNT_TENANT_MISMATCH`(1.2) |
| body | endAppliedNo | integer | Y | 종료 적용 번호. 지역 사본의 현재 적용 번호(`tenant_snapshot.applied_no`) | 그 지자체에 이미 기록한 검증이 있으면 그 종료 적용 번호와 같음 |
| body | rides | object[] | Y | 보존할 건 | 1~500건(안) |
| body | rides[].rideId | string | Y | 대여 번호 또는 이력 번호 | 앞 3자리가 `prevTenantId`. 한 요청에 같은 번호가 두 번 없음 |
| body | rides[].userId | string | N | 회원 번호. 탈퇴 확정으로 끊었으면 없음. 없으면 회원 연결 없이 저장 | |
| body | rides[].bikeNo | string | Y | 자전거 식별번호 | |
| body | rides[].startedAt, endedAt | string | Y | 시작·종료 시각 | |
| body | rides[].dueAt | string | N | 반납 예정 시각. 이관 대여는 원본에 없어 보내지 않음(D-RNT-169) | `startedAt`보다 뒤. 없으면 이관 대여로 봄 |
| body | rides[].rentStationId | string | Y | 대여 대여소 | |
| body | rides[].returnStationId | string | N | 반납 대여소 | |
| body | rides[].rentStationName, returnStationName | string | N | 대여소 이름. 철거 뒤 station에 물을 수 없어 함께 보존(D-RNT-162). station 원본(`text`)의 이름을 자르지 않고 그대로 보냄(D-RNT-167) | 길이 제한 없음 |
| body | rides[].endReason | string | Y | 종료 사유 | 1.2의 값 |
| body | rides[].isLateReturn | boolean | 조건 | 늦은 반납 표시. 이관 대여는 원본에 없어 보내지 않음(D-RNT-214) | 이관 대여가 아니면(`dueAt`이 있으면) 필수. 이관 대여면 없어야 함 |
| body | rides[].feeRevision | integer | Y | 마지막 확정 차수. 이관 대여와 미확정은 0 | |
| body | rides[].feeAmount | integer | N | 최종 요금. 이관 대여는 기존 서비스의 요금 | 0 이상. `feeRevision`이 1 이상이면 필수 |
| body | rides[].legacyFeeUnit | string | N | 이관 대여의 기존 요금 단위(`KRW`). 지역이 저장한 값 그대로 | `feeAmount`가 있는 이관 대여에만 |
| body | rides[].fees | object[] | Y | 차수별 정정 이력(API-RNT-14의 `fees`). 이관 대여는 빈 배열 | |
| body | rides[].reports | object[] | Y | 이용자 신고·처리 결과(API-RNT-10의 `reports`). 없는 신고를 만들지 않음 | |
| body | rides[].retainUntil | string | Y | 원본의 보존 만료 시각 | ISO 8601 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.receivedCount | integer | N | 받은 건수 |
| 200 | data.createdCount | integer | N | 새로 만든 건수 |
| 200 | data.mergedCount | integer | N | 이미 있어 합친 건수(상세를 채우거나 더 큰 차수로 바꿈) |
| 200 | data.unlinkedIds | string[] | N | 회원 연결 없이 저장한 번호. 이미 연결을 끊었던 건도 포함 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | RNT_INVALID_REQUEST | 형식 오류, 건수 초과, 번호 앞자리가 이전 지자체 번호와 다름 | 입력 검증 |
| 409 | RNT_HANDOVER_NOT_READY | 그 지자체에 이미 기록한 검증과 종료 적용 번호가 다름 | F-RNT-34 철거 전 1단계 |
| 409 | RNT_HANDOVER_SWITCHED | 이미 조회를 전환함. 검증 뒤 변경이 있으면 전환을 되돌린 뒤 다시 반영 | F-RNT-34 철거 전 5단계 |

```http
POST /internal/rental-history/handovers/001/rides HTTP/1.1
X-Internal-Service: rental
X-Internal-Token: <token>
X-Tenant-ID: 001
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632924
Content-Type: application/json

{"endAppliedNo":42,"rides":[{"rideId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001","userId":"0193d4e7-1da0-7fa4-a501-f4c7b1632040","bikeNo":"001-000123","startedAt":"2026-12-19T14:00:12+09:00","dueAt":"2026-12-19T15:00:12+09:00","endedAt":"2026-12-19T15:20:40+09:00","rentStationId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632101","returnStationId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632102","rentStationName":"시청역 1번 출구","returnStationName":"광화문 광장","endReason":"RETURNED","isLateReturn":true,"feeRevision":1,"feeAmount":1000,"legacyFeeUnit":null,"fees":[{"revision":1,"amount":1000,"endReason":"RETURNED","endedAt":"2026-12-19T15:20:40+09:00","correctionCause":null,"confirmedAt":"2026-12-19T15:20:45+09:00","billingResult":"APPLIED"}],"reports":[],"retainUntil":"2031-12-19T15:20:40+09:00"}]}
```

```json
{"data":{"receivedCount":1,"createdCount":0,"mergedCount":1,"unlinkedIds":[]}}
```

<a id="api-rnt-53" name="api-rnt-53"></a>

### 3.26 API-RNT-53 인수 검증 기록

- POST `/internal/rental-history/handovers/{prevTenantId}/verifications` · F-RNT-34 중앙 이용 내역 반영(중앙)(철거 전 상세 보존 1·3·4단계) · D-RNT-153·200~203·208~210
- 호출: 지역 rental의 운영 작업. 제한 시간은 30초(안)입니다(D-RNT-209). 무응답: 같은 검증 차수와 `baseAt`으로 그 묶음을 다시 보냅니다. 5xx도 같습니다. 30초(안) 간격으로 2번(안)까지 다시 보냅니다(1.2). 시간을 넘겨도 중앙은 끝까지 처리하므로, 마지막 묶음이면 다시 보내 결과를 확인합니다. 간격을 두는 것은 앞 요청의 대조가 끝나기 전에 같은 대조를 또 시작하지 않기 위해서입니다. 그래도 겹치면 먼저 커밋한 것만 기록합니다. 다시 보내도 실패하거나 400을 받으면 운영 작업을 실패로 끝내 담당자에게 보이고, 담당자가 다시 실행합니다.
- 지역 rental이 원본의 건수와 번호·최종 차수 요약을 보내면 중앙이 보존본과 대조해 이전 지자체 번호·종료 적용 번호·검증 차수별로 기록합니다. 누락·불일치 번호를 돌려주면 지역이 그 건을 API-RNT-52로 다시 보냅니다. 원본에 없는 번호면 원본을 다시 읽어 확인합니다.
- **나눠 보내기**: 중앙은 묶음을 모아 두고(`handover_digest`) 마지막 묶음에서 대조합니다. 같은 묶음이 다시 와도 한 번만 넣고, `baseAt`이 다른 묶음은 섞지 않습니다. 모은 번호의 수가 `sourceCount`와 다르면 확정하지 않고 400으로 거절합니다. 운영 작업을 다시 실행하면 원본을 다시 읽어 처음 묶음부터 보냅니다(D-RNT-208).
- **검증 차수**: 운영 작업은 1차부터 보냅니다. 409 `RNT_REQUEST_CONFLICT`를 받으면 이미 확정한 차수이므로 하나 올려 처음 묶음부터 보냅니다. 담당자가 차수를 입력하지 않습니다. 200이어도 `isPassed`가 거짓이면 원본을 다시 읽어, 누락·불일치 건과 앞 검증에 보낸 원본과 차수가 달라진 건을 API-RNT-52로 다시 넘긴 뒤 차수를 하나 올려 처음 묶음부터 보냅니다. 한 번 실행할 때 한 번(안)만 하고, 그래도 거짓이면 실패로 끝냅니다(D-RNT-229). 두 번호 목록이 null이면 먼저 새 차수로 검증해 번호를 받습니다. 운영 작업은 확정한 차수와 통과 여부를 실행 결과로 보여 줍니다(D-RNT-210).
- **이미 확정한 차수**: 마지막 묶음인지와 상관없이 묶음을 저장하지 않고, 대조와 조회도 다시 실행하지 않습니다. `baseAt`과 `sourceCount`가 처음과 같으면 저장한 결과를 돌려줍니다. 누락·불일치 번호는 저장하지 않아 null입니다. 둘 중 하나라도 다르면 409로 거절합니다. `verifiedBy`는 비교하지 않습니다. 같은 차수의 마지막 묶음이 겹치면 먼저 커밋한 것만 기록하고, 늦은 쪽도 이 기준으로 답합니다(D-RNT-210).
- **전환한 동안**: 이미 조회를 전환했으면 새 차수의 묶음을 409 `RNT_HANDOVER_SWITCHED`로 거절합니다. 마지막 묶음을 대조하는 사이에 전환됐어도 같고, 그 차수는 기록하지 않습니다. 운영 작업은 이 답을 받으면 끝내고, 이미 전환돼 있다고 보여 줍니다. 다시 검증하려면 먼저 전환을 되돌립니다. 이미 확정한 차수로 다시 온 요청에는 위의 기준으로 답합니다(D-RNT-210).
- **권한별 조회**: 마지막 묶음에서 중앙이 API-RNT-25(시민 본인), API-RNT-26·27(지자체 관리자, 중앙 관리자)과 같은 조회를 이전 지자체 번호로 직접 실행합니다. 이때만 전환 여부를 검사하지 않고, 1년이 지난 대여를 404로 답하는 기준(D-RNT-197)도 적용하지 않습니다. 권한마다 최근에 시작한 건부터 최대 100건(안)을 조회하고, 관리자 목록에는 조회할 건의 대여 시작 날짜를 기간으로 넣습니다. 결과는 역할마다 조회한 건수와 성공 여부만 남기고 개인정보는 담지 않습니다(D-RNT-162·201).
- 건수 대조와 권한별 조회는 같은 시점의 자료로 합니다. 그 사이에 탈퇴나 이벤트가 반영되어 건수와 조회 결과가 어긋나지 않게 하기 위해서입니다.

| 권한 | 조회할 건 | 있을 때의 성공 조건(1건 이상 조회) | 없을 때의 성공 조건(`checkedCount` = 0) |
|---|---|---|---|
| 시민 본인 | 회원 번호가 있는 건 | 본인에게는 상세가 보이고, 그 건의 회원이 아닌 번호로는 404 | 없는 번호의 상세가 404 |
| 지자체 관리자, 중앙 관리자 | 그 지자체의 모든 건 | 목록에 있고 상세가 보임 | 목록이 비어 있고, 없는 번호의 상세가 404 |

- 조회할 건이 없는 경우는 이용 내역이 0건일 때(세 권한 모두)와 이용 내역이 모두 탈퇴한 회원의 것일 때(시민 본인만)입니다. 두 경우에도 `sourceCount`와 `receivedCount`는 실제 값입니다. 조회하지 못했거나 오류가 나면 성공이 아닙니다(D-RNT-202). DB 오류로 조회가 끊기면 기록을 남길 수 없으므로 그 차수를 확정하지 않고 5xx로 답합니다.
- `isPassed`가 참이고 `sourceCount`가 1 이상인데 시민의 `checkedCount`가 0이면, `verifiedAt`에 회원과 연결된 건이 하나도 없고 그 이유가 모두 탈퇴라는 뜻입니다. `checkedCount`는 볼 수 있는 전체 건수가 아니므로 0인지 1 이상인지만 봅니다. 1년이 지나 시민이 상세를 볼 수 없는 건도 `checkedCount`에 들어갑니다. 검증 뒤에 탈퇴한 회원이 있거나 1년이 지난 대여가 생기면 볼 수 있는 건이 줄 수 있습니다(D-RNT-203).

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | prevTenantId | string | Y | 이전 지자체 번호 | `X-Tenant-ID`와 같음. 다르면 403 `RNT_TENANT_MISMATCH`(1.2) |
| body | endAppliedNo | integer | Y | 종료 적용 번호. API-RNT-52와 같은 값 | 그 지자체에 이미 기록한 검증이 있으면 그 종료 적용 번호와 같음 |
| body | verifyRound | integer | Y | 검증 차수 | 1 이상. 멱등 키의 일부 |
| body | baseAt | string | Y | 원본을 읽은 기준 시각. 원본을 한 번 읽어 보내는 묶음은 모두 같은 값 | ISO 8601. 마이크로초까지 |
| body | sourceCount | integer | Y | 원본 건수. 묶음마다 전체 건수를 보냄 | 0 이상. 마지막 묶음에서 모은 번호의 수와 같음 |
| body | sourceDigest | object[] | Y | 원본의 번호와 최종 차수. `rideId`, `feeRevision`(이관 대여와 미확정은 0) | 한 묶음에 1~500건(안). 원본이 0건이면 빈 배열로 한 번만 보냄. `rideId`의 앞 3자리가 `prevTenantId`. `feeRevision`은 0 이상 |
| body | isLastChunk | boolean | Y | 마지막 묶음인지. 참일 때 대조를 확정하고 권한별 조회를 실행 | |
| body | verifiedBy | string | Y | 검증한 담당자 계정 번호 | |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.verifyRound | integer | N | 검증 차수 |
| 200 | data.sourceCount | integer | N | 원본 건수 |
| 200 | data.receivedCount | integer | Y | 인수 건수. 상세를 넘겨받았는지와 상관없이 그 지자체 번호의 `ride_history` 행을 모두 센 값. 마지막 묶음 전에는 null |
| 200 | data.missingCount | integer | Y | 누락 수. 원본에 있는데 중앙에 없거나 상세를 넘겨받지 않은 건. 마지막 묶음 전에는 null |
| 200 | data.mismatchCount | integer | Y | 불일치 수. 최종 차수가 다른 건, 원본에 없는데 중앙에 있는 건, 회원 번호와 `unlinked_at`이 모두 빈 건, 탈퇴가 확정된 회원의 번호가 남은 건. 마지막 묶음 전에는 null |
| 200 | data.missingIds | string[] | Y | 누락 번호(최대 1,000개(안)). 없으면 빈 배열. 마지막 묶음 전이거나 이미 확정한 차수로 다시 온 요청이면 null |
| 200 | data.mismatchIds | string[] | Y | 불일치 번호(최대 1,000개(안)). null인 경우는 `missingIds`와 같음 |
| 200 | data.queryResults | object | Y | 중앙이 실행한 권한별 조회 결과. 개인정보 없음. 마지막 묶음 전에는 null |
| 200 | data.queryResults.citizen, tenantAdmin, centralAdmin | object | N | 시민 본인, 지자체 관리자, 중앙 관리자의 결과 |
| 200 | data.queryResults.{역할}.checkedCount | integer | N | 그 역할로 조회해 본 건수. 실패하면 그 건에서 멈추므로 실패한 건까지의 수. 조회할 건이 없으면 0 |
| 200 | data.queryResults.{역할}.isSuccess | boolean | N | 위 표의 성공 조건을 채웠는지 |
| 200 | data.isPassed | boolean | Y | 원본과 중앙 건수가 같고, 누락·불일치가 0이고, 세 역할의 조회가 모두 성공이면 참. 마지막 묶음 전에는 null |
| 200 | data.verifiedAt | string | Y | 검증 시각. 마지막 묶음 전에는 null |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | RNT_INVALID_REQUEST | 형식 오류, 건수 초과, 번호 앞자리가 이전 지자체 번호와 다름, 마지막 묶음까지 모은 번호의 수가 `sourceCount`와 다름 | 입력 검증, F-RNT-34 철거 전 3단계 |
| 409 | RNT_HANDOVER_NOT_READY | 그 지자체에 이미 기록한 검증과 종료 적용 번호가 다름. 아래 비교보다 먼저 확인 | F-RNT-34 철거 전 1단계 |
| 409 | RNT_REQUEST_CONFLICT | 이미 확정한 검증 차수인데 `baseAt`이나 `sourceCount`가 다름 | F-RNT-34 철거 전 3단계 |
| 409 | RNT_HANDOVER_SWITCHED | 확정하지 않은 차수인데 이미 조회를 전환함. 위 비교보다 나중에 확인 | F-RNT-34 철거 전 5단계 |

```http
POST /internal/rental-history/handovers/001/verifications HTTP/1.1
X-Internal-Service: rental
X-Internal-Token: <token>
X-Tenant-ID: 001
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632925
Content-Type: application/json

{"endAppliedNo":42,"verifyRound":1,"baseAt":"2026-12-19T05:00:00+09:00","sourceCount":1,"sourceDigest":[{"rideId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001","feeRevision":1}],"isLastChunk":true,"verifiedBy":"0193d4e7-1da0-7fa4-a501-f4c7b1632061"}
```

```json
{"data":{"verifyRound":1,"sourceCount":1,"receivedCount":1,"missingCount":0,"mismatchCount":0,"missingIds":[],"mismatchIds":[],"queryResults":{"citizen":{"checkedCount":1,"isSuccess":true},"tenantAdmin":{"checkedCount":1,"isSuccess":true},"centralAdmin":{"checkedCount":1,"isSuccess":true}},"isPassed":true,"verifiedAt":"2026-12-19T05:10:00+09:00"}}
```

<a id="api-rnt-54" name="api-rnt-54"></a>

### 3.27 API-RNT-54 조회 전환 기록

- POST `/internal/rental-history/handovers/{prevTenantId}/switches` · F-RNT-34 중앙 이용 내역 반영(중앙)(철거 전 상세 보존 5단계) · D-RNT-153·163·203·210, Gateway D-GWY-19
- 호출: 지역 rental의 운영 작업(담당자가 두 Gateway에 지역 전달 차단 설정을 배포하기 전). 무응답: 다시 보냅니다(횟수와 간격은 1.2). `SWITCH`는 그 차수로 지금 전환돼 있으면 같은 결과를 돌려주고, 그사이 무효로 했으면 409로 거절합니다. `INVALIDATE`는 이미 무효인 차수여도 200과 처음 무효로 한 시각을 돌려줍니다. 요청한 차수만 바꾸므로, 늦게 다시 와도 새 차수의 전환에는 영향이 없습니다.
- 지자체마다 유효한 전환은 하나뿐입니다. 되돌린 뒤에는 새 차수로만 다시 전환합니다. 운영 작업을 다시 실행하면 통과한 차수가 여러 개 생길 수 있으므로(D-RNT-210), `SWITCH`는 그 지자체의 가장 큰 차수로만 받습니다. 되돌린 적이 있으면 마지막으로 무효로 한 시각보다 뒤에 원본을 읽은(`baseAt`) 차수여야 합니다. 되돌리기 전에 읽은 원본의 검증 요청이 늦게 와 통과하더라도 그 차수로 전환하지 않기 위해서입니다. `INVALIDATE`에는 전환한 차수를 보냅니다.
- 통과한 검증이 있을 때만 그 이전 지자체 번호의 상세 조회(API-RNT-25~27)를 엽니다. 목록(API-RNT-24)의 `detailSource`도 이때부터 `CENTRAL`입니다. 1년이 지난 대여는 전환한 뒤에도 null입니다. Gateway의 전달 전환은 배포 설정이며 이 API가 바꾸지 않습니다. 순서는 이 기록이 먼저이고 Gateway 설정 배포가 나중입니다. 그 사이에는 지역 경로(API-RNT-10)와 중앙 경로(API-RNT-25)가 모두 답합니다. 되돌릴 때는 Gateway 설정을 먼저 복구하고, 두 Gateway의 복구를 모두 확인한 뒤에만 `INVALIDATE`를 보냅니다. 복구는 Gateway마다 지역 rental이 상세 요청을 실제로 처리하는지로 확인하고, 시민이 볼 상세가 없으면 지역 rental이 답한 404 `RNT_RIDE_NOT_FOUND`로 확인합니다(D-RNT-163).
- 이용 내역이 0건이어도 통과한 검증 차수로 전환을 기록합니다. 지역 rental을 배포한 적이 없는 지자체는 부르지 않습니다(D-RNT-163).
- 검증 뒤 원본이 바뀐 것이 발견되면 `INVALIDATE`로 검증을 무효로 하고 전환을 되돌린 뒤 다시 반영·재검증합니다.
- 검증 뒤의 회원 탈퇴는 원본이 바뀐 것으로 보지 않습니다. 회원과 연결된 건이 하나라도 남아 있으면 검증과 전환을 그대로 둡니다. 철거하기 전에 하나도 남지 않았으면 위 순서로 되돌리고, 새 차수로 검증한 뒤 다시 전환합니다. 연결된 건이 1년이 지나 시민이 상세를 볼 수 없게 된 것만으로는 되돌리지 않습니다(D-RNT-203).

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | prevTenantId | string | Y | 이전 지자체 번호 | `X-Tenant-ID`와 같음. 다르면 403 `RNT_TENANT_MISMATCH`(1.2) |
| body | endAppliedNo | integer | Y | 종료 적용 번호 | |
| body | verifyRound | integer | Y | 근거가 되는 검증 차수. 운영 작업이 실행 결과로 보여 준 차수 | 통과한 차수. `SWITCH`는 그 지자체의 가장 큰 차수이고, 마지막으로 무효로 한 뒤에 원본을 읽은 것 |
| body | action | string | Y | `SWITCH` 조회 전환, `INVALIDATE` 검증 무효·전환 되돌림. 전환하기 전의 통과한 차수도 무효로 할 수 있음 | 값 목록 |
| body | operatorId | string | Y | 담당자 계정 번호 | |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.prevTenantId | string | N | 이전 지자체 번호 |
| 200 | data.isSwitched | boolean | N | 요청한 차수로 지금 전환돼 있는지 |
| 200 | data.switchedAt | string | Y | 전환 시각. 전환하지 않았거나 무효로 했으면 null |
| 200 | data.invalidatedAt | string | Y | 검증을 무효로 한 시각 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | RNT_INVALID_REQUEST | 형식 오류 | 입력 검증 |
| 409 | RNT_HANDOVER_NOT_VERIFIED | 그 차수의 검증이 없거나 통과하지 못함(누락·조회 실패). `SWITCH`는 무효가 된 차수, 더 큰 차수가 있는 차수, 마지막으로 무효로 한 시각이나 그 전에 원본을 읽은 차수도 포함. 지금 그 차수로 전환돼 있으면 거절하지 않음 | F-RNT-34 철거 전 5단계 |
| 409 | RNT_HANDOVER_SWITCHED | `SWITCH`인데 다른 차수로 이미 전환돼 있음 | F-RNT-34 철거 전 5단계 |

```http
POST /internal/rental-history/handovers/001/switches HTTP/1.1
X-Internal-Service: rental
X-Internal-Token: <token>
X-Tenant-ID: 001
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632926
Content-Type: application/json

{"endAppliedNo":42,"verifyRound":1,"action":"SWITCH","operatorId":"0193d4e7-1da0-7fa4-a501-f4c7b1632061"}
```

```json
{"data":{"prevTenantId":"001","isSwitched":true,"switchedAt":"2026-12-19T06:00:00+09:00","invalidatedAt":null}}
```

<a id="api-rnt-55" name="api-rnt-55"></a>

### 3.28 API-RNT-55 인수 검증 결과 조회

- GET `/internal/rental-history/handovers/{prevTenantId}` · F-RNT-34 중앙 이용 내역 반영(중앙)(철거 전 상세 보존 4·5단계) · D-RNT-153·197·203·212
- 호출: tenant(Tenant F-TNT-12 정리 확인). 조회 전환을 기록한 뒤 Gateway 검증을 준비할 때, 철거 승인·재승인 직전, tenant에 저장한 확인 기록이 없거나 오래됐을 때 부릅니다. 무응답: tenant가 철거를 보류하고 다시 묻습니다. 조회라서 그대로 다시 불러도 됩니다.
- 중앙 서비스끼리의 호출이라 `X-Tenant-ID`를 넣지 않고 지자체 번호는 경로에만 넣습니다. tenant가 아닌 호출자는 403 `RNT_ACCESS_DENIED`로 거절합니다(1.2).
- 저장된 검증 기록을 읽어 답합니다. `hasLinkedRides`와 `hasViewableRides`만 요청한 시각의 이용 내역을 보고 답합니다. 이 요청 안에서 검증을 다시 하거나 다른 서비스를 부르지 않고, 아무것도 바꾸지 않습니다.
- 검증 차수가 여러 개면 지금 전환된 차수를 답하고, 없으면 가장 큰 차수를 답합니다. 마지막 묶음을 받지 않아 아직 확정하지 않은 차수는 답하지 않습니다(D-RNT-208).
- 검증 기록이 없어도 200으로 답합니다. 중앙 rental에는 지자체 목록이 없어 없는 번호와 기록이 없는 번호를 구분할 수 없습니다. 이 응답만으로 이용 내역 0건이나 미배포를 판정하지 않습니다.
- 검증한 담당자의 계정 번호는 주지 않습니다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| path | prevTenantId | string | Y | 이전 지자체 번호 | 숫자 3자리 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.prevTenantId | string | N | 요청한 이전 지자체 번호 |
| 200 | data.isSwitched | boolean | N | 이 차수로 지금 전환돼 있는지. 검증 기록이 없으면 거짓 |
| 200 | data.endAppliedNo | integer | Y | 종료 적용 번호 |
| 200 | data.verifyRound | integer | Y | 검증 차수 |
| 200 | data.isPassed | boolean | Y | 검증을 통과했는지. 통과한 뒤 무효로 한 차수도 참이므로 `invalidatedAt`과 함께 봄 |
| 200 | data.verifiedAt | string | Y | 검증 시각 |
| 200 | data.sourceCount | integer | Y | 검증할 때의 원본 건수 |
| 200 | data.receivedCount | integer | Y | 검증할 때의 인수 건수 |
| 200 | data.missingCount | integer | Y | 검증할 때의 누락 수 |
| 200 | data.mismatchCount | integer | Y | 검증할 때의 불일치 수 |
| 200 | data.switchedAt | string | Y | 전환 시각. 전환하지 않았거나 무효로 했으면 null |
| 200 | data.invalidatedAt | string | Y | 검증을 무효로 한 시각. 무효로 하지 않았으면 null |
| 200 | data.queryResults | object | Y | 검증할 때의 권한별 조회 결과. [API-RNT-53](#api-rnt-53)의 `queryResults`와 같은 모양 |
| 200 | data.hasLinkedRides | boolean | Y | 회원과 연결된 이용 내역이 지금 1건이라도 남아 있는지 |
| 200 | data.hasViewableRides | boolean | Y | 시민이 상세(API-RNT-25)를 볼 수 있는 이용 내역이 지금 1건이라도 있는지. 회원과 연결돼 있고 1년이 지나지 않은 건(D-RNT-197). 조회 전환 여부는 반영하지 않으므로 `isSwitched`와 함께 봄 |

검증 기록이 없으면 `prevTenantId`와 `isSwitched`를 뺀 모든 항목이 null입니다. `hasLinkedRides`와 `hasViewableRides`의 null도 거짓으로 읽지 않습니다. 상태마다 아래처럼 답합니다.

| 상태 | `isSwitched` | `isPassed` | `switchedAt` | `invalidatedAt` |
|---|---|---|---|---|
| 전환함 | true | true | 시각 | null |
| 통과했지만 전환하기 전 | false | true | null | null |
| 통과하지 못함 | false | false | null | null |
| 무효로 함 | false | true | null | 시각 |
| 검증 기록 없음 | false | null | null | null |

`hasLinkedRides`와 `hasViewableRides`는 아래처럼 읽습니다. 이 표는 `endAppliedNo`가 확인하려는 종료 적용 번호와 같고 `isSwitched`가 참일 때만 씁니다. 이때 `isPassed`는 참이고 `invalidatedAt`은 null입니다. Gateway 검증 증빙과 대조할 때는 `verifyRound`도 같아야 합니다. 조건에 맞지 않으면 두 값이 모두 거짓이어도 0건이나 전원 탈퇴로 보지 않고, 이 기록으로 철거를 승인하지 않습니다.

| `hasLinkedRides` | `hasViewableRides` | 뜻 | 검증과 전환 |
|---|---|---|---|
| true | true | 시민이 상세를 볼 수 있는 건이 있음 | 그대로 둠 |
| true | false | 회원과 연결된 건이 모두 1년이 지남. 시민 상세는 404 | 그대로 둠. 1년이 지난 것만으로는 되돌리지 않음(D-RNT-203) |
| false | false | 이용 내역이 0건이거나 모두 탈퇴한 회원의 것. `sourceCount`로 구분 | 검증 뒤에 이렇게 바뀌었으면 되돌리고 새 차수로 다시 검증(D-RNT-203) |

- 검증할 때 이미 연결된 건이 없었는지는 통과한 차수의 시민 `checkedCount`로 구분합니다. 0이면 그때도 없었고, 1 이상이면 검증 뒤에 없어진 것입니다.
- `hasViewableRides`는 탈퇴가 없어도 날짜가 지나면 거짓으로 바뀝니다. 이때 나가는 이벤트가 없으므로 앞서 받은 응답을 다시 쓰지 않고 철거 승인 직전에 새로 조회합니다.

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | RNT_INVALID_REQUEST | 지자체 번호 형식 오류 | 입력 검증 |

```http
GET /internal/rental-history/handovers/001 HTTP/1.1
X-Internal-Service: tenant
X-Internal-Token: <token>
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632927
```

```json
{"data":{"prevTenantId":"001","isSwitched":true,"endAppliedNo":42,"verifyRound":1,"isPassed":true,"verifiedAt":"2026-12-19T05:10:00+09:00","sourceCount":1,"receivedCount":1,"missingCount":0,"mismatchCount":0,"switchedAt":"2026-12-19T06:00:00+09:00","invalidatedAt":null,"queryResults":{"citizen":{"checkedCount":1,"isSuccess":true},"tenantAdmin":{"checkedCount":1,"isSuccess":true},"centralAdmin":{"checkedCount":1,"isSuccess":true}},"hasLinkedRides":true,"hasViewableRides":true}}
```

검증 기록이 없으면 아래처럼 답합니다.

```json
{"data":{"prevTenantId":"002","isSwitched":false,"endAppliedNo":null,"verifyRound":null,"isPassed":null,"verifiedAt":null,"sourceCount":null,"receivedCount":null,"missingCount":null,"mismatchCount":null,"switchedAt":null,"invalidatedAt":null,"queryResults":null,"hasLinkedRides":null,"hasViewableRides":null}}
```

### 3.29 호출하는 상대 API

rental이 부르는 다른 서비스의 API입니다. 계약은 제공자 문서가 관리합니다. 상대 문서의 실제 API 번호와 경로를 적습니다. 판정 중에 부르는 것은 사전 조회·첫 승인의 중앙 rental과 billing뿐이고, 나머지는 응답과 따로 실행하는 사본 맞추기와 대조입니다.

| 제공 서비스 | 기능 번호와 이름 | 상대 문서 | 쓰는 목적 | 무응답 처리 |
|---|---|---|---|---|
| 중앙 rental | F-RNT-33 이용자 선점 자리와 반영 대기 요금 제공(중앙) | [API-RNT-47](#api-rnt-47) | 사전 조회의 자리·반영 대기 요금·탈퇴 처리 여부(F-RNT-01 2단계) | 거절('잠시 후 다시', `RNT_DEPENDENCY_UNAVAILABLE`) |
| 중앙 rental | F-RNT-33 이용자 선점 자리와 반영 대기 요금 제공(중앙) | [API-RNT-48](#api-rnt-48) | 첫 승인의 자리 잡기(F-RNT-01 6단계). 1초(안) | 실패 확정, 두 해제(EV-RNT-11, EV-RNT-08) |
| 중앙 rental | F-RNT-33 이용자 선점 자리와 반영 대기 요금 제공(중앙) | [API-RNT-49](#api-rnt-49) | 늦은 열림 증거·관리자 대여 확정의 자리 다시 잡기(F-RNT-05 3단계, F-RNT-08) | 자리 해제(EV-RNT-11)를 보내고 대여 확정을 미룸. 증거가 다시 오면 다시 시도 |
| 중앙 rental | F-RNT-33 이용자 선점 자리와 반영 대기 요금 제공(중앙) | [API-RNT-50](#api-rnt-50) | 다른 지역의 자리 해제·요금 확정 복구 요청(F-RNT-01 E1) | 기존 거절 유지 |
| 지역 rental(원래 지역) | F-RNT-33 이용자 선점 자리와 반영 대기 요금 제공(중앙)의 재전송 요청 | [API-RNT-46](#api-rnt-46) | 중앙 rental이 그 대여의 이벤트 재전송을 요청 | 막기를 그대로 두고 다음 대여 시도 때 다시 확인 |
| 중앙 rental | F-RNT-34 중앙 이용 내역 반영(중앙) | [API-RNT-52~54](#api-rnt-52) | 철거 전 상세 보존·검증·조회 전환. 검증(API-RNT-53)은 30초(안). 30초(안) 간격으로 2번(안)까지 다시 보냄(1.2) | 운영 작업을 다시 실행. 지역 서비스와 원본을 유지 |
| billing | F-BIL-10 대여 자격 사전 확인 | [API-BIL-20](../billing/Billing_API명세서.md) `GET /internal/billing/rental-eligibility` | 사전 조회의 미납·탈퇴 잠금·이용권(F-RNT-01 2단계). `userId`, `tenantId`를 보내고 `isEligible`, `rejectReason`, `passId`, `rideMinutes`를 받음. 이용 불가는 200의 값. 1초(안) | 거절('잠시 후 다시', `RNT_DEPENDENCY_UNAVAILABLE`) |
| billing | F-BIL-11 대여 직전 자격 확인과 이용권 사용 표시 | [API-BIL-21](../billing/Billing_API명세서.md) `POST /internal/billing/pass-usages` | 첫 승인의 자격 재확인과 이용권 사용 표시(F-RNT-01 6단계). `rentRequestId`, `userId`, `tenantId`, `passId`(API-BIL-20이 준 값)를 보냄. `Idempotency-Key`는 대여 요청 번호. `status = MARKED`면 `pass_mark_result = MARKED`, 409면 `REJECTED`로 기록. 1초(안) | 실패 확정, 두 해제(EV-RNT-11, EV-RNT-08). 늦게 도착한 사용 표시는 billing이 거절 |
| billing | F-BIL-11 대여 직전 자격 확인과 이용권 사용 표시(진행 결과 확인) | [API-BIL-22](../billing/Billing_API명세서.md) `GET /internal/billing/pass-usages/{rentRequestId}` | 같은 대여 요청의 다시 승인에서 첫 승인의 사용 표시 결과가 남지 않았을 때 지금 상태(`MARKED`, `USED`, `RELEASED`, `INVALID`)를 받음 | 결과를 모르는 요청은 실패 확정하고 EV-RNT-08 |
| policy | F-POL-14 운영 정책 사본 대조·복구(변경 순서 대조) | [API-POL-18](../policy/Policy_API명세서.md#api-pol-18) `GET /internal/policy/change-orders` | 운영 정책 사본 대조(1시간마다(안)). `tenantId`에 `X-Tenant-ID`와 같은 자기 지자체 번호를 넣어 한 줄을 받고, `data[].lastChangeNo`가 `policy_sync.last_change_seq`와 다르면 API-POL-19로 복구 | 기존 사본 유지, 다음 주기에 다시. 503 `POL_SNAPSHOT_UNAVAILABLE`도 같음. 404 `POL_TENANT_NOT_FOUND`(정책 이력 없음)면 사본을 바꾸지 않음 |
| policy | F-POL-14 운영 정책 사본 대조·복구(사본 복구) | [API-POL-19](../policy/Policy_API명세서.md#api-pol-19) `GET /internal/policy/tenants/{tenantId}/policy-snapshot` | 대조에서 뒤처졌을 때, 이벤트의 변경 순서가 건너뛰었을 때, 현재 버전이나 그 버전의 도난 기준이 없어 대여를 거절한 직후(F-RNT-01 E1, 응답과 따로, 10분에 1회(안)). `lastChangeNo`, `currentVersion`, `plannedVersions[]`를 받아 현재·예정 사본을 함께 바꾸고 응답에 없는 예약을 지움. 그사이 `lastChangeNo`보다 큰 순서를 반영했으면 응답을 버림. `currentVersion`이 null이면 현재 버전 없음으로 둠 | 기존 사본 유지, 다시 시도. 현재 버전이 없으면 대여 거절(`RNT_POLICY_NOT_READY`)을 유지 |
| tenant | F-TNT-14 지자체 최신 상태 확인 | [API-TNT-29](../tenant/Tenant_API명세서.md#api-tnt-29) `GET /internal/tenant/tenants/{tenantId}/status` | 지자체 상태 사본 대조(하루 1회, `cleanupCompletedAt` 포함), 사본이 없을 때(F-RNT-01 E3), 적용 확정 지연 확인(F-RNT-28 7단계. `reservationNo`에 사본의 예약 번호를 넣어 `reservationResult.status`로 그 예정의 결과를 확인). 경로의 번호는 `X-Tenant-ID`와 같은 자기 지자체. `latestChangeNo`와 `appliedNo`를 사본과 각각 비교해 더 클 때만 반영 | 대조는 지금 사본을 쓰고 1시간(안) 뒤 다시. 503 `TNT_SOURCE_UNAVAILABLE`도 같음. 사본이 없으면 거절('잠시 후 다시'). 404 `TNT_TENANT_NOT_FOUND`면 대여를 허용하지 않음. 확정 지연 확인은 새 대여 막기를 유지하고 다음 점검에 다시 물음 |
| bike | F-BIK-08 사본 대조용 조회 | [API-BIK-16](../bike/Bike_API명세서.md#api-bik-16) `GET /internal/bike/bikes/versions` | 자전거 번호·버전 목록 대조(F-RNT-26, 하루 1회) | 1시간(안) 뒤 재시도 |
| bike | F-BIK-08 사본 대조용 조회 | [API-BIK-17](../bike/Bike_API명세서.md#api-bik-17) `GET /internal/bike/bikes/snapshots` | 다른 행의 내용. 사전 조회에서 찾지 못했거나 공개키가 없던 자전거 하나(F-RNT-01 E2), 단말 미연결로 거치를 거절한 자전거 하나(F-RNT-24 E9) | 사본 유지. 다음 거절이나 정기 대조에서 확인 |
| station | F-STN-11 사본 대조용 조회 | [API-STN-15](../station/Station_API명세서.md#api-stn-15) `GET /internal/station/station-versions` | 대여소 번호·버전 목록 대조(F-RNT-26, 하루 1회) | 1시간(안) 뒤 재시도 |
| station | F-STN-11 사본 대조용 조회 | [API-STN-16](../station/Station_API명세서.md#api-stn-16) `POST /internal/station/snapshot-queries` | 다른 행의 내용. 거치를 거절한 대여소 하나(F-RNT-24 E3), 반납이 막힌 대여소 하나(F-RNT-03 A1). 사본에 없는 신고의 잠근 대여소 하나(F-RNT-06 6단계), 반납 보정의 반납 대여소 하나(F-RNT-07 E8), 위치 정정의 대여소 하나(F-RNT-25 E4). 철거 전 보존에 넣을 대여소 이름 `stationName`(F-RNT-34, D-RNT-230) | 사본 유지. 다음 거절이나 정기 대조에서 확인. 철거 전 보존이면 운영 작업을 실패로 끝냄 |
| station | F-STN-11 사본 대조용 조회 | [API-STN-17](../station/Station_API명세서.md#api-stn-17) `GET /internal/station/beacons/stations?beaconId={beaconId}` | 반납 판정에서 사본에 없던 비콘 하나의 대여소(F-RNT-03 A1). EV-STN-01로 다른 대여소에서 옮겨진 비콘의 지금 대여소(F-RNT-26 1단계) | 이번 판정은 바꾸지 않음. 다음 대조에서 확인. 옮겨진 비콘은 이벤트대로 둠 |

policy와 tenant의 응답을 사본으로 옮기는 대응입니다. 이벤트(EV-POL-01·03, EV-TNT-02)로 받을 때도 같습니다. 두 문서는 고치지 않고 rental이 받아서 옮겨 저장합니다. 부를 때 `X-Internal-Service`는 `rental`이고 `X-Tenant-ID`에 자기 지자체 번호를 넣습니다.

| 원본의 필드 | rental 사본의 컬럼 |
|---|---|
| policy `lastChangeNo`(API-POL-18·19), 이벤트의 `changeNo` | `policy_sync.last_change_seq` |
| policy (버전).`versionId`, `changeNo`, `effectiveAt` | `policy_copy.policy_version`, `change_seq`, `effective_at` |
| policy (버전).`chargeUnitMinutes`, `unitFee`, `graceMinutes`, `feeCap`, `theftHours`, `lossHours` | `policy_copy.charge_unit_minutes`, `unit_fee`, `grace_minutes`, `fee_cap`, `theft_hours`, `loss_hours`. 요금 항목 세 개는 함께 null일 수 있고 받은 그대로 저장(D-RNT-141). `refundDays`, `refundType`, `products`는 쓰지 않음 |
| tenant `operationStatus`, `flags.isRentalAllowed` | `tenant_snapshot.current_status`, `is_rental_allowed`. 나머지 판정값 여섯 개는 쓰지 않음 |
| tenant `appliedNo`, `appliedAt`, `latestChangeNo`(이벤트는 `changeNo`) | `tenant_snapshot.applied_no`, `applied_at`, `latest_change_no` |
| tenant `reservation.reservationNo`, `targetStatus`, `flags.isRentalAllowed`, `effectiveAt` | `tenant_snapshot.reservation_no`, `scheduled_status`, `is_scheduled_rental_allowed`, `scheduled_at`. `reservation`이 null이면 네 컬럼을 비움 |
| tenant `cleanupCompletedAt`(API-TNT-29에만 있음) | `tenant_snapshot.cleanup_completed_at`(대조 마감, D-RNT-144) |

billing의 응답을 rental의 오류 코드와 실패 사유로 옮기는 대응입니다. billing 문서는 고치지 않고 rental이 받아서 바꿉니다. billing을 부를 때 `X-Internal-Service`는 `rental`이고 `X-Tenant-ID`에 자기 지자체 번호를 넣습니다(공통 규격 3장 3번).

| billing의 값 | rental의 오류 코드 | 대여 요청의 `failReason` |
|---|---|---|
| API-BIL-20 `rejectReason = ARREARS` / API-BIL-21 409 `BIL_ARREARS_RESTRICTED` | `RNT_UNPAID_EXISTS` | `PASS_REJECTED` |
| API-BIL-20 `WITHDRAWAL_IN_PROGRESS` / API-BIL-21 409 `BIL_WITHDRAWAL_IN_PROGRESS` | `RNT_WITHDRAWAL_IN_PROGRESS` | `PASS_REJECTED` |
| API-BIL-20 `PASS_NOT_FOUND`·`PASS_EXPIRED` / API-BIL-21 409 `BIL_PASS_NOT_USABLE`·`BIL_PASS_EXPIRED` | `RNT_PASS_REQUIRED` | `PASS_REJECTED` |
| API-BIL-20 `PASS_REFUNDING` / API-BIL-21 409 `BIL_PASS_REFUNDING` | `RNT_PASS_REFUNDING` | `PASS_REJECTED` |
| API-BIL-21 409 `BIL_USAGE_RELEASED`(해제가 먼저 도착), `BIL_KEY_CONFLICT` | `RNT_ATTEMPT_CLOSED` | `PASS_REJECTED` |
| 1초(안) 안에 응답 없음, 403 `BIL_INTERNAL_FORBIDDEN` | `RNT_DEPENDENCY_UNAVAILABLE` | `CALL_TIMEOUT` |

## 4. 보내는 이벤트

- 지역 rental만 이벤트를 보냅니다. 중앙 rental은 보내지 않습니다(아웃박스 없음, Rent ERD 5장). 모두 업무 변경과 같은 트랜잭션에서 아웃박스에 남겨 발행합니다(부록 B.2).
- 토픽은 `{지자체 번호}.rental.{이벤트}`입니다(공통 규격 4.1). 봉투는 공통 규격 4.2(`eventId`, `eventType`, `schemaVersion`, `occurredAt`, `tenantId`, `payload`)를 따르고 아래 표에는 `payload`만 적습니다. `schemaVersion`은 모두 1입니다.
- 받는 서비스는 `eventId`가 아니라 표의 중복 기준(업무 번호와 차수)으로 중복을 거릅니다. 다시 보내는 이벤트(EV-RNT-02·04·05·11)는 새 `eventId`로 나갑니다.

| ID | 이벤트 | 토픽 | 메시지 키 | 중복 기준 | 수신 서비스 |
|---|---|---|---|---|---|
| [EV-RNT-01](#ev-rnt-01) | 대여 확정 | `{tenantId}.rental.rent-confirmed` | rentalId | 대여 번호 | billing, 지역 prediction |
| [EV-RNT-02](#ev-rnt-02) | 요금 확정·정정 | `{tenantId}.rental.fee-confirmed` | rentalId | 대여 번호 + 확정 차수 | billing, 중앙 rental |
| [EV-RNT-03](#ev-rnt-03) | 대여 종료 | `{tenantId}.rental.ride-ended` | rentalId | 대여 번호 + 정정 여부 | mileage, statistics, 중앙 rental, 지역 prediction |
| [EV-RNT-04](#ev-rnt-04) | 장기 미회수 변경 | `{tenantId}.rental.long-unrecovered-changed` | bikeNo | 자전거 식별번호 + 변경 차수 | 지역 report |
| [EV-RNT-05](#ev-rnt-05) | 대여소별 재고 변경 | `{tenantId}.rental.station-stock-changed` | stationId | 대여소 + 차수 + 다시 보내기 표시 | 지역 station, 지역 prediction |
| [EV-RNT-07](#ev-rnt-07) | 알림 요청 | `{tenantId}.rental.notification-requested` | 이용자면 userId, 관리자면 tenantId | 알림 원인 번호 | notification |
| [EV-RNT-08](#ev-rnt-08) | 이용권 사용 표시 해제 | `{tenantId}.rental.pass-mark-released` | rentRequestId | 대여 요청 번호 | billing |
| [EV-RNT-09](#ev-rnt-09) | 비콘 점검 필요 | `{tenantId}.rental.beacon-check-needed` | stationId | 대여소 + 점검 기준일 | 지역 station |
| [EV-RNT-10](#ev-rnt-10) | 사용 제한 지정·해제 요청 | `{tenantId}.rental.bike-restriction-requested` | bikeNo | 자전거 식별번호 + 사유 + 지정 순번(+ 지정·해제) | 지역 bike |
| [EV-RNT-11](#ev-rnt-11) | 이용자 선점 자리 해제 | `{tenantId}.rental.user-slot-released` | userId | 대여 요청 번호 + 자리 차수 | 중앙 rental |
| [EV-RNT-12](#ev-rnt-12) | 이관 대여 저장 | `{tenantId}.rental.migrated-ride-saved` | userId | 이력 번호 | 중앙 rental |
| [EV-RNT-13](#ev-rnt-13) | 지자체 상태 저장 회신 | `{tenantId}.rental.tenant-status-saved` | tenantId | 지자체 번호 + 상태 변경 번호 | tenant |
| [EV-COM-01](#ev-com-01) | 운영 경보 요청 | `{tenantId}.rental.ops-alert-requested` | causeId | 원인 번호 | notification(ROOT 운영 채널) |

EV-RNT-06은 없는 번호입니다.

<a id="ev-rnt-01" name="ev-rnt-01"></a>

### 4.1 EV-RNT-01 대여 확정

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `{tenantId}.rental.rent-confirmed` | rentalId | 1 | 대여 확정(R-RNT-08): F-RNT-01 자전거 대여 9단계, F-RNT-08 결과 확인 중 대여 요청 처리 3단계, 늦은 열림 증거로 확정할 때 | billing(F-BIL-16 대여 확정과 이용권 유효기간 시작), 지역 prediction(F-PRD-03 재고·이용 기록 남기기) |

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| rentalId | string | Y | 대여 번호(= 대여 요청 번호) |
| rentRequestId | string | Y | 대여 요청 번호(D-RNT-148) |
| userId | string | Y | 이용자 |
| passId | string | Y | 이용권 번호(D-RNT-148) |
| bikeNo | string | Y | 자전거 식별번호 |
| rentStationId | string | Y | 대여를 시작한 대여소(D-RNT-142) |
| startedAt | string | Y | 대여 시작 시각(열림에 쓴 허가값의 발급 시각. 알 수 없거나 관리자가 확정했으면 마지막 허가값의 발급 시각. R-RNT-04) |
| dueAt | string | Y | 반납 예정 시각 |

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1633001",
  "eventType": "EV-RNT-01",
  "schemaVersion": 1,
  "occurredAt": "2026-12-19T14:00:15+09:00",
  "tenantId": "001",
  "payload": {
    "rentalId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
    "rentRequestId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
    "userId": "0193d4e7-1da0-7fa4-a501-f4c7b1632040",
    "passId": "0193d4e7-1da0-7fa4-a501-f4c7b1632010",
    "bikeNo": "001-000123",
    "rentStationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632101",
    "startedAt": "2026-12-19T14:00:12+09:00",
    "dueAt": "2026-12-19T15:00:12+09:00"
  }
}
```

<a id="ev-rnt-02" name="ev-rnt-02"></a>

### 4.2 EV-RNT-02 요금 확정·정정

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `{tenantId}.rental.fee-confirmed` | rentalId | 1 | S3 대여 종료 5단계(첫 확정, 0원 포함), F-RNT-15 관리자 예외 목록의 사후 첫 확정, S4 요금 정정 3단계, 다시 보내기(F-RNT-22 요금 처리 결과 반영 E3, F-RNT-01 E1, API-RNT-46) | billing(F-BIL-17 대여 요금 확정과 미납 등록, F-BIL-12 도난 요금 정정과 차액 환불 요청), 중앙 rental(F-RNT-33·34) |

다시 보낼 때는 최종 거절된 차수를 제외한 가장 큰 차수를 같은 내용으로 보냅니다. 받는 쪽은 더 큰 차수만 반영하고, billing은 이미 처리한 차수면 그 결과(EV-BIL-01)만 다시 알립니다.

탈퇴 확정으로 회원 번호를 지운 대여(F-RNT-27 탈퇴 잠금)는 첫 확정, 정정, 다시 보내기 모두 `userId`를 null로 보냅니다(D-RNT-184). 앞서 회원 번호를 담아 보낸 차수를 다시 보낼 때도 같습니다. billing은 저장한 회원 번호로 반영하고(Billing D-BIL-60), 중앙 rental은 반영 대기 요금을 두지 않습니다.

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| rentalId | string | Y | 대여 번호 |
| rentRequestId | string | Y | 대여 요청 번호 |
| userId | string | N | 이용자. 탈퇴 확정으로 회원 번호를 지운 대여면 차수와 상관없이 null(D-RNT-184) |
| passId | string | Y | 이용권 번호. `userId`가 null인 첫 확정에서 billing이 회원을 찾는 값 |
| feeRevision | integer | Y | 확정 차수. 1이 첫 확정, 2 이상이 정정 |
| amount | integer | Y | 확정 요금(원). 0 이상 |
| endReason | string | Y | 종료 사유(1.2의 다섯 값) |
| startedAt | string | Y | 대여 시작 시각 |
| endedAt | string | Y | 종료 시각 |
| returnStationId | string | N | 반납 대여소. 반납이 아니면 null |
| isNoCharge | boolean | Y | 요금 없이 종료 표시(F-RNT-07 A2). 참이면 billing이 이용권 사용에서 뺌(D-RNT-91) |
| correctionCause | string | N | 정정 원인(1.2). 차수 2 이상에만 |
| policyVersion | string | Y | 요금을 계산한 지자체 운영 정책 버전 |

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1633002",
  "eventType": "EV-RNT-02",
  "schemaVersion": 1,
  "occurredAt": "2026-12-19T15:20:45+09:00",
  "tenantId": "001",
  "payload": {
    "rentalId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
    "rentRequestId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
    "userId": "0193d4e7-1da0-7fa4-a501-f4c7b1632040",
    "passId": "0193d4e7-1da0-7fa4-a501-f4c7b1632010",
    "feeRevision": 1,
    "amount": 1000,
    "endReason": "RETURNED",
    "startedAt": "2026-12-19T14:00:12+09:00",
    "endedAt": "2026-12-19T15:20:40+09:00",
    "returnStationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632102",
    "isNoCharge": false,
    "correctionCause": null,
    "policyVersion": "0193d4e7-1da0-7fa4-a501-f4c7b1632070"
  }
}
```

<a id="ev-rnt-03" name="ev-rnt-03"></a>

### 4.3 EV-RNT-03 대여 종료

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `{tenantId}.rental.ride-ended` | rentalId | 1 | S3 대여 종료 5단계(최초 종료). F-RNT-03 자전거 반납 A3-1에서 도난 전환을 단말 증거로 반납으로 바꾸면 정정 표시를 붙여 한 번 다시 보냄(D-RNT-102). 탈퇴 확정으로 회원 번호를 지운 대여는 다시 보내지 않음(D-RNT-184) | mileage(F-MIL-06 반납 완료 마일리지 적립), statistics(F-STT-03 통계 사전 집계 반영), 중앙 rental(F-RNT-34), 지역 prediction(F-PRD-03 재고·이용 기록 남기기) |

- mileage는 종료 사유가 `RETURNED`이고 늦은 반납 표시가 없을 때만 적립하고, 정정 표시가 있으면 적립하지 않았던 대여만 한 번 다시 판정합니다. statistics는 정정 표시가 붙은 것을 버리고 요금 없이 종료는 세지 않습니다. prediction은 `RETURNED`이고 정정 표시가 없는 것만 반납 건수로 셉니다.
- 요금 없이 종료로 뒤에 정정된 건(F-RNT-07 A2-2)은 이 이벤트를 다시 보내지 않고 API-RNT-42로 알립니다.

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| rentalId | string | Y | 대여 번호 |
| userId | string | Y | 이용자 |
| bikeNo | string | Y | 자전거 식별번호 |
| startedAt | string | Y | 대여 시작 시각 |
| rentStationId | string | Y | 대여를 시작한 대여소 |
| dueAt | string | Y | 반납 예정 시각 |
| endedAt | string | Y | 종료 시각(S3). 반납이면 잠근 시각 |
| returnStationId | string | N | 반납 대여소. 반납이 아니면 null |
| endReason | string | Y | 종료 사유. `RETURNED`, `ADMIN_RETURN`, `THEFT_CONVERTED`, `THEFT_REPORTED`, `ADMIN_CLOSED` |
| isLateReturn | boolean | Y | 늦은 반납 표시. 실제 종료 시각이 반납 예정 시각 + 유예시간을 넘기면 참. 초과 요금이 0원이어도 같음(D-RNT-133) |
| isNoCharge | boolean | Y | 요금 없이 종료 표시 |
| isCorrection | boolean | Y | 정정 표시. 도난 전환 → 반납 정정으로 다시 보낼 때만 참(D-RNT-102) |

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1633003",
  "eventType": "EV-RNT-03",
  "schemaVersion": 1,
  "occurredAt": "2026-12-19T15:20:45+09:00",
  "tenantId": "001",
  "payload": {
    "rentalId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
    "userId": "0193d4e7-1da0-7fa4-a501-f4c7b1632040",
    "bikeNo": "001-000123",
    "startedAt": "2026-12-19T14:00:12+09:00",
    "rentStationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632101",
    "dueAt": "2026-12-19T15:00:12+09:00",
    "endedAt": "2026-12-19T15:20:40+09:00",
    "returnStationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632102",
    "endReason": "RETURNED",
    "isLateReturn": true,
    "isNoCharge": false,
    "isCorrection": false
  }
}
```

<a id="ev-rnt-04" name="ev-rnt-04"></a>

### 4.4 EV-RNT-04 장기 미회수 변경

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `{tenantId}.rental.long-unrecovered-changed` | bikeNo | 1 | 장기 미회수 표시가 바뀔 때(F-RNT-24 현장 작업 반영의 회수 실패 신고·회수, F-RNT-09 발견 처리, F-RNT-03 도난 전환 뒤 반납). Y는 10분, 1시간 뒤, 그 뒤 3일(안) 동안 하루 한 번 그 자전거의 마지막 변경 차수만 다시 보냄 | 지역 report(F-RPT-07 회수 종결 결과 반영) |

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| bikeNo | string | Y | 자전거 식별번호 |
| isLongUnrecovered | boolean | Y | 장기 미회수 표시 |
| longChangeSeq | integer | Y | 변경 차수. 자전거마다 1부터. 받는 쪽은 더 큰 차수만 반영 |
| changedAt | string | Y | 바뀐 시각. 회수 실패로 Y가 되면 처리 시각이 아니라 회수 실패 신고 시각 |

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1633004",
  "eventType": "EV-RNT-04",
  "schemaVersion": 1,
  "occurredAt": "2026-12-19T12:00:05+09:00",
  "tenantId": "001",
  "payload": {
    "bikeNo": "001-000124",
    "isLongUnrecovered": true,
    "longChangeSeq": 1,
    "changedAt": "2026-12-19T12:00:00+09:00"
  }
}
```

<a id="ev-rnt-05" name="ev-rnt-05"></a>

### 4.5 EV-RNT-05 대여소별 재고 변경

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `{tenantId}.rental.station-stock-changed` | stationId | 1 | 대여 가능 자전거 수가 바뀔 때(D-RNT-70). F-RNT-30 대여소별 재고 다시 보내기가 1시간마다(안) 다시 세어 보냄 | 지역 station(F-STN-06 대여소별 재고 반영), 지역 prediction(F-PRD-03 재고·이용 기록 남기기) |

- 다시 센 값이 같으면 같은 차수·처음 바뀐 시각에 `isResend = true`로, 다르면 차수를 올려 보통의 변경(`isResend = false`)으로 보냅니다. 다시 보내는 것은 새 `eventId`입니다(D-RNT-155).
- 받는 쪽은 차수가 더 크면 반영하고, `isResend`가 참이면 이미 반영한 차수여도 받은 수량으로 맞춥니다. `eventId`나 차수만으로 건너뛰지 않습니다.

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| stationId | string | Y | 대여소 번호 |
| availableCount | integer | Y | 대여 가능 자전거 수(대기 + 운영 + 요청한 사용 제한 없음 + 단말 공개키 있음). 0 이상 |
| stockSeq | integer | Y | 차수. 대여소마다 1부터 |
| changedAt | string | Y | 수량이 바뀐 시각. 다시 보내기면 그 차수가 처음 바뀐 시각 |
| isResend | boolean | Y | 다시 보내기 표시(D-RNT-107) |

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1633005",
  "eventType": "EV-RNT-05",
  "schemaVersion": 1,
  "occurredAt": "2026-12-19T16:00:00+09:00",
  "tenantId": "001",
  "payload": {
    "stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632101",
    "availableCount": 7,
    "stockSeq": 318,
    "changedAt": "2026-12-19T15:42:10+09:00",
    "isResend": true
  }
}
```

<a id="ev-rnt-07" name="ev-rnt-07"></a>

### 4.6 EV-RNT-07 알림 요청

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `{tenantId}.rental.notification-requested` | 이용자면 userId, 관리자면 tenantId | 1 | R-RNT-12의 때(F-RNT-03·08·16·18·19·20·28, S2) | notification(F-NTF-03 알림 저장 및 전송, [Notification API 명세서 5.3](../notification/Notification_API명세서.md)) |

공통 설계 10.3의 여덟 항목을 담습니다. 같은 알림은 원인 번호로 한 번만 보냅니다. 유효 시각이 지난 알림은 notification이 보내지 않습니다. 발송 전 조회는 두지 않습니다(D-RNT-150). 전달 수준(알림함·푸시·팝업)은 notification이 `alertType`으로 정합니다. 항목 이름은 [Bike](../bike/Bike_API명세서.md)·[Station](../station/Station_API명세서.md)의 알림 요청과 같게 씁니다.

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| alertType | string | Y | 알림 종류(아래 표) |
| targetUserId | string | 조건 | 수신 대상 이용자. 이용자 알림일 때 |
| targetTenantId | string | 조건 | 수신 대상 지자체. `COMM_OUTAGE`일 때 |
| targetRoles | string[] | 조건 | `COMM_OUTAGE`일 때 `TENANT_MASTER`, `TENANT_GENERAL`(account 역할 코드). `targetTenantId`와 함께 보냄. 계정으로 푸는 일은 notification이 함 |
| occurredAt | string | Y | 업무 발생 시각. `RETURN_DONE`이면 반납 확정 시각(반납 판정을 마친 시각, `lock_judgement.judged_at`). 잠근 시각은 `params.endedAt`에 담음 |
| validUntil | string | Y | 발송 유효 시각 |
| priority | string | Y | 급한 정도. `URGENT` 즉시, `NORMAL` 보통, `BULK` 대량 |
| causeId | string | Y | 원인 번호. `{대여 번호}:{알림 종류}:{차수}`. `RETURN_DONE`의 차수는 확정 차수(미확정이면 0), `RETURN_DENIED`와 `LOCK_INCOMPLETE`의 차수는 `{잠금의 사건 순번}-{단말 공개키 앞 4바이트의 16진수 8자}`(예: `5-9f3a01c4`, D-RNT-227), `TENANT_STOPPED`의 차수는 적용 번호(`appliedNo`). 나머지 이용자 알림은 대여나 대여 요청마다 한 번이라 1. 지자체 통신 장애는 `{지자체 번호}:{장애 시작 시각}`. 100자 이하 |
| businessId | string | Y | 업무 번호. 대여 번호 또는 대여 요청 번호, 지자체 통신 장애는 장애 번호 |
| params | object | Y | 문구에 필요한 값(아래 표) |

| `alertType` | 보내는 때 | `priority` | `validUntil` | `params` |
|---|---|---|---|---|
| RETURN_DONE 반납 완료 | 반납 판정으로 대여를 끝냄(F-RNT-03 5단계). 관리자 반납 보정에는 보내지 않음(F-RNT-07. 관리자가 공개 답변을 쓰면 report가 EV-RPT-02로 알림) | URGENT | 보낸 뒤 1시간 | `returnStationId`, `endedAt`(종료 시각. 잠근 시각), `feeAmount`(미확정이면 null), `lockReceivedAt`(string, 반납을 확정한 잠금 결과를 처음 받은 시각. 그 사건의 `device_event.received_at`이라 저장한 뒤 같은 사건이 다시 와도 바뀌지 않음. 앞서 반납 불가가 된 잠금의 시각은 담지 않음. 중앙에 자리 다시 잡기를 요청한 대여면 null(아래). notification이 알림 지연 측정의 시작 시각으로 씀) |
| RETURN_DENIED 반납 불가 | 반납 불가 판정 | URGENT | 보낸 뒤 5분 | `denyReason`(API-RNT-04의 값), `isSessionDiscarded` |
| LOCK_INCOMPLETE 잠금 미완료 | 이용 중이거나 연체인 대여의 레버가 덜 잠김 | URGENT | 보낸 뒤 5분 | `bikeNo` |
| DUE_SOON 종료 15분 전 | 반납 예정 15분 전 | NORMAL | 반납 예정 시각 | `dueAt` |
| OVERDUE_STARTED 연체 시작 | 반납 예정 시각 지남 | NORMAL | 도난 전환 예정 시각 | `dueAt`, `theftConvertAt`(도난 보류 중이면 null, D-RNT-236) |
| THEFT_SOON 도난 전환 30분 전 | 도난 전환 30분 전(도난 보류 중이면 안 보냄) | NORMAL | 도난 전환 시각 | `theftConvertAt` |
| THEFT_CONVERTED 도난 전환 | 도난 전환 | NORMAL | `reportableUntil`과 같은 시각(D-RNT-252) | `endedAt`, `feeAmount`(미확정이면 null), `reportableUntil`(반납 확인 실패를 신고할 수 있는 마지막 시각. `endedAt` 7일 뒤) |
| ADMIN_CHECKING 관리자 확인 중 | 결과 확인 중인 대여 요청이 관리자에게 이관됨. 탈퇴 확정으로 회원 번호를 지운 대여 요청이면 보내지 않음(D-RNT-199) | NORMAL | 보낸 뒤 24시간 | `rentRequestId`, `bikeNo` |
| LATE_CONFIRMED 뒤늦은 대여 확정 | 뒤늦게 확정한 뒤 아직 이용 중 | URGENT | 반납 예정 시각 | `bikeNo`, `startedAt`, `dueAt` |
| TENANT_STOPPED 지자체 운영 중지·종료 | 적용 확정을 반영한 뒤(F-RNT-28). 지자체 상태 사본의 `notified_applied_no`로 한 번 | BULK | 보낸 뒤 72시간(안) | `tenantStatus`(`PAUSED`, `ENDED`), `appliedNo` |
| COMM_OUTAGE 지자체 통신 장애 | 지자체 통신 장애가 시작됨(F-RNT-20). 그 지자체 관리자 웹 알림함 | NORMAL | 보낸 뒤 24시간 | `startedAt`, `lostBikeCount` |

`rent_request.slot_seq`가 0보다 큰 대여의 반납이면 `lockReceivedAt`은 null입니다. 중앙 rental이 응답하지 않아 확정을 미룬 사건(F-RNT-16 E6)은 저장하지 않아 처음 받은 시각이 남지 않고, 다시 받은 시각을 담으면 지연이 실제보다 짧게 계산되기 때문입니다. 확정을 미루기 전에 이 값을 먼저 올려 저장하고 되돌리지 않으므로, 다른 요청(API-RNT-12 등)이 대여를 먼저 확정한 뒤에 미뤘던 잠금이 다시 와도 null입니다. 잠금마다 미뤘는지는 구분하지 않으므로, 이런 대여에서는 미루지 않고 받은 잠금도 null입니다. notification은 null이면 지연 측정에서 빼고 알림은 그대로 보냅니다. 뺀 건수는 따로 셉니다(NF-RNT-11).

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1633007",
  "eventType": "EV-RNT-07",
  "schemaVersion": 1,
  "occurredAt": "2026-12-19T15:20:45+09:00",
  "tenantId": "001",
  "payload": {
    "alertType": "RETURN_DONE",
    "targetUserId": "0193d4e7-1da0-7fa4-a501-f4c7b1632040",
    "occurredAt": "2026-12-19T15:20:45+09:00",
    "validUntil": "2026-12-19T16:20:45+09:00",
    "priority": "URGENT",
    "causeId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001:RETURN_DONE:1",
    "businessId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
    "params": {
      "returnStationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632102",
      "endedAt": "2026-12-19T15:20:40+09:00",
      "feeAmount": 1000,
      "lockReceivedAt": "2026-12-19T15:20:44+09:00"
    }
  }
}
```

<a id="ev-rnt-08" name="ev-rnt-08"></a>

### 4.7 EV-RNT-08 이용권 사용 표시 해제

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `{tenantId}.rental.pass-mark-released` | rentRequestId | 1 | 실패 확정(R-RNT-08), F-RNT-01 자전거 대여 6단계의 응답 실패(E8). 선점 전 거절은 보내지 않음 | billing(F-BIL-15 이용권 사용 표시 해제) |

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| rentRequestId | string | Y | 대여 요청 번호 |
| passId | string | Y | 이용권 번호. 사전 조회에서 billing이 준 값 |
| userId | string | N | 이용자. 탈퇴 확정으로 회원 번호를 지운 대여 요청이면 null(D-RNT-199) |
| failReason | string | Y | 실패 사유(API-RNT-06의 `failReason`) |

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1633008",
  "eventType": "EV-RNT-08",
  "schemaVersion": 1,
  "occurredAt": "2026-12-19T14:01:05+09:00",
  "tenantId": "001",
  "payload": {
    "rentRequestId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
    "passId": "0193d4e7-1da0-7fa4-a501-f4c7b1632010",
    "userId": "0193d4e7-1da0-7fa4-a501-f4c7b1632040",
    "failReason": "NOT_EXECUTED"
  }
}
```

<a id="ev-rnt-09" name="ev-rnt-09"></a>

### 4.8 EV-RNT-09 비콘 점검 필요

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `{tenantId}.rental.beacon-check-needed` | stationId | 1 | F-RNT-20 단말 상태 감시 5단계. 대여소마다 하루 1회 | 지역 station(F-STN-08 비콘 점검 필요 접수) |

여섯 항목(지자체는 봉투의 `tenantId`)을 항상 담고 보완해서 다시 보내지 않습니다(D-RNT-156).

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| stationId | string | Y | 대여소 번호 |
| checkDate | string | Y | 점검 기준일(KST, `YYYY-MM-DD`). 근거가 된 잠금 가운데 가장 늦게 판정한 날짜(D-RNT-250) |
| faultKind | string | Y | 이상 종류 하나. `NO_BEACON` 비콘 없는 임시잠금(반경 50m 안 3건), `BEACON_UNKNOWN` 비콘 확인 불가(2건). 먼저 충족된 것 |
| caseCount | integer | Y | 건수. 1 이상 |
| evidence | string[] | Y | 근거가 된 반납 판정 번호 목록. 정수인 판정 번호를 글자로 담음 |

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1633009",
  "eventType": "EV-RNT-09",
  "schemaVersion": 1,
  "occurredAt": "2026-12-19T13:10:00+09:00",
  "tenantId": "001",
  "payload": {
    "stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632102",
    "checkDate": "2026-12-19",
    "faultKind": "BEACON_UNKNOWN",
    "caseCount": 2,
    "evidence": ["48213", "48219"]
  }
}
```

<a id="ev-rnt-10" name="ev-rnt-10"></a>

### 4.9 EV-RNT-10 사용 제한 지정·해제 요청

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `{tenantId}.rental.bike-restriction-requested` | bikeNo | 1 | R-RNT-14: 고장 신고(F-RNT-25), 현장 고장 발견(F-RNT-24), 자전거가 미회수가 될 때(F-RNT-18·21·24·25), 종료 후 점검(F-RNT-07 A3), 서명 불일치(F-RNT-17), 통신 이상·LTE 이상 지정과 해제(F-RNT-16·20), 도난 전환 정정의 해제(S4 4단계) | 지역 bike(F-BIK-06 점검·단말 확인 사유 적용) |

- bike는 사유·근거별 지정 순번으로 한 번만 반영하고, 반영한 순번을 EV-BIK-01의 `reasons[].appliedSeq`로 돌려줍니다. rental은 그 순번 이하의 요청한 사용 제한을 지웁니다.
- 도난 전환 정정의 해제는 지정 때와 같은 근거 번호로 보냅니다. bike는 해제를 지정보다 먼저 받아도 결과가 같게 처리합니다(D-RNT-143).

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| bikeNo | string | Y | 자전거 식별번호 |
| reasonType | string | Y | 사유. `BREAKDOWN_REPORT`, `FIELD_FAULT`, `BAD_SIGNATURE`, `COMM_FAULT`, `POST_RIDE_CHECK`, `UNRECOVERED`, `LTE_FAULT`(이것만 단말 확인 필요, 나머지는 점검) |
| action | string | Y | `SET` 지정, `CLEAR` 해제 |
| setSeq | integer | Y | 지정 순번. 자전거·사유마다 1부터 시작해 지정과 해제를 보낼 때마다 1씩 올림(D-RNT-104). 해제도 풀려는 지정보다 큰 새 순번을 담음. 재전송은 같은 순번. 미회수 전환 정정의 해제는 `basisId`를 원래 지정과 같게 둠 |
| basisId | string | N | 근거 번호. `UNRECOVERED`일 때만 있음(40자 이하). 도난 전환·대여자 도난 신고는 대여 번호, 미발견은 결정 이력 번호, 회수 실패 신고는 보고 번호(D-RNT-154) |
| occurredAt | string | Y | 업무 발생 시각. 신고·발견 시각, 그 밖에는 요청한 시각. 다시 보낼 때는 지정이면 처음 담은 발생 시각, 해제면 처음 해제를 요청한 시각을 그대로 담음 |

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1633010",
  "eventType": "EV-RNT-10",
  "schemaVersion": 1,
  "occurredAt": "2026-12-19T14:50:02+09:00",
  "tenantId": "001",
  "payload": {
    "bikeNo": "001-000123",
    "reasonType": "UNRECOVERED",
    "action": "SET",
    "setSeq": 1,
    "basisId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
    "occurredAt": "2026-12-19T14:50:00+09:00"
  }
}
```

<a id="ev-rnt-11" name="ev-rnt-11"></a>

### 4.10 EV-RNT-11 이용자 선점 자리 해제

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `{tenantId}.rental.user-slot-released` | userId | 1 | 대여 종료(S3 5단계), 실패 확정(R-RNT-08), 해제 대기 중 잠금 해제 실패 신고(F-RNT-05 3단계), 자리를 다시 잡으려 했지만 확정하지 못했을 때(R-RNT-04, F-RNT-16 E6, F-RNT-08 E2·E4), 확정하지 않고 이상 건만 남길 때(F-RNT-16 E5·E9), 유실 복구의 다시 보내기(F-RNT-01 E1, API-RNT-46) | 중앙 rental(F-RNT-33 이용자 선점 자리와 반영 대기 요금 제공(중앙)) |

대여가 확정되지 않은 대여 요청(해제 대기, 실패)의 해제는 보낼 때마다 `slotSeq`를 1 올립니다. 다시 보낼 때도 같습니다. 대여가 확정된 뒤에는 `slotSeq`를 바꾸지 않습니다. 그래서 대여 종료의 해제와 그것을 다시 보낸 것은 값이 같고, 중앙 rental은 한 번만 처리합니다(D-RNT-211).

대여 종료의 해제를 다시 보낼 때는 최초 해제에 담았던 요금과 확정 차수를 그대로 씁니다. 당시 미확정이면 둘 다 뺍니다(D-RNT-132).

탈퇴 확정으로 회원 번호를 지운 대여 요청이면 보내지 않습니다. 탈퇴 잠금은 자리가 비었을 때만 걸려 풀 자리가 없습니다(D-RNT-199).

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| userId | string | Y | 이용자 |
| rentRequestId | string | Y | 대여 요청 번호(= 대여 번호) |
| releaseReason | string | Y | 해제 사유. `RENTAL_ENDED` 대여 종료, `REQUEST_FAILED` 대여 요청 실패 확정, `REPORT_RELEASED` 해제 대기 중 잠금 해제 실패 신고(그 요청의 자리를 다시 잡으려 했지만 확정하지 못했을 때, 확정하지 않고 이상 건만 남길 때, 유실 복구 때의 해제 포함) |
| slotSeq | integer | Y | 자리 차수(0 이상). 중앙 rental은 이 차수까지 잡은 자리만 비우고, 이 차수 이하로 늦게 온 자리 다시 잡기를 거절함. `RENTAL_ENDED`면 대여를 확정할 때의 값(자리를 다시 잡은 적이 없으면 0), 나머지는 1 이상 |
| feeRevision | integer | N | 확정 차수. `RENTAL_ENDED`이고 요금이 확정됐을 때만(항상 1). 요금 항목이 없어 미확정(S3 E1)이면 null |
| feeAmount | integer | N | 확정 요금(원). `feeRevision`과 함께 있거나 함께 없음 |
| releasedAt | string | Y | 해제한 시각 |

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1633011",
  "eventType": "EV-RNT-11",
  "schemaVersion": 1,
  "occurredAt": "2026-12-19T15:20:45+09:00",
  "tenantId": "001",
  "payload": {
    "userId": "0193d4e7-1da0-7fa4-a501-f4c7b1632040",
    "rentRequestId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
    "releaseReason": "RENTAL_ENDED",
    "slotSeq": 0,
    "feeRevision": 1,
    "feeAmount": 1000,
    "releasedAt": "2026-12-19T15:20:45+09:00"
  }
}
```

<a id="ev-rnt-12" name="ev-rnt-12"></a>

### 4.11 EV-RNT-12 이관 대여 저장

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `{tenantId}.rental.migrated-ride-saved` | userId | 1 | F-RNT-35 이관된 과거 대여 저장 3단계. 같은 요청이 다시 와 처음 결과를 돌려줄 때는 다시 보내지 않음 | 중앙 rental(F-RNT-34 중앙 이용 내역 반영(중앙)). mileage·statistics·billing은 받지 않음(D-RNT-130) |

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| historyId | string | Y | 이력 번호(`{지자체 번호}-{UUIDv7}`) |
| userId | string | Y | 이용자 |
| bikeNo | string | Y | 자전거 식별번호 |
| rentStationId | string | Y | 출발 대여소 |
| returnStationId | string | Y | 반납 대여소 |
| startedAt | string | Y | 대여 시각 |
| endedAt | string | Y | 반납 시각 |
| endReason | string | Y | 종료 사유 |
| legacyFee | integer | N | 기존 서비스의 요금 |
| legacyFeeUnit | string | N | 기존 요금 단위(`KRW`) |

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1633012",
  "eventType": "EV-RNT-12",
  "schemaVersion": 1,
  "occurredAt": "2026-12-19T02:00:00+09:00",
  "tenantId": "001",
  "payload": {
    "historyId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632610",
    "userId": "0193d4e7-1da0-7fa4-a501-f4c7b1632040",
    "bikeNo": "001-000123",
    "rentStationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632101",
    "returnStationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632102",
    "startedAt": "2025-11-02T09:00:00+09:00",
    "endedAt": "2025-11-02T09:40:00+09:00",
    "endReason": "RETURNED",
    "legacyFee": 1000,
    "legacyFeeUnit": "KRW"
  }
}
```

<a id="ev-rnt-13" name="ev-rnt-13"></a>

### 4.12 EV-RNT-13 지자체 상태 저장 회신

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `{tenantId}.rental.tenant-status-saved` | tenantId | 1 | F-RNT-28 지자체 상태 변경 반영 2단계, F-RNT-26 사본 갱신·대조 4단계. 사본을 저장한 때와 이미 저장한 번호를 다시 받은 때 | tenant(F-TNT-20 지역 대여 사본 저장 확인) |

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| savedChangeNo | integer | Y | 저장한 상태 변경 번호 |
| savedAt | string | Y | 저장한 시각 |

지자체 번호는 봉투의 `tenantId`입니다.

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1633013",
  "eventType": "EV-RNT-13",
  "schemaVersion": 1,
  "occurredAt": "2026-12-19T09:00:01+09:00",
  "tenantId": "001",
  "payload": {
    "savedChangeNo": 42,
    "savedAt": "2026-12-19T09:00:01+09:00"
  }
}
```

<a id="ev-com-01" name="ev-com-01"></a>

### 4.13 EV-COM-01 운영 경보 요청

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `{tenantId}.rental.ops-alert-requested` | causeId | 1 | 아래 표의 때 | 중앙 notification의 ROOT 운영 채널 |

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| alertType | string | Y | 경보 종류(아래 표) |
| target | string | Y | `ROOT` 고정 |
| occurredAt | string | Y | 경보 조건을 처음 충족한 시각 |
| validUntil | string | Y | 최초 경보 요청 시각에서 24시간 뒤(안). 다시 보내도 늘리지 않음 |
| priority | string | Y | `URGENT` |
| causeId | string | Y | 원인 번호. `{경보 종류}:{지자체 번호 또는 자전거 식별번호}:{시작 시각}`. 같은 원인은 한 번 |
| businessId | string | Y | 업무 번호. 지자체 번호, 자전거 식별번호, 장애 번호 중 하나 |
| params | object | Y | 문구에 필요한 값. `tenantId`와 종류별 값 |

| `alertType` | 보내는 때 | `params` |
|---|---|---|
| RNT_COMM_OUTAGE | 지자체 통신 장애가 시작됨(F-RNT-20 단말 상태 감시) | `startedAt`(장애 시작 시각. `causeId`에도 씀), `lostBikeCount` |
| RNT_BIKE_APPLY_DELAY | 요청한 사용 제한을 bike가 1시간(안) 넘게 반영하지 않음(F-RNT-20 단말 상태 감시) | `bikeNo`, `reasonType`, `setSeq`. `causeId`의 시작 시각은 반영되지 않은 지정이나 해제를 요청한 시각. 같은 자전거에 같은 때 요청한 사유가 여럿이면 `causeId`가 같아 한 번만 전달됨 |
| RNT_COPY_SYNC_FAILED | 사본 대조를 처음 실패한 뒤 3시간(안) 동안 한 번도 끝내지 못함(F-RNT-26 사본 갱신·대조 E4). 이벤트 처리의 반복 실패에는 보내지 않음(D-RNT-139). `causeId`의 시작 시각은 `failedSince`라 실패가 이어지는 동안 같음 | `target`(`BIKE`, `STATION`, `POLICY`, `TENANT`), `failedSince`(끝내지 못한 첫 대조를 시작한 시각) |
| RNT_COPY_DIFF_LARGE | 자전거나 대여소의 사본 대조에서 원본과 다른 건수가 지자체의 1%(안)를 넘고 5건(안) 이상(F-RNT-26 사본 갱신·대조 3단계). 처음 채우는 대조는 뺌. 사본을 바꾸기 전에 보냄. `causeId`의 시작 시각은 그 대조를 처음 시작한 시각이라 다시 해도 같음 | `target`(`BIKE`, `STATION`), `changedCount`(사본에 없거나 버전이 낮아 바꿀 건수), `totalCount`(원본의 전체 건수) |
| RNT_FEE_APPLY_DELAY | 요금 반영이 30분(안) 넘게 늦거나, 10분 지난 반영 전 대여가 1,000건(안)을 넘음(F-RNT-22 요금 처리 결과 반영 E3). 대여마다가 아니라 한 건으로 묶음. 한 번 보내면 1시간(안) 동안 생긴 것은 모았다가, 그 뒤에도 반영 전으로 남아 있으면 다시 한 번 보냄. 마지막으로 보낼 때 1,000건(안)을 넘지 않았다가 그 뒤에 넘으면 바로 보냄(D-RNT-231). `causeId`의 시작 시각은 이 경보를 보낸 시각 | `pendingCount`(확정 뒤 10분이 지난 반영 전 대여 수), `oldestConfirmedAt`(그 가운데 가장 먼저 확정한 시각) |

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1633014",
  "eventType": "EV-COM-01",
  "schemaVersion": 1,
  "occurredAt": "2026-12-19T15:50:00+09:00",
  "tenantId": "001",
  "payload": {
    "alertType": "RNT_FEE_APPLY_DELAY",
    "target": "ROOT",
    "occurredAt": "2026-12-19T15:50:00+09:00",
    "validUntil": "2026-12-20T15:50:00+09:00",
    "priority": "URGENT",
    "causeId": "RNT_FEE_APPLY_DELAY:001:2026-12-19T15:50:00+09:00",
    "businessId": "001",
    "params": {
      "tenantId": "001",
      "pendingCount": 12,
      "oldestConfirmedAt": "2026-12-19T15:18:00+09:00"
    }
  }
}
```

## 5. 받는 이벤트

payload는 발행 서비스의 문서가 원본입니다. 여기에는 rental이 쓰는 항목과 처리만 적습니다. 필드 이름은 발행 서비스 API 명세서 4장의 것이고, 사본 컬럼과의 대응은 3.29에 있습니다. EV-POL-01과 EV-POL-03은 한 토픽으로 오므로 봉투의 `eventType`으로 가립니다. rental은 공통 `processed_event` 테이블을 쓰지 않고 업무 번호·버전·차수로 중복과 순서를 가립니다(Rent ERD 5장). 처리에 계속 실패하면 공통 규격 4장의 재시도 뒤 DLQ로 보냅니다. DLQ의 알림은 인프라 경보가 맡고 rental은 EV-COM-01을 따로 보내지 않습니다(D-RNT-139).

### 지역 rental(소비자 그룹 `rental-{지자체 번호}`)

| 이벤트·원본 링크 | 발행 서비스 | 사용하는 필드 | 중복·순서 판정 | 처리 기능·누락 복구 |
|---|---|---|---|---|
| EV-BIL-01 요금 처리 결과 · [Billing API 명세서 4.1](../billing/Billing_API명세서.md) `central.billing.charge-processed` | billing(중앙) | `rentalId`, `revision`(rental의 `feeRevision`), `result`(`APPLIED`, `REJECTED`. `rental_fee.billing_result`에 그대로 저장하고 `SUPERSEDED`는 rental이 붙임), `rejectReason`(`TENANT_MISMATCH`, `NOT_THEFT_CHARGE`, `AMOUNT_INCREASED`, `REFUND_OVER_PAID`. 이상 건 근거에 그대로 남김), `processedAt`. 봉투의 `tenantId`가 자기 지자체인 것만 처리 | `rental_fee`의 대여 번호 + 차수에 처리 결과가 비어 있을 때만 기록. 같은 결과가 다시 오면 표시를 되돌리거나 이상 건을 다시 만들지 않음(E2). 모르는 대여 번호이거나 그 대여에 없는 차수면 이상 건 `UNKNOWN_RENTAL`만 남김(E1, D-RNT-233) | F-RNT-22 요금 처리 결과 반영. 반영 완료면 받은 차수 이하의 다시 보내기를 멈추고, 최종 거절이면 그 차수만 멈추고 이상 건 `FEE_REJECTED`. 누락: 10분 뒤부터 EV-RNT-02를 다시 보냄(E3), 막힌 이용자가 다시 시도하면 바로(F-RNT-01 E1) |
| EV-BIK-01 자전거 자산 변경 · [Bike API 명세서](../bike/Bike_API명세서.md) `{tenantId}.bike.asset-changed`, `-bulk` | 같은 지역 bike | `bikeNo`, `tenantId`, `bikeVersion`, `operationStatus`, `currentPublicKey`(비어 오면 사본의 현재 키를 지움, D-RNT-105), `previousPublicKey`, `previousKeyExpiresAt`(D-RNT-146), `reasons[].reasonType`·`basisId`·`appliedSeq`·`active` | `bikeVersion`이 사본보다 클 때만 반영(D-RNT-103). 두 토픽의 순서도 버전으로 가림 | F-RNT-26 사본 갱신·대조. 이용 정보가 없는 자전거면 미배치로 만듦. `appliedSeq` 이하의 요청한 사용 제한을 지움(미회수 전환은 근거 번호별). 대여 가능 수가 바뀌면 EV-RNT-05. 누락: 하루 1회 대조(API-BIK-16·17), 막힌 한 건은 바로 |
| EV-STN-01 대여소 변경 · [Station API 명세서](../station/Station_API명세서.md) `{tenantId}.station.station-changed`, `-bulk` | 같은 지역 station | `stationId`, `tenantId`, `stationVersion`, `latitude`, `longitude`, `status`, `beaconIds[]` | `stationVersion`이 사본보다 클 때만 반영. 같은 버전의 좌표와 비콘 목록을 함께 바꿈 | F-RNT-26 사본 갱신·대조. 비콘이 다른 대여소에서 옮겨지면 반영한 뒤 API-STN-17로 확인(D-RNT-180). 누락: 하루 1회 대조(API-STN-15·16), 거치를 거절했거나 반납이 막힌 대여소, 사본에 없는 신고의 잠근 대여소, 반납 보정의 반납 대여소, 위치 정정의 대여소 하나는 바로 |
| [EV-POL-01 지자체 운영 정책 버전 전달](../policy/Policy_API명세서.md#ev-pol-01) · `central.policy.local-policy-changed` | policy(중앙) | `tenantId`, `changeNo`, `changeAction`(`REGISTER`, `RECALCULATE`, `REPLACE`), `versionId`, `effectiveAt`, `chargeUnitMinutes`·`unitFee`·`graceMinutes`(함께 null일 수 있음), `feeCap`, `theftHours`, `lossHours`. 봉투의 `tenantId`가 자기 지자체인 것만 | `changeNo`가 `policy_sync.last_change_seq` + 1일 때 반영. 같거나 작으면 버림. 건너뛰었으면 API-POL-19로 통째로 바꿈. 같은 `versionId`가 더 큰 `changeNo`로 다시 오면(`RECALCULATE`) 그 버전의 행을 받은 값으로 바꿈 | F-RNT-26 사본 갱신·대조. 시행 예정 버전도 미리 저장. 누락: 1시간마다(안) [API-POL-18](../policy/Policy_API명세서.md#api-pol-18)로 대조하고 [API-POL-19](../policy/Policy_API명세서.md#api-pol-19)로 복구, 현재 버전이나 그 버전의 도난 기준이 없어 대여를 거절했으면 바로 |
| [EV-POL-03 지자체 정책 예약 취소](../policy/Policy_API명세서.md#ev-pol-03) · `central.policy.local-policy-changed` | policy(중앙) | `tenantId`, `changeNo`, `changeAction`(`CANCEL`, `REPLACE`, `TERMINATE`), `versionId`. 봉투의 `tenantId`가 자기 지자체인 것만 | 위와 같음 | F-RNT-26 사본 갱신·대조. `versionId`의 버전만 사본에서 뺌. `TERMINATE`(운영 종료)는 시행 시각이 이미 지난 버전이어도 시행 여부와 무관하게 뺌. 이미 확정한 요금은 다시 계산하지 않음. 진행 중인 대여의 요금 확정에도 지장이 없음(요금 항목은 대여 시작 때 `rental` 행에 복사해 고정하고 확정 때 사본을 다시 읽지 않음. R-RNT-10, D-RNT-93, Rent ERD 3.28·6장). 누락 복구도 같음 |
| [EV-TNT-02 지자체 상태 변경](../tenant/Tenant_API명세서.md#ev-tnt-02) · `central.tenant.status-changed` | tenant(중앙) | `tenantId`, `changeType`(`SCHEDULE`, `REPLACE`, `CANCEL`, `APPLY`), `changeNo`, `appliedNo`, `appliedAt`, `operationStatus`(`REGISTERED`, `READY`, `ACTIVE`, `PAUSED`, `ENDED`), `flags.isRentalAllowed`, `reservation`(`reservationNo`, `targetStatus`, `effectiveAt`, `flags.isRentalAllowed`. 없으면 null), `closedReservationNo`(확인·기록용. 반영 조건이 아님). 봉투의 `tenantId`가 자기 지자체인 것만 | 예정은 `changeNo`가 사본의 `latest_change_no`보다 클 때만, 현재 상태는 `APPLY`의 `appliedNo`가 사본의 `applied_no`보다 클 때만 따로 반영. 다음 예정보다 늦게 온 `APPLY`는 현재 상태만 바꾸고 예정은 둠(E6). 둘 다 아니면 사본을 두고 저장 회신만 다시 보냄(E1). `APPLY`가 예정보다 먼저 와도 그대로 반영(E4) | F-RNT-28 지자체 상태 변경 반영. 저장한 트랜잭션에서 EV-RNT-13. 현재 상태와 판정값은 `APPLY`일 때만 바꾸고 나머지는 예정만 `reservation`으로 통째로 바꿈(null이면 지움). `APPLY`로 운영 중지·종료가 되면 EV-RNT-07 `TENANT_STOPPED`. 누락: tenant가 회신이 없는 번호를 다시 보냄, 하루 1회 [API-TNT-29](../tenant/Tenant_API명세서.md#api-tnt-29)로 대조, 적용 시각 5분(안) 뒤 한 번 물음 |
| [EV-ACC-04 탈퇴 확정](../account/Account_API명세서.md#ev-acc-04) · `central.account.withdrawal-confirmed` | account(중앙) | `userId`, `withdrawalRequestId`, `confirmedAt` | 회원 번호 + 탈퇴 요청 번호(`pk_withdrawal_done`). 다시 와도 한 번 | F-RNT-27 탈퇴 잠금(탈퇴 확정 반영 2단계). 그 회원의 대여 요청·대여·이관 대여·신고 자료에서 본인 조회 연결을 끊고 대여 시도권 등 불필요한 개인정보를 지움(D-RNT-206). 그 뒤의 이관 대여 저장은 `WITHDRAWN`으로 거절. 누락: 공통 재시도와 DLQ 재처리 |

### 중앙 rental(소비자 그룹 `rental-central`)

| 이벤트·원본 링크 | 발행 서비스 | 사용하는 필드 | 중복·순서 판정 | 처리 기능·누락 복구 |
|---|---|---|---|---|
| [EV-RNT-11](#ev-rnt-11) 이용자 선점 자리 해제 | 지역 rental | `userId`, `tenantId`(봉투), `rentRequestId`, `releaseReason`, `slotSeq`, `feeRevision`, `feeAmount` | `pk_slot_release`(대여 요청 번호 + 자리 차수). 같은 해제가 다시 와도 결과가 같음. 해제보다 뒤 차수로 다시 잡은 자리는 비우지 않음(E9) | F-RNT-33 쓰임 4. 그 번호가 자리에 있으면 비움. 없으면 자리는 두고 해제한 번호로 기록(E4). 차수 1·0원 초과·미반영이면 반영 대기 요금 등록(반영한 차수가 이미 있으면 두지 않음, E5). 탈퇴가 확정된 이용자면 기록도 등록도 하지 않음(D-RNT-206). 누락: 막힌 이용자가 다시 시도할 때 지역 rental이 다시 보냄(D-RNT-132) |
| [EV-RNT-02](#ev-rnt-02) 요금 확정·정정 | 지역 rental | `rentalId`, `userId`(탈퇴 확정으로 회원 번호를 지운 대여는 null), `feeRevision`, `amount`, `endReason`, `endedAt`, `returnStationId` | 대여 번호별 더 큰 차수만 반영 | F-RNT-33 쓰임 5(차수 1이고 0원 초과이며 반영 전이면 반영 대기 요금. `userId`가 null이거나 탈퇴가 확정된 이용자면 두지 않음. 차수 2 이상은 새로 두지도 바꾸지도 않음), F-RNT-34 2단계(중앙 이용 내역의 요금·종료 사유·종료 시각·반납 대여소). 대여 종료보다 먼저 오면 요금만 적어 두고 합침(E2). 누락: 지역 rental의 다시 보내기(F-RNT-22 E3) |
| [EV-RNT-03](#ev-rnt-03) 대여 종료 | 지역 rental | `rentalId`, `userId`, `tenantId`(봉투), `bikeNo`, `startedAt`, `dueAt`, `endedAt`, `rentStationId`, `returnStationId`, `endReason`, `isCorrection` | `pk_ride_history`(대여 번호). 같은 대여 번호가 다시 오면 무시(E1). 정정 표시가 붙은 것은 요금 확정·정정(EV-RNT-02)으로 반영하므로 새로 만들지 않음 | F-RNT-34 1단계. 요금 확정이 먼저 왔으면 그 종료 사유·종료 시각·반납 대여소를 유지(E2). 탈퇴가 확정된 이용자의 건은 회원 번호 없이 저장하고 연결을 끊은 시각을 남김(E3, D-RNT-206). 누락: 공통 재시도와 DLQ 재처리, 철거 전에는 API-RNT-52의 보존에서 채움 |
| [EV-RNT-12](#ev-rnt-12) 이관 대여 저장 | 지역 rental | `historyId`, `userId`, `tenantId`(봉투), `bikeNo`, 대여소, 시각, `endReason`, `legacyFee`, `legacyFeeUnit` | `pk_ride_history`(이력 번호) | F-RNT-34 3단계. 구분 표시 없이 한 건을 만듦. 탈퇴 확정 뒤에 온 것은 넣지 않음(E3). 누락: 위와 같음 |
| EV-BIL-01 요금 처리 결과 · [Billing API 명세서 4.1](../billing/Billing_API명세서.md) `central.billing.charge-processed` | billing(중앙) | `rentalId`, `tenantId`(봉투), `revision`, `result` | 대여 번호별 반영 차수 비교 | F-RNT-33 쓰임 6. 반영 완료면 어느 차수든 그 대여의 반영 대기 요금을 풀고 반영 차수를 기록. 최종 거절은 풀지도 걸지도 않음. 모르는 대여 번호는 반영한 차수만 기록(E6). 누락: 지역 rental이 EV-RNT-02를 다시 보내면 billing이 결과를 다시 알림(Billing F-BIL-17 대여 요금 확정과 미납 등록) |
| [EV-ACC-03 탈퇴 취소](../account/Account_API명세서.md#ev-acc-03) · `central.account.withdrawal-canceled` | account(중앙) | `userId`, `withdrawalRequestId` | 기록된 탈퇴 요청 번호와 같을 때만 해제. 잠금보다 먼저 와도 해제된 요청 번호로 기록. 이미 해제됐거나 확정된 번호면 무시 | F-RNT-27 탈퇴 잠금(해제). 누락: 공통 재시도와 DLQ 재처리 |
| [EV-ACC-04 탈퇴 확정](../account/Account_API명세서.md#ev-acc-04) · `central.account.withdrawal-confirmed` | account(중앙) | `userId`, `withdrawalRequestId`, `confirmedAt` | 회원 번호 + 탈퇴 요청 번호. `withdrawal_lock.status`가 `LOCKED`일 때만 `CONFIRMED`로. 이미 `CONFIRMED`면 무시하고, 행이 없거나 `RELEASED`면 오류로 처리해 재시도 뒤 DLQ로 보냄(D-RNT-207) | F-RNT-27 탈퇴 잠금(탈퇴 완료: 잠금을 보존 기간까지 유지), F-RNT-34 E3(중앙 이용 내역과 보존 상세의 본인 조회 연결을 끊음). 그 뒤 도착한 이벤트나 철거 전 복사로 개인 내역을 다시 만들지 않음. 동시에 와도 같도록 회원마다 차례로 처리(ERD 3.40, D-RNT-202) |

## 6. 오류 코드

### 6.1 HTTP 오류 코드

본문은 공통 규격 6장의 `{ "code", "message", "requestId" }`입니다. Gateway가 답하는 `GWY_*` 코드(세션, 역할, 없는 지자체 404, 철거된 지자체 410, 사전 조회 한도 429)는 [Gateway 기능명세서](../gateway/Gateway_기능명세서.md)가 원본입니다.

| 코드 | HTTP | 시민·호출자 안내 | API·예외 | 재시도 |
|---|---|---|---|---|
| RNT_INVALID_REQUEST | 400 | 입력값을 확인해 주세요 | 모든 API · 입력 검증 | 고친 뒤 |
| RNT_PERIOD_TOO_LONG | 400 | 한 번에 1년까지 조회할 수 있습니다 | API-RNT-24 · F-RNT-11 E1 | 기간을 줄여서 |
| RNT_TOO_MANY_ITEMS | 400 | 번호는 한 번에 100개(안)까지입니다 | API-RNT-45 · F-RNT-35 저장 결과 조회 | 나눠서 |
| RNT_DEVICE_RESPONSE_INVALID | 400 | 자전거 응답을 확인하지 못했습니다. 다시 시도해 주세요 | API-RNT-03 · F-RNT-01 E9 / API-RNT-08 · F-RNT-04 E6 | `attemptDeadlineAt` 전이면, 첫 승인과 API-RNT-08은 같은 허가 토큰으로 단말 응답을 다시 받아. 대여를 다시 승인한 것이면 허가 토큰을 다시 받아(API-RNT-02) |
| RNT_DEVICE_SIGNATURE_INVALID | 401 | 단말 서명이 맞지 않습니다 | API-RNT-11·12 · F-RNT-16 E1 | 안 함. 단말은 주기대로 다시 보냄 |
| RNT_INTERNAL_AUTH_REQUIRED | 401 | 내부 호출 인증이 필요합니다 | 내부 API 전체 · 1.2 | 인증 값을 고친 뒤 |
| RNT_ACCESS_DENIED | 403 | 권한이 없습니다 | API-RNT-13~22·26·27 · R-RNT-13, F-RNT-12 E1, F-RNT-14 E1, F-RNT-15 / 내부 API의 허용하지 않은 호출 서비스 · 1.2 | 안 함. 내부 API는 호출 설정을 고친 뒤 같은 번호로(1.2) |
| RNT_TENANT_MISMATCH | 403 | 이 지역의 자전거·대여가 아닙니다 | API-RNT-01~04·06 · 1.2 / API-RNT-10 · D-RNT-164 / API-RNT-32 · F-RNT-25 E5 / API-RNT-44·45 · F-RNT-35 E2 / 내부 API의 다른 지자체 · 1.2 | 안 함 |
| RNT_NOT_OWNER | 403 | 본인의 대여 요청이 아닙니다 | API-RNT-05 · F-RNT-17 E2 | 안 함 |
| RNT_BIKE_NOT_FOUND | 404 | 자전거 번호를 다시 확인해 주세요 | API-RNT-01 · F-RNT-01 E2 / API-RNT-04·11·12 · F-RNT-16 E2 / API-RNT-16 · F-RNT-13 E1 / API-RNT-22 | 사본을 맞춘 뒤 다시 시도 가능 |
| RNT_RENT_REQUEST_NOT_FOUND | 404 | 대여 요청을 찾을 수 없습니다. QR부터 다시 해 주세요 | API-RNT-02·03·21 · 입력 검증 / API-RNT-46 · F-RNT-33 E7 | 안 함 |
| RNT_RENTAL_NOT_FOUND | 404 | 대여를 찾을 수 없습니다 | API-RNT-07·14 · 입력 검증 | 안 함 |
| RNT_UNLOCK_REQUEST_NOT_FOUND | 404 | 임시잠금 해제 요청을 찾을 수 없습니다 | API-RNT-08 | 시도권부터 다시(API-RNT-07) |
| RNT_RIDE_NOT_FOUND | 404 | 이용 내역을 찾을 수 없습니다 | API-RNT-10·25·27 · F-RNT-11 3단계 / API-RNT-10·25 · F-RNT-11 E3 | 안 함 |
| RNT_ANOMALY_NOT_FOUND | 404 | 이상 건을 찾을 수 없습니다 | API-RNT-19·20 | 안 함 |
| RNT_REPORT_NOT_FOUND | 404 | 신고를 찾을 수 없습니다 | API-RNT-30 | 안 함 |
| RNT_STATION_NOT_FOUND | 404 | 대여소를 찾을 수 없습니다 | API-RNT-22 | 안 함 |
| RNT_SLOT_REQUEST_IN_PROGRESS | 409 | 결과 확인 중인 대여 요청이 있습니다. 안 풀렸으면 신고해 주세요 | API-RNT-01·03 · F-RNT-01 E1·E8(R-RNT-01 1번) | 결과가 정해진 뒤 |
| RNT_SLOT_RENTAL_IN_PROGRESS | 409 | 이용 중인 대여가 있습니다. 먼저 반납해 주세요 | API-RNT-01·03 · F-RNT-01 E1·E8(R-RNT-01 1번) | 반납 뒤 |
| RNT_SLOT_OCCUPIED_OTHER_TENANT | 409 | 다른 지역에서 진행 중인 대여가 있습니다 | API-RNT-01·03 · F-RNT-01 E1·E8(R-RNT-01 1번) | 그 대여가 끝난 뒤 |
| RNT_RETURN_PROCESSING | 409 | 이전 대여를 정리하고 있습니다. 잠시 후 다시 시도해 주세요 | API-RNT-01 · F-RNT-01 E1(D-RNT-131)<br>API-RNT-03 · F-RNT-01 E8(D-RNT-219) | 잠시 후 |
| RNT_WITHDRAWAL_IN_PROGRESS | 409 | 탈퇴 처리 중에는 대여할 수 없습니다 | API-RNT-01·03 · F-RNT-01 E1·E8(R-RNT-01 1번) | 안 함 |
| RNT_FEE_PENDING | 409 | 요금 반영 대기 중입니다. 잠시 후 다시 시도해 주세요 | API-RNT-01·03 · F-RNT-01 E1·E8(R-RNT-01 2번) | 잠시 후 |
| RNT_BIKE_NOT_AVAILABLE | 409 | 대여할 수 없는 자전거입니다. 다른 자전거를 이용해 주세요 | API-RNT-01·03 · F-RNT-01 E1·E5(R-RNT-01 3번) | 다른 자전거로 |
| RNT_BIKE_DEVICE_CHECK | 409 | 단말 확인이 필요한 자전거입니다. 다른 자전거를 이용해 주세요 | API-RNT-01 · F-RNT-01 E1(R-RNT-01 3번) | 다른 자전거로 |
| RNT_BIKE_DEVICE_NOT_LINKED | 409 | 대여할 수 없는 자전거입니다. 다른 자전거를 이용해 주세요 | API-RNT-01 · F-RNT-01 E2 | 다른 자전거로 |
| RNT_TENANT_NOT_RENTABLE | 409 | 지금은 대여할 수 없는 지역입니다 | API-RNT-01·03 · F-RNT-01 E1·E5(R-RNT-01 4번) | 안 함 |
| RNT_POLICY_NOT_READY | 409 | 운영 정책 확인 중입니다. 잠시 후 다시 시도해 주세요 | API-RNT-01·03 · F-RNT-01 E1·E5(R-RNT-01 5번) | 잠시 후 |
| RNT_UNPAID_EXISTS | 409 | 미납 요금이 있어 대여가 제한됩니다. 납부 화면으로 이동합니다 | API-RNT-01·03 · F-RNT-01 E1·E8(R-RNT-01 6번) | 납부 뒤 |
| RNT_PASS_REQUIRED | 409 | 이용권이 없거나 만료됐습니다. 구매 화면으로 이동합니다 | API-RNT-01·03 · F-RNT-01 E1·E8(R-RNT-01 7번) | 구매 뒤 |
| RNT_PASS_REFUNDING | 409 | 환불 중인 이용권입니다 | API-RNT-01·03 · F-RNT-01 E1·E8(R-RNT-01 7번) | 환불이 끝난 뒤 |
| RNT_TICKET_EXPIRED | 409 | 시간이 지났습니다. QR부터 다시 해 주세요 | API-RNT-03 · F-RNT-01 E5 | QR부터 |
| RNT_ATTEMPT_CLOSED | 409 | 이 요청으로는 더 시도할 수 없습니다. 결과를 확인해 주세요 | API-RNT-02·03 · F-RNT-01 E5·E10·E11·P1 / API-RNT-08 · F-RNT-04 E2·E7 | 대여는 결과 확인(API-RNT-06)에서 대여 확정이 아니면 QR부터. 임시잠금 해제는 API-RNT-09로 확인 |
| RNT_BIKE_TAKEN | 409 | 다른 이용자가 먼저 대여했습니다. 다른 자전거를 이용해 주세요 | API-RNT-03 · F-RNT-01 E6 | 다른 자전거로 |
| RNT_UNAUTHORIZED_OPEN | 409 | 대여할 수 없는 자전거입니다. 다른 자전거를 이용해 주세요 | API-RNT-03 · F-RNT-01 E7 | 다른 자전거로 |
| RNT_NOT_TEMP_LOCKED | 409 | 임시잠금 상태가 아닙니다. 반납 확인을 눌러 주세요 | API-RNT-07·08 · F-RNT-04 E1 | 상태 확인 뒤 |
| RNT_RENTAL_ENDED | 409 | 이미 종료된 대여입니다 | API-RNT-07 · F-RNT-04 E1·E8 / API-RNT-08 · F-RNT-04 E8 | 안 함 |
| RNT_ANOMALY_ALREADY_CLOSED | 409 | 이미 닫힌 건입니다 | API-RNT-19 · F-RNT-15 | 안 함 |
| RNT_ANOMALY_NOT_CLOSABLE | 409 | 정해진 절차로만 닫을 수 있는 건입니다 | API-RNT-19 · F-RNT-15 요금 항목 없음 처리 | 안 함 |
| RNT_POLICY_VERSION_INVALID | 409 | 요금 항목을 확인할 수 없거나 아직 시행 전인 정책 버전입니다 | API-RNT-20 · F-RNT-15 요금 항목 없음 처리 2단계 | 다른 버전으로 |
| RNT_REQUEST_ALREADY_DECIDED | 409 | 이미 결과가 정해진 대여 요청입니다 | API-RNT-21 · F-RNT-08 E1 | 안 함 |
| RNT_SLOT_OCCUPIED_BY_OTHER | 409 | 이용자가 다른 대여를 하고 있거나 탈퇴해 대여 확정을 할 수 없습니다 | API-RNT-21 · F-RNT-08 E2 | 실패 확정으로, 또는 자리가 빈 뒤 |
| RNT_REQUEST_NOT_CONFIRMABLE | 409 | 열림 기록을 이상 건으로 남긴 대여 요청이라 대여로 확정할 수 없습니다. 실패로 확정해 주세요 | API-RNT-21 · F-RNT-08 E3 | 실패 확정으로 |
| RNT_BIKE_NOT_UNRECOVERED | 409 | 미회수 자전거가 아닙니다 | API-RNT-22 · F-RNT-09 E1 | 안 함 |
| RNT_TENANT_ENDED | 409 | 운영 종료한 지자체에서는 할 수 없습니다 | API-RNT-22 · F-RNT-09 사전 조건 | 안 함 |
| RNT_DETAIL_NOT_SWITCHED | 409 | 상세를 지금 볼 수 없습니다. 잠시 후 다시 시도해 주세요 | API-RNT-25~27 · F-RNT-11 E2, F-RNT-34 철거 전 5단계 | 잠시 후 목록을 다시 읽어 `detailSource`대로. 지역 rental을 배포한 적이 없다고 따로 확인된 지자체는 계속 이 코드로 답하므로 다시 시도하지 않음(D-RNT-163) |
| RNT_REQUEST_CONFLICT | 409 | 같은 번호로 다른 내용이 왔습니다 | API-RNT-28~38 · 1.2 / API-RNT-44 · F-RNT-35 E1 / API-RNT-53 · F-RNT-34 철거 전 3단계 | 안 함. API-RNT-53은 검증 차수를 하나 올려 처음 묶음부터 |
| RNT_HANDOVER_NOT_READY | 409 | 이미 기록한 검증과 종료 적용 번호가 다릅니다 | API-RNT-52·53 · F-RNT-34 철거 전 1단계 | 안 함. 담당자가 번호와 환경을 확인 |
| RNT_HANDOVER_SWITCHED | 409 | 이미 조회를 전환했습니다 | API-RNT-52~54 · F-RNT-34 철거 전 5단계 | 전환을 되돌린 뒤 |
| RNT_HANDOVER_NOT_VERIFIED | 409 | 통과한 검증이 없습니다 | API-RNT-54 · F-RNT-34 철거 전 5단계 | 재검증 뒤 |
| RNT_DEPENDENCY_UNAVAILABLE | 503 | 잠시 후 다시 시도해 주세요 | API-RNT-01 · F-RNT-01 E3 / API-RNT-03 · F-RNT-01 E8 / API-RNT-21 | 잠시 후(API-RNT-03은 QR부터) |
| RNT_TEMPORARILY_UNAVAILABLE | 503 | 잠시 후 다시 시도해 주세요 | API-RNT-02 · R-RNT-03 / API-RNT-23 · F-RNT-10 E2, F-RNT-02 E2 / API-RNT-39 · F-RNT-31 E1 / API-RNT-40~42 · F-RNT-32 E1 | 잠시 후. API-RNT-02는 이미 받은 허가 토큰으로 승인(API-RNT-03)을 다시 요청. 내부 호출은 다음 회차 |

### 6.2 정상 응답의 거절 사유(`rejectCode`)

내부 반영 API는 업무 거절을 200의 `result = REJECTED`와 `rejectCode`로 답합니다(3장 머리말).

| `rejectCode` | 뜻 | API·예외 | 확정 결과 |
|---|---|---|---|
| REPORT_PERIOD_EXPIRED | 신고 가능 기간이 지남 | API-RNT-28 · F-RNT-05 E2 / API-RNT-29 · F-RNT-06 E2 | 예 |
| RENTAL_ENDED | 이미 종료된 대여 | API-RNT-28 · F-RNT-05 E3 / API-RNT-29 · F-RNT-06 E3 / API-RNT-30 · F-RNT-07 E4 / API-RNT-31 · F-RNT-21 E1 | 예 |
| RENTAL_IN_USE | 지금 대여 중이라 보정할 수 없음(신고한 뒤 다시 탔거나 필요한 현장 확인 시각이 없음) | API-RNT-30 · F-RNT-07 E5 | 예 |
| REQUEST_PENDING | 대여 요청이 아직 해제 대기 | API-RNT-30 · F-RNT-07 E6 | 예 |
| REQUEST_FAILED | 실패로 끝난 대여 요청 | API-RNT-30 · F-RNT-07 E7 | 예 |
| NOT_OWNER | 신고자가 이용자가 아님 | API-RNT-28 · F-RNT-05 E4 / API-RNT-29 · F-RNT-06 E4 / API-RNT-31 · F-RNT-21 E3 | 예 |
| TARGET_NOT_FOUND | 그 지자체에 없는 대여 요청·대여 | API-RNT-28·29·31 · 입력 검증 | 예 |
| ALREADY_RESOLVED | 다른 결정 이력 번호로 이미 처리된 신고 | API-RNT-30 · F-RNT-07 E1 | 예 |
| RESOLUTION_NOT_ALLOWED | 처리 방식이 신고 종류나 지금의 대여 상태와 맞지 않음(신고 뒤에 다시 탄 대여의 요금 없이 종료 포함) | API-RNT-30 · F-RNT-07 E2 | 예 |
| STATION_NOT_FOUND | 대여소 사본에 없는 대여소 | API-RNT-30 · F-RNT-07 E8 / API-RNT-33 · F-RNT-25 E4 | 예 |
| BIKE_NOT_REGISTERED | 사본에 없는 자전거 | API-RNT-32 · F-RNT-25 E3 / API-RNT-33 · F-RNT-25 E2 / API-RNT-34~38 · F-RNT-24 E10 | 예 |
| STATE_MISMATCH | 이용 상태가 조건에 맞지 않거나 기준 시각 뒤에 바뀜 | API-RNT-33 · F-RNT-25 E1 / API-RNT-34·35 · F-RNT-24 E2 / API-RNT-36 · F-RNT-24 E6 | 예 |
| OTHER_TENANT | 다른 지자체의 자전거·대여소 | API-RNT-33 · F-RNT-25 E2 | 예 |
| NOT_TASK_BIKE | 이 작업 자전거가 아님 | API-RNT-34~37 · F-RNT-24 E1 | 예 |
| STATION_OTHER_TENANT | 거치 대여소가 다른 지자체 | API-RNT-34 · F-RNT-24 E3 | 예 |
| STATION_NOT_OPERATING | 거치 대여소가 운영이 아님 | API-RNT-34 · F-RNT-24 E3 | 예 |
| INSPECTION | 점검 자전거 | API-RNT-34 · F-RNT-24 E8 | 예 |
| DEVICE_UNLINKED | 단말 미연결 | API-RNT-34 · F-RNT-24 E9 | 예 |
| CONFLICT | 요청을 차례로 판정하지 못한 때를 위해 남겨 둔 값 | API-RNT-34~36·38 · 3장 머리말 | API-RNT-34~36은 예, API-RNT-38은 아니오 |
| KEY_PENDING | 공개키 미반영 | API-RNT-38 · F-RNT-24 E4 | 아니오 |
| LIMIT_PENDING | 요청한 사용 제한이 남음 | API-RNT-38 · F-RNT-24 E4 | 아니오 |
| NOT_IN_MAINTENANCE | 정비 중이 아님 | API-RNT-38 · F-RNT-24 E2·E7 | 예 |
| SLOT_OCCUPIED | 자리에 다른 대여 요청·대여가 있음 | API-RNT-48 · F-RNT-33 E1 / API-RNT-49 · F-RNT-33 E3 | 예 |
| WITHDRAW_LOCKED | 탈퇴 잠금 | API-RNT-48 · F-RNT-33 E1 / API-RNT-49 · F-RNT-33 E3 | 예 |
| FEE_PENDING | 반영 대기 요금이 있음 | API-RNT-48 · F-RNT-33 E1 / API-RNT-51 · F-RNT-27 E1 | API-RNT-48은 예, API-RNT-51은 아니오 |
| ALREADY_RELEASED | 이미 해제한 번호. API-RNT-51에서는 나중에 접수한 다른 탈퇴 요청이 이미 기록된 요청도 포함(D-RNT-205) | API-RNT-48 · F-RNT-33 E2 / API-RNT-49 · F-RNT-33 E8 / API-RNT-51 · F-RNT-27 E2 | 예 |
| RENTAL_IN_PROGRESS | 진행 중 대여 요청이나 대여가 있음(D-RNT-204) | API-RNT-51 · F-RNT-27 E1 | 아니오 |

### 6.3 오류 응답을 만들지 않는 예외 흐름

기능명세서의 예외 흐름 가운데 HTTP 오류가 아닌 것입니다.

| 예외 흐름 | 답하는 방식 |
|---|---|
| F-RNT-01 A2(이미 열림), A5(이전 대여가 끝나지 않은 자전거) | API-RNT-03 `result = CONFIRMED`, API-RNT-01 `result = STATUS_CHECK` |
| F-RNT-01 E12(승인에 함께 보낸 봉인된 기록의 확정을 미룸) | API-RNT-03의 답에는 나타나지 않음. 앱이 같은 기록을 API-RNT-04로 보내 접수 결과를 받음 |
| S1 E1·E2(단말 응답 없음·서명 불일치) | 앱이 다음 후보로 다시 시도. 모든 후보가 틀리면 API-RNT-05 |
| S2 E1(서버에 연결되지 않음) | 앱이 보관했다가 API-RNT-04를 다시 보냄 |
| S2 E2(서명·소속 오류), E3(이미 처리한 사건), E4(늦게 온 앞 사건) | API-RNT-04 증거별 `result`(`DISCARDED`, `ACCEPTED`) |
| S2 E5(승인하지 않은 단말의 응답에 해제 실행 기록이 없음) | API-RNT-04 증거별 `result`는 `ACCEPTED`, 대여 요청은 해제 대기 그대로 |
| S2 E6(센서 오류나 열림 증거를 이미 받았는데 뒤의 단말 응답에 해제 실행 기록이 없거나 실행만 있고 잠김) | API-RNT-04 증거별 `result`는 `ACCEPTED`, 대여 요청은 해제 대기 그대로 |
| S2 E7(자리 다시 잡기의 응답을 받지 못했거나, 이미 해제한 번호라고 답했는데 대여 요청은 그대로임) | API-RNT-04 증거별 `result`는 `DEFERRED`, 대여 요청은 지금 상태 그대로. 그 뒤의 처리는 F-RNT-16 E6과 같음 |
| S2 E8(신고로 자리를 비운 해제 대기 요청의 열림 증거인데 자리가 참) | API-RNT-04 증거별 `result`는 `ACCEPTED`, 대여 요청은 해제 대기 그대로. 이상 건(`OPEN_AFTER_FAIL`)과 EV-RNT-11. 잠금 결과는 기록만 |
| S2 E9(중앙의 답을 기다리는 사이 대여 요청이 바뀜) | 한 번 다시 판정한 결과로 답함. 또 바뀌었으면 API-RNT-04 증거별 `result`는 `DEFERRED` |
| S3 E1(요금 항목 없음) | 응답 없음. 이상 건 `NO_FEE_ITEMS`, API-RNT-14 `isFeePending`, API-RNT-20으로 확정 |
| S4 E1(정정의 처리 결과가 오지 않음) | 응답 없음. EV-RNT-02 다시 보내기(F-RNT-22 E3) |
| F-RNT-02 E1, F-RNT-10 E1·E3 | API-RNT-06·09·23의 `data: null` |
| F-RNT-02 E2, F-RNT-10 E2 | 앱이 앱에 남은 지자체와 번호로 API-RNT-06·09를 부름 |
| F-RNT-03 E1(잠금 미완료), E2·E3(반납 불가 + 이상 건), E4(종료된 대여의 잠금), E5(보조 반납 확인 실패), E6(GPS 부족) | API-RNT-04의 `isLockIncomplete`·`returnDenyReason`, EV-RNT-07 `LOCK_INCOMPLETE`·`RETURN_DENIED`, 이상 건(E4는 `LOCK_AFTER_END`) |
| F-RNT-04 E3(센서 오류), E4(종료된 대여의 세션 키로 열림), E5(예비 경로로도 풀리지 않음) | API-RNT-04의 증거 판정에서 이상 건(`SENSOR_ERROR`, `UNLOCK_AFTER_END`). E5는 앱이 잠금 해제 실패 신고를 안내 |
| F-RNT-05 E1, F-RNT-06 E1 | API-RNT-28·29 `result = ALREADY_PENDING` |
| F-RNT-05 A3, E3의 늦게 도착한 신고 | API-RNT-28 `result = RECEIVED_ONLY` |
| F-RNT-07 E3 | API-RNT-30 `result = FIX_ACCEPTED` |
| F-RNT-09 E2~E4(자동 발견의 예외) | 응답 없음. 단말 상태 보고 처리 안에서 이상 건(`FOUND_OTHER_TENANT`)·기록 |
| F-RNT-16 E3(늦게 도착한 사건) | API-RNT-11·12가 정상 처리 |
| F-RNT-16 E4(승인한 뒤 교체된 단말), E5(실패 뒤 자전거의 상태나 대여소가 바뀌었거나 자리가 찬 늦은 열림) | API-RNT-11·12가 정상 처리. E4는 해제 대기 그대로, E5는 이상 건(`OPEN_AFTER_FAIL`)과 EV-RNT-11 |
| F-RNT-16 E6(자리 다시 잡기의 응답을 받지 못했거나, 이미 해제한 번호라고 답했는데 대여 요청은 그대로임) | API-RNT-11은 확인 순번을 그 앞에서 멈추고 EV-RNT-11을 보냄. 그 뒤 확정된 대여의 반납이면 어느 요청으로 확정했든 EV-RNT-07 `RETURN_DONE`의 `lockReceivedAt`은 null. 확정하지 않기로 하면 E5·E9와 같음 |
| F-RNT-16 E7(센서 오류나 열림 증거를 이미 받았는데 뒤의 상태 보고에 기록이 없음), E8(같은 센서 오류가 다시 옴) | API-RNT-11·12가 정상 처리. E7은 해제 대기 그대로, E8은 이상 건(`SENSOR_ERROR`)을 더 남기지 않음 |
| F-RNT-16 E9(신고로 자리를 비운 해제 대기 요청의 열림 증거인데 자리가 참) | API-RNT-11·12가 정상 처리하고 확인 순번에 넣음. 나머지는 S2 E8과 같음 |
| F-RNT-16 E10(중앙의 답을 기다리는 사이 대여 요청이 바뀜) | 한 번 다시 판정한 결과를 따름. 또 바뀌었으면 E6과 같이 확인 순번을 멈추되 EV-RNT-11은 보내지 않음 |
| F-RNT-17 E1 | API-RNT-05 `recheckResult = MATCH`, `isCounted = false` |
| F-RNT-17 E4~E6 | API-RNT-05 `recheckResult = MISMATCH`, `isCounted = false`. E4는 이상 건(`SIGNATURE_REPEAT`)도 남김 |
| F-RNT-17 E7 | API-RNT-05가 처음 결과를 돌려줌 |
| F-RNT-18 E1, F-RNT-20 E2·E3, F-RNT-22 E1~E3, F-RNT-26 E1~E4, F-RNT-28 E1~E6, F-RNT-30 E1·E2 | HTTP 요청이 없는 기능(1.1). 이상 건, 다시 시도, EV-COM-01 |
| F-RNT-21 E2·E4, F-RNT-24 E5 | 처음 결과를 돌려줌 / API-RNT-31 `result = CORRECTED` |
| F-RNT-33 E4~E6, F-RNT-34 E1~E3 | 이벤트 소비자의 처리(5장) |
| F-RNT-33 E7 | API-RNT-50은 202로 접수만 함. 일치하지 않으면 재전송을 요청하지 않음 |
| F-RNT-35 E3 | API-RNT-44 `outcome = HELD` |

## 7. 미정

| 질문 | 영향받는 API·이벤트 | 협의 대상 | 확정 시점 |
|---|---|---|---|
| 내부 반영 API의 거절을 200 `result = REJECTED` + `rejectCode`로 답하는 방식과 값 목록. field-ops의 제안값(`INSPECTION`, `STATION_NOT_OPERATING`, `DEVICE_UNLINKED`, `NOT_TASK_BIKE`, `STATE_MISMATCH`, `CONFLICT`)과 bike의 값(`KEY_PENDING`, `LIMIT_PENDING`, `NOT_IN_MAINTENANCE`)은 그대로 썼음 | API-RNT-28~38, 6.2 | 규성(report·field-ops API), 환우(bike API-BIK-09) | 세 서비스 API 명세서 작성 때 |
| 이용 내역·관리자 목록의 페이지 크기 20건(안)과 최대 100건, 날짜별 대여 목록 1,000건(안), 저장 결과 조회 100개(안) | API-RNT-13·15~18·24·26·41·42·45 | 앱, 환우(integration), 규성 | 부하 측정 뒤 |
| integration의 `closure_review`가 대여 이력(`RENTAL`)의 탈퇴 확정 거절(`WITHDRAWN`)을 받을 수 있게 하는 것(기능명세서 5.2, D-RNT-158) | API-RNT-44·45 | 환우(integration ERD) | Integration ERD 보완 때 |
| 철거 전 상세 보존과 인수 검증의 묶음 크기 500건(안), 인수 검증의 제한 시간 30초(안), 세 API를 다시 보내는 횟수 2번(안)과 간격 30초(안), 통과하지 못했을 때 한 번 실행에서 다시 넘기고 검증하는 횟수 1번(안). 전달 방식, 대여소 이름 보존, 권한별 조회 검증 결과의 형식은 D-RNT-162로, 원본 요약의 보관과 다시 보낼 때의 기준은 D-RNT-208·210으로 확정 | API-RNT-52~54 | 규성, 인프라팀 | 부하 측정 뒤 |
| 인수 검증에서 권한마다 조회하는 최대 100건(안). 조회 방법과 통과 조건은 D-RNT-201·202로 확정 | API-RNT-53 | 규성 | 부하 측정 뒤 |
| 알림의 발송 유효 시각. 운영 중지·종료 안내 72시간(안, billing과 같음), 운영 경보 24시간(안) | EV-RNT-07 `TENANT_STOPPED`, EV-COM-01 | 기획·운영, 한일(notification) | 발송 시험 전 |
| 중요 공지 대상 요청(Notification EV-NTF-02)에 대여 중 시민 묶음을 답하는 이벤트. 번호와 payload가 없어 이 문서에 넣지 않았음 | 4장, 5장 | 한일(notification), 규성 | 중요 공지 구현 전 |
| 중앙 관리자용 자전거 운영 상태 조회(기능명세서 5.2). API-RNT-15는 이용 상태만 주고 운영 상태는 bike에서 가져옴 | API-RNT-15 | 환우(bike) | Bike API 명세서 보완 때 |
