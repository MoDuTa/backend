# Gateway(gateway) API 명세서

> [공통 규격](../공통_API·DB규격.md) 1~6장과 8·9장을 적용합니다. Gateway는 DB를 두지 않습니다. [관리자 웹 본인 세션 확인](#api-gwy-01)은 Gateway가 직접 답합니다. 이 API와 업무 서비스 17개의 외부 API를 **경로 목록**(1.5)에 넣고 부록 A에서 대조합니다.
>
> 라우트 규칙 90개 · 대조한 외부 API 305개(경로 316개) · Gateway 오류 코드 20개

- 담당 · 한일
- 작성일 · 2026-12-19
- 기준 · [Gateway 기능명세서](Gateway_기능명세서.md) / 기준 커밋 `837c59e` 및 12/23 소셜 가입 경로 제거와 연결 해제 추가(D-GWY-24·27) / ERD 없음(DB를 두지 않음)
- 경로 · 서비스 경로는 외부 요청의 `/api` 접두어를 뗀 경로입니다. 바깥 주소는 `/api` + 이 문서의 경로입니다(D-GWY-13).
- 표기 · "(안)"은 기능명세서의 (안)을 그대로 옮긴 값이거나 이 문서의 제안값, "(확인 필요)"는 다른 서비스나 팀 결정에 달린 값입니다.

**이 문서에서 정한 구현 기준**(기능명세서에 없어 여기서 정한 것. 계약에 영향이 큰 것은 7장에도 적었습니다)

| 항목 | 기준 |
|---|---|
| 라우트 번호 | `RT-GWY-{두 자리}`. 01~57은 지역·중앙 업무 서비스, 58~62는 tenant, 63~74·82·84·85는 account, 75~79는 policy, 80·81은 notification, 83은 settlement |
| 규칙의 단위 | 메서드와 경로 패턴의 묶음. `*`는 경로 한 마디, `**`는 그 아래 전부. 한 요청은 규칙 하나에만 걸림(규칙끼리 겹치지 않게 나눔) |
| 규칙을 나누는 기준 | 대상 서비스, 허용 역할, 통과하는 세션 종류, 응답 대기·본문 크기·요청 한도가 다르면 따로 나눔. 같으면 접두어 하나로 묶음 |
| 접두어 규칙 안의 없는 경로 | Gateway는 통과시키고 서비스가 404로 답함. 구역·역할·세션 확인은 이미 끝난 뒤임 |
| 이용 내역 상세의 전환 | Gateway는 경로를 바꿔 보내지 않음. 전환한 지자체의 지역 경로(RT-GWY-06)는 410으로 답하고 앱이 중앙 경로(RT-GWY-14)를 부름. 미배포는 전환 없이 차단. 배포한 지역의 전환은 중앙 rental 기록(API-RNT-54) 먼저, Gateway 설정 나중(D-GWY-19, Rent D-RNT-163) |
| 오류 코드 | 6장의 `GWY_...` 20개. `GWY_TENANT_NOT_FOUND`, `GWY_TENANT_REMOVED`는 D-GWY-14의 이름 그대로 |
| 제한된 세션의 거절 | 사유마다 오류 코드를 따로 둠(F-GWY-01 E5의 "이유를 함께 알림"). 응답 형식은 공통 규격 6장 그대로 |
| 한도 초과의 남은 시간 | `Retry-After` 헤더(초) |
| 연결 실패와 응답 대기 초과 | 503 `GWY_UPSTREAM_UNAVAILABLE`, 504 `GWY_UPSTREAM_TIMEOUT`으로 나눔(공통 규격 6장) |
| `X-Session-Type` 값 | account의 세션 종류 코드 `NORMAL`, `FIRST_CHANGE_RESTRICTED`, `READY_CHECK_PENDING`, `PROCESSING_RESTRICTED`를 그대로 씀([API-ACC-57](../account/Account_API명세서.md#api-acc-57)). 신고 규칙을 통과하는 것은 `NORMAL`과 `PROCESSING_RESTRICTED`뿐 |
| Gateway의 내부 호출 헤더 | `X-Internal-Service: gateway`와 Gateway의 내부 토큰. 값은 서비스 이름만 쓰고 지역은 `X-Tenant-ID`로 구분(12/19 확정) |

[경로 목록](#1-경로-목록) · [Gateway가 직접 답하는 응답](#2-외부-api) · [내부 API](#3-내부-api) · [보내는 이벤트](#4-보내는-이벤트) · [받는 이벤트](#5-받는-이벤트) · [오류 코드 전체](#6-오류-코드-전체) · [미정](#7-미정) · [부록 A 전수 대조](#부록-a-전수-대조)

## 1. 경로 목록

1.1~1.4는 모든 규칙에 함께 적용하는 기준이고, 1.5가 규칙 표입니다. 경로 목록에 없는 경로는 모두 거절합니다(R-GWY-01).

Gateway가 직접 제공하는 외부 API는 다음과 같습니다.

| 번호 | 메서드 | 경로 | 호출자 | 기능 | 멱등성 |
|---|---|---|---|---|---|
| [API-GWY-01](#api-gwy-01) | GET | /me/gateway/sessions/current | ROOT, account 운영 담당자, 청구 운영 담당자, 중앙 MASTER·GENERAL, 지자체 MASTER·GENERAL | F-GWY-01 로그인이 필요한 요청 처리 A2 | 없음(조회) |

### 1.1 구역별 확인

| 구역 | 쓰는 사람 | 토큰·세션 확인 | 역할 확인 | 그 밖의 확인 | 기능 |
|---|---|---|---|---|---|
| 공개(구역 이름 없음) | 누구나 | 보지 않음 | 없음 | 한도가 있는 업무는 1.4에서 지정한 카운터로 셈. 지역 경로면 대상 지자체 확인 | F-GWY-02 공개 요청 처리 |
| `/me` | 로그인한 본인 | 요청마다 확인 | 규칙의 허용 역할 | 세션 종류별 허용 업무(1.6) | F-GWY-01 로그인이 필요한 요청 처리 |
| `/admin` | 지자체 관리자 | 요청마다 확인 | `TENANT_MASTER`, `TENANT_GENERAL` 가운데 규칙이 허용한 역할 | 지역 경로면 대상 지자체가 소속과 같은지 | F-GWY-01 로그인이 필요한 요청 처리 |
| `/central` | 중앙 관리자 | 요청마다 확인 | `CENTRAL_MASTER`, `CENTRAL_GENERAL` 가운데 규칙이 허용한 역할 | 지역 경로면 대상 지자체가 필수 | F-GWY-01 로그인이 필요한 요청 처리 |
| `/driver` | 배송기사 | 요청마다 확인 | `DRIVER` | 대상 지자체가 소속과 같은지. 중지 처리 중이면 1.6의 규칙만 | F-GWY-01 로그인이 필요한 요청 처리 |
| `/ops` | ROOT, account 운영 담당자, 중앙 MASTER, 청구 운영 담당자 | 요청마다 확인 | 규칙의 업무별 역할 | IP로 막지 않음. 운영진 역할과 업무별 권한으로 제한(D-GWY-07) | F-GWY-01 로그인이 필요한 요청 처리 |
| `/device` | 자전거 단말 | 보지 않음 | 없음 | 지역 rental로만 보냄. 서명은 rental이 확인(D-GWY-15) | F-GWY-03 단말 메시지 보내기 |
| `/internal` | 서비스 | — | — | 바깥에서 오면 404 `GWY_ROUTE_NOT_FOUND`. 서비스끼리는 Gateway를 거치지 않고 바로 부름 | F-GWY-01 로그인이 필요한 요청 처리 E1 |

- 세션 확인은 요청마다 하고 결과를 다시 쓰지 않습니다. Redis의 세션 기록을 먼저 보고, 기록이나 판정에 필요한 값이 없거나 '원본 확인' 표시가 있거나 Redis가 응답하지 않으면 그 요청마다 account에 묻습니다. 둘 다 확인하지 못하면 막습니다(D-GWY-03·09).
- 역할 값은 account의 코드입니다: `ROOT`, `CENTRAL_MASTER`, `CENTRAL_GENERAL`, `TENANT_MASTER`, `TENANT_GENERAL`, `DRIVER`, `CITIZEN`, `BILLING_OPERATOR`(청구 운영 담당자). account 운영 담당자는 `ACCOUNT_OPERATOR`이고 ROOT가 발급합니다.
- Gateway는 역할과 경로만 봅니다. 본인 자료인지, 자기 지자체 자료인지, 본문에 따라 갈리는 권한은 서비스가 다시 확인합니다(공통 설계 6.2).

### 1.2 헤더

**바깥에서 온 값을 지우는 헤더**(F-GWY-01·02 2단계, F-GWY-03 2단계)

| 헤더 | 처리 | 근거 |
|---|---|---|
| `X-User-ID`, `X-User-Role`, `X-User-Tenant-ID` | 지움. 로그인을 확인한 요청에만 검증한 값으로 다시 붙임 | R-GWY-02, D-GWY-04 |
| `X-Session-ID`, `X-Session-Absolute-Expires-At`, `X-Session-Version`, `X-Session-Type` | 지움. 검증한 세션의 값으로만 다시 붙임 | D-GWY-04·12·18 |
| `X-Account-Status-Version` | 지움. 역할이 `BILLING_OPERATOR`인 요청의 RT-GWY-21·86·87에만 세션에 묶인 로그인 당시 값으로 붙임 | F-GWY-01 7단계, D-GWY-07 |
| `X-Internal-Service`, `X-Internal-Token` | 지움. Gateway 자기 값으로 붙임 | R-GWY-02, D-GWY-16 |
| `X-Tenant-ID` | 요청 대상 후보로 먼저 따로 읽고 지움. 검증한 번호로 다시 붙임 | D-GWY-11 |
| `X-Request-ID` | 외부 값을 지우고 Gateway가 발급한 추적 번호를 이후 호출에 유지 | 공통 규격 2.2 |
| `X-Forwarded-For` | 믿지 않음. 이용자 IP로 쓰지 않음 | D-GWY-16 |

**Gateway가 서비스에 붙이는 헤더**

| 헤더 | 붙이는 때 | 값 | 근거 |
|---|---|---|---|
| `X-Request-ID` | 모든 요청 | 요청 추적 번호. Gateway의 오류 응답 `requestId`와 같은 값 | 공통 규격 2.2·6장 |
| `X-Internal-Service`, `X-Internal-Token` | 모든 요청 | `gateway`와 Gateway의 내부 토큰. 서비스는 이 토큰이 있는 요청의 신뢰 헤더만 믿음 | R-GWY-02, D-GWY-16 |
| `X-Tenant-ID` | 지역으로 가는 요청, 이전 지자체의 이용 내역 조회(RT-GWY-14~16) | 검증한 대상 지자체 번호 세 자리 | D-GWY-11 |
| `X-User-ID` | 로그인한 모든 요청 | 계정 번호 | D-GWY-04 |
| `X-User-Role` | 로그인한 모든 요청 | 역할 코드 | D-GWY-04 |
| `X-User-Tenant-ID` | 지자체 관리자, 배송기사 | 소속 지자체 번호. 대상(`X-Tenant-ID`)과 구분 | D-GWY-04 |
| `X-Session-ID` | 로그인한 모든 요청 | 확인한 세션 번호 | D-GWY-04·12 |
| `X-Session-Absolute-Expires-At` | 로그인한 모든 요청(푸시 기기 등록 필수) | 세션의 절대 만료 시각. 시간대 포함. 앱이 보낸 값이나 Access 토큰 만료 시각으로 대신하지 않음 | D-GWY-12 |
| `X-Session-Version` | 로그인한 모든 요청 | 확인한 세션 버전 | D-GWY-04 |
| `X-Session-Type` | 신고 요청(RT-GWY-34~38) | 확인한 세션 종류 코드. 이 규칙들을 통과하는 값은 `NORMAL` 또는 `PROCESSING_RESTRICTED` | D-GWY-18 |
| `X-Account-Status-Version` | 역할이 `BILLING_OPERATOR`인 요청 가운데 수동 확인 업무(RT-GWY-21)와 웹 설정·접속·팝업 및 알림함 요청(RT-GWY-86·87). 다른 역할과 다른 규칙에는 붙이지 않음 | 세션에 묶인 로그인 당시 계정 상태 버전. 값이 없으면 403 `GWY_ACCOUNT_STATUS_VERSION_MISSING` | F-GWY-01 7단계 |

- 공개와 `/device` 요청에는 사용자 항목(`X-User-*`, `X-Session-*`)을 붙이지 않습니다(R-GWY-02).
- 이용자 IP는 CloudFront가 붙이는 `CloudFront-Viewer-Address`에서만 읽습니다(D-GWY-16). 요청 한도의 IP가 이 값입니다. 서비스로는 넘기지 않습니다.
- `Authorization` 헤더는 검증한 뒤 지우고 넘깁니다(D-GWY-21). 서비스는 토큰을 받지 않고 신뢰 헤더만 씁니다. 공개 구역의 토큰 재발급과 로그아웃(RT-GWY-66)은 account가 본문의 토큰을 직접 확인합니다(R-GWY-03, [API-ACC-11](../account/Account_API명세서.md#api-acc-11)·[12](../account/Account_API명세서.md#api-acc-12)).
- `Idempotency-Key`는 원 요청 그대로 전달합니다. API-ACC-82~84의 키 검증·재사용 판정은 account가 담당합니다. 공개 요청에도 외부 인증·내부 호출 헤더를 신뢰하지 않습니다.
- 서비스의 응답은 상태 코드와 본문을 그대로 돌려줍니다. Gateway는 다시 보내지 않습니다(F-GWY-01 E7).

### 1.3 지역 선택

지역 서비스 7개(rental, bike, station, integration, field-ops, report, prediction)로 가는 요청은 대상 지자체 번호로 그 지역의 서비스 하나를 고릅니다. 인프라는 [지역 경로 설정](#gateway-checks)에 지자체 번호별 상태만 배포합니다. Gateway는 `ACTIVE`인 지역의 서비스 주소를 서비스 이름과 지자체 번호로 만듭니다(D-GWY-16·30). tenant에 묻지 않고 Redis의 지자체 상태도 읽지 않습니다.

1.5 표의 '지역 선택' 열은 아래 값을 씁니다.

| 값 | 뜻 |
|---|---|
| 없음 | 중앙 서비스로 보냄. `X-Tenant-ID`가 와도 지역으로 보내지 않고 붙이지도 않음. 지자체를 고르는 값은 서비스가 쿼리·본문으로 받음 |
| 헤더 | `X-Tenant-ID` 필수. 형식(001~999)과 등록·철거 여부를 확인하고 그 지역에 보냄 |
| 헤더 = 소속 | '헤더'에 더해, 세션에서 확인한 소속 지자체와 같아야 함(지자체 관리자, 배송기사) |
| 헤더 + 경로 번호 | '헤더'에 더해, 경로의 자전거 식별번호·대여 요청 번호·대여 번호 앞 3자리와 같아야 함. 배송기사는 세션의 소속 지자체도 같아야 함 |
| 경로 | `/device` 경로의 자전거 식별번호 앞 3자리로 지역을 고름. `X-Tenant-ID`도 그 값으로 붙임 |
| 헤더(이전 번호 포함) | 중앙 rental로 보냄. `X-Tenant-ID`는 형식과 등록 여부만 확인하고 철거된 번호도 그대로 넘김 |

| 판정 | 응답 | 근거 |
|---|---|---|
| `X-Tenant-ID` 누락 또는 형식 오류 | 400 `GWY_TENANT_ID_INVALID` | D-GWY-14 |
| 지역 경로 설정에 없는 번호 | 404 `GWY_TENANT_NOT_FOUND` | D-GWY-14 |
| 철거한 지역 또는 지역 차단을 배포한 지역(미배포 증빙을 확인한 번호 포함) | 410 `GWY_TENANT_REMOVED`. 지역에 보내지 않음 | D-GWY-14·19 |
| 소속이나 경로의 번호와 다름 | 403 `GWY_TENANT_MISMATCH` | R-GWY-01 지역 선택 |

- 어느 경우에도 다른 지역으로 대신 보내지 않고, 재등록한 지자체 번호로 바꾸지 않습니다(D-GWY-11·14).
- 여러 지자체를 함께 보는 조회는 화면이 지자체마다 요청합니다. Gateway는 응답을 합치지 않고 조합 경로를 두지 않습니다(Rent D-RNT-145, Report D-RPT-14).
- 운영 중지·종료 예정과 종료 확정은 Gateway가 보지 않습니다. 지역 서비스가 자기 사본으로 판정합니다(공통 설계 8장). 배포한 지역은 종료 뒤에도 지역 차단 설정을 적용하기 전까지 전달합니다.
<a id="gateway-checks"></a>

**지역 경로 설정과 인프라 검증** (F-GWY-01 로그인이 필요한 요청 처리, D-GWY-19·30)

인프라가 ConfigMap을 `/etc/moduta/routes/routes.yaml`에 마운트합니다. Gateway는 기존 경로·권한 규칙과 함께 읽고 서비스 주소는 기존 규칙으로 생성합니다. 운영 배포에서 파일 누락·잘못된 지자체 번호·허용하지 않는 상태는 기동을 차단합니다. 로컬 개발의 포트 설정은 유지합니다.

```yaml
moduta:
  gateway:
    regions:
      "001": BLOCKED
      "002": ACTIVE
```

| 설정 | 지역 업무 경로(예: RT-GWY-06) | RT-GWY-14 중앙 상세 |
|---|---|---|
| `ACTIVE` | 지역 전달. 운영 종료 후 정리 중에도 유지 | 중앙 rental에 전달 |
| `BLOCKED` | 중앙 전환 또는 미배포 증빙 확인 후 410, 지역 전달 0건 | 중앙 rental에 전달 |
| `REMOVED` | 철거 후에도 410, 지역 전달 0건 | 중앙 rental에 전달 |
| 미등록 번호 | 404 | 404 |

중앙 상세 조회 가능 여부는 중앙 rental의 전환 기록으로 판단합니다. Gateway는 지역 요청을 중앙으로 다시 보내지 않습니다. 최초 배포 때는 두 Pod의 지역 전달을 확인해 인프라가 EV-INF-01로 결과를 보냅니다. 철거 전에는 배포한 지역의 [API-RNT-54](../rental/Rent_API명세서.md#api-rnt-54) 전환 기록 또는 등록 취소·미배포 증빙을 확인하고 설정을 순차 배포합니다.

검증·재검증 전에 `infra-deployer`가 [API-TNT-35 Gateway 검증 상태 조회](../tenant/Tenant_API명세서.md#api-tnt-35)의 11개 키와 현재 종료 건·유형별 근거를 대조합니다. 미확인·만료·불일치·장애 시 보류합니다. 미배포만 Rental 기록과 차수가 없고 별도 미배포 증빙이 필요합니다. Gateway는 이 API를 호출하지 않습니다.

1. `infra-ops`의 `infra-gateway-verifier`가 Service를 통하지 않고 `central`의 서로 다른 Gateway Pod 두 대를 TCP 8080으로 각각 호출합니다. Pod UID와 승인된 설정 버전을 대조합니다. 인프라가 승인된 로그인으로 받은 시민 Access Token만 검증 Job에 전달합니다. 비밀번호·Refresh Token은 전달하지 않습니다. 검증 중 추가 로그인 없이 같은 시민 세션을 유지합니다. [공통 규격 9장](../공통_API·DB규격.md)에 따라 데모 환경의 Pod 직접 호출은 평문 HTTP입니다. 사설 서브넷·보안 그룹·NetworkPolicy로 접근을 제한해도 토큰은 전송 중 암호화되지 않습니다. 데모 외 환경의 전송 보호 방식은 미정입니다.
2. 격리 시험 예시에서 각 Pod의 서울(001) RT-GWY-06은 410·서울 rental 전달 0건, 별도 요청인 RT-GWY-14는 아래 유형별 응답·중앙 rental 실제 처리를 확인합니다. 대전(002) RT-GWY-06의 200·대전 rental 실제 처리·다른 지역 자료 혼입 없음을 모두 확인해야 해당 Pod의 `otherTenantsPassed=true`입니다. 서울 4건과 대전 2건을 구분해 기록합니다.
3. 검증 Job은 요청별 익명 참조값과 결과만 남깁니다. 실제 계정·대여 번호와 인증정보는 로그·이벤트·증빙에서 제외합니다. 인프라가 별도 수집한 요청·전달 기록과 대조한 뒤 담당자가 최종 확인합니다. 검증 Job에는 Kafka 접근 권한이 없습니다. `infra-deployer`가 읽기 전용 결과와 승인 근거를 대조하고 [EV-INF-04·05](../tenant/Tenant_API명세서.md#gateway-evidence)를 발행합니다.
4. 한쪽 실패·증빙 누락·무효화 통지 실패·실제 상태 확인 불가 시 철거를 보류합니다. 설정 변경·원복 전 또는 Pod 교체 감지 즉시 해당 증빙을 무효화합니다. 경로 검증 실패 시 원본과 서비스를 유지하고 실패한 설정을 복구합니다. 중앙 전환 기록을 유지한 채 두 Pod의 지역·중앙 응답과 실제 전달을 다시 확인합니다. 일시 장애로 중앙 전환을 취소하지 않습니다.
5. 철거 재개 시 API-TNT-35부터 다시 확인하고 두 Pod의 전체 검증을 거칩니다. 증빙이 바뀌면 삭제 전 보류된 `WAITING` 작업에 새 증빙으로 [Tenant 재승인](../tenant/Tenant_API명세서.md#api-tnt-34)이 필요합니다. 삭제 직전에 검증 상태 → 승인 → 최신 증빙·실제 두 Pod 순서로 다시 대조합니다.

**유형별 검증과 원복** · 같은 시민 세션과 같은 대상 번호를 두 Pod에서 씁니다. 운영 중인 다른 지역은 본인 이력을 준비하고, 대상 지역은 `WITH_HISTORY`일 때만 실제 본인 이력을 준비합니다. 그 외에는 해당 지역 형식에 맞는 미존재 대여 번호로 확인합니다. 예상 오류는 요청별 처리 기록과 함께 경로 전달만 입증합니다. Gateway 자체 404·인증 실패·미실행은 통과가 아닙니다.

| 유형 | RT-GWY-14 중앙 rental | 전환을 되돌리기 전 두 Pod 각각의 RT-GWY-06 |
|---|---|---|
| `WITH_HISTORY` | 같은 시민의 동일 이력 200 | `ACTIVE` 복구 후 지역 rental 본인 상세 200 |
| `ZERO_HISTORY`·`WITHDRAWN_ONLY`·`EXPIRED_ONLY` | 404 `RNT_RIDE_NOT_FOUND` | `ACTIVE` 복구 후 지역 rental이 처리한 404 `RNT_RIDE_NOT_FOUND` |
| `NEVER_DEPLOYED` | 409 `RNT_DETAIL_NOT_SWITCHED` | `BLOCKED` 유지, 미배포와 지역 전달 0건 재확인. API-RNT-54 호출 없음 |

두 Pod의 지역 전달 복구를 확인한 뒤에만 기존 차수를 무효화합니다. 마지막 회원 연결이 끊겼다면 지역 rental의 예상 404를 양쪽에서 확인한 뒤 새 차수로 인수 검증·전환하고 `WITHDRAWN_ONLY`로 다시 검증합니다. 확인할 수 없으면 전환 기록을 유지하고 원복 완료와 철거를 보류합니다.

**최종 승인 전 동일 건 재조회** · `WITH_HISTORY`이면 검증 Job이 기존 시민의 동일 건을 Gateway를 통해 [API-RNT-25](../rental/Rent_API명세서.md#api-rnt-25)로 다시 조회합니다. 지역 전체의 조회 가능 여부로 그 건의 결과를 대신하지 않습니다.

| 재조회 결과 | 조치 |
|---|---|
| 중앙 rental 실제 처리와 200 | 기존 증빙 유지 |
| 중앙 rental의 404 `RNT_RIDE_NOT_FOUND` | 보류하고 해당 증빙만 `HISTORY_ACCESS_CHANGED`로 무효화한 뒤 유형 재판정 |
| 409 `RNT_DETAIL_NOT_SWITCHED` | 보류하고 중앙 전환 기록 확인 |
| 401·403 | 보류하고 담당자 확인. 그 시민으로 더 조회할 수 없다고 확인되면 해당 증빙을 무효화하고 유형 재판정 |
| 5xx·시간 초과·실제 처리 불명 | 보류 후 별도 재조회. 상태 변경으로 단정하지 않음 |

회원 탈퇴·1년 경과로 조회 가능 상태가 바뀌면 먼저 확인한 쪽이 즉시 철거를 보류합니다. 인프라는 해당 증빙을 무효화하고 EV-INF-05를 보냅니다. 회원과 연결된 건이 남아 있으면 기존 유효 차수·전환과 `BLOCKED`를 유지하고 두 Pod를 재검증해 새 증빙을 발급합니다. 조회 가능한 다른 시민이 있으면 그 시민으로 200을 확인합니다. 검증 시민의 탈퇴 후 남은 연결이 모두 1년을 넘겼거나 기간 경과로 볼 이력이 없어졌으면 `EXPIRED_ONLY`로 예상 404를 확인합니다.

**중앙 관리자와 ROOT가 지역으로 가는 경로**(모두 `X-Tenant-ID` 필수. 중앙 서비스로 가는 `/central`·`/ops` 경로와 구분)

| 규칙 | 경로 | 대상 | 허용 역할 | 쓰임 |
|---|---|---|---|---|
| [RT-GWY-10](#rt-gwy-10) | `/central/rental/rentals/**`, `/central/rental/bikes/**`, `/central/rental/unrecovered-bikes` | 지역 rental | `CENTRAL_MASTER`, `CENTRAL_GENERAL` | 고른 지자체의 대여·자전거·도난·분실 조회 |
| [RT-GWY-11](#rt-gwy-11) | `/central/rental/exceptions`, `/central/rental/anomalies/**`, `/central/rental/rent-requests/*/decisions` | 지역 rental | `CENTRAL_MASTER` | 운영 종료한 지자체의 남은 예외 처리 |
| [RT-GWY-37](#rt-gwy-37) | `/central/report/reports/**` | 지역 report | `CENTRAL_MASTER` | 운영 종료 뒤 그 지역 신고 전체의 목록·상세, 미종결 신고의 결정·답변(범위는 report가 확인, Report D-RPT-11) |
| [RT-GWY-38](#rt-gwy-38) | `/central/report/unprocessed-summary` | 지역 report | `CENTRAL_MASTER`, `CENTRAL_GENERAL` | 지자체별 미처리 신고 집계 |
| [RT-GWY-41](#rt-gwy-41) | `/central/prediction/**` | 지역 prediction | `CENTRAL_MASTER`, `CENTRAL_GENERAL` | 고른 지자체의 재고·예측 현황 |
| [RT-GWY-42](#rt-gwy-42) | `/ops/prediction/**` | 지역 prediction | `ROOT` | 예측 현황, 갱신 기록, 예측 오차 |
| [RT-GWY-47](#rt-gwy-47) | `/central/field-ops/handovers` | 지역 field-ops | `CENTRAL_MASTER` | 운영 종료 뒤 잔여 자전거 인계 확인 |
| [RT-GWY-53](#rt-gwy-53) | `/central/bike/bikes/**` | 지역 bike | `CENTRAL_MASTER`, `CENTRAL_GENERAL` | 자전거 운영 상태·사유 조회(읽기 전용) |
| [RT-GWY-90](#rt-gwy-90) | GET `/ops/integration/ended/asset-conflicts`<br>POST `/ops/integration/ended/asset-conflicts/*/resolution` | 지역 integration | `ROOT` | 운영 종료 후 정리 중인 지역의 미해결 자산 결과 모순 조회와 해결 |

중앙 서비스로 가는 `/central` 경로는 RT-GWY-16(`/central/rental-history`), 27(`/central/settlement`), 31·32(`/central/mileage`), 33(`/central/statistics`)이고, 중앙 서비스로 가는 `/ops` 경로는 RT-GWY-20·21(`/ops/billing`), 48·49(`/ops/simulator`)입니다.

### 1.4 요청 한도, 응답 대기, 본문 크기

| 항목 | 값 | 걸리는 규칙 | 근거 |
|---|---|---|---|
| 대여 사전 조회 한도 | 이용자마다 1분 10회. 세션과 역할을 확인한 뒤 지자체 검증 전에 세므로 지자체 오류도 횟수에 포함함. 카운터를 쓸 수 없으면 통과 | RT-GWY-01 | 0.5, D-GWY-02·06, Rent NF-RNT-06 |
| 비밀번호 변경·탈퇴 신청·기존 수단 재인증·소셜 계정 연결 해제 | 회원 번호마다 네 경로 합산 1분 5회(안). 세션·권한 확인 뒤 전달 전에 성공·실패를 모두 세며 세션·IP·수단·제공자가 바뀌어도 공유 | RT-GWY-67의 API-ACC-20(최초 변경 포함), RT-GWY-68의 API-ACC-26(인증 수단 무관)·86·95만 | D-GWY-28 |
| 로그인·소셜 인가 | IP마다 1분 30회. 비밀번호 로그인은 IP와 로그인 식별자 조합마다 1분 5회도 적용. 로그인 식별자는 시민이면 아이디, 관리자·기사면 고정 로그인 ID이고 둘 다 본문의 `loginId`. 소셜 로그인·보안 재인증의 인가와 콜백은 IP만 검사 | RT-GWY-63·64 | D-GWY-02·06·27 |
| 전화번호 확인 시작 | IP마다 10분 30회, IP와 `phone` 조합마다 10분 5회. account의 번호·목적별 60초 대기 및 한국 날짜 하루 10회와 별도로 검사 | RT-GWY-65 | D-GWY-23·27, D-ACC-23 |
| 문자 확인 결과 | IP마다 10분 30회. 시작 한도와 분리하고 확인 대기 중에는 새 문자를 요구하지 않음 | RT-GWY-84 | D-GWY-23 |
| 가입 가능 확인·비밀번호 재설정·계정 복구·아이디 찾기·번호가 떼인 계정의 새 번호 등록 | 업무별 IP마다 10분 30회, IP와 대상 조합마다 10분 5회. 대상은 각각 `phone`, `phone`, `previousPhone`, `phone`, `newPhone` | RT-GWY-85 | D-GWY-23·27 |
| 가입 동의 제시 목록 요청 한도 | IP마다 10분 30회. 카운터를 쓸 수 없으면 막음 | RT-GWY-75의 `POST /policy/signup-presentations` | 0.5, D-GWY-02·06 |
| 공개 조회의 IP 한도 | Gateway는 세지 않음. WAF의 요청 수 기반 규칙 하나에 맡김(임계치 미정) | RT-GWY-29·39·54·58·75 | D-GWY-13 |
| 서비스 응답 대기 | 기본 10초 | 아래 둘을 뺀 모든 규칙 | 0.5 |
| 결제 승인 응답 대기 | 15초 | RT-GWY-22 | 0.5, 부록 B.1 |
| 시뮬레이터 키 파일 적재 | 응답 대기 60초(안), 본문 25MB(안) | RT-GWY-48 | 0.5, D-GWY-16 |
| 요청 본문 크기 | 기본 1MB. 넘으면 413 `GWY_BODY_TOO_LARGE` | RT-GWY-48을 뺀 모든 규칙 | 0.5 |
| account 세션 확인 응답 대기 | 1초 | 로그인이 필요한 모든 규칙 | 0.5, Account F-ACC-20 |

- 두 인스턴스가 Redis의 `gateway:limit:{한도 이름}:{대상}`을 공유합니다. 로그인의 대상은 시민이면 아이디, 관리자·기사면 고정 로그인 ID입니다(둘 다 본문의 `loginId`. D-GWY-27). 앞뒤 공백을 지우고 소문자로 바꿔 비교합니다(account가 아이디를 소문자로 바꿔 비교함, [API-ACC-08](../account/Account_API명세서.md#api-acc-08)). 전화번호는 공백·하이픈을 제거하고 국제 표기 +82 10을 010으로 바꾼 11자리로 비교합니다. 카운터에는 원문 대신 키 기반 대조값을 넣습니다. IP는 신뢰한 CloudFront 주소에서 얻습니다.
- Redis 권한은 `gateway:limit:*` 읽기·쓰기와 `account:session:*` 읽기만 필요합니다. 세션은 `GET`으로만 읽고, 한도 키에만 Lua로 `INCR`과 첫 요청의 `EXPIRE`를 한 번에 실행합니다. 초과하면 `TTL`로 남은 시간을 읽습니다. `TIME`과 `MULTI`는 쓰지 않습니다.
- **카운터 만료(안)** · 각 키의 첫 요청부터 로그인·소셜 인가, 대여 사전 조회, 회원별 네 경로 합산은 60초, 표의 10분 한도는 600초입니다. 이후 요청이나 한도 초과로 만료 시각을 연장하지 않습니다.
- 본문에서 한도에 필요한 값만 읽고 원래 본문은 그대로 전달합니다. 식별값이 없거나 형식이 틀려도 IP 횟수는 셉니다. 입력 유효성·인증 증표·문자 일치·이름 일치·번호 재인증 확인값은 account가 검증합니다. Gateway는 Octomo를 호출하지 않습니다.
- 한도 카운터를 확인하지 못하면 RT-GWY-63·64·65·84·85와 RT-GWY-75의 제시 목록 POST, RT-GWY-67의 비밀번호 변경과 RT-GWY-68의 탈퇴 신청·기존 수단 재인증·소셜 계정 연결 해제는 503 `GWY_LIMIT_UNAVAILABLE`로 차단합니다. 대여 사전 조회는 통과합니다. 세션 조회 장애의 요청별 원본 확인과 구분합니다.
- 한도를 넘으면 서비스로 보내지 않고 429와 `Retry-After`(초)로 답합니다. 가입 여부나 계정 상태는 알리지 않습니다(R-GWY-04).

### 1.5 라우트 규칙

표를 읽는 법
- 경로 패턴 앞의 메서드만 그 규칙에 걸립니다. 같은 경로라도 표에 없는 메서드는 404 `GWY_ROUTE_NOT_FOUND`입니다.
- '인증' 열의 `세션(일반)`은 일반 세션만 통과한다는 뜻입니다. `세션(일반, 탈퇴 처리 중)`은 시민의 처리 중 제한 세션도, `세션(일반, 중지 처리 중)`은 배송기사의 처리 중 제한 세션도 통과합니다. `세션(일반, 최초 변경 제한)`은 RT-GWY-67 하나뿐이고, 준비 확인 대기 세션은 이 표의 어느 규칙도 통과하지 못합니다(R-GWY-03).
- '허용 역할'에 없는 역할은 403 `GWY_FORBIDDEN`입니다.
- '근거 API'는 그 규칙에 걸리는 API의 번호입니다. 번호를 누르면 제공 서비스 문서의 해당 API로 갑니다. 요청·응답은 제공 서비스가 정의합니다.

| 번호 | 메서드와 경로 패턴 | 대상 서비스 | 지역 선택 | 인증 | 허용 역할 | 특이 처리 | 근거 API |
|---|---|---|---|---|---|---|---|
| <a id="rt-gwy-01" name="rt-gwy-01"></a>RT-GWY-01 | POST `/me/rental/rent-tickets` | rental(지역) | 헤더 | 세션(일반) | `CITIZEN` | 이용자마다 1분 10회 한도. 카운터를 쓸 수 없으면 통과(D-GWY-02·06). 본문의 자전거 식별번호와 대상 지자체의 대조는 rental이 함 | [API-RNT-01](../rental/Rent_API명세서.md#api-rnt-01) |
| <a id="rt-gwy-02" name="rt-gwy-02"></a>RT-GWY-02 | GET·POST `/me/rental/rent-requests/**` | rental(지역) | 헤더 + 경로 번호 | 세션(일반) | `CITIZEN` | 대여 요청 번호 앞 3자리를 대상 지자체와 대조 | [API-RNT-02](../rental/Rent_API명세서.md#api-rnt-02)·[03](../rental/Rent_API명세서.md#api-rnt-03), [API-RNT-06](../rental/Rent_API명세서.md#api-rnt-06) |
| <a id="rt-gwy-03" name="rt-gwy-03"></a>RT-GWY-03 | POST `/me/rental/bikes/*/device-evidences` | rental(지역) | 헤더 + 경로 번호 | 세션(일반, 탈퇴 처리 중, 중지 처리 중) | `CITIZEN`, `DRIVER` | 시민은 탈퇴 처리 중에도 반납 증거를 전달할 수 있음. 일반·중지 처리 중 배송기사는 소속 지자체의 자전거만 허용하며 다른 지자체면 403 `GWY_TENANT_MISMATCH`(R-GWY-01·03, D-GWY-10) | [API-RNT-04](../rental/Rent_API명세서.md#api-rnt-04) |
| <a id="rt-gwy-04" name="rt-gwy-04"></a>RT-GWY-04 | POST `/me/rental/bikes/*/signature-mismatch-reports` | rental(지역) | 헤더 + 경로 번호 | 세션(일반) | `CITIZEN` | 없음 | [API-RNT-05](../rental/Rent_API명세서.md#api-rnt-05) |
| <a id="rt-gwy-05" name="rt-gwy-05"></a>RT-GWY-05 | GET `/me/rental/rentals/*`<br>POST `/me/rental/rentals/*/temp-unlock-tickets`<br>POST `/me/rental/temp-unlock-requests/*/approvals` | rental(지역) | 헤더 + 경로 번호 | 세션(일반, 탈퇴 처리 중) | `CITIZEN` | 진행 중 대여 조회와 반납에 필요한 임시잠금 해제(R-GWY-03) | [API-RNT-07](../rental/Rent_API명세서.md#api-rnt-07)~[09](../rental/Rent_API명세서.md#api-rnt-09) |
| <a id="rt-gwy-06" name="rt-gwy-06"></a>RT-GWY-06 | GET `/me/rental/rides/*` | rental(지역) | 헤더 | 세션(일반) | `CITIZEN` | `BLOCKED`·`REMOVED`이면 410으로 답하고 지역에 보내지 않음. 앱은 RT-GWY-14로 다시 조회(D-GWY-11·14). `rideId` 앞자리는 대조하지 않음. 지자체 일치와 본인 소유는 rental이 확인(D-GWY-22, Rent D-RNT-164) | [API-RNT-10](../rental/Rent_API명세서.md#api-rnt-10) |
| <a id="rt-gwy-07" name="rt-gwy-07"></a>RT-GWY-07 | POST `/device/rental/bikes/**` | rental(지역) | 경로(자전거 식별번호 앞 3자리) | 단말(로그인을 보지 않음) | 없음 | 본문을 바꾸지 않고 사용자 항목을 붙이지 않음. 서명은 rental이 확인. 가상 단말은 Gateway 내부 주소로 부르고, 바깥의 `/api/device/*`는 WAF에서 막아 둠(D-GWY-15) | [API-RNT-11](../rental/Rent_API명세서.md#api-rnt-11)·[12](../rental/Rent_API명세서.md#api-rnt-12) |
| <a id="rt-gwy-08" name="rt-gwy-08"></a>RT-GWY-08 | GET `/admin/rental/rentals/**`<br>GET·POST `/admin/rental/bikes/**`<br>GET `/admin/rental/unrecovered-bikes`<br>GET `/admin/rental/exceptions`<br>POST `/admin/rental/anomalies/*/closures`<br>POST `/admin/rental/rent-requests/*/decisions` | rental(지역) | 헤더 = 소속 | 세션(일반) | `TENANT_MASTER`, `TENANT_GENERAL` | 없음 | [API-RNT-13](../rental/Rent_API명세서.md#api-rnt-13)~[19](../rental/Rent_API명세서.md#api-rnt-19), [API-RNT-21](../rental/Rent_API명세서.md#api-rnt-21)·[22](../rental/Rent_API명세서.md#api-rnt-22) |
| <a id="rt-gwy-09" name="rt-gwy-09"></a>RT-GWY-09 | POST `/admin/rental/anomalies/*/fee-confirmations` | rental(지역) | 헤더 = 소속 | 세션(일반) | `TENANT_MASTER` | 요금 항목 없음 건의 확정은 MASTER만(Rent D-RNT-141) | [API-RNT-20](../rental/Rent_API명세서.md#api-rnt-20) |
| <a id="rt-gwy-10" name="rt-gwy-10"></a>RT-GWY-10 | GET `/central/rental/rentals/**`<br>GET `/central/rental/bikes/**`<br>GET `/central/rental/unrecovered-bikes` | rental(지역) | 헤더 | 세션(일반) | `CENTRAL_MASTER`, `CENTRAL_GENERAL` | 화면에서 고른 한 지자체의 지역 rental로 보냄. 읽기 전용(Rent D-RNT-145) | [API-RNT-13](../rental/Rent_API명세서.md#api-rnt-13)~[17](../rental/Rent_API명세서.md#api-rnt-17) |
| <a id="rt-gwy-11" name="rt-gwy-11"></a>RT-GWY-11 | GET `/central/rental/exceptions`<br>POST `/central/rental/anomalies/**`<br>POST `/central/rental/rent-requests/*/decisions` | rental(지역) | 헤더 | 세션(일반) | `CENTRAL_MASTER` | 운영 종료한 지자체의 남은 예외 처리. 종료 여부는 rental이 사본으로 확인(Rent D-RNT-58) | [API-RNT-18](../rental/Rent_API명세서.md#api-rnt-18)~[21](../rental/Rent_API명세서.md#api-rnt-21) |
| <a id="rt-gwy-12" name="rt-gwy-12"></a>RT-GWY-12 | GET `/me/rental-history/current-slot` | rental-history(중앙) | 없음 | 세션(일반, 탈퇴 처리 중) | `CITIZEN` | 진행 중 대여의 지자체와 번호를 받는 첫 단계라 탈퇴 처리 중 세션도 통과 | [API-RNT-23](../rental/Rent_API명세서.md#api-rnt-23) |
| <a id="rt-gwy-13" name="rt-gwy-13"></a>RT-GWY-13 | GET `/me/rental-history/rides` | rental-history(중앙) | 없음 | 세션(일반) | `CITIZEN` | 철거 뒤에도 그대로 답함 | [API-RNT-24](../rental/Rent_API명세서.md#api-rnt-24) |
| <a id="rt-gwy-14" name="rt-gwy-14"></a>RT-GWY-14 | GET `/me/rental-history/rides/*` | rental-history(중앙) | 헤더(이전 번호 포함) | 세션(일반) | `CITIZEN` | `X-Tenant-ID`는 그 건의 지자체 번호. 철거된 번호여도 중앙으로 보내고 재등록한 번호로 바꾸지 않음(D-GWY-11) | [API-RNT-25](../rental/Rent_API명세서.md#api-rnt-25) |
| <a id="rt-gwy-15" name="rt-gwy-15"></a>RT-GWY-15 | GET `/admin/rental-history/rentals/**` | rental-history(중앙) | 헤더(이전 번호 포함) = 소속 | 세션(일반) | `TENANT_MASTER`, `TENANT_GENERAL` | 조회 전환 전이면 rental이 409 `RNT_DETAIL_NOT_SWITCHED`(일시 오류, Rent D-RNT-163)로 답함 | [API-RNT-26](../rental/Rent_API명세서.md#api-rnt-26)·[27](../rental/Rent_API명세서.md#api-rnt-27) |
| <a id="rt-gwy-16" name="rt-gwy-16"></a>RT-GWY-16 | GET `/central/rental-history/rentals/**` | rental-history(중앙) | 헤더(이전 번호 포함) | 세션(일반) | `CENTRAL_MASTER`, `CENTRAL_GENERAL` | 조회 전환 전이면 rental이 409 `RNT_DETAIL_NOT_SWITCHED`(일시 오류, Rent D-RNT-163)로 답함 | [API-RNT-26](../rental/Rent_API명세서.md#api-rnt-26)·[27](../rental/Rent_API명세서.md#api-rnt-27) |
| <a id="rt-gwy-17" name="rt-gwy-17"></a>RT-GWY-17 | GET `/me/billing/purchase-eligibility`<br>POST `/me/billing/orders`<br>GET `/me/billing/passes`<br>POST `/me/billing/passes/*/refunds`<br>GET `/me/billing/pass-guide`<br>POST `/me/billing/rental-charge-queries` | billing(중앙) | 없음 | 세션(일반) | `CITIZEN` | 대상 지자체는 쿼리·본문의 `tenantId`로 billing이 받음 | [API-BIL-01](../billing/Billing_API명세서.md#api-bil-01)~[05](../billing/Billing_API명세서.md#api-bil-05), [API-BIL-08](../billing/Billing_API명세서.md#api-bil-08) |
| <a id="rt-gwy-18" name="rt-gwy-18"></a>RT-GWY-18 | GET `/me/billing/arrears`<br>POST `/me/billing/arrears-payments`<br>GET `/me/billing/payment-results` | billing(중앙) | 없음 | 세션(일반, 탈퇴 처리 중) | `CITIZEN` | 내 미납 조회와 납부, 그 결제의 반영 결과(R-GWY-03) | [API-BIL-06](../billing/Billing_API명세서.md#api-bil-06)·[07](../billing/Billing_API명세서.md#api-bil-07), [API-BIL-10](../billing/Billing_API명세서.md#api-bil-10) |
| <a id="rt-gwy-19" name="rt-gwy-19"></a>RT-GWY-19 | GET·POST `/admin/billing/**` | billing(중앙) | 없음 | 세션(일반) | `TENANT_MASTER`, `TENANT_GENERAL` | 없음 | [API-BIL-09](../billing/Billing_API명세서.md#api-bil-09), [API-BIL-11](../billing/Billing_API명세서.md#api-bil-11)~[13](../billing/Billing_API명세서.md#api-bil-13) |
| <a id="rt-gwy-20" name="rt-gwy-20"></a>RT-GWY-20 | GET·POST `/ops/billing/cases/**`<br>GET `/ops/billing/operators` | billing(중앙) | 없음 | 세션(일반) | `CENTRAL_MASTER` | 미배정 목록과 배정·재배정, 배정할 담당 계정 목록 조회만(Billing D-BIL-52). `ROOT`와 account 운영 담당자 역할만으로는 통과하지 않음(D-GWY-07) | [API-BIL-14](../billing/Billing_API명세서.md#api-bil-14)·[15](../billing/Billing_API명세서.md#api-bil-15), [API-BIL-26](../billing/Billing_API명세서.md#api-bil-26) |
| <a id="rt-gwy-21" name="rt-gwy-21"></a>RT-GWY-21 | GET·POST `/ops/billing/my-cases/**` | billing(중앙) | 없음 | 세션(일반) | `BILLING_OPERATOR` | 세션에 묶인 계정 상태 버전을 `X-Account-Status-Version`으로 붙이고, 값이 없으면 거절(F-GWY-01 7단계) | [API-BIL-16](../billing/Billing_API명세서.md#api-bil-16)~[19](../billing/Billing_API명세서.md#api-bil-19) |
| <a id="rt-gwy-22" name="rt-gwy-22"></a>RT-GWY-22 | POST `/me/payment/payments/*/approvals` | payment(중앙) | 없음 | 세션(일반, 탈퇴 처리 중) | `CITIZEN` | 응답 대기 15초(0.5) | [API-PAY-01](../payment/Payment_API명세서.md#api-pay-01) |
| <a id="rt-gwy-23" name="rt-gwy-23"></a>RT-GWY-23 | POST `/me/payment/payments/*/cancellations`<br>GET `/me/payment/payments/*` | payment(중앙) | 없음 | 세션(일반, 탈퇴 처리 중) | `CITIZEN` | 결제 화면 취소와 결제 상태 조회(R-GWY-03) | [API-PAY-02](../payment/Payment_API명세서.md#api-pay-02), [API-PAY-06](../payment/Payment_API명세서.md#api-pay-06) |
| <a id="rt-gwy-24" name="rt-gwy-24"></a>RT-GWY-24 | GET `/me/payment/payments` | payment(중앙) | 없음 | 세션(일반) | `CITIZEN` | 없음 | [API-PAY-03](../payment/Payment_API명세서.md#api-pay-03) |
| <a id="rt-gwy-25" name="rt-gwy-25"></a>RT-GWY-25 | GET `/admin/payment/**` | payment(중앙) | 없음 | 세션(일반) | `TENANT_MASTER`, `TENANT_GENERAL` | 없음 | [API-PAY-04](../payment/Payment_API명세서.md#api-pay-04)·[05](../payment/Payment_API명세서.md#api-pay-05) |
| <a id="rt-gwy-26" name="rt-gwy-26"></a>RT-GWY-26 | GET `/admin/settlement/**` | settlement(중앙) | 없음 | 세션(일반) | `TENANT_MASTER`, `TENANT_GENERAL` | 없음 | [API-SET-01](../settlement/Settlement_API명세서.md#api-set-01) |
| <a id="rt-gwy-27" name="rt-gwy-27"></a>RT-GWY-27 | GET `/central/settlement/**` | settlement(중앙) | 없음 | 세션(일반) | `CENTRAL_MASTER`, `CENTRAL_GENERAL` | 없음 | [API-SET-02](../settlement/Settlement_API명세서.md#api-set-02)·[03](../settlement/Settlement_API명세서.md#api-set-03) |
| <a id="rt-gwy-28" name="rt-gwy-28"></a>RT-GWY-28 | GET `/me/mileage`<br>GET `/me/mileage/rentals/*` | mileage(중앙) | 없음 | 세션(일반) | `CITIZEN` | 없음 | [API-MIL-06](../mileage/Mileage_API명세서.md#api-mil-06), [API-MIL-08](../mileage/Mileage_API명세서.md#api-mil-08) |
| <a id="rt-gwy-29" name="rt-gwy-29"></a>RT-GWY-29 | POST `/mileage/station-target-queries` | mileage(중앙) | 없음 | 공개 | 없음 | 조회 전용 POST. IP 한도는 WAF(D-GWY-13). 대상 지자체는 본문의 `tenantId` | [API-MIL-07](../mileage/Mileage_API명세서.md#api-mil-07) |
| <a id="rt-gwy-30" name="rt-gwy-30"></a>RT-GWY-30 | GET `/admin/mileage/**` | mileage(중앙) | 없음 | 세션(일반) | `TENANT_MASTER`, `TENANT_GENERAL` | 없음 | [API-MIL-09](../mileage/Mileage_API명세서.md#api-mil-09) |
| <a id="rt-gwy-31" name="rt-gwy-31"></a>RT-GWY-31 | GET `/central/mileage/**` | mileage(중앙) | 없음 | 세션(일반) | `CENTRAL_MASTER`, `CENTRAL_GENERAL` | 없음 | [API-MIL-01](../mileage/Mileage_API명세서.md#api-mil-01), [API-MIL-03](../mileage/Mileage_API명세서.md#api-mil-03), [API-MIL-10](../mileage/Mileage_API명세서.md#api-mil-10) |
| <a id="rt-gwy-32" name="rt-gwy-32"></a>RT-GWY-32 | PUT `/central/mileage/**` | mileage(중앙) | 없음 | 세션(일반) | `CENTRAL_MASTER` | 기준·예산 변경은 MASTER만(Mileage R-MIL-01) | [API-MIL-02](../mileage/Mileage_API명세서.md#api-mil-02), [API-MIL-04](../mileage/Mileage_API명세서.md#api-mil-04)·[05](../mileage/Mileage_API명세서.md#api-mil-05) |
| <a id="rt-gwy-33" name="rt-gwy-33"></a>RT-GWY-33 | GET `/central/statistics/**` | statistics(중앙) | 없음 | 세션(일반) | `CENTRAL_MASTER`, `CENTRAL_GENERAL` | 없음 | [API-STT-01](../statistics/Statistics_API명세서.md#api-stt-01) |
| <a id="rt-gwy-34" name="rt-gwy-34"></a>RT-GWY-34 | POST `/me/report/reports` | report(지역) | 헤더 | 세션(일반, 탈퇴 처리 중) | `CITIZEN` | 검증한 세션 종류를 `X-Session-Type`으로 붙임. 신고 유형은 report가 가림(D-GWY-18, Report D-RPT-16) | [API-RPT-01](../report/Report_API명세서.md#api-rpt-01) |
| <a id="rt-gwy-35" name="rt-gwy-35"></a>RT-GWY-35 | GET `/me/report/reports`<br>GET `/me/report/reports/*` | report(지역) | 헤더 | 세션(일반) | `CITIZEN` | `X-Session-Type`을 붙임. 여러 지자체의 내역은 앱이 지자체마다 요청(Report D-RPT-14) | [API-RPT-02](../report/Report_API명세서.md#api-rpt-02)·[03](../report/Report_API명세서.md#api-rpt-03) |
| <a id="rt-gwy-36" name="rt-gwy-36"></a>RT-GWY-36 | GET·POST·PUT `/admin/report/**` | report(지역) | 헤더 = 소속 | 세션(일반) | `TENANT_MASTER`, `TENANT_GENERAL` | `X-Session-Type`을 붙임 | [API-RPT-04](../report/Report_API명세서.md#api-rpt-04)~[07](../report/Report_API명세서.md#api-rpt-07) |
| <a id="rt-gwy-37" name="rt-gwy-37"></a>RT-GWY-37 | GET·POST·PUT `/central/report/reports/**` | report(지역) | 헤더 | 세션(일반) | `CENTRAL_MASTER` | 운영 종료 뒤 정리 중인 지자체의 남은 신고 처리. 선택한 지자체와 확인한 계정·역할을 지역 report에 전달. 종료 확정 여부는 report가 확인(D-GWY-11). 조회는 신고 전체, 결정·답변은 미종결만. 종결 신고의 PUT reply는 report가 409 `RPT_REPLY_NOT_ALLOWED` | [API-RPT-08](../report/Report_API명세서.md#api-rpt-08)~[11](../report/Report_API명세서.md#api-rpt-11) |
| <a id="rt-gwy-38" name="rt-gwy-38"></a>RT-GWY-38 | GET `/central/report/unprocessed-summary` | report(지역) | 헤더 | 세션(일반) | `CENTRAL_MASTER`, `CENTRAL_GENERAL` | 한 번에 한 지자체의 건수만 답함. 화면이 지자체마다 요청(Report D-RPT-14) | [API-RPT-12](../report/Report_API명세서.md#api-rpt-12) |
| <a id="rt-gwy-39" name="rt-gwy-39"></a>RT-GWY-39 | POST `/prediction/saturation-queries` | prediction(지역) | 헤더 | 공개 | 없음 | 조회 전용 POST. IP 한도는 WAF(D-GWY-13) | [API-PRD-01](../prediction/Prediction_API명세서.md#api-prd-01) |
| <a id="rt-gwy-40" name="rt-gwy-40"></a>RT-GWY-40 | GET `/admin/prediction/**` | prediction(지역) | 헤더 = 소속 | 세션(일반) | `TENANT_MASTER`, `TENANT_GENERAL` | 없음 | [API-PRD-02](../prediction/Prediction_API명세서.md#api-prd-02) |
| <a id="rt-gwy-41" name="rt-gwy-41"></a>RT-GWY-41 | GET `/central/prediction/**` | prediction(지역) | 헤더 | 세션(일반) | `CENTRAL_MASTER`, `CENTRAL_GENERAL` | 화면에서 고른 한 지자체의 지역 prediction으로 보냄 | [API-PRD-03](../prediction/Prediction_API명세서.md#api-prd-03) |
| <a id="rt-gwy-42" name="rt-gwy-42"></a>RT-GWY-42 | GET `/ops/prediction/**` | prediction(지역) | 헤더 | 세션(일반) | `ROOT` | 선택한 지역의 예측 정보 조회 | [API-PRD-04](../prediction/Prediction_API명세서.md#api-prd-04)~[06](../prediction/Prediction_API명세서.md#api-prd-06) |
| <a id="rt-gwy-43" name="rt-gwy-43"></a>RT-GWY-43 | GET·POST·PUT·PATCH `/admin/field-ops/**` | field-ops(지역) | 헤더 = 소속 | 세션(일반) | `TENANT_MASTER`, `TENANT_GENERAL` | 없음 | [API-FOP-01](../field-ops/FieldOps_API명세서.md#api-fop-01)~[13](../field-ops/FieldOps_API명세서.md#api-fop-13), [API-FOP-17](../field-ops/FieldOps_API명세서.md#api-fop-17)·[18](../field-ops/FieldOps_API명세서.md#api-fop-18), [API-FOP-41](../field-ops/FieldOps_API명세서.md#api-fop-41)·[42](../field-ops/FieldOps_API명세서.md#api-fop-42) |
| <a id="rt-gwy-44" name="rt-gwy-44"></a>RT-GWY-44 | POST `/driver/field-ops/sessions/end`<br>GET `/driver/field-ops/route`<br>POST `/driver/field-ops/scans/dock`<br>POST `/driver/field-ops/visits/*/complete`<br>POST `/driver/field-ops/scans/center-intake` | field-ops(지역) | 헤더 = 소속 | 세션(일반, 중지 처리 중) | `DRIVER` | 맡은 작업을 마무리하는 요청이라 중지 처리 중에도 통과(D-GWY-10) | [API-FOP-21](../field-ops/FieldOps_API명세서.md#api-fop-21)·[22](../field-ops/FieldOps_API명세서.md#api-fop-22), [API-FOP-27](../field-ops/FieldOps_API명세서.md#api-fop-27), [API-FOP-29](../field-ops/FieldOps_API명세서.md#api-fop-29), [API-FOP-31](../field-ops/FieldOps_API명세서.md#api-fop-31) |
| <a id="rt-gwy-45" name="rt-gwy-45"></a>RT-GWY-45 | POST `/driver/field-ops/sessions/start`<br>POST `/driver/field-ops/visits/*/skip`<br>POST `/driver/field-ops/scans/pickup`<br>POST `/driver/field-ops/scans/recover` | field-ops(지역) | 헤더 = 소속 | 세션(일반) | `DRIVER` | 업무 시작, 건너뛰기, 새 자전거를 싣는 스캔은 중지 처리 중에 막음(D-GWY-10) | [API-FOP-20](../field-ops/FieldOps_API명세서.md#api-fop-20), [API-FOP-24](../field-ops/FieldOps_API명세서.md#api-fop-24), [API-FOP-26](../field-ops/FieldOps_API명세서.md#api-fop-26), [API-FOP-30](../field-ops/FieldOps_API명세서.md#api-fop-30) |
| <a id="rt-gwy-46" name="rt-gwy-46"></a>RT-GWY-46 | GET `/driver/field-ops/home`<br>PUT `/driver/field-ops/location`<br>GET `/driver/field-ops/history`<br>POST `/driver/field-ops/scans/fault-found`<br>POST `/driver/field-ops/visits/*/bikes/*/not-found` | field-ops(지역) | 헤더 = 소속 | 세션(일반, 중지 처리 중) | `DRIVER` | 조회와 맡은 작업의 마무리(작업 중 고장 발견, 미발견 보고)라 중지 처리 중에도 통과(D-GWY-10) | [API-FOP-19](../field-ops/FieldOps_API명세서.md#api-fop-19), [API-FOP-23](../field-ops/FieldOps_API명세서.md#api-fop-23), [API-FOP-25](../field-ops/FieldOps_API명세서.md#api-fop-25), [API-FOP-28](../field-ops/FieldOps_API명세서.md#api-fop-28), [API-FOP-32](../field-ops/FieldOps_API명세서.md#api-fop-32) |
| <a id="rt-gwy-47" name="rt-gwy-47"></a>RT-GWY-47 | GET·POST `/central/field-ops/handovers` | field-ops(지역) | 헤더 | 세션(일반) | `CENTRAL_MASTER` | 운영 종료가 확정된 지자체의 인계 확인. 종료 여부는 field-ops가 확인(FieldOps D-FOP-09) | [API-FOP-33](../field-ops/FieldOps_API명세서.md#api-fop-33)·[34](../field-ops/FieldOps_API명세서.md#api-fop-34) |
| <a id="rt-gwy-48" name="rt-gwy-48"></a>RT-GWY-48 | POST `/ops/simulator/device-keys` | simulator(중앙) | 없음 | 세션(일반) | `ROOT` | 본문 25MB(안), 응답 대기 60초(안)(0.5) | [API-SIM-01](../simulator/Simulator_API명세서.md#api-sim-01) |
| <a id="rt-gwy-49" name="rt-gwy-49"></a>RT-GWY-49 | PUT `/ops/simulator/server-keys`<br>POST `/ops/simulator/placements`<br>POST `/ops/simulator/bulk-placements`<br>POST `/ops/simulator/bikes/**`<br>POST `/ops/simulator/anomalies`<br>GET `/ops/simulator/devices`<br>GET `/ops/simulator/beacons`<br>GET `/ops/simulator/readiness`<br>GET `/ops/simulator/mock-transactions`<br>GET `/ops/simulator/console-actions` | simulator(중앙) | 없음 | 세션(일반) | `ROOT` | 없음 | [API-SIM-02](../simulator/Simulator_API명세서.md#api-sim-02)~[11](../simulator/Simulator_API명세서.md#api-sim-11) |
| <a id="rt-gwy-50" name="rt-gwy-50"></a>RT-GWY-50 | GET `/me/simulator/candidates`<br>POST `/me/simulator/candidates/*/permit-tokens` | simulator(중앙) | 없음 | 세션(일반, 탈퇴 처리 중, 중지 처리 중) | `CITIZEN`, `DRIVER` | 가상 단말로 반납·임시잠금 해제·거치를 하는 데 필요해 탈퇴·중지 처리 중 세션도 통과(R-GWY-03, D-GWY-10) | [API-SIM-12](../simulator/Simulator_API명세서.md#api-sim-12)·[13](../simulator/Simulator_API명세서.md#api-sim-13) |
| <a id="rt-gwy-51" name="rt-gwy-51"></a>RT-GWY-51 | POST `/me/simulator/candidates/*/permits`<br>POST `/me/simulator/candidates/*/session-requests` | simulator(중앙) | 없음 | 세션(일반, 탈퇴 처리 중) | `CITIZEN` | 가상 단말로 반납·임시잠금 해제를 하는 데 필요해 탈퇴 처리 중 세션도 통과(R-GWY-03) | [API-SIM-14](../simulator/Simulator_API명세서.md#api-sim-14)·[15](../simulator/Simulator_API명세서.md#api-sim-15) |
| <a id="rt-gwy-52" name="rt-gwy-52"></a>RT-GWY-52 | GET·POST·PATCH `/admin/bike/**` | bike(지역) | 헤더 = 소속 | 세션(일반) | `TENANT_MASTER`, `TENANT_GENERAL` | 없음 | [API-BIK-01](../bike/Bike_API명세서.md#api-bik-01)~[04](../bike/Bike_API명세서.md#api-bik-04), [API-BIK-07](../bike/Bike_API명세서.md#api-bik-07)~[12](../bike/Bike_API명세서.md#api-bik-12), [API-BIK-20](../bike/Bike_API명세서.md#api-bik-20)·[21](../bike/Bike_API명세서.md#api-bik-21) |
| <a id="rt-gwy-53" name="rt-gwy-53"></a>RT-GWY-53 | GET `/central/bike/bikes/**` | bike(지역) | 헤더 | 세션(일반) | `CENTRAL_MASTER`, `CENTRAL_GENERAL` | 지자체를 지정한 읽기 전용 조회만. 운영 상태·사유만 답함(D-GWY-18, Bike D-BIK-32) | [API-BIK-05](../bike/Bike_API명세서.md#api-bik-05)·[06](../bike/Bike_API명세서.md#api-bik-06) |
| <a id="rt-gwy-54" name="rt-gwy-54"></a>RT-GWY-54 | GET `/station/**` | station(지역) | 헤더 | 공개 | 없음 | 지도 조회와 이름 검색은 고른 한 지역에만 보냄. 결과를 합치지 않음. IP 한도는 WAF(D-GWY-11·13) | [API-STN-01](../station/Station_API명세서.md#api-stn-01)~[03](../station/Station_API명세서.md#api-stn-03) |
| <a id="rt-gwy-55" name="rt-gwy-55"></a>RT-GWY-55 | GET·POST·PATCH `/admin/station/**` | station(지역) | 헤더 = 소속 | 세션(일반) | `TENANT_MASTER`, `TENANT_GENERAL` | 긴급 중지가 MASTER만인 것은 본문으로 갈려 station이 확인 | [API-STN-04](../station/Station_API명세서.md#api-stn-04)~[10](../station/Station_API명세서.md#api-stn-10) |
| <a id="rt-gwy-56" name="rt-gwy-56"></a>RT-GWY-56 | GET·POST `/admin/integration/**` | integration(지역) | 헤더 = 소속 | 세션(일반) | `TENANT_MASTER` | 없음 | [API-ITG-01](../integration/Integration_API명세서.md#api-itg-01)~[06](../integration/Integration_API명세서.md#api-itg-06), [API-ITG-09](../integration/Integration_API명세서.md#api-itg-09) |
| <a id="rt-gwy-57" name="rt-gwy-57"></a>RT-GWY-57 | GET `/me/integration/migrations` | integration(지역) | 헤더 | 세션(일반) | `CITIZEN` | 앱이 연결 지역을 하나 골라 요청 | [API-ITG-07](../integration/Integration_API명세서.md#api-itg-07) |
| <a id="rt-gwy-58" name="rt-gwy-58"></a>RT-GWY-58 | GET `/tenant/tenants` | tenant(중앙) | 없음 | 공개 | 없음 | 선택용·지도용 지자체 목록. 반납 전용 지역도 포함(D-GWY-11). policy용 활성 전체 조회는 내부 API라 열지 않음 | [API-TNT-01](../tenant/Tenant_API명세서.md#api-tnt-01) |
| <a id="rt-gwy-59" name="rt-gwy-59"></a>RT-GWY-59 | GET `/admin/tenant/**` | tenant(중앙) | 없음 | 세션(일반) | `TENANT_MASTER`, `TENANT_GENERAL` | 대상 지자체는 경로의 `{tenantId}`. 소속과 다르면 tenant가 거절 | [API-TNT-02](../tenant/Tenant_API명세서.md#api-tnt-02)·[03](../tenant/Tenant_API명세서.md#api-tnt-03), [API-TNT-07](../tenant/Tenant_API명세서.md#api-tnt-07)·[08](../tenant/Tenant_API명세서.md#api-tnt-08) |
| <a id="rt-gwy-60" name="rt-gwy-60"></a>RT-GWY-60 | POST `/admin/tenant/**` | tenant(중앙) | 없음 | 세션(일반) | `TENANT_MASTER` | 점검·활성화 요청과 운영 중지 예정 관리는 MASTER만(Tenant R-TNT-03). 준비 확인 대기 세션은 통과하지 못함(R-GWY-03) | [API-TNT-04](../tenant/Tenant_API명세서.md#api-tnt-04)~[06](../tenant/Tenant_API명세서.md#api-tnt-06), [API-TNT-09](../tenant/Tenant_API명세서.md#api-tnt-09)~[11](../tenant/Tenant_API명세서.md#api-tnt-11) |
| <a id="rt-gwy-61" name="rt-gwy-61"></a>RT-GWY-61 | GET `/central/tenant/**` | tenant(중앙) | 없음 | 세션(일반) | `CENTRAL_MASTER`, `CENTRAL_GENERAL` | 없음 | [API-TNT-14](../tenant/Tenant_API명세서.md#api-tnt-14)~[16](../tenant/Tenant_API명세서.md#api-tnt-16), [API-TNT-19](../tenant/Tenant_API명세서.md#api-tnt-19)·[20](../tenant/Tenant_API명세서.md#api-tnt-20) |
| <a id="rt-gwy-62" name="rt-gwy-62"></a>RT-GWY-62 | POST·PATCH `/central/tenant/**` | tenant(중앙) | 없음 | 세션(일반) | `CENTRAL_MASTER` | 등록·수정·요청 처리·예정 관리·MASTER 발급은 MASTER만(Tenant R-TNT-03) | [API-TNT-12](../tenant/Tenant_API명세서.md#api-tnt-12)·[13](../tenant/Tenant_API명세서.md#api-tnt-13), [API-TNT-17](../tenant/Tenant_API명세서.md#api-tnt-17)·[18](../tenant/Tenant_API명세서.md#api-tnt-18), [API-TNT-21](../tenant/Tenant_API명세서.md#api-tnt-21)~[28](../tenant/Tenant_API명세서.md#api-tnt-28) |
| <a id="rt-gwy-63" name="rt-gwy-63"></a>RT-GWY-63 | POST `/account/logins/citizen`<br>POST `/account/logins/admin`<br>POST `/account/logins/driver` | account(중앙) | 없음 | 공개 | 없음 | 시민은 아이디, 관리자·기사는 고정 로그인 ID(모두 본문의 `loginId`)를 기준으로 로그인 한도 적용(1.4, D-GWY-27) | [API-ACC-08](../account/Account_API명세서.md#api-acc-08), [API-ACC-09](../account/Account_API명세서.md#api-acc-09), [API-ACC-10](../account/Account_API명세서.md#api-acc-10) |
| <a id="rt-gwy-64" name="rt-gwy-64"></a>RT-GWY-64 | POST `/account/social/login-authorizations`<br>POST `/account/social/login-callbacks`<br>POST `/account/security-social-authorizations`<br>POST `/account/security-social-callbacks` | account(중앙) | 없음 | 공개 | 없음 | 로그인과 보안 재인증은 목적별로 분리. IP 한도만 적용하며 보안 재인증은 로그인 세션을 만들지 않음 | [API-ACC-05](../account/Account_API명세서.md#api-acc-05), [API-ACC-06](../account/Account_API명세서.md#api-acc-06), [API-ACC-87](../account/Account_API명세서.md#api-acc-87), [API-ACC-88](../account/Account_API명세서.md#api-acc-88) |
| <a id="rt-gwy-65" name="rt-gwy-65"></a>RT-GWY-65 | POST `/account/signups/phone-challenges`<br>POST `/account/password-resets/challenges`<br>POST `/account/first-logins/challenges`<br>POST `/account/phone-verifications`<br>POST `/account/login-id-lookups/challenges` | account(중앙) | 없음 | 공개 | 없음 | 가입·재설정·이관 첫 로그인·목적별·아이디 찾기 문자 확인 시작. 번호와 IP 한도 적용(1.4) | [API-ACC-02](../account/Account_API명세서.md#api-acc-02), [API-ACC-13](../account/Account_API명세서.md#api-acc-13), [API-ACC-16](../account/Account_API명세서.md#api-acc-16), [API-ACC-80](../account/Account_API명세서.md#api-acc-80), [API-ACC-89](../account/Account_API명세서.md#api-acc-89) |
| <a id="rt-gwy-66" name="rt-gwy-66"></a>RT-GWY-66 | POST `/account/signups/phone`<br>POST `/account/token-refreshes`<br>POST `/account/logouts`<br>POST `/account/withdrawal-results`<br>POST `/account/first-logins/consents`<br>POST `/account/first-logins/completions` | account(중앙) | 없음 | 공개 | 없음 | 별도 Gateway 한도 없음. 가입·동의·첫 로그인 증표와 본문의 재발급·로그아웃 토큰, 탈퇴 결과 조회 증표는 account에서 확인 | [API-ACC-04](../account/Account_API명세서.md#api-acc-04), [API-ACC-11](../account/Account_API명세서.md#api-acc-11), [API-ACC-12](../account/Account_API명세서.md#api-acc-12), [API-ACC-15](../account/Account_API명세서.md#api-acc-15), [API-ACC-18](../account/Account_API명세서.md#api-acc-18), [API-ACC-19](../account/Account_API명세서.md#api-acc-19) |
| <a id="rt-gwy-67" name="rt-gwy-67"></a>RT-GWY-67 | PUT `/me/account/password` | account(중앙) | 없음 | 세션(일반, 최초 변경 제한) | 모든 역할 | 최초 변경 제한 세션이 통과하는 유일한 규칙(R-GWY-03). 최초 변경과 일반 변경 모두 회원별 합산 한도 적용(1.4) | [API-ACC-20](../account/Account_API명세서.md#api-acc-20) |
| <a id="rt-gwy-68" name="rt-gwy-68"></a>RT-GWY-68 | GET `/me/account`<br>POST `/me/account/social-links/authorizations`<br>POST `/me/account/social-links/callbacks`<br>POST `/me/account/social-links/unlinks`<br>POST `/me/account/withdrawal-reauths/authorizations`<br>POST `/me/account/withdrawal-reauths/callbacks`<br>POST `/me/account/withdrawals`<br>POST `/me/account/withdrawal-receipts`<br>POST `/me/account/phone-changes`<br>POST `/me/account/recovery-codes`<br>POST `/me/account/security-reauths` | account(중앙) | 없음 | 세션(일반) | `CITIZEN` | 내 정보·소셜 연결·해제·탈퇴 재인증·신청·결과 증표 사전 발급과 번호 변경·복구 코드 교체·보안 재인증. 처리 중 제한 세션은 차단. 최근 로그인 10분은 account가 확인. 탈퇴 신청·기존 수단 재인증·소셜 계정 연결 해제는 회원별 합산 한도 적용(1.4) | [API-ACC-21](../account/Account_API명세서.md#api-acc-21), [API-ACC-22](../account/Account_API명세서.md#api-acc-22), [API-ACC-23](../account/Account_API명세서.md#api-acc-23), [API-ACC-24](../account/Account_API명세서.md#api-acc-24), [API-ACC-25](../account/Account_API명세서.md#api-acc-25), [API-ACC-26](../account/Account_API명세서.md#api-acc-26), [API-ACC-76](../account/Account_API명세서.md#api-acc-76), [API-ACC-82](../account/Account_API명세서.md#api-acc-82), [API-ACC-84](../account/Account_API명세서.md#api-acc-84), [API-ACC-86](../account/Account_API명세서.md#api-acc-86), [API-ACC-95](../account/Account_API명세서.md#api-acc-95) |
| <a id="rt-gwy-69" name="rt-gwy-69"></a>RT-GWY-69 | GET `/admin/account/admins/**`<br>POST `/admin/account/user-lookups` | account(중앙) | 없음 | 세션(일반) | `TENANT_MASTER`, `TENANT_GENERAL` | 이용자 최소 정보 조회(Account F-ACC-21)는 관리자 화면의 요청을 전달하는 것이고 Gateway가 따로 부르지 않음 | [API-ACC-28](../account/Account_API명세서.md#api-acc-28)·[29](../account/Account_API명세서.md#api-acc-29), [API-ACC-42](../account/Account_API명세서.md#api-acc-42) |
| <a id="rt-gwy-70" name="rt-gwy-70"></a>RT-GWY-70 | POST `/admin/account/admins/**`<br>GET·POST·PATCH `/admin/account/drivers/**`<br>GET `/admin/account/staff-requests/*` | account(중앙) | 없음 | 세션(일반) | `TENANT_MASTER` | 관리자 발급·변경과 배송기사 계정은 MASTER만 | [API-ACC-27](../account/Account_API명세서.md#api-acc-27), [API-ACC-30](../account/Account_API명세서.md#api-acc-30)~[41](../account/Account_API명세서.md#api-acc-41) |
| <a id="rt-gwy-71" name="rt-gwy-71"></a>RT-GWY-71 | GET `/central/account/admins/**`<br>GET `/central/account/tenant-masters/*` | account(중앙) | 없음 | 세션(일반) | `CENTRAL_MASTER`, `CENTRAL_GENERAL` | 없음 | [API-ACC-44](../account/Account_API명세서.md#api-acc-44)~[46](../account/Account_API명세서.md#api-acc-46) |
| <a id="rt-gwy-72" name="rt-gwy-72"></a>RT-GWY-72 | POST `/central/account/admins/**`<br>GET `/central/account/staff-requests/*` | account(중앙) | 없음 | 세션(일반) | `CENTRAL_MASTER` | 발급·변경은 MASTER만 | [API-ACC-43](../account/Account_API명세서.md#api-acc-43), [API-ACC-47](../account/Account_API명세서.md#api-acc-47)~[50](../account/Account_API명세서.md#api-acc-50) |
| <a id="rt-gwy-73" name="rt-gwy-73"></a>RT-GWY-73 | POST `/ops/account/central-masters/**`<br>POST `/ops/account/operators`<br>GET `/ops/account/operators`<br>GET `/ops/account/operators/*`<br>POST `/ops/account/operators/*/stops`<br>POST `/ops/account/operators/*/resumes`<br>POST `/ops/account/operators/*/reissues`<br>POST `/ops/account/manual-checks`<br>PUT `/ops/account/manual-checks/*/assignment`<br>GET `/ops/account/staff-requests/*` | account(중앙) | 없음 | 세션(일반) | `ROOT` | 청구 권한과 분리(D-GWY-07) | [API-ACC-51](../account/Account_API명세서.md#api-acc-51)~[53](../account/Account_API명세서.md#api-acc-53), [API-ACC-65](../account/Account_API명세서.md#api-acc-65)~[70](../account/Account_API명세서.md#api-acc-70), [API-ACC-73](../account/Account_API명세서.md#api-acc-73)·[74](../account/Account_API명세서.md#api-acc-74) |
| <a id="rt-gwy-74" name="rt-gwy-74"></a>RT-GWY-74 | POST `/ops/account/withdrawals/*/confirm-replays`<br>POST `/ops/account/manual-checks/*/rechecks` | account(중앙) | 없음 | 세션(일반) | `ACCOUNT_OPERATOR` | 배정받은 건인지는 account가 확인 | [API-ACC-54](../account/Account_API명세서.md#api-acc-54), [API-ACC-75](../account/Account_API명세서.md#api-acc-75) |
| <a id="rt-gwy-75" name="rt-gwy-75"></a>RT-GWY-75 | GET `/policy/documents/**`<br>GET `/policy/pass-products`<br>POST `/policy/signup-presentations` | policy(중앙) | 없음 | 공개 | 없음 | 가입·이관 절차 유형과 식별값은 policy가 확인(D-GWY-20). 가입 제시 목록 POST는 IP마다 10분 30회를 넘으면 429(D-GWY-02) | [API-POL-01](../policy/Policy_API명세서.md#api-pol-01)~[04](../policy/Policy_API명세서.md#api-pol-04) |
| <a id="rt-gwy-76" name="rt-gwy-76"></a>RT-GWY-76 | GET `/me/policy/**` | policy(중앙) | 없음 | 세션(일반) | `CITIZEN` | 없음 | [API-POL-05](../policy/Policy_API명세서.md#api-pol-05) |
| <a id="rt-gwy-77" name="rt-gwy-77"></a>RT-GWY-77 | GET·POST `/admin/policy/**` | policy(중앙) | 없음 | 세션(일반) | `TENANT_MASTER`, `TENANT_GENERAL` | 대상 지자체는 소속(`X-User-Tenant-ID`)뿐 | [API-POL-10](../policy/Policy_API명세서.md#api-pol-10)~[15](../policy/Policy_API명세서.md#api-pol-15), [API-POL-21](../policy/Policy_API명세서.md#api-pol-21)·[API-POL-22](../policy/Policy_API명세서.md#api-pol-22) |
| <a id="rt-gwy-78" name="rt-gwy-78"></a>RT-GWY-78 | GET `/central/policy/terms-versions/**` | policy(중앙) | 없음 | 세션(일반) | `CENTRAL_MASTER`, `CENTRAL_GENERAL` | 없음 | [API-POL-06](../policy/Policy_API명세서.md#api-pol-06)·[07](../policy/Policy_API명세서.md#api-pol-07) |
| <a id="rt-gwy-79" name="rt-gwy-79"></a>RT-GWY-79 | POST `/central/policy/terms-change-reviews`<br>POST `/central/policy/terms-changes` | policy(중앙) | 없음 | 세션(일반) | `CENTRAL_MASTER` | 플랫폼 약관 검토·저장은 MASTER만 | [API-POL-08](../policy/Policy_API명세서.md#api-pol-08)·[09](../policy/Policy_API명세서.md#api-pol-09) |
| <a id="rt-gwy-80" name="rt-gwy-80"></a>RT-GWY-80 | GET·PUT `/me/notification/app-preference`<br>PUT `/me/notification/push-registration` | notification(중앙) | 없음 | 세션(일반) | `CITIZEN`, `DRIVER` | 앱 알림 설정과 푸시 기기 등록. 푸시 기기 등록에 `X-Session-ID`와 `X-Session-Absolute-Expires-At`가 필수(D-GWY-12). 발송 전 세션 조회는 두지 않음(D-GWY-17). 12/21 앱·웹·알림함·공지 네 규칙으로 나눔(역할을 Gateway가 확인, D-GWY-26) | [API-NTF-01](../notification/Notification_API명세서.md#api-ntf-01)~[03](../notification/Notification_API명세서.md#api-ntf-03) |
| <a id="rt-gwy-86" name="rt-gwy-86"></a>RT-GWY-86 | GET·PUT `/me/notification/web-preference`<br>POST `/me/notification/web-connections`<br>GET `/me/notification/web-connections/*/popups` | notification(중앙) | 없음 | 세션(일반) | `TENANT_MASTER`, `TENANT_GENERAL`, `CENTRAL_MASTER`, `CENTRAL_GENERAL`, `BILLING_OPERATOR` | 관리자 웹의 팝업 설정, 웹 접속 등록, 팝업 조회. `BILLING_OPERATOR`의 요청에는 `X-Account-Status-Version`을 붙이고 값이 없으면 거절 | [API-NTF-04](../notification/Notification_API명세서.md#api-ntf-04)·[05](../notification/Notification_API명세서.md#api-ntf-05), [API-NTF-09](../notification/Notification_API명세서.md#api-ntf-09)·[10](../notification/Notification_API명세서.md#api-ntf-10) |
| <a id="rt-gwy-87" name="rt-gwy-87"></a>RT-GWY-87 | GET `/me/notification/notifications`<br>GET `/me/notification/notifications/unread-count`<br>POST `/me/notification/notifications/*/reads` | notification(중앙) | 없음 | 세션(일반) | `CITIZEN`, `DRIVER`, `TENANT_MASTER`, `TENANT_GENERAL`, `CENTRAL_MASTER`, `CENTRAL_GENERAL`, `BILLING_OPERATOR` | 개인 알림함. ROOT는 알림함이 없어 막음(Notification API 명세서 1장). `BILLING_OPERATOR`의 요청에는 `X-Account-Status-Version`을 붙이고 값이 없으면 거절 | [API-NTF-06](../notification/Notification_API명세서.md#api-ntf-06)~[08](../notification/Notification_API명세서.md#api-ntf-08) |
| <a id="rt-gwy-88" name="rt-gwy-88"></a>RT-GWY-88 | GET `/me/notification/notices`<br>GET `/me/notification/notices/*` | notification(중앙) | 없음 | 세션(일반) | 모든 역할 | 공지 열람 | [API-NTF-11](../notification/Notification_API명세서.md#api-ntf-11)·[12](../notification/Notification_API명세서.md#api-ntf-12) |
| <a id="rt-gwy-81" name="rt-gwy-81"></a>RT-GWY-81 | POST·DELETE `/central/notification/notices/**` | notification(중앙) | 없음 | 세션(일반) | `CENTRAL_MASTER` | 일반·중요 운영 공지 게시·삭제만 허용. 약관·정책 공지는 내부 이벤트로 처리 | [API-NTF-13](../notification/Notification_API명세서.md#api-ntf-13)·[14](../notification/Notification_API명세서.md#api-ntf-14) |
| <a id="rt-gwy-83" name="rt-gwy-83"></a>RT-GWY-83 | GET `/ops/settlement/**` | settlement(중앙) | 없음 | 세션(일반) | `ROOT` | 정산 이상 건 조회. 읽기 전용(Settlement D-SET-17) | [API-SET-04](../settlement/Settlement_API명세서.md#api-set-04) |
| <a id="rt-gwy-82" name="rt-gwy-82"></a>RT-GWY-82 | GET `/ops/account/manual-checks`<br>GET `/ops/account/manual-checks/*` | account(중앙) | 없음 | 세션(일반) | `ROOT`, `ACCOUNT_OPERATOR` | 수동 확인 건 목록·상세. 담당자에게는 account가 본인 배정 건만 답함 | [API-ACC-71](../account/Account_API명세서.md#api-acc-71)·[72](../account/Account_API명세서.md#api-acc-72) |
| <a id="rt-gwy-84" name="rt-gwy-84"></a>RT-GWY-84 | POST `/account/signups/phone-verifications`<br>POST `/account/first-logins/verifications`<br>POST `/account/phone-verifications/checks` | account(중앙) | 없음 | 공개 | 없음 | 문자 확인·가입 증표·첫 로그인 확인값 발급. 결과 확인 한도만 적용(1.4) | [API-ACC-03](../account/Account_API명세서.md#api-acc-03), [API-ACC-17](../account/Account_API명세서.md#api-acc-17), [API-ACC-81](../account/Account_API명세서.md#api-acc-81) |
| <a id="rt-gwy-85" name="rt-gwy-85"></a>RT-GWY-85 | POST `/account/signups/phone-checks`<br>POST `/account/password-resets`<br>POST `/account/recoveries`<br>POST `/account/login-id-lookups`<br>POST `/account/phone-registrations` | account(중앙) | 없음 | 공개 | 없음 | 가입 가능 확인·재설정 완료·계정 복구·아이디 찾기·번호가 떼인 계정의 새 번호 등록. 업무별 한도 적용(1.4). 새 번호 등록은 세션이 없는 계정의 요청이라 공개로 두고 번호 재인증 확인값은 account가 확인(D-GWY-27) | [API-ACC-01](../account/Account_API명세서.md#api-acc-01), [API-ACC-14](../account/Account_API명세서.md#api-acc-14), [API-ACC-83](../account/Account_API명세서.md#api-acc-83), [API-ACC-90](../account/Account_API명세서.md#api-acc-90), [API-ACC-91](../account/Account_API명세서.md#api-acc-91) |
| <a id="rt-gwy-89" name="rt-gwy-89"></a>RT-GWY-89 | GET `/me/gateway/sessions/current` | gateway(중앙) | 없음 | 세션(일반) | `ROOT`, `ACCOUNT_OPERATOR`, `BILLING_OPERATOR`, `CENTRAL_MASTER`, `CENTRAL_GENERAL`, `TENANT_MASTER`, `TENANT_GENERAL` | 관리자 웹 본인 세션 확인. 서비스 전달 없이 직접 응답(D-GWY-29) | [API-GWY-01](#api-gwy-01) |
| <a id="rt-gwy-90" name="rt-gwy-90"></a>RT-GWY-90 | GET `/ops/integration/ended/asset-conflicts`<br>POST `/ops/integration/ended/asset-conflicts/*/resolution` | integration(지역) | 헤더 | 세션(일반) | `ROOT` | 조회 시 `size`와 `cursor`를 원문 그대로 전달. 운영 종료 여부와 해당 예외의 해결 가능 여부는 integration이 확인 | [API-ITG-13](../integration/Integration_API명세서.md#api-itg-13)·[14](../integration/Integration_API명세서.md#api-itg-14) |

### 1.6 제한된 세션이 통과하는 규칙

R-GWY-03의 표를 규칙 번호로 옮긴 것입니다(D-GWY-05·10).

| 세션 종류 | 통과하는 규칙 | 기능명세서의 업무 | 막힐 때의 응답 |
|---|---|---|---|
| 일반 | 역할에 허용된 모든 규칙 | 역할에 허용된 모든 업무 | — |
| 최초 변경 제한 | [RT-GWY-67](#rt-gwy-67) | 본인 비밀번호 변경(Account F-ACC-07 비밀번호 변경) | 403 `GWY_PASSWORD_CHANGE_REQUIRED` |
| 준비 확인 대기(지자체 MASTER) | 없음 | 없음 | 403 `GWY_READY_CHECK_PENDING` |
| 처리 중 제한(시민 탈퇴 처리 중) | [RT-GWY-03](#rt-gwy-03), [05](#rt-gwy-05), [12](#rt-gwy-12), [18](#rt-gwy-18), [22](#rt-gwy-22), [23](#rt-gwy-23), [34](#rt-gwy-34), [50](#rt-gwy-50), [51](#rt-gwy-51) | 진행 중 대여 조회, 반납, 반납에 필요한 임시잠금 해제(Rent F-RNT-10·03·04)와 그때 쓰는 가상 단말 호출(Simulator API 명세서의 앱 대체 API), 신고 접수(Report F-RPT-01), 내 미납 조회와 납부(Billing F-BIL-05·06), 그 결제의 승인·취소·결과 조회(Payment F-PAY-01·02·08, Billing F-BIL-08) | 403 `GWY_WITHDRAWAL_IN_PROGRESS` |
| 처리 중 제한(배송기사 중지 처리 중) | [RT-GWY-03](#rt-gwy-03), [44](#rt-gwy-44), [46](#rt-gwy-46), [50](#rt-gwy-50) | 업무 종료(FieldOps F-FOP-05), 홈·동선·방문지·이력 조회와 위치 전송(F-FOP-06), 방문 마무리와 거치·센터 하차 스캔·작업 중 고장 발견(F-FOP-07), 정비센터 입고 스캔·미발견 보고(F-FOP-08), 거치에 필요한 단말 증거 전달과 가상 단말 호출 | 403 `GWY_DRIVER_STOP_IN_PROGRESS` |
| 최초 변경 제한이면서 중지 처리 중(배송기사) | 없음 | 없음 | 403 `GWY_PASSWORD_CHANGE_REQUIRED` |

- RT-GWY-12(진행 중 대여의 지자체와 번호)와 RT-GWY-03(단말 증거 전달)은 R-GWY-03에 이름이 없습니다. 진행 중 대여 조회와 반납이 이 두 경로 없이는 되지 않아 같은 업무로 보고 통과에 넣었습니다(Rent API-RNT-04·23도 그렇게 적음).
- 시민 본인의 계정 업무(RT-GWY-68)는 일반 세션만 통과합니다. 소셜 연결·해제는 로그인한 본인만 요청하며 미연결 상태에서 공개 콜백을 호출해도 가입·연결되지 않습니다. 번호가 떼인 계정은 로그인해도 세션을 받지 못하므로(`PHONE_REQUIRED`) 세션 종류를 새로 두지 않고, 새 번호 등록([API-ACC-91](../account/Account_API명세서.md#api-acc-91))을 공개 규칙 RT-GWY-85로 받습니다(D-GWY-24·27, Account D-ACC-63).
- RT-GWY-34는 경로만 보고 통과시킵니다. 탈퇴 처리 중에 받는 신고 유형은 report가 `X-Session-Type`으로 가립니다(Report D-RPT-16).

### 1.7 HTTP 요청이 없는 기능

| 기능 | 시작 계기 | pod 2개에서의 처리 | 예외 흐름 |
|---|---|---|---|
| F-GWY-04 서명 공개키 갱신 | Gateway 시작, 5분마다, 모르는 키 번호의 토큰을 받았을 때 | Gateway마다 자기 메모리의 키 목록을 따로 갱신함. 받은 목록으로 통째로 바꾸므로 두 번 받아도 결과가 같음. 실행 잠금 없음 | E1 account 무응답이면 마지막 정상 갱신 후 24시간 미만에만 기존 키를 쓰고, 쓸 키가 없으면 로그인이 필요한 요청을 503 `GWY_SESSION_CHECK_UNAVAILABLE`로 막음. E2 다시 받아도 모르는 키 번호면 401 `GWY_AUTH_REQUIRED`이고 같은 키 번호로는 1분(안) 동안 다시 묻지 않음 |

## 2. 외부 API

<a id="api-gwy-01" name="api-gwy-01"></a>
### 2.1 API-GWY-01 관리자 웹 본인 세션 확인

- GET `/api/me/gateway/sessions/current` · F-GWY-01 로그인이 필요한 요청 처리 A2 · [RT-GWY-89](#rt-gwy-89) · D-GWY-29
- 요청은 `Authorization: Bearer <access-token>` 헤더가 필수입니다. 본문과 지자체 번호는 필요하지 않습니다.
- 1장의 관리자 7개 역할이 일반 세션으로 요청하면 200 OK `{"data":{"isValid":true}}`로 답합니다. `data.isValid`는 필수 boolean입니다. 토큰·계정 번호·세션 번호는 돌려주지 않습니다. 성공·오류 응답 모두 `Cache-Control: no-store`를 보냅니다.
- 요청마다 세션 사본을 확인합니다. 판정할 수 없을 때만 3장의 API-ACC-57 세션·계정 상태 확인을 한 번 호출합니다. 업무 서비스로 전달하지 않고 토큰을 재발급하거나 세션 절대 만료 시각을 연장하지 않습니다.

| HTTP | 코드 | 관리자 웹 처리 |
|---|---|---|
| 401 | `GWY_TOKEN_EXPIRED` | 이 경우에만 토큰을 한 번 갱신한 뒤 다시 확인 |
| 401 | `GWY_AUTH_REQUIRED`, `GWY_SESSION_ENDED` | 각각 인증 필요, 세션 종료로 처리 |
| 403 | `GWY_FORBIDDEN` | 일반 세션의 시민·배송기사는 접근 차단 |
| 403 | `GWY_WITHDRAWAL_IN_PROGRESS`, `GWY_DRIVER_STOP_IN_PROGRESS` | 탈퇴·중지 처리 중에는 1.6의 제한 사유가 역할 거절보다 우선 |
| 403 | `GWY_PASSWORD_CHANGE_REQUIRED` | 최초 변경 제한 유지 |
| 403 | `GWY_READY_CHECK_PENDING` | 지자체 MASTER 준비 대기 화면 유지 |
| 503 | `GWY_SESSION_CHECK_UNAVAILABLE` | 원본에서 1초 안에 판정할 수 없는 경우 등을 포함. 웹 세션을 유지하고 화면 접근을 차단한 뒤 재시도 안내 |

관리자 웹은 첫 진입·새로고침·탭 복귀 때와 활성 탭에서 60초마다 확인하고 인증이 필요한 업무 요청과 중복을 줄입니다. 준비 대기 중에는 이 확인을 멈추고 같은 세션으로 [API-TNT-02 소속 지자체 상세](../tenant/Tenant_API명세서.md#api-tnt-02)만 약 10초마다 조회합니다. 403 `GWY_READY_CHECK_PENDING`이면 계속 기다리고 200이면 진입합니다. 401 `GWY_SESSION_ENDED`이면 조회를 멈추고 세션 종료로 처리합니다.

### 2.2 Gateway가 직접 답하는 오류 응답

- 형식은 공통 규격 6장의 실패 응답(`code`, `message`, `requestId`)입니다. 다른 항목을 더하지 않습니다.
- `message`는 화면에 보여 줄 안내이고, 앱은 `code`로 분기합니다. 서비스 안쪽의 내용(어느 서비스가 응답하지 않았는지, 세션이 왜 끝났는지)은 넣지 않습니다.
- Gateway의 오류 응답과 로그에는 전화번호·이름·아이디·문자 본문·증표·번호 재인증 확인값·복구 코드·토큰·비밀번호·내부 토큰·요청 및 응답 본문을 복사하지 않습니다. account가 최초 한 번 돌려주는 복구 코드와 아이디 찾기가 돌려주는 아이디는 원 요청자에게만 전달하며 캐시하지 않습니다(NF-GWY-04).

| HTTP | 오류 코드 | 발생 조건 | 예외 흐름 |
|---|---|---|---|
| 400 | GWY_TENANT_ID_INVALID | 지역 경로인데 `X-Tenant-ID`가 없거나 세 자리 번호(001~999)가 아님 | F-GWY-01 E8, F-GWY-02 E5 |
| 401 | GWY_AUTH_REQUIRED | 토큰이 없음, 서명이 맞지 않음, 다시 받아도 모르는 키 번호 | F-GWY-01 E2, F-GWY-04 E2 |
| 401 | GWY_TOKEN_EXPIRED | Access 토큰이 만료됨. 앱이 재발급받고 다시 보냄(Account F-ACC-04 토큰 재발급) | F-GWY-01 E2 |
| 401 | GWY_SESSION_ENDED | 현재 세션이 아님(다른 기기 로그인, 로그아웃, 계정 중지). 다시 로그인 | F-GWY-01 E3 |
| 403 | GWY_FORBIDDEN | 규칙이 허용하지 않은 역할 | F-GWY-01 E5 |
| 403 | GWY_PASSWORD_CHANGE_REQUIRED | 최초 변경 제한 세션이 비밀번호 변경이 아닌 업무를 요청 | F-GWY-01 E5 |
| 403 | GWY_READY_CHECK_PENDING | 준비 확인 대기 세션(지자체 MASTER) | F-GWY-01 E5 |
| 403 | GWY_WITHDRAWAL_IN_PROGRESS | 탈퇴 처리 중인 시민이 1.6에 없는 규칙을 요청 | F-GWY-01 E5 |
| 403 | GWY_DRIVER_STOP_IN_PROGRESS | 중지 처리 중인 배송기사가 1.6에 없는 규칙을 요청 | F-GWY-01 E5 |
| 403 | GWY_ACCOUNT_STATUS_VERSION_MISSING | 청구 운영 담당자의 세션에 계정 상태 버전이 없음 | F-GWY-01 7단계 |
| 403 | GWY_TENANT_MISMATCH | 대상 지자체가 소속이나 경로의 번호 앞 3자리와 다름 | F-GWY-01 E8 |
| 404 | GWY_ROUTE_NOT_FOUND | 경로 목록에 없는 경로·메서드, 바깥에서 온 `/internal` 경로 | F-GWY-01 E1, F-GWY-02 E1 |
| 404 | GWY_TENANT_NOT_FOUND | 지역 경로 설정에 없는 지자체 번호 | F-GWY-01 E8, F-GWY-02 E5 |
| 410 | GWY_TENANT_REMOVED | 철거했거나 지역 차단을 배포한 지자체. 앱은 다시 시도하지 않고 이용 내역은 중앙 경로로 봄 | F-GWY-01 E8, F-GWY-02 E5 |
| 413 | GWY_BODY_TOO_LARGE | 본문이 규칙의 크기(기본 1MB, RT-GWY-48은 25MB(안))를 넘음 | F-GWY-01 E9 |
| 429 | GWY_RATE_LIMITED | 요청 한도를 넘음. `Retry-After`에 남은 초 | F-GWY-01 E6, F-GWY-02 E2 |
| 503 | GWY_SESSION_CHECK_UNAVAILABLE | Redis로 확인하지 못했고 account에서도 1초 안에 판정할 수 없음. 쓸 공개키가 없음 | F-GWY-01 E4, F-GWY-04 E1 |
| 503 | GWY_LIMIT_UNAVAILABLE | 1.4의 공개 요청 또는 계정 요청 합산 한도 카운터를 쓸 수 없음 | F-GWY-01 E10, F-GWY-02 E3 |
| 503 | GWY_UPSTREAM_UNAVAILABLE | 서비스에 연결할 수 없음 | F-GWY-01 E7, F-GWY-02 E4, F-GWY-03 E1 |
| 504 | GWY_UPSTREAM_TIMEOUT | 서비스가 응답 대기 안에 답하지 않음. 서비스가 처리했을 수 있어 앱이 결과를 조회하거나 같은 요청 번호로 다시 보냄 | F-GWY-01 E7, F-GWY-02 E4, F-GWY-03 E1 |

- 확인 순서는 F-GWY-01의 단계 순서입니다: 경로(404) → 토큰(401) → 세션(401·503) → 세션 종류와 역할(403) → 요청 한도(429) → 대상 지자체(400·403·404·410) → 전달(503·504). 앞에서 걸리면 뒤의 사유는 알리지 않습니다.
- 서비스가 답한 오류(서비스 코드의 4xx·5xx)는 그대로 돌려줍니다. Gateway의 코드로 바꾸지 않습니다.
- `/device` 요청의 실패도 같은 형식으로 답합니다. 단말은 본문을 보지 않고 자기 기준으로 다시 보냅니다(사건은 1분 뒤, 상태는 다음 주기. Rent 부록 B).

**예시 1. 중지 처리 중인 배송기사의 업무 시작(RT-GWY-45)**

```http
POST /api/driver/field-ops/sessions/start HTTP/1.1
Authorization: Bearer <access-token>
X-Tenant-ID: 001
Content-Type: application/json

{}
```

```http
HTTP/1.1 403 Forbidden
Content-Type: application/json

{"code":"GWY_DRIVER_STOP_IN_PROGRESS","message":"계정 중지를 처리하고 있어 맡은 작업을 마무리하는 일만 할 수 있습니다.","requestId":"0193d4e7-1da0-7fa4-a501-f4c7b1632001"}
```

**예시 2. 철거한 지자체의 지도 조회(RT-GWY-54)**

```http
GET /api/station/maps HTTP/1.1
X-Tenant-ID: 003
```

```json
{
  "code": "GWY_TENANT_REMOVED",
  "message": "운영이 끝난 지역입니다. 이용 내역은 내 이용 내역에서 볼 수 있습니다.",
  "requestId": "0193d4e7-1da0-7fa4-a501-f4c7b1632002"
}
```

**예시 3. 대여 사전 조회 한도 초과(RT-GWY-01)**

```http
HTTP/1.1 429 Too Many Requests
Retry-After: 23
Content-Type: application/json

{"code":"GWY_RATE_LIMITED","message":"요청이 많습니다. 잠시 후 다시 시도해 주세요.","requestId":"0193d4e7-1da0-7fa4-a501-f4c7b1632003"}
```

**예시 4. 통과한 요청에 Gateway가 붙여 지역 report로 보내는 모양(RT-GWY-34)**

```http
POST /me/report/reports HTTP/1.1
X-Request-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632004
X-Internal-Service: gateway
X-Internal-Token: <internal-token>
X-Tenant-ID: 001
X-User-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632005
X-User-Role: CITIZEN
X-Session-ID: 0193d4e7-1da0-7fa4-a501-f4c7b1632006
X-Session-Absolute-Expires-At: 2026-12-26T09:00:00+09:00
X-Session-Version: 3
X-Session-Type: PROCESSING_RESTRICTED
Idempotency-Key: 0193d4e7-1da0-7fa4-a501-f4c7b1632007
Content-Type: application/json
```

본문은 앱이 보낸 그대로입니다([API-RPT-01](../report/Report_API명세서.md#api-rpt-01)).

## 3. 내부 API

Gateway는 `/internal` API를 제공하지 않습니다. 서비스는 서로를 바로 부르고 Gateway를 거치지 않습니다(공통 규격 3장). 푸시 발송 전 세션 확인용 조회도 두지 않습니다(D-GWY-17).

### 3.1 호출하는 상대

요청·응답은 제공하는 쪽이 정의합니다.

| 상대 | 기능 | 상대 문서 | 쓰는 목적 | 응답 대기와 무응답 처리 |
|---|---|---|---|---|
| Redis(account가 씀) | 세션 기록 `account:session:{계정 번호}` | [공통 규격 5장](../공통_API·DB규격.md#5-db와-redis) | 현재 세션 번호·버전·종류, 절대 만료 시각, 청구 담당자의 로그인 당시 계정 상태 버전, '원본 확인' 표시를 요청마다 읽음(F-GWY-01 4단계) | 기록이나 필수값이 없거나 '원본 확인' 표시가 있거나 응답이 없으면 account에 물음. 결과를 저장하지 않음(D-GWY-09) |
| account(중앙) | F-ACC-20 세션·계정 상태 확인 | [API-ACC-57](../account/Account_API명세서.md#api-acc-57) `POST /internal/account/session-checks` | Redis에서 확인하지 못한 세션·계정 상태(F-GWY-01 A1) | 1초. 답이 없으면 503 `GWY_SESSION_CHECK_UNAVAILABLE`로 막음. 다시 묻지 않음 |
| account(중앙) | F-ACC-19 서명 공개키 제공 | [API-ACC-56](../account/Account_API명세서.md#api-acc-56) `GET /internal/account/signing-keys` | 지금 쓰는 키, 다음 키, 교체 유예 중인 이전 키(F-GWY-04) | 마지막 정상 갱신 후 24시간 미만에만 기존 키를 쓰고 다음 주기에 다시 받음 |
| Redis(Gateway가 씀) | 요청 한도 카운터 `gateway:limit:{한도 이름}:{대상}` | [공통 규격 5장](../공통_API·DB규격.md#5-db와-redis) | 1.4의 한도를 셈 | 대여 사전 조회는 통과, 한도가 있는 공개 요청과 비밀번호 변경·탈퇴 신청·기존 수단 재인증·소셜 계정 연결 해제는 503 `GWY_LIMIT_UNAVAILABLE`(D-GWY-06) |

- Gateway가 account를 부를 때는 `X-Internal-Service: gateway`, `X-Internal-Token`, `X-Request-ID`를 넣습니다. 조회뿐이라 `Idempotency-Key`는 없습니다.
- 정책 초안 접수 [API-POL-20](../policy/Policy_API명세서.md#api-pol-20)은 내부 전용입니다. 외부 경로에 등록하지 않으며 Gateway가 대행 호출하지 않습니다.
- tenant는 부르지 않습니다. 지자체의 등록·전환·철거는 배포 설정으로 받고(D-GWY-16), 운영 상태는 지역 서비스가 자기 사본으로 판정합니다.
- Redis의 지자체 상태(`tenant:status:{지자체 번호}`)는 읽지 않습니다.
- [API-ACC-57](../account/Account_API명세서.md#api-acc-57)의 세션 필드와 Redis 이름을 통일합니다. `sessionId`, `sessionVersion`, `sessionType`, `isLogoutOnly`, `roleCode`, `tenantId`, `accountStatus`, `sessionAbsoluteExpiresAt`, `loginStateVersion`, `recordNo`를 사용합니다. `needsSourceCheck`는 Redis 전용 원본 확인 표시입니다. 누락·장애·표시가 있으면 요청마다 원본을 조회하며 이전 응답을 재사용하지 않습니다.
- `VALID` 사본에는 계정 번호와 위의 세션 필드가 필요합니다. `tenantId`는 지자체 관리자·배송기사에게만, `loginStateVersion`은 청구 운영 담당자에게만 필요합니다. 원본에도 청구 담당자의 버전이 없을 때는 1.2의 해당 경로에서 403으로 거절합니다.
- 원본 확인 표시가 없는 `BLOCKED` 사본과 필수값이 갖춰진 사본의 세션 불일치·만료는 원본 조회 없이 401로 거절합니다. 원본으로도 유효성을 판정할 수 없으면 503 `GWY_SESSION_CHECK_UNAVAILABLE`로 거절합니다.
- 청구 담당자의 `loginStateVersion`은 로그인 당시 값입니다. 재개 시 이전 세션을 새 버전으로 갱신하지 않습니다. 알림 전송 자체는 Gateway를 호출하지 않습니다.

## 4. 보내는 이벤트

없습니다. Gateway는 이벤트를 보내지 않습니다(기능명세서 0.6).

## 5. 받는 이벤트

없습니다. 세션 종료와 계정 중지는 이벤트가 아니라 요청마다 하는 세션 확인으로 반영합니다(D-GWY-09).

## 6. 오류 코드 전체

| 코드 | HTTP | 시민·호출자 안내 | 예외 흐름 | 재시도 |
|---|---|---|---|---|
| GWY_TENANT_ID_INVALID | 400 | 지역을 다시 선택해 주세요. | F-GWY-01 E8, F-GWY-02 E5 | 번호를 고쳐 다시 |
| GWY_AUTH_REQUIRED | 401 | 로그인이 필요합니다. | F-GWY-01 E2, F-GWY-04 E2 | 로그인 뒤 다시 |
| GWY_TOKEN_EXPIRED | 401 | (화면에 보이지 않음) | F-GWY-01 E2 | 토큰을 재발급받고 다시 |
| GWY_SESSION_ENDED | 401 | 다시 로그인해 주세요. | F-GWY-01 E3 | 로그인 뒤 다시 |
| GWY_FORBIDDEN | 403 | 권한이 없습니다. | F-GWY-01 E5 | 안 함 |
| GWY_PASSWORD_CHANGE_REQUIRED | 403 | 비밀번호를 먼저 바꿔 주세요. | F-GWY-01 E5 | 비밀번호 변경 뒤 다시 |
| GWY_READY_CHECK_PENDING | 403 | 준비 확인을 기다리고 있습니다. | F-GWY-01 E5 | Account의 준비 전환 확인 뒤 같은 세션으로 다시 요청 |
| GWY_WITHDRAWAL_IN_PROGRESS | 403 | 탈퇴를 처리하고 있어 이용할 수 없습니다. | F-GWY-01 E5 | 안 함 |
| GWY_DRIVER_STOP_IN_PROGRESS | 403 | 계정 중지를 처리하고 있어 맡은 작업을 마무리하는 일만 할 수 있습니다. | F-GWY-01 E5 | 안 함 |
| GWY_ACCOUNT_STATUS_VERSION_MISSING | 403 | 다시 로그인해 주세요. | F-GWY-01 7단계 | 로그인 뒤 다시 |
| GWY_TENANT_MISMATCH | 403 | 이 지역의 업무를 할 수 없습니다. | F-GWY-01 E8 | 안 함 |
| GWY_ROUTE_NOT_FOUND | 404 | 없는 경로입니다. | F-GWY-01 E1, F-GWY-02 E1 | 안 함 |
| GWY_TENANT_NOT_FOUND | 404 | 없는 지역입니다. | F-GWY-01 E8, F-GWY-02 E5 | 안 함 |
| GWY_TENANT_REMOVED | 410 | 운영이 끝난 지역입니다. 이용 내역은 내 이용 내역에서 볼 수 있습니다. | F-GWY-01 E8, F-GWY-02 E5 | 안 함. 이용 내역은 중앙 경로로 |
| GWY_BODY_TOO_LARGE | 413 | 보낸 내용이 너무 큽니다. | F-GWY-01 E9 | 크기를 줄여 다시 |
| GWY_RATE_LIMITED | 429 | 요청이 많습니다. 잠시 후 다시 시도해 주세요. | F-GWY-01 E6, F-GWY-02 E2 | `Retry-After` 뒤 |
| GWY_SESSION_CHECK_UNAVAILABLE | 503 | 잠시 후 다시 시도해 주세요. | F-GWY-01 E4, F-GWY-04 E1 | 잠시 뒤 |
| GWY_LIMIT_UNAVAILABLE | 503 | 잠시 후 다시 시도해 주세요. | F-GWY-01 E10, F-GWY-02 E3 | 잠시 뒤 |
| GWY_UPSTREAM_UNAVAILABLE | 503 | 잠시 후 다시 시도해 주세요. | F-GWY-01 E7, F-GWY-02 E4, F-GWY-03 E1 | 잠시 뒤. 변경 요청은 같은 요청 번호로 |
| GWY_UPSTREAM_TIMEOUT | 504 | 잠시 후 다시 시도해 주세요. | F-GWY-01 E7, F-GWY-02 E4, F-GWY-03 E1 | 결과를 조회하거나 같은 요청 번호로 |

기능명세서 예외 흐름 대조: F-GWY-01 E1~E9, F-GWY-02 E1~E5, F-GWY-03 E1, F-GWY-04 E1·E2가 모두 위 코드에 대응합니다.

## 7. 미정

| 질문 | 영향받는 API·이벤트 | 협의 대상 | 확정 시점 |
|---|---|---|---|
| [제안] 한도 키의 60초·600초 경계와 동시 요청을 검증하고 세션 키 쓰기는 거부되는지 확인합니다. `TIME`이나 `MULTI`를 추가할 때는 필요한 명령 권한을 먼저 협의합니다. | F-GWY-01 로그인이 필요한 요청 처리, F-GWY-02 공개 요청 처리 | 한일, 규성, 인프라팀 | Redis 연동 시험 전 |
| [협의] ALB 대상 등록 해제 시간과 요청이 더 들어오지 않는 시점을 측정해 `preStop`과 `terminationGracePeriodSeconds`를 정합니다. 두 인스턴스를 번갈아 내릴 때 키 파일 적재(응답 대기 60초, 안)까지 진행 중인 요청이 끊기지 않는지 확인합니다. | 전체, 특히 RT-GWY-48 | 한일, 인프라팀 | 배포 시험 전 |
| 지자체 MASTER·ROOT까지 공지 작성 권한을 확대할지. 현재 RT-GWY-81은 중앙 MASTER만 허용 | RT-GWY-81 | 기획·운영 | 권한 확대 검토 시 |
| WAF 요청 수 기반 규칙의 차단 임계치와 세부 탐지 조건, 공개 POST 두 개(`/mileage/station-target-queries`, `/prediction/saturation-queries`)를 포함해 `/api/*` 전체에 걸리는지 | RT-GWY-29·39·54·58·75 | 인프라팀 | 추후 협의 |
| 관리자 웹의 다른 도메인 호출 허용(CORS) 목록 | 전체 | 프론트·인프라 | 운영 도메인 확정 전 |
| 별도 관측 주체의 Pod 조회 권한, 검증 결과 JSON 전달 및 원본 보관 방식 | [지역 경로 설정과 인프라 검증](#gateway-checks) | 한일, 인프라팀 | 실연동 전 |

## 부록 A. 전수 대조

Gateway를 포함한 18개 API 명세서 1장의 외부 API(`/internal` 제외)를 스크립트로 모두 뽑아 1.5의 규칙에 대 보았습니다. 한 API가 경로 두 개를 가지면 두 줄입니다.

12/21부터는 경로뿐 아니라 역할도 대조합니다(D-GWY-26). 저장소 맨 위에서 `python3 scripts/check-gateway-roles.py`로 돌리고, 어긋나거나 알아보지 못한 호출자 표현이 있으면 실패로 끝납니다. API 명세서 1장의 '호출자'를 역할 코드로 바꾼 것과 걸린 규칙의 '허용 역할'이 같아야 합니다. `/admin`·`/central`처럼 경로가 둘인 API는 그 구역의 역할만 비교하고, 공개·단말·'모든 역할' 경로는 비교하지 않습니다. 1/1 대조에서 경로 316개 중 비교 대상 275개가 모두 같습니다.

| 서비스 | 외부 API 수 | 경로 수 | 걸린 규칙 수 |
|---|---|---|---|
| rental | 27 | 38 | 16 |
| billing | 20 | 20 | 5 |
| payment | 6 | 6 | 4 |
| settlement | 4 | 4 | 3 |
| mileage | 10 | 10 | 5 |
| statistics | 1 | 1 | 1 |
| report | 12 | 12 | 5 |
| prediction | 6 | 6 | 4 |
| field-ops | 33 | 33 | 5 |
| simulator | 15 | 15 | 4 |
| bike | 14 | 14 | 2 |
| station | 10 | 10 | 2 |
| integration | 10 | 10 | 3 |
| tenant | 28 | 28 | 5 |
| account | 77 | 77 | 15 |
| policy | 17 | 17 | 5 |
| notification | 14 | 14 | 5 |
| gateway | 1 | 1 | 1 |
| 합계 | 305 | 316 | 90 |

검사 결과: 어느 규칙에도 걸리지 않는 경로 0, 두 규칙에 걸리는 경로 0, 서로 겹치는 규칙 쌍 0, API가 하나도 걸리지 않는 규칙·패턴 0, 두 문서가 같은 메서드·경로를 쓰는 경우 0.

| API | 메서드 | 경로 | 규칙 |
|---|---|---|---|
| [API-RNT-01](../rental/Rent_API명세서.md#api-rnt-01) | POST | `/me/rental/rent-tickets` | [RT-GWY-01](#rt-gwy-01) |
| [API-RNT-02](../rental/Rent_API명세서.md#api-rnt-02) | POST | `/me/rental/rent-requests/{rentRequestId}/permit-tokens` | [RT-GWY-02](#rt-gwy-02) |
| [API-RNT-03](../rental/Rent_API명세서.md#api-rnt-03) | POST | `/me/rental/rent-requests/{rentRequestId}/approvals` | [RT-GWY-02](#rt-gwy-02) |
| [API-RNT-04](../rental/Rent_API명세서.md#api-rnt-04) | POST | `/me/rental/bikes/{bikeNo}/device-evidences` | [RT-GWY-03](#rt-gwy-03) |
| [API-RNT-05](../rental/Rent_API명세서.md#api-rnt-05) | POST | `/me/rental/bikes/{bikeNo}/signature-mismatch-reports` | [RT-GWY-04](#rt-gwy-04) |
| [API-RNT-06](../rental/Rent_API명세서.md#api-rnt-06) | GET | `/me/rental/rent-requests/{rentRequestId}` | [RT-GWY-02](#rt-gwy-02) |
| [API-RNT-07](../rental/Rent_API명세서.md#api-rnt-07) | POST | `/me/rental/rentals/{rentalId}/temp-unlock-tickets` | [RT-GWY-05](#rt-gwy-05) |
| [API-RNT-08](../rental/Rent_API명세서.md#api-rnt-08) | POST | `/me/rental/temp-unlock-requests/{unlockRequestId}/approvals` | [RT-GWY-05](#rt-gwy-05) |
| [API-RNT-09](../rental/Rent_API명세서.md#api-rnt-09) | GET | `/me/rental/rentals/{rentalId}` | [RT-GWY-05](#rt-gwy-05) |
| [API-RNT-10](../rental/Rent_API명세서.md#api-rnt-10) | GET | `/me/rental/rides/{rideId}` | [RT-GWY-06](#rt-gwy-06) |
| [API-RNT-11](../rental/Rent_API명세서.md#api-rnt-11) | POST | `/device/rental/bikes/{bikeNo}/events` | [RT-GWY-07](#rt-gwy-07) |
| [API-RNT-12](../rental/Rent_API명세서.md#api-rnt-12) | POST | `/device/rental/bikes/{bikeNo}/status-reports` | [RT-GWY-07](#rt-gwy-07) |
| [API-RNT-13](../rental/Rent_API명세서.md#api-rnt-13) | GET | `/admin/rental/rentals` | [RT-GWY-08](#rt-gwy-08) |
| [API-RNT-13](../rental/Rent_API명세서.md#api-rnt-13) | GET | `/central/rental/rentals` | [RT-GWY-10](#rt-gwy-10) |
| [API-RNT-14](../rental/Rent_API명세서.md#api-rnt-14) | GET | `/admin/rental/rentals/{rentalId}` | [RT-GWY-08](#rt-gwy-08) |
| [API-RNT-14](../rental/Rent_API명세서.md#api-rnt-14) | GET | `/central/rental/rentals/{rentalId}` | [RT-GWY-10](#rt-gwy-10) |
| [API-RNT-15](../rental/Rent_API명세서.md#api-rnt-15) | GET | `/admin/rental/bikes` | [RT-GWY-08](#rt-gwy-08) |
| [API-RNT-15](../rental/Rent_API명세서.md#api-rnt-15) | GET | `/central/rental/bikes` | [RT-GWY-10](#rt-gwy-10) |
| [API-RNT-16](../rental/Rent_API명세서.md#api-rnt-16) | GET | `/admin/rental/bikes/{bikeNo}/usage-histories` | [RT-GWY-08](#rt-gwy-08) |
| [API-RNT-16](../rental/Rent_API명세서.md#api-rnt-16) | GET | `/central/rental/bikes/{bikeNo}/usage-histories` | [RT-GWY-10](#rt-gwy-10) |
| [API-RNT-17](../rental/Rent_API명세서.md#api-rnt-17) | GET | `/admin/rental/unrecovered-bikes` | [RT-GWY-08](#rt-gwy-08) |
| [API-RNT-17](../rental/Rent_API명세서.md#api-rnt-17) | GET | `/central/rental/unrecovered-bikes` | [RT-GWY-10](#rt-gwy-10) |
| [API-RNT-18](../rental/Rent_API명세서.md#api-rnt-18) | GET | `/admin/rental/exceptions` | [RT-GWY-08](#rt-gwy-08) |
| [API-RNT-18](../rental/Rent_API명세서.md#api-rnt-18) | GET | `/central/rental/exceptions` | [RT-GWY-11](#rt-gwy-11) |
| [API-RNT-19](../rental/Rent_API명세서.md#api-rnt-19) | POST | `/admin/rental/anomalies/{anomalyId}/closures` | [RT-GWY-08](#rt-gwy-08) |
| [API-RNT-19](../rental/Rent_API명세서.md#api-rnt-19) | POST | `/central/rental/anomalies/{anomalyId}/closures` | [RT-GWY-11](#rt-gwy-11) |
| [API-RNT-20](../rental/Rent_API명세서.md#api-rnt-20) | POST | `/admin/rental/anomalies/{anomalyId}/fee-confirmations` | [RT-GWY-09](#rt-gwy-09) |
| [API-RNT-20](../rental/Rent_API명세서.md#api-rnt-20) | POST | `/central/rental/anomalies/{anomalyId}/fee-confirmations` | [RT-GWY-11](#rt-gwy-11) |
| [API-RNT-21](../rental/Rent_API명세서.md#api-rnt-21) | POST | `/admin/rental/rent-requests/{rentRequestId}/decisions` | [RT-GWY-08](#rt-gwy-08) |
| [API-RNT-21](../rental/Rent_API명세서.md#api-rnt-21) | POST | `/central/rental/rent-requests/{rentRequestId}/decisions` | [RT-GWY-11](#rt-gwy-11) |
| [API-RNT-22](../rental/Rent_API명세서.md#api-rnt-22) | POST | `/admin/rental/bikes/{bikeNo}/findings` | [RT-GWY-08](#rt-gwy-08) |
| [API-RNT-23](../rental/Rent_API명세서.md#api-rnt-23) | GET | `/me/rental-history/current-slot` | [RT-GWY-12](#rt-gwy-12) |
| [API-RNT-24](../rental/Rent_API명세서.md#api-rnt-24) | GET | `/me/rental-history/rides` | [RT-GWY-13](#rt-gwy-13) |
| [API-RNT-25](../rental/Rent_API명세서.md#api-rnt-25) | GET | `/me/rental-history/rides/{rideId}` | [RT-GWY-14](#rt-gwy-14) |
| [API-RNT-26](../rental/Rent_API명세서.md#api-rnt-26) | GET | `/admin/rental-history/rentals` | [RT-GWY-15](#rt-gwy-15) |
| [API-RNT-26](../rental/Rent_API명세서.md#api-rnt-26) | GET | `/central/rental-history/rentals` | [RT-GWY-16](#rt-gwy-16) |
| [API-RNT-27](../rental/Rent_API명세서.md#api-rnt-27) | GET | `/admin/rental-history/rentals/{rideId}` | [RT-GWY-15](#rt-gwy-15) |
| [API-RNT-27](../rental/Rent_API명세서.md#api-rnt-27) | GET | `/central/rental-history/rentals/{rideId}` | [RT-GWY-16](#rt-gwy-16) |
| [API-BIL-01](../billing/Billing_API명세서.md#api-bil-01) | GET | `/me/billing/purchase-eligibility` | [RT-GWY-17](#rt-gwy-17) |
| [API-BIL-02](../billing/Billing_API명세서.md#api-bil-02) | POST | `/me/billing/orders` | [RT-GWY-17](#rt-gwy-17) |
| [API-BIL-03](../billing/Billing_API명세서.md#api-bil-03) | GET | `/me/billing/passes` | [RT-GWY-17](#rt-gwy-17) |
| [API-BIL-04](../billing/Billing_API명세서.md#api-bil-04) | GET | `/me/billing/pass-guide` | [RT-GWY-17](#rt-gwy-17) |
| [API-BIL-05](../billing/Billing_API명세서.md#api-bil-05) | POST | `/me/billing/passes/{passId}/refunds` | [RT-GWY-17](#rt-gwy-17) |
| [API-BIL-06](../billing/Billing_API명세서.md#api-bil-06) | GET | `/me/billing/arrears` | [RT-GWY-18](#rt-gwy-18) |
| [API-BIL-07](../billing/Billing_API명세서.md#api-bil-07) | POST | `/me/billing/arrears-payments` | [RT-GWY-18](#rt-gwy-18) |
| [API-BIL-08](../billing/Billing_API명세서.md#api-bil-08) | POST | `/me/billing/rental-charge-queries` | [RT-GWY-17](#rt-gwy-17) |
| [API-BIL-09](../billing/Billing_API명세서.md#api-bil-09) | POST | `/admin/billing/rental-charge-queries` | [RT-GWY-19](#rt-gwy-19) |
| [API-BIL-10](../billing/Billing_API명세서.md#api-bil-10) | GET | `/me/billing/payment-results` | [RT-GWY-18](#rt-gwy-18) |
| [API-BIL-11](../billing/Billing_API명세서.md#api-bil-11) | GET | `/admin/billing/arrears-users` | [RT-GWY-19](#rt-gwy-19) |
| [API-BIL-12](../billing/Billing_API명세서.md#api-bil-12) | GET | `/admin/billing/arrears-users/{userId}` | [RT-GWY-19](#rt-gwy-19) |
| [API-BIL-13](../billing/Billing_API명세서.md#api-bil-13) | GET | `/admin/billing/receivables` | [RT-GWY-19](#rt-gwy-19) |
| [API-BIL-14](../billing/Billing_API명세서.md#api-bil-14) | GET | `/ops/billing/cases` | [RT-GWY-20](#rt-gwy-20) |
| [API-BIL-15](../billing/Billing_API명세서.md#api-bil-15) | POST | `/ops/billing/cases/{caseId}/assignments` | [RT-GWY-20](#rt-gwy-20) |
| [API-BIL-16](../billing/Billing_API명세서.md#api-bil-16) | GET | `/ops/billing/my-cases` | [RT-GWY-21](#rt-gwy-21) |
| [API-BIL-17](../billing/Billing_API명세서.md#api-bil-17) | GET | `/ops/billing/my-cases/{caseId}` | [RT-GWY-21](#rt-gwy-21) |
| [API-BIL-18](../billing/Billing_API명세서.md#api-bil-18) | POST | `/ops/billing/my-cases/{caseId}/closures` | [RT-GWY-21](#rt-gwy-21) |
| [API-BIL-19](../billing/Billing_API명세서.md#api-bil-19) | POST | `/ops/billing/my-cases/{caseId}/diff-refund-restarts` | [RT-GWY-21](#rt-gwy-21) |
| [API-BIL-26](../billing/Billing_API명세서.md#api-bil-26) | GET | `/ops/billing/operators` | [RT-GWY-20](#rt-gwy-20) |
| [API-PAY-01](../payment/Payment_API명세서.md#api-pay-01) | POST | `/me/payment/payments/{paymentId}/approvals` | [RT-GWY-22](#rt-gwy-22) |
| [API-PAY-02](../payment/Payment_API명세서.md#api-pay-02) | POST | `/me/payment/payments/{paymentId}/cancellations` | [RT-GWY-23](#rt-gwy-23) |
| [API-PAY-03](../payment/Payment_API명세서.md#api-pay-03) | GET | `/me/payment/payments` | [RT-GWY-24](#rt-gwy-24) |
| [API-PAY-04](../payment/Payment_API명세서.md#api-pay-04) | GET | `/admin/payment/payments` | [RT-GWY-25](#rt-gwy-25) |
| [API-PAY-05](../payment/Payment_API명세서.md#api-pay-05) | GET | `/admin/payment/refunds` | [RT-GWY-25](#rt-gwy-25) |
| [API-PAY-06](../payment/Payment_API명세서.md#api-pay-06) | GET | `/me/payment/payments/{paymentId}` | [RT-GWY-23](#rt-gwy-23) |
| [API-SET-01](../settlement/Settlement_API명세서.md#api-set-01) | GET | `/admin/settlement/monthly-settlements` | [RT-GWY-26](#rt-gwy-26) |
| [API-SET-02](../settlement/Settlement_API명세서.md#api-set-02) | GET | `/central/settlement/monthly-settlements` | [RT-GWY-27](#rt-gwy-27) |
| [API-SET-03](../settlement/Settlement_API명세서.md#api-set-03) | GET | `/central/settlement/monthly-settlements/summary` | [RT-GWY-27](#rt-gwy-27) |
| [API-SET-04](../settlement/Settlement_API명세서.md#api-set-04) | GET | `/ops/settlement/anomalies` | [RT-GWY-83](#rt-gwy-83) |
| [API-MIL-01](../mileage/Mileage_API명세서.md#api-mil-01) | GET | `/central/mileage/rules` | [RT-GWY-31](#rt-gwy-31) |
| [API-MIL-02](../mileage/Mileage_API명세서.md#api-mil-02) | PUT | `/central/mileage/rules` | [RT-GWY-32](#rt-gwy-32) |
| [API-MIL-03](../mileage/Mileage_API명세서.md#api-mil-03) | GET | `/central/mileage/budgets` | [RT-GWY-31](#rt-gwy-31) |
| [API-MIL-04](../mileage/Mileage_API명세서.md#api-mil-04) | PUT | `/central/mileage/budgets` | [RT-GWY-32](#rt-gwy-32) |
| [API-MIL-05](../mileage/Mileage_API명세서.md#api-mil-05) | PUT | `/central/mileage/annual-budgets` | [RT-GWY-32](#rt-gwy-32) |
| [API-MIL-06](../mileage/Mileage_API명세서.md#api-mil-06) | GET | `/me/mileage` | [RT-GWY-28](#rt-gwy-28) |
| [API-MIL-07](../mileage/Mileage_API명세서.md#api-mil-07) | POST | `/mileage/station-target-queries` | [RT-GWY-29](#rt-gwy-29) |
| [API-MIL-08](../mileage/Mileage_API명세서.md#api-mil-08) | GET | `/me/mileage/rentals/{rentalId}` | [RT-GWY-28](#rt-gwy-28) |
| [API-MIL-09](../mileage/Mileage_API명세서.md#api-mil-09) | GET | `/admin/mileage/summary` | [RT-GWY-30](#rt-gwy-30) |
| [API-MIL-10](../mileage/Mileage_API명세서.md#api-mil-10) | GET | `/central/mileage/summary` | [RT-GWY-31](#rt-gwy-31) |
| [API-STT-01](../statistics/Statistics_API명세서.md#api-stt-01) | GET | `/central/statistics/usage` | [RT-GWY-33](#rt-gwy-33) |
| [API-RPT-01](../report/Report_API명세서.md#api-rpt-01) | POST | `/me/report/reports` | [RT-GWY-34](#rt-gwy-34) |
| [API-RPT-02](../report/Report_API명세서.md#api-rpt-02) | GET | `/me/report/reports` | [RT-GWY-35](#rt-gwy-35) |
| [API-RPT-03](../report/Report_API명세서.md#api-rpt-03) | GET | `/me/report/reports/{reportId}` | [RT-GWY-35](#rt-gwy-35) |
| [API-RPT-04](../report/Report_API명세서.md#api-rpt-04) | GET | `/admin/report/reports` | [RT-GWY-36](#rt-gwy-36) |
| [API-RPT-05](../report/Report_API명세서.md#api-rpt-05) | GET | `/admin/report/reports/{reportId}` | [RT-GWY-36](#rt-gwy-36) |
| [API-RPT-06](../report/Report_API명세서.md#api-rpt-06) | POST | `/admin/report/reports/{reportId}/decisions` | [RT-GWY-36](#rt-gwy-36) |
| [API-RPT-07](../report/Report_API명세서.md#api-rpt-07) | PUT | `/admin/report/reports/{reportId}/reply` | [RT-GWY-36](#rt-gwy-36) |
| [API-RPT-08](../report/Report_API명세서.md#api-rpt-08) | GET | `/central/report/reports` | [RT-GWY-37](#rt-gwy-37) |
| [API-RPT-09](../report/Report_API명세서.md#api-rpt-09) | GET | `/central/report/reports/{reportId}` | [RT-GWY-37](#rt-gwy-37) |
| [API-RPT-10](../report/Report_API명세서.md#api-rpt-10) | POST | `/central/report/reports/{reportId}/decisions` | [RT-GWY-37](#rt-gwy-37) |
| [API-RPT-11](../report/Report_API명세서.md#api-rpt-11) | PUT | `/central/report/reports/{reportId}/reply` | [RT-GWY-37](#rt-gwy-37) |
| [API-RPT-12](../report/Report_API명세서.md#api-rpt-12) | GET | `/central/report/unprocessed-summary` | [RT-GWY-38](#rt-gwy-38) |
| [API-PRD-01](../prediction/Prediction_API명세서.md#api-prd-01) | POST | `/prediction/saturation-queries` | [RT-GWY-39](#rt-gwy-39) |
| [API-PRD-02](../prediction/Prediction_API명세서.md#api-prd-02) | GET | `/admin/prediction/stations` | [RT-GWY-40](#rt-gwy-40) |
| [API-PRD-03](../prediction/Prediction_API명세서.md#api-prd-03) | GET | `/central/prediction/stations` | [RT-GWY-41](#rt-gwy-41) |
| [API-PRD-04](../prediction/Prediction_API명세서.md#api-prd-04) | GET | `/ops/prediction/stations` | [RT-GWY-42](#rt-gwy-42) |
| [API-PRD-05](../prediction/Prediction_API명세서.md#api-prd-05) | GET | `/ops/prediction/refresh-runs` | [RT-GWY-42](#rt-gwy-42) |
| [API-PRD-06](../prediction/Prediction_API명세서.md#api-prd-06) | GET | `/ops/prediction/forecast-errors` | [RT-GWY-42](#rt-gwy-42) |
| [API-FOP-01](../field-ops/FieldOps_API명세서.md#api-fop-01) | GET | `/admin/field-ops/centers` | [RT-GWY-43](#rt-gwy-43) |
| [API-FOP-02](../field-ops/FieldOps_API명세서.md#api-fop-02) | GET | `/admin/field-ops/centers/{centerId}` | [RT-GWY-43](#rt-gwy-43) |
| [API-FOP-03](../field-ops/FieldOps_API명세서.md#api-fop-03) | GET | `/admin/field-ops/admin-areas` | [RT-GWY-43](#rt-gwy-43) |
| [API-FOP-04](../field-ops/FieldOps_API명세서.md#api-fop-04) | PUT | `/admin/field-ops/centers/{centerId}/regions` | [RT-GWY-43](#rt-gwy-43) |
| [API-FOP-05](../field-ops/FieldOps_API명세서.md#api-fop-05) | GET | `/admin/field-ops/drivers` | [RT-GWY-43](#rt-gwy-43) |
| [API-FOP-06](../field-ops/FieldOps_API명세서.md#api-fop-06) | PATCH | `/admin/field-ops/drivers/{driverId}/center` | [RT-GWY-43](#rt-gwy-43) |
| [API-FOP-07](../field-ops/FieldOps_API명세서.md#api-fop-07) | GET | `/admin/field-ops/dashboard` | [RT-GWY-43](#rt-gwy-43) |
| [API-FOP-08](../field-ops/FieldOps_API명세서.md#api-fop-08) | GET | `/admin/field-ops/routes` | [RT-GWY-43](#rt-gwy-43) |
| [API-FOP-09](../field-ops/FieldOps_API명세서.md#api-fop-09) | GET | `/admin/field-ops/recovery-targets` | [RT-GWY-43](#rt-gwy-43) |
| [API-FOP-10](../field-ops/FieldOps_API명세서.md#api-fop-10) | GET | `/admin/field-ops/not-found-reports` | [RT-GWY-43](#rt-gwy-43) |
| [API-FOP-11](../field-ops/FieldOps_API명세서.md#api-fop-11) | POST | `/admin/field-ops/reassignments` | [RT-GWY-43](#rt-gwy-43) |
| [API-FOP-12](../field-ops/FieldOps_API명세서.md#api-fop-12) | POST | `/admin/field-ops/outside-recoveries` | [RT-GWY-43](#rt-gwy-43) |
| [API-FOP-13](../field-ops/FieldOps_API명세서.md#api-fop-13) | POST | `/admin/field-ops/offline-intakes` | [RT-GWY-43](#rt-gwy-43) |
| [API-FOP-17](../field-ops/FieldOps_API명세서.md#api-fop-17) | GET | `/admin/field-ops/work-stats` | [RT-GWY-43](#rt-gwy-43) |
| [API-FOP-18](../field-ops/FieldOps_API명세서.md#api-fop-18) | GET | `/admin/field-ops/work-records` | [RT-GWY-43](#rt-gwy-43) |
| [API-FOP-19](../field-ops/FieldOps_API명세서.md#api-fop-19) | GET | `/driver/field-ops/home` | [RT-GWY-46](#rt-gwy-46) |
| [API-FOP-20](../field-ops/FieldOps_API명세서.md#api-fop-20) | POST | `/driver/field-ops/sessions/start` | [RT-GWY-45](#rt-gwy-45) |
| [API-FOP-21](../field-ops/FieldOps_API명세서.md#api-fop-21) | POST | `/driver/field-ops/sessions/end` | [RT-GWY-44](#rt-gwy-44) |
| [API-FOP-22](../field-ops/FieldOps_API명세서.md#api-fop-22) | GET | `/driver/field-ops/route` | [RT-GWY-44](#rt-gwy-44) |
| [API-FOP-23](../field-ops/FieldOps_API명세서.md#api-fop-23) | PUT | `/driver/field-ops/location` | [RT-GWY-46](#rt-gwy-46) |
| [API-FOP-24](../field-ops/FieldOps_API명세서.md#api-fop-24) | POST | `/driver/field-ops/visits/{visitId}/skip` | [RT-GWY-45](#rt-gwy-45) |
| [API-FOP-25](../field-ops/FieldOps_API명세서.md#api-fop-25) | GET | `/driver/field-ops/history` | [RT-GWY-46](#rt-gwy-46) |
| [API-FOP-26](../field-ops/FieldOps_API명세서.md#api-fop-26) | POST | `/driver/field-ops/scans/pickup` | [RT-GWY-45](#rt-gwy-45) |
| [API-FOP-27](../field-ops/FieldOps_API명세서.md#api-fop-27) | POST | `/driver/field-ops/scans/dock` | [RT-GWY-44](#rt-gwy-44) |
| [API-FOP-28](../field-ops/FieldOps_API명세서.md#api-fop-28) | POST | `/driver/field-ops/scans/fault-found` | [RT-GWY-46](#rt-gwy-46) |
| [API-FOP-29](../field-ops/FieldOps_API명세서.md#api-fop-29) | POST | `/driver/field-ops/visits/{visitId}/complete` | [RT-GWY-44](#rt-gwy-44) |
| [API-FOP-30](../field-ops/FieldOps_API명세서.md#api-fop-30) | POST | `/driver/field-ops/scans/recover` | [RT-GWY-45](#rt-gwy-45) |
| [API-FOP-31](../field-ops/FieldOps_API명세서.md#api-fop-31) | POST | `/driver/field-ops/scans/center-intake` | [RT-GWY-44](#rt-gwy-44) |
| [API-FOP-32](../field-ops/FieldOps_API명세서.md#api-fop-32) | POST | `/driver/field-ops/visits/{visitId}/bikes/{bikeNo}/not-found` | [RT-GWY-46](#rt-gwy-46) |
| [API-FOP-33](../field-ops/FieldOps_API명세서.md#api-fop-33) | GET | `/central/field-ops/handovers` | [RT-GWY-47](#rt-gwy-47) |
| [API-FOP-34](../field-ops/FieldOps_API명세서.md#api-fop-34) | POST | `/central/field-ops/handovers` | [RT-GWY-47](#rt-gwy-47) |
| [API-FOP-41](../field-ops/FieldOps_API명세서.md#api-fop-41) | GET | `/admin/field-ops/departure-times` | [RT-GWY-43](#rt-gwy-43) |
| [API-FOP-42](../field-ops/FieldOps_API명세서.md#api-fop-42) | PUT | `/admin/field-ops/departure-times` | [RT-GWY-43](#rt-gwy-43) |
| [API-SIM-01](../simulator/Simulator_API명세서.md#api-sim-01) | POST | `/ops/simulator/device-keys` | [RT-GWY-48](#rt-gwy-48) |
| [API-SIM-02](../simulator/Simulator_API명세서.md#api-sim-02) | PUT | `/ops/simulator/server-keys` | [RT-GWY-49](#rt-gwy-49) |
| [API-SIM-03](../simulator/Simulator_API명세서.md#api-sim-03) | POST | `/ops/simulator/placements` | [RT-GWY-49](#rt-gwy-49) |
| [API-SIM-04](../simulator/Simulator_API명세서.md#api-sim-04) | POST | `/ops/simulator/bulk-placements` | [RT-GWY-49](#rt-gwy-49) |
| [API-SIM-05](../simulator/Simulator_API명세서.md#api-sim-05) | POST | `/ops/simulator/bikes/{bikeNo}/operations` | [RT-GWY-49](#rt-gwy-49) |
| [API-SIM-06](../simulator/Simulator_API명세서.md#api-sim-06) | POST | `/ops/simulator/anomalies` | [RT-GWY-49](#rt-gwy-49) |
| [API-SIM-07](../simulator/Simulator_API명세서.md#api-sim-07) | GET | `/ops/simulator/devices` | [RT-GWY-49](#rt-gwy-49) |
| [API-SIM-08](../simulator/Simulator_API명세서.md#api-sim-08) | GET | `/ops/simulator/beacons` | [RT-GWY-49](#rt-gwy-49) |
| [API-SIM-09](../simulator/Simulator_API명세서.md#api-sim-09) | GET | `/ops/simulator/readiness` | [RT-GWY-49](#rt-gwy-49) |
| [API-SIM-10](../simulator/Simulator_API명세서.md#api-sim-10) | GET | `/ops/simulator/mock-transactions` | [RT-GWY-49](#rt-gwy-49) |
| [API-SIM-11](../simulator/Simulator_API명세서.md#api-sim-11) | GET | `/ops/simulator/console-actions` | [RT-GWY-49](#rt-gwy-49) |
| [API-SIM-12](../simulator/Simulator_API명세서.md#api-sim-12) | GET | `/me/simulator/candidates` | [RT-GWY-50](#rt-gwy-50) |
| [API-SIM-13](../simulator/Simulator_API명세서.md#api-sim-13) | POST | `/me/simulator/candidates/{candidateId}/permit-tokens` | [RT-GWY-50](#rt-gwy-50) |
| [API-SIM-14](../simulator/Simulator_API명세서.md#api-sim-14) | POST | `/me/simulator/candidates/{candidateId}/permits` | [RT-GWY-51](#rt-gwy-51) |
| [API-SIM-15](../simulator/Simulator_API명세서.md#api-sim-15) | POST | `/me/simulator/candidates/{candidateId}/session-requests` | [RT-GWY-51](#rt-gwy-51) |
| [API-BIK-01](../bike/Bike_API명세서.md#api-bik-01) | POST | `/admin/bike/bikes` | [RT-GWY-52](#rt-gwy-52) |
| [API-BIK-02](../bike/Bike_API명세서.md#api-bik-02) | GET | `/admin/bike/bikes` | [RT-GWY-52](#rt-gwy-52) |
| [API-BIK-03](../bike/Bike_API명세서.md#api-bik-03) | GET | `/admin/bike/bikes/{bikeRef}` | [RT-GWY-52](#rt-gwy-52) |
| [API-BIK-04](../bike/Bike_API명세서.md#api-bik-04) | PATCH | `/admin/bike/bikes/{bikeRef}` | [RT-GWY-52](#rt-gwy-52) |
| [API-BIK-05](../bike/Bike_API명세서.md#api-bik-05) | GET | `/central/bike/bikes` | [RT-GWY-53](#rt-gwy-53) |
| [API-BIK-06](../bike/Bike_API명세서.md#api-bik-06) | GET | `/central/bike/bikes/{bikeRef}` | [RT-GWY-53](#rt-gwy-53) |
| [API-BIK-07](../bike/Bike_API명세서.md#api-bik-07) | POST | `/admin/bike/bikes/{bikeNo}/device-bindings` | [RT-GWY-52](#rt-gwy-52) |
| [API-BIK-08](../bike/Bike_API명세서.md#api-bik-08) | GET | `/admin/bike/repair-tasks` | [RT-GWY-52](#rt-gwy-52) |
| [API-BIK-09](../bike/Bike_API명세서.md#api-bik-09) | POST | `/admin/bike/repair-tasks/{intakeId}/submissions` | [RT-GWY-52](#rt-gwy-52) |
| [API-BIK-10](../bike/Bike_API명세서.md#api-bik-10) | GET | `/admin/bike/maintenance-centers` | [RT-GWY-52](#rt-gwy-52) |
| [API-BIK-11](../bike/Bike_API명세서.md#api-bik-11) | POST | `/admin/bike/maintenance-centers` | [RT-GWY-52](#rt-gwy-52) |
| [API-BIK-12](../bike/Bike_API명세서.md#api-bik-12) | PATCH | `/admin/bike/maintenance-centers/{centerId}` | [RT-GWY-52](#rt-gwy-52) |
| [API-BIK-20](../bike/Bike_API명세서.md#api-bik-20) | POST | `/admin/bike/bikes/{bikeNo}/device-blocks` | [RT-GWY-52](#rt-gwy-52) |
| [API-BIK-21](../bike/Bike_API명세서.md#api-bik-21) | GET | `/admin/bike/repair-tasks/{intakeId}` | [RT-GWY-52](#rt-gwy-52) |
| [API-STN-01](../station/Station_API명세서.md#api-stn-01) | GET | `/station/maps` | [RT-GWY-54](#rt-gwy-54) |
| [API-STN-02](../station/Station_API명세서.md#api-stn-02) | GET | `/station/searches` | [RT-GWY-54](#rt-gwy-54) |
| [API-STN-03](../station/Station_API명세서.md#api-stn-03) | GET | `/station/stations/{stationId}` | [RT-GWY-54](#rt-gwy-54) |
| [API-STN-04](../station/Station_API명세서.md#api-stn-04) | GET | `/admin/station/stations` | [RT-GWY-55](#rt-gwy-55) |
| [API-STN-05](../station/Station_API명세서.md#api-stn-05) | GET | `/admin/station/stations/{stationId}` | [RT-GWY-55](#rt-gwy-55) |
| [API-STN-06](../station/Station_API명세서.md#api-stn-06) | PATCH | `/admin/station/stations/{stationId}` | [RT-GWY-55](#rt-gwy-55) |
| [API-STN-07](../station/Station_API명세서.md#api-stn-07) | POST | `/admin/station/stations` | [RT-GWY-55](#rt-gwy-55) |
| [API-STN-08](../station/Station_API명세서.md#api-stn-08) | GET | `/admin/station/beacon-installations` | [RT-GWY-55](#rt-gwy-55) |
| [API-STN-09](../station/Station_API명세서.md#api-stn-09) | GET | `/admin/station/stations/{stationId}/beacon-installations` | [RT-GWY-55](#rt-gwy-55) |
| [API-STN-10](../station/Station_API명세서.md#api-stn-10) | POST | `/admin/station/inspections/{inspectionId}/closures` | [RT-GWY-55](#rt-gwy-55) |
| [API-ITG-01](../integration/Integration_API명세서.md#api-itg-01) | GET | `/admin/integration/asset-results` | [RT-GWY-56](#rt-gwy-56) |
| [API-ITG-02](../integration/Integration_API명세서.md#api-itg-02) | GET | `/admin/integration/migration-summaries` | [RT-GWY-56](#rt-gwy-56) |
| [API-ITG-03](../integration/Integration_API명세서.md#api-itg-03) | GET | `/admin/integration/migration-exceptions` | [RT-GWY-56](#rt-gwy-56) |
| [API-ITG-04](../integration/Integration_API명세서.md#api-itg-04) | GET | `/admin/integration/exceptions/{exceptionId}` | [RT-GWY-56](#rt-gwy-56) |
| [API-ITG-05](../integration/Integration_API명세서.md#api-itg-05) | GET | `/admin/integration/exceptions/{exceptionId}/actions` | [RT-GWY-56](#rt-gwy-56) |
| [API-ITG-06](../integration/Integration_API명세서.md#api-itg-06) | POST | `/admin/integration/exceptions/{exceptionId}/actions` | [RT-GWY-56](#rt-gwy-56) |
| [API-ITG-07](../integration/Integration_API명세서.md#api-itg-07) | GET | `/me/integration/migrations` | [RT-GWY-57](#rt-gwy-57) |
| [API-ITG-09](../integration/Integration_API명세서.md#api-itg-09) | GET | `/admin/integration/import-records` | [RT-GWY-56](#rt-gwy-56) |
| [API-ITG-13](../integration/Integration_API명세서.md#api-itg-13) | POST | `/ops/integration/ended/asset-conflicts/{id}/resolution` | [RT-GWY-90](#rt-gwy-90) |
| [API-ITG-14](../integration/Integration_API명세서.md#api-itg-14) | GET | `/ops/integration/ended/asset-conflicts` | [RT-GWY-90](#rt-gwy-90) |
| [API-TNT-01](../tenant/Tenant_API명세서.md#api-tnt-01) | GET | `/tenant/tenants` | [RT-GWY-58](#rt-gwy-58) |
| [API-TNT-02](../tenant/Tenant_API명세서.md#api-tnt-02) | GET | `/admin/tenant/tenants/{tenantId}` | [RT-GWY-59](#rt-gwy-59) |
| [API-TNT-03](../tenant/Tenant_API명세서.md#api-tnt-03) | GET | `/admin/tenant/tenants/{tenantId}/operation-histories` | [RT-GWY-59](#rt-gwy-59) |
| [API-TNT-04](../tenant/Tenant_API명세서.md#api-tnt-04) | POST | `/admin/tenant/tenants/{tenantId}/readiness-checks` | [RT-GWY-60](#rt-gwy-60) |
| [API-TNT-05](../tenant/Tenant_API명세서.md#api-tnt-05) | POST | `/admin/tenant/tenants/{tenantId}/activation-requests` | [RT-GWY-60](#rt-gwy-60) |
| [API-TNT-06](../tenant/Tenant_API명세서.md#api-tnt-06) | POST | `/admin/tenant/activation-requests/{requestId}/cancellations` | [RT-GWY-60](#rt-gwy-60) |
| [API-TNT-07](../tenant/Tenant_API명세서.md#api-tnt-07) | GET | `/admin/tenant/activation-requests` | [RT-GWY-59](#rt-gwy-59) |
| [API-TNT-08](../tenant/Tenant_API명세서.md#api-tnt-08) | GET | `/admin/tenant/activation-requests/{requestId}` | [RT-GWY-59](#rt-gwy-59) |
| [API-TNT-09](../tenant/Tenant_API명세서.md#api-tnt-09) | POST | `/admin/tenant/tenants/{tenantId}/pause-reservations` | [RT-GWY-60](#rt-gwy-60) |
| [API-TNT-10](../tenant/Tenant_API명세서.md#api-tnt-10) | POST | `/admin/tenant/tenants/{tenantId}/pause-reservations/{reservationNo}/replacements` | [RT-GWY-60](#rt-gwy-60) |
| [API-TNT-11](../tenant/Tenant_API명세서.md#api-tnt-11) | POST | `/admin/tenant/tenants/{tenantId}/pause-reservations/{reservationNo}/cancellations` | [RT-GWY-60](#rt-gwy-60) |
| [API-TNT-12](../tenant/Tenant_API명세서.md#api-tnt-12) | POST | `/central/tenant/duplicate-checks` | [RT-GWY-62](#rt-gwy-62) |
| [API-TNT-13](../tenant/Tenant_API명세서.md#api-tnt-13) | POST | `/central/tenant/tenants` | [RT-GWY-62](#rt-gwy-62) |
| [API-TNT-14](../tenant/Tenant_API명세서.md#api-tnt-14) | GET | `/central/tenant/tenants` | [RT-GWY-61](#rt-gwy-61) |
| [API-TNT-15](../tenant/Tenant_API명세서.md#api-tnt-15) | GET | `/central/tenant/tenants/{tenantId}` | [RT-GWY-61](#rt-gwy-61) |
| [API-TNT-16](../tenant/Tenant_API명세서.md#api-tnt-16) | GET | `/central/tenant/tenants/{tenantId}/operation-histories` | [RT-GWY-61](#rt-gwy-61) |
| [API-TNT-17](../tenant/Tenant_API명세서.md#api-tnt-17) | PATCH | `/central/tenant/tenants/{tenantId}` | [RT-GWY-62](#rt-gwy-62) |
| [API-TNT-18](../tenant/Tenant_API명세서.md#api-tnt-18) | POST | `/central/tenant/tenants/{tenantId}/master-issuances` | [RT-GWY-62](#rt-gwy-62) |
| [API-TNT-19](../tenant/Tenant_API명세서.md#api-tnt-19) | GET | `/central/tenant/activation-requests` | [RT-GWY-61](#rt-gwy-61) |
| [API-TNT-20](../tenant/Tenant_API명세서.md#api-tnt-20) | GET | `/central/tenant/activation-requests/{requestId}` | [RT-GWY-61](#rt-gwy-61) |
| [API-TNT-21](../tenant/Tenant_API명세서.md#api-tnt-21) | POST | `/central/tenant/activation-requests/{requestId}/acceptances` | [RT-GWY-62](#rt-gwy-62) |
| [API-TNT-22](../tenant/Tenant_API명세서.md#api-tnt-22) | POST | `/central/tenant/activation-requests/{requestId}/rejections` | [RT-GWY-62](#rt-gwy-62) |
| [API-TNT-23](../tenant/Tenant_API명세서.md#api-tnt-23) | POST | `/central/tenant/tenants/{tenantId}/pause-reservations` | [RT-GWY-62](#rt-gwy-62) |
| [API-TNT-24](../tenant/Tenant_API명세서.md#api-tnt-24) | POST | `/central/tenant/tenants/{tenantId}/pause-reservations/{reservationNo}/replacements` | [RT-GWY-62](#rt-gwy-62) |
| [API-TNT-25](../tenant/Tenant_API명세서.md#api-tnt-25) | POST | `/central/tenant/tenants/{tenantId}/pause-reservations/{reservationNo}/cancellations` | [RT-GWY-62](#rt-gwy-62) |
| [API-TNT-26](../tenant/Tenant_API명세서.md#api-tnt-26) | POST | `/central/tenant/tenants/{tenantId}/end-reservations` | [RT-GWY-62](#rt-gwy-62) |
| [API-TNT-27](../tenant/Tenant_API명세서.md#api-tnt-27) | POST | `/central/tenant/tenants/{tenantId}/end-reservations/{reservationNo}/replacements` | [RT-GWY-62](#rt-gwy-62) |
| [API-TNT-28](../tenant/Tenant_API명세서.md#api-tnt-28) | POST | `/central/tenant/tenants/{tenantId}/end-reservations/{reservationNo}/cancellations` | [RT-GWY-62](#rt-gwy-62) |
| [API-ACC-01](../account/Account_API명세서.md#api-acc-01) | POST | `/account/signups/phone-checks` | [RT-GWY-85](#rt-gwy-85) |
| [API-ACC-02](../account/Account_API명세서.md#api-acc-02) | POST | `/account/signups/phone-challenges` | [RT-GWY-65](#rt-gwy-65) |
| [API-ACC-03](../account/Account_API명세서.md#api-acc-03) | POST | `/account/signups/phone-verifications` | [RT-GWY-84](#rt-gwy-84) |
| [API-ACC-04](../account/Account_API명세서.md#api-acc-04) | POST | `/account/signups/phone` | [RT-GWY-66](#rt-gwy-66) |
| [API-ACC-05](../account/Account_API명세서.md#api-acc-05) | POST | `/account/social/login-authorizations` | [RT-GWY-64](#rt-gwy-64) |
| [API-ACC-06](../account/Account_API명세서.md#api-acc-06) | POST | `/account/social/login-callbacks` | [RT-GWY-64](#rt-gwy-64) |
| [API-ACC-08](../account/Account_API명세서.md#api-acc-08) | POST | `/account/logins/citizen` | [RT-GWY-63](#rt-gwy-63) |
| [API-ACC-09](../account/Account_API명세서.md#api-acc-09) | POST | `/account/logins/admin` | [RT-GWY-63](#rt-gwy-63) |
| [API-ACC-10](../account/Account_API명세서.md#api-acc-10) | POST | `/account/logins/driver` | [RT-GWY-63](#rt-gwy-63) |
| [API-ACC-11](../account/Account_API명세서.md#api-acc-11) | POST | `/account/token-refreshes` | [RT-GWY-66](#rt-gwy-66) |
| [API-ACC-12](../account/Account_API명세서.md#api-acc-12) | POST | `/account/logouts` | [RT-GWY-66](#rt-gwy-66) |
| [API-ACC-13](../account/Account_API명세서.md#api-acc-13) | POST | `/account/password-resets/challenges` | [RT-GWY-65](#rt-gwy-65) |
| [API-ACC-14](../account/Account_API명세서.md#api-acc-14) | POST | `/account/password-resets` | [RT-GWY-85](#rt-gwy-85) |
| [API-ACC-15](../account/Account_API명세서.md#api-acc-15) | POST | `/account/withdrawal-results` | [RT-GWY-66](#rt-gwy-66) |
| [API-ACC-16](../account/Account_API명세서.md#api-acc-16) | POST | `/account/first-logins/challenges` | [RT-GWY-65](#rt-gwy-65) |
| [API-ACC-17](../account/Account_API명세서.md#api-acc-17) | POST | `/account/first-logins/verifications` | [RT-GWY-84](#rt-gwy-84) |
| [API-ACC-18](../account/Account_API명세서.md#api-acc-18) | POST | `/account/first-logins/consents` | [RT-GWY-66](#rt-gwy-66) |
| [API-ACC-19](../account/Account_API명세서.md#api-acc-19) | POST | `/account/first-logins/completions` | [RT-GWY-66](#rt-gwy-66) |
| [API-ACC-20](../account/Account_API명세서.md#api-acc-20) | PUT | `/me/account/password` | [RT-GWY-67](#rt-gwy-67) |
| [API-ACC-21](../account/Account_API명세서.md#api-acc-21) | GET | `/me/account` | [RT-GWY-68](#rt-gwy-68) |
| [API-ACC-22](../account/Account_API명세서.md#api-acc-22) | POST | `/me/account/social-links/authorizations` | [RT-GWY-68](#rt-gwy-68) |
| [API-ACC-23](../account/Account_API명세서.md#api-acc-23) | POST | `/me/account/social-links/callbacks` | [RT-GWY-68](#rt-gwy-68) |
| [API-ACC-95](../account/Account_API명세서.md#api-acc-95) | POST | `/me/account/social-links/unlinks` | [RT-GWY-68](#rt-gwy-68) |
| [API-ACC-24](../account/Account_API명세서.md#api-acc-24) | POST | `/me/account/withdrawal-reauths/authorizations` | [RT-GWY-68](#rt-gwy-68) |
| [API-ACC-25](../account/Account_API명세서.md#api-acc-25) | POST | `/me/account/withdrawal-reauths/callbacks` | [RT-GWY-68](#rt-gwy-68) |
| [API-ACC-26](../account/Account_API명세서.md#api-acc-26) | POST | `/me/account/withdrawals` | [RT-GWY-68](#rt-gwy-68) |
| [API-ACC-27](../account/Account_API명세서.md#api-acc-27) | POST | `/admin/account/admins` | [RT-GWY-70](#rt-gwy-70) |
| [API-ACC-28](../account/Account_API명세서.md#api-acc-28) | GET | `/admin/account/admins` | [RT-GWY-69](#rt-gwy-69) |
| [API-ACC-29](../account/Account_API명세서.md#api-acc-29) | GET | `/admin/account/admins/{accountId}` | [RT-GWY-69](#rt-gwy-69) |
| [API-ACC-30](../account/Account_API명세서.md#api-acc-30) | POST | `/admin/account/admins/{accountId}/stops` | [RT-GWY-70](#rt-gwy-70) |
| [API-ACC-31](../account/Account_API명세서.md#api-acc-31) | POST | `/admin/account/admins/{accountId}/resumes` | [RT-GWY-70](#rt-gwy-70) |
| [API-ACC-32](../account/Account_API명세서.md#api-acc-32) | POST | `/admin/account/admins/{accountId}/reissues` | [RT-GWY-70](#rt-gwy-70) |
| [API-ACC-33](../account/Account_API명세서.md#api-acc-33) | POST | `/admin/account/drivers` | [RT-GWY-70](#rt-gwy-70) |
| [API-ACC-34](../account/Account_API명세서.md#api-acc-34) | GET | `/admin/account/drivers` | [RT-GWY-70](#rt-gwy-70) |
| [API-ACC-35](../account/Account_API명세서.md#api-acc-35) | GET | `/admin/account/drivers/{driverId}` | [RT-GWY-70](#rt-gwy-70) |
| [API-ACC-36](../account/Account_API명세서.md#api-acc-36) | GET | `/admin/account/drivers/{driverId}/stop-result` | [RT-GWY-70](#rt-gwy-70) |
| [API-ACC-37](../account/Account_API명세서.md#api-acc-37) | PATCH | `/admin/account/drivers/{driverId}` | [RT-GWY-70](#rt-gwy-70) |
| [API-ACC-38](../account/Account_API명세서.md#api-acc-38) | POST | `/admin/account/drivers/{driverId}/resumes` | [RT-GWY-70](#rt-gwy-70) |
| [API-ACC-39](../account/Account_API명세서.md#api-acc-39) | POST | `/admin/account/drivers/{driverId}/reissues` | [RT-GWY-70](#rt-gwy-70) |
| [API-ACC-40](../account/Account_API명세서.md#api-acc-40) | POST | `/admin/account/drivers/{driverId}/stops` | [RT-GWY-70](#rt-gwy-70) |
| [API-ACC-41](../account/Account_API명세서.md#api-acc-41) | GET | `/admin/account/staff-requests/{requestId}` | [RT-GWY-70](#rt-gwy-70) |
| [API-ACC-42](../account/Account_API명세서.md#api-acc-42) | POST | `/admin/account/user-lookups` | [RT-GWY-69](#rt-gwy-69) |
| [API-ACC-43](../account/Account_API명세서.md#api-acc-43) | POST | `/central/account/admins` | [RT-GWY-72](#rt-gwy-72) |
| [API-ACC-44](../account/Account_API명세서.md#api-acc-44) | GET | `/central/account/admins` | [RT-GWY-71](#rt-gwy-71) |
| [API-ACC-45](../account/Account_API명세서.md#api-acc-45) | GET | `/central/account/admins/{accountId}` | [RT-GWY-71](#rt-gwy-71) |
| [API-ACC-46](../account/Account_API명세서.md#api-acc-46) | GET | `/central/account/tenant-masters/{tenantId}` | [RT-GWY-71](#rt-gwy-71) |
| [API-ACC-47](../account/Account_API명세서.md#api-acc-47) | POST | `/central/account/admins/{accountId}/stops` | [RT-GWY-72](#rt-gwy-72) |
| [API-ACC-48](../account/Account_API명세서.md#api-acc-48) | POST | `/central/account/admins/{accountId}/resumes` | [RT-GWY-72](#rt-gwy-72) |
| [API-ACC-49](../account/Account_API명세서.md#api-acc-49) | POST | `/central/account/admins/{accountId}/reissues` | [RT-GWY-72](#rt-gwy-72) |
| [API-ACC-50](../account/Account_API명세서.md#api-acc-50) | GET | `/central/account/staff-requests/{requestId}` | [RT-GWY-72](#rt-gwy-72) |
| [API-ACC-51](../account/Account_API명세서.md#api-acc-51) | POST | `/ops/account/central-masters` | [RT-GWY-73](#rt-gwy-73) |
| [API-ACC-52](../account/Account_API명세서.md#api-acc-52) | POST | `/ops/account/central-masters/reissues` | [RT-GWY-73](#rt-gwy-73) |
| [API-ACC-53](../account/Account_API명세서.md#api-acc-53) | GET | `/ops/account/staff-requests/{requestId}` | [RT-GWY-73](#rt-gwy-73) |
| [API-ACC-54](../account/Account_API명세서.md#api-acc-54) | POST | `/ops/account/withdrawals/{withdrawalRequestId}/confirm-replays` | [RT-GWY-74](#rt-gwy-74) |
| [API-ACC-65](../account/Account_API명세서.md#api-acc-65) | POST | `/ops/account/operators` | [RT-GWY-73](#rt-gwy-73) |
| [API-ACC-66](../account/Account_API명세서.md#api-acc-66) | GET | `/ops/account/operators` | [RT-GWY-73](#rt-gwy-73) |
| [API-ACC-67](../account/Account_API명세서.md#api-acc-67) | GET | `/ops/account/operators/{accountId}` | [RT-GWY-73](#rt-gwy-73) |
| [API-ACC-68](../account/Account_API명세서.md#api-acc-68) | POST | `/ops/account/operators/{accountId}/stops` | [RT-GWY-73](#rt-gwy-73) |
| [API-ACC-69](../account/Account_API명세서.md#api-acc-69) | POST | `/ops/account/operators/{accountId}/resumes` | [RT-GWY-73](#rt-gwy-73) |
| [API-ACC-70](../account/Account_API명세서.md#api-acc-70) | POST | `/ops/account/operators/{accountId}/reissues` | [RT-GWY-73](#rt-gwy-73) |
| [API-ACC-71](../account/Account_API명세서.md#api-acc-71) | GET | `/ops/account/manual-checks` | [RT-GWY-82](#rt-gwy-82) |
| [API-ACC-72](../account/Account_API명세서.md#api-acc-72) | GET | `/ops/account/manual-checks/{manualCheckId}` | [RT-GWY-82](#rt-gwy-82) |
| [API-ACC-73](../account/Account_API명세서.md#api-acc-73) | POST | `/ops/account/manual-checks` | [RT-GWY-73](#rt-gwy-73) |
| [API-ACC-74](../account/Account_API명세서.md#api-acc-74) | PUT | `/ops/account/manual-checks/{manualCheckId}/assignment` | [RT-GWY-73](#rt-gwy-73) |
| [API-ACC-75](../account/Account_API명세서.md#api-acc-75) | POST | `/ops/account/manual-checks/{manualCheckId}/rechecks` | [RT-GWY-74](#rt-gwy-74) |
| [API-ACC-76](../account/Account_API명세서.md#api-acc-76) | POST | `/me/account/withdrawal-receipts` | [RT-GWY-68](#rt-gwy-68) |
| [API-ACC-80](../account/Account_API명세서.md#api-acc-80) | POST | `/account/phone-verifications` | [RT-GWY-65](#rt-gwy-65) |
| [API-ACC-81](../account/Account_API명세서.md#api-acc-81) | POST | `/account/phone-verifications/checks` | [RT-GWY-84](#rt-gwy-84) |
| [API-ACC-82](../account/Account_API명세서.md#api-acc-82) | POST | `/me/account/phone-changes` | [RT-GWY-68](#rt-gwy-68) |
| [API-ACC-83](../account/Account_API명세서.md#api-acc-83) | POST | `/account/recoveries` | [RT-GWY-85](#rt-gwy-85) |
| [API-ACC-84](../account/Account_API명세서.md#api-acc-84) | POST | `/me/account/recovery-codes` | [RT-GWY-68](#rt-gwy-68) |
| [API-ACC-86](../account/Account_API명세서.md#api-acc-86) | POST | `/me/account/security-reauths` | [RT-GWY-68](#rt-gwy-68) |
| [API-ACC-87](../account/Account_API명세서.md#api-acc-87) | POST | `/account/security-social-authorizations` | [RT-GWY-64](#rt-gwy-64) |
| [API-ACC-88](../account/Account_API명세서.md#api-acc-88) | POST | `/account/security-social-callbacks` | [RT-GWY-64](#rt-gwy-64) |
| [API-ACC-89](../account/Account_API명세서.md#api-acc-89) | POST | `/account/login-id-lookups/challenges` | [RT-GWY-65](#rt-gwy-65) |
| [API-ACC-90](../account/Account_API명세서.md#api-acc-90) | POST | `/account/login-id-lookups` | [RT-GWY-85](#rt-gwy-85) |
| [API-ACC-91](../account/Account_API명세서.md#api-acc-91) | POST | `/account/phone-registrations` | [RT-GWY-85](#rt-gwy-85) |
| [API-POL-01](../policy/Policy_API명세서.md#api-pol-01) | GET | `/policy/documents` | [RT-GWY-75](#rt-gwy-75) |
| [API-POL-02](../policy/Policy_API명세서.md#api-pol-02) | GET | `/policy/documents/{versionId}` | [RT-GWY-75](#rt-gwy-75) |
| [API-POL-03](../policy/Policy_API명세서.md#api-pol-03) | GET | `/policy/pass-products` | [RT-GWY-75](#rt-gwy-75) |
| [API-POL-04](../policy/Policy_API명세서.md#api-pol-04) | POST | `/policy/signup-presentations` | [RT-GWY-75](#rt-gwy-75) |
| [API-POL-05](../policy/Policy_API명세서.md#api-pol-05) | GET | `/me/policy/consents` | [RT-GWY-76](#rt-gwy-76) |
| [API-POL-06](../policy/Policy_API명세서.md#api-pol-06) | GET | `/central/policy/terms-versions` | [RT-GWY-78](#rt-gwy-78) |
| [API-POL-07](../policy/Policy_API명세서.md#api-pol-07) | GET | `/central/policy/terms-versions/{versionId}` | [RT-GWY-78](#rt-gwy-78) |
| [API-POL-08](../policy/Policy_API명세서.md#api-pol-08) | POST | `/central/policy/terms-change-reviews` | [RT-GWY-79](#rt-gwy-79) |
| [API-POL-09](../policy/Policy_API명세서.md#api-pol-09) | POST | `/central/policy/terms-changes` | [RT-GWY-79](#rt-gwy-79) |
| [API-POL-10](../policy/Policy_API명세서.md#api-pol-10) | GET | `/admin/policy/policy-versions` | [RT-GWY-77](#rt-gwy-77) |
| [API-POL-11](../policy/Policy_API명세서.md#api-pol-11) | GET | `/admin/policy/policy-versions/{versionId}` | [RT-GWY-77](#rt-gwy-77) |
| [API-POL-12](../policy/Policy_API명세서.md#api-pol-12) | POST | `/admin/policy/policy-change-reviews` | [RT-GWY-77](#rt-gwy-77) |
| [API-POL-13](../policy/Policy_API명세서.md#api-pol-13) | POST | `/admin/policy/policy-changes` | [RT-GWY-77](#rt-gwy-77) |
| [API-POL-14](../policy/Policy_API명세서.md#api-pol-14) | POST | `/admin/policy/product-change-reviews` | [RT-GWY-77](#rt-gwy-77) |
| [API-POL-15](../policy/Policy_API명세서.md#api-pol-15) | POST | `/admin/policy/product-changes` | [RT-GWY-77](#rt-gwy-77) |
| [API-POL-21](../policy/Policy_API명세서.md#api-pol-21) | GET | `/admin/policy/imports/latest` | [RT-GWY-77](#rt-gwy-77) |
| [API-POL-22](../policy/Policy_API명세서.md#api-pol-22) | POST | `/admin/policy/import-confirmations` | [RT-GWY-77](#rt-gwy-77) |
| [API-NTF-01](../notification/Notification_API명세서.md#api-ntf-01) | GET | `/me/notification/app-preference` | [RT-GWY-80](#rt-gwy-80) |
| [API-NTF-02](../notification/Notification_API명세서.md#api-ntf-02) | PUT | `/me/notification/app-preference` | [RT-GWY-80](#rt-gwy-80) |
| [API-NTF-03](../notification/Notification_API명세서.md#api-ntf-03) | PUT | `/me/notification/push-registration` | [RT-GWY-80](#rt-gwy-80) |
| [API-NTF-04](../notification/Notification_API명세서.md#api-ntf-04) | GET | `/me/notification/web-preference` | [RT-GWY-86](#rt-gwy-86) |
| [API-NTF-05](../notification/Notification_API명세서.md#api-ntf-05) | PUT | `/me/notification/web-preference` | [RT-GWY-86](#rt-gwy-86) |
| [API-NTF-06](../notification/Notification_API명세서.md#api-ntf-06) | GET | `/me/notification/notifications` | [RT-GWY-87](#rt-gwy-87) |
| [API-NTF-07](../notification/Notification_API명세서.md#api-ntf-07) | GET | `/me/notification/notifications/unread-count` | [RT-GWY-87](#rt-gwy-87) |
| [API-NTF-08](../notification/Notification_API명세서.md#api-ntf-08) | POST | `/me/notification/notifications/{notificationId}/reads` | [RT-GWY-87](#rt-gwy-87) |
| [API-NTF-09](../notification/Notification_API명세서.md#api-ntf-09) | POST | `/me/notification/web-connections` | [RT-GWY-86](#rt-gwy-86) |
| [API-NTF-10](../notification/Notification_API명세서.md#api-ntf-10) | GET | `/me/notification/web-connections/{connectionId}/popups` | [RT-GWY-86](#rt-gwy-86) |
| [API-NTF-11](../notification/Notification_API명세서.md#api-ntf-11) | GET | `/me/notification/notices` | [RT-GWY-88](#rt-gwy-88) |
| [API-NTF-12](../notification/Notification_API명세서.md#api-ntf-12) | GET | `/me/notification/notices/{noticeId}` | [RT-GWY-88](#rt-gwy-88) |
| [API-NTF-13](../notification/Notification_API명세서.md#api-ntf-13) | POST | `/central/notification/notices` | [RT-GWY-81](#rt-gwy-81) |
| [API-NTF-14](../notification/Notification_API명세서.md#api-ntf-14) | DELETE | `/central/notification/notices/{noticeId}` | [RT-GWY-81](#rt-gwy-81) |
| [API-GWY-01](#api-gwy-01) | GET | `/me/gateway/sessions/current` | [RT-GWY-89](#rt-gwy-89) |
