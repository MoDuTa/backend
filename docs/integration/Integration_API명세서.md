# 데이터 연동(Integration) 서비스 API 명세서

> **자산 일괄 등록, 정책 초안 전달, 회원 이관, 예외 처리와 활성화 점검**
>
> 외부 API 8개 · 내부 API 3개 · 발행 이벤트 2개 · 수신 이벤트 4개

- 담당 · 최환우 · 작성일 2026-12-18 · 설계안 · 2026-12-20 회원 이관 방식 단일화 반영 · 2026-12-21 계정 사전 등록과 첫 로그인 뒤 권리 반영 · 2026-12-22 회원 이관 재확인·철회 기준 반영 · 2026-12-23 등록 뒤 번호 정정·보관 기한 판정 보완 · 2026-12-24 Prediction 대여소 공개 자료 번호 조회 추가 · 2026-12-28 시험 회원 준비와 운영 이관 시작 조건 구분
- 기준 · [Integration 기능명세서](Integration_기능명세서.md) 0.6·부록 B.4 · [Integration ERD](Integration_ERD.md) · [SQL](Integration_ERD.sql) · Account·Tenant·Policy `e873209`, 공통 설계 `64f286d` 대조 · 회원 이관 재확인과 개시 뒤 철회는 [Account API 명세서](../account/Account_API명세서.md)의 API-ACC-62·93·94 기준
- 적용 · [공통 API·DB 규격](../공통_API·DB규격.md) 1~6·8·9장, [공통 설계](../공통_설계문서.md) 8·10장
- 경로 · 외부는 Gateway가 `/api`를 뗀 서비스 경로로 표기합니다. 내부 호출은 같은 지역 또는 중앙에만 허용합니다. 예시는 가상 지역 `001`입니다.

[API 목록](#1-api-목록) · [외부 API](#2-외부-api) · [내부 API](#3-내부-api) · [보내는 이벤트](#4-보내는-이벤트) · [받는 이벤트](#5-받는-이벤트) · [오류 코드 전체](#6-오류-코드-전체) · [미정](#7-미정) · [후속 작업과 검증](#부록-후속-작업과-검증)

## 1. API 목록

번호를 누르면 해당 API의 요청·응답과 예외로 이동합니다.

시민은 본인 계정과 연결된 지역의 결과만, 지자체 MASTER는 자기 지역의 처리 결과와 예외만 확인합니다. 자료 수집·검증·복구는 자동으로 실행합니다. 파일 업로드, 설정 변경, 강제 재개, 소유자 지정, 직접 지급 API는 없습니다.

회원 이관 방식은 [거부한 회원을 뺀 전원의 일괄 이관](#itg-migration-mode) 하나입니다. 기존 기관이 종료 전에 회원에게 이전 사실과 거부 방법을 알리고, 거부한 회원을 거부 마감일(종료 7일 전(안))의 마감 명단에서, 그 뒤 거부·철회·탈퇴한 회원을 종료 확정본에서 뺍니다. Integration은 마감 명단의 전원을 지자체 준비 상태에서 Account에 미리 등록하고, 거래 마감(종료일 22:00(안)) 뒤 종료 확정본으로 추가 등록과 종료 요청을 마칩니다. 이 일이 끝나야 서비스를 개시하며(거래 마감 다음 날 04:00(안)), 이용권·마일리지·완료 대여 이력은 개시 뒤 회원의 첫 로그인을 확인한 다음에 보냅니다(D-ITG-49·50).

| 번호 | 메서드 | 경로 | 호출자 | 기능 | 멱등 키 |
| --- | --- | --- | --- | --- | --- |
| [API-ITG-01](#api-itg-01) | GET | `/admin/integration/asset-results` | 지자체 MASTER | F-ITG-02 자산 등록 예외 확인과 정정 근거 등록<br>자산 제출·검증·등록 결과 조회 | 없음 |
| [API-ITG-02](#api-itg-02) | GET | `/admin/integration/migration-summaries` | 지자체 MASTER | F-ITG-12 회원 이관 예외 확인과 정정 근거 등록<br>이관 진행 집계 조회 | 없음 |
| [API-ITG-03](#api-itg-03) | GET | `/admin/integration/migration-exceptions` | 지자체 MASTER | F-ITG-12 회원 이관 예외 확인과 정정 근거 등록<br>이관 예외 목록 조회 | 없음 |
| [API-ITG-04](#api-itg-04) | GET | `/admin/integration/exceptions/{exceptionId}` | 지자체 MASTER | F-ITG-02 자산 등록 예외 확인과 정정 근거 등록 / F-ITG-12 회원 이관 예외 확인과 정정 근거 등록<br>예외 상세 조회 | 없음 |
| [API-ITG-05](#api-itg-05) | GET | `/admin/integration/exceptions/{exceptionId}/actions` | 지자체 MASTER | F-ITG-02 자산 등록 예외 확인과 정정 근거 등록 / F-ITG-12 회원 이관 예외 확인과 정정 근거 등록<br>예외별 조치 이력 조회 | 없음 |
| [API-ITG-06](#api-itg-06) | POST | `/admin/integration/exceptions/{exceptionId}/actions` | 지자체 MASTER | F-ITG-02 자산 등록 예외 확인과 정정 근거 등록 / F-ITG-12 회원 이관 예외 확인과 정정 근거 등록 | Idempotency-Key |
| [API-ITG-07](#api-itg-07) | GET | `/me/integration/migrations` | 시민 본인 | F-ITG-09 이관 대상 회원 계정 등록·연결<br>본인 이관 진행 조회 | 없음 |
| [API-ITG-08](#api-itg-08) | GET | `/internal/integration/activation-checks/current` | 중앙 tenant | F-ITG-08 기관별 자료 표준화와 임시 보관<br>최초 활성화 전환 준비 조회 | 없음 |
| [API-ITG-09](#api-itg-09) | GET | `/admin/integration/import-records` | 지자체 MASTER | F-ITG-02 자산 등록 예외 확인과 정정 근거 등록 / F-ITG-12 회원 이관 예외 확인과 정정 근거 등록<br>관할 자료 목록 조회 | 없음 |
| [API-ITG-14](#api-itg-14) | GET | `/ops/integration/ended/asset-conflicts` | ROOT | F-ITG-14 종료 지역의 미해결 자산 결과 모순 조회 | 없음 |
| [API-ITG-10](#api-itg-10) | GET | `/internal/integration/migrations/handover-proofs` | 중앙 tenant | F-ITG-11 종료 확정본과 회원별 승계 결과 대조<br>철거 전 계정 인수 증빙·업무별 미확정 번호 조회 | 없음 |
| [API-ITG-11](#api-itg-11) | GET | `/internal/integration/station-numbers` | 같은 지역 prediction | F-ITG-04 검증된 자산 반영과 결과 확정<br>대여소 공개 자료 번호 조회 | 없음 |
| [API-ITG-12](#api-itg-12) | POST | `/internal/integration/asset-submissions` | 같은 지역 integration 자료 준비 작업 | F-ITG-01 자산 완료 목록 통지·재통지 | 기관·종류·묶음·판 |
| [API-ITG-13](#api-itg-13) | POST | `/ops/integration/ended/asset-conflicts/{id}/resolution` | ROOT | F-ITG-14 종료 후 결과 모순 해결 | 처리자·예외·근거 |

### 1.1 HTTP 호출과 별도로 실행하는 작업

기능 번호는 아래 작업과 2·3장의 API를 함께 가리킵니다. 예외별 판단과 다음 조치는 6장에 있습니다.

**S1 지자체 번호와 업무 허용 여부 확인(공통 흐름)** · 신규 접수와 관리자 조치는 허용 여부를 확인하지 못하면 거절합니다. 기접수 작업은 전송을 보류하고 확인 가능한 기존 결과만 읽습니다. 독립 작업의 호출 시점과 예외는 3.3절·6장을 따릅니다.

| 기능 | 시작 조건과 실행 단위 | 근거 |
| --- | --- | --- |
| F-ITG-05 지자체 상태 변경 반영 | EV-TNT-02 수신 또는 원본 복구. 예정은 통째로 교체하고 확정한 상태와 후속 작업은 한 번만 반영 | D-ITG-02·14·21·32·38·44 |
| F-ITG-06 지자체별 자료 설정 자동 적용 | 자료가 도착하거나 작업을 복구할 때 같은 지역 설정과 완료 목록을 확인 | D-ITG-22·23·24·30·33·34·46·47 |
| F-ITG-13 공개 자료 자동 변환과 등록 파일 준비 | 승인된 공개 자료 한 판 도착 시 등록용과 참고용 분리, 공개 자료 번호의 근거 보존 | D-ITG-01·18·30·31·33·61 |
| F-ITG-01 지자체 자산 파일 자동 접수 | 자산 완료 목록 게시와 재통지마다 새 접수 여부 확인 | D-ITG-01·02·06·11·17·18·20·30·33 |
| F-ITG-03 제출 파일 전체 검증 | 접수한 제출 전체 검증과 검증 행 저장 | D-ITG-01·05·06·07·08·10·12·17 |
| F-ITG-04 검증된 자산 반영과 결과 확정 | 반영 대기 진입 또는 자동 재개. 단계별 일괄 전송과 결과 확인, 대여소 번호 연결 근거 저장 | D-ITG-02·03·04·06·07·09·13·14·15·16·18·21·61 |
| F-ITG-07 기존 회원 자료 자동 수집 | 준비본·마감 명단·종료 확정본을 구분하고 회원 명단을 기존 기관의 마감 집계와 대조. 운영 중지 중에는 대기 | D-ITG-22·23·24·27·34·47·49 |
| F-ITG-08 기관별 자료 표준화와 임시 보관 | 준비본·마감 명단·종료 확정본을 따로 검사하고 각 판의 회원 행을 모두 이관 대상으로 확인. 종료 확정본과 등록 기록의 차이를 빠진 회원 사유 목록과 대조. API-ITG-08은 결과만 읽음 | D-ITG-24·25·28·29·34·42·46·47·49 |
| F-ITG-09 이관 대상 회원 계정 등록·연결 | 마감 명단 검증이 끝나고 지자체가 준비 상태이면 그 전원을 기관별로 미리 등록. 거래 마감 뒤 종료 확정본으로 추가 등록(A1)과 종료 요청(A2). EV-ACC-12 또는 본인 조회 때의 재확인으로 첫 로그인 완료 확인(P1). 가입 대기 분할 대조와 불일치 보류(P2) | D-ITG-22·23·25·27·34·42·45·47·49·50·51·57·58·63·64 |
| F-ITG-10 이용권·마일리지 승계와 대여 이력 저장 | 서비스 개시 뒤 첫 로그인 대기가 아닌 회원의 항목만 독립 전송 | D-ITG-25·26·27·28·34·37·38·39·42·47·50·58 |
| F-ITG-11 종료 확정본과 회원별 승계 결과 대조 | 계정·항목·정정의 최초 결과 대조. 지자체 운영 종료 후 미확정 결과 확인과 인계. [기관별 안내 명단 전송·대조](#itg-notice-api) 후 Tenant가 두 증빙을 직접 조회 | D-ITG-26·27·28·29·37·38·39·42·45·47·48·58 |
| F-ITG-14 중단된 등록 작업의 결과 확인 | 지자체 운영 종료 직후 한 번, 이후 미확정 자산이 남는 동안 1시간마다 확인 | D-ITG-03·19·32·36 |
| F-ITG-15 미처리 작업 점검과 자동 복구 | 기동 시와 5분마다 미처리·기한·복구 시각 확인. 기존 점검 중 하루 한 번 API-TNT-29로 사본 대조. 짧은 재시도는 별도 예약 시각에 실행. 하루 한 번 파기 전 등록·첫 로그인 상태 확인. 미확정 시 유예, 기한 내 완료는 후속 처리 | D-ITG-05·13·15·27·29·32·35·36·37·38·39·40·41·42·44·45·46·47·51·58 |
| F-ITG-16 기존 운영 정책·요금제·판매 상품 초안 전달 | 준비 중인 전환 지역의 최신 자료 또는 정정본을 지자체 단위로 전송. API-POL-20이 접수한 최신 차수 확인 | D-ITG-46 |

### 1.2 공통 요청·응답

- 업무 ID는 소문자 하이픈 UUIDv7 문자열, 지자체 번호는 001–999의 3자리 문자열입니다. 외부 번호와 원본 판은 앞자리 0을 유지합니다. 기존 기관 `legacyOrgId`와 원천 시스템 `sourceSystemId`는 각각 영문 대문자·숫자·밑줄 1–40자입니다. bigint 누계·잔액은 10진 문자열입니다. 단건 금액·포인트와 숫자 버전·차수·순번·변경 순서는 JSON 정수입니다. 외부 원본 판 `sourceVersion`과 회원·지갑 발급 차수 `issueSeq`·`walletSeq`는 앞자리 0을 보존하는 문자열입니다. 일시는 ISO 8601 한국 시각(+09:00)입니다.
- 외부 목록은 `data` 배열과 `page`를 반환합니다. 마지막 정렬값과 내부 구분값으로 동률을 가르고, 업무 순서를 ID로 추정하지 않습니다. 커서는 호출자·지역·API·경로·검색 조건·크기에 묶인 변조 방지 불투명 값입니다. 작업 상태와 보관 기한이 바뀌어 오래된 목록에서 조치하는 일을 줄이기 위해 커서의 유효기간은 첫 페이지 조회 후 15분으로 정합니다. 기한이 지나면 커서를 빼고 첫 페이지부터 다시 조회합니다. 페이지마다 관할과 보존 기한을 재검사합니다. 마지막이면 `nextCursor`는 null입니다.
- 실패는 `code`·`message`·`requestId` 세 문자열로 반환합니다. 요청 본문, 권한 밖 대상의 존재, 개인정보 원문, 저장 경로와 내부 예외를 응답이나 일반 로그에 넣지 않습니다. 관리자에게는 회원 식별값·이용권 번호·잔액·개별 금액을 숨깁니다. 응답 재사용을 막기 위해 조회 결과에 `Cache-Control: no-store`를 적용합니다.

## 2. 외부 API

[Gateway](../gateway/Gateway_API명세서.md#12-헤더)가 모든 요청에서 로그인·세션·역할과 지역을 확인합니다. 요청 표와 예시는 클라이언트 기준입니다. Gateway가 검증해 전달하는 `X-User-ID`, `X-User-Role`, `X-Session-ID`, `X-Session-Version`, 관리자 `X-User-Tenant-ID`로 소속과 본인을 확인합니다. 외부에서 넣은 사용자·세션·내부 서비스 헤더를 신뢰하지 않습니다. `X-Request-ID`는 추적용으로 후속 호출에 전달합니다. 본문 기본 상한 1MB, 별도 업무별 횟수 제한은 없습니다. 미등록 지역 404, 철거 지역 410과 세션 오류 등 Gateway 선차단은 해당 서비스의 계약을 따릅니다.

- **자산 결과만 조회(A1)** · Redis의 `tenant:status:{지자체 번호}`를 참고하고 누락·장애면 Tenant [API-TNT-29](../tenant/Tenant_API명세서.md#api-tnt-29)에 한 번 묻습니다. 둘 다 실패하면 저장 결과와 상태 확인 불가만 반환합니다. 이 값으로 조치를 허용하지 않습니다.
- **운영 종료 후 ROOT 조회** · API-ITG-14는 지역에 확정된 ENDED 사본에서만 조회한다.
- **회원 관리자 조회와 모든 조치(S1)** · 매 요청마다 API-TNT-29의 `data.operationStatus`로 준비(`READY`)·활성(`ACTIVE`)·운영 중지(`PAUSED`)를 확인합니다. 등록 대기(`REGISTERED`)·운영 종료(`ENDED`)는 거절합니다. 새 번호로 같은 행정기관의 이전 자료를 볼 수 없습니다. 회원 상세는 승인 기한·철회·탈퇴 확정·참여 종료도 확인합니다. 시민 조회는 지역 자체 기록만 사용합니다.
- **최초 진입** · 관리자는 [API-ITG-09 관할 자료 목록 조회](#api-itg-09)에서 자료를 고릅니다. 알림의 예외 번호가 있으면 [API-ITG-04 예외 상세 조회](#api-itg-04)로 바로 갑니다. 시민은 Account에서 연결 지역을 선택한 뒤 [API-ITG-07 본인 이관 진행 조회](#api-itg-07)를 사용합니다.

<a id="api-itg-01" name="api-itg-01"></a>

### 2.1 API-ITG-01 자산 제출·검증·등록 결과 조회

- GET `/admin/integration/asset-results` · F-ITG-02 자산 등록 예외 확인과 정정 근거 등록 · D-ITG-02·13·14·18·19·23
- 자료 묶음은 접수 전 오류와 변환 결과까지 포함합니다. 접수 후에는 제출 번호로 한 판을 찾습니다. 제출 전 공개 변환은 변환 번호로 열고 이후 제출에 연결됐으면 같은 변환과 연결된 결과를 반환합니다. A1의 표시용 상태 확인에 실패해도 저장 결과를 돌려줍니다. 파일·단계 순서, 원본 행 오름차순으로 읽고 한 행의 여러 오류는 함께 표시합니다. 행이 없는 제출과 파일·변환 오류도 행 번호가 없는 항목으로 남깁니다.

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
| --- | --- | --- | --- | --- | --- |
| header | Authorization | string | Y | 일반 세션 | Bearer 토큰, 지자체 MASTER |
| header | X-Tenant-ID | string | Y | 대상 지자체 | 001~999, 관리자 소속과 일치 |
| query | bundleId | string | 조건 | 자료 묶음 번호 | 원래 발급값 1~40자. bundleId·submissionId·conversionId 중 하나만 지정 |
| query | submissionId | string | 조건 | 제출 번호 | UUIDv7, 제출 한 건 |
| query | conversionId | string | 조건 | 공개 자료 변환 번호 | UUIDv7, 선택한 변환 한 건. 제출 전에도 허용 |
| query | legacyOrgId | string | N | 기존 기관 | 묶음 한정, R-ITG-05 |
| query | kind | string | N | 자료 종류 | 묶음 한정, PUBLIC·DATASET·BEACON·MAPPING |
| query | sourceVersion | string | N | 자료 버전 | 묶음 한정, 승인된 원본 1~40자 |
| query | cursor | string | N | 다음 위치 | 직전 page.nextCursor, 처음은 생략 |
| query | size | integer | N | 한 페이지 상한 | 1~100, 기본 20 |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
| --- | --- | --- | --- | --- |
| 200 | data | array | N | 행 또는 파일·변환 단위 결과 |
| 200 | data[].tenantId | string | N | 접수 또는 통지 당시 지자체 번호 |
| 200 | data[].tenantStatus | string | Y | REGISTERED·READY·ACTIVE·PAUSED·ENDED, 확인 불가 시 null |
| 200 | data[].bundleId | string | N | 자료 묶음 번호 |
| 200 | data[].sourceVersion | string | N | 원본 판 |
| 200 | data[].submissionId | string | Y | 제출 번호, 접수 전에는 null |
| 200 | data[].submissionStatus | string | Y | RECEIVED·VALIDATING·INVALID·READY·APPLYING·HELD·COMPLETE, 접수 전 null |
| 200 | data[].conversionStatus | string | Y | 공개 자료의 READY 제출 가능, INCOMPLETE 보완 필요, REFERENCE 참고 전용, NO_NEW 신규 대상 없음. 해당 없으면 null |
| 200 | data[].stage | string | N | NOTICE·CONVERSION·STATION·BIKE·BEACON·MAPPING |
| 200 | data[].fileName | string | Y | 자료 종류별 표시용 파일명, 저장 경로 제외 |
| 200 | data[].rowNo | integer | Y | 자산 CSV의 논리 레코드 번호. 헤더 1, 첫 데이터 2. 파일 전체 오류 등은 null |
| 200 | data[].rowStatus | string | Y | INVALID·VALID·PENDING·SUCCESS·FAILED·UNKNOWN·NOT_REGISTERED, 행이 없으면 null |
| 200 | data[].assignedId | string | Y | 확인한 대여소 번호·자전거 식별번호·고정 비콘 번호 |
| 200 | data[].beaconStatus | string | Y | 비콘·매핑 성공 당시 UNINSTALLED 미설치, INSTALLED 설치, REMOVED 철거. 그 외 null |
| 200 | data[].nextCheckAt | string | Y | 다음 결과 확인 또는 자동 복구 시각, 예약 없으면 null |
| 200 | data[].issues | array | N | 해당 위치의 오류, 없으면 빈 배열 |
| 200 | data[].issues[].exceptionId | string | Y | 예외 상세 번호, 단순 진행 중이면 null |
| 200 | data[].issues[].fieldName | string | Y | 오류 열 이름. 손상된 헤더는 첫 열을 1로 센 열 번호를 문자열로 표시. 열과 무관하면 null |
| 200 | data[].issues[].errorClass | string | N | 6장 작업 분류 |
| 200 | data[].issues[].reason | string | N | 값을 제외한 실패·보류 사유 |
| 200 | data[].issues[].evidenceAccepted | boolean | N | 근거 접수 이력 존재 여부 |
| 200 | page.nextCursor | string | Y | 다음 페이지 커서, 마지막이면 null |
| 200 | page.size | integer | N | 적용한 페이지 상한 |

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
| --- | --- | --- | --- |
| 400 | ITG_INVALID_INPUT | 번호·검색 조건의 형식 오류, 필수값 누락 또는 허용하지 않은 필드 입력 | F-ITG-02 입력 |
| 400 | ITG_INVALID_CURSOR | 커서 손상·만료 또는 대상·검색 조건 불일치 | F-ITG-02 입력 |
| 403 | ITG_FORBIDDEN | 지자체 MASTER 이외의 접근 또는 소속·요청 지역 불일치 | F-ITG-02 E1 |
| 404 | ITG_NOT_FOUND | 소속 범위에 대상 없음 또는 허용 기간 경과 | F-ITG-02 E1 |
| 409 | ITG_AMBIGUOUS_BUNDLE | 검색 범위에 여러 판 또는 기관이 있음 | F-ITG-02 입력 |
| 503 | ITG_UNAVAILABLE | 저장 기록을 읽지 못함 | F-ITG-02 A1 |

**요청 예시**

```http
GET /admin/integration/asset-results?submissionId=0193d4e7-1da0-7fa4-a501-f4c7b1632001 HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
```

**응답 예시**

```json
{
  "data": [
    {
      "tenantId": "001",
      "tenantStatus": "READY",
      "bundleId": "ASSET_12",
      "sourceVersion": "v1",
      "submissionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632001",
      "submissionStatus": "HELD",
      "conversionStatus": null,
      "stage": "BIKE",
      "fileName": "bikes.csv",
      "rowNo": 2,
      "rowStatus": "FAILED",
      "assignedId": null,
      "beaconStatus": null,
      "nextCheckAt": null,
      "issues": [
        {
          "exceptionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632003",
          "fieldName": "devicePublicKey",
          "errorClass": "ITG_DEVICE_KEY_CONFLICT",
          "reason": "다른 자전거에 연결된 공개키입니다.",
          "evidenceAccepted": false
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

<a id="api-itg-02" name="api-itg-02"></a>

### 2.2 API-ITG-02 이관 진행 집계 조회

- GET `/admin/integration/migration-summaries` · F-ITG-12 회원 이관 예외 확인과 정정 근거 등록 · D-ITG-23·24·27·28·29·34·42·47·53·55
- 한 판을 고정하고 원천 회원·이용권·과거 대여·지갑별 집계를 돌려줍니다. A1은 이 호출로 끝납니다. 보류 건수와 정정 대상 건수는 다릅니다. S1을 통과해야 하며, 조회로 수집이나 재전송을 시작하지 않습니다.
- 회원 파일의 행 수는 `memberSelection`으로 먼저 대조합니다. 같은 기관·판에서 확인한 모든 원천 시스템의 파일을 합산해 **마감 회원 수 − 기관이 제외한 수 = 실제 행 수**, **실제 행 수 = 입력 검사 통과 + 입력 오류 보류**가 성립해야 합니다. 기존 기관이 그 판을 만들기 전에 뺀 이전 거부·철회·탈퇴 회원은 실제 행에도 포함하지 않습니다. 마감 명단과 종료 확정본은 서로 다른 이관 번호이며 각각 조회합니다. 파일 일부가 빠졌거나 집계가 맞지 않으면 집계를 null로 두고 ‘집계 확인 중’으로 표시합니다.
- 다음으로 입력 검사를 통과한 회원에 한해 `counts`의 처리 결과를 대조합니다. 확정본의 계정 총건수(`kind=ACCOUNT`의 `total`)는 `memberSelection.eligibleRows`와 같아야 합니다. 전화번호 오류·기관 내 중복·이름 불일치·소유자 충돌은 입력 검사 후에 확인하므로 계정의 `held`에 포함합니다. 입력 오류로 보류한 행은 `counts`에 다시 넣지 않습니다. 마감 명단의 `counts`는 `ACCOUNT`만 채우고 나머지 세 종류는 건수 0입니다.
- 이관 결과는 `memberResult`로 봅니다(D-ITG-53). **입력 유효 대상 수 = 현재 등록한 수 + 현재 보류한 수 + 결과 대기 수**가 성립합니다. 가입 대기는 등록 수에 한 번만 포함합니다. 연결되면 가입 대기에서 연결로 이동하고 보류가 확인되면 등록에서 빼고 보류로 옮깁니다. 전체 대상 수는 입력 유효 대상 수 + 입력 오류 수로 검산합니다. 등록 뒤 불일치나 종전 번호 오류로 보류된 `CREATED`·`LINKED` 회원은 등록 수에서 빼고 보류 수에만 넣습니다. 정정 해제 시 반대로 옮깁니다. 최초 성공 이력은 보존하고 현재 상태로만 집계합니다. 첫 로그인을 마친 수는 Integration이 EV-ACC-12나 재확인으로 완료를 확인한 건이고, 정상 계정에 연결돼 처음부터 대기가 아니던 건은 세지 않습니다. 종료 요청으로 닫은 수, 보관 기한 만료로 파기한 수, 운영 종료로 미전송 종료한 수(D-ITG-55)는 위 등식과 따로 셉니다. 이름·전화번호·생년월일 원문은 어느 항목에도 없습니다(D-ITG-52).
- 자료 종류별로 같은 시점의 여섯 분류 합을 해당 종류의 총건수와 대조합니다. 처리 중은 대기, 일시 보류는 보류에 포함합니다. 실제 반납 없이 종결된 대여도 원본에 포함하며 `excluded`에서만 셉니다. 반납은 확인됐으나 대여소 번호가 빠지면 `held`입니다. 지갑 중복 표시와 별도 정정은 최초 이관 건수에 더하지 않습니다. 목록을 읽지 못한 종류는 일곱 건수와 해당 생성·연결 또는 발급 상태별 건수를 모두 null로 둡니다. 화면에는 ‘집계 확인 중’으로 표시합니다. 확인된 0건은 문자열 "0"입니다. 집계와 예외 목록은 같은 이관 번호로 조회합니다. 이전 판의 검증 성공은 현재 준비 완료로 표시하지 않습니다.

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
| --- | --- | --- | --- | --- | --- |
| header | Authorization | string | Y | 일반 세션 | Bearer 토큰, 지자체 MASTER |
| header | X-Tenant-ID | string | Y | 대상 지자체 | 001~999, 관리자 소속과 일치 |
| query | bundleId | string | 조건 | 기관 자료 묶음 번호 | 완료 목록의 참조 1~40자, migrationId와 택일 |
| query | migrationId | string | 조건 | 이관 번호 | UUIDv7, bundleId와 택일 |
| query | legacyOrgId | string | N | 기관 식별값 | 묶음 한정, R-ITG-05 |
| query | sourceVersion | string | N | 이관 자료 버전 | 묶음 한정, 원본 1~40자 |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
| --- | --- | --- | --- | --- |
| 200 | data.migrationId | string | Y | 이관 번호, 수집 전 null |
| 200 | data.phase | string | Y | PRELIMINARY 준비본, ROSTER 마감 명단 또는 FINAL 종료 확정본, 확인 전 null |
| 200 | data.isCurrent | boolean | Y | 기관·단계의 현재 승인 판이면 true, 이전 판은 false, 수집 전 null. 검증 통과와 별도 |
| 200 | data.status | string | Y | COLLECTING·CONVERTING·PREPARED·VERIFIED·HELD, 수집 전 null |
| 200 | data.finalVerified | boolean | N | 이 판의 거래 마감·기관 전체 검증 통과 여부. 마감 명단은 항상 false |
| 200 | data.memberSelection | object | Y | 기관·마감 명단 또는 종료 확정본별 회원 행 집계. 준비본, 검사 전 또는 집계 미확정은 null. 각 건수는 0 이상 10진 문자열 |
| 200 | data.memberSelection.closingMembers | string | N | 기존 기관의 마감 집계에 적힌 마감 회원 수 |
| 200 | data.memberSelection.orgExcludedMembers | string | N | 기존 기관이 이전 거부·철회·기존 서비스 탈퇴로 그 판에서 뺀 회원 수. 신원은 받지 않음 |
| 200 | data.memberSelection.actualRows | string | N | 회원 파일의 전체 데이터 행 수. 헤더 제외, 오류 행 포함 |
| 200 | data.memberSelection.eligibleRows | string | N | 입력 검사를 통과해 이관 대상이 된 수. Account 전화번호 검사 전 기준 |
| 200 | data.memberSelection.invalidRows | string | N | 원천 회원 참조 오류 등 입력 오류로 보류한 수. 오류가 여러 개여도 해당 행은 한 번만 집계 |
| 200 | data.counts | array | N | 종류별 한 항목씩 네 항목. 건수는 0 이상 10진 문자열 |
| 200 | data.counts[].kind | string | N | ACCOUNT·PASS·RENTAL·WALLET |
| 200 | data.counts[].total | string | Y | 입력 검사를 통과한 회원과 그 회원의 자료 중 해당 종류의 원본 수. 회원 행 집계를 확인할 수 없으면 null |
| 200 | data.counts[].waiting | string | Y | 대기와 처리 중 |
| 200 | data.counts[].retry | string | Y | 재시도 대기 |
| 200 | data.counts[].confirmed | string | Y | 최초 저장 및 대조 확인 |
| 200 | data.counts[].held | string | Y | 보류 |
| 200 | data.counts[].excluded | string | Y | 사전 제외. 이관 대상 밖임을 확인한 건수로, 저장 성공이나 정정 대기에는 포함하지 않음 |
| 200 | data.counts[].ended | string | Y | 처리 종료 |
| 200 | data.createdCount | string | Y | 종전 계정 생성 확인 수. 가입 대기는 제외 |
| 200 | data.waitingCount | string | Y | 회원번호 없이 정상 접수된 WAITING 수. 미전송·미응답과 PASS 보류는 제외 |
| 200 | data.linkedCount | string | Y | 계정 연결 확인 수 |
| 200 | data.memberResult | object | Y | 이 판의 이관 결과 집계. 준비본, 검사 전 또는 집계 미확정은 null. 각 건수는 0 이상 10진 문자열 |
| 200 | data.memberResult.targetCount | string | N | 이관 대상 수. `memberSelection.eligibleRows`와 같음 |
| 200 | data.memberResult.inputErrorCount | string | N | 이 판의 회원 파일 중 입력 오류로 등록 대상에 넣지 못한 수. targetCount는 입력 검사를 통과한 수이며 두 수의 합을 실제 회원 행 수와 대조 |
| 200 | data.memberResult.registeredCount | string | N | 현재 등록 수. `createdCount` + `linkedCount` + `waitingCount`로, 등록 뒤 보류가 유지된 회원은 제외 |
| 200 | data.memberResult.heldCount | string | N | 현재 보류 수. 사전 검사·등록 때의 보류·거절과 등록 뒤 부분 불일치와 종전 번호 보류를 포함하고 입력 오류는 제외 |
| 200 | data.memberResult.pendingCount | string | N | 결과 대기 수. 아직 보내지 않았거나 응답을 받지 못한 회원 |
| 200 | data.memberResult.heldReasons | array | N | 보류 사유별 건수. 없으면 빈 배열 |
| 200 | data.memberResult.heldReasons[].errorClass | string | N | [6.2](#62-자동-처리와-이벤트-예외)의 오류 분류 |
| 200 | data.memberResult.heldReasons[].count | string | N | 그 사유로 보류한 회원 수 |
| 200 | data.memberResult.firstLoginCompletedCount | string | N | 첫 로그인을 마친 수. 첫 로그인 대기로 등록됐다가 완료를 확인한 회원 |
| 200 | data.memberResult.memberClosedCount | string | N | API-ACC-93이 종료를 확인한 수. 정정본의 개시 뒤 철회도 포함하며 지역 처리 종료만으로는 세지 않음 |
| 200 | data.memberResult.retentionExpiredCount | string | N | 보관 기한 만료(서비스 개시 뒤 1년 또는 3년)로 자료를 파기한 수 |
| 200 | data.memberResult.tenantEndedUnsentCount | string | N | 운영 종료로 미전송 종료한 수(안). 지자체 운영 종료 적용 확정 때 첫 로그인 대기·가입 대기 뒤 불일치 보류·미연결 PASS 보류 상태에서 권리 자료를 한 번도 보내지 않은 채 보관 자료를 파기한 회원. 철거 전 미확정 목록(`pendingLists`)과 계정 인수에는 들어가지 않음(D-ITG-55) |
| 200 | data.completedMemberCount | string | Y | F-ITG-11의 최초 대조를 완료한 원천 회원 수. 계정 등록이나 미확정 건 인수만 끝난 회원은 제외하며 집계 미확정은 null |
| 200 | data.walletCorrections | object | Y | 선택한 판에서 지갑별 정정 한 건씩 별도 집계. 최초 이관 건수에 더하지 않음. 집계 미확정은 null |
| 200 | data.walletCorrections.waiting | string | N | 전송 대기·처리 중·성공 응답 대조 중 |
| 200 | data.walletCorrections.retry | string | N | 응답 미확정으로 재시도 대기 |
| 200 | data.walletCorrections.confirmed | string | N | 실제 반영 차액까지 대조 완료 |
| 200 | data.walletCorrections.held | string | N | 잔액 부족·결과 불일치 등으로 보류 |
| 200 | data.walletCorrections.ended | string | N | 최종 거절 또는 처리 종료 |
| 200 | data.issuedCount | string | Y | 이용권 발급으로 최초 저장 |
| 200 | data.queuedCount | string | Y | 승계 대기로 최초 저장 |
| 200 | data.expiredCount | string | Y | 만료 미발급으로 최초 저장 |
| 200 | data.nextCheckAt | string | Y | 계정 등록·자동 복구 중 가장 이른 다음 확인 시각. 근거 대기처럼 예약이 없으면 null |

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
| --- | --- | --- | --- |
| 400 | ITG_INVALID_INPUT | 번호·검색 조건의 형식 오류, 필수값 누락 또는 허용하지 않은 필드 입력 | F-ITG-12 입력 |
| 403 | ITG_FORBIDDEN | 지자체 MASTER 이외의 접근 또는 소속·요청 지역 불일치 | F-ITG-12 E1 |
| 404 | ITG_NOT_FOUND | 소속 범위에 대상 없음 또는 허용 기간 경과 | F-ITG-12 E1 |
| 409 | ITG_AMBIGUOUS_BUNDLE | 검색 범위에 여러 판 또는 기관이 있음 | F-ITG-12 입력 |
| 409 | ITG_STATE_BLOCKED | S1의 허용 상태 밖 | F-ITG-12 E1 · S1 E2 |
| 503 | ITG_STATE_UNAVAILABLE | Tenant 무응답·판정 누락·모순 | F-ITG-12 E1 · S1 E1 |
| 503 | ITG_UNAVAILABLE | 저장 기록을 읽지 못함 | F-ITG-12 A1 |

**요청 예시**

```http
GET /admin/integration/migration-summaries?migrationId=0193d4e7-1da0-7fa4-a501-f4c7b1632004 HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
```

**응답 예시** · 확정본의 회원 3명 중 1명은 원천 회원 참조가 잘못돼 보류됐습니다. 입력 검사를 통과한 2명 중 1명은 기존 정상 계정에 연결됐고 1명은 전화번호 오류로 보류됐습니다. 과거 대여 3건 중 반납 완료 1건은 저장했고, 반납 없이 종결된 1건은 사전 제외했습니다. 반납 기록에서 대여소 번호가 빠진 1건만 보류했습니다.

```json
{
  "data": {
    "migrationId": "0193d4e7-1da0-7fa4-a501-f4c7b1632004",
    "phase": "FINAL",
    "memberSelection": {
      "closingMembers": "4",
      "orgExcludedMembers": "1",
      "actualRows": "3",
      "eligibleRows": "2",
      "invalidRows": "1"
    },
    "isCurrent": true,
    "status": "VERIFIED",
    "finalVerified": true,
    "counts": [
      {
        "kind": "ACCOUNT",
        "total": "2",
        "waiting": "0",
        "retry": "0",
        "confirmed": "1",
        "held": "1",
        "excluded": "0",
        "ended": "0"
      },
      {
        "kind": "PASS",
        "total": "1",
        "waiting": "0",
        "retry": "0",
        "confirmed": "1",
        "held": "0",
        "excluded": "0",
        "ended": "0"
      },
      {
        "kind": "RENTAL",
        "total": "3",
        "waiting": "0",
        "retry": "0",
        "confirmed": "1",
        "held": "1",
        "excluded": "1",
        "ended": "0"
      },
      {
        "kind": "WALLET",
        "total": "0",
        "waiting": "0",
        "retry": "0",
        "confirmed": "0",
        "held": "0",
        "excluded": "0",
        "ended": "0"
      }
    ],
    "createdCount": "0",
    "linkedCount": "1",
    "waitingCount": "0",
    "memberResult": {
      "targetCount": "2",
      "inputErrorCount": "1",
      "registeredCount": "1",
      "heldCount": "1",
      "pendingCount": "0",
      "heldReasons": [
        {
          "errorClass": "ITG_PHONE_INVALID",
          "count": "1"
        }
      ],
      "firstLoginCompletedCount": "0",
      "memberClosedCount": "0",
      "retentionExpiredCount": "0",
      "tenantEndedUnsentCount": "0"
    },
    "completedMemberCount": "0",
    "walletCorrections": {
      "waiting": "0",
      "retry": "0",
      "confirmed": "0",
      "held": "0",
      "ended": "0"
    },
    "issuedCount": "0",
    "queuedCount": "1",
    "expiredCount": "0",
    "nextCheckAt": null
  }
}
```

<a id="api-itg-03" name="api-itg-03"></a>

### 2.3 API-ITG-03 이관 예외 목록 조회

- GET `/admin/integration/migration-exceptions` · F-ITG-12 회원 이관 예외 확인과 정정 근거 등록 · D-ITG-23·28·29·37·39·41
- S1 확인 후 가장 최근에 연 예외부터 표시합니다. 같은 위치·원인의 미해결 건은 하나입니다. 마감·활성 대기, 사전 제외, 정상 승계 대기, 계정 일시 보류, 자동 재시도 및 탈퇴 취소 대기는 정정 대상에서 제외합니다. 원본 정정·소유자 충돌·재심사 근거가 필요한 보류만 조치 대상으로 표시합니다. 대조값만 다른 단계에서는 원본 정정을 요구하지 않습니다. 파일 관련 오류는 목록과 상세의 원천 시스템 코드·완료 목록 파일 번호·행·항목으로 구분합니다. 같은 종류의 파일이 여러 개라도 개별 번호를 사용합니다. 같은 파일·행·항목·원인의 반복은 예외 한 건입니다.

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
| --- | --- | --- | --- | --- | --- |
| header | Authorization | string | Y | 일반 세션 | Bearer 토큰, 지자체 MASTER |
| header | X-Tenant-ID | string | Y | 대상 지자체 | 001~999, 관리자 소속과 일치 |
| query | bundleId | string | 조건 | 기관 자료 묶음 번호 | 완료 목록의 참조 1~40자, migrationId와 택일 |
| query | migrationId | string | 조건 | 이관 번호 | UUIDv7, bundleId와 택일 |
| query | legacyOrgId | string | N | 기관 식별값 | 묶음 한정, R-ITG-05 |
| query | sourceVersion | string | N | 이관 자료 버전 | 묶음 한정, 원본 1~40자 |
| query | resolved | boolean | N | 해결 여부 | 기본 false, true는 해결·종료한 예외 |
| query | cursor | string | N | 다음 위치 | 직전 page.nextCursor, 처음은 생략 |
| query | size | integer | N | 한 페이지 상한 | 1~100, 기본 20 |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
| --- | --- | --- | --- | --- |
| 200 | data | array | N | 해당 판의 예외 목록, 없으면 빈 배열 |
| 200 | data[].exceptionId | string | N | 예외 번호 |
| 200 | data[].stage | string | N | 실패 단계. 기능 번호 F-ITG-01–F-ITG-15로 표시 |
| 200 | data[].fileKind | string | Y | MEMBER·ACCOUNT·PASS·RENTAL·WALLET·DROPPED(빠진 회원 사유 목록), 해당 없으면 null |
| 200 | data[].sourceSystemId | string | Y | 확인된 회원 이관 파일의 원천 시스템 코드. 영문 대문자·숫자·밑줄 1~40자. 파일 미확인 또는 자산이면 null |
| 200 | data[].fileId | string | Y | 자료 준비 작업이 완료 목록에 부여한 비식별 파일 번호(UUIDv7). 원천 코드와 함께 제공. 파일 미확인 또는 자산이면 null |
| 200 | data[].rowNo | integer | Y | 파일별 첫 논리 레코드가 1번. 헤더가 있으면 포함하며 인용된 줄바꿈은 같은 행. 파일 미상·파일 전체 오류는 null |
| 200 | data[].fieldName | string | Y | 해당 항목명. 손상된 헤더는 1부터 센 열 번호 문자열. 실제 값 제외 |
| 200 | data[].errorClass | string | N | 6장 작업 분류 |
| 200 | data[].reason | string | N | 개인 식별값과 금액을 제외한 사유 |
| 200 | data[].actionStatus | string | N | NEEDED 근거 필요, RECEIVED 접수, CHECKING 조치 확인 중, RESOLVED 해결, CLOSED 종료 |
| 200 | data[].nextCheckAt | string | Y | 다음 확인 예정 시각, 자동 처리 대기 중에만 제공 |
| 200 | data[].openedAt | string | N | 예외 최초 확인 시각 |
| 200 | page.nextCursor | string | Y | 다음 페이지 커서, 마지막이면 null |
| 200 | page.size | integer | N | 적용한 페이지 상한 |

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
| --- | --- | --- | --- |
| 400 | ITG_INVALID_INPUT | 번호·검색 조건의 형식 오류, 필수값 누락 또는 허용하지 않은 필드 입력 | F-ITG-12 입력 |
| 400 | ITG_INVALID_CURSOR | 커서 손상·만료 또는 대상·검색 조건 불일치 | F-ITG-12 입력 |
| 403 | ITG_FORBIDDEN | 지자체 MASTER 이외의 접근 또는 소속·요청 지역 불일치 | F-ITG-12 E1 |
| 404 | ITG_NOT_FOUND | 소속 범위에 대상 없음 또는 허용 기간 경과 | F-ITG-12 E1 |
| 409 | ITG_AMBIGUOUS_BUNDLE | 검색 범위에 여러 판 또는 기관이 있음 | F-ITG-12 입력 |
| 409 | ITG_STATE_BLOCKED | S1의 허용 상태 밖 | F-ITG-12 E1 · S1 E2 |
| 503 | ITG_STATE_UNAVAILABLE | Tenant 무응답·판정 누락·모순 | F-ITG-12 E1 · S1 E1 |
| 503 | ITG_UNAVAILABLE | 저장 기록을 읽지 못함 | F-ITG-12 A1 |

**요청 예시**

```http
GET /admin/integration/migration-exceptions?migrationId=0193d4e7-1da0-7fa4-a501-f4c7b1632004 HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
```

**응답 예시**

```json
{
  "data": [
    {
      "exceptionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632005",
      "stage": "F-ITG-09",
      "fileKind": "ACCOUNT",
      "sourceSystemId": "SYS_0001",
      "fileId": "0193d4e7-1da0-7fa4-a501-f4c7b1632091",
      "rowNo": 9,
      "fieldName": "phone",
      "errorClass": "ITG_PHONE_INVALID",
      "reason": "기존 기관의 전화번호 정정이 필요합니다.",
      "actionStatus": "NEEDED",
      "nextCheckAt": null,
      "openedAt": "2026-12-18T10:30:00+09:00"
    }
  ],
  "page": {
    "nextCursor": null,
    "size": 20
  }
}
```

<a id="api-itg-04" name="api-itg-04"></a>

### 2.4 API-ITG-04 예외 상세 조회

- GET `/admin/integration/exceptions/{exceptionId}` · F-ITG-02 자산 등록 예외 확인과 정정 근거 등록 / F-ITG-12 회원 이관 예외 확인과 정정 근거 등록 · D-ITG-14·19·23·29·40·41
- EV-ITG-01에서 받은 예외 번호만 있어도 엽니다. 지역 원본에서 대상 종류와 소속을 찾아 회원 예외면 S1, 자산 예외면 A1을 적용합니다. 알림 당시 상태와 관계없이 현재 해결 여부와 남은 조치를 다시 확인합니다. 해소·종료 건은 보존 범위 안에서만 읽습니다. 이관 파일을 확인한 경우에는 API-ITG-03과 같은 원천 코드·파일 번호를 표시합니다. 원본 파일명·경로·회원 정보·금액은 제공하지 않습니다. 해당 번호는 알림에 싣지 않습니다.
- `actionStatus=NEEDED`이고 `requiredEvidence`가 있으며 표시 상태가 READY·ACTIVE·PAUSED일 때만 근거 입력을 엽니다. 상태 미확인·미확정·자동 확인 중에는 조회만 허용합니다. 근거 접수 이력만으로 해결 여부를 판단하지 않습니다. 실제 조치 직전 API-ITG-06이 S1으로 다시 판정합니다.

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
| --- | --- | --- | --- | --- | --- |
| header | Authorization | string | Y | 일반 세션 | Bearer 토큰, 지자체 MASTER |
| header | X-Tenant-ID | string | Y | 대상 지자체 | 001~999, 관리자 소속과 일치 |
| path | exceptionId | string | Y | 예외 번호 | UUIDv7, 소속 지역의 예외 |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
| --- | --- | --- | --- | --- |
| 200 | data.exceptionId | string | N | 예외 번호 |
| 200 | data.stage | string | N | 실패 단계. 기능 번호 F-ITG-01–F-ITG-15로 표시 |
| 200 | data.fileKind | string | Y | 회원 MEMBER·ACCOUNT·PASS·RENTAL·WALLET·DROPPED(빠진 회원 사유 목록) 또는 자산 STATION·BIKE·BEACON·MAPPING·PUBLIC, 해당 없으면 null |
| 200 | data.sourceSystemId | string | Y | 확인된 회원 이관 파일의 원천 시스템 코드. 영문 대문자·숫자·밑줄 1~40자. 파일 미확인 또는 자산이면 null |
| 200 | data.fileId | string | Y | 자료 준비 작업이 완료 목록에 부여한 비식별 파일 번호(UUIDv7). 원천 코드와 함께 제공. 파일 미확인 또는 자산이면 null |
| 200 | data.rowNo | integer | Y | 파일별 첫 논리 레코드가 1번. 헤더가 있으면 포함하며 인용된 줄바꿈은 같은 행. 파일 미상·파일 전체 오류는 null |
| 200 | data.fieldName | string | Y | 해당 항목명. 손상된 헤더는 1부터 센 열 번호 문자열. 실제 값 제외 |
| 200 | data.errorClass | string | N | 6장 작업 분류 |
| 200 | data.reason | string | N | 개인 식별값과 금액을 제외한 사유 |
| 200 | data.actionStatus | string | N | NEEDED 근거 필요, RECEIVED 접수, CHECKING 조치 확인 중, RESOLVED 해결, CLOSED 종료 |
| 200 | data.nextCheckAt | string | Y | 다음 확인 예정 시각, 자동 처리 대기 중에만 제공 |
| 200 | data.openedAt | string | N | 예외 최초 확인 시각 |
| 200 | data.scope | string | N | ASSET 자산 또는 MIGRATION 이관 |
| 200 | data.tenantId | string | N | 원래 지자체 번호 |
| 200 | data.tenantStatus | string | Y | API-ITG-01과 같은 값, 자산의 A1 조회 실패만 null |
| 200 | data.bundleId | string | Y | 접수 이전이면 자료 묶음 번호 |
| 200 | data.submissionId | string | Y | 접수한 자산의 제출 번호 |
| 200 | data.migrationId | string | Y | 이미 부여한 회원 이관 번호 |
| 200 | data.sourceVersion | string | Y | 문제가 발생한 자료 판, 확인 전 null |
| 200 | data.resolvedAt | string | Y | 근거 확인과 조치가 끝난 시각 |
| 200 | data.requiredEvidence | string | Y | SOURCE_VERSION 정정판, SERVICE_RECORD 조치 기록, BALANCE_CHANGE 차감 여건 변경 증빙. 필요 없으면 null |

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
| --- | --- | --- | --- |
| 400 | ITG_INVALID_INPUT | 번호·검색 조건의 형식 오류, 필수값 누락 또는 허용하지 않은 필드 입력 | F-ITG-02 입력 / F-ITG-12 입력 |
| 403 | ITG_FORBIDDEN | 지자체 MASTER 이외의 접근 또는 소속·요청 지역 불일치 | F-ITG-02 E1 / F-ITG-12 E1 |
| 404 | ITG_NOT_FOUND | 소속 범위에 대상 없음 또는 허용 기간 경과 | F-ITG-02 E1 / F-ITG-12 E1 |
| 409 | ITG_STATE_BLOCKED | 회원 이관에 한해 S1의 허용 상태 밖 | F-ITG-12 E1 · S1 E2 |
| 503 | ITG_STATE_UNAVAILABLE | 회원 이관에 한해 Tenant 무응답·판정 누락·모순 | F-ITG-12 E1 · S1 E1 |
| 503 | ITG_UNAVAILABLE | 저장 기록을 읽지 못함 | F-ITG-02 A1 / F-ITG-12 A1 |

**요청 예시**

```http
GET /admin/integration/exceptions/0193d4e7-1da0-7fa4-a501-f4c7b1632003 HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
```

**응답 예시**

```json
{
  "data": {
    "exceptionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632003",
    "stage": "F-ITG-04",
    "fileKind": "BIKE",
    "sourceSystemId": null,
    "fileId": null,
    "rowNo": 2,
    "fieldName": "devicePublicKey",
    "errorClass": "ITG_DEVICE_KEY_CONFLICT",
    "reason": "다른 자전거에 연결된 공개키입니다.",
    "actionStatus": "NEEDED",
    "nextCheckAt": null,
    "openedAt": "2026-12-18T10:30:00+09:00",
    "scope": "ASSET",
    "tenantId": "001",
    "tenantStatus": "READY",
    "bundleId": null,
    "submissionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632001",
    "migrationId": null,
    "sourceVersion": "v1",
    "resolvedAt": null,
    "requiredEvidence": "SERVICE_RECORD"
  }
}
```

<a id="api-itg-05" name="api-itg-05"></a>

### 2.5 API-ITG-05 예외별 조치 이력 조회

- GET `/admin/integration/exceptions/{exceptionId}/actions` · F-ITG-02 자산 등록 예외 확인과 정정 근거 등록 / F-ITG-12 회원 이관 예외 확인과 정정 근거 등록 · D-ITG-14·19·23·35·41
- API-ITG-04와 같은 범위 확인을 매번 거칩니다. 해당 예외에 연결된 근거와 후속 작업만 처리 시각 오름차순으로 조회합니다. 담당자 계정·원문·저장 위치·기술 오류는 반환하지 않습니다.

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
| --- | --- | --- | --- | --- | --- |
| header | Authorization | string | Y | 일반 세션 | Bearer 토큰, 지자체 MASTER |
| header | X-Tenant-ID | string | Y | 대상 지자체 | 001~999, 관리자 소속과 일치 |
| path | exceptionId | string | Y | 예외 번호 | UUIDv7, 소속 지역의 예외 |
| query | cursor | string | N | 다음 위치 | 직전 page.nextCursor, 처음은 생략 |
| query | size | integer | N | 한 페이지 상한 | 1~100, 기본 20 |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
| --- | --- | --- | --- | --- |
| 200 | data | array | N | 해당 예외의 조치 목록. 이력이 없으면 빈 배열 |
| 200 | data[].historyId | string | N | 처리 이력 번호 |
| 200 | data[].actorType | string | N | MASTER 관리자, SYSTEM 자동 처리 |
| 200 | data[].occurredAt | string | N | 조치 시각 |
| 200 | data[].reasonCode | string | Y | API-ITG-06의 처리 사유, 자동 실행이면 null |
| 200 | data[].evidenceType | string | Y | API-ITG-06의 근거 구분, 근거 없으면 null |
| 200 | data[].evidenceRef | string | Y | 승인된 비식별 판 번호 또는 조치 기록 번호만, 그 외 null |
| 200 | data[].result | string | N | RECEIVED 접수, CHECKING 확인 중, HELD 보류, RESOLVED 해결, ENDED 종료 |
| 200 | page.nextCursor | string | Y | 다음 페이지 커서, 마지막이면 null |
| 200 | page.size | integer | N | 적용한 페이지 상한 |

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
| --- | --- | --- | --- |
| 400 | ITG_INVALID_INPUT | 번호·검색 조건의 형식 오류, 필수값 누락 또는 허용하지 않은 필드 입력 | F-ITG-02 입력 / F-ITG-12 입력 |
| 400 | ITG_INVALID_CURSOR | 커서 손상·만료 또는 대상·검색 조건 불일치 | F-ITG-02 입력 / F-ITG-12 입력 |
| 403 | ITG_FORBIDDEN | 지자체 MASTER 이외의 접근 또는 소속·요청 지역 불일치 | F-ITG-02 E1 / F-ITG-12 E1 |
| 404 | ITG_NOT_FOUND | 소속 범위에 대상 없음 또는 허용 기간 경과 | F-ITG-02 E1 / F-ITG-12 E1 |
| 409 | ITG_STATE_BLOCKED | 회원 이관에 한해 S1의 허용 상태 밖 | F-ITG-12 E1 · S1 E2 |
| 503 | ITG_STATE_UNAVAILABLE | 회원 이관에 한해 Tenant 무응답·판정 누락·모순 | F-ITG-12 E1 · S1 E1 |
| 503 | ITG_UNAVAILABLE | 저장 기록을 읽지 못함 | F-ITG-02 A1 / F-ITG-12 A1 |

**요청 예시**

```http
GET /admin/integration/exceptions/0193d4e7-1da0-7fa4-a501-f4c7b1632003/actions HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
```

**응답 예시**

```json
{
  "data": [
    {
      "historyId": "0193d4e7-1da0-7fa4-a501-f4c7b1632006",
      "actorType": "MASTER",
      "occurredAt": "2026-12-18T11:05:00+09:00",
      "reasonCode": "CONFLICT_RESOLVED",
      "evidenceType": "SERVICE_RECORD",
      "evidenceRef": "0193d4e7-1da0-7fa4-a501-f4c7b1632009",
      "result": "RECEIVED"
    }
  ],
  "page": {
    "nextCursor": null,
    "size": 20
  }
}
```

<a id="api-itg-06" name="api-itg-06"></a>

### 2.6 API-ITG-06 정정 근거 등록

- POST `/admin/integration/exceptions/{exceptionId}/actions` · F-ITG-02 자산 등록 예외 확인과 정정 근거 등록 / F-ITG-12 회원 이관 예외 확인과 정정 근거 등록 · D-ITG-02·13·14·18·19·23·27·29·35·41·47
- 예외의 소속과 최신 상태를 확인하고 S1을 실행합니다. 자산은 준비·활성·운영 중지 중 등록 가능일 때만, 회원은 같은 세 상태에 한해 허용합니다. 회원의 권리·금액·계정 변경, 파일, 자유 입력 URL, 원인 미확인 재개 지시는 받지 않습니다.
- 기관이 제공한 정정판 또는 담당 서비스가 이미 확인한 기록을 지역 내 승인된 참조와 대조합니다. 관리자 요청에서는 Tenant만 호출합니다. 근거 연결·사유·조치 기록과 확인 예약을 함께 저장하고, 별도 작업인 F-ITG-15에서 원인 해소·미등록·전송 허용 여부를 다시 확인합니다. 소유자 불일치는 자동으로 바꾸지 않습니다.
- 기존 기관이 확정본 뒤 [정정판](#itg-after-final)에 새로 넣은 회원은 새 대상으로 처리합니다. 기존 예외가 있을 때만 이 API로 `SOURCE_CORRECTED`·`SOURCE_VERSION`과 새 판 번호를 연결합니다. 관리자는 이 요청으로 회원을 이관 대상에 직접 넣거나 뺄 수 없습니다.
- 키는 API·검증한 호출자별로 비교합니다. 지역·예외 번호와 정규화한 본문을 요청 해시에 포함합니다. 같은 키에 내용이 달라지면 거절합니다. 사유와 근거 종류의 조합을 검증하고 권한을 재확인한 후 같은 예외·근거 구분·승인 참조를 다시 받으면 다른 키여도 최초 201 결과를 반환합니다. 반복 여부를 먼저 판정한 뒤 신규 근거에만 현재 조치 가능 여부를 검사합니다. 잘못된 사유·근거 조합은 기록하지 않습니다.
- 예외 단위로 조치를 직렬화하고 동일 근거의 이중 저장을 막습니다. 접수 이력은 바꾸지 않습니다. NEEDED에서 접수하면 RECEIVED, 확인 작업 시작 시 CHECKING입니다. 원인 해소가 확인되면 RESOLVED, 자격 소멸 등으로 진행을 끝내면 CLOSED, 새 근거가 필요하면 다시 NEEDED입니다. 예외의 해결과 등록·이관의 완료를 구분합니다. 처리 중·일시 장애는 결과를 고정하지 않습니다. F-ITG-12 E4는 최신 보류에 새로 확인된 차감 여건 변경 근거가 있어야 한 번만 확인을 예약합니다. F-ITG-15가 같은 정정 요청으로 재심사하고, 여전히 부족하면 새 근거를 기다립니다.
- 저장 응답이 끊기면 같은 키와 본문으로 확인합니다. 201은 최초 접수 시각과 이력을 반환하므로 [예외 상세](#api-itg-04)와 [조치 이력](#api-itg-05)을 다시 읽습니다. 상태가 바뀌어 409가 와도 새 키로 반복 제출하지 않습니다. 재보류 후 새 근거를 제출할 때만 별도 요청을 만듭니다.

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
| --- | --- | --- | --- | --- | --- |
| header | Authorization | string | Y | 일반 세션 | Bearer 토큰, 지자체 MASTER |
| header | X-Tenant-ID | string | Y | 대상 지자체 | 001~999, 관리자 소속과 일치 |
| path | exceptionId | string | Y | 예외 번호 | UUIDv7, 소속 지역의 예외 |
| header | Idempotency-Key | string | Y | 조치 요청 키 | 호출자가 생성한 UUIDv7, 재시도 시 유지, 24시간(공통 10장 안) 이후에도 동일 근거는 중복 방지 |
| header | Content-Type | string | Y | 본문 형식 | application/json |
| body | reasonCode | string | Y | 처리 사유 | SOURCE_CORRECTED·CONFLICT_RESOLVED·FUNDS_RELEASED |
| body | evidenceType | string | Y | 근거 종류 | 각 사유 순서대로 SOURCE_VERSION·SERVICE_RECORD·BALANCE_CHANGE. 마지막은 마일리지 정정만 허용 |
| body | evidenceRef | string | Y | 승인된 참조 | SOURCE_VERSION은 이전 판에 연결된 새 버전 1–40자, 나머지는 담당 서비스 확인 기록 번호 1–40자. 비식별 값만 |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
| --- | --- | --- | --- | --- |
| 201 | data.exceptionId | string | N | 대상 예외 번호 |
| 201 | data.historyId | string | N | 최초로 접수한 조치 이력 번호 |
| 201 | data.result | string | N | RECEIVED 근거 접수. 등록·승계·정정은 별도 작업에서 확인 |
| 201 | data.receivedAt | string | N | 최초 접수 시각 |

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
| --- | --- | --- | --- |
| 400 | ITG_INVALID_INPUT | 번호·검색 조건의 형식 오류, 필수값 누락 또는 허용하지 않은 필드 입력 | F-ITG-02 E3 / F-ITG-12 E3 |
| 403 | ITG_FORBIDDEN | 지자체 MASTER 이외의 접근 또는 소속·요청 지역 불일치 | F-ITG-02 E1 / F-ITG-12 E1 |
| 404 | ITG_NOT_FOUND | 소속 범위에 대상 없음 또는 허용 기간 경과 | F-ITG-02 E1 / F-ITG-12 E1 |
| 409 | ITG_STATE_BLOCKED | S1의 허용 상태 밖 또는 자산 조치 시 등록 불가 | F-ITG-02 E3 / F-ITG-12 E1 · S1 E2 |
| 503 | ITG_STATE_UNAVAILABLE | Tenant 무응답·판정 누락·모순 | F-ITG-02 E3 / F-ITG-12 E1 · S1 E1 |
| 400 | ITG_EVIDENCE_INVALID | 대상과 무관한 근거·잘못된 버전·사유와 근거 불일치 | F-ITG-02 E3 / F-ITG-12 E3 |
| 409 | ITG_ACTION_BLOCKED | 성공·처리 중·결과 미확정·자동 대기·종료 또는 최신 보류가 아닌 건 | F-ITG-02 E2 / F-ITG-12 E2·E3·E4 |
| 409 | ITG_KEY_CONFLICT | 같은 호출자가 같은 키로 대상·본문을 변경 | F-ITG-02 E3 / F-ITG-12 E3 |
| 503 | ITG_UNAVAILABLE | 조치 저장 결과 확인 실패 | F-ITG-02 E3 / F-ITG-12 E3 |

**요청 예시**

```http
POST /admin/integration/exceptions/0193d4e7-1da0-7fa4-a501-f4c7b1632003/actions HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
Idempotency-Key: 0193d4e7-1da0-7fa4-a501-f4c7b1632010
Content-Type: application/json

{"reasonCode":"CONFLICT_RESOLVED","evidenceType":"SERVICE_RECORD","evidenceRef":"0193d4e7-1da0-7fa4-a501-f4c7b1632009"}
```

**응답 예시**

```json
{
  "data": {
    "exceptionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632003",
    "historyId": "0193d4e7-1da0-7fa4-a501-f4c7b1632006",
    "result": "RECEIVED",
    "receivedAt": "2026-12-18T11:05:00+09:00"
  }
}
```

<a id="api-itg-07" name="api-itg-07"></a>

### 2.7 API-ITG-07 본인 이관 진행 조회

커서는 첫 페이지 조회 시각부터 15분 미만 동안 유효합니다. 다음 페이지를 조회해도 기한은 늘어나지 않습니다. 만료되거나 사용자·지역·페이지 크기가 달라진 커서는 400 `ITG_INVALID_CURSOR`로 거절합니다. 커서를 빼고 첫 페이지부터 다시 조회합니다.

- GET `/me/integration/migrations` · F-ITG-09 이관 대상 회원 계정 등록·연결 · D-ITG-23·27·28·34·42·47·50·51·54·56·58·59·60
- 앱은 [API-ACC-21](../account/Account_API명세서.md#api-acc-21) `GET /me/account`의 `data.isMigrationInfoAvailable`을 먼저 확인합니다. `false`이면 지역 조회를 멈추고 내 정보 중 이관 영역에만 “이관 정보를 불러오지 못했습니다. 다시 조회해 주세요.”를 표시합니다. 재시도할 때는 Account에서 안내를 다시 읽고 이관 영역만 갱신합니다. 이때 이전에 저장한 종료 안내도 숨깁니다.
- `true`일 때만 `migrationSources[].tenantId`를 중복 제거하고 `migrationNotices[]`를 별도로 확인합니다. 조회 가능한 지역(운영 중지 포함)이 1곳이면 바로, 여러 곳은 선택 지역만 조회합니다. 종료 안내만 있으면 지역 호출 없이 기관명·사유·종료 시각·문의처·안내 기한(`orgName`, `reason`, `endedAt`, `contact`, `expiresAt`)을 표시합니다. 둘 다 비었을 때만 “현재 조회할 이관 지역이 없습니다.”를 표시합니다. 최신 명단 미검증·충돌, 안내 기한 도달·조기 종료·기관 승인 철회·완료 전 이관 철회·탈퇴 확정 시 기존 안내도 즉시 숨깁니다.
- 일반 세션의 X-User-ID와 선택 지역을 자체 계정 등록 결과와 대조합니다. 전화번호·이름·생년월일·회원번호 검색은 허용하지 않습니다. 승인된 조회 기한과 본인 연결을 확인하고 이관 대상에서 제외된 회원의 자료와 기관 승인 철회·탈퇴 확정·조기 종료 자료는 표시하지 않습니다. 가입 대기 뒤 불일치 또는 종전 등록 뒤 부분 보류된 원천은 기관명과 권리 상태를 집계하기 전에 제외합니다. 유효한 연결이 하나도 남지 않으면 404 `ITG_NO_ACTIVE_LINK`를 반환합니다. 이관을 마친 뒤 철회를 원하면 앱의 [모두타 탈퇴 신청](../account/Account_API명세서.md#api-acc-26)으로 안내합니다. 조회 장애는 이관 실패로 표시하지 않습니다.
- 기관 표시명 오름차순, 기관 내 원천 연결별로 계정, 이용권, 과거 대여, 마일리지 순으로 표시합니다. 같은 기관·원천 회원·자료 종류 안에서도 상태, 공개 사유, 다음 행동, 문의처가 모두 같을 때만 묶습니다. 대조 중 `RENTAL`의 `EXCLUDED`는 ‘이관 대상에서 제외된 대여 이력’으로 표시합니다. 정정이나 재신청은 안내하지 않습니다. 해당 기관의 본인 원천 회원별 대조가 모두 끝나면 만료 미발급 PASS의 EXPIRED·originalExpiresAt 안내는 남기고 `OVERALL`의 `COMPLETED`와 함께 ‘이관 대상 자료 확인 완료’로 표시합니다. 모든 원본의 저장을 뜻하지 않습니다. 이후 미결 마일리지 정정이 생기면 WALLET과 ‘마일리지 정정 확인 중’ 안내를 함께 반환합니다. 계정 인수 증빙만으로 `COMPLETED`를 표시하지 않습니다. 자동 처리 중에는 재신청을 요구하지 않고, 원본 정정이 필요하면 기존 기관의 승인된 문의처를 안내합니다. 원본 번호, 잔액, 개별 대여 정보, 미연결 사유, 관리자 오류는 보내지 않습니다. 기한 뒤 30일(안)의 후속 처리가 시민의 조회 기한을 늘리지는 않습니다. 조회 기한이 지났거나 처리 종료된 자료는 다음 페이지에도 노출하지 않습니다. 처음부터 유효한 연결이 없으면 404입니다. 유효한 연결이 남아도 다음 페이지에 표시할 건이 없으면 빈 배열과 null 커서를 돌려줍니다. 지역 종료 409 또는 철거 410이면 해당 지역 조회를 멈추고 API-ACC-21의 안내만 다시 확인합니다. 이관 실패로 표시하지 않습니다. [미완료 회원 안내](#itg-notice-api)에 따라 승인된 본인 안내가 없으면 기존 기관 공고로 안내합니다(D-ACC-44).

- **누락 확인** · 개시 전에도 응답을 만들기 전에 [API-ACC-94](../account/Account_API명세서.md#api-acc-94)를 한 번 호출합니다. 다른 기관의 본인 내역이 이미 있어도 같습니다. 이 지역의 첫 로그인 대기 건 중 본인 연결에서 빠진 번호를 찾아 기존 본인 대기 건과 합친 뒤 `accountRequestId`로 중복을 뺍니다. 목록만으로 소유자를 바꾸지 않습니다(D-ITG-54·59).
- **첫 로그인 완료 재확인** · 같은 지역 안에서도 원래 등록 요청의 기관(`legacyOrgId`)과 이관 번호(`migrationRef`)별로 나눕니다. `serviceName`·`closureRef`·`closureConfirmedAt`·`sourceVersion`도 모두 같은 건만 최대 500명씩 묶습니다. 응답 전에 묶음마다 새 `Idempotency-Key`로 [API-ACC-62](../account/Account_API명세서.md#api-acc-62)를 한 번씩 호출합니다. 회원별 `accountRequestId`·원천 참조·등록 내용은 유지합니다. 이름·생년월일 불일치로 `HELD`와 `firstRequestId`가 함께 오면 [최초 접수 이력](#itg-signup-hold)을 대조합니다. 가입 대기 건은 회원번호를 채우지 않고 종전 등록 건은 소유자를 유지합니다. 보류된 원천만 응답과 권리 전송에서 제외합니다. 성공 응답은 현재 소유자가 `X-User-ID`와 일치하고 원천 참조와 등록 결과가 맞는 건만 반영합니다. `isFirstLoginPending = false`이면 번호 변경으로 넘겨받은 대기 행의 회원번호를 먼저 바로잡고 완료를 기록합니다(`RECHECK`). 기한 판정에는 `firstLoginCompletedAt`을 씁니다. 전송 조건을 충족하면 후속 처리를 시작하고 이번 응답의 `PASS`·`RENTAL`·`WALLET`은 `PENDING`으로 표시합니다. 개시 전에는 완료만 기록합니다.
- **확인 실패** · 두 API의 무응답·지연 시 이번 조회는 저장된 본인 상태로 답하고 다음 조회 때 다시 확인합니다. 빈 목록은 기존 내역을 지우는 근거가 아닙니다. 확인할 대기 건이 없으면 API-ACC-62를 생략합니다. 화면 조회를 위한 주기 작업은 두지 않습니다.
- **만료 미발급 안내**(D-ITG-56) · 첫 로그인이 늦어 원래 만료 시각이 지난 이용권은 Billing이 ‘만료 미발급’으로 이력만 저장합니다. Billing은 이 건으로 알림을 만들지 않고, 시민은 이 조회의 `PASS` 항목에서 `passResult = EXPIRED`와 `originalExpiresAt`으로 확인합니다. `reason`에는 “기존 이용권이 원래 만료일에 만료되어 발급되지 않았습니다.”를 담고(문구는 안) `nextAction`은 null입니다. 해당 기관의 대조가 모두 끝나 `OVERALL`만 남기는 때에도 만료 미발급인 `PASS` 항목은 함께 반환합니다. 원 이용권 번호와 금액은 넣지 않습니다. Account의 첫 로그인 응답에는 이 안내가 없습니다.

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
| --- | --- | --- | --- | --- | --- |
| header | Authorization | string | Y | 일반 세션 | Bearer 토큰, 시민 본인 |
| header | X-Tenant-ID | string | Y | 대상 지자체 | 001~999, 선택한 연결 지역과 일치 |
| query | cursor | string | N | 다음 위치 | 직전 page.nextCursor, 처음은 생략 |
| query | size | integer | N | 한 페이지 상한 | 1~100, 기본 20 |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
| --- | --- | --- | --- | --- |
| 200 | data | array | N | 현재 지역에서 본인에게 허용된 진행 안내 |
| 200 | data[].organizationName | string | N | 공고에 명시된 기존 기관 표시명 |
| 200 | data[].category | string | N | ACCOUNT·PASS·RENTAL·WALLET, 최초 대조 완료 후에는 OVERALL. 미결 마일리지 정정이 있으면 WALLET도 함께 표시 |
| 200 | data[].status | string | N | PENDING 대기(첫 로그인 완료 확인 뒤 전송 전 포함), IN_PROGRESS 처리 중, HELD 확인 필요, STORED 저장 완료, COMPLETED 대조 완료, EXCLUDED 사전 제외(이관 대상 밖), ENDED 처리 종료 |
| 200 | data[].passResult | string | Y | 이용권의 최초 발급 결과(안). `ISSUED` 발급, `WAITING` 승계 대기, `EXPIRED` 만료 미발급. `category = PASS`이고 Billing의 저장 결과를 받은 뒤에만, 그 밖에는 null |
| 200 | data[].originalExpiresAt | string | Y | 원래 만료 시각(안). `passResult = EXPIRED`이고 기존 서비스에서 사용을 시작한 이용권일 때만, 그 밖에는 null |
| 200 | data[].reason | string | Y | 시민에게 공개 가능한 보류 사유만, 그 외 null |
| 200 | data[].nextAction | string | Y | 다음 행동. 승계 대기는 STORED와 내 이용권 확인 안내, 완료 시 null |
| 200 | data[].contact | string | Y | 기존 기관 공고의 승인된 문의처, 안내가 필요 없으면 null |
| 200 | page.nextCursor | string | Y | 다음 페이지 커서, 마지막이면 null |
| 200 | page.size | integer | N | 적용한 페이지 상한 |

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
| --- | --- | --- | --- |
| 400 | ITG_INVALID_INPUT | 대상 헤더 누락·형식 오류 또는 본인 외 검색 조건 입력 | F-ITG-09 별도 조회 1·4 |
| 400 | ITG_INVALID_CURSOR | 커서 손상·만료 또는 대상·검색 조건 불일치 | F-ITG-09 별도 조회 1·4 |
| 403 | ITG_FORBIDDEN | 일반 시민 세션 이외의 접근, 대상 지역 불일치 | F-ITG-09 별도 조회 1·4 |
| 404 | ITG_NO_ACTIVE_LINK | 본인과 연결된 유효한 이관 기록 없음 | F-ITG-09 별도 조회 3 |
| 409 | ITG_REGION_CLOSED | 지역 운영 종료 확정 | F-ITG-09 별도 조회 4 |
| 503 | ITG_UNAVAILABLE | 조회 실패 또는 승인 범위 확인 불가 | F-ITG-09 별도 조회 4 |

**요청 예시**

```http
GET /me/integration/migrations HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
```

**응답 예시** · 같은 사람의 과거 대여라도 확인이 필요한 건과 이관 범위에 들지 않는 건은 따로 표시합니다. 이용권 두 장 중 한 장은 첫 로그인이 늦어 만료 미발급으로 저장된 경우입니다.

```json
{
  "data": [
    {
      "organizationName": "가람시 자전거",
      "category": "ACCOUNT",
      "status": "STORED",
      "passResult": null,
      "originalExpiresAt": null,
      "reason": null,
      "nextAction": null,
      "contact": null
    },
    {
      "organizationName": "가람시 자전거",
      "category": "PASS",
      "status": "STORED",
      "passResult": "ISSUED",
      "originalExpiresAt": null,
      "reason": null,
      "nextAction": "내 이용권에서 발급 상태를 확인해 주세요.",
      "contact": null
    },
    {
      "organizationName": "가람시 자전거",
      "category": "PASS",
      "status": "STORED",
      "passResult": "EXPIRED",
      "originalExpiresAt": "2026-12-31T23:59:59+09:00",
      "reason": "기존 이용권이 원래 만료일에 만료되어 발급되지 않았습니다.",
      "nextAction": null,
      "contact": null
    },
    {
      "organizationName": "가람시 자전거",
      "category": "RENTAL",
      "status": "HELD",
      "passResult": null,
      "originalExpiresAt": null,
      "reason": "기존 기관에서 자료를 확인하고 있습니다.",
      "nextAction": "기존 기관의 안내를 확인해 주세요.",
      "contact": "가람시 자전거 전환 안내 창구"
    },
    {
      "organizationName": "가람시 자전거",
      "category": "RENTAL",
      "status": "EXCLUDED",
      "passResult": null,
      "originalExpiresAt": null,
      "reason": null,
      "nextAction": null,
      "contact": null
    }
  ],
  "page": {
    "nextCursor": null,
    "size": 20
  }
}
```

<a id="api-itg-14"></a>
### API-ITG-14 종료 지역의 미해결 자산 결과 모순 조회

`GET /ops/integration/ended/asset-conflicts` · ROOT 일반 세션 전용. `X-Tenant-ID`로 종료된 지역 한 곳을 지정한다. 기존 관리자용 API-ITG-04 권한은 유지한다.

| 항목 | 규칙 |
|---|---|
| 쿼리 | size는 1~100(기본 20), cursor는 직전 응답의 nextCursor. 동일 호출자·지역·크기에서만 재사용한다. 첫 페이지 조회 시각부터 15분이 지나면 모든 후속 커서도 함께 만료되며 400 ITG_INVALID_CURSOR를 반환한다. |
| 200 | data 배열을 예외 번호 오름차순으로 반환한다. 마지막 쪽의 page.nextCursor는 null이다. 결과가 없으면 빈 배열이다. 캐시하지 않는다. |
| 응답 항목 | tenantId, submissionId, exceptionId, fileKind, rowNo, actionStatus, blockedByClosed만 제공한다. fileKind는 모순이 발생한 자산 파일 종류(STATION·BIKE·BEACON·MAPPING)다. rowNo는 파일별 논리 레코드 번호로 헤더가 1번, 첫 데이터가 2번이다. 인용부호 안의 줄바꿈은 같은 행에 포함한다. 기록이 없는 항목은 null이며 단계 전체의 모순에는 행 번호가 없다. 원문·근거·회원 자료는 반환하지 않는다. |
| 범위 | HELD 제출의 F-ITG-14 미해결 ITG_ASSET_RESULT_CONFLICT만 조회한다. RESOLVED와 CLOSED는 제외하며 같은 제출에 CLOSED가 있으면 blockedByClosed가 true다. |
| 오류 | 400 입력·커서 오류, 403 권한·지역 불일치, 409 ITG_STATE_BLOCKED 종료 전, 503 ITG_UNAVAILABLE 상태 확인 불가 |

응답을 놓치면 첫 쪽부터 다시 조회한다. NEEDED이고 blockedByClosed가 false인 항목은 exceptionId로 API-ITG-13에 해결을 요청할 수 있다. 해결 시점에 조건을 다시 확인한다. 조회 자체는 해결·재예약·등록·재전송을 수행하지 않는다.

<a id="api-itg-09" name="api-itg-09"></a>

### 2.8 API-ITG-09 관할 자료 목록 조회

- GET `/admin/integration/import-records` · F-ITG-02 자산 등록 예외 확인과 정정 근거 등록 / F-ITG-12 회원 이관 예외 확인과 정정 근거 등록 · D-ITG-19·23·41·43
- 첫 진입 시 지역과 업무 구분만 선택합니다. 자산은 A1, 회원은 S1을 적용합니다. 자료 수집이나 복구를 시작하지 않습니다. 회원 자료의 기한·철회 여부와 관리자 권한을 매 페이지와 상세에서 다시 검사합니다. 개인 식별값·저장 위치·인증 정보는 반환하지 않습니다.
- 최초 기록 시각 내림차순, 동률이면 recordType·recordId 오름차순입니다. 제출에 연결한 변환은 제출로 한 번만 표시합니다. 접수 전 거절은 예외별로 표시하며, 업무와 관할이 불분명하면 제외합니다. 409 ITG_AMBIGUOUS_BUNDLE을 받았을 때도 이 목록에서 고유 번호를 선택합니다.

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
| --- | --- | --- | --- | --- | --- |
| header | Authorization | string | Y | 일반 세션 | Bearer 토큰, 지자체 MASTER |
| header | X-Tenant-ID | string | Y | 대상 지자체 | 001~999, 관리자 소속과 일치 |
| query | scope | string | Y | 업무 구분 | ASSET 자산, MIGRATION 회원 이관 |
| query | cursor | string | N | 다음 위치 | 같은 지역·업무의 page.nextCursor, 처음은 생략 |
| query | size | integer | N | 페이지 상한 | 1~100, 기본 20 |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
| --- | --- | --- | --- | --- |
| 200 | data | array | N | 자기 지역의 자료 목록. 없으면 빈 배열 |
| 200 | data[].recordType | string | N | SUBMISSION 자산 제출, CONVERSION 미제출 공개 변환, MIGRATION 이관, NOTICE 접수 전 예외 |
| 200 | data[].recordId | string | N | 종류에 따라 제출·변환·이관·예외 번호 중 하나. UUIDv7 |
| 200 | data[].legacyOrgId | string | Y | 승인된 기관 식별값. 접수 전 확인 불가 시 null |
| 200 | data[].bundleId | string | N | 비식별 자료 묶음 번호 |
| 200 | data[].sourceVersion | string | Y | 원본 판. 접수 전 확인 불가 시 null |
| 200 | data[].phase | string | Y | 이관이면 PRELIMINARY 준비본 또는 FINAL 종료 확정본, 그 외 null |
| 200 | data[].isCurrent | boolean | Y | 이관이면 해당 기관·단계의 현재 승인 판 여부, 그 외 null. 기록 순서나 버전 문자열로 추정하지 않음 |
| 200 | data[].kind | string | Y | 제출은 DATASET·BEACON·MAPPING, 미제출 공개 변환은 PUBLIC, 이관·접수 전 예외는 null |
| 200 | data[].status | string | N | 순서대로 [제출·변환 상태](#api-itg-01), [이관 상태](#api-itg-02), [예외 조치 상태](#api-itg-04) |
| 200 | data[].recordedAt | string | N | 해당 제출·변환·이관·예외의 최초 기록 시각 |
| 200 | page.nextCursor | string | Y | 다음 페이지 커서, 마지막이면 null |
| 200 | page.size | integer | N | 적용한 페이지 상한 |

SUBMISSION과 CONVERSION은 [API-ITG-01](#api-itg-01)에 각각 submissionId 또는 conversionId로, MIGRATION은 [API-ITG-02](#api-itg-02)와 [API-ITG-03](#api-itg-03)에 migrationId로 recordId를 전달합니다. NOTICE는 recordId를 exceptionId로 [API-ITG-04](#api-itg-04)를 엽니다. 고른 뒤 접근 기한이 지나면 상세의 404를 따르고 목록을 갱신합니다.

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
| --- | --- | --- | --- |
| 400 | ITG_INVALID_INPUT | 업무 구분 누락·잘못된 크기 또는 허용하지 않은 조건 | F-ITG-02 입력 / F-ITG-12 입력 |
| 400 | ITG_INVALID_CURSOR | 커서 만료·변조 또는 조회 범위 변경 | F-ITG-02 입력 / F-ITG-12 입력 |
| 403 | ITG_FORBIDDEN | 소속 불일치 또는 지자체 MASTER 이외의 접근 | F-ITG-02 E1 / F-ITG-12 E1 |
| 409 | ITG_STATE_BLOCKED | 회원 자료의 S1 허용 상태 밖 | F-ITG-12 E1 · S1 E2 |
| 503 | ITG_STATE_UNAVAILABLE | 회원 자료의 상태를 확인할 수 없음 | F-ITG-12 E1 · S1 E1 |
| 503 | ITG_UNAVAILABLE | 자체 기록 조회 실패 | F-ITG-02 A1 / F-ITG-12 A1 |

**요청 예시**

```http
GET /admin/integration/import-records?scope=MIGRATION HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
```

**응답 예시**

```json
{
  "data": [
    {
      "recordType": "MIGRATION",
      "recordId": "0193d4e7-1da0-7fa4-a501-f4c7b1632004",
      "legacyOrgId": "GARAM",
      "bundleId": "MEMBER_12",
      "sourceVersion": "v1",
      "phase": "FINAL",
      "isCurrent": true,
      "kind": null,
      "status": "VERIFIED",
      "recordedAt": "2026-12-18T09:00:00+09:00"
    }
  ],
  "page": { "nextCursor": null, "size": 20 }
}
```

<a id="api-itg-13"></a>
### API-ITG-13 종료 후 결과 모순 해결

ROOT는 일반 세션으로 [Gateway RT-GWY-90](../gateway/Gateway_API명세서.md#rt-gwy-90)을 거쳐 운영 종료 지역의 자산 결과 모순을 해결한다. API-ITG-06의 종료 후 차단은 유지한다.

| 구분 | 항목 | 조건 |
|---|---|---|
| 요청 | X-Tenant-ID, id | 대상 지역과 예외 번호 |
| 본문 | serviceRecordId | 서비스 기록 번호. 영문·숫자·밑줄·하이픈 1~40자 |
| 성공 | 204 | 같은 처리자·예외·근거 반복 포함. 마지막 RESOLVED만 결과 재조회를 예약한다. |
| 오류 | 400 ITG_INVALID_INPUT | 근거 형식 오류 |
| 오류 | 403 ITG_FORBIDDEN | 권한 또는 대상 지역 불일치 |
| 오류 | 404 ITG_NOT_FOUND | 해당 결과 모순 없음 |
| 오류 | 409 ITG_ACTION_BLOCKED | 종료 전이거나 해결 불가. 같은 제출에 CLOSED가 남으면 다른 예외의 해결도 거절하고 NEEDED를 유지한다. |

## 3. 내부 API

<a id="api-itg-08" name="api-itg-08"></a>

### 3.1 API-ITG-08 최초 활성화 전환 준비 조회

- GET `/internal/integration/activation-checks/current` · F-ITG-08 기관별 자료 표준화와 임시 보관 · D-ITG-24·25·28·29·34·42·46·47·49
- 중앙 Tenant의 [API-TNT-05](../tenant/Tenant_API명세서.md#api-tnt-05) 요청 제출(F-TNT-03 활성화·재개 요청)과 [API-TNT-21](../tenant/Tenant_API명세서.md#api-tnt-21) 요청 수락(F-TNT-04 활성화·재개 요청 처리)이 모든 지역의 최초 활성화 제출 직전과 수락 직전에 한 번씩 직접 조회합니다(D-TNT-42). 미리 점검·대기 상세 결과는 참고용입니다. 수락 때 제출 결과를 재사용하지 않고 운영 재개 때는 호출하지 않습니다.
- 지역에 보관한 승인 근거·확인 시각·전체 대상 기관 목록과 현재 유효한 기관별 최신 승인 판을 같은 시점에 읽습니다. 사업자가 없다고 승인된 빈 목록만 NOT_APPLICABLE입니다. 승인 근거가 없거나 모순되면 UNKNOWN입니다. 설정이나 자료가 없는 기관도 목록에서 빼지 않습니다. 문자열 정렬이나 이전 판의 검증 성공을 사용하지 않습니다. 다른 서비스 호출·변환 재실행·회원 정보 반환은 없습니다. 계정 등록과 종료 요청의 진행은 자체 기록(`transfer_request`)으로만 읽습니다. 전환 지역은 `policy_delivery`의 최신 원본 차수와 준비 적용 번호·승인 판의 접수 근거도 대조합니다. 관리자 확정 여부는 Tenant가 [API-POL-17](../policy/Policy_API명세서.md#api-pol-17)로 따로 확인합니다. 이 응답에는 정책 차수나 회원별 정보를 추가하지 않습니다.
- 미응답(Tenant S1 기준 항목별 최대 5초, 전체 6초)·비정상 응답·대상 불명은 모두 미통과입니다. 제출 전이면 요청을 만들지 않고 수락 전이면 대기 상태를 유지합니다. 다음 점검에서 다시 읽습니다.

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
| --- | --- | --- | --- | --- | --- |
| header | X-Internal-Service | string | Y | 호출 서비스 | tenant |
| header | X-Internal-Token | string | Y | 내부 인증 | 서비스별 배포 비밀값 |
| header | X-Tenant-ID | string | Y | 대상 지자체 | 001~999, 요청받은 지역과 일치 |
| header | X-Request-ID | string | Y | 추적 번호 | 최초 요청의 추적 번호 유지 |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
| --- | --- | --- | --- | --- |
| 200 | data.status | string | N | NOT_APPLICABLE 대상 없음, READY 준비 완료, CHECKING 확인 중, HELD 보류, UNKNOWN 확인 불가 |
| 200 | data.reason | string | N | 아래 상태별 사유 코드 한 개. 기관·회원 식별값과 원본은 제외 |

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
| --- | --- | --- | --- |
| 400 | ITG_INVALID_INPUT | 번호·검색 조건의 형식 오류, 필수값 누락 또는 허용하지 않은 필드 입력 | F-ITG-08 제공 범위 |
| 401 | ITG_UNAUTHENTICATED_SERVICE | 내부 인증 누락·실패 | F-ITG-08 제공 범위 |
| 403 | ITG_CALLER_DENIED | tenant 외 호출 또는 배포 지역 불일치 | F-ITG-08 제공 범위 |
| 503 | ITG_UNAVAILABLE | 검증 기록 조회 장애 | F-ITG-08 제공 범위 |

**요청 예시**

```http
GET /internal/integration/activation-checks/current HTTP/1.1
X-Internal-Service: tenant
X-Internal-Token: <internal-token>
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632022
X-Tenant-ID: 001
```

**응답 예시**

```json
{
  "data": {
    "status": "HELD",
    "reason": "TOTAL_MISMATCH"
  }
}
```

**최초 활성화 판정** · 같은 시점에 여러 문제가 있으면 아래 표의 위쪽 상태부터 적용하고 같은 상태에서는 먼저 적은 사유를 반환합니다. 정상 조회에서 검증 보류도 HTTP 200입니다. F-ITG-08 E1·E2·E3·E4는 자료 처리 결과이며, 조회를 다시 해도 변환 작업을 만들지 않습니다.

| status | reason과 적용 조건 | Tenant 처리 |
|---|---|---|
| UNKNOWN | TARGET_UNKNOWN 대상 목록 불명 또는 최신 판을 판단할 수 없음 | 확인 불가, 미통과 |
| HELD | CLOSURE_PENDING 미마감·진행 거래, MISSING_FILE 필수 파일 누락, SOURCE_MISMATCH 건수·내용·지역 불일치 또는 정책 원본 충돌, INVALID_SCHEMA 필수 열·단위 오류, TOTAL_MISMATCH 전체 대조 실패 | 사유 확인 후 재점검 |
| CHECKING | PRELIMINARY_ONLY 준비본만 도착, ROSTER_ONLY 마감 명단의 사전 등록 결과를 모두 받고 종료 확정본을 기다림(안. 사전 등록 결과를 다 받기 전에는 REGISTERING. Tenant D-TNT-54의 제출 수준), VALIDATING 확정본 검증 중·저장 중단, REGISTERING 사전 검사·계정 등록·추가 등록·종료 요청의 결과 대기 또는 권리 자료 보관 미완료(안), 최신 정책 초안 접수 미확인 | `ROSTER_ONLY`만 제출 가능. 수락은 모두 불가 |
| NOT_APPLICABLE | NO_LEGACY_SERVICE 기존 사업자 없음이 명시됨 | 공통 5개만 확인 |
| READY | ALL_VERIFIED 모든 대상 기관이 거래 마감·종료 확정본 검사 통과, 그 판의 회원 전원에 대한 계정 등록 결과 수신(추가 등록 포함), 빠진 회원의 종료 요청 결과 수신, 이용권·마일리지·완료 대여 이력의 검증·보관, 최신 정책 초안 접수 확인을 모두 마침. 이관 대상 0명도 마감 근거 필요 | 여섯 번째 조건 충족. 서비스 개시 가능 |

기관 전체 마감과 건수·합계가 일치하면 개별 회원의 입력 오류·전화번호 오류·이름 불일치, 한 이용권의 조건 오류, 특정 지갑 보류처럼 결과를 받은 개별 보류는 READY를 막지 않습니다. 계정 등록과 종료 요청은 결과를 받는 것까지가 조건이고, 응답을 받지 못한 건이 남으면 `REGISTERING`입니다. 회원의 첫 로그인과 권리 자료의 전송은 조건이 아닙니다(D-ITG-49). 전환 지역은 제출 직전에 `READY` 또는 `CHECKING`과 `ROSTER_ONLY`의 조합을, 수락 직전에는 `READY`만 허용합니다(D-TNT-54). 개시 목표는 거래 마감 다음 날 04:00(안)입니다. 준비가 덜 됐으면 같은 요청을 대기로 두고 나중에 다시 확인합니다. 중앙 MASTER가 실제로 수락한 시각에 개시합니다. 승인 기관이 빠지면 `MISSING_FILE`, 같은 차수의 상충은 `SOURCE_MISMATCH`, 최신 승인 판을 판단할 수 없으면 `TARGET_UNKNOWN`입니다. 이전 접수 성공으로 정정 대기를 건너뛰지 않습니다.

<a id="itg-close-proposals" name="itg-close-proposals"></a>
<a id="itg-proof-api" name="itg-proof-api"></a>
<a id="api-itg-10" name="api-itg-10"></a>

### 3.2 API-ITG-10 철거 전 계정 인수 증빙·업무별 미확정 번호 조회

- GET `/internal/integration/migrations/handover-proofs` · F-ITG-11 철거 전 결과 확인 5단계 · D-ITG-38·45·47·48
- [Tenant F-TNT-12](../tenant/Tenant_기능명세서.md#f-tnt-12--정리-확인)가 지역 경로를 바꾸기 전에 이 API와 중앙 [API-ACC-77](../account/Account_API명세서.md#api-acc-77)을 각각 직접 호출합니다. 같은 원래 지역·실제 종료 건을 사용합니다. 두 제공자는 한 시점의 자체 기록만 읽습니다. 요청을 받은 뒤 상대를 호출하거나 인수·등록·명단 전송을 실행하지 않습니다.
- 종료 전 Account에 사전 검사를 요청한 **모든 기관·이관 범위**를 확인합니다. 현재 판뿐 아니라 이전 판, 인수 대기 건과 인수 대상이 없는 범위도 포함합니다. 먼저 인계 대상을 모두 확정해야 합니다. 최초 사전 검사를 시도하고도 응답을 받지 못한 범위는 임의로 빼지 않습니다. 범위를 확정할 수 없으면 409, 조회가 불완전하면 503으로 보류합니다. 처음부터 이관 대상이 0명이고 이전 판에도 API-ACC-61 시도 기록이 없으면 지역에 0건 근거만 남깁니다. 그 기관·이관 번호로 빈 안내 명단을 보내지 않습니다. 양쪽에서 계정 이관 범위가 없다고 확인한 경우만 `scopes: []`입니다. 지역이 재참여해도 새 지역에서 옛 기록을 반환하지 않습니다.
- **업무별 목록 확장안** · [Tenant의 직접 조회 기준](../tenant/Tenant_API명세서.md#tnt-migration-readback)에 맞춰 같은 종료 건에서 `scopes`와 별도인 `pendingLists`를 제안합니다. 인수 여부는 계정에만 적용합니다. 중앙 Account의 API-ACC-77은 업무별 목록을 반환하지 않습니다. 지역의 F-ITG-11 대조와 정리 완료 후, Gateway 전환 전에 Tenant가 한 번에 읽습니다. 운영 종료 때 첫 로그인 대기 또는 가입 대기 뒤 불일치 보류·미연결 PASS 보류로 권리 자료를 보내지 않고 미전송 종료한 건은 보낸 요청이 없으므로 `pendingLists`와 계정 인수에 넣지 않습니다(D-ITG-55).

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
| --- | --- | --- | --- | --- | --- |
| header | X-Internal-Service | string | Y | 호출 서비스 | `tenant` 전용 |
| header | X-Internal-Token | string | Y | 내부 인증 | 공통 규격 3장 |
| header | X-Request-ID | string | Y | 추적 번호 | UUIDv7 |
| header | X-Tenant-ID | string | Y | 운영을 종료한 원래 지자체 | 001~999, 배포 지역과 일치 |
| query | endAppliedNo | integer | Y | 실제 종료 적용 번호 | 1~9007199254740991. 예약 번호나 단순 최신 변경 번호로 대체 금지 |

**응답** · 한 종료 건을 전량 반환합니다. 일반 목록 커서를 사용하지 않습니다. 인수 목록과 안내 명단은 별개입니다.

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
| --- | --- | --- | --- | --- |
| 200 | data.tenantId | string | N | 원래 지자체 번호 |
| 200 | data.endAppliedNo | integer | N | 확인한 실제 종료 적용 번호 |
| 200 | data.scopes[] | array | N | 기존 기관·이관 번호 조합당 한 건 |
| 200 | data.scopes[].legacyOrgId | string | N | 기존 기관 식별값 |
| 200 | data.scopes[].migrationRef | string | N | 사전 검사에 사용한 원래 이관 번호 |
| 200 | data.scopes[].totalCount | string | N | 인계할 고유 계정 요청 수. 미인수 포함, 음수 없는 10진 문자열 |
| 200 | data.scopes[].items[] | array | N | 인계 대상 전체. 0건은 `"0"`과 빈 배열 |
| 200 | data.scopes[].items[].accountRequestId | string | N | 계정 요청 번호. 1~40자, 중복 금지 |
| 200 | data.scopes[].items[].handoverRef | string | Y | 중앙 인수 참조 번호. 미검증이면 null |
| 200 | data.scopes[].items[].receivedAt | string | Y | 중앙 인수 시각. 미검증이면 null |
| 200 | data.scopes[].items[].lookupVerifiedAt | string | Y | 지역에서 인수 회신을 검증한 시각. 미검증이면 null |
| 200 | data.scopes[].guidance | object | Y | 최신 안내 명단 요약. 아직 준비하지 못했으면 null |
| 200 | data.scopes[].guidance.listVersion | integer | N | 최신 명단 버전. 1~9007199254740991 |
| 200 | data.scopes[].guidance.totalCount | string | N | 안내 대상의 고유 계정 요청 수. 음수 없는 10진 문자열 |
| 200 | data.scopes[].guidance.isVerified | boolean | N | 지역에서 최신 명단 전체를 대조했는지 여부. 대기·충돌·근거 만료 시 false |
| 200 | data.scopes[].tenantEndedUnsentCount | string | N | 운영 종료로 닫은 미전송 종료 회원 수(안, D-ITG-55). 회원번호 없는 가입 대기와 가입 대기 뒤 불일치 보류·미연결 PASS 보류도 포함해 API-ITG-02와 같은 기준으로 원천별 한 번만 집계. 음수 없는 10진 문자열. 회원·요청 번호는 담지 않고 `pendingLists`에도 넣지 않음. Tenant D-TNT-56의 증빙 건수 |
| 200 | data.pendingLists[] | array | N | 지역 전용 제안. 기관·이관마다 다섯 업무가 한 번씩 포함된다. 이관 범위가 없다고 확인한 경우만 빈 배열 |
| 200 | data.pendingLists[].legacyOrgId | string | N | 기존 기관 식별값. 동일 종료 건의 범위와 대조 |
| 200 | data.pendingLists[].migrationRef | string | N | 원래 이관 번호. 정정판의 임의 번호로 대체 금지 |
| 200 | data.pendingLists[].operation | string | N | 아래 다섯 업무 중 하나 |
| 200 | data.pendingLists[].listVersion | integer | N | 해당 범위·업무별 1~9007199254740991 정수 버전. 안내 명단 버전과 독립 |
| 200 | data.pendingLists[].totalCount | string | N | 이 업무의 미확정 요청 고유 건수. 음수 없는 10진 문자열 |
| 200 | data.pendingLists[].requestIds[] | string[] | N | 정렬한 원 요청 번호 전량. 중복 없이 1~40자 문자열, 승계 번호는 UUIDv7. 0건은 빈 배열. 개인 정보·보류 사유·탈퇴 요청 번호 제외 |

**Tenant의 통과 조건** · [두 조회 결과 대조](../tenant/Tenant_API명세서.md#35-호출하는-상대-api)

**200 응답 전 확인** · 회원번호 없는 가입 대기·가입 대기 뒤 불일치 보류·PASS 보류의 [종료 대조](#itg-end-check)가 한 건이라도 남으면 409를 반환합니다. 인수·안내·미확정·미전송 종료 건수가 모두 0이고 빈 명단이 검증됐어도 같습니다. Tenant는 경로 전환과 철거를 보류하고 대조 완료 뒤 API-ITG-10과 API-ACC-77을 다시 읽습니다. 이미 닫힌 미전송 건수 자체는 차단 사유가 아닙니다.

1. 양쪽 지역·종료 번호와 기관·이관 범위 집합이 같아야 합니다. 범위별로 각 `totalCount`가 배열 길이·고유 번호 수와 일치하고 양쪽 번호 집합이 같아야 합니다. 양쪽 모두 계정 이관 범위가 없다고 확인한 때만 빈 범위끼리 통과합니다. 한쪽에만 사전 검사 시도 기록이 남은 경우 철거를 보류합니다.
2. 번호별 인수 참조와 인수 시각이 모두 존재하고 일치해야 합니다. 지역은 `lookupVerifiedAt >= receivedAt`, 중앙은 `isTakenOver=true`와 인수 당시 `storedResult` 6종 중 하나를 확인합니다. 중앙 전용 두 필드는 지역 응답에 없습니다. `NONE`도 증빙이 맞으면 인수는 통과하지만 계정 등록·이관 성공으로 집계하지 않습니다.
3. 인수 0건도 양쪽의 `guidance`가 존재하고 최신 버전과 안내 건수가 서로 일치하며 각 `isVerified`가 true여야 합니다. 안내 0건도 [API-ACC-78](#itg-notice-api)에서 빈 명단을 확인해야 합니다. Tenant는 안내 대상 목록을 받지 않고 인수 요청 번호 목록도 보존하지 않습니다.
4. 3초 무응답·부분 응답·불일치·중복·근거 변경 시 경로 전환과 철거를 보류하고 양쪽을 다시 읽습니다. 이전 성공을 재사용하지 않습니다. 통과 후에도 다른 인계와 경로 검증, 인프라 담당자의 최종 확인이 필요합니다.

**업무별 미확정 번호 대조(제안)**

| `operation` | 번호의 종류 | Tenant가 직접 요청하는 필드 |
| --- | --- | --- |
| `BILLING_SUCCESSION` | 이용권 승계 | API-BIL-25 · `successionRequestIds` |
| `PAYMENT_HISTORY` | 기존 결제 반영 | API-PAY-16 · `reflectRequestIds` |
| `RENTAL_HISTORY` | 과거 대여 반영 | 지역 API-RNT-45 · `reflectRequestIds` |
| `MILEAGE_MIGRATION` | 마일리지 최초 이관 | API-MIL-14 · `requestType=MIGRATION`, `requestIds` |
| `MILEAGE_ADJUSTMENT` | 마일리지 정정 | API-MIL-14 · `requestType=ADJUSTMENT`, `requestIds` |

- 원 지자체·실제 종료 적용 번호·기관·이관·업무마다 목록을 고정합니다. 1판부터 시작해 요청 번호 집합이 달라질 때만 1씩 올립니다. 같은 건수의 번호 교체도 변경입니다. 같은 집합의 순서 변경·중복 조회로는 버전이 바뀌지 않습니다. GET 호출은 버전과 증빙을 갱신하지 않습니다.
- Tenant가 모든 범위·업무의 존재와 고유 건수, 배열 길이를 검증합니다. 명시한 `"0"`과 `[]`는 조회 없이 증빙으로 남깁니다. 없는 목록은 통과시키지 않습니다. 0건이 아닌 목록은 각 업무별 1~100건(안)으로 나눠 요청합니다. 원 지자체 헤더와 본문 `tenantId`가 같아야 합니다. 종료 번호와 목록 버전은 세 조회의 요청에 싣지 않습니다.
- 원 요청 번호 집합과 응답 집합, 응답 코드, 마일리지 요청 종류를 대조합니다. 중복·누락·추가 번호·알 수 없는 코드·3초 무응답이면 경로 전환과 철거를 멈춥니다. 최종 확인 전에 근거가 바뀌면 영향을 받은 범위만 다시 검증합니다. 기존 등록·정정을 다시 시도하지 않습니다.
- 정상 응답의 `HELD`·`WITHDRAWING`·`PROCESSING`·`NOT_FOUND`·`NONE`도 조회 증빙은 될 수 있습니다. 이관 성공이나 최종 미저장으로 집계하지 않습니다. Tenant가 업무별 목록 기준과 요청 번호별 마지막 결과 코드·확인 시각을 보존합니다. 철거 뒤 지역 Rental에는 요청하지 않습니다.

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
| --- | --- | --- | --- |
| 400 | ITG_INVALID_INPUT | 필수 입력 누락 또는 형식·범위 오류 | F-ITG-11 입력 |
| 401 | ITG_UNAUTHENTICATED_SERVICE | 내부 인증 누락·실패 | F-ITG-11 입력 |
| 403 | ITG_CALLER_DENIED | tenant 외 서비스 또는 배포 지역 불일치 | F-ITG-11 입력 |
| 409 | ITG_TENANT_NOT_ENDED | 운영 종료가 아직 적용되지 않음 | F-ITG-11 E6 |
| 409 | ITG_MIGRATION_SCOPE_MISMATCH | 실제 종료 번호 불일치 또는 이관 범위 미확정 | F-ITG-11 E6 |
| 409 | ITG_MEMBER_RECONCILIATION_PENDING | 회원별 종료 대조 또는 그에 따른 명단 갱신·종료 처리 미완료 | F-ITG-11 E6 |
| 503 | ITG_UNAVAILABLE | 전량 조회 불가 또는 일시 장애 | F-ITG-11 E6 |

**요청 예시**

```http
GET /internal/integration/migrations/handover-proofs?endAppliedNo=17 HTTP/1.1
X-Internal-Service: tenant
X-Internal-Token: <token>
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632976
X-Tenant-ID: 001
```

**응답 예시** · [API-ACC-77 예시](../account/Account_API명세서.md#api-acc-77)와 같은 종료 건에 지역 전용 번호 목록 제안을 덧붙인 예시입니다. A는 인계 대상입니다. 별도로 안내할 회원 한 명의 번호는 Tenant에 주지 않습니다.

```json
{
  "data": {
    "tenantId": "001",
    "endAppliedNo": 17,
    "scopes": [{
      "legacyOrgId": "ORG1",
      "migrationRef": "M1",
      "totalCount": "1",
      "items": [{
        "accountRequestId": "A",
        "handoverRef": "H1",
        "receivedAt": "2027-03-01T09:00:00+09:00",
        "lookupVerifiedAt": "2027-03-01T09:00:01+09:00"
      }],
      "tenantEndedUnsentCount": "0",
      "guidance": {"listVersion": 2, "totalCount": "1", "isVerified": true}
    }],
    "pendingLists": [
      {"legacyOrgId": "ORG1", "migrationRef": "M1", "operation": "BILLING_SUCCESSION", "listVersion": 1, "totalCount": "1", "requestIds": ["0193d4e7-1da0-7fa4-a501-f4c7b1631120"]},
      {"legacyOrgId": "ORG1", "migrationRef": "M1", "operation": "PAYMENT_HISTORY", "listVersion": 1, "totalCount": "0", "requestIds": []},
      {"legacyOrgId": "ORG1", "migrationRef": "M1", "operation": "RENTAL_HISTORY", "listVersion": 1, "totalCount": "0", "requestIds": []},
      {"legacyOrgId": "ORG1", "migrationRef": "M1", "operation": "MILEAGE_MIGRATION", "listVersion": 2, "totalCount": "1", "requestIds": ["MIG-21"]},
      {"legacyOrgId": "ORG1", "migrationRef": "M1", "operation": "MILEAGE_ADJUSTMENT", "listVersion": 1, "totalCount": "0", "requestIds": []}
    ]
  }
}
```

### 3.3 자동 입력과 작업 경계

[기능명세서 B.4](Integration_기능명세서.md#itg-csv-columns)의 CSV 열과 R-ITG-01–R-ITG-08를 따릅니다. 완료 목록은 자료 준비 작업이 비공개 S3의 지역별 허용 위치에 마지막으로 게시합니다. 일반 사용자가 지정한 경로나 계정·시뮬레이터 전용 원문을 읽지 않습니다. 승인된 지역·기존 기관·공식 서비스 표시명·원천 시스템, 묶음 번호, 기준 시각, 판, 형식·대응표 버전, 종류별 파일 참조·크기·건수·내용 확인값, 수집·보관 기한을 대조합니다. 배포 전에 지역별 승인 목록 전체에서 기관·시스템 조합이 같은 실제 원천에만 할당되는지와 재참여 시 이전 조합이 유지되는지를 점검합니다. 지역 설정은 그 검사를 통과한 승인 판과 대조합니다.

#### 자산 완료 목록의 정정과 재통지 (F-ITG-01)

한 종류만 남은 정정본은 직전 제출이 INVALID라도 해당 번호를 가리킨다. 이전 제출 이력에 등록 성공이 있어야 하며 처리 중인 판이 있으면 거절한다. 정정본은 새 판의 완료 목록에 이전 제출 번호 `previousId`와 정정 근거 참조 `correctionRef`를 함께 넣는다. 최초 제출은 둘 다 생략한다. 이전 제출의 기관·자산 종류·원천 시스템이 같아야 한다. 같은 판의 재통지에서 파일이나 정정 근거가 바뀌면 기존 제출을 덮어쓰지 않는다.

**재통지([#92](https://github.com/MoDuTa/backend/issues/92))** · 최초 통지와 재통지 모두 [API-ITG-12](#api-itg-12)를 사용한다. 자료 준비 작업은 게시 기록으로 동일한 목록을 다시 알린다. 별도 허용 회복 통지나 S3 목록 검색, 원본 재게시가 필요하지 않다.

지역 Integration은 기동 시와 5분마다 미해결 통지 중 기한 내 Tenant 무응답·판정 누락·모순 건이 있을 때만 원본 상태를 재확인한다. 점검 작업은 제출을 생성하지 않는다. 로컬에서는 동일 경로의 유효한 목록을 게시 기록 대신 사용한다. 재통지를 받으면 현재 허용 여부와 승인 설정을 다시 확인한다.

<a id="itg-s3-input"></a>
#### 이관 원본 게시와 조회

[기능명세서 B.3](Integration_기능명세서.md#itg-migration-s3)의 경로를 사용합니다. [#92](https://github.com/MoDuTa/backend/issues/92)의 협의 항목은 7장에 둡니다.

기존 기관이 원본 CSV를 제공합니다. 자료 준비 작업은 표준 형식 변환과 검증, 자전거 CSV와 대응 단말 키 파일의 동시 생성, 경로별 분리 게시와 게시 기록 관리를 맡습니다. Integration 서비스는 단말 키 파일을 읽지 않습니다.

자전거·대여소는 인적정보가 없는 열과 개인정보·인증정보가 없는 자산 전용 `manifest.json`만 S3에 계속 보관합니다. 대여소 담당자 이름·전화번호·비고를 뺀 사본을 검증하고 대조가 끝나면 원본을 파기합니다. 비콘·매핑·공개·정책 자료는 각 업무 완료 기록을 기준으로 30일 뒤에 파기합니다. 일반 서비스와 자료 준비 작업에 목록 조회·삭제 권한을 부여하지 않습니다. 인프라는 전용 권한으로 삭제하고 대상·시각·결과를 기록합니다. Simulator 적재 담당 ROOT 한 명에게만 적재 기간에 해당 지역 키 경로의 읽기 권한을 주고, 적재 건수와 완료 목록 대조 후 파기와 권한 회수를 진행합니다. 임시 읽기 권한 부여·회수 담당은 기능명세서 5.2에서 정합니다.

1. **게시** · 자료 준비 작업은 승인된 지자체와 종류에 `s3:PutObject`만 사용합니다. 새 판은 새 경로에 올리고 `If-None-Match: *`로 덮어쓰기를 막습니다. 응답 유실 후 같은 키로 재시도해 412가 오면 기존 객체의 내용까지 일치한다고 단정하지 않습니다. 게시 기록과 수신 측의 내용 대조가 끝나기 전에는 성공으로 처리하지 않습니다. S3 밖의 게시 기록과 지역 통지에는 완료 목록 키와 내용 확인값, 지역·기관·종류·판·묶음·기한을 담고 원문과 인증 정보는 넣지 않습니다.
2. **조회** · 지역 Integration은 배포 설정의 버킷, 소속 지역, 승인한 종류와 기관·판·묶음으로 키를 구성해 전달받은 값과 대조합니다. 키의 가변 구간은 영문·숫자·붙임표·밑줄만 허용합니다. 빈 구간, 경로 이탈, 인코딩된 구분자, 쿼리 문자열은 거절합니다. 읽기 전용 주체는 담당 경로에서 `s3:GetObject`만 사용합니다. 준비 작업과 수신 측 모두 `s3:ListBucket`을 요청하지 않습니다. 403은 ‘없음 또는 권한 없음’으로 기록하고 다른 키를 찾지 않습니다.
3. **자산 재통지** · 같은 지역의 INTEGRATION 서비스로 인증된 자료 준비 작업만 API-ITG-12 `POST /internal/integration/asset-submissions`로 최초 통지와 재통지를 보냅니다. 신규 접수(201) 또는 동일 통지 재응답(200)의 제출 번호를 수신 확인으로 기록합니다. 같은 판의 내용이 바뀌면 409로 거절하며 자동 재통지하지 않습니다. 응답 유실 또는 저장소·Tenant 일시 장애(503)로 접수가 확인되지 않은 유효 목록만 게시 기록에서 찾아 같은 키·확인값·판·묶음으로 다시 보냅니다. 등록 불가가 확정된 409 ITG_STATE_BLOCKED는 자동 재통지하지 않습니다. 별도 허용 복구 통지는 두지 않습니다. 재접수 전 현재 지역 상태와 승인 설정, 기한, 거절 기록을 대조합니다. 유효한 동일 제출은 기존 결과를 반환하고, 같은 판의 내용 충돌은 거절합니다. 대체·철회·만료·운영 종료 시 중단합니다.

아래는 `001` 지역의 가상 기관 `ORG01`이 마감 명단 `v3`의 묶음 `B03`을 게시한 예입니다. 버킷 이름은 예시입니다.

| 사용처 | 전달값 예시 |
|---|---|
| F-ITG-06 지역 완료 목록 키 | `001/members/roster/ORG01/v3/B03/manifest.json` |
| [API-ACC-61 사전 검사](../account/Account_API명세서.md#api-acc-61) · `memberDataRef` | `s3://moduta-demo-migration-example01/001/account/members/ORG01/v3/B03/manifest.json` |
| [API-ACC-62 회원 등록](../account/Account_API명세서.md#api-acc-62) · `members[].memberDataRef` | `s3://moduta-demo-migration-example01/001/account/members/ORG01/v3/B03/records/8db7419f-2830-471f-8e54-9a6424dd27af.json` |

기관·판·묶음의 경로용 코드는 각각 1~20자(안)로 원래 식별값과 일대일로 연결합니다. 긴 원천 식별값을 잘라 쓰지 않습니다. 회원별 키에는 해당 판에서 새로 부여한 임의 UUID를 씁니다. 기존 회원번호·이름·전화번호·생년월일을 넣지 않습니다. 사전 검사 참조는 버킷 이름을 포함해 200자 이내인지 게시 전에 확인합니다.

지역 Integration은 API-ACC-61에 기관 전체 목록 참조를, API-ACC-62에 회원별 자료 참조를 전달합니다. 준비본은 등록하지 않습니다. 마감 명단과 종료 확정본은 각 판마다 기관 전체를 검사한 뒤 같은 판의 회원만 최대 500명씩 등록합니다. 검증한 대상이 0명이면 두 API를 호출하지 않습니다.

- **기관 전체 검사** · Account는 설정한 버킷과 `X-Tenant-ID`에 해당하는 `{지자체}/account/members/` 및 목록 형식을 확인합니다. 경로용 코드에서 기관을 추측하지 않습니다. 전용 목록의 `legacyOrgId`, `sourceVersion`, 원천 시스템 목록을 API-ACC-61 요청과 대조합니다. 묶음 번호와 경로용 코드는 요청에 추가하지 않습니다.
- **원천 회원 대조** · 전용 목록은 `(sourceSystemId, legacyMemberId, issueSeq)`마다 같은 묶음의 회원별 객체 키와 내용 확인값을 하나씩 연결합니다. 회원 객체에도 같은 원천 회원 참조를 둡니다. 발급 차수 생략 조건은 Account 명세를 따릅니다. Account는 지역 회원 파일에 의존하지 않고 전용 목록과 객체를 대조합니다. 중복·누락이나 판 불일치가 있으면 검사 완료로 처리하지 않습니다.
- **회원 등록** · API-ACC-62에서 요청한 원천 회원과 `memberDataRef`가 검사한 판의 대응과 일치해야 합니다. 다른 회원의 객체를 가리키면 해당 회원을 `HELD / DATA_REF_MISMATCH`로 보류합니다. 계정을 생성하거나 연결하지 않습니다. 원천 회원이 일치해도 검사한 내용이 바뀌면 `CHECK_MISMATCH`를 따릅니다.
- **회원 원본 파기 판단** · API-ACC-61 사전 검사 완료와 판 일치를 확인합니다. 등록 대상만 API-ACC-62 회원별 결과를 대조·저장한 뒤 파기를 요청합니다. 전화번호 중복 등으로 사전 검사에서 제외된 회원은 정정 필요가 확정되면 등록 요청 없이 구판 원문을 파기합니다. 판 불일치나 결과 미확정 시 파기를 보류합니다. 원문 삭제 후에도 기존 계정 요청 번호·원천 회원 참조·`memberDataRef` 등 등록 당시 참조를 유지합니다. 별도 완료 통지는 필요 없습니다. 동일 전송의 통신 재시도는 기존 본문과 `Idempotency-Key`를 유지합니다. 파기 직전 최신 결과를 재확인할 때는 같은 회원별 요청 번호·내용과 새 `Idempotency-Key`를 사용하며 확정·종료 건은 S3 원문 없이 답합니다. 재판정에 원문이 필요한 회원만 해당 자료를 유지합니다. 정정본이 필요한 불일치는 구판 유지 사유가 아닙니다.
- **[Account #282](https://github.com/MoDuTa/backend/issues/282) 적용 시** · `WAITING`과 `PASS_REQUIRED`는 Account가 대조 자료를 저장한 상태입니다. 접수 결과 대조 후 실제 가입이나 PASS 확인을 기다리지 않고 해당 원문을 파기합니다. 파일별 조건은 [부록 B.3](Integration_기능명세서.md#itg-migration-s3)을 따릅니다.

#### 자료 종류별 입력과 검증

| 입력 | 필수값과 검사 | 결과 |
|---|---|---|
| 공개 자료 | 소속·출처·기간·대응 근거를 고정합니다. 기존 자산은 이전 등록 결과와 검증된 대응표로만 제외합니다. | 원본·보완·변환·계산·추정·가상·누락을 구분합니다. 계산·추정은 산식과 제외 요인을 붙인 참고용입니다. 재고로 자산·거치대·권리를 만들지 않습니다. |
| 자산 CSV 공통 행 번호 | 파일별 첫 논리 레코드가 헤더 1번, 첫 데이터 2번입니다. 인용부호 안의 줄바꿈은 한 레코드에 포함합니다. | Integration이 부여한 `asset_row.line_no`를 `rows[].rowNo`로 보내고 Station·Bike는 `row_no`로 보관합니다. 제출자가 CSV에 넣는 열은 없습니다. |
| DATASET | 대여소와 자전거 CSV 각 1개. 두 파일을 함께 검증합니다. | 일반 제출은 둘 다 데이터가 있어야 합니다. 같은 지역의 이전 결과를 확정한 정정본만 한쪽을 헤더로 대체하고 그 단계를 건너뜁니다. |
| 대여소 | `sourceStationId, stationName, address, latitude, longitude, districtCode, adminDongCode, rackCount`. 선택 `operatingHours, closedDays` | 원본 번호 중복 금지. 위도 −90–90, 경도 −180–180, 거치대 1개 이상 정수 확인. `districtCode`는 정확히 5자리, `adminDongCode`는 정확히 10자리의 숫자 문자열입니다. 선행 0을 보존하고 제출 지자체의 공식 기준표로 소속·조합과 사용 가능 여부를 확인합니다. 명칭·주소·좌표로 추정하지 않습니다. |
| 자전거 | `sourceBikeId, bikeType, devicePublicKey`. 일반·일반형은 STANDARD, 전기·전기형은 ELECTRIC | 원본 번호와 단말 공개키 각각 중복 금지. Base64 44자를 풀어 32바이트 확인. 번호 발급과 실제 거치는 별도 |
| BEACON / MAPPING | 비콘 목록은 `beaconId` 한 열. 별도 설치 매핑은 `stationId, beaconId, action`. 대여소는 발급 번호, 설치·철거는 INSTALL·REMOVE로 전달 | 지자체 001~999와 공백 없는 지역 장치 번호 1~36자를 붙임표로 연결한 고정 번호(최대 40자, 예시 001-B017)를 한 파일에서 한 번만 지정합니다. 같은 지점의 다른 비콘 교체는 허용합니다. 철거 완료 번호 재사용 금지 |
| POLICY | 지역의 승인된 기관·원천 시스템 조합별 자료 또는 미제공 근거. 완료 목록의 새 원본은 새로운 지역 차수로 처리합니다. | 기관별 열·원래 단위·코드표·근거 번호를 검증합니다. 자산 CSV와 회원 자료에 섞지 않습니다. |
| MEMBER | 자료 준비 작업이 회원 이관 파일마다 비식별 파일 번호(fileId, UUIDv7)를 부여하고 완료 목록에 기록합니다. 같은 목록을 다시 알릴 때는 유지하고 정정판에는 새 번호를 붙입니다. PRELIMINARY 준비본, ROSTER 마감 명단, FINAL 종료 확정본을 분리합니다. 확정본에서 기존 기관 종료 확인 번호·실제 마감 시각·미완료 거래 수·기존 기관의 마감 집계(마감 회원 수, 기관이 제외한 수, 확정본 행 수)·회원과 권리별 건수·단위별 합계를 확인합니다. | 진행 중인 대여·미확정 결제·처리 중인 취소와 환불이 0건이어야 합니다. 실제 반납 없이 종결이 확인된 대여는 진행 중에 넣지 않습니다. 검증한 최신 확정본만 준비본을 대체합니다. 삭제된 권리를 준비본에서 복원하지 않습니다. |

자산 CSV는 **파일마다 10,000,000바이트 이하**입니다. UTF-8 BOM은 건너뛰고 헤더의 대소문자를 구분합니다. 필수 열 누락·중복 열·승인되지 않은 개인정보나 개인키는 거절하고 그 밖의 부가 열은 버립니다. 대여소·자전거 원본 구분값은 양끝 공백을 제거하고 앞자리 0과 내부 공백을 유지합니다. CSV를 해석한 뒤 UTF-8 1~2,048바이트만 허용합니다. 빈 구분값·초과값 및 헤더나 필드에 들어 있는 널 문자(U+0000)는 F-ITG-03 E1로 파일·행·열을 알리고 제출 전체를 거절합니다. 저장 장애로 재시도하지 않습니다. 최초 전송·재개·결과 대조에는 같은 값을 쓰고 자르지 않습니다. 비콘은 별도 고정 번호 규칙을 따릅니다. 원본은 검증 후 메모리에서 해제합니다.

- 자산은 지역·기관·제출 종류·묶음·버전을 기준으로 파일별 크기·확인값과 변환 번호를 대조합니다. 같은 자료의 통지에는 최초 번호를 유지하고 변경 입력은 이전 제출과 사유를 잇는 정정판으로만 받습니다. 제출이 검증 중일 때 검증한 전체 행과 반영 대기 전환을 한 번에 저장합니다. 일부만 등록하지 않습니다.
- 회원 자료는 아래 [회원 이관 기준](#itg-migration-mode)을 적용합니다. 준비본으로 계정을 만들거나 이용권·마일리지를 지급하지 않습니다.
- 회원은 원천 회원별로 분리·대조한 후 지역 일괄 파일 사본을 지웁니다. 회원별 대조가 끝나면 해당 임시 본문을 즉시 파기합니다. 기관 승인 철회·탈퇴 확정·참여 종료 시 수집·상세 조회·전송을 중단하고 임시 자료를 정리합니다. 운영 종료 시 회원번호 없는 대기·보류의 권리 미전송 자료는 D-ITG-55의 종료 대조와 재확인 전까지 파기하지 않습니다. 보관 기한에는 아래 파기 전 확인(D-ITG-51)과 후속 처리(D-ITG-58)를 적용합니다. 파기한 원문은 복구하지 않습니다.
- 지역 스키마의 [ERD](Integration_ERD.md)에서 `source_config`와 `tenant_state`를 확인합니다. 자산은 `conversion`·`asset_submission`·단계·행·묶음·재개 기록, 회원은 `migration`·회원·항목·`transfer_request`·지갑별 버전으로 대조합니다. 관리자 조치는 `exception_case`와 `recovery_history`에 기록합니다. 두 Pod의 즉시 실행과 정기 점검은 같은 `recovery_task` 대상·단계를 조건부로 선점하고 같은 선점 차수만 결과를 반영합니다. 외부 통신 중 잠금을 유지하지 않습니다.

<a id="itg-migration-mode" name="itg-migration-mode"></a>

#### 회원 이관 기준과 회원 자료 형식

기존 기관이 서비스 종료 전에 회원에게 이전 사실과 거부 방법을 알립니다. 회원의 수락 절차는 따로 없습니다. 거부한 회원은 기존 기관이 거부 마감일(종료 7일 전(안))의 마감 명단에서, 그 뒤 거부·철회하거나 기존 서비스를 탈퇴한 회원은 종료 확정본의 회원 명단과 이용권·과거 대여·마일리지 자료에서 함께 뺍니다. 회원 행에 수락 여부나 그 시각 항목은 없고 이메일은 받지 않습니다. 계정 전용 자료에는 전화번호만 필수입니다. 이름과 생년월일은 열이나 값이 없어도 됩니다. 세 항목은 Account만 읽습니다(D-ITG-52).

| 순서 | 시점 | Integration이 하는 일 |
| --- | --- | --- |
| 1 | 거부 마감일(종료 7일 전(안)) 전후 | 마감 전에는 가상 자료로 형식만 확인합니다. 이전 근거와 통지 요건을 확인한 뒤 마감 직후 거부자를 뺀 실제 준비본과 마감 명단(`ROSTER`)을 받습니다. 준비본은 형식 검증에만 쓰고 명단의 마감 집계를 대조합니다. |
| 2 | 지자체 준비 상태 · 운영 이관은 [지역별 통지 검증](#itg-region-topics) 완료 후 | 마감 명단 전원을 API-ACC-61로 사전 검사하고 통과한 회원만 API-ACC-62로 최대 500명씩 미리 등록합니다. 종료일과 지자체 활성을 기다리지 않습니다. |
| 3 | 거래 마감(종료일 22:00(안)) 뒤 | 종료 확정본(`FINAL`)을 검증합니다. 마감 뒤 새로 가입한 회원을 추가 등록하고, 등록한 뒤 빠진 회원을 API-ACC-93으로 닫고, 이용권·마일리지·완료 대여 이력의 최종본을 검증해 보관합니다. |
| 4 | 3이 끝난 뒤 | [API-ITG-08](#api-itg-08)이 `READY`를 답하고 Tenant가 서비스를 개시합니다(목표: 거래 마감 다음 날 04:00(안)). 끝나지 않으면 개시를 미룹니다. |
| 5 | 서비스 개시 뒤 | 정상 계정에 연결된 회원의 권리 자료는 바로, 첫 로그인 전 계정의 회원 것은 첫 로그인 완료를 확인한 뒤 보냅니다. |
| 6 | 회원별 1년 또는 3년 | 1년 만료 건은 API-ACC-93에 기존 계정 요청 번호와 원천 참조, RETENTION_EXPIRED를 보내고 최초 종료 유형·시각을 확인한다. 3년 만료는 Account 자체 종료 후 API-ACC-62로 확인한다. 기한 전 연결·미도래·보류·무응답이면 파기하지 않는다. |

| 자료와 단계 | 항목 | 형식과 저장 위치 | 판정 기준 |
| --- | --- | --- | --- |
| 마감 명단·종료 확정본 회원 행 · F-ITG-07·08 | 원천 회원 참조 | `sourceSystemId`·`legacyMemberId`·`issueSeq` · `member_origin` | 각 판에 있는 행은 모두 이관 대상입니다. 기존 기관이 뺀 회원은 행으로 오지 않습니다. |
| 기존 기관의 마감 집계 · F-ITG-07·08 | 마감 회원 수, 기관이 제외한 수(이전 거부·철회·기존 서비스 탈퇴) | 0 이상 정수 · `migration.closing_members`, `migration.org_excluded_members` | 마감 명단과 종료 확정본 각각 **마감 회원 수 − 기관이 제외한 수 = 그 판의 실제 행 수**가 성립해야 합니다. F-ITG-08이 검산하고, 맞지 않으면 `ITG_BUNDLE_MISMATCH`로 해당 묶음을 격리한 뒤 새 판을 기다립니다. 제외한 회원의 신원은 받지 않습니다. API-ITG-02의 `memberSelection`으로 조회합니다. |
| 종료 확정본의 빠진 회원 사유 목록(안) · F-ITG-08·09 | 원천 회원 참조, 사유 | `sourceSystemId`·`legacyMemberId`·`issueSeq`, `closeReason`(`REFUSED` 이전 거부·`REVOKED` 철회·`LEGACY_LEFT` 기존 서비스 탈퇴) · `migration_file`(`DROPPED`), `transfer_request.close_reason` | 최초 확정본은 마감 명단에서, 정정본은 직전 확정본에서 빠진 원천 회원과 이 목록이 일치해야 합니다. 개시 뒤 철회도 파일에는 `REVOKED`로 적습니다. 다르거나 사유가 없으면 `ITG_BUNDLE_MISMATCH`로 그 판을 보류합니다. 이름·전화번호·생년월일은 담지 않습니다. |

- **입력 검사** · 필수 열이 빠진 파일은 `ITG_SCHEMA_INVALID`로 보류합니다. 열은 있으나 개별 값의 형식이 잘못된 경우 해당 회원과 그 회원의 자료만 보류합니다. 입력 오류는 파일 번호와 행으로 기록하고 유효한 이관 회원으로 등록하지 않습니다.
- **전송 범위 검사** · 원천 회원 참조를 기준으로 한 마감 명단 또는 확정본 명단과 계정 전용 자료의 대상 범위가 같아야 합니다. 기관·원천 시스템·판 또는 대상 범위가 다르면 `ITG_BUNDLE_MISMATCH`로 해당 묶음을 격리합니다. 권리 자료도 원천 회원에 연결해 함께 확인하고, 확정본 명단에 없는 회원의 권리 자료는 전송하지 않습니다.

**입력 예시** · 마감 명단 또는 회원 확정본의 일부입니다. HTTP 요청 본문으로 보내지 않습니다.

```json
[
  {"sourceSystemId":"SYS_A","legacyMemberId":"000124","issueSeq":"01"},
  {"sourceSystemId":"SYS_A","legacyMemberId":"000125","issueSeq":"01"}
]
```

이 예시의 두 회원은 모두 검사·등록 대상입니다. 이전을 거부한 회원은 이 목록에 없습니다.

<a id="itg-after-final" name="itg-after-final"></a>

#### 확정본 이후 정정과 이전 거부·철회

| 시점 | 처리 |
| --- | --- |
| 확정본 이후 정정판 | 기존 기관이 이전 판에 연결한 새 정정판을 제공합니다. F-ITG-12에서 정정 근거를 확인하고 F-ITG-07·08로 재검증합니다. 기존 예외가 없으면 정정판 게시로 시작합니다. 정정판에 새로 들어온 회원은 새 대상으로 처리합니다. 기관 내 모든 원천 시스템의 대상자를 다시 검사하고, 기존 성공 건을 중복 등록하지 않습니다. |
| 마감 명단 뒤, 거래 마감 전의 이전 거부·철회·기존 서비스 탈퇴 | 따로 통지받지 않습니다. 종료 확정본에서 빠진 것으로 확인하고 [API-ACC-93](../account/Account_API명세서.md#api-acc-93)으로 닫습니다. 그 회원의 권리 자료는 종료 확정본에 없으므로 보관하지 않습니다. |
| 종료 확정본 뒤 철회 | 직전 판을 참조하는 정정본의 `DROPPED` 목록에서 `REVOKED`를 확인하면 해당 회원의 신규 전송·재시도·정정 예약을 취소합니다. 미전송 본문을 파기하고 `ENDED / WITHDRAWN`으로 닫습니다. 이미 보낸 건은 결과만 대조하고 반영된 이용권·마일리지·대여 이력은 유지합니다. 개시 뒤 첫 로그인 전 철회는 API-ACC-93에 `POST_OPEN_REVOKED`로 요청합니다. |
| 반영된 자료까지 모두 삭제 요청 | 시민이 [API-ACC-26](../account/Account_API명세서.md#api-acc-26)으로 모두타 탈퇴를 신청합니다. Integration은 별도 철회 API를 만들지 않고 기존 탈퇴 취소·확정 통지를 [5장](#5-받는-이벤트)에 따라 처리합니다. |

정정판의 권리 자료도 서비스 개시·보관 기한·거래 마감 조건을 충족해야 합니다. 기존 보관 기한을 연장하거나 파기한 원문을 복원하지 않습니다.

<a id="33-integration이-호출하는-서비스" name="33-integration이-호출하는-서비스"></a>

### 3.4 Integration이 호출하는 서비스

**기존 결제 저장과 결과 대조** · API-PAY-15에 `legacyOrgId`를 필수로 전달합니다. SAVED는 지자체까지 대조합니다. LINKED는 최초 반영 요청 번호를 보존하고 최초 지자체가 달라도 나머지 저장값이 일치하면 확정합니다. 다른 지자체의 최초 요청은 새 지역에서 조회하면 NONE이므로 다시 판정하지 않습니다. 같은 지역의 연결 건을 조회할 때는 최초 번호를 씁니다.

운영 종료 또는 한국 시간 기준 결제·환불 중 늦은 시각부터 5년 경과 시에는 API-PAY-16으로만 확인합니다. 5년 경과 후 **24시간이 더 지난 시점**부터 확인한 NONE만 마감합니다. 철거 전 Tenant의 NONE은 조회 시점의 증빙으로만 보존합니다.


경로·필드·코드 값은 제공자 문서가 원본이고 여기에는 Integration이 보내는 값과 받은 결과의 처리만 적습니다. 공통 모듈이 원래 지자체 번호로 주소를 정합니다. `X-Internal-Service: integration`(서비스 이름만), `X-Internal-Token`, `X-Tenant-ID`(원래 지자체 번호), `X-Request-ID`를 보내고(공통 규격 3장 3번) 제공자가 요구하는 변경에는 `Idempotency-Key`를 붙입니다. 200에서도 업무 거절이나 보류가 있을 수 있으므로 응답 본문의 결과와 API별 오류 코드를 함께 확인합니다. 기본 제한은 3초입니다. 한 단계 호출만 허용합니다. 호출을 받은 서비스는 같은 요청 안에서 다른 서비스를 부르지 않습니다.

**상태 확인** · [API-TNT-29](../tenant/Tenant_API명세서.md#api-tnt-29) `GET /internal/tenant/tenants/{tenantId}/status`(Tenant F-TNT-14 지자체 최신 상태 확인)에 자기 지자체 번호로 독립 작업마다 한 번 묻습니다. `data.operationStatus`(`REGISTERED`·`READY`·`ACTIVE`·`PAUSED`·`ENDED`), `data.flags`의 판정값 7개, `data.appliedNo`와 `data.appliedAt`, `data.latestChangeNo`, `data.reservation`(`reservationNo`·`targetStatus`·`effectiveAt`·`flags`, 없으면 null)을 읽습니다. 필요하면 쿼리 `reservationNo`를 주고 `data.reservationResult.status`(`RESERVED`·`REPLACED`·`CANCELLED`·`APPLIED`)·`closedChangeNo`로 대상 예약의 결과를, `data.endedAt`으로 실제 종료 시각을 확인합니다. `latestChangeNo`와 `appliedNo`는 사본과 각각 비교해 더 클 때만 반영합니다. 무응답, 503 `TNT_SOURCE_UNAVAILABLE`, 404 `TNT_TENANT_NOT_FOUND`는 모두 허용 근거가 아니며 `ITG_STATE_UNAVAILABLE`로 처리합니다. 새 접수와 반영·재개는 별도 작업입니다. 전송 직전에는 자체 사본과 종료 확정 여부를 대조하고 행·묶음마다 원격 조회하지 않습니다. 운영 중지 중 자산은 허용하되 회원 수집·전송은 멈춥니다. 유효한 종료 예정 시각 이후 Tenant가 `data.flags.isAssetRegistrationAllowed = false`로 답하면 자산 쓰기만 보류합니다. 예약 시각만으로 종료를 확정하지 않습니다.

**기존 정책 초안 전달** · F-ITG-16, D-ITG-46 · [Policy API-POL-20](../policy/Policy_API명세서.md#api-pol-20) `POST /internal/policy/imports`

1. 새 승인 판이나 정정 자료가 감지되면 완료 목록 참조를 먼저 배정하고 지역의 다음 `sourceRevision`을 먼저 기록하고 API-ITG-08에서 최신 접수 전까지 준비 완료를 보류합니다. 자료별 `sourceRef`와 지역 전체 차수를 구분합니다. 이전 판과 섞어 보내지 않습니다.
2. API-TNT-29에서 `operationStatus=READY`, `flags.isPolicySaveAllowed=true`, `appliedNo=readyAppliedNo`를 확인합니다. 준비 밖이나 상태 불명일 때는 전송하지 않습니다. F-ITG-08 요청 안에서는 이 작업을 하지 않습니다.
3. 공통 내부 헤더와 호출자 `integration`, 원래 `X-Tenant-ID`, `X-Request-ID`, 고정 `Idempotency-Key`(UUIDv7)를 사용합니다. 본문은 아래 기준으로 변환하고 Policy의 필드 정의와 [요청 예시](../policy/Policy_API명세서.md#api-pol-20)를 따릅니다.

| 대상 | 지역 Integration의 변환과 검증 |
| --- | --- |
| `tenantId`, `readyAppliedNo`, `sourceRevision` | 지역 번호는 헤더와 일치합니다. 두 번호는 각각 1~9007199254740991 범위 정수입니다. |
| `sources[]` | 1건 이상입니다. 모든 `legacyOrgId`·`sourceSystemId` 조합을 한 번씩 담습니다. `sourceRef`는 원본 또는 미제공 근거입니다. 세 값은 각각 1~40자입니다. `referenceText`는 허용된 참고 원문만 남기며 미제공 시 null입니다. 미제공 대상도 근거와 `issues`를 포함합니다. 후보가 없으면 `rule={}`, `products=[]`를 사용합니다. |
| `sources[].rule` | 과금·유예는 분, 도난·분실은 시간, 환불은 일, 요금은 원으로 통일합니다. 기관 코드표에서 확인한 환불 방식만 보냅니다. 요금 상한 0원과 무제한을 구분합니다. |
| `sources[].products[]` | 상품 코드·이름·종류, 원 단위 가격, 분 단위 이용 시간, 일 단위 유효기간과 판매 상태를 보냅니다. 판매 상품이 없으면 빈 배열입니다. 개인 이용권을 상품으로 복사하지 않습니다. |
| `sources[].issues[]` | 변환 불가 항목은 생략하고 누락·충돌·미지원 이유를 `reason`으로 기록합니다. `issueKey`는 지역·차수 안에서 고유하며 `REFUND`·`THEFT`·`LOSS`는 예약어입니다. 없으면 빈 배열입니다. 개인정보·결제·동의 내역은 모든 필드에서 제외합니다. |

| 응답 | 다음 처리 |
| --- | --- |
| 200 · `data.sourceRevision` 일치, `data.importStatus=PENDING` | 해당 차수의 접수만 기록합니다. 늦은 이전 응답으로 새 차수의 대기를 해제하지 않습니다. [비교](../policy/Policy_API명세서.md#api-pol-21)와 [검토·확정](../policy/Policy_API명세서.md#api-pol-22)은 Policy에서 진행합니다. |
| 3초 무응답·503 `POL_TENANT_STATUS_UNAVAILABLE` | 기존 복구 일정에 따라 같은 차수·키·본문으로 재시도합니다. 응답 차수·상태가 다르면 접수로 인정하지 않습니다. |
| 400 `POL_INVALID_INPUT`·403 `POL_TENANT_MISMATCH` | 자료·대상 목록과 관할을 바로잡기 전까지 중단합니다. |
| 409 `POL_IMPORT_CONFLICT`·`POL_KEY_CONFLICT` | 원본 차수와 본문을 대조합니다. 새 정정본은 더 높은 차수·새 키로 전체를 보냅니다. |
| 409 `POL_TENANT_NOT_SAVABLE` | 최신 준비 상태와 적용 번호를 다시 확인합니다. 이전 준비 단계의 자료를 전송하지 않습니다. |

**자산 등록** · F-ITG-04·14·15에서 사용합니다. 한 제출의 같은 `jobId`를 유지하고 단계별 결과는 분리합니다.

| 제공자와 계약 | 보내는 자료 | 응답 유실 또는 지연 |
|---|---|---|
| [Station API-STN-11](../station/Station_API명세서.md#api-stn-11) · F-STN-05 검증된 대여소 일괄 등록, F-STN-10 검증된 비콘 목록·설치 매핑 반영 | 모든 행에 원본 행 번호를 보냅니다. STATION은 원본 구분값과 검증한 대여소 필드, BEACON은 고정 번호, MAPPING은 고정 번호와 대여소 번호·동작 | API-STN-13에서 누락 묶음을 확인합니다. 같은 대여소의 모든 설치·철거는 묶음 경계를 넘어 함께 판정합니다. |
| [Bike API-BIK-13](../bike/Bike_API명세서.md#api-bik-13) · F-BIK-07 검증된 자전거 일괄 등록 | BIKE는 원본 행 번호·원본 구분값·종류·단말 공개키 | API-BIK-15로 확인하고 성공한 자전거의 발급 번호를 유지합니다. |
| [Station API-STN-12](../station/Station_API명세서.md#api-stn-12) · [Bike API-BIK-14](../bike/Bike_API명세서.md#api-bik-14) | 재개 시 단계·재개 순번·미등록 행의 원본 구분값 목록 | 쓰기 허용 중에만 같은 순번·행으로 재전송합니다. 재개 접수 확인 뒤에는 결과만 조회합니다. |
| [Station API-STN-13](../station/Station_API명세서.md#api-stn-13) · [Bike API-BIK-15](../bike/Bike_API명세서.md#api-bik-15) | 등록 결과는 원래 작업·단계와 후속 커서만 사용합니다. 재개 순번은 생략합니다. | 같은 위치에서 다시 읽습니다. 마지막 처리 순번이 달라지면 처음부터 대조합니다. |

- [Station](../station/Station_API명세서.md)과 [Bike](../bike/Bike_API명세서.md)의 묶음 접수 경로는 각각 `POST /internal/station/import-jobs/{jobId}/batches`와 `POST /internal/bike/import-jobs/{jobId}/batches`입니다. 단계별 최대 5,000행씩 나눠 `submissionId, stage, batchNo, batchCount`와 `rows[].rowNo, rows[].sourceKey`를 고정합니다. Integration은 각 CSV의 원본 행 번호(`asset_row.line_no`, 헤더 1번, 첫 데이터 2번)를 `rowNo`로, 검증한 `sourceStationId`·`sourceBikeId` 또는 `beaconId`를 `sourceKey`로 보냅니다. `rowNo`는 Integration이 CSV 논리 레코드 순서로 부여합니다. 인용부호 안의 줄바꿈은 한 레코드에 포함합니다. 묶음 분할·재전송 때도 원본 행 번호와 구분값은 그대로 유지합니다. 묶음 수와 순서도 고정합니다. 키는 `{jobId}:{stage}:batch:{batchNo}`입니다.
- `202`와 `accepted=true`는 접수 확인입니다. 같은 작업의 `GET .../results?stage=...`에서 `lastResumeSeq`(최초 0, 미접수 null), 진행 상태, `completedCount`, `missingBatchNos`, 행별 키·순번·발급 번호(stationId 또는 bikeNo)·실패 사유를 대조합니다. BEACON·MAPPING 성공 행은 고정 번호와 처리 당시 `beaconStatus`(UNINSTALLED·INSTALLED·REMOVED)를 함께 저장합니다. 다른 행의 상태는 null입니다. 번호나 필수 상태가 누락되면 성공으로 집계하지 않습니다. `page.nextCursor`가 null일 때까지 최대 5,000행씩 읽습니다. 접수 없음이나 누락을 확인한 묶음만 등록 허용 시 재전송합니다.
- 대여소 전 행의 결과를 확정한 뒤 자전거 단계로 넘어갑니다. 실패한 대여소가 있어도 자전거는 진행하고 결과 미확정이면 기다립니다. 실패·거절 사유가 해소되고 미등록을 확인한 행만 `POST .../resumptions`에 `stage, resumeSeq, sourceKeys`로 보냅니다. 재개 한 번에 1~5,000개를 담습니다. 이미 성공한 행은 `sourceKeys`에서 제외합니다. 같은 대여소의 교체 행은 함께 지정합니다. 상한을 넘으면 지점 단위로 나누고 앞 순번의 결과를 대조한 뒤 다음 순번을 보냅니다. 한 지점만으로 초과하면 해당 지점은 분할하지 않고 정정 대상으로 보류합니다. 제출 재개 시 순번을 하나 올리고 `{jobId}:{stage}:resume:{resumeSeq}`를 유지합니다. 모든 필수 행이 성공할 때만 완료합니다.
- 이미 접수한 순번이면 현재 성공 여부보다 대상 집합을 먼저 비교합니다. 같으면 기존 접수 결과만 반환하고 다르면 거절합니다. 새 순번에 성공 행이 하나라도 섞이면 `409 STN_RESUME_UNAVAILABLE` 또는 `409 BIK_RESUME_UNAVAILABLE`로 요청 전체를 거절하고 원본 서비스의 처리 순번·행 결과는 바뀌지 않습니다. Integration은 거절된 순번을 다시 쓰지 않고 이전 결과를 유지합니다. 원본 서비스의 결과를 끝까지 다시 조회한 뒤 원인이 해소된 미등록 행만 새 순번으로 보냅니다. 대상이 없으면 재개하지 않습니다.
- API-STN-12·API-BIK-14가 기록 없는 과거 순번에 `accepted=false`로 답하면 새 재개로 세지 않고 기존 결과를 대조합니다. STN_RESULT_CURSOR_CHANGED·BIK_RESULT_CHANGED는 커서를 비우고 첫 페이지부터 다시 읽습니다.
- PENDING·RUNNING은 진행 중, HELD는 원인 확인 보류, SUCCEEDED는 성공입니다. FAILED와 Bike의 REJECTED는 실패·거절 사유를 구분합니다. BIK_ROW_KEY_REVOKED는 해당 행을 ITG_DEVICE_KEY_REVOKED로 기록하고 같은 작업에서 재시도하지 않습니다. 이전 제출의 결과를 확인하고 새 공개키로 바꾼 미등록 행만 정정본으로 다시 검증합니다. BIK_PUBLIC_KEY_CONFLICT는 근거를 기다리고 STN_ROW_HELD·BIK_ROW_HELD는 해당 행만 보류합니다. STN_WRITE_BLOCKED·BIK_WRITE_BLOCKED 또는 409 STN_REGISTRATION_BLOCKED·BIK_IMPORT_BLOCKED는 실제 종료에 따른 쓰기 차단이므로 F-ITG-14에서 기존 결과만 확인합니다.
- 종료 후 F-ITG-14는 보낸 미확정 행만 읽습니다. 해당 단계에서 명시적으로 전체 거절된 순번은 대조에서 제외하고 응답이 유실된 순번은 포함합니다. 작업·단계의 마지막 처리 순번이 이 기준의 최종 전송 순번과 일치하고 그 시도의 행 결과가 확정된 경우에만 성공·실패를 기록합니다. 이전에 성공해 재개 대상에서 빠진 행은 최초 결과를 유지합니다. 순번이 낮거나 없어도 실제 종료, `writesBlocked=true`, `inFlightWrites=0`이고 저장 이력이 없다고 `notRegistered=true`로 명시한 행만 최종 미등록입니다. 전체 미접수나 일부 묶음만 도착해 실행하지 못한 경우에도 같은 조건과 `stageNotRegistered=true`를 확인한 뒤 보낸 행에만 적용합니다. Bike의 진행 건수는 원래 지자체의 Bike 자산 저장 범위에서, Station은 그 지역의 조회 단계에서 확인합니다. 차단 전 진행 건수 null은 0으로 간주하지 않습니다. 503·NOT_RECEIVED·행 누락·과거 실패만으로 미등록 처리하지 않습니다. 미확정 행이 없으면 반영 보류 상태여도 조회를 멈춥니다.

**이관 대상과 계정 등록** · F-ITG-09, D-ITG-47

Integration은 마감 명단과 종료 확정본에서 입력 검사를 통과한 회원 전원을 보냅니다. 이미 등록한 회원은 종료 확정본에서 다시 등록하지 않습니다. 기존 기관이 제외한 이전 거부·철회·탈퇴 회원을 다시 추가하지 않습니다. 자료 오류는 해당 회원만 보류합니다. 확정본 뒤 철회는 D-ITG-60에 따라 처리 종료합니다.

- **기관 전체 사전 검사** · Integration이 대상자를 먼저 확정합니다. `API-ACC-61`의 `memberDataRef`는 이 기관의 모든 원천 시스템에서 확정한 이관 대상 전체의 계정 전용 자료를 가리킵니다. 같은 판의 검사 완료를 확인한 뒤에만 등록 대상을 최대 500명씩 나눕니다. 검증된 대상이 0명이면 마감 근거와 0건을 기록하고 사전 검사·등록을 호출하지 않습니다. 누락·보류는 성공 0건으로 처리하지 않습니다.
- **미등록 확인(D-ITG-51)** · 정정본이 없는 보류 회원도 기한에 점검합니다. 같은 원천 회원의 모든 판에서 사전 검사만 하고 등록 요청을 만들지 않았거나 모든 계정 요청이 실제 미전송이면 새 키를 만들거나 Account를 호출하지 않고 지역 기록으로 확인합니다. 등록 요청을 보냈다면 마지막 응답이 `firstRequestId`가 null인 `HELD`(`NAME_MISMATCH`·`BIRTH_DATE_MISMATCH`·`BIRTH_DATE_INVALID`·`IDENTITY_INCOMPLETE`) 또는 `REJECTED / PHONE_INVALID`(E1)로 확인되면 미등록 근거로 씁니다. 응답은 원천 회원 참조·요청 번호가 맞고 응답 시각이 있어야 합니다. 어느 경우든 등록 성공·인수·종료 이력, 진행 중인 전송, 결과 미확정 등 상충하는 근거가 없어야 합니다. 미전송 정정 요청 한 건으로 과거 등록 결과를 바꾸지 않습니다. 회원번호 누락이나 보류 코드만으로 파기하지 않습니다.
- **파기 전 재확인(D-ITG-51)** · 첫 로그인 대기·등록 결과 미확정·가입 대기 뒤 불일치 보류 건은 운영 중지 중에도 기존 하루 한 번 작업에서 이미 보낸 요청의 번호·내용을 유지하고 새 묶음 키로 API-ACC-62를 다시 호출합니다. 미등록이 확인되면 위 기준을 적용합니다. 전송 여부 불명·무응답, 종전 정책에서 등록 뒤 보류된 `HELD / PHONE_INVALID` 등 판정이 불분명한 보류, 참조 불일치, 필요한 완료 시각 누락은 파기를 유예하고 다음 날 다시 확인합니다. 최초 확인 불가부터 7일(안)을 넘기면 ROOT에 한 번 알리고 계속 확인합니다. 이 확인은 운영 중지 중 전송 금지와 기한 뒤 계정 재시도 0회 기준의 예외입니다. 신규 등록·정정은 하지 않습니다. 운영 종료 뒤 미확정 계정은 재호출 없이 인계합니다.
- **기한 내 완료(D-ITG-58)** · `firstLoginCompletedAt`이 보관 만료 시각보다 이른 회원과 처음부터 정상 계정에 연결돼 대기한 적 없는 회원은 만료 뒤 30일(안)이 되기 전까지 후속 처리합니다. 통지 수신 시각은 쓰지 않습니다. 요청 생성 시와 전송 직전에 모두 `ACTIVE`여야 합니다. `PAUSED`로 한 번도 보내지 못한 항목은 번호를 한 번 발급해 최초 전송합니다.
- **기한 뒤 재전송** · 이미 보낸 건은 기존 번호로 API-BIL-25·API-RNT-45·API-MIL-14를 먼저 조회합니다. 미저장이 확인된 항목만 같은 번호·내용으로 다시 보냅니다. `NOT_FOUND`·`NONE`만으로 미저장을 단정하지 않습니다. 30일(안)이 되면 전송을 멈추고 남은 건을 ROOT에 원인별 한 번 알립니다. `ENDED` 뒤에는 기한에 관계없이 결과 조회·인계만 합니다. 전송 결과가 미확정인 항목만 기존 번호로 계속 조회합니다. 미전송·미저장 확정 건은 조회하지 않습니다. 남은 건의 최종 판정·종료·파기 기준은 [기능명세서 5.2](Integration_기능명세서.md#52-미정)에서 협의합니다.

**신규 연결 기준(D-ITG-63)** · Account만 원문을 읽고 전화번호와 회원별로 제공된 이름·생년월일을 대조합니다. 기관 내 중복·소유자 충돌은 해당 건만 보류합니다. 정상 회원이 없거나 가입 중이면 가입 대기, 전화번호 단독이면 고객센터 확인 대상입니다. 첫 로그인 전 계정과 `CREATED`는 종전 이력에만 적용합니다.

- **최초 연결** · API-ACC-62의 정상 회원 직접 연결은 등록 응답으로 확정합니다. 가입 완료 또는 고객센터 증빙 검증 뒤 연결은 EV-ACC-12로 받습니다. 통지 유실 시 본인 진행 조회에서 API-ACC-94로 요청 번호를 찾고 기존 등록 내용·요청 번호·`memberDataRef`와 새 `Idempotency-Key`로 API-ACC-62를 재확인합니다. 본인 조회를 위한 주기 작업은 없습니다. 회원번호가 없는 가입 대기는 [일일 분할 대조](#itg-signup-hold)에서도 연결과 불일치를 확인합니다.
- **PASS 확인** · Account가 고객센터의 PASS 본인확인과 기존 권리자 확인 증빙을 직접 검증하고 회원을 연결한 뒤 해당 지자체로 EV-ACC-12를 발행합니다. Integration은 증빙이나 별도 완료 통지를 받지 않습니다. 연결을 위한 API-ACC-62 선호출 없이 해당 지역의 기존 계정 요청 번호로 빈 회원번호를 채웁니다. 통지를 놓친 경우에는 위 최초 연결 절차에 따라 본인 조회 시 결과를 복구합니다.
- **종료와 만료** · 최초 서비스 개시 시각을 기준으로 대여 이력은 1년, 마일리지·옛 결제·실제 종료일이 없는 미사용 이용권은 3년 보관한다. 종료일이 정해진 이용권은 해당 종료일까지 보관한다. 3년 대상 자료가 하나라도 있는 회원은 3년, 나머지 회원은 1년이다. 정정본은 개시 시각을 바꾸지 않는다. 종료 확정본 검증 후 개시 전에 가입 대기·PASS 보류를 포함하여 기존 계정 요청 번호별 보관 연수를 별도 내부 일괄 API로 전달한다. API-ACC-62 등록 내용은 유지한다. 판 식별자와 직전 판 참조로 순서를 확인하며 동일 판 재처리는 중복 반영하지 않는다. API-ACC-96으로 미연결 회원을 판마다 최대 100명씩 전달한다. 보관 연수가 같아도 현재 판과 직전 판 번호를 함께 보낸다. 1년 만료 건은 API-ACC-93에 기존 계정 요청 번호와 원천 참조, RETENTION_EXPIRED를 보내고 최초 종료 유형·시각을 확인한다. 3년 만료는 Account 자체 종료 후 API-ACC-62로 확인한다. 기한 전 연결·미도래·보류·무응답이면 파기하지 않는다.

**회원 계정·권리** · 운영 회원의 API-ACC-61 사전 검사와 API-ACC-62 등록은 [지역별 통지 검증](#itg-region-topics) 후 시작합니다. F-ITG-09의 계정 등록·종료 요청은 지자체 준비·활성 상태에서만 보냅니다. 검증한 마감 명단 또는 종료 확정본에 있는 회원 중 이전 거부·철회가 확인되지 않은 회원만 등록합니다. 최초 확정본은 검증된 마감 명단을 참조해야 합니다. 기존 기관 종료일과 지자체 활성을 기다리지 않습니다. 종료 요청은 종료 확정본 검증 뒤에 보내고 그 결과를 받아야 서비스를 개시합니다. F-ITG-10·11·15의 권리 전송 조건은 최신 종료 확정본 검증, 서비스 개시(지자체 활성), 보관 기한(개시 뒤 회원별 1년 또는 3년) 이내 또는 D-ITG-58의 30일(안) 후속 처리 허용 범위, 회원번호 확인, 첫 로그인 대기가 아님입니다. 계정 등록 전에는 회원번호를 요구하지 않습니다. 후속 전송은 계정 요청 번호와 원천 회원 참조가 모두 일치한 등록 결과가 있어야 합니다. 공통 이관 정보는 원 지자체, 기존 기관, 원천 시스템, 확정 번호와 시각(마감 명단은 명단 확정, 종료 확정본은 거래 종료), 그 판의 버전과 이관 번호입니다. 원천 회원 참조는 지자체·`sourceSystemId`·기존 회원번호(`legacyMemberId`)·발급 차수(`issueSeq`)입니다. 회원 발급 차수는 1~40자 문자열로 앞자리 0을 보존합니다. 원천이 번호 미재사용을 보장할 때만 생략하며 API-ACC-61·62 응답의 null과 동일하게 봅니다. 빈 문자열은 허용하지 않습니다.

| 제공자 API | 보내는 필드와 확인할 결과 | 응답을 받지 못했을 때 |
|---|---|---|
| [API-ACC-61](../account/Account_API명세서.md#api-acc-61) `POST /internal/account/migrations/prechecks` · Account F-ACC-29 이관 회원 일괄 등록(사전 검사) | 최초 전송 직전 기관·이관 번호와 시각을 기록합니다. `legacyOrgId`, `serviceName`(기관의 기존 서비스 표시명, 최대 100자), `closureRef`, `closureConfirmedAt`, `sourceVersion`, `migrationRef`, `sourceSystemIds[]`(기관의 모든 원천 시스템), `memberDataRef`(그 판에서 입력 검사를 통과한 회원 전체의 계정 자료 참조, 최대 200자)를 보냅니다. 마감 명단은 명단 확정 번호·시각을 `closureRef`·`closureConfirmedAt`에 넣고, 종료 확정본은 새 `sourceVersion`과 새 `migrationRef`로 다시 검사합니다. 보관 기한은 보내지 않습니다(`retentionUntil`은 없앤 필드, D-ITG-51). 멱등 키 헤더는 없고 같은 기관·같은 버전의 재요청에는 지금 상태를 받습니다. Account가 회원별 원본 대조값을 계산합니다. 응답은 `data.checkId`, `data.sourceVersion`(검사한 확정본 버전), `data.status`(`DONE` 완료·`CHECKING` 검사 중·`FAILED` 실패), `data.duplicates[]`의 `sourceSystemId`·`legacyMemberId`·`issueSeq`·`reason`(`DUPLICATE`·`INVALID`·`BIRTH_DATE_INVALID`(안)·`CONFLICT`)으로 확인합니다. | 검사 미완료·실패, `data.sourceVersion` 누락 또는 요청한 `sourceVersion`과 불일치하면 해당 기관의 분할 등록을 멈춥니다. `DONE`이고 버전이 일치하면 아래 표에 따라 `duplicates[]`에 든 회원만 보류하고 나머지를 등록합니다. 최초 요청의 응답만 유실되면 같은 본문으로 재전송합니다. `CHECKING`이면 같은 본문으로 다시 묻습니다. 정정판은 재검사하고 이미 등록한 건은 유지합니다. 기관의 자료 처리 승인이 불분명하거나 철회된 상태에서는 전송하지 않습니다. 409 `ACC_MIGRATION_SCOPE_MISMATCH`는 해당 기관의 범위 확인 전까지, 503 `ACC_MIGRATION_SOURCE_UNAVAILABLE`은 자료를 다시 읽을 수 있을 때까지 `ITG_PRECHECK_INCOMPLETE`로 보류합니다. 409 `ACC_TENANT_ENDED`는 사전 검사와 등록을 중단하고 기존 미확정 건만 F-ITG-11에서 확인합니다. |
| [API-ACC-62](../account/Account_API명세서.md#api-acc-62) `POST /internal/account/migrations/members` · Account F-ACC-29 이관 회원 일괄 등록(회원 등록) | 검사한 판의 공통 정보(`legacyOrgId`, `serviceName`, `closureRef`, `closureConfirmedAt`, `sourceVersion`, `migrationRef`)와 `members[]`의 `accountRequestId`, `sourceSystemId`, `legacyMemberId`, `issueSeq`(1~40자 문자열, 생략 시 응답 null), `memberDataRef`를 최대 500명씩 보냅니다. 미등록이 확인된 요청이나 종전 계정 등록 뒤 이름·생년월일 불일치 또는 `PHONE_INVALID`로 보류된 건은 정정판을 재검사한 뒤 새 `accountRequestId`를 발급하고 `previousRequestId`에 직전 요청 번호(등록 뒤 보류는 직전 성공 요청 번호)를 넣습니다. 사전 검사에서 걸려 등록 요청이 없었다면 최초 번호만 보냅니다. `Idempotency-Key`는 Integration이 전송 묶음마다 발급하는 UUIDv7 문자열 36자입니다. Account의 수신 한도는 80자입니다. 응답 `data.members[]`에서 `accountRequestId`·`sourceSystemId`·`legacyMemberId`·`issueSeq`가 모두 맞을 때만 `result`(`WAITING`·`CREATED`·`LINKED`·`HELD`·`REJECTED`·`CLOSED`), `userId`, `isFirstLoginPending`(가입 대기 true, 정상 연결 false, 보류·거절·종료 null, 종전 계정은 기존 값), `firstLoginCompletedAt`(Account의 실제 완료·인수 시각, 없으면 null), `reason`, `firstRequestId`를 사용합니다. `isFirstLoginPending`은 `member_origin.is_first_login_pending`에 기록합니다. 최초 `WAITING` 뒤 `HELD / SOURCE_UNAVAILABLE`의 null은 기존 대기 값 true를 덮어쓰지 않습니다. 대기가 해제된 회원(false)의 권리 자료만 서비스 개시 뒤에 보냅니다. 첫 로그인 대기 건은 EV-ACC-12를 놓쳤을 때 같은 계정 요청 번호·같은 내용으로 다시 불러 지금 값을 확인합니다. 종전 첫 로그인 전 계정의 재확인 응답에서 `userId`가 저장한 값과 다르고 `isFirstLoginPending = false`이면(번호 변경으로 정상 계정이 넘겨받은 건, D-ACC-72) 대기 중인 행의 회원번호를 응답 값으로 바꿉니다(D-ITG-54). 최초 접수 이력과 현재 상태를 구분합니다. 늦은 `WAITING` 응답으로 보류·연결·종료를 되돌리지 않습니다. 사유의 대응은 아래 표입니다. | 응답이나 LINKED·종전 CREATED 회원번호가 빠진 회원만 같은 번호·내용으로 보냅니다. 분할 등록과 재시도 모두 회원별 원본 대조값과 보관 기한을 보내지 않습니다(D-ITG-34·51). 409 `ACC_PRECHECK_REQUIRED`는 사전 검사부터 다시 하고, 400 `ACC_BATCH_LIMIT_EXCEEDED`는 묶음을 나누며, 409 `ACC_KEY_CONFLICT`는 묶음 키와 본문을 대조합니다. 409 `ACC_TENANT_ENDED` 뒤에는 등록을 멈추고 이미 보낸 미확정 건만 인계합니다. 범위 불일치와 일시 장애는 아래 묶음 규칙을 따릅니다. |
| [API-ACC-94](../account/Account_API명세서.md#api-acc-94) `GET /internal/account/migrations/member-requests` · Account F-ACC-29 이관 회원 일괄 등록(P4 회원의 계정 요청 번호 조회) | `userId`(로그인 회원번호)를 쿼리로, 지역은 `X-Tenant-ID`로 보냅니다. [API-ITG-07](#api-itg-07) 조회마다 본인 `member_origin` 행의 유무와 관계없이 한 번 부릅니다. `data.accountRequestIds[]`에서 이 지역에 첫 로그인 대기로 남은 본인 연결 누락 건을 찾아 기존 대기 건과 중복 없이 API-ACC-62로 확인합니다(D-ITG-54·59). 빈 배열이면 추가할 건이 없습니다. | 조회를 실패시키지 않고 저장된 상태로 답합니다. 다음 본인 조회 때 다시 부르며 주기 재시도는 없습니다. |
| [API-ACC-96](../account/Account_API명세서.md#api-acc-96) `POST /internal/account/migrations/member-retentions` | 기관과 최초 등록 판별로 `legacyOrgId`, `migrationRef`, `sourceVersion`, `finalId`, `previousId`와 회원별 기존 계정 요청 번호, 원천 회원 참조, `retentionYears`(1 또는 3)를 보냅니다. 등록 판부터 순서대로 미연결 회원을 최대 100명씩 보내며 연수가 같아도 생략하지 않습니다. | 같은 판과 내용으로 다시 확인합니다. APPLIED·UNCHANGED는 판과 값이 일치해야 완료하고 ALREADY_LINKED·ALREADY_CLOSED는 전송을 종료합니다. |
| [API-ACC-93](../account/Account_API명세서.md#api-acc-93) `POST /internal/account/migrations/member-closures` · Account F-ACC-29 이관 회원 일괄 등록(A1 등록 뒤 종료 요청) | 종료 확정본에서 빠진 회원 또는 개시 뒤 첫 로그인 전 철회 회원을 1~100건씩 보냅니다. 개시 전에 보낸 요청이 늦게 도착해도 원래 사유를 유지합니다. `legacyOrgId`, `migrationRef`(그 회원을 등록할 때 쓴 이관 번호. 종료 확정본의 번호가 아님), `members[]`의 `accountRequestId`(등록 때의 계정 요청 번호. 새 번호를 만들지 않음), `sourceSystemId`, `legacyMemberId`, `issueSeq`(등록 때 생략했으면 생략), `closeReason`(`REFUSED`·`REVOKED`·`LEGACY_LEFT`. 빠진 회원 사유 목록의 값. 개시 뒤 첫 로그인 전 철회는 `POST_OPEN_REVOKED`)을 보냅니다. `Idempotency-Key`는 없습니다. 응답 `data.members[]`에서 계정 요청 번호와 원천 회원 참조가 모두 맞을 때만 `result`(`CLOSED`·`HELD`·`REJECTED`), `closeType`(`ACCOUNT_PURGED`·`LINK_CLOSED`·`REQUEST_CLOSED`), `reason`, `closedAt`을 사용합니다. `CLOSED`이면 최초 등록 성공 결과는 유지하고 종료 구분·시각을 별도로 기록한 뒤 회원 처리를 닫고 임시 자료를 파기합니다. 실제 등록 요청을 보낸 뒤 보류·거절돼 계정이 없는 건(`REQUEST_CLOSED`)과 등록 응답을 잃은 건도 그 요청 번호로 종료를 요청합니다. 모든 판에서 등록 요청을 한 번도 보내지 않은 회원은 번호만 발급됐더라도 예약을 취소하고 지역에서만 종료합니다. | 무응답이면 같은 본문으로 다시 보냅니다. 이미 종료한 건은 같은 결과를 받습니다. `HELD / WITHDRAWING`은 `ITG_ACCOUNT_DEFERRED`로 두고 탈퇴 결과가 난 뒤 같은 요청으로 다시 보냅니다. `REJECTED / NOT_FIRST_LOGIN_PENDING`은 계정 유지·탈퇴 안내로 전환하고 자료 전송 중단은 유지합니다. `SERVICE_NOT_STARTED`는 개시 적용 상태를 확인하며 성공 처리하지 않습니다. `REJECTED`(`REF_MISMATCH`·`NOT_FOUND`)는 종료 요청만 `ITG_MEMBER_CLOSE_REJECTED`로 분리하고 자동 재전송하지 않습니다. 철회로 종료한 지역 이관 건은 다시 열지 않습니다. 결과(보류 포함)를 받지 못한 건이 남으면 API-ITG-08은 `READY`를 답하지 않습니다. 409 `ACC_MIGRATION_SCOPE_MISMATCH`는 묶음을 멈추고 등록 범위를 대조합니다. 400 `ACC_BATCH_LIMIT_EXCEEDED`는 묶음을 나눕니다. 409 `ACC_TENANT_ENDED` 뒤에는 보내지 않습니다. |
| [API-PAY-15](../payment/Payment_API명세서.md#api-pay-15) `POST /internal/payment/migrated-payments` · 기존 결제 저장 | `reflectRequestId`(UUIDv7, Idempotency-Key와 동일), `tenantId`(X-Tenant-ID와 동일), `userId`, `legacyOrgId`(필수), `sourceSystemId`, `legacyPaymentId`, 선택 `sourcePassId`, `productName`, `amount`, `closedAt`, `closedAtPrecision`, `legacyMethod`, `methodType`을 보냅니다. 환불은 `refundCompletedAt`·`refundCompletedAtPrecision`·`refundAmount`를 함께 보냅니다. 시각 정밀도는 SECOND 또는 DATE이며 DATE는 한국 시간 0시입니다. | 결제와 환불 중 늦은 시각부터 5년이 지난 건은 최초 전송에서 제외합니다. SAVED·LINKED는 요청 번호와 저장 내용을 대조하고 연결이면 `firstReflectRequestId`도 보존합니다. REJECTED의 RETENTION_EXPIRED는 제외로 마감합니다. 409 PAY_MIGRATED_PAYMENT_CONFLICT는 전송을 멈추고 원본을 확인합니다. 무응답이면 같은 번호·본문으로 재시도하되 운영 종료나 보관 기간 경과 뒤에는 API-PAY-16만 사용합니다. |
| [API-PAY-16](../payment/Payment_API명세서.md#api-pay-16) `POST /internal/payment/migrated-payments/result-queries` · 저장 결과 조회 | `tenantId`와 중복 없는 `reflectRequestIds`(1~100개, 안)를 보냅니다. 같은 지역의 LINKED는 최초 반영 요청 번호를 저장한 뒤 별도로 조회합니다. 무응답·NONE이면 최초 번호로 재조회하고 SAVED가 다르면 두 대조값을 보존합니다. 이 과정에서 결제를 다시 전송하지 않습니다. 재참여로 최초 지역이 다르면 저장 응답으로 대조합니다. | SAVED는 원본과 대조합니다. NONE은 조회 시점에 저장 자료가 없다는 뜻입니다. 기한 전에는 미저장으로 단정하지 않고, 5년 경과 후 24시간이 더 지난 뒤 조회한 NONE만 기간 만료로 마감합니다. |
| [API-BIL-24](../billing/Billing_API명세서.md#api-bil-24) `POST /internal/billing/successions` · Billing F-BIL-23 이용권 승계 | `successionRequestId`(UUIDv7 반영 요청 번호. `Idempotency-Key`와 같은 값), `userId`, `tenantId`, `sourceSystemId`, `sourcePassId`(원 이용권 번호 1~80자), `productName`(최대 100자), `isUsed`, `rideMinutes`, `validDays`, `sourceStartedAt`·`sourceExpiresAt`(`isUsed`가 true일 때만), `sourceStatus`(`ACTIVE`·`EXPIRED`·`CANCELED`·`REFUNDED` 네 값. 취소·환불 여부를 이 값 하나로 보냄), `unsupportedConditions`(미지원 조건 이름의 문자열 배열, 없으면 생략)를 한 장씩 보냅니다. `successionRequestId`는 UUIDv7입니다. 결과는 200의 `data.outcome`입니다. `STORED`는 `successionId`(저장 번호)와 `initialState`(`ISSUED` 발급·`WAITING` 승계 대기·`EXPIRED` 만료 미발급)만 담습니다. `WITHDRAWING`은 `withdrawalRequestId`, `REJECTED`는 `rejectReason`(`WITHDRAWAL_CONFIRMED`), `HELD`는 `holdReason`(`INVALID_TERMS`·`OWNED_BY_OTHER`·`UNSUPPORTED_CONDITION`)을 함께 받습니다. 원본이 같아 처음 건에 연결되면 `firstSuccessionRequestId`가 옵니다. | 무응답이면 해당 이용권만 같은 번호·내용으로 다시 보냅니다. `WITHDRAWING`은 탈퇴 요청 번호를 기록하고 5장에 따릅니다. 409 `BIL_SUCCESSION_CONTENT_MISMATCH`는 `ITG_TRANSFER_CONFLICT`로 재전송을 멈춥니다. 409 `BIL_SUCCESSION_CLOSED`(운영 종료) 뒤에는 다시 보내지 않고 API-BIL-25로만 대조합니다. |
| [API-RNT-44](../rental/Rent_API명세서.md#api-rnt-44) `POST /internal/rental/migrated-rentals` · 지역 Rental F-RNT-35 이관된 과거 대여 저장 | [반납을 마친 대여](../rental/Rent_기능명세서.md#rnt-이관-대여)만 전송합니다. `reflectRequestId`(반영 요청 번호. `Idempotency-Key`와 같은 값), `userId`, `tenantId`, `legacyOrgId`, `legacyRentalId`(원 대여 번호 1~80자), 대여 당시 유효한 `bikeNo`·`rentStationId`·`returnStationId`(모두타 번호, 세 값 모두 필수), `startedAt`, `endedAt`, `endReason`(기관별 대응표로 Rent API 1.2의 다섯 코드로 변환), 원본에 있을 때만 `legacyFee`·`legacyFeeUnit`(`KRW` 전용, D-RNT-166)을 보냅니다. 결과는 200의 `data.outcome`입니다. `SAVED`·`LINKED`는 `historyId`(이력 번호)와 `saved`의 이용자·자산·시각·종료 사유·요금 유무와 값을 대조합니다. `REJECTED`는 `rejectReason = WITHDRAWN`(탈퇴 확정, 최종), `HELD`는 `heldFields`(`BIKE`·`RENT_STATION`·`RETURN_STATION`)를 받습니다. | 무응답이면 해당 완료 대여만 같은 번호·내용으로 다시 보냅니다. `HELD`(사본 누락)는 `ITG_RENTAL_COPY_PENDING`으로 두고 5분 점검에서 대응을 재검사한 뒤 같은 번호로 다시 보냅니다. 409 `RNT_REQUEST_CONFLICT`는 `ITG_TRANSFER_CONFLICT`, 403 `RNT_TENANT_MISMATCH`는 지역 설정 오류로 재전송을 멈춥니다. |
| [API-MIL-12](../mileage/Mileage_API명세서.md#api-mil-12) `POST /internal/mileage/migrations` · Mileage F-MIL-13 기존 서비스 마일리지 이관 저장 · 금액 정정(최초 저장) | `requestId`(반영 요청 번호. `Idempotency-Key`와 같은 값), `tenantId`, `legacyOrgId`, `sourceSystemId`, `closureRef`(40자 이하), `closureConfirmedAt`(ISO 8601), `sourceVersion`(확정본의 판, 40자 이하 문자열), `versionNo`(앞뒤를 비교하는 정수. 최초 저장은 0(안)), `migrationRef`(40자 이하), `userId`, `accountRequestId`(40자 이하), `sourceRecordId`(원본 기록 번호 1~80자), `walletId`(1~80자), `walletSeq`(발급 차수. Mileage 기준으로 40자 이하 문자열이고 없으면 생략), `walletUnit`(`POINT`만 허용), `sourceAmount`(최종 잔액, 0 이상 소수 4자리 이하 10진 문자열), `originalExpiry`(선택, 소멸 조건 최대 200자)를 보냅니다. 결과는 200의 `data.outcome`입니다. `STORED`·`LINKED`는 지갑별 `migrationId`(최초 이관 내역 번호)와 `firstRequestId`, `initialPoints`, `conversionRule`, `storedAt`, `availableBefore`·`availableAfter`·`heldAtStore`를 대조합니다. `REJECTED`는 `rejectReason`(`WITHDRAWN`·`ORIGIN_CONFLICT`)만 받습니다. | 무응답이면 해당 지갑만 같은 번호·내용으로 다시 보냅니다. 회원번호가 있으면 탈퇴 접수 중에도 이관과 정정을 계속합니다. 확정 시 잔액 부족 보류는 탈퇴 거절로 종료하고 반영한 정정 이력은 유지합니다(D-MIL-40). 400 `MIL_MIGRATION_INPUT_INVALID`·`MIL_IDEMPOTENCY_KEY_MISMATCH`와 409 `MIL_MIGRATION_REQUEST_CONFLICT`는 재전송하지 않고 `ITG_TRANSFER_CONFLICT`로 둡니다. |
| [API-MIL-13](../mileage/Mileage_API명세서.md#api-mil-13) `POST /internal/mileage/migrations/{migrationId}/adjustments` · Mileage F-MIL-13(정정) | 경로의 `migrationId`(최초 이관 내역 번호)와 `requestId`(정정 요청 번호. `Idempotency-Key`와 같은 값), `tenantId`, `legacyOrgId`, `userId`, `versionNo`(정수 1 이상), `sourceVersion`(40자 이하), `finalAmount`(정정 후 최종 잔액, 원금과 같은 형식), `walletUnit`(최초 단위 POINT), `reason`(선택, 최대 300자)을 보냅니다. 차액은 Mileage가 계산합니다. 결과는 200의 `data.outcome`입니다. 정정 번호 `adjustmentId`는 보류·거절에도 필수입니다. `APPLIED`는 `appliedVersion`, `pointsBefore`·`pointsAfter`·`diffPoints`, `availableBefore`·`availableAfter`, `decidedAt`을, `HELD`(잔액 부족)는 `decidedAt = null`, `receivedVersion`, `migratedAvailable`, `heldAmount`를, `LINKED`는 `linkedRequestId`·`linkedOutcome`을, `REJECTED`는 `decidedAt`과 `rejectReason`(`WITHDRAWN`·`STALE_VERSION`·`VERSION_CONFLICT`)을 받습니다. | 무응답이면 해당 정정만 같은 번호·내용으로 다시 보냅니다. 이전 응답 확인 전에는 상위 판을 적용하지 않습니다. `HELD`는 `ITG_WALLET_HELD`로 두고 최신 보류만 같은 번호·내용으로 재심사를 요청합니다. 404 `MIL_MIGRATION_NOT_FOUND`와 409 `MIL_MIGRATION_REQUEST_CONFLICT`는 재전송하지 않습니다. |

**회원별 사유 처리** · API-ACC-61의 `duplicates[].reason`과 API-ACC-62의 `result`·`reason`을 같은 기준으로 분류합니다. Account의 응답 코드는 그대로 읽고 Integration은 `errorClass`로 구분합니다. 사전 검사에서 문제가 확인된 회원은 등록 묶음에서 제외하며 계정 요청 번호를 새로 발급하지 않습니다.

| 사전 검사(API-ACC-61) | 회원 등록(API-ACC-62) | Integration의 처리 |
|---|---|---|
| — | `WAITING` | 회원번호 null, 대기 true인 정상 접수입니다. 신규 등록을 다시 보내지 않고 권리 자료를 보관합니다. [분할 대조](#itg-signup-hold)는 접수된 요청의 최신 상태를 확인합니다. |
| — | `HELD` · `PASS_REQUIRED` | `ITG_PASS_REQUIRED`로 보류합니다. 회원번호와 대기 값은 null입니다. 일반 가입만으로 연결하지 않습니다. |
| — | `LINKED`, 종전 `CREATED` | 요청 번호와 원천 참조가 맞아야 합니다. 정상 연결된 회원번호와 서비스 개시·활성 상태를 확인하고 전송합니다. 종전 첫 로그인 전 계정은 전환 전까지 보관합니다. |
| `INVALID` | `REJECTED` · `PHONE_INVALID` | `ITG_PHONE_INVALID`(E2). 전화번호를 정정한 뒤 기관 전체를 다시 검사합니다. |
| — | `HELD` · `PHONE_INVALID` | `ITG_PHONE_INVALID`(E2). 종전 정책에서 이미 보류된 첫 로그인 전 등록 건만 같은 요청의 재확인 응답 또는 EV-ACC-13(안)의 `HELD` 재전송으로 확인합니다. 중복 번호로 가입·변경·복구가 거절돼도 새 보류와 통지는 발생하지 않습니다(D-ACC-63·74). 첫 로그인 대기를 유지하고 권리 자료를 보내지 않습니다. 정정본이 참조한 직전 판에 같은 원천 회원의 보류가 남아 있으면 새 요청의 `previousRequestId`에 직전 등록 성공 요청 번호를 넣습니다. 마감 명단에서 등록했어도 같습니다. 정정 후 같은 계정의 최초 결과와 `firstRequestId`를 확인합니다. |
| `DUPLICATE` | `HELD` · `PHONE_DUPLICATE` | `ITG_MEMBER_CONFLICT`(E3). 중복된 회원을 각각 보류합니다. 정정 뒤 같은 기관 전체를 재검사합니다. |
| — | `HELD` · `NAME_MISMATCH` | `ITG_NAME_MISMATCH`(E3·P2). 같은 번호의 계정과 이름이 다릅니다. 해당 회원만 보류하고 지자체 MASTER가 원본 위치로 기존 기관에 확인합니다. 자동으로 다시 보내지 않습니다. 미등록 보류에 한해 정정본 없이 기한이 지나면 미등록 근거를 대조해 확정된 건만 파기합니다(D-ITG-51). |
| `BIRTH_DATE_INVALID` | `HELD` · `BIRTH_DATE_INVALID` | `ITG_BIRTH_DATE_INVALID`(안, E2). 생년월일 관련 사유 코드는 연동안입니다. 값이 있으나 형식이나 날짜가 잘못됐습니다. 사전 검사에서 걸리면 등록 묶음에서 뺍니다. |
| — | `HELD` · `BIRTH_DATE_MISMATCH` | `ITG_BIRTH_DATE_MISMATCH`(안, E3·P2). 생년월일이 다릅니다. 이름도 다르면 이름 사유를 먼저 적용합니다. |
| — | `HELD` · `IDENTITY_INCOMPLETE` | `ITG_IDENTITY_INCOMPLETE`(안, E3). 기관 자료에만 생년월일이 있으면 정상 회원의 프로필 보완 전까지 연결하지 않습니다. 기관 정정 대상이 아니므로 EV-ITG-01을 발행하지 않습니다. |
| `CONFLICT` | `HELD` · `OWNER_CONFLICT` | `ITG_MEMBER_CONFLICT`(E3). 소유자 확인 전까지 해당 회원의 연결과 후속 저장을 막습니다. |
| — | `HELD` · `WITHDRAWING`, `SOURCE_UNAVAILABLE` | 등록 단계의 일시 보류는 `ITG_ACCOUNT_DEFERRED`로 두고 5분마다 같은 요청으로 확인합니다. 최초 `WAITING` 뒤의 `SOURCE_UNAVAILABLE`은 가입 대기를 유지하고 다음 분할 대조에서 확인합니다. |
| — | `HELD` · `REQUEST_CHANGED`, `SOURCE_UNCLEAR`, `DATA_REF_MISMATCH` | `ITG_MEMBER_CONFLICT`(E3). 요청 내용과 원천 회원 참조를 확인합니다. |
| — | `HELD` · `CHECK_MISMATCH` | `ITG_MEMBER_CONFLICT`(E3). 승인된 판과 자료 참조를 먼저 확인합니다. 원본 정정이 필요하다고 확인하기 전에는 EV-ITG-01을 발행하지 않습니다. |
| — | `CLOSED` · `WITHDRAWN`, `ORG_EXCLUDED`, `MIGRATION_CLOSED` | `ITG_RECOVERY_STOPPED`. 전송을 종료하고 임시 자료를 파기합니다. `ORG_EXCLUDED`는 종료 요청으로 닫은 원천 회원이며 다시 등록하지 않습니다. |

- API-ACC-62의 `firstRequestId`는 같은 원천의 최초 접수 번호입니다. 가입 대기 뒤 불일치와 종전 등록 뒤 부분 보류 중에는 이번 번호와 같아도 반환합니다. 미등록 보류는 null입니다. 현재 응답은 `accountRequestId`로 대조하고, 최초 요청은 `transfer_request.request_id`와 같은 `origin_id`로 찾은 ACCOUNT 건입니다. 가입 대기 또는 종전 등록 뒤의 보류는 최초 결과와 달라도 그 자체를 충돌로 보지 않습니다. 성공 응답에서 원천 회원과 결과가 일치하면 한 번만 집계하고 지갑 이관의 `account_request_id`에 확인된 최초 성공 번호를 연결합니다. 최초 번호가 없으면 이번 성공 번호를 씁니다. ACCOUNT 행의 `first_request_ref`는 비워 두며 정정 전 요청을 뜻하는 `previous_id`를 덮어쓰지 않습니다. 최초 번호가 왔지만 찾지 못하거나 성공 결과가 충돌하면 `ITG_MEMBER_CONFLICT`로 보류하고 탈퇴 확정·기한 만료 건은 종료를 유지합니다.
- Integration은 이름·전화번호·생년월일·비밀번호를 읽지 않습니다. 최초 전송과 재시도 전에 승인된 최신 판에서 회원의 전송 대상 여부와 기한을 확인합니다. 제외·보류한 회원은 묶음에서 뺍니다. 일괄 호출의 HTTP 키는 고정한 전송 묶음별로 한 번만 발급합니다. API-ACC-62의 통신 실패로 같은 전송을 반복할 때만 키와 본문을 유지합니다. 최신 상태 재확인(화면 조회·가입 대기 분할 대조·불일치 확인·파기 직전)과 일부 회원 재편성에는 새 `Idempotency-Key`를 쓰되 회원별 번호·원천 참조·등록 내용은 유지합니다. 묶음 키와 시도 순번을 전송 전에 기록합니다. 작업자가 중단되면 만료된 작업을 다시 선점하고 최신 차수·전송 조건을 확인합니다. 계정 등록은 탈퇴 처리 중이면 보류, 종료 후에는 종료 응답이 우선입니다. 단건은 항목별 반영·정정 요청 번호를 키로 씁니다. 동일 키·동일 내용의 성공과 최종 거절은 고정하고 일시 보류는 다시 판정합니다. Billing의 조건 보류(`HELD`)는 동일 번호에 고정된 결과로 구분합니다.

<a id="itg-signup-hold"></a>

**가입 대기 재대조와 불일치 확인** · F-ITG-09 이관 대상 회원 계정 등록·연결 P2, F-ITG-15 미처리 작업 점검과 자동 복구, D-ITG-63·64 · [Account 등록 결과](../account/Account_API명세서.md#api-acc-62)

- **시작 조건** · Account가 가입 확정 때 원천 자료를 읽지 못해도 별도 장애 보류 통지는 없습니다. EV-ACC-14가 등록 응답보다 먼저 오거나 실패 토픽에서 재처리하면 해당 요청을 즉시 확인합니다. 통지와 실패 기록이 모두 없어도 기존 일일 점검에서 대조합니다. 미연결 건은 API-ACC-94에 나오지 않으므로 지역에 저장한 계정 요청 번호로 찾습니다.
- **대상과 순서** · 현재 검증 판에 남아 있고 최초 `STORED / WAITING` 이후 회원번호 없이 가입 대기 중인 건만 고릅니다. 연결·확정 불일치·PASS 대기·철회·종료 건은 제외합니다. 최초 접수 후 24시간이 지난 건을 계정 요청 번호에 따라 7개 고정 그룹으로 나누고, 한국 날짜로 하루에 한 그룹씩 확인합니다. 다음 기동 때 누락 그룹을 먼저 보충합니다. 정기 대조는 준비·활성 상태에서 기한 전에만 하며 만료 시에는 그룹과 무관하게 D-ITG-51의 파기 전 확인을 우선합니다.
- **요청당 최대 500명** · 같은 지자체 안에서도 원래 등록의 `legacyOrgId`·`migrationRef`·`serviceName`·`closureRef`·`closureConfirmedAt`·`sourceVersion`이 모두 같은 건만 묶습니다. 현재 판으로 대상을 고르되 원래 등록의 공통 필드를 최신 판 값으로 바꾸지 않습니다. 일일 인원 상한 없이 해당 그룹 전체를 처리합니다. Account와 합의한 정기 대조 기준에 따라 지역별 Pod 2개를 합쳐 한 번에 한 묶음씩 순차 호출합니다. 동시 호출은 최대 1건이며 부하 시험 결과에 따라 조정할 수 있습니다. 이 제한은 본인 조회나 파기 전 확인에 적용하지 않습니다.
- **기존 요청 재확인** · 회원별 `accountRequestId`·원천 회원 참조·최초 `memberDataRef`를 포함한 등록 내용을 유지합니다. 최신 결과를 확인할 때마다 묶음별로 새 `Idempotency-Key`를 발급합니다. 일부 회원만 다시 묶어도 새 키를 씁니다. 같은 전송의 통신 재시도에만 키와 본문을 그대로 씁니다. 신규 등록 요청을 만들지 않습니다.
- **회원별 반영** · 응답 순서와 무관하게 요청 번호와 원천 참조를 대조합니다. 현재 판과 선점한 요청을 다시 대조해 이미 연결됐거나 불일치 확정·철회·종료된 건은 바꾸지 않습니다. `WAITING` 또는 `HELD / SOURCE_UNAVAILABLE`이면 대기와 최초 접수 시각을 유지합니다. 해당 그룹의 다음 차례에 다시 확인하며 5분 재시도·불일치 집계·정정 요청·권리 전송은 하지 않습니다.
- **연결 확정** · `LINKED`, 회원번호, `isFirstLoginPending=false`와 완료 시각을 확인하면 P1의 최초 연결과 같은 기준으로 한 번만 반영합니다. 이미 확정된 결과를 다시 조회해도 통지를 재발행하지 않습니다. 장애 복구로 뒤늦게 연결돼도 `firstLoginCompletedAt`과 EV-ACC-12의 `completedAt`은 가입 확정 시각입니다. 이 시각으로 기한을 판단하며 실제 재확인 시각과 구분합니다. 권리 전송은 서비스 개시·활성 등 F-ITG-10 조건에 따릅니다.
- **불일치 확정** · 결과가 `HELD`이고 사유가 `NAME_MISMATCH` 또는 `BIRTH_DATE_MISMATCH`이면 현재 요청과 원천 참조를 대조하고 `firstRequestId`로 최초 접수 이력을 확인합니다. 응답의 `userId`·`isFirstLoginPending`·`firstLoginCompletedAt`은 모두 null입니다.
- 최초 `WAITING`인 미연결 건에서 이름 또는 생년월일 불일치가 확정되면 EV-ACC-14와 같은 보류로 반영합니다. 등록 응답 전이라면 자기 지역에 보낸 요청과 통지, 재확인 응답의 최초 접수 번호·원천·사유를 대조한 뒤 반영합니다. 근거가 부족하거나 서로 다르면 보류를 풀거나 회원번호를 채우지 않고 후속 전송을 막습니다.
- 종전 `CREATED`·`LINKED` 이력이 있는 부분 보류는 EV-ACC-13 기준으로 최초 성공과 소유자를 유지합니다. 종전 건의 정정은 같은 원천과 소유자를 확인하고 현재 프로필과 일치할 때만 허용합니다. `firstRequestId`가 있는 불일치 보류는 미등록 정정 대상에서 제외합니다.

- **묶음 전체와 개별 회원을 구분합니다.** 409 `ACC_MIGRATION_SCOPE_MISMATCH`이면 묶음을 멈추고 기관·지역·승인 판을 다시 대조합니다. 503 `ACC_MIGRATION_SOURCE_UNAVAILABLE`이거나 묶음 전체가 무응답이면 전송 조건을 다시 확인하고 대상이 그대로일 때만 같은 본문과 묶음 키로 재시도합니다. 200의 `HELD / SOURCE_UNAVAILABLE`은 해당 회원에게만 적용하며 최초 `WAITING` 건은 위 분할 대조 대상으로 남깁니다. 일부 회원만 다시 보내면 묶음 키는 바꾸고 회원별 번호는 유지합니다. `serviceName`은 승인된 완료 목록의 표시명이며 시스템 코드로 대체하지 않습니다.
- 원본은 이용권의 지자체·sourceSystemId·원 번호, 완료 대여의 지자체·legacyOrgId·원 번호, 지갑의 기관·시스템·지갑 번호·차수·단위로 대조합니다. 원본·소유자·내용이 모두 같은 확정 건은 요청 번호가 달라도 최초 결과를 씁니다. 기존 확정 건의 늦은 응답으로 종료 상태를 되돌리지 않습니다.
- 이용권은 같은 지역·모두타 회원의 전송 가능한 권리를 모아 먼저 사용 중인 권리의 만료가 이른 순으로, 그 뒤 미사용권을 한 장씩 보냅니다. 동률은 원천 시스템 코드와 원 이용권 번호의 UTF-8 바이트 오름차순입니다. 뒤늦게 연결된 건은 미전송분에만 합칩니다. Billing의 발급 조건과 접수순은 유지합니다.
- 먼저 보낸 건의 처리 중·결과 미확정·탈퇴 취소 대기에는 다음 장을 전송하지 않습니다. 후속 건은 전송 대기로 집계하며 무응답 또는 승계 대기로 표시하지 않습니다. 저장(승계 대기 포함)이나 미저장이 확정된 최종 거절·미지원·다른 회원에게 승계됨 응답은 다음 장을 막지 않습니다. 정정으로 보류된 이용권(`ITG_COMPARISON_PENDING`)과, 탈퇴 취소를 확인했으나 정정본에서 제외·보류돼 다시 보내지 않을 미저장 이용권도 다음 장을 막지 않습니다. 기한·탈퇴·지역 상태에 따른 전송 제한은 매번 확인합니다. 대여와 마일리지는 별도로 진행합니다.
- 확정본에서 만료·취소·환불된 이용권은 사전 제외합니다. 미사용권은 원래 시작·만료 시각 없이 첫 유효 대여부터, 사용 중인 권리는 기존 만료 시각을 유지합니다. 0원 승계의 발급·승계 대기·만료 미발급 모두 저장 성공입니다. 후속 발급을 재요청하지 않습니다. 과거 대여는 지역 Rental만 중앙 Rental에 EV-RNT-12를 발행합니다. 새 대여·재고·요금·적립·정산을 만들지 않습니다.
- POINT에 환산 규칙 `V1`이 적용되면 1점당 1P로 소수점 이하를 버립니다. 0P도 해당 최초 저장 번호와 환산 결과가 필요합니다. 양수면 요청·원본 번호와 소유자·저장 시각·단위·원금·환산 및 소멸 기준과 버전, 가용액 증가분을 대조합니다. 정정은 지갑별 검증 판·최신 유효 접수 판(보류 포함)·실제 반영 판을 분리합니다. 반영된 정정만 정정 결과·정정 요청 번호·정정 번호·최초 이관 내역 번호·소유자·반영 판·최초 정정 시각과 정정 전후 환산액 차이, 실제 사용 가능액 차이(`availableAfter` − `availableBefore`)를 대조합니다. 결제 보류액은 저장 시점의 `heldAtStore` 또는 심사 시점의 `heldAmount` 하나만 받습니다. Mileage가 보류액을 유지하며 Integration은 전후 보류액을 요구하지 않습니다. 정정 차액 0P에도 적용합니다. 현재 잔액은 조회하지 않습니다.
- **정정 보류 예시** · 400P를 350P로 바꾸려는데 이관 가용액이 40P이면 정정 번호만 보존하고 확정·대조 시각을 비웁니다. 재심사에서 같은 정정이 반영되면 확정 시각을 적고 50P가 차감됐는지 대조합니다. 최종 거절이면 확정 시각과 사유를 기록하며 대조 완료로 표시하지 않습니다. 이미 확인한 번호와 다른 번호가 오거나 확정 시각의 조건이 맞지 않으면 결과를 덮지 않고 `ITG_TRANSFER_RESULT_INVALID`로 분리합니다.

**제공자별 변환과 예외 처리** · 요청 번호와 원본 번호를 따로 관리합니다. HTTP 200이라도 업무 결과를 확인합니다. 최종 거절은 해당 번호의 결과로 남기고 같은 건을 새 번호로 자동 발송하지 않습니다.

| 대상 | 입력 및 처리 기준 |
|---|---|
| 이용권 | `HELD` 중 `INVALID_TERMS`·`UNSUPPORTED_CONDITION`은 `ITG_TERMS_UNSUPPORTED`, `OWNED_BY_OTHER`는 `ITG_PASS_OWNED_BY_OTHER`로 분리합니다. 409는 저장 여부를 단정하지 않는 `ITG_TRANSFER_CONFLICT`입니다. `HELD`·`WITHDRAWING`에 `successionId`나 `initialState`가 함께 오면 `ITG_TRANSFER_RESULT_INVALID`로 보류합니다. 같은 요청의 보류 결과가 고정되므로 자동 재시도하지 않습니다. `WITHDRAWING`만 `ITG_PASS_WITHDRAWAL_PENDING`으로 두고 같은 탈퇴가 취소되고 현재 확정본의 내용이 최초 본문과 같을 때 최초 요청 번호와 본문으로 재요청합니다. 내용이 달라졌으면 정정된 내용을 새 `successionRequestId`로 보냅니다(D-ITG-66). 구현 전까지는 `ITG_TRANSFER_CONFLICT`로 보류합니다. `REJECTED`와 `WITHDRAWAL_CONFIRMED`는 최종 거절입니다. |
| 과거 대여 범위 | 거래 마감과 전체 대조를 확인한 뒤 반납 완료 건만 보냅니다. 원본에서 실제 반납 없이 종결된 사실을 확인하면 `EXCLUDED`로 분류합니다. 저장·재시도·정정 알림은 없습니다. 종료 사유나 대여소 번호 누락만으로 반납 여부를 추정하지 않습니다. |
| 반납 완료 건의 변환 | 승인한 대응표에 따라 `RETURNED`(정상 반납), `ADMIN_RETURN`(관리자 반납 보정), `THEFT_CONVERTED`(도난 전환), `THEFT_REPORTED`(대여자 도난 신고), `ADMIN_CLOSED`(관리자 종료 보정)로 바꿉니다. 사유 코드는 반납 증빙을 대신할 수 없습니다. 승인된 원화는 0 이상 정수와 `KRW`를 함께 보내고 요금이 없으면 이관하지 않습니다. 개시일과 반납일을 한국 날짜로 비교해 5년 초과는 제외하고 1년 초과 5년 이하는 저장 요금이 1원 이상인 건만 보냅니다. |
| 원본 확인이 필요한 대여 | 종결됐지만 반납 여부가 불분명하거나 반납처를 특정할 수 없는 경우, 번호·종료 사유·금액·단위에 문제가 있는 경우에는 `ITG_RENTAL_MAPPING_UNKNOWN`으로 해당 건만 보류합니다. 반납처를 출발지·현재 위치로 대체하지 않습니다. 전송 후 Rental 사본 누락으로 보류된 경우에만 `ITG_RENTAL_COPY_PENDING`으로 재시도합니다. |
| 지갑·정정 | `requestId`는 최대 40자이며 발급 차수는 1~40자 문자열로 앞자리 0을 보존합니다. `walletSeq`는 미제공 시 생략하고 원천의 null과 같은 값으로 대조합니다. 빈 값은 허용하지 않습니다. 현재 원천 단위는 `POINT`만 허용합니다(D-MIL-46). 다른 단위가 발견되면 기관의 코드와 환산 비율을 Mileage와 확인합니다. 미승인 단위는 전송 전 `ITG_TERMS_UNSUPPORTED`로 보류합니다. V1 원금·정정액은 numeric(18,4)에 들어가고 버림 후 2,147,483,647P 이하여야 합니다. 초과 시 자르거나 먼저 반올림하지 않고 입력 오류로 분리합니다. |
| Mileage 200 | `STORED`·`APPLIED`는 대조 후 반영합니다. 최초 이관 `LINKED`는 `firstRequestId`를 확인하고 정정 `LINKED`는 `linkedRequestId`가 가리키는 원래 건의 `linkedOutcome`으로 판정합니다. `HELD`는 `ITG_WALLET_HELD`로 보류하고 재심사 조건을 충족한 원 정정 건만 같은 번호로 보냅니다. `REJECTED`의 `WITHDRAWN`은 `ITG_TRANSFER_RESULT_INVALID`(탈퇴 확정 최종 거절), `ORIGIN_CONFLICT`·`STALE_VERSION`·`VERSION_CONFLICT`는 `ITG_TRANSFER_CONFLICT`로 기존 반영 결과를 유지하고 자동 전송을 중단합니다. |
| Mileage HTTP 오류 | 400 입력·멱등 키 오류, 404 이관 건 불일치, 409 요청 충돌은 `ITG_TRANSFER_CONFLICT`로 분리해 기존 요청과 원본을 대조합니다. 재참여 지역에서 원 지갑에 대한 정정이 404로 거절되면 해당 지갑만 보류합니다. 지역 번호를 바꿔 보내거나 최초 이관을 다시 요청하지 않습니다. 403은 `ITG_TRANSFER_BLOCKED`로 권한·지역부터 확인합니다. 응답 유실만 `ITG_TRANSFER_TIMEOUT`으로 같은 번호를 사용합니다. 종료 후에는 조회만 합니다. |

**운영 종료와 인계** · F-ITG-11은 이미 전송하고 미확정인 번호만 원 지자체 번호(`tenantId`)를 넣어 서비스·요청 종류별 최대 100개(안)씩 나눠 조회합니다. 세 제공자 모두 상한이 100개(안)이고 넘으면 400으로 거절하므로 보내기 전에 나눕니다. Billing과 지역 Rental은 반영 요청 번호, Mileage는 `requestType`으로 최초 이관(`MIGRATION`)과 정정(`ADJUSTMENT`) 요청 번호를 서로 분리합니다. Billing·지역 Rental은 같은 원본으로 최초 건에 연결된 다른 번호로 조회해도 최초 결과를 반환합니다(D-BIL-48·D-RNT-157). 응답을 번호별로 대조하고 같은 저장 번호는 한 번만 셉니다. 기록이 전혀 없는 번호만 ‘없음’입니다. 원본·회원 본문을 보내거나 저장·정정·이벤트 발행을 다시 요청하지 않습니다.

| 제공자 API | 요청 | 번호별 결과 | 초과 |
|---|---|---|---|
| [API-BIL-25](../billing/Billing_API명세서.md#api-bil-25) `POST /internal/billing/succession-result-queries` | `tenantId`, `successionRequestIds`(중복 없이) | `data[].outcome`: `STORED`·`WITHDRAWING`·`REJECTED`·`HELD`·`NOT_FOUND`. `successionId`, `initialState`, `firstSuccessionRequestId`, `withdrawalRequestId`, `rejectReason`, `holdReason` | 400 `BIL_TOO_MANY_IDS` |
| [API-RNT-45](../rental/Rent_API명세서.md#api-rnt-45) `POST /internal/rental/migrated-rentals/result-queries` | `tenantId`, `reflectRequestIds` | `data.items[].outcome`: `SAVED`·`LINKED`·`REJECTED`·`NONE`. `historyId`, `firstReflectRequestId`, `rejectReason`, `saved`. 보류(`HELD`)로 답했던 건은 저장하지 않아 `NONE` | 400 `RNT_TOO_MANY_ITEMS` |
| [API-MIL-14](../mileage/Mileage_API명세서.md#api-mil-14) `POST /internal/mileage/migration-result-queries` | `tenantId`, `requestType`(`MIGRATION` 최초 이관·`ADJUSTMENT` 정정), `requestIds`(중복 없이) | `data.results[].result`: `STORED`·`APPLIED`·`REJECTED`·`HELD`·`PROCESSING`·`NOT_FOUND`. `migrationId`, `adjustmentId`, `linkedRequestId`, `rejectReason`, `decidedAt`, `stored`, `adjustment` | 400 `MIL_RESULT_QUERY_INVALID` |

응답 순서에 의존하지 않고 Billing의 `data[].successionRequestId`, Rental의 `data.items[].reflectRequestId`, Mileage의 `data.requestType`과 `data.results[].requestId`로 조회 대상을 찾습니다. 최초 기록에 연결된 다른 요청 번호(`firstSuccessionRequestId`·`firstReflectRequestId`·`linkedRequestId`)는 기존 조회 번호를 덮어쓰지 않고 `closure_review.first_request_ref`에 남깁니다. Rental의 `LINKED`는 저장 사실로, `REJECTED`와 `WITHDRAWN`은 최종 거절로 처리합니다. 탈퇴 후 `saved.userId`가 null이어도 번호로 저장 사실만 확인하고 탈퇴자의 정보를 복원하지 않습니다. Mileage는 중첩된 `stored`·`adjustment`의 최초 결과와 조회한 번호를 구분합니다. 계정 인수는 API-ACC-63을 따릅니다.

‘없음’은 Billing·Mileage의 `NOT_FOUND`와 Rental의 `NONE`입니다. 세 API의 응답 모양은 통일하지 않고 제공자 문서대로 각각 읽습니다. 조회 API에는 멱등 키가 없고 무응답이면 같은 조회를 다시 합니다.

| 확인 결과 | 종료 처리 |
|---|---|
| 저장·정정 확인 또는 Billing·Rental·Mileage 최종 거절 | 저장 또는 정정 사실만 기록합니다. 최종 거절은 사유와 함께 마감합니다. 파기한 원본을 복원하거나 회원별 대조 완료로 세지 않습니다. |
| Billing 조건 보류(`HELD`) | `holdReason`은 지역에 보존하고 승계 요청 번호만 목록에 담습니다. 종료 후 재심사하지 않습니다. 탈퇴 요청 번호를 요구하지 않습니다. 사유가 누락되면 불완전 응답으로 둡니다. |
| Billing 탈퇴 처리 중 미저장(`WITHDRAWING`) | 탈퇴 요청 번호(`withdrawalRequestId`)는 지역에서 대조하고 Tenant에는 승계 요청 번호만 제공합니다. 번호 누락은 불완전한 응답으로 구분합니다. 취소가 도착해도 재전송하지 않습니다. |
| 보류·처리 중·기록 없음·일부 번호 누락·무응답·상충 | 지자체·기관·서비스·업무·요청 번호·확인 시각과 사유를 구분합니다. Tenant가 [API-ITG-10 번호 목록 제안](#api-itg-10)에 따라 해당 번호로 API-BIL-25·API-RNT-45·API-MIL-14를 직접 다시 조회하고 마지막 결과를 증빙으로 남깁니다. 별도 인수 API는 없습니다. [공통 설계 10.1](../공통_설계문서.md#101-바로-묻거나-요청하는-것feign)에 따라 지역 Rental은 철거 전에 확인합니다. |
| 계정 등록 미확정 | 회원 자료를 다시 보내거나 등록 결과를 별도로 조회하지 않습니다. 아래 API-ACC-63으로 인수 여부만 확인합니다. |

**[API-ACC-63 미확정 계정 등록 인수](../account/Account_API명세서.md#api-acc-63)** · `POST /internal/account/migrations/handovers`. 지자체가 운영을 종료하면 종료 전에 보낸 계정 요청 중 결과가 미확정인 건만 인계합니다. 같은 지자체·기관·이관 번호에 속한 건만 묶습니다.

| 위치 | 필드 | 기준 |
|---|---|---|
| 헤더 | `X-Tenant-ID` | 원래 지자체 번호 3자리. 공통 내부 인증을 적용합니다. |
| 요청 | `legacyOrgId`, `migrationRef` | 기존 기관 식별값·이관 번호. 각각 최대 40자입니다. |
| 요청 | `items[]` | 1~100건입니다. 101건이면 100건과 1건으로 나누며 같은 번호를 중복해서 넣지 않습니다. |
| 요청 항목 | `accountRequestId`, `lastCheckedAt`, `unresolvedReason` | 원래 계정 요청 번호(최대 40자), 마지막 확인 시각(ISO 8601), 미확정 사유를 보냅니다. `NO_RESPONSE`는 응답 미확인, `HELD`는 보류 중 종료, `REF_MISMATCH`는 참조 불일치입니다. |
| 응답 `data.items[]` | `accountRequestId`, `isTakenOver`, `handoverRef`, `receivedAt` | Account가 인수 기록을 다시 읽은 결과입니다. 요청 번호가 맞고 `isTakenOver=true`이며 인수 참조 번호와 인수 시각이 유효해야 합니다. |
| 응답 `data.items[]` | `storedResult` | 인수 시점의 저장 결과는 `WAITING`· `CREATED`·`LINKED`·`HELD`·`REJECTED`·`CLOSED`·`NONE` 중 하나입니다. `NONE`은 계정 기록이 없다는 뜻입니다. 인수는 가능하며 등록 성공이나 회원 이관 완료로 집계하지 않습니다. |

- 순서와 관계없이 요청 번호로 대조합니다. 인수 여부·증빙·저장 결과를 모두 검증한 건만 지역 확인을 마감합니다. 요청하지 않은 번호는 반영하지 않습니다. 누락·상충·미인수·미확인 코드는 해당 번호만 `ITG_HANDOVER_PENDING`으로 남깁니다. 같은 회신을 다시 받아도 중복 마감하지 않습니다.
- **안내 대상 검증** · API-ACC-62의 응답이 유실됐더라도 인수 결과가 `CREATED` 또는 `LINKED`이고 원래 범위와 계정 요청 번호가 일치하면 미완료 항목을 대조해 안내 대상을 판단합니다. API-ACC-63은 `userId`를 반환하지 않습니다. 번호를 추정하거나 권리 저장을 재개하지 않습니다. 원천 참조가 충돌하면 해당 건의 안내 명단 검증을 보류합니다.
- 무응답이면 같은 인계 요청을 다시 보냅니다. 409 `ACC_TENANT_NOT_ENDED`는 종료 반영을 확인한 뒤 재시도합니다. 409 `ACC_MIGRATION_SCOPE_MISMATCH`는 지역·기관·이관 번호를 확인할 때까지 보류합니다. 어느 경우에도 API-ACC-62를 다시 호출하지 않습니다.
- API-ACC-63은 미확정 계정 인수 전용입니다. [Tenant의 증빙 조회](#api-itg-10)와 아래 안내 명단 전달은 서로 다른 절차입니다.

<a id="itg-notice-api" name="itg-notice-api"></a>

**[API-ACC-78 미완료 회원 안내 명단 접수](../account/Account_API명세서.md#api-acc-78)** · POST `/internal/account/migrations/guidance-lists` · F-ITG-11 → 중앙 Account F-ACC-23 P1

지자체 운영 종료가 실제 적용되면 Account에 연결된 계정 중 이용권·과거 대여·마일리지의 미전송·보류·미결 정정이 남은 대상을 추립니다. 항목이 여러 개여도 계정 요청 번호당 한 번만 포함합니다. 정정판이 최초 연결을 재사용하면 그 요청이 등록된 원래 범위에 넣습니다. 완료(사전 제외까지 대조 완료 포함)·미연결·완료 전 이전 거부와 철회·탈퇴 확정 건을 제외합니다. 명단에는 이름·전화번호·생년월일·회원번호·잔액·원천 파일을 넣지 않습니다.

| 구분 | 필드 | 전송·확인 기준 |
| --- | --- | --- |
| 헤더 | `X-Internal-Service`, `X-Internal-Token`, `X-Request-ID`, `X-Tenant-ID`, `Idempotency-Key` | integration, 내부 인증, 추적 번호, 원래 지자체, 해당 지역·범위·버전별 고정 키(1~80자) |
| 요청 | `endAppliedNo`, `legacyOrgId`, `migrationRef`, `listVersion` | 실제 종료 적용 번호와 명단 버전은 각각 1~9007199254740991 정수. 기관·이관 번호는 각각 1~40자 |
| 요청 | `totalCount`, `accountRequestIds[]` | 고유 건수는 음수 없는 10진 문자열. 번호는 각각 1~40자. 기관·이관별 **한 요청에 전량** 전송. 0건도 `"0"`과 빈 배열 |
| 응답 | `data.tenantId`, `data.endAppliedNo`, `data.legacyOrgId`, `data.migrationRef`, `data.listVersion` | 보낸 범위와 현재 최신 버전에 정확히 일치해야 함 |
| 응답 | `data.receivedCount`, `data.accountRequestIds[]`, `data.isVerified` | 받은 건수(10진 문자열), 연결을 확인한 번호 목록, 전체 검증 완료 여부. 받은 건수와 확인된 수를 구분 |

- **계정 명단 전용 버전** · `pendingLists[].listVersion`과 다릅니다. API-ACC-77·78의 필드와 검증 방식은 제공자 규격을 따릅니다. 중앙 Account는 인수 시점의 결과와 최신 안내 명단 검증 요약을 반환하고 Tenant가 업무별 요청 번호를 별도로 대조합니다.
- 최초 요청 전에 범위별로 버전·키·대상 집합을 고정합니다. 전송은 번호순으로 정렬하고 대조는 순서를 무시합니다. 요청·응답의 건수, 배열 길이와 고유 번호 수가 각각 같고 번호 집합도 동일하며 `isVerified=true`인 경우에만 지역 검증 시각을 기록합니다. `[A, B]`에 `[B, A]`는 통과하지만 `[A, A]`나 `[A, C]`는 실패합니다.
- 3초 무응답이나 일시 보류(200·false 포함)는 검증 대기로 유지하고 같은 멱등 키·버전·본문으로 재시도합니다. 200·true라도 누락·중복·범위 불일치가 있으면 보류하고 원인을 확인합니다. 확정 응답을 반복 수신해도 한 번만 처리합니다.
- 409 `ACC_TENANT_NOT_ENDED`는 종료 적용 확인 후 재시도하고, `ACC_MIGRATION_SCOPE_MISMATCH`는 지역·종료 번호·기관·이관을 재확인합니다. `ACC_GUIDANCE_CONFLICT`는 중복·건수·버전 충돌을 점검합니다. 같은 키에 다른 본문은 보내지 않습니다. 연결 지연·정정·완료 전 철회·탈퇴 확정으로 대상이 달라지거나 같은 버전이 충돌하면 기존 검증을 무효화하고 더 큰 버전·새 키로 전량 교체합니다. 이전 버전의 늦은 회신은 버립니다.
- 한 요청이 너무 크거나 전체를 받지 못하면 철거를 보류합니다. API-ACC-63의 100건, API-ACC-62의 500명 단위를 적용하거나 부분 명단을 각각 최종본으로 보내지 않습니다. [대량 분할과 파기 협의](#itg-bulk-plan) 전까지 단일 버전은 한 번에 전송합니다.
- 명단은 안내 대상 대조에만 씁니다. 개인 안내는 [API-ACC-21](../account/Account_API명세서.md#api-acc-21)의 최신 검증·본인 연결·기관 승인 여부 및 기한을 따릅니다. 보관 기한을 재전송이나 철거로 연장하지 않습니다. 인수·지급·이관 성공으로 처리하지 않습니다.

**재시도** · [부록 B.1](Integration_기능명세서.md#itg-handling-rules)에 따라 같은 호출 안에서 자동 재시도하지 않습니다. 일시 장애는 별도 작업으로 최초 시도 후 1초·5초·30초, 이후 5분 간격으로 총 10회 더 시도합니다. 저장 여부가 불명확해도 새 번호를 만들지 않습니다. 변경은 멱등 키를 가진 같은 요청만 다시 보냅니다. 읽기 실패·저장 실패·결과 조회 무응답을 각각 셉니다. 자산 처리 중 응답은 실패가 아니며 30초마다 조회합니다. 응답이 오면 연속 무응답 횟수를 초기화합니다. 단기 한도를 넘기면 F-ITG-15에서 ROOT에 장애별 한 번 알립니다. 자산은 진전 확인 전까지 쓰기를 멈추고 1시간마다 기존 결과만 확인합니다. 회원 권리는 활성·기한 등 전송 조건을 매번 확인하고 기한 안에는 응답이 없는 항목만 1시간 간격으로 같은 요청을 보냅니다. 기한 뒤에는 D-ITG-51·58의 파기 전 확인과 결과 조회 우선 규칙을 적용합니다. 운영 종료 후에는 미확정 결과 조회, 인계와 별도 안내 명단 전송만 허용하며 승인 기한을 확인합니다. 회원 등록·승계를 재개하지 않습니다.

<a id="itg-end-check"></a>

**API-ACC-97 운영 종료 후 이관 회원 연결·종료 상태 조회** · [Account #957 제안](https://github.com/MoDuTa/backend/issues/957) 기준입니다. 지역 Integration 전용 읽기 요청입니다. PASS 보류 외 가입 대기·가입 대기 뒤 불일치 보류는 Account에서 종료 전 이력을 구별할 수 있는지 확인한 뒤 적용합니다. 확인 전에는 해당 건을 닫지 않습니다.

- `POST /internal/account/migrations/end-status-queries`에 `X-Internal-Service: integration`, `X-Internal-Token`, `X-Request-ID`(UUIDv7), 호출 지역과 일치하는 `X-Tenant-ID`를 사용합니다. `Idempotency-Key` 없이 매번 최신 상태를 조회합니다.
- 기관·이관 번호와 각 계정 요청 번호는 각각 1~40자입니다. 실제 종료 적용 번호와 안내 명단 판은 각각 1~9007199254740991의 정수입니다. 같은 범위와 판에서 중복 없는 요청 번호를 1~100건씩 보냅니다. 이 상한은 신규 조회에만 적용합니다. 후보 0건이면 호출하지 않고 101건이면 100건과 1건으로 나눕니다.
- 200 응답의 `data.tenantId`, `legacyOrgId`, `migrationRef`, `endAppliedNo`, `listVersion`과 `items[].accountRequestId` 집합·건수를 모든 묶음에서 대조한 뒤 번호별 `status`를 적용합니다. 응답 순서에 의존하지 않습니다. 같은 원천·검사 판의 원 등록 A와 중복 요청 B도 제출한 번호별로 한 번씩 확인합니다.
- 400 `ACC_INVALID_REQUEST`는 형식·건수·중복을 수정합니다. 409 `ACC_TENANT_NOT_ENDED`는 종료 반영을 기다리고, `ACC_MIGRATION_SCOPE_MISMATCH`는 범위를 재확인합니다. `ACC_GUIDANCE_CONFLICT` 또는 판 교체 시 기존 묶음 결과를 모두 버리고 최신 명단 검증부터 다시 진행합니다. 상위 판이 미검증이면 구판으로 통과시키지 않습니다. 무응답·503 `ACC_TEMPORARY_UNAVAILABLE`은 같은 조건으로 재조회합니다.

- 최신 API-ACC-78 검증 후 `X-Tenant-ID`와 `legacyOrgId`, `migrationRef`, `endAppliedNo`, 안내 명단의 `listVersion`, `accountRequestIds[]`를 전달합니다. 조회 번호는 안내 명단과 별도로 지역에 남은 미연결 후보에서 고릅니다. 빈 명단도 조회할 후보가 있을 수 있습니다. 회원번호·개인정보는 주고받지 않습니다.
- `LINKED_BEFORE_END`이면 종료 전 연결을 인정하고 안내 대상을 다시 계산합니다. 지역 회원번호가 없어도 미완료 작업 등 기존 안내 조건을 충족하면 계정 요청 번호로 포함합니다. 회원번호는 추정하지 않습니다. 명단이 변경되면 새 키·상위 판으로 전량 제출하고 검증 후 새 판으로 다시 조회합니다. 권리를 새로 보내지 않습니다.
- `CLOSED_UNLINKED`는 Account가 과거 연결 이력과 원 등록·중복 요청을 대조해 미연결 종료를 확인한 결과입니다. 단순 `CLOSED`로 대체할 수 없습니다. 파기 직전 원천 잠금과 조건 재확인은 F-ITG-15를 따릅니다.
- `UNCONFIRMED`, 근거 부족, 응답 누락·중복, 요청 번호 집합·범위·판 불일치, 조회 실패 또는 양쪽 반영 전에는 파기·종료를 보류합니다. API-ITG-10은 409로 답합니다. API-ACC-77은 Tenant 전용이며 API-ACC-62·63·78도 기존 용도를 유지합니다.

### 3.5 작업 결과 분류

API-ITG-01·03·04의 errorClass에는 아래 분류 중 해당하는 값만 표시합니다. 작업 중복 무시와 대기·보류까지 포함한 분류이며 HTTP 거절 코드는 6장에서 구분합니다.

| 처리 경계 | 오류·처리 분류 |
| --- | --- |
| F-ITG-01 지자체 자산 파일 자동 접수 | ITG_INTAKE_DENIED, ITG_BUNDLE_INCOMPLETE, ITG_INPUT_BLOCKED, ITG_SUBMISSION_REPLAY |
| F-ITG-03 제출 파일 전체 검증 | ITG_INVALID_CSV, ITG_FILE_READ_FAILED, ITG_VALIDATION_WRITE_UNKNOWN |
| F-ITG-04 검증된 자산 반영과 결과 확정 | ITG_STATION_ROW_FAILED, ITG_DEVICE_KEY_CONFLICT, ITG_DEVICE_KEY_REVOKED, ITG_ASSET_REPLY_MISSING, ITG_ASSET_PAUSED, ITG_JOB_CONTENT_CONFLICT, ITG_ASSET_STALLED, ITG_JOB_REGION_MISMATCH |
| F-ITG-05 지자체 상태 변경 반영 | ITG_CHANGE_IGNORED, ITG_STATE_GAP, ITG_CLOSURE_PENDING |
| F-ITG-06 지자체별 자료 설정 자동 적용 | ITG_SOURCE_INVALID, ITG_MANIFEST_MISSING, ITG_SOURCE_VERSION_CONFLICT |
| F-ITG-07 기존 회원 자료 자동 수집 | ITG_COLLECTION_BLOCKED, ITG_MIGRATION_CONFLICT, ITG_MIGRATION_INCOMPLETE, ITG_TRADE_OPEN |
| F-ITG-08 기관별 자료 표준화와 임시 보관 | ITG_BUNDLE_MISMATCH, ITG_SCHEMA_INVALID, ITG_CLOSE_CHECK_FAILED, ITG_STAGING_INTERRUPTED |
| F-ITG-09 이관 대상 회원 계정 등록·연결 | ITG_ACCOUNT_DEFERRED, ITG_PHONE_INVALID, ITG_MEMBER_CONFLICT, ITG_RENTAL_MAPPING_UNKNOWN, ITG_ACCOUNT_REPLY_MISSING, ITG_PRECHECK_INCOMPLETE, ITG_MEMBER_CLOSE_REJECTED, ITG_NAME_MISMATCH, ITG_BIRTH_DATE_INVALID, ITG_BIRTH_DATE_MISMATCH, ITG_IDENTITY_INCOMPLETE, ITG_FIRST_LOGIN_MISMATCH |
| F-ITG-10 이용권·마일리지 승계와 대여 이력 저장 | ITG_TRANSFER_BLOCKED, ITG_TRANSFER_CONFLICT, ITG_TRANSFER_TIMEOUT, ITG_TERMS_UNSUPPORTED, ITG_RENTAL_COPY_PENDING, ITG_PASS_WITHDRAWAL_PENDING, ITG_PASS_OWNED_BY_OTHER, ITG_TRANSFER_RESULT_INVALID |
| F-ITG-11 종료 확정본과 회원별 승계 결과 대조 | ITG_COUNT_MISMATCH, ITG_RESULT_MISMATCH, ITG_COMPARISON_PENDING, ITG_PASS_WITHDRAWAL_PENDING, ITG_HANDOVER_PENDING, ITG_GUIDANCE_PENDING |
| F-ITG-13 공개 자료 자동 변환과 등록 파일 준비 | ITG_CONVERSION_BLOCKED, ITG_UNSAFE_INPUT, ITG_ASSET_MAPPING_INCOMPLETE, ITG_ESTIMATE_UNAVAILABLE |
| F-ITG-14 중단된 등록 작업의 결과 확인 | ITG_ASSET_UNRESOLVED, ITG_ASSET_RESULT_CONFLICT |
| F-ITG-15 미처리 작업 점검과 자동 복구 | ITG_STATE_UNAVAILABLE, ITG_REQUEST_UNRECOVERABLE, ITG_RECOVERY_STOPPED, ITG_RETRY_EXHAUSTED, ITG_WALLET_HELD |
| F-ITG-12 회원 이관 예외 확인과 정정 근거 등록 E4 | ITG_WALLET_HELD |
| F-ITG-16 기존 운영 정책·요금제·판매 상품 초안 전달 | 지역 내부의 COLLECTING·READY·RETRY·BLOCKED·RECEIVED로 추적합니다. 외부에 별도 등록 API나 오류 코드를 추가하지 않습니다. |

<a id="api-itg-11" name="api-itg-11"></a>

### 3.6 API-ITG-11 대여소 공개 자료 번호 조회

- GET `/internal/integration/station-numbers` · [F-ITG-04 검증된 자산 반영과 결과 확정](Integration_기능명세서.md#itg-station-numbers) · D-ITG-18·61
- 같은 지역 Prediction이 F-PRD-08 AI팀 자료 내보내기에서 하루 한 번, 대여소 사본의 변경 여부를 판단하기 전에 조회합니다. 10분 예측과 그 재시도에서는 호출하지 않습니다. AI 서버는 이 API를 호출하지 않습니다.
- 쿼리와 본문은 없습니다. 조회는 등록·변환을 실행하지 않고 지역 Integration에 저장한 결과만 읽습니다.

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
| --- | --- | --- | --- | --- | --- |
| header | X-Internal-Service | string | Y | 호출 서비스 | prediction |
| header | X-Internal-Token | string | Y | 내부 인증 | 해당 지역 prediction의 배포 토큰 |
| header | X-Tenant-ID | string | Y | 대상 지자체 | 001~999, 호출자와 수신 지역 일치 |
| header | X-Request-ID | string | Y | 추적 번호 | 최초 요청의 추적 번호 유지 |

**응답**

한 시점의 지역 전체 결과를 한 번에 반환합니다. `data.stations`는 `stationId` 오름차순 배열이며 대여소당 한 행입니다. 유효한 연결이 0건임을 확인하면 빈 배열을 반환합니다.

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
| --- | --- | --- | --- | --- |
| 200 | data.stations[].stationId | string | N | Station이 발급한 같은 지역의 대여소 번호 |
| 200 | data.stations[].stationNo | string | Y | [공개 자료 번호](Integration_원본매핑.md#itg-ai-station-no). 미확정이면 JSON `null` |
| 200 | data.stations[].sourceSystemId | string | Y | 대여소 등록에 쓴 원천의 시스템 코드. 원천을 특정할 수 없으면 두 원천 필드 모두 `null` |
| 200 | data.stations[].sourceStationId | string | Y | 해당 원천의 고정 번호 원문. 등록 CSV의 행 구분값과 다릅니다. |

```json
{
  "data": {
    "stations": [
      {
        "stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
        "stationNo": "102",
        "sourceSystemId": "SEOUL_SAMPLE",
        "sourceStationId": "ST-4"
      },
      {
        "stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632002",
        "stationNo": null,
        "sourceSystemId": "SEOUL_SAMPLE",
        "sourceStationId": "ST-8"
      }
    ]
  }
}
```

**전체 조회와 반영**

1. 조회 시작 시각을 한 번 정하고 같은 DB 스냅샷에서 [유효한 대여소 연결과 번호 근거](Integration_ERD.md#311-asset_identity)를 대조합니다. 시작 시각은 포함하고 종료 시각은 제외합니다. 등록 실패·미확정 행은 새 연결로 사용하지 않습니다.
2. 대여소마다 한 행에 네 필드를 모두 넣습니다. 원천이 여럿이면 [등록 근거](Integration_ERD.md#311-asset_identity)로 대여소 등록에 쓴 원천 한 건을 찾아 그 원천의 두 식별값과 정정까지 반영한 `stationNo`를 반환합니다. 과거 대여 이관용으로만 연결한 기관 번호는 후보에서 제외합니다.
   - [번호 정정](Integration_ERD.md#310-converted_field)은 `approved_at`과 `effective_at`이 모두 조회 시작 시각 이하일 때만 반영합니다. 가장 늦은 적용 시각의 후보가 여러 개면 같은 연결에서 `supersedes_field_id`로 대체된 근거를 제외합니다. 남은 후보가 여럿이면 번호를 비웁니다.
   - 등록 원천을 하나로 좁힐 수 없거나 같은 원천 시스템·고정 번호 쌍이 여러 대여소를 가리키면 관련 행의 원천 두 필드와 `stationNo`를 모두 `null`로 반환합니다.
   - 등록 원천이 분명해도 그 공개 자료 번호가 누락·미확정이거나 여러 대여소에 중복되면 관련 행의 `stationNo`만 `null`로 반환합니다. 다른 원천의 번호로 채우지 않습니다.
3. 유효한 `stationId` 집합과 응답이 일치해야 합니다. 일부만 읽었거나 전체임을 확인할 수 없으면 `503 ITG_UNAVAILABLE`로 응답합니다. 일부 결과나 빈 배열을 성공으로 반환하지 않습니다.
4. Prediction은 정상 응답 전체를 검증한 뒤 자기 지역 사본의 `stationId`로 대조합니다. `null`이거나 유효한 연결이 사라져 응답에 없는 대여소는 저장한 번호를 비우고 [기존 기준정보 CSV](../prediction/Prediction_API명세서.md#34-외부-연동-ai팀에-내보내는-파일)에 빈칸으로 내보냅니다. 번호만 바뀌어도 사본 변경에 포함합니다. 오류·무응답이거나 다른 지역의 번호, 중복된 `stationId`, 필수 필드 누락 등으로 응답이 잘못됐으면 번호를 갱신하지 않고 마지막 값을 유지합니다. 저장한 값이 없으면 빈칸입니다([#105](https://github.com/MoDuTa/backend/issues/105)).

**오류**

| HTTP | 코드 | 조건 | 기능 |
| --- | --- | --- | --- |
| 400 | ITG_INVALID_INPUT | 인증 외 필수 입력 누락·형식 오류 | F-ITG-04 번호 조회 |
| 401 | ITG_UNAUTHENTICATED_SERVICE | 내부 인증 누락·실패 | F-ITG-04 번호 조회 |
| 403 | ITG_CALLER_DENIED | prediction 외 서비스 또는 지역 불일치 | F-ITG-04 번호 조회 |
| 503 | ITG_UNAVAILABLE | 전체 조회 실패·대상 집합 불일치 | F-ITG-04 번호 조회 |

<a id="api-itg-12"></a>
### 3.7 API-ITG-12 자산 완료 목록 통지·재통지

`POST /internal/integration/asset-submissions` · 공통 내부 인증을 통과한 같은 지역 `integration` 자료 준비 작업만 호출한다. 게시자의 쓰기 권한과 수신자의 읽기 권한은 분리한다.

| 필수 JSON 필드 | 검증 기준 |
| --- | --- |
| tenantId | 배포 지역과 일치하는 문자열 |
| legacyOrgId, sourceVersion, bundleId | 각각 영문·숫자·붙임표·밑줄 1~40자 |
| kind | DATASET, BEACON, MAPPING 중 하나 |
| manifestKey | `{tenantId}/assets/{kind 소문자}/{legacyOrgId}/{sourceVersion}/{bundleId}/manifest.json`과 정확히 일치하는 상대 키 |
| manifestSha256 | 완료 목록 원문 바이트의 SHA-256 소문자 16진 64자 |
| expiresAt | 오프셋 포함 ISO 8601 시각. 목록의 만료 시각과 같은 순간 |

원문·인증 정보·임의 URL은 보내지 않는다. 신규 접수 전 목록과 파일 크기·확인값, 관할, 유효 기한, Tenant 상태, 승인 설정과 정정 근거를 확인한다. 지역 내 기관·종류·묶음·판을 한 번만 접수한다. 키와 목록 확인값, UTC 만료 시각의 조합을 최초 Tenant 판정 거절 시 거절 기록에, 접수 시 제출 기록에 저장한다. 거절된 같은 판의 재통지는 원문 확인값까지 일치해야 한다. 변경된 통지는 409로 거절하며 최초 거절 기록을 유지한다.

- 201은 신규 접수로 `{"data":{"submissionId":"…","created":true}}`를 반환한다. 200은 동일 통지의 기존 번호와 `created=false`를 반환한다. 두 응답 모두 수신 확인이다. 이미 확정된 동일 요청은 파일과 Tenant를 다시 읽지 않는다.
- 400은 잘못된 경로·확인값·목록·신규 접수 기한·승인 설정, 401은 인증 실패, 403은 호출 주체·관할 불일치, 409 ITG_NOTICE_CONFLICT는 같은 판의 내용 충돌이다.
- 등록 대기·운영 종료 등 명시적 등록 불가는 409 ITG_STATE_BLOCKED로 자동 재통지를 중지한다. 이후 허용이 확인된 유효 목록만 다시 알릴 수 있다. 저장소 장애는 503 ITG_UNAVAILABLE, Tenant 판정 실패는 503 ITG_STATE_UNAVAILABLE이다. 응답이 유실되거나 일시 장애가 발생하면 게시자가 유효한 같은 통지를 다시 보낸다. 대체·철회·만료·운영 종료 시 중단한다. 상태 점검만으로 제출하지 않는다.
- 로컬 검증은 `local` 또는 `test` 프로필의 `moduta.assets.notice-root` 아래 상대 키를 읽는다. 같은 묶음에 폴링 수신기를 병행하지 않는다. 읽기 어댑터가 없으면 신규 접수를 503으로 거절한다.

## 4. 보내는 이벤트

[공통 설계 10.2·10.3](../공통_설계문서.md)과 [Notification 5장](../notification/Notification_API명세서.md#5-받는-이벤트)의 F-NTF-03 알림 저장 및 전송을 따릅니다. 지역 업무·`alert_request`·`outbox_event`를 한 트랜잭션에 저장합니다. 공통 봉투의 occurredAt은 이벤트 발생 시각입니다. 재발행 시 최초 원인 번호·업무 시각·발송 기한을 유지합니다. Notification은 발신 서비스·종류·대상·원인이 같으면 한 번만 처리하고 payload.validUntil부터 신규 발송과 재시도를 중단합니다. 공통 아웃박스에는 별도 발송 기한 열을 두지 않습니다. 알림 장애로 원래 업무를 반복하지 않습니다. 본문에 회원번호·전화번호·금액·원본·인증 정보를 넣지 않습니다.

<a id="ev-itg-01" name="ev-itg-01"></a>

### 4.1 EV-ITG-01 원본 정정

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
| --- | --- | --- | --- | --- |
| {tenantId}.integration.source-correction-requested | causeId | 1 | F-ITG-15에서 F-ITG-02·12 원본 정정 필요를 최초 확인한 때. 대조값 불일치만으로는 발행하지 않음 | notification |

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
| --- | --- | --- | --- |
| alertType | string | Y | ITG_SOURCE_CORRECTION 원본 정정 |
| targetRoles | string[] | Y | `TENANT_MASTER` 한 역할. Account의 역할 코드 |
| targetTenantId | string | Y | 봉투와 같은 3자리 지자체 번호 |
| occurredAt | string | Y | 정정 필요를 기록한 업무 시각 |
| validUntil | string | Y | 최초 알림 요청 시각 + 24시간, 이 시각부터 신규 발송·재시도 중단 |
| priority | string | Y | NORMAL 보통 |
| causeId | string | Y | 최초 원인 번호 UUIDv7, 재발행 시 유지 |
| businessId | string | Y | 해당 예외 번호 UUIDv7 |
| params | object | Y | 본문 표시용 값 |
| params.errorClass | string | Y | 6장의 업무 오류 분류, 표시할 업무 번호는 businessId 사용 |

D-ITG-40에 따라 원본을 고쳐야 하는 예외에만 지자체·예외 번호별로 한 번 요청합니다. 단순 대기·정상 승계 대기·통신 장애·완료는 제외합니다. Notification이 해당 역할의 계정을 찾아 웹 알림함에 예외 번호와 분류만 표시합니다. 팝업·푸시는 없습니다. 24시간은 발송 기한입니다. 상세를 열 때 API-ITG-04에서 권한과 조치 상태를 다시 확인합니다.

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1632020",
  "eventType": "EV-ITG-01",
  "schemaVersion": 1,
  "occurredAt": "2026-12-18T10:30:00+09:00",
  "tenantId": "001",
  "payload": {
    "alertType": "ITG_SOURCE_CORRECTION",
    "targetRoles": [
      "TENANT_MASTER"
    ],
    "targetTenantId": "001",
    "occurredAt": "2026-12-18T10:30:00+09:00",
    "validUntil": "2026-12-19T10:30:00+09:00",
    "priority": "NORMAL",
    "causeId": "0193d4e7-1da0-7fa4-a501-f4c7b1632016",
    "businessId": "0193d4e7-1da0-7fa4-a501-f4c7b1632005",
    "params": {
      "errorClass": "ITG_PHONE_INVALID"
    }
  }
}
```

<a id="ev-com-01" name="ev-com-01"></a>

### 4.2 EV-COM-01 운영 경보 요청

D-ITG-51·58의 7일(안) 확인 불가와 30일(안) 후속 처리 만료도 기존 ITG_RETRY_EXHAUSTED를 사용합니다. errorClass는 각각 ITG_RETRY_EXHAUSTED·ITG_RECOVERY_STOPPED로 구분하며, 원천 회원 내부 번호(`origin_id`)·확인 시작점으로 고정한 원인 번호를 한 번만 생성합니다. 기존 alert_request·outbox_event에 함께 기록하고 새 이벤트를 선언하지 않습니다. 업무 번호에는 내부 원천 번호만 사용하며 ROOT에 기존 회원번호나 인적정보를 보내지 않습니다. 7일(안) 경보 뒤에는 파기를 유예하고 재확인합니다. 30일(안) 경보 뒤에는 이미 보낸 건 중 결과가 불분명한 항목만 조회합니다.

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
| --- | --- | --- | --- | --- |
| {tenantId}.integration.ops-alert-requested | causeId | 1 | F-ITG-04 E6·F-ITG-14 E1·F-ITG-15 E4 장애 기록 | notification |

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
| --- | --- | --- | --- |
| alertType | string | Y | ITG_ASSET_STALLED·ITG_RETRY_EXHAUSTED·ITG_ASSET_UNRESOLVED 중 하나 |
| target | string | Y | ROOT 전용 운영 채널 |
| occurredAt | string | Y | 장애 조건을 확인한 업무 시각 |
| validUntil | string | Y | 최초 알림 요청 시각 + 24시간, 이 시각부터 신규 발송·재시도 중단 |
| priority | string | Y | URGENT 긴급. 공통 설계 10.3의 `URGENT`·`NORMAL`·`BULK` 중 하나 |
| causeId | string | Y | 최초 원인 번호 UUIDv7, 재발행 시 유지 |
| businessId | string | Y | 해당 작업 번호 |
| params | object | Y | 본문 표시용 값 |
| params.errorClass | string | Y | 6장의 업무 오류 분류, 표시할 업무 번호는 businessId 사용 |

Integration은 ROOT 경보의 긴급도를 `URGENT`로, validUntil을 최초 요청 후 24시간으로 고정합니다. 재시도해도 연장하지 않습니다. D-ITG-36에 따라 1시간 처리 정체와 단기 복구 한도 초과는 종류별로 원래 지역·작업·단계·오류 분류가 같으면 한 번만 보냅니다. 해당 Station 또는 Bike의 철거 확인 뒤 보존 자료로도 자산 결과를 알 수 없을 때는 지역·작업·등록 단계만으로 묶습니다. 행 수와 오류 분류가 바뀌어도 원인 번호는 같습니다. 단순한 서버 장애나 조회 지연은 철거 경보 사유가 아닙니다. Integration도 함께 철거할 경우 마지막 대조와 발행을 인계하고 원인 번호와 발행 근거를 보존합니다. ROOT에 작업 번호·오류 분류만 표시하고 개인 알림함·권한을 만들지 않습니다.

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1632021",
  "eventType": "EV-COM-01",
  "schemaVersion": 1,
  "occurredAt": "2026-12-18T10:30:00+09:00",
  "tenantId": "001",
  "payload": {
    "alertType": "ITG_ASSET_STALLED",
    "target": "ROOT",
    "occurredAt": "2026-12-18T10:30:00+09:00",
    "validUntil": "2026-12-19T10:30:00+09:00",
    "priority": "URGENT",
    "causeId": "0193d4e7-1da0-7fa4-a501-f4c7b1632015",
    "businessId": "0193d4e7-1da0-7fa4-a501-f4c7b1632013",
    "params": {
      "errorClass": "ITG_ASSET_STALLED"
    }
  }
}
```

## 5. 받는 이벤트

컨슈머 그룹은 `integration-{tenantId}`(예시 `integration-001`)입니다. 자기 지역에 해당하는 자료만 처리하고 수신 근거와 후속 작업을 함께 저장합니다. 업무 키로 같은 이벤트의 재수신과 새 eventId로 온 같은 업무를 모두 걸러냅니다. 처리 실패 시 1초·5초·30초·이후 5분 간격으로 최대 10회 재시도하고 DLQ로 분리합니다. 필드 이름과 토픽은 발행자 문서 4장의 것이고 사용하는 값만 적었습니다.

<a id="itg-region-topics"></a>

**Account 이관 통지의 지역별 구독(안)** · [Account 발행안](../account/Account_API명세서.md#acc-region-topics) · [협의 사항](https://github.com/MoDuTa/backend/issues/91)

- EV-ACC-04·12·13·14는 아래 두 토픽의 `{tenantId}`에 자기 지자체 번호 세 자리(서울 `001`, 대전 `002`)를 넣어 구독합니다. 같은 토픽의 EV-ACC-12·13·14는 봉투의 `eventType`으로 구분합니다. EV-ACC-14는 회원번호 대신 계정 요청 번호를 키에 씁니다. EV-ACC-03 탈퇴 취소에는 이 규칙을 적용하지 않습니다.
- 최초 수신과 재처리 모두 원본 토픽의 지자체 번호, 봉투의 `tenantId`, 수신 서비스의 지자체 번호를 대조합니다. 하나라도 없거나 다르면 회원 조회·저장·파기 전에 중단합니다. 탈퇴로 닫힌 건은 늦게 온 등록 응답이나 첫 로그인·보류 변경 통지로 다시 열지 않습니다.
- 이 네 통지에 대해 지역 Integration은 자기 지역 원본만 읽고 자기 그룹의 재시도·실패 토픽만 만들어 사용합니다. 지역 재전송 계정에는 자기 지역의 실패 토픽 읽기, 대응하는 원본 쓰기, 재전송용 그룹 읽기만 허용합니다. 토픽 이름을 하나씩 지정합니다. 두 계정 모두 다른 지역이나 지자체 번호가 없는 기존 이관 통지 토픽을 읽을 수 없어야 합니다.
- 놓친 탈퇴 확정은 토픽 보관 기간(10일)이 지나면 별도 조회로 복구할 수 없습니다. [이관 실행계획 3장](Integration_이관실행계획.md#itg-region-check)에 따라 시험 회원 준비와 운영 이관을 구분합니다.
  - **시험 회원 준비** · 운영 DB·토픽·인증 정보와 격리된 시험 환경에서는 [Account 시험 절차](../account/Account_API명세서.md#acc-region-topics)에 필요한 가상 회원을 API-ACC-61로 사전 검사하고 API-ACC-62로 등록할 수 있습니다. 서울(`001`)과 대전(`002`)의 최초 활성 적용 확정(EV-TNT-02)을 반영한 뒤 네 통지를 각각 다른 가상 회원으로 시험합니다.
  - **운영 이관** · 배포 대상 Account 두 Pod 각각의 실제 발행, 서울·대전 양방향의 자기 지역 구독·재전송 성공, 타 지역 접근 및 기존 공용 이관 토픽 읽기 차단을 모두 확인해야 합니다. 시험 통지를 운영 데이터 처리와 권리 전송에서 격리할 수 없거나 확인이 끝나지 않으면 자동 복구를 포함해 운영 회원의 API-ACC-61·62 요청은 각각 0건입니다.

| 이벤트·원본 링크 | 발행 서비스 | 사용하는 필드 | 중복·순서 판정 | 처리 기능·누락 복구 |
|---|---|---|---|---|
| [EV-TNT-02 지자체 상태 변경](../tenant/Tenant_API명세서.md#ev-tnt-02) · 토픽 `central.tenant.status-changed`, 키 `tenantId` | 중앙 tenant | `tenantId`, `changeType`(`SCHEDULE` 예정 등록·`REPLACE` 교체·`CANCEL` 취소·`APPLY` 적용 확정), `changeNo`, `previousAppliedNo`, `appliedNo`, `operationStatus`, `flags`, `appliedAt`, `endedAt`, `closedReservationNo`, `reservation.reservationNo`·`targetStatus`·`flags`·`effectiveAt` | 지역별로 예정은 더 큰 `changeNo`만, 현재 상태는 `APPLY`의 더 큰 `appliedNo`만 따로 수용합니다. 다음 예정보다 늦게 온 `APPLY`도 현재 상태와 후속 작업에는 반영합니다. `SCHEDULE`·`REPLACE`·`CANCEL` 모두 예약 한 건을 `reservation`으로 통째로 바꾸며(null이면 비움) 실제 전환과 후속 작업은 `APPLY`의 `appliedNo`별 한 번입니다. `closedReservationNo`가 사본의 예약 번호와 같은지는 반영 조건이 아니며 불일치는 기록만 합니다(D-ITG-44). | F-ITG-05 지자체 상태 변경 반영. 최초 누락·순서 모순(`APPLY`의 `previousAppliedNo`가 사본의 현재 적용 번호와 다름)과 하루 한 번 F-ITG-15 미처리 작업 점검과 자동 복구에서 API-TNT-29로 `latestChangeNo`·`appliedNo` 두 번호를 비교합니다. 실제 적용 시각(`appliedAt`)으로 복구하고 종료한 번호를 다시 열지 않습니다. 운영 종료(`ENDED`) 적용 확정이면 첫 로그인 대기와 가입 대기 뒤 불일치 보류·미연결 PASS 보류 중 권리 미전송 건을 닫습니다. 회원번호 없는 대기·보류는 Account의 요청별 미연결 종료 확인과 최신 명단 검증 후 원천을 잠그고 재확인할 때까지 파기와 종료를 보류합니다. 이 중 연결이 확인된 회원만 파기 전에 안내 명단에 넣습니다(D-ITG-55). |
| [EV-ACC-03 탈퇴 취소](../account/Account_API명세서.md#ev-acc-03) · 토픽 `central.account.withdrawal-canceled`, 키 `userId` | 중앙 account | `userId`, `withdrawalRequestId`. 취소 시각은 이벤트 봉투의 `occurredAt`을 사용. 봉투의 `tenantId`는 null이라 회원번호로 자기 지역 건을 찾음 | 회원·탈퇴 번호·통지 종류별 한 번. 다시 올 때는 새 `eventId`에 같은 payload입니다. 취소가 먼저 오면 보관하고 전송 시도 순번으로 늦은 거절을 구분합니다. | F-ITG-10 이용권·마일리지 승계와 대여 이력 저장, F-ITG-15 미처리 작업 점검과 자동 복구. 같은 회원·현재 탈퇴 요청(API-BIL-24의 `withdrawalRequestId`)으로 거절된 미저장 이용권만 대조합니다. 통지 누락은 보류 후 원 이벤트를 복구합니다. |
| [EV-ACC-12 이관 회원 첫 로그인 완료(안)](../account/Account_API명세서.md#ev-acc-12) · 지역 토픽 `central.account.first-login-completed-region-{tenantId}`(안), 키 `tenantId` + `userId` | 중앙 account | `userId`, `completedAt`(가입·PASS 확인 후 연결, 종전 정상 전환 또는 인수 확정 시각), `accountRequestIds[]`(자기 지역의 계정 요청 번호 목록), `previousUserId`(안, 선택. 번호 변경으로 넘겨받은 건에만 오는 닫힌 계정의 회원번호). 봉투의 `tenantId`가 자기 지역인 건만 처리합니다. | `eventId` 또는 회원번호와 계정 요청 번호로 거릅니다. 가입 대기·PASS 보류의 최초 연결은 자기 지역 요청과 원천을 대조해 `previousUserId`가 null이고 회원번호가 비어 있는 열린 가입 대기·PASS 보류 건에만 번호를 채웁니다. 가입 대기 뒤 불일치로 보류된 건은 제외합니다. 이미 확정한 다른 번호를 덮어쓰지 않습니다. 종전 계정은 `accountRequestIds[]`가 자기 지역의 계정 요청이고 그 원천의 `user_id`가 `userId`와 같을 때, 첫 로그인 대기인 행만 조건을 걸어 바꾸므로 한 번만 반영합니다. `previousUserId`가 있으면 `user_id`가 `previousUserId`와 같고 첫 로그인 대기인 행만 `user_id`를 `userId`로 바꾸고 대기를 풉니다(D-ITG-54). 이미 `userId`로 바뀐 행은 그대로 둡니다. 맞지 않으면 반영하지 않고 `ITG_FIRST_LOGIN_MISMATCH`로 남깁니다. 탈퇴 확정·종료 요청·보관 기한 만료·운영 종료로 닫힌 건에는 반영하지 않습니다. | F-ITG-09 이관 대상 회원 계정 등록·연결(P1). 완료 시각과 수신 시각을 구분합니다. 가입 당시 원천 확인 장애가 복구돼 연결된 경우 `completedAt`은 가입 확정 시각입니다. `ACTIVE`이며 기한 조건(D-ITG-58)을 충족할 때만 F-ITG-10으로 넘깁니다. 일반 누락은 [본인 이관 진행 조회](#api-itg-07) 때 API-ACC-94·62로 복구합니다. 미연결 가입 대기는 [분할 대조](#itg-signup-hold)에서도 확인합니다. |
| [EV-ACC-13 이관 건 보류 변경(안)](../account/Account_API명세서.md#ev-acc-13) · 지역 토픽 `central.account.first-login-completed-region-{tenantId}`(안, EV-ACC-12와 같은 토픽), 키 `tenantId` + `userId` | 중앙 account | `userId`, `accountRequestIds[]`(자기 지역의 계정 요청 번호 목록), `changeType`(`HELD` 보류 전환·재전송·`RELEASED` 정정 후 해제), `holdReason`(`NAME_MISMATCH`·`BIRTH_DATE_MISMATCH` 또는 종전 `PHONE_INVALID`), `changedAt`. 이름·전화번호·생년월일은 없습니다. 봉투의 `eventType`으로 EV-ACC-12와 구분하고 `tenantId`가 자기 지역인 건만 처리합니다. | 첫 로그인 부분 불일치와 종전 번호 보류를 다룹니다. 중복 번호에 따른 가입·변경·복구 거절로는 발행하지 않습니다. `accountRequestIds[]`가 자기 지역의 계정 요청이고 그 원천의 `user_id`가 `userId`와 같으며 첫 로그인 대기인 행만 대상입니다. 재전송 때도 원래 `changedAt`을 유지합니다. `changedAt`이 `member_origin.account_hold_changed_at`보다 늦을 때만 조건을 걸어 반영하므로 같은 통지와 늦게 온 이전 통지는 버립니다. 맞지 않으면 반영하지 않고 `ITG_FIRST_LOGIN_MISMATCH`로 남깁니다. 닫힌 건과 첫 로그인을 마친 건에는 반영하지 않습니다. | F-ITG-09 이관 대상 회원 계정 등록·연결(P1-6, E2). `HELD`면 `holdReason`을 자기 사유로 대응시켜(앞에 `ITG_`를 붙임) 등록 결과가 `CREATED`이든 `LINKED`이든 권리 자료 전송을 막고 해당 회원을 현재 등록 수에서 빼 `memberResult.heldCount`에만 셉니다. `RELEASED`면 같은 사유의 보류만 풀고 새 묶음 키와 기존 요청 번호·내용으로 API-ACC-62를 재확인합니다. 원천과 현재 소유자가 같고 대기가 거짓이면 개시 뒤 전송합니다. 종전 번호 정정 건은 첫 로그인을 기다립니다. 누락은 같은 계정 요청의 API-ACC-62 재확인 응답(`HELD`)으로 복구하며 주기 작업은 두지 않습니다(D-ITG-57). |
| [EV-ACC-14 가입 대기 건 불일치 보류(안)](../account/Account_API명세서.md#ev-acc-14) · 지역 토픽 `central.account.first-login-completed-region-{tenantId}`(안), 키 `{tenantId}:{accountRequestId}` | 중앙 account | `accountRequestId` 한 건, `holdReason`(`NAME_MISMATCH`·`BIRTH_DATE_MISMATCH`, 둘 다 다르면 이름 우선), `heldAt`(봉투의 `occurredAt`과 동일). 회원번호·인적정보는 없습니다. | 토픽·봉투·수신 지역이 같고 키의 지자체 번호와 계정 요청 번호가 봉투·본문과 일치할 때만 처리합니다. 같은 `eventId` 재전송과 같은 지역·요청의 중복은 한 번만 반영합니다. 이미 연결·종료된 건은 변경하지 않으며 늦은 `WAITING`으로 보류를 풀지 않습니다. | F-ITG-09 이관 대상 회원 계정 등록·연결(P2). 원천 확인 장애 자체에는 발행하지 않습니다. 최초 `WAITING` 뒤 불일치가 확정된 미연결 건만 보류하고 본인 조회와 권리 전송에서 제외합니다. F-ITG-12에서 보류로 한 번 집계하고 등록 응답 전 도착·누락은 F-ITG-15에서 [API-ACC-62로 재확인](#itg-signup-hold)합니다. |
| [EV-ACC-04 탈퇴 확정](../account/Account_API명세서.md#ev-acc-04) · 지역 토픽 `central.account.withdrawal-confirmed-region-{tenantId}`(안), 키 `userId` | 중앙 account | `userId`, `withdrawalRequestId`, `confirmedAt`(최초 확정 시각), `accountRequestIds[]`(자기 지역의 계정 요청 번호 목록). 봉투의 `tenantId`가 자기 지역인 건만 처리합니다. 이관 정보가 없는 공통 토픽 `central.account.withdrawal-confirmed`는 읽지 않습니다. Account가 지자체마다 한 건씩 보냅니다(D-ITG-45). | `tenantId`가 없거나 다른 지역이면 회원 대조·저장·파기 전에 중단합니다. 같은 탈퇴 요청의 확정은 한 번만 처리하고 취소·늦은 성공보다 우선합니다. | F-ITG-09 이관 대상 회원 계정 등록·연결과 F-ITG-15 미처리 작업 점검과 자동 복구에서 미처리·예약을 종료하고 임시 자료를 파기합니다. 회원번호를 받기 전이어도 `accountRequestIds[]`와 자기 지역의 계정 등록 요청 번호가 일치하는 미처리 건을 닫습니다. 재처리와 계정 응답·후속 전송 직전 종료 기록을 대조합니다. |

- 취소가 Billing보다 먼저 도착해 같은 탈퇴 번호로 다시 거절되면 같은 반영 요청 번호와 본문으로 3장의 간격을 적용합니다. 단기 10회 뒤 시간당 한 번으로 늦추되 응답이 있는 거절은 무응답 경보로 세지 않습니다. 새 탈퇴 번호가 오면 이전 예약을 풀고 새 취소를 기다립니다. 마일리지와 계정 일시 보류를 이 통지로 재전송하지 않습니다.
- 확정이 계정 응답보다 먼저 오면 대조에 필요한 최소 기록만 유지합니다. 회원을 추측해 다른 자료를 지우지 않습니다. 뒤늦게 연결이 확인되면 종료를 우선하고 저장된 권리의 소멸은 담당 서비스에 맡깁니다. DLQ 복구 전 취소나 확정을 임의로 만들지 않습니다.

## 6. 오류 코드 전체

### 6.1 HTTP 거절과 재시도

오류의 API별 조건은 각 요청 표 아래에 있습니다. 예외 번호가 없는 인증·형식·조회 실패는 기능의 입력·제공 범위 또는 공통 규격 2·3·6장을 연결했습니다. 이전 결과 반환이나 확인 중 상태는 오류 봉투로 바꾸지 않습니다.

| 코드 | HTTP | 시민·호출자 안내 | API·예외 | 재시도 |
| --- | --- | --- | --- | --- |
| ITG_INVALID_INPUT | 400 | 요청 항목의 형식과 필수값을 확인해 주세요. | API-ITG-01 (F-ITG-02 입력)<br>API-ITG-02·API-ITG-03 (F-ITG-12 입력)<br>API-ITG-04·API-ITG-05 (F-ITG-02 입력 / F-ITG-12 입력)<br>API-ITG-06 (F-ITG-02 E3 / F-ITG-12 E3)<br>API-ITG-07 (F-ITG-09 별도 조회 1·4)<br>API-ITG-08 (F-ITG-08 제공 범위)<br>API-ITG-10 (F-ITG-11 철거 전 확인)<br>API-ITG-11 (F-ITG-04 번호 조회)<br>API-ITG-09 (F-ITG-02 입력 / F-ITG-12 입력)<br>API-ITG-12 (F-ITG-01)<br>API-ITG-13·API-ITG-14 (F-ITG-14) | 형식 수정 |
| ITG_INVALID_CURSOR | 400 | 목록을 처음부터 다시 조회해 주세요. | API-ITG-01 (F-ITG-02 입력)<br>API-ITG-03 (F-ITG-12 입력)<br>API-ITG-05 (F-ITG-02 입력 / F-ITG-12 입력)<br>API-ITG-07 (F-ITG-09 별도 조회 1·4)<br>API-ITG-09 (F-ITG-02 입력 / F-ITG-12 입력)<br>API-ITG-14 (F-ITG-14) | 첫 페이지 조회 |
| ITG_FORBIDDEN | 403 | 이 지역의 자료를 볼 권한이 없습니다. | API-ITG-01 (F-ITG-02 E1)<br>API-ITG-02·API-ITG-03 (F-ITG-12 E1)<br>API-ITG-04·API-ITG-05·API-ITG-06 (F-ITG-02 E1 / F-ITG-12 E1)<br>API-ITG-07 (F-ITG-09 별도 조회 1·4)<br>API-ITG-09 (F-ITG-02 E1 / F-ITG-12 E1)<br>API-ITG-13·API-ITG-14 (F-ITG-14) | 소속·역할 확인 |
| ITG_NOT_FOUND | 404 | 확인할 수 있는 자료가 없습니다. | API-ITG-01 (F-ITG-02 E1)<br>API-ITG-02·API-ITG-03 (F-ITG-12 E1)<br>API-ITG-04·API-ITG-05·API-ITG-06 (F-ITG-02 E1 / F-ITG-12 E1)<br>API-ITG-13 (F-ITG-14) | 번호와 범위 확인 |
| ITG_AMBIGUOUS_BUNDLE | 409 | 묶음을 한 건으로 지정해 주세요. | API-ITG-01 (F-ITG-02 입력)<br>API-ITG-02·API-ITG-03 (F-ITG-12 입력) | 기관·버전 등 추가 지정 |
| ITG_UNAVAILABLE | 503 | 현재 처리 결과를 확인할 수 없습니다. | API-ITG-01 (F-ITG-02 A1)<br>API-ITG-02·API-ITG-03 (F-ITG-12 A1)<br>API-ITG-04·API-ITG-05 (F-ITG-02 A1 / F-ITG-12 A1)<br>API-ITG-06 (F-ITG-02 E3 / F-ITG-12 E3)<br>API-ITG-07 (F-ITG-09 별도 조회 4)<br>API-ITG-08 (F-ITG-08 제공 범위)<br>API-ITG-10 (F-ITG-11 철거 전 확인)<br>API-ITG-11 (F-ITG-04 번호 조회)<br>API-ITG-09 (F-ITG-02 A1 / F-ITG-12 A1)<br>API-ITG-12 (F-ITG-01)<br>API-ITG-14 (F-ITG-14) | 조회 재시도, 등록은 같은 키·내용 유지 |
| ITG_NOTICE_CONFLICT | 409 | 같은 판의 통지 내용이 다릅니다. | API-ITG-12 (F-ITG-01) | 같은 판의 내용 충돌 시 자동 재통지하지 않음 |
| ITG_STATE_BLOCKED | 409 | 현재 지자체 상태에서는 이 업무를 처리할 수 없습니다. | API-ITG-02·API-ITG-03·API-ITG-04·API-ITG-05 (F-ITG-12 E1 · S1 E2)<br>API-ITG-06 (F-ITG-02 E3 / F-ITG-12 E1 · S1 E2)<br>API-ITG-09 (F-ITG-12 E1 · S1 E2)<br>API-ITG-12 (F-ITG-01)<br>API-ITG-14 (F-ITG-14) | 허용 여부 재확인 |
| ITG_STATE_UNAVAILABLE | 503 | 지자체 상태를 확인하지 못했습니다. | API-ITG-02·API-ITG-03·API-ITG-04·API-ITG-05 (F-ITG-12 E1 · S1 E1)<br>API-ITG-06 (F-ITG-02 E3 / F-ITG-12 E1 · S1 E1)<br>API-ITG-09 (F-ITG-12 E1 · S1 E1)<br>API-ITG-12 (F-ITG-01) | 상태 복구 후 다시 요청 |
| ITG_EVIDENCE_INVALID | 400 | 이 예외와 관련된 유효한 근거를 지정해 주세요. | API-ITG-06 (F-ITG-02 E3 / F-ITG-12 E3) | 오류를 고친 새 요청 |
| ITG_ACTION_BLOCKED | 409 | 현재 정정 근거를 받을 수 없는 상태입니다. | API-ITG-06 (F-ITG-02 E2 / F-ITG-12 E2·E3·E4)<br>API-ITG-13 (F-ITG-14) | 최신 상태와 다음 처리 시각 확인 |
| ITG_KEY_CONFLICT | 409 | 같은 요청 키로 다른 내용을 제출할 수 없습니다. | API-ITG-06 (F-ITG-02 E3 / F-ITG-12 E3) | 기존 요청 확인 |
| ITG_NO_ACTIVE_LINK | 404 | 조회 가능한 이관 내역이 없습니다. 기존 기관 공고에서 문의처를 확인해 주세요. | API-ITG-07 (F-ITG-09 별도 조회 3) | 연결 지역 확인 |
| ITG_REGION_CLOSED | 409 | 지역 이관 조회가 종료되었습니다. 기존 기관 공고를 확인해 주세요. | API-ITG-07 (F-ITG-09 별도 조회 4) | 지역 재조회 중단 |
| ITG_UNAUTHENTICATED_SERVICE | 401 | 내부 서비스 인증을 확인해 주세요. | API-ITG-08 (F-ITG-08 제공 범위)<br>API-ITG-10 (F-ITG-11 철거 전 확인)<br>API-ITG-11 (F-ITG-04 번호 조회)<br>API-ITG-12 (F-ITG-01) | 인증 정보 점검 |
| ITG_CALLER_DENIED | 403 | 호출 주체 또는 대상 지자체가 올바르지 않습니다. | API-ITG-08 (F-ITG-08 제공 범위)<br>API-ITG-10 (F-ITG-11 철거 전 확인)<br>API-ITG-11 (F-ITG-04 번호 조회)<br>API-ITG-12 (F-ITG-01) | 호출 권한·주소 점검 |
| ITG_TENANT_NOT_ENDED | 409 | 운영 종료가 아직 적용되지 않았습니다. | API-ITG-10 (F-ITG-11 E6) | 종료 반영 확인 후 재조회 |
| ITG_MIGRATION_SCOPE_MISMATCH | 409 | 종료 번호와 이관 범위를 확인해 주세요. | API-ITG-10 (F-ITG-11 E6) | 전환 보류 후 원래 범위 재확인 |
| ITG_MEMBER_RECONCILIATION_PENDING | 409 | 회원별 종료 대조가 끝나지 않았습니다. | API-ITG-10 (F-ITG-11 E6) | 경로 전환·철거 보류 후 재조회 |

```json
{
  "code": "ITG_STATE_UNAVAILABLE",
  "message": "지자체 상태를 확인하지 못했습니다.",
  "requestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632022"
}
```

### 6.2 자동 처리와 이벤트 예외

아래는 작업 기록에 남기는 분류입니다. HTTP 응답이 없는 처리와 동일 입력을 무시하는 경우도 포함합니다. F-ITG-02 E1·E2·E3, F-ITG-12 E1·E2·E3·E4는 2장의 조회·조치와 위 표를 따릅니다. S1 E1은 번호·권한과 원본 응답을 검사하고, S1 E2는 현재 작업 허용 여부를 판정합니다.

| 코드 | 발생 조건 | 기능·예외 | 처리·재시도 |
| --- | --- | --- | --- |
| ITG_INTAKE_DENIED | 신규 접수 상태·소속 불일치 또는 확인 실패. API-ITG-04에는 이 공통 분류만 표시하며 notice_reason은 내부 점검 전용 | F-ITG-01 E1 | 제출 번호나 재시도 예약을 만들지 않고 사유만 보존합니다. 장애 해소 후 유효한 완료 목록 재통지를 새로 판정합니다. |
| ITG_BUNDLE_INCOMPLETE | 누락·추가·변환 불일치 또는 미완성 | F-ITG-01 E2 | 누락을 재확인하고 내용 오류만 정정 대상으로 둡니다. |
| ITG_INPUT_BLOCKED | 자산 파일 용량 초과 또는 발급 번호 대기 | F-ITG-01 E3 | 해당 파일을 표시합니다. 번호가 필요한 지점만 기다립니다. |
| ITG_SUBMISSION_REPLAY | 동일 통지 또는 같은 판의 내용 충돌 | F-ITG-01 E4 | 동일 입력은 최초 번호를 유지합니다. 충돌은 거절하고 정정판은 이미 성공한 행을 제외합니다. |
| ITG_INVALID_CSV | 인코딩·열·값·중복 오류 | F-ITG-03 E1 | 파일·행·열·사유를 기록합니다. 인코딩·헤더 오류는 해당 파일 행 검사를 생략합니다. 제출 전체를 실패로 끝내고 정정판을 기다립니다. |
| ITG_FILE_READ_FAILED | 일시적인 읽기 장애 | F-ITG-03 E2 | 같은 제출·입력을 재시도합니다. 한도 후 검증 실패로 두고 장애 해소와 미저장 확인 후 같은 판을 복구합니다. |
| ITG_VALIDATION_WRITE_UNKNOWN | 검증 결과·상태 저장 실패 또는 응답 유실 | F-ITG-03 E3 | 제출을 먼저 확인합니다. 반영 대기 이상은 유지하고 미저장만 재시도합니다. 한도 후 미저장 확정은 검증 실패, 불명은 추가 접수 차단입니다. |
| ITG_STATION_ROW_FAILED | 기존 대여소 충돌·행정 코드 변경·비콘 등록 또는 설치 실패 | F-ITG-04 E1 | 성공 행은 유지합니다. 마지막 비콘 교체가 불가능하면 해당 지점 전체 실패입니다. 대여소 결과 확정 뒤 자전거를 진행하고 실패가 남으면 제출을 보류합니다. |
| ITG_DEVICE_KEY_REVOKED | Bike가 분실·탈취로 영구 차단한 공개키 | F-ITG-04 E2 | 같은 키의 재개를 중단하고 새 공개키로 고친 미등록 행만 정정본에서 검증합니다. |
| ITG_DEVICE_KEY_CONFLICT | 사용 중이거나 아직 다시 쓸 수 없는 공개키 | F-ITG-04 E2 | 해당 행만 실패입니다. 성공한 행을 유지하고 원인이 해소된 미등록 행만 재개합니다. |
| ITG_ASSET_REPLY_MISSING | 접수·결과 응답 누락 | F-ITG-04 E3 | 기존 작업을 확인합니다. 미도착 묶음 또는 유실된 재개 요청만 허용 조건에서 다시 보냅니다. |
| ITG_ASSET_PAUSED | 등록 불가 또는 상태 확인 불가 | F-ITG-04 E4 | 다음 묶음·자전거 단계·재전송을 보류합니다. 허용 회복 뒤 남은 행만 이어가고 실제 종료 시 결과만 확인합니다. |
| ITG_JOB_CONTENT_CONFLICT | 기존 작업·단계의 내용 변경 | F-ITG-04 E5 | 원래 결과를 보존하고 변경 내용의 반복 전송을 중단합니다. |
| ITG_ASSET_STALLED | 처리 중 완료 행 수가 1시간 정체 | F-ITG-04 E6 | 반영 중 상태와 조회를 유지하고 ROOT에 한 번 알립니다. |
| ITG_JOB_REGION_MISMATCH | 작업과 접수 지역 불일치 | F-ITG-04 E7 | 추가 등록·재개를 막고 원래 지역만 기존 결과를 확인합니다. |
| ITG_CHANGE_IGNORED | 타 지역·중복·과거 상태 변경 | F-ITG-05 E1 | 무시합니다. 종료 번호를 다시 열지 않습니다. |
| ITG_STATE_GAP | 사본 누락·역전·재시작 불일치 | F-ITG-05 E2 | 최신 원본으로 실제 상태와 남은 예정만 복구합니다. 원본이 더 오래됐으면 유지하고 조회 실패 시 종료를 추정하지 않습니다. |
| ITG_CLOSURE_PENDING | 종료 전 전송 결과 불명 | F-ITG-05 E3 | 자산은 F-ITG-14, 회원은 F-ITG-11로 분리합니다. 쓰기 재실행은 금지합니다. |
| ITG_SOURCE_INVALID | 지원하지 않는 설정값·출처 미등록·승인 판 미확인·지역 간 기관과 시스템 조합의 충돌·재참여 코드 불일치 | F-ITG-06 E1 | 해당 원천의 작업을 보류하고 승인 목록과 설정을 정정합니다. 다른 기관을 선택하지 않습니다. |
| ITG_MANIFEST_MISSING | 완료 목록 누락·읽기 실패·자료 종류 누락 | F-ITG-06 E2 | 대상 없음으로 처리하지 않고 기존 점검에서 다시 확인합니다. |
| ITG_SOURCE_VERSION_CONFLICT | 같은 판 변경·형식 변경, 회원 이관 파일 번호 누락·형식 오류·중복 | F-ITG-06 E3 | 원본 변경은 정정판과 대응표로만 받습니다. 동일 입력은 진행 상태를 유지하고 F-ITG-01 E1 재통지만 새로 판단합니다. |
| ITG_COLLECTION_BLOCKED | 운영 중지·지역 불일치·만료·비승인 개인정보 | F-ITG-07 E1 | 운영 중지는 회원 작업만 대기합니다. 나머지는 수집하지 않습니다. |
| ITG_MIGRATION_CONFLICT | 동일 판 내용 변경 | F-ITG-07 E2 | 정정은 이전 이관 번호·승인한 정정 사유 참조를 남긴 새 판만 검사합니다. 기존 지갑의 최초 내역 번호를 유지합니다. |
| ITG_MIGRATION_INCOMPLETE | 일부 파일 누락·통신 장애 | F-ITG-07 E3 | 같은 판으로 복구합니다. 부분 변환과 기존 임시 자료 삭제를 금지합니다. |
| ITG_TRADE_OPEN | 종료 근거 누락·마감 불일치·미완료 거래 | F-ITG-07 E4 | 준비본을 유지하고 해당 기관의 완전한 종료 확정본을 기다립니다. |
| ITG_BUNDLE_MISMATCH | 건수·내용·지역 또는 기관의 승인 범위와 계정 자료 불일치 | F-ITG-08 E1 | 묶음을 격리합니다. 일시 누락은 재수집하고 타 지역 혼입은 정정까지 보류합니다. |
| ITG_SCHEMA_INVALID | 필수 열 누락·미상 코드·단위·날짜 오류 | F-ITG-08 E2 | 파일 결함은 기관 검증을 보류합니다. 개별 이용 시간 오류는 이용권만, 회원 참조 값 오류는 회원만 보류합니다. |
| ITG_CLOSE_CHECK_FAILED | 거래 미마감·전체 대조 차이 또는 특정 행 오류 | F-ITG-08 E3 | 전체 불일치는 기관을 보류합니다. 합계가 맞으면 음수 지갑·시각 역전·중복·소유자 충돌 등 오류 건만 보류합니다. 반납 없이 종결된 사실이 확인된 건은 오류가 아닙니다. |
| ITG_STAGING_INTERRUPTED | 임시 저장 중단 | F-ITG-08 E4 | 단계의 완료 여부 확인 후 기한 내 같은 입력으로만 재검사합니다. 일부 행만 다음 단계로 넘기지 않습니다. |
| ITG_PASS_REQUIRED | 전화번호 단독 제공 | F-ITG-09 | 고객센터 확인 전에는 자동 연결·전송하지 않습니다. |
| ITG_ACCOUNT_DEFERRED | 등록 단계에서 탈퇴 중 또는 자료 접근·조건 확인 불가 | F-ITG-09 E1 | 기동 시와 5분마다 해당 회원만 같은 요청으로 확인합니다. 최초 `WAITING` 뒤 원천 확인 장애는 [분할 대조](#itg-signup-hold)를 따릅니다. 무응답과 구별하고 종료 시 예약 취소·자료 파기합니다. |
| ITG_PHONE_INVALID | 전화번호 값 누락·형식·길이 오류, 또는 종전 정책에서 등록 뒤 이미 보류된 첫 로그인 전 계정 | F-ITG-09 E2 | 해당 회원을 보류합니다. 정정 후 기관 전체를 재검사합니다. 등록 요청 전이라면 최초 번호를, 미등록이 확인된 변경 건은 이전 요청을 참조한 새 번호를 씁니다. 종전 등록 건의 정정은 직전 성공 요청을 참조합니다. |
| ITG_MEMBER_CONFLICT | 전화번호 중복·소유자·원천 참조·요청 내용·대조값 충돌 | F-ITG-09 E3 | 후속 저장을 막습니다. 사유를 해소한 미등록 회원만 재개합니다. 대조값 불일치만으로 정정 알림을 보내지 않습니다. |
| ITG_RENTAL_MAPPING_UNKNOWN | 기관 내 대여 번호 중복·길이 초과·지역 불일치·당시 자산 불명·종결 후 반납 여부 불명·반납 기록의 대여소 누락·종료 사유 또는 금액·단위 오류 | F-ITG-09 E4 | 해당 이력만 보류하고 정정·대응 근거를 다시 확인합니다. |
| ITG_ACCOUNT_REPLY_MISSING | 응답 또는 LINKED·종전 CREATED 회원번호 누락 | F-ITG-09 E5 | 후속 저장을 막고 누락 회원만 동일 요청으로 복구합니다. 운영 종료 후 인계로 전환합니다. |
| ITG_PRECHECK_INCOMPLETE | 기관 전체 검사 누락·실패·이전 판 응답 | F-ITG-09 E6 | 해당 기관만 전송을 보류하고 유효한 버전을 다시 검사합니다. |
| ITG_MEMBER_CLOSE_REJECTED | 종료 요청이 `REF_MISMATCH`·`NOT_FOUND`로 거절됨 | F-ITG-09 A2 | 다시 보내지 않고 등록 기록과 원천 회원 참조를 대조합니다. 해소 전에는 준비 완료를 답하지 않습니다. |
| ITG_NAME_MISMATCH | 같은 전화번호의 계정과 이름이 다름 | F-ITG-09 E3·P2 | 해당 회원만 보류하고 자동 재전송하지 않습니다. 지자체 MASTER가 원본 위치로 기존 기관에 확인합니다. |
| ITG_BIRTH_DATE_INVALID | 생년월일 형식·날짜 오류(안) | F-ITG-09 E2 | 기관 정정 후 다시 검사합니다. |
| ITG_BIRTH_DATE_MISMATCH | 생년월일 불일치(안) | F-ITG-09 E3·P2 | 불일치한 건만 보류합니다. |
| ITG_IDENTITY_INCOMPLETE | 기존 정상 계정의 생년월일 누락(안) | F-ITG-09 E3 | 회원의 프로필 보완을 기다립니다. |
| ITG_FIRST_LOGIN_MISMATCH | 첫 로그인 완료 통지의 회원번호·계정 요청 번호가 등록 기록과 다름 | F-ITG-09 E8 | 완료를 반영하지 않고 권리 자료를 보내지 않습니다. 본인 조회 때의 재확인 결과로만 이어 갑니다. |
| ITG_TRANSFER_BLOCKED | 전송 조건 불충족 또는 소유자 불일치 | F-ITG-10 E1 | 준비·중지는 대기합니다. 원천 회원 불일치는 해당 회원만 보류하고 종료 조건은 우선 적용합니다. |
| ITG_TRANSFER_CONFLICT | 요청·원본·소유자 충돌, 금액·필드 오류, 과거 판·동일 판 충돌 | F-ITG-10 E2 | 자동 재전송을 중단합니다. 원본·소유자·내용이 같은 저장 건만 최초 결과로 대조합니다. |
| ITG_PASS_OWNED_BY_OTHER | 다른 회원에게 이미 승계돼 저장하지 않은 이용권 | F-ITG-10 E2 | 자동 재전송하지 않습니다. 정정본에서 같은 항목이 제외되면 회원 완료를 막지 않습니다. |
| ITG_TRANSFER_TIMEOUT | 항목별 무응답 | F-ITG-10 E3 | 해당 항목만 동일 요청으로 복구하고 운영 종료 뒤에는 결과만 조회합니다. |
| ITG_TERMS_UNSUPPORTED | 이용권 조건 미지원·환산 기준 누락 | F-ITG-10 E4 | 해당 항목만 보류합니다. 저장 번호와 만료 미발급 응답은 정상 대조합니다. |
| ITG_RENTAL_COPY_PENDING | 지역 Rental 자산 사본 누락 | F-ITG-10 E5 | 정확한 매핑이면 같은 요청으로 재판정합니다. 매핑 오류는 미저장과 정정 근거를 확인한 뒤에만 새 번호를 사용합니다. |
| ITG_PASS_WITHDRAWAL_PENDING | 탈퇴 처리 중 미저장 거절 | F-ITG-10 E6 | 현재 탈퇴 번호의 취소만 기다립니다. 번호 누락은 연동 오류로 보류합니다. |
| ITG_TRANSFER_RESULT_INVALID | 탈퇴 확정 뒤 거절 또는 성공 필수값 누락·충돌 | F-ITG-10 E7 | 확정 뒤 미저장 거절은 최종입니다. 늦은 성공은 이력만 유지합니다. 필수값 오류는 해당 항목만 보류하고 무응답으로 재시도하지 않습니다. |
| ITG_COUNT_MISMATCH | 전체 건수·성공 번호 불일치 | F-ITG-11 E1 | 해당 항목을 남기고 완료를 보류합니다. |
| ITG_RESULT_MISMATCH | 회원·자산·금액·단위·최초 결과 불일치 | F-ITG-11 E2 | 해당 항목만 보류합니다. 새 번호로 지급하지 않습니다. |
| ITG_COMPARISON_PENDING | 저장 응답 없음 | F-ITG-11 E3 | 0원·이력 없음으로 채우지 않습니다. 활성 시만 동일 요청을 재전송하고 종료 뒤 조회로 전환합니다. |
| ITG_PASS_WITHDRAWAL_PENDING | 탈퇴 처리 중 미저장 | F-ITG-11 E4 | 저장 번호 없이 탈퇴 번호를 기록합니다. 운영 중에는 취소 후 같은 원본을 대조하고 탈퇴 확정 시 처리 종료합니다. 지역 운영 종료 후에는 취소가 와도 재요청 없이 인계합니다. |
| ITG_HANDOVER_PENDING | 철거 또는 중앙 인수 확인 누락 | F-ITG-11 E5 | 인수 증빙이 빠진 번호는 마감하지 않습니다. 지역 철거 시 조회를 멈춥니다. 인수 전 도착한 일치 결과는 해당 번호의 근거만 갱신합니다. |
| ITG_GUIDANCE_PENDING | 안내 명단 누락·중복·충돌 또는 검증 미완료 | F-ITG-11 E6 | 최신 명단이 검증될 때까지 경로 전환과 철거를 보류합니다. |
| ITG_CONVERSION_BLOCKED | 허용 상태 불명·타 지역 혼입 | F-ITG-13 E1 | 해당 자료 전체의 변환을 중단합니다. |
| ITG_UNSAFE_INPUT | 비승인 형식·개인 자료·해석 불가 항목 | F-ITG-13 E2 | 등록 파일을 만들지 않습니다. 항목과 사유만 기록합니다. |
| ITG_ASSET_MAPPING_INCOMPLETE | 대응 누락·중복·필수값 오류·행 수 차이 | F-ITG-13 E3 | 보완 필요로 남기고 근거 보완 후 처음부터 검사합니다. 임의로 행을 삭제하지 않습니다. |
| ITG_ESTIMATE_UNAVAILABLE | 시작 재고 누락·기간 중복·음수 | F-ITG-13 E4 | 추정 불가로 표시합니다. 0으로 바꾸지 않고 대여소 기본 검사는 계속합니다. |
| ITG_ASSET_UNRESOLVED | 무응답·진행 중·행 누락·순번 또는 근거 부족 | F-ITG-14 E1 | 해당 행만 다시 확인합니다. 철거가 확인되면 조회를 멈추고 보존 자료로도 모르는 건만 ROOT에 단계별로 한 번 알립니다. |
| ITG_ASSET_RESULT_CONFLICT | 대상 불일치·초과 순번·발급 번호 또는 미등록 결과 모순 | F-ITG-14 E2 | 기존 기록을 유지하고 충돌 범위만 확인 대상으로 분리합니다. 반복 조회와 완료 전환을 멈춥니다. |
| ITG_STATE_UNAVAILABLE | Tenant 확인 실패 | F-ITG-15 E1 | 신규 접수와 관리자 조치는 거절합니다. 기존 자동 쓰기는 보류하고 보낸 자산 결과 확인은 계속합니다. |
| ITG_REQUEST_UNRECOVERABLE | 원래 번호·본문 복원 불가 | F-ITG-15 E2 | 새 번호를 만들지 않습니다. 파기한 자료를 다시 읽지 않습니다. |
| ITG_RECOVERY_STOPPED | 내용·소유자 충돌 또는 전송 자격 소멸 | F-ITG-15 E3 | 충돌은 근거 확인까지 보류합니다. 철회 정정본은 미전송 자료 파기·처리 종료입니다. 기관 승인 철회·탈퇴 확정·참여 종료 시 전송을 멈춥니다. 보관 기한에는 D-ITG-51·58을 적용합니다. |
| ITG_RETRY_EXHAUSTED | 단기 복구 한도 소진 | F-ITG-15 E4 | ROOT에 원인별 한 번 알립니다. 3장의 장기 간격과 자산·회원별 복구 조건을 적용합니다. |
| ITG_WALLET_HELD | 정정 감액에 쓸 이관 가용 잔액 부족 | F-ITG-15 E5 | 가용액과 결제 보류액을 구분합니다. 실제 반영 판은 유지합니다. 최신 보류만 같은 번호·내용으로 재심사하고 재보류 시 새 근거를 기다립니다. |

**자료 수령·법적 전제** · 거부 마감 전에는 가상 자료로 형식만 확인하고 실제 준비본은 마감 뒤 거부자를 제외해 받습니다. 영업양도 해당 여부·사전 등록 근거·통지 방식과 3년 보관 가정의 실제 적용, 준비본 수령 가능일·정정본 전달 기한·기관 접수 종료 뒤 철회 접수처는 실자료 수령 전에 확인합니다.

## 7. 미정

[기능명세서 5.2](Integration_기능명세서.md#itg-unresolved)의 협의 항목입니다. 탈퇴 확정의 지역 토픽과 API-ACC-63 계정 인수 경로·회신은 [공통 설계 10.4](../공통_설계문서.md#104-따로-모여-정할-것)에 따릅니다. 계정 인수의 사유 3종·저장 결과 6종·요청당 1~100건은 Account와 합의했습니다. [Tenant F-TNT-12](../tenant/Tenant_기능명세서.md#f-tnt-12--정리-확인)에 따라 인계 확인 전에는 철거하지 않습니다.

| 질문 | 영향받는 API·이벤트 | 협의 대상 | 확정 시점 |
|---|---|---|---|
| [API-ITG-11](#api-itg-11)의 호출과 사본 갱신, CSV 적용 시각을 첫 등록·예측 재시도와 어떻게 맞출까? | F-ITG-04·13 · F-PRD-08 · [#105](https://github.com/MoDuTa/backend/issues/105) | Prediction·AI팀 | 첫 연동 시험 전 |
| 정책 자료의 기관별 열·단위·코드와 미제공 증빙 양식은? | F-ITG-06·16 · API-POL-20 | 기존 기관·Policy | 실자료 연동 전 |
| 회원·공개·정책 자료의 완료 목록은 어떻게 전달하고 수신을 확인합니까? [#915](https://github.com/MoDuTa/backend/issues/915) | F-ITG-06 · [이관 원본 게시와 조회](#itg-s3-input) | 자료 준비 담당·Integration | 해당 자료 연동 전 |
| 게시자의 자산 목록 재통지 간격, 미완료 회원 자료의 최장 기한과 파기 요청 전달 방식은 어떻게 정합니까? | F-ITG-01·06·07·15 · [원본 보관·파기 기준](Integration_기능명세서.md#itg-migration-s3) | 자료 준비 담당·인프라·Account·기관·개인정보 담당 | 실자료 적용 전 |
| 정정과 두 점검이 겹칠 때 차수 비교를 추가할까? [공통 설계 10.1](../공통_설계문서.md#101-바로-묻거나-요청하는-것feign)의 정책 초안 전달안도 함께 확정합니다. | API-ITG-08 · API-POL-17·20 | Tenant·Policy·공통 설계 | 활성화 시험 전 |
| 철회 접수 뒤 정정본 제공 기한과 기존 기관 접수 종료 뒤 첫 로그인 전 철회 접수 창구·본인 확인·전달 절차는? | F-ITG-09~12·15 · REVOKED 정정본, 반영분 유지·미전송분 파기·처리 종료는 확정 | 기존 기관·Account·Billing·Rental·Mileage·기획 | 실회원 자료 제공 전 |
| [대량 처리](#itg-bulk-plan) 시 전체를 검증할 분할 규격과 상한, 인프라 최종 확인 기록 방식은? | API-ITG-10 · API-ACC-77·78 · F-TNT-12 | Tenant·Account·인프라 | 철거 전 부하 시험 전 |
| [안내 명단 보존·파기](#itg-bulk-plan) 기한과 승인 범위, 기한 경과 뒤 대체 증빙은? | F-ITG-11 · API-ACC-21·78 | Account·Tenant·기관·개인정보 담당 | 실자료 연동 전 |
| API-ITG-10의 기관·이관·업무별 목록과 버전 규격, 조회당 100건 상한과 증빙 보존 기한·접근 범위는? | F-ITG-11 · F-TNT-12 · API-BIL-25·API-RNT-45·API-MIL-14 | Tenant·해당 서비스·인프라 | 철거 전 인계 시험 전 |
| `ROSTER_ONLY`·`REGISTERING`(안)의 사유 값 이름과 응답 순서를 어떻게 맞출까? 제출·수락 조건은 D-TNT-54를 따릅니다. | API-ITG-08 · API-TNT-05·21 | Tenant | 활성화 시험 전 |
| [시험 통지 격리와 지역별 검증](Integration_이관실행계획.md#itg-region-check)을 마쳤습니까? 배포 대상 Account 두 Pod의 [지역별 두 토픽](#itg-region-topics) 실제 발행, 서울·대전의 구독·재전송 성공과 타 지역·기존 공용 토픽 접근 차단을 확인합니다. | EV-ACC-04·12·13·14 · API-ACC-61·62 | Account·인프라 | 운영 회원 사전 검사 전 |
| 번호 인수 시 EV-ACC-12에 담는 `previousUserId`(안)의 명칭은? | EV-ACC-12 · API-ITG-07 | Account | 실자료 연동 전 |
| 기한 뒤 30일(안) 동안 기존 요청 번호의 조회와 미저장 확인 후 재전송을 지원하는가? | D-ITG-58 · API-BIL-24·25 · API-RNT-44·45 · API-MIL-12~14 | Billing·Rental·Mileage | 이관 연동 시험 전 |
| 30일(안) 뒤 미전송·미저장 확정·결과 미확정별 최종 판정 주체, 종료 사유와 파기 기한은 무엇인가? | D-ITG-58 · 기능명세서 5.2 | 기존 기관·지자체·개인정보 담당·Billing·Rental·Mileage | 실제 회원 자료 수령 전 |
| 빠진 회원 사유 목록의 파일 형식과 정정본의 대조 절차는? | API-ACC-93 · F-ITG-08·09 | 기존 기관 | 실회원 자료 제공 전 |
| 탈퇴 확정 통지를 자기 지역에서만 읽고 재처리하도록 접근 권한을 어떻게 제한할까? 봉투의 지자체 번호 검사는 수신 후 처리 기준입니다. | EV-ACC-04 · F-ITG-09·15 | Account·인프라 | 실자료 연동 전 |
| Station·Bike와 Integration이 함께 철거될 때 마지막 자산 대조와 미발행 경보를 누가 인수하고 어떤 근거로 확인하는가? | F-ITG-14, EV-COM-01 · F-TNT-12 | Tenant·인프라·운영 | 지역 철거 절차 확정 전 |

<a id="itg-bulk-plan" name="itg-bulk-plan"></a>

### 7.1 대량 처리와 명단 파기 협의안

| 항목 | 현재 기준 | 추가로 합의할 내용 |
| --- | --- | --- |
| 증빙 조회 | [API-ITG-10](#api-itg-10)과 API-ACC-77 모두 한 종료 건 전량 조회 | 실측상 분할이 필요하면 조회별 기준 시점을 고정하고 마지막 묶음까지 확인합니다. 중간에 기준이 달라지면 양쪽 모두 처음부터 다시 조회합니다. |
| 명단 전송 | API-ACC-78은 기관·이관·버전별 전량 교체 | 전량 전송이 어려우면 같은 버전의 전체 건수·전체 묶음 수·묶음 순번·묶음별 멱등 키를 사용하고, 누락·중복 없이 모든 번호가 맞을 때만 한 번에 반영하는 안입니다. 묶음당 건수·바이트 상한은 전송 시험 후 합의합니다. 현재 요청에 분할 필드를 추가하지 않습니다. |
| 보존·파기 | 원본은 즉시 파기하고 번호 명단과 인수 증빙은 분리합니다. 기한·권한을 확인할 수 없으면 개인 안내를 차단합니다. | 지역의 안내 번호는 최종 대조와 인계 확인 직후, 중앙의 안내용 연결은 보관 기한 만료 시 파기하는 안입니다. 양쪽 모두 허용 기한을 넘기지 않으며 완료 전 이전 거부·철회와 탈퇴 확정 시 해당 번호를 즉시 제외합니다. 기한이 먼저 끝나면 근거를 임의 연장하거나 빈 명단으로 바꾸지 않고 철거를 보류합니다. 대체 증빙과 비식별 검증 기록의 보존 기한은 별도 협의합니다. |

## 부록. 후속 작업과 검증

| 대상 | 담당과 확인 기준 |
|---|---|
| F-ITG-06~09 · 마감 명단·확정본 대상 확인 | 기존 기관이 뺀 이전 거부·철회·탈퇴 회원이 각 판의 행과 집계에 없는지, 마감 회원 수 − 기관이 제외한 수 = 그 판의 행 수인지, 종료 확정본에서 빠진 회원이 사유 목록과 같은지 확인합니다. 같은 지역 두 기관의 확정본 검증이 동시에 시작돼도 기관별로 따로 판정합니다. 승인 목록에 없는 기관의 확정본은 검증하지 않습니다. |
| API-ACC-61·62 · 계정 등록 | 가입 대기·고객센터 확인·기존 계정 연결과 종전 생성 이력을 시험합니다. 입력 오류로 보류한 회원과 확정본 뒤 이전 거부·철회가 확인된 회원이 사전 검사 자료와 등록 요청에 포함된 건수는 0이어야 합니다. 대상 501명 중 1번째와 501번째 회원의 전화번호가 겹치면 2명 모두 보류하고 499명만 등록합니다. 같은 번호·다른 이름은 `ITG_NAME_MISMATCH`로 그 회원만 보류합니다. |
| API-ACC-62 · 일일 대조의 묶음 경계 | 같은 지역·그룹에서 원래 등록의 공통 필드 6개가 모두 같은 500명은 한 번, 501명은 500명과 1명으로 나눠 같은 날 두 번 확인합니다. 여섯 필드 중 하나만 다른 경우도 각각 별도 묶음이어야 합니다. 각 묶음의 키는 다르고 같은 묶음의 통신 재시도는 키와 본문이 같습니다. 누락 그룹 보충 중에도 정기 대조 동시 호출은 지역별 Pod 2개 합산 최대 1건입니다. |
| API-ACC-62 · 가입 대기 중 장애 지속·복구 | 한 묶음에 `WAITING`·`HELD / SOURCE_UNAVAILABLE`·`LINKED`·불일치가 섞이면 대기와 장애 건만 다음 대조에 남습니다. 전체 503과 회원별 장애를 구분합니다. 복구 뒤 EV-ACC-12·14와 응답의 순서가 달라도 회원별 연결 또는 보류는 한 번만 반영합니다. API-ACC-94 호출과 신규 등록은 0건입니다. |
| API-ACC-93 · EV-ACC-12 · 종료 요청과 첫 로그인 | 마감 명단으로 등록한 뒤 종료 확정본에서 빠진 회원을 등록 때의 계정 요청 번호와 이관 번호로 닫고 같은 요청을 다시 보내 같은 결과를 확인합니다. 서비스 개시 전과 첫 로그인 대기 중에는 권리 요청이 0건이어야 합니다. 같은 EV-ACC-12를 두 번 받아도 권리 요청은 항목마다 한 건입니다. 같은 지역에 두 기관의 대기 건이 있으면 API-ACC-94는 한 번 호출하고 기존 내역과 겹치는 번호는 한 번만 확인합니다. API-ACC-62는 기관·이관 번호·판이 다른 건을 분리하고, 같은 범위의 501건은 500건과 1건으로 나눠 서로 다른 키로 보내는지 확인합니다. 개시 뒤 철회와 첫 로그인 경합에서는 먼저 확정된 결과를 유지하고 신규 권리 전송을 차단합니다. |
| EV-ACC-14 · 가입 대기 건 불일치 보류 | 회원번호 없이 한 요청만 보류합니다. 등록 응답 전 도착·통지 누락 때 API-ACC-94에 없어도 기존 요청과 새 키로 API-ACC-62를 확인합니다. 중복 통지·늦은 `WAITING`·다른 지역의 통지는 추가 변경 0건, 보류 건의 본인 조회 노출과 권리 전송은 0건입니다. |
| F-ITG-12 · 정정판과 이전 거부·철회 | 기존 기관이 거부 기록과 대조해 이전 거부자를 정정판에서 제외했는지 제출 단계에서 확인합니다. 거부하지 않은 누락 회원 한 명을 등록하고 같은 판을 재통지해 중복 저장 0건을 확인합니다. 마감 명단 전 거부, 마감 명단 뒤 거래 마감 전 거부·철회, 진행 중 이전 거부·철회, 완료 후 탈퇴를 나눠 각각 명단 미포함·종료 요청·미전송 자료 파기·처리 종료·기존 탈퇴 처리를 확인합니다. |
| API-ITG-07 본인 이관 진행 조회 | Account·앱은 API-ACC-21(F-ACC-08 시민 내 정보 조회)의 지역 안내부터 선택 지역 진입까지 시험합니다. `false`와 빈 배열, 같은 지역에 연결된 두 기관, 종료 안내만 남은 경우를 나눠 확인합니다. 만료 미발급 이용권은 대조 완료 뒤에도 `EXPIRED`와 원래 만료 시각이 함께 보이는지 확인합니다. 조회 기한과 조기 종료를 적용하고, F-ACC-23 안내안은 기관 승인 범위·기한과 대상 누락·중복 여부를 검증합니다. |
| API-RNT-44·API-MIL-12·13 원본 규격 | 반납 완료 건만 전송합니다. D-RNT-166에 따라 기존 번호 1~80자와 승인된 원화 코드 KRW만 사용합니다. 지갑은 POINT만 받으며 원금과 정정액에 같은 단위를 적용합니다. 초과·미확인 건은 보류합니다. |
| API-BIL-25·API-RNT-45·API-MIL-14 저장 결과 조회 | 세 서비스의 수신 상한은 요청 종류마다 100개(안)입니다. 호출 전 번호를 나누고 Tenant의 재조회 증빙을 확인합니다. API-ITG-10의 계정 요청 목록과 구분합니다. API-ACC-63의 100건 상한은 확정입니다. |
| EV-COM-01 운영 경보 요청 | Notification과 운영 담당은 `URGENT`와 최초 요청 후 24시간 기한을 시험합니다. 인프라의 서버·통신 장애와 등록 결과 미확정을 구분하고 같은 업무 경보만 중복에서 제외합니다. 지역 Integration이 살아 있는 동안 지자체·작업·단계별 원인 번호와 발행 여부를 대조합니다. |
| F-ITG-01·06·07·11·14 자료 접근과 인계 | 인프라와 운영 담당은 실자료 접근 전 지역별 S3 위치·접근 주체·파기 절차를 점검합니다. 자산 작업 증빙과 회원 인계 자료의 보존 기간과 확인 담당을 나눠 기록합니다. |
| [API-ITG-11](#api-itg-11) 대여소 공개 자료 번호 조회 | Prediction과 함께 번호만 바뀐 날, 등록 원천과 과거 대여용 원천이 함께 있는 경우, 기등록·신규 혼합 자료, 번호 중복, 유효한 연결 0건, 전체 조회 실패를 구분해 사본과 CSV를 검증합니다. 다른 지역 호출과 잘못된 응답이 사본을 바꾸지 않는지 확인합니다. |
| API-ITG-01~10 및 EV-ITG-01 | 기획·기존 기관은 전환 공고, 거래 마감과 최종 자료, 직접 등록 자산의 증빙, 회원 자료 범위·보관 상한과 문의처·복구 기한을 확인합니다. Mileage와 지갑 단위·소멸 조건·정정판 순서를 검증합니다. 요구 ID는 기획 문서가 갱신될 때 연결합니다. 실자료 승인 전에는 가상 자료로 시험합니다. |
