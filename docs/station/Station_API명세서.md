# 대여소(Station) 서비스 API 명세서

> **지도·검색, 대여소와 비콘 관리, 재고 표시와 사본 대조**
>
> 외부 API 10개 · 내부 API 8개 · 발행 이벤트 3개 · 수신 이벤트 4개

- 담당 · 최환우 · 작성일 2026-12-18 · 설계안
- 기준 · [Station 기능명세서](Station_기능명세서.md) 0.6·부록 B.4 · [Station ERD](Station_ERD.md) · [SQL](Station_ERD.sql) · 기준 커밋 `df53bff` 기반 검토본
- 적용 · [공통 API·DB 규격](../공통_API·DB규격.md) 1~6·8~10장과 [공통 설계](../공통_설계문서.md) 6~8·10장. 경로는 Gateway가 외부 요청에서 `/api`를 뗀 뒤의 서비스 경로다. 내부 호출은 지역 Station으로 직접 보낸다.
- 이 문서에서 정한 구현 기준은 경로·필드명·응답 코드, 대여소 번호의 일련부, 지도 분할·페이지 방식, 멱등 키 구성과 예시다. 상대 서비스가 제공하는 값은 원본에 연결했다.

[API 목록](#1-api-목록) · [외부 API](#2-외부-api) · [내부 API](#3-내부-api) · [보내는 이벤트](#4-보내는-이벤트) · [받는 이벤트](#5-받는-이벤트) · [오류 코드 전체](#6-오류-코드-전체) · [미정](#7-미정) · [후속 작업과 검증](#부록-후속-작업과-검증)

## 1. API 목록

번호를 누르면 해당 API의 요청·응답과 예외로 이동한다.

| 번호 | 메서드 | 경로 | 호출자 | 기능 | 멱등 키 |
| --- | --- | --- | --- | --- | --- |
| [API-STN-01](#api-stn-01) | GET | `/station/maps` | 시민·비로그인 | F-STN-01 시민 지도에서 대여소 찾기<br>지도 범위 조회 | 없음 |
| [API-STN-02](#api-stn-02) | GET | `/station/searches` | 시민·비로그인 | F-STN-01 시민 지도에서 대여소 찾기<br>이름 검색 | 없음 |
| [API-STN-03](#api-stn-03) | GET | `/station/stations/{stationId}` | 시민·배송기사·비로그인 | F-STN-01 시민 지도에서 대여소 찾기<br>공개 대여소 상세 | 없음 |
| [API-STN-04](#api-stn-04) | GET | `/admin/station/stations` | 지자체 MASTER·GENERAL | F-STN-02 관리자 대여소 조회와 정보·운영 상태 변경<br>관리 대여소 목록 | 없음 |
| [API-STN-05](#api-stn-05) | GET | `/admin/station/stations/{stationId}` | 지자체 MASTER·GENERAL | F-STN-02 관리자 대여소 조회와 정보·운영 상태 변경<br>관리 대여소 상세 | 없음 |
| [API-STN-06](#api-stn-06) | PATCH | `/admin/station/stations/{stationId}` | 지자체 MASTER·GENERAL(긴급 중지는 관할 MASTER만) | F-STN-02 관리자 대여소 조회와 정보·운영 상태 변경<br>정보 또는 운영 상태 변경 | expectedStationVersion 대조 |
| [API-STN-07](#api-stn-07) | POST | `/admin/station/stations` | 지자체 MASTER·GENERAL | F-STN-03 관리자 대여소 신규 등록<br>대여소 한 곳 등록 | Idempotency-Key |
| [API-STN-08](#api-stn-08) | GET | `/admin/station/beacon-installations` | 관할 F-STN-04 권한자 | F-STN-04 대여소 비콘 관리<br>대여소별 비콘 설치와 열린 점검 목록 | 없음 |
| [API-STN-09](#api-stn-09) | GET | `/admin/station/stations/{stationId}/beacon-installations` | 관할 F-STN-04 권한자 | F-STN-04 대여소 비콘 관리<br>한 곳의 설치 현황과 점검 확인 | 없음 |
| [API-STN-10](#api-stn-10) | POST | `/admin/station/inspections/{inspectionId}/closures` | 관할 F-STN-04 권한자 | F-STN-04 대여소 비콘 관리<br>점검 결과 기록과 종료 | 점검 번호·열림 상태 |
| [API-STN-11](#api-stn-11) | POST | `/internal/station/import-jobs/{jobId}/batches` | integration | F-STN-05 검증된 대여소 일괄 등록 · F-STN-10 검증된 비콘 목록·설치 매핑 반영<br>검증된 자료 묶음 접수 | Idempotency-Key · 작업·단계·묶음 |
| [API-STN-12](#api-stn-12) | POST | `/internal/station/import-jobs/{jobId}/resumptions` | integration | F-STN-05 검증된 대여소 일괄 등록 · F-STN-10 검증된 비콘 목록·설치 매핑 반영<br>미등록 행 재개 | Idempotency-Key · 작업·단계·재개 순번 |
| [API-STN-13](#api-stn-13) | GET | `/internal/station/import-jobs/{jobId}/results` | integration | F-STN-05 검증된 대여소 일괄 등록 · F-STN-10 검증된 비콘 목록·설치 매핑 반영<br>진행 상황과 행별 결과 | 없음 |
| [API-STN-14](#api-stn-14) | GET | `/internal/station/readiness-checks` | tenant | F-STN-07 Tenant 활성화·재개 점검 응답<br>운영 준비 수량 확인 | 없음 |
| [API-STN-15](#api-stn-15) | GET | `/internal/station/station-versions` | rental·field-ops·prediction·simulator | F-STN-11 사본 대조용 조회<br>대여소 번호와 버전 목록 | 없음 |
| [API-STN-16](#api-stn-16) | POST | `/internal/station/snapshot-queries` | rental·field-ops·prediction·simulator | F-STN-11 사본 대조용 조회<br>대여소 사본 상세 일괄 조회 | 없음 · 조회 전용 |
| [API-STN-17](#api-stn-17) | GET | `/internal/station/beacons/stations` | rental | F-STN-11 사본 대조용 조회<br>고정 비콘의 현재 설치 지점 조회 | 없음 |
| [API-STN-18](#api-stn-18) | GET | `/internal/station/admin-areas` | field-ops | F-STN-11 사본 대조용 조회<br>관할 행정구역 기준표 조회 | 없음 |

### 1.1 HTTP 요청이 없는 처리와 일정

| 기능 | 시작 조건·주기 | 결과와 복구 |
| --- | --- | --- |
| F-STN-05 검증된 대여소 일괄 등록 · F-STN-10 검증된 비콘 목록·설치 매핑 반영 | 모든 묶음 도착 또는 재개 접수 후 비동기 실행 | 같은 순번은 한 번만 접수한다. 중단 시 같은 실행의 미완료 행이나 지점만 복구한다. API-STN-13에서 기존 성공과 보류 여부를 확인한다. |
| F-STN-06 대여소별 재고 반영 | 지역 Rental의 EV-RNT-05 수신 | 대여소 단위로 최신 수량을 교체한다. 재계산과 정기 재전송은 Rental이 맡는다. |
| F-STN-08 비콘 점검 필요 접수 | 지역 Rental의 EV-RNT-09 수신 | 대여소·기준일마다 한 건만 저장하고 EV-STN-02를 보낸다. 등록 확인·장애 복구 시 보관한 원문을 다시 처리한다. |
| F-STN-12 지자체 상태·정보 변경 반영 | EV-TNT-02·03 수신과 매일 1회 원본 대조 | 상태·예정과 이름을 분리한다. 재시작·누락·모순 때 상태부터 원본과 대조한다. 이름 충돌 통지는 4.3의 EV-STN-03을 따른다. |
| F-STN-11 사본 대조용 조회 | 호출 서비스가 지자체별로 시각을 나눠 매일 1회 대조 | Station은 API-STN-15~17로 답한다. Rental은 거치 거절·반납 불가, 반납 확인 실패 신고, 반납 보정·위치 정정 거절 시 한 곳을 별도로 확인한다. |

### 1.2 요청과 응답의 공통 기준

- 공개 조회는 로그인 없이 이용한다. 관리자 웹은 대상 지역과 Bearer 토큰을 보낸다. [Gateway](../gateway/Gateway_API명세서.md#12-헤더)가 외부의 신뢰 헤더를 제거하고 세션과 역할을 매번 검증한다. Station은 검증된 `X-User-ID`, `X-User-Role`, `X-User-Tenant-ID`, `X-Session-ID`, `X-Session-Version`을 사용한다. 자기 지역·관리자 소속·대상 번호가 같아야 한다. 중앙 관리자에게 지역 권한을 부여하지 않는다. F-STN-04 권한은 관할 지자체 MASTER·GENERAL(`TENANT_MASTER`·`TENANT_GENERAL`)에게만 있고 알림에서 열 때도 확인한다.
- 외부 예시는 클라이언트가 준비할 헤더와 서비스 경로를 함께 표기한다. Gateway가 붙이는 `X-Request-ID`를 로그와 다음 호출에 그대로 전달한다. 본문이 있으면 `Content-Type: application/json`을 쓴다. 필수 N은 생략 가능, 조건부는 해당 조건에서 필수다. 각 예시는 독립된 요청이며 같은 번호를 사용한 예시가 실행 순서를 의미하지 않는다. 응답 NULL Y는 명시적으로 null을 보낼 수 있다는 뜻이다.
- 지자체 번호는 `001`~`999` 문자열이다. Station은 대여소 번호를 `{지자체 번호}-{소문자 UUIDv7}` 40자로 발급하고 폐쇄 후에도 재사용하지 않는다. 고정 비콘 번호는 같은 3자리, 붙임표, 공백 없는 장치 번호 1~36자로 구성한다. 파일·설치·이벤트·대조에 같은 전체 번호를 쓴다. 점검·제출·작업·이벤트 번호는 소문자 UUIDv7 문자열이다.
- 좌표는 도 단위다. 위도는 −90도부터 90도까지, 경도는 −180도부터 180도까지 받는다. 범위를 먼저 검사하고 저장할 때 소수 7자리로 반올림한다. 자치구는 숫자 5자리, 행정동은 숫자 10자리 문자열이다. 앞자리 0을 유지해 관할 기준표의 활성 조합과 대조한다. 시각은 ISO 8601 한국 시간, 날짜는 한국 기준 YYYY-MM-DD다. 버전·차수·순번은 최대 9,007,199,254,740,991인 JSON 정수다. 대여소 버전은 1부터, 재개 순번은 0부터 시작한다. 개수·묶음 번호도 JSON 정수다.
- 목록의 `page.size`는 적용 상한이다. 커서는 서버가 발급한 불투명 문자열이다. 동일 지역·API·검색 조건·정렬·페이지 크기에서만 재사용한다. 다음 페이지는 마지막 키 바로 뒤에서 시작한다. 최초 요청에 커서를 생략하고 마지막이면 `page.nextCursor`가 null이다. 번호 정렬은 문자열 오름차순이며 변경 순서는 버전으로 판단한다. API-STN-04·08은 조건이나 크기를 바꾸면 첫 페이지부터 조회한다. 다음 요청에는 커서를 쿼리 값으로 인코딩해 보낸다.
- 6장의 공통 오류는 아래 표에 더해 적용한다. 200의 일부 수량 미확인, 빈 조회, 행 실패는 본문에서 구분한다. 실패 응답의 `requestId`로 추적하며 내부 예외와 토큰을 노출하지 않는다.

## 2. 외부 API

**지도 공개 판정 · API-STN-01~03**

전국 화면은 앱이 [API-TNT-01](../tenant/Tenant_API명세서.md#api-tnt-01) `GET /tenant/tenants?purpose=MAP`(Tenant F-TNT-10 지자체 선택 목록·지도용 목록)으로 지도용 목록만 조회한다. 목록 실패는 F-STN-01 E5로 재시도를 안내한다. 지역 선택 후 해당 지역 Station만 요청한다. 지역 전환 시 이전 목록·검색·상세를 지우고 늦게 도착한 이전 응답을 버린다. 같은 지역에서도 화면 범위·검색어·선택 지점이 바뀌면 각 화면의 마지막 요청에 해당하는 응답만 표시한다. `tenantName`이 null이면 같은 `tenantId`로 선택한 지도용 목록의 이름을 쓸 수 있다. 공개 조회의 IP 한도는 WAF가 맡는다(D-GWY-13).

매 요청에서 Tenant가 기록한 Redis `tenant:status:{지자체 번호}`의 현재 상태와 노출 여부를 확인한다. 실패·누락·모순·시각이 지난 변경과 불일치 시 [API-TNT-29](../tenant/Tenant_API명세서.md#api-tnt-29)를 한 번 호출한다. 예정만으로 상태를 바꾸지 않는다. 등록 대기·준비·활성 이력 없는 종료·정리 완료는 숨긴다. 공개 지역에서도 설치 대기와 폐쇄는 제외한다. 지역 안내는 빈 결과와 지도 묶음에도 보낸다. 지점별 반납 안내는 개별 지점에만 붙인다.

| 필드·값 | 결정 기준 | 앱 안내 |
| --- | --- | --- |
| tenantGuide = NORMAL | 활성 | 일반 안내 |
| tenantGuide = SUSPENDED_RETURN_ONLY | 운영 중지 | 운영 중지 · 반납만 가능 |
| tenantGuide = ENDED_RETURN_ONLY | 활성 이력이 있는 운영 종료 지역에서 정리 전 지도 노출 | 운영 종료 · 반납만 가능 |
| returnAllowed = false | 공개된 일시 중지 지점 | 일시 중지 · 반납 불가. 관내 다른 반납처가 있으면 그곳을 안내한다. |
| hasReturnStation = false | 관내 비콘이 설치된 운영 지점 0곳 | 지역 상태는 유지하고 “반납만 가능” 대신 “현재 이 지역에는 반납할 곳이 없습니다”를 먼저 표시한다. |

운영 지점의 `returnAllowed=true`는 운영 상태 기준 안내다. 휴무·운영시간·거치대 수로 판정을 바꾸지 않는다. 반납·대여 승인 주체는 Rental이다.

개별 지점의 포화도·기준 시각은 앱이 같은 지역의 [API-PRD-01](../prediction/Prediction_API명세서.md#api-prd-01) `POST /prediction/saturation-queries`(`X-Tenant-ID`와 본문 `stationIds`), 마일리지 구분·예상량·구간은 중앙의 [API-MIL-07](../mileage/Mileage_API명세서.md#api-mil-07) `POST /mileage/station-target-queries`(본문 `tenantId`·`stationIds`)로 따로 받는다. 둘 다 번호 목록을 본문으로 받는 공개 조회 전용 POST이고 한 번에 200곳(안)까지라 넘으면 나눈다. 묶음이나 빈 결과에서는 둘 다 호출하지 않는다. 요청한 `tenantId`와 응답의 `stationId`로 같은 지역·지점의 최신 요청과 연결한다. 화면 전환 전 응답은 버린다.

**포화도 표시** · [Prediction의 지도 응답](../prediction/Prediction_API명세서.md#api-prd-01)을 기준으로 한다. 앱은 2시간마다 계획이 바뀌는 시각에 직전 기준으로 계산한 단계가 와도 그대로 표시한다. 직전 기준을 쓸지, 실패로 전환할지는 Prediction이 정한다(D-PRD-26). 앱이 이전 응답을 다시 사용하거나 자체 재고로 단계를 계산하지 않는다.

| `data.stations[].saturationLevel` 또는 조회 결과 | 지도 표시 |
| --- | --- |
| `SATURATED`, `NORMAL`, `SHORTAGE` | 각각 ‘포화’, ‘정상’, ‘부족’. `data.baseAt`이 있으면 기준 시각을 함께 표시 |
| `UNAVAILABLE` | 대상 지점이지만 단계를 계산할 수 없어 ‘예측 불가’로 표시 |
| 해당 지점이 있고 단계가 `null` | 예측 대상이 아니므로 단계 표시 생략 |
| 호출 실패, 무응답, 요청한 지점 누락 | 영향받은 지점의 포화도만 ‘조회 실패’로 안내. 정상 응답의 `null`과 구분 |

재고와 마일리지는 포화도와 별도로 표시한다. Mileage가 `targetType=NONE`으로 답한 경우에만 ‘없음’으로 표시한다. 조회가 실패한 경우 해당 항목만 조회 실패로 표시하고 재고나 다른 조회 결과는 유지한다.

지도·검색은 page, 상세는 data에서 tenantGuide와 hasReturnStation을 읽는다. 개별 지점의 tenantGuide도 page와 같다. 반납처 유무는 화면 범위·검색어와 관계없이 전체 관할 지점을 같은 조회 시점으로 확인한다. 목록이 비어도 관내에 반납처가 있으면 지도 범위나 검색어를 바꾸도록 안내한다. 확인에 실패하면 false로 대신하지 않고 지역 조회 실패로 처리한다.

세 공개 조회 모두 앱이 대여 화면에서 확인한 지자체 번호와 지도에서 선택한 `X-Tenant-ID`를 비교한다. 대여가 없거나 지역을 확인할 수 없으면 지역 공통 정보만 표시한다. 서로 다르면 “자전거를 빌린 지역에서만 반납할 수 있습니다.”와 대여 지역으로 돌아가는 방법을 안내한다. 다른 지역에서 `returnAllowed=true`인 지점을 반납처로 추천하거나 `hasReturnStation=false`를 근거로 신고를 유도하지 않는다. 두 지역이 같고 반납처가 없을 때만 대여 화면에서 반납 결과를 확인하도록 안내한다. 잠금 후에도 반납이 확인되지 않으면 요금이 계속 계산될 수 있다고 알리고 위치와 함께 ‘반납 문제 발생’을 신고하도록 안내한다. 같은 대여에서 ‘이용·반납 문제’를 이미 신고했다면 기존 처리 내역으로 안내한다. 접수만으로 종료되지 않으며 관리자 반납 보정이 결정되면 마지막 잠금 시각(없으면 신고 시각)을 기준으로 Rental이 요금을 계산한다.

**재고 표시 · API-STN-01~06**

Station은 지점별 Rental 사본으로 응답한다. 화면을 열 때 Rental·Bike를 호출하지 않는다. 실제 수량은 거치대 수를 넘을 수 있다. 오래된 시각만으로 지연을 판단하지 않는다. 지점 하나의 재고 조회 실패가 다른 정보의 조회나 허용된 변경을 막지 않는다(R-STN-02). 목록·상세에서 `inventory.status`를 먼저 확인한다. 수량이 null인 경우 0대로 표시하지 않는다.

| inventory.status | availableCount | stockChangedAt | appliedAt | 표시 기준 |
| --- | --- | --- | --- | --- |
| INITIAL | 0 | null | 등록 시각 | 최초 변경 전 등록 시 0대 |
| CURRENT | 0 이상 | Rental 수량 변경 시각 | Station 저장 시각 | 실제 0대 포함 |
| DELAYED | null | null | 확인할 수 있는 마지막 정상 반영 시각 또는 null | 충돌·저장 실패·최신 차수 누락으로 갱신 지연 |
| READ_FAILED | null | null | null | 현재 조회 실패, 재조회 안내 |
| CLOSED | null | null | null | 관리자 조회에서만 폐쇄 표시, 현재 재고 집계 제외 |

<a id="api-stn-01" name="api-stn-01"></a>

### 2.1 API-STN-01 지도 범위 조회

- GET `/station/maps` · F-STN-01 시민 지도에서 대여소 찾기 · D-STN-01·03·12·16·18·24·31
- 시민·비로그인 · 남서·북동 경계를 포함해 공개 지점을 센다. 500곳 이하는 번호순으로 모두 반환한다. 501곳부터는 화면을 가로·세로 각 20등분한다. 모든 칸에 대여소가 있어도 표시할 묶음은 최대 400개로, 개별 표시 상한인 500개를 넘지 않는다. 각 칸의 남서 경계를 포함하고 북동 경계는 맨 끝 칸만 포함한다. 빈 칸은 생략한다. 칸별 지점 좌표의 산술평균과 개수만 위도·경도 순으로 보낸다. 확대하면 같은 API로 다시 요청한다.

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
| --- | --- | --- | --- | --- | --- |
| header | X-Tenant-ID | string | Y | 지도에서 선택한 지자체 | 001~999, 대여 중인 지역과 다를 수 있음 |
| query | south | number | Y | 남서 위도 | −90 이상, north 미만 |
| query | west | number | Y | 남서 경도 | −180 이상, east 미만 |
| query | north | number | Y | 북동 위도 | south 초과, 90 이하 |
| query | east | number | Y | 북동 경도 | west 초과, 180 이하 |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
| --- | --- | --- | --- | --- |
| 200 | data | object[] | N | POINTS는 지점, CLUSTERS는 묶음. 공개 지점이 없으면 빈 배열 |
| 200 | data[].stationId | string | N | 개별 지점 · 대여소 번호 |
| 200 | data[].stationName | string | N | 개별 지점 · 대여소 이름 |
| 200 | data[].tenantId | string | N | 개별 지점 · 지자체 번호 |
| 200 | data[].tenantName | string | Y | 지자체 이름 사본, 처음 받기 전 null |
| 200 | data[].tenantGuide | string | N | 개별 지점 · 지자체 안내 코드, 2장 기준 |
| 200 | data[].returnAllowed | boolean | N | 개별 지점 · 운영 상태 기준 반납 가능 여부 |
| 200 | data[].latitude | number | N | 개별 지점 · 등록 위도 |
| 200 | data[].longitude | number | N | 개별 지점 · 등록 경도 |
| 200 | data[].status | string | N | 개별 지점 · OPERATING 또는 PAUSED |
| 200 | data[].inventory | object | N | 개별 지점 · 재고 표시 정보 |
| 200 | data[].inventory.status | string | N | 개별 지점 · 재고 표시 표의 상태 |
| 200 | data[].inventory.availableCount | integer | Y | 확인한 대여 가능 대수 |
| 200 | data[].inventory.stockChangedAt | string | Y | Rental의 수량 변경 시각 |
| 200 | data[].inventory.appliedAt | string | Y | 마지막 정상 반영 또는 등록 시각 |
| 200 | data[].stationCount | integer | N | 묶음일 때만 포함, 1 이상. 이때 latitude·longitude는 묶음 중심이고 다른 지점 필드는 전부 생략 |
| 200 | page | object | N | 목록 조회 정보 |
| 200 | page.nextCursor | string | Y | 다음 위치, 더 없으면 null |
| 200 | page.size | integer | N | 이번 조회의 적용 상한 |
| 200 | page.mode | string | N | POINTS 최대 500곳 또는 CLUSTERS 최대 400칸. 단일 응답이라 다음 위치 없음 |
| 200 | page.tenantGuide | string | N | 선택 지역 안내 코드. 빈 결과도 2장 기준 적용 |
| 200 | page.hasReturnStation | boolean | N | 관내에 현재 비콘이 설치된 운영 대여소가 한 곳 이상인지 |

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
| --- | --- | --- | --- |
| 400 | STN_INVALID_INPUT | 경계 누락·역전·범위 초과 | F-STN-01 입력 · 공통 설계 6.3 |
| 404 | STN_MAP_HIDDEN | 선택 지역이 비공개 | F-STN-01 E1 |
| 503 | STN_MAP_UNAVAILABLE | 지역 공개 여부·반납처 유무 확인 또는 대여소 조회 실패 | F-STN-01 E3 |
| 400·404·410 | Gateway 처리 | 대상 누락·형식 오류, 미등록, 철거는 6장 참고 | F-STN-01 E6 |
| 200 | — | 재고 갱신 지연·조회 실패는 수량만 숨김 | F-STN-01 E7 |

**요청 예시**

```http
GET /station/maps?south=37.55&west=126.96&north=37.58&east=127.01 HTTP/1.1
X-Tenant-ID: 001
```

**응답 예시**

```json
{
  "data": [
    {
      "stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
      "stationName": "가람역",
      "tenantId": "001",
      "tenantName": "가람시",
      "tenantGuide": "NORMAL",
      "returnAllowed": true,
      "latitude": 37.5665,
      "longitude": 126.978,
      "status": "OPERATING",
      "inventory": {
        "status": "CURRENT",
        "availableCount": 4,
        "stockChangedAt": "2026-12-18T10:00:00+09:00",
        "appliedAt": "2026-12-18T10:02:00+09:00"
      }
    }
  ],
  "page": {
    "nextCursor": null,
    "size": 500,
    "tenantGuide": "NORMAL",
    "hasReturnStation": true,
    "mode": "POINTS"
  }
}
```

501곳이 두 칸에 모인 경우에도 묶음 수량의 합은 501이다. 지점 번호와 개별 재고는 생략한다.

```json
{
  "data": [
    {
      "latitude": 37.557,
      "longitude": 126.978,
      "stationCount": 250
    },
    {
      "latitude": 37.566,
      "longitude": 126.988,
      "stationCount": 251
    }
  ],
  "page": {
    "nextCursor": null,
    "size": 400,
    "tenantGuide": "SUSPENDED_RETURN_ONLY",
    "hasReturnStation": true,
    "mode": "CLUSTERS"
  }
}
```

<a id="api-stn-02" name="api-stn-02"></a>

### 2.2 API-STN-02 이름 검색

- GET `/station/searches` · F-STN-01 시민 지도에서 대여소 찾기 · D-STN-01·02·13·24·31
- 시민·비로그인 · 선택 지역 전체에서 앞뒤 공백을 뺀 q가 이름에 포함된 지점을 번호순으로 최대 500곳까지 보낸다. 화면 범위는 적용하지 않는다. 정확히 500곳이면 초과 표시를 하지 않는다. 초과하면 검색어를 좁히고, 결과가 비면 다른 검색어를 안내한다.

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
| --- | --- | --- | --- | --- | --- |
| header | X-Tenant-ID | string | Y | 지도에서 선택한 지자체 | 001~999, 대여 중인 지역과 다를 수 있음 |
| query | q | string | Y | 대여소 이름 일부 | 앞뒤 공백 제거 후 한 글자 이상, UTF-8 URL 인코딩 |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
| --- | --- | --- | --- | --- |
| 200 | data | object[] | N | 일치하는 지점, 미일치 시 빈 배열 |
| 200 | data[].stationId | string | N | 대여소 번호 |
| 200 | data[].stationName | string | N | 대여소 이름 |
| 200 | data[].tenantId | string | N | 지자체 번호 |
| 200 | data[].tenantName | string | Y | 지자체 이름 사본, 처음 받기 전 null |
| 200 | data[].tenantGuide | string | N | 지자체 안내 코드, 2장 기준 |
| 200 | data[].returnAllowed | boolean | N | 운영 상태 기준 반납 가능 여부 |
| 200 | data[].latitude | number | N | 등록 위도 |
| 200 | data[].longitude | number | N | 등록 경도 |
| 200 | data[].status | string | N | OPERATING 또는 PAUSED |
| 200 | data[].inventory | object | N | 재고 표시 정보 |
| 200 | data[].inventory.status | string | N | 재고 표시 표의 상태 |
| 200 | data[].inventory.availableCount | integer | Y | 확인한 대여 가능 대수 |
| 200 | data[].inventory.stockChangedAt | string | Y | Rental의 수량 변경 시각 |
| 200 | data[].inventory.appliedAt | string | Y | 마지막 정상 반영 또는 등록 시각 |
| 200 | page | object | N | 목록 조회 정보 |
| 200 | page.nextCursor | string | Y | 다음 위치, 더 없으면 null |
| 200 | page.size | integer | N | 이번 조회의 적용 상한 |
| 200 | page.hasMore | boolean | N | 501곳 이상이면 true. 크기 500 고정, 다음 위치 없음 |
| 200 | page.tenantGuide | string | N | 선택 지역 안내 코드. 빈 결과도 2장 기준 적용 |
| 200 | page.hasReturnStation | boolean | N | 관내에 현재 비콘이 설치된 운영 대여소가 한 곳 이상인지 |

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
| --- | --- | --- | --- |
| 400 | STN_QUERY_REQUIRED | 검색어 누락 또는 공백 | F-STN-01 E4 |
| 404 | STN_MAP_HIDDEN | 선택 지역이 비공개 | F-STN-01 E1 |
| 503 | STN_MAP_UNAVAILABLE | 지역 공개 여부·반납처 유무 확인 또는 대여소 조회 실패 | F-STN-01 E3 |
| 400·404·410 | Gateway 처리 | 대상 누락·형식 오류, 미등록, 철거는 6장 참고 | F-STN-01 E6 |
| 200 | — | 재고 갱신 지연·조회 실패는 수량만 숨김 | F-STN-01 E7 |

**요청 예시**

```http
GET /station/searches?q=%EA%B0%80%EB%9E%8C HTTP/1.1
X-Tenant-ID: 001
```

**응답 예시**

```json
{
  "data": [
    {
      "stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
      "stationName": "가람역",
      "tenantId": "001",
      "tenantName": "가람시",
      "tenantGuide": "NORMAL",
      "returnAllowed": true,
      "latitude": 37.5665,
      "longitude": 126.978,
      "status": "OPERATING",
      "inventory": {
        "status": "CURRENT",
        "availableCount": 4,
        "stockChangedAt": "2026-12-18T10:00:00+09:00",
        "appliedAt": "2026-12-18T10:02:00+09:00"
      }
    }
  ],
  "page": {
    "nextCursor": null,
    "size": 500,
    "tenantGuide": "NORMAL",
    "hasReturnStation": true,
    "hasMore": false
  }
}
```

운영 중지 지역에 반납처도 검색 결과도 없는 경우

```json
{"data": [], "page": {"nextCursor": null, "size": 500, "hasMore": false, "tenantGuide": "SUSPENDED_RETURN_ONLY", "hasReturnStation": false}}
```

<a id="api-stn-03" name="api-stn-03"></a>

### 2.3 API-STN-03 공개 대여소 상세

- GET `/station/stations/{stationId}` · F-STN-01 시민 지도에서 대여소 찾기 · D-STN-01·02·03·12·16·31
- 시민·배송기사·비로그인 · 선택한 지역의 공개 여부와 지점 상태를 다시 확인한다. 운영시간이나 휴무가 제공되지 않으면 24시간 운영으로 추측하지 않는다.
- **기사 앱** · [API-FOP-22 추천 동선과 지도](../field-ops/FieldOps_API명세서.md)와 API-FOP-25 기간별 업무 이력의 `stationId`로 **현재** 지점 이름과 좌표를 표시할 수 있다. 같은 지역·지점의 최신 지도 개별 정보가 있으면 재사용한다. 없으면 화면에 필요한 지점만 중복 없이 `GET /api/station/stations/{stationId}`로 조회한다. Gateway RT-GWY-54를 거치며 `X-Tenant-ID`는 작업 지역이다. 지자체 번호와 대여소 번호를 함께 대조한다. 대여소 밖 회수는 API-FOP-22의 `targetLatitude`·`targetLongitude`를 쓰고 센터 방문과 함께 이 조회에서 제외한다.
- 비공개·폐쇄 지점의 404나 지역 철거 410에는 임의의 좌표로 안내하지 않는다. 번호는 작업 기록에 남기고 현재 위치를 확인할 수 없다고 알린다. 503은 조회 실패로 구분한다. 이전 방문 당시의 이름과 위치는 보장하지 않는다. 일시 중지 여부와 방문 배정은 별개이며 기사 작업의 가능 여부는 Field Ops에서 확인한다. 내부 대조 API-STN-16·18은 앱에 노출하지 않는다.

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
| --- | --- | --- | --- | --- | --- |
| header | X-Tenant-ID | string | Y | 지도에서 선택한 지자체 또는 기사의 작업 지역 | 001~999, 대여 중인 지역과 다를 수 있음 |
| path | stationId | string | Y | 대여소 번호 | 지자체 접두어와 UUIDv7 |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
| --- | --- | --- | --- | --- |
| 200 | data | object | N | 공개 지점 한 곳 |
| 200 | data.stationId | string | N | 대여소 번호 |
| 200 | data.stationName | string | N | 대여소 이름 |
| 200 | data.tenantId | string | N | 지자체 번호 |
| 200 | data.tenantName | string | Y | 지자체 이름 사본, 처음 받기 전 null |
| 200 | data.tenantGuide | string | N | 지자체 안내 코드, 2장 기준 |
| 200 | data.hasReturnStation | boolean | N | 관내에 현재 비콘이 설치된 운영 대여소가 한 곳 이상인지 |
| 200 | data.returnAllowed | boolean | N | 운영 상태 기준 반납 가능 여부 |
| 200 | data.latitude | number | N | 등록 위도 |
| 200 | data.longitude | number | N | 등록 경도 |
| 200 | data.status | string | N | OPERATING 또는 PAUSED |
| 200 | data.inventory | object | N | 재고 표시 정보 |
| 200 | data.inventory.status | string | N | 재고 표시 표의 상태 |
| 200 | data.inventory.availableCount | integer | Y | 확인한 대여 가능 대수 |
| 200 | data.inventory.stockChangedAt | string | Y | Rental의 수량 변경 시각 |
| 200 | data.inventory.appliedAt | string | Y | 마지막 정상 반영 또는 등록 시각 |
| 200 | data.address | string | N | 표시 주소 |
| 200 | data.rackCount | integer | N | 거치대 수, 1 이상 |
| 200 | data.operatingHours | string | Y | 운영시간 안내, 미제공 시 null |
| 200 | data.closedDays | string | Y | 휴무 안내, 미제공 시 null |

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
| --- | --- | --- | --- |
| 404 | STN_PUBLIC_STATION_NOT_FOUND | 지역 내 공개 지점 없음 또는 비공개 전환 | F-STN-01 E2 |
| 503 | STN_MAP_UNAVAILABLE | 지역 공개 여부·반납처 유무 확인 또는 대여소 조회 실패 | F-STN-01 E3 |
| 400·404·410 | Gateway 처리 | 대상 누락·형식 오류, 미등록, 철거는 6장 참고 | F-STN-01 E6 |
| 200 | — | 재고 갱신 지연·조회 실패는 수량만 숨김 | F-STN-01 E7 |

**요청 예시**

```http
GET /station/stations/001-0193d4e7-1da0-7fa4-a501-f4c7b1632001 HTTP/1.1
X-Tenant-ID: 001
```

**응답 예시**

```json
{
  "data": {
    "stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
    "stationName": "가람역",
    "tenantId": "001",
    "tenantName": "가람시",
    "tenantGuide": "NORMAL",
    "hasReturnStation": true,
    "returnAllowed": true,
    "latitude": 37.5665,
    "longitude": 126.978,
    "status": "OPERATING",
    "inventory": {
      "status": "CURRENT",
      "availableCount": 4,
      "stockChangedAt": "2026-12-18T10:00:00+09:00",
      "appliedAt": "2026-12-18T10:02:00+09:00"
    },
    "address": "가람로 12",
    "rackCount": 12,
    "operatingHours": "06:00~23:00",
    "closedDays": null
  }
}
```

<a id="api-stn-04" name="api-stn-04"></a>

### 2.4 API-STN-04 관리 대여소 목록

- GET `/admin/station/stations` · F-STN-02 관리자 대여소 조회와 정보·운영 상태 변경 · D-STN-01·06·09·16
- 지자체 MASTER·GENERAL · 자기 지역에서 설치 대기·폐쇄까지 번호순으로 조회한다. 지도 묶음 규칙은 적용하지 않는다. 다음 예시는 첫 두 지점 중 한 곳의 재고만 지연되고 다음 페이지가 있는 경우다.
- 현장 운영 지도에서 관할 전체를 표시할 때는 상태 필터를 생략하고 `page.nextCursor`가 null이 될 때까지 같은 조건으로 조회한다. 각 지점의 이름·좌표·운영 상태를 목록에서 함께 받는다.
- [Field Ops 관리자 화면](../field-ops/FieldOps_API명세서.md)(API-FOP-07~09)에서 보이는 작업의 지점 이름을 찾을 때는 목록을 끝까지 읽지 않는다. 같은 지역의 `stationId`별로 현재 목록에서 이름과 좌표를 찾고, 없는 지점만 [API-STN-05](#api-stn-05)로 한 번씩 확인한다. 지점 번호가 없거나 분실 전 마지막 대여소뿐인 경우 대여소 좌표를 현재 자전거 위치로 쓰지 않는다.

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
| --- | --- | --- | --- | --- | --- |
| header | Authorization | string | Y | 관리자 세션 | Bearer 토큰, Gateway가 매번 검증 |
| header | X-Tenant-ID | string | Y | 대상 지자체 | 001~999, 자기 지역 |
| query | status | string | N | 운영 상태 | WAIT_INSTALL, OPERATING, PAUSED, CLOSED 중 하나. 생략 시 전체 |
| query | cursor | string | N | 다음 위치 | 처음은 생략, 직전 page.nextCursor 그대로 |
| query | size | integer | N | 한 페이지 상한 | 1~100, 기본 20 |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
| --- | --- | --- | --- | --- |
| 200 | data | object[] | N | 소속 지점 목록, 없으면 빈 배열 |
| 200 | data[].stationId | string | N | 대여소 번호 |
| 200 | data[].stationName | string | N | 대여소 이름 |
| 200 | data[].latitude | number | N | 등록 위도 |
| 200 | data[].longitude | number | N | 등록 경도 |
| 200 | data[].status | string | N | WAIT_INSTALL 설치 대기, OPERATING 운영, PAUSED 일시 중지, CLOSED 폐쇄 |
| 200 | data[].inventory | object | N | 재고 표시 정보 |
| 200 | data[].inventory.status | string | N | 재고 표시 표의 상태 |
| 200 | data[].inventory.availableCount | integer | Y | 확인한 대여 가능 대수 |
| 200 | data[].inventory.stockChangedAt | string | Y | Rental의 수량 변경 시각 |
| 200 | data[].inventory.appliedAt | string | Y | 마지막 정상 반영 또는 등록 시각 |
| 200 | page | object | N | 목록 조회 정보 |
| 200 | page.nextCursor | string | Y | 다음 위치, 더 없으면 null |
| 200 | page.size | integer | N | 이번 조회의 적용 상한 |

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
| --- | --- | --- | --- |
| 400 | STN_INVALID_INPUT | 상태·크기·커서 오류 | F-STN-02 입력 · 공통 설계 6.3 |
| 200 | — | 재고 지연·조회 실패는 해당 수량만 숨김 | F-STN-02 E3 |

**요청 예시**

```http
GET /admin/station/stations?status=OPERATING&size=2 HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
```

**응답 예시**

```json
{
  "data": [
    {
      "stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
      "stationName": "가람역",
      "latitude": 37.5665,
      "longitude": 126.978,
      "status": "OPERATING",
      "inventory": {
        "status": "CURRENT",
        "availableCount": 4,
        "stockChangedAt": "2026-12-18T10:00:00+09:00",
        "appliedAt": "2026-12-18T10:02:00+09:00"
      }
    },
    {
      "stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632002",
      "stationName": "시청앞",
      "latitude": 37.5663,
      "longitude": 126.9779,
      "status": "OPERATING",
      "inventory": {
        "status": "DELAYED",
        "availableCount": null,
        "stockChangedAt": null,
        "appliedAt": "2026-12-18T09:52:00+09:00"
      }
    }
  ],
  "page": {
    "nextCursor": "c3RuLTAwMS0y",
    "size": 2
  }
}
```

<a id="api-stn-05" name="api-stn-05"></a>

### 2.5 API-STN-05 관리 대여소 상세

- GET `/admin/station/stations/{stationId}` · F-STN-02 관리자 대여소 조회와 정보·운영 상태 변경 · D-STN-01·06·09·16·28
- 지자체 MASTER·GENERAL · 변경 직전에도 관할을 확인한다. 폐쇄 지점의 과거 수량을 반환하지 않는다. 현장 작업에 같은 지점이 반복되면 한 화면에서 `X-Tenant-ID`·`stationId`별로 한 번만 요청한다. 404면 해당 지점을 확인할 수 없다고 알린다. 일시적인 조회 실패 때도 작업과 지점 번호는 유지하고 이름이나 좌표를 추측하지 않는다.

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
| --- | --- | --- | --- | --- | --- |
| header | Authorization | string | Y | 관리자 세션 | Bearer 토큰, Gateway가 매번 검증 |
| header | X-Tenant-ID | string | Y | 대상 지자체 | 001~999, 자기 지역 |
| path | stationId | string | Y | 대여소 번호 | 지자체 접두어와 UUIDv7 |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
| --- | --- | --- | --- | --- |
| 200 | data | object | N | 선택한 대여소 |
| 200 | data.stationId | string | N | 대여소 번호 |
| 200 | data.stationName | string | N | 대여소 이름 |
| 200 | data.status | string | N | WAIT_INSTALL 설치 대기, OPERATING 운영, PAUSED 일시 중지, CLOSED 폐쇄 |
| 200 | data.inventory | object | N | 재고 표시 정보 |
| 200 | data.inventory.status | string | N | 재고 표시 표의 상태 |
| 200 | data.inventory.availableCount | integer | Y | 확인한 대여 가능 대수 |
| 200 | data.inventory.stockChangedAt | string | Y | Rental의 수량 변경 시각 |
| 200 | data.inventory.appliedAt | string | Y | 마지막 정상 반영 또는 등록 시각 |
| 200 | data.latitude | number | N | 등록 위도 |
| 200 | data.longitude | number | N | 등록 경도 |
| 200 | data.address | string | N | 표시 주소 |
| 200 | data.rackCount | integer | N | 거치대 수, 1 이상 |
| 200 | data.operatingHours | string | Y | 운영시간 안내, 미제공 시 null |
| 200 | data.closedDays | string | Y | 휴무 안내, 미제공 시 null |
| 200 | data.districtCode | string | N | 자치구 코드(숫자 5자리) |
| 200 | data.adminDongCode | string | N | 행정동 코드(숫자 10자리) |
| 200 | data.stationVersion | integer | N | 현재 지점 버전 |

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
| --- | --- | --- | --- |
| 404 | STN_STATION_NOT_FOUND | 타 지역 또는 없는 대여소 | F-STN-02 E1 |
| 200 | — | 재고 지연·조회 실패는 해당 수량만 숨김 | F-STN-02 E3 |

**요청 예시**

```http
GET /admin/station/stations/001-0193d4e7-1da0-7fa4-a501-f4c7b1632001 HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
```

**응답 예시**

```json
{
  "data": {
    "stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
    "stationName": "가람역",
    "address": "가람로 12",
    "latitude": 37.5665,
    "longitude": 126.978,
    "districtCode": "11110",
    "adminDongCode": "1111051500",
    "rackCount": 12,
    "operatingHours": "06:00~23:00",
    "closedDays": null,
    "status": "OPERATING",
    "inventory": {
      "status": "CURRENT",
      "availableCount": 4,
      "stockChangedAt": "2026-12-18T10:00:00+09:00",
      "appliedAt": "2026-12-18T10:02:00+09:00"
    },
    "stationVersion": 7
  }
}
```

<a id="api-stn-06" name="api-stn-06"></a>

### 2.6 API-STN-06 정보 또는 운영 상태 변경

- PATCH `/admin/station/stations/{stationId}` · F-STN-02 관리자 대여소 조회와 정보·운영 상태 변경 · D-STN-09·15·21·28·30·34
- 지자체 MASTER·GENERAL · 지역별로 중지·폐쇄를 한 건씩 처리한다. 대여소를 잠그고 상세에서 확인한 버전을 현재 버전과 비교한다. 다르면 변경을 거절하고 최신 상세를 다시 확인하게 한다. 정보 필드 한 개 이상 또는 운영 상태 하나를 사유와 함께 받는다. 주소·좌표 변경 또는 코드 정정 시 두 코드를 함께 검증한다. 생략한 항목은 기존 값을 유지한다. 운영시간·휴무만 명시적으로 null을 보내 지울 수 있다.
- 설치 대기는 폐쇄만 가능하다. 운영에서 일시 중지·폐쇄, 일시 중지에서 운영·폐쇄로 바꿀 수 있다. 폐쇄는 수정·재개할 수 없다. 폐쇄해도 설치 장치와 열린 점검은 자동으로 철거·종료되지 않는다. 운영·일시 중지에서는 정보 수정이 가능하다. 실제 변경 시에만 처리자·시각·사유·전후 이력을 남기고 버전을 한 번 올려 EV-STN-01을 보낸다. 기존 지점 관리는 신규 등록 검사를 생략한다. 무응답 또는 `STN_VERSION_CONFLICT`이면 API-STN-05로 최신 상세를 확인한다. 버전만 교체해 이전 요청을 자동 실행하지 않는다.
- 운영 지점을 중지하거나 운영·일시 중지 지점을 폐쇄할 때는 해당 지점을 제외해도 비콘이 설치된 운영 지점이 관내에 있어야 한다. 비콘 여러 대는 한 지점이다. 지자체 종료가 확인되면 지점 변경을 거절한다. 같은 상태를 다시 제출한 경우에는 중지·폐쇄를 새로 적용하지 않는다. 준비 중 잘못 등록한 설치 대기 지점은 폐쇄 후 다시 등록할 수 있다.
- 주소·좌표는 같은 현장의 오류를 고칠 때만 변경한다. 실제 이전은 대체 지점을 먼저 등록·설치하고 기존 지점을 폐쇄한다.
- 마지막 반납처를 긴급히 중지해야 하면 지자체 또는 중앙 MASTER가 지자체 운영 중지를 먼저 요청해 실제 적용을 확인한다(예약만으로 불가). 대기 중인 재개 신청은 취소하고 신규 대여 중단을 확인한다. 관할 지자체 MASTER만 사유와 긴급 표시를 붙여 마지막 운영 지점을 PAUSED로 바꿀 수 있다. 잠금 전 API-TNT-29로 중지 확정(`operationStatus = PAUSED`)을 확인하고 저장 직전 같은 적용 번호·중지 상태인지 재검사한다. 복구 전 재개 신청·수락 보류는 두 MASTER의 운영 절차다. 지점 복구 또는 대체 지점 설치 뒤 재개 점검을 요청한다.

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
| --- | --- | --- | --- | --- | --- |
| header | Authorization | string | Y | 관리자 세션 | Bearer 토큰, Gateway가 매번 검증 |
| header | X-Tenant-ID | string | Y | 대상 지자체 | 001~999, 자기 지역 |
| path | stationId | string | Y | 대여소 번호 | 지자체 접두어와 UUIDv7 |
| body | expectedStationVersion | integer | Y | 수정에 사용한 상세 버전 | API-STN-05의 stationVersion, 1 이상 |
| body | reason | string | Y | 변경 사유 | 공백만 입력 금지 |
| body | status | string | N | 변경할 상태 | OPERATING, PAUSED, CLOSED 중 허용된 상태 |
| body | confirmedSameSite | boolean | 조건부 | 같은 현장의 주소·좌표 정정 확인 | 주소·위도·경도 중 하나라도 제출하면 true와 두 행정구역 코드, 확인 근거를 담은 사유 필수. 그 외 생략 |
| body | emergencyPause | boolean | 조건부 | 마지막 반납처 긴급 일시 중지 | 긴급 중지 시에만 true와 status=PAUSED, 사유 필수. 평소에는 생략 |
| body | stationName | string | N | 대여소 이름 | 앞뒤 공백 제거 후 빈 값 금지 |
| body | address | string | N | 표시 주소 | 공백만 입력 금지 |
| body | latitude | number | N | 위도 | −90~90 |
| body | longitude | number | N | 경도 | −180~180 |
| body | districtCode | string | 조건부 | 자치구 코드(숫자 5자리) | 소속 지자체의 유효한 코드 |
| body | adminDongCode | string | 조건부 | 행정동 코드(숫자 10자리) | 해당 자치구와 유효한 조합 |
| body | rackCount | integer | N | 거치대 수 | 1 이상 |
| body | operatingHours | string | N | 운영시간 안내 | 생략 시 유지, null이면 삭제 |
| body | closedDays | string | N | 휴무 안내 | 생략 시 유지, null이면 삭제 |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
| --- | --- | --- | --- | --- |
| 200 | data | object | N | 반영 후 지점, 동일한 값이면 현재 지점 |
| 200 | data.stationId | string | N | 대여소 번호 |
| 200 | data.stationName | string | N | 대여소 이름 |
| 200 | data.status | string | N | WAIT_INSTALL 설치 대기, OPERATING 운영, PAUSED 일시 중지, CLOSED 폐쇄 |
| 200 | data.inventory | object | N | 재고 표시 정보 |
| 200 | data.inventory.status | string | N | 재고 표시 표의 상태 |
| 200 | data.inventory.availableCount | integer | Y | 확인한 대여 가능 대수 |
| 200 | data.inventory.stockChangedAt | string | Y | Rental의 수량 변경 시각 |
| 200 | data.inventory.appliedAt | string | Y | 마지막 정상 반영 또는 등록 시각 |
| 200 | data.latitude | number | N | 등록 위도 |
| 200 | data.longitude | number | N | 등록 경도 |
| 200 | data.address | string | N | 표시 주소 |
| 200 | data.rackCount | integer | N | 거치대 수, 1 이상 |
| 200 | data.operatingHours | string | Y | 운영시간 안내, 미제공 시 null |
| 200 | data.closedDays | string | Y | 휴무 안내, 미제공 시 null |
| 200 | data.districtCode | string | N | 자치구 코드(숫자 5자리) |
| 200 | data.adminDongCode | string | N | 행정동 코드(숫자 10자리) |
| 200 | data.stationVersion | integer | N | 현재 지점 버전 |

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
| --- | --- | --- | --- |
| 404 | STN_STATION_NOT_FOUND | 타 지역 또는 없는 대여소 | F-STN-02 E1 |
| 400 | STN_INVALID_INPUT | 상세 버전 누락·형식 오류, 사유·변경값 누락 또는 정보와 상태 동시 제출, 거치대 1개 미만, 좌표 오류 또는 재고 수정, 같은 현장 확인 누락 또는 두 확인 표시의 사용 조건 위반 | F-STN-02 E2 |
| 400 | STN_INVALID_AREA | 필수 코드 중 하나라도 누락·소속 또는 조합 오류 | F-STN-02 E2 |
| 503 | STN_AREA_UNAVAILABLE | 유효 기준표를 읽을 수 없음 | F-STN-02 E2 · R-STN-05 |
| 409 | STN_CHANGE_NOT_ALLOWED | 폐쇄 후 수정·잘못된 상태 전환·설치 대기 정보 수정·운영 종료 후 변경 | F-STN-02 E2·E4 |
| 409 | STN_VERSION_CONFLICT | 상세 조회 뒤 다른 변경이 먼저 반영됨 | F-STN-02 E2 |
| 409 | STN_LAST_RETURN_STATION | 다른 반납처 없이 일반 중지·폐쇄 시도 | F-STN-02 E4 |
| 403 | STN_FORBIDDEN | 관할 지자체 MASTER 이외의 긴급 중지 시도 | F-STN-02 E4 |
| 409 | STN_EMERGENCY_NOT_ALLOWED | 지자체 중지 미확정·적용 번호 불일치 또는 대상이 마지막 운영 지점이 아님 | F-STN-02 E4 |
| 503 | STN_TENANT_UNAVAILABLE | 긴급 중지에 필요한 지자체 확정 상태를 확인하지 못함 | F-STN-02 E4 |
| 200 | — | 재고 지연·조회 실패는 해당 수량만 숨김 | F-STN-02 E3 |
| 200 | — | 허용된 입력과 현재 값이 같으면 이력·발행 없음 | F-STN-02 기본 4단계 |

**요청 예시**

다른 운영 지점에 비콘이 설치되어 있어 일반 중지가 가능한 경우

```http
PATCH /admin/station/stations/001-0193d4e7-1da0-7fa4-a501-f4c7b1632001 HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
Content-Type: application/json

{
  "expectedStationVersion": 7,
  "status": "PAUSED",
  "reason": "출입로 공사"
}
```

**응답 예시**

```json
{
  "data": {
    "stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
    "stationName": "가람역",
    "address": "가람로 12",
    "latitude": 37.5665,
    "longitude": 126.978,
    "districtCode": "11110",
    "adminDongCode": "1111051500",
    "rackCount": 12,
    "operatingHours": "06:00~23:00",
    "closedDays": null,
    "status": "PAUSED",
    "inventory": {
      "status": "CURRENT",
      "availableCount": 4,
      "stockChangedAt": "2026-12-18T10:00:00+09:00",
      "appliedAt": "2026-12-18T10:02:00+09:00"
    },
    "stationVersion": 8
  }
}
```

<a id="api-stn-07" name="api-stn-07"></a>

### 2.7 API-STN-07 대여소 한 곳 등록

- POST `/admin/station/stations` · F-STN-03 관리자 대여소 신규 등록 · D-STN-04·09·15·23·28·34
- 지자체 MASTER·GENERAL · 검증된 계정·API·키로 최초 결과를 확인하고 대상 지역·입력 전체를 비교한다. 이름·위치만으로 재시도를 판정하지 않는다. 일괄 등록 충돌 규칙(D-STN-27)은 직접 등록·수정에 적용하지 않는다.
- 저장 직전 Tenant에 한 번 확인한다. 준비·활성·운영 중지 중 자산 등록 가능이고 실제 종료 차단이 없을 때만 저장한다. 유효한 종료 예정 시각부터 Tenant가 불허하면 거절한다. 등록·버전 1·재고 0대와 EV-STN-01 발행 기록을 함께 남긴다. 첫 비콘 설치가 반영되어야 운영으로 전환한다.
- 응답이 끊기면 같은 키와 내용으로 재확인한다. 최초 성공 이력에 계정·키와 지역·경로·원본 요청의 비교값을 남긴다. 공통 키가 만료된 뒤에도 이력을 먼저 확인하고 같은 요청은 지점 변경·폐쇄 뒤에도 최초 201 결과를 반환한다. 다른 내용은 409다. 동시 요청이 충돌하면 새 등록 전체를 취소하고 최초 이력을 읽는다. 공통 키에는 성공·최종 거절만 고정한다. 진행 중·일시적 등록 불가·확인 장애는 같은 키로 재판정한다. 재확인한 201은 최초 등록 당시 값이다. 현재 상태가 필요하면 반환받은 번호로 API-STN-05를 조회한다.

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
| --- | --- | --- | --- | --- | --- |
| header | Authorization | string | Y | 관리자 세션 | Bearer 토큰, Gateway가 매번 검증 |
| header | X-Tenant-ID | string | Y | 대상 지자체 | 001~999, 자기 지역 |
| header | Idempotency-Key | string | Y | 중복 요청 구분 | 웹이 발급한 소문자 UUIDv7, 동일 등록 건에서 유지 |
| body | stationName | string | Y | 대여소 이름 | 앞뒤 공백 제거 후 빈 값 금지 |
| body | address | string | Y | 표시 주소 | 공백만 입력 금지 |
| body | latitude | number | Y | 위도 | −90~90 |
| body | longitude | number | Y | 경도 | −180~180 |
| body | districtCode | string | Y | 자치구 코드(숫자 5자리) | 소속 지자체의 유효한 코드 |
| body | adminDongCode | string | Y | 행정동 코드(숫자 10자리) | 해당 자치구와 유효한 조합 |
| body | rackCount | integer | Y | 거치대 수 | 1 이상 |
| body | operatingHours | string | N | 운영시간 안내 | 미제공 시 null |
| body | closedDays | string | N | 휴무 안내 | 미제공 시 null |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
| --- | --- | --- | --- | --- |
| 201 | data | object | N | 최초 등록 결과 |
| 201 | data.stationId | string | N | 발급한 대여소 번호 |
| 201 | data.status | string | N | WAIT_INSTALL 설치 대기 |
| 201 | data.stationVersion | integer | N | 최초 버전 1 |

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
| --- | --- | --- | --- |
| 201 | — | 같은 키·같은 내용은 최초 발급 결과 반환 | F-STN-03 E1 |
| 409 | STN_KEY_CONFLICT | 같은 요청 키로 다른 내용 제출 | F-STN-03 E1 |
| 409 | STN_REGISTRATION_BLOCKED | 등록 대기·운영 종료·유효한 종료 시각 도달·실제 종료 차단 | F-STN-03 E2 |
| 403 | STN_FORBIDDEN | 관할 불일치 또는 등록 권한 없음 | F-STN-03 E2 · F-STN-03 E4 |
| 503 | STN_TENANT_UNAVAILABLE | Tenant 무응답·판정 누락·모순 또는 종료 기록 확인 불가 | F-STN-03 E3 |
| 400 | STN_INVALID_INPUT | 요청 키 누락·형식 오류, 필수값 누락·좌표 오류·거치대 수 1 미만 | F-STN-03 E4 |
| 400 | STN_INVALID_AREA | 필수 코드 중 하나라도 누락·소속 또는 조합 오류 | F-STN-03 E4 |
| 503 | STN_AREA_UNAVAILABLE | 유효 기준표를 읽을 수 없음 | F-STN-03 E4 · R-STN-05 |

**요청 예시**

```http
POST /admin/station/stations HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
Idempotency-Key: 0193d4e7-1da0-7fa4-a501-f4c7b1632005
Content-Type: application/json

{
  "stationName": "가람역",
  "address": "가람로 12",
  "latitude": 37.5665,
  "longitude": 126.978,
  "districtCode": "11110",
  "adminDongCode": "1111051500",
  "rackCount": 12,
  "operatingHours": "06:00~23:00",
  "closedDays": null
}
```

**응답 예시**

```json
{
  "data": {
    "stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
    "status": "WAIT_INSTALL",
    "stationVersion": 1
  }
}
```

<a id="api-stn-08" name="api-stn-08"></a>

### 2.8 API-STN-08 대여소별 비콘 설치와 열린 점검 목록

- GET `/admin/station/beacon-installations` · F-STN-04 대여소 비콘 관리 · D-STN-05·10·29·32
- 관할 F-STN-04 권한자 · 지점 번호순으로 조회한다. 장치나 열린 건이 없는 지점도 빈 배열과 함께 제공한다.

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
| --- | --- | --- | --- | --- | --- |
| header | Authorization | string | Y | 관리자 세션 | Bearer 토큰, Gateway가 매번 검증 |
| header | X-Tenant-ID | string | Y | 대상 지자체 | 001~999, 자기 지역 |
| query | cursor | string | N | 다음 위치 | 처음은 생략, 직전 page.nextCursor 그대로 |
| query | size | integer | N | 한 페이지 상한 | 1~100, 기본 20 |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
| --- | --- | --- | --- | --- |
| 200 | data | object[] | N | 관할 대여소별 현황 |
| 200 | data[].stationId | string | N | 대여소 번호 |
| 200 | data[].stationName | string | N | 대여소 이름 |
| 200 | data[].latitude | number | N | 등록 위도 |
| 200 | data[].longitude | number | N | 등록 경도 |
| 200 | data[].beacons | object[] | N | 현재 설치한 장치만 번호순, 없으면 빈 배열 |
| 200 | data[].beacons[].beaconId | string | N | 전체 고정 번호 |
| 200 | data[].beacons[].installedAt | string | N | Station 설치 반영 시각 |
| 200 | data[].openInspections | object[] | N | 열린 점검 전체, 접수 시각·점검 번호순 |
| 200 | data[].openInspections[].inspectionId | string | N | 점검 번호 |
| 200 | data[].openInspections[].inspectionDate | string | N | Rental 점검 기준일 |
| 200 | data[].openInspections[].issueType | string | N | NO_BEACON 비콘 없는 임시잠금, UNVERIFIED 비콘 확인 불가 |
| 200 | data[].openInspections[].caseCount | integer | N | 이상 건수 1 이상 |
| 200 | data[].openInspections[].evidenceSummary | string | N | 기준일 · 최근 1시간 이상 종류와 건수. 그날 먼저 기준을 충족한 종류 하나만 설명하며 원문·개인정보 제외 |
| 200 | data[].openInspections[].receivedAt | string | N | Station 최초 접수 시각 |
| 200 | data[].openInspections[].status | string | N | OPEN 열림 |
| 200 | page | object | N | 목록 조회 정보 |
| 200 | page.nextCursor | string | Y | 다음 위치, 더 없으면 null |
| 200 | page.size | integer | N | 이번 조회의 적용 상한 |

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
| --- | --- | --- | --- |
| 400 | STN_INVALID_INPUT | 커서·페이지 크기 오류 | F-STN-04 입력 · 공통 설계 6.3 |

**요청 예시**

```http
GET /admin/station/beacon-installations?size=20 HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
```

**응답 예시**

```json
{
  "data": [
    {
      "stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
      "stationName": "가람역",
      "latitude": 37.5665,
      "longitude": 126.978,
      "beacons": [
        {
          "beaconId": "001-B017",
          "installedAt": "2026-12-16T10:00:00+09:00"
        }
      ],
      "openInspections": [
        {
          "inspectionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632001",
          "inspectionDate": "2026-12-18",
          "issueType": "NO_BEACON",
          "caseCount": 3,
          "evidenceSummary": "2026-12-18 · 최근 1시간 비콘 없는 임시잠금 3건",
          "receivedAt": "2026-12-18T10:30:00+09:00",
          "status": "OPEN"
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

<a id="api-stn-09" name="api-stn-09"></a>

### 2.9 API-STN-09 한 곳의 설치 현황과 점검 확인

- GET `/admin/station/stations/{stationId}/beacon-installations` · F-STN-04 대여소 비콘 관리 · D-STN-05·10·29·32
- 관할 F-STN-04 권한자 · 알림에서 열면 대여소와 점검 번호를 함께 조회해 현재 처리 상태를 표시한다. 이미 종료된 건도 해당 번호로는 상태를 확인한다. 조회로 재접수하거나 다시 열지 않는다. `openInspections`에서 사라졌다고 종료 결과를 추정하지 않는다. `selectedInspection`이 CLOSED이면 결과·처리 시각을 표시하고 종료 요청을 보내지 않는다.

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
| --- | --- | --- | --- | --- | --- |
| header | Authorization | string | Y | 관리자 세션 | Bearer 토큰, Gateway가 매번 검증 |
| header | X-Tenant-ID | string | Y | 대상 지자체 | 001~999, 자기 지역 |
| path | stationId | string | Y | 대여소 번호 | 지자체 접두어와 UUIDv7 |
| query | inspectionId | string | N | 알림이 가리킨 점검 건 | 소문자 UUIDv7, 해당 지점 소속 |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
| --- | --- | --- | --- | --- |
| 200 | data | object | N | 관할 지점의 설치와 점검 현황 |
| 200 | data.stationId | string | N | 대여소 번호 |
| 200 | data.stationName | string | N | 대여소 이름 |
| 200 | data.latitude | number | N | 등록 위도 |
| 200 | data.longitude | number | N | 등록 경도 |
| 200 | data.beacons | object[] | N | 현재 설치한 장치만 번호순, 없으면 빈 배열 |
| 200 | data.beacons[].beaconId | string | N | 전체 고정 번호 |
| 200 | data.beacons[].installedAt | string | N | Station 설치 반영 시각 |
| 200 | data.openInspections | object[] | N | 열린 점검 전체, 접수 시각·점검 번호순 |
| 200 | data.openInspections[].inspectionId | string | N | 점검 번호 |
| 200 | data.openInspections[].inspectionDate | string | N | Rental 점검 기준일 |
| 200 | data.openInspections[].issueType | string | N | NO_BEACON 비콘 없는 임시잠금, UNVERIFIED 비콘 확인 불가 |
| 200 | data.openInspections[].caseCount | integer | N | 이상 건수 1 이상 |
| 200 | data.openInspections[].evidenceSummary | string | N | 기준일 · 최근 1시간 이상 종류와 건수. 그날 먼저 기준을 충족한 종류 하나만 설명하며 원문·개인정보 제외 |
| 200 | data.openInspections[].receivedAt | string | N | Station 최초 접수 시각 |
| 200 | data.openInspections[].status | string | N | OPEN 열림 |
| 200 | data.selectedInspection | object | Y | 번호를 지정했을 때의 현재 상태. 번호 생략 시 null |
| 200 | data.selectedInspection.inspectionId | string | N | 지정한 점검 건 번호 |
| 200 | data.selectedInspection.status | string | N | OPEN 또는 CLOSED |
| 200 | data.selectedInspection.resolution | string | Y | 열린 건은 null, 종료 시 NO_ISSUE, OTHER, REPLACED |
| 200 | data.selectedInspection.closedAt | string | Y | 열린 건은 null, 종료 시 처리 시각 |

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
| --- | --- | --- | --- |
| 404 | STN_INSPECTION_NOT_FOUND | 관할 밖·없는 점검 또는 지점 불일치 | F-STN-04 E1 |
| 404 | STN_STATION_NOT_FOUND | 관할 지점 없음 | F-STN-04 입력 · 관할 확인 |

**요청 예시**

```http
GET /admin/station/stations/001-0193d4e7-1da0-7fa4-a501-f4c7b1632001/beacon-installations?inspectionId=0193d4e7-1da0-7fa4-a501-f4c7b1632002 HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
```

**응답 예시**

```json
{
  "data": {
    "stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
    "stationName": "가람역",
    "latitude": 37.5665,
    "longitude": 126.978,
    "beacons": [
      {
        "beaconId": "001-B017",
        "installedAt": "2026-12-16T10:00:00+09:00"
      }
    ],
    "openInspections": [
      {
        "inspectionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632003",
        "inspectionDate": "2026-12-19",
        "issueType": "UNVERIFIED",
        "caseCount": 2,
        "evidenceSummary": "2026-12-19 · 최근 1시간 비콘 확인 불가 2건",
        "receivedAt": "2026-12-19T10:30:00+09:00",
        "status": "OPEN"
      }
    ],
    "selectedInspection": {
      "inspectionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632002",
      "status": "CLOSED",
      "resolution": "NO_ISSUE",
      "closedAt": "2026-12-18T10:00:00+09:00"
    }
  }
}
```

<a id="api-stn-10" name="api-stn-10"></a>

### 2.10 API-STN-10 점검 결과 기록과 종료

- POST `/admin/station/inspections/{inspectionId}/closures` · F-STN-04 대여소 비콘 관리 · D-STN-05·10·29
- 관할 F-STN-04 권한자 · 열린 점검만 처리한다. 지점 단위로 접수·수동 종료·자동 종료를 순서대로 반영하고 처리자와 시각을 남긴다. 결과로 장치·운영 상태를 바꾸지 않는다. 무응답이거나 `STN_INSPECTION_CLOSED`를 받으면 원래 `stationId`와 `inspectionId`로 API-STN-09를 조회한다.

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
| --- | --- | --- | --- | --- | --- |
| header | Authorization | string | Y | 관리자 세션 | Bearer 토큰, Gateway가 매번 검증 |
| header | X-Tenant-ID | string | Y | 대상 지자체 | 001~999, 자기 지역 |
| path | inspectionId | string | Y | 점검 건 번호 | 관할 점검 UUIDv7 |
| body | resolution | string | Y | 처리 결과 | NO_ISSUE 이상 없음, OTHER 기타. REPLACED는 자동 처리 전용 |
| body | memo | string | Y | 처리 메모 | 두 결과 모두 공백만 입력 금지 |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
| --- | --- | --- | --- | --- |
| 200 | data | object | N | 처리 결과 |
| 200 | data.inspectionId | string | N | 처리한 번호 |
| 200 | data.status | string | N | CLOSED |
| 200 | data.resolution | string | N | NO_ISSUE 또는 OTHER |
| 200 | data.closedAt | string | N | 처리 완료 시각 |

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
| --- | --- | --- | --- |
| 404 | STN_INSPECTION_NOT_FOUND | 관할 밖·없는 점검 또는 지점 불일치 | F-STN-04 E1 |
| 409 | STN_INSPECTION_CLOSED | 이미 수동·자동 종료된 점검 | F-STN-04 E1 |
| 400 | STN_INVALID_INPUT | 결과·메모 누락 또는 자동 처리 코드 입력 | F-STN-04 입력 · 공통 설계 6.3 |

**요청 예시**

```http
POST /admin/station/inspections/0193d4e7-1da0-7fa4-a501-f4c7b1632002/closures HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
Content-Type: application/json

{
  "resolution": "NO_ISSUE",
  "memo": "현장에서 정상 신호 확인"
}
```

**응답 예시**

```json
{
  "data": {
    "inspectionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632002",
    "status": "CLOSED",
    "resolution": "NO_ISSUE",
    "closedAt": "2026-12-18T10:00:00+09:00"
  }
}
```

## 3. 내부 API

내부 인증이 없거나 올바르지 않으면 401 `STN_INTERNAL_AUTH_REQUIRED`로 거절한다. 별도 장애 코드가 없는 일시 장애는 503 `STN_SERVICE_UNAVAILABLE`로 응답한다. 6장의 공통 오류 기준을 적용한다.

`http://station.region-001`처럼 공통 모듈이 지역별 주소를 구성한다. 호출 서비스명·내부 토큰과 검증된 배포 범위를 함께 확인한다. 지역 호출은 자기 지역으로 제한하고 중앙 Tenant·Simulator도 한 번에 한 지역씩 지정한다. Feign으로 받은 요청 안에서 다른 서비스를 다시 호출하지 않는다. 기본 제한 시간은 3초다. 멱등 키가 있는 요청만 통신 계층에서 재시도하며 조회 실패 후 업무상 재확인은 아래 규칙을 따른다.

**S1 일괄 작업 접수·결과 확인·재개(공통 흐름) · API-STN-11~13**

[Integration F-ITG-03·04 파일 검증과 자산 반영](../integration/Integration_API명세서.md#33-integration이-호출하는-서비스)에서 대여소·자전거 파일을 함께 검증한 뒤 대여소부터 보낸다. 비콘 목록과 설치 매핑은 서로 다른 제출이다. `jobId`는 작업, `submissionId`는 제출 전체, `stage`는 처리 단계를 가리킨다. 같은 제출의 자전거 단계는 별도 Bike API가 맡는다.

- Integration만 신규 접수 및 반영·재개·재시도가 독립 작업일 때마다 시작 직전 API-TNT-29를 한 번 확인한다. 허용 여부를 모르면 전송하지 않는다. 신규·관리자 요청은 거절하고 접수된 자동 작업은 보류 후 다시 확인한다(S1 E3). 기존 결과 조회에는 이 검사를 하지 않는다.
- Station은 추가 저장 직전마다 자기 지역의 실제 종료 차단을 확인한다. 예정만으로 차단하지 않으며 운영 중지는 계속 처리한다. 종료 확정과 저장 시작을 직렬화하고 시작한 저장은 결과까지 확인한다. 종료 후에는 원래 지역·단계·작업으로 결과만 확인한다. 다른 지역 번호로 이전하지 않는다. 접수·재개는 기존 기록과 먼저 대조한다. 종료 전 확정된 동일 접수는 종료 뒤에도 최초 202만 돌려주고 추가 저장하지 않는다.
- 호출자·API·지역·작업·단계·묶음 또는 순번으로 중복을 확인한다. 최초 내용과 확정된 접수 결과를 유지한다. 202는 접수 확인이며 행별 성공은 API-STN-13에서 판별한다. 무응답이면 미확정으로 두고 기존 결과부터 확인한다. 진행 중·일시 장애는 최종 거절로 고정하지 않는다.
- 새 순번을 접수할 때 대상 행을 고정한다. 처리 도중 Pod가 중단되면 작업 잠금을 다시 얻은 쪽이 완료 여부와 종료 차단을 확인하고 같은 순번에서 미완료 단위만 복구한다. 행별 저장과 결과는 함께 확정한다. 미완료 저장은 DB 세션 종료 시 롤백된다. 진행 중 저장 수는 실제 저장 트랜잭션을 기준으로 확인한다. 한 지점의 설치·철거는 같은 트랜잭션을 쓴다.

<a id="api-stn-11" name="api-stn-11"></a>

### 3.1 API-STN-11 검증된 자료 묶음 접수

- POST `/internal/station/import-jobs/{jobId}/batches` · F-STN-05 검증된 대여소 일괄 등록 · F-STN-10 검증된 비콘 목록·설치 매핑 반영 · D-STN-04·07·14·26·27·28·34
- integration · 1~5,000행을 한 묶음으로 접수한다. 제출당 작업 번호 하나를 사용한다. 첫 묶음으로 제출·단계·전체 묶음 수를 고정한다. 모든 묶음이 도착해야 처리한다. 같은 묶음은 행 순서까지 비교해 최초 접수 결과만 반환한다. 무응답이면 결과를 조회하고 등록이 계속 허용될 때만 빠진 묶음을 같은 키로 보낸다.
- 원본 파일에서 대여소는 sourceStationId, 두 비콘 단계는 beaconId를 sourceKey로 보낸다. 앞뒤 공백을 제거하고 앞자리 0을 유지한다. 비콘 번호는 앞에 지역 번호를 덧붙이지 않는다. 같은 작업에서 원본 키는 유일해야 하고 매핑의 지점 번호는 반복 가능하다. 파일 열과 형식은 Integration 부록 B.4를 따른다. 같은 묶음을 재전송할 때는 행 번호와 배열 순서를 유지한다. JSON 객체의 필드 순서는 비교하지 않는다.

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
| --- | --- | --- | --- | --- | --- |
| header | X-Tenant-ID | string | Y | 대상 지자체 | 001~999, 자기 지역 |
| header | X-Internal-Service | string | Y | 호출 서비스 | integration |
| header | X-Internal-Token | string | Y | 내부 인증 | 공통 규격 3장, 호출자·배포 범위 확인 |
| header | X-Request-ID | string | Y | 추적 번호 | 상위 호출에서 인계, 최초 호출은 생성 |
| header | Idempotency-Key | string | Y | 중복 요청 구분 | {jobId}:{stage}:batch:{batchNo} |
| path | jobId | string | Y | Integration 작업 번호 | UUIDv7 |
| body | submissionId | string | Y | 제출 번호 | UUIDv7, 최초 제출과 일치 |
| body | stage | string | Y | 작업 단계 | STATION 대여소, BEACON 비콘 목록, MAPPING 설치 매핑 |
| body | batchNo | integer | Y | 묶음 번호 | 1~batchCount |
| body | batchCount | integer | Y | 전체 묶음 수 | 1~5,000. 기존 작업이 상한을 초과하면 결과 조회 시 STN_IMPORT_CONFLICT를 반환하며 누락 번호를 잘라 보내지 않는다. |
| body | rows | object[] | Y | 검증한 원본 행 | 1~5,000행, 원본 순서 |
| body | rows[].rowNo | integer | Y | Integration의 CSV 원본 행 번호 | 헤더 1행, 첫 데이터부터 2 이상, 따옴표 안의 줄바꿈은 같은 행, 작업 내 유일하며 묶음마다 초기화하지 않음 |
| body | rows[].sourceKey | string | Y | 원본 구분값 | 대여소는 앞뒤 공백을 제거한 UTF-8 1~2,048바이트, 비콘은 전체 고정 번호 |
| body | rows[].stationName | string | 조건부 | 대여소 이름 | STATION 전용 · 앞뒤 공백 제거 후 빈 값 금지 |
| body | rows[].address | string | 조건부 | 표시 주소 | STATION 전용 · 공백만 입력 금지 |
| body | rows[].latitude | number | 조건부 | 위도 | STATION 전용 · −90~90 |
| body | rows[].longitude | number | 조건부 | 경도 | STATION 전용 · −180~180 |
| body | rows[].districtCode | string | 조건부 | 자치구 코드(숫자 5자리) | STATION 전용 · 소속 지자체의 유효한 코드 |
| body | rows[].adminDongCode | string | 조건부 | 행정동 코드(숫자 10자리) | STATION 전용 · 해당 자치구와 유효한 조합 |
| body | rows[].rackCount | integer | 조건부 | 거치대 수 | STATION 전용 · 1 이상 |
| body | rows[].operatingHours | string | N | 운영시간 안내 | STATION 전용 · 미제공 시 null |
| body | rows[].closedDays | string | N | 휴무 안내 | STATION 전용 · 미제공 시 null |
| body | rows[].stationId | string | 조건부 | 설치·철거 대상 | MAPPING 필수, 발급 대여소 번호 |
| body | rows[].action | string | 조건부 | 설치 구분 | MAPPING 필수, 설치 INSTALL, 철거 REMOVE |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
| --- | --- | --- | --- | --- |
| 202 | data | object | N | 접수 결과 |
| 202 | data.jobId | string | N | 작업 번호 |
| 202 | data.stage | string | N | 해당 단계 |
| 202 | data.accepted | boolean | N | 접수한 요청이면 true |
| 202 | data.batchNo | integer | N | 접수한 묶음 번호 |

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
| --- | --- | --- | --- |
| 400 | STN_INVALID_INPUT | 필드의 널 문자(U+0000), 키 형식·길이·묶음 범위·행 수·단계별 필드 오류 | F-STN-05·10 S1 1단계 · 공통 설계 6.3 |
| 409 | STN_IMPORT_CONFLICT | 같은 제출의 다른 작업 번호, 기존 지역·제출·단계·묶음 수·행 순서·내용 충돌 또는 묶음 간 원본 행 번호·키 중복 | F-STN-05·10 S1 E1 |
| 409 | STN_REGISTRATION_BLOCKED | 실제 종료 확인 후 신규 저장 시도 | F-STN-05 E2 · F-STN-10 E5 · S1 E2 |
| 503 | STN_IMPORT_UNAVAILABLE | 작업 기록 또는 종료 차단 확인 불가 | F-STN-05 E3 · F-STN-10 E5 · S1 E2 |

**요청 예시**

```http
POST /internal/station/import-jobs/0193d4e7-1da0-7fa4-a501-f4c7b1632003/batches HTTP/1.1
X-Tenant-ID: 001
X-Internal-Service: integration
X-Internal-Token: <internal-token>
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632111
Idempotency-Key: 0193d4e7-1da0-7fa4-a501-f4c7b1632003:STATION:batch:1
Content-Type: application/json

{
  "submissionId": "0193d4e7-1da0-7fa4-a501-f4c7b1632004",
  "stage": "STATION",
  "batchNo": 1,
  "batchCount": 1,
  "rows": [
    {
      "rowNo": 2,
      "sourceKey": "S01",
      "stationName": "가람역",
      "address": "가람로 12",
      "latitude": 37.5665,
      "longitude": 126.978,
      "districtCode": "11110",
      "adminDongCode": "1111051500",
      "rackCount": 12,
      "operatingHours": "06:00~23:00",
      "closedDays": null
    }
  ]
}
```

**응답 예시**

```json
{
  "data": {
    "jobId": "0193d4e7-1da0-7fa4-a501-f4c7b1632003",
    "stage": "STATION",
    "batchNo": 1,
    "accepted": true
  }
}
```

**비콘 등록과 설치 요청의 차이**

아래 두 예시는 요청 본문의 `rows` 배열에 넣을 행 한 개씩이다. `stage`가 달라지면 해당 단계의 멱등 키를 사용한다.

- `BEACON` · 고정 비콘 번호를 등록한다. `sourceKey`에 파일의 `beaconId`를 넣는다.

```json
{
  "rowNo": 2,
  "sourceKey": "001-B017"
}
```

- `MAPPING` · 등록한 비콘을 대여소에 설치한다. 철거 요청은 `action`에 `REMOVE`를 넣는다.

```json
{
  "rowNo": 2,
  "sourceKey": "001-B017",
  "stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
  "action": "INSTALL"
}
```

<a id="api-stn-12" name="api-stn-12"></a>

### 3.2 API-STN-12 미등록 행 재개

- POST `/internal/station/import-jobs/{jobId}/resumptions` · F-STN-05 검증된 대여소 일괄 등록 · F-STN-10 검증된 비콘 목록·설치 매핑 반영 · D-STN-07·14·19·23·34
- integration · 원인이 해소되고 미등록이 확인된 행만 기존 원본으로 재개한다. 새 순번의 대상을 고정하고 기존 성공과 번호는 유지한다. 같은 순번의 다른 행 집합은 먼저 거절한다. 이미 받은 순번은 기존 접수 결과만 반환한다. 접수 이력이 없는 이전 순번은 실행하지 않고 202와 accepted=false를 반환한다. 상세는 API-STN-13에서 확인한다. 새 순번에 기존 성공 행이 하나라도 있으면 요청 전체를 거절한다. 마지막 접수 순번과 행별 결과는 유지한다. Integration은 거절된 순번을 재사용하지 않는다. API-STN-13의 마지막 페이지까지 대조한 뒤 원인이 해소된 미등록 행만 새 순번과 새 멱등 키로 보낸다. 대상이 없으면 재개하지 않는다.
- 한 순번에 1~5,000개까지 지정한다. 앞 순번의 결과를 전부 대조하고 남은 행은 같은 작업의 다음 순번으로 보낸다. 한 지점에서 함께 교체할 미등록 행은 나누지 않는다. 남은 자리에 들어가지 않으면 다음 순번으로 함께 넘긴다. 한 지점의 교체만으로 상한을 넘으면 해당 지점을 보류하고 자료를 확인한다.
- 무응답이면 결과부터 조회한다. 이전 순번의 실패를 이번 요청의 실패로 간주하지 않는다. 등록 허용과 미접수가 확인된 동안만 같은 키·순번·대상으로 재확인한다. 자료 변경은 새 제출로 처리한다.

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
| --- | --- | --- | --- | --- | --- |
| header | X-Tenant-ID | string | Y | 대상 지자체 | 001~999, 자기 지역 |
| header | X-Internal-Service | string | Y | 호출 서비스 | integration |
| header | X-Internal-Token | string | Y | 내부 인증 | 공통 규격 3장, 호출자·배포 범위 확인 |
| header | X-Request-ID | string | Y | 추적 번호 | 상위 호출에서 인계, 최초 호출은 생성 |
| header | Idempotency-Key | string | Y | 중복 요청 구분 | {jobId}:{stage}:resume:{resumeSeq} |
| path | jobId | string | Y | Integration 작업 번호 | UUIDv7 |
| body | stage | string | Y | 작업 단계 | STATION 대여소, BEACON 비콘 목록, MAPPING 설치 매핑 |
| body | resumeSeq | integer | Y | 재개 순번 | 최초 실행 0을 제외한 양수, 새 실행은 이전 순번보다 큼. 성공 행 혼합으로 거절된 순번은 건너뜀 |
| body | sourceKeys | string[] | Y | 재개할 행의 원본 키 | 기존 키 1~5,000개, 대여소는 각각 UTF-8 1~2,048바이트, 비콘은 고정 번호 형식, 중복 금지, 같은 지점 교체 행은 함께 지정 |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
| --- | --- | --- | --- | --- |
| 202 | data | object | N | 접수 결과 |
| 202 | data.jobId | string | N | 작업 번호 |
| 202 | data.stage | string | N | 해당 단계 |
| 202 | data.accepted | boolean | N | 신규·기존 접수는 true, 접수 이력 없는 과거 순번은 false |
| 202 | data.resumeSeq | integer | N | 요청한 재개 순번. accepted=false인 경우에도 요청값을 돌려준다 |

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
| --- | --- | --- | --- |
| 400 | STN_INVALID_INPUT | 필드의 널 문자(U+0000), 빈 대상·5,000개 초과·중복·잘못된 순번 또는 키 | F-STN-05·10 S1 4단계 · 공통 설계 6.3 |
| 409 | STN_IMPORT_CONFLICT | 기존 지역·제출·단계·묶음 수·행 순서나 내용 충돌 또는 같은 순번으로 다른 대상 요청 | F-STN-05·10 S1 E1 |
| 409 | STN_REGISTRATION_BLOCKED | 실제 종료 확인 후 신규 저장 시도 | F-STN-05 E2 · F-STN-10 E5 · S1 E2 |
| 503 | STN_IMPORT_UNAVAILABLE | 작업 기록 또는 종료 차단 확인 불가 | F-STN-05 E3 · F-STN-10 E5 · S1 E2 |
| 409 | STN_RESUME_UNAVAILABLE | 미접수 작업·누락 묶음·앞 실행 진행 중·이미 성공한 행을 새 순번에 포함·대상 미확정·교체 행 일부 누락 또는 원본에 없는 키 | F-STN-05·10 S1 E2·E4 |

**요청 예시**

```http
POST /internal/station/import-jobs/0193d4e7-1da0-7fa4-a501-f4c7b1632003/resumptions HTTP/1.1
X-Tenant-ID: 001
X-Internal-Service: integration
X-Internal-Token: <internal-token>
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632112
Idempotency-Key: 0193d4e7-1da0-7fa4-a501-f4c7b1632003:STATION:resume:1
Content-Type: application/json

{
  "stage": "STATION",
  "resumeSeq": 1,
  "sourceKeys": [
    "S01"
  ]
}
```

**응답 예시**

```json
{
  "data": {
    "jobId": "0193d4e7-1da0-7fa4-a501-f4c7b1632003",
    "stage": "STATION",
    "resumeSeq": 1,
    "accepted": true
  }
}
```

<a id="api-stn-13" name="api-stn-13"></a>

### 3.3 API-STN-13 진행 상황과 행별 결과

- GET `/internal/station/import-jobs/{jobId}/results` · F-STN-05 검증된 대여소 일괄 등록 · F-STN-10 검증된 비콘 목록·설치 매핑 반영 · D-STN-07·14·19·23
- integration · 원래 지자체·작업·단계를 지정하고 재개 순번은 보내지 않는다. 진행 중에는 누락 번호·완료 수를 확인한다. 완료·보류·종료 차단 시 원본 순서대로 행마다 마지막 결과를 최대 5,000행씩 조회한다. 이전 순번에 성공한 행은 최초 발급 번호와 그 순번을 유지한다. 다음 위치는 작업·단계·순번에 묶는다. 순번이 바뀌면 첫 페이지부터 다시 읽는다.
- 무응답·행 누락·접수 없음·오래된 순번의 실패만으로 미등록을 확정하지 않는다. 결과를 모르는 행은 같은 작업에서 재조회한다. 응답이 충돌하면 담당자가 확인하고, 원래 지역 철거가 확인되면 정기 조회를 멈춘다.

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
| --- | --- | --- | --- | --- | --- |
| header | X-Tenant-ID | string | Y | 대상 지자체 | 001~999, 자기 지역 |
| header | X-Internal-Service | string | Y | 호출 서비스 | integration |
| header | X-Internal-Token | string | Y | 내부 인증 | 공통 규격 3장, 호출자·배포 범위 확인 |
| header | X-Request-ID | string | Y | 추적 번호 | 상위 호출에서 인계, 최초 호출은 생성 |
| path | jobId | string | Y | Integration 작업 번호 | UUIDv7 |
| query | stage | string | Y | 작업 단계 | STATION 대여소, BEACON 비콘 목록, MAPPING 설치 매핑 |
| query | cursor | string | N | 다음 위치 | 처음은 생략, 직전 page.nextCursor 그대로 |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
| --- | --- | --- | --- | --- |
| 200 | data | object | N | 진행 상황과 결과 |
| 200 | data.jobId | string | N | 원래 작업 번호 |
| 200 | data.stage | string | N | 조회 단계 |
| 200 | data.status | string | N | NOT_RECEIVED 미접수, RECEIVING 묶음 수신, PROCESSING 실행 대기·진행·보류, COMPLETED 결과 확정, BLOCKED 종료 차단 |
| 200 | data.lastResumeSeq | integer | Y | 작업·단계별로 접수해 처리에 반영한 가장 큰 재개 순번. 최초 0, 미접수 null. 행별 완료 여부는 rows에서 확인 |
| 200 | data.missingBatchNos | integer[] | N | 확인된 누락 묶음 번호 오름차순. 미접수로 전체 수를 모르면 빈 배열 |
| 200 | data.completedCount | integer | N | 현재까지 결과가 확정된 원본 행 수, 재개 중복 제외 |
| 200 | data.writesBlocked | boolean | N | 실제 종료를 확인하고 지연 도착분까지 저장 차단했을 때만 true |
| 200 | data.inFlightWrites | integer | Y | 해당 지역·단계에서 진행 중인 저장 수. 실제 종료와 차단 확정 전 확인할 수 없으면 null. 확정 후 확인 불가면 503, 진행 중인 저장이 없다고 확인한 경우만 0 |
| 200 | data.stageNotRegistered | boolean | N | 단계 전체 미등록이 확정된 경우만 true |
| 200 | data.rows | object[] | N | 원본 순서 최대 5,000행, 미접수·수신 중·실행 중 결과 미제공 시 빈 배열 |
| 200 | data.rows[].rowNo | integer | N | Integration이 보낸 CSV 원본 행 번호 |
| 200 | data.rows[].sourceKey | string | N | 원본 대여소 식별값 또는 비콘 번호 |
| 200 | data.rows[].resumeSeq | integer | N | 해당 결과가 나온 순번 |
| 200 | data.rows[].status | string | N | PENDING 대기, RUNNING 처리 중, HELD 확인 보류, SUCCEEDED 성공, FAILED 실패, NOT_REGISTERED 최종 미등록 |
| 200 | data.rows[].stationId | string | Y | STATION 성공 시 발급 번호, 그 외 null |
| 200 | data.rows[].beaconStatus | string | Y | BEACON·MAPPING 성공 당시 UNINSTALLED 미설치, INSTALLED 설치, REMOVED 철거 중 하나. 다른 경우 null |
| 200 | data.rows[].failureReason | string | Y | 실패·보류·차단 사유 코드, 그 외 null |
| 200 | data.rows[].notRegistered | boolean | N | 해당 행의 최종 미등록 근거가 모두 확인된 경우만 true |
| 200 | page | object | N | 목록 조회 정보 |
| 200 | page.nextCursor | string | Y | 다음 위치, 더 없으면 null |
| 200 | page.size | integer | N | 이번 조회의 적용 상한 |

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
| --- | --- | --- | --- |
| 400 | STN_INVALID_INPUT | 단계 또는 커서 형식 오류 | F-STN-05·10 S1 E2 |
| 409 | STN_IMPORT_CONFLICT | 기존 작업의 단계와 다름 | F-STN-05·10 S1 E1 |
| 409 | STN_RESULT_CURSOR_CHANGED | 이전 실행의 커서로 조회 | F-STN-05·10 S1 2단계 |
| 503 | STN_IMPORT_UNAVAILABLE | 작업 기록·종료 차단 또는 차단 확정 후 진행 중인 저장 수 확인 불가 | F-STN-05 E3 · F-STN-10 E5 · S1 E2 |
| 200 | STN_STATION_DUPLICATE | 같은 이름과 좌표의 미폐쇄 지점 존재 | F-STN-05 E1 |
| 200 | STN_AREA_MISMATCH | 반영 시점에 코드 조합 무효 | F-STN-05 E4 |
| 200 | STN_BEACON_REGION_MISMATCH | 다른 지역의 비콘 목록 행 | F-STN-10 E1 |
| 200 | STN_BEACON_UNAVAILABLE | 미등록·타 지역·타 지점 설치·철거 완료 또는 미설치 철거 | F-STN-10 E2 |
| 200 | STN_MAPPING_TARGET_INVALID | 타 지역 지점에 설치·철거 또는 폐쇄 지점에 설치 | F-STN-10 E3 |
| 200 | STN_MAPPING_STATION_NOT_FOUND | 지역 내 미등록 대여소 설치·철거 | F-STN-10 E3 |
| 200 | STN_LAST_BEACON_REQUIRED | 운영·일시 중지 지점에 남는 장치가 없음 | F-STN-10 E4 |
| 200 | STN_WRITE_BLOCKED | 실제 운영 종료로 추가 저장 차단 | F-STN-05 E2 · F-STN-10 E5 |
| 200 | STN_ROW_HELD | 등록 기록·관할 기준표·종료 증빙 확인 보류 | F-STN-05 E3 · F-STN-10 E3 · F-STN-10 E5 |

**요청 예시**

```http
GET /internal/station/import-jobs/0193d4e7-1da0-7fa4-a501-f4c7b1632003/results?stage=STATION HTTP/1.1
X-Tenant-ID: 001
X-Internal-Service: integration
X-Internal-Token: <internal-token>
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632113
```

**응답 예시**

```json
{
  "data": {
    "jobId": "0193d4e7-1da0-7fa4-a501-f4c7b1632003",
    "stage": "STATION",
    "status": "COMPLETED",
    "lastResumeSeq": 1,
    "missingBatchNos": [],
    "completedCount": 1,
    "writesBlocked": false,
    "inFlightWrites": null,
    "stageNotRegistered": false,
    "rows": [
      {
        "rowNo": 2,
        "sourceKey": "S01",
        "resumeSeq": 1,
        "status": "SUCCEEDED",
        "stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
        "beaconStatus": null,
        "failureReason": null,
        "notRegistered": false
      }
    ]
  },
  "page": {
    "nextCursor": null,
    "size": 5000
  }
}
```

**미등록 판정과 작업 단위**

1. 실제 운영 종료와 늦은 요청까지의 저장 차단을 확인하고 진행 중 저장이 0건이며 원래 작업·단계의 해당 행에 저장 이력이 없을 때만 최종 미등록이다. 이전 순번 실패가 있거나 미접수로 순번이 없어도 이 기준을 적용한다. 미접수·일부 묶음 접수를 포함해 해당 단계에서 한 행도 저장된 적 없음을 위 조건으로 확인한 경우에만 `stageNotRegistered=true`로 보낸다. `inFlightWrites=null`이거나 누락 묶음만 확인한 경우에는 미등록으로 확정할 수 없다. 기존 성공과 다른 단계는 유지한다. 종료 뒤에는 등록·재개·자전거 단계 전송을 멈춘다(S1 E2).
2. STATION은 같은 지역의 폐쇄되지 않은 지점과 앞뒤 공백 제거 후 이름·저장 정밀도 좌표가 모두 같을 때 그 행만 거절한다. 같은 작업에서 먼저 등록된 지점도 비교한다. 새 지점은 설치 대기·초기 0대다. 모든 대여소 결과를 확인하면 일부 행 실패가 있어도 등록이 허용되고 자전거 대상 행이 있을 때만 Bike 등록을 진행한다. 실패 행이 남으면 제출을 반영 보류한다.
3. BEACON은 처음 등록한 장치를 미설치로 두며 기존 번호는 설치·철거 이력을 유지하고 성공 처리한다. MAPPING은 지점부터 확인하고 무효 장치 행을 제외한다. 지점별로 모든 묶음의 설치·철거를 합산한다. 운영·일시 중지 지점에서 마지막 비콘이 사라지면 해당 지점의 모든 행을 실패 처리하고 원래 설치를 유지한다. 지점을 읽지 못한 경우 미등록으로 추정하지 않는다. 두 단계 모두 결과 확인에는 성공 당시 비콘 상태를 사용한다. 이후 다른 작업으로 설치·철거돼도 소급 변경하지 않는다.
4. 폐쇄 지점에는 철거만 허용한다. 폐쇄되지 않은 같은 지점의 같은 설치 재요청은 설치 시각을 유지하고 성공 처리한다. 실제 새 설치는 열린 점검을 모두 REPLACED로 닫고 설치 대기만 운영으로 바꾼다. 철거한 장치는 다시 설치할 수 없다. 목록 등록·철거만으로 닫지 않는다. 변경된 지점만 버전을 한 번 올리고 최종 상태를 발행한다.

<a id="api-stn-14" name="api-stn-14"></a>

### 3.4 API-STN-14 운영 준비 수량 확인

- GET `/internal/station/readiness-checks` · F-STN-07 Tenant 활성화·재개 점검 응답 · D-STN-05·06·11·16
- tenant · 최초 활성화·재개 전 운영 중이며 현재 비콘이 설치된 지점만 한 곳씩 센다. 두 번째 수는 그중 정상 재고 1대 이상인 지점의 수다. 확인된 지점만으로 1곳 이상이면 그 수를 보낸다. 집계 대상이 0곳으로 확정되면 두 값 모두 0이다. 두 값은 같은 조회 시점 기준으로 계산한다.
- 각 1곳 이상 판정과 다른 항목 점검은 Tenant가 한다. 항목별 최대 5초, 전체 6초 한도다. 무응답이면 확인 불가로 미통과하고 재점검한다. Station은 Integration·Rental을 호출하지 않는다.

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
| --- | --- | --- | --- | --- | --- |
| header | X-Tenant-ID | string | Y | 대상 지자체 | 001~999, 자기 지역 |
| header | X-Internal-Service | string | Y | 호출 서비스 | tenant |
| header | X-Internal-Token | string | Y | 내부 인증 | 공통 규격 3장, 호출자·배포 범위 확인 |
| header | X-Request-ID | string | Y | 추적 번호 | 상위 호출에서 인계, 최초 호출은 생성 |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
| --- | --- | --- | --- | --- |
| 200 | data | object | N | 지자체별 준비 수량 |
| 200 | data.operatingStationCount | integer | Y | 현재 비콘이 설치된 운영 지점 수, 대상 집계 실패 시 null |
| 200 | data.availableStationCount | integer | Y | 그중 대여 가능 지점 수, 대상 집계 실패 또는 확인된 곳이 0이고 나머지 재고 누락·지연 시 null |

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
| --- | --- | --- | --- |
| 200 | — | 재고만 불확실하면 두 번째 값, 대상 집계 실패 시 둘 다 null | F-STN-07 E1 |
| 무응답 | — | 항목별 제한 시간 초과, 확인 불가 | F-STN-07 E2 |
| 403 | STN_FORBIDDEN | 대상 지역 불일치, 집계하지 않음 | F-STN-07 E3 |

**요청 예시**

```http
GET /internal/station/readiness-checks HTTP/1.1
X-Tenant-ID: 001
X-Internal-Service: tenant
X-Internal-Token: <internal-token>
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632114
```

**응답 예시**

```json
{
  "data": {
    "operatingStationCount": 2,
    "availableStationCount": null
  }
}
```

<a id="api-stn-15" name="api-stn-15"></a>

### 3.5 API-STN-15 대여소 번호와 버전 목록

- GET `/internal/station/station-versions` · F-STN-11 사본 대조용 조회 · D-STN-15·25
- rental·field-ops·prediction·simulator · 폐쇄 포함 전체 지점을 대여소 번호순으로 최대 5,000곳씩 제공한다. 무응답이면 기존 사본을 유지한다. Field Ops는 실패한 구간부터, Rental·Prediction·Simulator는 1시간(안) 뒤 다시 확인한다.

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
| --- | --- | --- | --- | --- | --- |
| header | X-Tenant-ID | string | Y | 대상 지자체 | 001~999, 자기 지역 |
| header | X-Internal-Service | string | Y | 호출 서비스 | rental·field-ops·prediction·simulator |
| header | X-Internal-Token | string | Y | 내부 인증 | 공통 규격 3장, 호출자·배포 범위 확인 |
| header | X-Request-ID | string | Y | 추적 번호 | 상위 호출에서 인계, 최초 호출은 생성 |
| query | cursor | string | N | 다음 위치 | 처음은 생략, 직전 page.nextCursor 그대로 |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
| --- | --- | --- | --- | --- |
| 200 | data | object[] | N | 번호·버전 목록 |
| 200 | data[].stationId | string | N | 대여소 번호 |
| 200 | data[].stationVersion | integer | N | 최신 대여소 버전 |
| 200 | page | object | N | 목록 조회 정보 |
| 200 | page.nextCursor | string | Y | 다음 위치, 더 없으면 null |
| 200 | page.size | integer | N | 이번 조회의 적용 상한 |

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
| --- | --- | --- | --- |
| 503 | STN_SNAPSHOT_UNAVAILABLE | 사본 대조용 원본 조회 실패 | F-STN-11 E1 |
| 400 | STN_INVALID_INPUT | 유효하지 않은 커서 | F-STN-11 입력 · 공통 설계 6.3 |

**요청 예시**

```http
GET /internal/station/station-versions HTTP/1.1
X-Tenant-ID: 001
X-Internal-Service: rental
X-Internal-Token: <internal-token>
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632115
```

**응답 예시**

```json
{
  "data": [
    {
      "stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
      "stationVersion": 7
    }
  ],
  "page": {
    "nextCursor": null,
    "size": 5000
  }
}
```

<a id="api-stn-16" name="api-stn-16"></a>

### 3.6 API-STN-16 대여소 사본 상세 일괄 조회

- POST `/internal/station/snapshot-queries` · F-STN-11 사본 대조용 조회 · D-STN-20·21·25·28·34
- rental·field-ops·prediction·simulator · 최대 500개 번호의 요청 길이를 고려해 조회 전용 POST로 받는다. 상태 변경·멱등 키·통신 계층 자동 재시도는 없다. 요청 번호 중 자기 지역에 실제 존재하는 지점을 중복 없이 번호순으로 제공한다. 지점, 그 버전의 변경 이력과 현재 비콘 목록을 한 시점에 읽는다. EV-STN-01과 같은 버전에는 같은 이름·변경 적용 시각을 준다. 이력을 확인할 수 없으면 전체 조회에 503 STN_SNAPSHOT_UNAVAILABLE을 반환한다. API-STN-17도 같다(D-STN-34).
- 무응답이면 기존 사본을 유지한다. Field Ops는 실패한 구간부터, Rental·Prediction·Simulator는 1시간(안) 뒤 다시 확인한다. Rental의 단건 조회에 결과나 응답이 없으면 기존 사본과 판정을 유지한다. 같은 대여소는 10분(안) 제한이 지난 뒤 다음 거절 시 또는 일일 대조에서 다시 확인한다(F-RNT-26).
- Rental은 거치 거절·반납 불가 외에도 사본에 없는 대여소 한 곳을 다음 경우에 조회한다. 반납 확인 실패 신고는 잠근 대여소가 사본에 없어도 접수한다. 이용 중·연체 대여만 도난 보류(THEFT_HOLD)를 적용하며 도난 전환으로 종료된 대여는 접수만 한다(RECEIVED_ONLY). 두 접수 결과에서 잠근 대여소 번호가 있고 사본에 없을 때만 조회한다(API-RNT-29). 반납 보정(API-RNT-30)이나 위치 정정(API-RNT-33)은 대상 대여소가 사본에 없어 거절한 뒤 해당 번호로 조회한다. 조회는 응답과 별도로 진행하며 기존 판정을 바꾸지 않는다(F-RNT-26).

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
| --- | --- | --- | --- | --- | --- |
| header | X-Tenant-ID | string | Y | 대상 지자체 | 001~999, 자기 지역 |
| header | X-Internal-Service | string | Y | 호출 서비스 | rental·field-ops·prediction·simulator |
| header | X-Internal-Token | string | Y | 내부 인증 | 공통 규격 3장, 호출자·배포 범위 확인 |
| header | X-Request-ID | string | Y | 추적 번호 | 상위 호출에서 인계, 최초 호출은 생성 |
| body | stationIds | string[] | Y | 확인할 대여소 번호 | 1~500개, 중복 제거 전 개수 기준 |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
| --- | --- | --- | --- | --- |
| 200 | data | object[] | N | 해당 지점의 최신 상세, 없으면 빈 배열 |
| 200 | data[].tenantId | string | N | 소속 지자체 번호 |
| 200 | data[].stationId | string | N | 발급 대여소 번호 |
| 200 | data[].stationVersion | integer | N | 1부터 증가하는 지점별 버전 |
| 200 | data[].stationName | string | N | 해당 버전의 대여소 이름 원문. 빈 문자열 금지 |
| 200 | data[].changedAt | string | N | 해당 버전의 변경 적용 시각(ISO 8601, KST). 버전 1은 등록 적용 시각 |
| 200 | data[].districtCode | string | N | 자치구 코드(숫자 5자리), 앞자리 0 유지 |
| 200 | data[].adminDongCode | string | N | 행정동 코드(숫자 10자리), 앞자리 0 유지 |
| 200 | data[].latitude | number | N | 등록 위도 −90~90도 |
| 200 | data[].longitude | number | N | 등록 경도 −180~180도 |
| 200 | data[].rackCount | integer | N | 거치대 수 1 이상, 예측용 수용량 |
| 200 | data[].status | string | N | WAIT_INSTALL, OPERATING, PAUSED, CLOSED |
| 200 | data[].beaconIds | string[] | N | 현재 설치된 전체 고정 번호 오름차순, 없으면 빈 배열 |
| 200 | page | object | N | 목록 조회 정보 |
| 200 | page.nextCursor | string | Y | 다음 위치, 더 없으면 null |
| 200 | page.size | integer | N | 이번 조회의 적용 상한 |

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
| --- | --- | --- | --- |
| 503 | STN_SNAPSHOT_UNAVAILABLE | 사본 대조용 원본 조회 실패 | F-STN-11 E1 |
| 200 | — | 타 지역 지점 제외, 누락으로 사본을 삭제하지 않음 | F-STN-11 E2 |
| 400 | STN_SNAPSHOT_LIMIT | 요청이 500건 초과, 전체 거절 | F-STN-11 E3 |

**요청 예시**

```http
POST /internal/station/snapshot-queries HTTP/1.1
X-Tenant-ID: 001
X-Internal-Service: rental
X-Internal-Token: <internal-token>
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632116
Content-Type: application/json

{
  "stationIds": [
    "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001"
  ]
}
```

**응답 예시**

```json
{
  "data": [
    {
      "tenantId": "001",
      "stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
      "stationVersion": 7,
      "stationName": "가람역",
      "changedAt": "2026-12-18T10:00:00+09:00",
      "districtCode": "11110",
      "adminDongCode": "1111051500",
      "latitude": 37.5665,
      "longitude": 126.978,
      "rackCount": 12,
      "status": "OPERATING",
      "beaconIds": [
        "001-B017"
      ]
    }
  ],
  "page": {
    "nextCursor": null,
    "size": 500
  }
}
```

<a id="api-stn-17" name="api-stn-17"></a>

### 3.7 API-STN-17 고정 비콘의 현재 설치 지점 조회

- GET `/internal/station/beacons/stations` · F-STN-11 사본 대조용 조회 · D-STN-05·10·21·25·34
- rental · 고정 비콘 전체 번호로 현재 설치 한 곳만 찾는다. 폐쇄 여부와 무관하게 현재 설치 정보를 제공한다. 철거 전 이력은 제외한다. 무응답·결과 없음 모두 기존 사본을 유지한다. 같은 비콘은 10분(안) 제한이 지난 뒤 다시 반납이 거절되면 재조회한다. 일일 대조 때도 확인한다. 이미 내린 판단은 바꾸지 않는다.

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
| --- | --- | --- | --- | --- | --- |
| header | X-Tenant-ID | string | Y | 대상 지자체 | 001~999, 자기 지역 |
| header | X-Internal-Service | string | Y | 호출 서비스 | rental |
| header | X-Internal-Token | string | Y | 내부 인증 | 공통 규격 3장, 호출자·배포 범위 확인 |
| header | X-Request-ID | string | Y | 추적 번호 | 상위 호출에서 인계, 최초 호출은 생성 |
| query | beaconId | string | Y | 고정 비콘 전체 번호 한 개 | 3자리 지역과 붙임표·공백 없는 장치 번호 1~36자. 슬래시 등은 쿼리 값으로 인코딩 |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
| --- | --- | --- | --- | --- |
| 200 | data | object[] | N | 현재 설치 지점 0개 또는 1개 |
| 200 | data[].tenantId | string | N | 소속 지자체 번호 |
| 200 | data[].stationId | string | N | 발급 대여소 번호 |
| 200 | data[].stationVersion | integer | N | 1부터 증가하는 지점별 버전 |
| 200 | data[].stationName | string | N | 해당 버전의 대여소 이름 원문. 빈 문자열 금지 |
| 200 | data[].changedAt | string | N | 해당 버전의 변경 적용 시각(ISO 8601, KST). 버전 1은 등록 적용 시각 |
| 200 | data[].districtCode | string | N | 자치구 코드(숫자 5자리), 앞자리 0 유지 |
| 200 | data[].adminDongCode | string | N | 행정동 코드(숫자 10자리), 앞자리 0 유지 |
| 200 | data[].latitude | number | N | 등록 위도 −90~90도 |
| 200 | data[].longitude | number | N | 등록 경도 −180~180도 |
| 200 | data[].rackCount | integer | N | 거치대 수 1 이상, 예측용 수용량 |
| 200 | data[].status | string | N | WAIT_INSTALL, OPERATING, PAUSED, CLOSED |
| 200 | data[].beaconIds | string[] | N | 현재 설치된 전체 고정 번호 오름차순, 없으면 빈 배열 |
| 200 | page | object | N | 목록 조회 정보 |
| 200 | page.nextCursor | string | Y | 다음 위치, 더 없으면 null |
| 200 | page.size | integer | N | 이번 조회의 적용 상한 |

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
| --- | --- | --- | --- |
| 400 | STN_INVALID_INPUT | 비콘 번호 누락·중복·형식 오류 | 요청 수정 |
| 403 | STN_FORBIDDEN | 대상 지자체 헤더 불일치 또는 호출 권한 없음 | 소속·권한 확인 |
| 503 | STN_SNAPSHOT_UNAVAILABLE | 사본 대조용 원본 조회 실패 | F-STN-11 E1 |
| 200 | — | 다른 지역·미등록·미설치·철거이면 빈 배열 | F-STN-11 E2 |

**요청 예시**

```http
GET /internal/station/beacons/stations?beaconId=001-B017 HTTP/1.1
X-Tenant-ID: 001
X-Internal-Service: rental
X-Internal-Token: <internal-token>
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632117
```

**응답 예시**

```json
{
  "data": [
    {
      "tenantId": "001",
      "stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
      "stationVersion": 7,
      "stationName": "가람역",
      "changedAt": "2026-12-18T10:00:00+09:00",
      "districtCode": "11110",
      "adminDongCode": "1111051500",
      "latitude": 37.5665,
      "longitude": 126.978,
      "rackCount": 12,
      "status": "OPERATING",
      "beaconIds": [
        "001-B017"
      ]
    }
  ],
  "page": {
    "nextCursor": null,
    "size": 1
  }
}
```

<a id="api-stn-18" name="api-stn-18"></a>

### 3.8 API-STN-18 관할 행정구역 기준표 조회

- GET `/internal/station/admin-areas` · F-STN-11 사본 대조용 조회 · D-STN-28
- field-ops · Station이 제공하는 권역 설정용 내부 조회다. Field Ops가 권역 화면 진입(API-FOP-03 행정구역 목록과 배정 현황)과 저장 직전(API-FOP-04 담당 권역 저장)에 각각 처음부터 끝까지 한 번 읽는다. 사본의 일일 대조와 별개이며 화면 안에서 검색하거나 표를 넘길 때마다 새로 읽지 않는다(D-FOP-21). 지역 Station 운영 담당이 지자체가 제공한 기준표를 검증해 적재·갱신한다. 대여소가 없는 조합도 포함해 자치구·행정동 코드순으로 최대 5,000쌍씩 반환한다. 활성 조합만 신규 권역 편입에 사용할 수 있다. 이전 명칭이 필요한 비활성 조합은 기존 지점 표시용이다.
- 대여소 사본과는 지자체 번호와 두 코드로 연결한다. 주소·좌표로 추정하지 않는다. 명칭 변경은 대여소 버전을 올리지 않는다. 커서에는 기준표 전체의 내용 비교값을 포함한다. 첫 요청에는 커서를 생략하고 매번 `page.nextCursor`가 null일 때까지 이어 받는다. 한 페이지는 최대 5,000쌍으로 5,001쌍이면 2페이지다. 화면을 열고 한 번 저장하면 이 경우 총 4회다.
- 페이지 사이 기준표가 바뀌면 400 STN_INVALID_INPUT, 미적재·조회 실패는 503 STN_AREA_UNAVAILABLE이다. 무응답을 포함해 전체를 읽지 못하면 부분 결과를 폐기한다. Field Ops는 기존 권역 배정을 유지하고 저장을 중단하며 FOP_AREA_UNAVAILABLE로 다시 시도하도록 안내한다. 재시도는 첫 페이지부터 시작한다. Field Ops에 관할표 사본을 남기지 않는다.

**요청**

| 위치 | 필드 | 타입 | 필수 | 뜻 | 검증 |
| --- | --- | --- | --- | --- | --- |
| header | X-Tenant-ID | string | Y | 대상 지자체 | 001~999, 자기 지역 |
| header | X-Internal-Service | string | Y | 호출 서비스 | field-ops |
| header | X-Internal-Token | string | Y | 내부 인증 | 공통 규격 3장, 호출자·배포 범위 확인 |
| header | X-Request-ID | string | Y | 추적 번호 | 상위 호출에서 인계, 최초 호출은 생성 |
| query | cursor | string | N | 다음 위치 | 처음은 생략, 직전 page.nextCursor 그대로 |

**응답**

| HTTP | 응답 필드 | 타입 | NULL | 뜻 |
| --- | --- | --- | --- | --- |
| 200 | data | object[] | N | 자기 지역의 관할 기준표 |
| 200 | data[].districtCode | string | N | 자치구 코드, 숫자 5자리 |
| 200 | data[].adminDongCode | string | N | 행정동 코드, 숫자 10자리 |
| 200 | data[].districtName | string | N | 자치구 한글 명칭 1~100자 |
| 200 | data[].adminDongName | string | N | 행정동 한글 명칭 1~100자 |
| 200 | data[].isActive | boolean | N | 신규 등록·위치 또는 코드 변경에 유효한 조합이면 true |
| 200 | page | object | N | 목록 조회 정보 |
| 200 | page.nextCursor | string | Y | 다음 위치, 더 없으면 null |
| 200 | page.size | integer | N | 이번 조회의 적용 상한 |

**오류**

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
| --- | --- | --- | --- |
| 503 | STN_AREA_UNAVAILABLE | 관할표 미적재 또는 조회 실패 | F-STN-11 E1 |
| 400 | STN_INVALID_INPUT | 유효하지 않은 커서 또는 페이지 사이 관할표 변경 | F-STN-11 입력 · 공통 설계 6.3 |

**요청 예시**

```http
GET /internal/station/admin-areas HTTP/1.1
X-Tenant-ID: 001
X-Internal-Service: field-ops
X-Internal-Token: <internal-token>
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632118
```

**응답 예시**

```json
{
  "data": [
    {
      "districtCode": "11110",
      "adminDongCode": "1111051500",
      "districtName": "종로구",
      "adminDongName": "청운효자동",
      "isActive": true
    }
  ],
  "page": {
    "nextCursor": null,
    "size": 5000
  }
}
```

### 3.9 Station이 호출하는 서비스

요청·응답·오류 정의는 제공자 문서가 원본이다. 내부 호출에는 `X-Internal-Service: station`, `X-Internal-Token`, `X-Tenant-ID`(자기 지역), `X-Request-ID`를 보낸다(공통 규격 3장 3번). F-TNT-13은 Tenant가 Redis를 갱신하는 기능이고 API가 아니다.

| 제공자 API | 사용 목적과 쓰는 필드 | 무응답·누락 처리 |
| --- | --- | --- |
| [API-TNT-29](../tenant/Tenant_API명세서.md#api-tnt-29) `GET /internal/tenant/tenants/{tenantId}/status` · F-TNT-14 지자체 최신 상태 확인 | API-STN-01~03 공개 여부 보완(`data.operationStatus`, `data.flags.isMapVisible`), API-STN-06 마지막 반납처 긴급 중지 확인(`data.operationStatus`가 `PAUSED`로 실제 적용됐는지와 `data.appliedNo`. `data.reservation`만으로는 허용하지 않음), API-STN-07 저장 직전 자산 등록 확인(`data.flags.isAssetRegistrationAllowed`). 경로의 번호는 자기 지역이다. | 무응답·503 `TNT_SOURCE_UNAVAILABLE`·404 `TNT_TENANT_NOT_FOUND`는 지역 조회 불가 또는 긴급 중지·신규 등록 거절(503 `STN_TENANT_UNAVAILABLE`). 입력 유지 후 재시도 |
| [API-TNT-29](../tenant/Tenant_API명세서.md#api-tnt-29) `GET /internal/tenant/tenants/{tenantId}/status` · F-TNT-14 지자체 최신 상태 확인 | F-STN-12 상태·예정 원본 대조. `data.operationStatus`, `data.flags`, `data.appliedNo`, `data.appliedAt`, `data.latestChangeNo`, `data.reservation`(없으면 null), `data.endedAt`을 쓰고, 사본의 예약이 어떻게 끝났는지는 쿼리 `reservationNo`와 `data.reservationResult`로 확인한다. `latestChangeNo`와 `appliedNo`를 사본과 각각 비교해 더 클 때만 반영한다. | 기존 사본과 종료 차단 유지. 허용 근거 없는 자동 작업은 복구 후 재확인 |
| [API-TNT-30](../tenant/Tenant_API명세서.md#api-tnt-30) `GET /internal/tenant/tenants` · F-TNT-15 지자체 기본 정보 목록 조회 | F-STN-12 일일 대조. 운영 종료·정리 완료 후에도 철거 전까지 `X-Tenant-ID`와 쿼리 `tenantId`에 자기 번호를 보낸다. `data.totalCount`와 `data.tenants[]` 길이가 모두 1이고 `tenantId`가 자기 번호인 경우만 `tenantName`·`infoChangeNo`를 대조한다. 타 지역·철거 번호는 403 `TNT_TENANT_SCOPE_DENIED`다. | 조회 실패·건수 불일치·타 지역 응답·필수값 누락 시 기존 이름 유지. 충돌 통지 없이 다음 일일 대조에서 재확인. 이름 조회 실패만으로 등록을 보류하지 않음 |

## 4. 보내는 이벤트

[공통 규격 4.2~4.3](../공통_API·DB규격.md)을 적용한다. 토픽의 `{tenantId}`는 배포 지자체 번호다. 예시 지역은 `001`이다. 업무 저장과 같은 트랜잭션에서 아웃박스에 저장한다. 재전송은 최초 eventId·발생 시각·본문을 유지한다. 새 필드를 추가할 수 있으나 기존 필드를 삭제하거나 뜻을 바꾸려면 새 이벤트를 만든다. 두 Pod는 동일 발행 건을 중복 점유하지 않는다. 공통 재시도 간격 1초·5초·30초·5분과 최대 10회, 이후 실패 토픽 처리를 따른다. 발행자는 유효 시각을 본문에 유지하고 Notification이 기한이 지난 알림을 제외한다.

<a id="ev-stn-01" name="ev-stn-01"></a>

### 4.1 EV-STN-01 대여소 변경

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
| --- | --- | --- | --- | --- |
| `{tenantId}.station.station-changed` | stationId | 1 | F-STN-03 신규 등록, F-STN-02 정보·상태 실제 변경 | 지역 rental, field-ops, prediction, 중앙 simulator |
| `{tenantId}.station.station-changed-bulk` | stationId | 1 | F-STN-05 일괄 등록, F-STN-10 실제 설치·철거 반영 | 같은 4개 서비스 |

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
| --- | --- | --- | --- |
| tenantId | string | Y | 소속 지자체 번호 |
| stationId | string | Y | 발급 대여소 번호 |
| stationVersion | integer | Y | 1부터 증가하는 지점별 버전 |
| stationName | string | Y | 해당 버전의 대여소 이름 원문. 빈 문자열 금지 |
| changedAt | string | Y | 해당 버전의 변경 적용 시각(ISO 8601, KST). 등록 시에는 등록 적용 시각 |
| districtCode | string | Y | 자치구 코드(숫자 5자리), 앞자리 0 유지 |
| adminDongCode | string | Y | 행정동 코드(숫자 10자리), 앞자리 0 유지 |
| latitude | number | Y | 등록 위도 −90~90도 |
| longitude | number | Y | 등록 경도 −180~180도 |
| rackCount | integer | Y | 거치대 수 1 이상, 예측용 수용량 |
| status | string | Y | WAIT_INSTALL, OPERATING, PAUSED, CLOSED |
| beaconIds | string[] | Y | 현재 설치된 전체 고정 번호 오름차순, 없으면 빈 배열 |

대여소마다 최초 버전은 1이다. 접수만 한 일괄 작업, 정보·상태 동일, 기존 설치 재요청, 비콘 목록 등록 및 점검 종료만으로는 발행하지 않는다. 한 지점의 교체는 최종 목록과 상태를 한 번만 보낸다. 소속은 봉투의 tenantId와 일치시킨다. 같은 지점의 미전송 선행 변경부터 발행한다. 변경 원인에 따라 두 토픽 중 하나만 사용한다.

**변경 시각을 읽는 기준** · 일반·대량 토픽 모두 해당 버전이 적용된 시각을 `payload.changedAt`과 봉투의 `occurredAt`에 동일하게 기록한다. 이벤트를 다시 보낼 때도 최초 값과 이름을 유지한다. 예를 들어 10시에 이름을 바꾸고 11시에 대조하더라도 그 사이 다른 변경이 없으면 10시를 준다. 순서는 `stationVersion`으로만 판단한다. API-STN-16·17도 같은 원본을 사용한다. Station은 `stationName`이 100자를 넘어도 자르지 않는다(D-STN-34). Prediction은 EV-STN-01과 누락 복구용 API-STN-16에서 [기준정보 파일](../prediction/Prediction_API명세서.md#34-외부-연동-ai팀에-내보내는-파일)에 쓸 이름과 변경 적용 시각을 받는다. Rental도 철거 전 보존에서 이름을 자르지 않는다(Rent D-RNT-167).

수신 측은 두 토픽을 모두 구독하고 `tenantId + stationId`별 더 큰 버전만 적용한다. 수신한 비콘 목록으로 기존 목록 전체를 교체한다. 빈 배열이면 현재 설치 목록을 비운다. 폐쇄 사본을 이전 상태로 되돌리지 않는다. 누락은 API-STN-15~17로 보정한다. [Rental F-RNT-26](../rental/Rent_API명세서.md#5-받는-이벤트), [Field Ops F-FOP-11](../field-ops/FieldOps_API명세서.md#5-받는-이벤트), [Prediction F-PRD-04·07](../prediction/Prediction_API명세서.md#5-받는-이벤트), [Simulator F-SIM-11](../simulator/Simulator_API명세서.md#5-받는-이벤트)의 사본에 같은 원본을 제공한다. 권역 편입에는 두 코드만 쓴다. 한글 명칭과 활성 여부는 대여소 버전과 별개인 API-STN-18에서 제공한다.

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1632021",
  "eventType": "EV-STN-01",
  "schemaVersion": 1,
  "occurredAt": "2026-12-18T10:00:00+09:00",
  "tenantId": "001",
  "payload": {
    "tenantId": "001",
    "stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
    "stationVersion": 7,
    "stationName": "가람역",
    "changedAt": "2026-12-18T10:00:00+09:00",
    "districtCode": "11110",
    "adminDongCode": "1111051500",
    "latitude": 37.5665,
    "longitude": 126.978,
    "rackCount": 12,
    "status": "OPERATING",
    "beaconIds": [
      "001-B017"
    ]
  }
}
```

<a id="ev-stn-02" name="ev-stn-02"></a>

### 4.2 EV-STN-02 비콘 점검 접수

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
| --- | --- | --- | --- | --- |
| `{tenantId}.station.beacon-inspection-received` | causeId · 점검 건 번호 | 1 | F-STN-08 새 점검과 발행 기록을 함께 저장한 때 건별 1회 | [Notification F-NTF-03 알림 저장 및 전송](../notification/Notification_API명세서.md#53-알림-요청-이벤트) |

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
| --- | --- | --- | --- |
| alertType | string | Y | STN_BEACON_INSPECTION_RECEIVED 비콘 점검 접수 |
| priority | string | Y | NORMAL 보통 |
| targetTenantId | string | Y | 봉투와 같은 3자리 번호 |
| targetRoles | string[] | Y | `TENANT_MASTER`, `TENANT_GENERAL` 두 역할. Account의 역할 코드 |
| targetPermission | string | Y | F-STN-04 대여소 비콘 관리 권한 |
| businessId | string | Y | 업무 번호인 점검 건 UUIDv7 |
| causeId | string | Y | 동일한 점검 건 번호 |
| occurredAt | string | Y | 최초 접수 시각. 봉투 occurredAt과 같음 |
| validUntil | string | Y | 최초 접수 후 24시간, 이 시각 제외 |
| params | object | Y | 안내와 팝업 판단에 필요한 값 |
| params.stationId | string | Y | 관할 대여소 번호 |
| params.hadOpenInspection | boolean | Y | 접수 직전 같은 지점에 미해결 건이 있었으면 true |

지점별로 점검 접수·종료를 직렬화해 직전 미해결 여부를 한 번만 판정한다. 시민 정보와 상세 근거는 제외한다. [Notification 5.3](../notification/Notification_API명세서.md#53-알림-요청-이벤트)의 D-NTF-47과 D-STN-29에 따라 Notification은 같은 발신·종류·원인에 대해 관할·역할별로 한 번만 저장한다. 읽음과 팝업은 계정별로 관리한다. 알림함은 최초 접수 후 24시간 미만, 팝업은 직전 미해결 건이 없고 10분 미만일 때만 허용한다. 팝업은 최초 저장 시 웹 접속·팝업 설정·권한을 확인하고 표시·재시도 시에도 다시 확인한다. 종료 후 늦게 열면 API-STN-09로 현재 상태를 확인한다.

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1632022",
  "eventType": "EV-STN-02",
  "schemaVersion": 1,
  "occurredAt": "2026-12-18T10:00:00+09:00",
  "tenantId": "001",
  "payload": {
    "alertType": "STN_BEACON_INSPECTION_RECEIVED",
    "targetTenantId": "001",
    "targetRoles": [
      "TENANT_MASTER",
      "TENANT_GENERAL"
    ],
    "targetPermission": "F-STN-04",
    "occurredAt": "2026-12-18T10:00:00+09:00",
    "validUntil": "2026-12-19T10:00:00+09:00",
    "priority": "NORMAL",
    "causeId": "0193d4e7-1da0-7fa4-a501-f4c7b1632002",
    "businessId": "0193d4e7-1da0-7fa4-a501-f4c7b1632002",
    "params": {
      "stationId": "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
      "hadOpenInspection": false
    }
  }
}
```

<a id="ev-stn-03" name="ev-stn-03"></a>

### 4.3 EV-STN-03 이름 사본 충돌 통지

Station은 운영 종료 후에도 철거 전까지 자기 지역의 지자체 이름을 매일 대조한다. [중앙 Tenant](../tenant/Tenant_API명세서.md#5-받는-이벤트)는 EV-STN-03을 받으면 [F-TNT-15 E3](../tenant/Tenant_API명세서.md#11-http-요청이-없는-기능)에 따라 최초 충돌과 정정 후 재발을 구분한다(D-TNT-48). 조회만으로 정정본을 발행하지 않는다.

| 토픽 | 메시지 키 | schemaVersion | 발행 시점·기능 | 수신 서비스 |
| --- | --- | --- | --- | --- |
| `{tenantId}.station.tenant-name-conflict` | tenantId · 지자체 번호 | 1 | F-STN-12 E4 일일 대조에서 같은 정보 변경 번호의 다른 이름을 처음 확인한 때 | 중앙 Tenant · F-TNT-15 E3 |

| payload 필드 | 타입 | 필수 | 뜻·단위·값 범위 |
| --- | --- | --- | --- |
| tenantId | string | Y | 봉투·발신 지역과 같은 세 자리 지자체 번호 |
| infoChangeNo | integer | Y | 충돌을 확인한 정보 변경 번호, 1~9,007,199,254,740,991 |

- EV-TNT-03 수신만으로 발행하지 않는다. API-TNT-30 대조 뒤 사본 행을 잠그고 번호·이름을 다시 비교한다. 이름 불일치가 여전할 때만 해당 번호의 최초 충돌 표시와 발행 기록을 함께 저장한다. 같은 지역·번호의 반복 대조는 새 통지를 만들지 않으며 전송 실패는 원래 eventId로 재시도한다. 이름과 상태는 유지한다. 더 큰 정보 변경 번호가 먼저 저장됐으면 이전 번호의 통지는 만들지 않는다. 더 큰 번호를 반영할 때만 충돌 표시를 지운다.
- **최초 충돌** · Tenant는 발신 지역과 봉투·본문의 `tenantId`가 일치하는지 확인한다. 철거된 지역, 현재 번호와 다른 통지, 처리한 통지는 제외한다. 원본 오류가 의심되면 정정을 보류한다. 그 외에는 원본 이름과 상태를 유지하고 `infoChangeNo`만 1 올려 [EV-TNT-03](../tenant/Tenant_API명세서.md#ev-tnt-03)을 한 번 발행한다. 운영 종료 후 철거 전에도 이 정정은 허용한다.
- **정정 후 재발** · Station은 Tenant가 보낸 정정본을 반영한 뒤 일일 대조에서 그 번호의 충돌을 확인하면 EV-STN-03을 한 번 보낸다. Tenant는 자동 정정을 중단하고 [EV-COM-01](../tenant/Tenant_API명세서.md#ev-com-01)로 ROOT에 한 번만 알린다. 종류는 `TNT_NAME_CONFLICT_REPEATED`, 원인 번호는 `{tenantId}:{정정 infoChangeNo}`다. 이전 번호의 늦은 통지와 중복 통지는 재발에서 제외한다.

```json
{
  "eventId": "0193d4e7-1da0-7fa4-a501-f4c7b1632023",
  "eventType": "EV-STN-03",
  "schemaVersion": 1,
  "occurredAt": "2026-12-18T03:15:00+09:00",
  "tenantId": "001",
  "payload": {
    "tenantId": "001",
    "infoChangeNo": 9
  }
}
```

## 5. 받는 이벤트

지역 컨슈머 그룹은 `station-001`처럼 각각 둔다. 중앙 이벤트는 자기 지역만 처리한다. 업무 키와 버전·기준일로 중복을 막는다. 실패 원문과 사유를 보관하고 원문조차 저장하지 못하면 수신 완료로 처리하지 않는다. 필드 이름과 토픽은 발행자 문서 4장의 것이고 정의도 그 문서를 따른다. 지자체는 봉투의 `tenantId`로 확인한다.

| 이벤트·원본 링크 | 발행 서비스 | 사용하는 필드 | 중복·순서 판정 | 처리 기능·누락 복구 |
| --- | --- | --- | --- | --- |
| [EV-RNT-05 대여소별 재고 변경](../rental/Rent_API명세서.md#ev-rnt-05) · 토픽 `{tenantId}.rental.station-stock-changed`, 키 `stationId` | 지역 Rental | `stationId`, `availableCount`, `stockSeq`, `changedAt`, `isResend` | 지점별 높은 `stockSeq`의 총량으로 교체. 지점·`stockSeq`·`isResend`를 함께 비교. 새 `eventId`로 온 같은 차수의 `isResend = true`도 받은 수량으로 맞춤(D-RNT-155) | F-STN-06 대여소별 재고 반영. 등록 확인·저장 복구 뒤 원문 재처리, F-RNT-30 재계산 수신 |
| [EV-RNT-09 비콘 점검 필요](../rental/Rent_API명세서.md#ev-rnt-09) · 토픽 `{tenantId}.rental.beacon-check-needed`, 키 `stationId` | 지역 Rental | `stationId`, `checkDate`, `faultKind`, `caseCount`, `evidence` | 지역·지점·`checkDate`별 한 건. 지연 수신일을 기준일로 쓰지 않음 | F-STN-08 비콘 점검 필요 접수. `faultKind`의 `NO_BEACON`은 그대로, `BEACON_UNKNOWN`은 `UNVERIFIED`로 옮겨 `issue_type`(API의 `issueType`)에 저장한다. 등록 확인·장애 복구 후 같은 기준일로 다시 처리. 원문 누락은 보완 재발행 없이 반영 불가로 마감(D-RNT-156) |
| [EV-TNT-02 지자체 상태 변경](../tenant/Tenant_API명세서.md#ev-tnt-02) · 토픽 `central.tenant.status-changed`, 키 `tenantId` | 중앙 Tenant | `tenantId`, `changeType`(`SCHEDULE`·`REPLACE`·`CANCEL`·`APPLY`), `changeNo`, `appliedNo`, `previousAppliedNo`, `operationStatus`, `flags`, `appliedAt`, `endedAt`, `closedReservationNo`, `reservation.reservationNo`·`targetStatus`·`effectiveAt`·`flags` | 예정은 더 큰 `changeNo`만, 현재 상태는 `APPLY`의 더 큰 `appliedNo`만 따로 반영. 다음 예정보다 늦게 온 `APPLY`도 현재 상태에는 반영. `SCHEDULE`·`REPLACE`·`CANCEL`은 예정을 `reservation`으로 통째로 바꿈(null이면 비움). `closedReservationNo`가 사본의 예약 번호와 같은지는 반영 조건이 아니며 불일치는 기록만 함(D-STN-33) | F-STN-12 지자체 상태·정보 변경 반영. `APPLY`에서 현재 값·적용 번호 및 남은 예정 갱신. 예정 변경의 `appliedNo` 또는 `APPLY`의 `previousAppliedNo`가 갱신 전 사본의 현재 적용 번호와 다르면 API-TNT-29로 누락을 대조한다. 새 통지의 반영이나 종료 차단은 늦추지 않는다. |
| [EV-TNT-03 지자체 이름 등 기본 정보 변경](../tenant/Tenant_API명세서.md#ev-tnt-03) · 토픽 `central.tenant.info-changed`, 키 `tenantId` | 중앙 Tenant | `tenantId`, `tenantName`, `infoChangeNo`. `changedFields`와 `isCorrection`은 반영 조건으로 쓰지 않음 | 사본이 없으면 채운다. 일반 변경과 정정본 모두 더 큰 `infoChangeNo`만 반영하고 충돌 표시를 지운다. | F-STN-12 지자체 상태·정보 변경 반영. API-TNT-30으로 자기 지역만 대조. 이름만으로 종료 차단·상태를 변경하지 않음 |

- Rental은 폐쇄를 제외하고 1시간마다(안) 재계산한다. 수량 변경 이력이 없고 다시 센 값도 0이면 재전송을 생략한다. 같은 차수·같은 수량이면 두 시각을 유지한다. 재계산으로 수량이 달라졌다면 새 수량과 원본 변경·실제 반영 시각을 기록한다. 차수 충돌과 저장 실패로 남은 최고 차수를 따로 추적한다. 재계산을 반영한 차수에는 늦은 일반 통지로 충돌을 다시 만들지 않는다. 새 차수마다 재계산 확인 여부를 새로 기록한다.
- Tenant 적용 확정 또는 원본 대조로 실제 종료를 확인하면 실제 적용 시각과 추가 저장을 차단한 시각을 구분해 저장한다. 이미 처리한 적용 번호의 후속 작업은 반복하지 않는다. 종료 확정 뒤 늦은 예약 취소·활성 응답으로 차단을 풀지 않는다. 지자체 이름은 종료 후에도 서비스 철거 전까지 자기 번호만 대조한다(D-TNT-48).

## 6. 오류 코드 전체

Station이 반환하는 오류는 아래 형식이다. 400에서는 문제가 된 항목을 message로 안내한다. 200 행 코드는 API-STN-13의 `data.rows[].failureReason`에만 넣는다. 인증·권한·입력 공통 예외는 [공통 설계 6.3](../공통_설계문서.md)과 [공통 규격 2·3·6장](../공통_API·DB규격.md)을 적용한다.

```json
{
  "code": "STN_QUERY_REQUIRED",
  "message": "대여소 이름을 입력해 주세요.",
  "requestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632101"
}
```

| 코드 | HTTP | 시민·호출자 안내 | API·예외 | 재시도 |
| --- | --- | --- | --- | --- |
| STN_AREA_MISMATCH | 200 | 현재 관할 코드와 일치하지 않습니다. | API-STN-13 F-STN-05 E4 | 새 제출로 정정 |
| STN_BEACON_REGION_MISMATCH | 200 | 다른 지역의 비콘입니다. | API-STN-13 F-STN-10 E1 | 소속 확인 |
| STN_BEACON_UNAVAILABLE | 200 | 장치의 소속과 설치 상태를 확인해 주세요. | API-STN-13 F-STN-10 E2 | 장치 확인 |
| STN_LAST_BEACON_REQUIRED | 200 | 마지막 비콘을 대체할 장치가 필요합니다. | API-STN-13 F-STN-10 E4 | 같은 파일에 대체 설치 포함 |
| STN_MAPPING_STATION_NOT_FOUND | 200 | 등록되지 않은 대여소입니다. | API-STN-13 F-STN-10 E3 | 번호를 바로잡아 새로 제출 |
| STN_MAPPING_TARGET_INVALID | 200 | 대상 지점을 사용할 수 없습니다. | API-STN-13 F-STN-10 E3 | 지점 확인 |
| STN_ROW_HELD | 200 | 저장 여부를 확인하고 있습니다. | API-STN-13 F-STN-05 E3 · F-STN-10 E3 · F-STN-10 E5 | 복구 후 기존 결과 대조 |
| STN_STATION_DUPLICATE | 200 | 같은 이름과 위치의 대여소가 이미 있습니다. | API-STN-13 F-STN-05 E1 | 해당 행 검토 |
| STN_WRITE_BLOCKED | 200 | 운영 종료로 반영을 중단했습니다. | API-STN-13 F-STN-05 E2 · F-STN-10 E5 | 기존 결과만 확인 |
| STN_INVALID_AREA | 400 | 자치구와 행정동을 함께 확인해 주세요. | API-STN-06 F-STN-02 E2<br>API-STN-07 F-STN-03 E4 | 코드 쌍 수정 |
| STN_INVALID_INPUT | 400 | 요청 항목과 형식을 확인해 주세요. | 전체 입력 · 공통 설계 6.3<br>API-STN-06 F-STN-02 E2<br>API-STN-07 F-STN-03 E4<br>API-STN-11~13 S1<br>API-STN-18 커서 | 잘못된 항목 수정 |
| STN_QUERY_REQUIRED | 400 | 대여소 이름을 입력해 주세요. | API-STN-02 F-STN-01 E4 | 검색어 입력 |
| STN_SNAPSHOT_LIMIT | 400 | 대여소는 최대 500곳씩 요청해 주세요. | API-STN-16 F-STN-11 E3 | 500건 이하로 분할 |
| STN_INTERNAL_AUTH_REQUIRED | 401 | 내부 호출 인증을 확인해 주세요. | API-STN-11~18 · 공통 규격 3장 | 내부 인증 복구 |
| STN_FORBIDDEN | 403 | 이 지역에 대한 권한이 없습니다. | 공통 인증의 `X-Tenant-ID`와 배포 지역 대조, API-STN-04~18 권한 확인<br>API-STN-06 F-STN-02 E4<br>API-STN-07 F-STN-03 E2 · F-STN-03 E4 | 소속·권한 확인 |
| STN_INSPECTION_NOT_FOUND | 404 | 해당 점검 건을 찾을 수 없습니다. | API-STN-09·API-STN-10 F-STN-04 E1 | 점검 번호와 관할 확인 |
| STN_MAP_HIDDEN | 404 | 현재 지도에서 볼 수 없는 지역입니다. | API-STN-01·API-STN-02 F-STN-01 E1 | 지도용 목록 갱신 |
| STN_PUBLIC_STATION_NOT_FOUND | 404 | 공개된 대여소를 찾을 수 없습니다. | API-STN-03 F-STN-01 E2 | 상세 숨김 후 목록 재조회 |
| STN_STATION_NOT_FOUND | 404 | 관할 대여소를 찾을 수 없습니다. | API-STN-05·API-STN-06 F-STN-02 E1<br>API-STN-09 F-STN-04 입력 · 관할 확인 | 관할 지점 확인 |
| STN_CHANGE_NOT_ALLOWED | 409 | 현재 상태에서는 이 변경을 할 수 없습니다. | API-STN-06 F-STN-02 E2·E4 | 최신 상태와 허용 전환 확인 |
| STN_LAST_RETURN_STATION | 409 | 반납할 다른 대여소를 먼저 운영해 주세요. | API-STN-06 F-STN-02 E4 | 대체 지점 등록·설치 후 상세 재확인 |
| STN_EMERGENCY_NOT_ALLOWED | 409 | 긴급 중지 조건이 변경됐습니다. | API-STN-06 F-STN-02 E4 | 지자체 중지 확정과 마지막 지점 여부 재확인 |
| STN_VERSION_CONFLICT | 409 | 다른 변경이 먼저 저장됐습니다. 최신 내용을 확인해 주세요. | API-STN-06 F-STN-02 E2 | 최신 상세에서 변경할 값을 다시 확인 |
| STN_IMPORT_CONFLICT | 409 | 기존 작업과 요청 내용이 다릅니다. | API-STN-11·API-STN-12·API-STN-13 F-STN-05·10 S1 E1 | 전체 거절, 기존 결과 보존 후 반영 보류 |
| STN_INSPECTION_CLOSED | 409 | 이미 처리한 점검입니다. | API-STN-10 F-STN-04 E1 | 현재 결과 조회 |
| STN_KEY_CONFLICT | 409 | 최초 요청과 내용이 다릅니다. | API-STN-07 F-STN-03 E1 | 최초 내용 확인, 등록 후 수정은 API-STN-06 |
| STN_REGISTRATION_BLOCKED | 409 | 현재 이 지역에 자산을 등록할 수 없습니다. | API-STN-07 F-STN-03 E2<br>API-STN-11·API-STN-12 F-STN-05 E2 · F-STN-10 E5 · S1 E2 | 허용 여부 확인, 실제 종료 후 재시도 금지 |
| STN_RESULT_CURSOR_CHANGED | 409 | 재개 후 결과가 변경되었습니다. | API-STN-13 F-STN-05·10 S1 2단계 | 커서 없이 첫 행부터 확인 |
| STN_RESUME_UNAVAILABLE | 409 | 현재 이 작업을 재개할 수 없습니다. | API-STN-12 F-STN-05·10 S1 E2·E4 | 성공 행 혼합 거절 시 결과를 모두 확인하고 미등록 행만 새 순번으로 요청 |
| STN_AREA_UNAVAILABLE | 503 | 지금은 관할 행정구역을 확인할 수 없습니다. | API-STN-06 F-STN-02 E2 · R-STN-05<br>API-STN-07 F-STN-03 E4 · R-STN-05<br>API-STN-18 F-STN-11 E1 | 기준표 복구 후 재시도 |
| STN_IMPORT_UNAVAILABLE | 503 | 처리 기록을 확인할 수 없습니다. | API-STN-11·API-STN-12·API-STN-13 F-STN-05 E3 · F-STN-10 E5 · S1 E2 | 기존 작업 조회 후 허용 범위만 재시도 |
| STN_MAP_UNAVAILABLE | 503 | 선택한 지역을 조회할 수 없습니다. | API-STN-01·API-STN-02·API-STN-03 F-STN-01 E3 | 목록 유지 후 재조회 또는 다른 지역 선택 |
| STN_SERVICE_UNAVAILABLE | 503 | 잠시 후 다시 확인해 주세요. | 전체 · 공통 규격 6장, 별도 오류가 없는 일시 장애 | 조회 재확인, 변경은 기존 결과 먼저 대조 |
| STN_SNAPSHOT_UNAVAILABLE | 503 | 대여소 원본을 조회할 수 없습니다. | API-STN-15·API-STN-16·API-STN-17 F-STN-11 E1 | 기존 사본 유지, 실패 구간 재확인 |
| STN_TENANT_UNAVAILABLE | 503 | 지자체 운영 상태를 확인할 수 없습니다. | API-STN-06 F-STN-02 E4 · API-STN-07 F-STN-03 E3 | 입력 유지. 긴급 중지는 최신 상세 확인 후 재시도, 등록은 같은 키로 재확인 |

### 외부 거절과 오류 응답을 만들지 않는 경우

| 경계 또는 기능·예외 | 응답과 조치 |
| --- | --- |
| [Gateway 2.1](../gateway/Gateway_API명세서.md#21-gateway가-직접-답하는-응답) D-GWY-14 · API-STN-01~10 · F-STN-01 E6 | 지역 번호 누락·형식 오류 400은 헤더 수정, 404 `GWY_TENANT_NOT_FOUND`는 미등록 번호 확인, 410 `GWY_TENANT_REMOVED`는 해당 지역 재시도 중단과 중앙 Rental 이용 내역 조회. 대체 지역으로 보내지 않는다. API-STN-01~03의 지도 연동 기준은 철거 번호의 표시·대여소·검색 결과·선택 상태만 즉시 숨긴 뒤 API-TNT-01 지도용 목록을 자동 갱신하는 것이다. 갱신 실패나 늦은 응답으로 해당 번호를 복원하지 않고 다른 지역의 기존 표시를 유지한다. |
| 관리자 외부 인증과 요청 제한 | 로그인 실패 401은 재로그인, 권한 위반 403은 소속·역할 확인. 과도한 요청에 429를 받으면 대기한다. Gateway·WAF에서 거절한 코드의 원본은 해당 제공자가 관리한다. |
| F-STN-01 E3 · F-STN-01 E5 | 지역 무응답은 선택 지역만 조회 불가, 전국 목록 실패는 Tenant 재조회. 둘 다 빈 목록 성공으로 표시하지 않는다. |
| F-STN-01 E7 · F-STN-02 E3 | 개별 재고의 DELAYED·READ_FAILED만 구분해 200을 유지한다. |
| F-STN-03 E1 · F-STN-02 기본 4단계 | 같은 키·내용 등록은 최초 응답, 허용된 동일 값 변경은 현재 정보만 반환한다. |
| F-STN-02 E4 | 다른 반납처가 없으면 일반 중지·폐쇄 거절. 긴급 일시 중지 요건과 운영 종료 여부를 확인한다. |
| F-STN-05·10 S1 E1·E2·E3·E4 | 내용 충돌과 새 재개 순번에 기존 성공 행 포함은 전체 거절, 무응답은 기존 결과 재확인, Tenant 확인 실패는 Integration이 전송 전에 중단한다. 이미 접수된 자동 작업은 보류한다. |
| F-STN-06 E1 | 이전 차수와 같은 차수·같은 수량의 일반 중복은 두 시각과 지연 여부를 유지한다. |
| F-STN-06 E2 | 미등록 지점은 원문·사유를 남기고 등록 확인 후 원래 지점으로 재처리한다. |
| F-STN-06 E3 | 재계산 확인 전 같은 차수의 다른 일반 총량은 충돌로 표시한다. 같은 차수의 재계산 표시 또는 더 높은 정상 차수로 해소한다. |
| F-STN-06 E4 | 누락·저장 실패는 필요한 최고 차수 이상을 반영할 때까지 지연을 유지한다. |
| F-STN-06 E5 · F-STN-08 E1·E3 | 소속 오류·불완전한 원문 또는 등록 불가가 확인된 건은 원문과 사유를 남기고 반영 불가로 마감한다. 실제 종료로 추가 저장 차단 후 진행 중 저장이 0건이고 원본에 없는 지점은 등록 불가로 확정한다. |
| F-STN-07 E1 · F-STN-07 E2 | 200의 수량 null과 항목별 무응답 모두 확인 불가다. 확인된 0곳은 미충족이다. |
| F-STN-08 E1 | 미등록·조회 장애는 보관 후 재처리하고, 소속 오류는 다른 지점으로 옮기지 않는다. |
| F-STN-08 E2 | 같은 지점·기준일은 기존 접수 시각을 보존한다. 재개방·재알림하지 않는다. |
| F-STN-08 E3 | 필수 항목 누락·복수 이상 종류면 점검·알림을 생성하지 않는다. 보완 요청을 기다리지 않는다. |
| F-STN-08 E4 | 저장 실패는 점검과 발행 기록 모두 취소 후 원문 재처리, 발행만 실패하면 최초 번호·기한으로 재전송한다. |
| F-STN-11 E1 · F-STN-11 E2 | 무응답은 기존 사본 유지, 타 지역 지점 제외·현재 설치 없음은 정상 조회로 구분한다. |
| F-STN-12 E1 | 타 지역·동일 중복·역순 무시. 같은 번호 충돌·필수값 누락은 상태와 이름을 분리해 대조한다. |
| F-STN-12 E2 | 현재 적용 번호의 불연속·필수값 누락·상태 충돌은 API-TNT-29로 최신 변경 번호와 현재 적용 번호를 각각 확인한다. 닫힌 예약 번호만 다르면 원본을 따로 조회하지 않는다. |
| F-STN-12 E3 | 대조 실패·늦은 응답은 최신 기록과 종료 차단을 보존한다. 이름만 실패하면 기존 이름을 유지한다. |
| F-STN-12 E4 | 같은 정보 변경 번호에 이름이 달라도 기존 이름을 유지한다. 일일 대조로 확인한 충돌은 4.3에 따라 번호별로 한 번만 알린다. 더 큰 번호를 반영하면 충돌을 해소한다. 정정한 번호에서 재발하면 Tenant가 자동 정정을 멈추고 ROOT에 한 번 알린다. |

## 7. 미정

남은 미정은 없다. 철거 전 상세 보존([API-RNT-52](../rental/Rent_API명세서.md#api-rnt-52))의 대여소 이름은 Rental이 길이 제한 없이 원문 그대로 받고 [중앙 이용 내역](../rental/Rent_ERD.md#340-ride_history)도 원문을 보존한다(Rent D-RNT-167, D-STN-34).

## 부록. 후속 작업과 검증

**Station이 확정한 발행·제공 기준과 상대 담당자의 후속 작업**

| API·이벤트 | Station 기준 | 상대 담당자의 후속 작업 | 확인 시점 |
| --- | --- | --- | --- |
| F-STN-12 E4 · EV-STN-03·EV-TNT-03 · API-STN-01~03 | 지도·검색의 개별 지점과 상세 응답에서 `tenantName`은 사본을 처음 받기 전까지 null이다. 충돌 시 더 큰 번호를 반영할 때까지 기존 이름을 유지한다. | 9번 충돌은 10번 정정본 한 건, 10번 적용 뒤 9번 지연 통지는 경보 0건, 10번에서 재발하면 추가 정정 0건·ROOT 경보 1건인지 확인한다. 운영 종료 후 정정으로 지도 노출이나 등록이 재개되지 않아야 한다. | 충돌 복구 연동 시험 때 |
| F-STN-11 · API-STN-18 | 관할표의 자치구·행정동 코드와 한글 명칭, 활성 여부를 제공한다. | 해당 지자체와 승인 원본·공급 절차를 확인한다. 권역 저장 직전 재조회 및 페이지 간 기준표 변경 시의 저장 차단을 시험한다. | 실제 자료 적재 및 호출 연동 전 |
| F-STN-01 E6 · API-STN-01~03 | [API-TNT-01](../tenant/Tenant_API명세서.md#api-tnt-01)의 D-TNT-50(안)에 따라 철거 번호를 즉시 숨긴 뒤 목록을 자동 갱신하는 순서를 연동 기준으로 채택했다. | 앱 담당자가 Tenant·Gateway와 410 처리 순서의 적용과 안내 문구를 확인한다. | 지도 연동 시험 전 |
| EV-STN-01 · API-STN-15·16 | Prediction은 API-STN-15로 번호와 버전을 비교하고 API-STN-16으로 누락된 이름과 적용 시각을 복구한다. 신규·폐쇄 지점도 포함한다. Station은 AI를 직접 호출하지 않는다. | [Prediction 사본](../prediction/Prediction_ERD.md#31-station_copy)은 길이 제한 없는 `text`로 바뀌었다. 100자·101자 이름으로 일반·대량 이벤트 및 상세 조회 결과를 비교한다. 기준정보 파일의 이름과 적용 시각도 확인한다. Prediction·AI팀은 좌표·고도·인접 관계·평소 이용량 등 기초 자료의 갱신 주체와 시점을 정한다. | 예측 대상 갱신 연동 전 |

**실측과 운영 검증**

- API-STN-01~03은 지도 응답과 앱 표시 시간을 나눠 측정한다. 410 뒤 목록 갱신이 실패하거나 이전 응답이 도착해도 해당 번호만 계속 숨기는지 확인한다.
- API-STN-11~13은 묶음·재개 순번·결과 페이지별 5,000행 경계에서 중단 후 복구와 중복 방지를 시험한다. API-STN-15·16은 번호·버전 5,000건과 상세 500건의 응답 크기와 시간을 측정한다.
