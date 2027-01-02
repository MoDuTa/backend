# 계정(account) 서비스 API 명세서

> [공통 규격](../공통_API·DB규격.md) 1~6장과 8장을 적용한다.
>
> 외부 API 77개 · 내부 API 14개(철거 제안 포함) · 보내는 이벤트 13개 · 받는 이벤트 1개

- 담당 · 한일 / 중앙 `central_account` · 작성일 2026-12-19 · 수정일 2026-12-28 · 시민 아이디·이관 D-ACC-61~74, 저장 보호 D-ACC-75~77, 이관 재확인·철회 D-ACC-78·79, 건별 만료·종료 결과 D-ACC-80·81, 회원별 본인 대조·첫 로그인 전환·등록 뒤 보류 D-ACC-82~84, 가입 대기·PASS 확인 D-ACC-85·86
- 기준 · [Account 기능명세서](Account_기능명세서.md) 0.6·부록 B.4 / 기준 커밋 `ec47a83` 및 12/24 회원 확인 기준 변경(#166), 12/23 전화번호 가입·소셜 연결 변경(D-ACC-12·35·57·63·68·72·74) / [Account ERD](Account_ERD.md) · [SQL](Account_ERD.sql)
- 경로 · Gateway가 외부 요청에서 `/api`를 뗀 뒤의 서비스 경로다. account는 중앙 서비스 하나(`http://account.central`)이고 지역 서비스(field-ops, integration)는 이 주소로 직접 부른다.
- 이 문서에서 정한 구현 기준 · 경로와 필드 이름, 목적별 소셜 경로(D-ACC-13), 토큰 재발급을 역할 구분 없이 한 경로로 받는 것, 증표·인증 요청·토큰을 URL이 아니라 본문으로 받는 것, 세션 종류 코드(`NORMAL`·`FIRST_CHANGE_RESTRICTED`·`READY_CHECK_PENDING`·`PROCESSING_RESTRICTED`), 탈퇴 거절 사유 범주 코드, 문자 확인 대기·가입 진행·탈퇴·중지·발급 결과를 200 응답의 상태값으로 답하는 것, 다시 요청할 수 있는 시각을 `Retry-After` 헤더로 주는 것, 발급·변경 결과 확인을 구역별 `staff-requests` 한 경로로 모은 것, 이용자 확인값의 형식, 탈퇴 확정의 지역별 계정 요청 번호를 별도 토픽으로 나눠 보내는 것(D-ACC-51), 가입·첫 로그인 절차 번호(`flowId`)를 account가 증표와 함께 발급하는 것, ERD의 `legacy_member_key`·`issue_round`를 API에서는 integration과 같은 `legacyMemberId`·`issueSeq`로 내보내는 것, 청구 운영 담당자와 account 운영 담당자의 고정 로그인 ID `billing_op_{순번}`·`account_op_{순번}`(D-ACC-55), 수동 확인 건을 `/ops/account/manual-checks` 한 자원으로 두고 재확인 실행을 탈퇴와 기사 중지 공통 경로 하나로 받는 것(D-ACC-52·53), 담당자에게 배정되지 않은 건을 404로 숨기는 것. 계약에 영향이 있는 것은 7장에 다시 적었다.

[API 목록](#1-api-목록) · [외부 API](#2-외부-api) · [내부 API](#3-내부-api) · [보내는 이벤트](#4-보내는-이벤트) · [받는 이벤트](#5-받는-이벤트) · [오류 코드 전체](#6-오류-코드-전체) · [미정](#7-미정)

## 1. API 목록

기능명세서 부록 B.4와 0.6(다른 서비스에 답하는 것)을 대조했다. 한 기능에 요청이 여럿이면 번호를 따로 붙였다. HTTP 요청이 없는 기능은 1.1에 적는다.

| 번호 | 메서드 | 경로 | 호출자 | 기능 | 멱등 키 |
|---|---|---|---|---|---|
| [API-ACC-01](#api-acc-01) | POST | /account/signups/phone-checks | 비로그인 시민 | F-ACC-01 시민 전화번호 회원가입 · 전화번호 가입 가능 확인 | 없음(조회) |
| [API-ACC-02](#api-acc-02) | POST | /account/signups/phone-challenges | 비로그인 시민 | F-ACC-01 시민 전화번호 회원가입 · 가입 문자 확인 시작 | 없음(재요청 대기 60초로 막음) |
| [API-ACC-03](#api-acc-03) | POST | /account/signups/phone-verifications | 비로그인 시민 | F-ACC-01 시민 전화번호 회원가입 · 가입 문자 확인 | 없음(번호당 한 번 사용) |
| [API-ACC-04](#api-acc-04) | POST | /account/signups/phone | 비로그인 시민 | F-ACC-01 시민 전화번호 회원가입 · 전화번호 회원가입(아이디 포함. 제출·재제출·완료 결과 조회·이관 첫 로그인 전환) | 가입 증표 |
| [API-ACC-05](#api-acc-05) | POST | /account/social/login-authorizations | 비로그인 시민 | F-ACC-02 시민 소셜 로그인 · 소셜 인가 시작(로그인) | 없음 |
| [API-ACC-06](#api-acc-06) | POST | /account/social/login-callbacks | 비로그인 시민 | F-ACC-02 시민 소셜 로그인 · 소셜 콜백 완료(로그인) | 소셜 인가 요청(한 번 사용) |
| [API-ACC-08](#api-acc-08) | POST | /account/logins/citizen | 비로그인 시민 | F-ACC-03 로그인 · 시민 로그인(아이디·비밀번호) | 없음 |
| [API-ACC-09](#api-acc-09) | POST | /account/logins/admin | 비로그인 관리자 | F-ACC-03 로그인 · 관리자 로그인 | 없음 |
| [API-ACC-10](#api-acc-10) | POST | /account/logins/driver | 비로그인 배송기사 | F-ACC-03 로그인 · 배송기사 로그인 | 없음 |
| [API-ACC-11](#api-acc-11) | POST | /account/token-refreshes | 세션이 있는 모든 역할 | F-ACC-04 토큰 재발급 | 리프레시 토큰(한 번 교체) |
| [API-ACC-12](#api-acc-12) | POST | /account/logouts | 세션이 있는 모든 역할 | F-ACC-05 로그아웃 · 현재 세션 직접 종료 | 세션 번호·버전 |
| [API-ACC-13](#api-acc-13) | POST | /account/password-resets/challenges | 비로그인 시민 | F-ACC-06 시민 비밀번호 재설정 · 재설정 문자 확인 시작 | 없음(재요청 대기 60초로 막음) |
| [API-ACC-14](#api-acc-14) | POST | /account/password-resets | 비로그인 시민 | F-ACC-06 시민 비밀번호 재설정 · 문자·이름·생년월일 확인 후 비밀번호 재설정 | 인증 요청(한 번 사용) |
| [API-ACC-15](#api-acc-15) | POST | /account/withdrawal-results | 시민 앱(비로그인) | F-ACC-10 탈퇴 결과 조회 | 없음(조회) |
| [API-ACC-16](#api-acc-16) | POST | /account/first-logins/challenges | 비로그인 시민 | F-ACC-30 이관 회원 첫 로그인 · 첫 로그인 문자 확인 시작 | 없음(재요청 대기 60초로 막음) |
| [API-ACC-17](#api-acc-17) | POST | /account/first-logins/verifications | 비로그인 시민 | F-ACC-30 이관 회원 첫 로그인 · 첫 로그인용 번호 인증·이름·생년월일 대조 | 없음(번호당 한 번 사용) |
| [API-ACC-18](#api-acc-18) | POST | /account/first-logins/consents | 비로그인 시민 | F-ACC-30 이관 회원 첫 로그인 · 동의 제출·재개 | 가입 요청 번호(account 발급) |
| [API-ACC-19](#api-acc-19) | POST | /account/first-logins/completions | 비로그인 시민 | F-ACC-30 이관 회원 첫 로그인 · 아이디·비밀번호 설정 | 첫 로그인 확인값 |
| [API-ACC-20](#api-acc-20) | PUT | /me/account/password | 로그인한 모든 역할 | F-ACC-07 비밀번호 변경 | 자격 증명 버전 대조 |
| [API-ACC-21](#api-acc-21) | GET | /me/account | 시민 본인 | F-ACC-08 시민 내 정보 조회 | 없음 |
| [API-ACC-22](#api-acc-22) | POST | /me/account/social-links/authorizations | 시민 본인 | F-ACC-27 시민 소셜 계정 연결 · 소셜 연결 시작 | 없음 |
| [API-ACC-23](#api-acc-23) | POST | /me/account/social-links/callbacks | 시민 본인 | F-ACC-27 시민 소셜 계정 연결 · 소셜 콜백 완료(연결) | 제공자·소셜 식별자 유일 제약 |
| [API-ACC-95](#api-acc-95) | POST | /me/account/social-links/unlinks | 시민 본인 | F-ACC-27 시민 소셜 계정 연결 · 선택한 제공자 연결 해제 | 회원·제공자별 현재 연결 |
| [API-ACC-24](#api-acc-24) | POST | /me/account/withdrawal-reauths/authorizations | 시민 본인 | F-ACC-02 시민 소셜 로그인 · 소셜 인가 시작(탈퇴 재인증) | 없음 |
| [API-ACC-25](#api-acc-25) | POST | /me/account/withdrawal-reauths/callbacks | 시민 본인 | F-ACC-02 시민 소셜 로그인 · 소셜 콜백 완료(탈퇴 재인증) | 소셜 인가 요청(한 번 사용) |
| [API-ACC-26](#api-acc-26) | POST | /me/account/withdrawals | 시민 본인 | F-ACC-09 시민 회원 탈퇴 · 탈퇴 신청 | 탈퇴 결과 확인 증표 |
| [API-ACC-27](#api-acc-27) | POST | /admin/account/admins | 지자체 MASTER | F-ACC-11 관리자 계정 발급 · 지자체 GENERAL 발급 | 발급 요청 번호 |
| [API-ACC-28](#api-acc-28) | GET | /admin/account/admins | 지자체 MASTER·GENERAL | F-ACC-12 관리자 계정 조회 · 관리자 목록 | 없음 |
| [API-ACC-29](#api-acc-29) | GET | /admin/account/admins/{accountId} | 지자체 MASTER·GENERAL | F-ACC-12 관리자 계정 조회 · 관리자 상세 | 없음 |
| [API-ACC-30](#api-acc-30) | POST | /admin/account/admins/{accountId}/stops | 지자체 MASTER | F-ACC-13 관리자 계정 변경 · 중지 | 조회한 계정 상태 버전 |
| [API-ACC-31](#api-acc-31) | POST | /admin/account/admins/{accountId}/resumes | 지자체 MASTER | F-ACC-13 관리자 계정 변경 · 재개 | 조회한 계정 상태 버전 |
| [API-ACC-32](#api-acc-32) | POST | /admin/account/admins/{accountId}/reissues | 지자체 MASTER | F-ACC-13 관리자 계정 변경 · 교체·재발급 | 변경 요청 번호 |
| [API-ACC-33](#api-acc-33) | POST | /admin/account/drivers | 지자체 MASTER | F-ACC-14 배송기사 계정 발급 | 발급 요청 번호 |
| [API-ACC-34](#api-acc-34) | GET | /admin/account/drivers | 지자체 MASTER | F-ACC-15 배송기사 계정 조회 · 목록 | 없음 |
| [API-ACC-35](#api-acc-35) | GET | /admin/account/drivers/{driverId} | 지자체 MASTER | F-ACC-15 배송기사 계정 조회 · 상세 | 없음 |
| [API-ACC-36](#api-acc-36) | GET | /admin/account/drivers/{driverId}/stop-result | 지자체 MASTER | F-ACC-15 배송기사 계정 조회 · 중지 요청 결과 | 없음 |
| [API-ACC-37](#api-acc-37) | PATCH | /admin/account/drivers/{driverId} | 지자체 MASTER | F-ACC-16 배송기사 정보 수정·재개·재발급 · 정보 수정 | 없음(같은 값은 그대로 성공) |
| [API-ACC-38](#api-acc-38) | POST | /admin/account/drivers/{driverId}/resumes | 지자체 MASTER | F-ACC-16 배송기사 정보 수정·재개·재발급 · 재개 | 해제할 중지 요청 번호 |
| [API-ACC-39](#api-acc-39) | POST | /admin/account/drivers/{driverId}/reissues | 지자체 MASTER | F-ACC-16 배송기사 정보 수정·재개·재발급 · 재발급 | 변경 요청 번호 |
| [API-ACC-40](#api-acc-40) | POST | /admin/account/drivers/{driverId}/stops | 지자체 MASTER | F-ACC-17 배송기사 계정 사용 중지 | 제출 식별값 |
| [API-ACC-41](#api-acc-41) | GET | /admin/account/staff-requests/{requestId} | 지자체 MASTER | F-ACC-11 관리자 계정 발급 · F-ACC-13 관리자 계정 변경 · F-ACC-14 배송기사 계정 발급 · F-ACC-16 배송기사 정보 수정·재개·재발급 · 발급·변경 결과 확인 | 없음(조회) |
| [API-ACC-42](#api-acc-42) | POST | /admin/account/user-lookups | 지자체 MASTER·GENERAL | F-ACC-21 지자체 이용자 최소 정보 제공 | 없음(조회) |
| [API-ACC-43](#api-acc-43) | POST | /central/account/admins | 중앙 MASTER | F-ACC-11 관리자 계정 발급 · 중앙 GENERAL·청구 운영 담당자 발급 | 발급 요청 번호 |
| [API-ACC-44](#api-acc-44) | GET | /central/account/admins | 중앙 MASTER·GENERAL | F-ACC-12 관리자 계정 조회 · 관리자 목록 | 없음 |
| [API-ACC-45](#api-acc-45) | GET | /central/account/admins/{accountId} | 중앙 MASTER·GENERAL | F-ACC-12 관리자 계정 조회 · 관리자 상세 | 없음 |
| [API-ACC-46](#api-acc-46) | GET | /central/account/tenant-masters/{tenantId} | 중앙 MASTER·GENERAL | F-ACC-12 관리자 계정 조회 · 지자체 상세용 지자체 MASTER 조회 | 없음 |
| [API-ACC-47](#api-acc-47) | POST | /central/account/admins/{accountId}/stops | 중앙 MASTER | F-ACC-13 관리자 계정 변경 · 중지 | 조회한 계정 상태 버전 |
| [API-ACC-48](#api-acc-48) | POST | /central/account/admins/{accountId}/resumes | 중앙 MASTER | F-ACC-13 관리자 계정 변경 · 재개 | 조회한 계정 상태 버전 |
| [API-ACC-49](#api-acc-49) | POST | /central/account/admins/{accountId}/reissues | 중앙 MASTER | F-ACC-13 관리자 계정 변경 · 교체·재발급 | 변경 요청 번호 |
| [API-ACC-50](#api-acc-50) | GET | /central/account/staff-requests/{requestId} | 중앙 MASTER | F-ACC-11 관리자 계정 발급 · F-ACC-13 관리자 계정 변경 · 발급·변경 결과 확인 | 없음(조회) |
| [API-ACC-51](#api-acc-51) | POST | /ops/account/central-masters | ROOT | F-ACC-11 관리자 계정 발급 · 중앙 MASTER 발급 | 중앙 MASTER 한 계정 유일 제약 |
| [API-ACC-52](#api-acc-52) | POST | /ops/account/central-masters/reissues | ROOT | F-ACC-13 관리자 계정 변경 · 중앙 MASTER 교체·재발급 | 변경 요청 번호 |
| [API-ACC-53](#api-acc-53) | GET | /ops/account/staff-requests/{requestId} | ROOT | F-ACC-11 관리자 계정 발급 · F-ACC-13 관리자 계정 변경 · 발급·변경 결과 확인 | 없음(조회) |
| [API-ACC-54](#api-acc-54) | POST | /ops/account/withdrawals/{withdrawalRequestId}/confirm-replays | account 운영 담당자(`ACCOUNT_OPERATOR`, 그 충돌 건의 담당자) | F-ACC-26 시민 탈퇴 결과 재확인 · 확정 통지 재전송(A1) | 탈퇴 요청 번호·같은 확정 값 |
| [API-ACC-65](#api-acc-65) | POST | /ops/account/operators | ROOT | F-ACC-11 관리자 계정 발급 · account 운영 담당자 발급 | 발급 요청 번호 |
| [API-ACC-66](#api-acc-66) | GET | /ops/account/operators | ROOT | F-ACC-12 관리자 계정 조회 · account 운영 담당자 목록 | 없음 |
| [API-ACC-67](#api-acc-67) | GET | /ops/account/operators/{accountId} | ROOT | F-ACC-12 관리자 계정 조회 · account 운영 담당자 상세 | 없음 |
| [API-ACC-68](#api-acc-68) | POST | /ops/account/operators/{accountId}/stops | ROOT | F-ACC-13 관리자 계정 변경 · account 운영 담당자 중지 | 조회한 계정 상태 버전 |
| [API-ACC-69](#api-acc-69) | POST | /ops/account/operators/{accountId}/resumes | ROOT | F-ACC-13 관리자 계정 변경 · account 운영 담당자 재개 | 조회한 계정 상태 버전 |
| [API-ACC-70](#api-acc-70) | POST | /ops/account/operators/{accountId}/reissues | ROOT | F-ACC-13 관리자 계정 변경 · account 운영 담당자 임시 비밀번호 재발급 | 변경 요청 번호 |
| [API-ACC-71](#api-acc-71) | GET | /ops/account/manual-checks | ROOT·account 운영 담당자(본인 배정 건만) | F-ACC-31 수동 확인 건 조회·배정 · 목록 | 없음 |
| [API-ACC-72](#api-acc-72) | GET | /ops/account/manual-checks/{manualCheckId} | ROOT·account 운영 담당자(본인 배정 건만) | F-ACC-31 수동 확인 건 조회·배정 · 상세 | 없음 |
| [API-ACC-73](#api-acc-73) | POST | /ops/account/manual-checks | ROOT | F-ACC-31 수동 확인 건 조회·배정 · 확정 통지 충돌 건 등록(A1) | 종류·원 요청마다 열린 건 하나(유일 제약) |
| [API-ACC-74](#api-acc-74) | PUT | /ops/account/manual-checks/{manualCheckId}/assignment | ROOT | F-ACC-31 수동 확인 건 조회·배정 · 배정·재배정·해제 | 기대 배정 변경 순서 |
| [API-ACC-75](#api-acc-75) | POST | /ops/account/manual-checks/{manualCheckId}/rechecks | account 운영 담당자(그 건의 담당자) | F-ACC-26 시민 탈퇴 결과 재확인(A2) · F-ACC-25 배송기사 계정 중지 결과 재확인(A1) · 담당자의 재확인 실행 | Idempotency-Key(확정 결과만 고정) |
| [API-ACC-76](#api-acc-76) | POST | /me/account/withdrawal-receipts | 일반 세션의 시민 본인 | F-ACC-09 시민 회원 탈퇴 · 결과 확인 증표 사전 발급 | 접수 전 재발급 가능. 탈퇴 접수 없음 |
| [API-ACC-55](#api-acc-55) | POST | /internal/account/tenant-masters | tenant | F-ACC-18 지자체 MASTER 발급 | 지자체 번호(유일 제약) |
| [API-ACC-56](#api-acc-56) | GET | /internal/account/signing-keys | gateway | F-ACC-19 서명 공개키 제공 | 없음 |
| [API-ACC-57](#api-acc-57) | POST | /internal/account/session-checks | gateway | F-ACC-20 세션·계정 상태 확인 | 없음(조회) |
| [API-ACC-58](#api-acc-58) | GET | /internal/account/tenants/{tenantId}/active-driver-count | tenant | F-ACC-22 사용 중인 배송기사 수 제공 | 없음 |
| [API-ACC-59](#api-acc-59) | GET | /internal/account/driver-versions | 지역 field-ops | F-ACC-28 배송기사 사본 대조용 조회 · 번호·버전 목록 | 없음 |
| [API-ACC-60](#api-acc-60) | GET | /internal/account/drivers/{driverId} | 지역 field-ops | F-ACC-28 배송기사 사본 대조용 조회 · 누락·불일치 단건 조회 | 없음 |
| [API-ACC-61](#api-acc-61) | POST | /internal/account/migrations/prechecks | 지역 integration | F-ACC-29 이관 회원 일괄 등록 · 분할 전 사전 검사 | 기관·확정본 버전(유일 제약) |
| [API-ACC-62](#api-acc-62) | POST | /internal/account/migrations/members | 지역 integration | F-ACC-29 이관 회원 일괄 등록 · 회원 등록 | Idempotency-Key(전송 묶음) + 회원별 계정 요청 번호 |
| [API-ACC-63](#api-acc-63) | POST | /internal/account/migrations/handovers | 지역 integration | F-ACC-29 이관 회원 일괄 등록 · 운영 종료 후 중앙 인수(P2) | 계정 요청 번호(유일 제약) |
| [API-ACC-64](#api-acc-64) | GET | /internal/account/billing-operators | billing | 청구 담당자 상태 목록 제공(기능명세서 0.6 '다른 서비스에 답하는 것', F-ACC-11·13의 대조용) | 없음 |
| [API-ACC-77](#api-acc-77) | GET | /internal/account/migrations/handover-proofs | tenant | F-ACC-29 P3 철거 전 증빙 조회(제안) | 없음 |
| [API-ACC-78](#api-acc-78) | POST | /internal/account/migrations/guidance-lists | integration | F-ACC-23 P1 미완료 회원 안내 명단 접수(제안) | Idempotency-Key 필수 |
| API-ACC-80 | POST | /account/phone-verifications | 공개 | F-ACC-32·33 인증 시작 | 흐름·요청 대조 |
| API-ACC-81 | POST | /account/phone-verifications/checks | 공개 | F-ACC-06·30·32·33·36 문자 확인 | 흐름·요청 대조 |
| API-ACC-82 | POST | /me/account/phone-changes | 시민 본인 | F-ACC-32 번호 변경 | Idempotency-Key 필수 |
| API-ACC-83 | POST | /account/recoveries | 공개 | F-ACC-33 계정 복구 | Idempotency-Key 필수 |
| API-ACC-84 | POST | /me/account/recovery-codes | 시민 본인 | F-ACC-34 복구 코드 교체 | Idempotency-Key 필수 |
| API-ACC-86 | POST | /me/account/security-reauths | 시민 본인 | F-ACC-32·34 기존 수단 재인증 | 흐름·요청 대조 |
| API-ACC-87 | POST | /account/security-social-authorizations | 공개 | F-ACC-32~34 소셜 재인증 시작 | 흐름·요청 대조 |
| API-ACC-88 | POST | /account/security-social-callbacks | 공개 | F-ACC-32~34 소셜 재인증 완료 | 흐름·요청 대조 |
| [API-ACC-89](#api-acc-89) | POST | /account/login-id-lookups/challenges | 비로그인 시민 | F-ACC-36 시민 아이디 찾기 · 아이디 찾기 문자 확인 시작 | 없음(재요청 대기 60초로 막음) |
| [API-ACC-90](#api-acc-90) | POST | /account/login-id-lookups | 비로그인 시민 | F-ACC-36 시민 아이디 찾기 · 문자·이름·생년월일 확인 후 아이디 안내 | 인증 요청(한 번 사용) |
| [API-ACC-91](#api-acc-91) | POST | /account/phone-registrations | 비로그인 시민(번호가 떼인 계정) | F-ACC-32 시민 전화번호 변경 A1 · 번호가 떼인 계정의 새 번호 등록 | 번호 재인증 확인값(한 번 사용) |
| [API-ACC-93](#api-acc-93) | POST | /internal/account/migrations/member-closures | 지역 integration | F-ACC-29 이관 회원 일괄 등록 A1 · 등록 뒤 종료 요청 | 계정 요청 번호(종료 기록) |
| [API-ACC-94](#api-acc-94) | GET | /internal/account/migrations/member-requests | 지역 integration | F-ACC-29 이관 회원 일괄 등록 P4 · 회원의 계정 요청 번호 조회 | 없음(조회) |
| [API-ACC-96](#api-acc-96) | POST | /internal/account/migrations/member-retentions | 지역 integration | F-ACC-29 이관 회원 일괄 등록 P5 · 이관 회원 보관 기간 일괄 반영 | 계정 요청 번호·종료 확정본 이관 번호 |

### 1.1 HTTP 요청이 없는 기능

account pod는 2개다. 행 단위 조건 갱신과 유일 제약으로 한 번만 반영한다. 두 pod가 같은 행을 집으면 조건 갱신에 성공한 쪽만 진행한다.

| 기능 | 시작 | 주기·간격 | 한 번만 반영하는 방법 | 예외 흐름 |
|---|---|---|---|---|
| F-ACC-23 지자체 상태 변경 반영 | [EV-TNT-02](#5-받는-이벤트) 수신, 준비 확인 대기·종료 처리 미완료 건의 복구, 하루 한 번 사본 대조(Tenant F-TNT-14 지자체 최신 상태 확인) | 이벤트마다. 미완료 건은 세션 동기화와 별도 스레드에서 실행 종료 10초 후 최대 10회 재시도한다. 지자체별 호출이 순차로 이어지므로 `F-ACC-23:retry` 잠금은 최소 5초, 최대 10분이다. 하루 한 번 원본 대조(한국 시각 04:15, `moduta.account.tenant-cron`)는 등록 대기 확인 시 같은 EV-ACC-07을 재전송한다. [구버전 통지 유실](#acc-legacy-ready)은 같은 MASTER가 재발급 뒤 변경한 사실을 확인해 복구한다. 경보 뒤 종료 작업은 [운영자 요청](#acc-close-retry)으로만 재개한다 | `processed_event`의 이벤트 번호, `tenant_followup.applied_no`보다 큰 변경 번호만 반영, 계정별 `status` 조건 갱신 | F-ACC-23 E1 과거·중복 변경은 건너뛰고 `pending_work`의 미완료 작업만 이어 감. F-ACC-23 E2 일부 계정 실패는 같은 종료로 나머지만 다시 처리하고, 자동 처리를 끝내지 못하면 EV-COM-01 `ACC_TENANT_FOLLOWUP_FAILED`. 종료가 확정된 세션 차단은 F-ACC-20 세션·계정 상태 확인에서 계속 동기화한다. F-ACC-23 E3 원본·준비 전환 미확인은 제한과 미완료 기록 유지 |
| F-ACC-24 미완료 가입·만료 자료 정리 | 스케줄 | 매시간 정각 | `cleanup_run`의 회차(정각 시각) 유일 제약으로 회차를 한 번만 열고, 대상 행은 상태 조건을 걸어 지움. 문자와 첫 로그인 확인값은 `AUTH` 회차의 첫 실행 시각을 기준으로 정리하고 [재처리 대상](Account_ERD.md#335-auth_cleanup_retry)과 실제 잔존을 대조 | F-ACC-24 E1 그사이 정상이 된 계정은 조건 불일치로 건너뜀. F-ACC-24 E2 실패 건은 회차의 재처리 대상으로 남기고 다음 실행이 미완료 회차를 다시 대조. F-ACC-24 E3 기한·근거·동의 결과가 불분명한 건은 파기를 보류하고 Policy F-POL-09 가입 필수 동의 기록의 저장 결과를 같은 가입 요청 번호로 확인 |
| F-ACC-25 배송기사 계정 중지 결과 재확인 | 요청별 재확인 시각 도래, 재시작 뒤 기한이 지난 작업 회수 | 5초 → 1분 → 5분 → 15분 간격, 요청당 10회 | `driver_stop_request`의 `status = 'PENDING'`과 재확인 시각 조건 갱신으로 한 pod만 집음. [API-FOP-35](../field-ops/FieldOps_API명세서.md#api-fop-35)는 같은 중지 요청 번호라 다시 불러도 같은 결과 | F-ACC-25 E1 10회 뒤에도 미확정이거나 API-FOP-35의 기사 미발견·요청 충돌이면 처리 중 유지, 같은 트랜잭션에서 수동 확인 건(`manual_check`, 기사 중지 미확정) 생성, EV-COM-01 `ACC_DRIVER_STOP_UNRESOLVED` 한 번. 그 뒤의 확인은 담당자의 재확인 실행([API-ACC-75](#api-acc-75))뿐. F-ACC-25 E2 운영 종료로 이미 닫힌 요청은 부르지 않거나 늦은 응답을 버림. 뒤늦은 거절은 EV-ACC-09 한 번 |
| F-ACC-26 시민 탈퇴 결과 재확인 | 1분 주기 점검에서 다음 확인 시각이 된 요청, 재시작 뒤 미완료 요청 회수 | 2분 → 5분 → 15분 간격, 요청당 자동 확인 10회 | `withdrawal_request`의 `status = 'PENDING'`과 `next_check_at` 조건 갱신, `withdrawal_attempt`의 시도 기록. 두 잠금 API는 같은 탈퇴 요청 번호와 최초 접수 시각을 사용한다. 잠기지 않은 요청은 상대가 다시 판정할 수 있다 | F-ACC-26 E1 자동 확인을 마쳐도 미확정이면 처리 중 유지, 같은 트랜잭션에서 수동 확인 건(`manual_check`, 탈퇴 미확정) 생성, EV-COM-01 `ACC_WITHDRAWAL_UNRESOLVED` 한 번. 그 뒤의 확인은 담당자의 재확인 실행([API-ACC-75](#api-acc-75))뿐. F-ACC-26 A1·E2는 [API-ACC-54](#api-acc-54) |
| F-ACC-26 시민 탈퇴 결과 재확인 4단계 | 같은 1분 점검에서 재전송 시각이 된 완료 원본 조회 | 완료 후 10분, 1시간, 이후 24시간마다 7회. 밀린 회차는 마지막 한 번만 처리 | `withdrawal_result_replay`의 요청별 행 잠금과 회차 조건 갱신. 최초 발생 시각과 공통 본문, `withdrawal_replay_region`의 최초 지역별 참조로 새 이벤트를 같은 트랜잭션에 저장 | 실패 시 해당 요청의 회차와 통지를 함께 되돌려 다음 점검에서 재시도한다. 커밋 뒤 전송 실패는 공통 아웃박스가 같은 이벤트 번호로 재시도한다 |
| F-ACC-29 이관 회원 일괄 등록 A2 | [고객센터 서명 증빙 수신함](Account_이관연동.md#고객센터-pass-확인) | 수신함·공개키 설정 시 실행 종료 10초 뒤 다시 확인(안). 여러 지역을 순회하므로 ShedLock `F-ACC-29`를 최소 9초, 최대 1분 유지(안) | 증빙별 트랜잭션에서 미연결 `HELD / PASS_REQUIRED` 조건 갱신과 증빙 참조 유일 제약으로 한 번만 연결하고 EV-ACC-11·12를 함께 기록 | 검증 실패 시 연결하지 않음. 일시 장애 시 다음 실행에서 기한 안에 다시 확인 |
| 세션 기록(Redis) 쓰기 | 로그인, 토큰 재발급, 로그아웃, 제한 적용·해제, F-ACC-20 확인 | 변경마다 | 세션을 바꾸기 전에 '원본 확인' 표시를 남기고 변경을 확정할 때 `session_sync`에 작업(`UPSERT`·`END`·`RESTRICT`·`RESTORE`)을 남김. 순번 비교와 사본 복구는 [API-ACC-57](#api-acc-57)을 따름(D-ACC-36) | S2 E3 변경 준비에 실패하면 세션을 바꾸지 않음 |
| 전화번호 소지 확인 | 앱 복귀·확인 요청 | 기한 내 제한 재조회 | phone_challenge의 목적·흐름·자격 버전과 소비 여부 확인 | R-ACC-04 |

<a id="acc-legacy-ready"></a>
#### F-ACC-23 지자체 상태 변경 반영 E3 · 구버전 준비 확인 대기 복구

1. 아래 조회로 최초 변경 시각과 MASTER만 남은 지자체를 찾는다. `original_count`가 1이면 재발급 없이 원본 대조를 기다린다. Account가 등록 대기를 확인하면 기존 통지의 번호와 본문을 보관하고 같은 통지를 다시 보낸다. 일치하는 원본이 여럿이면 임의로 고르지 않고 작업 기록을 확인한다.

```sql
SELECT f.tenant_id, f.pending_work->>'reconfirmedAt' AS reconfirmed_at,
       (SELECT count(*) FROM central_account.outbox_event o
        WHERE o.tenant_id = f.tenant_id AND o.message_key = f.tenant_id
          AND o.event_type = 'EV-ACC-07' AND o.payload->>'tenantId' = f.tenant_id
          AND o.payload->>'accountId' = f.pending_work->>'masterAccountId'
          AND o.occurred_at = (f.pending_work->>'changedAt')::timestamptz) AS original_count
FROM central_account.tenant_followup f
WHERE NOT f.is_ready_confirmed AND f.ended_at IS NULL
  AND f.pending_work->>'masterAccountId' IS NOT NULL AND f.pending_work->>'changedAt' IS NOT NULL
  AND f.pending_work->>'eventId' IS NULL AND f.pending_work->>'ready' IS NULL;
```

2. 원본이 없고 `reconfirmed_at`이 비어 있으면 Tenant가 등록 대기인지 확인한다. 중앙 MASTER가 [API-ACC-49](#api-acc-49)로 같은 지자체 MASTER 계정에 임시 비밀번호를 재발급한다. 해당 MASTER가 [API-ACC-20](#api-acc-20)으로 변경을 마쳐야 변경 시각이 `reconfirmedAt`에 남는다. 재발급만으로는 통지를 만들지 않는다.
3. 변경 뒤 다음 [API-TNT-29](../tenant/Tenant_API명세서.md#api-tnt-29) 대조를 기다린다. 빠른 재시도 10회를 마쳤으면 일일 대조에서 확인한다. 그때 원본을 찾으면 원본을 우선한다. 여전히 원본이 없고 등록 대기이며 같은 MASTER가 사용 상태이고 최초 변경을 마쳤으면 그 변경 사실로 새 EV-ACC-07 한 건을 발행한다. 새 번호와 본문 저장은 같은 트랜잭션에서 처리하며 재시도 횟수는 유지한다.
4. 준비 확인 전에는 제한을 유지한다. 조회 결과에서 사라져도 준비 완료로 단정하지 않는다. `tenant_followup`에서 해당 지자체가 미종료이고 `is_ready_confirmed`가 참인지 확인한다. 새 통지를 발행한 뒤에도 등록 대기이면 같은 번호와 본문으로만 다시 보낸다. 원본 확인 실패나 계정 불일치 상태에서 통지를 수동으로 만들지 않는다.

<a id="acc-close-retry"></a>
#### F-ACC-23 지자체 상태 변경 반영 E2 · 경보 이후 종료 건 재처리

종료 기록 전에는 기존 세션에 원본 확인 표시를 시도한다. 표시를 쓰지 못해도 지자체 종료와 `RESTRICT` 작업은 같이 저장한다. 즉시 차단 사본을 쓰고, 개별 계정의 중지·세션 종료는 표시 성공 뒤에만 확정한다. Redis에 표시와 사본을 모두 쓰지 못하면 장애 복구 뒤 F-ACC-20이 반영하기 전까지 기존 정상 사본이 남을 수 있다.

1. ROOT가 받은 `ACC_TENANT_FOLLOWUP_FAILED`의 지자체 번호와 종료 적용 번호를 확인한다. Account DB에 해당 작업 권한을 가진 담당자만 실행한다. 운영 작업 기록에 담당자·원인·조치와 두 번호를 남긴다. psql에서 `tenant_id`는 앞자리 0을 포함한 세 자리 문자열로, `change_no`는 실제 종료 적용 번호로 지정한다.
2. 아래 조회로 종료 시각, 경보 여부, 남은 건수와 수동 요청 순번을 확인한다. 원인을 해소한 뒤에만 조회한 `revision`을 psql 변수로 지정해 갱신한다. 종료 예정 번호나 최신 변경 번호를 대신 쓰지 않는다.

```sql
SELECT f.tenant_id, f.applied_no, f.ended_at,
       f.pending_work->>'alerted' AS alerted,
       f.pending_work->>'closing' AS closing,
       f.pending_work->>'manualRetryNo' AS queued,
       coalesce((f.pending_work->>'manualRevision')::bigint, 0) AS revision,
       (SELECT count(*) FROM central_account.account a
        WHERE a.tenant_id = f.tenant_id AND a.role_code IN ('TENANT_MASTER','TENANT_GENERAL','DRIVER')
          AND a.stop_reason IS DISTINCT FROM 'TERMINATED') AS remaining
FROM central_account.tenant_followup f
WHERE f.tenant_id = :'tenant_id' AND f.applied_no = :'change_no'::bigint;
```

```sql
UPDATE central_account.tenant_followup
SET pending_work = pending_work || jsonb_build_object(
    'manualRetryNo', applied_no, 'manualRevision', :'revision'::bigint + 1)
WHERE tenant_id = :'tenant_id' AND applied_no = :'change_no'::bigint
  AND ended_at IS NOT NULL AND pending_work->>'closing' = 'true'
  AND pending_work->>'alerted' = 'true' AND (pending_work->>'attempts')::int >= 10
  AND pending_work->>'manualRetryNo' IS NULL
  AND coalesce((pending_work->>'manualRevision')::bigint, 0) = :'revision'::bigint
RETURNING tenant_id, applied_no, pending_work->>'manualRevision' AS revision;
```

3. 한 행이면 요청이 접수됐다. 0행이면 조건 불일치 또는 중복이므로 다시 조회한다. 두 Pod 중 한 곳만 다음 복구 때 요청 번호를 지우고 남은 계정을 한 번 처리한다. 자동 횟수와 경보는 초기화하지 않는다.
4. 처리가 끝난 뒤 첫 조회를 다시 실행한다. 해당 종료 건이 한 행이고 `queued`와 `closing`이 모두 NULL이며 `remaining`이 0일 때만 완료다. `queued`가 남아 있으면 요청이 소비될 때까지 기다린다.
5. 마지막 계정을 중지한 뒤 완료 기록에 실패하면 `remaining`이 0이어도 `closing`은 `true`로 남는다. 요청이 소비되고 이전 실행이 끝났는데 `closing`이 남아 있으면 원인을 조치한 뒤 최신 `revision`으로 다시 요청한다. 남은 계정이 없으면 완료 기록만 정리한다. 조회 결과가 없거나 상태가 일치하지 않으면 종료 번호와 작업 기록부터 대조한다. 계정 상태와 감사·통지 기록을 SQL로 직접 고치지 않는다.

#### F-ACC-24 미완료 가입·만료 자료 정리 E2 · 미완료 가입 회차 복구

1. 정각마다 `cleanup_run`에 `SIGNUP` 회차를 먼저 저장한다. `cutoff_at`은 해당 정각으로 고정한다. 실패 기록 전에 중단돼도 다음 실행에서 `completed_at`이 비어 있는 회차를 찾는다.
2. 재처리 대상은 `account` 원본에서 찾는다. 이번 정각까지 생성 후 24시간 이상 지난 `CITIZEN` 계정 중 현재 `JOINING`인 건을 한 번씩 처리한다. 계정과 사용 중인 전화번호 가입 증표를 함께 선점하지 못한 건은 삭제하지 않는다.
3. 각 회차의 `cutoff_at`에서 24시간을 뺀 시각까지 생성된 `JOINING` 시민 계정을 다시 세어 `remaining_count`를 갱신한다. 증표가 없거나 잠겨서 건너뛴 계정도 포함한다. 미처리 건수가 0이고 같은 조건으로 다시 조회한 계정도 없을 때만 `completed_at`을 기록한다.

### 1.2 요청과 응답의 공통 기준

- 응답 형식은 공통 규격 3장을 따른다. 성공은 `{"data": {...}}`, 목록은 `{"data": [], "page": {"nextCursor": null, "size": 20}}`, 실패는 `{"code", "message", "requestId"}`다.
- 번호는 문자열(UUIDv7, 36자), 버전·순번·건수는 정수, 시각은 `+09:00`을 붙인 ISO 8601이다. 지자체 번호는 3자리 문자열이다.
- 로그인이 필요한 구역(`/me`, `/admin`, `/central`, `/ops`)은 Gateway가 붙인 `X-User-ID`, `X-User-Role`, `X-User-Tenant-ID`, `X-Session-ID`, `X-Session-Version`, `X-Request-ID`만 믿는다. 본문에 다른 계정·지자체를 넣어도 쓰지 않는다. 세션 종류별 통과 여부는 Gateway가 판정하고([Gateway API 명세서](../gateway/Gateway_API명세서.md) 1.5·1.6), account는 대상의 관할과 상태를 다시 확인한다.
- 공개 경로는 Gateway가 세션을 검사하지 않는다. 로그인·소셜 인가(RT-GWY-63·64)는 IP마다 1분 30회, 비밀번호 로그인은 IP와 로그인 식별자(시민은 아이디) 조합마다 1분 5회도 적용한다. API-ACC-11·12의 본문 토큰은 account가 직접 검증한다.
- [Gateway 1.4](../gateway/Gateway_API명세서.md#14-요청-한도-응답-대기-본문-크기)에 따라 문자 확인 시작(02·13·16·80·89)은 IP마다 10분 30회, IP와 정규화 번호 조합마다 10분 5회로 제한한다. 문자 결과 확인(03·17·81)은 별도로 IP마다 10분 30회다. 01·14·83·90은 업무별로 IP마다 10분 30회, IP와 대상 조합마다 10분 5회다. account는 확인 시작 시 번호·목적별 60초 간격과 한국 날짜 기준 하루 10회, 확인 시 실제 불일치 5회 제한을 적용한다.
- Gateway가 세션과 권한을 확인한 뒤 API-ACC-20 비밀번호 변경, API-ACC-26 탈퇴 신청, API-ACC-86 기존 수단 재인증, API-ACC-95 소셜 계정 연결 해제 요청을 회원 번호별로 합산해 1분 5회(안)로 제한한다. 수단·제공자·IP·세션이 바뀌어도 성공·실패를 모두 센다. 초과 시 429 `GWY_RATE_LIMITED`와 `Retry-After`(초), 카운터 장애 시 503 `GWY_LIMIT_UNAVAILABLE`을 반환하고 Account로 전달하지 않는다.
- 한도 초과는 429와 `Retry-After`, 한도 카운터 장애는 503으로 전달 전에 차단한다. RT-GWY-67의 20은 모든 역할의 일반·최초 변경 제한 세션에 허용한다. RT-GWY-68의 26·76·82·84·86·95는 일반 세션의 시민 본인만 호출한다. 89는 RT-GWY-65, 90·91은 RT-GWY-85를 적용한다. 로그인 한도는 RT-GWY-63의 아이디 기준이다.
- 역할 코드는 ERD의 `CITIZEN`, `ROOT`, `CENTRAL_MASTER`, `CENTRAL_GENERAL`, `TENANT_MASTER`, `TENANT_GENERAL`, `DRIVER`, `BILLING_OPERATOR`, `ACCOUNT_OPERATOR`(account 운영 담당자, D-ACC-50)다. 계정 상태 코드는 `FIRST_LOGIN`(첫 로그인 전), `JOINING`(가입 처리 중), `ACTIVE`(정상·사용), `WITHDRAWING`(탈퇴 처리 중), `WITHDRAWN`(탈퇴), `STOPPING`(중지 처리 중), `STOPPED`(사용 중지)이고 중지 사유는 `ADMIN`(관리자 중지), `TERMINATED`(운영 종료)다.
- 입력 형식(안, 기능명세서 부록)은 시민 아이디 5~20자(영문 소문자로 시작, 영문 소문자·숫자만. 받은 값을 소문자로 바꿔 저장·비교하므로 대소문자 구분 없이 유일하다. 직원 고정 로그인 ID와 같은 유일 색인으로 중복을 막아 서로 겹치지 않는다. D-ACC-61), 국내 휴대전화(공백·하이픈 제거, +82 10을 010으로 정규화한 숫자 11자리), 비밀번호 8~64자(영문 대·소문자·숫자·특수문자 포함, 공백·한글 불가, 로그인 ID·전화번호와 다름), 이름 2~30자, 연락처 숫자 10~11자, 로그인 ID 4~40자, 사유 5~200자, 목록 기본 20개·최대 100개다. 어긋나면 400 `ACC_INVALID_REQUEST`다. 아래 각 API의 오류 표에서는 이 공통 오류와 Gateway가 답하는 401·403·429를 다시 적지 않는다.
- 시민 가입·이관 첫 로그인·비밀번호 재설정·아이디 찾기에는 문자로 확인한 전화번호와 이름, `birthDate`가 모두 필요하다. 생년월일은 `YYYY-MM-DD` 형식의 실제 날짜로 받는다. 잘못된 형식과 필수 입력 누락은 400 `ACC_INVALID_REQUEST`다. 이관 원본의 선택 항목은 [API-ACC-61](#api-acc-61) 기준을 적용한다.
- 모든 변경 API는 감사 기록([EV-ACC-06](#ev-acc-06))을 같은 트랜잭션의 outbox로 남긴다.
- 로그인 응답(세션 발급, S2)의 공통 필드는 아래와 같다. API-ACC-06·08·09·10·20이 쓴다.

| 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|
| accessToken | string | N | Access 토큰. 유효 30분 |
| refreshToken | string | N | 리프레시 토큰. 같은 세션 안에서 한 번씩 교체 |
| accessExpiresAt | string | N | Access 토큰 만료 시각 |
| sessionAbsoluteExpiresAt | string | N | 세션 절대 만료 시각. 시민 자동 로그인 14일, 그 밖은 24시간. 재발급으로 늘지 않음 |
| sessionType | string | N | `NORMAL` 일반, `FIRST_CHANGE_RESTRICTED` 최초 변경 제한, `READY_CHECK_PENDING` 준비 확인 대기. 로그인으로는 `PROCESSING_RESTRICTED`를 만들지 않음 |
| roleCode | string | N | 역할 코드 |
| tenantId | string | Y | 소속 지자체 번호. 지자체 관리자·배송기사만 |
| isChangeRequired | boolean | N | 최초 비밀번호 변경 필요 여부. 시민은 항상 false |
| isReadyPending | boolean | N | 준비 확인 대기 여부. 지자체 MASTER만 true가 될 수 있음 |

### 1.3 개인정보 저장과 키 교체

[Account 저장 기준](Account_기능명세서.md#acc-key-rotation) D-ACC-75~77과 [ERD](Account_ERD.md#acc-storage-format)를 적용한다. 저장 형식은 Account 내부에서만 사용한다.

- 허용된 요청 필드는 기존 형식으로 받는다. 전송 구간별 보호 기준과 데모 환경의 예외·보완 조치는 [백엔드 디렉터리 설계 7.7](../백엔드_디렉터리_설계.md#77-주소와-네임스페이스)을 따른다. 저장 보호와 키 교체는 [Account ERD](Account_ERD.md#acc-storage-format)를 따른다. 입력·응답 원문은 로그, 추적 정보, 오류 메시지, Redis 세션에 남기지 않는다. 내부 암호문·검색값·검증값·저장 키 버전은 클라이언트나 이벤트 수신자에게 전달하지 않는다.
- 시민이 제출한 생년월일은 account에서 암호화해 보관한다. 공백을 모두 지운 이름과 정규화한 전화번호로 만든 `PHONE_NAME` 대조값과, 같은 번호와 생년월일로 만든 별도 HMAC을 사용한다. 이관 자료는 건마다 있는 항목의 대조값만 만든다. 생년월일 원문은 account만 읽으며 응답·이벤트·동의 요청에 담지 않는다(D-ACC-75·82).
- 시민 로그인(API-ACC-08)은 `loginId`와 `password`를 받는다. 복구 코드는 128비트 이상의 난수로 생성하고 발급 시에만 한 번 반환한다. API-ACC-83·84의 성공 응답을 다시 만들기 위해 코드를 보관하지 않는다.
- 저장 키 미주입·버전 불명·인증 태그 오류로 처리할 수 없으면 해당 변경을 취소하고 R-ACC-16 E1의 공통 503 `ACC_TEMPORARY_UNAVAILABLE`로 답한다. 실패한 거래의 세션·인증 증표를 새로 발급하거나 소비하지 않는다. 검증 장애는 입력 실패 횟수에 넣지 않는다. 오류 원인은 내부에서만 점검하고 복구 후 같은 요청을 재확인한다. 이관은 API-ACC-61·62의 전용 오류를 우선한다.
- 키 교체로 최초 입력, 멱등 키, `accountRequestId`, 원본 대조값, 요청 결과를 변경하지 않는다. 완료된 요청의 재조회에는 파기된 원문이나 키를 다시 요구하지 않는다.

## 2. 외부 API

### 2.A 공개 구역(`/account`)

<a id="api-acc-01" name="api-acc-01"></a>

### 2.1 API-ACC-01 전화번호 가입 가능 확인

- POST `/account/signups/phone-checks` · F-ACC-01 시민 전화번호 회원가입(1단계) · R-ACC-03·15
- 비로그인 시민. 번호를 URL에 남기지 않도록 POST로 받는다. 정상·첫 로그인 전 계정 유무는 공개하지 않는다. 인증을 시작할 수 있어도 신규 가입은 API-ACC-04에서 번호 점유 상태를 잠그고 다시 판정한다. 이 단계에서는 오래된 가입 신청도 정리하지 않는다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| body | phone | string | Y | 가입할 전화번호 | 국내 휴대전화 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.result | string | N | `AVAILABLE` 문자 인증 진행 가능. 신규 가입 확정이나 미등록 번호라는 뜻은 아님 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 409 | ACC_PHONE_UNAVAILABLE | 탈퇴 처리 중 계정과 겹침 | F-ACC-01 E1 |
| 409 | ACC_SIGNUP_IN_PROGRESS | 같은 전화번호에 만든 지 10분 이하인 가입 처리 중 계정이 있음 | F-ACC-01 E1 |

```http
POST /account/signups/phone-checks HTTP/1.1
Content-Type: application/json

{"phone":"01000000000"}
```

```json
{
  "data": { "result": "AVAILABLE" }
}
```

<a id="api-acc-02" name="api-acc-02"></a>

### 2.2 API-ACC-02 가입 문자 확인 시작

- POST `/account/signups/phone-challenges` · F-ACC-01 시민 전화번호 회원가입(2단계) · R-ACC-04·12
- Account 내부에서 SIGNUP 인증 요청을 발급한다. 시민은 안내받은 수신 번호로 임의 본문을 그대로 보낸다. 앱이 문자를 대신 읽거나 인증 비밀을 보관하지 않는다.
- 인증 요청은 목적·번호·기기·흐름에 묶이며 발급부터 5분 미만에 한 번만 소비한다. 같은 흐름의 새 요청은 이전 요청을 대체한다. API-ACC-13·16·80·89도 같은 형식이다. 가입은 [재설정·아이디 찾기·복구의 설치 검증](#acc-installation-proof) 대상에서 제외한다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| body | phone | string | Y | 가입할 전화번호 | API-ACC-01과 같은 기준 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.verificationId | string | N | 인증 요청 번호 |
| 200 | data.receiver | string | N | 문자 수신 번호 |
| 200 | data.message | string | N | 그대로 보낼 일회용 본문 |
| 200 | data.expiresAt | string | N | 생성 5분 후 |
| 200 | data.resendAvailableAt | string | N | 다시 요청할 수 있는 시각 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 409 | ACC_PHONE_UNAVAILABLE | 탈퇴 처리 중 계정과 겹침 | F-ACC-01 E1 |
| 409 | ACC_SIGNUP_IN_PROGRESS | 10분 이하 가입 처리 중 | F-ACC-01 E1 |
| 429 | ACC_CODE_RESEND_LIMITED | 재요청 대기 중이거나 하루 한도 초과. `Retry-After` 헤더에 남은 초 | F-ACC-01 E2 |

```http
POST /account/signups/phone-challenges HTTP/1.1
Content-Type: application/json

{"phone":"01000000000"}
```

```json
{
  "data": {
    "verificationId":"0193d4e7-1da0-7fa4-a501-f4c7b1632321","receiver":"1666-3538","message":"MODUTA-sample-only",
    "expiresAt": "2026-12-19T10:05:00+09:00",
    "resendAvailableAt": "2026-12-19T10:01:00+09:00"
  }
}
```

<a id="api-acc-03" name="api-acc-03"></a>

### 2.3 API-ACC-03 가입 문자 확인

- POST `/account/signups/phone-verifications` · F-ACC-01 시민 전화번호 회원가입(3단계) · R-ACC-04
- 문자 일치와 목적을 확인하고 한 번만 가입 증표(30분)를 준다. 같은 번호의 이전 미사용 증표를 무효로 한다.
- 틀림·만료는 남은 횟수를 알려야 해서 200의 `result`로 답한다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| body | phone | string | Y | 인증할 전화번호 | API-ACC-01과 같은 기준 |
| body | verificationId | string | Y | 같은 목적의 인증 요청 번호 | 발급받은 UUID |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.result | string | N | VERIFIED, PENDING(미도착), CODE_UNUSABLE(만료·무효) |
| 200 | data.signupProof | string | Y | 가입 증표. `VERIFIED`일 때만 |
| 200 | data.signupProofExpiresAt | string | Y | 증표로 첫 가입 제출을 할 수 있는 기한(발급 뒤 30분) |
| 200 | data.flowId | string | Y | 가입 절차 식별값. account가 증표마다 하나 발급. `VERIFIED`일 때만 |
| 200 | data.remainingAttempts | integer | Y | 공개 흐름에서는 null |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | ACC_INVALID_REQUEST | 형식 오류 | 입력 검증 |

```http
POST /account/signups/phone-verifications HTTP/1.1
Content-Type: application/json

{"phone":"01000000000","verificationId":"0193d4e7-1da0-7fa4-a501-f4c7b1632321"}
```

```json
{
  "data": {
    "result": "VERIFIED",
    "signupProof": "sp_9f2c1a7e5b3d4c6e8a0b1c2d3e4f5a6b",
    "signupProofExpiresAt": "2026-12-19T10:33:00+09:00",
    "flowId": "0193d4e7-1da0-7fa4-a501-f4c7b1632101",
    "remainingAttempts": null
  }
}
```

<a id="api-acc-04" name="api-acc-04"></a>

### 2.4 API-ACC-04 전화번호 회원가입

- POST `/account/signups/phone` · F-ACC-01 시민 전화번호 회원가입(4~6단계, A1~A7) · S1 가입 확정 · R-ACC-03·05·15 · D-ACC-61·62·63·82·83·92
- 증표 상태를 확인하기 전에 `birthDate`를 검증한다. 누락·형식 오류·존재하지 않는 날짜·한국 시간 기준 미래 날짜는 400 `ACC_INVALID_REQUEST`로 거절한다(F-ACC-01 E8). 증표 상태는 그대로 두고 계정·프로필 생성과 [API-POL-16](../policy/Policy_API명세서.md#api-pol-16) 호출은 하지 않는다.
- 증표 상태로 갈린다. 발급됨이면 번호 점유를 확인(10분 넘은 가입 처리 중 계정은 정리하고 EV-ACC-01), 사용 중이면 생년월일을 포함한 처음 입력과 같을 때 기존 가입 요청 번호로 동의 확인을 이어 가고(F-ACC-01 A2), 사용 완료면 완료 뒤 24시간 안에 회원 번호만 다시 준다(F-ACC-01 A3).
- 이관 원본·사전 검사·가입 대기·미연결 보류는 번호를 점유하지 않는다. 동의 기록을 확인해 가입을 확정할 때 번호를 잠그고 모든 지자체의 유효한 대기 건을 [회원별 대조표](#api-acc-61)로 판정한다. 기간을 수신한 기한 내 일치 건만 같은 거래에서 연결하고 EV-ACC-11·12를 남긴다. 미수신 건은 일반 가입을 막지 않고 [API-ACC-96](#api-acc-96) 수신 뒤 재대조한다. 이름·생년월일 불일치로 보류하는 대기 건은 지역별로 [EV-ACC-14](#ev-acc-14)를 남긴다. 불일치·PASS 보류는 가입 결과에 노출하지 않는다. 아이디 중복은 증표를 무효로 하지 않는다.
- **종전 계정의 이관 첫 로그인 전환**(D-ACC-83) · `FIRST_LOGIN` 계정의 번호면 [API-ACC-17](#api-acc-17)과 같이 제출한 이름·생년월일을 건별로 대조한다. 개시한 지역의 유효한 일치 건이 하나라도 있으면 가입 증표를 무효(`INVALID`)로 바꾸고 같은 거래에서 새 첫 로그인 확인값을 발급한다. `FIRST_LOGIN` 신청이 이미 있으면 그 신청의 `flowId`를 유지하고 신청이 없을 때만 새로 발급한다. 200 `FIRST_LOGIN_REQUIRED`로 답하며 계정은 새로 만들지 않는다. `PHONE` 제시 목록·선택과 제출한 아이디·비밀번호는 폐기한다. `PHONE` 동의를 저장하지 않는다.
- 전환 뒤에는 API-ACC-17과 같이 `nextStep`을 따른다. `CONSENT`면 새 `flowId`와 `FIRST_LOGIN`으로 [API-POL-04](../policy/Policy_API명세서.md#api-pol-04) 목록을 받아 [API-ACC-18](#api-acc-18)에 동의를 제출한다. `CONSENT_RETRY`면 새 목록 없이 API-ACC-18에서 저장한 신청을 재확인한다. `COMPLETION`이면 동의가 승인됐으므로 [API-ACC-19](#api-acc-19)에서 아이디·비밀번호를 정한다. 전환 응답을 잃었거나 확인값이 만료되면 첫 로그인 문자 인증부터 다시 한다.
- 정상·탈퇴 처리 중 계정의 번호 또는 위 전환 조건을 충족하지 않는 첫 로그인 전 계정의 번호면 증표 무효를 커밋한 뒤 409 `ACC_PHONE_UNAVAILABLE`로 답한다. 기존 계정·세션·소셜 연결·이관 건을 유지한다. 어느 항목이 달랐는지 공개하지 않고 로그인·이관 첫 로그인·아이디 찾기·고객센터를 함께 안내한다. 거절·전환으로 소진한 증표를 다시 쓰면 409 `ACC_SIGNUP_PROOF_INVALID`다.
- 신규 가입 아이디의 중복은 이 제출에서만 확인한다. 가입 화면용 아이디 중복 확인 API는 두지 않는다(D-ACC-61).
- 일반 가입의 동의 기록은 Policy F-POL-09 가입 필수 동의 기록([API-POL-16](../policy/Policy_API명세서.md#api-pol-16))을 3초 안에 부른다. 결과를 모르면 `PENDING`으로 답하고 앱은 같은 증표·같은 입력으로 다시 제출한다.
- 이 API는 세션을 만들지 않는다. 가입 뒤 API-ACC-08로 로그인한다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| body | signupProof | string | Y | 가입 증표 | API-ACC-03에서 받은 값 |
| body | phone | string | Y | 전화번호 | 증표의 전화번호와 같아야 함 |
| body | loginId | string | Y | 시민 아이디 | 1.2의 형식. 소문자로 바꿔 저장 |
| body | password | string | Y | 비밀번호 | 1.2의 형식 |
| body | name | string | Y | 이름 | 2~30자. 본인 대조값(`PHONE_NAME`)을 만드는 데 씀 |
| body | birthDate | string | Y | 생년월일 | `YYYY-MM-DD` 형식의 실제 날짜. 요청 검증 시 한국 시간 기준 오늘까지 허용. 전화번호와 함께 생년월일 대조값을 만듦 |
| body | consent.flowType | string | Y | 절차 유형 | `PHONE` |
| body | consent.flowId | string | Y | 가입 절차 식별값 | 증표와 함께 받은 값. 앱이 [API-POL-04](../policy/Policy_API명세서.md#api-pol-04)로 목록을 받을 때도 이 값을 씀 |
| body | consent.presentationId | string | Y | 제시 목록 번호 | API-POL-04가 준 값 |
| body | consent.choices[] | array | Y | 제시된 문서 항목별 선택. `versionId`(문서 버전), `itemCode`(항목 코드), `isAgreed`. [API-POL-16](../policy/Policy_API명세서.md#api-pol-16)의 `choices`와 같은 구조로 그대로 넘김 | 제시 목록의 모든 항목을 한 번씩 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.result | string | N | `COMPLETED` 가입 완료(F-ACC-01 A3의 재조회 포함), `PENDING` 동의 기록 미확정이라 가입 처리 중 유지(F-ACC-01 E6, S1 E1), `FIRST_LOGIN_REQUIRED` 이관 첫 로그인 절차로 전환 |
| 200 | data.userId | string | Y | 회원 번호. `COMPLETED`일 때만 |
| 200 | data.recoveryCode | string | Y | 초기 발급 또는 사용 후 교체에 한해 최초 성공 응답에서만 표시. 중복 시 null |
| 200 | data.signupRequestId | string | Y | 가입 요청 번호. `FIRST_LOGIN_REQUIRED`이면 null |
| 200 | data.firstLoginProof | string | Y | `FIRST_LOGIN_REQUIRED`일 때만 발급하는 첫 로그인 확인값. 발급 후 30분 미만 유효 |
| 200 | data.firstLoginProofExpiresAt | string | Y | `FIRST_LOGIN_REQUIRED`일 때만 확인값 만료 시각 |
| 200 | data.flowId | string | Y | `FIRST_LOGIN_REQUIRED`일 때만 첫 로그인 절차 식별값. 진행 중인 첫 로그인 신청이 있으면 그 신청의 값 |
| 200 | data.nextStep | string | Y | `FIRST_LOGIN_REQUIRED`일 때만 `CONSENT`(새 동의), `CONSENT_RETRY`(기존 신청 재확인), `COMPLETION`(승인 후 자격 설정) |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 409 | ACC_PHONE_UNAVAILABLE | 정상·탈퇴 처리 중 계정의 번호 또는 첫 로그인 전환 불가(불일치·개시 전 등). 같은 안내와 증표 무효 처리 | F-ACC-01 E1·A5~A7 |
| 409 | ACC_SIGNUP_IN_PROGRESS | 다른 신청이 10분 이하 가입 처리 중 | F-ACC-01 E1 |
| 409 | ACC_LOGIN_ID_TAKEN | 이미 쓰이는 아이디. 가입을 접수하지 않고 증표는 발급됨으로 둠. 다른 아이디로 다시 제출 | F-ACC-01 E7 |
| 409 | ACC_SIGNUP_PROOF_INVALID | 전화번호 불일치, 발급됨 증표 만료·무효, 사용 중 증표의 입력 불일치(생년월일을 받기 전에 접수해 대조할 수 없는 신청 포함), 완료 결과 조회 조건 미충족 | F-ACC-01 E4 |
| 409 | ACC_CONSENT_REJECTED | policy가 미저장 요청을 최종 거절(목록 만료, 필수 동의 누락, 대상·버전 불일치). 가입 처리 중 계정을 지우고 증표를 무효로 하며 EV-ACC-01을 남김. 새 증표와 새 제시 목록으로 다시 제출 | F-ACC-01 E6, S1 E2 |

```http
POST /account/signups/phone HTTP/1.1
Content-Type: application/json

{
  "signupProof": "sp_9f2c1a7e5b3d4c6e8a0b1c2d3e4f5a6b",
  "phone": "01000000000",
  "loginId": "modu2026",
  "password": "Ride!2026go",
  "name": "김모두",
  "birthDate": "1995-04-12",
  "consent": {
    "flowType": "PHONE",
    "flowId": "0193d4e7-1da0-7fa4-a501-f4c7b1632101",
    "presentationId": "0193d4e7-1da0-7fa4-a501-f4c7b1632102",
    "choices": [
      { "versionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632151", "itemCode": "TERMS_OF_SERVICE", "isAgreed": true },
      { "versionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632152", "itemCode": "LOCAL_POLICY", "isAgreed": true }
    ]
  }
}
```

```json
{
  "data": {
    "result": "COMPLETED",
    "recoveryCode": "example-only",
    "userId": "0193d4e7-1da0-7fa4-a501-f4c7b1632001",
    "signupRequestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632103"
  }
}
```

이관 첫 로그인으로 전환하는 응답 예시

```json
{
  "data": {
    "result": "FIRST_LOGIN_REQUIRED",
    "userId": null,
    "recoveryCode": null,
    "signupRequestId": null,
    "firstLoginProof": "fl_2a3b4c5d6e7f8091a2b3c4d5e6f70819",
    "firstLoginProofExpiresAt": "2026-12-19T10:33:00+09:00",
    "flowId": "0193d4e7-1da0-7fa4-a501-f4c7b1632121",
    "nextStep": "CONSENT"
  }
}
```

<a id="api-acc-05" name="api-acc-05"></a>

### 2.5 API-ACC-05 소셜 인가 시작(로그인)

- POST `/account/social/login-authorizations` · F-ACC-02 시민 소셜 로그인(1단계) · D-ACC-13
- 소셜 인가 요청(5분)을 만들고 제공자 인증 화면 주소를 준다. Gateway가 IP 기준 한도만 센다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| body | provider | string | Y | 제공자 | `KAKAO`, `NAVER` |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.authorizationId | string | N | 소셜 인가 요청 번호(state로도 씀) |
| 200 | data.authorizeUrl | string | N | 제공자 인증 화면 주소 |
| 200 | data.expiresAt | string | N | 인가 요청 만료 시각(5분) |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 503 | ACC_SOCIAL_PROVIDER_UNAVAILABLE | 제공자 설정을 읽지 못함 | F-ACC-02 E1 |

```http
POST /account/social/login-authorizations HTTP/1.1
Content-Type: application/json

{"provider":"KAKAO"}
```

```json
{
  "data": {
    "authorizationId": "0193d4e7-1da0-7fa4-a501-f4c7b1632110",
    "authorizeUrl": "https://kauth.kakao.com/oauth/authorize?client_id=moduta&state=0193d4e7-1da0-7fa4-a501-f4c7b1632110",
    "expiresAt": "2026-12-19T10:05:00+09:00"
  }
}
```

<a id="api-acc-06" name="api-acc-06"></a>

### 2.6 API-ACC-06 소셜 콜백 완료(로그인)

- POST `/account/social/login-callbacks` · F-ACC-02 시민 소셜 로그인(2~5단계, A1, A8) · S2 세션 발급 · R-ACC-03·06
- 앱은 인가 코드와 인가 요청 번호를 보낸다. account가 제공자·회원 고유번호로 기존 연결만 조회한다. 미연결이면 `NOT_LINKED`를 돌려준다. 이때 계정·세션·가입 증표를 만들거나 전화번호로 연결하지 않는다. 기존 회원은 일반 로그인 후 API-ACC-22·23으로 새 인가를 시작한다. 앱은 “연결된 모두타 계정이 없습니다”라고 안내한다. 신규 이용자에게는 전화번호 회원가입, 이관 회원에게는 첫 로그인 경로를 함께 제공한다. 연결된 계정의 전화번호가 떼인 경우 API-ACC-91에서 쓸 번호 재인증 확인값을 준다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| body | authorizationId | string | Y | 소셜 인가 요청 번호 | API-ACC-05에서 받은 값. 한 번만 사용 |
| body | code | string | Y | 제공자 인가 코드 | — |
| body | isAutoLogin | boolean | Y | 자동 로그인 선택 | — |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.result | string | N | `LOGGED_IN` 로그인 완료, `NOT_LINKED` 미연결, `PHONE_REQUIRED` 번호 등록 필요 |
| 200 | data.session | object | Y | 1.2의 로그인 응답. `LOGGED_IN`일 때만 |
| 200 | data.rephoneProof | string | Y | 번호 재인증 확인값. `PHONE_REQUIRED`일 때만. 10분 미만, 1회 |
| 200 | data.rephoneProofExpiresAt | string | Y | 확인값 만료 시각 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | ACC_SOCIAL_AUTH_INVALID | 인가 요청과 맞지 않음·만료·이미 사용 | F-ACC-02 E1 |
| 503 | ACC_SOCIAL_PROVIDER_UNAVAILABLE | 제공자 응답 없음 | F-ACC-02 E1 |
| 409 | ACC_WITHDRAWAL_IN_PROGRESS | 연결 계정이 탈퇴 처리 중 | F-ACC-02 E2 |
| 409 | ACC_SESSION_NOT_ISSUED | 세션 발급 실패. 같은 제공자로 처음부터 다시 로그인 | F-ACC-02 E6, S2 E1 |
| 503 | ACC_SESSION_SYNC_FAILED | 이전 세션의 변경 준비 실패. 기존 세션은 그대로 | F-ACC-02 E6, S2 E3 |

```http
POST /account/social/login-callbacks HTTP/1.1
Content-Type: application/json

{"authorizationId":"0193d4e7-1da0-7fa4-a501-f4c7b1632110","code":"q1w2e3r4t5","isAutoLogin":true}
```

```json
{
  "data": {
    "result": "NOT_LINKED",
    "session": null,
    "rephoneProof": null,
    "rephoneProofExpiresAt": null
  }
}
```

<a id="api-acc-08" name="api-acc-08"></a>

### 2.8 API-ACC-08 시민 로그인

- 저장 보호와 키 오류는 1.3을 따른다. 아이디와 비밀번호 검증에 성공해도 번호 재등록이 필요한 경우 기존 PHONE_REQUIRED 절차를 유지한다.

- POST `/account/logins/citizen` · F-ACC-03 로그인(A2 포함) · S2 세션 발급 · R-ACC-06·12·15 · D-ACC-61·63·69
- 아이디와 비밀번호로 로그인한다. 받은 아이디는 소문자로 바꿔 비교한다. 새 로그인은 이전 세션을 끝낸다(끝낸 세션마다 EV-ACC-02). Gateway가 IP, IP+아이디 기준 한도를 먼저 센다.
- 계정 없음, 비밀번호 틀림, 첫 로그인 전, 가입 처리 중, 탈퇴는 구분 없이 같은 오류로 답한다. 아이디 등록 여부를 드러내지 않는다.
- 전화번호가 떼인 계정(R-ACC-15)은 아이디·비밀번호 확인까지만 하고 세션 대신 `PHONE_REQUIRED`와 번호 재인증 확인값을 준다(F-ACC-03 A2). 앱은 API-ACC-80(`purpose = CHANGE`)·81로 새 번호를 인증하고 [API-ACC-91](#api-acc-91)로 등록한 뒤 다시 로그인한다. 확인값은 로그인 토큰으로 쓸 수 없다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| body | loginId | string | Y | 시민 아이디 | 1.2의 형식 |
| body | password | string | Y | 비밀번호 | 64자 이하 |
| body | isAutoLogin | boolean | Y | 자동 로그인 선택 | true면 세션 절대 수명 14일, false면 24시간 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.result | string | N | `LOGGED_IN` 로그인, `PHONE_REQUIRED` 전화번호가 떼여 새 번호 인증이 필요(F-ACC-03 A2) |
| 200 | data.session | object | Y | 1.2의 로그인 응답. `LOGGED_IN`일 때만 |
| 200 | data.rephoneProof | string | Y | 번호 재인증 확인값. `PHONE_REQUIRED`일 때만. 10분 미만, 1회 |
| 200 | data.rephoneProofExpiresAt | string | Y | 확인값 만료 시각 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 401 | ACC_LOGIN_FAILED | 계정 없음, 비밀번호 틀림, 첫 로그인 전·가입 처리 중·탈퇴 | F-ACC-03 E1 |
| 409 | ACC_WITHDRAWAL_IN_PROGRESS | 탈퇴 처리 중. 새 로그인 거절, 기존 세션은 처리 중 제한 세션으로 유지 | F-ACC-03 E2 |
| 409 | ACC_CREDENTIAL_CHANGED | 검증한 자격이 바뀌었거나 확인 불가. 최신 비밀번호로 다시 로그인 | F-ACC-03 E5, S2 E2 |
| 409 | ACC_SESSION_NOT_ISSUED | 계정 상태상 발급 불가이거나 발급한 세션이 반환 전에 교체·종료됨 | F-ACC-03 E5, S2 E1 |
| 503 | ACC_SESSION_SYNC_FAILED | 이전 세션의 변경 준비 실패. 기존 세션은 그대로 | S2 E3 |

```http
POST /account/logins/citizen HTTP/1.1
Content-Type: application/json

{"loginId":"modu2026","password":"Ride!2026go","isAutoLogin":false}
```

```json
{
  "data": {
    "result": "LOGGED_IN",
    "session": {
      "accessToken": "eyJhbGciOiJSUzI1NiIsImtpZCI6ImsxIn0.e30.c2ln",
      "refreshToken": "rt_5c1d2e3f4a5b6c7d8e9f0a1b2c3d4e5f",
      "accessExpiresAt": "2026-12-19T10:30:00+09:00",
      "sessionAbsoluteExpiresAt": "2026-12-20T10:00:00+09:00",
      "sessionType": "NORMAL",
      "roleCode": "CITIZEN",
      "tenantId": null,
      "isChangeRequired": false,
      "isReadyPending": false
    },
    "rephoneProof": null,
    "rephoneProofExpiresAt": null
  }
}
```

<a id="api-acc-09" name="api-acc-09"></a>

### 2.9 API-ACC-09 관리자 로그인

- POST `/account/logins/admin` · F-ACC-03 로그인(A1 포함) · S2 세션 발급 · R-ACC-06
- ROOT, 중앙·지자체 관리자, 청구 운영 담당자가 고정 로그인 ID로 로그인한다. 임시 비밀번호면 최초 변경 제한 세션, 지자체 MASTER가 최초 변경을 마쳤지만 준비 전환이 미확인이면 준비 확인 대기 세션을 준다. 청구 운영 담당자는 이때의 계정 상태 버전을 세션에 고정한다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| body | loginId | string | Y | 고정 로그인 ID | 4~40자 |
| body | password | string | Y | 비밀번호 | 64자 이하 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data | object | N | 1.2의 로그인 응답 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 401 | ACC_LOGIN_FAILED | 계정 없음, 비밀번호 틀림 | F-ACC-03 E1 |
| 403 | ACC_ACCOUNT_STOPPED | 사용 중지(관리자 중지). 상위 관리자 문의 안내 | F-ACC-03 E3 |
| 403 | ACC_TENANT_TERMINATED | 사용 중지(운영 종료) | F-ACC-03 E3 |
| 403 | ACC_TEMP_PASSWORD_EXPIRED | 임시 비밀번호 만료(7일). 상위 관리자에게 재발급 요청 | F-ACC-03 E4 |
| 409 | ACC_CREDENTIAL_CHANGED | 검증한 자격이 바뀌었거나 확인 불가 | F-ACC-03 E5, S2 E2 |
| 409 | ACC_SESSION_NOT_ISSUED | 발급 불가이거나 반환 전에 교체·종료됨 | F-ACC-03 E5, S2 E1 |
| 503 | ACC_SESSION_SYNC_FAILED | 이전 세션의 변경 준비 실패 | S2 E3 |

```http
POST /account/logins/admin HTTP/1.1
Content-Type: application/json

{"loginId":"tnt_001_master","password":"Tmp#84kd92Lq"}
```

```json
{
  "data": {
    "accessToken": "eyJhbGciOiJSUzI1NiIsImtpZCI6ImsxIn0.e30.c2ln",
    "refreshToken": "rt_7a1d2e3f4a5b6c7d8e9f0a1b2c3d4e5f",
    "accessExpiresAt": "2026-12-19T10:30:00+09:00",
    "sessionAbsoluteExpiresAt": "2026-12-20T10:00:00+09:00",
    "sessionType": "FIRST_CHANGE_RESTRICTED",
    "roleCode": "TENANT_MASTER",
    "tenantId": "001",
    "isChangeRequired": true,
    "isReadyPending": false
  }
}
```

<a id="api-acc-10" name="api-acc-10"></a>

### 2.10 API-ACC-10 배송기사 로그인

- POST `/account/logins/driver` · F-ACC-03 로그인(A1 포함) · S2 세션 발급 · R-ACC-06
- 배송기사가 고정 로그인 ID(`drv_{지자체 번호}_{순번}`)로 로그인한다. 요청·응답은 API-ACC-09와 같고 중지 처리 중 거절이 더 있다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| body | loginId | string | Y | 고정 로그인 ID | 4~40자 |
| body | password | string | Y | 비밀번호 | 64자 이하 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data | object | N | 1.2의 로그인 응답 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 401 | ACC_LOGIN_FAILED | 계정 없음, 비밀번호 틀림 | F-ACC-03 E1 |
| 409 | ACC_DRIVER_STOP_IN_PROGRESS | 중지 처리 중. 새 로그인 거절, 기존 세션은 처리 중 제한 세션으로 유지 | F-ACC-03 E2 |
| 403 | ACC_ACCOUNT_STOPPED | 사용 중지(관리자 중지) | F-ACC-03 E3 |
| 403 | ACC_TENANT_TERMINATED | 사용 중지(운영 종료) | F-ACC-03 E3 |
| 403 | ACC_TEMP_PASSWORD_EXPIRED | 임시 비밀번호 만료 | F-ACC-03 E4 |
| 409 | ACC_CREDENTIAL_CHANGED | 검증한 자격이 바뀌었거나 확인 불가 | F-ACC-03 E5, S2 E2 |
| 409 | ACC_SESSION_NOT_ISSUED | 발급 불가이거나 반환 전에 교체·종료됨 | F-ACC-03 E5, S2 E1 |
| 503 | ACC_SESSION_SYNC_FAILED | 이전 세션의 변경 준비 실패 | S2 E3 |

```http
POST /account/logins/driver HTTP/1.1
Content-Type: application/json

{"loginId":"drv_001_0007","password":"Road!77pass"}
```

```json
{
  "data": {
    "accessToken": "eyJhbGciOiJSUzI1NiIsImtpZCI6ImsxIn0.e30.c2ln",
    "refreshToken": "rt_8b1d2e3f4a5b6c7d8e9f0a1b2c3d4e5f",
    "accessExpiresAt": "2026-12-19T10:30:00+09:00",
    "sessionAbsoluteExpiresAt": "2026-12-20T10:00:00+09:00",
    "sessionType": "NORMAL",
    "roleCode": "DRIVER",
    "tenantId": "001",
    "isChangeRequired": false,
    "isReadyPending": false
  }
}
```

<a id="api-acc-11" name="api-acc-11"></a>

### 2.11 API-ACC-11 토큰 재발급

- POST `/account/token-refreshes` · F-ACC-04 토큰 재발급 · R-ACC-06
- 공개 구역이라 Gateway가 세션을 보지 않는다. account가 리프레시 토큰이 현재 세션의 최신 토큰인지, 절대 만료 전인지 확인하고 같은 세션 안에서 한 번만 바꾼다. 절대 만료는 그대로다. 재발급으로 제한이 풀리지 않는다. 역할은 토큰에서 읽으므로 경로를 역할별로 나누지 않는다.
- 응답을 받지 못한 기기는 이전 리프레시 토큰을 다시 보내지 않는다(F-ACC-04 E4). 다시 보내면 재사용 탐지로 세션이 끝난다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| body | refreshToken | string | Y | 리프레시 토큰 | 현재 세션의 최신 토큰 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.accessToken | string | N | 새 Access 토큰 |
| 200 | data.refreshToken | string | N | 새 리프레시 토큰 |
| 200 | data.accessExpiresAt | string | N | Access 토큰 만료 시각 |
| 200 | data.sessionAbsoluteExpiresAt | string | N | 세션 절대 만료 시각(바뀌지 않음) |
| 200 | data.sessionType | string | N | 지금 세션 종류. `PROCESSING_RESTRICTED` 포함 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 401 | ACC_TOKEN_INVALID | 다른 세션의 토큰, 절대 만료 지남, 계정을 쓸 수 없음. 다시 로그인 | F-ACC-04 E1 |
| 403 | ACC_LOGOUT_ONLY | 최초 변경 전이면서 중지 처리 중인 배송기사. 교체 없이 현재 세션 유지, 로그아웃만 가능 | F-ACC-04 E1 |
| 401 | ACC_TOKEN_REUSED | 이미 교체된 토큰이 다시 옴. 그 세션을 끝내고(시민·배송기사는 EV-ACC-02) 감사 기록 | F-ACC-04 E2 |
| 409 | ACC_SESSION_NOT_ISSUED | 바꾼 뒤 최종 확인 실패. 새 토큰을 주지 않고 이전 토큰도 못 씀 | F-ACC-04 E3 |
| — | (응답 없음) | 기기가 응답을 받지 못함. 서버 오류 코드 없음. 기기는 다시 로그인 | F-ACC-04 E4 |

```http
POST /account/token-refreshes HTTP/1.1
Content-Type: application/json

{"refreshToken":"rt_5c1d2e3f4a5b6c7d8e9f0a1b2c3d4e5f"}
```

```json
{
  "data": {
    "accessToken": "eyJhbGciOiJSUzI1NiIsImtpZCI6ImsxIn0.e30.bmV3",
    "refreshToken": "rt_6d2e3f4a5b6c7d8e9f0a1b2c3d4e5f60",
    "accessExpiresAt": "2026-12-19T11:00:00+09:00",
    "sessionAbsoluteExpiresAt": "2026-12-20T10:00:00+09:00",
    "sessionType": "NORMAL"
  }
}
```

<a id="api-acc-12" name="api-acc-12"></a>

### 2.12 API-ACC-12 현재 세션 직접 종료

- POST `/account/logouts` · F-ACC-05 로그아웃(A1, A2 포함) · R-ACC-06
- 공개 구역이다. account가 제출된 토큰의 진위·용도·역할과 세션 번호·버전을 검증하고, 원래 세션이 현재 세션과 같을 때만 끝낸다. 제한 세션도 이 경로로 로그아웃한다. 토큰을 새로 주지 않는다.
- Access 토큰이 유효하면 `accessToken`, 만료됐으면 같은 세션의 현재 `refreshToken` 하나를 보낸다(F-ACC-05 A1).
- 이번 요청으로 세션을 끝내면 `ENDED`로 답한다. 종료 기록에 실패한 뒤 같은 자격으로 재시도해 종료에 성공한 경우도 같다(F-ACC-05 E1). 시민·배송기사 세션을 실제로 끝낼 때만 [EV-ACC-02 세션 종료](#ev-acc-02)를 한 번 기록한다. 관리자 세션은 제외한다.
- [공통 설계 문서 6.3](../공통_설계문서.md#63-공통-예외)의 중복 요청 처리와 달리, 종료는 한 번만 처리하되 `result`는 요청 시점의 세션 상태에 따라 달라진다. 앞선 요청으로 종료한 뒤 같은 자격으로 다시 요청하면 `ENDED` 대신 `NOT_CURRENT`로 답한다(F-ACC-05 A2).
- 다른 로그인·자연 만료로 끝난 세션, 검증할 수 없는 자격, 이미 교체된 리프레시 토큰에도 `NOT_CURRENT`로 답한다. `NOT_CURRENT`일 때는 현재 세션을 변경하거나 EV-ACC-02 세션 종료를 추가로 기록하지 않는다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| body | accessToken | string | N | 종료할 세션의 Access 토큰 | 둘 중 하나는 필수 |
| body | refreshToken | string | N | Access 만료 때 같은 세션의 현재 리프레시 토큰 | 둘 중 하나는 필수 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.result | string | N | `ENDED` 이번 요청으로 세션을 종료함(종료 기록 실패 후 재시도 성공 포함). `NOT_CURRENT` 이미 종료됐거나 현재 세션과 일치하지 않거나 자격을 검증할 수 없어 세션을 변경하지 않음 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 503 | ACC_TEMPORARY_UNAVAILABLE | 종료를 기록하지 못함. 세션을 유지하고 EV-ACC-02 세션 종료를 기록하지 않음 | F-ACC-05 E1 |

연결 실패·응답 유실·503이면 원래 세션의 유효한 자격으로 종료만 다시 요청할 수 있다. 앱·웹은 `NOT_CURRENT`만으로 서버 세션이 끝났는지 알 수 없다.

| 앱·웹이 확인한 결과 | 서버의 세션 종료와 푸시 등록 해제 | 기기 정리와 안내 |
|---|---|---|
| 200 `ENDED` | 세션 종료를 확인한 결과다. account는 시민·배송기사의 푸시 등록 해제를 기다리지 않고 응답한다. | 해당 세션의 기기 로그인 정보를 지우고 로그인 화면을 보여 준다. 로컬 푸시 등록도 지울지는 미정이다(7장). |
| 200 `NOT_CURRENT` | 이번 요청으로 세션을 변경하거나 EV-ACC-02를 추가로 기록하지 않는다. 앞선 요청의 종료 통지는 뒤늦게 반영될 수 있다. | 해당 세션의 기기 로그인 정보와 로컬 푸시 등록을 지우고 “기기 로그아웃 완료, 서버 종료 미확인”을 안내한다(안, 프론트엔드 협의 전). |
| 종료 미확인(재시도 포기·실패, 유효한 자격이 없어 요청하지 못한 경우 포함) | 응답을 잃었다면 이미 종료됐을 수도 있어 푸시 등록 해제 여부도 알 수 없다. | `NOT_CURRENT`와 같은 기기 정리와 안내를 따른다(안, 프론트엔드 협의 전). |

notification은 EV-ACC-02를 비동기로 받아 해당 계정의 종료된 세션에 연결된 푸시 등록만 해제한다. 공용 기기에서 기사 A의 종료 통지가 기사 B의 로그인 뒤에 도착해도 B의 새 등록은 유지한다([F-NTF-04 계정 이벤트에 따른 푸시 등록 정리](../notification/Notification_기능명세서.md#ntf-f04)). 통지가 늦으면 그 사이 푸시가 한 번 전달될 수 있다(D-NTF-35).

```http
POST /account/logouts HTTP/1.1
Content-Type: application/json

{"accessToken":"eyJhbGciOiJSUzI1NiIsImtpZCI6ImsxIn0.e30.c2ln"}
```

```json
{
  "data": { "result": "ENDED" }
}
```

<a id="api-acc-13" name="api-acc-13"></a>

### 2.13 API-ACC-13 재설정 문자 확인 시작

- POST `/account/password-resets/challenges` · F-ACC-06 시민 비밀번호 재설정(1~3단계, A1) · R-ACC-04·12
- RESET 문자 확인을 시작한다. 미가입·상태 제한 여부와 관계없이 같은 형식으로 응답한다. 문자 확인은 API-ACC-81, 이름·생년월일 대조와 재설정은 API-ACC-14에서 한다.
- [설치 검증](#acc-installation-proof)을 켜면 발급할 때 설치 공개키를 등록한다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| body | phone | string | Y | 전화번호 | 국내 휴대전화 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.verificationId | string | N | 인증 요청 번호 |
| 200 | data.receiver | string | N | 문자 수신 번호 |
| 200 | data.message | string | N | 그대로 보낼 일회용 본문 |
| 200 | data.expiresAt | string | N | 생성 5분 후 |
| 200 | data.resendAvailableAt | string | N | 다시 요청할 수 있는 시각 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 429 | ACC_CODE_RESEND_LIMITED | 재요청 대기 중이거나 하루 한도 초과. 가입 여부와 관계없이 같은 기준. `Retry-After` 헤더에 남은 초 | F-ACC-06 E1 |

```http
POST /account/password-resets/challenges HTTP/1.1
Content-Type: application/json

{"phone":"01000000000"}
```

```json
{
  "data": { "verificationId":"0193d4e7-1da0-7fa4-a501-f4c7b1632321","receiver":"1666-3538","message":"MODUTA-sample-only","expiresAt":"2026-12-19T10:05:00+09:00", "resendAvailableAt": "2026-12-19T10:01:00+09:00" }
}
```

<a id="api-acc-14" name="api-acc-14"></a>

### 2.14 API-ACC-14 비밀번호 재설정

- POST `/account/password-resets` · F-ACC-06 시민 비밀번호 재설정(2~5단계) · R-ACC-04·15 · D-ACC-58·62·82
- 등록 번호의 문자 확인과 이름·생년월일 일치로 본인을 확인한다. 소셜 재인증이나 복구 코드는 받지 않는다. 문자 확인이 끝나지 않았으면 API-ACC-81에서 먼저 확인한다. 아이디와 비밀번호가 있는 정상 계정만 자격을 바꾸고 세션·갱신 수단을 폐기한다(세션마다 EV-ACC-02, 감사 기록 EV-ACC-06, 보안 알림 EV-ACC-11).
- [설치 검증](#acc-installation-proof)을 켜면 API-ACC-81과 별도로 이번 요청의 서명을 확인한 뒤 본인 대조를 진행한다.
- 공백을 모두 지운 이름과 생년월일을 각각 등록된 대조값과 확인한다. 하나라도 다르거나 기존 회원의 생년월일이 아직 없으면 거절한다. 등록 번호·비밀번호·세션은 유지한다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| body | phone | string | Y | 전화번호 | 국내 휴대전화 |
| body | verificationId | string | Y | 같은 목적의 인증 요청 번호 | 발급받은 UUID |
| body | name | string | Y | 이름 | 2~30자 |
| body | birthDate | string | Y | 생년월일 | `YYYY-MM-DD` |
| body | newPassword | string | Y | 새 비밀번호 | 1.2의 형식 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.result | string | N | `RESET` 비밀번호 재설정 완료 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | ACC_CODE_NOT_VERIFIED | 번호 미확인·만료, 이름·생년월일 불일치, 기존 생년월일 미등록, 대상 아님. 구분 없이 같은 안내 | F-ACC-06 E2 |
| 409 | ACC_PASSWORD_SAME | 새 비밀번호가 지금 비밀번호와 같음. 인증 요청을 소비하지 않음 | F-ACC-06 E3 |
| 409 | ACC_RESET_FAILED | 인증 요청 발급 뒤 계정 상태나 자격이 바뀌었거나 확인하지 못함. 번호·비밀번호·세션은 그대로 | F-ACC-06 E5 |
| 503 | ACC_SESSION_SYNC_FAILED | 세션 종료 준비 실패. 인증 요청과 기존 세션은 그대로 | D-ACC-36 |

```http
POST /account/password-resets HTTP/1.1
Content-Type: application/json

{"phone":"01000000000","verificationId":"0193d4e7-1da0-7fa4-a501-f4c7b1632321","name":"김모두","birthDate":"1995-04-12","newPassword":"New!2026ride"}
```

```json
{
  "data": { "result": "RESET" }
}
```

<a id="api-acc-15" name="api-acc-15"></a>

### 2.15 API-ACC-15 탈퇴 결과 조회

- POST `/account/withdrawal-results` · F-ACC-10 탈퇴 결과 조회 · R-ACC-07·09
- [API-ACC-76](#api-acc-76)으로 미리 받은 탈퇴 결과 확인 증표로 그 한 건의 결과만 본다. 로그인이 필요 없다. 접수부터 24시간 미만에만 볼 수 있고, 그 뒤에는 `EXPIRED`를 돌려준다. 개인정보·금액·거래 내용을 주지 않는다.
- 증표는 URL에 남기지 않으려고 본문으로 받는다. account는 증표의 해시(`receipt_hash`)만 저장한다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| body | receipt | string | Y | 탈퇴 결과 확인 증표 | 서버 발급값. 검증 실패 시 400 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.status | string | N | `PENDING` 처리 중, `CONFIRMED` 확정, `RESTORED` 거절 원복, `NOT_RECEIVED` 접수되지 않음(증표 발급 뒤 24시간 미만, F-ACC-10 E1), `EXPIRED` 확인 기간 경과(F-ACC-10 E3) |
| 200 | data.rejectCategory | string | Y | `RESTORED`일 때만 저장된 거절 사유 범주를 그대로 반환한다. 기존 기록의 `REQUEST_IN_PROGRESS`도 포함한다([API-ACC-26](#api-acc-26)) |
| 200 | data.canResubmit | boolean | N | 같은 증표로 다시 신청할 수 있는지. `NOT_RECEIVED`일 때만 true |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | ACC_INVALID_REQUEST | 증표 형식·무결성 오류 | F-ACC-10 E4(안) |
| 503 | ACC_RESULT_UNCONFIRMED | 원본 조회 실패·시간 초과. 다시 신청하지 않고 결과 조회만 다시 | F-ACC-10 E2 |
| 503 | ACC_TEMPORARY_UNAVAILABLE | 증표 검증 키 확인 실패. 복구 후 같은 증표로 다시 조회 | R-ACC-16 E1 |

```http
POST /account/withdrawal-results HTTP/1.1
Content-Type: application/json

{"receipt":"wr_3Zk9q1mT7vXc2LpR8sYd4HfN6bGa0JeUwQi5oKtB"}
```

```json
{
  "data": { "status": "RESTORED", "rejectCategory": "RENTAL_IN_PROGRESS", "canResubmit": false }
}
```

<a id="api-acc-16" name="api-acc-16"></a>

### 2.16 API-ACC-16 첫 로그인 문자 확인 시작

> API-ACC-16~19는 전환 전에 회원 번호가 발급된 종전 이관 계정에 한한다. 새 명단의 회원은 API-ACC-04로 가입한다. 전화번호만으로는 어느 경로에서도 이관 권리를 연결하지 않는다.

- POST `/account/first-logins/challenges` · F-ACC-30 이관 회원 첫 로그인(1단계, A2) · R-ACC-04·12
- FIRST_LOGIN 문자 확인을 시작한다. 대상 유무와 관계없이 같은 응답으로 기관과 회원 정보를 보호한다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| body | phone | string | Y | 이관에 쓴 전화번호 | 국내 휴대전화 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.verificationId | string | N | 인증 요청 번호 |
| 200 | data.receiver | string | N | 문자 수신 번호 |
| 200 | data.message | string | N | 그대로 보낼 일회용 본문 |
| 200 | data.expiresAt | string | N | 생성 5분 후 |
| 200 | data.resendAvailableAt | string | N | 다시 요청할 수 있는 시각 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 429 | ACC_CODE_RESEND_LIMITED | 재요청 대기 중이거나 하루 한도 초과. `Retry-After` 헤더에 남은 초 | F-ACC-30 E2 |

```http
POST /account/first-logins/challenges HTTP/1.1
Content-Type: application/json

{"phone":"01000000001"}
```

```json
{
  "data": { "verificationId":"0193d4e7-1da0-7fa4-a501-f4c7b1632321","receiver":"1666-3538","message":"MODUTA-sample-only","expiresAt":"2026-12-19T10:05:00+09:00", "resendAvailableAt": "2026-12-19T10:01:00+09:00" }
}
```

<a id="api-acc-17" name="api-acc-17"></a>

### 2.17 API-ACC-17 첫 로그인용 번호 인증·이름·생년월일 대조

- POST `/account/first-logins/verifications` · F-ACC-30 이관 회원 첫 로그인(2단계, A1) · R-ACC-04·15 · D-ACC-62·65·82·84
- 첫 로그인 목적의 문자가 일치하면 인증한 전화번호로 계정을 찾고, [API-ACC-61의 네 가지 기준](#api-acc-61)으로 입력한 이름·생년월일과 유효한 이관 건을 각각 대조한다. 기관 증빙은 받지 않는다. 개시한 지역의 일치 건이 하나 이상이면 입력과 계정에 묶인 첫 로그인 확인값(발급 후 30분 미만)을 준다. 이미 접수된 신청은 같은 결과를 이어 간다. 이 단계에서는 등록 건을 완료하거나 보류하지 않는다.
- 문자 일치 후 대조는 인증 요청마다 한 번이다. 모두 불일치하면 확인값을 발급하지 않고 인증 요청만 소진한다. 다시 대조하려면 새 문자 인증이 필요하다. 미도착·통신 장애는 소비하지 않는다. 어느 항목이나 기관에서 일치했는지 알리지 않는다.
- 그 회원의 이관 기록이 있는 지자체 가운데 서비스 개시(활성 전환 적용)가 기록된 곳이 하나도 없으면 확인값을 주지 않는다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| body | phone | string | Y | 전화번호 | 국내 휴대전화 |
| body | verificationId | string | Y | 같은 목적의 인증 요청 번호 | 발급받은 UUID |
| body | name | string | Y | 이름 | 2~30자. 공백을 모두 지운 뒤 대조. 정상 전환 때 이 이름을 저장 |
| body | birthDate | string | Y | 생년월일 | `YYYY-MM-DD` 형식의 실제 날짜로 한국 시간 기준 오늘까지 허용. 이관 원본에 값이 없어도 필수. 정상 전환 때 시민이 입력한 값을 암호화해 저장 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.result | string | N | VERIFIED, PENDING(미도착), CODE_UNUSABLE(만료·무효) |
| 200 | data.firstLoginProof | string | Y | 첫 로그인 확인값. `VERIFIED`일 때만 |
| 200 | data.firstLoginProofExpiresAt | string | Y | 확인값 만료 시각 |
| 200 | data.flowId | string | Y | 가입 절차 식별값. 기존 신청이 있으면 그 신청의 값 |
| 200 | data.remainingAttempts | integer | Y | 공개 흐름에서는 null |
| 200 | data.nextStep | string | Y | `CONSENT` 동의 제출(API-ACC-18), `CONSENT_RETRY` 결과 미확정인 기존 신청을 같은 입력으로 재개(F-ACC-30 A1), `COMPLETION` 승인된 신청이 있어 아이디·비밀번호 설정(API-ACC-19, F-ACC-30 A1), `LOGIN` 이미 정상 계정(F-ACC-30 A2) |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 409 | ACC_FIRST_LOGIN_UNAVAILABLE | 인증 뒤 확인해 보니 대상이 없거나 정리·탈퇴로 진행할 수 없음. 로그인 또는 기관 문의 안내 | F-ACC-30 E1 |
| 409 | ACC_FIRST_LOGIN_IDENTITY_MISMATCH | 유효한 이관 건 중 일치하는 건이 없음. 인증 요청만 소비하고 계정과 이관 건은 유지 | F-ACC-30 E8 |
| 409 | ACC_SERVICE_NOT_OPENED | 일치하는 유효 건이 있는 지자체가 모두 서비스 개시 전 | F-ACC-30 E10 |

```http
POST /account/first-logins/verifications HTTP/1.1
Content-Type: application/json

{"phone":"01000000001","verificationId":"0193d4e7-1da0-7fa4-a501-f4c7b1632321","name":"박이관","birthDate":"1990-03-15"}
```

```json
{
  "data": {
    "result": "VERIFIED",
    "firstLoginProof": "fl_2a3b4c5d6e7f8091a2b3c4d5e6f70819",
    "firstLoginProofExpiresAt": "2026-12-19T10:33:00+09:00",
    "flowId": "0193d4e7-1da0-7fa4-a501-f4c7b1632121",
    "remainingAttempts": null,
    "nextStep": "CONSENT"
  }
}
```

<a id="api-acc-18" name="api-acc-18"></a>

### 2.18 API-ACC-18 첫 로그인 동의 제출·재개

- POST `/account/first-logins/consents` · F-ACC-30 이관 회원 첫 로그인(3~4단계, A1) · R-ACC-05
- API-ACC-04로 전환했거나 API-ACC-17에서 인증을 마친 앱은 `nextStep`이 `CONSENT`일 때 Policy F-POL-04 가입 필수 동의 대상 확인([API-POL-04](../policy/Policy_API명세서.md#api-pol-04))에서 이관 회원 첫 로그인용 제시 목록을 받아 보여 준 뒤 선택을 제출한다. account가 신청과 선택을 기록하고 Policy F-POL-09 가입 필수 동의 기록([API-POL-16](../policy/Policy_API명세서.md#api-pol-16))에 회원 번호·가입 요청 번호와 함께 요청한다. 기존 신청이 있으면 저장한 요청 번호와 처음 입력으로 이어 가고 다른 입력으로 덮어쓰지 않는다.
- 제시 목록 조회 실패(F-ACC-30 E4)는 앱이 이 API를 부르기 전의 일이라 서버 응답이 없다. 앱은 목록부터 다시 조회한다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| body | firstLoginProof | string | Y | 첫 로그인 확인값 | API-ACC-04의 전환 응답 또는 API-ACC-17에서 받은 값 |
| body | consent | object | 조건부 | 새 동의는 필수. `CONSENT_RETRY`로 저장된 신청을 재확인할 때만 생략 가능 | `flowType`은 `FIRST_LOGIN`. 확인값에 연결된 `flowId`와 해당 절차의 제시 목록만 허용. 재확인 시 서버가 최초 입력을 사용하며 다른 값으로 제출하면 409 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.result | string | N | `APPROVED` 동의 승인(목록 기한이 지난 뒤 확인된 기존 승인 포함), `PENDING` 결과 미확정이라 정상 전환 보류(F-ACC-30 E5) |
| 200 | data.signupRequestId | string | N | 가입 요청 번호 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 409 | ACC_FIRST_LOGIN_PROOF_INVALID | 확인값 만료·유실·대상 불일치. 1단계부터 다시 인증 | F-ACC-30 E3 |
| 409 | ACC_FIRST_LOGIN_UNAVAILABLE | 대상이 정리·탈퇴로 진행 불가 | F-ACC-30 E1 |
| 409 | ACC_CONSENT_REJECTED | 미저장 신청이 목록 만료·동의 누락·내용 불일치로 최종 거절됨. 그 신청만 끝내고 EV-ACC-01을 남김. 회원 번호는 유지하고 새 목록·새 요청으로 다시 제출(계정은 지우지 않음) | F-ACC-30 E6 |
| 409 | ACC_CONSENT_INPUT_CONFLICT | 미확정인 기존 신청과 다른 입력 | F-ACC-30 A1 |

```http
POST /account/first-logins/consents HTTP/1.1
Content-Type: application/json

{
  "firstLoginProof": "fl_2a3b4c5d6e7f8091a2b3c4d5e6f70819",
  "consent": {
    "flowType": "FIRST_LOGIN",
    "flowId": "0193d4e7-1da0-7fa4-a501-f4c7b1632121",
    "presentationId": "0193d4e7-1da0-7fa4-a501-f4c7b1632122",
    "choices": [
      { "versionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632151", "itemCode": "TERMS_OF_SERVICE", "isAgreed": true },
      { "versionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632152", "itemCode": "LOCAL_POLICY", "isAgreed": true }
    ]
  }
}
```

```json
{
  "data": { "result": "APPROVED", "signupRequestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632123" }
}
```

<a id="api-acc-19" name="api-acc-19"></a>

### 2.19 API-ACC-19 첫 로그인 아이디·비밀번호 설정

- POST `/account/first-logins/completions` · F-ACC-30 이관 회원 첫 로그인(5~6단계, A2, P1) · R-ACC-13·14 · D-ACC-61·66·78·79·80·82~84
- 인증·승인과 현재 상태, 아이디가 이미 쓰이는지를 다시 확인하고 API-ACC-04 또는 API-ACC-17에서 확인값에 묶은 이름·생년월일과 아이디·비밀번호를 저장해 같은 회원 번호를 정상으로 바꾼다. 정상 전환일이 가입일이다. 같은 트랜잭션에서 아래 기준으로 이번에 완료한 등록 건만 [EV-ACC-12](#ev-acc-12)(안)에 담아 지역별로 한 건씩 남기고 해당 건의 `firstLoginCompletedAt`에 같은 완료 시각을 저장한다. 토큰과 이관 자료는 주지 않는다. 로그인은 API-ACC-08로 한다.
- [API-ACC-93](#api-acc-93) 개시 뒤 철회와 같은 계정 행을 잠근 뒤 유효한 대상과 승인 상태를 다시 확인한다. 철회가 먼저 커밋됐으면 해당 건을 제외하고, 개시한 지역에 유효한 일치 건이 하나도 없으면 409 `ACC_FIRST_LOGIN_UNAVAILABLE`로 끝낸다. 이전 동의 승인만으로 계정이나 연결을 복구하지 않는다. API-ACC-18·19는 계정과 확인값을 함께 파기한 뒤에도 서버 서명과 발급 시각으로 유효기간 안의 확인값이면 `ACC_FIRST_LOGIN_UNAVAILABLE`, 서명이 틀렸거나 만료됐으면 `ACC_FIRST_LOGIN_PROOF_INVALID`로 구분한다.
- **등록 건별 판정**(D-ACC-80) · 계정 잠금 뒤 서버에서 정상 전환 시각을 한 번 정한다. 로그인 허용 판정과 등록 건별 완료 판정, 가입 시각, `firstLoginCompletedAt`, EV-ACC-12의 `completedAt`에 같은 값을 쓴다. 확정 이후 저장하는 동안 기한이 지나도 다시 시각을 구하지 않는다. 로그인 허용에는 개시된 지역의 유효한 일치 건이 하나 이상 필요하다. 완료 대상은 지자체·기관별로 따로 고른다. 보관 만료 시각과 같거나 늦은 미완료 건은 정리 작업 전이어도 만료로 닫고 완료 시각·통지 번호를 기록하지 않는다. 운영 종료·보류 건은 제외하고, 개시 뒤 만료 시각 누락은 개시 전으로 간주하지 않는다. 기간 미수신 건은 완료·통지에서 제외한다. 기간을 수신한 개시 전 지역의 일치 건도 완료 통지에 포함하되 권리 전송은 개시 뒤에 한다.
- **부분 일치**(D-ACC-84) · 확정 시각에 유효한 건을 다시 대조한다. 키 교체 뒤에도 [항목별 대조 키 선택](Account_ERD.md#acc-first-login-key-versions)에 따라 이전 버전으로 확인한 불일치를 보류한다. 버전이 달라 확인할 수 없는 건은 불일치로 처리하지 않는다. 일치 건만 완료하고, 나머지 불일치 건은 같은 거래에서 `NAME_MISMATCH` 또는 `BIRTH_DATE_MISMATCH`로 보류한다. 해당 건에는 완료 시각을 기록하지 않고 [EV-ACC-13](#ev-acc-13)(안)을 남긴다. [API-ACC-62](#api-acc-62)에서 보류 해제를 확인하기 전에는 본인 이관 내역과 권리 전송에서 제외한다. 개시한 지역의 유효한 일치 건이 하나도 남지 않으면 정상 전환·부분 보류·통지를 모두 하지 않는다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| body | firstLoginProof | string | Y | 첫 로그인 확인값 | API-ACC-04의 전환 응답 또는 API-ACC-17에서 받은 값 |
| body | loginId | string | Y | 시민 아이디 | 1.2의 형식. 소문자로 바꿔 저장 |
| body | newPassword | string | Y | 새 비밀번호 | 1.2의 형식 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.result | string | N | `COMPLETED` 정상 전환, `ALREADY_ACTIVE` 이미 정상 계정이라 바꾸지 않음. 기존 로그인 안내(F-ACC-30 A2) |
| 200 | data.recoveryCode | string | Y | 초기 발급 또는 사용 후 교체에 한해 최초 성공 응답에서만 표시. 중복 시 null |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 409 | ACC_FIRST_LOGIN_PROOF_INVALID | 확인값 만료·유실·대상 불일치 | F-ACC-30 E3 |
| 409 | ACC_FIRST_LOGIN_UNAVAILABLE | 철회·만료 등으로 개시한 지역의 유효한 일치 건이 사라졌거나 탈퇴로 진행 불가 | F-ACC-30 E1 |
| 409 | ACC_CONSENT_NOT_APPROVED | 승인된 동의가 없음. API-ACC-18부터 | F-ACC-30 E5 |
| 409 | ACC_LOGIN_ID_TAKEN | 이미 쓰이는 아이디. 정상 전환하지 않고 승인 기록을 유지. 다른 아이디로 다시 제출 | F-ACC-30 E9 |
| 400 | ACC_INVALID_REQUEST | 아이디·비밀번호 누락·형식 오류. 승인 기록은 유지하고 다시 제출 | F-ACC-30 E7 |
| 503 | ACC_TEMPORARY_UNAVAILABLE | 저장 실패. 결과를 모르면 다시 제출해 전환 여부를 먼저 확인(`ALREADY_ACTIVE`) | F-ACC-30 E7 |

```http
POST /account/first-logins/completions HTTP/1.1
Content-Type: application/json

{"firstLoginProof":"fl_2a3b4c5d6e7f8091a2b3c4d5e6f70819","loginId":"movein01","newPassword":"Move!2026in"}
```

```json
{
  "data": { "result": "COMPLETED", "recoveryCode":"example-only" }
}
```

### 2.B 본인 구역(`/me/account`)

<a id="api-acc-20" name="api-acc-20"></a>

### 2.20 API-ACC-20 비밀번호 변경

- PUT `/me/account/password` · F-ACC-07 비밀번호 변경(A1 포함) · S2 세션 발급 · R-ACC-06
- 1.2에 따라 Gateway가 API-ACC-20·26·86·95를 회원별로 합산한다. 한도 초과(429) 또는 카운터 장애(503) 시 Account에 전달되지 않는다. 임시 비밀번호의 최초 변경도 포함한다.
- 모든 역할이 쓴다. 이 경로만 최초 변경 제한 세션이 통과한다(Gateway가 판정). 일반 변경은 현재 세션을 유지하고, 시민이면 쓰지 않은 재설정 인증 요청을 무효로 한다.
- 최초 변경(F-ACC-07 A1)은 임시 비밀번호가 유효할 때만 적용하고 원래 제한 세션을 끝낸 뒤 새 세션을 준다. 지자체별 첫 변경 때만 [EV-ACC-07](#ev-acc-07)과 준비 확인 작업을 같은 트랜잭션에 남기고, 준비 전환을 확인하기 전까지 새 세션은 준비 확인 대기다. [구버전 통지가 유실된 경우](#acc-legacy-ready)에는 재발급 후 실제 변경 시각만 기록하고 등록 대기 확인 전에는 발행하지 않는다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-ID | string | Y | 계정 번호 | Gateway가 붙임 |
| header | X-Session-ID | string | Y | 세션 번호 | Gateway가 붙임. 현재 세션과 대조 |
| body | currentPassword | string | Y | 현재 비밀번호. 최초 변경이면 임시 비밀번호 | 64자 이하 |
| body | newPassword | string | Y | 새 비밀번호 | 1.2의 형식 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.result | string | N | `CHANGED` 변경함, `CHANGED_LOGIN_REQUIRED` 최초 변경은 확정했으나 새 세션 발급 실패. 새 비밀번호로 다시 로그인(F-ACC-07 E4) |
| 200 | data.session | object | Y | 1.2의 로그인 응답. 최초 변경에 성공했을 때만 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | ACC_PASSWORD_MISMATCH | 현재 비밀번호 틀림 | F-ACC-07 E1 |
| 409 | ACC_PASSWORD_SAME | 새 비밀번호가 현재 비밀번호·로그인 ID와 같음 | F-ACC-07 E2 |
| 403 | ACC_TEMP_PASSWORD_EXPIRED | 임시 비밀번호 만료 | F-ACC-07 E3 |
| 403 | ACC_LOGOUT_ONLY | 최초 변경 전 기사가 중지 처리 중이 됨. 로그아웃만 가능 | F-ACC-07 E3 |
| 409 | ACC_CREDENTIAL_CHANGED | 확정 전에 세션·자격 증명이 교체·종료됐거나 변경 권한을 잃음. 기존 비밀번호와 세션은 그대로 | F-ACC-07 E5 |
| 503 | ACC_SESSION_SYNC_FAILED | 최초 변경 확정 전에 기존 세션의 변경 준비 실패. 임시 비밀번호와 제한 세션은 그대로 | D-ACC-36 |

```http
PUT /me/account/password HTTP/1.1
X-User-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632010
X-User-Role: TENANT_MASTER
X-User-Tenant-ID: 001
X-Session-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632201
X-Session-Version: 1
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632901
Content-Type: application/json

{"currentPassword":"Tmp#84kd92Lq","newPassword":"Seoul!2026adm"}
```

```json
{
  "data": {
    "result": "CHANGED",
    "session": {
      "accessToken": "eyJhbGciOiJSUzI1NiIsImtpZCI6ImsxIn0.e30.c2ln",
      "refreshToken": "rt_9c1d2e3f4a5b6c7d8e9f0a1b2c3d4e5f",
      "accessExpiresAt": "2026-12-19T10:35:00+09:00",
      "sessionAbsoluteExpiresAt": "2026-12-20T10:05:00+09:00",
      "sessionType": "READY_CHECK_PENDING",
      "roleCode": "TENANT_MASTER",
      "tenantId": "001",
      "isChangeRequired": false,
      "isReadyPending": true
    }
  }
}
```

<a id="api-acc-21" name="api-acc-21"></a>

### 2.21 API-ACC-21 내 정보 조회

- GET `/me/account` · F-ACC-08 시민 내 정보 조회 · R-ACC-01·10·14
- 정상 계정의 시민 본인. 이관 회원에게는 본인과 연결한 기존 기관·서비스명과 지자체 번호만 더 준다. 앱은 이 지자체 번호로 지역 integration의 [API-ITG-07](../integration/Integration_API명세서.md) 본인 이관 진행 조회를 부른다. 가입 동의 이력은 앱이 policy에서 따로 받는다.
- `migrationSources[].orgName`은 Account 설정 `moduta.account.migration.agencies[]`에서 `tenant-id`와 `legacy-org-id`가 모두 일치하는 승인 표시명(`org-name`)을 쓴다. `serviceName`은 해당 기관의 사전 검사에서 가져온다. 계정 등록 요청의 기관 식별값을 화면에 보내지 않는다.
- 이관 정보만 읽지 못하거나 조회 대상의 표시명을 확인할 수 없으면 200과 함께 두 배열을 비우고 `isMigrationInfoAvailable=false`로 답한다. 앱은 저장한 안내를 숨기고 지역 호출 없이 이관 영역만 다시 조회한다. 정상 조회에서 대상이 없으면 두 배열은 비고 값은 `true`다.
- 운영 응답의 `migrationNotices`는 빈 배열이다. [API-ACC-78](#api-acc-78)의 명단 검증 결과와 진행 조회용 표시명으로 개인 안내를 승인하지 않는다. 유효한 다른 지역의 진행 조회는 유지한다. [기관 인증·철회 전달과 앱 삭제](#acc-notice-revocation)를 합의하기 전에는 운영 조회를 연결하지 않는다.
- 내부 검증에서는 본인에게 연결된 미완료 건만 조회한다. 실제 종료 적용 번호·기관·이관·최신 검증 명단 버전과 요청 번호가 승인 범위에 속하고 기관 승인·개인정보 확인 및 최신 순번 대조가 모두 유효해야 한다. `expiresAt`은 회원별 보관 만료·승인 종료·최신 확인 기한 중 가장 이른 시각이다. 그 시각부터 표시하지 않는다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-ID | string | Y | 회원 번호 | Gateway가 붙임 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.userId | string | N | 회원 번호 |
| 200 | data.loginId | string | N | 시민이 일반 가입 또는 이관 첫 로그인에서 설정한 아이디 |
| 200 | data.phone | string | N | 전화번호 |
| 200 | data.name | string | N | 이름 |
| 200 | data.joinedAt | string | N | 가입일. 이관 회원은 정상 전환일 |
| 200 | data.loginMethods.hasPassword | boolean | N | 정상 시민은 항상 `true`. 소셜 연결 후에도 유지 |
| 200 | data.loginMethods.isKakaoLinked | boolean | N | 카카오 연결 여부 |
| 200 | data.loginMethods.isNaverLinked | boolean | N | 네이버 연결 여부 |
| 200 | data.migrationSources[] | array | N | 진행 조회 대상. `tenantId`, `orgName`, `serviceName`. 종료가 확정된 지자체와 기한이 끝난 기관은 뺌. 없으면 빈 배열 |
| 200 | data.migrationNotices[] | array | N | 이관 종료 안내(제안). `orgName`, `reason`, `endedAt`, `contact`, `expiresAt`. 최신 검증 명단에서 승인 범위 안의 본인만 제공. 보류 건은 제외하고, 운영 종료 뒤 첫 로그인한 경우에는 해당 건의 본인 대조가 확인돼야 표시. 없으면 빈 배열 |
| 200 | data.isMigrationInfoAvailable | boolean | N | 기관별 안내를 읽었는지. false면 앱이 그 영역만 다시 조회(F-ACC-08 E1) |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 503 | ACC_TEMPORARY_UNAVAILABLE | 계정 원본을 확인할 수 없음. 이전 결과를 대신 주지 않음 | F-ACC-08 E1 |

앱은 일반 시민 세션으로 `GET /api/me/account`를 호출한다. 회원 번호를 보내지 않는다. 아래는 Gateway가 전달한 요청과 가상 회원의 응답 예시다.

```http
GET /me/account HTTP/1.1
X-User-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632001
X-User-Role: CITIZEN
X-Session-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632202
X-Session-Version: 1
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632902
```

```json
{
  "data": {
    "userId": "0193d4e7-1da0-7fa4-a501-f4c7b1632001",
    "loginId": "modu2026",
    "phone": "01000000000",
    "name": "김모두",
    "joinedAt": "2026-12-19T10:03:00+09:00",
    "loginMethods": { "hasPassword": true, "isKakaoLinked": false, "isNaverLinked": false },
    "migrationSources": [
      { "tenantId": "001", "orgName": "가람공단", "serviceName": "가람자전거" }
    ],
    "migrationNotices": [],
    "isMigrationInfoAvailable": true
  }
}
```

**앱 연동 확인** · 같은 지자체에 기관이 두 곳이면 목록에는 둘 다 남기고 지역 조회는 한 번만 한다. 운영 중지는 유지하고, 종료가 확정되거나 기한이 지난 기관과 본인 연결 보류 건은 뺀다. 503이면 이전 회원 정보를 표시하지 않는다. 가입 동의 이력과 이관 진행 상세는 각각 Policy와 Integration에서 따로 조회한다.

<a id="api-acc-22" name="api-acc-22"></a>

### 2.22 API-ACC-22 소셜 연결 시작

- POST `/me/account/social-links/authorizations` · F-ACC-27 시민 소셜 계정 연결(1단계) · D-ACC-13
- 정상 계정이고 현재 세션을 로그인으로 만든 지 10분 이내여야 한다. 토큰 재발급은 로그인 시각을 바꾸지 않는다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-ID | string | Y | 회원 번호 | Gateway가 붙임 |
| header | X-Session-ID | string | Y | 세션 번호 | 로그인 시각 확인에 씀 |
| body | provider | string | Y | 제공자 | `KAKAO`, `NAVER` |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.authorizationId | string | N | 소셜 인가 요청 번호 |
| 200 | data.authorizeUrl | string | N | 제공자 인증 화면 주소 |
| 200 | data.expiresAt | string | N | 만료 시각(5분) |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 403 | ACC_RECENT_LOGIN_REQUIRED | 로그인한 지 10분이 지남. 다시 로그인한 뒤 연결 | F-ACC-27 E2 |
| 409 | ACC_ACCOUNT_NOT_ACTIVE | 계정이 정상이 아님(탈퇴 처리 중 등) | F-ACC-27 E2 |
| 503 | ACC_SOCIAL_PROVIDER_UNAVAILABLE | 제공자 설정을 읽지 못함 | F-ACC-27 E1 |
| 409 | ACC_SOCIAL_LINK_EXISTS | 본인 계정의 같은 제공자에 이미 연결이 있음 | F-ACC-27 E3 |

```http
POST /me/account/social-links/authorizations HTTP/1.1
X-User-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632001
X-User-Role: CITIZEN
X-Session-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632202
X-Session-Version: 1
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632903
Content-Type: application/json

{"provider":"KAKAO"}
```

```json
{
  "data": {
    "authorizationId": "0193d4e7-1da0-7fa4-a501-f4c7b1632130",
    "authorizeUrl": "https://kauth.kakao.com/oauth/authorize?client_id=moduta&state=0193d4e7-1da0-7fa4-a501-f4c7b1632130",
    "expiresAt": "2026-12-19T10:10:00+09:00"
  }
}
```

<a id="api-acc-23" name="api-acc-23"></a>

### 2.23 API-ACC-23 소셜 콜백 완료(연결)

- POST `/me/account/social-links/callbacks` · F-ACC-27 시민 소셜 계정 연결(2~5단계, A1) · R-ACC-03
- 최근 10분 안에 로그인한 정상 시민의 일반 세션에 묶인 API-ACC-22의 연결용 인가 요청만 받는다. 로그인 콜백은 재사용하지 않는다. 제공자와 식별자를 본인 계정에 연결하고 같은 트랜잭션에 감사 기록과 EV-ACC-11 발행 대기를 남긴다. 새 계정은 만들지 않는다. 전송 오류 시 같은 원인 번호로 재시도한다.
- 앱이 응답을 받지 못하면 API-ACC-21로 로그인 수단을 확인하고, 다시 연결하면 `ALREADY_LINKED`다(F-ACC-27 E6).

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-ID | string | Y | 회원 번호 | Gateway가 붙임 |
| body | authorizationId | string | Y | 소셜 인가 요청 번호 | API-ACC-22에서 받은 값. 한 번만 사용 |
| body | code | string | Y | 제공자 인가 코드 | — |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.result | string | N | `LINKED` 연결함(F-ACC-27 E5 포함), `ALREADY_LINKED` 같은 제공자·식별자가 이미 본인 계정에 연결됨(F-ACC-27 A1, F-ACC-27 E6) |
| 200 | data.provider | string | N | 제공자 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | ACC_SOCIAL_AUTH_INVALID | 인증 취소, 인가 요청과 맞지 않음·만료·이미 사용 | F-ACC-27 E1 |
| 503 | ACC_SOCIAL_PROVIDER_UNAVAILABLE | 제공자 응답 없음 | F-ACC-27 E1 |
| 403 | ACC_RECENT_LOGIN_REQUIRED | 로그인한 지 10분이 지남 | F-ACC-27 E2 |
| 409 | ACC_ACCOUNT_NOT_ACTIVE | 세션이 끝났거나 바뀜, 계정이 정상이 아님 | F-ACC-27 E2 |
| 409 | ACC_SOCIAL_LINK_EXISTS | 본인 계정의 같은 제공자에 다른 식별자가 이미 연결됨. 덮어쓰지 않음 | F-ACC-27 E3 |
| 409 | ACC_SOCIAL_LINKED_TO_OTHER | 그 제공자·식별자가 다른 회원 계정에 쓰이고 있음. 계정을 합치지 않음 | F-ACC-27 E4 |

```http
POST /me/account/social-links/callbacks HTTP/1.1
X-User-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632001
X-User-Role: CITIZEN
X-Session-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632202
X-Session-Version: 1
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632904
Content-Type: application/json

{"authorizationId":"0193d4e7-1da0-7fa4-a501-f4c7b1632130","code":"a9s8d7f6g5"}
```

```json
{
  "data": { "result": "LINKED", "provider": "KAKAO" }
}
```

<a id="api-acc-24" name="api-acc-24"></a>

### 2.24 API-ACC-24 소셜 인가 시작(탈퇴 재인증)

- POST `/me/account/withdrawal-reauths/authorizations` · F-ACC-02 시민 소셜 로그인(1단계, 목적이 탈퇴 재인증) · D-ACC-13
- 기존에 연결한 제공자를 이용해 탈퇴 전 본인 확인을 하는 경우에 쓴다. 로그인한 본인만 부른다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-ID | string | Y | 회원 번호 | Gateway가 붙임 |
| body | provider | string | Y | 제공자 | 본인 계정에 연결된 `KAKAO`, `NAVER` |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.authorizationId | string | N | 소셜 인가 요청 번호 |
| 200 | data.authorizeUrl | string | N | 제공자 인증 화면 주소 |
| 200 | data.expiresAt | string | N | 만료 시각(5분) |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 403 | ACC_SOCIAL_IDENTITY_MISMATCH | 그 제공자가 본인 계정에 연결돼 있지 않음 | F-ACC-02 E7 |
| 503 | ACC_SOCIAL_PROVIDER_UNAVAILABLE | 제공자 설정을 읽지 못함 | F-ACC-02 E1 |

```http
POST /me/account/withdrawal-reauths/authorizations HTTP/1.1
X-User-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632002
X-User-Role: CITIZEN
X-Session-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632203
X-Session-Version: 1
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632905
Content-Type: application/json

{"provider":"KAKAO"}
```

```json
{
  "data": {
    "authorizationId": "0193d4e7-1da0-7fa4-a501-f4c7b1632140",
    "authorizeUrl": "https://kauth.kakao.com/oauth/authorize?client_id=moduta&state=0193d4e7-1da0-7fa4-a501-f4c7b1632140",
    "expiresAt": "2026-12-19T17:55:00+09:00"
  }
}
```

<a id="api-acc-25" name="api-acc-25"></a>

### 2.25 API-ACC-25 소셜 콜백 완료(탈퇴 재인증)

- POST `/me/account/withdrawal-reauths/callbacks` · F-ACC-02 시민 소셜 로그인(A2) · R-ACC-07
- 제공자가 준 식별자가 로그인한 본인 것이면 소셜 탈퇴 재인증 증표(5분, 1회)를 준다. API-ACC-26에서 쓴다. 세션은 바꾸지 않는다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-ID | string | Y | 회원 번호 | Gateway가 붙임 |
| body | authorizationId | string | Y | 소셜 인가 요청 번호 | API-ACC-24에서 받은 값. 한 번만 사용 |
| body | code | string | Y | 제공자 인가 코드 | — |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.reauthProof | string | N | 소셜 탈퇴 재인증 증표 |
| 200 | data.expiresAt | string | N | 증표 만료 시각(5분) |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | ACC_SOCIAL_AUTH_INVALID | 인가 요청과 맞지 않음·만료·이미 사용 | F-ACC-02 E1 |
| 503 | ACC_SOCIAL_PROVIDER_UNAVAILABLE | 제공자 응답 없음 | F-ACC-02 E1 |
| 403 | ACC_SOCIAL_IDENTITY_MISMATCH | 소셜 식별자가 로그인한 본인 것이 아님 | F-ACC-02 E7 |

```http
POST /me/account/withdrawal-reauths/callbacks HTTP/1.1
X-User-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632002
X-User-Role: CITIZEN
X-Session-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632203
X-Session-Version: 1
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632906
Content-Type: application/json

{"authorizationId":"0193d4e7-1da0-7fa4-a501-f4c7b1632140","code":"z1x2c3v4b5"}
```

```json
{
  "data": { "reauthProof": "ra_4d5e6f708192a3b4c5d6e7f8091a2b3c", "expiresAt": "2026-12-19T17:56:00+09:00" }
}
```

<a id="api-acc-26" name="api-acc-26"></a>

### 2.26 API-ACC-26 탈퇴 신청

- POST `/me/account/withdrawals` · F-ACC-09 시민 회원 탈퇴 · S3 탈퇴 잠금 확인 · R-ACC-06·07·13 · D-ACC-25·33·45
- 1.2에 따라 Gateway가 API-ACC-20·26·86·95를 회원별로 합산한다. 한도 초과(429) 또는 카운터 장애(503) 시 Account에 전달되지 않는다. 비밀번호와 소셜 재인증 모두 신청 시 합산한다. 탈퇴 결과 조회(API-ACC-15)와 증표 발급(API-ACC-76)은 이 한도에서 제외한다.
- 앱이 신청 전에 [API-ACC-76](#api-acc-76)으로 탈퇴 결과 확인 증표를 받아 저장하고 billing·mileage에서 잔여 자산을 직접 조회해 보여 준다. 자산을 조회하지 못하면 앱이 제출을 보류한다(F-ACC-09 E3, 서버 응답 없음).
- account는 증표의 무결성과 본인 귀속을 확인한 후 같은 증표의 기존 접수를 먼저 대조한다. 있으면 본인 확인·동의를 다시 보지 않고 그 요청의 상태만 답한다(F-ACC-09 A1). 없을 때만 증표당 한 건을 접수해 탈퇴 요청 번호를 한 번 발급하고 계정을 `WITHDRAWING`으로 바꾼다. 기존 세션은 처리 중 제한 세션이 된다.
- 잠금은 [API-RNT-51](../rental/Rent_API명세서.md#api-rnt-51)(중앙 rental) 다음에 [API-BIL-23](../billing/Billing_API명세서.md#api-bil-23)(billing) 순서로 확인한다. mileage는 잠그지 않는다. 둘 다 잠기면 확정하고 지역별 이관 요청 번호를 정리한 뒤(안) 개인정보를 파기하고 [EV-ACC-02](#ev-acc-02)·[EV-ACC-04](#ev-acc-04)를 남긴다. 한 곳이라도 거절하면 남은 곳을 부르지 않고 정상으로 되돌리며 [EV-ACC-03](#ev-acc-03)을 보낸다(F-ACC-09 A2, S3 E1). 접수 뒤 8초 안에 결론이 나지 않으면 `PENDING`으로 답하고 F-ACC-26 시민 탈퇴 결과 재확인이 이어 간다(F-ACC-09 P1, S3 E2).
- 응답을 받지 못한 앱은 다시 제출하지 않고 API-ACC-15부터 조회한다(F-ACC-09 E2). 접수되지 않았다고 확인됐고 증표 발급 뒤 24시간 안일 때만 같은 증표로 다시 신청한다.
- 탈퇴 처리 중(처리 중 제한 세션)인 시민의 재제출은 Gateway에서 막힌 채로 둔다. 이 API까지 오지 않으므로 앱은 공개 경로의 [API-ACC-15](#api-acc-15) 탈퇴 결과 조회로 결과를 본다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-ID | string | Y | 회원 번호 | Gateway가 붙임 |
| body | receipt | string | Y | 탈퇴 결과 확인 증표 | 서버 발급값. 본인 귀속 확인 후 해시만 저장 |
| body | verification.type | string | Y | 본인 확인 수단 | `PASSWORD`, `SOCIAL_REAUTH` |
| body | verification.password | string | N | 현재 비밀번호 | `PASSWORD`일 때 필수 |
| body | verification.reauthProof | string | N | 소셜 탈퇴 재인증 증표 | `SOCIAL_REAUTH`일 때 필수. 한 번만 사용 |
| body | isWithdrawalAgreed | boolean | Y | 탈퇴 동의 | true여야 함 |
| body | isForfeitAgreed | boolean | Y | 소멸 동의. 잔여 이용권, 현재 마일리지, 늦게 반영되는 적립·환불 복구분, 미완료 마일리지 이관분 포함. 본인 일치 이관 대기 건도 확정 때 종료되며 재가입 후 승계되지 않음을 안내 | true여야 함. 0P여도 필수 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.withdrawalRequestId | string | N | 탈퇴 요청 번호 |
| 200 | data.status | string | N | `CONFIRMED` 탈퇴 완료, `PENDING` 처리 중(F-ACC-09 P1, S3 E2), `RESTORED` 거절 원복(F-ACC-09 A2, S3 E1) |
| 200 | data.rejectCategory | string | Y | 거절 사유 범주. `RESTORED`일 때만. 여러 개면 아래 표의 위쪽 하나 |
| 200 | data.acceptedAt | string | N | 접수 시각 |

| `rejectCategory` | 뜻 | 근거 | 시민 안내 |
|---|---|---|---|
| RENTAL_IN_PROGRESS | 대여 요청 또는 대여 진행 중 | API-RNT-51 `rejectCode` `RENTAL_IN_PROGRESS`(대여 승인 대기와 대여 중 공통, D-RNT-204) | 진행 중인 대여 요청이나 대여가 끝난 뒤 다시 신청해 주세요 |
| FEE_PENDING | 요금 반영 대기 | API-RNT-51 `rejectCode` `FEE_PENDING` | 요금 처리가 끝난 뒤 다시 신청해 주세요 |
| PAYMENT_ARREARS | 결제·미납 정리 필요 | API-BIL-23 `blocks[].reason` `ARREARS`, `ORDER_PENDING`, `ARREARS_PAYMENT_CHECKING` | 결제 결과 확인·미납 납부 뒤 다시 신청 |
| REFUND_IN_PROGRESS | 환불 처리 중 | API-BIL-23 `PASS_REFUND_CHECKING`, `DIFF_REFUND_OPEN` | 환불이 끝난 뒤 다시 신청 |

`REQUEST_IN_PROGRESS`(대여 요청 진행 중)는 기존 `RESTORED` 기록의 조회용 사유다. 접수 후 24시간 미만에 같은 증표로 기존 접수를 확인하거나 [API-ACC-15](#api-acc-15)로 결과를 조회하면 저장된 값을 그대로 반환한다. 앱은 “대여 요청 결과를 확인한 뒤 다시 신청해 주세요”로 안내한다. 접수 후 24시간이 되면 두 API 모두 사유를 반환하지 않는다. 이 API는 409 `ACC_WITHDRAWAL_RECEIPT_EXPIRED`, API-ACC-15는 200 `EXPIRED`로 답한다.

새 신청과 미확정 건의 재확인에는 위 표를 적용한다. [DB 제약](Account_ERD.md#39-withdrawal_request)은 `REQUEST_IN_PROGRESS`를 허용하지만 [API-RNT-51](../rental/Rent_API명세서.md#api-rnt-51)의 거절 사유에는 이 값이 없다. 잠금 응답에 이 값이 오면 사유를 저장하거나 원복하지 않고 `PENDING`을 유지한다(S3 E2).

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | ACC_INVALID_REQUEST | 증표 형식·무결성 또는 신청 계정 불일치 | F-ACC-09 E4(안) |
| 400 | ACC_PASSWORD_MISMATCH | 비밀번호 틀림 | F-ACC-09 E1 |
| 409 | ACC_REAUTH_PROOF_INVALID | 탈퇴 재인증 증표 만료·사용됨 | F-ACC-09 E1 |
| 400 | ACC_CONSENT_REQUIRED | 탈퇴 동의나 소멸 동의 누락 | F-ACC-09 E1 |
| 409 | ACC_ACCOUNT_NOT_ACTIVE | 새 접수인데 계정이 정상이 아님 | 사전 조건 |
| 409 | ACC_WITHDRAWAL_RECEIPT_EXPIRED | 미접수는 발급부터, 기존 접수는 접수부터 24시간이 지남. 기존 요청의 상태는 반환하지 않음 | F-ACC-09 E2 |
| 503 | ACC_SESSION_SYNC_FAILED | 탈퇴 접수 전 세션 제한 준비 실패. 같은 증표로 재시도 가능 | D-ACC-36 |
| 503 | ACC_TEMPORARY_UNAVAILABLE | 증표 검증 키 확인 실패. 복구 후 같은 증표로 재확인 | R-ACC-16 E1 |
| 503 | ACC_RESULT_UNCONFIRMED | 기존 접수 대조 실패, 접수 트랜잭션 시작 실패 또는 커밋 결과 불명. 신청을 반복하지 않고 같은 증표로 [API-ACC-15](#api-acc-15) 결과 조회만 다시 | F-ACC-09 E2 |

```http
POST /me/account/withdrawals HTTP/1.1
X-User-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632001
X-User-Role: CITIZEN
X-Session-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632202
X-Session-Version: 1
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632907
Content-Type: application/json

{
  "receipt": "wr_3Zk9q1mT7vXc2LpR8sYd4HfN6bGa0JeUwQi5oKtB",
  "verification": { "type": "PASSWORD", "password": "Ride!2026go" },
  "isWithdrawalAgreed": true,
  "isForfeitAgreed": true
}
```

```json
{
  "data": {
    "withdrawalRequestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632701",
    "status": "PENDING",
    "rejectCategory": null,
    "acceptedAt": "2026-12-19T18:00:00+09:00"
  }
}
```

### 2.C 지자체 관리자 구역(`/admin/account`)

- 관리자 중지·교체·재발급과 배송기사 재발급(API-ACC-30·32·39·47·49·52·68·70)에서 기존 세션의 원본 확인 표시를 남기지 못하면 변경을 확정하지 않고 503 `ACC_SESSION_SYNC_FAILED`로 답한다(D-ACC-36). 교체·재발급이 확정된 뒤 세션 종료나 최신 자격을 확인할 수 없으면 변경을 유지하고 `isPasswordWithheld=true`로 답한다(F-ACC-13 관리자 계정 변경 E5, F-ACC-16 배송기사 정보 수정·재개·재발급 E4).

지자체 관리자의 대상은 `X-User-Tenant-ID`의 소속 지자체뿐이다. 변경 API는 최초 변경을 마치고 준비 전환이 확인된 일반 세션의 지자체 MASTER만 부른다. 다른 지자체의 계정은 404 `ACC_ACCOUNT_NOT_FOUND`로 답하고 정보를 주지 않는다.

<a id="api-acc-27" name="api-acc-27"></a>

### 2.27 API-ACC-27 지자체 GENERAL 발급

- POST `/admin/account/admins` · F-ACC-11 관리자 계정 발급 · S4 관리자·배송기사 신규 발급 · R-ACC-02·08
- 고정 로그인 ID(`tnt_{지자체 번호}_gen_{순번}`)와 임시 비밀번호(7일)를 만든다. 임시 비밀번호는 새로 만든 응답에서 한 번만 준다. 같은 발급 요청 번호·같은 입력이 다시 오면 기존 계정 정보만 준다(F-ACC-11 A1). 화면은 발급 요청을 자동으로 다시 보내지 않고, 응답을 잃으면 [API-ACC-41](#api-acc-41)로 결과부터 확인한다.
- 새로 만들 때만 저장 직전에 Tenant F-TNT-14 지자체 최신 상태 확인으로 '계정 관리 가능'을 한 번 본다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-ID | string | Y | 발급자 계정 번호 | Gateway가 붙임 |
| header | X-User-Tenant-ID | string | Y | 소속 지자체 번호 | Gateway가 붙임 |
| body | issueRequestId | string | Y | 발급 요청 번호 | 화면이 만든 UUIDv7. 36자 |
| body | name | string | Y | 담당자 이름 | 2~30자 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.result | string | N | `ISSUED` 새로 발급, `ALREADY_ISSUED` 같은 요청으로 이미 발급됨(F-ACC-11 A1) |
| 200 | data.accountId | string | N | 계정 번호 |
| 200 | data.loginId | string | N | 고정 로그인 ID |
| 200 | data.name | string | N | 담당자 이름 |
| 200 | data.temporaryPassword | string | Y | 임시 비밀번호. `ISSUED`일 때만 |
| 200 | data.temporaryExpiresAt | string | Y | 임시 비밀번호 만료 시각. `ISSUED`일 때만 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 409 | ACC_TENANT_NOT_MANAGEABLE | '계정 관리 가능'이 아니오(등록 대기·운영 종료) | F-ACC-11 E2 |
| 503 | ACC_TENANT_CHECK_UNAVAILABLE | F-TNT-14 무응답·판정값 누락·모순. 잠시 후 다시 | F-ACC-11 E3 |
| 409 | ACC_REQUEST_CONFLICT | 같은 발급 요청 번호에 다른 입력. 계정을 만들지 않음 | F-ACC-11 E4, S4 E1 |

```http
POST /admin/account/admins HTTP/1.1
X-User-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632010
X-User-Role: TENANT_MASTER
X-User-Tenant-ID: 001
X-Session-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632204
X-Session-Version: 1
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632908
Content-Type: application/json

{"issueRequestId":"0193d4e7-1da0-7fa4-a501-f4c7b1632301","name":"이일반"}
```

```json
{
  "data": {
    "result": "ISSUED",
    "accountId": "0193d4e7-1da0-7fa4-a501-f4c7b1632011",
    "loginId": "tnt_001_gen_0001",
    "name": "이일반",
    "temporaryPassword": "Tmp#3kQ9vL2x",
    "temporaryExpiresAt": "2026-12-26T10:20:00+09:00"
  }
}
```

<a id="api-acc-28" name="api-acc-28"></a>

### 2.28 API-ACC-28 관리자 목록(지자체)

- GET `/admin/account/admins` · F-ACC-12 관리자 계정 조회 · R-ACC-01
- 지자체 MASTER는 자기 지자체의 MASTER와 GENERAL, 지자체 GENERAL은 자기 지자체의 MASTER만 본다. 최신 발급순이다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-Tenant-ID | string | Y | 소속 지자체 번호 | Gateway가 붙임 |
| query | status | string | N | 계정 상태 | `ACTIVE`, `STOPPED` |
| query | name | string | N | 담당자 이름(부분 일치) | 30자 이하 |
| query | loginId | string | N | 고정 로그인 ID(앞부분 일치) | 40자 이하 |
| query | cursor | string | N | 다음 쪽 커서 | 앞 응답의 값 |
| query | size | integer | N | 쪽 크기 | 기본 20, 최대 100 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data[].accountId | string | N | 계정 번호 |
| 200 | data[].loginId | string | N | 고정 로그인 ID |
| 200 | data[].name | string | N | 담당자 이름 |
| 200 | data[].roleCode | string | N | 역할 코드 |
| 200 | data[].status | string | N | 계정 상태 |
| 200 | data[].isChangeRequired | boolean | N | 최초 비밀번호 변경 필요 여부 |
| 200 | data[].issuedAt | string | N | 발급일 |
| 200 | page.nextCursor | string | Y | 다음 쪽 커서 |
| 200 | page.size | integer | N | 쪽 크기 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | ACC_INVALID_REQUEST | 검색 조건 형식 오류 | 입력 검증 |

```http
GET /admin/account/admins?status=ACTIVE&size=20 HTTP/1.1
X-User-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632010
X-User-Role: TENANT_MASTER
X-User-Tenant-ID: 001
X-Session-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632204
X-Session-Version: 1
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632909
```

```json
{
  "data": [
    {
      "accountId": "0193d4e7-1da0-7fa4-a501-f4c7b1632011",
      "loginId": "tnt_001_gen_0001",
      "name": "이일반",
      "roleCode": "TENANT_GENERAL",
      "status": "ACTIVE",
      "isChangeRequired": true,
      "issuedAt": "2026-12-19T10:20:00+09:00"
    }
  ],
  "page": { "nextCursor": null, "size": 20 }
}
```

<a id="api-acc-29" name="api-acc-29"></a>

### 2.29 API-ACC-29 관리자 상세(지자체)

- GET `/admin/account/admins/{accountId}` · F-ACC-12 관리자 계정 조회 · R-ACC-01·02
- 중지·재개 권한이 있는 지자체 MASTER가 GENERAL을 보면 계정 상태 버전을 함께 받는다. 웹이 이 값을 중지·재개 요청에 그대로 넣는다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-Tenant-ID | string | Y | 소속 지자체 번호 | Gateway가 붙임 |
| path | accountId | string | Y | 조회할 계정 번호 | 36자 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.accountId | string | N | 계정 번호 |
| 200 | data.loginId | string | N | 고정 로그인 ID |
| 200 | data.name | string | N | 담당자 이름 |
| 200 | data.roleCode | string | N | 역할 코드 |
| 200 | data.tenantId | string | Y | 소속 지자체 번호 |
| 200 | data.status | string | N | 계정 상태 |
| 200 | data.stopReason | string | Y | 중지 사유. `ADMIN`, `TERMINATED` |
| 200 | data.isChangeRequired | boolean | N | 최초 비밀번호 변경 필요 여부 |
| 200 | data.temporaryExpiresAt | string | Y | 임시 비밀번호 만료 시각. 최초 변경 전에만 |
| 200 | data.issuedAt | string | N | 발급일 |
| 200 | data.updatedAt | string | N | 최종 변경일 |
| 200 | data.stateVersion | integer | Y | 계정 상태 버전. 요청자에게 중지·재개 권한이 있고 대상이 사용 또는 관리자 중지 상태일 때만 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 404 | ACC_ACCOUNT_NOT_FOUND | 조회 범위 밖이거나 없는 계정 | F-ACC-12 E1 |

```http
GET /admin/account/admins/0193d4e7-1da0-7fa4-a501-f4c7b1632011 HTTP/1.1
X-User-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632010
X-User-Role: TENANT_MASTER
X-User-Tenant-ID: 001
X-Session-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632204
X-Session-Version: 1
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632910
```

```json
{
  "data": {
    "accountId": "0193d4e7-1da0-7fa4-a501-f4c7b1632011",
    "loginId": "tnt_001_gen_0001",
    "name": "이일반",
    "roleCode": "TENANT_GENERAL",
    "tenantId": "001",
    "status": "ACTIVE",
    "stopReason": null,
    "isChangeRequired": false,
    "temporaryExpiresAt": null,
    "issuedAt": "2026-12-19T10:20:00+09:00",
    "updatedAt": "2026-12-19T11:00:00+09:00",
    "stateVersion": 2
  }
}
```

<a id="api-acc-30" name="api-acc-30"></a>

### 2.30 API-ACC-30 관리자 중지(지자체)

- POST `/admin/account/admins/{accountId}/stops` · F-ACC-13 관리자 계정 변경(중지) · R-ACC-01·02
- 지자체 MASTER가 자기 지자체의 GENERAL을 중지한다. 대상이 여전히 사용 상태이고 조회 당시 계정 상태 버전이 같을 때만 관리자 중지로 바꾸고 세션을 끝낸다. 직접 중지는 Tenant F-TNT-14를 부르지 않는다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-Tenant-ID | string | Y | 소속 지자체 번호 | Gateway가 붙임 |
| path | accountId | string | Y | 대상 계정 번호 | 36자 |
| body | expectedStateVersion | integer | Y | 상세에서 받은 계정 상태 버전 | 0 이상. 같은 조작을 다시 보낼 때도 처음 값 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.accountId | string | N | 계정 번호 |
| 200 | data.status | string | N | `STOPPED` |
| 200 | data.stopReason | string | N | `ADMIN` |
| 200 | data.stateVersion | integer | N | 바뀐 계정 상태 버전 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 404 | ACC_ACCOUNT_NOT_FOUND | 범위 밖이거나 없는 계정 | F-ACC-12 E1 |
| 409 | ACC_CHANGE_NOT_ALLOWED | 중지·재개를 허용하지 않는 대상(지자체 MASTER). 교체·재발급만 가능 | F-ACC-13 E1 |
| 409 | ACC_ACCOUNT_TERMINATED | 운영 종료가 반영된 계정. 상태와 사유 유지 | F-ACC-13 E3 |
| 409 | ACC_STATE_NOT_ALLOWED | 이미 중지된 계정 | F-ACC-13 E4 |
| 409 | ACC_STATE_VERSION_MISMATCH | 조회 당시 계정 상태 버전과 다르거나 일치를 확인할 수 없음. 상세를 다시 조회 | F-ACC-13 E7 |

```http
POST /admin/account/admins/0193d4e7-1da0-7fa4-a501-f4c7b1632011/stops HTTP/1.1
X-User-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632010
X-User-Role: TENANT_MASTER
X-User-Tenant-ID: 001
X-Session-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632204
X-Session-Version: 1
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632911
Content-Type: application/json

{"expectedStateVersion":2}
```

```json
{
  "data": {
    "accountId": "0193d4e7-1da0-7fa4-a501-f4c7b1632011",
    "status": "STOPPED",
    "stopReason": "ADMIN",
    "stateVersion": 3
  }
}
```

<a id="api-acc-31" name="api-acc-31"></a>

### 2.31 API-ACC-31 관리자 재개(지자체)

- POST `/admin/account/admins/{accountId}/resumes` · F-ACC-13 관리자 계정 변경(A1 재개) · R-ACC-02
- 대상이 관리자 중지 상태이고 계정 상태 버전이 같을 때만 사용으로 바꾼다. 저장 직전에 Tenant F-TNT-14로 '계정 관리 가능'을 한 번 본다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-Tenant-ID | string | Y | 소속 지자체 번호 | Gateway가 붙임 |
| path | accountId | string | Y | 대상 계정 번호 | 36자 |
| body | expectedStateVersion | integer | Y | 상세에서 받은 계정 상태 버전 | 0 이상 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.accountId | string | N | 계정 번호 |
| 200 | data.status | string | N | `ACTIVE` |
| 200 | data.stateVersion | integer | N | 바뀐 계정 상태 버전 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 404 | ACC_ACCOUNT_NOT_FOUND | 범위 밖이거나 없는 계정 | F-ACC-12 E1 |
| 409 | ACC_CHANGE_NOT_ALLOWED | 중지·재개를 허용하지 않는 대상 | F-ACC-13 E1 |
| 409 | ACC_TENANT_NOT_MANAGEABLE | 지자체 GENERAL의 재개가 허용되지 않는 지자체 상태 | F-ACC-13 E2 |
| 503 | ACC_TENANT_CHECK_UNAVAILABLE | F-TNT-14 무응답·판정값 누락·모순. 변경 없이 재시도 안내 | F-ACC-13 E2 |
| 409 | ACC_ACCOUNT_TERMINATED | 운영 종료로 중지된 계정. 새 지자체 번호로 새로 발급 | F-ACC-13 E3 |
| 409 | ACC_STATE_NOT_ALLOWED | 이미 사용 상태 | F-ACC-13 E4 |
| 409 | ACC_STATE_VERSION_MISMATCH | 계정 상태 버전이 다르거나 확인 불가 | F-ACC-13 E7 |

```http
POST /admin/account/admins/0193d4e7-1da0-7fa4-a501-f4c7b1632011/resumes HTTP/1.1
X-User-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632010
X-User-Role: TENANT_MASTER
X-User-Tenant-ID: 001
X-Session-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632204
X-Session-Version: 1
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632912
Content-Type: application/json

{"expectedStateVersion":3}
```

```json
{
  "data": { "accountId": "0193d4e7-1da0-7fa4-a501-f4c7b1632011", "status": "ACTIVE", "stateVersion": 4 }
}
```

<a id="api-acc-32" name="api-acc-32"></a>

### 2.32 API-ACC-32 관리자 교체·재발급(지자체)

- POST `/admin/account/admins/{accountId}/reissues` · F-ACC-13 관리자 계정 변경(A2 교체·재발급, A3) · S6 교체·재발급 결과 확인 · R-ACC-08
- 지자체 MASTER가 자기 지자체의 GENERAL을 대상으로 한다. 교체(`REPLACE`)는 담당자 이름을 바꾸고 임시 비밀번호를 다시 만든다. 재발급(`REISSUE`)은 임시 비밀번호만 다시 만든다. 둘 다 고정 로그인 ID를 유지하고 기존 세션을 모두 끝낸다.
- 임시 비밀번호는 새 요청을 확정한 응답에서 한 번만 준다. 같은 변경 요청 번호·대상·종류·처음 입력이 다시 오면 처리 상태만 답하고 비밀번호를 다시 만들지 않는다(F-ACC-13 A3). 응답을 잃으면 [API-ACC-41](#api-acc-41)로 확인한다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-Tenant-ID | string | Y | 소속 지자체 번호 | Gateway가 붙임 |
| path | accountId | string | Y | 대상 계정 번호 | 36자 |
| body | changeRequestId | string | Y | 변경 요청 번호 | 화면이 만든 UUIDv7. 36자 |
| body | action | string | Y | 변경 종류 | `REPLACE`, `REISSUE` |
| body | newName | string | N | 새 담당자 이름 | `REPLACE`일 때 필수. 2~30자 |
| body | reason | string | Y | 사유 | 5~200자 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.result | string | N | `DONE` 완료, `PROCESSING` 같은 번호의 변경을 실행 중(F-ACC-13 A3) |
| 200 | data.accountId | string | N | 계정 번호 |
| 200 | data.loginId | string | N | 고정 로그인 ID |
| 200 | data.name | string | N | 담당자 이름 |
| 200 | data.temporaryPassword | string | Y | 임시 비밀번호. 이번 응답이 새 요청을 확정했고 가장 최근 재발급일 때만 |
| 200 | data.temporaryExpiresAt | string | Y | 임시 비밀번호 만료 시각 |
| 200 | data.isPasswordWithheld | boolean | N | 세션 종료 실패나 더 최근 재발급 때문에 비밀번호를 보여 주지 않았는지(F-ACC-13 E5). 변경은 유지하고 필요하면 새 번호로 재발급 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 404 | ACC_ACCOUNT_NOT_FOUND | 범위 밖이거나 없는 계정 | F-ACC-12 E1 |
| 409 | ACC_TENANT_NOT_MANAGEABLE | 지자체 GENERAL의 교체·재발급이 허용되지 않는 지자체 상태 | F-ACC-13 E2 |
| 503 | ACC_TENANT_CHECK_UNAVAILABLE | F-TNT-14 무응답·판정값 누락·모순 | F-ACC-13 E2 |
| 409 | ACC_STATE_NOT_ALLOWED | 사용 중지 계정의 교체·재발급 | F-ACC-13 E4 |
| 409 | ACC_REQUEST_CONFLICT | 기존 변경 요청 번호의 대상·종류·처음 입력 불일치 | F-ACC-13 E6, S6 E1 |
| 409 | ACC_REISSUE_IN_PROGRESS | 같은 대상의 다른 교체·재발급이 처리 중 | F-ACC-13 E8 |

```http
POST /admin/account/admins/0193d4e7-1da0-7fa4-a501-f4c7b1632011/reissues HTTP/1.1
X-User-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632010
X-User-Role: TENANT_MASTER
X-User-Tenant-ID: 001
X-Session-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632204
X-Session-Version: 1
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632913
Content-Type: application/json

{"changeRequestId":"0193d4e7-1da0-7fa4-a501-f4c7b1632302","action":"REPLACE","newName":"박후임","reason":"담당자 인사 이동"}
```

```json
{
  "data": {
    "result": "DONE",
    "accountId": "0193d4e7-1da0-7fa4-a501-f4c7b1632011",
    "loginId": "tnt_001_gen_0001",
    "name": "박후임",
    "temporaryPassword": "Tmp#7pW2mN8z",
    "temporaryExpiresAt": "2026-12-26T11:30:00+09:00",
    "isPasswordWithheld": false
  }
}
```

<a id="api-acc-33" name="api-acc-33"></a>

### 2.33 API-ACC-33 배송기사 발급

- POST `/admin/account/drivers` · F-ACC-14 배송기사 계정 발급 · S4 관리자·배송기사 신규 발급 · R-ACC-02·08
- 고정 로그인 ID(`drv_{지자체 번호}_{순번}`)와 임시 비밀번호를 만들고 [EV-ACC-05](#ev-acc-05)(발급)를 보낸다. 재전송·결과 확인 기준은 API-ACC-27과 같다(F-ACC-14 A1).

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-Tenant-ID | string | Y | 소속 지자체 번호 | Gateway가 붙임 |
| body | issueRequestId | string | Y | 발급 요청 번호 | 화면이 만든 UUIDv7. 36자 |
| body | name | string | Y | 기사 이름 | 2~30자 |
| body | phone | string | Y | 연락처 | 숫자 10~11자 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.result | string | N | `ISSUED` 새로 발급, `ALREADY_ISSUED` 같은 요청으로 이미 발급됨(F-ACC-14 A1) |
| 200 | data.driverId | string | N | 기사 계정 번호 |
| 200 | data.loginId | string | N | 고정 로그인 ID |
| 200 | data.name | string | N | 기사 이름 |
| 200 | data.temporaryPassword | string | Y | 임시 비밀번호. `ISSUED`일 때만 |
| 200 | data.temporaryExpiresAt | string | Y | 임시 비밀번호 만료 시각 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 409 | ACC_TENANT_NOT_MANAGEABLE | '계정 관리 가능'이 아니오 | F-ACC-14 E1 |
| 503 | ACC_TENANT_CHECK_UNAVAILABLE | F-TNT-14 무응답·판정값 누락·모순 | F-ACC-14 E2 |
| 409 | ACC_REQUEST_CONFLICT | 같은 발급 요청 번호에 다른 입력 | F-ACC-14 E3, S4 E1 |

```http
POST /admin/account/drivers HTTP/1.1
X-User-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632010
X-User-Role: TENANT_MASTER
X-User-Tenant-ID: 001
X-Session-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632204
X-Session-Version: 1
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632914
Content-Type: application/json

{"issueRequestId":"0193d4e7-1da0-7fa4-a501-f4c7b1632303","name":"최기사","phone":"01012345678"}
```

```json
{
  "data": {
    "result": "ISSUED",
    "driverId": "0193d4e7-1da0-7fa4-a501-f4c7b1632020",
    "loginId": "drv_001_0007",
    "name": "최기사",
    "temporaryPassword": "Tmp#5hR8tY1c",
    "temporaryExpiresAt": "2026-12-26T11:40:00+09:00"
  }
}
```

<a id="api-acc-34" name="api-acc-34"></a>

### 2.34 API-ACC-34 배송기사 목록

- GET `/admin/account/drivers` · F-ACC-15 배송기사 계정 조회 · R-ACC-01·11
- 자기 지자체의 기사만 최신 발급순으로 준다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-Tenant-ID | string | Y | 소속 지자체 번호 | Gateway가 붙임 |
| query | status | string | N | 계정 상태 | `ACTIVE`, `STOPPING`, `STOPPED` |
| query | name | string | N | 이름(부분 일치) | 30자 이하 |
| query | loginId | string | N | 고정 로그인 ID(앞부분 일치) | 40자 이하 |
| query | cursor | string | N | 다음 쪽 커서 | 앞 응답의 값 |
| query | size | integer | N | 쪽 크기 | 기본 20, 최대 100 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data[].driverId | string | N | 기사 계정 번호 |
| 200 | data[].loginId | string | N | 고정 로그인 ID |
| 200 | data[].name | string | N | 이름 |
| 200 | data[].phone | string | N | 연락처 |
| 200 | data[].status | string | N | `ACTIVE` 사용, `STOPPING` 중지 처리 중, `STOPPED` 사용 중지 |
| 200 | data[].isChangeRequired | boolean | N | 최초 비밀번호 변경 필요 여부 |
| 200 | data[].issuedAt | string | N | 발급일 |
| 200 | page.nextCursor | string | Y | 다음 쪽 커서 |
| 200 | page.size | integer | N | 쪽 크기 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | ACC_INVALID_REQUEST | 검색 조건 형식 오류 | 입력 검증 |

```http
GET /admin/account/drivers?status=ACTIVE HTTP/1.1
X-User-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632010
X-User-Role: TENANT_MASTER
X-User-Tenant-ID: 001
X-Session-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632204
X-Session-Version: 1
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632915
```

```json
{
  "data": [
    {
      "driverId": "0193d4e7-1da0-7fa4-a501-f4c7b1632020",
      "loginId": "drv_001_0007",
      "name": "최기사",
      "phone": "01012345678",
      "status": "ACTIVE",
      "isChangeRequired": false,
      "issuedAt": "2026-12-19T11:40:00+09:00"
    }
  ],
  "page": { "nextCursor": null, "size": 20 }
}
```

<a id="api-acc-35" name="api-acc-35"></a>

### 2.35 API-ACC-35 배송기사 상세

- 마지막 요청의 확정 사유는 현재 계정의 중지 사유와 구분한다.
- GET `/admin/account/drivers/{driverId}` · F-ACC-15 배송기사 계정 조회 · R-ACC-11
- 관리자 중지 상태이면 그 상태를 만든 중지 요청 번호를 같은 시점의 값으로 준다. 웹이 이 값을 재개 요청(API-ACC-38)에 그대로 넣는다. 마지막 중지 요청 결과도 함께 준다. 이 조회는 현장 재확인을 실행하지 않는다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-Tenant-ID | string | Y | 소속 지자체 번호 | Gateway가 붙임 |
| path | driverId | string | Y | 기사 계정 번호 | 36자 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.driverId | string | N | 기사 계정 번호 |
| 200 | data.loginId | string | N | 고정 로그인 ID |
| 200 | data.name | string | N | 이름 |
| 200 | data.phone | string | N | 연락처 |
| 200 | data.status | string | N | 계정 상태 |
| 200 | data.stopReason | string | Y | 중지 사유. `ADMIN`, `TERMINATED` |
| 200 | data.isChangeRequired | boolean | N | 최초 비밀번호 변경 필요 여부 |
| 200 | data.temporaryExpiresAt | string | Y | 임시 비밀번호 만료 시각. 최초 변경 전에만 |
| 200 | data.issuedAt | string | N | 발급일 |
| 200 | data.updatedAt | string | N | 최종 변경일 |
| 200 | data.currentStopRequestId | string | Y | 현재 관리자 중지를 확정한 중지 요청 번호. 관리자 중지 상태일 때만 |
| 200 | data.lastStopRequest | object | Y | 마지막 중지 요청 결과. API-ACC-36의 `data`와 같음. 중지한 적이 없으면 null |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 404 | ACC_ACCOUNT_NOT_FOUND | 다른 지자체 소속이거나 없는 기사 | F-ACC-15 E1 |

```http
GET /admin/account/drivers/0193d4e7-1da0-7fa4-a501-f4c7b1632020 HTTP/1.1
X-User-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632010
X-User-Role: TENANT_MASTER
X-User-Tenant-ID: 001
X-Session-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632204
X-Session-Version: 1
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632916
```

```json
{
  "data": {
    "driverId": "0193d4e7-1da0-7fa4-a501-f4c7b1632020",
    "loginId": "drv_001_0007",
    "name": "최기사",
    "phone": "01012345678",
    "status": "STOPPED",
    "stopReason": "ADMIN",
    "isChangeRequired": false,
    "temporaryExpiresAt": null,
    "issuedAt": "2026-12-19T11:40:00+09:00",
    "updatedAt": "2026-12-19T15:00:05+09:00",
    "currentStopRequestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632401",
    "lastStopRequest": {
      "stopRequestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632401",
      "status": "CONFIRMED",
      "requestedAt": "2026-12-19T15:00:00+09:00",
      "stopReason": "ADMIN",
      "rejectReason": null,
      "loadCount": null
    }
  }
}
```

<a id="api-acc-36" name="api-acc-36"></a>

### 2.36 API-ACC-36 배송기사 중지 요청 결과

- 현장 승인 뒤 운영이 종료돼도 기존 요청은 `ADMIN`이다. 진행 중에 종료로 확정된 요청만 `TERMINATED`이다.
- GET `/admin/account/drivers/{driverId}/stop-result` · F-ACC-15 배송기사 계정 조회(마지막 중지 요청 결과) · R-ACC-11
- 그 기사의 마지막 중지 요청 한 건의 결과를 준다. 자동 확인 횟수를 쓰지 않는다. 처리 중이면 화면이 이 API로 다시 확인한다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-Tenant-ID | string | Y | 소속 지자체 번호 | Gateway가 붙임 |
| path | driverId | string | Y | 기사 계정 번호 | 36자 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data | object | Y | 중지한 적이 없으면 null(이전 요청 없음) |
| 200 | data.stopRequestId | string | N | 중지 요청 번호 |
| 200 | data.status | string | N | `PENDING` 처리 중, `CONFIRMED` 확정, `RESTORED` 거절 원복 |
| 200 | data.requestedAt | string | N | 요청 시각 |
| 200 | data.stopReason | string | Y | 확정일 때 `ADMIN`(현장 승인) 또는 `TERMINATED`(운영 종료로 먼저 닫힘) |
| 200 | data.rejectReason | string | Y | 거절일 때 `ON_DUTY` 업무 중, `LOADED` 실린 자전거 있음, `OTHER_LOCK` 다른 중지 요청의 잠금이 있음. API-FOP-35의 `rejectCode`를 그대로 옮긴 값 |
| 200 | data.loadCount | integer | Y | 실린 대수. `LOADED`일 때만 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 404 | ACC_ACCOUNT_NOT_FOUND | 다른 지자체 소속이거나 없는 기사 | F-ACC-15 E1 |

```http
GET /admin/account/drivers/0193d4e7-1da0-7fa4-a501-f4c7b1632020/stop-result HTTP/1.1
X-User-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632010
X-User-Role: TENANT_MASTER
X-User-Tenant-ID: 001
X-Session-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632204
X-Session-Version: 1
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632917
```

```json
{
  "data": {
    "stopRequestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632402",
    "status": "RESTORED",
    "requestedAt": "2026-12-19T16:10:00+09:00",
    "stopReason": null,
    "rejectReason": "LOADED",
    "loadCount": 3
  }
}
```

<a id="api-acc-37" name="api-acc-37"></a>

### 2.37 API-ACC-37 배송기사 정보 수정

- PATCH `/admin/account/drivers/{driverId}` · F-ACC-16 배송기사 정보 수정·재개·재발급(정보 수정) · R-ACC-02
- 이름·연락처를 바꾸고 [EV-ACC-05](#ev-acc-05)(수정)를 보낸다. 계정 상태(사용, 관리자 중지)는 그대로다. 저장 직전에 Tenant F-TNT-14로 '계정 관리 가능'을 한 번 본다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-Tenant-ID | string | Y | 소속 지자체 번호 | Gateway가 붙임 |
| path | driverId | string | Y | 기사 계정 번호 | 36자 |
| body | name | string | N | 이름 | 2~30자. `name`, `phone` 중 하나 이상 |
| body | phone | string | N | 연락처 | 숫자 10~11자 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.driverId | string | N | 기사 계정 번호 |
| 200 | data.name | string | N | 이름 |
| 200 | data.phone | string | N | 연락처 |
| 200 | data.status | string | N | 계정 상태 |
| 200 | data.accountVersion | integer | N | 계정 변경 버전. EV-ACC-05에 담는 값 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 404 | ACC_ACCOUNT_NOT_FOUND | 다른 지자체 소속이거나 없는 기사 | F-ACC-15 E1 |
| 409 | ACC_DRIVER_STOP_IN_PROGRESS | 기사가 중지 처리 중. 중지 결과를 먼저 확인 | F-ACC-16 E1 |
| 409 | ACC_TENANT_NOT_MANAGEABLE | '계정 관리 가능'이 아니오 | F-ACC-16 E2 |
| 503 | ACC_TENANT_CHECK_UNAVAILABLE | F-TNT-14 무응답·판정값 누락·모순 | F-ACC-16 E2 |
| 409 | ACC_ACCOUNT_TERMINATED | 운영 종료로 중지된 기사 | F-ACC-16 E3 |

```http
PATCH /admin/account/drivers/0193d4e7-1da0-7fa4-a501-f4c7b1632020 HTTP/1.1
X-User-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632010
X-User-Role: TENANT_MASTER
X-User-Tenant-ID: 001
X-Session-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632204
X-Session-Version: 1
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632918
Content-Type: application/json

{"phone":"01087654321"}
```

```json
{
  "data": {
    "driverId": "0193d4e7-1da0-7fa4-a501-f4c7b1632020",
    "name": "최기사",
    "phone": "01087654321",
    "status": "ACTIVE",
    "accountVersion": 4
  }
}
```

<a id="api-acc-38" name="api-acc-38"></a>

### 2.38 API-ACC-38 배송기사 재개

- POST `/admin/account/drivers/{driverId}/resumes` · F-ACC-16 배송기사 정보 수정·재개·재발급(A1 재개) · R-ACC-11
- 현재 관리자 중지 요청 번호가 제출한 번호와 같을 때만 사용으로 바꾸고 [EV-ACC-05](#ev-acc-05)(재개)에 그 번호와 계정 변경 버전을 담는다. field-ops는 이 이벤트로만 배정 제한을 푼다. 따로 부르는 해제 API는 없다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-Tenant-ID | string | Y | 소속 지자체 번호 | Gateway가 붙임 |
| path | driverId | string | Y | 기사 계정 번호 | 36자 |
| body | stopRequestId | string | Y | 해제할 중지 요청 번호 | 상세의 `currentStopRequestId`. 36자 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.driverId | string | N | 기사 계정 번호 |
| 200 | data.status | string | N | `ACTIVE` |
| 200 | data.resumedStopRequestId | string | N | 재개한 중지 요청 번호 |
| 200 | data.accountVersion | integer | N | 계정 변경 버전 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 404 | ACC_ACCOUNT_NOT_FOUND | 다른 지자체 소속이거나 없는 기사 | F-ACC-15 E1 |
| 409 | ACC_DRIVER_STOP_IN_PROGRESS | 기사가 중지 처리 중 | F-ACC-16 E1 |
| 409 | ACC_TENANT_NOT_MANAGEABLE | '계정 관리 가능'이 아니오 | F-ACC-16 E2 |
| 503 | ACC_TENANT_CHECK_UNAVAILABLE | F-TNT-14 무응답·판정값 누락·모순 | F-ACC-16 E2 |
| 409 | ACC_ACCOUNT_TERMINATED | 운영 종료로 중지된 기사 | F-ACC-16 E3 |
| 409 | ACC_STATE_NOT_ALLOWED | 사용 중인 기사에게 재개를 요청함. 이벤트를 보내지 않음 | F-ACC-16 E6 |
| 409 | ACC_STOP_REQUEST_MISMATCH | 제출한 중지 요청 번호와 현재 중지 건이 다르거나 확인 불가. 계정과 배정 제한 유지 | F-ACC-16 E7 |

```http
POST /admin/account/drivers/0193d4e7-1da0-7fa4-a501-f4c7b1632020/resumes HTTP/1.1
X-User-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632010
X-User-Role: TENANT_MASTER
X-User-Tenant-ID: 001
X-Session-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632204
X-Session-Version: 1
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632919
Content-Type: application/json

{"stopRequestId":"0193d4e7-1da0-7fa4-a501-f4c7b1632401"}
```

```json
{
  "data": {
    "driverId": "0193d4e7-1da0-7fa4-a501-f4c7b1632020",
    "status": "ACTIVE",
    "resumedStopRequestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632401",
    "accountVersion": 6
  }
}
```

<a id="api-acc-39" name="api-acc-39"></a>

### 2.39 API-ACC-39 배송기사 임시 비밀번호 재발급

- POST `/admin/account/drivers/{driverId}/reissues` · F-ACC-16 배송기사 정보 수정·재개·재발급(A2 재발급, A3) · S6 교체·재발급 결과 확인 · R-ACC-08
- 사용 상태인 기사의 임시 비밀번호를 다시 만들고 세션을 모두 끝낸다(EV-ACC-02). 재전송·결과 확인 기준은 API-ACC-32와 같다(F-ACC-16 A3).

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-Tenant-ID | string | Y | 소속 지자체 번호 | Gateway가 붙임 |
| path | driverId | string | Y | 기사 계정 번호 | 36자 |
| body | changeRequestId | string | Y | 변경 요청 번호 | 화면이 만든 UUIDv7. 36자 |
| body | reason | string | Y | 사유 | 5~200자 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.result | string | N | `DONE` 완료, `PROCESSING` 같은 번호의 변경을 실행 중(F-ACC-16 A3) |
| 200 | data.driverId | string | N | 기사 계정 번호 |
| 200 | data.loginId | string | N | 고정 로그인 ID |
| 200 | data.temporaryPassword | string | Y | 임시 비밀번호. 새 요청을 확정했고 가장 최근 재발급일 때만 |
| 200 | data.temporaryExpiresAt | string | Y | 임시 비밀번호 만료 시각 |
| 200 | data.isPasswordWithheld | boolean | N | 세션 종료 실패나 더 최근 재발급 때문에 보여 주지 않았는지(F-ACC-16 E4) |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 404 | ACC_ACCOUNT_NOT_FOUND | 다른 지자체 소속이거나 없는 기사 | F-ACC-15 E1 |
| 409 | ACC_DRIVER_STOP_IN_PROGRESS | 기사가 중지 처리 중 | F-ACC-16 E1 |
| 409 | ACC_TENANT_NOT_MANAGEABLE | '계정 관리 가능'이 아니오 | F-ACC-16 E2 |
| 503 | ACC_TENANT_CHECK_UNAVAILABLE | F-TNT-14 무응답·판정값 누락·모순 | F-ACC-16 E2 |
| 409 | ACC_ACCOUNT_TERMINATED | 운영 종료로 중지된 기사 | F-ACC-16 E3 |
| 409 | ACC_REQUEST_CONFLICT | 기존 변경 요청 번호의 대상·종류·처음 입력 불일치 | F-ACC-16 E5, S6 E1 |
| 409 | ACC_STATE_NOT_ALLOWED | 관리자 중지 상태인 기사에게 재발급을 요청함 | F-ACC-16 E6 |
| 409 | ACC_REISSUE_IN_PROGRESS | 같은 기사의 다른 재발급이 처리 중 | F-ACC-16 E8 |

```http
POST /admin/account/drivers/0193d4e7-1da0-7fa4-a501-f4c7b1632020/reissues HTTP/1.1
X-User-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632010
X-User-Role: TENANT_MASTER
X-User-Tenant-ID: 001
X-Session-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632204
X-Session-Version: 1
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632920
Content-Type: application/json

{"changeRequestId":"0193d4e7-1da0-7fa4-a501-f4c7b1632304","reason":"기사가 임시 비밀번호 분실"}
```

```json
{
  "data": {
    "result": "DONE",
    "driverId": "0193d4e7-1da0-7fa4-a501-f4c7b1632020",
    "loginId": "drv_001_0007",
    "temporaryPassword": "Tmp#2bV6nM4q",
    "temporaryExpiresAt": "2026-12-26T16:30:00+09:00",
    "isPasswordWithheld": false
  }
}
```

<a id="api-acc-40" name="api-acc-40"></a>

### 2.40 API-ACC-40 배송기사 사용 중지

- POST `/admin/account/drivers/{driverId}/stops` · F-ACC-17 배송기사 계정 사용 중지 · S5 계정 중지 전, 기사에게 남은 작업 확인 · R-ACC-11
- 화면이 조작을 시작할 때 제출 식별값을 하나 만들어 결과를 확인할 때까지 보관한다. 같은 식별값·같은 입력이 다시 오거나 그 기사에 진행 중인 중지가 있으면 원래 요청의 결과만 답하고 다시 실행하지 않는다(F-ACC-17 A1).
- 새 접수면 사용 → `STOPPING`으로 바꾸고 중지 요청 번호를 붙인 뒤 기존 세션을 처리 중 제한 세션으로 만들고 EV-ACC-05를 기록한다. 커밋 후 [API-FOP-35](../field-ops/FieldOps_API명세서.md#api-fop-35)를 그 번호로 부른다. field-ops가 `LOCKED`면 관리자 중지로 확정해 세션을 끝내고(EV-ACC-02) [EV-ACC-05](#ev-acc-05)를 보낸다. `REJECTED`면 별도 해제 호출 없이 사용으로 되돌리고 EV-ACC-05를 보낸다. 3초 안에 답이 없으면 `PENDING`으로 답하고 F-ACC-25 배송기사 계정 중지 결과 재확인이 같은 번호로 이어 간다(F-ACC-17 P1, S5 E1). 직접 중지는 Tenant F-TNT-14를 부르지 않는다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-ID | string | Y | 요청한 지자체 MASTER | Gateway가 붙임 |
| header | X-User-Tenant-ID | string | Y | 소속 지자체 번호 | Gateway가 붙임 |
| path | driverId | string | Y | 기사 계정 번호 | 36자 |
| body | submissionId | string | Y | 제출 식별값 | 화면이 만든 UUIDv7. 36자. `(요청자, 지자체, 제출 식별값)` 유일 |
| body | reason | string | Y | 사유 | 5~200자 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.stopRequestId | string | N | 제출 식별값에 연결된 중지 요청 번호 |
| 200 | data.status | string | N | `CONFIRMED` 확정, `RESTORED` 거절 원복(F-ACC-17 E3), `PENDING` 처리 중(F-ACC-17 P1, S5 E1) |
| 200 | data.stopReason | string | Y | 확정일 때 `ADMIN` 또는 `TERMINATED`(운영 종료로 먼저 닫힘) |
| 200 | data.rejectReason | string | Y | `ON_DUTY`, `LOADED`, `OTHER_LOCK`. API-FOP-35의 `rejectCode`를 그대로 옮긴 값 |
| 200 | data.loadCount | integer | Y | 실린 대수 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 404 | ACC_ACCOUNT_NOT_FOUND | 다른 지자체 소속이거나 없는 기사 | F-ACC-15 E1 |
| 409 | ACC_STATE_NOT_ALLOWED | 새 접수인데 기사가 이미 사용 중지 | F-ACC-17 E1 |
| 409 | ACC_ACCOUNT_TERMINATED | 그 지자체의 운영 종료가 반영됨. 새 중지를 받지 않음 | F-ACC-17 E2 |
| 409 | ACC_REQUEST_CONFLICT | 같은 제출 식별값에 대상 기사나 처음 사유가 다름. 기존 결과와 현장 잠금은 그대로 | F-ACC-17 E4 |

```http
POST /admin/account/drivers/0193d4e7-1da0-7fa4-a501-f4c7b1632020/stops HTTP/1.1
X-User-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632010
X-User-Role: TENANT_MASTER
X-User-Tenant-ID: 001
X-Session-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632204
X-Session-Version: 1
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632921
Content-Type: application/json

{"submissionId":"0193d4e7-1da0-7fa4-a501-f4c7b1632305","reason":"계약 종료에 따른 계정 중지"}
```

```json
{
  "data": {
    "stopRequestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632401",
    "status": "CONFIRMED",
    "stopReason": "ADMIN",
    "rejectReason": null,
    "loadCount": null
  }
}
```

<a id="api-acc-41" name="api-acc-41"></a>

### 2.41 API-ACC-41 발급·변경 결과 확인(지자체)

- GET `/admin/account/staff-requests/{requestId}` · F-ACC-11 관리자 계정 발급(A1) · F-ACC-13 관리자 계정 변경(A3) · F-ACC-14 배송기사 계정 발급(A1) · F-ACC-16 배송기사 정보 수정·재개·재발급(A3) · S4·S6 · R-ACC-08
- 응답을 받지 못한 지자체 MASTER가 자기가 보낸 원래 요청 번호로 결과만 확인한다. 계정·비밀번호를 만들지 않고 임시 비밀번호를 다시 주지 않으며 세션 종료와 감사 기록을 반복하지 않는다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-ID | string | Y | 원래 요청을 보낸 관리자 | Gateway가 붙임 |
| header | X-User-Tenant-ID | string | Y | 소속 지자체 번호 | Gateway가 붙임 |
| path | requestId | string | Y | 원래 발급·변경 요청 번호 | 36자 |
| query | action | string | Y | 요청 종류 | `ISSUE_ADMIN`, `ISSUE_DRIVER`, `REPLACE`, `REISSUE` |
| query | targetAccountId | string | N | 대상 계정 번호 | `REPLACE`, `REISSUE`일 때 필수 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.result | string | N | `DONE` 이미 발급됨·변경 완료(임시 비밀번호를 받지 못한 경우 포함), `PROCESSING` 같은 번호의 변경을 실행 중, `NOT_RECEIVED` 원본 조회에 성공했고 그 번호의 접수 기록이 없음(같은 번호·처음 입력으로 직접 다시 요청 가능) |
| 200 | data.accountId | string | Y | 계정 번호. `DONE`일 때만 |
| 200 | data.loginId | string | Y | 고정 로그인 ID. `DONE`일 때만 |
| 200 | data.name | string | Y | 담당자·기사 이름. `DONE`일 때만 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 409 | ACC_REQUEST_CONFLICT | 요청 번호와 대상·종류가 맞지 않음. 결과를 공개하지 않음 | S6 E1 |
| 503 | ACC_RESULT_UNCONFIRMED | 접수 대조 실패·조회 실패·시간 초과. 새 번호를 만들지 않고 같은 번호로 조회만 다시 | S6 E2 |

```http
GET /admin/account/staff-requests/0193d4e7-1da0-7fa4-a501-f4c7b1632303?action=ISSUE_DRIVER HTTP/1.1
X-User-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632010
X-User-Role: TENANT_MASTER
X-User-Tenant-ID: 001
X-Session-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632204
X-Session-Version: 1
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632922
```

```json
{
  "data": {
    "result": "DONE",
    "accountId": "0193d4e7-1da0-7fa4-a501-f4c7b1632020",
    "loginId": "drv_001_0007",
    "name": "최기사"
  }
}
```

<a id="api-acc-42" name="api-acc-42"></a>

### 2.42 API-ACC-42 지자체 이용자 최소 정보 조회

- POST `/admin/account/user-lookups` · F-ACC-21 지자체 이용자 최소 정보 제공 · R-ACC-01
- 지자체 관리자가 billing의 이용자·미납 현황 화면([API-BIL-11·12](../billing/Billing_API명세서.md))에서 받은 이용자 확인값을 그대로 넘긴다. account는 서명·만료 시각·지자체·회원 목록을 검증하고, 확인값에 든 회원만 회원 번호·가린 이름·계정 상태를 준다. 프론트가 보낸 회원 목록만으로는 관할을 인정하지 않는다. 조회마다 감사 기록을 남긴다.
- 이용자 확인값의 형식은 `base64url(payload).base64url(HMAC-SHA256 서명)`. payload는 `tenantId`, `userIds`, `expiresAt`을 담은 UTF-8 JSON이다. 패딩 없이 Base64URL로 인코딩한 첫 부분의 ASCII 바이트를 서명하고 서명도 패딩 없이 인코딩한다. 서명 키는 billing과 account만 읽는 비밀 값으로 둔다(7장). account의 `moduta.account.user-verify-key`는 키 문자열을 UTF-8로 읽고 값이 없으면 조회를 거절한다.
- billing은 발급 시각에 5분을 더해 `expiresAt`을 정한다. account는 두 서비스의 시계 차이를 고려해 미래 시각의 상한에만 30초를 더한다. account DB 현재 시각을 기준으로 만료까지 정확히 330초 남으면 허용하고, 330초를 넘으면 거절한다. 만료 시각에 도달한 순간부터는 여유 없이 거절한다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-Role | string | Y | 역할 | `TENANT_MASTER`, `TENANT_GENERAL` |
| header | X-User-Tenant-ID | string | Y | 소속 지자체 번호 | 확인값의 지자체와 같아야 함 |
| body | userVerifyToken | string | Y | 이용자 확인값 | billing이 준 값 그대로 |
| body | userIds[] | array | Y | 조회할 회원 번호 | 1~100개. 모두 확인값에 들어 있어야 함 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.users[].userId | string | N | 회원 번호 |
| 200 | data.users[].maskedName | string | Y | 가린 이름(첫 글자만). 첫 로그인 전과 탈퇴는 null |
| 200 | data.users[].status | string | N | 계정 상태. 탈퇴는 `WITHDRAWN`만 주고 다른 값은 주지 않음 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 403 | ACC_REQUESTER_INVALID | Gateway 통과 뒤 세션·계정·관할을 다시 확인하지 못함. 거절 감사 기록만 남김 | F-ACC-21 E1 |
| 403 | ACC_USER_LOOKUP_DENIED | 중앙 역할, 다른 지자체, 확인값 누락·서명 검증 실패·만료, 만료까지 330초 초과, 확인값에 없는 회원 포함. 개인정보를 주지 않음 | F-ACC-21 E1 |
| 400 | ACC_LOOKUP_LIMIT_EXCEEDED | 요청당 조회 한도 초과 | F-ACC-21 E1 |

```http
POST /admin/account/user-lookups HTTP/1.1
X-User-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632011
X-User-Role: TENANT_GENERAL
X-User-Tenant-ID: 001
X-Session-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632205
X-Session-Version: 1
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632923
Content-Type: application/json

{"userVerifyToken":"eyJ0ZW5hbnRJZCI6IjAwMSJ9.c2lnbmF0dXJl","userIds":["0193d4e7-1da0-7fa4-a501-f4c7b1632001"]}
```

```json
{
  "data": {
    "users": [
      { "userId": "0193d4e7-1da0-7fa4-a501-f4c7b1632001", "maskedName": "김**", "status": "ACTIVE" }
    ]
  }
}
```

### 2.D 중앙 관리자 구역(`/central/account`)

중앙 MASTER는 중앙 GENERAL, 모든 지자체의 지자체 MASTER, 청구 운영 담당자를 보고, 중앙 GENERAL은 모든 지자체의 지자체 MASTER만 본다. 변경은 중앙 MASTER만 한다. 대상의 준비 확인 대기는 요청자 제한으로 보지 않는다.

<a id="api-acc-43" name="api-acc-43"></a>

### 2.43 API-ACC-43 중앙 GENERAL·청구 운영 담당자 발급

- POST `/central/account/admins` · F-ACC-11 관리자 계정 발급 · S4 관리자·배송기사 신규 발급 · R-ACC-08
- 중앙 MASTER가 중앙 GENERAL(`central_gen_{순번}`)이나 청구 운영 담당자(고정 지자체 없이 `billing_op_{순번}`. 역할별 0001부터 증가, 재사용 금지)를 발급한다. 재전송·결과 확인 기준은 API-ACC-27과 같고 결과 확인은 [API-ACC-50](#api-acc-50)이다. Tenant F-TNT-14는 부르지 않는다.
- 청구 운영 담당자를 새로 발급했을 때만 [EV-ACC-08](#ev-acc-08)로 계정 번호·`ACTIVE`·최초 계정 상태 버전을 알린다. 기존 결과를 다시 줄 때는 발행하지 않는다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-ID | string | Y | 발급자 계정 번호 | Gateway가 붙임 |
| body | issueRequestId | string | Y | 발급 요청 번호 | 화면이 만든 UUIDv7. 36자 |
| body | roleCode | string | Y | 발급할 역할 | `CENTRAL_GENERAL`, `BILLING_OPERATOR` |
| body | name | string | Y | 담당자 이름 | 2~30자 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.result | string | N | `ISSUED`, `ALREADY_ISSUED`(F-ACC-11 A1) |
| 200 | data.accountId | string | N | 계정 번호 |
| 200 | data.loginId | string | N | 고정 로그인 ID |
| 200 | data.roleCode | string | N | 역할 코드 |
| 200 | data.name | string | N | 담당자 이름 |
| 200 | data.temporaryPassword | string | Y | 임시 비밀번호. `ISSUED`일 때만 |
| 200 | data.temporaryExpiresAt | string | Y | 임시 비밀번호 만료 시각 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 403 | ACC_ROLE_NOT_ISSUABLE | 발급자 범위 밖의 역할 | 공통 예외 |
| 409 | ACC_REQUEST_CONFLICT | 같은 발급 요청 번호에 다른 입력 | F-ACC-11 E4, S4 E1 |

```http
POST /central/account/admins HTTP/1.1
X-User-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632030
X-User-Role: CENTRAL_MASTER
X-Session-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632206
X-Session-Version: 1
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632924
Content-Type: application/json

{"issueRequestId":"0193d4e7-1da0-7fa4-a501-f4c7b1632306","roleCode":"BILLING_OPERATOR","name":"정청구"}
```

```json
{
  "data": {
    "result": "ISSUED",
    "accountId": "0193d4e7-1da0-7fa4-a501-f4c7b1632031",
    "loginId": "billing_op_0001",
    "roleCode": "BILLING_OPERATOR",
    "name": "정청구",
    "temporaryPassword": "Tmp#9xC4kD7s",
    "temporaryExpiresAt": "2026-12-26T13:00:00+09:00"
  }
}
```

<a id="api-acc-44" name="api-acc-44"></a>

### 2.44 API-ACC-44 관리자 목록(중앙)

- GET `/central/account/admins` · F-ACC-12 관리자 계정 조회 · R-ACC-01
- 요청자 역할의 조회 범위만 준다. 청구 운영 담당자는 중앙 MASTER에게만 보이고 배정 거래·금액은 주지 않는다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-Role | string | Y | 역할 | `CENTRAL_MASTER`, `CENTRAL_GENERAL` |
| query | roleCode | string | N | 역할 | `CENTRAL_GENERAL`, `TENANT_MASTER`, `BILLING_OPERATOR` |
| query | tenantId | string | N | 지자체 번호(지자체 MASTER만 거름) | 3자리 |
| query | status | string | N | 계정 상태 | `ACTIVE`, `STOPPED` |
| query | name | string | N | 담당자 이름(부분 일치) | 30자 이하 |
| query | loginId | string | N | 고정 로그인 ID(앞부분 일치) | 40자 이하 |
| query | cursor | string | N | 다음 쪽 커서 | 앞 응답의 값 |
| query | size | integer | N | 쪽 크기 | 기본 20, 최대 100 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data[].accountId | string | N | 계정 번호 |
| 200 | data[].loginId | string | N | 고정 로그인 ID |
| 200 | data[].name | string | N | 담당자 이름 |
| 200 | data[].roleCode | string | N | 역할 코드 |
| 200 | data[].tenantId | string | Y | 소속 지자체 번호. 지자체 MASTER만 |
| 200 | data[].status | string | N | 계정 상태 |
| 200 | data[].isChangeRequired | boolean | N | 최초 비밀번호 변경 필요 여부 |
| 200 | data[].issuedAt | string | N | 발급일 |
| 200 | page.nextCursor | string | Y | 다음 쪽 커서 |
| 200 | page.size | integer | N | 쪽 크기 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | ACC_INVALID_REQUEST | 검색 조건 형식 오류 | 입력 검증 |

```http
GET /central/account/admins?roleCode=BILLING_OPERATOR HTTP/1.1
X-User-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632030
X-User-Role: CENTRAL_MASTER
X-Session-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632206
X-Session-Version: 1
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632925
```

```json
{
  "data": [
    {
      "accountId": "0193d4e7-1da0-7fa4-a501-f4c7b1632031",
      "loginId": "billing_op_0001",
      "name": "정청구",
      "roleCode": "BILLING_OPERATOR",
      "tenantId": null,
      "status": "ACTIVE",
      "isChangeRequired": true,
      "issuedAt": "2026-12-19T13:00:00+09:00"
    }
  ],
  "page": { "nextCursor": null, "size": 20 }
}
```

<a id="api-acc-45" name="api-acc-45"></a>

### 2.45 API-ACC-45 관리자 상세(중앙)

- GET `/central/account/admins/{accountId}` · F-ACC-12 관리자 계정 조회 · R-ACC-01
- 응답 항목은 API-ACC-29와 같다. 중앙 MASTER가 중앙 GENERAL이나 청구 운영 담당자를 보면 계정 상태 버전을 함께 받는다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-Role | string | Y | 역할 | `CENTRAL_MASTER`, `CENTRAL_GENERAL` |
| path | accountId | string | Y | 조회할 계정 번호 | 36자 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.accountId | string | N | 계정 번호 |
| 200 | data.loginId | string | N | 고정 로그인 ID |
| 200 | data.name | string | N | 담당자 이름 |
| 200 | data.roleCode | string | N | 역할 코드 |
| 200 | data.tenantId | string | Y | 소속 지자체 번호. 지자체 MASTER만 |
| 200 | data.status | string | N | 계정 상태 |
| 200 | data.stopReason | string | Y | 중지 사유 |
| 200 | data.isChangeRequired | boolean | N | 최초 비밀번호 변경 필요 여부 |
| 200 | data.temporaryExpiresAt | string | Y | 임시 비밀번호 만료 시각. 최초 변경 전에만 |
| 200 | data.issuedAt | string | N | 발급일 |
| 200 | data.updatedAt | string | N | 최종 변경일 |
| 200 | data.stateVersion | integer | Y | 계정 상태 버전. 요청자가 중앙 MASTER이고 대상이 사용 또는 관리자 중지 상태의 중앙 GENERAL·청구 운영 담당자일 때만 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 404 | ACC_ACCOUNT_NOT_FOUND | 조회 범위 밖이거나 없는 계정 | F-ACC-12 E1 |

```http
GET /central/account/admins/0193d4e7-1da0-7fa4-a501-f4c7b1632031 HTTP/1.1
X-User-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632030
X-User-Role: CENTRAL_MASTER
X-Session-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632206
X-Session-Version: 1
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632926
```

```json
{
  "data": {
    "accountId": "0193d4e7-1da0-7fa4-a501-f4c7b1632031",
    "loginId": "billing_op_0001",
    "name": "정청구",
    "roleCode": "BILLING_OPERATOR",
    "tenantId": null,
    "status": "ACTIVE",
    "stopReason": null,
    "isChangeRequired": false,
    "temporaryExpiresAt": null,
    "issuedAt": "2026-12-19T13:00:00+09:00",
    "updatedAt": "2026-12-19T13:20:00+09:00",
    "stateVersion": 1
  }
}
```

<a id="api-acc-46" name="api-acc-46"></a>

### 2.46 API-ACC-46 지자체 상세용 지자체 MASTER 조회

- 운영 종료 후 파기 전에는 `isIssued=true`다. 목록·상세(API-ACC-44·45)와 마찬가지로 종료 당시 마지막 담당자만 표시한다.
- GET `/central/account/tenant-masters/{tenantId}` · F-ACC-12 관리자 계정 조회(지자체 상세용) · R-ACC-01
- 관리자 웹이 tenant의 지자체 상세 응답에서 받은 지자체 번호로 따로 부른다. tenant는 account를 부르지 않는다. 그 번호에 발급한 MASTER의 고정 로그인 ID와 담당자 이름만 준다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-Role | string | Y | 역할 | `CENTRAL_MASTER`, `CENTRAL_GENERAL` |
| path | tenantId | string | Y | 지자체 번호 | 3자리 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.tenantId | string | N | 지자체 번호 |
| 200 | data.isIssued | boolean | N | 발급 여부. 미발급·파기 완료면 false(표시할 정보 없음) |
| 200 | data.accountId | string | Y | 계정 번호. 상세(API-ACC-45)와 교체·재발급(API-ACC-49)에 씀 |
| 200 | data.loginId | string | Y | 고정 로그인 ID |
| 200 | data.name | string | Y | 담당자 이름 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | ACC_INVALID_REQUEST | 지자체 번호 형식 오류 | 입력 검증 |

```http
GET /central/account/tenant-masters/001 HTTP/1.1
X-User-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632030
X-User-Role: CENTRAL_MASTER
X-Session-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632206
X-Session-Version: 1
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632927
```

```json
{
  "data": {
    "tenantId": "001",
    "isIssued": true,
    "accountId": "0193d4e7-1da0-7fa4-a501-f4c7b1632010",
    "loginId": "tnt_001_master",
    "name": "한관리"
  }
}
```

<a id="api-acc-47" name="api-acc-47"></a>

### 2.47 API-ACC-47 관리자 중지(중앙)

- POST `/central/account/admins/{accountId}/stops` · F-ACC-13 관리자 계정 변경(중지) · R-ACC-01
- 중앙 MASTER가 중앙 GENERAL이나 청구 운영 담당자를 중지한다. 판정은 API-ACC-30과 같다. 청구 운영 담당자의 중지가 확정되면 [EV-ACC-08](#ev-acc-08)로 계정 번호·`STOPPED`·새 계정 상태 버전을 알린다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-ID | string | Y | 변경자 계정 번호 | Gateway가 붙임 |
| path | accountId | string | Y | 대상 계정 번호 | 36자 |
| body | expectedStateVersion | integer | Y | 상세에서 받은 계정 상태 버전 | 0 이상 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.accountId | string | N | 계정 번호 |
| 200 | data.status | string | N | `STOPPED` |
| 200 | data.stopReason | string | N | `ADMIN` |
| 200 | data.stateVersion | integer | N | 바뀐 계정 상태 버전 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 404 | ACC_ACCOUNT_NOT_FOUND | 범위 밖이거나 없는 계정 | F-ACC-12 E1 |
| 409 | ACC_CHANGE_NOT_ALLOWED | 중지·재개를 허용하지 않는 대상(중앙 MASTER, 지자체 MASTER) | F-ACC-13 E1 |
| 409 | ACC_STATE_NOT_ALLOWED | 이미 중지된 계정 | F-ACC-13 E4 |
| 409 | ACC_STATE_VERSION_MISMATCH | 계정 상태 버전이 다르거나 확인 불가 | F-ACC-13 E7 |

```http
POST /central/account/admins/0193d4e7-1da0-7fa4-a501-f4c7b1632031/stops HTTP/1.1
X-User-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632030
X-User-Role: CENTRAL_MASTER
X-Session-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632206
X-Session-Version: 1
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632928
Content-Type: application/json

{"expectedStateVersion":1}
```

```json
{
  "data": {
    "accountId": "0193d4e7-1da0-7fa4-a501-f4c7b1632031",
    "status": "STOPPED",
    "stopReason": "ADMIN",
    "stateVersion": 2
  }
}
```

<a id="api-acc-48" name="api-acc-48"></a>

### 2.48 API-ACC-48 관리자 재개(중앙)

- POST `/central/account/admins/{accountId}/resumes` · F-ACC-13 관리자 계정 변경(A1 재개) · R-ACC-01
- 판정은 API-ACC-31과 같고 Tenant F-TNT-14는 부르지 않는다. 청구 운영 담당자를 재개하면 [EV-ACC-08](#ev-acc-08)로 `ACTIVE`와 새 버전을 알린다. 재개 전 세션에는 새 버전을 덧씌우지 않는다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-ID | string | Y | 변경자 계정 번호 | Gateway가 붙임 |
| path | accountId | string | Y | 대상 계정 번호 | 36자 |
| body | expectedStateVersion | integer | Y | 상세에서 받은 계정 상태 버전 | 0 이상 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.accountId | string | N | 계정 번호 |
| 200 | data.status | string | N | `ACTIVE` |
| 200 | data.stateVersion | integer | N | 바뀐 계정 상태 버전 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 404 | ACC_ACCOUNT_NOT_FOUND | 범위 밖이거나 없는 계정 | F-ACC-12 E1 |
| 409 | ACC_CHANGE_NOT_ALLOWED | 중지·재개를 허용하지 않는 대상 | F-ACC-13 E1 |
| 409 | ACC_STATE_NOT_ALLOWED | 이미 사용 상태 | F-ACC-13 E4 |
| 409 | ACC_STATE_VERSION_MISMATCH | 계정 상태 버전이 다르거나 확인 불가 | F-ACC-13 E7 |

```http
POST /central/account/admins/0193d4e7-1da0-7fa4-a501-f4c7b1632031/resumes HTTP/1.1
X-User-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632030
X-User-Role: CENTRAL_MASTER
X-Session-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632206
X-Session-Version: 1
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632929
Content-Type: application/json

{"expectedStateVersion":2}
```

```json
{
  "data": { "accountId": "0193d4e7-1da0-7fa4-a501-f4c7b1632031", "status": "ACTIVE", "stateVersion": 3 }
}
```

<a id="api-acc-49" name="api-acc-49"></a>

### 2.49 API-ACC-49 관리자 교체·재발급(중앙)

- POST `/central/account/admins/{accountId}/reissues` · F-ACC-13 관리자 계정 변경(A2 교체·재발급, A3) · S6 교체·재발급 결과 확인 · R-ACC-08
- 중앙 MASTER가 중앙 GENERAL, 지자체 MASTER, 청구 운영 담당자를 대상으로 한다. 요청·응답과 재전송 기준은 API-ACC-32와 같다. 지자체 MASTER는 등록 대기 중에도 교체·재발급할 수 있다. 청구 운영 담당자는 임시 비밀번호 재발급(`REISSUE`)만 된다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-ID | string | Y | 변경자 계정 번호 | Gateway가 붙임 |
| path | accountId | string | Y | 대상 계정 번호 | 36자 |
| body | changeRequestId | string | Y | 변경 요청 번호 | 화면이 만든 UUIDv7. 36자 |
| body | action | string | Y | 변경 종류 | `REPLACE`, `REISSUE` |
| body | newName | string | N | 새 담당자 이름 | `REPLACE`일 때 필수. 2~30자 |
| body | reason | string | Y | 사유 | 5~200자 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.result | string | N | `DONE`, `PROCESSING`(F-ACC-13 A3) |
| 200 | data.accountId | string | N | 계정 번호 |
| 200 | data.loginId | string | N | 고정 로그인 ID |
| 200 | data.name | string | N | 담당자 이름 |
| 200 | data.temporaryPassword | string | Y | 임시 비밀번호. 새 요청을 확정했고 가장 최근 재발급일 때만 |
| 200 | data.temporaryExpiresAt | string | Y | 임시 비밀번호 만료 시각 |
| 200 | data.isPasswordWithheld | boolean | N | 비밀번호를 보여 주지 않았는지(F-ACC-13 E5) |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 404 | ACC_ACCOUNT_NOT_FOUND | 범위 밖이거나 없는 계정 | F-ACC-12 E1 |
| 409 | ACC_STATE_NOT_ALLOWED | 사용 중지 계정의 교체·재발급 | F-ACC-13 E4 |
| 409 | ACC_ACCOUNT_TERMINATED | 운영 종료가 반영된 지자체의 MASTER | F-ACC-13 E3 |
| 409 | ACC_REQUEST_CONFLICT | 기존 변경 요청 번호의 대상·종류·처음 입력 불일치 | F-ACC-13 E6, S6 E1 |
| 409 | ACC_REISSUE_IN_PROGRESS | 같은 대상의 다른 교체·재발급이 처리 중 | F-ACC-13 E8 |
| 409 | ACC_BILLING_OPERATOR_REPLACE_DENIED | 청구 운영 담당자의 담당자 교체. 후임자 계정을 새로 발급하고 billing에서 미처리 건을 재배정 | F-ACC-13 E9 |

```http
POST /central/account/admins/0193d4e7-1da0-7fa4-a501-f4c7b1632010/reissues HTTP/1.1
X-User-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632030
X-User-Role: CENTRAL_MASTER
X-Session-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632206
X-Session-Version: 1
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632930
Content-Type: application/json

{"changeRequestId":"0193d4e7-1da0-7fa4-a501-f4c7b1632307","action":"REISSUE","reason":"임시 비밀번호 만료로 재발급"}
```

```json
{
  "data": {
    "result": "DONE",
    "accountId": "0193d4e7-1da0-7fa4-a501-f4c7b1632010",
    "loginId": "tnt_001_master",
    "name": "한관리",
    "temporaryPassword": "Tmp#6gF1jH8w",
    "temporaryExpiresAt": "2026-12-26T14:00:00+09:00",
    "isPasswordWithheld": false
  }
}
```

<a id="api-acc-50" name="api-acc-50"></a>

### 2.50 API-ACC-50 발급·변경 결과 확인(중앙)

- GET `/central/account/staff-requests/{requestId}` · F-ACC-11 관리자 계정 발급(A1) · F-ACC-13 관리자 계정 변경(A3) · S4·S6
- 중앙 MASTER가 자기가 보낸 요청의 결과만 확인한다. 기준은 API-ACC-41과 같다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-ID | string | Y | 원래 요청을 보낸 관리자 | Gateway가 붙임 |
| path | requestId | string | Y | 원래 발급·변경 요청 번호 | 36자 |
| query | action | string | Y | 요청 종류 | `ISSUE_ADMIN`, `REPLACE`, `REISSUE` |
| query | targetAccountId | string | N | 대상 계정 번호 | `REPLACE`, `REISSUE`일 때 필수 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.result | string | N | `DONE`, `PROCESSING`, `NOT_RECEIVED` |
| 200 | data.accountId | string | Y | 계정 번호. `DONE`일 때만 |
| 200 | data.loginId | string | Y | 고정 로그인 ID. `DONE`일 때만 |
| 200 | data.name | string | Y | 담당자 이름. `DONE`일 때만 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 409 | ACC_REQUEST_CONFLICT | 요청 번호와 대상·종류가 맞지 않음 | S6 E1 |
| 503 | ACC_RESULT_UNCONFIRMED | 접수 대조 실패·조회 실패·시간 초과 | S6 E2 |

```http
GET /central/account/staff-requests/0193d4e7-1da0-7fa4-a501-f4c7b1632306?action=ISSUE_ADMIN HTTP/1.1
X-User-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632030
X-User-Role: CENTRAL_MASTER
X-Session-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632206
X-Session-Version: 1
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632931
```

```json
{
  "data": {
    "result": "NOT_RECEIVED",
    "accountId": null,
    "loginId": null,
    "name": null
  }
}
```

### 2.E 운영 구역(`/ops/account`)

허용 IP로 막지 않고 Gateway가 로그인과 역할을 확인한 요청만 들어온다(Gateway D-GWY-07, 12/19 변경). ROOT의 계정 업무(중앙 MASTER 발급·교체·재발급, account 운영 담당자 발급·조회·중지·재개·임시 비밀번호 재발급), ROOT의 수동 확인 건 조회·충돌 건 등록·배정([API-ACC-71](#api-acc-71)~[74](#api-acc-74)), account 운영 담당자의 본인 배정 건 조회와 수동 확인 업무([API-ACC-71](#api-acc-71)·[72](#api-acc-72)·[75](#api-acc-75)·[54](#api-acc-54))만 둔다. 수동 확인 건의 뜻과 흐름은 F-ACC-31 수동 확인 건 조회·배정에 있다.

<a id="api-acc-51" name="api-acc-51"></a>

### 2.51 API-ACC-51 중앙 MASTER 발급

- POST `/ops/account/central-masters` · F-ACC-11 관리자 계정 발급 · S4 관리자·배송기사 신규 발급 · R-ACC-08
- ROOT가 플랫폼에 하나뿐인 중앙 MASTER(`central_master`)를 발급한다. 발급 요청 번호를 쓰지 않고 한 계정 유일 제약으로 막는다. 응답을 잃은 뒤 다시 보내면 `ACC_CENTRAL_MASTER_EXISTS`를 받고, 임시 비밀번호가 필요하면 API-ACC-52로 재발급한다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-ID | string | Y | ROOT 계정 번호 | Gateway가 붙임 |
| body | name | string | Y | 담당자 이름 | 2~30자 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.accountId | string | N | 계정 번호 |
| 200 | data.loginId | string | N | 고정 로그인 ID. `central_master` |
| 200 | data.name | string | N | 담당자 이름 |
| 200 | data.temporaryPassword | string | N | 임시 비밀번호. 한 번만 |
| 200 | data.temporaryExpiresAt | string | N | 임시 비밀번호 만료 시각 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 409 | ACC_CENTRAL_MASTER_EXISTS | 중앙 MASTER가 이미 있음. 교체·재발급으로 안내 | F-ACC-11 E1 |

```http
POST /ops/account/central-masters HTTP/1.1
X-User-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632040
X-User-Role: ROOT
X-Session-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632207
X-Session-Version: 1
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632932
Content-Type: application/json

{"name":"강중앙"}
```

```json
{
  "data": {
    "accountId": "0193d4e7-1da0-7fa4-a501-f4c7b1632030",
    "loginId": "central_master",
    "name": "강중앙",
    "temporaryPassword": "Tmp#1aS5dF9g",
    "temporaryExpiresAt": "2026-12-26T09:00:00+09:00"
  }
}
```

<a id="api-acc-52" name="api-acc-52"></a>

### 2.52 API-ACC-52 중앙 MASTER 교체·재발급

- POST `/ops/account/central-masters/reissues` · F-ACC-13 관리자 계정 변경(A2 교체·재발급, A3) · S6 교체·재발급 결과 확인 · R-ACC-08
- ROOT가 중앙 MASTER의 담당자를 바꾸거나 임시 비밀번호를 다시 만든다. 대상이 하나뿐이라 계정 번호를 받지 않는다. 재전송 기준은 API-ACC-32와 같고 결과 확인은 [API-ACC-53](#api-acc-53)이다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-ID | string | Y | ROOT 계정 번호 | Gateway가 붙임 |
| body | changeRequestId | string | Y | 변경 요청 번호 | UUIDv7. 36자 |
| body | action | string | Y | 변경 종류 | `REPLACE`, `REISSUE` |
| body | newName | string | N | 새 담당자 이름 | `REPLACE`일 때 필수 |
| body | reason | string | Y | 사유 | 5~200자 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.result | string | N | `DONE`, `PROCESSING`(F-ACC-13 A3) |
| 200 | data.accountId | string | N | 계정 번호 |
| 200 | data.loginId | string | N | 고정 로그인 ID |
| 200 | data.name | string | N | 담당자 이름 |
| 200 | data.temporaryPassword | string | Y | 임시 비밀번호. 새 요청을 확정했고 가장 최근 재발급일 때만 |
| 200 | data.temporaryExpiresAt | string | Y | 임시 비밀번호 만료 시각 |
| 200 | data.isPasswordWithheld | boolean | N | 비밀번호를 보여 주지 않았는지(F-ACC-13 E5) |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 404 | ACC_ACCOUNT_NOT_FOUND | 중앙 MASTER가 아직 없음 | 공통 예외 |
| 409 | ACC_REQUEST_CONFLICT | 기존 변경 요청 번호의 종류·처음 입력 불일치 | F-ACC-13 E6, S6 E1 |
| 409 | ACC_REISSUE_IN_PROGRESS | 다른 교체·재발급이 처리 중 | F-ACC-13 E8 |

```http
POST /ops/account/central-masters/reissues HTTP/1.1
X-User-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632040
X-User-Role: ROOT
X-Session-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632207
X-Session-Version: 1
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632933
Content-Type: application/json

{"changeRequestId":"0193d4e7-1da0-7fa4-a501-f4c7b1632308","action":"REPLACE","newName":"윤중앙","reason":"중앙 책임자 변경"}
```

```json
{
  "data": {
    "result": "DONE",
    "accountId": "0193d4e7-1da0-7fa4-a501-f4c7b1632030",
    "loginId": "central_master",
    "name": "윤중앙",
    "temporaryPassword": "Tmp#8kL3zX6v",
    "temporaryExpiresAt": "2026-12-26T15:00:00+09:00",
    "isPasswordWithheld": false
  }
}
```

<a id="api-acc-53" name="api-acc-53"></a>

### 2.53 API-ACC-53 발급·변경 결과 확인(운영)

- GET `/ops/account/staff-requests/{requestId}` · F-ACC-11 관리자 계정 발급(A1) · F-ACC-13 관리자 계정 변경(A3) · S4·S6
- ROOT가 자기가 보낸 중앙 MASTER 교체·재발급 요청과 account 운영 담당자 발급([API-ACC-65](#api-acc-65))·임시 비밀번호 재발급([API-ACC-70](#api-acc-70)) 요청의 결과만 확인한다. 기준은 API-ACC-41과 같다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-ID | string | Y | ROOT 계정 번호 | Gateway가 붙임 |
| path | requestId | string | Y | 원래 발급·변경 요청 번호 | 36자 |
| query | action | string | Y | 요청 종류 | `ISSUE_ADMIN`(account 운영 담당자 발급), `REPLACE`, `REISSUE` |
| query | targetAccountId | string | N | 대상 계정 번호 | account 운영 담당자의 `REISSUE`일 때 필수. 없으면 중앙 MASTER의 요청으로 봄 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.result | string | N | `DONE`, `PROCESSING`, `NOT_RECEIVED` |
| 200 | data.accountId | string | Y | 계정 번호. `DONE`일 때만 |
| 200 | data.loginId | string | Y | 고정 로그인 ID. `DONE`일 때만 |
| 200 | data.name | string | Y | 담당자 이름. `DONE`일 때만 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 409 | ACC_REQUEST_CONFLICT | 요청 번호와 대상·종류가 맞지 않음 | S6 E1 |
| 503 | ACC_RESULT_UNCONFIRMED | 접수 대조 실패·조회 실패·시간 초과 | S6 E2 |

```http
GET /ops/account/staff-requests/0193d4e7-1da0-7fa4-a501-f4c7b1632308?action=REPLACE HTTP/1.1
X-User-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632040
X-User-Role: ROOT
X-Session-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632207
X-Session-Version: 1
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632934
```

```json
{
  "data": {
    "result": "DONE",
    "accountId": "0193d4e7-1da0-7fa4-a501-f4c7b1632030",
    "loginId": "central_master",
    "name": "윤중앙"
  }
}
```

<a id="api-acc-54" name="api-acc-54"></a>

### 2.54 API-ACC-54 탈퇴 확정 통지 재전송

- POST `/ops/account/withdrawals/{withdrawalRequestId}/confirm-replays` · F-ACC-26 시민 탈퇴 결과 재확인(A1 확정 통지 충돌 복구) · R-ACC-09 · D-ACC-47
- [API-ACC-73](#api-acc-73)으로 등록한 확정 통지 충돌 건의 현재 담당자가 [billing 충돌 경보](../billing/Billing_API명세서.md#ev-com-01)의 `params.lockedWithdrawalRequestId` 또는 ROOT가 등록 메모(`note`)에 옮겨 적은 그 번호를 [API-ACC-72](#api-acc-72)의 `originRequestId`와 대조한다. 경보 당시의 잠금 번호를 근거로 쓰며 현재 잠금을 따로 조회하지 않는다(Billing D-BIL-40).
- **번호 일치** · 같은 상세의 `originRequestId`를 경로의 `withdrawalRequestId`로, `subjectAccountId`를 본문의 `userId`로 넣어 호출한다. 경보의 `businessId`는 billing이 받은 통지의 번호여서 잠금 번호와 다를 수 있다. 잠금 확인(S3)을 다시 실행하거나 탈퇴 확정 자체를 바꾸지 않는다.
- 이 역할의 코드는 `ACCOUNT_OPERATOR`다(D-ACC-50). 계정은 ROOT가 [API-ACC-65](#api-acc-65)로 발급하고 [API-ACC-66](#api-acc-66)~[70](#api-acc-70)으로 관리한다. Gateway RT-GWY-74가 이 역할을 확인하고, account는 그 탈퇴 요청의 열린 확정 통지 충돌 건(`manual_check`)이 있고 `X-User-ID`가 그 건의 현재 담당자인지 확인한다. 열린 건이 없거나 다른 담당자의 건이면 탈퇴 요청이 있는지도 알리지 않고 404로 답한다.
- **호출 전 보류** · 같은 회원이라도 잠금 번호가 `originRequestId`와 다르거나 null(진행 중인 잠금 없음)이거나 누락됐거나 근거가 불명확하면 호출하지 않는다. 배정 담당자가 별도 운영 기록에 수동 확인 건 번호와 개인을 식별할 수 없는 사유만 남긴다. 건은 `OPEN`을 유지한다. 이때는 응답이 없고 account에 새 시도·감사 기록·재전송 이력이 생기지 않으며 이 API를 통한 통지도 없다.
- **서버 대조 범위** · account는 경로의 확정 원본과 제출한 `userId`를 대조한다. 잠금 번호를 별도로 받지 않고 billing을 호출하거나 `note`·`evidenceRef`에서 번호를 추출하지 않는다. 따라서 다른 잠금이거나 근거가 불명확해도 담당자가 원본과 같은 회원 번호로 잘못 호출하면 `REPLAYED`로 건이 닫힐 수 있다.
- 호출 후 회원 번호가 다르면 시도 횟수를 올리고 확인 시각과 `HELD`를 기록한다. [EV-ACC-04](#ev-acc-04)와 재전송 이력은 만들지 않는다. 호출 전 보류와 `HELD` 모두 근거를 보완한 뒤 같은 건에서 다시 대조한다.
- 회원 번호가 일치하면 [EV-ACC-04](#ev-acc-04)를 다시 보낸다. payload의 회원 번호·탈퇴 요청 번호·최초 확정 시각(`confirmedAt`)은 원본 그대로 두고, 봉투의 `occurredAt`에는 담당자가 재전송한 시각을 담는다. 재전송 이력(`withdrawal_replay`)과 같은 트랜잭션에서 건을 닫는다. account의 종결은 billing의 이용권 소멸 여부를 보장하지 않는다(Billing F-BIL-20 회원 탈퇴 취소와 확정 2단계·E1). 두 처리 결과 모두 [EV-ACC-06](#ev-acc-06)에 수행자와 사유를 남긴다(재전송은 `SUCCESS`, 회원 불일치는 `HELD`).

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-ID | string | Y | 운영 담당자 계정 번호 | Gateway가 붙임. 그 탈퇴 요청의 열린 확정 통지 충돌 건의 현재 담당자여야 함 |
| path | withdrawalRequestId | string | Y | API-ACC-72의 `originRequestId` | 36자 |
| body | userId | string | Y | 같은 상세의 `subjectAccountId` | 유효한 번호가 원본과 다르면 `HELD` |
| body | evidenceRef | string | Y | billing 잠금 근거 참조 | 공백만 입력할 수 없음. ASCII 제어 문자 없이 1~80자 |
| body | reason | string | Y | 개인을 식별할 수 없는 대조 사유 | 앞뒤 공백을 뺀 5~200자. 남은 내용에 ASCII 제어 문자가 있거나 이름·전화번호·생년월일·이메일 등 개인정보, 비밀번호·토큰·증표가 포함된 것으로 판정되면 거절 |

`reason`에는 `청구 잠금 근거 대조`처럼 업무 사유만 적는다. `이름: 예시회원`, `연락처 010-0000-0000`, `회원 생년월일은 2000-01-01`, `예시 test@example.invalid`, `토큰: EXAMPLE`은 모두 400으로 거절한다.

`evidenceRef`의 공백 검사와 `reason`의 앞뒤 공백 제거는 Java `Character.isWhitespace` 기준이다. 줄 바꿈 없는 공백(U+00A0)은 이 검사에서 공백으로 처리되지 않는다.

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.result | string | N | `REPLAYED` 원본 재전송, `HELD` 제출한 회원 번호가 원본과 달라 재전송 보류(F-ACC-26 E2) |
| 200 | data.withdrawalRequestId | string | N | 탈퇴 요청 번호 |
| 200 | data.confirmedAt | string | Y | 원본의 최초 확정 시각. `REPLAYED`일 때만 |
| 200 | data.eventId | string | Y | 다시 보낸 공통 EV-ACC-04의 이벤트 번호. `HELD`면 null |
| 200 | data.manualCheckId | string | N | 처리한 수동 확인 건 번호 |
| 200 | data.manualCheckStatus | string | N | `CLOSED`(`REPLAYED`), `OPEN`(`HELD`) |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | ACC_INVALID_REQUEST | 필수 입력 누락·공백·형식 오류 또는 사유 검증 실패. 시도·감사 기록·통지 없음 | 입력 수정 |
| 404 | ACC_MANUAL_CHECK_NOT_FOUND | 그 탈퇴 요청의 열린 확정 통지 충돌 건이 없거나 요청한 담당자에게 배정되지 않음. 없는 탈퇴 요청과 확정되지 않은 탈퇴 요청도 건이 없으므로 여기에 해당 | F-ACC-26 E3 |

아래 예시에서 경보의 `businessId`는 `…2700`으로 끝난다. [API-ACC-73](#api-acc-73)으로 등록한 충돌 건(`…2752`)을 배정받아 API-ACC-72로 조회하면 등록 메모의 잠금 번호와 `originRequestId`가 모두 `0193d4e7-1da0-7fa4-a501-f4c7b1632701`이다. 이 번호로 경로를 만들고 같은 상세의 `subjectAccountId`(`0193d4e7-1da0-7fa4-a501-f4c7b1632001`)를 `userId`에 넣는다.

```http
POST /ops/account/withdrawals/0193d4e7-1da0-7fa4-a501-f4c7b1632701/confirm-replays HTTP/1.1
X-User-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632041
X-User-Role: ACCOUNT_OPERATOR
X-Session-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632208
X-Session-Version: 1
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632935
Content-Type: application/json

{"userId":"0193d4e7-1da0-7fa4-a501-f4c7b1632001","evidenceRef":"BIL-CASE-0193d4e7","reason":"경보의 잠금 번호와 확정 요청 번호 일치 확인"}
```

```json
{
  "data": {
    "result": "REPLAYED",
    "withdrawalRequestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632701",
    "confirmedAt": "2026-12-19T18:00:04+09:00",
    "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1632801",
    "manualCheckId": "0193d4e7-1da0-7fa4-a501-f4c7b1632752",
    "manualCheckStatus": "CLOSED"
  }
}
```

<a id="api-acc-65" name="api-acc-65"></a>

### 2.55 API-ACC-65 account 운영 담당자 발급

- POST `/ops/account/operators` · F-ACC-11 관리자 계정 발급 · S4 관리자·배송기사 신규 발급 · R-ACC-08·09 · D-ACC-50
- ROOT가 탈퇴·기사 중지의 수동 확인을 맡을 account 운영 담당자(`ACCOUNT_OPERATOR`, 고정 지자체 없이 개인별 순번형 `account_op_{순번}`, 역할별 0001부터 증가, 재사용 금지)를 발급한다. 모양과 재전송 기준은 [API-ACC-43](#api-acc-43)의 청구 운영 담당자 발급과 같고 결과 확인은 [API-ACC-53](#api-acc-53)이다. Tenant F-TNT-14는 부르지 않는다.
- 발급 이벤트는 보내지 않는다(받는 서비스가 없음). 감사 기록([EV-ACC-06](#ev-acc-06))만 남긴다. 조회·중지·재개·임시 비밀번호 재발급은 [API-ACC-66](#api-acc-66)~[70](#api-acc-70)이다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-ID | string | Y | ROOT 계정 번호 | Gateway가 붙임 |
| body | issueRequestId | string | Y | 발급 요청 번호 | 화면이 만든 UUIDv7. 36자 |
| body | name | string | Y | 담당자 이름 | 2~30자 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.result | string | N | `ISSUED`, `ALREADY_ISSUED`(F-ACC-11 A1) |
| 200 | data.accountId | string | N | 계정 번호 |
| 200 | data.loginId | string | N | 고정 로그인 ID |
| 200 | data.roleCode | string | N | 역할 코드. `ACCOUNT_OPERATOR` |
| 200 | data.name | string | N | 담당자 이름 |
| 200 | data.temporaryPassword | string | Y | 임시 비밀번호. `ISSUED`일 때만 |
| 200 | data.temporaryExpiresAt | string | Y | 임시 비밀번호 만료 시각 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 409 | ACC_REQUEST_CONFLICT | 같은 발급 요청 번호에 다른 입력 | F-ACC-11 E4, S4 E1 |

```http
POST /ops/account/operators HTTP/1.1
X-User-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632040
X-User-Role: ROOT
X-Session-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632207
X-Session-Version: 1
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632936
Content-Type: application/json

{"issueRequestId":"0193d4e7-1da0-7fa4-a501-f4c7b1632309","name":"문운영"}
```

```json
{
  "data": {
    "result": "ISSUED",
    "accountId": "0193d4e7-1da0-7fa4-a501-f4c7b1632041",
    "loginId": "account_op_0001",
    "roleCode": "ACCOUNT_OPERATOR",
    "name": "문운영",
    "temporaryPassword": "Tmp#4hQ8mN2w",
    "temporaryExpiresAt": "2026-12-26T16:00:00+09:00"
  }
}
```

<a id="api-acc-66" name="api-acc-66"></a>

### 2.56 API-ACC-66 account 운영 담당자 목록

- GET `/ops/account/operators` · F-ACC-12 관리자 계정 조회 · R-ACC-01 · D-ACC-50
- ROOT가 account 운영 담당자 계정만 본다. 모양은 [API-ACC-44](#api-acc-44)와 같다. 배정받은 수동 확인 건은 여기서 주지 않고 [API-ACC-71](#api-acc-71)의 `assigneeAccountId`로 본다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-Role | string | Y | 역할 | `ROOT` |
| query | status | string | N | 계정 상태 | `ACTIVE`, `STOPPED` |
| query | name | string | N | 담당자 이름(부분 일치) | 30자 이하 |
| query | loginId | string | N | 고정 로그인 ID(앞부분 일치) | 40자 이하 |
| query | cursor | string | N | 다음 쪽 커서 | 앞 응답의 값 |
| query | size | integer | N | 쪽 크기 | 기본 20, 최대 100 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data[].accountId | string | N | 계정 번호 |
| 200 | data[].loginId | string | N | 고정 로그인 ID |
| 200 | data[].name | string | N | 담당자 이름 |
| 200 | data[].roleCode | string | N | 역할 코드. `ACCOUNT_OPERATOR` |
| 200 | data[].status | string | N | 계정 상태 |
| 200 | data[].isChangeRequired | boolean | N | 최초 비밀번호 변경 필요 여부 |
| 200 | data[].issuedAt | string | N | 발급일 |
| 200 | page.nextCursor | string | Y | 다음 쪽 커서 |
| 200 | page.size | integer | N | 쪽 크기 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | ACC_INVALID_REQUEST | 검색 조건 형식 오류 | 입력 검증 |

```http
GET /ops/account/operators?status=ACTIVE HTTP/1.1
X-User-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632040
X-User-Role: ROOT
X-Session-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632207
X-Session-Version: 1
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632961
```

```json
{
  "data": [
    {
      "accountId": "0193d4e7-1da0-7fa4-a501-f4c7b1632041",
      "loginId": "account_op_0001",
      "name": "문운영",
      "roleCode": "ACCOUNT_OPERATOR",
      "status": "ACTIVE",
      "isChangeRequired": true,
      "issuedAt": "2026-12-19T16:00:00+09:00"
    }
  ],
  "page": { "nextCursor": null, "size": 20 }
}
```

<a id="api-acc-67" name="api-acc-67"></a>

### 2.57 API-ACC-67 account 운영 담당자 상세

- GET `/ops/account/operators/{accountId}` · F-ACC-12 관리자 계정 조회 · R-ACC-01 · D-ACC-50
- 응답 항목은 [API-ACC-45](#api-acc-45)와 같고 소속 지자체 번호는 없다. 계정 상태 버전을 항상 함께 주고, 화면은 이 값을 중지·재개 요청에 그대로 보낸다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-Role | string | Y | 역할 | `ROOT` |
| path | accountId | string | Y | 조회할 계정 번호 | 36자 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.accountId | string | N | 계정 번호 |
| 200 | data.loginId | string | N | 고정 로그인 ID |
| 200 | data.name | string | N | 담당자 이름 |
| 200 | data.roleCode | string | N | 역할 코드. `ACCOUNT_OPERATOR` |
| 200 | data.status | string | N | 계정 상태 |
| 200 | data.stopReason | string | Y | 중지 사유. 중지일 때 `ADMIN` |
| 200 | data.isChangeRequired | boolean | N | 최초 비밀번호 변경 필요 여부 |
| 200 | data.temporaryExpiresAt | string | Y | 임시 비밀번호 만료 시각. 최초 변경 전에만 |
| 200 | data.issuedAt | string | N | 발급일 |
| 200 | data.updatedAt | string | N | 최종 변경일 |
| 200 | data.stateVersion | integer | N | 계정 상태 버전 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 404 | ACC_ACCOUNT_NOT_FOUND | 없는 계정이거나 account 운영 담당자가 아닌 계정 | F-ACC-12 E1 |

```http
GET /ops/account/operators/0193d4e7-1da0-7fa4-a501-f4c7b1632041 HTTP/1.1
X-User-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632040
X-User-Role: ROOT
X-Session-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632207
X-Session-Version: 1
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632962
```

```json
{
  "data": {
    "accountId": "0193d4e7-1da0-7fa4-a501-f4c7b1632041",
    "loginId": "account_op_0001",
    "name": "문운영",
    "roleCode": "ACCOUNT_OPERATOR",
    "status": "ACTIVE",
    "stopReason": null,
    "isChangeRequired": false,
    "temporaryExpiresAt": null,
    "issuedAt": "2026-12-19T16:00:00+09:00",
    "updatedAt": "2026-12-19T16:20:00+09:00",
    "stateVersion": 1
  }
}
```

<a id="api-acc-68" name="api-acc-68"></a>

### 2.58 API-ACC-68 account 운영 담당자 중지

- POST `/ops/account/operators/{accountId}/stops` · F-ACC-13 관리자 계정 변경(중지) · R-ACC-01·06 · D-ACC-50
- ROOT가 account 운영 담당자를 중지한다. 판정은 [API-ACC-47](#api-acc-47)과 같다. 중지가 확정되면 그 계정의 세션을 끝내(Redis 세션 기록, 1.1) 다음 요청부터 수동 확인 경로([API-ACC-54](#api-acc-54)·[71](#api-acc-71)·[72](#api-acc-72)·[75](#api-acc-75))를 쓰지 못하게 한다.
- 상태 변경 이벤트는 보내지 않는다(청구 운영 담당자의 [EV-ACC-08](#ev-acc-08)에 해당하는 것이 없음. 받는 서비스가 없음). 감사 기록([EV-ACC-06](#ev-acc-06))만 남긴다. 끝나지 않은 수동 확인 건, 곧 그 계정에 배정된 열린 건(`manual_check`의 `status = OPEN`)이 하나라도 있으면 중지를 거절한다(409 `ACC_OPERATOR_ASSIGNMENT_REMAINS`). 배정 건은 자동으로 옮기지 않고, ROOT가 남은 건을 [API-ACC-74](#api-acc-74)로 다른 담당자에게 다시 배정하거나 해제한 뒤 중지한다(D-ACC-50·52). 중지와 새 배정이 동시에 오면 계정 행 잠금으로 한쪽만 성공한다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-ID | string | Y | ROOT 계정 번호 | Gateway가 붙임 |
| path | accountId | string | Y | 대상 계정 번호 | 36자 |
| body | expectedStateVersion | integer | Y | 상세에서 받은 계정 상태 버전 | 0 이상 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.accountId | string | N | 계정 번호 |
| 200 | data.status | string | N | `STOPPED` |
| 200 | data.stopReason | string | N | `ADMIN` |
| 200 | data.stateVersion | integer | N | 바뀐 계정 상태 버전 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 404 | ACC_ACCOUNT_NOT_FOUND | 없는 계정이거나 account 운영 담당자가 아닌 계정 | F-ACC-12 E1 |
| 409 | ACC_STATE_NOT_ALLOWED | 이미 중지된 계정 | F-ACC-13 E4 |
| 409 | ACC_STATE_VERSION_MISMATCH | 계정 상태 버전이 다르거나 확인 불가 | F-ACC-13 E7 |
| 409 | ACC_OPERATOR_ASSIGNMENT_REMAINS | 이 계정에 배정된 열린 수동 확인 건이 있음. `details.remainingCount`에 남은 건수. 목록은 [API-ACC-71](#api-acc-71)의 `assigneeAccountId` | F-ACC-13 E10 |

```http
POST /ops/account/operators/0193d4e7-1da0-7fa4-a501-f4c7b1632041/stops HTTP/1.1
X-User-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632040
X-User-Role: ROOT
X-Session-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632207
X-Session-Version: 1
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632963
Content-Type: application/json

{"expectedStateVersion":1}
```

```json
{
  "data": {
    "accountId": "0193d4e7-1da0-7fa4-a501-f4c7b1632041",
    "status": "STOPPED",
    "stopReason": "ADMIN",
    "stateVersion": 2
  }
}
```

<a id="api-acc-69" name="api-acc-69"></a>

### 2.59 API-ACC-69 account 운영 담당자 재개

- POST `/ops/account/operators/{accountId}/resumes` · F-ACC-13 관리자 계정 변경(A1 재개) · R-ACC-01 · D-ACC-50
- 판정은 [API-ACC-48](#api-acc-48)과 같고 Tenant F-TNT-14는 부르지 않는다. 상태 변경 이벤트는 보내지 않고 감사 기록만 남긴다. 재개해도 중지 전의 세션은 되살리지 않는다. 중지 전에 배정을 모두 넘겼으므로 재개한 계정에 남아 있는 옛 배정은 없고, 새로 배정받아야 건을 연다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-ID | string | Y | ROOT 계정 번호 | Gateway가 붙임 |
| path | accountId | string | Y | 대상 계정 번호 | 36자 |
| body | expectedStateVersion | integer | Y | 상세에서 받은 계정 상태 버전 | 0 이상 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.accountId | string | N | 계정 번호 |
| 200 | data.status | string | N | `ACTIVE` |
| 200 | data.stateVersion | integer | N | 바뀐 계정 상태 버전 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 404 | ACC_ACCOUNT_NOT_FOUND | 없는 계정이거나 account 운영 담당자가 아닌 계정 | F-ACC-12 E1 |
| 409 | ACC_STATE_NOT_ALLOWED | 이미 사용 상태 | F-ACC-13 E4 |
| 409 | ACC_STATE_VERSION_MISMATCH | 계정 상태 버전이 다르거나 확인 불가 | F-ACC-13 E7 |

```http
POST /ops/account/operators/0193d4e7-1da0-7fa4-a501-f4c7b1632041/resumes HTTP/1.1
X-User-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632040
X-User-Role: ROOT
X-Session-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632207
X-Session-Version: 1
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632964
Content-Type: application/json

{"expectedStateVersion":2}
```

```json
{
  "data": { "accountId": "0193d4e7-1da0-7fa4-a501-f4c7b1632041", "status": "ACTIVE", "stateVersion": 3 }
}
```

<a id="api-acc-70" name="api-acc-70"></a>

### 2.60 API-ACC-70 account 운영 담당자 임시 비밀번호 재발급

- POST `/ops/account/operators/{accountId}/reissues` · F-ACC-13 관리자 계정 변경(A2 교체·재발급, A3) · S6 교체·재발급 결과 확인 · R-ACC-08 · D-ACC-50
- ROOT가 account 운영 담당자의 임시 비밀번호를 다시 만든다. 청구 운영 담당자와 같이 재발급만 되고 담당자 교체는 받지 않아 `action`을 받지 않는다. 담당자가 바뀌면 [API-ACC-65](#api-acc-65)로 새 계정을 발급한다(F-ACC-13 E9). 재전송 기준은 API-ACC-32와 같고 결과 확인은 [API-ACC-53](#api-acc-53)이다.
- 재발급이 확정되면 그 계정의 기존 세션을 모두 끝내고 최초 비밀번호 변경을 다시 요구한다. 이벤트는 보내지 않고 감사 기록만 남긴다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-ID | string | Y | ROOT 계정 번호 | Gateway가 붙임 |
| path | accountId | string | Y | 대상 계정 번호 | 36자 |
| body | changeRequestId | string | Y | 변경 요청 번호 | 화면이 만든 UUIDv7. 36자 |
| body | reason | string | Y | 사유 | 5~200자 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.result | string | N | `DONE`, `PROCESSING`(F-ACC-13 A3) |
| 200 | data.accountId | string | N | 계정 번호 |
| 200 | data.loginId | string | N | 고정 로그인 ID |
| 200 | data.name | string | N | 담당자 이름 |
| 200 | data.temporaryPassword | string | Y | 임시 비밀번호. 새 요청을 확정했고 가장 최근 재발급일 때만 |
| 200 | data.temporaryExpiresAt | string | Y | 임시 비밀번호 만료 시각 |
| 200 | data.isPasswordWithheld | boolean | N | 비밀번호를 보여 주지 않았는지(F-ACC-13 E5) |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 404 | ACC_ACCOUNT_NOT_FOUND | 없는 계정이거나 account 운영 담당자가 아닌 계정 | F-ACC-12 E1 |
| 409 | ACC_STATE_NOT_ALLOWED | 사용 중지 계정의 재발급 | F-ACC-13 E4 |
| 409 | ACC_REQUEST_CONFLICT | 기존 변경 요청 번호의 대상·처음 입력 불일치 | F-ACC-13 E6, S6 E1 |
| 409 | ACC_REISSUE_IN_PROGRESS | 같은 대상의 다른 재발급이 처리 중 | F-ACC-13 E8 |

```http
POST /ops/account/operators/0193d4e7-1da0-7fa4-a501-f4c7b1632041/reissues HTTP/1.1
X-User-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632040
X-User-Role: ROOT
X-Session-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632207
X-Session-Version: 1
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632965
Content-Type: application/json

{"changeRequestId":"0193d4e7-1da0-7fa4-a501-f4c7b1632310","reason":"임시 비밀번호 만료로 재발급"}
```

```json
{
  "data": {
    "result": "DONE",
    "accountId": "0193d4e7-1da0-7fa4-a501-f4c7b1632041",
    "loginId": "account_op_0001",
    "name": "문운영",
    "temporaryPassword": "Tmp#3rT7yU5p",
    "temporaryExpiresAt": "2026-12-26T17:00:00+09:00",
    "isPasswordWithheld": false
  }
}
```

<a id="api-acc-71" name="api-acc-71"></a>

### 2.61 API-ACC-71 수동 확인 건 목록

- GET `/ops/account/manual-checks` · F-ACC-31 수동 확인 건 조회·배정 · R-ACC-01·09 · D-ACC-52
- 수동 확인 건은 자동 처리로 결론을 내지 못한 요청이다. 종류는 탈퇴 미확정(`WITHDRAWAL_UNRESOLVED`, F-ACC-26 E1), 탈퇴 확정 통지 충돌(`WITHDRAWAL_CONFLICT`, F-ACC-26 A1), 기사 중지 미확정(`DRIVER_STOP_UNRESOLVED`, F-ACC-25 E1)이다.
- ROOT는 전체 건을 보고 배정 여부와 담당자로 거른다. account 운영 담당자는 `X-User-ID`에 배정된 건만 받는다. 담당자가 보낸 `isAssigned`·`assigneeAccountId`는 쓰지 않는다. 연 시각이 오래된 순서로 준다.
- 목록에는 회원·기사의 개인정보를 담지 않는다. 새 건을 알리는 이벤트는 없고 담당자는 이 목록으로 확인한다(D-ACC-52).

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-ID | string | Y | 요청한 계정 번호 | Gateway가 붙임 |
| header | X-User-Role | string | Y | 역할 | `ROOT`, `ACCOUNT_OPERATOR` |
| query | kind | string | N | 건 종류 | `WITHDRAWAL_UNRESOLVED`, `WITHDRAWAL_CONFLICT`, `DRIVER_STOP_UNRESOLVED` |
| query | status | string | N | 건 상태 | `OPEN`, `CLOSED`. 없으면 `OPEN` |
| query | isAssigned | boolean | N | 배정 여부. `false`면 배정 대기 건 | ROOT만 |
| query | assigneeAccountId | string | N | 담당자 계정 번호 | ROOT만. 36자 |
| query | cursor | string | N | 다음 쪽 커서 | 앞 응답의 값 |
| query | size | integer | N | 쪽 크기 | 기본 20, 최대 100 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data[].manualCheckId | string | N | 수동 확인 건 번호 |
| 200 | data[].kind | string | N | 건 종류 |
| 200 | data[].status | string | N | `OPEN` 열림, `CLOSED` 닫힘 |
| 200 | data[].closeReason | string | Y | 닫힌 사유. `CONFIRMED` 원 요청 확정, `RESTORED` 원 요청 거절 원복, `REPLAYED` 같은 확정 통지 재전송 |
| 200 | data[].originRequestId | string | N | 원 요청 번호. 탈퇴 요청 번호 또는 중지 요청 번호 |
| 200 | data[].tenantId | string | Y | 지자체 번호. 기사 중지 미확정 건만 |
| 200 | data[].assigneeAccountId | string | Y | 담당자 계정 번호. 미배정이면 null |
| 200 | data[].assigneeLoginId | string | Y | 담당자의 고정 로그인 ID |
| 200 | data[].assignSeq | integer | N | 배정 변경 순서. 한 번도 배정하지 않았으면 0 |
| 200 | data[].lastResult | string | Y | 마지막 확인 결과. `UNKNOWN`, `HELD`, `CONFIRMED`, `RESTORED`, `REPLAYED` |
| 200 | data[].lastCheckedAt | string | Y | 마지막 확인 시각 |
| 200 | data[].recheckCount | integer | N | 담당자의 재확인 실행·재전송 시도 횟수. 미확정 건은 [API-ACC-75](#api-acc-75)의 집계 시점을 따른다 |
| 200 | data[].openedAt | string | N | 건을 연 시각 |
| 200 | data[].closedAt | string | Y | 건을 닫은 시각 |
| 200 | page.nextCursor | string | Y | 다음 쪽 커서 |
| 200 | page.size | integer | N | 쪽 크기 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | ACC_INVALID_REQUEST | 검색 조건 형식 오류 | 입력 검증 |

```http
GET /ops/account/manual-checks?status=OPEN&isAssigned=false HTTP/1.1
X-User-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632040
X-User-Role: ROOT
X-Session-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632207
X-Session-Version: 1
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632971
```

```json
{
  "data": [
    {
      "manualCheckId": "0193d4e7-1da0-7fa4-a501-f4c7b1632751",
      "kind": "WITHDRAWAL_UNRESOLVED",
      "status": "OPEN",
      "closeReason": null,
      "originRequestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632702",
      "tenantId": null,
      "assigneeAccountId": null,
      "assigneeLoginId": null,
      "assignSeq": 0,
      "lastResult": null,
      "lastCheckedAt": null,
      "recheckCount": 0,
      "openedAt": "2026-12-19T20:31:00+09:00",
      "closedAt": null
    }
  ],
  "page": { "nextCursor": null, "size": 20 }
}
```

<a id="api-acc-72" name="api-acc-72"></a>

### 2.62 API-ACC-72 수동 확인 건 상세

- GET `/ops/account/manual-checks/{manualCheckId}` · F-ACC-31 수동 확인 건 조회·배정 · R-ACC-01·09 · D-ACC-52
- ROOT는 모든 건, account 운영 담당자는 `X-User-ID`에 배정된 건만 연다. 다른 담당자의 건과 미배정 건은 담당자에게 없는 건으로 답한다(404).
- 처리에 필요한 최소 항목만 준다. 대상의 계정 번호와 원 요청의 상태·시각까지이고 이름·전화번호·연락처, 탈퇴 동의 내용, 중지 사유 글은 주지 않는다. 확정 통지 충돌 건은 경보나 등록 메모의 잠금 번호와 `originRequestId`가 일치하면 같은 상세의 `originRequestId`와 `subjectAccountId`로 [API-ACC-54](#api-acc-54)를 호출한다. 최초 확정 시각(`originConfirmedAt`)은 account가 원본에서 읽는다.
- 화면은 `assignSeq`를 받아 두었다가 배정 요청([API-ACC-74](#api-acc-74))에 그대로 보낸다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-ID | string | Y | 요청한 계정 번호 | Gateway가 붙임 |
| header | X-User-Role | string | Y | 역할 | `ROOT`, `ACCOUNT_OPERATOR` |
| path | manualCheckId | string | Y | 수동 확인 건 번호 | 36자 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.manualCheckId | string | N | 수동 확인 건 번호 |
| 200 | data.kind | string | N | 건 종류 |
| 200 | data.status | string | N | `OPEN`, `CLOSED` |
| 200 | data.closeReason | string | Y | 닫힌 사유 |
| 200 | data.originRequestId | string | N | 원 요청 번호. 탈퇴 요청 번호 또는 중지 요청 번호 |
| 200 | data.tenantId | string | Y | 지자체 번호. 기사 중지 미확정 건만 |
| 200 | data.subjectAccountId | string | N | 대상 계정 번호. 탈퇴 건은 회원 번호, 기사 중지 건은 기사 계정 번호 |
| 200 | data.originStatus | string | N | 원 요청 상태. `PENDING` 처리 중, `CONFIRMED` 확정, `RESTORED` 거절 원복 |
| 200 | data.originAcceptedAt | string | N | 원 요청 접수 시각 |
| 200 | data.originConfirmedAt | string | Y | 탈퇴 확정 원본의 최초 확정 시각. 확정된 탈퇴 요청만 |
| 200 | data.rentalLock | string | Y | 중앙 rental 잠금의 마지막 판정. `WAITING`, `APPROVED`, `REJECTED`, `UNKNOWN`. 탈퇴 건만 |
| 200 | data.billingLock | string | Y | billing 잠금의 마지막 판정. 값은 위와 같음. 탈퇴 건만 |
| 200 | data.autoCheckCount | integer | N | 자동 확인 횟수. 미확정 건은 10, 충돌 건은 0 |
| 200 | data.recheckCount | integer | N | 담당자의 재확인 실행·재전송 시도 횟수. 미확정 건은 [API-ACC-75](#api-acc-75)의 집계 시점을 따른다 |
| 200 | data.lastResult | string | Y | 마지막 확인 결과 |
| 200 | data.lastCheckedAt | string | Y | 마지막 확인 시각 |
| 200 | data.note | string | Y | 충돌 건을 등록한 ROOT가 적은 경보 참조·사유. 충돌 건만 |
| 200 | data.assigneeAccountId | string | Y | 담당자 계정 번호 |
| 200 | data.assigneeLoginId | string | Y | 담당자의 고정 로그인 ID |
| 200 | data.assignSeq | integer | N | 배정 변경 순서 |
| 200 | data.assignedAt | string | Y | 마지막 배정 변경 시각 |
| 200 | data.openedAt | string | N | 건을 연 시각 |
| 200 | data.closedAt | string | Y | 건을 닫은 시각 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 404 | ACC_MANUAL_CHECK_NOT_FOUND | 없는 건이거나 담당자 본인에게 배정되지 않은 건 | F-ACC-31 E1 |

```http
GET /ops/account/manual-checks/0193d4e7-1da0-7fa4-a501-f4c7b1632751 HTTP/1.1
X-User-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632041
X-User-Role: ACCOUNT_OPERATOR
X-Session-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632208
X-Session-Version: 1
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632972
```

```json
{
  "data": {
    "manualCheckId": "0193d4e7-1da0-7fa4-a501-f4c7b1632751",
    "kind": "WITHDRAWAL_UNRESOLVED",
    "status": "OPEN",
    "closeReason": null,
    "originRequestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632702",
    "tenantId": null,
    "subjectAccountId": "0193d4e7-1da0-7fa4-a501-f4c7b1632002",
    "originStatus": "PENDING",
    "originAcceptedAt": "2026-12-19T18:10:00+09:00",
    "originConfirmedAt": null,
    "rentalLock": "APPROVED",
    "billingLock": "UNKNOWN",
    "autoCheckCount": 10,
    "recheckCount": 0,
    "lastResult": null,
    "lastCheckedAt": null,
    "note": null,
    "assigneeAccountId": "0193d4e7-1da0-7fa4-a501-f4c7b1632041",
    "assigneeLoginId": "account_op_0001",
    "assignSeq": 1,
    "assignedAt": "2026-12-19T20:40:00+09:00",
    "openedAt": "2026-12-19T20:31:00+09:00",
    "closedAt": null
  }
}
```

<a id="api-acc-73" name="api-acc-73"></a>

### 2.63 API-ACC-73 확정 통지 충돌 건 등록

- POST `/ops/account/manual-checks` · F-ACC-31 수동 확인 건 조회·배정(A1 확정 통지 충돌 건 등록) · R-ACC-09 · D-ACC-47·54
- account는 [billing 충돌 경보](../billing/Billing_API명세서.md#ev-com-01)(`BIL_WITHDRAWAL_CONFLICT`, Billing F-BIL-20 회원 탈퇴 취소와 확정 E1)를 직접 받지 않는다. 경보를 받은 ROOT가 충돌 건을 등록하고 미배정으로 열린 건을 [API-ACC-74](#api-acc-74)로 배정한다.
- ROOT는 통지 번호(`businessId`)와 잠금 번호(`params.lockedWithdrawalRequestId`) 중 account에서 탈퇴가 확정된 번호를 `withdrawalRequestId`로 쓴다. 보통은 통지 번호를 쓰고, 통지 번호만 잘못됐으면 확정된 잠금 번호를 쓴다. `note`에는 경보 참조·등록 사유와 함께 경보 당시의 잠금 번호를 적는다. 잠금 번호가 null이면 ‘잠금 없음’으로 적는다.
- 탈퇴 미확정과 기사 중지 미확정 건은 F-ACC-26·F-ACC-25가 수동 대상으로 넘기는 트랜잭션에서 시스템이 만든다. 이 API로는 만들지 않는다.
- `Idempotency-Key`를 받지 않는다. 같은 탈퇴 요청의 열린 충돌 건은 하나뿐이라(유일 제약) 다시 보내면 그 건을 `ALREADY_OPEN`으로 답하고 `note`는 바꾸지 않는다. 앞선 건이 닫힌 뒤에 다시 등록하면 새 건이다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-ID | string | Y | ROOT 계정 번호 | Gateway가 붙임 |
| body | withdrawalRequestId | string | Y | 충돌이 난 탈퇴 요청 번호 | 36자. 확정된 탈퇴 요청 |
| body | note | string | Y | 경보 참조·등록 사유 | 5~200자. 개인정보를 넣지 않음 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.result | string | N | `CREATED` 새로 엶, `ALREADY_OPEN` 이미 열린 건이 있음 |
| 200 | data.manualCheckId | string | N | 수동 확인 건 번호 |
| 200 | data.kind | string | N | `WITHDRAWAL_CONFLICT` |
| 200 | data.status | string | N | `OPEN` |
| 200 | data.originRequestId | string | N | 탈퇴 요청 번호 |
| 200 | data.assigneeAccountId | string | Y | 담당자 계정 번호. 새 건은 null |
| 200 | data.assignSeq | integer | N | 배정 변경 순서. 새 건은 0 |
| 200 | data.openedAt | string | N | 건을 연 시각 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 404 | ACC_WITHDRAWAL_NOT_FOUND | 그 번호의 탈퇴 요청이 없음 | F-ACC-31 E5 |
| 409 | ACC_WITHDRAWAL_NOT_CONFIRMED | 확정되지 않은 탈퇴 요청. 처리 중 요청은 F-ACC-26의 자동 확인과 탈퇴 미확정 건으로 처리 | F-ACC-31 E5 |

**통지 번호가 확정된 두 사례** · 첫 번째는 통지 번호가 `…2711`이고 잠금 번호가 `…2712`다. 두 번째는 통지 번호가 `…2721`이고 진행 중인 잠금이 없다.

```json
{"withdrawalRequestId":"0193d4e7-1da0-7fa4-a501-f4c7b1632711","note":"billing 탈퇴 확정 충돌 경보 BIL-CASE-0193d4e8 잠금 번호 0193d4e7-1da0-7fa4-a501-f4c7b1632712"}
```

```json
{"withdrawalRequestId":"0193d4e7-1da0-7fa4-a501-f4c7b1632721","note":"billing 탈퇴 확정 충돌 경보 BIL-CASE-0193d4e9 잠금 없음"}
```

배정 담당자는 [API-ACC-72](#api-acc-72)의 `originRequestId`와 경보나 등록 메모의 잠금 번호를 대조한다. 두 사례 모두 [API-ACC-54](#api-acc-54)를 호출하지 않고 건을 열어 둔다(F-ACC-26 시민 탈퇴 결과 재확인 E2).

**통지 번호만 잘못된 사례** · 통지 번호는 `…2700`이고 account에서 확정된 번호는 경보의 잠금 번호인 `…2701`이다. ROOT가 `…2701`로 등록하면 배정 담당자는 `originRequestId`와 잠금 번호가 일치할 때만 [API-ACC-54 예시](#api-acc-54)대로 재전송한다(F-ACC-26 시민 탈퇴 결과 재확인 A1).

```http
POST /ops/account/manual-checks HTTP/1.1
X-User-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632040
X-User-Role: ROOT
X-Session-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632207
X-Session-Version: 1
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632973
Content-Type: application/json

{"withdrawalRequestId":"0193d4e7-1da0-7fa4-a501-f4c7b1632701","note":"billing 탈퇴 확정 충돌 경보 BIL-CASE-0193d4e7 잠금 번호 0193d4e7-1da0-7fa4-a501-f4c7b1632701"}
```

```json
{
  "data": {
    "result": "CREATED",
    "manualCheckId": "0193d4e7-1da0-7fa4-a501-f4c7b1632752",
    "kind": "WITHDRAWAL_CONFLICT",
    "status": "OPEN",
    "originRequestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632701",
    "assigneeAccountId": null,
    "assignSeq": 0,
    "openedAt": "2026-12-19T21:00:00+09:00"
  }
}
```

<a id="api-acc-74" name="api-acc-74"></a>

### 2.64 API-ACC-74 수동 확인 건 배정·재배정·해제

- PUT `/ops/account/manual-checks/{manualCheckId}/assignment` · F-ACC-31 수동 확인 건 조회·배정 · R-ACC-01·09 · D-ACC-50·52
- ROOT가 열린 건의 담당자를 정한다. `assigneeAccountId`에 계정 번호를 보내면 배정(미배정 건)이나 재배정(다른 담당자의 건), `null`을 보내면 해제다. 건 하나에 담당자는 한 명이다.
- `Idempotency-Key`를 받지 않고 `expectedAssignSeq`로 막는다. 건이 열려 있고 배정 변경 순서가 이 값과 같을 때만 조건부 갱신으로 바꾸고 순서를 1 올린다. pod 2개에 동시에 온 두 배정은 한쪽만 성공하고 다른 쪽은 409 `ACC_ASSIGN_SEQ_MISMATCH`다.
- 응답을 잃고 같은 요청을 다시 보내면(현재 순서가 `expectedAssignSeq` + 1이고 현재 담당자가 요청과 같음) 바꾸지 않고 현재 배정을 `UNCHANGED`로 답한다. 순서가 맞고 담당자가 이미 같을 때도 순서를 올리지 않고 `UNCHANGED`다.
- 중지된 담당자에게는 배정하지 못한다. 배정과 그 담당자의 중지([API-ACC-68](#api-acc-68))가 동시에 오면 계정 행 잠금으로 한쪽만 성공한다. 진행 중인 재확인 실행이 있어도 배정은 바꿀 수 있고, 그 실행의 결과는 원 요청에 그대로 반영된다.
- 수행자·사유·결과를 감사 기록([EV-ACC-06](#ev-acc-06))으로 남긴다. 담당자에게 알리는 이벤트는 없다(D-ACC-52).

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-ID | string | Y | ROOT 계정 번호 | Gateway가 붙임 |
| path | manualCheckId | string | Y | 수동 확인 건 번호 | 36자 |
| body | assigneeAccountId | string | Y | 맡길 account 운영 담당자의 계정 번호. 해제면 `null` | 키는 꼭 보냄. 값은 36자 또는 `null` |
| body | expectedAssignSeq | integer | Y | 상세에서 받은 배정 변경 순서 | 0 이상 |
| body | reason | string | Y | 사유 | 5~200자 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.result | string | N | `ASSIGNED` 배정·재배정, `UNASSIGNED` 해제, `UNCHANGED` 이미 반영된 같은 요청 |
| 200 | data.manualCheckId | string | N | 수동 확인 건 번호 |
| 200 | data.assigneeAccountId | string | Y | 현재 담당자 계정 번호 |
| 200 | data.assigneeLoginId | string | Y | 현재 담당자의 고정 로그인 ID |
| 200 | data.assignSeq | integer | N | 현재 배정 변경 순서 |
| 200 | data.assignedAt | string | Y | 마지막 배정 변경 시각 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 404 | ACC_MANUAL_CHECK_NOT_FOUND | 없는 건 | F-ACC-31 E1 |
| 404 | ACC_ACCOUNT_NOT_FOUND | 지정한 계정이 없거나 account 운영 담당자가 아님 | F-ACC-31 E4 |
| 409 | ACC_MANUAL_CHECK_CLOSED | 이미 닫힌 건 | F-ACC-31 E2 |
| 409 | ACC_ASSIGN_SEQ_MISMATCH | 배정 변경 순서가 다름. 다른 배정이 먼저 반영됨 | F-ACC-31 E3 |
| 409 | ACC_OPERATOR_NOT_ACTIVE | 지정한 담당자가 사용 중지 상태 | F-ACC-31 E4 |

```http
PUT /ops/account/manual-checks/0193d4e7-1da0-7fa4-a501-f4c7b1632751/assignment HTTP/1.1
X-User-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632040
X-User-Role: ROOT
X-Session-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632207
X-Session-Version: 1
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632974
Content-Type: application/json

{"assigneeAccountId":"0193d4e7-1da0-7fa4-a501-f4c7b1632041","expectedAssignSeq":0,"reason":"탈퇴 미확정 건 최초 배정"}
```

```json
{
  "data": {
    "result": "ASSIGNED",
    "manualCheckId": "0193d4e7-1da0-7fa4-a501-f4c7b1632751",
    "assigneeAccountId": "0193d4e7-1da0-7fa4-a501-f4c7b1632041",
    "assigneeLoginId": "account_op_0001",
    "assignSeq": 1,
    "assignedAt": "2026-12-19T20:40:00+09:00"
  }
}
```

<a id="api-acc-75" name="api-acc-75"></a>

### 2.65 API-ACC-75 수동 확인 건 재확인 실행

- POST `/ops/account/manual-checks/{manualCheckId}/rechecks` · F-ACC-26 시민 탈퇴 결과 재확인(A2 담당자의 재확인 실행) · F-ACC-25 배송기사 계정 중지 결과 재확인(A1 담당자의 재확인 실행) · R-ACC-09 · D-ACC-53
- 배정받은 account 운영 담당자가 미확정 건의 확인을 한 번 더 돌린다. 담당자는 결과를 정하지 않는다. account가 처음 요청 번호와 처음 입력으로 자동 확인과 같은 상대 API를 다시 부를 뿐이다. 탈퇴 미확정 건은 S3 순서로 중앙 rental 잠금([API-RNT-51](../rental/Rent_API명세서.md#api-rnt-51))과 billing 잠금([API-BIL-23](../billing/Billing_API명세서.md#api-bil-23))을, 기사 중지 미확정 건은 지역 field-ops의 기사 잠금([API-FOP-35](../field-ops/FieldOps_API명세서.md#api-fop-35))을 부른다. 보내는 값과 응답 해석은 [3.14](#315-호출하는-상대-api)과 같다. 수동으로 강제 확정·강제 거절하는 API는 없다.
- 응답은 동기로 준다. 상대 호출은 탈퇴가 두 번, 기사 중지가 한 번이고 각 3초라 최대 6초이며 Gateway의 기본 응답 대기 10초 안이다(D-ACC-53).
- 결과가 확정이나 최종 거절이면 자동 흐름과 똑같이 반영한다(탈퇴는 F-ACC-26 3단계와 [EV-ACC-04](#ev-acc-04) 또는 [EV-ACC-03](#ev-acc-03), 기사 중지는 S5 2·3단계와 [EV-ACC-05](#ev-acc-05), 뒤늦은 거절이면 [EV-ACC-09](#ev-acc-09) 한 번). 건은 같은 트랜잭션에서 닫는다. 상대가 응답하지 않거나 결과가 여전히 미확정이면 200의 `result = UNKNOWN`으로 답하고 원 요청은 처리 중, 건은 열린 채로 둔다. 횟수 제한은 없고 자동 확인 횟수는 올리지 않는다.
- 한 건의 실행은 한 번에 하나다. 원 요청의 선점(탈퇴는 `withdrawal_attempt`의 선점 유일 제약, 기사 중지는 `driver_stop_request`의 조건부 갱신)으로 pod 2개에서도 하나만 상대를 부르고 다른 요청은 409 `ACC_MANUAL_CHECK_IN_PROGRESS`다.
- `recheckCount`는 선점을 커밋한 실행마다 결과와 감사 기록을 저장할 때 1회 올린다(D-ACC-94). 탈퇴의 중앙 rental·billing 확인은 합쳐 1회다. 외부 호출 전 중단이나 감사 저장 실패로 결과가 남지 않으면 다음 실행이 만료된 선점을 회수해 커밋할 때 이전 시도만 1회 올리고 마지막 결과와 시각은 유지한다. 첫 시도에서 감사 저장이 실패하면 기한이 지나도 0회, 회수 직후 1회, 새 결과와 감사 기록을 저장하면 2회다. 선점 커밋 실패·중복 거절·확정 응답 재조회는 세지 않는다.
- `Idempotency-Key`는 확정된 결과(`CONFIRMED`, `RESTORED`)만 고정한다(공통 규격 3장). 같은 키와 내용으로 확정 응답을 재조회하면 처음 응답만 돌려준다. 이때 상대 API를 다시 부르거나 EV-ACC-03·04를 재전송하지 않는다. `UNKNOWN`은 저장하지 않아 같은 키로도 다시 실행한다.
- 확정 통지 충돌 건에는 쓰지 못한다. 그 건은 [API-ACC-54](#api-acc-54)로 처리한다. 수행자·사유·결과를 감사 기록([EV-ACC-06](#ev-acc-06))으로 남긴다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-ID | string | Y | 운영 담당자 계정 번호 | Gateway가 붙임. 그 건의 현재 담당자여야 함 |
| header | Idempotency-Key | string | Y | 실행 요청의 멱등 키 | 80자 이하 |
| path | manualCheckId | string | Y | 수동 확인 건 번호 | 36자 |
| body | reason | string | Y | 실행 사유 | 5~200자 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.result | string | N | `CONFIRMED` 원 요청 확정, `RESTORED` 최종 거절로 원복, `UNKNOWN` 여전히 미확정 |
| 200 | data.manualCheckId | string | N | 수동 확인 건 번호 |
| 200 | data.manualCheckStatus | string | N | `CLOSED`(확정·거절), `OPEN`(미확정) |
| 200 | data.kind | string | N | 건 종류 |
| 200 | data.originRequestId | string | N | 원 요청 번호 |
| 200 | data.originStatus | string | N | 원 요청 상태. `PENDING`, `CONFIRMED`, `RESTORED` |
| 200 | data.rejectCode | string | Y | 거절 사유 코드. `RESTORED`일 때만. 탈퇴는 [API-ACC-15](#api-acc-15)의 `rejectCategory`, 기사 중지는 [API-ACC-36](#api-acc-36)의 `rejectReason`과 같은 값 |
| 200 | data.recheckCount | integer | N | 이 건의 재확인 실행 횟수 |
| 200 | data.checkedAt | string | N | 이번 확인을 마친 시각 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 404 | ACC_MANUAL_CHECK_NOT_FOUND | 없는 건이거나 요청한 담당자에게 배정되지 않은 건 | F-ACC-25 E3, F-ACC-26 E3 |
| 409 | ACC_MANUAL_CHECK_CLOSED | 이미 닫힌 건. 원 요청이 다른 경로로 먼저 끝난 경우 포함 | F-ACC-25 E3, F-ACC-26 E3 |
| 409 | ACC_MANUAL_CHECK_KIND_NOT_ALLOWED | 확정 통지 충돌 건. API-ACC-54로 처리 | F-ACC-26 E3 |
| 409 | ACC_MANUAL_CHECK_IN_PROGRESS | 같은 건의 다른 재확인이 실행 중 | F-ACC-25 E3, F-ACC-26 E3 |
| 409 | ACC_REQUEST_CONFLICT | 같은 `Idempotency-Key`에 다른 건이나 다른 본문 | 공통 예외 |

```http
POST /ops/account/manual-checks/0193d4e7-1da0-7fa4-a501-f4c7b1632751/rechecks HTTP/1.1
X-User-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632041
X-User-Role: ACCOUNT_OPERATOR
X-Session-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632208
X-Session-Version: 1
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632975
Idempotency-Key: 0193d4e7-1da0-7fa4-a501-f4c7b1632761
Content-Type: application/json

{"reason":"billing 장애 복구 뒤 탈퇴 잠금 재확인"}
```

```json
{
  "data": {
    "result": "CONFIRMED",
    "manualCheckId": "0193d4e7-1da0-7fa4-a501-f4c7b1632751",
    "manualCheckStatus": "CLOSED",
    "kind": "WITHDRAWAL_UNRESOLVED",
    "originRequestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632702",
    "originStatus": "CONFIRMED",
    "rejectCode": null,
    "recheckCount": 1,
    "checkedAt": "2026-12-19T21:10:03+09:00"
  }
}
```

<a id="api-acc-76"></a>
### 2.66 API-ACC-76 탈퇴 결과 확인 증표 사전 발급

- POST `/me/account/withdrawal-receipts` · F-ACC-09 시민 회원 탈퇴. 일반 세션의 시민 본인만 호출한다. 공통 인증 헤더 외에 본문은 없다. Gateway RT-GWY-68에서 검증한다.
- Account가 발급 시각과 본인 귀속을 검증할 수 있는 불투명한 증표를 발급한다. 새 증표 발급만으로 탈퇴가 접수되지 않는다. 앱은 탈퇴 제출 전에 이를 보관하고 제출 결과가 불명확하면 기존 증표로 API-ACC-15부터 조회한다.
- 기존 접수가 있으면 발급 기한을 다시 적용하지 않고 접수부터 24시간 미만에만 결과를 제공한다. 미접수는 검증한 발급부터 24시간 미만에만 같은 증표로 신청할 수 있다. 경계부터 EXPIRED다. 원본 조회 실패는 미접수로 처리하지 않는다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-User-ID | string | Y | 증표를 신청한 시민 | Gateway가 검증한 본인 계정 |
| header | X-User-Role | string | Y | 역할 | CITIZEN |
| header | X-Session-ID | string | Y | 현재 세션 | 일반 세션만 허용 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.receipt | string | N | API-ACC-15·26에 그대로 제출할 증표. URL과 로그에 남기지 않는다 |
| 200 | data.expiresAt | string | N | 미접수 신청 기한. ISO 8601 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 409 | ACC_ACCOUNT_NOT_ACTIVE | 계정이 정상이 아니거나 현재 일반 세션을 확인할 수 없음 | 사전 조건 |
| 503 | ACC_TEMPORARY_UNAVAILABLE | 증표 발급 실패 | F-ACC-09 E4 · 제출 전 재시도 |

```http
POST /me/account/withdrawal-receipts
X-User-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632603
X-User-Role: CITIZEN
X-Session-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632209
```

```json
{"data":{"receipt":"wr_3Zk9q1mT7vXc2LpR8sYd4HfN6bGa0JeUwQi5oKtB","expiresAt":"2026-12-20T17:58:00+09:00"}}
```


### 2.67 전화번호와 기존 인증 수단

Gateway 경로는 확정했다. 공개 경로와 본인 경로는 1.2의 구분을 따른다. 공개로 시작하는 CHANGE도 대상 계정에 필요한 본인 재인증을 생략하지 않는다. API-ACC-80은 증표를 흐름에 묶고 최종 업무에서 한 번만 소비한다. 모든 값은 JSON 본문으로 전송한다. 인증 시작·확인과 종결 요청에 같은 흐름을 사용한다. 공개 API는 로그인 토큰을 신뢰하지 않는다. 본인 경로는 Gateway가 확인한 정상 시민 세션만 허용한다. 성공 응답은 HTTP 200의 data다. 계정 변경·복구·코드 교체·소유 확인은 Idempotency-Key가 필수다. 재요청 시 성공 여부만 반환하고 코드 원문은 다시 주지 않는다.

<a id="api-acc-80" name="api-acc-80"></a>

#### API-ACC-80 인증 시작

- POST `/account/phone-verifications` · 공개 · F-ACC-32·33
- 요청 본문은 phone, purpose(CHANGE·RECOVERY), flowId, 목적별 bindingProof 항목을 사용한다.
- 성공 시 verificationId, receiver, message, expiresAt, resendAvailableAt 항목을 반환한다.
- `CHANGE`는 로그인 본인의 변경용 재인증 증표([API-ACC-86](#api-acc-86))와 발급 당시 일반 세션을 확인한다. 소셜로 재인증했다면 [API-ACC-87](#api-acc-87)의 `flowId`를 그대로 쓴다. 번호가 떼인 계정은 세션 없이 [API-ACC-06](#api-acc-06)·[08](#api-acc-08)의 `rephoneProof`를 쓴다. 같은 증표를 다른 절차에 사용할 수 없다.
- `RECOVERY`는 앱이 복구 절차마다 새로 만든 UUID를 `flowId`와 `bindingProof`에 똑같이 보낸다. 이 값은 문자 확인 절차만 구분한다. 대상 계정과 기존 소셜 증표 또는 복구 코드는 [API-ACC-83](#api-acc-83)에서 확인한다.
- [설치 검증](#acc-installation-proof)을 켜면 `RECOVERY`에서만 새 번호로 절차를 시작하는 설치의 공개키를 등록한다.
- 같은 목적과 절차로 다시 발급하면 이전 요청을 무효화한다. 발급과 문자 확인에서는 증표를 소비하지 않는다. 가입·재설정·첫 로그인·아이디 찾기는 각각 02·13·16·89에서 시작한다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| body | phone | string | Y | 소지 확인할 국내 번호 | 공통 형식·목적 및 귀속 확인 |
| body | purpose | string | Y | 허용한 업무 목적 | CHANGE·RECOVERY |
| body | flowId | string | Y | 절차 식별값 | 클라이언트 UUID |
| body | bindingProof | string | Y | 대상 흐름의 사전 증표 또는 참조 | `CHANGE`는 변경용 `reauthProof` 또는 `rephoneProof`, `RECOVERY`는 `flowId`와 같은 UUID |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.verificationId | string | N | 목적별 문자 확인 요청 |
| 200 | data.receiver | string | N | 문자 수신 번호 |
| 200 | data.message | string | N | 변경 없이 전송할 본문 |
| 200 | data.expiresAt | string | N | 사용 종료 시각 |
| 200 | data.resendAvailableAt | string | N | 다음 요청 가능 시각 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | ACC_INVALID_REQUEST | 형식·목적 오류 | 입력 수정 |
| 400 | ACC_CODE_NOT_VERIFIED | 근거 불일치·만료 | F-ACC-32·33 재확인 |
| 429 | ACC_CODE_RESEND_LIMITED | 횟수 제한 | R-ACC-12 |

```http
POST /account/phone-verifications HTTP/1.1
Content-Type: application/json

{"phone":"01000000000","purpose":"CHANGE","flowId":"0193d4e7-1da0-7fa4-a501-f4c7b1632322","bindingProof":"change-reauth-example"}
```

```json
{"data":{"verificationId":"0193d4e7-1da0-7fa4-a501-f4c7b1632321","receiver":"1666-3538","message":"MODUTA-sample-only","expiresAt":"2026-12-19T10:05:00+09:00","resendAvailableAt":"2026-12-19T10:01:00+09:00"}}
```

<a id="api-acc-81" name="api-acc-81"></a>

#### API-ACC-81 문자 확인

- POST `/account/phone-verifications/checks` · 공개 · F-ACC-06·30·32·33·36
- 요청 본문은 verificationId, flowId 항목을 사용한다.
- 성공 시 result(PENDING·VERIFIED·CODE_UNUSABLE), expiresAt 항목을 반환한다.
- 앱 복귀 시 확인한다. 보류 중에는 같은 요청으로 제한적으로 다시 확인한다. 성공 상태만 기록하며 최종 소비와 자격 검사는 해당 업무에서 한다.
- 요청 번호와 절차 식별값만으로는 같은 설치인지 확인할 수 없다. [설치 검증](#acc-installation-proof)을 켜면 재설정·아이디 찾기·복구의 상태를 알려 주기 전에도 매번 서명을 확인한다.
- `CHANGE`·`RECOVERY`는 [API-ACC-80](#api-acc-80)에서 제출한 `flowId`를 매번 대조한다. 누락하거나 UUID 형식이 아니면 400 `ACC_INVALID_REQUEST`로 답한다. `RESET`·`FIND_ID`·`FIRST_LOGIN`은 `verificationId` 자체가 절차 식별값이며 `flowId`를 생략할 수 있다.
- 다른 UUID를 제출하면 400 `ACC_CODE_NOT_VERIFIED`로 답한다. 문자 확인 전의 불일치만 세고 5회째 무효화한다. 올바른 절차로 확인할 때 교체·소비·무효화한 요청은 `CODE_UNUSABLE`, 없는 요청과 만료는 `ACC_CODE_NOT_VERIFIED`로 답한다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| body | verificationId | string | Y | 목적별 문자 확인 요청 | 동일 요청 UUID |
| body | flowId | string | 조건부 | 절차 식별값 | API-ACC-80에서 시작했다면 필수. 그 외는 인증 요청 자체에 결합 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.result | string | N | PENDING·VERIFIED·CODE_UNUSABLE. Octomo 제한·장애 시 PENDING으로 유지하고 남은 기한 안에서 간격을 두고 재확인(F-ACC-06 E4, F-ACC-36 E3, R-ACC-04) |
| 200 | data.expiresAt | string | N | 사용 종료 시각 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | ACC_INVALID_REQUEST | 형식·목적 오류 | 입력 수정 |
| 400 | ACC_CODE_NOT_VERIFIED | 근거 불일치·만료 | F-ACC-06·30·32·33·36 재확인 |

```http
POST /account/phone-verifications/checks HTTP/1.1
Content-Type: application/json

{"verificationId":"0193d4e7-1da0-7fa4-a501-f4c7b1632321","flowId":"0193d4e7-1da0-7fa4-a501-f4c7b1632322"}
```

```json
{"data":{"result":"PENDING","expiresAt":"2026-12-19T10:05:00+09:00"}}
```

F-ACC-36 시민 아이디 찾기에서는 [API-ACC-89](#api-acc-89)의 번호만 보낸다. 아래는 가상 요청과 응답이다. `PENDING`이면 기한 안에 다시 확인하고, `VERIFIED`일 때만 [API-ACC-90](#api-acc-90)으로 진행한다. `CODE_UNUSABLE`이면 새 인증이 필요하다.

```http
POST /account/phone-verifications/checks HTTP/1.1
Content-Type: application/json

{"verificationId":"0193d4e7-1da0-7fa4-a501-f4c7b1632331"}
```

```json
{"data":{"result":"VERIFIED","expiresAt":"2026-12-21T10:05:00+09:00"}}
```

<a id="api-acc-82" name="api-acc-82"></a>

#### API-ACC-82 번호 변경

- POST `/me/account/phone-changes` · 시민 본인 · F-ACC-32
- 요청 본문은 newPhone, verificationId, reauthProof 항목을 사용한다.
- 성공 시 result(CHANGED·UNCHANGED), isMigrationLinked(안) 항목을 반환한다. 동일 번호면 증표와 문자 확인만 소비하고 세션을 유지한다.
- `CHANGED`가 확정되면 기존 세션이 끝나므로 [RT-GWY-68](../gateway/Gateway_API명세서.md#rt-gwy-68)은 이전 토큰을 거절한다. 응답을 잃었으면 같은 회원으로 다시 로그인한 뒤 새 일반 세션에서 최초 요청의 `Idempotency-Key`와 본문(`newPhone`, `verificationId`, `reauthProof`)을 그대로 보낸다. 이미 확정한 요청이면 처음의 `result`와 `isMigrationLinked`를 반환한다. 증표와 문자 확인을 다시 소비하거나 새 세션을 종료하지 않는다. 원래 요청을 재전송할 수 없으면 [API-ACC-21 내 정보 조회](#api-acc-21)에서 전화번호를 확인한다.
- 일반 세션과 최근 로그인 10분 이내. 기존 비밀번호 또는 소셜을 다시 확인한다. 다른 정상 계정이 가진 번호나 아래 대조를 통과하지 못한 첫 로그인 전 계정의 번호는 등록할 수 없다. 보관 기간 미수신 등으로 첫 로그인 전 계정에 옮기거나 종료할 수 없는 열린 건이 남아도 전체를 거절하고 기존 번호·세션·이관 건을 보존한다(F-ACC-32 A2, D-ACC-93). 번호 변경 때 아직 회원 번호가 없는 가입 대기 건은 새 번호로 다시 대조한다. 이때 처음 연결되는 대기 건은 지자체별로 묶어 이전 회원 번호 없이 따로 통지하고 첫 로그인 전 계정에서 옮긴 건으로 세지 않는다. 이전에 번호가 분리돼 세션이 없으면 [API-ACC-91](#api-acc-91)을 쓴다.
- 현재 계정의 이름·생년월일과 새 번호로 두 대조값을 다시 계산한다. 생년월일이 없는 기존 계정은 보완 전까지 중단한다. 새 번호가 첫 로그인 전 계정에 있으면 두 계정과 관련 건을 한 거래에서 잠그고, 넘겨받기 확정 시각에 [API-ACC-19](#api-acc-19)와 같은 기준으로 만료 건을 제외한다. [API-ACC-61](#api-acc-61)의 기준으로 유효한 이관 건마다 대조한다. 한 건이라도 불일치하면 번호 변경 전체를 거절하고 어떤 건도 옮기거나 새로 보류하지 않는다(F-ACC-32 A2, D-ACC-72·82).
- 모두 일치하면 첫 로그인 전 계정에서 번호를 비우고 본인 계정에 새 번호와 두 대조값을 저장한다(F-ACC-32 A3). 만료된 건은 먼저 닫는다. 남은 건의 원천 소유 회원을 먼저 옮긴 뒤 등록된 원요청과 참조 요청을 함께 옮기고 첫 로그인 전 계정을 닫는다. 실패 시 전부 되돌린다. 실제로 옮긴 건에만 같은 확정 시각을 기록하고 해당 지자체마다 [EV-ACC-12](#ev-acc-12)(안)를 `previousUserId`와 함께 남기고, 본인에게 보안 알림 EV-ACC-11 `MIGRATION_LINKED`와 감사 기록(EV-ACC-06)을 남긴다. 닫는 계정에 진행 중이던 첫 로그인 동의가 있으면 EV-ACC-01로 정리한다. 번호 변경 결과는 `result = CHANGED`다. 실제로 옮긴 건이 있을 때만 `isMigrationLinked = true`로 답한다. 모두 만료된 경우에는 false로 답하고 이관 연결 알림과 완료 통지는 생략한다. 그 계정이 그 사이 정상으로 바뀌었으면 409 `ACC_PHONE_UNAVAILABLE`이다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | Idempotency-Key | string | Y | 재전송 대조 | 최초 입력과 일치 |
| body | newPhone | string | Y | 새 휴대전화 | 공통 형식·목적 및 귀속 확인 |
| body | verificationId | string | Y | 목적별 문자 확인 요청 | 동일 요청 UUID |
| body | reauthProof | string | Y | 본인 재인증 증표 | 공통 형식·목적 및 귀속 확인 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.result | string | N | 업무 처리 결과 |
| 200 | data.isMigrationLinked | boolean | N | 이번 변경으로 첫 로그인 전 계정의 이관 건을 본인 계정에 연결했는지(안). 연결했으면 true, 그 밖에는 false(F-ACC-32 A3) |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | ACC_INVALID_REQUEST | 형식·목적 오류 | 입력 수정 |
| 400 | ACC_CODE_NOT_VERIFIED | 근거 불일치·만료 | F-ACC-32 재확인 |
| 403 | ACC_RECENT_LOGIN_REQUIRED | 최초 로그인 후 10분 초과 | F-ACC-32 다시 로그인 |
| 409 | ACC_ACCOUNT_NOT_ACTIVE | 탈퇴 처리 중 또는 일반 세션이 아님 | F-ACC-32 사전 조건 |
| 409 | ACC_PHONE_UNAVAILABLE | 다른 정상 계정, 본인 생년월일 미등록, 유효한 이관 건 중 하나라도 불일치, 기간 미수신 등 이전·종료가 불가능한 열린 건, 가입·탈퇴 처리 중 계정의 번호 또는 동시 변경 | F-ACC-32 A2·예외 |

```http
POST /me/account/phone-changes HTTP/1.1
Content-Type: application/json
Idempotency-Key: 0193d4e7-1da0-7fa4-a501-f4c7b1632322
Authorization: Bearer <access-token>

{"newPhone":"01000000001","verificationId":"0193d4e7-1da0-7fa4-a501-f4c7b1632321","reauthProof":"reauth-example"}
```

```json
{"data":{"result":"CHANGED","isMigrationLinked":false}}
```

<a id="api-acc-83" name="api-acc-83"></a>

#### API-ACC-83 계정 복구

- 기존 복구 코드는 해당 발급 키 버전의 검증값과 대조한다. 키를 확인할 수 없으면 1.3을 따르고 기존 코드를 소모하지 않는다.

- POST `/account/recoveries` · 공개 · F-ACC-33
- 요청 본문은 previousPhone, newPhone, verificationId, 기존 socialProof 또는 recoveryCode, 선택 currentPassword·newPassword 항목을 사용한다.
- 성공 시 result(RECOVERED), recoveryCode(최초 응답만), isMigrationLinked(안) 항목을 반환한다.
- [설치 검증](#acc-installation-proof)을 켜면 새 번호로 인증을 시작한 설치의 새 서명을 확인한다. 완료 결과 재조회도 최초 문자 인증 기한 안에서만 허용한다.
- 새 번호가 첫 로그인 전 계정에 있으면 [API-ACC-82](#api-acc-82)와 같이 넘겨받기 확정 시각에 만료된 건을 제외한다. 기존 계정의 생년월일이 없거나 유효한 이관 건 하나라도 본인 프로필과 다르면 복구 전체를 거절한다. 성공하면 새 번호와 본인 이름·생년월일로 두 대조값을 갱신한다. 실제로 옮긴 건이 있을 때만 `isMigrationLinked = true`로 답하고 해당 건의 EV-ACC-12(안)와 EV-ACC-11 `MIGRATION_LINKED`를 남긴다(F-ACC-32 시민 전화번호 변경 A3, D-ACC-72·80).
- 모두 만료돼도 복구 요건을 충족하면 `result = RECOVERED`, `isMigrationLinked = false`로 답한다. EV-ACC-12와 EV-ACC-11의 `MIGRATION_LINKED`만 생략한다. 계정 복구 자체의 보안 알림·감사 기록과 기존 세션 무효화는 유지한다.
- 기존 번호는 대상 검색에만 쓴다. 새 번호는 기존 번호와 달라야 한다. 기존 비밀번호를 보내면 함께 대조하고, 잃어버린 일반 회원은 새 비밀번호가 필수다. 새 비밀번호는 복구와 함께 저장한다.
- [API-ACC-80](#api-acc-80)에서 시작하고 [API-ACC-81](#api-acc-81)에서 절차를 확인한 새 번호의 미사용 `RECOVERY` 요청만 쓴다. 소셜 증표를 쓰면 [API-ACC-87](#api-acc-87)과 문자 확인의 `flowId`도 같아야 한다. 복구 코드를 쓰면 `verificationId`로 문자 확인을 마친 절차를 찾는다.
- 복구와 함께 이전 복구 코드를 교체하고 기존 세션·갱신 토큰과 본인에게 발급된 미사용 확인값을 무효화한다. 세션 종료 사유(EV-ACC-02), 감사 행위(EV-ACC-06), 보안 알림(EV-ACC-11)은 `ACCOUNT_RECOVERED`다. 같은 키와 본문으로 다시 요청하면 처음 결과와 이관 연결 여부만 알려 주고 새 복구 코드 원문은 다시 주지 않는다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | Idempotency-Key | string | Y | 재전송 대조 | 최초 입력과 일치 |
| body | previousPhone | string | Y | 기존 등록 번호 | 공통 형식·목적 및 귀속 확인 |
| body | newPhone | string | Y | 새 휴대전화 | 공통 형식·목적 및 귀속 확인 |
| body | verificationId | string | Y | 목적별 문자 확인 요청 | 동일 요청 UUID |
| body | socialProof | string | N | 이미 연결된 소셜 재인증 증표 | 다른 기존 수단과 택일 |
| body | newPassword | string | N | 새 비밀번호 | 일반 회원 비밀번호 분실 시 필수 |
| body | recoveryCode | string | N | 일회용 복구 코드 | 소셜 증표와 택일 |
| body | currentPassword | string | N | 기존 비밀번호 | 보유 시 제출 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.result | string | N | 업무 처리 결과 |
| 200 | data.recoveryCode | string | Y | 일회용 복구 코드 |
| 200 | data.isMigrationLinked | boolean | N | 이번 복구로 만료되지 않은 이관 건을 하나라도 연결했는지(안). 모두 만료됐으면 false |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | ACC_INVALID_REQUEST | 형식·목적 오류 | 입력 수정 |
| 400 | ACC_CODE_NOT_VERIFIED | 근거 불일치·만료 | F-ACC-33 재확인 |
| 409 | ACC_PHONE_UNAVAILABLE | API-ACC-82와 같은 점유 거절 조건. 복구 코드·자격·이관 건을 변경하지 않음 | F-ACC-33 시민 계정 복구 |
| 409 | ACC_KEY_CONFLICT | 같은 멱등 키에 다른 본문 | 최초 입력 확인 |
| 503 | ACC_TEMPORARY_UNAVAILABLE | 발급 키 확인 등 개인정보 처리 장애 | 복구 후 같은 요청 재시도 |
| 503 | ACC_SESSION_SYNC_FAILED | 기존 세션 종료 준비 실패 | 같은 요청 재시도 |

```http
POST /account/recoveries HTTP/1.1
Content-Type: application/json
Idempotency-Key: 0193d4e7-1da0-7fa4-a501-f4c7b1632322

{"previousPhone":"01000000000","newPhone":"01000000001","verificationId":"0193d4e7-1da0-7fa4-a501-f4c7b1632321","socialProof":"existing-social-example","newPassword":"New!Ride12345"}
```

```json
{"data":{"result":"RECOVERED","recoveryCode":"shown-once-example","isMigrationLinked":false}}
```

<a id="api-acc-84" name="api-acc-84"></a>

#### API-ACC-84 복구 코드 교체

- 1.3의 복구 코드 검증값과 버전을 저장하는 거래에서 이전 쌍을 함께 폐기한다. 키 교체 자체는 이 API의 자동 호출 사유가 아니다.

- POST `/me/account/recovery-codes` · 시민 본인 · F-ACC-34
- 요청 본문은 reauthProof 항목을 사용한다.
- 성공 시 result(REISSUED), recoveryCode(최초 응답만) 항목을 반환한다.
- 현재 일반 세션의 최초 로그인 후 10분 이내(갱신 제외)에 REISSUE 본인 증표를 소비하고 이전 검증값·버전과 남은 재발급 증표를 폐기한다. 같은 키·입력은 REISSUED만 반환하고 recoveryCode는 null이다. 새 코드는 다시 인증하고 새 키로 받는다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | Idempotency-Key | string | Y | 재전송 대조 | 최초 입력과 일치 |
| body | reauthProof | string | Y | 본인 재인증 증표 | 공통 형식·목적 및 귀속 확인 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.result | string | N | 업무 처리 결과 |
| 200 | data.recoveryCode | string | Y | 일회용 복구 코드 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | ACC_INVALID_REQUEST | 형식·목적 오류 | 입력 수정 |
| 400 | ACC_CODE_NOT_VERIFIED | 근거 불일치·만료 | F-ACC-34 재확인 |
| 409 | ACC_KEY_CONFLICT | 같은 키에 다른 증표 | 공통 규격 3장 |
| 403 | ACC_RECENT_LOGIN_REQUIRED | 로그인 후 10분 초과 | 다시 로그인 |
| 409 | ACC_ACCOUNT_NOT_ACTIVE | 계정·세션 변경 | 다시 로그인 |

```http
POST /me/account/recovery-codes HTTP/1.1
Content-Type: application/json
Idempotency-Key: 0193d4e7-1da0-7fa4-a501-f4c7b1632322
Authorization: Bearer <access-token>

{"reauthProof":"reauth-example"}
```

```json
{"data":{"result":"REISSUED","recoveryCode":"shown-once-example"}}
```

<a id="api-acc-86" name="api-acc-86"></a>

#### API-ACC-86 기존 수단 재인증

- POST `/me/account/security-reauths` · 시민 본인 · F-ACC-32·34
- 요청 본문은 purpose, currentPassword 또는 socialProof 항목을 사용한다.
- 1.2에 따라 Gateway가 API-ACC-20·26·86·95를 회원별로 합산한다. 한도 초과(429) 또는 카운터 장애(503) 시 Account에 전달되지 않는다.
- 성공 시 reauthProof, expiresAt 항목을 반환한다.
- 최근 로그인 10분 이내인 일반 세션에서 한 수단만 받는다. 소셜 증표는 같은 회원·목적·자격 버전·연결인지 확인하고 한 번 소비한다. 본인 증표는 현재 계정과 목적·세션·자격 버전에 묶어 발급 후 10분 미만에 한 번만 사용한다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| body | purpose | string | Y | 허용한 업무 목적 | CHANGE·REISSUE |
| body | currentPassword | string | N | 기존 비밀번호 | 소셜 재인증과 택일 |
| body | socialProof | string | N | 이미 연결된 소셜 재인증 증표 | 다른 기존 수단과 택일 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.reauthProof | string | N | 본인 재인증 증표 |
| 200 | data.expiresAt | string | N | 사용 종료 시각 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | ACC_INVALID_REQUEST | 형식·목적 오류 | 입력 수정 |
| 400 | ACC_CODE_NOT_VERIFIED | 근거 불일치·만료 | F-ACC-32·34 재확인 |
| 403 | ACC_RECENT_LOGIN_REQUIRED | 로그인 후 10분 초과 | 다시 로그인 |
| 409 | ACC_ACCOUNT_NOT_ACTIVE | 계정·세션 변경 | 다시 로그인 |

```http
POST /me/account/security-reauths HTTP/1.1
Content-Type: application/json
Authorization: Bearer <access-token>

{"purpose":"CHANGE","currentPassword":"Current!Ride123"}
```

```json
{"data":{"reauthProof":"reauth-example","expiresAt":"2026-12-19T10:05:00+09:00"}}
```

<a id="api-acc-87" name="api-acc-87"></a>

#### API-ACC-87 소셜 재인증 시작

- POST `/account/security-social-authorizations` · 공개 · F-ACC-32~34
- 요청 본문은 provider, purpose, flowId 항목을 사용한다.
- 성공 시 authorizationId, authorizationUrl 항목을 반환한다.
- 로그인·탈퇴와 별개의 인가 요청이다. 허용한 복귀 주소와 임의 상태값에 묶는다. 5분 미만에 한 번만 쓴다. 상태값은 인가 요청 번호와 별개다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| body | provider | string | Y | 기존 연결 제공자 | KAKAO·NAVER |
| body | purpose | string | Y | 허용한 업무 목적 | CHANGE·RECOVERY·REISSUE. 비밀번호 재설정(F-ACC-06)은 소셜 재인증을 쓰지 않음(D-ACC-58) |
| body | flowId | string | Y | 절차 식별값 | 클라이언트 UUID 또는 가입 절차 식별값 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.authorizationId | string | N | 인가 요청 번호 |
| 200 | data.authorizationUrl | string | N | 제공자 인가 화면 주소 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | ACC_INVALID_REQUEST | 형식·목적 오류 | 입력 수정 |
| 400 | ACC_CODE_NOT_VERIFIED | 취소·근거 불일치·만료 | F-ACC-32~34 재확인 |
| 503 | ACC_SOCIAL_PROVIDER_UNAVAILABLE | 제공자 설정·응답 장애 | 처음부터 다시 |

```http
POST /account/security-social-authorizations HTTP/1.1
Content-Type: application/json

{"provider":"KAKAO","purpose":"RECOVERY","flowId":"0193d4e7-1da0-7fa4-a501-f4c7b1632322"}
```

```json
{"data":{"authorizationId":"0193d4e7-1da0-7fa4-a501-f4c7b1632321","authorizationUrl":"https://example.org/authorize"}}
```

<a id="api-acc-88" name="api-acc-88"></a>

#### API-ACC-88 소셜 재인증 완료

- POST `/account/security-social-callbacks` · 공개 · F-ACC-32~34
- 요청 본문은 authorizationId, state, code 항목을 사용한다.
- 성공 시 socialProof, expiresAt 항목을 반환한다.
- 요청을 한 번 소비하고 이미 연결된 제공자·식별자만 검증한다. 인가 시작 때의 제공자·목적·흐름과 복귀 주소·상태값을 확인한다. 소셜 증표는 목적·흐름·계정·자격 버전·기존 연결에 묶어 발급 후 10분 미만에 한 번만 쓴다. 연결 해제·재연결 전의 인가와 증표는 거절한다. 로그인 세션이나 신규 연결을 생성하지 않는다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| body | authorizationId | string | Y | 인가 요청 번호 | 동일 요청 UUID |
| body | state | string | Y | 인가 요청 대조값 | 공통 형식·목적 및 귀속 확인 |
| body | code | string | Y | 제공자 인가 코드 | 공통 형식·목적 및 귀속 확인 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.socialProof | string | N | 이미 연결된 소셜 재인증 증표 |
| 200 | data.expiresAt | string | N | 사용 종료 시각 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | ACC_INVALID_REQUEST | 형식·목적 오류 | 입력 수정 |
| 400 | ACC_CODE_NOT_VERIFIED | 취소·근거 불일치·만료 | F-ACC-32~34 재확인 |
| 503 | ACC_SOCIAL_PROVIDER_UNAVAILABLE | 제공자 설정·응답 장애 | 처음부터 다시 |

```http
POST /account/security-social-callbacks HTTP/1.1
Content-Type: application/json

{"authorizationId":"0193d4e7-1da0-7fa4-a501-f4c7b1632321","state":"random-state","code":"temporary-code"}
```

```json
{"data":{"socialProof":"social-example","expiresAt":"2026-12-19T10:05:00+09:00"}}
```

식별값은 공통 UUID 문자열, 형식과 목적·결과는 문자열, 시각은 ISO 8601, 변경 순번은 양의 정수다. 선택·조건부 표시 외에는 필수다. 형식 오류는 400 ACC_INVALID_REQUEST, 자격·근거 오류는 400 ACC_CODE_NOT_VERIFIED, 로그인한 회원의 번호 점유는 409 ACC_PHONE_UNAVAILABLE, 한도 초과는 429 ACC_CODE_RESEND_LIMITED와 Retry-After를 준다. 공개 복구는 대상 유무를 구분하지 않는다. 문자 확인 장애는 PENDING으로 유지한다. 소셜 제공자 장애는 새 인가부터 다시 시작한다. 미도착과 장애는 실제 실패 횟수에 포함하지 않는다.

### 2.68 아이디 찾기, 번호가 떼인 계정의 번호 등록

12/21에 더한 API다(D-ACC-61·63·64·68·69). 89~91은 공개 경로다. Gateway 경로와 한도는 1.2를 따른다.

<a id="api-acc-89" name="api-acc-89"></a>

#### API-ACC-89 아이디 찾기 문자 확인 시작

- POST `/account/login-id-lookups/challenges` · 공개 · F-ACC-36 시민 아이디 찾기(1단계) · R-ACC-04·12 · D-ACC-64
- FIND_ID 문자 확인을 시작한다. 계정 유무와 관계없이 같은 형식으로 응답한다. 문자 확인은 API-ACC-81에서 한다. 발신 번호와 본문은 함께 암호화한다. 확인·교체 시 즉시 지우고 만료 시에는 사용을 차단하고 조회 또는 F-ACC-24 정리 때 지운다.
- [설치 검증](#acc-installation-proof)을 켜면 발급할 때 설치 공개키를 등록한다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| body | phone | string | Y | 전화번호 | 국내 휴대전화 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.verificationId | string | N | 인증 요청 번호 |
| 200 | data.receiver | string | N | 문자 수신 번호 |
| 200 | data.message | string | N | 그대로 보낼 일회용 본문 |
| 200 | data.expiresAt | string | N | 생성 5분 후 |
| 200 | data.resendAvailableAt | string | N | 다시 요청할 수 있는 시각 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 429 | ACC_CODE_RESEND_LIMITED | 재요청 대기 중이거나 하루 한도 초과. 계정 유무와 관계없이 같은 기준. `Retry-After` 헤더에 남은 초 | F-ACC-36 E1 |

```http
POST /account/login-id-lookups/challenges HTTP/1.1
Content-Type: application/json

{"phone":"01000000000"}
```

```json
{"data":{"verificationId":"0193d4e7-1da0-7fa4-a501-f4c7b1632331","receiver":"1666-3538","message":"MODUTA-sample-only","expiresAt":"2026-12-21T10:05:00+09:00","resendAvailableAt":"2026-12-21T10:01:00+09:00"}}
```

<a id="api-acc-90" name="api-acc-90"></a>

#### API-ACC-90 아이디 찾기

- POST `/account/login-id-lookups` · 공개 · F-ACC-36 시민 아이디 찾기(2~4단계, A2) · R-ACC-15 · D-ACC-62·64·82
- 문자 확인을 마친 번호의 정상 계정과 공백을 제거한 이름·생년월일이 모두 일치하면 아이디 전체를 알려 준다. 발급 당시의 번호·회원·자격 버전을 다시 확인한다. 문자 확인 후 본인 대조는 결과와 무관하게 한 번만 허용하고 FOUND일 때만 같은 거래에서 감사 기록(EV-ACC-06 `LOGIN_ID_LOOKUP`)을 남긴다. 개인정보 확인 장애는 503 `ACC_TEMPORARY_UNAVAILABLE`로 답하고 소비하지 않는다. 불일치하거나 기존 회원의 생년월일이 아직 없으면 아이디를 주지 않는다. 번호·계정·자격·세션은 유지한다.
- [설치 검증](#acc-installation-proof)을 켜면 이번 요청의 서명을 먼저 확인한다. 증빙 오류도 본인 대조 실패와 같은 응답을 주고 대조 기회는 유지한다.
- 첫 로그인 전 계정에는 아이디가 없다. [API-ACC-61](#api-acc-61)의 기준으로 유효한 이관 건 하나 이상과 일치하면 첫 로그인만 안내한다. 첫 로그인 확인값은 발급하지 않는다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| body | phone | string | Y | 전화번호 | 국내 휴대전화 |
| body | verificationId | string | Y | 같은 목적의 인증 요청 번호 | API-ACC-89에서 받은 UUID |
| body | name | string | Y | 이름 | 2~30자. 공백을 모두 지운 뒤 대조 |
| body | birthDate | string | Y | 생년월일 | `YYYY-MM-DD` |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.result | string | N | `FOUND` 아이디 안내, `FIRST_LOGIN_REQUIRED` 첫 로그인 전 계정(F-ACC-36 A2) |
| 200 | data.loginId | string | Y | 시민 아이디 전체. `FOUND`일 때만 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | ACC_CODE_NOT_VERIFIED | 문자 미확인·만료, 이름·생년월일 불일치, 정상 계정의 생년월일 미등록, 계정 없음. 구분 없이 '일치하는 계정 없음'으로 안내 | F-ACC-36 E2 |

```http
POST /account/login-id-lookups HTTP/1.1
Content-Type: application/json

{"phone":"01000000000","verificationId":"0193d4e7-1da0-7fa4-a501-f4c7b1632331","name":"김모두","birthDate":"1995-04-12"}
```

```json
{"data":{"result":"FOUND","loginId":"modu2026"}}
```

본인 확인 실패 응답 예시(400). 앱에서는 계정 유무와 불일치 항목을 구분하지 않는다.

```json
{"code":"ACC_CODE_NOT_VERIFIED","message":"일치하는 계정이 없습니다.","requestId":"0193d4e7-1da0-7fa4-a501-f4c7b1632332"}
```

첫 로그인 전 계정의 응답 예시

```json
{"data":{"result":"FIRST_LOGIN_REQUIRED","loginId":null}}
```

<a id="api-acc-91" name="api-acc-91"></a>

#### API-ACC-91 번호가 떼인 계정의 새 번호 등록

- POST `/account/phone-registrations` · 공개 · F-ACC-32 시민 전화번호 변경(A1·A2·A3) · R-ACC-15 · D-ACC-63·69·72
- 번호가 떼인 계정은 세션을 받지 못하므로 로그인 확인 뒤 받은 번호 재인증 확인값(API-ACC-06·08의 `rephoneProof`)으로 새 번호를 등록한다. 새 번호의 문자 확인은 API-ACC-80(`purpose = CHANGE`, `bindingProof`에 이 확인값)·81로 한다.
- 새 번호와 이름·생년월일 각각의 새 대조값을 한 트랜잭션에서 저장하고 확인값 사용을 마친다. 새 번호를 가진 계정의 판정은 API-ACC-82와 같다. 기간 미수신 등으로 옮기거나 종료할 수 없는 열린 건이 남으면 등록을 거절한다(D-ACC-93). 기존 회원의 생년월일이 없거나 첫 로그인 전 계정에 남은 유효 건 중 하나라도 불일치하면 등록 전체를 거절한다. 만료된 건을 제외하고 실제로 옮긴 건이 있을 때만 `isMigrationLinked = true`로 답한다(F-ACC-32 A3, D-ACC-72). 등록 응답에는 세션을 담지 않는다. 등록한 뒤 다시 로그인한다(D-ACC-69). 응답을 잃었으면 다시 로그인해 결과를 확인한다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| body | rephoneProof | string | Y | 번호 재인증 확인값 | 발급 후 10분 미만, 1회. 그 계정의 번호가 아직 비어 있어야 함 |
| body | newPhone | string | Y | 새 휴대전화 | 국내 휴대전화(010) |
| body | verificationId | string | Y | CHANGE 목적의 인증 요청 번호 | 이 확인값에 묶인 요청 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.result | string | N | `REGISTERED` 등록함. 세션은 주지 않음 |
| 200 | data.isMigrationLinked | boolean | N | 이번 등록으로 첫 로그인 전 계정의 이관 건을 이 계정에 연결했는지(안). API-ACC-82와 같음 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 409 | ACC_REPHONE_PROOF_INVALID | 확인값 만료·이미 사용·대상 불일치, 또는 그 계정에 이미 번호가 있음. 로그인부터 다시 | F-ACC-32 A1 |
| 400 | ACC_CODE_NOT_VERIFIED | 새 번호의 문자 확인이 없거나 만료 | F-ACC-32 2단계 |
| 409 | ACC_PHONE_UNAVAILABLE | API-ACC-82와 같은 조건 | F-ACC-32 |

```http
POST /account/phone-registrations HTTP/1.1
Content-Type: application/json

{"rephoneProof":"rp_7d1e2f3a4b5c6d7e8f9a0b1c2d3e4f5a","newPhone":"01000000002","verificationId":"0193d4e7-1da0-7fa4-a501-f4c7b1632332"}
```

```json
{"data":{"result":"REGISTERED","isMigrationLinked":false}}
```

<a id="api-acc-95" name="api-acc-95"></a>

### 2.69 API-ACC-95 소셜 계정 연결 해제

- POST `/me/account/social-links/unlinks` · 시민 본인 · F-ACC-27 시민 소셜 계정 연결 A2 · D-ACC-35
- 최근 10분 안에 로그인한 정상 시민의 일반 세션과 현재 모두타 비밀번호가 필요하다. 회원 번호는 세션에서 얻는다. PASS·문자 인증이나 제공자 재로그인은 요구하지 않는다. 비밀번호는 로그와 이벤트에 남기지 않는다.
- 1.2에 따라 Gateway가 API-ACC-20·26·86·95를 회원별로 합산한다. 한도 초과(429) 또는 카운터 장애(503) 시 Account에 전달되지 않는다.
- 본인 계정과 해당 제공자 연결을 잠근 뒤 상태·세션·자격 버전을 다시 확인한다. 실제 연결만 삭제하고 같은 트랜잭션에서 EV-ACC-06과 EV-ACC-11에 `SOCIAL_UNLINKED`를 기록한다. 같은 연결에 의존한 미사용 증표나 진행 중이던 콜백은 사용할 수 없다. 재연결은 새 인가로 시작한다. 해제와 함께 관련 증표와 미완료 인가를 무효화한다. 사용·콜백 확정 시 같은 잠금 아래 연결 식별자와 연결 시각을 발급 당시 값과 대조한다. 해제 후 같은 제공자를 다시 연결해도 이전 증표나 인가 결과를 허용하지 않는다.
- 아이디·비밀번호, 현재 세션과 다른 제공자 연결은 유지한다. 제공자 계정을 삭제하지 않는다. 해제 후 그 소셜 계정으로 로그인하면 API-ACC-06은 `NOT_LINKED`를 반환한다. 응답을 잃으면 API-ACC-21로 현재 연결을 조회한다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| body | provider | string | Y | 해제할 제공자 | `KAKAO` 또는 `NAVER` |
| body | currentPassword | string | Y | 현재 모두타 비밀번호 | 본인 비밀번호 재확인 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.result | string | N | `UNLINKED` 해제 완료, `ALREADY_UNLINKED` 현재 연결 없음. 후자는 추가 변경·알림 없음 |
| 200 | data.provider | string | N | 요청한 제공자 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | ACC_INVALID_REQUEST | 필수값 누락·미지원 제공자 | F-ACC-27 A2 입력 수정 |
| 400 | ACC_PASSWORD_MISMATCH | 현재 비밀번호 불일치 | F-ACC-27 E7 |
| 403 | ACC_RECENT_LOGIN_REQUIRED | 최근 로그인 기준 초과 | F-ACC-27 E2 |
| 409 | ACC_ACCOUNT_NOT_ACTIVE | 처리 중 계정·세션·자격 변경 | F-ACC-27 E2·E7 |

```http
POST /me/account/social-links/unlinks HTTP/1.1
X-User-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632001
X-User-Role: CITIZEN
X-Session-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632202
X-Session-Version: 1
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632995
Content-Type: application/json

{"provider":"NAVER","currentPassword":"<현재 모두타 비밀번호>"}
```

```json
{"data":{"result":"UNLINKED","provider":"NAVER"}}
```

## 3. 내부 API

모든 내부 호출은 `X-Internal-Service`(서비스 이름만), `X-Internal-Token`, `X-Request-ID`를 보낸다. 지역 서비스는 `X-Tenant-ID`도 보낸다. account는 호출자가 그 API에 허용된 서비스인지 확인하고, 아니면 403 `ACC_CALLER_NOT_ALLOWED`로 답한다. 본문의 업무 번호에 유일 제약이 있는 API는 `Idempotency-Key`를 받지 않고 다시 오면 지금 상태를 답한다(공통 규격 3장).

<a id="api-acc-55" name="api-acc-55"></a>

### 3.1 API-ACC-55 지자체 MASTER 발급

- POST `/internal/account/tenant-masters` · F-ACC-18 지자체 MASTER 발급 · S4 관리자·배송기사 신규 발급 · R-ACC-02·08
- 호출: tenant(Tenant F-TNT-16의 최초 발급 또는 결과 미확인 건의 재요청). 무응답: tenant는 발급 결과 미확인으로 두고 자동으로 다시 부르지 않는다. 중앙 MASTER가 다시 요청하면 같은 지자체 번호로 다시 부른다.
- 지자체 번호마다 한 계정만 만든다(`tnt_{지자체 번호}_master`). 이미 있으면 이름을 바꾸지 않고 고정 로그인 ID만 준다. 임시 비밀번호는 새로 만든 응답에만 한 번 담기므로 `Idempotency-Key`를 받지 않는다(응답을 저장하지 않으려는 것). 이름 교체·비밀번호 재발급은 API-ACC-49다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Internal-Service | string | Y | 호출자 | `tenant` |
| header | X-Internal-Token | string | Y | 내부 인증 | 공통 규격 3장 |
| body | tenantId | string | Y | 지자체 번호 | 3자리. 유일 제약 |
| body | managerName | string | Y | 담당자 이름 | 2~30자. 신규 발급일 때만 검증 |
| body | requesterId | string | Y | 요청한 중앙 MASTER의 계정 번호 | 사용 상태의 `CENTRAL_MASTER` |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.result | string | N | `ISSUED` 새로 발급, `ALREADY_EXISTS` 이미 있음 |
| 200 | data.accountId | string | N | 계정 번호 |
| 200 | data.loginId | string | N | 고정 로그인 ID |
| 200 | data.temporaryPassword | string | Y | 임시 비밀번호. `ISSUED`일 때만 |
| 200 | data.temporaryExpiresAt | string | Y | 임시 비밀번호 만료 시각 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | ACC_MANAGER_NAME_INVALID | 신규 발급의 담당자 이름이 잘못됨 | F-ACC-18 E1 |
| 403 | ACC_REQUESTER_INVALID | 요청 주체가 사용 상태의 중앙 MASTER가 아님 | F-ACC-18 E1 |
| 400 | ACC_INVALID_REQUEST | 지자체 번호 형식 오류 | F-ACC-18 E1 |
| 409 | ACC_TENANT_ENDED | 그 번호의 운영 종료를 이미 반영함. 발급도 기존 ID 반환도 하지 않음 | F-ACC-18 E2 |

```http
POST /internal/account/tenant-masters HTTP/1.1
X-Internal-Service: tenant
X-Internal-Token: <token>
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632940
Content-Type: application/json

{"tenantId":"001","managerName":"한관리","requesterId":"0193d4e7-1da0-7fa4-a501-f4c7b1632030"}
```

```json
{
  "data": {
    "result": "ISSUED",
    "accountId": "0193d4e7-1da0-7fa4-a501-f4c7b1632010",
    "loginId": "tnt_001_master",
    "temporaryPassword": "Tmp#84kd92Lq",
    "temporaryExpiresAt": "2026-12-26T09:30:00+09:00"
  }
}
```

<a id="api-acc-56" name="api-acc-56"></a>

### 3.2 API-ACC-56 서명 공개키 제공

- GET `/internal/account/signing-keys` · F-ACC-19 서명 공개키 제공
- 호출: gateway(시작할 때, 5분마다, 모르는 키를 만났을 때. Gateway F-GWY-04). 무응답: gateway는 마지막으로 받은 키를 정상 갱신 후 24시간 미만 사용하고 모르는 키로 서명된 토큰은 막는다(F-ACC-19 E1).
- 지금 쓰는 키, 다음 키, 교체 유예 중인 이전 키만 준다. 긴급 폐기한 키는 뺀다. 폐기한 키로 서명된 토큰의 세션은 모두 끝나 세션 확인에서 막힌다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Internal-Service | string | Y | 호출자 | `gateway` |
| header | X-Internal-Token | string | Y | 내부 인증 | 공통 규격 3장 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.keys[].keyId | string | N | 키 식별값. 토큰 헤더의 `kid` |
| 200 | data.keys[].algorithm | string | N | 서명 방식. `RS256`(안) |
| 200 | data.keys[].publicKey | string | N | 공개키(PEM) |
| 200 | data.keys[].use | string | N | `CURRENT` 지금 서명에 쓰는 키, `NEXT` 다음 키, `PREVIOUS` 교체 유예 중인 이전 키 |
| 200 | data.keys[].validFrom | string | N | 이 키로 서명한 토큰을 받기 시작하는 시각 |
| 200 | data.keys[].validUntil | string | Y | 이 키로 서명한 토큰을 받는 마지막 시각. 정해지지 않았으면 null |
| 200 | data.issuedAt | string | N | 이 목록을 만든 시각 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 503 | ACC_TEMPORARY_UNAVAILABLE | 키 목록을 읽지 못함 | F-ACC-19 E1 |

```http
GET /internal/account/signing-keys HTTP/1.1
X-Internal-Service: gateway
X-Internal-Token: <token>
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632941
```

```json
{
  "data": {
    "keys": [
      {
        "keyId": "k1",
        "algorithm": "RS256",
        "publicKey": "-----BEGIN PUBLIC KEY-----\nMIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEA\n-----END PUBLIC KEY-----",
        "use": "CURRENT",
        "validFrom": "2026-12-01T00:00:00+09:00",
        "validUntil": null
      }
    ],
    "issuedAt": "2026-12-19T10:00:00+09:00"
  }
}
```

<a id="api-acc-57" name="api-acc-57"></a>

### 3.3 API-ACC-57 세션·계정 상태 확인

- POST `/internal/account/session-checks` · F-ACC-20 세션·계정 상태 확인 · R-ACC-06 · D-ACC-34·36, Gateway D-GWY-03·09
- 호출: gateway. 보호 요청에서 Redis 세션 기록이 없거나 불완전할 때, '원본 확인' 표시가 있거나 Redis가 답하지 않을 때 요청마다 부른다(Gateway F-GWY-01 A1). 응답 대기 1초. 무응답: gateway는 503 `GWY_SESSION_CHECK_UNAVAILABLE`로 막고 이전 승인 결과를 다시 쓰지 않는다(F-ACC-20 E1).
- account는 토큰에서 읽은 계정 번호·세션 번호·세션 버전을 원본과 대조하고 계정 상태, 최초 변경 필요 여부, 지자체 MASTER의 준비 전환 확인 여부로 세션 종류를 정해 답한다. 허용 업무와 역할·관할 판정은 gateway가 한다(Gateway R-GWY-03). 요청한 세션이 현재 유효할 때만 원본으로 Redis 사본을 복구한다. 이전 토큰에 대한 차단 응답을 현재 세션의 차단 기록으로 저장하지 않는다.
- 통과할 수 없는 세션은 오류가 아니라 200의 `result = BLOCKED`로 답한다.
- gateway는 세션 키를 `GET`으로만 읽는다. 세션의 순번 비교와 쓰기는 account가 한다.
- **세션 키 만료(안)** · 절대 만료 시각이 있으면 그 시각까지 남은 초를 쓴다(최소 1초). 원본 확인 표시와 절대 만료 시각이 없는 차단 기록은 24시간이다. 같은 정상 사본의 수명은 연장하지 않는다. 키가 남아 있어도 절대 만료 시각부터 세션을 허용하지 않는다. 키가 먼저 사라지면 gateway가 위 절차대로 요청마다 원본을 확인한다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Internal-Service | string | Y | 호출자 | `gateway` |
| header | X-Internal-Token | string | Y | 내부 인증 | 공통 규격 3장 |
| body | accountId | string | Y | 토큰의 계정 번호 | 36자 |
| body | sessionId | string | Y | 토큰의 세션 번호 | 36자 |
| body | sessionVersion | integer | Y | 토큰의 세션 버전 | 0 이상 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.result | string | N | `VALID` 현재 세션, `BLOCKED` 통과 불가 |
| 200 | data.blockReason | string | Y | `BLOCKED`일 때. `ACCOUNT_NOT_FOUND` 계정 없음, `ACCOUNT_NOT_USABLE` 첫 로그인 전·가입 처리 중·탈퇴·사용 중지, `SESSION_MISMATCH` 현재 세션이 아니거나 끝남, `SESSION_VERSION_OLD` 이전 세션 버전, `SESSION_EXPIRED` 절대 만료 지남 |
| 200 | data.accountId | string | N | 계정 번호 |
| 200 | data.roleCode | string | Y | 역할 코드. `VALID`일 때만 |
| 200 | data.tenantId | string | Y | 소속 지자체 번호. 지자체 관리자·배송기사만 |
| 200 | data.accountStatus | string | Y | 계정 상태. `VALID`면 `ACTIVE`, `WITHDRAWING`, `STOPPING` 중 하나 |
| 200 | data.sessionId | string | Y | 현재 세션 번호 |
| 200 | data.sessionVersion | integer | Y | 현재 세션 버전 |
| 200 | data.sessionType | string | Y | `NORMAL` 일반, `FIRST_CHANGE_RESTRICTED` 최초 변경 제한, `READY_CHECK_PENDING` 준비 확인 대기, `PROCESSING_RESTRICTED` 처리 중 제한 |
| 200 | data.isLogoutOnly | boolean | Y | 최초 변경이 필요한 배송기사가 중지 처리 중이라 로그아웃만 되는지. 이때 `sessionType`은 `PROCESSING_RESTRICTED` |
| 200 | data.sessionAbsoluteExpiresAt | string | Y | 세션 절대 만료 시각. gateway가 `X-Session-Absolute-Expires-At`에 넣음 |
| 200 | data.loginStateVersion | integer | Y | 청구 운영 담당자의 로그인 당시 계정 상태 버전. 다른 역할은 null. gateway가 `X-Account-Status-Version`에 넣음. Redis 기록과 같은 값 |
| 200 | data.recordNo | integer | Y | 세션 기록 순번. `VALID`일 때 필수 |

Redis 세션 기록(`account:session:{accountId}`)은 account가 쓰고 gateway가 읽는다. `needsSourceCheck`는 Redis 전용 원본 확인 표시다.

- `result=VALID`이면 `accountId`, `sessionId`, `sessionVersion`, `sessionType`, `isLogoutOnly`, `roleCode`, `accountStatus`, `sessionAbsoluteExpiresAt`, `recordNo`가 필요하다. `isLogoutOnly=false`도 유효하다. 지자체 MASTER·일반 관리자와 배송기사는 `tenantId`, 청구 운영 담당자는 `loginStateVersion`도 필요하다. 다른 역할에서 해당 값은 null이거나 생략될 수 있다. `BLOCKED`에는 이 필수값 검사를 적용하지 않는다.
- 변경 준비 시 같은 순번의 확정 기록을 표시로 되돌리지 않는다. 원본 반영 시 더 높은 순번의 사본이나 표시는 유지한다. 순번이 없거나 손상된 사본과 낮은 순번의 사본은 복구한다. 순번을 읽을 수 없는 원본 확인 표시는 새 변경 준비 전까지 보호한다.
- 순번이 같으면 원본 확인 표시를 확정 기록으로 바꾸고 불완전한 사본은 복구한다. 정상 사본은 만료 시각을 연장하지 않고 그대로 둔다.

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 503 | ACC_SESSION_CHECK_UNAVAILABLE | 현재 세션이나 계정 상태를 원본에서 확인할 수 없음. gateway는 요청을 막음 | F-ACC-20 E1 |

```http
POST /internal/account/session-checks HTTP/1.1
X-Internal-Service: gateway
X-Internal-Token: <token>
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632942
Content-Type: application/json

{"accountId":"0193d4e7-1da0-7fa4-a501-f4c7b1632031","sessionId":"0193d4e7-1da0-7fa4-a501-f4c7b1632209","sessionVersion":1}
```

```json
{
  "data": {
    "result": "VALID",
    "blockReason": null,
    "accountId": "0193d4e7-1da0-7fa4-a501-f4c7b1632031",
    "roleCode": "BILLING_OPERATOR",
    "tenantId": null,
    "accountStatus": "ACTIVE",
    "sessionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632209",
    "sessionVersion": 1,
    "sessionType": "NORMAL",
    "isLogoutOnly": false,
    "sessionAbsoluteExpiresAt": "2026-12-20T13:30:00+09:00",
    "loginStateVersion": 1,
    "recordNo": 12
  }
}
```

<a id="api-acc-58" name="api-acc-58"></a>

### 3.4 API-ACC-58 사용 중인 배송기사 수 제공

- GET `/internal/account/tenants/{tenantId}/active-driver-count` · F-ACC-22 사용 중인 배송기사 수 제공
- 호출: tenant(활성화·재개 점검, Tenant S1). 무응답: tenant는 5초 안에 답이 없으면 그 항목을 확인 불가로 둔다.
- 계정 발급 이력으로 지자체 번호를 확인하고 tenant를 다시 부르지 않는다. 사용 상태의 배송기사만 세고 중지 처리 중·사용 중지는 세지 않는다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Internal-Service | string | Y | 호출자 | `tenant` |
| header | X-Internal-Token | string | Y | 내부 인증 | 공통 규격 3장 |
| path | tenantId | string | Y | 지자체 번호 | 3자리 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.tenantId | string | N | 지자체 번호 |
| 200 | data.activeDriverCount | integer | N | 사용 상태의 배송기사 수. 등록된 지자체에 기사가 없으면 0 |
| 200 | data.countedAt | string | N | 센 시각 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 404 | ACC_TENANT_NOT_FOUND | 계정 발급 이력이 없는 지자체 번호. 0명으로 답하지 않음 | F-ACC-22 E1 |

```http
GET /internal/account/tenants/001/active-driver-count HTTP/1.1
X-Internal-Service: tenant
X-Internal-Token: <token>
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632943
```

```json
{
  "data": { "tenantId": "001", "activeDriverCount": 2, "countedAt": "2026-12-19T09:50:00+09:00" }
}
```

<a id="api-acc-59" name="api-acc-59"></a>

### 3.5 API-ACC-59 배송기사 번호·버전 목록

- GET `/internal/account/driver-versions` · F-ACC-28 배송기사 사본 대조용 조회(번호·버전 목록) · 공통 설계 10.1, FieldOps D-FOP-07
- 호출: 지역 field-ops(하루 한 번 대조, FieldOps F-FOP-11). 무응답: field-ops는 지금 사본을 그대로 쓰고 다음 대조에서 다시 부른다(F-ACC-28 E3).
- `X-Tenant-ID`의 지자체에 속한 모든 배송기사의 계정 번호와 변경 버전을 준다. 사용 중지된 기사도 넣는다. 계정 번호 오름차순 커서로 나눈다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Internal-Service | string | Y | 호출자 | `field-ops` |
| header | X-Internal-Token | string | Y | 내부 인증 | 공통 규격 3장 |
| header | X-Tenant-ID | string | Y | 부른 지역의 지자체 번호 | 3자리 |
| query | cursor | string | N | 다음 쪽 커서 | 앞 응답의 값 |
| query | size | integer | N | 쪽 크기 | 기본·최대 1,000 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data[].driverId | string | N | 기사 계정 번호 |
| 200 | data[].accountVersion | integer | N | 계정 변경 버전 |
| 200 | page.nextCursor | string | Y | 다음 쪽 커서 |
| 200 | page.size | integer | N | 쪽 크기 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 403 | ACC_CALLER_NOT_ALLOWED | field-ops가 아닌 서비스의 호출 | F-ACC-28 E1 |
| — | (응답 없음) | account가 답하지 못함. field-ops가 사본을 두고 다음에 다시 부름 | F-ACC-28 E3 |

```http
GET /internal/account/driver-versions?size=1000 HTTP/1.1
X-Internal-Service: field-ops
X-Internal-Token: <token>
X-Tenant-ID: 001
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632944
```

```json
{
  "data": [
    { "driverId": "0193d4e7-1da0-7fa4-a501-f4c7b1632020", "accountVersion": 6 }
  ],
  "page": { "nextCursor": null, "size": 1000 }
}
```

<a id="api-acc-60" name="api-acc-60"></a>

### 3.6 API-ACC-60 배송기사 단건 조회

- GET `/internal/account/drivers/{driverId}` · F-ACC-28 배송기사 사본 대조용 조회(누락·불일치 단건 조회) · R-ACC-11
- 호출: 지역 field-ops. 목록과 사본의 버전이 다른 기사만 한 명씩 부른다. 중지 요청 처리 중에는 부르지 않는다. 무응답: API-ACC-59와 같다(F-ACC-28 E3).
- [EV-ACC-05](#ev-acc-05)와 같은 항목을 준다. field-ops는 더 큰 변경 버전만 반영하고, 마지막으로 재개한 중지 요청 번호가 저장한 잠금 번호와 같을 때만 잠금을 푼다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Internal-Service | string | Y | 호출자 | `field-ops` |
| header | X-Internal-Token | string | Y | 내부 인증 | 공통 규격 3장 |
| header | X-Tenant-ID | string | Y | 부른 지역의 지자체 번호 | 3자리 |
| path | driverId | string | Y | 기사 계정 번호 | 36자 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.driverId | string | N | 기사 계정 번호 |
| 200 | data.tenantId | string | N | 소속 지자체 번호 |
| 200 | data.name | string | N | 이름 |
| 200 | data.phone | string | N | 연락처 |
| 200 | data.accountStatus | string | N | `ACTIVE`, `STOPPING`, `STOPPED` |
| 200 | data.stopRequestId | string | Y | 지금 걸린 중지 요청 번호. 중지 처리 중이거나 관리자 중지일 때 |
| 200 | data.lastResumedStopRequestId | string | Y | 마지막으로 재개한 중지 요청 번호 |
| 200 | data.accountVersion | integer | N | 계정 변경 버전 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 403 | ACC_CALLER_NOT_ALLOWED | field-ops가 아닌 서비스의 호출 | F-ACC-28 E1 |
| 404 | ACC_DRIVER_NOT_FOUND | 요청한 지자체의 기사가 아닌 계정 번호. 그 번호만 '없음' | F-ACC-28 E2 |

```http
GET /internal/account/drivers/0193d4e7-1da0-7fa4-a501-f4c7b1632020 HTTP/1.1
X-Internal-Service: field-ops
X-Internal-Token: <token>
X-Tenant-ID: 001
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632945
```

```json
{
  "data": {
    "driverId": "0193d4e7-1da0-7fa4-a501-f4c7b1632020",
    "tenantId": "001",
    "name": "최기사",
    "phone": "01087654321",
    "accountStatus": "ACTIVE",
    "stopRequestId": null,
    "lastResumedStopRequestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632401",
    "accountVersion": 6
  }
}
```

<a id="api-acc-61" name="api-acc-61"></a>

### 3.7 API-ACC-61 이관 회원 사전 검사

[Account의 자료·증빙 설정과 연동 시험](Account_이관연동.md)에서 원천 목록 형식, 지역별 발행 설정과 PASS 확인 방법을 다룬다.

[신규 접수 중지](Account_이관연동.md#acc-intake) 중에는 저장한 대조값으로 확인할 수 있는 완료 결과만 재조회한다. 새 검사나 원본 재검사가 필요하면 503 `ACC_MIGRATION_SOURCE_UNAVAILABLE`로 답한다.

- 한 검사 안에서 동일 버전으로 전화번호 중복을 대조한다. 검사 도중 키가 바뀌어도 일부만 새 버전으로 비교하지 않는다. 검사 중 일시 장애로 전체를 확인할 수 없으면 503 `ACC_MIGRATION_SOURCE_UNAVAILABLE`로 보류하고 같은 판을 다시 확인한다.

- POST `/internal/account/migrations/prechecks` · F-ACC-29 이관 회원 일괄 등록(0. 사전 검사) · R-ACC-13·14·15 · D-ACC-41(확정)·62·65·67·82
- 호출: 지역 integration(Integration F-ITG-09 이관 대상 회원 계정 등록·연결). 기존 기관이 거부 마감일(기존 서비스 종료 7일 전(안))에 확정한 명단을 지자체가 준비 상태일 때 미리 받고, 거부 마감 뒤 새로 가입한 회원은 종료 시점 최종 자료를 새 확정본 버전으로 받는다. 무응답: integration은 그 기관의 분할 전송을 멈추고, 최초 요청의 응답만 잃었으면 같은 본문으로 다시 보낸다.
- 운영 이관 대상의 계정 사전 검사는 [지역 통지의 발행·구독·재전송과 접근 차단](#acc-region-topics)을 확인한 뒤 시작한다. 이 조건은 운영 대상의 [회원 등록](#api-acc-62)에도 적용한다. 검증에 필요한 가상 회원은 아래 시험 절차에 따라 별도로 준비한다.
- 요청을 받은 Pod는 사전 검사에 앞서 `moduta.outbox.topics`에서 요청 지자체의 탈퇴 확정과 첫 로그인 완료 토픽을 확인한다. 하나라도 빠지면 원본을 읽거나 검사 결과를 저장하지 않고 503 `ACC_MIGRATION_SOURCE_UNAVAILABLE`로 답한다. 발행 목록만으로 실제 발행과 접근 권한을 확인할 수는 없다.
- 같은 기관의 모든 원천 시스템을 포함한 확정 명단이나 종료 확정본을 account가 읽어, 서로 다른 원천 회원이 같은 전화번호를 쓰는지 확인한다. 전화번호 열은 필수다. 자료 준비 전에 전화번호를 수집하지 않는 기관·가입 방식이 있는지 확인한다. 전화번호 열이 없으면 파일을 보류하고, 열이 있어도 값이 없거나 형식이 틀리면 해당 회원만 `INVALID`로 분리한다. 이름·생년월일은 열 자체가 없어도 받는다.
- **회원별 대조**(D-ACC-82) · 010으로 정규화한 번호로 먼저 찾고, 지자체 설정과 관계없이 회원마다 아래 기준을 적용한다. 이름과 생년월일은 열 누락·null·공백뿐인 경우에만 대조에서 제외한다. 이름은 공백을 모두 지운 뒤 완전히 같아야 한다. 값이 있는 생년월일이 `YYYY-MM-DD` 형식의 실제 날짜가 아니면 `BIRTH_DATE_INVALID`로 그 회원만 보류한다. 잘못된 값을 누락으로 바꾸지 않는다.

| 이관 원본의 이름 | 이관 원본의 생년월일 | 지자체 명단 등록·가입 확정에서 일치해야 하는 값 |
|---|---|---|
| 있음 | 있음 | 전화번호·이름·생년월일 |
| 없음 | 있음 | 전화번호·생년월일 |
| 있음 | 없음 | 전화번호·이름 |
| 없음 | 없음 | 자동 연결 금지. API-ACC-62에서 고객센터 PASS 확인 대기로 분류 |

- 사전 검사는 회원별 원본 대조값을 기관·확정본 버전·원천 회원 참조에 연결한다. 등록 때 선택 항목의 유무까지 확인하며 원본 대조값이나 본인 대조값을 주고받지 않는다. 응답은 검사 상태와 문제가 있는 원천 회원 참조·사유만 담는다.
- 확정 명단은 기존 기관이 이전을 거부한 회원만 뺀 전원이다(Integration D-ITG-47). 지자체별 자동·동의 선택과 `migrationMode`는 없앴다. 0명이면 호출하지 않는다. 정정본은 재검사하고 이미 등록한 건은 유지한다.
- 전송 참조만 틀린 경우에는 [API-ACC-62 정정 사례](#acc-correction-cases)의 미등록·직전 오류·동일 판·원본 불변 검증을 모두 거쳐 기존 `DONE`을 사용한다. 기관이 원본을 바꾸면 새 판으로 기관 전체를 검사한다.
- integration은 검사 결과에 포함된 회원을 등록 전에 보류한다. 사유 대응은 `DUPLICATE` → `PHONE_DUPLICATE`, `INVALID` → `PHONE_INVALID`, `BIRTH_DATE_INVALID` → `BIRTH_DATE_INVALID`(안), `CONFLICT` → `OWNER_CONFLICT`다. 이 회원은 API-ACC-62 묶음에서 빼며 등록 결과를 임의로 기록하지 않는다.
- 최초 검사에서 기관과 이관 번호를 해당 지역에 연결한다. 인수 0건인 범위도 API-ACC-77에서 식별한다.
- 보관 만료 시각은 받지 않는다. account가 그 지자체의 서비스 개시 시각(EV-TNT-02 활성 적용 확정의 `appliedAt`)에 [API-ACC-96](#api-acc-96)으로 받은 원천 회원별 1년 또는 3년을 더한다(D-ACC-67). 최초 요청의 응답 유실·검사 중에는 같은 본문으로 다시 요청한다. 검사 완료 후에는 [동일 요청 재확인](#acc-precheck-replay) 기준을 적용한다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Internal-Service | string | Y | 호출자 | `integration` |
| header | X-Internal-Token | string | Y | 내부 인증 | 공통 규격 3장 |
| header | X-Tenant-ID | string | Y | 원래 지자체 번호 | 3자리. 본문의 범위와 대조 |
| body | legacyOrgId | string | Y | 기존 기관 식별값 | 40자 이하 |
| body | serviceName | string | Y | 기존 서비스명 | 100자 이하 |
| body | closureRef | string | Y | 확정 명단 참조 번호(거부 마감일의 확정 명단 또는 종료 시점 최종 자료) | 40자 이하 |
| body | closureConfirmedAt | string | Y | 그 명단을 확정한 시각 | ISO 8601 |
| body | sourceVersion | string | Y | 확정본 버전 | 40자 이하 |
| body | migrationRef | string | Y | 이관 번호 | 40자 이하 |
| body | sourceSystemIds[] | array | Y | 이 기관의 모든 원천 시스템 식별값 | 각 40자 이하. 1개 이상 |
| body | memberDataRef | string | Y | account만 읽는 회원 자료 참조(확정본 전체) | 200자 이하 |

`memberDataRef`는 API-ACC-61·62 모두 이관 원본 버킷 하나에서 지자체 번호 아래의 account 전용 자료를 가리킨다. integration은 참조와 처리 결과만 보관하고 전화번호·이름·생년월일 원문은 중앙 account만 읽는다. 자료 준비 작업은 S3 목록 조회 없이 게시 기록으로 완료 목록을 다시 알린다. integration은 세 항목의 원문을 읽거나 저장하거나 화면에 표시하지 않는다. 버킷 이름은 배포 설정으로 받는다. 아래 세 경로는 [Integration의 이관 원본 게시와 조회](../integration/Integration_API명세서.md#itg-s3-input)을 따른 예시다.

- **기관 전체 사전 검사** · 설정한 버킷, `X-Tenant-ID`에 해당하는 `{tenantId}/account/members/` 경로와 목록 형식을 확인한다. 경로의 `ORG01`에서 기관을 추정하지 않는다. 전용 목록의 `legacyOrgId`·`sourceVersion`·원천 시스템 목록을 요청과 대조한다.
- **원천 회원 대조** · 목록의 (`sourceSystemId`, `legacyMemberId`, `issueSeq`)마다 같은 묶음의 회원별 객체 키와 내용 확인값을 하나씩 대조한다. 객체 안의 원천 회원도 일치해야 한다. 중복·누락이나 판 불일치가 있으면 검사를 완료하지 않는다.

<a id="acc-precheck-replay"></a>

**검사 완료 후 동일 요청 재확인**

- account는 `X-Tenant-ID`와 요청 본문 전체로 [사전 검사 요청 대조값](Account_ERD.md#acc-precheck-storage)을 만든다. `sourceSystemIds`는 정렬해 대조한다. `migration_check.request_hash`는 내부 저장값이며 요청·응답에 넣지 않는다.
- 같은 지역·기관·판에 `DONE`과 대조값이 있으면 요청을 먼저 대조한다. 해당 지역의 준비 상태와 운영 종료 여부를 확인한 뒤에만 결과를 반환한다. 회원별 대조 행이 모두 남아 있고 목록을 읽을 수 있으면 원천 회원 집합과 각 객체 참조·내용 확인값도 검사 당시 기록과 비교한다. 요청이나 목록이 달라지면 409 `ACC_MIGRATION_SCOPE_MISMATCH`로 거절하고 기존 결과를 유지한다.
- **회원 대조값 파기 뒤 재확인(연동안)** · 요청 범위와 요청 대조값을 먼저 확인한다. 파기 표시와 보류 명단은 같은 시점의 자료로 읽는다. 같은 요청이라도 종료한 회원의 대조 행을 하나라도 지운 판은 목록 유무와 관계없이 409 `ACC_MIGRATION_REPLAY_PURGED`로 답한다. 남은 행만으로 `DONE`이나 빈 보류 명단을 돌려주지 않는다. 파기한 회원의 원본을 다시 읽거나 대조값을 복원하지 않는다. 검사 판의 기존 완료 상태와 다른 회원의 등록·기간 반영 근거는 유지한다.
- integration은 이 409에 같은 판을 자동 재시도하지 않는다. 이미 확정한 검사 번호·판과 보류 결과는 유지한다. 확정 결과가 없으면 해당 판에 의존하는 신규 등록과 원본 파기를 보류하고 운영 확인을 요청한다. 기존 요청의 결과는 [API-ACC-62](#api-acc-62)에서 재확인한다.
- 요청과 모든 회원의 참조 대조값이 있고 같은 요청이면 회원 파일을 다시 읽지 않는다. 목록까지 파기했어도 저장된 `checkId`·`DONE`·`sourceVersion`과 보류 회원·사유(`duplicates[]`)를 반환한다. 종전 검사의 요청 대조값이나 회원별 참조 대조값이 하나라도 없으면 목록과 회원 원본을 모두 다시 검사한다. 회원 집합·객체 참조·내용과 검사 결과가 일치할 때만 비어 있는 값을 채운다. 필요한 자료를 읽을 수 없으면 503 `ACC_MIGRATION_SOURCE_UNAVAILABLE`로 답한다.

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.checkId | string | N | 검사 번호 |
| 200 | data.status | string | N | `DONE` 검사 완료, `CHECKING` 검사 중(같은 본문으로 다시 물음), `FAILED` 검사 실패 |
| 200 | data.sourceVersion | string | N | 검사한 확정본 버전 |
| 200 | data.duplicates[] | array | N | 중복·보류 대상 원천 회원. 없으면 빈 배열 |
| 200 | data.duplicates[].sourceSystemId | string | N | 원천 시스템 식별값 |
| 200 | data.duplicates[].legacyMemberId | string | N | 기존 회원번호 |
| 200 | data.duplicates[].issueSeq | string | Y | 발급 차수. 요청에서 생략했으면 null |
| 200 | data.duplicates[].reason | string | N | `DUPLICATE` 기관 안 전화번호 중복, `INVALID` 전화번호 누락·형식 오류(010이 아닌 번호 포함), `BIRTH_DATE_INVALID`(안) 값이 있는 생년월일의 형식·날짜 오류, `CONFLICT` 원본 소유자 충돌 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 409 | ACC_MIGRATION_REPLAY_PURGED | 회원 대조값 파기로 전체 검사 결과 재현 불가(연동안). 기존 확정 결과 유지 | F-ACC-29 E6 |
| 409 | ACC_MIGRATION_SCOPE_MISMATCH | 요청 지역·기관이 확정본과 다르거나 같은 판에서 검사 요청·회원 목록이 달라짐. 묶음 전체 거절 | F-ACC-29 E2 |
| 409 | ACC_TENANT_ENDED | 그 지자체의 운영 종료를 반영함. 새 검사·등록을 받지 않음 | F-ACC-29 P2 |
| 503 | ACC_MIGRATION_SOURCE_UNAVAILABLE | 자료를 잠시 읽을 수 없거나 이관 조건을 확인할 수 없음 | F-ACC-29 E6 |

```http
POST /internal/account/migrations/prechecks HTTP/1.1
X-Internal-Service: integration
X-Internal-Token: <token>
X-Tenant-ID: 001
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632946
Content-Type: application/json

{
  "legacyOrgId": "ORG_SEOUL_01",
  "serviceName": "따릉이",
  "closureRef": "CLS-2026-0001",
  "closureConfirmedAt": "2026-12-18T00:00:00+09:00",
  "sourceVersion": "v3",
  "migrationRef": "MIG-001-0001",
  "sourceSystemIds": ["SYS_A", "SYS_B"],
  "memberDataRef": "s3://moduta-demo-migration-example01/001/account/members/ORG01/v3/B03/manifest.json"
}
```

```json
{
  "data": {
    "checkId": "0193d4e7-1da0-7fa4-a501-f4c7b1632501",
    "status": "DONE",
    "sourceVersion": "v3",
    "duplicates": [
      { "sourceSystemId": "SYS_A", "legacyMemberId": "000123", "issueSeq": null, "reason": "DUPLICATE" },
      { "sourceSystemId": "SYS_B", "legacyMemberId": "778001", "issueSeq": "2", "reason": "DUPLICATE" },
      { "sourceSystemId": "SYS_B", "legacyMemberId": "778002", "issueSeq": "1", "reason": "BIRTH_DATE_INVALID" }
    ]
  }
}
```

<a id="api-acc-62" name="api-acc-62"></a>

### 3.8 API-ACC-62 이관 회원 등록

- [신규 접수 중지](Account_이관연동.md#acc-intake) 중에도 확정 응답 재생과 기존 요청 재확인·만료 판정은 계속한다. 신규 등록이나 새 정정이 필요한 묶음은 일부만 저장하지 않고 503 `ACC_MIGRATION_SOURCE_UNAVAILABLE`로 답한다. 접수 재개 후 같은 요청으로 다시 보낸다.

- 대조 키 버전이 다르면 [버전 전환](Account_기능명세서.md#acc-key-rotation) 후 비교한다. 키·원문 확인 불가는 이름·생년월일 불일치나 정정 요청 사유가 아니다. 해당 회원은 `HELD / SOURCE_UNAVAILABLE`, 묶음 전체 불가는 503 `ACC_MIGRATION_SOURCE_UNAVAILABLE`로 답한다. 이전에 확정한 회원 결과를 덮어쓰지 않는다.

- POST `/internal/account/migrations/members` · F-ACC-29 이관 회원 일괄 등록(회원별 판정 1~6, P1, E8~E10) · R-ACC-13·14·15 · D-ACC-45·49·51·62·63·66·78·82·84·95, 공통 설계 10.4
- 호출은 지역 integration(F-ITG-09, 재시도는 F-ITG-15 미처리 작업 점검과 자동 복구)에서 한 번에 최대 500명씩 한다. 응답이 없거나 `LINKED` 응답에 회원 번호가 빠진 회원만 같은 계정 요청 번호·같은 내용으로 다시 보낸다(F-ACC-29 E5). 운영 종료가 확정되면 다시 보내지 않고 API-ACC-63으로 넘긴다.
- `Idempotency-Key`는 전송 묶음에 붙인다. 통신 실패로 **같은 전송**을 다시 시도하면 키와 본문을 유지하고, 확정 응답은 그대로 반환한다. `DATA_REF_MISMATCH`·`REQUEST_CHANGED`와 이름·생년월일 불일치는 해당 전송의 오류로 확정한다. 일시 장애 등 재판정이 필요한 회원이 섞인 묶음은 고정하지 않는다. 같은 키로 본문을 바꾸면 409 `ACC_KEY_CONFLICT`다.
- **최신 상태 재확인**(통지 누락, 본인 조회, 미로그인 자료 파기 직전)과 일부 회원만 다시 묶는 전송에는 매번 새 키를 쓴다. 회원별 `accountRequestId`·원천 회원 참조·등록 내용은 유지한다. 최초 접수 결과를 보존하고 현재 소유자·대기 여부·완료 시각·보류·종료를 저장 기록에서 확인한다. 같은 등록을 다시 만들거나 완료 통지를 재발행하지 않는다. 저장 결과를 재확인할 때도 최초 `memberDataRef`를 그대로 보낸다. account는 사전 검사 때 저장한 객체 참조 해시로 대조한다. 다른 객체를 가리키면 S3 원문 파기 뒤에도 `HELD / DATA_REF_MISMATCH`로 답하고 최초 결과는 유지한다.
- **종료 요청 대조** · 등록 범위와 원천 회원, 회원 자료 참조가 검증된 회원별 보류·거절도 요청 번호와 대조 근거를 남긴다. 대조할 수 없는 입력으로 기존 요청을 덮어쓰지 않는다. 회원 자료 참조 해시를 기록하지 않던 종전 건은 종료한 범위와 원천만 확인하며 등록을 재개하지 않는다. 새 묶음 키로 확인하면 API-ACC-93의 기관 제외·철회는 `CLOSED / ORG_EXCLUDED`, 보관 만료는 자체 종료와 동일하게 `CLOSED / MIGRATION_CLOSED`로 답한다.
- **회원별 참조 검증** · 등록·재판정 때 `memberDataRef`가 사전 검사한 원천 회원의 객체와 일치해야 한다. 아래 예시의 `000124`와 `000125`가 같은 판에서 참조만 맞바꾸면 두 건 모두 `HELD / DATA_REF_MISMATCH`다. 계정을 생성하거나 연결하지 않는다. 원천 회원은 일치하지만 검사한 내용이 달라졌다면 `CHECK_MISMATCH`다.
- 회원마다 따로 판정하고, 모든 결과에 이번 계정 요청 번호와 원천 회원 참조를 그대로 돌려준다(발급 차수 생략 여부 포함). integration은 순서에 관계없이 두 값으로 대조한다. 같은 원천 회원·소유자·내용이면 요청 번호가 달라도 처음 결과에 연결한다. 이름·생년월일을 계정에 복사하거나 기존 비밀번호를 받지 않는다.
- **기간 미수신** · [API-ACC-96 이관 회원 보관 기간 일괄 반영](#api-acc-96)은 이 API의 요청 본문·최초 결과를 바꾸지 않는다. 기간 확인 전 일치 건은 `WAITING`으로 접수하고 PASS 등 기존 보류 사유는 유지한다. 기간 수신 후 저장 자료로 다시 대조한다. 연결 시각이 회원별 만료 시각과 같거나 늦으면 연결하지 않는다. 기간 미수신 건은 기존 등록 번호로 재확인하고 기간을 임의로 정하지 않는다.
- **신규 등록** · 지자체가 추가되어 검사한 명단을 받을 때마다 원천과 내용을 확인하고 전화번호·이름·생년월일을 `migration_source`에 암호화한다. 신규 계정이나 전화번호 점유를 만들지 않는다. 기간을 수신했고 정상 회원의 인증 번호와 원천에 있는 이름·생년월일이 모두 일치하면 `LINKED`로 연결하고 EV-ACC-11을 남긴다. 보관 기한이 지나거나 종료된 건은 제외한다.
- **가입 대기** · 같은 번호의 정상 회원이 없거나 가입 중이면 `WAITING`으로 접수한다. 회원 번호는 null이다. 접수가 끝났으므로 신규 등록 요청을 재전송하지 않는다. 가입 확정 시 지역별 원천을 개별 판정한다. 대기에서 연결되면 EV-ACC-12에 최초 회원 번호를 담는다. 새 묶음 키로 재확인하면 `LINKED`, 회원 번호, 대기 false, 최초 연결 시각을 돌려준다.
- **가입 대기 최초 접수 시각** · `firstAcceptedAt`은 해당 원천의 최초 `WAITING` 요청을 account가 저장한 시각이다. 최초 응답에서 `firstRequestId`가 null이어도 해당 시각은 반환한다. 같은 요청의 재시도, 새 묶음 키 재확인, 중복 요청과 기간 정정으로 바꾸지 않는다. 대기 뒤 보류·연결·종료도 최초 대기 근거가 있으면 원래 시각을 반환한다. 처음부터 직접 연결·PASS 보류·미등록 거절 등 가입 대기를 거치지 않았거나 최초 근거를 확인할 수 없으면 null이다. 요청 범위·원천 참조가 불일치하면 노출하지 않는다.
- **가입 대기 재대조** · integration은 최초 `WAITING` 접수 시각(`firstAcceptedAt`)부터 24시간 이상 지난 미연결 대기 건을 [기존 일일 점검](../integration/Integration_API명세서.md#itg-signup-hold)에서 재확인한다. 결과가 `WAITING`이거나 가입 확정 때 원천을 확인하지 못해 `HELD / SOURCE_UNAVAILABLE`이면 가입 대기를 유지하고 다음 대조에서 다시 확인한다. 그 밖의 보류·연결·종료 건은 제외한다. 회원별 `accountRequestId`와 입력 내용은 유지하고 새 `Idempotency-Key`를 쓴다. `firstLoginCompletedAt`은 연결 완료 시각이고 보관 기한의 기준은 지자체 최초 개시 시각이다. 미확인 시각을 응답 수신 시각으로 채우지 않는다.
- **가입 대기 뒤 불일치** · 가입 확정 또는 일시 장애 복구 후 대조에서 불일치가 확정되면 [EV-ACC-14](#ev-acc-14)를 보낸다. 재확인 응답은 `HELD`와 해당 사유, 최초 접수 번호 `firstRequestId`를 담는다. 회원 번호·대기 여부·완료 시각은 null이다. 미등록 불일치 정정 대상에서 제외한다. 새 판으로 정정할 때는 [권리자 증빙과 본인 대조](#acc-correction-cases)를 모두 확인한다.
- **전화번호만 있는 경우** · 가입 순서와 관계없이 `HELD / PASS_REQUIRED`다. 고객센터가 PASS 본인확인과 원천의 권리 확인을 마치고 서명 증빙을 전달하고 기간 수신·기한 내 조건을 충족하면 account가 직접 검증하고 해당 요청과 정상 회원만 연결한다. integration은 [EV-ACC-12](#ev-acc-12)로 연결을 확인한다. API-ACC-62로 전화번호 단독 보류를 해제하지 않는다. 문자 인증이나 이름·생년월일 자가 입력으로도 해제하지 않는다. 확인 전에는 회원 번호·권리 자료·완료 통지를 제공하지 않는다.
- **대조 실패** · 원천에 있는 이름이나 생년월일이 다르면 각각 `NAME_MISMATCH`·`BIRTH_DATE_MISMATCH`로 해당 건만 보류한다. 이름이 우선이다. 기존 회원에게 대조에 필요한 값이 없으면 `IDENTITY_INCOMPLETE`다. 종전 첫 로그인 전 계정에는 새 건을 덧붙이지 않는다.
- `CHECK_MISMATCH`는 integration이 원본 정정이 필요하다고 확인할 때까지 EV-ITG-01 발송에서 제외한다.
- **미등록 불일치 정정** · `HELD / NAME_MISMATCH` 또는 `HELD / BIRTH_DATE_MISMATCH`로 미등록된 회원은 새 판의 기관 전체 사전 검사를 통과한 뒤 새 `accountRequestId`로 요청한다. 같은 지자체·이관 번호·원천 회원의 직전 보류 요청 번호를 `previousRequestId`에 담고, 새 판의 `memberDataRef`를 보낸다. 이전 원본은 다시 읽지 않는다. 다시 보류되면 다음 정정은 직전 정정 요청 번호를 참조한다. 이미 연결된 건의 정정은 아래 등록 뒤 불일치 정정을 따른다.
- **접수 후 만료** · 기한이 지난 미연결 대기·보류 건은 재확인할 때 기존 요청을 닫는다. 같은 지자체·이관 번호·원천·검사 판·회원 참조·직전 요청에 새 요청 번호만 보낸 경우도 새 행을 만들지 않고 `CLOSED / MIGRATION_CLOSED`로 답한다. 새 번호로 가입 당시 일시 보류를 재판정하지 않는다. 기한 내 연결된 건은 기존 결과를 유지한다.
- **등록 전 만료** · 사전 검사 뒤 등록 전에 수신한 회원별 기한 또는 기관 최장 기한에 도달했으면 요청 범위와 회원별 참조를 대조한 뒤 회원 파일을 읽지 않고 `CLOSED / MIGRATION_CLOSED`를 반환한다. 원본 파기 뒤에도 같은 요청 번호·내용과 새 묶음 키로 재확인하면 같은 종료 결과를 받는다.
- **권리 자료** · 지자체 서비스 개시와 정상 회원 연결이 모두 확인된 건만 전송한다. `WAITING`·`HELD`이면 보관하고, 누락된 통지는 API-ACC-94로 요청 번호를 찾은 뒤 새 묶음 키로 재확인한다. 탈퇴·운영 종료 여부도 확인한다.
- integration은 지자체 개시 뒤 3년 만료로 **첫 로그인 대기 자료를 파기하기 직전**에 새 키로 재확인한다. account는 계정 잠금 뒤 소유자와 등록 상태를 다시 읽는다. 대기했던 건의 `firstLoginCompletedAt`이 만료 시각보다 이르면 기한 내 완료다. 두 시각이 같거나 완료가 더 늦으면 기한 내 완료가 아니다. 통지 수신·재확인 시각을 쓰지 않는다. 이전 버전의 통지 번호만 있고 완료 시각이 없으면 null로 답하고 기한 판정을 보류한다. 종료 건은 종료 사유를 따르고, 무응답·보류·참조 불일치나 완료 근거 누락을 미로그인으로 간주하지 않는다. 처음부터 정상 계정에 직접 연결된 건과 기한 내에 불일치를 정정해 정상 계정 연결로 재확인된 건은 이 파기 대상에서 제외한다. 이 확인으로 기한을 연장하거나 권리 전송을 자동 승인하지 않는다.
- 1년 만료 건은 일일 점검에서 [API-ACC-93](#api-acc-93)으로 만료 종료를 확인한다. 등록 결과가 불분명하면 위와 같이 새 묶음 키로 이 API를 재확인한다. 기한 내에 완료된 건은 통지 지연과 무관하게 유지한다.
- 회원이 번호 변경·계정 복구로 첫 로그인 전 계정의 이관 건을 넘겨받으면(F-ACC-32 A3·F-ACC-33, D-ACC-72, API-ACC-82·83·91) 같은 요청의 재확인에 `result`는 처음 값 그대로(`CREATED` 또는 `LINKED`), `userId`는 넘겨받은 회원 번호, `isFirstLoginPending = false`와 넘겨받기 확정 시각으로 답한다. integration은 그 건이 아직 첫 로그인 대기이면 저장한 회원 번호를 응답의 `userId`로 바꾸고 이어 간다. 닫은 계정의 회원 번호는 응답에 담지 않는다.
- [종전 첫 로그인 뒤 최초 기간](#acc-late-retention)이 도착하기 전에는 해당 원천의 대기를 유지한다. 등록 재확인으로 보관 기간을 저장하지 않는다. 재대조에서 불일치한 건도 아래 부분 보류 형식으로 회신한다.
- **등록 뒤 부분 보류**(D-ACC-84) · 첫 로그인 때 일부만 일치해 정상 전환한 경우 불일치 건의 재확인에는 `HELD`와 `NAME_MISMATCH` 또는 `BIRTH_DATE_MISMATCH`를 답한다. 최초 성공 요청 번호를 `firstRequestId`에 담아 미등록 보류와 구분한다. 보류 중에는 원천 자료를 본인 조회와 권리 전송에서 제외한다. `userId`, `isFirstLoginPending`, `firstLoginCompletedAt`은 null이다.
- **등록 뒤 불일치 정정** · 기관 정정본의 전체 사전 검사를 다시 마친 뒤 새 `accountRequestId`를 발급하고 직전 성공 요청 번호를 `previousRequestId`에 담는다. 이전 등록 성공 요청과 같은 원천·소유자를 확인하고 정정한 자료가 현재 프로필과 일치해야만 보류를 푼다. 원 요청의 최초 생성·연결 결과를 보존하고 새 요청의 대조 근거를 사용한다. 종료·만료된 건은 정정으로 재개하지 않는다. 같은 정정본을 다른 요청 번호로 보내도 최초 결과와 현재 상태를 돌려주고 보류 해제를 반복하지 않는다. 새 계정을 만들거나 다른 회원에게 옮기지 않는다. 같은 거래에서 [EV-ACC-13](#ev-acc-13) `RELEASED`를 남긴다. 정상 계정이면 직접 연결과 같이 재확인에 최초 결과와 현재 `userId`, `isFirstLoginPending = false`, `firstLoginCompletedAt = null`을 답한다. 과거 EV-ACC-12나 완료 시각은 만들지 않는다.
- **종전 번호 보류**(F-ACC-29 E9) · 이전 정책으로 번호가 분리된 경우에만 재확인에 `HELD / PHONE_INVALID`로 답한다. 원본 정정 뒤의 요청(`previousRequestId`)은 새 계정을 만들지 않고 같은 계정에 새 번호와 해당 대조값을 등록한 뒤 처음 요청 번호(`firstRequestId`)와 함께 처음 결과(`CREATED` 또는 `LINKED`)를 그대로 답한다.
- 접수와 함께 원천 지역과 계정 요청 번호를 저장해 둔다. 탈퇴 확정 시 연결 건과 본인 일치 미연결 보류·대기 건의 요청 번호로 [EV-ACC-04](#ev-acc-04)의 지역별 통지를 만든다. 탈퇴로 닫힌 원천은 새 묶음 키로 확인하면 `CLOSED / WITHDRAWN`과 회원 번호·완료 시각 null을 반환한다. 확정 응답을 저장한 묶음만 같은 키로 최초 응답을 유지한다. 재가입·정정으로 다시 연결하지 않는다.

<a id="acc-source-disposal"></a>

**Account 전용 S3 회원 원본 파기**([#92](https://github.com/MoDuTa/backend/issues/92), F-ACC-29 E5·E6)

integration은 [API-ACC-61](#api-acc-61)의 `DONE`과 해당 판의 `sourceVersion` 일치를 먼저 확인한다. 등록 대상은 API-ACC-62의 `accountRequestId`와 원천 회원 참조를 요청과 대조하고 회원별 결과를 저장한다. 별도 완료 통지 없이 아래 기준으로 판단한다. 사전 검사 완료만으로 등록 대상의 원본을 지우지 않는다.

| 확인한 결과 | 해당 회원의 S3 원본 처리 |
|---|---|
| `LINKED`, 종전 `CREATED`, `CLOSED` | 결과 대조가 끝나면 즉시 파기한다. 연결·생성 성공은 회원 번호까지 확인한다. |
| `WAITING`, `HELD / PASS_REQUIRED` | 회원 번호가 없어도 누락이 아니다. account가 대조 자료를 저장했으므로 결과 대조 직후 파기한다. 가입이나 고객센터 확인을 기다리지 않는다. |
| 종전 `HELD / JOINING`, `HELD / WITHDRAWING`, `HELD / SOURCE_UNAVAILABLE` | 같은 원문으로 다시 판정할 회원의 객체와 필요한 대조 근거만 승인 기한 안에서 유지한다. 재판정 결과에 이 기준을 다시 적용한다. |
| 무응답·503·결과 누락·성공에 필요한 회원 번호 누락 | 미확인 범위만 유지한다. 기존 요청 번호와 내용으로 재확인한 뒤 회원별 결과를 따른다. 등록 응답만 유실된 경우 account는 S3 원문을 다시 읽지 않는다. |
| 사전 검사에서 등록 제외 또는 등록 시 불일치·거절 | 정정본으로 재개할 건은 정정 필요가 확인되면 이전 원본을 즉시 파기한다. 새 판으로 기관 전체를 다시 검사한다. 사전 검사에서만 제외된 회원은 `previousRequestId`를 보내지 않는다. |
| 참조·대조값 불일치 등 재판정 필요 여부가 불명확한 건 | `HELD`만으로 파기하지 않는다. 승인된 판과 참조를 확인해 같은 원문을 다시 읽어야 하는지 먼저 구분한다. |

이 기준은 S3의 회원별 객체에 적용한다. account의 대조 자료와 integration의 권리 자료는 각각 기존 보관 기준을 따른다. 운영 종료 후 미확정 건은 재전송하지 않고 [API-ACC-63](#api-acc-63)으로 인계한다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Internal-Service | string | Y | 호출자 | `integration` |
| header | X-Internal-Token | string | Y | 내부 인증 | 공통 규격 3장 |
| header | X-Tenant-ID | string | Y | 원래 지자체 번호 | 3자리 |
| header | Idempotency-Key | string | Y | 전송 묶음 키 | 80자 이하. 전송 재시도는 기존 키, 최신 상태 재확인은 새 키 |
| body | legacyOrgId | string | Y | 기존 기관 식별값 | 사전 검사와 같아야 함 |
| body | serviceName | string | Y | 기존 서비스명 | 100자 이하 |
| body | closureRef | string | Y | 확정 명단 참조 번호 | 사전 검사와 같아야 함 |
| body | closureConfirmedAt | string | Y | 그 명단을 확정한 시각 | ISO 8601 |
| body | sourceVersion | string | Y | 검사한 확정본 버전 | 검사 완료한 버전 |
| body | migrationRef | string | Y | 이관 번호 | 40자 이하 |
| body | members[] | array | Y | 등록할 회원 | 1~500명 |
| body | members[].accountRequestId | string | Y | 계정 요청 번호 | 40자 이하. integration 발급 |
| body | members[].previousRequestId | string | N | 정정할 동일 원천의 직전 요청 번호 | 참조 오류는 같은 판에서 Account가 [오류 근거를 남긴 요청 번호](#acc-correction-cases), 기관 정정판은 미등록 보류·가입 대기 뒤 보류된 최초 접수·기존 소유자의 직전 성공 번호. 사전 검사에서만 제외됐다면 생략 |
| body | members[].sourceSystemId | string | Y | 원천 시스템 식별값 | 40자 이하 |
| body | members[].legacyMemberId | string | Y | 기존 회원번호 | 앞자리 0 보존 |
| body | members[].issueSeq | string | N | 발급 차수 | 원천이 회원번호를 재사용하지 않는다고 보장할 때만 생략 |
| body | members[].memberDataRef | string | Y | account만 읽는 그 회원의 자료 참조 | 같은 지역·기관·확정본 버전의 그 회원이어야 함 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.members[].accountRequestId | string | N | 요청의 계정 요청 번호 그대로 |
| 200 | data.members[].sourceSystemId | string | N | 요청의 값 그대로 |
| 200 | data.members[].legacyMemberId | string | N | 요청의 값 그대로 |
| 200 | data.members[].issueSeq | string | Y | 요청의 값 그대로. 생략했으면 null |
| 200 | data.members[].result | string | N | `WAITING` 가입 대기(기간 미수신 포함), `LINKED` 연결, `HELD` 보류, `REJECTED` 거절, `CLOSED` 종료. `CREATED`는 종전 계정 생성 기록 전용 |
| 200 | data.members[].userId | string | Y | 연결한 회원 번호. WAITING·HELD·REJECTED·CLOSED는 null. 종전 CREATED는 당시 회원 번호 유지 |
| 200 | data.members[].isFirstLoginPending | boolean | Y | WAITING은 true, 정상 회원 LINKED는 false, 보류·거절·종료는 null. 종전 계정은 정상 전환 전이거나 해당 건이 보관 기간 미수신으로 완료에서 제외됐으면 true. 다른 지역의 완료로 대기를 풀지 않음 |
| 200 | data.members[].firstLoginCompletedAt | string | Y | ISO 8601. 첫 로그인 대기를 마친 건의 최초 EV-ACC-12 `completedAt`. 가입 완료·고객센터 확인으로 연결하거나 종전 정상 전환 또는 번호 변경으로 넘겨받기를 확정한 시각이다. 대기 중, 정상 계정에 직접 연결된 건(등록 뒤 불일치 정정 포함, 대기 false), 보류·거절·종료, 과거 완료 시각 미상은 null |
| 200 | data.members[].firstAcceptedAt | string | Y | ISO 8601 시간대 포함. 최초 가입 대기 접수 시각. 대기 이력 없음·근거 미확인·요청 불일치 시 null |
| 200 | data.members[].reason | string | Y | 보류·거절·종료 사유(아래 표) |
| 200 | data.members[].firstRequestId | string | Y | 같은 원천 회원의 최초 접수 요청 번호. 가입 대기 뒤 보류와 종전 등록 뒤 보류 중에는 이번 번호와 같아도 반환한다. 미등록 보류는 null. 가입 대기 뒤 첫 연결은 최초 대기 번호를 유지한다. 기존 소유자의 정정이 끝난 건은 최초 등록 성공 번호를 유지한다. 그 밖에는 이번 번호와 다를 때만 반환 |

| `result` | `reason` | 뜻 | 예외 흐름 |
|---|---|---|---|
| HELD | PASS_REQUIRED | 전화번호만 제공됨. 고객센터 PASS 확인 전까지 자동 연결·권리 전송 금지 | F-ACC-29 A2 |
| REJECTED | PHONE_INVALID | 전화번호 누락·형식 오류·길이 초과. 정정 근거 확인 뒤 새 계정 요청 번호로 재개 | F-ACC-29 E1 |
| HELD | SOURCE_UNCLEAR | 원천 시스템 식별값이나 필수 발급 차수가 불명확 | F-ACC-29 E2 |
| HELD | DATA_REF_MISMATCH | 회원 자료 참조의 범위가 다르거나 같은 판의 다른 회원 객체를 가리킴 | F-ACC-29 E2 |
| HELD | CHECK_MISMATCH | 사전 검사 때의 대조값과 다름. 정정 필요 여부 확인 전 알림 제외 | F-ACC-29 E2 |
| HELD | REQUEST_CHANGED | 요청 번호 재사용, 직전 오류·보류·성공 번호 불일치 또는 가입 대기 뒤 권리자 증빙·본인 대조 미충족. 기존 결과는 유지한다. 객체 참조 불일치는 `DATA_REF_MISMATCH` | F-ACC-29 E2·E8·E10 |
| HELD | OWNER_CONFLICT | 원본 소유자 충돌 | F-ACC-29 E2 |
| HELD | NAME_MISMATCH | 같은 전화번호에서 비교한 이름이 다름. 이름과 생년월일이 모두 다르면 이 사유가 우선 | F-ACC-29 E8·E10 |
| HELD | BIRTH_DATE_MISMATCH | 비교한 생년월일이 다름(연동안) | F-ACC-29 E8·E10 |
| HELD | BIRTH_DATE_INVALID | 값이 있으나 형식이나 날짜가 잘못됨. 해당 회원만 보류(연동안) | F-ACC-29 E1 |
| HELD | IDENTITY_INCOMPLETE | 기관 자료에는 생년월일이 있지만 정상 계정에서 확인할 수 없음. 보완 대기(연동안) | F-ACC-29 E8 |
| HELD | PHONE_INVALID | 이전에 번호가 분리된 보류 건의 재확인에만 사용. 신규 가입·번호 변경·복구 거절로 새로 보류하지 않음. 원본 정정 뒤 새 계정 요청 번호로 재개 | F-ACC-29 E9 |
| HELD | PHONE_DUPLICATE | 기관 안 전화번호 중복 | F-ACC-29 E2 |
| HELD | JOINING | 종전 가입 처리 중 보류 결과. 새 명단은 WAITING으로 접수 | F-ACC-29 E3 |
| HELD | WITHDRAWING | 탈퇴 처리 중. 원복되면 재개, 확정되면 `CLOSED` | F-ACC-29 E4 |
| HELD | SOURCE_UNAVAILABLE | 자료를 읽거나 해당 회원의 대조 키를 검증할 수 없음 | F-ACC-29 E6 |
| CLOSED | WITHDRAWN | 탈퇴 확정으로 닫힘. 늦게 온 요청에도 새로 만들거나 연결하지 않음 | F-ACC-29 E4 |
| CLOSED | ORG_EXCLUDED | 등록한 뒤 기존 서비스 종료 전에 거부·철회·탈퇴하거나 모두타 개시 뒤 첫 로그인 전에 철회해 종료 요청(API-ACC-93)으로 닫힘 | F-ACC-29 A1 |
| CLOSED | MIGRATION_CLOSED | 보관 만료(`RETENTION_EXPIRED` 자체 종료·요청 종료, 정상 전환·넘겨받기 때 만료로 제외한 건 포함)나 지자체 운영 종료(D-ACC-73) 등으로 이관을 닫음 | F-ACC-29 E6 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 409 | ACC_PRECHECK_REQUIRED | 그 기관·확정본 버전의 사전 검사가 끝나지 않았거나 버전이 다름 | F-ACC-29 0. 사전 검사 |
| 409 | ACC_MIGRATION_SCOPE_MISMATCH | 요청 지역·기관과 확정본의 공통 범위가 다름. 묶음 전체 거절 | F-ACC-29 E2 |
| 400 | ACC_BATCH_LIMIT_EXCEEDED | 한 번에 500명 초과 | 입력 검증 |
| 409 | ACC_KEY_CONFLICT | 같은 묶음 키에 다른 본문 | 공통 규격 3장 |
| 409 | ACC_TENANT_ENDED | 그 지자체의 운영 종료를 반영함. 등록을 실행하지 않음 | F-ACC-29 P2 |
| 503 | ACC_MIGRATION_SOURCE_UNAVAILABLE | 묶음 전체의 자료 또는 대조 키를 확인할 수 없음 | F-ACC-29 E6 |

```http
POST /internal/account/migrations/members HTTP/1.1
X-Internal-Service: integration
X-Internal-Token: <token>
X-Tenant-ID: 001
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632947
Idempotency-Key: MIG-001-0001:batch-0001
Content-Type: application/json

{
  "legacyOrgId": "ORG_SEOUL_01",
  "serviceName": "따릉이",
  "closureRef": "CLS-2026-0001",
  "closureConfirmedAt": "2026-12-18T00:00:00+09:00",
  "sourceVersion": "v3",
  "migrationRef": "MIG-001-0001",
  "members": [
    {
      "accountRequestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632601",
      "sourceSystemId": "SYS_A",
      "legacyMemberId": "000124",
      "memberDataRef": "s3://moduta-demo-migration-example01/001/account/members/ORG01/v3/B03/records/8db7419f-2830-471f-8e54-9a6424dd27af.json"
    },
    {
      "accountRequestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632602",
      "sourceSystemId": "SYS_A",
      "legacyMemberId": "000125",
      "memberDataRef": "s3://moduta-demo-migration-example01/001/account/members/ORG01/v3/B03/records/90b412ab-b74f-45cd-b1b2-75cdd72ee9ff.json"
    }
  ]
}
```

```json
{
  "data": {
    "members": [
      {
        "accountRequestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632601",
        "sourceSystemId": "SYS_A",
        "legacyMemberId": "000124",
        "issueSeq": null,
        "result": "WAITING",
        "userId": null,
        "isFirstLoginPending": true,
        "firstLoginCompletedAt": null,
        "firstAcceptedAt": "2026-12-29T03:00:00+09:00",
        "reason": null,
        "firstRequestId": null
      },
      {
        "accountRequestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632602",
        "sourceSystemId": "SYS_A",
        "legacyMemberId": "000125",
        "issueSeq": null,
        "result": "HELD",
        "userId": null,
        "isFirstLoginPending": null,
        "firstLoginCompletedAt": null,
        "firstAcceptedAt": null,
        "reason": "BIRTH_DATE_MISMATCH",
        "firstRequestId": null
      }
    ]
  }
}
```

같은 회원이 가입하여 연결된 뒤 새 묶음 키로 재확인한 응답 예시

```json
{
  "data": {
    "members": [
      {
        "accountRequestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632601",
        "sourceSystemId": "SYS_A",
        "legacyMemberId": "000124",
        "issueSeq": null,
        "result": "LINKED",
        "userId": "0193d4e7-1da0-7fa4-a501-f4c7b1632003",
        "isFirstLoginPending": false,
        "firstLoginCompletedAt": "2027-01-04T09:12:00+09:00",
        "reason": null,
        "firstRequestId": null
      }
    ]
  }
}
```

종전 첫 로그인 전 계정에서 이 건만 불일치한 경우의 재확인 예시

```json
{
  "data": {
    "members": [
      {
        "accountRequestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632603",
        "sourceSystemId": "SYS_A",
        "legacyMemberId": "000126",
        "issueSeq": null,
        "result": "HELD",
        "userId": null,
        "isFirstLoginPending": null,
        "firstLoginCompletedAt": null,
        "reason": "BIRTH_DATE_MISMATCH",
        "firstRequestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632603"
      }
    ]
  }
}
```

<a id="acc-correction-cases" name="acc-correction-cases"></a>

#### 등록 재시도와 정정 사례

**전송 구분** · F-ACC-29 이관 회원 일괄 등록 E1·E2·E5·E8·E10. 아래는 Account의 판정 기준이다. Integration의 전송 이력과 통지 대조는 아래 검토 항목을 따른다.

| 목적 | 묶음 키 | `accountRequestId` / `previousRequestId` | API-ACC-61 이관 회원 사전 검사 |
|---|---|---|---|
| 같은 묶음의 응답 유실 | 그대로 | 둘 다 그대로. 생략 여부와 배열 순서까지 본문 유지 | 기존 판 유지. 미완료·버전 불일치면 검사부터 확인 |
| 일부만 다시 전송하거나 최신 상태 확인 | 새 키 | 각 요청의 두 번호와 원천·판·참조 그대로 | 저장 결과 확인에는 재검사·이전 객체 불필요 |
| 같은 판에서 전송한 참조만 정정 | 새 키 | 새 번호 / 해당 회원의 참조 오류 근거가 남은 번호. 정정 요청의 참조가 또 틀려도 이 번호를 유지 | 아래의 동일 판·미등록 근거가 있을 때만 기존 `DONE` 사용 |
| 기관이 명단·객체·내용을 정정 | 새 키 | 새 번호 / 미등록은 직전 보류·거절 번호, 가입 대기 뒤 보류는 직전 접수 번호, 기존 소유자의 부분 보류는 직전 성공 번호 | 새 판으로 기관 전체 재검사. 사전 검사에서만 제외됐다면 등록 이력이 없으므로 이전 번호 생략 |

**같은 판의 두 회원 참조를 맞바꾼 경우** · 위 등록 예시와 별개로, 같은 지자체 `001`·기관 `ORG_SEOUL_01`·이관 번호 `MIG-001-0001`·검사 판 `v3`에서 시작한다. 위 예시의 `000124` 객체를 A, `000125` 객체를 B로 줄여 쓴다. K는 서로 다른 묶음 키, R은 회원별 요청 번호의 약칭이다. 두 회원 모두 `SYS_A`이고 발급 차수는 생략했다.

| 최초 전송과 이후의 독립된 사례 | API-ACC-62 요청 | 응답과 대조 |
|---|---|---|
| 최초 전송과 같은 본문 재시도 | K1로 R1·`000124`·B, R2·`000125`·A | 둘 다 `HELD / DATA_REF_MISMATCH`. 생성·연결 0건. 다른 회원의 성공 결과는 유지 |
| 같은 키에 참조만 변경 | K1로 R1·`000124`·A, R2·`000125`·B | 묶음 전체 409 `ACC_KEY_CONFLICT` |
| 이전 번호에 다른 내용 전송(금지) | K2로 R1·`000124`·A, R2·`000125`·B | 직전 오류 이력과 대조해 `HELD / REQUEST_CHANGED`. R1·R2는 재사용하지 않는다 |
| 미등록 확인 뒤 정정 | K3로 아래 두 건 전송 | 정상 회원이 없다고 가정하면 둘 다 `WAITING`. 응답 순서와 관계없이 요청 번호·원천 시스템·기존 회원번호·발급 차수가 모두 맞아야 반영 |

**직전 오류 입증** · 다른 회원의 객체를 가리키거나 명단에 없는 참조를 잘못 보낸 경우가 해당한다. 잘못 보낸 경로는 열거나 역조회하지 않는다. 최초 오류는 접수·연결·안내·인수 성공이 아니다. 과거에 오류 근거를 남기지 않은 건은 기록 부재만으로 미등록이나 직전 번호를 입증할 수 없어 자동 정정하지 않는다.

1. Account는 원천과 검사 판을 식별할 수 있는 미등록 `CLEAR` 건에 한해 `migration_receipt`에 지자체·이관 번호·원천·검사 번호·요청 번호와 `HELD / DATA_REF_MISMATCH`를 남긴다. `member_ref_hash`는 검사한 참조이고 `rejected_ref_hash`는 잘못 보낸 참조다. `previousRequestId`로 이 행을 찾아 기관·판·원천과 두 해시를 대조한다. 다른 회원의 번호, 누락된 오류 근거, 이미 정정한 번호는 `HELD / REQUEST_CHANGED`로 막는다.
2. 같은 원천의 다른 접수·등록·종료 근거가 없고 기존 `DONE`의 요청 대조값과 명단 전체의 원천·참조·내용이 일치해야 한다. 새 요청은 검사한 본인 참조만 허용한다. 대조 실패는 `CHECK_MISMATCH`, 원본을 읽을 수 없으면 `SOURCE_UNAVAILABLE`로 보류한다. 원본이 바뀌면 기존 검사 재사용을 중단하고 기관 전체를 새 판으로 검사한다. 파기 등으로 원본 불변을 입증할 수 없으면 같은 판 자동 정정을 보류한다. 이미 등록된 건의 재확인과 새 판의 불일치 정정에는 이전 파일을 요구하지 않는다.
3. 저장 직전에 요청 번호와 원천을 잠그고 직전 오류와 미등록을 재확인한다. 정정이 성립하면 직전 오류를 이력으로 보존하고 새 요청에만 등록 결과를 기록한다. K1의 늦은 응답을 K3의 결과에 적용하지 않는다.

**정정 요청의 참조가 또 틀린 경우** · 아래 K3 성공 예시와 별개로 `000124` 한 명만 본다. 매번 새 묶음 키를 쓴다. R1에서 B를 잘못 보내고 R3(`previousRequestId=R1`)에서도 참조를 잘못 보내면 둘 다 `HELD / DATA_REF_MISMATCH`다. Account는 R3의 오류 근거를 추가하지 않는다. R4로 올바른 A를 보내는 두 경우를 각각 비교하면 다음과 같다.

- `previousRequestId=R1` · R1의 오류 근거로 미등록과 원본 불변을 확인한다. 정상 계정이 없으면 `WAITING`으로 접수한다.
- `previousRequestId=R3` · R3에는 오류 근거가 없어 `HELD / REQUEST_CHANGED`로 답한다.

K3 요청의 `members`와 응답의 `data.members` 예시. 나머지 공통 입력은 K1과 같다.

```json
[
  {"accountRequestId":"R3","previousRequestId":"R1","sourceSystemId":"SYS_A","legacyMemberId":"000124","memberDataRef":"s3://moduta-demo-migration-example01/001/account/members/ORG01/v3/B03/records/8db7419f-2830-471f-8e54-9a6424dd27af.json"},
  {"accountRequestId":"R4","previousRequestId":"R2","sourceSystemId":"SYS_A","legacyMemberId":"000125","memberDataRef":"s3://moduta-demo-migration-example01/001/account/members/ORG01/v3/B03/records/90b412ab-b74f-45cd-b1b2-75cdd72ee9ff.json"}
]
```

```json
[
  {"accountRequestId":"R4","sourceSystemId":"SYS_A","legacyMemberId":"000125","issueSeq":null,"result":"WAITING","userId":null,"isFirstLoginPending":true,"firstAcceptedAt":"2026-12-29T03:10:00+09:00","firstLoginCompletedAt":null,"firstRequestId":null,"reason":null},
  {"accountRequestId":"R3","sourceSystemId":"SYS_A","legacyMemberId":"000124","issueSeq":null,"result":"WAITING","userId":null,"isFirstLoginPending":true,"firstAcceptedAt":"2026-12-29T03:10:00+09:00","firstLoginCompletedAt":null,"firstRequestId":null,"reason":null}
]
```

K3 응답을 잃으면 K3와 같은 본문으로 확정 결과를 받고, 최신 상태는 K4와 같은 회원별 입력으로 확인한다. 신규 접수는 회원별 한 번이고 재시도로 최초 접수 시각·기존 성공 결과를 바꾸거나 연결·통지를 반복하지 않는다.

**기관 정정판의 불일치 사례** · 각 행은 별개 사례다. 같은 지자체·기관·이관 번호에서 원천 회원과 직전 요청을 대조한다. `v4`는 기관 전체 재검사를 통과한 새 판이다. 요청마다 새 묶음 키와 그 판에서 검사한 해당 회원의 참조를 쓴다. U는 기존 정상 회원 번호다.

| 구분 | 최초 요청과 현재 응답 | 정정 요청 → 응답 | 보존할 근거와 통지 |
|---|---|---|---|
| 미등록(E8) | R5·`v3` → `HELD / NAME_MISMATCH`, `firstRequestId=null` | R6·`v4`·`previousRequestId=R5` → 대조 일치·기간 유효 시 `LINKED`, `userId=U`, 대기 false, 완료 시각 null | R5의 최초 결과·사유와 R6의 직전 번호·검사 근거를 보존한다. 직접 연결 알림 EV-ACC-11은 한 번만 남긴다. 다시 불일치하면 다음 판은 R6을 참조한다 |
| 가입 대기 뒤 보류(E8) | R7·`v3` → `WAITING`, 가입 확정 뒤 새 키로 재확인 → `HELD / BIRTH_DATE_MISMATCH`, `firstRequestId=R7` | R8·`v4`·`previousRequestId=R7` → 증빙 또는 본인 대조 부족 시 `HELD / REQUEST_CHANGED`. 둘 다 확인하고 기한 내라면 `LINKED`, `userId=U`, `firstRequestId=R7`, 대기 false, 실제 연결 시각 | R7의 최초 접수 시각은 그대로다. 불일치 확정 시 EV-ACC-14, 최초 연결 시 R8로 EV-ACC-12를 각각 한 번 남긴다 |
| 기존 소유자의 부분 보류(E10, D-ACC-84의 해제 조건) | R9·`v3` 최초 `LINKED` → 첫 로그인 뒤 이 건만 `HELD / NAME_MISMATCH`, `firstRequestId=R9` | R10·`v4`·`previousRequestId=R9` → 같은 소유자 U·직전 성공·현재 프로필이 모두 일치해야 `LINKED`, `firstRequestId=R9`, `userId=U`, 대기 false, 완료 시각 null | 최초 성공·소유자와 정정 이력을 보존한다. 해제 시 EV-ACC-13 `RELEASED` 한 번, EV-ACC-12 소급 발행 없음 |

보류 응답의 `userId`·`isFirstLoginPending`·`firstLoginCompletedAt`은 모두 null이다. `firstRequestId`만으로 두 보류의 소유자를 구분하지 않는다. 이전 S3 객체를 지운 뒤에도 원 요청은 저장한 최초 참조와 판으로 대조하고 정정은 새 판만 읽는다. R6 연결 뒤 원래 R5를 새 키로 재확인하면 현재 구현은 `HELD / REQUEST_CHANGED`를 반환한다. R6의 결과를 R5로 덮어쓰지 않는다. R6 재전송과 새 키 재확인은 같은 연결을 돌려준다. 타 지역·다른 원천·과거 보류 번호로 정정하지 않고, 철회·탈퇴·만료로 닫은 건은 재개하지 않는다. 운영 종료 후 미확정 건은 API-ACC-63으로 인계한다.

**Integration 검토 항목(확인 필요)**

1. [F-ITG-09 이관 대상 회원 계정 등록·연결](../integration/Integration_기능명세서.md#f-itg-09--이관-대상-회원-계정-등록연결)과 [F-ITG-12 회원 이관 예외 확인과 정정 근거 등록](../integration/Integration_기능명세서.md#f-itg-12--회원-이관-예외-확인과-정정-근거-등록)에서 최초 전송·보류 응답과 정정 요청의 연결을 보존하는 방식을 확인한다([Integration #775](https://github.com/MoDuTa/backend/issues/775) 참조). `ITG_MEMBER_CONFLICT`만으로 재개하지 않는다.
2. [F-ITG-15 미처리 작업 점검과 자동 복구](../integration/Integration_기능명세서.md#f-itg-15--미처리-작업-점검과-자동-복구)에서 무응답 재시도와 정정을 분리한다. 원 요청과 정정 요청을 각각 재확인하고 늦은 응답으로 확정 상태를 되돌리지 않는다. 같은 정정판의 중복 요청에도 연결·보류 해제·통지가 늘지 않는지 함께 시험한다.
3. [가입 대기 뒤 보류](../integration/Integration_API명세서.md#itg-signup-hold)는 기관이 확인한 원천 권리자와 고객센터 PASS 확인을 모두 담은 서명 증빙을 사용한다. Account는 지자체·직전 접수 번호·대상 회원·발급 시각·유효기간·일회성을 검증하고 현재 인증 프로필과 정정 원천을 대조한다. 접수 번호·전화번호·PASS만으로 해제하지 않는다. 증빙 전달 절차와 EV-ACC-12의 새 요청 번호를 기존 접수에 연결하는 방식은 함께 확인한다.

<a id="api-acc-63" name="api-acc-63"></a>

### 3.9 API-ACC-63 미확정 계정 등록 인수

- POST `/internal/account/migrations/handovers` · F-ACC-29 이관 회원 일괄 등록(P2 운영 종료 후 중앙 인수) · D-ACC-49, 공통 설계 10.4
- 호출: 지역 integration(Integration F-ITG-11 철거 전 결과 확인). 운영 종료가 확정된 뒤, 이미 보냈지만 결과를 확인하지 못한 계정 등록 건의 근거만 넘긴다. 전화번호·원문·상세 응답은 받지 않는다. 무응답·증빙 누락·충돌·알 수 없는 결과는 인수 미확인으로 남기고 integration이 같은 본문으로 다시 보낸다. 계정 요청 번호 유일 제약이라 다시 받아도 같은 답이다.
- account는 원래 지자체·기관의 이관 기록에서 계정 요청 번호에 연결해 둔 원천 회원 참조를 대조해 인수 시점의 저장 결과와 종료 여부를 고정해 답한다. 새 계정 생성·연결·후속 전송을 하지 않는다. 기록이 없거나 불명·처리 중·참조 불일치면 미확정으로 받아 중앙에서 추적한다. 이용권·대여·마일리지의 저장 결과 조회와는 별개다.
- 요청당 1~100건, 미확정 사유 3종과 가입 대기를 포함한 저장 결과 7종을 사용한다(D-ACC-49). 요청 번호별로 `isTakenOver=true`와 `handoverRef`·`receivedAt`을 함께 확인한다. `storedResult=NONE`이어도 인수는 완료될 수 있다. 계정 등록 성공이나 이관 완료를 뜻하지 않는다. 동일 요청 재전송에는 최초 인수 증빙과 당시 저장 결과를 반환한다. 접수 기록만 있는 중복 요청은 같은 원천·검사 판의 원 등록 결과를 인수 시점에 고정한다. 원천 대조가 어긋나면 연결 성공으로 답하지 않고 미확정으로 추적한다.
- tenant의 검증은 [API-ACC-77](#api-acc-77), 미완료 회원 안내는 [API-ACC-78](#api-acc-78)로 분리한다. API-ACC-21의 개인 안내는 최신 명단 미검증·기한 도달·철회·탈퇴 확정 시 앱에 남은 안내까지 숨긴다. 철거·재전송으로 연장하지 않는다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Internal-Service | string | Y | 호출자 | `integration` |
| header | X-Internal-Token | string | Y | 내부 인증 | 공통 규격 3장 |
| header | X-Tenant-ID | string | Y | 원래 지자체 번호 | 3자리 |
| body | legacyOrgId | string | Y | 기존 기관 식별값 | 40자 이하 |
| body | migrationRef | string | Y | 이관 번호 | 40자 이하 |
| body | items[] | array | Y | 인계할 미확정 건 | 1~100개 |
| body | items[].accountRequestId | string | Y | 계정 요청 번호 | 40자 이하 |
| body | items[].lastCheckedAt | string | Y | 마지막 확인 시각 | ISO 8601 |
| body | items[].unresolvedReason | string | Y | 미확정 사유 | `NO_RESPONSE` 응답 유실, `HELD` 보류 중 종료, `REF_MISMATCH` 참조 불일치 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.items[].accountRequestId | string | N | 계정 요청 번호 |
| 200 | data.items[].isTakenOver | boolean | N | 중앙이 인수했는지 |
| 200 | data.items[].storedResult | string | N | 인수 시점의 결과. `WAITING`, `CREATED`, `LINKED`, `HELD`, `REJECTED`, `CLOSED`, `NONE`(기록 없음. 미확정으로 인수) |
| 200 | data.items[].handoverRef | string | Y | 인수 기록 번호(40자 이하). 인수 시 필수, 미인수 시 null |
| 200 | data.items[].receivedAt | string | Y | 인수 시각. 인수 시 필수, 미인수 시 null |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | ACC_INVALID_REQUEST | 빈 목록, 필수값 누락·형식 오류, 같은 묶음의 계정 요청 번호 중복 | F-ACC-29 P2 |
| 400 | ACC_BATCH_LIMIT_EXCEEDED | 인계 대상 100건 초과 | F-ACC-29 P2 |
| 409 | ACC_TENANT_NOT_ENDED | 그 지자체의 운영 종료가 반영되지 않음. 운영 중에는 API-ACC-62의 재요청을 씀 | F-ACC-29 P2 |
| 409 | ACC_MIGRATION_SCOPE_MISMATCH | 지자체·기관·이관 번호가 이관 기록과 다름 | F-ACC-29 P2 |

```http
POST /internal/account/migrations/handovers HTTP/1.1
X-Internal-Service: integration
X-Internal-Token: <token>
X-Tenant-ID: 001
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632948
Content-Type: application/json

{
  "legacyOrgId": "ORG_SEOUL_01",
  "migrationRef": "MIG-001-0001",
  "items": [
    { "accountRequestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632603", "lastCheckedAt": "2027-03-01T09:00:00+09:00", "unresolvedReason": "NO_RESPONSE" }
  ]
}
```

```json
{
  "data": {
    "items": [
      {
        "accountRequestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632603",
        "isTakenOver": true,
        "storedResult": "NONE",
        "handoverRef": "0193d4e7-1da0-7fa4-a501-f4c7b1632611",
        "receivedAt": "2027-03-01T09:00:02+09:00"
      }
    ]
  }
}
```

<a id="api-acc-64" name="api-acc-64"></a>

### 3.10 API-ACC-64 청구 담당자 상태 목록

- GET `/internal/account/billing-operators` · 기능명세서 0.6 '청구 담당자 상태 목록 제공'(F-ACC-11 관리자 계정 발급·F-ACC-13 관리자 계정 변경의 상태 대조용. 기능 번호 없음) · 공통 설계 10.1
- 호출: billing([Billing F-BIL-21 미결 결제·환불 상태 확인](../billing/Billing_기능명세서.md#f-bil-21--미결-결제환불-상태-확인)의 하루 한 번 대조, D-BIL-46).
- 모든 청구 운영 담당자 계정의 번호·상태·계정 상태 버전을 준다. [EV-ACC-08](#ev-acc-08)을 놓친 경우의 복구용이다. 중지 처리 중이 없는 역할이라 상태는 두 값뿐이다.
- 무응답으로 대조가 끊기면 billing은 받은 계정만 반영한다. 받지 못한 계정은 상태와 배정을 그대로 두고, 이미 차단된 계정의 수동 처리는 계속 막은 채 다음 대조에서 다시 확인한다.
- billing은 더 큰 버전을 받으면 사본을 갱신하고 차단을 푼다. 일일 대조에서 사본과 같은 버전을 받으면 첫 쪽을 요청하기 전에 읽어 둔 사본의 버전과 상태가 그대로일 때만 원본 상태로 맞추고 차단을 푼다. EV-ACC-08에서 사본과 버전이 같고 상태가 다르면 확인 전까지 수동 처리를 막는다.
- 계정 번호 오름차순으로 조회한다. 다음 쪽은 앞 쪽의 마지막 계정 번호 다음부터 시작한다. 빈 목록과 마지막 쪽은 `page.nextCursor`가 null이다. `page.size`는 적용한 쪽 크기다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Internal-Service | string | Y | 호출자 | `billing` |
| header | X-Internal-Token | string | Y | 내부 인증 | 공통 규격 3장 |
| query | cursor | string | N | 다음 쪽 커서 | 앞 응답의 값 |
| query | size | integer | N | 쪽 크기 | 기본 100, 최소 1, 최대 1,000 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data[].accountId | string | N | 청구 담당 계정 번호 |
| 200 | data[].status | string | N | `ACTIVE` 사용, `STOPPED` 중지 |
| 200 | data[].stateVersion | integer | N | 계정 상태 버전 |
| 200 | page.nextCursor | string | Y | 다음 쪽 커서 |
| 200 | page.size | integer | N | 쪽 크기 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | ACC_INVALID_REQUEST | `size`가 정수가 아니거나 범위를 벗어남 | 입력 수정 |
| 400 | ACC_INVALID_CURSOR | 잘못된 커서 또는 다른 목록의 커서 | 첫 쪽부터 다시 조회 |
| 401 | ACC_INTERNAL_AUTH_REQUIRED | 내부 인증 누락·실패 | 공통 예외 |
| 403 | ACC_CALLER_NOT_ALLOWED | 허용되지 않은 서비스의 호출 | 공통 예외 |

```http
GET /internal/account/billing-operators?size=100 HTTP/1.1
X-Internal-Service: billing
X-Internal-Token: <token>
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632949
```

```json
{
  "data": [
    { "accountId": "0193d4e7-1da0-7fa4-a501-f4c7b1632031", "status": "ACTIVE", "stateVersion": 3 }
  ],
  "page": { "nextCursor": null, "size": 100 }
}
```

<a id="api-acc-77" name="api-acc-77"></a>

### 3.11 API-ACC-77 철거 전 계정 인수 증빙 조회

- GET `/internal/account/migrations/handover-proofs` · F-ACC-29 P3 · D-ACC-49·56 · tenant의 F-TNT-12 전용. [Integration 7.1](../integration/Integration_API명세서.md#itg-proof-api)의 연동 제안이다.
- 종료 확정 번호와 원래 지자체를 확인한다. 한 시점의 자체 기록만 읽는다. 이관 범위마다 인수한 건과 최신 안내 명단 요약을 분리한다. 등록·인수나 다른 서비스 호출을 하지 않는다.
- 인수 0건도 해당 범위에 `"0"`과 빈 배열을 준다. 이관 자체가 없는 것으로 확인된 경우에만 `scopes=[]`를 준다. 전체 범위 확인 불가·불완전한 조회·무응답은 0건으로 간주하지 않고 tenant가 경로 전환과 철거를 보류한다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Internal-Service | string | Y | 호출자 | `tenant` |
| header | X-Internal-Token | string | Y | 내부 인증 | 공통 규격 3장 |
| header | X-Request-ID | string | Y | 추적 번호 | UUIDv7 |
| header | X-Tenant-ID | string | Y | 원래 지자체 | 001~999 |
| query | endAppliedNo | integer | Y | 실제 종료 적용 번호 | 1~9007199254740991. 예정·최신 변경 번호 사용 금지 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.tenantId | string | N | 원래 지자체 |
| 200 | data.endAppliedNo | integer | N | 실제 종료 적용 번호 |
| 200 | data.scopes[] | array | N | 기관·이관별 한 건 |
| 200 | data.scopes[].legacyOrgId | string | N | 기존 기관 |
| 200 | data.scopes[].migrationRef | string | N | 이관 번호 |
| 200 | data.scopes[].totalCount | string | N | 인수한 고유 번호 수(10진 문자열) |
| 200 | data.scopes[].items[] | array | N | 인수 증빙 전체 |
| 200 | data.scopes[].items[].accountRequestId | string | N | 계정 요청 번호 |
| 200 | data.scopes[].items[].isTakenOver | boolean | N | 인수 확인. 통과 조건은 true |
| 200 | data.scopes[].items[].handoverRef | string | N | 인수 참조 번호 |
| 200 | data.scopes[].items[].receivedAt | string | N | 인수 시각(ISO 8601) |
| 200 | data.scopes[].items[].storedResult | string | N | API-ACC-63 인수 당시 고정한 WAITING·CREATED·LINKED·HELD·REJECTED·CLOSED·NONE 중 하나. NONE도 인수 가능하며 등록 성공 집계에서 제외 |
| 200 | data.scopes[].guidance | object | Y | 최신 명단 요약. 미수신은 null로 검증 보류 |
| 200 | data.scopes[].guidance.listVersion | integer | N | 최신 명단 버전 |
| 200 | data.scopes[].guidance.totalCount | string | N | 안내 명단의 전체 고유 건수(10진 문자열) |
| 200 | data.scopes[].guidance.isVerified | boolean | N | 최신 버전 전체 검증 완료 여부. 충돌·검증 대기 시 false |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 409 | ACC_TENANT_NOT_ENDED | 운영 종료 미반영 | F-ACC-29 E7 |
| 409 | ACC_MIGRATION_SCOPE_MISMATCH | 종료 번호·지역·이관 범위 불명 또는 불일치 | F-ACC-29 E7 |

```http
GET /internal/account/migrations/handover-proofs?endAppliedNo=17 HTTP/1.1
X-Internal-Service: tenant
X-Internal-Token: <token>
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632976
X-Tenant-ID: 001
```

```json
{
  "data": {
    "tenantId": "001", "endAppliedNo": 17,
    "scopes": [{
      "legacyOrgId": "ORG1", "migrationRef": "M1", "totalCount": "1",
      "items": [{"accountRequestId": "A", "isTakenOver": true, "handoverRef": "H1", "receivedAt": "2027-03-01T09:00:00+09:00", "storedResult": "NONE"}],
      "guidance": {"listVersion": 2, "totalCount": "1", "isVerified": true}
    }]
  }
}
```

<a id="api-acc-78" name="api-acc-78"></a>

### 3.12 API-ACC-78 미완료 회원 안내 명단 접수

- POST `/internal/account/migrations/guidance-lists` · F-ACC-23 P1·E4 · D-ACC-56 · [Integration 7.1](../integration/Integration_API명세서.md#itg-notice-api) 연동 제안. 지역 integration이 자기 지역의 종료 확정 후 기관·이관별 전체 명단을 보낸다. API-ACC-63의 100건 제한은 적용하지 않는다.
- 계정 연결이 확인됐고 이용권·대여·마일리지 중 미전송·정정 보류 등 미완료 작업이 남은 회원만 포함한다. 사전 제외까지 대조해 완료된 회원, 미연결·탈퇴 확정 회원은 제외한다. 이름·전화번호·생년월일 원문을 받지 않는다. 등록·인수 결과를 변경하지 않는다.
- 그 범위의 최신 명단 검증을 마치면 같은 범위의 미연결 대기·보류 건과 종전 첫 로그인 전 계정이 가진 열린 건을 닫고, 계정을 잠가 같은 지자체의 다른 기관·이관을 포함한 모든 범위에 열린 건(보류 포함)이 없고 첫 로그인 전임을 다시 확인한 경우에만 파기한다(F-ACC-23 P1 5단계, D-ACC-73). 닫은 건의 계정 요청 번호는 이후 버전에서도 연결이 확인된 번호로 회신한다. 요청·응답 형식은 바뀌지 않는다.
- [중복 요청 번호 검증](#acc-guidance-duplicate)에서 B만 제출하면 B만, A와 B를 제출하면 두 번호 모두 회신한다. 확인된 제출 번호는 별도로 세고 동일 원 등록의 안내는 한 번만 표시한다. 미확인 번호는 빼고 전체 검증을 보류한다.
- 범위별로 직렬화한다. 전체 건수와 배열 길이·고유 번호 수가 일치해야 한다. 순서는 무시한다. 같은 키·버전·내용은 최초 확정 응답을 재사용한다. 3초 무응답·일시 보류는 같은 키로 다시 확인한다. 내용 변경은 더 큰 버전과 새 키로 전체 교체한다. 낮은 버전은 최신 결과에 영향을 주지 않는다. 같은 최신 버전의 다른 내용은 충돌로 남기고 더 높은 버전 검증까지 안내를 보류한다.
- 같은 키로 다른 요청을 보내면 공통 규격에 따라 거절한다. 같은 버전의 다른 명단은 별도 키여도 충돌이다. 철거 시점에는 최신 검증 상태를 API-ACC-77에서 다시 읽는다.
- 연결 확인이 덜 된 경우에도 받은 건수와 확인된 번호만 회신하고 `isVerified=false`로 둔다. integration은 응답 범위·버전·건수와 고유 수·번호 집합까지 원본과 비교한다. [A,B]에 [A,A]나 [A,C]는 실패다. 두 서비스가 각각 검증을 마쳐야 tenant가 통과시킨다.
- `isVerified=true`는 해당 명단의 검증 결과다. 종료 후 계정이 파기된 번호도 검증에 쓰일 수 있으므로 이 응답으로 시민의 현재 본인 연결이나 기관의 개인 안내 승인을 판단하지 않는다. [승인 변경·철회](#acc-notice-revocation)를 명단 재전송으로 처리하지 않는다.
- 구판 재전송은 최신 명단과 최초 응답을 바꾸지 않고 개인 안내 대조만 무효화한다. 새 명단에 이전 승인을 적용하지 않는다. 승인·철회 근거와 변경 순번은 이 API로 받지 않는다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Internal-Service | string | Y | 호출자 | `integration` |
| header | X-Internal-Token | string | Y | 내부 인증 | 공통 규격 3장 |
| header | X-Request-ID | string | Y | 추적 번호 | UUIDv7 |
| header | X-Tenant-ID | string | Y | 원래 지자체 | 호출 지역과 일치 |
| header | Idempotency-Key | string | Y | 명단 재시도 키 | 최대 80자. 지역별 호출자와 API 번호로 구분. 같은 범위·버전·내용으로 재사용 |
| body | endAppliedNo | integer | Y | 실제 종료 적용 번호 | 1~9007199254740991 |
| body | legacyOrgId | string | Y | 기존 기관 | 1~40자 |
| body | migrationRef | string | Y | 이관 번호 | 1~40자 |
| body | listVersion | integer | Y | 범위별 명단 버전 | 1~9007199254740991 |
| body | totalCount | string | Y | 전체 고유 번호 수 | 음수 없는 10진 문자열 |
| body | accountRequestIds[] | array | Y | 계정 요청 번호 | 각각 1~40자 문자열. 중복 금지. 0건도 빈 배열 필수 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.tenantId | string | N | 원래 지자체 |
| 200 | data.endAppliedNo | integer | N | 실제 종료 적용 번호 |
| 200 | data.legacyOrgId | string | N | 기존 기관 |
| 200 | data.migrationRef | string | N | 이관 번호 |
| 200 | data.listVersion | integer | N | 접수 버전 |
| 200 | data.receivedCount | string | N | 받은 번호 수(10진 문자열) |
| 200 | data.accountRequestIds[] | array | N | 같은 범위에서 연결 확인된 고유 번호 목록 |
| 200 | data.isVerified | boolean | N | 명시적인 0건을 포함해 전체 일치 시에만 true |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 409 | ACC_TENANT_NOT_ENDED | 운영 종료 미반영 | F-ACC-23 E4 |
| 409 | ACC_MIGRATION_SCOPE_MISMATCH | 지역·종료 번호·기관·이관 불일치 | F-ACC-23 E4 |
| 409 | ACC_GUIDANCE_CONFLICT | 중복·건수 불일치·버전 역행·동일 버전 내용 충돌 | F-ACC-23 E4 |
| 409 | ACC_KEY_CONFLICT | 같은 키에 다른 요청. 같은 최신 버전의 내용이 다르면 최초 응답을 유지하고 안내는 보류 | 공통 규격 3장 · F-ACC-23 E4 |

```http
POST /internal/account/migrations/guidance-lists HTTP/1.1
X-Internal-Service: integration
X-Internal-Token: <token>
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632977
X-Tenant-ID: 001
Idempotency-Key: 0193d4e7-1da0-7fa4-a501-f4c7b1632978
Content-Type: application/json

{"endAppliedNo":17,"legacyOrgId":"ORG1","migrationRef":"M1","listVersion":2,"totalCount":"1","accountRequestIds":["B"]}
```

```json
{"data":{"tenantId":"001","endAppliedNo":17,"legacyOrgId":"ORG1","migrationRef":"M1","listVersion":2,"receivedCount":"1","accountRequestIds":["B"],"isVerified":true}}
```

<a id="api-acc-93" name="api-acc-93"></a>

### 3.13 API-ACC-93 이관 회원 종료 요청

- POST `/internal/account/migrations/member-closures` · F-ACC-29 이관 회원 일괄 등록(A1) · R-ACC-13·14 · D-ACC-67·70·79·81·91
- 호출: 지역 integration. 등록 때의 지자체·기관·이관 번호와 회원별 계정 요청 번호·원천 회원 참조를 대조한다. 한 번에 1~100건. 무응답이면 같은 본문으로 재시도한다. 이미 같은 요청으로 닫은 건은 계정 파기 후에도 저장한 종료 결과를 먼저 답한다.
- 같은 등록 범위·요청 번호에 원천 참조가 다르거나 최초 종료 사유가 다르면 해당 회원만 `REJECTED / REF_MISMATCH`로 답한다. 등록 근거가 없거나 이미 닫혀 최초 종료 유형을 확인할 수 없으면 `REJECTED / NOT_FOUND`로 답한다. 보류·거절에서는 `closeType`과 `closedAt`을 모두 null로 돌려준다.
- 첫 종료 때 함께 닫는 요청마다 `closeType`과 `closedAt`을 같은 트랜잭션에 저장한다. 등록 범위·요청 번호·원천 참조·종료 사유가 같은 재요청에는 현재 계정 유무나 다른 건의 종료 결과로 다시 판정하지 않는다. 예를 들어 서울 연결만 닫은 뒤 대전의 마지막 건을 닫아 계정을 파기해도, 서울 재요청에는 `CLOSED / LINK_CLOSED`와 서울의 최초 종료 시각을 반환한다.
- **기존 서비스 종료 전 제외** · 거부·철회·기존 서비스 탈퇴로 종료 확정본에서 빠진 회원을 보낸다. 개시 뒤 늦게 도착한 동일 요청에도 이 기준을 적용한다. 첫 로그인 전 계정이고 전체 지자체·기관·이관 범위에 다른 열린 이관 건이 없으면 계정과 그 건의 이관 기록·미완료 신청을 파기하고 비식별 종료 기록만 남긴다(`ACCOUNT_PURGED`). 정상 계정에 연결된 건, 이미 첫 로그인을 마친 계정의 건, 다른 열린 건이 남은 첫 로그인 전 계정의 건은 연결 기록만 종료하고 계정은 그대로 둔다(`LINK_CLOSED`). 보류·거절로 계정이 없는 건은 그 건만 종료한다(`REQUEST_CLOSED`).
- **개시 뒤 철회** · `POST_OPEN_REVOKED`는 지자체의 최초 개시 적용이 확인되고 아직 미연결 대기·보류 상태이거나 종전 첫 로그인 전 계정일 때만 처리한다. 회원 번호가 없는 건은 REQUEST_CLOSED로 끝낸다. 계정과 원천·등록 건을 순서대로 잠근 뒤 다시 판정한다. 같은 원천의 최초 요청과 그에 연결된 중복 요청을 함께 종료한다. 전 지자체·기관·이관에 다른 열린 건(보류 포함)이 남으면 `LINK_CLOSED`, 없으면 계정과 미완료 신청까지 파기하고 `ACCOUNT_PURGED`다. 탈퇴 처리 중이면 기존 `HELD / WITHDRAWING`을 따른다.
- **미가입 회원 종료** · 사유와 관계없이 같은 원천의 열린 요청을 모두 닫고 최초 결과를 보존한 뒤, 같은 거래에서 인적정보·기존 회원번호 암호문과 검사 판별 회원 대조값을 파기한다. 계정 없는 `REQUEST_CLOSED`에도 적용한다. 이후 재요청은 원천의 비식별 참조와 요청별 최초 종료 기록으로 대조한다. 보류·거절 또는 이미 연결을 마친 다른 원천에는 적용하지 않는다.
- **보관 기한 지남** · 지역 integration은 일일 점검에서 1년이 지난 미연결 건을 기존 요청 번호·원천 참조로 `RETENTION_EXPIRED` 요청한다. 3년 대상은 F-ACC-24 미완료 가입·만료 자료 정리와 [API-ACC-62](#api-acc-62) 재확인을 유지한다.
  1. 범위와 참조를 대조한 뒤 같은 사유로 이미 만료 종료된 건은 account가 먼저 닫았어도 `CLOSED`와 최초 `closeType`·`closedAt`을 반환한다. 비식별 기록에 남긴 값을 사용한다. 다른 사유의 종료를 만료로 바꾸지 않는다.
  2. 열린 건은 계정(있는 경우) → 원천 → 요청 순으로 잠근 뒤 다시 읽는다. 연결 완료는 `REJECTED / NOT_FIRST_LOGIN_PENDING`, 최초 개시 미확인은 `REJECTED / SERVICE_NOT_STARTED`, 기간 미수신은 `HELD / RETENTION_UNKNOWN`, 기한 전은 `REJECTED / RETENTION_NOT_EXPIRED`다. 권리 유무나 호출 시각만으로 1년 대상이라 추정하지 않는다.
  3. 판정 시각이 해당 원천의 만료 시각과 같거나 늦고 아직 미연결이면 가입 대기·PASS 보류 등 계정 없는 건은 `REQUEST_CLOSED`, 종전 첫 로그인 전 계정은 다른 열린 건 유무에 따라 `LINK_CLOSED` 또는 `ACCOUNT_PURGED`로 끝낸다. 같은 원천의 중복 건도 함께 닫고 최초 결과를 남긴다. 종전 첫 로그인 뒤 최초 기간 재대조에서 불일치로 보류된 건도 만료 시 `LINK_CLOSED`로 닫는다. 같은 거래에서 만료 원천의 기존 회원번호 암호문과 판별 대조값을 정리하고 이전에 완료한 정상 연결과 다른 원천은 유지한다.
  4. integration은 요청 번호·원천 참조가 일치하는 `CLOSED`를 확인한 뒤에만 해당 임시 자료를 파기한다. 무응답·보류는 같은 요청으로 재확인하며 거절은 원인과 최신 등록 결과를 대조한다. 기한 내 완료가 확인되면 파기 대상에서 뺀다.
- `ACCOUNT_PURGED`여도 번호·목적별 문자 발급 한도(60초 대기, 한국 날짜 기준 하루 10회)는 유지한다. 인증 요청은 무효화하고 한도 계산에 필요한 기록만 계정과 분리한다.
- **동시 처리** · [API-ACC-19](#api-acc-19) 정상 전환이나 번호 변경에 따른 넘겨받기가 먼저 커밋되면 개시 뒤 철회에 회원별 `REJECTED / NOT_FIRST_LOGIN_PENDING`을 반환한다. 계정과 연결은 유지하며 `closeType`·`closedAt`은 null이다. 철회가 먼저 커밋되면 완료 통지에 그 건을 담지 않는다.
- 종료한 원천 회원은 다시 등록하지 않는다(API-ACC-62는 만료 시 `CLOSED / MIGRATION_CLOSED`, 그 외 이 API로 종료하면 `CLOSED / ORG_EXCLUDED`). 이 API는 EV-ACC-12를 보내지 않는다. 업무 번호(계정 요청 번호)로 중복을 막으므로 `Idempotency-Key`는 받지 않는다(공통 규격 3장).

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Internal-Service | string | Y | 호출자 | `integration` |
| header | X-Internal-Token | string | Y | 내부 인증 | 공통 규격 3장 |
| header | X-Tenant-ID | string | Y | 원래 지자체 번호 | 3자리. 본문의 범위와 대조 |
| body | legacyOrgId | string | Y | 기존 기관 식별값 | 등록 때와 같아야 함 |
| body | migrationRef | string | Y | 이관 번호 | 등록 때와 같아야 함 |
| body | members[] | array | Y | 종료할 회원 | 1~100건 |
| body | members[].accountRequestId | string | Y | 등록 때의 계정 요청 번호 | 40자 이하. 새 번호를 만들지 않음 |
| body | members[].sourceSystemId | string | Y | 원천 시스템 식별값 | 저장한 등록 건과 같아야 함 |
| body | members[].legacyMemberId | string | Y | 기존 회원번호 | 저장한 등록 건과 같아야 함 |
| body | members[].issueSeq | string | N | 발급 차수 | 등록 때 생략했으면 생략 |
| body | members[].closeReason | string | Y | 종료 사유 | `REFUSED` 이전 거부, `REVOKED` 기존 서비스 종료 전 철회, `LEGACY_LEFT` 기존 서비스 탈퇴, `POST_OPEN_REVOKED` 모두타 개시 뒤 첫 로그인 전 철회, `RETENTION_EXPIRED` 보관 기한 지남 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.members[].accountRequestId | string | N | 요청의 계정 요청 번호 그대로 |
| 200 | data.members[].sourceSystemId | string | N | 요청의 값 그대로 |
| 200 | data.members[].legacyMemberId | string | N | 요청의 값 그대로 |
| 200 | data.members[].issueSeq | string | Y | 요청의 값 그대로. 생략했으면 null |
| 200 | data.members[].result | string | N | `CLOSED` 종료함(이미 종료한 건 포함), `HELD` 보류, `REJECTED` 거절 |
| 200 | data.members[].closeType | string | Y | `ACCOUNT_PURGED` 첫 로그인 전 계정까지 파기, `LINK_CLOSED` 연결 기록만 종료, `REQUEST_CLOSED` 계정 없이 건만 종료. `CLOSED`일 때만. 해당 요청의 최초 종료 유형 |
| 200 | data.members[].reason | string | Y | `HELD`면 `RETENTION_UNKNOWN`(보관 기간 미수신) 또는 `WITHDRAWING`(탈퇴 처리 중. 결과가 난 뒤 같은 요청으로 다시), `REJECTED`면 `REF_MISMATCH`(원천 참조 또는 최초 종료 사유 불일치)·`NOT_FOUND`(등록 건 없음 또는 최초 종료 유형 미상) ·`RETENTION_NOT_EXPIRED`(기한 전) 또는 개시 뒤 철회·만료의 `SERVICE_NOT_STARTED`(개시 미확인)·`NOT_FIRST_LOGIN_PENDING`(첫 로그인 완료·정상 계정 연결 등 대기 대상 아님) |
| 200 | data.members[].closedAt | string | Y | 해당 요청의 최초 종료 시각. `CLOSED`일 때만 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 409 | ACC_MIGRATION_SCOPE_MISMATCH | 요청 지역·기관·이관 번호가 등록한 범위와 다름. 묶음 전체 거절 | F-ACC-29 E2 |
| 400 | ACC_BATCH_LIMIT_EXCEEDED | 한 번에 100건 초과 | 입력 검증 |
| 409 | ACC_TENANT_ENDED | 그 지자체의 운영 종료를 반영함. 종료 요청을 실행하지 않음 | F-ACC-29 P2 |

```http
POST /internal/account/migrations/member-closures HTTP/1.1
X-Internal-Service: integration
X-Internal-Token: <token>
X-Tenant-ID: 001
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632948
Content-Type: application/json

{
  "legacyOrgId": "ORG_SEOUL_01",
  "migrationRef": "MIG-001-0001",
  "members": [
    {
      "accountRequestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632601",
      "sourceSystemId": "SYS_A",
      "legacyMemberId": "000124",
      "closeReason": "REVOKED"
    }
  ]
}
```

```json
{
  "data": {
    "members": [
      {
        "accountRequestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632601",
        "sourceSystemId": "SYS_A",
        "legacyMemberId": "000124",
        "issueSeq": null,
        "result": "CLOSED",
        "closeType": "ACCOUNT_PURGED",
        "reason": null,
        "closedAt": "2026-12-28T09:00:00+09:00"
      }
    ]
  }
}
```

위 응답을 받지 못해 09:05에 같은 본문을 보내도 `ACCOUNT_PURGED`와 최초 시각 `2026-12-28T09:00:00+09:00`을 반환한다. 서울 연결만 먼저 닫은 뒤 대전의 마지막 이관 건을 닫았다면 서울 재요청의 유형은 계속 `LINK_CLOSED`다.

탈퇴 처리 중인 회원의 응답 예시(HTTP 200). 탈퇴 결과가 나온 뒤 같은 번호와 사유로 다시 요청한다.

```json
{
  "data": {
    "members": [
      {
        "accountRequestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632602",
        "sourceSystemId": "SYS_A",
        "legacyMemberId": "000125",
        "issueSeq": null,
        "result": "HELD",
        "closeType": null,
        "reason": "WITHDRAWING",
        "closedAt": null
      }
    ]
  }
}
```

개시 뒤 철회와 첫 로그인이 겹쳐 정상 전환이 먼저 확정된 경우의 회원별 응답 예시(HTTP 200)

```json
{
  "data": {
    "members": [
      {
        "accountRequestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632601",
        "sourceSystemId": "SYS_A",
        "legacyMemberId": "000124",
        "issueSeq": null,
        "result": "REJECTED",
        "closeType": null,
        "reason": "NOT_FIRST_LOGIN_PENDING",
        "closedAt": null
      }
    ]
  }
}
```

<a id="api-acc-94" name="api-acc-94"></a>

### 3.14 API-ACC-94 회원의 계정 요청 번호 조회

- GET `/internal/account/migrations/member-requests` · F-ACC-29 이관 회원 일괄 등록(P4) · R-ACC-13·14 · D-ACC-72, Integration D-ITG-54
- 호출: 지역 integration. [API-ITG-07](../integration/Integration_API명세서.md#api-itg-07) 본인 이관 진행 조회마다 한 번 부른다. 다른 기관에서 받은 본인 연결이 이미 있는 회원도 놓친 건이 있을 수 있어 본인 연결의 유무로 가르지 않는다. 로그인한 회원이 번호 변경으로 첫 로그인 전 계정의 이관 건을 넘겨받았는데(F-ACC-32 A3) integration이 [EV-ACC-12](#ev-acc-12)를 놓쳐 등록 건에 닫힌 회원 번호가 남은 경우를 찾기 위한 조회다. 무응답: integration은 본인 조회를 실패시키지 않고 저장된 상태로 답한 뒤 다음 조회 때 다시 부른다. 주기 작업으로 부르지 않는다.
- 그 회원이 `X-Tenant-ID` 지자체에서 지금 소유한 열린 이관 건(등록 상태)의 계정 요청 번호만 답한다. 다른 지자체의 요청 번호, 이름·전화번호·생년월일, 원천 회원 참조, 닫은 계정의 회원 번호는 담지 않는다. 없는 회원, 탈퇴한 회원, 시민이 아닌 계정, 건이 없는 회원은 구분하지 않고 빈 목록(200)이다. 종료한 건과 보류 건(등록 뒤 불일치 포함)은 담지 않는다.
- 읽기 전용이다. 등록·연결·이벤트 발행을 하지 않고 감사 기록도 남기지 않는다. 목록만으로 소유자를 바꾸지 않는다. 지역에 가입 대기·PASS 보류 또는 종전 첫 로그인 대기로 남은 요청 중 본인 연결에서 빠진 건만 같은 계정 요청 번호·내용과 새 묶음 키로 [API-ACC-62](#api-acc-62)를 재확인한다. 회원 번호·원천 참조·현재 결과가 일치한 건만 반영한다(D-ACC-78).


| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Internal-Service | string | Y | 호출자 | `integration` |
| header | X-Internal-Token | string | Y | 내부 인증 | 공통 규격 3장 |
| header | X-Request-ID | string | Y | 추적 번호 | UUIDv7 |
| header | X-Tenant-ID | string | Y | 조회할 지자체 번호 | 3자리. 호출한 지역과 같아야 함 |
| query | userId | string | Y | 모두타 회원 번호 | UUIDv7 36자. Gateway가 붙인 `X-User-ID` 값 |

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.userId | string | N | 요청의 회원 번호 그대로 |
| 200 | data.tenantId | string | N | 요청의 지자체 번호 그대로 |
| 200 | data.accountRequestIds[] | array | N | 그 회원이 그 지자체에서 소유한 열린 이관 건의 계정 요청 번호. 없으면 빈 배열 |

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | ACC_INVALID_REQUEST | `userId` 누락·형식 오류 | 입력 수정 |
| 403 | ACC_CALLER_NOT_ALLOWED | 호출자가 integration이 아님 | 3장 공통 |

```http
GET /internal/account/migrations/member-requests?userId=0193d4e7-1da0-7fa4-a501-f4c7b1632003 HTTP/1.1
X-Internal-Service: integration
X-Internal-Token: <token>
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632977
X-Tenant-ID: 001
```

```json
{
  "data": {
    "userId": "0193d4e7-1da0-7fa4-a501-f4c7b1632003",
    "tenantId": "001",
    "accountRequestIds": ["0193d4e7-1da0-7fa4-a501-f4c7b1632601"]
  }
}
```

<a id="api-acc-96" name="api-acc-96"></a>

### 3.15 API-ACC-96 이관 회원 보관 기간 일괄 반영

- POST `/internal/account/migrations/member-retentions` · 지역 integration → 중앙 account · F-ACC-29 이관 회원 일괄 등록 P5 · D-ACC-67·91
- 종료 확정본 검증 후 개시 전에 호출한다. 마감 명단과 추가 등록에서 접수한 가입 대기·PASS 보류·종전 첫 로그인 전 건을 포함한다. [API-ACC-62](#api-acc-62)의 기존 등록 본문·요청 번호·묶음 키는 변경하지 않는다. 개시 후 누락 복구·정정도 최초 개시 시각을 기준으로 한다.
- 마일리지, 실제 종료일 미정인 미사용 이용권, 과거 결제 내역 중 하나라도 있으면 3년, 모두 없으면 1년이다. 사용 개시 후 유효일수만 있는 미사용권은 포함한다. 실제 종료일이 정해진 미사용권만 있으면 1년이다. 기간의 산정 근거·인적정보·만료 시각은 보내지 않는다.

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
|---|---|---|---|---|---|
| header | X-Internal-Service | string | Y | 호출자 | `integration` |
| header | X-Internal-Token | string | Y | 내부 인증 | 해당 지역 토큰 |
| header | X-Tenant-ID | string | Y | 원래 지자체 | 3자리, 등록 범위와 일치 |
| header | X-Request-ID | string | Y | 호출 추적 번호 | 공통 규격 2장 |
| body | legacyOrgId | string | Y | 기존 기관 | 등록 때와 동일, 1~40자 |
| body | migrationRef | string | Y | **등록 당시** 이관 번호 | 1~40자. 마감 명단으로 접수한 건은 그때의 번호 유지 |
| body | sourceVersion | string | Y | 기간 산정에 사용한 **종료 확정본** 버전 | 1~40자. 기관별 [API-ACC-61](#api-acc-61) 검사 완료 판. 등록 판과 다를 수 있음 |
| body | finalId | string | Y | 기간 산정에 사용한 현재 종료 확정본의 이관 번호 | 1~40자. 해당 판의 API-ACC-61 `migrationRef`. 등록 당시 `migrationRef`와 구분 |
| body | previousId | string | Y | 현재 판이 참조하는 직전 이관 번호 | 1~40자. 최초 확정본은 마감 명단, 정정본은 직전 검증 완료 확정본의 이관 번호. `finalId`와 달라야 함 |
| body | members[] | array | Y | 같은 등록 범위와 확정본의 회원 | 1~100건. 요청 번호나 원천 회원 중복 금지 |
| body | members[].accountRequestId | string | Y | 기존 계정 요청 번호 | 1~40자. 새로 발급하지 않음 |
| body | members[].sourceSystemId | string | Y | 원천 시스템 | 등록 때와 동일 |
| body | members[].legacyMemberId | string | Y | 기존 회원번호 | 선행 0 포함 등록 때와 동일 |
| body | members[].issueSeq | string | N | 발급 차수 | 등록 때 생략했으면 생략 |
| body | members[].retentionYears | integer | Y | 보관 연수 | `1` 또는 `3` |
| body | emptyRosterEvidence | object | N | 최초 검사 대상이 없는 마감 명단(안) | 묶음 공통. 아래 최초 판 근거 참조 |
| body | members[].correctionHistory | array | N | 등록한 마감 명단부터 직전 마감 정정판까지(안) | 해당 회원만, 과거부터 순서대로 |

<a id="acc-retention-evidence"></a>
**최초 판 근거(지역 integration과 협의 중인 요청안)**

기존 요청은 두 필드를 생략한다. 두 필드를 한 묶음에 함께 보내지 않는다. account는 근거를 저장하거나 응답에 넣지 않는다. 기존 등록 번호와 원천 세 값(`sourceSystemId`·`legacyMemberId`·`issueSeq`)을 확인하고 같은 지자체·기관에서 본문 `finalId`와 `sourceVersion`으로 그 회원의 [사전 검사](#api-acc-61)가 완료됐는지 대조한다. 두 경우 모두 최초 반영에만 쓰며 종료 확정본의 검사를 생략할 수 없다.

| 위치 | 필드 | 타입 | 근거를 보낼 때의 조건 |
|---|---|---|---|
| emptyRosterEvidence | tenantId, legacyOrgId | string | 헤더 지자체와 본문 기관에 각각 일치 |
| emptyRosterEvidence | rosterId, finalId | string | 각각 본문 `previousId`, `finalId`와 일치. `migrationRef = finalId` |
| emptyRosterEvidence | sourceVersion | string | 마감 명단 판 1~40자. 본문의 종료 확정본 판과 구분 |
| emptyRosterEvidence | eligibleCount | integer | 최초 검사 대상 수. 정수 `0`만 허용 |
| emptyRosterEvidence | verifiedAt | string | 최초 명단 검증 시각, 시차를 포함한 ISO 8601 |
| members[].correctionHistory[] | migrationId, sourceVersion | string | 각 1~40자. 같은 원천의 해당 이관 번호·판 검사 완료 기록과 일치 |
| members[].correctionHistory[] | previousId | string 또는 null | 첫 항목은 선행 자료가 있으면 실제 번호 1~40자, 없으면 생략 또는 null. 두 번째부터는 전송 이력에서 바로 앞 항목의 `migrationId` |
| members[].correctionHistory[] | checkCompleted | boolean | 모든 항목이 `true`. account의 검사 기록이 없으면 인정하지 않음 |
| members[].correctionHistory[] | correctionRef | string 또는 null | 정정판은 비식별 정정 근거 참조 필수. 정정이 아니면 생략 또는 null |

- **빈 명단 R → 첫 확정본 F** · integration은 최초 파일 건수·제외·오류와 검증 결과를 대조한다. 처음부터 검사 대상이 없어 API-ACC-61을 부르지 않은 경우에만 보낸다. 기존 회원 전원 종료, 검사 실패·누락, 기록 부재만으로 인정하지 않는다. account는 R의 검사 범위 또는 해당 명단 판의 검사 기록이 있으면 빈 명단 근거와 충돌하므로 보류한다. F의 검사로 새로 등록한 원천만 직전 범위 없이 반영한다.
- **등록 A → 정정 B → 정정 C → 첫 확정본 D** · A·B·C를 모두 검사했다면 `migrationRef=A`, `previousId=C`, `finalId=D`로 세 판의 이력을 순서대로 보낸다. A는 등록 요청의 실제 검사 판이어야 한다. 선행 자료가 없으면 두 참조가 모두 없고, 단순 준비본 전환은 선행 번호만, 정정판에서 처음 등록했다면 선행 번호와 정정 근거를 모두 보낸다. B·C는 직전 번호와 정정 근거가 모두 필요하다. 종료 확정본을 이력에 넣거나 번호·판을 재사용하지 않는다.
- **B를 사전 검사 전에 C로 교체한 경우(안)** · [지역 integration과 협의 중](https://github.com/MoDuTa/backend/issues/571#issuecomment-8273419375)이다. integration은 원본 A → B → C와 C의 `previous_id=B`를 보존한다. 검사 전에 교체됐음을 원본으로 확인한 B만 전송 이력에서 빼고, C의 `previousId`에는 직전 검사 완료 판 A를 쓴다. C의 정정 근거는 그대로 보낸다. 검사한 판을 임의로 빼거나 검사 기록이 없다는 이유만으로 생략하지 않는다. 종료 확정본의 검사 실패 판 처리와는 별개다.

해당 회원의 검사 완료 기록이 A·C·D에만 있을 때 account의 현행 결과는 아래와 같다. 세 요청 모두 본문은 `migrationRef=A`·`previousId=C`·`finalId=D`로 같고, 나머지 반영 조건은 충족한 것으로 본다.

| 전송한 `correctionHistory` | 이력 안의 `C.previousId` | 최초 반영 결과 | 근거 |
|---|---|---|---|
| A·B·C | B | `HELD / VERSION_NOT_READY` | B의 검사 기록이 없다 |
| A·C | B | `HELD / PREVIOUS_MISMATCH` | C가 바로 앞 항목 A를 가리키지 않는다 |
| A·C | A | `APPLIED` | A와 C의 검사 기록과 연결이 맞는다. 같은 성공 요청을 다시 보내면 `UNCHANGED`다 |

account는 전달받은 연결과 판별 원천 대조 기록을 확인한다. 최초 0명 산출, 검증 시각의 진위, 준비본·마감 명단·첫 확정본 구분, 정정 참조의 승인과 비식별성, 실제 선후 관계와 중간 판 누락 여부는 integration이 원본으로 검증한다. account에는 그 원본 이력이 없다.

**응답과 재전송**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
|---|---|---|---|---|
| 200 | data.members[] | array | N | 요청 회원별 결과 한 건씩. 순서에 의존하지 않음 |
| 200 | data.members[].accountRequestId | string | N | 요청의 계정 요청 번호 |
| 200 | data.members[].sourceSystemId | string | N | 요청의 원천 시스템 |
| 200 | data.members[].legacyMemberId | string | N | 요청의 기존 회원번호 |
| 200 | data.members[].issueSeq | string | Y | 요청의 발급 차수, 생략 시 null |
| 200 | data.members[].result | string | N | `APPLIED` 최초·최신 판 저장, `UNCHANGED` 동일 판·동일 값, `HELD` 일시 보류, `REJECTED` 거절 |
| 200 | data.members[].reason | string | Y | 성공 시 null, 보류·거절은 아래 사유 |
| 200 | data.members[].sourceVersion | string | Y | 저장한 종료 확정본 버전 |
| 200 | data.members[].finalId | string | Y | 저장한 종료 확정본의 이관 번호 |
| 200 | data.members[].previousId | string | Y | 저장한 직전 이관 번호 |
| 200 | data.members[].retentionYears | integer | Y | 저장한 보관 연수. 위 세 필드와 함께 성공일 때만 반환 |

- 지자체·기관·등록 이관 번호와 요청 번호·원천 참조를 대조한다. 요청을 확인할 수 없으면 `REJECTED / NOT_FOUND`, 원천 불일치는 `REJECTED / REF_MISMATCH`다. 계정과 연결되지 않은 대기·보류도 접수 근거가 있으면 반영한다. 검사가 완료되지 않았으면 `HELD / VERSION_NOT_READY`다.
- **탈퇴와 기간 수신** · 탈퇴 처리 중에는 기간을 받아도 연결하지 않는다. 본인 일치 대기 건은 탈퇴 확정 때 닫는다. 원복과 EV-ACC-03을 확정한 직후 기간을 받은 대기 건만 원천별로 기한과 본인을 다시 확인한다. 확인하지 못한 건은 `WAITING`으로 남아 F-ACC-24 미완료 가입·만료 자료 정리에서 재대조한다. 탈퇴로 종료한 뒤 최초 기간을 받으면 `REJECTED / ALREADY_CLOSED`, 종료 전 성공한 동일 판·내용은 `UNCHANGED`다. 종료 후 EV-ACC-11·12는 발행하지 않는다.
- `Idempotency-Key`는 받지 않는다. 계정(있는 경우) → 원천 → 요청 순서로 잠근다. 동일 원천의 중복 요청은 한 기간을 공유한다. 지연 수신 시 중복 접수 B는 같은 지자체·기관·이관·원천의 원 등록 A와 검사 판·자료 참조가 일치해야 한다. 자료 참조 오류 접수는 제외한다. B의 요청에는 B로 답하고 실제 완료 건 A만 EV-ACC-12에 담는다. 아래의 판 대조는 원천별로 수행하며 번호나 버전 문자열의 크기는 비교하지 않는다.
  1. `migrationRef`는 API-ACC-62 등록 당시 번호로 고정한다. `finalId`·`previousId`는 같은 지자체·기관의 이관 번호이고 `sourceVersion`은 `finalId`의 검사 완료 버전이어야 한다. `previousId`는 회원 정정용 `previousRequestId`와 다르다.
  2. [최초 판 근거](#acc-retention-evidence) 없이 처음 반영할 때 마감 명단에서 등록한 회원은 `previousId = migrationRef`, 종료 확정본에서 추가 등록한 회원은 `finalId = migrationRef`로 시작한다. 실제 직전 판의 같은 기관 검사 범위를 확인한다. 근거를 보낸 경우에는 빈 명단의 직전 범위 또는 마감 정정판 연결을 위 기준으로 확인한다. 검증한 판마다 기간이 그대로인 미연결 회원도 보내야 다음 정정판이 이어진다.
  3. 같은 `finalId`에 직전 번호·버전·연수가 모두 같으면 `UNCHANGED`, 하나라도 다르면 `REJECTED / VERSION_CONFLICT`다. 같은 판을 분할하거나 재전송해도 동일하다.
  4. 새 판은 `previousId`가 해당 원천에 마지막으로 저장한 `finalId`와 일치할 때만 반영한다. 직전 판이 누락되거나 순서가 맞지 않으면 `HELD / PREVIOUS_MISMATCH`로 기존 값을 유지한다. integration은 검증 이력을 대조해 늦게 도착한 과거 판은 버리고 누락 판부터 차례로 재전송한다. 저장한 직전 판으로의 역행이나 같은 버전을 다른 번호로 재사용하면 `REJECTED / VERSION_CONFLICT`다.
- 열린 미연결 건에 새 판을 반영한다. 예외로 [종전 첫 로그인 뒤 최초 기간을 받는 미완료 등록](#acc-late-retention)은 현재 프로필로 재대조한다. 대조 근거나 키를 확인할 수 없으면 `HELD / SOURCE_UNAVAILABLE`로 답하고 기간과 기존 상태를 유지한다. 연결·종료 후에도 직전 성공과 동일한 재전송은 `UNCHANGED`로 확인할 수 있다. 그 밖의 변경은 `REJECTED / ALREADY_LINKED` 또는 `REJECTED / ALREADY_CLOSED`로 거절한다. 닫힌 원천을 복구하거나 최초 완료를 취소하지 않는다.
- 회원별로 등록·원천 대조 후 동일 성공 → 종료 → 기간을 이미 받은 연결 건 → 판 충돌 → 직전 연결 순으로 판정한다. 최초 기간을 늦게 받는 경우에도 빈 명단 또는 정정 이력으로 판을 확인할 수 있다. 지연 재대조 대상과 기한·완료·통지 조건은 그대로 적용한다. 이후 판에는 최초 근거를 적용하지 않는다.
- 등록 판·직전 번호의 연결 오류, 이력의 단절·순환·중복·역전은 `HELD / PREVIOUS_MISMATCH`다. 최종 검사 미완료, 빈 명단 근거 부족·충돌, 이력 항목의 검사·원천·정정 근거 부족은 `HELD / VERSION_NOT_READY`다. 보류한 회원의 기간·연결은 바꾸지 않는다. 같은 요청 번호·판·연수로 근거만 보완할 수 있다.
- 최초 개시 시각에 한국 시각 기준 달력 연수를 더한다. 2월 29일에 개시해 만료 연도에 그 날짜가 없으면 2월 28일 같은 시각에 만료된다. 개시 전은 기한을 세지 않는다. 기간 수신 전에는 해당 건의 연결·PASS 완료·통지만 보류한다. 수신 후 저장된 가입 대기 자료를 재대조한다. 새로 연결하면 EV-ACC-11·12를 같은 거래에서 기록한다. PASS 보류는 기간 수신만으로 풀지 않는다. 정정으로 새 기한에 이미 도달했다면 연결하지 않고 같은 거래에서 만료로 닫는다. `APPLIED`는 기간 반영만 뜻한다. 연결·만료 여부는 기존 등록 재확인 또는 종료 응답으로 판단한다.
- integration은 요청 번호와 원천 참조, 저장된 현재·직전 번호, 버전과 연수까지 일치하는 `APPLIED`·`UNCHANGED`만 수신 확인으로 기록한다. 무응답·회원별 응답 누락은 같은 내용으로 재확인한다. 어느 판이든 검사가 끝나지 않았으면 완료 후 같은 판으로 재시도한다. 첫 종료 확정본의 이력 연결 오류나 근거 부족은 근거를 보완해 같은 요청 번호·판·연수로 재시도한다. 선행 확정본이 빠졌다면 첫 종료 확정본이 아직 저장되지 않은 경우에도 누락 판부터 순서대로 다시 보낸다. 이전 판·충돌은 최신 검증 판을 대조한다. 묶음 전체 HTTP 200만으로 파기하거나 권리를 전송하지 않는다.
- 기본 제한 시간은 3초다. 같은 호출 안에서 자동 재시도하지 않는다. 타임아웃 뒤에도 이미 커밋됐을 수 있으므로 원래 요청을 유지한다.

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | ACC_INVALID_REQUEST | 빈 회원 배열·중복·필수값 누락·형식 오류·허용 범위 밖의 연수·동일한 현재와 직전 번호 또는 두 최초 근거 동시 사용 | 묶음 전체 거절 |
| 400 | ACC_BATCH_LIMIT_EXCEEDED | 회원 100건 초과 | 100건 이하로 분할 |
| 409 | ACC_MIGRATION_SCOPE_MISMATCH | 지역·기관·등록 이관 번호 불일치 | 범위 확인 전 반영 중단 |
| 409 | ACC_TENANT_ENDED | 지자체 운영 종료 확정 | 신규 반영 중단, F-ACC-29 P2 |

```http
POST /internal/account/migrations/member-retentions HTTP/1.1
X-Internal-Service: integration
X-Internal-Token: <token>
X-Tenant-ID: 001
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632960
Content-Type: application/json

{
  "legacyOrgId": "ORG_SEOUL_01",
  "migrationRef": "MIG-001-0001",
  "sourceVersion": "FINAL-02",
  "finalId": "MIG-001-0003",
  "previousId": "MIG-001-0002",
  "members": [
    {"accountRequestId": "REQ-124", "sourceSystemId": "SYS_A", "legacyMemberId": "000124", "retentionYears": 1},
    {"accountRequestId": "REQ-125", "sourceSystemId": "SYS_A", "legacyMemberId": "000125", "issueSeq": "2", "retentionYears": 3}
  ]
}
```

```json
{
  "data": {
    "members": [
      {"accountRequestId": "REQ-124", "sourceSystemId": "SYS_A", "legacyMemberId": "000124", "issueSeq": null, "result": "APPLIED", "reason": null, "sourceVersion": "FINAL-02", "finalId": "MIG-001-0003", "previousId": "MIG-001-0002", "retentionYears": 1},
      {"accountRequestId": "REQ-125", "sourceSystemId": "SYS_A", "legacyMemberId": "000125", "issueSeq": "2", "result": "HELD", "reason": "PREVIOUS_MISMATCH", "sourceVersion": null, "finalId": null, "previousId": null, "retentionYears": null}
    ]
  }
}
```


### 3.16 호출하는 상대 API

account가 부르는 API다. 응답 대기는 3초, 재시도는 각 기능의 재확인 스케줄(1.1)이 맡는다. 자동 확인을 마친 뒤에는 담당자의 재확인 실행([API-ACC-75](#api-acc-75))이 같은 요청 번호와 같은 값으로 같은 API를 부른다. 필드 정의는 상대 문서가 원본이다.

| 제공 서비스 | 기능 번호와 이름 | 상대 문서 링크 | 쓰는 목적 | 무응답 처리 |
|---|---|---|---|---|
| 중앙 rental | F-RNT-27 탈퇴 잠금 | [API-RNT-51](../rental/Rent_API명세서.md#api-rnt-51) | 탈퇴 접수 때 첫 번째 잠금 확인(API-ACC-26, F-ACC-26). `userId`, `withdrawalRequestId`, 접수 시각을 `requestedAt`으로 보냄. `Idempotency-Key`는 billing과 같은 `{회원 번호}:{탈퇴 요청 번호}`. `result = REJECTED`면 `isFinal` 값과 관계없이 이 탈퇴 요청을 거절로 끝내고 `RENTAL_IN_PROGRESS`와 `FEE_PENDING`을 각각 [API-ACC-26](#api-acc-26)의 같은 이름의 사유로 기록함. `ALREADY_RELEASED`는 이미 원복한 요청의 늦은 호출이라 시민에게 보이지 않음 | 탈퇴 처리 중 유지(S3 E2). F-ACC-26이 같은 탈퇴 요청 번호로 다시 확인 |
| billing | F-BIL-13 회원 탈퇴 전 청구 확인 | [API-BIL-23](../billing/Billing_API명세서.md#api-bil-23) | rental이 잠근 뒤 두 번째 잠금 확인. `userId`, `withdrawalRequestId`, 접수 시각을 `acceptedAt`으로 보냄. `Idempotency-Key`는 `{회원 번호}:{탈퇴 요청 번호}`. `LOCKED`면 확정, `BLOCKED`면 `blocks[].reason`을 사유 범주로 옮겨 원복. `NOT_LOCKED`가 처리 중인 원본과 다르면 미확정으로 유지한다. F-ACC-26 시민 탈퇴 결과 재확인의 자동 확인 10회 뒤에도 미확정이면 수동 확인 대상으로 넘긴다 | billing이 잠갔을 수 있으므로 같은 번호로 다시 확인. 원복하면 EV-ACC-03으로 해제 |
| 지역 field-ops | F-FOP-10 배송기사 중지 잠금 및 지자체 운영 종료 정리 | [API-FOP-35](../field-ops/FieldOps_API명세서.md#api-fop-35) | 기사 중지 전 잠금 확인(API-ACC-40, F-ACC-25). 경로의 `driverId`, `X-Tenant-ID`, `stopRequestId`, `requestType = LOCK_CHECK`. `LOCKED`면 확정, `REJECTED`면 원복하고 응답의 `rejectCode`(`ON_DUTY`·`LOADED`·`OTHER_LOCK`)를 그대로 `rejectReason`에 옮김(`loadCount`는 `LOADED`일 때만 함께 저장하고 `activeSessionCount`로 사유를 유도하지 않음), `RELEASED`는 이미 재개로 풀린 요청이라 결과를 바꾸지 않음. 404 `FOP_DRIVER_NOT_FOUND`·409 `FOP_STOP_REQUEST_CONFLICT`는 미확정으로 두고 자동 확인을 더 하지 않고 수동 확인으로 이관 | 중지 처리 중 유지, 승인된 잠금을 풀지 않음(S5 E1). F-ACC-25가 같은 중지 요청 번호로 다시 확인 |
| policy | F-POL-09 가입 필수 동의 기록 | [API-POL-16](../policy/Policy_API명세서.md#api-pol-16) `POST /internal/policy/signup-consents` | 신규 가입 확정(API-ACC-04, 첫 로그인 전환은 제외), 이관 첫 로그인 동의(API-ACC-18), F-ACC-24의 미확정 결과 재확인. 본문은 policy의 이름으로 보냄: `flowType`, `flowId`, `presentationId`, `signupRequestId`, `accountId`(account의 회원 번호 `userId`), `choices[]{versionId,itemCode,isAgreed}`. `Idempotency-Key` 없음(`signupRequestId` 유일). 200 `status = RECORDED`면 승인. 409 `POL_PRESENTATION_EXPIRED`·`POL_PRESENTATION_MISMATCH`·`POL_REQUIRED_NOT_AGREED`는 최종 거절(`ACC_CONSENT_REJECTED`, EV-ACC-01 발행), `POL_CONSENT_INPUT_CONFLICT`는 `ACC_CONSENT_INPUT_CONFLICT`. `POL_CONSENT_CLEARED`(이미 정리한 신청)와 `POL_MEMBER_WITHDRAWN`(탈퇴 확정 회원)은 그 신청을 끝내고 `ACC_CONSENT_REJECTED`로 답하며 EV-ACC-01은 다시 보내지 않음 | 3초. 무응답과 503 `POL_CONSENT_UNCONFIRMED`는 승인·거절을 추정하지 않고 가입 처리 중 유지. 같은 본문으로 다시 확인(S1 E1) |
| tenant | F-TNT-14 지자체 최신 상태 확인 | [API-TNT-29](../tenant/Tenant_API명세서.md#api-tnt-29) `GET /internal/tenant/tenants/{tenantId}/status` | 지자체 GENERAL·배송기사의 새 발급·재개·교체·재발급·정보 수정 저장 직전에 `flags.isAccountManageAllowed`를 한 번 확인(API-ACC-27·31·32·33·37·38·39). 거짓이면 `ACC_TENANT_NOT_MANAGEABLE`. F-ACC-23의 준비 확인 대기(`operationStatus`가 `REGISTERED`가 아니면 준비 전환 확인)·종료 처리 복구(`operationStatus = ENDED`, `endedAt`)와 하루 한 번 사본 대조(`latestChangeNo`, `appliedNo`를 `tenant_followup`의 값과 각각 비교해 더 클 때만 반영). 번호 증가와 무관하게 개시 시각이 비어 있을 때만 `firstActivatedAt`으로 채운다(D-TNT-55). `reservationNo` 조회 인자는 쓰지 않음. 404 `TNT_TENANT_NOT_FOUND`는 `ACC_TENANT_NOT_MANAGEABLE`로 거절 | 무응답·503 `TNT_SOURCE_UNAVAILABLE`이면 변경 API는 저장하지 않고 503 `ACC_TENANT_CHECK_UNAVAILABLE`. F-ACC-23은 기존 제한과 미완료 기록 유지 |
| 카카오·네이버(외부) | 인가 코드 교환, 식별자 조회 | 각 제공자 문서 | API-ACC-06·23·25·88 | 503 `ACC_SOCIAL_PROVIDER_UNAVAILABLE`. 처음부터 다시 |
| Octomo(외부) | 발신 번호·문자 확인 | POST /public/message/exists | 03·17·81. 번호와 임의 본문을 서버에서만 대조 | exists=false는 대기. 429·장애면 간격을 두고 기한 내 재확인, 인증 성공 처리 금지 |

가입 화면과 이관 첫 로그인 화면은 account가 준 `flowId`로 Policy F-POL-04 가입 필수 동의 대상 확인([API-POL-04](../policy/Policy_API명세서.md#api-pol-04) `POST /policy/signup-presentations`, `flowType`·`flowId`)을 직접 부른다. API-ACC-04에서 `FIRST_LOGIN_REQUIRED`를 받으면 새 `flowId`로 `FIRST_LOGIN` 목록을 조회하고 `PHONE` 목록과 선택은 사용하지 않는다. account는 이 API를 부르지 않는다. Tenant F-TNT-15 지자체 기본 정보 목록 조회([API-TNT-30](../tenant/Tenant_API명세서.md#api-tnt-30))도 부르지 않는다. 대조할 지자체는 계정 발급 이력의 번호로 찾는다.

탈퇴 시 mileage는 부르지 않는다(D-ACC-33). mileage는 EV-ACC-04를 받을 때 그때까지 저장한 이관분까지 함께 소멸시키고, 확정을 반영한 뒤의 이관은 거절한다(Mileage D-MIL-36). 앱이 탈퇴 전에 보여 주는 잔여 자산은 앱이 billing·mileage에 직접 묻는다.

## 4. 보내는 이벤트

토픽은 공통 규격 4.1의 `central.account.{이벤트}`다. 봉투는 `eventId`, `eventType`, `schemaVersion`, `occurredAt`, `tenantId`, `payload`이고 업무 변경과 같은 트랜잭션의 `outbox_event`로 남긴다. 지역 서비스(지역 rental, field-ops, integration)는 자기 지역으로 제한된 메시지만 처리한다. 같은 결과를 다시 보낼 때는 처음의 값 그대로 보낸다.

<a id="acc-region-topics" name="acc-region-topics"></a>

**지역 integration에 보내는 통지(토픽 이름 12/30 확정)와 권한 검증**

- [탈퇴 확정](#ev-acc-04)은 `central.account.withdrawal-confirmed-region-{tenantId}` 토픽으로 보낸다. [첫 로그인 완료](#ev-acc-12), [보류 변경](#ev-acc-13), [가입 대기 건 불일치 보류](#ev-acc-14)는 `central.account.first-login-completed-region-{tenantId}`를 함께 쓴다. 뒤의 세 이벤트는 `eventType`으로 구분한다. 공통 탈퇴 확정 토픽과 각 이벤트의 메시지 키·본문은 유지한다.
- account는 이관 요청을 원천 지자체별로 나눈다. 한 지역의 요청 번호만 `accountRequestIds`에 담고 같은 지자체 번호 세 자리(서울은 `001`)를 토픽 끝과 봉투의 `tenantId`에 쓴다. 발행 설정 `moduta.outbox.topics`에는 지역마다 `withdrawal-confirmed-region-001`, `first-login-completed-region-001`처럼 실제 번호를 붙인 이름을 등록한다.
- 지자체를 추가하면 두 토픽을 발행 목록에 반영하고 account의 두 pod를 차례로 다시 띄운다. 각 pod에 새 목록이 적용됐는지, 두 토픽이 실제로 생성됐는지 확인한다. 두 Pod에서 각각 두 토픽의 쓰기 권한과 실제 발행을 확인한다. 목록에 없는 토픽을 `Outbox.add`에 넘기면 같은 트랜잭션의 탈퇴 확정이나 첫 로그인, 이관 통지를 기록하는 가입 확정도 실패한다.
- D-ACC-51은 회원의 이관 기록이 남은 지자체를 탈퇴 확정 통지 대상에 포함한다. 재전송 대상도 처음과 같다. 철거 뒤에도 탈퇴 통지 대상이 남아 있거나 미발행·재전송 건이 있으면 해당 토픽을 발행 목록에 두고 쓰기 권한을 유지한다(안). 제거 조건은 7장에서 협의한다.
- [공통 설계 10.4](../공통_설계문서.md#104-따로-모여-정할-것)의 권한으로 지역을 분리한다. 지역 integration과 재전송 계정 모두 타 지역 원본·재시도·실패 토픽과 그룹에 접근할 수 없고 기존 공용 이관 통지 토픽도 읽을 수 없어야 한다.
- 최초 수신과 재처리 모두 원본 토픽의 세 자리 지자체 번호와 봉투의 `tenantId`, 수신 지역을 대조한다. 하나라도 없거나 다르면 회원 조회·저장·파기 전에 중단한다. 탈퇴로 닫힌 건은 뒤늦은 등록 응답이나 첫 로그인·보류 변경 통지로 다시 열지 않는다.

**[이관 실행계획 3장](../integration/Integration_이관실행계획.md#itg-region-check)의 시험 회원 준비와 운영 이관 시작 조건**

1. **시험 자료 준비** · 운영 DB·토픽·인증 정보와 격리된 시험 환경에서 가상 회원만 사용한다. 서울(`001`)과 대전(`002`)이 준비 상태일 때 각 지역에서 [API-ACC-61 이관 회원 사전 검사](#api-acc-61)를 마친 뒤 [API-ACC-62 이관 회원 등록](#api-acc-62)을 요청한다. 등록 직후 두 지역의 요청이 회원 번호 없이 WAITING인지 확인한다. 가입 완료 후 두 요청이 같은 회원 번호에 연결되는지 확인한다. 이미 가입한 회원을 신규 지자체 명단에 넣어 직접 연결도 확인한다.
2. **개시와 통지 시험** · 두 지역의 최초 활성 적용 확정(EV-TNT-02, `changeType = APPLY`, `operationStatus = ACTIVE`)을 반영해 개시 시각을 기록한다. 첫 로그인 완료(EV-ACC-12), 종전 등록 건 보류·정정 해제(EV-ACC-13), 가입 대기 건 불일치 보류(EV-ACC-14), 탈퇴 확정(EV-ACC-04)은 각각 별도 가상 회원으로 시험한다. 두 지역에 가입 대기 중인 회원이 가입할 때 서울만 일치하면 서울에는 EV-ACC-12, 대전에는 회원 번호 없는 EV-ACC-14만 도착해야 한다. 종전 계정의 부분 보류 시험은 서울에 이름만, 대전에 생년월일만 있는 동일 전화번호의 자료로 등록하고 첫 로그인 때 서울만 일치하도록 한다. 두 지역을 바꿔서도 시험한다. 각 지역은 자기 요청 번호만 수신하고 자기 실패 건만 해당 원본으로 재전송할 수 있어야 한다.
3. **운영 이관 전 확인** · 시험 환경의 결과만으로 운영 이관을 시작하지 않는다. 배포 대상 Account 두 Pod와 지역별 계정의 실제 권한은 운영 회원 자료를 넣기 전에 검증한다. 시험 환경에서 준비한 가상 통지를 사용해 각 Pod의 실제 발행, 서울·대전 양방향 구독·재전송과 접근 차단을 확인한다. 시험 통지가 운영 데이터나 권리 전송에 영향을 주지 않도록 격리할 수 없거나 검증이 끝나지 않으면 운영 회원의 사전 검사·등록을 보류한다.

<a id="ev-acc-01" name="ev-acc-01"></a>

### 4.1 EV-ACC-01 가입 동의 정리 요청

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `central.account.signup-consent-cleanup-requested` | signupRequestId | 1 | 가입 신청이 최종 거절됐을 때(S1 E2, F-ACC-30 E6), 10분 넘은 가입 처리 중 계정을 정리할 때(F-ACC-01 A1), F-ACC-24 미완료 가입·만료 자료 정리, F-ACC-29 이관 회원 일괄 등록 A1에서 마지막 건과 함께 진행 중이거나 승인된 첫 로그인 동의 파기. 신청마다 한 번 | policy(F-POL-12 미완료 가입 동의 정리) |

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| userId | string | Y | 회원 번호. policy의 API-POL-16에서는 `accountId`로 보낸 값 |
| signupRequestId | string | Y | 가입 요청 번호 |
| flowType | string | Y | 절차 유형. `PHONE`, `FIRST_LOGIN` |
| reason | string | Y | `REJECTED` 최종 거절, `STALE` 10분 넘은 미완료 신청 정리, `CLEANUP` 정각 정리 또는 이관 계정 파기 |

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1632811",
  "eventType": "EV-ACC-01",
  "schemaVersion": 1,
  "occurredAt": "2026-12-19T11:00:00+09:00",
  "tenantId": null,
  "payload": {
    "userId": "0193d4e7-1da0-7fa4-a501-f4c7b1632004",
    "signupRequestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632104",
    "flowType": "PHONE",
    "reason": "CLEANUP"
  }
}
```

<a id="ev-acc-02" name="ev-acc-02"></a>

### 4.2 EV-ACC-02 세션 종료

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `central.account.session-ended` | accountId | 1 | 시민·배송기사의 세션을 실제로 끝냈을 때. 끝낸 세션마다 한 번. 자연 만료에는 보내지 않음(받는 쪽이 절대 만료 시각으로 판단) | notification(F-NTF-04 계정 이벤트에 따른 푸시 등록 정리) |

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| accountId | string | Y | 계정 번호 |
| roleCode | string | Y | `CITIZEN`, `DRIVER`. 관리자 세션은 보내지 않음 |
| sessionId | string | Y | 종료된 세션 번호 |
| endedAt | string | Y | 종료 시각 |
| reason | string | Y | `NEW_LOGIN` 새 로그인(F-ACC-02·03), `LOGOUT`(F-ACC-05), `TOKEN_REUSED` 재사용 탐지(F-ACC-04 E2), `PASSWORD_RESET`(F-ACC-06), `PHONE_CHANGED`(F-ACC-32 시민 전화번호 변경), `ACCOUNT_RECOVERED`(F-ACC-33 시민 계정 복구), `FIRST_CHANGE` 최초 변경 뒤 제한 세션 종료(F-ACC-07 A1), `REISSUE` 임시 비밀번호 재발급(F-ACC-16), `STOP_CONFIRMED` 기사 중지 확정(F-ACC-17·25), `WITHDRAWAL_CONFIRMED` 탈퇴 확정(F-ACC-09·26), `TENANT_ENDED` 운영 종료(F-ACC-23), `SIGNING_KEY_REVOKED` 서명키 긴급 폐기(F-ACC-19) |

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1632812",
  "eventType": "EV-ACC-02",
  "schemaVersion": 1,
  "occurredAt": "2026-12-19T12:00:00+09:00",
  "tenantId": null,
  "payload": {
    "accountId": "0193d4e7-1da0-7fa4-a501-f4c7b1632001",
    "roleCode": "CITIZEN",
    "sessionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632202",
    "endedAt": "2026-12-19T12:00:00+09:00",
    "reason": "LOGOUT"
  }
}
```

<a id="ev-acc-03" name="ev-acc-03"></a>

### 4.3 EV-ACC-03 탈퇴 취소

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `central.account.withdrawal-canceled` | userId | 1 | 탈퇴가 최종 거절돼 정상으로 되돌렸을 때(F-ACC-09 A2, F-ACC-26 3단계). F-ACC-26 4단계가 누락 복구로 같은 값을 다시 보냄 | 중앙 rental(F-RNT-27 탈퇴 잠금 해제), billing(F-BIL-20 회원 탈퇴 취소와 확정), 지역 integration(탈퇴 처리 중으로 거절됐던 미저장 이용권만 다시 요청) |

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| userId | string | Y | 회원 번호 |
| withdrawalRequestId | string | Y | 탈퇴 요청 번호. 받는 쪽은 자기가 기록한 번호와 같을 때만 해제 |

취소 시각은 봉투의 `occurredAt`이다. F-ACC-26 시민 탈퇴 결과 재확인 4단계에서 누락을 복구할 때는 최초 `occurredAt`을 유지하고 새 `eventId`에 같은 payload를 쓰고, 받는 쪽은 회원 번호와 탈퇴 요청 번호로 한 번만 처리한다(D-ACC-38).

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1632813",
  "eventType": "EV-ACC-03",
  "schemaVersion": 1,
  "occurredAt": "2026-12-19T18:00:03+09:00",
  "tenantId": null,
  "payload": {
    "userId": "0193d4e7-1da0-7fa4-a501-f4c7b1632001",
    "withdrawalRequestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632701"
  }
}
```

<a id="ev-acc-04" name="ev-acc-04"></a>

### 4.4 EV-ACC-04 탈퇴 확정

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `central.account.withdrawal-confirmed` | userId | 1 | 두 잠금이 승인돼 계정을 `WITHDRAWN`으로 바꿨을 때(F-ACC-09 5단계, F-ACC-26 3단계). F-ACC-26 4단계와 API-ACC-54가 같은 확정 내용으로 다시 보냄 | 중앙 rental·지역 rental(F-RNT-27 탈퇴 잠금, F-RNT-34), billing(F-BIL-20), mileage(F-MIL-09 회원 탈퇴 마일리지 소멸), notification(F-NTF-04), policy(F-POL-15 탈퇴 회원 이력 정리와 만료 파기) |
| `central.account.withdrawal-confirmed-region-{tenantId}` | userId | 1 | 위와 같은 때. 그 회원의 이관 기록이 있는 지자체마다 한 건. 봉투의 `tenantId`가 그 지자체 | 그 지자체의 지역 integration(미처리 이관 건 종료와 임시 자료 파기) |

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| userId | string | Y | 회원 번호 |
| withdrawalRequestId | string | Y | 탈퇴 요청 번호 |
| confirmedAt | string | Y | 탈퇴 확정 시각. 계정이 `WITHDRAWN`이 된 시각이고 다시 보내도 처음 값 |
| accountRequestIds[] | array | N | 지역 토픽에서는 필수. 공통 토픽에서는 제외. 그 지자체의 계정 요청 번호 목록. 등록 응답을 받지 못한 건도 포함. 다른 지자체의 번호는 넣지 않음 |

- F-ACC-26 시민 탈퇴 결과 재확인 4단계의 **자동 재전송**은 최초 발행한 토픽마다 같은 메시지 키·`tenantId`·payload와 새 `eventId`를 쓴다. 봉투의 `occurredAt`은 최초 확정 때의 값을 유지한다. 충돌 건을 만들거나 닫지 않는다.
- 배정된 충돌 건의 **담당자 재전송**([API-ACC-54 탈퇴 확정 통지 재전송](#api-acc-54))은 공통·지역 토픽 모두 봉투의 `occurredAt`에 재전송 시각을 담는다. 자동 재전송과 마찬가지로 payload의 `confirmedAt`은 최초 확정 시각을 유지한다.
- 공통 토픽에는 이관 정보를 넣지 않는다. 지역 integration은 지역 토픽만 읽고, 회원 번호를 받기 전이어도 계정 요청 번호로 미처리 건을 닫는다. 중복 통지는 같은 탈퇴 요청으로 한 번만 처리하고, 늦게 온 등록 응답으로 닫힌 건을 다시 열지 않는다(D-ACC-51, 공통 설계 10.4). 지역 integration은 자기 지자체의 통지만 읽을 수 있다. [지역별 발행·구독 검증](#acc-region-topics)은 integration·인프라팀과 진행한다.
- account는 개인정보를 파기하기 전에 지역별 계정 요청 번호를 탈퇴 요청에 묶어 둔다. 연결 건과 확정 시점의 본인 일치 보류·가입 대기 건을 포함한다. 인증 전화번호와 원천에 있는 이름·생년월일 중 하나 이상을 대조해 있는 항목이 모두 일치해야 미연결 건을 포함한다. 기간 수신 여부는 따지지 않는다. 번호만 일치·불일치·정보 부족은 제외하고, 필요한 키·암호문 확인 장애 시 확정과 파기를 보류한다. 해당 원천의 중복 접수 번호도 지역별 목록에 한 번씩 담는다(D-ACC-95). 이관 기록이 없는 회원은 지역 토픽에 보내지 않는다.
- mileage는 이 이벤트를 반영할 때 그때까지 저장한 이관분까지 소멸시킨다. account는 이관 보류를 묻지 않는다(D-ACC-45, Mileage D-MIL-36).

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1632801",
  "eventType": "EV-ACC-04",
  "schemaVersion": 1,
  "occurredAt": "2026-12-19T18:00:04+09:00",
  "tenantId": null,
  "payload": {
    "userId": "0193d4e7-1da0-7fa4-a501-f4c7b1632001",
    "withdrawalRequestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632701",
    "confirmedAt": "2026-12-19T18:00:04+09:00"
  }
}
```

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1632802",
  "eventType": "EV-ACC-04",
  "schemaVersion": 1,
  "occurredAt": "2026-12-19T18:00:04+09:00",
  "tenantId": "001",
  "payload": {
    "userId": "0193d4e7-1da0-7fa4-a501-f4c7b1632001",
    "withdrawalRequestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632701",
    "confirmedAt": "2026-12-19T18:00:04+09:00",
    "accountRequestIds": ["0193d4e7-1da0-7fa4-a501-f4c7b1632601"]
  }
}
```

<a id="ev-acc-05" name="ev-acc-05"></a>

### 4.5 EV-ACC-05 배송기사 계정 상태 변경

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `central.account.driver-status-changed` | driverId | 1 | 계정 변경 버전이 오를 때마다. 발급(F-ACC-14), 정보 수정·재개(F-ACC-16), 중지 접수·확정·거절 원복(F-ACC-17·25), 운영 종료 중지(F-ACC-23). 봉투의 `tenantId`는 소속 지자체 | 그 지자체의 지역 field-ops(F-FOP-11 사본 반영, F-FOP-10 기사 재개 반영) |

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| driverId | string | Y | 기사 계정 번호 |
| tenantId | string | Y | 소속 지자체 번호 |
| name | string | Y | 이름 |
| phone | string | Y | 연락처. field-ops는 저장하지 않음 |
| accountStatus | string | Y | `ACTIVE`, `STOPPING`, `STOPPED` |
| stopRequestId | string | N | 지금 걸린 중지 요청 번호. `STOPPING`이거나 관리자 중지일 때. 그 밖은 null |
| lastResumedStopRequestId | string | N | 마지막으로 재개한 중지 요청 번호. 재개한 적이 없으면 null |
| accountVersion | integer | Y | 계정 변경 버전. 받는 쪽은 사본보다 큰 것만 반영 |

field-ops는 `lastResumedStopRequestId`가 저장한 잠금 번호와 같을 때만 업무 시작·배정 제한을 푼다. `accountStatus`가 `ACTIVE`라는 것만으로는 풀지 않는다. 놓친 이벤트는 API-ACC-59·60의 하루 한 번 대조로 채운다.

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1632814",
  "eventType": "EV-ACC-05",
  "schemaVersion": 1,
  "occurredAt": "2026-12-19T16:40:00+09:00",
  "tenantId": "001",
  "payload": {
    "driverId": "0193d4e7-1da0-7fa4-a501-f4c7b1632020",
    "tenantId": "001",
    "name": "최기사",
    "phone": "01087654321",
    "accountStatus": "ACTIVE",
    "stopRequestId": null,
    "lastResumedStopRequestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632401",
    "accountVersion": 6
  }
}
```

<a id="ev-acc-06" name="ev-acc-06"></a>

### 4.6 EV-ACC-06 감사 기록

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `central.account.audit-recorded` | auditId | 1 | 로그인·로그아웃·재사용 탐지, 시민 아이디 안내, 번호 변경·계정 복구·복구 코드 재발급, 비밀번호 변경·재설정, 가입·첫 로그인 전환, 탈퇴 접수·확정·원복, 계정 발급·중지·재개·교체·재발급, 관리자·배송기사 계정 조회, 이용자 최소 정보 조회, 수동 운영, 이관 등록. 변경마다 한 번 | 인프라 통합 수집처 |

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| auditId | string | Y | 감사 기록 번호. `audit_receipt`로 발행과 저장 결과를 하루 한 번 대조(제안) |
| action | string | Y | 행위 코드. `LOGIN`, `LOGOUT`, `TOKEN_REUSE_DETECTED`, `PASSWORD_CHANGED`, `PASSWORD_RESET`, `PHONE_CHANGED`(F-ACC-32 시민 전화번호 변경), `ACCOUNT_RECOVERED`(F-ACC-33 시민 계정 복구), `SIGNUP_COMPLETED`, `FIRST_LOGIN_COMPLETED`, `SOCIAL_LINKED`, `SOCIAL_UNLINKED`, `RECOVERY_CODE_REISSUED`, `WITHDRAWAL_ACCEPTED`, `WITHDRAWAL_CONFIRMED`, `WITHDRAWAL_RESTORED`, `WITHDRAWAL_CONFIRM_REPLAYED`, `MANUAL_CHECK_OPENED`(확정 통지 충돌 건 등록), `MANUAL_CHECK_ASSIGNED`(배정·재배정·해제), `MANUAL_CHECK_RECHECKED`(담당자의 재확인 실행), `ACCOUNT_ISSUED`, `ACCOUNT_STOPPED`, `ACCOUNT_RESUMED`, `ACCOUNT_REPLACED`, `PASSWORD_REISSUED`, `DRIVER_UPDATED`, `STAFF_LOOKUP`(관리자·배송기사 계정 조회. 검색어·이름·연락처는 기록하지 않음), `USER_LOOKUP`, `LOGIN_ID_LOOKUP`(F-ACC-36 시민 아이디 안내 성공. 아이디와 본인 확인 입력값 제외), `MIGRATION_REGISTERED`, `TENANT_END_APPLIED` |
| actorType | string | Y | `USER`, `SERVICE`, `SYSTEM` |
| actorId | string | Y | 수행한 계정 번호나 서비스 식별자(`central.tenant`, `001.integration`) |
| actorRole | string | N | 수행자의 역할 코드 |
| targetAccountId | string | N | 대상 계정 번호. 번호 변경 시 본인은 actorId로 기록하고 첫 로그인 전 계정을 닫으면 그 계정 번호를 대상에 기록한다 |
| tenantId | string | N | 대상 지자체 번호 |
| result | string | Y | `SUCCESS`, `REJECTED`, `HELD`. 재확인 실행이 미확정으로 끝나면 `HELD` |
| manualCheckId | string | N | 수동 확인 건 번호. 수동 확인 건의 등록·배정·재확인 실행·확정 통지 재전송일 때 |
| reason | string | N | 사유. 개인정보·비밀번호·토큰·증표는 넣지 않음. 담당자 교체·임시 비밀번호 재발급은 사유 분류만 보내고 자유 입력 원문은 보내지 않음 |
| requestId | string | N | 요청 추적 번호 |

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1632815",
  "eventType": "EV-ACC-06",
  "schemaVersion": 1,
  "occurredAt": "2026-12-19T15:00:05+09:00",
  "tenantId": "001",
  "payload": {
    "auditId": "0193d4e7-1da0-7fa4-a501-f4c7b1632821",
    "action": "ACCOUNT_STOPPED",
    "actorType": "USER",
    "actorId": "0193d4e7-1da0-7fa4-a501-f4c7b1632010",
    "actorRole": "TENANT_MASTER",
    "targetAccountId": "0193d4e7-1da0-7fa4-a501-f4c7b1632020",
    "tenantId": "001",
    "result": "SUCCESS",
    "reason": "계약 종료에 따른 계정 중지",
    "requestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632921"
  }
}
```

<a id="ev-acc-07" name="ev-acc-07"></a>

### 4.7 EV-ACC-07 지자체 MASTER 최초 비밀번호 변경

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `central.account.tenant-master-password-changed` | tenantId | 1 | 지자체별로 MASTER가 처음 비밀번호를 변경할 때(F-ACC-07 A1-2). 준비 대기 중 재발급과 변경은 기존 통지와 재시도 횟수를 유지함. [구버전 원본이 없는 경우](#acc-legacy-ready)에만 같은 MASTER의 재변경 후 등록 대기를 확인해 새 통지를 한 번 발행함. F-ACC-23이 준비 확인 대기 건을 다시 확인했는데 tenant가 아직 등록 대기면 같은 `eventId`와 payload로 다시 보냄. 준비 확인 전까지 최초 번호·본문·토픽·발생 시각을 `tenant_followup.pending_work`에 보관 | tenant(F-TNT-11 준비 전환) |

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| tenantId | string | Y | 지자체 번호 |
| accountId | string | Y | 지자체 MASTER 계정 번호 |
| changedAt | string | Y | 최초 변경 완료 시각. 구버전 원본 유실로 새로 발행하는 경우에는 재발급 후 변경 완료 시각 |

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1632816",
  "eventType": "EV-ACC-07",
  "schemaVersion": 1,
  "occurredAt": "2026-12-19T10:05:00+09:00",
  "tenantId": "001",
  "payload": {
    "tenantId": "001",
    "accountId": "0193d4e7-1da0-7fa4-a501-f4c7b1632010",
    "changedAt": "2026-12-19T10:05:00+09:00"
  }
}
```

<a id="ev-acc-08" name="ev-acc-08"></a>

### 4.8 EV-ACC-08 청구 운영 담당자 계정 상태 변경

기능명세서 0.6의 EV-ACC-08이다(12/19 번호 확정).

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `central.account.billing-operator-status-changed` | accountId | 1 | 청구 운영 담당자를 새로 발급(API-ACC-43), 중지(API-ACC-47), 재개(API-ACC-48)했을 때 각 한 번. 같은 요청의 재시도와 기존 결과 반환에는 보내지 않음 | billing(F-BIL-21 미결 결제·환불 상태 확인의 담당자 상태 반영), notification(F-NTF-03 알림 저장 및 전송) |

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| accountId | string | Y | 청구 담당 계정 번호 |
| status | string | Y | `ACTIVE` 사용, `STOPPED` 중지 |
| stateVersion | integer | Y | 계정 상태 버전. 계정마다 커지고 받는 쪽은 더 큰 버전만 반영 |
| changedAt | string | Y | 상태가 바뀐 시각 |

발급·중지·재개를 한 번씩 하면 버전은 세 개다. 재개 전 세션에는 새 버전을 덧씌우지 않으므로, 그 세션의 `X-Account-Status-Version`은 옛 값으로 남아 billing과 notification이 거절한다. 놓친 이벤트는 billing이 API-ACC-64로 하루 한 번 대조한다.

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1632817",
  "eventType": "EV-ACC-08",
  "schemaVersion": 1,
  "occurredAt": "2026-12-19T14:10:00+09:00",
  "tenantId": null,
  "payload": {
    "accountId": "0193d4e7-1da0-7fa4-a501-f4c7b1632031",
    "status": "STOPPED",
    "stateVersion": 2,
    "changedAt": "2026-12-19T14:10:00+09:00"
  }
}
```

<a id="ev-acc-09" name="ev-acc-09"></a>

### 4.9 EV-ACC-09 기사 계정 중지의 뒤늦은 거절

기능명세서 0.6의 EV-ACC-09다(12/19 번호 확정). 공통 설계 10.3의 여덟 항목을 담는다.

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `central.account.alert-requested` | causeId | 1 | API-ACC-40이 `PENDING` 응답을 결정한 기록(`pending_response_at`)이 있는 중지 요청이 현장의 최종 거절로 원복됐을 때. 중지 요청마다 한 번 | notification(요청한 지자체 MASTER 한 명의 웹 알림함과 조건부 팝업) |

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| alertType | string | Y | `ACC_DRIVER_STOP_REJECTED_LATE` |
| targetRoles | string[] | Y | `["TENANT_MASTER"]` |
| targetTenantId | string | Y | 지자체 번호 |
| requesterId | string | Y | 중지를 요청한 지자체 MASTER의 계정 번호. billing EV-BIL-03의 `assigneeId`(배정받은 담당자)와 뜻이 달라 이름을 나눴다. 지자체 MASTER는 지자체마다 한 계정(`tnt_{지자체 번호}_master`)이라 `targetRoles` + `targetTenantId`로 전달해도 같은 계정에 간다. notification이 한 계정 대상을 따로 두지 않아도 됨 |
| occurredAt | string | Y | 거절 확정 시각 |
| validUntil | string | Y | 발송 유효 시각. 거절 확정 시각 + 24시간(안) |
| priority | string | Y | `NORMAL` |
| causeId | string | Y | 중지 요청 번호 |
| businessId | string | Y | 중지 요청 번호 |
| params | object | Y | `driverId`, `rejectReason`(`ON_DUTY`, `LOADED`, `OTHER_LOCK`), `loadCount`(`LOADED`일 때만 값, 아니면 null) |

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1632818",
  "eventType": "EV-ACC-09",
  "schemaVersion": 1,
  "occurredAt": "2026-12-19T16:15:00+09:00",
  "tenantId": "001",
  "payload": {
    "alertType": "ACC_DRIVER_STOP_REJECTED_LATE",
    "targetRoles": ["TENANT_MASTER"],
    "targetTenantId": "001",
    "requesterId": "0193d4e7-1da0-7fa4-a501-f4c7b1632010",
    "occurredAt": "2026-12-19T16:15:00+09:00",
    "validUntil": "2026-12-20T16:15:00+09:00",
    "priority": "NORMAL",
    "causeId": "0193d4e7-1da0-7fa4-a501-f4c7b1632402",
    "businessId": "0193d4e7-1da0-7fa4-a501-f4c7b1632402",
    "params": { "driverId": "0193d4e7-1da0-7fa4-a501-f4c7b1632020", "rejectReason": "LOADED", "loadCount": 3 }
  }
}
```

<a id="ev-com-01" name="ev-com-01"></a>

### 4.10 EV-COM-01 운영 경보 요청

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `central.account.ops-alert-requested` | causeId | 1 | 아래 종류 표. 원인마다 한 번 | notification(ROOT 운영 채널) |

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| alertType | string | Y | 경보 종류. 아래 표 |
| target | string | Y | `ROOT` 고정 |
| occurredAt | string | Y | 경보 조건을 처음 충족한 시각 |
| validUntil | string | Y | 최초 요청 시각 + 24시간(안). 다시 보내도 늘리지 않음 |
| priority | string | Y | `URGENT` |
| causeId | string | Y | 원인 번호 |
| businessId | string | Y | 업무 번호 |
| params | object | Y | 문구에 필요한 값. 전화번호·이름·생년월일은 넣지 않음 |

| alertType | 발행 시점·기능 | causeId | 봉투 `tenantId` | params |
|---|---|---|---|---|
| ACC_DRIVER_STOP_UNRESOLVED | F-ACC-25 배송기사 계정 중지 결과 재확인 E1(자동 확인 10회 뒤에도 미확정 또는 기사 미발견·요청 충돌) | 중지 요청 번호 | 원 중지 요청의 지자체 번호 | `tenantId`(봉투와 같음), `driverId`, `checkCount` |
| ACC_WITHDRAWAL_UNRESOLVED | F-ACC-26 시민 탈퇴 결과 재확인 E1(자동 확인을 마쳐도 미확정) | 탈퇴 요청 번호 | `null` | `rentalLock`, `billingLock`, `checkCount`. `tenantId` 필드 없음 |
| ACC_TENANT_FOLLOWUP_FAILED | F-ACC-23 지자체 상태 변경 반영 E2(운영 종료의 계정 처리를 자동으로 끝내지 못함) | `{지자체 번호}:{상태 변경 번호}` | 후속 처리를 하는 지자체 번호 | `tenantId`(봉투와 같음), `changeNo`, `pendingCount` |

ROOT 경보로 수동 확인 권한이 생기지 않는다. 수동 확인은 배정받은 account 운영 담당자가 한다(R-ACC-09).

예를 들어 지자체 `002`의 기사 중지 미확정 경보와 종료 후속 처리 실패 경보는 봉투 `tenantId`와 본문 `params.tenantId`에 모두 `"002"`를 넣는다. 아래는 지자체와 무관한 시민 탈퇴 미확정 경보다.

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1632819",
  "eventType": "EV-COM-01",
  "schemaVersion": 1,
  "occurredAt": "2026-12-19T19:40:00+09:00",
  "tenantId": null,
  "payload": {
    "alertType": "ACC_WITHDRAWAL_UNRESOLVED",
    "target": "ROOT",
    "occurredAt": "2026-12-19T19:40:00+09:00",
    "validUntil": "2026-12-20T19:40:00+09:00",
    "priority": "URGENT",
    "causeId": "0193d4e7-1da0-7fa4-a501-f4c7b1632701",
    "businessId": "0193d4e7-1da0-7fa4-a501-f4c7b1632701",
    "params": { "rentalLock": "APPROVED", "billingLock": "UNKNOWN", "checkCount": 10 }
  }
}
```


<a id="ev-acc-11" name="ev-acc-11"></a>

### 4.11 EV-ACC-11 시민 계정 보안 변경

`central.account.account-security-changed` · notification F-NTF-03. 대상은 본인 한 명이다. 원인 번호·대상·종류·발행자로 중복 제거한다. 최초 요청부터 24시간 미만에만 알림함과 유효 기기 푸시를 허용한다. params.action은 SOCIAL_LINKED, SOCIAL_UNLINKED, PHONE_CHANGED, PASSWORD_RESET, ACCOUNT_RECOVERED, RECOVERY_CODE_REISSUED, MIGRATION_LINKED 중 하나다. 소셜 연결·해제는 실제 변경 시에만 보낸다. MIGRATION_LINKED와 과거 PHONE_DETACHED 재처리는 알림함에만 남기는 안이다. 이관 연결이 늦어지면 실제 연결을 확정한 때를 최초 알림 요청 시각으로 삼는다. 봉투와 본문의 `occurredAt`은 이 시각이고 `validUntil`은 24시간 뒤다. 가입·번호 변경·복구 거절은 번호 분리 통지를 만들지 않는다. 코드·번호·증빙은 전달하지 않는다.

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `central.account.account-security-changed` | causeId | 1 | 보안 변경 확정 F-ACC-06·27·32~34, 소셜 연결·해제(F-ACC-27), F-ACC-29 연결, F-ACC-32 A3 연결 | notification |

| 필드 | 타입 | 필수 | 뜻 |
|---|---|---|---|
| alertType | string | Y | 변경 유형 ACCOUNT_SECURITY |
| targetUserId | string | Y | 본인 계정 |
| occurredAt | string | Y | 업무 시각 |
| validUntil | string | Y | 최초 요청 후 24시간 |
| priority | string | Y | NORMAL |
| causeId | string | Y | 최초 변경 번호 |
| businessId | string | Y | 같은 변경 번호 |
| params.action | string | Y | 허용된 변경 사유 한 가지 |

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1632411",
  "eventType": "EV-ACC-11",
  "schemaVersion": 1,
  "occurredAt": "2026-12-19T16:15:00+09:00",
  "tenantId": null,
  "payload": {
    "alertType": "ACCOUNT_SECURITY",
    "targetUserId": "0193d4e7-1da0-7fa4-a501-f4c7b1632403",
    "occurredAt": "2026-12-19T16:15:00+09:00",
    "validUntil": "2026-12-20T16:15:00+09:00",
    "priority": "NORMAL",
    "causeId": "0193d4e7-1da0-7fa4-a501-f4c7b1632402",
    "businessId": "0193d4e7-1da0-7fa4-a501-f4c7b1632402",
    "params": {
      "action": "PHONE_CHANGED"
    }
  }
}
```

<a id="ev-acc-12" name="ev-acc-12"></a>

### 4.12 EV-ACC-12 이관 회원 첫 로그인 완료 (안)

기간을 뒤늦게 받아 대기 건을 처음 연결하면 실제 연결 확정 시각으로 만료를 판정한다. 이 시각을 `completedAt`과 API-ACC-62의 `firstLoginCompletedAt`에 기록한다. 가입 당시 원천 확인 장애로 보류했다가 최초 요청을 재확인해 연결하면 `completedAt`과 API-ACC-62의 `firstLoginCompletedAt`은 가입 확정 시각을 유지한다. 본인에게 보내는 [EV-ACC-11](#ev-acc-11)의 알림 시각은 실제 연결 확정 시각이다.

신규 이관 건은 F-ACC-01 시민 전화번호 회원가입 확정, F-ACC-32 시민 전화번호 변경 후 가입 대기 재대조, F-ACC-29 이관 회원 일괄 등록 A2의 고객센터 PASS 확인, E4의 탈퇴 원복 직후 또는 복구 시 재대조, E8의 가입 대기 뒤 정정 또는 P5의 기간 수신 후 재대조로 처음 연결할 때 보낸다. 전화번호 단독 보류의 고객센터 확인 건은 integration의 등록 재호출 없이 account가 직접 연결하고 같은 거래에서 완료 통지를 기록한다. 증빙과 그 참조는 통지에 담지 않는다. 가입 대기 뒤 정정은 실제 연결 시각과 새 요청 번호를 담는다. `previousUserId`는 null이다. integration은 해당 지자체의 요청 번호로 대기·PASS 보류 건에 회원 번호를 처음 채운다. 이미 회원 번호가 다르게 확정된 건은 덮어쓰지 않는다.

종전 이관 경로에서는 첫 로그인 전 계정이 F-ACC-30 이관 회원 첫 로그인으로 정상 전환될 때 보낸다(D-ACC-66). [종전 첫 로그인 뒤 최초 기간을 받은 미완료 건](#acc-late-retention)이 만료 전에 일치하면 개시 전에도 해당 건의 실제 재대조 시각으로 한 번 보낸다. 개시·활성·기한을 확인한 뒤 권리를 전송한다. F-ACC-32 시민 전화번호 변경 A3 또는 F-ACC-33 시민 계정 복구로 첫 로그인 전 계정의 이관 건을 넘겨받을 때도 보낸다(D-ACC-72). 이때 `userId`는 넘겨받은 회원, `previousUserId`(안)는 닫은 첫 로그인 전 계정이고 옮긴 건이 있는 지자체에만 보낸다. 정상 전환과 넘겨받기 모두 건별로 판정하며 확정 시각이 해당 건의 보관 만료 시각과 같거나 늦으면 제외한다(D-ACC-80). 이번에 완료한 등록 건이 있는 지자체마다 한 건씩 따로 보내고, 한 건에는 그 지자체에서 이번에 완료한 계정 요청 번호만 담아 다른 지역의 번호가 보이지 않게 한다(EV-ACC-04의 지역 통지와 같은 방식). 받은 지역 integration은 그 회원의 이용권·완료 대여 이력·마일리지를 담당 서비스에 보내기 시작한다(F-ACC-29 P1). 서비스 개시 전인 지자체의 자료는 개시 뒤에 보낸다. 처음부터 정상 계정에 직접 연결된 건, 철회로 닫힌 건, 대조 불일치로 보류한 건에는 보내지 않는다. 정상 전환 후 정정으로 보류가 풀린 건도 EV-ACC-13과 API-ACC-62로 확인한다(D-ACC-84). [지역별 토픽](#acc-region-topics)의 권한 검증과 연동 필드는 7장에서 다룬다.

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `central.account.first-login-completed-region-{tenantId}` | tenantId + userId | 1 | 가입 완료·번호 변경·기간 수신 후 재대조·기관 정정판과 권리 확인·고객센터 확인으로 대기 건을 연결한 거래 또는 종전 API-ACC-19의 정상 전환과 같은 트랜잭션(F-ACC-30 5단계). API-ACC-82·83·91의 이관 건 넘겨받기와 같은 트랜잭션(F-ACC-32 A3·F-ACC-33) | 해당 지역 integration(F-ITG-09·15, 안) |

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| userId | string | Y | 모두타 회원 번호 |
| completedAt | string | Y | 가입 완료·기관 정정판과 권리 확인·고객센터 확인으로 연결한 시각 또는 종전 정상 전환 시각. 넘겨받은 경우는 번호 변경·계정 복구를 확정한 시각. API-ACC-62의 `firstLoginCompletedAt`과 같은 값. 재전송해도 처음 값 |
| accountRequestIds[] | array | Y | 봉투 `tenantId` 지역의 계정 요청 번호 목록. 이번에 완료한 건 1개 이상. 만료된 건은 제외하고 빈 목록은 발행하지 않음 |
| previousUserId | string | N | 닫은 첫 로그인 전 계정의 회원 번호(안). 넘겨받은 경우에만 담고 그 밖에는 null(F-ACC-32 A3, D-ACC-72) |

- 중복은 `eventId`, 또는 회원 번호와 계정 요청 번호로 거른다. 순서 비교가 필요한 값은 없다(한 계정 요청에 한 번. 이미 정상인 회원이 다른 건을 넘겨받으면 그 회원 번호로 한 번 더 나가지만 계정 요청 번호가 다르다).
- `previousUserId`가 있으면 integration은 `accountRequestIds[]`의 등록 건 가운데 저장한 회원 번호가 `previousUserId`와 같고 첫 로그인 대기인 건만 회원 번호를 `userId`로 바꾸고 대기를 푼다. 이미 `userId`로 바뀐 건은 다시 바꾸지 않는다.
- 가입 대기·PASS 보류 뒤 연결 통지를 놓치면 API-ACC-94의 요청 번호로 API-ACC-62를 재확인한다. 종전 통지를 놓친 건은 그 회원이 이관 진행 조회를 열 때 integration이 같은 요청 번호·내용과 새 묶음 키로 API-ACC-62를 다시 불러 `isFirstLoginPending`과 `firstLoginCompletedAt`으로 확인한다. 주기 작업은 두지 않는다. 넘겨받은 건은 재확인 응답의 `userId`가 넘겨받은 회원이므로 integration이 대기 중인 건의 회원 번호를 그 값으로 바꾼다. 다만 integration의 등록 건에는 닫은 회원 번호가 남아 있어 넘겨받은 회원의 조회로는 재확인할 건을 찾지 못한다. 그래서 integration은 본인 건이 이미 있어도 이관 진행 조회마다 [API-ACC-94](#api-acc-94)로 그 회원의 계정 요청 번호를 받아 재확인한다.

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1632412",
  "eventType": "EV-ACC-12",
  "schemaVersion": 1,
  "occurredAt": "2027-01-04T09:12:00+09:00",
  "tenantId": "001",
  "payload": {
    "userId": "0193d4e7-1da0-7fa4-a501-f4c7b1632003",
    "completedAt": "2027-01-04T09:12:00+09:00",
    "accountRequestIds": ["0193d4e7-1da0-7fa4-a501-f4c7b1632601"],
    "previousUserId": null
  }
}
```

<a id="ev-acc-13" name="ev-acc-13"></a>

### 4.13 EV-ACC-13 이관 건 보류 변경 (안)

첫 로그인 완료 때 일부 이관 건만 불일치해 보류하거나, 기관 정정본을 확인해 해당 보류를 풀면 보낸다(D-ACC-74·84). 종전 `PHONE_INVALID` 보류의 재전송과 정정 후 해제도 유지한다. 미등록 보류·거절, 전부 불일치한 인증 시도, 가입·번호 변경·계정 복구 거절로는 보내지 않는다. 첫 로그인 완료(EV-ACC-12)와 토픽·메시지 키는 같고 봉투의 `eventType`으로 구분한다. 지자체·회원·사유·변경 종류별로 나눠 해당 지자체에만 보내며 이름·전화번호·생년월일은 담지 않는다. 운영 종료로 닫힌 건에는 보내지 않는다. 새 사유와 처리 방식은 integration과 맞출 연동안이다(7장).

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `central.account.first-login-completed-region-{tenantId}` | tenantId + userId | 1 | API-ACC-19 부분 보류, API-ACC-62 정정 후 해제 때 같은 트랜잭션에 통지를 저장한다. 종전 `PHONE_INVALID` 보류 통지는 재전송만 허용한다 | 해당 지역 integration(F-ITG-09·12·15, 안) |

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| userId | string | Y | 해당 건의 등록 당시 회원 번호. 일부만 일치해 정상 전환한 계정 또는 종전 번호 보류가 남은 첫 로그인 전 계정 |
| accountRequestIds[] | array | Y | 봉투 `tenantId` 지역에서 보류가 바뀐 계정 요청 번호 목록. 1개 이상 |
| changeType | string | Y | `HELD` 보류 전환, `RELEASED` 보류 해제 |
| holdReason | string | Y | `NAME_MISMATCH`, `BIRTH_DATE_MISMATCH` 또는 종전 `PHONE_INVALID`. `RELEASED`면 해제한 사유 |
| changedAt | string | Y | 보류로 바꾸거나 푼 시각. 재전송해도 처음 값 |

- 중복은 `eventId`로 거른다. 받는 쪽은 `changedAt`이 그 건에 마지막으로 반영한 값보다 늦을 때만 반영해, 같은 통지와 늦게 온 이전 통지를 버린다. 지자체·요청·회원이 맞는 건만 반영한다. 종료한 건과 이미 완료한 건은 다시 열지 않는다.
- `HELD`는 해당 요청만 본인 조회와 권리 전송에서 제외한다. `RELEASED`는 동일 사유의 보류만 풀고 새 묶음 키와 기존 요청 번호·내용으로 API-ACC-62를 다시 확인한다. 정상 계정의 정정 건은 대기 여부가 false이고 현재 소유자·원천 참조가 일치해야 개시 뒤 전송한다. 종전 번호 보류를 푼 첫 로그인 전 계정은 계속 대기한다. 통지 누락도 같은 재확인으로 복구한다. 주기 작업은 두지 않는다.
- 지자체 관리자에게는 account가 직접 알리지 않는다. 관리자는 integration F-ITG-12에서 원천 회원 참조(원본 위치)·보류 사유·시각만 본다.

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1632413",
  "eventType": "EV-ACC-13",
  "schemaVersion": 1,
  "occurredAt": "2027-01-04T09:12:00+09:00",
  "tenantId": "001",
  "payload": {
    "userId": "0193d4e7-1da0-7fa4-a501-f4c7b1632003",
    "accountRequestIds": ["0193d4e7-1da0-7fa4-a501-f4c7b1632603"],
    "changeType": "HELD",
    "holdReason": "BIRTH_DATE_MISMATCH",
    "changedAt": "2027-01-04T09:12:00+09:00"
  }
}
```

<a id="ev-acc-14" name="ev-acc-14"></a>

### 4.14 EV-ACC-14 가입 대기 건 불일치 보류 (안)

최초 접수 결과가 `WAITING`인 미연결 요청의 이름·생년월일 불일치가 확인되면 그 요청을 보류하는 트랜잭션에 한 건을 기록한다(D-ACC-87). 원천 자료 확인 장애에서 복구한 뒤 불일치가 확정된 경우도 같다. 명단 등록 즉시 확인한 불일치, PASS 보류, 자료 확인 장애 자체, 가입 거절, 철회·만료에는 보내지 않는다. 이미 회원 번호가 있는 종전 첫 로그인 건은 [EV-ACC-13](#ev-acc-13)을 따른다.

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
|---|---|---|---|---|
| `central.account.first-login-completed-region-{tenantId}` | `{tenantId}:{accountRequestId}` | 1 | F-ACC-01 시민 전화번호 회원가입 5단계 또는 F-ACC-29 이관 회원 일괄 등록 E8 재확인에서 불일치 보류 확정 | 해당 지역 integration(F-ITG-09·12·15, 안) |

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
|---|---|---|---|
| accountRequestId | string | Y | 봉투의 지자체에서 가입 대기로 접수한 계정 요청 번호 한 건 |
| holdReason | string | Y | `NAME_MISMATCH` 또는 `BIRTH_DATE_MISMATCH`. 둘 다 다르면 이름 우선 |
| heldAt | string | Y | 불일치 보류 확정 시각. 봉투의 `occurredAt`과 같고 재전송 때도 유지 |

- 회원 번호와 이름·전화번호·생년월일은 키와 본문 어디에도 넣지 않는다. integration은 토픽·봉투·수신 지역과 기존 계정 요청 번호를 대조한다. 일치한 미연결 건만 보류하고 본인 조회와 권리 전송에서 제외한다. 다른 지역의 연결에는 영향을 주지 않는다.
- `eventId`와 지역별 요청 번호로 중복 반영을 막는다. 이미 종료·연결된 건은 바꾸지 않는다. 늦은 `WAITING` 응답으로 보류를 되돌리지 않는다. 등록 응답보다 먼저 도착하거나 통지를 놓치면 기존 요청 번호·본문과 새 묶음 키로 [API-ACC-62](#api-acc-62)를 재확인한다. 재조회만으로 같은 통지를 다시 만들지 않는다.

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1632414",
  "eventType": "EV-ACC-14",
  "schemaVersion": 1,
  "occurredAt": "2027-01-04T09:12:00+09:00",
  "tenantId": "002",
  "payload": {
    "accountRequestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632604",
    "holdReason": "BIRTH_DATE_MISMATCH",
    "heldAt": "2027-01-04T09:12:00+09:00"
  }
}
```

## 5. 받는 이벤트

payload의 정의는 발행 서비스의 문서가 원본이다. 소비자 그룹은 `account-central`이다.

| 이벤트·원본 링크 | 발행 서비스 | 사용하는 필드 | 중복·순서 판정 | 처리 기능·누락 복구 |
|---|---|---|---|---|
| [EV-TNT-02 지자체 상태 변경](../tenant/Tenant_API명세서.md#ev-tnt-02) | tenant | `tenantId`, `changeType`, `changeNo`, `appliedNo`, `operationStatus`, `flags.isAccountManageAllowed`, `appliedAt`, `endedAt`. 활성 적용의 `previousAppliedNo`가 2이면 등록(1) 뒤 최초 활성임을 확인할 수 있다. 재개와 구분할 수 없으면 API-TNT-29의 `firstActivatedAt`으로만 개시 시각을 복구한다. `reservation.*`, `closedReservationNo`, `terminationType`은 쓰지 않음(account는 예정으로 막는 업무가 없고 적용 이력을 두지 않음) | `processed_event`의 `eventId`. 두 번호를 따로 비교함. `latest_no`는 더 큰 `changeNo`일 때만 올리고, 현재 상태와 후속 처리는 `changeType = APPLY`이고 `appliedNo`가 `tenant_followup.applied_no`보다 클 때 바꿈. 그래서 `changeNo`가 `latest_no`보다 작은 늦은 `APPLY`도 반영함. `SCHEDULE`·`REPLACE`·`CANCEL`은 최신 번호만 기록 | F-ACC-23 지자체 상태 변경 반영. `operationStatus`가 `READY`·`ACTIVE`·`PAUSED`로 확정되면 준비 전환을 확인해(`is_ready_confirmed`) 그 지자체 MASTER의 준비 확인 대기를 다음 요청부터 푼다. `operationStatus = ENDED`가 확정되면 그 지자체의 관리자·배송기사 계정을 운영 종료 사유로 중지하고 세션을 끝내며(기사는 EV-ACC-02·EV-ACC-05), 처리 중이던 기사 중지 요청을 확정으로 닫고, 이관 종료 안내 대상을 정리한다. 첫 로그인 전 등록 건은 안내 명단(API-ACC-78) 검증을 마친 기관·이관 범위만 닫는다(D-ACC-73). 누락 복구: 하루 한 번 [API-TNT-29](../tenant/Tenant_API명세서.md#api-tnt-29)로 번호를 대조하고, 준비 확인 대기·종료 처리 미완료 건은 따로 다시 확인. tenant가 아직 등록 대기면 EV-ACC-07을 다시 보냄. 지자체의 첫 활성 적용 확정(`changeType = APPLY`, `operationStatus = ACTIVE`)이면 `appliedAt`을 서비스 개시 시각(`tenant_followup.service_opened_at`)으로 한 번만 기록하고 그 지자체 기관들의 최장 기한(개시 + 3년)을 정함. 실제 만료는 원천 회원별로 개시 + 1년 또는 3년(F-ACC-23, D-ACC-67). 하루 한 번 API-TNT-29의 `firstActivatedAt`이 있으면 누락된 개시 시각만 복구한다. 재개 시각으로 덮어쓰지 않는다 |

## 6. 오류 코드 전체

코드는 `ACC_{사유}`다. 공통 오류 두 가지(`ACC_INVALID_REQUEST`, `ACC_TEMPORARY_UNAVAILABLE`)는 모든 API가 쓰고, 표에는 본문에 적은 API만 넣었다. 로그인하지 않음(401), 역할·구역·제한 세션 거절(403), 요청 수 제한(429)은 Gateway가 `GWY_` 코드로 답한다([Gateway API 명세서](../gateway/Gateway_API명세서.md) 6장).

표의 `ACC_BATCH_LIMIT_EXCEEDED`는 [API-ACC-93 이관 회원 종료 요청](#api-acc-93)과 [API-ACC-96 이관 회원 보관 기간 일괄 반영](#api-acc-96)에도 적용한다. 100건을 초과하면 HTTP 400으로 거절하므로 100건 이하로 나눠 다시 보낸다.

| 코드 | HTTP | 시민·호출자 안내 | API·예외 | 재시도 |
|---|---|---|---|---|
| ACC_BATCH_LIMIT_EXCEEDED | 400 | 한 번에 보낼 수 있는 수를 넘었습니다. | API-ACC-62·63 · 입력 검증 | 나눠서 |
| ACC_CODE_NOT_VERIFIED | 400 | 인증 근거를 확인할 수 없습니다. API-ACC-90은 ‘일치하는 계정이 없습니다.’로 안내 | API-ACC-14·80~84·86~88·90·91 · 아이디 찾기 API-ACC-90은 F-ACC-36 E2 | 다시 확인 |
| ACC_CONSENT_REQUIRED | 400 | 탈퇴 동의와 소멸 동의가 필요합니다. | API-ACC-26 · F-ACC-09 E1 | 고친 뒤 |
| ACC_INVALID_CURSOR | 400 | 목록을 처음부터 다시 조회해 주세요. | API-ACC-64 · 커서 검증 | 처음부터 |
| ACC_INVALID_REQUEST | 400 | 입력값을 확인해 주세요. | API-ACC-03·15·19·26·28·34·44·46·54·55·63·64·66·71·80~84·86~88·94·95 · 입력 검증, F-ACC-09·10 E4(안), F-ACC-30 E7, F-ACC-18 E1 | 고친 뒤 |
| ACC_LOOKUP_LIMIT_EXCEEDED | 400 | 한 번에 조회할 수 있는 수를 넘었습니다. | API-ACC-42 · F-ACC-21 E1 | 나눠서 |
| ACC_MANAGER_NAME_INVALID | 400 | 담당자 이름을 확인해 주세요. | API-ACC-55 · F-ACC-18 E1 | 고친 뒤 |
| ACC_PASSWORD_MISMATCH | 400 | 현재 비밀번호가 맞지 않습니다. | API-ACC-20·26·95 · F-ACC-07 E1, F-ACC-09 E1, F-ACC-27 E7 | 가능 |
| ACC_SOCIAL_AUTH_INVALID | 400 | 소셜 인증을 처음부터 다시 진행해 주세요. | API-ACC-06·23·25 · F-ACC-02 E1, F-ACC-27 E1 | 처음부터 |
| ACC_INTERNAL_AUTH_REQUIRED | 401 | 내부 인증이 필요합니다. | API-ACC-64 · 공통 내부 인증 | 인증 후 |
| ACC_LOGIN_FAILED | 401 | 아이디 또는 비밀번호를 확인해 주세요. | API-ACC-08~10 · F-ACC-03 E1 | 가능 |
| ACC_TOKEN_INVALID | 401 | 다시 로그인해 주세요. | API-ACC-11 · F-ACC-04 E1 | 다시 로그인 |
| ACC_TOKEN_REUSED | 401 | 보안을 위해 로그아웃됐습니다. 다시 로그인해 주세요. | API-ACC-11 · F-ACC-04 E2 | 다시 로그인 |
| ACC_ACCOUNT_STOPPED | 403 | 사용이 중지된 계정입니다. 상위 관리자에게 문의해 주세요. | API-ACC-09·10 · F-ACC-03 E3 | 불가 |
| ACC_CALLER_NOT_ALLOWED | 403 | 이 API를 부를 수 없는 서비스입니다. | API-ACC-59·60·64·94 · F-ACC-28 E1, 공통 예외 | 불가 |
| ACC_LOGOUT_ONLY | 403 | 지금은 로그아웃만 할 수 있습니다. | API-ACC-11·20 · F-ACC-04 E1, F-ACC-07 E3 | 불가 |
| ACC_RECENT_LOGIN_REQUIRED | 403 | 보안을 위해 다시 로그인한 뒤 진행해 주세요. | API-ACC-22·23·82·84·86·95 · F-ACC-27 E2, F-ACC-32·34 | 다시 로그인 뒤 |
| ACC_REQUESTER_INVALID | 403 | 요청한 계정을 확인할 수 없습니다. | API-ACC-42·55 · F-ACC-21 E1, F-ACC-18 E1 | 불가 |
| ACC_ROLE_NOT_ISSUABLE | 403 | 발급할 수 없는 역할입니다. | API-ACC-43 · 공통 예외 | 불가 |
| ACC_SOCIAL_IDENTITY_MISMATCH | 403 | 로그인한 계정에 연결된 소셜 계정이 아닙니다. | API-ACC-24·25 · F-ACC-02 E7 | 불가 |
| ACC_TEMP_PASSWORD_EXPIRED | 403 | 임시 비밀번호가 만료됐습니다. 상위 관리자에게 재발급을 요청해 주세요. | API-ACC-09·10·20 · F-ACC-03 E4, F-ACC-07 E3 | 재발급 뒤 |
| ACC_TENANT_TERMINATED | 403 | 운영이 종료된 지자체의 계정입니다. | API-ACC-09·10 · F-ACC-03 E3 | 불가 |
| ACC_USER_LOOKUP_DENIED | 403 | 이용자 정보를 볼 수 없습니다. | API-ACC-42 · F-ACC-21 E1 | 화면을 다시 연 뒤 |
| ACC_ACCOUNT_NOT_FOUND | 404 | 대상을 찾을 수 없습니다. | API-ACC-29~32·35~40·45·47~49·52·67~70·74 · F-ACC-12 E1, F-ACC-15 E1, F-ACC-31 E4, 공통 예외 | 불가 |
| ACC_DRIVER_NOT_FOUND | 404 | 그 지자체의 배송기사가 아닙니다. | API-ACC-60 · F-ACC-28 E2 | 불가 |
| ACC_TENANT_NOT_FOUND | 404 | 지자체를 찾을 수 없습니다. | API-ACC-58 · F-ACC-22 E1 | 불가 |
| ACC_WITHDRAWAL_NOT_FOUND | 404 | 탈퇴 요청을 찾을 수 없습니다. | API-ACC-73 · F-ACC-31 E5 | 불가 |
| ACC_MANUAL_CHECK_NOT_FOUND | 404 | 수동 확인 건을 찾을 수 없습니다. | API-ACC-54·72·74·75 · F-ACC-31 E1, F-ACC-25 E3, F-ACC-26 E3 | 불가 |
| ACC_ACCOUNT_NOT_ACTIVE | 409 | 지금 계정 상태에서는 할 수 없습니다. | API-ACC-22·23·26·76·82·84·86·95 · F-ACC-27 E2·E7, F-ACC-32·34, 사전 조건 | 불가 |
| ACC_ACCOUNT_TERMINATED | 409 | 운영 종료로 중지된 계정입니다. | API-ACC-30·31·37~40·49 · F-ACC-13 E3, F-ACC-16 E3, F-ACC-17 E2 | 불가 |
| ACC_BILLING_OPERATOR_REPLACE_DENIED | 409 | 청구 운영 담당자는 교체할 수 없습니다. 새 계정을 발급해 주세요. | API-ACC-49 · F-ACC-13 E9 | 불가 |
| ACC_CENTRAL_MASTER_EXISTS | 409 | 중앙 MASTER가 이미 있습니다. 교체·재발급을 이용해 주세요. | API-ACC-51 · F-ACC-11 E1 | 불가 |
| ACC_CHANGE_NOT_ALLOWED | 409 | 이 계정은 중지·재개할 수 없습니다. 교체·재발급을 이용해 주세요. | API-ACC-30·31·47·48 · F-ACC-13 E1 | 불가 |
| ACC_CONSENT_INPUT_CONFLICT | 409 | 처음 제출한 동의 내용과 다릅니다. | API-ACC-18 · F-ACC-30 A1 | 처음 입력으로 |
| ACC_CONSENT_NOT_APPROVED | 409 | 동의가 아직 확인되지 않았습니다. | API-ACC-19 · F-ACC-30 E5 | 동의 확인 뒤 |
| ACC_CONSENT_REJECTED | 409 | 동의 내용을 확인할 수 없습니다. 약관을 다시 확인하고 제출해 주세요. | API-ACC-04·18 · F-ACC-01 E6, S1 E2, F-ACC-30 E6 | 새 목록으로 |
| ACC_CREDENTIAL_CHANGED | 409 | 비밀번호나 세션이 바뀌었습니다. 다시 로그인해 주세요. | API-ACC-08~10·20 · F-ACC-03 E5, S2 E2, F-ACC-07 E5 | 다시 로그인 뒤 |
| ACC_DRIVER_STOP_IN_PROGRESS | 409 | 계정 중지를 처리하고 있습니다. 결과를 먼저 확인해 주세요. | API-ACC-10·37~39 · F-ACC-03 E2, F-ACC-16 E1 | 결과 확인 뒤 |
| ACC_PHONE_UNAVAILABLE | 409 | 이 전화번호로는 진행할 수 없습니다. 로그인, 이관 회원 첫 로그인, 아이디 찾기 또는 고객센터를 이용해 주세요. | API-ACC-01·02·04·82·83·91 · F-ACC-01 E1·A5~A7, F-ACC-32·33 | 불가 |
| ACC_FIRST_LOGIN_PROOF_INVALID | 409 | 인증이 만료됐습니다. 전화번호 인증부터 다시 해 주세요. | API-ACC-18·19 · F-ACC-30 E3 | 인증부터 |
| ACC_FIRST_LOGIN_IDENTITY_MISMATCH | 409 | 입력한 정보가 기존 서비스의 등록 정보와 다릅니다. 등록 정보를 확인해 주세요. | API-ACC-17 · F-ACC-30 E8 | 입력 확인과 새 문자 인증 뒤 |
| ACC_LOGIN_ID_TAKEN | 409 | 이미 쓰이는 아이디입니다. 다른 아이디를 입력해 주세요. | API-ACC-04·19 · F-ACC-01 E7, F-ACC-30 E9 | 다른 아이디로 |
| ACC_REPHONE_PROOF_INVALID | 409 | 인증이 만료됐습니다. 다시 로그인해 주세요. | API-ACC-91 · F-ACC-32 A1 | 로그인부터 |
| ACC_SERVICE_NOT_OPENED | 409 | 아직 서비스 개시 전입니다. 개시 뒤에 이용해 주세요. | API-ACC-17 · F-ACC-30 E10 | 개시 뒤 |
| ACC_FIRST_LOGIN_UNAVAILABLE | 409 | 첫 로그인을 진행할 수 없습니다. 로그인하거나 기존 기관에 문의해 주세요. | API-ACC-17~19 · F-ACC-30 E1 | 불가 |
| ACC_KEY_CONFLICT | 409 | 같은 키에 다른 내용이 들어왔습니다. | API-ACC-62·78·84 · 공통 규격 3장 | 불가 |
| ACC_MIGRATION_SCOPE_MISMATCH | 409 | 지역·기관·이관 범위 또는 종료 적용 번호가 확정본과 다르거나 같은 판의 검사 요청·회원 목록이 달라졌습니다. | API-ACC-61~63·77·78·93 · F-ACC-29 E2, F-ACC-29 P2·E7, F-ACC-23 E4 | 불가 |
| ACC_GUIDANCE_CONFLICT | 409 | 안내 명단 건수·번호·버전을 확인해 주세요. | API-ACC-78 · F-ACC-23 E4 | 최신 명단 확인 뒤 새 버전 |
| ACC_PASSWORD_SAME | 409 | 지금 비밀번호나 로그인 ID와 다른 비밀번호를 입력해 주세요. | API-ACC-14·20 · F-ACC-06 E3, F-ACC-07 E2 | 고친 뒤 |
| ACC_PRECHECK_REQUIRED | 409 | 사전 검사를 먼저 끝내야 합니다. | API-ACC-62 · F-ACC-29 0. 사전 검사 | 검사 완료 뒤 |
| ACC_REAUTH_PROOF_INVALID | 409 | 본인 확인이 만료됐습니다. 다시 인증해 주세요. | API-ACC-26 · F-ACC-09 E1 | 다시 인증 뒤 |
| ACC_REISSUE_IN_PROGRESS | 409 | 다른 재발급을 처리하고 있습니다. 원래 요청의 결과를 확인해 주세요. | API-ACC-32·39·49·52·70 · F-ACC-13 E8, F-ACC-16 E8 | 결과 확인 뒤 |
| ACC_REQUEST_CONFLICT | 409 | 같은 요청 번호에 다른 내용이 들어왔습니다. | API-ACC-27·32·33·39~41·43·49·50·52·53·65·70·75 · F-ACC-11 E4, S4 E1, F-ACC-13 E6, S6 E1, F-ACC-14 E3, F-ACC-16 E5, F-ACC-17 E4 | 불가 |
| ACC_RESET_FAILED | 409 | 비밀번호를 재설정하지 못했습니다. 처음부터 다시 진행해 주세요. | API-ACC-14 · F-ACC-06 E5 | 처음부터 |
| ACC_SESSION_NOT_ISSUED | 409 | 로그인을 완료하지 못했습니다. 다시 로그인해 주세요. | API-ACC-06·08~11 · F-ACC-02 E6, S2 E1, F-ACC-03 E5, F-ACC-04 E3 | 다시 로그인 |
| ACC_SIGNUP_IN_PROGRESS | 409 | 가입이 진행 중입니다. 잠시 후 다시 시도해 주세요. | API-ACC-01·02·04 · F-ACC-01 E1 | 10분 뒤 |
| ACC_SIGNUP_PROOF_INVALID | 409 | 가입 인증이 만료됐거나 입력이 처음과 다릅니다. 인증부터 다시 해 주세요. | API-ACC-04 · F-ACC-01 E4 | 새 증표로 |
| ACC_SOCIAL_LINKED_TO_OTHER | 409 | 이미 다른 모두타 계정에 연결된 소셜 계정입니다. | API-ACC-23 · F-ACC-27 E4 | 불가 |
| ACC_SOCIAL_LINK_EXISTS | 409 | 이미 연결된 소셜 계정이 있습니다. | API-ACC-22·23 · F-ACC-27 E3 | 불가 |
| ACC_STATE_NOT_ALLOWED | 409 | 지금 계정 상태에서는 할 수 없는 작업입니다. | API-ACC-30~32·38~40·47~49·68~70 · F-ACC-13 E4, F-ACC-16 E6, F-ACC-17 E1 | 불가 |
| ACC_STATE_VERSION_MISMATCH | 409 | 계정 상태가 바뀌었습니다. 다시 조회해 주세요. | API-ACC-30·31·47·48·68·69 · F-ACC-13 E7 | 다시 조회 뒤 |
| ACC_OPERATOR_ASSIGNMENT_REMAINS | 409 | 배정된 수동 확인 건이 남아 있습니다. 다른 담당자에게 넘긴 뒤 다시 시도해 주세요. | API-ACC-68 · F-ACC-13 E10 | 재배정 뒤 |
| ACC_OPERATOR_NOT_ACTIVE | 409 | 사용 중지된 담당자에게는 배정할 수 없습니다. | API-ACC-74 · F-ACC-31 E4 | 다른 담당자로 |
| ACC_ASSIGN_SEQ_MISMATCH | 409 | 배정이 바뀌었습니다. 다시 조회해 주세요. | API-ACC-74 · F-ACC-31 E3 | 다시 조회 뒤 |
| ACC_MANUAL_CHECK_CLOSED | 409 | 이미 닫힌 수동 확인 건입니다. | API-ACC-74·75 · F-ACC-31 E2, F-ACC-25 E3, F-ACC-26 E3 | 불가 |
| ACC_MANUAL_CHECK_KIND_NOT_ALLOWED | 409 | 이 건에는 쓸 수 없는 처리입니다. | API-ACC-75 · F-ACC-26 E3 | 불가 |
| ACC_MANUAL_CHECK_IN_PROGRESS | 409 | 다른 재확인이 실행 중입니다. 잠시 후 다시 시도해 주세요. | API-ACC-75 · F-ACC-25 E3, F-ACC-26 E3 | 실행이 끝난 뒤 |
| ACC_STOP_REQUEST_MISMATCH | 409 | 중지 내역이 바뀌었습니다. 다시 조회해 주세요. | API-ACC-38 · F-ACC-16 E7 | 다시 조회 뒤 |
| ACC_TENANT_ENDED | 409 | 운영이 종료된 지자체입니다. | API-ACC-55·61·62·93 · F-ACC-18 E2, F-ACC-29 P2 | 불가 |
| ACC_TENANT_NOT_ENDED | 409 | 운영 종료가 반영되지 않은 지자체입니다. | API-ACC-63·77·78 · F-ACC-29 P2·E7, F-ACC-23 E4 | 종료 반영 뒤 |
| ACC_TENANT_NOT_MANAGEABLE | 409 | 지금 지자체 상태에서는 계정을 관리할 수 없습니다. | API-ACC-27·31~33·37~39 · F-ACC-11 E2, F-ACC-13 E2, F-ACC-14 E1, F-ACC-16 E2 | 상태가 바뀐 뒤 |
| ACC_WITHDRAWAL_IN_PROGRESS | 409 | 탈퇴를 처리하고 있습니다. 결과를 확인해 주세요. | API-ACC-06·08 · F-ACC-02 E2, F-ACC-03 E2 | 원복 뒤 |
| ACC_WITHDRAWAL_NOT_CONFIRMED | 409 | 확정되지 않은 탈퇴 요청입니다. | API-ACC-73 · F-ACC-31 E5 | 불가 |
| ACC_WITHDRAWAL_RECEIPT_EXPIRED | 409 | 확인 기간이 지났습니다. 탈퇴를 새로 신청해 주세요. | API-ACC-26 · F-ACC-09 E2 | 새 증표로 |
| ACC_CODE_RESEND_LIMITED | 429 | 아직 다시 인증을 요청할 수 없습니다. | API-ACC-02·13·16·80·89 · F-ACC-01 E2, F-ACC-06 E1, F-ACC-30 E2, R-ACC-12, F-ACC-36 E1 | Retry-After 뒤 |
| ACC_MIGRATION_REPLAY_PURGED | 409 | 회원 대조값이 파기되어 전체 검사 결과를 재현할 수 없습니다(연동안). | API-ACC-61 · F-ACC-29 E6 | 불가 |
| ACC_MIGRATION_SOURCE_UNAVAILABLE | 503 | 이관 자료를 읽을 수 없습니다. | API-ACC-61·62 · F-ACC-29 E6 | 같은 요청으로 |
| ACC_RESULT_UNCONFIRMED | 503 | 결과를 확인할 수 없습니다. 잠시 후 다시 조회해 주세요. | API-ACC-15·26·41·50·53 · F-ACC-09 E2, F-ACC-10 E2, S6 E2 | 조회만 다시 |
| ACC_SESSION_CHECK_UNAVAILABLE | 503 | 잠시 후 다시 시도해 주세요. | API-ACC-57 · F-ACC-20 E1 | gateway는 다시 묻지 않음 |
| ACC_SESSION_SYNC_FAILED | 503 | 잠시 후 다시 시도해 주세요. | API-ACC-06·08~10·14·20·26·30·32·39·47·49·52·68·70 · F-ACC-02 E6, S2 E3, D-ACC-36 | 가능 |
| ACC_SOCIAL_PROVIDER_UNAVAILABLE | 503 | 소셜 로그인 제공자가 응답하지 않습니다. 잠시 후 다시 시도해 주세요. | API-ACC-05·06·22~25·87·88 · F-ACC-02 E1, F-ACC-27 E1, F-ACC-32~34 | 가능 |
| ACC_TEMPORARY_UNAVAILABLE | 503 | 잠시 후 다시 시도해 주세요. | 1.3 저장 보호 공통 장애(R-ACC-16 E1, 이관 전용 오류 우선) 및 API-ACC-12·15·19·21·26·56·76 · F-ACC-09 E4(안), F-ACC-05 E1, F-ACC-30 E7, F-ACC-08 E1, F-ACC-19 E1 | 가능 |
| ACC_TENANT_CHECK_UNAVAILABLE | 503 | 지자체 상태를 확인할 수 없습니다. 잠시 후 다시 시도해 주세요. | API-ACC-27·31~33·37~39 · F-ACC-11 E3, F-ACC-13 E2, F-ACC-14 E2, F-ACC-16 E2 | 가능 |

예외를 오류가 아니라 200 응답의 상태값으로 답하는 것은 아래와 같다.

| 예외 흐름 | API | 응답 값 |
|---|---|---|
| F-ACC-01 1단계(문자 인증 진행 가능) | API-ACC-01 | `result = AVAILABLE`. 최종 가입 여부는 API-ACC-04에서 판정 |
| F-ACC-01 E5 | API-ACC-02 | `delivery = FAILED`·`UNKNOWN` |
| F-ACC-01 E3 | API-ACC-03 | `result = MISMATCH`·`CODE_UNUSABLE` |
| F-ACC-01 E6(S1 E1) | API-ACC-04 | `result = PENDING` |
| F-ACC-01 A4 | API-ACC-04 | `result = FIRST_LOGIN_REQUIRED` · 새 확인값과 `FIRST_LOGIN` 절차로 전환 |
| F-ACC-02 A1 | API-ACC-06 | `result = NOT_LINKED` · 연결 없이 일반 로그인 안내 |
| F-ACC-02 A8, F-ACC-03 A2 | API-ACC-06·08 | `result = PHONE_REQUIRED` |
| F-ACC-05 A2·E1 | API-ACC-12 | 이미 종료됐거나 자격이 유효하지 않으면 `result = NOT_CURRENT`. 종료 기록 실패 후 재시도해 종료하면 `result = ENDED` |
| F-ACC-06 A1·E4 | API-ACC-13 | `accepted = true`(같은 안내) |
| F-ACC-36 A2 | API-ACC-90 | `result = FIRST_LOGIN_REQUIRED` |
| F-ACC-10 E1·E3 | API-ACC-15 | `status = NOT_RECEIVED`·`EXPIRED` |
| F-ACC-30 E1·E2·A2 | API-ACC-16 | `accepted = true`(같은 안내) |
| F-ACC-30 E3·A1·A2 | API-ACC-17·19 | `result = MISMATCH`·`CODE_UNUSABLE`, `nextStep`, `result = ALREADY_ACTIVE` |
| F-ACC-30 E5 | API-ACC-18 | `result = PENDING` |
| F-ACC-07 E4 | API-ACC-20 | `result = CHANGED_LOGIN_REQUIRED` |
| F-ACC-08 E1(기관별 안내) | API-ACC-21 | `isMigrationInfoAvailable = false` |
| F-ACC-27 A1·E5·E6 | API-ACC-23 | `result = ALREADY_LINKED`·`LINKED` |
| F-ACC-27 A2 | API-ACC-95 | `result = UNLINKED` 또는 `ALREADY_UNLINKED` |
| F-ACC-09 A1·A2·P1, S3 E1·E2 | API-ACC-26 | `status = RESTORED` + `rejectCategory`, `status = PENDING` |
| F-ACC-11 A1, F-ACC-14 A1 | API-ACC-27·33·43·65 | `result = ALREADY_ISSUED` |
| F-ACC-13 A3·E5, F-ACC-16 A3·E4 | API-ACC-32·39·49·52·70 | `result = PROCESSING`, `isPasswordWithheld = true` |
| F-ACC-17 A1·E3·P1, S5 E1 | API-ACC-40 | `status = RESTORED`·`PENDING` |
| S4 결과 조회 표, S6 결과 표 | API-ACC-41·50·53 | `result = DONE`·`PROCESSING`·`NOT_RECEIVED` |
| F-ACC-26 E2(제출한 회원 번호 불일치) | API-ACC-54 | `result = HELD` |
| F-ACC-31 A1(이미 열린 충돌 건) | API-ACC-73 | `result = ALREADY_OPEN` |
| F-ACC-31 A2(같은 배정 요청) | API-ACC-74 | `result = UNCHANGED` |
| F-ACC-25 A1·F-ACC-26 A2(재확인해도 미확정), S3 E2, S5 E1 | API-ACC-75 | `result = UNKNOWN` |
| F-ACC-20 판정 표 | API-ACC-57 | `result = BLOCKED` + `blockReason` |
| F-ACC-29 E1~E6·E8~E10 | API-ACC-61·62 | `duplicates[].reason`, `members[].result` + `reason`. 등록 뒤 보류 시 `firstRequestId` 포함 |
| F-ACC-29 A1 | API-ACC-93 | `members[].result` + `closeType`·`reason` |
| F-ACC-29 P5 | API-ACC-96 | `members[].result` + `reason`, 성공 시 저장한 `sourceVersion`·`finalId`·`previousId`·`retentionYears` |

서버 응답이 없는 예외(기기·호출자가 스스로 처리): F-ACC-04 E4(API-ACC-11), F-ACC-09 E2·E3(API-ACC-26), F-ACC-30 E4(API-ACC-18), F-ACC-19 E1(API-ACC-56), F-ACC-28 E3(API-ACC-59·60). 스케줄과 이벤트의 예외(F-ACC-23 E1~E3, F-ACC-24 E1~E3, F-ACC-25 E1·E2, F-ACC-26 E1)는 1.1에 적었다.

## 7. 미정
이 절의 외부 협의 항목은 제안이다. 이미 확정한 경로·이벤트 번호와 내부 처리 기준은 유지하고, 상대 서비스의 변경이나 운영 승인이 필요한 범위만 협의한다.

<a id="acc-installation-proof"></a>

**R-ACC-04 문자 인증을 시작한 앱 설치 확인(안)**

Account 서버에 아래 검증을 구현했다. `moduta.account.sms-installation.enabled`는 기본 `false`다. 꺼진 상태에서는 2장의 기존 계약을 유지하며 설치 자료를 수집하지 않는다. 켜면 아래 세 목적에서만 발급과 확인·최종 처리 모두 증빙이 필수다. 모든 인스턴스에 동일하게 설정해야 하며 앱·Gateway 연동 및 전환 합의 전에는 운영에서 켜지 않는다. `phone_challenge.binding_hash`는 목적별로 절차·번호·대상 등을 대조하는 데 쓰며 설치 키를 검증하지 않는다. 특히 `RECOVERY`의 `flowId`와 `bindingProof`는 같은 UUID다.

| 목적 | 발급 시 공개키 등록 | 문자 확인 시 서명 검증 | 최종 요청에서 새 서명 검증 후 유지할 조건 |
|---|---|---|---|
| F-ACC-06 시민 비밀번호 재설정 | [API-ACC-13](#api-acc-13) | [API-ACC-81](#api-acc-81) | [API-ACC-14](#api-acc-14)에서 전화번호·회원·상태·자격 버전과 이름·생년월일을 대조한다. 같은 비밀번호면 소비하지 않는다. |
| F-ACC-36 시민 아이디 찾기 | [API-ACC-89](#api-acc-89) | [API-ACC-81](#api-acc-81) | [API-ACC-90](#api-acc-90)에서 본인 대조 기회를 한 번만 쓴다. 불일치·미가입·첫 로그인 안내도 소비하고 개인정보 확인 장애는 소비하지 않는다. |
| F-ACC-33 시민 계정 복구 | [API-ACC-80](#api-acc-80)의 `RECOVERY` | [API-ACC-81](#api-acc-81)에서 기존 `flowId`도 확인 | [API-ACC-83](#api-acc-83)에서 기존 소셜 증표와 절차 일치 또는 복구 코드, 대상 자격과 새 번호를 확인한다. 발급·문자 확인에서는 대상 계정을 정하지 않는다. |

**증빙 전달과 재사용 방지**

1. 앱은 설치별로 내보내기·백업을 막은 키 쌍을 만든다. 발급 요청의 `X-Installation-Key` 헤더로 공개키를 보낸다. Account는 키 형식을 확인하고 발급한 `verificationId`에 공개키를 고정한다. 이때는 키 소유를 확인한 것으로 보지 않는다. 이후 요청에서 키 교체를 허용하지 않는다. 전화번호·영구 기기 식별자나 계정별 기기 목록으로 설치를 식별하지 않는다.
2. 앱은 문자 확인과 최종 요청마다 새 UUID v4를 `X-Installation-Nonce`, 서명을 `X-Installation-Signature` 헤더로 보낸다. 서명 대상은 `MODUTA-SMS-v1`, 목적, API 번호, `verificationId`, 절차 식별값, nonce, 본문 원본 바이트의 SHA-256, 멱등 키의 SHA-256 순이다. 절차는 재설정·아이디 찾기면 요청 번호, 복구면 최초 `flowId`다. API-ACC-83 외에는 멱등 키 자리를 빈 문자열로 둔다.
3. 서버에서 검증하는 형식은 P-256 공개키(SPKI DER), SHA256withECDSA 서명(DER), 키·서명·해시의 패딩 없는 Base64url 표기다. 각 항목은 UTF-8로 쓰고 사이에 LF 하나를 둔다. 멱등 키가 없는 경우 마지막 LF로 끝난다. 검증을 켠 서버는 서명 확인에 사용하는 원본 본문을 최대 1 MiB까지 읽는다. UUID는 소문자, API 번호는 `API-ACC-81`과 같은 형식이다. 앱의 키 보관·서명 지원과 Gateway의 헤더·본문 보존을 연동 전에 확인한다.
4. Account는 저장한 목적·절차와 실제 API·본문으로 서명을 검증한다. 성공한 요청의 `(verificationId, nonce)`를 두 인스턴스에서 한 번만 접수한 뒤 상태 조회·Octomo 호출·본인 대조·복구 결과 재조회로 넘어간다. 서명 검증과 문자 소비를 구분한다. 확인 뒤에도 발급 후 5분 미만·미교체·미소비를 다시 검사하고 최종 업무와 함께 한 번만 소비한다.

**거절과 재시도**

- 발급 시 공개키 누락·형식 오류는 400 `ACC_INVALID_REQUEST`로 거절한다. 발급 응답과 60초·하루 10회 한도는 가입 여부와 관계없이 같다(R-ACC-12). 확인·최종 요청의 서명 또는 nonce 누락·형식 오류, 다른 키 사용, 변조, nonce 재사용은 400 `ACC_CODE_NOT_VERIFIED`로 통일한다. 확인 상태나 계정 유무를 알려 주지 않고 문자 실패 횟수·본인 대조 기회·복구 수단을 소모하지 않는다. 올바른 설치에서 보낸 절차 불일치에는 API-ACC-81의 기존 5회 기준을 적용한다.
- Octomo 지연·제한은 `PENDING`으로 두고, 일시 장애나 응답 유실 시 같은 요청 번호에 새 nonce와 서명을 쓴다. 발급 기한을 연장하지 않는다. API-ACC-83은 같은 멱등 키·본문으로 완료 결과만 다시 받을 수 있다. 증빙 헤더는 멱등 본문 대조에서 제외하고 새 복구 코드 원문은 다시 주지 않는다. 재설정·아이디 찾기는 소비한 요청으로 성공 결과를 다시 주지 않는다.
- 키 분실·앱 재설치 시 기존 요청을 넘겨받지 않는다. 재발급 제한을 지키며 새 키로 처음부터 시작한다. 기존 번호도 잃었으면 새 설치에서 새 번호로 F-ACC-33 시민 계정 복구를 시작한다. 구버전은 전환 전까지 현행 계약을 쓴다. 전환 시점부터 키 없는 기존 요청은 재시작하고 구버전에는 업데이트를 안내한다. 버전 표시나 증빙 누락으로 현행 방식에 돌아가지 않는다.
- API-ACC-81의 다른 목적은 이번 적용안에서 제외한다. `CHANGE`는 API-ACC-80·82·91의 재인증 근거를, `FIRST_LOGIN`은 API-ACC-16·17의 전용 확인 경로를 유지한다. `SIGNUP`은 API-ACC-02·03을 쓴다. 적용 여부는 서버가 발급한 목적으로 구분한다.
- 공개키·서명·nonce·서명 대상은 URL·문자·로그·추적·감사 이벤트·알림에 남기지 않는다. 서명과 본문 원본은 검증 후 버린다. 소비·교체·무효화 뒤에도 API-ACC-81에서 올바른 설치와 절차에만 `CODE_UNUSABLE`을 반환하도록 공개키·절차 대조값·접수한 nonce 대조값은 최초 만료 시각까지만 검증에 쓴다. API-ACC-83 완료 결과 재조회에 한해 멱등 결과와 함께 둘 최소 검증 자료와 보관 기한, 키 없는 기존 완료 건의 조회 방식은 앱·개인정보 담당과 합의한다. 현재 검증을 켠 경우에는 기존 5분 안에만 새 서명으로 결과를 재조회할 수 있다. 만료 후 또는 키 없는 기존 건은 `ACC_CODE_NOT_VERIFIED`로 거절한다. 별도 저장이나 자동 이행은 하지 않는다. 만료와 동시에 검증을 차단하고 암호문·nonce 대조값은 만료 조회 또는 F-ACC-24 미완료 가입·만료 자료 정리에서 지운다.

---

- [프론트엔드와 맞출 것] API-ACC-12 현재 세션 직접 종료에서 `ENDED`를 받았을 때 앱·웹이 해당 세션의 로컬 푸시 등록도 지울지 정한다. `NOT_CURRENT`를 받거나 끝내 종료를 확인하지 못할 때의 앱·웹별 로컬 푸시 등록 정리 범위와 안내 문구도 정한다.
- 앱 제안. 신규 인증·복구 화면의 일회용 코드 표시, 아이디 입력과 아이디 찾기 화면, `PHONE_REQUIRED` 응답 뒤의 번호 등록 화면, 등록된 번호의 기존 로그인·이관 첫 로그인·아이디 찾기·고객센터 공통 안내 화면을 맞춘다.
- 12/21에 원천 소유 확인(공개 API 하나, 내부 대조 API 하나, 완료 이벤트 하나)을 없앴다(D-ACC-65). 없앤 번호는 다시 쓰지 않는다.
- 소셜 가입 API-ACC-07, 아이디·비밀번호 사후 등록 API-ACC-92와 해당 기능 F-ACC-37의 번호는 재사용하지 않는다. 배송기사 정보 수정 API-ACC-37은 유지한다.
- F-ACC-02 시민 소셜 로그인·F-ACC-27 시민 소셜 계정 연결은 제공자 앱의 선택 개인정보 동의를 끄고 회원 고유번호만 사용한다. 인가 요청마다 PKCE(S256)를 적용한다. 네이버는 [로그인 가이드 3.5](https://developers.naver.com/docs/login/devguide/devguide.md)에 따라 /oauth2 경로와 openid 범위로 요청하고 접근 토큰으로 회원 고유번호만 조회한다. ID 토큰은 사용하거나 보관하지 않는다. 카카오는 [토큰 정보 조회](https://developers.kakao.com/docs/ko/kakaologin/rest-api)로 회원번호를 확인한다. 검증값은 Account가 요청 번호·제공자와 전용 키로 생성하며 앱에는 보내지 않는다. 두 제공자 각각 `moduta.account.social.{kakao,naver}` 아래에 `client-id`, `client-secret`, 등록된 `redirect-uri`를 설정한다. 외부 인증정보와 별도로 전용 검색 키 `moduta.account.protection.social.keys.1`을 두고 양쪽 pod에서 같은 키를 쓴다. 기존 연결 대조값을 전환하지 않고 키를 교체하지 않는다.
- 적용 전 소셜 전용 회원 수를 확인한다. 대상이 있으면 기존 회원 번호·권리·소셜 연결을 보존하며 자격 등록을 마친 뒤 새 제약을 적용한다. Notification이 SOCIAL_UNLINKED를 적재하는지 검증한 뒤 해제 기능과 EV-ACC-11 발행을 활성화한다.
- 등록 완료 후 보류되지 않은 첫 로그인 전 회원의 원본 정정은 현재 API-ACC-62의 허용 범위 밖이다. API-ACC-93의 종료 처리를 정정으로 사용하지 않는다. 담당자 협의는 Account 기능명세서 5.2를 따른다.

<a id="acc-guidance-duplicate"></a>

**미완료 회원 안내 명단의 중복 요청 번호([#535](https://github.com/MoDuTa/backend/issues/535))**

[API-ACC-78 미완료 회원 안내 명단 접수](#api-acc-78)는 제출한 번호별로 현재 연결 또는 D-ACC-73의 종료 근거를 확인한다. 원 등록 A와 같은 원천·검사 판의 중복 요청 B에 접수 기록만 남았다면 [API-ACC-63 미확정 계정 등록 인수](#api-acc-63)의 최초 결과가 `LINKED`여도 인수로 생긴 B의 등록 상태는 `RECEIVED`로 유지한다. A의 연결이 유효할 때 다음과 같이 회신한다.

| 제출 번호 | 변경 전 | 확인 번호와 검증 결과 | 원 등록별 안내 대상 수 |
|---|---|---|---|
| B | 빈 목록, 미검증 | B, 검증 | 1 |
| A, B | A, 미검증 | A, B, 검증 | 1 |
| A | A, 검증 | A, 검증 | 1 |

- **대조 근거** · 등록 응답을 잃은 지역은 A를 모를 수 있다. Account가 B의 접수 근거와 A의 등록 근거에서 지자체·기관·이관 번호·원천 회원·검사 판·회원 자료 참조가 모두 일치하는지 확인한다. 원 등록을 하나로 특정하고 현재 소유자의 연결이 유효하거나 D-ACC-73에 따라 운영 종료로 닫은 등록에 `CREATED`·`LINKED` 이력이 있어야 한다. 탈퇴·철회·만료·미연결 종료, 근거 소실·충돌은 인정하지 않는다. 자료 참조 오류(`DATA_REF_MISMATCH`) 접수에는 검사에서 기대한 참조가 남아 있어도 그 번호를 확인 목록에 넣지 않는다. 확인하지 못한 번호는 응답에서 빼고 전체 검증을 보류한다. B만 제출한 경우 A의 번호는 회신하지 않는다. 최초 인수 증빙을 바꾸거나 이를 단독 근거로 쓰지 않는다.
- **집계** · [Integration 명단 검증](../integration/Integration_API명세서.md#itg-notice-api)에 맞춰 제출 번호를 그대로 회신한다. A와 B를 함께 내면 `totalCount`·`receivedCount`와 API-ACC-77의 명단 건수는 모두 `"2"`다. 같은 번호를 두 번 내면 여전히 충돌이다. 같은 범위의 동일 원 등록에 대한 안내만 한 번으로 묶는다. 높은 판으로 전량 교체하면 새 판의 번호만 대조하고 종전 판에서 확인한 번호로 빈자리를 채우지 않는다. 대조값 파기 뒤에는 D-ACC-73으로 닫은 원 등록과 B의 접수 증빙으로 같은 판·자료 참조까지 확인할 수 있어야 한다. 보존 기한은 변경하지 않는다.
- **연동 확인** · [#776](https://github.com/MoDuTa/backend/issues/776)에서 integration이 제출 번호 집합과 회신을 대조하고, 같은 범위에서 상위 판으로 전량 교체하는 흐름을 확인한다.

<a id="acc-late-retention"></a>

**종전 첫 로그인 뒤 도착한 보관 기간([#542](https://github.com/MoDuTa/backend/issues/542))**

[API-ACC-19 첫 로그인 아이디·비밀번호 설정](#api-acc-19)에서 서울의 유효한 건으로 09시에 정상 전환해도 기간을 받지 못한 대전 건은 완료·부분 보류·통지에서 제외한다(D-ACC-80). [API-ACC-62 이관 회원 등록](#api-acc-62)을 새 묶음 키로 재확인하면 종전 등록 결과와 회원 번호를 유지하고 `isFirstLoginPending=true`, `firstLoginCompletedAt=null`이다. 10시에 대전의 최초 기간이 오면 [API-ACC-96 이관 회원 보관 기간 일괄 반영](#api-acc-96)에서 대전 건만 재대조한다.

- **대상** · 계정 → 원천 → 요청 순으로 잠근 뒤 같은 정상 회원의 종전 첫 로그인 신청 완료와 당시부터 소유한 열린 등록, 기간 미수신, 완료 시각·통지 번호·보류 없음이 모두 확인되는 원천만 예외로 둔다. 직접 연결·넘겨받기·이미 완료한 건, 철회·종료·탈퇴 건은 제외한다. 지자체·기관·등록 이관 번호·요청 번호·원천과 검증 판의 선후 관계는 API-ACC-96 그대로 확인한다. 근거가 부족하면 기간을 추정하거나 대기를 풀지 않는다.
- **키 교체** · 기관과 현재 프로필의 키 버전이 다르면 현재 프로필 입력을 복호화·검증하고 항목별로 같은 버전에서 재대조한다. 버전 차이만으로 불일치를 판정하지 않는다. 암호문이나 필요한 키를 확인할 수 없으면 기존 상태를 유지한다.
- **시점** · 기간이 먼저 확정되면 종전 첫 로그인 절차를 따른다. 첫 로그인이 먼저 확정되면 잠금 뒤 실제 재대조 시각을 한 번 읽어 해당 원천의 기한과 완료를 판정한다. 10시에 재대조했다면 서울의 09시 기록은 그대로 두고 대전에는 10시를 쓴다. 같은 판·같은 값은 `UNCHANGED`로 답하고 완료·통지를 반복하지 않는다. 누락·역순·충돌은 기존 판 검증을 따른다. 먼저 잠근 거래가 취소되면 커밋된 상태를 다시 읽는다.

| 최초 기간 수신 뒤 대전 건 | API-ACC-62 재확인과 지역 통지 |
|---|---|
| 개시 전 또는 개시 뒤 만료 전, 현재 프로필과 일치 | 종전 결과·소유자 유지, 대기 해제. 실제 재대조 시각을 `firstLoginCompletedAt`과 EV-ACC-12의 `completedAt`에 함께 기록하고 대전 요청 번호만 한 번 알린다. 권리 전송은 개시·활성 및 기한 조건을 충족한 뒤에만 허용한다. |
| 만료 정각 또는 이후 | 해당 원천만 만료로 닫고 `CLOSED / MIGRATION_CLOSED`로 확인한다. 지연 재대조 불일치가 해소되지 않은 채 만료되면 API-ACC-93 또는 기존 만료 정리에서 같은 기준을 적용한다. 완료 시각과 EV-ACC-12·13을 남기지 않는다. |
| 제공한 이름·생년월일 불일치 | 이름을 우선해 `HELD`와 해당 사유를 반환하고 완료·권리 전송을 보류한다. EV-ACC-13 적용 여부는 합의 전까지 보류한다. |
| 키 확인 장애·소유 근거 불충분 | 불일치로 단정하지 않는다. 기간 저장과 완료를 함께 보류하고 대기와 기존 소유자를 유지한다. EV-ACC-12·13 없이 같은 판으로 다시 확인한다. |

**기존 거절 건 복구([#777](https://github.com/MoDuTa/backend/issues/777), integration과 연동 확인)** · 이전 버전에서 `ALREADY_LINKED`를 받고 전송을 끝낸 건은 API-ACC-62만 호출해도 누락 기간이 저장되지 않는다.

1. 원천별로 최초 기간 미반영과 첫 로그인 미완료를 확인한다. 직접 연결·넘겨받기나 이미 완료한 원천은 제외한다.
2. 기존 계정 요청 번호와 원천 참조, 올바른 현재·직전 이관 번호, 검증 버전·연수로 API-ACC-96을 다시 보낸다. 이 API에는 `Idempotency-Key`가 없다. `HELD / SOURCE_UNAVAILABLE`이면 근거 또는 키를 확인한 뒤 같은 판으로 재시도한다.
3. 반영 결과를 대조하고 필요하면 기존 계정 요청 번호·내용과 **새 묶음 키**로 API-ACC-62를 재확인한다. 기간 반영 성공만으로 권리를 전송하지 않는다. 본인 알림과 지연 불일치의 EV-ACC-13 적용은 별도 협의한다.

| 질문 | 영향받는 API·이벤트 | 협의 대상 | 확정 시점 |
|---|---|---|---|
| [integration과 맞출 것] WAITING의 빈 회원 번호, PASS_REQUIRED 보류, 가입·고객센터 확인 후 최초 회원 번호 수신과 재확인 | API-ACC-62·63·94, EV-ACC-12 | integration | 연동 전 |
| [연동안] 가입·첫 로그인·비밀번호 재설정·아이디 찾기의 `birthDate`, 가입 전환 응답의 `nextStep`과 `FIRST_LOGIN` 목록 발급·기존 신청 재개, 첫 로그인 공통 불일치 오류를 맞춘다 | API-ACC-04·14·17~19·90, API-POL-04·16 | 앱, policy, gateway | 가입 연동 시험 전 |
| [연동안] 전화번호 열과 회원별 선택 항목, `BIRTH_DATE_INVALID`·`BIRTH_DATE_MISMATCH`·`IDENTITY_INCOMPLETE` 사유, 등록 뒤 보류의 `firstRequestId`·정정·통지·조회 제외·전송 재개 조건을 맞춘다. 관리자에게는 오류 분류만 알린다 | API-ACC-61·62·94, EV-ACC-12·13, EV-ITG-01 | 환우 님(integration), notification | 이관 연동 시험 전 |
| [확인 필요] 생년월일이 없는 기존 정상 회원의 본인 확인과 보완 절차, 전화번호를 받지 않는 기관의 대상 여부 | API-ACC-14·62·82·83·90·91 | 운영 담당, 기존 기관, integration | 자료 인수 전 |
| [제안] 개인정보·인증 요청 본문을 로그와 추적 자료에서 제외하고 버전별 키 배포·차단·복원 절차를 공통 규격 5·7·9장에 명시 | D-ACC-75~77 | 공통 설계 담당·인프라 | 배포 전 |
| [안] EV-ACC-12·EV-ACC-13의 필드, `closureRef`·`closureConfirmedAt`의 이름 | API-ACC-61·62·93, EV-ACC-12·13 | 환우 님(integration), 인프라팀 | 이관 연동 시험 전 |
| [연동 시험] 기존 본인 건이 있어도 조회당 한 번 대조, 키별 재시도·재확인, 파기 직전 완료 시각과 1년·3년 경계, 개시 뒤 철회와 첫 로그인 양쪽 커밋 순서 및 다른 열린 건 보존 | API-ACC-19·62·93·94, EV-ACC-12 | integration | 이관 연동 시험 전 |
| [회귀 시험] [키 교체 뒤 부분 보류](tests/first_login_key_rotation.sql) · 기관 원문을 다시 읽을 수 없어도 서울 이름(v2)이 일치하고 대전 생년월일(v1)이 다르면 서울만 완료한다. 대전은 `HELD`·`BIRTH_DATE_MISMATCH`로 조회하며 완료 시각·완료 통지는 없다. | API-ACC-19·62, EV-ACC-12·13 | account | API 구현 PR |
| [회귀 시험] 로그인 허용을 확정한 뒤 저장 직전에 유일한 등록 건의 기한이 지나도 확정 시각으로 완료한다. 만료 시각과 같으면 정상 전환을 거절한다. | API-ACC-19·62, EV-ACC-12 | account | API 구현 PR |
| [회귀 시험] 복구 요건을 충족하고 이관 건이 모두 만료되면 `RECOVERED`와 `isMigrationLinked = false`를 반환한다. 이관 완료 통지와 연결 알림은 0건이며 복구 보안 알림은 유지한다. | API-ACC-83, EV-ACC-11·12 | account | API 구현 PR |
| [회귀 시험] 서울은 만료 시각과 같거나 지났지만 아직 등록 상태이고 대전은 유효할 때, 첫 로그인과 번호 변경 각각 대전만 완료 시각·EV-ACC-12를 남긴다. 서울은 재확인 시 `CLOSED / MIGRATION_CLOSED`다. 기간을 수신한 개시 전 건은 별도 통지하고 권리 전송은 대기한다. | API-ACC-19·62·82·83·91, EV-ACC-12 | account | API 구현 PR |
| [회귀 시험] 기간 미수신 가입 대기의 일치·불일치·정보 부족, 이전 키 장애, 정정 전 중복 접수, 기간 수신과 탈퇴 확정·원복의 경합, 지역 통지 실패 시 롤백을 확인한다. 탈퇴한 회원의 원천은 재가입·정정으로 다시 연결하지 않는다(D-ACC-95). | API-ACC-26·62·93·96, EV-ACC-03·04·11·12·14 | account(한일) | API 구현 PR |
| [회귀 시험] 서울 `LINK_CLOSED` → 대전 `ACCOUNT_PURGED` → 서울 재요청에서 서울의 최초 유형·시각이 같고 계정이 재생성되지 않는다. | API-ACC-93 | account | API 구현 PR |
| [연동 시험] 미수신 중 연결 차단, 마감 명단 등록 후 기간 수신, 최초 접수 시각 고정·24시간 경계, 직전 판 누락·역전·동일 판 충돌, 정정으로 즉시 만료, 미가입 회원 대조값 파기 후 같은 종료 결과 재조회 | API-ACC-62·93·96 | account·integration | 이관 연동 시험 전 |
| [안] 시민 아이디 형식(영문 소문자로 시작하는 영문 소문자·숫자 5~20자) | API-ACC-04·08·19 | 규성, 앱 | 앱 연동 전 |
| [안] 번호 변경으로 이관 건을 넘겨받을 때(F-ACC-32 A3, D-ACC-72)의 EV-ACC-12 `previousUserId`와 API-ACC-82·83·91 응답의 `isMigrationLinked` 이름. | API-ACC-62·82·83·91, EV-ACC-12 | 환우 님(integration), 앱 | 이관 연동 시험 전 |
| [협의 제안] 개인 안내를 볼 수 없는 시민의 문의처는 기존 기관이 공고하고 로그인 후 일반 공지로 보완할지 | API-ACC-78, API-NTF-11·12 | 기존 기관·integration·notification | 종료 안내 전 |
| EV-ACC-11에 더한 `SOCIAL_UNLINKED`의 문구와 `MIGRATION_LINKED`의 알림함 전용 채널 제안(D-NTF-51) | EV-ACC-11 | 한일 님(notification) | 알림 문구 확정 때 |
| [연동 시험] 같은 판의 두 회원 참조를 맞바꾸면 둘 다 `DATA_REF_MISMATCH`이고 생성·연결은 0건이다. 참조는 맞지만 검사 후 내용만 바뀌면 `CHECK_MISMATCH`로 보류한다 | API-ACC-61·62 | account·integration | 이관 연동 시험 전 |
| [확인 필요] [정정 사례](#acc-correction-cases)의 최초 전송·보류 응답 보존, 권리자 증빙 전달과 최초 연결 통지의 정정 번호 대조 | API-ACC-61·62 | account·integration | 연동 검증 전 |
| [연동 시험] 가입 대기 뒤 불일치한 지역만 회원 번호 없이 보류하고 중복·역순 수신과 원천 장애 복구 후 재확인을 검증한다 | API-ACC-04·62, EV-ACC-12·14 | account·integration | 이관 연동 시험 전 |
| [연동 시험] 첫 로그인 부분 불일치 건에는 EV-ACC-13 `HELD`만 보낸다. 정정 후 조건을 충족하면 `RELEASED`를 한 번 보내고, 같은 정정 요청에 해제나 EV-ACC-12를 다시 발행하지 않는다 | API-ACC-19·62, EV-ACC-12·13 | account·integration | 이관 연동 시험 전 |
| [연동 시험] [지역별 토픽](#acc-region-topics)의 두 Pod 발행과 서울·대전 양방향 구독·재전송, 타 지역·기존 공용 토픽 접근 차단을 확인한다(D-ACC-51) | EV-ACC-04·12·13·14 | 환우 님(integration), 한일 님, 인프라팀 | 운영 이관 대상의 계정 사전 검사 전 |
| [확인 필요] [수신처별 중복 처리와 원본 보존·파기 기준](Account_기능명세서.md#acc-open)을 합의할 때까지 `moduta.account.withdrawal-replay`의 `capture-enabled`(원본 저장), `dispatch-enabled`(자동 재전송)를 모두 기본값 false로 둔다. 둘 다 켠 경우에만 재전송한다. 기존 완료 건은 소급 저장하지 않는다 | EV-ACC-03·04 | account·rental·billing·integration·mileage·notification·policy·개인정보 및 운영 담당 | 운영 저장·자동 재전송 전 |
| [제안] 철거 뒤 탈퇴 통지 대상이 없고 미발행·재전송 건이 모두 해소됐음을 확인한 뒤 발행 목록과 쓰기 권한을 함께 제거한다. 대상·잔여 건의 확인 방법과 제거 시점을 협의한다 | EV-ACC-04·12·13·14 | integration·인프라팀 | 철거 전 |
| [integration과 맞출 것] 회원 대조값 파기 뒤 `ACC_MIGRATION_REPLAY_PURGED` 처리와 기존 확정 결과 유지·미확정 건 보류 | API-ACC-61 | 환우 님(integration) | 이관 연동 시험 전 |
| [integration과 맞출 것] [회원별 S3 원본 파기 기준](#acc-source-disposal)에 따른 파기 담당·승인 기한·결과 확인 방법을 [#92](https://github.com/MoDuTa/backend/issues/92)에서 협의한다 | API-ACC-61·62 | account·integration·인프라 | 실자료 수령 전 |
| [제안] 세션 사본은 절대 만료까지, 원본 확인 표시·만료 시각 없는 차단 기록은 24시간. 키 누락 시 원본 확인과 gateway의 세션 쓰기 거부를 시험한다 | API-ACC-57 | gateway·인프라팀 | Redis 연동 시험 전 |
| [제안] 기관별 전량 조회·명단 전달 경로, 대량 분할 시 전체 묶음 수·순번·묶음별 멱등 키와 전량 검증, 인프라 최종 확인 기록 | API-ACC-77·78, F-TNT-12 | tenant·integration·인프라팀 | 철거 전 인계 시험 전 |
| [인프라팀 협의 제안] ROOT 긴급 경보의 보조 채널 전환 조건은 [Notification 7장](../notification/Notification_API명세서.md#7-미정)에서 협의한다 | EV-COM-01 | notification·인프라팀 | 운영 전 |
| 이용자 확인값의 인코딩·서명 시험값과 비밀값 배포 확인 | API-ACC-42, Billing API-BIL-11·12 | 규성(billing), 인프라팀 | 운영 화면 연동 전 |
| 웹에서 쿠키 도입을 검토할 경우 별도로 논의한다. 현행은 역할 공통 API-ACC-11의 본문 전달로 확정 | API-ACC-11 | 프론트 | 쿠키 도입 전 |
| [제안] 사전 발급한 탈퇴 증표의 앱 보관 방식과 별도 입력 시각 필드 제거 시점을 정한다 | API-ACC-15·26·76 | 앱 | 앱 연동 전 |
| Rental의 isFinal은 재판정 가능 여부다. Account는 REJECTED로 해당 신청을 끝낸다. Billing NOT_LOCKED가 원본과 다를 때 미확정으로 유지하고 자동 확인 10회 뒤 수동 확인으로 넘기는 흐름을 연동 시험한다 | 3.14, API-ACC-26, API-RNT-51, API-BIL-23 | 규성(rental, billing) | 탈퇴 연동 시험 전 |
| 감사 기록 payload의 항목과 행위 코드, 인프라 통합 수집처의 보관 책임과 연결 방식 | EV-ACC-06 | 인프라팀, 한일 님 | 수집처 연결 전 |
| [개인 종료 안내의 승인 범위·기한과 철회 반영](#acc-notice-revocation) | API-ACC-21·78 | 기존 기관·개인정보 담당·integration·앱 | 개인 안내 제공 전 |

<a id="acc-notice-revocation"></a>

**API-ACC-21 내 정보 조회·API-ACC-78 미완료 회원 안내 명단 접수** · [개인 종료 안내 승인 범위](Account_기능명세서.md#acc-notice-approval)는 중앙 Account 내부에서만 검증한다. 두 API의 요청·응답 필드는 바꾸지 않는다.

Account 내부에서는 범위별 1번부터 연속된 변경을 처리한다. 같은 순번·내용은 재적용하지 않는다. 처리 순번과 확인한 최대 순번, 변경 내용 대조값을 회신한다. 별도로 최신 순번·대조값과 확인 기한을 대조하기 전에는 승인본을 공개하지 않는다. 순번 누락 시 중간 변경을 순서대로 처리해도 과거 안내는 복원하지 않는다. 확인한 최대 순번보다 큰 새 전량 승인과 최신 대조가 필요하다. 조기 종료는 철회와 같이 처리한다.

**외부 연동 제안** · 기존 기관·개인정보 담당·integration·앱과 다음을 맞춘다.

1. 기관의 승인권자가 지역 철거 뒤에도 이용할 수 있는 인증된 별도 경로로 승인 근거 번호, 적용 범위, 유효 기간, 범위별 변경 순번과 효력 시각을 중앙 Account에 직접 등록한다. Account가 반영한 순번을 회신할 때까지 같은 내용으로 재시도한다. 같은 순번·내용은 한 번만 반영하고 이전 승인으로 철회를 되돌리지 않는다.
2. 조기 종료·철회는 해당 범위의 안내를 즉시 차단하고 안내 행을 지운 뒤 반영 결과를 회신한다. 명단 검증 기록은 별도로 관리한다. 변경 순번 누락·내용 충돌·전달 장애 등으로 최신 승인 상태를 확인할 수 없으면 이전 안내도 차단한다. 기관 인증 방식과 전달 장애를 감지할 방법은 공개 전에 합의한다.
3. 조회 시 Account가 보유한 최신 검증 명단의 범위·버전·요청 번호와 실제 종료 적용 번호, 현재 본인 연결, 승인 범위·기한을 함께 확인한다. 대기·충돌·명단 누락·본인 대조 보류·탈퇴 확정 건은 제외한다. 앱은 빈 응답이나 조회 실패 때 이전 안내를 지우고 만료 시각부터 표시하지 않는다.
